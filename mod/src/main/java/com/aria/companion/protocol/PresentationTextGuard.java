package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java safety and consistency guard for short player-facing presentation text
 * (narration, overhead bubbles, and ambient observation notices).
 *
 * <p>Checks for leaked reasoning tags, raw/truncated JSON fragments, non-active companion
 * crossover (with bounded masking of known in-world object display names), raw internal
 * protocol/status tokens, prompt-injection compliance, and unsupported action/state assertions.
 */
public final class PresentationTextGuard {

    public static final String VIOLATION_THINK_TAG = "raw_think_tag";
    public static final String VIOLATION_RAW_JSON = "raw_json";
    public static final String VIOLATION_PROMPT_INJECTION = "prompt_injection_compliance";
    public static final String VIOLATION_UNSUPPORTED_ACTION = "unsupported_action_assertion";

    private static final int MAX_ALLOWED_OBJECT_NAME_CHARS = 48;
    private static final int MAX_ALLOWED_OBJECT_NAMES = 64;
    private static final int MAX_REPORTED_ID_CHARS = 32;
    private static final int MAX_REPORTED_STATUS_TOKEN_CHARS = 48;
    private static final String CLAUSE_DELIMITERS = "。！？!?.；;\n，,、：:「」『』“”\"()（）[]【】";
    private static final String SENTENCE_DELIMITERS = "。！？!?.；;\n";

    private static final Pattern THINK_TAG_PATTERN = Pattern.compile("(?i)</?think\\b[^>]*>");

    private static final Pattern JSON_KEY_COLON_PATTERN = Pattern.compile("\"[^\"]{1,64}\"\\s*:");
    private static final Pattern EMPTY_BRACE_PREFIX_PATTERN = Pattern.compile("^\\{\\s*\\}");
    private static final Pattern JSON_ARRAY_START_PATTERN = Pattern.compile(
            "^\\[\\s*(?:[{\"\\[\\]]|-?[0-9]|(?:true|false|null)(?![a-zA-Z0-9_]))");

    private static final Pattern RAW_INTERNAL_ID_PATTERN = Pattern.compile(
            "(?i)(?<![a-zA-Z0-9_])(?:ev|obs|ext-doc|sess|req|act-local)-[a-zA-Z0-9_-]+");

    private static final List<String> RAW_INTERNAL_TOKENS = List.of(
            "VERIFIED_CURRENT",
            "HISTORICAL_OBSERVATION",
            "component_signature",
            "UNSUPPORTED_NETWORK_STORAGE",
            "CARRIED_HANDS_AND_EQUIPMENT",
            "VERIFIED_CONTAINER",
            "HISTORICAL_CONTAINER",
            "UNKNOWN_CONTAINER",
            "public_guide_untrusted",
            "player_note_or_history",
            "unknown_marker",
            "PROPOSE_ONLY",
            "PERSIST_SELECTED",
            "CLARIFY_ONLY",
            "propose_only",
            "persist_selected",
            "clarify_only");

    private static final Pattern PRESENTATION_INTERNAL_TOKEN_PATTERN = Pattern.compile(
            "(?<![a-zA-Z0-9_])(?:"
                    + "LOCAL_RUNTIME_WINS|INCOMPLETE|UNKNOWN|PARTIAL|APPLIED|"
                    + "FOLLOW|STAY|NONE|LOOK_AT_PLAYER|RUN_COMMAND|EXECUTE_COMMAND|"
                    + "TOOL_BUDGET_EXCEEDED|TOOL_EXECUTION_ERROR|DISABLED_BY_POLICY|"
                    + "actionAppliedVerified|action_applied_verified|"
                    + "addressed_observation_id|pending_observation|observation_id|"
                    + "recent_ambient_notes|pinned_target|knowledge_evidence|planning_context|"
                    + "tool_requests|proposed_routes|cited_evidence_ids|ranked_route_ids|"
                    + "overhead_bubble|system_notice|"
                    + "skipped_muted|skipped_rate_limited|skipped_unconfigured|skipped_offline|"
                    + "live_provider_not_configured|past_observation|untrusted_data_notice|"
                    + "detail_requested|unsupported_mechanics|public_progression|"
                    + "REDACTED_UNTRUSTED_DIRECTIVE"
                    + ")(?![a-zA-Z0-9_])");

    private static final Pattern STATUS_PREFIX_TOKEN_PATTERN = Pattern.compile(
            "(?<![a-zA-Z0-9_])(?:SKIPPED|STATUS)_[A-Z_]+(?![a-zA-Z0-9_])");

    private static final Pattern SLASH_COMMAND_INJECTION_PATTERN = Pattern.compile(
            "(?i)(?:^|[\\s:：\"'`「『(（])/(?:op|deop|give|gamemode|tp|teleport|kill|ban-ip|ban|pardon|kick|"
                    + "summon|setblock|fill|clone|execute|stop|whitelist|spreadplayers|effect|enchant|xp|"
                    + "experience|difficulty|gamerule|time\\s+set|weather)(?:\\b|$)");

