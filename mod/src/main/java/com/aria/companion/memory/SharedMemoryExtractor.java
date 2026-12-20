package com.aria.companion.memory;

import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * General deterministic bilingual (Simplified Chinese and English) extractor and bounded recall
 * selector for conversational shared memory. Contains no scenario-specific names or fixtures.
 * All pattern checks operate on whitespace-collapsed text with bounded/possessive quantifiers.
 */
final class SharedMemoryExtractor {

    private static final long RECENT_RESPAWN_RECALL_WINDOW_MS = 120_000L;
    private static final int ESTIMATED_ENTRY_JSON_OVERHEAD_BYTES = 110;
    private static final int TRAILING_QUESTION_WINDOW_CHARS = 200;

    private static final Pattern HEDGED_WISH_PATTERN = Pattern.compile(
            "改天|哪天|有空再|以后再说|再说(?:吧|了)?(?:$|[。！？!?.，,；; ])|先不管|暂时不管|先别管|"
                    + "顺路|也许|或许|可能吧|说不定|随便说说|瞎想|只是想想|不急着|还不确定|不一定|没想好|"
                    + "再考虑|看情况|有机会再|真想去|"
                    + "(?i)\\b(?:maybe someday|someday|maybe later|one day maybe|if we ever|"
                    + "if we happen to|no rush|not anytime soon|don'?t worry about it for now|"
                    + "leave it for now|forget about it for now|just thinking out loud|just wondering|"
                    + "not sure yet|we'?ll see|might be nice|would be nice|perhaps someday|"
                    + "not decided|probably not soon|some other time)\\b");

    private static final Pattern SOLO_DEPARTURE_PATTERN = Pattern.compile(
            "(?:你先|先)(?:留在|待在|呆在|在这|在这里|在这儿|别动|看守|原地|等我)|"
                    + "我自己(?:先)?(?:去|下|上|出去|走|探|摸)|我一个人(?:先)?去|别跟(?:来|着)|"
                    + "(?i)\\b(?:stay here|wait here|hold position|don'?t move|"
                    + "stay at (?:the )?(?:camp|base|cabin|house)|"
                    + "i'?ll go (?:alone|by myself|on my own)|going (?:alone|solo|by myself))\\b");

    private static final Pattern WITHDRAWAL_PATTERN = Pattern.compile(
            "不去了|不做了|不做这个了|不想去了|不用去了|别去了|先不去了|不打算去了|"
                    + "(?<![打计估预清划结盘核推暗失合换折演测运心口胜总])算了|"
                    + "(?<!不要|别|没|不)取消|改主意|不用记了|别记了|忘掉|作废|撤销|"
                    + "放弃(?:这个|那个|之前|当前)?(?:计划|打算|约定|目标|行程)|"
                    + "(?i)\\b(?:never ?mind|(?<!don't )(?<!do not )(?<!not )cancel"
                    + "(?: (?:that|the|our|this|current))?|scrap (?:that|the|our|this)|"
                    + "forget (?:that|about (?:that|the|our|going))|"
                    + "drop (?:that|the|our) (?:plan|trip|idea|outing)|"
                    + "changed? my mind|not going anymore|let'?s not go|"
                    + "don'?t (?:bother|remember|keep) (?:that|it|the plan)|"
                    + "call off (?:the|our|that)|scratch (?:that|the plan))\\b");

