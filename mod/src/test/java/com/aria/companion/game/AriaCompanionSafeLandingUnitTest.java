package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.CloudConfigManager;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pure JUnit 5 tests for {@link AriaCompanionEntity} safe-landing helpers:
 * 8-direction flank/rear-flank ordering with crosshair-center deprioritization,
 * zero/non-finite/null boundary safety, exact 0.6 x 1.8 standing AABB geometry,
 * hazardous floor/occupancy block classification, {@link AriaCompanionEntity.SummonResult}
 * compatibility constructors, and no-key JAVA_LIVE zero-cloud-request contract.
 */
class AriaCompanionSafeLandingUnitTest {

    @BeforeAll
    static synchronized void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();
        ensureVanillaHazardTagsBound();
    }

    private static void ensureVanillaHazardTagsBound() {
        Map<TagKey<Block>, List<Holder<Block>>> blockTags = new LinkedHashMap<>();
        BuiltInRegistries.BLOCK.getTags().forEach(pair ->
                blockTags.put(pair.getFirst(), pair.getSecond().stream().toList()));
        boolean blockTagsChanged = false;
        blockTagsChanged |= bindBlockTagIfEmpty(blockTags, BlockTags.FIRE, Blocks.FIRE, Blocks.SOUL_FIRE);
        blockTagsChanged |= bindBlockTagIfEmpty(blockTags, BlockTags.CAMPFIRES, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE);
        blockTagsChanged |= bindBlockTagIfEmpty(
                blockTags, BlockTags.PORTALS, Blocks.NETHER_PORTAL, Blocks.END_PORTAL, Blocks.END_GATEWAY);
        if (blockTagsChanged) {
            BuiltInRegistries.BLOCK.bindTags(blockTags);
        }

        if (BuiltInRegistries.FLUID.getTag(FluidTags.LAVA).map(hs -> hs.size() == 0).orElse(true)) {
            Map<TagKey<Fluid>, List<Holder<Fluid>>> fluidTags = new LinkedHashMap<>();
            BuiltInRegistries.FLUID.getTags().forEach(pair ->
                    fluidTags.put(pair.getFirst(), pair.getSecond().stream().toList()));
            fluidTags.put(
                    FluidTags.LAVA,
                    List.of(
                            BuiltInRegistries.FLUID.getHolder(BuiltInRegistries.FLUID.getKey(Fluids.LAVA))
                                    .orElseThrow(),
                            BuiltInRegistries.FLUID.getHolder(BuiltInRegistries.FLUID.getKey(Fluids.FLOWING_LAVA))
                                    .orElseThrow()));
            BuiltInRegistries.FLUID.bindTags(fluidTags);
        }
    }

    private static boolean bindBlockTagIfEmpty(
            Map<TagKey<Block>, List<Holder<Block>>> blockTags, TagKey<Block> tag, Block... blocks) {
        if (!BuiltInRegistries.BLOCK.getTag(tag).map(hs -> hs.size() == 0).orElse(true)) {
            return false;
        }
        List<Holder<Block>> holders = new ArrayList<>(blocks.length);
        for (Block block : blocks) {
            holders.add(BuiltInRegistries.BLOCK.getHolder(BuiltInRegistries.BLOCK.getKey(block)).orElseThrow());
        }
        blockTags.put(tag, holders);
        return true;
    }

    @Test
    void facingEastPrioritizesFlanksAndPushesCrosshairLastDeterministically() {
        List<int[]> offsets = AriaCompanionEntity.buildSafeLandingOffsets(1.0D, 0.0D);
        assertAllUniqueNonZeroWithinRadiusTwo(offsets);

        // Top two candidates must be pure flanks {0, +/-2} and never front crosshair {+2,0}/{+1,0}.
        int[] first = offsets.get(0);
        int[] second = offsets.get(1);
        assertEquals(0, first[0], "First candidate facing East must sit on flank (dx=0)");
        assertEquals(2, Math.abs(first[1]), "First candidate facing East must sit 2 blocks to the side");
        assertEquals(0, second[0], "Second candidate facing East must sit on opposite flank (dx=0)");
        assertEquals(2, Math.abs(second[1]), "Second candidate facing East must sit 2 blocks to the side");
        assertNotEquals(first[1], second[1], "First two candidates must cover both left and right flanks");

        // Direct front crosshair slots {+2,0} and {+1,0} must be last-resort.
        int idxFrontTwo = indexOfOffset(offsets, 2, 0);
        int idxFrontOne = indexOfOffset(offsets, 1, 0);
        assertTrue(idxFrontTwo >= 22, "Front crosshair {+2,0} must be last-resort, got index=" + idxFrontTwo);
        assertTrue(idxFrontOne >= 22, "Front crosshair {+1,0} must be last-resort, got index=" + idxFrontOne);

        // Candidate ordering must be 100% deterministic across repeated calls.
        List<int[]> repeated = AriaCompanionEntity.buildSafeLandingOffsets(1.0D, 0.0D);
        assertEquals(offsets.size(), repeated.size());
        for (int i = 0; i < offsets.size(); i++) {
            assertArrayEquals(offsets.get(i), repeated.get(i), "Offset order diverged at index " + i);
        }
    }

    @Test
    void avoidsCrosshairCenterAcrossAllEightCardinalAndDiagonalDirections() {
        double[][] directions = {
            {1.0D, 0.0D},         // East
            {-1.0D, 0.0D},        // West
            {0.0D, 1.0D},         // South
            {0.0D, -1.0D},        // North
            {0.7071D, 0.7071D},   // South-East
            {-0.7071D, 0.7071D},  // South-West
            {0.7071D, -0.7071D},  // North-East
            {-0.7071D, -0.7071D}  // North-West
        };

        for (double[] dir : directions) {
            double len = Math.hypot(dir[0], dir[1]);
            double fx = dir[0] / len;
            double fz = dir[1] / len;

            List<int[]> offsets = AriaCompanionEntity.buildSafeLandingOffsets(dir[0], dir[1]);
            assertAllUniqueNonZeroWithinRadiusTwo(offsets);

            // First candidate must lie on flank/rear-flank (outside forward cone, cos <= 0.15).
            int[] first = offsets.get(0);
            double firstCos = (first[0] * fx + first[1] * fz) / Math.hypot(first[0], first[1]);
            assertTrue(
                    firstCos <= 0.15D,
                    "First candidate {" + first[0] + "," + first[1] + "} fell inside forward cone for look=("
                            + dir[0] + "," + dir[1] + "), cos=" + firstCos);

            // Last candidate must lie in the direct forward crosshair direction (cos >= 0.85).
            int[] last = offsets.get(offsets.size() - 1);
            double lastCos = (last[0] * fx + last[1] * fz) / Math.hypot(last[0], last[1]);
            assertTrue(
                    lastCos >= 0.85D,
                    "Last candidate {" + last[0] + "," + last[1] + "} expected in forward crosshair cone for look=("
                            + dir[0] + "," + dir[1] + "), cos=" + lastCos);
        }
    }

    @Test
    void handlesZeroNonFiniteLookVectorsAndNullBoundaryInputsSafely() {
        double[][] degenerateLooks = {
            {0.0D, 0.0D},
            {1.0E-6D, -1.0E-6D},
            {Double.NaN, 0.0D},
            {0.0D, Double.NaN},
            {Double.NaN, Double.NaN},
            {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY},
            {Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY},
            {Double.POSITIVE_INFINITY, 0.0D},
            {0.0D, Double.NEGATIVE_INFINITY}
        };

        for (double[] look : degenerateLooks) {
            List<int[]> offsets = AriaCompanionEntity.buildSafeLandingOffsets(look[0], look[1]);
            assertAllUniqueNonZeroWithinRadiusTwo(offsets);
        }

        // Null / boundary checks must fail closed without throwing or falling back to unsafe coordinates.
        assertFalse(AriaCompanionEntity.isSafeStandPos(null, BlockPos.ZERO));
        assertFalse(AriaCompanionEntity.isSafeStandPos(null, null));
        assertEquals(Optional.empty(), AriaCompanionEntity.findSafePositionNearSafe(null, null));
        assertNull(AriaCompanionEntity.findSafePositionNear(null, null));
    }

    @Test
    void companionStandingBoxMatchesZeroPointSixByOnePointEightPrecision() {
        BlockPos pos = new BlockPos(10, 64, -20);
        AABB box = AriaCompanionEntity.companionStandingBox(pos);

        assertEquals(10.2D, box.minX, 1.0E-9D);
        assertEquals(64.0D, box.minY, 1.0E-9D);
        assertEquals(-19.8D, box.minZ, 1.0E-9D);
        assertEquals(10.8D, box.maxX, 1.0E-9D);
        assertEquals(65.8D, box.maxY, 1.0E-9D);
        assertEquals(-19.2D, box.maxZ, 1.0E-9D);
        assertEquals(0.6D, box.getXsize(), 1.0E-9D);
        assertEquals(1.8D, box.getYsize(), 1.0E-9D);
        assertEquals(0.6D, box.getZsize(), 1.0E-9D);

        AABB originBox = AriaCompanionEntity.companionStandingBox(BlockPos.ZERO);
        assertEquals(0.2D, originBox.minX, 1.0E-9D);
        assertEquals(0.0D, originBox.minY, 1.0E-9D);
        assertEquals(0.2D, originBox.minZ, 1.0E-9D);
        assertEquals(0.8D, originBox.maxX, 1.0E-9D);
        assertEquals(1.8D, originBox.maxY, 1.0E-9D);
        assertEquals(0.8D, originBox.maxZ, 1.0E-9D);

        AABB negativeYBox = AriaCompanionEntity.companionStandingBox(new BlockPos(-5, -60, -1));
        assertEquals(-4.8D, negativeYBox.minX, 1.0E-9D);
        assertEquals(-60.0D, negativeYBox.minY, 1.0E-9D);
        assertEquals(-0.8D, negativeYBox.minZ, 1.0E-9D);
        assertEquals(-4.2D, negativeYBox.maxX, 1.0E-9D);
        assertEquals(-58.2D, negativeYBox.maxY, 1.0E-9D);
        assertEquals(-0.2D, negativeYBox.maxZ, 1.0E-9D);
    }

    @Test
    void classifiesHazardousFloorAndOccupancyBlocksFailClosed() {
        // Null block states must fail closed as hazardous.
        assertTrue(AriaCompanionEntity.isHazardousFloorBlock(null));
        assertTrue(AriaCompanionEntity.isHazardousOccupancyBlock(null));

        List<Block> hazardousFloors = List.of(
                Blocks.MAGMA_BLOCK,
                Blocks.CAMPFIRE,
                Blocks.SOUL_CAMPFIRE,
                Blocks.FIRE,
                Blocks.SOUL_FIRE,
                Blocks.CACTUS,
                Blocks.POINTED_DRIPSTONE,
                Blocks.WITHER_ROSE,
                Blocks.POWDER_SNOW,
                Blocks.SWEET_BERRY_BUSH,
                Blocks.NETHER_PORTAL,
                Blocks.END_PORTAL,
                Blocks.LAVA);
        for (Block block : hazardousFloors) {
            assertTrue(
                    AriaCompanionEntity.isHazardousFloorBlock(block.defaultBlockState()),
                    "Expected hazardous floor rejection for " + BuiltInRegistries.BLOCK.getKey(block));
        }

        List<Block> safeFloors = List.of(
                Blocks.STONE,
                Blocks.GRASS_BLOCK,
                Blocks.DIRT,
                Blocks.OAK_PLANKS,
                Blocks.COBBLESTONE,
                Blocks.DEEPSLATE);
        for (Block block : safeFloors) {
            assertFalse(
                    AriaCompanionEntity.isHazardousFloorBlock(block.defaultBlockState()),
                    "Expected safe solid floor acceptance for " + BuiltInRegistries.BLOCK.getKey(block));
        }

        List<Block> hazardousOccupancy = List.of(
                Blocks.FIRE,
                Blocks.SOUL_FIRE,
                Blocks.CAMPFIRE,
                Blocks.SOUL_CAMPFIRE,
                Blocks.WITHER_ROSE,
                Blocks.POWDER_SNOW,
                Blocks.SWEET_BERRY_BUSH,
                Blocks.CACTUS,
                Blocks.POINTED_DRIPSTONE,
                Blocks.NETHER_PORTAL,
                Blocks.END_PORTAL,
                Blocks.COBWEB,
                Blocks.MAGMA_BLOCK);
        for (Block block : hazardousOccupancy) {
            assertTrue(
                    AriaCompanionEntity.isHazardousOccupancyBlock(block.defaultBlockState()),
                    "Expected hazardous occupancy rejection for " + BuiltInRegistries.BLOCK.getKey(block));
        }

        List<Block> nonHazardousOccupancy = List.of(
                Blocks.AIR,
                Blocks.CAVE_AIR,
                Blocks.SHORT_GRASS,
                Blocks.TORCH,
                Blocks.STONE);
        for (Block block : nonHazardousOccupancy) {
            assertFalse(
                    AriaCompanionEntity.isHazardousOccupancyBlock(block.defaultBlockState()),
                    "Expected non-hazardous occupancy classification for " + BuiltInRegistries.BLOCK.getKey(block));
        }
    }

    @Test
    void summonResultCompatConstructorAndNoKeyJavaLiveMaintainZeroCloudRequests() throws Exception {
        // 3-arg canonical constructor and 2-arg backward-compatible constructor.
        AriaCompanionEntity.SummonResult noSafeSpot = new AriaCompanionEntity.SummonResult(null, false, false);
        assertNull(noSafeSpot.companion());
        assertFalse(noSafeSpot.newlySpawned());
        assertFalse(noSafeSpot.safeSpotFound());

        AriaCompanionEntity.SummonResult compatNull = new AriaCompanionEntity.SummonResult(null, false);
        assertNull(compatNull.companion());
        assertFalse(compatNull.newlySpawned());
        assertFalse(compatNull.safeSpotFound());

        AriaCompanionEntity.SummonResult explicitSafeFlag = new AriaCompanionEntity.SummonResult(null, false, true);
        assertTrue(explicitSafeFlag.safeSpotFound());

        // Local companion controls + no-key JAVA_LIVE must make 0 outbound HTTP calls.
        AtomicInteger outboundRequests = new AtomicInteger(0);
        HttpServer trapServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CloudConfigManager cfg = CloudConfigManager.forInMemory(NativeRuntimeMode.JAVA_LIVE);
        AriaBridgeService bridge = McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000), cfg);
        try {
            int port = trapServer.getAddress().getPort();
            trapServer.createContext("/", exchange -> {
                outboundRequests.incrementAndGet();
                byte[] body = "{\"error\":\"unexpected_outbound_call\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(500, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            trapServer.start();

            cfg.saveConfiguration(
                    new CloudProviderConfig(
                            CloudProviderPreset.OPENAI_COMPATIBLE,
                            "http://127.0.0.1:" + port + "/v1",
                            "no-key-trap-model",
                            5_000,
                            256),
                    "",
                    false);
            bridge.syncNativeConnectionState(cfg.currentConnectionState(), cfg.currentStatusDetail());

            assertFalse(cfg.hasCredentialForCurrentEndpoint(), "No API key should be bound in unit test");
            assertEquals(ConnectionState.DEGRADED, cfg.currentConnectionState());

            SessionContext session = new SessionContext(
                    "sess-safe-landing-unit", "save-safe-landing-unit", "11111111-2222-3333-4444-555555555555");
            bridge.setGameBridge(new GameThreadBridge() {
                @Override
                public void runOnServerThread(Runnable task) {
                    task.run();
                }

                @Override
                public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                    return GameThreadBridge.NO_OP.captureSnapshotAsync(s);
                }

                @Override
                public ApplyOutcome applyCompanionActionOnServerThread(
                        SessionContext s, AllowedActionType action, String reason) {
                    return ApplyOutcome.APPLIED;
                }

                @Override
                public boolean summonOrCallCompanion(SessionContext s) {
                    return true;
                }

                @Override
                public void showOverheadBubbleOnCompanion(SessionContext s, String bubbleText, long durationMs) {}

                @Override
                public boolean isSessionStillCurrent(SessionContext s) {
                    return session.equals(s);
                }
            });
            bridge.setUiExecutor(Runnable::run);

            AtomicReference<CountDownLatch> latchRef = new AtomicReference<>(new CountDownLatch(1));
            AtomicReference<AriaProtocolModels.CompanionReplyResponse> replyRef = new AtomicReference<>();
            AtomicReference<String> errorCodeRef = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    replyRef.set(reply);
                    latchRef.get().countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errorCodeRef.set(errorCode);
                    latchRef.get().countDown();
                }

                @Override
                public void onPendingChanged(boolean pending, String activeRequestId) {}

                @Override
                public void onConnectionStateChanged(ConnectionState state, String detail) {}

                @Override
                public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

                @Override
                public void onSessionChanged(SessionContext newSession) {}
            });
            bridge.onSessionStarted(session);

            // Local controls and direct command ("跟我来") stay 100% local.
            assertTrue(bridge.issueLocalControl(AllowedActionType.FOLLOW));
            assertTrue(bridge.issueLocalControl(AllowedActionType.STAY));
            assertTrue(bridge.summonOrCallCompanion());

            bridge.sendMessage("跟我来", false);
            assertTrue(latchRef.get().await(5, TimeUnit.SECONDS), "Timed out waiting for local_command reply");
            assertNotNull(replyRef.get());
            assertEquals("local_command", replyRef.get().mode);

            // General dialogue without API key fails closed with missing_api_key and 0 outbound HTTP calls.
            latchRef.set(new CountDownLatch(1));
            replyRef.set(null);
            errorCodeRef.set("");
            bridge.sendMessage("这里安全吗？", false);
            assertTrue(latchRef.get().await(5, TimeUnit.SECONDS), "Timed out waiting for missing_api_key error");
            assertNull(replyRef.get());
            assertEquals("missing_api_key", errorCodeRef.get());

            // Safe landing helper remains 100% local and outbound HTTP count stays 0.
            assertEquals(24, AriaCompanionEntity.buildSafeLandingOffsets(1.0D, 0.0D).size());
            assertEquals(0, outboundRequests.get(), "No-key JAVA_LIVE and local controls must make 0 cloud requests");
        } finally {
            bridge.shutdown();
            cfg.shutdown();
            trapServer.stop(0);
        }
    }

    private static int indexOfOffset(List<int[]> offsets, int targetDx, int targetDz) {
        for (int i = 0; i < offsets.size(); i++) {
            int[] pair = offsets.get(i);
            if (pair[0] == targetDx && pair[1] == targetDz) {
                return i;
            }
        }
        fail("Offset {" + targetDx + "," + targetDz + "} missing from candidates");
        return -1;
    }

    private static void assertAllUniqueNonZeroWithinRadiusTwo(List<int[]> offsets) {
        assertEquals(24, offsets.size(), "Expected exactly 24 unique horizontal offsets");
        Set<String> seen = new HashSet<>();
        for (int[] offset : offsets) {
            assertEquals(2, offset.length);
            int dx = offset[0];
            int dz = offset[1];
            assertFalse(dx == 0 && dz == 0, "Origin {0,0} must not appear in landing offsets");
            assertTrue(dx >= -2 && dx <= 2 && dz >= -2 && dz <= 2, "Offset out of radius-2 bounds: " + dx + "," + dz);
            assertTrue(seen.add(dx + "," + dz), "Duplicate offset: " + dx + "," + dz);
        }
    }
}
