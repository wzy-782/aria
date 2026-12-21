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
import java.util.ArrayList;
import java.util.Collections;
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

        // Add round 2 and pad player_message so round 1 is dropped atomically and round 2 is compacted (not dropped).
        PlanningToolRequest r2a = new PlanningToolRequest("call_new_1", "read_mod_data", Map.of("mod_id", "m"), "");
        PlanningToolResult res2a = new PlanningToolResult(
                "call_new_1", "read_mod_data", true, false, "OK", "ok",
                List.of(), List.of(), List.of(), "NEW_" + "乙".repeat(7_500), false);
        TurnToolContext.ToolRound round2 = new TurnToolContext.ToolRound("", List.of(r2a), List.of(res2a), true);
        TurnToolContext ctx = TurnToolContext.initial(true, false)
                .withAppendedRound(round1)
                .withAppendedRound(round2)
                .withFinalRound(true);
        int baseBytes = CloudPromptAssembler.CONTEXT_GSON.toJson(
                CloudPromptAssembler.buildTurnRequestPayload(
                        cfg, req("trim-base", "a", HeldItemSnapshot.emptyHand())
                                .withToolContext(TurnToolContext.initial(true, false))))
                .getBytes(StandardCharsets.UTF_8).length;
        // Leave ~8 KB after base payload: round1 must drop, round2 (~22.5 KB full) must compact to 2,000 chars (~6 KB).
        int pad = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES - baseBytes - 8_000;
        JsonObject trimmed = CloudPromptAssembler.buildTurnRequestPayload(
                cfg, req("trim", "a".repeat(pad), HeldItemSnapshot.emptyHand()).withToolContext(ctx));
        int trimmedBytes = CloudPromptAssembler.CONTEXT_GSON.toJson(trimmed).getBytes(StandardCharsets.UTF_8).length;
        assertTrue(trimmedBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
        JsonArray tMsgs = trimmed.getAsJsonArray("messages");
        assertEquals(4, tMsgs.size(), "system + user + round2 assistant + round2 tool (round1 removed atomically)");
        assertEquals("call_new_1", tMsgs.get(3).getAsJsonObject().get("tool_call_id").getAsString());
        assertFalse(trimmed.toString().contains("call_old_1"));
        assertFalse(trimmed.toString().contains("call_old_2"));
        assertTrue(tMsgs.get(3).getAsJsonObject().get("content").getAsString().length() < 2_100);
        assertEquals("none", trimmed.get("tool_choice").getAsString());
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
