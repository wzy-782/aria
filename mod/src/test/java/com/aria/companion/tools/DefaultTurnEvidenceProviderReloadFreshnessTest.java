package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Deterministic barrier-controlled regression tests verifying that exact recipe-ID lookups via
 * {@code LocalModpackKnowledgeService.findRecipeById} inside {@link DefaultTurnEvidenceProvider}
 * never report {@link EvidenceStatus#VERIFIED_CURRENT} while an asynchronous reload rebuild is in
 * flight ({@code requestedGeneration() > publishedGeneration()}).
 */
class DefaultTurnEvidenceProviderReloadFreshnessTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-gap4b", "save-gap4b", "player-gap4b");

    private LocalModpackKnowledgeService knowledgeService;
    private ExecutorService barrierPool;

    @AfterEach
    void tearDown() {
        if (knowledgeService != null) {
            knowledgeService.shutdown();
            knowledgeService = null;
        }
        if (barrierPool != null) {
            barrierPool.shutdownNow();
            barrierPool = null;
        }
    }

    @Test
    void processHeatingExactRecipeIdMarksIncompleteWhileAsyncReloadPendingAndVerifiedOncePublished()
            throws Exception {
        barrierPool = Executors.newSingleThreadExecutor();
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        knowledgeService = new LocalModpackKnowledgeService(barrierPool, capture -> {
            if (capture.generation() == 2L) {
                gen2Started.countDown();
                awaitQuietly(releaseGen2);
            }
        });

        knowledgeService.updateFromCapture(
                capture(1L, "minecraft:oak_planks", "minecraft:oak_button", "minecraft:oak_button_custom_recipe"));

        DefaultTurnEvidenceProvider provider = createProvider(knowledgeService);
        TurnGameContextCapture ctx = verifiedEmptyCarriedContext();

        // Steady Gen 1 (published == requested == 1): exact recipe-ID process heating query is VERIFIED_CURRENT.
        KnowledgeEvidenceBundle steadyGen1 = provider.resolveEvidence(
                SESSION, "does minecraft:oak_button_custom_recipe need heat?", ctx);
        assertEquals("PROCESS_HEATING", steadyGen1.queryKind());
        assertEquals(1, steadyGen1.recipes().size());
        assertEquals("minecraft:oak_button_custom_recipe", steadyGen1.recipes().get(0).recipeId());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, steadyGen1.dataFreshness().status());
        assertTrue(steadyGen1.unknownReasons().isEmpty());

        // Start async Gen 2 and pause mid-build so requestedGeneration (2) > publishedGeneration (1).
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> rebuildFuture =
                knowledgeService.updateFromCaptureAsync(capture(
                        2L,
                        "minecraft:birch_planks",
                        "minecraft:birch_button",
                        "minecraft:birch_button_custom_recipe"));
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS), "Gen 2 build should start asynchronously");
        assertEquals(2L, knowledgeService.requestedGeneration());
        assertEquals(1L, knowledgeService.publishedGeneration());

        // During pending reload: exact recipe-ID lookup MUST be INCOMPLETE with index_rebuilding_pending_gen_2.
        KnowledgeEvidenceBundle duringReload = provider.resolveEvidence(
                SESSION, "does minecraft:oak_button_custom_recipe need heat?", ctx);
        assertEquals("PROCESS_HEATING", duringReload.queryKind());
        assertEquals(1, duringReload.recipes().size());
        assertEquals("minecraft:oak_button_custom_recipe", duringReload.recipes().get(0).recipeId());
        assertEquals(EvidenceStatus.INCOMPLETE, duringReload.dataFreshness().status());
        assertTrue(
                duringReload.unknownReasons().contains("index_rebuilding_pending_gen_2"),
                "Expected index_rebuilding_pending_gen_2 in unknownReasons: " + duringReload.unknownReasons());
        assertTrue(
                duringReload.dataFreshness().unknownReason().contains("index_rebuilding_pending_gen_2"),
                "Expected index_rebuilding_pending_gen_2 in freshness reason: "
                        + duringReload.dataFreshness().unknownReason());

        // Release Gen 2 -> publishedGeneration == requestedGeneration == 2 -> VERIFIED_CURRENT restored.
        releaseGen2.countDown();
        rebuildFuture.get(5, TimeUnit.SECONDS);
        assertEquals(2L, knowledgeService.publishedGeneration());

        KnowledgeEvidenceBundle steadyGen2 = provider.resolveEvidence(
                SESSION, "does minecraft:birch_button_custom_recipe need heat?", ctx);
        assertEquals("PROCESS_HEATING", steadyGen2.queryKind());
        assertEquals(1, steadyGen2.recipes().size());
        assertEquals("minecraft:birch_button_custom_recipe", steadyGen2.recipes().get(0).recipeId());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, steadyGen2.dataFreshness().status());
        assertTrue(steadyGen2.unknownReasons().stream().noneMatch(r -> r.contains("index_rebuilding")));
    }

    @Test
    void outputProbabilityExactRecipeIdMarksIncompleteWhileAsyncReloadPending() throws Exception {
        barrierPool = Executors.newSingleThreadExecutor();
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        knowledgeService = new LocalModpackKnowledgeService(barrierPool, capture -> {
            if (capture.generation() == 2L) {
                gen2Started.countDown();
                awaitQuietly(releaseGen2);
            }
        });

        knowledgeService.updateFromCapture(
                capture(1L, "minecraft:oak_planks", "minecraft:oak_button", "minecraft:oak_button_custom_recipe"));

        DefaultTurnEvidenceProvider provider = createProvider(knowledgeService);
        TurnGameContextCapture ctx = verifiedEmptyCarriedContext();

        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> rebuildFuture =
                knowledgeService.updateFromCaptureAsync(capture(
                        2L,
                        "minecraft:birch_planks",
                        "minecraft:birch_button",
                        "minecraft:birch_button_custom_recipe"));
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS));

        KnowledgeEvidenceBundle duringReload = provider.resolveEvidence(
                SESSION, "is minecraft:oak_button_custom_recipe guaranteed?", ctx);
        assertEquals("OUTPUT_PROBABILITY", duringReload.queryKind());
        assertEquals(1, duringReload.recipes().size());
        assertEquals(EvidenceStatus.INCOMPLETE, duringReload.dataFreshness().status());
        assertTrue(duringReload.unknownReasons().contains("index_rebuilding_pending_gen_2"));

        releaseGen2.countDown();
        rebuildFuture.get(5, TimeUnit.SECONDS);

        KnowledgeEvidenceBundle afterReload = provider.resolveEvidence(
                SESSION, "is minecraft:birch_button_custom_recipe guaranteed?", ctx);
        assertEquals("OUTPUT_PROBABILITY", afterReload.queryKind());
        assertEquals(1, afterReload.recipes().size());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, afterReload.dataFreshness().status());
    }

    @Test
    void craftingRecipeExactRecipeIdMarksIncompleteWhileAsyncReloadPendingAndVerifiedOncePublished()
            throws Exception {
        barrierPool = Executors.newSingleThreadExecutor();
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        knowledgeService = new LocalModpackKnowledgeService(barrierPool, capture -> {
            if (capture.generation() == 2L) {
                gen2Started.countDown();
                awaitQuietly(releaseGen2);
            }
        });

        knowledgeService.updateFromCapture(
                capture(1L, "minecraft:oak_planks", "minecraft:oak_button", "minecraft:oak_button_custom_recipe"));

        DefaultTurnEvidenceProvider provider = createProvider(knowledgeService);
        TurnGameContextCapture ctx = verifiedEmptyCarriedContext();

        // Steady Gen 1: exact recipe-ID crafting query resolves via findRecipeById fallback as VERIFIED_CURRENT.
        KnowledgeEvidenceBundle steadyGen1 = provider.resolveEvidence(
                SESSION, "how do I craft minecraft:oak_button_custom_recipe?", ctx);
        assertEquals("CRAFTING_RECIPE", steadyGen1.queryKind());
        assertEquals(1, steadyGen1.recipes().size());
        assertEquals("minecraft:oak_button_custom_recipe", steadyGen1.recipes().get(0).recipeId());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, steadyGen1.dataFreshness().status());
        assertTrue(steadyGen1.unknownReasons().isEmpty());

        // Start async Gen 2 and pause mid-build.
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> rebuildFuture =
                knowledgeService.updateFromCaptureAsync(capture(
                        2L,
                        "minecraft:birch_planks",
                        "minecraft:birch_button",
                        "minecraft:birch_button_custom_recipe"));
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS));
        assertEquals(2L, knowledgeService.requestedGeneration());
        assertEquals(1L, knowledgeService.publishedGeneration());

        // During pending reload: crafting recipe lookup via findRecipeById MUST report INCOMPLETE.
        KnowledgeEvidenceBundle duringReload = provider.resolveEvidence(
                SESSION, "how do I craft minecraft:oak_button_custom_recipe?", ctx);
        assertEquals("CRAFTING_RECIPE", duringReload.queryKind());
        assertEquals(1, duringReload.recipes().size());
        assertEquals("minecraft:oak_button_custom_recipe", duringReload.recipes().get(0).recipeId());
        assertEquals(EvidenceStatus.INCOMPLETE, duringReload.dataFreshness().status());
        assertTrue(
                duringReload.unknownReasons().contains("index_rebuilding_pending_gen_2"),
                "Expected index_rebuilding_pending_gen_2 in unknownReasons: " + duringReload.unknownReasons());
        assertTrue(
                duringReload.dataFreshness().unknownReason().contains("index_rebuilding_pending_gen_2"),
                "Expected index_rebuilding_pending_gen_2 in freshness reason: "
                        + duringReload.dataFreshness().unknownReason());

        // Release Gen 2 -> VERIFIED_CURRENT once publishedGeneration == requestedGeneration.
        releaseGen2.countDown();
        rebuildFuture.get(5, TimeUnit.SECONDS);
        assertEquals(2L, knowledgeService.publishedGeneration());

        KnowledgeEvidenceBundle steadyGen2 = provider.resolveEvidence(
                SESSION, "how do I craft minecraft:birch_button_custom_recipe?", ctx);
        assertEquals("CRAFTING_RECIPE", steadyGen2.queryKind());
        assertEquals(1, steadyGen2.recipes().size());
        assertEquals("minecraft:birch_button_custom_recipe", steadyGen2.recipes().get(0).recipeId());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, steadyGen2.dataFreshness().status());
        assertTrue(steadyGen2.unknownReasons().stream().noneMatch(r -> r.contains("index_rebuilding")));
    }

    private static DefaultTurnEvidenceProvider createProvider(LocalModpackKnowledgeService knowledge) {
        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(policy);
        return new DefaultTurnEvidenceProvider(knowledge, inventory, policy);
    }

    private static TurnGameContextCapture verifiedEmptyCarriedContext() {
        ItemStackData planks = ItemStackData.of("minecraft:oak_planks", "Oak Planks", 4, 0, 0, List.of(), Map.of());
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1_765_800_000_000L),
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
                1_765_800_000_000L,
                "minecraft:overworld",
                List.of());
    }

    private static RuntimeKnowledgeCapture capture(
            long generation, String inputId, String outputId, String recipeId) {
        ItemIdentity input = new ItemIdentity(
                inputId,
                "minecraft",
                inputId.substring("minecraft:".length()),
                inputId,
                "",
                List.of("minecraft:planks"),
                true);
        ItemIdentity output = new ItemIdentity(
                outputId,
                "minecraft",
                outputId.substring("minecraft:".length()),
                outputId,
                "",
                List.of(),
                true);
        RecipeRecord recipe = new RecipeRecord(
                recipeId,
                "minecraft:crafting_shaped",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, inputId, inputId, 1)),
                List.of(RecipeOutputSpec.of(outputId, outputId, 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");
        return new RuntimeKnowledgeCapture(
                generation,
                1_765_800_000_000L + generation * 1_000L,
                List.of(input, output),
                Map.of("minecraft:planks", List.of(inputId)),
                List.of(recipe),
                List.of(),
                true,
                List.of());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for barrier latch");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("Interrupted while waiting for barrier latch");
        }
    }
}
