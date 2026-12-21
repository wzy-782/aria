package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.planning.tools.PlanningToolRegistry;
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
                "This model is only supported in /v1/responses and not in /v1/chat/completions.", "", ""));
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

        // Responses-only model (did not offer 'none') does NOT downgrade to /chat/completions on a generic 400.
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

        // Cache key excludes raw API key and differs across keys.
        String k1 = OpenAiResponsesCodec.outputCacheKey("ep|m", "secret-key-A", "r1", List.of("c1"));
        String k2 = OpenAiResponsesCodec.outputCacheKey("ep|m", "secret-key-B", "r1", List.of("c1"));
        assertNotEquals(k1, k2);
        assertFalse(k1.contains("secret-key-A"));

        // Synthetic fallback omits `id` and `reasoning`; atomic trim never orphans rs_ from fc_ or output.
        JsonObject chat = JsonParser.parseString("""
                {"model":"gpt-6-luna","max_completion_tokens":1000,"reasoning_effort":"low","messages":[
                  {"role":"system","content":"sys"},
                  {"role":"user","content":"q"},
                  {"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"list_dimensions","arguments":"{}"}}]},
                  {"role":"tool","tool_call_id":"c1","content":"out1"},
                  {"role":"assistant","content":null,"tool_calls":[{"id":"c2","type":"function","function":{"name":"list_dimensions","arguments":"{}"}}]},
                  {"role":"tool","tool_call_id":"c2","content":"out2"}
                ]}
                """).getAsJsonObject();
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
        JsonObject trimmed = OpenAiResponsesCodec.toResponsesRequest(
                chat, ids -> ids.equals(List.of("c1")) ? raw1 : raw2, 2_000);
        String trimmedStr = trimmed.toString();
        assertFalse(trimmedStr.contains("rs_1") || trimmedStr.contains("fc_1") || trimmedStr.contains("c1"));
        assertTrue(trimmedStr.contains("rs_2") && trimmedStr.contains("fc_2") && trimmedStr.contains("out2"));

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
