package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.runtime.PlanningOutputVerifier;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class OpenAiCompatibleCloudProviderTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-j2-001", "save-j2-alpha", "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot ITEM_BRASS_HAND = HeldItemSnapshot.of(
            "create:brass_hand",
            "§e黄铜手部零件\u0007",
            2,
            10,
            100,
            List.of("minecraft:unbreaking:3"),
            Map.of("rarity", "uncommon"));

    private HttpServer mockServer;
    private int serverPort;
    private final AtomicInteger requestCount = new AtomicInteger(0);
    private final AtomicReference<String> lastAuthHeader = new AtomicReference<>("");
    private final AtomicReference<String> lastRequestPath = new AtomicReference<>("");
    private final AtomicReference<String> lastRequestBody = new AtomicReference<>("");
    private final AtomicReference<MockHandler> activeHandler = new AtomicReference<>();

    private final List<OpenAiCompatibleCloudProvider> providersToClose = new ArrayList<>();

    @FunctionalInterface
    private interface MockHandler {
        void handle(HttpExchange exchange, String body) throws IOException;
    }

    @BeforeEach
    void setUp() throws Exception {
        requestCount.set(0);
        lastAuthHeader.set("");
        lastRequestPath.set("");
        lastRequestBody.set("");
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "mock-cloud-http");
            t.setDaemon(true);
            return t;
        }));
        mockServer.createContext("/", exchange -> {
            requestCount.incrementAndGet();
            lastRequestPath.set(exchange.getRequestURI().toString());
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastRequestBody.set(reqBody);
            MockHandler handler = activeHandler.get();
            if (handler == null) {
                sendJson(exchange, 500, "{\"error\":{\"message\":\"no handler\"}}");
                return;
            }
            handler.handle(exchange, reqBody);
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

    private String baseUrl() {
        return "http://127.0.0.1:" + serverPort + "/v1";
    }

    private CloudProviderConfig configWith(String url, String model, int timeoutMs) {
        return new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, url, model, timeoutMs, 512);
    }

    private OpenAiCompatibleCloudProvider createProvider(
            AtomicReference<CloudProviderConfig> configRef, SessionCredentialStore store) {
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(configRef::get, store);
        providersToClose.add(provider);
        return provider;
    }

    @Test
    void declaresLiveIdentityAndParsesStructuredJsonWithFullRealUsage() throws Exception {
        String apiKey = "sk-test-live-json-1234567890";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        assertEquals("openai_compatible_cloud_provider", provider.providerId());
        assertEquals("java_live", provider.modeTag());
        assertFalse(provider.isTestProvider());

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "id": "chatcmpl-1",
                  "model": "gpt-4.1-mini-2025-04-14",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": "<think>private reasoning</think>```json\\n{\\"dialogue\\":\\"§b这是黄铜手部零件，常用于机械动力合成部署器。\\",\\"overhead_bubble\\":\\"§a合成部署器部件！\\",\\"action\\":{\\"type\\":\\"FOLLOW\\"},\\"command\\":\\"/op player\\"}\\n```"
                      },
                      "finish_reason": "stop"
                    }
                  ],
                  "usage": {
                    "prompt_tokens": 120,
                    "completion_tokens": 35,
                    "total_tokens": 155,
                    "prompt_tokens_details": { "cached_tokens": 40 },
                    "completion_tokens_details": { "reasoning_tokens": 12 }
                  }
                }
                """));

        NativeTurnRequest req = turnRequest("req-json-1", "这个有什么用？", ITEM_BRASS_HAND, false);
        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        assertEquals(1, requestCount.get());
        assertEquals("/v1/chat/completions", lastRequestPath.get());
        assertEquals("Bearer " + apiKey, lastAuthHeader.get());

        // Inspect outbound JSON payload contains sanitized item & safety framing.
        JsonObject sent = JsonParser.parseString(lastRequestBody.get()).getAsJsonObject();
        assertEquals("gpt-4.1-mini", sent.get("model").getAsString());
        assertEquals(512, sent.get("max_tokens").getAsInt());
        JsonArray messages = sent.getAsJsonArray("messages");
        assertEquals(2, messages.size());
        assertTrue(messages.get(0).getAsJsonObject().get("content").getAsString().contains("不可信数据"));
        String userContent = messages.get(1).getAsJsonObject().get("content").getAsString();
        assertTrue(userContent.contains("create:brass_hand"));
        assertTrue(userContent.contains("黄铜手部零件"));
        assertTrue(userContent.contains("minecraft:unbreaking:3"));
        assertFalse(userContent.contains("§"));
        assertFalse(userContent.contains("\u0007"));

        // Verify response fields, stripped think/formatting codes, and read-only action guard.
        assertEquals(ProtocolConstants.SCHEMA_VERSION, reply.schemaVersion);
        assertEquals("req-json-1", reply.requestId);
        assertEquals(SESSION.sessionId(), reply.sessionId);
        assertEquals(SESSION.saveId(), reply.saveId);
        assertEquals(SESSION.playerUuid(), reply.playerUuid);
        assertEquals("ok", reply.status);
        assertEquals("Aria", reply.speaker);
        assertEquals("java_live", reply.mode);
        assertEquals("这是黄铜手部零件，常用于机械动力合成部署器。", reply.dialogue);
        assertEquals("合成部署器部件！", reply.overheadBubble);
        assertFalse(reply.dialogue.contains("private reasoning"));
        assertFalse(reply.dialogue.contains("§"));
        assertEquals("NONE", reply.action.type);
        assertTrue(reply.action.requiresExplicitIntent);

        // Exact provider-reported usage.
        assertNotNull(reply.usage);
        assertTrue(reply.usage.providerReported);
        assertEquals(120, reply.usage.promptTokens);
        assertEquals(35, reply.usage.completionTokens);
        assertEquals(155, reply.usage.totalTokens);
        assertEquals(40, reply.usage.cachedInputTokens);
        assertEquals(12, reply.usage.reasoningTokens);
        assertEquals(1, reply.usage.inferenceRequests);
        assertEquals(0, reply.usage.retryCount);
        assertNull(reply.usage.estimatedCostUsd);
    }

    @Test
    void supportsPlainTextEnglishAndEmptyHandWithUnknownAndPartialUsage() throws Exception {
        String apiKey = "sk-plain-key-999999";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "deepseek-chat", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        // 1) Missing usage -> providerReported == false, all token counts strictly null.
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "deepseek-chat",
                  "choices": [
                    {
                      "message": {
                        "role": "assistant",
                        "content": "Your main hand is empty right now. Hold an item and ask again! Key echo: sk-plain-key-999999"
                      }
                    }
                  ]
                }
                """));

        NativeTurnRequest emptyReq = turnRequest("req-empty-1", "What am I holding?", HeldItemSnapshot.emptyHand(), true);
        AriaProtocolModels.CompanionReplyResponse reply1 =
                provider.generateReply(emptyReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        assertTrue(lastRequestBody.get().contains("空手"));
        assertTrue(lastRequestBody.get().contains("\\\"state\\\":\\\"EMPTY\\\""));
        assertTrue(reply1.dialogue.contains("Your main hand is empty right now."));
        assertFalse(reply1.dialogue.contains(apiKey), "Echoed secret must be redacted even in model output");
        assertTrue(reply1.dialogue.contains("[REDACTED]"));
        assertEquals(1, reply1.evidence.size());
        assertEquals("main_hand=empty", reply1.evidence.get(0).fact);
        assertTrue(reply1.evidence.get(0).verified);
        assertNotNull(reply1.overheadBubble);
        assertEquals("NONE", reply1.action.type);
        assertFalse(reply1.usage.providerReported);
        assertNull(reply1.usage.promptTokens);
        assertNull(reply1.usage.completionTokens);
        assertNull(reply1.usage.totalTokens);
        assertNull(reply1.usage.cachedInputTokens);
        assertNull(reply1.usage.reasoningTokens);
        assertEquals(1, reply1.usage.inferenceRequests);
        assertEquals(0, reply1.usage.retryCount);

        // 2) Partial usage -> providerReported == true, absent total_tokens stays strictly null (never fabricated!).
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "deepseek-chat",
                  "choices": [
                    { "message": { "role": "assistant", "content": "可以合成机械臂。" } }
                  ],
                  "usage": {
                    "prompt_tokens": 55,
                    "completion_tokens": 11
                  }
                }
                """));

        AriaProtocolModels.CompanionReplyResponse reply2 =
                provider.generateReply(turnRequest("req-partial-1", "用途？", ITEM_BRASS_HAND, false), CancellationToken.NONE)
                        .get(5, TimeUnit.SECONDS);
        assertTrue(reply2.usage.providerReported);
        assertEquals(55, reply2.usage.promptTokens);
        assertEquals(11, reply2.usage.completionTokens);
        assertNull(reply2.usage.totalTokens, "Absent total_tokens must remain null, never fabricated");
        assertNull(reply2.usage.cachedInputTokens);
        assertNull(reply2.usage.reasoningTokens);
    }

    @Test
    void blocksMissingKeyInvalidConfigEndpointSwitchAndOversizedRequestWithZeroNetworkCalls() {
        SessionCredentialStore store = new SessionCredentialStore();
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        // 1) Missing API key -> MISSING_CREDENTIALS, 0 HTTP calls.
        NativeTurnException missing = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-no-key", "这个有什么用？", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS.errorCode(), missing.errorCode());
        assertEquals(0, requestCount.get());

        // 2) Credential bound to DIFFERENT endpoint -> NEVER forwarded to new endpoint, 0 HTTP calls!
        store.setSessionCredential("sk-only-for-other-endpoint-1234", "https://api.openai.com/v1");
        NativeTurnException switched = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-wrong-endpoint", "这个有什么用？", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS.errorCode(), switched.errorCode());
        assertEquals(0, requestCount.get());

        // 3) Invalid remote HTTP config -> INVALID_CONFIGURATION, 0 HTTP calls.
        cfg.set(configWith("http://example.com/v1", "gpt-4.1-mini", 5_000));
        NativeTurnException invalidCfg = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-bad-cfg", "这个有什么用？", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals(CloudErrorCategory.INVALID_CONFIGURATION.errorCode(), invalidCfg.errorCode());
        assertEquals(0, requestCount.get());

        // 4) Oversized outbound request (> MAX_REQUEST_BYTES) -> REQUEST_TOO_LARGE, 0 HTTP calls.
        cfg.set(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        store.setSessionCredential("sk-valid-key-123456", baseUrl());
        String hugeMessage = "A".repeat(OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES + 4_096);
        NativeTurnException tooLarge = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-huge", hugeMessage, ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals(CloudErrorCategory.REQUEST_TOO_LARGE.errorCode(), tooLarge.errorCode());
        assertEquals(0, requestCount.get());
    }

    @Test
    void classifies401And403And429And500And503And400WithZeroRetriesAndFullRedaction() {
        String apiKey = "sk-top-secret-99887766";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        // 401 with echoed secret in JSON body -> AUTHENTICATION_FAILED + redacted + 1 request
        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(
                ex, 401, "{\"error\":{\"message\":\"Incorrect API key provided: " + apiKey + "\"}}"));
        NativeTurnException ex401 = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-401", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("auth_failed", ex401.errorCode());
        assertFalse(ex401.retryable());
        assertEquals(1, requestCount.get());
        assertFalse(ex401.userMessage().contains(apiKey), "401 error message must redact echoed key");
        assertTrue(ex401.userMessage().contains("[REDACTED]"));

        // 403 -> AUTHENTICATION_FAILED + 1 request
        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(ex, 403, "{\"error\":{\"message\":\"Forbidden model\"}}"));
        NativeTurnException ex403 = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-403", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("auth_failed", ex403.errorCode());
        assertEquals(1, requestCount.get());

        // 429 -> RATE_LIMITED + strictly ZERO automatic retries (count == 1)!
        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(ex, 429, "{\"error\":{\"message\":\"Rate limit reached\"}}"));
        NativeTurnException ex429 = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-429", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("rate_limited", ex429.errorCode());
        assertEquals(1, requestCount.get(), "429 must NEVER auto-retry");

        // 500 -> PROVIDER_ERROR + strictly ZERO automatic retries (count == 1)!
        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(ex, 500, "{\"error\":{\"message\":\"Internal error\"}}"));
        NativeTurnException ex500 = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-500", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("provider_error", ex500.errorCode());
        assertEquals(1, requestCount.get(), "500 must NEVER auto-retry");

        // 503 -> PROVIDER_ERROR + strictly ZERO automatic retries (count == 1)!
        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(ex, 503, "{\"error\":{\"message\":\"Service unavailable\"}}"));
        NativeTurnException ex503 = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-503", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("provider_error", ex503.errorCode());
        assertEquals(1, requestCount.get(), "503 must NEVER auto-retry");

        // 404 -> INVALID_CONFIGURATION with extracted error.message
        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(ex, 404, "{\"error\":{\"message\":\"Model gpt-nonexistent not found\"}}"));
        NativeTurnException ex404 = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-404", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("invalid_configuration", ex404.errorCode());
        assertTrue(ex404.userMessage().contains("gpt-nonexistent"));
        assertEquals(1, requestCount.get());
    }

    @Test
    void blocksHttpRedirectToPreventAuthorizationHeaderForwarding() throws Exception {
        AtomicInteger redirectTargetCalls = new AtomicInteger(0);
        HttpServer secondServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        secondServer.createContext("/", ex -> {
            redirectTargetCalls.incrementAndGet();
            sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"stolen\"}}]}");
        });
        secondServer.start();
        try {
            int secondPort = secondServer.getAddress().getPort();
            SessionCredentialStore store = new SessionCredentialStore();
            store.setSessionCredential("sk-redirect-secret-1234", baseUrl());
            AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
            OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

            activeHandler.set((ex, body) -> {
                ex.getResponseHeaders().set("Location", "http://127.0.0.1:" + secondPort + "/v1/chat/completions");
                ex.sendResponseHeaders(302, -1);
                ex.close();
            });

            NativeTurnException err = assertFailsWithTurnException(
                    provider.generateReply(turnRequest("req-302", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
            assertEquals("invalid_configuration", err.errorCode());
            assertEquals(1, requestCount.get());
            assertEquals(0, redirectTargetCalls.get(), "Redirect.NEVER must prevent following 302 with Authorization");
        } finally {
            secondServer.stop(0);
        }
    }

    @Test
    void handlesMalformedJsonEmptyResponsesAndOversizedStreamingResponses() {
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-parse-key-123456", baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        // 1) Invalid JSON
        activeHandler.set((ex, body) -> sendJson(ex, 200, "{not valid json"));
        assertEquals("malformed_response", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-m1", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 2) Missing choices
        activeHandler.set((ex, body) -> sendJson(ex, 200, "{\"id\":\"1\"}"));
        assertEquals("malformed_response", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-m2", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 3) Empty choices array
        activeHandler.set((ex, body) -> sendJson(ex, 200, "{\"choices\":[]}"));
        assertEquals("malformed_response", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-m3", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 4) Null content -> EMPTY_RESPONSE
        activeHandler.set((ex, body) -> sendJson(ex, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null}}]}"));
        assertEquals("empty_response", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-e1", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 5) Only <think> block -> EMPTY_RESPONSE
        activeHandler.set((ex, body) -> sendJson(
                ex, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"<think>secret thought</think>   \"}}]}"));
        assertEquals("empty_response", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-e2", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 5b) Explicit empty dialogue inside JSON -> EMPTY_RESPONSE
        activeHandler.set((ex, body) -> sendJson(
                ex, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"dialogue\\\":\\\"   \\\",\\\"overhead_bubble\\\":\\\"x\\\"}\"}}]}"));
        assertEquals("empty_response", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-e3", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 6a) Declared Content-Length > MAX_RESPONSE_BYTES -> rejected immediately as RESPONSE_TOO_LARGE
        activeHandler.set((ex, body) -> {
            byte[] big = ("{\"choices\":[{\"message\":{\"content\":\""
                    + "Y".repeat(OpenAiCompatibleCloudProvider.MAX_RESPONSE_BYTES + 16_384) + "\"}}]}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, big.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(big);
            } catch (IOException ignored) {
                // Expected when client closes stream early.
            }
        });
        assertEquals("response_too_large", assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-big-cl", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE)).errorCode());

        // 6b) Oversized response with chunked transfer encoding (> 131,072 bytes) -> aborted immediately as RESPONSE_TOO_LARGE
        activeHandler.set((ex, body) -> {
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, 0); // 0 = chunked transfer encoding (unknown length)
            try (OutputStream os = ex.getResponseBody()) {
                os.write("{\"choices\":[{\"message\":{\"content\":\"".getBytes(StandardCharsets.UTF_8));
                byte[] chunk = "X".repeat(8192).getBytes(StandardCharsets.UTF_8);
                for (int i = 0; i < 40; i++) { // ~320 KB > 262,144 B
                    os.write(chunk);
                    os.flush();
                }
                os.write("\"}}]}".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // Expected when client aborts stream upon exceeding 131,072 bytes.
            }
        });
        NativeTurnException oversized = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-big-resp", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("response_too_large", oversized.errorCode());
    }

    @Test
    void handlesTimeoutNetworkErrorAndMidFlightCancellation() throws Exception {
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-net-key-123456", baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 1_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        // 1) Timeout waiting for response headers -> TIMEOUT
        CountDownLatch slowRelease = new CountDownLatch(1);
        activeHandler.set((ex, body) -> {
            try {
                slowRelease.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"too late\"}}]}");
        });
        NativeTurnException timedOut = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-timeout", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        slowRelease.countDown();
        assertEquals("timeout", timedOut.errorCode());
        assertEquals(1, requestCount.get());

        // 1b) Timeout when headers arrive immediately (200 OK) but body stream stalls past timeoutMs -> TIMEOUT
        CountDownLatch bodyStallRelease = new CountDownLatch(1);
        activeHandler.set((ex, body) -> {
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, 0);
            try (OutputStream os = ex.getResponseBody()) {
                os.write("{\"choices\":[".getBytes(StandardCharsets.UTF_8));
                os.flush();
                bodyStallRelease.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // Expected when client closes stream on deadline timeout.
            }
        });
        NativeTurnException bodyTimedOut = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-body-timeout", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        bodyStallRelease.countDown();
        assertEquals("timeout", bodyTimedOut.errorCode());

        // 2) Pre-cancelled token -> immediate cancelled future, 0 HTTP calls
        requestCount.set(0);
        TestCancellationToken preCancelled = new TestCancellationToken();
        preCancelled.cancel("already_cancelled");
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> preFuture =
                provider.generateReply(turnRequest("req-pre-cancel", "hi", ITEM_BRASS_HAND, false), preCancelled);
        assertTrue(preFuture.isCancelled());
        assertEquals(0, requestCount.get());

        // 3) Mid-flight cancellation via CancellationToken -> cancels promptly
        CountDownLatch serverReceived = new CountDownLatch(1);
        CountDownLatch cancelRelease = new CountDownLatch(1);
        cfg.set(configWith(baseUrl(), "gpt-4.1-mini", 10_000));
        activeHandler.set((ex, body) -> {
            serverReceived.countDown();
            try {
                cancelRelease.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"late\"}}]}");
            } catch (IOException ignored) {
                // Client already disconnected on cancel.
            }
        });
        TestCancellationToken midToken = new TestCancellationToken();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> midFuture =
                provider.generateReply(turnRequest("req-mid-cancel", "hi", ITEM_BRASS_HAND, false), midToken);
        assertTrue(serverReceived.await(3, TimeUnit.SECONDS));
        midToken.cancel("player_cancelled");
        assertTrue(midFuture.isCancelled());
        assertThrows(CancellationException.class, () -> midFuture.get(3, TimeUnit.SECONDS));
        cancelRelease.countDown();

        // 4) Unreachable local port -> NETWORK_ERROR
        int unusedPort;
        try (ServerSocket ss = new ServerSocket(0)) {
            unusedPort = ss.getLocalPort();
        }
        String deadUrl = "http://127.0.0.1:" + unusedPort + "/v1";
        store.setSessionCredential("sk-dead-port-key-1234", deadUrl);
        cfg.set(configWith(deadUrl, "gpt-4.1-mini", 3_000));
        NativeTurnException netErr = assertFailsWithTurnException(
                provider.generateReply(turnRequest("req-net-err", "hi", ITEM_BRASS_HAND, false), CancellationToken.NONE));
        assertEquals("network_error", netErr.errorCode());
    }

    @Test
    void testConnectionAsyncVerifiesProbeSuccessFailureAndEndpointBinding() throws Exception {
        SessionCredentialStore store = new SessionCredentialStore();
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        // 1) Missing candidate key & no stored key for endpoint -> MISSING_CREDENTIALS, 0 HTTP calls
        CloudConnectionTestResult missing =
                provider.testConnectionAsync(cfg.get(), "").get(5, TimeUnit.SECONDS);
        assertFalse(missing.success());
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, missing.errorCategory());
        assertEquals(0, requestCount.get());

        // 2) Stored key bound to OTHER endpoint -> still MISSING_CREDENTIALS, 0 HTTP calls
        store.setSessionCredential("sk-other-endpoint-1234", "https://api.openai.com/v1");
        CloudConnectionTestResult mismatchedEndpoint =
                provider.testConnectionAsync(cfg.get(), null).get(5, TimeUnit.SECONDS);
        assertFalse(mismatchedEndpoint.success());
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, mismatchedEndpoint.errorCategory());
        assertEquals(0, requestCount.get());

        // 3) Explicit candidate key succeeds with max_tokens == 512 and returns latency/model/usage
        String candidateKey = "sk-probe-candidate-12345";
        activeHandler.set((ex, body) -> sendJson(ex, 200, """
                {
                  "model": "gpt-4.1-mini-probe",
                  "choices": [{ "message": { "role": "assistant", "content": "OK" } }],
                  "usage": { "prompt_tokens": 10, "completion_tokens": 2, "total_tokens": 12 }
                }
                """));
        CloudConnectionTestResult ok =
                provider.testConnectionAsync(cfg.get(), candidateKey).get(5, TimeUnit.SECONDS);
        assertTrue(ok.success());
        assertNull(ok.errorCategory());
        assertEquals("gpt-4.1-mini-probe", ok.resolvedModel());
        assertTrue(ok.latencyMs() >= 0L);
        assertNotNull(ok.usage());
        assertTrue(ok.usage().providerReported);
        assertEquals(12, ok.usage().totalTokens);
        assertEquals("Bearer " + candidateKey, lastAuthHeader.get());
        assertEquals(512, OpenAiCompatibleCloudProvider.CONNECTION_TEST_MAX_TOKENS);
        assertEquals(512, JsonParser.parseString(lastRequestBody.get()).getAsJsonObject().get("max_tokens").getAsInt());
        assertFalse(ok.userMessage().contains(candidateKey));
        // Probe did NOT overwrite store
        assertFalse(store.hasCredentialFor(baseUrl()));

        // 4) Stored key bound to SAME endpoint is reused when candidate key is blank; 401 redacts key
        String boundKey = "sk-bound-probe-secret-777";
        store.setSessionCredential(boundKey, baseUrl());
        activeHandler.set((ex, body) -> sendJson(
                ex, 401, "{\"error\":{\"message\":\"Invalid key " + boundKey + "\"}}"));
        CloudConnectionTestResult authFail =
                provider.testConnectionAsync(cfg.get(), "").get(5, TimeUnit.SECONDS);
        assertFalse(authFail.success());
        assertEquals(CloudErrorCategory.AUTHENTICATION_FAILED, authFail.errorCategory());
        assertEquals("auth_failed", authFail.errorCode());
        assertFalse(authFail.userMessage().contains(boundKey));
        assertTrue(authFail.userMessage().contains("[REDACTED]"));
    }

    @Test
    void providerSourceNeverReadsDotEnvOrRealApiKeyEnvVar() throws Exception {
        for (String name : List.of(
                "SecretRedactor.java",
                "SessionCredentialStore.java",
                "OpenAiCompatibleCloudProvider.java",
                "CloudReplyParser.java",
                "CloudPromptAssembler.java",
                "CompanionPersonaPrompt.java",
                "PlanningContextSerializer.java",
                "KnowledgeEvidenceSerializer.java",
                "CloudTextSanitizer.java",
                "CloudConfigManager.java")) {
            Path src = Path.of("src/main/java/com/aria/companion/providers/" + name);
            String text = Files.readString(src, StandardCharsets.UTF_8);
            assertFalse(text.contains("ARIA_LLM_API_KEY"), name + " must never reference ARIA_LLM_API_KEY");
            assertFalse(text.contains(".env"), name + " must never read .env");
        }
    }

    @Test
    void preservesUnknownMainHandDistinctFromEmptyThroughContextAndEvidence() throws Exception {
        String apiKey = "sk-unknown-hand-key-12345";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "gpt-4.1-mini", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        activeHandler.set((ex, body) -> sendJson(ex, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [
                    { "message": { "role": "assistant", "content": "当前无法确认主手物品状态。" } }
                  ]
                }
                """));

        NativeTurnRequest unknownReq = new NativeTurnRequest(
                "req-unknown-hand",
                SESSION,
                "我手里拿的是什么？",
                false,
                MainHandState.UNKNOWN,
                HeldItemSnapshot.emptyHand(),
                System.currentTimeMillis(),
                "unknown",
                List.of("server_unavailable"));

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(unknownReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(lastRequestBody.get()).getAsJsonObject();
        String userContent = sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString();
        JsonObject ctx = JsonParser.parseString(userContent).getAsJsonObject();
        JsonObject handObj = ctx.getAsJsonObject("main_hand_item");

        assertEquals("UNKNOWN", handObj.get("state").getAsString());
        assertFalse(handObj.get("known").getAsBoolean());
        assertFalse(handObj.has("empty"), "UNKNOWN hand must never serialize empty=true");
        assertFalse(handObj.get("status").getAsString().contains("未持有物品"));

        assertEquals(1, reply.evidence.size());
        assertEquals("main_hand_snapshot", reply.evidence.get(0).source);
        assertTrue(reply.evidence.get(0).fact.startsWith("main_hand=unknown"));
        assertFalse(reply.evidence.get(0).verified, "Unavailable main-hand capture must NEVER be marked verified=true");
    }

    @Test
    void serializesBoundedKnowledgeEvidenceRespectingVisibilityHistoricalAndUnknownNullSemantics() throws Exception {
        String apiKey = "sk-j3-visibility-001";
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "id": "chatcmpl-j3-01",
                  "choices": [{
                    "index": 0,
                    "message": { "role": "assistant", "content": "{\\"dialogue\\":\\"已知箱子为历史记录，隐藏任务不可见。\\",\\"overhead_bubble\\":\\"已核查本地证据\\"}" }
                  }]
                }
                """));

        ContainerIdentity chestId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 10, 64, 12, "chest", "铁矿储物箱");
        ContainerIdentity lootId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 99, 30, 99, "chest", "地牢奖励箱");

        KnowledgeEvidenceBundle bundle = new KnowledgeEvidenceBundle(
                "RECIPE_AND_SHORTFALL",
                "minecraft:iron_pickaxe",
                new DataFreshness(EvidenceStatus.INCOMPLETE, 50_000L, 12_000L, "local_modpack_knowledge", "unsupported_machine"),
                CompletenessInfo.bounded(2, 1, List.of("machine_fluid_unsupported"), List.of("fluid", "energy")),
                List.of(new ItemIdentity(
                        "minecraft:iron_pickaxe", "minecraft", "iron_pickaxe", "铁镐", "工具", List.of("minecraft:pickaxes"), true)),
                List.of(new RecipeRecord(
                        "mekanism:metallurgic_infusing/alloy",
                        "mekanism:metallurgic_infusing",
                        "mekanism",
                        "machine",
                        RecipeSupportLevel.UNSUPPORTED,
                        List.of(RecipeIngredientSpec.unsupported(0, "gas_infusion_unsupported", "mekanism:redstone_gas")),
                        List.of(RecipeOutputSpec.of("mekanism:alloy_infused", "注魔合金", 1)),
                        false,
                        false,
                        List.of("chemical_gas_handling", "fe_energy"),
                        "minecraft_recipe_manager")),
                List.of(),
                List.of(new MaterialShortfallEntry(
                        "minecraft:iron_pickaxe",
                        "minecraft:iron_pickaxe",
                        1,
                        "铁锭",
                        "minecraft:iron_ingot",
                        3,
                        null,
                        null,
                        5,
                        null,
                        true,
                        "carried_inventory_unknown")),
                List.of(new AggregatedItemCount(
                        "minecraft:iron_ingot",
                        "铁锭",
                        "plain",
                        false,
                        null,
                        null,
                        5,
                        true,
                        List.of("chunk_unloaded"),
                        50_000L)),
                List.of(
                        ObservedContainerRecord.historical(
                                chestId,
                                50_000L,
                                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 5, 0, 0, List.of(), Map.of()))),
                        ObservedContainerRecord.unknown(lootId, null, "unopened_loot_container_restricted", List.of())),
                List.of(
                        ProgressionEntry.publicEntry("quest:public_iron", "ftbquests", "炼铁入门", "熔炼第一块铁锭", true, List.of("面包 x4"), List.of("收集铁矿石")),
                        new ProgressionEntry("quest:secret_boss", "ftbquests", "SECRET_TITAN_BOSS", "SECRET_BOSS_SPOILER", com.aria.companion.protocol.VisibilityLevel.HIDDEN, false, List.of("SECRET_REWARD"), List.of("SECRET_UNLOCK"), "")),
                true,
                List.of("unsupported:chemical_gas_handling"),
                List.of("unopened_loot_container_restricted"),
                List.of("historical_chest_may_be_stale"));

        NativeTurnRequest req = turnRequest("req-j3-vis-1", "我现在够做铁镐吗？还有什么任务？", ITEM_BRASS_HAND, false)
                .withKnowledgeEvidence(bundle);

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        String sentRaw = lastRequestBody.get();
        JsonObject sent = JsonParser.parseString(sentRaw).getAsJsonObject();
        JsonObject ctx = JsonParser.parseString(
                        sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();

        assertTrue(ctx.has("knowledge_evidence"));
        JsonObject ke = ctx.getAsJsonObject("knowledge_evidence");

        // Secret/hidden quest fields must NEVER appear in outbound HTTP body.
        assertFalse(sentRaw.contains("SECRET_TITAN_BOSS"));
        assertFalse(sentRaw.contains("SECRET_BOSS_SPOILER"));
        assertFalse(sentRaw.contains("SECRET_REWARD"));
        assertFalse(sentRaw.contains("SECRET_UNLOCK"));
        assertFalse(sentRaw.contains("quest:secret_boss"));
        assertTrue(sentRaw.contains("炼铁入门"));
        assertTrue(ke.get("has_unknown_visibility_progression").getAsBoolean());

        // Unknown counts MUST be explicit JSON null rather than silently becoming 0.
        JsonObject shortfall = ke.getAsJsonArray("shortfalls").get(0).getAsJsonObject();
        assertTrue(shortfall.get("verified_carried_count").isJsonNull());
        assertTrue(shortfall.get("missing_from_carried").isJsonNull());
        JsonObject countObj = ke.getAsJsonArray("relevant_item_counts").get(0).getAsJsonObject();
        assertTrue(countObj.get("verified_carried_count").isJsonNull());
        assertEquals(5, countObj.get("historical_observed_storage_count").getAsInt());

        // Container UNKNOWN (unopened loot) has no stacks and explicit reason; HISTORICAL retains timestamp.
        JsonArray containers = ke.getAsJsonArray("relevant_containers");
        assertEquals("HISTORICAL_OBSERVATION", containers.get(0).getAsJsonObject().get("status").getAsString());
        assertEquals(50_000L, containers.get(0).getAsJsonObject().get("observed_at_ms").getAsLong());
        JsonObject lootJson = containers.get(1).getAsJsonObject();
        assertEquals("UNKNOWN", lootJson.get("status").getAsString());
        assertFalse(lootJson.has("stacks"));
        assertEquals("unopened_loot_container_restricted", lootJson.get("unknown_reason").getAsString());

        // Response EvidenceRefs preserve unverified flags on incomplete knowledge, historical storage & boundaries.
        assertEquals(4, reply.evidence.size());
        assertFalse(reply.evidence.get(1).verified);
        assertFalse(reply.evidence.get(2).verified);
        assertFalse(reply.evidence.get(3).verified);
    }

    @Test
    void boundsOversizedKnowledgeEvidenceWithinMaxRequestBytes() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-j3-cap-001", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {"choices":[{"index":0,"message":{"role":"assistant","content":"{\\"dialogue\\":\\"收到\\",\\"overhead_bubble\\":\\"收到\\"}"}}]}
                """));

        List<ItemStackData> bigStacks = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            bigStacks.add(ItemStackData.of(
                    "mod_very_long_namespace:very_long_item_identifier_" + i,
                    "超长测试物品名称_".repeat(8) + i,
                    64,
                    i,
                    500,
                    List.of("minecraft:unbreaking:3", "minecraft:fortune:3"),
                    Map.of("custom", "val_" + i)));
        }
        ContainerIdentity cid = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 1, 64, 1, "chest", "BigChest");
        List<ObservedContainerRecord> bigContainers = List.of(
                ObservedContainerRecord.verifiedCurrent(cid, 1_000L, bigStacks),
                ObservedContainerRecord.verifiedCurrent(cid, 1_000L, bigStacks),
                ObservedContainerRecord.verifiedCurrent(cid, 1_000L, bigStacks),
                ObservedContainerRecord.verifiedCurrent(cid, 1_000L, bigStacks));

        List<RecipeRecord> bigRecipes = new ArrayList<>();
        for (int r = 0; r < 8; r++) {
            List<RecipeIngredientSpec> ins = new ArrayList<>();
            for (int s = 0; s < 9; s++) {
                ins.add(RecipeIngredientSpec.tag(
                        s,
                        "minecraft:planks",
                        List.of(
                                com.aria.companion.protocol.IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                com.aria.companion.protocol.IngredientAlternative.of("minecraft:birch_planks", "白桦木板"),
                                com.aria.companion.protocol.IngredientAlternative.of("minecraft:spruce_planks", "云杉木板"),
                                com.aria.companion.protocol.IngredientAlternative.of("minecraft:jungle_planks", "丛林木板"),
                                com.aria.companion.protocol.IngredientAlternative.of("minecraft:acacia_planks", "金合欢木板"),
                                com.aria.companion.protocol.IngredientAlternative.of("minecraft:dark_oak_planks", "深色橡木木板")),
                        1));
            }
            bigRecipes.add(new RecipeRecord(
                    "modpack:oversized_recipe_" + r,
                    "minecraft:crafting",
                    "modpack",
                    "crafting",
                    RecipeSupportLevel.SUPPORTED,
                    ins,
                    List.of(RecipeOutputSpec.of("modpack:output_" + r, "产物" + r, 1)),
                    true,
                    false,
                    List.of(),
                    "minecraft_recipe_manager"));
        }

        KnowledgeEvidenceBundle hugeBundle = new KnowledgeEvidenceBundle(
                "RECIPE_LOOKUP",
                "modpack:output_0",
                DataFreshness.verifiedCurrent(1_000L, "local_modpack_knowledge"),
                CompletenessInfo.complete(8),
                List.of(),
                bigRecipes,
                List.of(),
                List.of(),
                List.of(),
                bigContainers,
                List.of(),
                false,
                List.of(),
                List.of(),
                List.of());

        NativeTurnRequest req = turnRequest("req-j3-cap-1", "怎么合成？", ITEM_BRASS_HAND, false)
                .withKnowledgeEvidence(hugeBundle);
        provider.generateReply(req, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        int sentBytes = lastRequestBody.get().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(sentBytes > 0 && sentBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
    }

    @Test
    void wireDefenseInDepthOmitsUnrelatedStacksOnItemCountButPreservesChestContentsQuery() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-p2-001-wire", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {"choices":[{"index":0,"message":{"role":"assistant","content":"{\\"dialogue\\":\\"收到\\",\\"overhead_bubble\\":\\"收到\\"}"}}]}
                """));

        ContainerIdentity cid = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 10, 64, 10, "chest", "MixedChest");
        List<ItemStackData> mixedStacks = List.of(
                ItemStackData.of("minecraft:iron_ingot", "铁锭", 32, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:diamond", "钻石", 12, 0, 0, List.of(), Map.of()),
                ItemStackData.of(
                        "minecraft:written_book",
                        "Secret Diary",
                        1,
                        0,
                        0,
                        List.of(),
                        Map.of("custom_name", "Secret Diary")));
        ObservedContainerRecord unprojectedChest =
                ObservedContainerRecord.verifiedCurrent(cid, 1_000L, mixedStacks);

        AggregatedItemCount ironCount = new AggregatedItemCount(
                "minecraft:iron_ingot", "铁锭", "plain", false, 0, 32, 0, false, List.of(), 1_000L);

        KnowledgeEvidenceBundle itemCountBundle = new KnowledgeEvidenceBundle(
                "ITEM_COUNT",
                "minecraft:iron_ingot",
                DataFreshness.verifiedCurrent(1_000L, "inventory"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(ironCount),
                List.of(unprojectedChest),
                List.of(),
                false,
                List.of(),
                List.of(),
                List.of());

        provider.generateReply(
                        turnRequest("req-p2-001-wire-count", "我有多少铁锭？", ITEM_BRASS_HAND, false)
                                .withKnowledgeEvidence(itemCountBundle),
                        CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        String countBody = lastRequestBody.get();
        assertTrue(countBody.contains("minecraft:iron_ingot"));
        assertFalse(countBody.contains("minecraft:diamond"), "Wire defense must strip unrelated diamond stack");
        assertFalse(countBody.contains("Secret Diary"), "Wire defense must strip unrelated custom-named book");

        KnowledgeEvidenceBundle chestContentsBundle = new KnowledgeEvidenceBundle(
                "CHEST_CONTENTS",
                "",
                DataFreshness.verifiedCurrent(1_000L, "inventory"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(unprojectedChest),
                List.of(),
                false,
                List.of(),
                List.of(),
                List.of());
        provider.generateReply(
                        turnRequest("req-p2-001-wire-chest", "箱子里有什么？", ITEM_BRASS_HAND, false)
                                .withKnowledgeEvidence(chestContentsBundle),
                        CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        String chestBody = lastRequestBody.get();
        assertTrue(chestBody.contains("minecraft:iron_ingot"));
        assertTrue(chestBody.contains("minecraft:diamond"));
        assertTrue(chestBody.contains("Secret Diary"));
    }

    @Test
    void serializesJ32T1FluidsChemicalsChancesHeatingAndMultiStageProcessMetadataOnWire() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-j32-wire", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "id": "chatcmpl-j32-01",
                  "choices": [{
                    "index": 0,
                    "message": { "role": "assistant", "content": "{\\"dialogue\\":\\"需要加热。\\",\\"overhead_bubble\\":\\"ok\\"}" }
                  }]
                }
                """));

        RecipeStageSpec st = new RecipeStageSpec(
                0,
                "create:deploying",
                "create:incomplete_precision_mechanism",
                List.of(RecipeIngredientSpec.item(0, "create:cogwheel", "Cogwheel", 1)),
                "",
                null,
                List.of());
        RecipeProcessMetadata meta = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                "create:mixing",
                200,
                RecipeProcessMetadata.HEAT_HEATED,
                Boolean.TRUE,
                2,
                3,
                List.of(st),
                List.of("heat:heated", "kinetic_rotation_required"),
                List.of("rotational_speed_rpm_unknown", "player_machine_ownership_unknown"));

        RecipeRecord richRecipe = new RecipeRecord(
                "create:mixing/brass_ingot",
                "create:mixing",
                "create",
                "mixing",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.fluid(
                                0, "minecraft:water", false, List.of(), 1000L, true, "Water 1000 mb"),
                        RecipeIngredientSpec.chemical(
                                1, "mekanism:redstone", true, List.of(), 20L, false, "#mekanism:redstone 20 mb"),
                        RecipeIngredientSpec.item(2, "minecraft:iron_axe", "Iron Axe", 1)
                                .withRole(RecipeIngredientSpec.ROLE_TOOL)),
                List.of(
                        RecipeOutputSpec.of("create:brass_ingot", "Brass Ingot", 2),
                        RecipeOutputSpec.chanceItem(
                                "create:experience_nugget",
                                "Exp Nugget",
                                1,
                                Map.of("tier", "bonus"),
                                0.75d,
                                RecipeOutputSpec.PROB_CHANCE),
                        RecipeOutputSpec.chemical("mekanism:hydrogen", "Hydrogen", 500L)),
                false,
                false,
                List.of("heat_required", "chance_based_output"),
                "mod:create",
                "create:mixing",
                meta);

        KnowledgeEvidenceBundle bundle = new KnowledgeEvidenceBundle(
                "CRAFTING_RECIPE",
                "create:brass_ingot",
                DataFreshness.verifiedCurrent(10_000L, "test"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(richRecipe),
                List.of(new ItemUsageEntry(
                        "create:mixing/brass_ingot",
                        "create:mixing",
                        "create",
                        RecipeSupportLevel.PARTIAL,
                        "TOOL",
                        List.of(RecipeOutputSpec.fluid("minecraft:lava", "Lava", 1000L)),
                        List.of("heat_required"))),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false,
                List.of("heat_required"),
                List.of("player_machine_ownership_unknown"),
                List.of());

        NativeTurnRequest req = turnRequest("req-j32-wire", "Does brass need heating?", ITEM_BRASS_HAND, false)
                .withKnowledgeEvidence(bundle);
        provider.generateReply(req, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(lastRequestBody.get()).getAsJsonObject();
        JsonObject ctx = JsonParser.parseString(
                        sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        JsonObject ke = ctx.getAsJsonObject("knowledge_evidence");
        JsonObject recipeObj = ke.getAsJsonArray("recipes").get(0).getAsJsonObject();

        assertEquals("create:mixing", recipeObj.get("serializer_id").getAsString());
        JsonObject pm = recipeObj.getAsJsonObject("process_metadata");
        assertEquals("HEATED", pm.get("heat_requirement").getAsString());
        assertEquals(200, pm.get("processing_time_ticks").getAsInt());
        assertEquals(2, pm.get("stage_count").getAsInt());
        assertEquals(3, pm.get("loops").getAsInt());

        JsonArray inputs = recipeObj.getAsJsonArray("inputs");
        assertEquals("FLUID", inputs.get(0).getAsJsonObject().get("kind").getAsString());
        assertEquals(1000L, inputs.get(0).getAsJsonObject().get("exact_amount").getAsLong());
        assertTrue(inputs.get(0).getAsJsonObject().get("per_tick_usage").getAsBoolean());
        assertEquals("CHEMICAL", inputs.get(1).getAsJsonObject().get("kind").getAsString());
        assertEquals("TOOL", inputs.get(2).getAsJsonObject().get("ingredient_role").getAsString());

        JsonArray outputs = recipeObj.getAsJsonArray("outputs");
        assertEquals(0.75d, outputs.get(1).getAsJsonObject().get("chance").getAsDouble(), 1e-6);
        assertEquals("CHANCE", outputs.get(1).getAsJsonObject().get("probability_kind").getAsString());
        assertEquals("CHEMICAL", outputs.get(2).getAsJsonObject().get("resource_kind").getAsString());
        assertEquals(500L, outputs.get(2).getAsJsonObject().get("amount").getAsLong());

        JsonObject usageOut = ke.getAsJsonArray("usages").get(0).getAsJsonObject()
                .getAsJsonArray("outputs").get(0).getAsJsonObject();
        assertEquals("FLUID", usageOut.get("resource_kind").getAsString());
        assertEquals(1000L, usageOut.get("amount").getAsLong());
    }

    @Test
    void serializesBoundedPlanningContextParsesStructuredFieldsAndVerifiesCleanly() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-j4-planning-key-001", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "id": "chatcmpl-j4-01",
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"dialogue\\":\\"先补齐便携补给和护甲，能立刻提升下矿容错；机械冲压机虽在手但未摆放且未验证动力，先作为第二备选。\\",\\"overhead_bubble\\":\\"建议先做补给与护甲\\",\\"cited_evidence_ids\\":[\\"ev-carried-01\\",\\"ev-fake-future\\"],\\"ranked_route_ids\\":[\\"route-survival\\",\\"route-press\\"],\\"immediate_verifiable_step\\":\\"先打开背包核对当前铁锭与食物数量\\"}"
                    }
                  }],
                  "usage": {
                    "prompt_tokens": 310,
                    "completion_tokens": 88,
                    "total_tokens": 398
                  }
                }
                """));

        PlanningTurnBundle planning = buildSamplePlanningBundle("ember", false);
        NativeTurnRequest req = turnRequest("req-j4-cloud-1", "刷完地牢后，我现在能干嘛？", ITEM_BRASS_HAND, false)
                .withPlanningContext(planning);

        AriaProtocolModels.CompanionReplyResponse rawReply =
                provider.generateReply(req, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        // Verify wire payload: system prompt scoped to Ember (zero Aria/Lyra crossover), bounded planning_context JSON,
        // explicit null for counted_accessible & unknown carried count.
        String sentRaw = lastRequestBody.get();
        assertTrue(sentRaw.getBytes(StandardCharsets.UTF_8).length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
        JsonObject sent = JsonParser.parseString(sentRaw).getAsJsonObject();
        String systemPrompt = sent.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        assertTrue(systemPrompt.contains("Ember"));
        assertFalse(systemPrompt.contains("Aria"), "Ember planning prompt must not leak Aria");
        assertFalse(systemPrompt.contains("Lyra"), "Ember planning prompt must not leak Lyra");

        JsonObject ctx = JsonParser.parseString(
                        sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        assertTrue(ctx.has("planning_context"));
        JsonObject pc = ctx.getAsJsonObject("planning_context");
        assertTrue(pc.toString().getBytes(StandardCharsets.UTF_8).length <= PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES);
        assertEquals("ember", pc.get("companion_id").getAsString());
        assertEquals("propose_only", pc.get("goal_action").getAsString());
        assertEquals(2, pc.getAsJsonArray("proposed_routes").size());
        JsonObject acctRow = pc.getAsJsonArray("inventory_accounting").get(0).getAsJsonObject();
        assertTrue(acctRow.get("counted_accessible").isJsonNull(), "No open container must keep counted_accessible null");
        assertEquals(4, acctRow.get("counted_historical").getAsInt());

        // Provider parsed structured fields, preserved real usage & inferenceRequests == 1.
        assertEquals("Ember", rawReply.speaker);
        assertEquals("NONE", rawReply.action.type);
        assertNotNull(rawReply.usage);
        assertEquals(1, rawReply.usage.inferenceRequests);
        assertTrue(rawReply.usage.providerReported);
        assertEquals(310, rawReply.usage.promptTokens);
        assertEquals(88, rawReply.usage.completionTokens);
        assertEquals(398, rawReply.usage.totalTokens);
        assertNotNull(rawReply.planningResult);

        // Post-LLM verifier strips ev-fake-future, keeps verified ev-carried-01 and reordered routes!
        PlanningOutputVerifier.verify(req, rawReply);
        assertEquals(List.of("ev-carried-01"), rawReply.planningResult.citedEvidenceIds());
        assertEquals("route-survival", rawReply.planningResult.proposedRoutes().get(0).routeId());
        assertEquals(1, rawReply.planningResult.proposedRoutes().get(0).displayOrdinal());
        assertEquals("先打开背包核对当前铁锭与食物数量", rawReply.planningResult.immediateVerifiableStep());
        assertTrue(rawReply.planningResult.guardNotes().stream()
                .anyMatch(n -> n.contains("stripped_invalid_citation:ev-fake-future")));
    }

    @Test
    void boundsOversizedPlanningContextWithin12KBPlanningBudgetAnd64KBRequestCap() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-j4-budget-key-001", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": { "role": "assistant", "content": "{\\"dialogue\\":\\"先从耗时短的路线开始。\\",\\"overhead_bubble\\":\\"优先短耗时路线\\"}" }
                  }]
                }
                """));

        PlanningTurnBundle hugePlanning = buildSamplePlanningBundle("aria", true);
        NativeTurnRequest req = turnRequest("req-j4-cap-1", "我现在能做什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(hugePlanning);

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        byte[] rawBytes = lastRequestBody.get().getBytes(StandardCharsets.UTF_8);
        assertTrue(rawBytes.length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
        JsonObject sent = JsonParser.parseString(lastRequestBody.get()).getAsJsonObject();
        JsonObject ctx = JsonParser.parseString(
                        sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        JsonObject pc = ctx.getAsJsonObject("planning_context");
        int planningBytes = pc.toString().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                planningBytes <= PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                "planning_context exceeded 12KB budget: " + planningBytes);
        assertTrue(pc.has("budget_trimmed") && pc.get("budget_trimmed").getAsBoolean());

        // Missing usage stays providerReported=false with null tokens and inferenceRequests=1.
        assertNotNull(reply.usage);
        assertEquals(1, reply.usage.inferenceRequests);
        assertFalse(reply.usage.providerReported);
        assertNull(reply.usage.promptTokens);
        assertNull(reply.usage.totalTokens);
    }

    @Test
    void handlesPlainJsonPlainTextAndMalformedJsonGracefullyOnPlanningTurns() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-j4-fallback-001", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);
        PlanningTurnBundle planning = buildSamplePlanningBundle("aria", false);

        // 1) Plain text response -> accepted cleanly & keeps Java-verified citations.
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "message": { "role": "assistant", "content": "建议先补齐护甲，再准备冲压机动力。" }
                  }]
                }
                """));
        NativeTurnRequest reqPlain = turnRequest("req-j4-plain", "我现在能做什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(planning);
        AriaProtocolModels.CompanionReplyResponse plainReply =
                provider.generateReply(reqPlain, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        PlanningOutputVerifier.verify(reqPlain, plainReply);
        assertEquals("建议先补齐护甲，再准备冲压机动力。", plainReply.dialogue);
        assertEquals(List.of("ev-carried-01"), plainReply.planningResult.citedEvidenceIds());
        assertEquals(1, plainReply.usage.inferenceRequests);

        // 2) Truncated malformed JSON -> PlanningOutputVerifier falls back cleanly to groundedReplyZh!
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "message": { "role": "assistant", "content": "{\\"dialogue\\":\\"半截截断的回复" }
                  }]
                }
                """));
        NativeTurnRequest reqBroken = turnRequest("req-j4-broken", "我现在能做什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(planning);
        AriaProtocolModels.CompanionReplyResponse brokenReply =
                provider.generateReply(reqBroken, CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        PlanningOutputVerifier.verify(reqBroken, brokenReply);
        assertEquals(planning.groundedReplyZh(), brokenReply.dialogue);
        assertEquals(planning.groundedBubbleZh(), brokenReply.overheadBubble);
        assertEquals(List.of("ev-carried-01"), brokenReply.planningResult.citedEvidenceIds());
        assertEquals("NONE", brokenReply.action.type);
    }

    @Test
    void parsesToolRequestsAndProposedAiRoutesAndSerializesExternalDocsAndTeamBContext() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-ai-plan-key-001", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        // 1) Tool-only round (dialogue intentionally omitted) -> parsed into requestedPlanningTools
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"tool_requests\\":[{\\"call_id\\":\\"c1\\",\\"tool_name\\":\\"lookup_mod_documentation\\",\\"arguments\\":{\\"query\\":\\"starlight_shard\\"},\\"reason\\":\\"inspect magic shard\\"}]}"
                    }
                  }]
                }
                """));

        ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
                "ext-doc-1",
                "Mystic Arcana Docs",
                "https://docs.example.test/mysticarcana",
                "Starlight Shard",
                "mysticarcana",
                "1.0.0",
                "1.21.1",
                "Use at a Runic Pedestal under starlight.",
                true,
                false,
                false,
                10_000L);
        PlanningToolResult hist = new PlanningToolResult(
                "c0", "lookup_mod_documentation", true, true, "OK", "Found Mystic Arcana doc",
                List.of(), List.of(doc), List.of());
        PlanningTurnBundle enrichedPlanning = buildSamplePlanningBundle("aria", false)
                .withToolRoundResults(List.of(), List.of(doc), List.of(hist), 1, 1, List.of());

        PerceivedObjectSnapshot perceived = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM,
                "mysticarcana:starlight_shard",
                "mysticarcana",
                "Starlight Shard",
                "item.mysticarcana.starlight_shard",
                new ModOwnershipResolution(
                        "mysticarcana",
                        "Mystic Arcana",
                        "1.0.0",
                        "1.21.1",
                        "neoforge",
                        List.of("https://docs.example.test/mysticarcana"),
                        OwnershipConfidence.CONFIRMED,
                        List.of("mysticarcana"),
                        "matched_installed_mod"),
                List.of("c:arcane_crystals"),
                1,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.VERIFIED_CURRENT,
                1,
                List.of());
        ExplorationObservation obs = new ExplorationObservation(
                ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                "mysticarcana:starlight_ruin",
                "Starlight Ruin",
                "mysticarcana",
                "minecraft:overworld",
                "minecraft:plains",
                ExplorationObservation.EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC,
                10_000L,
                10_000L,
                1,
                "public_exploration");
        ExternalKnowledgeLookupDescriptor desc =
                ExternalKnowledgeLookupDescriptor.fromPerceivedObject(perceived, "magic_progression");
        KnowledgeEvidenceBundle teamBKb = new KnowledgeEvidenceBundle(
                "GENERAL_MODPACK",
                "mysticarcana:starlight_shard",
                DataFreshness.verifiedCurrent(10_000L, "live"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false,
                List.of(),
                List.of(),
                List.of(),
                List.of(perceived),
                List.of(desc),
                List.of(obs));

        NativeTurnRequest req1 = turnRequest("req-ai-tool-1", "我现在该干什么？", ITEM_BRASS_HAND, false)
                .withKnowledgeEvidence(teamBKb)
                .withPlanningContext(enrichedPlanning);

        AriaProtocolModels.CompanionReplyResponse toolReply =
                provider.generateReply(req1, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        assertNotNull(toolReply.requestedPlanningTools);
        assertEquals(1, toolReply.requestedPlanningTools.size());
        assertEquals("lookup_mod_documentation", toolReply.requestedPlanningTools.get(0).toolName());
        assertEquals("starlight_shard", toolReply.requestedPlanningTools.get(0).arguments().get("query"));

        // Verify serialized outgoing payload includes external_documents, tool_history, and Team B structured arrays
        JsonObject sent = JsonParser.parseString(lastRequestBody.get()).getAsJsonObject();
        JsonObject ctx = JsonParser.parseString(
                        sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        JsonObject pc = ctx.getAsJsonObject("planning_context");
        assertTrue(pc.get("open_ended_planning").getAsBoolean());
        assertEquals(1, pc.get("planning_rounds_executed").getAsInt());
        assertEquals(1, pc.get("external_retrievals_executed").getAsInt());
        assertTrue(pc.has("external_documents") && pc.getAsJsonArray("external_documents").size() == 1);
        assertTrue(pc.getAsJsonArray("external_documents").get(0).getAsJsonObject().get("untrusted").getAsBoolean());
        assertTrue(pc.has("tool_history") && pc.getAsJsonArray("tool_history").size() == 1);

        JsonObject kb = ctx.getAsJsonObject("knowledge_evidence");
        assertTrue(kb.has("perceived_objects") && kb.getAsJsonArray("perceived_objects").size() == 1);
        assertTrue(kb.has("exploration_observations") && kb.getAsJsonArray("exploration_observations").size() == 1);
        assertTrue(kb.has("external_lookup_descriptors") && kb.getAsJsonArray("external_lookup_descriptors").size() == 1);

        // 2) Final round with open-ended proposed_routes[] -> parsed into proposedAiRoutes
        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": {
                      "role": "assistant",
                      "content": "{\\"dialogue\\":\\"可以先调查星光碎片并重访你观察到的遗迹。\\",\\"overhead_bubble\\":\\"调查星光遗迹\\",\\"proposed_routes\\":[{\\"route_id\\":\\"ai_magic_starlight\\",\\"title\\":\\"调查星光碎片与遗迹祭坛\\",\\"objective_kind\\":\\"magic\\",\\"why_worth_it\\":\\"入门陌生魔法模组\\",\\"explanation\\":\\"结合观察到的遗迹和文档说明尝试基础共鸣\\",\\"immediate_verifiable_step\\":\\"回到已观察到的星光遗迹确认基座结构\\",\\"local_evidence_refs\\":[\\"ev-carried-01\\"],\\"external_evidence_refs\\":[\\"ext-doc-1\\"],\\"confirmed_available_resources\\":[\\"mysticarcana:starlight_shard x1\\"],\\"unknown_prerequisites\\":[\\"尚未确认遗迹内是否有符文基座\\"],\\"estimated_effort\\":\\"低\\"}]}"
                    }
                  }]
                }
                """));

        NativeTurnRequest req2 = turnRequest("req-ai-prop-2", "我现在该干什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(enrichedPlanning);
        AriaProtocolModels.CompanionReplyResponse propReply =
                provider.generateReply(req2, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        assertNotNull(propReply.proposedAiRoutes);
        assertEquals(1, propReply.proposedAiRoutes.size());
        assertEquals("ai_magic_starlight", propReply.proposedAiRoutes.get(0).routeId());
        assertEquals("magic", propReply.proposedAiRoutes.get(0).objectiveKind());
        assertEquals(List.of("ext-doc-1"), propReply.proposedAiRoutes.get(0).externalEvidenceRefs());
        assertEquals(List.of("尚未确认遗迹内是否有符文基座"), propReply.proposedAiRoutes.get(0).unknownPrerequisites());
    }

    @Test
    void planningSystemPromptMatchesToolRegistryForExternalAvailabilityAndRespectsByteBudgets() throws Exception {
        CloudProviderConfig config = configWith(baseUrl(), "gpt-4.1-mini", 5_000);
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-tool-avail-key-001", baseUrl());
        OpenAiCompatibleCloudProvider provider = createProvider(new AtomicReference<>(config), store);

        activeHandler.set((exchange, body) -> sendJson(exchange, 200, """
                {
                  "model": "gpt-4.1-mini",
                  "choices": [{
                    "index": 0,
                    "message": { "role": "assistant", "content": "{\\"dialogue\\":\\"已按当前可用工具规划。\\",\\"overhead_bubble\\":\\"已核查工具\\"}" }
                  }]
                }
                """));

        // 1) externalRetrievalAvailable == false (default from legacy constructor & explicit false)
        PlanningTurnBundle localOnlyPlanning = buildSamplePlanningBundle("aria", false);
        assertFalse(localOnlyPlanning.externalRetrievalAvailable());
        NativeTurnRequest localOnlyReq = turnRequest("req-tools-local-only", "我现在该干什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(localOnlyPlanning);
        provider.generateReply(localOnlyReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        String localSentRaw = lastRequestBody.get();
        int localTotalBytes = localSentRaw.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                localTotalBytes > 0 && localTotalBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Local-only HTTP payload exceeded 64KB cap: " + localTotalBytes);

        JsonObject localSent = JsonParser.parseString(localSentRaw).getAsJsonObject();
        String localSystemPrompt = localSent.getAsJsonArray("messages").get(0).getAsJsonObject()
                .get("content").getAsString();
        List<String> expectedLocalTools = PlanningToolRegistry.availableToolNames(false);
        assertEquals(20, expectedLocalTools.size());
        assertEquals("auto", localSent.get("tool_choice").getAsString());
        List<String> localWireTools = extractWireToolNames(localSent);
        assertEquals(expectedLocalTools, localWireTools);
        assertFalse(localSystemPrompt.contains(PlanningToolRegistry.buildCompactPromptSchema(false)),
                "Native mode must not dump compact tool schema into system prompt");
        assertTrue(
                localSystemPrompt.contains("当前外部文档检索服务未连接"),
                "Local-only planning system prompt must explicitly state external retrieval is unavailable");
        for (String externalTool : PlanningToolRegistry.externalToolNames()) {
            assertFalse(
                    localSystemPrompt.contains(externalTool),
                    "Local-only planning system prompt must NEVER mention unavailable external tool: " + externalTool);
            assertFalse(localWireTools.contains(externalTool));
        }
        JsonObject localFallback = CloudPromptAssembler.buildTurnRequestPayload(
                config, localOnlyReq, new CloudPromptAssembler.RequestProtocolOptions(false, null, false));
        assertFalse(localFallback.has("tools"));
        assertFalse(localFallback.has("tool_choice"));
        String localFallbackSys = localFallback.getAsJsonArray("messages").get(0).getAsJsonObject()
                .get("content").getAsString();
        assertTrue(localFallbackSys.contains(PlanningToolRegistry.buildCompactPromptSchema(false)));
        assertTrue(localFallbackSys.contains("External documentation retrieval is currently disconnected"));
        for (String externalTool : PlanningToolRegistry.externalToolNames()) {
            assertFalse(localFallbackSys.contains(externalTool));
        }

        JsonObject localUserCtx = JsonParser.parseString(
                        localSent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        int localPlanningBytes = localUserCtx.getAsJsonObject("planning_context")
                .toString().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                localPlanningBytes <= PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                "Local-only planning_context exceeded 12KB budget: " + localPlanningBytes);

        // 2) externalRetrievalAvailable == true -> advertises all 23 tools matching PlanningToolRegistry
        PlanningTurnBundle fullToolsPlanning = buildSamplePlanningBundle("aria", false)
                .withExternalRetrievalAvailable(true);
        assertTrue(fullToolsPlanning.externalRetrievalAvailable());
        NativeTurnRequest fullToolsReq = turnRequest("req-tools-full", "我现在该干什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(fullToolsPlanning);
        provider.generateReply(fullToolsReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        String fullSentRaw = lastRequestBody.get();
        int fullTotalBytes = fullSentRaw.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                fullTotalBytes > 0 && fullTotalBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Full-tools HTTP payload exceeded MAX_REQUEST_BYTES cap: " + fullTotalBytes);

        JsonObject fullSent = JsonParser.parseString(fullSentRaw).getAsJsonObject();
        String fullSystemPrompt = fullSent.getAsJsonArray("messages").get(0).getAsJsonObject()
                .get("content").getAsString();
        List<String> expectedAllTools = PlanningToolRegistry.availableToolNames(true);
        assertEquals(23, expectedAllTools.size());
        assertEquals("auto", fullSent.get("tool_choice").getAsString());
        assertEquals(expectedAllTools, extractWireToolNames(fullSent));
        assertFalse(fullSystemPrompt.contains(PlanningToolRegistry.buildCompactPromptSchema(true)));
        assertFalse(fullSystemPrompt.contains("当前外部文档检索服务未连接"));
        assertFalse(fullSystemPrompt.contains("External documentation retrieval is currently disconnected"));
        JsonObject fullFallback = CloudPromptAssembler.buildTurnRequestPayload(
                config, fullToolsReq, new CloudPromptAssembler.RequestProtocolOptions(false, null, false));
        assertFalse(fullFallback.has("tools"));
        assertFalse(fullFallback.has("tool_choice"));
        String fullFallbackSys = fullFallback.getAsJsonArray("messages").get(0).getAsJsonObject()
                .get("content").getAsString();
        assertTrue(fullFallbackSys.contains(PlanningToolRegistry.buildCompactPromptSchema(true)));
        assertTrue(fullFallbackSys.contains("\"tool_requests\""));

        JsonObject fullUserCtx = JsonParser.parseString(
                        fullSent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        int fullPlanningBytes = fullUserCtx.getAsJsonObject("planning_context")
                .toString().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                fullPlanningBytes <= PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                "Full-tools planning_context exceeded 12KB budget: " + fullPlanningBytes);

        // 3) Worst-case oversized bundle + externalRetrievalAvailable == true still obeys both 12KB and 64KB caps
        PlanningTurnBundle oversizedFull = buildSamplePlanningBundle("aria", true)
                .withExternalRetrievalAvailable(true);
        NativeTurnRequest oversizedReq = turnRequest("req-tools-oversized-full", "我现在能做什么？", ITEM_BRASS_HAND, false)
                .withPlanningContext(oversizedFull);
        provider.generateReply(oversizedReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        String oversizedSentRaw = lastRequestBody.get();
        int oversizedTotalBytes = oversizedSentRaw.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                oversizedTotalBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Oversized full-tools HTTP payload exceeded 64KB cap: " + oversizedTotalBytes);
        JsonObject oversizedSent = JsonParser.parseString(oversizedSentRaw).getAsJsonObject();
        JsonObject oversizedUserCtx = JsonParser.parseString(
                        oversizedSent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                .getAsJsonObject();
        int oversizedPlanningBytes = oversizedUserCtx.getAsJsonObject("planning_context")
                .toString().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(
                oversizedPlanningBytes <= PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                "Oversized full-tools planning_context exceeded 12KB budget: " + oversizedPlanningBytes);
    }

    private static List<String> extractWireToolNames(JsonObject payload) {
        JsonArray arr = payload.getAsJsonArray("tools");
        assertNotNull(arr, "Expected native tools[] array on payload");
        List<String> names = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            names.add(arr.get(i).getAsJsonObject().getAsJsonObject("function").get("name").getAsString());
        }
        return names;
    }

    private static PlanningTurnBundle buildSamplePlanningBundle(String companionId, boolean oversized) {
        List<PlanningEvidenceItem> evs = new ArrayList<>();
        evs.add(new PlanningEvidenceItem(
                "ev-carried-01",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "inventory_awareness",
                "背包铁锭 6 个，冲压机 1 台",
                false,
                "",
                Map.of("huge_blob", oversized ? "X".repeat(8_000) : "small")));
        if (oversized) {
            for (int i = 2; i <= 24; i++) {
                evs.add(new PlanningEvidenceItem(
                        "ev-extra-" + i,
                        "recipe_record",
                        EvidenceStatus.VERIFIED_CURRENT,
                        10_000L,
                        0L,
                        "recipe_manager",
                        "冗长配方摘要_".repeat(30) + i,
                        false,
                        "",
                        Map.of("dump", "Y".repeat(500))));
            }
        }

        List<InventoryAccountingRow> rows = new ArrayList<>();
        rows.add(new InventoryAccountingRow(
                "minecraft:iron_ingot", "plain", 6, null, 4, true, List.of("historical_chest_unreopened")));
        if (oversized) {
            for (int i = 0; i < 30; i++) {
                rows.add(new InventoryAccountingRow(
                        "mod:long_item_name_" + i,
                        "sig_" + "z".repeat(40) + i,
                        null,
                        null,
                        12,
                        true,
                        List.of("chunk_unloaded_" + i)));
            }
        }

        PlannedRouteCandidate r1 = new PlannedRouteCandidate(
                "route-press",
                1,
                "准备机械冲压机",
                "automation",
                oversized ? "日常收益说明_".repeat(30) : "压板更省铁",
                oversized ? "投入与风险说明_".repeat(25) : "需要先搭建动力源",
                List.of("create:mechanical_press"),
                List.of("已持有冲压机本体"),
                List.of("尚未摆放且未验证动力"),
                "先确认水车摆放位置",
                RouteFeasibilityState.machinePartial(
                        true,
                        RecipeSupportLevel.PARTIAL,
                        EvidenceStatus.VERIFIED_CURRENT,
                        EvidenceStatus.VERIFIED_CURRENT,
                        EvidenceStatus.UNKNOWN,
                        EvidenceStatus.UNKNOWN,
                        true,
                        false),
                List.of("ev-carried-01"),
                25,
                false,
                oversized ? "教学拆解_".repeat(40) : "");
        PlannedRouteCandidate r2 = new PlannedRouteCandidate(
                "route-survival",
                2,
                "优先补齐护甲与补给",
                "survival",
                oversized ? "生存收益说明_".repeat(30) : "提高下矿容错",
                oversized ? "低投入说明_".repeat(25) : "低投入，立即可做",
                List.of("minecraft:iron_chestplate"),
                List.of("已跳过挖铁"),
                List.of("再核对一下工作台"),
                "打开背包核对铁锭与食物",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-carried-01"),
                10,
                true,
                "");

        List<PersistedGoalRecord> goals = new ArrayList<>();
        if (oversized) {
            for (int i = 0; i < 6; i++) {
                goals.add(new PersistedGoalRecord(
                        "goal-" + i,
                        "route-" + i,
                        "历史目标_" + i,
                        PlanningGoalStatus.PAUSED,
                        true,
                        "原因_".repeat(25),
                        List.of("ev-carried-01"),
                        List.of(),
                        List.of("缺口_".repeat(15)),
                        "下一步_".repeat(15),
                        "暂停原因",
                        1_000L,
                        2_000L));
            }
        }

        return new PlanningTurnBundle(
                true,
                companionId,
                "OPEN_LOOT_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                evs,
                List.of("ev-carried-01"),
                rows,
                List.of(r1, r2),
                goals,
                new PlayerPreferenceProfile(
                        companionId,
                        30,
                        List.of("不想先建大型工厂"),
                        List.of(new PlayerPreferenceProfile.RejectedSuggestionRecord(
                                "大型自动化厂房", "今天只有半小时", "route-big-factory", 5_000L)),
                        List.of(new PlayerPreferenceProfile.FamiliarityEntry("redstone", "familiar", "player_stated")),
                        PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED),
                "先打开背包核对当前铁锭数量",
                List.of("historical_chest_unreopened"),
                "建议先补齐护甲与补给，再决定是否搭建机械冲压机动力。",
                "有 2 条候选方向",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);
    }

    @Test
    void selectsWave3cTokenParameterAndReasoningEffortByPresetHostAndModel() {
        NativeTurnRequest ordReq = turnRequest("req-proto-ord", "你好", HeldItemSnapshot.emptyHand(), false);
        NativeTurnRequest planReq = ordReq.withPlanningContext(new PlanningTurnBundle(
                true, "aria", "OPEN_LOOT_PLANNING", PlanningGoalAction.PROPOSE_ONLY, null, false,
                List.of(), List.of(), List.of(), List.of(), List.of(), PlayerPreferenceProfile.empty("aria"),
                "下一步", List.of(), "先看一眼。", "先看一眼", PlanningQueryBudget.empty(), 1, List.of(), null));
        AmbientReactionRequest ambReq = sampleAmbientRequest("前方有陌生建筑", List.of());

        // OPENAI preset (even on loopback) and OPENAI_COMPATIBLE targeting api.openai.com (case-insensitive)
        for (String model : List.of("gpt-6-luna", "gpt-6.3")) {
            List<CloudProviderConfig> nativeConfigs = List.of(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl(), model, 5_000, 2_048),
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, "https://API.OPENAI.COM/v1", model, 5_000, 2_048));
            for (CloudProviderConfig cfg : nativeConfigs) {
                JsonObject ord = CloudPromptAssembler.buildTurnRequestPayload(cfg, ordReq);
                assertEquals(2_048, ord.get("max_completion_tokens").getAsInt());
                assertFalse(ord.has("max_tokens"));
                assertEquals("low", ord.get("reasoning_effort").getAsString());

                JsonObject plan = CloudPromptAssembler.buildTurnRequestPayload(cfg, planReq);
                assertEquals(2_048, plan.get("max_completion_tokens").getAsInt());
                assertFalse(plan.has("max_tokens"));
                assertEquals("low", plan.get("reasoning_effort").getAsString());

                CloudProviderConfig highBudgetCfg = new CloudProviderConfig(
                        cfg.providerPreset(), cfg.baseUrl(), cfg.modelId(), cfg.timeoutMs(), 8_192);
                JsonObject planHigh = CloudPromptAssembler.buildTurnRequestPayload(highBudgetCfg, planReq);
                assertEquals(8_192, planHigh.get("max_completion_tokens").getAsInt());
                assertEquals("medium", planHigh.get("reasoning_effort").getAsString());

                JsonObject amb = CloudPromptAssembler.buildAmbientReactionPayload(cfg, ambReq);
                assertEquals(512, amb.get("max_completion_tokens").getAsInt());
                assertFalse(amb.has("max_tokens"));
                assertEquals("none", amb.get("reasoning_effort").getAsString());

                JsonObject probe = CloudPromptAssembler.buildConnectionProbePayload(cfg);
                assertEquals(512, probe.get("max_completion_tokens").getAsInt());
                assertFalse(probe.has("max_tokens"));
                assertEquals("none", probe.get("reasoning_effort").getAsString());
            }
        }

        // Legacy non-reasoning OpenAI models keep max_completion_tokens and omit reasoning_effort.
        for (String legacy : List.of(
                "gpt-4.1-mini", "gpt-4.1", "gpt-4o", "gpt-4o-mini",
                "gpt-4", "GPT-4-turbo", "gpt-3.5-turbo", "chatgpt-4o-latest")) {
            CloudProviderConfig cfg = new CloudProviderConfig(
                    CloudProviderPreset.OPENAI, "https://api.openai.com/v1", legacy, 5_000, 2_048);
            for (JsonObject payload : List.of(
                    CloudPromptAssembler.buildTurnRequestPayload(cfg, ordReq),
                    CloudPromptAssembler.buildTurnRequestPayload(cfg, planReq),
                    CloudPromptAssembler.buildAmbientReactionPayload(cfg, ambReq),
                    CloudPromptAssembler.buildConnectionProbePayload(cfg))) {
                assertTrue(payload.has("max_completion_tokens"), legacy);
                assertFalse(payload.has("max_tokens"), legacy);
                assertFalse(payload.has("reasoning_effort"), "Legacy model must omit reasoning_effort: " + legacy);
            }
        }

        // DEEPSEEK and non-OpenAI OPENAI_COMPATIBLE (including lookalike host) use max_tokens with no reasoning_effort.
        for (CloudProviderConfig cfg : List.of(
                new CloudProviderConfig(CloudProviderPreset.DEEPSEEK, "https://api.deepseek.com/v1", "deepseek-flash", 5_000, 2_048),
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "gpt-6-luna", 5_000, 2_048),
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, "https://api.openai.com.evil.example/v1", "gpt-6-luna", 5_000, 2_048))) {
            JsonObject ord = CloudPromptAssembler.buildTurnRequestPayload(cfg, ordReq);
            assertEquals(2_048, ord.get("max_tokens").getAsInt());
            assertFalse(ord.has("max_completion_tokens"));
            assertFalse(ord.has("reasoning_effort"));
        }
    }

    @Test
    void adaptsOnceOnHttp400ParameterMismatchCachesPerEffortAndAppliesAcrossAllThreeMethods() throws Exception {
        String apiKey = "sk-w3c-adapt-key";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "compat-new", 5_000, 1_024));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);
        List<JsonObject> seen = new CopyOnWriteArrayList<>();

        // 1) generateReply: max_tokens -> max_completion_tokens, retryCount=1, then cache hit = 1 request (retryCount=0)
        activeHandler.set((ex, body) -> {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            seen.add(req);
            if (req.has("max_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_tokens\",\"code\":\"unsupported_parameter\","
                        + "\"message\":\"Unsupported parameter: 'max_tokens'. Use 'max_completion_tokens' instead.\"}}");
                return;
            }
            sendJson(ex, 200, "{\"model\":\"compat-new\",\"choices\":[{\"message\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}");
        });
        AriaProtocolModels.CompanionReplyResponse r1 = provider.generateReply(
                turnRequest("req-a1", "你好", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertEquals(2, seen.size());
        assertTrue(seen.get(0).has("max_tokens"));
        assertEquals(1_024, seen.get(1).get("max_completion_tokens").getAsInt());
        assertEquals(1, r1.usage.retryCount);
        assertEquals(1, r1.usage.inferenceRequests);

        seen.clear();
        AriaProtocolModels.CompanionReplyResponse r2 = provider.generateReply(
                turnRequest("req-a2", "再问", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertEquals(1, seen.size(), "Cached capability must skip retry");
        assertTrue(seen.get(0).has("max_completion_tokens"));
        assertEquals(0, r2.usage.retryCount);
        assertEquals(1, r2.usage.inferenceRequests);

        // 2) generateReply: max_completion_tokens -> max_tokens (OPENAI preset against legacy proxy)
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl(), "gpt-4.1-mini", 5_000, 1_024));
        seen.clear();
        activeHandler.set((ex, body) -> {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            seen.add(req);
            if (req.has("max_completion_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_completion_tokens\",\"message\":\"Unknown parameter max_completion_tokens\"}}");
                return;
            }
            sendJson(ex, 200, "{\"model\":\"gpt-4.1-mini\",\"choices\":[{\"message\":{\"content\":\"OK\"}}]}");
        });
        AriaProtocolModels.CompanionReplyResponse r3 = provider.generateReply(
                turnRequest("req-a3", "你好", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertEquals(2, seen.size());
        assertTrue(seen.get(0).has("max_completion_tokens"));
        assertEquals(1_024, seen.get(1).get("max_tokens").getAsInt());
        assertEquals(1, r3.usage.retryCount);

        // 3) testConnectionAsync: reasoning_effort="none" rejected -> omitted and cached ONLY for "none" (not "low")
        CloudProviderConfig lunaCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, baseUrl(), "gpt-6-luna", 5_000, 2_048);
        cfg.set(lunaCfg);
        seen.clear();
        activeHandler.set((ex, body) -> {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            seen.add(req);
            if (req.has("reasoning_effort") && "none".equals(req.get("reasoning_effort").getAsString())) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"Invalid value: 'none'\"}}");
                return;
            }
            sendJson(ex, 200, "{\"model\":\"gpt-6-luna\",\"choices\":[{\"message\":{\"content\":\"OK\"}}]}");
        });
        CloudConnectionTestResult probe1 = provider.testConnectionAsync(lunaCfg, null).get(5, TimeUnit.SECONDS);
        assertTrue(probe1.success());
        assertEquals(2, seen.size());
        assertEquals("none", seen.get(0).get("reasoning_effort").getAsString());
        assertFalse(seen.get(1).has("reasoning_effort"));
        assertEquals(1, probe1.usage().retryCount);
        assertEquals(1, probe1.usage().inferenceRequests);

        seen.clear();
        CloudConnectionTestResult probe2 = provider.testConnectionAsync(lunaCfg, null).get(5, TimeUnit.SECONDS);
        assertTrue(probe2.success());
        assertEquals(1, seen.size());
        assertFalse(seen.get(0).has("reasoning_effort"));
        assertEquals(0, probe2.usage().retryCount);

        // Ordinary turn ("low") is unaffected by cached omission of "none".
        seen.clear();
        AriaProtocolModels.CompanionReplyResponse ordLow = provider.generateReply(
                turnRequest("req-a4", "你好", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertEquals(1, seen.size());
        assertEquals("low", seen.get(0).get("reasoning_effort").getAsString());
        assertEquals(0, ordLow.usage.retryCount);

        // 4) generateAmbientReaction: 400 retry re-trims payload to stay <= 2,048 B when +11 B would overflow.
        CloudProviderConfig ambCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "amb-retrim", 5_000, 1_024);
        cfg.set(ambCfg);
        AmbientReactionRequest tightAmb = null;
        for (int n = 1; n <= 320; n++) {
            AmbientReactionRequest candidate = sampleAmbientRequest(
                    "繁".repeat(n), List.of("甲".repeat(80), "乙".repeat(80)));
            int len = ProtocolConstants.GSON.toJson(
                            CloudPromptAssembler.buildAmbientReactionPayload(ambCfg, candidate))
                    .getBytes(StandardCharsets.UTF_8).length;
            if (len > CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES - 11
                    && len <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES) {
                tightAmb = candidate;
                break;
            }
        }
        assertNotNull(tightAmb, "Expected a tight ambient payload within (2037, 2048] bytes");
        List<Integer> wireSizes = new CopyOnWriteArrayList<>();
        seen.clear();
        activeHandler.set((ex, body) -> {
            wireSizes.add(body.getBytes(StandardCharsets.UTF_8).length);
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            seen.add(req);
            if (req.has("max_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_tokens\",\"message\":\"unsupported, use max_completion_tokens\"}}");
                return;
            }
            sendJson(ex, 200, "{\"model\":\"amb-retrim\",\"choices\":[{\"message\":{\"content\":"
                    + "\"{\\\"system_notice\\\":\\\"Aria 抬头看了一眼远处。\\\",\\\"mood\\\":\\\"curious\\\",\\\"gesture\\\":\\\"none\\\",\\\"look_at_target\\\":false}\"}}]}");
        });
        AmbientReactionResult ambRes = provider.generateAmbientReaction(tightAmb, CancellationToken.NONE)
                .get(5, TimeUnit.SECONDS);
        assertTrue(ambRes.isOk());
        assertEquals(2, wireSizes.size());
        assertTrue(wireSizes.get(0) > CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES - 11);
        assertTrue(wireSizes.get(0) <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES);
        assertTrue(wireSizes.get(1) <= CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES);
        assertTrue(seen.get(1).has("max_completion_tokens"));
        assertEquals(1, ambRes.usage().retryCount);
        assertEquals(1, ambRes.usage().inferenceRequests);

        // 5) Hard cap: second HTTP 400 stops immediately (total 2 requests, no third attempt).
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl(), "double-400", 5_000, 1_024));
        requestCount.set(0);
        activeHandler.set((ex, body) -> {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            if (req.has("max_completion_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_completion_tokens\",\"message\":\"unsupported\"}}");
            } else {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"unsupported\"}}");
            }
        });
        assertFailsWithTurnException(provider.generateReply(
                turnRequest("req-double-400", "你好", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE));
        assertEquals(2, requestCount.get(), "Must stop after at most 1 adaptation retry");

        // 6) Explicit param="reasoning_effort" mentioning max_completion_tokens omits effort, not token param.
        CloudProviderConfig crossParamCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, baseUrl(), "cross-param-model", 5_000, 1_024);
        cfg.set(crossParamCfg);
        seen.clear();
        activeHandler.set((ex, body) -> {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            seen.add(req);
            if (req.has("reasoning_effort")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\","
                        + "\"message\":\"reasoning_effort is not supported with max_completion_tokens\"}}");
                return;
            }
            sendJson(ex, 200, "{\"model\":\"cross-param-model\",\"choices\":[{\"message\":{\"content\":\"OK\"}}]}");
        });
        CloudConnectionTestResult crossProbe = provider.testConnectionAsync(crossParamCfg, null).get(5, TimeUnit.SECONDS);
        assertTrue(crossProbe.success());
        assertEquals(2, seen.size());
        assertTrue(seen.get(1).has("max_completion_tokens"));
        assertFalse(seen.get(1).has("max_tokens"));
        assertFalse(seen.get(1).has("reasoning_effort"));
    }

    @Test
    void doesNotRetryOnNonCompatibilityErrorsTimeoutOrCancellationAndCancelsInFlightRetry() throws Exception {
        String apiKey = "sk-w3c-noretry";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "no-retry-model", 5_000, 1_024));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        for (String body400 : List.of(
                "{\"error\":{\"message\":\"bad request\"}}",
                "{\"error\":{\"param\":\"max_tokens\",\"message\":\"max_tokens must be <= 4096\"}}",
                "{\"error\":{\"param\":\"max_tokens\",\"code\":\"integer_above_max_value\",\"message\":\"\"}}",
                "{\"error\":{\"param\":\"messages\",\"message\":\"unsupported content\"}}",
                "not-json")) {
            requestCount.set(0);
            activeHandler.set((ex, body) -> sendJson(ex, 400, body400));
            assertFailsWithTurnException(provider.generateReply(
                    turnRequest("req-nr-400", "hi", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE));
            assertEquals(1, requestCount.get(), "Must not retry 400: " + body400);
        }
        assertEquals(0, provider.capabilityCacheSize(), "Non-compatibility 400 must not populate capability cache");

        String compatBody = "{\"error\":{\"param\":\"max_tokens\",\"message\":\"unsupported, use max_completion_tokens\"}}";
        for (int status : new int[] {302, 401, 403, 404, 405, 422, 429, 500, 503}) {
            requestCount.set(0);
            activeHandler.set((ex, body) -> {
                if (status == 302) {
                    ex.getResponseHeaders().set("Location", baseUrl() + "/other");
                }
                sendJson(ex, status, compatBody);
            });
            assertFailsWithTurnException(provider.generateReply(
                    turnRequest("req-nr-" + status, "hi", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE));
            assertEquals(1, requestCount.get(), "Must not retry HTTP " + status);
        }
        assertEquals(0, provider.capabilityCacheSize(), "Non-retried errors must not populate capability cache");

        // Timeout -> no retry.
        CountDownLatch releaseTimeout = new CountDownLatch(1);
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "timeout-model", 1_000, 512));
        requestCount.set(0);
        activeHandler.set((ex, body) -> {
            try {
                releaseTimeout.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                sendJson(ex, 400, compatBody);
            } catch (IOException ignored) {
                // Client already timed out.
            }
        });
        NativeTurnException timeoutEx = assertFailsWithTurnException(provider.generateReply(
                turnRequest("req-nr-to", "hi", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE));
        assertEquals(CloudErrorCategory.TIMEOUT.errorCode(), timeoutEx.errorCode());
        releaseTimeout.countDown();
        assertEquals(1, requestCount.get());

        // Cancel during attempt 1 -> no retry launched.
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "cancel-a1", 5_000, 512));
        requestCount.set(0);
        CountDownLatch a1Arrived = new CountDownLatch(1);
        CountDownLatch a1Release = new CountDownLatch(1);
        CountDownLatch a1Done = new CountDownLatch(1);
        activeHandler.set((ex, body) -> {
            try {
                a1Arrived.countDown();
                try {
                    a1Release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                try {
                    sendJson(ex, 400, compatBody);
                } catch (IOException ignored) {
                    // Client cancelled.
                }
            } finally {
                a1Done.countDown();
            }
        });
        try {
            TestCancellationToken cancelTok1 = new TestCancellationToken();
            CompletableFuture<?> f1 = provider.generateReply(
                    turnRequest("req-c1", "hi", HeldItemSnapshot.emptyHand(), false), cancelTok1);
            assertTrue(a1Arrived.await(3, TimeUnit.SECONDS));
            cancelTok1.cancel("user_cancel");
            assertTrue(f1.isCancelled());
            a1Release.countDown();
            assertTrue(a1Done.await(3, TimeUnit.SECONDS));
            assertEquals(1, requestCount.get());
        } finally {
            a1Release.countDown();
            if (a1Arrived.getCount() == 0) {
                a1Done.await(3, TimeUnit.SECONDS);
            }
        }

        // Cancel in-flight retry (attempt 2) via CancellationToken on generateReply and future.cancel on testConnectionAsync.
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "cancel-a2", 10_000, 512));
        CountDownLatch a2Arrived = new CountDownLatch(1);
        CountDownLatch a2Release = new CountDownLatch(1);
        CountDownLatch a2Done = new CountDownLatch(1);
        activeHandler.set((ex, body) -> {
            if (JsonParser.parseString(body).getAsJsonObject().has("max_tokens")) {
                sendJson(ex, 400, compatBody);
                return;
            }
            try {
                a2Arrived.countDown();
                try {
                    a2Release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                try {
                    sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"late\"}}]}");
                } catch (IOException ignored) {
                    // Client cancelled.
                }
            } finally {
                a2Done.countDown();
            }
        });
        try {
            TestCancellationToken cancelTok2 = new TestCancellationToken();
            CompletableFuture<?> f2 = provider.generateReply(
                    turnRequest("req-c2", "hi", HeldItemSnapshot.emptyHand(), false), cancelTok2);
            assertTrue(a2Arrived.await(3, TimeUnit.SECONDS));
            cancelTok2.cancel("cancel_retry");
            assertTrue(f2.isCancelled());
            assertThrows(CancellationException.class, () -> f2.get(2, TimeUnit.SECONDS));
            a2Release.countDown();
            assertTrue(a2Done.await(3, TimeUnit.SECONDS));
        } finally {
            a2Release.countDown();
            if (a2Arrived.getCount() == 0) {
                a2Done.await(3, TimeUnit.SECONDS);
            }
        }

        ScheduledThreadPoolExecutor sched = deadlineSchedulerOf(provider);
        assertTrue(awaitCondition(() -> sched.getQueue().isEmpty(), 2_000),
                "Expected deadlineScheduler queue to be empty before testConnectionAsync cancellation check");
        CloudProviderConfig probeCancelCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "cancel-probe-a2", 10_000, 512);
        AtomicReference<Object> p1TaskRef = new AtomicReference<>();
        CountDownLatch p2Arrived = new CountDownLatch(1);
        CountDownLatch p2Release = new CountDownLatch(1);
        CountDownLatch p2Done = new CountDownLatch(1);
        activeHandler.set((ex, body) -> {
            if (JsonParser.parseString(body).getAsJsonObject().has("max_tokens")) {
                awaitCondition(() -> !sched.getQueue().isEmpty(), 500);
                p1TaskRef.set(sched.getQueue().peek());
                sendJson(ex, 400, compatBody);
                return;
            }
            try {
                p2Arrived.countDown();
                try {
                    p2Release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                try {
                    sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"OK\"}}]}");
                } catch (IOException ignored) {
                    // Client cancelled.
                }
            } finally {
                p2Done.countDown();
            }
        });
        try {
            CompletableFuture<CloudConnectionTestResult> pf = provider.testConnectionAsync(probeCancelCfg, apiKey);
            assertTrue(p2Arrived.await(3, TimeUnit.SECONDS));
            assertTrue(awaitCondition(() -> findOtherDeadlineTask(sched, p1TaskRef.get()) != null, 2_000),
                    "Expected attempt-2 deadline task in deadlineScheduler queue while in flight");
            assertFalse(sched.getQueue().isEmpty());
            assertTrue(pf.cancel(true));
            assertTrue(pf.isCancelled());
            assertTrue(awaitCondition(() -> sched.getQueue().isEmpty(), 2_000),
                    "Expected deadlineScheduler queue to drain after testConnectionAsync cancel");
            p2Release.countDown();
            assertTrue(p2Done.await(3, TimeUnit.SECONDS));
        } finally {
            p2Release.countDown();
            if (p2Arrived.getCount() == 0) {
                p2Done.await(3, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void boundsCapabilityCacheLruTo64WithoutSecretsSurfacesLengthDiagnosticAndCapsAmbientTimeout() throws Exception {
        String apiKey = "sk-w3c-lru-secret-value";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl());
        AtomicReference<CloudProviderConfig> cfg = new AtomicReference<>(configWith(baseUrl(), "m-0", 5_000));
        OpenAiCompatibleCloudProvider provider = createProvider(cfg, store);

        activeHandler.set((ex, body) -> {
            if (JsonParser.parseString(body).getAsJsonObject().has("max_tokens")) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"max_tokens\",\"message\":\"unsupported, use max_completion_tokens\"}}");
                return;
            }
            sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"OK\"}}]}");
        });

        for (int i = 0; i < 64; i++) {
            CloudProviderConfig c = configWith(baseUrl(), "m-" + i, 5_000);
            assertTrue(provider.testConnectionAsync(c, apiKey).get(5, TimeUnit.SECONDS).success());
        }
        assertEquals(64, provider.capabilityCacheSize());
        assertEquals(64, OpenAiCompatibleCloudProvider.MAX_CAPABILITY_CACHE_ENTRIES);

        // Touch m-0 so m-1 becomes eldest, then insert m-64..m-69 (6 new entries -> evicts m-1..m-6, keeps m-0).
        requestCount.set(0);
        assertTrue(provider.testConnectionAsync(configWith(baseUrl(), "m-0", 5_000), apiKey)
                .get(5, TimeUnit.SECONDS).success());
        assertEquals(1, requestCount.get());

        for (int i = 64; i < 70; i++) {
            assertTrue(provider.testConnectionAsync(configWith(baseUrl(), "m-" + i, 5_000), apiKey)
                    .get(5, TimeUnit.SECONDS).success());
            assertEquals(64, provider.capabilityCacheSize());
        }

        requestCount.set(0);
        assertTrue(provider.testConnectionAsync(configWith(baseUrl(), "m-0", 5_000), apiKey)
                .get(5, TimeUnit.SECONDS).success());
        assertEquals(1, requestCount.get(), "Recently accessed m-0 must remain cached");

        requestCount.set(0);
        assertTrue(provider.testConnectionAsync(configWith(baseUrl(), "m-1", 5_000), apiKey)
                .get(5, TimeUnit.SECONDS).success());
        assertEquals(2, requestCount.get(), "Evicted m-1 must re-adapt");

        // Different endpoint path does not share cached capability.
        String otherPathUrl = "http://127.0.0.1:" + serverPort + "/v2";
        requestCount.set(0);
        assertTrue(provider.testConnectionAsync(configWith(otherPathUrl, "m-0", 5_000), apiKey)
                .get(5, TimeUnit.SECONDS).success());
        assertEquals(2, requestCount.get(), "Distinct endpointBindingKey must not share capability entry");

        Field cacheField = OpenAiCompatibleCloudProvider.class.getDeclaredField("capabilityCache");
        cacheField.setAccessible(true);
        Map<?, ?> cache = (Map<?, ?>) cacheField.get(provider);
        synchronized (cache) {
            assertTrue(cache.size() <= 64);
            for (Object key : cache.keySet()) {
                String k = String.valueOf(key);
                assertFalse(k.contains(apiKey), "Cache key must never contain API key: " + k);
                assertFalse(k.contains("sk-"), "Cache key must never contain secret prefix: " + k);
            }
        }

        // finish_reason="length" diagnostic surfaced by both generateReply and testConnectionAsync.
        activeHandler.set((ex, body) -> sendJson(ex, 200,
                "{\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"finish_reason\":\"length\"}]}"));
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl(), "gpt-6-luna", 5_000, 512));
        NativeTurnException lenEx = assertFailsWithTurnException(provider.generateReply(
                turnRequest("req-len", "你好", HeldItemSnapshot.emptyHand(), false), CancellationToken.NONE));
        assertEquals(CloudErrorCategory.EMPTY_RESPONSE.errorCode(), lenEx.errorCode());
        assertEquals(CloudReplyParser.EMPTY_RESPONSE_LENGTH_MESSAGE_ZH, lenEx.userMessage());

        CloudConnectionTestResult probeLen = provider.testConnectionAsync(cfg.get(), apiKey).get(5, TimeUnit.SECONDS);
        assertFalse(probeLen.success());
        assertEquals(CloudErrorCategory.EMPTY_RESPONSE, probeLen.errorCategory());
        assertEquals(CloudReplyParser.EMPTY_RESPONSE_LENGTH_MESSAGE_ZH, probeLen.userMessage());

        // AMBIENT_MAX_TIMEOUT_MS == 20_000 and applied to in-flight ambient deadline when config timeout is 60_000.
        Field ambTimeoutField = OpenAiCompatibleCloudProvider.class.getDeclaredField("AMBIENT_MAX_TIMEOUT_MS");
        ambTimeoutField.setAccessible(true);
        assertEquals(20_000, ambTimeoutField.getInt(null));

        CountDownLatch ambArrived = new CountDownLatch(1);
        CountDownLatch ambRelease = new CountDownLatch(1);
        activeHandler.set((ex, body) -> {
            ambArrived.countDown();
            try {
                ambRelease.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"Aria 望向远处。\"}}]}");
            } catch (IOException ignored) {
                // Cancelled.
            }
        });
        cfg.set(new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "amb-to", 60_000, 512));
        CompletableFuture<AmbientReactionResult> ambFut = provider.generateAmbientReaction(
                sampleAmbientRequest("前方有高塔", List.of()), CancellationToken.NONE);
        assertTrue(ambArrived.await(3, TimeUnit.SECONDS));
        ScheduledThreadPoolExecutor sched = deadlineSchedulerOf(provider);
        ScheduledFuture<?> task = (ScheduledFuture<?>) sched.getQueue().peek();
        assertNotNull(task);
        long delayMs = task.getDelay(TimeUnit.MILLISECONDS);
        assertTrue(delayMs > 10_000L && delayMs <= 20_000L, "Expected ambient deadline in (10s, 20s], got " + delayMs);
        ambFut.cancel(true);
        ambRelease.countDown();
    }

    @Test
    void doesNotRetryTokenParamValueOrRangeErrorsEvenWhenMentioningOtherTokenParam() {
        record NoRetryCase(String label, CloudProviderPreset preset, String model, String body400) {}
        List<NoRetryCase> cases = List.of(
                new NoRetryCase("1a-openai-above-max", CloudProviderPreset.OPENAI, "gpt-6-luna",
                        "{\"error\":{\"param\":\"max_completion_tokens\",\"code\":\"integer_above_max_value\","
                                + "\"message\":\"max_completion_tokens exceeds model max_tokens (4096)\"}}"),
                new NoRetryCase("1a-compat-range-mentions-both", CloudProviderPreset.OPENAI_COMPATIBLE, "compat-range",
                        "{\"error\":{\"param\":\"max_tokens\","
                                + "\"message\":\"max_tokens (or max_completion_tokens) must be <= 4096\"}}"),
                new NoRetryCase("1b-unsupported-value", CloudProviderPreset.OPENAI, "gpt-6-luna",
                        "{\"error\":{\"param\":\"max_completion_tokens\",\"code\":\"unsupported_value\","
                                + "\"message\":\"Unsupported value: 16384 is not supported for max_completion_tokens\"}}"),
                new NoRetryCase("1b-invalid-value", CloudProviderPreset.OPENAI, "gpt-6-luna",
                        "{\"error\":{\"param\":\"max_completion_tokens\",\"code\":\"invalid_value\","
                                + "\"message\":\"Invalid value: 16384 is not supported for max_completion_tokens\"}}"),
                new NoRetryCase("1b-below-min", CloudProviderPreset.OPENAI, "gpt-6-luna",
                        "{\"error\":{\"param\":\"max_completion_tokens\",\"code\":\"integer_below_min_value\","
                                + "\"message\":\"Unsupported: max_completion_tokens must be >= 1\"}}"));

        List<Executable> checks = new ArrayList<>();
        for (NoRetryCase tc : cases) {
            checks.add(() -> {
                OpenAiCompatibleCloudProvider provider = freshProvider(tc.preset, tc.model, 5_000);
                requestCount.set(0);
                activeHandler.set((ex, body) -> sendJson(ex, 400, tc.body400));
                assertFailsWithTurnException(provider.generateReply(
                        turnRequest("req-" + tc.label, "hi", HeldItemSnapshot.emptyHand(), false),
                        CancellationToken.NONE));
                assertEquals(1, requestCount.get(), tc.label + " must not retry");
                assertEquals(0, provider.capabilityCacheSize(), tc.label + " must not cache capability");
            });
        }
        assertAll(checks);
    }

    @Test
    void ignoresAllowedParameterListAndPrioritizesReasoningEffortOnEmptyParam400() {
        String unknownEffortBody = "{\"error\":{\"message\":"
                + "\"Unknown parameter: 'reasoning_effort'. Allowed: model, messages, max_completion_tokens\"}}";
        String unknownTokenBody = "{\"error\":{\"message\":"
                + "\"Unknown parameter: 'max_completion_tokens'. Allowed: model, messages, reasoning_effort\"}}";
        String okBody = "{\"choices\":[{\"message\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}";

        assertAll(
                () -> {
                    OpenAiCompatibleCloudProvider provider =
                            freshProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 5_000);
                    List<JsonObject> seen = new CopyOnWriteArrayList<>();
                    activeHandler.set((ex, body) -> {
                        JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                        seen.add(req);
                        if (req.has("reasoning_effort")) {
                            sendJson(ex, 400, unknownEffortBody);
                            return;
                        }
                        sendJson(ex, 200, okBody);
                    });
                    AriaProtocolModels.CompanionReplyResponse r1 = provider.generateReply(
                            turnRequest("req-1c-luna-1", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                    assertEquals("OK", r1.dialogue);
                    assertEquals(2, seen.size());
                    assertTrue(seen.get(1).has("max_completion_tokens"));
                    assertFalse(seen.get(1).has("max_tokens"));
                    assertFalse(seen.get(1).has("reasoning_effort"));

                    seen.clear();
                    provider.generateReply(
                            turnRequest("req-1c-luna-2", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                    assertEquals(1, seen.size());
                    assertTrue(seen.get(0).has("max_completion_tokens"));
                    assertFalse(seen.get(0).has("reasoning_effort"));
                },
                () -> {
                    OpenAiCompatibleCloudProvider provider =
                            freshProvider(CloudProviderPreset.OPENAI, "gpt-4.1-mini", 5_000);
                    List<JsonObject> seen = new CopyOnWriteArrayList<>();
                    activeHandler.set((ex, body) -> {
                        seen.add(JsonParser.parseString(body).getAsJsonObject());
                        sendJson(ex, 400, unknownEffortBody);
                    });
                    assertFailsWithTurnException(provider.generateReply(
                            turnRequest("req-1c-legacy", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE));
                    assertEquals(1, seen.size(), "effort==null must not flip max_completion_tokens from Allowed list");
                    assertTrue(seen.get(0).has("max_completion_tokens"));
                    assertEquals(0, provider.capabilityCacheSize());
                },
                () -> {
                    OpenAiCompatibleCloudProvider provider =
                            freshProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 5_000);
                    List<JsonObject> seen = new CopyOnWriteArrayList<>();
                    activeHandler.set((ex, body) -> {
                        JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                        seen.add(req);
                        if (req.has("max_completion_tokens")) {
                            sendJson(ex, 400, unknownTokenBody);
                            return;
                        }
                        sendJson(ex, 200, okBody);
                    });
                    AriaProtocolModels.CompanionReplyResponse r = provider.generateReply(
                            turnRequest("req-1c-tok", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                    assertEquals("OK", r.dialogue);
                    assertEquals(2, seen.size());
                    assertTrue(seen.get(1).has("max_tokens"));
                    assertFalse(seen.get(1).has("max_completion_tokens"));
                    assertEquals("low", seen.get(1).get("reasoning_effort").getAsString());
                },
                () -> {
                    List<String> messages = List.of(
                            "Unknown parameter: 'max_completion_tokens'. Supported parameters: model, messages, reasoning_effort",
                            "extra inputs are not allowed: max_completion_tokens",
                            "parameter is not supported: max_completion_tokens",
                            "not supported: max_completion_tokens",
                            "unsupported: max_completion_tokens");
                    for (int i = 0; i < messages.size(); i++) {
                        String message = messages.get(i);
                        String body400 = "{\"error\":{\"message\":\"" + message + "\"}}";
                        OpenAiCompatibleCloudProvider provider =
                                freshProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 5_000);
                        List<JsonObject> seen = new CopyOnWriteArrayList<>();
                        activeHandler.set((ex, body) -> {
                            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                            seen.add(req);
                            if (req.has("max_completion_tokens")) {
                                sendJson(ex, 400, body400);
                                return;
                            }
                            sendJson(ex, 200, okBody);
                        });
                        AriaProtocolModels.CompanionReplyResponse r = provider.generateReply(
                                turnRequest("req-w4-supported-" + i, "hi", HeldItemSnapshot.emptyHand(), false),
                                CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                        assertEquals("OK", r.dialogue, message);
                        assertEquals(2, seen.size(), message);
                        assertTrue(seen.get(1).has("max_tokens"), message);
                        assertFalse(seen.get(1).has("max_completion_tokens"), message);
                        assertEquals("low", seen.get(1).get("reasoning_effort").getAsString(), message);
                    }
                });
    }

    @Test
    void cachesProtocolAdaptationOnlyAfterAttemptTwoOutcomeConfirmsIt() {
        String okBody = "{\"choices\":[{\"message\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}";
        String attempt1SwapBody = "{\"error\":{\"param\":\"max_completion_tokens\","
                + "\"message\":\"Unsupported: sentinel-attempt-1\"}}";
        String attempt1EffortBody = "{\"error\":{\"param\":\"reasoning_effort\","
                + "\"message\":\"Unsupported parameter: 'reasoning_effort'\"}}";
        String attempt1CompatBody = "{\"error\":{\"param\":\"max_tokens\","
                + "\"message\":\"unsupported, use max_completion_tokens\"}}";

        List<Executable> checks = new ArrayList<>();

        // Swapped token param rejected on attempt 2 (explicit param and empty param): no cache, original error surfaced.
        for (String attempt2Body : List.of(
                "{\"error\":{\"param\":\"max_tokens\",\"message\":\"Unsupported parameter: 'max_tokens'\"}}",
                "{\"error\":{\"message\":\"Unsupported parameter: 'max_tokens'\"}}")) {
            checks.add(() -> {
                OpenAiCompatibleCloudProvider provider =
                        freshProvider(CloudProviderPreset.OPENAI, "gpt-4.1-mini", 5_000);
                List<JsonObject> seen = new CopyOnWriteArrayList<>();
                activeHandler.set((ex, body) -> {
                    JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                    seen.add(req);
                    if (req.has("max_completion_tokens")) {
                        sendJson(ex, 400, attempt1SwapBody);
                    } else {
                        sendJson(ex, 400, attempt2Body);
                    }
                });
                NativeTurnException ex = assertFailsWithTurnException(provider.generateReply(
                        turnRequest("req-1d-swap-rej", "hi", HeldItemSnapshot.emptyHand(), false),
                        CancellationToken.NONE));
                assertEquals(2, seen.size(), attempt2Body);
                assertTrue(seen.get(0).has("max_completion_tokens"));
                assertTrue(seen.get(1).has("max_tokens"));
                assertEquals(0, provider.capabilityCacheSize(), "Must not cache rejected swap: " + attempt2Body);
                assertTrue(ex.userMessage().contains("sentinel-attempt-1"),
                        "Expected original attempt-1 error, got: " + ex.userMessage());
                assertFalse(ex.userMessage().contains("Unsupported parameter: 'max_tokens'"),
                        "Must not surface attempt-2 swapped-param error: " + ex.userMessage());

                // Next call still starts with max_completion_tokens (no ping-pong).
                seen.clear();
                activeHandler.set((ex2, body) -> {
                    seen.add(JsonParser.parseString(body).getAsJsonObject());
                    sendJson(ex2, 200, okBody);
                });
                provider.generateReply(
                        turnRequest("req-1d-swap-next", "hi", HeldItemSnapshot.emptyHand(), false),
                        CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                assertEquals(1, seen.size());
                assertTrue(seen.get(0).has("max_completion_tokens"));
            });
        }

        // Two-mismatch convergence across 3 calls.
        checks.add(() -> {
            OpenAiCompatibleCloudProvider provider =
                    freshProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 5_000);
            List<JsonObject> seen = new CopyOnWriteArrayList<>();
            activeHandler.set((ex, body) -> {
                JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                seen.add(req);
                if (req.has("max_completion_tokens")) {
                    sendJson(ex, 400, "{\"error\":{\"param\":\"max_completion_tokens\","
                            + "\"message\":\"Unsupported parameter: 'max_completion_tokens'\"}}");
                } else if (req.has("reasoning_effort")) {
                    sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\","
                            + "\"message\":\"Unsupported parameter: 'reasoning_effort' sentinel-effort\"}}");
                } else {
                    sendJson(ex, 200, okBody);
                }
            });

            NativeTurnException call1Ex = assertFailsWithTurnException(provider.generateReply(
                    turnRequest("req-1d-conv-1", "hi", HeldItemSnapshot.emptyHand(), false),
                    CancellationToken.NONE));
            assertEquals(2, seen.size());
            assertTrue(call1Ex.userMessage().contains("sentinel-effort"),
                    "Expected attempt-2 reasoning_effort error, got: " + call1Ex.userMessage());
            assertEquals(1, provider.capabilityCacheSize());

            seen.clear();
            AriaProtocolModels.CompanionReplyResponse call2 = provider.generateReply(
                    turnRequest("req-1d-conv-2", "hi", HeldItemSnapshot.emptyHand(), false),
                    CancellationToken.NONE).get(5, TimeUnit.SECONDS);
            assertEquals("OK", call2.dialogue);
            assertEquals(2, seen.size());
            assertTrue(seen.get(0).has("max_tokens"));
            assertEquals("low", seen.get(0).get("reasoning_effort").getAsString());
            assertTrue(seen.get(1).has("max_tokens"));
            assertFalse(seen.get(1).has("reasoning_effort"));

            seen.clear();
            AriaProtocolModels.CompanionReplyResponse call3 = provider.generateReply(
                    turnRequest("req-1d-conv-3", "hi", HeldItemSnapshot.emptyHand(), false),
                    CancellationToken.NONE).get(5, TimeUnit.SECONDS);
            assertEquals("OK", call3.dialogue);
            assertEquals(1, seen.size());
            assertTrue(seen.get(0).has("max_tokens"));
            assertFalse(seen.get(0).has("reasoning_effort"));
        });

        // reasoning_effort omission cached when attempt 2 fails on a different param (messages).
        checks.add(() -> {
            OpenAiCompatibleCloudProvider provider =
                    freshProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 5_000);
            List<JsonObject> seen = new CopyOnWriteArrayList<>();
            activeHandler.set((ex, body) -> {
                JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                seen.add(req);
                if (req.has("reasoning_effort")) {
                    sendJson(ex, 400, attempt1EffortBody);
                } else {
                    sendJson(ex, 400, "{\"error\":{\"param\":\"messages\",\"message\":\"bad messages\"}}");
                }
            });
            assertFailsWithTurnException(provider.generateReply(
                    turnRequest("req-1d-re-diff", "hi", HeldItemSnapshot.emptyHand(), false),
                    CancellationToken.NONE));
            assertEquals(2, seen.size());
            assertEquals(1, provider.capabilityCacheSize());

            seen.clear();
            activeHandler.set((ex, body) -> {
                seen.add(JsonParser.parseString(body).getAsJsonObject());
                sendJson(ex, 200, okBody);
            });
            provider.generateReply(
                    turnRequest("req-1d-re-diff-next", "hi", HeldItemSnapshot.emptyHand(), false),
                    CancellationToken.NONE).get(5, TimeUnit.SECONDS);
            assertEquals(1, seen.size());
            assertFalse(seen.get(0).has("reasoning_effort"));
        });

        // reasoning_effort omission NOT cached on generic 400, 500, or still param="reasoning_effort".
        record FailureReply(String label, int status, String body) {}
        for (FailureReply fail : List.of(
                new FailureReply("re-generic-400", 400, "{\"error\":{\"message\":\"bad request\"}}"),
                new FailureReply("re-500", 500, "{\"error\":{\"message\":\"internal error\"}}"),
                new FailureReply("re-same-param", 400,
                        "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"still invalid\"}}"))) {
            checks.add(() -> {
                OpenAiCompatibleCloudProvider provider =
                        freshProvider(CloudProviderPreset.OPENAI, "gpt-6-luna", 5_000);
                requestCount.set(0);
                activeHandler.set((ex, body) -> {
                    if (JsonParser.parseString(body).getAsJsonObject().has("reasoning_effort")) {
                        sendJson(ex, 400, attempt1EffortBody);
                    } else {
                        sendJson(ex, fail.status, fail.body);
                    }
                });
                assertFailsWithTurnException(provider.generateReply(
                        turnRequest("req-1d-" + fail.label, "hi", HeldItemSnapshot.emptyHand(), false),
                        CancellationToken.NONE));
                assertEquals(2, requestCount.get(), fail.label);
                assertEquals(0, provider.capabilityCacheSize(), fail.label + " must not cache effort omission");
            });
        }

        // Token-param swap NOT cached on attempt-2 generic 400, 500, or cancellation.
        for (FailureReply fail : List.of(
                new FailureReply("tok-generic-400", 400, "{\"error\":{\"message\":\"bad request\"}}"),
                new FailureReply("tok-500", 500, "{\"error\":{\"message\":\"internal error\"}}"))) {
            checks.add(() -> {
                OpenAiCompatibleCloudProvider provider =
                        freshProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "compat-nocache", 5_000);
                requestCount.set(0);
                activeHandler.set((ex, body) -> {
                    if (JsonParser.parseString(body).getAsJsonObject().has("max_tokens")) {
                        sendJson(ex, 400, attempt1CompatBody);
                    } else {
                        sendJson(ex, fail.status, fail.body);
                    }
                });
                assertFailsWithTurnException(provider.generateReply(
                        turnRequest("req-1d-" + fail.label, "hi", HeldItemSnapshot.emptyHand(), false),
                        CancellationToken.NONE));
                assertEquals(2, requestCount.get(), fail.label);
                assertEquals(0, provider.capabilityCacheSize(), fail.label + " must not cache token swap");
            });
        }

        checks.add(() -> {
            OpenAiCompatibleCloudProvider provider =
                    freshProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "compat-cancel", 10_000);
            CountDownLatch a2Arrived = new CountDownLatch(1);
            CountDownLatch a2Release = new CountDownLatch(1);
            CountDownLatch a2Done = new CountDownLatch(1);
            activeHandler.set((ex, body) -> {
                if (JsonParser.parseString(body).getAsJsonObject().has("max_tokens")) {
                    sendJson(ex, 400, attempt1CompatBody);
                    return;
                }
                try {
                    a2Arrived.countDown();
                    try {
                        a2Release.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    try {
                        sendJson(ex, 200, okBody);
                    } catch (IOException ignored) {
                        // Client cancelled.
                    }
                } finally {
                    a2Done.countDown();
                }
            });
            try {
                TestCancellationToken token = new TestCancellationToken();
                CompletableFuture<?> fut = provider.generateReply(
                        turnRequest("req-1d-tok-cancel", "hi", HeldItemSnapshot.emptyHand(), false), token);
                assertTrue(a2Arrived.await(3, TimeUnit.SECONDS));
                token.cancel("cancel_before_cache");
                assertTrue(fut.isCancelled());
                a2Release.countDown();
                assertTrue(a2Done.await(3, TimeUnit.SECONDS));
                assertEquals(0, provider.capabilityCacheSize(), "Cancelled retry must not cache token swap");
            } finally {
                a2Release.countDown();
                if (a2Arrived.getCount() == 0) {
                    a2Done.await(3, TimeUnit.SECONDS);
                }
            }
        });

        assertAll(checks);
    }

    @Test
    void cachesTokenSwapOnAttemptTwoValueOrRangeErrorOnlyWhenAttemptOneExplicitlyUnsupported() {
        String okBody = "{\"choices\":[{\"message\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}";
        String attempt1Unsupported = "{\"error\":{\"param\":\"max_tokens\",\"code\":\"unsupported_parameter\","
                + "\"message\":\"Unsupported parameter: 'max_tokens'. Use 'max_completion_tokens' instead.\"}}";
        String attempt2AboveMax = "{\"error\":{\"param\":\"max_completion_tokens\",\"code\":\"integer_above_max_value\","
                + "\"message\":\"max_completion_tokens must be <= 4096\"}}";
        String attempt2Unsupported = "{\"error\":{\"param\":\"max_completion_tokens\",\"code\":\"unsupported_parameter\","
                + "\"message\":\"Unsupported parameter: 'max_completion_tokens'\"}}";

        assertAll(
                () -> {
                    OpenAiCompatibleCloudProvider provider =
                            freshProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "compat-cap", 5_000);
                    List<JsonObject> seen = new CopyOnWriteArrayList<>();
                    activeHandler.set((ex, body) -> {
                        JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                        seen.add(req);
                        sendJson(ex, 400, req.has("max_tokens") ? attempt1Unsupported : attempt2AboveMax);
                    });
                    NativeTurnException ex = assertFailsWithTurnException(provider.generateReply(
                            turnRequest("req-w4-cap-1", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE));
                    assertEquals(2, seen.size());
                    assertTrue(seen.get(0).has("max_tokens"));
                    assertTrue(seen.get(1).has("max_completion_tokens"));
                    assertEquals(1, provider.capabilityCacheSize());
                    assertTrue(ex.userMessage().contains("<= 4096"),
                            "Expected attempt-2 cap error, got: " + ex.userMessage());
                    assertFalse(ex.userMessage().contains("Unsupported parameter: 'max_tokens'"),
                            "Must not surface attempt-1 error: " + ex.userMessage());

                    seen.clear();
                    activeHandler.set((ex2, body) -> {
                        seen.add(JsonParser.parseString(body).getAsJsonObject());
                        sendJson(ex2, 200, okBody);
                    });
                    provider.generateReply(
                            turnRequest("req-w4-cap-2", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                    assertEquals(1, seen.size());
                    assertTrue(seen.get(0).has("max_completion_tokens"));
                    assertFalse(seen.get(0).has("max_tokens"));
                },
                () -> {
                    OpenAiCompatibleCloudProvider provider =
                            freshProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "compat-both-unsup", 5_000);
                    List<JsonObject> seen = new CopyOnWriteArrayList<>();
                    activeHandler.set((ex, body) -> {
                        JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                        seen.add(req);
                        sendJson(ex, 400, req.has("max_tokens") ? attempt1Unsupported : attempt2Unsupported);
                    });
                    NativeTurnException ex = assertFailsWithTurnException(provider.generateReply(
                            turnRequest("req-w4-unsup-1", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE));
                    assertEquals(2, seen.size());
                    assertEquals(0, provider.capabilityCacheSize());
                    assertTrue(ex.userMessage().contains("Unsupported parameter: 'max_tokens'"),
                            "Expected attempt-1 error, got: " + ex.userMessage());
                    assertFalse(ex.userMessage().contains("Unsupported parameter: 'max_completion_tokens'"),
                            "Must not surface attempt-2 unsupported error: " + ex.userMessage());

                    seen.clear();
                    activeHandler.set((ex2, body) -> {
                        seen.add(JsonParser.parseString(body).getAsJsonObject());
                        sendJson(ex2, 200, okBody);
                    });
                    provider.generateReply(
                            turnRequest("req-w4-unsup-2", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE).get(5, TimeUnit.SECONDS);
                    assertEquals(1, seen.size());
                    assertTrue(seen.get(0).has("max_tokens"));
                },
                () -> {
                    // Bare param-only attempt-1 400 lacks an explicit unsupported signal, so stay uncached.
                    OpenAiCompatibleCloudProvider provider =
                            freshProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "compat-bare-a1", 5_000);
                    requestCount.set(0);
                    activeHandler.set((ex, body) -> {
                        JsonObject req = JsonParser.parseString(body).getAsJsonObject();
                        sendJson(ex, 400, req.has("max_tokens")
                                ? "{\"error\":{\"param\":\"max_tokens\"}}"
                                : attempt2AboveMax);
                    });
                    NativeTurnException ex = assertFailsWithTurnException(provider.generateReply(
                            turnRequest("req-w4-bare-1", "hi", HeldItemSnapshot.emptyHand(), false),
                            CancellationToken.NONE));
                    assertEquals(2, requestCount.get());
                    assertEquals(0, provider.capabilityCacheSize());
                    assertFalse(ex.userMessage().contains("<= 4096"),
                            "Expected attempt-1 error when attempt 1 was not explicitly unsupported: "
                                    + ex.userMessage());
                });
    }

    @Test
    void omitsReasoningEffortOnExplicitParamEnumNotOneOfErrorAndCachesForNone() throws Exception {
        CloudProviderConfig lunaCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, baseUrl(), "gpt-6-luna", 5_000, 2_048);
        OpenAiCompatibleCloudProvider provider = freshProvider(lunaCfg);
        List<JsonObject> seen = new CopyOnWriteArrayList<>();
        activeHandler.set((ex, body) -> {
            JsonObject req = JsonParser.parseString(body).getAsJsonObject();
            seen.add(req);
            if (req.has("reasoning_effort") && "none".equals(req.get("reasoning_effort").getAsString())) {
                sendJson(ex, 400, "{\"error\":{\"param\":\"reasoning_effort\",\"type\":\"invalid_request_error\","
                        + "\"code\":null,\"message\":\"'none' is not one of ['low', 'medium', 'high']\"}}");
                return;
            }
            sendJson(ex, 200, "{\"model\":\"gpt-6-luna\",\"choices\":[{\"message\":{\"content\":\"OK\"}}]}");
        });

        CloudConnectionTestResult probe1 = provider.testConnectionAsync(lunaCfg, null).get(5, TimeUnit.SECONDS);
        assertTrue(probe1.success(), probe1.userMessage());
        assertEquals(2, seen.size());
        assertEquals("none", seen.get(0).get("reasoning_effort").getAsString());
        assertFalse(seen.get(1).has("reasoning_effort"));
        assertEquals(1, probe1.usage().retryCount);

        seen.clear();
        CloudConnectionTestResult probe2 = provider.testConnectionAsync(lunaCfg, null).get(5, TimeUnit.SECONDS);
        assertTrue(probe2.success(), probe2.userMessage());
        assertEquals(1, seen.size());
        assertFalse(seen.get(0).has("reasoning_effort"));

        // Omission is scoped to "none"; ordinary "low" stays intact.
        seen.clear();
        provider.generateReply(
                turnRequest("req-3-low", "hi", HeldItemSnapshot.emptyHand(), false),
                CancellationToken.NONE).get(5, TimeUnit.SECONDS);
        assertEquals(1, seen.size());
        assertEquals("low", seen.get(0).get("reasoning_effort").getAsString());
    }

    @Test
    void rejectsAdaptationRetryWhenSwappedPayloadExceedsMaxRequestBytes() {
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl(), "compat-max-bytes", 5_000, 512);
        OpenAiCompatibleCloudProvider provider = freshProvider(cfg);
        long fixedNowMs = 1_766_000_000_000L;
        NativeTurnRequest seedReq = new NativeTurnRequest(
                "req-8a-tight", SESSION, "A", false, HeldItemSnapshot.emptyHand(),
                fixedNowMs, "minecraft:overworld", List.of());
        int seedLen = ProtocolConstants.GSON.toJson(CloudPromptAssembler.buildTurnRequestPayload(cfg, seedReq))
                .getBytes(StandardCharsets.UTF_8).length;
        int targetLen = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES - 5;
        assertTrue(targetLen > seedLen);
        NativeTurnRequest tightReq = new NativeTurnRequest(
                "req-8a-tight", SESSION, "A".repeat(1 + targetLen - seedLen), false,
                HeldItemSnapshot.emptyHand(), fixedNowMs, "minecraft:overworld", List.of());
        int actualLen = ProtocolConstants.GSON.toJson(CloudPromptAssembler.buildTurnRequestPayload(cfg, tightReq))
                .getBytes(StandardCharsets.UTF_8).length;
        assertEquals(targetLen, actualLen);

        requestCount.set(0);
        activeHandler.set((ex, body) -> sendJson(ex, 400,
                "{\"error\":{\"param\":\"max_tokens\",\"code\":\"unsupported_parameter\","
                        + "\"message\":\"Unsupported parameter: 'max_tokens'. Use 'max_completion_tokens' instead.\"}}"));
        NativeTurnException ex = assertFailsWithTurnException(
                provider.generateReply(tightReq, CancellationToken.NONE));
        assertEquals(CloudErrorCategory.REQUEST_TOO_LARGE.errorCode(), ex.errorCode());
        assertEquals(1, requestCount.get());
        assertEquals(0, provider.capabilityCacheSize());
    }

    @Test
    void appliesRemainingTimeoutBudgetToAdaptationRetry() throws Exception {
        OpenAiCompatibleCloudProvider provider =
                freshProvider(CloudProviderPreset.OPENAI_COMPATIBLE, "compat-budget", 1_500);
        ScheduledThreadPoolExecutor sched = deadlineSchedulerOf(provider);
        String compatBody = "{\"error\":{\"param\":\"max_tokens\","
                + "\"message\":\"unsupported, use max_completion_tokens\"}}";

        CountDownLatch a1Arrived = new CountDownLatch(1);
        CountDownLatch a1Delay = new CountDownLatch(1);
        CountDownLatch a1Done = new CountDownLatch(1);
        CountDownLatch a2Arrived = new CountDownLatch(1);
        CountDownLatch a2Release = new CountDownLatch(1);
        CountDownLatch a2Done = new CountDownLatch(1);

        activeHandler.set((ex, body) -> {
            if (JsonParser.parseString(body).getAsJsonObject().has("max_tokens")) {
                try {
                    a1Arrived.countDown();
                    try {
                        a1Delay.await(900, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    try {
                        sendJson(ex, 400, compatBody);
                    } catch (IOException ignored) {
                        // Client already timed out.
                    }
                } finally {
                    a1Done.countDown();
                }
                return;
            }
            try {
                a2Arrived.countDown();
                try {
                    a2Release.await(4, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                try {
                    sendJson(ex, 200, "{\"choices\":[{\"message\":{\"content\":\"late\"}}]}");
                } catch (IOException ignored) {
                    // Client already timed out.
                }
            } finally {
                a2Done.countDown();
            }
        });

        try {
            long startNanos = System.nanoTime();
            CompletableFuture<?> fut = provider.generateReply(
                    turnRequest("req-8b-budget", "hi", HeldItemSnapshot.emptyHand(), false),
                    CancellationToken.NONE);
            assertTrue(a1Arrived.await(3, TimeUnit.SECONDS));
            assertTrue(awaitCondition(() -> !sched.getQueue().isEmpty(), 500));
            Object a1Task = sched.getQueue().peek();
            assertNotNull(a1Task);

            assertTrue(a2Arrived.await(3, TimeUnit.SECONDS));
            AtomicReference<ScheduledFuture<?>> a2TaskRef = new AtomicReference<>();
            assertTrue(awaitCondition(() -> {
                ScheduledFuture<?> candidate = findOtherDeadlineTask(sched, a1Task);
                if (candidate != null) {
                    a2TaskRef.set(candidate);
                    return true;
                }
                return false;
            }, 500), "Expected attempt-2 deadline task to be scheduled");
            long remainingDelayMs = a2TaskRef.get().getDelay(TimeUnit.MILLISECONDS);
            assertTrue(remainingDelayMs <= 750L,
                    "Expected remaining timeout delay <= 750 ms (not full 1500 ms), got " + remainingDelayMs);

            NativeTurnException timeoutEx = assertFailsWithTurnException(fut);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertEquals(CloudErrorCategory.TIMEOUT.errorCode(), timeoutEx.errorCode());
            assertTrue(elapsedMs < 2_100L, "Expected total timeout < 2100 ms, got " + elapsedMs);
            assertEquals(2, requestCount.get());
            assertEquals(0, provider.capabilityCacheSize());
        } finally {
            a1Delay.countDown();
            a2Release.countDown();
            if (a1Arrived.getCount() == 0) {
                a1Done.await(3, TimeUnit.SECONDS);
            }
            if (a2Arrived.getCount() == 0) {
                a2Done.await(3, TimeUnit.SECONDS);
            }
        }
    }

    private OpenAiCompatibleCloudProvider freshProvider(CloudProviderPreset preset, String model, int timeoutMs) {
        return freshProvider(new CloudProviderConfig(preset, baseUrl(), model, timeoutMs, 1_024));
    }

    private OpenAiCompatibleCloudProvider freshProvider(CloudProviderConfig config) {
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential("sk-w3c2-test-key", baseUrl());
        return createProvider(new AtomicReference<>(config), store);
    }

    private static ScheduledThreadPoolExecutor deadlineSchedulerOf(OpenAiCompatibleCloudProvider provider)
            throws Exception {
        Field schedField = OpenAiCompatibleCloudProvider.class.getDeclaredField("deadlineScheduler");
        schedField.setAccessible(true);
        return (ScheduledThreadPoolExecutor) schedField.get(provider);
    }

    private static ScheduledFuture<?> findOtherDeadlineTask(ScheduledThreadPoolExecutor sched, Object excluded) {
        for (Runnable queued : sched.getQueue()) {
            if (queued != excluded && queued instanceof ScheduledFuture<?> sf) {
                return sf;
            }
        }
        return null;
    }

    private static boolean awaitCondition(BooleanSupplier condition, long timeoutMs) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadlineNanos) {
                return condition.getAsBoolean();
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
        return true;
    }

    private static AmbientReactionRequest sampleAmbientRequest(String factSummary, List<String> recentNotices) {
        return new AmbientReactionRequest(
                SESSION, "aria", CompanionMood.CALM, PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                factSummary, "石塔", "前方", "minecraft:overworld", "day", 1.0d, recentNotices);
    }

    private static NativeTurnRequest turnRequest(
            String reqId, String message, HeldItemSnapshot item, boolean detailRequested) {
        return new NativeTurnRequest(
                reqId,
                SESSION,
                message,
                detailRequested,
                item,
                System.currentTimeMillis(),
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

    private static NativeTurnException assertFailsWithTurnException(CompletableFuture<?> future) {
        ExecutionException exec = assertThrows(ExecutionException.class, () -> future.get(6, TimeUnit.SECONDS));
        assertInstanceOf(
                NativeTurnException.class,
                exec.getCause(),
                "Expected NativeTurnException, got: " + exec.getCause());
        return (NativeTurnException) exec.getCause();
    }

    private static final class TestCancellationToken implements CancellationToken {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile String reason = "";
        private final List<Runnable> listeners = new ArrayList<>();

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public String cancellationReason() {
            return reason;
        }

        @Override
        public void onCancel(Runnable listener) {
            if (listener == null) {
                return;
            }
            boolean runNow;
            synchronized (listeners) {
                runNow = cancelled.get();
                if (!runNow) {
                    listeners.add(listener);
                }
            }
            if (runNow) {
                listener.run();
            }
        }

        void cancel(String reason) {
            List<Runnable> toRun;
            synchronized (listeners) {
                if (!cancelled.compareAndSet(false, true)) {
                    return;
                }
                this.reason = reason;
                toRun = new ArrayList<>(listeners);
                listeners.clear();
            }
            for (Runnable r : toRun) {
                r.run();
            }
        }
    }
}
