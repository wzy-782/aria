package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaExplorationSavedData;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.ExplorationObservationRecorder;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort.ScopeSnapshot;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Headless NeoForge 1.21.1 GameTests for Wave 4A Track 1:
 * monotonic {@code gameTime} capture, {@link AriaExplorationSavedData} attribution NBT round-trip,
 * {@link ExplorationObservationRecorder} witnessed vs separated/absent tagging, and
 * {@link GameEventCapture} witnessed vs unwitnessed player death/respawn with zero passive HTTP calls.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave4MemoryAndContinuityGameTests {
    private static final int BLOCK_FLAGS = 2 | 16;
    private static final int CHUNK_PROMOTION_RING_RADIUS = 2;
    private static final int FORCED_TICKET_RADIUS = 3;
    private static final long CHUNK_ENTITY_TICKING_WAIT_MS = 15_000L;

    private Wave4MemoryAndContinuityGameTests() {}

    @GameTest(template = "empty", batch = "wave4_01", timeoutTicks = 200)
    public static void wave4_01GameTimeCaptureUnaffectedBySetDayTime(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos base = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        ServerPlayer player = registerListedFakePlayer(level, server, "AriaW401Clock");
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w4-01", worldData.getSaveId(), player.getUUID().toString());
        long originalDayTime = level.getDayTime();
        try {
            level.getChunk(base);
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D);
            worldData.setCompanionMode(player.getUUID(), AriaCompanionMode.STAY);

            TurnGameContextCapture before = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            long expectedGameTime = level.getGameTime();
            helper.assertTrue(before.gameTimeTicks() >= 0L, "Expected non-negative gameTimeTicks");
            helper.assertTrue(before.gameTimeTicks() == expectedGameTime,
                    "Expected gameTimeTicks=" + expectedGameTime + ", got " + before.gameTimeTicks());
            helper.assertTrue("STAY".equals(before.companionMode()),
                    "Expected STAY companionMode, got " + before.companionMode());

            // Simulating /time set must not advance monotonic gameTimeTicks.
            level.setDayTime(originalDayTime + 5L * 24_000L);
            worldData.setCompanionMode(player.getUUID(), AriaCompanionMode.FOLLOW);
            TurnGameContextCapture after = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            helper.assertTrue(after.gameTimeTicks() == before.gameTimeTicks(),
                    "setDayTime must not alter gameTimeTicks: before=" + before.gameTimeTicks()
                            + " after=" + after.gameTimeTicks());
            helper.assertTrue("FOLLOW".equals(after.companionMode()),
                    "Expected FOLLOW companionMode, got " + after.companionMode());
        } finally {
            level.setDayTime(originalDayTime);
            cleanupPlayer(level, server, player, null, session, List.of());
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave4_02", timeoutTicks = 200)
    public static void wave4_02ExplorationSavedDataNbtRoundTripAndLegacy(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("aria-w4-nbt-");
            Path nbtFile = tempDir.resolve("exploration.nbt");
            SessionContext session = new SessionContext("sess-w4-02", "save-w4-02", UUID.randomUUID().toString());

            AriaExplorationSavedData data = new AriaExplorationSavedData();
            data.recordObservation(session, new ExplorationObservation(
                    ObservationKind.STRUCTURE_OBSERVED, "demo:pine_beacon", "Pine Beacon", "demo",
                    "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                    VisibilityLevel.PUBLIC, 10_000L, 12_000L, 2, "",
                    MemoryAttribution.WITNESSED_JOINTLY, "ember,aria"));
            data.recordObservation(session, new ExplorationObservation(
                    ObservationKind.ENTITY_ENCOUNTERED, "minecraft:skeleton", "Skeleton", "minecraft",
                    "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                    VisibilityLevel.PUBLIC, 15_000L, 15_000L, 1, "",
                    MemoryAttribution.UNSEEN, ""));

            CompoundTag saved = data.save(new CompoundTag(), level.registryAccess());
            NbtIo.write(saved, nbtFile);
            CompoundTag readBack = NbtIo.read(nbtFile);
            helper.assertTrue(readBack != null, "Expected non-null NBT read back");

            AriaExplorationSavedData reloaded = AriaExplorationSavedData.load(readBack, level.registryAccess());
            List<ExplorationObservation> obs = reloaded.getVisibleObservations(session, null, 8);
            ExplorationObservation beacon = findById(obs, "demo:pine_beacon");
            ExplorationObservation skeleton = findById(obs, "minecraft:skeleton");
            helper.assertTrue(beacon != null
                            && beacon.attribution() == MemoryAttribution.WITNESSED_JOINTLY
                            && "aria,ember".equals(beacon.witnessedCompanionId())
                            && beacon.encounterState() == EncounterState.COMPLETED_UNKNOWN,
                    "Unexpected reloaded beacon: " + beacon);
            helper.assertTrue(skeleton != null
                            && skeleton.attribution() == MemoryAttribution.UNSEEN
                            && skeleton.witnessedCompanionId().isEmpty(),
                    "Unexpected reloaded skeleton: " + skeleton);

            // Legacy NBT lacking Attribution / WitnessedCompanionId loads cleanly as NONE / "".
            CompoundTag legacyRow = new CompoundTag();
            legacyRow.putString("Kind", "STRUCTURE_OBSERVED");
            legacyRow.putString("RegistryId", "demo:legacy_ruin");
            legacyRow.putString("DisplayName", "Legacy Ruin");
            legacyRow.putString("ModId", "demo");
            legacyRow.putString("Dimension", "minecraft:overworld");
            legacyRow.putString("EncounterState", "COMPLETED_UNKNOWN");
            legacyRow.putString("Visibility", "PUBLIC");
            legacyRow.putLong("FirstObservedAtMs", 1_000L);
            legacyRow.putLong("LastObservedAtMs", 1_000L);
            legacyRow.putInt("ObservationCount", 1);
            ListTag obsList = new ListTag();
            obsList.add(legacyRow);
            CompoundTag scopeTag = new CompoundTag();
            scopeTag.putString("SaveId", session.saveId());
            scopeTag.putString("PlayerUuid", session.playerUuid());
            scopeTag.put("Observations", obsList);
            ListTag scopes = new ListTag();
            scopes.add(scopeTag);
            CompoundTag legacyRoot = new CompoundTag();
            legacyRoot.put("Scopes", scopes);

            AriaExplorationSavedData legacyLoaded = AriaExplorationSavedData.load(legacyRoot, level.registryAccess());
            ExplorationObservation legacy = findById(
                    legacyLoaded.getVisibleObservations(session, null, 8), "demo:legacy_ruin");
            helper.assertTrue(legacy != null
                            && legacy.attribution() == MemoryAttribution.NONE
                            && legacy.witnessedCompanionId().isEmpty()
                            && legacy.encounterState() == EncounterState.COMPLETED_UNKNOWN,
                    "Unexpected legacy observation: " + legacy);
        } catch (Exception ex) {
            helper.fail("wave4_02 failed: " + ex.getMessage());
            return;
        } finally {
            deleteRecursively(tempDir);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave4_03", timeoutTicks = 400)
    public static void wave4_03ExplorationRecorderWitnessedVsSeparatedAndAbsent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos base = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        BlockPos farPos = base.offset(64, 0, 0);
        ServerPlayer player = registerListedFakePlayer(level, server, "AriaW403Rec");
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w4-03", worldData.getSaveId(), player.getUUID().toString());
        List<ChunkPos> forcedChunks = new ArrayList<>();
        List<BlockPos> touchedBlocks = new ArrayList<>();
        AriaCompanionEntity companion = null;
        try {
            forceAndLoadChunkRing(level, new ChunkPos(base), forcedChunks);
            forceAndLoadChunkRing(level, new ChunkPos(farPos), forcedChunks);
            awaitPositionsEntityTicking(server, level, List.of(base, farPos), CHUNK_ENTITY_TICKING_WAIT_MS);
            buildStoneFloor(level, base.below(), 4, touchedBlocks);
            buildStoneFloor(level, farPos.below(), 2, touchedBlocks);

            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D);
            worldData.setActiveCharacter(player.getUUID(), PlanningCompanionId.EMBER);
            worldData.setCompanionMode(player.getUUID(), AriaCompanionMode.STAY);

            SaveScopedExplorationService service =
                    new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
            ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(service, true);

            // 1. Absent companion -> UNSEEN.
            recorder.recordLandmark(player, session, "demo:absent_arch", "Absent Arch",
                    EncounterState.COMPLETED_UNKNOWN, "");

            // 2. Companion within 48 blocks -> WITNESSED_JOINTLY for ember.
            companion = spawnOwnedCompanion(
                    level, player, base.getX() + 3.5D, base.getY(), base.getZ() + 0.5D,
                    AriaCompanionMode.STAY, PlanningCompanionId.EMBER);
            worldData.setCompanionUuid(player.getUUID(), companion.getUUID());
            recorder.recordLandmark(player, session, "demo:near_arch", "Near Arch",
                    EncounterState.COMPLETED_UNKNOWN, "");
            // Companion entity itself remains excluded.
            recorder.recordEntityEncounter(player, session, companion);

            // 3. Player moved 64 blocks away (> 48 blocks) -> UNSEEN.
            positionPlayer(player, farPos.getX() + 0.5D, farPos.getY(), farPos.getZ() + 0.5D);
            recorder.recordLandmark(player, session, "demo:far_arch", "Far Arch",
                    EncounterState.COMPLETED_UNKNOWN, "");

            List<ExplorationObservation> persisted =
                    AriaExplorationSavedData.get(server).getObservationsForScope(session.saveId(), player.getUUID());
            ExplorationObservation absent = findById(persisted, "demo:absent_arch");
            ExplorationObservation near = findById(persisted, "demo:near_arch");
            ExplorationObservation far = findById(persisted, "demo:far_arch");
            helper.assertTrue(absent != null && absent.attribution() == MemoryAttribution.UNSEEN,
                    "Expected absent_arch UNSEEN, got " + absent);
            helper.assertTrue(near != null
                            && near.attribution() == MemoryAttribution.WITNESSED_JOINTLY
                            && "ember".equals(near.witnessedCompanionId())
                            && near.forCompanion("aria").attribution() == MemoryAttribution.UNSEEN,
                    "Expected near_arch WITNESSED_JOINTLY(ember), got " + near);
            helper.assertTrue(far != null && far.attribution() == MemoryAttribution.UNSEEN,
                    "Expected far_arch UNSEEN, got " + far);
            helper.assertTrue(findById(persisted, "aria:aria_companion") == null,
                    "aria:aria_companion must remain excluded");
        } finally {
            cleanupPlayer(level, server, player, companion, session, touchedBlocks);
            releaseForcedChunks(level, forcedChunks);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wave4_04", timeoutTicks = 400)
    public static void wave4_04WitnessedVsUnwitnessedDeathRespawnZeroPassiveHttp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(new BlockPos(8, 12, 8));
        BlockPos base = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        BlockPos farPos = base.offset(64, 0, 0);
        ServerPlayer player = registerListedFakePlayer(level, server, "AriaW404Respawn");
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext("sess-w4-04", worldData.getSaveId(), player.getUUID().toString());
        List<ChunkPos> forcedChunks = new ArrayList<>();
        List<BlockPos> touchedBlocks = new ArrayList<>();
        AriaCompanionEntity companion = null;
        HttpServer httpServer = null;
        CloudConfigManager cfg = null;
        AriaBridgeService bridge = null;
        IEventBus localBus = null;
        Path tempDir = null;
        AtomicInteger httpCalls = new AtomicInteger(0);

        try {
            forceAndLoadChunkRing(level, new ChunkPos(base), forcedChunks);
            forceAndLoadChunkRing(level, new ChunkPos(farPos), forcedChunks);
            awaitPositionsEntityTicking(server, level, List.of(base, farPos), CHUNK_ENTITY_TICKING_WAIT_MS);
            buildStoneFloor(level, base.below(), 4, touchedBlocks);
            buildStoneFloor(level, farPos.below(), 2, touchedBlocks);

            httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            httpServer.createContext("/", exchange -> {
                httpCalls.incrementAndGet();
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            httpServer.start();
            String baseUrl = "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/v1";

            tempDir = Files.createTempDirectory("aria-w4-respawn-");
            cfg = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, tempDir.resolve("cloud.json"));
            cfg.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "w4-test", 3_000, 128),
                    "sk-test-local-w4-ephemeral",
                    false);
            FileSharedMemoryStore sharedStore = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem"));
            bridge = McRegistrationHooks.createBridgeService(
                    AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 3_000), cfg);
            bridge.setSharedMemoryPort(sharedStore);

            GameEventCapture capture = new GameEventCapture(bridge);
            capture.setSharedMemoryPort(sharedStore);
            localBus = BusBuilder.builder().build();
            capture.register(localBus);

            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D);
            worldData.setActiveCharacter(player.getUUID(), PlanningCompanionId.LYRA);
            worldData.setCompanionMode(player.getUUID(), AriaCompanionMode.STAY);
            companion = spawnOwnedCompanion(
                    level, player, base.getX() + 3.5D, base.getY(), base.getZ() + 0.5D,
                    AriaCompanionMode.STAY, PlanningCompanionId.LYRA);
            worldData.setCompanionUuid(player.getUUID(), companion.getUUID());

            localBus.post(new ServerStartedEvent(server));
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(player));
            SessionContext activeSession = bridge.getActiveSession().orElse(session);
            session = activeSession;
            // Keep companion in STAY after login and reset counter before death/respawn sequence.
            worldData.setCompanionMode(player.getUUID(), AriaCompanionMode.STAY);
            httpCalls.set(0);

            // 1. Witnessed death + End-conquered respawn must NOT increment and clears pending death.
            localBus.post(new LivingDeathEvent(player, level.damageSources().generic()));
            localBus.post(new PlayerEvent.PlayerRespawnEvent(player, true));
            helper.assertTrue(sharedStore.loadSnapshot(activeSession, "lyra").witnessedRespawnCount() == 0,
                    "isEndConquered=true must not increment witnessed_respawn_count");
            localBus.post(new PlayerEvent.PlayerRespawnEvent(player, false));
            helper.assertTrue(sharedStore.loadSnapshot(activeSession, "lyra").witnessedRespawnCount() == 0,
                    "isEndConquered=true must clear pending witnessed death");

            // 2. Fresh witnessed death + real respawn increments once for lyra with WITNESSED_JOINTLY, not for aria.
            localBus.post(new LivingDeathEvent(player, level.damageSources().generic()));
            localBus.post(new PlayerEvent.PlayerRespawnEvent(player, false));
            ScopeSnapshot afterFirst = sharedStore.loadSnapshot(activeSession, "lyra");
            helper.assertTrue(afterFirst.witnessedRespawnCount() == 1,
                    "Expected witnessed_respawn_count=1, got " + afterFirst.witnessedRespawnCount());
            helper.assertTrue(sharedStore.loadSnapshot(activeSession, "aria").witnessedRespawnCount() == 0,
                    "Other companion must stay at 0");
            SharedMemoryEntry respawnEntry = afterFirst.entries().stream()
                    .filter(e -> e.kind() == SharedMemoryEntry.Kind.WITNESSED_RESPAWN)
                    .findFirst().orElse(null);
            helper.assertTrue(respawnEntry != null
                            && respawnEntry.attribution() == MemoryAttribution.WITNESSED_JOINTLY
                            && !respawnEntry.untrusted()
                            && !respawnEntry.summary().contains(player.getName().getString()),
                    "Unexpected respawn entry: " + respawnEntry);

            // 3. Separated (> 48 blocks) at death time -> NOT witnessed even if respawning near companion.
            positionPlayer(player, farPos.getX() + 0.5D, farPos.getY(), farPos.getZ() + 0.5D);
            localBus.post(new LivingDeathEvent(player, level.damageSources().generic()));
            positionPlayer(player, base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D);
            localBus.post(new PlayerEvent.PlayerRespawnEvent(player, false));
            helper.assertTrue(sharedStore.loadSnapshot(activeSession, "lyra").witnessedRespawnCount() == 1,
                    "Separated death must not increment witnessed_respawn_count");

            // 4. Canceled death while present -> NOT witnessed.
            LivingDeathEvent canceled = new LivingDeathEvent(player, level.damageSources().generic());
            canceled.setCanceled(true);
            localBus.post(canceled);
            localBus.post(new PlayerEvent.PlayerRespawnEvent(player, false));
            helper.assertTrue(sharedStore.loadSnapshot(activeSession, "lyra").witnessedRespawnCount() == 1,
                    "Canceled death must not increment witnessed_respawn_count");

            // 5. Absent companion -> NOT witnessed.
            companion.discard();
            companion = null;
            localBus.post(new LivingDeathEvent(player, level.damageSources().generic()));
            localBus.post(new PlayerEvent.PlayerRespawnEvent(player, false));
            helper.assertTrue(sharedStore.loadSnapshot(activeSession, "lyra").witnessedRespawnCount() == 1,
                    "Absent-companion death must not increment witnessed_respawn_count");

            // 6. Zero passive HTTP calls across all death/respawn events.
            Thread.sleep(150L);
            helper.assertTrue(httpCalls.get() == 0,
                    "Expected 0 passive HTTP calls on death/respawn, got " + httpCalls.get());
        } catch (Exception ex) {
            helper.fail("wave4_04 failed: " + ex.getMessage());
            return;
        } finally {
            if (localBus != null) {
                localBus.post(new ServerStoppingEvent(server));
            }
            if (bridge != null) {
                bridge.shutdown();
            }
            if (cfg != null) {
                cfg.shutdown();
            }
            if (httpServer != null) {
                httpServer.stop(0);
            }
            cleanupPlayer(level, server, player, companion, session, touchedBlocks);
            releaseForcedChunks(level, forcedChunks);
            deleteRecursively(tempDir);
        }
        helper.succeed();
    }

    private static ExplorationObservation findById(List<ExplorationObservation> list, String registryId) {
        for (ExplorationObservation obs : list) {
            if (obs != null && registryId.equals(obs.registryId())) {
                return obs;
            }
        }
        return null;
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
            MinecraftServer server, ServerLevel level, List<BlockPos> positions, long maxWaitMs) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(500L, maxWaitMs));
        server.managedBlock(() -> {
            level.getChunkSource().pollTask();
            boolean allReady = true;
            for (BlockPos pos : positions) {
                if (!level.isPositionEntityTicking(pos)) {
                    allReady = false;
                    break;
                }
            }
            if (allReady || System.nanoTime() >= deadlineNanos) {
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

    private static void positionPlayer(ServerPlayer player, double x, double y, double z) {
        player.setPos(x, y, z);
        player.setOnGround(true);
    }

    private static void buildStoneFloor(
            ServerLevel level, BlockPos center, int radiusXZ, List<BlockPos> touchedBlocks) {
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                BlockPos pos = center.offset(dx, 0, dz).immutable();
                touchedBlocks.add(pos);
                level.setBlock(pos, Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            }
        }
    }

    private static void cleanupPlayer(
            ServerLevel level,
            MinecraftServer server,
            ServerPlayer owner,
            AriaCompanionEntity companion,
            SessionContext session,
            List<BlockPos> touchedBlocks) {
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
        for (int i = touchedBlocks.size() - 1; i >= 0; i--) {
            BlockPos pos = touchedBlocks.get(i);
            if (level.isLoaded(pos)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static ServerPlayer registerListedFakePlayer(
            ServerLevel level, MinecraftServer server, String username) {
        FakePlayer player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), username));
        try {
            Field byUuidField = PlayerList.class.getDeclaredField("playersByUUID");
            byUuidField.setAccessible(true);
            ((Map<UUID, ServerPlayer>) byUuidField.get(server.getPlayerList())).put(player.getUUID(), player);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to register listed FakePlayer", e);
        }
        return player;
    }

    @SuppressWarnings("unchecked")
    private static void unregisterListedFakePlayer(MinecraftServer server, ServerPlayer player) {
        if (player == null) {
            return;
        }
        try {
            Field byUuidField = PlayerList.class.getDeclaredField("playersByUUID");
            byUuidField.setAccessible(true);
            ((Map<UUID, ServerPlayer>) byUuidField.get(server.getPlayerList())).remove(player.getUUID());
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    private static void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Best-effort cleanup.
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }
}
