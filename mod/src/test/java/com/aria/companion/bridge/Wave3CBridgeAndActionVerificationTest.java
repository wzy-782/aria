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
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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

    @Test
    void deferredQueuedThrowingSupersededPresenceAndTimeoutActionVerification() throws Exception {
        ControllableActionBridge bridge = new ControllableActionBridge();
        bridge.queueServerTasks.set(true);

        AtomicReference<String> nextActionType = new AtomicReference<>("LOOK_AT_PLAYER");
        AtomicReference<String> nextDialogue = new AtomicReference<>("我看一眼。");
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
                reply.status = "ok";
                reply.mode = "java_live";
                reply.dialogue = nextDialogue.get();
                reply.action = new AriaProtocolModels.AllowedAction();
                reply.action.type = nextActionType.get();
                reply.action.reason = "queued_test";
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
        List<String> errorCodes = new CopyOnWriteArrayList<>();
        AtomicReference<CountDownLatch> replyLatch = new AtomicReference<>(new CountDownLatch(1));
        AtomicReference<CountDownLatch> errorLatch = new AtomicReference<>(new CountDownLatch(1));

        AriaBridgeService service = new AriaBridgeService(stubRuntime, bridge, Runnable::run);
        services.add(service);
        service.setUiCallback(new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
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
        service.onSessionStarted(SESSION);

        // 1. Queued runOnServerThread -> deferred APPLIED only after server task executes
        replyLatch.set(new CountDownLatch(1));
        service.sendMessage("看看这边", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        assertTrue(deliveredReplies.isEmpty(), "Reply must wait until server thread runs action");
        assertTrue(bridge.appliedActions.isEmpty());

        bridge.queuedServerTasks.poll().run();
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertEquals(List.of(AllowedActionType.LOOK_AT_PLAYER), bridge.appliedActions);
        assertTrue(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("LOOK_AT_PLAYER", deliveredReplies.get(0).action.type);

        // 2. Superseded turn: turn2 dispatched while turn1 server task is still queued -> turn1 must NOT apply
        deliveredReplies.clear();
        bridge.appliedActions.clear();
        nextDialogue.set("第一轮");
        service.sendMessage("看看左边", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        Runnable turn1Task = bridge.queuedServerTasks.poll();
        assertNotNull(turn1Task);

        nextDialogue.set("第二轮");
        replyLatch.set(new CountDownLatch(1));
        service.sendMessage("看看右边", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        Runnable turn2Task = bridge.queuedServerTasks.poll();
        assertNotNull(turn2Task);

        turn1Task.run();
        assertTrue(bridge.appliedActions.isEmpty(),
                "Superseded turn1 task must never call applyCompanionActionOnServerThread");
        assertTrue(deliveredReplies.isEmpty(),
                "Superseded turn1 task must never deliver stale reply");

        turn2Task.run();
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertEquals("第二轮", deliveredReplies.get(0).dialogue);
        assertEquals(List.of(AllowedActionType.LOOK_AT_PLAYER), bridge.appliedActions);
        assertTrue(deliveredReplies.get(0).actionAppliedVerified);

        // 3a. Companion switched on server thread before action execution -> 0 apply calls
        deliveredReplies.clear();
        errorCodes.clear();
        bridge.appliedActions.clear();
        bridge.activeCompanionRef.set(PlanningCompanionId.ARIA);
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"));
        service.sendMessage("看看前方", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.EMBER, "minecraft:overworld"));
        bridge.queuedServerTasks.poll().run();
        assertTrue(bridge.appliedActions.isEmpty(),
                "Companion switch on server thread (presence mismatch) must abort before applyCompanionActionOnServerThread");
        assertTrue(deliveredReplies.isEmpty());
        assertTrue(errorCodes.isEmpty());

        bridge.activeCompanionRef.set(PlanningCompanionId.ARIA);
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"));
        service.sendMessage("再看看前面", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        bridge.activeCompanionRef.set(PlanningCompanionId.EMBER);
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.EMBER, "minecraft:overworld"));
        bridge.queuedServerTasks.poll().run();
        assertTrue(bridge.appliedActions.isEmpty(),
                "Companion switch on server thread (activeCompanion mismatch) must abort before applyCompanionActionOnServerThread");
        assertTrue(deliveredReplies.isEmpty());
        assertTrue(errorCodes.isEmpty());
        bridge.activeCompanionRef.set(PlanningCompanionId.ARIA);

        // 3b. Companion separated on server thread before action execution -> 0 apply calls + companion_separated error
        deliveredReplies.clear();
        errorCodes.clear();
        bridge.appliedActions.clear();
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"));
        service.sendMessage("看看后面", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.separated(PlanningCompanionId.ARIA, "Aria 当前不在附近"));
        errorLatch.set(new CountDownLatch(1));
        bridge.queuedServerTasks.poll().run();
        assertTrue(errorLatch.get().await(3, TimeUnit.SECONDS));
        assertTrue(bridge.appliedActions.isEmpty(),
                "Separated companion on server thread must produce 0 applyCompanionActionOnServerThread calls");
        assertTrue(deliveredReplies.isEmpty());
        assertEquals(List.of("companion_separated"), errorCodes);

        // 3c. Wrong dimension on server thread before action execution -> 0 apply calls
        deliveredReplies.clear();
        errorCodes.clear();
        bridge.appliedActions.clear();
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"));
        service.sendMessage("看上面", false);
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:the_nether"));
        bridge.queuedServerTasks.poll().run();
        assertTrue(bridge.appliedActions.isEmpty(),
                "Wrong dimension on server thread must produce 0 applyCompanionActionOnServerThread calls");
        assertTrue(deliveredReplies.isEmpty());
        assertTrue(errorCodes.isEmpty());

        // 4. Safety timeout (40ms) on dropped server runnable: neutral timeout note, NONE,
        //    and late server runnable execution STILL executes 0 applyCompanionActionOnServerThread calls.
        deliveredReplies.clear();
        errorCodes.clear();
        bridge.appliedActions.clear();
        bridge.serverPresence.set(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"));
        nextActionType.set("FOLLOW");
        nextDialogue.set("我这就跟上。");
        service.setActionApplySafetyTimeoutMsForTest(40L);
        replyLatch.set(new CountDownLatch(1));
        service.sendNativeMessageBypassingDirectLocalForTest("跟我来");
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        Runnable droppedTask = bridge.queuedServerTasks.poll();
        assertNotNull(droppedTask);

        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS),
                "Safety timeout must deliver reply when server runnable is dropped");
        assertEquals(1, deliveredReplies.size());
        assertFalse(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("NONE", deliveredReplies.get(0).action.type);
        assertTrue(deliveredReplies.get(0).dialogue.contains("等待服务端确认超时"),
                "Expected neutral timeout note, got: " + deliveredReplies.get(0).dialogue);
        assertFalse(deliveredReplies.get(0).dialogue.contains("同伴当前不在场"),
                "Timeout note must not claim companion is absent: " + deliveredReplies.get(0).dialogue);
        assertTrue(bridge.appliedActions.isEmpty());

        // Delayed runnable runs after timeout has already delivered -> must NOT apply!
        droppedTask.run();
        assertTrue(bridge.appliedActions.isEmpty(),
                "Delayed runnable after safety timeout must NEVER execute applyCompanionActionOnServerThread");
        assertEquals(1, deliveredReplies.size(),
                "Delayed runnable after safety timeout must not duplicate reply delivery");

        // 5. FOLLOW & STAY + FAILED_UNAVAILABLE via sendNativeMessageBypassingDirectLocalForTest -> "同伴当前不在场"
        bridge.queueServerTasks.set(false);
        service.setActionApplySafetyTimeoutMsForTest(2_000L);
        for (Map.Entry<String, AllowedActionType> cmd : Map.of(
                "跟我来", AllowedActionType.FOLLOW,
                "留在这里", AllowedActionType.STAY).entrySet()) {
            deliveredReplies.clear();
            bridge.appliedActions.clear();
            bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
            nextActionType.set(cmd.getValue().name());
            nextDialogue.set("好的。");
            replyLatch.set(new CountDownLatch(1));
            service.sendNativeMessageBypassingDirectLocalForTest(cmd.getKey());
            assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
            assertEquals(1, deliveredReplies.size());
            assertEquals(List.of(cmd.getValue()), bridge.appliedActions);
            assertFalse(deliveredReplies.get(0).actionAppliedVerified);
            assertEquals("NONE", deliveredReplies.get(0).action.type);
            assertTrue(deliveredReplies.get(0).dialogue.contains("同伴当前不在场"),
                    "FAILED_UNAVAILABLE for " + cmd.getValue() + " must append absent note: "
                            + deliveredReplies.get(0).dialogue);
            assertFalse(deliveredReplies.get(0).dialogue.contains("等待服务端确认超时"));
        }

        // 6. Throwing runOnServerThread for STAY -> 0 apply calls, NONE, "服务端调度失败" note
        deliveredReplies.clear();
        bridge.appliedActions.clear();
        bridge.throwOnRunServerThread.set(true);
        nextActionType.set("STAY");
        nextDialogue.set("好，我留在这里。");
        replyLatch.set(new CountDownLatch(1));
        service.sendNativeMessageBypassingDirectLocalForTest("留在这里");
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertTrue(bridge.appliedActions.isEmpty());
        assertFalse(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("NONE", deliveredReplies.get(0).action.type);
        assertTrue(deliveredReplies.get(0).dialogue.contains("服务端调度失败"),
                "Throwing runOnServerThread must append schedule-failed note: " + deliveredReplies.get(0).dialogue);
        assertFalse(deliveredReplies.get(0).dialogue.contains("同伴当前不在场"),
                "Throwing runOnServerThread must not claim companion is absent: " + deliveredReplies.get(0).dialogue);
    }

    @Test
    void nativeFollowAppliedEndToEndAndScheduleFailureNote() throws Exception {
        ControllableActionBridge bridge = new ControllableActionBridge();
        bridge.queueServerTasks.set(true);
        AtomicReference<String> nextAction = new AtomicReference<>(AllowedActionType.FOLLOW.name());
        AtomicReference<String> nextStatus = new AtomicReference<>("ok");
        AtomicReference<String> nextBubble = new AtomicReference<>("我继续跟随");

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
                reply.dialogue = "好，我这就跟上。";
                reply.overheadBubble = nextBubble.get();
                reply.action = new AriaProtocolModels.AllowedAction();
                reply.action.type = nextAction.get();
                reply.action.reason = "follow_e2e_test";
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
        List<String> deliveredBubbles = new CopyOnWriteArrayList<>();
        AtomicReference<List<AllowedActionType>> appliedAtDelivery = new AtomicReference<>(List.of());
        AtomicReference<CountDownLatch> replyLatch = new AtomicReference<>(new CountDownLatch(1));

        AriaBridgeService service = new AriaBridgeService(stubRuntime, bridge, Runnable::run);
        services.add(service);
        service.setUiCallback(new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                appliedAtDelivery.set(List.copyOf(bridge.appliedActions));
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
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                deliveredBubbles.add(bubbleText);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {}
        });
        service.onSessionStarted(SESSION);

        // 1. FOLLOW APPLIED end-to-end: applied on server thread before onReplyReceived fires.
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        service.sendNativeMessageBypassingDirectLocalForTest("跟我来");
        awaitCondition(() -> bridge.queuedServerTasks.size() == 1, 3_000L);
        assertTrue(deliveredReplies.isEmpty(), "FOLLOW reply must wait until server thread applies action");
        assertTrue(bridge.appliedActions.isEmpty());

        bridge.queuedServerTasks.poll().run();
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertEquals(List.of(AllowedActionType.FOLLOW), bridge.appliedActions);
        assertEquals(List.of(AllowedActionType.FOLLOW), appliedAtDelivery.get(),
                "FOLLOW must be applied before onReplyReceived is delivered");
        assertTrue(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("FOLLOW", deliveredReplies.get(0).action.type);
        assertEquals("我继续跟随", deliveredReplies.get(0).overheadBubble);
        awaitCondition(() -> deliveredBubbles.size() == 1, 1_000L);
        assertEquals(List.of("我继续跟随"), deliveredBubbles);
        assertFalse(deliveredReplies.get(0).dialogue.contains(AriaBridgeService.NOTE_ACTION_SCHEDULE_FAILED));

        // 2. FOLLOW when runOnServerThread throws -> exact NOTE_ACTION_SCHEDULE_FAILED and movement bubble cleared.
        deliveredReplies.clear();
        deliveredBubbles.clear();
        bridge.appliedActions.clear();
        bridge.queueServerTasks.set(false);
        bridge.throwOnRunServerThread.set(true);
        replyLatch.set(new CountDownLatch(1));
        service.sendNativeMessageBypassingDirectLocalForTest("跟我来");
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals(1, deliveredReplies.size());
        assertTrue(bridge.appliedActions.isEmpty());
        assertFalse(deliveredReplies.get(0).actionAppliedVerified);
        assertEquals("NONE", deliveredReplies.get(0).action.type);
        assertNull(deliveredReplies.get(0).overheadBubble);
        assertTrue(deliveredBubbles.isEmpty());
        assertTrue(deliveredReplies.get(0).dialogue.contains(AriaBridgeService.NOTE_ACTION_SCHEDULE_FAILED),
                "Expected NOTE_ACTION_SCHEDULE_FAILED, got: " + deliveredReplies.get(0).dialogue);
        assertFalse(deliveredReplies.get(0).dialogue.contains("同伴当前不在场"),
                "Schedule failure must not claim companion is absent: " + deliveredReplies.get(0).dialogue);

        // 3. STAY FAILED_UNAVAILABLE clears movement bubble; benign bubble on failed FOLLOW is preserved.
        bridge.throwOnRunServerThread.set(false);
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        deliveredReplies.clear();
        deliveredBubbles.clear();
        nextAction.set(AllowedActionType.STAY.name());
        nextBubble.set("我留在这儿等你");
        replyLatch.set(new CountDownLatch(1));
        service.sendNativeMessageBypassingDirectLocalForTest("留在这里");
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertNull(deliveredReplies.get(0).overheadBubble);
        assertTrue(deliveredBubbles.isEmpty());

        deliveredReplies.clear();
        deliveredBubbles.clear();
        nextAction.set(AllowedActionType.FOLLOW.name());
        nextBubble.set("好的");
        replyLatch.set(new CountDownLatch(1));
        service.sendNativeMessageBypassingDirectLocalForTest("跟我来");
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals("好的", deliveredReplies.get(0).overheadBubble);
        awaitCondition(() -> deliveredBubbles.size() == 1, 1_000L);
        assertEquals(List.of("好的"), deliveredBubbles);

        // 4. Non-ok reply status clears movement bubble as well.
        deliveredReplies.clear();
        deliveredBubbles.clear();
        nextStatus.set("degraded");
        nextAction.set(AllowedActionType.STAY.name());
        nextBubble.set("我留在这儿等你");
        replyLatch.set(new CountDownLatch(1));
        service.sendNativeMessageBypassingDirectLocalForTest("留在这里");
        assertTrue(replyLatch.get().await(3, TimeUnit.SECONDS));
        assertEquals("NONE", deliveredReplies.get(0).action.type);
        assertNull(deliveredReplies.get(0).overheadBubble);
        assertTrue(deliveredBubbles.isEmpty());
    }

    private static void awaitCondition(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) {
                fail("Timed out waiting for condition within " + timeoutMs + " ms");
            }
            Thread.sleep(5L);
        }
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

    private static final class ControllableActionBridge implements GameThreadBridge {
        final AtomicBoolean queueServerTasks = new AtomicBoolean(false);
        final AtomicBoolean throwOnRunServerThread = new AtomicBoolean(false);
        final Queue<Runnable> queuedServerTasks = new ConcurrentLinkedQueue<>();
        final AtomicReference<ApplyOutcome> nextOutcome = new AtomicReference<>(ApplyOutcome.APPLIED);
        final AtomicReference<PlanningCompanionId> activeCompanionRef =
                new AtomicReference<>(PlanningCompanionId.ARIA);
        final AtomicReference<CompanionPresenceResult> serverPresence = new AtomicReference<>(
                CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld"));
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();

        @Override
        public void runOnServerThread(Runnable task) {
            if (throwOnRunServerThread.get()) {
                throw new IllegalStateException("Simulated server-thread scheduling failure");
            }
            if (task == null) {
                return;
            }
            if (queueServerTasks.get()) {
                queuedServerTasks.add(task);
            } else {
                task.run();
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
            return serverPresence.get();
        }

        @Override
        public CompletableFuture<TurnServerCaptureResult> captureTurnContextForSendAsync(
                SessionContext session, PinnedCrosshairTarget rawPinnedTarget) {
            CompanionPresenceResult presence = serverPresence.get();
            TurnGameContextCapture ctx = TurnGameContextCapture.fromMainHand(
                    MainHandCaptureResult.empty(presence.dimension(), System.currentTimeMillis()));
            return CompletableFuture.completedFuture(new TurnServerCaptureResult(presence, ctx, null, List.of()));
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
            return activeCompanionRef.get();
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
