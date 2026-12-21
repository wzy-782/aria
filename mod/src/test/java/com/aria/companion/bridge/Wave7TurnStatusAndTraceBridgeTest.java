package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnTracePort;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class Wave7TurnStatusAndTraceBridgeTest {

    private static final SessionContext SESSION_A = new SessionContext("sess-a", "save-a", "player-a");
    private static final SessionContext SESSION_B = new SessionContext("sess-b", "save-b", "player-a");

    private final List<AriaBridgeService> services = new CopyOnWriteArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService svc : services) {
            svc.shutdown();
        }
        services.clear();
    }

    @Test
    void getTurnTracePortReturnsRuntimePortOrNone() {
        TurnTracePort custom = new TurnTracePort() {
            @Override public boolean isEnabled() { return true; }
            @Override public void setEnabled(boolean enabled) {}
            @Override public TraceStatus status(SessionContext s) { return new TraceStatus(true, 1, 10, false); }
            @Override public void clear(SessionContext s) {}
            @Override public ExportResult export(Path d, SessionContext s) throws IOException {
                throw new IOException("unused");
            }
        };

        AriaBridgeService withCustom = new AriaBridgeService(new ControllableRuntime(custom));
        services.add(withCustom);
        assertSame(custom, withCustom.getTurnTracePort());

        AriaBridgeService withNull = new AriaBridgeService(new ControllableRuntime(null));
        services.add(withNull);
        assertSame(TurnTracePort.NONE, withNull.getTurnTracePort());

        AriaHttpClient httpClient = new AriaHttpClient(
                new AriaConfig("127.0.0.1", 18080, Path.of("unused.token"), 1_000),
                () -> "tok",
                System::currentTimeMillis);
        AriaBridgeService legacy = new AriaBridgeService(httpClient);
        services.add(legacy);
        assertSame(TurnTracePort.NONE, legacy.getTurnTracePort());
    }

    @Test
    void onTurnStatusForwardsOnlyActiveMatchingTurnAndDropsStaleOrDeferredEvents() throws Exception {
        ControllableRuntime runtime = new ControllableRuntime(TurnTracePort.NONE);
        List<String> statuses = new CopyOnWriteArrayList<>();
        CountDownLatch replyLatch = new CountDownLatch(1);
        AriaBridgeService svc = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, Runnable::run);
        services.add(svc);
        svc.setUiCallback(recordingUi(statuses, replyLatch));
        svc.onSessionStarted(SESSION_A);

        DialogueUiCallback forwarder = runtime.forwarder.get();
        assertNotNull(forwarder);

        // No active turn -> dropped.
        forwarder.onTurnStatus("req-none", "idle");
        assertTrue(statuses.isEmpty());

        String req1 = svc.sendMessage("第一问", false);
        assertTrue(runtime.awaitSubmitted(req1));
        forwarder.onTurnStatus(req1, "正在查配方…");
        forwarder.onTurnStatus("req-other", "wrong");
        forwarder.onTurnStatus(null, "null");
        forwarder.onTurnStatus("  ", "blank");
        assertEquals(List.of(req1 + ":正在查配方…"), statuses);

        // Superseding turn drops req1 and forwards req2.
        String req2 = svc.sendMessage("第二问", false);
        assertTrue(runtime.awaitSubmitted(req2));
        forwarder.onTurnStatus(req1, "stale-1");
        forwarder.onTurnStatus(req2, "正在查模组…");
        assertEquals(List.of(req1 + ":正在查配方…", req2 + ":正在查模组…"), statuses);

        // Completing req2 drops subsequent status.
        runtime.complete(req2, SESSION_A, "好了");
        assertTrue(replyLatch.await(3, TimeUnit.SECONDS));
        forwarder.onTurnStatus(req2, "after-complete");
        assertEquals(2, statuses.size());

        // Cancelling req3 drops subsequent status.
        String req3 = svc.sendMessage("第三问", false);
        assertTrue(svc.cancelActiveRequest());
        forwarder.onTurnStatus(req3, "after-cancel");
        assertEquals(2, statuses.size());

        // Deferred UI executor rechecks session rotation, cancellation, and shutdown.
        ControllableRuntime deferredRuntime = new ControllableRuntime(TurnTracePort.NONE);
        ConcurrentLinkedQueue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();
        List<String> deferredStatuses = new CopyOnWriteArrayList<>();
        AriaBridgeService deferredSvc = new AriaBridgeService(deferredRuntime, GameThreadBridge.NO_OP, uiQueue::add);
        services.add(deferredSvc);
        deferredSvc.setUiCallback(recordingUi(deferredStatuses, new CountDownLatch(1)));
        deferredSvc.onSessionStarted(SESSION_A);

        String d1 = deferredSvc.sendMessage("延迟一", false);
        uiQueue.clear();
        deferredRuntime.forwarder.get().onTurnStatus(d1, "queued-before-rotate");
        deferredSvc.onSessionStarted(SESSION_B);
        drain(uiQueue);
        assertTrue(deferredStatuses.isEmpty());

        String d2 = deferredSvc.sendMessage("延迟二", false);
        uiQueue.clear();
        deferredRuntime.forwarder.get().onTurnStatus(d2, "queued-before-shutdown");
        deferredSvc.shutdown();
        drain(uiQueue);
        assertTrue(deferredStatuses.isEmpty());
    }

    private static void drain(ConcurrentLinkedQueue<Runnable> queue) {
        Runnable r;
        while ((r = queue.poll()) != null) {
            r.run();
        }
    }

    private static DialogueUiCallback recordingUi(List<String> statuses, CountDownLatch replyLatch) {
        return new DialogueUiCallback() {
            @Override public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse r) { replyLatch.countDown(); }
            @Override public void onError(String req, String code, String msg) {}
            @Override public void onPendingChanged(boolean pending, String req) {}
            @Override public void onConnectionStateChanged(ConnectionState state, String detail) {}
            @Override public void onOverheadBubble(String speaker, String text, long ms) {}
            @Override public void onSessionChanged(SessionContext newSession) {}
            @Override public void onTurnStatus(String requestId, String statusText) {
                statuses.add(requestId + ":" + statusText);
            }
        };
    }

    private static final class ControllableRuntime implements NativeTurnRuntimePort {
        final TurnTracePort tracePort;
        final AtomicReference<DialogueUiCallback> forwarder = new AtomicReference<>();
        final Map<String, CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> futures =
                new ConcurrentHashMap<>();

        ControllableRuntime(TurnTracePort tracePort) {
            this.tracePort = tracePort;
        }

        boolean awaitSubmitted(String reqId) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!futures.containsKey(reqId) && System.nanoTime() < deadline) {
                Thread.sleep(5L);
            }
            return futures.containsKey(reqId);
        }

        void complete(String reqId, SessionContext session, String text) {
            AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
            r.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
            r.requestId = reqId;
            r.sessionId = session.sessionId();
            r.saveId = session.saveId();
            r.playerUuid = session.playerUuid();
            r.status = "ok";
            r.mode = "java_live";
            r.dialogue = text;
            futures.get(reqId).complete(r);
        }

        @Override public NativeRuntimeMode mode() { return NativeRuntimeMode.JAVA_LIVE; }
        @Override public void setUiCallback(DialogueUiCallback callback) { forwarder.set(callback); }
        @Override public TurnTracePort turnTracePort() { return tracePort; }
        @Override public NativeTurnHandle submitTurn(NativeTurnRequest req) {
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> f = new CompletableFuture<>();
            futures.put(req.requestId(), f);
            return new NativeTurnHandle() {
                @Override public String requestId() { return req.requestId(); }
                @Override public SessionContext session() { return req.session(); }
                @Override public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() { return f; }
                @Override public boolean cancel(String reason) { return f.cancel(true); }
                @Override public boolean isCancelled() { return f.isCancelled(); }
            };
        }
        @Override public boolean cancel(String requestId, String reason) { return true; }
        @Override public void onSessionChanged(SessionContext newSessionOrNull) {}
        @Override public void shutdown() {}
    }
}
