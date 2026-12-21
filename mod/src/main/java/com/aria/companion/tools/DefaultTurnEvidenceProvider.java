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
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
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
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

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

    private static final int MAX_RECIPES_FOR_SHORTFALL = 4;
    private static final int MAX_WIRE_NOTICE_CHARS = 140;
    private static final int SHORTFALL_SNAPSHOT_MAX_CONTAINERS = 64;
    private static final int SHORTFALL_SNAPSHOT_MAX_ITEMS = 256;
    private static final Pattern TRIVIAL_FROM_BLOCK_PATTERN =
            Pattern.compile(".*_from_[a-z0-9_]+_block$");
    private static final Pattern TRIVIAL_FROM_NUGGETS_PATTERN =
            Pattern.compile(".*_from_[a-z0-9_]+_nuggets$");
    private static final Pattern WHITESPACE_SPLIT_PATTERN = Pattern.compile("\\s+");
    private static final Pattern SIGHT_HELD_ITEM_CUE_PATTERN = Pattern.compile(
            "(?:手里|手上|手中|手头|主手|拿着|握着|手持)"
                    + "|\\b(?:in\\s+(?:my\\s+|the\\s+)?(?:main\\s+)?hand|holding|held\\s+item|am\\s+i\\s+holding|i\\s*(?:'m|\\s+am)\\s+holding)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SIGHT_NON_SIGHT_GENERAL_CUE_PATTERN = Pattern.compile(
            "\\bis\\s+it\\s+safe\\s+to\\b"
                    + "|\\b(?:this|that|the)\\s+(?:mod|modpack|pack|place|area|region|biome|dimension|world|server|game|nether|end|overworld)\\b"
                    + "|(?:这个|那个|这|那)(?:模组|整合包|地方|区域|附近|(?:生物)?群系|结构|建筑|村子|村庄|维度|世界|游戏)"
                    + "|哪个.*更"
                    + "|有什么.*(?:生物|怪物)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SIGHT_WEAPON_OR_TOOL_CUE_PATTERN = Pattern.compile(
            "(?:武器|剑|镐|斧|装备|工具)"
                    + "|\\b(?:weapons?|swords?|pickaxes?|axes?|shovels?|hoes?|armor|tools?)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SIGHT_EXPLICIT_ENTITY_NOUN_PATTERN = Pattern.compile(
            "(?:生物|怪物|动物|实体)"
                    + "|\\b(?:creature|mob|entity|monster|animal|beast|critter|boss|npc)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SIGHT_DANGER_OR_STATE_CUE_PATTERN = Pattern.compile(
            "(?:危险|安全|威胁|伤害|厉害|强吗|能打|打得过|攻击|敌意|敌对|主动|多少血|血量|生命值|属性|状态)"
                    + "|\\b(?:dangerous|danger|threat|threatening|safe|harmful|deadly|hostile|aggressive|attack(?:ing)?|health|hp|status|stats)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SIGHT_DEICTIC_TARGET_PATTERN = Pattern.compile(
            "\\b(?:this|that)\\s+(?:creature|mob|entity|monster|animal|beast|critter|boss|npc|guy|thing|target|block|machine|chest|spawner|object)\\b"
                    + "|\\b(?:looking\\s+at|aiming\\s+at|pointing\\s+at|in\\s+front(?:\\s+of\\s+(?:me|us))?|ahead\\s+of\\s+(?:me|us)|under\\s+(?:my\\s+)?crosshair|pinned\\s+(?:target|creature|mob|entity|block))\\b"
                    + "|\\b(?:nearby|around|next\\s+to|beside|over\\s+there)\\b.{0,20}\\b(?:creature|mob|entity|monster|animal|beast|critter|boss|npc)\\b"
                    + "|(?:(?:这个|那个)\\s*(?:生物|怪物|怪|动物|实体|boss|方块|机器|装置|箱子|容器|目标|东西)"
                    + "|(?:这只|那只|这头|那头|这条|那条|这台|那台|这块|那块|这东西|那东西)\\s*(?:生物|怪物|怪|动物|实体|boss|方块|机器|装置|箱子|容器|东西)?"
                    + "|(?:面前|眼前|前面|正前方|准星|锁定|对准|看着|看向|盯着|瞄准).{0,8}(?:这个|那个|这只|那只|生物|怪物|怪|动物|实体|方块|机器|目标|它)"
                    + "|(?:旁边|附近|周围|那边|左边|右边|身后|旁侧|左侧|右侧|背后).{0,10}(?:生物|怪物|怪|动物|实体|boss)"
                    + "|(?:它|这个|那个)(?:危不危险|危险吗|安全吗|有敌意吗|会攻击吗|多少血|血量多少|状态怎么样))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final String[] EXPLORATION_OR_ADVICE_MARKERS = {
        "what should i do next",
        "what to do next",
        "where should i go",
        "remember seeing",
        "saw earlier",
        "been to",
        "visited",
        "ruins",
        "ruin",
        "biome",
        "structure",
        "landmark",
        "explore",
        "discovered",
        "encounter",
        "saw together",
        "seen together",
        "looked at together",
        "finished exploring",
        "that battle",
        "that fight",
        "ambush",
        "did you see",
        "you saw",
        "接下来",
        "下一步",
        "该做什么",
        "探索",
        "探完",
        "搜完",
        "遗迹",
        "遗址",
        "废墟",
        "群系",
        "结构",
        "地标",
        "见过什么",
        "见过",
        "去过哪",
        "去过",
        "发现过",
        "之前看",
        "以前看",
        "一起看",
        "看过",
        "之前遇到",
        "之前碰到",
        "遇到过",
        "刚才那场",
        "刚刚那场",
        "战斗",
        "伏击",
        "遭遇",
        "你都看到",
        "你都看见",
        "你看到了",
        "你看见了",
        "还记得"
    };

    private final ModpackKnowledgePort knowledgePort;
    private final InventoryAwarenessPort inventoryPort;
    private final InformationVisibilityPolicy visibilityPolicy;
    private final ProgressionSupplier progressionSupplier;
    private final ExternalKnowledgeLookupPort externalLookupPort;
    private final ExplorationObservationPort explorationPort;
    private volatile int lastInspectInventoryForItemsCalls;
    private volatile int lastCountItemsCalls;

    public DefaultTurnEvidenceProvider(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy) {
        this(knowledgePort, inventoryPort, visibilityPolicy, (s, m, c) -> List.of(), null, null);
    }

    public DefaultTurnEvidenceProvider(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            ProgressionSupplier progressionSupplier) {
        this(knowledgePort, inventoryPort, visibilityPolicy, progressionSupplier, null, null);
    }

    public DefaultTurnEvidenceProvider(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            ProgressionSupplier progressionSupplier,
            ExternalKnowledgeLookupPort externalLookupPort,
            ExplorationObservationPort explorationPort) {
        this.knowledgePort = Objects.requireNonNull(knowledgePort, "knowledgePort");
        this.inventoryPort = Objects.requireNonNull(inventoryPort, "inventoryPort");
        this.visibilityPolicy = Objects.requireNonNull(visibilityPolicy, "visibilityPolicy");
        this.progressionSupplier = progressionSupplier == null ? (s, m, c) -> List.of() : progressionSupplier;
        this.externalLookupPort = externalLookupPort == null
                ? new DefaultExternalKnowledgeLookupService()
                : externalLookupPort;
        this.explorationPort = explorationPort;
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

    /** Package-private deterministic work counter for Step 3 regression tests. */
    int lastInspectInventoryForItemsCalls() {
        return lastInspectInventoryForItemsCalls;
    }

    /** Package-private deterministic work counter for Step 3 regression tests. */
    int lastCountItemsCalls() {
        return lastCountItemsCalls;
    }

    @Override
    public KnowledgeEvidenceBundle resolveEvidence(
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext) {
        this.lastInspectInventoryForItemsCalls = 0;
        this.lastCountItemsCalls = 0;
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
        ObjectTargetingResolver.TargetingAnalysis targetingAnalysis =
                ObjectTargetingResolver.analyze(playerMessage, knowledgePort);
        boolean sightDangerOrState = isSightTargetDangerOrStateQuestion(
                playerMessage, analysis, targetingAnalysis);
        boolean useTargetingFlow = !sightDangerOrState
                && shouldUseTargetingFlow(analysis, targetingAnalysis, playerMessage, ctx);
        String bundleQueryKind;
        if (sightDangerOrState) {
            bundleQueryKind = resolveSightDangerQueryKind(targetingAnalysis, ctx);
        } else if (useTargetingFlow) {
            bundleQueryKind = targetingAnalysis.compatibleQueryKind();
        } else {
            bundleQueryKind = analysis.kind().name();
        }

        EvidenceAccumulator acc = new EvidenceAccumulator(bundleQueryKind, ctx.capturedAtMs());
        gatherProgression(session, playerMessage, ctx, acc);

        if (sightDangerOrState) {
            resolveSightTargetDangerOrState(session, ctx, playerMessage, targetingAnalysis, acc);
        } else if (useTargetingFlow) {
            resolveObjectTargeting(session, ctx, playerMessage, analysis, targetingAnalysis, acc);
        } else {
            switch (analysis.kind()) {
                case HELD_ITEM -> resolveHeldItem(session, ctx, analysis, acc);
                case ITEM_USES -> {
                    resolveItemUses(session, ctx, analysis, acc);
                    enrichSubjectPerceptionAndLookup(ctx, acc, "item_uses");
                }
                case CRAFTING_RECIPE -> {
                    resolveCraftingOrShortfall(session, ctx, analysis, acc, true);
                    if (acc.recipes.isEmpty() && !acc.resolvedSubjectId.isEmpty() && !acc.resolvedSubjectId.startsWith("#")) {
                        attachExternalLookupForSubject(ctx, acc.resolvedSubjectId, "missing_local_recipe", acc);
                    }
                }
                case MATERIAL_SHORTFALL -> resolveCraftingOrShortfall(session, ctx, analysis, acc, false);
                case ITEM_COUNT -> resolveItemCount(session, ctx, analysis, acc);
                case CHEST_CONTENTS -> resolveChestContents(session, ctx, acc);
                case MACHINE_PROCESSING -> {
                    resolveMachineProcessing(session, ctx, analysis, acc);
                    enrichSubjectPerceptionAndLookup(ctx, acc, "machine_processing");
                }
                case PROCESS_HEATING -> resolveProcessHeating(session, ctx, playerMessage, analysis, acc);
                case OUTPUT_PROBABILITY -> resolveOutputProbability(session, ctx, analysis, acc);
                case RECIPE_DIAGNOSIS -> resolveRecipeDiagnosis(session, ctx, analysis, acc);
                case GENERAL_MODPACK -> resolveGeneral(session, playerMessage, ctx, analysis, acc);
            }
        }

        appendCurrentLocationNotice(playerMessage, ctx, acc);

        if (shouldAttachExplorationObservations(playerMessage, analysis, targetingAnalysis)) {
            attachExplorationObservations(session, playerMessage, ctx, acc);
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

        if (acc.usages.isEmpty() && !isKnowledgeIndexReady()) {
            appendIndexNotReadyNotice(acc);
        }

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
        if (recipeRes.recipes().isEmpty() && knowledgePort instanceof LocalModpackKnowledgeService svc) {
            long pubBefore = knowledgePort.publishedGeneration();
            RecipeRecord byId = svc.findRecipeById(resolvedId);
            if (byId != null) {
                acc.addRecipe(byId);
                acc.unsupportedMechanicsNotes.addAll(byId.unsupportedMechanics());
                markRecipeByIdFreshness(ctx, pubBefore, acc);
            }
        }
        absorbRecipeResultSorted(recipeRes, acc, craftingPreferenceFor(resolvedId));

        List<RecipeRecord> activeRecipes = List.copyOf(acc.recipes.values());
        if (!activeRecipes.isEmpty()) {
            ShortfallMissingTargets missingTargets =
                    computeAndAttachShortfalls(session, ctx, activeRecipes, acc);
            if (!primaryRecipeFocus && acc.relevantContainers.isEmpty()) {
                attachContainersHoldingShortfallMaterials(session, ctx, missingTargets, acc);
            }
            attachProcessAndPhase6Context(activeRecipes, acc, false);
        } else if (isKnowledgeIndexReady()) {
            ItemIdentity matchedItem = acc.matchedItems.get(resolvedId);
            String displayNameOrId = (matchedItem != null && !matchedItem.displayName().isBlank())
                    ? matchedItem.displayName()
                    : resolvedId;
            acc.contextNotices.add(truncateNotice(
                    "当前已加载配方中未查到「" + displayNameOrId
                            + "」的配方（可用自然口吻说明没查到，若需可再核对物品ID）。"));
        } else {
            appendIndexNotReadyNotice(acc);
        }
    }

    private void resolveMachineProcessing(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        String subject = resolveSubjectPreferringTarget(ctx, analysis, acc);
        if (subject.isEmpty()) {
            return;
        }
        String resolvedId = lookupAndResolvePrimarySubject(subject, acc);
        acc.resolvedSubjectId = resolvedId;

        int totalMatched = 0;
        if (knowledgePort instanceof LocalModpackKnowledgeService svc) {
            ModpackKnowledgePort.RecipeQueryResult res = svc.findRecipesByMachineOrProcess(
                    subject, true, KnowledgeEvidenceBundle.MAX_RECIPES);
            if (res.recipes().isEmpty() && !resolvedId.equals(subject)) {
                res = svc.findRecipesByMachineOrProcess(
                        resolvedId, true, KnowledgeEvidenceBundle.MAX_RECIPES);
            }
            absorbRecipeResult(res, acc);
            totalMatched = res.completeness().totalCount();
        } else {
            ModpackKnowledgePort.UsageQueryResult usageRes = knowledgePort.findItemUses(
                    resolvedId, true, KnowledgeEvidenceBundle.MAX_USAGES);
            absorbUsageResult(usageRes, acc);
            totalMatched = usageRes.completeness().totalCount();
        }

        // Phase 6 Concept 5 & 6: machine ownership, placement, power/SU, and executability remain UNKNOWN.
        acc.unknownReasons.add("machine_ownership_and_runtime_state_unknown");
        List<RecipeRecord> matched = List.copyOf(acc.recipes.values());
        if (matched.isEmpty()) {
            if (isKnowledgeIndexReady()) {
                acc.contextNotices.add("未在已加载配方中找到机器「" + resolvedId + "」对应的加工配方。");
            } else {
                appendIndexNotReadyNotice(acc);
            }
            return;
        }
        acc.contextNotices.add("已查到机器/工序「" + resolvedId + "」的配方结构（共 "
                + Math.max(totalMatched, matched.size()) + " 条，展示前 " + matched.size() + " 条）。");
        attachProcessAndPhase6Context(matched, acc, false);
    }

    private void resolveProcessHeating(
            SessionContext session,
            TurnGameContextCapture ctx,
            String playerMessage,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        List<RecipeRecord> matched = resolveRecipesForProcessQuestion(ctx, analysis, acc, HEATING_RECIPE_PREFERENCE);
        if (matched.isEmpty()) {
            if (isKnowledgeIndexReady()) {
                acc.unknownReasons.add("recipe_not_found_for_heat_check");
                acc.contextNotices.add("未找到匹配的加工配方，无法确认是否需要加热。");
            } else {
                appendIndexNotReadyNotice(acc);
            }
            return;
        }

        boolean anyUnknownHeat = false;
        boolean anySuperheated = false;
        boolean anyHeated = false;
        boolean anyHeatSource = false;
        boolean anyModdedOrPartial = false;
        for (RecipeRecord recipe : matched) {
            if (recipe.supportLevel() != RecipeSupportLevel.SUPPORTED || !recipe.recipeType().startsWith("minecraft:")) {
                anyModdedOrPartial = true;
            }
            RecipeProcessMetadata meta = recipe.processMetadata();
            if (hasUnknownHeatRequirement(recipe)) {
                anyUnknownHeat = true;
            }
            String heat = meta.heatRequirement();
            if (RecipeProcessMetadata.HEAT_SUPERHEATED.equalsIgnoreCase(heat)) {
                anySuperheated = true;
            } else if (RecipeProcessMetadata.HEAT_HEATED.equalsIgnoreCase(heat)) {
                anyHeated = true;
            } else if (RecipeProcessMetadata.HEAT_BLOCK_SOURCE.equalsIgnoreCase(heat)) {
                anyHeatSource = true;
            }
            for (RecipeStageSpec stage : meta.stages()) {
                if (stage == null) {
                    continue;
                }
                String sh = stage.heatRequirement();
                if (RecipeProcessMetadata.HEAT_SUPERHEATED.equalsIgnoreCase(sh)) {
                    anySuperheated = true;
                } else if (RecipeProcessMetadata.HEAT_HEATED.equalsIgnoreCase(sh)) {
                    anyHeated = true;
                } else if (RecipeProcessMetadata.HEAT_BLOCK_SOURCE.equalsIgnoreCase(sh)) {
                    anyHeatSource = true;
                }
            }
        }

        boolean anyConfirmedHeat = anySuperheated || anyHeated || anyHeatSource;
        if (anySuperheated) {
            acc.unknownReasons.add("machine_runtime_heat_state_unknown");
            acc.contextNotices.add("该配方需要超级加热（SUPERHEATED，例如烈焰蛋糕供给烈焰人燃烧室）。当前热源状态与燃料为 UNKNOWN。");
        } else if (anyHeated) {
            acc.unknownReasons.add("machine_runtime_heat_state_unknown");
            acc.contextNotices.add("该配方需要加热（HEATED，例如 Create 烈焰人燃烧室 KINDLED 状态）。当前热源状态与燃料为 UNKNOWN。");
        } else if (anyHeatSource) {
            acc.unknownReasons.add("machine_runtime_heat_state_unknown");
            acc.contextNotices.add("该配方需要下方热源方块（HEAT_SOURCE_REQUIRED，如厨锅下方炉灶/营火）。当前热源摆放状态为 UNKNOWN。");
        } else if (!anyUnknownHeat) {
            acc.contextNotices.add("已检索配方的热源需求为 NONE（配方结构未要求额外加热条件）。");
        }
        if (anyUnknownHeat) {
            acc.unknownReasons.add("heat_requirement_unknown");
            if (anyConfirmedHeat) {
                acc.contextNotices.add("另存在未能解析热源字段的配方或步骤，混合结果中部分热源需求为 UNKNOWN。");
            } else {
                acc.contextNotices.add("部分配方未能解析热源字段，热源需求为 UNKNOWN。");
            }
        }
        if (anyModdedOrPartial) {
            acc.unknownReasons.add("machine_ownership_and_runtime_state_unknown");
        }
        if (asksCraftingOrMaterials(playerMessage)) {
            computeAndAttachShortfalls(session, ctx, matched, acc);
        }
    }

    private static boolean asksCraftingOrMaterials(String playerMessage) {
        if (playerMessage == null || playerMessage.isBlank()) {
            return false;
        }
        String low = playerMessage.toLowerCase(Locale.ROOT);
        return low.contains("how do i make")
                || low.contains("how to make")
                || low.contains("how do i craft")
                || low.contains("how to craft")
                || low.contains("how do i get")
                || low.contains("how to get")
                || low.contains("missing")
                || low.contains("shortfall")
                || low.contains("怎么做")
                || low.contains("怎么合成")
                || low.contains("还差")
                || low.contains("缺什么");
    }

    private void resolveOutputProbability(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        List<RecipeRecord> matched = resolveRecipesForProcessQuestion(ctx, analysis, acc, PROBABILITY_RECIPE_PREFERENCE);
        if (matched.isEmpty()) {
            if (isKnowledgeIndexReady()) {
                acc.unknownReasons.add("recipe_not_found_for_probability_check");
                acc.contextNotices.add("未找到匹配配方，无法确认产物是否为必出或概率产出。");
            } else {
                appendIndexNotReadyNotice(acc);
            }
            return;
        }

        boolean anyModdedOrPartial = false;
        boolean anyUnknownProb = false;
        for (RecipeRecord recipe : matched) {
            if (recipe.supportLevel() != RecipeSupportLevel.SUPPORTED || !recipe.recipeType().startsWith("minecraft:")) {
                anyModdedOrPartial = true;
            }
        }
        RecipeRecord primary = matched.get(0);
        for (RecipeOutputSpec out : primary.outputs()) {
            if (out == null) {
                continue;
            }
            if (out.dynamicOrEmpty() || RecipeOutputSpec.PROB_UNKNOWN.equals(out.probabilityKind())) {
                anyUnknownProb = true;
                acc.contextNotices.add("产物「" + (out.displayName().isEmpty() ? primary.recipeId() : out.displayName())
                        + "」概率未知（DYNAMIC/UNKNOWN）。");
            } else if (out.isGuaranteed()) {
                acc.contextNotices.add("产物「" + out.itemId() + "」为必出（GUARANTEED, 100%）。");
            } else if (RecipeOutputSpec.PROB_WEIGHTED_RESULT.equals(out.probabilityKind())) {
                long pct = Math.round(out.chance() * 100.0d);
                acc.contextNotices.add("产物「" + out.itemId() + "」为加权结果池产物（WEIGHTED_RESULT, 归一化权重 "
                        + pct + "%），非必出。");
            } else {
                long pct = Math.round(out.chance() * 100.0d);
                acc.contextNotices.add("产物「" + out.itemId() + "」为独立概率副产物（CHANCE, 概率 "
                        + pct + "%），非必出。");
            }
        }
        if (anyUnknownProb) {
            acc.unknownReasons.add("output_probability_unknown");
        }
        if (anyModdedOrPartial) {
            acc.unknownReasons.add("machine_ownership_and_runtime_state_unknown");
        }
    }

    private void resolveRecipeDiagnosis(
            SessionContext session,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        List<RecipeRecord> matched = resolveRecipesForProcessQuestion(ctx, analysis, acc, CRAFTING_RECIPE_PREFERENCE);
        if (matched.isEmpty()) {
            if (isKnowledgeIndexReady()) {
                acc.unknownReasons.add("recipe_not_found_for_diagnosis");
                acc.contextNotices.add("未找到匹配配方；请检查数据包是否移除/覆盖该配方或使用了未支持的自定义序列化器。");
            } else {
                appendIndexNotReadyNotice(acc);
            }
            return;
        }
        ShortfallMissingTargets missingTargets = computeAndAttachShortfalls(session, ctx, matched, acc);
        if (acc.relevantContainers.isEmpty()) {
            attachContainersHoldingShortfallMaterials(session, ctx, missingTargets, acc);
        }
        attachProcessAndPhase6Context(matched, acc, true);
    }

    private List<RecipeRecord> resolveRecipesForProcessQuestion(
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc,
            Comparator<RecipeRecord> preferenceComparator) {
        String subject = resolveSubjectQuery(ctx, analysis, acc);
        if (subject.isEmpty()) {
            return List.of();
        }
        String normSubject = KnowledgeTextNormalizer.normalizeId(subject);
        if (knowledgePort instanceof LocalModpackKnowledgeService svc) {
            long pubBefore = knowledgePort.publishedGeneration();
            RecipeRecord byId = svc.findRecipeById(normSubject);
            if (byId != null) {
                acc.resolvedSubjectId = byId.recipeId();
                acc.addRecipe(byId);
                acc.unsupportedMechanicsNotes.addAll(byId.unsupportedMechanics());
                markRecipeByIdFreshness(ctx, pubBefore, acc);
                return List.of(byId);
            }
        }

        String resolvedId = lookupAndResolvePrimarySubject(subject, acc);
        acc.resolvedSubjectId = resolvedId;

        ModpackKnowledgePort.RecipeQueryResult byOutput = knowledgePort.findRecipes(
                resolvedId, true, KnowledgeEvidenceBundle.MAX_RECIPES);
        if (byOutput.recipes().size() > 1 && subject.contains(" ")) {
            String[] words = WHITESPACE_SPLIT_PATTERN.split(KnowledgeTextNormalizer.normalizeLookup(subject));
            if (words.length >= 2) {
                List<RecipeRecord> narrowed = byOutput.recipes().stream()
                        .filter(r -> matchesAllSubjectWords(r, words))
                        .toList();
                if (!narrowed.isEmpty()) {
                    absorbFreshnessAndCompleteness(byOutput.freshness(), byOutput.completeness(), acc);
                    List<RecipeRecord> sorted = sortWithPreference(narrowed, preferenceComparator);
                    for (RecipeRecord r : sorted) {
                        acc.addRecipe(r);
                        acc.unsupportedMechanicsNotes.addAll(r.unsupportedMechanics());
                    }
                    return List.copyOf(acc.recipes.values());
                }
            }
        }
        absorbRecipeResultSorted(byOutput, acc, preferenceComparator);
        if (!acc.recipes.isEmpty()) {
            return List.copyOf(acc.recipes.values());
        }

        if (knowledgePort instanceof LocalModpackKnowledgeService svc) {
            ModpackKnowledgePort.RecipeQueryResult byProc = svc.findRecipesByMachineOrProcess(
                    subject, true, KnowledgeEvidenceBundle.MAX_RECIPES);
            if (byProc.recipes().isEmpty() && !resolvedId.equals(subject)) {
                byProc = svc.findRecipesByMachineOrProcess(
                        resolvedId, true, KnowledgeEvidenceBundle.MAX_RECIPES);
            }
            absorbRecipeResultSorted(byProc, acc, preferenceComparator);
            if (!acc.recipes.isEmpty()) {
                return List.copyOf(acc.recipes.values());
            }

            // Multi-word fallback e.g. "brass mixing" -> filter recipes matching output + process words
            String[] words = WHITESPACE_SPLIT_PATTERN.split(KnowledgeTextNormalizer.normalizeLookup(subject));
            if (words.length >= 2) {
                for (String w : words) {
                    if (w.length() < 2) {
                        continue;
                    }
                    ModpackKnowledgePort.RecipeQueryResult subRes =
                            knowledgePort.findRecipes(w, true, KnowledgeEvidenceBundle.MAX_RECIPES);
                    if (!subRes.recipes().isEmpty()) {
                        List<RecipeRecord> narrowed = subRes.recipes().stream()
                                .filter(r -> matchesAnyExtraWord(r, words, w))
                                .toList();
                        if (!narrowed.isEmpty()) {
                            absorbFreshnessAndCompleteness(subRes.freshness(), subRes.completeness(), acc);
                            List<RecipeRecord> sorted = sortWithPreference(narrowed, preferenceComparator);
                            for (RecipeRecord r : sorted) {
                                acc.addRecipe(r);
                                acc.unsupportedMechanicsNotes.addAll(r.unsupportedMechanics());
                            }
                            return List.copyOf(acc.recipes.values());
                        }
                        absorbRecipeResultSorted(subRes, acc, preferenceComparator);
                        return List.copyOf(acc.recipes.values());
                    }
                }
            }

            // Input usage fallback when player asks about an input item/process
            long pubBefore = knowledgePort.publishedGeneration();
            ModpackKnowledgePort.UsageQueryResult usages = knowledgePort.findItemUses(
                    resolvedId, true, KnowledgeEvidenceBundle.MAX_RECIPES);
            List<RecipeRecord> usageRecipes = new ArrayList<>();
            for (ItemUsageEntry usage : usages.usages()) {
                RecipeRecord rec = svc.findRecipeById(usage.recipeId());
                if (rec != null) {
                    usageRecipes.add(rec);
                }
            }
            List<RecipeRecord> sorted = sortWithPreference(usageRecipes, preferenceComparator);
            for (RecipeRecord rec : sorted) {
                acc.addRecipe(rec);
                acc.unsupportedMechanicsNotes.addAll(rec.unsupportedMechanics());
            }
            absorbFreshnessAndCompleteness(usages.freshness(), usages.completeness(), acc);
            if (!usages.usages().isEmpty()) {
                absorbRecipeByIdRebuildIfPending(ctx, pubBefore, acc);
            }
        }
        return List.copyOf(acc.recipes.values());
    }

    private static final Comparator<RecipeRecord> CRAFTING_RECIPE_PREFERENCE =
            craftingPreferenceFor("");

    private static Comparator<RecipeRecord> craftingPreferenceFor(String targetItemId) {
        return (a, b) -> {
            int cmp = Boolean.compare(isTrivialStorageConversion(a), isTrivialStorageConversion(b));
            if (cmp != 0) {
                return cmp;
            }
            cmp = Boolean.compare(
                    producesItemGuaranteed(b, targetItemId),
                    producesItemGuaranteed(a, targetItemId));
            if (cmp != 0) {
                return cmp;
            }
            return Boolean.compare(
                    isPrimaryOutput(b, targetItemId),
                    isPrimaryOutput(a, targetItemId));
        };
    }

    private static boolean producesItemGuaranteed(RecipeRecord recipe, String targetItemId) {
        if (recipe == null) {
            return false;
        }
        if (targetItemId == null || targetItemId.isEmpty()) {
            RecipeOutputSpec first = recipe.outputs().isEmpty() ? null : recipe.outputs().get(0);
            return first != null && !first.dynamicOrEmpty() && first.isGuaranteed();
        }
        for (RecipeOutputSpec out : recipe.outputs()) {
            if (out != null && !out.dynamicOrEmpty() && targetItemId.equals(out.itemId()) && out.isGuaranteed()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPrimaryOutput(RecipeRecord recipe, String targetItemId) {
        if (recipe == null || recipe.outputs().isEmpty() || targetItemId == null || targetItemId.isEmpty()) {
            return false;
        }
        RecipeOutputSpec first = recipe.outputs().get(0);
        return first != null && targetItemId.equals(first.itemId());
    }

    private static final Comparator<RecipeRecord> HEATING_RECIPE_PREFERENCE = (a, b) -> {
        int cmp = Integer.compare(maxHeatRank(b), maxHeatRank(a));
        if (cmp != 0) {
            return cmp;
        }
        return Boolean.compare(isTrivialStorageConversion(a), isTrivialStorageConversion(b));
    };

    private static final Comparator<RecipeRecord> PROBABILITY_RECIPE_PREFERENCE = (a, b) -> {
        int cmp = Boolean.compare(hasProbabilisticOrDynamicOutput(b), hasProbabilisticOrDynamicOutput(a));
        if (cmp != 0) {
            return cmp;
        }
        return Boolean.compare(isTrivialStorageConversion(a), isTrivialStorageConversion(b));
    };

    private static boolean isTrivialStorageConversion(RecipeRecord recipe) {
        if (recipe == null) {
            return false;
        }
        String id = recipe.recipeId();
        if (id.contains("_from_compacting")
                || id.contains("_from_decompacting")
                || id.endsWith("_from_nuggets")
                || id.endsWith("_from_block")) {
            return true;
        }
        if (id.endsWith("_block") && TRIVIAL_FROM_BLOCK_PATTERN.matcher(id).matches()) {
            return true;
        }
        return id.endsWith("_nuggets") && TRIVIAL_FROM_NUGGETS_PATTERN.matcher(id).matches();
    }

    private static int maxHeatRank(RecipeRecord recipe) {
        if (recipe == null) {
            return 0;
        }
        int best = heatRank(recipe.processMetadata().heatRequirement());
        for (RecipeStageSpec stage : recipe.processMetadata().stages()) {
            if (stage != null) {
                best = Math.max(best, heatRank(stage.heatRequirement()));
            }
        }
        if (best <= 1 && hasUnknownHeatRequirement(recipe)) {
            best = 1;
        }
        return best;
    }

    private static int heatRank(String heatRequirement) {
        if (heatRequirement == null || heatRequirement.isEmpty()) {
            return 0;
        }
        if (RecipeProcessMetadata.HEAT_SUPERHEATED.equalsIgnoreCase(heatRequirement)) {
            return 4;
        }
        if (RecipeProcessMetadata.HEAT_HEATED.equalsIgnoreCase(heatRequirement)) {
            return 3;
        }
        if (RecipeProcessMetadata.HEAT_BLOCK_SOURCE.equalsIgnoreCase(heatRequirement)) {
            return 2;
        }
        if (isUnknownHeatValue(heatRequirement)) {
            return 1;
        }
        return 0;
    }

    /**
     * Returns true when a recipe's heating requirement cannot be safely treated as known {@code NONE}
     * (fallback/rejected extraction, explicit or stage-level {@code UNKNOWN}/unrecognized heat,
     * heat-unknown tokens in metadata/mechanics, or empty heat on unsupported/unverified schemas).
     */
    private static boolean hasUnknownHeatRequirement(RecipeRecord recipe) {
        if (recipe == null) {
            return false;
        }
        RecipeProcessMetadata meta = recipe.processMetadata();
        if (RecipeProcessMetadata.METHOD_FALLBACK_MIXED.equalsIgnoreCase(meta.extractionMethod())
                || RecipeProcessMetadata.METHOD_UNSUPPORTED_SCHEMA.equalsIgnoreCase(meta.extractionMethod())
                || RecipeProcessMetadata.METHOD_REJECTED_DYNAMIC.equalsIgnoreCase(meta.extractionMethod())) {
            return true;
        }
        String heat = meta.heatRequirement();
        if (isUnknownHeatValue(heat)) {
            return true;
        }
        boolean anyStageKnownHeat = false;
        for (RecipeStageSpec stage : meta.stages()) {
            if (stage == null) {
                continue;
            }
            String sh = stage.heatRequirement();
            if (isUnknownHeatValue(sh) || containsUnknownHeatToken(stage.stageNotes())) {
                return true;
            }
            if (!sh.isBlank()) {
                anyStageKnownHeat = true;
            }
        }
        if (containsUnknownHeatToken(meta.unknownRequirements())
                || containsUnknownHeatToken(recipe.unsupportedMechanics())) {
            return true;
        }
        return heat.isEmpty()
                && !anyStageKnownHeat
                && (recipe.supportLevel() == RecipeSupportLevel.UNSUPPORTED
                        || !meta.unknownRequirements().isEmpty());
    }

    private static boolean isUnknownHeatValue(String heat) {
        if (heat == null || heat.isBlank()) {
            return false;
        }
        return !(RecipeProcessMetadata.HEAT_NONE.equalsIgnoreCase(heat)
                || RecipeProcessMetadata.HEAT_HEATED.equalsIgnoreCase(heat)
                || RecipeProcessMetadata.HEAT_SUPERHEATED.equalsIgnoreCase(heat)
                || RecipeProcessMetadata.HEAT_BLOCK_SOURCE.equalsIgnoreCase(heat));
    }

    private static boolean containsUnknownHeatToken(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return false;
        }
        for (String token : tokens) {
            if (token == null || token.isBlank()) {
                continue;
            }
            String low = token.trim().toLowerCase(Locale.ROOT);
            if (low.contains("heat_requirement")
                    || low.contains("heat_unknown")
                    || low.contains("unknown_heat")
                    || low.contains("malformed_sequence_step_heat")
                    || low.contains("malformed_create_heat")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasProbabilisticOrDynamicOutput(RecipeRecord recipe) {
        if (recipe == null) {
            return false;
        }
        for (RecipeOutputSpec out : recipe.outputs()) {
            if (out != null && (out.dynamicOrEmpty() || !out.isGuaranteed())) {
                return true;
            }
        }
        return false;
    }

    private static List<RecipeRecord> sortWithPreference(
            List<RecipeRecord> source, Comparator<RecipeRecord> preferenceComparator) {
        if (source == null || source.size() <= 1 || preferenceComparator == null) {
            return source == null ? List.of() : source;
        }
        List<RecipeRecord> copy = new ArrayList<>(source);
        copy.sort(preferenceComparator);
        return copy;
    }

    private void absorbRecipeResultSorted(
            ModpackKnowledgePort.RecipeQueryResult result,
            EvidenceAccumulator acc,
            Comparator<RecipeRecord> preferenceComparator) {
        absorbFreshnessAndCompleteness(result.freshness(), result.completeness(), acc);
        for (RecipeRecord recipe : sortWithPreference(result.recipes(), preferenceComparator)) {
            acc.addRecipe(recipe);
        }
        acc.unsupportedMechanicsNotes.addAll(result.unsupportedMechanics());
    }

    private static boolean matchesAllSubjectWords(RecipeRecord r, String[] words) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.recipeId()).append(' ')
                .append(r.recipeType()).append(' ')
                .append(r.categoryLabel()).append(' ')
                .append(r.processMetadata().machineCategory());
        for (RecipeOutputSpec out : r.outputs()) {
            if (out != null) {
                sb.append(' ').append(out.itemId()).append(' ').append(out.displayName());
            }
        }
        String combined = KnowledgeTextNormalizer.normalizeLookup(sb.toString());
        for (String w : words) {
            if (w.length() >= 2 && !combined.contains(w)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesAnyExtraWord(RecipeRecord r, String[] words, String usedWord) {
        String combined = (r.recipeId() + " " + r.recipeType() + " " + r.categoryLabel()
                + " " + r.processMetadata().machineCategory()).toLowerCase(Locale.ROOT);
        for (String w : words) {
            if (!w.equals(usedWord) && w.length() >= 2 && combined.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private String resolveSubjectPreferringTarget(
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        if (!analysis.explicitSubjectQuery().isEmpty()) {
            return analysis.explicitSubjectQuery();
        }
        if (!ctx.targetId().isEmpty()) {
            return KnowledgeTextNormalizer.normalizeId(ctx.targetId());
        }
        MainHandCaptureResult mainHand = ctx.mainHand();
        if (mainHand.isPresent() && !mainHand.mainHandItem().empty()) {
            return KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
        }
        if (mainHand.isUnknown()) {
            acc.unknownReasons.add("main_hand_unknown");
            acc.unknownReasons.addAll(mainHand.unknownFields());
            acc.forceUnknown("main_hand_capture", "main_hand_unknown");
        } else {
            acc.unknownReasons.add("no_machine_specified");
            acc.contextNotices.add("未指定或对准机器，且主手未持有机器物品。");
        }
        return "";
    }

    private static void attachProcessAndPhase6Context(
            List<RecipeRecord> recipes,
            EvidenceAccumulator acc,
            boolean includeFullDiagnosis) {
        if (recipes == null || recipes.isEmpty()) {
            return;
        }
        RecipeRecord primary = recipes.get(0);
        RecipeProcessMetadata meta = primary.processMetadata();
        boolean isStandardVanilla = primary.supportLevel() == RecipeSupportLevel.SUPPORTED
                && primary.recipeType().startsWith("minecraft:")
                && !meta.requiresHeating()
                && !meta.isMultiStage()
                && !meta.hasUnknownRequirements();
        if (isStandardVanilla && !includeFullDiagnosis) {
            return;
        }

        if (primary.supportLevel() != RecipeSupportLevel.SUPPORTED || !primary.recipeType().startsWith("minecraft:")) {
            acc.unknownReasons.add("machine_ownership_and_runtime_state_unknown");
        }
        if (includeFullDiagnosis && primary.supportLevel() != RecipeSupportLevel.SUPPORTED) {
            acc.unknownReasons.add("recipe_executability_unverified");
        }

        if (meta.requiresHeating()) {
            acc.unknownReasons.add("machine_runtime_heat_state_unknown");
            acc.contextNotices.add("热源条件：" + meta.heatRequirement()
                    + "（实时热源/燃料状态为 UNKNOWN）。");
        }
        if (meta.isMultiStage()) {
            acc.contextNotices.add("多阶段工序：" + meta.stageCount() + " 步 x " + meta.loops()
                    + " 轮（含半成品/步骤约束）。");
        }
        for (RecipeOutputSpec out : primary.outputs()) {
            if (out != null && !out.dynamicOrEmpty() && !out.isGuaranteed()) {
                long pct = Math.round(out.chance() * 100.0d);
                acc.contextNotices.add("非必出产物：" + out.itemId() + " (" + out.probabilityKind() + ", " + pct + "%)。");
                break;
            }
        }
        if (includeFullDiagnosis) {
            if (primary.supportLevel() == RecipeSupportLevel.UNSUPPORTED) {
                acc.contextNotices.add("配方结构为 UNSUPPORTED（动态/不透明机制）："
                        + String.join(", ", primary.unsupportedMechanics()) + "。");
            } else {
                String unkReq = meta.unknownRequirements().isEmpty()
                        ? "机器放置/供能/转速/热源/侧面配置/机器归属"
                        : String.join(", ", meta.unknownRequirements());
                acc.contextNotices.add("Phase6诊断：配方结构与消耗品已校验；机器归属、可执行性与运行时条件（"
                        + unkReq + "）为 UNKNOWN。");
            }
        } else if (primary.supportLevel() != RecipeSupportLevel.SUPPORTED) {
            acc.contextNotices.add("机器归属、供电/转速(RPM/SU)、放置拓扑与槽位状态为 UNKNOWN，不能仅凭配方判定可执行。");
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
            String tagTarget = "#" + normTag;
            acc.resolvedSubjectId = tagTarget;
            ModpackKnowledgePort.TagMembershipResolution tagRes =
                    knowledgePort.resolveCompleteTagMembership(normTag);
            if (!tagRes.resolved()) {
                String reason = tagRes.unknownReason().isEmpty()
                        ? "unresolved_tag:" + tagTarget
                        : tagRes.unknownReason();
                acc.unknownReasons.add(reason);
                acc.hasUnknownSignal = true;
                attachInventoryCountsForTargets(session, ctx, List.of(tagTarget), Map.of(), acc);
                return;
            }

            Map<String, Set<String>> tagMap = Map.of(normTag, tagRes.memberItemIds());
            if (!tagRes.complete()) {
                String reason = tagRes.unknownReason().isEmpty()
                        ? "tag_membership_incomplete:" + tagTarget
                        : tagRes.unknownReason();
                acc.unknownReasons.add(reason);
                acc.hasIncompleteSignal = true;
                List<AggregatedItemCount> counts =
                        safeCountItems(session, ctx, List.of(tagTarget), tagMap, acc);
                for (AggregatedItemCount count : counts) {
                    acc.addItemCount(withIncompleteTagReason(count, reason));
                }
            } else {
                attachInventoryCountsForTargets(session, ctx, List.of(tagTarget), tagMap, acc);
            }
            if (!tagRes.memberItemIds().isEmpty()) {
                attachContainersForTargets(session, ctx, List.of(tagTarget), tagMap, acc);
            }
            return;
        }

        ModpackKnowledgePort.ItemLookupResult lookup = knowledgePort.inspectItem(
                subject, KnowledgeEvidenceBundle.MAX_MATCHED_ITEMS);
        absorbFreshnessAndCompleteness(lookup.freshness(), lookup.completeness(), acc);

        List<String> targetIds = selectCountTargetIds(subject, lookup.items());
        acc.resolvedSubjectId = targetIds.isEmpty() ? KnowledgeTextNormalizer.normalizeId(subject) : targetIds.get(0);

        if (!targetIds.isEmpty()) {
            Set<String> targetIdSet = Set.copyOf(targetIds);
            for (ItemIdentity item : lookup.items()) {
                if (targetIdSet.contains(item.itemId())) {
                    acc.addMatchedItem(item);
                }
            }
            attachInventoryCountsForTargets(session, ctx, targetIds, Map.of(), acc);
            attachContainersForTargets(session, ctx, targetIds, Map.of(), acc);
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
            String playerMessage,
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        String subject = resolveSubjectQueryQuiet(playerMessage, ctx, analysis);
        if (subject.isEmpty()) {
            if (analysis.deicticReference()
                    && !isLocationOrNearbyQuestion(playerMessage)
                    && ctx.mainHand().isUnknown()) {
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
            if (!acc.matchedItems.isEmpty() || resolvedId.contains(":")) {
                enrichSubjectPerceptionAndLookup(ctx, acc, "general_query");
            }
        }
        if (acc.matchedItems.isEmpty() && acc.recipes.isEmpty() && acc.usages.isEmpty()
                && !resolvedId.isEmpty() && resolvedId.contains(":")
                && !isExplorationOrAdviceText(playerMessage)) {
            acc.unknownReasons.add("not_in_local_item_registry");
            acc.hasUnknownSignal = true;
            attachExternalLookupForSubject(ctx, resolvedId, "unregistered_subject_lookup", acc);
        }
    }

    private static boolean shouldUseTargetingFlow(
            QuestionAnalysis analysis,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            String playerMessage,
            TurnGameContextCapture ctx) {
        if (targetingAnalysis == null) {
            return false;
        }
        ObjectTargetingResolver.TargetingIntent intent = targetingAnalysis.intent();
        if (intent == ObjectTargetingResolver.TargetingIntent.NON_TARGETING
                || intent == ObjectTargetingResolver.TargetingIntent.MACHINE_PROCESSING) {
            return false;
        }
        // Preserve J3 ITEM_USES resolution on legacy 16-arg TurnGameContextCapture fixtures
        // lacking live PerceivedObjectSnapshot captures when asking generic "这个有什么用？".
        if (analysis.kind() == QuestionAnalysis.QueryKind.ITEM_USES
                && intent == ObjectTargetingResolver.TargetingIntent.OBJECT_USES
                && targetingAnalysis.scope() == ObjectTargetingResolver.TargetingScope.AMBIGUOUS_DEICTIC
                && ctx.heldItemPerception() == null
                && ctx.targetedObjectPerception() == null) {
            String lower = playerMessage == null ? "" : playerMessage.toLowerCase(Locale.ROOT);
            if (!lower.contains("what can i do")) {
                return false;
            }
        }
        return true;
    }

    private void resolveObjectTargeting(
            SessionContext session,
            TurnGameContextCapture ctx,
            String playerMessage,
            QuestionAnalysis analysis,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            EvidenceAccumulator acc) {
        ObjectTargetingResolver.TargetingResolution resolution =
                ObjectTargetingResolver.resolve(playerMessage, ctx, knowledgePort);
        switch (resolution.status()) {
            case RESOLVED_HAND_ITEM, RESOLVED_SIGHT_TARGET -> {
                PerceivedObjectSnapshot enriched = enrichSnapshotOwnership(resolution.primaryTarget());
                if (enriched == null || !enriched.isValidTarget()) {
                    acc.forceUnknown("object_perception", "target_unavailable");
                    return;
                }
                acc.addPerceivedObject(enriched);
                acc.resolvedSubjectId = enriched.registryId();
                boolean isSightTarget =
                        resolution.status() == ObjectTargetingResolver.ResolutionStatus.RESOLVED_SIGHT_TARGET;
                boolean unverifiedPast = isSightTarget
                        ? applyUnverifiedPinnedMarkersIfPresent(enriched, ctx, acc, true)
                        : applyUnverifiedPinnedMarkersIfPresent(enriched, null, acc, true);
                if (!unverifiedPast) {
                    acc.markVerified(ctx.capturedAtMs(), "object_perception");
                }

                if (!resolution.clarificationPrompt().isEmpty()) {
                    acc.contextNotices.add(truncateNotice(resolution.clarificationPrompt()));
                }
                addOwnershipAndObjectNotices(enriched, targetingAnalysis, acc);

                if (enriched.unknownFields().contains("unopened_loot_container_restricted")) {
                    acc.unknownReasons.add("unopened_loot_container_restricted");
                    acc.hasIncompleteSignal = true;
                }
                ModOwnershipResolution owner = enriched.ownership();
                if (owner != null && owner.confidence() == OwnershipConfidence.AMBIGUOUS) {
                    acc.unknownReasons.add("mod_ownership_ambiguous");
                    acc.hasIncompleteSignal = true;
                } else if (owner != null && owner.confidence() == OwnershipConfidence.UNKNOWN) {
                    acc.unknownReasons.add("mod_ownership_unknown");
                    acc.hasIncompleteSignal = true;
                }

                if (enriched.objectKind() == PerceivedObjectKind.ITEM
                        || enriched.objectKind() == PerceivedObjectKind.BLOCK) {
                    lookupAndAttachItems(enriched.registryId(), 4, acc);
                    if (enriched.objectKind() == PerceivedObjectKind.ITEM) {
                        attachInventoryCountsForTargets(
                                session, ctx, List.of(enriched.registryId()), Map.of(), acc);
                    }
                    if (targetingAnalysis.asksUsesOrCapability()
                            || targetingAnalysis.intent() == ObjectTargetingResolver.TargetingIntent.OBJECT_USES
                            || analysis.kind() == QuestionAnalysis.QueryKind.HELD_ITEM
                            || enriched.objectKind() == PerceivedObjectKind.ITEM) {
                        ModpackKnowledgePort.UsageQueryResult usageRes = knowledgePort.findItemUses(
                                enriched.registryId(), true, Math.min(6, KnowledgeEvidenceBundle.MAX_USAGES));
                        absorbUsageResult(usageRes, acc);
                    }
                    if (enriched.objectKind() == PerceivedObjectKind.BLOCK
                            || (targetingAnalysis.intent() == ObjectTargetingResolver.TargetingIntent.IDENTIFY_OBJECT
                                    && acc.usages.isEmpty())) {
                        ModpackKnowledgePort.RecipeQueryResult recipeRes = knowledgePort.findRecipes(
                                enriched.registryId(), true, Math.min(4, KnowledgeEvidenceBundle.MAX_RECIPES));
                        if (!recipeRes.recipes().isEmpty()) {
                            absorbRecipeResult(recipeRes, acc);
                        }
                    }
                }

                attachExternalLookupIfHelpful(enriched, targetingAnalysis, acc);
            }
            case AMBIGUOUS_HAND_AND_SIGHT -> {
                acc.resolvedSubjectId = "";
                if (!resolution.clarificationPrompt().isEmpty()) {
                    acc.contextNotices.add(truncateNotice(resolution.clarificationPrompt()));
                }
                for (PerceivedObjectSnapshot candidate : resolution.candidates()) {
                    PerceivedObjectSnapshot enriched = enrichSnapshotOwnership(candidate);
                    acc.addPerceivedObject(enriched);
                    if (enriched != null && enriched.isValidTarget()) {
                        if (enriched.objectKind() != PerceivedObjectKind.ITEM) {
                            applyUnverifiedPinnedMarkersIfPresent(enriched, ctx, acc, false);
                        } else {
                            lookupAndAttachItems(enriched.registryId(), 2, acc);
                        }
                    }
                }
                acc.unknownReasons.addAll(resolution.unknownReasons());
                if (acc.unknownReasons.isEmpty()) {
                    acc.unknownReasons.add("target_reference_ambiguous");
                }
                acc.hasIncompleteSignal = true;
            }
            case TARGET_KIND_MISMATCH -> {
                acc.resolvedSubjectId = "";
                if (!resolution.clarificationPrompt().isEmpty()) {
                    acc.contextNotices.add(truncateNotice(resolution.clarificationPrompt()));
                }
                for (PerceivedObjectSnapshot candidate : resolution.candidates()) {
                    PerceivedObjectSnapshot enriched = enrichSnapshotOwnership(candidate);
                    acc.addPerceivedObject(enriched);
                    applyUnverifiedPinnedMarkersIfPresent(enriched, ctx, acc, false);
                }
                acc.unknownReasons.addAll(resolution.unknownReasons());
                acc.hasUnknownSignal = true;
                acc.hasIncompleteSignal = true;
            }
            case EMPTY_HAND -> {
                acc.resolvedSubjectId = "";
                acc.contextNotices.add("主手已确认为空手（未持有物品）。");
                acc.markVerified(ctx.capturedAtMs(), "main_hand_capture");
            }
            case NO_SIGHT_TARGET, NO_HAND_OR_SIGHT_TARGET -> {
                acc.resolvedSubjectId = "";
                if (!resolution.clarificationPrompt().isEmpty()) {
                    acc.contextNotices.add(truncateNotice(resolution.clarificationPrompt()));
                }
                acc.unknownReasons.addAll(resolution.unknownReasons());
                String primary = resolution.unknownReasons().contains("no_crosshair_target")
                        ? "no_crosshair_target"
                        : (resolution.unknownReasons().isEmpty()
                                ? "no_crosshair_target"
                                : resolution.unknownReasons().get(0));
                acc.forceUnknown("crosshair_target", primary);
            }
            case UNAVAILABLE -> {
                acc.resolvedSubjectId = "";
                if (!resolution.clarificationPrompt().isEmpty()) {
                    acc.contextNotices.add(truncateNotice(resolution.clarificationPrompt()));
                }
                acc.unknownReasons.addAll(resolution.unknownReasons());
                boolean handMissing = resolution.unknownReasons().contains("main_hand_unknown");
                String primary = handMissing
                        ? "main_hand_unknown"
                        : (resolution.unknownReasons().isEmpty()
                                ? "target_unavailable"
                                : resolution.unknownReasons().get(0));
                acc.forceUnknown(handMissing ? "main_hand_capture" : "crosshair_target", primary);
            }
            case RESOLVED_EXPLICIT_SUBJECT -> resolveExplicitTargetSubject(
                    session, ctx, playerMessage, analysis, targetingAnalysis, acc);
            case NOT_APPLICABLE -> {
                if (isSightTargetDangerOrStateQuestion(playerMessage, analysis, targetingAnalysis)) {
                    resolveSightTargetDangerOrState(session, ctx, playerMessage, targetingAnalysis, acc);
                } else {
                    resolveExplicitTargetSubject(
                            session, ctx, playerMessage, analysis, targetingAnalysis, acc);
                }
            }
        }
    }

    private boolean isSightTargetDangerOrStateQuestion(
            String playerMessage,
            QuestionAnalysis analysis,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis) {
        if (playerMessage == null || playerMessage.isBlank() || analysis == null || targetingAnalysis == null) {
            return false;
        }
        if (analysis.kind() != QuestionAnalysis.QueryKind.GENERAL_MODPACK
                || targetingAnalysis.intent() != ObjectTargetingResolver.TargetingIntent.NON_TARGETING) {
            return false;
        }
        if (isExplorationOrAdviceText(playerMessage)) {
            return false;
        }
        if (SIGHT_HELD_ITEM_CUE_PATTERN.matcher(playerMessage).find()) {
            return false;
        }
        if (SIGHT_NON_SIGHT_GENERAL_CUE_PATTERN.matcher(playerMessage).find()) {
            return false;
        }
        String lower = playerMessage.toLowerCase(Locale.ROOT);
        if (lower.contains(":")) {
            return false;
        }
        String explicitSubject = analysis.explicitSubjectQuery();
        if (!explicitSubject.isEmpty() && knowledgePort != null) {
            try {
                if (!knowledgePort.inspectItem(explicitSubject, 1).items().isEmpty()) {
                    return false;
                }
            } catch (Throwable ignored) {
                // Keep evaluating safely.
            }
        }
        boolean hasWeaponOrToolCue = SIGHT_WEAPON_OR_TOOL_CUE_PATTERN.matcher(playerMessage).find();
        boolean hasExplicitEntityNoun = SIGHT_EXPLICIT_ENTITY_NOUN_PATTERN.matcher(playerMessage).find();
        if (hasWeaponOrToolCue && !hasExplicitEntityNoun) {
            return false;
        }
        boolean hasDangerOrStateCue = SIGHT_DANGER_OR_STATE_CUE_PATTERN.matcher(playerMessage).find();
        if (!hasDangerOrStateCue) {
            return false;
        }
        return SIGHT_DEICTIC_TARGET_PATTERN.matcher(playerMessage).find();
    }

    private static String resolveSightDangerQueryKind(
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            TurnGameContextCapture ctx) {
        if (targetingAnalysis != null
                && targetingAnalysis.expectedKind() == PerceivedObjectKind.ENTITY) {
            return ObjectTargetingResolver.TargetingIntent.ENTITY_BEHAVIOR.name();
        }
        if (ctx != null
                && ctx.targetedObjectPerception() != null
                && ctx.targetedObjectPerception().objectKind() == PerceivedObjectKind.ENTITY) {
            return ObjectTargetingResolver.TargetingIntent.ENTITY_BEHAVIOR.name();
        }
        return ObjectTargetingResolver.TargetingIntent.IDENTIFY_OBJECT.name();
    }

    private void resolveSightTargetDangerOrState(
            SessionContext session,
            TurnGameContextCapture ctx,
            String playerMessage,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            EvidenceAccumulator acc) {
        PerceivedObjectSnapshot target = ctx.targetedObjectPerception();
        if (target == null) {
            ObjectTargetingResolver.TargetingResolution sightFallback =
                    ObjectTargetingResolver.resolve("What am I looking at?", ctx, knowledgePort);
            if (sightFallback.status() == ObjectTargetingResolver.ResolutionStatus.RESOLVED_SIGHT_TARGET
                    && sightFallback.primaryTarget() != null) {
                target = sightFallback.primaryTarget();
            }
        }
        if (target == null || !target.isValidTarget() || ObjectTargetingResolver.isExcludedId(target.registryId())) {
            String primary = resolveUnavailableSightReason(target, ctx);
            acc.resolvedSubjectId = "";
            acc.unknownReasons.add(primary);
            acc.forceUnknown("crosshair_target", primary);
            if ("chunk_unloaded".equals(primary)) {
                acc.contextNotices.add("当前视线或目标方向命中了未加载区块，无法识别目标或判断危险性（UNKNOWN）。");
            } else if (isNearbyEntityQuestion(playerMessage, targetingAnalysis)) {
                acc.contextNotices.add(truncateNotice(
                        "未锁定单个目标；请结合 nearby_entities_in_view 中的附近可见生物回答，若无法区分或不在视野内再自然询问或请对方走近。"));
            } else {
                acc.contextNotices.add(truncateNotice(
                        "当前没有固定锁定目标，当前视线近距射线也未直接命中单一目标（UNKNOWN）；"
                                + "若下方或请求中附带 nearby_entities_in_view，仅代表周围未锁定的候选实体，不能直接作为已确认的目标。"));
            }
            return;
        }

        PerceivedObjectSnapshot enriched = enrichSnapshotOwnership(target);
        PerceivedObjectKind expected = targetingAnalysis == null
                ? PerceivedObjectKind.UNKNOWN
                : targetingAnalysis.expectedKind();
        if (expected == PerceivedObjectKind.ENTITY && enriched.objectKind() != PerceivedObjectKind.ENTITY) {
            acc.resolvedSubjectId = "";
            acc.addPerceivedObject(enriched);
            applyUnverifiedPinnedMarkersIfPresent(enriched, ctx, acc, false);
            acc.unknownReasons.add("crosshair_target_is_not_entity");
            acc.hasUnknownSignal = true;
            acc.hasIncompleteSignal = true;
            String label = enriched.displayName().isEmpty() ? enriched.registryId() : enriched.displayName();
            if (isNearbyEntityQuestion(playerMessage, targetingAnalysis)) {
                acc.contextNotices.add(truncateNotice(
                        "当前视线对准的是「" + label + "」，并不是生物或实体；请结合 nearby_entities_in_view 中的周围可见生物回答。"));
            } else {
                acc.contextNotices.add(truncateNotice("当前锁定或对准的是「" + label + "」，并不是生物或实体。"));
            }
            return;
        }
        if (expected == PerceivedObjectKind.BLOCK && enriched.objectKind() != PerceivedObjectKind.BLOCK) {
            acc.resolvedSubjectId = "";
            acc.addPerceivedObject(enriched);
            applyUnverifiedPinnedMarkersIfPresent(enriched, ctx, acc, false);
            acc.unknownReasons.add("crosshair_target_is_not_block");
            acc.hasUnknownSignal = true;
            acc.hasIncompleteSignal = true;
            String label = enriched.displayName().isEmpty() ? enriched.registryId() : enriched.displayName();
            acc.contextNotices.add(truncateNotice("当前锁定或对准的是「" + label + "」，并不是方块。"));
            return;
        }

        acc.addPerceivedObject(enriched);
        acc.resolvedSubjectId = enriched.registryId();
        boolean unverifiedPast = applyUnverifiedPinnedMarkersIfPresent(enriched, ctx, acc, true);
        if (!unverifiedPast) {
            acc.markVerified(ctx.capturedAtMs(), "object_perception");
        }

        ObjectTargetingResolver.TargetingAnalysis effectiveAnalysis =
                enriched.objectKind() == PerceivedObjectKind.ENTITY
                        ? new ObjectTargetingResolver.TargetingAnalysis(
                                ObjectTargetingResolver.TargetingIntent.ENTITY_BEHAVIOR,
                                ObjectTargetingResolver.TargetingScope.SIGHT_ONLY,
                                PerceivedObjectKind.ENTITY,
                                "",
                                false,
                                false,
                                true,
                                ObjectTargetingResolver.TargetingIntent.ENTITY_BEHAVIOR.name())
                        : targetingAnalysis;
        addOwnershipAndObjectNotices(enriched, effectiveAnalysis, acc);

        if (enriched.unknownFields().contains("unopened_loot_container_restricted")) {
            acc.unknownReasons.add("unopened_loot_container_restricted");
            acc.hasIncompleteSignal = true;
        }
        ModOwnershipResolution owner = enriched.ownership();
        if (owner != null && owner.confidence() == OwnershipConfidence.AMBIGUOUS) {
            acc.unknownReasons.add("mod_ownership_ambiguous");
            acc.hasIncompleteSignal = true;
        } else if (owner != null && owner.confidence() == OwnershipConfidence.UNKNOWN) {
            acc.unknownReasons.add("mod_ownership_unknown");
            acc.hasIncompleteSignal = true;
        }

        if (enriched.objectKind() == PerceivedObjectKind.BLOCK) {
            lookupAndAttachItems(enriched.registryId(), 4, acc);
            ModpackKnowledgePort.RecipeQueryResult recipeRes = knowledgePort.findRecipes(
                    enriched.registryId(), true, Math.min(4, KnowledgeEvidenceBundle.MAX_RECIPES));
            if (!recipeRes.recipes().isEmpty()) {
                absorbRecipeResult(recipeRes, acc);
            }
        }
        attachExternalLookupIfHelpful(enriched, effectiveAnalysis, acc);
    }

    private static boolean applyUnverifiedPinnedMarkersIfPresent(
            PerceivedObjectSnapshot target,
            TurnGameContextCapture ctx,
            EvidenceAccumulator acc,
            boolean forceUnknownFreshness) {
        LinkedHashSet<String> foundMarkers = new LinkedHashSet<>();
        if (target != null) {
            collectUnverifiedMarkers(target.unknownFields(), foundMarkers);
        }
        if (ctx != null) {
            collectUnverifiedMarkers(ctx.unknownFields(), foundMarkers);
        }
        if (foundMarkers.isEmpty()) {
            return false;
        }
        acc.unknownReasons.addAll(foundMarkers);
        if (!foundMarkers.contains("pinned_target_unverified_now")) {
            acc.unknownReasons.add("pinned_target_unverified_now");
        }
        if (!foundMarkers.contains("past_observation")) {
            acc.unknownReasons.add("past_observation");
        }
        if (foundMarkers.contains("pinned_target_changed_or_removed")) {
            acc.contextNotices.add("该锁定位置的目标当前已变更或被移除（pinned_target_changed_or_removed），当前实时状态为 UNKNOWN。");
        } else {
            acc.contextNotices.add("该锁定目标仅为稍早的过往观察（past_observation / pinned_target_unverified_now），当前实时状态、位置与威胁度为 UNKNOWN。");
        }
        acc.hasUnknownSignal = true;
        acc.hasIncompleteSignal = true;
        if (forceUnknownFreshness) {
            String primary = foundMarkers.contains("pinned_target_changed_or_removed")
                    ? "pinned_target_changed_or_removed"
                    : "pinned_target_unverified_now";
            acc.forceUnknown("pinned_target", primary);
        }
        return true;
    }

    private static void collectUnverifiedMarkers(List<String> unknownFields, Set<String> out) {
        if (unknownFields == null || unknownFields.isEmpty()) {
            return;
        }
        for (String field : unknownFields) {
            if ("pinned_target_unverified_now".equals(field)
                    || "past_observation".equals(field)
                    || "pinned_target_changed_or_removed".equals(field)
                    || "realtime_state_unknown".equals(field)) {
                out.add(field);
            }
        }
    }

    private static String resolveUnavailableSightReason(
            PerceivedObjectSnapshot target, TurnGameContextCapture ctx) {
        if (target != null && !target.unknownFields().isEmpty()) {
            return target.unknownFields().get(0);
        }
        if (ctx != null && ctx.unknownFields() != null) {
            for (String field : ctx.unknownFields()) {
                if ("chunk_unloaded".equals(field)
                        || "companion_self_excluded".equals(field)
                        || "player_target_excluded".equals(field)
                        || "target_ray_ambiguous".equals(field)
                        || "pinned_target_unverified_now".equals(field)) {
                    return field;
                }
            }
        }
        return "no_crosshair_target";
    }

    private void resolveExplicitTargetSubject(
            SessionContext session,
            TurnGameContextCapture ctx,
            String playerMessage,
            QuestionAnalysis analysis,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            EvidenceAccumulator acc) {
        String subject = targetingAnalysis.explicitSubjectQuery();
        if (subject.isEmpty()) {
            subject = resolveSubjectQuery(ctx, analysis, acc);
        }
        if (subject.isEmpty()) {
            return;
        }
        String normSubject = KnowledgeTextNormalizer.normalizeId(subject);
        String resolvedId = lookupAndResolvePrimarySubject(subject, acc);
        if (acc.matchedItems.isEmpty() && normSubject.contains(":")) {
            resolvedId = normSubject;
        }

        // Check installed mod catalog when asking mod ownership (either for an item id or a mod id).
        java.util.Optional<InstalledModMetadata> directMod = java.util.Optional.empty();
        if (targetingAnalysis.intent() == ObjectTargetingResolver.TargetingIntent.MOD_OWNERSHIP) {
            directMod = knowledgePort.findInstalledMod(subject);
        }

        if (acc.matchedItems.isEmpty() && !resolvedId.contains(":") && directMod.isPresent()) {
            InstalledModMetadata mod = directMod.get();
            acc.resolvedSubjectId = mod.modId();
            acc.markVerified(ctx.capturedAtMs(), "installed_mod_catalog");
            acc.contextNotices.add(truncateNotice(formatInstalledModNotice(mod)));
            if (externalLookupPort instanceof DefaultExternalKnowledgeLookupService defSvc) {
                defSvc.buildDescriptorForMod(mod, "mod_ownership").ifPresent(acc::addExternalLookup);
            } else if (externalLookupPort != null) {
                externalLookupPort.buildDescriptorForMod(mod).ifPresent(acc::addExternalLookup);
            }
            return;
        }

        acc.resolvedSubjectId = resolvedId;
        ModOwnershipResolution ownership = resolvedId.startsWith("#")
                ? ModOwnershipResolution.unknown("tag_has_no_single_mod_owner")
                : knowledgePort.resolveObjectOwnership(resolvedId, "");

        PerceivedObjectSnapshot snapshot = synthesizeSubjectSnapshot(resolvedId, ownership, acc);
        if (snapshot != null && snapshot.isValidTarget()) {
            acc.addPerceivedObject(snapshot);
            addOwnershipAndObjectNotices(snapshot, targetingAnalysis, acc);
            if (ownership.confidence() == OwnershipConfidence.AMBIGUOUS) {
                acc.unknownReasons.add("mod_ownership_ambiguous");
                acc.hasIncompleteSignal = true;
            } else if (ownership.confidence() == OwnershipConfidence.UNKNOWN) {
                acc.unknownReasons.add("mod_ownership_unknown");
                acc.hasIncompleteSignal = true;
            }
            attachExternalLookupForSnapshot(
                    snapshot,
                    buildLookupHint(targetingAnalysis, acc),
                    acc);
        } else if (resolvedId.contains(":") && !resolvedId.startsWith("#")) {
            acc.unknownReasons.add("not_in_local_item_registry");
            acc.hasUnknownSignal = true;
            if (ownership.confidence() == OwnershipConfidence.AMBIGUOUS) {
                acc.unknownReasons.add("mod_ownership_ambiguous");
            } else if (ownership.confidence() == OwnershipConfidence.UNKNOWN) {
                acc.unknownReasons.add("mod_ownership_unknown");
            }
            acc.contextNotices.add(truncateNotice(
                    "本地物品注册表中未找到「" + resolvedId + "」，未推断或伪造其用途或配方。"));
            attachUnregisteredExternalLookup(resolvedId, ownership, buildLookupHint(targetingAnalysis, acc), acc);
        }

        if (!resolvedId.startsWith("#") && !acc.matchedItems.isEmpty()) {
            ModpackKnowledgePort.RecipeQueryResult recipeRes = knowledgePort.findRecipes(
                    resolvedId, true, Math.min(4, KnowledgeEvidenceBundle.MAX_RECIPES));
            absorbRecipeResult(recipeRes, acc);
            ModpackKnowledgePort.UsageQueryResult usageRes = knowledgePort.findItemUses(
                    resolvedId, true, Math.min(6, KnowledgeEvidenceBundle.MAX_USAGES));
            absorbUsageResult(usageRes, acc);
            attachInventoryCountsForTargets(session, ctx, List.of(resolvedId), Map.of(), acc);
        }
    }

    private void enrichSubjectPerceptionAndLookup(
            TurnGameContextCapture ctx,
            EvidenceAccumulator acc,
            String reasonHint) {
        String subjectId = acc.resolvedSubjectId;
        if (subjectId == null || subjectId.isEmpty() || subjectId.startsWith("#")) {
            return;
        }
        PerceivedObjectSnapshot matchingLive = findLivePerceptionForId(ctx, subjectId);
        if (matchingLive == null) {
            ModOwnershipResolution owner = knowledgePort.resolveObjectOwnership(subjectId, "");
            matchingLive = synthesizeSubjectSnapshot(subjectId, owner, acc);
        } else {
            matchingLive = enrichSnapshotOwnership(matchingLive);
        }
        if (matchingLive != null && matchingLive.isValidTarget()) {
            acc.addPerceivedObject(matchingLive);
            boolean lacksLocalKnowledge = acc.recipes.isEmpty() && acc.usages.isEmpty();
            boolean unfamiliarNamespace = !matchingLive.namespace().isEmpty()
                    && !"minecraft".equals(matchingLive.namespace());
            if (lacksLocalKnowledge || unfamiliarNamespace) {
                attachExternalLookupForSnapshot(matchingLive, reasonHint, acc);
            }
        }
    }

    private void attachExternalLookupForSubject(
            TurnGameContextCapture ctx,
            String subjectId,
            String lookupHint,
            EvidenceAccumulator acc) {
        if (subjectId == null || subjectId.isEmpty() || subjectId.startsWith("#")) {
            return;
        }
        PerceivedObjectSnapshot live = findLivePerceptionForId(ctx, subjectId);
        if (live == null) {
            ModOwnershipResolution owner = knowledgePort.resolveObjectOwnership(subjectId, "");
            live = synthesizeSubjectSnapshot(subjectId, owner, acc);
        } else {
            live = enrichSnapshotOwnership(live);
        }
        if (live != null && live.isValidTarget()) {
            attachExternalLookupForSnapshot(live, lookupHint, acc);
        } else {
            ModOwnershipResolution owner = knowledgePort.resolveObjectOwnership(subjectId, "");
            attachUnregisteredExternalLookup(subjectId, owner, lookupHint, acc);
        }
    }

    private void attachUnregisteredExternalLookup(
            String registryId,
            ModOwnershipResolution owner,
            String lookupHint,
            EvidenceAccumulator acc) {
        String id = KnowledgeTextNormalizer.normalizeId(registryId);
        int colon = id.indexOf(':');
        if (colon <= 0 || colon >= id.length() - 1) {
            return;
        }
        String ns = id.substring(0, colon);
        ModOwnershipResolution effectiveOwner = owner == null
                ? ModOwnershipResolution.unknown("unregistered_object")
                : owner;
        List<String> urls = new ArrayList<>();
        for (String rawUrl : effectiveOwner.declaredUrls()) {
            String safe = InstalledModMetadata.sanitizePublicHttpUrl(rawUrl);
            if (!safe.isEmpty()) {
                urls.add(safe);
            }
        }
        acc.addExternalLookup(new ExternalKnowledgeLookupDescriptor(
                PerceivedObjectKind.UNKNOWN.name(),
                id,
                ns,
                id,
                "",
                effectiveOwner.modId(),
                effectiveOwner.modName(),
                effectiveOwner.modVersion(),
                effectiveOwner.minecraftVersion(),
                effectiveOwner.loader(),
                urls,
                effectiveOwner.confidence().name(),
                List.of(),
                lookupHint,
                true));
    }

    private void attachExternalLookupIfHelpful(
            PerceivedObjectSnapshot snapshot,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            EvidenceAccumulator acc) {
        if (snapshot == null || !snapshot.isValidTarget()) {
            return;
        }
        boolean isModded = !"minecraft".equals(snapshot.namespace());
        boolean noLocalRecipes = acc.recipes.isEmpty() && acc.usages.isEmpty();
        boolean nonItem = snapshot.objectKind() != PerceivedObjectKind.ITEM;
        boolean ownershipAsked = targetingAnalysis.asksModOwnership()
                || targetingAnalysis.intent() == ObjectTargetingResolver.TargetingIntent.MOD_OWNERSHIP;
        if (isModded || noLocalRecipes || nonItem || ownershipAsked) {
            attachExternalLookupForSnapshot(snapshot, buildLookupHint(targetingAnalysis, acc), acc);
        }
    }

    private void attachExternalLookupForSnapshot(
            PerceivedObjectSnapshot snapshot, String lookupHint, EvidenceAccumulator acc) {
        if (externalLookupPort == null || snapshot == null || !snapshot.isValidTarget()) {
            return;
        }
        PerceivedObjectSnapshot canonicalSnapshot = canonicalizeLookupSnapshot(snapshot, acc);
        try {
            List<ExternalKnowledgeLookupDescriptor> built =
                    externalLookupPort.buildLookupDescriptorsForBundle(List.of(canonicalSnapshot), lookupHint, 1);
            if (built != null && !built.isEmpty()) {
                acc.addExternalLookup(built.get(0));
            } else {
                externalLookupPort.buildDescriptorForObject(canonicalSnapshot).ifPresent(acc::addExternalLookup);
            }
        } catch (Throwable ignored) {
            // Keep turn resolution safe if a custom lookup port misbehaves.
        }
    }

    private static PerceivedObjectSnapshot canonicalizeLookupSnapshot(
            PerceivedObjectSnapshot snapshot, EvidenceAccumulator acc) {
        if (snapshot == null || acc == null || snapshot.registryId().isEmpty()) {
            return snapshot;
        }
        ItemIdentity matched = acc.matchedItems.get(snapshot.registryId());
        if (matched == null
                || matched.displayName().isBlank()
                || matched.displayName().equals(snapshot.displayName())) {
            return snapshot;
        }
        return new PerceivedObjectSnapshot(
                snapshot.objectKind(),
                snapshot.registryId(),
                snapshot.namespace(),
                matched.displayName(),
                snapshot.translationKey(),
                snapshot.ownership(),
                snapshot.tags(),
                snapshot.stackCount(),
                snapshot.durabilityDamage(),
                snapshot.durabilityMax(),
                snapshot.tooltipSummaries(),
                snapshot.blockStateProperties(),
                snapshot.blockEntityTypeId(),
                snapshot.interactionHint(),
                snapshot.health(),
                snapshot.maxHealth(),
                snapshot.behaviorOrAggressionState(),
                snapshot.possessionStatus(),
                snapshot.possessedTotalCount(),
                snapshot.unknownFields());
    }

    private PerceivedObjectSnapshot findLivePerceptionForId(TurnGameContextCapture ctx, String subjectId) {
        if (ctx == null || subjectId == null || subjectId.isEmpty() || ObjectTargetingResolver.isExcludedId(subjectId)) {
            return null;
        }
        if (ctx.heldItemPerception() != null
                && ctx.heldItemPerception().isValidTarget()
                && subjectId.equalsIgnoreCase(ctx.heldItemPerception().registryId())) {
            return ctx.heldItemPerception();
        }
        if (ctx.targetedObjectPerception() != null
                && ctx.targetedObjectPerception().isValidTarget()
                && subjectId.equalsIgnoreCase(ctx.targetedObjectPerception().registryId())) {
            return ctx.targetedObjectPerception();
        }
        return null;
    }

    private PerceivedObjectSnapshot enrichSnapshotOwnership(PerceivedObjectSnapshot raw) {
        if (raw == null || !raw.isValidTarget()) {
            return raw;
        }
        ModOwnershipResolution current = raw.ownership();
        if (current != null && current.confidence() == OwnershipConfidence.CONFIRMED
                && !current.modVersion().isEmpty()) {
            return raw;
        }
        ModOwnershipResolution resolved = knowledgePort.resolveObjectOwnership(raw.registryId(), "");
        if (resolved == null) {
            return raw;
        }
        boolean shouldUpgrade = current == null
                || resolved.confidence() == OwnershipConfidence.CONFIRMED
                || (current.confidence() == OwnershipConfidence.UNKNOWN
                        && resolved.confidence() != OwnershipConfidence.UNKNOWN)
                || (resolved.confidence() == OwnershipConfidence.AMBIGUOUS
                        && current.confidence() == OwnershipConfidence.INFERRED);
        if (!shouldUpgrade) {
            return raw;
        }
        List<String> updatedUnknowns = new ArrayList<>(raw.unknownFields());
        if (resolved.confidence() == OwnershipConfidence.CONFIRMED
                || resolved.confidence() == OwnershipConfidence.INFERRED) {
            updatedUnknowns.remove("ownership_unknown");
        }
        return new PerceivedObjectSnapshot(
                raw.objectKind(),
                raw.registryId(),
                raw.namespace(),
                raw.displayName(),
                raw.translationKey(),
                resolved,
                raw.tags(),
                raw.stackCount(),
                raw.durabilityDamage(),
                raw.durabilityMax(),
                raw.tooltipSummaries(),
                raw.blockStateProperties(),
                raw.blockEntityTypeId(),
                raw.interactionHint(),
                raw.health(),
                raw.maxHealth(),
                raw.behaviorOrAggressionState(),
                raw.possessionStatus(),
                raw.possessedTotalCount(),
                updatedUnknowns);
    }

    private PerceivedObjectSnapshot synthesizeSubjectSnapshot(
            String registryId, ModOwnershipResolution ownership, EvidenceAccumulator acc) {
        String id = KnowledgeTextNormalizer.normalizeId(registryId);
        if (id.isEmpty() || !id.contains(":") || id.startsWith("#")) {
            return null;
        }
        ItemIdentity matched = acc.matchedItems.get(id);
        String displayName = matched != null && !matched.displayName().isEmpty()
                ? matched.displayName()
                : id;
        List<String> tags = matched != null ? matched.tags() : List.of();
        PerceivedObjectKind kind = matched != null
                ? PerceivedObjectKind.ITEM
                : PerceivedObjectKind.UNKNOWN;
        List<String> unknowns = matched != null
                ? List.of()
                : List.of("not_in_local_item_registry");
        int colon = id.indexOf(':');
        String ns = colon > 0 ? id.substring(0, colon) : "";
        String transKey = matched != null ? "item." + ns + "." + matched.path() : "";
        return new PerceivedObjectSnapshot(
                kind,
                id,
                ns,
                displayName,
                transKey,
                ownership,
                tags,
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.UNKNOWN,
                null,
                unknowns);
    }

    // Rebuild only the newly selected subject. The pre-history bundle may describe another
    // object, including its recipes, inventory, and an obsolete request for clarification.
    static KnowledgeEvidenceBundle conversationalSubject(
            String kind, long capturedAtMs, List<PerceivedObjectSnapshot> candidates) {
        EvidenceAccumulator acc = new EvidenceAccumulator(kind, capturedAtMs);
        if (candidates.size() != 1) {
            boolean ambiguous = !candidates.isEmpty();
            String reason = ambiguous ? "target_reference_ambiguous" : "subject_not_visible_now";
            acc.forceUnknown("object_perception", reason);
            acc.unknownReasons.add(reason);
            acc.contextNotices.add(ambiguous
                    ? "当前有多个匹配的对象，请先问玩家指的是哪一个，或请玩家用准星对准。"
                    : "这次没能确认所指的对象，请玩家重新对准或拿在手里，不要沿用上次的状态。");
        } else {
            PerceivedObjectSnapshot subject = candidates.getFirst();
            acc.resolvedSubjectId = subject.registryId();
            acc.addPerceivedObject(subject);
            acc.markVerified(capturedAtMs, "object_perception");
            addOwnershipAndObjectNotices(subject, null, acc);
            new DefaultExternalKnowledgeLookupService().buildDescriptorForObject(subject, kind)
                    .ifPresent(acc::addExternalLookup);
        }
        return acc.build();
    }

    private static void addOwnershipAndObjectNotices(
            PerceivedObjectSnapshot snap,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis,
            EvidenceAccumulator acc) {
        String label = snap.displayName().isEmpty() || snap.displayName().equalsIgnoreCase(snap.registryId())
                ? snap.registryId()
                : snap.displayName() + " (" + snap.registryId() + ")";
        String kindZh = switch (snap.objectKind()) {
            case ITEM -> "物品";
            case BLOCK -> "方块";
            case ENTITY -> "生物/实体";
            case STRUCTURE -> "结构";
            case MOD -> "模组";
            case UNKNOWN -> "未知对象";
        };
        acc.contextNotices.add(truncateNotice("识别" + kindZh + "：" + label));

        ModOwnershipResolution owner = snap.ownership();
        if (owner != null) {
            String ownerNotice = switch (owner.confidence()) {
                case CONFIRMED -> "模组归属[CONFIRMED]：" + (owner.modName().isEmpty() ? owner.modId() : owner.modName())
                        + (owner.modVersion().isEmpty() ? "" : " " + owner.modVersion());
                case INFERRED -> "模组归属[INFERRED]：按命名空间推断为 " + owner.modId() + "（缺少已确认模组元数据）";
                case AMBIGUOUS -> "模组归属[AMBIGUOUS]：候选 " + String.join("/", owner.candidateModIds());
                case UNKNOWN -> "模组归属[UNKNOWN]：" + (owner.reason().isEmpty() ? "未确认来源" : owner.reason());
            };
            acc.contextNotices.add(truncateNotice(ownerNotice));
        }

        if (snap.objectKind() == PerceivedObjectKind.ENTITY) {
            if (snap.health() != null && snap.maxHealth() != null) {
                acc.contextNotices.add(truncateNotice(
                        "生命值：" + formatFloatClean(snap.health()) + "/" + formatFloatClean(snap.maxHealth())));
            }
            String agg = snap.behaviorOrAggressionState();
            if (!agg.isEmpty()) {
                String aggNotice = switch (agg) {
                    case PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE ->
                            "行为状态：敌对类型生物但当前未处于主动攻击状态（HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE）。";
                    case PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE ->
                            "行为状态：当前处于攻击或锁定目标状态（CURRENTLY_AGGRESSIVE）。";
                    case PerceivedObjectSnapshot.AGGRESSION_ANGRY_NEUTRAL ->
                            "行为状态：中立生物当前被激怒（ANGRY_NEUTRAL）。";
                    case PerceivedObjectSnapshot.AGGRESSION_NEUTRAL_CALM ->
                            "行为状态：中立生物且当前平静（NEUTRAL_CALM）。";
                    case PerceivedObjectSnapshot.AGGRESSION_TAMED_OR_ALLY ->
                            "行为状态：已驯服或友方生物（TAMED_OR_ALLY）。";
                    case PerceivedObjectSnapshot.AGGRESSION_PASSIVE ->
                            "行为标签：被动（PASSIVE），不保证靠近或互动安全。";
                    default -> "行为状态：攻击性或行为当前未知（UNKNOWN）。";
                };
                acc.contextNotices.add(truncateNotice(aggNotice));
            }
        } else if (snap.objectKind() == PerceivedObjectKind.BLOCK) {
            if (snap.unknownFields().contains("unopened_loot_container_restricted")) {
                acc.contextNotices.add("该容器为未开启战利品容器，内容物受保护为 UNKNOWN。");
            } else if (!snap.interactionHint().isEmpty()) {
                acc.contextNotices.add(truncateNotice("方块特征：" + snap.interactionHint()));
            }
        } else if (snap.objectKind() == PerceivedObjectKind.ITEM && snap.durabilityMax() > 0) {
            int remaining = Math.max(0, snap.durabilityMax() - snap.durabilityDamage());
            acc.contextNotices.add("耐久：" + remaining + "/" + snap.durabilityMax());
        }

        if (targetingAnalysis != null
                && targetingAnalysis.asksUsesOrCapability()
                && snap.objectKind() == PerceivedObjectKind.ITEM
                && acc.usages.isEmpty()) {
            acc.contextNotices.add("本地未查到该物品作为配方原料的用途，可结合外部资料查询。");
        }
    }

    private static String formatInstalledModNotice(InstalledModMetadata mod) {
        String name = mod.displayName().isEmpty() ? mod.modId() : mod.displayName();
        String ver = mod.version().isEmpty() ? "版本未知" : mod.version();
        String status = mod.metadataPresent() ? "CONFIRMED" : "ABSENT_METADATA";
        return "已安装模组[" + status + "]：" + name + " (" + mod.modId() + " " + ver + ")";
    }

    private static String buildLookupHint(
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis, EvidenceAccumulator acc) {
        if (targetingAnalysis != null
                && targetingAnalysis.intent() == ObjectTargetingResolver.TargetingIntent.MOD_OWNERSHIP) {
            return "mod_ownership_lookup";
        }
        if (acc.recipes.isEmpty() && acc.usages.isEmpty()) {
            return "unfamiliar_object_or_no_local_recipes";
        }
        return "local_object_identification";
    }

    private static void appendCurrentLocationNotice(
            String playerMessage, TurnGameContextCapture ctx, EvidenceAccumulator acc) {
        if (ctx == null) {
            return;
        }
        boolean hasBiome = !ctx.currentBiomeId().isEmpty() || !ctx.currentBiomeDisplayName().isEmpty();
        boolean hasStructures = !ctx.currentStructureNames().isEmpty();
        if (!hasBiome && !hasStructures) {
            return;
        }
        StringBuilder sb = new StringBuilder("当前所在：");
        if (hasBiome) {
            String displayNameOrId = !ctx.currentBiomeDisplayName().isEmpty()
                    ? ctx.currentBiomeDisplayName()
                    : ctx.currentBiomeId();
            sb.append("群系=").append(displayNameOrId);
        }
        if (hasStructures) {
            if (hasBiome) {
                sb.append('，');
            }
            sb.append("正处于结构=").append(String.join("、", ctx.currentStructureNames()));
        } else if (isExplicitLocationQuestion(playerMessage)) {
            if (hasBiome) {
                sb.append('，');
            }
            sb.append("当前未处于已知结构内部");
        }
        if (!ctx.timeOfDay().isEmpty()) {
            sb.append("，时段=").append(ctx.timeOfDay());
        }
        if (!ctx.weather().isEmpty()) {
            sb.append("，天气=").append(ctx.weather());
        }
        acc.contextNotices.add(truncateNotice(sb.toString()));
    }

    private boolean isKnowledgeIndexReady() {
        ModpackKnowledgePort.KnowledgeMetrics metrics = knowledgePort.getMetrics();
        return metrics == null || metrics.indexReady();
    }

    private static void appendIndexNotReadyNotice(EvidenceAccumulator acc) {
        acc.unknownReasons.add("local_recipe_index_not_ready");
        acc.hasUnknownSignal = true;
        acc.contextNotices.add(truncateNotice(
                "世界加载后本地配方索引仍在整理中，暂未查到完整配方（可用自然口吻说明索引仍在完成中）。"));
    }

    private boolean shouldAttachExplorationObservations(
            String playerMessage,
            QuestionAnalysis analysis,
            ObjectTargetingResolver.TargetingAnalysis targetingAnalysis) {
        if (explorationPort == null) {
            return false;
        }
        return isExplorationOrAdviceText(playerMessage);
    }

    private static boolean isExplorationOrAdviceText(String playerMessage) {
        if (playerMessage == null || playerMessage.isBlank()) {
            return false;
        }
        String lower = playerMessage.toLowerCase(Locale.ROOT);
        for (int i = 0; i < EXPLORATION_OR_ADVICE_MARKERS.length; i++) {
            if (lower.contains(EXPLORATION_OR_ADVICE_MARKERS[i])) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExplicitLocationQuestion(String playerMessage) {
        if (playerMessage == null || playerMessage.isBlank()) {
            return false;
        }
        String lower = playerMessage.toLowerCase(Locale.ROOT);
        return QuestionAnalyzer.isLocationPlaceQuestion(lower)
                || containsAny(lower, "在结构里", "在遗迹里");
    }

    private static boolean isLocationOrNearbyQuestion(String playerMessage) {
        if (playerMessage == null || playerMessage.isBlank()) {
            return false;
        }
        String lower = playerMessage.toLowerCase(Locale.ROOT);
        if (isExplicitLocationQuestion(lower) || ObjectTargetingResolver.hasNearbyLocationCue(lower)) {
            return true;
        }
        return containsAny(
                lower,
                "这儿", "那儿", "这里", "那里",
                "什么天气", "现在几点", "几点了", "天黑", "天亮",
                "around here");
    }

    private static boolean isNearbyEntityQuestion(
            String playerMessage, ObjectTargetingResolver.TargetingAnalysis targetingAnalysis) {
        return ObjectTargetingResolver.isNearbyEntityTargetingCue(playerMessage, targetingAnalysis);
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private void attachExplorationObservations(
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture ctx,
            EvidenceAccumulator acc) {
        if (explorationPort == null || session == null) {
            return;
        }
        List<ExplorationObservation> raw;
        try {
            raw = explorationPort.getVisibleObservations(
                    session, null, KnowledgeEvidenceBundle.MAX_EXPLORATION_OBSERVATIONS);
        } catch (Throwable ex) {
            acc.unknownReasons.add("exploration_observations_unavailable");
            acc.hasIncompleteSignal = true;
            return;
        }
        if (raw == null || raw.isEmpty()) {
            return;
        }

        List<String> summaryParts = new ArrayList<>();
        for (ExplorationObservation obs : raw) {
            if (obs == null || !obs.isPublic() || obs.registryId().isEmpty()) {
                continue;
            }
            if (acc.explorationObservations.size() >= KnowledgeEvidenceBundle.MAX_EXPLORATION_OBSERVATIONS) {
                acc.omittedReasons.add("exploration_observations_bounded");
                break;
            }
            acc.addExplorationObservation(obs);
            if (obs.kind() != ExplorationObservation.ObservationKind.ITEM_OBSERVED && summaryParts.size() < 3) {
                String label = obs.displayName().isEmpty() ? obs.registryId() : obs.displayName();
                summaryParts.add(label + "[" + obs.encounterState().name() + "]");
            }
        }
        if (!summaryParts.isEmpty()) {
            acc.contextNotices.add(truncateNotice(
                    "过往探索记录（探索观察，非当前脚下位置，无坐标，结构完成度=UNKNOWN）：" + String.join("、", summaryParts)));
        }
    }

    private static String truncateNotice(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String single = KnowledgeTextNormalizer.sanitizeSingleLine(text, MAX_WIRE_NOTICE_CHARS);
        return single;
    }

    private static String formatFloatClean(double value) {
        if (Math.abs(value - Math.round(value)) < 0.05d) {
            return Long.toString(Math.round(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private String resolveSubjectQuery(
            TurnGameContextCapture ctx,
            QuestionAnalysis analysis,
            EvidenceAccumulator acc) {
        String explicit = analysis.explicitSubjectQuery();
        MainHandCaptureResult mainHand = ctx.mainHand();
        boolean hasPresentHand = mainHand.isPresent() && !mainHand.mainHandItem().empty();
        if (!explicit.isEmpty()) {
            if (analysis.hasHandAnchor() && hasPresentHand && !isStrongRegisteredItemMatch(explicit)) {
                return KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
            }
            return explicit;
        }
        if (hasPresentHand) {
            return KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
        }
        if (!analysis.hasHandAnchor() && !ctx.targetId().isEmpty()) {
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

    private String resolveSubjectQueryQuiet(
            String playerMessage, TurnGameContextCapture ctx, QuestionAnalysis analysis) {
        String explicit = analysis.explicitSubjectQuery();
        MainHandCaptureResult mainHand = ctx.mainHand();
        boolean hasPresentHand = mainHand.isPresent() && !mainHand.mainHandItem().empty();
        if (!explicit.isEmpty()) {
            if (analysis.hasHandAnchor() && hasPresentHand && !isStrongRegisteredItemMatch(explicit)) {
                return KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
            }
            return explicit;
        }
        if (!analysis.deicticReference() || isLocationOrNearbyQuestion(playerMessage)) {
            return "";
        }
        if (hasPresentHand) {
            return KnowledgeTextNormalizer.normalizeId(mainHand.mainHandItem().itemId());
        }
        if (!analysis.hasHandAnchor() && !ctx.targetId().isEmpty()) {
            return KnowledgeTextNormalizer.normalizeId(ctx.targetId());
        }
        return "";
    }

    private boolean isStrongRegisteredItemMatch(String explicit) {
        if (explicit == null || explicit.isBlank()) {
            return false;
        }
        if (explicit.startsWith("#") || explicit.contains(":")) {
            return true;
        }
        ModpackKnowledgePort.ItemLookupResult hit = knowledgePort.inspectItem(explicit, 1);
        return hit != null
                && !hit.items().isEmpty()
                && KnowledgeTextNormalizer.scoreItemMatch(explicit, hit.items().get(0)) >= 850;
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

    private ShortfallMissingTargets computeAndAttachShortfalls(
            SessionContext session,
            TurnGameContextCapture ctx,
            List<RecipeRecord> recipes,
            EvidenceAccumulator acc) {
        int recipeCount = Math.min(MAX_RECIPES_FOR_SHORTFALL, recipes.size());
        List<RecipeRecord> selectedRecipes = recipes.subList(0, recipeCount);

        LinkedHashMap<RecipeRecord, List<GroupedIngredient>> groupedByRecipe = new LinkedHashMap<>();
        LinkedHashSet<String> queryTargets = new LinkedHashSet<>();
        Map<String, ModpackKnowledgePort.TagMembershipResolution> tagResolutions = new LinkedHashMap<>();
        Map<String, Set<String>> tagMembersMap = new LinkedHashMap<>();

        for (RecipeRecord recipe : selectedRecipes) {
            List<GroupedIngredient> grouped = groupRecipeInputs(recipe);
            groupedByRecipe.put(recipe, grouped);
            for (GroupedIngredient ing : grouped) {
                if (ing.customOrUnsupported) {
                    continue;
                }
                if (ing.isFluidOrChemical()) {
                    acc.unknownReasons.add(RecipeIngredientSpec.KIND_CHEMICAL.equals(ing.kind)
                            ? "chemical_tank_state_unknown"
                            : "fluid_tank_state_unknown");
                    continue;
                }
                if (ing.tagId != null) {
                    queryTargets.add("#" + ing.tagId);
                    ModpackKnowledgePort.TagMembershipResolution tagRes = tagResolutions.computeIfAbsent(
                            ing.tagId, knowledgePort::resolveCompleteTagMembership);
                    if (tagRes.resolved()) {
                        tagMembersMap.put(ing.tagId, tagRes.memberItemIds());
                        if (!tagRes.complete()) {
                            String reason = tagRes.unknownReason().isEmpty()
                                    ? "tag_membership_incomplete:#" + ing.tagId
                                    : tagRes.unknownReason();
                            acc.unknownReasons.add(reason);
                            acc.hasIncompleteSignal = true;
                        }
                    } else {
                        String reason = tagRes.unknownReason().isEmpty()
                                ? "unresolved_tag:#" + ing.tagId
                                : tagRes.unknownReason();
                        acc.unknownReasons.add(reason);
                        acc.hasUnknownSignal = true;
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
        InventoryEvidenceSnapshot containerSnapshot = null;
        if (!queryTargets.isEmpty()) {
            counts = safeCountItems(session, ctx, queryTargets, tagMembersMap, acc);
            addBoundedItemCounts(counts, acc);
            containerSnapshot = safeInspectInventoryForItems(
                    session,
                    ctx,
                    queryTargets,
                    tagMembersMap,
                    SHORTFALL_SNAPSHOT_MAX_CONTAINERS,
                    SHORTFALL_SNAPSHOT_MAX_ITEMS,
                    acc);
        }

        boolean carriedVerified = ctx.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        if (!carriedVerified) {
            acc.unknownReasons.add("carried_inventory_unknown");
            acc.unknownReasons.addAll(ctx.unknownFields());
        }

        InventoryPools pools = buildInventoryPools(ctx, carriedVerified, containerSnapshot);
        LinkedHashSet<String> neededTargets = new LinkedHashSet<>();
        Map<String, Set<String>> neededTagMembers = new LinkedHashMap<>();

        for (Map.Entry<RecipeRecord, List<GroupedIngredient>> entry : groupedByRecipe.entrySet()) {
            RecipeRecord recipe = entry.getKey();
            String outputId = recipe.outputs().isEmpty() ? acc.resolvedSubjectId : recipe.outputs().get(0).itemId();
            int outputCount = recipe.outputs().isEmpty() ? 1 : Math.max(1, recipe.outputs().get(0).count());

            List<MaterialShortfallEntry> recipeShortfalls = computeRecipeShortfalls(
                    recipe.recipeId(),
                    outputId,
                    outputCount,
                    entry.getValue(),
                    tagResolutions,
                    counts,
                    pools);

            for (int i = 0; i < recipeShortfalls.size(); i++) {
                if (acc.shortfalls.size() >= KnowledgeEvidenceBundle.MAX_SHORTFALLS) {
                    acc.omittedReasons.add("shortfalls_bounded");
                    return new ShortfallMissingTargets(
                            Set.copyOf(neededTargets),
                            Map.copyOf(neededTagMembers),
                            containerSnapshot,
                            SHORTFALL_SNAPSHOT_MAX_CONTAINERS);
                }
                MaterialShortfallEntry shortfall = recipeShortfalls.get(i);
                acc.shortfalls.add(shortfall);

                GroupedIngredient ing = entry.getValue().get(i);
                if (!ing.customOrUnsupported && !ing.isFluidOrChemical()
                        && (shortfall.missingFromCarried() == null || shortfall.missingFromCarried() > 0)) {
                    recordMissingTarget(ing, tagResolutions, neededTargets, neededTagMembers);
                }
            }
        }
        return new ShortfallMissingTargets(
                Set.copyOf(neededTargets),
                Map.copyOf(neededTagMembers),
                containerSnapshot,
                SHORTFALL_SNAPSHOT_MAX_CONTAINERS);
    }

    private static void addBoundedItemCounts(List<AggregatedItemCount> counts, EvidenceAccumulator acc) {
        if (counts == null || counts.isEmpty()) {
            return;
        }
        if (acc.itemCounts.size() + counts.size() <= KnowledgeEvidenceBundle.MAX_ITEM_COUNTS) {
            for (AggregatedItemCount c : counts) {
                acc.addItemCount(c);
            }
            return;
        }
        for (AggregatedItemCount c : counts) {
            if (c != null && hasAnyObservedCount(c)) {
                acc.addItemCount(c);
            }
        }
        for (AggregatedItemCount c : counts) {
            if (acc.itemCounts.size() >= KnowledgeEvidenceBundle.MAX_ITEM_COUNTS) {
                acc.omittedReasons.add("item_counts_bounded");
                break;
            }
            acc.addItemCount(c);
        }
    }

    private static boolean hasAnyObservedCount(AggregatedItemCount c) {
        return (c.verifiedCarriedCount() != null && c.verifiedCarriedCount() > 0)
                || (c.verifiedAccessibleStorageCount() != null && c.verifiedAccessibleStorageCount() > 0)
                || (c.historicalObservedStorageCount() != null && c.historicalObservedStorageCount() > 0);
    }

    private static void recordMissingTarget(
            GroupedIngredient ing,
            Map<String, ModpackKnowledgePort.TagMembershipResolution> tagResolutions,
            Set<String> neededTargets,
            Map<String, Set<String>> neededTagMembers) {
        if (ing.tagId != null) {
            ModpackKnowledgePort.TagMembershipResolution tagRes = tagResolutions.get(ing.tagId);
            if (tagRes != null && tagRes.resolved() && !tagRes.memberItemIds().isEmpty()) {
                neededTargets.add("#" + ing.tagId);
                neededTagMembers.put(ing.tagId, tagRes.memberItemIds());
            }
            return;
        }
        for (IngredientAlternative alt : ing.alternatives) {
            if (alt != null && !alt.itemId().isEmpty()) {
                neededTargets.add(alt.itemId());
            }
        }
    }

    private List<MaterialShortfallEntry> computeRecipeShortfalls(
            String recipeId,
            String outputId,
            int outputCount,
            List<GroupedIngredient> grouped,
            Map<String, ModpackKnowledgePort.TagMembershipResolution> tagResolutions,
            List<AggregatedItemCount> counts,
            InventoryPools pools) {
        MaterialShortfallEntry[] results = new MaterialShortfallEntry[grouped.size()];
        List<ResolvableGroup> consumableResolvable = new ArrayList<>();

        for (int i = 0; i < grouped.size(); i++) {
            GroupedIngredient ing = grouped.get(i);
            if (ing.customOrUnsupported) {
                results[i] = new MaterialShortfallEntry(
                        recipeId,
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
                        "custom_ingredient_unsupported:" + ing.unsupportedReason);
                continue;
            }
            if (ing.isFluidOrChemical()) {
                String prefix = RecipeIngredientSpec.KIND_CHEMICAL.equals(ing.kind)
                        ? "chemical_tank_unknown:"
                        : "fluid_tank_unknown:";
                String rate = ing.perTickUsage ? " per_tick" : "";
                results[i] = new MaterialShortfallEntry(
                        recipeId,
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
                        prefix + ing.exactAmount + " " + ing.unit + rate);
                continue;
            }

            ResolvableGroup resolvedGroup = buildResolvableGroup(i, ing, tagResolutions);
            if (resolvedGroup == null) {
                ModpackKnowledgePort.TagMembershipResolution tagRes = tagResolutions.get(ing.tagId);
                String reason = (tagRes != null && !tagRes.unknownReason().isEmpty())
                        ? tagRes.unknownReason()
                        : "unresolved_tag:#" + ing.tagId;
                results[i] = new MaterialShortfallEntry(
                        recipeId,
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
                        reason);
                continue;
            }

            if (ing.isToolOrCatalyst()) {
                // TOOL and CATALYST are unconsumed; never pass them into P1-001 Dinic consumable allocation.
                MaterialShortfallEntry baseEntry = computeDisjointGroupShortfall(
                        recipeId, outputId, outputCount, resolvedGroup, counts, pools);
                String roleNote = RecipeIngredientSpec.ROLE_TOOL.equals(ing.ingredientRole)
                        ? "tool_not_consumed"
                        : "catalyst_not_consumed";
                String mergedNote = baseEntry.note().isEmpty()
                        ? roleNote
                        : baseEntry.note() + "; " + roleNote;
                results[i] = new MaterialShortfallEntry(
                        baseEntry.recipeId(),
                        baseEntry.outputItemId(),
                        baseEntry.outputCount(),
                        baseEntry.ingredientLabel(),
                        baseEntry.requiredItemOrTag(),
                        baseEntry.requiredCount(),
                        baseEntry.verifiedCarriedCount(),
                        baseEntry.verifiedAccessibleCount(),
                        baseEntry.historicalObservedCount(),
                        baseEntry.missingFromCarried(),
                        baseEntry.hasUnknownStorage(),
                        mergedNote);
            } else {
                consumableResolvable.add(resolvedGroup);
            }
        }

        if (consumableResolvable.isEmpty()) {
            return Arrays.asList(results);
        }

        // P1-001 Dinic max-flow ONLY on CONSUMABLE item stacks.
        List<List<ResolvableGroup>> components = partitionConnectedComponents(consumableResolvable);
        for (List<ResolvableGroup> component : components) {
            if (component.size() == 1) {
                ResolvableGroup single = component.get(0);
                results[single.originalIndex] = computeDisjointGroupShortfall(
                        recipeId, outputId, outputCount, single, counts, pools);
            } else {
                computeOverlappingComponentShortfalls(
                        recipeId, outputId, outputCount, component, counts, pools, results);
            }
        }

        return Arrays.asList(results);
    }

    private static ResolvableGroup buildResolvableGroup(
            int index,
            GroupedIngredient ing,
            Map<String, ModpackKnowledgePort.TagMembershipResolution> tagResolutions) {
        if (ing.tagId != null) {
            ModpackKnowledgePort.TagMembershipResolution tagRes = tagResolutions.get(ing.tagId);
            if (tagRes == null || !tagRes.resolved()) {
                return null;
            }
            boolean hasReqComponents = hasAnyRequiredComponents(ing);
            String incompleteReason = tagRes.complete()
                    ? ""
                    : (tagRes.unknownReason().isEmpty()
                            ? "tag_membership_incomplete:#" + ing.tagId
                            : tagRes.unknownReason());
            return new ResolvableGroup(
                    index,
                    ing,
                    tagRes.memberItemIds(),
                    hasReqComponents,
                    !tagRes.complete(),
                    incompleteReason);
        }
        Set<String> allowedIds = new LinkedHashSet<>();
        for (IngredientAlternative alt : ing.alternatives) {
            if (alt != null && !alt.itemId().isEmpty()) {
                allowedIds.add(alt.itemId());
            }
        }
        return new ResolvableGroup(
                index,
                ing,
                Set.copyOf(allowedIds),
                hasAnyRequiredComponents(ing),
                false,
                "");
    }

    private static List<List<ResolvableGroup>> partitionConnectedComponents(List<ResolvableGroup> groups) {
        int n = groups.size();
        if (n <= 1) {
            return List.of(groups);
        }
        boolean[] visited = new boolean[n];
        List<List<ResolvableGroup>> components = new ArrayList<>();
        int[] queue = new int[n];
        for (int start = 0; start < n; start++) {
            if (visited[start]) {
                continue;
            }
            visited[start] = true;
            int qh = 0;
            int qt = 0;
            queue[qt++] = start;
            List<ResolvableGroup> component = new ArrayList<>();
            while (qh < qt) {
                int cur = queue[qh++];
                ResolvableGroup curGroup = groups.get(cur);
                component.add(curGroup);
                for (int next = 0; next < n; next++) {
                    if (!visited[next] && domainsOverlap(curGroup.domainItemIds, groups.get(next).domainItemIds)) {
                        visited[next] = true;
                        queue[qt++] = next;
                    }
                }
            }
            components.add(component);
        }
        return components;
    }

    private static boolean domainsOverlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        Set<String> smaller = a.size() <= b.size() ? a : b;
        Set<String> larger = a.size() <= b.size() ? b : a;
        for (String id : smaller) {
            if (larger.contains(id)) {
                return true;
            }
        }
        return false;
    }

    private MaterialShortfallEntry computeDisjointGroupShortfall(
            String recipeId,
            String outputId,
            int outputCount,
            ResolvableGroup group,
            List<AggregatedItemCount> counts,
            InventoryPools pools) {
        GroupedIngredient ing = group.ing;
        if (group.hasRequiredComponents) {
            return computeComponentSensitiveDisjointShortfall(
                    recipeId, outputId, outputCount, group, counts, pools);
        }

        Integer carriedSum;
        Integer accessibleSum;
        Integer historicalSum;
        boolean hasUnknown = !pools.carriedVerified || group.tagIncomplete || pools.anyUnknownContainer;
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
                AggregateSum summed = sumMatchingItemRows(counts, group.domainItemIds, pools.carriedVerified);
                carriedSum = summed.carried;
                accessibleSum = summed.accessible;
                historicalSum = summed.historical;
                hasUnknown = hasUnknown || summed.hasUnknown;
                notes.addAll(summed.reasons);
            }
            if (!group.tagIncomplete && group.domainItemIds.isEmpty()) {
                notes.add("empty_tag");
            }
        } else {
            AggregateSum summed = sumMatchingItemRows(counts, group.domainItemIds, pools.carriedVerified);
            carriedSum = summed.carried;
            accessibleSum = summed.accessible;
            historicalSum = summed.historical;
            hasUnknown = hasUnknown || summed.hasUnknown;
            notes.addAll(summed.reasons);
        }

        if (!pools.carriedVerified) {
            carriedSum = null;
            notes.add("carried_inventory_unknown");
        }
        if (group.tagIncomplete && !group.tagIncompleteReason.isEmpty()) {
            notes.add(group.tagIncompleteReason);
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

    private MaterialShortfallEntry computeComponentSensitiveDisjointShortfall(
            String recipeId,
            String outputId,
            int outputCount,
            ResolvableGroup group,
            List<AggregatedItemCount> counts,
            InventoryPools pools) {
        GroupedIngredient ing = group.ing;
        Integer carriedCount = pools.carriedVerified ? sumMatchingStacks(group, pools.carriedStacks()) : null;
        Integer accessibleCount = pools.anyVerifiedContainer()
                ? sumMatchingStacks(group, pools.verifiedAccessibleStacks())
                : null;
        Integer historicalCount = pools.anyHistoricalContainer()
                ? sumMatchingStacks(group, pools.historicalStacks())
                : null;

        boolean hasUnknown = !pools.carriedVerified || group.tagIncomplete || pools.anyUnknownContainer;
        LinkedHashSet<String> notes = new LinkedHashSet<>();
        notes.add("component_sensitive_match");
        for (AggregatedItemCount row : counts) {
            if (row != null && group.domainItemIds.contains(row.itemId()) && row.hasUnknownSources()) {
                hasUnknown = true;
                notes.addAll(row.unknownReasons());
            }
        }
        if (!pools.carriedVerified) {
            notes.add("carried_inventory_unknown");
        }
        if (group.tagIncomplete && !group.tagIncompleteReason.isEmpty()) {
            notes.add(group.tagIncompleteReason);
        }
        if (historicalCount != null && historicalCount > 0) {
            notes.add("historical_storage_not_counted_as_carried");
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
                historicalCount,
                missing,
                hasUnknown,
                String.join("; ", notes));
    }

    private void computeOverlappingComponentShortfalls(
            String recipeId,
            String outputId,
            int outputCount,
            List<ResolvableGroup> component,
            List<AggregatedItemCount> counts,
            InventoryPools pools,
            MaterialShortfallEntry[] out) {
        int gCount = component.size();
        int[] carriedAllocated = pools.carriedVerified
                ? allocatePoolWithMaxFlow(component, pools.carriedStacks())
                : null;
        int[] accessibleAllocated = pools.anyVerifiedContainer()
                ? allocatePoolWithMaxFlow(component, pools.verifiedAccessibleStacks())
                : null;
        int[] historicalAllocated = pools.anyHistoricalContainer()
                ? allocatePoolWithMaxFlow(component, pools.historicalStacks())
                : null;

        for (int i = 0; i < gCount; i++) {
            ResolvableGroup group = component.get(i);
            GroupedIngredient ing = group.ing;
            Integer carriedVal = carriedAllocated == null ? null : carriedAllocated[i];
            Integer accessibleVal = accessibleAllocated == null ? null : accessibleAllocated[i];
            Integer historicalVal = historicalAllocated == null ? null : historicalAllocated[i];
            Integer missingVal = carriedVal == null ? null : Math.max(0, ing.requiredCount - carriedVal);

            boolean hasUnknown = !pools.carriedVerified || group.tagIncomplete || pools.anyUnknownContainer;
            LinkedHashSet<String> notes = new LinkedHashSet<>();
            notes.add(group.hasRequiredComponents
                    ? "overlapping_component_sensitive_allocated"
                    : "overlapping_ingredient_allocated");
            if (countsHaveUnknownForGroup(counts, group, notes)) {
                hasUnknown = true;
            }
            if (!pools.carriedVerified) {
                notes.add("carried_inventory_unknown");
            }
            if (group.tagIncomplete && !group.tagIncompleteReason.isEmpty()) {
                notes.add(group.tagIncompleteReason);
            }
            if (historicalVal != null && historicalVal > 0) {
                notes.add("historical_storage_not_counted_as_carried");
            }

            out[group.originalIndex] = new MaterialShortfallEntry(
                    recipeId,
                    outputId,
                    outputCount,
                    ing.label,
                    ing.requiredKey,
                    ing.requiredCount,
                    carriedVal,
                    accessibleVal,
                    historicalVal,
                    missingVal,
                    hasUnknown,
                    String.join("; ", notes));
        }
    }

    private static boolean countsHaveUnknownForGroup(
            List<AggregatedItemCount> counts,
            ResolvableGroup group,
            Set<String> outNotes) {
        boolean unknown = false;
        String tagTarget = group.ing.tagId == null ? null : "#" + group.ing.tagId;
        for (AggregatedItemCount row : counts) {
            if (row == null) {
                continue;
            }
            boolean matchesRow = (tagTarget != null && tagTarget.equalsIgnoreCase(row.itemId()))
                    || group.domainItemIds.contains(row.itemId());
            if (matchesRow && row.hasUnknownSources()) {
                unknown = true;
                outNotes.addAll(row.unknownReasons());
            }
        }
        return unknown;
    }

    private static int[] allocatePoolWithMaxFlow(
            List<ResolvableGroup> component,
            List<ItemStackData> poolStacks) {
        int gCount = component.size();
        int[] allocated = new int[gCount];
        if (poolStacks == null || poolStacks.isEmpty()) {
            return allocated;
        }

        // Collapse identical physical variants and further coalesce supply buckets with identical
        // matching group sets so large inventories (36+ or hundreds of stacks) solve in microseconds.
        Map<BitSet, Long> bucketCountsByMask = new LinkedHashMap<>();
        Map<StackVariantKey, BitSet> variantMaskCache = new HashMap<>();

        for (ItemStackData stack : poolStacks) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            StackVariantKey variantKey = new StackVariantKey(
                    stack.itemId(), stack.componentSignature(), stack.enchantments(), stack.components());
            BitSet mask = variantMaskCache.get(variantKey);
            if (mask == null) {
                mask = new BitSet(gCount);
                for (int g = 0; g < gCount; g++) {
                    if (matchesResolvableGroup(component.get(g), stack)) {
                        mask.set(g);
                    }
                }
                variantMaskCache.put(variantKey, mask);
            }
            if (!mask.isEmpty()) {
                bucketCountsByMask.merge(mask, (long) stack.count(), Long::sum);
            }
        }

        if (bucketCountsByMask.isEmpty()) {
            return allocated;
        }

        // Order edges by specificity (component-restricted / non-tag / smaller domain first)
        // for deterministic intuitive tie-breaking among equally maximum flows.
        List<Integer> groupPreferenceOrder = new ArrayList<>(gCount);
        for (int g = 0; g < gCount; g++) {
            groupPreferenceOrder.add(g);
        }
        groupPreferenceOrder.sort((aIdx, bIdx) -> {
            ResolvableGroup a = component.get(aIdx);
            ResolvableGroup b = component.get(bIdx);
            int cmp = Boolean.compare(b.hasRequiredComponents, a.hasRequiredComponents);
            if (cmp != 0) {
                return cmp;
            }
            cmp = Boolean.compare(a.ing.tagId != null, b.ing.tagId != null);
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(a.domainItemIds.size(), b.domainItemIds.size());
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(a.originalIndex, b.originalIndex);
        });

        int uCount = bucketCountsByMask.size();
        int source = 0;
        int sink = 1 + uCount + gCount;
        int estimatedEdges = uCount + gCount + uCount * gCount;
        DinicMaxFlow dinic = new DinicMaxFlow(sink + 1, estimatedEdges);

        int uIdx = 0;
        for (Map.Entry<BitSet, Long> bucket : bucketCountsByMask.entrySet()) {
            int supplyNode = 1 + uIdx;
            int supplyCap = (int) Math.min(1_000_000L, bucket.getValue());
            dinic.addEdge(source, supplyNode, supplyCap);
            BitSet mask = bucket.getKey();
            for (int g : groupPreferenceOrder) {
                if (mask.get(g)) {
                    int groupNode = 1 + uCount + g;
                    int reqCap = component.get(g).ing.requiredCount;
                    dinic.addEdge(supplyNode, groupNode, Math.min(supplyCap, reqCap));
                }
            }
            uIdx++;
        }

        int[] sinkEdgeIndices = new int[gCount];
        for (int g = 0; g < gCount; g++) {
            int groupNode = 1 + uCount + g;
            sinkEdgeIndices[g] = dinic.addEdge(groupNode, sink, component.get(g).ing.requiredCount);
        }

        dinic.maxFlow(source, sink);

        for (int g = 0; g < gCount; g++) {
            int req = component.get(g).ing.requiredCount;
            allocated[g] = Math.max(0, req - dinic.edgeCapacity(sinkEdgeIndices[g]));
        }
        return allocated;
    }

    private static int sumMatchingStacks(ResolvableGroup group, List<ItemStackData> stacks) {
        if (stacks == null || stacks.isEmpty()) {
            return 0;
        }
        long sum = 0L;
        for (ItemStackData stack : stacks) {
            if (matchesResolvableGroup(group, stack)) {
                sum += stack.count();
            }
        }
        return (int) Math.min(999_999L, sum);
    }

    private static boolean matchesResolvableGroup(ResolvableGroup group, ItemStackData stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (!group.domainItemIds.contains(stack.itemId())) {
            return false;
        }
        if (!group.hasRequiredComponents) {
            return true;
        }
        return matchesAnyAlternative(group.ing.alternatives, stack);
    }

    private static boolean hasAnyRequiredComponents(GroupedIngredient ing) {
        for (IngredientAlternative alt : ing.alternatives) {
            if (alt != null && !alt.requiredComponents().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static InventoryPools buildInventoryPools(
            TurnGameContextCapture ctx,
            boolean carriedVerified,
            InventoryEvidenceSnapshot containerSnapshot) {
        boolean anyUnknown = computeAnyUnknownContainer(ctx, containerSnapshot);
        return new InventoryPools(ctx, carriedVerified, containerSnapshot, anyUnknown);
    }

    private static boolean computeAnyUnknownContainer(
            TurnGameContextCapture ctx, InventoryEvidenceSnapshot containerSnapshot) {
        if (containerSnapshot != null && !containerSnapshot.unknownReasons().isEmpty()) {
            List<String> reasons = containerSnapshot.unknownReasons();
            for (int i = 0; i < reasons.size(); i++) {
                String reason = reasons.get(i);
                if (reason != null && !reason.isBlank() && !"carried_inventory_unknown".equals(reason)) {
                    return true;
                }
            }
        }
        if (containerSnapshot != null) {
            List<ObservedContainerRecord> containers = containerSnapshot.containers();
            for (int i = 0; i < containers.size(); i++) {
                ObservedContainerRecord c = containers.get(i);
                if (c != null && !DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(c)) {
                    EvidenceStatus st = c.status();
                    if (st != EvidenceStatus.VERIFIED_CURRENT && st != EvidenceStatus.HISTORICAL_OBSERVATION) {
                        return true;
                    }
                }
            }
        }
        ObservedContainerRecord liveOpen = ctx.openContainerNow();
        if (liveOpen != null && !DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(liveOpen)) {
            EvidenceStatus st = liveOpen.status();
            if (st != EvidenceStatus.VERIFIED_CURRENT && st != EvidenceStatus.HISTORICAL_OBSERVATION) {
                boolean alreadyIncluded = false;
                if (containerSnapshot != null) {
                    List<ObservedContainerRecord> containers = containerSnapshot.containers();
                    for (int i = 0; i < containers.size(); i++) {
                        ObservedContainerRecord existing = containers.get(i);
                        if (existing != null
                                && !DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(existing)
                                && identitiesOverlap(existing.identity(), liveOpen.identity())) {
                            alreadyIncluded = true;
                            break;
                        }
                    }
                }
                if (!alreadyIncluded) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean identitiesOverlap(ContainerIdentity a, ContainerIdentity b) {
        if (a == null || b == null) {
            return false;
        }
        if (!a.saveId().equals(b.saveId()) || !a.playerUuid().equals(b.playerUuid())) {
            return false;
        }
        if (a.canonicalKey().equals(b.canonicalKey())) {
            return true;
        }
        if (a.occupiesBlock(b.dimension(), b.x(), b.y(), b.z())
                || b.occupiesBlock(a.dimension(), a.x(), a.y(), a.z())) {
            return true;
        }
        if (b.doubleContainer()
                && b.secondaryX() != null
                && b.secondaryY() != null
                && b.secondaryZ() != null
                && a.occupiesBlock(b.secondaryDimension(), b.secondaryX(), b.secondaryY(), b.secondaryZ())) {
            return true;
        }
        return false;
    }

    private static AggregatedItemCount withIncompleteTagReason(AggregatedItemCount count, String reason) {
        if (count == null) {
            return null;
        }
        LinkedHashSet<String> reasons = new LinkedHashSet<>(count.unknownReasons());
        reasons.add(reason);
        return new AggregatedItemCount(
                count.itemId(),
                count.displayName(),
                count.componentSignature(),
                count.componentSensitive(),
                count.verifiedCarriedCount(),
                count.verifiedAccessibleStorageCount(),
                count.historicalObservedStorageCount(),
                true,
                List.copyOf(reasons),
                count.latestObservedAtMs());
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
                        key, null, List.of(), label, true, spec.unsupportedReason(),
                        spec.kind(), spec.ingredientRole(), spec.unit(), spec.perTickUsage());
                b.count = spec.count();
                b.exactAmount = spec.exactAmount();
                grouped.put(key, b);
                continue;
            }
            if (spec.isFluidOrChemical()) {
                String reqKey = (spec.tagId() != null && !spec.tagId().isBlank())
                        ? "#" + spec.tagId()
                        : canonicalIngredientGroupKey(spec);
                String key = spec.kind() + "|" + reqKey + "|" + spec.perTickUsage();
                String prefix = RecipeIngredientSpec.KIND_CHEMICAL.equals(spec.kind()) ? "[化学品] " : "[流体] ";
                String baseLabel = buildIngredientLabel(spec);
                String label = prefix + (spec.tagId() != null && !spec.tagId().isBlank() ? "#" + spec.tagId() : baseLabel);
                GroupedIngredientBuilder b = grouped.computeIfAbsent(key, ignored ->
                        new GroupedIngredientBuilder(
                                reqKey,
                                spec.tagId(),
                                spec.alternatives(),
                                label,
                                false,
                                "",
                                spec.kind(),
                                spec.ingredientRole(),
                                spec.unit(),
                                spec.perTickUsage()));
                b.exactAmount = Math.min(1_000_000_000L, b.exactAmount + spec.exactAmount());
                b.count = (int) Math.min(Integer.MAX_VALUE, b.exactAmount);
                continue;
            }
            String rolePrefix = "role:" + spec.ingredientRole() + "|";
            if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind()) && spec.tagId() != null) {
                String compKey = canonicalAlternativesDeduplicationKey(spec.alternatives());
                String key = rolePrefix + (compKey.isEmpty() ? ("tag:" + spec.tagId()) : ("tag:" + spec.tagId() + "|" + compKey));
                GroupedIngredientBuilder b = grouped.computeIfAbsent(key, ignored ->
                        new GroupedIngredientBuilder(
                                "#" + spec.tagId(),
                                spec.tagId(),
                                spec.alternatives(),
                                "#" + spec.tagId(),
                                false,
                                "",
                                spec.kind(),
                                spec.ingredientRole(),
                                spec.unit(),
                                spec.perTickUsage()));
                if (spec.isToolOrCatalyst()) {
                    b.count = Math.max(b.count, spec.count());
                    b.exactAmount = Math.max(b.exactAmount, spec.exactAmount());
                } else {
                    b.count += spec.count();
                    b.exactAmount += spec.exactAmount();
                }
                continue;
            }
            String dedupKey = rolePrefix + canonicalGroupDeduplicationKey(spec);
            String reqKey = canonicalIngredientGroupKey(spec);
            String label = buildIngredientLabel(spec);
            GroupedIngredientBuilder b = grouped.computeIfAbsent(dedupKey, ignored ->
                    new GroupedIngredientBuilder(
                            reqKey,
                            null,
                            spec.alternatives(),
                            label,
                            false,
                            "",
                            spec.kind(),
                            spec.ingredientRole(),
                            spec.unit(),
                            spec.perTickUsage()));
            if (spec.isToolOrCatalyst()) {
                b.count = Math.max(b.count, spec.count());
                b.exactAmount = Math.max(b.exactAmount, spec.exactAmount());
            } else {
                b.count += spec.count();
                b.exactAmount += spec.exactAmount();
            }
        }

        List<GroupedIngredient> out = new ArrayList<>(grouped.size());
        for (GroupedIngredientBuilder b : grouped.values()) {
            out.add(b.build());
        }
        return out;
    }

    private static String canonicalGroupDeduplicationKey(RecipeIngredientSpec spec) {
        if (spec.alternatives().isEmpty()) {
            return spec.rawSummary().isEmpty() ? "unknown_slot_" + spec.slotIndex() : spec.rawSummary();
        }
        List<String> parts = new ArrayList<>(spec.alternatives().size());
        for (IngredientAlternative alt : spec.alternatives()) {
            if (alt == null) {
                continue;
            }
            String comp = alt.requiredComponents().isEmpty()
                    ? ""
                    : ItemStackData.computeComponentSignature("", 0, 0, List.of(), alt.requiredComponents());
            parts.add(comp.isEmpty() ? alt.itemId() : alt.itemId() + "[" + comp + "]");
        }
        parts.sort(String::compareTo);
        return String.join("|", parts);
    }

    private static String canonicalAlternativesDeduplicationKey(List<IngredientAlternative> alts) {
        if (alts == null || alts.isEmpty()) {
            return "";
        }
        boolean anyComp = false;
        for (IngredientAlternative alt : alts) {
            if (alt != null && !alt.requiredComponents().isEmpty()) {
                anyComp = true;
                break;
            }
        }
        if (!anyComp) {
            return "";
        }
        List<String> parts = new ArrayList<>(alts.size());
        for (IngredientAlternative alt : alts) {
            if (alt != null && !alt.requiredComponents().isEmpty()) {
                String comp = ItemStackData.computeComponentSignature(
                        "", 0, 0, List.of(), alt.requiredComponents());
                parts.add(alt.itemId() + "[" + comp + "]");
            }
        }
        parts.sort(String::compareTo);
        return String.join("|", parts);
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
        this.lastCountItemsCalls++;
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

    private InventoryEvidenceSnapshot safeInspectInventoryForItems(
            SessionContext session,
            TurnGameContextCapture ctx,
            Collection<String> targetIdsOrTags,
            Map<String, Set<String>> tagMembers,
            int maxContainers,
            int maxItems,
            EvidenceAccumulator acc) {
        this.lastInspectInventoryForItemsCalls++;
        InventoryEvidenceSnapshot inv = inventoryPort.inspectInventoryForItems(
                session, ctx, targetIdsOrTags, tagMembers, null, maxContainers, maxItems);
        if (inv != null) {
            acc.unknownReasons.addAll(inv.unknownReasons());
            acc.unsupportedMechanicsNotes.addAll(inv.unsupportedSystems());
        }
        return inv;
    }

    private void attachContainersForTargets(
            SessionContext session,
            TurnGameContextCapture ctx,
            Collection<String> targetIdsOrTags,
            Map<String, Set<String>> tagMembers,
            EvidenceAccumulator acc) {
        if (targetIdsOrTags == null || targetIdsOrTags.isEmpty()) {
            return;
        }
        Set<String> allowedItemIds = expandAllowedItemIds(targetIdsOrTags, tagMembers);
        if (allowedItemIds.isEmpty()) {
            return;
        }
        InventoryEvidenceSnapshot inv = safeInspectInventoryForItems(
                session,
                ctx,
                targetIdsOrTags,
                tagMembers,
                KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS,
                64,
                acc);
        if (inv == null) {
            return;
        }
        for (ObservedContainerRecord container : inv.containers()) {
            if (acc.relevantContainers.size() >= KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS) {
                break;
            }
            if (container == null || DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(container)) {
                continue;
            }
            ObservedContainerRecord projected = projectContainerToAllowedItems(container, allowedItemIds);
            if (projected != null) {
                acc.addContainer(projected);
            }
        }
    }

    private static Set<String> expandAllowedItemIds(
            Collection<String> targetIdsOrTags, Map<String, Set<String>> tagMembers) {
        if (targetIdsOrTags.size() == 1) {
            String only = targetIdsOrTags.iterator().next();
            if (only == null || only.isBlank()) {
                return Set.of();
            }
            String norm = KnowledgeTextNormalizer.normalizeId(only);
            if (norm.startsWith("#")) {
                if (tagMembers == null) {
                    return Set.of();
                }
                Set<String> members = tagMembers.get(ItemIdentity.normalizeTagId(norm));
                return members == null ? Set.of() : members;
            }
            return Set.of(norm);
        }
        Set<String> singleTagReuse = null;
        LinkedHashSet<String> out = null;
        for (String target : targetIdsOrTags) {
            if (target == null || target.isBlank()) {
                continue;
            }
            String norm = KnowledgeTextNormalizer.normalizeId(target);
            if (norm.startsWith("#")) {
                String tagKey = ItemIdentity.normalizeTagId(norm);
                if (tagMembers != null) {
                    Set<String> members = tagMembers.get(tagKey);
                    if (members != null && !members.isEmpty()) {
                        if (out == null && singleTagReuse == null) {
                            singleTagReuse = members;
                        } else {
                            if (out == null) {
                                out = new LinkedHashSet<>(singleTagReuse.size() + members.size() + 8);
                                out.addAll(singleTagReuse);
                                singleTagReuse = null;
                            }
                            out.addAll(members);
                        }
                    }
                }
            } else {
                if (out == null) {
                    if (singleTagReuse != null) {
                        out = new LinkedHashSet<>(singleTagReuse.size() + targetIdsOrTags.size() + 4);
                        out.addAll(singleTagReuse);
                        singleTagReuse = null;
                    } else {
                        out = new LinkedHashSet<>(Math.max(4, targetIdsOrTags.size() * 2));
                    }
                }
                out.add(norm);
            }
        }
        if (singleTagReuse != null) {
            return singleTagReuse;
        }
        return out == null ? Set.of() : out;
    }

    private static ObservedContainerRecord projectContainerToAllowedItems(
            ObservedContainerRecord container, Set<String> allowedItemIds) {
        if (container.status() == EvidenceStatus.UNKNOWN) {
            return container.stacks().isEmpty()
                    ? container
                    : ObservedContainerRecord.unknown(
                            container.identity(),
                            container.observedAtMs(),
                            container.unknownReason(),
                            container.unsupportedReasons());
        }
        List<ItemStackData> stacks = container.stacks();
        int size = stacks.size();
        if (size == 0) {
            return null;
        }
        boolean allMatch = true;
        for (int i = 0; i < size; i++) {
            ItemStackData stack = stacks.get(i);
            if (stack == null || stack.isEmpty() || !allowedItemIds.contains(stack.itemId())) {
                allMatch = false;
                break;
            }
        }
        if (allMatch) {
            return container;
        }
        List<ItemStackData> matchingStacks = null;
        for (int i = 0; i < size; i++) {
            ItemStackData stack = stacks.get(i);
            if (stack != null && !stack.isEmpty() && allowedItemIds.contains(stack.itemId())) {
                if (matchingStacks == null) {
                    matchingStacks = new ArrayList<>(Math.min(size, 16));
                }
                matchingStacks.add(stack);
            }
        }
        if (matchingStacks == null || matchingStacks.isEmpty()) {
            return null;
        }
        return new ObservedContainerRecord(
                container.identity(),
                container.status(),
                container.observedAtMs(),
                List.copyOf(matchingStacks),
                container.unsupportedReasons(),
                container.unknownReason());
    }

    private void attachContainersHoldingShortfallMaterials(
            SessionContext session,
            TurnGameContextCapture ctx,
            ShortfallMissingTargets missingTargets,
            EvidenceAccumulator acc) {
        boolean fromMissingTargetsDirectly = missingTargets != null && !missingTargets.targets().isEmpty();
        Collection<String> neededTargets;
        Map<String, Set<String>> neededTagMembers;
        if (fromMissingTargetsDirectly) {
            neededTargets = missingTargets.targets();
            neededTagMembers = missingTargets.tagMembers();
        } else {
            LinkedHashSet<String> fallbackTargets = new LinkedHashSet<>();
            Map<String, Set<String>> fallbackTagMembers = new LinkedHashMap<>();
            for (MaterialShortfallEntry entry : acc.shortfalls) {
                if (entry.missingFromCarried() == null || entry.missingFromCarried() > 0) {
                    String req = entry.requiredItemOrTag();
                    if (req.startsWith("#")) {
                        String normTag = ItemIdentity.normalizeTagId(req);
                        ModpackKnowledgePort.TagMembershipResolution res =
                                knowledgePort.resolveCompleteTagMembership(normTag);
                        if (res.resolved() && !res.memberItemIds().isEmpty()) {
                            fallbackTargets.add("#" + normTag);
                            fallbackTagMembers.put(normTag, res.memberItemIds());
                        }
                    } else if (req.contains(":")) {
                        for (String part : req.split("\\|")) {
                            String item = part.trim().split(" ")[0];
                            if (!item.isEmpty()) {
                                fallbackTargets.add(item);
                            }
                        }
                    }
                }
            }
            neededTargets = fallbackTargets;
            neededTagMembers = fallbackTagMembers;
        }
        if (neededTargets.isEmpty()) {
            return;
        }
        // Reuse the shortfall snapshot already fetched for queryTargets (missingTargets is a subset of queryTargets)
        // to avoid issuing a redundant 2nd inspectInventoryForItems call per crafting/shortfall request.
        if (fromMissingTargetsDirectly && missingTargets.prefetchedSnapshot() != null) {
            Set<String> allowedItemIds = expandAllowedItemIds(neededTargets, neededTagMembers);
            if (allowedItemIds.isEmpty()) {
                return;
            }
            int remainingSlots = KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS - acc.relevantContainers.size();
            if (remainingSlots <= 0) {
                return;
            }
            InventoryEvidenceSnapshot prefetched = missingTargets.prefetchedSnapshot();
            List<ObservedContainerRecord> prefetchedContainers = prefetched.containers();
            Map<String, ObservedContainerRecord> matched = new LinkedHashMap<>(remainingSlots * 2);
            for (int i = 0; i < prefetchedContainers.size() && matched.size() < remainingSlots; i++) {
                ObservedContainerRecord container = prefetchedContainers.get(i);
                if (container == null || DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(container)) {
                    continue;
                }
                ObservedContainerRecord projected = projectContainerToAllowedItems(container, allowedItemIds);
                if (projected != null) {
                    String key = projected.identity().canonicalKey();
                    if (!acc.relevantContainers.containsKey(key)) {
                        matched.putIfAbsent(key, projected);
                    }
                }
            }
            boolean prefetchedComplete = prefetchedContainers.size() < missingTargets.prefetchedContainerLimit()
                    || matched.size() >= remainingSlots;
            if (prefetchedComplete) {
                for (ObservedContainerRecord projected : matched.values()) {
                    acc.addContainer(projected);
                }
                return;
            }
        }
        attachContainersForTargets(session, ctx, neededTargets, neededTagMembers, acc);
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

    private boolean absorbRecipeByIdRebuildIfPending(
            TurnGameContextCapture ctx, long publishedBeforeLookup, EvidenceAccumulator acc) {
        long reqGen = knowledgePort.requestedGeneration();
        long pubGen = Math.min(publishedBeforeLookup, knowledgePort.publishedGeneration());
        if (reqGen > pubGen) {
            absorbFreshnessAndCompleteness(
                    DataFreshness.incomplete(
                            ctx.capturedAtMs(),
                            "local_modpack_index",
                            "index_rebuilding_pending_gen_" + reqGen),
                    null,
                    acc);
            return true;
        }
        return false;
    }

    private void markRecipeByIdFreshness(
            TurnGameContextCapture ctx, long publishedBeforeLookup, EvidenceAccumulator acc) {
        if (!absorbRecipeByIdRebuildIfPending(ctx, publishedBeforeLookup, acc)) {
            acc.markVerified(ctx.capturedAtMs(), "local_modpack_index");
        }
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

    private record ShortfallMissingTargets(
            Set<String> targets,
            Map<String, Set<String>> tagMembers,
            InventoryEvidenceSnapshot prefetchedSnapshot,
            int prefetchedContainerLimit) {}

    private record ResolvableGroup(
            int originalIndex,
            GroupedIngredient ing,
            Set<String> domainItemIds,
            boolean hasRequiredComponents,
            boolean tagIncomplete,
            String tagIncompleteReason) {}

    private static final class InventoryPools {
        private final TurnGameContextCapture ctx;
        final boolean carriedVerified;
        private final InventoryEvidenceSnapshot containerSnapshot;
        final boolean anyUnknownContainer;

        private boolean stacksInitialized;
        private List<ItemStackData> carriedStacks = List.of();
        private boolean anyVerifiedContainer;
        private List<ItemStackData> verifiedAccessibleStacks = List.of();
        private boolean anyHistoricalContainer;
        private List<ItemStackData> historicalStacks = List.of();

        InventoryPools(
                TurnGameContextCapture ctx,
                boolean carriedVerified,
                InventoryEvidenceSnapshot containerSnapshot,
                boolean anyUnknownContainer) {
            this.ctx = ctx;
            this.carriedVerified = carriedVerified;
            this.containerSnapshot = containerSnapshot;
            this.anyUnknownContainer = anyUnknownContainer;
        }

        List<ItemStackData> carriedStacks() {
            ensureStacksInitialized();
            return carriedStacks;
        }

        boolean anyVerifiedContainer() {
            ensureStacksInitialized();
            return anyVerifiedContainer;
        }

        List<ItemStackData> verifiedAccessibleStacks() {
            ensureStacksInitialized();
            return verifiedAccessibleStacks;
        }

        boolean anyHistoricalContainer() {
            ensureStacksInitialized();
            return anyHistoricalContainer;
        }

        List<ItemStackData> historicalStacks() {
            ensureStacksInitialized();
            return historicalStacks;
        }

        private void ensureStacksInitialized() {
            if (stacksInitialized) {
                return;
            }
            stacksInitialized = true;
            if (carriedVerified) {
                List<ItemStackData> tmpCarried = new ArrayList<>();
                for (ItemStackData stack : ctx.carriedInventory()) {
                    if (stack != null && !stack.isEmpty()) {
                        tmpCarried.add(stack);
                    }
                }
                if (ctx.offHandItem() != null && !ctx.offHandItem().isEmpty()) {
                    tmpCarried.add(ctx.offHandItem());
                }
                for (ItemStackData eq : ctx.equipmentAndAccessories()) {
                    if (eq != null && !eq.isEmpty()) {
                        tmpCarried.add(eq);
                    }
                }
                this.carriedStacks = List.copyOf(tmpCarried);
            }

            List<ObservedContainerRecord> containers = new ArrayList<>();
            if (containerSnapshot != null) {
                for (ObservedContainerRecord c : containerSnapshot.containers()) {
                    if (c != null && !DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(c)) {
                        containers.add(c);
                    }
                }
            }
            ObservedContainerRecord liveOpen = ctx.openContainerNow();
            if (liveOpen != null && !DefaultInformationVisibilityPolicy.isRestrictedOrHiddenContainer(liveOpen)) {
                boolean alreadyIncluded = false;
                for (ObservedContainerRecord existing : containers) {
                    if (identitiesOverlap(existing.identity(), liveOpen.identity())) {
                        alreadyIncluded = true;
                        break;
                    }
                }
                if (!alreadyIncluded) {
                    containers.add(liveOpen);
                }
            }

            boolean anyVerified = false;
            boolean anyHistorical = false;
            List<ItemStackData> accessible = new ArrayList<>();
            List<ItemStackData> historical = new ArrayList<>();

            for (ObservedContainerRecord container : containers) {
                if (container.status() == EvidenceStatus.VERIFIED_CURRENT) {
                    anyVerified = true;
                    for (ItemStackData stack : container.stacks()) {
                        if (stack != null && !stack.isEmpty()) {
                            accessible.add(stack);
                        }
                    }
                } else if (container.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                    anyHistorical = true;
                    for (ItemStackData stack : container.stacks()) {
                        if (stack != null && !stack.isEmpty()) {
                            historical.add(stack);
                        }
                    }
                } else if (container.status() == EvidenceStatus.INCOMPLETE) {
                    anyHistorical = true;
                    for (ItemStackData stack : container.stacks()) {
                        if (stack != null && !stack.isEmpty()) {
                            historical.add(stack);
                        }
                    }
                }
            }

            this.anyVerifiedContainer = anyVerified;
            this.verifiedAccessibleStacks = List.copyOf(accessible);
            this.anyHistoricalContainer = anyHistorical;
            this.historicalStacks = List.copyOf(historical);
        }
    }

    private record StackVariantKey(
            String itemId,
            String componentSignature,
            List<String> enchantments,
            Map<String, Object> components) {}

    private static final class DinicMaxFlow {
        private final int n;
        private final int[] head;
        private final int[] tail;
        private final int[] level;
        private final int[] iter;
        private int[] to;
        private int[] cap;
        private int[] next;
        private int edgeCount = 0;

        DinicMaxFlow(int n, int initialEdgeCapacity) {
            this.n = n;
            this.head = new int[n];
            this.tail = new int[n];
            Arrays.fill(this.head, -1);
            Arrays.fill(this.tail, -1);
            this.level = new int[n];
            this.iter = new int[n];
            int capEdges = Math.max(16, initialEdgeCapacity * 2);
            this.to = new int[capEdges];
            this.cap = new int[capEdges];
            this.next = new int[capEdges];
        }

        int addEdge(int u, int v, int capacity) {
            ensureCapacity(edgeCount + 2);
            int forwardIdx = edgeCount;
            addHalfEdge(u, v, Math.max(0, capacity));
            addHalfEdge(v, u, 0);
            return forwardIdx;
        }

        int edgeCapacity(int edgeIdx) {
            return cap[edgeIdx];
        }

        private void addHalfEdge(int u, int v, int capacity) {
            int idx = edgeCount++;
            to[idx] = v;
            cap[idx] = capacity;
            next[idx] = -1;
            if (head[u] == -1) {
                head[u] = idx;
            } else {
                next[tail[u]] = idx;
            }
            tail[u] = idx;
        }

        private void ensureCapacity(int needed) {
            if (needed <= to.length) {
                return;
            }
            int newCap = Math.max(needed, to.length * 2);
            to = Arrays.copyOf(to, newCap);
            cap = Arrays.copyOf(cap, newCap);
            next = Arrays.copyOf(next, newCap);
        }

        int maxFlow(int source, int sink) {
            int total = 0;
            int[] queue = new int[n];
            while (bfs(source, sink, queue)) {
                System.arraycopy(head, 0, iter, 0, n);
                int pushed;
                while ((pushed = dfs(source, sink, Integer.MAX_VALUE)) > 0) {
                    total += pushed;
                }
            }
            return total;
        }

        private boolean bfs(int source, int sink, int[] queue) {
            Arrays.fill(level, -1);
            level[source] = 0;
            int qh = 0;
            int qt = 0;
            queue[qt++] = source;
            while (qh < qt) {
                int u = queue[qh++];
                for (int e = head[u]; e != -1; e = next[e]) {
                    int v = to[e];
                    if (cap[e] > 0 && level[v] < 0) {
                        level[v] = level[u] + 1;
                        queue[qt++] = v;
                    }
                }
            }
            return level[sink] >= 0;
        }

        private int dfs(int u, int sink, int pushed) {
            if (pushed == 0 || u == sink) {
                return pushed;
            }
            for (; iter[u] != -1; iter[u] = next[iter[u]]) {
                int e = iter[u];
                int v = to[e];
                if (cap[e] > 0 && level[v] == level[u] + 1) {
                    int tr = dfs(v, sink, Math.min(pushed, cap[e]));
                    if (tr > 0) {
                        cap[e] -= tr;
                        cap[e ^ 1] += tr;
                        return tr;
                    }
                }
            }
            return 0;
        }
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
            String unsupportedReason,
            String kind,
            String ingredientRole,
            long exactAmount,
            String unit,
            boolean perTickUsage) {

        boolean isFluidOrChemical() {
            return RecipeIngredientSpec.KIND_FLUID.equals(kind)
                    || RecipeIngredientSpec.KIND_CHEMICAL.equals(kind);
        }

        boolean isToolOrCatalyst() {
            return !customOrUnsupported
                    && !isFluidOrChemical()
                    && (RecipeIngredientSpec.ROLE_TOOL.equals(ingredientRole)
                            || RecipeIngredientSpec.ROLE_CATALYST.equals(ingredientRole));
        }
    }

    private static final class GroupedIngredientBuilder {
        final String requiredKey;
        final String tagId;
        final List<IngredientAlternative> alternatives;
        final String label;
        final boolean customOrUnsupported;
        final String unsupportedReason;
        final String kind;
        final String ingredientRole;
        final String unit;
        final boolean perTickUsage;
        int count = 0;
        long exactAmount = 0L;

        GroupedIngredientBuilder(
                String requiredKey,
                String tagId,
                List<IngredientAlternative> alternatives,
                String label,
                boolean customOrUnsupported,
                String unsupportedReason,
                String kind,
                String ingredientRole,
                String unit,
                boolean perTickUsage) {
            this.requiredKey = requiredKey;
            this.tagId = tagId;
            this.alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
            this.label = label;
            this.customOrUnsupported = customOrUnsupported;
            this.unsupportedReason = unsupportedReason;
            this.kind = kind == null ? RecipeIngredientSpec.KIND_ITEM : kind;
            this.ingredientRole = ingredientRole == null ? RecipeIngredientSpec.ROLE_CONSUMABLE : ingredientRole;
            this.unit = unit == null ? RecipeIngredientSpec.UNIT_ITEM : unit;
            this.perTickUsage = perTickUsage;
        }

        GroupedIngredient build() {
            return new GroupedIngredient(
                    requiredKey,
                    tagId,
                    alternatives,
                    label,
                    Math.max(1, count),
                    customOrUnsupported,
                    unsupportedReason,
                    kind,
                    ingredientRole,
                    Math.max(1L, exactAmount),
                    unit,
                    perTickUsage);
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
        final Map<String, PerceivedObjectSnapshot> perceivedObjects = new LinkedHashMap<>();
        final Map<String, ExternalKnowledgeLookupDescriptor> externalLookupDescriptors = new LinkedHashMap<>();
        final Map<String, ExplorationObservation> explorationObservations = new LinkedHashMap<>();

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

        void addPerceivedObject(PerceivedObjectSnapshot obj) {
            if (obj != null
                    && obj.isValidTarget()
                    && perceivedObjects.size() < KnowledgeEvidenceBundle.MAX_PERCEIVED_OBJECTS) {
                perceivedObjects.putIfAbsent(obj.objectKind().name() + "|" + obj.registryId(), obj);
            }
        }

        void addExternalLookup(ExternalKnowledgeLookupDescriptor descriptor) {
            if (descriptor != null
                    && !descriptor.registryId().isEmpty()
                    && externalLookupDescriptors.size() < KnowledgeEvidenceBundle.MAX_EXTERNAL_LOOKUPS) {
                externalLookupDescriptors.putIfAbsent(
                        descriptor.objectType() + "|" + descriptor.registryId(), descriptor);
            }
        }

        void addExplorationObservation(ExplorationObservation observation) {
            if (observation != null
                    && observation.isPublic()
                    && !observation.registryId().isEmpty()
                    && explorationObservations.size() < KnowledgeEvidenceBundle.MAX_EXPLORATION_OBSERVATIONS) {
                String dedupKey = observation.kind().name()
                        + "|"
                        + observation.dimension()
                        + "|"
                        + observation.registryId();
                explorationObservations.putIfAbsent(dedupKey, observation);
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
                    && usages.isEmpty() && perceivedObjects.isEmpty()
                    && allItemCountsNullOrEmpty(itemCounts.values())) {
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
                    matchedItems.size()
                            + recipes.size()
                            + usages.size()
                            + itemCounts.size()
                            + relevantContainers.size()
                            + perceivedObjects.size()
                            + externalLookupDescriptors.size()
                            + explorationObservations.size());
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
                    List.copyOf(contextNotices),
                    List.copyOf(perceivedObjects.values()),
                    List.copyOf(externalLookupDescriptors.values()),
                    List.copyOf(explorationObservations.values()));
        }

        private static boolean allItemCountsNullOrEmpty(Collection<AggregatedItemCount> counts) {
            if (counts == null || counts.isEmpty()) {
                return true;
            }
            for (AggregatedItemCount count : counts) {
                if (count != null
                        && (count.verifiedCarriedCount() != null
                                || count.verifiedAccessibleStorageCount() != null
                                || count.historicalObservedStorageCount() != null)) {
                    return false;
                }
            }
            return true;
        }
    }
}
