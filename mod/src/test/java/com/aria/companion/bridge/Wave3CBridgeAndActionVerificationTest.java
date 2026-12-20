package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Wave 3C verification for native reply action application gating ({@code LOOK_AT_PLAYER},
 * {@code FOLLOW}, {@code STAY}), delivery-before-{@code onReplyReceived} ordering,
 * and {@link NativeTurnRequest#MAX_NEARBY_ENTITIES_IN_VIEW} / location context pass-through.
 */
class Wave3CBridgeAndActionVerificationTest {
    private static final SessionContext SESSION =
            new SessionContext("sess-w3c-bridge", "save-w3c-bridge", "player-w3c-bridge");

    private final List<AriaBridgeService> services = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (AriaBridgeService service : services) {
            try {
                service.shutdown();
            } catch (Exception ignored) {
                // Best-effort test cleanup.
            }
        }
        services.clear();
    }

    @Test
    void nativeReplyLookAtPlayerFollowAndStayActionAppliedVerifiedGating() throws Exception {
        RecordingActionBridge bridge = new RecordingActionBridge();
        AtomicReference<String> nextStatus = new AtomicReference<>("ok");
        AtomicReference<String> nextActionType = new AtomicReference<>("LOOK_AT_PLAYER");

        NativeTurnRuntimePort stubRuntime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest req) {
                AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
                reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
                reply.requestId = req.requestId();
                reply.sessionId = req.session().sessionId();
                reply.saveId = req.session().saveId();
                reply.playerUuid = req.session().playerUuid();
                reply.status = nextStatus.get();
                reply.mode = "java_live";
                reply.dialogue = "我看一眼。";
                reply.action = new AriaProtocolModels.AllowedAction();
                reply.action.type = nextActionType.get();
                reply.action.reason = "native_reply";
                return new SimpleHandle(req.requestId(), req.session(), CompletableFuture.completedFuture(reply));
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

        List<AriaProtocolModels.CompanionReplyResponse> deliveredReplies = new CopyOnWriteArrayList<>();
        AtomicInteger applyCallsObservedBeforeReply = new AtomicInteger(-1);
        AtomicReference<CountDownLatch> replyLatch = new AtomicReference<>(new CountDownLatch(1));

        DialogueUiCallback ui = new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                applyCallsObservedBeforeReply.set(bridge.appliedActions.size());
                deliveredReplies.add(reply);
                replyLatch.get().countDown();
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
        };

        AriaBridgeService service = new AriaBridgeService(stubRuntime, bridge, Runnable::run);
        services.add(service);
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION);

        // 1. Authorized LOOK_AT_PLAYER when turn.directLocalAction == null + ApplyOutcome.APPLIED -> verified before callback
        nextStatus.set("ok");
        nextActionType.set("LOOK_AT_PLAYER");
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        replyLatch.set(new CountDownLatch(1));
        service.sendMessage("看看这边", false);
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertEquals(1, applyCallsObservedBeforeReply.get(),
                "Action must be applied on server thread before onReplyReceived fires");
        assertEquals(List.of(AllowedActionType.LOOK_AT_PLAYER), bridge.appliedActions);
        assertTrue(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("LOOK_AT_PLAYER", deliveredReplies.get(0).action.type);

        // 2. LOOK_AT_PLAYER with FAILED_UNAVAILABLE -> actionAppliedVerified=false & NONE, delivered once
        deliveredReplies.clear();
        bridge.appliedActions.clear();
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        replyLatch.set(new CountDownLatch(1));
        service.sendMessage("再看看那边", false);
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertEquals(List.of(AllowedActionType.LOOK_AT_PLAYER), bridge.appliedActions);
        assertFalse(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("NONE", deliveredReplies.get(0).action.type);

        // 3. LOOK_AT_PLAYER with REJECTED_STALE -> actionAppliedVerified=false & NONE, delivered once
        deliveredReplies.clear();
        bridge.appliedActions.clear();
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
        replyLatch.set(new CountDownLatch(1));
        service.sendMessage("看那里", false);
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertEquals(List.of(AllowedActionType.LOOK_AT_PLAYER), bridge.appliedActions);
        assertFalse(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("NONE", deliveredReplies.get(0).action.type);

        // 4. LOOK_AT_PLAYER with non-"ok" status (offline_fallback) -> never calls apply, false & NONE
        deliveredReplies.clear();
        bridge.appliedActions.clear();
        nextStatus.set("offline_fallback");
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        replyLatch.set(new CountDownLatch(1));
        service.sendMessage("看一下", false);
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertTrue(bridge.appliedActions.isEmpty(), "Non-ok status must not apply companion actions");
        assertFalse(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("NONE", deliveredReplies.get(0).action.type);

        // 5. Unauthorized FOLLOW and STAY when turn.directLocalAction == null -> NONE (even with directLocalControl=true on non-command text)
        nextStatus.set("ok");
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        for (String unauthorizedType : List.of("FOLLOW", "STAY")) {
            for (boolean directFlag : List.of(false, true)) {
                deliveredReplies.clear();
                bridge.appliedActions.clear();
                nextActionType.set(unauthorizedType);
                replyLatch.set(new CountDownLatch(1));
                service.sendMessage("今天天气怎么样？", directFlag);
                assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
                assertEquals(1, deliveredReplies.size());
                assertTrue(bridge.appliedActions.isEmpty(),
                        "Unauthorized " + unauthorizedType + " must not apply on server thread");
                assertFalse(deliveredReplies.get(0).actionAppliedVerified);
                assertEquals("NONE", deliveredReplies.get(0).action.type);
            }
        }

        // 6. Direct FOLLOW and STAY local commands verify server apply before delivery and reject unavailable/stale
        List<String> errorCodes = new CopyOnWriteArrayList<>();
        AtomicReference<CountDownLatch> errorLatch = new AtomicReference<>(new CountDownLatch(1));
        service.setUiCallback(new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                applyCallsObservedBeforeReply.set(bridge.appliedActions.size());
                deliveredReplies.add(reply);
                replyLatch.get().countDown();
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                errorCodes.add(errorCode);
                errorLatch.get().countDown();
            }

            @Override
            public void onPendingChanged(boolean pending, String requestId) {}

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {}

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

            @Override
            public void onSessionChanged(SessionContext newSession) {}
        });

        for (Map.Entry<String, AllowedActionType> entry : Map.of(
                "跟我来", AllowedActionType.FOLLOW,
                "留在这里", AllowedActionType.STAY).entrySet()) {
            String cmd = entry.getKey();
            AllowedActionType expectedType = entry.getValue();

            deliveredReplies.clear();
            errorCodes.clear();
            bridge.appliedActions.clear();
            bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
            replyLatch.set(new CountDownLatch(1));
            service.sendMessage(cmd, false);
            assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
            assertEquals(1, deliveredReplies.size());
            assertEquals(1, applyCallsObservedBeforeReply.get(),
                    "Direct command must apply before onReplyReceived fires");
            assertEquals(List.of(expectedType), bridge.appliedActions);
            assertTrue(deliveredReplies.get(0).actionAppliedVerified);
            assertEquals(expectedType.name(), deliveredReplies.get(0).action.type);

            deliveredReplies.clear();
            errorCodes.clear();
            bridge.appliedActions.clear();
            bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
            errorLatch.set(new CountDownLatch(1));
            service.sendMessage(cmd, false);
            assertTrue(errorLatch.get().await(3, TimeUnit.SECONDS));
            assertTrue(deliveredReplies.isEmpty());
            assertEquals(List.of("companion_absent"), errorCodes);

            deliveredReplies.clear();
            errorCodes.clear();
            bridge.appliedActions.clear();
            bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
            service.sendMessage(cmd, false);
            Thread.sleep(40L);
            assertTrue(deliveredReplies.isEmpty());
            assertTrue(errorCodes.isEmpty());
        }
    }

    @Test
    void nativeTurnRequestBoundsNearbyEntitiesAndForwardsLocationContext() throws Exception {
        RecordingActionBridge bridge = new RecordingActionBridge();
        int inputCount = NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW + 4;
        List<PerceivedObjectSnapshot> manyNearby = new ArrayList<>(inputCount);
        for (int i = 0; i < inputCount; i++) {
            manyNearby.add(sampleEntitySnapshot("minecraft:sheep", "羊 #" + i, "右侧，约 " + (i + 2) + " 格"));
        }

        TurnGameContextCapture baseCtx = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", System.currentTimeMillis()));
        TurnGameContextCapture withLocation = baseCtx.withLocationContext(
                "樱花树林", List.of("村庄", "古代遗迹"), "清晨", "晴朗");
        bridge.customTurnCapture = new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"),
                withLocation,
                null,
                manyNearby);

        AtomicReference<NativeTurnRequest> capturedRequest = new AtomicReference<>();
        CountDownLatch replyLatch = new CountDownLatch(1);
        NativeTurnRuntimePort capturingRuntime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest req) {
                capturedRequest.set(req);
                AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
                reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
                reply.requestId = req.requestId();
                reply.sessionId = req.session().sessionId();
                reply.saveId = req.session().saveId();
                reply.playerUuid = req.session().playerUuid();
                reply.status = "ok";
                reply.mode = "java_live";
                reply.dialogue = "这里附近有羊。";
                return new SimpleHandle(req.requestId(), req.session(), CompletableFuture.completedFuture(reply));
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

        AriaBridgeService service = new AriaBridgeService(capturingRuntime, bridge, Runnable::run);
        services.add(service);
        service.setUiCallback(new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replyLatch.countDown();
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
        });
        service.onSessionStarted(SESSION);
        service.sendMessage("旁边有什么动物？", false);

        assertTrue(replyLatch.await(3, TimeUnit.SECONDS));
        NativeTurnRequest req = capturedRequest.get();
        assertNotNull(req);
        assertEquals(NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW, req.nearbyEntitiesInView().size(),
                "Wire request must enforce NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW");
        assertEquals("羊 #0", req.nearbyEntitiesInView().get(0).displayName());
        assertEquals("樱花树林", req.gameContext().currentBiomeDisplayName());
        assertEquals(List.of("村庄", "古代遗迹"), req.gameContext().currentStructureNames());
        assertEquals("清晨", req.gameContext().timeOfDay());
        assertEquals("晴朗", req.gameContext().weather());
    }

    private static PerceivedObjectSnapshot sampleEntitySnapshot(String id, String displayName, String hint) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                id,
                "minecraft",
                displayName,
                "entity.minecraft.sheep",
                ModOwnershipResolution.unknown("vanilla"),
                List.of(),
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                hint,
                8.0D,
                8.0D,
                PerceivedObjectSnapshot.AGGRESSION_PASSIVE,
                EvidenceStatus.UNKNOWN,
                null,
                List.of());
    }

    private static final class RecordingActionBridge implements GameThreadBridge {
        final AtomicReference<ApplyOutcome> nextOutcome = new AtomicReference<>(ApplyOutcome.APPLIED);
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();
        volatile TurnServerCaptureResult customTurnCapture;

        @Override
        public void runOnServerThread(Runnable task) {
            if (task != null) {
                task.run();
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
            return CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld");
        }

        @Override
        public CompletableFuture<TurnServerCaptureResult> captureTurnContextForSendAsync(
                SessionContext session, PinnedCrosshairTarget rawPinnedTarget) {
            TurnServerCaptureResult override = customTurnCapture;
            if (override != null) {
                return CompletableFuture.completedFuture(override);
            }
            return GameThreadBridge.super.captureTurnContextForSendAsync(session, rawPinnedTarget);
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            appliedActions.add(action);
            return nextOutcome.get();
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return SESSION.equals(session);
        }

        @Override
        public PlanningCompanionId activeCompanion(SessionContext session) {
            return PlanningCompanionId.ARIA;
        }
    }

    private record SimpleHandle(
            String requestId,
            SessionContext session,
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future) implements NativeTurnHandle {
        @Override
        public boolean cancel(String reason) {
            return false;
        }

        @Override
        public boolean isCancelled() {
            return false;
        }
    }
}
