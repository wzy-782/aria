package com.aria.companion.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Deterministic work-counting regression tests for Step 2 Fix #6 ({@code P2c}:
 * {@link DefaultTurnEvidenceProvider} redundant second {@code inspectInventoryForItems} call
 * elimination and lazy pool construction).
 *
 * <p>Uses a pure public {@link InventoryAwarenessPort} decorator wrapping a real
 * {@link SaveScopedInventoryService} so the work bound is enforced purely at the public contract
 * boundary (and cross-checked against the P2c counter) with ZERO wall-clock assertions.
 */
class EvidenceProviderWorkCountingRegressionTest {

    private static final long FIXED_NOW_MS = 1_765_800_000_000L;
    private static final SessionContext SESSION =
            new SessionContext("perf-ev-sess", "perf-ev-save", "perf-ev-player");

    private LocalModpackKnowledgeService knowledgeService;

    @AfterEach
    void tearDown() {
        if (knowledgeService != null) {
            knowledgeService.shutdown();
            knowledgeService = null;
        }
    }

    @Test
    void p2cShortfallDiagnosisAndRecipeQueriesInvokeInspectInventoryForItemsAtMostOnce() {
        knowledgeService = new LocalModpackKnowledgeService();
        knowledgeService.updateFromCapture(buildRecipeKnowledgeCapture());

        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService realInventory = new SaveScopedInventoryService(() -> FIXED_NOW_MS, policy);

        // Populate observed chests containing the missing iron_ingot and stick so relevantContainers
        // MUST still be attached on shortfall / diagnosis / recipe queries!
        ContainerIdentity ironChest = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                10, 64, 10, "minecraft:chest", "Iron Chest");
        realInventory.recordContainerObservation(
                SESSION,
                ObservedContainerRecord.historical(
                        ironChest,
                        FIXED_NOW_MS - 1_000L,
                        List.of(plainStack("minecraft:iron_ingot", 2), plainStack("minecraft:cobblestone", 64))));

