package com.aria.companion.client.dialogue;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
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
}
