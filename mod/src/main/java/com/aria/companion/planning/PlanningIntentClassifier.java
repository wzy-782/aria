package com.aria.companion.planning;

import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.tools.ObjectTargetingResolver;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic ZH + EN intent classifier separating J4 adventure planning / goal lifecycle turns
 * from J3 / J3.2-T1 direct factual recipe, item, count, heating, probability, diagnosis, and
 * chest-contents lookups (which pass straight through unchanged).
 */
final class PlanningIntentClassifier {

    enum Intent {
        PASSTHROUGH,
        SELECT_GOAL,
        PAUSE_GOAL,
        CANCEL_GOAL,
        RECALL_GOAL,
        REJECT_SUGGESTION,
        ASK_CLARIFICATION,
        REPLAN_WITH_GOALS,
        OPEN_ADVENTURE_PLANNING
    }

    private static final Set<String> DIRECT_FACTUAL_KINDS = Set.of(
            "HELD_ITEM",
            "ITEM_USES",
            "CRAFTING_RECIPE",
            "MATERIAL_SHORTFALL",
            "ITEM_COUNT",
            "CHEST_CONTENTS",
            "MACHINE_PROCESSING",
            "PROCESS_HEATING",
            "OUTPUT_PROBABILITY",
            "RECIPE_DIAGNOSIS");

    private static final Pattern ZH_ORDINAL_SELECTION_RE = Pattern.compile(
            "(?:(?:换成|改选|改成|切到|改做|就选|选择|选|定|挑|走|要)\\s*)?(?:第\\s*[123一二三](?!\\s*(?:章|节|阶段|步|天|次|回|层|页|只|排|行|格|槽|个箱子|只箱子|个遗迹|个任务|任务线))\\s*(?:个|条|项)?|(?:选|换成|改选|切到)\\s*[123一二三])");

    private static final Pattern EN_ORDINAL_SELECTION_RE = Pattern.compile(
            "(?i)(?:^|[\\s，,。！!？?.;:])(?:(?:pick|choose|select|go\\s+with|let'?s\\s+do|take|switch\\s+to|change\\s+to)\\s+)?"
                    + "(?:option\\s*[123]|route\\s*[123]|#[123]|(?:the\\s+)?(?:first|second|third)(?!\\s+(?:chapter|stage|tier|act|chest|day|floor|page|time|step))(?:\\s+(?:one|option|route))?)"
                    + "(?:$|[\\s，,。！!？?.;:])");

    private static final Pattern EXPLICIT_TIME_LIMIT_RE = Pattern.compile(
            "(?i)(?<![0-9.])(\\d{1,3})\\s*(?:分钟|(?:minutes?|mins?)\\b)(?!\\s*(?:前|之前|以前|ago\\b|-?old\\b))"
                    + "|(?<![0-9.])(\\d{1,3})\\s*分(?=\\s*(?:内|以内|左右|可玩|能玩))"
                    + "|半\\s*(?:个)?\\s*小时(?!\\s*(?:前|之前|以前))"
                    + "|half\\s+an?\\s+hour\\b(?!\\s+ago\\b)");

    private static final Pattern WHAT_IS_THIS_FOR_RE = Pattern.compile(
            "(?i)\\bwhat(?:'s|\\s+is|\\s+are)\\s+(?:this|that|these|those)\\s+"
                    + "(?!item\\b|block\\b|creature\\b|entity\\b|machine\\b)[a-z0-9_-]+\\s+for\\b");

    private static final Pattern ZH_DECISIVE_TOPIC_CHOICE_RE = Pattern.compile(
            "^(?:那|好|行)?(?:我|咱们|我们)?(?:还是(?:先去|去|先做|做|选|挑|走)|就(?:先去|去|先做|做|选|定)|先(?:去|做)(?:那个|这个)).{2,24}[。!！]?$");

    private static final Pattern EN_DECISIVE_TOPIC_CHOICE_RE = Pattern.compile(
            "(?i)^(?:ok(?:ay)?,?\\s+)?(?:let'?s|i(?:'ll|\\s+will|\\s+want\\s+to)?\\s+"
                    + "(?:go\\s+with|do|try|pursue|explore|investigate|start))\\s+"
                    + "(?:the\\s+|that\\s+)?[a-z0-9_ -]{2,40}[.!]?$");

