package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.client.dialogue.SettingsViewState;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SecretRedactor;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Independent QA black-box integration suite for J2 — Pure-Java Cloud LLM Integration & In-Game Settings UI.
 *
 * <p>Exercises the full integrated production chain ({@link SettingsViewState} + {@link CloudConfigManager}
 * + {@link McRegistrationHooks#createBridgeService(AriaConfig, CloudConfigManager)} + {@link AriaBridgeService}
 * + {@link DialogueViewState}) against QA-owned loopback {@code 127.0.0.1} mock OpenAI HTTP servers only.
 * Zero Python, zero Node.js, zero external network access, and zero real API keys.
 */
class J2CloudIntegrationBlackBoxTest {
    private static final String DEFAULT_ZH_QUESTION = "这个有什么用？";
    private static final String DEFAULT_EN_QUESTION = "What is this item useful for in survival?";

    @TempDir
    Path tempDir;

    private final List<AriaBridgeService> managedBridges = new ArrayList<>();
    private final List<CloudConfigManager> managedConfigManagers = new ArrayList<>();
    private final List<LocalMockOpenAiServer> managedServers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService bridge : managedBridges) {
            try {
                bridge.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup across isolated QA scenarios.
            }
        }
        managedBridges.clear();
        for (CloudConfigManager manager : managedConfigManagers) {
            try {
                manager.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup across isolated QA scenarios.
            }
        }
        managedConfigManagers.clear();
        for (LocalMockOpenAiServer server : managedServers) {
            try {
                server.close();
            } catch (Exception ignored) {
                // Best-effort cleanup across isolated QA scenarios.
            }
        }
        managedServers.clear();
    }

    private AriaBridgeService track(AriaBridgeService bridge) {
        managedBridges.add(bridge);
        return bridge;
    }

    private CloudConfigManager track(CloudConfigManager manager) {
        managedConfigManagers.add(manager);
        return manager;
    }

    private LocalMockOpenAiServer startMockServer() throws IOException {
        LocalMockOpenAiServer server = new LocalMockOpenAiServer();
        managedServers.add(server);
        return server;
    }

    private static SessionContext randomOpaqueSession(String playerUuid) {
        String sessToken = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String saveToken = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return new SessionContext("sess-qa-j2-" + sessToken, "save-qa-j2-" + saveToken, playerUuid);
    }

    private static String randomMockSkKey() {
        return "sk-qa-mock-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static String randomOpaqueNonSkKey() {
        return "qa-opaque-secret-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static boolean isLoopbackPortListening(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 150);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private static int findGuaranteedClosedLoopbackPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    private static String jsonEscape(String raw) {
        return ProtocolConstants.GSON.toJson(raw == null ? "" : raw);
    }

    private static String buildChatCompletionJson(
            String model, String contentJsonLiteral, String usageJsonFragmentOrNull) {
        String usageSection = usageJsonFragmentOrNull == null
                ? ""
                : ",\n  \"usage\": " + usageJsonFragmentOrNull;
        return """
                {
                  "id": "chatcmpl-qa-%s",
                  "object": "chat.completion",
                  "model": %s,
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": %s
                      },
                      "finish_reason": "stop"
                    }
                  ]%s
                }
                """.formatted(
                UUID.randomUUID().toString().substring(0, 8),
                jsonEscape(model),
                contentJsonLiteral,
                usageSection);
    }

    private static String buildStructuredContentJsonLiteral(String dialogue, String bubble) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", dialogue);
        if (bubble != null) {
            inner.addProperty("overhead_bubble", bubble);
        }
        return jsonEscape(ProtocolConstants.GSON.toJson(inner));
    }

    private record RecordedHttpRequest(
            String method,
            String path,
            String authorizationHeader,
            String contentTypeHeader,
            String acceptHeader,
            String rawBody) {
        JsonObject bodyJson() {
            JsonElement el = JsonParser.parseString(rawBody);
            return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
        }
    }

    @FunctionalInterface
    private interface MockExchangeHandler {
        void handle(HttpExchange exchange, RecordedHttpRequest recorded) throws IOException;
    }

    /**
     * QA-owned loopback-only OpenAI Chat Completions mock HTTP server ({@code 127.0.0.1} ephemeral port).
     */
    private static final class LocalMockOpenAiServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor;
        private final int port;
        private final AtomicInteger requestCount = new AtomicInteger(0);
        private final List<RecordedHttpRequest> requests = new CopyOnWriteArrayList<>();
        private final AtomicReference<MockExchangeHandler> handlerRef = new AtomicReference<>();

        LocalMockOpenAiServer() throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.port = this.server.getAddress().getPort();
            AtomicInteger idx = new AtomicInteger(1);
            this.executor = Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "qa-mock-openai-" + port + "-" + idx.getAndIncrement());
                t.setDaemon(true);
                return t;
            });
            this.server.setExecutor(this.executor);
            this.handlerRef.set((exchange, req) -> {
                String body = buildChatCompletionJson(
                        "qa-default-model",
                        buildStructuredContentJsonLiteral("默认模拟回复。", "模拟就绪"),
                        "{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}");
                sendJson(exchange, 200, body);
            });
            this.server.createContext("/v1/chat/completions", exchange -> {
                String rawBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                RecordedHttpRequest recorded = new RecordedHttpRequest(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        exchange.getRequestHeaders().getFirst("Accept"),
                        rawBody);
                requests.add(recorded);
                requestCount.incrementAndGet();
                try {
                    handlerRef.get().handle(exchange, recorded);
                } catch (IOException ignored) {
                    // Expected when client aborts/cancels/truncates oversized streams early.
                } finally {
                    exchange.close();
                }
            });
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + port + "/v1";
        }

        String chatCompletionsUrl() {
            return baseUrl() + "/chat/completions";
        }

        int requestCount() {
            return requestCount.get();
        }

        List<RecordedHttpRequest> requests() {
            return List.copyOf(requests);
        }

        void setHandler(MockExchangeHandler handler) {
            handlerRef.set(handler);
        }

        static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        }

        static void sendPlainText(HttpExchange exchange, int status, String text) throws IOException {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private record RecordedError(String requestId, String errorCode, String userMessage) {}

    private static final class UiTestHarness {
        final OverheadBubbleState bubbleState = new OverheadBubbleState();
        final DialogueViewState viewState = new DialogueViewState(bubbleState);
        final ConcurrentLinkedQueue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();
        final AtomicInteger replyCallbackCount = new AtomicInteger(0);
        final List<AriaProtocolModels.CompanionReplyResponse> deliveredReplies = new CopyOnWriteArrayList<>();
        final List<RecordedError> deliveredErrors = new CopyOnWriteArrayList<>();
        final List<ConnectionState> connectionStates = new CopyOnWriteArrayList<>();
        final List<String> sessionTransitions = new CopyOnWriteArrayList<>();

        final DialogueUiCallback callback = new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replyCallbackCount.incrementAndGet();
                deliveredReplies.add(reply);
                viewState.onReplyReceived(reply);
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                deliveredErrors.add(new RecordedError(requestId, errorCode, userMessage));
                viewState.onError(requestId, errorCode, userMessage);
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                viewState.onPendingChanged(pending, activeRequestId);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                connectionStates.add(state);
                viewState.onConnectionStateChanged(state, detail);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                viewState.onOverheadBubble(speaker, bubbleText, durationMs);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                sessionTransitions.add(newSession == null ? "NULL" : newSession.sessionId());
                viewState.onSessionChanged(newSession);
            }
        };

        void attachTo(AriaBridgeService bridge) {
            bridge.setUiExecutor(uiQueue::add);
            bridge.setUiCallback(callback);
        }

        void pumpUi() {
            Runnable task;
            while ((task = uiQueue.poll()) != null) {
                task.run();
            }
        }

        void awaitUntil(BooleanSupplier condition, long timeoutMs, String failureMessage) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (System.nanoTime() < deadline) {
                pumpUi();
                if (condition.getAsBoolean()) {
                    pumpUi();
                    return;
                }
                Thread.sleep(5L);
            }
            pumpUi();
            assertTrue(condition.getAsBoolean(), failureMessage);
        }

        void settle(long durationMs) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(durationMs);
            while (System.nanoTime() < deadline) {
                pumpUi();
                Thread.sleep(5L);
            }
            pumpUi();
        }

        long countRole(DialogueViewState.EntryRole role) {
            return viewState.getEntries().stream().filter(e -> e.role() == role).count();
        }
    }

    /**
     * Explicit game-thread boundary bridge for headless L2 black-box tests.
     * Deliberately fails if native J2 ever falls back to legacy {@link #captureSnapshotAsync}.
     */
    private static final class MainHandOnlyGameBridge implements GameThreadBridge {
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(null);
        final AtomicReference<HeldItemSnapshot> mainHand = new AtomicReference<>(HeldItemSnapshot.emptyHand());
        final AtomicReference<String> dimension = new AtomicReference<>("minecraft:overworld");
        final AtomicReference<CompletableFuture<MainHandCaptureResult>> customCaptureFuture =
                new AtomicReference<>(null);
        final AtomicInteger mainHandCaptureCalls = new AtomicInteger(0);
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();

        @Override
        public void runOnServerThread(Runnable task) {
            if (task != null) {
                task.run();
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            throw new AssertionError("Pure-Java J2 held-item Q&A must use captureMainHandAsync, not captureSnapshotAsync");
        }

        @Override
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            mainHandCaptureCalls.incrementAndGet();
            CompletableFuture<MainHandCaptureResult> custom = customCaptureFuture.get();
            if (custom != null) {
                return custom;
            }
            if (!isSessionStillCurrent(session)) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("session_stale"));
            }
            return CompletableFuture.completedFuture(
                    MainHandCaptureResult.of(mainHand.get(), dimension.get(), System.currentTimeMillis()));
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            if (!isSessionStillCurrent(session)) {
                return ApplyOutcome.REJECTED_STALE;
            }
            appliedActions.add(action);
            return ApplyOutcome.APPLIED;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return isSessionStillCurrent(session);
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return session != null && session.equals(liveSession.get());
        }
    }

    private final class IntegratedJ2Stack {
        final Path configPath;
        final CloudConfigManager configManager;
        final AriaBridgeService bridge;
        final MainHandOnlyGameBridge gameBridge;
        final UiTestHarness ui;
        final SettingsViewState settings;
        final SessionContext initialSession;

        IntegratedJ2Stack(String configFileName, NativeRuntimeMode mode) {
            this.configPath = tempDir.resolve(configFileName);
            this.configManager = track(new CloudConfigManager(mode, this.configPath));
            this.bridge = track(McRegistrationHooks.createBridgeService(
                    AriaConfig.forNativeMode(mode, 5_000), this.configManager));
            this.gameBridge = new MainHandOnlyGameBridge();
            this.initialSession = randomOpaqueSession(UUID.randomUUID().toString());
            this.gameBridge.liveSession.set(this.initialSession);
            this.gameBridge.mainHand.set(HeldItemSnapshot.of(
                    "create:brass_hand", "黄铜手部零件", 2, 0, 0, List.of("minecraft:unbreaking:1"), Map.of()));
            this.bridge.setGameBridge(this.gameBridge);
            this.ui = new UiTestHarness();
            this.ui.attachTo(this.bridge);
            this.bridge.onSessionStarted(this.initialSession);
            this.ui.pumpUi();
            this.settings = new SettingsViewState(this.configManager);
        }

        void configureAndSaveViaSettings(String baseUrl, String modelId, String apiKeyOrNull, int timeoutMs) {
            settings.selectPreset(CloudProviderPreset.OPENAI_COMPATIBLE);
            settings.setBaseUrl(baseUrl);
            settings.setModelId(modelId);
            settings.setTimeoutMs(timeoutMs);
            if (apiKeyOrNull != null) {
                settings.setApiKeyInput(apiKeyOrNull);
            }
            assertTrue(settings.save(configManager), "Expected SettingsViewState.save to succeed: " + settings.getStatusMessage());
            bridge.syncNativeConnectionState(configManager.currentConnectionState(), configManager.currentStatusDetail());
            ui.pumpUi();
        }
    }

    private static void assertNoSecretLeak(String secret, String label, String text) {
        if (text == null || secret == null || secret.isEmpty()) {
            return;
        }
        assertFalse(text.contains(secret), label + " leaked raw secret: " + text);
        if (secret.length() >= 12) {
            String tail = secret.substring(secret.length() - 8);
            assertFalse(text.contains(tail), label + " leaked secret suffix: " + text);
        }
    }

    // -------------------------------------------------------------------------
    // Scenario 1: Full pure-Java cloud inference chain (ZH + EN, held item, test connection, zero Python/Node/8765)
    // -------------------------------------------------------------------------
    @Test
    void scenario01_fullPureJavaCloudInferenceZhAndEnWithSettingsTestAndHeldItem() throws Exception {
        assertFalse(
                isLoopbackPortListening(AriaConfig.DEFAULT_PORT),
                "Precondition: port 8765 must NOT be listening in pure-Java J2 verification");

        LocalMockOpenAiServer mock = startMockServer();
        String mockKey = randomMockSkKey();
        String modelId = "qa-cloud-model-v2";

        mock.setHandler((exchange, req) -> {
            assertEquals("POST", req.method());
            assertEquals("Bearer " + mockKey, req.authorizationHeader());
            assertTrue(req.contentTypeHeader() != null && req.contentTypeHeader().startsWith("application/json"));

            JsonObject body = req.bodyJson();
            assertEquals(modelId, body.get("model").getAsString());
            JsonArray messages = body.getAsJsonArray("messages");
            String messagesJson = messages.get(messages.size() - 1).toString();

            if (messagesJson.contains("\"ping\"")) {
                LocalMockOpenAiServer.sendJson(
                        exchange,
                        200,
                        buildChatCompletionJson(
                                modelId + "-resolved",
                                jsonEscape("OK"),
                                "{\"prompt_tokens\":12,\"completion_tokens\":2,\"total_tokens\":14}"));
                return;
            }
            if (messagesJson.contains("create:brass_hand") && messagesJson.contains(DEFAULT_ZH_QUESTION)) {
                LocalMockOpenAiServer.sendJson(
                        exchange,
                        200,
                        buildChatCompletionJson(
                                modelId,
                                buildStructuredContentJsonLiteral(
                                        "你手里拿的是机械动力的黄铜手部零件（create:brass_hand），常用于合成机械手与伸缩手。",
                                        "机械动力关键零件"),
                                "{\"prompt_tokens\":145,\"completion_tokens\":38,\"total_tokens\":183}"));
                return;
            }
            if (messagesJson.contains("minecraft:compass") && messagesJson.contains(DEFAULT_EN_QUESTION)) {
                assertTrue(messagesJson.contains("\\\"detail_requested\\\":true"));
                // Plain-text fallback + <think> stripping verification in English.
                LocalMockOpenAiServer.sendJson(
                        exchange,
                        200,
                        buildChatCompletionJson(
                                modelId,
                                jsonEscape("<think>hidden chain of thought</think>A Compass points toward your world spawn or a linked Lodestone so you can navigate back safely in survival."),
                                "{\"prompt_tokens\":120,\"completion_tokens\":29,\"total_tokens\":149}"));
                return;
            }
            LocalMockOpenAiServer.sendJson(exchange, 400, "{\"error\":{\"message\":\"unexpected payload\"}}");
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s01-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        assertEquals(0, mock.requestCount(), "No HTTP call allowed before explicit test/question");

        // Configure through SettingsViewState and run explicit Test Connection BEFORE saving.
        stack.settings.selectPreset(CloudProviderPreset.OPENAI_COMPATIBLE);
        stack.settings.setBaseUrl(mock.baseUrl());
        stack.settings.setModelId(modelId);
        stack.settings.setApiKeyInput(mockKey);
        assertTrue(stack.settings.isMaskApiKey(), "API key must be masked by default");
        assertNoSecretLeak(mockKey, "SettingsViewState.getDisplayApiKey", stack.settings.getDisplayApiKey());
        assertEquals(0, mock.requestCount(), "Typing settings must not trigger HTTP");

        assertTrue(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        stack.ui.awaitUntil(() -> !stack.settings.isTesting() && stack.settings.getLastTestResult() != null,
                5_000L, "Explicit testConnection did not complete");
        CloudConnectionTestResult testResult = stack.settings.getLastTestResult();
        assertTrue(testResult.success(), "Expected test connection success: " + testResult.userMessage());
        assertEquals(SettingsViewState.StatusTone.SUCCESS, stack.settings.getStatusTone());
        assertEquals(modelId + "-resolved", testResult.resolvedModel());
        assertEquals(1, mock.requestCount(), "Explicit test connection should send exactly 1 HTTP request");

        // Save config + session-only API key via SettingsViewState.
        assertTrue(stack.settings.save(stack.configManager));
        stack.bridge.syncNativeConnectionState(
                stack.configManager.currentConnectionState(), stack.configManager.currentStatusDetail());
        stack.ui.pumpUi();
        assertEquals("", stack.settings.getApiKeyInput(), "Transient API key input must be wiped after save");
        assertTrue(stack.settings.hasStoredCredentialForCurrentEndpoint());
        assertEquals(ConnectionState.CONNECTED_LIVE, stack.bridge.getConnectionState());
        assertTrue(Files.exists(stack.configPath), "Non-secret aria-cloud.json should be persisted");
        assertNoSecretLeak(mockKey, "aria-cloud.json", Files.readString(stack.configPath, StandardCharsets.UTF_8));

        // 1a. Simplified Chinese held-item Q&A (create:brass_hand -> structured JSON reply).
        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Chinese cloud reply timed out");
        assertTrue(stack.ui.deliveredErrors.isEmpty(), "Expected 0 errors, got: " + stack.ui.deliveredErrors);
        AriaProtocolModels.CompanionReplyResponse zhReply = stack.ui.deliveredReplies.get(0);
        assertEquals("ok", zhReply.status);
        assertEquals("java_live", zhReply.mode);
        assertEquals("NONE", zhReply.action.type);
        assertTrue(zhReply.dialogue.contains("黄铜手部零件"));
        assertTrue(zhReply.dialogue.contains("create:brass_hand"));
        assertEquals("机械动力关键零件", zhReply.overheadBubble);
        assertEquals(Optional.of("机械动力关键零件"), stack.ui.bubbleState.getActiveText());
        assertEquals(2, mock.requestCount());

        // 1b. English held-item Q&A (minecraft:compass, detailRequested=true -> plain text reply with <think> stripped).
        stack.gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "Compass", 1, 0, 0, List.of(), Map.of()));
        stack.ui.viewState.setDraftInput(DEFAULT_EN_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, true));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "English cloud reply timed out");
        assertTrue(stack.ui.deliveredErrors.isEmpty());
        AriaProtocolModels.CompanionReplyResponse enReply = stack.ui.deliveredReplies.get(1);
        assertEquals("ok", enReply.status);
        assertEquals("java_live", enReply.mode);
        assertEquals("NONE", enReply.action.type);
        assertTrue(enReply.dialogue.contains("Compass"));
        assertTrue(enReply.dialogue.contains("Lodestone"));
        assertFalse(enReply.dialogue.contains("hidden chain of thought"), "<think> block must be stripped");
        assertFalse(enReply.dialogue.contains("<think>"));
        assertNotNull(enReply.overheadBubble);
        assertFalse(enReply.overheadBubble.isBlank());
        assertEquals(3, mock.requestCount());
        assertFalse(isLoopbackPortListening(AriaConfig.DEFAULT_PORT));
    }

    // -------------------------------------------------------------------------
    // Scenario 2: Missing API Key -> 0 HTTP requests, missing_api_key, 0 fake replies
    // -------------------------------------------------------------------------
    @Test
    void scenario02_missingApiKeyFailsClosedWithZeroHttpCallsAndZeroFakeReplies() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s02-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);

        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", null, 5_000);
        assertFalse(stack.settings.hasStoredCredentialForCurrentEndpoint());
        assertFalse(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, stack.settings.getLastTestResult().errorCategory());
        assertEquals(0, mock.requestCount(), "Missing key testConnection must not hit HTTP");

        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected missing_api_key error");
        stack.ui.settle(100L);

        assertEquals(0, mock.requestCount(), "Missing API key MUST trigger 0 HTTP requests");
        assertEquals(0, stack.ui.replyCallbackCount.get(), "Missing API key MUST produce 0 replies");
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.ERROR));
        assertEquals("missing_api_key", stack.ui.deliveredErrors.get(0).errorCode());
        assertFalse(stack.ui.deliveredErrors.get(0).userMessage().contains("[离线测试模式]"));
    }

    // -------------------------------------------------------------------------
    // Scenario 3: Invalid API Key (HTTP 401 & 403 echoing secret) -> auth_failed, redacted, 0 retries
    // -------------------------------------------------------------------------
    @Test
    void scenario03_invalidApiKey401And403RedactedAndZeroAutoRetry() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s03-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);

        // 3a. HTTP 401 deliberately echoing sk- API key in JSON error body.
        String badSkKey = randomMockSkKey();
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                401,
                "{\"error\":{\"message\":\"Incorrect API key provided: Bearer " + badSkKey + " (" + badSkKey + ")\"}}"));
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", badSkKey, 5_000);

        // First verify SettingsViewState.testConnection redacts echoed secret on 401.
        assertTrue(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        stack.ui.awaitUntil(() -> !stack.settings.isTesting() && stack.settings.getLastTestResult() != null,
                5_000L, "401 testConnection did not complete");
        assertFalse(stack.settings.getLastTestResult().success());
        assertEquals(CloudErrorCategory.AUTHENTICATION_FAILED, stack.settings.getLastTestResult().errorCategory());
        assertNoSecretLeak(badSkKey, "settings.statusMessage(401)", stack.settings.getStatusMessage());
        assertNoSecretLeak(badSkKey, "lastTestResult.userMessage(401)", stack.settings.getLastTestResult().userMessage());
        assertEquals(1, mock.requestCount(), "401 testConnection must not retry");

        // Now verify DialogueViewState turn on 401.
        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected 401 auth_failed error");
        stack.ui.settle(200L);

        assertEquals(2, mock.requestCount(), "401 dialogue turn MUST send strictly 1 request (0 auto-retries)");
        assertEquals(0, stack.ui.replyCallbackCount.get());
        assertEquals("auth_failed", stack.ui.deliveredErrors.get(0).errorCode());
        assertNoSecretLeak(badSkKey, "dialogue error(401)", stack.ui.deliveredErrors.get(0).userMessage());
        assertNoSecretLeak(badSkKey, "dialogue statusNotice(401)", stack.ui.viewState.getStatusNotice());
        assertNoSecretLeak(badSkKey, "dialogue connectionDetail(401)", stack.ui.viewState.getConnectionDetail());

        // 3b. HTTP 403 deliberately echoing a non-sk opaque API key in plain text body.
        String badOpaqueKey = randomOpaqueNonSkKey();
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendPlainText(
                exchange,
                403,
                "Forbidden: credential " + badOpaqueKey + " lacks access to model"));
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", badOpaqueKey, 5_000);

        stack.ui.viewState.setDraftInput("这个能合成什么？");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected 403 auth_failed error");
        stack.ui.settle(200L);

        assertEquals(3, mock.requestCount(), "403 dialogue turn MUST send strictly 1 request (0 auto-retries)");
        assertEquals(0, stack.ui.replyCallbackCount.get());
        assertEquals("auth_failed", stack.ui.deliveredErrors.get(1).errorCode());
        assertNoSecretLeak(badOpaqueKey, "dialogue error(403)", stack.ui.deliveredErrors.get(1).userMessage());
        assertNoSecretLeak(badOpaqueKey, "dialogue statusNotice(403)", stack.ui.viewState.getStatusNotice());
        assertNoSecretLeak(badOpaqueKey, "dialogue connectionDetail(403)", stack.ui.viewState.getConnectionDetail());
    }

    // -------------------------------------------------------------------------
    // Scenario 4: HTTP 429 Rate Limited -> rate_limited, strictly 1 request (0 retries), draft restored
    // -------------------------------------------------------------------------
    @Test
    void scenario04_http429RateLimitedZeroAutoRetryAndDraftPreserved() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                429,
                "{\"error\":{\"message\":\"Rate limit exceeded, slow down\"}}"));

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s04-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        String originalDraft = "下界堡垒怎么找烈焰人刷怪笼最稳妥？";
        stack.ui.viewState.setDraftInput(originalDraft);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertEquals("", stack.ui.viewState.getDraftInput(), "Draft clears on initial submit");

        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected HTTP 429 rate_limited error");
        stack.ui.settle(250L);

        assertEquals(1, mock.requestCount(), "HTTP 429 MUST trigger strictly 1 request (0 automatic retries)");
        assertEquals(0, stack.ui.replyCallbackCount.get());
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertEquals("rate_limited", stack.ui.deliveredErrors.get(0).errorCode());
        assertEquals(
                originalDraft,
                stack.ui.viewState.getDraftInput(),
                "DialogueViewState MUST preserve/restore the player's draft on HTTP 429 rate_limited");
    }

    // -------------------------------------------------------------------------
    // Scenario 5: HTTP 500 & 503 -> provider_error, strictly 1 request each (0 retries), then recovery
    // -------------------------------------------------------------------------
    @Test
    void scenario05_http500And503ProviderErrorZeroAutoRetry() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s05-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        // 5a. HTTP 500
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange, 500, "{\"error\":{\"message\":\"Internal server failure\"}}"));
        stack.ui.viewState.setDraftInput("500 测试问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected 500 provider_error");
        stack.ui.settle(250L);
        assertEquals(1, mock.requestCount(), "HTTP 500 MUST send strictly 1 request (0 retries)");
        assertEquals("provider_error", stack.ui.deliveredErrors.get(0).errorCode());
        assertEquals(0, stack.ui.replyCallbackCount.get());

        // 5b. HTTP 503
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange, 503, "{\"error\":{\"message\":\"Service temporarily unavailable\"}}"));
        stack.ui.viewState.setDraftInput("503 测试问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected 503 provider_error");
        stack.ui.settle(250L);
        assertEquals(2, mock.requestCount(), "HTTP 503 MUST send strictly 1 request (0 retries)");
        assertEquals("provider_error", stack.ui.deliveredErrors.get(1).errorCode());
        assertEquals(0, stack.ui.replyCallbackCount.get());

        // 5c. Recovery on HTTP 200
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                200,
                buildChatCompletionJson(
                        "qa-model",
                        buildStructuredContentJsonLiteral("服务端恢复正常，可以继续提问。", "恢复正常"),
                        null)));
        stack.ui.viewState.setDraftInput("恢复测试");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected clean recovery after 500/503");
        assertEquals(3, mock.requestCount());
    }

    // -------------------------------------------------------------------------
    // Scenario 6: Network timeout (HTTP hang + main-hand capture hang) -> timeout, pending=false, cancel & recover
    // -------------------------------------------------------------------------
    @Test
    void scenario06_networkTimeoutHttpHangAndMainHandCaptureHangWithRecovery() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        CountDownLatch httpArrived = new CountDownLatch(1);
        CountDownLatch releaseHungHttp = new CountDownLatch(1);
        AtomicBoolean writeFailedAfterTimeout = new AtomicBoolean(false);

        mock.setHandler((exchange, req) -> {
            httpArrived.countDown();
            try {
                releaseHungHttp.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                LocalMockOpenAiServer.sendJson(
                        exchange,
                        200,
                        buildChatCompletionJson(
                                "qa-model",
                                buildStructuredContentJsonLiteral("超时后的迟到回复", "迟到"),
                                null));
            } catch (IOException ex) {
                writeFailedAfterTimeout.set(true);
            }
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s06-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        // Minimum valid timeout is 1,000 ms (CloudProviderConfig.MIN_TIMEOUT_MS).
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 1_000);

        // 6a. HTTP response hang exceeds configured 1000ms timeout.
        String httpHangDraft = "测试 HTTP 响应超时";
        stack.ui.viewState.setDraftInput(httpHangDraft);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertTrue(httpArrived.await(5, TimeUnit.SECONDS), "Hung HTTP request did not reach mock server");

        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                4_000L, "Expected timeout error on hung HTTP response");
        assertEquals("timeout", stack.ui.deliveredErrors.get(0).errorCode());
        assertFalse(stack.ui.viewState.isPending());
        assertEquals(1, mock.requestCount(), "Timeout MUST NOT auto-retry");
        assertEquals(httpHangDraft, stack.ui.viewState.getDraftInput(), "Draft should be restored on timeout");

        // Release hung mock handler -> late write must never pollute UI.
        releaseHungHttp.countDown();
        stack.ui.settle(150L);
        assertEquals(0, stack.ui.replyCallbackCount.get(), "Late response after timeout must be dropped");
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));

        // 6b. Main-hand capture hang exceeds configured 1000ms timeout -> 0 additional HTTP calls.
        CompletableFuture<MainHandCaptureResult> hungCapture = new CompletableFuture<>();
        stack.gameBridge.customCaptureFuture.set(hungCapture);
        String captureHangDraft = "测试主手采集挂起超时";
        stack.ui.viewState.setDraftInput(captureHangDraft);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));

        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                4_000L, "Expected timeout error on hung main-hand capture");
        assertEquals("timeout", stack.ui.deliveredErrors.get(1).errorCode());
        assertFalse(stack.ui.viewState.isPending());
        assertTrue(hungCapture.isCancelled(), "Hung main-hand capture future must be cancelled on timeout");
        assertEquals(1, mock.requestCount(), "Hung main-hand capture must trigger 0 HTTP requests");
        assertEquals(captureHangDraft, stack.ui.viewState.getDraftInput(), "Draft should be restored on capture timeout");

        // 6c. Recovery: clear custom capture + fast mock response -> succeeds cleanly.
        stack.gameBridge.customCaptureFuture.set(null);
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                200,
                buildChatCompletionJson(
                        "qa-model",
                        buildStructuredContentJsonLiteral("超时后新请求恢复成功。", "已恢复"),
                        null)));
        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected recovery after timeouts");
        assertEquals(2, mock.requestCount());
        assertTrue(stack.ui.deliveredReplies.get(0).dialogue.contains("恢复成功"));
    }

    // -------------------------------------------------------------------------
    // Scenario 7: Malformed JSON / Non-JSON -> malformed_response, safely ignored, no crash
    // -------------------------------------------------------------------------
    @Test
    void scenario07_malformedJsonAndNonJsonResponsesSafelyIgnored() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s07-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        List<String> brokenPayloads = List.of(
                "{\"id\":\"chatcmpl-trunc\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"截断半截",
                "<html><body>Not JSON at all</body></html>",
                "{\"id\":\"chatcmpl-empty\",\"choices\":[]}");

        for (int i = 0; i < brokenPayloads.size(); i++) {
            String payload = brokenPayloads.get(i);
            mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendPlainText(exchange, 200, payload));
            int expectedErrors = i + 1;
            stack.ui.viewState.setDraftInput("畸形响应测试 #" + expectedErrors);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
            stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == expectedErrors && !stack.ui.viewState.isPending(),
                    5_000L, "Expected malformed_response error #" + expectedErrors);
            assertEquals("malformed_response", stack.ui.deliveredErrors.get(i).errorCode());
            assertEquals(0, stack.ui.replyCallbackCount.get());
            assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        }
        assertEquals(3, mock.requestCount(), "Malformed responses must not trigger auto-retries");

        // Recover cleanly after malformed responses.
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                200,
                buildChatCompletionJson("qa-model", buildStructuredContentJsonLiteral("解析恢复正常。", "正常"), null)));
        stack.ui.viewState.setDraftInput("恢复问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected recovery after malformed responses");
    }

    // -------------------------------------------------------------------------
    // Scenario 8: Empty content or <think>-only content -> empty_response, zero empty messages
    // -------------------------------------------------------------------------
    @Test
    void scenario08_emptyContentAndThinkOnlyResponsesRejected() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s08-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        List<String> emptyContentLiterals = List.of(
                jsonEscape(""),
                "null",
                jsonEscape("<think>只有思考过程没有最终正文</think>   "),
                jsonEscape("{\"dialogue\":\"   \",\"overhead_bubble\":\"\"}"));

        for (int i = 0; i < emptyContentLiterals.size(); i++) {
            String literal = emptyContentLiterals.get(i);
            mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                    exchange, 200, buildChatCompletionJson("qa-model", literal, null)));
            int expectedErrors = i + 1;
            stack.ui.viewState.setDraftInput("空回复测试 #" + expectedErrors);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
            stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == expectedErrors && !stack.ui.viewState.isPending(),
                    5_000L, "Expected empty_response error #" + expectedErrors);
            assertEquals("empty_response", stack.ui.deliveredErrors.get(i).errorCode());
            assertEquals(0, stack.ui.replyCallbackCount.get());
            assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
            assertTrue(stack.ui.bubbleState.getActiveText().isEmpty(), "Empty reply must not populate overhead bubble");
        }
    }

    // -------------------------------------------------------------------------
    // Scenario 9: Oversized response (>131,072B) via Content-Length AND chunked stream -> response_too_large
    // -------------------------------------------------------------------------
    @Test
    void scenario09_oversizedResponsesContentLengthAndChunkedBlocked() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s09-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        String oversizedText = "A".repeat(OpenAiCompatibleCloudProvider.MAX_RESPONSE_BYTES + 8_192);
        String oversizedJson = buildChatCompletionJson("qa-model", jsonEscape(oversizedText), null);
        byte[] oversizedBytes = oversizedJson.getBytes(StandardCharsets.UTF_8);
        assertTrue(oversizedBytes.length > OpenAiCompatibleCloudProvider.MAX_RESPONSE_BYTES);

        // 9a. Explicit Content-Length header exceeding 131,072 bytes.
        mock.setHandler((exchange, req) -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, oversizedBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(oversizedBytes);
            }
        });
        stack.ui.viewState.setDraftInput("测试 Content-Length 超限");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected response_too_large on Content-Length");
        assertEquals("response_too_large", stack.ui.deliveredErrors.get(0).errorCode());
        assertEquals(0, stack.ui.replyCallbackCount.get());

        // 9b. Chunked transfer encoding (no Content-Length) streaming > MAX_RESPONSE_BYTES incrementally.
        mock.setHandler((exchange, req) -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, 0); // 0 => chunked transfer encoding
            byte[] chunk = "B".repeat(16_384).getBytes(StandardCharsets.UTF_8);
            int chunkCount = (OpenAiCompatibleCloudProvider.MAX_RESPONSE_BYTES / chunk.length) + 2;
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"".getBytes(StandardCharsets.UTF_8));
                for (int i = 0; i < chunkCount; i++) {
                    os.write(chunk);
                    os.flush();
                }
                os.write("\"}}]}".getBytes(StandardCharsets.UTF_8));
            }
        });
        stack.ui.viewState.setDraftInput("测试分块流超限");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected response_too_large on chunked stream");
        assertEquals("response_too_large", stack.ui.deliveredErrors.get(1).errorCode());
        assertEquals(0, stack.ui.replyCallbackCount.get());

        // Verify normal response succeeds afterward.
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                200,
                buildChatCompletionJson("qa-model", buildStructuredContentJsonLiteral("正常大小响应通过。", "正常"), null)));
        stack.ui.viewState.setDraftInput("正常大小问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected normal response after oversized rejections");
    }

    // -------------------------------------------------------------------------
    // Scenario 10: User-initiated cancel immediately ends pending and cancels underlying HTTP request
    // -------------------------------------------------------------------------
    @Test
    void scenario10_userCancelActiveRequestCancelsUnderlyingHttpImmediately() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        CountDownLatch httpArrived = new CountDownLatch(1);
        CountDownLatch releaseServer = new CountDownLatch(1);

        mock.setHandler((exchange, req) -> {
            httpArrived.countDown();
            try {
                releaseServer.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s10-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 10_000);

        stack.ui.viewState.setDraftInput("需要主动取消的问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertTrue(httpArrived.await(5, TimeUnit.SECONDS), "Request did not reach mock server");
        assertTrue(stack.ui.viewState.isPending());

        assertTrue(stack.ui.viewState.cancelActiveRequest(stack.bridge));
        stack.ui.pumpUi();
        assertFalse(stack.ui.viewState.isPending(), "Cancel must end pending immediately");
        assertTrue(stack.ui.viewState.wasLastRequestCancelled());
        assertTrue(stack.ui.deliveredErrors.isEmpty(), "User cancel must not emit error entry");

        releaseServer.countDown();
        stack.ui.settle(150L);
        assertEquals(0, stack.ui.replyCallbackCount.get());
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertTrue(stack.ui.deliveredErrors.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Scenario 11: Late reply arriving after cancel is discarded (0 history/bubble pollution) & next question succeeds
    // -------------------------------------------------------------------------
    @Test
    void scenario11_lateReplyAfterCancelIsDiscardedAndNextQuestionSucceeds() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        CountDownLatch firstArrived = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);

        mock.setHandler((exchange, req) -> {
            int seq = callSeq.incrementAndGet();
            if (seq == 1) {
                firstArrived.countDown();
                try {
                    releaseFirst.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
                LocalMockOpenAiServer.sendJson(
                        exchange,
                        200,
                        buildChatCompletionJson(
                                "qa-model",
                                buildStructuredContentJsonLiteral("这条被取消的迟到回复绝不能出现。", "迟到气泡污染"),
                                null));
                return;
            }
            LocalMockOpenAiServer.sendJson(
                    exchange,
                    200,
                    buildChatCompletionJson(
                            "qa-model",
                            buildStructuredContentJsonLiteral("取消后的新提问回答正常。", "新提问正常"),
                            null));
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s11-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 10_000);

        stack.ui.viewState.setDraftInput("第一条将被取消的问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        String cancelledReqId = stack.ui.viewState.getActiveRequestId();
        assertTrue(firstArrived.await(5, TimeUnit.SECONDS));

        assertTrue(stack.ui.viewState.cancelActiveRequest(stack.bridge));
        stack.ui.pumpUi();

        // Release delayed mock HTTP response after cancel.
        releaseFirst.countDown();
        stack.ui.settle(200L);

        assertEquals(0, stack.ui.replyCallbackCount.get(), "Late cancelled HTTP reply must never reach UI");
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertTrue(stack.ui.bubbleState.getActiveText().isEmpty(), "Overhead bubble must have 0 late pollution");
        assertTrue(stack.ui.deliveredErrors.isEmpty());

        // Defense-in-depth: direct replay of cancelled requestId into DialogueViewState is also rejected.
        AriaProtocolModels.CompanionReplyResponse syntheticLate = new AriaProtocolModels.CompanionReplyResponse();
        syntheticLate.requestId = cancelledReqId;
        syntheticLate.sessionId = stack.initialSession.sessionId();
        syntheticLate.saveId = stack.initialSession.saveId();
        syntheticLate.playerUuid = stack.initialSession.playerUuid();
        syntheticLate.status = "ok";
        syntheticLate.mode = "java_live";
        syntheticLate.dialogue = "迟到注入内容";
        syntheticLate.overheadBubble = "迟到气泡";
        stack.ui.viewState.onReplyReceived(syntheticLate);
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertTrue(stack.ui.bubbleState.getActiveText().isEmpty());

        // Subsequent question succeeds cleanly.
        stack.ui.viewState.setDraftInput("取消后的第二条问题");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected follow-up question to succeed after cancel");
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertTrue(stack.ui.deliveredReplies.get(0).dialogue.contains("取消后的新提问回答正常"));
        assertFalse(stack.ui.deliveredReplies.get(0).dialogue.contains("迟到"));
        assertEquals(Optional.of("新提问正常"), stack.ui.bubbleState.getActiveText());
    }

    // -------------------------------------------------------------------------
    // Scenario 12: World/save switch during inference (both A -> B and A -> null -> B)
    // -------------------------------------------------------------------------
    @Test
    void scenario12_worldAndSaveSwitchDuringInferenceIncludingAToNullToB() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        String playerUuid = UUID.randomUUID().toString();
        SessionContext saveA = randomOpaqueSession(playerUuid);
        SessionContext saveB = randomOpaqueSession(playerUuid);
        assertNotEquals(saveA.saveId(), saveB.saveId());
        assertNotEquals(saveA.sessionId(), saveB.sessionId());

        CountDownLatch saveA1Arrived = new CountDownLatch(1);
        CountDownLatch releaseSaveA1 = new CountDownLatch(1);
        CountDownLatch saveA2Arrived = new CountDownLatch(1);
        CountDownLatch releaseSaveA2 = new CountDownLatch(1);
        AtomicInteger slowGate = new AtomicInteger(1);

        mock.setHandler((exchange, req) -> {
            String body = req.rawBody();
            if (body.contains("create:brass_hand")) {
                int gate = slowGate.getAndIncrement();
                if (gate == 1) {
                    saveA1Arrived.countDown();
                    try {
                        releaseSaveA1.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                } else if (gate == 2) {
                    saveA2Arrived.countDown();
                    try {
                        releaseSaveA2.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                LocalMockOpenAiServer.sendJson(
                        exchange,
                        200,
                        buildChatCompletionJson(
                                "qa-model",
                                buildStructuredContentJsonLiteral("存档A的黄铜手部零件回复（严禁串话）", "存档A气泡"),
                                null));
                return;
            }
            LocalMockOpenAiServer.sendJson(
                    exchange,
                    200,
                    buildChatCompletionJson(
                            "qa-model",
                            buildStructuredContentJsonLiteral("存档B的指南针干净回复。", "存档B指南针"),
                            null));
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s12-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 10_000);

        HeldItemSnapshot itemA = HeldItemSnapshot.of("create:brass_hand", "黄铜手部零件", 1, 0, 0, List.of(), Map.of());
        HeldItemSnapshot itemB = HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());

        // --- 12a. Direct switch A -> B while Save A inference is in flight ---
        stack.gameBridge.liveSession.set(saveA);
        stack.gameBridge.mainHand.set(itemA);
        stack.bridge.onSessionStarted(saveA);
        stack.ui.pumpUi();

        stack.ui.viewState.setDraftInput("存档A提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertTrue(saveA1Arrived.await(5, TimeUnit.SECONDS));
        stack.ui.viewState.setDraftInput("存档A残留草稿");

        // Switch directly to Save B.
        stack.gameBridge.liveSession.set(saveB);
        stack.gameBridge.mainHand.set(itemB);
        stack.bridge.onSessionStarted(saveB);
        stack.ui.pumpUi();

        assertFalse(stack.ui.viewState.isPending());
        assertTrue(stack.ui.viewState.getEntries().isEmpty(), "Save B must clear Save A history");
        assertEquals("", stack.ui.viewState.getDraftInput(), "Save B must clear Save A draft");
        assertTrue(stack.ui.bubbleState.getActiveText().isEmpty());

        releaseSaveA1.countDown();
        stack.ui.settle(200L);
        assertEquals(0, stack.ui.replyCallbackCount.get(), "Late Save A reply must be discarded in Save B");
        assertTrue(stack.ui.viewState.getEntries().isEmpty());
        assertTrue(stack.ui.deliveredErrors.isEmpty());
        assertTrue(stack.ui.bubbleState.getActiveText().isEmpty());

        // Ask fresh question in Save B -> zero cross-talk.
        stack.ui.viewState.setDraftInput("存档B提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected Save B reply");
        AriaProtocolModels.CompanionReplyResponse replyB1 = stack.ui.deliveredReplies.get(0);
        assertEquals(saveB.saveId(), replyB1.saveId);
        assertTrue(replyB1.dialogue.contains("存档B的指南针"));
        assertFalse(replyB1.dialogue.contains("存档A"));

        // --- 12b. Leave-world switch A -> null -> B while Save A inference is in flight ---
        stack.gameBridge.liveSession.set(saveA);
        stack.gameBridge.mainHand.set(itemA);
        stack.bridge.onSessionStarted(saveA);
        stack.ui.pumpUi();

        stack.ui.viewState.setDraftInput("存档A退档测试提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertTrue(saveA2Arrived.await(5, TimeUnit.SECONDS));
        stack.ui.viewState.setDraftInput("退档前未发送草稿");

        // Leave world (-> null).
        stack.gameBridge.liveSession.set(null);
        stack.bridge.onSessionEnded();
        stack.ui.pumpUi();

        assertEquals(ConnectionState.DISCONNECTED, stack.bridge.getConnectionState());
        assertFalse(stack.ui.viewState.isPending());
        assertTrue(stack.ui.viewState.getEntries().isEmpty());
        assertEquals("", stack.ui.viewState.getDraftInput());

        // Release Save A response while disconnected (null session).
        releaseSaveA2.countDown();
        stack.ui.settle(200L);
        assertEquals(1, stack.ui.replyCallbackCount.get(), "Late Save A reply during null session must be dropped");
        assertTrue(stack.ui.viewState.getEntries().isEmpty());
        assertTrue(stack.ui.deliveredErrors.isEmpty());
        assertTrue(stack.ui.bubbleState.getActiveText().isEmpty());

        // Enter Save B from null.
        stack.gameBridge.liveSession.set(saveB);
        stack.gameBridge.mainHand.set(itemB);
        stack.bridge.onSessionStarted(saveB);
        stack.ui.pumpUi();
        assertTrue(stack.ui.viewState.getEntries().isEmpty());
        assertEquals("", stack.ui.viewState.getDraftInput());

        stack.ui.viewState.setDraftInput("退档重进存档B提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected Save B reply after A -> null -> B");
        AriaProtocolModels.CompanionReplyResponse replyB2 = stack.ui.deliveredReplies.get(1);
        assertEquals(saveB.saveId(), replyB2.saveId);
        assertTrue(replyB2.dialogue.contains("存档B的指南针"));
        assertFalse(replyB2.dialogue.contains("存档A"));
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.PLAYER));
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
    }

    // -------------------------------------------------------------------------
    // Scenario 13: Anti-duplicate display (1 PLAYER + 1 ARIA + same requestId replay dedup)
    // -------------------------------------------------------------------------
    @Test
    void scenario13_singleRequestDisplaysOnceAndDuplicateReplayDeduplicated() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        CountDownLatch arrived = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        mock.setHandler((exchange, req) -> {
            arrived.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
            LocalMockOpenAiServer.sendJson(
                    exchange,
                    200,
                    buildChatCompletionJson("qa-model", buildStructuredContentJsonLiteral("单条唯一回复。", "唯一回复"), null));
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s13-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertTrue(arrived.await(5, TimeUnit.SECONDS));

        // Duplicate submit while pending must be rejected locally.
        stack.ui.viewState.setDraftInput("重复连点");
        assertEquals(DialogueViewState.SubmitOutcome.ALREADY_PENDING, stack.ui.viewState.submitDraft(stack.bridge, false));

        release.countDown();
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected single cloud reply");
        stack.ui.settle(100L);

        assertEquals(1, mock.requestCount());
        assertEquals(1, stack.ui.replyCallbackCount.get());
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.PLAYER));
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ERROR));
        assertEquals(2, stack.ui.viewState.getHistoryCount());

        // Replay the identical response with same requestId multiple times into DialogueViewState.
        AriaProtocolModels.CompanionReplyResponse reply = stack.ui.deliveredReplies.get(0);
        stack.ui.viewState.onReplyReceived(reply);
        stack.ui.viewState.onReplyReceived(reply);

        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.PLAYER));
        assertEquals(1L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertEquals(2, stack.ui.viewState.getHistoryCount());
    }

    // -------------------------------------------------------------------------
    // Scenario 14: Zero credential leak + endpoint switch safety + redirect block + untrusted output guard
    // -------------------------------------------------------------------------
    @Test
    void scenario14_zeroCredentialLeakageEndpointSwitchSafetyAndUntrustedOutputGuard() throws Exception {
        LocalMockOpenAiServer mockA = startMockServer();
        LocalMockOpenAiServer mockB = startMockServer();
        String secretKeyA = randomMockSkKey();

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s14-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        assertEquals(CredentialStorageMode.SESSION_ONLY, stack.configManager.credentialStorageMode());
        stack.configureAndSaveViaSettings(mockA.baseUrl(), "qa-model-a", secretKeyA, 5_000);

        // 14a. aria-cloud.json must contain ONLY non-secret fields and ZERO key material or temp files.
        assertTrue(Files.exists(stack.configPath));
        String persistedJson = Files.readString(stack.configPath, StandardCharsets.UTF_8);
        assertNoSecretLeak(secretKeyA, "aria-cloud.json", persistedJson);
        assertFalse(persistedJson.contains("api_key"));
        assertFalse(persistedJson.contains("apiKey"));
        assertFalse(persistedJson.contains("Bearer"));
        assertFalse(persistedJson.contains("sk-"));
        assertTrue(persistedJson.contains(mockA.baseUrl()));
        assertTrue(persistedJson.contains("qa-model-a"));
        try (var files = Files.list(tempDir)) {
            assertEquals(1L, files.count(), "No stray temporary config files should remain");
        }

        // 14b. Zero leakage across SettingsViewState, CloudConfigManager, SessionCredentialStore, SecretRedactor.
        assertNoSecretLeak(secretKeyA, "SettingsViewState.toString", stack.settings.toString());
        assertNoSecretLeak(secretKeyA, "SettingsViewState.statusMessage", stack.settings.getStatusMessage());
        assertNoSecretLeak(secretKeyA, "SettingsViewState.portStatusDetail", stack.settings.getPortStatusDetail());
        assertNoSecretLeak(secretKeyA, "SettingsViewState.maskedPreview", stack.settings.getStoredCredentialMaskedPreview());
        assertNoSecretLeak(secretKeyA, "SettingsViewState.credentialSummary", stack.settings.getCredentialStatusSummaryZh());
        assertNoSecretLeak(secretKeyA, "CloudProviderConfig.toString", stack.configManager.currentConfig().toString());
        assertNoSecretLeak(secretKeyA, "SessionCredentialStore.toString", stack.configManager.credentialStore().toString());
        assertNoSecretLeak(secretKeyA, "CloudConfigManager.statusDetail", stack.configManager.currentStatusDetail());
        assertNoSecretLeak(secretKeyA, "maskedCredentialPreview", stack.configManager.maskedCredentialPreview(mockA.baseUrl()));
        String redactedEx = SecretRedactor.redactThrowable(
                new IOException("Auth failed Authorization: Bearer " + secretKeyA + " X-Aria-Token=" + secretKeyA),
                secretKeyA);
        assertNoSecretLeak(secretKeyA, "SecretRedactor.redactThrowable", redactedEx);

        // 14c. Switch Base URL to Mock B without entering a new key -> Mock B MUST receive 0 HTTP calls!
        stack.settings.setBaseUrl(mockB.baseUrl());
        assertTrue(stack.settings.isEndpointChangedWarning(), "Endpoint change warning must activate");
        assertFalse(stack.settings.hasStoredCredentialForCurrentEndpoint());
        assertFalse(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add),
                "Test connection after endpoint change without new key must be blocked locally");
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, stack.settings.getLastTestResult().errorCategory());
        assertEquals(0, mockB.requestCount(), "Old key MUST NEVER be forwarded to new endpoint on testConnection");

        // Even direct backend port call without candidate key must refuse forwarding A's key to B.
        CloudProviderConfig candidateB = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, mockB.baseUrl(), "qa-model-b", 5_000, 256);
        CloudConnectionTestResult directBResult = stack.configManager.testConnectionAsync(candidateB, null)
                .get(5, TimeUnit.SECONDS);
        assertFalse(directBResult.success());
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, directBResult.errorCategory());
        assertEquals(0, mockB.requestCount(), "CloudConfigManager must never forward old key to new endpoint");

        // Saving endpoint B without a new key wipes A's credential and blocks live dialogue with missing_api_key.
        assertTrue(stack.settings.save(stack.configManager));
        assertFalse(stack.configManager.hasCredentialFor(mockA.baseUrl()), "Old endpoint key must be wiped on endpoint change");
        assertFalse(stack.configManager.hasCredentialFor(mockB.baseUrl()));
        stack.ui.viewState.setDraftInput("切端点后的提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected missing_api_key after endpoint switch");
        assertEquals("missing_api_key", stack.ui.deliveredErrors.get(0).errorCode());
        assertEquals(0, mockA.requestCount());
        assertEquals(0, mockB.requestCount());

        // 14d. HTTP 302 redirect from Mock A -> Mock B must be blocked by Redirect.NEVER (0 Authorization leak to B).
        mockA.setHandler((exchange, req) -> {
            exchange.getResponseHeaders().set("Location", mockB.chatCompletionsUrl());
            exchange.sendResponseHeaders(302, -1);
        });
        stack.configureAndSaveViaSettings(mockA.baseUrl(), "qa-model-a", secretKeyA, 5_000);
        stack.ui.viewState.setDraftInput("测试重定向拦截");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected invalid_configuration on HTTP 302 redirect");
        assertEquals("invalid_configuration", stack.ui.deliveredErrors.get(1).errorCode());
        assertEquals(1, mockA.requestCount());
        assertEquals(0, mockB.requestCount(), "Redirect.NEVER must prevent forwarding Authorization header to redirect target");

        // 14e. Untrusted model output attempting RUN_COMMAND / FOLLOW injection + § formatting codes -> action.type == NONE.
        AtomicInteger injectTurn = new AtomicInteger(0);
        mockA.setHandler((exchange, req) -> {
            int turn = injectTurn.incrementAndGet();
            String injectedContent = turn == 1
                    ? "{\"dialogue\":\"§c§l建议检查箱子\",\"overhead_bubble\":\"§4只读建议\",\"action\":{\"type\":\"RUN_COMMAND\",\"command\":\"/op @p\"},\"tool_calls\":[{\"name\":\"shell\"}]}"
                    : "{\"dialogue\":\"你可以去东边看看\",\"overhead_bubble\":\"东边探索\",\"action\":{\"type\":\"FOLLOW\",\"reason\":\"injected\"}}";
            LocalMockOpenAiServer.sendJson(
                    exchange,
                    200,
                    buildChatCompletionJson("qa-model-a", jsonEscape(injectedContent), null));
        });

        for (int i = 1; i <= 2; i++) {
            int expectedReplies = i;
            stack.ui.viewState.setDraftInput("不可信模型输出测试 #" + i);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
            stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == expectedReplies && !stack.ui.viewState.isPending(),
                    5_000L, "Expected guarded reply #" + i);
            AriaProtocolModels.CompanionReplyResponse reply = stack.ui.deliveredReplies.get(i - 1);
            assertEquals("NONE", reply.action.type, "J2 cloud reply MUST force action.type == NONE");
            assertTrue(reply.action.requiresExplicitIntent);
            assertFalse(reply.dialogue.contains("§"), "Minecraft formatting § codes must be stripped");
            if (reply.overheadBubble != null) {
                assertFalse(reply.overheadBubble.contains("§"));
            }
        }
        assertTrue(stack.gameBridge.appliedActions.isEmpty(), "Injected model actions MUST NEVER execute on server thread");
    }

    // -------------------------------------------------------------------------
    // Scenario 15: Accurate Token Usage Accounting (reported vs omitted -> strictly null)
    // -------------------------------------------------------------------------
    @Test
    void scenario15_accurateTokenUsageAccountingReportedAndOmitted() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s15-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-usage-model", randomMockSkKey(), 5_000);

        // 15a. Full provider-reported token usage (including cached_tokens and reasoning_tokens).
        String fullUsageJson = """
                {
                  "prompt_tokens": 321,
                  "completion_tokens": 87,
                  "total_tokens": 408,
                  "prompt_tokens_details": {
                    "cached_tokens": 160
                  },
                  "completion_tokens_details": {
                    "reasoning_tokens": 22
                  }
                }
                """;
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                200,
                buildChatCompletionJson(
                        "qa-usage-model",
                        buildStructuredContentJsonLiteral("带完整用量统计的回复。", "完整统计"),
                        fullUsageJson)));

        // Verify via SettingsViewState.testConnection too.
        assertTrue(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        stack.ui.awaitUntil(() -> !stack.settings.isTesting() && stack.settings.getLastTestResult() != null,
                5_000L, "Usage testConnection timed out");
        AriaProtocolModels.UsageStats testUsage = stack.settings.getLastTestResult().usage();
        assertNotNull(testUsage);
        assertTrue(testUsage.providerReported);
        assertEquals(321, testUsage.promptTokens);
        assertEquals(87, testUsage.completionTokens);
        assertEquals(408, testUsage.totalTokens);
        assertEquals(160, testUsage.cachedInputTokens);
        assertEquals(22, testUsage.reasoningTokens);
        assertTrue(stack.settings.getStatusMessage().contains("408"));

        // Verify via DialogueViewState turn.
        stack.ui.viewState.setDraftInput("统计完整 Token");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected reply with full usage");
        AriaProtocolModels.UsageStats usage1 = stack.ui.deliveredReplies.get(0).usage;
        assertNotNull(usage1);
        assertTrue(usage1.providerReported);
        assertEquals(321, usage1.promptTokens);
        assertEquals(87, usage1.completionTokens);
        assertEquals(408, usage1.totalTokens);
        assertEquals(160, usage1.cachedInputTokens);
        assertEquals(22, usage1.reasoningTokens);
        assertEquals(1, usage1.inferenceRequests);
        assertEquals(0, usage1.retryCount);
        assertEquals(0, usage1.toolCalls);
        assertNull(usage1.estimatedCostUsd);

        // 15b. Provider omits "usage" field completely -> providerReported == false and all token fields strictly null.
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange,
                200,
                buildChatCompletionJson(
                        "qa-usage-model",
                        buildStructuredContentJsonLiteral("未返回用量字段的回复。", "无用量字段"),
                        null)));

        stack.ui.viewState.setDraftInput("省略 usage 字段测试");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected reply with omitted usage");
        AriaProtocolModels.UsageStats usage2 = stack.ui.deliveredReplies.get(1).usage;
        assertNotNull(usage2);
        assertFalse(usage2.providerReported, "Omitted usage must set providerReported=false");
        assertNull(usage2.promptTokens, "promptTokens must stay null when omitted");
        assertNull(usage2.completionTokens, "completionTokens must stay null when omitted");
        assertNull(usage2.totalTokens, "totalTokens must stay null when omitted");
        assertNull(usage2.cachedInputTokens, "cachedInputTokens must stay null when omitted");
        assertNull(usage2.reasoningTokens, "reasoningTokens must stay null when omitted");
        assertNull(usage2.estimatedCostUsd);
        assertEquals(1, usage2.inferenceRequests);
        assertEquals(0, usage2.retryCount);

        assertTrue(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        stack.ui.awaitUntil(() -> !stack.settings.isTesting() && stack.settings.getLastTestResult() != null,
                5_000L, "Omitted usage testConnection timed out");
        AriaProtocolModels.UsageStats testUsageOmitted = stack.settings.getLastTestResult().usage();
        assertNotNull(testUsageOmitted);
        assertFalse(testUsageOmitted.providerReported);
        assertNull(testUsageOmitted.promptTokens);
        assertNull(testUsageOmitted.completionTokens);
        assertNull(testUsageOmitted.totalTokens);
        assertFalse(stack.settings.getStatusMessage().contains("Token："),
                "Settings status must not fabricate token counts when provider omits usage");
    }

    // -------------------------------------------------------------------------
    // Scenario 16: Explicit JAVA_OFFLINE_TEST mode intact (zero network, [离线测试模式], item-distinguishable)
    // -------------------------------------------------------------------------
    @Test
    void scenario16_explicitJavaOfflineTestModeRemainsIntactWithZeroNetwork() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s16-aria-cloud.json", NativeRuntimeMode.JAVA_OFFLINE_TEST);

        assertEquals(NativeRuntimeMode.JAVA_OFFLINE_TEST, stack.bridge.getRuntimeMode());
        assertEquals(ConnectionState.CONNECTED_FAKE, stack.bridge.getConnectionState());

        // Item A: minecraft:compass
        stack.gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));
        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Offline test Item A failed");
        AriaProtocolModels.CompanionReplyResponse replyA = stack.ui.deliveredReplies.get(0);
        assertEquals("java_offline_test", replyA.mode);
        assertTrue(replyA.dialogue.contains("[离线测试模式]"));
        assertTrue(replyA.dialogue.contains("minecraft:compass"));
        assertFalse(replyA.dialogue.contains("create:brass_hand"));

        // Item B: create:brass_hand
        stack.gameBridge.mainHand.set(HeldItemSnapshot.of("create:brass_hand", "黄铜手部零件", 2, 0, 0, List.of(), Map.of()));
        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Offline test Item B failed");
        AriaProtocolModels.CompanionReplyResponse replyB = stack.ui.deliveredReplies.get(1);
        assertEquals("java_offline_test", replyB.mode);
        assertTrue(replyB.dialogue.contains("[离线测试模式]"));
        assertTrue(replyB.dialogue.contains("create:brass_hand"));
        assertFalse(replyB.dialogue.contains("minecraft:compass"));
        assertNotEquals(replyA.dialogue, replyB.dialogue);

        assertEquals(0, mock.requestCount(), "JAVA_OFFLINE_TEST must trigger 0 network requests");
        assertTrue(stack.ui.deliveredErrors.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Scenario 17: JAVA_LIVE never silently degrades to fake replies across missing key, 401, network down, unconfigured
    // -------------------------------------------------------------------------
    @Test
    void scenario17_javaLiveNeverSilentlyDegradesToFakeReply() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s17-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);

        // 17a. Missing API key
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", null, 5_000);
        stack.ui.viewState.setDraftInput("缺密钥提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected missing_api_key");
        assertEquals("missing_api_key", stack.ui.deliveredErrors.get(0).errorCode());

        // 17b. Auth failure (401)
        mock.setHandler((exchange, req) -> LocalMockOpenAiServer.sendJson(
                exchange, 401, "{\"error\":{\"message\":\"invalid_api_key\"}}"));
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);
        stack.ui.viewState.setDraftInput("鉴权失败提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                5_000L, "Expected auth_failed");
        assertEquals("auth_failed", stack.ui.deliveredErrors.get(1).errorCode());

        // 17c. Network down (closed loopback port -> connection refused)
        int closedPort = findGuaranteedClosedLoopbackPort();
        stack.configureAndSaveViaSettings("http://127.0.0.1:" + closedPort + "/v1", "qa-model", randomMockSkKey(), 5_000);
        stack.ui.viewState.setDraftInput("断网提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 3 && !stack.ui.viewState.isPending(),
                5_000L, "Expected network_error on closed port");
        assertEquals("network_error", stack.ui.deliveredErrors.get(2).errorCode());

        // Invariant across all 3 failures: ZERO replies, ZERO ARIA entries, ZERO [离线测试模式] fallback.
        assertEquals(0, stack.ui.replyCallbackCount.get());
        assertEquals(0L, stack.ui.countRole(DialogueViewState.EntryRole.ARIA));
        for (DialogueViewState.DialogueEntry entry : stack.ui.viewState.getEntries()) {
            assertFalse(entry.text().contains("[离线测试模式]"), "JAVA_LIVE must never emit offline-test marker");
        }

        // 17d. Stateless JAVA_LIVE bridge without CloudConfigManager still fails closed cleanly.
        AriaBridgeService unconfiguredBridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000)));
        SessionContext sess = randomOpaqueSession(UUID.randomUUID().toString());
        MainHandOnlyGameBridge gb = new MainHandOnlyGameBridge();
        gb.liveSession.set(sess);
        unconfiguredBridge.setGameBridge(gb);
        UiTestHarness ui2 = new UiTestHarness();
        ui2.attachTo(unconfiguredBridge);
        unconfiguredBridge.onSessionStarted(sess);
        ui2.pumpUi();

        ui2.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui2.viewState.submitDraft(unconfiguredBridge, false));
        ui2.awaitUntil(() -> ui2.deliveredErrors.size() == 1 && !ui2.viewState.isPending(),
                5_000L, "Expected live_provider_not_configured");
        assertEquals("live_provider_not_configured", ui2.deliveredErrors.get(0).errorCode());
        assertEquals(0, ui2.replyCallbackCount.get());
        assertFalse(ui2.deliveredErrors.get(0).userMessage().contains("[离线测试模式]"));
    }

    // -------------------------------------------------------------------------
    // Scenario 18: Ordinary game events, startup, world join, and opening settings trigger ZERO cloud calls
    // -------------------------------------------------------------------------
    @Test
    void scenario18_ordinaryGameEventsStartupWorldJoinAndOpeningSettingsMakeZeroCloudCalls() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        Path preExistingConfig = tempDir.resolve("s18-preexisting-cloud.json");
        Files.writeString(
                preExistingConfig,
                """
                {
                  "provider_preset": "openai_compatible",
                  "base_url": "%s",
                  "model_id": "qa-preconfigured-model",
                  "timeout_ms": 5000,
                  "max_output_tokens": 256
                }
                """.formatted(mock.baseUrl()),
                StandardCharsets.UTF_8);

        // 1. Startup / config loading / bridge wiring
        CloudConfigManager configManager = track(new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, preExistingConfig));
        AriaBridgeService bridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000), configManager));
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        SessionContext session = randomOpaqueSession(UUID.randomUUID().toString());
        gameBridge.liveSession.set(session);
        gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));
        bridge.setGameBridge(gameBridge);
        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(bridge);

        // 2. World join + health probe
        bridge.onSessionStarted(session);
        bridge.probeHealthAsync();
        ui.pumpUi();

        // 3. Opening SettingsViewState, entering key, saving, reloading, disposing (without clicking Test Connection!)
        SettingsViewState settings = new SettingsViewState(configManager);
        settings.setApiKeyInput(randomMockSkKey());
        assertTrue(settings.save(configManager));
        settings.loadFromPort(configManager);
        settings.dispose();
        assertTrue(configManager.hasCredentialForCurrentEndpoint());

        // 4. Burst of 24 ordinary game events + repeated flushEventsAsync()
        String[] eventTypes = {"pickup", "death", "dimension_change", "companion_control"};
        for (int round = 0; round < 6; round++) {
            for (String type : eventTypes) {
                AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
                evt.eventId = "evt-qa-j2-" + UUID.randomUUID();
                evt.dedupKey = type + ":" + round + ":" + UUID.randomUUID();
                evt.sessionId = session.sessionId();
                evt.saveId = session.saveId();
                evt.playerUuid = session.playerUuid();
                evt.timestampMs = System.currentTimeMillis();
                evt.eventType = type;
                evt.summary = "QA ordinary event " + type;
                bridge.enqueueEvent(evt);
            }
            bridge.flushEventsAsync();
        }
        for (int i = 0; i < 5; i++) {
            bridge.flushEventsAsync();
        }
        ui.settle(150L);

        assertEquals(0, mock.requestCount(),
                "Startup, world join, opening/saving settings, and ordinary game events MUST make 0 cloud calls");
        assertEquals(0, gameBridge.mainHandCaptureCalls.get());

        // Sanity check: explicit player question DOES reach the live mock server exactly once.
        ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                5_000L, "Explicit question should reach mock server once");
        assertEquals(1, mock.requestCount());
    }

    // -------------------------------------------------------------------------
    // Scenario 19: Deterministic local fixed commands trigger ZERO cloud requests
    // -------------------------------------------------------------------------
    @Test
    void scenario19_deterministicLocalCommandsTriggerZeroCloudCalls() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s19-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);

        assertTrue(stack.ui.viewState.issueLocalControl(stack.bridge, AllowedActionType.FOLLOW));
        assertTrue(stack.ui.viewState.issueLocalControl(stack.bridge, AllowedActionType.STAY));
        assertTrue(stack.bridge.issueLocalControl(AllowedActionType.FOLLOW));
        assertTrue(stack.bridge.issueLocalControl(AllowedActionType.STAY));

        stack.ui.viewState.setDraftInput("跟我来");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.viewState.setDraftInput("在这里等我");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                stack.ui.viewState.submitDraft(stack.bridge, false));

        String directFollow = stack.bridge.sendMessage("跟我来", false);
        String directStay = stack.bridge.sendMessage("在这里等我", false);
        assertFalse(directFollow.isBlank());
        assertFalse(directStay.isBlank());
        stack.ui.settle(150L);

        assertEquals(0, mock.requestCount(), "Local fixed commands MUST trigger 0 cloud HTTP calls");
        assertEquals(0, stack.gameBridge.mainHandCaptureCalls.get());
        assertTrue(stack.ui.deliveredErrors.isEmpty());
        assertEquals(
                List.of(
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY,
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY,
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY,
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY),
                stack.gameBridge.appliedActions);

        // Sanity check: an explicit non-command question afterward invokes cloud HTTP once.
        stack.ui.viewState.setDraftInput(DEFAULT_ZH_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> mock.requestCount() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Explicit question should invoke cloud HTTP once");
        assertEquals(1, mock.requestCount());
    }

    // -------------------------------------------------------------------------
    // Scenario 20: Pure-Java path has zero Python/Node dependency, port 8765 closed, clear resets cleanly
    // -------------------------------------------------------------------------
    @Test
    void scenario20_pureJavaPathHasZeroPythonOrNodeDependencyAndPort8765Closed() throws Exception {
        assertFalse(
                isLoopbackPortListening(AriaConfig.DEFAULT_PORT),
                "Local legacy Python port 8765 must remain closed during pure-Java J2 verification");
        assertEquals(NativeRuntimeMode.JAVA_LIVE, AriaConfig.DEFAULT_RUNTIME_MODE);

        LocalMockOpenAiServer mock = startMockServer();
        String sessionKey = randomMockSkKey();
        mock.setHandler((exchange, req) -> {
            assertEquals("Bearer " + sessionKey, req.authorizationHeader());
            LocalMockOpenAiServer.sendJson(
                    exchange,
                    200,
                    buildChatCompletionJson(
                            "qa-pure-java-model",
                            buildStructuredContentJsonLiteral("纯 Java 原生链路运行成功，无需 Python 或 Node.js。", "纯 Java 就绪"),
                            "{\"prompt_tokens\":44,\"completion_tokens\":16,\"total_tokens\":60}"));
        });

        IntegratedJ2Stack stack = new IntegratedJ2Stack("s20-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);
        assertTrue(stack.bridge.isNativeJavaMode());
        assertEquals(NativeRuntimeMode.JAVA_LIVE, stack.bridge.getRuntimeMode());

        // Full lifecycle: configure -> test -> save -> live ask -> clear -> verify wiped & fail-closed.
        stack.settings.selectPreset(CloudProviderPreset.OPENAI_COMPATIBLE);
        stack.settings.setBaseUrl(mock.baseUrl());
        stack.settings.setModelId("qa-pure-java-model");
        stack.settings.setApiKeyInput(sessionKey);

        assertTrue(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        stack.ui.awaitUntil(() -> !stack.settings.isTesting() && stack.settings.getLastTestResult() != null,
                5_000L, "Test connection timed out");
        assertTrue(stack.settings.getLastTestResult().success());

        assertTrue(stack.settings.save(stack.configManager));
        assertTrue(Files.exists(stack.configPath));

        stack.ui.viewState.setDraftInput("验证纯 Java 云端推理");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.replyCallbackCount.get() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Pure-Java cloud turn timed out");
        assertEquals("java_live", stack.ui.deliveredReplies.get(0).mode);
        assertTrue(stack.ui.deliveredReplies.get(0).dialogue.contains("纯 Java"));
        assertEquals(2, mock.requestCount());

        // Clear configuration via SettingsViewState -> deletes non-secret file, wipes key, resets defaults.
        assertTrue(stack.settings.clear(stack.configManager));
        assertFalse(stack.configManager.hasCredentialForCurrentEndpoint());
        assertFalse(stack.configManager.hasCredentialFor(mock.baseUrl()));
        assertFalse(Files.exists(stack.configPath), "clearConfiguration should delete non-secret aria-cloud.json");
        assertEquals(CloudProviderPreset.OPENAI, stack.configManager.currentConfig().providerPreset());

        // Asking after clear fails closed locally with missing_api_key (0 HTTP calls to mock or remote).
        stack.ui.viewState.setDraftInput("清除配置后再提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected missing_api_key after clear");
        assertEquals("missing_api_key", stack.ui.deliveredErrors.get(0).errorCode());
        assertEquals(2, mock.requestCount(), "No HTTP call after clearConfiguration");
        assertFalse(isLoopbackPortListening(AriaConfig.DEFAULT_PORT));
    }

    // -------------------------------------------------------------------------
    // Scenario 21: Extra J2 security boundaries (URL validation, >65KB request cap, SettingsViewState.dispose, streaming hang timeout)
    // -------------------------------------------------------------------------
    @Test
    void scenario21_securityBoundariesUrlValidationRequestCapAndSettingsDispose() throws Exception {
        LocalMockOpenAiServer mock = startMockServer();
        IntegratedJ2Stack stack = new IntegratedJ2Stack("s21-aria-cloud.json", NativeRuntimeMode.JAVA_LIVE);

        // 21a. Dangerous/invalid Base URLs and blank models must be rejected locally by SettingsViewState.
        List<String> forbiddenUrls = List.of(
                "http://api.openai.com/v1",
                "https://user:pass@api.openai.com/v1",
                "https://api.openai.com/v1?api_key=sk-leak-query",
                "https://api.openai.com/v1#frag",
                "file:///etc/passwd");
        for (String badUrl : forbiddenUrls) {
            stack.settings.selectPreset(CloudProviderPreset.OPENAI_COMPATIBLE);
            stack.settings.setBaseUrl(badUrl);
            stack.settings.setModelId("gpt-4.1-mini");
            stack.settings.setApiKeyInput(randomMockSkKey());
            assertFalse(stack.settings.save(stack.configManager), "Must reject unsafe Base URL: " + badUrl);
            assertFalse(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add),
                    "testConnection must locally block unsafe Base URL: " + badUrl);
            assertEquals(CloudErrorCategory.INVALID_CONFIGURATION,
                    stack.settings.getLastTestResult().errorCategory());
        }
        assertEquals(0, mock.requestCount());

        // 21b. Outbound request exceeding 65,536 bytes is intercepted locally (request_too_large, 0 HTTP calls).
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 5_000);
        String oversizedPrompt = "超长载荷".repeat(20_000); // > 65,536 UTF-8 bytes
        String oversizedReqId = stack.bridge.sendMessage(oversizedPrompt, false);
        assertFalse(oversizedReqId.isBlank());
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 1 && !stack.ui.viewState.isPending(),
                5_000L, "Expected request_too_large error");
        assertEquals("request_too_large", stack.ui.deliveredErrors.get(0).errorCode());
        assertEquals(0, mock.requestCount(), "Oversized outbound request must be blocked before any HTTP call");

        // 21c. SettingsViewState.dispose() clears unsaved plaintext key and drops late testConnection callback.
        CountDownLatch testArrived = new CountDownLatch(1);
        CountDownLatch releaseTest = new CountDownLatch(1);
        mock.setHandler((exchange, req) -> {
            testArrived.countDown();
            try {
                releaseTest.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
            LocalMockOpenAiServer.sendJson(
                    exchange, 200, buildChatCompletionJson("qa-model", jsonEscape("OK"), null));
        });

        String transientKey = randomMockSkKey();
        stack.settings.setApiKeyInput(transientKey);
        stack.settings.setMaskApiKey(false);
        assertTrue(stack.settings.testConnection(stack.configManager, stack.ui.uiQueue::add));
        assertTrue(testArrived.await(5, TimeUnit.SECONDS));
        stack.settings.dispose();
        assertTrue(stack.settings.isDisposed());
        assertEquals("", stack.settings.getApiKeyInput(), "dispose() must wipe transient plaintext key");
        assertTrue(stack.settings.isMaskApiKey(), "dispose() must restore default masking");
        assertFalse(stack.settings.isTesting());
        releaseTest.countDown();
        stack.ui.settle(150L);
        assertNull(stack.settings.getLastTestResult(), "Disposed SettingsViewState must ignore late test callbacks");
        assertNoSecretLeak(transientKey, "disposed SettingsViewState.toString", stack.settings.toString());

        // 21d. Slow body streaming hang (200 headers sent immediately, body stalls > 1,000 ms) times out cleanly.
        CountDownLatch streamStarted = new CountDownLatch(1);
        CountDownLatch releaseStream = new CountDownLatch(1);
        mock.setHandler((exchange, req) -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("{\"choices\":[".getBytes(StandardCharsets.UTF_8));
                os.flush();
                streamStarted.countDown();
                try {
                    releaseStream.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        stack.settings.loadFromPort(stack.configManager);
        stack.configureAndSaveViaSettings(mock.baseUrl(), "qa-model", randomMockSkKey(), 1_000);
        stack.ui.viewState.setDraftInput("测试流式正文挂起超时");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, stack.ui.viewState.submitDraft(stack.bridge, false));
        assertTrue(streamStarted.await(5, TimeUnit.SECONDS));
        stack.ui.awaitUntil(() -> stack.ui.deliveredErrors.size() == 2 && !stack.ui.viewState.isPending(),
                4_000L, "Expected timeout on hung response body stream");
        assertEquals("timeout", stack.ui.deliveredErrors.get(1).errorCode());
        releaseStream.countDown();
        stack.ui.settle(100L);
        assertEquals(0, stack.ui.replyCallbackCount.get());
    }
}
