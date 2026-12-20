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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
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