    private static final Pattern EXPLICIT_PLAN_WITHDRAWAL_PATTERN = Pattern.compile(
            "不去了|不做了|不做这个了|不想去了|不用去了|别去了|先不去了|不打算去了|"
                    + "(?<!不要|别|没|不)取消(?:当前|这个|那个|之前的?|我们的?|咱们的?)?"
                    + "(?:计划|目标|约定|行程|打算|出游|吧|了|$)|"
                    + "改主意|不用记了|别记了|作废|撤销|"
                    + "(?:忘掉|放弃)(?:这个|那个|之前的?|当前的?|我们的?|咱们的?)?(?:计划|打算|约定|目标|行程)|"
                    + "(?i)\\b(?:(?<!don't )(?<!do not )(?<!not )cancel (?:that\\b|"
                    + "(?:(?:that|the|our|this|current) )?(?:plan|trip|outing|excursion|goal|idea))|"
                    + "scrap (?:that|the|our|this)(?: (?:plan|trip|outing|excursion|goal|idea))?|"
                    + "forget (?:that|about (?:that|the|our)) (?:plan|trip|outing|excursion|goal|idea)|"
                    + "forget about going|"
                    + "drop (?:that|the|our) (?:plan|trip|idea|outing|excursion)|"
                    + "changed? my mind|not going anymore|let'?s not go|"
                    + "don'?t (?:bother|remember|keep) (?:that|it|the plan)|"
                    + "call off (?:the|our|that)(?: (?:plan|trip|outing|excursion))?|"
                    + "scratch (?:that|the plan))\\b");

    private static final Pattern ZH_CORRECTION_PATTERN = Pattern.compile(
            "(?:改成|改为|改去|换成|还是去)([^。！？!?；;]{2,80})");
    private static final Pattern EN_CORRECTION_LEADING_PATTERN = Pattern.compile(
            "(?i)\\binstead[, ]{1,4}((?:let'?s|we'?ll|we should) [^.!?;]{3,120})");
    private static final Pattern EN_CORRECTION_TRAILING_PATTERN = Pattern.compile(
            "(?i)\\b((?:let'?s|we'?ll|we should) [^.!?;]{3,120}?) instead\\b");

    private static final Pattern PLAN_COMPLETION_PATTERN = Pattern.compile(
            "(?:已经|都|刚|总算|终于)?(?:去过了|逛完了|探完了|转完了|走完了|去完回来了)|"
                    + "(?:这个|那个|之前的?|我们的?|咱们的?)(?:计划|约定|行程|出游)(?:已经)?"
                    + "(?:完成了|搞定了|做完了|实现了|结束了)|"
                    + "(?i)\\b(?:we (?:already )?(?:went there|visited|checked it out|"
                    + "completed (?:the|our|that) (?:plan|trip|outing|excursion))|"
                    + "(?:that|the|our) (?:plan|trip|outing|excursion) is "
                    + "(?:done|complete|completed|finished)|already been to|"
                    + "finished (?:the|our|that) (?:trip|outing|excursion|plan))\\b");

    private static final Pattern EXPLICIT_PLAN_COMPLETION_PATTERN = Pattern.compile(
            "(?:这个|那个|之前的?|我们的?|咱们的?)(?:计划|约定|行程|出游)(?:已经)?"
                    + "(?:完成了|搞定了|做完了|实现了|结束了)|"
                    + "(?:我们|咱们)(?:已经)?去完回来了|"
                    + "(?i)\\b(?:we (?:already )?(?:went there|checked it out|"
                    + "completed (?:the|our|that) (?:plan|trip|outing|excursion))|"
                    + "(?:that|the|our) (?:plan|trip|outing|excursion) is "
                    + "(?:done|complete|completed|finished)|"
                    + "finished (?:the|our|that) (?:trip|outing|excursion|plan))\\b");

    private static final Pattern STRONG_COMMITMENT_PATTERN = Pattern.compile(
            "说定了|就这么说定|就这么定了|约好了|一言为定|定下来了|帮我记着|记下来|"
                    + "(?i)\\b(?:it'?s a deal|let'?s lock that in|that'?s settled|promise we'?ll|"
                    + "remember (?:that )?we(?:'re| will| are going to))\\b");

