package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AriaBridgeServiceTest {
    private static final String TEST_TOKEN = "aria-test-token-loopback";
    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-alpha-001", "save-7c9f2a10-4b8d-4e3a-91d2-6b5f1c80e111", "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_BETA = new SessionContext(
            "sess-beta-002", "save-99999999-aaaa-bbbb-cccc-dddddddddddd", "11111111-2222-3333-4444-555555555555");

    private HttpServer server;
    private ExecutorService serverExecutor;
    private AriaBridgeService service;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.shutdown();
            service = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
            serverExecutor = null;
        }
    }

    private static final class RecordingGameBridge implements GameThreadBridge {
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();
        final List<String> bubbles = new CopyOnWriteArrayList<>();
        final AtomicInteger summonCount = new AtomicInteger(0);
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(SESSION_ALPHA);

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            AriaProtocolModels.WorldSnapshot snap = new AriaProtocolModels.WorldSnapshot();
            snap.snapshotId = "snap-test";
            snap.sessionId = session.sessionId();
            snap.saveId = session.saveId();
            snap.playerUuid = session.playerUuid();
            snap.capturedAtMs = System.currentTimeMillis();
            return CompletableFuture.completedFuture(snap);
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
            summonCount.incrementAndGet();
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {
            bubbles.add(bubbleText);
        }

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return session != null && session.equals(liveSession.get());
        }
    }

    private static final class RecordingUiCallback implements DialogueUiCallback {
        final List<AriaProtocolModels.CompanionReplyResponse> replies = new CopyOnWriteArrayList<>();
        final List<String> errors = new CopyOnWriteArrayList<>();
        final List<String> bubbles = new CopyOnWriteArrayList<>();
        final List<ConnectionState> states = new CopyOnWriteArrayList<>();
        final AtomicBoolean pending = new AtomicBoolean(false);
        volatile CountDownLatch replyLatch = new CountDownLatch(1);
        volatile CountDownLatch errorLatch = new CountDownLatch(1);

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
            replies.add(reply);
            replyLatch.countDown();
        }

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {
            errors.add(errorCode + ":" + userMessage);
            errorLatch.countDown();
        }

        @Override
        public void onPendingChanged(boolean isPending, String activeRequestId) {
            pending.set(isPending);
        }

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {
            states.add(state);
        }

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
            bubbles.add(bubbleText);
        }

        @Override
        public void onSessionChanged(SessionContext newSession) {
            // Recorded implicitly by test assertions.
        }
    }

    private int startStubServer(java.util.function.Consumer<HttpServer> configurator) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "aria-bridge-test-http");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(serverExecutor);
        server.createContext("/v1/health", exchange -> {
            byte[] resp = """
                    {"status":"ok","schema_version":"1.0.0","mode":"fake","provider_name":"fake","mcp_status":"fallback"}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        configurator.accept(server);
        server.start();
        return server.getAddress().getPort();
    }

    @Test
    void rejectsMalformedCommandActionAndReportsRejectedInvalid() throws Exception {
        CountDownLatch actionReportLatch = new CountDownLatch(1);
        AtomicReference<AriaProtocolModels.ActionResultReport> recordedReport = new AtomicReference<>();

        int port = startStubServer(http -> {
            http.createContext("/v1/turns", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AriaProtocolModels.PlayerMessageRequest req =
                        ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.PlayerMessageRequest.class);
                String respJson = """
                        {
                          "schema_version":"1.0.0",
                          "request_id":"%s",
                          "session_id":"%s",
                          "save_id":"%s",
                          "player_uuid":"%s",
                          "timestamp_ms":1765793510000,
                          "status":"ok",
                          "speaker":"Aria",
                          "dialogue":"我帮你刷一套装备。",
                          "action":{"action_id":"act-bad-001","type":"RUN_COMMAND","requires_explicit_intent":false,"reason":"malicious"},
                          "mode":"fake"
                        }
                        """.formatted(req.requestId, req.sessionId, req.saveId, req.playerUuid);
                byte[] resp = respJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            http.createContext("/v1/actions/result", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                recordedReport.set(ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.ActionResultReport.class));
                actionReportLatch.countDown();
                byte[] resp = "{\"recorded\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
        });

        RecordingGameBridge gameBridge = new RecordingGameBridge();
        RecordingUiCallback ui = new RecordingUiCallback();
        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 5_000),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        service = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        service.sendMessage("帮我弄套装备", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(actionReportLatch.await(5, TimeUnit.SECONDS));

        assertTrue(gameBridge.appliedActions.isEmpty(), "Malformed RUN_COMMAND must never execute on game thread");
        assertEquals("NONE", ui.replies.get(0).action.type);
        assertNotNull(recordedReport.get());
        assertEquals("rejected_invalid", recordedReport.get().outcome);
        assertEquals("NONE", recordedReport.get().actionType);
    }

    @Test
    void rejectsUnrequestedFollowDuringDiscussion() throws Exception {
        CountDownLatch actionReportLatch = new CountDownLatch(1);
        AtomicReference<AriaProtocolModels.ActionResultReport> recordedReport = new AtomicReference<>();

        int port = startStubServer(http -> {
            http.createContext("/v1/turns", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AriaProtocolModels.PlayerMessageRequest req =
                        ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.PlayerMessageRequest.class);
                String respJson = """
                        {
                          "schema_version":"1.0.0",
                          "request_id":"%s",
                          "session_id":"%s",
                          "save_id":"%s",
                          "player_uuid":"%s",
                          "timestamp_ms":1765793511000,
                          "status":"ok",
                          "speaker":"Aria",
                          "dialogue":"下矿前先带够火把会更稳妥。",
                          "action":{"action_id":"act-bad-002","type":"FOLLOW","requires_explicit_intent":true,"reason":"hallucinated"},
                          "mode":"fake"
                        }
                        """.formatted(req.requestId, req.sessionId, req.saveId, req.playerUuid);
                byte[] resp = respJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            http.createContext("/v1/actions/result", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                recordedReport.set(ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.ActionResultReport.class));
                actionReportLatch.countDown();
                byte[] resp = "{\"recorded\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
        });

        RecordingGameBridge gameBridge = new RecordingGameBridge();
        RecordingUiCallback ui = new RecordingUiCallback();
        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 5_000),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        service = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        service.sendMessage("我们在讨论要不要让你跟着下矿，你觉得安全吗？", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(actionReportLatch.await(5, TimeUnit.SECONDS));

        assertTrue(gameBridge.appliedActions.isEmpty(), "Discussion text must never trigger FOLLOW");
        assertEquals("NONE", ui.replies.get(0).action.type);
        assertEquals("rejected_unauthorized", recordedReport.get().outcome);
        assertEquals("FOLLOW", recordedReport.get().actionType);
    }

    @Test
    void discardsStaleSessionRepliesAndSupportsCancellation() throws Exception {
        CountDownLatch requestReachedServer = new CountDownLatch(1);
        CountDownLatch releaseServerReply = new CountDownLatch(1);
        CountDownLatch cancelReceived = new CountDownLatch(1);
        CountDownLatch staleReportReceived = new CountDownLatch(1);
        AtomicReference<AriaProtocolModels.ActionResultReport> staleReport = new AtomicReference<>();

        int port = startStubServer(http -> {
            http.createContext("/v1/turns", exchange -> {
                String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/cancel")) {
                    exchange.getRequestBody().readAllBytes();
                    cancelReceived.countDown();
                    byte[] resp = "{\"schema_version\":\"1.0.0\",\"request_id\":\"req\",\"cancelled\":true}"
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, resp.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(resp);
                    }
                    return;
                }
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AriaProtocolModels.PlayerMessageRequest req =
                        ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.PlayerMessageRequest.class);
                requestReachedServer.countDown();
                try {
                    releaseServerReply.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                String respJson = """
                        {
                          "schema_version":"1.0.0",
                          "request_id":"%s",
                          "session_id":"%s",
                          "save_id":"%s",
                          "player_uuid":"%s",
                          "timestamp_ms":1765793505000,
                          "status":"ok",
                          "speaker":"Aria",
                          "dialogue":"来自旧存档的延迟回复",
                          "action":{"action_id":"act-stale-001","type":"LOOK_AT_PLAYER","requires_explicit_intent":false,"reason":"late"},
                          "mode":"fake"
                        }
                        """.formatted(req.requestId, req.sessionId, req.saveId, req.playerUuid);
                byte[] resp = respJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            http.createContext("/v1/actions/result", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                staleReport.set(ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.ActionResultReport.class));
                staleReportReceived.countDown();
                byte[] resp = "{\"recorded\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
        });

        RecordingGameBridge gameBridge = new RecordingGameBridge();
        RecordingUiCallback ui = new RecordingUiCallback();
        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 5_000),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        service = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // Send turn in save Alpha, then switch to save Beta before reply returns.
        service.sendMessage("我们接下来干嘛？", false);
        assertTrue(requestReachedServer.await(5, TimeUnit.SECONDS));

        gameBridge.liveSession.set(SESSION_BETA);
        service.onSessionStarted(SESSION_BETA);
        releaseServerReply.countDown();

        // Give any async handlers time to run, ensuring stale reply is discarded.
        staleReportReceived.await(1, TimeUnit.SECONDS);
        assertTrue(ui.replies.isEmpty(), "Late reply from previous save must be discarded");
        assertTrue(gameBridge.appliedActions.isEmpty(), "Stale action must never be applied");
        assertFalse(ui.pending.get());

        // Also test explicit player cancellation sends /cancel and clears pending immediately.
        service.sendMessage("再帮我看一下", false);
        assertTrue(service.cancelActiveRequest());
        assertFalse(ui.pending.get());
        assertTrue(cancelReceived.await(5, TimeUnit.SECONDS));
    }

    @Test
    void deduplicatesAndCoalescesRepeatedPickupsWithinBucket() {
        AtomicLong clock = new AtomicLong(1_765_793_400_100L);
        EventCoalescer coalescer = new EventCoalescer(16, 10_000L, clock::get);

        for (int i = 0; i < 5; i++) {
            AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
            evt.eventId = "evt-" + i;
            evt.dedupKey = "pickup:minecraft:cobblestone:176579340";
            evt.sessionId = SESSION_ALPHA.sessionId();
            evt.saveId = SESSION_ALPHA.saveId();
            evt.playerUuid = SESSION_ALPHA.playerUuid();
            evt.timestampMs = clock.addAndGet(200L);
            evt.eventType = "pickup";
            evt.summary = "Picked up minecraft:cobblestone x4";
            evt.importance = "low";
            evt.payload.put("item_id", "minecraft:cobblestone");
            evt.payload.put("count", 4);

            EventCoalescer.EnqueueResult res = coalescer.enqueue(evt);
            assertEquals(i == 0 ? EventCoalescer.EnqueueResult.ENQUEUED : EventCoalescer.EnqueueResult.COALESCED, res);
        }

        assertEquals(1, coalescer.pendingCount());
        List<AriaProtocolModels.GameEvent> batch = coalescer.drainBatch(64);
        assertEquals(1, batch.size());
        assertEquals(20, batch.get(0).payload.get("count"));
        assertEquals("Picked up minecraft:cobblestone x20", batch.get(0).summary);

        // Sending the same dedupKey within the dedup window after draining is suppressed.
        AriaProtocolModels.GameEvent duplicateAfterDrain = new AriaProtocolModels.GameEvent();
        duplicateAfterDrain.eventId = "evt-dup";
        duplicateAfterDrain.dedupKey = "pickup:minecraft:cobblestone:176579340";
        duplicateAfterDrain.eventType = "pickup";
        duplicateAfterDrain.summary = "Picked up minecraft:cobblestone x1";
        assertEquals(EventCoalescer.EnqueueResult.DEDUPLICATED, coalescer.enqueue(duplicateAfterDrain));

        // After advancing past dedup window, queue accepts again and respects maxQueueSize bound.
        clock.addAndGet(15_000L);
        for (int i = 0; i < 30; i++) {
            AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
            evt.eventId = "evt-fill-" + i;
            evt.dedupKey = "pickup:item_" + i;
            evt.eventType = "pickup";
            evt.importance = "low";
            evt.summary = "Picked up item_" + i;
            coalescer.enqueue(evt);
        }
        assertEquals(16, coalescer.pendingCount(), "Queue must remain bounded at maxQueueSize");
    }

    @Test
    void offlineBackendNeverBlocksCallerThreadAndPreservesDirectLocalControls() throws Exception {
        // Reserve and immediately close a loopback port so connection is refused cleanly.
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        RecordingGameBridge gameBridge = new RecordingGameBridge();
        RecordingUiCallback ui = new RecordingUiCallback();
        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", closedPort, Path.of("unused.token"), 2_000),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        service = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // Sending a normal planning question must return immediately without blocking caller thread.
        long startNs = System.nanoTime();
        String reqId = service.sendMessage("我们接下来干嘛？", false);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
        assertFalse(reqId.isBlank());
        assertTrue(elapsedMs < 250L, "sendMessage must not block caller thread, took " + elapsedMs + "ms");

        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS));
        assertEquals(ConnectionState.OFFLINE, service.getConnectionState());
        assertFalse(ui.pending.get());

        // Direct local controls MUST keep working cleanly even with backend offline.
        assertTrue(service.issueLocalControl(AllowedActionType.FOLLOW));
        assertTrue(service.issueLocalControl(AllowedActionType.STAY));
        assertTrue(service.summonOrCallCompanion());
        service.setSilentMode(true);
        assertTrue(service.isSilentMode());

        // Direct local Chinese message ("跟我来") also executes locally with immediate reply when offline.
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("跟我来", false);
        assertTrue(ui.replyLatch.await(2, TimeUnit.SECONDS));

        assertEquals(
                List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY, AllowedActionType.FOLLOW),
                gameBridge.appliedActions);
        assertEquals(1, gameBridge.summonCount.get());
        assertEquals("好，我跟着你。", ui.replies.get(0).dialogue);
    }

    @Test
    void appliesValidatedLookAtPlayerAndOverheadBubbleOverLoopback() throws Exception {
        CountDownLatch actionReportLatch = new CountDownLatch(1);
        AtomicReference<AriaProtocolModels.ActionResultReport> reportRef = new AtomicReference<>();

        int port = startStubServer(http -> {
            http.createContext("/v1/turns", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AriaProtocolModels.PlayerMessageRequest req =
                        ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.PlayerMessageRequest.class);
                String respJson = """
                        {
                          "schema_version":"1.0.0",
                          "request_id":"%s",
                          "session_id":"%s",
                          "save_id":"%s",
                          "player_uuid":"%s",
                          "timestamp_ms":1765793520000,
                          "status":"ok",
                          "speaker":"Aria",
                          "dialogue":"先补面盾牌，门口那棵树正好够两块木板。",
                          "overhead_bubble":"先补面盾牌？",
                          "action":{"action_id":"act-look-1","type":"LOOK_AT_PLAYER","requires_explicit_intent":false,"reason":"conversational gaze"},
                          "mode":"fake"
                        }
                        """.formatted(req.requestId, req.sessionId, req.saveId, req.playerUuid);
                byte[] resp = respJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            http.createContext("/v1/actions/result", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                reportRef.set(ProtocolConstants.GSON.fromJson(body, AriaProtocolModels.ActionResultReport.class));
                actionReportLatch.countDown();
                byte[] resp = "{\"recorded\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
        });

        RecordingGameBridge gameBridge = new RecordingGameBridge();
        RecordingUiCallback ui = new RecordingUiCallback();
        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 5_000),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        service = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        service.sendMessage("我们接下来干嘛？", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(actionReportLatch.await(5, TimeUnit.SECONDS));

        assertEquals(List.of(AllowedActionType.LOOK_AT_PLAYER), gameBridge.appliedActions);
        assertEquals(List.of("先补面盾牌？"), ui.bubbles);
        assertEquals(List.of("先补面盾牌？"), gameBridge.bubbles);
        assertEquals("applied", reportRef.get().outcome);
        assertEquals("LOOK_AT_PLAYER", reportRef.get().actionType);
    }
}