    // Match the shape of a request, not a place name. A destination or purpose after 去哪
    // (e.g. 去哪找矿) is a bound question, not an invitation to choose an adventure.
    private static final String PLAYER_ASK = "(?:那|所以)?(?:我|我们|咱们|咱俩)?(?:现在|接下来|下一步)?"
            + "(?:也|真|完全|都)?(?:(?:不知道|不清楚|没想好|到底)(?:接下来|下一步)?(?:我|我们|咱们)?)?(?:应该|该|要|还能|能|可以)?先?";
    private static final Pattern OPEN_DIRECTION = Pattern.compile(
            "(?:^|[，,。！!])" + PLAYER_ASK
                    + "(?:去哪[里儿]?|往哪[里儿]?去|从哪[里儿]?(?:开始|入手|下手)|[干做玩]点?(?:什么|啥)|干嘛)"
                    + "(?:好|合适)?[啊呀呢嘛吧？?!！。]*$|^where should (?:i|we) go(?: next)?[?!.]*$");
    private static final Pattern OPEN_START = Pattern.compile(
            "(?:不知道|不清楚|没想好|不懂|不会)(?:应该|该|要)?(?:怎么玩|怎么开局|怎么起步|怎么入手|从何下手)"
                    + "[啊呀呢？?!！。]*$|(?:整合包|游戏).{0,12}(?:不会玩|没头绪|无从下手|一头雾水)"
                    + "|(?:帮我|给我|请|咱们|我们)(?:定|订|设|找|挑|选|安排)?(?:一?个|一?条).{0,16}(?:目标|方向|任务)"
                    + "|(?:i(?:'m| am) (?:lost|stuck)|i (?:have no idea|don't know) (?:how to (?:play|get started)|what to do))[?!.]*$");
    private static final Pattern UNCLEAR_DIRECTION = Pattern.compile(
            PLAYER_ASK + "(?:怎么走|往哪[边里儿]?走)[了啊呀呢嘛吧？?!！。]*");
    private static final Pattern NEXT_PROMPT = Pattern.compile(
            "(?:那|再)?(?:接下来|然后|之后|下一步)(?:呢|呐|嘞)?[？?!！。]*|(?:and )?then[?!.]*");
    private static final Pattern NAVIGATION = Pattern.compile(
            "怎么(?:走|去|回|到)|如何(?:去|回|到|前往)|(?:去|到|往|回)[^，。！？,!?]{1,20}的(?:路线|方向)"
                    + "|去[^，。！？,!?]{1,20}[，,]?(?:下一步|接下来)?往哪|去哪[里儿]?(?:才?能)?(?:找|挖|买|拿|抓|弄|刷|采|获取)"
                    + "|在哪(?:个方向|个位置|里|儿|[？?]|$)|where (?:am i|are we|is the)"
                    + "|(?:how (?:do|can) (?:i|we)|directions?) (?:get |go )?to ");
    private static final Pattern DESTINATION = Pattern.compile(
            "(?:想去|要去|先去|带我去|前往|^去)(?!哪|探索|冒险)[^，。！？,!?]{2,}|(?:go|head|travel) to (?:the )?\\w+");

    private static final Pattern DIRECT_INSTRUCTION = Pattern.compile(
            "(?:怎么|如何)(?:合成|制作|加工|使用|用|造)|(?:合成表|配方|缺什么材料|还差多少)|(?:我|我们)在哪|坐标是多少");

    private PlanningIntentClassifier() {}

    static boolean canSuggest(NativeTurnRequest request, boolean followUpOnly) {
        if (request == null || (request.planningContext() != null && request.planningContext().planningActive())) {
            return false;
        }
        String text = sanitize(request.playerMessage()).toLowerCase(Locale.ROOT);
        boolean needsContext = UNCLEAR_DIRECTION.matcher(text).matches() || NEXT_PROMPT.matcher(text).matches();
        if (followUpOnly && !needsContext) {
            return false;
        }
        KnowledgeEvidenceBundle evidence = request.knowledgeEvidence();
        if (isFactual(text, evidence)
                || ActionAllowlist.hasExplicitMovementIntent(text, AllowedActionType.FOLLOW)
                || ActionAllowlist.hasExplicitMovementIntent(text, AllowedActionType.STAY)
                || ActionAllowlist.detectDirectSilentModeCommand(text).isPresent()
                || classifyFromText(text, text, true, false, false) != Intent.OPEN_ADVENTURE_PLANNING) {
            return false;
        }
        return needsContext ? isPlanningFollowUp(text, request.conversationHistory(), followUpOnly)
                : !NAVIGATION.matcher(text).find();
    }

