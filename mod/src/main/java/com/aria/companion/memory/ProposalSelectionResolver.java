package com.aria.companion.memory;

import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningMemoryPort.SelectionResolution;
import com.aria.companion.protocol.SessionProposalState;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict, deterministic resolver that binds player replies and explicit route IDs solely against
 * the active session's {@link SessionProposalState#displayedRoutes()}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Returns {@link SelectionResolution#noActiveProposals()} whenever no valid active proposals
 *       exist for the current session.</li>
 *   <li>Rejects hesitant, non-committal, negated, interrogative, or multi-option replies as
 *       {@link SelectionResolution#ambiguous(String)} (never guessing a selection).</li>
 *   <li>Binds Chinese and English ordinals strictly to the exact displayed order {@code [1..N]},
 *       returning {@link SelectionResolution#outOfRange(int, int)} when out of bounds.</li>
 * </ul>
 */
public final class ProposalSelectionResolver {
    private static final List<String> ZH_HESITATION_MARKERS = List.of(
            "再看看",
            "先看看",
            "再想想",
            "先想想",
            "我想想",
            "考虑一下",
            "再考虑",
            "先考虑",
            "不确定",
            "拿不准",
            "说不准",
            "不知道",
            "都行",
            "都可以",
            "哪个都行",
            "哪个都可以",
            "随便",
            "无所谓",
            "算准再决定",
            "想好再决定",
            "回头再决定",
            "晚点再决定",
            "先不决定",
            "暂不决定",
            "先不定",
            "还没决定",
            "没决定",
            "先算了",
            "算了",
            "犹豫",
            "纠结",
            "待定",
            "观望",
            "再说吧",
            "回头再说",
            "等等再说",
            "先不选",
            "暂不选");

    private static final Pattern EN_HESITATION_RE = Pattern.compile(
            "\\b(?:not\\s+sure|unsure|undecided|maybe|either|whichever|any\\s+of\\s+them|"
                    + "let\\s+me\\s+think|think\\s+about\\s+it|decide\\s+later|not\\s+yet|"
                    + "don't\\s+know|dont\\s+know|idk|hard\\s+to\\s+say|i'll\\s+see|ill\\s+see|"
                    + "wait\\s+and\\s+see|no\\s+idea)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final List<String> ZH_MULTI_CHOICE_OR_COMPARE = List.of(
            "或者", "哪个好", "哪个更", "对比", "比较一下", "区别");

    private static final Pattern ZH_HAISHI_DECISIVE_PREFIX_RE = Pattern.compile(
            "^(?:(?:那|好的|好吧|好|行吧|行|嗯|其实)[，,\\s]*)?(?:我|我们|咱们)?还是"
                    + "(?:先|就|直接|优先|决定|确定){0,2}"
                    + "(?:选|选择|挑|走|做|定|就|要|去|探索|调查|查看|研究|尝试|试试|搞|弄|合成|制作|搭建|升级|推进|继续|采纳|采用|执行|那个|这个|那条|这条|第|[0-9一二两三四五六七八九十])"
                    + "(?!.*还是)");

    private static final Pattern EN_MULTI_CHOICE_OR_COMPARE_RE = Pattern.compile(
            "\\b(?:or|between|vs\\.?|versus|compare|which\\s+one)\\b", Pattern.CASE_INSENSITIVE);

    private static final List<String> ZH_NEGATION_MARKERS = List.of(
            "不要选",
            "不选",
            "别选",
            "不想选",
            "不想走",
            "不想做",
            "不做",
            "别做",
            "不要做",
            "不去",
            "别去",
            "不想去",
            "不要去",
            "取消",
            "放弃",
            "都不选",
            "都不要",
            "不要第",
            "不要方案",
            "不要路线",
            "不要选项",
            "排除第",
            "除了第",
            "别走第",
            "不是第",
            "不走第");

    private static final Pattern EN_NEGATION_RE = Pattern.compile(
            "\\b(?:don't|dont|do\\s+not|not|never|skip|exclude|reject)\\s+"
                    + "(?:(?:want|pick|choose|select|take|do)\\s+)?"
                    + "(?:the\\s+)?"
                    + "(?:first|second|third|fourth|fifth|1st|2nd|3rd|4th|5th|"
                    + "option|route|plan|choice|path|#?[0-9]+)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EN_CANCEL_OR_VERB_NEGATION_RE = Pattern.compile(
            "\\b(?:cancel|abandon|forget\\s+it|never\\s+mind|nevermind)\\b|"
                    + "\\b(?:don't|dont|do\\s+not|won't|wont|will\\s+not|stop)\\s+"
                    + "(?:want(?:\\s+to)?|do|go|pick|choose|select|take|make|craft|build|explore|investigate|try|bother)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final List<String> ZH_INQUIRY_MARKERS = List.of(
            "怎么样",
            "好不好",
            "好吗",
            "行不行",
            "行吗",
            "可以吗",
            "合适吗",
            "靠谱吗",
            "是什么",
            "干嘛的",
            "做什么的",
            "需要什么",
            "缺什么",
            "有什么",
            "怎么弄",
            "怎么做",
            "怎么去",
            "怎么找",
            "怎么打",
            "好呢",
            "如何",
            "说说第",
            "讲讲第",
            "介绍一下",
            "了解一下",
            "解释一下");

    private static final Pattern EN_INQUIRY_RE = Pattern.compile(
            "\\b(?:what\\s+is|what\\s+about|how\\s+about|tell\\s+me\\s+about|explain|should\\s+i)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern PURE_INT_RE = Pattern.compile("^([0-9]+)$");
    private static final Pattern PURE_ZH_NUM_RE = Pattern.compile("^([零〇一二两三四五六七八九十])$");

    private static final Pattern ZH_DI_ORDINAL_RE = Pattern.compile(
            "第\\s*([0-9]+|[一二两三四五六七八九十])\\s*(?:个|条|项|种|号|路线|方案|选项|选择|目标|步)?");

    private static final Pattern ZH_LABEL_ORDINAL_RE = Pattern.compile(
            "(?:方案|路线|选项|目标|候选|建议|计划)\\s*#?\\s*([0-9]+|[一二两三四五六七八九十])");

    private static final Pattern ZH_HAO_ORDINAL_RE = Pattern.compile(
            "([0-9]+|[一二两三四五六七八九十])\\s*号(?:方案|路线|选项|目标)?");

    private static final Pattern ZH_VERB_ORDINAL_RE = Pattern.compile(
            "(?:选|选择|挑|走|做|定|就|要|采用|决定|确定|先做|先走|先选)\\s*"
                    + "(?:(?:第\\s*([0-9]+|[一二两三四五六七八九十])(?:\\s*(?:个|条|项|种|号))?)|"
                    + "(?:([0-9]+|[一二两三四五六七八九十])\\s*号)|"
                    + "([0-9]+|[一二三四五六七八九十]))"
                    + "(?=$|[\\s,，。!！;；、吧啦呀嘛咯呢啊了]|好了|好吧|好的|就行|得了|路线|方案|选项|目标)");

    private static final Pattern ZH_TRAIL_PARTICLE_ORDINAL_RE = Pattern.compile(
            "(?:^|[\\s,，。!！;；、那好嗯行就])\\s*([0-9]+|[一二三四五六七八九十])\\s*(?:吧|好了|就行|得了)(?=$|[\\s,，。!！;；、])");

    private static final Pattern EN_LABELED_ORDINAL_RE = Pattern.compile(
            "\\b(?:option|route|plan|choice|path|goal|candidate|number|no\\.?)\\s*#?\\s*"
                    + "([0-9]+|one|two|three|four|five|six|seven|eight|nine|ten|"
                    + "first|second|third|fourth|fifth|1st|2nd|3rd|4th|5th)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EN_HASH_ORDINAL_RE = Pattern.compile("(?<![a-z0-9_])#([0-9]+)\\b");

    private static final Pattern EN_WORD_ORDINAL_RE = Pattern.compile(
            "\\b(first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|"
                    + "1st|2nd|3rd|4th|5th|6th|7th|8th|9th|10th)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EN_TIME_IDIOM_SECOND_RE = Pattern.compile(
            "\\b(?:wait|hold\\s+on|give\\s+me|just|for|in|after|one)\\s+(?:a\\s+)?second\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EN_FIRST_IDIOM_RE = Pattern.compile(
            "\\b(?:at\\s+first|first\\s+time|first\\s+of\\s+all)\\b|(?<=\\bone\\s)first\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EN_VERB_NUM_RE = Pattern.compile(
            "\\b(?:pick|choose|select|take|want|do|go\\s+with|let's\\s+do|lets\\s+do)\\s+(?:the\\s+)?"
                    + "([0-9]+)\\b"
                    + "(?!\\s*(?:minutes?|mins?|seconds?|secs?|hours?|hrs?|iron|ingots?|blocks?|chests?|items?|times?|days?))",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SELECTION_PREFIX_STRIP_RE = Pattern.compile(
            "^(?:(?:我|我们|咱们|那|好的|好吧|好|行吧|行|嗯|其实|先|就|还是|决定|确定|那就|我就|我想|我要|我选|"
                    + "选|选择|挑|走|做|定|去|采纳|采用|优先|直接|那个|这个|那条|这条|那座|这座|那处|这处|一下)[，,\\s]*)+|"
                    + "^(?:(?:ok(?:ay)?|alright|sure|well|then|i\\s+will|i'll|ill|let's|lets|"
                    + "i\\s+want\\s+to|i\\s+want|i'd\\s+like\\s+to|pick|choose|select|go\\s+with|go\\s+to|go|do|try|take|start\\s+with)"
                    + "(?:\\s+(?:the|that|this))?[,\\s]+)+",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SELECTION_SUFFIX_STRIP_RE = Pattern.compile(
            "(?:[，,\\s]*(?:那个|这个|那条|这条|那座|这座|路线|方案|选项|目标|计划|吧|好了|好吧|好的|就行|得了|了|啦|呀|啊|呢|呗))+$|"
                    + "(?:[,\\s]+(?:route|plan|option|choice|goal|path|one|instead|please))+$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern ZH_DECISIVE_SELECTION_INTENT_RE = Pattern.compile(
            "^(?:(?:那|好的|好吧|好|行吧|行|嗯|其实)[，,\\s]*)?"
                    + "(?:我|我们|咱们)?(?:还是|决定|确定|那就|我就|先|就|选|选择|挑|定|采纳|采用|"
                    + "我想(?:选|做|去|走|探索|调查|试试|先)|我要(?:选|做|去|走|探索|调查|试试|先))"
                    + "|(?:吧|好了|就行|得了)$");

    private static final Pattern EN_DECISIVE_SELECTION_INTENT_RE = Pattern.compile(
            "^(?:(?:ok(?:ay)?|alright|sure|well|then)[,\\s]+)?"
                    + "(?:i\\s+will|i'll|ill|let's|lets|i\\s+want\\s+to|i'd\\s+like\\s+to|"
                    + "pick|choose|select|go\\s+with|go\\s+to|do|explore|investigate|try|take|start\\s+with)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TOPIC_FILLER_SPLIT_RE = Pattern.compile(
            "(?:那个|这个|那条|这条|那座|这座|那处|这处|一下|一个|的|了|把|去|先|再|[\\s,，。.!！;；、/\\-+]+)");

    private static final Pattern CJK_RUN_RE = Pattern.compile("[\\u4e00-\\u9fff]{2,}");
    private static final Pattern ASCII_WORD_RE = Pattern.compile("[a-z0-9_-]{3,}");

    private static final Set<String> ZH_TOPIC_STOPWORDS = Set.of(
            "一个", "这个", "那个", "这条", "那条", "这种", "那种", "这些", "那些",
            "路线", "方案", "选项", "选择", "目标", "计划", "建议", "候选", "东西", "地方",
            "一下", "一点", "一些", "现在", "今天", "今晚", "这里", "那里", "以前", "先前", "之前",
            "发现", "制作", "合成", "搭建", "探索", "调查", "查看", "研究", "准备", "开始", "继续",
            "完成", "进行", "使用", "通过", "可以", "应该", "需要", "想要", "还是", "或者", "然后",
            "接着", "比较", "优先", "直接", "安全", "简单", "快速", "基础", "高级", "附近", "周围",
            "当前", "目前", "手里", "手头", "背包", "箱子", "试试", "尝试");

    private static final Set<String> EN_TOPIC_STOPWORDS = Set.of(
            "the", "that", "this", "these", "those", "one", "some", "any",
            "route", "plan", "option", "choice", "goal", "path", "idea", "suggestion",
            "lets", "let", "will", "want", "like", "with", "into", "from", "then", "first",
            "next", "now", "just", "instead", "please", "try", "take", "pick", "choose",
            "select", "make", "craft", "build", "explore", "investigate", "check", "out",
            "start", "work", "keep", "going", "ahead", "found", "previously", "discovered");

    private static final Pattern EDGE_PUNCT_RE = Pattern.compile("^[\\s\"'“”‘’《》【】()（）,，。.!！;；~～]+|[\\s\"'“”‘’《》【】()（）,，。.!！;；~～]+$");

    private ProposalSelectionResolver() {}

    public static SelectionResolution resolve(
            SessionProposalState activeProposals,
            String playerMessage,
            String explicitRouteIdOrNull) {
        if (activeProposals == null || activeProposals.displayedRoutes().isEmpty()) {
            return SelectionResolution.noActiveProposals();
        }
        List<PlannedRouteCandidate> routes = activeProposals.displayedRoutes();
        String normalizedMsg = normalizeText(playerMessage);
        String explicitId = normalizeRouteId(explicitRouteIdOrNull);

        if (!normalizedMsg.isEmpty()) {
            String ambiguityReason = detectAmbiguityOrNonSelection(normalizedMsg);
            if (ambiguityReason != null) {
                return SelectionResolution.ambiguous(ambiguityReason);
            }
        }

        // Extract ordinals from message (if any).
        Set<Integer> ordinals = normalizedMsg.isEmpty() ? Set.of() : extractOrdinals(normalizedMsg);
        if (ordinals.size() > 1) {
            return SelectionResolution.ambiguous("multiple_ordinals_mentioned");
        }

        // Explicit route ID path (checked for consistency if ordinal is also present).
        if (!explicitId.isEmpty()) {
            PlannedRouteCandidate matchedById = findByRouteId(routes, explicitId);
            if (matchedById == null) {
                return SelectionResolution.ambiguous("explicit_route_id_not_in_active_proposals");
            }
            if (ordinals.size() == 1) {
                int ord = ordinals.iterator().next();
                if (ord < 1 || ord > routes.size()) {
                    return SelectionResolution.outOfRange(ord, routes.size());
                }
                PlannedRouteCandidate byOrd = routes.get(ord - 1);
                if (!byOrd.routeId().equalsIgnoreCase(matchedById.routeId())) {
                    return SelectionResolution.ambiguous("conflicting_explicit_route_and_ordinal");
                }
            }
            return SelectionResolution.matched(matchedById, matchedById.displayOrdinal());
        }

        if (normalizedMsg.isEmpty()) {
            return SelectionResolution.ambiguous("empty_selection_message");
        }

        // Ordinal selection path bound strictly to displayedRoutes order [1..N].
        if (ordinals.size() == 1) {
            int ord = ordinals.iterator().next();
            if (ord < 1 || ord > routes.size()) {
                return SelectionResolution.outOfRange(ord, routes.size());
            }
            PlannedRouteCandidate matched = routes.get(ord - 1);
            return SelectionResolution.matched(matched, ord);
        }

        // Exact routeId mention in message or unambiguous route title match.
        List<PlannedRouteCandidate> routeIdMatches = new ArrayList<>();
        String loweredMsg = normalizedMsg.toLowerCase(Locale.ROOT);
        for (PlannedRouteCandidate route : routes) {
            String rid = route.routeId().toLowerCase(Locale.ROOT);
            if (!rid.isEmpty() && !"route-unnamed".equals(rid) && containsTokenBoundary(loweredMsg, rid)) {
                routeIdMatches.add(route);
            }
        }
        if (routeIdMatches.size() == 1) {
            PlannedRouteCandidate matched = routeIdMatches.get(0);
            return SelectionResolution.matched(matched, matched.displayOrdinal());
        }
        if (routeIdMatches.size() > 1) {
            return SelectionResolution.ambiguous("multiple_route_ids_matched");
        }

        // Unambiguous route title match.
        String strippedNoEdge = stripEdgePunct(normalizedMsg);
        String strippedCore = stripSelectionFraming(strippedNoEdge);
        List<PlannedRouteCandidate> titleMatches = new ArrayList<>();
        String coreLower = strippedCore.toLowerCase(Locale.ROOT);
        boolean usableCore = !coreLower.isEmpty() && !isGenericStopToken(coreLower);
        for (PlannedRouteCandidate route : routes) {
            String normTitle = stripEdgePunct(normalizeText(route.title())).toLowerCase(Locale.ROOT);
            if (normTitle.length() < 2) {
                continue;
            }
            if (loweredMsg.equals(normTitle)
                    || loweredMsg.contains(normTitle)
                    || (usableCore && (normTitle.equals(coreLower) || titleContainsTerm(normTitle, coreLower)))) {
                titleMatches.add(route);
            }
        }
        if (titleMatches.size() == 1) {
            PlannedRouteCandidate matched = titleMatches.get(0);
            return SelectionResolution.matched(matched, matched.displayOrdinal());
        }
        if (titleMatches.size() > 1) {
            return SelectionResolution.ambiguous("multiple_route_titles_matched");
        }

        // Unique keyword/topic match on novel route titles when the player gives a decisive selection phrase.
        if (hasDecisiveSelectionIntent(strippedNoEdge)) {
            SelectionResolution topicRes = resolveUniqueTopicMatch(routes, strippedCore.isEmpty() ? strippedNoEdge : strippedCore);
            if (topicRes != null) {
                return topicRes;
            }
        }

        return SelectionResolution.ambiguous("no_matching_proposal_selection");
    }

    private static String detectAmbiguityOrNonSelection(String normalizedMsg) {
        if (normalizedMsg.contains("?") || normalizedMsg.contains("？")) {
            return "question_not_selection";
        }
        for (String marker : ZH_HESITATION_MARKERS) {
            if (normalizedMsg.contains(marker)) {
                return "hesitant_or_non_committal";
            }
        }
        if (EN_HESITATION_RE.matcher(normalizedMsg).find()) {
            return "hesitant_or_non_committal";
        }
        if (normalizedMsg.contains("还是") && !ZH_HAISHI_DECISIVE_PREFIX_RE.matcher(normalizedMsg).find()) {
            return "multi_option_or_comparison";
        }
        for (String marker : ZH_MULTI_CHOICE_OR_COMPARE) {
            if (normalizedMsg.contains(marker)) {
                return "multi_option_or_comparison";
            }
        }
        if (EN_MULTI_CHOICE_OR_COMPARE_RE.matcher(normalizedMsg).find()) {
            return "multi_option_or_comparison";
        }
        for (String marker : ZH_NEGATION_MARKERS) {
            if (normalizedMsg.contains(marker)) {
                return "negated_selection";
            }
        }
        if (EN_NEGATION_RE.matcher(normalizedMsg).find()
                || EN_CANCEL_OR_VERB_NEGATION_RE.matcher(normalizedMsg).find()) {
            return "negated_selection";
        }
        for (String marker : ZH_INQUIRY_MARKERS) {
            if (normalizedMsg.contains(marker)) {
                return "question_not_selection";
            }
        }
        if (EN_INQUIRY_RE.matcher(normalizedMsg).find()) {
            return "question_not_selection";
        }
        return null;
    }

    private static Set<Integer> extractOrdinals(String normalizedMsg) {
        Set<Integer> found = new LinkedHashSet<>();
        String stripped = stripEdgePunct(normalizedMsg);

        Matcher pureInt = PURE_INT_RE.matcher(stripped);
        if (pureInt.matches()) {
            Integer parsed = parseNumberToken(pureInt.group(1));
            if (parsed != null) {
                found.add(parsed);
            }
            return found;
        }
        Matcher pureZh = PURE_ZH_NUM_RE.matcher(stripped);
        if (pureZh.matches()) {
            Integer parsed = parseNumberToken(pureZh.group(1));
            if (parsed != null) {
                found.add(parsed);
            }
            return found;
        }

        collectGroup1(ZH_DI_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(ZH_LABEL_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(ZH_HAO_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(ZH_VERB_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(ZH_TRAIL_PARTICLE_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(EN_LABELED_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(EN_HASH_ORDINAL_RE, normalizedMsg, found);
        collectGroup1(EN_VERB_NUM_RE, normalizedMsg, found);

        String idiomSanitized = EN_TIME_IDIOM_SECOND_RE.matcher(normalizedMsg).replaceAll(" ");
        idiomSanitized = EN_FIRST_IDIOM_RE.matcher(idiomSanitized).replaceAll(" ");
        collectGroup1(EN_WORD_ORDINAL_RE, idiomSanitized, found);

        return found;
    }

    private static void collectGroup1(Pattern pattern, String input, Set<Integer> target) {
        Matcher matcher = pattern.matcher(input);
        while (matcher.find()) {
            for (int g = 1; g <= matcher.groupCount(); g++) {
                String token = matcher.group(g);
                if (token != null) {
                    Integer val = parseNumberToken(token);
                    if (val != null) {
                        target.add(val);
                    }
                    break;
                }
            }
        }
    }

    private static Integer parseNumberToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "0", "零", "〇" -> 0;
            case "1", "一", "one", "first", "1st" -> 1;
            case "2", "二", "两", "two", "second", "2nd" -> 2;
            case "3", "三", "three", "third", "3rd" -> 3;
            case "4", "四", "four", "fourth", "4th" -> 4;
            case "5", "五", "five", "fifth", "5th" -> 5;
            case "6", "六", "six", "sixth", "6th" -> 6;
            case "7", "七", "seven", "seventh", "7th" -> 7;
            case "8", "八", "eight", "eighth", "8th" -> 8;
            case "9", "九", "nine", "ninth", "9th" -> 9;
            case "10", "十", "ten", "tenth", "10th" -> 10;
            default -> {
                try {
                    yield Integer.parseInt(norm);
                } catch (NumberFormatException ex) {
                    yield null;
                }
            }
        };
    }

    private static PlannedRouteCandidate findByRouteId(List<PlannedRouteCandidate> routes, String routeId) {
        for (PlannedRouteCandidate route : routes) {
            if (route.routeId().equalsIgnoreCase(routeId)) {
                return route;
            }
        }
        return null;
    }

    private static boolean containsTokenBoundary(String text, String token) {
        int idx = text.indexOf(token);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !isAsciiIdentifierChar(text.charAt(idx - 1));
            int end = idx + token.length();
            boolean rightOk = end == text.length() || !isAsciiIdentifierChar(text.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            idx = text.indexOf(token, idx + 1);
        }
        return false;
    }

    private static boolean isAsciiIdentifierChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
    }

    private static String normalizeRouteId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '０' && c <= '９') {
                sb.append((char) ('0' + (c - '０')));
            } else if (c >= 'Ａ' && c <= 'Ｚ') {
                sb.append((char) ('A' + (c - 'Ａ')));
            } else if (c >= 'ａ' && c <= 'ｚ') {
                sb.append((char) ('a' + (c - 'ａ')));
            } else if (c == '　') {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private static String stripSelectionFraming(String strippedNoEdge) {
        if (strippedNoEdge == null || strippedNoEdge.isEmpty()) {
            return "";
        }
        String withoutPrefix = SELECTION_PREFIX_STRIP_RE.matcher(strippedNoEdge).replaceFirst("");
        String withoutSuffix = SELECTION_SUFFIX_STRIP_RE.matcher(stripEdgePunct(withoutPrefix)).replaceFirst("");
        return stripEdgePunct(withoutSuffix);
    }

    private static boolean hasDecisiveSelectionIntent(String strippedNoEdge) {
        if (strippedNoEdge == null || strippedNoEdge.isEmpty()) {
            return false;
        }
        return ZH_DECISIVE_SELECTION_INTENT_RE.matcher(strippedNoEdge).find()
                || EN_DECISIVE_SELECTION_INTENT_RE.matcher(strippedNoEdge).find();
    }

    private static SelectionResolution resolveUniqueTopicMatch(
            List<PlannedRouteCandidate> routes, String candidateText) {
        if (candidateText == null || candidateText.isBlank()) {
            return null;
        }
        String lower = candidateText.toLowerCase(Locale.ROOT);
        Set<String> fullTokens = new LinkedHashSet<>();
        Set<String> cjkSubTokens = new LinkedHashSet<>();

        for (String segment : TOPIC_FILLER_SPLIT_RE.split(lower)) {
            if (segment == null || segment.isBlank()) {
                continue;
            }
            Matcher cjkMatcher = CJK_RUN_RE.matcher(segment);
            while (cjkMatcher.find()) {
                String run = cjkMatcher.group();
                if (!ZH_TOPIC_STOPWORDS.contains(run)) {
                    fullTokens.add(run);
                }
                if (run.length() >= 3) {
                    for (int i = 0; i <= run.length() - 2; i++) {
                        String sub = run.substring(i, i + 2);
                        if (!ZH_TOPIC_STOPWORDS.contains(sub)) {
                            cjkSubTokens.add(sub);
                        }
                    }
                }
            }
            Matcher asciiMatcher = ASCII_WORD_RE.matcher(segment);
            while (asciiMatcher.find()) {
                String word = asciiMatcher.group();
                if (!EN_TOPIC_STOPWORDS.contains(word)) {
                    fullTokens.add(word);
                }
            }
        }

        if (!fullTokens.isEmpty()) {
            List<PlannedRouteCandidate> fullMatches = matchRoutesByAnyToken(routes, fullTokens);
            if (fullMatches.size() == 1) {
                PlannedRouteCandidate matched = fullMatches.get(0);
                return SelectionResolution.matched(matched, matched.displayOrdinal());
            }
            if (fullMatches.size() > 1) {
                return SelectionResolution.ambiguous("multiple_route_topics_matched");
            }
        }

        if (!cjkSubTokens.isEmpty()) {
            List<PlannedRouteCandidate> subMatches = matchRoutesByAnyToken(routes, cjkSubTokens);
            if (subMatches.size() == 1) {
                PlannedRouteCandidate matched = subMatches.get(0);
                return SelectionResolution.matched(matched, matched.displayOrdinal());
            }
            if (subMatches.size() > 1) {
                return SelectionResolution.ambiguous("multiple_route_topics_matched");
            }
        }

        return null;
    }

    private static List<PlannedRouteCandidate> matchRoutesByAnyToken(
            List<PlannedRouteCandidate> routes, Set<String> tokens) {
        List<PlannedRouteCandidate> matched = new ArrayList<>();
        for (PlannedRouteCandidate route : routes) {
            String normTitle = stripEdgePunct(normalizeText(route.title())).toLowerCase(Locale.ROOT);
            if (normTitle.length() < 2) {
                continue;
            }
            for (String token : tokens) {
                if (titleContainsTerm(normTitle, token)) {
                    matched.add(route);
                    break;
                }
            }
        }
        return matched;
    }

    private static boolean titleContainsTerm(String normTitle, String term) {
        if (term == null || term.length() < 2) {
            return false;
        }
        if (isAsciiOnly(term)) {
            return term.length() >= 3 && containsTokenBoundary(normTitle, term);
        }
        return normTitle.contains(term);
    }

    private static boolean isGenericStopToken(String token) {
        return ZH_TOPIC_STOPWORDS.contains(token) || EN_TOPIC_STOPWORDS.contains(token);
    }

    private static boolean isAsciiOnly(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    private static String stripEdgePunct(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        return EDGE_PUNCT_RE.matcher(s).replaceAll("").trim();
    }
}
