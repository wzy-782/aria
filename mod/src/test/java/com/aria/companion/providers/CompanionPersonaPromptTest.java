package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnToolContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Regression and loopback-integration tests for {@link CompanionPersonaPrompt} covering
 * Layer-1 canon accuracy, Layer-3 isolation, cross-companion isolation, v1 banned terms,
 * Wave 3 anti-AI style guardrails, static/client/I-O constraints, UTF-8 byte budgets,
 * and real {@link OpenAiCompatibleCloudProvider} ordinary + planning request delivery.
 */
class CompanionPersonaPromptTest {

    private static final int MAX_PERSONA_UTF8_BYTES = 8_000;
    private static final int MIN_PERSONA_UTF8_BYTES = 400;
    private static final int MIN_WAVE3C_PERSONA_UTF8_BYTES = 4_500;
    private static final int MAX_ORDINARY_SYSTEM_UTF8_BYTES = 11_000;
    private static final int MAX_AMBIENT_IDENTITY_UTF8_BYTES = 240;

    private static final SessionContext SESSION =
            new SessionContext("sess-persona-001", "save-persona-alpha", "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot HELD_IRON_INGOT = HeldItemSnapshot.of(
            "minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of());

    private static final Map<PlanningCompanionId, String> COMPANION_ZH_NAMES = Map.of(
            PlanningCompanionId.ARIA, "艾莉娅",
            PlanningCompanionId.EMBER, "艾姆柏",
            PlanningCompanionId.LYRA, "莉拉");

    /**
     * Terms forbidden on the Layer-1A selection screen (and kept out of concise ambient lines),
     * but permitted in post-recruitment Layer-1B persona prompts (with "弟弟" scoped to Ember only).
     */
    private static final List<String> SELECTION_SCREEN_1A_ONLY_TERMS = List.of(
            "测绘局",
            "局里",
            "弟弟");

    private static final List<String> LAYER3_AND_INSTITUTIONAL_BANNED_TERMS = List.of(
            "托马斯",
            "埃德温",
            "第四座城",
            "银印",
            "返程名额",
            "财产调查",
            "第 417 号",
            "417",
            "检疫",
            "失联",
            "小六岁",
            "学徒",
            "合伙",
            "毕业设计",
            "教授",
            "延期返程",
            "账簿",
            "面包师",
            "author_only",
            "save_observed",
            "地理测绘、远地勘察及特别事务总局",
            "远地勘察",
            "特别事务",
            "总局",
            "父亲",
            "妹妹",
            "姐姐",
            "面包店",
            "延缓衰老",
            "替代者",
            "意识融合",
            "值班员",
            "共享梦境",
            "snapshot",
            "数据库",
            "本存档");

    private static final List<String> PROMPT_ONLY_INTERNAL_MARKERS = List.of(
            "JSON",
            "*",
            "（",
            "）");

    private static final List<String> V1_AND_SECRET_BANNED_TERMS = List.of(
            "星图协会",
            "星图册",
            "方位环",
            "十三颗星",
            "十三格",
            "星晶",
            "大断层",
            "灰炉镇",
            "折光台",
            "柯林",
            "老耿",
            "老巴伦",
            "梅姨",
            "维斯",
            "记星官",
            "铁砧理事会",
            "提灯互助社",
            "Amber",
            "Lira",
            "自书星图",
            "第十三颗星",
            "尖顶帽",
            "星图",
            "提灯",
            "非学院派",
            "商队",
            "汛水",
            "足迹先于墨水",
            "双证方成定论",
            "画图不替人走路",
            "野外手记",
            "羊皮路图",
            "黄铜罗盘",
            "烤大麦饼",
            "干艾草茶",
            "炒南瓜籽",
            "水黾",
            "小歪头狼",
            "火石与盐",
            "崖边矿镇",
            "铜阀",
            "红石回路",
            "水车齿轮",
            "暖光防风铜灯",
            "教徒看图",
            "铜壶清哨",
            "顺滑门轴",
            "四拍水车",
            "咸麦饼",
            "姜丝炖梨",
            "烤栗子",
            "火石盐",
            "青绿镜黄铜护目镜",
            "黄领巾",
            "扳手工具囊",
            "早年记忆略糊",
            "研墨",
            "纸灯",
            "烘大麦茶",
            "单界实证",
            "古碑文",
            "旧皮笔记",
            "脆苹果圈",
            "迷迭香粗盐烤土豆",
            "冷泡薄荷水",
            "缺口铁杯",
            "肉桂大麦茶",
            "素压叶夹",
            "压蕨叶",
            "无用机械玩具",
            "分清物件隐私",
            "省力耐用",
            "随时停得住",
            "离营",
            "离灶",
            "ARIA_LLM_API_KEY",
            ".env");

    private static final Map<PlanningCompanionId, List<String>> CHARACTER_DISTINCT_TRAITS = Map.of(
            PlanningCompanionId.ARIA, List.of(
                    "外勤测绘",
                    "备选方案",
                    "撤回退路",
                    "代价",
                    "找退路也因自己想去",
                    "婉拒也不僵",
                    "冷幽默",
                    "冷静提醒一次代价与退路，玩家坚持就顺畅配合"),
            PlanningCompanionId.EMBER, List.of(
                    "工匠作坊",
                    "工程与器械制造维护",
                    "资料靠不可靠",
                    "瓶颈",
                    "省不省力划不划算",
                    "重在较真兴奋",
                    "见巧做法",
                    "直白提醒一次，玩家拍板就利落配合"),
            PlanningCompanionId.LYRA, List.of(
                    "外勤研究",
                    "魔法风物",
                    "甜点",
                    "不暗示自己会用模组法术",
                    "不当通透前辈",
                    "答得上未必猜准玩家为何问",
                    "玩家赶时间就直给可行路线",
                    "冷玩笑",
                    "温和提醒一次，玩家拍板即配合"));

    private static final Map<PlanningCompanionId, String> SITUATIONS_RETAINED_RECIPE_EXAMPLES = Map.of(
            PlanningCompanionId.ARIA,
            "卡在中间那道前置了，直接摆料合不出来。先做前置再套主料，省得白糟蹋材料。",
            PlanningCompanionId.EMBER,
            "这页确实写得乱。你别从头看，先看最后一步要什么，倒着把前面几道补齐就顺了。",
            PlanningCompanionId.LYRA,
            "前面按图凑就行，最后那步光看纸面我也摸不准它图什么，凑一份试试就知道了。");

    private static final List<String> EXPECTED_EXAMPLE_LABELS = List.of(
            "问你是谁", "问为何同行", "看陌生装备", "没查到做法",
            "问我们在哪", "应下等候", "问下一步", "看复杂配方");

    private static final List<String> REMOVED_BOILERPLATE_TERMS = List.of(
            "Minecraft 冒险旅伴", "冒险旅伴", "冒险伙伴", "协助识别物品", "只读盘点容器");

    private static final List<String> FORBIDDEN_METRIC_TOKENS = List.of(
            "好感度", "affection_score", "relationship_level", "trust_points",
            "punishment_score", "惩罚分", "relationship_meter", "trust_score",
            "backlog_penalty", "task_backlog_score", "affinity_score", "bond_level",
            "惩罚值", "信任分", "任务积压分");

    private HttpServer mockServer;
    private int serverPort;
    private final AtomicInteger requestCount = new AtomicInteger(0);
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>("");
    private final List<OpenAiCompatibleCloudProvider> providersToClose = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        requestCount.set(0);
        lastRequestBody.set("");
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "persona-qa-http");
            t.setDaemon(true);
            return t;
        }));
        mockServer.createContext("/", exchange -> {
            requestCount.incrementAndGet();
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastRequestBody.set(reqBody);
            sendJson(exchange, 200, """
                    {
                      "id": "chatcmpl-persona-test",
                      "model": "gpt-4.1-mini",
                      "choices": [{
                        "index": 0,
                        "message": {
                          "role": "assistant",
                          "content": "{\\"dialogue\\":\\"先把手头的铁锭点清楚再说。\\",\\"overhead_bubble\\":\\"先点清铁锭\\"}"
                        },
                        "finish_reason": "stop"
                      }]
                    }
                    """);
        });
        mockServer.start();
        serverPort = mockServer.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        for (OpenAiCompatibleCloudProvider provider : providersToClose) {
            provider.shutdown();
        }
        providersToClose.clear();
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    void nullDefaultsToAriaAndAllCompanionsSatisfyPrefixDistinctnessAndUtf8ByteCap() {
        String nullPrompt = CompanionPersonaPrompt.identityOpeningLine(null);
        String ariaPrompt = CompanionPersonaPrompt.identityOpeningLine(PlanningCompanionId.ARIA);
        assertEquals(ariaPrompt, nullPrompt, "identityOpeningLine(null) must match ARIA exactly");

        Set<String> seenPrompts = new LinkedHashSet<>();
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String prompt = CompanionPersonaPrompt.identityOpeningLine(companion);
            assertNotNull(prompt);
            assertFalse(prompt.isBlank(), companion + " persona prompt must not be blank");

            String expectedPrefix = "你是 " + companion.displayName() + "，";
            assertTrue(
                    prompt.startsWith(expectedPrefix),
                    companion + " prompt must start with '" + expectedPrefix + "', got: " + prompt);

            int utf8Bytes = prompt.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(
                    utf8Bytes >= MIN_PERSONA_UTF8_BYTES && utf8Bytes <= MAX_PERSONA_UTF8_BYTES,
                    companion + " UTF-8 byte count out of bounds (" + utf8Bytes + " bytes, max "
                            + MAX_PERSONA_UTF8_BYTES + ")");
            assertTrue(seenPrompts.add(prompt), companion + " prompt must be distinct from the other companions");
        }
        assertEquals(3, seenPrompts.size());
    }

    @Test
    void enforcesCrossCompanionLayer3InstitutionalAndV1IsolationAcrossAllCompanions() {
        assertEquals(
                CompanionPersonaPrompt.ambientIdentityLine(PlanningCompanionId.ARIA),
                CompanionPersonaPrompt.ambientIdentityLine(null),
                "ambientIdentityLine(null) must match ARIA exactly");

        Set<String> seenAmbient = new LinkedHashSet<>();
        CloudProviderConfig ambientCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:" + serverPort + "/v1", "gpt-4.1-mini", 5_000, 512);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String prompt = CompanionPersonaPrompt.identityOpeningLine(companion);
            assertPromptIsolatedAndClean(companion, "identityOpeningLine", prompt);

            if (companion == PlanningCompanionId.EMBER) {
                assertTrue(prompt.contains("弟弟"), "Ember Layer-1B prompt should include 弟弟");
            } else {
                assertFalse(prompt.contains("弟弟"), companion + " must not mention Ember's 弟弟");
            }

            String ambient = CompanionPersonaPrompt.ambientIdentityLine(companion);
            assertNotNull(ambient);
            assertFalse(ambient.isBlank(), companion + " ambientIdentityLine must not be blank");
            assertTrue(
                    ambient.contains(companion.displayName()),
                    companion + " ambientIdentityLine must include display name");
            int ambientBytes = ambient.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(
                    ambientBytes <= MAX_AMBIENT_IDENTITY_UTF8_BYTES,
                    companion + " ambientIdentityLine exceeded byte cap (" + ambientBytes + " bytes)");
            assertPromptIsolatedAndClean(companion, "ambientIdentityLine", ambient);
            for (String selectionOnly : SELECTION_SCREEN_1A_ONLY_TERMS) {
                assertFalse(
                        ambient.contains(selectionOnly),
                        companion + " ambientIdentityLine must stay free of 1A-excluded term: " + selectionOnly);
            }
            assertFalse(ambient.contains("\n") || ambient.contains("\r"),
                    companion + " ambientIdentityLine must remain a single line");
            assertTrue(seenAmbient.add(ambient),
                    companion + " ambientIdentityLine must be distinct from the other companions");

            // Also scan the full assembled ambient system prompt for cross-companion (EN/id/ZH) and banned terms.
            AmbientReactionRequest ambReq = new AmbientReactionRequest(
                    SESSION, companion.id(), CompanionMood.CALM, "unfamiliar_block",
                    "前方有陌生方块", "陌生方块", "前方", "minecraft:overworld", "day", 1.0d, List.of());
            String ambientSys = CloudPromptAssembler.buildAmbientReactionPayload(ambientCfg, ambReq)
                    .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            String lowerAmbientSys = ambientSys.toLowerCase(Locale.ROOT);
            for (PlanningCompanionId other : PlanningCompanionId.values()) {
                if (other == companion) {
                    continue;
                }
                assertFalse(ambientSys.contains(other.displayName()),
                        companion + " ambient system prompt leaked " + other.displayName());
                assertFalse(lowerAmbientSys.contains(other.id()),
                        companion + " ambient system prompt leaked id " + other.id());
                assertFalse(ambientSys.contains(COMPANION_ZH_NAMES.get(other)),
                        companion + " ambient system prompt leaked ZH name " + COMPANION_ZH_NAMES.get(other));
            }
            for (String forbidden : LAYER3_AND_INSTITUTIONAL_BANNED_TERMS) {
                assertFalse(lowerAmbientSys.contains(forbidden.toLowerCase(Locale.ROOT)),
                        companion + " ambient system prompt leaked Layer-3 term: " + forbidden);
            }
            for (String v1Term : V1_AND_SECRET_BANNED_TERMS) {
                assertFalse(ambientSys.contains(v1Term),
                        companion + " ambient system prompt leaked v1/secret term: " + v1Term);
            }
            for (String selectionOnly : SELECTION_SCREEN_1A_ONLY_TERMS) {
                assertFalse(ambientSys.contains(selectionOnly),
                        companion + " ambient system prompt leaked 1A-excluded term: " + selectionOnly);
            }
            assertFalse(ambientSys.contains("万象索引"),
                    companion + " ambient system prompt must not contain 万象索引");
        }
        assertEquals(3, seenAmbient.size());
    }

    private static void assertPromptIsolatedAndClean(
            PlanningCompanionId companion, String label, String text) {
        String lower = text.toLowerCase(Locale.ROOT);

        // Cross-companion isolation (EN display name, lowercase id, and ZH name)
        for (PlanningCompanionId other : PlanningCompanionId.values()) {
            if (other == companion) {
                continue;
            }
            assertFalse(
                    text.contains(other.displayName()),
                    companion + " " + label + " must not mention " + other.displayName());
            assertFalse(
                    lower.contains(other.id()),
                    companion + " " + label + " must not contain lowercase id '" + other.id() + "'");
            String otherZh = COMPANION_ZH_NAMES.get(other);
            assertFalse(
                    text.contains(otherZh),
                    companion + " " + label + " must not mention Chinese name '" + otherZh + "'");
        }

        // Layer-3 author_only secrets & full institutional jargon
        for (String forbidden : LAYER3_AND_INSTITUTIONAL_BANNED_TERMS) {
            assertFalse(
                    lower.contains(forbidden.toLowerCase(Locale.ROOT)),
                    companion + " " + label + " must not leak Layer-3/institutional/internal term: " + forbidden);
        }

        // Internal prompt format & stage-action symbols
        for (String marker : PROMPT_ONLY_INTERNAL_MARKERS) {
            assertFalse(
                    text.contains(marker),
                    companion + " " + label + " must not embed internal/stage-action marker: " + marker);
        }

        // v1 banned lore terms, misspellings, and secret references
        for (String v1Term : V1_AND_SECRET_BANNED_TERMS) {
            assertFalse(
                    text.contains(v1Term),
                    companion + " " + label + " must not contain v1/misspelled/secret term: " + v1Term);
        }
        assertFalse(
                text.contains("万象索引"),
                companion + " " + label + " must not contain superseded manual term 万象索引");
    }

    @Test
    void sourceMaintainsPackagePrivateStaticContractWithZeroClientImportsIoOrSecrets() throws IOException {
        int modifiers = CompanionPersonaPrompt.class.getModifiers();
        assertFalse(Modifier.isPublic(modifiers), "CompanionPersonaPrompt must remain package-private");
        assertTrue(Modifier.isFinal(modifiers), "CompanionPersonaPrompt must remain final");
        Constructor<?>[] constructors = CompanionPersonaPrompt.class.getDeclaredConstructors();
        assertEquals(1, constructors.length);
        assertTrue(Modifier.isPrivate(constructors[0].getModifiers()));

        Path sourcePath = Path.of("src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java");
        String source = Files.readString(sourcePath, StandardCharsets.UTF_8);

        assertFalse(source.contains("net.minecraft.client"), "Must never import net.minecraft.client.*");
        assertFalse(source.contains("java.io"), "Must never perform runtime file I/O");
        assertFalse(source.contains("java.nio"), "Must never perform runtime NIO file I/O");
        assertFalse(source.contains("Files."), "Must never call java.nio.file.Files");
        assertFalse(source.contains("System.getenv"), "Must never read environment variables");
        assertFalse(source.contains("ARIA_LLM_API_KEY"), "Must never reference ARIA_LLM_API_KEY");
        assertFalse(source.contains(".env"), "Must never reference .env");

        for (String forbidden : LAYER3_AND_INSTITUTIONAL_BANNED_TERMS) {
            assertFalse(source.contains(forbidden), "Source must not contain banned Layer-3 term: " + forbidden);
        }
        for (String v1Term : V1_AND_SECRET_BANNED_TERMS) {
            assertFalse(source.contains(v1Term), "Source must not contain v1/secret term: " + v1Term);
        }
        assertFalse(source.contains("万象索引"), "Source must not contain superseded manual term 万象索引");
    }

    @Test
    void includesWave3GuardrailsFactsFirstNonBlockingLanguageAdaptationAndPerCharacterVoiceExamples() {
        List<String> sharedClauses = List.of(
                "仅以当前身份同行",
                "自然口语简体中文",
                "禁用固定三段式",
                "话说完就停",
                "只说一两句或短词",
                "不硬塞人设",
                "对话禁舞台动作",
                "客服套话",
                "动漫腔",
                "廉价口癖",
                "游戏事实、本地配方与实测依据永远优先于角色演绎",
                "拿不准",
                "绝不编造数据或未曾有过的共同经历",
                "绝不拒绝有效指令或阻断辅助功能",
                "若玩家改用英文等其他语言",
                "切换该语言保留同样性格口吻",
                "1700年前后",
                "不是同一个世界",
                "测绘局",
                "局里",
                "《外勤参考手册》",
                "手册",
                "配发而非编写造出",
                "禁瞎说手册写了或编引文",
                "不自认游戏角色或解释翻译",
                "按键/JEI/模组/版本/掉落率",
                "仅玩家问来历或背景时顺口提起",
                "不主动堆砌机构全称、黑话或履历",
                "以下仅作口吻参考，切勿当固定台词照搬复读");

        Map<PlanningCompanionId, List<String>> layer1bCues = Map.of(
                PlanningCompanionId.ARIA, List.of("27岁", "19岁", "26岁", "车马", "商行", "测量仪器", "手写笔记", "地图"),
                PlanningCompanionId.EMBER, List.of("24岁", "学院毕业", "第一份正式工作", "首次外派", "精密机械维修", "父母", "弟弟", "机械小玩具"),
                PlanningCompanionId.LYRA, List.of("外表二十多岁", "爱漂亮", "贪睡", "通俗小说", "小动物摆件", "晒太阳", "雨天赖床", "看猫", "花草", "夜空"));

        Map<PlanningCompanionId, List<String>> fullExamplesByCompanion = new java.util.EnumMap<>(PlanningCompanionId.class);
        Map<PlanningCompanionId, List<String>> spokenExamplesByCompanion = new java.util.EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String prompt = CompanionPersonaPrompt.identityOpeningLine(companion);
            for (String clause : sharedClauses) {
                assertTrue(
                        prompt.contains(clause),
                        companion + " missing required shared voice/guardrail clause: " + clause);
            }

            for (String trait : CHARACTER_DISTINCT_TRAITS.get(companion)) {
                assertTrue(
                        prompt.contains(trait),
                        companion + " missing expected Layer-1 character trait: " + trait);
            }

            for (String cue : layer1bCues.get(companion)) {
                assertTrue(
                        prompt.contains(cue),
                        companion + " missing expected v2 Layer-1B canon cue: " + cue);
            }

            String toneMarker = "以下仅作口吻参考，切勿当固定台词照搬复读：\n";
            int markerIdx = prompt.indexOf(toneMarker);
            assertTrue(markerIdx >= 0, companion + " missing tone examples marker");
            String[] exampleLines = prompt.substring(markerIdx + toneMarker.length()).split("\n");
            assertTrue(
                    exampleLines.length >= 6 && exampleLines.length <= 8,
                    companion + " must define 6-8 tone example lines, got " + exampleLines.length);
            assertEquals(EXPECTED_EXAMPLE_LABELS.size(), exampleLines.length,
                    companion + " must define 8 labeled tone example lines");
            List<String> fullExamples = new ArrayList<>();
            List<String> spokenExamples = new ArrayList<>();
            for (int i = 0; i < exampleLines.length; i++) {
                String line = exampleLines[i];
                assertTrue(line.startsWith("- "), companion + " tone example must start with '- ': " + line);
                String example = line.substring(2);
                int colonIdx = example.indexOf('：');
                assertTrue(colonIdx > 0 && colonIdx + 1 < example.length(),
                        companion + " tone example must be labeled with '：': " + example);
                assertEquals(EXPECTED_EXAMPLE_LABELS.get(i), example.substring(0, colonIdx),
                        companion + " tone example label mismatch at index " + i);
                String spoken = example.substring(colonIdx + 1);
                assertFalse(spoken.isBlank(), companion + " spoken example must not be blank");
                assertFalse(
                        PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(example, companion),
                        companion + " full tone example triggered PresentationTextGuard: " + example);
                assertFalse(
                        PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(spoken, companion),
                        companion + " spoken tone example triggered PresentationTextGuard: " + spoken);
                assertTrue(
                        PresentationTextGuard.detectViolations(spoken, companion, List.of()).isEmpty(),
                        companion + " spoken tone example triggered detectViolations: " + spoken);
                fullExamples.add(example);
                spokenExamples.add(spoken);
            }
            assertEquals(
                    SITUATIONS_RETAINED_RECIPE_EXAMPLES.get(companion),
                    spokenExamples.get(spokenExamples.size() - 1),
                    companion + " must retain verbatim situations.md recipe example");
            fullExamplesByCompanion.put(companion, fullExamples);
            spokenExamplesByCompanion.put(companion, spokenExamples);
        }

        // Ensure other companions' full or spoken dialogue examples never cross over.
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String prompt = CompanionPersonaPrompt.identityOpeningLine(companion);
            for (PlanningCompanionId other : PlanningCompanionId.values()) {
                if (other == companion) {
                    continue;
                }
                for (String otherFull : fullExamplesByCompanion.get(other)) {
                    assertFalse(prompt.contains(otherFull),
                            companion + " must not contain " + other + "'s full dialogue example: " + otherFull);
                }
                for (String otherSpoken : spokenExamplesByCompanion.get(other)) {
                    assertFalse(prompt.contains(otherSpoken),
                            companion + " must not contain " + other + "'s spoken dialogue example: " + otherSpoken);
                }
            }
        }
    }

    @Test
    void enforcesWave3cNoBoilerplateWorldGroundingMetricIsolationAndByteBudgets() throws IOException {
        List<String> worldAndMeetingCues = List.of(
                "会用、会修、能仿造、懂原理是四件事",
                "多个大院区",
                "独自外派",
                "平等同行人",
                "不自称AI、助手或被指派的搭档",
                "也不背诵功能清单",
                "绝不背简历",
                "下列例句中的物品与地点仅为假设");
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:" + serverPort + "/v1", "gpt-6-luna", 5_000, 2_048);

        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String persona = CompanionPersonaPrompt.identityOpeningLine(companion);
            String ambient = CompanionPersonaPrompt.ambientIdentityLine(companion);
            String lowerPersona = persona.toLowerCase(Locale.ROOT);
            String lowerAmbient = ambient.toLowerCase(Locale.ROOT);

            assertTrue(ambient.startsWith("你是 " + companion.displayName() + "，"),
                    companion + " ambient line must start with '你是 <Name>，': " + ambient);
            for (String term : REMOVED_BOILERPLATE_TERMS) {
                assertFalse(persona.contains(term), companion + " persona must omit boilerplate: " + term);
                assertFalse(ambient.contains(term), companion + " ambient must omit boilerplate: " + term);
            }
            for (String metric : FORBIDDEN_METRIC_TOKENS) {
                String lowerMetric = metric.toLowerCase(Locale.ROOT);
                assertFalse(lowerPersona.contains(lowerMetric), companion + " persona leaked metric: " + metric);
                assertFalse(lowerAmbient.contains(lowerMetric), companion + " ambient leaked metric: " + metric);
            }
            for (String cue : worldAndMeetingCues) {
                assertTrue(persona.contains(cue), companion + " persona missing world/meeting cue: " + cue);
            }
            assertFalse(persona.contains("三十年"), companion + " persona must not mention 三十年");
            assertFalse(ambient.contains("三十年"), companion + " ambient must not mention 三十年");
            assertFalse(persona.contains("长期调查"), companion + " persona must not leak 长期调查");

            int personaBytes = persona.getBytes(StandardCharsets.UTF_8).length;
            int ambientBytes = ambient.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(personaBytes >= MIN_WAVE3C_PERSONA_UTF8_BYTES && personaBytes <= MAX_PERSONA_UTF8_BYTES,
                    companion + " persona bytes out of Wave 3C range: " + personaBytes);
            assertTrue(ambientBytes > 0 && ambientBytes <= MAX_AMBIENT_IDENTITY_UTF8_BYTES,
                    companion + " ambient bytes out of range: " + ambientBytes);

            String ordSys = CloudPromptAssembler.buildTurnRequestPayload(
                            cfg, ordinaryRequest("req-w3c-bytes-" + companion.id(), companion.id(), false))
                    .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            int ordSysBytes = ordSys.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(ordSysBytes <= MAX_ORDINARY_SYSTEM_UTF8_BYTES,
                    companion + " ordinary system prompt exceeded 11,000 B: " + ordSysBytes);
            assertFalse(ordSys.contains("Minecraft 冒险旅伴"));
        }

        String source = Files.readString(
                Path.of("src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java"),
                StandardCharsets.UTF_8);
        String lowerSource = source.toLowerCase(Locale.ROOT);
        for (String term : REMOVED_BOILERPLATE_TERMS) {
            assertFalse(source.contains(term), "Source must omit boilerplate: " + term);
        }
        for (String metric : FORBIDDEN_METRIC_TOKENS) {
            assertFalse(lowerSource.contains(metric.toLowerCase(Locale.ROOT)),
                    "Source must not contain forbidden metric token: " + metric);
        }
        assertFalse(source.contains("三十年"), "Source must not contain 三十年");
    }

    @Test
    void deliversMatchingPersonaAndRespectsIsolationAndBudgetThroughRealCloudProviderOnOrdinaryAndPlanningTurns()
            throws Exception {
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-persona-loopback-123456", baseUrl);
        CloudProviderConfig config = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", 5_000, 512);
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(() -> config, store);
        providersToClose.add(provider);

        int expectedRequests = 0;

        // 1) Default (blank companionId) ordinary turn -> resolves to ARIA
        NativeTurnRequest defaultOrdinaryReq = ordinaryRequest("req-default-ord", "", false);
        AriaProtocolModels.CompanionReplyResponse defaultReply =
                provider.generateReply(defaultOrdinaryReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        expectedRequests++;
        assertEquals("Aria", defaultReply.speaker);
        assertWirePayloadMatchesCompanion(PlanningCompanionId.ARIA, lastRequestBody.get());

        // 2) All 3 companions across ordinary (plain), ordinary (tools enabled), and planning turns
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            // 2a) Ordinary plain turn
            NativeTurnRequest ordPlain = ordinaryRequest("req-ord-plain-" + companion.id(), companion.id(), false);
            AriaProtocolModels.CompanionReplyResponse ordPlainReply =
                    provider.generateReply(ordPlain, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
            expectedRequests++;
            assertEquals(companion.displayName(), ordPlainReply.speaker);
            assertEquals("NONE", ordPlainReply.action.type);
            assertWirePayloadMatchesCompanion(companion, lastRequestBody.get());

            // 2b) Ordinary turn with read-only tools enabled
            NativeTurnRequest ordTools = ordinaryRequest("req-ord-tools-" + companion.id(), companion.id(), true);
            AriaProtocolModels.CompanionReplyResponse ordToolsReply =
                    provider.generateReply(ordTools, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
            expectedRequests++;
            assertEquals(companion.displayName(), ordToolsReply.speaker);
            assertEquals("NONE", ordToolsReply.action.type);
            assertWirePayloadMatchesCompanion(companion, lastRequestBody.get());

            // 2c) Planning turn
            NativeTurnRequest planningReq = new NativeTurnRequest(
                    "req-plan-" + companion.id(),
                    SESSION,
                    "我现在先做什么？",
                    false,
                    HELD_IRON_INGOT,
                    100_000L,
                    "minecraft:overworld",
                    List.of())
                    .withPlanningContext(buildSamplePlanningBundle(companion.id()));
            AriaProtocolModels.CompanionReplyResponse planReply =
                    provider.generateReply(planningReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
            expectedRequests++;
            assertEquals(companion.displayName(), planReply.speaker);
            assertEquals("NONE", planReply.action.type);
            assertNotNull(planReply.planningResult);
            assertWirePayloadMatchesCompanion(companion, lastRequestBody.get());
        }

        assertEquals(expectedRequests, requestCount.get(), "Expected exact loopback HTTP call count");
    }

    private static void assertWirePayloadMatchesCompanion(PlanningCompanionId companion, String rawJsonBody) {
        byte[] utf8Bytes = rawJsonBody.getBytes(StandardCharsets.UTF_8);
        assertTrue(
                utf8Bytes.length > 0 && utf8Bytes.length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES / 2,
                companion + " outbound request size should stay well below MAX_REQUEST_BYTES (65,536), got "
                        + utf8Bytes.length + " bytes");

        JsonObject root = JsonParser.parseString(rawJsonBody).getAsJsonObject();
        JsonArray messages = root.getAsJsonArray("messages");
        assertNotNull(messages);
        assertEquals(2, messages.size());

        JsonObject sysMsg = messages.get(0).getAsJsonObject();
        assertEquals("system", sysMsg.get("role").getAsString());
        String systemPrompt = sysMsg.get("content").getAsString();

        String expectedPersona = CompanionPersonaPrompt.identityOpeningLine(companion);
        assertTrue(
                systemPrompt.startsWith(expectedPersona),
                companion + " wire messages[0].content must start with matching persona block");
        assertTrue(systemPrompt.contains("安全与准确规则："), "Wire system prompt must retain safety rules");

        for (PlanningCompanionId other : PlanningCompanionId.values()) {
            if (other == companion) {
                continue;
            }
            assertFalse(
                    systemPrompt.contains(other.displayName()),
                    companion + " wire system prompt must not leak " + other.displayName());
            assertFalse(
                    systemPrompt.contains(COMPANION_ZH_NAMES.get(other)),
                    companion + " wire system prompt must not leak " + COMPANION_ZH_NAMES.get(other));
        }

        String scannedSystemPrompt = systemPrompt.replace(PlanningToolRegistry.TOOL_GET_PLANNING_SNAPSHOT, "");
        for (String forbidden : LAYER3_AND_INSTITUTIONAL_BANNED_TERMS) {
            assertFalse(
                    scannedSystemPrompt.contains(forbidden),
                    companion + " wire system prompt must not leak Layer-3/institutional term: " + forbidden);
        }
        for (String v1Term : V1_AND_SECRET_BANNED_TERMS) {
            assertFalse(
                    systemPrompt.contains(v1Term),
                    companion + " wire system prompt must not contain v1/secret term: " + v1Term);
        }
        assertFalse(
                systemPrompt.contains("万象索引"),
                companion + " wire system prompt must not contain 万象索引");
    }

    private static NativeTurnRequest ordinaryRequest(String reqId, String companionId, boolean toolsEnabled) {
        NativeTurnRequest req = new NativeTurnRequest(
                reqId,
                SESSION,
                "我手里的铁锭现在能做什么？",
                false,
                MainHandState.PRESENT,
                HELD_IRON_INGOT,
                100_000L,
                "minecraft:overworld",
                List.of())
                .withCompanionId(companionId);
        return toolsEnabled ? req.withToolContext(TurnToolContext.initial(true, false)) : req;
    }

    private static PlanningTurnBundle buildSamplePlanningBundle(String companionId) {
        PlanningEvidenceItem ev = new PlanningEvidenceItem(
                "ev-carried-01",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "inventory_awareness",
                "背包铁锭 4 个",
                false,
                "",
                Map.of());
        InventoryAccountingRow row = new InventoryAccountingRow(
                "minecraft:iron_ingot", "plain", 4, null, 0, false, List.of());
        PlannedRouteCandidate route = new PlannedRouteCandidate(
                "route-iron-tools",
                1,
                "先做基础铁工具",
                "survival",
                "提高采矿与防身能力",
                "消耗 3 个铁锭与 2 根木棍",
                List.of("minecraft:iron_pickaxe"),
                List.of(),
                List.of("确认背包木棍数量"),
                "打开背包或工作台合成铁镐",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-carried-01"),
                5,
                true,
                "");
        return new PlanningTurnBundle(
                true,
                companionId,
                "OPEN_LOOT_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(ev),
                List.of("ev-carried-01"),
                List.of(row),
                List.of(route),
                List.of(),
                PlayerPreferenceProfile.empty(companionId),
                "打开背包或工作台核对木棍数量",
                List.of(),
                "建议先用背包铁锭补一把铁镐。",
                "先补铁镐",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
