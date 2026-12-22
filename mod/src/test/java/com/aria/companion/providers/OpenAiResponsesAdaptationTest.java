package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Offline loopback tests for adaptive OpenAI {@code /v1/responses} switching and
 * {@code reasoning_effort: "none"} fallback when {@code /v1/chat/completions} rejects
 * combining function tools with {@code reasoning_effort} (e.g. {@code gpt-6-luna}).
 */
class OpenAiResponsesAdaptationTest {

    private static final String EXACT_LUNA_MSG =
            "Function tools with reasoning_effort are not supported for gpt-6-luna in /v1/chat/completions. "
                    + "To use function tools, use /v1/responses or set reasoning_effort to 'none'";
    private static final SessionContext SESSION =
            new SessionContext("sess-resp", "save-resp", "11111111-2222-3333-4444-555555555555");

    private record RecordedHit(String path, JsonObject body) {}
    private record StubReply(int status, String body) {}

    @TempDir
    Path tempDir;

    private HttpServer server;
    private String baseUrl;
    private final List<RecordedHit> hits = new CopyOnWriteArrayList<>();
    private final Deque<StubReply> chatQueue = new ArrayDeque<>();
    private final Deque<StubReply> responsesQueue = new ArrayDeque<>();
    private final AtomicReference<Runnable> onNextResponsesHit = new AtomicReference<>();
    private final List<CloudConfigManager> managers = new ArrayList<>();
    private final List<JavaTurnRuntime> runtimes = new ArrayList<>();
    private final List<OpenAiCompatibleCloudProvider> providers = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w7-resp-http");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/v1/chat/completions", ex -> handle(ex, "/v1/chat/completions", chatQueue));
        server.createContext("/v1/responses", ex -> handle(ex, "/v1/responses", responsesQueue));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void tearDown() {
        for (JavaTurnRuntime rt : runtimes) rt.shutdown();
        for (OpenAiCompatibleCloudProvider p : providers) p.shutdown();
        for (CloudConfigManager m : managers) m.shutdown();
        if (server != null) server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"reasoning_effort", "tools", ""})
    void gpt6LunaConflictSwitchesToResponsesAndCachesAcrossMultiRoundTurn(String param) throws Exception {
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, param, "unsupported_parameter"));
        enqueue(responsesQueue, 200, """
                {
                  "id": "resp_1",
                  "object": "response",
                  "model": "gpt-6-luna",
                  "status": "completed",
                  "output": [
                    {"id": "rs_1", "type": "reasoning", "summary": [], "encrypted_content": "gAAAA_ENC_1"},
                    {"id": "msg_1", "type": "message", "status": "completed", "role": "assistant", "phase": "commentary",
                     "content": [{"type": "output_text", "text": "先翻一下维度和模组。", "annotations": []}]},
                    {"id": "fc_1", "type": "function_call", "status": "completed", "call_id": "call_dim",
                     "name": "list_dimensions", "arguments": "{}"},
                    {"id": "fc_2", "type": "function_call", "status": "completed", "call_id": "call_ov",
                     "name": "get_modpack_overview", "arguments": "{\\"max_mods\\":5}"}
                  ],
                  "usage": {
                    "input_tokens": 300, "output_tokens": 80, "total_tokens": 380,
                    "input_tokens_details": {"cached_tokens": 120},
                    "output_tokens_details": {"reasoning_tokens": 50}
                  }
                }
                """);
        enqueue(responsesQueue, 200, responsesText("resp_2", "除了下界和末地，还有暮色森林。", 420, 40, 200, 15));
        enqueue(responsesQueue, 200, responsesText("resp_3", "第二轮直接走 Responses。", 150, 20, 0, 5));

        JavaTurnRuntime rt = newRuntime(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-resp-test-123456", stubExecutor());
        AriaProtocolModels.CompanionReplyResponse r1 = rt.submitTurn(turnReq("req-1", "有哪些维度？"))
                .future().get(10, TimeUnit.SECONDS);
        assertEquals("除了下界和末地，还有暮色森林。", r1.dialogue);
        assertEquals(3, hits.size());
        assertEquals("/v1/chat/completions", hits.get(0).path());
        assertEquals("/v1/responses", hits.get(1).path());
        assertEquals("/v1/responses", hits.get(2).path());

        // Verify Round 1 /v1/responses request shape.
        JsonObject req1 = hits.get(1).body();
        assertEquals("gpt-6-luna", req1.get("model").getAsString());
        assertFalse(req1.get("store").getAsBoolean());
        assertEquals(8192, req1.get("max_output_tokens").getAsInt());
        assertFalse(req1.has("max_completion_tokens"));
        assertFalse(req1.has("max_tokens"));
        assertFalse(req1.has("messages"));
        assertEquals("low", req1.getAsJsonObject("reasoning").get("effort").getAsString());
        assertEquals("reasoning.encrypted_content", req1.getAsJsonArray("include").get(0).getAsString());
        assertEquals("auto", req1.get("tool_choice").getAsString());
        assertTrue(req1.get("instructions").getAsString().length() > 100);
        JsonArray tools = req1.getAsJsonArray("tools");
        assertEquals(PlanningToolRegistry.localToolNames().size(), tools.size());
        JsonObject firstTool = tools.get(0).getAsJsonObject();
        assertEquals("function", firstTool.get("type").getAsString());
        assertTrue(firstTool.has("name") && firstTool.has("parameters") && !firstTool.has("function"));
        assertFalse(firstTool.get("strict").getAsBoolean());

        // Verify Round 2 replays exact [user, rs_1, msg_1(phase), fc_1, fc_2, output(call_dim), output(call_ov)].
        JsonArray in2 = hits.get(2).body().getAsJsonArray("input");
        assertEquals(7, in2.size());
        assertEquals("user", in2.get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("rs_1", in2.get(1).getAsJsonObject().get("id").getAsString());
        assertEquals("gAAAA_ENC_1", in2.get(1).getAsJsonObject().get("encrypted_content").getAsString());
        assertEquals("commentary", in2.get(2).getAsJsonObject().get("phase").getAsString());
        assertEquals("fc_1", in2.get(3).getAsJsonObject().get("id").getAsString());
        assertEquals("fc_2", in2.get(4).getAsJsonObject().get("id").getAsString());
        assertEquals("function_call_output", in2.get(5).getAsJsonObject().get("type").getAsString());
        assertEquals("call_dim", in2.get(5).getAsJsonObject().get("call_id").getAsString());
        assertEquals("function_call_output", in2.get(6).getAsJsonObject().get("type").getAsString());
        assertEquals("call_ov", in2.get(6).getAsJsonObject().get("call_id").getAsString());
        assertTrue(in2.get(5).getAsJsonObject().get("output").getAsString().contains("ok:list_dimensions"));

        // Usage totals include mapped input/output/cached/reasoning tokens.
        assertNotNull(r1.usage);
        assertTrue(r1.usage.providerReported);
        assertEquals(720, r1.usage.promptTokens);
        assertEquals(120, r1.usage.completionTokens);
        assertEquals(320, r1.usage.cachedInputTokens);
        assertEquals(65, r1.usage.reasoningTokens);

        // Next turn uses cached /v1/responses directly with zero /chat/completions probe.
        AriaProtocolModels.CompanionReplyResponse r2 = rt.submitTurn(turnReq("req-2", "继续"))
                .future().get(10, TimeUnit.SECONDS);
        assertEquals("第二轮直接走 Responses。", r2.dialogue);
        assertEquals(4, hits.size());
        assertEquals("/v1/responses", hits.get(3).path());
    }

    @Test
    void planningTurnKeepsMediumEffortAndFinalRoundOmitsIncludeAndDropsToolCalls() throws Exception {
        OpenAiCompatibleCloudProvider provider = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-resp-plan-12345");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "reasoning_effort", "unsupported_parameter"));
        enqueue(responsesQueue, 200, responsesText("resp_p", "先做铁镐。", 100, 20, 0, 10));

        PlanningTurnBundle plan = new PlanningTurnBundle(
                true, "aria", "OPEN_ADVENTURE_PLANNING", PlanningGoalAction.PROPOSE_ONLY,
                null, false, List.of(), List.of(), List.of(), List.of(), List.of(),
                PlayerPreferenceProfile.empty("aria"), "先查看当前手头物品", List.of(),
                "建议先确认材料。", "确认材料", PlanningQueryBudget.empty(), 1, List.of(), null);
        NativeTurnRequest planReq = turnReq("req-plan", "下一步干嘛？").withPlanningContext(plan);
        AriaProtocolModels.CompanionReplyResponse r = provider.generateReply(planReq, CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        assertEquals("先做铁镐。", r.dialogue);
        assertEquals(1, r.usage.retryCount);
        assertEquals("medium", hits.get(1).body().getAsJsonObject("reasoning").get("effort").getAsString());

        // Final round with prior native round sets tool_choice="none", omits include, and drops returned function_call.
        PlanningToolRequest prevReq = new PlanningToolRequest("call_a", "list_dimensions", Map.of(), "");
        PlanningToolResult prevRes = new PlanningToolResult(
                "call_a", "list_dimensions", true, false, "OK", "overworld", List.of(), List.of(), List.of());
        TurnToolContext finalCtx = TurnToolContext.initial(true, false)
                .withAppendedRound(new TurnToolContext.ToolRound("", List.of(prevReq), List.of(prevRes), true))
                .withFinalRound(true);
        enqueue(responsesQueue, 200, """
                {"id":"resp_f","model":"gpt-6-luna","status":"completed","output":[
                  {"type":"message","role":"assistant","content":[{"type":"output_text","text":"让我再查查。"}]},
                  {"type":"function_call","id":"fc_bad","call_id":"call_bad","name":"list_dimensions","arguments":"{}"}
                ]}
                """);
        AriaProtocolModels.CompanionReplyResponse fr = provider.generateReply(
                turnReq("req-final", "总结").withToolContext(finalCtx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        JsonObject finalBody = hits.get(2).body();
        assertEquals("none", finalBody.get("tool_choice").getAsString());
        assertFalse(finalBody.has("include"));
        assertTrue(fr.requestedPlanningTools == null || fr.requestedPlanningTools.isEmpty());
        assertTrue(fr.missingFacts.contains(CloudReplyParser.NOTE_DROPPED_NATIVE_TOOL_CALLS));
    }

    @Test
    void incompleteMaxOutputTokensAndFailedStatusAreMappedAndRedacted() throws Exception {
        String customKey = "AIzaSyRespDemoSecret987654";
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 200, """
                {"id":"resp_inc","model":"gpt-6-luna","status":"incomplete",
                 "incomplete_details":{"reason":"max_output_tokens"},
                 "output":[
                   {"type":"reasoning","id":"rs_x","summary":[],"encrypted_content":"enc"},
                   {"type":"function_call","id":"fc_x","call_id":"c_x","status":"incomplete","name":"search_mods","arguments":""}
                 ]}
                """);
        enqueue(responsesQueue, 200, responsesText("resp_rec", "精简恢复回答。", 100, 15, 0, 0));

        JavaTurnRuntime rt = newRuntime(CloudProviderPreset.OPENAI, "gpt-6-luna", customKey, stubExecutor());
        AriaProtocolModels.CompanionReplyResponse rec = rt.submitTurn(turnReq("req-inc", "推荐方向"))
                .future().get(10, TimeUnit.SECONDS);
        assertEquals("精简恢复回答。", rec.dialogue);
        assertEquals(3, hits.size());
        assertEquals("none", hits.get(2).body().getAsJsonObject("reasoning").get("effort").getAsString());
        assertFalse(hits.get(2).body().has("include"));

        // status=failed with mixed-case non-sk- key in error.message -> PROVIDER_ERROR, redacted.
        NativeTurnException failed = assertThrows(NativeTurnException.class, () ->
                OpenAiResponsesCodec.toChatCompletionJson(
                        "{\"status\":\"failed\",\"error\":{\"message\":\"bad " + customKey + "\"},\"output\":[]}",
                        customKey));
        assertEquals(CloudErrorCategory.PROVIDER_ERROR.errorCode(), failed.errorCode());
        assertFalse(failed.userMessage().contains(customKey));

        // Mixed-case non-sk- key in incomplete_details.reason stays redacted before lowercasing.
        var translated = OpenAiResponsesCodec.toChatCompletionJson(
                "{\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"" + customKey + "\"},"
                        + "\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"hi\"}]}]}",
                customKey);
        var parsed = CloudReplyParser.parseCompletionResponse(translated.chatCompletionJson(), "m", customKey);
        assertFalse(parsed.finishReason.contains(customKey.toLowerCase()));
    }

    @Test
    void reasoningEffortNoneRejectedOnResponsesFallsBackToLow() throws Exception {
        OpenAiCompatibleCloudProvider provider = newProvider(CloudProviderPreset.OPENAI, "gpt-6-astra", "sk-w7-astra-123456");
        enqueue(chatQueue, 400, errorJson(
                "Function tools with reasoning_effort are not supported for gpt-6-astra in /v1/chat/completions. "
                        + "To use function tools, use /v1/responses.", "reasoning_effort", "unsupported_parameter"));
        enqueue(responsesQueue, 200, responsesText("r1", "ok", 10, 5, 0, 2));
        provider.generateReply(
                turnReq("req-a1", "hi").withToolContext(TurnToolContext.initial(true, false)),
                CancellationToken.NONE).get(10, TimeUnit.SECONDS);

        // Length-recovery-style request with reasoningEffortCap="none" -> rejected -> retries with "low" on /responses.
        enqueue(responsesQueue, 400, errorJson(
                "Unsupported value: 'none' is not supported for reasoning.effort.", "reasoning.effort", "unsupported_value"));
        enqueue(responsesQueue, 200, responsesText("r2", "low ok", 10, 5, 0, 3));
        TurnToolContext noneCtx = TurnToolContext.initial(true, false).withReasoningEffortCap("none");
        AriaProtocolModels.CompanionReplyResponse r2 = provider.generateReply(
                turnReq("req-a2", "hi").withToolContext(noneCtx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("low ok", r2.dialogue);
        assertEquals("/v1/responses", hits.get(3).path());
        assertEquals("low", hits.get(3).body().getAsJsonObject("reasoning").get("effort").getAsString());

        // Model that did not offer 'none' does NOT downgrade to /chat/completions on a generic 400.
        enqueue(responsesQueue, 400, errorJson("Invalid input item", "input", "invalid_value"));
        assertThrows(ExecutionException.class, () -> provider.generateReply(
                turnReq("req-a3", "hi").withToolContext(TurnToolContext.initial(true, false)),
                CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        assertEquals(5, hits.size());
    }

    @Test
    void openAiCompatibleProxyFallsBackToReasoningEffortNoneOnChatCompletions() throws Exception {
        OpenAiCompatibleCloudProvider provider =
                newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "gpt-6-luna", "sk-w7-proxy-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "reasoning_effort", ""));
        enqueue(chatQueue, 200, chatText("代理已用 none 回复。"));
        enqueue(chatQueue, 200, chatText("第二次直接带 none。"));

        TurnToolContext ctx = TurnToolContext.initial(true, false);
        AriaProtocolModels.CompanionReplyResponse r1 = provider.generateReply(
                turnReq("req-p1", "你好").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("代理已用 none 回复。", r1.dialogue);
        assertEquals(2, hits.size());
        assertEquals("/v1/chat/completions", hits.get(0).path());
        assertFalse(hits.get(0).body().has("reasoning_effort"));
        assertEquals("/v1/chat/completions", hits.get(1).path());
        assertEquals("none", hits.get(1).body().get("reasoning_effort").getAsString());
        assertTrue(hits.get(1).body().has("tools"));

        provider.generateReply(turnReq("req-p2", "再问").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        assertEquals(3, hits.size());
        assertEquals("none", hits.get(2).body().get("reasoning_effort").getAsString());

        // Allowed-list mention of "tools" must NOT be mistaken for a tools+reasoning conflict.
        OpenAiCompatibleCloudProvider other =
                newProvider(CloudProviderPreset.OPENAI, "other-model", "sk-w7-other-123456");
        hits.clear();
        enqueue(chatQueue, 400, errorJson(
                "Unsupported parameter 'reasoning_effort'. Allowed parameters: model, messages, tools", "", ""));
        enqueue(chatQueue, 200, chatText("正常省略 reasoning_effort。"));
        other.generateReply(turnReq("req-o1", "你好").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        assertEquals(2, hits.size());
        assertFalse(hits.get(1).body().has("reasoning_effort"));
        assertTrue(hits.get(1).body().has("tools"));
    }

    @Test
    void responses404AndRound2BadRequestDowngradeToReasoningEffortNone() throws Exception {
        // Case 1: /v1/responses returns 404 on probe -> max 1 retry, next turn uses /chat/completions + none.
        OpenAiCompatibleCloudProvider p1 = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-404-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 404, errorJson("Not found", "", ""));
        enqueue(chatQueue, 200, chatText("降级成功。"));

        TurnToolContext ctx = TurnToolContext.initial(true, false);
        ExecutionException ex = assertThrows(ExecutionException.class, () ->
                p1.generateReply(turnReq("req-d1", "hi").withToolContext(ctx), CancellationToken.NONE)
                        .get(10, TimeUnit.SECONDS));
        assertTrue(ex.getCause().getMessage().contains("HTTP 404"));
        assertEquals(2, hits.size());

        AriaProtocolModels.CompanionReplyResponse r2 = p1.generateReply(
                turnReq("req-d2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("降级成功。", r2.dialogue);
        assertEquals(3, hits.size());
        assertEquals("/v1/chat/completions", hits.get(2).path());
        assertEquals("none", hits.get(2).body().get("reasoning_effort").getAsString());

        // Case 2: cached /v1/responses succeeds on round 1, returns 400 on round 2 -> retries once on chat + none.
        hits.clear();
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 200, """
                {"id":"r1","model":"gpt-6-luna","status":"completed","output":[
                  {"id":"rs_1","type":"reasoning","summary":[],"encrypted_content":"enc1"},
                  {"id":"fc_1","type":"function_call","call_id":"c1","name":"list_dimensions","arguments":"{}"}
                ]}
                """);
        enqueue(responsesQueue, 400, errorJson("The encrypted content for item rs_1 could not be verified.", "input", ""));
        enqueue(chatQueue, 200, chatText("第二轮回退成功。"));
        JavaTurnRuntime rt = newRuntime(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-r2-123456", stubExecutor());
        AriaProtocolModels.CompanionReplyResponse r3 = rt.submitTurn(turnReq("req-d3", "维度"))
                .future().get(10, TimeUnit.SECONDS);
        assertEquals("第二轮回退成功。", r3.dialogue);
        assertEquals(4, hits.size());
        assertEquals("/v1/chat/completions", hits.get(3).path());
        assertEquals("none", hits.get(3).body().get("reasoning_effort").getAsString());
        assertTrue(hits.get(3).body().has("tools"));
    }

    @Test
    void codecGuardsOrphanReasoningKeyIsolationAtomicTrimAndShutdownClear() throws Exception {
        // Missing encrypted_content -> not replayable.
        var noEnc = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"completed","output":[
                  {"id":"rs_1","type":"reasoning","summary":[]},
                  {"id":"fc_1","type":"function_call","call_id":"c1","name":"list_dimensions","arguments":"{}"}
                ]}
                """, "k");
        assertNull(noEnc.replayableOutput());

        // Trailing orphan reasoning -> not replayable.
        var orphan = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"completed","output":[
                  {"id":"fc_1","type":"function_call","call_id":"c1","name":"list_dimensions","arguments":"{}"},
                  {"id":"rs_2","type":"reasoning","summary":[],"encrypted_content":"enc"}
                ]}
                """, "k");
        assertNull(orphan.replayableOutput());

        // Cache key excludes raw API key and differs across keys and per-instance salts.
        byte[] salt1 = new byte[32];
        byte[] salt2 = new byte[32];
        salt1[0] = 1;
        salt2[0] = 2;
        String k1 = OpenAiResponsesCodec.outputCacheKey(salt1, "ep|m", "secret-key-A", "r1", List.of("c1"));
        String k2 = OpenAiResponsesCodec.outputCacheKey(salt1, "ep|m", "secret-key-B", "r1", List.of("c1"));
        String k3 = OpenAiResponsesCodec.outputCacheKey(salt2, "ep|m", "secret-key-A", "r1", List.of("c1"));
        assertNotEquals(k1, k2);
        assertNotEquals(k1, k3);
        assertFalse(k1.contains("secret-key-A"));

        // Omitted reasoning_effort omits include even when tools + tool_choice="auto" are present.
        JsonObject noEffort = JsonParser.parseString("""
                {"model":"gpt-4.1","max_completion_tokens":500,"tool_choice":"auto",
                 "tools":[{"type":"function","function":{"name":"list_dimensions","parameters":{"type":"object"}}}],
                 "messages":[{"role":"user","content":"q"}]}
                """).getAsJsonObject();
        assertFalse(OpenAiResponsesCodec.toResponsesRequest(noEffort, ids -> null, 100_000).has("include"));

        // Synthetic fallback omits `id` and `reasoning`; multi-tier trim drops encrypted_content before rounds.
        String out1 = "A".repeat(400);
        String out2 = "B".repeat(400);
        JsonObject chat = JsonParser.parseString("""
                {"model":"gpt-6-luna","max_completion_tokens":1000,"reasoning_effort":"low","tool_choice":"none",
                 "tools":[{"type":"function","function":{"name":"list_dimensions","parameters":{"type":"object"}}}],
                 "messages":[
                  {"role":"system","content":"sys"},
                  {"role":"user","content":"q"},
                  {"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"list_dimensions","arguments":"{}"}}]},
                  {"role":"tool","tool_call_id":"c1","content":"%s"},
                  {"role":"assistant","content":null,"tool_calls":[{"id":"c2","type":"function","function":{"name":"list_dimensions","arguments":"{}"}}]},
                  {"role":"tool","tool_call_id":"c2","content":"%s"}
                ]}
                """.formatted(out1, out2)).getAsJsonObject();
        JsonObject synth = OpenAiResponsesCodec.toResponsesRequest(chat, ids -> null, 100_000);
        JsonObject fc = synth.getAsJsonArray("input").get(1).getAsJsonObject();
        assertEquals("function_call", fc.get("type").getAsString());
        assertFalse(fc.has("id"));

        String bigEnc = "E".repeat(4_000);
        JsonArray raw1 = JsonParser.parseString("[{\"id\":\"rs_1\",\"type\":\"reasoning\",\"encrypted_content\":\""
                + bigEnc + "\"},{\"id\":\"fc_1\",\"type\":\"function_call\",\"call_id\":\"c1\",\"name\":\"list_dimensions\",\"arguments\":\"{}\"}]")
                .getAsJsonArray();
        JsonArray raw2 = JsonParser.parseString("[{\"id\":\"rs_2\",\"type\":\"reasoning\",\"encrypted_content\":\"small\"},"
                + "{\"id\":\"fc_2\",\"type\":\"function_call\",\"call_id\":\"c2\",\"name\":\"list_dimensions\",\"arguments\":\"{}\"}]")
                .getAsJsonArray();
        // Tier 1: drops oldest verbatim rs_1/fc_1 to synthetic while keeping c1/out1 and verbatim r2.
        JsonObject tier1 = OpenAiResponsesCodec.toResponsesRequest(
                chat, ids -> ids.equals(List.of("c1")) ? raw1 : raw2, 2_000);
        String tier1Str = tier1.toString();
        assertFalse(tier1Str.contains("rs_1") || tier1Str.contains("fc_1"));
        assertTrue(tier1Str.contains("\"c1\"") && tier1Str.contains(out1));
        assertTrue(tier1Str.contains("rs_2") && tier1Str.contains("fc_2") && tier1Str.contains(out2));

        // Tier 2: tighter cap strips r2 verbatim and atomically drops c1 while keeping c2/out2 and tools.
        JsonObject tier2 = OpenAiResponsesCodec.toResponsesRequest(
                chat, ids -> ids.equals(List.of("c1")) ? raw1 : raw2, 950);
        String tier2Str = tier2.toString();
        assertFalse(tier2Str.contains("rs_1") || tier2Str.contains("fc_1") || tier2Str.contains("\"c1\"") || tier2Str.contains(out1));
        assertFalse(tier2Str.contains("rs_2") || tier2Str.contains("fc_2"));
        assertTrue(tier2Str.contains("\"c2\"") && tier2Str.contains(out2));
        assertTrue(tier2.has("tools") && "none".equals(tier2.get("tool_choice").getAsString()));

        // Tier 3: dropping all rounds when tool_choice="none" also strips tools and tool_choice.
        JsonObject tier3 = OpenAiResponsesCodec.toResponsesRequest(
                chat, ids -> ids.equals(List.of("c1")) ? raw1 : raw2, 400);
        assertFalse(tier3.toString().contains("\"c2\""));
        assertFalse(tier3.has("tools") || tier3.has("tool_choice"));

        // shutdown() clears cached raw outputs.
        OpenAiCompatibleCloudProvider p = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-clr-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 200, """
                {"id":"r1","model":"gpt-6-luna","status":"completed","output":[
                  {"id":"rs_1","type":"reasoning","summary":[],"encrypted_content":"enc"},
                  {"id":"fc_1","type":"function_call","call_id":"c1","name":"list_dimensions","arguments":"{}"}
                ]}
                """);
        p.generateReply(turnReq("req-c", "hi").withToolContext(TurnToolContext.initial(true, false)),
                CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals(1, p.responsesOutputCacheSize());
        p.shutdown();
        assertEquals(0, p.responsesOutputCacheSize());
    }

    @Test
    void cacheClearOnConfigMutationLruEvictionSizeCapAndCallIdHygiene() throws Exception {
        // >131,072-byte output, padded call_id, and NUL call_id are not marked replayable.
        String huge = "X".repeat(OpenAiResponsesCodec.MAX_CACHED_OUTPUT_BYTES + 10);
        assertNull(OpenAiResponsesCodec.toChatCompletionJson(responsesToolCall("rs_h", huge, "c1"), "k").replayableOutput());
        assertNull(OpenAiResponsesCodec.toChatCompletionJson(responsesToolCall("rs_p", "enc", " c1 "), "k").replayableOutput());
        assertNull(OpenAiResponsesCodec.toChatCompletionJson(responsesToolCall("rs_n", "enc", "a\\u0000b"), "k").replayableOutput());

        CloudProviderConfig cfg = new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl, "gpt-6-luna", 10_000, 8_192);
        CloudConfigManager mgr = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, tempDir.resolve("cfg-clr.json"));
        managers.add(mgr);
        String key1 = "sk-w7-cache-key-111111";
        String key2 = "sk-w7-cache-key-222222";
        mgr.saveConfiguration(cfg, key1, false);
        OpenAiCompatibleCloudProvider p = mgr.cloudProvider();
        TurnToolContext ctx = TurnToolContext.initial(true, false);

        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 200, responsesToolCall("rs_1", "enc_first", "c1"));
        p.generateReply(turnReq("req-same", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals(1, p.responsesOutputCacheSize());
        assertEquals(1, p.capabilityCacheSize());

        // putIfAbsent keeps the first round's output when a call_id is reused on the same requestId.
        enqueue(responsesQueue, 200, responsesToolCall("rs_2", "enc_second", "c1"));
        p.generateReply(turnReq("req-same", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        enqueue(responsesQueue, 200, responsesText("r_chk", "ok", 10, 5, 0, 0));
        p.generateReply(turnReq("req-same", "hi").withToolContext(ctxWithRound("c1", false)), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        assertTrue(hits.get(hits.size() - 1).body().toString().contains("enc_first"));
        assertFalse(hits.get(hits.size() - 1).body().toString().contains("enc_second"));

        // Echoed API key in call_id is redacted by CloudReplyParser, so it fails the equality check and is not cached.
        enqueue(responsesQueue, 200, responsesToolCall("rs_sec", "enc_sec", "id_" + key1));
        p.generateReply(turnReq("req-sec", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals(1, p.responsesOutputCacheSize());

        // Key rotation clears responsesOutputCache while keeping capabilityCache.
        mgr.saveConfiguration(cfg, key2, false);
        assertEquals(0, p.responsesOutputCacheSize());
        assertEquals(1, p.capabilityCacheSize());

        // In-flight clearConfiguration() prevents a late response from repopulating responsesOutputCache.
        enqueue(responsesQueue, 200, responsesToolCall("rs_late", "enc_late", "c_late"));
        onNextResponsesHit.set(mgr::clearConfiguration);
        p.generateReply(turnReq("req-late", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals(0, p.responsesOutputCacheSize());
        assertEquals(0, p.capabilityCacheSize());

        // LRU eviction caps at 24 rounds, evicting oldest while keeping newest.
        mgr.saveConfiguration(cfg, key2, false);
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        for (int i = 0; i < 26; i++) {
            enqueue(responsesQueue, 200, responsesToolCall("rs_lru_" + i, "enc_" + i, "c1"));
            p.generateReply(turnReq("lru-" + i, "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        }
        assertEquals(OpenAiResponsesCodec.MAX_CACHED_OUTPUT_ROUNDS, p.responsesOutputCacheSize());
        enqueue(responsesQueue, 200, responsesText("r_old", "ok", 10, 5, 0, 0));
        p.generateReply(turnReq("lru-0", "hi").withToolContext(ctxWithRound("c1", false)), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        assertFalse(hits.get(hits.size() - 1).body().toString().contains("rs_lru_0"));
        enqueue(responsesQueue, 200, responsesText("r_new", "ok", 10, 5, 0, 0));
        p.generateReply(turnReq("lru-25", "hi").withToolContext(ctxWithRound("c1", false)), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS);
        assertTrue(hits.get(hits.size() - 1).body().toString().contains("rs_lru_25"));
    }

    @Test
    void responsesProbe400And405AndCachedDowngradeGuards() throws Exception {
        TurnToolContext ctx = TurnToolContext.initial(true, false);

        // Probe 400 on reasoning.effort or value-error max_output_tokens keeps /responses cached.
        for (String[] err : new String[][] {
                {"Unsupported value for reasoning.effort", "reasoning.effort", "unsupported_value"},
                {"max_output_tokens exceeds limit", "max_output_tokens", "integer_above_max_value"}}) {
            hits.clear();
            OpenAiCompatibleCloudProvider p = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-keep-123456");
            enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
            enqueue(responsesQueue, 400, errorJson(err[0], err[1], err[2]));
            assertThrows(ExecutionException.class, () ->
                    p.generateReply(turnReq("k1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
            enqueue(responsesQueue, 200, responsesText("rk", "ok", 10, 5, 0, 0));
            p.generateReply(turnReq("k2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
            assertEquals(3, hits.size());
            assertEquals("/v1/responses", hits.get(2).path());
        }

        // Probe 400 on context_length_exceeded does NOT lock out /responses.
        hits.clear();
        OpenAiCompatibleCloudProvider pCtx = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-ctx-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 400, errorJson("Context too long", "", "context_length_exceeded"));
        assertThrows(ExecutionException.class, () ->
                pCtx.generateReply(turnReq("c1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        assertEquals(0, pCtx.capabilityCacheSize());
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 200, responsesText("rc", "ok", 10, 5, 0, 0));
        pCtx.generateReply(turnReq("c2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("/v1/responses", hits.get(3).path());

        // Cached /responses does NOT retry on invalid_prompt, context_length_exceeded, or empty-param max_output_tokens range error.
        for (String[] err : new String[][] {
                {"Invalid prompt", "", "invalid_prompt"},
                {"Too long", "", "context_length_exceeded"},
                {"Invalid value for max_output_tokens", "", "invalid_value"}}) {
            int before = hits.size();
            enqueue(responsesQueue, 400, errorJson(err[0], err[1], err[2]));
            assertThrows(ExecutionException.class, () ->
                    pCtx.generateReply(turnReq("nr", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
            assertEquals(before + 1, hits.size(), err[2]);
            assertEquals("/v1/responses", hits.get(before).path());
        }

        // Cached /responses 404 does NOT retry, surfaces HTTP 404, and downgrades next turn to chat + none.
        int before404 = hits.size();
        enqueue(responsesQueue, 404, errorJson("Item not found", "", ""));
        ExecutionException ex404 = assertThrows(ExecutionException.class, () ->
                pCtx.generateReply(turnReq("c404", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        assertTrue(ex404.getCause().getMessage().contains("HTTP 404"));
        assertEquals(before404 + 1, hits.size());
        enqueue(chatQueue, 200, chatText("after 404"));
        pCtx.generateReply(turnReq("c404-next", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("/v1/chat/completions", hits.get(before404 + 1).path());
        assertEquals("none", hits.get(before404 + 1).body().get("reasoning_effort").getAsString());

        // Probe 400 (unsupported max_output_tokens or generic input error) and 405 downgrade to chat + none.
        List<StubReply> downgradeCases = List.of(
                new StubReply(400, errorJson("Unknown parameter: 'max_output_tokens'", "max_output_tokens", "unsupported_parameter")),
                new StubReply(400, errorJson("Bad input schema", "input", "invalid_value")),
                new StubReply(405, errorJson("Method not allowed", "", "")));
        for (StubReply probe : downgradeCases) {
            hits.clear();
            OpenAiCompatibleCloudProvider p = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-dg-123456");
            enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
            enqueue(responsesQueue, probe.status(), probe.body());
            ExecutionException ex = assertThrows(ExecutionException.class, () ->
                    p.generateReply(turnReq("d1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
            assertTrue(ex.getCause().getMessage().contains("HTTP " + probe.status()));
            assertEquals(2, hits.size());
            enqueue(chatQueue, 200, chatText("downgraded"));
            p.generateReply(turnReq("d2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
            assertEquals("/v1/chat/completions", hits.get(2).path());
            assertEquals("none", hits.get(2).body().get("reasoning_effort").getAsString());
        }
    }

    @Test
    void twoParamConvergenceAndReasoningRetryCaching() throws Exception {
        TurnToolContext ctx = TurnToolContext.initial(true, false);
        String maxTokErr = errorJson("Unsupported parameter: 'max_tokens'. Use 'max_completion_tokens'.",
                "max_tokens", "unsupported_parameter");
        String maxCompErr = errorJson("Unsupported parameter: 'max_completion_tokens'.",
                "max_completion_tokens", "unsupported_parameter");

        // Order A: max_tokens 400 -> conflict 400 -> next turn converges to max_completion_tokens + none.
        OpenAiCompatibleCloudProvider pA = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "gpt-6-luna", "sk-w7-pa-123456");
        enqueue(chatQueue, 400, maxTokErr);
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        assertThrows(ExecutionException.class, () ->
                pA.generateReply(turnReq("a1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(chatQueue, 200, chatText("ok-a"));
        assertEquals("ok-a", pA.generateReply(turnReq("a2", "hi").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS).dialogue);
        assertTrue(hits.get(3).body().has("max_completion_tokens"));
        assertEquals("none", hits.get(3).body().get("reasoning_effort").getAsString());

        // Order B: conflict 400 -> max_tokens 400 -> next turn converges to none + max_completion_tokens.
        hits.clear();
        OpenAiCompatibleCloudProvider pB = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "gpt-6-luna", "sk-w7-pb-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(chatQueue, 400, maxTokErr);
        assertThrows(ExecutionException.class, () ->
                pB.generateReply(turnReq("b1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(chatQueue, 400, maxTokErr);
        enqueue(chatQueue, 200, chatText("ok-b"));
        assertEquals("ok-b", pB.generateReply(turnReq("b2", "hi").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS).dialogue);
        assertTrue(hits.get(3).body().has("max_completion_tokens"));
        assertEquals("none", hits.get(3).body().get("reasoning_effort").getAsString());

        // Conflict 400 -> attempt 2 rejects reasoning_effort="none" -> next turn falls back to useNativeTools=false.
        hits.clear();
        OpenAiCompatibleCloudProvider pC = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "gpt-6-luna", "sk-w7-pc-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(chatQueue, 400, errorJson("Unsupported value 'none'", "reasoning_effort", "unsupported_value"));
        assertThrows(ExecutionException.class, () ->
                pC.generateReply(turnReq("c1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(chatQueue, 200, chatText("ok-c"));
        assertEquals("ok-c", pC.generateReply(turnReq("c2", "hi").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS).dialogue);
        assertFalse(hits.get(3).body().has("tools"));

        // Cached toolsRequireReasoningNone: "none" rejected omits effort (fallbackNoneToLow=false), hits conflict -> converges.
        hits.clear();
        OpenAiCompatibleCloudProvider pD = newProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "gpt-6-luna", "sk-w7-pd-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(chatQueue, 200, chatText("seeded"));
        pD.generateReply(turnReq("d0", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        enqueue(chatQueue, 400, errorJson("Unsupported value 'none'", "reasoning_effort", "unsupported_value"));
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "reasoning_effort", ""));
        assertThrows(ExecutionException.class, () ->
                pD.generateReply(turnReq("d1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        assertFalse(hits.get(3).body().has("reasoning_effort"));
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(chatQueue, 200, chatText("ok-d"));
        assertEquals("ok-d", pD.generateReply(turnReq("d2", "hi").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS).dialogue);
        assertFalse(hits.get(5).body().has("tools"));

        // /responses same-param reasoning.effort 400 after omitting low is NOT cached as an omission.
        hits.clear();
        OpenAiCompatibleCloudProvider pE = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-pe-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 200, responsesText("re0", "seeded", 10, 5, 0, 0));
        pE.generateReply(turnReq("e0", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        enqueue(responsesQueue, 400, errorJson("Bad reasoning.effort", "reasoning.effort", "invalid_value"));
        enqueue(responsesQueue, 400, errorJson("Still bad reasoning.effort", "reasoning.effort", "invalid_value"));
        assertThrows(ExecutionException.class, () ->
                pE.generateReply(turnReq("e1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(responsesQueue, 200, responsesText("re2", "ok-e", 10, 5, 0, 0));
        pE.generateReply(turnReq("e2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("low", hits.get(4).body().getAsJsonObject("reasoning").get("effort").getAsString());

        // Cached /responses downgrade whose /chat/completions retry rejects max_completion_tokens caches the downgrade.
        enqueue(responsesQueue, 400, errorJson("Bad input", "input", ""));
        enqueue(chatQueue, 400, maxCompErr);
        assertThrows(ExecutionException.class, () ->
                pE.generateReply(turnReq("e3", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(chatQueue, 400, maxCompErr);
        enqueue(chatQueue, 200, chatText("ok-e4"));
        assertEquals("ok-e4", pE.generateReply(turnReq("e4", "hi").withToolContext(ctx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS).dialogue);
        assertEquals("/v1/chat/completions", hits.get(7).path());
        assertTrue(hits.get(8).body().has("max_tokens"));
        assertEquals("none", hits.get(8).body().get("reasoning_effort").getAsString());
    }

    @Test
    void ephemeralToolChoiceNoneDocsUrlAndCanUseNoneGuards() throws Exception {
        TurnToolContext ctx = TurnToolContext.initial(true, false);
        TurnToolContext finalCtx = ctxWithRound("c1", true);

        // Probe 400 with ephemeral tool_choice="none" keeps /responses; cached retry strips tools only for that call.
        OpenAiCompatibleCloudProvider p = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-tc-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 400, errorJson("Invalid value 'none'", "tool_choice", "invalid_value"));
        assertThrows(ExecutionException.class, () ->
                p.generateReply(turnReq("t1", "总结").withToolContext(finalCtx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(responsesQueue, 400, errorJson("Invalid value 'none'", "tool_choice", "invalid_value"));
        enqueue(responsesQueue, 200, responsesText("rt2", "总结完成", 10, 5, 0, 0));
        assertEquals("总结完成", p.generateReply(turnReq("t2", "总结").withToolContext(finalCtx), CancellationToken.NONE)
                .get(10, TimeUnit.SECONDS).dialogue);
        assertEquals("/v1/responses", hits.get(2).path());
        assertEquals("/v1/responses", hits.get(3).path());
        assertFalse(hits.get(3).body().has("tools"));
        enqueue(responsesQueue, 200, responsesText("rt3", "仍有工具", 10, 5, 0, 0));
        p.generateReply(turnReq("t3", "继续").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertTrue(hits.get(4).body().has("tools"));

        // Docs URL containing "/responses" (without "v1/responses") does not switch to /v1/responses.
        hits.clear();
        OpenAiCompatibleCloudProvider pDoc = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-doc-123456");
        enqueue(chatQueue, 400, errorJson(
                "Unsupported value: 16384; see https://platform.openai.com/docs/api-reference/responses",
                "max_completion_tokens", "unsupported_value"));
        assertThrows(ExecutionException.class, () ->
                pDoc.generateReply(turnReq("doc1", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        assertEquals(1, hits.size());
        enqueue(chatQueue, 400, errorJson(
                "Function tools with reasoning_effort are not supported; set reasoning_effort to 'none' "
                        + "(see https://platform.openai.com/docs/api-reference/responses)", "", ""));
        enqueue(chatQueue, 200, chatText("chat-none"));
        pDoc.generateReply(turnReq("doc2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("/v1/chat/completions", hits.get(2).path());
        assertEquals("none", hits.get(2).body().get("reasoning_effort").getAsString());

        // When effort="none" was already sent on the conflict 400, a /responses 404 does not cache toolsRequireReasoningNone.
        hits.clear();
        OpenAiCompatibleCloudProvider pNone = newProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", "sk-w7-cn-123456");
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG, "", ""));
        enqueue(responsesQueue, 404, errorJson("Not found", "", ""));
        assertThrows(ExecutionException.class, () ->
                pNone.generateReply(turnReq("cn1", "hi").withToolContext(ctx.withReasoningEffortCap("none")),
                        CancellationToken.NONE).get(10, TimeUnit.SECONDS));
        enqueue(chatQueue, 200, chatText("ok"));
        pNone.generateReply(turnReq("cn2", "hi").withToolContext(ctx), CancellationToken.NONE).get(10, TimeUnit.SECONDS);
        assertEquals("low", hits.get(2).body().get("reasoning_effort").getAsString());
    }

    @Test
    void codecTruncatedStubNonCompletedStatusesAndCommentarySeparation() {
        // Truncated function_call keeps tool_calls guard: blocks memory_updates and STAY, adds dropped note on finalRound.
        String payload = """
                {"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[
                  {"id":"m1","type":"message","status":"completed","role":"assistant","content":[
                    {"type":"output_text","text":"{\\"dialogue\\":\\"好，我在这儿等你。\\",\\"action\\":\\"STAY\\",\\"memory_updates\\":[{\\"op\\":\\"add_plan\\",\\"summary\\":\\"明天挖矿\\"}]}"}
                  ]},
                  {"id":"fc1","type":"function_call","status":"incomplete","call_id":"c1","name":"search_mods","arguments":""}
                ]}
                """;
        var tr = OpenAiResponsesCodec.toChatCompletionJson(payload, "k");
        assertNull(tr.replayableOutput());
        var parsed = CloudReplyParser.parseCompletionResponse(
                tr.chatCompletionJson(), "m", "k", "你在这儿等我", true, true);
        assertTrue(parsed.toolRequests.isEmpty());
        assertTrue(parsed.memoryUpdates.isEmpty());
        assertEquals(AllowedActionType.NONE, parsed.authorizedAction);

        var parsedFinal = CloudReplyParser.parseCompletionResponse(
                tr.chatCompletionJson(), "m", "k", "总结", false, false);
        AriaProtocolModels.CompanionReplyResponse finalResp = CloudReplyParser.toCompanionReplyResponse(
                turnReq("rf", "总结").withToolContext(TurnToolContext.initial(true, false).withFinalRound(true)),
                parsedFinal, "k");
        assertTrue(finalResp.missingFacts.contains(CloudReplyParser.NOTE_DROPPED_NATIVE_TOOL_CALLS));

        // cancelled / in_progress / queued throw PROVIDER_ERROR reporting the actual status.
        for (String st : List.of("cancelled", "in_progress", "queued")) {
            NativeTurnException ex = assertThrows(NativeTurnException.class, () ->
                    OpenAiResponsesCodec.toChatCompletionJson(
                            "{\"status\":\"" + st + "\",\"output\":[{\"type\":\"function_call\",\"call_id\":\"c1\","
                                    + "\"name\":\"list_dimensions\",\"arguments\":\"{}\"}]}", "k"));
            assertEquals(CloudErrorCategory.PROVIDER_ERROR.errorCode(), ex.errorCode());
            assertTrue(ex.userMessage().contains("status=" + st), ex.userMessage());
        }

        // content_filter incomplete function_call and in_progress function_call are stubbed and never executed/cached.
        var cf = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"incomplete","incomplete_details":{"reason":"content_filter"},"output":[
                  {"type":"message","role":"assistant","content":[{"type":"output_text","text":"{\\"dialogue\\":\\"先停一下。\\",\\"memory_updates\\":[{\\"op\\":\\"add_plan\\",\\"summary\\":\\"x\\"}]}"}]},
                  {"type":"function_call","status":"incomplete","call_id":"c1","name":"search_mods","arguments":"{\\"query\\":\\""}
                ]}
                """, "k");
        assertNull(cf.replayableOutput());
        var cfParsed = CloudReplyParser.parseCompletionResponse(cf.chatCompletionJson(), "m", "k", "hi", false, true);
        assertTrue(cfParsed.toolRequests.isEmpty());
        assertTrue(cfParsed.memoryUpdates.isEmpty());

        var inProg = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"completed","output":[
                  {"id":"m1","type":"message","status":"completed","role":"assistant","content":[{"type":"output_text","text":"稍等"}]},
                  {"id":"fc1","type":"function_call","status":"in_progress","call_id":"c1","name":"list_dimensions","arguments":"{}"}
                ]}
                """, "k");
        assertNull(inProg.replayableOutput());
        assertTrue(CloudReplyParser.parseCompletionResponse(inProg.chatCompletionJson(), "m", "k", "hi", false, true)
                .toolRequests.isEmpty());

        // commentary + final_answer JSON: final_answer parses cleanly without format fallback; replay keeps both.
        var both = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"completed","output":[
                  {"id":"m1","type":"message","status":"completed","role":"assistant","phase":"commentary",
                   "content":[{"type":"output_text","text":"我先整理一下。","annotations":[]}]},
                  {"id":"m2","type":"message","status":"completed","role":"assistant","phase":"final_answer",
                   "content":[{"type":"output_text","text":"{\\"dialogue\\":\\"还有暮色森林。\\",\\"mood\\":\\"calm\\"}","annotations":[]}]}
                ]}
                """, "k");
        assertEquals("还有暮色森林。",
                CloudReplyParser.parseCompletionResponse(both.chatCompletionJson(), "m", "k").dialogue);

        var bothWithCall = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"completed","output":[
                  {"id":"m1","type":"message","status":"completed","role":"assistant","phase":"commentary",
                   "content":[{"type":"output_text","text":"先查一下。","annotations":[]}]},
                  {"id":"m2","type":"message","status":"completed","role":"assistant","phase":"final_answer",
                   "content":[{"type":"output_text","text":"继续。","annotations":[]}]},
                  {"id":"fc1","type":"function_call","status":"completed","call_id":"c1","name":"list_dimensions","arguments":"{}"}
                ]}
                """, "k");
        assertNotNull(bothWithCall.replayableOutput());
        assertEquals(3, bothWithCall.replayableOutput().size());

        // commentary-only message still returns its text.
        var onlyComm = OpenAiResponsesCodec.toChatCompletionJson("""
                {"status":"completed","output":[
                  {"id":"m1","type":"message","status":"completed","role":"assistant","phase":"commentary",
                   "content":[{"type":"output_text","text":"只有旁白。","annotations":[]}]}
                ]}
                """, "k");
        assertEquals("只有旁白。",
                CloudReplyParser.parseCompletionResponse(onlyComm.chatCompletionJson(), "m", "k").dialogue);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void wireTraceRequiresOptInAndCapturesRetriesAndEvidence(boolean verbose) throws Exception {
        String key = "PrivateMixedCase98765";
        String previous = System.setProperty("aria.trace.wire", Boolean.toString(verbose));
        JavaTurnRuntime rt;
        try {
            rt = newRuntime(CloudProviderPreset.OPENAI, "requested-model", key, stubExecutor());
        } finally {
            if (previous == null) System.clearProperty("aria.trace.wire");
            else System.setProperty("aria.trace.wire", previous);
        }
        rt.onSessionChanged(SESSION);
        var trace = rt.turnTracePort();
        trace.setEnabled(true);
        enqueue(chatQueue, 400, errorJson(EXACT_LUNA_MSG + " hidden-error-body", "tools", ""));
        enqueue(responsesQueue, 200, responsesToolCall("rs_private", "never-export-this-blob", "call_x"));
        enqueue(responsesQueue, 200, responsesText("done", "有暮色森林。", 100, 30, 10, 5));
        var reply = rt.submitTurn(turnReq("wire-1", "有哪些维度？ " + key + " " + SESSION.playerUuid()))
                .future().get(10, TimeUnit.SECONDS);
        assertEquals("有暮色森林。", reply.dialogue);
        assertEquals(3, hits.size());
        assertTrue(hits.get(2).body().toString().contains("never-export-this-blob"));
        managers.get(0).clearConfiguration();
        String md = java.nio.file.Files.readString(trace.export(tempDir, SESSION).filePath());
        for (String forbidden : List.of(key, SESSION.playerUuid(), "never-export-this-blob", "hidden-error-body", "rs_private")) {
            assertFalse(md.contains(forbidden), forbidden);
        }
        assertTrue(md.contains("ok:list_dimensions"));
        assertTrue(md.contains("latency_ms"));
        assertTrue(md.contains("prompt=100"));
        for (String expected : List.of("POST /chat/completions", "HTTP 400", "POST /responses", "requested-model",
                "reported_model", "gpt-6-luna", "function_call_output", "instructions",
                "Before prompt trimming", "Tool result list_dimensions", "call_x")) {
            assertEquals(verbose, md.contains(expected), expected);
        }
        if (verbose) assertEquals(2, md.split("POST /responses", -1).length - 1);
        trace.clear(SESSION);
        assertEquals(0, trace.status(SESSION).recordedTurns());
    }

    private OpenAiCompatibleCloudProvider newProvider(CloudProviderPreset preset, String model, String key) {
        CloudProviderConfig cfg = new CloudProviderConfig(preset, baseUrl, model, 10_000, 8_192);
        SessionCredentialStore creds = new SessionCredentialStore();
        creds.setSessionCredential(key, cfg.baseUrl());
        OpenAiCompatibleCloudProvider p = new OpenAiCompatibleCloudProvider(() -> cfg, creds);
        providers.add(p);
        return p;
    }

    private JavaTurnRuntime newRuntime(
            CloudProviderPreset preset, String model, String key, PlanningToolExecutorPort executor) {
        Path cfgPath = tempDir.resolve("cloud-" + managers.size() + ".json");
        CloudConfigManager mgr = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgPath);
        mgr.saveConfiguration(new CloudProviderConfig(preset, baseUrl, model, 10_000, 8_192), key, false);
        managers.add(mgr);
        JavaTurnRuntime rt = mgr.createRuntime();
        rt.setPlanningToolExecutor(executor);
        runtimes.add(rt);
        return rt;
    }

    private static PlanningToolExecutorPort stubExecutor() {
        AtomicInteger seq = new AtomicInteger();
        return new PlanningToolExecutorPort() {
            @Override
            public PlanningLoopConfig loopConfig() {
                return PlanningLoopConfig.defaults();
            }

            @Override
            public List<String> availableToolNames() {
                return PlanningToolRegistry.localToolNames();
            }

            @Override
            public boolean isExternalRetrievalAvailable() {
                return false;
            }

            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
                String txt = "ok:" + request.toolName() + "#" + seq.incrementAndGet();
                return new PlanningToolResult(
                        request.callId(), request.toolName(), true, false, "OK",
                        txt, List.of(), List.of(), List.of(), txt, false);
            }
        };
    }

    private static NativeTurnRequest turnReq(String id, String msg) {
        return NativeTurnRequest.fromCapture(
                id, SESSION, msg, false, MainHandCaptureResult.empty("minecraft:overworld", System.currentTimeMillis()));
    }

    private static String errorJson(String msg, String param, String code) {
        JsonObject err = new JsonObject();
        err.addProperty("message", msg);
        err.addProperty("type", "invalid_request_error");
        if (!param.isEmpty()) err.addProperty("param", param);
        if (!code.isEmpty()) err.addProperty("code", code);
        JsonObject root = new JsonObject();
        root.add("error", err);
        return root.toString();
    }

    private static String responsesText(String id, String text, int inTok, int outTok, int cached, int reasoning) {
        JsonObject part = new JsonObject();
        part.addProperty("type", "output_text");
        part.addProperty("text", text);
        return "{\"id\":\"" + id + "\",\"object\":\"response\",\"model\":\"gpt-6-luna\",\"status\":\"completed\","
                + "\"output\":[{\"id\":\"msg_" + id + "\",\"type\":\"message\",\"role\":\"assistant\",\"content\":["
                + part + "]}],\"usage\":{\"input_tokens\":" + inTok + ",\"output_tokens\":" + outTok
                + ",\"total_tokens\":" + (inTok + outTok)
                + ",\"input_tokens_details\":{\"cached_tokens\":" + cached + "},"
                + "\"output_tokens_details\":{\"reasoning_tokens\":" + reasoning + "}}}";
    }

    private static TurnToolContext ctxWithRound(String callId, boolean finalRound) {
        PlanningToolRequest prevReq = new PlanningToolRequest(callId, "list_dimensions", Map.of(), "");
        PlanningToolResult prevRes = new PlanningToolResult(
                callId, "list_dimensions", true, false, "OK", "overworld", List.of(), List.of(), List.of());
        TurnToolContext ctx = TurnToolContext.initial(true, false)
                .withAppendedRound(new TurnToolContext.ToolRound("", List.of(prevReq), List.of(prevRes), true));
        return finalRound ? ctx.withFinalRound(true) : ctx;
    }

    private static String responsesToolCall(String rsId, String enc, String callId) {
        return "{\"id\":\"r_" + rsId + "\",\"model\":\"gpt-6-luna\",\"status\":\"completed\",\"output\":["
                + "{\"id\":\"" + rsId + "\",\"type\":\"reasoning\",\"summary\":[],\"encrypted_content\":\"" + enc + "\"},"
                + "{\"id\":\"fc_" + rsId + "\",\"type\":\"function_call\",\"status\":\"completed\","
                + "\"call_id\":\"" + callId + "\",\"name\":\"list_dimensions\",\"arguments\":\"{}\"}]}";
    }

    private static String chatText(String text) {
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", text);
        return "{\"id\":\"c\",\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":"
                + msg + "}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}";
    }

    private static void enqueue(Deque<StubReply> q, int status, String body) {
        synchronized (q) {
            q.addLast(new StubReply(status, body));
        }
    }

    private void handle(HttpExchange ex, String path, Deque<StubReply> q) throws IOException {
        String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        hits.add(new RecordedHit(path, JsonParser.parseString(raw).getAsJsonObject()));
        if ("/v1/responses".equals(path)) {
            Runnable hook = onNextResponsesHit.getAndSet(null);
            if (hook != null) {
                hook.run();
            }
        }
        StubReply reply;
        synchronized (q) {
            reply = q.isEmpty() ? new StubReply(500, errorJson("unexpected request to " + path, "", "")) : q.removeFirst();
        }
        byte[] out = reply.body().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(reply.status(), out.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(out);
        }
    }
}
