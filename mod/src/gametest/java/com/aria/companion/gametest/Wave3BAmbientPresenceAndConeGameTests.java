package com.aria.companion.gametest;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaExplorationSavedData;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.CompanionPresencePolicy;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.GenericObjectPerceptionCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.NearbyConeEntityCapture;
import com.aria.companion.game.PinnedTargetReconciler;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Live headless NeoForge 1.21.1 GameTests for Wave 3B:
 * 1) 48.0 vs 48.1 companion presence boundary, STAY occluded allowance, unloaded guard, Nether cross-dim, summon return
 * 2) Forward 50-deg cone entity capture, max 5 nearest, wall LOS occlusion, self & player exclusion
 * 3) Pinned moving entity reconciliation, killed/discarded unverified past A vs B, unopened loot chest, swapped block, companion drop
 * 4) Dialogue focus, verified cues, combat override, character switch, and full live-cloud + loopback HTTP ambient e2e & /aria mute
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave3BAmbientPresenceAndConeGameTests {

    private static final int BLOCK_FLAGS = 3;
    private static final int CHUNK_PROMOTION_RING_RADIUS = 2;
    private static final int FORCED_TICKET_RADIUS = 3;
    private static final long CHUNK_ENTITY_TICKING_WAIT_MS = 15_000L;
    private static final long WAVE3B_01_NOT_TICKING_FAIL_TICK = 320L;

    private Wave3BAmbientPresenceAndConeGameTests() {}

    @GameTest(template = "empty", batch = "wave3b_01", timeoutTicks = 400)
    public static void wave3b_01PresenceBoundary48BlocksStayAndCrossDim(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 10);
        ServerPlayer owner = registerListedFakePlayer(level, server, "AriaW3B01Owner");
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext(
                "sess-w3b-gt01", worldData.getSaveId(), owner.getUUID().toString());

        final AtomicReference<AriaBridgeService> bridgeRef = new AtomicReference<>();
        final AtomicReference<JavaTurnRuntime> runtimeRef = new AtomicReference<>();
        final AtomicReference<SessionContext> activeSessionRef = new AtomicReference<>(session);
        final AtomicReference<AriaCompanionEntity> companionRef = new AtomicReference<>();
        final List<BlockPos> touchedBlocks = new ArrayList<>();
        final List<ChunkPos> forcedOverworldChunks = new ArrayList<>();
        final List<ChunkPos> forcedNetherChunks = new ArrayList<>();
        final AtomicBoolean cleanedUp = new AtomicBoolean(false);
        final ServerLevel nether = server.getLevel(Level.NETHER);

        final Runnable cleanup = () -> {
            if (!cleanedUp.compareAndSet(false, true)) {
                return;
            }
            AriaBridgeService bridgeToClose = bridgeRef.get();
            if (bridgeToClose != null) {
                try {
                    bridgeToClose.onSessionEnded();
                } catch (Throwable ignored) {
                    // Best-effort cleanup.
                }
                try {
                    bridgeToClose.shutdown();
                } catch (Throwable ignored) {
                    // Best-effort cleanup.
                }
            }
            JavaTurnRuntime runtimeToClose = runtimeRef.get();
            if (runtimeToClose != null) {
                try {
                    runtimeToClose.shutdown();
                } catch (Throwable ignored) {
                    // Best-effort cleanup.
                }
            }
            try {
                cleanupPlayerAndBlocks(
                        level,
                        server,
                        owner,
                        companionRef.get(),
                        activeSessionRef.get(),
                        touchedBlocks);
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
            releaseForcedChunks(level, forcedOverworldChunks);
            if (nether != null) {
                releaseForcedChunks(nether, forcedNetherChunks);
            }
        };

        boolean scheduled = false;
        try {
            helper.assertTrue(nether != null, "Expected Nether dimension in GameTest server");
            discardCompanionsFor(server, owner.getUUID());
            worldData.clearCompanionUuid(owner.getUUID());
            worldData.setCompanionMode(owner.getUUID(), AriaCompanionMode.STAY);
            worldData.setActiveCharacter(owner.getUUID(), PlanningCompanionId.EMBER);

            final JavaTurnRuntime offlineRuntime = JavaTurnRuntime.forOfflineTest(5_000L);
            runtimeRef.set(offlineRuntime);
            final AriaBridgeService isolatedBridge =
                    new AriaBridgeService(offlineRuntime, GameThreadBridge.NO_OP, Runnable::run);
            bridgeRef.set(isolatedBridge);

            GameEventCapture capture = new GameEventCapture(isolatedBridge);
            IEventBus privateBus = BusBuilder.builder().build();
            capture.register(privateBus);
            RecordingUi ui = new RecordingUi();
            isolatedBridge.setUiCallback(ui);
            privateBus.post(new ServerStartedEvent(server));
            privateBus.post(new PlayerEvent.PlayerLoggedInEvent(owner));
            final SessionContext activeSession = isolatedBridge.getActiveSession().orElse(session);
            activeSessionRef.set(activeSession);

            discardCompanionsFor(server, owner.getUUID());
            worldData.clearCompanionUuid(owner.getUUID());

            BlockPos ownerPos = base;
            BlockPos comp48Pos = base.offset(48, 0, 0);
            BlockPos comp49Pos = base.offset(49, 0, 0);
            for (BlockPos forceTarget : List.of(ownerPos, comp48Pos, comp49Pos)) {
                forceAndLoadChunkRing(level, new ChunkPos(forceTarget), forcedOverworldChunks);
            }
            forceAndLoadChunkRing(nether, new ChunkPos(0, 0), forcedNetherChunks);

            buildStoneFloor(level, ownerPos.below(), 2, touchedBlocks);
            buildStoneFloor(level, comp48Pos.below(), 2, touchedBlocks);
            for (int dy = 0; dy <= 3; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos wallPos = base.offset(24, dy, dz);
                    rememberBlock(level, wallPos, Blocks.STONE.defaultBlockState(), touchedBlocks);
                }
            }

            positionPlayer(owner, ownerPos.getX() + 0.5D, ownerPos.getY(), ownerPos.getZ() + 0.5D, -90.0F, 0.0F);
            GameThreadBridge liveBridge = extractGameBridge(isolatedBridge);
            BlockPos netherAnchor = new BlockPos(0, 70, 0);
            awaitPositionsEntityTicking(
                    server,
                    level,
                    nether,
                    comp48Pos,
                    comp49Pos,
                    netherAnchor,
                    CHUNK_ENTITY_TICKING_WAIT_MS);
            AtomicBoolean ran = new AtomicBoolean(false);

            helper.onEachTick(() -> {
                if (ran.get()) {
                    return;
                }
                final boolean comp48Ticking;
                final boolean comp49Ticking;
                final boolean netherTicking;
                try {
                    level.getChunkSource().pollTask();
                    nether.getChunkSource().pollTask();
                    comp48Ticking = level.isPositionEntityTicking(comp48Pos);
                    comp49Ticking = level.isPositionEntityTicking(comp49Pos);
                    netherTicking = nether.isPositionEntityTicking(netherAnchor);
                } catch (Throwable t) {
                    if (ran.compareAndSet(false, true)) {
                        cleanup.run();
                        helper.fail("wave3b_01 chunk readiness check failed ("
                                + t.getClass().getSimpleName() + "): " + t.getMessage());
                    }
                    return;
                }
                if (!comp48Ticking || !comp49Ticking || !netherTicking) {
                    if (helper.getTick() >= WAVE3B_01_NOT_TICKING_FAIL_TICK
                            && ran.compareAndSet(false, true)) {
                        cleanup.run();
                        helper.fail("wave3b_01 target chunks did not reach entity-ticking before tick "
                                + helper.getTick()
                                + ": comp48Ticking=" + comp48Ticking
                                + ", comp49Ticking=" + comp49Ticking
                                + ", netherTicking=" + netherTicking);
                    }
                    return;
                }
                if (!ran.compareAndSet(false, true)) {
                    return;
                }
                try {
                    AriaCompanionEntity companion = spawnOwnedCompanion(
                            level,
                            owner,
                            comp48Pos.getX() + 0.5D,
                            comp48Pos.getY(),
                            comp48Pos.getZ() + 0.5D,
                            AriaCompanionMode.STAY,
                            PlanningCompanionId.EMBER);
                    companionRef.set(companion);
                    worldData.setCompanionUuid(owner.getUUID(), companion.getUUID());

                    // 1. Exact 48.0D in STAY mode across a solid wall -> PRESENT.
                    CompanionPresencePolicy.PresenceCheckResult at48 = CompanionPresencePolicy.evaluate(owner, server);
                    helper.assertTrue(at48.present(), "Exact 48.0D in STAY mode must be PRESENT, got " + at48);
                    helper.assertTrue(
                            liveBridge.checkCompanionPresenceOnServerThread(activeSession).present(),
                            "LiveGameThreadBridge checkCompanionPresenceOnServerThread must be PRESENT at 48.0D");
                    GameThreadBridge.TurnServerCaptureResult capture48 =
                            liveBridge.captureTurnContextForSendAsync(activeSession, null).get(5, TimeUnit.SECONDS);
                    helper.assertTrue(capture48.presence().present(), "Capture at 48.0D must be PRESENT");

                    // 2. Move to 48.1D (chunk still loaded) -> TOO_FAR / companion_separated.
                    companion.setPos(owner.getX() + 48.1D, owner.getY(), owner.getZ());
                    companion.getNavigation().stop();
                    CompanionPresencePolicy.PresenceCheckResult at481 = CompanionPresencePolicy.evaluate(owner, server);
                    helper.assertTrue(
                            !at481.present()
                                    && at481.status() == CompanionPresencePolicy.PresenceStatus.TOO_FAR
                                    && "companion_separated".equals(at481.errorCode())
                                    && at481.userMessage().contains("Ember")
                                    && at481.userMessage().contains("/aria summon")
                                    && at481.userMessage().contains("召唤按键"),
                            "48.1D must reject with TOO_FAR/companion_separated, got " + at481);

                    GameThreadBridge.CompanionPresenceResult bridge481 =
                            liveBridge.checkCompanionPresenceOnServerThread(activeSession);
                    helper.assertTrue(!bridge481.present() && "companion_separated".equals(bridge481.errorCode()),
                            "LiveGameThreadBridge check at 48.1D failed: " + bridge481);
                    GameThreadBridge.TurnServerCaptureResult capture481 =
                            liveBridge.captureTurnContextForSendAsync(activeSession, null).get(5, TimeUnit.SECONDS);
                    helper.assertTrue(!capture481.presence().present()
                                    && "companion_separated".equals(capture481.presence().errorCode()),
                            "LiveGameThreadBridge captureTurnContextForSendAsync at 48.1D failed: " + capture481.presence());

                    ui.errorLatch = new CountDownLatch(1);
                    isolatedBridge.sendMessage("你在前面看到什么？", false);
                    long errDeadline = System.currentTimeMillis() + 5_000L;
                    server.managedBlock(() -> ui.errorLatch.getCount() == 0 || System.currentTimeMillis() >= errDeadline);
                    helper.assertTrue(ui.errorLatch.getCount() == 0, "Separated sendMessage must emit error");
                    helper.assertTrue(ui.errorCodes.contains("companion_separated"),
                            "Expected companion_separated on separated sendMessage, got " + ui.errorCodes);

                    // 3. Unloaded chunk guard: verify evaluate never force-loads an unloaded chunk.
                    BlockPos unloadedPos = findFarUnloadedBlockPos(level, base);
                    if (unloadedPos != null) {
                        companion.setPos(unloadedPos.getX() + 0.5D, owner.getY(), unloadedPos.getZ() + 0.5D);
                        helper.assertTrue(!level.isLoaded(unloadedPos), "Expected probe pos unloaded before evaluate");
                        CompanionPresencePolicy.PresenceCheckResult unloadedCheck =
                                CompanionPresencePolicy.evaluate(owner, server);
                        helper.assertTrue(
                                !unloadedCheck.present()
                                        && "companion_separated".equals(unloadedCheck.errorCode()),
                                "Expected companion_separated rejection for unloaded pos, got " + unloadedCheck);
                        helper.assertTrue(!level.isLoaded(unloadedPos),
                                "CompanionPresencePolicy must never force-load chunk during evaluate");
                        companion.setPos(ownerPos.getX() + 2.5D, ownerPos.getY(), ownerPos.getZ() + 0.5D);
                    }

                    // 4. Move companion to Nether -> WRONG_DIMENSION / companion_separated without chunk loading.
                    Entity moved = companion.changeDimension(new DimensionTransition(
                            nether,
                            new Vec3(0.5D, 70.0D, 0.5D),
                            Vec3.ZERO,
                            0.0F,
                            0.0F,
                            DimensionTransition.DO_NOTHING));
                    helper.assertTrue(moved instanceof AriaCompanionEntity, "Expected companion after Nether transition");
                    companion = (AriaCompanionEntity) moved;
                    companionRef.set(companion);
                    worldData.setCompanionUuid(owner.getUUID(), companion.getUUID());

                    CompanionPresencePolicy.PresenceCheckResult wrongDim = CompanionPresencePolicy.evaluate(owner, server);
                    helper.assertTrue(
                            !wrongDim.present()
                                    && wrongDim.status() == CompanionPresencePolicy.PresenceStatus.WRONG_DIMENSION
                                    && "companion_separated".equals(wrongDim.errorCode())
                                    && wrongDim.userMessage().contains("Ember"),
                            "Nether companion must report WRONG_DIMENSION/companion_separated, got " + wrongDim);
                    helper.assertTrue(!liveBridge.checkCompanionPresenceOnServerThread(activeSession).present(),
                            "LiveGameThreadBridge check must reject cross-dimension companion");
                    GameThreadBridge.TurnServerCaptureResult captureWrongDim =
                            liveBridge.captureTurnContextForSendAsync(activeSession, null).get(5, TimeUnit.SECONDS);
                    helper.assertTrue(!captureWrongDim.presence().present()
                                    && "companion_separated".equals(captureWrongDim.presence().errorCode()),
                            "LiveGameThreadBridge capture must reject cross-dimension companion");

                    // 5. Return/recall back within 48 blocks -> PRESENT again.
                    AriaCompanionEntity.SummonResult returned = AriaCompanionEntity.summonOrRecall(owner);
                    helper.assertTrue(returned.safeSpotFound() && returned.companion() != null,
                            "summonOrRecall must safely return companion from Nether to Overworld");
                    companion = returned.companion();
                    companionRef.set(companion);
                    helper.assertTrue(companion.level() == level, "Returned companion must be in Overworld");
                    CompanionPresencePolicy.PresenceCheckResult restored = CompanionPresencePolicy.evaluate(owner, server);
                    helper.assertTrue(restored.present(), "Returned companion must be PRESENT, got " + restored);
                    helper.assertTrue(liveBridge.checkCompanionPresenceOnServerThread(activeSession).present(),
                            "LiveGameThreadBridge check must be PRESENT after return");
                } catch (Exception e) {
                    helper.fail("wave3b_01 failed (" + e.getClass().getSimpleName() + "): " + e.getMessage());
                    return;
                } finally {
                    cleanup.run();
                }
                helper.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) {
                cleanup.run();
            }
        }
    }

    @GameTest(template = "empty", batch = "wave3b_02", timeoutTicks = 120)
    public static void wave3b_02ForwardConeLosObstacleAndSelfExclusion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 10);
        ServerPlayer observer = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "AriaW3B02Obs"));
        ServerPlayer otherPlayer = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "AriaW3B02Other"));

        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<ChunkPos> forcedOverworldChunks = new ArrayList<>();
        ServerLevel netherRef = null;
        boolean netherForced = false;
        List<Entity> spawned = new ArrayList<>();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L));

        try {
            level.getChunk(base);
            level.getChunk(base.offset(24, 0, 0));
            level.getChunk(base.offset(-8, 0, 0));
            buildStoneFloor(level, base.below(), 24, touchedBlocks);
            // Facing East (+X): yRot = -90F, xRot = 0F.
            positionPlayer(observer, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, -90.0F, 0.0F);
            positionPlayer(otherPlayer, base.getX() + 4.5D, base.getY(), base.getZ() + 3.7D, 90.0F, 0.0F);

            // Companion standing off-center in forward area (must always be excluded without occluding unrelated lanes).
            AriaCompanionEntity companion = spawnOwnedCompanion(
                    level,
                    observer,
                    base.getX() + 3.5D,
                    base.getY(),
                    base.getZ() - 1.3D,
                    AriaCompanionMode.STAY,
                    PlanningCompanionId.ARIA);
            spawned.add(companion);

            // Solid wall blocking LOS along (x + 5, z + 2..3) -> Zombie behind it at (x + 7.5, z + 3.0) must be excluded.
            for (int dy = 0; dy <= 3; dy++) {
                for (int dz = 2; dz <= 3; dz++) {
                    rememberBlock(level, base.offset(5, dy, dz), Blocks.STONE.defaultBlockState(), touchedBlocks);
                }
            }
            Zombie wallOccluded = spawnFrozenZombie(level, base.getX() + 7.5D, base.getY(), base.getZ() + 3.0D);
            wallOccluded.setCustomName(net.minecraft.network.chat.Component.literal("WALL_OCCLUDED"));
            spawned.add(wallOccluded);

            // Mob beyond 20.0 blocks (dist ~21.7) -> must be excluded.
            Zombie tooFar = spawnFrozenZombie(level, base.getX() + 22.0D, base.getY(), base.getZ() - 2.5D);
            spawned.add(tooFar);

            // 9 visible unobstructed mobs across 360 deg (left side, behind observer, and forward out to 18.05 blocks)
            // so nearest 8 (MAX_ENTITIES = 8) win, including >16.0..<=20.0 reach and dropping the 9th farthest (19.56).
            double[][] visibleCoords = new double[][] {
                    {0.0D, -3.5D},   // index 0: Cow (dist 3.5, "左侧")
                    {4.0D, -0.4D},   // index 1: Zombie (dist 4.02)
                    {-5.0D, 0.0D},   // index 2: Cow (dist 5.0, "正后方")
                    {5.5D, 0.6D},    // index 3: Zombie (dist 5.53)
                    {7.5D, -0.8D},   // index 4: Cow (dist 7.54)
                    {10.0D, 1.0D},   // index 5: Zombie (dist 10.05)
                    {13.5D, -1.2D},  // index 6: Cow (dist 13.55)
                    {18.0D, 1.4D},   // index 7: Zombie (dist 18.05, within 20.0D reach)
                    {19.5D, -1.5D}   // index 8: Cow (dist 19.56, 9th -> excluded by MAX_ENTITIES=8)
            };
            List<Mob> visibleMobs = new ArrayList<>();
            for (int i = 0; i < visibleCoords.length; i++) {
                Mob mob = (i % 2 == 0) ? EntityType.COW.create(level) : EntityType.ZOMBIE.create(level);
                helper.assertTrue(mob != null, "Expected mob spawn");
                mob.moveTo(
                        base.getX() + 0.5D + visibleCoords[i][0],
                        base.getY(),
                        base.getZ() + 0.5D + visibleCoords[i][1],
                        0.0F,
                        0.0F);
                mob.setNoAi(true);
                mob.setPersistenceRequired();
                level.addFreshEntity(mob);
                visibleMobs.add(mob);
                spawned.add(mob);
            }

            List<PerceivedObjectSnapshot> captured = NearbyConeEntityCapture.capture(
                    observer,
                    knowledge,
                    GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge));

            helper.assertTrue(
                    NearbyConeEntityCapture.MAX_ENTITIES == 8,
                    "Expected MAX_ENTITIES == 8, got " + NearbyConeEntityCapture.MAX_ENTITIES);
            helper.assertTrue(
                    NearbyConeEntityCapture.MAX_DISTANCE_BLOCKS == 20.0D,
                    "Expected MAX_DISTANCE_BLOCKS == 20.0, got " + NearbyConeEntityCapture.MAX_DISTANCE_BLOCKS);
            helper.assertTrue(
                    captured.size() == NearbyConeEntityCapture.MAX_ENTITIES,
                    "Expected max 8 nearest visible 360-deg entities, got " + captured.size() + ": " + captured);

            for (PerceivedObjectSnapshot snap : captured) {
                helper.assertTrue(
                        !"aria:companion".equals(snap.registryId()) && !"minecraft:player".equals(snap.registryId()),
                        "Companion and player must never appear in nearby capture: " + snap);
                helper.assertTrue(
                        snap.interactionHint() != null
                                && !snap.interactionHint().isBlank()
                                && snap.interactionHint().length() <= 96
                                && snap.interactionHint().contains("格"),
                        "Expected valid <=96-char interactionHint with distance, got: " + snap.interactionHint());
            }

            helper.assertTrue(
                    captured.get(0).interactionHint().contains("左侧"),
                    "Expected side mob hint to start with 左侧, got: " + captured.get(0).interactionHint());
            helper.assertTrue(
                    captured.get(2).interactionHint().contains("正后方"),
                    "Expected rear mob hint to contain 正后方, got: " + captured.get(2).interactionHint());

            // Nearest 8 visible mobs correspond to indices 0..7 (alternating Cow / Zombie),
            // including behind-player, side, and 18.05-block visible zombie while dropping the 9th (19.56) & tooFar (21.7).
            List<String> expectedKinds = List.of(
                    "minecraft:cow",
                    "minecraft:zombie",
                    "minecraft:cow",
                    "minecraft:zombie",
                    "minecraft:cow",
                    "minecraft:zombie",
                    "minecraft:cow",
                    "minecraft:zombie");
            List<String> actualKinds = captured.stream().map(PerceivedObjectSnapshot::registryId).toList();
            helper.assertTrue(expectedKinds.equals(actualKinds),
                    "Expected nearest-8 order " + expectedKinds + " across 360 deg/20D, got " + actualKinds);
        } finally {
            knowledge.shutdown();
            for (Entity e : spawned) {
                e.discard();
            }
            discardCompanionsFor(server, observer.getUUID());
            AriaWorldData.get(server).clearCompanionUuid(observer.getUUID());
            restoreBlocks(level, touchedBlocks);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave3b_03", timeoutTicks = 120)
    public static void wave3b_03PinMovementUnverifiedBlockAndUnopenedLoot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 10);
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "AriaW3B03Pin"));

        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w3b-gt03", worldData.getSaveId(), player.getUUID().toString());

        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<ChunkPos> forcedOverworldChunks = new ArrayList<>();
        ServerLevel netherRef = null;
        boolean netherForced = false;
        List<Entity> spawned = new ArrayList<>();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(
                RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, null, new DefaultExternalKnowledgeLookupService(), exploration);

        try {
            level.getChunk(base);
            buildStoneFloor(level, base.below(), 8, touchedBlocks);
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, -90.0F, 0.0F);

            AriaCompanionEntity companion = spawnOwnedCompanion(
                    level,
                    player,
                    base.getX() + 2.5D,
                    base.getY(),
                    base.getZ() + 2.5D,
                    AriaCompanionMode.STAY,
                    PlanningCompanionId.ARIA);
            spawned.add(companion);

            Zombie zombieA = spawnFrozenZombie(level, base.getX() + 4.5D, base.getY(), base.getZ() + 0.5D);
            Skeleton skeletonB = EntityType.SKELETON.create(level);
            helper.assertTrue(skeletonB != null, "Expected Skeleton B");
            skeletonB.moveTo(base.getX() + 3.5D, base.getY(), base.getZ() + 0.5D, 90.0F, 0.0F);
            skeletonB.setNoAi(true);
            skeletonB.setPersistenceRequired();
            level.addFreshEntity(skeletonB);
            spawned.add(zombieA);
            spawned.add(skeletonB);

            // Pin Zombie A, then move Zombie A aside while crosshair looks straight at Skeleton B.
            long nowMs = System.currentTimeMillis();
            PinnedCrosshairTarget pinA = new PinnedCrosshairTarget(
                    PerceivedObjectKind.ENTITY,
                    "minecraft:zombie",
                    zombieA.getName().getString(),
                    "minecraft",
                    zombieA.getX(),
                    zombieA.getY() + 1.0D,
                    zombieA.getZ(),
                    true,
                    zombieA.distanceTo(player),
                    nowMs,
                    "pinned zombie A");
            zombieA.setPos(base.getX() + 4.5D, base.getY(), base.getZ() + 3.5D);

            var ownershipLookup = GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge);
            Optional<PinnedTargetReconciler.ReconciledPinnedTarget> reconciledLiveOpt = PinnedTargetReconciler.reconcile(
                    player, server, pinA, knowledge, ownershipLookup, nowMs + 500L, PinnedTargetReconciler.MAX_PIN_AGE_MS);
            helper.assertTrue(reconciledLiveOpt.isPresent(), "Moved Zombie A within 12 blocks must stay pinned");
            PinnedTargetReconciler.ReconciledPinnedTarget reconciledLive = reconciledLiveOpt.get();
            helper.assertTrue(
                    reconciledLive.verifiedLive() && "minecraft:zombie".equals(reconciledLive.targetId()),
                    "Expected verified live Zombie A, got " + reconciledLive);

            TurnGameContextCapture ctxLive = SnapshotCapture.captureTurnContextOnServerThread(
                    player, session, knowledge, ownershipLookup, reconciledLive);
            KnowledgeEvidenceBundle evidenceLive = evidenceProvider.resolveEvidence(session, "这个生物危险吗？", ctxLive);
            helper.assertTrue("minecraft:zombie".equals(evidenceLive.resolvedSubjectId()),
                    "Expected Zombie A as resolved subject even while looking at Skeleton B, got "
                            + evidenceLive.resolvedSubjectId());
            helper.assertTrue(evidenceLive.perceivedObjects().stream()
                            .anyMatch(p -> "minecraft:zombie".equals(p.registryId()))
                            && evidenceLive.perceivedObjects().stream()
                            .noneMatch(p -> "minecraft:skeleton".equals(p.registryId())),
                    "Evidence must contain Zombie A and NOT Skeleton B: " + evidenceLive.perceivedObjects());

            // Discard/kill Zombie A while player still looks directly at Skeleton B -> past unverified A, never B.
            zombieA.discard();
            Optional<PinnedTargetReconciler.ReconciledPinnedTarget> reconciledPastOpt = PinnedTargetReconciler.reconcile(
                    player, server, pinA, knowledge, ownershipLookup, nowMs + 1_000L, PinnedTargetReconciler.MAX_PIN_AGE_MS);
            helper.assertTrue(reconciledPastOpt.isPresent(), "Unverified past Zombie A must remain qualified");
            PinnedTargetReconciler.ReconciledPinnedTarget reconciledPast = reconciledPastOpt.get();
            helper.assertTrue(
                    !reconciledPast.verifiedLive()
                            && "minecraft:zombie".equals(reconciledPast.targetId())
                            && reconciledPast.perceptionSnapshot().health() == null
                            && PerceivedObjectSnapshot.AGGRESSION_UNKNOWN.equals(
                                    reconciledPast.perceptionSnapshot().behaviorOrAggressionState())
                            && reconciledPast.perceptionSnapshot().unknownFields().contains("pinned_target_unverified_now"),
                    "Expected unverified past Zombie A with UNKNOWN state, got " + reconciledPast);

            TurnGameContextCapture ctxPast = SnapshotCapture.captureTurnContextOnServerThread(
                    player, session, knowledge, ownershipLookup, reconciledPast);
            KnowledgeEvidenceBundle evidencePast = evidenceProvider.resolveEvidence(session, "这个生物危险吗？", ctxPast);
            helper.assertTrue(
                    "minecraft:zombie".equals(evidencePast.resolvedSubjectId())
                            && evidencePast.unknownReasons().contains("pinned_target_unverified_now")
                            && evidencePast.perceivedObjects().stream()
                                    .noneMatch(p -> "minecraft:skeleton".equals(p.registryId())),
                    "Past unverified A must never swap to Skeleton B: " + evidencePast);

            // Unopened loot chest pin -> unopened_loot_container_restricted, contents stay restricted.
            BlockPos lootPos = base.offset(0, 0, -3);
            rememberBlock(level, lootPos, Blocks.CHEST.defaultBlockState(), touchedBlocks);
            ChestBlockEntity lootBe = (ChestBlockEntity) level.getBlockEntity(lootPos);
            helper.assertTrue(lootBe != null, "Expected ChestBlockEntity at lootPos");
            ResourceKey<LootTable> lootTable = ResourceKey.create(
                    Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon"));
            lootBe.setLootTable(lootTable, 42L);
            PinnedCrosshairTarget pinLoot = new PinnedCrosshairTarget(
                    PerceivedObjectKind.BLOCK,
                    "minecraft:chest",
                    "箱子",
                    "minecraft",
                    lootPos.getX() + 0.5D,
                    lootPos.getY() + 0.5D,
                    lootPos.getZ() + 0.5D,
                    true,
                    3.0D,
                    nowMs,
                    "pinned unopened loot chest");
            PinnedTargetReconciler.ReconciledPinnedTarget reconciledLoot = PinnedTargetReconciler.reconcile(
                    player, server, pinLoot, knowledge, ownershipLookup, nowMs + 1_200L, PinnedTargetReconciler.MAX_PIN_AGE_MS)
                    .orElseThrow();
            helper.assertTrue(reconciledLoot.perceptionSnapshot().unknownFields().contains("unopened_loot_container_restricted"),
                    "Unopened loot pin must stay restricted: " + reconciledLoot.perceptionSnapshot());
            TurnGameContextCapture ctxLoot = SnapshotCapture.captureTurnContextOnServerThread(
                    player, session, knowledge, ownershipLookup, reconciledLoot);
            KnowledgeEvidenceBundle lootEvidence = evidenceProvider.resolveEvidence(session, "这个箱子里有什么？", ctxLoot);
            helper.assertTrue(
                    lootEvidence.unknownReasons().contains("unopened_loot_container_restricted")
                            && lootEvidence.relevantContainers().isEmpty()
                            && lootTable.equals(lootBe.getLootTable()),
                    "Unopened loot chest must remain restricted and unexpanded: " + lootEvidence);

            // Swap block at pin pos -> pinned_target_changed_or_removed without relabeling.
            BlockPos swappedPos = base.offset(0, 0, -5);
            rememberBlock(level, swappedPos, Blocks.BLAST_FURNACE.defaultBlockState(), touchedBlocks);
            PinnedCrosshairTarget pinFurnace = new PinnedCrosshairTarget(
                    PerceivedObjectKind.BLOCK,
                    "minecraft:blast_furnace",
                    "高炉",
                    "minecraft",
                    swappedPos.getX() + 0.5D,
                    swappedPos.getY() + 0.5D,
                    swappedPos.getZ() + 0.5D,
                    true,
                    5.0D,
                    nowMs,
                    "pinned blast furnace");
            level.setBlock(swappedPos, Blocks.GOLD_BLOCK.defaultBlockState(), BLOCK_FLAGS);
            PinnedTargetReconciler.ReconciledPinnedTarget reconciledSwapped = PinnedTargetReconciler.reconcile(
                    player, server, pinFurnace, knowledge, ownershipLookup, nowMs + 1_500L, PinnedTargetReconciler.MAX_PIN_AGE_MS)
                    .orElseThrow();
            helper.assertTrue(
                    !reconciledSwapped.verifiedLive()
                            && "minecraft:blast_furnace".equals(reconciledSwapped.targetId())
                            && reconciledSwapped.perceptionSnapshot().unknownFields()
                                    .contains("pinned_target_changed_or_removed"),
                    "Swapped block must keep original blast_furnace id with pinned_target_changed_or_removed, got "
                            + reconciledSwapped);

            // Pinning aria:companion must be dropped.
            PinnedCrosshairTarget pinSelf = new PinnedCrosshairTarget(
                    PerceivedObjectKind.ENTITY,
                    "aria:companion",
                    "Aria",
                    "aria",
                    companion.getX(),
                    companion.getY() + 1.0D,
                    companion.getZ(),
                    true,
                    2.5D,
                    nowMs,
                    "self pin attempt");
            helper.assertTrue(
                    PinnedTargetReconciler.reconcile(
                            player, server, pinSelf, knowledge, ownershipLookup, nowMs + 1_800L, PinnedTargetReconciler.MAX_PIN_AGE_MS)
                            .isEmpty(),
                    "Pinning aria:companion must be dropped");
        } finally {
            knowledge.shutdown();
            for (Entity e : spawned) {
                e.discard();
            }
            discardCompanionsFor(server, player.getUUID());
            AriaWorldData.get(server).clearCompanionUuid(player.getUUID());
            AriaExplorationSavedData.get(server).clearScope(worldData.getSaveId(), player.getUUID());
            restoreBlocks(level, touchedBlocks);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave3b_04", timeoutTicks = 240)
    public static void wave3b_04DialogueFocusVerifiedCuesCombatOverrideAndSwitch(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 10);
        ServerPlayer owner = registerListedFakePlayer(level, server, "AriaW3B04Owner");
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext(
                "sess-w3b-gt04", worldData.getSaveId(), owner.getUUID().toString());

        HttpServer http = null;
        ExecutorService httpPool = Executors.newCachedThreadPool();
        AriaBridgeService bridge = null;
        JavaTurnRuntime liveRuntime = null;
        OpenAiCompatibleCloudProvider cloud = null;
        LocalModpackKnowledgeService knowledge = null;
        AriaCompanionEntity companion = null;
        Zombie combatZombie = null;
        List<BlockPos> touchedBlocks = new ArrayList<>();
        List<ChunkPos> forcedOverworldChunks = new ArrayList<>();
        ServerLevel netherRef = null;
        boolean netherForced = false;

        try {
            discardCompanionsFor(server, owner.getUUID());
            worldData.clearCompanionUuid(owner.getUUID());
            worldData.setCompanionMode(owner.getUUID(), AriaCompanionMode.STAY);
            worldData.setActiveCharacter(owner.getUUID(), PlanningCompanionId.ARIA);

            level.getChunk(base);
            buildStoneFloor(level, base.below(), 6, touchedBlocks);
            positionPlayer(owner, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, -90.0F, 0.0F);
            companion = spawnOwnedCompanion(
                    level,
                    owner,
                    base.getX() + 2.5D,
                    base.getY(),
                    base.getZ() + 2.5D,
                    AriaCompanionMode.STAY,
                    PlanningCompanionId.ARIA);
            worldData.setCompanionUuid(owner.getUUID(), companion.getUUID());

            // Loopback cloud server for live JavaTurnRuntime.forLiveCloud + ambient wire inspection.
            List<String> capturedRequests = new CopyOnWriteArrayList<>();
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            http.setExecutor(httpPool);
            http.createContext("/v1/chat/completions", exchange -> {
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    capturedRequests.add(body);
                    String assistantJson = "{\"system_notice\":\"这块异界方块很有意思。\","
                            + "\"mood\":\"curious\",\"gesture\":\"head_tilt\",\"look_at_target\":true}";
                    String response = "{\"id\":\"w3b-gt04\",\"model\":\"wave3b-gt04\","
                            + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                            + ProtocolConstants.GSON.toJson(assistantJson)
                            + "},\"finish_reason\":\"stop\"}],"
                            + "\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":20,\"total_tokens\":60}}";
                    byte[] out = response.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(200, out.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(out);
                    }
                } finally {
                    exchange.close();
                }
            });
            http.start();

            String baseUrl = "http://127.0.0.1:" + http.getAddress().getPort() + "/v1";
            SessionCredentialStore creds = new SessionCredentialStore();
            creds.setSessionCredential("sk-wave3b-gametest-loopback", baseUrl);
            CloudProviderConfig cfg = new CloudProviderConfig(
                    CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "wave3b-gt04", 10_000, 256);
            cloud = new OpenAiCompatibleCloudProvider(() -> cfg, creds);
            liveRuntime = JavaTurnRuntime.forLiveCloud(cloud, 5_000L);

            bridge = new AriaBridgeService(liveRuntime, GameThreadBridge.NO_OP, Runnable::run);
            bridge.bindActiveCompanionPort(ActiveCompanionRegistry.port());
            GameEventCapture capture = new GameEventCapture(bridge);
            knowledge = new LocalModpackKnowledgeService(
                    RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L));
            capture.setModpackKnowledgePort(knowledge);

            IEventBus privateBus = BusBuilder.builder().build();
            capture.register(privateBus);
            RecordingUi ui = new RecordingUi();
            bridge.setUiCallback(ui);

            privateBus.post(new ServerStartedEvent(server));
            privateBus.post(new PlayerEvent.PlayerLoggedInEvent(owner));
            session = bridge.getActiveSession().orElse(session);
            // Ensure only our controlled companion exists and session is aligned with GameEventCapture.
            worldData.setCompanionUuid(owner.getUUID(), companion.getUUID());
            GameThreadBridge liveBridge = extractGameBridge(bridge);

            // 1. Live dialogue focus on entity.
            bridge.setDialogueFocused(true);
            helper.assertTrue(companion.isDialogueFocused(),
                    "setDialogueFocused(true) must apply DATA_DIALOGUE_FOCUSED");
            bridge.setDialogueFocused(false);
            helper.assertTrue(!companion.isDialogueFocused(),
                    "setDialogueFocused(false) must clear DATA_DIALOGUE_FOCUSED");

            // 2. Verified dialogue cues without moving companion (plus non-explicit mood ignored).
            Vec3 posBefore = companion.position();
            double lookX = base.getX() + 5.5D;
            double lookY = base.getY() + 1.0D;
            double lookZ = base.getZ() + 0.5D;
            companion.applyVerifiedDialogueCues(
                    AriaCompanionEntity.MOOD_CURIOUS,
                    true,
                    AriaCompanionEntity.GESTURE_HEAD_TILT,
                    true,
                    lookX,
                    lookY,
                    lookZ,
                    null);
            helper.assertTrue(AriaCompanionEntity.MOOD_CURIOUS.equals(companion.getActiveMoodId()),
                    "Expected curious mood, got " + companion.getActiveMoodId());
            helper.assertTrue(AriaCompanionEntity.GESTURE_HEAD_TILT.equals(companion.getActiveGestureId()),
                    "Expected head_tilt gesture, got " + companion.getActiveGestureId());
            helper.assertTrue(companion.hasLookTarget()
                            && Math.abs(companion.getLookTargetX() - lookX) < 0.01D
                            && Math.abs(companion.getLookTargetZ() - lookZ) < 0.01D,
                    "Expected dialogue look target at target coords");
            helper.assertTrue(companion.position().distanceTo(posBefore) <= 0.01D,
                    "applyVerifiedDialogueCues must not displace companion");

            // Non-explicit mood must be ignored rather than overriding explicit mood.
            companion.applyVerifiedDialogueCues(
                    AriaCompanionEntity.MOOD_HAPPY,
                    false,
                    AriaCompanionEntity.GESTURE_NONE,
                    false,
                    0.0D,
                    0.0D,
                    0.0D,
                    null);
            helper.assertTrue(AriaCompanionEntity.MOOD_CURIOUS.equals(companion.getActiveMoodId()),
                    "Non-explicit mood must not overwrite explicit curious mood, got " + companion.getActiveMoodId());

            // 3. Real combat override: when companion has active Zombie target, dialogue cues are suppressed.
            companion.clearLookTarget();
            combatZombie = spawnFrozenZombie(level, base.getX() + 4.5D, base.getY(), base.getZ() + 2.5D);
            companion.setCompanionMode(AriaCompanionMode.FOLLOW);
            companion.setTarget(combatZombie);
            helper.assertTrue(companion.isBusyInCombat(), "Companion targeting Zombie must be busyInCombat");
            helper.assertTrue(liveBridge.isCompanionBusyInCombat(session),
                    "LiveGameThreadBridge.isCompanionBusyInCombat must reflect true during combat");

            companion.applyVerifiedDialogueCues(
                    AriaCompanionEntity.MOOD_HAPPY,
                    true,
                    AriaCompanionEntity.GESTURE_WAVE,
                    true,
                    lookX,
                    lookY,
                    lookZ,
                    null);
            helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "Active combat alert mood must override MOOD_HAPPY, got " + companion.getActiveMoodId());
            helper.assertTrue(!AriaCompanionEntity.GESTURE_WAVE.equals(companion.getActiveGestureId()),
                    "Dialogue gesture must be overridden during active combat");
            helper.assertTrue(!companion.hasLookTarget(),
                    "Dialogue look target must stay cleared during active combat");

            combatZombie.discard();
            combatZombie = null;
            companion.setTarget(null);
            companion.setCompanionMode(AriaCompanionMode.STAY);

            // 4. Full live-cloud + loopback HTTP ambient event end-to-end.
            Block moddedBlock = findDeterministicModdedBlock();
            helper.assertTrue(moddedBlock != null, "Expected an unseen third-party modded block in loaded registries");
            ResourceLocation modBlockId = BuiltInRegistries.BLOCK.getKey(moddedBlock);
            BlockPos modBlockPos = base.offset(3, 1, 0);
            rememberBlock(level, modBlockPos, moddedBlock.defaultBlockState(), touchedBlocks);
            companion.clearLookTarget();

            ui.ambientLatch = new CountDownLatch(1);
            privateBus.post(new BlockEvent.BreakEvent(level, modBlockPos, moddedBlock.defaultBlockState(), owner));
            AriaCompanionEntity companionRef = companion;
            long ambientDeadline = System.currentTimeMillis() + 5_000L;
            server.managedBlock(() -> (ui.ambientObservations.size() >= 1 && companionRef.hasLookTarget())
                    || System.currentTimeMillis() >= ambientDeadline);
            helper.assertTrue(ui.ambientObservations.size() == 1,
                    "Unseen modded block break must deliver exactly 1 onAmbientObservation, got "
                            + ui.ambientObservations.size());
            helper.assertTrue(capturedRequests.size() == 1,
                    "Expected exactly 1 HTTP request for ambient event, got " + capturedRequests.size());
            helper.assertTrue(companion.hasLookTarget()
                            && Math.abs(companion.getLookTargetX() - (modBlockPos.getX() + 0.5D)) < 0.01D
                            && Math.abs(companion.getLookTargetZ() - (modBlockPos.getZ() + 0.5D)) < 0.01D,
                    "Companion must look briefly toward unseen modded block target");

            String ambientHttpRaw = capturedRequests.get(0);
            JsonObject ambientUserJson = extractUserContext(ambientHttpRaw);
            String coordStrX = String.valueOf(modBlockPos.getX());
            String coordStrZ = String.valueOf(modBlockPos.getZ());
            helper.assertTrue(
                    ambientUserJson.has("event_category") && ambientUserJson.has("fact_summary"),
                    "Expected ambient event_category and fact_summary JSON on wire: " + ambientUserJson);
            String ambientJsonString = ambientUserJson.toString();
            helper.assertTrue(
                    !ambientJsonString.contains(coordStrX) && !ambientJsonString.contains(coordStrZ),
                    "Ambient HTTP wire must never leak block coordinates (" + coordStrX + "," + coordStrZ + "): "
                            + ambientJsonString);
            helper.assertTrue(!ambientJsonString.contains(owner.getGameProfile().getName()),
                    "Ambient HTTP wire must never leak player name: " + ambientJsonString);

            // Mute stops subsequent ambient HTTP requests.
            bridge.setSilentMode(true);
            BlockPos modBlockPos2 = base.offset(4, 1, 0);
            rememberBlock(level, modBlockPos2, moddedBlock.defaultBlockState(), touchedBlocks);
            privateBus.post(new PlayerInteractEvent.RightClickBlock(
                    owner,
                    InteractionHand.MAIN_HAND,
                    modBlockPos2,
                    new BlockHitResult(Vec3.atCenterOf(modBlockPos2), Direction.UP, modBlockPos2, false)));
            Thread.sleep(150L);
            helper.assertTrue(capturedRequests.size() == 1 && ui.ambientObservations.size() == 1,
                    "Muted bridge must trigger 0 additional ambient HTTP calls or observations; reqs="
                            + capturedRequests.size() + " obs=" + ui.ambientObservations.size());

            // Also verify real /aria mute on & /aria mute off command toggles global silent state cleanly.
            server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "/aria mute on");
            helper.assertTrue(McRegistrationHooks.getOrCreateBridgeService().isSilentMode(),
                    "/aria mute on must enable silent mode");
            server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "/aria mute off");
            helper.assertTrue(!McRegistrationHooks.getOrCreateBridgeService().isSilentMode(),
                    "/aria mute off must disable silent mode");

            // 5. True character switch clears focus, mood, overhead bubble, and look target cleanly.
            bridge.setDialogueFocused(true);
            companion.setOverheadBubble("测试气泡", 6_000L);
            companion.applyVerifiedDialogueCues(
                    AriaCompanionEntity.MOOD_HAPPY,
                    true,
                    AriaCompanionEntity.GESTURE_NOD,
                    true,
                    lookX,
                    lookY,
                    lookZ,
                    null);
            helper.assertTrue(companion.isDialogueFocused() && companion.hasLookTarget(),
                    "Expected dialogue state populated before switch");

            // Execute /aria character ember AND verify/mirror isolated bridge character switch cleanup.
            server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "/aria character ember");
            helper.assertTrue(worldData.getActiveCharacter(owner.getUUID()) == PlanningCompanionId.EMBER,
                    "/aria character ember must switch active character in AriaWorldData");
            bridge.onCompanionCharacterSwitched(session, PlanningCompanionId.ARIA, PlanningCompanionId.EMBER);
            helper.assertTrue(!companion.isDialogueFocused(),
                    "Character switch must clear dialogue focus");
            helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId())
                            || companion.getActiveMoodId().isEmpty(),
                    "Character switch must reset active mood, got " + companion.getActiveMoodId());
            helper.assertTrue(companion.getOverheadBubbleText().isEmpty(),
                    "Character switch must clear overhead bubble, got " + companion.getOverheadBubbleText());
            helper.assertTrue(!companion.hasLookTarget(),
                    "Character switch must clear look target");
        } catch (Exception e) {
            helper.fail("wave3b_04 failed (" + e.getClass().getSimpleName() + "): " + e.getMessage());
            return;
        } finally {
            try {
                server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "/aria mute off");
            } catch (Exception ignored) {
                // Best-effort restore.
            }
            McRegistrationHooks.getOrCreateBridgeService().setSilentMode(false);
            if (combatZombie != null) {
                combatZombie.discard();
            }
            if (bridge != null) {
                bridge.onSessionEnded();
                bridge.shutdown();
            }
            if (liveRuntime != null) {
                liveRuntime.shutdown();
            }
            if (cloud != null) {
                cloud.shutdown();
            }
            if (knowledge != null) {
                knowledge.shutdown();
            }
            if (http != null) {
                http.stop(0);
            }
            httpPool.shutdownNow();
            cleanupPlayerAndBlocks(level, server, owner, companion, session, touchedBlocks);
            for (ChunkPos cp : forcedOverworldChunks) {
                level.setChunkForced(cp.x, cp.z, false);
            }
            if (netherRef != null && netherForced) {
                netherRef.setChunkForced(0, 0, false);
            }
        }
        helper.succeed();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * Forces and synchronously loads the {@code [-2..2]} chunk ring required for {@code center}
     * to promote to {@code FullChunkStatus.ENTITY_TICKING}.
     */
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

    /**
     * Pumps chunk-source updates on both dimensions until all target positions become
     * entity-ticking or the bounded wall-clock deadline expires.
     */
    private static void awaitPositionsEntityTicking(
            MinecraftServer server,
            ServerLevel level,
            ServerLevel nether,
            BlockPos comp48Pos,
            BlockPos comp49Pos,
            BlockPos netherAnchor,
            long maxWaitMs) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(1_000L, maxWaitMs));
        server.managedBlock(() -> {
            level.getChunkSource().pollTask();
            nether.getChunkSource().pollTask();
            if (level.isPositionEntityTicking(comp48Pos)
                    && level.isPositionEntityTicking(comp49Pos)
                    && nether.isPositionEntityTicking(netherAnchor)) {
                return true;
            }
            if (System.nanoTime() >= deadlineNanos) {
                return true;
            }
            Thread.yield();
            return false;
        });
    }

    private static BlockPos chunkCenterBase(GameTestHelper helper, int yOffset) {
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        return new BlockPos(cp.getMinBlockX() + 8, origin.getY() + yOffset, cp.getMinBlockZ() + 8);
    }

    private static BlockPos findFarUnloadedBlockPos(ServerLevel level, BlockPos base) {
        for (int chunkDelta = 40; chunkDelta <= 80; chunkDelta += 8) {
            int probeX = base.getX() + (chunkDelta << 4);
            int probeZ = base.getZ();
            int cx = SectionPos.blockToSectionCoord(probeX);
            int cz = SectionPos.blockToSectionCoord(probeZ);
            if (!level.hasChunk(cx, cz)) {
                BlockPos p = new BlockPos(probeX, base.getY(), probeZ);
                if (!level.isLoaded(p)) {
                    return p;
                }
            }
        }
        return null;
    }

    private static Block findDeterministicModdedBlock() {
        return BuiltInRegistries.BLOCK.entrySet().stream()
                .filter(e -> {
                    ResourceLocation id = e.getKey().location();
                    String ns = id.getNamespace();
                    if ("minecraft".equals(ns) || "aria".equals(ns)) {
                        return false;
                    }
                    BlockState state = e.getValue().defaultBlockState();
                    return !state.isAir() && !state.hasBlockEntity();
                })
                .sorted(Comparator.comparing(e -> e.getKey().location().toString()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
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

    private static Zombie spawnFrozenZombie(ServerLevel level, double x, double y, double z) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create Zombie");
        }
        zombie.moveTo(x, y, z, 0.0F, 0.0F);
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        level.addFreshEntity(zombie);
        return zombie;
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
        touchedBlocks.clear();
    }

    private static void discardCompanionsFor(MinecraftServer server, UUID ownerUuid) {
        for (ServerLevel lvl : server.getAllLevels()) {
            List<AriaCompanionEntity> toDiscard = new ArrayList<>();
            for (Entity entity : lvl.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity companion
                        && companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                    toDiscard.add(companion);
                }
            }
            toDiscard.forEach(Entity::discard);
        }
    }

    private static void cleanupPlayerAndBlocks(
            ServerLevel level,
            MinecraftServer server,
            ServerPlayer owner,
            AriaCompanionEntity companion,
            SessionContext session,
            List<BlockPos> touchedBlocks) {
        if (companion != null) {
            companion.discard();
        }
        discardCompanionsFor(server, owner.getUUID());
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
        try {
            var list = server.getPlayerList();
            Field byUuidField = net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");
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
            var list = server.getPlayerList();
            Field byUuidField = net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");
            byUuidField.setAccessible(true);
            Map<UUID, ServerPlayer> byUuid = (Map<UUID, ServerPlayer>) byUuidField.get(list);
            byUuid.remove(player.getUUID());
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    private static JsonObject extractUserContext(String rawRequestBody) {
        JsonObject root = JsonParser.parseString(rawRequestBody).getAsJsonObject();
        var messages = root.getAsJsonArray("messages");
        String userContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        return JsonParser.parseString(userContent).getAsJsonObject();
    }

    private static final class RecordingUi implements DialogueUiCallback {
        volatile CountDownLatch errorLatch = new CountDownLatch(0);
        volatile CountDownLatch ambientLatch = new CountDownLatch(0);
        final List<String> errorCodes = new CopyOnWriteArrayList<>();
        final List<PendingCompanionObservation> ambientObservations = new CopyOnWriteArrayList<>();

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {}

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {
            errorCodes.add(errorCode);
            errorLatch.countDown();
        }

        @Override
        public void onPendingChanged(boolean pending, String requestId) {}

        @Override
        public void onConnectionStateChanged(
                com.aria.companion.protocol.ConnectionState state, String detail) {}

        @Override
        public void onOverheadBubble(String speakerName, String bubbleText, long durationMs) {}

        @Override
        public void onSessionChanged(SessionContext session) {}

        @Override
        public void onAmbientObservation(PendingCompanionObservation observation) {
            ambientObservations.add(observation);
            ambientLatch.countDown();
        }
    }
}