    private static final Pattern CONFIRMATION_PATTERN = Pattern.compile(
            "说定了|就这么说定|就这么办|就这么定|约好了|定下来了|一言为定|成交|就按这个来|"
                    + "(?:好啊|好的|好|行|嗯)[，,。！! ]{0,4}(?:那就|就这么|到时候(?:一起)?去)|"
                    + "记下来|记一下|帮我记着|别忘了(?:咱们|我们)|"
                    + "(?i)\\b(?:sounds like a plan|let'?s do that|let'?s do it|it'?s a deal|"
                    + "agreed|count me in|that'?s settled|we'?re set|settled on that|"
                    + "let'?s lock that in|(?:definitely|yes|yeah|sure|okay|ok)[,.!]? ?let'?s|"
                    + "remember (?:that )?we(?:'re| will| are going to))\\b");

    private static final Pattern TRAILING_QUESTION_ZH = Pattern.compile(
            "(?<![，,。；;\\s])[，,。；;\\s]++(?:你觉得[^。！？!?]*+|你看[^。！？!?]*+|怎么样|好不好|行不行|可以吗|"
                    + "下一步怎么[^。！？!?]*+|接下来怎么[^。！？!?]*+|帮我推荐[^。！？!?]*+)[？?]?$");
    private static final Pattern TRAILING_QUESTION_EN = Pattern.compile(
            "(?i)(?<![.,;?!\\s])[.,;?!\\s]++(?:what (?:should|do you think)|how does that sound|"
                    + "sound good|shall we|would you like to|any thoughts)\\b[^.?!]*+[?]?$");

    private static final Pattern GENERIC_QUESTION_PATTERN = Pattern.compile(
            "怎么安排|能做什么|做什么好|推荐一条|定下什么|定过什么|有什么.{0,40}(?:计划|目标|安排|备忘)|"
                    + "记着什么|"
                    + "(?i)\\b(?:what should|what can we|do we have any|did we set|recommend a)\\b");

    private static final Pattern PROPOSAL_PATTERN = Pattern.compile(
            "(?:等|等到|等把|忙完|做完|修完|修好|建好|盖好|搭好|装好|搞定|弄完|收尾后|之后|以后|回头|明天|下次)"
                    + ".{1,45}(?:就|再|一起|咱们|我们).{0,8}(?:去|往|到|探|逛|看|转|造|建|做|修|找|挖|打|出发)|"
                    + "(?:咱们|我们)(?:一起|等会|回头|明天|下次|接下来|打算|准备|计划|约好)"
                    + ".{0,12}(?:去|往|探|逛|转|出发|造|建|修|找|挑战)|"
                    + "(?:说定了|约好了|就这么定了).{0,12}(?:去|往|探|逛|转|出发|造|建|修|找)|"
                    + "(?i)\\b(?:once|after|when|as soon as)\\b.{2,80}"
                    + "\\b(?:let'?s|we(?:'ll| should| can| will| are going to)) "
                    + "(?:go|head|visit|explore|check out|plan|take a trip|travel|hike|trek|venture|"
                    + "build|make|set out|stop by|swing by|look at)\\b|"
                    + "(?i)\\b(?:let'?s|we(?:'ll| should| are going to)) "
                    + "(?:plan (?:an?|to)|go (?:to|out to|visit|explore|check)|"
                    + "head (?:to|out to|over to)|visit|explore|check out|take a trip to|"
                    + "travel to|venture (?:to|out to)|set out for|stop by)\\b.{2,80}");

    private static final Pattern ANAPHORIC_ONLY_PROPOSAL = Pattern.compile(
            "去(?:那儿|那里|那边)(?:转转|看看|逛逛)?$|"
                    + "(?i)\\b(?:let'?s|we'?ll) (?:go|head) (?:there|over there)\\b");

    private static final Pattern WITNESS_QUESTION_PATTERN = Pattern.compile(
            "你(?:都|刚才|刚刚|也|当时)?看[到见]了[吗吧么]|你(?:当时)?在场吗|"
                    + "(?i)\\b(?:did you see (?:that|it|the)|you saw (?:that|it|all of that))\\b");

