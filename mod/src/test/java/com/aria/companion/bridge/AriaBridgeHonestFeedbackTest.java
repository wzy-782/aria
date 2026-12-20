package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for Wave 2 honest local-command feedback in {@link AriaBridgeService}
 * across Native Java mode, Legacy HTTP offline/backoff mode, Legacy HTTP fallback
 * through {@code handleTurnFailure}, async queued server execution, stale session
 * rejection, active character speaker propagation, and {@link GameThreadBridge#NO_OP}.
 */
class AriaBridgeHonestFeedbackTest {

    private static final String TEST_TOKEN = "aria-wave2-test-token";
    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-w2-alpha", "save-w2-alpha", "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_BETA = new SessionContext(
            "sess-w2-beta", "save-w2-beta", "11111111-2222-3333-4444-555555555555");

    private record RecordedError(String requestId, String errorCode, String userMessage) {}

    private record RecordedBubble(String speaker, String text, long durationMs) {}

    private static final class RecordingUi implements DialogueUiCallback {
        final List<AriaProtocolModels.CompanionReplyResponse> replies = new CopyOnWriteArrayList<>();
        final List<RecordedError> errors = new CopyOnWriteArrayList<>();
        final List<RecordedBubble> bubbles = new CopyOnWriteArrayList<>();
        final AtomicReference<CountDownLatch> replyLatch = new AtomicReference<>(new CountDownLatch(1));
        final AtomicReference<CountDownLatch> errorLatch = new AtomicReference<>(new CountDownLatch(1));
        final AtomicReference<CountDownLatch> bubbleLatch = new AtomicReference<>(new CountDownLatch(1));
        final AtomicReference<CountDownLatch> connectedLatch = new AtomicReference<>(new CountDownLatch(1));
        final AtomicReference<CountDownLatch> offlineLatch = new AtomicReference<>(new CountDownLatch(1));

        void resetLatches() {
            replyLatch.set(new CountDownLatch(1));
            errorLatch.set(new CountDownLatch(1));
            bubbleLatch.set(new CountDownLatch(1));
        }

        void clearAll() {
            replies.clear();
            errors.clear();
            bubbles.clear();
            resetLatches();
        }

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
            replies.add(reply);
            replyLatch.get().countDown();
        }

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {
            errors.add(new RecordedError(requestId, errorCode, userMessage));
            errorLatch.get().countDown();
        }

        @Override
        public void onPendingChanged(boolean pending, String activeRequestId) {}

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {
            if (state == ConnectionState.CONNECTED_FAKE || state == ConnectionState.CONNECTED_LIVE) {
                connectedLatch.get().countDown();
            } else if (state == ConnectionState.OFFLINE) {
                offlineLatch.get().countDown();
            }
        }

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
            bubbles.add(new RecordedBubble(speaker, bubbleText, durationMs));
            bubbleLatch.get().countDown();
        }

        @Override
        public void onSessionChanged(SessionContext newSession) {}
    }

    private static final class QueuedServerGameBridge implements GameThreadBridge {
        final Queue<Runnable> serverQueue = new ConcurrentLinkedQueue<>();
        final AtomicBoolean runSynchronously = new AtomicBoolean(false);
        final AtomicReference<ApplyOutcome> nextOutcome = new AtomicReference<>(ApplyOutcome.APPLIED);
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(SESSION_ALPHA);
        final AtomicReference<PlanningCompanionId> character = new AtomicReference<>(PlanningCompanionId.ARIA);
        final AtomicInteger applyCalls = new AtomicInteger(0);
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();
        final List<String> companionBubbles = new CopyOnWriteArrayList<>();

        int drainAll() {
            int ran = 0;
            Runnable task;
            while ((task = serverQueue.poll()) != null) {
                task.run();
                ran++;
            }
            return ran;
        }

        @Override
        public void runOnServerThread(Runnable task) {
            if (runSynchronously.get()) {
                task.run();
            } else {
                serverQueue.add(task);
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            AriaProtocolModels.WorldSnapshot snap = new AriaProtocolModels.WorldSnapshot();
            snap.snapshotId = "snap-w2";
            snap.sessionId = session.sessionId();
            snap.saveId = session.saveId();
            snap.playerUuid = session.playerUuid();
            snap.capturedAtMs = System.currentTimeMillis();
            return CompletableFuture.completedFuture(snap);
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            applyCalls.incrementAndGet();
            appliedActions.add(action);
            return nextOutcome.get();
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {
            companionBubbles.add(bubbleText);
        }

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return session != null && session.equals(liveSession.get());
        }

        @Override
        public PlanningCompanionId activeCompanion(SessionContext session) {
            return character.get();
        }
    }

    private static NativeTurnRuntimePort zeroCallNativeRuntime(NativeRuntimeMode mode, AtomicInteger submitCalls) {
        return new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return mode;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                submitCalls.incrementAndGet();
                throw new AssertionError("Direct local movement command must never invoke native LLM runtime");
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
    }

    @Test
    void nativeModeTypedAndButtonCommandsReflectFailedUnavailableHonestlyWithAsyncQueue() {
        AtomicInteger nativeCalls = new AtomicInteger(0);
        QueuedServerGameBridge gameBridge = new QueuedServerGameBridge();
        gameBridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        gameBridge.character.set(PlanningCompanionId.EMBER);
        RecordingUi ui = new RecordingUi();

        AriaBridgeService bridge = new AriaBridgeService(
                zeroCallNativeRuntime(NativeRuntimeMode.JAVA_LIVE, nativeCalls), gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(ui);
            bridge.onSessionStarted(SESSION_ALPHA);

            // 1. Typed "跟我来" (non-blocking: 0 outputs before server queue drains)
            String typedReqId = bridge.sendMessage("跟我来", false);
            assertFalse(typedReqId.isBlank());
            assertEquals(1, gameBridge.serverQueue.size(), "Server task should be queued without blocking");
            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.errors.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertTrue(gameBridge.companionBubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());

            assertEquals(1, gameBridge.drainAll());
            assertEquals(1, gameBridge.applyCalls.get());
            assertTrue(ui.replies.isEmpty(), "FAILED_UNAVAILABLE must produce 0 replies");
            assertTrue(ui.bubbles.isEmpty(), "FAILED_UNAVAILABLE must produce 0 UI bubbles");
            assertTrue(gameBridge.companionBubbles.isEmpty(), "FAILED_UNAVAILABLE must produce 0 companion bubbles");
            assertEquals(0, bridge.pendingEventCount(), "FAILED_UNAVAILABLE must enqueue 0 control events");
            assertEquals(1, ui.errors.size());
            RecordedError typedErr = ui.errors.get(0);
            assertEquals(typedReqId, typedErr.requestId());
            assertEquals("companion_absent", typedErr.errorCode());
            assertTrue(typedErr.userMessage().contains("Ember"), "Absent error must mention active character: " + typedErr.userMessage());
            assertTrue(typedErr.userMessage().contains("/aria summon")
                            && typedErr.userMessage().contains("召唤按键"),
                    "Absent error must tell player how to summon: " + typedErr.userMessage());

            // 2. Button issueLocalControl(FOLLOW) and issueLocalControl(STAY)
            ui.clearAll();
            gameBridge.character.set(PlanningCompanionId.LYRA);
            assertTrue(bridge.issueLocalControl(AllowedActionType.STAY));
            assertTrue(ui.errors.isEmpty(), "Must not report error before server queue drains");
            assertEquals(1, gameBridge.drainAll());

            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertTrue(gameBridge.companionBubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());
            assertEquals(1, ui.errors.size());
            assertEquals("companion_absent", ui.errors.get(0).errorCode());
            assertTrue(ui.errors.get(0).userMessage().contains("Lyra"));
            assertTrue(ui.errors.get(0).userMessage().contains("/aria summon"));
            assertEquals(0, nativeCalls.get(), "Native runtime must receive 0 calls for local commands");
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void nativeModeAppliedDeliversExactlyOnceWithActiveCharacterSpeakerAndControlEvent() {
        AtomicInteger nativeCalls = new AtomicInteger(0);
        QueuedServerGameBridge gameBridge = new QueuedServerGameBridge();
        gameBridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        RecordingUi ui = new RecordingUi();

        AriaBridgeService bridge = new AriaBridgeService(
                zeroCallNativeRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, nativeCalls), gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(ui);
            bridge.onSessionStarted(SESSION_ALPHA);

            for (PlanningCompanionId character : List.of(
                    PlanningCompanionId.ARIA, PlanningCompanionId.EMBER, PlanningCompanionId.LYRA)) {
                ui.clearAll();
                gameBridge.companionBubbles.clear();
                gameBridge.character.set(character);
                // Re-start session to reset coalescer between distinct character checks.
                bridge.onSessionStarted(SESSION_ALPHA);

                // Typed "跟我来"
                String reqId = bridge.sendMessage("跟我来", false);
                assertFalse(reqId.isBlank());
                assertTrue(ui.replies.isEmpty(), "0 replies before server drains");
                assertTrue(ui.bubbles.isEmpty(), "0 UI bubbles before server drains");
                assertTrue(gameBridge.companionBubbles.isEmpty(), "0 companion bubbles before server drains");
                assertEquals(0, bridge.pendingEventCount(), "0 control events before server drains");

                assertEquals(1, gameBridge.drainAll());
                assertEquals(1, ui.replies.size(), "Expected exactly 1 reply for " + character);
                assertEquals(character.displayName(), ui.replies.get(0).speaker);
                assertEquals("local_command", ui.replies.get(0).mode);
                assertEquals("FOLLOW", ui.replies.get(0).action.type);
                assertTrue(ui.errors.isEmpty());
                assertEquals(1, ui.bubbles.size(), "Expected exactly 1 UI bubble");
                assertEquals(character.displayName(), ui.bubbles.get(0).speaker());
                assertEquals(1, gameBridge.companionBubbles.size(), "Expected exactly 1 companion bubble");
                assertEquals(1, bridge.pendingEventCount(), "Expected exactly 1 control event");

                // Button STAY
                ui.clearAll();
                gameBridge.companionBubbles.clear();
                assertTrue(bridge.issueLocalControl(AllowedActionType.STAY));
                assertEquals(1, gameBridge.drainAll());
                assertEquals(1, ui.replies.size());
                assertEquals(character.displayName(), ui.replies.get(0).speaker);
                assertEquals("STAY", ui.replies.get(0).action.type);
                assertEquals(1, ui.bubbles.size());
                assertEquals(character.displayName(), ui.bubbles.get(0).speaker());
                assertEquals(1, gameBridge.companionBubbles.size());
                assertEquals(2, bridge.pendingEventCount(), "Expected FOLLOW + STAY = 2 distinct control events");
            }
            assertEquals(0, nativeCalls.get());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void staleSessionRejectedOrRotatedWhileQueuedDeliversNothing() {
        AtomicInteger nativeCalls = new AtomicInteger(0);
        QueuedServerGameBridge gameBridge = new QueuedServerGameBridge();
        RecordingUi ui = new RecordingUi();

        AriaBridgeService bridge = new AriaBridgeService(
                zeroCallNativeRuntime(NativeRuntimeMode.JAVA_LIVE, nativeCalls), gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(ui);
            bridge.onSessionStarted(SESSION_ALPHA);

            // Case 1: Server explicitly returns REJECTED_STALE.
            gameBridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
            bridge.sendMessage("跟我来", false);
            assertEquals(1, gameBridge.drainAll());
            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.errors.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertTrue(gameBridge.companionBubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());

            // Case 2: Session rotated to SESSION_BETA while server task for SESSION_ALPHA is still queued.
            gameBridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
            bridge.issueLocalControl(AllowedActionType.FOLLOW);
            bridge.sendMessage("在这里等我", false);
            assertEquals(2, gameBridge.serverQueue.size());

            gameBridge.liveSession.set(SESSION_BETA);
            bridge.onSessionStarted(SESSION_BETA);
            assertEquals(2, gameBridge.drainAll());
            assertTrue(ui.replies.isEmpty(), "Rotated session must receive 0 replies from old session");
            assertTrue(ui.errors.isEmpty(), "Rotated session must receive 0 errors from old session");
            assertTrue(ui.bubbles.isEmpty(), "Rotated session must receive 0 UI bubbles from old session");
            assertTrue(gameBridge.companionBubbles.isEmpty(), "Rotated session must receive 0 companion bubbles");
            assertEquals(0, bridge.pendingEventCount());

            // Case 3: Session ended while server task is queued.
            bridge.issueLocalControl(AllowedActionType.STAY);
            assertEquals(1, gameBridge.serverQueue.size());
            bridge.onSessionEnded();
            assertEquals(1, gameBridge.drainAll());
            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.errors.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertTrue(gameBridge.companionBubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void noOpGameThreadBridgeFailsHonestlyWithoutHanging() {
        AtomicInteger nativeCalls = new AtomicInteger(0);
        RecordingUi ui = new RecordingUi();
        AriaBridgeService bridge = new AriaBridgeService(
                zeroCallNativeRuntime(NativeRuntimeMode.JAVA_LIVE, nativeCalls),
                GameThreadBridge.NO_OP,
                Runnable::run);
        try {
            bridge.setUiCallback(ui);
            bridge.onSessionStarted(SESSION_ALPHA);

            String reqId = bridge.sendMessage("跟我来", false);
            assertFalse(reqId.isBlank());
            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());
            assertEquals(1, ui.errors.size());
            assertEquals("companion_absent", ui.errors.get(0).errorCode());

            ui.clearAll();
            assertTrue(bridge.issueLocalControl(AllowedActionType.STAY));
            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());
            assertEquals(1, ui.errors.size());
            assertEquals("companion_absent", ui.errors.get(0).errorCode());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void legacyHttpOfflineBackoffAndHandleTurnFailureFallbackExecuteServerOnceAndReflectRealOutcome()
            throws Exception {
        // Test all 3 server outcomes through the real legacy HTTP handleTurnFailure fallback path
        // (connected health probe -> server stopped -> closed loopback port -> handleTurnFailure)
        // AND the legacy offline/backoff shortcut path!
        for (GameThreadBridge.ApplyOutcome expectedOutcome : List.of(
                GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE,
                GameThreadBridge.ApplyOutcome.APPLIED,
                GameThreadBridge.ApplyOutcome.REJECTED_STALE)) {
            verifyLegacyHandleTurnFailureOutcome(expectedOutcome);
        }

        // Also verify legacy OFFLINE/backoff shortcut directly.
        HttpServer ephemeral = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int closedPort = ephemeral.getAddress().getPort();
        ephemeral.stop(0);

        QueuedServerGameBridge gameBridge = new QueuedServerGameBridge();
        gameBridge.runSynchronously.set(true);
        gameBridge.character.set(PlanningCompanionId.EMBER);
        gameBridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        RecordingUi ui = new RecordingUi();

        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", closedPort, Path.of("unused.token"), 1_500),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        AriaBridgeService bridge = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        try {
            bridge.setUiCallback(ui);
            bridge.onSessionStarted(SESSION_ALPHA);
            assertTrue(ui.offlineLatch.get().await(5, TimeUnit.SECONDS), "Expected closed port health probe to mark OFFLINE");

            bridge.sendMessage("跟我来", false);
            assertEquals(1, gameBridge.applyCalls.get());
            assertTrue(ui.replies.isEmpty());
            assertTrue(ui.bubbles.isEmpty());
            assertEquals(0, bridge.pendingEventCount());
            assertEquals(1, ui.errors.size());
            assertEquals("companion_absent", ui.errors.get(0).errorCode());
            assertTrue(ui.errors.get(0).userMessage().contains("Ember"));
        } finally {
            bridge.shutdown();
        }
    }

    private static void verifyLegacyHandleTurnFailureOutcome(GameThreadBridge.ApplyOutcome expectedOutcome)
            throws IOException, InterruptedException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var serverExec = Executors.newSingleThreadExecutor();
        server.setExecutor(serverExec);
        server.createContext("/v1/health", exchange -> {
            byte[] resp = "{\"status\":\"ok\",\"mode\":\"fake\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        int port = server.getAddress().getPort();

        QueuedServerGameBridge gameBridge = new QueuedServerGameBridge();
        gameBridge.runSynchronously.set(true);
        gameBridge.character.set(PlanningCompanionId.EMBER);
        gameBridge.nextOutcome.set(expectedOutcome);
        RecordingUi ui = new RecordingUi();

        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 1_500),
                () -> TEST_TOKEN,
                System::currentTimeMillis);
        AriaBridgeService bridge = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        try {
            bridge.setUiCallback(ui);
            bridge.onSessionStarted(SESSION_ALPHA);
            assertTrue(ui.connectedLatch.get().await(5, TimeUnit.SECONDS), "Expected initial health probe to reach CONNECTED_FAKE");
            assertEquals(ConnectionState.CONNECTED_FAKE, bridge.getConnectionState());

            // Shut down HTTP server so the loopback port is now closed while bridge is NOT yet OFFLINE/in-backoff.
            // sendMessage("跟我来") will take the HTTP turn path and hit handleTurnFailure!
            server.stop(0);

            ui.resetLatches();
            String reqId = bridge.sendMessage("跟我来", false);
            assertFalse(reqId.isBlank());

            if (expectedOutcome == GameThreadBridge.ApplyOutcome.APPLIED) {
                assertTrue(ui.replyLatch.get().await(5, TimeUnit.SECONDS), "Timed out waiting for APPLIED fallback reply");
                assertTrue(ui.bubbleLatch.get().await(5, TimeUnit.SECONDS), "Timed out waiting for APPLIED fallback UI bubble");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while ((gameBridge.companionBubbles.isEmpty() || bridge.pendingEventCount() < 1)
                        && System.nanoTime() < deadline) {
                    Thread.sleep(5);
                }
                assertEquals(1, gameBridge.applyCalls.get(), "Server-thread action must run ONCE, never twice");
                assertEquals(1, ui.replies.size());
                assertEquals("Ember", ui.replies.get(0).speaker);
                assertEquals("offline_fallback", ui.replies.get(0).mode);
                assertTrue(ui.errors.isEmpty());
                assertEquals(1, ui.bubbles.size());
                assertEquals("Ember", ui.bubbles.get(0).speaker());
                assertEquals(1, gameBridge.companionBubbles.size());
                assertEquals(1, bridge.pendingEventCount());
            } else if (expectedOutcome == GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE) {
                assertTrue(ui.errorLatch.get().await(5, TimeUnit.SECONDS), "Timed out waiting for FAILED_UNAVAILABLE fallback error");
                assertEquals(1, gameBridge.applyCalls.get(), "Server-thread action must run ONCE, never twice");
                assertTrue(ui.replies.isEmpty());
                assertTrue(ui.bubbles.isEmpty());
                assertTrue(gameBridge.companionBubbles.isEmpty());
                assertEquals(0, bridge.pendingEventCount());
                assertEquals(1, ui.errors.size());
                assertEquals("companion_absent", ui.errors.get(0).errorCode());
                assertTrue(ui.errors.get(0).userMessage().contains("Ember"));
            } else {
                // REJECTED_STALE: wait until connection transitions to OFFLINE (handleTurnFailure finished), then verify 0 outputs.
                assertTrue(ui.offlineLatch.get().await(5, TimeUnit.SECONDS), "Timed out waiting for handleTurnFailure completion");
                assertEquals(1, gameBridge.applyCalls.get(), "Server-thread action must run ONCE, never twice");
                assertTrue(ui.replies.isEmpty());
                assertTrue(ui.errors.isEmpty());
                assertTrue(ui.bubbles.isEmpty());
                assertTrue(gameBridge.companionBubbles.isEmpty());
                assertEquals(0, bridge.pendingEventCount());
            }
        } finally {
            bridge.shutdown();
            server.stop(0);
            serverExec.shutdownNow();
        }
    }
}
