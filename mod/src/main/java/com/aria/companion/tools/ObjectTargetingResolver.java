package com.aria.companion.tools;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java EN + ZH object-perception intent classifier and targeting disambiguator.
 *
 * <p>Explicitly separates {@link TargetingScope#HAND_ONLY}, {@link TargetingScope#SIGHT_ONLY}, and
 * {@link TargetingScope#AMBIGUOUS_DEICTIC} so that sight-only questions never fall back to held
 * items or inventory, ambiguous deictic questions surface both candidates when both hand and
 * crosshair targets exist, and empty targets never fabricate objects.
 */
public final class ObjectTargetingResolver {

    public enum TargetingScope {
        HAND_ONLY,
        SIGHT_ONLY,
        AMBIGUOUS_DEICTIC,
        EXPLICIT_SUBJECT,
        NONE
    }

    public enum TargetingIntent {
        IDENTIFY_OBJECT,
        MOD_OWNERSHIP,
        OBJECT_USES,
        ENTITY_BEHAVIOR,
        MACHINE_PROCESSING,
        NON_TARGETING
    }

    public enum ResolutionStatus {
        RESOLVED_HAND_ITEM,
        RESOLVED_SIGHT_TARGET,
        RESOLVED_EXPLICIT_SUBJECT,
        AMBIGUOUS_HAND_AND_SIGHT,
        TARGET_KIND_MISMATCH,
        EMPTY_HAND,
        NO_SIGHT_TARGET,
        NO_HAND_OR_SIGHT_TARGET,
        UNAVAILABLE,
        NOT_APPLICABLE
    }

    public record TargetingAnalysis(
            TargetingIntent intent,
            TargetingScope scope,
            PerceivedObjectKind expectedKind,
            String explicitSubjectQuery,
            boolean asksModOwnership,
            boolean asksUsesOrCapability,
            boolean asksBehaviorOrAggression,
            String compatibleQueryKind) {

        public TargetingAnalysis {
            intent = intent == null ? TargetingIntent.NON_TARGETING : intent;
            scope = scope == null ? TargetingScope.NONE : scope;
            expectedKind = expectedKind == null ? PerceivedObjectKind.UNKNOWN : expectedKind;
            explicitSubjectQuery = explicitSubjectQuery == null ? "" : explicitSubjectQuery.trim();
            compatibleQueryKind = (compatibleQueryKind == null || compatibleQueryKind.isBlank())
                    ? QuestionAnalysis.QueryKind.GENERAL_MODPACK.name()
                    : compatibleQueryKind.trim();
        }

        public boolean isObjectOrOwnershipQuestion() {
            return intent != TargetingIntent.NON_TARGETING;
        }
    }

    public record TargetingResolution(
            TargetingAnalysis analysis,
            ResolutionStatus status,
            boolean ambiguous,
            PerceivedObjectSnapshot primaryTarget,
            List<PerceivedObjectSnapshot> candidates,
            String clarificationPrompt,
            List<String> unknownReasons) {

        public TargetingResolution {
            analysis = analysis == null
                    ? new TargetingAnalysis(
                            TargetingIntent.NON_TARGETING,
                            TargetingScope.NONE,
                            PerceivedObjectKind.UNKNOWN,
                            "",
                            false,
                            false,
                            false,
                            QuestionAnalysis.QueryKind.GENERAL_MODPACK.name())
                    : analysis;
            status = status == null ? ResolutionStatus.NOT_APPLICABLE : status;
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
            clarificationPrompt = clarificationPrompt == null ? "" : clarificationPrompt.trim();
            unknownReasons = unknownReasons == null ? List.of() : List.copyOf(unknownReasons);
        }

        public boolean hasResolvedTarget() {
            return primaryTarget != null && primaryTarget.isValidTarget();
        }
    }

    private static final Pattern EXPLICIT_RESOURCE_PATTERN =
            Pattern.compile("(#[a-z0-9_.-]+:[a-z0-9_.-/]+|[a-z0-9_.-]+:[a-z0-9_.-/]+)");

    private static final Pattern ZH_NAMED_OBJECT = Pattern.compile(
            "这个([\\p{IsHan}a-z0-9_]{2,32}?)(?:怎么用|如何使用|有什么用|是什么|是啥)[啊呀呢吗?？!！。]*");

    private static final Pattern EN_ENTITY_BEHAVIOR_PATTERN = Pattern.compile(
            "(?i)\\b(?:is|are|will|does|do|can)\\s+(?:this|that|these|those|it|the)\\s+"
                    + "(?:(?:creature|mob|entity|monster|animal|beast|critter|npc|boss)\\s+)?"
                    + "(?:currently\\s+|actively\\s+|really\\s+)?"
                    + "(?:hostile|aggressive|attacking|attack|friendly|passive|tame|tamed|angry)\\b");

    private static final Pattern ZH_ENTITY_BEHAVIOR_PATTERN = Pattern.compile(
            "(?:(?:这只|那只|这个|那个|它)\\s*(?:生物|怪物|动物|实体|怪)?|(?:生物|怪物|动物|实体))"
                    + "(?:现在|当前|目前)?(?:有没有|是否|有|是|会|在|被)?"
                    + "(?:敌意|敌对|主动攻击|攻击|发怒|生气|驯服)");

    private static final Pattern EN_OWNERSHIP_STRIP_PATTERN = Pattern.compile(
            "(?i)\\b(which|what|from|does|do|did|is|are|this|that|the|a|an|mod|modpack|pack|"
                    + "come|comes|came|belong|belongs|to|add|adds|added|by|in|my|called|named|tell|me|please)\\b");

    private static final Pattern ZH_OWNERSHIP_STRIP_PATTERN = Pattern.compile(
            "(请问|告诉我|这个|那个|这|那|是|属于|出自|来自|哪个|什么|模组|mod|的|叫|名字|吗|呢|？|\\?)");

    private static final Pattern EN_HELD_WORD_PATTERN = Pattern.compile("\\bheld\\b");
    private static final Pattern EN_DEICTIC_THIS_PATTERN = Pattern.compile(
            "\\bthis\\b(?!\\s+(?:modpacks?|mod\\s+packs?|pack|world|dimension)\\b)");
    private static final Pattern EN_DEICTIC_IT_PATTERN = Pattern.compile("\\bit\\b");
    private static final Pattern EN_MOD_OWNERSHIP_PATTERN = Pattern.compile(
            "\\b(?:from\\s+)?(?:which|what)\\s+mod\\b(?!\\s+packs?\\b)|\\bfrom\\s+a\\s+mod\\b");
    private static final Pattern ZH_MOD_OWNERSHIP_PATTERN = Pattern.compile(
            "哪个(?:模组|mod)(?!包)|(?<!有)(?<!装了)(?<!加了)(?<!包含)(?<!玩)什么(?:模组|mod)(?!包)");

    private static final Set<String> OWNERSHIP_STOPWORDS = Set.of(
            "this", "that", "it", "item", "block", "creature", "mob", "entity", "mod",
            "thing", "object", "hand", "holding", "looking", "front", "me",
            "这个", "那个", "这", "那", "东西", "物品", "方块", "生物", "怪物", "动物", "实体", "模组");

    private ObjectTargetingResolver() {}

    public static boolean isExcludedId(String id) {
        return "minecraft:player".equalsIgnoreCase(id) || "aria:companion".equalsIgnoreCase(id)
                || "aria:aria_companion".equalsIgnoreCase(id);
    }

    public static TargetingAnalysis analyze(String playerMessage) {
        return analyze(playerMessage, null);
    }

    public static TargetingAnalysis analyze(String playerMessage, ModpackKnowledgePort knowledgePort) {
        String clean = KnowledgeTextNormalizer.sanitizeSingleLine(playerMessage, 400);
        String lower = clean.toLowerCase(Locale.ROOT);
        QuestionAnalysis base = QuestionAnalyzer.analyze(clean, knowledgePort);

        boolean asksModOwnership = hasModOwnershipCue(lower);
        boolean asksBehavior = hasEntityBehaviorCue(lower);
        boolean asksUses = base.asksUsesToo() || hasUsesCue(lower);

        boolean hasHandAnchor = hasHandAnchor(lower);
        boolean hasExplicitSightAnchor = hasExplicitSightAnchor(lower);
        boolean hasDistalThat = hasDistalThatCue(lower);
        boolean locationQuestion = !hasHandAnchor && QuestionAnalyzer.isLocationPlaceQuestion(lower);
        boolean modpackOverview = !hasHandAnchor && !hasExplicitSightAnchor
                && QuestionAnalyzer.isModpackOverviewQuestion(lower);
        boolean hasAnyDeictic = base.deicticReference()
                || hasHandAnchor
                || hasExplicitSightAnchor
                || hasDistalThat
                || EN_DEICTIC_THIS_PATTERN.matcher(lower).find()
                || (!modpackOverview && !locationQuestion && EN_DEICTIC_IT_PATTERN.matcher(lower).find())
                || (!modpackOverview && containsAny(lower, "这个", "这东西", "这是", "这件", "这把", "这套", "这只", "这台", "它"));

        PerceivedObjectKind expectedKind = detectExpectedKind(lower, hasHandAnchor, hasExplicitSightAnchor);
        boolean asksIdentify = (!locationQuestion || expectedKind != PerceivedObjectKind.UNKNOWN)
                && hasIdentifyCue(clean, lower, hasAnyDeictic, hasNearbyLocationCue(lower), expectedKind, knowledgePort);

        if ((locationQuestion || (modpackOverview && !asksUses && !isReservedNonTargetingKind(base.kind())))
                && !asksModOwnership && !asksBehavior && expectedKind == PerceivedObjectKind.UNKNOWN) {
            return new TargetingAnalysis(
                    TargetingIntent.NON_TARGETING,
                    TargetingScope.NONE,
                    PerceivedObjectKind.UNKNOWN,
                    "",
                    false,
                    false,
                    false,
                    QuestionAnalysis.QueryKind.GENERAL_MODPACK.name());
        }

        // Preserve existing non-deictic/non-object intents cleanly so crafting, shortfall, heating,
        // probability, chest contents, item count, and recipe diagnosis never regress.
        if (isReservedNonTargetingKind(base.kind()) && !asksModOwnership && !asksBehavior) {
            return new TargetingAnalysis(
                    TargetingIntent.NON_TARGETING,
                    TargetingScope.NONE,
                    expectedKind,
                    base.explicitSubjectQuery(),
                    false,
                    false,
                    false,
                    base.kind().name());
        }

        if (base.kind() == QuestionAnalysis.QueryKind.MACHINE_PROCESSING && !asksModOwnership && !asksBehavior) {
            String explicitMachine = hasAnyDeictic ? "" : base.explicitSubjectQuery();
            TargetingScope machineScope = !explicitMachine.isEmpty()
                    ? TargetingScope.EXPLICIT_SUBJECT
                    : TargetingScope.SIGHT_ONLY;
            return new TargetingAnalysis(
                    TargetingIntent.MACHINE_PROCESSING,
                    machineScope,
                    PerceivedObjectKind.BLOCK,
                    explicitMachine,
                    false,
                    true,
                    false,
                    QuestionAnalysis.QueryKind.MACHINE_PROCESSING.name());
        }

        TargetingIntent intent = classifyIntent(
                asksModOwnership, asksBehavior, asksUses, asksIdentify, base.kind());
        if (intent == TargetingIntent.NON_TARGETING) {
            return new TargetingAnalysis(
                    TargetingIntent.NON_TARGETING,
                    TargetingScope.NONE,
                    expectedKind,
                    base.explicitSubjectQuery(),
                    false,
                    asksUses,
                    false,
                    base.kind().name());
        }

        String explicitSubject = extractExplicitTargetSubject(clean, lower, hasAnyDeictic, base, knowledgePort);
        if (explicitSubject.isEmpty() && expectedKind == PerceivedObjectKind.UNKNOWN && !hasExplicitSightAnchor) {
            // A demonstrative before a named topic is not an instruction to inspect the hand.
            Matcher named = ZH_NAMED_OBJECT.matcher(lower);
            if (named.matches() && !named.group(1).matches("东西|玩意儿?|物件|工具|道具|具体|到底|应该|究竟")) {
                explicitSubject = named.group(1);
            }
        }
        TargetingScope scope = determineScope(
                explicitSubject, hasHandAnchor, hasExplicitSightAnchor, hasDistalThat, hasAnyDeictic, expectedKind);

        String compatibleKind = deriveCompatibleQueryKind(intent, scope, asksUses, base.kind());

        return new TargetingAnalysis(
                intent,
                scope,
                expectedKind,
                explicitSubject,
                asksModOwnership,
                asksUses,
                asksBehavior,
                compatibleKind);
    }

    public static TargetingResolution resolve(String playerMessage, TurnGameContextCapture gameContext) {
        return resolve(playerMessage, gameContext, null);
    }

    public static TargetingResolution resolve(
            String playerMessage,
            TurnGameContextCapture gameContext,
            ModpackKnowledgePort knowledgePort) {
        TargetingAnalysis analysis = analyze(playerMessage, knowledgePort);
        boolean nearbyEntityCue = isNearbyEntityTargetingCue(playerMessage, analysis);
        if (gameContext == null) {
            return resolveInternal(analysis, nearbyEntityCue, null, true, null, false);
        }

        MainHandCaptureResult mainHand = gameContext.mainHand();
        boolean mainHandUnknown = mainHand == null || mainHand.isUnknown();
        PerceivedObjectSnapshot held = gameContext.heldItemPerception();
        if (held == null && mainHand != null && mainHand.isPresent() && !mainHand.mainHandItem().empty()) {
            held = synthesizeHeldSnapshot(mainHand.mainHandItem(), knowledgePort);
        }

        PerceivedObjectSnapshot sight = gameContext.targetedObjectPerception();
        if (sight == null) {
            sight = synthesizeSightSnapshot(gameContext, knowledgePort);
        }
        boolean sightChunkUnloaded = gameContext.unknownFields().contains("chunk_unloaded")
                || (sight != null && sight.unknownFields().contains("chunk_unloaded"));

        return resolveInternal(analysis, nearbyEntityCue, held, mainHandUnknown, sight, sightChunkUnloaded);
    }

    public static TargetingResolution resolve(
            String playerMessage,
            PerceivedObjectSnapshot heldItemOrNull,
            PerceivedObjectSnapshot targetedObjectOrNull) {
        boolean sightUnloaded = targetedObjectOrNull != null
                && !targetedObjectOrNull.isValidTarget()
                && targetedObjectOrNull.unknownFields().contains("chunk_unloaded");
        boolean handUnknown = heldItemOrNull != null
                && !heldItemOrNull.isValidTarget()
                && heldItemOrNull.unknownFields().contains("main_hand_unknown");
        return resolve(playerMessage, heldItemOrNull, handUnknown, targetedObjectOrNull, sightUnloaded);
    }

    public static TargetingResolution resolve(
            String playerMessage,
            PerceivedObjectSnapshot heldItemOrNull,
            boolean mainHandUnknown,
            PerceivedObjectSnapshot targetedObjectOrNull,
            boolean sightChunkUnloaded) {
        TargetingAnalysis analysis = analyze(playerMessage, null);
        boolean nearbyEntityCue = isNearbyEntityTargetingCue(playerMessage, analysis);
        return resolveInternal(
                analysis, nearbyEntityCue, heldItemOrNull, mainHandUnknown, targetedObjectOrNull, sightChunkUnloaded);
    }

    private static TargetingResolution resolveInternal(
            TargetingAnalysis analysis,
            boolean nearbyEntityCue,
            PerceivedObjectSnapshot heldItemOrNull,
            boolean mainHandUnknown,
            PerceivedObjectSnapshot targetedObjectOrNull,
            boolean sightChunkUnloaded) {
        if (analysis.scope() == TargetingScope.NONE || analysis.intent() == TargetingIntent.NON_TARGETING) {
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.NOT_APPLICABLE,
                    false,
                    null,
                    List.of(),
                    "",
                    List.of());
        }

        if (analysis.scope() == TargetingScope.EXPLICIT_SUBJECT) {
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.RESOLVED_EXPLICIT_SUBJECT,
                    false,
                    null,
                    List.of(),
                    "",
                    List.of());
        }

        boolean heldValid = heldItemOrNull != null && heldItemOrNull.isValidTarget();
        boolean sightValid = targetedObjectOrNull != null && targetedObjectOrNull.isValidTarget()
                && !isExcludedId(targetedObjectOrNull.registryId());

        return switch (analysis.scope()) {
            case HAND_ONLY -> resolveHandOnly(analysis, heldItemOrNull, heldValid, mainHandUnknown);
            case SIGHT_ONLY -> resolveSightOnly(
                    analysis, nearbyEntityCue, targetedObjectOrNull, sightValid, sightChunkUnloaded);
            case AMBIGUOUS_DEICTIC -> resolveAmbiguousDeictic(
                    analysis, heldItemOrNull, heldValid, mainHandUnknown,
                    targetedObjectOrNull, sightValid, sightChunkUnloaded);
            case EXPLICIT_SUBJECT, NONE -> new TargetingResolution(
                    analysis, ResolutionStatus.NOT_APPLICABLE, false, null, List.of(), "", List.of());
        };
    }

    private static TargetingResolution resolveHandOnly(
            TargetingAnalysis analysis,
            PerceivedObjectSnapshot held,
            boolean heldValid,
            boolean mainHandUnknown) {
        if (mainHandUnknown) {
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.UNAVAILABLE,
                    false,
                    null,
                    List.of(),
                    "主手物品信息当前不可用（main_hand_unknown），无法确认手里拿着什么。",
                    List.of("main_hand_unknown"));
        }
        if (heldValid) {
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.RESOLVED_HAND_ITEM,
                    false,
                    held,
                    List.of(held),
                    "",
                    held.unknownFields());
        }
        return new TargetingResolution(
                analysis,
                ResolutionStatus.EMPTY_HAND,
                false,
                null,
                List.of(),
                "当前主手为空手（未持有任何物品）。",
                List.of("empty_hand"));
    }

    private static TargetingResolution resolveSightOnly(
            TargetingAnalysis analysis,
            boolean nearbyEntityCue,
            PerceivedObjectSnapshot sight,
            boolean sightValid,
            boolean sightChunkUnloaded) {
        if (sightValid) {
            PerceivedObjectKind expected = analysis.expectedKind();
            if (expected == PerceivedObjectKind.ENTITY && sight.objectKind() != PerceivedObjectKind.ENTITY) {
                String prompt = nearbyEntityCue
                        ? "当前视线对准的是方块「" + labelFor(sight) + "」，并不是生物；请结合 nearby_entities_in_view 中的附近可见生物回答。"
                        : "当前视线对准的是方块「" + labelFor(sight) + "」，并不是生物或实体。";
                return new TargetingResolution(
                        analysis,
                        ResolutionStatus.TARGET_KIND_MISMATCH,
                        false,
                        null,
                        List.of(sight),
                        prompt,
                        List.of("crosshair_target_is_not_entity"));
            }
            if (expected == PerceivedObjectKind.BLOCK && sight.objectKind() != PerceivedObjectKind.BLOCK) {
                return new TargetingResolution(
                        analysis,
                        ResolutionStatus.TARGET_KIND_MISMATCH,
                        false,
                        null,
                        List.of(sight),
                        "当前视线对准的是「" + labelFor(sight) + "」，并不是方块。",
                        List.of("crosshair_target_is_not_block"));
            }
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.RESOLVED_SIGHT_TARGET,
                    false,
                    sight,
                    List.of(sight),
                    "",
                    sight.unknownFields());
        }
        if (sightChunkUnloaded) {
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.UNAVAILABLE,
                    false,
                    null,
                    List.of(),
                    "当前视线方向命中了未加载区块，无法识别该位置的目标。",
                    List.of("chunk_unloaded"));
        }
        String noTargetPrompt = nearbyEntityCue
                ? "未锁定单个目标；请结合 nearby_entities_in_view 中的附近可见生物回答，若无法区分或不在视野内再自然询问或请对方走近。"
                : "当前视线未对准任何方块或生物（视线为空）。";
        return new TargetingResolution(
                analysis,
                ResolutionStatus.NO_SIGHT_TARGET,
                false,
                null,
                List.of(),
                noTargetPrompt,
                List.of("no_crosshair_target"));
    }

    private static TargetingResolution resolveAmbiguousDeictic(
            TargetingAnalysis analysis,
            PerceivedObjectSnapshot held,
            boolean heldValid,
            boolean mainHandUnknown,
            PerceivedObjectSnapshot sight,
            boolean sightValid,
            boolean sightChunkUnloaded) {
        if (heldValid && sightValid) {
            LinkedHashSet<String> unknowns = new LinkedHashSet<>(held.unknownFields());
            unknowns.addAll(sight.unknownFields());
            unknowns.add("target_reference_ambiguous");
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.AMBIGUOUS_HAND_AND_SIGHT,
                    true,
                    null,
                    List.of(held, sight),
                    "你的指代存在歧义：主手持有「" + labelFor(held) + "」，同时当前视线对准了「"
                            + labelFor(sight) + "」，请明确你想问手里物品还是面前目标。",
                    List.copyOf(unknowns));
        }
        if (heldValid) {
            LinkedHashSet<String> unknowns = new LinkedHashSet<>(held.unknownFields());
            String prompt = "";
            if (sightChunkUnloaded) {
                unknowns.add("chunk_unloaded");
                prompt = "主手持有「" + labelFor(held) + "」；当前视线方向命中了未加载区块，无法确认是否另有视线目标。";
            }
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.RESOLVED_HAND_ITEM,
                    false,
                    held,
                    List.of(held),
                    prompt,
                    List.copyOf(unknowns));
        }
        if (sightValid) {
            LinkedHashSet<String> unknowns = new LinkedHashSet<>(sight.unknownFields());
            if (mainHandUnknown) {
                unknowns.add("main_hand_unknown");
            }
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.RESOLVED_SIGHT_TARGET,
                    false,
                    sight,
                    List.of(sight),
                    "",
                    List.copyOf(unknowns));
        }

        List<String> unknowns = new ArrayList<>();
        if (mainHandUnknown) {
            unknowns.add("main_hand_unknown");
        }
        if (sightChunkUnloaded) {
            unknowns.add("chunk_unloaded");
        }
        if (mainHandUnknown || sightChunkUnloaded) {
            return new TargetingResolution(
                    analysis,
                    ResolutionStatus.UNAVAILABLE,
                    false,
                    null,
                    List.of(),
                    mainHandUnknown
                            ? "主手物品状态不可用，且未能捕获当前视线目标。"
                            : "主手为空手，且当前视线方向命中未加载区块。",
                    unknowns);
        }
        return new TargetingResolution(
                analysis,
                ResolutionStatus.NO_HAND_OR_SIGHT_TARGET,
                false,
                null,
                List.of(),
                "你当前主手为空手，且当前视线未对准任何方块或生物。",
                List.of("empty_hand", "no_crosshair_target"));
    }

    // -------------------------------------------------------------------------
    // Linguistic & Subject Extraction Helpers (EN + ZH)
    // -------------------------------------------------------------------------

    private static boolean isReservedNonTargetingKind(QuestionAnalysis.QueryKind kind) {
        return switch (kind) {
            case CHEST_CONTENTS,
                    RECIPE_DIAGNOSIS,
                    PROCESS_HEATING,
                    OUTPUT_PROBABILITY,
                    MATERIAL_SHORTFALL,
                    CRAFTING_RECIPE,
                    ITEM_COUNT -> true;
            default -> false;
        };
    }

    private static TargetingIntent classifyIntent(
            boolean asksModOwnership,
            boolean asksBehavior,
            boolean asksUses,
            boolean asksIdentify,
            QuestionAnalysis.QueryKind baseKind) {
        if (asksModOwnership) {
            return TargetingIntent.MOD_OWNERSHIP;
        }
        if (asksBehavior) {
            return TargetingIntent.ENTITY_BEHAVIOR;
        }
        if (asksUses || baseKind == QuestionAnalysis.QueryKind.ITEM_USES) {
            return TargetingIntent.OBJECT_USES;
        }
        if (asksIdentify || baseKind == QuestionAnalysis.QueryKind.HELD_ITEM) {
            return TargetingIntent.IDENTIFY_OBJECT;
        }
        return TargetingIntent.NON_TARGETING;
    }

    private static TargetingScope determineScope(
            String explicitSubject,
            boolean hasHandAnchor,
            boolean hasExplicitSightAnchor,
            boolean hasDistalThat,
            boolean hasAnyDeictic,
            PerceivedObjectKind expectedKind) {
        if (!explicitSubject.isEmpty()) {
            return TargetingScope.EXPLICIT_SUBJECT;
        }
        if (hasHandAnchor && !hasExplicitSightAnchor) {
            return TargetingScope.HAND_ONLY;
        }
        if (hasExplicitSightAnchor && !hasHandAnchor) {
            return TargetingScope.SIGHT_ONLY;
        }
        if (hasHandAnchor && hasExplicitSightAnchor) {
            // If the question explicitly qualifies the object type (e.g., "while holding X, what is this block?"),
            // respect the specific block/entity cue; otherwise surface ambiguity.
            if (expectedKind == PerceivedObjectKind.BLOCK || expectedKind == PerceivedObjectKind.ENTITY) {
                return TargetingScope.SIGHT_ONLY;
            }
            return TargetingScope.AMBIGUOUS_DEICTIC;
        }
        if (expectedKind == PerceivedObjectKind.ITEM) {
            return TargetingScope.HAND_ONLY;
        }
        if (expectedKind == PerceivedObjectKind.BLOCK || expectedKind == PerceivedObjectKind.ENTITY) {
            return TargetingScope.SIGHT_ONLY;
        }
        if (hasDistalThat) {
            return TargetingScope.SIGHT_ONLY;
        }
        if (hasAnyDeictic) {
            return TargetingScope.AMBIGUOUS_DEICTIC;
        }
        return TargetingScope.NONE;
    }

    private static String deriveCompatibleQueryKind(
            TargetingIntent intent,
            TargetingScope scope,
            boolean asksUses,
            QuestionAnalysis.QueryKind baseKind) {
        if (intent == TargetingIntent.MACHINE_PROCESSING) {
            return QuestionAnalysis.QueryKind.MACHINE_PROCESSING.name();
        }
        if (asksUses || intent == TargetingIntent.OBJECT_USES) {
            return QuestionAnalysis.QueryKind.ITEM_USES.name();
        }
        if (scope == TargetingScope.HAND_ONLY && intent == TargetingIntent.IDENTIFY_OBJECT) {
            return QuestionAnalysis.QueryKind.HELD_ITEM.name();
        }
        if (baseKind == QuestionAnalysis.QueryKind.HELD_ITEM && scope == TargetingScope.AMBIGUOUS_DEICTIC) {
            return QuestionAnalysis.QueryKind.HELD_ITEM.name();
        }
        return baseKind.name();
    }

    private static String extractExplicitTargetSubject(
            String clean,
            String lower,
            boolean hasAnyDeictic,
            QuestionAnalysis base,
            ModpackKnowledgePort knowledgePort) {
        Matcher idMatcher = EXPLICIT_RESOURCE_PATTERN.matcher(lower);
        if (idMatcher.find()) {
            return idMatcher.group(1);
        }
        if (hasAnyDeictic) {
            return "";
        }
        if (!base.explicitSubjectQuery().isEmpty()) {
            return base.explicitSubjectQuery();
        }
        String stripped = clean
                .replaceAll("[?？!！。，,、\"'“”‘’()（）\\[\\]{}]", " ")
                .trim();
        stripped = EN_OWNERSHIP_STRIP_PATTERN.matcher(stripped).replaceAll(" ");
        stripped = ZH_OWNERSHIP_STRIP_PATTERN.matcher(stripped).replaceAll(" ");
        String candidate = stripped.replaceAll("\\s+", " ").trim();
        if (candidate.isEmpty() || OWNERSHIP_STOPWORDS.contains(candidate.toLowerCase(Locale.ROOT))) {
            return "";
        }
        if (knowledgePort != null) {
            ModpackKnowledgePort.ItemLookupResult hit = knowledgePort.inspectItem(candidate, 1);
            if (!hit.items().isEmpty()) {
                return hit.items().get(0).itemId();
            }
        }
        return candidate;
    }

    private static PerceivedObjectKind detectExpectedKind(
            String lower, boolean hasHandAnchor, boolean hasExplicitSightAnchor) {
        String lowerForCreature = lower.replace("生物群系", "群系");
        boolean entityCue = containsAny(
                lowerForCreature,
                "creature", "mob", "entity", "monster", "animal", "beast", "critter",
                "生物", "怪物", "动物", "实体", "这只", "那只", "什么怪", "怪是什么", "怪是谁", "只怪",
                "敌意", "敌对", "攻击", "驯服", "发怒");
        if (entityCue) {
            return PerceivedObjectKind.ENTITY;
        }
        boolean blockCue = containsAny(
                lower,
                "this block", "that block", "what block", "which block", "block is", "block am i",
                "this machine", "that machine", "what machine", "this chest", "that chest",
                "方块", "这台机器", "这个机器", "这机器", "这个箱子", "这箱子");
        if (blockCue) {
            return PerceivedObjectKind.BLOCK;
        }
        boolean itemCue = containsAny(
                lower,
                "this item", "that item", "what item", "the item", "held item", "am i holding",
                "i'm holding", "i am holding", "in my hand", "in my main hand",
                "这个物品", "这件物品", "手里", "手上", "手中", "主手", "拿的是", "拿的什么", "拿着什么", "拿着啥", "拿的啥");
        if (itemCue || (hasHandAnchor && !hasExplicitSightAnchor)) {
            return PerceivedObjectKind.ITEM;
        }
        return PerceivedObjectKind.UNKNOWN;
    }

    private static boolean hasHandAnchor(String lower) {
        return containsAny(
                lower,
                "in my hand", "in my main hand", "in hand", "my hand",
                "am i holding", "i am holding", "i'm holding", "what i'm holding", "what i am holding",
                "held item", "holding in", "holding this", "holding that", "holding",
                "手里", "手上", "手中", "手头", "主手", "拿的是", "拿的", "拿着", "在拿", "我拿的", "握着", "手持")
                || EN_HELD_WORD_PATTERN.matcher(lower).find();
    }

    private static boolean hasDirectSightCue(String lower) {
        return containsAny(
                lower,
                "looking at", "look at", "aiming at", "aim at", "pointing at", "point at",
                "crosshair", "in front of me", "in front of us", "in front", "ahead of me",
                "staring at",
                "面前", "眼前", "前面", "正前方", "看着", "看向", "盯着", "瞄准", "准星", "对准", "锁定");
    }

    static boolean hasNearbyLocationCue(String lower) {
        if (lower == null || lower.isBlank()) {
            return false;
        }
        return containsAny(
                lower,
                "nearby", "around", "next to", "beside", "over there",
                "旁边", "附近", "周围", "那边", "左边", "右边", "身后", "旁侧",
                "左侧", "右侧", "左前方", "右前方", "左后方", "右后方", "正后方", "背后", "边上");
    }

    private static boolean hasExplicitSightAnchor(String lower) {
        String lowerForCreature = lower.replace("生物群系", "群系");
        return hasDirectSightCue(lower)
                || hasNearbyLocationCue(lower)
                || containsAny(
                        lowerForCreature,
                        "creature", "mob", "entity", "monster", "animal", "beast", "critter",
                        "this block", "that block", "what block", "which block", "block is", "block am i",
                        "this machine", "that machine", "this chest", "that chest",
                        "生物", "怪物", "动物", "实体", "这只", "那只",
                        "方块", "这台机器", "这个机器", "这机器", "这个箱子", "这箱子");
    }

    static boolean isNearbyEntityTargetingCue(String playerMessage, TargetingAnalysis analysis) {
        if (playerMessage == null || playerMessage.isBlank()) {
            return false;
        }
        if (analysis != null && (analysis.expectedKind() == PerceivedObjectKind.BLOCK
                || analysis.scope() == TargetingScope.HAND_ONLY)) {
            return false;
        }
        String lower = playerMessage.toLowerCase(Locale.ROOT);
        if (!hasNearbyLocationCue(lower)) {
            return false;
        }
        return !containsAny(lower, "crosshair", "aiming at", "aim at", "准星", "瞄准", "对准");
    }

    private static boolean hasDistalThatCue(String lower) {
        return containsAny(
                lower,
                "what is that", "what's that", "which mod is that", "what mod is that",
                "那个是什么", "那是什么", "那东西是什么", "那是哪个模组", "那个是哪个模组");
    }

    private static boolean hasModOwnershipCue(String lower) {
        return EN_MOD_OWNERSHIP_PATTERN.matcher(lower).find()
                || ZH_MOD_OWNERSHIP_PATTERN.matcher(lower).find()
                || containsAny(
                        lower,
                        "belongs to a mod", "belongs to which mod", "come from", "comes from",
                        "mod is this", "mod is that", "mod does", "mod adds", "added by",
                        "出自哪个", "属于哪个", "来自哪个", "属于什么模组", "属于什么mod");
    }

    private static boolean hasEntityBehaviorCue(String lower) {
        if (EN_ENTITY_BEHAVIOR_PATTERN.matcher(lower).find()
                || ZH_ENTITY_BEHAVIOR_PATTERN.matcher(lower).find()) {
            return true;
        }
        if (containsAny(
                lower,
                "有敌意", "敌对吗", "是敌对", "会攻击", "主动攻击", "在攻击", "攻击我",
                "发怒了吗", "生气了吗", "驯服了吗")) {
            return true;
        }
        String lowerForCreature = lower.replace("生物群系", "群系");
        boolean hasEntityOrDeictic = containsAny(
                lowerForCreature,
                "creature", "mob", "entity", "monster", "animal", "beast", "critter",
                "生物", "怪物", "动物", "实体", "这只", "那只");
        return hasEntityOrDeictic && containsAny(
                lower,
                "hostile", "aggressive", "attacking", "friendly", "tamed", "angry");
    }

    private static boolean hasUsesCue(String lower) {
        return containsAny(
                lower,
                "what can i do with", "what can this do", "what does this do",
                "what can it do", "what does it do",
                "how do i use", "how to use", "purpose of", "used for", "use for", "uses of",
                "有什么用", "有何用", "用来干嘛", "用来干什么", "干嘛用", "干什么用", "干嘛的",
                "用途", "怎么用", "如何使用", "能做什么", "可以做什么", "能干嘛");
    }

    private static boolean hasIdentifyCue(
            String clean,
            String lower,
            boolean hasAnyDeictic,
            boolean hasNearbyCue,
            PerceivedObjectKind expectedKind,
            ModpackKnowledgePort knowledgePort) {
        if (containsAny(
                lower,
                "what is this", "what's this", "what is that", "what's that",
                "what am i looking at", "what i'm looking at", "what i am looking at",
                "what am i holding", "what i'm holding", "what i am holding",
                "what is in my", "what's in my", "what is the item in my hand",
                "what creature", "what mob", "what block", "what entity", "what item",
                "identify this", "identify that", "who is this", "what kind of",
                "这是什么", "这什么", "这个是什么", "这是啥", "这啥", "这个是啥", "这玩意是什么", "这玩意是啥",
                "是什么东西", "是个什么", "叫什么",
                "我在看什么", "我看的是什么", "准星对准的是什么", "面前这个是什么", "面前的是什么",
                "眼前这个是什么", "前面那个是什么", "那个是什么", "那是什么",
                "我手里", "手里拿的是什么", "手上拿的是什么", "拿的是什么", "拿着什么", "主手是什么",
                "拿的是啥", "拿着啥", "拿的啥", "手里是啥", "手上是啥", "主手是啥",
                "生物是什么", "方块是什么", "怪物是什么", "动物是什么", "实体是什么", "物品是什么",
                "生物是啥", "怪物是啥", "动物是啥", "实体是啥")) {
            return true;
        }
        if (hasNearbyCue && expectedKind == PerceivedObjectKind.ENTITY
                && containsAny(lower, "有什么", "有哪些", "what ", "which ", "are there", "是谁")) {
            return true;
        }
        if (hasAnyDeictic && containsAny(lower, "what is ", "what's ", "是什么", "是啥")) {
            return true;
        }
        if (hasAnyDeictic && expectedKind == PerceivedObjectKind.ENTITY && containsAny(lower, "是谁")) {
            return true;
        }
        if (!hasAnyDeictic
                && (lower.startsWith("what is ") || lower.startsWith("what's ")
                        || lower.endsWith("是什么") || lower.endsWith("是什么？") || lower.endsWith("是什么?"))) {
            if (EXPLICIT_RESOURCE_PATTERN.matcher(lower).find()) {
                return true;
            }
            if (knowledgePort != null) {
                String candidate = clean
                        .replaceAll("(?i)^(what\\s+is|what's)\\s+", "")
                        .replaceAll("(是什么|？|\\?)+$", "")
                        .trim();
                if (!candidate.isEmpty() && !knowledgePort.inspectItem(candidate, 1).items().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    static PerceivedObjectSnapshot currentHeldTarget(NativeTurnRequest request) {
        TurnGameContextCapture context = request.gameContext();
        HeldItemSnapshot item = context == null ? request.mainHandItem() : context.mainHand().mainHandItem();
        if (item.empty()) {
            return null;
        }
        PerceivedObjectSnapshot held = context == null ? null : context.heldItemPerception();
        if (held != null && held.objectKind() == PerceivedObjectKind.ITEM && item.itemId().equals(held.registryId())) {
            return held;
        }
        return synthesizeHeldSnapshot(item, null);
    }

    private static PerceivedObjectSnapshot synthesizeHeldSnapshot(
            HeldItemSnapshot held, ModpackKnowledgePort knowledgePort) {
        String id = KnowledgeTextNormalizer.normalizeId(held.itemId());
        ModOwnershipResolution ownership = knowledgePort != null
                ? knowledgePort.resolveObjectOwnership(id, "")
                : ModOwnershipResolution.unknown("perception_snapshot_absent");
        // Raw hand text may be an anvil name. Without an index only the registry ID is public.
        String canonicalName = resolveCanonicalItemDisplayName(id, knowledgePort);
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM,
                id,
                "",
                canonicalName,
                "",
                ownership,
                List.of(),
                held.count(),
                held.damage(),
                held.maxDamage(),
                List.of(),
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.VERIFIED_CURRENT,
                held.count(),
                List.of());
    }

    private static String resolveCanonicalItemDisplayName(
            String normalizedId, ModpackKnowledgePort knowledgePort) {
        if (knowledgePort != null && !normalizedId.isEmpty()) {
            ModpackKnowledgePort.ItemLookupResult res = knowledgePort.inspectItem(normalizedId, 1);
            for (ItemIdentity item : res.items()) {
                if (item != null && normalizedId.equals(item.itemId()) && !item.displayName().isBlank()) {
                    return item.displayName();
                }
            }
        }
        return normalizedId;
    }

    private static PerceivedObjectSnapshot synthesizeSightSnapshot(
            TurnGameContextCapture ctx, ModpackKnowledgePort knowledgePort) {
        String id = KnowledgeTextNormalizer.normalizeId(ctx.targetId());
        if (id.isEmpty() || "none".equalsIgnoreCase(ctx.targetKind()) || "unknown".equals(id)) {
            return null;
        }
        PerceivedObjectKind kind = "entity".equalsIgnoreCase(ctx.targetKind())
                ? PerceivedObjectKind.ENTITY
                : PerceivedObjectKind.BLOCK;
        ModOwnershipResolution ownership = knowledgePort != null
                ? knowledgePort.resolveObjectOwnership(id, "")
                : ModOwnershipResolution.unknown("perception_snapshot_absent");
        return new PerceivedObjectSnapshot(
                kind,
                id,
                "",
                ctx.targetDisplayName(),
                "",
                ownership,
                List.of(),
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                null,
                null,
                PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                EvidenceStatus.UNKNOWN,
                null,
                List.of());
    }

    private static String labelFor(PerceivedObjectSnapshot snap) {
        if (snap == null) {
            return "";
        }
        if (!snap.displayName().isEmpty() && !snap.registryId().isEmpty()
                && !snap.displayName().equalsIgnoreCase(snap.registryId())) {
            return snap.displayName() + " (" + snap.registryId() + ")";
        }
        return !snap.displayName().isEmpty() ? snap.displayName() : snap.registryId();
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