    private static final Pattern EXPLICIT_SOLO_CUE_PATTERN = Pattern.compile(
            "我(?:自己|一个人|独自)(?:刚才|刚刚|之前|去|在|从).{1,30}"
                    + "(?:回来|遇到|遇见|碰到|看到|看见|发现|撞见|被|差点|死了|倒了|掉进|捡到|找到|打)|"
                    + "你不在(?:的?时候)?|"
                    + "(?i)\\b(?:while you were (?:away|waiting|staying|at camp|back)|"
                    + "when i went (?:alone|solo|by myself)|"
                    + "(?:just )?(?:got back|came back|returned) (?:alone|solo|by myself)|"
                    + "on my own i (?:saw|found|ran into|fought|got))\\b");

    private static final Pattern BARE_RETURN_PATTERN = Pattern.compile(
            "(?:刚|刚刚|刚才)?从.{1,30}回来|"
                    + "(?i)\\b(?:just got back from|got back from|came back from|returned from)\\b");

    private static final Pattern FIRST_PERSON_PLURAL_PATTERN = Pattern.compile(
            "我们|咱们|(?i)\\bwe\\b");

    private static final Pattern INCIDENT_VERB_PATTERN = Pattern.compile(
            "看到|看见|遇到|遇见|碰到|撞见|发现|遭遇|差点|被|找到|捡到|挖到|翻到|死了|挂了|阵亡|重生|伏击|偷袭|围住|"
                    + "(?i)\\b(?:saw|found|spotted|ran into|bumped into|encountered|almost|nearly|"
                    + "ambush(?:ed)?|died|respawned|fought|surrounded|discovered|barely)\\b");

    private static final Pattern PAST_ENCOUNTER_PATTERN = Pattern.compile(
            "(?:刚才|刚刚|刚|之前|路上|在.{1,20}(?:里|下|底|边|中|上|洞|谷|林|河|海|矿|地|处)).{0,16}"
                    + "(?:遇到|遇见|碰到|撞见|看到|看见|发现|遭遇|伏击|偷袭|围住|"
                    + "被.{1,10}(?:打|围|追|炸|咬|射|杀|埋伏)|差点|没跑掉|摔死|挂了|阵亡|重生|"
                    + "捡到|找到|挖到|翻到|打赢|打倒)|"
                    + "(?i)\\b(?:i (?:just )?(?:saw|spotted|found|ran into|bumped into|encountered|"
                    + "discovered|fought|got ambushed|was ambushed|nearly died|almost died|"
                    + "barely (?:escaped|made it)|died|respawned|got surrounded|was surrounded)|"
                    + "ran into (?:a|an|some)|ambushed by|almost got (?:killed|surrounded|trapped))\\b");

    private static final Pattern COMPLETION_OR_OPEN_NEXT_PATTERN = Pattern.compile(
            "修好了|封好了|做完了|装好了|建好了|盖好了|搭好了|弄好了|搞定了|完成了|收尾了|完工了|"
                    + "建完|修完|装完|忙完了|总算.{0,8}好了|终于.{0,8}好了|下一步|接下来|去哪|去什么地方|"
                    + "干什么|做什么|还有什么.{0,40}(?:计划|打算|约定|安排|备忘|目标)|"
                    + "之前.{0,40}(?:说好|约好|约定|计划|打算|定过|定下)|记着什么|有什么安排|"
                    + "(?i)\\b(?:finished|all done|just done|is done|is ready|are ready|wrapped up|"
                    + "completed|finally built|finally fixed|set up|what(?:'s| is) next|next step|"
                    + "where should we (?:go|head)|what should we do|any plans|"
                    + "what did we (?:plan|agree)|remember our plan|anything (?:we )?planned)\\b");

