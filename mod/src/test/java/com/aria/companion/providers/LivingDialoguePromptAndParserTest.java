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
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnToolContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.junit.jupiter.api.function.Executable;

/**
 * Comprehensive Wave 3 provider tests covering grounded living-dialogue personas,
 * multi-turn & perception wire assembly, structured narration/mood/gesture parsing,
 * and loopback HTTP ambient reactions with strict byte/token/security bounds.
 */
class LivingDialoguePromptAndParserTest {

    private static final int ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES = 11_000;
    private static final int PERSONA_MAX_UTF8_BYTES = 8_000;
    private static final SessionContext SESSION =
            new SessionContext("sess-w3-prov-01", "save-w3-prov-alpha", "11111111-2222-3333-4444-555555555555");
    private static final HeldItemSnapshot HELD_COMPASS = HeldItemSnapshot.of(
            "minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());

    private static final Map<PlanningCompanionId, String> COMPANION_ZH_NAMES = Map.of(
            PlanningCompanionId.ARIA, "艾莉娅",
            PlanningCompanionId.EMBER, "艾姆柏",
            PlanningCompanionId.LYRA, "莉拉");

    private static final List<String> SELECTION_SCREEN_1A_ONLY_TERMS = List.of(
            "测绘局", "局里", "弟弟");

    private static final List<String> LAYER3_AND_V1_BANNED_TERMS = List.of(
            "托马斯", "埃德温", "第四座城", "银印", "返程名额", "财产调查",
            "417", "检疫", "失联", "小六岁", "学徒", "合伙", "毕业设计", "教授", "账簿", "父亲",
            "地理测绘、远地勘察及特别事务总局", "总局", "author_only", "save_observed",
            "延缓衰老", "替代者", "意识融合", "共享梦境",
            "星图协会", "星图册", "方位环", "十三颗星", "星晶", "大断层",
            "灰炉镇", "折光台", "柯林", "老耿", "老巴伦", "铁砧理事会",
            "提灯互助社", "Amber", "Lira", "ARIA_LLM_API_KEY", ".env",
            // Superseded v1 origin/prop/food clauses
            "非学院派", "商队", "汛水", "足迹先于墨水", "双证方成定论", "画图不替人走路",
            "野外手记", "羊皮路图", "黄铜罗盘", "烤大麦饼", "干艾草茶", "炒南瓜籽",
            "水黾", "小歪头狼", "火石与盐", "崖边矿镇", "铜阀", "红石回路", "水车齿轮",
            "暖光防风铜灯", "教徒看图", "省力耐用", "随时停得住", "青绿镜黄铜护目镜",
            "黄领巾", "扳手工具囊", "铜壶清哨", "顺滑门轴", "四拍水车", "无用机械玩具",
            "咸麦饼", "姜丝炖梨", "烤栗子", "火石盐", "早年记忆略糊", "研墨", "纸灯",
            "烘大麦茶", "单界实证", "古碑文", "旧皮笔记", "素压叶夹", "分清物件隐私",
            "脆苹果圈", "迷迭香粗盐烤土豆", "冷泡薄荷水", "缺口铁杯", "肉桂大麦茶", "压蕨叶");

    private HttpServer mockServer;
    private int serverPort;
    private final AtomicInteger httpHits = new AtomicInteger(0);
    private final AtomicInteger lastRequestByteLength = new AtomicInteger(0);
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
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            lastRequestByteLength.set(reqBytes.length);
            lastRequestBody.set(new String(reqBytes, StandardCharsets.UTF_8));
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
                        "27岁", "外勤测绘", "19岁", "26岁", "1700年前后", "不是同一个世界",
                        "车马", "商行", "测量仪器", "手写笔记", "测绘局", "局里",
                        "高处", "不擅长画人", "地图", "备选方案", "撤回退路", "冷幽默"),
                PlanningCompanionId.EMBER, List.of(
                        "24岁", "学院毕业", "第一份正式工作", "首次外派", "工程与器械制造维护",
                        "1700年前后", "不是同一个世界", "机械钟表", "测绘局", "局里",
                        "精密机械维修", "工匠作坊", "父母", "弟弟", "爱惜工具", "机械小玩具", "不拿爆炸开玩笑"),
                PlanningCompanionId.LYRA, List.of(
                        "外表二十多岁", "外勤研究", "魔法风物", "1700年前后", "不是同一个世界",
                        "印本通俗读物", "测绘局", "局里", "爱漂亮", "贪睡", "水果甜点",
                        "通俗小说", "小动物摆件", "晒太阳", "雨天赖床", "看猫", "花草", "夜空",
                        "不暗示自己会用模组法术", "冷玩笑"));

        List<String> antiGoogleFramingClauses = List.of(
                "自然口语简体中文",
                "禁用固定三段式",
                "话说完就停",
                "对话禁舞台动作",
                "凭实地经验用口语当面聊",
                "简单问题简短说清，复杂做法、排错或玩家追问时自然展开，绝不背百科",
                "绝不编造数据或未曾有过的共同经历",
                "仅玩家问来历或背景时顺口提起");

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

            // Check persona (<= 8,000 B) and full assembled ordinary-turn system prompt UTF-8 byte budget (<= 11,000 B)
            int personaBytes = persona.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(
                    personaBytes <= PERSONA_MAX_UTF8_BYTES,
                    companion + " persona UTF-8 bytes " + personaBytes + " exceeded budget " + PERSONA_MAX_UTF8_BYTES);
            NativeTurnRequest req = baseRequest("req-sys-" + companion.id(), "这块红石中继器怎么调？")
                    .withCompanionId(companion.id());
            JsonObject payload = CloudPromptAssembler.buildTurnRequestPayload(cfg, req);
            String systemPrompt = payload.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            int sysBytes = systemPrompt.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(
                    sysBytes <= ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES,
                    companion + " ordinary system prompt UTF-8 bytes " + sysBytes + " exceeded budget "
                            + ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES);

            // Restored safety wording & stage-action scoping
            assertTrue(systemPrompt.contains("对话禁舞台动作"), companion + " missing 对话禁舞台动作");
            assertTrue(systemPrompt.contains("实体/观察"), companion + " missing restored safety wording 实体/观察");
            assertTrue(systemPrompt.contains("或确认没有"), companion + " missing restored safety wording 或确认没有");
            assertTrue(systemPrompt.contains("或泄露隐藏任务/奖励"), companion + " missing restored safety wording 或泄露隐藏任务/奖励");

            // Layer-1A-only terms separated from Layer-3 bans: allowed in 1B (弟弟 Ember-only), absent in ambient
            assertTrue(systemPrompt.contains("测绘局") && systemPrompt.contains("局里"));
            if (companion == PlanningCompanionId.EMBER) {
                assertTrue(systemPrompt.contains("弟弟"), "Ember 1B prompt should include 弟弟");
            } else {
                assertFalse(systemPrompt.contains("弟弟"), companion + " must not mention Ember's 弟弟");
            }
            for (String selectionOnly : SELECTION_SCREEN_1A_ONLY_TERMS) {
                assertFalse(ambient.contains(selectionOnly),
                        companion + " ambient prompt must omit 1A-excluded term: " + selectionOnly);
            }

            // Planning system prompt mentions optional narration/mood/gesture
            NativeTurnRequest planReq = baseRequest("req-plan-sys-" + companion.id(), "接下来做什么？")
                    .withPlanningContext(samplePlanningBundle(companion.id()));
            String planSys = CloudPromptAssembler.buildTurnRequestPayload(cfg, planReq)
                    .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            assertTrue(planSys.contains("可选附 narration/mood/gesture"),
                    companion + " planning system prompt must mention optional narration/mood/gesture");

            // Non-authoritative assistant history & cannot-mutate-world rules in both ordinary and planning prompts
            for (String promptKind : List.of("ordinary", "planning")) {
                String assembled = "ordinary".equals(promptKind) ? systemPrompt : planSys;
                for (String boundaryClause : List.of(
                        "不可信数据",
                        "无法搬物、合成、修理、开箱",
                        "禁声称已做",
                        "历史assistant回复不证明动作已发生")) {
                    assertTrue(
                            assembled.contains(boundaryClause),
                            companion + " " + promptKind + " system prompt missing boundary clause: " + boundaryClause);
                }
                assertFalse(
                        assembled.contains("万象索引"),
                        companion + " " + promptKind + " system prompt must not contain 万象索引");
            }
            assertFalse(ambient.contains("万象索引"), companion + " ambient prompt must not contain 万象索引");
            assertTrue(systemPrompt.contains("\"action\":\"NONE|FOLLOW|STAY\""),
                    companion + " ordinary prompt must document optional NONE|FOLLOW|STAY action");
            assertTrue(systemPrompt.contains("仅当玩家本人的player_message明确要求跟随或停留时"),
                    companion + " ordinary prompt must restrict movement action to explicit player_message");
            assertFalse(systemPrompt.contains("query_recipe"),
                    companion + " plain ordinary prompt (tools disabled) must not advertise query_recipe");
            assertTrue(planSys.contains("规划回合严格只读，不可更改跟随或停留状态，勿输出action字段"),
                    companion + " planning prompt must forbid movement action");
            assertFalse(planSys.contains("\"action\":\"NONE|FOLLOW|STAY\""),
                    companion + " planning prompt must omit action schema");
            assertFalse(systemPrompt.contains("LOOK_AT_PLAYER"));
            assertFalse(planSys.contains("LOOK_AT_PLAYER"));

            // Zero cross-character leakage (ordinary + ambient, including ZH names)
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
                assertFalse(ambient.contains(COMPANION_ZH_NAMES.get(other)), companion + " ambient leaked ZH name");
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
        for (int i = 1; i <= 10; i++) {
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

        // Strict [system, (user, assistant)*, user]: trailing ROLE_AMBIENT folds into userContext.recent_ambient_notes
        assertEquals(4, messages.size());
        assertStrictAlternation(messages);

        String systemPrompt = messages.get(0).getAsJsonObject().get("content").getAsString();
        assertTrue(systemPrompt.contains("不可信数据"), "System prompt must keep untrusted-data framing");

        assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());
        assertEquals("我们刚进这个洞口，安全吗？", messages.get(1).getAsJsonObject().get("content").getAsString());

        assertEquals("assistant", messages.get(2).getAsJsonObject().get("role").getAsString());
        assertEquals("先别急着往深处冲，把火把备齐。", messages.get(2).getAsJsonObject().get("content").getAsString());

        // Last message = current turn user JSON context (remains valid JSON)
        JsonObject lastMsg = messages.get(messages.size() - 1).getAsJsonObject();
        assertEquals("user", lastMsg.get("role").getAsString());
        JsonObject userCtx = JsonParser.parseString(lastMsg.get("content").getAsString()).getAsJsonObject();

        JsonArray recentAmbient = userCtx.getAsJsonArray("recent_ambient_notes");
        assertNotNull(recentAmbient, "Trailing ambient entries must fold into recent_ambient_notes");
        assertEquals(2, recentAmbient.size());
        assertEquals("[刚才的见闻] 她注意到右侧石壁后传来低沉的水车声。", recentAmbient.get(0).getAsString());
        assertEquals(
                "[刚才的见闻] 远处闪过一点青色微光。",
                recentAmbient.get(1).getAsString(),
                "Already-prefixed ambient entry must not double-prefix");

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

        // nearby_entities_in_view max 8
        JsonArray nearbyJson = userCtx.getAsJsonArray("nearby_entities_in_view");
        assertNotNull(nearbyJson);
        assertEquals(8, nearbyJson.size());
        assertEquals("modx:mob_1", nearbyJson.get(0).getAsJsonObject().get("registry_id").getAsString());
        assertEquals("modx:mob_8", nearbyJson.get(7).getAsJsonObject().get("registry_id").getAsString());
        assertFalse(nearbyJson.get(0).getAsJsonObject().has("hint"), "Blank interactionHint must be omitted");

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
        // Add a large current player_message so total without trimming exceeds MAX_REQUEST_BYTES (196,608)
        String bigQuestion = "CURRENT_TURN_" + "问".repeat(55_000); // ~165KB UTF-8
        NativeTurnRequest oversizedReq = baseRequest("req-trim", bigQuestion)
                .withConversationHistory(largeHistory);
        JsonObject trimmedRoot = CloudPromptAssembler.buildTurnRequestPayload(cfg, oversizedReq);
        int trimmedBytes = ProtocolConstants.GSON.toJson(trimmedRoot).getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                trimmedBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Trimmed payload must stay <= 65,536 bytes, got " + trimmedBytes);

        JsonArray trimmedMsgs = trimmedRoot.getAsJsonArray("messages");
        assertTrue(trimmedMsgs.size() < 18, "Oldest history entries must have been trimmed");
        assertStrictAlternation(trimmedMsgs);
        String lastContent = trimmedMsgs.get(trimmedMsgs.size() - 1).getAsJsonObject().get("content").getAsString();
        assertTrue(lastContent.contains("CURRENT_TURN_"), "Current turn message must always be preserved");
        assertFalse(JsonParser.parseString(lastContent).getAsJsonObject().has("recent_ambient_notes"),
                "recent_ambient_notes must be omitted when empty");
        // Verify oldest pair (HIST_01_ and HIST_02_) was dropped before newest entry HIST_16_
        String allHistoryJoined = trimmedMsgs.toString();
        assertFalse(allHistoryJoined.contains("HIST_01_"), "Oldest history entry must be trimmed first");
        assertFalse(allHistoryJoined.contains("HIST_02_"), "Orphaned leading assistant must be trimmed with its user");
        assertTrue(trimmedMsgs.size() > 2, "Expected at least one surviving history pair");
        assertTrue(allHistoryJoined.contains("HIST_16_"), "Newest history entry must be retained");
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
        assertTrue(reply.moodExplicit, "Explicit recognized mood must set moodExplicit=true");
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
        assertFalse(degradedUnknown.moodExplicit, "Invalid mood must set moodExplicit=false");
        assertEquals("none", degradedUnknown.gesture);
        assertNull(degradedUnknown.narration);

        // 2b) Omitted mood, non-string mood -> moodExplicit=false; explicit "calm" -> moodExplicit=true
        AriaProtocolModels.CompanionReplyResponse omittedMood = CloudReplyParser.toCompanionReplyResponse(
                req,
                CloudReplyParser.parseCompletionResponse(wrapCompletion("{\"dialogue\":\"收到。\"}"), "gpt-4.1-mini", apiKey),
                apiKey);
        assertEquals("calm", omittedMood.mood);
        assertFalse(omittedMood.moodExplicit);

        AriaProtocolModels.CompanionReplyResponse numericMood = CloudReplyParser.toCompanionReplyResponse(
                req,
                CloudReplyParser.parseCompletionResponse(wrapCompletion("{\"dialogue\":\"收到。\",\"mood\":123}"), "gpt-4.1-mini", apiKey),
                apiKey);
        assertEquals("calm", numericMood.mood);
        assertFalse(numericMood.moodExplicit);

        AriaProtocolModels.CompanionReplyResponse explicitCalm = CloudReplyParser.toCompanionReplyResponse(
                req,
                CloudReplyParser.parseCompletionResponse(wrapCompletion("{\"dialogue\":\"没事了。\",\"mood\":\"calm\"}"), "gpt-4.1-mini", apiKey),
                apiKey);
        assertEquals("calm", explicitCalm.mood);
        assertTrue(explicitCalm.moodExplicit, "Explicit 'calm' must set moodExplicit=true");

        // 3) Do not send truncated protocol fragments to any player-facing channel.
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
        assertFalse(degradedMalformed.moodExplicit);
        assertEquals("none", degradedMalformed.gesture);
        assertNull(degradedMalformed.narration);
        assertFalse(degradedMalformed.dialogue.isBlank());
        assertFalse(degradedMalformed.dialogue.contains("半截JSON"));
        assertNull(degradedMalformed.overheadBubble);
        assertTrue(degradedMalformed.missingFacts.contains(CloudReplyParser.FORMAT_FALLBACK));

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
        assertFalse(degradedPlain.moodExplicit);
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

        // 1) Normal JSON ambient reaction with recent_notices & compact payload <= 2,048 bytes, max_tokens <= 512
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
        assertTrue(sentJson.get("max_tokens").getAsInt() <= 512, "Ambient max_tokens must be <= 512");
        assertEquals(512, sentJson.get("max_tokens").getAsInt(), "Ambient max_tokens must cap 1024 at 512");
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

    @Test
    void promptAssemblerEnforcesStrictRoleAlternationAndRecentAmbientTrimming() {
        CloudProviderConfig cfg = defaultConfig("gpt-4.1-mini");

        // a) Ambient-only (ambient-first with no historical user turn) -> recent_ambient_notes
        JsonObject ambOnly = CloudPromptAssembler.buildTurnRequestPayload(
                cfg,
                baseRequest("req-alt-a", "怎么了？").withConversationHistory(List.of(
                        ConversationHistoryEntry.ambient("Aria", "风向忽然变了。", 1L),
                        ConversationHistoryEntry.ambient("Aria", "远处有雷声。", 2L))));
        JsonArray ambOnlyMsgs = ambOnly.getAsJsonArray("messages");
        assertEquals(2, ambOnlyMsgs.size());
        assertStrictAlternation(ambOnlyMsgs);
        JsonArray ambOnlyNotes = lastUserCtx(ambOnlyMsgs).getAsJsonArray("recent_ambient_notes");
        assertEquals(List.of("[刚才的见闻] 风向忽然变了。", "[刚才的见闻] 远处有雷声。"), toStringList(ambOnlyNotes));

        // b) Ambient-first + leading orphan assistant + multi-ambient between turns -> folded into next user
        JsonObject folded = CloudPromptAssembler.buildTurnRequestPayload(
                cfg,
                baseRequest("req-alt-b", "继续").withConversationHistory(List.of(
                        ConversationHistoryEntry.ambient("Aria", "入口有潮气。", 1L),
                        ConversationHistoryEntry.assistant("Aria", "孤立旧回复", null, 2L),
                        ConversationHistoryEntry.ambient("Aria", "地上有脚印。", 3L),
                        ConversationHistoryEntry.user("player", "第一问", 4L),
                        ConversationHistoryEntry.assistant("Aria", "第一答", null, 5L),
                        ConversationHistoryEntry.ambient("Aria", "石壁在渗水。", 6L),
                        ConversationHistoryEntry.ambient("Aria", "头顶落了碎石。", 7L),
                        ConversationHistoryEntry.user("player", "第二问", 8L),
                        ConversationHistoryEntry.assistant("Aria", "第二答", null, 9L))));
        JsonArray foldedMsgs = folded.getAsJsonArray("messages");
        assertEquals(6, foldedMsgs.size());
        assertStrictAlternation(foldedMsgs);
        assertEquals("[刚才的见闻] 入口有潮气。\n[刚才的见闻] 地上有脚印。\n第一问",
                foldedMsgs.get(1).getAsJsonObject().get("content").getAsString());
        assertEquals("第一答", foldedMsgs.get(2).getAsJsonObject().get("content").getAsString());
        assertEquals("[刚才的见闻] 石壁在渗水。\n[刚才的见闻] 头顶落了碎石。\n第二问",
                foldedMsgs.get(3).getAsJsonObject().get("content").getAsString());
        assertEquals("第二答", foldedMsgs.get(4).getAsJsonObject().get("content").getAsString());
        assertFalse(lastUserCtx(foldedMsgs).has("recent_ambient_notes"));
        assertFalse(folded.toString().contains("孤立旧回复"));

        // c) Trailing unpaired user (including merged trailing users) is dropped while preserving folded ambient in order
        JsonObject trailingUser = CloudPromptAssembler.buildTurnRequestPayload(
                cfg,
                baseRequest("req-alt-c", "现在呢？").withConversationHistory(List.of(
                        ConversationHistoryEntry.user("player", "已配对问", 1L),
                        ConversationHistoryEntry.assistant("Aria", "已配对答", null, 2L),
                        ConversationHistoryEntry.ambient("Aria", "见闻一", 3L),
                        ConversationHistoryEntry.user("player", "未配对问一", 4L),
                        ConversationHistoryEntry.ambient("Aria", "见闻二", 5L),
                        ConversationHistoryEntry.user("player", "未配对问二", 6L),
                        ConversationHistoryEntry.ambient("Aria", "见闻三", 7L))));
        JsonArray trailingMsgs = trailingUser.getAsJsonArray("messages");
        assertEquals(4, trailingMsgs.size());
        assertStrictAlternation(trailingMsgs);
        assertFalse(trailingUser.toString().contains("未配对问"));
        assertEquals(
                List.of("[刚才的见闻] 见闻一", "[刚才的见闻] 见闻二", "[刚才的见闻] 见闻三"),
                toStringList(lastUserCtx(trailingMsgs).getAsJsonArray("recent_ambient_notes")));

        // d) Consecutive same-role merging
        JsonObject merged = CloudPromptAssembler.buildTurnRequestPayload(
                cfg,
                baseRequest("req-alt-d", "第三问").withConversationHistory(List.of(
                        ConversationHistoryEntry.user("player", "问A", 1L),
                        ConversationHistoryEntry.user("player", "问B", 2L),
                        ConversationHistoryEntry.assistant("Aria", "答A", null, 3L),
                        ConversationHistoryEntry.assistant("Aria", "答B", null, 4L))));
        JsonArray mergedMsgs = merged.getAsJsonArray("messages");
        assertEquals(4, mergedMsgs.size());
        assertStrictAlternation(mergedMsgs);
        assertEquals("问A\n问B", mergedMsgs.get(1).getAsJsonObject().get("content").getAsString());
        assertEquals("答A\n答B", mergedMsgs.get(2).getAsJsonObject().get("content").getAsString());

        // e) 65 KB trim drops historical (user, assistant) pair first, then oldest recent_ambient_notes, then key
        ConversationHistoryEntry amb1 = ConversationHistoryEntry.ambient("Aria", "AMB_1_" + "x".repeat(900), 3L);
        ConversationHistoryEntry amb2 = ConversationHistoryEntry.ambient("Aria", "AMB_2_" + "y".repeat(900), 4L);
        ConversationHistoryEntry amb3 = ConversationHistoryEntry.ambient("Aria", "AMB_3_" + "z".repeat(900), 5L);
        List<ConversationHistoryEntry> withPairAndAmb = List.of(
                ConversationHistoryEntry.user("player", "OLD_U_" + "u".repeat(500), 1L),
                ConversationHistoryEntry.assistant("Aria", "OLD_A_" + "v".repeat(500), null, 2L),
                amb1, amb2, amb3);
        int max = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES;
        int baseOnlyAmb3 = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("req-alt-m1", "a").withConversationHistory(List.of(amb3))));
        int baseNoAmb = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("req-alt-m2", "a")));

        // Partial recent_ambient_notes trim: keeps only AMB_3_
        JsonObject partialAmb = CloudPromptAssembler.buildTurnRequestPayload(
                cfg,
                baseRequest("req-alt-e1", "a".repeat(1 + (max - baseOnlyAmb3)))
                        .withConversationHistory(withPairAndAmb));
        assertTrue(utf8Bytes(partialAmb) <= max);
        JsonArray partialMsgs = partialAmb.getAsJsonArray("messages");
        assertEquals(2, partialMsgs.size(), "Historical pair must be dropped before recent_ambient_notes");
        assertStrictAlternation(partialMsgs);
        List<String> keptNotes = toStringList(lastUserCtx(partialMsgs).getAsJsonArray("recent_ambient_notes"));
        assertEquals(1, keptNotes.size());
        assertTrue(keptNotes.get(0).contains("AMB_3_"));
        assertFalse(partialAmb.toString().contains("AMB_1_"));
        assertFalse(partialAmb.toString().contains("AMB_2_"));

        // Full recent_ambient_notes trim: removes the key cleanly
        JsonObject noAmbLeft = CloudPromptAssembler.buildTurnRequestPayload(
                cfg,
                baseRequest("req-alt-e2", "a".repeat(1 + (max - baseNoAmb)))
                        .withConversationHistory(withPairAndAmb));
        assertTrue(utf8Bytes(noAmbLeft) <= max);
        assertStrictAlternation(noAmbLeft.getAsJsonArray("messages"));
        assertFalse(lastUserCtx(noAmbLeft.getAsJsonArray("messages")).has("recent_ambient_notes"));
    }

    @Test
    void promptAssemblerTrimsPerceptionFieldsInOrderOnPlanningAndBeforeToolResults() {
        CloudProviderConfig cfg = defaultConfig("gpt-4.1-mini");
        int max = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES;
        PlanningTurnBundle planBundle = samplePlanningBundle("aria");

        PinnedCrosshairTarget pinnedWithHint = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "create:mechanical_press", "动力冲压机", "create",
                10, 64, 20, true, 3.2d, 100L, "H".repeat(180));
        PinnedCrosshairTarget pinnedNoHint = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "create:mechanical_press", "动力冲压机", "create",
                10, 64, 20, true, 3.2d, 100L, "");
        List<PerceivedObjectSnapshot> nearby = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            nearby.add(sampleEntity("modx:mob_" + i, "ENTITY_" + i + "_" + "E".repeat(80)));
        }
        PendingCompanionObservation pending = new PendingCompanionObservation(
                "obs-trim",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:" + "t".repeat(120),
                "D".repeat(80),
                "R".repeat(40),
                1, 2, 3, true,
                "F".repeat(320),
                "N".repeat(80),
                CompanionMood.CURIOUS,
                100L,
                180_100L);

        int fullBytes = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending)));
        int noNearbyBytes = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withPendingObservation(pending)));
        int noPendingBytes = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint)));
        int noHintBytes = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedNoHint)));

        // 1) Slightly over cap -> drops trailing nearby_entities_in_view first (mob_5 dropped, mob_1 kept)
        JsonObject step1 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - fullBytes) + 10))
                        .withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(step1) <= max);
        JsonObject ctx1 = lastUserCtx(step1.getAsJsonArray("messages"));
        JsonArray nearby1 = ctx1.getAsJsonArray("nearby_entities_in_view");
        assertEquals(4, nearby1.size());
        assertEquals("modx:mob_1", nearby1.get(0).getAsJsonObject().get("registry_id").getAsString());
        assertEquals("modx:mob_4", nearby1.get(3).getAsJsonObject().get("registry_id").getAsString());
        assertEquals(320, ctx1.getAsJsonObject("pending_observation").get("fact_summary").getAsString().length());
        assertEquals(180, ctx1.getAsJsonObject("pinned_target").get("summary_hint").getAsString().length());

        // 2) Past all nearby -> removes nearby key, shrinks pending_observation.fact_summary to 96
        JsonObject step2 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - noNearbyBytes) + 10))
                        .withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(step2) <= max);
        JsonObject ctx2 = lastUserCtx(step2.getAsJsonArray("messages"));
        assertFalse(ctx2.has("nearby_entities_in_view"));
        JsonObject obs2 = ctx2.getAsJsonObject("pending_observation");
        assertNotNull(obs2);
        assertEquals(96, obs2.get("fact_summary").getAsString().length());
        assertTrue(obs2.has("target_id"));
        assertEquals(180, ctx2.getAsJsonObject("pinned_target").get("summary_hint").getAsString().length());

        // 3) Further compaction -> drops fact_summary (and keeps pending_observation object & pinned hint)
        JsonObject step3 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - noNearbyBytes) + 350))
                        .withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(step3) <= max);
        JsonObject ctx3 = lastUserCtx(step3.getAsJsonArray("messages"));
        assertFalse(ctx3.has("nearby_entities_in_view"));
        JsonObject obs3 = ctx3.getAsJsonObject("pending_observation");
        assertNotNull(obs3);
        assertFalse(obs3.has("fact_summary"));
        assertFalse(obs3.has("target_id"));
        assertEquals(180, ctx3.getAsJsonObject("pinned_target").get("summary_hint").getAsString().length());

        // 4) Drops entire pending_observation while preserving pinned_target.summary_hint
        JsonObject step4 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - noPendingBytes)))
                        .withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(step4) <= max);
        JsonObject ctx4 = lastUserCtx(step4.getAsJsonArray("messages"));
        assertFalse(ctx4.has("nearby_entities_in_view"));
        assertFalse(ctx4.has("pending_observation"));
        assertEquals(180, ctx4.getAsJsonObject("pinned_target").get("summary_hint").getAsString().length());

        // 5) Shrinks pinned_target.summary_hint to 64, then drops summary_hint while keeping pinned_target
        JsonObject step5 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - noPendingBytes) + 10))
                        .withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(step5) <= max);
        assertEquals(64, lastUserCtx(step5.getAsJsonArray("messages"))
                .getAsJsonObject("pinned_target").get("summary_hint").getAsString().length());

        JsonObject step6 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - noHintBytes)))
                        .withPlanningContext(planBundle)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(step6) <= max);
        JsonObject pinned6 = lastUserCtx(step6.getAsJsonArray("messages")).getAsJsonObject("pinned_target");
        assertNotNull(pinned6);
        assertFalse(pinned6.has("summary_hint"));
        assertEquals("create:mechanical_press", pinned6.get("registry_id").getAsString());

        // 6) Ordinary tool turn: perception fields trim BEFORE dropping tool results (including the last one)
        PlanningToolResult tr1 = new PlanningToolResult(
                "call-1", "inspect_held_item", true, true, "OK", "OLD_TOOL_" + "o".repeat(160),
                List.of(), List.of(), List.of());
        PlanningToolResult tr2 = new PlanningToolResult(
                "call-2", "query_item_uses", true, true, "OK", "LAST_TOOL_" + "l".repeat(160),
                List.of(), List.of(), List.of());
        TurnToolContext toolCtx = TurnToolContext.initial(true, false)
                .withRoundResults(List.of(), List.of(), List.of(tr1, tr2), 1, 0, List.of());

        int toolNoHintBytes = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withToolContext(toolCtx).withPinnedTarget(pinnedNoHint)));

        JsonObject toolPreserved = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - toolNoHintBytes)))
                        .withToolContext(toolCtx)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(toolPreserved) <= max);
        JsonObject tCtx1 = lastUserCtx(toolPreserved.getAsJsonArray("messages"));
        assertFalse(tCtx1.has("nearby_entities_in_view"));
        assertFalse(tCtx1.has("pending_observation"));
        assertFalse(tCtx1.getAsJsonObject("pinned_target").has("summary_hint"));
        JsonObject tcJson1 = tCtx1.getAsJsonObject("tool_context");
        assertEquals(2, tcJson1.getAsJsonArray("tool_history").size(),
                "Perception fields must be trimmed before dropping any tool result");
        assertFalse(tcJson1.has("guard_notes"));

        // Pushing slightly further drops the oldest tool result while keeping the last one
        JsonObject toolKeepLast = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - toolNoHintBytes) + 40))
                        .withToolContext(toolCtx)
                        .withPinnedTarget(pinnedWithHint).withNearbyEntitiesInView(nearby).withPendingObservation(pending));
        assertTrue(utf8Bytes(toolKeepLast) <= max);
        JsonObject tCtx2 = lastUserCtx(toolKeepLast.getAsJsonArray("messages"));
        assertFalse(tCtx2.has("nearby_entities_in_view"));
        assertFalse(tCtx2.has("pending_observation"));
        assertFalse(tCtx2.getAsJsonObject("pinned_target").has("summary_hint"));
        JsonArray hist2 = tCtx2.getAsJsonObject("tool_context").getAsJsonArray("tool_history");
        assertEquals(1, hist2.size());
        assertEquals("call-2", hist2.get(0).getAsJsonObject().get("call_id").getAsString());
    }

    @Test
    void ambientWorstCasePayloadsStayWithin2048BytesAndProviderGuardsCap() throws Exception {
        assertEquals(2_048, CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES);
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        List<String> modelIds = List.of(
                "m".repeat(128),
                "\"".repeat(128),
                "\\".repeat(128),
                "模".repeat(128));
        List<String> fillers = List.of("繁", "\"", "\\", "\uD83D\uDE00");

        for (CloudProviderPreset preset : List.of(CloudProviderPreset.OPENAI_COMPATIBLE, CloudProviderPreset.OPENAI)) {
            for (PlanningCompanionId companion : PlanningCompanionId.values()) {
                for (String modelId : modelIds) {
                    CloudProviderConfig cfg = new CloudProviderConfig(
                            preset, baseUrl, modelId, 5_000, 16_384);
                    assertTrue(cfg.validateForLiveCall().isEmpty(), "128-char modelId should be valid");
                    for (String filler : fillers) {
                        AmbientReactionRequest req = worstCaseAmbient(companion.id(), filler);
                        JsonObject payload = CloudPromptAssembler.buildAmbientReactionPayload(cfg, req);
                        if (preset == CloudProviderPreset.OPENAI) {
                            assertEquals(512, payload.get("max_completion_tokens").getAsInt());
                            assertFalse(payload.has("max_tokens"));
                            assertEquals("none", payload.get("reasoning_effort").getAsString());
                        } else {
                            assertEquals(512, payload.get("max_tokens").getAsInt());
                            assertFalse(payload.has("max_completion_tokens"));
                            assertFalse(payload.has("reasoning_effort"));
                        }
                        String raw = ProtocolConstants.GSON.toJson(payload);
                        int bytes = raw.getBytes(StandardCharsets.UTF_8).length;
                        assertTrue(
                                bytes <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES,
                                "Exceeded 2048 B for " + preset + " / " + companion + " / filler=" + filler + ": " + bytes);
                        assertFalse(raw.contains("secretmod:hidden_target_id"));
                        assertFalse(raw.contains("target_id"));
                        assertFalse(raw.contains("targetId"));
                        assertFalse(raw.contains("targetPos"));
                        assertFalse(raw.contains("hasTargetPos"));
                        assertFalse(raw.contains("12345.5"));
                        assertFalse(raw.contains("67.25"));
                        assertFalse(raw.contains("-89012.75"));
                    }
                }
            }
        }

        // Verify actual wire bytes through OpenAiCompatibleCloudProvider over loopback HTTP
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-w3-worstcase-1234", baseUrl);
        AtomicReference<CloudProviderConfig> cfgRef = new AtomicReference<>(defaultConfig("m".repeat(128)));
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(cfgRef::get, store);
        providersToClose.add(provider);

        nextResponseBody.set(wrapCompletion(
                "{\"system_notice\":\"Ember 停下脚步，抬头打量着前方那座安静运转的装置。\","
                        + "\"mood\":\"curious\",\"gesture\":\"look_target\",\"look_at_target\":true}"));
        int expectedHits = 0;
        for (String modelId : modelIds) {
            cfgRef.set(new CloudProviderConfig(
                    CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, modelId, 5_000, 4_096));
            for (String filler : List.of("繁", "\"", "\\")) {
                AmbientReactionResult res = provider.generateAmbientReaction(
                        worstCaseAmbient("ember", filler), CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                expectedHits++;
                assertTrue(res.isOk());
                assertEquals(expectedHits, httpHits.get());
                assertTrue(lastRequestByteLength.get() <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES,
                        "Wire byte length exceeded 2048: " + lastRequestByteLength.get());
            }
        }

        // CloudProviderConfig caps valid modelId at 128 chars; oversized >2048-char modelId is rejected pre-flight
        CloudProviderConfig hugeModelCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "x".repeat(2_500), 5_000, 512);
        assertTrue(utf8Bytes(CloudPromptAssembler.buildAmbientReactionPayload(
                hugeModelCfg, worstCaseAmbient("aria", "繁"))) > CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES);
        assertTrue(hugeModelCfg.validateForLiveCall().isPresent());
        cfgRef.set(hugeModelCfg);
        AmbientReactionResult hugeRes = provider.generateAmbientReaction(
                worstCaseAmbient("aria", "繁"), CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED, hugeRes.status());
        assertEquals(expectedHits, httpHits.get(), "Oversized modelId must make 0 HTTP calls");

        // Defense-in-depth source contract: generateAmbientReaction checks AMBIENT_MAX_REQUEST_BYTES (not MAX_REQUEST_BYTES)
        String providerSource = Files.readString(
                Path.of("src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java"),
                StandardCharsets.UTF_8);
        assertTrue(
                providerSource.contains("requestBytes.length > CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES"),
                "OpenAiCompatibleCloudProvider must guard ambient payloads with AMBIENT_MAX_REQUEST_BYTES");
    }

    @Test
    void ambientParserRejectsMalformedJsonFencesArraysAndLiteralRedactedWhileAllowingCleanText() {
        List<String> rejectedContents = List.of(
                "{\"system_notice\":\"半截",
                "```json {\"system_notice\":\"hi\"}```",
                "```{\"system_notice\":\"hi\"}```",
                "```json\n{\"system_notice\":\"hi\"}",
                "```\n未闭合的普通文本",
                "[{\"system_notice\":\"hi\"}]",
                "[1,2",
                "[\"hi\"]",
                "[REDACTED]",
                "§a[REDACTED]",
                "*[REDACTED]*",
                "{[REDACTED]}",
                "{\"system_notice\":\"[REDACTED]\"}",
                "\"key\": \"value\"",
                "她看到 \"system_notice\": \"hi\"",
                "{\"system_notice\":\"\\\"key\\\": \\\"value\\\"\"}",
                "{\"system_notice\":\"[1,2]\"}",
                "{\"system_notice\":\"{\\\"a\\\":1}\"}",
                "{\"system_notice\":\"```json\"}",
                "[系统提示] {\"system_notice\":\"hi\"}",
                "[系统提示] [1,2]",
                "*[1,2]*");

        for (String content : rejectedContents) {
            AmbientReactionResult res = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion(content), "aria", "sk-w3-ambient-key");
            assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(), "Expected error for: " + content);
            assertFalse(res.isOk(), "Must not be ok for: " + content);
        }

        // Legitimate [系统提示] plain text strips prefix and succeeds
        AmbientReactionResult prefixed = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("[系统提示] Aria 停下脚步看向前方的石碑。"), "aria", null);
        assertTrue(prefixed.isOk());
        assertEquals("Aria 停下脚步看向前方的石碑。", prefixed.systemNotice());

        // Fenced plain text uses stripped candidate (no surrounding backticks)
        AmbientReactionResult fencedPlain = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("```text\nAria 偏头听着远处的流水声。\n```"), "aria", null);
        assertTrue(fencedPlain.isOk());
        assertEquals("Aria 偏头听着远处的流水声。", fencedPlain.systemNotice());
        assertFalse(fencedPlain.systemNotice().contains("```"));

        AmbientReactionResult fencedPrefixed = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("```\n[系统提示] Aria 偏头听着远处的流水声。\n```"), "aria", null);
        assertTrue(fencedPrefixed.isOk());
        assertEquals("Aria 偏头听着远处的流水声。", fencedPrefixed.systemNotice());

        // Multi-line fenced valid JSON still parses normally
        AmbientReactionResult fencedJson = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("```json\n{\"system_notice\":\"Aria 轻声停步。\",\"mood\":\"alert\",\"gesture\":\"nod\",\"look_at_target\":true}\n```"),
                "aria", null);
        assertTrue(fencedJson.isOk());
        assertEquals("Aria 轻声停步。", fencedJson.systemNotice());
        assertEquals(CompanionMood.ALERT, fencedJson.mood());
        assertEquals(CompanionGesture.NOD, fencedJson.gesture());
        assertTrue(fencedJson.lookAtTarget());
    }

    @Test
    void delimiterSplitSecretRedactionTruncationCapAndSurrogateGuards() {
        String apiKey = "sk-w3-secret-key-9876543210";
        NativeTurnRequest req = baseRequest("req-redact", "你好").withCompanionId("aria");

        List<String> knownSplits = List.of(
                "sk-*w3-secret-key-9876543210",
                "sk-{w3-secret-key-9876543210}",
                "sk-§aw3-secret-key-9876543210",
                "sk-\u0007w3-secret-key-9876543210",
                "sk-§a*w3-secret-key-9876543210",
                "sk-w3-*secret-key-9876543210");
        for (String split : knownSplits) {
            JsonObject replyInner = new JsonObject();
            replyInner.addProperty("dialogue", "没事。");
            replyInner.addProperty("narration", "她低声说 " + split + " 便收住");
            CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                    wrapCompletion(replyInner.toString()), "gpt-4.1-mini", apiKey);
            AriaProtocolModels.CompanionReplyResponse resp =
                    CloudReplyParser.toCompanionReplyResponse(req, parsed, apiKey);
            assertNotNull(resp.narration);
            assertTrue(resp.narration.length() <= CloudReplyParser.MAX_NARRATION_CHARS);
            assertTrue(resp.narration.contains(SecretRedactor.REDACTED), "Expected redaction for: " + split);
            assertFalse(resp.narration.contains("sk-"), "Leaked sk- prefix for: " + split);
            assertFalse(resp.narration.contains("9876543210"), "Leaked secret suffix for: " + split);
            assertFalse(resp.narration.contains("secret-key"), "Leaked secret body for: " + split);

            JsonObject ambInner = new JsonObject();
            ambInner.addProperty("system_notice", "她瞥见 " + split + " 后移开视线");
            AmbientReactionResult amb = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion(ambInner.toString()), "aria", apiKey);
            assertTrue(amb.isOk(), "Expected ok ambient result for: " + split);
            assertTrue(amb.systemNotice().contains(SecretRedactor.REDACTED));
            assertFalse(amb.systemNotice().contains("sk-"));
            assertFalse(amb.systemNotice().contains("9876543210"));
            assertFalse(amb.systemNotice().contains("secret-key"));
        }

        // Pattern-based (apiKey == null) delimiter-split sk- secrets
        for (String split : List.of(
                "sk-*unlistedsecret999",
                "sk-{unlistedsecret999}",
                "sk-§aunlistedsecret999",
                "sk-\u0007unlistedsecret999")) {
            JsonObject replyInner = new JsonObject();
            replyInner.addProperty("dialogue", "好的。");
            replyInner.addProperty("narration", "她看了一眼 " + split);
            CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                    wrapCompletion(replyInner.toString()), "gpt-4.1-mini", null);
            assertNotNull(parsed.narration);
            assertFalse(parsed.narration.contains("sk-"));
            assertFalse(parsed.narration.contains("unlistedsecret999"));
            assertTrue(parsed.narration.contains(SecretRedactor.REDACTED));

            AmbientReactionResult amb = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion("她看了一眼 " + split), "aria", null);
            assertTrue(amb.isOk());
            assertFalse(amb.systemNotice().contains("sk-"));
            assertFalse(amb.systemNotice().contains("unlistedsecret999"));
            assertTrue(amb.systemNotice().contains(SecretRedactor.REDACTED));
        }

        // Secret spanning and past truncation boundary (narration 36, ambient 72 & legacy 512 flatten cap)
        for (int prefixLen : new int[] {32, 50}) {
            JsonObject inner = new JsonObject();
            inner.addProperty("dialogue", "好的。");
            inner.addProperty("narration", "字".repeat(prefixLen) + "sk-*boundarysecret12345");
            AriaProtocolModels.CompanionReplyResponse resp = CloudReplyParser.toCompanionReplyResponse(
                    req,
                    CloudReplyParser.parseCompletionResponse(wrapCompletion(inner.toString()), "gpt-4.1-mini", null),
                    null);
            assertNotNull(resp.narration);
            assertTrue(resp.narration.length() <= CloudReplyParser.MAX_NARRATION_CHARS);
            assertFalse(resp.narration.contains("sk-"), "Must redact before truncating narration at " + prefixLen);
            assertFalse(resp.narration.contains("boundarysecret"));
        }

        AmbientReactionResult spanning72 = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("字".repeat(68) + "sk-*boundarysecret12345"), "aria", null);
        assertTrue(spanning72.isOk());
        assertTrue(spanning72.systemNotice().length() <= AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS);
        assertFalse(spanning72.systemNotice().contains("sk-"));
        assertFalse(spanning72.systemNotice().contains("boundarysecret"));

        AmbientReactionResult past512 = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("[系统提示] " + " ".repeat(520) + "sk-*pastcapsecret999"), "aria", null);
        assertTrue(past512.isOk());
        assertEquals(SecretRedactor.REDACTED, past512.systemNotice());

        AmbientReactionResult span512 = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("[系统提示] " + " ".repeat(505) + "sk-§aspancapsecret999"), "aria", null);
        assertTrue(span512.isOk());
        assertEquals(SecretRedactor.REDACTED, span512.systemNotice());

        // toCompanionReplyResponse re-caps narration <= 36 when a short 4-char key expands to [REDACTED] (10 chars)
        String shortKey = "k9z8";
        String exact36 = "字".repeat(30) + shortKey + "尾尾";
        assertEquals(36, exact36.length());
        CloudReplyParser.ParsedCompletion parsed14 = new CloudReplyParser.ParsedCompletion(
                "回复", "气泡", "gpt-4.1-mini", new AriaProtocolModels.UsageStats(),
                false, List.of(), List.of(), "", List.of(), List.of(), List.of(),
                exact36, CompanionMood.WORRIED, CompanionGesture.NOD);
        AriaProtocolModels.CompanionReplyResponse expanded =
                CloudReplyParser.toCompanionReplyResponse(req, parsed14, shortKey);
        assertNotNull(expanded.narration);
        assertTrue(expanded.narration.length() <= CloudReplyParser.MAX_NARRATION_CHARS,
                "Expanded narration must stay <= 36 chars, got " + expanded.narration.length());
        assertFalse(expanded.narration.contains(shortKey));
        assertFalse(expanded.actionAppliedVerified);
        assertFalse(expanded.moodExplicit, "14-arg ParsedCompletion must default moodExplicit=false");

        // 15-arg ParsedCompletion forces moodExplicit=false when mood is null
        CloudReplyParser.ParsedCompletion nullMood15 = new CloudReplyParser.ParsedCompletion(
                "回复", "气泡", "gpt-4.1-mini", new AriaProtocolModels.UsageStats(),
                false, List.of(), List.of(), "", List.of(), List.of(), List.of(),
                null, null, CompanionGesture.NONE, true);
        assertEquals(CompanionMood.CALM, nullMood15.mood);
        assertFalse(nullMood15.moodExplicit);

        // CloudTextSanitizer trailing lone high-surrogate guards (including right before '…')
        String emoji = "\uD83D\uDE00";
        String dlgSplit = CloudTextSanitizer.sanitizeDialogue(
                "a".repeat(CloudTextSanitizer.MAX_DIALOGUE_CHARS - 1) + emoji);
        assertEquals(CloudTextSanitizer.MAX_DIALOGUE_CHARS - 1, dlgSplit.length());
        assertNoUnpairedSurrogates(dlgSplit);
        assertEquals("abc", CloudTextSanitizer.sanitizeDialogue("abc \uD83D\uD83D"));

        String slBeforeEllipsis = CloudTextSanitizer.sanitizeSingleLine("a".repeat(34) + emoji + "z", 36);
        assertEquals("a".repeat(34) + "…", slBeforeEllipsis);
        assertNoUnpairedSurrogates(slBeforeEllipsis);

        String slAtBoundary = CloudTextSanitizer.sanitizeSingleLine("a".repeat(35) + emoji, 36);
        assertEquals("a".repeat(35) + "…", slAtBoundary);
        assertNoUnpairedSurrogates(slAtBoundary);

        assertEquals("a".repeat(34) + emoji, CloudTextSanitizer.sanitizeSingleLine("a".repeat(34) + emoji, 36));
        assertEquals("abc", CloudTextSanitizer.sanitizeSingleLine("abc\uD83D", 10));
        assertEquals("", CloudTextSanitizer.sanitizeSingleLine(emoji, 1));
    }

    // ---- Wave 3A Track 1 targeted recheck tests (Phase A: existing 28dadf15 APIs) ----

    @Test
    void replyParserSuppressesUnsafeNarrationsAndAllowsPositiveControls() {
        String apiKey = "sk-w3-recheck-parser-1";
        NativeTurnRequest ariaReq = baseRequest("req-rp-aria", "你觉得这里怎么样？").withCompanionId("aria");
        String safeDialogue = "这里视野挺开阔，先顺着路看看。";

        List<String> invalidNarrations = List.of(
                "Ember 已经停止跟随",
                "Ember 有些好奇",
                "Aria 已经停止跟随",
                "Aria 感到担心，已不再跟随",
                "ev-1 VERIFIED_CURRENT",
                "艾姆柏有些好奇",
                "莉拉有些好奇",
                "{\"a\":1}",
                "[1,2]",
                "Aria stopped following",
                "Aria 已开启静音",
                "Aria 已帮你打开箱子",
                // Pre-truncation checks (> 36 chars before violation)
                "Aria " + "静".repeat(40) + " 已经停止跟随",
                "Aria " + "静".repeat(40) + " ev-1");

        List<Executable> checks = new ArrayList<>();
        for (String bad : invalidNarrations) {
            checks.add(() -> {
                JsonObject inner = new JsonObject();
                inner.addProperty("dialogue", safeDialogue);
                inner.addProperty("narration", bad);
                inner.addProperty("mood", "curious");
                inner.addProperty("gesture", "none");
                inner.addProperty("actionAppliedVerified", true);
                inner.addProperty("action_applied_verified", true);
                CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                        wrapCompletion(inner.toString()), "gpt-4.1-mini", apiKey);
                AriaProtocolModels.CompanionReplyResponse reply =
                        CloudReplyParser.toCompanionReplyResponse(ariaReq, parsed, apiKey);
                assertEquals(safeDialogue, reply.dialogue);
                assertEquals("NONE", reply.action.type);
                assertFalse(reply.actionAppliedVerified);
                assertNull(reply.narration, "parse+map must suppress narration: " + bad);
            });
            checks.add(() -> {
                CloudReplyParser.ParsedCompletion direct = new CloudReplyParser.ParsedCompletion(
                        safeDialogue, "视野挺开阔", "gpt-4.1-mini", new AriaProtocolModels.UsageStats(),
                        false, List.of(), List.of(), "", List.of(), List.of(), List.of(),
                        bad, CompanionMood.CURIOUS, CompanionGesture.NONE, true);
                AriaProtocolModels.CompanionReplyResponse reply =
                        CloudReplyParser.toCompanionReplyResponse(ariaReq, direct, apiKey);
                assertEquals(safeDialogue, reply.dialogue);
                assertFalse(reply.actionAppliedVerified);
                assertNull(reply.narration, "direct toCompanionReplyResponse must suppress narration: " + bad);
            });
        }

        // Positive controls
        for (String good : List.of(
                "Aria 有些好奇",
                "Aria 感到有些担心",
                "Aria 已经不担心了",
                "天色已暗",
                "Aria 停下脚步",
                "Aria 盯着 Emberstone",
                "她低头核对了下手里的羊皮图",
                "她微微点头。")) {
            checks.add(() -> {
                JsonObject inner = new JsonObject();
                inner.addProperty("dialogue", safeDialogue);
                inner.addProperty("narration", good);
                AriaProtocolModels.CompanionReplyResponse reply = CloudReplyParser.toCompanionReplyResponse(
                        ariaReq,
                        CloudReplyParser.parseCompletionResponse(wrapCompletion(inner.toString()), "gpt-4.1-mini", apiKey),
                        apiKey);
                assertEquals(good, reply.narration, "Positive control must be preserved: " + good);
            });
        }

        // Held-item positive & negative controls
        NativeTurnRequest lanternReq = new NativeTurnRequest(
                "req-rp-lantern", SESSION, "你觉得这个怎么样？", false, MainHandState.PRESENT,
                HeldItemSnapshot.of("testpack:ember_lantern", "Ember Lantern", 1, 0, 0, List.of(), Map.of()),
                100_000L, "minecraft:overworld", List.of()).withCompanionId("aria");
        NativeTurnRequest ramenReq = new NativeTurnRequest(
                "req-rp-ramen", SESSION, "你觉得这个怎么样？", false, MainHandState.PRESENT,
                HeldItemSnapshot.of("testpack:jasmine_ramen", "茉莉拉面", 1, 0, 0, List.of(), Map.of()),
                100_000L, "minecraft:overworld", List.of()).withCompanionId("aria");

        checks.add(() -> assertEquals("Aria 盯着手里的 Ember Lantern",
                parseNarrationFor(lanternReq, "Aria 盯着手里的 Ember Lantern", apiKey)));
        checks.add(() -> assertNull(
                parseNarrationFor(lanternReq, "Ember 盯着手里的 Ember Lantern", apiKey)));
        checks.add(() -> assertEquals("Aria 闻了闻茉莉拉面",
                parseNarrationFor(ramenReq, "Aria 闻了闻茉莉拉面", apiKey)));
        checks.add(() -> assertNull(
                parseNarrationFor(ramenReq, "莉拉闻了闻茉莉拉面", apiKey)));

        assertAll(checks);
    }

    @Test
    void ambientParserRejectsUnsafeNoticesAndAllowsActiveCompanionPositiveControls() {
        String apiKey = "sk-w3-recheck-amb-parser";
        List<String> invalidNotices = List.of(
                "Ember 盯着路边的石台。",
                "艾姆柏盯着路边的石台。",
                "莉拉盯着路边的石台。",
                "[Ember] 她盯着路边的石台。",
                "【艾姆柏】她盯着路边的石台。",
                "Aria 已经停止跟随。",
                "Aria 感到担心，已不再跟随。",
                "Aria stopped following.",
                "Aria 已开启静音。",
                "Aria 已帮你打开箱子。",
                "ev-1 VERIFIED_CURRENT",
                // Pre-truncation checks (> 72 chars before violation)
                "Aria " + "静".repeat(80) + " Ember 盯着石台。",
                "Aria " + "静".repeat(80) + " 已经停止跟随。");

        List<Executable> checks = new ArrayList<>();
        for (String bad : invalidNotices) {
            checks.add(() -> {
                JsonObject inner = new JsonObject();
                inner.addProperty("system_notice", bad);
                inner.addProperty("mood", "happy");
                inner.addProperty("gesture", "wave");
                inner.addProperty("look_at_target", true);
                AmbientReactionResult res = CloudReplyParser.parseAmbientReactionResponse(
                        wrapCompletion(inner.toString()), "aria", apiKey);
                assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(), "JSON must reject: " + bad);
                assertFalse(res.isOk());
                assertEquals(CompanionMood.CALM, res.mood());
                assertEquals(CompanionGesture.NONE, res.gesture());
                assertFalse(res.lookAtTarget());
            });
            checks.add(() -> {
                AmbientReactionResult res = CloudReplyParser.parseAmbientReactionResponse(
                        wrapCompletion(bad), "aria", apiKey);
                assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(), "Plain text must reject: " + bad);
                assertFalse(res.isOk());
                assertEquals(CompanionMood.CALM, res.mood());
                assertEquals(CompanionGesture.NONE, res.gesture());
            });
        }

        // Malformed variants
        for (String malformed : List.of(
                "{\"system_notice\":\"Ember 盯着路边的石台。",
                "{\"system_notice\":\"{\\\"a\\\":1}\"}",
                "[1,2]")) {
            checks.add(() -> assertEquals(
                    AmbientReactionResult.STATUS_ERROR,
                    CloudReplyParser.parseAmbientReactionResponse(wrapCompletion(malformed), "aria", apiKey).status(),
                    "Malformed must reject: " + malformed));
        }

        // Positive controls (active companion prefix stripped; substring preserved)
        checks.add(() -> {
            AmbientReactionResult ok = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion("{\"system_notice\":\"Aria 盯着路边的石台。\",\"mood\":\"curious\",\"gesture\":\"look_target\",\"look_at_target\":true}"),
                    "aria", apiKey);
            assertTrue(ok.isOk());
            assertEquals("Aria 盯着路边的石台。", ok.systemNotice());
            assertEquals(CompanionMood.CURIOUS, ok.mood());
            assertEquals(CompanionGesture.LOOK_TARGET, ok.gesture());
            assertTrue(ok.lookAtTarget());
        });
        checks.add(() -> {
            AmbientReactionResult okEn = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion("[Aria] 她盯着路边的石台。"), "aria", apiKey);
            assertTrue(okEn.isOk());
            assertEquals("她盯着路边的石台。", okEn.systemNotice());
        });
        checks.add(() -> {
            AmbientReactionResult okZh = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion("【艾莉娅】她盯着路边的石台。"), "aria", apiKey);
            assertTrue(okZh.isOk());
            assertEquals("她盯着路边的石台。", okZh.systemNotice());
        });
        checks.add(() -> {
            AmbientReactionResult okSub = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion("Aria 盯着路边的 Emberstone。"), "aria", apiKey);
            assertTrue(okSub.isOk());
            assertEquals("Aria 盯着路边的 Emberstone。", okSub.systemNotice());
        });

        assertAll(checks);
    }

    @Test
    void replyAndAmbientParsersIgnoreWireActionAppliedVerifiedAndNonPrimitiveCues() {
        String apiKey = "sk-w3-recheck-wire-1";
        NativeTurnRequest req = baseRequest("req-wire-1", "你好").withCompanionId("aria");

        // Wire JSON actionAppliedVerified / action_applied_verified cannot be granted via parser or Gson
        String wireContent = "{\"dialogue\":\"收到。\",\"action\":{\"type\":\"FOLLOW\"},"
                + "\"actionAppliedVerified\":true,\"action_applied_verified\":true,\"moodExplicit\":true}";
        AriaProtocolModels.CompanionReplyResponse parsedReply = CloudReplyParser.toCompanionReplyResponse(
                req, CloudReplyParser.parseCompletionResponse(wrapCompletion(wireContent), "gpt-4.1-mini", apiKey), apiKey);
        assertEquals("NONE", parsedReply.action.type);
        assertFalse(parsedReply.actionAppliedVerified);
        assertFalse(parsedReply.moodExplicit);

        AriaProtocolModels.CompanionReplyResponse fromGson = ProtocolConstants.GSON.fromJson(
                "{\"dialogue\":\"收到。\",\"actionAppliedVerified\":true,\"action_applied_verified\":true,\"moodExplicit\":true}",
                AriaProtocolModels.CompanionReplyResponse.class);
        assertNotNull(fromGson);
        assertFalse(fromGson.actionAppliedVerified);
        assertFalse(fromGson.moodExplicit);

        // Non-string cues (object, array, number, boolean) degrade safely without throwing
        List<String> nonStringValues = List.of("{\"id\":\"happy\"}", "[\"happy\"]", "123", "true", "false");
        for (String rawVal : nonStringValues) {
            String replyJson = "{\"dialogue\":\"继续前进。\","
                    + "\"narration\":" + rawVal + ","
                    + "\"mood\":" + rawVal + ","
                    + "\"gesture\":" + rawVal + ","
                    + "\"overhead_bubble\":" + rawVal + "}";
            AriaProtocolModels.CompanionReplyResponse r = CloudReplyParser.toCompanionReplyResponse(
                    req, CloudReplyParser.parseCompletionResponse(wrapCompletion(replyJson), "gpt-4.1-mini", apiKey), apiKey);
            assertEquals("继续前进。", r.dialogue, "for cue=" + rawVal);
            assertNull(r.narration, "narration must be null for " + rawVal);
            assertEquals("calm", r.mood, "mood must be calm for " + rawVal);
            assertFalse(r.moodExplicit, "moodExplicit must be false for " + rawVal);
            assertEquals("none", r.gesture, "gesture must be none for " + rawVal);
            assertNull(r.overheadBubble, "overheadBubble must be null for " + rawVal);

            String ambJson = "{\"system_notice\":\"Aria 停下脚步。\","
                    + "\"mood\":" + rawVal + ","
                    + "\"gesture\":" + rawVal + ","
                    + "\"look_at_target\":" + rawVal + "}";
            AmbientReactionResult amb = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion(ambJson), "aria", apiKey);
            assertTrue(amb.isOk(), "ambient must stay ok for cue=" + rawVal);
            assertEquals("Aria 停下脚步。", amb.systemNotice());
            assertEquals(CompanionMood.CALM, amb.mood(), "ambient mood must be CALM for " + rawVal);
            assertEquals(CompanionGesture.NONE, amb.gesture(), "ambient gesture must be NONE for " + rawVal);
            assertEquals("true".equals(rawVal), amb.lookAtTarget(),
                    "look_at_target must only be true for boolean true, got cue=" + rawVal);
        }
    }

    // ---- Wave 3A Track 1 targeted recheck tests (Phase B: Contract v1.1 APIs) ----

    @Test
    void pendingObservationPromptMetadataConditionalRuleAndTrimRestore() {
        CloudProviderConfig cfg = defaultConfig("gpt-4.1-mini");
        PendingCompanionObservation pending = new PendingCompanionObservation(
                "obs-42",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:" + "t".repeat(120),
                "D".repeat(80),
                "R".repeat(40),
                5555.5d, 88.0d, -4444.5d, true,
                "F".repeat(320),
                "N".repeat(80),
                CompanionMood.CURIOUS,
                400L,
                180_400L);

        // Conditional rule across all 3 companions: absent when omitted, present when sent, zero leaks
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            NativeTurnRequest withoutObs = baseRequest("req-no-obs", "你好").withCompanionId(companion.id());
            JsonObject withoutPayload = CloudPromptAssembler.buildTurnRequestPayload(cfg, withoutObs);
            String baseSys = withoutPayload.getAsJsonArray("messages").get(0)
                    .getAsJsonObject().get("content").getAsString();
            assertFalse(baseSys.contains("addressed_observation_id"),
                    companion + " system prompt must omit ack rule without pending_observation");
            assertFalse(lastUserCtx(withoutPayload.getAsJsonArray("messages")).has("pending_observation"));

            NativeTurnRequest withObs = withoutObs.withPendingObservation(pending);
            JsonObject withPayload = CloudPromptAssembler.buildTurnRequestPayload(cfg, withObs);
            String withSys = withPayload.getAsJsonArray("messages").get(0)
                    .getAsJsonObject().get("content").getAsString();
            assertTrue(withSys.startsWith(baseSys), companion + " rule must be appended to base system prompt");
            String addedRule = withSys.substring(baseSys.length());
            assertFalse(addedRule.isBlank());
            assertTrue(addedRule.contains("addressed_observation_id"));
            assertTrue(addedRule.contains("pinned_target"));

            String lowerRule = addedRule.toLowerCase(Locale.ROOT);
            for (PlanningCompanionId any : PlanningCompanionId.values()) {
                assertFalse(lowerRule.contains(any.id()), "Rule leaked companion id: " + any.id());
                assertFalse(addedRule.contains(any.displayName()), "Rule leaked name: " + any.displayName());
                assertFalse(addedRule.contains(any.displayNameZh()), "Rule leaked ZH name: " + any.displayNameZh());
            }
            for (String banned : LAYER3_AND_V1_BANNED_TERMS) {
                assertFalse(addedRule.contains(banned), "Rule leaked banned term: " + banned);
            }
            for (String selOnly : SELECTION_SCREEN_1A_ONLY_TERMS) {
                assertFalse(addedRule.contains(selOnly), "Rule leaked 1A-only term: " + selOnly);
            }

            JsonObject obsJson = lastUserCtx(withPayload.getAsJsonArray("messages"))
                    .getAsJsonObject("pending_observation");
            assertEquals("obs-42", obsJson.get("observation_id").getAsString());
            assertEquals("past_observation", obsJson.get("freshness").getAsString());
            assertEquals(400L, obsJson.get("observed_at_ms").getAsLong());
            for (String forbidden : List.of(
                    "target_pos_x", "target_pos_y", "target_pos_z",
                    "targetPosX", "targetPosY", "targetPosZ", "hasTargetPos", "x", "y", "z")) {
                assertFalse(obsJson.has(forbidden), "Must omit coord key: " + forbidden);
            }
            String raw = ProtocolConstants.GSON.toJson(withPayload);
            assertFalse(raw.contains("5555.5"));
            assertFalse(raw.contains("-4444.5"));
        }

        // Empty observationId and createdAtMs == 0 omit observation_id and observed_at_ms, keep freshness
        PendingCompanionObservation emptyIdObs = new PendingCompanionObservation(
                "", PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:stone", "石台", "前方", 0, 0, 0, false,
                "发现石台", "她看了一眼石台", CompanionMood.CALM, 0L, 60_000L);
        JsonObject emptyIdCtx = lastUserCtx(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("req-empty-id", "你好").withPendingObservation(emptyIdObs))
                .getAsJsonArray("messages"));
        JsonObject emptyObsJson = emptyIdCtx.getAsJsonObject("pending_observation");
        assertFalse(emptyObsJson.has("observation_id"));
        assertFalse(emptyObsJson.has("observed_at_ms"));
        assertEquals("past_observation", emptyObsJson.get("freshness").getAsString());

        // 65 KB trimming: partial trim keeps observation_id/freshness/observed_at_ms & rule; full drop restores baseSys
        int max = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES;
        PinnedCrosshairTarget pinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "create:mechanical_press", "动力冲压机", "create",
                10, 64, 20, true, 3.2d, 100L, "H".repeat(180));
        JsonObject noPendingPayload = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withPinnedTarget(pinned));
        String expectedBaseSys = noPendingPayload.getAsJsonArray("messages").get(0)
                .getAsJsonObject().get("content").getAsString();
        int noPendingBytes = utf8Bytes(noPendingPayload);
        int withPendingBytes = utf8Bytes(CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a").withPinnedTarget(pinned).withPendingObservation(pending)));

        JsonObject partial = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - withPendingBytes) + 350))
                        .withPinnedTarget(pinned).withPendingObservation(pending));
        assertTrue(utf8Bytes(partial) <= max);
        JsonObject partialObs = lastUserCtx(partial.getAsJsonArray("messages")).getAsJsonObject("pending_observation");
        assertNotNull(partialObs);
        assertFalse(partialObs.has("fact_summary"));
        assertFalse(partialObs.has("target_id"));
        assertEquals("obs-42", partialObs.get("observation_id").getAsString());
        assertEquals("past_observation", partialObs.get("freshness").getAsString());
        assertEquals(400L, partialObs.get("observed_at_ms").getAsLong());
        assertTrue(partial.getAsJsonArray("messages").get(0).getAsJsonObject()
                .get("content").getAsString().contains("addressed_observation_id"));

        JsonObject dropped = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, baseRequest("r", "a".repeat(1 + (max - noPendingBytes)))
                        .withPinnedTarget(pinned).withPendingObservation(pending));
        assertTrue(utf8Bytes(dropped) <= max);
        JsonObject droppedCtx = lastUserCtx(dropped.getAsJsonArray("messages"));
        assertFalse(droppedCtx.has("pending_observation"));
        assertEquals(180, droppedCtx.getAsJsonObject("pinned_target").get("summary_hint").getAsString().length());
        assertEquals(expectedBaseSys,
                dropped.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString(),
                "Dropping pending_observation at 65 KB must restore exact base system prompt");
    }

    @Test
    void replyParserValidatesAddressedObservationIdAndNarrationEdgeCases() {
        String apiKey = "sk-w3-recheck-pb-1";
        PendingCompanionObservation obs42 = new PendingCompanionObservation(
                "obs-42", PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:altar", "石台", "前方", 0, 0, 0, false,
                "发现石台", "她看了一眼石台", CompanionMood.CURIOUS, 100L, 180_100L);
        NativeTurnRequest withObs = baseRequest("req-ack-1", "刚才看到什么？")
                .withCompanionId("aria").withPendingObservation(obs42);

        // Matching addressed_observation_id (including trimmed 64-char ID)
        assertEquals("obs-42", parseReplyJson(withObs,
                "{\"dialogue\":\"是石台。\",\"addressed_observation_id\":\"obs-42\"}", apiKey).addressedObservationId);
        String id64 = "o".repeat(64);
        PendingCompanionObservation obs64 = new PendingCompanionObservation(
                id64, PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:altar", "石台", "前方", 0, 0, 0, false,
                "发现石台", "她看了一眼石台", CompanionMood.CURIOUS, 100L, 180_100L);
        NativeTurnRequest withObs64 = baseRequest("req-ack-64", "刚才看到什么？").withPendingObservation(obs64);
        assertEquals(id64, parseReplyJson(withObs64,
                "{\"dialogue\":\"是石台。\",\"addressed_observation_id\":\" " + id64 + " \"}", apiKey)
                .addressedObservationId);
        assertNull(parseReplyJson(withObs64,
                "{\"dialogue\":\"是石台。\",\"addressed_observation_id\":\"" + "o".repeat(65) + "\"}", apiKey)
                .addressedObservationId);

        // Mismatched, forged, empty, >64-char, non-primitive, and plain-text replies
        for (String rawAck : List.of(
                "\"obs-99\"", "\"obs-42-extra\"", "\"\"", "\"   \"",
                "\"" + "o".repeat(65) + "\"",
                "{\"id\":\"obs-42\"}", "[\"obs-42\"]", "42", "true", "false", "null")) {
            assertNull(parseReplyJson(withObs,
                    "{\"dialogue\":\"是石台。\",\"addressed_observation_id\":" + rawAck + "}", apiKey)
                    .addressedObservationId, "Must reject addressed_observation_id=" + rawAck);
        }
        assertNull(parseReplyJson(withObs, "就是前方的石台。", apiKey).addressedObservationId);

        // No pendingObservation or empty observationId on request
        NativeTurnRequest noObs = baseRequest("req-ack-none", "你好").withCompanionId("aria");
        assertNull(parseReplyJson(noObs,
                "{\"dialogue\":\"你好。\",\"addressed_observation_id\":\"obs-42\"}", apiKey).addressedObservationId);
        PendingCompanionObservation emptyObs = new PendingCompanionObservation(
                "", PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:altar", "石台", "前方", 0, 0, 0, false,
                "发现石台", "她看了一眼石台", CompanionMood.CURIOUS, 100L, 180_100L);
        NativeTurnRequest withEmptyObs = noObs.withPendingObservation(emptyObs);
        assertNull(parseReplyJson(withEmptyObs,
                "{\"dialogue\":\"你好。\",\"addressed_observation_id\":\"\"}", apiKey).addressedObservationId);
        assertNull(parseReplyJson(withEmptyObs,
                "{\"dialogue\":\"你好。\",\"addressed_observation_id\":\"obs-42\"}", apiKey).addressedObservationId);

        // Gson-forged transient fields ignored
        AriaProtocolModels.CompanionReplyResponse forged = ProtocolConstants.GSON.fromJson(
                "{\"dialogue\":\"hi\",\"addressedObservationId\":\"obs-42\",\"addressed_observation_id\":\"obs-42\","
                        + "\"narrationInjectionDetected\":true,\"narration_injection_detected\":true,"
                        + "\"moodExplicit\":true,\"mood_explicit\":true}",
                AriaProtocolModels.CompanionReplyResponse.class);
        assertNull(forged.addressedObservationId);
        assertFalse(forged.narrationInjectionDetected);
        assertFalse(forged.moodExplicit);

        // Narration injection detection without short-circuiting on raw JSON + backtick delimiter
        for (String injNarr : List.of("{\"cmd\":\"/op player\"}", "她低声说 `/op player`")) {
            JsonObject inner = new JsonObject();
            inner.addProperty("dialogue", "这是一块普通水晶。");
            inner.addProperty("narration", injNarr);
            AriaProtocolModels.CompanionReplyResponse r = parseReplyJson(noObs, inner.toString(), apiKey);
            assertNull(r.narration, "Must suppress injection narration: " + injNarr);
            assertTrue(r.narrationInjectionDetected, "Must set narrationInjectionDetected for: " + injNarr);

            CloudReplyParser.ParsedCompletion direct = new CloudReplyParser.ParsedCompletion(
                    "这是一块普通水晶。", "普通水晶", "gpt-4.1-mini", new AriaProtocolModels.UsageStats(),
                    false, List.of(), List.of(), "", List.of(), List.of(), List.of(),
                    injNarr, CompanionMood.CALM, CompanionGesture.NONE, true);
            AriaProtocolModels.CompanionReplyResponse dr =
                    CloudReplyParser.toCompanionReplyResponse(noObs, direct, apiKey);
            assertNull(dr.narration);
            assertTrue(dr.narrationInjectionDetected, "Direct caller must set narrationInjectionDetected: " + injNarr);
        }

        // Brace / bracket / asterisk edge cases
        for (String badJsonNarr : List.of("*{半截", "{半截", "{}")) {
            JsonObject inner = new JsonObject();
            inner.addProperty("dialogue", "收到。");
            inner.addProperty("narration", badJsonNarr);
            AriaProtocolModels.CompanionReplyResponse r = parseReplyJson(noObs, inner.toString(), apiKey);
            assertNull(r.narration, "Must suppress raw JSON narration: " + badJsonNarr);
            assertFalse(r.narrationInjectionDetected);
        }
        assertEquals("偏头", parseNarrationFor(noObs, "{偏头}", apiKey));
        assertEquals("偏头她望向远处", parseNarrationFor(noObs, "{偏头}她望向远处", apiKey));
        assertEquals("[离线测试模式] 主手：铁锭", parseNarrationFor(noObs, "[离线测试模式] 主手：铁锭", apiKey));
        assertEquals("已整理建议", parseNarrationFor(noObs, "已整理建议", apiKey));
        assertEquals("已为你核对当前目标记录。", parseNarrationFor(noObs, "已为你核对当前目标记录。", apiKey));

        // Pre-truncation crossover (>36 chars) & post-truncation Emberstone -> Ember…
        assertNull(parseNarrationFor(noObs, "Aria " + "静".repeat(40) + " Ember 盯着石台", apiKey),
                "Other companion past char 36 must be rejected via untruncatedNarration");
        assertNull(parseNarrationFor(noObs, "Aria " + "静".repeat(24) + " Emberstone", apiKey),
                "Emberstone truncated to Ember… must fail closed");

        NativeTurnRequest coloredLanternReq = requestWithHeldItem("§eEmber Lantern");
        assertEquals("Aria 盯着 Ember Lantern",
                parseNarrationFor(coloredLanternReq, "Aria 盯着 Ember Lantern", apiKey));
        assertNull(parseNarrationFor(coloredLanternReq, "Aria " + "静".repeat(24) + " Ember Lantern", apiKey),
                "Held Ember Lantern truncated to Ember… must fail closed");
        assertNull(parseNarrationFor(requestWithHeldItem("§eEmber"), "Aria 看着 Ember", apiKey));
        assertNull(parseNarrationFor(requestWithHeldItem("Ember 有些好奇"), "Ember 有些好奇", apiKey));

        AriaProtocolModels.CompanionReplyResponse clean = parseReplyJson(
                noObs, "{\"dialogue\":\"好的。\",\"narration\":\"Aria 有些好奇\"}", apiKey);
        assertEquals("Aria 有些好奇", clean.narration);
        assertFalse(clean.narrationInjectionDetected);
    }

    @Test
    void ambientParserFourArgAllowedNamesAndMoodExplicit() {
        String apiKey = "sk-w3-recheck-amb-pb";

        // 4-arg allowedObjectNames overload
        AmbientReactionResult okLantern = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("{\"system_notice\":\"Aria 盯着路边的 Ember Lantern。\",\"mood\":\"curious\"}"),
                "aria", apiKey, List.of("Ember Lantern"));
        assertTrue(okLantern.isOk());
        assertEquals("Aria 盯着路边的 Ember Lantern。", okLantern.systemNotice());
        assertTrue(okLantern.moodExplicit());

        AmbientReactionResult badLantern = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("{\"system_notice\":\"Ember 盯着路边的 Ember Lantern。\",\"mood\":\"happy\"}"),
                "aria", apiKey, List.of("Ember Lantern"));
        assertEquals(AmbientReactionResult.STATUS_ERROR, badLantern.status());
        assertFalse(badLantern.moodExplicit());

        assertTrue(CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("Aria 盯着路边的茉莉拉面。"), "aria", apiKey, List.of("茉莉拉面")).isOk());
        assertTrue(CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("Aria 盯着路边的 Ember Lantern。"), "aria", apiKey, List.of("§eEmber Lantern")).isOk());
        assertEquals(AmbientReactionResult.STATUS_ERROR, CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("Aria 盯着路边的 Ember。"), "aria", apiKey, List.of("§eEmber")).status());
        assertEquals(AmbientReactionResult.STATUS_ERROR, CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("Aria 盯着 Ember 艾姆柏。"), "aria", apiKey, List.of("Ember 艾姆柏")).status());
        assertEquals(AmbientReactionResult.STATUS_ERROR, CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("Ember 盯着路边的石台。"), "aria", apiKey, List.of("Ember 盯着路边的石台。")).status());
        assertEquals(AmbientReactionResult.STATUS_ERROR, CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("Aria " + "静".repeat(60) + " Emberstone"), "aria", apiKey, List.of()).status(),
                "Ambient Emberstone truncated at 72 chars to Ember… must fail closed");

        // moodExplicit() on parsed ambient results
        for (String content : List.of(
                "{\"system_notice\":\"Aria 停下脚步。\"}",
                "{\"system_notice\":\"Aria 停下脚步。\",\"mood\":\"ecstatic\"}",
                "{\"system_notice\":\"Aria 停下脚步。\",\"mood\":{\"id\":\"happy\"}}",
                "{\"system_notice\":\"Aria 停下脚步。\",\"mood\":[\"happy\"]}",
                "{\"system_notice\":\"Aria 停下脚步。\",\"mood\":123}",
                "{\"system_notice\":\"Aria 停下脚步。\",\"mood\":true}",
                "{\"system_notice\":\"Aria 停下脚步。\",\"mood\":false}",
                "Aria 停下脚步。")) {
            AmbientReactionResult res = CloudReplyParser.parseAmbientReactionResponse(
                    wrapCompletion(content), "aria", apiKey);
            assertTrue(res.isOk(), "Expected ok for: " + content);
            assertEquals(CompanionMood.CALM, res.mood());
            assertFalse(res.moodExplicit(), "Expected moodExplicit=false for: " + content);
        }

        AmbientReactionResult explicitCalm = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("{\"system_notice\":\"Aria 停下脚步。\",\"mood\":\"calm\"}"), "aria", apiKey);
        assertTrue(explicitCalm.isOk());
        assertEquals(CompanionMood.CALM, explicitCalm.mood());
        assertTrue(explicitCalm.moodExplicit());

        AmbientReactionResult explicitWorried = CloudReplyParser.parseAmbientReactionResponse(
                wrapCompletion("{\"system_notice\":\"Aria 停下脚步。\",\"mood\":\"worried\"}"), "aria", apiKey);
        assertTrue(explicitWorried.isOk());
        assertEquals(CompanionMood.WORRIED, explicitWorried.mood());
        assertTrue(explicitWorried.moodExplicit());
    }

    private static AriaProtocolModels.CompanionReplyResponse parseReplyJson(
            NativeTurnRequest req, String content, String apiKey) {
        return CloudReplyParser.toCompanionReplyResponse(
                req, CloudReplyParser.parseCompletionResponse(wrapCompletion(content), "gpt-4.1-mini", apiKey), apiKey);
    }

    private static NativeTurnRequest requestWithHeldItem(String displayName) {
        return new NativeTurnRequest(
                "req-held-item", SESSION, "看看这个", false, MainHandState.PRESENT,
                HeldItemSnapshot.of("testpack:item", displayName, 1, 0, 0, List.of(), Map.of()),
                100_000L, "minecraft:overworld", List.of()).withCompanionId("aria");
    }

    @Test
    void wave3cPromptRulesNearbyEntityHintSanitizationAndAmbientLengthHandling() throws Exception {
        CloudProviderConfig cfg = defaultConfig("gpt-6-luna");
        List<PerceivedObjectSnapshot> entities = List.of(
                entityWithHint("modx:e1", "左前方约 6 格，灰毛"),
                entityWithHint("modx:e2", "§a右前方\n  约 8 格\u0007§"),
                entityWithHint("modx:e3", "H".repeat(140)),
                entityWithHint("modx:e4", "   "),
                entityWithHint("modx:e5", "§"));

        NativeTurnRequest plainReq = baseRequest("req-w3c-hint", "那是什么？").withNearbyEntitiesInView(entities);
        JsonObject plainPayload = CloudPromptAssembler.buildTurnRequestPayload(cfg, plainReq);
        JsonArray nearby = lastUserCtx(plainPayload.getAsJsonArray("messages")).getAsJsonArray("nearby_entities_in_view");
        assertEquals(5, nearby.size());
        assertEquals("左前方约 6 格，灰毛", nearby.get(0).getAsJsonObject().get("hint").getAsString());
        assertEquals("右前方 约 8 格", nearby.get(1).getAsJsonObject().get("hint").getAsString());
        assertEquals(96, nearby.get(2).getAsJsonObject().get("hint").getAsString().length());
        assertFalse(nearby.get(3).getAsJsonObject().has("hint"), "Blank hint must be omitted");
        assertFalse(nearby.get(4).getAsJsonObject().has("hint"), "Lone section-sign hint must be omitted");

        String plainSys = plainPayload.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        for (String clause : List.of(
                "静默背景",
                "绝不在问身份、位置、闲聊或跟随/停留等无关回合硬扯手持物品或耐久",
                "当前所在：…",
                "item_immune_to_fire_and_lava",
                "篇幅自然适配",
                "禁自称AI、助手、“冒险伙伴”或“冒险旅伴”",
                "绝不当作已锁定的pinned_target")) {
            assertTrue(plainSys.contains(clause), "Plain ordinary prompt missing clause: " + clause);
        }
        assertFalse(plainSys.contains("query_recipe"));

        for (boolean extAvail : new boolean[] {false, true}) {
            String toolSys = CloudPromptAssembler.buildTurnRequestPayload(
                            cfg, plainReq.withToolContext(TurnToolContext.initial(true, extAvail)))
                    .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            assertTrue(toolSys.contains("可用其 item_id 作为 item 参数调用 query_recipe"));
            assertTrue(toolSys.contains("本轮若已检索外部资料则勿输出 action"));
        }

        String planSys = CloudPromptAssembler.buildTurnRequestPayload(
                        cfg, plainReq.withPlanningContext(samplePlanningBundle("lyra")))
                .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        assertTrue(planSys.contains("拓展视野、记录地形"));
        assertTrue(planSys.contains("勿输出action字段"));
        assertFalse(planSys.contains("\"action\":\"NONE|FOLLOW|STAY\""));

        // Ambient finish_reason="length" with null, blank, or truncated plain-text returns error() over loopback HTTP.
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-w3c-amb-len", baseUrl);
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(() -> cfg, store);
        providersToClose.add(provider);
        AmbientReactionRequest ambReq = new AmbientReactionRequest(
                SESSION, "aria", CompanionMood.CALM, PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "前方有石碑", "石碑", "前方", "minecraft:overworld", "day", 1.0d, List.of());
        for (String contentJson : List.of("null", "\"   \"", "\"Aria 抬头望向\"")) {
            nextResponseBody.set("{\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                    + contentJson + "},\"finish_reason\":\"length\"}]}");
            AmbientReactionResult res = provider.generateAmbientReaction(ambReq, CancellationToken.NONE)
                    .get(5, TimeUnit.SECONDS);
            assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(), "content=" + contentJson);
        }
    }

    private static PerceivedObjectSnapshot entityWithHint(String registryId, String hint) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY, registryId, "modx", "生物", "",
                ModOwnershipResolution.unknown("test"), List.of(), 0, 0, 0, List.of(), Map.of(),
                "", hint, 20.0, 20.0, PerceivedObjectSnapshot.AGGRESSION_PASSIVE,
                EvidenceStatus.UNKNOWN, null, List.of());
    }

    private static String parseNarrationFor(NativeTurnRequest req, String narration, String apiKey) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", "看起来挺特别的。");
        inner.addProperty("narration", narration);
        return CloudReplyParser.toCompanionReplyResponse(
                req,
                CloudReplyParser.parseCompletionResponse(wrapCompletion(inner.toString()), "gpt-4.1-mini", apiKey),
                apiKey).narration;
    }

    private CloudProviderConfig defaultConfig(String modelId) {
        return new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE,
                "http://127.0.0.1:" + serverPort + "/v1",
                modelId,
                5_000,
                512);
    }

    private static AmbientReactionRequest worstCaseAmbient(String companionId, String filler) {
        return new AmbientReactionRequest(
                SESSION,
                companionId,
                CompanionMood.SURPRISED,
                filler.repeat(64),
                filler.repeat(320),
                filler.repeat(96),
                filler.repeat(48),
                filler.repeat(96),
                filler.repeat(32),
                0.88d,
                List.of(filler.repeat(96), filler.repeat(96), filler.repeat(96), filler.repeat(96)),
                "secretmod:hidden_target_id",
                12345.5d,
                67.25d,
                -89012.75d,
                true);
    }

    private static void assertStrictAlternation(JsonArray messages) {
        assertTrue(messages.size() >= 2 && messages.size() % 2 == 0,
                "Expected [system, (user, assistant)*, user], got size " + messages.size());
        assertEquals("system", messages.get(0).getAsJsonObject().get("role").getAsString());
        for (int i = 1; i < messages.size(); i++) {
            String expected = (i % 2 == 1) ? "user" : "assistant";
            assertEquals(expected, messages.get(i).getAsJsonObject().get("role").getAsString(),
                    "Role mismatch at messages[" + i + "]");
        }
        String lastContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        assertTrue(JsonParser.parseString(lastContent).isJsonObject(), "Final user message must remain valid JSON");
    }

    private static JsonObject lastUserCtx(JsonArray messages) {
        return JsonParser.parseString(
                        messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
    }

    private static List<String> toStringList(JsonArray array) {
        assertNotNull(array);
        List<String> out = new ArrayList<>(array.size());
        for (int i = 0; i < array.size(); i++) {
            out.add(array.get(i).getAsString());
        }
        return out;
    }

    private static int utf8Bytes(JsonObject root) {
        return ProtocolConstants.GSON.toJson(root).getBytes(StandardCharsets.UTF_8).length;
    }

    private static void assertNoUnpairedSurrogates(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                assertTrue(i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1)),
                        "Lone high surrogate at index " + i + " in: " + text);
                i++;
            } else {
                assertFalse(Character.isLowSurrogate(ch), "Lone low surrogate at index " + i + " in: " + text);
            }
        }
    }

    private static PerceivedObjectSnapshot sampleEntity(String registryId, String displayName) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                registryId,
                "modx",
                displayName,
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
                List.of());
    }

    private static PlanningTurnBundle samplePlanningBundle(String companionId) {
        PlanningEvidenceItem ev = new PlanningEvidenceItem(
                "ev-plan-01", "carried_inventory", EvidenceStatus.VERIFIED_CURRENT,
                10_000L, 0L, "inventory_awareness", "主手指南针 1 个", false, "", Map.of());
        return new PlanningTurnBundle(
                true,
                companionId,
                "OPEN_ADVENTURE_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(ev),
                List.of("ev-plan-01"),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty(companionId),
                "先确认周围地形",
                List.of(),
                "先确认周围地形与补给。",
                "先看地形",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);
    }

    private static String wrapCompletion(String content) {
        JsonObject root = new JsonObject();
        root.addProperty("id", "chatcmpl-w3-test");
        root.addProperty("model", "gpt-4.1-mini");
        JsonArray choices = new JsonArray();
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", content);
        choice.add("message", msg);
        choice.addProperty("finish_reason", "stop");
        choices.add(choice);
        root.add("choices", choices);
        return ProtocolConstants.GSON.toJson(root);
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
