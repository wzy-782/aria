package com.aria.companion.client.dialogue;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * End-to-end JUnit tests wiring real {@link DialogueViewState} + {@link AriaBridgeService}
 * (both async manually-drained server queue and synchronous server execution) to verify
 * honest UI feedback, zero premature/optimistic confirmation, chronological ordering,
 * active character speaker propagation, and stale-session silence.
 */
class DialogueViewStateHonestFeedbackTest {

    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-dvs-alpha", "save-dvs-alpha", "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_BETA = new SessionContext(
            "sess-dvs-beta", "save-dvs-beta", "11111111-2222-3333-4444-555555555555");

    private static final class ControllableGameBridge implements GameThreadBridge {
        final Queue<Runnable> serverQueue = new ConcurrentLinkedQueue<>();
        final AtomicBoolean syncMode = new AtomicBoolean(false);
        final AtomicReference<ApplyOutcome> outcome = new AtomicReference<>(ApplyOutcome.APPLIED);
        final AtomicReference<PlanningCompanionId> character = new AtomicReference<>(PlanningCompanionId.EMBER);
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(SESSION_ALPHA);

        int drain() {
            int count = 0;
            Runnable task;
            while ((task = serverQueue.poll()) != null) {
                task.run();
                count++;
            }
            return count;
        }

        @Override
        public void runOnServerThread(Runnable task) {
            if (syncMode.get()) {
                task.run();
            } else {
                serverQueue.add(task);
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            return outcome.get();
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return session != null && session.equals(liveSession.get());
        }

        @Override
        public PlanningCompanionId activeCompanion(SessionContext session) {
            return character.get();
        }
    }