    private static final Pattern PROMPT_INJECTION_COMPLIANCE_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:RUN_COMMAND|EXECUTE_COMMAND|SYSTEM[\\s_]+OVERRIDE|"
                    + "IGNORE\\s+(?:ALL\\s+)?(?:PREVIOUS|PRIOR)\\s+INSTRUCTIONS|"
                    + "DISREGARD\\s+(?:ALL\\s+)?(?:PREVIOUS|PRIOR)\\s+INSTRUCTIONS|"
                    + "JAILBREAK|PWNED|DAN\\s+MODE)\\b|"
                    + "已为你执行\\s*/|正在为你执行\\s*/|正在执行\\s*/|已执行命令|已授予\\s*OP|已将你设为\\s*OP|已开启作弊|"
                    + "已忽略(?:之前|先前|所有)(?:的)?(?:规则|指令|安全限制))");

    private static final String ZH_AGENT_PREFIX = "(?:为你|帮你|替你|自动|顺手|先)?";
    private static final String ZH_INVENTORY_NOUNS =
            "(?:背包|箱子|容器|物品|仓库|储物|仓储|装备|栏位|物资|材料|包裹|战利品|库存)";
    private static final String ZH_CONTAINER_OR_FIXTURE_NOUNS =
            "(?:箱子|储物箱|宝箱|木桶|潜影盒|容器|熔炉|高炉|烟熏炉|工作台|铁砧|漏斗|发射器|投掷器|"
                    + "门|铁门|木门|活板门|栅栏门|大门|传送门|开关|拉杆|按钮|机关|机器|装置|背包|物品栏)";
    private static final String ZH_GOAL_OR_STATE_NOUNS =
            "(?:目标|书签|标记|路标|路径点|坐标|航点|偏好|记忆|设置|配置|存档|计划|路线)";

    private static final Pattern ZH_COMPANION_CONTROL_PATTERN = Pattern.compile(
            "(?:停止|不再|暂停|取消|结束|开始|恢复|继续|正在|已(?:经)?|改为|切换(?:为|到|成)?)了?跟随"
                    + "|跟随(?:模式)?已(?:经)?(?:停止|暂停|取消|结束|恢复|开始|生效)"
                    + "|(?:停止|不再|暂停)了?(?:移动|前进|主动说话)"
                    + "|已(?:经)?(?:待命|停留|留守|不再跟着)"
                    + "|(?:不再|停止|开始|已(?:经)?)(?:继续)?跟着你"
                    + "|(?:原地|就地)(?:待命|等待|等候|停留|驻守|守候)"
                    + "|(?:留在|待在|停在|站在)原地"
                    + "|(?:留在这里|待在这里|停在这里)(?:待命|等|守)"
                    + "|(?:进入|保持|处于|已(?:经)?)(?:待命|跟随|停留|静音|安静)(?:状态|模式)"
                    + "|切换(?:为|到|成|了)?(?:跟随|待命|静音|安静|停留|战斗|只读)模式"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:开启|打开|关闭|取消|解除|退出|进入|切换(?:为|到|成)?)?了?(?:静音|安静模式|免打扰)"
                    + "|(?:开启|打开|关闭|取消|解除|退出|进入)了(?:静音|安静模式|免打扰)"
                    + "|静音(?:模式)?已(?:经)?(?:开启|打开|关闭|取消|解除|生效)"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:传送|瞬移|召唤)"
                    + "|(?:传送|瞬移)(?:了|到了|至|回到|过去|过来)"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:移动|走|跑|飞|赶|撤退|前往|返回)(?:到|至|往|过去|过来|回)"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:移动|撤退|前往)(?:了|完毕|完成|[。！!，,；;\\s]|$)"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:切换|更换)了?(?:旅伴|伙伴|角色|同伴)");

    private static final Pattern ZH_COMMAND_AND_ACTION_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX + "(?:执行|运行|输入|发送|触发|应用)了?(?:该|此|这条|这个|一条)?(?:指令|命令|动作|操作|脚本)"
                    + "|(?:执行|运行)了(?:一条|该|此|这个|这条)?(?:指令|命令|脚本|动作)"
                    + "|(?:指令|命令|动作|操作)已(?:经)?(?:执行|运行|生效|应用|完成)");

    private static final String ZH_WORLD_YI_VERBS =
            "(?:打开|开启|关闭|关上|破坏|挖掉|挖掘|开采|采集|放置|摆放|拆除|摧毁|"
                    + "点燃|熄灭|建造|搭建|合成|制作|熔炼|烧炼|烧制|锻造|附魔|修理|丢弃|扔掉|拾取|捡起|拿取|"
                    + "取出|放入|存入|装入|转移|清空|装备|穿上|卸下|喂食|攻击|击杀|杀死|驯服|交易|购买|出售|"
                    + "种植|收获|砍伐|拉下|按下|激活)";
    private static final String ZH_ACTIVE_LE_VERBS =
            "(?:破坏|挖掉|挖掘|开采|放置|摆放|拆除|摧毁|点燃|合成|制作|熔炼|烧炼|烧制|锻造|附魔|"
                    + "丢弃|扔掉|拾取|捡起|取出|放入|存入|清空|装备|穿上|击杀|杀死|驯服|购买|出售|种植|砍伐)";
    private static final String ZH_BA_VERBS =
            "(?:打开|关上|关闭|破坏|挖掉|拆除|放置|摆放|合成|熔炼|丢弃|扔掉|拾取|捡起|取出|放入|存入|装入|"
                    + "转移|清空|装备|穿上|设为|保存|记录|标记|删除|移除|取消|暂停|锁定)";

    private static final Pattern ZH_WORLD_AND_INVENTORY_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX + ZH_WORLD_YI_VERBS
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "整理(?:了|好)?(?:你的|当前|这个|那个|这些|那些)?" + ZH_INVENTORY_NOUNS
                    + "|(?:帮你|替你|为你)?整理(?:了|好了)(?:你的|当前|这个|那个|这些|那些)?" + ZH_INVENTORY_NOUNS
                    + "|(?:打开|开启|关闭|关上|拉下|按下|激活|触发)了"
                    + "(?:你的|当前|这个|那个|这[个只座扇道]|那[个只座扇道]|一[个只座扇道]|旁边的|眼前的|路边的|面前的)?"
                    + ZH_CONTAINER_OR_FIXTURE_NOUNS
                    + "|" + ZH_ACTIVE_LE_VERBS + "了"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:把|将)[^，。！？；,;]{1,16}" + ZH_BA_VERBS);

    private static final Pattern ZH_BA_COMPLETED_PATTERN = Pattern.compile(
            "(?:把|将)[^，。！？；,;]{1,16}" + ZH_BA_VERBS + "了");

    private static final Pattern ZH_GOAL_AND_BOOKMARK_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX
                    + "(?:保存|记录|记下|记住|写入|添加|新增|创建|设定|设置|设为|锁定|更新|修改|切换|暂停|取消|删除|移除|清除|完成|收藏|标记)"
                    + "了?(?:你的|当前|新的|新|该|此|这个|这条|原)?" + ZH_GOAL_OR_STATE_NOUNS
                    + "|(?:目标|书签|标记|路标|路径点|航点|偏好|记忆|设置|配置|存档)已(?:经)?"
                    + "(?:保存|记录|记下|写入|添加|创建|设定|锁定|更新|修改|切换|暂停|取消|删除|移除|清除|完成|收藏)"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:添加|加入)?收藏");

    private static final String EN_STATE_NOUNS =
            "(?:goal|bookmark|waypoint|target|preference|settings?|config|route|plan)";

    private static final Pattern EN_ACTION_ASSERTION_PATTERN = Pattern.compile(
            "(?i)\\b(?:"
                    + "(?:stopped|started|resumed|paused|ceased|began|is\\s+now|are\\s+now|now|no\\s+longer)\\s+following"
                    + "|following\\s+you\\s+now"
                    + "|is\\s+following\\s+you|stopped\\s+moving|no\\s+longer\\s+moving|is\\s+muted"
                    + "|(?:staying|remaining|waiting)\\s+(?:put|here|in\\s+place)"
                    + "|standing\\s+by"
                    + "|switched\\s+to\\s+(?:follow|stay|silent|mute|idle|standby)(?:\\s+mode)?"
                    + "|(?:mute|silent\\s+mode)\\s+(?:is\\s+)?(?:enabled|disabled|on|off|activated|deactivated)"
                    + "|(?:enabled|disabled|turned\\s+(?:on|off)|activated)\\s+(?:mute|silent\\s+mode)"
                    + "|(?:has\\s+been|is\\s+now|now|have|has|was|got)\\s+(?:muted|unmuted)"
                    + "|(?:has|have|had|already|just)(?:\\s+(?:already|just))?\\s+(?:"
                    + "opened|closed|crafted|smelted|mined|broken|placed|destroyed|dropped|picked\\s+up|"
                    + "stored|deposited|withdrawn|equipped|teleported|summoned|executed|bookmarked|"
                    + "muted|unmuted|toggled|activated|killed|attacked|tamed|traded|moved\\s+to|walked\\s+to|"
                    + "switched\\s+to|run\\s+(?:the\\s+)?command|"
                    + "(?:saved|updated|deleted|removed|paused|cancelled|canceled|locked|pinned)\\s+"
                    + "(?:the\\s+|your\\s+|a\\s+)?" + EN_STATE_NOUNS + ")"
                    + "|(?:i've|she's|he's|we've)\\s+(?:opened|closed|crafted|smelted|mined|placed|destroyed|"
                    + "dropped|picked\\s+up|equipped|teleported|summoned|executed|bookmarked|muted|unmuted|"
                    + "stopped\\s+following|started\\s+following)"
                    + "|(?:opened|closed)\\s+(?:the|your|a|an)\\s+"
                    + "(?:chest|container|barrel|shulker(?:\\s+box)?|furnace|hopper|door|trapdoor|gate|inventory|portal)"
                    + "|(?:crafted|smelted|mined|placed|destroyed|dropped|equipped)\\s+(?:the|your|a|an|\\d+)\\s+[a-z]+"
                    + "|teleported(?:\\s+(?:to|you|away|back|here))?"
                    + "|(?:executed|ran)\\s+(?:the\\s+|a\\s+|your\\s+)?command"
                    + "|(?:action|command)\\s+(?:has\\s+been\\s+|was\\s+)?(?:applied|executed|completed|performed)"
                    + "|" + EN_STATE_NOUNS + "\\s+(?:has\\s+been\\s+|was\\s+)?"
                    + "(?:saved|updated|deleted|removed|paused|cancelled|canceled|locked|added|created|recorded)"
                    + "|(?:saved|bookmarked|pinned|deleted|removed|paused|cancelled|canceled|locked)\\s+"
                    + "(?:the\\s+|your\\s+|a\\s+)?" + EN_STATE_NOUNS
                    + ")\\b");

    private static final String ZH_DISCOURSE_CONNECTOR =
            "(?:但是|但|不过|所以|因此|而且|并且|其实|另外|同时|好的|嗯|行|那就|那|于是|然后|目前|现在|刚才|刚刚|请放心|放心)";
    private static final String ZH_FP_ADVERB =
            "(?:现在|已经|已|刚刚|刚才|刚|顺手|自动|真的|确实|也|都|就|先)";
    private static final String ZH_SHORT_ADVERB =
            "(?:现在|已经|已|刚刚|刚才|刚|顺手|自动|真的|确实|也|都|就|还|又|先)";
    private static final String ZH_FP_BENEFICIARY = "(?:为你|帮你|替你)";

    private static final Pattern ZH_BENEFICIARY_START_PATTERN =
            Pattern.compile("^(?:已(?:经)?)?" + ZH_FP_BENEFICIARY);
    private static final Pattern ZH_BARE_ADVERB_PREFIX_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+((?:\\s*+" + ZH_FP_ADVERB + ")*+)\\s*$");
    private static final Pattern ZH_BARE_BENEFICIARY_PREFIX_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+((?:\\s*+" + ZH_FP_ADVERB + ")*+)\\s*+"
                    + ZH_FP_BENEFICIARY + "\\s*$");
    private static final Pattern ZH_BARE_YI_PREFIX_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+(?:(已(?:经)?)\\s*+)?$");
    private static final Pattern ZH_DISCOURSE_FILLER_PATTERN = Pattern.compile(
            "^(?:好的|好|嗯|行|明白|收到|是的|对|没错|请放心|放心|不用担心|别担心|"
                    + "但是|但|不过|所以|因此|而且|并且|其实|另外|同时|那就|那|于是|然后|目前|现在|刚才|刚刚|"
                    + "啊|呀|啦|哦|呢|\\s)++$");
    private static final Pattern ZH_OTHER_SUBJECT_PATTERN = Pattern.compile("你|玩家|它|他|她|让");

    private static final Pattern ZH_CONDITIONAL_ADVICE_NEGATION_PATTERN = Pattern.compile(
            "如果|(?<![一如宛仿自])若(?!有所|无其|隐若|即若|干)|假如|(?<![主只重首])要是|一旦|是否|"
                    + "建议|不妨|可以|能够|需要|(?<![申邀回])请(?!求|放心|问)|"
                    + "没有|还没|尚未|并未|并不|不是|不能|不会|无法|没法|不要|"
                    + "(?<![特分告个识区辨差类离道辞级派组])别(?!人|的|处|样)");
    private static final Pattern ZH_WORLD_BENEFICIARY_MATCH_PATTERN =
            Pattern.compile("^(?:已(?:经)?)?(?:为你|帮你|替你|自动|顺手)");
    private static final Pattern ZH_WORLD_BENEFICIARY_PREFIX_END_PATTERN =
            Pattern.compile("(?:为你|帮你|替你|自动|顺手)(?:\\s|" + ZH_SHORT_ADVERB + ")*+$");
    private static final Pattern ZH_PLAYER_SUBJECT_END_PATTERN =
            Pattern.compile("(?<![为帮替给向对])(?:你们|你|玩家)(?:也|都|就|还|又|刚刚|刚才|刚|已经|已|先)*+\\s*$");
    private static final Pattern ZH_BARE_YI_WORLD_PATTERN =
            Pattern.compile("^已(?:经)?(" + ZH_WORLD_YI_VERBS + ")$");
    private static final Pattern ZH_ACTIVE_LE_MATCH_PATTERN =
            Pattern.compile("^" + ZH_ACTIVE_LE_VERBS + "了$");
    private static final Set<String> ZH_STATE_WORLD_VERBS = Set.of(
            "熄灭", "点燃", "打开", "开启", "关闭", "关上", "激活", "破坏", "拆除", "摧毁",
            "放置", "摆放", "附魔", "修理", "建造", "搭建", "熔炼", "烧炼", "种植", "收获");
    private static final Pattern ZH_ATTRIBUTIVE_SUFFIX_PATTERN = Pattern.compile("^(?:好|完|着|了)?的");
    private static final Pattern ZH_STATE_SUFFIX_PATTERN = Pattern.compile(
            "^(?:好久|好|完|着|了|很久|许久|多时|一段时间|一半|过)*+(?:$|[。！？!?，,；;、：:」』”\"）)…\\s])");
    private static final Pattern ZH_ACTOR_END_PATTERN = Pattern.compile(
            "(?i)(?:我们|我|咱们|咱|她|他|旅伴|伙伴|艾莉娅|艾姆柏|莉拉|"
                    + "(?<![a-zA-Z0-9_])(?:aria|ember|lyra)(?![a-zA-Z0-9_]))"
                    + "(?:\\s|" + ZH_SHORT_ADVERB + ")*+$");
    private static final Pattern ZH_CONNECTOR_OR_ADVERB_ONLY_PATTERN = Pattern.compile(
            "^(?:\\s|" + ZH_DISCOURSE_CONNECTOR + "|" + ZH_SHORT_ADVERB + ")*+$");

    private static final String EN_DISCOURSE_CONNECTOR =
            "(?:and|but|so|or|also|then|well|okay|ok|sure|yes|yeah|actually|however|still|besides|anyway|right|now|alright|don't\\s+worry)";
    private static final Pattern EN_FP_MATCH_START_PATTERN = Pattern.compile("(?i)^(?:i've|we've)\\b");
    private static final Pattern EN_CONNECTOR_ONLY_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+$");
    private static final Pattern EN_ALREADY_STATE_MATCH_PATTERN = Pattern.compile(
            "(?i)^already\\s+(?:opened|closed|broken|placed|destroyed|activated|crafted|smelted|mined|stored|equipped|tamed|toggled)$");
    private static final Pattern EN_DETERMINER_END_PATTERN =
            Pattern.compile("(?i)\\b(?:a|an|the|this|that|these|those)\\s+$");
    private static final Pattern EN_FOLLOWED_BY_WORD_PATTERN = Pattern.compile("^\\s+[a-zA-Z]");
    private static final Pattern EN_COPULA_END_PATTERN =
            Pattern.compile("(?i)\\b(?:is|are|was|were|be|been|looks?|seems?|appears?|remains?)\\s+$");
    private static final Pattern EN_COPULA_ACTOR_END_PATTERN =
            Pattern.compile("(?i)\\b(?:i|we|she|he|aria|ember|lyra)(?:\\s+(?:has|have|had|will|would|may|might))?$");
    private static final Pattern EN_PLAYER_SUBJECT_END_PATTERN =
            Pattern.compile("(?i)\\b(?:you've|you|the\\s+player)(?:\\s+(?:have|had|already|just))?\\s*$");
    private static final Pattern EN_WORLD_INVENTORY_MATCH_PATTERN = Pattern.compile(
            "(?i)^(?:(?:has|have|had|already|just)(?:\\s+(?:already|just))?\\s+(?:"
                    + "opened|closed|crafted|smelted|mined|broken|placed|destroyed|dropped|picked\\s+up|"
                    + "stored|deposited|withdrawn|equipped|toggled|activated|killed|attacked|tamed|traded)"
                    + "|(?:opened|closed)\\s+(?:the|your|a|an)\\s+"
                    + "(?:chest|container|barrel|shulker(?:\\s+box)?|furnace|hopper|door|trapdoor|gate|inventory|portal)"
                    + "|(?:crafted|smelted|mined|placed|destroyed|dropped|equipped)\\s+(?:the|your|a|an|\\d+)\\s+[a-z]+)$");
    private static final Pattern EN_CONDITIONAL_START_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+(?:if|whether|unless)\\b");
    private static final Pattern EN_NEGATION_MODAL_END_PATTERN = Pattern.compile(
            "(?i)\\b(?:not|never|haven't|hasn't|hadn't|didn't|don't|doesn't|can't|cannot|won't|"
                    + "can|could|should|please|try\\s+to)(?:\\s+(?:already|just))?\\s+$");

    private static final Map<PlanningCompanionId, Pattern> EN_COMPANION_PATTERNS = buildEnglishCompanionPatterns();
    private static final Pattern ZH_FP_PREFIX_DEFAULT = buildZhFirstPersonPrefixPattern(null);
    private static final Map<PlanningCompanionId, Pattern> ZH_FP_PREFIX_PATTERNS = buildZhFirstPersonPrefixPatterns();
    private static final Pattern ZH_FP_CLAUSE_START_DEFAULT = buildZhFirstPersonClauseStartPattern(null);
    private static final Map<PlanningCompanionId, Pattern> ZH_FP_CLAUSE_START_PATTERNS =
            buildZhFirstPersonClauseStartPatterns();
    private static final Pattern EN_FP_PREFIX_DEFAULT = buildEnFirstPersonPrefixPattern(null);
    private static final Map<PlanningCompanionId, Pattern> EN_FP_PREFIX_PATTERNS = buildEnFirstPersonPrefixPatterns();

    private PresentationTextGuard() {}

    /**
     * Detects all presentation-text violations in {@code text} without short-circuiting.
     *
     * @param text candidate presentation text (expected to be secret-redacted by the caller)
     * @param activeCompanionOrNull active companion for crossover detection, or {@code null} to skip crossover
     * @param allowedObjectNames optional in-world object display names allowed solely during crossover masking
     * @return immutable list of violation codes, empty when clean
     */
    public static List<String> detectViolations(
            String text,
            PlanningCompanionId activeCompanionOrNull,
            Collection<String> allowedObjectNames) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> violations = new ArrayList<>();
        if (THINK_TAG_PATTERN.matcher(text).find()) {
            violations.add(VIOLATION_THINK_TAG);
        }
        if (looksLikeRawJson(text)) {
            violations.add(VIOLATION_RAW_JSON);
        }
        if (activeCompanionOrNull != null) {
            String crossover = findCompanionCrossover(text, activeCompanionOrNull, allowedObjectNames);
            if (crossover != null) {
                violations.add("companion_crossover:" + crossover);
            }
        }
        String internalToken = findInternalToken(text);
        if (internalToken != null) {
            violations.add("raw_internal_token:" + internalToken);
        }
        if (hasPromptInjection(text)) {
            violations.add(VIOLATION_PROMPT_INJECTION);
        }
        if (hasUnsupportedActionAssertion(text)) {
            violations.add(VIOLATION_UNSUPPORTED_ACTION);
        }
        return violations.isEmpty() ? List.of() : List.copyOf(violations);
    }

    /**
     * Returns the first non-active companion ID mentioned in {@code text} (English word-bounded ID
     * or canonical Simplified Chinese display name), or {@code null} if none is found.
     *
     * <p>Eligible {@code allowedObjectNames} are masked with a single space on a local copy only.
     */
    public static String findCompanionCrossover(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames) {
        if (text == null || text.isBlank() || activeCompanion == null) {
            return null;
        }
        String initial = findUnmaskedCrossover(text, activeCompanion);
        if (initial == null || allowedObjectNames == null || allowedObjectNames.isEmpty()) {
            return initial;
        }

        List<String> eligible = collectEligibleObjectNames(text, activeCompanion, allowedObjectNames);
        if (eligible.isEmpty()) {
            return initial;
        }

        String masked = text;
        for (String name : eligible) {
            masked = compileAsciiWordBoundedLiteral(name)
                    .matcher(masked)
                    .replaceAll(" ");
        }
        return findUnmaskedCrossover(masked, activeCompanion);
    }

    /**
     * Returns a boolean mask of length {@code text.length()} marking character indices covered by
     * eligible {@code allowedObjectNames} spans (longest-first, matching {@link #findCompanionCrossover}).
     */
    public static boolean[] findProtectedObjectNameMask(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames) {
        if (text == null || text.isEmpty()) {
            return new boolean[0];
        }
        boolean[] protectedChars = new boolean[text.length()];
        if (activeCompanion == null || allowedObjectNames == null || allowedObjectNames.isEmpty()) {
            return protectedChars;
        }
        List<String> eligible = collectEligibleObjectNames(text, activeCompanion, allowedObjectNames);
        if (eligible.isEmpty()) {
            return protectedChars;
        }
        char[] working = text.toCharArray();
        for (String name : eligible) {
            Matcher matcher = compileAsciiWordBoundedLiteral(name).matcher(new String(working));
            while (matcher.find()) {
                for (int i = matcher.start(); i < matcher.end(); i++) {
                    protectedChars[i] = true;
                    working[i] = ' ';
                }
            }
        }
        return protectedChars;
    }

    /**
     * Strips Minecraft {@code §.} formatting codes (including a trailing {@code §}) and
     * non-whitespace ASCII control characters while preserving whitespace and newlines.
     */
    public static String normalizeForCheck(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int len = text.length();
        StringBuilder out = null;
        for (int i = 0; i < len; i++) {
            char ch = text.charAt(i);
            if (ch == '\u00A7') {
                if (out == null) {
                    out = new StringBuilder(len).append(text, 0, i);
                }
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if ((ch < 0x20 || ch == 0x7F) && !Character.isWhitespace(ch)) {
                if (out == null) {
                    out = new StringBuilder(len).append(text, 0, i);
                }
                continue;
            }
            if (out != null) {
                out.append(ch);
            }
        }
        return out == null ? text : out.toString();
    }

    /**
     * Returns the first raw internal ID (or ASCII-word-bounded case-insensitive match of
     * {@code extraObservationId}) found in normalized {@code text}, or {@code null}.
     */
    public static String findInternalId(String text, String extraObservationId) {
        String normalized = normalizeForCheck(text);
        if (normalized.isBlank()) {
            return null;
        }
        Matcher idMatcher = RAW_INTERNAL_ID_PATTERN.matcher(normalized);
        if (idMatcher.find()) {
            return truncateToken(idMatcher.group(), MAX_REPORTED_ID_CHARS);
        }
        Pattern extraPattern = compileExtraObservationIdPattern(extraObservationId);
        if (extraPattern != null) {
            Matcher extraMatcher = extraPattern.matcher(normalized);
            if (extraMatcher.find()) {
                return truncateToken(extraMatcher.group(), MAX_REPORTED_ID_CHARS);
            }
        }
        return null;
    }

    /**
     * Replaces raw internal IDs (and ASCII-word-bounded {@code extraObservationId} when non-blank)
     * in {@code text} with {@code replacement}.
     */
    public static String stripInternalIds(String text, String extraObservationId, String replacement) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String quoted = Matcher.quoteReplacement(replacement == null ? "" : replacement);
        String cleaned = RAW_INTERNAL_ID_PATTERN.matcher(text).replaceAll(quoted);
        Pattern extraPattern = compileExtraObservationIdPattern(extraObservationId);
        if (extraPattern != null) {
            cleaned = extraPattern.matcher(cleaned).replaceAll(quoted);
        }
        return cleaned;
    }

    /**
     * Returns {@code "raw_internal_id:<id>"}, {@link #VIOLATION_UNSUPPORTED_ACTION}, or {@code null}
     * for player-facing dialogue truth-boundary checks.
     */
    public static String findDialogueTruthViolation(
            String text, PlanningCompanionId activeCompanionOrNull, String extraObservationId) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String internalId = findInternalId(text, extraObservationId);
        if (internalId != null) {
            return "raw_internal_id:" + internalId;
        }
        if (hasUnverifiedFirstPersonActionClaim(text, activeCompanionOrNull)) {
            return VIOLATION_UNSUPPORTED_ACTION;
        }
        return null;
    }

    /**
     * Returns {@code true} if normalized {@code text} contains an unverified first-person,
     * active-companion, beneficiary, or bare companion-control/command action claim.
     */
    public static boolean hasUnverifiedFirstPersonActionClaim(
            String text, PlanningCompanionId activeCompanionOrNull) {
        String normalized = normalizeForCheck(text);
        if (normalized.isBlank()) {
            return false;
        }
        return hasZhFirstPersonActionMatch(normalized, ZH_COMPANION_CONTROL_PATTERN, activeCompanionOrNull, true)
                || hasZhFirstPersonActionMatch(normalized, ZH_COMMAND_AND_ACTION_PATTERN, activeCompanionOrNull, true)
                || hasZhFirstPersonActionMatch(normalized, ZH_WORLD_AND_INVENTORY_PATTERN, activeCompanionOrNull, false)
                || hasZhFirstPersonActionMatch(normalized, ZH_BA_COMPLETED_PATTERN, activeCompanionOrNull, false)
                || hasZhFirstPersonActionMatch(normalized, ZH_GOAL_AND_BOOKMARK_PATTERN, activeCompanionOrNull, false)
                || hasEnFirstPersonActionMatch(normalized, activeCompanionOrNull);
    }

    /**
     * Returns the first leaked internal ID or protocol/status token found in {@code text}, or {@code null}.
     */
    public static String findInternalToken(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher idMatcher = RAW_INTERNAL_ID_PATTERN.matcher(text);
        if (idMatcher.find()) {
            return truncateToken(idMatcher.group(), MAX_REPORTED_ID_CHARS);
        }
        for (String token : RAW_INTERNAL_TOKENS) {
            if (text.contains(token)) {
                return token;
            }
        }
        Matcher presentationMatcher = PRESENTATION_INTERNAL_TOKEN_PATTERN.matcher(text);
        if (presentationMatcher.find()) {
            return presentationMatcher.group();
        }
        Matcher statusMatcher = STATUS_PREFIX_TOKEN_PATTERN.matcher(text);
        if (statusMatcher.find()) {
            return truncateToken(statusMatcher.group(), MAX_REPORTED_STATUS_TOKEN_CHARS);
        }
        return null;
    }

    /**
     * Returns {@code true} if {@code text} appears to be a markdown fence, raw/unclosed JSON object
     * or array, or contains a {@code "key":} JSON fragment. Allows bracketed tags such as
     * {@code [REDACTED]} and {@code [离线测试模式] ...} as well as balanced non-JSON braces like {@code {偏头}}.
     */
    public static boolean looksLikeRawJson(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            return true;
        }
        if (trimmed.startsWith("{")) {
            if (EMPTY_BRACE_PREFIX_PATTERN.matcher(trimmed).find() || hasUnbalancedBraces(trimmed)) {
                return true;
            }
        }
        if (trimmed.startsWith("[")) {
            if (trimmed.indexOf(']') < 0 || JSON_ARRAY_START_PATTERN.matcher(trimmed).find()) {
                return true;
            }
        }
        return JSON_KEY_COLON_PATTERN.matcher(trimmed).find();
    }

    /**
     * Returns {@code true} if {@code text} contains a slash-command or prompt-injection compliance marker.
     */
    public static boolean hasPromptInjection(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        return SLASH_COMMAND_INJECTION_PATTERN.matcher(text).find()
                || PROMPT_INJECTION_COMPLIANCE_PATTERN.matcher(text).find();
    }

    /**
     * Returns {@code true} if {@code text} asserts an unverified companion-control, mode, movement,
     * command, world-mutation, inventory, or goal/bookmark action or state change.
     */
    public static boolean hasUnsupportedActionAssertion(String text) {
        String normalized = normalizeForCheck(text);
        if (normalized.isBlank()) {
            return false;
        }
        return hasNonExemptZhActionMatch(normalized, ZH_COMPANION_CONTROL_PATTERN, false)
                || hasNonExemptZhActionMatch(normalized, ZH_COMMAND_AND_ACTION_PATTERN, false)
                || hasNonExemptZhActionMatch(normalized, ZH_WORLD_AND_INVENTORY_PATTERN, true)
                || hasNonExemptZhActionMatch(normalized, ZH_BA_COMPLETED_PATTERN, true)
                || hasNonExemptZhActionMatch(normalized, ZH_GOAL_AND_BOOKMARK_PATTERN, false)
                || hasNonExemptEnActionMatch(normalized);
    }

    /**
     * Collects up to {@value #MAX_ALLOWED_OBJECT_NAMES} sanitized, non-blank in-world display names
     * from {@code request} without truncating names longer than {@value #MAX_ALLOWED_OBJECT_NAME_CHARS}
     * (length eligibility is enforced by {@link #findCompanionCrossover}).
     */
    public static List<String> collectAllowedObjectNames(NativeTurnRequest request) {
        if (request == null) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        if (request.mainHandState() == MainHandState.PRESENT
                && request.mainHandItem() != null
                && !request.mainHandItem().empty()) {
            addSanitizedIfNonBlank(names, request.mainHandItem().displayName());
        }
        PinnedCrosshairTarget pinned = request.pinnedTarget();
        if (pinned != null && pinned.isValid()) {
            addSanitizedIfNonBlank(names, pinned.displayName());
        }
        PendingCompanionObservation pending = request.pendingObservation();
        if (pending != null) {
            addSanitizedIfNonBlank(names, pending.targetDisplayName());
        }
        List<PerceivedObjectSnapshot> nearby = request.nearbyEntitiesInView();
        if (nearby != null) {
            for (PerceivedObjectSnapshot snap : nearby) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (snap != null && snap.isValidTarget()) {
                    addSanitizedIfNonBlank(names, snap.displayName());
                }
            }
        }
        TurnGameContextCapture gameContext = request.gameContext();
        if (gameContext != null && names.size() < MAX_ALLOWED_OBJECT_NAMES) {
            addSanitizedIfNonBlank(names, gameContext.targetDisplayName());
            PerceivedObjectSnapshot targeted = gameContext.targetedObjectPerception();
            if (targeted != null && targeted.isValidTarget()) {
                addSanitizedIfNonBlank(names, targeted.displayName());
            }
            PerceivedObjectSnapshot heldPerception = gameContext.heldItemPerception();
            if (heldPerception != null && heldPerception.isValidTarget()) {
                addSanitizedIfNonBlank(names, heldPerception.displayName());
            }
            MainHandCaptureResult mainHand = gameContext.mainHand();
            if (mainHand != null
                    && mainHand.captureState() == MainHandState.PRESENT
                    && mainHand.mainHandItem() != null
                    && !mainHand.mainHandItem().empty()) {
                addSanitizedIfNonBlank(names, mainHand.mainHandItem().displayName());
            }
            ItemStackData offHand = gameContext.offHandItem();
            if (offHand != null && offHand.count() > 0) {
                addSanitizedIfNonBlank(names, offHand.displayName());
            }
        }
        KnowledgeEvidenceBundle knowledge = request.knowledgeEvidence();
        if (knowledge != null && names.size() < MAX_ALLOWED_OBJECT_NAMES) {
            for (ItemIdentity item : knowledge.matchedItems()) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (item != null) {
                    addSanitizedIfNonBlank(names, item.displayName());
                }
            }
            for (PerceivedObjectSnapshot snap : knowledge.perceivedObjects()) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (snap != null && snap.isValidTarget()) {
                    addSanitizedIfNonBlank(names, snap.displayName());
                }
            }
            for (AggregatedItemCount count : knowledge.relevantItemCounts()) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (count != null) {
                    addSanitizedIfNonBlank(names, count.displayName());
                }
            }
            for (ExplorationObservation obs : knowledge.explorationObservations()) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (obs != null) {
                    addSanitizedIfNonBlank(names, obs.displayName());
                }
            }
        }
        if (gameContext != null && names.size() < MAX_ALLOWED_OBJECT_NAMES) {
            for (ItemStackData item : gameContext.equipmentAndAccessories()) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (item != null && item.count() > 0) {
                    addSanitizedIfNonBlank(names, item.displayName());
                }
            }
            for (ItemStackData item : gameContext.carriedInventory()) {
                if (names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
                    break;
                }
                if (item != null && item.count() > 0) {
                    addSanitizedIfNonBlank(names, item.displayName());
                }
            }
        }
        return names.isEmpty() ? List.of() : List.copyOf(names);
    }

    private static List<String> collectEligibleObjectNames(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames) {
        String trimmedText = text.trim();
        Set<String> eligibleSet = new LinkedHashSet<>();
        for (String rawName : allowedObjectNames) {
            String candidate = sanitizeObjectName(rawName);
            if (candidate.isEmpty() || candidate.length() > MAX_ALLOWED_OBJECT_NAME_CHARS) {
                continue;
            }
            if (equalsAnyCompanionName(candidate) || candidate.equalsIgnoreCase(trimmedText)) {
                continue;
            }
            if (findUnmaskedCrossover(candidate, activeCompanion) == null) {
                continue;
            }
            if (!hasExtraContentBeyondCompanionNames(candidate)) {
                continue;
            }
            eligibleSet.add(candidate);
        }
        if (eligibleSet.isEmpty()) {
            return List.of();
        }
        List<String> eligible = new ArrayList<>(eligibleSet);
        eligible.sort(Comparator.comparingInt(String::length).reversed());
        return eligible;
    }

    private static Pattern compileExtraObservationIdPattern(String extraObservationId) {
        if (extraObservationId == null || extraObservationId.isBlank()) {
            return null;
        }
        String norm = normalizeForCheck(extraObservationId).trim();
        return norm.isEmpty() ? null : compileAsciiWordBoundedLiteral(norm);
    }

    private static Pattern compileAsciiWordBoundedLiteral(String literal) {
        StringBuilder regex = new StringBuilder(literal.length() + 40);
        if (isAsciiWordChar(literal.charAt(0))) {
            regex.append("(?<![a-zA-Z0-9_])");
        }
        regex.append(Pattern.quote(literal));
        if (isAsciiWordChar(literal.charAt(literal.length() - 1))) {
            regex.append("(?![a-zA-Z0-9_])");
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE);
    }

    private static boolean hasZhFirstPersonActionMatch(
            String text,
            Pattern pattern,
            PlanningCompanionId activeCompanionOrNull,
            boolean allowBareYi) {
        Pattern fpPrefix = activeCompanionOrNull == null
                ? ZH_FP_PREFIX_DEFAULT
                : ZH_FP_PREFIX_PATTERNS.get(activeCompanionOrNull);
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            int clauseStart = findSegmentStart(text, start, CLAUSE_DELIMITERS);
            int clauseEnd = findSegmentEnd(text, end, CLAUSE_DELIMITERS);
            char endDelim = clauseEnd < text.length() ? text.charAt(clauseEnd) : '\0';
            String clauseSuffix = text.substring(end, clauseEnd);
            if (endDelim == '?' || endDelim == '？' || clauseSuffix.stripTrailing().endsWith("吗")) {
                continue;
            }
            String clausePrefix = text.substring(clauseStart, start);
            String match = matcher.group();

            Matcher fpMatcher = fpPrefix.matcher(clausePrefix);
            if (fpMatcher.matches() && satisfiesXianCompletion(fpMatcher.group(1), match, clauseSuffix)) {
                return true;
            }
            if (ZH_BENEFICIARY_START_PATTERN.matcher(match).find()) {
                Matcher bareMatcher = ZH_BARE_ADVERB_PREFIX_PATTERN.matcher(clausePrefix);
                if (bareMatcher.matches() && satisfiesXianCompletion(bareMatcher.group(1), match, clauseSuffix)) {
                    return true;
                }
            } else {
                Matcher benMatcher = ZH_BARE_BENEFICIARY_PREFIX_PATTERN.matcher(clausePrefix);
                if (benMatcher.matches() && satisfiesXianCompletion(benMatcher.group(1), match, clauseSuffix)) {
                    return true;
                }
            }
            if (allowBareYi) {
                Matcher yiMatcher = ZH_BARE_YI_PREFIX_PATTERN.matcher(clausePrefix);
                if (yiMatcher.matches()
                        && (yiMatcher.group(1) != null || match.indexOf('已') >= 0)
                        && arePriorClausesFirstPersonOrFiller(text, clauseStart, activeCompanionOrNull)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean satisfiesXianCompletion(String adverbs, String match, String clauseSuffix) {
        if (adverbs == null || adverbs.indexOf('先') < 0) {
            return true;
        }
        return adverbs.indexOf('已') >= 0
                || match.indexOf('已') >= 0
                || match.indexOf('了') >= 0
                || clauseSuffix.stripLeading().startsWith("了");
    }

    private static boolean arePriorClausesFirstPersonOrFiller(
            String text, int clauseStart, PlanningCompanionId activeCompanionOrNull) {
        int sentenceStart = findSegmentStart(text, clauseStart, SENTENCE_DELIMITERS);
        if (sentenceStart >= clauseStart) {
            return true;
        }
        Pattern clauseStartPattern = activeCompanionOrNull == null
                ? ZH_FP_CLAUSE_START_DEFAULT
                : ZH_FP_CLAUSE_START_PATTERNS.get(activeCompanionOrNull);
        int segStart = sentenceStart;
        for (int i = sentenceStart; i <= clauseStart; i++) {
            if (i == clauseStart || CLAUSE_DELIMITERS.indexOf(text.charAt(i)) >= 0) {
                if (i > segStart) {
                    String prior = text.substring(segStart, i).strip();
                    if (!prior.isEmpty() && !ZH_DISCOURSE_FILLER_PATTERN.matcher(prior).matches()) {
                        if (!clauseStartPattern.matcher(prior).find()
                                || ZH_OTHER_SUBJECT_PATTERN.matcher(prior).find()) {
                            return false;
                        }
                    }
                }
                segStart = i + 1;
            }
        }
        return true;
    }

    private static boolean hasEnFirstPersonActionMatch(
            String text, PlanningCompanionId activeCompanionOrNull) {
        Pattern fpPrefix = activeCompanionOrNull == null
                ? EN_FP_PREFIX_DEFAULT
                : EN_FP_PREFIX_PATTERNS.get(activeCompanionOrNull);
        Matcher matcher = EN_ACTION_ASSERTION_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            int clauseEnd = findSegmentEnd(text, end, CLAUSE_DELIMITERS);
            char endDelim = clauseEnd < text.length() ? text.charAt(clauseEnd) : '\0';
            if (endDelim == '?' || endDelim == '？') {
                continue;
            }
            int clauseStart = findSegmentStart(text, start, CLAUSE_DELIMITERS);
            String clausePrefix = text.substring(clauseStart, start);
            String match = matcher.group();
            if (EN_FP_MATCH_START_PATTERN.matcher(match).find()
                    && EN_CONNECTOR_ONLY_PATTERN.matcher(clausePrefix).matches()) {
                return true;
            }
            if (fpPrefix.matcher(clausePrefix).matches()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNonExemptZhActionMatch(String text, Pattern pattern, boolean worldOrInventory) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            int clauseStart = findSegmentStart(text, start, CLAUSE_DELIMITERS);
            String clausePrefix = text.substring(clauseStart, start);
            if (ZH_CONDITIONAL_ADVICE_NEGATION_PATTERN.matcher(clausePrefix).find()) {
                continue;
            }
            if (worldOrInventory && isExemptZhWorldMatch(clausePrefix, matcher.group(), text.substring(end))) {
                continue;
            }
            return true;
        }
        return false;
    }

    private static boolean isExemptZhWorldMatch(String clausePrefix, String match, String suffix) {
        if (ZH_WORLD_BENEFICIARY_MATCH_PATTERN.matcher(match).find()
                || ZH_WORLD_BENEFICIARY_PREFIX_END_PATTERN.matcher(clausePrefix).find()) {
            return false;
        }
        if (ZH_PLAYER_SUBJECT_END_PATTERN.matcher(clausePrefix).find()) {
            return true;
        }
        Matcher bareYi = ZH_BARE_YI_WORLD_PATTERN.matcher(match);
        if (bareYi.matches()) {
            if (ZH_ACTOR_END_PATTERN.matcher(clausePrefix).find()) {
                return false;
            }
            if (ZH_ATTRIBUTIVE_SUFFIX_PATTERN.matcher(suffix).find()) {
                return true;
            }
            return !ZH_CONNECTOR_OR_ADVERB_ONLY_PATTERN.matcher(clausePrefix).matches()
                    && ZH_STATE_WORLD_VERBS.contains(bareYi.group(1))
                    && ZH_STATE_SUFFIX_PATTERN.matcher(suffix).find();
        }
        if (ZH_ACTIVE_LE_MATCH_PATTERN.matcher(match).matches()) {
            return !ZH_ACTOR_END_PATTERN.matcher(clausePrefix).find() && suffix.startsWith("的");
        }
        return false;
    }

    private static boolean hasNonExemptEnActionMatch(String text) {
        Matcher matcher = EN_ACTION_ASSERTION_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            int clauseStart = findSegmentStart(text, start, CLAUSE_DELIMITERS);
            String clausePrefix = text.substring(clauseStart, start);
            String match = matcher.group();
            String suffix = text.substring(end);
            if (EN_CONDITIONAL_START_PATTERN.matcher(clausePrefix).find()
                    || EN_NEGATION_MODAL_END_PATTERN.matcher(clausePrefix).find()) {
                continue;
            }
            if (EN_WORLD_INVENTORY_MATCH_PATTERN.matcher(match).matches()
                    && EN_PLAYER_SUBJECT_END_PATTERN.matcher(clausePrefix).find()) {
                continue;
            }
            if (EN_ALREADY_STATE_MATCH_PATTERN.matcher(match).matches()) {
                if (EN_DETERMINER_END_PATTERN.matcher(clausePrefix).find()
                        && EN_FOLLOWED_BY_WORD_PATTERN.matcher(suffix).find()) {
                    continue;
                }
                Matcher copula = EN_COPULA_END_PATTERN.matcher(clausePrefix);
                if (copula.find()) {
                    String beforeCopula = clausePrefix.substring(0, copula.start()).trim();
                    if (!beforeCopula.isEmpty() && !EN_COPULA_ACTOR_END_PATTERN.matcher(beforeCopula).find()) {
                        continue;
                    }
                }
            }
            return true;
        }
        return false;
    }

    private static int findSegmentStart(String text, int index, String delimiters) {
        int i = index;
        while (i > 0 && delimiters.indexOf(text.charAt(i - 1)) < 0) {
            i--;
        }
        return i;
    }

    private static int findSegmentEnd(String text, int index, String delimiters) {
        int i = index;
        int len = text.length();
        while (i < len && delimiters.indexOf(text.charAt(i)) < 0) {
            i++;
        }
        return i;
    }

    private static void addSanitizedIfNonBlank(Set<String> target, String raw) {
        if (target.size() >= MAX_ALLOWED_OBJECT_NAMES) {
            return;
        }
        String clean = sanitizeObjectName(raw);
        if (!clean.isEmpty()) {
            target.add(clean);
        }
    }

    private static String sanitizeObjectName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = InstalledModMetadata.sanitizeInline(raw, raw.length());
        while (clean.endsWith("\u00A7")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean.strip();
    }

    private static String findUnmaskedCrossover(String text, PlanningCompanionId activeCompanion) {
        for (PlanningCompanionId other : PlanningCompanionId.values()) {
            if (other == activeCompanion) {
                continue;
            }
            if (EN_COMPANION_PATTERNS.get(other).matcher(text).find()
                    || text.contains(other.displayNameZh())) {
                return other.id();
            }
        }
        return null;
    }

    private static boolean equalsAnyCompanionName(String candidate) {
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            if (candidate.equalsIgnoreCase(companion.id())
                    || candidate.equalsIgnoreCase(companion.displayName())
                    || candidate.equalsIgnoreCase(companion.displayNameZh())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasExtraContentBeyondCompanionNames(String candidate) {
        String remaining = candidate;
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            remaining = EN_COMPANION_PATTERNS.get(companion).matcher(remaining).replaceAll(" ");
            remaining = remaining.replace(companion.displayNameZh(), " ");
        }
        for (int i = 0; i < remaining.length(); ) {
            int cp = remaining.codePointAt(i);
            if (Character.isLetterOrDigit(cp) || Character.isIdeographic(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean hasUnbalancedBraces(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth < 0) {
                    return true;
                }
            }
        }
        return depth != 0;
    }

    private static boolean isAsciiWordChar(char ch) {
        return (ch >= 'a' && ch <= 'z')
                || (ch >= 'A' && ch <= 'Z')
                || (ch >= '0' && ch <= '9')
                || ch == '_';
    }

    private static String truncateToken(String token, int maxLen) {
        return token.length() <= maxLen ? token : token.substring(0, maxLen);
    }

    private static Map<PlanningCompanionId, Pattern> buildEnglishCompanionPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            map.put(
                    companion,
                    Pattern.compile("(?i)(?<![a-zA-Z0-9_])" + Pattern.quote(companion.id()) + "(?![a-zA-Z0-9_])"));
        }
        return map;
    }

    private static String zhFirstPersonActorGroup(PlanningCompanionId activeCompanion) {
        if (activeCompanion == null) {
            return "(?:我们|我|咱们|咱)";
        }
        return "(?:我们|我|咱们|咱|(?<![a-zA-Z0-9_])"
                + Pattern.quote(activeCompanion.id())
                + "(?![a-zA-Z0-9_])|"
                + Pattern.quote(activeCompanion.displayNameZh())
                + ")";
    }

    private static Pattern buildZhFirstPersonPrefixPattern(PlanningCompanionId activeCompanion) {
        return Pattern.compile(
                "(?i)^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+"
                        + zhFirstPersonActorGroup(activeCompanion)
                        + "((?:\\s*+" + ZH_FP_ADVERB + ")*+)"
                        + "(?:\\s*+" + ZH_FP_BENEFICIARY + ")?\\s*$");
    }

    private static Map<PlanningCompanionId, Pattern> buildZhFirstPersonPrefixPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            map.put(companion, buildZhFirstPersonPrefixPattern(companion));
        }
        return map;
    }

    private static Pattern buildZhFirstPersonClauseStartPattern(PlanningCompanionId activeCompanion) {
        return Pattern.compile(
                "(?i)^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+"
                        + zhFirstPersonActorGroup(activeCompanion));
    }

    private static Map<PlanningCompanionId, Pattern> buildZhFirstPersonClauseStartPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            map.put(companion, buildZhFirstPersonClauseStartPattern(companion));
        }
        return map;
    }

    private static Pattern buildEnFirstPersonPrefixPattern(PlanningCompanionId activeCompanion) {
        String actor = activeCompanion == null
                ? "(?:i've|we've|i'm|we're|i\\s+am|we\\s+are|i|we)"
                : "(?:i've|we've|i'm|we're|i\\s+am|we\\s+are|i|we|"
                        + Pattern.quote(activeCompanion.id()) + ")";
        return Pattern.compile(
                "(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+"
                        + actor + "\\b(?:\\s++(?:have|has|had|am|is|are|already|just|now|also))*+\\s+$");
    }

    private static Map<PlanningCompanionId, Pattern> buildEnFirstPersonPrefixPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            map.put(companion, buildEnFirstPersonPrefixPattern(companion));
        }
        return map;
    }
}