    private static boolean isFactual(String text, KnowledgeEvidenceBundle evidence) {
        if (DIRECT_INSTRUCTION.matcher(text).find()) {
            return true;
        }
        if (evidence != null && DIRECT_FACTUAL_KINDS.contains(evidence.queryKind())) {
            return !"ITEM_USES".equals(evidence.queryKind()) || !OPEN_DIRECTION.matcher(text).find();
        }
        if (OPEN_DIRECTION.matcher(text).find()) {
            return false; // The object resolver also sees 能做什么 in subject-free requests.
        }
        var subject = ObjectTargetingResolver.analyze(text);
        return subject.isObjectOrOwnershipQuestion() || DIRECT_FACTUAL_KINDS.contains(subject.compatibleQueryKind());
    }

    private static boolean isPlanningFollowUp(
            String text, List<ConversationHistoryEntry> history, boolean followUpOnly) {
        // Only the previous exchange can supply the missing topic. Never replay old chat as a decision.
        String answer = "";
        boolean hasDialogue = false;
        for (int i = history.size() - 1; i >= Math.max(0, history.size() - 4); i--) {
            ConversationHistoryEntry entry = history.get(i);
            if (ConversationHistoryEntry.ROLE_AMBIENT.equals(entry.role())) {
                continue;
            }
            hasDialogue = true;
            String prior = sanitize(entry.text()).toLowerCase(Locale.ROOT);
            boolean assistant = ConversationHistoryEntry.ROLE_ASSISTANT.equals(entry.role());
            if (assistant && !answer.isEmpty()) {
                break;
            }
            if (NAVIGATION.matcher(prior).find() || DESTINATION.matcher(prior).find()) {
                return false;
            }
            if (assistant) {
                answer = prior;
                continue;
            }
            if (isFactual(prior, null)) {
                return false;
            }
            if (!NEXT_PROMPT.matcher(prior).matches() && hasOpenPlanningSignal(prior)) {
                return true;
            }
            break;
        }
        // A neutral exchange needs model disambiguation; only opt in locally for a clear invitation.
        return !followUpOnly || containsAny(answer, "去哪", "想往哪", "你来定", "你来选", "想做什么", "想干嘛", "选个目标", "想冒险",
                "where to", "your call")
                || (!hasDialogue && containsAny(text, "不知道", "不清楚", "接下来", "下一步"));
    }

    /**
     * Returns {@code true} when a live MC turn should stay on the existing J1-J3.2-T1 path
     * without activating J4 adventure planning.
     */
    static boolean isDirectFactualPassthrough(
            String playerMessage,
            KnowledgeEvidenceBundle knowledgeBundle,
            boolean hasActiveProposals,
            boolean hasPriorGoals) {
        String clean = sanitize(playerMessage);
        if (clean.isEmpty()) {
            return true;
        }
        String lower = clean.toLowerCase(Locale.ROOT);

        // Explicit goal lifecycle / recall / confusion / refusal / pause / cancel / selection always activates planning.
        if (isPauseIntent(lower)
                || isCancelGoalIntent(lower)
                || isGoalRecallIntent(lower)
                || isRejectionIntent(lower)
                || isTeachingOrClarificationRequest(lower)
                || looksLikeSelectionAttempt(clean, lower, hasActiveProposals)) {
            return false;
        }

        // An explicit update to a known goal (including a changed recipe) is not a standalone lookup.
        if (hasPriorGoals && (hasGoalReevalSignal(lower) || isGoalMaterialCheckIntent(lower))) {
            return false;
        }

        // The bridge has no history yet. Leave ellipses for shouldPlanFollowUp and named destinations for Q&A.
        if (UNCLEAR_DIRECTION.matcher(lower).matches() || (!hasPriorGoals && NEXT_PROMPT.matcher(lower).matches())
                || NAVIGATION.matcher(lower).find() || !hasOpenPlanningSignal(lower)) {
            return true;
        }

        // A plan revision may cite a recipe, but a standalone query about that recipe stays ordinary.
        if (WHAT_IS_THIS_FOR_RE.matcher(lower).find() || OPEN_START.matcher(lower).find()
                || containsAny(lower, "调整计划", "改计划", "调整路线", "规划", "方案", "replan", "adjust the plan")) {
            return false;
        }
        if (!isFactual(lower, knowledgeBundle)) {
            return false;
        }
        // Inventory location alone doesn't turn an identified item into a whole-bag question.
        boolean inventoryTriage = containsAny(lower, "包里", "身上", "手头")
                && (knowledgeBundle == null || knowledgeBundle.resolvedSubjectId().isBlank())
                && !containsAny(lower, "包里的", "身上的", "手头的");
        return DIRECT_INSTRUCTION.matcher(lower).find() || (!inventoryTriage && !containsAny(lower,
                "装备", "保命", "地牢", "遗迹", "这些", "路线", "建议", "分钟", "半小时", "最省事", "先用", "先做",
                "what can i do", "what should i do", "adventure plan", "options", "routes"));
    }

