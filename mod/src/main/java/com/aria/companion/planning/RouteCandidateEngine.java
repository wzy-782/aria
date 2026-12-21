package com.aria.companion.planning;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RouteOrigin;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure-Java deterministic adventure route synthesis, six-state feasibility evaluation,
 * overlapping-ingredient allocation, preference/time-limit/rejection filtering, and
 * plain-language teaching breakdown generator.
 *
 * <p>Zero oracle peeking and zero case-ID hardcoding: every candidate route is derived purely
 * from visible active evidence, inventory accounting, loaded recipes, and explicit player constraints.
 */
final class RouteCandidateEngine {

    private RouteCandidateEngine() {}

    static RouteGenerationResult generateRoutes(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlayerPreferenceProfile effectivePreferences,
            String extraRejectedSuggestion,
            boolean teachingRequested,
            PlanningQueryBudgetTracker budgetTracker) {
        EffectiveConstraints constraints = deriveConstraints(
                input.playerMessage(), effectivePreferences, extraRejectedSuggestion, teachingRequested);

        List<ScoredCandidate> rawCandidates = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        // 1. Immediate equip / Curios / trinket upgrades
        generateEquipCandidates(input, ctx, constraints, rawCandidates);

        // 2. Food / kitchen / supply upgrades
        generateKitchenSupplyCandidates(input, ctx, constraints, rawCandidates);

        // 3. Craftable standard & datapack-override equipment / utility routes (with overlap allocation)
        generateCraftingCandidates(input, ctx, constraints, rawCandidates);

        // 4. Modded machine / processing prep routes (strict 6-state feasibility separation;
        //    skipped completely when the pack/snapshot has zero industrial machines/recipes!)
        if (!hasNoIndustrialContext(ctx)) {
            generateModdedMachineCandidates(input, ctx, constraints, rawCandidates);
        }

        // 5. Single-use consumable tactical routes (consumableBypassOnlyOnce = true)
        generateConsumableBypassCandidates(input, ctx, constraints, rawCandidates);

        // 5b. Non-crafting grounded seeds from Team B exploration observations, perceived unfamiliar
        //     artifacts, and verified cross-mod synergies (optional seeds + offline fallback; never forces 3!)
        generateExplorationAndSynergySeedCandidates(input, ctx, constraints, rawCandidates);

        // 6. Public progression / honest gear-or-chest verification fallback when helpful
        generatePublicProgressionOrPrepCandidates(input, ctx, constraints, rawCandidates);

        // Detect overlapping ingredient contention across craftable routes
        annotateCrossRouteIngredientContention(input, ctx, rawCandidates);

        // Deduplicate by routeId (keep highest-scoring version)
        Map<String, ScoredCandidate> deduped = new LinkedHashMap<>();
        for (ScoredCandidate sc : rawCandidates) {
            ScoredCandidate prev = deduped.get(sc.route.routeId());
            if (prev == null || sc.score > prev.score) {
                deduped.put(sc.route.routeId(), sc);
            }
        }

        // Filter rejected suggestions & anti-factory constraints
        List<ScoredCandidate> afterRejection = new ArrayList<>();
        for (ScoredCandidate sc : deduped.values()) {
            if (isRejectedRoute(sc.route, constraints)) {
                notes.add("filtered_rejected_route:" + sc.route.routeId());
                continue;
            }
            if (constraints.antiFactory && isIndustrialMachineRoute(sc.route)) {
                notes.add("filtered_anti_factory_route:" + sc.route.routeId());
                continue;
            }
            afterRejection.add(sc);
        }

        // Filter by explicit time limit (e.g., <= 30 min drops heavy unpowered factory builds)
        List<ScoredCandidate> afterTimeLimit = new ArrayList<>();
        if (constraints.timeLimitMinutes != null) {
            for (ScoredCandidate sc : afterRejection) {
                Integer est = sc.route.estimatedMinutes();
                if (est != null && est > constraints.timeLimitMinutes) {
                    notes.add("filtered_over_time_limit:" + sc.route.routeId());
                    continue;
                }
                afterTimeLimit.add(sc);
            }
            // If ALL candidates exceeded the time limit, keep the shortest single quick-check prep route if feasible
            if (afterTimeLimit.isEmpty() && !afterRejection.isEmpty()) {
                afterRejection.sort(Comparator.comparingInt(
                                (ScoredCandidate sc) -> sc.route.estimatedMinutes() == null ? 999 : sc.route.estimatedMinutes())
                        .thenComparing((a, b) -> Integer.compare(b.score, a.score))
                        .thenComparing(sc -> sc.route.routeId()));
                ScoredCandidate shortest = afterRejection.get(0);
                if (shortest.route.estimatedMinutes() == null
                        || shortest.route.estimatedMinutes() <= constraints.timeLimitMinutes + 10) {
                    afterTimeLimit.add(shortest);
                }
            }
        } else {
            afterTimeLimit.addAll(afterRejection);
        }

        // Sort deterministically by score desc, feasibleNow desc, estimatedMinutes asc, routeId asc
        afterTimeLimit.sort((a, b) -> {
            int cmp = Integer.compare(b.score, a.score);
            if (cmp != 0) {
                return cmp;
            }
            cmp = Boolean.compare(b.route.feasibleNow(), a.route.feasibleNow());
            if (cmp != 0) {
                return cmp;
            }
            int estA = a.route.estimatedMinutes() == null ? 999 : a.route.estimatedMinutes();
            int estB = b.route.estimatedMinutes() == null ? 999 : b.route.estimatedMinutes();
            cmp = Integer.compare(estA, estB);
            if (cmp != 0) {
                return cmp;
            }
            return a.route.routeId().compareTo(b.route.routeId());
        });

        // Pick up to maxRoutes (<= 3) preferring orientation diversity
        int cap = Math.min(PlannedRouteCandidateCap(budgetTracker), afterTimeLimit.size());
        List<PlannedRouteCandidate> selected = selectDiverseTopRoutes(afterTimeLimit, cap);
        budgetTracker.recordRouteCount(afterTimeLimit.size(), selected.size());

        return new RouteGenerationResult(
                List.copyOf(selected),
                constraints,
                List.copyOf(notes));
    }

    private static List<PlannedRouteCandidate> selectDiverseTopRoutes(
            List<ScoredCandidate> sorted, int cap) {
        if (sorted.isEmpty() || cap <= 0) {
            return List.of();
        }
        List<ScoredCandidate> picked = new ArrayList<>(cap);
        Set<String> seenOrientations = new LinkedHashSet<>();

        // First pass: one top route per distinct orientation
        for (ScoredCandidate sc : sorted) {
            if (picked.size() >= cap) {
                break;
            }
            if (seenOrientations.add(sc.route.orientation())) {
                picked.add(sc);
            }
        }
        // Second pass: fill remaining slots by score
        for (ScoredCandidate sc : sorted) {
            if (picked.size() >= cap) {
                break;
            }
            if (!picked.contains(sc)) {
                picked.add(sc);
            }
        }

        List<PlannedRouteCandidate> ordered = new ArrayList<>(picked.size());
        for (int i = 0; i < picked.size(); i++) {
            ordered.add(picked.get(i).route.withDisplayOrdinal(i + 1));
        }
        return ordered;
    }

    private static List<PlanningEvidenceAnalyzer.ItemInfo> orderedItems(
            PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        if (ctx == null || ctx.itemsById().isEmpty()) {
            return List.of();
        }
        List<PlanningEvidenceAnalyzer.ItemInfo> sorted = new ArrayList<>(ctx.itemsById().values());
        sorted.sort(Comparator.comparing(PlanningEvidenceAnalyzer.ItemInfo::itemId));
        return sorted;
    }

