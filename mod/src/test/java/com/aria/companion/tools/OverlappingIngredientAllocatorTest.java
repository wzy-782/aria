package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OverlappingIngredientAllocatorTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-alloc-1", "save-alloc", "player-alloc-1");

    private final List<LocalModpackKnowledgeService> servicesToClose = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (LocalModpackKnowledgeService svc : servicesToClose) {
            svc.shutdown();
        }
        servicesToClose.clear();
    }

    private LocalModpackKnowledgeService register(LocalModpackKnowledgeService svc) {
        servicesToClose.add(svc);
        return svc;
    }

    private static TurnGameContextCapture verifiedCtx(List<ItemStackData> carried) {
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1_765_800_001_000L),
                null,
                List.of(),
                carried,
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null,
                1_765_800_001_000L,
                "minecraft:overworld",
                List.of());
    }

    // Case 1: P1-001 Exact + tag overlap with insufficient items (4 oak_planks for #planks x4 + oak_planks x4)
    @Test
    void p1001_overlappingTagAndExactIngredientDoesNotDoubleCountFourOakPlanks() {
        LocalModpackKnowledgeService knowledge = register(planksKnowledge(List.of(
                overlappingPlanksRecipe("mod:oak_joinery_bench", "橡木细木工台", true))));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);

        KnowledgeEvidenceBundle bundle = provider.resolveEvidence(
                SESSION,
                "How do I craft mod:oak_joinery_bench?",
                verifiedCtx(List.of(ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()))));

        assertEquals(2, bundle.shortfalls().size());
        int totalRequired = bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::requiredCount).sum();
        int totalCarried = bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum();
        int totalMissing = bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum();
        assertEquals(8, totalRequired);
        assertAll(
                () -> assertEquals(4, totalCarried),
                () -> assertEquals(4, totalMissing));

        MaterialShortfallEntry oakEntry = bundle.shortfalls().stream()
                .filter(s -> "minecraft:oak_planks".equals(s.requiredItemOrTag()))
                .findFirst().orElseThrow();
        MaterialShortfallEntry tagEntry = bundle.shortfalls().stream()
                .filter(s -> "#minecraft:planks".equals(s.requiredItemOrTag()))
                .findFirst().orElseThrow();
        assertEquals(4, oakEntry.verifiedCarriedCount());
        assertEquals(0, oakEntry.missingFromCarried());
        assertEquals(0, tagEntry.verifiedCarriedCount());
        assertEquals(4, tagEntry.missingFromCarried());
    }

    // Case 2: 4 oak + 4 birch satisfies #minecraft:planks x4 + minecraft:oak_planks x4 completely
    @Test
    void case2_fourOakPlusFourBirchSatisfiesOverlappingTagAndOakRecipe() {
        LocalModpackKnowledgeService knowledge = register(planksKnowledge(List.of(
                overlappingPlanksRecipe("mod:oak_joinery_bench", "橡木细木工台", true))));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(visibility), visibility);

        KnowledgeEvidenceBundle bundle = provider.resolveEvidence(
                SESSION,
                "How do I craft mod:oak_joinery_bench?",
                verifiedCtx(List.of(
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:birch_planks", "白桦木板", 4, 0, 0, List.of(), Map.of()))));

        assertEquals(2, bundle.shortfalls().size());
        assertEquals(8, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(0, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
    }

    // Case 3: Naive greedy fail case across both slot orderings & 3-hop chain (#ab + #bc + c)
    @Test
    void case3_naiveGreedyFailCasesSolveOptimallyRegardlessOfSlotOrder() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("mod:a", "mod", "a", "Item A", "", List.of("mod:ab"), true),
                new ItemIdentity("mod:b", "mod", "b", "Item B", "", List.of("mod:ab", "mod:bc"), true),
                new ItemIdentity("mod:c", "mod", "c", "Item C", "", List.of("mod:bc"), true),
                new ItemIdentity("mod:chain_craft", "mod", "chain_craft", "Chain Craft", "", List.of(), true),
                new ItemIdentity("mod:pair_widget", "mod", "pair_widget", "Pair Widget", "", List.of(), true));

        RecipeRecord chainRecipe = new RecipeRecord(
                "mod:chain_craft",
                "minecraft:crafting_shapeless",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "mod:ab", List.of(), 2),
                        RecipeIngredientSpec.tag(1, "mod:bc", List.of(), 2),
                        RecipeIngredientSpec.item(2, "mod:c", "Item C", 2)),
                List.of(RecipeOutputSpec.of("mod:chain_craft", "Chain Craft", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        RecipeRecord pairTagFirst = new RecipeRecord(
                "mod:pair_widget",
                "minecraft:crafting_shapeless",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "mod:ab", List.of(), 2),
                        RecipeIngredientSpec.item(1, "mod:a", "Item A", 2)),
                List.of(RecipeOutputSpec.of("mod:pair_widget", "Pair Widget", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        LocalModpackKnowledgeService knowledge = register(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_765_800_000_000L, items,
                Map.of(
                        "mod:ab", List.of("mod:a", "mod:b"),
                        "mod:bc", List.of("mod:b", "mod:c")),
                List.of(chainRecipe, pairTagFirst),
                List.of(), true, List.of())));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(visibility), visibility);

        // Even with inventory ordered [b x2, c x2, a x2], max-flow assigns a->#ab, b->#bc, c->c (0 missing!)
        TurnGameContextCapture chainCtx = verifiedCtx(List.of(
                ItemStackData.of("mod:b", "Item B", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("mod:c", "Item C", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("mod:a", "Item A", 2, 0, 0, List.of(), Map.of())));
        KnowledgeEvidenceBundle chainBundle = provider.resolveEvidence(SESSION, "How do I craft mod:chain_craft?", chainCtx);
        assertEquals(3, chainBundle.shortfalls().size());
        assertEquals(6, chainBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(0, chainBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());

        TurnGameContextCapture pairCtx = verifiedCtx(List.of(
                ItemStackData.of("mod:a", "Item A", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("mod:b", "Item B", 2, 0, 0, List.of(), Map.of())));
        KnowledgeEvidenceBundle pairBundle = provider.resolveEvidence(SESSION, "How do I craft mod:pair_widget?", pairCtx);
        assertEquals(4, pairBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(0, pairBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
    }

    // Case 4: Partial tag overlap (#left={left, shared} x3 + #right={shared, right} x3)
    @Test
    void case4_partialTagOverlapAllocatesSharedSupplyWithoutDoubleCounting() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("mod:left", "mod", "left", "Left", "", List.of("mod:left_tag"), true),
                new ItemIdentity("mod:shared", "mod", "shared", "Shared", "", List.of("mod:left_tag", "mod:right_tag"), true),
                new ItemIdentity("mod:right", "mod", "right", "Right", "", List.of("mod:right_tag"), true),
                new ItemIdentity("mod:blend", "mod", "blend", "Blend", "", List.of(), true));

        RecipeRecord blend = new RecipeRecord(
                "mod:blend",
                "minecraft:crafting_shapeless",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "mod:left_tag", List.of(), 3),
                        RecipeIngredientSpec.tag(1, "mod:right_tag", List.of(), 3)),
                List.of(RecipeOutputSpec.of("mod:blend", "Blend", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        LocalModpackKnowledgeService knowledge = register(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_765_800_000_000L, items,
                Map.of(
                        "mod:left_tag", List.of("mod:left", "mod:shared"),
                        "mod:right_tag", List.of("mod:shared", "mod:right")),
                List.of(blend),
                List.of(), true, List.of())));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(visibility), visibility);

        // 2 left + 2 shared + 1 right = 5 total physical items -> 5 allocated, 1 missing
        KnowledgeEvidenceBundle bundle = provider.resolveEvidence(
                SESSION,
                "How do I craft mod:blend?",
                verifiedCtx(List.of(
                        ItemStackData.of("mod:left", "Left", 2, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("mod:shared", "Shared", 2, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("mod:right", "Right", 1, 0, 0, List.of(), Map.of()))));

        assertEquals(2, bundle.shortfalls().size());
        assertEquals(5, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(1, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
    }

    // Case 5: Component-sensitive overlap (#vessels + potion[strong_healing])
    @Test
    void case5_componentVariantOverlapRespectsRequiredComponentsAndNeverDoubleCounts() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:potion", "minecraft", "potion", "药水", "", List.of("mod:vessels"), true),
                new ItemIdentity("minecraft:glass_bottle", "minecraft", "glass_bottle", "玻璃瓶", "", List.of("mod:vessels"), true),
                new ItemIdentity("mod:super_elixir", "mod", "super_elixir", "超级灵药", "", List.of(), true));

        RecipeRecord recipe = new RecipeRecord(
                "mod:super_elixir",
                "minecraft:crafting_shapeless",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "mod:vessels", List.of(), 1),
                        new RecipeIngredientSpec(
                                1, RecipeIngredientSpec.KIND_ITEM, null,
                                List.of(new IngredientAlternative(
                                        "minecraft:potion",
                                        "治疗药水",
                                        Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")))),
                                1, false, "", "strong_healing")),
                List.of(RecipeOutputSpec.of("mod:super_elixir", "超级灵药", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        LocalModpackKnowledgeService knowledge = register(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_765_800_000_000L, items,
                Map.of("mod:vessels", List.of("minecraft:potion", "minecraft:glass_bottle")),
                List.of(recipe),
                List.of(), true, List.of())));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(visibility), visibility);

        ItemStackData strongHealing = ItemStackData.of(
                "minecraft:potion", "治疗药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        ItemStackData poison = ItemStackData.of(
                "minecraft:potion", "剧毒药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));

        // 5a: Only 1 strong_healing -> 1 carried allocated, 1 missing
        KnowledgeEvidenceBundle singleBundle = provider.resolveEvidence(
                SESSION, "How do I craft mod:super_elixir?", verifiedCtx(List.of(strongHealing)));
        assertEquals(1, singleBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(1, singleBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());

        // 5b: 1 strong_healing + 1 poison -> strong_healing goes to required slot, poison goes to #vessels -> 0 missing
        KnowledgeEvidenceBundle bothBundle = provider.resolveEvidence(
                SESSION, "How do I craft mod:super_elixir?", verifiedCtx(List.of(strongHealing, poison)));
        assertEquals(2, bothBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(0, bothBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());

        // 5c: 2 poison -> poison satisfies #vessels (1), strong_healing still missing (1)!
        KnowledgeEvidenceBundle poisonOnlyBundle = provider.resolveEvidence(
                SESSION, "How do I craft mod:super_elixir?", verifiedCtx(List.of(poison.withCount(2))));
        assertEquals(1, poisonOnlyBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(1, poisonOnlyBundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
    }

    // Case 6: Alternative recipes stay independent (recipes never consume from each other)
    @Test
    void case6_alternativeRecipesAllocateFullPhysicalPoolIndependently() {
        RecipeRecord altOverlapping = overlappingPlanksRecipe("mod:bench_alt1", "工作台", true);
        RecipeRecord altDisjoint = new RecipeRecord(
                "mod:bench_alt2",
                "minecraft:crafting_shaped",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:oak_planks", "橡木木板", 4),
                        RecipeIngredientSpec.item(1, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("mod:oak_joinery_bench", "橡木细木工台", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        LocalModpackKnowledgeService knowledge = register(planksKnowledge(List.of(altOverlapping, altDisjoint)));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(visibility), visibility);

        KnowledgeEvidenceBundle bundle = provider.resolveEvidence(
                SESSION,
                "How do I craft mod:oak_joinery_bench?",
                verifiedCtx(List.of(
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of()))));

        List<MaterialShortfallEntry> alt1 = bundle.shortfalls().stream()
                .filter(s -> "mod:bench_alt1".equals(s.recipeId()))
                .toList();
        List<MaterialShortfallEntry> alt2 = bundle.shortfalls().stream()
                .filter(s -> "mod:bench_alt2".equals(s.recipeId()))
                .toList();
        assertEquals(2, alt1.size());
        assertEquals(2, alt2.size());

        assertEquals(4, alt1.stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(4, alt1.stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());

        // Alt2 MUST still see all 4 oak_planks + 1 iron_ingot independently!
        assertEquals(5, alt2.stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(0, alt2.stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
    }

    // Case 7: Unknown inventory & unresolved / incomplete / empty tag propagation
    @Test
    void case7_unknownInventoryAndUnresolvedIncompleteEmptyTagsPropagateHonestly() throws Exception {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:birch_planks", "minecraft", "birch_planks", "白桦木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("mod:oak_joinery_bench", "mod", "oak_joinery_bench", "橡木细木工台", "", List.of(), true),
                new ItemIdentity("alpha:mystery_widget", "alpha", "mystery_widget", "Mystery Widget", "", List.of(), true),
                new ItemIdentity("beta:void_gadget", "beta", "void_gadget", "Void Gadget", "", List.of(), true));

        RecipeRecord unresolvedRecipe = new RecipeRecord(
                "alpha:mystery_recipe", "minecraft:crafting_shapeless", "alpha", "crafting", RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.tag(0, "alpha:unresolved_tag", List.of(), 2)),
                List.of(RecipeOutputSpec.of("alpha:mystery_widget", "Mystery Widget", 1)),
                false, false, List.of(), "minecraft_recipe_manager");
        RecipeRecord emptyTagRecipe = new RecipeRecord(
                "beta:void_recipe", "minecraft:crafting_shapeless", "beta", "crafting", RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.tag(0, "beta:empty_tag", List.of(), 2)),
                List.of(RecipeOutputSpec.of("beta:void_gadget", "Void Gadget", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        RuntimeKnowledgeCapture cap = new RuntimeKnowledgeCapture(
                1L, 1_765_800_000_000L, items,
                Map.of(
                        "minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks"),
                        "beta:empty_tag", List.of()),
                List.of(overlappingPlanksRecipe("mod:oak_joinery_bench", "橡木细木工台", true), unresolvedRecipe, emptyTagRecipe),
                List.of(), true, List.of());
        LocalModpackKnowledgeService knowledge = register(new LocalModpackKnowledgeService(cap));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);

        // 7a: Unknown carried inventory -> null counts + hasUnknownStorage
        TurnGameContextCapture unknownInvCtx = new TurnGameContextCapture(
                MainHandCaptureResult.unavailable("server_unavailable"),
                null, List.of(), List.of(), EvidenceStatus.UNKNOWN,
                "none", "", "", null, null, null, null, null,
                1_765_800_002_000L, "minecraft:overworld", List.of("carried_inventory_unavailable"));
        KnowledgeEvidenceBundle unknownBundle = provider.resolveEvidence(
                SESSION, "How do I craft mod:oak_joinery_bench?", unknownInvCtx);
        assertEquals(2, unknownBundle.shortfalls().size());
        for (MaterialShortfallEntry e : unknownBundle.shortfalls()) {
            assertNull(e.verifiedCarriedCount());
            assertNull(e.missingFromCarried());
            assertTrue(e.hasUnknownStorage());
        }

        // 7b: Unresolved tag in count & recipe -> null + UNKNOWN + unresolved_tag
        TurnGameContextCapture verifiedEmpty = verifiedCtx(List.of());
        KnowledgeEvidenceBundle unresolvedCount = provider.resolveEvidence(
                SESSION, "How many #alpha:unresolved_tag do I have?", verifiedEmpty);
        assertEquals(EvidenceStatus.UNKNOWN, unresolvedCount.dataFreshness().status());
        assertEquals(1, unresolvedCount.relevantItemCounts().size());
        assertNull(unresolvedCount.relevantItemCounts().get(0).verifiedCarriedCount());
        assertTrue(unresolvedCount.relevantItemCounts().get(0).hasUnknownSources());

        KnowledgeEvidenceBundle unresolvedCraft = provider.resolveEvidence(
                SESSION, "How do I craft alpha:mystery_widget?", verifiedEmpty);
        assertEquals(1, unresolvedCraft.shortfalls().size());
        assertNull(unresolvedCraft.shortfalls().get(0).verifiedCarriedCount());
        assertNull(unresolvedCraft.shortfalls().get(0).missingFromCarried());
        assertTrue(unresolvedCraft.shortfalls().get(0).hasUnknownStorage());

        // 7c: Verified empty tag -> 0 (not null!), hasUnknownSources=false, VERIFIED_CURRENT
        KnowledgeEvidenceBundle emptyTagCount = provider.resolveEvidence(
                SESSION, "How many #beta:empty_tag do I have?", verifiedEmpty);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, emptyTagCount.dataFreshness().status());
        assertEquals(1, emptyTagCount.relevantItemCounts().size());
        assertEquals(0, emptyTagCount.relevantItemCounts().get(0).verifiedCarriedCount());
        assertFalse(emptyTagCount.relevantItemCounts().get(0).hasUnknownSources());

        KnowledgeEvidenceBundle emptyTagCraft = provider.resolveEvidence(
                SESSION, "How do I craft beta:void_gadget?", verifiedEmpty);
        assertEquals(1, emptyTagCraft.shortfalls().size());
        assertEquals(0, emptyTagCraft.shortfalls().get(0).verifiedCarriedCount());
        assertEquals(2, emptyTagCraft.shortfalls().get(0).missingFromCarried());
        assertFalse(emptyTagCraft.shortfalls().get(0).hasUnknownStorage());

        // 7d: Incomplete tag while async gen 2 rebuild is pending -> INCOMPLETE freshness + hasUnknown
        CountDownLatch barrier = new CountDownLatch(1);
        ExecutorService single = Executors.newSingleThreadExecutor();
        LocalModpackKnowledgeService rebuildingSvc = register(
                LocalModpackKnowledgeService.createForLifecycleTesting(single, c -> {
                    if (c.generation() >= 2L) {
                        try {
                            barrier.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                        }
                    }
                }));
        try {
            rebuildingSvc.updateFromCapture(cap);
            rebuildingSvc.updateFromCaptureAsync(new RuntimeKnowledgeCapture(
                    2L, 1_765_800_005_000L, cap.registeredItems(), cap.tagToItemIds(),
                    cap.loadedRecipes(), cap.unsupportedCategories(), true, List.of()));
            DefaultTurnEvidenceProvider rebuildingProvider =
                    new DefaultTurnEvidenceProvider(rebuildingSvc, inventory, visibility);
            TurnGameContextCapture twoOakCtx = verifiedCtx(
                    List.of(ItemStackData.of("minecraft:oak_planks", "橡木木板", 2, 0, 0, List.of(), Map.of())));
            KnowledgeEvidenceBundle rebuildingCount = rebuildingProvider.resolveEvidence(
                    SESSION, "How many #minecraft:planks do I have?", twoOakCtx);
            assertEquals(EvidenceStatus.INCOMPLETE, rebuildingCount.dataFreshness().status());
            assertTrue(rebuildingCount.relevantItemCounts().get(0).hasUnknownSources());
            assertTrue(rebuildingCount.unknownReasons().stream().anyMatch(r -> r.contains("index_rebuilding_pending")));

            KnowledgeEvidenceBundle rebuildingCraft = rebuildingProvider.resolveEvidence(
                    SESSION, "How do I craft mod:oak_joinery_bench?", twoOakCtx);
            assertEquals(EvidenceStatus.INCOMPLETE, rebuildingCraft.dataFreshness().status());
            assertTrue(rebuildingCraft.shortfalls().stream().anyMatch(MaterialShortfallEntry::hasUnknownStorage));
            assertTrue(rebuildingCraft.unknownReasons().stream().anyMatch(r -> r.contains("index_rebuilding_pending")));
        } finally {
            barrier.countDown();
            single.shutdownNow();
        }
    }

    // Case 8: 36+ stack large inventory (no mainHand double-count on top of 36-slot carriedInventory)
    @Test
    void case8_thirtySixPlusStacksNeverDoubleCountMainHandOrOverCountSharedPlanks() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:birch_planks", "minecraft", "birch_planks", "白桦木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("mod:big_hall", "mod", "big_hall", "Big Hall", "", List.of(), true));

        RecipeRecord bigHall = new RecipeRecord(
                "mod:big_hall",
                "minecraft:crafting_shaped",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks", List.of(), 20),
                        RecipeIngredientSpec.item(1, "minecraft:oak_planks", "橡木木板", 20)),
                List.of(RecipeOutputSpec.of("mod:big_hall", "Big Hall", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        LocalModpackKnowledgeService knowledge = register(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_765_800_000_000L, items,
                Map.of("minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks")),
                List.of(bigHall), List.of(), true, List.of())));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(visibility), visibility);

        List<ItemStackData> thirtySixStacks = new ArrayList<>(36);
        for (int slot = 0; slot < 36; slot++) {
            thirtySixStacks.add(ItemStackData.of("minecraft:oak_planks", "橡木木板", 1, 0, 0, List.of(), Map.of()));
        }
        ItemStackData mainHandSlot0 = thirtySixStacks.get(0);
        ItemStackData offHandOne = ItemStackData.of("minecraft:oak_planks", "橡木木板", 1, 0, 0, List.of(), Map.of());

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(mainHandSlot0.toHeldItemSnapshot(), "minecraft:overworld", 2_000_000L),
                offHandOne,
                List.of(),
                thirtySixStacks,
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null,
                2_000_000L,
                "minecraft:overworld",
                List.of());

        KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, "How do I craft mod:big_hall?", ctx);
        assertEquals(2, bundle.shortfalls().size());
        // 36 slots (incl. mainHand slot 0) + 1 offHand = 37 physical oak_planks (NOT 38, NOT 74!), missing = 3!
        assertEquals(37, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(3, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
    }

    // Case 9: Disjoint fast path + verified accessible + historical pool separation + P2-001 stack projection
    @Test
    void case9_separatesCarriedAccessibleHistoricalPoolsAndProjectsShortfallContainersWithoutLeaks() {
        LocalModpackKnowledgeService knowledge = register(planksKnowledge(List.of(
                overlappingPlanksRecipe("mod:oak_joinery_bench", "橡木细木工台", true))));
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);

        ContainerIdentity openId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Workshop");
        ObservedContainerRecord openChest = ObservedContainerRecord.verifiedCurrent(
                openId, 2_000_000L,
                List.of(
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:diamond", "钻石", 12, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(),
                                Map.of("has_custom_name", true))));

        ContainerIdentity histId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 20, 64, 20, "minecraft:chest", "Lumber");
        inventory.recordContainerObservation(SESSION, ObservedContainerRecord.historical(
                histId, 1_500_000L,
                List.of(
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:emerald", "绿宝石", 9, 0, 0, List.of(), Map.of()))));

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                null,
                List.of(),
                List.of(ItemStackData.of("minecraft:oak_planks", "橡木木板", 2, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "block", "minecraft:chest", "Workshop", 10, 64, 10,
                openId, openChest, 2_000_000L, "minecraft:overworld", List.of());

        KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, "做mod:oak_joinery_bench还差什么材料？", ctx);
        assertEquals("MATERIAL_SHORTFALL", bundle.queryKind());
        assertEquals(2, bundle.shortfalls().size());

        // Each pool independently allocates its 4 oak_planks without double-counting!
        assertEquals(2, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedCarriedCount).sum());
        assertEquals(6, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::missingFromCarried).sum());
        assertEquals(4, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::verifiedAccessibleCount).sum());
        assertEquals(4, bundle.shortfalls().stream().mapToInt(MaterialShortfallEntry::historicalObservedCount).sum());

        // P2-001: relevantContainers attached for missing planks MUST NOT expose diamond, Secret Diary, or emerald!
        assertFalse(bundle.relevantContainers().isEmpty());
        for (ObservedContainerRecord container : bundle.relevantContainers()) {
            assertFalse(container.stacks().isEmpty());
            for (ItemStackData stack : container.stacks()) {
                assertTrue(
                        "minecraft:oak_planks".equals(stack.itemId()) || "minecraft:birch_planks".equals(stack.itemId()),
                        "Unexpected unrelated stack exposed in shortfall container: " + stack);
            }
        }
    }

    private static LocalModpackKnowledgeService planksKnowledge(List<RecipeRecord> recipes) {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:birch_planks", "minecraft", "birch_planks", "白桦木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true),
                new ItemIdentity("mod:oak_joinery_bench", "mod", "oak_joinery_bench", "橡木细木工台", "", List.of(), true));
        return new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_765_800_000_000L, items,
                Map.of("minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks")),
                recipes, List.of(), true, List.of()));
    }

    private static RecipeRecord overlappingPlanksRecipe(String recipeId, String displayName, boolean tagFirst) {
        RecipeIngredientSpec tagSpec = RecipeIngredientSpec.tag(
                tagFirst ? 0 : 1,
                "minecraft:planks",
                List.of(
                        IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                        IngredientAlternative.of("minecraft:birch_planks", "白桦木板")),
                4);
        RecipeIngredientSpec oakSpec = RecipeIngredientSpec.item(
                tagFirst ? 1 : 0, "minecraft:oak_planks", "橡木木板", 4);
        List<RecipeIngredientSpec> inputs = tagFirst ? List.of(tagSpec, oakSpec) : List.of(oakSpec, tagSpec);
        return new RecipeRecord(
                recipeId, "minecraft:crafting_shaped", "mod", "crafting", RecipeSupportLevel.SUPPORTED,
                inputs, List.of(RecipeOutputSpec.of("mod:oak_joinery_bench", displayName, 1)),
                false, false, List.of(), "minecraft_recipe_manager");
    }
}