    /**
     * Classifies a snapshot turn that has already entered the J4 planning engine.
     */
    static Intent classifySnapshotTurn(
            String playerMessage,
            PlanningSnapshotInput.ExplicitDecisionDelta delta,
            boolean hasActiveProposals,
            boolean hasPriorAcceptedGoals) {
        return classifySnapshotTurn(playerMessage, delta, hasActiveProposals, hasPriorAcceptedGoals, false);
    }

    static Intent classifySnapshotTurn(
            String playerMessage,
            PlanningSnapshotInput.ExplicitDecisionDelta delta,
            boolean hasActiveProposals,
            boolean hasPriorAcceptedGoals,
            boolean hasPausedGoals) {
        String clean = sanitize(playerMessage);
        String lower = clean.toLowerCase(Locale.ROOT);

        // 1. Honor explicit structured decision delta when present.
        if (delta != null && delta.hasExplicitAction()) {
            return switch (delta.action()) {
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_SELECT_ROUTE -> Intent.SELECT_GOAL;
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_PAUSE_GOAL -> Intent.PAUSE_GOAL;
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_REJECT_SUGGESTION -> Intent.REJECT_SUGGESTION;
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_ASK_CLARIFICATION -> Intent.ASK_CLARIFICATION;
                default -> classifyFromText(clean, lower, hasActiveProposals, hasPriorAcceptedGoals, hasPausedGoals);
            };
        }

        return classifyFromText(clean, lower, hasActiveProposals, hasPriorAcceptedGoals, hasPausedGoals);
    }

    private static Intent classifyFromText(
            String clean,
            String lower,
            boolean hasActiveProposals,
            boolean hasPriorAcceptedGoals,
            boolean hasPausedGoals) {
        if (isPauseIntent(lower)) {
            return Intent.PAUSE_GOAL;
        }
        if (isCancelGoalIntent(lower) && !looksLikeSelectionAttempt(clean, lower, hasActiveProposals)) {
            return Intent.CANCEL_GOAL;
        }
        if (isGoalRecallIntent(lower)) {
            return Intent.RECALL_GOAL;
        }
        if (isRejectionIntent(lower)) {
            return Intent.REJECT_SUGGESTION;
        }
        if (isTeachingOrClarificationRequest(lower) && !looksLikeSelectionAttempt(clean, lower, hasActiveProposals)) {
            // Turn 1 / initial recommendation ask that also requests plain-language explanation
            // (e.g. "看不懂...说说先用哪件最省事？") proposes routes WITH teaching breakdown instead
            // of forcing CLARIFY_ONLY.
            if (hasRecommendationOrPrioritizationAsk(lower)) {
                return hasPriorAcceptedGoals ? Intent.REPLAN_WITH_GOALS : Intent.OPEN_ADVENTURE_PLANNING;
            }
            return Intent.ASK_CLARIFICATION;
        }
        if (looksLikeSelectionAttempt(clean, lower, hasActiveProposals)) {
            return Intent.SELECT_GOAL;
        }
        if (hasPriorAcceptedGoals
                && (hasGoalReevalSignal(lower) || isGoalMaterialCheckIntent(lower) || hasOpenPlanningSignal(lower))) {
            return Intent.REPLAN_WITH_GOALS;
        }
        if (hasPausedGoals && isGoalMaterialCheckIntent(lower)) {
            return Intent.REPLAN_WITH_GOALS;
        }
        return Intent.OPEN_ADVENTURE_PLANNING;
    }

