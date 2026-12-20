package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Deterministic barrier-controlled unit tests for Wave-3 Gap 4a pre-dispatch reload freshness in
 * {@link LocalModpackKnowledgeService} and {@link DefaultTurnEvidenceProvider}.
 *
 * <p>Uses only explicit latches/barriers via {@link LocalModpackKnowledgeService#createForLifecycleTesting},
 * with zero sleeps and zero wall-clock timing assertions.
 */
class W3ReloadFreshnessServiceTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-w3-svc", "save-w3-svc", "player-w3-svc");
    private static final long LATCH_TIMEOUT_SECONDS = 5L;

    private static final FixtureSpec R1 = new FixtureSpec(
            "minecraft:oak_planks",
            "minecraft:oak_button",
            "gamma:kiln_alpha",
            "minecraft:raw_iron",
            "minecraft:iron_ingot",
            "minecraft:smelt_iron_r1");
    private static final FixtureSpec R2 = new FixtureSpec(
            "minecraft:birch_planks",
            "minecraft:birch_button",
            "zeta:kiln_beta",
            "minecraft:raw_copper",
            "minecraft:copper_ingot",
            "minecraft:smelt_copper_r2");
    private static final FixtureSpec R3 = new FixtureSpec(
            "minecraft:spruce_planks",
            "minecraft:spruce_button",
            "theta:kiln_gamma",
            "minecraft:raw_gold",
            "minecraft:gold_ingot",
            "minecraft:smelt_gold_r3");
    private static final FixtureSpec R4 = new FixtureSpec(
            "minecraft:cherry_planks",
            "minecraft:cherry_button",
            "kappa:kiln_delta",
            "minecraft:sand",
            "minecraft:glass",
            "minecraft:smelt_glass_r4");

    private final List<LocalModpackKnowledgeService> services = new ArrayList<>();
    private final List<ExecutorService> pools = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (LocalModpackKnowledgeService svc : services) {
            svc.shutdown();
        }
        services.clear();
        for (ExecutorService pool : pools) {
            pool.shutdownNow();
        }
        pools.clear();
    }

    private ExecutorService newSinglePool() {
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aria-w3-svc-test-worker");
            t.setDaemon(true);
            return t;
        });
        pools.add(pool);
        return pool;
    }

    private LocalModpackKnowledgeService track(LocalModpackKnowledgeService svc) {
        services.add(svc);
        return svc;
    }

    // 1. Full pre-dispatch -> mid-build -> published lifecycle across all freshness-bearing APIs.
    @Test
    void markReloadPendingMarksAllQueriesIncompleteRetainsR1UntilAsyncPublish() throws Exception {
        ExecutorService pool = newSinglePool();
        AtomicInteger submissions = new AtomicInteger(0);
        AtomicInteger buildsStarted = new AtomicInteger(0);
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        Executor countingExecutor = cmd -> {
            submissions.incrementAndGet();
            pool.execute(cmd);
        };
        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                countingExecutor,
                cap -> {
                    buildsStarted.incrementAndGet();
                    if (cap.generation() == 2L) {
                        gen2Started.countDown();
                        awaitLatch(releaseGen2, "releaseGen2");
                    }
                }));
        DefaultTurnEvidenceProvider provider = createProvider(service);
        TurnGameContextCapture ctx = verifiedCarriedContext();

        try {
            service.updateFromCapture(R1.toCapture(1L));
            assertEquals(1, buildsStarted.get());
            assertEquals(0, submissions.get());
            assertEquals(1L, service.requestedGeneration());
            assertEquals(1L, service.publishedGeneration());
            assertEquals(1L, service.currentGeneration());
            assertTrue(service.getMetrics().indexReady());
            assertEquals(1L, service.getMetrics().generation());
            // Confirm exact recipe ID is NOT matched by findRecipes so crafting query hits findRecipeById fallback.
            assertTrue(service.findRecipes(R1.craftRecipeId, true, 8).recipes().isEmpty());
            assertAllQueriesMatch(service, provider, ctx, R1, EvidenceStatus.VERIFIED_CURRENT, "");

            // Pre-dispatch markReloadPending(2): 0 builds started, 0 async submissions, R1 retained as INCOMPLETE.
            service.markReloadPending(2L);
            assertEquals(1, buildsStarted.get(), "markReloadPending must not start any index build");
            assertEquals(0, submissions.get(), "markReloadPending must not submit any executor task");
            assertEquals(2L, service.requestedGeneration());
            assertEquals(1L, service.publishedGeneration());
            assertEquals(1L, service.currentGeneration());
            assertTrue(service.getMetrics().indexReady());
            assertEquals(1L, service.getMetrics().generation());
            assertAllQueriesMatch(
                    service, provider, ctx, R1, EvidenceStatus.INCOMPLETE, "index_rebuilding_pending_gen_2");

            // Blank-query and null-ingredient branches also report INCOMPLETE while pending.
            ModpackKnowledgePort.RecipeQueryResult blankRecipes = service.findRecipes("", true, 4);
            assertEquals(EvidenceStatus.INCOMPLETE, blankRecipes.freshness().status());
            assertEquals("index_rebuilding_pending_gen_2", blankRecipes.freshness().unknownReason());
            ModpackKnowledgePort.IngredientResolutionResult nullIng = service.resolveIngredient(null, 4);
            assertEquals(EvidenceStatus.INCOMPLETE, nullIng.freshness().status());
            assertEquals("index_rebuilding_pending_gen_2", nullIng.freshness().unknownReason());

            // Dispatch async Gen 2 and pause at barrier: still INCOMPLETE with R1 retained.
            CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                    service.updateFromCaptureAsync(R2.toCapture(2L));
            awaitLatch(gen2Started, "gen2Started");
            assertEquals(2, buildsStarted.get());
            assertEquals(1, submissions.get());
            assertEquals(2L, service.requestedGeneration());
            assertEquals(1L, service.publishedGeneration());
            assertEquals(1L, service.currentGeneration());
            assertTrue(service.getMetrics().indexReady());
            assertAllQueriesMatch(
                    service, provider, ctx, R1, EvidenceStatus.INCOMPLETE, "index_rebuilding_pending_gen_2");

            // Release Gen 2: publishes R2 as VERIFIED_CURRENT.
            releaseGen2.countDown();
            ModpackKnowledgePort.KnowledgeMetrics metrics = gen2Future.get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertTrue(metrics.indexReady());
            assertEquals(2L, metrics.generation());
            assertEquals(2L, service.requestedGeneration());
            assertEquals(2L, service.publishedGeneration());
            assertEquals(2L, service.currentGeneration());
            assertEquals(2, buildsStarted.get());
            assertTrue(service.findRecipes(R2.craftRecipeId, true, 8).recipes().isEmpty());
            assertAllQueriesMatch(service, provider, ctx, R2, EvidenceStatus.VERIFIED_CURRENT, "");
        } finally {
            releaseGen2.countDown();
        }
    }

    // 2. No-op controls: 0, -1, Long.MIN_VALUE, stale (1), duplicate (2).
    @Test
    void markReloadPendingIgnoresNonPositiveStaleAndDuplicateGenerations() {
        ExecutorService pool = newSinglePool();
        AtomicInteger submissions = new AtomicInteger(0);
        AtomicInteger buildsStarted = new AtomicInteger(0);
        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                cmd -> {
                    submissions.incrementAndGet();
                    pool.execute(cmd);
                },
                cap -> buildsStarted.incrementAndGet()));

        // Fresh unready state: non-positive values are ignored.
        for (long bad : new long[] {0L, -1L, Long.MIN_VALUE}) {
            service.markReloadPending(bad);
            assertEquals(0L, service.requestedGeneration());
            assertEquals(0L, service.publishedGeneration());
            assertEquals(EvidenceStatus.UNKNOWN, service.findRecipes(R1.outputId, true, 4).freshness().status());
        }

        service.updateFromCapture(R1.toCapture(1L));
        assertEquals(1, buildsStarted.get());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.findRecipes(R1.outputId, true, 4).freshness().status());

        // Steady Gen 1: non-positive and stale/equal (1) are no-ops and preserve VERIFIED_CURRENT.
        for (long ignored : new long[] {0L, -1L, Long.MIN_VALUE, 1L}) {
            service.markReloadPending(ignored);
            assertEquals(1L, service.requestedGeneration());
            assertEquals(1L, service.publishedGeneration());
            assertEquals(
                    EvidenceStatus.VERIFIED_CURRENT,
                    service.findRecipes(R1.outputId, true, 4).freshness().status(),
                    "Expected no-op for markReloadPending(" + ignored + ")");
        }

        // Advance to 2, then verify duplicate (2), stale (1), and non-positive values stay at req=2.
        service.markReloadPending(2L);
        assertEquals(2L, service.requestedGeneration());
        for (long ignored : new long[] {2L, 1L, 0L, -1L, Long.MIN_VALUE}) {
            service.markReloadPending(ignored);
            assertEquals(2L, service.requestedGeneration());
            assertEquals(1L, service.publishedGeneration());
            ModpackKnowledgePort.RecipeQueryResult res = service.findRecipes(R1.outputId, true, 4);
            assertEquals(EvidenceStatus.INCOMPLETE, res.freshness().status());
            assertEquals("index_rebuilding_pending_gen_2", res.freshness().unknownReason());
        }
        assertEquals(1, buildsStarted.get());
        assertEquals(0, submissions.get());

        // Gen 2 still publishes cleanly after duplicate markReloadPending(2).
        service.updateFromCapture(R2.toCapture(2L));
        assertEquals(2L, service.requestedGeneration());
        assertEquals(2L, service.publishedGeneration());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.findRecipes(R2.outputId, true, 4).freshness().status());
    }

    // 3a. Out-of-order / supersession: in-flight successful cap(2) + late sync/async cap(2).
    @Test
    void supersededInFlightSuccessAndLateCap2NeverPublishOrClearPendingGen3() throws Exception {
        ExecutorService pool = newSinglePool();
        AtomicInteger submissions = new AtomicInteger(0);
        AtomicInteger buildsStarted = new AtomicInteger(0);
        CountDownLatch gen2Entered = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                cmd -> {
                    submissions.incrementAndGet();
                    pool.execute(cmd);
                },
                cap -> {
                    buildsStarted.incrementAndGet();
                    if (cap.generation() == 2L) {
                        gen2Entered.countDown();
                        awaitLatch(releaseGen2, "releaseGen2");
                    }
                }));

        try {
            service.updateFromCapture(R1.toCapture(1L));
            CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                    service.updateFromCaptureAsync(R2.toCapture(2L));
            awaitLatch(gen2Entered, "gen2Entered");

            // Must return without blocking while cap(2) is still held at releaseGen2.
            service.markReloadPending(3L);
            assertEquals(1L, releaseGen2.getCount());
            assertEquals(3L, service.requestedGeneration());
            assertEquals(1L, service.publishedGeneration());
            assertFalse(gen2Future.isDone());

            releaseGen2.countDown();
            gen2Future.get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertHealthyR1PendingGen3(service);
            assertTrue(
                    service.findRecipes(R2.outputId, true, 4).recipes().stream()
                            .noneMatch(r -> R2.craftRecipeId.equals(r.recipeId())),
                    "Superseded R2 must not publish");

            // Late sync and async cap(2) dispatches are rejected with 0 builds and 0 submissions.
            int buildsBeforeLate = buildsStarted.get();
            int submissionsBeforeLate = submissions.get();
            service.updateFromCapture(R2.toCapture(2L));
            service.updateFromCaptureAsync(R2.toCapture(2L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertEquals(buildsBeforeLate, buildsStarted.get());
            assertEquals(submissionsBeforeLate, submissions.get());
            assertHealthyR1PendingGen3(service);

            // Gen 3 publishes cleanly as VERIFIED_CURRENT.
            service.updateFromCaptureAsync(R3.toCapture(3L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertEquals(3L, service.requestedGeneration());
            assertEquals(3L, service.publishedGeneration());
            assertEquals(3L, service.currentGeneration());
            ModpackKnowledgePort.RecipeQueryResult r3 = service.findRecipes(R3.outputId, true, 4);
            assertEquals(EvidenceStatus.VERIFIED_CURRENT, r3.freshness().status());
            assertTrue(r3.recipes().stream().anyMatch(r -> R3.craftRecipeId.equals(r.recipeId())));
        } finally {
            releaseGen2.countDown();
        }
    }

    // 3b. Out-of-order / supersession: in-flight empty-failed cap(2).
    @Test
    void supersededInFlightEmptyFailedCap2DoesNotOverwriteHealthyR1() throws Exception {
        ExecutorService pool = newSinglePool();
        AtomicInteger buildsStarted = new AtomicInteger(0);
        CountDownLatch gen2Entered = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                pool,
                cap -> {
                    buildsStarted.incrementAndGet();
                    if (cap.generation() == 2L) {
                        gen2Entered.countDown();
                        awaitLatch(releaseGen2, "releaseGen2");
                    }
                }));

        try {
            service.updateFromCapture(R1.toCapture(1L));
            CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                    service.updateFromCaptureAsync(
                            RuntimeKnowledgeCapture.empty(2L, "runtime_capture_failed:Superseded"));
            awaitLatch(gen2Entered, "gen2Entered");

            service.markReloadPending(3L);
            assertEquals(3L, service.requestedGeneration());

            releaseGen2.countDown();
            gen2Future.get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertHealthyR1PendingGen3(service);

            int buildsBeforeLate = buildsStarted.get();
            service.updateFromCapture(RuntimeKnowledgeCapture.empty(2L, "late_empty"));
            assertEquals(buildsBeforeLate, buildsStarted.get());
            assertHealthyR1PendingGen3(service);

            service.updateFromCaptureAsync(R3.toCapture(3L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertEquals(3L, service.publishedGeneration());
            assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.findRecipes(R3.outputId, true, 4).freshness().status());
        } finally {
            releaseGen2.countDown();
        }
    }

    // 3c. Out-of-order / supersession: in-flight throwing beforeBuildHook on cap(2).
    @Test
    void supersededInFlightThrowingCap2DoesNotOverwriteHealthyR1() throws Exception {
        ExecutorService pool = newSinglePool();
        CountDownLatch gen2Entered = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                pool,
                cap -> {
                    if (cap.generation() == 2L) {
                        gen2Entered.countDown();
                        awaitLatch(releaseGen2, "releaseGen2");
                        throw new IllegalStateException("boom_superseded_gen2");
                    }
                }));

        try {
            service.updateFromCapture(R1.toCapture(1L));
            CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                    service.updateFromCaptureAsync(R2.toCapture(2L));
            awaitLatch(gen2Entered, "gen2Entered");

            service.markReloadPending(3L);
            assertEquals(3L, service.requestedGeneration());

            releaseGen2.countDown();
            gen2Future.get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertHealthyR1PendingGen3(service);

            service.updateFromCaptureAsync(R3.toCapture(3L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertEquals(3L, service.publishedGeneration());
            assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.findRecipes(R3.outputId, true, 4).freshness().status());
        } finally {
            releaseGen2.countDown();
        }
    }

    // 4. Failure & recovery: current empty-failed and throwing builds -> UNKNOWN -> newer gen recovers.
    @Test
    void currentEmptyFailedAndThrowingBuildsBecomeUnknownAndRecoverOnNewerGen() throws Exception {
        ExecutorService pool = newSinglePool();
        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                pool,
                cap -> {
                    if (cap.generation() == 4L) {
                        throw new IllegalStateException("corrupt_gen4");
                    }
                }));
        DefaultTurnEvidenceProvider provider = createProvider(service);
        TurnGameContextCapture ctx = verifiedCarriedContext();

        service.updateFromCapture(R1.toCapture(1L));
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.findRecipes(R1.outputId, true, 4).freshness().status());

        // Empty-failed current cap(2) -> UNKNOWN (never VERIFIED_CURRENT).
        service.markReloadPending(2L);
        assertEquals(EvidenceStatus.INCOMPLETE, service.findRecipes(R1.outputId, true, 4).freshness().status());
        ModpackKnowledgePort.KnowledgeMetrics emptyMetrics = service.updateFromCaptureAsync(
                        RuntimeKnowledgeCapture.empty(2L, "runtime_capture_failed:Simulated"))
                .get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertFalse(emptyMetrics.indexReady());
        assertEquals("runtime_capture_failed:Simulated", emptyMetrics.invalidationReason());
        assertAllQueriesUnknown(service, "runtime_capture_failed:Simulated");
        KnowledgeEvidenceBundle evAfterEmpty =
                provider.resolveEvidence(SESSION, "how do I craft " + R1.outputId + "?", ctx);
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, evAfterEmpty.dataFreshness().status());
        assertEquals(EvidenceStatus.UNKNOWN, evAfterEmpty.dataFreshness().status());

        // Recovery via gen 3: stays UNKNOWN while pending, then VERIFIED_CURRENT once published.
        service.markReloadPending(3L);
        assertAllQueriesUnknown(service, "runtime_capture_failed:Simulated");
        service.updateFromCaptureAsync(R3.toCapture(3L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(3L, service.requestedGeneration());
        assertEquals(3L, service.publishedGeneration());
        assertAllQueriesMatch(service, provider, ctx, R3, EvidenceStatus.VERIFIED_CURRENT, "");

        // Throwing build on current cap(4) -> UNKNOWN.
        service.markReloadPending(4L);
        assertEquals(EvidenceStatus.INCOMPLETE, service.findRecipes(R3.outputId, true, 4).freshness().status());
        ModpackKnowledgePort.KnowledgeMetrics throwMetrics =
                service.updateFromCaptureAsync(R2.toCapture(4L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertFalse(throwMetrics.indexReady());
        assertEquals("index_build_failed:IllegalStateException", throwMetrics.invalidationReason());
        assertAllQueriesUnknown(service, "index_build_failed:IllegalStateException");

        // Recovery via gen 5.
        service.markReloadPending(5L);
        assertAllQueriesUnknown(service, "index_build_failed:IllegalStateException");
        service.updateFromCaptureAsync(R4.toCapture(5L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(5L, service.requestedGeneration());
        assertEquals(5L, service.publishedGeneration());
        assertAllQueriesMatch(service, provider, ctx, R4, EvidenceStatus.VERIFIED_CURRENT, "");
    }

    // 5. Unready/startup & cap(0) & steady same-gen replay after invalidate.
    @Test
    void unreadyStartupStaysUnknownAndSteadyInvalidateAllowsCap0AndSameGenReplay() throws Exception {
        ExecutorService pool = newSinglePool();

        // 5a. Fresh unready -> markReloadPending(1) stays UNKNOWN (not_initialized) -> cap(1) publishes.
        LocalModpackKnowledgeService startupSvc = track(
                LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        startupSvc.markReloadPending(1L);
        assertEquals(1L, startupSvc.requestedGeneration());
        assertEquals(0L, startupSvc.publishedGeneration());
        assertEquals(0L, startupSvc.currentGeneration());
        assertFalse(startupSvc.getMetrics().indexReady());
        assertAllQueriesUnknown(startupSvc, "not_initialized");

        startupSvc.updateFromCaptureAsync(R1.toCapture(1L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(1L, startupSvc.requestedGeneration());
        assertEquals(1L, startupSvc.publishedGeneration());
        assertTrue(startupSvc.getMetrics().indexReady());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                startupSvc.findRecipes(R1.outputId, true, 4).freshness().status());

        // 5b. invalidate when req == pub == 1 preserves same-gen cap(1) replay (both sync and async).
        startupSvc.invalidate("steady_reset_sync");
        assertAllQueriesUnknown(startupSvc, "steady_reset_sync");
        startupSvc.updateFromCapture(R1.toCapture(1L));
        assertTrue(startupSvc.getMetrics().indexReady());
        assertEquals(1L, startupSvc.publishedGeneration());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                startupSvc.findRecipes(R1.outputId, true, 4).freshness().status());

        startupSvc.invalidate("steady_reset_async");
        assertAllQueriesUnknown(startupSvc, "steady_reset_async");
        startupSvc.updateFromCaptureAsync(R1.toCapture(1L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertTrue(startupSvc.getMetrics().indexReady());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                startupSvc.findRecipes(R1.outputId, true, 4).freshness().status());

        // 5c. invalidate when req == pub == 0 still allows cap(0) (invalidatedPendingGeneration starts at -1L).
        LocalModpackKnowledgeService zeroSvc = track(
                LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        assertEquals(0L, zeroSvc.requestedGeneration());
        assertEquals(0L, zeroSvc.publishedGeneration());
        zeroSvc.invalidate("pre_init");
        assertAllQueriesUnknown(zeroSvc, "pre_init");
        zeroSvc.updateFromCapture(R1.toCapture(0L));
        assertTrue(zeroSvc.getMetrics().indexReady());
        assertEquals(0L, zeroSvc.requestedGeneration());
        assertEquals(0L, zeroSvc.publishedGeneration());
        assertEquals(0L, zeroSvc.currentGeneration());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                zeroSvc.findRecipes(R1.outputId, true, 4).freshness().status());
    }

    // 6. invalidate + late pre-stop capture (world switch).
    @Test
    void invalidateRejectsLatePreStopPendingCaptureAndAllowsNextWorld() throws Exception {
        ExecutorService pool = newSinglePool();
        AtomicInteger submissions = new AtomicInteger(0);
        AtomicInteger buildsStarted = new AtomicInteger(0);
        LocalModpackKnowledgeService service = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                cmd -> {
                    submissions.incrementAndGet();
                    pool.execute(cmd);
                },
                cap -> buildsStarted.incrementAndGet()));

        service.updateFromCapture(R1.toCapture(1L));
        service.markReloadPending(2L);
        assertEquals(2L, service.requestedGeneration());
        assertEquals(1L, service.publishedGeneration());
        assertEquals(EvidenceStatus.INCOMPLETE, service.findRecipes(R1.outputId, true, 4).freshness().status());

        service.invalidate("server_stopping");
        assertFalse(service.getMetrics().indexReady());
        assertEquals("server_stopping", service.getMetrics().invalidationReason());
        assertAllQueriesUnknown(service, "server_stopping");

        int buildsBefore = buildsStarted.get();
        int submissionsBefore = submissions.get();

        // All late gen-2 dispatches (sync, async, empty-failed) must be rejected without running a build.
        service.updateFromCapture(R2.toCapture(2L));
        service.updateFromCaptureAsync(R2.toCapture(2L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        service.updateFromCapture(RuntimeKnowledgeCapture.empty(2L, "late"));
        service.updateFromCaptureAsync(RuntimeKnowledgeCapture.empty(2L, "late_async"))
                .get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertEquals(buildsBefore, buildsStarted.get(), "Late invalidated gen 2 must not run any build");
        assertEquals(submissionsBefore, submissions.get(), "Late invalidated gen 2 must not be submitted");
        assertEquals(1L, service.publishedGeneration());
        assertFalse(service.getMetrics().indexReady());
        assertEquals("server_stopping", service.getMetrics().invalidationReason());
        assertAllQueriesUnknown(service, "server_stopping");

        // Next world (gen 4, after stopGen 3): stays UNKNOWN while pending, then publishes VERIFIED_CURRENT.
        service.markReloadPending(4L);
        assertEquals(4L, service.requestedGeneration());
        assertEquals(1L, service.publishedGeneration());
        assertAllQueriesUnknown(service, "server_stopping");

        service.updateFromCaptureAsync(R4.toCapture(4L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(4L, service.requestedGeneration());
        assertEquals(4L, service.publishedGeneration());
        assertEquals(4L, service.currentGeneration());
        assertTrue(service.getMetrics().indexReady());
        ModpackKnowledgePort.RecipeQueryResult r4 = service.findRecipes(R4.outputId, true, 4);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, r4.freshness().status());
        assertTrue(r4.recipes().stream().anyMatch(r -> R4.craftRecipeId.equals(r.recipeId())));
        assertTrue(service.findRecipes(R1.outputId, true, 4).recipes().stream()
                .noneMatch(r -> R1.craftRecipeId.equals(r.recipeId())));
        assertTrue(service.findRecipes(R2.outputId, true, 4).recipes().stream()
                .noneMatch(r -> R2.craftRecipeId.equals(r.recipeId())));
        assertEquals(null, service.findRecipeById(R1.craftRecipeId));
        assertEquals(null, service.findRecipeById(R2.craftRecipeId));
    }

    // 7a. RejectedExecutionException race with concurrent markReloadPending(3) (+ non-raced control).
    @Test
    void rejectedExecutionAfterConcurrentMarkReloadPendingDoesNotPoisonNewerGen() throws Exception {
        ExecutorService pool = newSinglePool();
        AtomicReference<LocalModpackKnowledgeService> svcRef = new AtomicReference<>();
        AtomicBoolean rejectFirstWithPending3 = new AtomicBoolean(true);

        Executor racingExecutor = cmd -> {
            if (rejectFirstWithPending3.compareAndSet(true, false)) {
                svcRef.get().markReloadPending(3L);
                throw new RejectedExecutionException("busy_during_gen2");
            }
            pool.execute(cmd);
        };
        LocalModpackKnowledgeService service = track(
                LocalModpackKnowledgeService.createForLifecycleTesting(racingExecutor, null));
        svcRef.set(service);

        service.updateFromCapture(R1.toCapture(1L));
        service.updateFromCaptureAsync(R2.toCapture(2L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        // R1 must stay INCOMPLETE (pending gen 3), not overwritten with index_executor_rejected.
        assertHealthyR1PendingGen3(service);

        // cap(3) must NOT be blocked by invalidatedPendingGeneration.
        service.updateFromCaptureAsync(R3.toCapture(3L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(3L, service.requestedGeneration());
        assertEquals(3L, service.publishedGeneration());
        assertTrue(service.getMetrics().indexReady());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.findRecipes(R3.outputId, true, 4).freshness().status());

        // Non-raced rejection on current gen still invalidates with index_executor_rejected and recovers on gen 3.
        AtomicBoolean rejectCurrent = new AtomicBoolean(true);
        AtomicInteger builds = new AtomicInteger(0);
        LocalModpackKnowledgeService plainSvc = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                cmd -> {
                    if (rejectCurrent.compareAndSet(true, false)) {
                        throw new RejectedExecutionException("queue_full");
                    }
                    pool.execute(cmd);
                },
                cap -> builds.incrementAndGet()));
        plainSvc.updateFromCapture(R1.toCapture(1L));
        plainSvc.updateFromCaptureAsync(R2.toCapture(2L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertFalse(plainSvc.getMetrics().indexReady());
        assertEquals("index_executor_rejected", plainSvc.getMetrics().invalidationReason());
        assertAllQueriesUnknown(plainSvc, "index_executor_rejected");
        int buildsAfterReject = builds.get();
        plainSvc.updateFromCapture(R2.toCapture(2L));
        assertEquals(buildsAfterReject, builds.get());
        plainSvc.updateFromCaptureAsync(R3.toCapture(3L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, plainSvc.findRecipes(R3.outputId, true, 4).freshness().status());
    }

    // 7b. RejectedExecutionException race with concurrent shutdown().
    @Test
    void rejectedExecutionAfterConcurrentShutdownPreservesServiceShutdownReason() throws Exception {
        AtomicReference<LocalModpackKnowledgeService> svcRef = new AtomicReference<>();
        Executor shutdownRacingExecutor = cmd -> {
            svcRef.get().shutdown();
            throw new RejectedExecutionException("shutting_down");
        };
        LocalModpackKnowledgeService service = track(
                LocalModpackKnowledgeService.createForLifecycleTesting(shutdownRacingExecutor, null));
        svcRef.set(service);

        service.updateFromCapture(R1.toCapture(1L));
        service.updateFromCaptureAsync(R2.toCapture(2L)).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertFalse(service.getMetrics().indexReady());
        assertEquals("service_shutdown", service.getMetrics().invalidationReason());
        assertAllQueriesUnknown(service, "service_shutdown");
    }

    // 8. shutdown() ignores markReloadPending and stays UNKNOWN.
    @Test
    void shutdownIgnoresMarkReloadPendingAndStaysUnknown() {
        ExecutorService pool = newSinglePool();
        LocalModpackKnowledgeService service = track(
                LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        service.updateFromCapture(R1.toCapture(1L));
        service.shutdown();

        service.markReloadPending(2L);
        service.markReloadPending(99L);
        assertEquals(1L, service.requestedGeneration());
        assertEquals(1L, service.publishedGeneration());
        assertFalse(service.getMetrics().indexReady());
        assertEquals("service_shutdown", service.getMetrics().invalidationReason());
        assertAllQueriesUnknown(service, "service_shutdown");

        // Also when a reload was already pending before shutdown.
        LocalModpackKnowledgeService pendingSvc = track(
                LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        pendingSvc.updateFromCapture(R1.toCapture(1L));
        pendingSvc.markReloadPending(2L);
        pendingSvc.shutdown();
        pendingSvc.markReloadPending(3L);
        assertEquals(2L, pendingSvc.requestedGeneration());
        assertEquals(1L, pendingSvc.publishedGeneration());
        assertEquals("service_shutdown", pendingSvc.getMetrics().invalidationReason());
        assertAllQueriesUnknown(pendingSvc, "service_shutdown");
    }

    // =========================================================================
    // Assertion & Fixture Helpers
    // =========================================================================

    private static void assertHealthyR1PendingGen3(LocalModpackKnowledgeService service) {
        assertEquals(3L, service.requestedGeneration());
        assertEquals(1L, service.publishedGeneration());
        assertEquals(1L, service.currentGeneration());
        assertTrue(service.getMetrics().indexReady(), "Healthy R1 must not be overwritten with unready");
        ModpackKnowledgePort.RecipeQueryResult r1 = service.findRecipes(R1.outputId, true, 4);
        assertEquals(EvidenceStatus.INCOMPLETE, r1.freshness().status());
        assertEquals("index_rebuilding_pending_gen_3", r1.freshness().unknownReason());
        assertTrue(r1.recipes().stream().anyMatch(r -> R1.craftRecipeId.equals(r.recipeId())));
    }

    private static void assertAllQueriesMatch(
            LocalModpackKnowledgeService service,
            DefaultTurnEvidenceProvider provider,
            TurnGameContextCapture ctx,
            FixtureSpec spec,
            EvidenceStatus expectedStatus,
            String expectedReason) {
        // 1. findRecipes
        ModpackKnowledgePort.RecipeQueryResult recipes = service.findRecipes(spec.outputId, true, 8);
        assertEquals(expectedStatus, recipes.freshness().status());
        assertEquals(expectedReason, recipes.freshness().unknownReason());
        assertTrue(recipes.recipes().stream().anyMatch(r -> spec.craftRecipeId.equals(r.recipeId())));

        // 2. inspectItem
        ModpackKnowledgePort.ItemLookupResult items = service.inspectItem(spec.plankId, 8);
        assertEquals(expectedStatus, items.freshness().status());
        assertEquals(expectedReason, items.freshness().unknownReason());
        assertTrue(items.items().stream().anyMatch(i -> spec.plankId.equals(i.itemId())));

        // 3. findItemUses
        ModpackKnowledgePort.UsageQueryResult uses = service.findItemUses(spec.plankId, true, 8);
        assertEquals(expectedStatus, uses.freshness().status());
        assertEquals(expectedReason, uses.freshness().unknownReason());
        assertTrue(uses.usages().stream().anyMatch(u -> spec.craftRecipeId.equals(u.recipeId())));

        // 4. findRecipesByMachineOrProcess
        ModpackKnowledgePort.RecipeQueryResult machine =
                service.findRecipesByMachineOrProcess("minecraft:furnace", true, 8);
        assertEquals(expectedStatus, machine.freshness().status());
        assertEquals(expectedReason, machine.freshness().unknownReason());
        assertTrue(machine.recipes().stream().anyMatch(r -> spec.smeltRecipeId.equals(r.recipeId())));

        // 5. resolveIngredient
        RecipeIngredientSpec plankTag = RecipeIngredientSpec.tag(0, "minecraft:planks", List.of(), 1);
        ModpackKnowledgePort.IngredientResolutionResult resolved = service.resolveIngredient(plankTag, 8);
        assertEquals(expectedStatus, resolved.freshness().status());
        assertEquals(expectedReason, resolved.freshness().unknownReason());
        assertTrue(resolved.alternatives().stream().anyMatch(a -> spec.plankId.equals(a.itemId())));

        // 6. resolveCompleteTagMembership
        ModpackKnowledgePort.TagMembershipResolution tag = service.resolveCompleteTagMembership("minecraft:planks");
        assertTrue(tag.resolved());
        assertEquals(Set.of(spec.plankId), tag.memberItemIds());
        if (expectedStatus == EvidenceStatus.VERIFIED_CURRENT) {
            assertTrue(tag.complete());
            assertEquals("", tag.unknownReason());
        } else {
            assertFalse(tag.complete());
            assertEquals(expectedReason, tag.unknownReason());
        }

        // 7. DefaultTurnEvidenceProvider.resolveEvidence: output-item query + exact-ID findRecipeById queries.
        assertNotNull(service.findRecipeById(spec.craftRecipeId));
        assertEvidenceBundle(
                provider.resolveEvidence(SESSION, "how do I craft " + spec.outputId + "?", ctx),
                "CRAFTING_RECIPE",
                spec.craftRecipeId,
                expectedStatus,
                expectedReason);
        assertEvidenceBundle(
                provider.resolveEvidence(SESSION, "how do I craft " + spec.craftRecipeId + "?", ctx),
                "CRAFTING_RECIPE",
                spec.craftRecipeId,
                expectedStatus,
                expectedReason);
        assertEvidenceBundle(
                provider.resolveEvidence(SESSION, "does " + spec.craftRecipeId + " need heat?", ctx),
                "PROCESS_HEATING",
                spec.craftRecipeId,
                expectedStatus,
                expectedReason);
    }

    private static void assertEvidenceBundle(
            KnowledgeEvidenceBundle bundle,
            String expectedKind,
            String expectedRecipeId,
            EvidenceStatus expectedStatus,
            String expectedReason) {
        assertEquals(expectedKind, bundle.queryKind());
        assertEquals(expectedStatus, bundle.dataFreshness().status());
        assertTrue(
                bundle.recipes().stream().anyMatch(r -> expectedRecipeId.equals(r.recipeId())),
                "Expected recipe " + expectedRecipeId + " in bundle: " + bundle.recipes());
        if (expectedReason.isEmpty()) {
            assertTrue(bundle.unknownReasons().stream().noneMatch(r -> r.contains("index_rebuilding")));
        } else {
            assertTrue(
                    bundle.unknownReasons().contains(expectedReason),
                    "Expected " + expectedReason + " in unknownReasons: " + bundle.unknownReasons());
            assertTrue(
                    bundle.dataFreshness().unknownReason().contains(expectedReason),
                    "Expected " + expectedReason + " in freshness reason: " + bundle.dataFreshness().unknownReason());
        }
    }

    private static void assertAllQueriesUnknown(LocalModpackKnowledgeService service, String expectedReason) {
        ModpackKnowledgePort.RecipeQueryResult recipes = service.findRecipes(R1.outputId, true, 4);
        assertEquals(EvidenceStatus.UNKNOWN, recipes.freshness().status());
        assertEquals(expectedReason, recipes.freshness().unknownReason());

        ModpackKnowledgePort.ItemLookupResult items = service.inspectItem(R1.plankId, 4);
        assertEquals(EvidenceStatus.UNKNOWN, items.freshness().status());
        assertEquals(expectedReason, items.freshness().unknownReason());

        ModpackKnowledgePort.UsageQueryResult uses = service.findItemUses(R1.plankId, true, 4);
        assertEquals(EvidenceStatus.UNKNOWN, uses.freshness().status());
        assertEquals(expectedReason, uses.freshness().unknownReason());

        ModpackKnowledgePort.RecipeQueryResult machine =
                service.findRecipesByMachineOrProcess("minecraft:furnace", true, 4);
        assertEquals(EvidenceStatus.UNKNOWN, machine.freshness().status());
        assertEquals(expectedReason, machine.freshness().unknownReason());

        ModpackKnowledgePort.IngredientResolutionResult ing =
                service.resolveIngredient(RecipeIngredientSpec.tag(0, "minecraft:planks", List.of(), 1), 4);
        assertEquals(EvidenceStatus.UNKNOWN, ing.freshness().status());
        assertEquals(expectedReason, ing.freshness().unknownReason());

        ModpackKnowledgePort.TagMembershipResolution tag = service.resolveCompleteTagMembership("minecraft:planks");
        assertFalse(tag.resolved());
        assertFalse(tag.complete());
        assertEquals(expectedReason, tag.unknownReason());
    }

    private static DefaultTurnEvidenceProvider createProvider(LocalModpackKnowledgeService knowledge) {
        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(policy);
        return new DefaultTurnEvidenceProvider(knowledge, inventory, policy);
    }

    private static TurnGameContextCapture verifiedCarriedContext() {
        long now = 1_765_800_000_000L;
        ItemStackData planks = ItemStackData.of("minecraft:oak_planks", "Oak Planks", 4, 0, 0, List.of(), Map.of());
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", now),
                null,
                List.of(),
                List.of(planks),
                EvidenceStatus.VERIFIED_CURRENT,
                "",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                now,
                "minecraft:overworld",
                List.of());
    }

    private static void awaitLatch(CountDownLatch latch, String name) {
        try {
            assertTrue(latch.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS), "Timed out waiting for latch " + name);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("Interrupted waiting for latch " + name);
        }
    }

    private record FixtureSpec(
            String plankId,
            String outputId,
            String craftRecipeId,
            String oreId,
            String ingotId,
            String smeltRecipeId) {

        RuntimeKnowledgeCapture toCapture(long generation) {
            ItemIdentity plank = item(plankId, List.of("minecraft:planks"));
            ItemIdentity output = item(outputId, List.of());
            ItemIdentity ore = item(oreId, List.of());
            ItemIdentity ingot = item(ingotId, List.of());
            RecipeRecord craft = new RecipeRecord(
                    craftRecipeId,
                    "minecraft:crafting_shaped",
                    "minecraft",
                    "crafting",
                    RecipeSupportLevel.SUPPORTED,
                    List.of(RecipeIngredientSpec.item(0, plankId, plankId, 1)),
                    List.of(RecipeOutputSpec.of(outputId, outputId, 1)),
                    false,
                    false,
                    List.of(),
                    "minecraft_recipe_manager");
            RecipeRecord smelt = new RecipeRecord(
                    smeltRecipeId,
                    "minecraft:smelting",
                    "minecraft",
                    "misc",
                    RecipeSupportLevel.SUPPORTED,
                    List.of(RecipeIngredientSpec.item(0, oreId, oreId, 1)),
                    List.of(RecipeOutputSpec.of(ingotId, ingotId, 1)),
                    false,
                    false,
                    List.of(),
                    "minecraft_recipe_manager");
            return new RuntimeKnowledgeCapture(
                    generation,
                    1_765_800_000_000L + generation * 1_000L,
                    List.of(plank, output, ore, ingot),
                    Map.of("minecraft:planks", List.of(plankId)),
                    List.of(craft, smelt),
                    List.of(),
                    true,
                    List.of());
        }

        private static ItemIdentity item(String id, List<String> tags) {
            int colon = id.indexOf(':');
            return new ItemIdentity(id, id.substring(0, colon), id.substring(colon + 1), id, "", tags, true);
        }
    }
}
