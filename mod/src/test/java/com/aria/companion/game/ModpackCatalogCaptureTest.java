package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.ModpackInspectionPort.DimensionInfo;
import com.aria.companion.protocol.ModpackInspectionPort.EntityInfo;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackIdentity;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.mojang.serialization.Lifecycle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.dimension.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModpackCatalogCaptureTest {

    @TempDir
    Path tempDir;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void detectModpackIdentityReadsBccTomlAndIgnoresExtraFields() throws Exception {
        Path gameDir = Files.createDirectory(tempDir.resolve("bcc"));
        Files.createDirectories(gameDir.resolve("config"));
        Files.writeString(gameDir.resolve("config/bcc-common.toml"), """
                [general]
                # comment
                modpackProjectID = 987654
                modpackName = "Starlight \\"Pack\\"" # trailing comment
                modpackVersion = '2.4.1'
                useMetadata = false
                author = "someone"
                url = "https://example.invalid/secret"
                """, StandardCharsets.UTF_8);
        Files.writeString(gameDir.resolve("modrinth.index.json"),
                "{\"name\":\"LowerPriority\",\"versionId\":\"0.1\"}", StandardCharsets.UTF_8);

        ModpackIdentity id = ModpackCatalogCapture.detectModpackIdentity(gameDir);
        assertTrue(id.isPresent());
        assertEquals("Starlight \"Pack\"", id.name());
        assertEquals("2.4.1", id.version());
        assertEquals("config/bcc-common.toml", id.source());
    }

    @Test
    void detectModpackIdentityIgnoresPlaceholdersAndFallsThrough() throws Exception {
        Path gameDir = Files.createDirectory(tempDir.resolve("placeholder"));
        Files.createDirectories(gameDir.resolve("config"));
        Files.writeString(gameDir.resolve("config/bcc-common.toml"),
                "modpackName = \"CHANGE_ME\"\nmodpackVersion = \"1.0.0\"\n", StandardCharsets.UTF_8);
        assertEquals(ModpackIdentity.EMPTY, ModpackCatalogCapture.detectModpackIdentity(gameDir));

        Files.writeString(gameDir.resolve("config/bcc-common.toml"),
                "modpackName = \"CHANGE ME\"\nmodpackVersion = \"\"\n", StandardCharsets.UTF_8);
        Files.writeString(gameDir.resolve("modrinth.index.json"),
                "{\"name\":\"Skyline\",\"versionId\":\"3.0.0\",\"files\":[{\"downloads\":[\"https://x\"]}]}",
                StandardCharsets.UTF_8);
        ModpackIdentity mr = ModpackCatalogCapture.detectModpackIdentity(gameDir);
        assertEquals("Skyline", mr.name());
        assertEquals("3.0.0", mr.version());
        assertEquals("modrinth.index.json", mr.source());

        // Valid name with placeholder version keeps name and clears version.
        Files.writeString(gameDir.resolve("config/bcc-common.toml"),
                "modpackName = \"Custom Pack\"\nmodpackVersion = \"CHANGE_ME\"\n", StandardCharsets.UTF_8);
        ModpackIdentity partial = ModpackCatalogCapture.detectModpackIdentity(gameDir);
        assertEquals("Custom Pack", partial.name());
        assertEquals("", partial.version());
    }

    @Test
    void detectModpackIdentityReadsManifestAndSkipsMinecraftInstanceAndMissing() throws Exception {
        assertEquals(ModpackIdentity.EMPTY, ModpackCatalogCapture.detectModpackIdentity(null));
        assertEquals(ModpackIdentity.EMPTY,
                ModpackCatalogCapture.detectModpackIdentity(tempDir.resolve("does-not-exist")));

        Path gameDir = Files.createDirectory(tempDir.resolve("manifest"));
        Files.writeString(gameDir.resolve("minecraftinstance.json"),
                "{\"name\":\"ShouldBeIgnored\",\"installPath\":\"C:\\\\Users\\\\alice\"}", StandardCharsets.UTF_8);
        assertEquals(ModpackIdentity.EMPTY, ModpackCatalogCapture.detectModpackIdentity(gameDir));

        Files.writeString(gameDir.resolve("manifest.json"),
                "{\"name\":\"Frontier sk-secret12345\",\"version\":\"1.5\",\"author\":\"alice\"}",
                StandardCharsets.UTF_8);
        ModpackIdentity id = ModpackCatalogCapture.detectModpackIdentity(gameDir);
        assertEquals("Frontier [REDACTED]", id.name());
        assertEquals("1.5", id.version());
        assertEquals("manifest.json", id.source());
    }

    @Test
    void detectModpackIdentityRejectsSymlinksOversizeAndMalformed() throws Exception {
        Path outside = Files.createDirectory(tempDir.resolve("outside"));
        Path outsideManifest = outside.resolve("manifest.json");
        Files.writeString(outsideManifest, "{\"name\":\"Escaped\",\"version\":\"9.9\"}", StandardCharsets.UTF_8);

        Path outsideConfig = Files.createDirectory(outside.resolve("config"));
        Files.writeString(outsideConfig.resolve("bcc-common.toml"),
                "modpackName = \"EscapedBcc\"\nmodpackVersion = \"1.0\"\n", StandardCharsets.UTF_8);

        Path gameDir = Files.createDirectory(tempDir.resolve("sym"));
        Files.createSymbolicLink(gameDir.resolve("config"), outsideConfig);
        Files.createSymbolicLink(gameDir.resolve("manifest.json"), outsideManifest);

        // Oversized modrinth.index.json (> 512 KiB)
        String padding = "a".repeat(ModpackCatalogCapture.MAX_JSON_MANIFEST_BYTES + 16);
        Files.writeString(gameDir.resolve("modrinth.index.json"),
                "{\"name\":\"Huge\",\"versionId\":\"1\",\"pad\":\"" + padding + "\"}", StandardCharsets.UTF_8);

        assertEquals(ModpackIdentity.EMPTY, ModpackCatalogCapture.detectModpackIdentity(gameDir));

        // Oversized bcc-common.toml (> 64 KiB) is still rejected.
        Path bigBccDir = Files.createDirectory(tempDir.resolve("big_bcc"));
        Files.createDirectories(bigBccDir.resolve("config"));
        Files.writeString(bigBccDir.resolve("config/bcc-common.toml"),
                "modpackName = \"TooBig\"\n# " + "b".repeat(ModpackCatalogCapture.MAX_MANIFEST_BYTES + 16),
                StandardCharsets.UTF_8);
        assertEquals(ModpackIdentity.EMPTY, ModpackCatalogCapture.detectModpackIdentity(bigBccDir));

        Path badDir = Files.createDirectory(tempDir.resolve("bad"));
        Files.writeString(badDir.resolve("manifest.json"), "{not-json", StandardCharsets.UTF_8);
        assertEquals(ModpackIdentity.EMPTY, ModpackCatalogCapture.detectModpackIdentity(badDir));
    }

    @Test
    void detectModpackIdentityStreamsLarge150KiBModrinthIndexAndCachesByNormalizedDir() throws Exception {
        Path gameDir = Files.createDirectory(tempDir.resolve("mr_150k"));
        StringBuilder files = new StringBuilder("[");
        String sha512 = "f".repeat(128);
        for (int i = 0; i < 600; i++) {
            if (i > 0) {
                files.append(',');
            }
            files.append("{\"path\":\"mods/mod_").append(i)
                    .append(".jar\",\"hashes\":{\"sha512\":\"").append(sha512)
                    .append("\"},\"downloads\":[\"https://example.invalid/mod_").append(i)
                    .append(".jar\"],\"fileSize\":123456}");
        }
        files.append(']');
        // Put "files" before "name"/"versionId" to verify JsonReader.skipValue() handles 150 KiB manifests.
        String json = "{\"formatVersion\":1,\"files\":" + files
                + ",\"name\":\"Mega Pack\",\"versionId\":\"4.2.0\",\"dependencies\":{\"minecraft\":\"1.21.1\"}}";
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        assertTrue(bytes.length > 140 * 1024 && bytes.length < ModpackCatalogCapture.MAX_JSON_MANIFEST_BYTES,
                "Expected ~150 KiB manifest, got " + bytes.length);
        Files.write(gameDir.resolve("modrinth.index.json"), bytes);

        assertNull(ModpackCatalogCapture.peekCachedModpackIdentity(gameDir));
        ModpackIdentity first = ModpackCatalogCapture.detectModpackIdentityCached(gameDir);
        assertEquals(new ModpackIdentity("Mega Pack", "4.2.0", "modrinth.index.json"), first);

        // Overwrite with name/versionId before trailing garbage to confirm early stop on uncached call,
        // while cached lookup stays pinned by normalized gameDir.
        Files.writeString(gameDir.resolve("modrinth.index.json"),
                "{\"name\":\"Updated Pack\",\"versionId\":\"5.0.0\",\"files\":[not-even-parsed",
                StandardCharsets.UTF_8);
        assertEquals(first, ModpackCatalogCapture.detectModpackIdentityCached(gameDir.resolve(".")));
        assertEquals(new ModpackIdentity("Updated Pack", "5.0.0", "modrinth.index.json"),
                ModpackCatalogCapture.detectModpackIdentity(gameDir));
    }

    @Test
    void captureDimensionsFallsBackToRegistryLookupAndUsesLanguageWhenPresent() {
        MappedRegistry<DimensionType> dimReg = new MappedRegistry<>(Registries.DIMENSION_TYPE, Lifecycle.stable());
        DimensionType sky = new DimensionType(
                OptionalLong.empty(), true, false, false, true, 1.0, true, false,
                0, 256, 256, BlockTags.INFINIBURN_OVERWORLD,
                ResourceLocation.withDefaultNamespace("overworld"), 0.0f,
                new DimensionType.MonsterSettings(false, true, ConstantInt.of(0), 7));
        DimensionType cinder = new DimensionType(
                OptionalLong.of(18000L), false, true, true, false, 8.0, false, true,
                -64, 192, 128, BlockTags.INFINIBURN_NETHER,
                ResourceLocation.withDefaultNamespace("the_nether"), 0.1f,
                new DimensionType.MonsterSettings(true, false, ConstantInt.of(7), 15));
        dimReg.register(
                ResourceKey.create(Registries.DIMENSION_TYPE, ResourceLocation.parse("examplemod:sky_realm")),
                sky, RegistrationInfo.BUILT_IN);
        dimReg.register(
                ResourceKey.create(Registries.DIMENSION_TYPE, ResourceLocation.parse("examplemod:cinder_depths")),
                cinder, RegistrationInfo.BUILT_IN);
        dimReg.freeze();

        HolderLookup.Provider provider = HolderLookup.Provider.create(Stream.of(dimReg.asLookup()));
        Language original = Language.getInstance();
        try {
            Language.inject(new Language() {
                @Override
                public String getOrDefault(String key, String defaultValue) {
                    if ("dimension.examplemod.sky_realm".equals(key)) {
                        return "空域之境";
                    }
                    return original.getOrDefault(key, defaultValue);
                }

                @Override
                public boolean has(String id) {
                    return "dimension.examplemod.sky_realm".equals(id) || original.has(id);
                }

                @Override
                public boolean isDefaultRightToLeft() {
                    return false;
                }

                @Override
                public FormattedCharSequence getVisualOrder(FormattedText text) {
                    return FormattedCharSequence.EMPTY;
                }
            });

            List<DimensionInfo> dims = ModpackCatalogCapture.captureDimensions(null, provider);
            assertEquals(List.of("examplemod:cinder_depths", "examplemod:sky_realm"),
                    dims.stream().map(DimensionInfo::dimensionId).toList());

            DimensionInfo d0 = dims.get(0);
            assertEquals("examplemod", d0.namespace());
            assertEquals("", d0.displayName());
            assertFalse(d0.hasSkyLight());
            assertTrue(d0.ultrawarm());
            assertFalse(d0.natural());
            assertFalse(d0.bedWorks());
            assertEquals(-64, d0.minY());
            assertEquals(128, d0.logicalHeight());

            DimensionInfo d1 = dims.get(1);
            assertEquals("空域之境", d1.displayName());
            assertTrue(d1.hasSkyLight());
            assertTrue(d1.bedWorks());
            assertEquals(0, d1.minY());
            assertEquals(256, d1.logicalHeight());
        } finally {
            Language.inject(original);
        }
    }

    @Test
    void capturePopulatesEntitiesAndBlockCountsInSyncAndIncrementalSessions() {
        RegistryAccess.Frozen registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        RecipeManager recipeManager = new RecipeManager(registries);

        RuntimeKnowledgeCapture sync = RuntimeRegistryAndRecipeCapture.captureFrom(recipeManager, registries, null, 71L);
        RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession session =
                RuntimeRegistryAndRecipeCapture.startIncrementalCaptureFrom(recipeManager, registries, null, 71L);
        RuntimeRegistryAndRecipeCapture.SliceResult slice;
        do {
            slice = session.step(Long.MAX_VALUE, 200);
        } while (!slice.done());
        RuntimeKnowledgeCapture inc = slice.capture();
        assertNotNull(inc);

        List<EntityInfo> entities = sync.registeredEntities();
        assertFalse(entities.isEmpty());
        List<String> ids = entities.stream().map(EntityInfo::entityId).toList();
        assertEquals(ids.stream().sorted().toList(), ids, "registeredEntities must be sorted by entityId");
        assertTrue(ids.stream().noneMatch(id -> id.startsWith("aria:")), "aria entities must be excluded");
        assertFalse(ids.contains("minecraft:player"), "minecraft:player must be excluded");

        EntityInfo zombie = entities.stream()
                .filter(e -> "minecraft:zombie".equals(e.entityId()))
                .findFirst()
                .orElseThrow();
        assertEquals("MONSTER", zombie.category());
        assertTrue(zombie.summonable());
        assertEquals(20.0, zombie.maxHealth());
        assertEquals(3.0, zombie.attackDamage());
        assertEquals(2.0, zombie.armor());
        assertNotNull(zombie.movementSpeed());
        assertTrue(zombie.movementSpeed() > 0.0);

        EntityInfo blaze = entities.stream()
                .filter(e -> "minecraft:blaze".equals(e.entityId()))
                .findFirst()
                .orElseThrow();
        assertTrue(blaze.fireImmune());

        EntityInfo arrow = entities.stream()
                .filter(e -> "minecraft:arrow".equals(e.entityId()))
                .findFirst()
                .orElseThrow();
        assertNull(arrow.maxHealth());

        Map<String, Integer> blockCounts = sync.blockCountsByNamespace();
        assertTrue(blockCounts.getOrDefault("minecraft", 0) > 100);

        assertEquals(sync.registeredEntities(), inc.registeredEntities());
        assertEquals(sync.registeredDimensions(), inc.registeredDimensions());
        assertEquals(sync.blockCountsByNamespace(), inc.blockCountsByNamespace());
        assertEquals(sync.modpackIdentity(), inc.modpackIdentity());
    }
}
