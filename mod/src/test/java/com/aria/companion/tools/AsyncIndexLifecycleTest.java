package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Deterministic barrier-controlled concurrency and lifecycle regression tests for P2-002.
 */
class AsyncIndexLifecycleTest {
    private LocalModpackKnowledgeService service;
    private ExecutorService barrierPool;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.shutdown();
            service = null;
        }
        if (barrierPool != null) {
            barrierPool.shutdownNow();
            barrierPool = null;
        }
    }

    @Test
    void previousIndexIsNeverMarkedVerifiedCurrentWhileAsyncRebuildIsInFlight() throws Exception {
        barrierPool = Executors.newSingleThreadExecutor();
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        service = new LocalModpackKnowledgeService(barrierPool, capture -> {
            if (capture.generation() == 2L) {
                gen2Started.countDown();
                awaitQuietly(releaseGen2);
            }
        });

        RuntimeKnowledgeCapture gen1 = capture(1L, "minecraft:oak_planks", "minecraft:oak_button");
        RuntimeKnowledgeCapture gen2 = capture(2L, "minecraft:birch_planks", "minecraft:birch_button");

        service.updateFromCapture(gen1);
        assertEquals(1L, service.requestedGeneration());
        assertEquals(1L, service.publishedGeneration());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.inspectItem("minecraft:oak_planks", 4).freshness().status());

        // Trigger async Gen 2 and wait until background worker is blocked mid-build.
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> rebuildFuture = service.updateFromCaptureAsync(gen2);
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS), "Gen 2 build should start asynchronously");

        // While Gen 2 is still rebuilding: requestedGeneration == 2, publishedGeneration == 1.
        // Queries MUST NOT claim VERIFIED_CURRENT for superseded Gen 1!
        assertEquals(2L, service.requestedGeneration());
        assertEquals(1L, service.publishedGeneration());
        ModpackKnowledgePort.ItemLookupResult duringRebuildItem = service.inspectItem("minecraft:oak_planks", 4);
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, duringRebuildItem.freshness().status());
        assertEquals(EvidenceStatus.INCOMPLETE, duringRebuildItem.freshness().status());
        assertTrue(duringRebuildItem.freshness().unknownReason().contains("index_rebuilding"));

        ModpackKnowledgePort.RecipeQueryResult duringRebuildRecipe = service.findRecipes("minecraft:oak_button", true, 4);
        assertEquals(EvidenceStatus.INCOMPLETE, duringRebuildRecipe.freshness().status());

        ModpackKnowledgePort.TagMembershipResolution duringRebuildTag =
                service.resolveCompleteTagMembership("minecraft:planks");
        assertTrue(duringRebuildTag.resolved());
        assertFalse(duringRebuildTag.complete(), "Tag membership must mark incomplete while reload is in flight");

        // Release Gen 2 -> atomic publish swaps cleanly to VERIFIED_CURRENT.
        releaseGen2.countDown();
        ModpackKnowledgePort.KnowledgeMetrics completed = rebuildFuture.get(5, TimeUnit.SECONDS);
        assertTrue(completed.indexReady());
        assertEquals(2L, service.publishedGeneration());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                service.inspectItem("minecraft:birch_planks", 4).freshness().status());
    }

    @Test
    void reloadDuringActiveRebuildPreventsOlderAsyncBuildFromOverwritingNewerGeneration() throws Exception {
        barrierPool = Executors.newFixedThreadPool(2);
        CountDownLatch gen2InBuild = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);
        CountDownLatch releaseGen3 = new CountDownLatch(1);

        service = new LocalModpackKnowledgeService(barrierPool, capture -> {
            if (capture.generation() == 2L) {
                gen2InBuild.countDown();
                awaitQuietly(releaseGen2);
            } else if (capture.generation() == 3L) {
                awaitQuietly(releaseGen3);
            }
        });

        service.updateFromCapture(capture(1L, "minecraft:oak_planks", "minecraft:oak_button"));

        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                service.updateFromCaptureAsync(capture(2L, "minecraft:birch_planks", "minecraft:birch_button"));
        assertTrue(gen2InBuild.await(5, TimeUnit.SECONDS));

        // While Gen 2 is mid-build, a newer reload Gen 3 is requested!
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen3Future =
                service.updateFromCaptureAsync(capture(3L, "minecraft:spruce_planks", "minecraft:spruce_button"));
        assertEquals(3L, service.requestedGeneration());

        // Release Gen 2 FIRST: Gen 2 MUST NOT publish stale birch data over pending Gen 3!
        releaseGen2.countDown();
        gen2Future.get(5, TimeUnit.SECONDS);
        assertEquals(1L, service.publishedGeneration(), "Superseded Gen 2 must never publish once Gen 3 is requested");
        assertTrue(
                service.inspectItem("minecraft:birch_planks", 4).items().stream()
                        .noneMatch(item -> "minecraft:birch_planks".equals(item.itemId())),
                "Gen 2 birch_planks must not be published when Gen 3 is pending");
        assertTrue(
                service.findRecipes("minecraft:birch_button", true, 4).recipes().stream()
                        .noneMatch(recipe -> recipe.outputs().stream()
                                .anyMatch(out -> "minecraft:birch_button".equals(out.itemId()))),
                "Gen 2 recipes must not be published when Gen 3 is pending");
        assertNotEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                service.inspectItem("minecraft:oak_planks", 4).freshness().status());

        // Now release Gen 3 -> publishes cleanly as VERIFIED_CURRENT!
        releaseGen3.countDown();
        ModpackKnowledgePort.KnowledgeMetrics afterGen3 = gen3Future.get(5, TimeUnit.SECONDS);
        assertEquals(3L, afterGen3.generation());
        assertEquals(3L, service.publishedGeneration());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                service.inspectItem("minecraft:spruce_planks", 4).freshness().status());
    }

    @Test
    void worldShutdownInvalidateDoesNotBlockAndPreventsOlderAsyncTaskFromRepublishing() throws Exception {
        barrierPool = Executors.newSingleThreadExecutor();
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        service = new LocalModpackKnowledgeService(barrierPool, capture -> {
            if (capture.generation() == 2L) {
                gen2Started.countDown();
                awaitQuietly(releaseGen2);
            }
        });

        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                service.updateFromCaptureAsync(capture(2L, "minecraft:birch_planks", "minecraft:birch_button"));
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS));

        // Simulate Minecraft ServerStoppingEvent calling invalidate("server_stopping") on server thread
        // WHILE the background worker is mid-build: must complete immediately without blocking!
        long startNs = System.nanoTime();
        service.invalidate("server_stopping");
        long invalidateElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
        assertTrue(invalidateElapsedMs < 200L, "invalidate() must never block server thread waiting for buildSnapshot");
        assertFalse(service.getMetrics().indexReady());

        // Release background worker for Gen 2: it MUST NOT overwrite server_stopping!
        releaseGen2.countDown();
        ModpackKnowledgePort.KnowledgeMetrics afterGen2Finish = gen2Future.get(5, TimeUnit.SECONDS);
        assertFalse(afterGen2Finish.indexReady(), "Pre-shutdown async task must NEVER republish after invalidate");
        assertEquals(
                EvidenceStatus.UNKNOWN,
                service.inspectItem("minecraft:birch_planks", 4).freshness().status());

        // Opening a subsequent world cleanly resets readiness with a fresh epoch & Gen 3.
        service.updateFromCaptureAsync(capture(3L, "minecraft:cherry_planks", "minecraft:cherry_button"))
                .get(5, TimeUnit.SECONDS);
        assertTrue(service.getMetrics().indexReady());
        assertEquals(3L, service.publishedGeneration());
        assertEquals(
                EvidenceStatus.VERIFIED_CURRENT,
                service.inspectItem("minecraft:cherry_planks", 4).freshness().status());
    }

    @Test
    void buildExceptionsAndIncompleteOrFailedCapturesSurfaceExplicitUnknownOrIncompleteEvidence() throws Exception {
        AtomicReference<RuntimeException> failNext = new AtomicReference<>(new IllegalStateException("corrupt_recipe"));
        service = new LocalModpackKnowledgeService(Executors.newSingleThreadExecutor(), capture -> {
            if (capture.generation() == 2L && failNext.get() != null) {
                throw failNext.get();
            }
        });

        service.updateFromCapture(capture(1L, "minecraft:oak_planks", "minecraft:oak_button"));
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, service.inspectItem("minecraft:oak_planks", 4).freshness().status());

        // Exception during async Gen 2 build -> explicit UNKNOWN, stale Gen 1 NOT kept current.
        ModpackKnowledgePort.KnowledgeMetrics failedMetrics =
                service.updateFromCaptureAsync(capture(2L, "minecraft:birch_planks", "minecraft:birch_button"))
                        .get(5, TimeUnit.SECONDS);
        assertFalse(failedMetrics.indexReady());
        assertTrue(failedMetrics.invalidationReason().contains("index_build_failed:IllegalStateException"));
        assertEquals(EvidenceStatus.UNKNOWN, service.inspectItem("minecraft:oak_planks", 4).freshness().status());

        // Failed empty capture -> explicit UNKNOWN, indexReady stays false.
        service.updateFromCapture(RuntimeKnowledgeCapture.empty(3L, "runtime_capture_failed:Simulated"));
        assertFalse(service.getMetrics().indexReady());
        assertEquals(EvidenceStatus.UNKNOWN, service.inspectItem("minecraft:oak_planks", 4).freshness().status());

        // Partial non-empty incomplete capture -> explicit INCOMPLETE, never VERIFIED_CURRENT.
        RuntimeKnowledgeCapture partialCapture = new RuntimeKnowledgeCapture(
                4L,
                4_000L,
                capture(4L, "minecraft:oak_planks", "minecraft:oak_button").registeredItems(),
                Map.of("minecraft:planks", List.of("minecraft:oak_planks")),
                capture(4L, "minecraft:oak_planks", "minecraft:oak_button").loadedRecipes(),
                List.of(),
                false,
                List.of("partial_registry_warning"));
        service.updateFromCapture(partialCapture);
        ModpackKnowledgePort.ItemLookupResult partialRes = service.inspectItem("minecraft:oak_planks", 4);
        assertEquals(EvidenceStatus.INCOMPLETE, partialRes.freshness().status());
        assertTrue(partialRes.freshness().unknownReason().contains("partial_registry_warning"));
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Test barrier latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private static RuntimeKnowledgeCapture capture(long gen, String plankId, String outputId) {
        return new RuntimeKnowledgeCapture(
                gen,
                1_000L * gen,
                List.of(
                        new ItemIdentity(plankId, "minecraft", plankId.replace("minecraft:", ""), plankId, "", List.of("minecraft:planks"), true),
                        new ItemIdentity(outputId, "minecraft", outputId.replace("minecraft:", ""), outputId, "", List.of(), true)),
                Map.of("minecraft:planks", List.of(plankId)),
                List.of(new RecipeRecord(
                        outputId,
                        "minecraft:crafting_shapeless",
                        "minecraft",
                        "redstone",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(RecipeIngredientSpec.item(0, plankId, plankId, 1)),
                        List.of(RecipeOutputSpec.of(outputId, outputId, 1)),
                        false,
                        false,
                        List.of(),
                        "vanilla")),
                List.of(),
                true,
                List.of());
    }
}
