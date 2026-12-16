package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.InstalledModMetadataCapture;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.neoforged.neoforgespi.language.IConfigurable;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.language.IModLanguageLoader;
import net.neoforged.neoforgespi.locating.ForgeFeature;
import net.neoforged.neoforgespi.locating.IModFile;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InstalledModAndLookupDescriptorTest {

    @AfterEach
    void clearCaptureCache() {
        InstalledModMetadataCapture.clearCache();
    }

    @Test
    void enforcesPureJavaAndNoDiskScanBoundaries() throws Exception {
        Path toolsDir = Path.of("src/main/java/com/aria/companion/tools");
        Path gameDir = Path.of("src/main/java/com/aria/companion/game");
        if (!Files.exists(toolsDir)) {
            toolsDir = Path.of("mod/src/main/java/com/aria/companion/tools");
            gameDir = Path.of("mod/src/main/java/com/aria/companion/game");
        }

        for (String name : List.of(
                "InstalledModCatalogService.java",
                "DefaultExternalKnowledgeLookupService.java")) {
            String src = Files.readString(toolsDir.resolve(name), StandardCharsets.UTF_8);
            assertFalse(src.matches("(?s).*\\bimport\\s+net\\.minecraft\\..*"), "Forbidden MC import in " + name);
            assertFalse(src.matches("(?s).*\\bimport\\s+net\\.neoforged\\..*"), "Forbidden NeoForge import in " + name);
            assertFalse(src.contains("java.net.http"), "Forbidden HTTP client in " + name);
            assertFalse(src.contains("HttpURLConnection"), "Forbidden HTTP connection in " + name);
        }

        String captureSrc = Files.readString(
                gameDir.resolve("InstalledModMetadataCapture.java"), StandardCharsets.UTF_8);
        assertFalse(captureSrc.contains("net.minecraft.client."), "Client import forbidden in common capture");
        assertFalse(captureSrc.contains("java.util.jar"), "Disk JAR scanning forbidden");
        assertFalse(captureSrc.contains("java.nio.file.Files"), "Filesystem scanning forbidden");
        assertFalse(captureSrc.contains("getFilePath("), "Mod JAR file path access forbidden");
    }

    @Test
    void modMetadataCaptureDegradesSafelyWithoutFmlAndExtractsRichModInfos() throws Exception {
        // Null and throwing ModList suppliers degrade cleanly without crashing.
        assertTrue(InstalledModMetadataCapture.captureFromSupplier(null).isEmpty());
        assertTrue(InstalledModMetadataCapture.captureFromSupplier(() -> null).isEmpty());
        assertTrue(InstalledModMetadataCapture.captureFromSupplier(() -> {
            throw new IllegalStateException("FML not booted");
        }).isEmpty());

        // Calling live captureInstalledMods() never throws; when FML ModList is active in test runner,
        // verify real metadata & static caching; when absent, verify empty versions.
        List<InstalledModMetadata> liveOrEmpty = InstalledModMetadataCapture.captureInstalledMods();
        assertNotNull(liveOrEmpty);
        if (liveOrEmpty.isEmpty()) {
            assertEquals("", InstalledModMetadataCapture.captureMinecraftVersion());
            assertEquals("", InstalledModMetadataCapture.captureNeoForgeVersion());
        } else {
            List<InstalledModMetadata> cachedSecondCall = InstalledModMetadataCapture.captureInstalledMods();
            assertSame(liveOrEmpty, cachedSecondCall, "Repeated ModList capture should reuse static cache");
            String mcVer = InstalledModMetadataCapture.captureMinecraftVersion();
            String neoVer = InstalledModMetadataCapture.captureNeoForgeVersion();
            assertFalse(mcVer.isBlank());
            assertFalse(neoVer.isBlank());
            InstalledModMetadata ariaMeta = liveOrEmpty.stream()
                    .filter(m -> "aria".equals(m.modId()))
                    .findFirst()
                    .orElseThrow();
            assertEquals("Aria Companion", ariaMeta.displayName());
            assertEquals(mcVer, ariaMeta.minecraftVersion());
            assertTrue(ariaMeta.loader().contains(neoVer));
            assertTrue(ariaMeta.authors().contains("Aria Project"));
            assertTrue(ariaMeta.metadataPresent());
        }

        // Minimal fallback when ModList is null/unavailable marks metadataPresent=false and never hardcodes versions.
        List<InstalledModMetadata> fallback = InstalledModMetadataCapture.captureOrMinimalFallback(
                () -> null, List.of("arcane_wilds", "eldritch_fauna"));
        assertEquals(2, fallback.size());
        assertFalse(fallback.get(0).metadataPresent());
        assertEquals("ABSENT", fallback.get(0).sourceStatus());
        assertEquals("", fallback.get(0).minecraftVersion());

        InstalledModMetadata singleFallback = InstalledModMetadataCapture.minimalUnavailableEntry("missing_mod");
        assertFalse(singleFallback.metadataPresent());
        assertEquals("ABSENT", singleFallback.sourceStatus());
        assertEquals("", singleFallback.minecraftVersion());

        // Dynamic version + multi-namespace + String/List authors + URL sanitization from IModInfo/IModFileInfo.
        StubModInfo mcInfo = new StubModInfo(
                "minecraft", "minecraft", "Minecraft", "1.22.9", "Base game",
                Map.of(), Map.of(), null, null, List.of("minecraft"), "minecraft");
        StubModInfo neoInfo = new StubModInfo(
                "neoforge", "neoforge", "NeoForge", "22.9.1", "NeoForge loader",
                Map.of(), Map.of(), null, null, List.of("javafml"), "neoforge");

        StubModInfo stringAuthorsMod = new StubModInfo(
                "arcane_core",
                "arcane_wilds",
                "Arcane Wilds",
                "3.4.0",
                "Mystic flora and crystals from /home/dev/secret/arcane.jar!/readme.txt",
                Map.of(
                        "authors", "Alice, Bob; Charlie",
                        "displayURL", "https://example.org/arcane-wilds",
                        "docsURL", "https://docs.example.org/arcane-wilds",
                        "updateURL", "https://updates.example.org/arcane.json"),
                Map.of(
                        "issueTrackerURL", "https://github.com/example/arcane/issues",
                        "displayURL", "file:///C:/Users/alice/mods/arcane.jar"),
                url("https://user:secret@example.org/bad-mod-url"),
                url("https://updates.example.org/arcane-update.json?token=abc"),
                List.of("kotlinforforge"),
                "arcane_module");

        StubModInfo listAuthorsMod = new StubModInfo(
                "eldritch_fauna",
                "eldritch_fauna",
                "Eldritch Fauna",
                "1.2.3",
                "MISSING DESCRIPTION",
                Map.of(
                        "authors", List.of("AuthorOne", "AuthorTwo"),
                        "displayURL", "https://example.org/mods/eldritch.jar",
                        "docsURL", "javascript:alert(1)"),
                Map.of(
                        "displayURL", "https://modrinth.com/mod/eldritch-fauna",
                        "issueTrackerURL", "https://github.com/example/eldritch/issues?api_key=leak"),
                null,
                null,
                List.of(),
                "eldritch_module");

        // Faulty mod whose getters throw must not break capture of healthy siblings.
        IModInfo faultyMod = new FaultyModInfo();
        IModInfo unidentifiableMod = new UnidentifiableModInfo();

        List<InstalledModMetadata> captured = InstalledModMetadataCapture.captureFromModInfos(
                List.of(mcInfo, neoInfo, stringAuthorsMod, listAuthorsMod, faultyMod, unidentifiableMod));
        assertEquals(5, captured.size());
        InstalledModMetadata faultyCaptured = captured.stream()
                .filter(m -> "faulty_mod".equals(m.modId()))
                .findFirst()
                .orElseThrow();
        assertEquals("faulty_mod", faultyCaptured.displayName());
        assertEquals("1.22.9", faultyCaptured.minecraftVersion());

        InstalledModMetadata arcane = captured.stream()
                .filter(m -> "arcane_core".equals(m.modId()))
                .findFirst()
                .orElseThrow();
        assertEquals("Arcane Wilds", arcane.displayName());
        assertEquals("3.4.0", arcane.version());
        assertEquals("1.22.9", arcane.minecraftVersion()); // Dynamic from ModList container, not hardcoded 1.21.1!
        assertTrue(arcane.loader().contains("22.9.1"));
        assertTrue(arcane.loader().contains("kotlinforforge"));
        assertEquals(List.of("Alice", "Bob", "Charlie"), arcane.authors());
        assertEquals(List.of("arcane_core", "arcane_wilds"), arcane.declaredNamespaces());
        assertEquals("arcane_module", arcane.moduleName());
        assertTrue(arcane.metadataPresent());
        assertEquals("CONFIRMED_MODLIST", arcane.sourceStatus());
        assertFalse(arcane.description().contains("/home/dev"));
        assertFalse(arcane.description().contains(".jar"));
        assertEquals("https://example.org/arcane-wilds", arcane.homepageUrl());
        assertEquals("https://docs.example.org/arcane-wilds", arcane.docsUrl());
        assertEquals("https://github.com/example/arcane/issues", arcane.issueTrackerUrl());
        assertTrue(arcane.declaredUrls().contains("https://updates.example.org/arcane.json"));
        assertTrue(arcane.declaredUrls().stream().noneMatch(u ->
                u.contains("user:secret") || u.contains("token=") || u.contains("file://") || u.contains(".jar")));

        InstalledModMetadata eldritch = captured.stream()
                .filter(m -> "eldritch_fauna".equals(m.modId()))
                .findFirst()
                .orElseThrow();
        assertEquals(List.of("AuthorOne", "AuthorTwo"), eldritch.authors());
        assertEquals("", eldritch.description());
        assertEquals("https://modrinth.com/mod/eldritch-fauna", eldritch.homepageUrl());
        assertEquals("", eldritch.docsUrl());
        assertEquals("", eldritch.issueTrackerUrl());
        assertTrue(eldritch.loader().contains("neoforge-22.9.1"));

        // When minecraft/neoforge containers are absent, versions stay empty/unhardcoded.
        List<InstalledModMetadata> noBaseMods = InstalledModMetadataCapture.captureFromModInfos(
                List.of(eldritchModWithoutBase()));
        assertEquals(1, noBaseMods.size());
        assertEquals("", noBaseMods.get(0).minecraftVersion());
        assertEquals("neoforge", noBaseMods.get(0).loader());
    }

    @Test
    void catalogResolvesMultiNamespaceSharedNamespaceModuleHintsAndUninstalledSafely() {
        InstalledModMetadata minecraft = new InstalledModMetadata(
                "minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge",
                "Vanilla Minecraft", List.of("Mojang"), List.of("minecraft"),
                "", "", "", List.of(), "minecraft", true, "CONFIRMED_MODLIST");
        InstalledModMetadata arcane = new InstalledModMetadata(
                "arcane_core", "神秘荒野 Arcane Wilds", "3.4.0", "1.21.1", "neoforge-21.1.268",
                "Adds glowing forest biomes and arcane crystals.", List.of("Alice"),
                List.of("arcane_core", "arcane_wilds", "shared_pack"),
                "https://example.org/arcane", "", "", List.of(), "arcane_module", true, "CONFIRMED_MODLIST");
        InstalledModMetadata fauna = new InstalledModMetadata(
                "eldritch_fauna", "Eldritch Fauna", "1.2.0", "1.21.1", "neoforge-21.1.268",
                "Adds passive and territorial nocturnal creatures.", List.of("Bob"),
                List.of("eldritch_fauna", "shared_pack"),
                "https://example.org/fauna", "", "", List.of(), "fauna_module", true, "CONFIRMED_MODLIST");
        InstalledModMetadata unconfirmedStub = InstalledModMetadata.minimal(
                "ghost_stub", "Ghost Stub", "", "", "", false);

        InstalledModCatalogService catalog = new InstalledModCatalogService(
                List.of(minecraft, arcane, fauna, unconfirmedStub));

        // 1. Search by EN, ZH, description, author, and namespace.
        assertEquals("arcane_core", catalog.searchMods("神秘荒野", 5).get(0).modId());
        assertEquals("arcane_core", catalog.searchMods("crystals", 5).get(0).modId());
        assertEquals("eldritch_fauna", catalog.searchMods("nocturnal", 5).get(0).modId());
        assertEquals("arcane_core", catalog.findModsByNamespace("arcane_wilds:moon_petal").get(0).modId());

        // 2. Multi-namespace single mod: never assumes namespace == modId.
        ModOwnershipResolution multiNs = catalog.resolveOwnership("arcane_wilds:moon_petal", null);
        assertEquals(OwnershipConfidence.CONFIRMED, multiNs.confidence());
        assertEquals("arcane_core", multiNs.modId());
        assertEquals("神秘荒野 Arcane Wilds", multiNs.modName());

        // 3. Vanilla Block class hint must NOT override a confirmed third-party namespace owner.
        ModOwnershipResolution vanillaClassModBlock = catalog.resolveOwnership(
                "arcane_wilds:marble_brick", "net.minecraft.world.level.block.Block");
        assertEquals(OwnershipConfidence.CONFIRMED, vanillaClassModBlock.confidence());
        assertEquals("arcane_core", vanillaClassModBlock.modId());

        // 4. Shared namespace without hint -> AMBIGUOUS with all candidateModIds.
        ModOwnershipResolution sharedNoHint = catalog.resolveOwnership("shared_pack:relic_shard", null);
        assertEquals(OwnershipConfidence.AMBIGUOUS, sharedNoHint.confidence());
        assertEquals(List.of("arcane_core", "eldritch_fauna"), sharedNoHint.candidateModIds());

        // Shared namespace with vanilla Block hint stays AMBIGUOUS.
        ModOwnershipResolution sharedVanillaHint = catalog.resolveOwnership(
                "shared_pack:relic_brick", "net.minecraft.world.level.block.Block");
        assertEquals(OwnershipConfidence.AMBIGUOUS, sharedVanillaHint.confidence());
        assertEquals(List.of("arcane_core", "eldritch_fauna"), sharedVanillaHint.candidateModIds());

        // 5. Shared namespace or "minecraft" with unique module/class hint -> CONFIRMED!
        ModOwnershipResolution sharedWithHint = catalog.resolveOwnership(
                "shared_pack:relic_shard", "com.vendor.fauna_module.block.RelicBlock");
        assertEquals(OwnershipConfidence.CONFIRMED, sharedWithHint.confidence());
        assertEquals("eldritch_fauna", sharedWithHint.modId());

        ModOwnershipResolution vanillaOverrideWithHint = catalog.resolveOwnership(
                "minecraft:custom_altar", "arcane_module");
        assertEquals(OwnershipConfidence.CONFIRMED, vanillaOverrideWithHint.confidence());
        assertEquals("arcane_core", vanillaOverrideWithHint.modId());

        // 6. Common convention "c:*" namespace without hint -> AMBIGUOUS, never hallucinated as mod "c".
        ModOwnershipResolution commonTagNs = catalog.resolveOwnership("c:ingots/silver", null);
        assertEquals(OwnershipConfidence.AMBIGUOUS, commonTagNs.confidence());
        assertNotEquals(OwnershipConfidence.CONFIRMED, commonTagNs.confidence());

        // 7. Uninstalled namespace with clear syntax -> INFERRED (never CONFIRMED).
        ModOwnershipResolution uninstalled = catalog.resolveOwnership("examplemod:crystal", null);
        assertEquals(OwnershipConfidence.INFERRED, uninstalled.confidence());
        assertEquals("examplemod", uninstalled.modId());
        assertEquals("", uninstalled.modVersion());
        assertTrue(uninstalled.declaredUrls().isEmpty());

        // 8. Offline/empty catalog -> INFERRED for clear syntax, UNKNOWN for bare/invalid inputs.
        InstalledModCatalogService offlineCatalog = new InstalledModCatalogService();
        ModOwnershipResolution offlineClear = offlineCatalog.resolveOwnership("examplemod:crystal", null);
        assertEquals(OwnershipConfidence.INFERRED, offlineClear.confidence());
        assertNotEquals(OwnershipConfidence.CONFIRMED, offlineClear.confidence());
        assertEquals(OwnershipConfidence.UNKNOWN, offlineCatalog.resolveOwnership("examplemod", null).confidence());

        // 9. Entry with metadataPresent=false must NEVER claim CONFIRMED.
        ModOwnershipResolution unconfirmedRes = catalog.resolveOwnership("ghost_stub:orb", "ghost_stub");
        assertNotEquals(OwnershipConfidence.CONFIRMED, unconfirmedRes.confidence());
        assertEquals(OwnershipConfidence.INFERRED, unconfirmedRes.confidence());

        // 10. Invalid / blank inputs -> UNKNOWN.
        assertEquals(OwnershipConfidence.UNKNOWN, catalog.resolveOwnership("", null).confidence());
        assertEquals(OwnershipConfidence.UNKNOWN, catalog.resolveOwnership(":missing_ns", null).confidence());
        assertEquals(OwnershipConfidence.UNKNOWN, catalog.resolveOwnership("bad namespace!", null).confidence());
        assertEquals(OwnershipConfidence.UNKNOWN, catalog.resolveOwnership("unknown:item", null).confidence());
    }

    @Test
    void externalLookupServiceScrubsSecretsPathsCoordinatesNbtAndRejectsBadUrls() {
        InstalledModMetadata mod = new InstalledModMetadata(
                "arcane_core",
                "Arcane Wilds",
                "3.4.0",
                "1.21.1",
                "neoforge-21.1.268",
                "Magic flora mod",
                List.of("Alice"),
                List.of("arcane_core", "arcane_wilds"),
                "https://example.org/arcane",
                "https://docs.example.org/arcane",
                "https://github.com/example/arcane/issues",
                List.of(
                        "https://example.org/arcane",
                        "https://user:pass@evil.example.org/x",
                        "file:///C:/Users/alice/mods/arcane.jar",
                        "https://evil.example.org/download.jar",
                        "https://evil.example.org/wiki?token=secret123"),
                "arcane_module",
                true,
                "CONFIRMED_MODLIST");

        InstalledModCatalogService catalog = new InstalledModCatalogService(List.of(mod));
        DefaultExternalKnowledgeLookupService lookupService = new DefaultExternalKnowledgeLookupService(catalog);

        // Perceived object carrying sensitive player data in fields that must never leak.
        PerceivedObjectSnapshot dirtyObject = new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK,
                "arcane_wilds:moon_altar",
                "arcane_wilds",
                "Moon Altar x=128, y=64, z=-512 550e8400-e29b-41d4-a716-446655440000 {id:\"minecraft:chest\",Count:1b,tag:{CustomName:'{\"text\":\"Secret\"}'}}",
                "block.arcane_wilds.moon_altar",
                ModOwnershipResolution.unknown("will_be_enriched"),
                List.of("arcane_wilds:altars", "c:magic_blocks"),
                1,
                0,
                0,
                List.of("Private chest at /home/alice/.minecraft/saves/MyWorld"),
                Map.of("facing", "north", "owner", "PlayerBob"),
                "arcane_wilds:moon_altar_be",
                "right_click_inventory_secret",
                null,
                null,
                "",
                EvidenceStatus.VERIFIED_CURRENT,
                42,
                List.of());

        String dirtyHint = "seed=-987654321012345 sk-live-secret999999 C:\\Users\\bob\\saves\\World1\\level.dat how does moon altar work";
        Optional<ExternalKnowledgeLookupDescriptor> descOpt =
                lookupService.buildDescriptorForObject(dirtyObject, dirtyHint);
        assertTrue(descOpt.isPresent());
        ExternalKnowledgeLookupDescriptor desc = descOpt.get();

        assertEquals("BLOCK", desc.objectType());
        assertEquals("arcane_wilds:moon_altar", desc.registryId());
        assertEquals("arcane_wilds", desc.namespace());
        assertEquals("arcane_core", desc.modId());
        assertEquals("CONFIRMED", desc.ownershipConfidence());
        assertTrue(desc.urlsUntrusted());
        assertEquals(List.of(
                "https://example.org/arcane",
                "https://docs.example.org/arcane",
                "https://github.com/example/arcane/issues"), desc.declaredUrls());
        assertEquals(List.of("arcane_wilds:altars", "c:magic_blocks"), desc.publicTags());

        String serialized = desc.toString();
        assertFalse(serialized.contains("128"));
        assertFalse(serialized.contains("-512"));
        assertFalse(serialized.contains("550e8400-e29b-41d4-a716-446655440000"));
        assertFalse(serialized.contains("-987654321012345"));
        assertFalse(serialized.contains("sk-live-secret999999"));
        assertFalse(serialized.contains("C:\\Users\\bob"));
        assertFalse(serialized.contains("/home/alice"));
        assertFalse(serialized.contains("PlayerBob"));
        assertFalse(serialized.contains("Count:1b"));
        assertFalse(serialized.contains("CustomName"));
        assertFalse(serialized.contains("42"));
        assertFalse(serialized.contains("evil.example.org"));
        assertTrue(desc.lookupHint().contains("how does moon altar work"));

        // Player entity displayName must be scrubbed so player names never leak.
        PerceivedObjectSnapshot playerTarget = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                "minecraft:player",
                "minecraft",
                "SecretPlayerName123",
                "entity.minecraft.player",
                ModOwnershipResolution.unknown("vanilla"),
                List.of(),
                0, 0, 0,
                List.of(), Map.of(), "", "", 20.0, 20.0,
                PerceivedObjectSnapshot.AGGRESSION_PASSIVE,
                EvidenceStatus.UNKNOWN, null, List.of());
        ExternalKnowledgeLookupDescriptor playerDesc = lookupService.buildDescriptorForObject(playerTarget).orElseThrow();
        assertEquals("Player", playerDesc.displayName());
        assertFalse(playerDesc.displayName().contains("SecretPlayerName123"));

        // Mod descriptor reflects metadataPresent=false as INFERRED, never CONFIRMED.
        InstalledModMetadata unconfirmedMod = InstalledModMetadata.minimal(
                "mystic_missing", "Mystic Missing", "", "", "", false);
        ExternalKnowledgeLookupDescriptor modDesc = lookupService.buildDescriptorForMod(unconfirmedMod).orElseThrow();
        assertEquals("MOD", modDesc.objectType());
        assertEquals("INFERRED", modDesc.ownershipConfidence());
        assertTrue(modDesc.urlsUntrusted());

        // Bundle builder deduplicates and respects maxDescriptors / protocol MAX_EXTERNAL_LOOKUPS (4).
        List<ExternalKnowledgeLookupDescriptor> bundle = lookupService.buildLookupDescriptorsForBundle(
                List.of(dirtyObject, dirtyObject, playerTarget, PerceivedObjectSnapshot.unknown("none")),
                "token=supersecret123 {id:\"minecraft:chest\",Count:1b,tag:{a:1} lookup",
                10);
        assertEquals(2, bundle.size());
        assertFalse(bundle.get(0).lookupHint().contains("supersecret123"));
        assertFalse(bundle.get(0).lookupHint().contains("Count:1b"));

        // Catalog invalidation & updateFromMods remain thread-safe and update lookups cleanly.
        catalog.invalidate("reload");
        assertFalse(catalog.isReady());
        assertEquals(OwnershipConfidence.INFERRED,
                catalog.resolveOwnership("arcane_wilds:moon_altar", null).confidence());
        catalog.updateFromMods(List.of(mod));
        assertTrue(catalog.isReady());
        assertEquals(OwnershipConfidence.CONFIRMED,
                catalog.resolveOwnership("arcane_wilds:moon_altar", null).confidence());
    }

    private static URL url(String raw) throws MalformedURLException {
        return URI.create(raw).toURL();
    }

    private static StubModInfo eldritchModWithoutBase() {
        return new StubModInfo(
                "eldritch_fauna", "eldritch_fauna", "Eldritch Fauna", "1.0.0", "Mobs",
                Map.of(), Map.of(), null, null, List.of(), "eldritch");
    }

    private static final class MapConfigurable implements IConfigurable {
        private final Map<String, Object> map;

        MapConfigurable(Map<String, Object> map) {
            this.map = map;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> Optional<T> getConfigElement(String... key) {
            if (key == null || key.length == 0 || map == null) {
                return Optional.empty();
            }
            return Optional.ofNullable((T) map.get(key[0]));
        }

        @Override
        public List<? extends IConfigurable> getConfigList(String... key) {
            return List.of();
        }
    }

    private static final class StubModFileInfo implements IModFileInfo {
        private final List<LanguageSpec> loaders;
        private final String moduleName;
        private final IConfigurable config;

        StubModFileInfo(List<String> loaderNames, String moduleName, Map<String, Object> fileConfig) {
            this.loaders = loaderNames.stream()
                    .map(n -> new LanguageSpec(n, (VersionRange) null))
                    .toList();
            this.moduleName = moduleName;
            this.config = new MapConfigurable(fileConfig);
        }

        @Override
        public List<IModInfo> getMods() {
            return List.of();
        }

        @Override
        public List<LanguageSpec> requiredLanguageLoaders() {
            return loaders;
        }

        @Override
        public boolean showAsResourcePack() {
            return false;
        }

        @Override
        public boolean showAsDataPack() {
            return false;
        }

        @Override
        public Map<String, Object> getFileProperties() {
            return Map.of();
        }

        @Override
        public String getLicense() {
            return "MIT";
        }

        @Override
        public String moduleName() {
            return moduleName;
        }

        @Override
        public String versionString() {
            return "1.0.0";
        }

        @Override
        public List<String> usesServices() {
            return List.of();
        }

        @Override
        public IModFile getFile() {
            return null;
        }

        @Override
        public IConfigurable getConfig() {
            return config;
        }
    }

    private static final class StubModInfo implements IModInfo {
        private final String modId;
        private final String namespace;
        private final String displayName;
        private final ArtifactVersion version;
        private final String description;
        private final IConfigurable config;
        private final IModFileInfo owningFile;
        private final Optional<URL> modUrl;
        private final Optional<URL> updateUrl;

        StubModInfo(
                String modId,
                String namespace,
                String displayName,
                String version,
                String description,
                Map<String, Object> modConfig,
                Map<String, Object> fileConfig,
                URL modUrl,
                URL updateUrl,
                List<String> loaders,
                String moduleName) {
            this.modId = modId;
            this.namespace = namespace;
            this.displayName = displayName;
            this.version = new DefaultArtifactVersion(version);
            this.description = description;
            this.config = new MapConfigurable(new LinkedHashMap<>(modConfig));
            this.owningFile = new StubModFileInfo(loaders, moduleName, fileConfig);
            this.modUrl = Optional.ofNullable(modUrl);
            this.updateUrl = Optional.ofNullable(updateUrl);
        }

        @Override
        public IModFileInfo getOwningFile() {
            return owningFile;
        }

        @Override
        public IModLanguageLoader getLoader() {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public String getModId() {
            return modId;
        }

        @Override
        public String getDisplayName() {
            return displayName;
        }

        @Override
        public String getDescription() {
            return description;
        }

        @Override
        public ArtifactVersion getVersion() {
            return version;
        }

        @Override
        public List<? extends ModVersion> getDependencies() {
            return List.of();
        }

        @Override
        public List<? extends ForgeFeature.Bound> getForgeFeatures() {
            return List.of();
        }

        @Override
        public String getNamespace() {
            return namespace;
        }

        @Override
        public Map<String, Object> getModProperties() {
            return Map.of();
        }

        @Override
        public Optional<URL> getUpdateURL() {
            return updateUrl;
        }

        @Override
        public Optional<URL> getModURL() {
            return modUrl;
        }

        @Override
        public Optional<String> getLogoFile() {
            return Optional.empty();
        }

        @Override
        public boolean getLogoBlur() {
            return true;
        }

        @Override
        public IConfigurable getConfig() {
            return config;
        }
    }

    private static class FaultyModInfo implements IModInfo {
        @Override
        public IModFileInfo getOwningFile() {
            throw new RuntimeException("faulty owning file");
        }

        @Override
        public IModLanguageLoader getLoader() {
            throw new RuntimeException("faulty loader");
        }

        @Override
        public String getModId() {
            return "faulty_mod";
        }

        @Override
        public String getDisplayName() {
            throw new RuntimeException("faulty display name");
        }

        @Override
        public String getDescription() {
            throw new RuntimeException("faulty description");
        }

        @Override
        public ArtifactVersion getVersion() {
            throw new RuntimeException("faulty version");
        }

        @Override
        public List<? extends ModVersion> getDependencies() {
            return List.of();
        }

        @Override
        public List<? extends ForgeFeature.Bound> getForgeFeatures() {
            return List.of();
        }

        @Override
        public String getNamespace() {
            throw new RuntimeException("faulty namespace");
        }

        @Override
        public Map<String, Object> getModProperties() {
            throw new RuntimeException("faulty props");
        }

        @Override
        public Optional<URL> getUpdateURL() {
            throw new RuntimeException("faulty update url");
        }

        @Override
        public Optional<URL> getModURL() {
            throw new RuntimeException("faulty mod url");
        }

        @Override
        public Optional<String> getLogoFile() {
            return Optional.empty();
        }

        @Override
        public boolean getLogoBlur() {
            return false;
        }

        @Override
        public IConfigurable getConfig() {
            throw new RuntimeException("faulty config");
        }
    }

    private static final class UnidentifiableModInfo extends FaultyModInfo {
        @Override
        public String getModId() {
            throw new RuntimeException("unreadable modId");
        }
    }
}
