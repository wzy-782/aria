package com.aria.companion.gametest;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AmbientObservationTracker;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaExplorationSavedData;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.CompanionPresencePolicy;
import com.aria.companion.game.ExplorationObservationRecorder;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.GenericObjectPerceptionCapture;
import com.aria.companion.game.NearbyConeEntityCapture;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.mojang.authlib.GameProfile;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Headless NeoForge 1.21.1 GameTests for Wave 3C:
 * - {@link GameEventCapture.LiveGameThreadBridge} nearby-entity capture gating & location context
 * - {@link AmbientObservationTracker} structure entry, login/respawn/dim-change baseline skipping,
 *   session dedup, {@code skipped_rate_limited} / {@code skipped_unconfigured} rollback, and visible
 *   vs walled-off {@code SpawnerBlock} / {@code TrialSpawnerBlock} detection with PII-safe summaries
 * - {@link AriaCompanionEntity} LOS-aware front-flank {@code findSafeSummonPositionNear},
 *   {@code stopRiding()} on {@code summonOrRecall}, {@code lerpTo} snap vs smooth, and {@code /aria status}
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave3CPerceptionEvidenceSummonGameTests {
    private static final int BLOCK_FLAGS = 2 | 16;
    private static final int CHUNK_PROMOTION_RING_RADIUS = 2;
    private static final int FORCED_TICKET_RADIUS = 3;
    private static final long CHUNK_ENTITY_TICKING_WAIT_MS = 15_000L;

    private Wave3CPerceptionEvidenceSummonGameTests() {}

    @GameTest(template = "empty", batch = "wave3c_01", timeoutTicks = 400)
    public static void wave3c_01GameEventCaptureNearbyPopulationRules(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos base = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        ServerPlayer player = registerListedFakePlayer(level, server, "AriaW3C01Capture");

        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext fallbackSession = new SessionContext("sess-w3c-gt01", worldData.getSaveId(), player.getUUID().toString());
        SessionContext activeSession = fallbackSession;
        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<Entity> spawned = new ArrayList<>();
        AriaBridgeService bridge = null;
        IEventBus localBus = null;
        AriaCompanionEntity companion = null;
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L));

        try {
            level.getChunk(base);
            buildStoneFloor(level, base.below(), 10, touchedBlocks);

            // Sheared white sheep at +Z (side, visible) -> expected in nearbyEntities with "白色".
            Sheep sideSheep = EntityType.SHEEP.create(level);
            helper.assertTrue(sideSheep != null, "Expected Sheep entity");
            sideSheep.setColor(DyeColor.WHITE);
            sideSheep.setSheared(true);
            sideSheep.moveTo(base.getX() + 0.5D, base.getY(), base.getZ() + 3.5D, 0.0F, 0.0F);
            sideSheep.setNoAi(true);
            sideSheep.setPersistenceRequired();
            level.addFreshEntity(sideSheep);
            spawned.add(sideSheep);

            bridge = new AriaBridgeService(new StubRuntime(), GameThreadBridge.NO_OP, Runnable::run);
            GameEventCapture capture = new GameEventCapture(bridge);
            capture.setModpackKnowledgePort(knowledge);
            localBus = BusBuilder.builder().build();
            capture.register(localBus);
            localBus.post(new ServerStartedEvent(server));
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(player));
            activeSession = bridge.getActiveSession().orElse(fallbackSession);

            // Remove any default companion spawned during simulated login before placing Aria at exact crosshair coords.
            AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID()).ifPresent(Entity::discard);

            // Owned companion standing directly East (+X) along player's initial crosshair ray.
            companion = spawnOwnedCompanion(
                    level, player, base.getX() + 2.5D, base.getY(), base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW, PlanningCompanionId.ARIA);
            worldData.setCompanionUuid(player.getUUID(), companion.getUUID());
            spawned.add(companion);

            GameThreadBridge liveBridge = extractGameBridge(bridge);

            // 1. Crosshair hitting Aria -> companion_self_excluded & targetKind == "none" -> nearbyEntities POPULATED.
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, -90.0F, 0.0F);
            GameThreadBridge.TurnServerCaptureResult onCompanion = liveBridge
                    .captureTurnContextForSendAsync(activeSession, null)
                    .get(10, TimeUnit.SECONDS);
            helper.assertTrue("none".equals(onCompanion.turnContext().targetKind()),
                    "Crosshair on Aria must resolve to targetKind=none, got "
                            + onCompanion.turnContext().targetKind());
            helper.assertTrue(
                    onCompanion.turnContext().unknownFields().contains("companion_self_excluded"),
                    "Expected companion_self_excluded in unknownFields: "
                            + onCompanion.turnContext().unknownFields());
            helper.assertTrue(
                    !onCompanion.nearbyEntitiesInView().isEmpty(),
                    "nearbyEntitiesInView must populate when crosshair hits Aria (companion_self_excluded)");
            helper.assertTrue(
                    onCompanion.nearbyEntitiesInView().stream()
                            .anyMatch(s -> "minecraft:sheep".equals(s.registryId())
                                    && s.interactionHint().contains("白色")),
                    "Expected sheared white sheep with '白色' hint in nearbyEntitiesInView: "
                            + onCompanion.nearbyEntitiesInView());
            helper.assertTrue(
                    onCompanion.nearbyEntitiesInView().stream()
                            .noneMatch(s -> "aria:companion".equals(s.registryId())
                                    || "minecraft:player".equals(s.registryId())),
                    "Companion/player must never appear in nearbyEntitiesInView");
            helper.assertTrue(
                    onCompanion.turnContext().currentBiomeDisplayName() != null
                            && !onCompanion.turnContext().currentBiomeDisplayName().isBlank(),
                    "Expected non-blank currentBiomeDisplayName");
            helper.assertTrue(
                    !onCompanion.turnContext().timeOfDay().isBlank()
                            && !onCompanion.turnContext().weather().isBlank(),
                    "Expected populated timeOfDay & weather");

            // 2. Move Aria aside, put Furnace block on crosshair -> targetKind == "block" -> nearbyEntities POPULATED.
            companion.moveTo(base.getX() + 0.5D, base.getY(), base.getZ() - 3.0D, 0.0F, 0.0F);
            rememberBlock(level, base.offset(4, 1, 0), Blocks.FURNACE.defaultBlockState(), touchedBlocks);
            GameThreadBridge.TurnServerCaptureResult onBlock = liveBridge
                    .captureTurnContextForSendAsync(activeSession, null)
                    .get(10, TimeUnit.SECONDS);
            helper.assertTrue("block".equals(onBlock.turnContext().targetKind()),
                    "Expected crosshair targetKind=block, got " + onBlock.turnContext().targetKind());
            helper.assertTrue(
                    !onBlock.nearbyEntitiesInView().isEmpty(),
                    "nearbyEntitiesInView must populate when crosshair hits a block");

            // 3. Remove Furnace, put Villager (height 1.95F > 1.62D eye level) on crosshair -> targetKind == "entity" -> nearbyEntities SKIPPED (empty).
            rememberBlock(level, base.offset(4, 1, 0), Blocks.AIR.defaultBlockState(), touchedBlocks);
            Villager frontVillager = EntityType.VILLAGER.create(level);
            helper.assertTrue(frontVillager != null, "Expected Villager entity");
            frontVillager.moveTo(base.getX() + 3.0D, base.getY(), base.getZ() + 0.5D, 0.0F, 0.0F);
            frontVillager.setNoAi(true);
            frontVillager.setPersistenceRequired();
            level.addFreshEntity(frontVillager);
            spawned.add(frontVillager);

            GameThreadBridge.TurnServerCaptureResult onEntity = liveBridge
                    .captureTurnContextForSendAsync(activeSession, null)
                    .get(10, TimeUnit.SECONDS);
            helper.assertTrue("entity".equals(onEntity.turnContext().targetKind()),
                    "Expected crosshair targetKind=entity, got " + onEntity.turnContext().targetKind());
            helper.assertTrue(onEntity.nearbyEntitiesInView().isEmpty(),
                    "nearbyEntitiesInView must be skipped when crosshair hits a normal entity, got "
                            + onEntity.nearbyEntitiesInView());

            // 4. Aim away into empty air with valid PinnedCrosshairTarget -> nearbyEntities SKIPPED (empty).
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, 90.0F, 0.0F); // West (-X)
            PinnedCrosshairTarget validSheepPin = new PinnedCrosshairTarget(
                    PerceivedObjectKind.ENTITY,
                    "minecraft:sheep",
                    sideSheep.getDisplayName().getString(),
                    "minecraft",
                    sideSheep.getX(),
                    sideSheep.getY(),
                    sideSheep.getZ(),
                    true,
                    3.0D,
                    System.currentTimeMillis(),
                    "gametest_pin");
            GameThreadBridge.TurnServerCaptureResult onPinned = liveBridge
                    .captureTurnContextForSendAsync(activeSession, validSheepPin)
                    .get(10, TimeUnit.SECONDS);
            helper.assertTrue(onPinned.reconciledPinnedTarget() != null,
                    "Expected reconciledPinnedTarget to validate nearby sheep pin");
            helper.assertTrue(onPinned.nearbyEntitiesInView().isEmpty(),
                    "nearbyEntitiesInView must be skipped when target is pinned, got "
                            + onPinned.nearbyEntitiesInView());
        } catch (Exception e) {
            helper.fail("wave3c_01 failed: " + e.getMessage());
            return;
        } finally {
            knowledge.shutdown();
            if (localBus != null) {
                localBus.post(new ServerStoppingEvent(server));
            }
            if (bridge != null) {
                bridge.shutdown();
            }
            cleanupPlayerAndBlocks(level, server, player, companion, activeSession, spawned, touchedBlocks);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave3c_02", timeoutTicks = 400)
    public static void wave3c_02AmbientStructureBaselineDedupAndSkippedRollback(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos pos0 = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        BlockPos pos1 = pos0.offset(32, 0, 0);
        BlockPos pos2 = pos0.offset(64, 0, 0);

        ServerPlayer player = registerListedFakePlayer(level, server, "AriaW3C02Struct");
        ServerPlayer player2 = registerListedFakePlayer(level, server, "AriaW3C02Bridge");
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w3c-gt02", worldData.getSaveId(), player.getUUID().toString());
        SessionContext activeSession2 = new SessionContext("sess-w3c-gt02b", worldData.getSaveId(), player2.getUUID().toString());

        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<Entity> spawned = new ArrayList<>();
        List<ChunkPos> forcedChunks = new ArrayList<>();
        Map<LevelChunk, Map<Structure, StructureStart>> savedStarts = new LinkedHashMap<>();
        Map<LevelChunk, Map<Structure, LongSet>> savedRefs = new LinkedHashMap<>();
        AriaBridgeService bridge = null;
        IEventBus localBus2 = null;
        AriaCompanionEntity companion = null;
        AriaCompanionEntity companion2 = null;

        try {
            for (BlockPos forceTarget : List.of(pos0, pos1, pos2)) {
                forceAndLoadChunkRing(level, new ChunkPos(forceTarget), forcedChunks);
            }
            awaitPositionsEntityTicking(
                    server, level, List.of(pos0, pos1, pos2), CHUNK_ENTITY_TICKING_WAIT_MS);
            helper.assertTrue(
                    level.isPositionEntityTicking(pos0)
                            && level.isPositionEntityTicking(pos1)
                            && level.isPositionEntityTicking(pos2),
                    "Expected pos0, pos1, and pos2 to reach entity-ticking status before structure checks");

            Registry<Structure> structureRegistry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
            List<Holder.Reference<Structure>> holders = structureRegistry.holders().limit(3).toList();
            helper.assertTrue(holders.size() >= 3, "Expected >= 3 registered structures, found " + holders.size());

            attachSyntheticStructure(level, pos0, holders.get(0).value(), savedStarts, savedRefs);
            attachSyntheticStructure(level, pos1, holders.get(1).value(), savedStarts, savedRefs);
            attachSyntheticStructure(level, pos2, holders.get(2).value(), savedStarts, savedRefs);

            helper.assertTrue(
                    !ExplorationObservationRecorder.detectOccupiedStructuresAtLoadedPos(level, pos0, 4).isEmpty(),
                    "Expected synthetic StructureStart to resolve via detectOccupiedStructuresAtLoadedPos");

            companion = spawnOwnedCompanion(
                    level, player, pos0.getX() + 1.5D, pos0.getY(), pos0.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW, PlanningCompanionId.ARIA);
            worldData.setCompanionUuid(player.getUUID(), companion.getUUID());
            spawned.add(companion);

            AtomicLong clockMs = new AtomicLong(100_000L);
            AmbientObservationTracker tracker =
                    new AmbientObservationTracker(clockMs::get, 0L, 60_000L, 20);

            // 1. Login baseline skips occupied baseline structure (pos0).
            positionPlayer(player, pos0.getX() + 0.5D, pos0.getY(), pos0.getZ() + 0.5D, 0.0F, 0.0F);
            tracker.recordLoginBaselineStructures(player);
            helper.assertTrue(
                    tracker.observeStructureEntryTracked(player, session, companion).isEmpty(),
                    "Login baseline structure must not emit ambient observation");

            // 2. Move into pos1 structure -> emits structure_or_landmark without PII, then dedups per session.
            positionPlayer(player, pos1.getX() + 0.5D, pos1.getY(), pos1.getZ() + 0.5D, 0.0F, 0.0F);
            companion.moveTo(pos1.getX() + 1.5D, pos1.getY(), pos1.getZ() + 0.5D, 0.0F, 0.0F);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> entered =
                    tracker.observeStructureEntryTracked(player, session, companion);
            helper.assertTrue(entered.isPresent(), "Expected structure entry to emit ambient observation");
            assertCleanStructureRequest(helper, entered.get().request(), pos1, player, session);
            helper.assertTrue(
                    tracker.observeStructureEntryTracked(player, session, companion).isEmpty(),
                    "Same structure in same session must dedup cleanly");

            // 3. Direct rollbackSkippedEmit restores pos2 structure slot cleanly.
            positionPlayer(player, pos2.getX() + 0.5D, pos2.getY(), pos2.getZ() + 0.5D, 0.0F, 0.0F);
            companion.moveTo(pos2.getX() + 1.5D, pos2.getY(), pos2.getZ() + 0.5D, 0.0F, 0.0F);
            AmbientObservationTracker.TrackedAmbientRequest beforeRollback =
                    tracker.observeStructureEntryTracked(player, session, companion).orElse(null);
            helper.assertTrue(beforeRollback != null, "Expected pos2 structure emit before rollback");
            tracker.rollbackSkippedEmit(beforeRollback);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> afterRollback =
                    tracker.observeStructureEntryTracked(player, session, companion);
            helper.assertTrue(afterRollback.isPresent(),
                    "rollbackSkippedEmit must restore ability to re-emit skipped structure");

            // 4. GameEventCapture end-to-end skipped_rate_limited & skipped_unconfigured rollback + respawn/dim-change baseline.
            StubRuntime scriptedAmbientRuntime = new StubRuntime();
            scriptedAmbientRuntime.queuedAmbientResults.add(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED));
            scriptedAmbientRuntime.queuedAmbientResults.add(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
            scriptedAmbientRuntime.queuedAmbientResults.add(AmbientReactionResult.ok(
                    "前方似乎有座古迹结构。", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null));

            bridge = new AriaBridgeService(scriptedAmbientRuntime, GameThreadBridge.NO_OP, Runnable::run);
            GameEventCapture gameEvents = new GameEventCapture(bridge);
            localBus2 = BusBuilder.builder().build();
            gameEvents.register(localBus2);
            localBus2.post(new ServerStartedEvent(server));
            localBus2.post(new PlayerEvent.PlayerLoggedInEvent(player2));
            activeSession2 = bridge.getActiveSession().orElse(activeSession2);
            AriaCompanionEntity.findOrDeduplicateCompanion(server, player2.getUUID()).ifPresent(Entity::discard);

            Field trackerField = GameEventCapture.class.getDeclaredField("ambientTracker");
            trackerField.setAccessible(true);
            AmbientObservationTracker gameTracker = (AmbientObservationTracker) trackerField.get(gameEvents);

            Method submitMethod = GameEventCapture.class.getDeclaredMethod(
                    "submitAmbientTrackedIfPresent", Optional.class);
            submitMethod.setAccessible(true);

            companion2 = spawnOwnedCompanion(
                    level, player2, pos1.getX() + 1.5D, pos1.getY(), pos1.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW, PlanningCompanionId.ARIA);
            worldData.setCompanionUuid(player2.getUUID(), companion2.getUUID());
            spawned.add(companion2);
            positionPlayer(player2, pos1.getX() + 0.5D, pos1.getY(), pos1.getZ() + 0.5D, 0.0F, 0.0F);
            awaitPositionsEntityTicking(
                    server, level, List.of(pos0, pos1, pos2), CHUNK_ENTITY_TICKING_WAIT_MS);
            helper.assertTrue(
                    level.isPositionEntityTicking(pos0)
                            && level.isPositionEntityTicking(pos1)
                            && level.isPositionEntityTicking(pos2),
                    "Expected pos0, pos1, and pos2 to be entity-ticking before ambient dispatch");
            helper.assertTrue(
                    CompanionPresencePolicy.evaluateWithCompanion(player2, server).result().present(),
                    "Expected player2 companion2 to be PRESENT before dispatching ambient checks");
            helper.assertTrue(
                    scriptedAmbientRuntime.queuedAmbientResults.size() == 3,
                    "Expected 3 queued ambient results before try1");

            // Attempt 1 -> skipped_rate_limited -> rolled back
            Optional<AmbientObservationTracker.TrackedAmbientRequest> try1 =
                    gameTracker.observeStructureEntryTracked(player2, activeSession2, companion2);
            helper.assertTrue(try1.isPresent(), "Expected attempt 1 before skipped_rate_limited");
            submitMethod.invoke(gameEvents, try1);
            awaitCondition(server, level, () -> scriptedAmbientRuntime.queuedAmbientResults.size() <= 2, 5_000L);
            helper.assertTrue(
                    scriptedAmbientRuntime.queuedAmbientResults.size() == 2,
                    "try1 must consume 1 queued ambient result (expected 2 remaining, got "
                            + scriptedAmbientRuntime.queuedAmbientResults.size() + ")");

            // Attempt 2 -> skipped_unconfigured -> rolled back (reset only 5s interval gate to test seenOnceKeys rollback)
            resetAmbientEmitInterval(gameTracker, player2.getUUID());
            Optional<AmbientObservationTracker.TrackedAmbientRequest> try2 =
                    gameTracker.observeStructureEntryTracked(player2, activeSession2, companion2);
            helper.assertTrue(try2.isPresent(),
                    "skipped_rate_limited rollback must allow immediate retry emit");
            submitMethod.invoke(gameEvents, try2);
            awaitCondition(server, level, () -> scriptedAmbientRuntime.queuedAmbientResults.size() <= 1, 5_000L);
            helper.assertTrue(
                    scriptedAmbientRuntime.queuedAmbientResults.size() == 1,
                    "try2 must consume 1 queued ambient result (expected 1 remaining, got "
                            + scriptedAmbientRuntime.queuedAmbientResults.size() + ")");

            // Attempt 3 -> ok -> consumed & deduped afterward
            resetAmbientEmitInterval(gameTracker, player2.getUUID());
            Optional<AmbientObservationTracker.TrackedAmbientRequest> try3 =
                    gameTracker.observeStructureEntryTracked(player2, activeSession2, companion2);
            helper.assertTrue(try3.isPresent(),
                    "skipped_unconfigured rollback must allow retry emit");
            submitMethod.invoke(gameEvents, try3);
            awaitCondition(server, level, () -> scriptedAmbientRuntime.queuedAmbientResults.isEmpty(), 5_000L);
            helper.assertTrue(
                    scriptedAmbientRuntime.queuedAmbientResults.isEmpty(),
                    "try3 must consume final queued ambient result (expected 0 remaining, got "
                            + scriptedAmbientRuntime.queuedAmbientResults.size() + ")");
            resetAmbientEmitInterval(gameTracker, player2.getUUID());
            helper.assertTrue(
                    gameTracker.observeStructureEntryTracked(player2, activeSession2, companion2).isEmpty(),
                    "Committed STATUS_OK structure emit must dedup afterward");

            // 5. Respawn and dimension-change hooks record occupied structures into baseline (no emit).
            Method onRespawnMethod = GameEventCapture.class.getDeclaredMethod(
                    "onPlayerRespawn", PlayerEvent.PlayerRespawnEvent.class);
            onRespawnMethod.setAccessible(true);
            Method onDimChangeMethod = GameEventCapture.class.getDeclaredMethod(
                    "onPlayerChangedDimension", PlayerEvent.PlayerChangedDimensionEvent.class);
            onDimChangeMethod.setAccessible(true);

            gameTracker.clearPlayer(player2.getUUID());
            positionPlayer(player2, pos0.getX() + 0.5D, pos0.getY(), pos0.getZ() + 0.5D, 0.0F, 0.0F);
            onRespawnMethod.invoke(gameEvents, new PlayerEvent.PlayerRespawnEvent(player2, false));
            helper.assertTrue(
                    gameTracker.observeStructureEntryTracked(player2, activeSession2, companion2).isEmpty(),
                    "onPlayerRespawn must record baseline structure so respawned player does not emit");

            gameTracker.clearPlayer(player2.getUUID());
            positionPlayer(player2, pos2.getX() + 0.5D, pos2.getY(), pos2.getZ() + 0.5D, 0.0F, 0.0F);
            onDimChangeMethod.invoke(
                    gameEvents,
                    new PlayerEvent.PlayerChangedDimensionEvent(player2, Level.NETHER, Level.OVERWORLD));
            helper.assertTrue(
                    gameTracker.observeStructureEntryTracked(player2, activeSession2, companion2).isEmpty(),
                    "onPlayerChangedDimension must record baseline structure so dim-arrival does not emit");
        } catch (Exception e) {
            helper.fail("wave3c_02 failed: " + e.getMessage());
            return;
        } finally {
            try {
                if (localBus2 != null) {
                    localBus2.post(new ServerStoppingEvent(server));
                }
                if (bridge != null) {
                    bridge.shutdown();
                }
                for (Map.Entry<LevelChunk, Map<Structure, StructureStart>> e : savedStarts.entrySet()) {
                    e.getKey().setAllStarts(e.getValue());
                }
                for (Map.Entry<LevelChunk, Map<Structure, LongSet>> e : savedRefs.entrySet()) {
                    e.getKey().setAllReferences(e.getValue());
                }
                cleanupPlayerAndBlocks(
                        level, server, player2, companion2, activeSession2, new ArrayList<>(), new ArrayList<>());
                cleanupPlayerAndBlocks(level, server, player, companion, session, spawned, touchedBlocks);
            } finally {
                releaseForcedChunks(level, forcedChunks);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave3c_03", timeoutTicks = 400)
    public static void wave3c_03AmbientVisibleAndWalledOffSpawnerTickAndInteract(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos base = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        ServerPlayer player = registerListedFakePlayer(level, server, "AriaW3C03Spawner");

        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w3c-gt03", worldData.getSaveId(), player.getUUID().toString());
        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<Entity> spawned = new ArrayList<>();
        AriaCompanionEntity companion = null;
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L));

        try {
            level.getChunk(base);
            level.getChunk(base.offset(16, 0, 0));
            level.getChunk(base.offset(-16, 0, 0));
            buildStoneFloor(level, base.below(), 16, touchedBlocks);
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, -90.0F, 0.0F);
            companion = spawnOwnedCompanion(
                    level, player, base.getX() + 1.5D, base.getY(), base.getZ() + 1.5D,
                    AriaCompanionMode.FOLLOW, PlanningCompanionId.ARIA);
            worldData.setCompanionUuid(player.getUUID(), companion.getUUID());
            spawned.add(companion);

            AtomicLong clockMs = new AtomicLong(200_000L);
            AmbientObservationTracker tracker =
                    new AmbientObservationTracker(clockMs::get, 0L, 60_000L, 20);
            var ownership = GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge);

            // 1. Walled-off SpawnerBlock within 12.0D encased in solid stone -> MUST NOT emit.
            BlockPos walledPos = base.offset(4, 1, 0);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos shell = walledPos.offset(dx, dy, dz);
                        BlockState st = (dx == 0 && dy == 0 && dz == 0)
                                ? Blocks.SPAWNER.defaultBlockState()
                                : Blocks.STONE.defaultBlockState();
                        rememberBlock(level, shell, st, touchedBlocks);
                    }
                }
            }
            // Also place a visible unobstructed spawner beyond 12.0D (14.0 blocks West) -> MUST NOT emit.
            BlockPos tooFarSpawner = base.offset(-14, 1, 0);
            level.getChunk(tooFarSpawner);
            rememberBlock(level, tooFarSpawner, Blocks.SPAWNER.defaultBlockState(), touchedBlocks);

            helper.assertTrue(
                    tracker.onVisibleSpawnerTickTracked(player, session, companion, knowledge, ownership).isEmpty(),
                    "Walled-off spawner and >12.0D spawner must never emit");

            // 2. Visible SpawnerBlock within 12.0D (6 blocks North -Z) -> emits structure_or_landmark without PII.
            BlockPos visibleSpawner = base.offset(0, 1, -6);
            rememberBlock(level, visibleSpawner, Blocks.SPAWNER.defaultBlockState(), touchedBlocks);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> spawnerTick =
                    tracker.onVisibleSpawnerTickTracked(player, session, companion, knowledge, ownership);
            helper.assertTrue(spawnerTick.isPresent(), "Visible SpawnerBlock within 12.0D must emit");
            assertCleanStructureRequest(helper, spawnerTick.get().request(), visibleSpawner, player, session);
            helper.assertTrue(
                    tracker.onVisibleSpawnerTickTracked(player, session, companion, knowledge, ownership).isEmpty(),
                    "Repeated tick on same visible SpawnerBlock must dedup");

            // 3. Visible TrialSpawnerBlock within 12.0D (5 blocks South +Z) -> emits structure_or_landmark.
            BlockPos visibleTrial = base.offset(0, 1, 5);
            rememberBlock(level, visibleTrial, Blocks.TRIAL_SPAWNER.defaultBlockState(), touchedBlocks);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> trialTick =
                    tracker.onVisibleSpawnerTickTracked(player, session, companion, knowledge, ownership);
            helper.assertTrue(trialTick.isPresent(), "Visible TrialSpawnerBlock within 12.0D must emit");
            assertCleanStructureRequest(helper, trialTick.get().request(), visibleTrial, player, session);

            // 4. Interacting with the already-seen visibleSpawner in chunk (cx, cz) stays chunk-deduped,
            //    while SpawnerBlock and TrialSpawnerBlock in neighbor chunk (cx - 1, cz) both emit.
            helper.assertTrue(
                    tracker.onBlockBreakOrInteractTracked(
                            player, session, level, visibleSpawner, companion, knowledge, ownership).isEmpty(),
                    "Interacting with already-seen SpawnerBlock in same chunk must share chunk-scoped dedup");

            positionPlayer(player, base.getX() - 6.5D, base.getY(), base.getZ() + 0.5D, 90.0F, 0.0F);
            companion.moveTo(base.getX() - 5.5D, base.getY(), base.getZ() + 1.5D, 0.0F, 0.0F);
            BlockPos interactSpawner = base.offset(-10, 1, 0);
            rememberBlock(level, interactSpawner, Blocks.SPAWNER.defaultBlockState(), touchedBlocks);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> interactSpawnerReq =
                    tracker.onBlockBreakOrInteractTracked(
                            player, session, level, interactSpawner, companion, knowledge, ownership);
            helper.assertTrue(interactSpawnerReq.isPresent(),
                    "Interact/break on SpawnerBlock in neighbor chunk must emit structure_or_landmark");
            assertCleanStructureRequest(
                    helper, interactSpawnerReq.get().request(), interactSpawner, player, session);

            BlockPos interactTrial = base.offset(-10, 1, -2);
            rememberBlock(level, interactTrial, Blocks.TRIAL_SPAWNER.defaultBlockState(), touchedBlocks);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> interactTrialReq =
                    tracker.onBlockBreakOrInteractTracked(
                            player, session, level, interactTrial, companion, knowledge, ownership);
            helper.assertTrue(interactTrialReq.isPresent(),
                    "Interact/break on TrialSpawnerBlock must emit structure_or_landmark");
            assertCleanStructureRequest(
                    helper, interactTrialReq.get().request(), interactTrial, player, session);
        } finally {
            knowledge.shutdown();
            cleanupPlayerAndBlocks(level, server, player, companion, session, spawned, touchedBlocks);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave3c_04", timeoutTicks = 400)
    public static void wave3c_04SummonLosFrontFlankStopRidingLerpAndStatus(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos base = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        List<String> statusReplies = new ArrayList<>();
        ServerPlayer player = registerMessageCapturingFakePlayer(level, server, "AriaW3C04Summon", statusReplies);

        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w3c-gt04", worldData.getSaveId(), player.getUUID().toString());
        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<Entity> spawned = new ArrayList<>();
        AriaCompanionEntity companion = null;

        try {
            level.getChunk(base);
            buildStoneFloor(level, base.below(), 10, touchedBlocks);
            // Facing East (+X).
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, -90.0F, 0.0F);

            // 1. Leave +Z tier-0 spots (2,1) & (2,2) open walkable floor, and place stone wall strictly between
            //    player and candidates at (1,0..2,1..2) -> must skip LOS-blocked +Z and pick -Z front-flank.
            List<BlockPos> wallA = List.of(
                    base.offset(1, 0, 1),
                    base.offset(1, 0, 2));
            for (BlockPos pillar : wallA) {
                for (int dy = 0; dy <= 2; dy++) {
                    rememberBlock(level, pillar.above(dy), Blocks.STONE.defaultBlockState(), touchedBlocks);
                }
            }
            helper.assertTrue(
                    AriaCompanionEntity.isSafeStandPos(level, base.offset(2, 0, 1))
                            && AriaCompanionEntity.isSafeStandPos(level, base.offset(2, 0, 2)),
                    "+Z candidate cells (2,1) and (2,2) must stay open walkable floor behind wallA");
            Vec3 chosenNorthFlank = AriaCompanionEntity.findSafeSummonPositionNear(level, player).orElse(null);
            helper.assertTrue(chosenNorthFlank != null,
                    "Expected LOS-clear safe summon position when +Z front-flank is walled off");
            BlockPos chosenBlockNorth = BlockPos.containing(chosenNorthFlank);
            helper.assertTrue(
                    chosenBlockNorth.getX() > base.getX() && chosenBlockNorth.getZ() < base.getZ(),
                    "Expected -Z front-flank spot when +Z is occluded, got " + chosenBlockNorth
                            + " vs base " + base);

            // Flip walls: clear +Z wall, leave -Z tier-0 spots (2,-1) & (2,-2) open walkable floor,
            // and place stone wall strictly between player and candidates at (1,0..2,-1..-2) ->
            // must reject LOS-blocked #1 spot (2,-1) and pick LOS-clear +Z front-flank (2,1)!
            restoreBlocks(level, touchedBlocks);
            buildStoneFloor(level, base.below(), 10, touchedBlocks);
            List<BlockPos> wallB = List.of(
                    base.offset(1, 0, -1),
                    base.offset(1, 0, -2));
            for (BlockPos pillar : wallB) {
                for (int dy = 0; dy <= 2; dy++) {
                    rememberBlock(level, pillar.above(dy), Blocks.STONE.defaultBlockState(), touchedBlocks);
                }
            }
            helper.assertTrue(
                    AriaCompanionEntity.isSafeStandPos(level, base.offset(2, 0, -1))
                            && AriaCompanionEntity.isSafeStandPos(level, base.offset(2, 0, -2)),
                    "-Z candidate cells (2,-1) and (2,-2) must stay open walkable floor behind wallB");
            Vec3 chosenSouthFlank = AriaCompanionEntity.findSafeSummonPositionNear(level, player).orElse(null);
            helper.assertTrue(chosenSouthFlank != null,
                    "Expected LOS-clear safe summon position when -Z front-flank is walled off");
            BlockPos chosenBlockSouth = BlockPos.containing(chosenSouthFlank);
            helper.assertTrue(
                    chosenBlockSouth.equals(base.offset(2, 0, 1)),
                    "Expected +Z front-flank spot (2,1) when -Z is occluded, got " + chosenBlockSouth
                            + " vs base " + base);

            // Verify no-LOS fallback still finds a safe stand pos when ALL safe spots around the player
            // are walled off from player's eye by a surrounding 1-block-radius ring.
            restoreBlocks(level, touchedBlocks);
            buildStoneFloor(level, base.below(), 10, touchedBlocks);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    for (int dy = 0; dy <= 2; dy++) {
                        rememberBlock(level, base.offset(dx, dy, dz), Blocks.STONE.defaultBlockState(), touchedBlocks);
                    }
                }
            }
            Vec3 fallbackNoLos = AriaCompanionEntity.findSafeSummonPositionNear(level, player).orElse(null);
            helper.assertTrue(fallbackNoLos != null,
                    "Expected no-LOS fallback to find a safe summon position when all spots are walled off");
            BlockPos fallbackBlock = BlockPos.containing(fallbackNoLos);
            helper.assertTrue(
                    AriaCompanionEntity.isSafeStandPos(level, fallbackBlock),
                    "No-LOS fallback position must satisfy isSafeStandPos: " + fallbackBlock);

            // Restore floor cleanly before mounting + recall test.
            restoreBlocks(level, touchedBlocks);
            buildStoneFloor(level, base.below(), 10, touchedBlocks);

            // 2. Companion mounted as Minecart passenger -> summonOrRecall must call stopRiding() and land safely.
            Minecart cart = new Minecart(EntityType.MINECART, level);
            cart.moveTo(base.getX() - 4.5D, base.getY(), base.getZ() - 4.5D, 0.0F, 0.0F);
            level.addFreshEntity(cart);
            spawned.add(cart);

            companion = spawnOwnedCompanion(
                    level, player, cart.getX(), cart.getY(), cart.getZ(),
                    AriaCompanionMode.STAY, PlanningCompanionId.ARIA);
            worldData.setCompanionUuid(player.getUUID(), companion.getUUID());
            spawned.add(companion);
            helper.assertTrue(companion.startRiding(cart, true), "Expected companion to mount Minecart");
            helper.assertTrue(companion.isPassenger(), "Expected companion.isPassenger() == true before recall");

            AriaCompanionEntity.SummonResult recall = AriaCompanionEntity.summonOrRecall(player);
            helper.assertTrue(recall.safeSpotFound() && recall.companion() == companion,
                    "Expected summonOrRecall to recall mounted companion safely");
            helper.assertTrue(!companion.isPassenger(),
                    "summonOrRecall must dismount companion via stopRiding()");
            helper.assertTrue(companion.blockPosition().getX() > base.getX(),
                    "Recalled companion must land in front-flank (+X), got " + companion.blockPosition());

            // 3. /aria status reports companion block coordinates and distance when present.
            statusReplies.clear();
            server.getCommands().performPrefixedCommand(
                    player.createCommandSourceStack(),
                    "/aria status");
            helper.assertTrue(!statusReplies.isEmpty(), "Expected /aria status to deliver feedback to player");
            String statusText = String.join("\n", statusReplies);
            BlockPos expectedPos = companion.blockPosition();
            int expectedDist = (int) Math.round(Math.sqrt(companion.distanceToSqr(player)));
            helper.assertTrue(
                    statusText.contains("(" + expectedPos.getX() + ", " + expectedPos.getY() + ", " + expectedPos.getZ() + ")"),
                    "Expected companion coordinates (" + expectedPos.getX() + ", " + expectedPos.getY()
                            + ", " + expectedPos.getZ() + ") in /aria status output: " + statusText);
            helper.assertTrue(
                    statusText.contains("距离:" + expectedDist + "格"),
                    "Expected '距离:" + expectedDist + "格' in /aria status output: " + statusText);

            // 4. lerpTo verification in live entity (>8 blocks snaps immediately, <=8 delegates smoothly).
            Field lerpStepsField = LivingEntity.class.getDeclaredField("lerpSteps");
            lerpStepsField.setAccessible(true);

            double startX = companion.getX();
            double startY = companion.getY();
            double startZ = companion.getZ();
            companion.lerpTo(startX + 12.0D, startY, startZ, 0.0F, 0.0F, 3);
            helper.assertTrue(
                    Math.abs(companion.getX() - (startX + 12.0D)) < 1.0E-6D
                            && lerpStepsField.getInt(companion) == 0,
                    "lerpTo > 8 blocks must snap immediately with lerpSteps == 0");

            companion.lerpTo(startX + 15.0D, startY, startZ, 0.0F, 0.0F, 3);
            helper.assertTrue(
                    lerpStepsField.getInt(companion) == 3
                            && Math.abs(companion.getX() - (startX + 12.0D)) < 1.0E-6D,
                    "lerpTo <= 8 blocks must delegate smoothly without instant teleport");
        } catch (Exception e) {
            helper.fail("wave3c_04 failed: " + e.getMessage());
            return;
        } finally {
            cleanupPlayerAndBlocks(level, server, player, companion, session, spawned, touchedBlocks);
        }
        helper.succeed();
    }

    private static GameThreadBridge extractGameBridge(AriaBridgeService service) {
        try {
            Field f = AriaBridgeService.class.getDeclaredField("gameBridge");
            f.setAccessible(true);
            return (GameThreadBridge) f.get(service);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to inspect AriaBridgeService.gameBridge", e);
        }
    }

    private static void resetAmbientEmitInterval(AmbientObservationTracker tracker, UUID playerUuid) {
        try {
            Field statesField = AmbientObservationTracker.class.getDeclaredField("playerStates");
            statesField.setAccessible(true);
            Map<?, ?> states = (Map<?, ?>) statesField.get(tracker);
            Object state = states.get(playerUuid);
            if (state == null) {
                return;
            }
            Field lastEmitField = state.getClass().getDeclaredField("lastEmitAtMs");
            lastEmitField.setAccessible(true);
            synchronized (state) {
                lastEmitField.setLong(state, Long.MIN_VALUE);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to reset AmbientObservationTracker.lastEmitAtMs", e);
        }
    }

    private static void assertCleanStructureRequest(
            GameTestHelper helper,
            AmbientReactionRequest req,
            BlockPos pos,
            ServerPlayer player,
            SessionContext session) {
        helper.assertTrue(
                AmbientObservationTracker.CATEGORY_STRUCTURE_OR_LANDMARK.equals(req.eventCategory()),
                "Expected structure_or_landmark category, got " + req.eventCategory());
        String summary = req.factSummary();
        helper.assertTrue(!summary.isBlank(), "Expected non-blank factSummary");
        helper.assertTrue(
                !summary.contains(player.getScoreboardName()) && !summary.contains(player.getUUID().toString()),
                "factSummary must not leak player name/UUID: " + summary);
        helper.assertTrue(
                !summary.contains(session.saveId()),
                "factSummary must not leak saveId: " + summary);
        String coordTriple = pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
        helper.assertTrue(
                !summary.contains(coordTriple)
                        && (Math.abs(pos.getX()) < 10 || !summary.matches(".*\\b" + Math.abs(pos.getX()) + "\\b.*")),
                "factSummary must not leak block coordinates (" + coordTriple + "): " + summary);
    }

    private static void attachSyntheticStructure(
            ServerLevel level,
            BlockPos pos,
            Structure structure,
            Map<LevelChunk, Map<Structure, StructureStart>> savedStarts,
            Map<LevelChunk, Map<Structure, LongSet>> savedRefs) {
        ChunkPos cp = new ChunkPos(pos);
        LevelChunk chunk = level.getChunk(cp.x, cp.z);
        savedStarts.computeIfAbsent(chunk, c -> new LinkedHashMap<>(c.getAllStarts()));
        savedRefs.computeIfAbsent(chunk, c -> {
            Map<Structure, LongSet> copy = new LinkedHashMap<>();
            c.getAllReferences().forEach((k, v) -> copy.put(k, new LongOpenHashSet(v)));
            return copy;
        });

        BoundingBox box = new BoundingBox(
                pos.getX() - 4, pos.getY() - 2, pos.getZ() - 4,
                pos.getX() + 4, pos.getY() + 6, pos.getZ() + 4);
        StructurePiece piece = new StructurePiece(StructurePieceType.MINE_SHAFT_ROOM, 0, box) {
            @Override
            protected void addAdditionalSaveData(
                    StructurePieceSerializationContext ctx, CompoundTag tag) {}

            @Override
            public void postProcess(
                    WorldGenLevel worldGen,
                    StructureManager structureManager,
                    ChunkGenerator generator,
                    RandomSource random,
                    BoundingBox chunkBox,
                    ChunkPos chunkPos,
                    BlockPos pivot) {}
        };
        StructureStart start = new StructureStart(structure, cp, 0, new PiecesContainer(List.of(piece)));
        chunk.setStartForStructure(structure, start);
        chunk.addReferenceForStructure(structure, cp.toLong());
    }

    private static void forceAndLoadChunkRing(
            ServerLevel targetLevel, ChunkPos center, List<ChunkPos> trackedForcedChunks) {
        List<ChunkPos> newlyForced = new ArrayList<>(25);
        for (int dx = -CHUNK_PROMOTION_RING_RADIUS; dx <= CHUNK_PROMOTION_RING_RADIUS; dx++) {
            for (int dz = -CHUNK_PROMOTION_RING_RADIUS; dz <= CHUNK_PROMOTION_RING_RADIUS; dz++) {
                ChunkPos cp = new ChunkPos(center.x + dx, center.z + dz);
                if (!trackedForcedChunks.contains(cp)) {
                    targetLevel.getChunkSource().addRegionTicket(
                            TicketType.FORCED, cp, FORCED_TICKET_RADIUS, cp, true);
                    trackedForcedChunks.add(cp);
                    newlyForced.add(cp);
                }
            }
        }
        for (ChunkPos cp : newlyForced) {
            targetLevel.getChunk(cp.x, cp.z);
        }
    }

    private static void releaseForcedChunks(ServerLevel targetLevel, List<ChunkPos> trackedForcedChunks) {
        for (ChunkPos cp : trackedForcedChunks) {
            try {
                targetLevel.getChunkSource().removeRegionTicket(
                        TicketType.FORCED, cp, FORCED_TICKET_RADIUS, cp, true);
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
        }
        trackedForcedChunks.clear();
    }

    private static void awaitPositionsEntityTicking(
            MinecraftServer server,
            ServerLevel level,
            List<BlockPos> positions,
            long maxWaitMs) {
        awaitCondition(server, level, () -> {
            for (BlockPos pos : positions) {
                if (!level.isPositionEntityTicking(pos)) {
                    return false;
                }
            }
            return true;
        }, maxWaitMs);
    }

    private static void awaitCondition(
            MinecraftServer server,
            ServerLevel level,
            BooleanSupplier condition,
            long maxWaitMs) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(500L, maxWaitMs));
        server.managedBlock(() -> {
            level.getChunkSource().pollTask();
            if (condition.getAsBoolean()) {
                return true;
            }
            if (System.nanoTime() >= deadlineNanos) {
                return true;
            }
            Thread.yield();
            return false;
        });
    }

    private static AriaCompanionEntity spawnOwnedCompanion(
            ServerLevel level,
            ServerPlayer owner,
            double x,
            double y,
            double z,
            AriaCompanionMode mode,
            PlanningCompanionId character) {
        AriaCompanionEntity companion = AriaEntities.ARIA_COMPANION.get().create(level);
        if (companion == null) {
            throw new IllegalStateException("Failed to create AriaCompanionEntity");
        }
        companion.moveTo(x, y, z, 0.0F, 0.0F);
        companion.setOwnerUuid(owner.getUUID());
        companion.setPersistenceRequired();
        companion.setCompanionMode(mode);
        companion.setActiveCharacter(character);
        level.addFreshEntity(companion);
        return companion;
    }

    private static void positionPlayer(
            ServerPlayer player, double x, double y, double z, float yRot, float xRot) {
        player.setPos(x, y, z);
        player.setYRot(yRot);
        player.setYHeadRot(yRot);
        player.setXRot(xRot);
        player.setOnGround(true);
    }

    private static void buildStoneFloor(
            ServerLevel level, BlockPos center, int radiusXZ, List<BlockPos> touchedBlocks) {
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                rememberBlock(level, center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), touchedBlocks);
            }
        }
    }

    private static void rememberBlock(
            ServerLevel level, BlockPos pos, BlockState state, List<BlockPos> touchedBlocks) {
        touchedBlocks.add(pos.immutable());
        level.setBlock(pos, state, BLOCK_FLAGS);
    }

    private static void restoreBlocks(ServerLevel level, List<BlockPos> touchedBlocks) {
        for (int i = touchedBlocks.size() - 1; i >= 0; i--) {
            BlockPos pos = touchedBlocks.get(i);
            if (level.isLoaded(pos)) {
                level.removeBlockEntity(pos);
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            }
        }
        if (!touchedBlocks.isEmpty()) {
            touchedBlocks.clear();
        }
    }

    private static void cleanupPlayerAndBlocks(
            ServerLevel level,
            MinecraftServer server,
            ServerPlayer owner,
            AriaCompanionEntity companion,
            SessionContext session,
            List<Entity> spawned,
            List<BlockPos> touchedBlocks) {
        for (Entity e : spawned) {
            if (e != null) {
                e.discard();
            }
        }
        if (companion != null) {
            companion.discard();
        }
        for (ServerLevel lvl : server.getAllLevels()) {
            List<AriaCompanionEntity> toDiscard = new ArrayList<>();
            for (Entity entity : lvl.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity c
                        && c.getOwnerUuid().map(owner.getUUID()::equals).orElse(false)) {
                    toDiscard.add(c);
                }
            }
            toDiscard.forEach(Entity::discard);
        }
        AriaWorldData worldData = AriaWorldData.get(server);
        worldData.clearCompanionUuid(owner.getUUID());
        worldData.setActiveCharacter(owner.getUUID(), PlanningCompanionId.ARIA);
        worldData.setCompanionMode(owner.getUUID(), AriaCompanionMode.IDLE);
        AriaExplorationSavedData.get(server).clearScope(session.saveId(), owner.getUUID());
        ActiveCompanionRegistry.clearOwner(owner.getUUID());
        AriaCompanionEntity.clearFakeOwnerBinding(server, owner.getUUID());
        unregisterListedFakePlayer(server, owner);
        restoreBlocks(level, touchedBlocks);
    }

    @SuppressWarnings("unchecked")
    private static ServerPlayer registerListedFakePlayer(
            ServerLevel level, MinecraftServer server, String username) {
        FakePlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), username));
        return registerPlayerInServerList(server, player);
    }

    private static ServerPlayer registerMessageCapturingFakePlayer(
            ServerLevel level, MinecraftServer server, String username, List<String> inbox) {
        FakePlayer player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), username)) {
            @Override
            public void sendSystemMessage(Component message) {
                if (message != null) {
                    inbox.add(message.getString());
                }
            }
        };
        return registerPlayerInServerList(server, player);
    }

    @SuppressWarnings("unchecked")
    private static ServerPlayer registerPlayerInServerList(MinecraftServer server, FakePlayer player) {
        try {
            PlayerList list = server.getPlayerList();
            Field byUuidField = PlayerList.class.getDeclaredField("playersByUUID");
            byUuidField.setAccessible(true);
            Map<UUID, ServerPlayer> byUuid = (Map<UUID, ServerPlayer>) byUuidField.get(list);
            byUuid.put(player.getUUID(), player);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to register listed FakePlayer for GameTest", e);
        }
        return player;
    }

    @SuppressWarnings("unchecked")
    private static void unregisterListedFakePlayer(MinecraftServer server, ServerPlayer player) {
        if (player == null) {
            return;
        }
        try {
            PlayerList list = server.getPlayerList();
            Field byUuidField = PlayerList.class.getDeclaredField("playersByUUID");
            byUuidField.setAccessible(true);
            Map<UUID, ServerPlayer> byUuid = (Map<UUID, ServerPlayer>) byUuidField.get(list);
            byUuid.remove(player.getUUID());
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    private static final class StubRuntime implements NativeTurnRuntimePort {
        final Queue<AmbientReactionResult> queuedAmbientResults = new ConcurrentLinkedQueue<>();

        @Override
        public NativeRuntimeMode mode() {
            return NativeRuntimeMode.JAVA_LIVE;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
            reply.requestId = request.requestId();
            reply.sessionId = request.session().sessionId();
            reply.saveId = request.session().saveId();
            reply.playerUuid = request.session().playerUuid();
            reply.status = "ok";
            reply.mode = "java_live";
            reply.dialogue = "ok";
            return new NativeTurnHandle() {
                @Override
                public String requestId() {
                    return request.requestId();
                }

                @Override
                public SessionContext session() {
                    return request.session();
                }

                @Override
                public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
                    return CompletableFuture.completedFuture(reply);
                }

                @Override
                public boolean cancel(String reason) {
                    return false;
                }

                @Override
                public boolean isCancelled() {
                    return false;
                }
            };
        }

        @Override
        public CompletableFuture<AmbientReactionResult> submitAmbientReaction(AmbientReactionRequest request) {
            AmbientReactionResult next = queuedAmbientResults.poll();
            if (next != null) {
                return CompletableFuture.completedFuture(next);
            }
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            return false;
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {}

        @Override
        public void shutdown() {}
    }
}
