package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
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

    private static final int MAX_PERSONA_UTF8_BYTES = 1_600;
    private static final int MIN_PERSONA_UTF8_BYTES = 400;

    private static final SessionContext SESSION =
            new SessionContext("sess-persona-001", "save-persona-alpha", "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot HELD_IRON_INGOT = HeldItemSnapshot.of(
            "minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of());

    private static final Map<PlanningCompanionId, String> COMPANION_ZH_NAMES = Map.of(
            PlanningCompanionId.ARIA, "艾莉娅",
            PlanningCompanionId.EMBER, "艾姆柏",
            PlanningCompanionId.LYRA, "莉拉");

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
            "弟弟",
            "合伙",
            "毕业设计",
            "教授",
            "延期返程",
            "账簿",
            "面包师",
            "author_only",
            "save_observed",
            "地理测绘、远地勘察及特别事务总局",
            "测绘局",
            "局里",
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
            "铁砧理事会",
            "提灯互助社",
            "Amber",
            "Lira",
            "自书星图",
            "第十三颗星",
            "尖顶帽",
            "星图",
            "提灯",
            "ARIA_LLM_API_KEY",
            ".env");

    private static final Map<PlanningCompanionId, List<String>> CHARACTER_DISTINCT_TRAITS = Map.of(
            PlanningCompanionId.ARIA, List.of(
                    "外勤测绘",
                    "备选方案",
                    "撤回退路",
                    "代价",
                    "冷幽默",
                    "冷静提醒一次代价与退路，玩家坚持就顺畅配合"),
            PlanningCompanionId.EMBER, List.of(
                    "工匠作坊",
                    "工程与器械制造维护",
                    "资料靠不可靠",
                    "瓶颈",
                    "省不省力划不划算",
                    "直白提醒一次，玩家拍板就利落配合"),
            PlanningCompanionId.LYRA, List.of(
                    "外勤研究",
                    "魔法风物",
                    "甜点",
                    "不暗示自己会用内置法术",
                    "玩家赶时间则直接给可行路线",
                    "冷玩笑",
                    "温和提醒一次，玩家决定后即顺畅配合"));

    private static final Map<PlanningCompanionId, List<String>> SITUATIONS_VERBATIM_EXAMPLES = Map.of(
            PlanningCompanionId.ARIA, List.of(
                    "卡在中间那道前置了，直接摆料合不出来。先做前置再套主料，省得白糟蹋材料。",
                    "两边对不上，就按手里能验准的那头算。写纸的人可不替咱们扛损失。",
                    "话都说在前面了。走吧，别走太散。"),
            PlanningCompanionId.EMBER, List.of(
                    "这页确实写得乱。你别从头看，先看最后一步要什么，倒着把前面几道补齐就顺了。",
                    "八成是写漏了前提，光盯着看没用，照实试一次最省事。",
                    "行，既然你拍板了就走，有事喊我。"),
            PlanningCompanionId.LYRA, List.of(
                    "前面按图凑就行，最后那步光看纸面我也摸不准它图什么，凑一份试试就知道了。",
                    "说不定以前两边都对，只是换个地方不作数了，眼下还是信真试得通的吧。",
                    "真要有什么不对劲的地方，我会提醒你的。走吧。"));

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

            String expectedPrefix = "你是 Minecraft 冒险旅伴 " + companion.displayName() + "，";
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
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String prompt = CompanionPersonaPrompt.identityOpeningLine(companion);
            String lower = prompt.toLowerCase(Locale.ROOT);

            // Cross-companion isolation (EN display name, lowercase id, and ZH name)
            for (PlanningCompanionId other : PlanningCompanionId.values()) {
                if (other == companion) {
                    continue;
                }
                assertFalse(
                        prompt.contains(other.displayName()),
                        companion + " must not mention " + other.displayName());
                assertFalse(
                        lower.contains(other.id()),
                        companion + " must not contain lowercase id '" + other.id() + "'");
                String otherZh = COMPANION_ZH_NAMES.get(other);
                assertFalse(
                        prompt.contains(otherZh),
                        companion + " must not mention Chinese name '" + otherZh + "'");
            }

            // Layer-3 author_only secrets & institutional jargon
            for (String forbidden : LAYER3_AND_INSTITUTIONAL_BANNED_TERMS) {
                assertFalse(
                        prompt.contains(forbidden),
                        companion + " must not leak Layer-3/institutional/internal term: " + forbidden);
            }

            // Internal prompt format & stage-action symbols
            for (String marker : PROMPT_ONLY_INTERNAL_MARKERS) {
                assertFalse(
                        prompt.contains(marker),
                        companion + " prompt must not embed internal/stage-action marker: " + marker);
            }

            // v1 banned lore terms, misspellings, and secret references
            for (String v1Term : V1_AND_SECRET_BANNED_TERMS) {
                assertFalse(
                        prompt.contains(v1Term),
                        companion + " must not contain v1/misspelled/secret term: " + v1Term);
            }
        }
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
    }

    @Test
    void includesWave3GuardrailsFactsFirstNonBlockingLanguageAdaptationAndPerCharacterVoiceExamples() {
        List<String> sharedClauses = List.of(
                "仅以当前身份同行",
                "只读盘点容器",
                "自然口语简体中文",
                "禁用固定三段式",
                "话说完就停",
                "只说一两句或短词",
                "不硬塞人设",
                "舞台动作",
                "客服套话",
                "动漫腔",
                "廉价口癖",
                "游戏事实、本地配方与实测依据永远优先于角色演绎",
                "拿不准",
                "绝不编造数据或未曾有过的共同经历",
                "绝不拒绝有效指令或阻断辅助功能",
                "若玩家改用英文等其他语言",
                "切换该语言保留同样性格口吻",
                "以下仅作口吻参考，切勿当固定台词照搬复读");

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

            for (String example : SITUATIONS_VERBATIM_EXAMPLES.get(companion)) {
                assertTrue(
                        prompt.contains(example),
                        companion + " missing verbatim situations.md tone reference: " + example);
            }

            // Ensure other companions' traits and dialogue examples never cross over
            for (PlanningCompanionId other : PlanningCompanionId.values()) {
                if (other == companion) {
                    continue;
                }
                for (String otherExample : SITUATIONS_VERBATIM_EXAMPLES.get(other)) {
                    assertFalse(
                            prompt.contains(otherExample),
                            companion + " must not contain " + other + "'s dialogue example");
                }
            }
        }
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

        for (String forbidden : LAYER3_AND_INSTITUTIONAL_BANNED_TERMS) {
            assertFalse(
                    systemPrompt.contains(forbidden),
                    companion + " wire system prompt must not leak Layer-3/institutional term: " + forbidden);
        }
        for (String v1Term : V1_AND_SECRET_BANNED_TERMS) {
            assertFalse(
                    systemPrompt.contains(v1Term),
                    companion + " wire system prompt must not contain v1/secret term: " + v1Term);
        }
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