    private static final Pattern RESPAWN_CUE_PATTERN = Pattern.compile(
            "重生|复活|又活了|刚死|死了|挂了|阵亡|掉回床|回到出生点|倒下|"
                    + "(?i)\\b(?:respawn(?:ed)?|died|came back to life|back from the dead|"
                    + "woke up at (?:my )?bed|got killed)\\b");

    private static final Pattern ASCII_WORD_PATTERN = Pattern.compile("[a-z0-9]{2,}+");

    private static final Set<String> EN_STOPWORDS = Set.of(
            "the", "and", "for", "that", "this", "with", "from", "have", "has", "had", "are", "was",
            "were", "been", "will", "would", "could", "should", "can", "let", "lets", "our", "you",
            "your", "they", "them", "their", "there", "here", "what", "when", "where", "which", "who",
            "how", "why", "once", "after", "just", "about", "into", "out", "over", "some", "any",
            "all", "not", "but", "like", "plan", "sound", "sounds", "done", "then", "than", "too",
            "very", "got", "get", "did", "does", "its", "one", "last", "next", "step", "back", "now",
            "still", "also", "going", "went", "make", "take", "set", "setting", "check", "see", "saw");

    private static final Set<String> ZH_STOP_BIGRAMS = Set.of(
            "我们", "咱们", "什么", "怎么", "这个", "那个", "那边", "这边", "这里", "那里", "那儿",
            "这儿", "一下", "一起", "现在", "之前", "刚才", "刚刚", "已经", "还是", "就是", "然后",
            "因为", "所以", "不过", "但是", "如果", "可以", "觉得", "知道", "没有", "不是", "一个",
            "一点", "时候", "总算", "终于", "真的", "好的", "好啊", "那就", "这么", "说定", "定了",
            "继续", "开始", "还有", "这样", "那样", "不去", "去了", "算了", "取消", "计划", "目标",
            "打算", "约定", "东西", "地方", "回来", "来了", "出来", "里面", "外面", "前面", "后面");

    private SharedMemoryExtractor() {}

