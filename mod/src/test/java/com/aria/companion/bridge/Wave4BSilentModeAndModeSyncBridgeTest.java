package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class Wave4BSilentModeAndModeSyncBridgeTest {

    private static final SessionContext SESSION_A = new SessionContext("sess-a", "save-a", "player-a");
    private static final SessionContext SESSION_B = new SessionContext("sess-b", "save-b", "player-a");

    private final List<AriaBridgeService> services = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        for (AriaBridgeService svc : services) {
            svc.shutdown();
        }
        services.clear();
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void detectDirectSilentModeCommandMatchesStrictly() {
        assertEquals(Optional.of(Boolean.TRUE), ActionAllowlist.detectDirectSilentModeCommand("先别主动说话"));
        assertEquals(Optional.of(Boolean.TRUE), ActionAllowlist.detectDirectSilentModeCommand("  先别主动说话。 "));
        assertEquals(Optional.of(Boolean.TRUE), ActionAllowlist.detectDirectSilentModeCommand("先别主动说话！"));
        assertEquals(Optional.of(Boolean.TRUE), ActionAllowlist.detectDirectSilentModeCommand("先别主动说话!"));

        assertEquals(Optional.of(Boolean.FALSE), ActionAllowlist.detectDirectSilentModeCommand("可以主动说话了"));
        assertEquals(Optional.of(Boolean.FALSE), ActionAllowlist.detectDirectSilentModeCommand("\t可以主动说话了。\n"));
        assertEquals(Optional.of(Boolean.FALSE), ActionAllowlist.detectDirectSilentModeCommand("可以主动说话了！"));
        assertEquals(Optional.of(Boolean.FALSE), ActionAllowlist.detectDirectSilentModeCommand("可以主动说话了!"));

        for (String nonMatch : new String[]{
                null, "", "   ",
                "先别主动说话。。", "先别主动说话!!", "先别主动说话 。",
                "先别主动说话？", "先别主动说话?",
                "可以主动说话了？", "可以主动说话了。。",
                "现在先别主动说话好吗", "我觉得你可以主动说话了", "Aria，先别主动说话"}) {
            assertEquals(Optional.empty(), ActionAllowlist.detectDirectSilentModeCommand(nonMatch),
                    "Expected empty for: " + nonMatch);
        }

        // detectDirectLocalCommand stays unaffected.
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand("先别主动说话"));
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand("可以主动说话了"));
        assertEquals(Optional.of(AllowedActionType.FOLLOW), ActionAllowlist.detectDirectLocalCommand("跟我来"));
    }

    @Test
    void nativeBridgeHandlesSilentModeLocallyAndForwardsCompanionModeChanged() throws Exception {
        AtomicInteger submitCalls = new AtomicInteger();
        AtomicReference<DialogueUiCallback> runtimeForwarder = new AtomicReference<>();
        CountDownLatch bypassLatch = new CountDownLatch(1);

        NativeTurnRuntimePort runtime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public void setUiCallback(DialogueUiCallback callback) {
                runtimeForwarder.set(callback);
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest req) {
                submitCalls.incrementAndGet();
                AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
                r.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
                r.requestId = req.requestId();
                r.sessionId = req.session().sessionId();
                r.saveId = req.session().saveId();
                r.playerUuid = req.session().playerUuid();
                r.status = "ok";
                r.mode = "java_live";
                r.dialogue = "bypassed";
                bypassLatch.countDown();
                return new NativeTurnHandle() {
                    @Override
                    public String requestId() {
                        return req.requestId();
                    }

                    @Override
                    public SessionContext session() {
                        return req.session();
                    }

                    @Override
                    public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
                        return CompletableFuture.completedFuture(r);
                    }

                    @Override
                    public boolean cancel(String reason) {
                        return false;
                    }

                    @Override
                    public boolean isCancelled() {
                        return false;
                    }
                };
            }

            @Override
            public boolean cancel(String requestId, String reason) {
                return false;
            }

            @Override
            public void onSessionChanged(SessionContext newSessionOrNull) {}

            @Override
            public void shutdown() {}
        };

        RecordingUi ui = new RecordingUi();
        AriaBridgeService svc = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, Runnable::run);
        services.add(svc);
        svc.setUiCallback(ui);
        svc.onSessionStarted(SESSION_A);

        String req1 = svc.sendMessage("先别主动说话。", false);
        assertNotNull(req1);
        assertTrue(svc.isSilentMode());
        assertEquals(0, submitCalls.get());
        assertEquals(1, ui.replies.size());
        assertEquals(req1, ui.replies.get(0).requestId);
        assertEquals("ok", ui.replies.get(0).status);
        assertEquals("local_command", ui.replies.get(0).mode);
        assertEquals("NONE", ui.replies.get(0).action.type);
        assertFalse(ui.replies.get(0).actionAppliedVerified);
        assertFalse(ui.replies.get(0).dialogue.isBlank());

        String req2 = svc.sendMessage("可以主动说话了！", false);
        assertNotNull(req2);
        assertFalse(svc.isSilentMode());
        assertEquals(0, submitCalls.get());
        assertEquals(2, ui.replies.size());
        assertEquals("ok", ui.replies.get(1).status);
        assertEquals("NONE", ui.replies.get(1).action.type);

        // bypassDirectLocal skips the local silent-mode shortcut.
        svc.sendNativeMessageBypassingDirectLocalForTest("先别主动说话");
        assertTrue(bypassLatch.await(3, TimeUnit.SECONDS));
        assertEquals(1, submitCalls.get());
        assertFalse(svc.isSilentMode());

        // enqueueCompanionControlEvent fires onCompanionModeChanged only for FOLLOW/STAY on active session.
        svc.enqueueCompanionControlEvent(SESSION_A, AllowedActionType.STAY);
        svc.enqueueCompanionControlEvent(SESSION_A, AllowedActionType.FOLLOW);
        svc.enqueueCompanionControlEvent(SESSION_A, AllowedActionType.LOOK_AT_PLAYER);
        svc.enqueueCompanionControlEvent(SESSION_A, AllowedActionType.NONE);
        svc.enqueueCompanionControlEvent(SESSION_B, AllowedActionType.STAY);
        assertEquals(List.of(AllowedActionType.STAY, AllowedActionType.FOLLOW), ui.modes);

        // Runtime UI forwarder forwards FOLLOW/STAY only while a session is active.
        ui.modes.clear();
        assertNotNull(runtimeForwarder.get());
        runtimeForwarder.get().onCompanionModeChanged(AllowedActionType.STAY);
        runtimeForwarder.get().onCompanionModeChanged(AllowedActionType.LOOK_AT_PLAYER);
        runtimeForwarder.get().onCompanionModeChanged(AllowedActionType.FOLLOW);
        assertEquals(List.of(AllowedActionType.STAY, AllowedActionType.FOLLOW), ui.modes);

        svc.onSessionEnded();
        runtimeForwarder.get().onCompanionModeChanged(AllowedActionType.STAY);
        assertEquals(List.of(AllowedActionType.STAY, AllowedActionType.FOLLOW), ui.modes);
    }

    @Test
    void legacyHttpAndOfflineBridgeHandleSilentModeWithZeroTurnHttpCalls() throws Exception {
        AtomicInteger turnCalls = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.contains("turn") || path.contains("chat") || path.contains("message")) {
                turnCalls.incrementAndGet();
            }
            byte[] body = "{\"status\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        int port = server.getAddress().getPort();

        AriaHttpClient client = new AriaHttpClient(
                new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 2_000),
                () -> "test-token",
                System::currentTimeMillis);
        RecordingUi ui = new RecordingUi();
        AriaBridgeService svc = new AriaBridgeService(client, GameThreadBridge.NO_OP, Runnable::run, new EventCoalescer());
        services.add(svc);
        svc.setUiCallback(ui);
        svc.onSessionStarted(SESSION_A);

        svc.sendMessage("先别主动说话", false);
        assertTrue(svc.isSilentMode());
        svc.sendMessage("可以主动说话了", false);
        assertFalse(svc.isSilentMode());
        assertEquals(2, ui.replies.size());
        assertEquals("ok", ui.replies.get(0).status);
        assertEquals("NONE", ui.replies.get(0).action.type);
        assertEquals(0, turnCalls.get());

        // Offline / unreachable port also succeeds locally.
        int closedPort;
        try (ServerSocket ss = new ServerSocket(0)) {
            closedPort = ss.getLocalPort();
        }
        AriaHttpClient offlineClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", closedPort, Path.of("unused.token"), 1_000),
                () -> "test-token",
                System::currentTimeMillis);
        RecordingUi offlineUi = new RecordingUi();
        AriaBridgeService offlineSvc = new AriaBridgeService(
                offlineClient, GameThreadBridge.NO_OP, Runnable::run, new EventCoalescer());
        services.add(offlineSvc);
        offlineSvc.setUiCallback(offlineUi);
        offlineSvc.onSessionStarted(SESSION_A);

        offlineSvc.sendMessage("先别主动说话", false);
        assertTrue(offlineSvc.isSilentMode());
        assertEquals(1, offlineUi.replies.size());
        assertEquals("ok", offlineUi.replies.get(0).status);
        assertEquals("NONE", offlineUi.replies.get(0).action.type);
    }

    @Test
    void silentModeDoesNotCancelInFlightNativeOrHttpTurnAndDeferredModeSyncRechecksSession() throws Exception {
        // 1. Native in-flight turn stays active and is delivered after local silent-mode command.
        AtomicInteger cancelCalls = new AtomicInteger();
        CountDownLatch submitted = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> pendingReply = new CompletableFuture<>();
        AtomicReference<NativeTurnRequest> capturedReq = new AtomicReference<>();
        NativeTurnRuntimePort runtime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest req) {
                capturedReq.set(req);
                submitted.countDown();
                return new NativeTurnHandle() {
                    @Override
                    public String requestId() {
                        return req.requestId();
                    }

                    @Override
                    public SessionContext session() {
                        return req.session();
                    }

                    @Override
                    public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
                        return pendingReply;
                    }

                    @Override
                    public boolean cancel(String reason) {
                        cancelCalls.incrementAndGet();
                        return true;
                    }

                    @Override
                    public boolean isCancelled() {
                        return false;
                    }
                };
            }

            @Override
            public boolean cancel(String requestId, String reason) {
                cancelCalls.incrementAndGet();
                return true;
            }

            @Override
            public void onSessionChanged(SessionContext newSessionOrNull) {}

            @Override
            public void shutdown() {}
        };

        RecordingUi nativeUi = new RecordingUi();
        AriaBridgeService nativeSvc = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, Runnable::run);
        services.add(nativeSvc);
        nativeSvc.setUiCallback(nativeUi);
        nativeSvc.onSessionStarted(SESSION_A);

        String inFlightId = nativeSvc.sendMessage("今天去哪儿？", false);
        assertTrue(submitted.await(3, TimeUnit.SECONDS));

        nativeSvc.sendMessage("先别主动说话", false);
        assertTrue(nativeSvc.isSilentMode());
        assertEquals(0, cancelCalls.get(), "Silent-mode command must not cancel in-flight native turn");
        assertEquals(1, nativeUi.replies.size());
        assertEquals("local_command", nativeUi.replies.get(0).mode);

        NativeTurnRequest req = capturedReq.get();
        AriaProtocolModels.CompanionReplyResponse done = new AriaProtocolModels.CompanionReplyResponse();
        done.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        done.requestId = req.requestId();
        done.sessionId = req.session().sessionId();
        done.saveId = req.session().saveId();
        done.playerUuid = req.session().playerUuid();
        done.status = "ok";
        done.mode = "java_live";
        done.dialogue = "去北边看看吧。";
        pendingReply.complete(done);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (nativeUi.replies.size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(5L);
        }
        assertEquals(2, nativeUi.replies.size(), "In-flight native reply must still be delivered");
        assertEquals(inFlightId, nativeUi.replies.get(1).requestId);
        assertEquals(0, cancelCalls.get());

        // 2. Legacy HTTP in-flight turn: 0 HTTP cancel calls when silent-mode command runs.
        AtomicInteger httpCancelCalls = new AtomicInteger();
        CountDownLatch httpTurnEntered = new CountDownLatch(1);
        CountDownLatch releaseHttpTurn = new CountDownLatch(1);
        ExecutorService httpExec = Executors.newFixedThreadPool(4);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(httpExec);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.contains("cancel")) {
                httpCancelCalls.incrementAndGet();
            } else if (path.contains("turn") || path.contains("chat") || path.contains("message")) {
                httpTurnEntered.countDown();
                try {
                    releaseHttpTurn.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = "{\"status\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            AriaHttpClient client = new AriaHttpClient(
                    new AriaConfig("127.0.0.1", server.getAddress().getPort(), Path.of("unused.token"), 3_000),
                    () -> "test-token",
                    System::currentTimeMillis);
            RecordingUi httpUi = new RecordingUi();
            AriaBridgeService httpSvc = new AriaBridgeService(
                    client, GameThreadBridge.NO_OP, Runnable::run, new EventCoalescer());
            services.add(httpSvc);
            httpSvc.setUiCallback(httpUi);
            httpSvc.onSessionStarted(SESSION_A);

            httpSvc.sendMessage("你好呀", false);
            assertTrue(httpTurnEntered.await(3, TimeUnit.SECONDS));
            httpSvc.sendMessage("先别主动说话", false);
            assertTrue(httpSvc.isSilentMode());
            Thread.sleep(100L);
            assertEquals(0, httpCancelCalls.get(), "Silent-mode command must trigger 0 HTTP cancel calls");
        } finally {
            releaseHttpTurn.countDown();
            httpExec.shutdownNow();
        }

        // 3. Deferred enqueueCompanionControlEvent drops notification if session rotated before UI runs.
        ConcurrentLinkedQueue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();
        RecordingUi deferredUi = new RecordingUi();
        AriaBridgeService deferredSvc = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, uiQueue::add);
        services.add(deferredSvc);
        deferredSvc.setUiCallback(deferredUi);
        deferredSvc.onSessionStarted(SESSION_A);
        uiQueue.clear();
        deferredSvc.enqueueCompanionControlEvent(SESSION_A, AllowedActionType.STAY);
        deferredSvc.onSessionStarted(SESSION_B);
        while (!uiQueue.isEmpty()) {
            uiQueue.poll().run();
        }
        assertTrue(deferredUi.modes.isEmpty(), "Stale queued onCompanionModeChanged must be dropped");
    }

    private static final class RecordingUi implements DialogueUiCallback {
        final List<AriaProtocolModels.CompanionReplyResponse> replies = new CopyOnWriteArrayList<>();
        final List<AllowedActionType> modes = new CopyOnWriteArrayList<>();

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse response) {
            replies.add(response);
        }

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {}

        @Override
        public void onPendingChanged(boolean pending, String requestId) {}

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {}

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

        @Override
        public void onSessionChanged(SessionContext newSession) {}

        @Override
        public void onCompanionModeChanged(AllowedActionType mode) {
            modes.add(mode);
        }
    }
}