    static boolean isHesitantOrAmbiguousSelection(String playerMessage) {
        String lower = sanitize(playerMessage).toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) {
            return true;
        }
        if (containsAny(
                lower,
                "再看看", "先看看", "都行", "随便", "不确定", "拿不定", "算准再决定", "再决定",
                "要不要定目标", "先别定", "暂不定", "先算准", "还没想好", "纠结", "犹豫",
                "第一个还是第二个", "第二个还是第三个", "第一个还是第三个", "一还是二", "二还是三",
                "not sure", "either", "both sound", "let me think", "maybe later",
                "before i lock in", "before locking in", "double-check", "first or second",
                "second or third", "don't lock", "not ready to pick")) {
            return true;
        }
        return false;
    }

    static boolean isExplicitGoalReplacementConfirmed(
            String playerMessage, PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        if (delta != null && delta.explicitConfirmation()
                && PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_SELECT_ROUTE.equals(delta.action())) {
            String lower = sanitize(playerMessage).toLowerCase(Locale.ROOT);
            if (containsAny(lower, "换成", "改选", "改成", "替换", "覆盖", "切到", "改做",
                    "switch to", "replace", "change goal", "instead")) {
                return true;
            }
        }
        String lower = sanitize(playerMessage).toLowerCase(Locale.ROOT);
        return containsAny(
                lower,
                "换成", "改选", "替换当前目标", "覆盖当前目标", "改成这个目标", "改做这个",
                "切到第", "放弃原目标", "replace current goal", "replace my current goal",
                "switch goal to", "switch to", "change to", "overwrite goal", "instead");
    }

    static boolean isPureLocalSelectionOrPause(
            String playerMessage, PlanningSnapshotInput.ExplicitDecisionDelta delta, Intent intent) {
        if (intent != Intent.SELECT_GOAL && intent != Intent.PAUSE_GOAL && intent != Intent.CANCEL_GOAL) {
            return false;
        }
        String clean = sanitize(playerMessage);
        String lower = clean.toLowerCase(Locale.ROOT);
        if (clean.length() > 48) {
            return false;
        }
        if (containsAny(
                lower,
                "?", "？", "怎么", "为什么", "顺便", "另外", "还有", "教我", "没听懂",
                "接下来", "怎么用", "how ", "why ", "explain", "also ", "what about", "replan")) {
            return false;
        }
        if (intent == Intent.CANCEL_GOAL
                && containsAny(
                lower,
                "重新", "规划", "推荐", "建议", "路线", "方案", "别的", "其他", "换",
                "what ", "other", "alternative", "instead", "suggest", "options", "routes")) {
            return false;
        }
        return true;
    }

    static boolean isCancelGoalIntent(String lower) {
        return containsAny(
                lower,
                "取消当前目标", "取消目标", "取消这个目标", "取消原目标",
                "放弃当前目标", "放弃目标", "放弃这个目标", "放弃原目标",
                "不要当前目标", "不再做当前目标", "不再推进当前目标", "撤掉当前目标", "清空当前目标", "清空目标",
                "算了，不做这个了", "算了,不做这个了", "算了不做这个了",
                "算了，不做了", "算了,不做了", "算了不做了",
                "不打算做了", "不打算继续做了", "不做这个了", "不做这个目标了", "不要这个目标了", "这个目标算了",
                "cancel goal", "cancel my goal", "cancel the goal", "cancel current goal",
                "cancel my current goal", "cancel this goal",
                "drop goal", "drop my goal", "drop the goal", "drop current goal",
                "drop my current goal", "drop this goal",
                "abandon goal", "abandon my goal", "abandon the goal", "abandon current goal",
                "abandon my current goal", "abandon this goal",
                "forget that plan", "forget this plan", "forget the plan",
                "forget that goal", "forget this goal",
                "scrap this goal", "scrap that goal", "scrap that plan", "scrap this plan",
                "never mind this goal", "nevermind this goal", "never mind that goal", "nevermind that goal",
                "clear my goal", "clear current goal");
    }

    static boolean isGoalRecallIntent(String lower) {
        return containsAny(
                lower,
                "之前我们准备做什么", "我们之前准备做什么", "之前准备做什么",
                "我们之前定的目标", "之前定的目标", "我们定的是什么目标", "定的目标是什么",
                "当前目标是什么", "我现在的目标是什么", "我的目标是什么", "我们的目标是什么",
                "刚才定的目标是什么", "还记得我们准备做什么", "我们现在在做什么目标",
                "what were we working on", "what are we working on",
                "what's my current goal", "what is my current goal",
                "what's our current goal", "what is our current goal",
                "what was our goal", "what was my goal",
                "remind me of our goal", "remind me of my goal",
                "remind me what we were working on");
    }

    static boolean isPureGoalRecall(String playerMessage) {
        String clean = sanitize(playerMessage);
        String lower = clean.toLowerCase(Locale.ROOT);
        if (clean.length() > 64) {
            return false;
        }
        return !containsAny(
                lower,
                "顺便", "另外", "重新", "推荐", "路线", "方案", "别的", "其他", "材料够",
                "怎么调整", "还能继续", "replan", "instead", "what else", "suggest",
                "options", "routes", "enough materials");
    }

    static boolean isGoalMaterialCheckIntent(String lower) {
        return containsAny(
                lower,
                "现在材料够了吗", "现在材料够不够", "材料够了吗", "材料够不够",
                "材料凑齐了吗", "材料齐了吗", "现在够材料了吗", "目标材料够了吗",
                "do we have enough materials", "do i have enough materials",
                "are our materials enough", "have we got enough materials",
                "got enough materials now", "enough materials now");
    }

    static boolean isPauseIntent(String lower) {
        return containsAny(
                lower,
                "暂停目标", "暂停当前目标", "先暂停", "暂时暂停", "暂停这个目标", "暂停路线",
                "先搁置", "暂时搁置", "搁置当前目标", "先停一下这个目标", "先不推进这个目标",
                "pause goal", "pause my goal", "pause the goal", "pause current goal",
                "pause my current", "pause this goal", "put this goal on hold",
                "put my goal on hold", "put the goal on hold", "hold off on this goal",
                "defer this goal");
    }

    static boolean isRejectionIntent(String lower) {
        return containsAny(
                lower,
                "不想建厂", "不要建厂", "不想要工厂", "不要工厂", "不想做工厂", "不想搞产线",
                "不要产线", "不想搞工业", "不要工业", "不想要工业", "不想走工业",
                "不想做这个", "不要这个方案", "不要这个路线", "不喜欢建厂", "别推产线", "别推工业",
                "别让我建厂", "不想弄复杂产线", "跳过这个方案", "换个非工业", "不要这套",
                "不想做机器", "不想造机器", "不想弄机器",
                "换别的建议", "换个建议", "换别的方案", "换个方案",
                "don't want to build a factory", "no factory", "no factories", "don't want industry",
                "don't want to build machines", "dont want to build machines",
                "don't want machines", "dont want machines", "don't want to make machines",
                "don't want automation", "not interested in automation", "skip this route",
                "skip the factory", "reject this", "don't push factory", "avoid factories",
                "not interested in building a factory", "no industrial", "rather not build");
    }

    static boolean isTeachingOrClarificationRequest(String lower) {
        return containsAny(
                lower,
                "没听懂", "听不懂", "看不懂", "讲白话", "说人话", "大白话", "通俗点", "通俗解释",
                "讲简单点", "太复杂了", "不懂原理", "不懂这个模组", "不太懂", "完全没玩过",
                "输入输出是什么", "能拆开讲", "解释一下原理",
                "don't understand", "didn't understand", "didn't follow", "don't get",
                "confused", "explain simply", "in plain terms", "plain language", "plain english",
                "simple terms", "eli5", "too complicated", "break it down simply");
    }

    static boolean looksLikeSelectionAttempt(String clean, String lower) {
        return looksLikeSelectionAttempt(clean, lower, false);
    }

    static boolean looksLikeSelectionAttempt(String clean, String lower, boolean hasActiveProposals) {
        if (isHesitantOrAmbiguousSelection(clean)) {
            // Hesitant mentions like "算准再决定要不要定目标" or "第一个还是第二个" are NOT confirmed selection.
            return false;
        }
        if (containsAny(lower, "定为目标", "就定这个", "锁定这个目标", "就选这个", "选这个方案",
                "lock in option", "set this as my goal", "confirm option")) {
            return true;
        }
        if (lower.contains("which one first")
                && !containsAny(lower, "选", "换成", "改选", "切到",
                        "pick", "choose", "select", "go with", "let's do", "lets do", "switch to", "change to")) {
            return false;
        }
        if (ZH_ORDINAL_SELECTION_RE.matcher(clean).find() || EN_ORDINAL_SELECTION_RE.matcher(clean).find()) {
            // Avoid matching non-selection sentences like "第一章", "第二阶段", "第二个箱子里有什么", or "第一天挖了铁"
            if (containsAny(lower, "章", "章节", "阶段", "任务线", "个箱子", "只箱子", "个遗迹", "天", "次", "回", "层", "页", "排", "行", "格",
                    "chapter", "stage", "tier", "act", "chest", "day", "floor", "page")) {
                return containsAny(lower, "选", "换成", "改选", "切到", "就第", "走第", "定第",
                        "pick", "choose", "select", "switch", "option", "route");
            }
            return true;
        }
        if (hasActiveProposals
                && !containsAny(lower, "?", "？", "或者", " or ", "再看看", "算了", "不做", "不去了", "取消", "暂停", "什么", "吗", "呢")) {
            int firstHaishi = clean.indexOf("还是");
            boolean multipleHaishi = firstHaishi >= 0 && clean.indexOf("还是", firstHaishi + 2) >= 0;
            if (!multipleHaishi && ZH_DECISIVE_TOPIC_CHOICE_RE.matcher(clean).matches()) {
                return true;
            }
            if (!containsAny(lower, "not ", "don't", "dont", "never", "cancel", "drop", "forget", "pause", "what", "else")
                    && EN_DECISIVE_TOPIC_CHOICE_RE.matcher(clean).matches()) {
                return true;
            }
        }
        return lower.equals("1") || lower.equals("2") || lower.equals("3")
                || lower.equals("一") || lower.equals("二") || lower.equals("三");
    }

    static boolean hasOpenPlanningSignal(String lower) {
        if (WHAT_IS_THIS_FOR_RE.matcher(lower).find() || OPEN_DIRECTION.matcher(lower).find()
                || OPEN_START.matcher(lower).find() || NEXT_PROMPT.matcher(lower).matches()) {
            return true;
        }
        return containsAny(
                lower,
                "刷完地牢", "扫完遗迹", "刷完遗迹", "搜完地牢", "清完地牢", "地牢回来", "遗迹回来",
                "能干嘛", "能干点什么", "能做啥", "做点什么", "能做什么", "可以做什么",
                "该干什么", "干什么好", "先干什么", "做什么好", "做些什么", "还能干什么", "还能做点什么", "还有什么可以做",
                "做什么装备", "保命装备", "包里能做什么", "身上能做什么", "手头能做什么", "该干嘛",
                "接下来能", "接下来该", "接下来做", "接下来怎么", "该怎么办", "下一步",
                "规划", "重新规划", "调整计划", "怎么调整", "计划怎么", "怎么改计划", "调整路线", "改计划",
                "路线", "方案", "建议", "推荐", "这些东西", "这些战利品", "乱七八糟",
                "那个遗迹", "再去探索", "再去看看", "重访", "学魔法", "开始学魔法", "试试魔法", "入门魔法", "玩魔法",
                "开始种田", "想种田", "开始探索", "想去探索",
                "更实在", "先做哪个", "先搞哪个", "先用哪件", "先用哪个", "先做哪件", "最省事",
                "优先做", "优先级",
                "半小时内", "30分钟", "二十分钟", "20分钟", "15分钟", "分钟内", "只有半小时",
                "算准再决定", "要不要定目标", "定目标", "定个目标", "帮我挑", "给我几个",
                "what can i do", "what can i actually do", "what should i do", "what should we do",
                "what can we do", "what else can we do", "what else can i do", "what next",
                "what to do next", "focus on next", "where should i start", "which route",
                "which one should i start with", "which one should we do", "which one first",
                "easiest to use", "start with", "makes more sense", "next step",
                "next steps", "adventure plan", "plan next", "after clearing", "after raiding",
                "with all this", "all this loot", "do something with", "can we do something",
                "should we explore", "should i explore", "explore that", "explore the ruin", "revisit the ruin",
                "start learning", "learn magic", "start magic", "try magic", "get into magic",
                "more realistic first", "worthwhile", "within half an hour",
                "30 minutes", "minutes to play", "options", "routes", "prioritize",
                "adjust the plan", "adjust my plan", "replan",
                "before i lock in", "pick a goal", "what's next");
    }

    private static boolean hasRecommendationOrPrioritizationAsk(String lower) {
        return OPEN_START.matcher(lower).find() || OPEN_DIRECTION.matcher(lower).find() || containsAny(
                lower,
                "先用哪件", "先用哪个", "先做哪个", "先做哪件", "最省事", "更实在", "先从哪",
                "能干嘛", "能干点什么", "能做啥", "做点什么", "现在能做什么", "我能做什么",
                "推荐", "路线", "方案", "建议", "帮我挑", "给我几个", "接下来",
                "which one should i start with", "which one should we do", "which one first",
                "which route", "where should i start", "what should i use",
                "what should i do", "what can i do", "recommend", "easiest to start", "options", "routes");
    }

    static boolean hasGoalReevalSignal(String lower) {
        return containsAny(
                lower,
                "目标", "原计划", "之前的计划", "旧计划", "原本的计划", "继续原", "还要按原",
                "还能继续", "要调整", "要改吗", "换路线",
                "捡到", "刚拿到", "刚获得", "新拿到", "被拆了", "拆掉了", "丢了", "没了", "损坏",
                "配方改了", "配方被改", "配方被删", "移除了", "数据包改了", "改了配方",
                "拿进背包", "取出来了", "重开箱子", "历史状态", "当前目标", "进度",
                "goal", "replan", "re-evaluate", "old plan", "prior plan", "previous plan",
                "existing plan", "original plan", "current plan", "my plan", "stick to", "stick with",
                "keep going with", "brought back", "still worth", "still make sense", "still doable",
                "update my plan", "adjust the plan", "adjust my plan", "switch plans",
                "picked up", "found a", "removed", "lost",
                "recipe changed", "recipe removed", "datapack", "still valid", "should i continue");
    }

    static Integer extractInlineTimeLimitMinutes(String playerMessage) {
        String clean = sanitize(playerMessage);
        if (clean.isEmpty()) {
            return null;
        }
        String lower = clean.toLowerCase(Locale.ROOT);
        Matcher m = EXPLICIT_TIME_LIMIT_RE.matcher(lower);
        if (m.find()) {
            String digits = m.group(1) != null ? m.group(1) : m.group(2);
            if (digits != null) {
                try {
                    int mins = Integer.parseInt(digits);
                    if (mins >= 1 && mins <= 480) {
                        return mins;
                    }
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            if (m.group(0).contains("半") || m.group(0).contains("half")) {
                return 30;
            }
        }
        if (containsAny(lower, "二十分钟") && !containsAny(lower, "二十分钟前", "二十分钟之前", "二十分钟以前")) {
            return 20;
        }
        if (containsAny(lower, "三十分钟") && !containsAny(lower, "三十分钟前", "三十分钟之前", "三十分钟以前")) {
            return 30;
        }
        if (containsAny(lower, "十五分钟") && !containsAny(lower, "十五分钟前", "十五分钟之前", "十五分钟以前")) {
            return 15;
        }
        if (containsAny(lower, "十分钟") && !containsAny(lower, "十分钟前", "十分钟之前", "十分钟以前")) {
            return 10;
        }
        return null;
    }

    static boolean expressesAntiFactoryPreference(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (containsAny(
                lower,
                "不想建厂", "不要建厂", "不想要工厂", "不要工厂", "不想做工厂", "不想搭工厂",
                "不要搭工厂", "讨厌搭工厂", "讨厌工厂", "讨厌建厂", "拒绝搭工厂", "拒绝建厂",
                "拒绝工厂", "拒绝搭建自动化工厂", "不要自动化工厂", "不想要自动化工厂",
                "不想搞产线", "不想弄复杂产线", "不想折腾复杂产线", "不折腾产线",
                "讨厌流水线", "不要流水线", "不想拉流水线", "拒绝流水线",
                "不想搞工业", "不要工业", "不想要工业", "不搞工业", "不走工业", "反感产线",
                "不想自动化", "不要自动化", "拒绝自动化", "只要探索", "只喜欢探索",
                "偏向探索", "偏向战斗", "偏向补给", "不想铺电网", "不要复杂机器",
                "不用摆机器", "不想摆机器", "不摆机器", "不用机器", "不要机器", "拒绝机器", "不想摆机械",
                "不想做机器", "不想造机器", "不想弄机器",
                "no factory", "no factories", "anti-factory",
                "don't want to build a factory", "dont want to build a factory",
                "don't want to build machines", "dont want to build machines",
                "don't want machines", "dont want machines", "don't want to make machines",
                "hate building factories", "hate factories", "hate factory", "dislike factories",
                "reject factories", "refuse factories", "avoid factory", "avoid factories",
                "avoid complex automation", "avoid automation", "no automation",
                "exploration only", "not into factories", "don't want industry",
                "no heavy industry", "no industrial",
                "zero machines", "no machines", "without machines", "without any machines", "avoid machines",
                "no assembly line", "no assembly lines", "no conveyor", "no conveyors",
                "hate conveyor", "hate assembly line")) {
            return true;
        }
        boolean explicitRefusalCue = containsAny(
                lower,
                "讨厌", "反感", "拒绝", "hate", "dislike", "refuse", "reject", "avoid");
        boolean factoryConcept = containsAny(
                lower,
                "搭工厂", "自动化工厂", "流水线", "厂房", "产线",
                "factory", "factories", "conveyor", "assembly line", "production line", "automated factory");
        return explicitRefusalCue && factoryConcept;
    }

    static String sanitize(String raw) {
        return raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
    }

    static boolean containsAny(String haystack, String... needles) {
        if (haystack == null || haystack.isEmpty()) {
            return false;
        }
        for (String needle : needles) {
            if (needle != null && !needle.isEmpty() && haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