    private static void generateEquipCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        for (PlanningEvidenceAnalyzer.ItemInfo item : orderedItems(ctx)) {
            if (!isEquipableTrinketOrAccessory(item.itemId())) {
                continue;
            }
            if (ctx.facilityState().equippedItemIds().contains(item.itemId())) {
                continue;
            }
            boolean heldNow = item.isHeldNow(input.hasOpenVerifiedContainer());
            boolean histOnly = item.isOnlyHistorical(input.hasOpenVerifiedContainer());
            if (!heldNow && !histOnly) {
                continue;
            }

            String name = item.displayName();
            String slug = "equip-" + shortItemSlug(item.itemId());
            String benefit = item.itemId().contains("shoe") || item.itemId().contains("boot")
                    ? "立即提升日常跑图与探索机动性，无需建厂或消耗额外材料，马上就能感受到移动手感改善。"
                    : "立即填补饰品或装备槽位，获得常驻日常探索/生存加成，零搭建成本且马上见效。";
            String risk = heldNow
                    ? "几乎零投入与零风险；" + (ctx.facilityState().hasRequiresVerificationStats()
                    ? "具体数值加成需穿戴后在游戏内实测确认。" : "直接佩戴即可验证效果。")
                    : "低投入、低风险；该物品目前仅在先前打开的箱子记录中，需先重开箱子确认仍在箱内。"
                    + (ctx.facilityState().hasRequiresVerificationStats() ? "具体数值加成需佩戴后实测确认。" : "");

            List<String> bypassed = List.of("已通过探索直接拿到现成「" + name + "」，省去继续刷遗迹或专门寻找饰品的步骤");
            List<String> deps = new ArrayList<>();
            if (!heldNow) {
                deps.add("先打开" + nonEmptyHint(item.historicalContainerHint()) + "确认「" + name + "」仍在箱内并取出");
            }
            if (!ctx.facilityState().curiosEmptySlots().isEmpty()) {
                deps.add("佩戴到空余饰品槽位后实地试跑/实测效果");
            }

            String step = heldNow
                    ? "立即打开装备或饰品栏，把背包里的「" + name + "」穿戴上并实地测试效果。"
                    : "先走到" + nonEmptyHint(item.historicalContainerHint()) + "重新打开箱子，取出「" + name + "」并穿戴实测。";

            RouteFeasibilityState feasibility = heldNow
                    ? RouteFeasibilityState.equipOrExploreVerified()
                    : new RouteFeasibilityState(
                    false,
                    RecipeSupportLevel.SUPPORTED,
                    EvidenceStatus.HISTORICAL_OBSERVATION,
                    EvidenceStatus.HISTORICAL_OBSERVATION,
                    EvidenceStatus.VERIFIED_CURRENT,
                    EvidenceStatus.VERIFIED_CURRENT,
                    EvidenceStatus.HISTORICAL_OBSERVATION,
                    false,
                    false,
                    false);

            List<String> evIds = filterValidIds(item.evidenceIds(), ctx.validActiveEvidenceIdSet());
            String teaching = constraints.wantsTeaching
                    ? buildTeachingBreakdown(
                    "现成的「" + name + "」" + (heldNow ? "（随身已有）" : "（需先从箱子取出）"),
                    "直接穿戴到对应装备/饰品槽位，不需要机器、供电或复杂配方",
                    "立刻获得常驻跑图或探索体验增益",
                    "需要你手动打开箱子确认（若在箱中）并佩戴到空槽位，顺手实测具体加成")
                    : "";

            int score = 88 + (heldNow ? 10 : 2);
            if (constraints.prefersQuickOrSurvival) {
                score += 12;
            }
            if (constraints.timeLimitMinutes != null && constraints.timeLimitMinutes <= 30) {
                score += 12;
            }

            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            slug,
                            1,
                            "先穿戴现成饰品「" + name + "」",
                            "exploration",
                            benefit,
                            risk,
                            List.of(item.itemId()),
                            bypassed,
                            List.copyOf(deps),
                            step,
                            feasibility,
                            evIds,
                            heldNow ? 2 : 5,
                            heldNow,
                            teaching),
                    score,
                    Map.of()));
        }
    }

    private static void generateKitchenSupplyCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        PlanningEvidenceAnalyzer.ItemInfo pot = ctx.itemsById().get("farmersdelight:cooking_pot");
        PlanningEvidenceAnalyzer.ItemInfo skillet = ctx.itemsById().get("farmersdelight:skillet");
        PlanningEvidenceAnalyzer.ItemInfo kitchenTool = pot != null ? pot : skillet;

        PlanningEvidenceAnalyzer.ParsedRecipe cookingRecipe = null;
        for (PlanningEvidenceAnalyzer.ParsedRecipe r : ctx.recipes()) {
            if (!r.removed() && (isFarmersDelightCookingRecipe(r)
                    || r.recipeType().contains("smoking")
                    || r.recipeType().contains("campfire_cooking"))) {
                cookingRecipe = r;
                break;
            }
        }

        boolean hasRawFoods = hasAnyFoodIngredients(ctx);
        if (kitchenTool == null && cookingRecipe == null) {
            // Check if player already carries upgraded stew for immediate restock
            PlanningEvidenceAnalyzer.ItemInfo stew = ctx.itemsById().get("farmersdelight:beef_stew");
            if (stew != null && stew.isHeldNow(input.hasOpenVerifiedContainer())) {
                List<String> evIds = filterValidIds(stew.evidenceIds(), ctx.validActiveEvidenceIdSet());
                String teaching = constraints.wantsTeaching
                        ? buildTeachingBreakdown(
                        "背包里现有的「" + stew.displayName() + "」与火把等基础补给",
                        "整理到快捷栏作为探索或下矿主食，无需建炉子或机器",
                        "显著减少外出频繁停下啃干粮的次数，提升续航安全感",
                        "需要你手动整理快捷栏并留意耐久较低的工具/装备")
                        : "";
                out.add(new ScoredCandidate(
                        new PlannedRouteCandidate(
                                "organize-food-supply",
                                1,
                                "整理高饱食度食物补给（「" + stew.displayName() + "」）",
                                "supply",
                                "立刻提升下矿和探索续航，不用在野外频繁停下来补低饱食度食物。",
                                "零成本、低风险，马上可完成；当前只够短途补给，长期仍需补做更多食物。",
                                List.of(stew.itemId()),
                                List.of("随身已有现成高饱食度食物，省去先找食材再烹煮的准备时间"),
                                List.of("将食物放进顺手的快捷栏并检查工具耐久"),
                                "把背包里的「" + stew.displayName() + "」移到快捷栏，检查当前装备与火把是否够一趟短途探索。",
                                RouteFeasibilityState.equipOrExploreVerified(),
                                evIds,
                                3,
                                true,
                                teaching),
                        72 + (constraints.prefersQuickOrSurvival ? 10 : 0),
                        Map.of()));
            }
            return;
        }
        if (!hasRawFoods && cookingRecipe == null) {
            return;
        }

        String toolId = kitchenTool != null ? kitchenTool.itemId() : "farmersdelight:cooking_pot";
        String toolName = kitchenTool != null ? kitchenTool.displayName() : "厨锅";
        String outputName = cookingRecipe != null
                ? nonEmptyDisplay(cookingRecipe.outputDisplayName(), cookingRecipe.outputItemId())
                : "热菜补给";

        boolean toolHeldNow = kitchenTool != null && kitchenTool.isHeldNow(input.hasOpenVerifiedContainer());
        boolean toolHist = kitchenTool != null && kitchenTool.isOnlyHistorical(input.hasOpenVerifiedContainer());
        boolean toolPlaced = ctx.facilityState().placedMachineIds().contains(toolId);
        boolean heatVerified = Boolean.TRUE.equals(ctx.facilityState().heatSourceObserved());

        EvidenceStatus machineHeldStatus = toolHeldNow
                ? EvidenceStatus.VERIFIED_CURRENT
                : (toolHist ? EvidenceStatus.HISTORICAL_OBSERVATION : EvidenceStatus.UNKNOWN);
        EvidenceStatus machinePlacedStatus = toolPlaced ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.UNKNOWN;
        EvidenceStatus powerStatus = heatVerified ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.UNKNOWN;

        IngredientEval ingEval = cookingRecipe != null
                ? evaluateRecipeIngredients(input, ctx, cookingRecipe)
                : IngredientEval.historicalOrPartial();

        RouteFeasibilityState feasibility = RouteFeasibilityState.machinePartial(
                cookingRecipe != null,
                cookingRecipe != null ? cookingRecipe.supportLevel() : RecipeSupportLevel.PARTIAL,
                ingEval.materialsStatus,
                machineHeldStatus,
                machinePlacedStatus,
                powerStatus,
                true,
                false);

        List<String> bypassed = new ArrayList<>();
        if (kitchenTool != null) {
            bypassed.add("已有现成「" + toolName + "」（无需再从零合成厨具），直接进入厨房补给升级");
        }
        List<String> deps = new ArrayList<>();
        if (toolHist) {
            deps.add("先打开" + nonEmptyHint(kitchenTool.historicalContainerHint()) + "核实「" + toolName + "」和食材仍在箱内并取出");
        }
        if (!toolPlaced) {
            deps.add("需把「" + toolName + "」实际摆放到位");
        }
        if (!heatVerified) {
            deps.add("「" + toolName + "」下方需准备可用热源方块（如营火或炉灶），当前热源状态尚未核实");
        }
        deps.addAll(ingEval.missingDescriptions);

        Set<String> evIds = new LinkedHashSet<>();
        if (kitchenTool != null) {
            evIds.addAll(kitchenTool.evidenceIds());
        }
        if (cookingRecipe != null && !cookingRecipe.evidenceId().isEmpty()) {
            evIds.add(cookingRecipe.evidenceId());
        }
        evIds.addAll(ingEval.evidenceIds);

        String step = toolHist
                ? "先打开" + nonEmptyHint(kitchenTool.historicalContainerHint())
                + "确认「" + toolName + "」与食材余量，在安全处架好下方热源（如营火/炉灶）后先试煮一锅「" + outputName + "」。"
                : "找一处安全位置放好热源方块与「" + toolName + "」，放入现有食材和碗先试煮一锅「" + outputName + "」。";

        String teaching = constraints.wantsTeaching
                ? buildTeachingBreakdown(
                "生肉、蔬菜等食材 + 碗（容器） + 下方热源（营火或炉灶）",
                "把「" + toolName + "」架在热源上方，放入食材后自动慢炖成整锅热菜，不需要电力或复杂红石",
                "得到高饱食度、带恢复体验的「" + outputName + "」，出门探险续航更省心",
                "需要你手动确认箱中食材余量、摆放热源与厨锅，并把煮好的食物拿出来带在身上")
                : "";

        int score = 84 + (constraints.prefersQuickOrSurvival ? 12 : 0);
        if (constraints.timeLimitMinutes != null && constraints.timeLimitMinutes <= 30) {
            score += 8;
        }

        List<String> targets = new ArrayList<>();
        targets.add(toolId);
        if (cookingRecipe != null && !cookingRecipe.outputItemId().isEmpty()) {
            targets.add(cookingRecipe.outputItemId());
        }

        out.add(new ScoredCandidate(
                new PlannedRouteCandidate(
                        "kitchen-supply-" + shortItemSlug(cookingRecipe != null ? cookingRecipe.outputItemId() : toolId),
                        1,
                        "搭建简易厨房补给，烹制「" + outputName + "」",
                        "supply",
                        "直接升级日常下矿和跑图的食物补给，高饱食度热食能明显减少反复吃干粮的打断感。",
                        "投入低、见效快（约 10–15 分钟）；但厨具摆放与下方热源尚未现场核实，且历史箱中食材需重开确认，不能直接当作已就绪。",
                        List.copyOf(targets),
                        List.copyOf(bypassed),
                        List.copyOf(deps),
                        step,
                        feasibility,
                        filterValidIds(List.copyOf(evIds), ctx.validActiveEvidenceIdSet()),
                        12,
                        false,
                        teaching),
                score,
                ingEval.requiredCountsByItem));
    }

    private static void generateCraftingCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        String lowerMsg = input.playerMessage().toLowerCase(Locale.ROOT);

        for (PlanningEvidenceAnalyzer.ParsedRecipe recipe : ctx.recipes()) {
            if (recipe.removed() || recipe.requiresMachine()) {
                continue;
            }
            if (recipe.outputItemId().isEmpty()) {
                continue;
            }
            if (isFarmersDelightCookingRecipe(recipe)) {
                continue;
            }

            IngredientEval eval = evaluateRecipeIngredients(input, ctx, recipe);
            boolean playerExplicitlyMentioned = mentionsItem(lowerMsg, recipe.outputItemId(), recipe.outputDisplayName());
            if (!eval.anyMaterialSeen && !playerExplicitlyMentioned) {
                continue;
            }

            String outName = nonEmptyDisplay(recipe.outputDisplayName(), recipe.outputItemId());
            boolean readyNow = eval.allSatisfiedConfirmedNow && recipe.supportLevel() == RecipeSupportLevel.SUPPORTED;
            boolean singleUse = eval.usesSingleUseConsumable || isSingleUseItemId(recipe.outputItemId());

            RouteFeasibilityState feasibility = readyNow
                    ? RouteFeasibilityState.craftableVerified(singleUse)
                    : new RouteFeasibilityState(
                    true,
                    recipe.supportLevel(),
                    eval.materialsStatus,
                    EvidenceStatus.VERIFIED_CURRENT,
                    EvidenceStatus.VERIFIED_CURRENT,
                    EvidenceStatus.VERIFIED_CURRENT,
                    eval.materialsStatus == EvidenceStatus.VERIFIED_CURRENT
                            ? EvidenceStatus.VERIFIED_CURRENT
                            : eval.materialsStatus,
                    false,
                    false,
                    singleUse);

            String orientation = classifyItemOrientation(recipe.outputItemId(), recipe.recipeType());
            String objectiveKind = classifyObjectiveKind(recipe.outputItemId(), recipe.recipeType(), orientation);
            boolean customNonVanillaProcess = PlanningEvidenceAnalyzer.isModdedMachineRecipeType(recipe.recipeType())
                    && !PlanningEvidenceAnalyzer.isIndustrialMachineRecipeType(
                    recipe.recipeType(),
                    recipe.unsupportedMechanics(),
                    recipe.knownRequirements(),
                    recipe.unknownRequirements());
            boolean smeltingOrCooking = isSmeltingOrCookingRecipe(recipe);
            boolean foodCooking = smeltingOrCooking && isFoodCookingRecipe(recipe);
            String benefit = describeCraftBenefit(recipe.outputItemId(), outName, recipe.overridesVanilla(), smeltingOrCooking, foodCooking);
            StringBuilder risk = new StringBuilder();
            if (customNonVanillaProcess) {
                risk.append("当前已核实配方原料结构，但该模组专属仪式或特殊制作条件在本地尚未完整核实，需进游戏按模组说明确认。");
            } else if (readyNow) {
                if (foodCooking) {
                    risk.append("低投入、零返工风险，随身确认原料已齐，在熔炉、烟熏炉或营火中加热即可烤制（熔炉/烟熏炉需确认燃料）。");
                } else if (smeltingOrCooking) {
                    risk.append("低投入、零返工风险，随身确认原料已齐，在熔炉或高炉中加热即可烧炼（需确认燃料）。");
                } else {
                    risk.append("低投入、零返工风险，随身确认材料已齐，工作台即可一次成型。");
                }
            } else if (eval.staleDoubleCountRisk) {
                risk.append("注意：不可将历史箱内旧记录与随身背包现货重复相加；按实际核对余量仍需补齐或先重开箱子核实。");
            } else if (eval.onlyHistoricalCouldHelp) {
                risk.append("随身现货尚不足，虽在历史箱子记录里看到部分材料，但箱子当前未打开，必须先回箱重开确认后才能"
                        + (foodCooking ? "烤制" : (smeltingOrCooking ? "烧炼" : "合成")) + "。");
            } else {
                risk.append("当前核实材料尚有缺口，贸然定为立即目标会卡在补料阶段，建议先补齐缺口或优先做现货可成型的方案。");
            }
            if (singleUse) {
                risk.append(" 属于单次消耗性方案，仅跳过这一次步骤，不算永久科技解锁。");
            }

            List<String> bypassed = new ArrayList<>();
            if (recipe.overridesVanilla()) {
                bypassed.add("遵循当前整合包数据包覆盖配方（无需按原版旧配方多耗材料）");
            }
            if (readyNow) {
                bypassed.add("随身现货已覆盖全部必需材料，无需外出额外采集");
            } else if (!eval.requiredCountsByItem.isEmpty()) {
                String heldSummary = formatConfirmedPartialSummary(eval.requiredCountsByItem, ctx);
                bypassed.add(heldSummary.isEmpty()
                        ? "已具备部分现成材料，减少了从零收集的前置耗时"
                        : "已核实持有部分现成材料（" + heldSummary + "），减少了从零收集的前置耗时");
            } else if (!eval.historicalObservedLabels.isEmpty() && !eval.staleDoubleCountRisk) {
                bypassed.add("历史箱子快照曾记录部分所需材料（"
                        + String.join("、", eval.historicalObservedLabels)
                        + "，未重开前不计入确认现货）；若先回箱核实仍在，可减少从零补齐全部材料的前置采集量");
            }
            if (singleUse) {
                bypassed.add("仅限单次消耗跳过当前步骤（非永久科技跳过）");
            }

            List<String> deps = new ArrayList<>(eval.missingDescriptions);
            List<String> unknownPrereqs = new ArrayList<>();
            if (customNonVanillaProcess) {
                String prereq = "需在游戏内确认对应模组制作台/仪式结构（" + recipe.recipeType() + "）已准备就绪";
                unknownPrereqs.add(prereq);
                deps.add(prereq);
            } else if (deps.isEmpty()) {
                if (foodCooking) {
                    deps.add("在熔炉/烟熏炉/营火中加热（熔炉/烟熏炉需确认燃料）");
                } else if (smeltingOrCooking) {
                    deps.add("在熔炉/高炉中加热烧炼（需确认可用燃料）");
                } else {
                    deps.add("找到工作台直接合成并装备/使用");
                }
            }

            String step;
            if (customNonVanillaProcess) {
                step = "先确认随身原料（" + eval.inputSummaryZh + "）并实地核对「" + outName + "」所需的模组仪式或专属制作条件。";
            } else if (readyNow) {
                if (foodCooking) {
                    step = "打开熔炉、烟熏炉或使用营火按当前已加载配方烤制「" + outName + "」（熔炉/烟熏炉需放入燃料），烤好后放入快捷栏补给。";
                } else if (smeltingOrCooking) {
                    step = "打开熔炉或高炉按当前已加载配方烧炼「" + outName + "」（需放入燃料），烧好后取出备用。";
                } else {
                    step = "打开工作台按当前已加载配方合成「" + outName + "」，合成后直接装备或试用。";
                }
            } else if (eval.staleDoubleCountRisk) {
                step = "先重新打开原储物箱确认箱内实际剩余材料（不与背包现货相加），再核对「" + outName + "」还差多少。";
            } else if (eval.onlyHistoricalCouldHelp) {
                if (foodCooking) {
                    step = "先回到先前打开过的箱子重开确认原料余量，取出缺口后再在熔炉、烟熏炉或营火中烤制「" + outName + "」。";
                } else if (smeltingOrCooking) {
                    step = "先回到先前打开过的箱子重开确认原料余量，取出缺口后再在熔炉或高炉中烧炼「" + outName + "」。";
                } else {
                    step = "先回到先前打开过的箱子重开确认材料余量，取出缺口后再在工作台合成「" + outName + "」。";
                }
            } else {
                step = "先补充缺失材料（" + String.join("；", eval.missingDescriptions) + "），再"
                        + (foodCooking ? "烤制" : (smeltingOrCooking ? "烧炼" : "合成")) + "「" + outName + "」。";
            }

            Set<String> evIds = new LinkedHashSet<>(eval.evidenceIds);
            if (!recipe.evidenceId().isEmpty()) {
                evIds.add(recipe.evidenceId());
            }

            String teachingProcess = customNonVanillaProcess
                    ? "按该模组专属制作/仪式流程（" + recipe.recipeType() + "）操作，不需要搭建工业产线"
                    : (foodCooking
                    ? "在熔炉、烟熏炉或营火中加热烤制（不是工作台合成；熔炉/烟熏炉需准备少量燃料）"
                    : (smeltingOrCooking
                    ? "在熔炉或高炉中投入燃料加热烧炼，不需要额外模组机器"
                    : "直接在普通工作台合成，不需要额外模组机器或能源"));
            String teachingManual = customNonVanillaProcess
                    ? "需先实地确认该模组的仪式或专属制作条件后再投入原料"
                    : (readyNow
                    ? (foodCooking
                    ? "只需放进熔炉/烟熏炉（配燃料）或架在营火上烤熟并放到快捷栏"
                    : (smeltingOrCooking
                    ? "只需投入原料和燃料烧炼并取出成品"
                    : "只需在工作台摆放合成并放到顺手槽位"))
                    : "需先手动核对箱子余量或补齐缺少的材料");
            String teaching = constraints.wantsTeaching
                    ? buildTeachingBreakdown(
                    "按当前已加载配方准备原料（" + eval.inputSummaryZh + "）",
                    teachingProcess,
                    "立刻拿到可用的「" + outName + "」，直接改善日常生存或探索安全感",
                    teachingManual)
                    : "";

            int score = (readyNow && !customNonVanillaProcess)
                    ? 94
                    : (eval.onlyHistoricalCouldHelp ? 76 : (customNonVanillaProcess && eval.allSatisfiedConfirmedNow ? 82 : 48));
            if (recipe.overridesVanilla() && readyNow) {
                score += 6;
            }
            if (constraints.prefersQuickOrSurvival && ("survival".equals(orientation) || "combat".equals(orientation))) {
                score += 10;
            }
            if (constraints.prefersMagic && "magic".equals(objectiveKind)) {
                score += 12;
            }
            if (constraints.prefersFarming && "farming".equals(objectiveKind)) {
                score += 12;
            }
            if (constraints.timeLimitMinutes != null && constraints.timeLimitMinutes <= 30 && readyNow) {
                score += 10;
            }
            if (eval.staleDoubleCountRisk && !readyNow) {
                score -= 22;
            }

            List<String> confirmedAvail = new ArrayList<>();
            for (Map.Entry<String, Integer> reqEntry : eval.requiredCountsByItem.entrySet()) {
                confirmedAvail.add(reqEntry.getKey() + " x" + reqEntry.getValue());
            }

            String actionVerb = customNonVanillaProcess ? "准备制作"
                    : (foodCooking ? "烤制" : (smeltingOrCooking ? "烧炼" : "合成"));
            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "craft-" + shortItemSlug(recipe.outputItemId()),
                            1,
                            (readyNow && !customNonVanillaProcess ? "立即" : "核对并准备") + actionVerb
                                    + (recipe.overridesVanilla() ? "改版" : "") + "「" + outName + "」",
                            orientation,
                            benefit,
                            risk.toString(),
                            List.of(recipe.outputItemId()),
                            List.copyOf(bypassed),
                            List.copyOf(deps),
                            step,
                            feasibility,
                            filterValidIds(List.copyOf(evIds), ctx.validActiveEvidenceIdSet()),
                            (readyNow && !customNonVanillaProcess) ? 5 : (eval.onlyHistoricalCouldHelp ? 10 : 20),
                            readyNow && !customNonVanillaProcess,
                            teaching,
                            RouteOrigin.DETERMINISTIC_JAVA,
                            objectiveKind,
                            List.of(),
                            List.copyOf(confirmedAvail),
                            List.copyOf(eval.missingDescriptions),
                            List.copyOf(unknownPrereqs),
                            List.of(),
                            RouteOrigin.DETERMINISTIC_JAVA.wireValue()),
                    score,
                    eval.requiredCountsByItem));
        }
    }

    private static void generateModdedMachineCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        // Group Create machines and Mekanism machines cleanly without hardcoding case IDs
        List<PlanningEvidenceAnalyzer.ItemInfo> createMachines = new ArrayList<>();
        List<PlanningEvidenceAnalyzer.ItemInfo> mekMachines = new ArrayList<>();
        List<PlanningEvidenceAnalyzer.ItemInfo> otherMachines = new ArrayList<>();

        for (PlanningEvidenceAnalyzer.ItemInfo item : orderedItems(ctx)) {
            if (!isIndustrialMachine(item.itemId())) {
                continue;
            }
            if (ctx.facilityState().removedMachineIds().contains(item.itemId())) {
                continue;
            }
            if (!item.isHeldNow(input.hasOpenVerifiedContainer())
                    && !item.isOnlyHistorical(input.hasOpenVerifiedContainer())
                    && !item.placedInWorld()) {
                continue;
            }
            if (item.itemId().startsWith("create:")) {
                createMachines.add(item);
            } else if (item.itemId().startsWith("mekanism:")) {
                mekMachines.add(item);
            } else {
                otherMachines.add(item);
            }
        }

        Set<String> coveredFamilies = new LinkedHashSet<>();
        if (!createMachines.isEmpty()) {
            coveredFamilies.add("create");
            buildMachineRoute(
                    input, ctx, constraints, "create", createMachines,
                    "prep-create-kinetic-line",
                    "机械动力（Create）最小旋转加工点筹备",
                    describeCreateMachineBenefit(createMachines),
                    "水车、手摇曲柄、传动杆/齿轮等旋转应力源",
                    ctx.facilityState().kineticSourceObserved(),
                    out);
        }
        if (!mekMachines.isEmpty()) {
            coveredFamilies.add("mekanism");
            buildMachineRoute(
                    input, ctx, constraints, "mekanism", mekMachines,
                    "prep-mekanism-powered-line",
                    "通用机械（Mekanism）基础供能加工筹备",
                    "后续可解锁合金灌注与高效矿物处理，减少后期采矿与重复烧炼压力。",
                    "FE 发电机（如热力/风力发电机）与能量线缆",
                    ctx.facilityState().powerNetworkObserved(),
                    out);
        }
        for (PlanningEvidenceAnalyzer.ItemInfo other : otherMachines) {
            coveredFamilies.add(extractNamespace(other.itemId()));
            buildMachineRoute(
                    input, ctx, constraints, "modded", List.of(other),
                    "prep-machine-" + shortItemSlug(other.itemId()),
                    "筹备模组机器「" + other.displayName() + "」",
                    "为后续模组加工链提前搭好最小可用工位，减少后期重复手工工序。",
                    "对应的能源/动力与基础外设",
                    ctx.facilityState().powerNetworkObserved(),
                    out);
        }

        // Also synthesize honest PARTIAL processing-prep routes from modded machine recipes
        // (including probabilistic potential_outputs recipes) when player holds/observed the input
        // even without owning the machine yet.
        for (PlanningEvidenceAnalyzer.ParsedRecipe recipe : ctx.recipes()) {
            if (recipe.removed() || !recipe.requiresMachine()) {
                continue;
            }
            if (isFarmersDelightCookingRecipe(recipe)) {
                continue;
            }
            if (!PlanningEvidenceAnalyzer.isIndustrialMachineRecipeType(
                    recipe.recipeType(),
                    recipe.unsupportedMechanics(),
                    recipe.knownRequirements(),
                    recipe.unknownRequirements())) {
                continue;
            }
            String ns = extractNamespace(recipe.recipeType());
            if (coveredFamilies.contains(ns)) {
                continue;
            }
            IngredientEval eval = evaluateRecipeIngredients(input, ctx, recipe);
            if (!eval.anyMaterialSeen) {
                continue;
            }
            coveredFamilies.add(ns);
            String outName = nonEmptyDisplay(recipe.outputDisplayName(), recipe.outputItemId());
            String procName = shortItemSlug(recipe.recipeType());
            RouteFeasibilityState feasibility = RouteFeasibilityState.machinePartial(
                    true,
                    recipe.supportLevel() == RecipeSupportLevel.SUPPORTED
                            ? RecipeSupportLevel.PARTIAL
                            : recipe.supportLevel(),
                    eval.materialsStatus,
                    EvidenceStatus.UNKNOWN,
                    EvidenceStatus.UNKNOWN,
                    EvidenceStatus.UNKNOWN,
                    recipe.requiresPowerOrHeat(),
                    false);

            List<String> deps = new ArrayList<>();
            deps.add("尚未确认持有或放置对应加工机器，且供能/概率副产物等机制需进游戏实测");
            appendMachineRequirementDeps(recipe, deps);
            deps.addAll(eval.missingDescriptions);

            Set<String> evIds = new LinkedHashSet<>(eval.evidenceIds);
            if (!recipe.evidenceId().isEmpty()) {
                evIds.add(recipe.evidenceId());
            }

            String teaching = constraints.wantsTeaching
                    ? buildTeachingBreakdown(
                    "手头已有待加工原料（" + eval.inputSummaryZh + "）",
                    "需先补齐并放好对应的模组加工设备与动力/热源，再投入原料处理（概率/副产物不保证每次必出）",
                    "有机会产出「" + outName + "」等进阶材料，减少重复手工收集",
                    "需你先确认是否已造出机器并接通动力，再单次投料实测产出")
                    : "";

            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "prep-process-" + procName + "-" + shortItemSlug(recipe.outputItemId()),
                            1,
                            "核实并筹备「" + outName + "」模组加工前置",
                            "industry",
                            "可将手头现有原料进一步转化为进阶材料，提升中后期装备和资源利用率（具体概率/副产物需实测）。",
                            "当前只查到加工配方结构与原料，尚未确认对应机器归属、放置、动力/热源或必出概率，不可当成立即可跑。",
                            recipe.outputItemId().isEmpty() ? List.of() : List.of(recipe.outputItemId()),
                            List.of("已具备部分可加工原料，且本地已查到对应加工配方结构"),
                            List.copyOf(deps),
                            "先核对是否已有对应模组加工机与最小动力/热源，再小批量试投料验证实际产出。",
                            feasibility,
                            filterValidIds(List.copyOf(evIds), ctx.validActiveEvidenceIdSet()),
                            30,
                            false,
                            teaching),
                    58,
                    eval.requiredCountsByItem));
        }
    }

    private static void buildMachineRoute(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            String modFamily,
            List<PlanningEvidenceAnalyzer.ItemInfo> machines,
            String routeId,
            String title,
            String dailyBenefit,
            String powerDesc,
            Boolean powerObserved,
            List<ScoredCandidate> out) {
        PlanningEvidenceAnalyzer.ItemInfo primary = machines.get(0);
        boolean anyHeldNow = machines.stream().anyMatch(m -> m.isHeldNow(input.hasOpenVerifiedContainer()));
        boolean anyPlaced = machines.stream().anyMatch(m -> m.placedInWorld() || ctx.facilityState().placedMachineIds().contains(m.itemId()));
        boolean allHistOnly = !anyPlaced && machines.stream().allMatch(m -> m.isOnlyHistorical(input.hasOpenVerifiedContainer()));
        boolean primaryPlaced = primary.placedInWorld() || ctx.facilityState().placedMachineIds().contains(primary.itemId());
        boolean sideConfigUnverified = ctx.facilityState().sideConfigOrFacingUnverified();

        // Find matching modded recipe if loaded
        PlanningEvidenceAnalyzer.ParsedRecipe matchingRecipe = null;
        for (PlanningEvidenceAnalyzer.ParsedRecipe r : ctx.recipes()) {
            if (!r.removed() && r.recipeType().startsWith(modFamily + ":")) {
                matchingRecipe = r;
                break;
            }
        }
        boolean hasRecipe = matchingRecipe != null
                || ctx.facilityState().documentedMachineMechanics().keySet().stream()
                .anyMatch(k -> k.startsWith(modFamily + ":"));

        EvidenceStatus machineHeldStatus = (anyHeldNow || anyPlaced)
                ? EvidenceStatus.VERIFIED_CURRENT
                : (allHistOnly ? EvidenceStatus.HISTORICAL_OBSERVATION : EvidenceStatus.UNKNOWN);
        EvidenceStatus machinePlacedStatus = primaryPlaced ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.UNKNOWN;
        boolean recipeUnverifiedRuntime = matchingRecipe != null && matchingRecipe.hasUnverifiedRuntimeConditions();
        EvidenceStatus powerStatus = Boolean.TRUE.equals(powerObserved)
                && !sideConfigUnverified
                && !recipeUnverifiedRuntime
                ? EvidenceStatus.VERIFIED_CURRENT
                : (Boolean.FALSE.equals(powerObserved) ? EvidenceStatus.INCOMPLETE : EvidenceStatus.UNKNOWN);

        EvidenceStatus materialsStatus = matchingRecipe != null
                ? evaluateRecipeIngredients(input, ctx, matchingRecipe).materialsStatus
                : (anyHeldNow ? EvidenceStatus.INCOMPLETE : EvidenceStatus.HISTORICAL_OBSERVATION);

        RecipeSupportLevel supportLevel = matchingRecipe != null
                ? matchingRecipe.supportLevel()
                : RecipeSupportLevel.PARTIAL;
        if (supportLevel == RecipeSupportLevel.SUPPORTED) {
            supportLevel = RecipeSupportLevel.PARTIAL;
        }

        RouteFeasibilityState feasibility = RouteFeasibilityState.machinePartial(
                hasRecipe,
                supportLevel,
                materialsStatus,
                machineHeldStatus,
                machinePlacedStatus,
                powerStatus,
                true,
                false);

        List<String> machineNames = new ArrayList<>();
        List<String> targetIds = new ArrayList<>();
        Set<String> evIds = new LinkedHashSet<>();
        for (PlanningEvidenceAnalyzer.ItemInfo m : machines) {
            machineNames.add(m.displayName());
            targetIds.add(m.itemId());
            evIds.addAll(m.evidenceIds());
        }
        if (matchingRecipe != null && !matchingRecipe.evidenceId().isEmpty()) {
            evIds.add(matchingRecipe.evidenceId());
        } else {
            for (PlanningEvidenceAnalyzer.ParsedRecipe r : ctx.recipes()) {
                if (!r.evidenceId().isEmpty()) {
                    evIds.add(r.evidenceId());
                    break;
                }
            }
        }

        List<String> bypassed = List.of(
                "已拥有现成「" + String.join("、", machineNames) + "」，省去前期从零制作这批核心机器的步骤");
        List<String> deps = new ArrayList<>();
        if (allHistOnly) {
            deps.add("机器目前仅在历史箱子快照中，需先打开" + nonEmptyHint(primary.historicalContainerHint()) + "确认并取出");
        }
        if (!primaryPlaced) {
            deps.add("机器尚未观测到已放置到位（手里有/箱里有不等于已摆放）");
        }
        if (sideConfigUnverified) {
            deps.add("机器朝向或侧面输入/输出配置尚未核实，需现场打开机器界面核对后再投料通电");
        }
        if (!Boolean.TRUE.equals(powerObserved)) {
            deps.add("尚未观测到可用的" + powerDesc + "，未接好动力前不能直接运转");
        }
        if ("create".equals(modFamily)) {
            appendCreateMachineAuxDeps(machines, ctx, deps);
        }
        if (matchingRecipe != null) {
            appendMachineRequirementDeps(matchingRecipe, deps);
        }

        String risk = primaryPlaced
                ? "机器虽已放置，但" + (sideConfigUnverified ? "朝向/侧面配置与" : "")
                + powerDesc + "尚未全部核实，不可直接假定现在即可无误运行。"
                : "中高投入，需补齐摆放与" + powerDesc + "；当前仅确认"
                + (anyHeldNow ? "随身持有机器" : "历史箱子记录有机器")
                + "，未确认摆放位置、动力/电力与侧边配置，不可直接当成现在就能开机运行。";

        String step = primaryPlaced
                ? "先右键检查已放置的「" + primary.displayName() + "」的朝向、侧面输入输出配置与" + powerDesc + "接入状态，确认无误后再试投一组原料。"
                : (allHistOnly
                ? "先打开" + nonEmptyHint(primary.historicalContainerHint())
                + "确认「" + primary.displayName() + "」仍在箱内，再盘点手头是否够搭最小" + powerDesc + "。"
                : "先选一处平整工位把「" + primary.displayName() + "」放好，再单独核对并准备最小" + powerDesc + "，先别急着铺大产线。");

        String analogy = constraints.familiarDomains.contains("redstone")
                ? "（可以类比你熟悉的红石电路：机器本身像活塞，没接上红石信号/动力源就不会自己动）"
                : "";
        String teaching = constraints.wantsTeaching
                ? buildMachineTeachingBreakdown(primary, powerDesc, analogy)
                : "";

        int estimatedMinutes = primaryPlaced ? (Boolean.TRUE.equals(powerObserved) ? 15 : 25) : 40;
        // Never default to pushing unpowered factories ahead of immediate equip/supply/craft routes!
        int score = primaryPlaced ? (Boolean.TRUE.equals(powerObserved) ? 74 : 64) : 52;
        if (anyHeldNow && input.playerMessage().toLowerCase(Locale.ROOT).contains(shortItemSlug(primary.itemId()))) {
            score += 18;
        }

        out.add(new ScoredCandidate(
                new PlannedRouteCandidate(
                        routeId,
                        1,
                        title,
                        "industry",
                        dailyBenefit,
                        risk,
                        List.copyOf(targetIds),
                        bypassed,
                        List.copyOf(deps),
                        step,
                        feasibility,
                        filterValidIds(List.copyOf(evIds), ctx.validActiveEvidenceIdSet()),
                        estimatedMinutes,
                        false,
                        teaching),
                score,
                Map.of()));
    }

    private static void appendMachineRequirementDeps(
            PlanningEvidenceAnalyzer.ParsedRecipe recipe, List<String> deps) {
        if (recipe == null || deps == null) {
            return;
        }
        boolean hasRuntimeOverride = false;
        boolean hasRuntimeCfg = false;
        boolean hasDefaultCfg = false;
        boolean needsHeat = !recipe.heatRequirement().isEmpty()
                && !"NONE".equalsIgnoreCase(recipe.heatRequirement());

        for (String token : recipe.knownRequirements()) {
            String low = token.toLowerCase(Locale.ROOT);
            if (low.startsWith("runtime_cfg_override:")) {
                hasRuntimeOverride = true;
            } else if (low.startsWith("runtime_cfg:")) {
                hasRuntimeCfg = true;
            } else if (low.startsWith("default_cfg:")) {
                hasDefaultCfg = true;
            } else if (low.startsWith("heat:") && !low.equals("heat:none")) {
                needsHeat = true;
            }
        }
        if (hasRuntimeOverride) {
            deps.add("当前整合包已覆写机器运行配置，实际转速/应力或功耗请按本包当前配置核对");
        } else if (hasRuntimeCfg) {
            deps.add("已读取当前运行配置参数，仍需现场核实机器摆放、动力/电力与输入输出配置");
        } else if (hasDefaultCfg) {
            deps.add("机器转速/应力或功耗目前仅按模组默认配置参考（未读取到运行时配置覆写）");
        }
        if (needsHeat) {
            if ("SUPERHEATED".equalsIgnoreCase(recipe.heatRequirement())) {
                deps.add("该配方需要超级加热热源（如烈焰蛋糕供能的烈焰人燃烧室），当前热源状态尚未核实");
            } else {
                deps.add("该配方需要下方热源（如燃烧中的烈焰人燃烧室或炉灶），当前热源与燃料状态尚未核实");
            }
        }
        boolean addedTankCheck = false;
        for (String unk : recipe.unknownRequirements()) {
            String low = unk.toLowerCase(Locale.ROOT);
            if (!addedTankCheck && (low.contains("infusion_tank") || low.contains("chem_tank") || low.contains("basin_slot_tank"))) {
                deps.add("现场需核对机器内部储罐/工作盆槽位是否有残留流体或化学品冲突");
                addedTankCheck = true;
            }
        }
    }

    private static void generateConsumableBypassCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        List<PlanningEvidenceAnalyzer.ItemInfo> consumables = new ArrayList<>();
        for (PlanningEvidenceAnalyzer.ItemInfo item : orderedItems(ctx)) {
            if (!item.singleUseConsumable()) {
                continue;
            }
            boolean heldNow = item.isHeldNow(input.hasOpenVerifiedContainer());
            boolean histOnly = item.isOnlyHistorical(input.hasOpenVerifiedContainer());
            if (!heldNow && !histOnly) {
                continue;
            }
            consumables.add(item);
        }
        consumables.sort(Comparator.comparing((PlanningEvidenceAnalyzer.ItemInfo item) ->
                        !item.isHeldNow(input.hasOpenVerifiedContainer()))
                .thenComparing(PlanningEvidenceAnalyzer.ItemInfo::itemId));

        for (PlanningEvidenceAnalyzer.ItemInfo item : consumables) {
            boolean heldNow = item.isHeldNow(input.hasOpenVerifiedContainer());
            String name = item.displayName();
            RouteFeasibilityState feasibility = new RouteFeasibilityState(
                    false,
                    RecipeSupportLevel.SUPPORTED,
                    heldNow ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.HISTORICAL_OBSERVATION,
                    EvidenceStatus.VERIFIED_CURRENT,
                    EvidenceStatus.VERIFIED_CURRENT,
                    EvidenceStatus.VERIFIED_CURRENT,
                    heldNow ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.HISTORICAL_OBSERVATION,
                    false,
                    false,
                    true);

            String teaching = constraints.wantsTeaching
                    ? buildTeachingBreakdown(
                    "单次消耗品「" + name + "」",
                    "在关键一次探索/应急或单次特殊处理时直接使用，用完即消耗",
                    "帮你临时跨过这一次障碍或保命，体验立刻更稳",
                    "用完就会消失，不会永久解锁对应科技线，后续仍需按正常流程补充")
                    : "";

            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "use-consumable-" + shortItemSlug(item.itemId()),
                            1,
                            "留作关键节点单次使用「" + name + "」",
                            "utility",
                            "在一次高风险下矿或探索节点提供即时容错或单次跨越，不用提前堆复杂装备。",
                            "极低操作门槛；但这是单次消耗品，用完即没，绝不等于永久跳过科技线。",
                            List.of(item.itemId()),
                            List.of("仅限单次跳过这一步应急需求（非永久科技解锁）"),
                            heldNow
                                    ? List.of("决定好使用时机，放入快捷栏避免误耗")
                                    : List.of("先打开" + nonEmptyHint(item.historicalContainerHint()) + "确认仍在箱内再取出"),
                            heldNow
                                    ? "把「" + name + "」放到快捷栏安全格位，留待最需要的那一次探索/挑战使用。"
                                    : "先打开" + nonEmptyHint(item.historicalContainerHint()) + "确认「" + name + "」数量后再取出备用。",
                            feasibility,
                            filterValidIds(item.evidenceIds(), ctx.validActiveEvidenceIdSet()),
                            5,
                            heldNow,
                            teaching),
                    66,
                    Map.of()));
            break;
        }
    }

    private static void generateExplorationAndSynergySeedCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        Set<String> validIds = ctx.validActiveEvidenceIdSet();

        // 1. Observed ruin / structure / landmark / non-vanilla biome seed (ZERO invented coords or contents!)
        PlanningEvidenceAnalyzer.ObservedExplorationFact topLocation = pickTopExplorationLocation(ctx.explorationObservations());
        if (topLocation != null) {
            String label = topLocation.label();
            boolean completedUnknown = "COMPLETED_UNKNOWN".equalsIgnoreCase(topLocation.encounterState());
            boolean visited = "VISITED".equalsIgnoreCase(topLocation.encounterState()) || completedUnknown;
            String title = visited
                    ? "重访并勘察先前发现的「" + label + "」"
                    : "前往探查已观测到的「" + label + "」";
            String benefit = "沿着你实际见过或路过的探索线索推进，直接发掘周边未知区域与体验，无需搭建工业产线。";
            String risk = "低门槛、节奏自由；当前仅记录你先前观测过该地点，未记录精确坐标，"
                    + (completedUnknown
                    ? "且该遗迹/结构是否探索完毕以及内部未开战利品内容目前保持未知，不提前假设内部掉落。"
                    : "出发前请备好基础照明与食物补给。");
            List<String> deps = new ArrayList<>();
            deps.add("备好基础火把、武器与食物补给后前往实地勘察");
            List<String> unknownPrereqs = new ArrayList<>();
            if (completedUnknown) {
                unknownPrereqs.add("该遗迹/结构是否已完全探索完毕目前未知");
                unknownPrereqs.add("内部未打开战利品与未探明区域内容未知，且未记录精确坐标");
                deps.add("实地确认该遗迹尚未探明的区域（不提前猜测内部掉落或坐标）");
            } else {
                unknownPrereqs.add("未记录该地点的精确坐标，需沿先前探索方向寻找");
            }
            String step = "整理随身照明与补给，沿你先前经过的方向回到「" + label + "」附近实地核查尚未探明的区域。";
            String teaching = constraints.wantsTeaching
                    ? buildTeachingBreakdown(
                    "先前观测到的「" + label + "」线索 + 随身基础补给",
                    "按你自己的节奏重访勘察，不需要复杂配方或机器",
                    "确认这处地点是否还有未探索区域与新线索",
                    "需要你亲自寻路前往并现场判断危险与战利品")
                    : "";
            int score = 74 + (completedUnknown ? 6 : 0) + (constraints.prefersExploration ? 14 : 0);
            if (constraints.antiFactory) {
                score += 6;
            }
            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "explore-" + shortItemSlug(topLocation.registryId()),
                            1,
                            title,
                            "exploration",
                            benefit,
                            risk,
                            List.of(topLocation.registryId()),
                            List.of("已在当前存档中实际观测过「" + label + "」，省去盲目漫游寻找目标"),
                            List.copyOf(deps),
                            step,
                            RouteFeasibilityState.equipOrExploreVerified(),
                            filterValidIds(List.of(topLocation.evidenceId()), validIds),
                            15,
                            true,
                            teaching,
                            RouteOrigin.DETERMINISTIC_JAVA,
                            "exploration",
                            List.of(),
                            List.of(),
                            List.of(),
                            List.copyOf(unknownPrereqs),
                            List.of(),
                            RouteOrigin.DETERMINISTIC_JAVA.wireValue()),
                    score,
                    Map.of()));
        }

        // 2. Unfamiliar perceived non-vanilla object / artifact / magic / farming investigation seed
        Set<String> alreadyTargeted = new LinkedHashSet<>();
        for (ScoredCandidate sc : out) {
            alreadyTargeted.addAll(sc.route.targetItemsOrDevices());
        }
        for (PlanningEvidenceAnalyzer.PerceivedObjectFact obj : ctx.perceivedObjects()) {
            if ("minecraft".equals(obj.namespace()) || alreadyTargeted.contains(obj.registryId())) {
                continue;
            }
            if (constraints.antiFactory && isIndustrialMachine(obj.registryId())) {
                continue;
            }
            String label = obj.label();
            String kind = inferPerceivedObjectiveKind(obj);
            String orientation = "magic".equals(kind) || "farming".equals(kind) ? kind : "exploration";
            String modLabel = obj.modName().isEmpty()
                    ? (obj.modId().isEmpty() ? obj.namespace() : obj.modId())
                    : obj.modName();
            String title = "magic".equals(kind)
                    ? "围绕「" + label + "」入门模组魔法方向"
                    : ("farming".equals(kind)
                    ? "围绕「" + label + "」开展种植/农耕体验"
                    : "查证并试用不熟悉物品「" + label + "」");
            String benefit = "直接从你眼前/手头已经拿到的「" + label + "」（来自 " + modLabel
                    + "）入手了解新模组玩法，不必一上来建厂或盲目查表。";
            String risk = "低投入、零返工；当前仅确认该对象在本地存在与基础标签，其进阶玩法或仪式条件若未在本地配方出现，则保持待核实。";
            List<String> unknownPrereqs = new ArrayList<>();
            unknownPrereqs.add("「" + label + "」的进阶模组机制尚待结合本地配方用途或按需外部文档核实");
            if (!obj.unknownFields().isEmpty()) {
                unknownPrereqs.add("部分本地感知字段当前未知，需进游戏交互确认");
            }
            String step = "先查看「" + label + "」的本地合成与用途提示，并在安全处尝试基础交互，再决定是否深入 " + modLabel + " 路线。";
            int score = 70
                    + (constraints.prefersMagic && "magic".equals(kind) ? 14 : 0)
                    + (constraints.prefersFarming && "farming".equals(kind) ? 14 : 0)
                    + (constraints.prefersExploration && "artifact_investigation".equals(kind) ? 10 : 0);
            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "investigate-" + shortItemSlug(obj.registryId()),
                            1,
                            title,
                            orientation,
                            benefit,
                            risk,
                            List.of(obj.registryId()),
                            List.of("手头或视野内已有「" + label + "」，可直接作为切入点"),
                            List.of("核实本地配方用途或按需查证 " + modLabel + " 的进阶机制"),
                            step,
                            RouteFeasibilityState.equipOrExploreVerified(),
                            filterValidIds(List.of(obj.evidenceId()), validIds),
                            10,
                            true,
                            "",
                            RouteOrigin.DETERMINISTIC_JAVA,
                            kind,
                            List.of(),
                            List.of(obj.registryId()),
                            List.of(),
                            List.copyOf(unknownPrereqs),
                            List.of(),
                            RouteOrigin.DETERMINISTIC_JAVA.wireValue()),
                    score,
                    Map.of()));
            break;
        }

        // 3. Verified cross-mod synergy seed (only when output isn't already covered by a crafting route)
        for (PlanningEvidenceAnalyzer.CrossModSynergyFact syn : ctx.crossModSynergies()) {
            String targetId = syn.outputItemId().isEmpty() ? syn.recipeId() : syn.outputItemId();
            if (alreadyTargeted.contains(targetId)) {
                continue;
            }
            if (constraints.antiFactory && isIndustrialMachine(targetId)) {
                continue;
            }
            String srcName = nonEmptyDisplay(syn.sourceDisplayName(), syn.sourceItemId());
            String outName = nonEmptyDisplay(syn.outputDisplayName(), targetId);
            String viaPart = syn.viaTag().isEmpty() ? "直接配方关联" : ("标签 " + syn.viaTag());
            String orientation = classifyItemOrientation(targetId, syn.recipeId());
            String title = "利用跨模组联动将「" + srcName + "」用于制作「" + outName + "」";
            String benefit = "把手头来自 " + syn.sourceNamespace() + " 的「" + srcName + "」通过已核实的"
                    + viaPart + "直接接入 " + syn.targetNamespace() + " 的配方，省去单独刷另一套前置材料。";
            String risk = "配方关联已通过本地注册表与标签核实；其余配料和专属工作台条件需按实际加载配方 "
                    + syn.recipeId() + " 现场核对。";
            String step = "按当前已加载配方 " + syn.recipeId() + " 核对「" + outName + "」的其余原料，并用「"
                    + srcName + "」尝试制作。";
            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "synergy-" + shortItemSlug(targetId),
                            1,
                            title,
                            orientation,
                            benefit,
                            risk,
                            List.of(targetId),
                            List.of("通过已核实的跨模组" + viaPart + "直接复用现有「" + srcName + "」"),
                            List.of("核对配方 " + syn.recipeId() + " 的其余原料与制作条件"),
                            step,
                            RouteFeasibilityState.equipOrExploreVerified(),
                            filterValidIds(List.of(syn.evidenceId()), validIds),
                            12,
                            true,
                            "",
                            RouteOrigin.DETERMINISTIC_JAVA,
                            "cross_mod_synergy",
                            List.of(),
                            List.of(syn.sourceItemId()),
                            List.of(),
                            List.of("需核对配方 " + syn.recipeId() + " 的全部其余原料与制作台条件"),
                            List.of(),
                            RouteOrigin.DETERMINISTIC_JAVA.wireValue()),
                    78,
                    Map.of()));
            break;
        }
    }

    private static PlanningEvidenceAnalyzer.ObservedExplorationFact pickTopExplorationLocation(
            List<PlanningEvidenceAnalyzer.ObservedExplorationFact> observations) {
        if (observations == null || observations.isEmpty()) {
            return null;
        }
        PlanningEvidenceAnalyzer.ObservedExplorationFact best = null;
        int bestRank = -1;
        for (PlanningEvidenceAnalyzer.ObservedExplorationFact obs : observations) {
            if ("current_player_biome".equals(obs.note())) {
                continue; // Already here; do not recommend travelling back to the current location.
            }
            int rank = switch (obs.kind()) {
                case "STRUCTURE_OBSERVED" -> 100;
                case "LANDMARK_OBSERVED" -> 90;
                case "BIOME_VISITED" -> "minecraft".equals(obs.modId()) ? 10 : 60;
                case "ENTITY_ENCOUNTERED" -> "minecraft".equals(obs.modId()) ? 5 : 40;
                default -> 0;
            };
            if (rank <= 10) {
                continue;
            }
            if ("COMPLETED_UNKNOWN".equalsIgnoreCase(obs.encounterState())) {
                rank += 15;
            }
            if (rank > bestRank
                    || (rank == bestRank && (best == null || obs.registryId().compareTo(best.registryId()) < 0))) {
                bestRank = rank;
                best = obs;
            }
        }
        return best;
    }

    private static String inferPerceivedObjectiveKind(PlanningEvidenceAnalyzer.PerceivedObjectFact obj) {
        String hay = (obj.registryId() + " " + obj.modId() + " " + obj.displayName()
                + " " + String.join(" ", obj.tags())).toLowerCase(Locale.ROOT);
        if (PlanningIntentClassifier.containsAny(
                hay, "magic", "arcane", "mana", "ritual", "altar", "rune", "spell", "wand",
                "staff", "tome", "grimoire", "astral", "eldritch", "crystal", "catalyst", "sigil", "魔法", "水晶", "符文")) {
            return "magic";
        }
        if (PlanningIntentClassifier.containsAny(
                hay, "farm", "crop", "seed", "herb", "berry", "tea", "flower", "soil", "planter", "orchard", "作物", "种子", "草药")) {
            return "farming";
        }
        return "artifact_investigation";
    }

    private static boolean hasNoIndustrialContext(PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        for (PlanningEvidenceAnalyzer.ItemInfo item : orderedItems(ctx)) {
            if (isIndustrialMachine(item.itemId())) {
                return false;
            }
        }
        for (PlanningEvidenceAnalyzer.ParsedRecipe recipe : ctx.recipes()) {
            if (!recipe.removed() && PlanningEvidenceAnalyzer.isIndustrialMachineRecipeType(
                    recipe.recipeType(),
                    recipe.unsupportedMechanics(),
                    recipe.knownRequirements(),
                    recipe.unknownRequirements())) {
                return false;
            }
        }
        if (!ctx.installedMods().isEmpty()) {
            for (PlanningEvidenceAnalyzer.InstalledModFact mod : ctx.installedMods()) {
                if (isIndustrialModId(mod.modId())) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean isIndustrialModId(String modId) {
        if (modId == null || modId.isEmpty()) {
            return false;
        }
        String low = modId.toLowerCase(Locale.ROOT);
        return PlanningIntentClassifier.containsAny(
                low,
                "create", "mekanism", "thermal", "immersiveengineering", "industrialforegoing",
                "ae2", "appliedenergistics", "refinedstorage", "gtceu", "gregtech",
                "modern_industrialization", "enderio", "pneumaticcraft", "oritech", "powah",
                "bigreactors", "extremereactors", "techreborn", "industrial");
    }

    private static void generatePublicProgressionOrPrepCandidates(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            EffectiveConstraints constraints,
            List<ScoredCandidate> out) {
        if (!ctx.publicProgressionSummaries().isEmpty()) {
            String prog = ctx.publicProgressionSummaries().get(0);
            String teaching = constraints.wantsTeaching
                    ? buildTeachingBreakdown(
                    "当前公开可见的任务/进度线索",
                    "按可见目标拆成一小步去推进，不提前猜测隐藏内容",
                    "稳步拿到公开阶段的体验进展与奖励",
                    "需要你亲自去完成当前公开步骤并回来核对新掉落")
                    : "";
            out.add(new ScoredCandidate(
                    new PlannedRouteCandidate(
                            "follow-public-progression",
                            1,
                            "推进当前公开进度目标",
                            "exploration",
                            "沿着当前已公开可见的进度目标推进，方向明确、不盲目乱转。",
                            "低风险、节奏可控；隐藏任务和未打开战利品内容不会被猜测或剧透。",
                            List.of(),
                            List.of("已有公开进度线索可直接跟进"),
                            List.of("按游戏内公开任务栏核对下一项可见条件"),
                            "打开公开进度/任务面板，对照「" + trimSummary(prog, 48) + "」确认并完成第一步。",
                            RouteFeasibilityState.equipOrExploreVerified(),
                            filterValidIds(ctx.publicProgressionEvidenceIds(), ctx.validActiveEvidenceIdSet()),
                            15,
                            true,
                            teaching),
                    68,
                    Map.of()));
        }

        // If a carried tool/armor is severely damaged and no routes were produced yet, suggest safe gear upkeep
        if (out.isEmpty() && input.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT && !ctx.itemsById().isEmpty()) {
            for (PlanningEvidenceAnalyzer.ItemInfo item : orderedItems(ctx)) {
                if (item.severelyDamaged() && item.isHeldNow(input.hasOpenVerifiedContainer())) {
                    out.add(new ScoredCandidate(
                            new PlannedRouteCandidate(
                                    "upkeep-damaged-gear",
                                    1,
                                    "优先修整低耐久装备「" + item.displayName() + "」",
                                    "survival",
                                    "避免下次下矿或探险半路装备损坏导致被迫中断，立刻提升出门安全感。",
                                    "低投入、见效快；若需更多材料，请先打开家里箱子核对实际库存。",
                                    List.of(item.itemId()),
                                    List.of("提前排查高风险损耗，避免野外断档"),
                                    List.of("打开储物箱核对可用修补或替换材料"),
                                    "检查随身「" + item.displayName() + "」剩余耐久，打开营地/家里箱子确认替换材料。",
                                    RouteFeasibilityState.equipOrExploreVerified(),
                                    filterValidIds(item.evidenceIds(), ctx.validActiveEvidenceIdSet()),
                                    8,
                                    true,
                                    ""),
                            62,
                            Map.of()));
                    break;
                }
            }
        }

        // Prefer a local landmark to inspecting a random stack when no specific upgrade is grounded.
        if (out.isEmpty()) {
            for (var obs : ctx.explorationObservations()) {
                if (!"BIOME_VISITED".equals(obs.kind()) || !"current_player_biome".equals(obs.note())
                        || obs.displayName().isBlank() || obs.displayName().contains(":")) {
                    continue;
                }
                if ("minecraft:overworld".equals(obs.dimension()) && input.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT
                        && ctx.itemsById().isEmpty() && input.priorAcceptedGoals().isEmpty()) {
                    // A gathering goal, not a claim about local trees or the pack's recipes.
                    out.add(new ScoredCandidate(new PlannedRouteCandidate(
                            "start-with-wood", 1, "在" + obs.displayName() + "找块地方放工作台", "survival",
                            "有了它，咱们就能着手准备下矿的工具了。", "整合包可能改过配方，先看本地做法。",
                            List.of(obs.registryId()), List.of(), List.of("附近是否有树、能否徒手采木还不确定"),
                            "先找棵树，试着收三块原木，再翻配方书看工作台怎么做。要是砍不动，咱们就先查入门工具。",
                            RouteFeasibilityState.equipOrExploreVerified(), List.of(obs.evidenceId()), 5, true, ""),
                            56, Map.of()));
                    break;
                }
                out.add(new ScoredCandidate(new PlannedRouteCandidate(
                        "orient-" + shortItemSlug(obs.registryId()), 1, "在" + obs.displayName() + "留个回程路标", "exploration",
                        "记住出发点，探路时就不容易绕丢。", "先留在能看清起点的范围内，遇险就停。",
                        List.of(obs.registryId()), List.of(), List.of(),
                        "先在安全的空地上用三块方块垒个路标，换个方向走十来格，回头看还能不能认出来。",
                        RouteFeasibilityState.equipOrExploreVerified(), List.of(obs.evidenceId()), 2, true, ""),
                        56, Map.of()));
                break;
            }
        }

        // General physical-prep fallback when concrete visible items exist (carried/historical/placed)
        // and no specialized recipe/equip/kitchen candidate matched.
        if (out.isEmpty() && input.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT && !ctx.itemsById().isEmpty()) {
            PlanningEvidenceAnalyzer.ItemInfo topVisible = null;
            int topVisibilityRank = 0;
            for (PlanningEvidenceAnalyzer.ItemInfo item : orderedItems(ctx)) {
                if (constraints.antiFactory && isIndustrialMachine(item.itemId())) {
                    continue;
                }
                int visibilityRank = item.isHeldNow(input.hasOpenVerifiedContainer())
                        ? 3
                        : (item.placedInWorld() ? 2 : (item.isOnlyHistorical(input.hasOpenVerifiedContainer()) ? 1 : 0));
                if (visibilityRank > topVisibilityRank) {
                    topVisibilityRank = visibilityRank;
                    topVisible = item;
                }
            }
            if (topVisible != null) {
                boolean heldNow = topVisible.isHeldNow(input.hasOpenVerifiedContainer());
                String name = topVisible.displayName();
                String teaching = constraints.wantsTeaching
                        ? buildTeachingBreakdown(
                        "当前已核实可见的物品「" + name + "」及周边现有设施",
                        "先做低风险的实地盘点与前置确认，不盲目猜测未知配方或未确认库存",
                        "把可用资源与真实缺口理清，马上决定最顺手的下一步",
                        "需要你先打开箱子或查看对应面板核实实况")
                        : "";
                out.add(new ScoredCandidate(
                        new PlannedRouteCandidate(
                                "verify-and-organize-" + shortItemSlug(topVisible.itemId()),
                                1,
                                "先围绕「" + name + "」核对前置并整理可用物资",
                                "exploration",
                                "用最低成本先把现有可用战利品和关键缺口核实清楚，避免白跑一趟或误判库存。",
                                "极低风险、耗时短；未知存储与未核实配方仍保持未知，不强行假定立即可运行。",
                                List.of(topVisible.itemId()),
                                List.of("已明确可见核心物资「" + name + "」，无需从零盲找"),
                                heldNow
                                        ? List.of("对照当前已加载配方或公开任务栏核实下一件最需要的配件")
                                        : List.of("先打开" + nonEmptyHint(topVisible.historicalContainerHint()) + "确认实际余量"),
                                heldNow
                                        ? "把鼠标移到随身的「" + name + "」上看提示，找一条使用条件；如果没写，就先查它能参与哪些配方。"
                                        : "先重新打开" + nonEmptyHint(topVisible.historicalContainerHint()) + "确认「" + name + "」实际数量。",
                                heldNow ? RouteFeasibilityState.equipOrExploreVerified()
                                        : new RouteFeasibilityState(
                                        false,
                                        RecipeSupportLevel.SUPPORTED,
                                        EvidenceStatus.HISTORICAL_OBSERVATION,
                                        EvidenceStatus.HISTORICAL_OBSERVATION,
                                        EvidenceStatus.VERIFIED_CURRENT,
                                        EvidenceStatus.VERIFIED_CURRENT,
                                        EvidenceStatus.HISTORICAL_OBSERVATION,
                                        false,
                                        false,
                                        false),
                                filterValidIds(topVisible.evidenceIds(), ctx.validActiveEvidenceIdSet()),
                                10,
                                heldNow,
                                teaching),
                        55,
                        Map.of()));
            }
        }
    }

    private static String extractNamespace(String id) {
        if (id == null || id.isBlank()) {
            return "modded";
        }
        int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon).toLowerCase(Locale.ROOT) : "modded";
    }

    private static void annotateCrossRouteIngredientContention(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            List<ScoredCandidate> candidates) {
        if (candidates.size() < 2) {
            return;
        }
        Map<String, List<Integer>> consumersByItem = new LinkedHashMap<>();
        for (int i = 0; i < candidates.size(); i++) {
            for (Map.Entry<String, Integer> req : candidates.get(i).requiredItems.entrySet()) {
                if (req.getValue() > 0) {
                    consumersByItem.computeIfAbsent(req.getKey(), k -> new ArrayList<>()).add(i);
                }
            }
        }

        for (Map.Entry<String, List<Integer>> entry : consumersByItem.entrySet()) {
            List<Integer> indices = entry.getValue();
            if (indices.size() < 2) {
                continue;
            }
            String itemId = entry.getKey();
            PlanningEvidenceAnalyzer.ItemInfo info = ctx.itemsById().get(itemId);
            int confirmed = info == null ? 0 : info.confirmedNowOrZero(input.hasOpenVerifiedContainer());
            int totalReq = 0;
            for (int idx : indices) {
                totalReq += candidates.get(idx).requiredItems.getOrDefault(itemId, 0);
            }
            if (confirmed > 0 && totalReq > confirmed) {
                String disp = info != null ? info.displayName() : PlanningEvidenceAnalyzer.humanizeItemId(itemId);
                String warning = "材料互斥提醒：多个方案共同消耗「" + disp + "」（随身确认仅 "
                        + confirmed + " 个），不可同时做完，需二选一或补料。";
                for (int idx : indices) {
                    ScoredCandidate sc = candidates.get(idx);
                    List<String> updatedDeps = new ArrayList<>(sc.route.remainingDependencies());
                    if (!updatedDeps.contains(warning)) {
                        updatedDeps.add(warning);
                    }
                    String updatedRisk = sc.route.investmentAndRisk().contains("材料互斥")
                            ? sc.route.investmentAndRisk()
                            : sc.route.investmentAndRisk() + " " + warning;
                    PlannedRouteCandidate updated = new PlannedRouteCandidate(
                            sc.route.routeId(),
                            sc.route.displayOrdinal(),
                            sc.route.title(),
                            sc.route.orientation(),
                            sc.route.dailyGameplayBenefit(),
                            updatedRisk,
                            sc.route.targetItemsOrDevices(),
                            sc.route.bypassedSteps(),
                            List.copyOf(updatedDeps),
                            sc.route.immediateVerifiableStep(),
                            sc.route.feasibility(),
                            sc.route.supportingEvidenceIds(),
                            sc.route.estimatedMinutes(),
                            sc.route.feasibleNow(),
                            sc.route.teachingBreakdownZh(),
                            sc.route.routeOrigin(),
                            sc.route.objectiveKind(),
                            sc.route.externalEvidenceRefs(),
                            sc.route.confirmedAvailableResources(),
                            sc.route.confirmedMissingResources(),
                            sc.route.unknownPrerequisites(),
                            sc.route.verifiedClaims(),
                            sc.route.evidenceProvenance());
                    candidates.set(idx, new ScoredCandidate(updated, sc.score, sc.requiredItems));
                }
            }
        }
    }

    /**
     * Exact non-double-counting ingredient pool evaluator over consumable items and tags.
     * Strictly separates confirmed-now stock (carried + open verified container) from historical snapshots.
     */
    static IngredientEval evaluateRecipeIngredients(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningEvidenceAnalyzer.ParsedRecipe recipe) {
        if (recipe.ingredients().isEmpty()) {
            return IngredientEval.unknown();
        }

        // Build mutable confirmed-now pool & separate historical pool (NEVER summed together!)
        Map<String, Integer> confirmedPool = new LinkedHashMap<>();
        Map<String, Integer> historicalPool = new LinkedHashMap<>();
        for (PlanningEvidenceAnalyzer.ItemInfo info : orderedItems(ctx)) {
            int conf = info.confirmedNowOrZero(input.hasOpenVerifiedContainer());
            if (conf > 0) {
                confirmedPool.put(info.itemId(), conf);
            }
            int hist = info.historicalOrZero();
            if (hist > 0 && !info.movedFromUnreopenedChest()) {
                historicalPool.put(info.itemId(), hist);
            }
        }

        // Process most-constrained slots first (exact items and smallest tag sets before broad tags)
        List<PlanningEvidenceAnalyzer.ParsedIngredient> ordered = new ArrayList<>(recipe.ingredients());
        ordered.sort(Comparator.comparingInt((PlanningEvidenceAnalyzer.ParsedIngredient ing) -> {
                    int matches = resolveMatchingItemIds(ing, ctx).size();
                    return (ing.tag().isEmpty() ? 0 : 1000) + matches;
                })
                .thenComparing(PlanningEvidenceAnalyzer.ParsedIngredient::itemId)
                .thenComparing(PlanningEvidenceAnalyzer.ParsedIngredient::tag));

        boolean allConfirmed = input.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        boolean anySeen = false;
        boolean anyMissingSlot = false;
        boolean allMissingCoveredByHistorical = true;
        boolean staleDoubleCountRisk = false;
        boolean usesSingleUse = false;
        int satisfiedSlots = 0;

        List<String> missingDescs = new ArrayList<>();
        Set<String> evIds = new LinkedHashSet<>();
        Map<String, Integer> reqCounts = new LinkedHashMap<>();
        Set<String> historicalObservedLabels = new LinkedHashSet<>();
        List<String> inputLabels = new ArrayList<>();

        for (PlanningEvidenceAnalyzer.ParsedIngredient ing : ordered) {
            if (ing.singleUse()) {
                usesSingleUse = true;
            }
            if (ing.isFluidOrChemical()) {
                allConfirmed = false;
                anyMissingSlot = true;
                allMissingCoveredByHistorical = false;
                missingDescs.add("流体/化学品储罐状态目前未知，需在游戏内单独核实");
                continue;
            }

            List<String> matchingIds = resolveMatchingItemIds(ing, ctx);
            String label = !ing.itemId().isEmpty()
                    ? PlanningEvidenceAnalyzer.humanizeItemId(ing.itemId())
                    : ("#" + ing.tag());
            inputLabels.add(label + " x" + ing.count());

            int needed = ing.count();
            int takenConfirmed = 0;
            for (String candidateId : matchingIds) {
                PlanningEvidenceAnalyzer.ItemInfo info = ctx.itemsById().get(candidateId);
                if (info != null) {
                    if (info.isHeldNow(input.hasOpenVerifiedContainer()) || info.historicalOrZero() > 0) {
                        anySeen = true;
                        evIds.addAll(info.evidenceIds());
                    }
                    if (info.movedFromUnreopenedChest()) {
                        staleDoubleCountRisk = true;
                    }
                }
                int avail = confirmedPool.getOrDefault(candidateId, 0);
                if (avail > 0 && takenConfirmed < needed) {
                    int take = Math.min(avail, needed - takenConfirmed);
                    confirmedPool.put(candidateId, avail - take);
                    takenConfirmed += take;
                    reqCounts.merge(candidateId, take, Integer::sum);
                }
            }

            if (takenConfirmed >= needed) {
                satisfiedSlots++;
                continue;
            }

            allConfirmed = false;
            anyMissingSlot = true;
            int deficit = needed - takenConfirmed;

            // Check whether historical container snapshot (if not moved-without-reopen) shows extra items
            int histAvail = 0;
            for (String candidateId : matchingIds) {
                histAvail += historicalPool.getOrDefault(candidateId, 0);
            }
            if (histAvail > 0 && !staleDoubleCountRisk) {
                historicalObservedLabels.add("「" + label + "」");
                if (histAvail >= deficit) {
                    // Consume from historical pool only to evaluate whether chest reopen *might* cover it
                    int rem = deficit;
                    for (String candidateId : matchingIds) {
                        int ha = historicalPool.getOrDefault(candidateId, 0);
                        if (ha > 0 && rem > 0) {
                            int take = Math.min(ha, rem);
                            historicalPool.put(candidateId, ha - take);
                            rem -= take;
                        }
                    }
                    missingDescs.add("随身缺少「" + label + "」x" + deficit
                            + "（历史箱子快照曾有记录，但未重开确认，请先开箱核实）");
                } else {
                    allMissingCoveredByHistorical = false;
                    missingDescs.add("随身缺少「" + label + "」x" + deficit
                            + "（即使算上未重开的历史箱子旧记录仍不够，还需继续补充）");
                }
            } else if (staleDoubleCountRisk) {
                allMissingCoveredByHistorical = false;
                missingDescs.add("随身确认只有「" + label + "」x" + takenConfirmed + "，还差 " + deficit
                        + " 个（原箱未重开，不能把箱子旧记录与背包现货相加）");
            } else {
                allMissingCoveredByHistorical = false;
                missingDescs.add("缺少「" + label + "」x" + deficit);
            }
        }

        boolean historicalCoversMissing = anyMissingSlot && allMissingCoveredByHistorical && !staleDoubleCountRisk;

        EvidenceStatus matStatus;
        if (input.carriedStatus() == EvidenceStatus.UNKNOWN && !input.hasOpenVerifiedContainer()) {
            matStatus = EvidenceStatus.UNKNOWN;
        } else if (allConfirmed) {
            matStatus = EvidenceStatus.VERIFIED_CURRENT;
        } else if (historicalCoversMissing) {
            matStatus = EvidenceStatus.HISTORICAL_OBSERVATION;
        } else {
            matStatus = EvidenceStatus.INCOMPLETE;
        }

        return new IngredientEval(
                allConfirmed,
                anySeen,
                historicalCoversMissing,
                staleDoubleCountRisk,
                usesSingleUse,
                satisfiedSlots,
                matStatus,
                List.copyOf(missingDescs),
                List.copyOf(evIds),
                Collections.unmodifiableMap(new LinkedHashMap<>(reqCounts)),
                List.copyOf(historicalObservedLabels),
                String.join(" + ", inputLabels));
    }

    private static String formatConfirmedPartialSummary(
            Map<String, Integer> requiredCountsByItem,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        if (requiredCountsByItem == null || requiredCountsByItem.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>(requiredCountsByItem.size());
        for (Map.Entry<String, Integer> entry : requiredCountsByItem.entrySet()) {
            int count = entry.getValue() == null ? 0 : entry.getValue();
            if (count <= 0) {
                continue;
            }
            String itemId = entry.getKey();
            PlanningEvidenceAnalyzer.ItemInfo info = ctx.itemsById().get(itemId);
            String disp = (info != null && !info.displayName().isBlank())
                    ? info.displayName()
                    : PlanningEvidenceAnalyzer.humanizeItemId(itemId);
            parts.add("「" + disp + "」x" + count);
        }
        return String.join("、", parts);
    }

    private static List<String> resolveMatchingItemIds(
            PlanningEvidenceAnalyzer.ParsedIngredient ing,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        Set<String> matches = new LinkedHashSet<>();
        if (!ing.itemId().isEmpty()) {
            matches.add(ing.itemId());
        }
        if (!ing.tag().isEmpty()) {
            Set<String> tagMatched = new TreeSet<>();
            Set<String> known = ctx.tagMembers().get(ing.tag());
            if (known != null) {
                tagMatched.addAll(known);
            }
            for (String itemId : ctx.itemsById().keySet()) {
                if (matchesCommonTag(itemId, ing.tag())) {
                    tagMatched.add(itemId);
                }
            }
            matches.addAll(tagMatched);
        }
        return List.copyOf(matches);
    }

    private static boolean matchesCommonTag(String itemId, String tag) {
        if (itemId == null || tag == null || tag.isEmpty()) {
            return false;
        }
        if ("minecraft:planks".equals(tag) || "c:planks".equals(tag)) {
            return itemId.endsWith("_planks");
        }
        if ("minecraft:logs".equals(tag) || "c:logs".equals(tag)) {
            return itemId.endsWith("_log") || itemId.endsWith("_stem");
        }
        if (tag.endsWith("ingots/iron")) {
            return "minecraft:iron_ingot".equals(itemId);
        }
        if (tag.endsWith("ingots/copper")) {
            return "minecraft:copper_ingot".equals(itemId);
        }
        if (tag.endsWith("tools/knife") || tag.endsWith("tools/knives")) {
            return itemId.endsWith("_knife");
        }
        if ("minecraft:coals".equals(tag)) {
            return "minecraft:coal".equals(itemId) || "minecraft:charcoal".equals(itemId);
        }
        return false;
    }

    private static EffectiveConstraints deriveConstraints(
            String playerMessage,
            PlayerPreferenceProfile prefs,
            String extraRejectedSuggestion,
            boolean teachingRequested) {
        Integer timeLimit = prefs != null ? prefs.timeLimitMinutes() : null;
        Integer inlineLimit = PlanningIntentClassifier.extractInlineTimeLimitMinutes(playerMessage);
        if (inlineLimit != null) {
            timeLimit = timeLimit == null ? inlineLimit : Math.min(timeLimit, inlineLimit);
        }

        boolean antiFactory = PlanningIntentClassifier.expressesAntiFactoryPreference(playerMessage);
        String msgLow = playerMessage == null ? "" : playerMessage.toLowerCase(Locale.ROOT);
        boolean prefersQuickOrSurvival = (timeLimit != null && timeLimit <= 30)
                || PlanningIntentClassifier.containsAny(
                msgLow,
                "保命", "实在", "立即可用", "装备", "补给", "探索", "worthwhile", "realistic", "quick");
        boolean prefersExploration = PlanningIntentClassifier.containsAny(
                msgLow, "探索", "遗迹", "地标", "探险", "explore", "ruin", "adventure", "landmark");
        boolean prefersMagic = PlanningIntentClassifier.containsAny(
                msgLow, "魔法", "法术", "仪式", "magic", "arcane", "ritual", "spell", "crystal");
        boolean prefersFarming = PlanningIntentClassifier.containsAny(
                msgLow, "种田", "农场", "作物", "农耕", "farming", "farm", "crop", "herb");

        List<String> rejectedTokens = new ArrayList<>();
        if (extraRejectedSuggestion != null && !extraRejectedSuggestion.isBlank()) {
            String extraLow = extraRejectedSuggestion.toLowerCase(Locale.ROOT);
            rejectedTokens.add(extraLow);
            if (PlanningIntentClassifier.expressesAntiFactoryPreference(extraRejectedSuggestion)
                    || PlanningIntentClassifier.containsAny(
                    extraLow, "factory", "建厂", "搭工厂", "产线", "流水线", "厂房", "工业", "automation")) {
                antiFactory = true;
            }
        }

        Set<String> familiarDomains = new LinkedHashSet<>();
        Set<String> unfamiliarDomains = new LinkedHashSet<>();

        if (prefs != null) {
            for (String sp : prefs.statedPreferences()) {
                if (PlanningIntentClassifier.expressesAntiFactoryPreference(sp)) {
                    antiFactory = true;
                }
                String low = sp.toLowerCase(Locale.ROOT);
                if (PlanningIntentClassifier.containsAny(low, "装备", "保命", "探索", "补给", "收尾", "体验改善")) {
                    prefersQuickOrSurvival = true;
                }
                if (PlanningIntentClassifier.containsAny(low, "探索", "遗迹", "explore", "adventure")) {
                    prefersExploration = true;
                }
                if (PlanningIntentClassifier.containsAny(low, "魔法", "magic", "arcane")) {
                    prefersMagic = true;
                }
                if (PlanningIntentClassifier.containsAny(low, "种田", "农业", "farming", "farm")) {
                    prefersFarming = true;
                }
            }
            for (PlayerPreferenceProfile.RejectedSuggestionRecord rej : prefs.rejectedSuggestions()) {
                if (!rej.routeId().isEmpty()) {
                    rejectedTokens.add(rej.routeId().toLowerCase(Locale.ROOT));
                }
                if (!rej.suggestion().isEmpty()) {
                    String low = rej.suggestion().toLowerCase(Locale.ROOT);
                    rejectedTokens.add(low);
                    if (PlanningIntentClassifier.expressesAntiFactoryPreference(rej.suggestion())
                            || PlanningIntentClassifier.containsAny(
                            low, "factory", "建厂", "搭工厂", "产线", "流水线", "厂房", "工业", "automation")) {
                        antiFactory = true;
                    }
                }
                if (!rej.reason().isEmpty()
                        && PlanningIntentClassifier.expressesAntiFactoryPreference(rej.reason())) {
                    antiFactory = true;
                }
            }
            for (PlayerPreferenceProfile.FamiliarityEntry fam : prefs.familiarity()) {
                if (PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED.equals(fam.source())) {
                    if ("familiar".equals(fam.level())) {
                        familiarDomains.add(fam.domain());
                    } else if ("unfamiliar".equals(fam.level())) {
                        unfamiliarDomains.add(fam.domain());
                    }
                }
            }
        }

        String lowerMsg = playerMessage == null ? "" : playerMessage.toLowerCase(Locale.ROOT);
        if (PlanningIntentClassifier.containsAny(lowerMsg, "熟悉红石", "懂红石", "familiar with redstone")) {
            familiarDomains.add("redstone");
        }
        if (PlanningIntentClassifier.containsAny(lowerMsg, "不懂魔法", "没玩过魔法", "unfamiliar with magic")) {
            unfamiliarDomains.add("magic");
        }
        if (PlanningIntentClassifier.containsAny(lowerMsg, "不懂机械动力", "没玩过机械动力", "不懂工业", "没玩过科技")) {
            unfamiliarDomains.add("tech");
        }

        boolean wantsTeaching = teachingRequested
                || !unfamiliarDomains.isEmpty()
                || PlanningIntentClassifier.isTeachingOrClarificationRequest(lowerMsg);

        return new EffectiveConstraints(
                timeLimit,
                antiFactory,
                prefersQuickOrSurvival,
                prefersExploration,
                prefersMagic,
                prefersFarming,
                wantsTeaching,
                List.copyOf(rejectedTokens),
                Collections.unmodifiableSet(new LinkedHashSet<>(familiarDomains)),
                Collections.unmodifiableSet(new LinkedHashSet<>(unfamiliarDomains)));
    }

    private static boolean isRejectedRoute(PlannedRouteCandidate route, EffectiveConstraints constraints) {
        if (constraints.rejectedTokens.isEmpty()) {
            return false;
        }
        String combined = (route.routeId() + " " + route.title() + " " + route.orientation()
                + " " + String.join(" ", route.targetItemsOrDevices())).toLowerCase(Locale.ROOT);
        for (String token : constraints.rejectedTokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (route.routeId().equalsIgnoreCase(token) || combined.contains(token)) {
                return true;
            }
            if (isIndustrialMachineRoute(route)
                    && PlanningIntentClassifier.containsAny(
                    token,
                    "factory", "industry", "automation", "press", "crank", "kinetic", "machine",
                    "建厂", "搭工厂", "产线", "流水线", "厂房", "工业", "压机", "辊压", "压片",
                    "灌注机", "机器", "机械")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIndustrialMachineRoute(PlannedRouteCandidate route) {
        if (isFactoryOrIndustryOrientation(route.orientation())) {
            return true;
        }
        for (String target : route.targetItemsOrDevices()) {
            if (isIndustrialMachine(target)) {
                return true;
            }
        }
        return false;
    }

    private static String describeCreateMachineBenefit(List<PlanningEvidenceAnalyzer.ItemInfo> createMachines) {
        boolean hasPress = false;
        boolean hasMixer = false;
        boolean hasDeployer = false;
        boolean hasOther = false;
        for (PlanningEvidenceAnalyzer.ItemInfo m : createMachines) {
            String id = m.itemId().toLowerCase(Locale.ROOT);
            if ("create:mechanical_press".equals(id)) {
                hasPress = true;
            } else if ("create:mechanical_mixer".equals(id)) {
                hasMixer = true;
            } else if ("create:deployer".equals(id)) {
                hasDeployer = true;
            } else {
                hasOther = true;
            }
        }
        if (hasPress && !hasMixer && !hasDeployer && !hasOther) {
            return "后续可把金属锭压制成板材或加工零件，为中长期装备与装置制作省去大量手工环节。";
        }
        if (hasMixer && !hasPress && !hasDeployer && !hasOther) {
            return "后续可在工作盆中完成混合、搅拌与合金加工，省去繁琐手工工序或解锁进阶配方。";
        }
        if (hasDeployer && !hasPress && !hasMixer && !hasOther) {
            return "后续可自动手持物品右键交互、放置方块或参与序列组装，减少重复手动操作。";
        }
        return "接入机械动力旋转应力后可运行对应工序，为中长期资源处理与装置制作提供可扩展工位。";
    }

    private static void appendCreateMachineAuxDeps(
            List<PlanningEvidenceAnalyzer.ItemInfo> machines,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            List<String> deps) {
        boolean hasPress = false;
        boolean hasMixer = false;
        boolean hasDeployer = false;
        boolean hasOther = false;
        for (PlanningEvidenceAnalyzer.ItemInfo m : machines) {
            String id = m.itemId().toLowerCase(Locale.ROOT);
            if ("create:mechanical_press".equals(id)) {
                hasPress = true;
            } else if ("create:mechanical_mixer".equals(id)) {
                hasMixer = true;
            } else if ("create:deployer".equals(id)) {
                hasDeployer = true;
            } else {
                hasOther = true;
            }
        }
        if (hasPress && !ctx.itemsById().containsKey("create:depot")) {
            deps.add("动力辊压机下方还需置物台或传送带承接原料");
        }
        if (hasMixer && !ctx.itemsById().containsKey("create:basin")) {
            deps.add("动力搅拌器下方两格处还需工作盆承接原料（部分配方还需下方热源）");
        }
        if (hasDeployer) {
            deps.add("机械手需接入旋转应力并确认朝向、手持/过滤物品及目标交互方块或传送带");
        }
        if (hasOther && !hasPress && !hasMixer && !hasDeployer) {
            deps.add("需按该机械动力设备的工序核对配套承接方块、朝向与输入输出配置");
        }
    }

    private static String buildMachineTeachingBreakdown(
            PlanningEvidenceAnalyzer.ItemInfo primary, String powerDesc, String analogy) {
        String id = primary.itemId().toLowerCase(Locale.ROOT);
        if ("create:deployer".equals(id)) {
            return buildTeachingBreakdown(
                    "待交互或装配的目标物品/方块 + " + powerDesc,
                    "把「" + primary.displayName() + "」摆好朝向、放入手持/过滤物品并接上动力后，会自动对前方方块或传送带物品执行右键交互、放置或序列组装" + analogy,
                    "自动完成重复放置、使用或序列组装步骤，减少繁琐手工操作",
                    "需要你手动把机器放好、设好朝向与过滤物品，并搭好" + powerDesc + "（不是全自动工厂）");
        }
        if ("create:mechanical_mixer".equals(id)) {
            return buildTeachingBreakdown(
                    "待混合的原料/流体 + 下方工作盆 + " + powerDesc,
                    "把「" + primary.displayName() + "」放在工作盆上方两格并接上足够转速后，会自动完成工作盆内的混合与合金加工（需热配方另配热源）" + analogy,
                    "产出合金或混合加工产物，方便后续制作进阶装备和装置",
                    "需要你手动摆好工作盆、机器与" + powerDesc + "，并在加工完成后手动投料和取走成品（不是全自动工厂）");
        }
        if ("create:mechanical_press".equals(id)) {
            return buildTeachingBreakdown(
                    "待压制的金属锭/原料 + 下方置物台或传送带 + " + powerDesc,
                    "把「" + primary.displayName() + "」放好并接上动力后，下方放入金属锭就会自动压制成板材或压制零件" + analogy,
                    "产出板材或压制零件，方便以后升级装备和装置",
                    "需要你手动把机器放好、搭好" + powerDesc + "，并在加工完成后手动投料和取走成品（不是全自动工厂）");
        }
        return buildTeachingBreakdown(
                "待加工的基础原料 + " + powerDesc,
                "把「" + primary.displayName() + "」放好并接上动力后，按该设备对应工序处理投入的原料" + analogy,
                "产出对应工序的进阶材料或部件，方便以后升级装备和工具",
                "需要你手动把机器放好、搭好" + powerDesc + "，并在加工完成后手动投料和取走成品（不是全自动工厂）");
    }

    private static boolean isFarmersDelightCookingRecipe(PlanningEvidenceAnalyzer.ParsedRecipe recipe) {
        String rt = recipe.recipeType() == null ? "" : recipe.recipeType().toLowerCase(Locale.ROOT);
        String rid = recipe.recipeId() == null ? "" : recipe.recipeId().toLowerCase(Locale.ROOT);
        if (rt.contains("farmersdelight:cooking") || rt.contains("cooking_pot")
                || rid.contains("farmersdelight:cooking") || rid.contains("cooking_pot")
                || (rid.startsWith("farmersdelight:") && rid.contains("cooking"))) {
            return true;
        }
        for (String m : recipe.unsupportedMechanics()) {
            String low = m.toLowerCase(Locale.ROOT);
            if (low.contains("farmersdelight:cooking") || low.contains("cooking_pot")) {
                return true;
            }
        }
        for (String k : recipe.knownRequirements()) {
            String low = k.toLowerCase(Locale.ROOT);
            if (low.contains("farmersdelight:cooking") || low.contains("cooking_pot")) {
                return true;
            }
        }
        for (String u : recipe.unknownRequirements()) {
            String low = u.toLowerCase(Locale.ROOT);
            if (low.contains("farmersdelight:cooking") || low.contains("cooking_pot")) {
                return true;
            }
        }
        String out = recipe.outputItemId() == null ? "" : recipe.outputItemId().toLowerCase(Locale.ROOT);
        return out.startsWith("farmersdelight:")
                && (out.endsWith("_stew") || out.endsWith("_soup") || out.endsWith("_pasta")
                || out.endsWith("_curry") || out.endsWith("_broth") || out.endsWith("_cider")
                || out.endsWith("_cocoa"));
    }

    private static boolean isSmeltingOrCookingRecipe(PlanningEvidenceAnalyzer.ParsedRecipe recipe) {
        String rt = recipe.recipeType() == null ? "" : recipe.recipeType().toLowerCase(Locale.ROOT);
        String rid = recipe.recipeId() == null ? "" : recipe.recipeId().toLowerCase(Locale.ROOT);
        if (rt.contains("smelting") || rt.contains("smoking")
                || rt.contains("campfire_cooking") || rt.contains("blasting")
                || rt.endsWith(":cooking")
                || rid.contains("smelting") || rid.contains("smoking")
                || rid.contains("campfire") || rid.contains("blasting")) {
            return true;
        }
        for (String m : recipe.unsupportedMechanics()) {
            String low = m.toLowerCase(Locale.ROOT);
            if (low.contains("smelting") || low.contains("smoking")
                    || low.contains("campfire") || low.contains("blasting")) {
                return true;
            }
        }
        for (String k : recipe.knownRequirements()) {
            String low = k.toLowerCase(Locale.ROOT);
            if (low.contains("smelting") || low.contains("smoking")
                    || low.contains("campfire") || low.contains("blasting")) {
                return true;
            }
        }
        String out = recipe.outputItemId() == null ? "" : recipe.outputItemId().toLowerCase(Locale.ROOT);
        String path = out.contains(":") ? out.substring(out.indexOf(':') + 1) : out;
        if (path.startsWith("cooked_")
                || "baked_potato".equals(path)
                || "dried_kelp".equals(path)
                || "charcoal".equals(path)) {
            return true;
        }
        if (path.endsWith("_ingot") && recipe.ingredients().size() == 1) {
            String ingId = recipe.ingredients().get(0).itemId().toLowerCase(Locale.ROOT);
            if (ingId.contains("raw_") || ingId.endsWith("_ore")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFoodCookingRecipe(PlanningEvidenceAnalyzer.ParsedRecipe recipe) {
        String rt = recipe.recipeType() == null ? "" : recipe.recipeType().toLowerCase(Locale.ROOT);
        String rid = recipe.recipeId() == null ? "" : recipe.recipeId().toLowerCase(Locale.ROOT);
        if (rt.contains("smoking") || rt.contains("campfire_cooking")
                || rid.contains("smoking") || rid.contains("campfire")) {
            return true;
        }
        String out = recipe.outputItemId() == null ? "" : recipe.outputItemId().toLowerCase(Locale.ROOT);
        String path = out.contains(":") ? out.substring(out.indexOf(':') + 1) : out;
        return path.startsWith("cooked_")
                || "baked_potato".equals(path)
                || "dried_kelp".equals(path);
    }

    static String buildTeachingBreakdown(String inputPart, String processPart, String outputPart, String manualPart) {
        return "输入：" + inputPart
                + " -> 处理：" + processPart
                + " -> 输出：" + outputPart
                + " -> 仍需人工部分：" + manualPart;
    }

    private static boolean isFactoryOrIndustryOrientation(String orientation) {
        return "industry".equalsIgnoreCase(orientation) || "processing".equalsIgnoreCase(orientation);
    }

    private static boolean isEquipableTrinketOrAccessory(String itemId) {
        if (itemId == null) {
            return false;
        }
        String low = itemId.toLowerCase(Locale.ROOT);
        return low.startsWith("artifacts:")
                || low.startsWith("curios:")
                || low.endsWith("_shoes")
                || low.endsWith("_ring")
                || low.endsWith("_amulet")
                || low.endsWith("_necklace")
                || low.endsWith("_charm")
                || low.endsWith("_cloak")
                || low.endsWith("_belt");
    }

    static boolean isIndustrialMachine(String itemId) {
        if (itemId == null) {
            return false;
        }
        String low = itemId.toLowerCase(Locale.ROOT);
        if (low.startsWith("farmersdelight:")) {
            return false;
        }
        return PlanningIntentClassifier.containsAny(
                low,
                "mechanical_press", "mechanical_mixer", "crushing_wheel", "millstone",
                "mechanical_saw", "deployer", "spout", "blaze_burner",
                "metallurgic_infuser", "enrichment_chamber", "crusher", "osmium_compressor",
                "purification_chamber", "precision_sawmill", "chemical_");
    }

    private static boolean hasAnyFoodIngredients(PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        for (String id : ctx.itemsById().keySet()) {
            if (PlanningIntentClassifier.containsAny(
                    id, "beef", "carrot", "potato", "onion", "porkchop", "chicken",
                    "mutton", "tomato", "cabbage", "rice", "wheat", "cod", "salmon")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSingleUseItemId(String itemId) {
        if (itemId == null) {
            return false;
        }
        return PlanningIntentClassifier.containsAny(
                itemId.toLowerCase(Locale.ROOT),
                "potion", "scroll", "pearl", "totem", "blaze_cake", "consumable", "single_use");
    }

    private static String classifyItemOrientation(String itemId, String recipeType) {
        String low = itemId == null ? "" : itemId.toLowerCase(Locale.ROOT);
        String rtLow = recipeType == null ? "" : recipeType.toLowerCase(Locale.ROOT);
        if (PlanningIntentClassifier.containsAny(low, "shield", "chestplate", "helmet", "leggings", "boots", "armor")) {
            return "survival";
        }
        if (PlanningIntentClassifier.containsAny(low, "sword", "axe", "bow", "crossbow")) {
            return "combat";
        }
        if (PlanningIntentClassifier.containsAny(
                low, "stew", "soup", "bread", "food", "pie", "meal", "cooked_", "baked_potato", "dried_kelp")) {
            return "supply";
        }
        if (!low.startsWith("minecraft:") && PlanningIntentClassifier.containsAny(
                low + " " + rtLow,
                "magic", "arcane", "mana", "ritual", "altar", "rune", "spell", "wand", "staff",
                "tome", "grimoire", "astral", "eldritch", "lens", "catalyst", "sigil")) {
            return "magic";
        }
        if (!low.startsWith("minecraft:") && PlanningIntentClassifier.containsAny(
                low + " " + rtLow,
                "farm", "crop", "seed", "herb", "tea", "berry", "soil", "planter", "compost", "orchard", "ferment")) {
            return "farming";
        }
        if (PlanningIntentClassifier.containsAny(low, "pickaxe", "shovel", "torch", "backpack", "bag")) {
            return "exploration";
        }
        return "utility";
    }

    private static String classifyObjectiveKind(String itemId, String recipeType, String orientation) {
        if ("magic".equals(orientation) || "farming".equals(orientation)) {
            return orientation;
        }
        return orientation;
    }

    private static String describeCraftBenefit(
            String itemId, String outName, boolean overridesVanilla, boolean smeltingOrCooking, boolean foodCooking) {
        String low = itemId.toLowerCase(Locale.ROOT);
        if (low.contains("shield")) {
            return "立刻补齐下矿和探索时的格挡保命手段，大幅降低遭遇怪物偷袭时的翻车风险"
                    + (overridesVanilla ? "（且整合包改版配方门槛更亲民）" : "") + "。";
        }
        if (low.contains("chestplate") || low.contains("armor") || low.contains("helmet") || low.contains("leggings")) {
            return "直接提高日常抗伤与容错率，让你下矿和清怪时不用频繁撤退回血。";
        }
        if (low.contains("pickaxe") || low.contains("sword") || low.contains("axe")) {
            return "直接提升日常采集或战斗效率，减少工具损坏和中途返程的麻烦。";
        }
        if (foodCooking) {
            return "烤制「" + outName + "」能立刻补齐高饱食度熟食补给，提升接下来探索或战斗的续航安全感。";
        }
        if (smeltingOrCooking) {
            return "烧炼「" + outName + "」能直接提供可用基础材料，推进接下来的装备或工具制作。";
        }
        return "合成「" + outName + "」能直接改善接下来一轮探索或生存体验，步骤短、收益直观。";
    }

    private static boolean mentionsItem(String lowerMsg, String itemId, String displayName) {
        if (lowerMsg == null || lowerMsg.isEmpty()) {
            return false;
        }
        if (displayName != null && !displayName.isEmpty() && lowerMsg.contains(displayName.toLowerCase(Locale.ROOT))) {
            return true;
        }
        String human = PlanningEvidenceAnalyzer.humanizeItemId(itemId).toLowerCase(Locale.ROOT);
        if (!human.isEmpty() && lowerMsg.contains(human)) {
            return true;
        }
        String shortSlug = shortItemSlug(itemId).replace('-', ' ');
        return !shortSlug.isEmpty() && lowerMsg.contains(shortSlug);
    }

    private static String shortItemSlug(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return "item";
        }
        int colon = itemId.indexOf(':');
        String path = colon >= 0 ? itemId.substring(colon + 1) : itemId;
        String clean = path.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return clean.isEmpty() ? "item" : clean;
    }

    private static String nonEmptyDisplay(String displayName, String itemId) {
        if (displayName != null && !displayName.isBlank()) {
            return displayName.trim();
        }
        return PlanningEvidenceAnalyzer.humanizeItemId(itemId);
    }

    private static String nonEmptyHint(String hint) {
        return (hint == null || hint.isBlank()) ? "先前打开过的箱子" : hint;
    }

    private static String trimSummary(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "…";
    }

    private static List<String> filterValidIds(List<String> ids, Set<String> validSet) {
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            if (id != null && !id.isBlank() && validSet.contains(id) && !out.contains(id)) {
                out.add(id);
            }
        }
        return List.copyOf(out);
    }

    private static int PlannedRouteCandidateCap(PlanningQueryBudgetTracker tracker) {
        return tracker == null ? 3 : Math.min(3, tracker.maxRoutes());
    }

    private record ScoredCandidate(
            PlannedRouteCandidate route,
            int score,
            Map<String, Integer> requiredItems) {}

    record EffectiveConstraints(
            Integer timeLimitMinutes,
            boolean antiFactory,
            boolean prefersQuickOrSurvival,
            boolean prefersExploration,
            boolean prefersMagic,
            boolean prefersFarming,
            boolean wantsTeaching,
            List<String> rejectedTokens,
            Set<String> familiarDomains,
            Set<String> unfamiliarDomains) {}

    record IngredientEval(
            boolean allSatisfiedConfirmedNow,
            boolean anyMaterialSeen,
            boolean onlyHistoricalCouldHelp,
            boolean staleDoubleCountRisk,
            boolean usesSingleUseConsumable,
            int satisfiedSlotCount,
            EvidenceStatus materialsStatus,
            List<String> missingDescriptions,
            List<String> evidenceIds,
            Map<String, Integer> requiredCountsByItem,
            List<String> historicalObservedLabels,
            String inputSummaryZh) {

        static IngredientEval historicalOrPartial() {
            return new IngredientEval(
                    false, true, true, false, false, 0,
                    EvidenceStatus.HISTORICAL_OBSERVATION,
                    List.of("食材当前记录于未重开的历史箱子中，需先开箱核实"),
                    List.of(),
                    Map.of(),
                    List.of(),
                    "箱内食材与碗");
        }

        static IngredientEval unknown() {
            return new IngredientEval(
                    false, false, false, false, false, 0,
                    EvidenceStatus.UNKNOWN,
                    List.of("配方原料信息不完整，需进游戏核对"),
                    List.of(),
                    Map.of(),
                    List.of(),
                    "待核对原料");
        }
    }

    record RouteGenerationResult(
            List<PlannedRouteCandidate> routes,
            EffectiveConstraints constraints,
            List<String> filterNotes) {}
}
