package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive Wave 3 provider tests covering grounded living-dialogue personas,
 * multi-turn & perception wire assembly, structured narration/mood/gesture parsing,
 * and loopback HTTP ambient reactions with strict byte/token/security bounds.
 */
class LivingDialoguePromptAndParserTest {

    private static final int ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES = 2_703;
    private static final SessionContext SESSION =
            new SessionContext("sess-w3-prov-01", "save-w3-prov-alpha", "11111111-2222-3333-4444-555555555555");
    private static final HeldItemSnapshot HELD_COMPASS = HeldItemSnapshot.of(
            "minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());

    private static final Map<PlanningCompanionId, String> COMPANION_ZH_NAMES = Map.of(
            PlanningCompanionId.ARIA, "艾莉娅",
            PlanningCompanionId.EMBER, "艾姆柏",
            PlanningCompanionId.LYRA, "莉拉");

    private static final List<String> LAYER3_AND_V1_BANNED_TERMS = List.of(
            "托马斯", "埃德温", "第四座城", "银印", "返程名额", "财产调查",
            "417", "检疫", "失联", "author_only", "save_observed",
            "测绘局", "局里", "延缓衰老", "替代者", "意识融合", "共享梦境",
            "星图协会", "星图册", "方位环", "十三颗星", "星晶", "大断层",
            "灰炉镇", "折光台", "柯林", "老耿", "老巴伦", "铁砧理事会",
            "提灯互助社", "Amber", "Lira", "ARIA_LLM_API_KEY", ".env");

    private HttpServer mockServer;
    private int serverPort;
    private final AtomicInteger httpHits = new AtomicInteger(0);
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>("");
    private final AtomicReference<String> nextResponseBody = new AtomicReference<>("");
    private final AtomicInteger nextResponseStatus = new AtomicInteger(200);
    private final List<OpenAiCompatibleCloudProvider> providersToClose = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        httpHits.set(0);
        lastRequestBody.set("");
        nextResponseStatus.set(200);
        nextResponseBody.set("""
                {
                  "id": "chatcmpl-ambient-default",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"system_notice\\":\\"Aria 停下脚步，抬头打量着前方那座安静运转的装置。\\",\\"mood\\":\\"curious\\",\\"gesture\\":\\"look_target\\",\\"look_at_target\\":true}"
                    },
                    "finish_reason": "stop"
                  }],
                  "usage": {
                    "prompt_tokens": 92,
                    "completion_tokens": 31,
                    "total_tokens": 123
                  }
                }
                """);
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w3-living-dialogue-http");
            t.setDaemon(true);
            return t;
        }));
        mockServer.createContext("/", exchange -> {
            httpHits.incrementAndGet();
            lastRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, nextResponseStatus.get(), nextResponseBody.get());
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
    void personasCarryDistinctGroundedBackstoryAntiGoogleFramingIsolationAndStayWithinSystemByteBudget() {
        Map<PlanningCompanionId, List<String>> groundedCues = Map.of(
                PlanningCompanionId.ARIA, List.of(
                        "非学院派自学外勤测绘", "商队", "汛水", "野外手记", "羊皮路图", "黄铜罗盘",
                        "足迹先于墨水", "双证方成定论", "画图不替人走路",
                        "烤大麦饼", "干艾草茶", "炒南瓜籽", "水黾", "小歪头狼", "离营留火石与盐"),
                PlanningCompanionId.EMBER, List.of(
                        "崖边矿镇工匠作坊", "铜阀", "红石回路", "水车齿轮", "暖光防风铜灯",
                        "省力耐用", "随时停得住", "不拿爆炸开玩笑",
                        "青绿镜黄铜护目镜", "黄领巾", "扳手工具囊", "铜壶清哨", "无用机械玩具", "姜丝炖梨", "烤栗子"),
                PlanningCompanionId.LYRA, List.of(
                        "外勤研究", "古碑文", "单界实证", "魔法风物", "早年记忆略糊", "研墨", "纸灯",
                        "旧皮笔记", "素压叶夹", "分清物件隐私",
                        "脆苹果圈", "迷迭香粗盐烤土豆", "隔夜冷泡薄荷水", "缺口铁杯热肉桂大麦茶", "雨天赖床", "看猫压蕨叶"));

        List<String> antiGoogleFramingClauses = List.of(
                "自然口语简体中文",
                "禁用固定三段式",
                "话说完就停",
                "凭实地经验用1-3句口语当面聊",
                "非detail_requested=true不背百科",
                "绝不编造数据或未曾有过的共同经历");

        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:" + serverPort + "/v1", "gpt-4.1-mini", 5_000, 512);

        assertEquals(
                CompanionPersonaPrompt.ambientIdentityLine(PlanningCompanionId.ARIA),
                CompanionPersonaPrompt.ambientIdentityLine(null));

        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            String persona = CompanionPersonaPrompt.identityOpeningLine(companion);
            String ambient = CompanionPersonaPrompt.ambientIdentityLine(companion);

            // Must be rich grounded persona (not a 1-sentence stub)
            assertTrue(persona.length() >= 250, companion + " persona should carry rich grounded cues");
            for (String cue : groundedCues.get(companion)) {
                assertTrue(persona.contains(cue), companion + " persona missing grounded cue: " + cue);
            }
            for (String clause : antiGoogleFramingClauses) {
                assertTrue(persona.contains(clause), companion + " missing anti-Google/in-world framing: " + clause);
            }
            assertTrue(ambient.contains(companion.displayName()), companion + " ambient line must name companion");

            // Check full assembled ordinary-turn system prompt UTF-8 byte budget <= 2,703
            NativeTurnRequest req = baseRequest("req-sys-" + companion.id(), "这块红石中继器怎么调？")
                    .withCompanionId(companion.id());
            JsonObject payload = CloudPromptAssembler.buildTurnRequestPayload(cfg, req);
            String systemPrompt = payload.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            int sysBytes = systemPrompt.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(
                    sysBytes <= ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES,
                    companion + " ordinary system prompt UTF-8 bytes " + sysBytes + " exceeded budget "
                            + ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES);

            // Zero cross-character leakage (ordinary + ambient)
            String lowerSys = systemPrompt.toLowerCase(Locale.ROOT);
            String lowerAmb = ambient.toLowerCase(Locale.ROOT);
            for (PlanningCompanionId other : PlanningCompanionId.values()) {
                if (other == companion) {
                    continue;
                }
                assertFalse(systemPrompt.contains(other.displayName()), companion + " leaked " + other.displayName());
                assertFalse(lowerSys.contains(other.id()), companion + " leaked lowercase " + other.id());
                assertFalse(systemPrompt.contains(COMPANION_ZH_NAMES.get(other)), companion + " leaked ZH name");
                assertFalse(ambient.contains(other.displayName()), companion + " ambient leaked " + other.displayName());
                assertFalse(lowerAmb.contains(other.id()), companion + " ambient leaked " + other.id());
            }

            // Zero Layer-3 / v1 banned terms
            for (String banned : LAYER3_AND_V1_BANNED_TERMS) {
                assertFalse(systemPrompt.contains(banned), companion + " system prompt leaked banned term: " + banned);
                assertFalse(ambient.contains(banned), companion + " ambient prompt leaked banned term: " + banned);
            }
        }
    }

    @Test
    void promptAssemblerBuildsMultiTurnHistoryPrivacySafeContextAndTrimsOldestHistoryToCap() {
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:" + serverPort + "/v1", "gpt-4.1-mini", 5_000, 512);

        List<ConversationHistoryEntry> history = List.of(
                ConversationHistoryEntry.user("player", "我们刚进这个洞口，安全吗？", 100L),
                ConversationHistoryEntry.assistant("Aria", "先别急着往深处冲，把火把备齐。", "她朝洞口深处看了一眼", 200L),
                ConversationHistoryEntry.ambient("Aria", "她注意到右侧石壁后传来低沉的水车声。", 300L),
                ConversationHistoryEntry.ambient("Aria", "[刚才的见闻] 远处闪过一点青色微光。", 350L));

        PinnedCrosshairTarget pinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                "create:mechanical_press",
                "动力冲压机",
                "create",
                1234.5d,
                77.0d,
                -9876.25d,
                true,
                4.36d,
                400L,
                "下方摆着工作盆");

        List<PerceivedObjectSnapshot> entities = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            entities.add(new PerceivedObjectSnapshot(
                    PerceivedObjectKind.ENTITY,
                    "modx:mob_" + i,
                    "modx",
                    "生物" + i,
                    "",
                    ModOwnershipResolution.unknown("test"),
                    List.of(),
                    0, 0, 0,
                    List.of(),
                    Map.of(),
                    "", "", 20.0, 20.0,
                    PerceivedObjectSnapshot.AGGRESSION_NEUTRAL_CALM,
                    EvidenceStatus.UNKNOWN,
                    null,
                    List.of()));
        }

        PendingCompanionObservation pending = new PendingCompanionObservation(
                "obs-42",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "create:mechanical_press",
                "动力冲压机",
                "右前方",
                5555.5d,
                88.0d,
                -4444.5d,
                true,
                "右前方发现未连接动力的机械冲压机",
                "她停下脚步，偏头看向右前方的动力冲压机。",
                CompanionMood.CURIOUS,
                400L,
                180_400L);

        NativeTurnRequest req = baseRequest("req-w3-ctx", "怎么了？你刚才看什么呢？")
                .withConversationHistory(history)
                .withCurrentMood(CompanionMood.CURIOUS)
                .withPinnedTarget(pinned)
                .withNearbyEntitiesInView(entities)
                .withPendingObservation(pending);

        JsonObject payload = CloudPromptAssembler.buildTurnRequestPayload(cfg, req);
        String rawPayload = ProtocolConstants.GSON.toJson(payload);
        JsonArray messages = payload.getAsJsonArray("messages");

        // messages[0] = system, messages[1..4] = 4 history entries, messages[5] = current user JSON
        assertEquals(6, messages.size());

        String systemPrompt = messages.get(0).getAsJsonObject().get("content").getAsString();
        assertTrue(systemPrompt.contains("不可信数据"), "System prompt must keep untrusted-data framing");

        // Alternating / valid OpenAI roles only — never "ambient"
        assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());
        assertEquals("我们刚进这个洞口，安全吗？", messages.get(1).getAsJsonObject().get("content").getAsString());

        assertEquals("assistant", messages.get(2).getAsJsonObject().get("role").getAsString());
        assertEquals("先别急着往深处冲，把火把备齐。", messages.get(2).getAsJsonObject().get("content").getAsString());

        assertEquals("assistant", messages.get(3).getAsJsonObject().get("role").getAsString());
        assertEquals(
                "[刚才的见闻] 她注意到右侧石壁后传来低沉的水车声。",
                messages.get(3).getAsJsonObject().get("content").getAsString());

        assertEquals("assistant", messages.get(4).getAsJsonObject().get("role").getAsString());
        assertEquals(
                "[刚才的见闻] 远处闪过一点青色微光。",
                messages.get(4).getAsJsonObject().get("content").getAsString(),
                "Already-prefixed ambient entry must not double-prefix");

        for (int i = 0; i < messages.size(); i++) {
            String role = messages.get(i).getAsJsonObject().get("role").getAsString();
            assertTrue(
                    "system".equals(role) || "user".equals(role) || "assistant".equals(role),
                    "Invalid OpenAI role emitted: " + role);
        }

        // Last message = current turn user JSON context
        JsonObject lastMsg = messages.get(messages.size() - 1).getAsJsonObject();
        assertEquals("user", lastMsg.get("role").getAsString());
        JsonObject userCtx = JsonParser.parseString(lastMsg.get("content").getAsString()).getAsJsonObject();

        assertFalse(userCtx.has("untrusted_data_notice"), "User context JSON must omit redundant untrusted_data_notice");
        assertEquals("curious", userCtx.get("current_mood").getAsString());

        // pinned_target serialized cleanly with zero raw world coordinates
        JsonObject pinnedJson = userCtx.getAsJsonObject("pinned_target");
        assertNotNull(pinnedJson);
        assertEquals("BLOCK", pinnedJson.get("kind").getAsString());
        assertEquals("create:mechanical_press", pinnedJson.get("registry_id").getAsString());
        assertEquals("动力冲压机", pinnedJson.get("display_name").getAsString());
        assertEquals("create", pinnedJson.get("mod_id").getAsString());
        assertEquals(4.4d, pinnedJson.get("distance_blocks").getAsDouble(), 0.001d);
        assertEquals("下方摆着工作盆", pinnedJson.get("summary_hint").getAsString());
        assertFalse(pinnedJson.has("pos_x"));
        assertFalse(pinnedJson.has("posX"));
        assertFalse(pinnedJson.has("x"));

        // nearby_entities_in_view max 5
        JsonArray nearbyJson = userCtx.getAsJsonArray("nearby_entities_in_view");
        assertNotNull(nearbyJson);
        assertEquals(5, nearbyJson.size());
        assertEquals("modx:mob_1", nearbyJson.get(0).getAsJsonObject().get("registry_id").getAsString());
        assertEquals("modx:mob_5", nearbyJson.get(4).getAsJsonObject().get("registry_id").getAsString());

        // pending_observation serialized cleanly with zero raw world coordinates
        JsonObject pendingJson = userCtx.getAsJsonObject("pending_observation");
        assertNotNull(pendingJson);
        assertEquals("unfamiliar_block", pendingJson.get("category").getAsString());
        assertEquals("create:mechanical_press", pendingJson.get("target_id").getAsString());
        assertEquals("动力冲压机", pendingJson.get("target_display_name").getAsString());
        assertEquals("右前方", pendingJson.get("relative_direction").getAsString());
        assertEquals("curious", pendingJson.get("mood").getAsString());
        assertFalse(pendingJson.has("target_pos_x"));
        assertFalse(pendingJson.has("targetPosX"));

        // Raw coordinates never appear anywhere on the wire
        assertFalse(rawPayload.contains("1234.5"));
        assertFalse(rawPayload.contains("-9876.25"));
        assertFalse(rawPayload.contains("5555.5"));
        assertFalse(rawPayload.contains("-4444.5"));

        // Oldest-history-first trimming keeps total payload <= MAX_REQUEST_BYTES (65,536)
        List<ConversationHistoryEntry> largeHistory = new ArrayList<>();
        for (int i = 1; i <= 16; i++) {
            String marker = String.format("HIST_%02d_", i);
            String payloadText = marker + "文".repeat(980); // ~2,940 UTF-8 bytes each (~47KB total)
            largeHistory.add(i % 2 == 1
                    ? ConversationHistoryEntry.user("player", payloadText, i * 10L)
                    : ConversationHistoryEntry.assistant("Aria", payloadText, null, i * 10L));
        }
        // Add a large current player_message so total without trimming exceeds 65,536 bytes
        String bigQuestion = "CURRENT_TURN_" + "问".repeat(12_000); // ~36KB UTF-8
        NativeTurnRequest oversizedReq = baseRequest("req-trim", bigQuestion)
                .withConversationHistory(largeHistory);
        JsonObject trimmedRoot = CloudPromptAssembler.buildTurnRequestPayload(cfg, oversizedReq);
        int trimmedBytes = ProtocolConstants.GSON.toJson(trimmedRoot).getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                trimmedBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Trimmed payload must stay <= 65,536 bytes, got " + trimmedBytes);

        JsonArray trimmedMsgs = trimmedRoot.getAsJsonArray("messages");
        assertTrue(trimmedMsgs.size() < 18, "Oldest history entries must have been trimmed");
        assertEquals("system", trimmedMsgs.get(0).getAsJsonObject().get("role").getAsString());
        String lastContent = trimmedMsgs.get(trimmedMsgs.size() - 1).getAsJsonObject().get("content").getAsString();
        assertTrue(lastContent.contains("CURRENT_TURN_"), "Current turn message must always be preserved");
        // Verify oldest entry HIST_01_ was dropped before newest entry HIST_16_
        String allHistoryJoined = trimmedMsgs.toString();
        assertFalse(allHistoryJoined.contains("HIST_01_"), "Oldest history entry must be trimmed first");
        if (trimmedMsgs.size() > 2) {
            assertTrue(allHistoryJoined.contains("HIST_16_"), "Newest history entry must be retained");
        }
    }

    @Test
    void replyParserExtractsSanitizesBoundsAndDegradesNarrationMoodAndGestureSafely() {
        String apiKey = "sk-w3-secret-key-9876543210";
        NativeTurnRequest req = baseRequest("req-parse-1", "前方那座塔是什么？").withCompanionId("aria");

        // 1) Valid JSON with narration, mood, gesture + formatting, asterisks, braces, secret, and >36 chars
        String rawValid = """
                {
                  "id": "chatcmpl-p1",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"dialogue\\":\\"先别急着靠近，绕侧翼看看入口。\\",\\"overhead_bubble\\":\\"先绕侧翼看入口\\",\\"narration\\":\\"§e*她{偏头}望向塔顶，密钥 sk-w3-secret-key-9876543210 不会泄露，神情明显专注起来并仔细辨认风向与退路*\\u0007\\",\\"mood\\":\\"FOCUSED\\",\\"gesture\\":\\"look-target\\"}"
                    },
                    "finish_reason": "stop"
                  }]
                }
                """;
        CloudReplyParser.ParsedCompletion parsed =
                CloudReplyParser.parseCompletionResponse(rawValid, "gpt-4.1-mini", apiKey);
        AriaProtocolModels.CompanionReplyResponse reply =
                CloudReplyParser.toCompanionReplyResponse(req, parsed, apiKey);

        assertEquals("Aria", reply.speaker);
        assertEquals("focused", reply.mood);
        assertEquals("look_target", reply.gesture);
        assertNotNull(reply.narration);
        assertTrue(reply.narration.length() <= CloudReplyParser.MAX_NARRATION_CHARS,
                "Narration must be bounded <= 36 chars, got: " + reply.narration.length());
        assertFalse(reply.narration.contains("§"));
        assertFalse(reply.narration.contains("*"));
        assertFalse(reply.narration.contains("{"));
        assertFalse(reply.narration.contains("}"));
        assertFalse(reply.narration.contains("\u0007"));
        assertFalse(reply.narration.contains(apiKey));
        assertEquals("NONE", reply.action.type);

        // 2) Missing optional fields & unknown mood/gesture values degrade safely
        String rawUnknownFields = """
                {
                  "id": "chatcmpl-p2",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"dialogue\\":\\"先稳着点走。\\",\\"mood\\":\\"ecstatic\\",\\"gesture\\":\\"somersault\\"}"
                    },
                    "finish_reason": "stop"
                  }]
                }
                """;
        AriaProtocolModels.CompanionReplyResponse degradedUnknown = CloudReplyParser.toCompanionReplyResponse(
                req, CloudReplyParser.parseCompletionResponse(rawUnknownFields, "gpt-4.1-mini", apiKey), apiKey);
        assertEquals("calm", degradedUnknown.mood);
        assertEquals("none", degradedUnknown.gesture);
        assertNull(degradedUnknown.narration);

        // 3) Malformed / truncated JSON degrades to plain text with calm/none/null narration
        String rawMalformed = """
                {
                  "id": "chatcmpl-p3",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"dialogue\\":\\"半截JSON"
                    },
                    "finish_reason": "length"
                  }]
                }
                """;
        AriaProtocolModels.CompanionReplyResponse degradedMalformed = CloudReplyParser.toCompanionReplyResponse(
                req, CloudReplyParser.parseCompletionResponse(rawMalformed, "gpt-4.1-mini", apiKey), apiKey);
        assertEquals("calm", degradedMalformed.mood);
        assertEquals("none", degradedMalformed.gesture);
        assertNull(degradedMalformed.narration);
        assertFalse(degradedMalformed.dialogue.isBlank());

        // 4) Plain-text fallback degrades safely
        String rawPlain = """
                {
                  "id": "chatcmpl-p4",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "天快黑了，先找块高地搭个简易营地吧。"
                    },
                    "finish_reason": "stop"
                  }]
                }
                """;
        AriaProtocolModels.CompanionReplyResponse degradedPlain = CloudReplyParser.toCompanionReplyResponse(
                req, CloudReplyParser.parseCompletionResponse(rawPlain, "gpt-4.1-mini", apiKey), apiKey);
        assertEquals("calm", degradedPlain.mood);
        assertEquals("none", degradedPlain.gesture);
        assertNull(degradedPlain.narration);
        assertEquals("天快黑了，先找块高地搭个简易营地吧。", degradedPlain.dialogue);
    }

    @Test
    void cloudProviderAmbientReactionEnforcesCompactPayloadParsingFallbackRedactionAndGuards() throws Exception {
        String apiKey = "sk-ambient-secret-token-7777";
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl);
        CloudProviderConfig config = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", 5_000, 1024);
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(() -> config, store);
        providersToClose.add(provider);

        // 1) Normal JSON ambient reaction with recent_notices & compact payload <= 2,048 bytes, max_tokens <= 96
        AmbientReactionRequest ambientReq = new AmbientReactionRequest(
                SESSION,
                "aria",
                CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "前方十格出现一座未见过的黄铜结构",
                "黄铜机械结构",
                "右前方",
                "minecraft:overworld",
                "dusk",
                0.85d,
                List.of("刚才她抬头看了一眼变暗的天色。"));

        AmbientReactionResult jsonRes =
                provider.generateAmbientReaction(ambientReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(1, httpHits.get());
        assertTrue(jsonRes.isOk());
        assertEquals(AmbientReactionResult.STATUS_OK, jsonRes.status());
        assertEquals("Aria 停下脚步，抬头打量着前方那座安静运转的装置。", jsonRes.systemNotice());
        assertEquals(CompanionMood.CURIOUS, jsonRes.mood());
        assertEquals(CompanionGesture.LOOK_TARGET, jsonRes.gesture());
        assertTrue(jsonRes.lookAtTarget());
        assertNotNull(jsonRes.usage());
        assertEquals(0, jsonRes.usage().retryCount);
        assertEquals(1, jsonRes.usage().inferenceRequests);

        String sentBody = lastRequestBody.get();
        int sentBytes = sentBody.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                sentBytes <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES,
                "Ambient request must stay <= 2,048 bytes, got " + sentBytes);
        JsonObject sentJson = JsonParser.parseString(sentBody).getAsJsonObject();
        assertTrue(sentJson.get("max_tokens").getAsInt() <= 96, "Ambient max_tokens must be <= 96");
        JsonObject userCtx = JsonParser.parseString(
                        sentJson.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        assertTrue(userCtx.has("recent_notices"));
        assertEquals(1, userCtx.getAsJsonArray("recent_notices").size());

        // 2) Oversized CJK inputs still enforce strict <= 2,048 bytes wire cap
        AmbientReactionRequest oversizedAmbient = new AmbientReactionRequest(
                SESSION,
                "ember",
                CompanionMood.FOCUSED,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_CONTAINER,
                "繁".repeat(320),
                "械".repeat(96),
                "东北偏东方向四十格高坡处",
                "modpack:very_long_custom_dimension_name_segment",
                "midnight",
                0.5d,
                List.of("旧".repeat(96), "提".repeat(96), "示".repeat(96), "文".repeat(96)));
        provider.generateAmbientReaction(oversizedAmbient, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        int oversizedBytes = lastRequestBody.get().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                oversizedBytes <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES,
                "Oversized CJK ambient payload must trim to <= 2,048 bytes, got " + oversizedBytes);

        // 3) Plain-text fallback + robotic prefix stripping + asterisk/brace stripping + secret redaction
        nextResponseBody.set("""
                {
                  "id": "chatcmpl-ambient-plain",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "[系统提示] 【Aria】 *她{皱了皱眉}，密钥 sk-ambient-secret-token-7777 绝不能露出来，轻声留意着风声变化。*"
                    },
                    "finish_reason": "stop"
                  }]
                }
                """);
        AmbientReactionResult plainRes =
                provider.generateAmbientReaction(ambientReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertTrue(plainRes.isOk());
        assertFalse(plainRes.systemNotice().contains("[系统提示]"));
        assertFalse(plainRes.systemNotice().contains("【Aria】"));
        assertFalse(plainRes.systemNotice().contains("*"));
        assertFalse(plainRes.systemNotice().contains("{"));
        assertFalse(plainRes.systemNotice().contains("}"));
        assertFalse(plainRes.systemNotice().contains(apiKey));
        assertTrue(plainRes.systemNotice().length() <= AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS);
        assertEquals(CompanionMood.CALM, plainRes.mood());
        assertEquals(CompanionGesture.NONE, plainRes.gesture());

        // 4) Truncated JSON object returns error (never leaks raw JSON fragment)
        nextResponseBody.set("""
                {
                  "id": "chatcmpl-ambient-trunc",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"system_notice\\":\\"截断的半成品"
                    },
                    "finish_reason": "length"
                  }]
                }
                """);
        AmbientReactionResult truncRes =
                provider.generateAmbientReaction(ambientReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertFalse(truncRes.isOk());
        assertEquals(AmbientReactionResult.STATUS_ERROR, truncRes.status());

        // 5) Zero HTTP calls and skipped_unconfigured when config invalid or session API key missing
        int hitsBeforeUnconfigured = httpHits.get();

        SessionCredentialStore emptyStore = new SessionCredentialStore();
        OpenAiCompatibleCloudProvider missingKeyProvider = new OpenAiCompatibleCloudProvider(() -> config, emptyStore);
        providersToClose.add(missingKeyProvider);
        AmbientReactionResult noKeyRes =
                missingKeyProvider.generateAmbientReaction(ambientReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED, noKeyRes.status());
        assertEquals(hitsBeforeUnconfigured, httpHits.get(), "Missing API key must make 0 HTTP calls");

        CloudProviderConfig invalidCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://example.com/v1", "", 5_000, 512);
        OpenAiCompatibleCloudProvider invalidCfgProvider = new OpenAiCompatibleCloudProvider(() -> invalidCfg, store);
        providersToClose.add(invalidCfgProvider);
        AmbientReactionResult invalidCfgRes =
                invalidCfgProvider.generateAmbientReaction(ambientReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED, invalidCfgRes.status());
        assertEquals(hitsBeforeUnconfigured, httpHits.get(), "Invalid config must make 0 HTTP calls");

        // 6) OfflineTestModelProvider returns skipped_offline with 0 network calls
        OfflineTestModelProvider offlineProvider = new OfflineTestModelProvider();
        AmbientReactionResult offlineRes =
                offlineProvider.generateAmbientReaction(ambientReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_OFFLINE, offlineRes.status());
        assertFalse(offlineRes.isOk());
        assertEquals(hitsBeforeUnconfigured, httpHits.get(), "OfflineTestModelProvider must make 0 HTTP calls");
    }

    private static NativeTurnRequest baseRequest(String requestId, String playerMessage) {
        return new NativeTurnRequest(
                requestId,
                SESSION,
                playerMessage,
                false,
                MainHandState.PRESENT,
                HELD_COMPASS,
                100_000L,
                "minecraft:overworld",
                List.of());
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
