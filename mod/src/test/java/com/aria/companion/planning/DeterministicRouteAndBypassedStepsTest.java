package com.aria.companion.planning;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Targeted tests for Wave 2 Phase 2.2:
 * <ul>
 *   <li>Deterministic ordering of {@link PlanningEvidenceAnalyzer} and {@link RouteCandidateEngine}
 *       collections and route candidate seeds across input permutations and JVM launches.</li>
 *   <li>Accurate {@code bypassedSteps} reporting when crafting routes have a partial shortfall
 *       while never counting unopened historical containers as confirmed available stock.</li>
 * </ul>
 */
class DeterministicRouteAndBypassedStepsTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-det-1", "save-det-1", "11111111-2222-3333-4444-555555555555");

    @Test
    void singleSlotCraftingShortfallWithVerifiedCarriedStockRecordsBypassedStepsWithoutDoubleCounting() {
        PlanningEvidenceItem carriedEv = new PlanningEvidenceItem(
                "ev-carried-iron5",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "背包现有铁锭 x5（从营地箱子取出但未重开箱子）",
                false,
                "",
                Map.of(
                        "camp_chest_reopened", false,
                        "moved_to_carried", List.of(Map.of("item_id", "minecraft:iron_ingot", "count", 5)),
                        "current_carried_items", List.of(
                                Map.of("item_id", "minecraft:iron_ingot", "display_name", "铁锭", "count", 5))));
        PlanningEvidenceItem chestEv = new PlanningEvidenceItem(
                "ev-hist-chest",
                "container_snapshot",
                EvidenceStatus.HISTORICAL_OBSERVATION,
                8_000L,
                2_000L,
                "camp_chest",
                "2 分钟前关闭的营地储物箱：铁锭 x5",
                false,
                "",
                Map.of(
                        "container_key", "minecraft:overworld:10,64,10",
                        "items", List.of(Map.of("item_id", "minecraft:iron_ingot", "display_name", "铁锭", "count", 5))));
        PlanningEvidenceItem recipeEv = new PlanningEvidenceItem(
                "ev-recipe-chestplate",
                "recipe_record",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "recipes",
                "铁胸甲配方需要铁锭 x8",
                false,
                "",
                Map.of(
                        "recipes", List.of(Map.of(
                                "recipe_id", "minecraft:iron_chestplate",
                                "output_item_id", "minecraft:iron_chestplate",
                                "ingredients", List.of(Map.of("item_id", "minecraft:iron_ingot", "count", 8))))));

        PlanningSnapshotInput input = new PlanningSnapshotInput(
                "req-det-iron",
                SESSION,
                "包里的 5 块铁锭加箱子记录的 5 块够合铁胸甲吗？",
                "ember",
                PlayerPreferenceProfile.empty("ember"),
                "",
                List.of(carriedEv, chestEv, recipeEv),
                List.of(new InventoryAccountingRow("minecraft:iron_ingot", "plain", 5, null, 5, false, List.of())),
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                10_000L,
                PlanningQueryBudget.empty());

        AdventurePlanningService service = new AdventurePlanningService(
                null, null, new DefaultInformationVisibilityPolicy(), null);
        PlanningTurnBundle bundle = service.planFromSnapshot(input);

        PlannedRouteCandidate chestplate = bundle.proposedRoutes().stream()
                .filter(r -> "craft-iron-chestplate".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected craft-iron-chestplate route"));

        assertFalse(chestplate.feasibleNow(), "5 verified carried iron must NOT make 8-iron chestplate feasibleNow");
        assertFalse(chestplate.bypassedSteps().isEmpty(),
                "Partial verified carried stock (5/8 iron) must populate bypassedSteps");
        assertTrue(chestplate.bypassedSteps().stream().anyMatch(s -> s.contains("铁锭") && s.contains("x5")),
                "bypassedSteps must accurately record confirmed carried iron x5: " + chestplate.bypassedSteps());
        assertTrue(chestplate.remainingDependencies().stream().anyMatch(d -> d.contains("还差 3")),
                "Must report exact 3-iron deficit without double-counting historical chest: "
                        + chestplate.remainingDependencies());
        assertEquals(List.of("minecraft:iron_ingot x5"), chestplate.confirmedAvailableResources());
    }

    @Test
    void tagBasedSingleSlotShortfallWithPartialCarriedPlanksRecordsBypassedSteps() {
        PlanningEvidenceItem carriedEv = new PlanningEvidenceItem(
                "ev-carried-willow",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "背包实有柳木木板 x6",
                false,
                "",
                Map.of(
                        "items", List.of(Map.of(
                                "item_id", "mod_woods:willow_planks",
                                "display_name", "柳木木板",
                                "count", 6))));
        PlanningEvidenceItem recipeEv = new PlanningEvidenceItem(
                "ev-recipe-chest",
                "recipe_record",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "recipes",
                "木箱需 #minecraft:planks x8",
                false,
                "",
                Map.of(
                        "recipes", List.of(Map.of(
                                "recipe_id", "minecraft:chest",
                                "output_item_id", "minecraft:chest",
                                "inputs", List.of(Map.of("tag", "#minecraft:planks", "count", 8))))));

        PlanningSnapshotInput input = new PlanningSnapshotInput(
                "req-det-chest",
                SESSION,
                "包里的 6 块柳木木板够做木箱吗？",
                "lyra",
                PlayerPreferenceProfile.empty("lyra"),
                "",
                List.of(carriedEv, recipeEv),
                List.of(new InventoryAccountingRow("mod_woods:willow_planks", "plain", 6, null, 0, false, List.of())),
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                10_000L,
                PlanningQueryBudget.empty());

        AdventurePlanningService service = new AdventurePlanningService(
                null, null, new DefaultInformationVisibilityPolicy(), null);
        PlanningTurnBundle bundle = service.planFromSnapshot(input);

        PlannedRouteCandidate chest = bundle.proposedRoutes().stream()
                .filter(r -> "craft-chest".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected craft-chest route"));

        assertFalse(chest.feasibleNow());
        assertFalse(chest.bypassedSteps().isEmpty(),
                "Partial verified planks (6/8) must populate bypassedSteps for craft-chest");
        assertTrue(chest.bypassedSteps().stream().anyMatch(s -> s.contains("柳木木板") && s.contains("x6")),
                "bypassedSteps must record held willow planks x6: " + chest.bypassedSteps());
        assertTrue(chest.remainingDependencies().stream().anyMatch(d -> d.contains("#minecraft:planks") && d.contains("x2")),
                "Must report 2 missing planks: " + chest.remainingDependencies());
    }

    @Test
    void historicalOnlyUnopenedChestNeverCountsAsConfirmedAvailableAndZeroStockLeavesBypassedEmpty() {
        PlanningEvidenceItem carriedZeroEv = new PlanningEvidenceItem(
                "ev-carried-zero",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "随身背包无铁锭",
                false,
                "",
                Map.of("items", List.of(Map.of("item_id", "minecraft:bread", "display_name", "面包", "count", 3))));
        PlanningEvidenceItem histChestEv = new PlanningEvidenceItem(
                "ev-hist-chest-only",
                "container_snapshot",
                EvidenceStatus.HISTORICAL_OBSERVATION,
                8_000L,
                2_000L,
                "camp_chest",
                "2 分钟前关闭的营地储物箱历史快照：铁锭 x5",
                false,
                "",
                Map.of("items", List.of(Map.of("item_id", "minecraft:iron_ingot", "display_name", "铁锭", "count", 5))));
        PlanningEvidenceItem recipeEv = new PlanningEvidenceItem(
                "ev-recipe-chestplate-hist",
                "recipe_record",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "recipes",
                "铁胸甲配方需要铁锭 x8；金头盔需要金锭 x5",
                false,
                "",
                Map.of(
                        "recipes", List.of(
                                Map.of(
                                        "recipe_id", "minecraft:iron_chestplate",
                                        "output_item_id", "minecraft:iron_chestplate",
                                        "ingredients", List.of(Map.of("item_id", "minecraft:iron_ingot", "count", 8))),
                                Map.of(
                                        "recipe_id", "minecraft:golden_helmet",
                                        "output_item_id", "minecraft:golden_helmet",
                                        "ingredients", List.of(Map.of("item_id", "minecraft:gold_ingot", "count", 5))))));

        PlanningSnapshotInput input = new PlanningSnapshotInput(
                "req-det-hist-only",
                SESSION,
                "够做铁胸甲还是 golden helmet？",
                "ember",
                PlayerPreferenceProfile.empty("ember"),
                "",
                List.of(carriedZeroEv, histChestEv, recipeEv),
                List.of(new InventoryAccountingRow("minecraft:iron_ingot", "plain", 0, null, 5, false, List.of())),
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                10_000L,
                PlanningQueryBudget.empty());

        AdventurePlanningService service = new AdventurePlanningService(
                null, null, new DefaultInformationVisibilityPolicy(), null);
        PlanningTurnBundle bundle = service.planFromSnapshot(input);

        PlannedRouteCandidate chestplate = bundle.proposedRoutes().stream()
                .filter(r -> "craft-iron-chestplate".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected craft-iron-chestplate route"));
        assertFalse(chestplate.feasibleNow());
        assertTrue(chestplate.confirmedAvailableResources().isEmpty(),
                "Unopened historical chest must NEVER appear in confirmedAvailableResources");
        assertFalse(chestplate.bypassedSteps().isEmpty());
        assertTrue(chestplate.bypassedSteps().stream().anyMatch(s -> s.contains("未重开前不计入确认现货")),
                "Historical-only bypassed step must explicitly disclaim unconfirmed status: "
                        + chestplate.bypassedSteps());

        // For golden_helmet (0 carried AND 0 historical), bypassedSteps must remain completely empty!
        PlannedRouteCandidate goldHelmet = bundle.proposedRoutes().stream()
                .filter(r -> "craft-golden-helmet".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected craft-golden-helmet route"));
        assertTrue(goldHelmet.bypassedSteps().isEmpty(),
                "Zero carried and zero historical materials must leave bypassedSteps empty: "
                        + goldHelmet.bypassedSteps());
    }

    @Test
    void routeGenerationAndAnalyzerCollectionsAreDeterministicRegardlessOfInputOrder() {
        PlanningSnapshotInput orderA = buildConsumableAndTagSnapshot(false);
        PlanningSnapshotInput orderB = buildConsumableAndTagSnapshot(true);

        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
        PlanningEvidenceAnalyzer.AnalyzedContext ctxA = PlanningEvidenceAnalyzer.analyze(orderA, policy);
        PlanningEvidenceAnalyzer.AnalyzedContext ctxB = PlanningEvidenceAnalyzer.analyze(orderB, policy);

        // Tag members and tag keys must be sorted deterministically regardless of input order
        assertEquals(List.copyOf(ctxA.tagMembers().keySet()), List.copyOf(ctxB.tagMembers().keySet()));
        assertEquals(
                List.copyOf(ctxA.tagMembers().get("minecraft:planks")),
                List.copyOf(ctxB.tagMembers().get("minecraft:planks")));

        // Route selection must produce identical route IDs and ordering regardless of input order
        RouteCandidateEngine.RouteGenerationResult genA = RouteCandidateEngine.generateRoutes(
                orderA, ctxA, orderA.preferences(), "", false, PlanningQueryBudgetTracker.fromExisting(null));
        RouteCandidateEngine.RouteGenerationResult genB = RouteCandidateEngine.generateRoutes(
                orderB, ctxB, orderB.preferences(), "", false, PlanningQueryBudgetTracker.fromExisting(null));

        List<String> routeIdsA = genA.routes().stream().map(PlannedRouteCandidate::routeId).toList();
        List<String> routeIdsB = genB.routes().stream().map(PlannedRouteCandidate::routeId).toList();
        assertEquals(routeIdsA, routeIdsB, "Route IDs must be identical across input order permutations");
        assertTrue(routeIdsA.contains("use-consumable-lingering-potion"),
                "Canonical itemId tie-break must consistently pick use-consumable-lingering-potion over potion: "
                        + routeIdsA);
        assertFalse(routeIdsA.contains("use-consumable-potion"),
                "Must not alternate to use-consumable-potion: " + routeIdsA);

        // Unmodifiable collections returned by AnalyzedContext must preserve deterministic order (not JDK MapN/SetN)
        assertFalse(ctxA.itemsById().getClass().getName().contains("ImmutableCollections$MapN"),
                "itemsById must not use randomized ImmutableCollections$MapN");
        assertFalse(ctxA.removedRecipes().getClass().getName().contains("ImmutableCollections$SetN"),
                "removedRecipes must not use randomized ImmutableCollections$SetN");
        assertFalse(ctxA.tagMembers().getClass().getName().contains("ImmutableCollections$MapN"),
                "tagMembers must not use randomized ImmutableCollections$MapN");
    }

    private static PlanningSnapshotInput buildConsumableAndTagSnapshot(boolean reversed) {
        Map<String, Object> potionItem = Map.of(
                "item_id", "minecraft:potion",
                "display_name", "治疗药水",
                "count", 2);
        Map<String, Object> lingeringItem = Map.of(
                "item_id", "minecraft:lingering_potion",
                "display_name", "滞留型虚弱药水",
                "count", 1);
        List<Object> items = reversed
                ? List.of(lingeringItem, potionItem)
                : List.of(potionItem, lingeringItem);

        PlanningEvidenceItem carriedEv = new PlanningEvidenceItem(
                "ev-carried-potions",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "随身携带药水与滞留药水",
                false,
                "",
                Map.of("items", items));

        Map<String, Object> tagMap = new LinkedHashMap<>();
        if (reversed) {
            tagMap.put("#minecraft:logs", List.of("minecraft:spruce_log", "minecraft:oak_log"));
            tagMap.put("#minecraft:planks", List.of("mod_woods:willow_planks", "minecraft:oak_planks"));
        } else {
            tagMap.put("#minecraft:planks", List.of("minecraft:oak_planks", "mod_woods:willow_planks"));
            tagMap.put("#minecraft:logs", List.of("minecraft:oak_log", "minecraft:spruce_log"));
        }

        Map<String, Object> recipeData = new LinkedHashMap<>();
        recipeData.put("tag_members", tagMap);
        PlanningEvidenceItem tagEv = new PlanningEvidenceItem(
                "ev-tags",
                "recipe_record",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "recipes",
                "标签索引记录",
                false,
                "",
                recipeData);

        List<InventoryAccountingRow> rows = reversed
                ? List.of(
                        new InventoryAccountingRow("minecraft:lingering_potion", "plain", 1, null, 0, false, List.of()),
                        new InventoryAccountingRow("minecraft:potion", "plain", 2, null, 0, false, List.of()))
                : List.of(
                        new InventoryAccountingRow("minecraft:potion", "plain", 2, null, 0, false, List.of()),
                        new InventoryAccountingRow("minecraft:lingering_potion", "plain", 1, null, 0, false, List.of()));

        return new PlanningSnapshotInput(
                "req-det-order-" + reversed,
                SESSION,
                "我现在手头有药水，准备去探索该怎么安排？",
                "lyra",
                PlayerPreferenceProfile.empty("lyra"),
                "",
                List.of(carriedEv, tagEv),
                rows,
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                10_000L,
                PlanningQueryBudget.empty());
    }
}
