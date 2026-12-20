package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Shared action validation boundary matching backend/aria/shared/schemas.py.
 * Rejects unknown actions and prevents discussion text from triggering movement.
 */
public final class ActionAllowlist {
    private static final Pattern EXACT_FREEZE_STAY_PATTERN =
            Pattern.compile("^\\s*别动\\s*[!！。.]?\\s*$");

    private static final List<Pattern> EXPLICIT_FOLLOW_PATTERNS = List.of(
            Pattern.compile(
                    "^\\s*(跟我来|跟我走|跟着我|过来跟我走|follow\\s+me|come\\s+with\\s+me)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile(
                    "^\\s*(现在|立刻|马上)(跟我来|跟我走|跟着我)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE)
    );

    private static final List<Pattern> EXPLICIT_STAY_PATTERNS = List.of(
            Pattern.compile(
                    "^\\s*(在这里等我|在这等我|留在这里|待在这里|别动|站这里|stay\\s+here|wait\\s+here)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile(
                    "^\\s*(先|就)(在这里等我|在这等我|留在这里|待在这里)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE)
    );

    private static final List<String> DISCUSSION_MARKERS = List.of(
            "要不要", "是不是", "还是", "如果", "讨论", "觉得", "应该",
            "行不行", "好不好", "吗", "？", "?", "should ", "what if", "would "
    );

    private static final List<String> CHINESE_NEGATION_MARKERS = List.of(
            "不要", "别", "不用", "不需要", "不必", "不许", "不准", "不能", "不想",
            "不再", "停止", "取消", "勿"
    );

    private static final Pattern ENGLISH_NEGATION_PATTERN = Pattern.compile(
            "(^|\\b)(don['’]?t|do\\s+not|stop|never|cancel|no\\s+longer|not)(\\b|$)",
            Pattern.CASE_INSENSITIVE);

    // Additional patterns used strictly by hasExplicitMovementIntent (never by detectDirectLocalCommand).
    private static final Pattern EXTRA_DISCUSSION_PATTERN = Pattern.compile(
            "假如|假设|倘若|万一|是否|能不能|会不会|可不可以|难道|(?<![主只重首])要是"
                    + "|\\b(?:if|whether|should|would|could|shall|suppose|imagine)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_POLITE_TAG_PATTERN =
            Pattern.compile("(?:[,，]\\s*|(?<![不\\s])\\s*)(?:好吗|行吗|可以吗|好不好)[？?]?$");
    private static final Pattern SENTENCE_SPLIT_PATTERN =
            Pattern.compile("[。；;！!\\n\\r]+|\\.(?!\\d)");
    private static final Pattern CLAUSE_SPLIT_PATTERN =
            Pattern.compile("[，,、~～]+");
    private static final Pattern WHITESPACE_RUN_PATTERN = Pattern.compile("\\s+");
    private static final String REPORTING_VERB =
            "(?:说(?:了|过|道)?|写着|写道|提到|提及|问(?:道)?|讲|喊(?:道)?|意思是|原话是|告诉[我你]"
                    + "|\\b(?:said|says|say|wrote|asked|reads|means|mentioned|told\\s+(?:me|you))\\b)";
    private static final Pattern REPORTING_CLAUSE_END_PATTERN =
            Pattern.compile(REPORTING_VERB + "$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REPORTING_COLON_PATTERN =
            Pattern.compile(REPORTING_VERB + "\\s*[:：]", Pattern.CASE_INSENSITIVE);

    private static final String ZH_COMPANION_NAME = "(?:艾莉娅|艾姆柏|莉拉|aria|ember|lyra)";
    private static final String ZH_DISCOURSE_LEAD = "(?:好的|好|行|嗯|哦|那就|那|请|麻烦|拜托|嘿|喂|诶|哎)";
    private static final String ZH_ADDRESSEE = "(?:" + ZH_COMPANION_NAME + "|你|您)";
    private static final String ZH_CMD_ADV =
            "(?:先|就|也|继续|赶紧|赶快|快点|快|现在|立刻|马上|暂时|乖乖|老实|直接)";
    private static final String ZH_CMD_PREFIX =
            "^(?>" + ZH_DISCOURSE_LEAD + "\\s*){0,2}"
                    + "(?>" + ZH_ADDRESSEE + "\\s*){0,2}"
                    + "(?:请|麻烦)?"
                    + "(?>" + ZH_CMD_ADV + "){0,3}";
    private static final String ZH_STAY_PLACE =
            "(?:这里|这儿|这|那里|那儿|家里|家|原地|就地|门口|外面|里面|洞口|楼下|楼上|屋里|营地|基地|树下|上面|下面|船上|岸边|路边|旁边|附近)";
    private static final String ZH_STAY_DURATION =
            "(?:一下|一会儿|一会|会儿|一阵子|一阵|片刻|几分钟|回来)?";
    private static final String ZH_FREEZE_CORE = "(?:别|不要)(?:乱)?(?:动|走开|走)";
    private static final String ZH_TAIL = "(?:了|啦|啊|呀|吧|哦|哈|嘛|呗|咯|谢谢){0,2}";

    private static final String ZH_STAY_CORE =
            "(?:在" + ZH_STAY_PLACE
                    + "(?:待着|待命|待|留着|留守|留|站着|站好|站|等着|等我|等|停着|停|歇一歇|歇着|歇|休息|守着)"
                    + ZH_STAY_DURATION
                    + "|(?:留|待|站|停|歇)在?" + ZH_STAY_PLACE + "(?:待着|待命|等着|等我|守着)?" + ZH_STAY_DURATION
                    + "|(?:原地|就地)(?:待命|等待|等候|等着|等我|停留|待着|站着|站好|留守|歇一歇|歇着|歇)"
                    + ZH_STAY_DURATION
                    + "|停(?:下来|下|住|一下|一停|一会儿|一会|会儿)"
                    + "|留(?:下来|下)(?:等我)?" + ZH_STAY_DURATION
                    + "|(?:保持|进入)?待命)";

    private static final Pattern ZH_POSITIVE_STAY_PATTERN = Pattern.compile(
            ZH_CMD_PREFIX + "(?:"
                    + ZH_STAY_CORE + "(?:(?:先|就)?" + ZH_FREEZE_CORE + ")?"
                    + "|(?:在" + ZH_STAY_PLACE + "|原地|就地|站着|待着|坐着)?(?:先|就)?" + ZH_FREEZE_CORE
                    + ")" + ZH_TAIL + "$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern ZH_YOU_WAIT_STAY_PATTERN = Pattern.compile(
            "^(?>" + ZH_DISCOURSE_LEAD + "\\s*){0,2}"
                    + "(?>" + ZH_ADDRESSEE + "\\s*){1,2}"
                    + "(?:请|麻烦)?"
                    + "(?>" + ZH_CMD_ADV + "){0,3}"
                    + "等(?:着)?我" + ZH_STAY_DURATION + ZH_TAIL + "$",
            Pattern.CASE_INSENSITIVE);

    private static final String ZH_NEG_FOLLOW_VERB =
            "(?:跟(?:着|紧|上|随)(?:我|来)?|跟我(?:一起)?(?:来|走(?![散丢]))|跟(?:过来|过去|上来|来|走(?![散丢])|了)"
                    + "|过来(?:跟我走(?![散丢])|跟着我|一起走(?![散丢])))";
    private static final Pattern ZH_NEGATED_FOLLOW_CMD_PATTERN = Pattern.compile(
            ZH_CMD_PREFIX
                    + "(?:不要|不用|不需要|不必|不许|不准|不再|别|停止|暂停|取消|勿)"
                    + "(?>先|再|就|继续|一直|现在|立刻|马上|赶紧|赶快|直接){0,2}"
                    + "(?:" + ZH_NEG_FOLLOW_VERB + "|跟)" + ZH_TAIL + "$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ZH_NEGATED_FOLLOW_VETO_PATTERN = Pattern.compile(
            "(?:不要|不用|不需要|不必|不许|不准|不能|不想|不再|别|停止|暂停|取消|勿)"
                    + "(?>让|叫|你|先|再|就|继续|一直|现在|立刻|马上|赶紧|赶快|直接){0,3}"
                    + ZH_NEG_FOLLOW_VERB);

    private static final String ZH_NEGATED_STAY_BODY =
            "(?:不要|不用|不需要|不必|不许|不准|不能|不想|不再|别|停止|暂停|取消|勿)"
                    + "(?>先|再|就|继续|一直|现在|立刻|马上|老|总){0,2}"
                    + "(?:在" + ZH_STAY_PLACE + "(?:待|留|站|等|停|歇)"
                    + "|(?:原地|就地)(?:待|留|站|等|停|歇)"
                    + "|(?:留|待|站|停|歇)在?" + ZH_STAY_PLACE
                    + "|留(?:下|守)|待(?:着|命)"
                    + "|等(?:着|我|了|一下|一会儿|一会|会儿|$)"
                    + "|停(?:下|住|了|留|一下)?(?!止)"
                    + "|歇(?:着|了|会儿|一会))";
    private static final Pattern ZH_NEGATED_STAY_VETO_PATTERN = Pattern.compile(ZH_NEGATED_STAY_BODY);
    private static final Pattern ZH_NEGATED_STAY_CMD_PATTERN = Pattern.compile(
            ZH_CMD_PREFIX + ZH_NEGATED_STAY_BODY + "(?:着|我)?" + ZH_STAY_DURATION + ZH_TAIL + "$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern ZH_POSITIVE_FOLLOW_PATTERN = Pattern.compile(
            ZH_CMD_PREFIX + "(?:"
                    + "(?:继续|恢复|开始|重新)?(?:跟(?:着|紧)我(?:走|来)?|跟我(?:一起)?(?:来|走)"
                    + "|跟上(?:我|来)?|跟过来|跟随(?:我)?)"
                    + "|(?:过来|来)(?:跟我(?:一起)?(?:走|来)|跟着我|跟上(?:我|来)?|一起走)"
                    + "|(?:我们|咱们|咱)?一起走"
                    + ")(?:一下)?" + ZH_TAIL + "$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ZH_GO_AFTER_NEG_STAY_PATTERN = Pattern.compile(
            "^(?:那就|那|好的|好|行|来)?(?:我们|咱们|咱|快)?(?:一起)?走(?:吧|啦|咯|了)$");

    private static final String EN_NEG_PREFIX =
            "^(?>(?:hey|hi|ok|okay|alright|well|so|now|then|please|just|aria|ember|lyra) ){0,3}";
    private static final String EN_CMD_PREFIX =
            "^(?>(?:hey|hi|ok|okay|alright|well|so|now|then|please|just|come on|aria|ember|lyra|you) ){0,3}";
    private static final String EN_DURATION =
            "(?: (?:for )?(?:a (?:little )?(?:bit|while)|a (?:moment|minute|sec|second)|a few minutes))?"
                    + "(?: (?:until|till) i (?:get back|come back|return))?";
    private static final String EN_TAIL =
            "(?>(?: (?:please|right now|now|too|okay|ok|thanks|thank you))){0,2}$";

    private static final Pattern EN_POSITIVE_STAY_PATTERN = Pattern.compile(
            EN_CMD_PREFIX + "(?:"
                    + "(?:stay|wait|remain) (?:put|(?:for me )?(?:right )?(?:here|in place|(?:at )?home)(?: for me)?)"
                    + "|hold still|stand still|don'?t move|do not move|stop (?:right )?here"
                    + ")" + EN_DURATION + EN_TAIL);
    private static final Pattern EN_NEGATED_FOLLOW_CMD_PATTERN = Pattern.compile(
            EN_NEG_PREFIX + "(?:"
                    + "(?:don'?t|do not|never|no longer) (?:(?:keep following|follow|come with)(?: me)?|come along)"
                    + "|(?:stop|quit|pause|cancel) (?:following(?: me)?|follow)"
                    + "|no need to (?:keep following|follow)(?: me)?"
                    + ")" + EN_DURATION + EN_TAIL);
    private static final Pattern EN_NEGATED_FOLLOW_VETO_PATTERN = Pattern.compile(
            "\\b(?:don'?t|do not|never|stop|quit|pause|cancel|no longer|not|no need to) "
                    + "(?:keep )?(?:follow(?:ing)?|come with me|come along)\\b");
    private static final String EN_NEGATED_STAY_BODY =
            "(?:don'?t|do not|never|stop|quit|cancel|no longer|not|no need to) "
                    + "(?:keep )?(?:(?:stay|wait|remain)(?:ing)?"
                    + "(?: (?:put|right here|here|in place|(?:at )?home|for me))?"
                    + "|hold(?:ing)? still|stand(?:ing)? still)";
    private static final Pattern EN_NEGATED_STAY_VETO_PATTERN =
            Pattern.compile("\\b" + EN_NEGATED_STAY_BODY + "\\b");
    private static final Pattern EN_NEGATED_STAY_CMD_PATTERN =
            Pattern.compile(EN_NEG_PREFIX + EN_NEGATED_STAY_BODY + EN_TAIL);
    private static final Pattern EN_POSITIVE_FOLLOW_PATTERN = Pattern.compile(
            EN_CMD_PREFIX + "(?:"
                    + "(?:keep|continue|resume|start) following(?: me)?"
                    + "|follow me|follow along|come along(?: with me)?|come with me"
                    + "|catch up|stick with me|walk with me"
                    + ")" + EN_TAIL);
    private static final Pattern EN_GO_AFTER_NEG_STAY_PATTERN =
            Pattern.compile(EN_NEG_PREFIX + "(?:let'?s go|come on)" + EN_TAIL);

    private ActionAllowlist() {}

    public enum ValidationResult {
        ALLOWED,
        REJECTED_INVALID,
        REJECTED_UNAUTHORIZED
    }

    public static Optional<AllowedActionType> detectDirectLocalCommand(String message) {
        if (message == null) {
            return Optional.empty();
        }
        String text = message.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        for (String marker : DISCUSSION_MARKERS) {
            if (text.contains(marker) || lowered.contains(marker)) {
                return Optional.empty();
            }
        }
        // Standalone "别动" is an explicit positive STAY command and must not be blocked by "别".
        if (EXACT_FREEZE_STAY_PATTERN.matcher(text).matches()) {
            return Optional.of(AllowedActionType.STAY);
        }
        if (containsNegationOrProhibition(text, lowered)) {
            return Optional.empty();
        }
        for (Pattern pat : EXPLICIT_FOLLOW_PATTERNS) {
            if (pat.matcher(text).matches()) {
                return Optional.of(AllowedActionType.FOLLOW);
            }
        }
        for (Pattern pat : EXPLICIT_STAY_PATTERNS) {
            if (pat.matcher(text).matches()) {
                return Optional.of(AllowedActionType.STAY);
            }
        }
        return Optional.empty();
    }

    public static Optional<Boolean> detectDirectSilentModeCommand(String message) {
        if (message == null) {
            return Optional.empty();
        }
        String text = message.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        char last = text.charAt(text.length() - 1);
        if (last == '。' || last == '！' || last == '!') {
            text = text.substring(0, text.length() - 1);
        }
        if ("先别主动说话".equals(text)) {
            return Optional.of(Boolean.TRUE);
        }
        if ("可以主动说话了".equals(text)) {
            return Optional.of(Boolean.FALSE);
        }
        return Optional.empty();
    }

    private static boolean containsNegationOrProhibition(String text, String lowered) {
        for (String marker : CHINESE_NEGATION_MARKERS) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return ENGLISH_NEGATION_PATTERN.matcher(lowered).find();
    }

    public static boolean hasExplicitMovementIntent(String message, AllowedActionType actionType) {
        if (actionType == AllowedActionType.NONE || actionType == AllowedActionType.LOOK_AT_PLAYER) {
            return true;
        }
        if (actionType == null || message == null) {
            return false;
        }
        String text = message.trim();
        if (text.isEmpty()) {
            return false;
        }
        Optional<AllowedActionType> direct = detectDirectLocalCommand(text);
        if (direct.isPresent()) {
            return direct.get() == actionType;
        }
        text = TRAILING_POLITE_TAG_PATTERN.matcher(text).replaceFirst("").trim();
        if (text.isEmpty()) {
            return false;
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        for (String marker : DISCUSSION_MARKERS) {
            if (text.contains(marker) || lowered.contains(marker)) {
                return false;
            }
        }
        if (EXTRA_DISCUSSION_PATTERN.matcher(text).find()) {
            return false;
        }
        String masked = maskQuotedSpans(text);
        if (masked == null) {
            return false;
        }

        boolean hasPositiveFollow = false;
        boolean hasNegatedFollowCmd = false;
        boolean hasNegatedFollowVeto = false;
        boolean hasPositiveStay = false;
        boolean hasNegatedStayCmd = false;
        boolean hasNegatedStayVeto = false;
        boolean hasGoCue = false;

        for (String rawSentence : SENTENCE_SPLIT_PATTERN.split(masked)) {
            boolean inReported = false;
            for (String rawClause : CLAUSE_SPLIT_PATTERN.split(rawSentence)) {
                String clause = WHITESPACE_RUN_PATTERN.matcher(rawClause.trim()).replaceAll(" ");
                if (clause.isEmpty()) {
                    continue;
                }
                String lowerClause = clause.toLowerCase(Locale.ROOT);
                if (REPORTING_COLON_PATTERN.matcher(clause).find()) {
                    inReported = true;
                }
                boolean reported = inReported;
                if (REPORTING_CLAUSE_END_PATTERN.matcher(clause).find()) {
                    inReported = true;
                }

                if (ZH_NEGATED_FOLLOW_VETO_PATTERN.matcher(clause).find()
                        || EN_NEGATED_FOLLOW_VETO_PATTERN.matcher(lowerClause).find()) {
                    hasNegatedFollowVeto = true;
                }
                if (ZH_NEGATED_STAY_VETO_PATTERN.matcher(clause).find()
                        || EN_NEGATED_STAY_VETO_PATTERN.matcher(lowerClause).find()) {
                    hasNegatedStayVeto = true;
                }
                if (reported) {
                    continue;
                }
                if (ZH_NEGATED_FOLLOW_CMD_PATTERN.matcher(clause).matches()
                        || EN_NEGATED_FOLLOW_CMD_PATTERN.matcher(lowerClause).matches()) {
                    hasNegatedFollowCmd = true;
                }
                if (ZH_NEGATED_STAY_CMD_PATTERN.matcher(clause).matches()
                        || EN_NEGATED_STAY_CMD_PATTERN.matcher(lowerClause).matches()) {
                    hasNegatedStayCmd = true;
                }
                if (ZH_POSITIVE_STAY_PATTERN.matcher(clause).matches()
                        || ZH_YOU_WAIT_STAY_PATTERN.matcher(clause).matches()
                        || EN_POSITIVE_STAY_PATTERN.matcher(lowerClause).matches()) {
                    hasPositiveStay = true;
                }
                if (ZH_POSITIVE_FOLLOW_PATTERN.matcher(clause).matches()
                        || EN_POSITIVE_FOLLOW_PATTERN.matcher(lowerClause).matches()) {
                    hasPositiveFollow = true;
                }
                if (ZH_GO_AFTER_NEG_STAY_PATTERN.matcher(clause).matches()
                        || EN_GO_AFTER_NEG_STAY_PATTERN.matcher(lowerClause).matches()) {
                    hasGoCue = true;
                }
            }
        }

        if (actionType == AllowedActionType.FOLLOW) {
            return !hasNegatedFollowVeto
                    && !hasNegatedFollowCmd
                    && !hasPositiveStay
                    && (hasPositiveFollow || (hasNegatedStayCmd && hasGoCue));
        }
        if (actionType == AllowedActionType.STAY) {
            return !hasNegatedStayVeto
                    && !hasPositiveFollow
                    && (hasPositiveStay || hasNegatedFollowCmd);
        }
        return false;
    }

    /**
     * Normalizes curly apostrophes between ASCII letters to {@code '} and replaces paired quoted
     * spans with a non-command sentinel so quoted/reported text cannot authorize movement.
     * Returns {@code null} if an unmatched or unclosed quote mark is present.
     */
    private static String maskQuotedSpans(String text) {
        int len = text.length();
        StringBuilder out = new StringBuilder(len);
        char expectedClose = '\0';
        for (int i = 0; i < len; i++) {
            char ch = text.charAt(i);
            if ((ch == '\'' || ch == '\u2019') && isBetweenAsciiLetters(text, i)) {
                if (expectedClose == '\0') {
                    out.append('\'');
                }
                continue;
            }
            if (expectedClose != '\0') {
                if (ch == expectedClose) {
                    expectedClose = '\0';
                    out.append(" QUOTED ");
                }
                continue;
            }
            char close = closingQuoteFor(ch);
            if (close != '\0') {
                expectedClose = close;
                continue;
            }
            if (ch == '”' || ch == '’' || ch == '」' || ch == '』' || ch == '》') {
                return null;
            }
            out.append(ch);
        }
        return expectedClose == '\0' ? out.toString() : null;
    }

    private static char closingQuoteFor(char ch) {
        return switch (ch) {
            case '"' -> '"';
            case '\'' -> '\'';
            case '“' -> '”';
            case '‘' -> '’';
            case '「' -> '」';
            case '『' -> '』';
            case '《' -> '》';
            default -> '\0';
        };
    }

    private static boolean isBetweenAsciiLetters(String text, int idx) {
        return idx > 0 && idx + 1 < text.length()
                && isAsciiLetter(text.charAt(idx - 1))
                && isAsciiLetter(text.charAt(idx + 1));
    }

    private static boolean isAsciiLetter(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    public static ValidationResult validate(String rawActionType, String playerMessage, boolean directLocalControl) {
        Optional<AllowedActionType> parsed = AllowedActionType.parseSafe(rawActionType);
        if (parsed.isEmpty()) {
            return ValidationResult.REJECTED_INVALID;
        }
        AllowedActionType action = parsed.get();
        if (directLocalControl || action == AllowedActionType.NONE || action == AllowedActionType.LOOK_AT_PLAYER) {
            return ValidationResult.ALLOWED;
        }
        return hasExplicitMovementIntent(playerMessage, action)
                ? ValidationResult.ALLOWED
                : ValidationResult.REJECTED_UNAUTHORIZED;
    }
}