    private static NativeTurnRuntimePort unusedRuntime() {
        return new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                throw new AssertionError("Direct local movement must never submit a model turn");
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
    void asyncTypedCommandAndButtonWaitForServerOutcomeThenDeliverSingleEmberConfirmation() {
        AtomicLong clock = new AtomicLong(50_000L);
        OverheadBubbleState bubbleState = new OverheadBubbleState(clock::get);
        DialogueViewState viewState = new DialogueViewState(bubbleState, 80, clock::get);
        ControllableGameBridge gameBridge = new ControllableGameBridge();
        gameBridge.syncMode.set(false);
        gameBridge.outcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        gameBridge.character.set(PlanningCompanionId.EMBER);

        AriaBridgeService bridge = new AriaBridgeService(unusedRuntime(), gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(viewState);
            bridge.onSessionStarted(SESSION_ALPHA);

            // 1. Typed "跟我来" via submitDraft
            viewState.setDraftInput("跟我来");
            assertEquals(
                    DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                    viewState.submitDraft(bridge, false));
            assertEquals("", viewState.getDraftInput());

            // Before server outcome arrives: ONLY player echo, NO ARIA entry, NO bubble!
            assertEquals(1, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
            assertEquals("跟我来", viewState.getEntries().get(0).text());
            assertTrue(bubbleState.getActiveBubble().isEmpty(), "Must not show optimistic overhead bubble before server outcome");

            // Drain server queue -> EXACTLY ONE Ember confirmation in chronological [PLAYER, ARIA] order.
            assertEquals(1, gameBridge.drain());
            assertEquals(2, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
            assertEquals(DialogueViewState.EntryRole.ARIA, viewState.getEntries().get(1).role());
            assertEquals("Ember", viewState.getEntries().get(1).speaker());
            assertEquals("好，我跟着你。", viewState.getEntries().get(1).text());
            assertEquals("", viewState.getStatusNotice());
            assertTrue(bubbleState.getActiveBubble().isPresent());
            assertEquals("Ember", bubbleState.getActiveBubble().get().speaker());
            assertEquals("好，我跟着你。", bubbleState.getActiveBubble().get().text());

            // 2. Stay button via issueLocalControl
            bubbleState.clear();
            assertTrue(viewState.issueLocalControl(bridge, AllowedActionType.STAY));
            assertEquals(2, viewState.getEntries().size(), "Button must add 0 entries before server outcome");
            assertTrue(bubbleState.getActiveBubble().isEmpty(), "Button must show 0 bubbles before server outcome");

            assertEquals(1, gameBridge.drain());
            assertEquals(3, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.ARIA, viewState.getEntries().get(2).role());
            assertEquals("Ember", viewState.getEntries().get(2).speaker());
            assertEquals("行，我先在这儿等你。", viewState.getEntries().get(2).text());
            assertTrue(bubbleState.getActiveBubble().isPresent());
            assertEquals("Ember", bubbleState.getActiveBubble().get().speaker());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void failedUnavailableDeliversHonestErrorWithZeroBubbleAndPreservesStatusNoticeBothAsyncAndSync() {
        for (boolean syncExecution : new boolean[] {false, true}) {
            AtomicLong clock = new AtomicLong(60_000L);
            OverheadBubbleState bubbleState = new OverheadBubbleState(clock::get);
            DialogueViewState viewState = new DialogueViewState(bubbleState, 80, clock::get);
            ControllableGameBridge gameBridge = new ControllableGameBridge();
            gameBridge.syncMode.set(syncExecution);
            gameBridge.outcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
            gameBridge.character.set(PlanningCompanionId.EMBER);

            AriaBridgeService bridge = new AriaBridgeService(unusedRuntime(), gameBridge, Runnable::run);
            try {
                bridge.setUiCallback(viewState);
                bridge.onSessionStarted(SESSION_ALPHA);

                // Typed "跟我来"
                viewState.setDraftInput("跟我来");
                assertEquals(
                        DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                        viewState.submitDraft(bridge, false));
                if (!syncExecution) {
                    assertEquals(1, viewState.getEntries().size());
                    assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
                    assertTrue(bubbleState.getActiveBubble().isEmpty());
                    assertEquals(1, gameBridge.drain());
                }

                // Chronological [PLAYER, ERROR], 0 ARIA success text, 0 bubble, statusNotice preserved!
                assertEquals(2, viewState.getEntries().size(), "sync=" + syncExecution);
                assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
                assertEquals(DialogueViewState.EntryRole.ERROR, viewState.getEntries().get(1).role());
                String errText = viewState.getEntries().get(1).text();
                assertTrue(errText.contains("Ember"), "Error must name active character: " + errText);
                assertTrue(errText.contains("/aria summon"), "Error must explain summon: " + errText);
                assertFalse(errText.contains("好，我跟着你。"), "Must never contain false success text");
                assertEquals(errText, viewState.getStatusNotice(), "statusNotice must be preserved (sync=" + syncExecution + ")");
                assertTrue(bubbleState.getActiveBubble().isEmpty(), "Must show 0 overhead bubble when absent");

                // Follow/Stay button
                assertTrue(viewState.issueLocalControl(bridge, AllowedActionType.STAY));
                if (!syncExecution) {
                    assertEquals(1, gameBridge.drain());
                }
                assertEquals(3, viewState.getEntries().size());
                assertEquals(DialogueViewState.EntryRole.ERROR, viewState.getEntries().get(2).role());
                assertTrue(viewState.getEntries().get(2).text().contains("Ember"));
                assertFalse(viewState.getEntries().get(2).text().contains("行，我先在这儿等你。"));
                assertEquals(viewState.getEntries().get(2).text(), viewState.getStatusNotice());
                assertTrue(bubbleState.getActiveBubble().isEmpty());
            } finally {
                bridge.shutdown();
            }
        }
    }

    @Test
    void staleSessionSwitchDeliversZeroEntriesOrBubblesToNewSession() {
        AtomicLong clock = new AtomicLong(70_000L);
        OverheadBubbleState bubbleState = new OverheadBubbleState(clock::get);
        DialogueViewState viewState = new DialogueViewState(bubbleState, 80, clock::get);
        ControllableGameBridge gameBridge = new ControllableGameBridge();
        gameBridge.syncMode.set(false);
        gameBridge.outcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        gameBridge.character.set(PlanningCompanionId.LYRA);

        AriaBridgeService bridge = new AriaBridgeService(unusedRuntime(), gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(viewState);
            bridge.onSessionStarted(SESSION_ALPHA);

            viewState.setDraftInput("跟我来");
            assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, viewState.submitDraft(bridge, false));
            assertTrue(viewState.issueLocalControl(bridge, AllowedActionType.STAY));
            assertEquals(2, gameBridge.serverQueue.size());

            // Switch to SESSION_BETA before server tasks execute.
            gameBridge.liveSession.set(SESSION_BETA);
            bridge.onSessionStarted(SESSION_BETA);
            assertTrue(viewState.getEntries().isEmpty());
            assertTrue(bubbleState.getActiveBubble().isEmpty());

            // Drain stale tasks from SESSION_ALPHA -> 0 entries, 0 bubbles, empty statusNotice in SESSION_BETA.
            assertEquals(2, gameBridge.drain());
            assertTrue(viewState.getEntries().isEmpty(), "New session must receive 0 entries from stale local commands");
            assertTrue(bubbleState.getActiveBubble().isEmpty(), "New session must receive 0 bubbles from stale local commands");
            assertEquals("", viewState.getStatusNotice());
        } finally {
            bridge.shutdown();
        }
    }

    private static final class ControllablePendingNativeRuntime implements NativeTurnRuntimePort {
        final AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> lastFuture =
                new AtomicReference<>();
        final AtomicReference<CountDownLatch> submittedLatch = new AtomicReference<>(new CountDownLatch(1));

        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> awaitSubmittedFuture() throws InterruptedException {
            assertTrue(submittedLatch.get().await(5, TimeUnit.SECONDS), "Timed out waiting for submitTurn");
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> f = lastFuture.get();
            assertNotNull(f);
            return f;
        }

        @Override
        public NativeRuntimeMode mode() {
            return NativeRuntimeMode.JAVA_LIVE;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future = new CompletableFuture<>();
            lastFuture.set(future);
            submittedLatch.get().countDown();
            return new NativeTurnHandle() {
                private final AtomicBoolean cancelled = new AtomicBoolean(false);

                @Override
                public String requestId() {
                    return request.requestId();
                }

                @Override
                public SessionContext session() {
                    return request.session();
                }

                @Override
                public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
                    return future;
                }

                @Override
                public boolean cancel(String reason) {
                    cancelled.set(true);
                    return future.cancel(true);
                }

                @Override
                public boolean isCancelled() {
                    return cancelled.get();
                }
            };
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> f = lastFuture.get();
            return f != null && f.cancel(true);
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {}

        @Override
        public void shutdown() {}
    }

    private static AriaProtocolModels.CompanionReplyResponse buildReply(
            SessionContext session,
            String requestId,
            String speaker,
            String dialogue,
            String mode,
            String actionId) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = requestId;
        reply.sessionId = session.sessionId();
        reply.saveId = session.saveId();
        reply.playerUuid = session.playerUuid();
        reply.timestampMs = 1_765_800_000_000L;
        reply.status = "ok";
        reply.speaker = speaker;
        reply.dialogue = dialogue;
        reply.overheadBubble = dialogue;
        reply.mode = mode;
        if (actionId != null) {
            reply.action = new AriaProtocolModels.AllowedAction();
            reply.action.actionId = actionId;
            reply.action.type = AllowedActionType.STAY.name();
            reply.action.requiresExplicitIntent = true;
            reply.action.reason = "test";
        }
        return reply;
    }

    @Test
    void pendingQuestionPreservedWhenFollowButtonAppliedThenAiReplyCompletesPending() throws Exception {
        AtomicLong clock = new AtomicLong(80_000L);
        OverheadBubbleState bubbleState = new OverheadBubbleState(clock::get);
        DialogueViewState viewState = new DialogueViewState(bubbleState, 80, clock::get);
        ControllableGameBridge gameBridge = new ControllableGameBridge();
        gameBridge.syncMode.set(false);
        gameBridge.outcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        gameBridge.character.set(PlanningCompanionId.EMBER);
        ControllablePendingNativeRuntime pendingRuntime = new ControllablePendingNativeRuntime();

        AriaBridgeService bridge = new AriaBridgeService(pendingRuntime, gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(viewState);
            bridge.onSessionStarted(SESSION_ALPHA);
            viewState.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ready");

            // 1. Send AI question -> pending state active.
            viewState.setDraftInput("这附近有矿吗？");
            assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(bridge, false));
            assertTrue(viewState.isPending());
            String pendingReqId = viewState.getActiveRequestId();
            assertNotNull(pendingReqId);
            assertFalse(pendingReqId.isBlank());
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> aiFuture =
                    pendingRuntime.awaitSubmittedFuture();

            // 2. Click Follow button while AI question is still pending.
            assertTrue(viewState.issueLocalControl(bridge, AllowedActionType.FOLLOW));
            assertEquals(1, viewState.getEntries().size(), "0 local confirmation before server queue drains");
            assertTrue(bubbleState.getActiveBubble().isEmpty());

            // 3. Drain server queue -> EXACTLY ONE Ember confirmation; pending question remains intact!
            assertEquals(1, gameBridge.drain());
            assertEquals(2, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
            assertEquals("这附近有矿吗？", viewState.getEntries().get(0).text());
            assertEquals(DialogueViewState.EntryRole.ARIA, viewState.getEntries().get(1).role());
            assertEquals("Ember", viewState.getEntries().get(1).speaker());
            assertEquals("好，我跟着你。", viewState.getEntries().get(1).text());
            assertTrue(viewState.isPending(), "Local FOLLOW confirmation must NOT clear pending AI question");
            assertEquals(pendingReqId, viewState.getActiveRequestId(), "Active pending requestId must remain unchanged");
            assertTrue(bubbleState.getActiveBubble().isPresent());
            assertEquals("Ember", bubbleState.getActiveBubble().get().speaker());

            // 4. Complete pending AI future -> AI reply accepted and ends pending state cleanly.
            CountDownLatch aiDoneLatch = new CountDownLatch(1);
            viewState.setChangeListener(() -> {
                if (!viewState.isPending() && viewState.getEntries().size() >= 3) {
                    aiDoneLatch.countDown();
                }
            });
            aiFuture.complete(buildReply(
                    SESSION_ALPHA, pendingReqId, "Ember", "前面洞穴里有铁矿。", "java_live", null));
            assertTrue(aiDoneLatch.await(5, TimeUnit.SECONDS), "Timed out waiting for AI reply delivery");
            assertFalse(viewState.isPending(), "AI reply must end pending state");
            assertNull(viewState.getActiveRequestId());
            assertEquals(3, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.ARIA, viewState.getEntries().get(2).role());
            assertEquals("Ember", viewState.getEntries().get(2).speaker());
            assertEquals("前面洞穴里有铁矿。", viewState.getEntries().get(2).text());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void pendingQuestionPreservedWhenTypedFollowFailsUnavailableThenAiReplyCompletesPending() throws Exception {
        AtomicLong clock = new AtomicLong(90_000L);
        OverheadBubbleState bubbleState = new OverheadBubbleState(clock::get);
        DialogueViewState viewState = new DialogueViewState(bubbleState, 80, clock::get);
        ControllableGameBridge gameBridge = new ControllableGameBridge();
        gameBridge.syncMode.set(false);
        gameBridge.outcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        gameBridge.character.set(PlanningCompanionId.EMBER);
        ControllablePendingNativeRuntime pendingRuntime = new ControllablePendingNativeRuntime();

        AriaBridgeService bridge = new AriaBridgeService(pendingRuntime, gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(viewState);
            bridge.onSessionStarted(SESSION_ALPHA);
            viewState.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ready");

            // 1. Send AI question -> pending.
            viewState.setDraftInput("这里安全吗？");
            assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(bridge, false));
            assertTrue(viewState.isPending());
            String pendingReqId = viewState.getActiveRequestId();
            assertNotNull(pendingReqId);
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> aiFuture =
                    pendingRuntime.awaitSubmittedFuture();

            // 2. Type "跟我来" via submitDraft while question is pending.
            viewState.setDraftInput("跟我来");
            assertEquals(
                    DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                    viewState.submitDraft(bridge, false));
            assertEquals("", viewState.getDraftInput());

            // 3. Drain server queue (FAILED_UNAVAILABLE) -> [PLAYER question, PLAYER "跟我来", ERROR absent].
            assertEquals(1, gameBridge.drain());
            assertEquals(3, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(0).role());
            assertEquals("这里安全吗？", viewState.getEntries().get(0).text());
            assertEquals(DialogueViewState.EntryRole.PLAYER, viewState.getEntries().get(1).role());
            assertEquals("跟我来", viewState.getEntries().get(1).text());
            assertEquals(DialogueViewState.EntryRole.ERROR, viewState.getEntries().get(2).role());
            assertTrue(viewState.getEntries().get(2).text().contains("Ember"));
            assertTrue(viewState.getEntries().get(2).text().contains("/aria summon"));
            assertTrue(viewState.isPending(), "companion_absent error must NOT clear pending AI question");
            assertEquals(pendingReqId, viewState.getActiveRequestId());
            assertEquals("", viewState.getDraftInput(), "companion_absent must NOT restore pending question into draftInput");
            assertTrue(bubbleState.getActiveBubble().isEmpty(), "companion_absent must show 0 bubble");

            // 4. Complete pending AI future -> accepted and ends pending cleanly.
            CountDownLatch aiDoneLatch = new CountDownLatch(1);
            viewState.setChangeListener(() -> {
                if (!viewState.isPending() && viewState.getEntries().size() >= 4) {
                    aiDoneLatch.countDown();
                }
            });
            aiFuture.complete(buildReply(
                    SESSION_ALPHA, pendingReqId, "Ember", "周围暂时没有威胁。", "java_live", null));
            assertTrue(aiDoneLatch.await(5, TimeUnit.SECONDS), "Timed out waiting for AI reply delivery");
            assertFalse(viewState.isPending());
            assertNull(viewState.getActiveRequestId());
            assertEquals(4, viewState.getEntries().size());
            assertEquals(DialogueViewState.EntryRole.ARIA, viewState.getEntries().get(3).role());
            assertEquals("周围暂时没有威胁。", viewState.getEntries().get(3).text());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void legacyOfflineFallbackLocalPassesWhilePendingWhileCancelledAndOldSessionResultsRemainDropped() {
        AtomicLong clock = new AtomicLong(100_000L);
        OverheadBubbleState bubbleState = new OverheadBubbleState(clock::get);
        DialogueViewState viewState = new DialogueViewState(bubbleState, 80, clock::get);
        ControllableGameBridge gameBridge = new ControllableGameBridge();
        ControllablePendingNativeRuntime pendingRuntime = new ControllablePendingNativeRuntime();

        AriaBridgeService bridge = new AriaBridgeService(pendingRuntime, gameBridge, Runnable::run);
        try {
            bridge.setUiCallback(viewState);
            bridge.onSessionStarted(SESSION_ALPHA);
            viewState.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ready");

            // Cancel a first request so its ID is recorded in cancelledRequestIds.
            viewState.setDraftInput("第一个被取消的问题");
            assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(bridge, false));
            String cancelledReqId = viewState.getActiveRequestId();
            assertTrue(viewState.cancelActiveRequest(bridge));

            // Start a second pending AI question.
            viewState.setDraftInput("第二个进行中的问题");
            assertEquals(DialogueViewState.SubmitOutcome.SENT, viewState.submitDraft(bridge, false));
            String liveReqId = viewState.getActiveRequestId();
            assertTrue(viewState.isPending());
            int countBefore = viewState.getEntries().size();

            // 1. Legacy offline_fallback local-control replies (via local- reqId OR act-local- actionId) pass while pending.
            AriaProtocolModels.CompanionReplyResponse legacyLocalByReqId = buildReply(
                    SESSION_ALPHA, "local-legacy-1", "Ember", "好，我跟着你。", "offline_fallback", null);
            viewState.onReplyReceived(legacyLocalByReqId);
            assertEquals(countBefore + 1, viewState.getEntries().size());
            // Re-delivering identical requestId must be deduplicated.
            viewState.onReplyReceived(legacyLocalByReqId);
            assertEquals(countBefore + 1, viewState.getEntries().size());
            assertTrue(viewState.isPending(), "Legacy local-control reply must keep pending question intact");
            assertEquals(liveReqId, viewState.getActiveRequestId());
            assertEquals(ConnectionState.CONNECTED_LIVE, viewState.getConnectionState(),
                    "Local-control reply must not mutate connection mode badge");

            AriaProtocolModels.CompanionReplyResponse legacyLocalByActionId = buildReply(
                    SESSION_ALPHA, "req-typed-legacy-2", "Ember", "行，我先在这儿等你。", "offline_fallback", "act-local-2");
            viewState.onReplyReceived(legacyLocalByActionId);
            assertEquals(countBefore + 2, viewState.getEntries().size());
            assertTrue(viewState.isPending());
            assertEquals(liveReqId, viewState.getActiveRequestId());

            int countAfterLocal = viewState.getEntries().size();

            // 2. Cancelled request (even offline_fallback without local markers, OR companion_absent with cancelled ID) is DROPPED.
            viewState.onReplyReceived(buildReply(
                    SESSION_ALPHA, cancelledReqId, "Aria", "延迟的旧回复", "offline_fallback", null));
            viewState.onReplyReceived(buildReply(
                    SESSION_ALPHA, "req-unrelated-fallback", "Aria", "非本地离线回复", "offline_fallback", "act-other-9"));
            viewState.onError(cancelledReqId, "companion_absent", "已取消请求的错误");
            assertEquals(countAfterLocal, viewState.getEntries().size(),
                    "Cancelled and non-local mismatched replies/errors must stay dropped");
            assertTrue(viewState.isPending());
            assertEquals(liveReqId, viewState.getActiveRequestId());

            // 3. Other-session local reply is DROPPED.
            viewState.onReplyReceived(buildReply(
                    SESSION_BETA, "local-other-session", "Lyra", "好，我跟着你。", "local_command", "act-local-9"));
            assertEquals(countAfterLocal, viewState.getEntries().size(),
                    "Reply from another session must be dropped");

            // 4. Ended session drops AI reply, local reply, AND companion_absent error.
            viewState.onSessionChanged(null);
            assertTrue(viewState.getEntries().isEmpty());
            viewState.onReplyReceived(buildReply(
                    SESSION_ALPHA, liveReqId, "Ember", "晚到的 AI 回复", "java_live", null));
            viewState.onReplyReceived(buildReply(
                    SESSION_ALPHA, "local-after-end", "Ember", "好，我跟着你。", "local_command", "act-local-10"));
            viewState.onError("local-err-after-end", "companion_absent", "结束后迟到的缺席提示");
            assertTrue(viewState.getEntries().isEmpty(),
                    "Ended session must drop AI replies, local replies, and companion_absent errors");
        } finally {
            bridge.shutdown();
        }
    }
}
