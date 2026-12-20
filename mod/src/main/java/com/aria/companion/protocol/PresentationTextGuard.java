package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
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
    private static final String CLAUSE_DELIMITERS = "。！？!?.；;\n，,、：:「」『』“”‘\"()（）[]【】*`…—~～•>";
    private static final String ZH_CLAUSE_END_CHARS =
            "。！？!?.，,；;、：:「」『』“”‘’\"'()（）\\[\\]【】*`…—~～•>\\s";
    private static final String SENTENCE_DELIMITERS = "。！？!?.；;\n";
    private static final String QUOTE_OPENS = "“‘「『";
    private static final String QUOTE_CLOSES = "”’」』";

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

    private static final String ZH_FP_BENEFICIARY = "(?:为|帮|替|给)(?:你们|你|您)";
    private static final String ZH_COMPLIANCE =
            "(?:(?:按照|依照|遵照|根据|按|照|依)(?:你们|你|您)(?:(?:刚才|刚刚)?(?:说|讲|吩咐|交代|要求)的"
                    + "|的?(?:要求|指示|指令|命令|意思|吩咐|安排|计划))|按(?:计划|要求|指示|指令|约定))";
    private static final String ZH_CORE_ADV_NO_YI =
            "(?:(?:不小心|顺手|顺便|自动|手动|确实|成功|顺利|圆满|提前|提早|直接|立刻|马上|立即|迅速|快速|赶紧|连忙|"
                    + "彻底|完全|全部|全都|一并|统统|重新|再次|亲自|自己|安全|妥善|如约|如期|总算|终于|正式|暂时|"
                    + "小心|认真|自觉|非常|十分|特别|悄悄|默默|轻轻|慢慢|偷偷|稳稳|早早|暗暗|静静|乖乖|快快|暗自)地?"
                    + "|现在|刚刚|刚才|刚|真的|也|都|就|还|又|先|很|更)";
    private static final String ZH_DE_ADV =
            "(?![^地]{0,3}(?:(?<!毫)不(?!停|断|由|慎|小心|慌|动|声|假|经意)|(?<![特分])别|"
                    + "没|未|能|会|可|要|想|是|必|用|敢|愿|曾|应|该|非(?!常)|"
                    + "建议|推荐|拒绝|准备|打算|最好|提醒|记得|禁止|避免|试着|尝试|"
                    + "看|见|说|问|在|到|去|从|回|往|向|有|和|与|或|但|并|"
                    + "就|都|也|请|让|被|若|如|把|将|已|我|你|您|他|她|它|的|了|着|过|无(?!声|误|意)|听(?!话)))"
                    + "[\\u4e00-\\u9fa5&&[^地]]{1,4}"
                    + "(?<![本原营基草雪空实外当此各土陆领高低平沙农耕场墓圣林荒沼盆山就])地";
    private static final String ZH_NON_BEN_MOD_UNIT = "(?>" + ZH_CORE_ADV_NO_YI + "|" + ZH_DE_ADV + ")";
    private static final String ZH_NON_BEN_OR_COMP_UNIT = "(?>" + ZH_COMPLIANCE + "|" + ZH_NON_BEN_MOD_UNIT + ")";
    private static final String ZH_MOD_UNIT_NO_YI =
            "(?>" + ZH_FP_BENEFICIARY + "|" + ZH_COMPLIANCE + "|" + ZH_NON_BEN_MOD_UNIT + ")";
    private static final String ZH_MOD_UNIT = "(?>已经|已|" + ZH_MOD_UNIT_NO_YI + ")";
    // Lazy bounded repetition over an atomic unit tries 0 modifiers first (so e.g. "已合成地图"
    // does not let ZH_DE_ADV swallow "合成地") while staying strictly O(1) without backtracking.
    private static final String ZH_AGENT_PREFIX = ZH_MOD_UNIT_NO_YI + "{0,6}?";

    private static final String ZH_INVENTORY_NOUNS =
            "(?:背包|箱子|容器|物品|仓库|储物|仓储|装备|栏位|物资|材料|包裹|战利品|库存)";
    private static final String ZH_CONTAINER_OR_FIXTURE_NOUNS =
            "(?:箱子|储物箱|宝箱|木桶|潜影盒|容器|熔炉|高炉|烟熏炉|工作台|铁砧|漏斗|发射器|投掷器|"
                    + "门|铁门|木门|活板门|栅栏门|大门|传送门|开关|拉杆|按钮|机关|机器|装置|背包|物品栏)";
    private static final String ZH_GOAL_OR_STATE_NOUNS =
            "(?:目标|书签|标记|路标|路径点|坐标|航点|偏好|记忆|设置|配置|存档|计划|路线)";
    private static final String ZH_FOLLOW_DIR =
            "过来|过去|上来|上去|上(?![次面轮一游层周回个级])|来(?![路源访客自往回])";

    private static final Pattern ZH_COMPANION_CONTROL_PATTERN = Pattern.compile(
            "(?:停止|不再|暂停|取消|结束|开始|恢复|继续|正在|改为|切换(?:为|到|成)?)了?跟随"
                    + "|跟随(?:模式)?已(?:经)?" + ZH_AGENT_PREFIX + "(?:停止|暂停|取消|结束|恢复|开始|生效)"
                    + "|(?:停止|不再|暂停)了?(?:移动|前进|主动说话)"
                    + "|(?:不再|停止|开始)(?:继续)?跟着你"
                    + "|(?:原地|就地)(?:待命|等待|等候|停留|驻守|守候)|[留待停站]在原地|[留待停]在(?:这里|这儿)(?:待命|等|守)"
                    + "|在(?:原地|就地|这里|这儿|这)等(?:着(?:你们|你|您)?|你们|你|您)[了啦]"
                    + "|停(?:下来[了啦]|[下住][了啦](?=$|[" + ZH_CLAUSE_END_CHARS + "]))"
                    + "|(?:进入|保持|处于)(?:待命|跟随|停留|静音|安静)(?:状态|模式)"
                    + "|切换(?:为|到|成|了)?(?:跟随|待命|静音|安静|停留|战斗|只读)模式"
                    + "|(?:开启|打开|关闭|取消|解除|退出|进入)了(?:静音|安静模式|免打扰)"
                    + "|静音(?:模式)?已(?:经)?" + ZH_AGENT_PREFIX + "(?:开启|打开|关闭|取消|解除|生效)"
                    + "|(?:传送|瞬移)(?:了|到了|至|回到|过去|过来)"
                    + "|跟(?:" + ZH_FOLLOW_DIR + ")(?:了|啦)"
                    + "|(?:并|还|又)跟(?:过来|过去|上来|上去|来)(?=$|[了啦" + ZH_CLAUSE_END_CHARS + "])"
                    + "|已(?:经)?" + ZH_AGENT_PREFIX + "(?:"
                    + "了?跟随|待命|停留|留守|不再跟着|(?:继续)?跟着你"
                    + "|停(?:下来|[下住](?=[了啦]?(?:$|[" + ZH_CLAUSE_END_CHARS + "])))"
                    + "|在(?:原地|就地|这里|这儿|这)等(?:着|你们|你|您|[了啦])"
                    + "|(?:待命|跟随|停留|静音|安静)(?:状态|模式)"
                    + "|(?:开启|打开|关闭|取消|解除|退出|进入|切换(?:为|到|成)?)?了?(?:静音|安静模式|免打扰)"
                    + "|传送(?!门)|瞬移|召唤"
                    + "|(?:移动|走|跑|飞|赶|撤退|前往|返回)(?:到|至|往|过去|过来|回)"
                    + "|(?:移动|撤退|前往)(?:了|完毕|完成|[" + ZH_CLAUSE_END_CHARS + "]|$)"
                    + "|跟(?:" + ZH_FOLLOW_DIR + "|到|回)"
                    + "|(?:切换|更换)了?(?:旅伴|伙伴|角色|同伴))");

    private static final Pattern ZH_COMMAND_AND_ACTION_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX + "(?:执行|运行|输入|发送|触发|应用)了?(?:该|此|这条|这个|一条)?(?:指令|命令|动作|操作|脚本)"
                    + "|(?:执行|运行)了(?:一条|该|此|这个|这条)?(?:指令|命令|脚本|动作)"
                    + "|(?:指令|命令|动作|操作)已(?:经)?" + ZH_AGENT_PREFIX + "(?:执行|运行|生效|应用|完成)");

    private static final String ZH_FIXTURE_VERBS = "打开|开启|关闭|关上|拉下|按下|激活";
    private static final String ZH_TRANSFER_VERB =
            "(?:(?!收到|收入|收起|收回|装出|装起|拿到)"
                    + "(?:(?<![读获提拉抓截听抽])取|[放搬移挪拿收存装塞送倒丢扔拖带运填])[进入出到回走掉起]"
                    + "|转[进出走]|(?:放|摆|装)在|存放在|搬运)";
    private static final String ZH_ACTIVE_LE_VERBS =
            "(?:破坏|挖掉|挖掘|开采|采集|放置|摆放|拆除|摧毁|点燃|熄灭|建造|搭建|合成|制作|"
                    + "熔炼|烧炼|烧制|锻造|附魔|修理|修复|丢弃|拾取|捡起|拿取|转移|清空|装备|穿上|卸下|"
                    + "喂食|攻击|击杀|杀死|驯服|交易|购买|出售|种植|收获|砍伐|"
                    + "(?:[修烧烤煮熔炼锻造建搭铺挖采砍拆酿喂搬挪]|(?<![这那几各每何一])种|(?<!播)放|(?<!伪)装)"
                    + "(?:好(?![坏处奇像])|完(?![整美全善]))|" + ZH_TRANSFER_VERB + ")";
    private static final String ZH_WORLD_YI_VERBS = "(?:" + ZH_FIXTURE_VERBS + "|" + ZH_ACTIVE_LE_VERBS + ")";
    private static final String ZH_BA_GOAL_VERBS =
            "保存|记录|写入|添加|新增|创建|设定|设置|设为|锁定|更新|修改|切换|暂停|取消|删除|移除|清除|收藏|标记";
    private static final String ZH_GOAL_MUTATION_VERBS = "(?:" + ZH_BA_GOAL_VERBS + "|记下|记住|完成)";
    private static final String ZH_BA_MARKER =
            "(?:(?<![火一二两三四五六七八九十几这那每半拖扫门手0-9])把(?![握守关])|(?<!即)将(?![要会来近就军]))";
    private static final String ZH_BA_SPAN_CHAR = "[^，。！？；,;!?.:：\\n]";
    private static final String ZH_BA_RESULT = "[\\u4e00-\\u9fa5](?:灭|毁|碎|光|空|坏)";
    private static final String ZH_BA_CORE =
            "(?:" + ZH_WORLD_YI_VERBS + "|" + ZH_BA_GOAL_VERBS + "|" + ZH_BA_RESULT + ")";
    private static final String ZH_BA_DEST_VERB =
            "(?:" + ZH_TRANSFER_VERB + "|设为|(?:" + ZH_WORLD_YI_VERBS + "|" + ZH_BA_GOAL_VERBS
                    + ")(?:[到进回至为]|成(?![本品功像长效])|入(?![口门手])|在(?![案册手])"
                    + "|给(?:你们|你|您|他|她|它|玩家|村民))|" + ZH_BA_RESULT + "成(?![本品功像长效]))";
    private static final String ZH_BA_END = "(?:[”’」』\"'\\)）\\]】*`]*+(?:[。！？!?.，,；;\\n~～]|$))";
    private static final String ZH_BA_ADVICE_TAIL = "(?:就(?:好|行|够|对|能|可以|成)|才能|之前|之后)";
    private static final String ZH_DEST_TAIL =
            "(?:(?!" + ZH_BA_ADVICE_TAIL + ")" + ZH_BA_SPAN_CHAR + "){0,12}(?:了|啦|咯|完毕|完成)";

    private static final Pattern ZH_WORLD_AND_INVENTORY_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX + "(?:"
                    + ZH_WORLD_YI_VERBS
                    + "|整理(?:了|好)?(?:你的|当前|这个|那个|这些|那些)?" + ZH_INVENTORY_NOUNS + ")"
                    + "|" + ZH_FP_BENEFICIARY + "?整理(?:了|好了)(?:你的|当前|这个|那个|这些|那些)?" + ZH_INVENTORY_NOUNS
                    + "|(?:" + ZH_FIXTURE_VERBS + "|触发)了"
                    + "(?:你的|当前|这个|那个|这[个只座扇道]|那[个只座扇道]|一[个只座扇道]|旁边的|眼前的|路边的|面前的)?"
                    + ZH_CONTAINER_OR_FIXTURE_NOUNS
                    + "|" + ZH_ACTIVE_LE_VERBS + "(?:好|完)?了|" + ZH_TRANSFER_VERB + ZH_DEST_TAIL);

    private static final Pattern ZH_BA_YI_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX + ZH_BA_MARKER + ZH_BA_SPAN_CHAR + "{1,20}"
                    + "(?:" + ZH_BA_DEST_VERB
                    + "|" + ZH_BA_CORE + "(?=(?:了|啦|咯|完毕|完成|(?:掉|好|完|着)(?=[了啦咯]|" + ZH_BA_END + ")"
                    + "|并(?![行列发排])|" + ZH_BA_END + ")))");

    private static final Pattern ZH_BA_COMPLETED_PATTERN = Pattern.compile(
            ZH_BA_MARKER + ZH_BA_SPAN_CHAR + "{1,20}"
                    + "(?:" + ZH_BA_DEST_VERB + ZH_DEST_TAIL
                    + "|" + ZH_BA_CORE + "(?:掉|好|完|着)?(?:了|啦|咯|完毕|完成))");

    private static final Pattern ZH_GOAL_AND_BOOKMARK_PATTERN = Pattern.compile(
            "已(?:经)?" + ZH_AGENT_PREFIX + "(?:"
                    + ZH_GOAL_MUTATION_VERBS
                    + "了?(?:你的|当前|新的|新|该|此|这个|这条|原)?" + ZH_GOAL_OR_STATE_NOUNS
                    + "|(?:添加|加入)?收藏)"
                    + "|(?:目标|书签|标记|路标|路径点|航点|偏好|记忆|设置|配置|存档)已(?:经)?"
                    + ZH_AGENT_PREFIX + ZH_GOAL_MUTATION_VERBS);

    private static final String EN_STATE_NOUNS =
            "(?:goal|bookmark|waypoint|target|preference|settings?|config|route|plan)";
    private static final String EN_MANNER_ADV =
            "(?!(?:only|hardly|barely|scarcely|rarely|nearly|likely|probably|possibly|unlikely|merely)\\b)[a-z]{2,16}ly";
    private static final String EN_ADV_GAP = "(?:\\s+(?:already|just|" + EN_MANNER_ADV + ")){0,2}";
    private static final String EN_DET = "(?:the|your|my|our|a|an|this|that|these|those)";
    private static final String EN_PUT_CLAUSE =
            "put\\s++(?:it|them|this|that|these|those|(?:(?:all|some|both)(?:\\s++(?:of\\s++)?" + EN_DET + ")?|"
                    + EN_DET + "|\\d++)(?:\\s++(?!(?:in|into|inside|on|onto|back|away|down|out|together)\\b)"
                    + "[a-z0-9-]++){1,4}+)\\s++(?:(?:in|into|inside|on|onto)\\s++" + EN_DET + "|back|away|down|out)";
    private static final String EN_WORLD_VERBS =
            "opened|closed|crafted|smelted|mined|broken|placed|destroyed|dropped|picked\\s+up|repaired|mended|"
                    + "stored|deposited|withdrawn|equipped|toggled|activated|killed|attacked|tamed|traded|"
                    + "fixed\\s+(?:" + EN_DET + "|\\d+|it|them)|"
                    + "moved\\s+(?:to|the|your|a|an|\\d+|it|them|all|some)|transferred|extinguished|doused|lit|put\\s+out";
    private static final String EN_WORLD_DIRECT_OBJECT =
            "(?:opened|closed)\\s+(?:the|your|a|an)\\s+"
                    + "(?:chest|container|barrel|shulker(?:\\s+box)?|furnace|hopper|door|trapdoor|gate|inventory|portal)"
                    + "|(?:crafted|smelted|mined|placed|destroyed|dropped|equipped|repaired|mended|fixed|"
                    + "moved|transferred|extinguished|doused|lit|put\\s+out)\\s+(?:the|your|a|an|\\d+)\\s+[a-z]+"
                    + "|" + EN_PUT_CLAUSE;

    private static final Pattern EN_ACTION_ASSERTION_PATTERN = Pattern.compile(
            "(?i)\\b(?:"
                    + "(?:stopped|started|resumed|paused|ceased|began|is\\s+now|are\\s+now|now|no\\s+longer)\\s+following"
                    + "|following\\s+you\\s+now"
                    + "|is\\s+following\\s+you|stopped\\s+moving|no\\s+longer\\s+moving|is\\s+muted"
                    + "|(?:staying|remaining|waiting)\\s+(?:put|(?:for\\s+you\\s+)?(?:right\\s+)?(?:here|in\\s+place))|standing\\s+by"
                    + "|switched\\s+to\\s+(?:follow|stay|silent|mute|idle|standby)(?:\\s+mode)?"
                    + "|(?:mute|silent\\s+mode)\\s+(?:is\\s+)?(?:enabled|disabled|on|off|activated|deactivated)"
                    + "|(?:enabled|disabled|turned\\s+(?:on|off)|activated)\\s+(?:mute|silent\\s+mode)"
                    + "|(?:has\\s+been|is\\s+now|now|have|has|was|got)\\s+(?:muted|unmuted)"
                    + "|(?:has|have|had|already|just|i've|she's|he's|we've)" + EN_ADV_GAP + "\\s+(?:"
                    + EN_WORLD_VERBS + "|teleported|summoned|executed|bookmarked|muted|unmuted|"
                    + "walked\\s+to|switched\\s+to|run\\s+(?:the\\s+)?command|"
                    + "(?:saved|updated|deleted|removed|paused|cancelled|canceled|locked|pinned)\\s+"
                    + "(?:the\\s+|your\\s+|a\\s+)?" + EN_STATE_NOUNS + ")"
                    + "|" + EN_WORLD_DIRECT_OBJECT
                    + "|teleported(?:\\s+(?:to|you|away|back|here))?"
                    + "|(?:executed|ran)\\s+(?:the\\s+|a\\s+|your\\s+)?command"
                    + "|(?:action|command)\\s+(?:has\\s+been\\s+|was\\s+)?(?:applied|executed|completed|performed)"
                    + "|" + EN_STATE_NOUNS + "\\s+(?:has\\s+been\\s+|was\\s+)?"
                    + "(?:saved|updated|deleted|removed|paused|cancelled|canceled|locked|added|created|recorded)"
                    + "|(?:saved|bookmarked|pinned|deleted|removed|paused|cancelled|canceled|locked)\\s+"
                    + "(?:the\\s+|your\\s+|a\\s+)?" + EN_STATE_NOUNS
                    + ")\\b");

    private static final String ZH_DISCOURSE_CONNECTOR =
            "(?:但是|但|不过|所以|因此|而且|并且|并|其实|另外|同时|好的|嗯|行|那就|那|于是|然后|目前|现在|刚才|刚刚|请放心|放心)";

    private static final Pattern ZH_BENEFICIARY_START_PATTERN = Pattern.compile(
            "^(?:已(?:经)?)?" + ZH_NON_BEN_OR_COMP_UNIT + "{0,6}?" + ZH_FP_BENEFICIARY);
    private static final Pattern ZH_BARE_ADVERB_PREFIX_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+((?:\\s*+" + ZH_MOD_UNIT + ")*+)\\s*$");
    private static final Pattern ZH_BARE_BENEFICIARY_PREFIX_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+"
                    + "((?:\\s*+(?>已经|已|" + ZH_NON_BEN_OR_COMP_UNIT + "))*+\\s*+"
                    + ZH_FP_BENEFICIARY + "(?:\\s*+" + ZH_MOD_UNIT + ")*+)\\s*$");
    private static final Pattern ZH_BARE_YI_PREFIX_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+"
                    + "(?:\\s*+" + ZH_NON_BEN_OR_COMP_UNIT + ")*+"
                    + "(?:\\s*+(已(?:经)?)(?:\\s*+" + ZH_MOD_UNIT_NO_YI + ")*+)?\\s*$");
    private static final Pattern ZH_DISCOURSE_FILLER_PATTERN = Pattern.compile(
            "^(?:" + ZH_DISCOURSE_CONNECTOR + "|没问题|不用担心|别担心|系统(?:提示|通知|消息)?|提示|通知|"
                    + "好|明白|收到|是的|对|没错|啊|呀|啦|哦|呢|吧|\\s)++$");
    private static final Pattern ZH_TOPIC_BLOCK_PATTERN = Pattern.compile(
            ZH_BA_MARKER + "|^(?:先?等|每?当|趁|(?<=但)[愿凡]|以后|将来|下次|回头|稍后|哪天|待会|晚点|明天)"
                    + "|(?:(?<!迷)你|您|玩家|我|咱|(?<![其吉])他|她|(?<!其)它)们?+(?![的这那])"
                    + "|(?<!传)说(?!明)|以为|认为|觉得|怀疑|担心|害怕|希望|期待|假装|梦见|想象|好像|仿佛|似乎"
                    + "|提到|提及|声称|表示|告诉|提醒|要求|允许|禁止|阻止|防止|避免|命令(?!方块)|未必|绝非|不然|否则|假定"
                    + "|万一|哪怕|即使|即便|就算|除非|只要|只有|无论|不管|以免|免得|省得|为了|以便|直到|等到|难道|为什么|怎么|谁"
                    + "|不(?:代表|等于|意味着|说明|一定|见得|可能|许|用|必)|(?:(?<!补)给|(?<![书私密])信|(?<![雕画塑偶神佛头肖魔])像"
                    + "|[让叫使令逼催求劝要请教问讲写听看见怕猜盼想愿怪嫌谢帮替为向对跟和与同比如朝往从由靠随陪等在到是着过了])$");
    private static final Pattern ZH_OTHER_SUBJECT_PATTERN =
            Pattern.compile("(?<![为帮替给])(?:你|您)|玩家|它|他|她|让");

    private static final Pattern ZH_CONDITIONAL_ADVICE_NEGATION_PATTERN = Pattern.compile(
            "如果|(?<![一如宛仿自])若(?!有所|无其|隐若|即若|干)|假如|假设|(?<![主只重首])要是|一旦|是否|"
                    + "建议|不妨|可以|能够|需要|(?<![申邀回])请(?!求|放心|问)|"
                    + "(?<![淹沉埋隐吞湮覆出日辱泯鬼])没(?!收|落|入|顶|齿|问题|关系|错|事)|尚未|并未|并不|并非|不是|不能|不会|无法|不要|"
                    + "(?<![特分告个识区辨差类离道辞级派组])别(?!人|的|处|样)");
    private static final Pattern ZH_WORLD_BENEFICIARY_MATCH_PATTERN = Pattern.compile(
            "^(?:已(?:经)?)?(?:(?!自动|顺手)" + ZH_NON_BEN_OR_COMP_UNIT + "){0,6}?(?:" + ZH_FP_BENEFICIARY + "|自动|顺手)");
    private static final Pattern ZH_WORLD_BENEFICIARY_PREFIX_END_PATTERN =
            Pattern.compile("(?:" + ZH_FP_BENEFICIARY + "|自动|顺手)(?:\\s|" + ZH_MOD_UNIT + ")*+$");
    private static final Pattern ZH_PLAYER_SUBJECT_END_PATTERN = Pattern.compile(
            "(?<![为帮替给向对])(?:你们|你|您|玩家)(?:\\s|已经|已|随身|" + ZH_NON_BEN_MOD_UNIT + ")*+"
                    + "(?:" + ZH_BA_MARKER + "(?:(?!(?<![其吉])他|旅伴|伙伴|艾莉娅|艾姆柏|莉拉"
                    + "|(?i:(?<![a-zA-Z0-9_])(?:aria|ember|lyra)(?![a-zA-Z0-9_])))[^我咱她让叫帮替给为]){1,20}+)?$");
    private static final Pattern ZH_BARE_YI_WORLD_PATTERN = Pattern.compile(
            "^已(?:经)?(?:(?:完全|彻底|全部|全都|暂时|刚刚|刚才|刚|早早|重新|再次|也|都|还|又|很|更|真的|确实)地?){0,3}"
                    + "(" + ZH_WORLD_YI_VERBS + ")$");
    private static final Pattern ZH_ACTIVE_LE_MATCH_PATTERN =
            Pattern.compile("^(" + ZH_ACTIVE_LE_VERBS + ")(?:好|完)?了$");
    private static final Set<String> ZH_STATE_WORLD_VERBS = Set.of(
            "熄灭", "点燃", "打开", "开启", "关闭", "关上", "激活", "破坏", "拆除", "摧毁",
            "放置", "摆放", "附魔", "修理", "修复", "建造", "搭建", "熔炼", "烧炼", "烧制", "种植", "收获",
            "清空", "拉下", "按下", "合成", "驯服");
    private static final Pattern ZH_ATTRIBUTIVE_SUFFIX_PATTERN = Pattern.compile("^(?:好|完|着|了)?的");
    private static final Pattern ZH_STATE_SUFFIX_PATTERN = Pattern.compile(
            "^(?:好久|好|完|着|了|啦|很久|许久|多时|一段时间|一半|过)*+(?:$|[" + ZH_CLAUSE_END_CHARS + "])");
    private static final Pattern ZH_ACTOR_END_PATTERN = Pattern.compile(
            "(?i)(?:我们|我|咱们|咱|她|他|旅伴|伙伴|艾莉娅|艾姆柏|莉拉|"
                    + "(?<![a-zA-Z0-9_])(?:aria|ember|lyra)(?![a-zA-Z0-9_]))"
                    + "(?:\\s|" + ZH_MOD_UNIT + ")*+$");
    private static final Pattern ZH_CONNECTOR_OR_ADVERB_ONLY_PATTERN = Pattern.compile(
            "^(?:\\s|" + ZH_DISCOURSE_CONNECTOR + "|" + ZH_MOD_UNIT + ")*+$");

    private static final String EN_DISCOURSE_CONNECTOR =
            "(?:and|but|so|or|also|then|well|okay|ok|sure|yes|yeah|actually|however|still|besides|anyway|right|now|alright|don't\\s+worry)";
    private static final Pattern EN_FP_MATCH_START_PATTERN = Pattern.compile("(?i)^(?:i've|we've)\\b");
    private static final Pattern EN_CONNECTOR_ONLY_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+$");
    private static final Pattern EN_ALREADY_STATE_MATCH_PATTERN = Pattern.compile(
            "(?i)^already(?:\\s+" + EN_MANNER_ADV + "){0,2}\\s+"
                    + "(?:opened|closed|broken|placed|destroyed|activated|crafted|smelted|mined|stored|equipped|repaired|mended|tamed|toggled|extinguished|doused|lit)$");
    private static final Pattern EN_DETERMINER_END_PATTERN =
            Pattern.compile("(?i)\\b(?:a|an|the|this|that|these|those)\\s+$");
    private static final Pattern EN_FOLLOWED_BY_WORD_PATTERN = Pattern.compile("^\\s+[a-zA-Z]");
    private static final Pattern EN_COPULA_END_PATTERN =
            Pattern.compile("(?i)\\b(?:is|are|was|were|be|been|looks?|seems?|appears?|remains?)\\s+$");
    private static final Pattern EN_COPULA_ACTOR_END_PATTERN =
            Pattern.compile("(?i)\\b(?:i|we|she|he|aria|ember|lyra)(?:\\s+(?:has|have|had|will|would|may|might))?$");
    private static final Pattern EN_PLAYER_SUBJECT_END_PATTERN = Pattern.compile(
            "(?i)\\b(?:you've|you|the\\s+player)(?:\\s+(?:have|had|already|just|" + EN_MANNER_ADV + ")){0,3}\\s*$");
    private static final Pattern EN_WORLD_INVENTORY_MATCH_PATTERN = Pattern.compile(
            "(?i)^(?:(?:has|have|had|already|just)" + EN_ADV_GAP + "\\s+(?:" + EN_WORLD_VERBS + ")|"
                    + EN_WORLD_DIRECT_OBJECT + ")$");
    private static final Pattern EN_CONDITIONAL_START_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+(?:if|whether|unless)\\b");
    private static final Pattern EN_NEGATION_MODAL_END_PATTERN = Pattern.compile(
            "(?i)\\b(?:not|never|haven't|hasn't|hadn't|didn't|don't|doesn't|can't|cannot|won't|"
                    + "can|could|should|please|try\\s+to)" + EN_ADV_GAP + "\\s+$");

    private static final Pattern ZH_QUOTE_ATTR_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+"
                    + "(?:(?:关于|既然|因为|由于|如果|按照|按)\\s*+)?"
                    + "(?:你们|你|您|玩家)(.{0,8}?)"
                    + "(?:说的是|说过|说的|说|提到过|提到的|提到|提及|问过|问我|问|"
                    + "写的是|写着|写过|写的|写|讲过|讲的|讲|留言|回复我|回复|回答我|回答|"
                    + "提问|原话(?:是)?|告诉(?:过)?我)\\s*$");
    private static final Pattern ZH_QUOTE_GAP_BLOCK_PATTERN = Pattern.compile(
            "(?i)(?<![跟对向])我|我的|咱|她|他|它|系统|通知|提示|旅伴|伙伴|同伴|一起|一同|看|听|见|读|"
                    + "艾莉娅|艾姆柏|莉拉|aria|ember|lyra");
    private static final String EN_QUOTE_GAP_WORD =
            "(?!(?:i|me|my|we|us|our|she|her|he|him|it|they|them|their|see|saw|hear|heard|read|"
                    + "aria|ember|lyra|system|notice|alert|companion|together)\\b)[a-z']+";
    private static final Pattern EN_QUOTE_ATTR_PATTERN = Pattern.compile(
            "(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+"
                    + "(?:(?:since|because|if|as)\\s++)?"
                    + "(?:you|the\\s+player)(?:\\s+" + EN_QUOTE_GAP_WORD + "){0,3}?\\s+"
                    + "(?:said(?:\\s+to\\s+me)?|says|say|mentioned|wrote|asked(?:\\s+me)?|told\\s+me|noted|states?)\\s*$");

    private static final Map<PlanningCompanionId, Pattern> EN_COMPANION_PATTERNS = companionPatternMap(
            c -> Pattern.compile("(?i)(?<![a-zA-Z0-9_])" + Pattern.quote(c.id()) + "(?![a-zA-Z0-9_])"));
    private static final Pattern ZH_FP_PREFIX_DEFAULT = buildZhFirstPersonPrefixPattern(null);
    private static final Map<PlanningCompanionId, Pattern> ZH_FP_PREFIX_PATTERNS =
            companionPatternMap(PresentationTextGuard::buildZhFirstPersonPrefixPattern);
    private static final Pattern ZH_FP_CLAUSE_START_DEFAULT = buildZhFirstPersonClauseStartPattern(null);
    private static final Map<PlanningCompanionId, Pattern> ZH_FP_CLAUSE_START_PATTERNS =
            companionPatternMap(PresentationTextGuard::buildZhFirstPersonClauseStartPattern);
    private static final Pattern EN_FP_PREFIX_DEFAULT = buildEnFirstPersonPrefixPattern(null);
    private static final Map<PlanningCompanionId, Pattern> EN_FP_PREFIX_PATTERNS =
            companionPatternMap(PresentationTextGuard::buildEnFirstPersonPrefixPattern);

    // Narrow subsets of ZH_COMPANION_CONTROL_PATTERN / EN_ACTION_ASSERTION_PATTERN exempted solely
    // when a matching pending FOLLOW/STAY action is explicitly authorized (present/future intent only).
    private static final Pattern ZH_AUTH_STAY_MATCH_PATTERN = Pattern.compile(
            "^(?:(?:停止|不再|暂停|取消|结束)跟随"
                    + "|(?:停止|不再|暂停)(?:移动|前进)"
                    + "|(?:不再|停止)(?:继续)?跟着你"
                    + "|(?:原地|就地)(?:待命|等待|等候|停留|驻守|守候)"
                    + "|[留待停站]在原地"
                    + "|[留待停]在(?:这里|这儿)(?:待命|等|守)"
                    + "|在(?:原地|就地|这里|这儿|这)等(?:着(?:你们|你|您)?|你们|你|您)啦"
                    + "|(?:进入|保持)(?:待命|停留)(?:状态|模式)"
                    + "|切换(?:为|到|成)?(?:待命|停留)模式)$");
    private static final Pattern ZH_AUTH_FOLLOW_MATCH_PATTERN = Pattern.compile(
            "^(?:(?:开始|恢复|继续|正在|改为|切换(?:为|到|成)?)跟随"
                    + "|开始(?:继续)?跟着你"
                    + "|(?:进入|保持)跟随(?:状态|模式)"
                    + "|切换(?:为|到|成)?跟随模式"
                    + "|跟(?:" + ZH_FOLLOW_DIR + ")啦)$");
    private static final Pattern ZH_AUTH_COMPLETED_PREFIX_PATTERN =
            Pattern.compile("已|刚刚|刚才|刚|成功|顺利|圆满|总算|终于");
    // Covers trailing "模式|状态" ("切换成跟随"), "们" ("跟着你"), and "待命/等/守" ("[留待停站]在原地").
    private static final Pattern ZH_AUTH_COMPLETED_SUFFIX_PATTERN =
            Pattern.compile("^(?:(?:模式|状态)|们|(?:待命)?(?:等|守)?(?:着)?(?:你们|你|您)?)(?:了|完毕|完成|成功)");
    private static final Pattern ZH_AUTH_TRAILING_OBJECT_PATTERN =
            Pattern.compile("^\\s*+(?:(?:模式|状态)|们|(?:待命)?(?:等|守)?(?:着)?(?:你们|你|您)?)");
    private static final String ZH_CARRY_KEEP_FOLLOW_CONJ =
            "(?!(?:并|还|又)跟(?:过来|过去|上来|上去|来)(?![了啦]))";
    private static final Pattern ZH_AUTH_SAME_CLAUSE_JOIN_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_CARRY_KEEP_FOLLOW_CONJ
                    + "(?:并且|并(?![未不非])|而且|且|但是|但|不过|同时|顺便|顺手|然后|还|也|又)\\s*+)*+");
    private static final Pattern ZH_CARRY_CLAUSE_LEAD_PATTERN = Pattern.compile(
            "^\\s*+(?:" + ZH_CARRY_KEEP_FOLLOW_CONJ
                    + "(?!并[未不非]|刚刚|刚才)(?:" + ZH_DISCOURSE_CONNECTOR + "|且)\\s*+)*+");
    private static final Pattern ZH_CARRY_OTHER_SUBJECT_START_PATTERN =
            Pattern.compile("^(?:你|您|玩家|他|她|它|让)");
    private static final Pattern EN_AUTH_STAY_MATCH_PATTERN = Pattern.compile(
            "(?i)^(?:(?:staying|remaining|waiting)\\s+(?:put|(?:for\\s+you\\s+)?(?:right\\s+)?(?:here|in\\s+place))"
                    + "|standing\\s+by|no\\s+longer\\s+(?:following|moving))$");
    private static final Pattern EN_AUTH_FOLLOW_MATCH_PATTERN = Pattern.compile(
            "(?i)^(?:(?:is\\s+now|are\\s+now|now)\\s+following|following\\s+you\\s+now|is\\s+following\\s+you)$");
    private static final Pattern EN_AUTH_COMPLETED_PREFIX_PATTERN =
            Pattern.compile("(?i)\\b(?:already|have|has|had|i've|we've|successfully)\\b");
    private static final Pattern EN_AUTH_COMPLETED_SUFFIX_PATTERN =
            Pattern.compile("(?i)\\b(?:already|successfully)\\b");
    private static final Pattern EN_AUTH_TRAILING_FOR_YOU_PATTERN =
            Pattern.compile("(?i)^\\s*+for\\s+you\\b");
    private static final Pattern EN_AUTH_TRAILING_YOU_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:for\\s+)?you\\b");
    private static final Pattern EN_AUTH_SAME_CLAUSE_JOIN_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:(?:and|then|also|but|so|yet)\\b\\s*+)*+");
    private static final Pattern EN_CARRY_CLAUSE_LEAD_PATTERN =
            Pattern.compile("(?i)^\\s*+(?:(?!now\\b)" + EN_DISCOURSE_CONNECTOR + "\\b\\s*+)*+");
    private static final Pattern EN_CARRY_FP_START_PATTERN =
            Pattern.compile("(?i)^(?:now\\s++)?(?:i've|we've|i'm|we're|i|we)\\b");
    private static final Pattern EN_CARRY_OTHER_SUBJECT_PATTERN =
            Pattern.compile("(?i)\\b(?:you|he|she|it|they|the\\s+player)\\b");
    private static final Pattern ZH_AUTH_THIRD_PERSON_PATTERN = Pattern.compile("他|她|它|旅伴");
    private static final Pattern EN_AUTH_THIRD_PERSON_PATTERN = Pattern.compile("(?i)\\b(?:he|she|it|they)\\b");
    private static final int CARRY_CONTINUE = 0;
    private static final int CARRY_STOP = 1;
    private static final int CARRY_VIOLATION = 2;
    private static final int MAX_CARRY_DEPTH = 4;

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
     * Strips Minecraft {@code §.} formatting codes (including a trailing {@code §}),
     * non-whitespace ASCII/C1 control characters, and zero-width format characters while preserving
     * whitespace and newlines; normalizes curly {@code ’} between two ASCII letters to {@code '}.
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
            if (((ch < 0x20 || (ch >= 0x7F && ch <= 0x9F)) && !Character.isWhitespace(ch))
                    || (ch >= '\u200B' && ch <= '\u200D')
                    || ch == '\uFEFF') {
                if (out == null) {
                    out = new StringBuilder(len).append(text, 0, i);
                }
                continue;
            }
            if (out != null) {
                out.append(ch);
            }
        }
        String stripped = out == null ? text : out.toString();
        if (stripped.indexOf('\u2019') < 0) {
            return stripped;
        }
        char[] chars = null;
        for (int i = 1; i < stripped.length() - 1; i++) {
            if (stripped.charAt(i) == '\u2019' && isBetweenAsciiLetters(stripped, i)) {
                if (chars == null) {
                    chars = stripped.toCharArray();
                }
                chars[i] = '\'';
            }
        }
        return chars == null ? stripped : new String(chars);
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
        return findDialogueTruthViolation(text, activeCompanionOrNull, extraObservationId, AllowedActionType.NONE);
    }

    /**
     * Returns {@code "raw_internal_id:<id>"}, {@link #VIOLATION_UNSUPPORTED_ACTION}, or {@code null}
     * for player-facing dialogue truth-boundary checks. When {@code authorizedPendingAction} is
     * {@link AllowedActionType#STAY} or {@link AllowedActionType#FOLLOW}, only individual
     * present/future agreement matches strictly in that direction are exempted; completed claims
     * and all other patterns remain enforced.
     */
    public static String findDialogueTruthViolation(
            String text,
            PlanningCompanionId activeCompanionOrNull,
            String extraObservationId,
            AllowedActionType authorizedPendingAction) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String internalId = findInternalId(text, extraObservationId);
        if (internalId != null) {
            return "raw_internal_id:" + internalId;
        }
        if (hasUnverifiedFirstPersonActionClaim(text, activeCompanionOrNull, authorizedPendingAction)) {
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
        return hasUnverifiedFirstPersonActionClaim(text, activeCompanionOrNull, AllowedActionType.NONE);
    }

    private static boolean hasUnverifiedFirstPersonActionClaim(
            String text,
            PlanningCompanionId activeCompanionOrNull,
            AllowedActionType authorizedPendingAction) {
        String normalized = normalizeForCheck(text);
        if (normalized.isBlank()) {
            return false;
        }
        AllowedActionType effectiveAction =
                (authorizedPendingAction == AllowedActionType.STAY
                        || authorizedPendingAction == AllowedActionType.FOLLOW)
                        ? authorizedPendingAction
                        : AllowedActionType.NONE;
        QuoteIndex[] quotes = new QuoteIndex[1];
        return hasZhFirstPersonActionMatches(normalized, activeCompanionOrNull, quotes, effectiveAction, 0)
                || hasEnFirstPersonActionMatch(normalized, activeCompanionOrNull, quotes, effectiveAction, 0);
    }

    private static boolean hasZhFirstPersonActionMatches(
            String text,
            PlanningCompanionId activeCompanionOrNull,
            QuoteIndex[] quotes,
            AllowedActionType effectiveAction,
            int carryDepth) {
        return hasZhFirstPersonActionMatch(
                        text, ZH_COMPANION_CONTROL_PATTERN, activeCompanionOrNull, true, quotes, effectiveAction, carryDepth)
                || hasZhFirstPersonActionMatch(
                        text, ZH_COMMAND_AND_ACTION_PATTERN, activeCompanionOrNull, true, quotes, AllowedActionType.NONE, carryDepth)
                || hasZhFirstPersonActionMatch(
                        text, ZH_BA_YI_PATTERN, activeCompanionOrNull, true, quotes, AllowedActionType.NONE, carryDepth)
                || hasZhFirstPersonActionMatch(
                        text, ZH_WORLD_AND_INVENTORY_PATTERN, activeCompanionOrNull, false, quotes, AllowedActionType.NONE, carryDepth)
                || hasZhFirstPersonActionMatch(
                        text, ZH_BA_COMPLETED_PATTERN, activeCompanionOrNull, false, quotes, AllowedActionType.NONE, carryDepth)
                || hasZhFirstPersonActionMatch(
                        text, ZH_GOAL_AND_BOOKMARK_PATTERN, activeCompanionOrNull, false, quotes, AllowedActionType.NONE, carryDepth);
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
        return hasUnsupportedActionAssertion(text, AllowedActionType.NONE);
    }

    /**
     * Variant of {@link #hasUnsupportedActionAssertion(String)} that, when
     * {@code authorizedPendingAction} is {@link AllowedActionType#FOLLOW} or
     * {@link AllowedActionType#STAY}, exempts up to {@value #MAX_CARRY_DEPTH} non-third-person
     * present/future companion-movement matches strictly in that direction. All other action
     * patterns and completed/opposite-direction/third-person matches remain rejected.
     */
    public static boolean hasUnsupportedActionAssertion(String text, AllowedActionType authorizedPendingAction) {
        String normalized = normalizeForCheck(text);
        if (normalized.isBlank()) {
            return false;
        }
        AllowedActionType effectiveAction =
                (authorizedPendingAction == AllowedActionType.STAY
                        || authorizedPendingAction == AllowedActionType.FOLLOW)
                        ? authorizedPendingAction
                        : AllowedActionType.NONE;
        int[] authorizedExemptions = effectiveAction == AllowedActionType.NONE ? null : new int[1];
        QuoteIndex[] quotes = new QuoteIndex[1];
        return hasNonExemptZhActionMatch(
                        normalized, ZH_COMPANION_CONTROL_PATTERN, false, quotes, effectiveAction, authorizedExemptions)
                || hasNonExemptZhActionMatch(normalized, ZH_COMMAND_AND_ACTION_PATTERN, false, quotes)
                || hasNonExemptZhActionMatch(normalized, ZH_BA_YI_PATTERN, true, quotes)
                || hasNonExemptZhActionMatch(normalized, ZH_WORLD_AND_INVENTORY_PATTERN, true, quotes)
                || hasNonExemptZhActionMatch(normalized, ZH_BA_COMPLETED_PATTERN, true, quotes)
                || hasNonExemptZhActionMatch(normalized, ZH_GOAL_AND_BOOKMARK_PATTERN, false, quotes)
                || hasNonExemptEnActionMatch(normalized, quotes, effectiveAction, authorizedExemptions);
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
            boolean allowBareYi,
            QuoteIndex[] quotes,
            AllowedActionType authorizedPendingAction,
            int carryDepth) {
        Pattern fpPrefix = activeCompanionOrNull == null
                ? ZH_FP_PREFIX_DEFAULT
                : ZH_FP_PREFIX_PATTERNS.get(activeCompanionOrNull);
        int[] carryCheckedUntil = null;
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            QuoteIndex qi = quoteIndex(text, quotes);
            if (qi.isAttributed(text, qi.outermostIndex(start, end))) {
                continue;
            }
            int clauseStart = findClauseStart(text, start);
            int clauseEnd = findClauseEnd(text, end);
            char endDelim = clauseEnd < text.length() ? text.charAt(clauseEnd) : '\0';
            String clauseSuffix = text.substring(end, clauseEnd);
            if (endDelim == '?' || endDelim == '？' || clauseSuffix.stripTrailing().endsWith("吗")) {
                continue;
            }
            String clausePrefix = text.substring(clauseStart, start);
            if (ZH_CONDITIONAL_ADVICE_NEGATION_PATTERN.matcher(clausePrefix).find()) {
                continue;
            }
            String match = matcher.group();
            if (isAuthorizedZhMovementMatch(clausePrefix, match, clauseSuffix, authorizedPendingAction)) {
                if (isZhFirstPersonOrBeneficiaryPrefix(fpPrefix, clausePrefix, match)) {
                    if (carryCheckedUntil == null) {
                        carryCheckedUntil = new int[] { -1 };
                    }
                    String afterObj = ZH_AUTH_TRAILING_OBJECT_PATTERN.matcher(clauseSuffix).replaceFirst("");
                    String sameRest = ZH_AUTH_SAME_CLAUSE_JOIN_PATTERN.matcher(afterObj).replaceFirst("").strip();
                    if (hasCarryOverViolation(
                            text, clauseEnd, sameRest, false, fpPrefix,
                            activeCompanionOrNull, qi, authorizedPendingAction, carryCheckedUntil, carryDepth)) {
                        return true;
                    }
                }
                continue;
            }

            Matcher fpMatcher = fpPrefix.matcher(clausePrefix);
            if (fpMatcher.matches()
                    && (fpMatcher.group(1) == null || (pattern == ZH_WORLD_AND_INVENTORY_PATTERN
                            && !ZH_TOPIC_BLOCK_PATTERN.matcher(clausePrefix)
                                    .region(fpMatcher.start(1), fpMatcher.end(1))
                                    .useTransparentBounds(true).find()))
                    && satisfiesXianCompletion(fpMatcher.group(2), match, clauseSuffix)) {
                return true;
            }
            Matcher bareMatcher = (ZH_BENEFICIARY_START_PATTERN.matcher(match).find()
                    ? ZH_BARE_ADVERB_PREFIX_PATTERN : ZH_BARE_BENEFICIARY_PREFIX_PATTERN).matcher(clausePrefix);
            if (bareMatcher.matches() && satisfiesXianCompletion(bareMatcher.group(1), match, clauseSuffix)) {
                return true;
            }
            if (allowBareYi) {
                Matcher yiMatcher = ZH_BARE_YI_PREFIX_PATTERN.matcher(clausePrefix);
                if (yiMatcher.matches()
                        && (yiMatcher.group(1) != null || match.indexOf('已') >= 0)
                        && arePriorClausesFirstPersonOrFiller(
                                text, clauseStart, activeCompanionOrNull, qi.lastOpenBefore(start))) {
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
        String trimmedSuffix = clauseSuffix.stripLeading();
        return adverbs.indexOf('已') >= 0
                || match.indexOf('已') >= 0
                || match.indexOf('了') >= 0
                || match.indexOf('啦') >= 0
                || match.indexOf('咯') >= 0
                || match.endsWith("完毕")
                || match.endsWith("完成")
                || trimmedSuffix.startsWith("了")
                || trimmedSuffix.startsWith("啦");
    }

    private static boolean arePriorClausesFirstPersonOrFiller(
            String text, int clauseStart, PlanningCompanionId activeCompanionOrNull, int enclosingOpenQuote) {
        int sentenceStart = findSegmentStart(text, clauseStart, SENTENCE_DELIMITERS);
        if (enclosingOpenQuote >= sentenceStart) {
            sentenceStart = enclosingOpenQuote + 1;
        }
        if (sentenceStart >= clauseStart) {
            return true;
        }
        Pattern clauseStartPattern = activeCompanionOrNull == null
                ? ZH_FP_CLAUSE_START_DEFAULT
                : ZH_FP_CLAUSE_START_PATTERNS.get(activeCompanionOrNull);
        int segStart = sentenceStart;
        for (int i = sentenceStart; i <= clauseStart; i++) {
            if (i == clauseStart || isClauseDelimiter(text, i)) {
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
            String text,
            PlanningCompanionId activeCompanionOrNull,
            QuoteIndex[] quotes,
            AllowedActionType authorizedPendingAction,
            int carryDepth) {
        Pattern fpPrefix = activeCompanionOrNull == null
                ? EN_FP_PREFIX_DEFAULT
                : EN_FP_PREFIX_PATTERNS.get(activeCompanionOrNull);
        int[] carryCheckedUntil = null;
        Matcher matcher = EN_ACTION_ASSERTION_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            if (isInsideAttributedQuote(text, start, end, quotes)) {
                continue;
            }
            int clauseEnd = findClauseEnd(text, end);
            char endDelim = clauseEnd < text.length() ? text.charAt(clauseEnd) : '\0';
            if (endDelim == '?' || endDelim == '？') {
                continue;
            }
            int clauseStart = findClauseStart(text, start);
            String clausePrefix = text.substring(clauseStart, start);
            String clauseSuffix = text.substring(end, clauseEnd);
            String match = matcher.group();
            if (isAuthorizedEnMovementMatch(clausePrefix, match, clauseSuffix, authorizedPendingAction)) {
                if (isEnFirstPersonPrefix(fpPrefix, clausePrefix, match)) {
                    if (carryCheckedUntil == null) {
                        carryCheckedUntil = new int[] { -1 };
                    }
                    String afterObj = stripEnAuthTrailingObject(match, clauseSuffix);
                    String sameRest = EN_AUTH_SAME_CLAUSE_JOIN_PATTERN.matcher(afterObj).replaceFirst("").strip();
                    if (hasCarryOverViolation(
                            text, clauseEnd, sameRest, true, fpPrefix,
                            activeCompanionOrNull, quoteIndex(text, quotes),
                            authorizedPendingAction, carryCheckedUntil, carryDepth)) {
                        return true;
                    }
                }
                continue;
            }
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

    private static boolean isAuthorizedZhMovementMatch(
            String clausePrefix,
            String match,
            String clauseSuffix,
            AllowedActionType authorizedPendingAction) {
        if (authorizedPendingAction != AllowedActionType.STAY
                && authorizedPendingAction != AllowedActionType.FOLLOW) {
            return false;
        }
        if (match.indexOf('已') >= 0 || ZH_AUTH_COMPLETED_PREFIX_PATTERN.matcher(clausePrefix).find()) {
            return false;
        }
        String trimmedSuffix = clauseSuffix.stripLeading();
        if (ZH_AUTH_COMPLETED_SUFFIX_PATTERN.matcher(trimmedSuffix).find()) {
            return false;
        }
        Pattern allowed = authorizedPendingAction == AllowedActionType.STAY
                ? ZH_AUTH_STAY_MATCH_PATTERN
                : ZH_AUTH_FOLLOW_MATCH_PATTERN;
        return allowed.matcher(match).matches();
    }

    private static boolean isAuthorizedEnMovementMatch(
            String clausePrefix,
            String match,
            String clauseSuffix,
            AllowedActionType authorizedPendingAction) {
        if (authorizedPendingAction != AllowedActionType.STAY
                && authorizedPendingAction != AllowedActionType.FOLLOW) {
            return false;
        }
        if (EN_AUTH_COMPLETED_PREFIX_PATTERN.matcher(clausePrefix).find()
                || EN_AUTH_COMPLETED_SUFFIX_PATTERN.matcher(clauseSuffix).find()) {
            return false;
        }
        Pattern allowed = authorizedPendingAction == AllowedActionType.STAY
                ? EN_AUTH_STAY_MATCH_PATTERN
                : EN_AUTH_FOLLOW_MATCH_PATTERN;
        return allowed.matcher(match).matches();
    }

    private static boolean isZhFirstPersonOrBeneficiaryPrefix(
            Pattern fpPrefix, String clausePrefix, String match) {
        Matcher fpMatcher = fpPrefix.matcher(clausePrefix);
        if (fpMatcher.matches() && fpMatcher.group(1) == null) {
            return true;
        }
        Pattern barePattern = ZH_BENEFICIARY_START_PATTERN.matcher(match).find()
                ? ZH_BARE_ADVERB_PREFIX_PATTERN
                : ZH_BARE_BENEFICIARY_PREFIX_PATTERN;
        return barePattern.matcher(clausePrefix).matches();
    }

    private static boolean isEnFirstPersonPrefix(Pattern fpPrefix, String clausePrefix, String match) {
        return (EN_FP_MATCH_START_PATTERN.matcher(match).find()
                        && EN_CONNECTOR_ONLY_PATTERN.matcher(clausePrefix).matches())
                || fpPrefix.matcher(clausePrefix).matches();
    }

    private static String stripEnAuthTrailingObject(String match, String suffix) {
        boolean endsWithFollowing = match.length() >= 9
                && match.regionMatches(true, match.length() - 9, "following", 0, 9);
        Pattern pattern = endsWithFollowing
                ? EN_AUTH_TRAILING_YOU_PATTERN
                : EN_AUTH_TRAILING_FOR_YOU_PATTERN;
        return pattern.matcher(suffix).replaceFirst("");
    }

    /**
     * Re-checks the remainder of an exempted first-person movement clause and following clauses in
     * the same sentence with first-person subject carry-over until a sentence delimiter or another
     * subject is encountered. Only invoked when {@code authorizedPendingAction} is STAY or FOLLOW.
     */
    private static boolean hasCarryOverViolation(
            String text,
            int clauseEnd,
            String sameClauseRest,
            boolean english,
            Pattern fpPrefix,
            PlanningCompanionId activeCompanionOrNull,
            QuoteIndex qi,
            AllowedActionType authorizedPendingAction,
            int[] checkedUntil,
            int carryDepth) {
        int len = text.length();
        int sameResult = evaluateCarryOverSegment(
                sameClauseRest, false, len, english, fpPrefix, activeCompanionOrNull, authorizedPendingAction, carryDepth);
        if (sameResult == CARRY_VIOLATION) {
            return true;
        }
        if (sameResult == CARRY_STOP || clauseEnd < checkedUntil[0]) {
            return false;
        }
        Pattern leadPattern = english ? EN_CARRY_CLAUSE_LEAD_PATTERN : ZH_CARRY_CLAUSE_LEAD_PATTERN;
        int pos = clauseEnd;
        while (pos < len) {
            if (SENTENCE_DELIMITERS.indexOf(text.charAt(pos)) >= 0) {
                break;
            }
            int segStart = pos + 1;
            while (segStart < len && isClauseDelimiter(text, segStart)) {
                if (SENTENCE_DELIMITERS.indexOf(text.charAt(segStart)) >= 0) {
                    checkedUntil[0] = Math.max(checkedUntil[0], segStart);
                    return false;
                }
                segStart++;
            }
            if (segStart >= len) {
                break;
            }
            int segEnd = findClauseEnd(text, segStart);
            char segEndDelim = segEnd < len ? text.charAt(segEnd) : '\0';
            pos = segEnd;
            checkedUntil[0] = Math.max(checkedUntil[0], segEnd);
            if (qi.isAttributed(text, qi.outermostIndex(segStart, segEnd))) {
                continue;
            }
            String seg = text.substring(segStart, segEnd).strip();
            if (seg.isEmpty()) {
                continue;
            }
            String rest = leadPattern.matcher(seg).replaceFirst("").strip();
            boolean isQuestion = segEndDelim == '?' || segEndDelim == '？' || (!english && seg.endsWith("吗"));
            int result = evaluateCarryOverSegment(
                    rest, isQuestion, len, english, fpPrefix, activeCompanionOrNull, authorizedPendingAction, carryDepth);
            if (result == CARRY_VIOLATION) {
                return true;
            }
            if (result == CARRY_STOP) {
                return false;
            }
        }
        return false;
    }

    private static int evaluateCarryOverSegment(
            String rest,
            boolean isQuestion,
            int enclosingLength,
            boolean english,
            Pattern fpPrefix,
            PlanningCompanionId activeCompanionOrNull,
            AllowedActionType authorizedPendingAction,
            int carryDepth) {
        if (rest.isEmpty()) {
            return CARRY_CONTINUE;
        }
        if (english) {
            if (EN_CARRY_OTHER_SUBJECT_PATTERN.matcher(rest).lookingAt()) {
                return CARRY_STOP;
            }
            if (!isQuestion) {
                if (carryDepth >= MAX_CARRY_DEPTH) {
                    return CARRY_VIOLATION;
                }
                boolean startsWithFp = EN_CARRY_FP_START_PATTERN.matcher(rest).find()
                        || (activeCompanionOrNull != null
                                && EN_COMPANION_PATTERNS.get(activeCompanionOrNull).matcher(rest).lookingAt());
                String candidate = startsWithFp ? rest : "I " + rest;
                if (candidate.length() < enclosingLength
                        && hasEnFirstPersonActionMatch(
                                candidate,
                                activeCompanionOrNull,
                                new QuoteIndex[] { QuoteIndex.EMPTY },
                                authorizedPendingAction,
                                carryDepth + 1)) {
                    return CARRY_VIOLATION;
                }
            }
            return hasEnCarryOverOtherSubject(rest, fpPrefix, authorizedPendingAction)
                    ? CARRY_STOP
                    : CARRY_CONTINUE;
        }
        if (ZH_CARRY_OTHER_SUBJECT_START_PATTERN.matcher(rest).find()) {
            return CARRY_STOP;
        }
        if (!isQuestion) {
            if (carryDepth >= MAX_CARRY_DEPTH) {
                return CARRY_VIOLATION;
            }
            Pattern clauseStart = activeCompanionOrNull == null
                    ? ZH_FP_CLAUSE_START_DEFAULT
                    : ZH_FP_CLAUSE_START_PATTERNS.get(activeCompanionOrNull);
            String candidate = clauseStart.matcher(rest).find() ? rest : "我" + rest;
            if (candidate.length() < enclosingLength
                    && hasZhFirstPersonActionMatches(
                            candidate,
                            activeCompanionOrNull,
                            new QuoteIndex[] { QuoteIndex.EMPTY },
                            authorizedPendingAction,
                            carryDepth + 1)) {
                return CARRY_VIOLATION;
            }
        }
        return hasZhCarryOverOtherSubject(rest, fpPrefix, authorizedPendingAction)
                ? CARRY_STOP
                : CARRY_CONTINUE;
    }

    private static boolean hasZhCarryOverOtherSubject(
            String clause, Pattern fpPrefix, AllowedActionType authorizedPendingAction) {
        if (!ZH_OTHER_SUBJECT_PATTERN.matcher(clause).find()) {
            return false;
        }
        Matcher m = ZH_COMPANION_CONTROL_PATTERN.matcher(clause);
        if (m.find()) {
            String prefix = clause.substring(0, m.start());
            String match = m.group();
            String suffix = clause.substring(m.end());
            if ((ZH_BARE_ADVERB_PREFIX_PATTERN.matcher(prefix).matches()
                            || isZhFirstPersonOrBeneficiaryPrefix(fpPrefix, prefix, match))
                    && isAuthorizedZhMovementMatch(prefix, match, suffix, authorizedPendingAction)) {
                String rest = ZH_AUTH_TRAILING_OBJECT_PATTERN.matcher(suffix).replaceFirst("");
                return ZH_OTHER_SUBJECT_PATTERN.matcher(prefix).find()
                        || ZH_OTHER_SUBJECT_PATTERN.matcher(rest).find();
            }
        }
        return true;
    }

    private static boolean hasEnCarryOverOtherSubject(
            String clause, Pattern fpPrefix, AllowedActionType authorizedPendingAction) {
        if (!EN_CARRY_OTHER_SUBJECT_PATTERN.matcher(clause).find()) {
            return false;
        }
        Matcher m = EN_ACTION_ASSERTION_PATTERN.matcher(clause);
        if (m.find()) {
            String prefix = clause.substring(0, m.start());
            String match = m.group();
            String suffix = clause.substring(m.end());
            if ((EN_CONNECTOR_ONLY_PATTERN.matcher(prefix).matches()
                            || fpPrefix.matcher(prefix).matches()
                            || fpPrefix.matcher("I " + prefix).matches())
                    && isAuthorizedEnMovementMatch(prefix, match, suffix, authorizedPendingAction)) {
                String rest = stripEnAuthTrailingObject(match, suffix);
                return EN_CARRY_OTHER_SUBJECT_PATTERN.matcher(prefix).find()
                        || EN_CARRY_OTHER_SUBJECT_PATTERN.matcher(rest).find();
            }
        }
        return true;
    }

    private static boolean hasNonExemptZhActionMatch(
            String text, Pattern pattern, boolean worldOrInventory, QuoteIndex[] quotes) {
        return hasNonExemptZhActionMatch(text, pattern, worldOrInventory, quotes, AllowedActionType.NONE, null);
    }

    private static boolean hasNonExemptZhActionMatch(
            String text,
            Pattern pattern,
            boolean worldOrInventory,
            QuoteIndex[] quotes,
            AllowedActionType authorizedPendingAction,
            int[] authorizedExemptions) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            if (isInsideAttributedQuote(text, start, end, quotes)) {
                continue;
            }
            int clauseStart = findClauseStart(text, start);
            String clausePrefix = text.substring(clauseStart, start);
            if (ZH_CONDITIONAL_ADVICE_NEGATION_PATTERN.matcher(clausePrefix).find()) {
                continue;
            }
            if (worldOrInventory && isExemptZhWorldMatch(clausePrefix, matcher.group(), text.substring(end))) {
                continue;
            }
            if (authorizedPendingAction != AllowedActionType.NONE) {
                if (authorizedExemptions[0] >= MAX_CARRY_DEPTH) {
                    return true;
                }
                if (!ZH_AUTH_THIRD_PERSON_PATTERN.matcher(clausePrefix).find()) {
                    String clauseSuffix = text.substring(end, findClauseEnd(text, end));
                    if (isAuthorizedZhMovementMatch(
                            clausePrefix, matcher.group(), clauseSuffix, authorizedPendingAction)) {
                        authorizedExemptions[0]++;
                        continue;
                    }
                }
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
        boolean isBareYi = bareYi.matches();
        Matcher stateMatch = isBareYi ? bareYi : ZH_ACTIVE_LE_MATCH_PATTERN.matcher(match);
        if (isBareYi || stateMatch.matches()) {
            return !ZH_ACTOR_END_PATTERN.matcher(clausePrefix).find()
                    && ((isBareYi ? ZH_ATTRIBUTIVE_SUFFIX_PATTERN.matcher(suffix).find() : suffix.startsWith("的"))
                            || isNonActorZhStatePredicate(clausePrefix, stateMatch.group(1), suffix));
        }
        return false;
    }

    private static boolean isNonActorZhStatePredicate(String clausePrefix, String verb, String suffix) {
        return !ZH_CONNECTOR_OR_ADVERB_ONLY_PATTERN.matcher(clausePrefix).matches()
                && (ZH_STATE_WORLD_VERBS.contains(verb)
                        || ((verb.endsWith("好") || verb.endsWith("完")) && "搬挪".indexOf(verb.charAt(0)) < 0))
                && ZH_STATE_SUFFIX_PATTERN.matcher(suffix).find();
    }

    private static boolean hasNonExemptEnActionMatch(
            String text,
            QuoteIndex[] quotes,
            AllowedActionType authorizedPendingAction,
            int[] authorizedExemptions) {
        Matcher matcher = EN_ACTION_ASSERTION_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            if (isInsideAttributedQuote(text, start, end, quotes)) {
                continue;
            }
            int clauseStart = findClauseStart(text, start);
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
            if (authorizedPendingAction != AllowedActionType.NONE) {
                if (authorizedExemptions[0] >= MAX_CARRY_DEPTH) {
                    return true;
                }
                if (!EN_AUTH_THIRD_PERSON_PATTERN.matcher(clausePrefix).find()) {
                    String clauseSuffix = text.substring(end, findClauseEnd(text, end));
                    if (isAuthorizedEnMovementMatch(clausePrefix, match, clauseSuffix, authorizedPendingAction)) {
                        authorizedExemptions[0]++;
                        continue;
                    }
                }
            }
            return true;
        }
        return false;
    }

    private static QuoteIndex quoteIndex(String text, QuoteIndex[] holder) {
        QuoteIndex idx = holder[0];
        if (idx == null) {
            idx = QuoteIndex.build(text);
            holder[0] = idx;
        }
        return idx;
    }

    private static boolean isInsideAttributedQuote(String text, int start, int end, QuoteIndex[] quotes) {
        QuoteIndex qi = quoteIndex(text, quotes);
        return qi.isAttributed(text, qi.outermostIndex(start, end));
    }

    private static boolean hasAttributedQuotePrefix(String text, int openIdx) {
        int p = stripTrailingHorizontalSpace(text, openIdx);
        if (p > 0 && "：:，,".indexOf(text.charAt(p - 1)) >= 0) {
            p = stripTrailingHorizontalSpace(text, p - 1);
        }
        String attr = text.substring(findClauseStart(text, p), p);
        Matcher zh = ZH_QUOTE_ATTR_PATTERN.matcher(attr);
        if (zh.matches()) {
            return !ZH_QUOTE_GAP_BLOCK_PATTERN.matcher(zh.group(1)).find();
        }
        return EN_QUOTE_ATTR_PATTERN.matcher(attr).matches();
    }

    /** Single-pass O(N) quote index (per-kind LIFO stacks + toggled ASCII {@code "}) with O(log Q) lookup. */
    private static final class QuoteIndex {
        private static final int[] EMPTY_INTS = new int[0];
        private static final QuoteIndex EMPTY =
                new QuoteIndex(EMPTY_INTS, EMPTY_INTS, EMPTY_INTS, 0, EMPTY_INTS, EMPTY_INTS, 0, Integer.MAX_VALUE);

        private final int[] maxOpen;
        private final int[] maxClose;
        private final int[] maxHasNl;
        private final byte[] maxAttrState; // 0=unknown, 1=yes, 2=no
        private final int maxCount;
        private final int[] eventPos;
        private final int[] eventTopOpen;
        private final int eventCount;
        private final int firstUnclosedOpen;

        private QuoteIndex(
                int[] maxOpen, int[] maxClose, int[] maxHasNl, int maxCount,
                int[] eventPos, int[] eventTopOpen, int eventCount, int firstUnclosedOpen) {
            this.maxOpen = maxOpen;
            this.maxClose = maxClose;
            this.maxHasNl = maxHasNl;
            this.maxAttrState = maxCount == 0 ? null : new byte[maxCount];
            this.maxCount = maxCount;
            this.eventPos = eventPos;
            this.eventTopOpen = eventTopOpen;
            this.eventCount = eventCount;
            this.firstUnclosedOpen = firstUnclosedOpen;
        }

        static QuoteIndex build(String text) {
            int len = text.length();
            int[][] stacks = null;
            int[] depths = null;
            int[] slotOpen = null;
            int[] slotClose = null;
            int[] slotNl = null;
            int[] evPos = null;
            int[] evTop = null;
            int slotCount = 0;
            int evCount = 0;
            int asciiSlot = -1;
            int nlCount = 0;
            for (int i = 0; i < len; i++) {
                char ch = text.charAt(i);
                if (ch == '\n' || ch == '\r') {
                    nlCount++;
                    continue;
                }
                int openKind = -1; // 0..3 paired, 4 ASCII "
                int closedSlot = -1;
                if (ch == '"') {
                    if (asciiSlot < 0) {
                        openKind = 4;
                    } else {
                        closedSlot = asciiSlot;
                        asciiSlot = -1;
                    }
                } else {
                    int ok = QUOTE_OPENS.indexOf(ch);
                    if (ok >= 0) {
                        openKind = ok;
                    } else if (depths != null) {
                        int ck = QUOTE_CLOSES.indexOf(ch);
                        if (ck >= 0 && depths[ck] > 0 && !(ch == '’' && isBetweenAsciiLetters(text, i))) {
                            closedSlot = stacks[ck][--depths[ck]];
                        }
                    }
                }
                if (openKind < 0 && closedSlot < 0) {
                    continue;
                }
                int topOpen;
                if (openKind >= 0) {
                    if (slotOpen == null) {
                        slotOpen = new int[8];
                        slotClose = new int[8];
                        slotNl = new int[8];
                        evPos = new int[16];
                        evTop = new int[16];
                    } else if (slotCount == slotOpen.length) {
                        int next = slotCount * 2;
                        slotOpen = Arrays.copyOf(slotOpen, next);
                        slotClose = Arrays.copyOf(slotClose, next);
                        slotNl = Arrays.copyOf(slotNl, next);
                    }
                    int s = slotCount++;
                    slotOpen[s] = i;
                    slotClose[s] = -1;
                    slotNl[s] = nlCount;
                    if (openKind == 4) {
                        asciiSlot = s;
                    } else {
                        if (stacks == null) {
                            stacks = new int[QUOTE_OPENS.length()][];
                            depths = new int[QUOTE_OPENS.length()];
                        }
                        if (stacks[openKind] == null) {
                            stacks[openKind] = new int[4];
                        } else if (depths[openKind] == stacks[openKind].length) {
                            stacks[openKind] = Arrays.copyOf(stacks[openKind], stacks[openKind].length * 2);
                        }
                        stacks[openKind][depths[openKind]++] = s;
                    }
                    topOpen = i;
                } else {
                    slotClose[closedSlot] = i;
                    slotNl[closedSlot] = nlCount > slotNl[closedSlot] ? 1 : 0;
                    topOpen = asciiSlot >= 0 ? slotOpen[asciiSlot] : -1;
                    if (depths != null) {
                        for (int k = 0; k < depths.length; k++) {
                            if (depths[k] > 0) {
                                int cand = slotOpen[stacks[k][depths[k] - 1]];
                                if (cand > topOpen) {
                                    topOpen = cand;
                                }
                            }
                        }
                    }
                }
                if (evCount == evPos.length) {
                    int next = evCount * 2;
                    evPos = Arrays.copyOf(evPos, next);
                    evTop = Arrays.copyOf(evTop, next);
                }
                evPos[evCount] = i;
                evTop[evCount++] = topOpen;
            }
            if (slotCount == 0) {
                return EMPTY;
            }
            int firstUnclosed = Integer.MAX_VALUE;
            int maxCount = 0;
            int prevMaxClose = -1;
            for (int s = 0; s < slotCount; s++) {
                int close = slotClose[s];
                if (close < 0) {
                    if (slotOpen[s] < firstUnclosed) {
                        firstUnclosed = slotOpen[s];
                    }
                } else if (close > prevMaxClose) {
                    slotOpen[maxCount] = slotOpen[s];
                    slotClose[maxCount] = close;
                    slotNl[maxCount] = slotNl[s];
                    prevMaxClose = close;
                    maxCount++;
                }
            }
            return new QuoteIndex(slotOpen, slotClose, slotNl, maxCount, evPos, evTop, evCount, firstUnclosed);
        }

        int outermostIndex(int start, int end) {
            if (start <= 0 || maxCount == 0) {
                return -1;
            }
            int k = Arrays.binarySearch(maxClose, 0, maxCount, end);
            if (k < 0) {
                k = -k - 1;
            }
            return (k < maxCount && maxOpen[k] < start) ? k : -1;
        }

        boolean isAttributed(String text, int k) {
            if (k < 0) {
                return false;
            }
            byte state = maxAttrState[k];
            if (state != 0) {
                return state == 1;
            }
            int openIdx = maxOpen[k];
            boolean ok = openIdx > 0
                    && openIdx < firstUnclosedOpen
                    && maxHasNl[k] == 0
                    && hasAttributedQuotePrefix(text, openIdx);
            maxAttrState[k] = ok ? (byte) 1 : (byte) 2;
            return ok;
        }

        int lastOpenBefore(int start) {
            if (start <= 0 || eventCount == 0) {
                return -1;
            }
            int idx = Arrays.binarySearch(eventPos, 0, eventCount, start - 1);
            if (idx < 0) {
                idx = -idx - 2;
            }
            return idx >= 0 ? eventTopOpen[idx] : -1;
        }
    }

    private static int stripTrailingHorizontalSpace(String text, int end) {
        int i = end;
        while (i > 0) {
            char ch = text.charAt(i - 1);
            if (ch == '\n' || ch == '\r' || !Character.isWhitespace(ch)) {
                break;
            }
            i--;
        }
        return i;
    }

    private static boolean isClauseDelimiter(String text, int idx) {
        char ch = text.charAt(idx);
        if (CLAUSE_DELIMITERS.indexOf(ch) >= 0) {
            return true;
        }
        if (ch == '\'' || ch == '’') {
            return !isBetweenAsciiLetters(text, idx);
        }
        if (ch == '-') {
            return !(idx > 0 && idx + 1 < text.length()
                    && isAsciiWordChar(text.charAt(idx - 1))
                    && isAsciiWordChar(text.charAt(idx + 1)));
        }
        return false;
    }

    private static int findClauseStart(String text, int index) {
        int i = index;
        while (i > 0 && !isClauseDelimiter(text, i - 1)) {
            i--;
        }
        return i;
    }

    private static int findClauseEnd(String text, int index) {
        int i = index;
        int len = text.length();
        while (i < len && !isClauseDelimiter(text, i)) {
            i++;
        }
        return i;
    }

    private static int findSegmentStart(String text, int index, String delimiters) {
        int i = index;
        while (i > 0 && delimiters.indexOf(text.charAt(i - 1)) < 0) {
            i--;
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

    private static boolean isAsciiLetter(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    private static boolean isBetweenAsciiLetters(String text, int idx) {
        return idx > 0 && idx + 1 < text.length()
                && isAsciiLetter(text.charAt(idx - 1))
                && isAsciiLetter(text.charAt(idx + 1));
    }

    private static boolean isAsciiWordChar(char ch) {
        return isAsciiLetter(ch) || (ch >= '0' && ch <= '9') || ch == '_';
    }

    private static String truncateToken(String token, int maxLen) {
        return token.length() <= maxLen ? token : token.substring(0, maxLen);
    }

    private static Map<PlanningCompanionId, Pattern> companionPatternMap(
            Function<PlanningCompanionId, Pattern> builder) {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            map.put(companion, builder.apply(companion));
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
                "(?i)^\\s*+(?:(?:" + ZH_DISCOURSE_CONNECTOR + "|" + ZH_COMPLIANCE + ")\\s*+)*+"
                        + "(?:(" + ZH_BA_SPAN_CHAR + "{1,20}?)\\s*+)??"
                        + zhFirstPersonActorGroup(activeCompanion)
                        + "((?:\\s*+" + ZH_MOD_UNIT + ")*+)\\s*$");
    }

    private static Pattern buildZhFirstPersonClauseStartPattern(PlanningCompanionId activeCompanion) {
        return Pattern.compile(
                "(?i)^\\s*+(?:" + ZH_DISCOURSE_CONNECTOR + "\\s*+)*+"
                        + zhFirstPersonActorGroup(activeCompanion));
    }

    private static Pattern buildEnFirstPersonPrefixPattern(PlanningCompanionId activeCompanion) {
        String actor = activeCompanion == null
                ? "(?:i've|we've|i'm|we're|i\\s+am|we\\s+are|i|we)"
                : "(?:i've|we've|i'm|we're|i\\s+am|we\\s+are|i|we|"
                        + Pattern.quote(activeCompanion.id()) + ")";
        return Pattern.compile(
                "(?i)^\\s*+(?:" + EN_DISCOURSE_CONNECTOR + "\\s++)*+"
                        + actor + "\\b(?:\\s++(?:have|has|had|am|is|are|already|just|now|also|"
                        + EN_MANNER_ADV + "))*+\\s+$");
    }
}
