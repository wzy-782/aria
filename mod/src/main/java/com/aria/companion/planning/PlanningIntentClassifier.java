package com.aria.companion.planning;

import com.aria.companion.protocol.KnowledgeEvidenceBundle;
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
            "(?i)(\\d{1,3})\\s*(?:分钟|分|mins?|minutes?)|半\\s*(?:个)?\\s*小时|half\\s+an?\\s+hour");

    private PlanningIntentClassifier() {}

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

        // Explicit goal lifecycle / confusion / refusal / pause / selection always activates planning.
        if (isPauseIntent(lower)
                || isRejectionIntent(lower)
                || isTeachingOrClarificationRequest(lower)
                || looksLikeSelectionAttempt(clean, lower)) {
            return false;
        }

        // Explicit adventure planning / triage / time-budget / route-comparison triggers planning.
        // Keep pure single-item J3 ITEM_USES lookups (e.g. "铁锭能做什么？" with a matched item and
        // no open-ended/bag/time/equipment planning context) on the J3 passthrough path.
        if (hasOpenPlanningSignal(lower)) {
            boolean pureSingleItemUses = knowledgeBundle != null
                    && "ITEM_USES".equals(knowledgeBundle.queryKind())
                    && !knowledgeBundle.matchedItems().isEmpty()
                    && !containsAny(lower,
                    "现在", "包里", "身上", "手头", "装备", "保命", "地牢", "遗迹", "这些",
                    "接下来", "下一步", "路线", "方案", "建议", "规划", "分钟", "半小时", "最省事", "先用", "先做");
            if (!pureSingleItemUses) {
                return false;
            }
        }

        // Goal status or world-change re-evaluation when player has prior accepted/paused goals.
        if (hasPriorGoals && hasGoalReevalSignal(lower)) {
            return false;
        }

        // Direct J3 / J3.2-T1 factual query kinds pass through untouched.
        if (knowledgeBundle != null && DIRECT_FACTUAL_KINDS.contains(knowledgeBundle.queryKind())) {
            return true;
        }

        // Direct factual phrasing or simple chat/movement commands pass through untouched.
        return true;
    }

    /**
     * Classifies a snapshot turn that has already entered the J4 planning engine.
     */
    static Intent classifySnapshotTurn(
            String playerMessage,
            PlanningSnapshotInput.ExplicitDecisionDelta delta,
            boolean hasActiveProposals,
            boolean hasPriorAcceptedGoals) {
        String clean = sanitize(playerMessage);
        String lower = clean.toLowerCase(Locale.ROOT);

        // 1. Honor explicit structured decision delta when present.
        if (delta != null && delta.hasExplicitAction()) {
            return switch (delta.action()) {
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_SELECT_ROUTE -> Intent.SELECT_GOAL;
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_PAUSE_GOAL -> Intent.PAUSE_GOAL;
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_REJECT_SUGGESTION -> Intent.REJECT_SUGGESTION;
                case PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_ASK_CLARIFICATION -> Intent.ASK_CLARIFICATION;
                default -> classifyFromText(clean, lower, hasActiveProposals, hasPriorAcceptedGoals);
            };
        }

        return classifyFromText(clean, lower, hasActiveProposals, hasPriorAcceptedGoals);
    }

    private static Intent classifyFromText(
            String clean,
            String lower,
            boolean hasActiveProposals,
            boolean hasPriorAcceptedGoals) {
        if (isPauseIntent(lower)) {
            return Intent.PAUSE_GOAL;
        }
        if (isRejectionIntent(lower)) {
            return Intent.REJECT_SUGGESTION;
        }
        if (isTeachingOrClarificationRequest(lower) && !looksLikeSelectionAttempt(clean, lower)) {
            // Turn 1 / initial recommendation ask that also requests plain-language explanation
            // (e.g. "看不懂...说说先用哪件最省事？") proposes routes WITH teaching breakdown instead
            // of forcing CLARIFY_ONLY.
            if (hasRecommendationOrPrioritizationAsk(lower)) {
                return hasPriorAcceptedGoals ? Intent.REPLAN_WITH_GOALS : Intent.OPEN_ADVENTURE_PLANNING;
            }
            return Intent.ASK_CLARIFICATION;
        }
        if (looksLikeSelectionAttempt(clean, lower)) {
            return Intent.SELECT_GOAL;
        }
        if (hasPriorAcceptedGoals && (hasGoalReevalSignal(lower) || hasOpenPlanningSignal(lower))) {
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
        if (intent != Intent.SELECT_GOAL && intent != Intent.PAUSE_GOAL) {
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
        return true;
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
                "换别的建议", "换个建议", "换别的方案", "换个方案",
                "don't want to build a factory", "no factory", "no factories", "don't want industry",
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
        if (isHesitantOrAmbiguousSelection(clean)) {
            // Hesitant mentions like "算准再决定要不要定目标" or "第一个还是第二个" are NOT confirmed selection.
            return false;
        }
        if (containsAny(lower, "定为目标", "就定这个", "锁定这个目标", "就选这个", "选这个方案",
                "lock in option", "set this as my goal", "confirm option")) {
            return true;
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
        return lower.equals("1") || lower.equals("2") || lower.equals("3")
                || lower.equals("一") || lower.equals("二") || lower.equals("三");
    }

    static boolean hasOpenPlanningSignal(String lower) {
        return containsAny(
                lower,
                "刷完地牢", "扫完遗迹", "刷完遗迹", "搜完地牢", "清完地牢", "地牢回来", "遗迹回来",
                "能干嘛", "能干点什么", "能做啥", "做点什么", "能做什么", "可以做什么",
                "做什么装备", "保命装备", "包里能做什么", "身上能做什么", "手头能做什么", "该干嘛",
                "接下来能", "接下来该", "接下来做", "接下来怎么", "该怎么办", "下一步",
                "规划", "重新规划", "调整计划", "怎么调整", "计划怎么", "怎么改计划", "调整路线", "改计划",
                "路线", "方案", "建议", "推荐", "这些东西", "乱七八糟",
                "更实在", "先做哪个", "先搞哪个", "先用哪件", "先用哪个", "先做哪件", "最省事",
                "优先做", "优先级",
                "半小时内", "30分钟", "二十分钟", "20分钟", "15分钟", "分钟内", "只有半小时",
                "算准再决定", "要不要定目标", "定目标", "定个目标", "帮我挑", "给我几个",
                "what can i do", "what can i actually do", "what should i do", "what next",
                "what to do next", "focus on next", "where should i start", "which route",
                "which one", "easiest to use", "start with", "makes more sense", "next step",
                "next steps", "adventure plan", "plan next", "after clearing", "after raiding",
                "with all this", "more realistic first", "worthwhile", "within half an hour",
                "30 minutes", "minutes to play", "options", "routes", "prioritize",
                "adjust the plan", "adjust my plan", "replan",
                "before i lock in", "pick a goal", "what's next");
    }

    private static boolean hasRecommendationOrPrioritizationAsk(String lower) {
        return containsAny(
                lower,
                "先用哪件", "先用哪个", "先做哪个", "先做哪件", "最省事", "更实在", "先从哪",
                "能干嘛", "能干点什么", "能做啥", "做点什么", "现在能做什么", "我能做什么",
                "推荐", "路线", "方案", "建议", "帮我挑", "给我几个", "接下来",
                "which one", "which route", "where should i start", "what should i use",
                "what should i do", "what can i do", "recommend", "easiest to start", "options", "routes");
    }

    static boolean hasGoalReevalSignal(String lower) {
        return containsAny(
                lower,
                "目标", "原计划", "之前的计划", "还能继续", "要调整", "要改吗", "换路线",
                "捡到", "刚拿到", "刚获得", "新拿到", "被拆了", "拆掉了", "丢了", "没了", "损坏",
                "配方改了", "配方被改", "配方被删", "移除了", "数据包改了", "改了配方",
                "拿进背包", "取出来了", "重开箱子", "历史状态", "当前目标", "进度",
                "goal", "replan", "re-evaluate", "picked up", "found a", "removed", "lost",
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
            if (m.group(1) != null) {
                try {
                    int mins = Integer.parseInt(m.group(1));
                    if (mins >= 1 && mins <= 480) {
                        return mins;
                    }
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            if (lower.contains("半") || lower.contains("half")) {
                return 30;
            }
        }
        if (containsAny(lower, "二十分钟")) {
            return 20;
        }
        if (containsAny(lower, "三十分钟")) {
            return 30;
        }
        if (containsAny(lower, "十五分钟")) {
            return 15;
        }
        if (containsAny(lower, "十分钟")) {
            return 10;
        }
        return null;
    }

    static boolean expressesAntiFactoryPreference(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return containsAny(
                lower,
                "不想建厂", "不要建厂", "不想要工厂", "不要工厂", "不想做工厂", "不想搞产线",
                "不想弄复杂产线", "不想折腾复杂产线", "不折腾产线", "不想搞工业", "不要工业",
                "不想要工业", "不搞工业", "不走工业", "反感产线", "不想自动化", "只要探索",
                "只喜欢探索", "偏向探索", "偏向战斗", "偏向补给", "不想铺电网", "不要复杂机器",
                "no factory", "no factories", "anti-factory", "don't want to build a factory",
                "avoid factory", "avoid complex automation", "exploration only", "not into factories",
                "don't want industry", "no heavy industry", "no industrial");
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
