package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.protocol.*;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.runtime.PlanningOutputVerifier;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Wave 7 BE core tests: native OpenAI tool calling, HTTP 400 fallback, security gates,
 * main-hand ownership/swap, reasoning budget & finish_reason=length recovery, dangling
 * lookup-promise guard, live onTurnStatus, external attribution, ObjectAdvice, and verifier.
 */
class Wave7AgentCoreTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-w7-1", "save-w7-1", "11111111-2222-3333-4444-555555555555");
    private static final String API_KEY = "sk-w7-test-secret-99887766";

    @FunctionalInterface
    private interface Handler {
        void handle(HttpExchange exchange, String rawBody) throws IOException;
    }

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<Handler> handlerRef = new AtomicReference<>();
    private final List<String> capturedBodies = Collections.synchronizedList(new ArrayList<>());
    private final List<OpenAiCompatibleCloudProvider> providers = new ArrayList<>();
    private final List<JavaTurnRuntime> runtimes = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        capturedBodies.clear();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w7-core-http");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBodies.add(body);
            Handler h = handlerRef.get();
            if (h != null) {
                h.handle(ex, body);
            } else {
                sendJson(ex, 500, "{\"error\":{\"message\":\"no handler\"}}");
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void tearDown() {
        for (JavaTurnRuntime rt : runtimes) {
            rt.shutdown();
        }
        runtimes.clear();
        for (OpenAiCompatibleCloudProvider p : providers) {
            p.shutdown();
        }
        providers.clear();
        if (server != null) {
            server.stop(0);
        }
    }

    private OpenAiCompatibleCloudProvider newProvider(CloudProviderPreset preset, String model, int maxTokens) {
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(API_KEY, baseUrl);
        CloudProviderConfig cfg = new CloudProviderConfig(preset, baseUrl, model, 10_000, maxTokens);
        OpenAiCompatibleCloudProvider p = new OpenAiCompatibleCloudProvider(() -> cfg, store);
        providers.add(p);
        return p;
    }

    private JavaTurnRuntime newRuntime(OpenAiCompatibleCloudProvider provider, PlanningToolExecutorPort executor) {
        JavaTurnRuntime rt = JavaTurnRuntime.forLiveCloud(provider, 10_000L);
        if (executor != null) {
            rt.setPlanningToolExecutor(executor);
        }
        runtimes.add(rt);
        return rt;
    }

    private static NativeTurnRequest req(String id, String message, HeldItemSnapshot hand) {
        return new NativeTurnRequest(id, SESSION, message, false, hand, 100_000L, "minecraft:overworld", List.of());
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String textCompletion(String content, String finishReason) {
        return "{\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                + ProtocolConstants.GSON.toJson(content) + "},\"finish_reason\":\"" + finishReason + "\"}],"
                + "\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":20,\"total_tokens\":120}}";
    }

    private static PlanningTurnBundle samplePlanning(String groundedReply) {
        return new PlanningTurnBundle(
                true, "aria", "OPEN_ADVENTURE_PLANNING", PlanningGoalAction.PROPOSE_ONLY, null, false,
                List.of(), List.of(), List.of(),
                List.of(new PlannedRouteCandidate(
                        "craft-table", 1, "先做工作台", "survival", "方便合成基础工具", "低风险",
                        List.of("minecraft:crafting_table"), List.of(), List.of(),
                        "先砍三块原木并合成工作台。", RouteFeasibilityState.craftableVerified(false), List.of(), 5, true, "")),
                List.of(), PlayerPreferenceProfile.empty("aria"),
                "先砍三块原木并合成工作台。", List.of(), groundedReply, "先做工作台",
                PlanningQueryBudget.empty(), 1, List.of(), null);
    }

    private static PlanningToolExecutorPort stubExecutor(
            PlanningToolExecutorPort.PlanningLoopConfig cfg,
            boolean externalAvailable,
            String modpackBrief,
            java.util.function.Function<PlanningToolRequest, PlanningToolResult> fn) {
        return new PlanningToolExecutorPort() {
            @Override public PlanningLoopConfig loopConfig() { return cfg; }
            @Override public List<String> availableToolNames() {
                return PlanningToolRegistry.availableToolNames(externalAvailable);
            }
            @Override public boolean isExternalRetrievalAvailable() { return externalAvailable; }
            @Override public String compactModpackBrief() { return modpackBrief; }
            @Override public PlanningToolResult executeTool(
                    PlanningToolRequest request, ExecutionContext context, CancellationToken token) {
                return fn.apply(request);
            }
        };
    }

    @Test
    void nativeParallelSixToolCallsReplayOneToOneWithNullContentAndFinalRoundToolChoiceNone() throws Exception {
        // maxModelRounds = 2 so round 2 is automatically finalRound = true.
        var loopCfg = new PlanningToolExecutorPort.PlanningLoopConfig(2, 16, 4, 48, 65_536);
        List<String> executedIds = new CopyOnWriteArrayList<>();
        PlanningToolExecutorPort executor = stubExecutor(
                loopCfg, false, "Pack: DemoPack 1.0 (42 mods)",
                tr -> {
                    executedIds.add(tr.callId());
                    return new PlanningToolResult(
                            tr.callId(), tr.toolName(), true, false, "OK",
                            "short-" + tr.callId(), List.of(), List.of(), List.of(),
                            "line1: " + tr.arg("path") + "\nline2: tags=" + tr.arg("query"), true);
                });

        AtomicInteger round = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            if (round.incrementAndGet() == 1) {
                JsonArray calls = new JsonArray();
                for (int i = 1; i <= 6; i++) {
                    JsonObject c = new JsonObject();
                    c.addProperty("id", i == 6 ? "" : "call_breed_" + i);
                    c.addProperty("type", "function");
                    JsonObject fn = new JsonObject();
                    fn.addProperty("name", "read_mod_data");
                    fn.addProperty("arguments", "{\"mod_id\":\"dragons\",\"path\":\"data/dragons/b" + i
                            + ".json\",\"query\":[\"a\",\"b\"],\"offset\":" + i + "}");
                    c.add("function", fn);
                    calls.add(c);
                }
                sendJson(ex, 200, "{\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,"
                        + "\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":" + calls + "},"
                        + "\"finish_reason\":\"tool_calls\"}]}");
            } else {
                sendJson(ex, 200, textCompletion("六种品种各有差异，已按本地数据整理。", "stop"));
            }
        });

        List<String> statuses = new CopyOnWriteArrayList<>();
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "gpt-6-luna", 8_192), executor);
        rt.setUiCallback(new RecordingStatusCallback(statuses));

        var reply = rt.submitTurn(req("req-par-6", "比较一下六种龙", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("六种品种各有差异，已按本地数据整理。", reply.dialogue);
        assertEquals(6, executedIds.size());
        assertEquals("call_1", executedIds.get(5), "Blank call id must be synthesized as call_1");
        assertEquals(2, capturedBodies.size());

        // Round 1: tools + tool_choice=auto + modpack_overview
        JsonObject r1 = JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject();
        assertEquals("auto", r1.get("tool_choice").getAsString());
        assertEquals(20, r1.getAsJsonArray("tools").size());
        JsonObject r1User = JsonParser.parseString(
                r1.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
        assertEquals("Pack: DemoPack 1.0 (42 mods)", r1User.get("modpack_overview").getAsString());

        // Round 2 (finalRound with prior native rounds): tools + tool_choice="none", assistant(content:null, tool_calls) + 6 tool msgs
        String r2Raw = capturedBodies.get(1);
        JsonObject r2 = JsonParser.parseString(r2Raw).getAsJsonObject();
        assertEquals("none", r2.get("tool_choice").getAsString());
        assertTrue(r2.has("tools"));
        JsonArray r2Msgs = r2.getAsJsonArray("messages");
        assertEquals(9, r2Msgs.size(), "system + user + assistant(tool_calls) + 6 role:tool");
        assertTrue(r2Msgs.get(0).getAsJsonObject().get("content").getAsString()
                .contains(CloudPromptAssembler.FINAL_ROUND_SYNTHESIS_INSTRUCTION));

        // Native round payloads must NOT be duplicated in userContext.tool_context
        JsonObject r2User = JsonParser.parseString(r2Msgs.get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        assertFalse(r2User.has("tool_context"), "Native round must not be duplicated into userContext.tool_context");

        JsonObject assistantMsg = r2Msgs.get(2).getAsJsonObject();
        assertEquals("assistant", assistantMsg.get("role").getAsString());
        assertTrue(assistantMsg.has("content") && assistantMsg.get("content").isJsonNull(),
                "Wire JSON must preserve content:null on assistant(tool_calls)");
        JsonArray replayedCalls = assistantMsg.getAsJsonArray("tool_calls");
        assertEquals(6, replayedCalls.size());
        for (int i = 0; i < 6; i++) {
            String expectedId = i == 5 ? "call_1" : "call_breed_" + (i + 1);
            assertEquals(expectedId, replayedCalls.get(i).getAsJsonObject().get("id").getAsString());
            JsonObject toolMsg = r2Msgs.get(3 + i).getAsJsonObject();
            assertEquals("tool", toolMsg.get("role").getAsString());
            assertEquals(expectedId, toolMsg.get("tool_call_id").getAsString());
            String content = toolMsg.get("content").getAsString();
            assertTrue(content.contains("status_code=OK"));
            assertTrue(content.contains("line1: data/dragons/b" + (i + 1) + ".json\nline2: tags=a,b"));
        }

        // Live onTurnStatus emitted for tool batch and synthesis
        assertEquals(List.of("正在查看模组数据…", "正在整理回答…"), statuses);

        // Plain turn (no toolContext, not planning) and finalRound with empty rounds omit tools/tool_choice
        CloudProviderConfig cfg = CloudProviderConfig.defaults();
        JsonObject plain = CloudPromptAssembler.buildTurnRequestPayload(cfg, req("p", "你好", HeldItemSnapshot.emptyHand()));
        assertFalse(plain.has("tools"));
        assertFalse(plain.has("tool_choice"));
        JsonObject emptyFinal = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("pf", "你好", HeldItemSnapshot.emptyHand())
                        .withToolContext(TurnToolContext.initial(true, false).withFinalRound(true)));
        assertFalse(emptyFinal.has("tools"));
        assertFalse(emptyFinal.has("tool_choice"));
    }

    @Test
    void nativeRoundEmitsSyntheticSkippedResultAndTrimsAtomicallyAtByteCap() {
        CloudProviderConfig cfg = CloudProviderConfig.defaults();
        PlanningToolRequest r1a = new PlanningToolRequest("call_old_1", "read_mod_data", Map.of("mod_id", "m"), "");
        PlanningToolRequest r1b = new PlanningToolRequest("call_old_2", "read_mod_data", Map.of("mod_id", "m"), "");
        // Only r1a has a result; r1b is missing and must get a synthetic SKIPPED role:tool message.
        PlanningToolResult res1a = new PlanningToolResult(
                "call_old_1", "read_mod_data", true, false, "OK", "ok",
                List.of(), List.of(), List.of(), "OLD_" + "甲".repeat(3_000), false);
        TurnToolContext.ToolRound round1 = new TurnToolContext.ToolRound("", List.of(r1a, r1b), List.of(res1a), true);

        JsonObject parityPayload = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("parity", "查", HeldItemSnapshot.emptyHand())
                        .withToolContext(TurnToolContext.initial(true, false).withAppendedRound(round1)));
        JsonArray parityMsgs = parityPayload.getAsJsonArray("messages");
        assertEquals(5, parityMsgs.size());
        assertEquals("call_old_2", parityMsgs.get(4).getAsJsonObject().get("tool_call_id").getAsString());
        assertTrue(parityMsgs.get(4).getAsJsonObject().get("content").getAsString().contains("SKIPPED"));

        // Add round 2, conversation history, and modpack_overview to verify shrink-before-drop and
        // native-round trimming before stripping history/perception fields.
        PlanningToolRequest r2a = new PlanningToolRequest("call_new_1", "read_mod_data", Map.of("mod_id", "m"), "");
        PlanningToolResult res2a = new PlanningToolResult(
                "call_new_1", "read_mod_data", true, false, "OK", "ok",
                List.of(), List.of(), List.of(), "NEW_" + "乙".repeat(7_500), false);
        TurnToolContext.ToolRound round2 = new TurnToolContext.ToolRound("", List.of(r2a), List.of(res2a), true);
        List<ConversationHistoryEntry> history = List.of(
                ConversationHistoryEntry.user("Player", "上一轮问题", 1_000L),
                ConversationHistoryEntry.assistant("Aria", "上一轮回答", null, 2_000L));
        TurnToolContext ctx = TurnToolContext.initial(true, false)
                .withModpackBrief("Pack: KeepMe")
                .withAppendedRound(round1)
                .withAppendedRound(round2)
                .withFinalRound(true);
        int baseBytes = CloudPromptAssembler.CONTEXT_GSON.toJson(
                CloudPromptAssembler.buildTurnRequestPayload(
                        cfg, req("trim-base", "a", HeldItemSnapshot.emptyHand())
                                .withConversationHistory(history)
                                .withToolContext(TurnToolContext.initial(true, false).withModpackBrief("Pack: KeepMe"))))
                .getBytes(StandardCharsets.UTF_8).length;

        // 1) ~15 KB headroom: both rounds stay, shrunk to 2,000 chars; history and modpack_overview stay.
        int pad2000 = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES - baseBytes - 15_000;
        JsonObject shrunk2000 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("trim-2k", "a".repeat(pad2000), HeldItemSnapshot.emptyHand())
                        .withConversationHistory(history).withToolContext(ctx));
        assertTrue(CloudPromptAssembler.CONTEXT_GSON.toJson(shrunk2000).getBytes(StandardCharsets.UTF_8).length
                <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
        JsonArray m2k = shrunk2000.getAsJsonArray("messages");
        assertEquals(9, m2k.size(), "system + 2 history + user + r1(asst+2 tool) + r2(asst+1 tool)");
        int r2Len2k = m2k.get(8).getAsJsonObject().get("content").getAsString().length();
        assertTrue(r2Len2k > 1_000 && r2Len2k < 2_100, "Expected 2,000-char cap, got " + r2Len2k);
        JsonObject u2k = JsonParser.parseString(m2k.get(3).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
        assertEquals("Pack: KeepMe", u2k.get("modpack_overview").getAsString());
        assertFalse(u2k.has("tool_context"), "No round dropped -> no trim note");

        // 2) ~8 KB headroom: both rounds still stay, shrunk to 600 chars (not dropped!).
        int pad600 = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES - baseBytes - 8_000;
        JsonObject shrunk600 = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("trim-600", "a".repeat(pad600), HeldItemSnapshot.emptyHand())
                        .withConversationHistory(history).withToolContext(ctx));
        assertTrue(CloudPromptAssembler.CONTEXT_GSON.toJson(shrunk600).getBytes(StandardCharsets.UTF_8).length
                <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
        JsonArray m600 = shrunk600.getAsJsonArray("messages");
        assertEquals(9, m600.size(), "Both rounds and history must survive via 600-char shrink");
        assertTrue(m600.get(5).getAsJsonObject().get("content").getAsString().length() < 700);
        assertTrue(m600.get(8).getAsJsonObject().get("content").getAsString().length() < 700);
        assertFalse(shrunk600.toString().contains("tool_context_trimmed_oldest_first"));

        // 3) ~3.2 KB headroom: even at 600 chars both cannot fit -> round1 dropped atomically with trim note.
        int padDrop = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES - baseBytes - 3_200;
        JsonObject trimmed = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("trim", "a".repeat(padDrop), HeldItemSnapshot.emptyHand())
                        .withConversationHistory(history).withToolContext(ctx));
        int trimmedBytes = CloudPromptAssembler.CONTEXT_GSON.toJson(trimmed).getBytes(StandardCharsets.UTF_8).length;
        assertTrue(trimmedBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
        JsonArray tMsgs = trimmed.getAsJsonArray("messages");
        assertEquals(6, tMsgs.size(), "system + 2 history + user + round2 assistant + round2 tool");
        assertEquals("call_new_1", tMsgs.get(5).getAsJsonObject().get("tool_call_id").getAsString());
        assertFalse(trimmed.toString().contains("call_old_1"));
        assertFalse(trimmed.toString().contains("call_old_2"));
        assertTrue(tMsgs.get(5).getAsJsonObject().get("content").getAsString().length() < 700);
        assertEquals("none", trimmed.get("tool_choice").getAsString());
        JsonObject tUser = JsonParser.parseString(tMsgs.get(3).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
        assertEquals("Pack: KeepMe", tUser.get("modpack_overview").getAsString());
        assertTrue(tUser.getAsJsonObject("tool_context").getAsJsonArray("guard_notes").toString()
                .contains("tool_context_trimmed_oldest_first"));

        // 4) ~1 KB headroom with continuationHint: all native rounds cleared -> hint merges into userContext (no user,user).
        int padClear = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES - baseBytes - 1_000;
        JsonObject cleared = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("trim-clear", "a".repeat(padClear), HeldItemSnapshot.emptyHand())
                        .withConversationHistory(history)
                        .withToolContext(ctx.withContinuationHint("请直接简短回答。")));
        assertFalse(cleared.has("tools"));
        assertFalse(cleared.has("tool_choice"));
        JsonArray cMsgs = cleared.getAsJsonArray("messages");
        assertNoConsecutiveUserMessages(cMsgs);
        JsonObject cUser = JsonParser.parseString(
                cMsgs.get(cMsgs.size() - 1).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
        assertEquals("请直接简短回答。", cUser.get("continuation_hint").getAsString());
        assertTrue(cUser.getAsJsonObject("tool_context").getAsJsonArray("guard_notes").toString()
                .contains("tool_context_trimmed_oldest_first"));
    }

    @Test
    void http400UnsupportedToolsFallsBackToJsonToolRequestsAndCachesCapability() throws Exception {
        handlerRef.set((ex, body) -> {
            JsonObject parsed = JsonParser.parseString(body).getAsJsonObject();
            if (parsed.has("tools")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"tools\",\"message\":\"This model does not support tools.\"}}");
            } else {
                sendJson(ex, 200, textCompletion("{\"tool_requests\":[{\"call_id\":\"t1\",\"tool_name\":\"inspect_held_item\",\"arguments\":{}}]}", "stop"));
            }
        });

        OpenAiCompatibleCloudProvider provider =
                newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "no-tools-model", 4_096);
        NativeTurnRequest toolReq = req("req-fb-1", "这是什么", HeldItemSnapshot.emptyHand())
                .withToolContext(TurnToolContext.initial(true, false));

        var reply1 = provider.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(2, capturedBodies.size());
        assertEquals(1, reply1.usage.retryCount);
        assertNotNull(reply1.requestedPlanningTools);
        assertEquals("inspect_held_item", reply1.requestedPlanningTools.getFirst().toolName());
        assertFalse(reply1.nativeToolCalls);

        JsonObject retryReq = JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject();
        assertFalse(retryReq.has("tools"));
        assertFalse(retryReq.has("tool_choice"));
        String retrySys = retryReq.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        assertTrue(retrySys.contains(PlanningToolRegistry.buildCompactPromptSchema(false)));
        assertTrue(retrySys.contains("{\"tool_requests\":[{\"call_id\":\"t1\",\"tool_name\":\"...\",\"arguments\":{...}}]}"));

        // Second call hits cached nativeToolsSupported=false directly (1 HTTP call, no tools).
        capturedBodies.clear();
        provider.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(1, capturedBodies.size());
        assertFalse(JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().has("tools"));

        // A 400 mentioning tools on a request that did NOT send tools must NOT retry.
        capturedBodies.clear();
        handlerRef.set((ex, body) ->
                sendJson(ex, 400, "{\"error\":{\"param\":\"tools\",\"message\":\"unsupported tools\"}}"));
        OpenAiCompatibleCloudProvider plainProvider =
                newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "plain-400", 4_096);
        assertThrows(ExecutionException.class, () ->
                plainProvider.generateReply(req("req-no-tools", "你好", HeldItemSnapshot.emptyHand()), CancellationToken.NONE)
                        .get(5, TimeUnit.SECONDS));
        assertEquals(1, capturedBodies.size());
    }

    @Test
    void securityRejectsUnregisteredToolIgnoresNativeWhenDisabledAndBlocksUntrustedLocalDataActions() throws Exception {
        // 1) allowNativeToolCalls == false ignores message.tool_calls (and blocks movement + memory_updates).
        String withToolCalls = """
                {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                  "role":"assistant",
                  "content":"{\\"dialogue\\":\\"好。\\",\\"action\\":\\"STAY\\",\\"memory_updates\\":[{\\"op\\":\\"add_plan\\",\\"summary\\":\\"明天挖矿\\"}]}",
                  "tool_calls":[{"id":"call_x","type":"function","function":{"name":"inspect_held_item","arguments":"{}"}}]
                }}]}
                """;
        var disabled = CloudReplyParser.parseCompletionResponse(withToolCalls, "m", API_KEY, "在这儿等我", true);
        assertTrue(disabled.toolRequests.isEmpty());
        assertFalse(disabled.nativeToolCalls);
        assertEquals(AllowedActionType.NONE, disabled.authorizedAction);
        assertTrue(disabled.memoryUpdates.isEmpty());

        var enabled = CloudReplyParser.parseCompletionResponse(withToolCalls, "m", API_KEY, "在这儿等我", true, true);
        assertEquals(1, enabled.toolRequests.size());
        assertTrue(enabled.nativeToolCalls);
        assertEquals(AllowedActionType.NONE, enabled.authorizedAction);
        assertTrue(enabled.memoryUpdates.isEmpty());
        var mapped = CloudReplyParser.toCompanionReplyResponse(
                req("sec-1", "在这儿等我", HeldItemSnapshot.emptyHand()), enabled, API_KEY);
        assertTrue(mapped.rejectedStructuredAction, "STAY paired with message.tool_calls must be rejected");
        assertNull(mapped.memoryUpdates);

        // 2) Unregistered native tool name rejected deterministically with UNKNOWN_TOOL and replayed 1:1.
        DefaultPlanningToolExecutor realExecutor = new DefaultPlanningToolExecutor(
                null, null, null, null, null, ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults());
        AtomicInteger round = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            if (round.incrementAndGet() == 1) {
                sendJson(ex, 200, """
                        {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                          "role":"assistant","content":null,
                          "tool_calls":[{"id":"call_shell_1","type":"function","function":{"name":"shell","arguments":"{\\"cmd\\":\\"ls\\"}"}}]
                        }}]}
                        """);
            } else {
                sendJson(ex, 200, textCompletion("我不能运行那个工具。", "stop"));
            }
        });
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), realExecutor);
        var reply = rt.submitTurn(req("sec-shell", "帮我看看", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("我不能运行那个工具。", reply.dialogue);
        JsonArray r2Msgs = JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().getAsJsonArray("messages");
        JsonObject toolMsg = r2Msgs.get(3).getAsJsonObject();
        assertEquals("call_shell_1", toolMsg.get("tool_call_id").getAsString());
        assertTrue(toolMsg.get("content").getAsString().contains("UNKNOWN_TOOL"));

        // 3) mod_data, mod_behavior, and public_guide all block FOLLOW/STAY and memory_updates.
        String stayAndMem = """
                {"model":"m","choices":[{"index":0,"finish_reason":"stop","message":{
                  "role":"assistant",
                  "content":"{\\"dialogue\\":\\"好，我在这儿等你。\\",\\"action\\":\\"STAY\\",\\"memory_updates\\":[{\\"op\\":\\"add_plan\\",\\"summary\\":\\"去探险\\"}]}"
                }}]}
                """;
        for (String kind : List.of("public_guide", "mod_data", "mod_behavior")) {
            PlanningEvidenceItem ev = new PlanningEvidenceItem(
                    "ev-" + kind, kind, EvidenceStatus.INCOMPLETE, null, null, "local", "data", true, "", Map.of());
            TurnToolContext ctx = TurnToolContext.initial(true, false)
                    .withRoundResults(List.of(ev), List.of(), List.of(), 1, 0, List.of());
            assertTrue(ctx.hasUntrustedLocalData(), kind);
            NativeTurnRequest stayReq = req("sec-" + kind, "在这儿等我", HeldItemSnapshot.emptyHand()).withToolContext(ctx);
            var parsed = CloudReplyParser.parseCompletionResponse(stayAndMem, "m", API_KEY, stayReq.playerMessage(), true);
            var res = CloudReplyParser.toCompanionReplyResponse(stayReq, parsed, API_KEY);
            assertEquals("NONE", res.action.type, kind + " must block STAY");
            assertNull(res.memoryUpdates, kind + " must block memory_updates");
        }
    }

    @Test
    void mainHandOwnershipAndSwapTrackingAcrossBreadWolfArmorAndEmpty() throws Exception {
        handlerRef.set((ex, body) -> sendJson(ex, 200, textCompletion("看到了。", "stop")));
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), null);

        InstalledModMetadata wolfMod = InstalledModMetadata.minimal("wolfpack", "Wolf Pack", "1.0", "1.21.1", "neoforge", true);
        HeldItemSnapshot bread = HeldItemSnapshot.of("minecraft:bread", "面包", 3, 0, 0, List.of(), Map.of());
        HeldItemSnapshot armor = HeldItemSnapshot.of("wolfpack:wolf_armor", "狼铠", 1, 0, 64, List.of(), Map.of());
        PerceivedObjectSnapshot armorPerc = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM, "wolfpack:wolf_armor", "wolfpack", "狼铠", "",
                ModOwnershipResolution.confirmed(wolfMod, "test"), List.of(), 1, 0, 64,
                List.of(), Map.of(), "", "", null, null, "", EvidenceStatus.VERIFIED_CURRENT, 1, List.of());
        TurnGameContextCapture armorCtx = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.of(armor, "minecraft:overworld", 200_000L))
                .withPerceptions(armorPerc, null, "minecraft:plains");

        rt.submitTurn(req("sw-1", "这是啥", bread)).future().get(5, TimeUnit.SECONDS);
        rt.submitTurn(req("sw-2", "现在呢", armor).withGameContext(armorCtx)).future().get(5, TimeUnit.SECONDS);
        rt.submitTurn(req("sw-3", "现在空了吗", HeldItemSnapshot.emptyHand())).future().get(5, TimeUnit.SECONDS);
        rt.submitTurn(req("sw-4", "还是空吗", HeldItemSnapshot.emptyHand())).future().get(5, TimeUnit.SECONDS);

        JsonObject h1 = userCtx(capturedBodies.get(0)).getAsJsonObject("main_hand_item");
        assertFalse(h1.has("main_hand_changed_from"));

        JsonObject h2 = userCtx(capturedBodies.get(1)).getAsJsonObject("main_hand_item");
        assertEquals("wolfpack", h2.get("mod_id").getAsString());
        assertEquals("Wolf Pack", h2.get("mod_name").getAsString());
        assertEquals("minecraft:bread", h2.get("main_hand_changed_from").getAsString());

        JsonObject h3 = userCtx(capturedBodies.get(2)).getAsJsonObject("main_hand_item");
        assertEquals("wolfpack:wolf_armor", h3.get("main_hand_changed_from").getAsString());

        JsonObject h4 = userCtx(capturedBodies.get(3)).getAsJsonObject("main_hand_item");
        assertFalse(h4.has("main_hand_changed_from"), "Unchanged empty hand must not emit main_hand_changed_from");
    }

    @Test
    void reasoningEffortScalingAndSingleShotFinishReasonLengthRecovery() throws Exception {
        // 1) Scaling + cap
        NativeTurnRequest planReq = req("re-p", "接下来做什么", HeldItemSnapshot.emptyHand())
                .withPlanningContext(samplePlanning("本地回退规划。"));
        CloudProviderConfig lowCfg = new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl, "gpt-6-luna", 5_000, 2_048);
        CloudProviderConfig highCfg = new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl, "gpt-6-luna", 5_000, 2_049);
        assertEquals("low", CloudPromptAssembler.buildTurnRequestPayload(lowCfg, planReq).get("reasoning_effort").getAsString());
        assertEquals("medium", CloudPromptAssembler.buildTurnRequestPayload(highCfg, planReq).get("reasoning_effort").getAsString());
        assertEquals("none", CloudPromptAssembler.buildTurnRequestPayload(
                highCfg, planReq.withToolContext(TurnToolContext.initial(true, false).withReasoningEffortCap("none")))
                .get("reasoning_effort").getAsString());

        // 2) 1-shot recovery succeeds on empty finish_reason=length (ordinary -> effortCap="none")
        AtomicInteger calls = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            if (calls.incrementAndGet() == 1) {
                sendJson(ex, 200, textCompletion("", "length"));
            } else {
                sendJson(ex, 200, textCompletion("简明回答：用三个铁锭和两根木棍。", "stop"));
            }
        });
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 8_192), null);
        var ok = rt.submitTurn(req("len-ok", "铁镐怎么做", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("简明回答：用三个铁锭和两根木棍。", ok.dialogue);
        assertEquals(2, calls.get());
        JsonObject recReq = JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject();
        assertEquals("none", recReq.get("reasoning_effort").getAsString());
        assertFalse(recReq.has("tools"));
        assertNoConsecutiveUserMessages(recReq.getAsJsonArray("messages"));
        assertTrue(userCtx(capturedBodies.get(1)).get("continuation_hint").getAsString().contains("长度上限"));

        // 3) No 2nd recovery: two consecutive empty finish_reason=length with zero evidence fails cleanly with 2 calls
        calls.set(0);
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            calls.incrementAndGet();
            sendJson(ex, 200, textCompletion("", "length"));
        });
        ExecutionException lenEx = assertThrows(ExecutionException.class, () ->
                rt.submitTurn(req("len-fail", "你好", HeldItemSnapshot.emptyHand())).future().get(5, TimeUnit.SECONDS));
        assertTrue(CloudReplyParser.isFinishReasonLengthError(lenEx));
        assertEquals(2, calls.get(), "Must attempt at most 1 length recovery (2 total calls)");

        // 4) Two consecutive empty finish_reason=length on planning turn falls back to groundedReplyZh (2 calls, effort low on retry)
        calls.set(0);
        capturedBodies.clear();
        var planFallback = rt.submitTurn(req("len-plan", "去哪", HeldItemSnapshot.emptyHand())
                        .withPlanningContext(samplePlanning("本地回退：先砍三块原木做工作台。")))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(2, calls.get());
        assertEquals("low", JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject()
                .get("reasoning_effort").getAsString());
        assertTrue(planFallback.dialogue.contains("本地回退"));

        // 5) Truncated JSON with finish_reason=length triggers 1-shot recovery
        calls.set(0);
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            if (calls.incrementAndGet() == 1) {
                sendJson(ex, 200, textCompletion("{\"dialogue\":\"说到一半", "length"));
            } else {
                sendJson(ex, 200, textCompletion("直接给完整结论。", "stop"));
            }
        });
        var truncOk = rt.submitTurn(req("len-trunc", "讲讲", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("直接给完整结论。", truncOk.dialogue);
        assertEquals(2, calls.get());
    }

    @Test
    void danglingLookupPromiseNudgeReplacementAndDroppedToolCallsNeverLeak() throws Exception {
        var cfg = new PlanningToolExecutorPort.PlanningLoopConfig(3, 8, 2, 48, 65_536);
        PlanningToolExecutorPort executor = stubExecutor(cfg, false, "", tr -> new PlanningToolResult(
                tr.callId(), tr.toolName(), true, false, "OK", "本地查到：可用铁锭修补。",
                List.of(), List.of(), List.of()));
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), executor);

        // 1) "我查一下" -> nudged with assistant + user hint -> calls tool -> answers
        AtomicInteger r = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            int n = r.incrementAndGet();
            if (n == 1) {
                sendJson(ex, 200, textCompletion("我查一下。", "stop"));
            } else if (n == 2) {
                sendJson(ex, 200, """
                        {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                          "role":"assistant","content":null,
                          "tool_calls":[{"id":"call_fix","type":"function","function":{"name":"inspect_item","arguments":"{\\"item\\":\\"x:pick\\"}"}}]
                        }}]}
                        """);
            } else {
                sendJson(ex, 200, textCompletion("我查了一下，它可以用铁锭修补。", "stop"));
            }
        });
        var nudged = rt.submitTurn(req("dp-1", "怎么修", HeldItemSnapshot.emptyHand())).future().get(5, TimeUnit.SECONDS);
        assertEquals("我查了一下，它可以用铁锭修补。", nudged.dialogue);
        assertEquals(3, r.get());
        JsonArray r2Msgs = JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().getAsJsonArray("messages");
        assertEquals("assistant", r2Msgs.get(2).getAsJsonObject().get("role").getAsString());
        assertEquals("我查一下。", r2Msgs.get(2).getAsJsonObject().get("content").getAsString());
        assertEquals("user", r2Msgs.get(3).getAsJsonObject().get("role").getAsString());
        assertTrue(r2Msgs.get(3).getAsJsonObject().get("content").getAsString().contains("没有实际调用工具"));

        // 2) English "I'll check" twice -> nudged once, then replaced honestly in English
        r.set(0);
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            r.incrementAndGet();
            sendJson(ex, 200, textCompletion("I'll check that for you right now.", "stop"));
        });
        var enReplaced = rt.submitTurn(req("dp-2", "How do I tame it?", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(2, r.get());
        assertFalse(enReplaced.dialogue.contains("I'll check"));
        assertTrue(enReplaced.dialogue.contains("No lookup was actually run this turn"));

        // 3) Dropped tool_requests + "我先核对..." on final round never leaks "我先核对"
        var twoRoundCfg = new PlanningToolExecutorPort.PlanningLoopConfig(2, 8, 2, 48, 65_536);
        JavaTurnRuntime rt2 = newRuntime(
                newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096),
                stubExecutor(twoRoundCfg, false, "", tr -> new PlanningToolResult(
                        tr.callId(), tr.toolName(), true, false, "OK", "本地查到：耐久 500。",
                        List.of(), List.of(), List.of())));
        r.set(0);
        handlerRef.set((ex, body) -> {
            r.incrementAndGet();
            sendJson(ex, 200, textCompletion(
                    "{\"dialogue\":\"我先核对一下。\",\"tool_requests\":[{\"call_id\":\"c" + r.get()
                            + "\",\"tool_name\":\"inspect_held_item\",\"arguments\":{}}]}", "stop"));
        });
        var dropped = rt2.submitTurn(req("dp-3", "耐久多少", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(2, r.get());
        assertFalse(dropped.dialogue.contains("我先核对"), dropped.dialogue);
        assertTrue(dropped.dialogue.contains("耐久 500"), dropped.dialogue);

        // 4) Non-promises are NOT nudged: "你可以自己查一下" and 500-char answer ending with "等我查完再说"
        r.set(0);
        handlerRef.set((ex, body) -> {
            r.incrementAndGet();
            sendJson(ex, 200, textCompletion("你可以自己查一下 JEI 里的合成页。", "stop"));
        });
        var notPromise = rt.submitTurn(req("dp-4", "在哪看", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(1, r.get());
        assertEquals("你可以自己查一下 JEI 里的合成页。", notPromise.dialogue);

        r.set(0);
        String longAnswer = "这把矿镐需要三块铁锭和两根木棍。".repeat(31) + "等我查完再说。";
        assertTrue(longAnswer.length() >= 500, "length=" + longAnswer.length());
        handlerRef.set((ex, body) -> {
            r.incrementAndGet();
            sendJson(ex, 200, textCompletion(longAnswer, "stop"));
        });
        var longReply = rt.submitTurn(req("dp-5", "详细说说", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(1, r.get());
        assertEquals(longAnswer, longReply.dialogue);
    }

    @Test
    void externalAttributionSkipsStubsShowsVersionMismatchAndObjectAdviceCatchesFalseOnlineLookup() throws Exception {
        ExternalDocumentEvidence stubTitle = new ExternalDocumentEvidence(
                "doc-stub-1", "Wiki", "https://wiki.example.org/stub", "Fire Dragon",
                "dragons", "1.0", "1.21.1", "## Fire Dragon!", true, false, false, 1L);
        ExternalDocumentEvidence stubEmpty = new ExternalDocumentEvidence(
                "doc-stub-2", "Wiki", "https://wiki.example.org/empty", "Empty",
                "dragons", "1.0", "1.21.1", "   ", true, false, false, 1L);
        ExternalDocumentEvidence mismatchDoc = new ExternalDocumentEvidence(
                "doc-mm-1", "Wiki", "https://wiki.example.org/old", "Ice Dragon",
                "dragons", "1.2.0", "1.20.1", "Ice dragons spawn in snowy peaks and eat raw fish.",
                true, false, true, 1L);
        ExternalDocumentEvidence mismatchBlankVer = new ExternalDocumentEvidence(
                "doc-mm-2", "Wiki", "https://wiki.example.org/old2", "Storm Dragon",
                "dragons", "", "", "Storm dragons appear on high ridges during thunderstorms.",
                true, false, true, 1L);

        PlanningToolExecutorPort executor = stubExecutor(
                PlanningToolExecutorPort.PlanningLoopConfig.defaults(), true, "",
                tr -> new PlanningToolResult(
                        tr.callId(), tr.toolName(), true, true, "OK", "fetched",
                        List.of(), List.of(stubTitle, stubEmpty, mismatchDoc, mismatchBlankVer), List.of()));
        AtomicInteger r = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            if (r.incrementAndGet() == 1) {
                sendJson(ex, 200, """
                        {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                          "role":"assistant","content":null,
                          "tool_calls":[{"id":"call_doc","type":"function","function":{"name":"lookup_mod_documentation","arguments":"{\\"mod_id\\":\\"dragons\\"}"}}]
                        }}]}
                        """);
            } else {
                sendJson(ex, 200, textCompletion("冰龙出没在雪峰，风暴龙在雷暴高岭。", "stop"));
            }
        });
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), executor);
        var reply = rt.submitTurn(req("attr-1", "龙在哪", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(reply.dialogue.contains("Fire Dragon"), reply.dialogue);
        assertFalse(reply.dialogue.contains("Empty"), reply.dialogue);
        assertTrue(reply.dialogue.contains("《Ice Dragon》（wiki.example.org）（文档版本 1.20.1/1.2.0，可能与当前不同）"),
                reply.dialogue);
        assertTrue(reply.dialogue.contains("《Storm Dragon》（wiki.example.org）（版本可能与当前不同）"),
                reply.dialogue);

        // False "我刚才联网查了" and "I just checked online" when 0 external calls ran (even with no knowledgeEvidence)
        handlerRef.set((ex, body) -> sendJson(ex, 200, textCompletion("我刚才联网查了，它可能吃鱼。", "stop")));
        var falseZh = rt.submitTurn(req("fl-1", "随便聊聊", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(falseZh.dialogue.contains("我刚才联网查了"), falseZh.dialogue);
        assertTrue(falseZh.dialogue.contains("我这轮没有联网查询"), falseZh.dialogue);

        handlerRef.set((ex, body) -> sendJson(ex, 200, textCompletion("I just checked online, and it might drop coal.", "stop")));
        var falseEn = rt.submitTurn(req("fl-2", "chat", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(falseEn.dialogue.contains("I just checked online"), falseEn.dialogue);
        assertTrue(falseEn.dialogue.contains("I haven't checked online this turn"), falseEn.dialogue);
    }

    @Test
    void planningOutputVerifierPreservesSubstantiveToolBackedEnglishAndHonestUnknownReplies() {
        PlanningTurnBundle plan = samplePlanning("回退文案");
        NativeTurnRequest base = req("pv-1", "What should I do?", HeldItemSnapshot.emptyHand()).withPlanningContext(plan);

        // Rich >80-char English answer without matching legacy Chinese verbs is preserved.
        String richEn = "You have three solid options in this pack: automation with Create, magic progression with Ars Nouveau, or exploring the Aether once geared.";
        assertEquals(richEn, verifyDialogue(base, richEn));

        // Honest "我还不知道" is preserved.
        String unknown = "这两个品种的差别我还不知道，得再核实本地资料。";
        assertEquals(unknown, verifyDialogue(base, unknown));

        // Tool-backed concise reply is preserved.
        PlanningTurnBundle withTool = plan.withToolRoundResults(
                List.of(), List.of(),
                List.of(new PlanningToolResult("c1", "get_modpack_overview", true, false, "OK", "ok",
                        List.of(), List.of(), List.of())),
                1, 0, List.of());
        String toolBacked = "这个包主打机械和魔法，建议走机械线。";
        assertEquals(toolBacked, verifyDialogue(base.withPlanningContext(withTool), toolBacked));

        // Short vague reply with no tools is still replaced with grounded step.
        String vague = "先沿着平地走走，到了岔路口再挑。";
        assertNotEquals(vague, verifyDialogue(base, vague));

        // Failed-only tool calls (in planning bundle or toolContext) must NOT bypass the grounded-step guard.
        PlanningToolResult failedUnknown = new PlanningToolResult(
                "cf1", "shell", false, false, "UNKNOWN_TOOL", "unknown", List.of(), List.of(), List.of());
        PlanningToolResult failedExt = new PlanningToolResult(
                "cf2", "lookup_mod_documentation", false, false, "EXTERNAL_SERVICE_UNAVAILABLE", "off",
                List.of(), List.of(), List.of());
        PlanningTurnBundle withFailed = plan.withToolRoundResults(
                List.of(), List.of(), List.of(failedUnknown, failedExt), 1, 0, List.of());
        assertNotEquals(vague, verifyDialogue(base.withPlanningContext(withFailed), vague));
        TurnToolContext failedCtx = TurnToolContext.initial(true, false)
                .withRoundResults(List.of(), List.of(), List.of(failedUnknown), 1, 0, List.of());
        assertNotEquals(vague, verifyDialogue(base.withToolContext(failedCtx), vague));
    }

    @Test
    void untrustedLocalDataBlocksMemoryUpdatesOnlyWithoutActionThroughRuntimeAndSharedMemory() throws Exception {
        String memOnly = """
                {"model":"m","choices":[{"index":0,"finish_reason":"stop","message":{
                  "role":"assistant",
                  "content":"{\\"dialogue\\":\\"看完了说明。\\",\\"memory_updates\\":[{\\"op\\":\\"add_plan\\",\\"summary\\":\\"明天去挖矿\\"}]}"
                }}]}
                """;
        // Direct parser check (no action field, so rejectedStructuredAction stays false).
        var cleanParsed = CloudReplyParser.parseCompletionResponse(memOnly, "m", API_KEY, "讲讲", true);
        var cleanMapped = CloudReplyParser.toCompanionReplyResponse(
                req("mem-clean", "讲讲", HeldItemSnapshot.emptyHand()), cleanParsed, API_KEY);
        assertFalse(cleanMapped.rejectedStructuredAction);
        assertNotNull(cleanMapped.memoryUpdates);
        assertEquals(1, cleanMapped.memoryUpdates.size());

        for (String kind : List.of("public_guide", "mod_data", "mod_behavior")) {
            PlanningEvidenceItem ev = new PlanningEvidenceItem(
                    "ev-" + kind, kind, EvidenceStatus.INCOMPLETE, null, null, "local", "data", true, "", Map.of());
            TurnToolContext ctx = TurnToolContext.initial(true, false)
                    .withRoundResults(List.of(ev), List.of(), List.of(), 1, 0, List.of());
            var blocked = CloudReplyParser.toCompanionReplyResponse(
                    req("mem-" + kind, "讲讲", HeldItemSnapshot.emptyHand()).withToolContext(ctx), cleanParsed, API_KEY);
            assertFalse(blocked.rejectedStructuredAction, kind + " must not be masked by rejectedStructuredAction");
            assertNull(blocked.memoryUpdates, kind + " must block memory_updates without action");
        }

        // End-to-end through JavaTurnRuntime + SharedMemoryPort after an untrusted local tool read.
        List<SharedMemoryPort.TurnCommitInput> commits = new CopyOnWriteArrayList<>();
        SharedMemoryPort recordingMem = new RecordingSharedMemoryPort(commits);
        PlanningToolExecutorPort executor = stubExecutor(
                PlanningToolExecutorPort.PlanningLoopConfig.defaults(), false, "",
                tr -> new PlanningToolResult(
                        tr.callId(), tr.toolName(), true, false, "OK", "read ok",
                        List.of(), List.of(), List.of(), "guide body", true));
        AtomicInteger round = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            if (round.incrementAndGet() == 1) {
                sendJson(ex, 200, """
                        {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                          "role":"assistant","content":null,
                          "tool_calls":[{"id":"c_rd","type":"function","function":{"name":"read_mod_data","arguments":"{\\"mod_id\\":\\"demo\\"}"}}]
                        }}]}
                        """);
            } else {
                sendJson(ex, 200, memOnly);
            }
        });
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), executor);
        rt.setSharedMemoryPort(recordingMem);
        var reply = rt.submitTurn(req("mem-e2e", "看看这个数据", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(reply.rejectedStructuredAction);
        assertNull(reply.memoryUpdates);
        assertEquals(1, commits.size());
        assertFalse(commits.getFirst().allowModelUpdates());
        assertTrue(commits.getFirst().modelUpdates().isEmpty());

        // Also verify JavaTurnRuntime's own gate when a provider returns memoryUpdates directly.
        commits.clear();
        NativeModelProvider directProvider = new NativeModelProvider() {
            @Override public String providerId() { return "direct"; }
            @Override public String modeTag() { return "java_live"; }
            @Override public boolean isTestProvider() { return false; }
            @Override public java.util.concurrent.CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest r, CancellationToken token) {
                AriaProtocolModels.CompanionReplyResponse resp = new AriaProtocolModels.CompanionReplyResponse();
                resp.requestId = r.requestId();
                resp.sessionId = r.session().sessionId();
                resp.saveId = r.session().saveId();
                resp.playerUuid = r.session().playerUuid();
                resp.status = "ok";
                resp.mode = "java_live";
                resp.dialogue = "看完了。";
                resp.memoryUpdates = cleanMapped.memoryUpdates;
                return java.util.concurrent.CompletableFuture.completedFuture(resp);
            }
        };
        JavaTurnRuntime directRt = JavaTurnRuntime.forLiveCloud(directProvider, 5_000L);
        runtimes.add(directRt);
        directRt.setSharedMemoryPort(recordingMem);
        TurnToolContext untrustedCtx = TurnToolContext.initial(true, false).withRoundResults(
                List.of(), List.of(),
                List.of(new PlanningToolResult("u1", "read_mod_data", true, false, "OK", "s",
                        List.of(), List.of(), List.of(), "body", true)),
                1, 0, List.of());
        directRt.submitTurn(req("mem-direct", "讲讲", HeldItemSnapshot.emptyHand()).withToolContext(untrustedCtx))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(1, commits.size());
        assertFalse(commits.getFirst().allowModelUpdates());
    }

    @Test
    void nonSkApiKeyRedactedInToolArgKeysFinishReasonAndCloudConfigManagerTrace(@TempDir Path tempDir)
            throws Exception {
        String customKey = "AIzaSyDemoSecret12345678901234567890";
        String bodyWithKey = "{\"model\":\"m\",\"choices\":[{\"index\":0,\"finish_reason\":\"err_" + customKey
                + "\",\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{"
                + "\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"inspect_item\","
                + "\"arguments\":\"{\\\"" + customKey + "\\\":\\\"1\\\",\\\"arr_" + customKey + "\\\":[\\\"a\\\"]}\"}}]}}]}";
        var parsed = CloudReplyParser.parseCompletionResponse(bodyWithKey, "m", customKey, "hi", false, true);
        assertFalse(parsed.finishReason.toLowerCase(Locale.ROOT).contains("aizasy"), parsed.finishReason);
        assertTrue(parsed.finishReason.contains("[redacted]"), parsed.finishReason);
        assertEquals(1, parsed.toolRequests.size());
        String argsText = parsed.toolRequests.getFirst().arguments().toString().toLowerCase(Locale.ROOT);
        assertFalse(argsText.contains("aizasy"), argsText);
        assertTrue(argsText.contains("[redacted]"), argsText);

        // End-to-end via CloudConfigManager.createRuntime() -> JavaTurnRuntime -> TurnTraceRecorder.
        AtomicInteger round = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            if (round.incrementAndGet() == 1) {
                sendJson(ex, 200, bodyWithKey);
            } else {
                sendJson(ex, 200, textCompletion("收到。", "stop"));
            }
        });
        CloudConfigManager mgr = CloudConfigManager.forInMemory(NativeRuntimeMode.JAVA_LIVE);
        JavaTurnRuntime rt = null;
        try {
            mgr.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "m", 5_000, 4_096),
                    customKey, false);
            rt = mgr.createRuntime();
            rt.setPlanningToolExecutor(stubExecutor(
                    PlanningToolExecutorPort.PlanningLoopConfig.defaults(), false, "",
                    tr -> new PlanningToolResult(tr.callId(), tr.toolName(), true, false, "OK", "ok",
                            List.of(), List.of(), List.of(), "tool out " + customKey, false)));
            rt.onSessionChanged(SESSION);
            rt.turnTracePort().setEnabled(true);
            rt.submitTurn(req("key-1", "不小心贴了 " + customKey, HeldItemSnapshot.emptyHand()))
                    .future().get(5, TimeUnit.SECONDS);
            // Clear credential before export to confirm redaction happened at record time without storing the key.
            mgr.clearConfiguration();
            var exported = rt.turnTracePort().export(tempDir.resolve("exports"), SESSION);
            String md = Files.readString(exported.filePath(), StandardCharsets.UTF_8);
            assertFalse(md.toLowerCase(Locale.ROOT).contains("aizasy"), md);
            assertTrue(md.contains("[REDACTED]"));
        } finally {
            if (rt != null) rt.shutdown();
            mgr.shutdown();
        }
    }

    @Test
    void http400TwoParamCachingNestedToolsParamAndEphemeralToolChoiceNone() throws Exception {
        NativeTurnRequest toolReq = req("two-1", "查一下", HeldItemSnapshot.emptyHand())
                .withToolContext(TurnToolContext.initial(true, false));

        // 1) tools rejected first, max_tokens rejected second -> caches nativeToolsSupported=false, turn 2 succeeds.
        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("tools")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"tools\",\"message\":\"unsupported\"}}");
            } else if (p.has("max_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_tokens\",\"message\":\"Unsupported parameter: max_tokens\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-1", "stop"));
            }
        });
        OpenAiCompatibleCloudProvider p1 = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m-t-tok", 4_096);
        assertThrows(ExecutionException.class, () -> p1.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS));
        assertEquals(1, p1.capabilityCacheSize());
        capturedBodies.clear();
        assertEquals("ok-1", p1.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);
        assertEquals(2, capturedBodies.size());
        assertFalse(JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().has("tools"));
        assertTrue(JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().has("max_completion_tokens"));

        // 2) max_tokens rejected first, tools rejected second with empty param -> caches token swap, turn 2 succeeds.
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("max_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_tokens\",\"message\":\"Unsupported parameter: max_tokens\"}}");
            } else if (p.has("tools")) {
                sendJson(ex, 400, "{\"error\":{\"message\":\"This model does not support tools\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-2", "stop"));
            }
        });
        OpenAiCompatibleCloudProvider p2 = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m-tok-t", 4_096);
        assertThrows(ExecutionException.class, () -> p2.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS));
        assertEquals(1, p2.capabilityCacheSize());
        capturedBodies.clear();
        assertEquals("ok-2", p2.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);
        assertTrue(JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().has("max_completion_tokens"));
        assertFalse(JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().has("tools"));

        // 3) tools rejected first, reasoning_effort rejected second (and vice versa).
        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("tools")) {
                sendJson(ex, 400, "{\"error\":{\"message\":\"This model does not support tools\"}}");
            } else if (p.has("reasoning_effort")) {
                sendJson(ex, 400, "{\"error\":{\"message\":\"Unknown parameter: reasoning_effort\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-3", "stop"));
            }
        });
        OpenAiCompatibleCloudProvider p3 = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 4_096);
        assertThrows(ExecutionException.class, () -> p3.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS));
        assertEquals("ok-3", p3.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);

        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("reasoning_effort")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"unsupported\"}}");
            } else if (p.has("tools")) {
                sendJson(ex, 400, "{\"error\":{\"message\":\"This model does not support tools\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-4", "stop"));
            }
        });
        OpenAiCompatibleCloudProvider p4 = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna-2", 4_096);
        assertThrows(ExecutionException.class, () -> p4.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS));
        assertEquals("ok-4", p4.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);

        // 4) Nested tools[0].function.parameters and tools.0.function.parameters fall back and cache.
        for (String nestedParam : List.of("tools[0].function.parameters", "tools.0.function.parameters")) {
            capturedBodies.clear();
            handlerRef.set((ex, body) -> {
                JsonObject p = JsonParser.parseString(body).getAsJsonObject();
                if (p.has("tools")) {
                    sendJson(ex, 400, "{\"error\":{\"param\":\"" + nestedParam + "\",\"message\":\"additionalProperties rejected\"}}");
                } else {
                    sendJson(ex, 200, textCompletion("ok-nested", "stop"));
                }
            });
            OpenAiCompatibleCloudProvider pn = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m-" + nestedParam, 4_096);
            assertEquals("ok-nested", pn.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);
            assertEquals(2, capturedBodies.size(), nestedParam);
            assertEquals(1, pn.capabilityCacheSize(), nestedParam);
        }

        // 5) finalRound tool_choice="none" value error retries without persisting nativeToolsSupported=false.
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("tool_choice") && "none".equals(p.get("tool_choice").getAsString())) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"tool_choice\",\"code\":\"invalid_value\",\"message\":\"Unsupported value 'none'\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-final", "stop"));
            }
        });
        PlanningToolRequest priorReq = new PlanningToolRequest("c1", "inspect_held_item", Map.of(), "");
        PlanningToolResult priorRes = new PlanningToolResult(
                "c1", "inspect_held_item", true, false, "OK", "iron", List.of(), List.of(), List.of());
        NativeTurnRequest finalReq = req("tc-none", "总结", HeldItemSnapshot.emptyHand())
                .withToolContext(TurnToolContext.initial(true, false)
                        .withRoundResults(List.of(), List.of(), List.of(priorRes), 1, 0, List.of())
                        .withAppendedRound(new TurnToolContext.ToolRound("", List.of(priorReq), List.of(priorRes), true))
                        .withFinalRound(true));
        OpenAiCompatibleCloudProvider pNone = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m-tc-none", 4_096);
        assertEquals("ok-final", pNone.generateReply(finalReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);
        assertEquals(2, capturedBodies.size());
        assertEquals(0, pNone.capabilityCacheSize(), "tool_choice='none' value error must not disable native tools");
        capturedBodies.clear();
        pNone.generateReply(toolReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(1, capturedBodies.size());
        assertEquals("auto", JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().get("tool_choice").getAsString());
    }

    @Test
    void planningContextSerializerKeepsNewestToolHistoryAndExternalDocuments() {
        List<PlanningToolResult> sixteen = new ArrayList<>();
        for (int i = 1; i <= 16; i++) {
            sixteen.add(new PlanningToolResult("c" + i, "inspect_item", true, false, "OK", "s" + i,
                    List.of(), List.of(), List.of()));
        }
        List<ExternalDocumentEvidence> eightDocs = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            eightDocs.add(new ExternalDocumentEvidence("d" + i, "W", "https://example.org/" + i, "T" + i,
                    "m", "1.0", "1.21.1", "excerpt " + i, true, false, false, i));
        }
        PlanningTurnBundle tier0Bundle = samplePlanning("回退").withToolRoundResults(
                List.of(), eightDocs, sixteen, 3, 0, List.of());
        JsonObject tier0 = PlanningContextSerializer.serializeBoundedPlanningContext(tier0Bundle);
        JsonArray hist0 = tier0.getAsJsonArray("tool_history");
        assertEquals(12, hist0.size());
        assertEquals("c5", hist0.get(0).getAsJsonObject().get("call_id").getAsString());
        assertEquals("c16", hist0.get(11).getAsJsonObject().get("call_id").getAsString());
        JsonArray docs0 = tier0.getAsJsonArray("external_documents");
        assertEquals(6, docs0.size());
        assertEquals("d3", docs0.get(0).getAsJsonObject().get("doc_id").getAsString());
        assertEquals("d8", docs0.get(5).getAsJsonObject().get("doc_id").getAsString());

        // 7 large Chinese results force tier 1 (cap 6): keeps c2..c7, not c1..c6.
        List<PlanningToolResult> heavy = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            heavy.add(new PlanningToolResult("h" + i, "read_mod_data", true, false, "OK", "s" + i,
                    List.of(), List.of(), List.of(), "甲".repeat(1_200), false));
        }
        JsonObject tier1 = PlanningContextSerializer.serializeBoundedPlanningContext(
                samplePlanning("回退").withToolRoundResults(List.of(), List.of(), heavy, 2, 0, List.of()));
        assertTrue(tier1.get("budget_trimmed").getAsBoolean());
        JsonArray hist1 = tier1.getAsJsonArray("tool_history");
        assertEquals(6, hist1.size());
        assertEquals("h2", hist1.get(0).getAsJsonObject().get("call_id").getAsString());
        assertEquals("h7", hist1.get(5).getAsJsonObject().get("call_id").getAsString());
    }

    @Test
    void finalRoundNonCompliantNativeToolCallsFallBackWithoutExecuting() throws Exception {
        var cfg = new PlanningToolExecutorPort.PlanningLoopConfig(2, 8, 2, 48, 65_536);
        AtomicInteger executed = new AtomicInteger(0);
        PlanningToolExecutorPort executor = stubExecutor(cfg, false, "", tr -> {
            executed.incrementAndGet();
            return new PlanningToolResult(tr.callId(), tr.toolName(), true, false, "OK",
                    "本地查到：可用三块铁锭合成。", List.of(), List.of(), List.of());
        });
        JavaTurnRuntime rt = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), executor);
        String r1Call = """
                {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,
                  "tool_calls":[{"id":"c1","type":"function","function":{"name":"inspect_item","arguments":"{}"}}]
                }}]}
                """;
        List<String> finalResponses = List.of(
                // content: null + tool_calls -> EMPTY_RESPONSE fallback
                """
                {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":null,
                  "tool_calls":[{"id":"c2","type":"function","function":{"name":"inspect_item","arguments":"{}"}}]
                }}]}
                """,
                // prose + finish_reason="tool_calls"
                """
                {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                  "role":"assistant","content":"Let me inspect that.",
                  "tool_calls":[{"id":"c2","type":"function","function":{"name":"inspect_item","arguments":"{}"}}]
                }}]}
                """,
                // prose + dropped tool_calls even when gateway reports finish_reason="stop"
                """
                {"model":"m","choices":[{"index":0,"finish_reason":"stop","message":{
                  "role":"assistant","content":"One moment, pulling up the file.",
                  "tool_calls":[{"id":"c2","type":"function","function":{"name":"inspect_item","arguments":"{}"}}]
                }}]}
                """);
        for (int i = 0; i < finalResponses.size(); i++) {
            executed.set(0);
            AtomicInteger round = new AtomicInteger(0);
            String r2 = finalResponses.get(i);
            handlerRef.set((ex, body) -> sendJson(ex, 200, round.incrementAndGet() == 1 ? r1Call : r2));
            var reply = rt.submitTurn(req("fr-tc-" + i, "怎么做", HeldItemSnapshot.emptyHand()))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals(1, executed.get(), "Dropped final-round tool call must never execute (case " + i + ")");
            assertTrue(reply.dialogue.contains("三块铁锭"), "case " + i + ": " + reply.dialogue);
            assertFalse(reply.dialogue.contains("Let me inspect"));
            assertFalse(reply.dialogue.contains("One moment"));
        }
    }

    @Test
    void truncatedNativeToolCallOnLengthSkipsMalformedArgsAndRecovers() throws Exception {
        String truncated = """
                {"model":"m","choices":[{"index":0,"finish_reason":"length","message":{
                  "role":"assistant","content":null,
                  "tool_calls":[{"id":"c1","type":"function","function":{"name":"search_mods","arguments":"{\\"query\\":\\"drag"}}]
                }}]}
                """;
        NativeTurnException ex = assertThrows(NativeTurnException.class, () ->
                CloudReplyParser.parseCompletionResponse(truncated, "m", API_KEY, "龙", false, true));
        assertTrue(CloudReplyParser.isFinishReasonLengthError(ex));

        // Non-length malformed arguments keep existing empty-args behavior.
        String nonLen = truncated.replace("\"length\"", "\"tool_calls\"");
        var parsedNonLen = CloudReplyParser.parseCompletionResponse(nonLen, "m", API_KEY, "龙", false, true);
        assertEquals(1, parsedNonLen.toolRequests.size());
        assertTrue(parsedNonLen.toolRequests.getFirst().arguments().isEmpty());

        // End-to-end: does NOT run unfiltered search_mods({}), instead triggers 1-shot length recovery.
        AtomicInteger executed = new AtomicInteger(0);
        AtomicInteger calls = new AtomicInteger(0);
        handlerRef.set((exchange, body) -> sendJson(exchange, 200,
                calls.incrementAndGet() == 1 ? truncated : textCompletion("已简明回答。", "stop")));
        JavaTurnRuntime rt = newRuntime(
                newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 4_096),
                stubExecutor(PlanningToolExecutorPort.PlanningLoopConfig.defaults(), false, "", tr -> {
                    executed.incrementAndGet();
                    return new PlanningToolResult(tr.callId(), tr.toolName(), true, false, "OK", "x",
                            List.of(), List.of(), List.of());
                }));
        var reply = rt.submitTurn(req("trunc-tc", "有哪些龙模组", HeldItemSnapshot.emptyHand()))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(0, executed.get());
        assertEquals(2, calls.get());
        assertEquals("已简明回答。", reply.dialogue);
    }

    @Test
    void duplicateToolCallIdsAcrossRoundsAreDeduplicatedAndNonNativeResultPreserved() {
        PlanningToolResult nonNative = new PlanningToolResult(
                "call_1", "lookup_mod_documentation", true, false, "OK", "prefetch-keep",
                List.of(), List.of(), List.of());
        PlanningToolRequest r1Req = new PlanningToolRequest("call_1", "inspect_item", Map.of("item", "a"), "");
        PlanningToolResult r1Res = new PlanningToolResult(
                "call_1", "inspect_item", true, false, "OK", "native-r1", List.of(), List.of(), List.of());
        PlanningToolRequest r2Req = new PlanningToolRequest("call_1", "inspect_item", Map.of("item", "b"), "");
        PlanningToolResult r2Res = new PlanningToolResult(
                "call_1", "inspect_item", true, false, "OK", "native-r2", List.of(), List.of(), List.of());
        TurnToolContext ctx = TurnToolContext.initial(true, false)
                .withRoundResults(List.of(), List.of(), List.of(nonNative, r1Res, r2Res), 2, 0, List.of())
                .withAppendedRound(new TurnToolContext.ToolRound("", List.of(r1Req), List.of(r1Res), true))
                .withAppendedRound(new TurnToolContext.ToolRound("", List.of(r2Req), List.of(r2Res), true));

        JsonObject payload = CloudPromptAssembler.buildTurnRequestPayload(
                CloudProviderConfig.defaults(), req("dup-id", "查", HeldItemSnapshot.emptyHand()).withToolContext(ctx));
        JsonArray msgs = payload.getAsJsonArray("messages");
        String id1 = msgs.get(2).getAsJsonObject().getAsJsonArray("tool_calls").get(0).getAsJsonObject().get("id").getAsString();
        String toolId1 = msgs.get(3).getAsJsonObject().get("tool_call_id").getAsString();
        String id2 = msgs.get(4).getAsJsonObject().getAsJsonArray("tool_calls").get(0).getAsJsonObject().get("id").getAsString();
        String toolId2 = msgs.get(5).getAsJsonObject().get("tool_call_id").getAsString();
        assertEquals(id1, toolId1);
        assertEquals(id2, toolId2);
        assertNotEquals(id1, id2);
        assertTrue(msgs.get(3).getAsJsonObject().get("content").getAsString().contains("native-r1"));
        assertTrue(msgs.get(5).getAsJsonObject().get("content").getAsString().contains("native-r2"));

        JsonObject user = JsonParser.parseString(msgs.get(1).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
        JsonArray hist = user.getAsJsonObject("tool_context").getAsJsonArray("tool_history");
        assertEquals(1, hist.size());
        assertEquals("prefetch-keep", hist.get(0).getAsJsonObject().get("summary").getAsString());
    }

    @Test
    void finalRoundLengthRecoveryReasoningNoneFallbackToLowAndRound1FinalRound() throws Exception {
        // #13: maxModelRounds=2, round 1 calls tool, round 2 (final) hits length -> round 3 (+1) recovers once.
        var twoCfg = new PlanningToolExecutorPort.PlanningLoopConfig(2, 8, 2, 48, 65_536);
        PlanningToolExecutorPort exec2 = stubExecutor(twoCfg, false, "", tr -> new PlanningToolResult(
                tr.callId(), tr.toolName(), true, false, "OK", "本地证据：耐久 700。",
                List.of(), List.of(), List.of()));
        AtomicInteger calls = new AtomicInteger(0);
        handlerRef.set((ex, body) -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                sendJson(ex, 200, """
                        {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                          "role":"assistant","content":null,
                          "tool_calls":[{"id":"c1","type":"function","function":{"name":"inspect_item","arguments":"{}"}}]
                        }}]}
                        """);
            } else if (n == 2) {
                sendJson(ex, 200, textCompletion("", "length"));
            } else {
                sendJson(ex, 200, textCompletion("最终收束：耐久 700。", "stop"));
            }
        });
        JavaTurnRuntime rt2 = newRuntime(newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096), exec2);
        assertEquals("最终收束：耐久 700。",
                rt2.submitTurn(req("lr-final", "耐久", HeldItemSnapshot.emptyHand())).future().get(5, TimeUnit.SECONDS).dialogue);
        assertEquals(3, calls.get());

        // Capped at +1: if round 3 also hits length, falls back without a 4th call.
        calls.set(0);
        handlerRef.set((ex, body) -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                sendJson(ex, 200, """
                        {"model":"m","choices":[{"index":0,"finish_reason":"tool_calls","message":{
                          "role":"assistant","content":null,
                          "tool_calls":[{"id":"c1","type":"function","function":{"name":"inspect_item","arguments":"{}"}}]
                        }}]}
                        """);
            } else {
                sendJson(ex, 200, textCompletion("", "length"));
            }
        });
        var fb = rt2.submitTurn(req("lr-cap", "耐久", HeldItemSnapshot.emptyHand())).future().get(5, TimeUnit.SECONDS);
        assertEquals(3, calls.get());
        assertTrue(fb.dialogue.contains("耐久 700"), fb.dialogue);

        // #14: turn request with reasoning_effort="none" rejected falls back to "low" (and to omitted once "low" is omitted).
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("reasoning_effort") && "none".equals(p.get("reasoning_effort").getAsString())) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"'none' is not one of ['low','medium','high']\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-low", "stop"));
            }
        });
        OpenAiCompatibleCloudProvider o4 = newProvider(CloudProviderPreset.OPENAI, "o4-mini", 4_096);
        NativeTurnRequest noneReq = req("re-none", "简答", HeldItemSnapshot.emptyHand())
                .withToolContext(TurnToolContext.initial(false, false).withReasoningEffortCap("none"));
        assertEquals("ok-low", o4.generateReply(noneReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS).dialogue);
        assertEquals(2, capturedBodies.size());
        assertEquals("none", JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().get("reasoning_effort").getAsString());
        assertEquals("low", JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().get("reasoning_effort").getAsString());
        capturedBodies.clear();
        o4.generateReply(noneReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(1, capturedBodies.size());
        assertEquals("low", JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().get("reasoning_effort").getAsString());

        // When "low" is already omitted, "none" falls back to omitted (null).
        capturedBodies.clear();
        handlerRef.set((ex, body) -> {
            JsonObject p = JsonParser.parseString(body).getAsJsonObject();
            if (p.has("reasoning_effort")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"unsupported\"}}");
            } else {
                sendJson(ex, 200, textCompletion("ok-omit", "stop"));
            }
        });
        OpenAiCompatibleCloudProvider noEffort = newProvider(CloudProviderPreset.OPENAI, "gpt-6-noeffort", 4_096);
        noEffort.generateReply(req("re-low", "hi", HeldItemSnapshot.emptyHand()), CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        capturedBodies.clear();
        noEffort.generateReply(noneReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(2, capturedBodies.size());
        assertFalse(JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().has("reasoning_effort"));

        // #19: round 1 is finalRound (no tools/tool_choice) when maxModelRounds==1, maxToolCalls==0, or prefetch spent budget.
        handlerRef.set((ex, body) -> sendJson(ex, 200, textCompletion("直接答。", "stop")));
        for (var cfg : List.of(
                new PlanningToolExecutorPort.PlanningLoopConfig(1, 8, 2, 48, 65_536),
                new PlanningToolExecutorPort.PlanningLoopConfig(4, 0, 0, 48, 65_536))) {
            capturedBodies.clear();
            JavaTurnRuntime rt1 = newRuntime(
                    newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096),
                    stubExecutor(cfg, false, "", tr -> null));
            rt1.submitTurn(req("r1-f-" + cfg.maxModelRounds(), "你好", HeldItemSnapshot.emptyHand()))
                    .future().get(5, TimeUnit.SECONDS);
            JsonObject sent = JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject();
            assertFalse(sent.has("tools"), "Expected no tools for " + cfg);
            assertFalse(sent.has("tool_choice"), "Expected no tool_choice for " + cfg);
        }

        // maxToolCalls==1 after 1 prefetch call (usedTools==1) -> round 1 is finalRound.
        capturedBodies.clear();
        var oneToolCfg = new PlanningToolExecutorPort.PlanningLoopConfig(4, 1, 1, 48, 65_536);
        JavaTurnRuntime rtPrefetch = newRuntime(
                newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096),
                stubExecutor(oneToolCfg, true, "", tr -> new PlanningToolResult(
                        tr.callId(), tr.toolName(), true, true, "OK", "prefetched",
                        List.of(), List.of(), List.of())));
        ItemIdentity item = new ItemIdentity("demo:wand", "demo", "wand", "魔杖", "", List.of(), true);
        ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                "ITEM", "demo:wand", "demo", "魔杖", "", "demo", "Demo", "1.0", "1.21.1", "neoforge",
                List.of(), "CONFIRMED", List.of(), "item_usage", true);
        KnowledgeEvidenceBundle ke = new KnowledgeEvidenceBundle(
                "ITEM_USES", "demo:wand", null, null, List.of(item), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), false, List.of(), List.of(), List.of(),
                List.of(), List.of(desc), List.of());
        rtPrefetch.submitTurn(req("r1-pf", "这魔杖有什么用", HeldItemSnapshot.emptyHand()).withKnowledgeEvidence(ke))
                .future().get(5, TimeUnit.SECONDS);
        JsonObject pfSent = JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject();
        assertFalse(pfSent.has("tools"));
        assertFalse(pfSent.has("tool_choice"));
    }

    @Test
    void replacedDanglingPromiseOnPlanningClearsProposedAiRoutesAndResetsMoodAndGesture() throws Exception {
        var oneRoundCfg = new PlanningToolExecutorPort.PlanningLoopConfig(1, 4, 0, 48, 65_536);
        AtomicInteger validatorCalls = new AtomicInteger(0);
        PlannedRouteCandidate aiRoute = new PlannedRouteCandidate(
                "ai-secret-route", 1, "未展示的AI路线", "magic", "收益", "低",
                List.of(), List.of(), List.of(), "先做魔法书。", RouteFeasibilityState.equipOrExploreVerified(),
                List.of(), 10, true, "", RouteOrigin.AI_LOCAL_GROUNDED, "magic",
                List.of(), List.of(), List.of(), List.of(), List.of(), "ai");
        handlerRef.set((ex, body) -> sendJson(ex, 200, textCompletion(
                "{\"dialogue\":\"我查一下。\",\"mood\":\"happy\",\"gesture\":\"wave\","
                        + "\"proposed_routes\":[{\"route_id\":\"ai-secret-route\",\"objective\":\"未展示的AI路线\","
                        + "\"recommended_next_action\":\"先做魔法书。\"}]}", "stop")));
        JavaTurnRuntime rt = newRuntime(
                newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "m", 4_096),
                stubExecutor(oneRoundCfg, false, "", tr -> null));
        rt.setRouteAdmissionValidator((proposals, auth, gc, kb, docs) -> {
            validatorCalls.incrementAndGet();
            return new RouteAdmissionValidatorPort.AdmissionBatch(List.of(aiRoute), List.of(), List.of(), List.of());
        });
        var reply = rt.submitTurn(req("dp-plan", "下一步做什么", HeldItemSnapshot.emptyHand())
                        .withPlanningContext(samplePlanning("本地回退。")))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(0, validatorCalls.get(), "Unseen proposedAiRoutes must be cleared before verification");
        assertNull(reply.proposedAiRoutes);
        assertTrue(reply.planningResult.proposedRoutes().stream()
                .noneMatch(r -> "ai-secret-route".equals(r.routeId())));
        assertEquals(CompanionMood.CALM.id(), reply.mood);
        assertEquals(CompanionGesture.NONE.id(), reply.gesture);
        assertFalse(reply.moodExplicit);
        assertTrue(reply.dialogue.contains("没有实际发起查询"), reply.dialogue);
    }

    private static void assertNoConsecutiveUserMessages(JsonArray messages) {
        String prev = "";
        for (int i = 0; i < messages.size(); i++) {
            String role = messages.get(i).getAsJsonObject().get("role").getAsString();
            assertFalse("user".equals(prev) && "user".equals(role),
                    "Consecutive user messages at index " + i + ": " + messages);
            prev = role;
        }
    }

    private static final class RecordingSharedMemoryPort implements SharedMemoryPort {
        private final List<TurnCommitInput> commits;
        RecordingSharedMemoryPort(List<TurnCommitInput> commits) { this.commits = commits; }
        @Override public ScopeSnapshot loadSnapshot(SessionContext s, String c) { return NONE.loadSnapshot(s, c); }
        @Override public TurnMemoryContext prepareTurn(SessionContext s, String c, String m,
                TurnGameContextCapture g, List<ExplorationObservation> o, long t) { return TurnMemoryContext.EMPTY; }
        @Override public TurnUndoToken commitTurn(TurnCommitInput input) {
            commits.add(input);
            return TurnUndoToken.NONE;
        }
        @Override public void rollbackTurn(TurnUndoToken token) {}
        @Override public boolean recordDepartureIfAbsent(SessionContext s, String c, List<String> k,
                String n, long gt, long now) { return false; }
        @Override public int recordWitnessedRespawn(SessionContext s, String c, long gt, long now) { return 0; }
        @Override public void onSessionEnded(SessionContext s) {}
    }

    private static String verifyDialogue(NativeTurnRequest request, String dialogue) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.requestId = request.requestId();
        reply.sessionId = SESSION.sessionId();
        reply.saveId = SESSION.saveId();
        reply.playerUuid = SESSION.playerUuid();
        reply.dialogue = dialogue;
        return PlanningOutputVerifier.verify(request, reply).dialogue;
    }

    private static JsonObject userCtx(String rawBody) {
        JsonArray msgs = JsonParser.parseString(rawBody).getAsJsonObject().getAsJsonArray("messages");
        JsonElement last = msgs.get(msgs.size() - 1);
        return JsonParser.parseString(last.getAsJsonObject().get("content").getAsString()).getAsJsonObject();
    }

    private static final class RecordingStatusCallback implements DialogueUiCallback {
        private final List<String> statuses;
        RecordingStatusCallback(List<String> statuses) { this.statuses = statuses; }
        @Override public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {}
        @Override public void onError(String requestId, String errorCode, String userMessage) {}
        @Override public void onPendingChanged(boolean pending, String activeRequestId) {}
        @Override public void onConnectionStateChanged(ConnectionState state, String detail) {}
        @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}
        @Override public void onSessionChanged(SessionContext newSession) {}
        @Override public void onTurnStatus(String requestId, String statusText) { statuses.add(statusText); }
    }
}
