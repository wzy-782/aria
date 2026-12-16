package com.aria.companion.tools;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Pure-Java {@link TurnEvidenceProvider} assembling strictly bounded, visibility-filtered,
 * question-relevant evidence by combining {@link ModpackKnowledgePort},
 * {@link InventoryAwarenessPort}, {@link InformationVisibilityPolicy}, and an optional progression source.
 *
 * <p>Performs all item counting and recipe shortfall arithmetic deterministically in Java while
 * preserving {@link EvidenceStatus#VERIFIED_CURRENT}, {@link EvidenceStatus#HISTORICAL_OBSERVATION},
 * {@link EvidenceStatus#INCOMPLETE}, and {@link EvidenceStatus#UNKNOWN} without silently collapsing
 * unknowns to zero or empty.
 */
public final class DefaultTurnEvidenceProvider implements TurnEvidenceProvider {

    @FunctionalInterface
    public interface ProgressionSupplier {
        List<ProgressionEntry> getProgression(
                SessionContext session, String playerMessage, TurnGameContextCapture gameContext);
    }

    private static final int MAX_RECIPES_FOR_SHORTFALL = 2;

    private final ModpackKnowledgePort knowledgePort;
    private final InventoryAwarenessPort inventoryPort;
    private final InformationVisibilityPolicy visibilityPolicy;
    private final ProgressionSupplier progressionSupplier;

    public DefaultTurnEvidenceProvider(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy) {
        this(knowledgePort, inventoryPort, visibilityPolicy, (s, m, c) -> List.of());
    }

    public DefaultTurnEvidenceProvider(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            ProgressionSupplier progressionSupplier) {
        this.knowledgePort = Objects.requireNonNull(knowledgePort, "knowledgePort");
        this.inventoryPort = Objects.requireNonNull(inventoryPort, "inventoryPort");
        this.visibilityPolicy = Objects.requireNonNull(visibilityPolicy, "visibilityPolicy");
        this.progressionSupplier = progressionSupplier == null ? (s, m, c) -> List.of() : progressionSupplier;
    }

    public static DefaultTurnEvidenceProvider withSessionProgression(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            Function<SessionContext, List<ProgressionEntry>> sessionProgressionFn) {
        ProgressionSupplier supplier = sessionProgressionFn == null
                ? (s, m, c) -> List.of()
                : (s, m, c) -> sessionProgressionFn.apply(s);
        return new DefaultTurnEvidenceProvider(knowledgePort, inventoryPort, visibilityPolicy, supplier);
    }

    @Override
    public KnowledgeEvidenceBundle resolveEvidence(
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext) {
        if (session == null) {
            return new KnowledgeEvidenceBundle(
                    QuestionAnalysis.QueryKind.GENERAL_MODPACK.name(),
                    "",
                    DataFreshness.unknown("turn_evidence", "session_null"),
                    CompletenessInfo.bounded(0, 0, List.of("session_null"), List.of()),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    false,
                    List.of(),
                    List.of("session_null"),
                    List.of());
        }

        TurnGameContextCapture ctx = gameContext == null
                ? TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("game_context_null"))
                : gameContext;
        QuestionAnalysis analysis = QuestionAnalyzer.analyze(playerMessage, knowledgePort);

        EvidenceAccumulator acc = new EvidenceAccumulator(analysis.kind().name(), ctx.capturedAtMs());
        gatherProgression(session, playerMessage, ctx, acc);

        switch (analysis.kind()) {
            case HELD_ITEM -> resolveHeldItem(session, ctx, analysis, acc);
            case ITEM_USES -> resolveItemUses(session, ctx, analysis, acc);
            case CRAFTING_RECIPE -> resolveCraftingOrShortfall(session, ctx, analysis, acc, true);
            case MATERIAL_SHORTFALL -> resolveCraftingOrShortfall(session, ctx, analysis, acc, false);
            case ITEM_COUNT -> resolveItemCount(session, ctx, analysis, acc);
            case CHEST_CONTENTS -> resolveChestContents(session, ctx, acc);
            case GENERAL_MODPACK -> resolveGeneral(session, ctx, analysis, acc);
        }

        KnowledgeEvidenceBundle rawBundle = acc.build();
        return visibilityPolicy.filterForModelContext(rawBundle);
    }

    private void gatherProgression(
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture ctx,
            EvidenceAccumulator acc) {
        List<ProgressionEntry> rawEntries;
        try {
            rawEntries = progressionSupplier.getProgression(session, playerMessage, ctx);
        } catch (RuntimeException ex) {
            acc.hasUnknownVisibilityProgression = true;
            acc.unknownReasons.add("progression_query_failed");
            return;
        }
        if (rawEntries == null || rawEntries.isEmpty()) {
            return;
        }
        for (ProgressionEntry entry : rawEntries) {
            VisibilityLevel level = visibilityPolicy.classifyProgression(entry);
            if (level == VisibilityLevel.UNKNOWN) {
                acc.hasUnknownVisibilityProgression = true;
            }
        }
        List<ProgressionEntry> visible = visibilityPolicy.filterVisibleProgression(rawEntries);
        for (ProgressionEntry entry : visible) {
            if (acc.publicProgression.size() >= KnowledgeEvidenceBundle.MAX_PUBLIC_PROGRESSION) {
                acc.omittedReasons.add("progression_bounded");
                break;
            }
            acc.publicProgression.add(entry);
        }
    }

    private void resolveHeldItem(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        MainHandCaptureResult mainHand = ctx.mainHand();
        if (mainHand.isUnknown()) {
            acc.unknownReasons.add("main_hand_unknown");
            acc.unknownReasons.addAll(mainHand.unknownFields());
            acc.forceUnknown("main_hand_capture", "main_hand_unknown");
            return;
        }
        if (mainHand.isEmptyHand() || mainHand.mainHandItem().empty()) {
            acc.contextNotices.add("主手已确认为空手（未持有物品）。");
            return;
        }

        String itemId = KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
        acc.resolvedSubjectId = itemId;
        lookupAndAttachItems(itemId, 4, acc);
        attachInventoryCountsForTargets(session, ctx, List.of(itemId), Map.of(), acc);

        if (analysis.asksUsesToo() || !itemId.isEmpty()) {
            ModpackKnowledgePort.UsageQueryResult usageRes = knowledgePort.findItemUses(
                    itemId, true, Math.min(6, KnowledgeEvidenceBundle.MAX_USAGES));
            absorbUsageResult(usageRes, acc);
        }
    }

    private void resolveItemUses(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        String subject = resolveSubjectQuery(ctx, analysis, acc);
        if (subject.isEmpty()) {
            return;
        }
        String resolvedId = lookupAndResolvePrimarySubject(subject, acc);
        acc.resolvedSubjectId = resolvedId;

        ModpackKnowledgePort.UsageQueryResult usageRes = knowledgePort.findItemUses(
                resolvedId, true, KnowledgeEvidenceBundle.MAX_USAGES);
        absorbUsageResult(usageRes, acc);

        if (!resolvedId.startsWith("#")) {
            attachInventoryCountsForTargets(session, ctx, List.of(resolvedId), Map.of(), acc);
        }
    }

    private void resolveCraftingOrShortfall(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc,
            boolean primaryRecipeFocus) {
        String subject = resolveSubjectQuery(ctx, analysis, acc);
        if (subject.isEmpty()) {
            return;
        }
        String resolvedId = lookupAndResolvePrimarySubject(subject, acc);
        acc.resolvedSubjectId = resolvedId;

        ModpackKnowledgePort.RecipeQueryResult recipeRes = knowledgePort.findRecipes(
                resolvedId, true, KnowledgeEvidenceBundle.MAX_RECIPES);
        absorbRecipeResult(recipeRes, acc);

        if (!recipeRes.recipes().isEmpty()) {
            computeAndAttachShortfalls(session, ctx, recipeRes.recipes(), acc);
            if (!primaryRecipeFocus && acc.relevantContainers.isEmpty()) {
                attachContainersHoldingShortfallMaterials(session, ctx, acc);
            }
        } else if (knowledgePort.getMetrics().indexReady()) {
            acc.contextNotices.add("当前已加载配方中未找到「" + resolvedId + "」的合成或加工配方。");
        }
    }

    private void resolveItemCount(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        String subject = resolveSubjectQuery(ctx, analysis, acc);
        if (subject.isEmpty()) {
            return;
        }

        if (ctx.carriedStatus() != EvidenceStatus.VERIFIED_CURRENT) {
            acc.unknownReasons.add("carried_inventory_unknown");
            acc.unknownReasons.addAll(ctx.unknownFields());
        }

        if (subject.startsWith("#")) {
            String normTag = ItemIdentity.normalizeTagId(subject);
            acc.resolvedSubjectId = "#" + normTag;
            List<String> members = knowledgePort.resolveTagMembers(normTag, 64);
            Map<String, Set<String>> tagMap = members.isEmpty()
                    ? Map.of()
                    : Map.of(normTag, Set.copyOf(members));
            attachInventoryCountsForTargets(session, ctx, List.of("#" + normTag), tagMap, acc);
            attachContainersForItems(session, ctx, members, acc);
            return;
        }

        ModpackKnowledgePort.ItemLookupResult lookup = knowledgePort.inspectItem(
                subject, KnowledgeEvidenceBundle.MAX_MATCHED_ITEMS);
        absorbFreshnessAndCompleteness(lookup.freshness(), lookup.completeness(), acc);
        for (ItemIdentity item : lookup.items()) {
            acc.addMatchedItem(item);
        }

        List<String> targetIds = selectCountTargetIds(subject, lookup.items());
        acc.resolvedSubjectId = targetIds.isEmpty() ? KnowledgeTextNormalizer.normalizeId(subject) : targetIds.get(0);

        if (!targetIds.isEmpty()) {
            attachInventoryCountsForTargets(session, ctx, targetIds, Map.of(), acc);
            attachContainersForItems(session, ctx, targetIds, acc);
        }
    }

    private void resolveChestContents(
            SessionContext session,
            TurnGameContextCapture ctx,
            EvidenceAccumulator acc) {
        if (hasRestrictedContainerFlag(ctx.unknownFields())) {
            acc.unknownReasons.add("unopened_loot_container_restricted");
            acc.contextNotices.add("目标容器为未打开的战利品箱或受限容器，不允许窥视未打开的战利品内容。");
            acc.forceUnknown("container_visibility_policy", "unopened_loot_container_restricted");
            return;
        }

        ContainerIdentity targetIdentity = ctx.targetContainerIdentity();
        if (targetIdentity == null && ctx.openContainerNow() != null) {
            targetIdentity = ctx.openContainerNow().identity();
        }
        if (targetIdentity == null) {
            acc.unknownReasons.add("no_target_container");
            acc.forceUnknown("target_container", "no_target_container");
            return;
        }

        acc.resolvedSubjectId = targetIdentity.canonicalKey();
        Optional<ObservedContainerRecord> inspected = inventoryPort.inspectContainer(
                session, targetIdentity, ctx.openContainerNow());
        if (inspected.isEmpty()) {
            acc.unknownReasons.add("container_never_opened_or_unknown");
            acc.forceUnknown("inventory_awareness", "container_never_opened_or_unknown");
            return;
        }

        ObservedContainerRecord container = inspected.get();
        if (DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(container)) {
            acc.unknownReasons.add("unopened_loot_container_restricted");
            acc.contextNotices.add("目标容器为未打开的战利品箱或受限容器，禁止暴露内容。");
            acc.forceUnknown("container_visibility_policy", "unopened_loot_container_restricted");
            return;
        }

        if (container.status() == EvidenceStatus.UNKNOWN) {
            acc.addContainer(container);
            String reason = container.unknownReason().isEmpty() ? "container_contents_unknown" : container.unknownReason();
            acc.unknownReasons.add(reason);
            acc.forceUnknown("inventory_awareness", reason);
            return;
        }

        acc.addContainer(container);
        acc.unsupportedMechanicsNotes.addAll(container.unsupportedReasons());
        summarizeContainerStacksDirectly(container, acc);

        if (container.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
            acc.preferHistorical(container.observedAtMs(), "historical_container_observation");
            acc.contextNotices.add("该容器当前未打开，以上物品仅为历史打开记录（时间戳："
                    + container.observedAtMs() + "），不代表当前实时内容。");
        } else if (container.status() == EvidenceStatus.VERIFIED_CURRENT) {
            acc.markVerified(container.observedAtMs() != null ? container.observedAtMs() : ctx.capturedAtMs(),
                    "live_open_container");
        }
    }

    private void resolveGeneral(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        String subject = resolveSubjectQueryQuiet(ctx, analysis);
        if (subject.isEmpty()) {
            if (ctx.mainHand().isUnknown()) {
                acc.unknownReasons.add("main_hand_unknown");
                acc.unknownReasons.addAll(ctx.mainHand().unknownFields());
            }
            return;
        }
        String resolvedId = lookupAndResolvePrimarySubject(subject, acc);
        acc.resolvedSubjectId = resolvedId;

        ModpackKnowledgePort.RecipeQueryResult recipes = knowledgePort.findRecipes(resolvedId, true, 4);
        absorbRecipeResult(recipes, acc);
        ModpackKnowledgePort.UsageQueryResult usages = knowledgePort.findItemUses(resolvedId, true, 4);
        absorbUsageResult(usages, acc);
        if (!resolvedId.startsWith("#")) {
            attachInventoryCountsForTargets(session, ctx, List.of(resolvedId), Map.of(), acc);
        }
    }

    private String resolveSubjectQuery(
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        if (!analysis.explicitSubjectQuery().isEmpty()) {
            return analysis.explicitSubjectQuery();
        }
        MainHandCaptureResult mainHand = ctx.mainHand();
        if (mainHand.isPresent() && !mainHand.mainHandItem().empty()) {
            return KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
        }
        if (!ctx.targetId().isEmpty()) {
            return KnowledgeTextNormalizer.normalizeId(ctx.targetId());
        }
        if (mainHand.isUnknown()) {
            acc.unknownReasons.add("main_hand_unknown");
            acc.unknownReasons.addAll(mainHand.unknownFields());
            acc.forceUnknown("main_hand_capture", "main_hand_unknown");
        } else if (mainHand.isEmptyHand()) {
            acc.unknownReasons.add("no_item_specified_and_main_hand_empty");
            acc.contextNotices.add("未指定物品且当前主手为空手。");
        }
        return "";
    }

    private String resolveSubjectQueryQuiet(TurnGameContextCapture ctx, QuestionAnalysis analysis) {
        if (!analysis.explicitSubjectQuery().isEmpty()) {
            return analysis.explicitSubjectQuery();
        }
        if (ctx.mainHand().isPresent() && !ctx.mainHand().mainHandItem().empty()) {
            return KnowledgeTextNormalizer.normalizeId(ctx.mainHand().mainHandItem().itemId());
        }
        if (!ctx.targetId().isEmpty()) {
            return KnowledgeTextNormalizer.normalizeId(ctx.targetId());
        }
        return "";
    }

    private String lookupAndResolvePrimarySubject(String subject, EvidenceAccumulator acc) {
        String norm = KnowledgeTextNormalizer.normalizeId(subject);
        if (norm.startsWith("#")) {
            return "#" + ItemIdentity.normalizeTagId(norm);
        }
        ModpackKnowledgePort.ItemLookupResult lookup = knowledgePort.inspectItem(
                subject, Math.min(4, KnowledgeEvidenceBundle.MAX_MATCHED_ITEMS));
        absorbFreshnessAndCompleteness(lookup.freshness(), lookup.completeness(), acc);
        for (ItemIdentity item : lookup.items()) {
            acc.addMatchedItem(item);
        }
        if (!lookup.items().isEmpty()) {
            for (ItemIdentity item : lookup.items()) {
                if (item.itemId().equals(norm)) {
                    return item.itemId();
                }
            }
            return lookup.items().get(0).itemId();
        }
        return norm;
    }

    private void lookupAndAttachItems(String query, int limit, EvidenceAccumulator acc) {
        ModpackKnowledgePort.ItemLookupResult lookup = knowledgePort.inspectItem(query, limit);
        absorbFreshnessAndCompleteness(lookup.freshness(), lookup.completeness(), acc);
        for (ItemIdentity item : lookup.items()) {
            acc.addMatchedItem(item);
        }
    }

    private void computeAndAttachShortfalls(
            SessionContext session,
            TurnGameContextCapture ctx,
            List<RecipeRecord> recipes,
            EvidenceAccumulator acc) {
        int recipeCount = Math.min(MAX_RECIPES_FOR_SHORTFALL, recipes.size());
        List<RecipeRecord> selectedRecipes = recipes.subList(0, recipeCount);

        LinkedHashMap<RecipeRecord, List<GroupedIngredient>> groupedByRecipe = new LinkedHashMap<>();
        LinkedHashSet<String> queryTargets = new LinkedHashSet<>();
        Map<String, Set<String>> tagMembersMap = new LinkedHashMap<>();

        for (RecipeRecord recipe : selectedRecipes) {
            List<GroupedIngredient> grouped = groupRecipeInputs(recipe);
            groupedByRecipe.put(recipe, grouped);
            for (GroupedIngredient ing : grouped) {
                if (ing.customOrUnsupported) {
                    continue;
                }
                if (ing.tagId != null) {
                    queryTargets.add("#" + ing.tagId);
                    Set<String> members = new LinkedHashSet<>(knowledgePort.resolveTagMembers(ing.tagId, 64));
                    for (IngredientAlternative alt : ing.alternatives) {
                        if (!alt.itemId().isEmpty()) {
                            members.add(alt.itemId());
                        }
                    }
                    if (!members.isEmpty()) {
                        tagMembersMap.put(ing.tagId, Set.copyOf(members));
                    }
                } else {
                    for (IngredientAlternative alt : ing.alternatives) {
                        if (!alt.itemId().isEmpty()) {
                            queryTargets.add(alt.itemId());
                        }
                    }
                }
            }
        }

        List<AggregatedItemCount> counts = List.of();
        if (!queryTargets.isEmpty()) {
            counts = safeCountItems(session, ctx, queryTargets, tagMembersMap, acc);
            for (AggregatedItemCount c : counts) {
                acc.addItemCount(c);
            }
        }

        boolean carriedVerified = ctx.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        if (!carriedVerified) {
            acc.unknownReasons.add("carried_inventory_unknown");
            acc.unknownReasons.addAll(ctx.unknownFields());
        }

        for (Map.Entry<RecipeRecord, List<GroupedIngredient>> entry : groupedByRecipe.entrySet()) {
            RecipeRecord recipe = entry.getKey();
            String outputId = recipe.outputs().isEmpty() ? acc.resolvedSubjectId : recipe.outputs().get(0).itemId();
            int outputCount = recipe.outputs().isEmpty() ? 1 : Math.max(1, recipe.outputs().get(0).count());

            for (GroupedIngredient ing : entry.getValue()) {
                if (acc.shortfalls.size() >= KnowledgeEvidenceBundle.MAX_SHORTFALLS) {
                    acc.omittedReasons.add("shortfalls_bounded");
                    return;
                }
                if (ing.customOrUnsupported) {
                    acc.shortfalls.add(new MaterialShortfallEntry(
                            recipe.recipeId(),
                            outputId,
                            outputCount,
                            ing.label,
                            ing.requiredKey,
                            ing.requiredCount,
                            null,
                            null,
                            null,
                            null,
                            true,
                            "custom_ingredient_unsupported:" + ing.unsupportedReason));
                    continue;
                }

                MaterialShortfallEntry shortfall = computeGroupedShortfall(
                        recipe.recipeId(),
                        outputId,
                        outputCount,
                        ing,
                        ctx,
                        carriedVerified,
                        counts,
                        tagMembersMap);
                acc.shortfalls.add(shortfall);
            }
        }
    }

    private MaterialShortfallEntry computeGroupedShortfall(
            String recipeId,
            String outputId,
            int outputCount,
            GroupedIngredient ing,
            TurnGameContextCapture ctx,
            boolean carriedVerified,
            List<AggregatedItemCount> counts,
            Map<String, Set<String>> tagMembersMap) {
        boolean hasRequiredComponents = ing.alternatives.stream()
                .anyMatch(alt -> !alt.requiredComponents().isEmpty());

        if (hasRequiredComponents) {
            return computeComponentSensitiveShortfall(
                    recipeId, outputId, outputCount, ing, ctx, carriedVerified, counts);
        }

        Integer carriedSum = null;
        Integer accessibleSum = null;
        Integer historicalSum = null;
        boolean hasUnknown = !carriedVerified;
        LinkedHashSet<String> notes = new LinkedHashSet<>();

        if (ing.tagId != null) {
            String tagTarget = "#" + ing.tagId;
            AggregatedItemCount tagRow = findExactCountRow(counts, tagTarget);
            if (tagRow != null) {
                carriedSum = tagRow.verifiedCarriedCount();
                accessibleSum = tagRow.verifiedAccessibleStorageCount();
                historicalSum = tagRow.historicalObservedStorageCount();
                hasUnknown = hasUnknown || tagRow.hasUnknownSources();
                notes.addAll(tagRow.unknownReasons());
            } else {
                Set<String> allowedIds = tagMembersMap.getOrDefault(ing.tagId, Set.of());
                AggregateSum summed = sumMatchingItemRows(counts, allowedIds, carriedVerified);
                carriedSum = summed.carried;
                accessibleSum = summed.accessible;
                historicalSum = summed.historical;
                hasUnknown = hasUnknown || summed.hasUnknown;
                notes.addAll(summed.reasons);
            }
        } else {
            Set<String> allowedIds = new LinkedHashSet<>();
            for (IngredientAlternative alt : ing.alternatives) {
                if (!alt.itemId().isEmpty()) {
                    allowedIds.add(alt.itemId());
                }
            }
            AggregateSum summed = sumMatchingItemRows(counts, allowedIds, carriedVerified);
            carriedSum = summed.carried;
            accessibleSum = summed.accessible;
            historicalSum = summed.historical;
            hasUnknown = hasUnknown || summed.hasUnknown;
            notes.addAll(summed.reasons);
        }

        if (!carriedVerified) {
            carriedSum = null;
            notes.add("carried_inventory_unknown");
        }
        if (historicalSum != null && historicalSum > 0) {
            notes.add("historical_storage_not_counted_as_carried");
        }

        Integer missing = carriedSum == null ? null : Math.max(0, ing.requiredCount - carriedSum);
        return new MaterialShortfallEntry(
                recipeId,
                outputId,
                outputCount,
                ing.label,
                ing.requiredKey,
                ing.requiredCount,
                carriedSum,
                accessibleSum,
                historicalSum,
                missing,
                hasUnknown,
                String.join("; ", notes));
    }

    private MaterialShortfallEntry computeComponentSensitiveShortfall(
            String recipeId,
            String outputId,
            int outputCount,
            GroupedIngredient ing,
            TurnGameContextCapture ctx,
            boolean carriedVerified,
            List<AggregatedItemCount> counts) {
        Integer carriedCount = null;
        if (carriedVerified) {
            int sum = 0;
            for (ItemStackData stack : ctx.carriedInventory()) {
                if (matchesAnyAlternative(ing.alternatives, stack)) {
                    sum += stack.count();
                }
            }
            if (ctx.offHandItem() != null && matchesAnyAlternative(ing.alternatives, ctx.offHandItem())) {
                sum += ctx.offHandItem().count();
            }
            for (ItemStackData eq : ctx.equipmentAndAccessories()) {
                if (matchesAnyAlternative(ing.alternatives, eq)) {
                    sum += eq.count();
                }
            }
            carriedCount = sum;
        }

        Integer accessibleCount = null;
        if (ctx.openContainerNow() != null && ctx.openContainerNow().status() == EvidenceStatus.VERIFIED_CURRENT) {
            int openSum = 0;
            for (ItemStackData stack : ctx.openContainerNow().stacks()) {
                if (matchesAnyAlternative(ing.alternatives, stack)) {
                    openSum += stack.count();
                }
            }
            accessibleCount = openSum;
        }

        boolean hasUnknown = !carriedVerified;
        for (AggregatedItemCount row : counts) {
            if (row.hasUnknownSources()) {
                hasUnknown = true;
            }
        }
        Integer missing = carriedCount == null ? null : Math.max(0, ing.requiredCount - carriedCount);
        return new MaterialShortfallEntry(
                recipeId,
                outputId,
                outputCount,
                ing.label,
                ing.requiredKey,
                ing.requiredCount,
                carriedCount,
                accessibleCount,
                null,
                missing,
                hasUnknown,
                carriedVerified ? "component_sensitive_match" : "carried_inventory_unknown");
    }

    private static boolean matchesAnyAlternative(List<IngredientAlternative> alternatives, ItemStackData stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        for (IngredientAlternative alt : alternatives) {
            if (alt != null
                    && alt.itemId().equals(stack.itemId())
                    && KnowledgeTextNormalizer.matchesRequiredComponents(alt.requiredComponents(), stack)) {
                return true;
            }
        }
        return false;
    }

    private static AggregatedItemCount findExactCountRow(List<AggregatedItemCount> counts, String itemId) {
        for (AggregatedItemCount row : counts) {
            if (row != null && itemId.equalsIgnoreCase(row.itemId())) {
                return row;
            }
        }
        return null;
    }

    private static AggregateSum sumMatchingItemRows(
            List<AggregatedItemCount> counts,
            Set<String> allowedItemIds,
            boolean carriedVerified) {
        int carried = 0;
        boolean sawCarried = false;
        int accessible = 0;
        boolean sawAccessible = false;
        int historical = 0;
        boolean sawHistorical = false;
        boolean hasUnknown = false;
        LinkedHashSet<String> reasons = new LinkedHashSet<>();

        for (AggregatedItemCount row : counts) {
            if (row == null || !allowedItemIds.contains(row.itemId())) {
                continue;
            }
            if (row.verifiedCarriedCount() != null) {
                carried += row.verifiedCarriedCount();
                sawCarried = true;
            }
            if (row.verifiedAccessibleStorageCount() != null) {
                accessible += row.verifiedAccessibleStorageCount();
                sawAccessible = true;
            }
            if (row.historicalObservedStorageCount() != null) {
                historical += row.historicalObservedStorageCount();
                sawHistorical = true;
            }
            if (row.hasUnknownSources()) {
                hasUnknown = true;
                reasons.addAll(row.unknownReasons());
            }
        }

        Integer finalCarried = !carriedVerified ? null : (sawCarried ? carried : 0);
        Integer finalAccessible = sawAccessible ? accessible : null;
        Integer finalHistorical = sawHistorical ? historical : null;
        return new AggregateSum(finalCarried, finalAccessible, finalHistorical, hasUnknown, reasons);
    }

    private List<GroupedIngredient> groupRecipeInputs(RecipeRecord recipe) {
        Map<String, GroupedIngredientBuilder> grouped = new LinkedHashMap<>();
        int unsupportedIndex = 0;
        for (RecipeIngredientSpec spec : recipe.inputs()) {
            if (spec == null || RecipeIngredientSpec.KIND_EMPTY.equals(spec.kind())) {
                continue;
            }
            if (spec.customOrUnsupported() || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(spec.kind())) {
                String key = "unsupported#" + (unsupportedIndex++);
                String label = spec.rawSummary().isEmpty() ? "不支持的自定义原料" : spec.rawSummary();
                GroupedIngredientBuilder b = new GroupedIngredientBuilder(
                        key, null, List.of(), label, true, spec.unsupportedReason());
                b.count = spec.count();
                grouped.put(key, b);
                continue;
            }
            if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind()) && spec.tagId() != null) {
                String key = "tag:" + spec.tagId();
                GroupedIngredientBuilder b = grouped.computeIfAbsent(key, ignored ->
                        new GroupedIngredientBuilder(
                                "#" + spec.tagId(),
                                spec.tagId(),
                                spec.alternatives(),
                                "#" + spec.tagId(),
                                false,
                                ""));
                b.count += spec.count();
                continue;
            }
            String reqKey = canonicalIngredientGroupKey(spec);
            String label = buildIngredientLabel(spec);
            GroupedIngredientBuilder b = grouped.computeIfAbsent(reqKey, ignored ->
                    new GroupedIngredientBuilder(
                            reqKey,
                            null,
                            spec.alternatives(),
                            label,
                            false,
                            ""));
            b.count += spec.count();
        }

        List<GroupedIngredient> out = new ArrayList<>(grouped.size());
        for (GroupedIngredientBuilder b : grouped.values()) {
            out.add(b.build());
        }
        return out;
    }

    private static String canonicalIngredientGroupKey(RecipeIngredientSpec spec) {
        if (spec.alternatives().isEmpty()) {
            return spec.rawSummary().isEmpty() ? "unknown_slot_" + spec.slotIndex() : spec.rawSummary();
        }
        if (spec.alternatives().size() == 1) {
            IngredientAlternative alt = spec.alternatives().get(0);
            String comp = KnowledgeTextNormalizer.formatComponentBrief(alt.requiredComponents());
            return comp.isEmpty() ? alt.itemId() : alt.itemId() + " " + comp;
        }
        List<String> keys = new ArrayList<>(spec.alternatives().size());
        for (IngredientAlternative alt : spec.alternatives()) {
            keys.add(alt.itemId());
        }
        keys.sort(String::compareTo);
        return String.join("|", keys);
    }

    private static String buildIngredientLabel(RecipeIngredientSpec spec) {
        if (spec.alternatives().isEmpty()) {
            return spec.rawSummary().isEmpty() ? "unknown" : spec.rawSummary();
        }
        IngredientAlternative first = spec.alternatives().get(0);
        String base = first.displayName().isEmpty() ? first.itemId() : first.displayName();
        String comp = KnowledgeTextNormalizer.formatComponentBrief(first.requiredComponents());
        if (!comp.isEmpty()) {
            base = base + " " + comp;
        }
        if (spec.alternatives().size() > 1) {
            return base + " 等" + spec.alternatives().size() + "种";
        }
        return base;
    }

    private List<AggregatedItemCount> safeCountItems(
            SessionContext session,
            TurnGameContextCapture ctx,
            Collection<String> targetIdsOrTags,
            Map<String, Set<String>> tagMembers,
            EvidenceAccumulator acc) {
        List<AggregatedItemCount> results = inventoryPort.countItems(session, ctx, targetIdsOrTags, tagMembers);
        if (results == null) {
            acc.unknownReasons.add("inventory_count_unavailable");
            return List.of();
        }
        for (AggregatedItemCount count : results) {
            if (count != null && count.hasUnknownSources()) {
                acc.unknownReasons.addAll(count.unknownReasons());
            }
        }
        return results;
    }

    private void attachInventoryCountsForTargets(
            SessionContext session,
            TurnGameContextCapture ctx,
            Collection<String> targets,
            Map<String, Set<String>> tagMembers,
            EvidenceAccumulator acc) {
        List<AggregatedItemCount> counts = safeCountItems(session, ctx, targets, tagMembers, acc);
        for (AggregatedItemCount count : counts) {
            acc.addItemCount(count);
        }
    }

    private void attachContainersForItems(
            SessionContext session,
            TurnGameContextCapture ctx,
            Collection<String> itemIds,
            EvidenceAccumulator acc) {
        if (itemIds == null || itemIds.isEmpty()) {
            return;
        }
        for (String itemId : itemIds) {
            if (acc.relevantContainers.size() >= KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS) {
                break;
            }
            InventoryEvidenceSnapshot inv = inventoryPort.inspectInventory(
                    session, ctx, itemId, null, KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS, 8);
            if (inv == null) {
                continue;
            }
            acc.unknownReasons.addAll(inv.unknownReasons());
            acc.unsupportedMechanicsNotes.addAll(inv.unsupportedSystems());
            for (ObservedContainerRecord container : inv.containers()) {
                if (container != null && !DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(container)) {
                    acc.addContainer(container);
                }
            }
        }
    }

    private void attachContainersHoldingShortfallMaterials(
            SessionContext session,
            TurnGameContextCapture ctx,
            EvidenceAccumulator acc) {
        LinkedHashSet<String> neededItems = new LinkedHashSet<>();
        for (MaterialShortfallEntry entry : acc.shortfalls) {
            if (entry.missingFromCarried() == null || entry.missingFromCarried() > 0) {
                if (entry.requiredItemOrTag().startsWith("#")) {
                    neededItems.addAll(knowledgePort.resolveTagMembers(entry.requiredItemOrTag(), 8));
                } else if (entry.requiredItemOrTag().contains(":")) {
                    neededItems.add(entry.requiredItemOrTag().split(" ")[0]);
                }
            }
        }
        attachContainersForItems(session, ctx, neededItems, acc);
    }

    private static List<String> selectCountTargetIds(String rawSubject, List<ItemIdentity> matched) {
        if (matched.isEmpty()) {
            String norm = KnowledgeTextNormalizer.normalizeId(rawSubject);
            return norm.isEmpty() ? List.of() : List.of(norm);
        }
        int topScore = KnowledgeTextNormalizer.scoreItemMatch(rawSubject, matched.get(0));
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        for (ItemIdentity item : matched) {
            int score = KnowledgeTextNormalizer.scoreItemMatch(rawSubject, item);
            if (topScore >= 880 && score < 880) {
                break;
            }
            targets.add(item.itemId());
            if (targets.size() >= 4) {
                break;
            }
        }
        return List.copyOf(targets);
    }

    private static void summarizeContainerStacksDirectly(
            ObservedContainerRecord container, EvidenceAccumulator acc) {
        Map<String, List<ItemStackData>> grouped = new LinkedHashMap<>();
        for (ItemStackData stack : container.stacks()) {
            if (stack != null && !stack.isEmpty()) {
                grouped.computeIfAbsent(stack.variantKey(), k -> new ArrayList<>()).add(stack);
            }
        }
        boolean isLive = container.status() == EvidenceStatus.VERIFIED_CURRENT;
        boolean isHist = container.status() == EvidenceStatus.HISTORICAL_OBSERVATION;
        acc.totalMatched += grouped.size();
        int added = 0;
        for (List<ItemStackData> group : grouped.values()) {
            if (acc.itemCounts.size() >= KnowledgeEvidenceBundle.MAX_ITEM_COUNTS) {
                acc.omittedReasons.add("container_items_bounded");
                acc.hasIncompleteSignal = true;
                break;
            }
            ItemStackData first = group.get(0);
            int sum = 0;
            for (ItemStackData st : group) {
                sum += st.count();
            }
            acc.addItemCount(new AggregatedItemCount(
                    first.itemId(),
                    first.displayName(),
                    first.componentSignature(),
                    first.isComponentSensitive(),
                    null,
                    isLive ? sum : null,
                    isHist ? sum : null,
                    false,
                    List.of(),
                    container.observedAtMs()));
            added++;
        }
        acc.returnedMatched += added;
    }

    private void absorbRecipeResult(ModpackKnowledgePort.RecipeQueryResult result, EvidenceAccumulator acc) {
        absorbFreshnessAndCompleteness(result.freshness(), result.completeness(), acc);
        for (RecipeRecord recipe : result.recipes()) {
            acc.addRecipe(recipe);
        }
        acc.unsupportedMechanicsNotes.addAll(result.unsupportedMechanics());
    }

    private void absorbUsageResult(ModpackKnowledgePort.UsageQueryResult result, EvidenceAccumulator acc) {
        absorbFreshnessAndCompleteness(result.freshness(), result.completeness(), acc);
        for (ItemUsageEntry usage : result.usages()) {
            acc.addUsage(usage);
        }
        acc.unsupportedMechanicsNotes.addAll(result.unsupportedMechanics());
    }

    private static void absorbFreshnessAndCompleteness(
            DataFreshness freshness,
            CompletenessInfo completeness,
            EvidenceAccumulator acc) {
        if (freshness != null) {
            if (freshness.status() == EvidenceStatus.UNKNOWN) {
                acc.hasUnknownSignal = true;
                if (!freshness.unknownReason().isEmpty()) {
                    acc.unknownReasons.add(freshness.unknownReason());
                }
            } else if (freshness.status() == EvidenceStatus.INCOMPLETE) {
                acc.hasIncompleteSignal = true;
                if (!freshness.unknownReason().isEmpty()) {
                    acc.unknownReasons.add(freshness.unknownReason());
                }
            } else if (freshness.status() == EvidenceStatus.VERIFIED_CURRENT) {
                acc.markVerified(freshness.observedAtMs(), freshness.source());
            }
        }
        if (completeness != null) {
            acc.totalMatched += completeness.totalCount();
            acc.returnedMatched += completeness.returnedCount();
            acc.omittedReasons.addAll(completeness.omittedReasons());
            acc.unsupportedCategories.addAll(completeness.unsupportedCategories());
            if (completeness.truncated()) {
                acc.hasIncompleteSignal = true;
            }
        }
    }

    private static boolean hasRestrictedContainerFlag(List<String> unknownFields) {
        for (String field : unknownFields) {
            String low = field == null ? "" : field.toLowerCase(Locale.ROOT);
            if (low.contains("unopened_loot") || low.contains("unauthorized_container") || low.contains("unexplored")) {
                return true;
            }
        }
        return false;
    }

    private record AggregateSum(
            Integer carried,
            Integer accessible,
            Integer historical,
            boolean hasUnknown,
            Set<String> reasons) {}

    private record GroupedIngredient(
            String requiredKey,
            String tagId,
            List<IngredientAlternative> alternatives,
            String label,
            int requiredCount,
            boolean customOrUnsupported,
            String unsupportedReason) {}

    private static final class GroupedIngredientBuilder {
        final String requiredKey;
        final String tagId;
        final List<IngredientAlternative> alternatives;
        final String label;
        final boolean customOrUnsupported;
        final String unsupportedReason;
        int count = 0;

        GroupedIngredientBuilder(
                String requiredKey,
                String tagId,
                List<IngredientAlternative> alternatives,
                String label,
                boolean customOrUnsupported,
                String unsupportedReason) {
            this.requiredKey = requiredKey;
            this.tagId = tagId;
            this.alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
            this.label = label;
            this.customOrUnsupported = customOrUnsupported;
            this.unsupportedReason = unsupportedReason;
        }

        GroupedIngredient build() {
            return new GroupedIngredient(
                    requiredKey, tagId, alternatives, label, Math.max(1, count), customOrUnsupported, unsupportedReason);
        }
    }

    private static final class EvidenceAccumulator {
        final String queryKind;
        final long fallbackNowMs;
        String resolvedSubjectId = "";
        final Map<String, ItemIdentity> matchedItems = new LinkedHashMap<>();
        final Map<String, RecipeRecord> recipes = new LinkedHashMap<>();
        final Map<String, ItemUsageEntry> usages = new LinkedHashMap<>();
        final List<MaterialShortfallEntry> shortfalls = new ArrayList<>();
        final Map<String, AggregatedItemCount> itemCounts = new LinkedHashMap<>();
        final Map<String, ObservedContainerRecord> relevantContainers = new LinkedHashMap<>();
        final List<ProgressionEntry> publicProgression = new ArrayList<>();
        boolean hasUnknownVisibilityProgression = false;
        final LinkedHashSet<String> unsupportedMechanicsNotes = new LinkedHashSet<>();
        final LinkedHashSet<String> unknownReasons = new LinkedHashSet<>();
        final LinkedHashSet<String> contextNotices = new LinkedHashSet<>();
        final LinkedHashSet<String> omittedReasons = new LinkedHashSet<>();
        final LinkedHashSet<String> unsupportedCategories = new LinkedHashSet<>();

        boolean forceUnknown = false;
        boolean forceHistorical = false;
        boolean hasUnknownSignal = false;
        boolean hasIncompleteSignal = false;
        boolean hasVerifiedSignal = false;
        Long observedAtMs = null;
        String source = "turn_evidence_provider";
        String unknownReasonPrimary = "";
        int totalMatched = 0;
        int returnedMatched = 0;

        EvidenceAccumulator(String queryKind, long fallbackNowMs) {
            this.queryKind = queryKind;
            this.fallbackNowMs = fallbackNowMs > 0L ? fallbackNowMs : System.currentTimeMillis();
        }

        void addMatchedItem(ItemIdentity item) {
            if (item != null && matchedItems.size() < KnowledgeEvidenceBundle.MAX_MATCHED_ITEMS) {
                matchedItems.putIfAbsent(item.itemId(), item);
            }
        }

        void addRecipe(RecipeRecord recipe) {
            if (recipe != null && recipes.size() < KnowledgeEvidenceBundle.MAX_RECIPES) {
                recipes.putIfAbsent(recipe.recipeId(), recipe);
            }
        }

        void addUsage(ItemUsageEntry usage) {
            if (usage != null && usages.size() < KnowledgeEvidenceBundle.MAX_USAGES) {
                usages.putIfAbsent(usage.recipeId() + "|" + usage.roleInRecipe(), usage);
            }
        }

        void addItemCount(AggregatedItemCount count) {
            if (count != null && itemCounts.size() < KnowledgeEvidenceBundle.MAX_ITEM_COUNTS) {
                itemCounts.putIfAbsent(count.itemId() + "|" + count.componentSignature(), count);
            }
        }

        void addContainer(ObservedContainerRecord container) {
            if (container != null && relevantContainers.size() < KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS) {
                relevantContainers.putIfAbsent(container.identity().canonicalKey(), container);
            }
        }

        void forceUnknown(String src, String reason) {
            this.forceUnknown = true;
            this.source = src;
            this.unknownReasonPrimary = reason;
        }

        void preferHistorical(Long observedAt, String src) {
            this.forceHistorical = true;
            this.observedAtMs = observedAt;
            this.source = src;
        }

        void markVerified(Long observedAt, String src) {
            this.hasVerifiedSignal = true;
            if (observedAt != null && observedAt > 0L) {
                this.observedAtMs = observedAt;
            }
            if (src != null && !src.isBlank()) {
                this.source = src;
            }
        }

        KnowledgeEvidenceBundle build() {
            DataFreshness freshness;
            if (forceUnknown) {
                freshness = DataFreshness.unknown(source, unknownReasonPrimary);
            } else if (forceHistorical) {
                freshness = DataFreshness.historical(
                        observedAtMs == null ? 0L : observedAtMs,
                        System.currentTimeMillis(),
                        source);
            } else if (hasUnknownSignal && !hasVerifiedSignal && matchedItems.isEmpty() && recipes.isEmpty()
                    && usages.isEmpty() && itemCounts.isEmpty()) {
                String reason = unknownReasons.isEmpty() ? "evidence_unknown" : unknownReasons.iterator().next();
                freshness = DataFreshness.unknown(source, reason);
            } else if (hasIncompleteSignal || !unknownReasons.isEmpty() || !unsupportedMechanicsNotes.isEmpty()) {
                String reason = !unknownReasons.isEmpty()
                        ? String.join(",", unknownReasons)
                        : (!unsupportedMechanicsNotes.isEmpty() ? "partial_modpack_mechanics" : "bounded_results");
                freshness = DataFreshness.incomplete(
                        observedAtMs == null ? fallbackNowMs : observedAtMs, source, reason);
            } else if (hasVerifiedSignal) {
                freshness = DataFreshness.verifiedCurrent(
                        observedAtMs == null ? fallbackNowMs : observedAtMs, source);
            } else {
                freshness = DataFreshness.verifiedCurrent(fallbackNowMs, source);
            }

            int returned = Math.max(
                    returnedMatched,
                    matchedItems.size() + recipes.size() + usages.size() + itemCounts.size() + relevantContainers.size());
            int total = Math.max(totalMatched, returned);
            CompletenessInfo completeness = CompletenessInfo.bounded(
                    total,
                    returned,
                    List.copyOf(omittedReasons),
                    List.copyOf(unsupportedCategories));

            return new KnowledgeEvidenceBundle(
                    queryKind,
                    resolvedSubjectId,
                    freshness,
                    completeness,
                    List.copyOf(matchedItems.values()),
                    List.copyOf(recipes.values()),
                    List.copyOf(usages.values()),
                    List.copyOf(shortfalls),
                    List.copyOf(itemCounts.values()),
                    List.copyOf(relevantContainers.values()),
                    List.copyOf(publicProgression),
                    hasUnknownVisibilityProgression,
                    List.copyOf(unsupportedMechanicsNotes),
                    List.copyOf(unknownReasons),
                    List.copyOf(contextNotices));
        }
    }
}