        ContainerIdentity woodChest = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                14, 64, 10, "minecraft:chest", "Wood Chest");
        realInventory.recordContainerObservation(
                SESSION,
                ObservedContainerRecord.verifiedCurrent(
                        woodChest,
                        FIXED_NOW_MS - 200L,
                        List.of(plainStack("minecraft:stick", 1), plainStack("minecraft:oak_planks", 8))));

        CountingInventoryPort countingPort = new CountingInventoryPort(realInventory);
        DefaultTurnEvidenceProvider provider =
                new DefaultTurnEvidenceProvider(knowledgeService, countingPort, policy);

        // Carried: 1 iron ingot (needs 3 => verified shortfall 2, historical chest has 2),
        //          0 sticks (verified chest has 1, needs 2 => verified shortfall 1).
        TurnGameContextCapture gameContext = verifiedCarriedContext(
                List.of(plainStack("minecraft:iron_ingot", 1)));

        // 1. MATERIAL_SHORTFALL
        countingPort.reset();
        KnowledgeEvidenceBundle shortfall = provider.resolveEvidence(
                SESSION, "我还差什么材料做 minecraft:iron_pickaxe？", gameContext);
        assertEquals("MATERIAL_SHORTFALL", shortfall.queryKind());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, shortfall.dataFreshness().status());
        assertFalse(shortfall.shortfalls().isEmpty());
        assertSinglePassInventoryBudget("MATERIAL_SHORTFALL", countingPort, provider);
        assertPickaxeShortfallAndRelevantContainers(shortfall, ironChest, woodChest, true);

        // 2. RECIPE_DIAGNOSIS
        countingPort.reset();
        KnowledgeEvidenceBundle diagnosis = provider.resolveEvidence(
                SESSION, "为什么做不出来 minecraft:iron_pickaxe？", gameContext);
        assertEquals("RECIPE_DIAGNOSIS", diagnosis.queryKind());
        assertFalse(diagnosis.shortfalls().isEmpty());
        assertSinglePassInventoryBudget("RECIPE_DIAGNOSIS", countingPort, provider);
        assertPickaxeShortfallAndRelevantContainers(diagnosis, ironChest, woodChest, true);

        // 3. CRAFTING_RECIPE (primaryRecipeFocus=true: checks shortfalls in 1 pass without extra container fetch)
        countingPort.reset();
        KnowledgeEvidenceBundle crafting = provider.resolveEvidence(
                SESSION, "怎么做 minecraft:iron_pickaxe？", gameContext);
        assertEquals("CRAFTING_RECIPE", crafting.queryKind());
        assertFalse(crafting.recipes().isEmpty());
        assertSinglePassInventoryBudget("CRAFTING_RECIPE", countingPort, provider);
        assertPickaxeShortfallAndRelevantContainers(crafting, ironChest, woodChest, false);

        // 4. Overlapping-ingredient recipe: 1 minecraft:iron_ingot carried cannot satisfy BOTH
        //    slot 0 (minecraft:iron_ingot x1) and slot 1 (#bench:metal_ingots x1 containing iron_ingot).
        countingPort.reset();
        KnowledgeEvidenceBundle overlap = provider.resolveEvidence(
                SESSION, "我还差什么材料做 bench:overlap_alloy？", gameContext);
        assertEquals("MATERIAL_SHORTFALL", overlap.queryKind());
        assertSinglePassInventoryBudget("OVERLAP_SHORTFALL", countingPort, provider);
        assertFalse(overlap.shortfalls().isEmpty());
        int totalMissingOverlap = overlap.shortfalls().stream()
                .filter(e -> "bench:overlap_alloy_recipe".equals(e.recipeId()))
                .mapToInt(e -> e.missingFromCarried() == null ? 0 : e.missingFromCarried())
                .sum();
        assertEquals(
                1,
                totalMissingOverlap,
                "Overlapping-ingredient allocator must NOT double-count 1 carried iron_ingot across 2 overlapping slots");
        assertTrue(
                overlap.relevantContainers().stream()
                        .anyMatch(c -> c.identity().canonicalKey().equals(ironChest.canonicalKey())),
                "Relevant iron chest must still be attached for overlapping-ingredient shortfall");
    }

    private static void assertSinglePassInventoryBudget(
            String scenario,
            CountingInventoryPort countingPort,
            DefaultTurnEvidenceProvider provider) {
        assertEquals(
                0,
                countingPort.inspectInventoryCalls.get(),
                "P2c regression (" + scenario + "): called full inspectInventory() "
                        + countingPort.inspectInventoryCalls.get() + " times (expected 0)");
        assertEquals(
                1,
                countingPort.inspectInventoryForItemsCalls.get(),
                "P2c regression (" + scenario + "): called inspectInventoryForItems() "
                        + countingPort.inspectInventoryForItemsCalls.get()
                        + " times (expected 1; redundant second lookup for relevantContainers appears reintroduced)");
        int providerCounter = PerfReflectionSupport.invokeInt(
                provider, "lastInspectInventoryForItemsCalls", "P2c");
        assertEquals(
                1,
                providerCounter,
                "P2c regression (" + scenario + "): provider.lastInspectInventoryForItemsCalls()=" + providerCounter);
    }

    private static void assertPickaxeShortfallAndRelevantContainers(
            KnowledgeEvidenceBundle bundle,
            ContainerIdentity ironChest,
            ContainerIdentity woodChest,
            boolean expectContainers) {
        MaterialShortfallEntry ironEntry = bundle.shortfalls().stream()
                .filter(e -> "minecraft:iron_pickaxe_recipe".equals(e.recipeId())
                        && "minecraft:iron_ingot".equals(e.requiredItemOrTag()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing iron_ingot shortfall entry in " + bundle.shortfalls()));
        assertEquals(3, ironEntry.requiredCount());
        assertEquals(1, ironEntry.verifiedCarriedCount());
        assertEquals(2, ironEntry.missingFromCarried());
        assertEquals(2, ironEntry.historicalObservedCount());

        MaterialShortfallEntry stickEntry = bundle.shortfalls().stream()
                .filter(e -> "minecraft:iron_pickaxe_recipe".equals(e.recipeId())
                        && "minecraft:stick".equals(e.requiredItemOrTag()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing stick shortfall entry in " + bundle.shortfalls()));
        assertEquals(2, stickEntry.requiredCount());
        assertEquals(0, stickEntry.verifiedCarriedCount());
        assertEquals(1, stickEntry.verifiedAccessibleCount());
        assertEquals(2, stickEntry.missingFromCarried());

        if (expectContainers) {
            Set<String> containerKeys = bundle.relevantContainers().stream()
                    .map(c -> c.identity().canonicalKey())
                    .collect(java.util.stream.Collectors.toSet());
            assertTrue(
                    containerKeys.contains(ironChest.canonicalKey()),
                    "Expected iron chest in relevantContainers: " + containerKeys);
            assertTrue(
                    containerKeys.contains(woodChest.canonicalKey()),
                    "Expected wood chest in relevantContainers: " + containerKeys);
        }
    }

    private static RuntimeKnowledgeCapture buildRecipeKnowledgeCapture() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity(
                        "minecraft:iron_ingot", "minecraft", "iron_ingot", "Iron Ingot", "",
                        List.of("bench:metal_ingots"), true),
                new ItemIdentity(
                        "minecraft:gold_ingot", "minecraft", "gold_ingot", "Gold Ingot", "",
                        List.of("bench:metal_ingots"), true),
                new ItemIdentity(
                        "minecraft:stick", "minecraft", "stick", "Stick", "", List.of(), true),
                new ItemIdentity(
                        "minecraft:iron_pickaxe", "minecraft", "iron_pickaxe", "Iron Pickaxe", "", List.of(), true),
                new ItemIdentity(
                        "bench:overlap_alloy", "bench", "overlap_alloy", "Overlap Alloy", "", List.of(), true));

        RecipeRecord ironPickaxe = new RecipeRecord(
                "minecraft:iron_pickaxe_recipe",
                "minecraft:crafting_shaped",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "Iron Ingot", 3),
                        RecipeIngredientSpec.item(1, "minecraft:stick", "Stick", 2)),
                List.of(RecipeOutputSpec.of("minecraft:iron_pickaxe", "Iron Pickaxe", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        RecipeRecord overlapAlloy = new RecipeRecord(
                "bench:overlap_alloy_recipe",
                "minecraft:crafting_shapeless",
                "bench",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "Iron Ingot", 1),
                        RecipeIngredientSpec.tag(1, "bench:metal_ingots", List.of(), 1)),
                List.of(RecipeOutputSpec.of("bench:overlap_alloy", "Overlap Alloy", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        return new RuntimeKnowledgeCapture(
                1L,
                FIXED_NOW_MS,
                items,
                Map.of("bench:metal_ingots", List.of("minecraft:iron_ingot", "minecraft:gold_ingot")),
                List.of(ironPickaxe, overlapAlloy),
                List.of(),
                true,
                List.of());
    }

    private static ItemStackData plainStack(String itemId, int count) {
        return ItemStackData.of(itemId, itemId, count, 0, 0, List.of(), Map.of());
    }

    private static TurnGameContextCapture verifiedCarriedContext(List<ItemStackData> carried) {
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", FIXED_NOW_MS),
                null,
                List.of(),
                carried,
                EvidenceStatus.VERIFIED_CURRENT,
                "",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                FIXED_NOW_MS,
                "minecraft:overworld",
                List.of());
    }

    private static final class CountingInventoryPort implements InventoryAwarenessPort {
        private final InventoryAwarenessPort delegate;
        final AtomicInteger inspectInventoryCalls = new AtomicInteger();
        final AtomicInteger inspectInventoryForItemsCalls = new AtomicInteger();
        final AtomicInteger countItemsCalls = new AtomicInteger();

        CountingInventoryPort(InventoryAwarenessPort delegate) {
            this.delegate = delegate;
        }

        void reset() {
            inspectInventoryCalls.set(0);
            inspectInventoryForItemsCalls.set(0);
            countItemsCalls.set(0);
        }

        @Override
        public void recordContainerObservation(SessionContext session, ObservedContainerRecord observation) {
            delegate.recordContainerObservation(session, observation);
        }

        @Override
        public void invalidateContainerAt(
                String saveId, String playerUuid, String dimension, int x, int y, int z, String reason) {
            delegate.invalidateContainerAt(saveId, playerUuid, dimension, x, y, z, reason);
        }

        @Override
        public void markContainerUnloaded(String saveId, String playerUuid, ContainerIdentity identity) {
            delegate.markContainerUnloaded(saveId, playerUuid, identity);
        }

        @Override
        public void recordUnsupportedStorage(
                String saveId, String playerUuid, ContainerIdentity identity, String systemName, String reason) {
            delegate.recordUnsupportedStorage(saveId, playerUuid, identity, systemName, reason);
        }

        @Override
        public void onSessionEnded(SessionContext session) {
            delegate.onSessionEnded(session);
        }

        @Override
        public Optional<ObservedContainerRecord> inspectContainer(
                SessionContext session,
                ContainerIdentity identity,
                ObservedContainerRecord liveOpenContainerOrNull) {
            return delegate.inspectContainer(session, identity, liveOpenContainerOrNull);
        }

        @Override
        public InventoryEvidenceSnapshot inspectInventory(
                SessionContext session,
                TurnGameContextCapture gameContext,
                String itemFilterOrNull,
                ContainerIdentity containerFilterOrNull,
                int maxContainers,
                int maxItems) {
            inspectInventoryCalls.incrementAndGet();
            return delegate.inspectInventory(
                    session, gameContext, itemFilterOrNull, containerFilterOrNull, maxContainers, maxItems);
        }

        @Override
        public InventoryEvidenceSnapshot inspectInventoryForItems(
                SessionContext session,
                TurnGameContextCapture gameContext,
                Collection<String> targetItemIdsOrTags,
                Map<String, Set<String>> tagMembers,
                ContainerIdentity containerFilterOrNull,
                int maxContainers,
                int maxItems) {
            inspectInventoryForItemsCalls.incrementAndGet();
            return delegate.inspectInventoryForItems(
                    session, gameContext, targetItemIdsOrTags, tagMembers, containerFilterOrNull, maxContainers, maxItems);
        }

        @Override
        public List<AggregatedItemCount> countItems(
                SessionContext session,
                TurnGameContextCapture gameContext,
                Collection<String> targetItemIdsOrTags,
                Map<String, Set<String>> tagMembers) {
            countItemsCalls.incrementAndGet();
            return delegate.countItems(session, gameContext, targetItemIdsOrTags, tagMembers);
        }
    }
}