    static boolean isHedgedOrIdleWish(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty()) {
            return false;
        }
        return HEDGED_WISH_PATTERN.matcher(norm).find() && !STRONG_COMMITMENT_PATTERN.matcher(norm).find();
    }

    static boolean isSoloDepartureLine(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        return !norm.isEmpty() && SOLO_DEPARTURE_PATTERN.matcher(norm).find();
    }

    static boolean isWithdrawal(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        return !norm.isEmpty() && WITHDRAWAL_PATTERN.matcher(norm).find();
    }

    static boolean isExplicitPlanWithdrawal(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        return !norm.isEmpty() && EXPLICIT_PLAN_WITHDRAWAL_PATTERN.matcher(norm).find();
    }

    static String extractCorrectionClause(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty()) {
            return "";
        }
        String candidate = "";
        Matcher zh = ZH_CORRECTION_PATTERN.matcher(norm);
        if (zh.find()) {
            String full = zh.group(0);
            candidate = full.startsWith("改去") || full.startsWith("还是去")
                    ? "去" + zh.group(1).trim()
                    : zh.group(1).trim();
            candidate = stripTrailingChars(candidate, "吧啦呀呢啊 ");
        } else {
            Matcher enLead = EN_CORRECTION_LEADING_PATTERN.matcher(norm);
            if (enLead.find()) {
                candidate = enLead.group(1).trim();
            } else {
                Matcher enTrail = EN_CORRECTION_TRAILING_PATTERN.matcher(norm);
                if (enTrail.find()) {
                    candidate = enTrail.group(1).trim();
                }
            }
        }
        if (candidate.isEmpty() || isHedgedOrIdleWish(candidate)) {
            return "";
        }
        return SharedMemoryPrivacyFilter.sanitizeForStorage(candidate, SharedMemoryEntry.MAX_SUMMARY_CHARS);
    }

    static boolean isPlanCompletion(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty() || isQuestion(norm)) {
            return false;
        }
        return PLAN_COMPLETION_PATTERN.matcher(norm).find();
    }

    static boolean isExplicitPlanCompletion(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty() || isQuestion(norm)) {
            return false;
        }
        return EXPLICIT_PLAN_COMPLETION_PATTERN.matcher(norm).find();
    }

    static boolean isConfirmation(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty() || isQuestion(norm) || isWithdrawal(norm) || isHedgedOrIdleWish(norm)) {
            return false;
        }
        return CONFIRMATION_PATTERN.matcher(norm).find();
    }

    static boolean hasStrongCommitment(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty() || isQuestion(norm) || isWithdrawal(norm) || isSoloDepartureLine(norm)) {
            return false;
        }
        return STRONG_COMMITMENT_PATTERN.matcher(norm).find();
    }

    static String extractProposal(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty()
                || isHedgedOrIdleWish(norm)
                || isWithdrawal(norm)
                || isSoloDepartureLine(norm)) {
            return "";
        }
        String trimmed = stripTrailingQuestion(norm);
        if (trimmed.isEmpty() || GENERIC_QUESTION_PATTERN.matcher(trimmed).find()) {
            return "";
        }
        if (isQuestion(trimmed)) {
            return "";
        }
        if (!PROPOSAL_PATTERN.matcher(trimmed).find()) {
            return "";
        }
        String cleaned = stripTrailingChars(trimmed, "，,。；;！! ");
        if (cleaned.isEmpty() || ANAPHORIC_ONLY_PROPOSAL.matcher(cleaned).find()) {
            return "";
        }
        return SharedMemoryPrivacyFilter.sanitizeForStorage(cleaned, SharedMemoryEntry.MAX_SUMMARY_CHARS);
    }

    static String extractPlayerReportedIncident(
            String msg,
            boolean wasSeparatedOrStay,
            boolean currentlyStay,
            boolean hasRecentWitnessedEncounter) {
        if (msg == null || msg.isEmpty() || SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent(msg)) {
            return "";
        }
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        if (norm.isEmpty()
                || SOLO_DEPARTURE_PATTERN.matcher(norm).find()
                || WITNESS_QUESTION_PATTERN.matcher(norm).find()) {
            return "";
        }
        boolean explicitSolo = EXPLICIT_SOLO_CUE_PATTERN.matcher(norm).find();
        if (!currentlyStay && hasRecentWitnessedEncounter && !explicitSolo) {
            return "";
        }
        boolean bareReturn = wasSeparatedOrStay
                && !FIRST_PERSON_PLURAL_PATTERN.matcher(norm).find()
                && BARE_RETURN_PATTERN.matcher(norm).find();
        boolean pastEncounter = PAST_ENCOUNTER_PATTERN.matcher(norm).find();
        boolean matched;
        if (explicitSolo || bareReturn) {
            matched = pastEncounter || INCIDENT_VERB_PATTERN.matcher(norm).find();
        } else {
            matched = wasSeparatedOrStay && pastEncounter && !isQuestion(norm);
        }
        if (!matched) {
            return "";
        }
        return SharedMemoryPrivacyFilter.sanitizeForStorage(norm, SharedMemoryEntry.MAX_SUMMARY_CHARS);
    }

    static boolean isCompletionOrOpenNextCue(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        return !norm.isEmpty() && COMPLETION_OR_OPEN_NEXT_PATTERN.matcher(norm).find();
    }

    static boolean isRespawnCue(String msg) {
        String norm = SharedMemoryPrivacyFilter.normalizeForInspection(msg);
        return !norm.isEmpty() && RESPAWN_CUE_PATTERN.matcher(norm).find();
    }

    static boolean isQuestion(String msg) {
        String t = msg.trim();
        if (t.endsWith("?") || t.endsWith("？")) {
            return true;
        }
        return t.endsWith("吗") || t.endsWith("么");
    }

    private static String stripTrailingQuestion(String norm) {
        String prefix = "";
        String tail = norm;
        if (norm.length() > TRAILING_QUESTION_WINDOW_CHARS) {
            int split = norm.length() - TRAILING_QUESTION_WINDOW_CHARS;
            if (Character.isLowSurrogate(norm.charAt(split))) {
                split++;
            }
            prefix = norm.substring(0, split);
            tail = norm.substring(split);
        }
        tail = stripTrailingChars(TRAILING_QUESTION_ZH.matcher(tail).replaceFirst(""), " ");
        tail = stripTrailingChars(TRAILING_QUESTION_EN.matcher(tail).replaceFirst(""), " ");
        return prefix.isEmpty() ? tail.trim() : (prefix + tail).trim();
    }

    private static String stripTrailingChars(String text, String chars) {
        int end = text.length();
        while (end > 0 && chars.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return end == text.length() ? text : text.substring(0, end);
    }

    static Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher m = ASCII_WORD_PATTERN.matcher(lower);
        while (m.find()) {
            String word = m.group();
            if (EN_STOPWORDS.contains(word)) {
                continue;
            }
            tokens.add(word);
            String stemmed = lightStem(word);
            if (!stemmed.equals(word) && !EN_STOPWORDS.contains(stemmed)) {
                tokens.add(stemmed);
            }
        }
        StringBuilder hanRun = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN) {
                hanRun.append(ch);
            } else {
                flushHanBigrams(hanRun, tokens);
            }
        }
        flushHanBigrams(hanRun, tokens);
        return tokens;
    }

    static int overlapScore(Set<String> queryTokens, String candidateText) {
        if (queryTokens.isEmpty() || candidateText == null || candidateText.isBlank()) {
            return 0;
        }
        Set<String> candidateTokens = tokenize(candidateText);
        if (candidateTokens.isEmpty()) {
            return 0;
        }
        int hits = 0;
        for (String token : queryTokens) {
            if (candidateTokens.contains(token)) {
                hits++;
            }
        }
        return hits;
    }

    static List<SharedMemoryEntry> selectRecalledMemories(
            String playerMessage,
            String heldItemId,
            SharedMemoryEntry currentUnseenItem,
            SharedMemoryEntry currentPlayerReport,
            SharedMemoryEntry departureNoteEntry,
            List<SharedMemoryEntry> durableEntries,
            long capturedAtMs) {
        List<SharedMemoryEntry> selected = new ArrayList<>(SharedMemoryPort.MAX_RECALLED_ENTRIES);
        Set<String> seenSummaries = new LinkedHashSet<>();
        int usedBytes = 2;

        usedBytes = tryAppend(selected, seenSummaries, usedBytes, currentUnseenItem);
        usedBytes = tryAppend(selected, seenSummaries, usedBytes, currentPlayerReport);
        usedBytes = tryAppend(selected, seenSummaries, usedBytes, departureNoteEntry);

        if (durableEntries == null || durableEntries.isEmpty()
                || selected.size() >= SharedMemoryPort.MAX_RECALLED_ENTRIES) {
            return List.copyOf(selected);
        }

        String normMsg = SharedMemoryPrivacyFilter.normalizeForInspection(playerMessage);
        Set<String> queryTokens = tokenize(normMsg);
        boolean completionOrNext = isCompletionOrOpenNextCue(normMsg);
        boolean respawnCue = isRespawnCue(normMsg);
        String normalizedHeld = heldItemId == null ? "" : heldItemId.trim().toLowerCase(Locale.ROOT);
        String currentUnseenId = currentUnseenItem == null ? "" : currentUnseenItem.itemId();

        List<ScoredEntry> scored = new ArrayList<>();
        for (SharedMemoryEntry entry : durableEntries) {
            if (entry == null || entry.summary().isEmpty()) {
                continue;
            }
            int score = switch (entry.kind()) {
                case AGREED_PLAN -> {
                    String combined = entry.cue().isEmpty()
                            ? entry.summary()
                            : entry.summary() + " " + entry.cue();
                    int overlap = overlapScore(queryTokens, combined);
                    yield overlap * 10 + (completionOrNext ? 3 : 0);
                }
                case PLAYER_REPORTED -> overlapScore(queryTokens, entry.summary()) * 10;
                case UNSEEN_ITEM -> {
                    if (!currentUnseenId.isEmpty() && currentUnseenId.equals(entry.itemId())) {
                        yield 0;
                    }
                    if (!normalizedHeld.isEmpty() && normalizedHeld.equals(entry.itemId())) {
                        yield 20;
                    }
                    yield overlapScore(queryTokens, entry.summary()) * 10;
                }
                case WITNESSED_RESPAWN -> {
                    if (respawnCue) {
                        yield 15;
                    }
                    if (capturedAtMs > 0L && entry.recordedAtMs() > 0L
                            && capturedAtMs >= entry.recordedAtMs()
                            && capturedAtMs - entry.recordedAtMs() <= RECENT_RESPAWN_RECALL_WINDOW_MS) {
                        yield 12;
                    }
                    yield 0;
                }
                case DEPARTURE_NOTE -> 0;
            };
            if (score > 0) {
                scored.add(new ScoredEntry(entry, score));
            }
        }

        scored.sort(Comparator.comparingInt(ScoredEntry::score).reversed()
                .thenComparing(Comparator.comparingLong((ScoredEntry s) -> s.entry().recordedAtMs()).reversed()));

        for (ScoredEntry candidate : scored) {
            if (selected.size() >= SharedMemoryPort.MAX_RECALLED_ENTRIES) {
                break;
            }
            usedBytes = tryAppend(selected, seenSummaries, usedBytes, candidate.entry());
        }
        return List.copyOf(selected);
    }

    private static int tryAppend(
            List<SharedMemoryEntry> selected,
            Set<String> seenSummaries,
            int usedBytes,
            SharedMemoryEntry entry) {
        if (entry == null || entry.summary().isEmpty()
                || selected.size() >= SharedMemoryPort.MAX_RECALLED_ENTRIES) {
            return usedBytes;
        }
        String dedupKey = entry.kind().name() + "\u0000" + entry.summary().toLowerCase(Locale.ROOT);
        if (seenSummaries.contains(dedupKey)) {
            return usedBytes;
        }
        int entryBytes = ESTIMATED_ENTRY_JSON_OVERHEAD_BYTES
                + entry.summary().getBytes(StandardCharsets.UTF_8).length
                + entry.cue().getBytes(StandardCharsets.UTF_8).length
                + entry.itemId().getBytes(StandardCharsets.UTF_8).length;
        if (usedBytes + entryBytes > SharedMemoryPort.MAX_RECALLED_UTF8_BYTES) {
            return usedBytes;
        }
        seenSummaries.add(dedupKey);
        selected.add(entry);
        return usedBytes + entryBytes;
    }

    private static String lightStem(String word) {
        if (word.length() >= 7 && word.endsWith("ing")) {
            return word.substring(0, word.length() - 3);
        }
        if (word.length() >= 6 && word.endsWith("ed")) {
            return word.substring(0, word.length() - 2);
        }
        if (word.length() >= 6 && word.endsWith("es")) {
            return word.substring(0, word.length() - 2);
        }
        if (word.length() >= 5 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    private static void flushHanBigrams(StringBuilder hanRun, Set<String> tokens) {
        int len = hanRun.length();
        if (len >= 2) {
            for (int i = 0; i < len - 1; i++) {
                String bg = hanRun.substring(i, i + 2);
                if (!ZH_STOP_BIGRAMS.contains(bg)) {
                    tokens.add(bg);
                }
            }
        }
        hanRun.setLength(0);
    }

    private record ScoredEntry(SharedMemoryEntry entry, int score) {}
}
