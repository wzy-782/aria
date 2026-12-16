package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.AriaExplorationSavedData;
import com.aria.companion.game.ExplorationObservationRecorder;
import com.aria.companion.game.GenericObjectPerceptionCapture;
import com.aria.companion.game.InstalledModMetadataCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Live MC 1.21.1 + NeoForge 21.1.268 headless 22-mod integration tests for Team B Generic
 * Minecraft Perception, Generic Mod Discovery, Team F Lookup Handoff, Exploration Observations,
 * and end-to-end wire safety against real unadapted mods (Artifacts, Apotheosis, Patchouli,
 * Farmer's Delight).
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BGenericPerceptionGameTests {

    private BGenericPerceptionGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void b01LiveModDiscoveryAndRegistryCapture(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        long startNs = System.nanoTime();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 101L);
        long captureMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

        helper.assertTrue(capture.complete(), "Expected complete live 22-mod capture");
        List<InstalledModMetadata> installed = capture.installedMods();
        helper.assertTrue(installed.size() >= 20, "Expected >= 20 live FML mods, got " + installed.size());

        Map<String, InstalledModMetadata> byModId = new LinkedHashMap<>();
        for (InstalledModMetadata mod : installed) {
            byModId.put(mod.modId(), mod);
            String modStr = mod.toString();
            helper.assertTrue(!modStr.contains(".jar"), "Mod metadata must not leak .jar paths: " + modStr);
            helper.assertTrue(!modStr.contains("/home/"), "Mod metadata must not leak host paths: " + modStr);
        }

        // Verify unadapted third-party mods from the live 22-mod pack are discovered dynamically.
        for (String expectedMod : List.of("aria", "artifacts", "apotheosis", "patchouli", "farmersdelight")) {
            InstalledModMetadata meta = byModId.get(expectedMod);
            helper.assertTrue(meta != null, "Missing live FML mod: " + expectedMod);
            helper.assertTrue(meta.metadataPresent(), "Expected CONFIRMED metadata for " + expectedMod);
            helper.assertTrue(!meta.version().isBlank(), "Expected version for " + expectedMod);
            helper.assertTrue("1.21.1".equals(meta.minecraftVersion()), "Expected 1.21.1 mcVersion for " + expectedMod);
        }

        // Repeated ModList captures reuse cache without exception or drift.
        List<InstalledModMetadata> directSecond = InstalledModMetadataCapture.captureInstalledMods();
        helper.assertTrue(directSecond.size() == installed.size(), "Cached ModList size must match");

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(capture);
        try {
            helper.assertTrue(
                    knowledge.listInstalledMods().size() == installed.size(),
                    "Knowledge service must expose installedMods");
            helper.assertTrue(
                    knowledge.findInstalledMod("artifacts").isPresent(),
                    "Expected lookup hit for artifacts");

            ModOwnershipResolution artifactsRes = knowledge.resolveObjectOwnership("artifacts:umbrella", "");
            helper.assertTrue(
                    artifactsRes.confidence() == OwnershipConfidence.CONFIRMED
                            && "artifacts".equals(artifactsRes.modId()),
                    "Expected CONFIRMED artifacts ownership, got " + artifactsRes);

            ModOwnershipResolution sharedTagRes = knowledge.resolveObjectOwnership("c:ingots", "");
            helper.assertTrue(
                    sharedTagRes.confidence() == OwnershipConfidence.AMBIGUOUS,
                    "Expected AMBIGUOUS for shared convention namespace c:*, got " + sharedTagRes);

            ModOwnershipResolution uninstalledRes = knowledge.resolveObjectOwnership("unseenpack:ether_shard", "");
            helper.assertTrue(
                    uninstalledRes.confidence() == OwnershipConfidence.INFERRED,
                    "Expected INFERRED (never CONFIRMED) for uninstalled namespace, got " + uninstalledRes);
            helper.assertTrue(captureMs >= 0L, "Capture timing should be non-negative");
        } finally {
            knowledge.shutdown();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void b02RealVanillaAndUnadaptedModdedItemsBlocksAndUnopenedLoot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 102L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(capture);

        try {
            // 1. Real vanilla damaged item perception
            ItemStack damagedSword = new ItemStack(Items.DIAMOND_SWORD);
            damagedSword.setDamageValue(25);
            PerceivedObjectSnapshot swordSnap = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                    damagedSword, Item.TooltipContext.of(server.registryAccess()),
                    GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge));
            helper.assertTrue(
                    "minecraft:diamond_sword".equals(swordSnap.registryId())
                            && swordSnap.durabilityDamage() == 25
                            && swordSnap.durabilityMax() > 25
                            && swordSnap.ownership().confidence() == OwnershipConfidence.CONFIRMED,
                    "Vanilla damaged sword perception mismatch: " + swordSnap);

            // 2. Real unadapted modded items across loaded magic / book / RPG mods (no custom adapters)
            Item artifactsItem = findFirstItemForNamespace(List.of("artifacts:umbrella"), "artifacts");
            Item patchouliBook = findFirstItemForNamespace(List.of("patchouli:guide_book"), "patchouli");
            Item apotheosisItem = findFirstItemForNamespace(
                    List.of("apotheosis:gem_dust", "apotheosis:mythic_material"), "apotheosis");

            for (Map.Entry<String, Item> entry : Map.of(
                    "artifacts", artifactsItem,
                    "patchouli", patchouliBook,
                    "apotheosis", apotheosisItem).entrySet()) {
                Item modItem = entry.getValue();
                helper.assertTrue(modItem != null, "Expected registered item for mod " + entry.getKey());
                PerceivedObjectSnapshot snap = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                        new ItemStack(modItem),
                        Item.TooltipContext.of(server.registryAccess()),
                        GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge));
                helper.assertTrue(snap.isValidTarget(), "Expected valid item snapshot for " + entry.getKey());
                helper.assertTrue(entry.getKey().equals(snap.namespace()), "Expected ns=" + entry.getKey() + ", got " + snap);
                helper.assertTrue(
                        snap.ownership().confidence() == OwnershipConfidence.CONFIRMED
                                && entry.getKey().equals(snap.ownership().modId()),
                        "Expected CONFIRMED ownership for " + entry.getKey() + ", got " + snap.ownership());
            }

            // 3. Real modded block perception (Farmer's Delight / Create / Apotheosis without custom adapter)
            Block moddedBlock = findFirstBlockForNamespace(
                    List.of("farmersdelight:cutting_board", "create:basin"), "apotheosis");
            helper.assertTrue(moddedBlock != null, "Expected modded block in live 22-mod world");
            BlockPos absModBlock = helper.absolutePos(new BlockPos(2, 2, 2));
            level.setBlock(absModBlock, moddedBlock.defaultBlockState(), 3);
            PerceivedObjectSnapshot blockSnap = GenericObjectPerceptionCapture.captureTargetedBlock(
                    level, absModBlock, knowledge);
            ResourceLocation expectedBlockKey = BuiltInRegistries.BLOCK.getKey(moddedBlock);
            helper.assertTrue(
                    expectedBlockKey != null && expectedBlockKey.toString().equals(blockSnap.registryId()),
                    "Expected modded block registryId=" + expectedBlockKey + ", got " + blockSnap);
            helper.assertTrue(
                    blockSnap.ownership().confidence() == OwnershipConfidence.CONFIRMED,
                    "Expected CONFIRMED ownership for placed modded block: " + blockSnap.ownership());

            // 4. Unopened loot chest must remain restricted (never unpack or leak contents)
            BlockPos absLoot = helper.absolutePos(new BlockPos(3, 2, 2));
            level.setBlock(absLoot, Blocks.CHEST.defaultBlockState(), 3);
            ChestBlockEntity lootBe = (ChestBlockEntity) level.getBlockEntity(absLoot);
            helper.assertTrue(lootBe != null, "Expected ChestBlockEntity at loot pos");
            ResourceKey<LootTable> dungeonLoot = ResourceKey.create(
                    Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon"));
            lootBe.setLootTable(dungeonLoot, 77L);
            PerceivedObjectSnapshot lootSnap = GenericObjectPerceptionCapture.captureTargetedBlock(
                    level, absLoot, knowledge);
            helper.assertTrue(
                    lootSnap.unknownFields().contains("unopened_loot_container_restricted"),
                    "Unopened loot container must flag unopened_loot_container_restricted, got " + lootSnap);
            helper.assertTrue(
                    dungeonLoot.equals(lootBe.getLootTable()),
                    "Unopened lootTable must remain untouched");
        } finally {
            knowledge.shutdown();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void b03RealEntitiesNeutralCalmAngryHostileIdleAndAggressive(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 103L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(capture);

        Cow cow = null;
        Wolf wolf = null;
        Zombie zombie = null;
        Entity mimic = null;
        try {
            // 1. Passive cow
            cow = EntityType.COW.create(level);
            helper.assertTrue(cow != null, "Expected Cow entity");
            PerceivedObjectSnapshot cowSnap = GenericObjectPerceptionCapture.captureTargetedEntity(cow, knowledge);
            helper.assertTrue(
                    PerceivedObjectSnapshot.AGGRESSION_PASSIVE.equals(cowSnap.behaviorOrAggressionState())
                            && cowSnap.health() != null && cowSnap.maxHealth() != null,
                    "Cow perception mismatch: " + cowSnap);

            // 2. Wolf: calm neutral -> angry neutral -> tamed ally
            wolf = EntityType.WOLF.create(level);
            helper.assertTrue(wolf != null, "Expected Wolf entity");
            PerceivedObjectSnapshot calmWolf = GenericObjectPerceptionCapture.captureTargetedEntity(wolf, knowledge);
            helper.assertTrue(
                    PerceivedObjectSnapshot.AGGRESSION_NEUTRAL_CALM.equals(calmWolf.behaviorOrAggressionState()),
                    "Untamed calm wolf should be NEUTRAL_CALM, got " + calmWolf.behaviorOrAggressionState());

            wolf.setRemainingPersistentAngerTime(120);
            PerceivedObjectSnapshot angryWolf = GenericObjectPerceptionCapture.captureTargetedEntity(wolf, knowledge);
            helper.assertTrue(
                    PerceivedObjectSnapshot.AGGRESSION_ANGRY_NEUTRAL.equals(angryWolf.behaviorOrAggressionState()),
                    "Angry wolf should be ANGRY_NEUTRAL, got " + angryWolf.behaviorOrAggressionState());

            wolf.setRemainingPersistentAngerTime(0);
            wolf.setTame(true, true);
            PerceivedObjectSnapshot tamedWolf = GenericObjectPerceptionCapture.captureTargetedEntity(wolf, knowledge);
            helper.assertTrue(
                    PerceivedObjectSnapshot.AGGRESSION_TAMED_OR_ALLY.equals(tamedWolf.behaviorOrAggressionState()),
                    "Tamed wolf should be TAMED_OR_ALLY, got " + tamedWolf.behaviorOrAggressionState());

            // 3. Zombie: freshly created without target MUST be HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE
            zombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(zombie != null, "Expected Zombie entity");
            zombie.setTarget(null);
            zombie.setAggressive(false);
            PerceivedObjectSnapshot idleZombie = GenericObjectPerceptionCapture.captureTargetedEntity(zombie, knowledge);
            helper.assertTrue(
                    PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE.equals(idleZombie.behaviorOrAggressionState()),
                    "Idle zombie must NOT claim currently aggressive, got " + idleZombie.behaviorOrAggressionState());

            zombie.setAggressive(true);
            PerceivedObjectSnapshot aggroZombie = GenericObjectPerceptionCapture.captureTargetedEntity(zombie, knowledge);
            helper.assertTrue(
                    PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE.equals(aggroZombie.behaviorOrAggressionState()),
                    "Aggressive zombie should be CURRENTLY_AGGRESSIVE, got " + aggroZombie.behaviorOrAggressionState());

            // 4. Real modded entity (artifacts:mimic if registered) without any custom adapter
            ResourceLocation mimicKey = ResourceLocation.parse("artifacts:mimic");
            if (BuiltInRegistries.ENTITY_TYPE.containsKey(mimicKey)) {
                mimic = BuiltInRegistries.ENTITY_TYPE.get(mimicKey).create(level);
                if (mimic != null) {
                    PerceivedObjectSnapshot mimicSnap =
                            GenericObjectPerceptionCapture.captureTargetedEntity(mimic, knowledge);
                    helper.assertTrue(
                            "artifacts:mimic".equals(mimicSnap.registryId())
                                    && mimicSnap.ownership().confidence() == OwnershipConfidence.CONFIRMED
                                    && "artifacts".equals(mimicSnap.ownership().modId()),
                            "Expected CONFIRMED artifacts:mimic entity perception, got " + mimicSnap);
                }
            }

            // 5. Real player crosshair raycast via SnapshotCapture: target block vs empty sky (never invents)
            BlockPos targetPos = helper.absolutePos(new BlockPos(5, 2, 3));
            level.setBlock(targetPos, Blocks.STONE.defaultBlockState(), 3);
            BlockPos standPos = helper.absolutePos(new BlockPos(3, 2, 3));
            level.setBlock(standPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(standPos.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(helper.absolutePos(new BlockPos(4, 2, 3)), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(helper.absolutePos(new BlockPos(4, 3, 3)), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(helper.absolutePos(new BlockPos(5, 3, 3)), Blocks.AIR.defaultBlockState(), 3);

            UUID pUuid = UUID.randomUUID();
            ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(pUuid, "AriaRayTester"));
            SessionContext session = new SessionContext("sess-ray-" + pUuid, "save-ray", pUuid.toString());
            player.setPos(
                    standPos.getX() + 0.5,
                    standPos.getY() + 0.5 - player.getEyeHeight(),
                    standPos.getZ() + 0.5);
            player.setYRot(-90.0f); // +X toward (5, 2, 3)
            player.setYHeadRot(-90.0f);
            player.setXRot(0.0f);
            TurnGameContextCapture lookingAtStone = SnapshotCapture.captureTurnContextOnServerThread(
                    player, session, knowledge);
            helper.assertTrue(
                    "block".equals(lookingAtStone.targetKind())
                            && "minecraft:stone".equals(lookingAtStone.targetId())
                            && lookingAtStone.targetedObjectPerception() != null
                            && "minecraft:stone".equals(lookingAtStone.targetedObjectPerception().registryId()),
                    "Expected live crosshair hit on minecraft:stone, got kind=" + lookingAtStone.targetKind()
                            + " id=" + lookingAtStone.targetId());

            // Look straight up into clear open air (> TARGET_REACH_BLOCKS) -> must NOT substitute nearby stone block!
            for (int dy = 1; dy <= 8; dy++) {
                level.setBlock(standPos.above(dy), Blocks.AIR.defaultBlockState(), 3);
            }
            player.setXRot(-90.0f);
            TurnGameContextCapture lookingAtSky = SnapshotCapture.captureTurnContextOnServerThread(
                    player, session, knowledge);
            helper.assertTrue(
                    "none".equals(lookingAtSky.targetKind()) && lookingAtSky.targetedObjectPerception() == null,
                    "Empty crosshair must remain empty, got kind=" + lookingAtSky.targetKind()
                            + " id=" + lookingAtSky.targetId());
        } finally {
            if (cow != null) cow.discard();
            if (wolf != null) wolf.discard();
            if (zombie != null) zombie.discard();
            if (mimic != null) mimic.discard();
            knowledge.shutdown();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void b04LiveExplorationPersistenceCrossPlayerIsolationAndE2EMockHttp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 104L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(capture);
        SaveScopedInventoryService inventoryService = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        SaveScopedExplorationService explorationService = new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        ExternalKnowledgeLookupPort lookupService = new DefaultExternalKnowledgeLookupService();

        UUID playerAUuid = UUID.randomUUID();
        UUID playerBUuid = UUID.randomUUID();
        String saveId = "gametest-exp-" + UUID.randomUUID();
        ServerPlayer playerA = FakePlayerFactory.get(level, new GameProfile(playerAUuid, "AriaExploreTester"));
        SessionContext sessA = new SessionContext("sess-exp-a", saveId, playerAUuid.toString());
        SessionContext sessB = new SessionContext("sess-exp-b", saveId, playerBUuid.toString());

        HttpServer mockHttp = null;
        AriaBridgeService bridge = null;
        Path tmpCfgDir = null;
        try {
            // 1. Live SavedData & ExplorationObservationRecorder persistence + zero coordinate / cross-player leak
            BlockPos standPos = helper.absolutePos(new BlockPos(2, 2, 2));
            playerA.setPos(standPos.getX() + 0.5, standPos.getY(), standPos.getZ() + 0.5);
            ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(explorationService, true);
            recorder.onPlayerLoggedIn(playerA, sessA);

            Item artifactsItem = findFirstItemForNamespace(List.of("artifacts:umbrella"), "artifacts");
            if (artifactsItem != null) {
                recorder.recordItemPickup(playerA, sessA, new ItemStack(artifactsItem, 1));
            }
            recorder.recordLandmark(
                    playerA,
                    sessA,
                    "test_ruin_outpost",
                    "Stone Ruin Outpost",
                    EncounterState.VISITED,
                    "observed_structure");

            // SavedData roundtrip without coords and strictly isolated from Player B
            AriaExplorationSavedData savedData = AriaExplorationSavedData.get(server);
            CompoundTag nbt = savedData.save(new CompoundTag(), server.registryAccess());
            String nbtStr = nbt.toString();
            helper.assertTrue(!nbtStr.contains("\"posX\"") && !nbtStr.contains("\"coordX\""), "Must not persist coords");

            SaveScopedExplorationService hydrated = new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
            savedData.hydratePort(hydrated, sessA);
            List<ExplorationObservation> aObs = hydrated.getVisibleObservations(sessA, null, 16);
            List<ExplorationObservation> bObs = hydrated.getVisibleObservations(sessB, null, 16);
            helper.assertTrue(!aObs.isEmpty(), "Expected hydrated observations for Player A");
            helper.assertTrue(bObs.isEmpty(), "Player B must NOT see Player A's exploration observations");
            helper.assertTrue(
                    aObs.stream().anyMatch(o -> o.kind() == ObservationKind.BIOME_VISITED),
                    "Expected real BIOME_VISITED observation from live ServerLevel");
            helper.assertTrue(
                    aObs.stream().anyMatch(o -> "test_ruin_outpost".equals(o.registryId())
                            && o.encounterState() == EncounterState.VISITED),
                    "Expected VISITED landmark observation preserved across SavedData roundtrip");

            // 2. Prepare Player A holding modded item & looking at modded block vs empty sky for live E2E pipeline
            Block modBlock = findFirstBlockForNamespace(
                    List.of("farmersdelight:cutting_board", "create:basin"), "apotheosis");
            BlockPos targetPos = helper.absolutePos(new BlockPos(4, 2, 2));
            level.setBlock(targetPos, modBlock.defaultBlockState(), 3);
            level.setBlock(helper.absolutePos(new BlockPos(3, 2, 2)), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(helper.absolutePos(new BlockPos(3, 3, 2)), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(targetPos.above(), Blocks.AIR.defaultBlockState(), 3);

            playerA.setPos(
                    standPos.getX() + 0.5,
                    standPos.getY() + 0.5 - playerA.getEyeHeight(),
                    standPos.getZ() + 0.5);
            playerA.setYRot(-90.0f);
            playerA.setYHeadRot(-90.0f);
            playerA.setXRot(0.0f);
            if (artifactsItem != null) {
                playerA.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(artifactsItem, 1));
            }
            TurnGameContextCapture dualCtx = SnapshotCapture.captureTurnContextOnServerThread(
                    playerA, sessA, knowledge);

            playerA.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            TurnGameContextCapture blockOnlyCtx = SnapshotCapture.captureTurnContextOnServerThread(
                    playerA, sessA, knowledge);

            for (int dy = 1; dy <= 8; dy++) {
                level.setBlock(standPos.above(dy), Blocks.AIR.defaultBlockState(), 3);
            }
            playerA.setXRot(-90.0f);
            TurnGameContextCapture emptyBothCtx = SnapshotCapture.captureTurnContextOnServerThread(
                    playerA, sessA, knowledge);

            AtomicReference<String> lastHttpBody = new AtomicReference<>("");
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                lastHttpBody.set(body);
                String replyJson = """
                        {
                          "id": "chatcmpl-team-b-gt",
                          "usage": {"prompt_tokens": 180, "completion_tokens": 24},
                          "choices": [{
                            "index": 0,
                            "message": {
                              "role": "assistant",
                              "content": "{\\"dialogue\\":\\"已收到感知上下文。\\",\\"overhead_bubble\\":\\"已核实\\"}"
                            }
                          }]
                        }
                        """;
                byte[] bytes = replyJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            });
            mockHttp.start();

            tmpCfgDir = Files.createTempDirectory("aria_team_b_gt_");
            CloudConfigManager cfgManager = new CloudConfigManager(
                    NativeRuntimeMode.JAVA_LIVE, tmpCfgDir.resolve("aria-cloud.json"));
            cfgManager.saveConfiguration(
                    new CloudProviderConfig(
                            CloudProviderPreset.OPENAI_COMPATIBLE,
                            "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1",
                            "gpt-4.1-mini",
                            5_000,
                            512),
                    "sk-team-b-gametest-mock-only",
                    false);

            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                    knowledge, inventoryService, new DefaultInformationVisibilityPolicy(),
                    null, lookupService, explorationService);

            AtomicReference<TurnGameContextCapture> ctxRef = new AtomicReference<>(dualCtx);
            bridge = McRegistrationHooks.createBridgeService(
                    AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000),
                    cfgManager,
                    evidenceProvider);
            bridge.setGameBridge(new GameThreadBridge() {
                @Override
                public void runOnServerThread(Runnable task) {
                    if (server.isSameThread()) {
                        task.run();
                    } else {
                        server.execute(task);
                    }
                }

                @Override
                public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(null);
                }

                @Override
                public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(ctxRef.get());
                }

                @Override
                public ApplyOutcome applyCompanionActionOnServerThread(
                        SessionContext s, AllowedActionType action, String reason) {
                    return ApplyOutcome.APPLIED;
                }

                @Override
                public boolean summonOrCallCompanion(SessionContext s) {
                    return false;
                }

                @Override
                public void showOverheadBubbleOnCompanion(SessionContext s, String bubbleText, long durationMs) {}

                @Override
                public boolean isSessionStillCurrent(SessionContext s) {
                    return sessA.equals(s);
                }
            });
            bridge.onSessionStarted(sessA);

            AtomicReference<CountDownLatch> latchRef = new AtomicReference<>();
            AtomicReference<String> errRef = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    CountDownLatch l = latchRef.get();
                    if (l != null) l.countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errRef.set(errorCode + ":" + userMessage);
                    CountDownLatch l = latchRef.get();
                    if (l != null) l.countDown();
                }

                @Override public void onPendingChanged(boolean pending, String activeRequestId) {}
                @Override public void onConnectionStateChanged(com.aria.companion.protocol.ConnectionState s, String d) {}
                @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}
                @Override public void onSessionChanged(SessionContext newSession) {}
            });

            // Turn 1: Ambiguous "这是什么？" with both held item + targeted modded block
            ctxRef.set(dualCtx);
            JsonObject keAmbig = sendAndExtractKnowledgeEvidence(
                    helper, bridge, latchRef, errRef, lastHttpBody, "这是什么？");
            helper.assertTrue(
                    !keAmbig.has("resolved_subject_id")
                            || keAmbig.get("resolved_subject_id").getAsString().isEmpty(),
                    "Ambiguous dual target must NOT silently pick one: " + keAmbig);
            helper.assertTrue(
                    hasNoticeContaining(keAmbig, "歧义"),
                    "Ambiguous target must emit clarification notice: " + keAmbig);

            // Turn 2: Mod ownership on live modded block ("这个方块是哪个模组的？")
            ctxRef.set(blockOnlyCtx);
            JsonObject keMod = sendAndExtractKnowledgeEvidence(
                    helper, bridge, latchRef, errRef, lastHttpBody, "这个方块是哪个模组的？");
            helper.assertTrue(
                    hasNoticeContaining(keMod, "CONFIRMED"),
                    "Expected CONFIRMED ownership notice on wire for modded block: " + keMod);

            // Java bundle directly exposes PerceivedObjectSnapshot + ExternalKnowledgeLookupDescriptor
            KnowledgeEvidenceBundle javaBundle = evidenceProvider.resolveEvidence(
                    sessA, "这个方块是哪个模组的？", blockOnlyCtx);
            helper.assertTrue(
                    javaBundle.perceivedObjects().size() == 1
                            && javaBundle.perceivedObjects().get(0).objectKind() == PerceivedObjectKind.BLOCK,
                    "Expected BLOCK PerceivedObjectSnapshot in bundle");
            helper.assertTrue(
                    !javaBundle.externalLookupDescriptors().isEmpty()
                            && javaBundle.externalLookupDescriptors().get(0).urlsUntrusted()
                            && "CONFIRMED".equals(javaBundle.externalLookupDescriptors().get(0).ownershipConfidence()),
                    "Expected ExternalKnowledgeLookupDescriptor for Team F in bundle");

            // Turn 3: Empty crosshair "What am I looking at?" -> must NEVER invent a target
            ctxRef.set(emptyBothCtx);
            JsonObject keEmpty = sendAndExtractKnowledgeEvidence(
                    helper, bridge, latchRef, errRef, lastHttpBody, "What am I looking at?");
            helper.assertTrue(
                    (!keEmpty.has("resolved_subject_id")
                                    || keEmpty.get("resolved_subject_id").getAsString().isEmpty())
                            && "UNKNOWN".equals(keEmpty.getAsJsonObject("freshness").get("status").getAsString()),
                    "Empty crosshair must remain UNKNOWN with empty subject: " + keEmpty);

            // Turn 4: Exploration observations survive into wire & bundle without leaking player UUID
            JsonObject keExplore = sendAndExtractKnowledgeEvidence(
                    helper, bridge, latchRef, errRef, lastHttpBody,
                    "I remember seeing ruins earlier. What should I do next?");
            helper.assertTrue(
                    !lastHttpBody.get().contains(playerAUuid.toString()),
                    "Wire payload must NEVER leak player UUID");
            helper.assertTrue(
                    hasNoticeContaining(keExplore, "探索观察") || hasNoticeContaining(keExplore, "群系"),
                    "Exploration observations/biome must surface cleanly on wire: " + keExplore);
        } catch (IOException | InterruptedException ex) {
            helper.fail("GameTest E2E mock HTTP failed: " + ex.getMessage());
        } finally {
            if (bridge != null) bridge.shutdown();
            if (mockHttp != null) mockHttp.stop(0);
            knowledge.shutdown();
            if (tmpCfgDir != null) {
                try (Stream<Path> walk = Files.walk(tmpCfgDir)) {
                    walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                    });
                } catch (IOException ignored) {}
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void b05CodeReviewNoUndergroundLeakAndIntraChunkExploration(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 105L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(capture);
        SaveScopedExplorationService explorationService = new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        SaveScopedInventoryService inventoryService = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        ExternalKnowledgeLookupPort lookupService = new DefaultExternalKnowledgeLookupService();

        BlockPos origin = helper.absolutePos(new BlockPos(2, 2, 2));
        ChunkPos chunkPos = new ChunkPos(origin);
        LevelChunk chunk = level.getChunk(chunkPos.x, chunkPos.z);
        Map<Structure, StructureStart> prevStarts = new LinkedHashMap<>(chunk.getAllStarts());
        Map<Structure, LongSet> prevRefs = new LinkedHashMap<>(chunk.getAllReferences());

        Wolf customWolf = null;
        try {
            Registry<Structure> structureReg = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
            Structure stronghold = structureReg.stream().findFirst().orElseThrow();

            // Place two underground pieces separated by a gap inside the SAME loaded chunk (Y = -20..-12).
            int bx = chunkPos.getMinBlockX();
            int bz = chunkPos.getMinBlockZ();
            StructurePiece undergroundPieceA = dummyPiece(new BoundingBox(bx + 1, -20, bz + 1, bx + 5, -12, bz + 5));
            StructurePiece undergroundPieceB = dummyPiece(new BoundingBox(bx + 10, -20, bz + 10, bx + 14, -12, bz + 14));
            StructureStart mockStart = new StructureStart(
                    stronghold,
                    chunkPos,
                    0,
                    new PiecesContainer(List.of(undergroundPieceA, undergroundPieceB)));
            chunk.setStartForStructure(stronghold, mockStart);
            chunk.addReferenceForStructure(stronghold, chunkPos.toLong());

            UUID playerUuid = UUID.randomUUID();
            ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaCrTester"));
            SessionContext session = new SessionContext("sess-cr-" + playerUuid, "save-cr-" + playerUuid, playerUuid.toString());
            ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(explorationService, false);

            // 1. Surface directly above subterranean Piece A -> MUST NOT leak structure as OBSERVED/PUBLIC!
            player.setPos(bx + 3.5, 64.0, bz + 3.5);
            recorder.maybeRecordPlayerAreaOnTick(player, session, 0);
            List<ExplorationObservation> afterSurface = explorationService.getVisibleObservations(
                    session, ObservationKind.STRUCTURE_OBSERVED, 16);
            helper.assertTrue(
                    afterSurface.isEmpty(),
                    "P1: Walking above buried structure must NOT record/leak structure: " + afterSurface);

            // 2. Descend underground into SAME chunk between pieces (inside coarse start BoundingBox, outside pieces)
            player.setPos(bx + 8.5, -16.0, bz + 8.5);
            recorder.maybeRecordPlayerAreaOnTick(player, session, 20);
            List<ExplorationObservation> afterGap = explorationService.getVisibleObservations(
                    session, ObservationKind.STRUCTURE_OBSERVED, 16);
            helper.assertTrue(
                    afterGap.isEmpty(),
                    "P1: Standing outside actual pieces inside coarse start BoundingBox must NOT record structure: " + afterGap);

            // 3. Move inside subterranean Piece A in that SAME chunk -> P2 intra-chunk re-check MUST detect & record VISITED!
            player.setPos(bx + 3.5, -16.0, bz + 3.5);
            recorder.maybeRecordPlayerAreaOnTick(player, session, 40);
            List<ExplorationObservation> insidePiece = explorationService.getVisibleObservations(
                    session, ObservationKind.STRUCTURE_OBSERVED, 16);
            helper.assertTrue(
                    insidePiece.size() == 1 && insidePiece.get(0).encounterState() == EncounterState.VISITED,
                    "P2: Entering structure piece within same chunk must record VISITED, got " + insidePiece);

            // 4. P2: Custom-renamed item & name-tagged mob use canonical registry names in perception & Team F lookup
            ItemStack customSword = new ItemStack(Items.DIAMOND_SWORD, 1);
            customSword.set(DataComponents.CUSTOM_NAME, Component.literal("SecretPlayerVaultBlade"));
            player.setItemSlot(EquipmentSlot.MAINHAND, customSword);

            customWolf = EntityType.WOLF.create(level);
            helper.assertTrue(customWolf != null, "Expected Wolf");
            customWolf.setCustomName(Component.literal("SecretOwnerDogName"));

            PerceivedObjectSnapshot swordSnap = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                    customSword, net.minecraft.world.item.Item.TooltipContext.of(server.registryAccess()),
                    GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge));
            PerceivedObjectSnapshot wolfSnap = GenericObjectPerceptionCapture.captureTargetedEntity(
                    customWolf, knowledge);
            helper.assertTrue(
                    !swordSnap.displayName().contains("SecretPlayerVaultBlade")
                            && !wolfSnap.displayName().contains("SecretOwnerDogName"),
                    "Custom item/entity names must not enter PerceivedObjectSnapshot.displayName");

            recorder.recordItemPickup(player, session, customSword);
            recorder.recordEntityEncounter(player, session, customWolf);
            List<ExplorationObservation> itemObs = explorationService.getVisibleObservations(
                    session, ObservationKind.ITEM_OBSERVED, 16);
            List<ExplorationObservation> entityObs = explorationService.getVisibleObservations(
                    session, ObservationKind.ENTITY_ENCOUNTERED, 16);
            helper.assertTrue(
                    itemObs.stream().noneMatch(o -> o.displayName().contains("SecretPlayerVaultBlade"))
                            && entityObs.stream().noneMatch(o -> o.displayName().contains("SecretOwnerDogName")),
                    "Exploration observations must use canonical registry names");

            TurnGameContextCapture ctx = SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
            DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                    knowledge, inventoryService, new DefaultInformationVisibilityPolicy(),
                    null, lookupService, explorationService);
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(session, "What is this?", ctx);
            helper.assertTrue(
                    !bundle.perceivedObjects().isEmpty()
                            && !bundle.perceivedObjects().get(0).displayName().contains("SecretPlayerVaultBlade"),
                    "Turn perception must strip custom anvil name");

            KnowledgeEvidenceBundle ownershipBundle = provider.resolveEvidence(
                    session, "Which mod does this come from?", ctx);
            helper.assertTrue(
                    !ownershipBundle.externalLookupDescriptors().isEmpty()
                            && !ownershipBundle.externalLookupDescriptors().get(0).displayName().contains("SecretPlayerVaultBlade"),
                    "Team F lookup descriptor for renamed item must use canonical registry name");

            // Also verify renamed modded item & name-tagged mob canonicalize Team F descriptors.
            Item artifactsItem = findFirstItemForNamespace(List.of("artifacts:umbrella"), "artifacts");
            if (artifactsItem != null) {
                ItemStack renamedModItem = new ItemStack(artifactsItem, 1);
                renamedModItem.set(DataComponents.CUSTOM_NAME, Component.literal("SecretModRename888"));
                player.setItemSlot(EquipmentSlot.MAINHAND, renamedModItem);
                TurnGameContextCapture modCtx = SnapshotCapture.captureTurnContextOnServerThread(
                        player, session, knowledge);
                KnowledgeEvidenceBundle modBundle = provider.resolveEvidence(session, "What is this?", modCtx);
                helper.assertTrue(
                        !modBundle.externalLookupDescriptors().isEmpty()
                                && !modBundle.externalLookupDescriptors().get(0).displayName().contains("SecretModRename888"),
                        "Modded Team F lookup descriptor must use canonical registry name");
            }
            ExternalKnowledgeLookupPort.class.getName();
            var directWolfDesc = lookupService.buildDescriptorForObject(wolfSnap);
            helper.assertTrue(
                    directWolfDesc.isPresent()
                            && !directWolfDesc.get().displayName().contains("SecretOwnerDogName"),
                    "Name-tagged mob Team F lookup descriptor must use canonical EntityType name");
        } finally {
            if (customWolf != null) customWolf.discard();
            chunk.setAllStarts(prevStarts);
            chunk.setAllReferences(prevRefs);
            knowledge.shutdown();
        }
        helper.succeed();
    }

    private static StructurePiece dummyPiece(BoundingBox box) {
        return new StructurePiece(StructurePieceType.STRONGHOLD_FILLER_CORRIDOR, 0, box) {
            @Override
            protected void addAdditionalSaveData(
                    StructurePieceSerializationContext ctx, CompoundTag tag) {}

            @Override
            public void postProcess(
                    WorldGenLevel level,
                    StructureManager structureManager,
                    ChunkGenerator generator,
                    RandomSource random,
                    BoundingBox box2,
                    ChunkPos chunkPos,
                    BlockPos pos) {}
        };
    }

    private static JsonObject sendAndExtractKnowledgeEvidence(
            GameTestHelper helper,
            AriaBridgeService bridge,
            AtomicReference<CountDownLatch> latchRef,
            AtomicReference<String> errRef,
            AtomicReference<String> lastHttpBody,
            String question) throws InterruptedException {
        errRef.set("");
        lastHttpBody.set("");
        CountDownLatch latch = new CountDownLatch(1);
        latchRef.set(latch);
        bridge.sendMessage(question, false);
        helper.assertTrue(
                latch.await(8, TimeUnit.SECONDS),
                "Timed out awaiting mock reply for: " + question + " err=" + errRef.get());
        helper.assertTrue(errRef.get().isEmpty(), "Unexpected bridge error: " + errRef.get());
        JsonObject root = JsonParser.parseString(lastHttpBody.get()).getAsJsonObject();
        JsonArray messages = root.getAsJsonArray("messages");
        String userContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        JsonObject userCtx = JsonParser.parseString(userContent).getAsJsonObject();
        int outboundBytes = lastHttpBody.get().getBytes(StandardCharsets.UTF_8).length;
        helper.assertTrue(
                outboundBytes > 0 && outboundBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Outbound wire request out of bounds: " + outboundBytes);
        return userCtx.getAsJsonObject("knowledge_evidence");
    }

    private static boolean hasNoticeContaining(JsonObject ke, String fragment) {
        if (ke == null || !ke.has("context_notices")) {
            return false;
        }
        for (JsonElement el : ke.getAsJsonArray("context_notices")) {
            if (el != null && el.getAsString().contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    private static Item findFirstItemForNamespace(List<String> preferredIds, String fallbackNamespace) {
        for (String id : preferredIds) {
            ResourceLocation rl = ResourceLocation.parse(id);
            if (BuiltInRegistries.ITEM.containsKey(rl)) {
                return BuiltInRegistries.ITEM.get(rl);
            }
        }
        List<ResourceLocation> matches = new ArrayList<>();
        for (ResourceLocation rl : BuiltInRegistries.ITEM.keySet()) {
            if (fallbackNamespace.equals(rl.getNamespace().toLowerCase(Locale.ROOT))) {
                matches.add(rl);
            }
        }
        matches.sort(ResourceLocation::compareTo);
        return matches.isEmpty() ? null : BuiltInRegistries.ITEM.get(matches.get(0));
    }

    private static Block findFirstBlockForNamespace(List<String> preferredIds, String fallbackNamespace) {
        for (String id : preferredIds) {
            ResourceLocation rl = ResourceLocation.parse(id);
            if (BuiltInRegistries.BLOCK.containsKey(rl)) {
                return BuiltInRegistries.BLOCK.get(rl);
            }
        }
        List<ResourceLocation> matches = new ArrayList<>();
        for (ResourceLocation rl : BuiltInRegistries.BLOCK.keySet()) {
            if (fallbackNamespace.equals(rl.getNamespace().toLowerCase(Locale.ROOT))) {
                matches.add(rl);
            }
        }
        matches.sort(ResourceLocation::compareTo);
        return matches.isEmpty() ? null : BuiltInRegistries.BLOCK.get(matches.get(0));
    }
}
