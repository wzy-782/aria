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

    @Test
    void orderedItemsSortingDeterministicallyControlsFallbackMachineGroupingAndDamagedGearSelection() {
        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();

        // 1) Plain visible items with zero specialized candidates: RouteCandidateEngine's topVisible fallback
        //    picks the FIRST highest-visibility item from orderedItems(ctx). Without sorting in orderedItems(ctx),
        //    [mod_z:zeta_stone, mod_a:alpha_stone] would select verify-and-organize-zeta-stone instead of alpha-stone!
        PlanningSnapshotInput plainUnsorted = buildPlainCarriedItemsSnapshot(false);
        PlanningSnapshotInput plainCanonical = buildPlainCarriedItemsSnapshot(true);

        PlanningEvidenceAnalyzer.AnalyzedContext plainCtxUnsorted = PlanningEvidenceAnalyzer.analyze(plainUnsorted, policy);
        PlanningEvidenceAnalyzer.AnalyzedContext plainCtxCanonical = PlanningEvidenceAnalyzer.analyze(plainCanonical, policy);

        // Confirm itemsById itself preserves input insertion order so this test truly exercises RouteCandidateEngine.orderedItems!
        assertEquals(
                List.of("mod_z:zeta_stone", "mod_a:alpha_stone"),
                List.copyOf(plainCtxUnsorted.itemsById().keySet()),
                "Precondition: AnalyzedContext.itemsById must carry unsorted input order");
        assertEquals(
                List.of("mod_a:alpha_stone", "mod_z:zeta_stone"),
                List.copyOf(plainCtxCanonical.itemsById().keySet()));

        RouteCandidateEngine.RouteGenerationResult plainGenUnsorted = RouteCandidateEngine.generateRoutes(
                plainUnsorted, plainCtxUnsorted, plainUnsorted.preferences(), "", false,
                PlanningQueryBudgetTracker.fromExisting(null));
        RouteCandidateEngine.RouteGenerationResult plainGenCanonical = RouteCandidateEngine.generateRoutes(
                plainCanonical, plainCtxCanonical, plainCanonical.preferences(), "", false,
                PlanningQueryBudgetTracker.fromExisting(null));

        List<String> plainIdsUnsorted = plainGenUnsorted.routes().stream().map(PlannedRouteCandidate::routeId).toList();
        List<String> plainIdsCanonical = plainGenCanonical.routes().stream().map(PlannedRouteCandidate::routeId).toList();
        assertEquals(List.of("verify-and-organize-alpha-stone"), plainIdsUnsorted,
                "orderedItems sorting must pick canonical mod_a:alpha_stone even when mod_z:zeta_stone arrives first");
        assertEquals(plainIdsCanonical, plainIdsUnsorted);
        assertEquals(List.of("mod_a:alpha_stone"), plainGenUnsorted.routes().get(0).targetItemsOrDevices());

        // 2) Multi-machine grouping (Create): primary machine and targetItemsOrDevices order come directly
        //    from orderedItems(ctx). Without sorting, [press, mixer] would flip targetItemsOrDevices & primary step!
        PlanningSnapshotInput machinesUnsorted = buildCreateMachinesSnapshot(false);
        PlanningSnapshotInput machinesCanonical = buildCreateMachinesSnapshot(true);

        PlanningEvidenceAnalyzer.AnalyzedContext machCtxUnsorted = PlanningEvidenceAnalyzer.analyze(machinesUnsorted, policy);
        PlanningEvidenceAnalyzer.AnalyzedContext machCtxCanonical = PlanningEvidenceAnalyzer.analyze(machinesCanonical, policy);
        assertEquals(
                List.of("create:mechanical_press", "create:mechanical_mixer"),
                List.copyOf(machCtxUnsorted.itemsById().keySet()),
                "Precondition: machine itemsById must preserve unsorted insertion order");

        PlannedRouteCandidate createRouteUnsorted = RouteCandidateEngine.generateRoutes(
                        machinesUnsorted, machCtxUnsorted, machinesUnsorted.preferences(), "", false,
                        PlanningQueryBudgetTracker.fromExisting(null))
                .routes().stream()
                .filter(r -> "prep-create-kinetic-line".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected prep-create-kinetic-line route"));
        PlannedRouteCandidate createRouteCanonical = RouteCandidateEngine.generateRoutes(
                        machinesCanonical, machCtxCanonical, machinesCanonical.preferences(), "", false,
                        PlanningQueryBudgetTracker.fromExisting(null))
                .routes().stream()
                .filter(r -> "prep-create-kinetic-line".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected prep-create-kinetic-line route"));

        assertEquals(
                List.of("create:mechanical_mixer", "create:mechanical_press"),
                createRouteUnsorted.targetItemsOrDevices(),
                "orderedItems sorting must produce canonical machine target ordering");
        assertEquals(createRouteCanonical.targetItemsOrDevices(), createRouteUnsorted.targetItemsOrDevices());
        assertEquals(createRouteCanonical.bypassedSteps(), createRouteUnsorted.bypassedSteps());
        assertEquals(createRouteCanonical.immediateVerifiableStep(), createRouteUnsorted.immediateVerifiableStep());
        assertTrue(createRouteUnsorted.immediateVerifiableStep().contains("动力搅拌器"),
                "Canonical primary machine (mechanical_mixer) must anchor immediateVerifiableStep: "
                        + createRouteUnsorted.immediateVerifiableStep());

        // 3) Multiple severely damaged tools: upkeep-damaged-gear selects first damaged tool from orderedItems(ctx).
        PlanningSnapshotInput damagedUnsorted = buildSeverelyDamagedToolsSnapshot(false);
        PlanningSnapshotInput damagedCanonical = buildSeverelyDamagedToolsSnapshot(true);
        PlanningEvidenceAnalyzer.AnalyzedContext dmgCtxUnsorted = PlanningEvidenceAnalyzer.analyze(damagedUnsorted, policy);
        PlanningEvidenceAnalyzer.AnalyzedContext dmgCtxCanonical = PlanningEvidenceAnalyzer.analyze(damagedCanonical, policy);
        assertEquals(
                List.of("minecraft:iron_pickaxe", "minecraft:diamond_sword"),
                List.copyOf(dmgCtxUnsorted.itemsById().keySet()),
                "Precondition: damaged itemsById must preserve unsorted insertion order");

        PlannedRouteCandidate dmgRouteUnsorted = RouteCandidateEngine.generateRoutes(
                        damagedUnsorted, dmgCtxUnsorted, damagedUnsorted.preferences(), "", false,
                        PlanningQueryBudgetTracker.fromExisting(null))
                .routes().stream()
                .filter(r -> "upkeep-damaged-gear".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected upkeep-damaged-gear route"));
        PlannedRouteCandidate dmgRouteCanonical = RouteCandidateEngine.generateRoutes(
                        damagedCanonical, dmgCtxCanonical, damagedCanonical.preferences(), "", false,
                        PlanningQueryBudgetTracker.fromExisting(null))
                .routes().stream()
                .filter(r -> "upkeep-damaged-gear".equals(r.routeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected upkeep-damaged-gear route"));

        assertEquals(List.of("minecraft:diamond_sword"), dmgRouteUnsorted.targetItemsOrDevices(),
                "orderedItems sorting must pick canonical minecraft:diamond_sword over minecraft:iron_pickaxe");
        assertEquals(dmgRouteCanonical.targetItemsOrDevices(), dmgRouteUnsorted.targetItemsOrDevices());
        assertEquals(dmgRouteCanonical.title(), dmgRouteUnsorted.title());
    }

    private static PlanningSnapshotInput buildPlainCarriedItemsSnapshot(boolean canonicalOrder) {
        Map<String, Object> alpha = Map.of(
                "item_id", "mod_a:alpha_stone",
                "display_name", "阿尔法石",
                "count", 3);
        Map<String, Object> zeta = Map.of(
                "item_id", "mod_z:zeta_stone",
                "display_name", "泽塔石",
                "count", 3);
        List<Object> items = canonicalOrder ? List.of(alpha, zeta) : List.of(zeta, alpha);
        List<InventoryAccountingRow> rows = canonicalOrder
                ? List.of(
                        new InventoryAccountingRow("mod_a:alpha_stone", "plain", 3, null, 0, false, List.of()),
                        new InventoryAccountingRow("mod_z:zeta_stone", "plain", 3, null, 0, false, List.of()))
                : List.of(
                        new InventoryAccountingRow("mod_z:zeta_stone", "plain", 3, null, 0, false, List.of()),
                        new InventoryAccountingRow("mod_a:alpha_stone", "plain", 3, null, 0, false, List.of()));
        PlanningEvidenceItem carriedEv = new PlanningEvidenceItem(
                "ev-carried-stones",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "随身携带阿尔法石与泽塔石",
                false,
                "",
                Map.of("items", items));
        return new PlanningSnapshotInput(
                "req-det-plain-" + canonicalOrder,
                SESSION,
                "我现在能做些什么？",
                "aria",
                PlayerPreferenceProfile.empty("aria"),
                "",
                List.of(carriedEv),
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

    private static PlanningSnapshotInput buildCreateMachinesSnapshot(boolean canonicalOrder) {
        Map<String, Object> mixer = Map.of(
                "item_id", "create:mechanical_mixer",
                "display_name", "动力搅拌器",
                "count", 1);
        Map<String, Object> press = Map.of(
                "item_id", "create:mechanical_press",
                "display_name", "动力压板机",
                "count", 1);
        List<Object> items = canonicalOrder ? List.of(mixer, press) : List.of(press, mixer);
        List<InventoryAccountingRow> rows = canonicalOrder
                ? List.of(
                        new InventoryAccountingRow("create:mechanical_mixer", "plain", 1, null, 0, false, List.of()),
                        new InventoryAccountingRow("create:mechanical_press", "plain", 1, null, 0, false, List.of()))
                : List.of(
                        new InventoryAccountingRow("create:mechanical_press", "plain", 1, null, 0, false, List.of()),
                        new InventoryAccountingRow("create:mechanical_mixer", "plain", 1, null, 0, false, List.of()));
        PlanningEvidenceItem carriedEv = new PlanningEvidenceItem(
                "ev-carried-create-machines",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "随身携带机械动力机器",
                false,
                "",
                Map.of("items", items));
        return new PlanningSnapshotInput(
                "req-det-create-" + canonicalOrder,
                SESSION,
                "我手头的机械动力机器怎么起步？",
                "aria",
                PlayerPreferenceProfile.empty("aria"),
                "",
                List.of(carriedEv),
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

    private static PlanningSnapshotInput buildSeverelyDamagedToolsSnapshot(boolean canonicalOrder) {
        Map<String, Object> diamondSword = Map.of(
                "item_id", "minecraft:diamond_sword",
                "display_name", "钻石剑",
                "count", 1,
                "damage", 1500,
                "max_damage", 1561);
        Map<String, Object> ironPickaxe = Map.of(
                "item_id", "minecraft:iron_pickaxe",
                "display_name", "铁镐",
                "count", 1,
                "damage", 240,
                "max_damage", 250);
        List<Object> items = canonicalOrder
                ? List.of(diamondSword, ironPickaxe)
                : List.of(ironPickaxe, diamondSword);
        List<InventoryAccountingRow> rows = canonicalOrder
                ? List.of(
                        new InventoryAccountingRow("minecraft:diamond_sword", "damaged", 1, null, 0, false, List.of()),
                        new InventoryAccountingRow("minecraft:iron_pickaxe", "damaged", 1, null, 0, false, List.of()))
                : List.of(
                        new InventoryAccountingRow("minecraft:iron_pickaxe", "damaged", 1, null, 0, false, List.of()),
                        new InventoryAccountingRow("minecraft:diamond_sword", "damaged", 1, null, 0, false, List.of()));
        PlanningEvidenceItem carriedEv = new PlanningEvidenceItem(
                "ev-carried-damaged",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "carried",
                "随身携带低耐久工具与武器",
                false,
                "",
                Map.of("items", items));
        return new PlanningSnapshotInput(
                "req-det-damaged-" + canonicalOrder,
                SESSION,
                "我现在准备出门，有什么要先处理的？",
                "aria",
                PlayerPreferenceProfile.empty("aria"),
                "",
                List.of(carriedEv),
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
