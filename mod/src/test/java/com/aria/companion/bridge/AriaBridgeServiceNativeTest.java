package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pure JUnit 5 tests for J1 native pure-Java {@link AriaBridgeService} execution path:
 * zero Python, zero Node.js, zero HTTP / network sockets.
 */
class AriaBridgeServiceNativeTest {
    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-j1-alpha-001",
            "save-j1-alpha-0001",
            "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_BETA = new SessionContext(
            "sess-j1-beta-002",
            "save-j1-beta-0002",
            "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot ITEM_COMPASS = HeldItemSnapshot.of(
            "minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());
    private static final HeldItemSnapshot ITEM_BRASS_HAND = HeldItemSnapshot.of(
            "create:brass_hand", "黄铜手部零件", 2, 0, 0, List.of(), Map.of("rarity", "uncommon"));

    private AriaBridgeService service;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.shutdown();
            service = null;
        }
    }

    private static class ControllableMainHandBridge implements GameThreadBridge {
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(SESSION_ALPHA);
        final AtomicReference<HeldItemSnapshot> heldItem = new AtomicReference<>(ITEM_COMPASS);
        final AtomicReference<String> dimension = new AtomicReference<>("minecraft:overworld");
        final AtomicReference<CompletableFuture<MainHandCaptureResult>> customCaptureFuture =
                new AtomicReference<>(null);
        final AtomicInteger snapshotCaptureCalls = new AtomicInteger(0);
        final AtomicInteger mainHandCaptureCalls = new AtomicInteger(0);
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();
        final List<String> bubbles = new CopyOnWriteArrayList<>();

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            snapshotCaptureCalls.incrementAndGet();
            throw new AssertionError("Native J1 path should call captureMainHandAsync, not full WorldSnapshot");
        }

        @Override
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            mainHandCaptureCalls.incrementAndGet();
            CompletableFuture<MainHandCaptureResult> override = customCaptureFuture.get();
            if (override != null) {
                return override;
            }
            if (!isSessionStillCurrent(session)) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("session_stale"));
            }
            return CompletableFuture.completedFuture(
                    MainHandCaptureResult.of(heldItem.get(), dimension.get(), System.currentTimeMillis()));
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

    private static final class RecordingHandle implements NativeTurnHandle {
        private final String requestId;
        private final SessionContext session;
        private final CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicReference<String> cancelReason = new AtomicReference<>("");

        RecordingHandle(
                String requestId,
                SessionContext session,
                CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future) {
            this.requestId = requestId;
            this.session = session;
            this.future = future;
        }

        @Override
        public String requestId() {
            return requestId;
        }

        @Override
        public SessionContext session() {
            return session;
        }

        @Override
        public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
            return future;
        }

        @Override
        public boolean cancel(String reason) {
            cancelReason.set(reason == null ? "" : reason);
            return cancelled.compareAndSet(false, true);
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        String cancelReason() {
            return cancelReason.get();
        }
    }

    private static final class RecordingNativeRuntime implements NativeTurnRuntimePort {
        private final NativeRuntimeMode mode;
        private final Function<NativeTurnRequest, RecordingHandle> handler;
        volatile long timeoutMs = 28_000L;
        final List<NativeTurnRequest> submittedRequests = new CopyOnWriteArrayList<>();
        final List<RecordingHandle> createdHandles = new CopyOnWriteArrayList<>();
        final List<String> cancelledRequestIds = new CopyOnWriteArrayList<>();
        final List<String> sessionTransitions = new CopyOnWriteArrayList<>();
        final AtomicInteger shutdownCalls = new AtomicInteger(0);
        volatile CountDownLatch submitLatch = new CountDownLatch(1);

        RecordingNativeRuntime(NativeRuntimeMode mode, Function<NativeTurnRequest, RecordingHandle> handler) {
            this.mode = mode;
            this.handler = handler;
        }

        @Override
        public NativeRuntimeMode mode() {
            return mode;
        }

        @Override
        public long defaultTimeoutMs() {
            return timeoutMs;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            submittedRequests.add(request);
            RecordingHandle handle = handler.apply(request);
            if (handle != null) {
                createdHandles.add(handle);
            }
            submitLatch.countDown();
            return handle;
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            cancelledRequestIds.add(requestId + ":" + reason);
            return true;
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {
            sessionTransitions.add(newSessionOrNull == null ? "NULL" : newSessionOrNull.sessionId());
        }

        @Override
        public void shutdown() {
            shutdownCalls.incrementAndGet();
        }
    }

    private static final class RecordingUiCallback implements DialogueUiCallback {
        final List<AriaProtocolModels.CompanionReplyResponse> replies = new CopyOnWriteArrayList<>();
        final List<String> errorCodes = new CopyOnWriteArrayList<>();
        final List<String> errorMessages = new CopyOnWriteArrayList<>();
        final List<ConnectionState> states = new CopyOnWriteArrayList<>();
        final List<String> stateDetails = new CopyOnWriteArrayList<>();
        final List<String> sessionChanges = new CopyOnWriteArrayList<>();
        final List<String> bubbles = new CopyOnWriteArrayList<>();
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
            errorCodes.add(errorCode);
            errorMessages.add(userMessage);
            errorLatch.countDown();
        }

        @Override
        public void onPendingChanged(boolean isPending, String activeRequestId) {
            pending.set(isPending);
        }

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {
            states.add(state);
            stateDetails.add(detail);
        }

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
            bubbles.add(bubbleText);
        }

        @Override
        public void onSessionChanged(SessionContext newSession) {
            sessionChanges.add(newSession == null ? "NULL" : newSession.sessionId());
        }
    }

    private static AriaProtocolModels.CompanionReplyResponse buildOfflineReply(NativeTurnRequest req) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = req.requestId();
        reply.sessionId = req.session().sessionId();
        reply.saveId = req.session().saveId();
        reply.playerUuid = req.session().playerUuid();
        reply.timestampMs = System.currentTimeMillis();
        reply.status = "ok";
        reply.speaker = "Aria";
        reply.mode = "java_offline_test";
        reply.action = new AriaProtocolModels.AllowedAction();
        reply.action.type = AllowedActionType.NONE.name();
        if (req.mainHandItem().empty()) {
            reply.dialogue = "[离线测试模式] 你现在是空手，请先拿一件物品再问我。";
        } else {
            reply.dialogue = "[离线测试模式] 当前主手物品："
                    + req.mainHandItem().displayName()
                    + " (" + req.mainHandItem().itemId() + ") x" + req.mainHandItem().count();
        }
        return reply;
    }

    @Test
    void offlineTestModeHandlesItemAItemBAndEmptyHandWithSingleDisplayAndZeroHttp() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> new RecordingHandle(
                        req.requestId(), req.session(), CompletableFuture.completedFuture(buildOfflineReply(req))));
        RecordingUiCallback ui = new RecordingUiCallback();

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setUiCallback(ui);
        assertTrue(service.isNativeJavaMode());
        assertEquals(NativeRuntimeMode.JAVA_OFFLINE_TEST, service.getRuntimeMode());

        service.onSessionStarted(SESSION_ALPHA);
        assertEquals(ConnectionState.CONNECTED_FAKE, service.getConnectionState());
        assertEquals(List.of(SESSION_ALPHA.sessionId()), runtime.sessionTransitions);
        assertEquals(List.of(SESSION_ALPHA.sessionId()), ui.sessionChanges);
        assertTrue(ui.stateDetails.contains("纯 Java 离线测试模式（无外部后端）"));

        // 1. Hold Item A (minecraft:compass)
        gameBridge.heldItem.set(ITEM_COMPASS);
        ui.replyLatch = new CountDownLatch(1);
        String reqA = service.sendMessage("这个有什么用？", false);
        assertFalse(reqA.isBlank());
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertFalse(ui.pending.get());
        assertEquals(1, ui.replies.size());
        assertEquals(reqA, ui.replies.get(0).requestId);
        assertTrue(ui.replies.get(0).dialogue.contains("minecraft:compass"));
        assertTrue(ui.replies.get(0).dialogue.contains("指南针"));
        assertFalse(ui.replies.get(0).dialogue.contains("create:brass_hand"));

        // 2. Switch to Item B (create:brass_hand)
        gameBridge.heldItem.set(ITEM_BRASS_HAND);
        ui.replyLatch = new CountDownLatch(1);
        String reqB = service.sendMessage("这个有什么用？", false);
        assertNotEquals(reqA, reqB);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(2, ui.replies.size());
        assertTrue(ui.replies.get(1).dialogue.contains("create:brass_hand"));
        assertTrue(ui.replies.get(1).dialogue.contains("黄铜手部零件"));
        assertFalse(ui.replies.get(1).dialogue.contains("minecraft:compass"));

        // 3. Switch to empty hand
        gameBridge.heldItem.set(HeldItemSnapshot.emptyHand());
        ui.replyLatch = new CountDownLatch(1);
        String reqEmpty = service.sendMessage("这个有什么用？", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(3, ui.replies.size());
        assertTrue(ui.replies.get(2).dialogue.contains("空手"));

        assertEquals(3, gameBridge.mainHandCaptureCalls.get());
        assertEquals(0, gameBridge.snapshotCaptureCalls.get());
        assertEquals(ITEM_COMPASS, runtime.submittedRequests.get(0).mainHandItem());
        assertEquals(ITEM_BRASS_HAND, runtime.submittedRequests.get(1).mainHandItem());
        assertTrue(runtime.submittedRequests.get(2).mainHandItem().empty());
        assertEquals(ConnectionState.CONNECTED_FAKE, service.getConnectionState());

        // Calling probeHealthAsync in native mode never falls back to HTTP or OFFLINE.
        service.probeHealthAsync();
        assertEquals(ConnectionState.CONNECTED_FAKE, service.getConnectionState());
    }

    @Test
    void leaveWorldAndSessionSwitchDiscardInFlightCaptureAndLateRepliesWithoutCrossTalk() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> nextReplyFuture =
                new AtomicReference<>();
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> new RecordingHandle(req.requestId(), req.session(), nextReplyFuture.get()));
        RecordingUiCallback ui = new RecordingUiCallback();

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // Case A: Leave world while main-hand capture is still in flight -> never submits to nativeRuntime.
        CompletableFuture<MainHandCaptureResult> pendingCapture = new CompletableFuture<>();
        gameBridge.customCaptureFuture.set(pendingCapture);

        service.sendMessage("这个有什么用？", false);
        assertTrue(ui.pending.get());

        service.onSessionEnded();
        assertFalse(ui.pending.get());
        assertEquals(ConnectionState.DISCONNECTED, service.getConnectionState());
        assertEquals("NULL", runtime.sessionTransitions.get(runtime.sessionTransitions.size() - 1));
        assertEquals("NULL", ui.sessionChanges.get(ui.sessionChanges.size() - 1));

        // Capture completes late after world leave -> must be discarded before submitTurn.
        pendingCapture.complete(MainHandCaptureResult.of(ITEM_COMPASS, "minecraft:overworld", 100L));
        Thread.sleep(50L);
        assertTrue(runtime.submittedRequests.isEmpty(), "In-flight capture after world leave must never reach runtime");
        assertTrue(ui.replies.isEmpty());

        // Case B: Switch save (SESSION_ALPHA -> SESSION_BETA) while runtime turn is in flight.
        gameBridge.customCaptureFuture.set(null);
        gameBridge.liveSession.set(SESSION_ALPHA);
        gameBridge.heldItem.set(ITEM_COMPASS);
        service.onSessionStarted(SESSION_ALPHA);

        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> slowAlphaReply = new CompletableFuture<>();
        nextReplyFuture.set(slowAlphaReply);
        runtime.submitLatch = new CountDownLatch(1);
        String alphaReqId = service.sendMessage("这个有什么用？", false);
        assertTrue(runtime.submitLatch.await(5, TimeUnit.SECONDS));
        RecordingHandle alphaHandle = runtime.createdHandles.get(0);

        // Rotate session to Save B before Save A's reply returns.
        gameBridge.liveSession.set(SESSION_BETA);
        gameBridge.heldItem.set(ITEM_BRASS_HAND);
        service.onSessionStarted(SESSION_BETA);

        assertTrue(alphaHandle.isCancelled(), "Session switch must cancel prior save's NativeTurnHandle");
        assertEquals("session_rotated", alphaHandle.cancelReason());
        assertFalse(ui.pending.get());

        // Late reply from Save A arrives after switching to Save B -> MUST be discarded!
        AriaProtocolModels.CompanionReplyResponse lateAlpha = new AriaProtocolModels.CompanionReplyResponse();
        lateAlpha.requestId = alphaReqId;
        lateAlpha.sessionId = SESSION_ALPHA.sessionId();
        lateAlpha.saveId = SESSION_ALPHA.saveId();
        lateAlpha.playerUuid = SESSION_ALPHA.playerUuid();
        lateAlpha.status = "ok";
        lateAlpha.mode = "java_offline_test";
        lateAlpha.dialogue = "[离线测试模式] 来自旧存档A的迟到指南针回复";
        slowAlphaReply.complete(lateAlpha);
        Thread.sleep(50L);
        assertTrue(ui.replies.isEmpty(), "Late reply from Save A must never leak into Save B UI");

        // Fresh turn in Save B succeeds cleanly with Item B only.
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> betaFuture = new CompletableFuture<>();
        nextReplyFuture.set(betaFuture);
        runtime.submitLatch = new CountDownLatch(1);
        ui.replyLatch = new CountDownLatch(1);
        String betaReqId = service.sendMessage("这个有什么用？", false);
        assertTrue(runtime.submitLatch.await(5, TimeUnit.SECONDS));
        NativeTurnRequest betaReq = runtime.submittedRequests.get(1);
        assertEquals(SESSION_BETA, betaReq.session());
        assertEquals(ITEM_BRASS_HAND, betaReq.mainHandItem());

        betaFuture.complete(buildOfflineReply(betaReq));
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(1, ui.replies.size());
        assertEquals(betaReqId, ui.replies.get(0).requestId);
        assertEquals(SESSION_BETA.saveId(), ui.replies.get(0).saveId);
        assertTrue(ui.replies.get(0).dialogue.contains("create:brass_hand"));
        assertFalse(ui.replies.get(0).dialogue.contains("minecraft:compass"));

        // Case C: Switch save while main-hand capture is still in flight -> never submits stale capture.
        CompletableFuture<MainHandCaptureResult> staleAlphaCapture = new CompletableFuture<>();
        gameBridge.customCaptureFuture.set(staleAlphaCapture);
        gameBridge.liveSession.set(SESSION_ALPHA);
        service.onSessionStarted(SESSION_ALPHA);
        service.sendMessage("切档前的问题", false);
        assertTrue(ui.pending.get());

        gameBridge.liveSession.set(SESSION_BETA);
        service.onSessionStarted(SESSION_BETA);
        assertFalse(ui.pending.get());
        staleAlphaCapture.complete(MainHandCaptureResult.of(ITEM_COMPASS, "minecraft:overworld", 101L));
        Thread.sleep(50L);
        assertEquals(2, runtime.submittedRequests.size(), "Stale capture across save switch must never submit");
        assertEquals(1, ui.replies.size());
    }

    @Test
    void cancelActiveRequestAndSupersedingMessagePropagateToHandleAndDropLateReplies() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> futureRef =
                new AtomicReference<>(new CompletableFuture<>());
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> new RecordingHandle(req.requestId(), req.session(), futureRef.get()));
        RecordingUiCallback ui = new RecordingUiCallback();

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // 1. Explicit player cancel propagates to handle.cancel and runtime.cancel, and drops late reply.
        runtime.submitLatch = new CountDownLatch(1);
        String req1 = service.sendMessage("这个有什么用？", false);
        assertTrue(runtime.submitLatch.await(5, TimeUnit.SECONDS));
        RecordingHandle handle1 = runtime.createdHandles.get(0);

        assertTrue(service.cancelActiveRequest());
        assertFalse(ui.pending.get());
        assertTrue(handle1.isCancelled());
        assertEquals("player_cancelled", handle1.cancelReason());
        assertTrue(runtime.cancelledRequestIds.contains(req1 + ":player_cancelled"));

        // Force-complete cancelled turn's future -> UI must NOT receive reply or error.
        futureRef.get().complete(buildOfflineReply(runtime.submittedRequests.get(0)));
        Thread.sleep(50L);
        assertTrue(ui.replies.isEmpty());
        assertTrue(ui.errorCodes.isEmpty());

        // 2. Superseding message cancels previous handle and accepts only the newest reply once.
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future2 = new CompletableFuture<>();
        futureRef.set(future2);
        runtime.submitLatch = new CountDownLatch(1);
        String req2 = service.sendMessage("第一问", false);
        assertTrue(runtime.submitLatch.await(5, TimeUnit.SECONDS));
        RecordingHandle handle2 = runtime.createdHandles.get(1);

        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future3 = new CompletableFuture<>();
        futureRef.set(future3);
        runtime.submitLatch = new CountDownLatch(1);
        ui.replyLatch = new CountDownLatch(1);
        String req3 = service.sendMessage("第二问", false);
        assertTrue(runtime.submitLatch.await(5, TimeUnit.SECONDS));

        assertTrue(handle2.isCancelled());
        assertEquals("superseded_by_new_message", handle2.cancelReason());
        assertTrue(runtime.cancelledRequestIds.contains(req2 + ":superseded_by_new_message"));

        // Late reply for req2 arrives before req3 -> discarded.
        future2.complete(buildOfflineReply(runtime.submittedRequests.get(1)));
        Thread.sleep(30L);
        assertTrue(ui.replies.isEmpty());

        // Reply for req3 arrives -> delivered exactly once.
        future3.complete(buildOfflineReply(runtime.submittedRequests.get(2)));
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(1, ui.replies.size());
        assertEquals(req3, ui.replies.get(0).requestId);
    }

    @Test
    void ordinaryGameEventsAndDirectLocalCommandsTriggerZeroNativeRuntimeCalls() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> {
                    throw new AssertionError("Ordinary game events and direct local controls must never call runtime");
                });
        RecordingUiCallback ui = new RecordingUiCallback();

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // Enqueue multiple ordinary game events (pickup, death, dimension_change) and flush repeatedly.
        String[] eventTypes = {"pickup", "death", "dimension_change", "location_bookmark"};
        for (int i = 0; i < eventTypes.length; i++) {
            AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
            evt.eventId = "evt-" + i;
            evt.dedupKey = eventTypes[i] + ":" + i;
            evt.sessionId = SESSION_ALPHA.sessionId();
            evt.saveId = SESSION_ALPHA.saveId();
            evt.playerUuid = SESSION_ALPHA.playerUuid();
            evt.timestampMs = System.currentTimeMillis();
            evt.eventType = eventTypes[i];
            evt.summary = "Ordinary event " + eventTypes[i];
            service.enqueueEvent(evt);
        }
        for (int i = 0; i < 10; i++) {
            service.flushEventsAsync();
        }
        Thread.sleep(50L);

        assertTrue(runtime.submittedRequests.isEmpty(), "Ordinary game events must trigger 0 runtime calls");
        assertTrue(ui.replies.isEmpty());
        assertTrue(ui.errorCodes.isEmpty());
        assertEquals(ConnectionState.CONNECTED_FAKE, service.getConnectionState());

        // Direct local controls work immediately with zero runtime inference calls.
        assertTrue(service.issueLocalControl(AllowedActionType.FOLLOW));
        assertTrue(service.issueLocalControl(AllowedActionType.STAY));
        ui.replyLatch = new CountDownLatch(1);
        String directReqId = service.sendMessage("跟我来", false);
        assertFalse(directReqId.isBlank());
        assertTrue(ui.replyLatch.await(2, TimeUnit.SECONDS));

        assertTrue(runtime.submittedRequests.isEmpty(), "Direct local commands must trigger 0 runtime calls");
        assertEquals(
                List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY, AllowedActionType.FOLLOW),
                gameBridge.appliedActions);
        assertEquals("好，我跟着你。", ui.replies.get(0).dialogue);
    }

    @Test
    void javaLiveModeFailClosedSurfacesClearErrorAndNeverFabricatesReply() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        AtomicReference<Throwable> failureToThrow = new AtomicReference<>(
                new NativeTurnException(
                        "live_provider_not_configured",
                        "当前为正式模式，云端模型接口尚未在 J1 接入，不会伪造答复。如需离线联调请显式启用 java_offline_test 模式。",
                        false));
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_LIVE,
                req -> new RecordingHandle(
                        req.requestId(), req.session(), CompletableFuture.failedFuture(failureToThrow.get())));
        RecordingUiCallback ui = new RecordingUiCallback();

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setUiCallback(ui);
        assertEquals(NativeRuntimeMode.JAVA_LIVE, service.getRuntimeMode());

        service.onSessionStarted(SESSION_ALPHA);
        assertEquals(ConnectionState.DEGRADED, service.getConnectionState());
        assertTrue(ui.stateDetails.contains("纯 Java 正式模式（J2 接入云端模型）"));

        // 1. JAVA_LIVE fail-closed error: no fabricated reply, pending cleared, clear errorCode + Chinese message.
        ui.errorLatch = new CountDownLatch(1);
        String reqId = service.sendMessage("这个有什么用？", false);
        assertFalse(reqId.isBlank());
        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS));

        assertTrue(ui.replies.isEmpty(), "JAVA_LIVE must NEVER fabricate a reply");
        assertFalse(ui.pending.get());
        assertEquals(List.of("live_provider_not_configured"), ui.errorCodes);
        assertTrue(ui.errorMessages.get(0).contains("正式模式"));
        assertTrue(ui.errorMessages.get(0).contains("不会伪造"));
        assertEquals(ConnectionState.DEGRADED, service.getConnectionState());

        // 2. Timeout error also clears pending cleanly and notifies UI.
        failureToThrow.set(new NativeTurnException("timeout", "模型响应超时，请稍后再试。", true));
        ui.errorLatch = new CountDownLatch(1);
        service.sendMessage("再试一次", false);
        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS));
        assertEquals(2, ui.errorCodes.size());
        assertEquals("timeout", ui.errorCodes.get(1));
        assertFalse(ui.pending.get());
        assertTrue(ui.replies.isEmpty());

        // 3. Native constructor rejects LEGACY_PYTHON_HTTP runtime.
        NativeTurnRuntimePort invalidRuntime = new RecordingNativeRuntime(
                NativeRuntimeMode.LEGACY_PYTHON_HTTP, req -> null);
        assertThrows(IllegalArgumentException.class, () -> new AriaBridgeService(invalidRuntime));
    }

    @Test
    void sanitizesMalformedActionsInNativeReplyWorksWithDialogueViewStateAndShutsDownRuntime() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> {
                    AriaProtocolModels.CompanionReplyResponse reply = buildOfflineReply(req);
                    reply.action.type = "RUN_COMMAND";
                    reply.action.reason = "untrusted_model_output";
                    return new RecordingHandle(req.requestId(), req.session(), CompletableFuture.completedFuture(reply));
                });

        ConcurrentLinkedQueue<Runnable> clientThreadTasks = new ConcurrentLinkedQueue<>();
        DialogueViewState viewState = new DialogueViewState();
        service = new AriaBridgeService(runtime, gameBridge, clientThreadTasks::add);
        service.setUiCallback(viewState);
        service.onSessionStarted(SESSION_ALPHA);
        drainTasks(clientThreadTasks);

        assertFalse(viewState.isOffline());
        assertEquals(ConnectionState.CONNECTED_FAKE, viewState.getConnectionState());

        runtime.submitLatch = new CountDownLatch(1);
        viewState.setDraftInput("这个有什么用？");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(service, false));
        assertTrue(runtime.submitLatch.await(5, TimeUnit.SECONDS));

        // Drain simulated client-thread UI callbacks until the reply settles.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (viewState.isPending() && System.nanoTime() < deadline) {
            drainTasks(clientThreadTasks);
            Thread.sleep(5L);
        }
        drainTasks(clientThreadTasks);

        assertFalse(viewState.isPending());
        assertEquals(2, viewState.getHistoryCount(), "Expected 1 player message + 1 single Aria reply");
        assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
        assertEquals(DialogueViewState.EntryRole.ARIA, viewState.getEntries().get(1).role());
        assertTrue(viewState.getEntries().get(1).text().contains("minecraft:compass"));
        assertTrue(gameBridge.appliedActions.isEmpty(), "Malformed RUN_COMMAND must never execute in native mode");

        service.shutdown();
        assertEquals(1, runtime.shutdownCalls.get());
        service = null;
    }

    @Test
    void lifecycleTimeoutBoundsIndefinitelyHangingMainHandCaptureAndRestoresDraft() throws Exception {
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge();
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> new RecordingHandle(req.requestId(), req.session(), CompletableFuture.completedFuture(buildOfflineReply(req))));
        runtime.timeoutMs = 120L;

        DialogueViewState viewState = new DialogueViewState();
        RecordingUiCallback spyUi = new RecordingUiCallback();
        DialogueUiCallback combined = new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                viewState.onReplyReceived(reply);
                spyUi.onReplyReceived(reply);
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                viewState.onError(requestId, errorCode, userMessage);
                spyUi.onError(requestId, errorCode, userMessage);
            }

            @Override
            public void onPendingChanged(boolean isPending, String activeRequestId) {
                viewState.onPendingChanged(isPending, activeRequestId);
                spyUi.onPendingChanged(isPending, activeRequestId);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                viewState.onConnectionStateChanged(state, detail);
                spyUi.onConnectionStateChanged(state, detail);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                viewState.onOverheadBubble(speaker, bubbleText, durationMs);
                spyUi.onOverheadBubble(speaker, bubbleText, durationMs);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                viewState.onSessionChanged(newSession);
                spyUi.onSessionChanged(newSession);
            }
        };

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setUiCallback(combined);
        service.onSessionStarted(SESSION_ALPHA);

        // 1. Indefinitely hanging captureMainHandAsync must time out within lifecycle budget.
        CompletableFuture<MainHandCaptureResult> hangingCapture = new CompletableFuture<>();
        gameBridge.customCaptureFuture.set(hangingCapture);
        viewState.setDraftInput("这个有什么用？");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(service, false));
        assertTrue(viewState.isPending());

        assertTrue(spyUi.errorLatch.await(3, TimeUnit.SECONDS), "Hanging capture must time out");
        assertEquals(List.of("timeout"), spyUi.errorCodes);
        assertFalse(viewState.isPending(), "Pending must clear after lifecycle timeout");
        assertTrue(hangingCapture.isCancelled(), "Hanging capture future should be cancelled on timeout");
        assertEquals("这个有什么用？", viewState.getDraftInput(), "Transient timeout must restore unsent draft");

        // Late capture completion after timeout MUST NOT dispatch to nativeRuntime.
        hangingCapture.complete(MainHandCaptureResult.of(ITEM_COMPASS, "minecraft:overworld", 100L));
        Thread.sleep(60L);
        assertTrue(runtime.submittedRequests.isEmpty(), "Timed-out capture must never dispatch to runtime");
        assertTrue(spyUi.replies.isEmpty());

        // 2. Next normal request succeeds cleanly after timeout recovery.
        gameBridge.customCaptureFuture.set(null);
        spyUi.replyLatch = new CountDownLatch(1);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(service, false));
        assertTrue(spyUi.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(1, spyUi.replies.size());
        assertFalse(viewState.isPending());
    }

    @Test
    void turnEvidenceProviderRunsOffCaptureThreadAndDegradesSafelyOnFailure() throws Exception {
        AtomicReference<String> captureThreadName = new AtomicReference<>("");
        AtomicReference<String> resolveThreadName = new AtomicReference<>("");
        ControllableMainHandBridge gameBridge = new ControllableMainHandBridge() {
            @Override
            public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
                captureThreadName.set("server-main-thread-sim");
                MainHandCaptureResult mh = new MainHandCaptureResult(
                        MainHandState.PRESENT, ITEM_COMPASS, "minecraft:overworld", 1_000L, List.of());
                return CompletableFuture.completedFuture(TurnGameContextCapture.fromMainHand(mh));
            }
        };
        RecordingNativeRuntime runtime = new RecordingNativeRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                req -> new RecordingHandle(req.requestId(), req.session(), CompletableFuture.completedFuture(buildOfflineReply(req))));
        RecordingUiCallback spyUi = new RecordingUiCallback();

        service = new AriaBridgeService(runtime, gameBridge, Runnable::run);
        service.setTurnEvidenceProvider((session, msg, ctx) -> {
            resolveThreadName.set(Thread.currentThread().getName());
            return new KnowledgeEvidenceBundle(
                    "ITEM_INSPECT",
                    "minecraft:compass",
                    DataFreshness.verifiedCurrent(1_000L, "test_knowledge"),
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
                    List.of());
        });
        service.setUiCallback(spyUi);
        service.onSessionStarted(SESSION_ALPHA);

        spyUi.replyLatch = new CountDownLatch(1);
        service.sendMessage("这个有什么用？", false);
        assertTrue(spyUi.replyLatch.await(3, TimeUnit.SECONDS));

        assertNotEquals(captureThreadName.get(), resolveThreadName.get());
        assertTrue(resolveThreadName.get().contains("aria-bridge"), "Expected worker thread, got: " + resolveThreadName.get());
        assertEquals(1, runtime.submittedRequests.size());
        assertNotNull(runtime.submittedRequests.get(0).knowledgeEvidence());
        assertEquals("minecraft:compass", runtime.submittedRequests.get(0).knowledgeEvidence().resolvedSubjectId());

        // Provider exception must fail open to base request rather than aborting turn.
        service.setTurnEvidenceProvider((s, m, c) -> {
            throw new IllegalStateException("simulated knowledge error");
        });
        spyUi.replyLatch = new CountDownLatch(1);
        service.sendMessage("再次询问", false);
        assertTrue(spyUi.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(2, runtime.submittedRequests.size());
        assertNull(runtime.submittedRequests.get(1).knowledgeEvidence());
    }

    private static void drainTasks(ConcurrentLinkedQueue<Runnable> queue) {
        Runnable task;
        while ((task = queue.poll()) != null) {
            task.run();
        }
    }
}
