package com.aria.companion.gametest;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaExplorationSavedData;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.ExplorationObservationRecorder;
import com.aria.companion.game.GenericObjectPerceptionCapture;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.aria.companion.tools.ObjectTargetingResolver;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live MC 1.21.1 + NeoForge 22-mod headless GameTests verifying Wave 3 clean target evidence,
 * companion/player target exclusion across all character appearances, occlusion/ambiguity/unloaded
 * chunk guards, wire serialization fallback, and legacy SavedData non-destructive filtering.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class W3TargetExclusionGameTests {

    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.w3_target_exclusion");
    private static final int BLOCK_FLAGS = 2;

    private W3TargetExclusionGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void w3_01CompanionAppearancesAndPlayerExcludedAcrossCaptureAndNearby(
            GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture runtimeCapture =
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 301L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(runtimeCapture);
        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());

        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        BlockPos base = new BlockPos(cp.getMinBlockX() + 6, origin.getY() + 4, cp.getMinBlockZ() + 6);

        UUID viewerUuid = UUID.randomUUID();
        UUID otherPlayerUuid = UUID.randomUUID();
        ServerPlayer viewer = FakePlayerFactory.get(level, new GameProfile(viewerUuid, "AriaW301Viewer"));
        FakePlayer otherPlayer = new FakePlayer(level, new GameProfile(otherPlayerUuid, "AriaW301OtherPlayer"));
        String saveId = "save-w301-" + viewerUuid;
        SessionContext session = new SessionContext("sess-w301-" + viewerUuid, saveId, viewerUuid.toString());

        AriaCompanionEntity companion = null;
        boolean otherPlayerAdded = false;
        try {
            clearAndBuildFloor(level, base, 5);
            BlockPos standPos = base.offset(0, 1, 0);
            BlockPos targetPos = base.offset(2, 1, 0);

            companion = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(companion != null, "Expected AriaCompanionEntity creation");
            companion.setOwnerUuid(viewerUuid);
            companion.setPos(targetPos.getX() + 0.5D, targetPos.getY(), targetPos.getZ() + 0.5D);
            level.addFreshEntity(companion);
            AriaWorldData.get(server).setCompanionUuid(viewerUuid, companion.getUUID());

            otherPlayer.setPos(targetPos.getX() + 0.5D, targetPos.getY(), targetPos.getZ() + 2.5D);
            level.addNewPlayer(otherPlayer);
            otherPlayerAdded = true;

            ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(explorationService, true);

            for (PlanningCompanionId appearance : PlanningCompanionId.values()) {
                companion.setActiveCharacter(appearance);
                aimPlayerAt(viewer, standPos, companion.getBoundingBox().getCenter());

                PerceivedObjectSnapshot directComp =
                        GenericObjectPerceptionCapture.captureTargetedEntity(companion, knowledge);
                helper.assertTrue(
                        directComp != null
                                && directComp.objectKind() == PerceivedObjectKind.UNKNOWN
                                && !directComp.isValidTarget()
                                && directComp.unknownFields().contains("companion_self_excluded"),
                        "Expected companion_self_excluded for appearance " + appearance + ", got " + directComp);

                PerceivedObjectSnapshot crosshairComp =
                        GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
                helper.assertTrue(
                        crosshairComp != null
                                && crosshairComp.objectKind() == PerceivedObjectKind.UNKNOWN
                                && !crosshairComp.isValidTarget()
                                && crosshairComp.unknownFields().contains("companion_self_excluded"),
                        "Expected crosshair companion_self_excluded for appearance " + appearance + ", got " + crosshairComp);

                TurnGameContextCapture turnComp =
                        SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);
                helper.assertTrue(
                        "none".equals(turnComp.targetKind())
                                && turnComp.targetId().isEmpty()
                                && turnComp.targetedObjectPerception() != null
                                && !turnComp.targetedObjectPerception().isValidTarget()
                                && turnComp.unknownFields().contains("companion_self_excluded"),
                        "TurnGameContextCapture must exclude companion appearance " + appearance + ": " + turnComp);

                AriaProtocolModels.WorldSnapshot worldSnap = SnapshotCapture.captureOnServerThread(
                        viewer, session, List.of(), List.of(), List.of());
                helper.assertTrue(
                        "none".equals(worldSnap.target.kind)
                                && worldSnap.target.id.isEmpty()
                                && worldSnap.unknownFields.contains("companion_self_excluded"),
                        "WorldSnapshot.target must exclude companion appearance " + appearance);
                helper.assertTrue(
                        !worldSnap.nearbySummary.nearbyEntities.contains("aria:companion")
                                && !worldSnap.nearbySummary.nearbyEntities.contains("minecraft:player"),
                        "nearbyEntities must exclude companion and player: " + worldSnap.nearbySummary.nearbyEntities);
                helper.assertTrue(
                        worldSnap.nearbySummary.companionPresent
                                && worldSnap.nearbySummary.companionMode != null
                                && !worldSnap.nearbySummary.companionMode.isBlank()
                                && !"absent".equals(worldSnap.nearbySummary.companionMode)
                                && worldSnap.nearbySummary.companionDistance != null,
                        "WorldSnapshot companion status must remain populated: present="
                                + worldSnap.nearbySummary.companionPresent
                                + " mode=" + worldSnap.nearbySummary.companionMode
                                + " dist=" + worldSnap.nearbySummary.companionDistance);

                recorder.recordEntityEncounter(viewer, session, companion);
                recorder.recordTurnContextPerception(viewer, session, turnComp);
            }

            // Second ServerPlayer exclusion across all capture paths
            aimPlayerAt(viewer, standPos, otherPlayer.getBoundingBox().getCenter());
            PerceivedObjectSnapshot directPlayer =
                    GenericObjectPerceptionCapture.captureTargetedEntity(otherPlayer, knowledge);
            helper.assertTrue(
                    directPlayer != null
                            && directPlayer.objectKind() == PerceivedObjectKind.UNKNOWN
                            && directPlayer.unknownFields().contains("player_target_excluded"),
                    "Expected player_target_excluded for direct capture: " + directPlayer);

            PerceivedObjectSnapshot crosshairPlayer =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    crosshairPlayer != null
                            && crosshairPlayer.objectKind() == PerceivedObjectKind.UNKNOWN
                            && crosshairPlayer.unknownFields().contains("player_target_excluded"),
                    "Expected player_target_excluded for crosshair capture: " + crosshairPlayer);

            TurnGameContextCapture turnPlayer =
                    SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);
            helper.assertTrue(
                    "none".equals(turnPlayer.targetKind())
                            && turnPlayer.targetId().isEmpty()
                            && turnPlayer.unknownFields().contains("player_target_excluded"),
                    "TurnGameContextCapture must exclude other player: " + turnPlayer);

            AriaProtocolModels.WorldSnapshot playerWorldSnap = SnapshotCapture.captureOnServerThread(
                    viewer, session, List.of(), List.of(), List.of());
            helper.assertTrue(
                    "none".equals(playerWorldSnap.target.kind)
                            && playerWorldSnap.target.id.isEmpty()
                            && playerWorldSnap.unknownFields.contains("player_target_excluded"),
                    "WorldSnapshot.target must exclude other player");

            recorder.recordEntityEncounter(viewer, session, otherPlayer);
            recorder.recordTurnContextPerception(viewer, session, turnPlayer);

            List<ExplorationObservation> entityObs = explorationService.getVisibleObservations(
                    session, ObservationKind.ENTITY_ENCOUNTERED, 32);
            helper.assertTrue(
                    entityObs.stream().noneMatch(o -> "aria:companion".equals(o.registryId())
                            || "minecraft:player".equals(o.registryId())),
                    "ExplorationObservationRecorder must record zero companion/player entities: " + entityObs);
            List<ExplorationObservation> savedObs =
                    AriaExplorationSavedData.get(server).getObservationsForScope(saveId, viewerUuid);
            helper.assertTrue(
                    savedObs.stream().noneMatch(o -> "aria:companion".equals(o.registryId())
                            || "minecraft:player".equals(o.registryId())),
                    "AriaExplorationSavedData must persist zero companion/player entities: " + savedObs);

            LOGGER.info("[ARIA_W3_TARGET_GT] w3_01 PASS: 3 companion appearances + ServerPlayer excluded across perception/snapshot/exploration");
            helper.succeed();
        } finally {
            if (companion != null) {
                companion.discard();
            }
            if (otherPlayerAdded) {
                level.removePlayerImmediately(otherPlayer, Entity.RemovalReason.DISCARDED);
            }
            AriaExplorationSavedData.get(server).clearScope(saveId, viewerUuid);
            clearRegion(level, base, 5, -1, 4);
            knowledge.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void w3_02OcclusionAmbiguityAndUnloadedChunkBoundary(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture runtimeCapture =
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 302L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(runtimeCapture);

        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        BlockPos base = new BlockPos(cp.getMinBlockX() + 5, origin.getY() + 4, cp.getMinBlockZ() + 5);

        UUID viewerUuid = UUID.randomUUID();
        UUID blockerUuid = UUID.randomUUID();
        ServerPlayer viewer = FakePlayerFactory.get(level, new GameProfile(viewerUuid, "AriaW302Viewer"));
        FakePlayer blockingPlayer = new FakePlayer(level, new GameProfile(blockerUuid, "AriaW302Blocker"));
        SessionContext session = new SessionContext(
                "sess-w302-" + viewerUuid, "save-w302-" + viewerUuid, viewerUuid.toString());

        AriaCompanionEntity companion = null;
        Zombie zombie = null;
        Skeleton skeleton = null;
        boolean blockerAdded = false;
        try {
            clearAndBuildFloor(level, base, 6);
            BlockPos standPos = base.offset(0, 1, 0);
            BlockPos frontPos = base.offset(2, 1, 0);
            BlockPos rearPos = base.offset(4, 1, 0);

            companion = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(companion != null, "Expected AriaCompanionEntity");
            companion.setOwnerUuid(viewerUuid);
            companion.setPos(frontPos.getX() + 0.5D, frontPos.getY(), frontPos.getZ() + 0.5D);
            level.addFreshEntity(companion);

            zombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(zombie != null, "Expected Zombie");
            zombie.setInvulnerable(true);
            zombie.setPos(rearPos.getX() + 0.5D, rearPos.getY(), rearPos.getZ() + 0.5D);
            level.addFreshEntity(zombie);

            // 1. Companion blocking Zombie -> companion_self_excluded, NO fall-through
            aimPlayerAt(viewer, standPos, companion.getBoundingBox().getCenter());
            PerceivedObjectSnapshot compOverZombie =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    compOverZombie != null
                            && compOverZombie.objectKind() == PerceivedObjectKind.UNKNOWN
                            && compOverZombie.unknownFields().contains("companion_self_excluded"),
                    "Companion blocking Zombie must return companion_self_excluded, got " + compOverZombie);

            // 2. Companion blocking unopened loot Chest -> companion_self_excluded, loot untouched
            zombie.discard();
            zombie = null;
            level.setBlock(rearPos, Blocks.CHEST.defaultBlockState(), BLOCK_FLAGS);
            ChestBlockEntity lootBe = (ChestBlockEntity) level.getBlockEntity(rearPos);
            helper.assertTrue(lootBe != null, "Expected ChestBlockEntity");
            ResourceKey<LootTable> dungeonLoot = ResourceKey.create(
                    Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon"));
            lootBe.setLootTable(dungeonLoot, 99L);

            aimPlayerAt(viewer, standPos, Vec3.atCenterOf(rearPos));
            TurnGameContextCapture compOverLootTurn =
                    SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);
            helper.assertTrue(
                    "none".equals(compOverLootTurn.targetKind())
                            && compOverLootTurn.unknownFields().contains("companion_self_excluded")
                            && !compOverLootTurn.unknownFields().contains("unopened_loot_container_restricted")
                            && dungeonLoot.equals(lootBe.getLootTable()),
                    "Companion blocking unopened loot chest must not fall through: " + compOverLootTurn);

            // 3. Player blocking Zombie -> player_target_excluded, NO fall-through
            companion.discard();
            companion = null;
            level.setBlock(rearPos, Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            zombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(zombie != null, "Expected Zombie");
            zombie.setInvulnerable(true);
            zombie.setPos(rearPos.getX() + 0.5D, rearPos.getY(), rearPos.getZ() + 0.5D);
            level.addFreshEntity(zombie);

            blockingPlayer.setPos(frontPos.getX() + 0.5D, frontPos.getY(), frontPos.getZ() + 0.5D);
            level.addNewPlayer(blockingPlayer);
            blockerAdded = true;
            aimPlayerAt(viewer, standPos, blockingPlayer.getBoundingBox().getCenter());
            PerceivedObjectSnapshot playerOverZombie =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    playerOverZombie != null
                            && playerOverZombie.objectKind() == PerceivedObjectKind.UNKNOWN
                            && playerOverZombie.unknownFields().contains("player_target_excluded"),
                    "Player blocking Zombie must return player_target_excluded, got " + playerOverZombie);

            // 4. Ordinary Zombie in front of stone wall -> minecraft:zombie
            level.removePlayerImmediately(blockingPlayer, Entity.RemovalReason.DISCARDED);
            blockerAdded = false;
            level.setBlock(rearPos, Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            level.setBlock(rearPos.above(), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            zombie.setPos(frontPos.getX() + 0.5D, frontPos.getY(), frontPos.getZ() + 0.5D);
            aimPlayerAt(viewer, standPos, zombie.getBoundingBox().getCenter());
            PerceivedObjectSnapshot zombieBeforeWall =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    zombieBeforeWall != null
                            && zombieBeforeWall.objectKind() == PerceivedObjectKind.ENTITY
                            && "minecraft:zombie".equals(zombieBeforeWall.registryId()),
                    "Ordinary Zombie in front of stone wall must resolve to minecraft:zombie, got " + zombieBeforeWall);

            // 5. Stone wall blocking Zombie -> minecraft:stone
            level.setBlock(frontPos, Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            level.setBlock(frontPos.above(), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            zombie.setPos(rearPos.getX() + 0.5D, rearPos.getY(), rearPos.getZ() + 0.5D);
            level.setBlock(rearPos, Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            level.setBlock(rearPos.above(), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            aimPlayerAt(viewer, standPos, Vec3.atCenterOf(frontPos.above()));
            PerceivedObjectSnapshot wallBeforeZombie =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    wallBeforeZombie != null
                            && wallBeforeZombie.objectKind() == PerceivedObjectKind.BLOCK
                            && "minecraft:stone".equals(wallBeforeZombie.registryId()),
                    "Stone wall blocking Zombie must resolve to minecraft:stone, got " + wallBeforeZombie);

            // 6. Ambiguous overlapping Zombie + Skeleton at identical position -> target_ray_ambiguous
            level.setBlock(frontPos, Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            level.setBlock(frontPos.above(), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            zombie.setPos(frontPos.getX() + 0.5D, frontPos.getY(), frontPos.getZ() + 0.5D);
            skeleton = EntityType.SKELETON.create(level);
            helper.assertTrue(skeleton != null, "Expected Skeleton");
            skeleton.setInvulnerable(true);
            skeleton.setPos(frontPos.getX() + 0.5D, frontPos.getY(), frontPos.getZ() + 0.5D);
            level.addFreshEntity(skeleton);

            aimPlayerAt(viewer, standPos, zombie.getBoundingBox().getCenter());
            PerceivedObjectSnapshot ambiguousAim =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    ambiguousAim != null
                            && ambiguousAim.objectKind() == PerceivedObjectKind.UNKNOWN
                            && ambiguousAim.unknownFields().contains("target_ray_ambiguous"),
                    "Overlapping Zombie + Skeleton must return target_ray_ambiguous, got " + ambiguousAim);

            // 7. Real unloaded chunk boundary without force-loading chunks
            int unloadedCx = cp.x + 1;
            boolean foundBoundary = false;
            for (int dx = 1; dx <= 64; dx++) {
                if (level.getChunkSource().getChunkNow(cp.x + dx, cp.z) == null
                        && level.getChunkSource().getChunkNow(cp.x + dx - 1, cp.z) != null) {
                    unloadedCx = cp.x + dx;
                    foundBoundary = true;
                    break;
                }
            }
            helper.assertTrue(foundBoundary, "Expected a loaded->unloaded chunk boundary within +64 chunks");
            int cz = cp.z;
            BlockPos unloadedProbe = new BlockPos(unloadedCx * 16 + 2, 200, cz * 16 + 8);
            helper.assertTrue(
                    level.getChunkSource().getChunkNow(unloadedCx, cz) == null && !level.isLoaded(unloadedProbe),
                    "Precondition: target chunk must start unloaded: " + unloadedCx + "," + cz);

            double boundaryStandX = unloadedCx * 16.0D - 1.5D;
            double boundaryZ = cz * 16.0D + 8.5D;
            viewer.setPos(boundaryStandX, 200.0D, boundaryZ);
            viewer.setYRot(-90.0F); // +X into unloaded chunk
            viewer.setYHeadRot(-90.0F);
            viewer.setXRot(0.0F);

            PerceivedObjectSnapshot unloadedCrosshair =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            TurnGameContextCapture unloadedTurn =
                    SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);

            helper.assertTrue(
                    level.getChunkSource().getChunkNow(unloadedCx, cz) == null && !level.isLoaded(unloadedProbe),
                    "Raycast across chunk boundary must NEVER force-load unloaded chunk");
            helper.assertTrue(
                    unloadedCrosshair != null
                            && unloadedCrosshair.objectKind() == PerceivedObjectKind.UNKNOWN
                            && unloadedCrosshair.unknownFields().contains("chunk_unloaded"),
                    "Expected chunk_unloaded crosshair snapshot, got " + unloadedCrosshair);
            helper.assertTrue(
                    unloadedTurn.unknownFields().contains("chunk_unloaded")
                            && unloadedTurn.targetedObjectPerception() != null
                            && unloadedTurn.targetedObjectPerception().unknownFields().contains("chunk_unloaded"),
                    "Expected chunk_unloaded on TurnGameContextCapture: " + unloadedTurn);

            LOGGER.info("[ARIA_W3_TARGET_GT] w3_02 PASS: occlusion, wall, ambiguity, and unloaded boundary verified");
            helper.succeed();
        } finally {
            if (companion != null) companion.discard();
            if (zombie != null) zombie.discard();
            if (skeleton != null) skeleton.discard();
            if (blockerAdded) {
                level.removePlayerImmediately(blockingPlayer, Entity.RemovalReason.DISCARDED);
            }
            clearRegion(level, base, 6, -1, 4);
            knowledge.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void w3_03TurnEvidenceWireSerializationAndHeldItemFallback(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture runtimeCapture =
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 303L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(runtimeCapture);
        SaveScopedInventoryService inventoryService =
                new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        ExternalKnowledgeLookupPort lookupService = new DefaultExternalKnowledgeLookupService();
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventoryService, new DefaultInformationVisibilityPolicy(),
                null, lookupService, explorationService);

        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        BlockPos base = new BlockPos(cp.getMinBlockX() + 6, origin.getY() + 4, cp.getMinBlockZ() + 6);
        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaW303Wire"));
        SessionContext session = new SessionContext(
                "sess-w303-" + playerUuid, "save-w303-" + playerUuid, playerUuid.toString());

        HttpServer mockHttp = null;
        OpenAiCompatibleCloudProvider cloudProvider = null;
        AriaCompanionEntity companion = null;
        Zombie hiddenZombie = null;
        try {
            AtomicReference<String> lastHttpBody = new AtomicReference<>("");
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                lastHttpBody.set(body);
                String replyJson = """
                        {
                          "id": "chatcmpl-w3-target-excl",
                          "usage": {"prompt_tokens": 90, "completion_tokens": 18},
                          "choices": [{
                            "index": 0,
                            "message": {
                              "role": "assistant",
                              "content": "{\\"dialogue\\":\\"已按真实目标证据处理。\\",\\"overhead_bubble\\":\\"已核实\\"}"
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

            String baseUrl = "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1";
            SessionCredentialStore credStore = new SessionCredentialStore();
            credStore.setSessionCredential("sk-w3-gametest-mock-only", baseUrl);
            CloudProviderConfig cfg = new CloudProviderConfig(
                    CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", 5_000, 512);
            cloudProvider = new OpenAiCompatibleCloudProvider(() -> cfg, credStore);

            clearAndBuildFloor(level, base, 5);
            BlockPos standPos = base.offset(0, 1, 0);
            BlockPos compPos = base.offset(2, 1, 0);
            BlockPos zombiePos = base.offset(4, 1, 0);

            companion = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(companion != null, "Expected AriaCompanionEntity");
            companion.setOwnerUuid(playerUuid);
            companion.setPos(compPos.getX() + 0.5D, compPos.getY(), compPos.getZ() + 0.5D);
            level.addFreshEntity(companion);

            hiddenZombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(hiddenZombie != null, "Expected Zombie");
            hiddenZombie.setInvulnerable(true);
            hiddenZombie.setPos(zombiePos.getX() + 0.5D, zombiePos.getY(), zombiePos.getZ() + 0.5D);
            level.addFreshEntity(hiddenZombie);

            aimPlayerAt(player, standPos, companion.getBoundingBox().getCenter());

            // 1. Empty-handed query while companion blocks Zombie -> NO sight target & zero leaks on wire
            player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            TurnGameContextCapture emptyCtx =
                    SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
            ObjectTargetingResolver.TargetingResolution emptyRes =
                    ObjectTargetingResolver.resolve("What is this?", emptyCtx, knowledge);
            helper.assertTrue(
                    emptyRes.status() == ObjectTargetingResolver.ResolutionStatus.NO_HAND_OR_SIGHT_TARGET
                            && !emptyRes.hasResolvedTarget(),
                    "Expected NO_HAND_OR_SIGHT_TARGET, got " + emptyRes);
            KnowledgeEvidenceBundle emptyBundle =
                    evidenceProvider.resolveEvidence(session, "What is this?", emptyCtx);
            JsonObject emptyKe = sendTurnViaCloudProvider(
                    helper, cloudProvider, lastHttpBody, session, "req-w3-empty",
                    "What is this?", emptyCtx, emptyBundle);
            helper.assertTrue(
                    !emptyKe.has("perceived_objects") || emptyKe.getAsJsonArray("perceived_objects").isEmpty(),
                    "Empty-handed companion-occluded query must serialize zero perceived_objects: " + emptyKe);
            helper.assertTrue(
                    !lastHttpBody.get().contains("aria:companion")
                            && !lastHttpBody.get().contains("minecraft:zombie"),
                    "Wire payload must never leak companion or occluded zombie");

            // 2. Held real modded item (or vanilla fallback) + companion blocking Zombie -> held-item fallback
            Item heldItem = findFirstItemForNamespace(
                    List.of("farmersdelight:iron_knife", "artifacts:umbrella"), "farmersdelight");
            if (heldItem == null) {
                heldItem = Items.DIAMOND_PICKAXE;
            }
            String expectedHeldId = BuiltInRegistries.ITEM.getKey(heldItem).toString().toLowerCase(Locale.ROOT);
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(heldItem, 1));

            TurnGameContextCapture heldCtx =
                    SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
            for (String query : List.of("What is this?", "这是什么？")) {
                ObjectTargetingResolver.TargetingResolution heldRes =
                        ObjectTargetingResolver.resolve(query, heldCtx, knowledge);
                helper.assertTrue(
                        heldRes.status() == ObjectTargetingResolver.ResolutionStatus.RESOLVED_HAND_ITEM
                                && heldRes.hasResolvedTarget()
                                && expectedHeldId.equals(heldRes.primaryTarget().registryId()),
                        "Expected RESOLVED_HAND_ITEM=" + expectedHeldId + " for " + query + ", got " + heldRes);

                KnowledgeEvidenceBundle heldBundle = evidenceProvider.resolveEvidence(session, query, heldCtx);
                JsonObject heldKe = sendTurnViaCloudProvider(
                        helper, cloudProvider, lastHttpBody, session, "req-w3-held-" + query.hashCode(),
                        query, heldCtx, heldBundle);
                JsonArray perceivedArr = heldKe.getAsJsonArray("perceived_objects");
                helper.assertTrue(
                        perceivedArr != null && perceivedArr.size() == 1
                                && expectedHeldId.equals(perceivedArr.get(0).getAsJsonObject().get("registry_id").getAsString()),
                        "Expected single held perceived_object=" + expectedHeldId + ", got " + heldKe);
                helper.assertTrue(
                        !lastHttpBody.get().contains("aria:companion")
                                && !lastHttpBody.get().contains("minecraft:zombie"),
                        "Held fallback wire payload must not leak companion or occluded zombie");
            }

            LOGGER.info("[ARIA_W3_TARGET_GT] w3_03 PASS: wire evidence clean on empty-hand & held-item fallback ({})",
                    expectedHeldId);
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("w3_03 failed: " + ex.getMessage());
        } finally {
            if (companion != null) companion.discard();
            if (hiddenZombie != null) hiddenZombie.discard();
            if (cloudProvider != null) cloudProvider.shutdown();
            if (mockHttp != null) mockHttp.stop(0);
            clearRegion(level, base, 5, -1, 4);
            knowledge.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void w3_04ExplorationRecorderDedupNegativeControlsAndLegacySavedDataHydration(
            GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture runtimeCapture =
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 304L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(runtimeCapture);
        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        SaveScopedInventoryService inventoryService =
                new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventoryService, new DefaultInformationVisibilityPolicy(),
                null, new DefaultExternalKnowledgeLookupService(), explorationService);

        UUID playerUuid = UUID.randomUUID();
        UUID legacyUuid = UUID.randomUUID();
        String saveId = "save-w304-" + playerUuid;
        String legacySaveId = "save-w304-legacy-" + legacyUuid;
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaW304Recorder"));
        ServerPlayer legacyPlayer = FakePlayerFactory.get(level, new GameProfile(legacyUuid, "AriaW304Legacy"));
        SessionContext session = new SessionContext("sess-w304", saveId, playerUuid.toString());
        SessionContext legacySession = new SessionContext("sess-w304-legacy", legacySaveId, legacyUuid.toString());

        Zombie ariaNamedZombie = null;
        try {
            BlockPos standPos = helper.absolutePos(new BlockPos(2, 2, 2));
            player.setPos(standPos.getX() + 0.5D, standPos.getY(), standPos.getZ() + 0.5D);
            legacyPlayer.setPos(standPos.getX() + 0.5D, standPos.getY(), standPos.getZ() + 0.5D);

            ExplorationObservationRecorder recorder =
                    new ExplorationObservationRecorder(explorationService, true);

            // 1. Custom-named Zombie("Aria") recorded canonically & deduped across repeated encounters
            ariaNamedZombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(ariaNamedZombie != null, "Expected Zombie");
            ariaNamedZombie.setCustomName(Component.literal("Aria"));
            recorder.recordEntityEncounter(player, session, ariaNamedZombie);
            recorder.recordEntityEncounter(player, session, ariaNamedZombie);

            List<ExplorationObservation> entityObs = explorationService.getVisibleObservations(
                    session, ObservationKind.ENTITY_ENCOUNTERED, 16);
            helper.assertTrue(
                    entityObs.size() == 1
                            && "minecraft:zombie".equals(entityObs.get(0).registryId())
                            && entityObs.get(0).observationCount() == 2
                            && !"Aria".equals(entityObs.get(0).displayName()),
                    "Named Zombie('Aria') must be canonically recorded & deduped: " + entityObs);

            // 2. Real 22-mod item preserved
            Item realModdedItem = findFirstItemForNamespace(
                    List.of("artifacts:umbrella", "farmersdelight:iron_knife"), "artifacts");
            helper.assertTrue(realModdedItem != null, "Expected real modded item in 22-mod pack");
            String modItemId = BuiltInRegistries.ITEM.getKey(realModdedItem).toString().toLowerCase(Locale.ROOT);
            recorder.recordItemPickup(player, session, new ItemStack(realModdedItem, 1));
            List<ExplorationObservation> itemObs = explorationService.getVisibleObservations(
                    session, ObservationKind.ITEM_OBSERVED, 16);
            helper.assertTrue(
                    itemObs.stream().anyMatch(o -> modItemId.equals(o.registryId())),
                    "Real modded item must be recorded into ExplorationObservation: " + itemObs);

            // 3. Seed AriaExplorationSavedData with legacy "aria:aria_companion" + valid "minecraft:creeper",
            //    hydrate via hydratePlayerFromSavedData, verify non-destructive filtering
            AriaExplorationSavedData savedData = AriaExplorationSavedData.get(server);
            savedData.recordObservation(legacySession, new ExplorationObservation(
                    ObservationKind.ENTITY_ENCOUNTERED, "aria:aria_companion", "Aria", "aria",
                    "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                    VisibilityLevel.PUBLIC, 100L, 100L, 1, "legacy_companion"));
            savedData.recordObservation(legacySession, new ExplorationObservation(
                    ObservationKind.ENTITY_ENCOUNTERED, "aria:companion", "Aria", "aria",
                    "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                    VisibilityLevel.PUBLIC, 150L, 150L, 1, "canonical_companion"));
            savedData.recordObservation(legacySession, new ExplorationObservation(
                    ObservationKind.ENTITY_ENCOUNTERED, "minecraft:player", "Player", "minecraft",
                    "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                    VisibilityLevel.PUBLIC, 200L, 200L, 1, "player_obs"));
            savedData.recordObservation(legacySession, new ExplorationObservation(
                    ObservationKind.ENTITY_ENCOUNTERED, "minecraft:creeper", "Creeper", "minecraft",
                    "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                    VisibilityLevel.PUBLIC, 300L, 300L, 1, "entity_encountered"));

            recorder.hydratePlayerFromSavedData(server, legacySession);

            List<ExplorationObservation> hydrated =
                    explorationService.getVisibleObservations(legacySession, null, 32);
            List<String> hydratedIds = hydrated.stream().map(ExplorationObservation::registryId).toList();
            helper.assertTrue(
                    hydratedIds.contains("minecraft:creeper")
                            && !hydratedIds.contains("aria:aria_companion")
                            && !hydratedIds.contains("aria:companion")
                            && !hydratedIds.contains("minecraft:player"),
                    "Hydration must exclude legacy/current companion & player while preserving creeper: " + hydratedIds);

            TurnGameContextCapture ctx = SnapshotCapture.captureTurnContextOnServerThread(
                    legacyPlayer, legacySession, knowledge);
            KnowledgeEvidenceBundle exploreBundle = evidenceProvider.resolveEvidence(
                    legacySession, "What have I explored and encountered so far?", ctx);
            List<String> bundleExpIds = exploreBundle.explorationObservations().stream()
                    .map(ExplorationObservation::registryId)
                    .toList();
            helper.assertTrue(
                    bundleExpIds.contains("minecraft:creeper")
                            && !bundleExpIds.contains("aria:aria_companion")
                            && !bundleExpIds.contains("aria:companion")
                            && !bundleExpIds.contains("minecraft:player"),
                    "Turn evidence exploration observations must exclude legacy/current companion & player: "
                            + bundleExpIds);

            List<ExplorationObservation> rawOnDisk = savedData.getObservationsForScope(legacySaveId, legacyUuid);
            List<String> diskIds = rawOnDisk.stream().map(ExplorationObservation::registryId).toList();
            helper.assertTrue(
                    diskIds.contains("aria:aria_companion") && diskIds.contains("minecraft:creeper"),
                    "Hydration must be non-destructive to AriaExplorationSavedData on disk: " + diskIds);

            LOGGER.info("[ARIA_W3_TARGET_GT] w3_04 PASS: dedup, negative controls, modded item, and non-destructive legacy SavedData hydration verified");
            helper.succeed();
        } finally {
            if (ariaNamedZombie != null) ariaNamedZombie.discard();
            AriaExplorationSavedData.get(server).clearScope(saveId, playerUuid);
            AriaExplorationSavedData.get(server).clearScope(legacySaveId, legacyUuid);
            knowledge.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void w3_05BoatCoPassengerAndZeroTBoundary(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        RuntimeKnowledgeCapture runtimeCapture =
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 305L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(runtimeCapture);
        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(explorationService, true);

        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        BlockPos base = new BlockPos(cp.getMinBlockX() + 6, origin.getY() + 4, cp.getMinBlockZ() + 6);
        UUID viewerUuid = UUID.randomUUID();
        String saveId = "save-w305-" + viewerUuid;
        GameProfile viewerProfile = new GameProfile(viewerUuid, "AriaW305Viewer");
        ServerPlayer viewer = new ServerPlayer(server, level, viewerProfile, ClientInformation.createDefault());
        viewer.connection = new FakePlayer(level, viewerProfile).connection;
        SessionContext session = new SessionContext("sess-w305-" + viewerUuid, saveId, viewerUuid.toString());

        Boat boat = null;
        AriaCompanionEntity companion = null;
        Zombie zombie = null;
        try {
            clearAndBuildFloor(level, base, 6);
            boat = EntityType.BOAT.create(level);
            helper.assertTrue(boat != null, "Expected Boat creation");
            boat.setPos(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
            boat.setYRot(-90.0F);
            level.addFreshEntity(boat);

            companion = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(companion != null, "Expected AriaCompanionEntity creation");
            companion.setOwnerUuid(viewerUuid);
            companion.setPos(boat.getX(), boat.getY(), boat.getZ());
            viewer.setPos(boat.getX(), boat.getY(), boat.getZ());
            level.addFreshEntity(companion);

            helper.assertTrue(
                    viewer.startRiding(boat, true) && companion.startRiding(boat, true),
                    "Expected viewer and companion riding same Boat");
            boat.positionRider(viewer);
            boat.positionRider(companion);
            helper.assertTrue(
                    viewer.getRootVehicle() == boat
                            && companion.getRootVehicle() == boat
                            && !companion.canRiderInteract(),
                    "Same-Boat co-passenger precondition failed");

            double dx = companion.getX() - viewer.getX();
            double dz = companion.getZ() - viewer.getZ();
            helper.assertTrue(dx * dx + dz * dz > 0.01D, "Expected distinct Boat seat offsets");
            float towardYaw = (float) (Math.atan2(-dx, dz) * (180.0D / Math.PI));
            viewer.setYRot(towardYaw);
            viewer.setYHeadRot(towardYaw);
            viewer.setXRot(0.0F);

            Vec3 look = viewer.getViewVector(1.0F);
            zombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(zombie != null, "Expected Zombie creation");
            zombie.setInvulnerable(true);
            zombie.setPos(viewer.getX() + look.x * 3.0D, boat.getY(), viewer.getZ() + look.z * 3.0D);
            level.addFreshEntity(zombie);

            PerceivedObjectSnapshot boatCompCrosshair =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            helper.assertTrue(
                    boatCompCrosshair != null
                            && boatCompCrosshair.objectKind() == PerceivedObjectKind.UNKNOWN
                            && boatCompCrosshair.unknownFields().contains("companion_self_excluded"),
                    "Same-Boat companion must block Zombie behind: " + boatCompCrosshair);

            TurnGameContextCapture boatCompTurn =
                    SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);
            helper.assertTrue(
                    "none".equals(boatCompTurn.targetKind())
                            && boatCompTurn.targetId().isEmpty()
                            && boatCompTurn.unknownFields().contains("companion_self_excluded"),
                    "TurnGameContextCapture must exclude Boat companion without Zombie leak: " + boatCompTurn);

            AriaProtocolModels.WorldSnapshot boatWorldSnap = SnapshotCapture.captureOnServerThread(
                    viewer, session, List.of(), List.of(), List.of());
            helper.assertTrue(
                    "none".equals(boatWorldSnap.target.kind)
                            && boatWorldSnap.target.id.isEmpty()
                            && boatWorldSnap.unknownFields.contains("companion_self_excluded"),
                    "WorldSnapshot.target must exclude Boat companion without Zombie leak");

            recorder.recordEntityEncounter(viewer, session, companion);
            recorder.recordTurnContextPerception(viewer, session, boatCompTurn);

            // Non-occluding Boat control: look away from companion while both remain in same Boat
            float awayYaw = towardYaw + 180.0F;
            viewer.setYRot(awayYaw);
            viewer.setYHeadRot(awayYaw);
            viewer.setXRot(0.0F);
            Vec3 oppLook = viewer.getViewVector(1.0F);
            zombie.setPos(viewer.getX() + oppLook.x * 3.0D, boat.getY(), viewer.getZ() + oppLook.z * 3.0D);

            PerceivedObjectSnapshot nonOccludingCrosshair =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            TurnGameContextCapture nonOccludingTurn =
                    SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);
            AriaProtocolModels.WorldSnapshot nonOccludingWorld = SnapshotCapture.captureOnServerThread(
                    viewer, session, List.of(), List.of(), List.of());
            helper.assertTrue(
                    nonOccludingCrosshair != null
                            && nonOccludingCrosshair.objectKind() == PerceivedObjectKind.ENTITY
                            && "minecraft:zombie".equals(nonOccludingCrosshair.registryId())
                            && "entity".equals(nonOccludingTurn.targetKind())
                            && "minecraft:zombie".equals(nonOccludingTurn.targetId())
                            && "entity".equals(nonOccludingWorld.target.kind)
                            && "minecraft:zombie".equals(nonOccludingWorld.target.id),
                    "Non-occluding Boat co-passenger must allow Zombie hit: " + nonOccludingCrosshair);

            viewer.stopRiding();
            companion.stopRiding();

            // Exact t=0 chunk boundary: viewer in loaded chunk (loadedCx, cz) at x = loadedCx * 16.0 facing -X
            int unloadedCx = cp.x - 1;
            boolean foundBoundary = false;
            for (int step = 1; step <= 64; step++) {
                if (level.getChunkSource().getChunkNow(cp.x - step, cp.z) == null
                        && level.getChunkSource().getChunkNow(cp.x - step + 1, cp.z) != null) {
                    unloadedCx = cp.x - step;
                    foundBoundary = true;
                    break;
                }
            }
            helper.assertTrue(foundBoundary, "Expected loaded->unloaded chunk boundary within -64 chunks");
            int loadedCx = unloadedCx + 1;
            int cz = cp.z;
            BlockPos unloadedProbe = new BlockPos(unloadedCx * 16 + 15, 200, cz * 16 + 8);
            helper.assertTrue(
                    level.getChunkSource().getChunkNow(unloadedCx, cz) == null && !level.isLoaded(unloadedProbe),
                    "Precondition: boundary chunk must start unloaded: " + unloadedCx + "," + cz);

            viewer.setPos(loadedCx * 16.0D, 200.0D, cz * 16.0D + 8.5D);
            viewer.setYRot(90.0F);
            viewer.setYHeadRot(90.0F);
            viewer.setXRot(0.0F);

            PerceivedObjectSnapshot zeroTCrosshair =
                    GenericObjectPerceptionCapture.captureCrosshairTarget(viewer, knowledge);
            TurnGameContextCapture zeroTTurn =
                    SnapshotCapture.captureTurnContextOnServerThread(viewer, session, knowledge);
            AriaProtocolModels.WorldSnapshot zeroTWorld = SnapshotCapture.captureOnServerThread(
                    viewer, session, List.of(), List.of(), List.of());
            recorder.recordTurnContextPerception(viewer, session, zeroTTurn);

            helper.assertTrue(
                    level.getChunkSource().getChunkNow(unloadedCx, cz) == null && !level.isLoaded(unloadedProbe),
                    "Exact t=0 boundary capture must never load unloaded chunk");
            helper.assertTrue(
                    zeroTCrosshair != null
                            && zeroTCrosshair.objectKind() == PerceivedObjectKind.UNKNOWN
                            && zeroTCrosshair.unknownFields().contains("chunk_unloaded"),
                    "Expected chunk_unloaded crosshair at t=0 boundary, got " + zeroTCrosshair);
            helper.assertTrue(
                    zeroTTurn.unknownFields().contains("chunk_unloaded")
                            && zeroTTurn.targetedObjectPerception() != null
                            && zeroTTurn.targetedObjectPerception().unknownFields().contains("chunk_unloaded"),
                    "Expected chunk_unloaded on TurnGameContextCapture at t=0 boundary: " + zeroTTurn);
            helper.assertTrue(
                    "none".equals(zeroTWorld.target.kind)
                            && zeroTWorld.target.id.isEmpty()
                            && zeroTWorld.unknownFields.contains("chunk_unloaded"),
                    "Expected WorldSnapshot.target excluded with chunk_unloaded at t=0 boundary");

            List<ExplorationObservation> recordedVisible = explorationService.getVisibleObservations(session, null, 32);
            List<ExplorationObservation> persisted =
                    AriaExplorationSavedData.get(server).getObservationsForScope(saveId, viewerUuid);
            for (List<ExplorationObservation> obsList : List.of(recordedVisible, persisted)) {
                helper.assertTrue(
                        obsList.stream().noneMatch(o -> o.kind() == ObservationKind.ENTITY_ENCOUNTERED
                                || o.kind() == ObservationKind.BLOCK_OBSERVED),
                        "Recorder and SavedData must record zero entity/block leaks across Boat & t=0 boundary: "
                                + obsList);
            }

            LOGGER.info("[ARIA_W3_TARGET_GT] w3_05 PASS: live Boat co-passenger & t=0 unloaded boundary verified");
            helper.succeed();
        } finally {
            viewer.stopRiding();
            if (companion != null) {
                companion.stopRiding();
                companion.discard();
            }
            if (boat != null) boat.discard();
            if (zombie != null) zombie.discard();
            AriaExplorationSavedData.get(server).clearScope(saveId, viewerUuid);
            clearRegion(level, base, 6, -1, 4);
            knowledge.shutdown();
        }
    }

    private static JsonObject sendTurnViaCloudProvider(
            GameTestHelper helper,
            OpenAiCompatibleCloudProvider provider,
            AtomicReference<String> lastHttpBody,
            SessionContext session,
            String requestId,
            String question,
            TurnGameContextCapture ctx,
            KnowledgeEvidenceBundle bundle) throws Exception {
        lastHttpBody.set("");
        NativeTurnRequest req = new NativeTurnRequest(
                requestId,
                session,
                question,
                false,
                ctx.mainHand().captureState(),
                ctx.mainHand().mainHandItem(),
                ctx.capturedAtMs(),
                ctx.dimension(),
                ctx.unknownFields(),
                bundle);
        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).get(8, TimeUnit.SECONDS);
        helper.assertTrue("ok".equals(reply.status), "Expected ok cloud reply, got " + reply.status);
        String body = lastHttpBody.get();
        int outboundBytes = body.getBytes(StandardCharsets.UTF_8).length;
        helper.assertTrue(
                outboundBytes > 0 && outboundBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Outbound wire request out of bounds: " + outboundBytes);
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray messages = root.getAsJsonArray("messages");
        String userContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        JsonObject userCtx = JsonParser.parseString(userContent).getAsJsonObject();
        JsonObject ke = userCtx.getAsJsonObject("knowledge_evidence");
        int keBytes = ke.toString().getBytes(StandardCharsets.UTF_8).length;
        helper.assertTrue(keBytes <= 18_432, "knowledge_evidence exceeded 18432 bytes: " + keBytes);
        return ke;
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

    private static void aimPlayerAt(ServerPlayer player, BlockPos standPos, Vec3 targetCenter) {
        player.setPos(standPos.getX() + 0.5D, standPos.getY(), standPos.getZ() + 0.5D);
        Vec3 eye = player.getEyePosition();
        Vec3 delta = targetCenter.subtract(eye);
        double horiz = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        float yaw = (float) (Math.atan2(-delta.x, delta.z) * (180.0D / Math.PI));
        float pitch = (float) (Math.atan2(-delta.y, horiz) * (180.0D / Math.PI));
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(pitch);
    }

    private static void clearAndBuildFloor(ServerLevel level, BlockPos center, int radiusXZ) {
        clearRegion(level, center, radiusXZ, -1, 4);
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            }
        }
    }

    private static void clearRegion(ServerLevel level, BlockPos center, int radiusXZ, int minDy, int maxDy) {
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                for (int dy = maxDy; dy >= minDy; dy--) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
    }
}
