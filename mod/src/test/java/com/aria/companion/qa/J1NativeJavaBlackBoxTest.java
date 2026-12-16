package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.OfflineTestModelProvider;
import com.aria.companion.runtime.JavaTurnRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Independent QA black-box verification suite for J1 Pure-Java Offline Held-Item Q&A.
 *
 * <p>Exercises the integrated production path ({@link DialogueViewState} + {@link McRegistrationHooks#createBridgeService}
 * / {@link AriaBridgeService} + {@link JavaTurnRuntime} + {@link OfflineTestModelProvider}) with zero Python,
 * zero Node.js, zero local HTTP server, and randomized opaque save/session identifiers.
 */
class J1NativeJavaBlackBoxTest {
    private static final String DEFAULT_QUESTION = "这个有什么用？";

    private final List<AriaBridgeService> managedBridges = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService bridge : managedBridges) {
            try {
                bridge.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup across isolated test cases.
            }
        }
        managedBridges.clear();
    }

    private AriaBridgeService track(AriaBridgeService bridge) {
        managedBridges.add(bridge);
        return bridge;
    }

    private static SessionContext randomOpaqueSession(String playerUuid) {
        String sessToken = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String saveToken = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return new SessionContext("sess-qa-" + sessToken, "save-qa-" + saveToken, playerUuid);
    }

    private static boolean isLoopbackPortListening(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 150);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private record RecordedError(String requestId, String errorCode, String userMessage) {}

    /**
     * Mimics Minecraft's single-threaded client UI loop ({@code Minecraft.getInstance()::execute})
     * around the real {@link DialogueViewState} while recording exact callback invocations.
     */
    private static final class UiTestHarness {
        final OverheadBubbleState bubbleState = new OverheadBubbleState();
        final DialogueViewState viewState = new DialogueViewState(bubbleState);
        final ConcurrentLinkedQueue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();
        final AtomicInteger replyCallbackCount = new AtomicInteger(0);
        final List<AriaProtocolModels.CompanionReplyResponse> deliveredReplies = new CopyOnWriteArrayList<>();
        final List<RecordedError> deliveredErrors = new CopyOnWriteArrayList<>();
        final List<ConnectionState> connectionStates = new CopyOnWriteArrayList<>();
        final List<String> sessionTransitions = new CopyOnWriteArrayList<>();

        final DialogueUiCallback callback = new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replyCallbackCount.incrementAndGet();
                deliveredReplies.add(reply);
                viewState.onReplyReceived(reply);
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                deliveredErrors.add(new RecordedError(requestId, errorCode, userMessage));
                viewState.onError(requestId, errorCode, userMessage);
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                viewState.onPendingChanged(pending, activeRequestId);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                connectionStates.add(state);
                viewState.onConnectionStateChanged(state, detail);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                viewState.onOverheadBubble(speaker, bubbleText, durationMs);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                sessionTransitions.add(newSession == null ? "NULL" : newSession.sessionId());
                viewState.onSessionChanged(newSession);
            }
        };

        void attachTo(AriaBridgeService bridge) {
            bridge.setUiExecutor(uiQueue::add);
            bridge.setUiCallback(callback);
        }

        void pumpUi() {
            Runnable task;
            while ((task = uiQueue.poll()) != null) {
                task.run();
            }
        }

        void awaitUntil(BooleanSupplier condition, long timeoutMs, String failureMessage) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (System.nanoTime() < deadline) {
                pumpUi();
                if (condition.getAsBoolean()) {
                    pumpUi();
                    return;
                }
                Thread.sleep(5L);
            }
            pumpUi();
            assertTrue(condition.getAsBoolean(), failureMessage);
        }

        void settle(long durationMs) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(durationMs);
            while (System.nanoTime() < deadline) {
                pumpUi();
                Thread.sleep(5L);
            }
            pumpUi();
        }

        long countRole(DialogueViewState.EntryRole role) {
            return viewState.getEntries().stream().filter(e -> e.role() == role).count();
        }
    }

    /**
     * Explicit game-thread boundary bridge for headless L2 black-box tests.
     * Deliberately fails if native J1 ever falls back to full {@link #captureSnapshotAsync}.
     */
    private static final class MainHandOnlyGameBridge implements GameThreadBridge {
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(null);
        final AtomicReference<HeldItemSnapshot> mainHand = new AtomicReference<>(HeldItemSnapshot.emptyHand());
        final AtomicReference<String> dimension = new AtomicReference<>("minecraft:overworld");
        final AtomicReference<CompletableFuture<MainHandCaptureResult>> customCaptureFuture =
                new AtomicReference<>(null);
        final AtomicInteger mainHandCaptureCalls = new AtomicInteger(0);
        final List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();

        @Override
        public void runOnServerThread(Runnable task) {
            if (task != null) {
                task.run();
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            throw new AssertionError("J1 native held-item Q&A must use captureMainHandAsync, not captureSnapshotAsync");
        }

        @Override
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            mainHandCaptureCalls.incrementAndGet();
            CompletableFuture<MainHandCaptureResult> custom = customCaptureFuture.get();
            if (custom != null) {
                return custom;
            }
            if (!isSessionStillCurrent(session)) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("session_stale"));
            }
            return CompletableFuture.completedFuture(
                    MainHandCaptureResult.of(mainHand.get(), dimension.get(), System.currentTimeMillis()));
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
            return isSessionStillCurrent(session);
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {
            // No live entity in headless L2 test.
        }

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return session != null && session.equals(liveSession.get());
        }
    }

    @Test
    void scenario1_runsPureJavaWithoutPythonNodeOrLocalHttpPort8765() throws Exception {
        assertFalse(
                isLoopbackPortListening(AriaConfig.DEFAULT_PORT),
                "Precondition: local Python backend port 8765 must NOT be listening during J1 pure-Java verification");

        AriaBridgeService bridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_OFFLINE_TEST, 5_000)));
        assertTrue(bridge.isNativeJavaMode());
        assertEquals(NativeRuntimeMode.JAVA_OFFLINE_TEST, bridge.getRuntimeMode());

        SessionContext opaqueSession = randomOpaqueSession(UUID.randomUUID().toString());
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        gameBridge.liveSession.set(opaqueSession);
        gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));
        bridge.setGameBridge(gameBridge);

        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(bridge);
        bridge.onSessionStarted(opaqueSession);
        ui.pumpUi();

        assertEquals(ConnectionState.CONNECTED_FAKE, bridge.getConnectionState());
        assertEquals(ConnectionState.CONNECTED_FAKE, ui.viewState.getConnectionState());
        assertFalse(ui.viewState.isOffline());

        // Probing health in native mode must never attempt HTTP or degrade to OFFLINE.
        bridge.probeHealthAsync();
        ui.settle(50L);
        assertEquals(ConnectionState.CONNECTED_FAKE, bridge.getConnectionState());

        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        DialogueViewState.SubmitOutcome outcome = ui.viewState.submitDraft(bridge, false);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, outcome);

        ui.awaitUntil(
                () -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                5_000L,
                "Expected pure-Java offline reply without Python/Node/HTTP");

        assertTrue(ui.deliveredErrors.isEmpty(), "Expected 0 errors, got: " + ui.deliveredErrors);
        AriaProtocolModels.CompanionReplyResponse reply = ui.deliveredReplies.get(0);
        assertEquals("ok", reply.status);
        assertEquals("java_offline_test", reply.mode);
        assertEquals(opaqueSession.sessionId(), reply.sessionId);
        assertEquals(opaqueSession.saveId(), reply.saveId);
        assertEquals("NONE", reply.action.type);
        assertFalse(reply.usage.providerReported);
        assertEquals(0, reply.usage.inferenceRequests);
        assertTrue(reply.dialogue.contains("[离线测试模式]"));
        assertTrue(reply.dialogue.contains("指南针"));
        assertTrue(reply.dialogue.contains("minecraft:compass"));
    }

    @Test
    void scenario2_distinguishesItemAItemBAndEmptyHandIncludingRandomOpaqueModItems() throws Exception {
        AriaBridgeService bridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_OFFLINE_TEST, 5_000)));
        SessionContext opaqueSession = randomOpaqueSession(UUID.randomUUID().toString());
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        gameBridge.liveSession.set(opaqueSession);
        bridge.setGameBridge(gameBridge);

        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(bridge);
        bridge.onSessionStarted(opaqueSession);
        ui.pumpUi();

        // 2a. Fixture Item A: minecraft:compass ("指南针")
        gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(), 5_000L, "Item A timed out");
        String replyCompass = ui.deliveredReplies.get(0).dialogue;
        assertTrue(replyCompass.contains("[离线测试模式]"));
        assertTrue(replyCompass.contains("指南针"));
        assertTrue(replyCompass.contains("minecraft:compass"));
        assertFalse(replyCompass.contains("create:brass_hand"));
        assertFalse(replyCompass.contains("黄铜手部零件"));

        // 2b. Fixture Item B: create:brass_hand ("黄铜手部零件") constructed from mutable summary and mutated afterward
        AriaProtocolModels.ItemStackSummary mutableSummary = new AriaProtocolModels.ItemStackSummary();
        mutableSummary.itemId = "create:brass_hand";
        mutableSummary.displayName = "黄铜手部零件";
        mutableSummary.count = 2;
        mutableSummary.enchantments = new ArrayList<>(List.of("minecraft:unbreaking:1"));
        mutableSummary.components = new HashMap<>(Map.of("rarity", "uncommon"));
        HeldItemSnapshot frozenItemB = HeldItemSnapshot.fromSummary(mutableSummary);
        mutableSummary.itemId = "minecraft:compass";
        mutableSummary.displayName = "指南针";
        mutableSummary.enchantments.add("mutated:bad");

        gameBridge.mainHand.set(frozenItemB);
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 2 && !ui.viewState.isPending(), 5_000L, "Item B timed out");
        String replyBrass = ui.deliveredReplies.get(1).dialogue;
        assertTrue(replyBrass.contains("[离线测试模式]"));
        assertTrue(replyBrass.contains("黄铜手部零件"));
        assertTrue(replyBrass.contains("create:brass_hand"));
        assertTrue(replyBrass.contains("minecraft:unbreaking:1"));
        assertFalse(replyBrass.contains("minecraft:compass"));
        assertFalse(replyBrass.contains("指南针"));
        assertFalse(replyBrass.contains("mutated:bad"));
        assertNotEquals(replyCompass, replyBrass);

        // 2c. Dynamically generated opaque modded items (proves zero fixture hardcoding)
        String randTagA = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        String randTagB = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        String modItemIdA = "qa_mod_" + randTagA + ":flux_calibrator";
        String modItemNameA = "通量校准仪-" + randTagA;
        String modItemIdB = "qa_mod_" + randTagB + ":aether_prism";
        String modItemNameB = "以太棱镜-" + randTagB;

        gameBridge.mainHand.set(HeldItemSnapshot.of(modItemIdA, modItemNameA, 1, 15, 100, List.of(), Map.of()));
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 3 && !ui.viewState.isPending(), 5_000L, "Rand A timed out");
        String replyRandA = ui.deliveredReplies.get(2).dialogue;
        assertTrue(replyRandA.contains("[离线测试模式]"));
        assertTrue(replyRandA.contains(modItemIdA));
        assertTrue(replyRandA.contains(modItemNameA));
        assertTrue(replyRandA.contains("85/100"));
        assertFalse(replyRandA.contains(modItemIdB));

        gameBridge.mainHand.set(HeldItemSnapshot.of(modItemIdB, modItemNameB, 3, 0, 0, List.of(), Map.of()));
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 4 && !ui.viewState.isPending(), 5_000L, "Rand B timed out");
        String replyRandB = ui.deliveredReplies.get(3).dialogue;
        assertTrue(replyRandB.contains("[离线测试模式]"));
        assertTrue(replyRandB.contains(modItemIdB));
        assertTrue(replyRandB.contains(modItemNameB));
        assertFalse(replyRandB.contains(modItemIdA));
        assertFalse(replyRandB.contains(modItemNameA));

        // 2d. Empty hand (both explicit emptyHand() and minecraft:air normalization)
        gameBridge.mainHand.set(HeldItemSnapshot.emptyHand());
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 5 && !ui.viewState.isPending(), 5_000L, "Empty hand timed out");
        String replyEmpty = ui.deliveredReplies.get(4).dialogue;
        assertTrue(replyEmpty.contains("[离线测试模式]"));
        assertTrue(replyEmpty.contains("空手"));
        assertFalse(replyEmpty.contains(modItemIdB));

        AriaProtocolModels.ItemStackSummary airSummary = new AriaProtocolModels.ItemStackSummary();
        airSummary.itemId = "minecraft:air";
        airSummary.displayName = "空气";
        airSummary.count = 1;
        gameBridge.mainHand.set(HeldItemSnapshot.fromSummary(airSummary));
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(() -> ui.replyCallbackCount.get() == 6 && !ui.viewState.isPending(), 5_000L, "Air hand timed out");
        assertTrue(ui.deliveredReplies.get(5).dialogue.contains("空手"));

        assertTrue(ui.deliveredErrors.isEmpty());
        assertEquals(6, gameBridge.mainHandCaptureCalls.get());
    }

    @Test
    void scenario3_singleRequestDisplaysExactlyOnceEvenUnderDuplicateReplay() throws Exception {
        AriaBridgeService bridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_OFFLINE_TEST, 5_000)));
        SessionContext opaqueSession = randomOpaqueSession(UUID.randomUUID().toString());
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        gameBridge.liveSession.set(opaqueSession);
        gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));
        bridge.setGameBridge(gameBridge);

        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(bridge);
        bridge.onSessionStarted(opaqueSession);
        ui.pumpUi();
        assertEquals(0, ui.viewState.getHistoryCount());

        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        // Duplicate submit while active request is pending must be rejected without adding a 2nd PLAYER entry.
        ui.viewState.setDraftInput("重复连点");
        assertEquals(DialogueViewState.SubmitOutcome.ALREADY_PENDING, ui.viewState.submitDraft(bridge, false));

        ui.awaitUntil(
                () -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                5_000L,
                "Expected single reply");
        ui.settle(80L);

        assertEquals(1, ui.replyCallbackCount.get(), "Bridge must deliver onReplyReceived exactly once");
        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.PLAYER), "Exactly 1 PLAYER entry expected");
        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ARIA), "Exactly 1 ARIA entry expected");
        assertEquals(0L, ui.countRole(DialogueViewState.EntryRole.ERROR), "0 ERROR entries expected");
        assertEquals(2, ui.viewState.getHistoryCount());

        DialogueViewState.DialogueEntry playerEntry = ui.viewState.getEntries().get(0);
        DialogueViewState.DialogueEntry ariaEntry = ui.viewState.getEntries().get(1);
        assertEquals(DialogueViewState.EntryRole.PLAYER, playerEntry.role());
        assertEquals(DialogueViewState.EntryRole.ARIA, ariaEntry.role());
        assertFalse(playerEntry.requestId().isBlank());
        assertEquals(playerEntry.requestId(), ariaEntry.requestId());

        // Manually replay the identical CompanionReplyResponse (same requestId) multiple times into DialogueViewState.
        AriaProtocolModels.CompanionReplyResponse captured = ui.deliveredReplies.get(0);
        ui.viewState.onReplyReceived(captured);
        ui.viewState.onReplyReceived(captured);

        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.PLAYER), "Replay must not add PLAYER entries");
        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ARIA), "Replay with same requestId must not duplicate ARIA");
        assertEquals(2, ui.viewState.getHistoryCount());
    }

    @Test
    void scenario4_saveSwitchAndWorldLeaveHaveZeroCrossTalkAndDiscardLateReplies() throws Exception {
        OfflineTestModelProvider realOffline = new OfflineTestModelProvider();
        String playerUuid = UUID.randomUUID().toString();
        SessionContext saveA = randomOpaqueSession(playerUuid);
        SessionContext saveB = randomOpaqueSession(playerUuid);
        assertNotEquals(saveA.saveId(), saveB.saveId());
        assertNotEquals(saveA.sessionId(), saveB.sessionId());

        HeldItemSnapshot itemA = HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());
        HeldItemSnapshot itemB = HeldItemSnapshot.of("create:brass_hand", "黄铜手部零件", 2, 0, 0, List.of(), Map.of());

        CountDownLatch saveAStarted = new CountDownLatch(1);
        AtomicReference<CancellationToken> saveAToken = new AtomicReference<>();
        // Wrap upstream future with thenApply so late completion still fires even if downstream was cancelled.
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> saveALateSource = new CompletableFuture<>();
        AtomicReference<NativeTurnRequest> saveARequest = new AtomicReference<>();

        CountDownLatch saveBDelayedStarted = new CountDownLatch(1);
        AtomicReference<CancellationToken> saveBDelayedToken = new AtomicReference<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> saveBDelayedSource = new CompletableFuture<>();
        AtomicReference<NativeTurnRequest> saveBDelayedRequest = new AtomicReference<>();
        AtomicInteger saveBDelayGate = new AtomicInteger(0);
        AtomicInteger totalProviderCalls = new AtomicInteger(0);

        NativeModelProvider delayedTestDouble = new NativeModelProvider() {
            @Override
            public String providerId() {
                return "qa_delayed_offline_double";
            }

            @Override
            public String modeTag() {
                return OfflineTestModelProvider.MODE_TAG;
            }

            @Override
            public boolean isTestProvider() {
                return true;
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                totalProviderCalls.incrementAndGet();
                if (saveA.equals(request.session())) {
                    saveARequest.set(request);
                    saveAToken.set(cancellationToken);
                    saveAStarted.countDown();
                    return saveALateSource.thenApply(r -> r);
                }
                if (saveB.equals(request.session()) && saveBDelayGate.get() == 1) {
                    saveBDelayedRequest.set(request);
                    saveBDelayedToken.set(cancellationToken);
                    saveBDelayedStarted.countDown();
                    return saveBDelayedSource.thenApply(r -> r);
                }
                return realOffline.generateReply(request, cancellationToken);
            }
        };

        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, delayedTestDouble, 5_000L);
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        AriaBridgeService bridge = track(new AriaBridgeService(runtime, gameBridge, Runnable::run));
        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(bridge);

        // 4a. Start Save A, ask with Item A, switch to Save B before reply returns, then release Save A's late reply.
        gameBridge.liveSession.set(saveA);
        gameBridge.mainHand.set(itemA);
        bridge.onSessionStarted(saveA);
        ui.pumpUi();

        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        assertTrue(saveAStarted.await(5, TimeUnit.SECONDS), "Save A request did not reach provider");

        // Switch to Save B before Save A finishes.
        gameBridge.liveSession.set(saveB);
        gameBridge.mainHand.set(itemB);
        bridge.onSessionStarted(saveB);
        ui.pumpUi();

        assertTrue(saveAToken.get().isCancelled(), "Save switch must cancel Save A's CancellationToken");
        assertEquals(saveB, ui.viewState.getCurrentSession().orElseThrow());
        assertFalse(ui.viewState.isPending());
        assertTrue(ui.viewState.getEntries().isEmpty(), "Save B must start with clean history");

        // Release Save A's late response (generated by real OfflineTestModelProvider).
        AriaProtocolModels.CompanionReplyResponse lateSaveAReply =
                realOffline.generateReply(saveARequest.get(), CancellationToken.NONE).join();
        saveALateSource.complete(lateSaveAReply);
        ui.settle(120L);

        assertEquals(0, ui.replyCallbackCount.get(), "Late Save A reply must NEVER be delivered to Save B UI");
        assertTrue(ui.viewState.getEntries().isEmpty(), "Save B dialogue history must have 0 cross-talk");
        assertTrue(ui.deliveredErrors.isEmpty(), "Save switch cancellation must not inject error into Save B");
        assertTrue(ui.bubbleState.getActiveText().isEmpty(), "Save B overhead bubble must have 0 cross-talk");

        // Defense-in-depth: even direct injection of late Save A reply into DialogueViewState must be dropped.
        ui.viewState.onReplyReceived(lateSaveAReply);
        assertTrue(ui.viewState.getEntries().isEmpty(), "DialogueViewState must reject mismatched save_id/session_id");

        // Ask fresh question in Save B -> receives clean Save B Item B reply with 0 trace of Item A.
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(
                () -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                5_000L,
                "Expected Save B reply");

        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.PLAYER));
        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ARIA));
        assertEquals(0L, ui.countRole(DialogueViewState.EntryRole.ERROR));
        AriaProtocolModels.CompanionReplyResponse replyB = ui.deliveredReplies.get(0);
        assertEquals(saveB.saveId(), replyB.saveId);
        assertEquals(saveB.sessionId(), replyB.sessionId);
        assertTrue(replyB.dialogue.contains("create:brass_hand"));
        assertTrue(replyB.dialogue.contains("黄铜手部零件"));
        assertFalse(replyB.dialogue.contains("minecraft:compass"));
        assertFalse(replyB.dialogue.contains("指南针"));

        // 4b. Leave world (onSessionEnded) while request is in flight -> late reply discarded cleanly.
        saveBDelayGate.set(1);
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        assertTrue(saveBDelayedStarted.await(5, TimeUnit.SECONDS), "Delayed Save B request did not start");

        gameBridge.liveSession.set(null);
        bridge.onSessionEnded();
        ui.pumpUi();

        assertEquals(ConnectionState.DISCONNECTED, bridge.getConnectionState());
        assertTrue(saveBDelayedToken.get().isCancelled(), "World leave must cancel in-flight CancellationToken");
        assertFalse(ui.viewState.isPending());
        assertTrue(ui.viewState.getEntries().isEmpty());

        AriaProtocolModels.CompanionReplyResponse lateAfterLeave =
                realOffline.generateReply(saveBDelayedRequest.get(), CancellationToken.NONE).join();
        saveBDelayedSource.complete(lateAfterLeave);
        ui.settle(120L);

        assertEquals(1, ui.replyCallbackCount.get(), "Late reply after onSessionEnded must be discarded");
        assertTrue(ui.viewState.getEntries().isEmpty(), "History after onSessionEnded must stay empty");
        assertTrue(ui.deliveredErrors.isEmpty(), "Leaving world must not emit spurious errors");

        // 4c. In-flight main-hand capture aborted on world leave must never even reach provider.
        int callsBeforeAbortedCapture = totalProviderCalls.get();
        CompletableFuture<MainHandCaptureResult> blockedCapture = new CompletableFuture<>();
        gameBridge.liveSession.set(saveA);
        gameBridge.customCaptureFuture.set(blockedCapture);
        bridge.onSessionStarted(saveA);
        ui.pumpUi();
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));

        gameBridge.liveSession.set(null);
        bridge.onSessionEnded();
        ui.pumpUi();
        blockedCapture.complete(MainHandCaptureResult.of(itemA, "minecraft:overworld", System.currentTimeMillis()));
        ui.settle(100L);

        assertEquals(
                callsBeforeAbortedCapture,
                totalProviderCalls.get(),
                "Aborted main-hand capture after leaving world must trigger 0 provider calls");
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void scenario5_ordinaryGameEventsAndDirectLocalCommandsTriggerZeroModelCalls() throws Exception {
        OfflineTestModelProvider realOffline = new OfflineTestModelProvider();
        AtomicInteger modelCalls = new AtomicInteger(0);

        NativeModelProvider countingProvider = new NativeModelProvider() {
            @Override
            public String providerId() {
                return "qa_counting_offline_provider";
            }

            @Override
            public String modeTag() {
                return OfflineTestModelProvider.MODE_TAG;
            }

            @Override
            public boolean isTestProvider() {
                return true;
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                modelCalls.incrementAndGet();
                return realOffline.generateReply(request, cancellationToken);
            }
        };

        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, countingProvider, 5_000L);
        SessionContext opaqueSession = randomOpaqueSession(UUID.randomUUID().toString());
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        gameBridge.liveSession.set(opaqueSession);
        gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));

        AriaBridgeService bridge = track(new AriaBridgeService(runtime, gameBridge, Runnable::run));
        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(bridge);
        bridge.onSessionStarted(opaqueSession);
        ui.pumpUi();

        // 1. Feed burst of ordinary game events (pickup, death, dimension_change, companion_control) and flush repeatedly.
        String[] eventTypes = {"pickup", "death", "dimension_change", "companion_control"};
        for (int round = 0; round < 5; round++) {
            for (String type : eventTypes) {
                AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
                evt.eventId = "evt-qa-" + UUID.randomUUID();
                evt.dedupKey = type + ":" + round + ":" + UUID.randomUUID();
                evt.sessionId = opaqueSession.sessionId();
                evt.saveId = opaqueSession.saveId();
                evt.playerUuid = opaqueSession.playerUuid();
                evt.timestampMs = System.currentTimeMillis();
                evt.eventType = type;
                evt.summary = "QA ordinary event " + type;
                bridge.enqueueEvent(evt);
            }
            bridge.flushEventsAsync();
        }
        for (int i = 0; i < 5; i++) {
            bridge.flushEventsAsync();
        }
        ui.settle(100L);

        // 2. Trigger local controls via both DialogueViewState and AriaBridgeService directly.
        assertTrue(ui.viewState.issueLocalControl(bridge, AllowedActionType.FOLLOW));
        assertTrue(ui.viewState.issueLocalControl(bridge, AllowedActionType.STAY));
        assertTrue(bridge.issueLocalControl(AllowedActionType.FOLLOW));
        assertTrue(bridge.issueLocalControl(AllowedActionType.STAY));

        // 3. Submit fixed local movement phrases via DialogueViewState.submitDraft AND AriaBridgeService.sendMessage.
        ui.viewState.setDraftInput("跟我来");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, ui.viewState.submitDraft(bridge, false));
        ui.viewState.setDraftInput("在这里等我");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, ui.viewState.submitDraft(bridge, false));

        String directFollowReq = bridge.sendMessage("跟我来", false);
        String directStayReq = bridge.sendMessage("在这里等我", false);
        assertFalse(directFollowReq.isBlank());
        assertFalse(directStayReq.isBlank());
        ui.settle(100L);

        // Core J1 invariant: strictly ZERO model provider calls across all ordinary events + local controls!
        assertEquals(0, modelCalls.get(), "Ordinary game events and local controls MUST trigger 0 model calls");
        assertEquals(0, gameBridge.mainHandCaptureCalls.get(), "Local controls/events must not trigger held-item capture");
        assertTrue(ui.deliveredErrors.isEmpty());
        assertEquals(
                List.of(
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY,
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY,
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY,
                        AllowedActionType.FOLLOW,
                        AllowedActionType.STAY),
                gameBridge.appliedActions);

        // Sanity check: an explicit player question afterward DOES invoke the counted provider exactly once.
        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
        ui.awaitUntil(
                () -> modelCalls.get() == 1 && !ui.viewState.isPending(),
                5_000L,
                "Expected explicit question to invoke model provider once");
        assertEquals(1, modelCalls.get());
        assertTrue(ui.deliveredReplies.stream().anyMatch(r -> r.dialogue.contains("minecraft:compass")));
    }

    @Test
    void scenario6_cancellationTimeoutAndProviderExceptionsRecoverCleanly() throws Exception {
        OfflineTestModelProvider realOffline = new OfflineTestModelProvider();
        SessionContext opaqueSession = randomOpaqueSession(UUID.randomUUID().toString());
        HeldItemSnapshot compass = HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());
        HeldItemSnapshot brassHand = HeldItemSnapshot.of("create:brass_hand", "黄铜手部零件", 2, 0, 0, List.of(), Map.of());

        // --- 6a. Explicit cancellation drops late reply and next question succeeds ---
        {
            CountDownLatch started = new CountDownLatch(1);
            AtomicReference<CancellationToken> tokenRef = new AtomicReference<>();
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> delayedSource = new CompletableFuture<>();
            AtomicReference<NativeTurnRequest> cancelledReqRef = new AtomicReference<>();
            AtomicInteger callNum = new AtomicInteger(0);

            NativeModelProvider cancelDouble = testDouble("qa_cancel_double", (req, token) -> {
                if (callNum.incrementAndGet() == 1) {
                    cancelledReqRef.set(req);
                    tokenRef.set(token);
                    started.countDown();
                    return delayedSource.thenApply(r -> r);
                }
                return realOffline.generateReply(req, token);
            });

            JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, cancelDouble, 5_000L);
            MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
            gameBridge.liveSession.set(opaqueSession);
            gameBridge.mainHand.set(compass);
            AriaBridgeService bridge = track(new AriaBridgeService(runtime, gameBridge, Runnable::run));
            UiTestHarness ui = new UiTestHarness();
            ui.attachTo(bridge);
            bridge.onSessionStarted(opaqueSession);
            ui.pumpUi();

            ui.viewState.setDraftInput(DEFAULT_QUESTION);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
            assertTrue(started.await(5, TimeUnit.SECONDS));

            assertTrue(ui.viewState.cancelActiveRequest(bridge));
            ui.pumpUi();
            assertFalse(ui.viewState.isPending());
            assertTrue(ui.viewState.wasLastRequestCancelled());
            assertTrue(tokenRef.get().isCancelled());

            // Release cancelled request late -> MUST be discarded with 0 ARIA and 0 ERROR entries.
            delayedSource.complete(realOffline.generateReply(cancelledReqRef.get(), CancellationToken.NONE).join());
            ui.settle(100L);
            assertEquals(0, ui.replyCallbackCount.get(), "Cancelled turn late reply must be dropped");
            assertEquals(0L, ui.countRole(DialogueViewState.EntryRole.ARIA));
            assertTrue(ui.deliveredErrors.isEmpty());

            // Next question succeeds cleanly.
            gameBridge.mainHand.set(brassHand);
            ui.viewState.setDraftInput(DEFAULT_QUESTION);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
            ui.awaitUntil(
                    () -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                    5_000L,
                    "Expected recovery after cancel");
            assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ARIA));
            assertTrue(ui.deliveredReplies.get(0).dialogue.contains("create:brass_hand"));
            assertEquals(0, runtime.inFlightCount());
        }

        // --- 6b. Slow provider timeout surfaces "timeout", clears pending, drops late reply, next question succeeds ---
        {
            AtomicInteger callNum = new AtomicInteger(0);
            AtomicReference<CancellationToken> slowTokenRef = new AtomicReference<>();
            AtomicReference<NativeTurnRequest> slowReqRef = new AtomicReference<>();
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> slowSource = new CompletableFuture<>();

            NativeModelProvider timeoutDouble = testDouble("qa_timeout_double", (req, token) -> {
                if (callNum.incrementAndGet() == 1) {
                    slowReqRef.set(req);
                    slowTokenRef.set(token);
                    return slowSource.thenApply(r -> r);
                }
                return realOffline.generateReply(req, token);
            });

            JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, timeoutDouble, 120L);
            MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
            gameBridge.liveSession.set(opaqueSession);
            gameBridge.mainHand.set(compass);
            AriaBridgeService bridge = track(new AriaBridgeService(runtime, gameBridge, Runnable::run));
            UiTestHarness ui = new UiTestHarness();
            ui.attachTo(bridge);
            bridge.onSessionStarted(opaqueSession);
            ui.pumpUi();

            ui.viewState.setDraftInput(DEFAULT_QUESTION);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));

            ui.awaitUntil(
                    () -> ui.deliveredErrors.size() == 1 && !ui.viewState.isPending(),
                    5_000L,
                    "Expected timeout error to reach UI");

            assertEquals("timeout", ui.deliveredErrors.get(0).errorCode());
            assertFalse(ui.viewState.isPending());
            assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ERROR));
            assertEquals(0L, ui.countRole(DialogueViewState.EntryRole.ARIA));
            assertTrue(slowTokenRef.get().isCancelled());
            assertEquals("timeout", slowTokenRef.get().cancellationReason());

            // Late completion after timeout must be dropped.
            slowSource.complete(realOffline.generateReply(slowReqRef.get(), CancellationToken.NONE).join());
            ui.settle(100L);
            assertEquals(0, ui.replyCallbackCount.get(), "Late reply after timeout must be dropped");

            // Next question succeeds cleanly.
            ui.viewState.setDraftInput(DEFAULT_QUESTION);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
            ui.awaitUntil(
                    () -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                    5_000L,
                    "Expected next question after timeout to succeed");
            assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ARIA));
            assertTrue(ui.deliveredReplies.get(0).dialogue.contains("minecraft:compass"));
            assertEquals(0, runtime.inFlightCount());
        }

        // --- 6c. Sync throw + async failure + malformed null reply -> provider_error, then clean recovery ---
        {
            AtomicInteger callNum = new AtomicInteger(0);
            NativeModelProvider faultyDouble = testDouble("qa_faulty_double", (req, token) -> {
                int n = callNum.incrementAndGet();
                return switch (n) {
                    case 1 -> throw new RuntimeException("qa_simulated_sync_crash");
                    case 2 -> CompletableFuture.failedFuture(new IllegalStateException("qa_simulated_async_crash"));
                    case 3 -> CompletableFuture.completedFuture(null);
                    default -> realOffline.generateReply(req, token);
                };
            });

            JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, faultyDouble, 5_000L);
            MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
            gameBridge.liveSession.set(opaqueSession);
            gameBridge.mainHand.set(brassHand);
            AriaBridgeService bridge = track(new AriaBridgeService(runtime, gameBridge, Runnable::run));
            UiTestHarness ui = new UiTestHarness();
            ui.attachTo(bridge);
            bridge.onSessionStarted(opaqueSession);
            ui.pumpUi();

            for (int expectedErrors = 1; expectedErrors <= 3; expectedErrors++) {
                int targetCount = expectedErrors;
                ui.viewState.setDraftInput(DEFAULT_QUESTION);
                assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
                ui.awaitUntil(
                        () -> ui.deliveredErrors.size() == targetCount && !ui.viewState.isPending(),
                        5_000L,
                        "Expected provider_error #" + targetCount);
                assertEquals("provider_error", ui.deliveredErrors.get(targetCount - 1).errorCode());
                assertEquals(0, ui.replyCallbackCount.get());
                assertFalse(ui.viewState.isPending());
            }

            // 4th turn recovers cleanly via real OfflineTestModelProvider.
            ui.viewState.setDraftInput(DEFAULT_QUESTION);
            assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(bridge, false));
            ui.awaitUntil(
                    () -> ui.replyCallbackCount.get() == 1 && !ui.viewState.isPending(),
                    5_000L,
                    "Expected clean recovery after provider exceptions");
            assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ARIA));
            assertTrue(ui.deliveredReplies.get(0).dialogue.contains("[离线测试模式]"));
            assertTrue(ui.deliveredReplies.get(0).dialogue.contains("create:brass_hand"));
            assertEquals(0, runtime.inFlightCount());
        }
    }

    @Test
    void scenario7_javaLiveModeFailsClosedAndNeverSilentlyFabricatesReplies() throws Exception {
        assertEquals(
                NativeRuntimeMode.JAVA_LIVE,
                AriaConfig.DEFAULT_RUNTIME_MODE,
                "Production default runtime mode must remain JAVA_LIVE");

        // 7a. Production factory McRegistrationHooks.createBridgeService(JAVA_LIVE) -> fail-closed
        AriaBridgeService liveBridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000)));
        assertTrue(liveBridge.isNativeJavaMode());
        assertEquals(NativeRuntimeMode.JAVA_LIVE, liveBridge.getRuntimeMode());

        SessionContext opaqueSession = randomOpaqueSession(UUID.randomUUID().toString());
        MainHandOnlyGameBridge gameBridge = new MainHandOnlyGameBridge();
        gameBridge.liveSession.set(opaqueSession);
        gameBridge.mainHand.set(HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()));
        liveBridge.setGameBridge(gameBridge);

        UiTestHarness ui = new UiTestHarness();
        ui.attachTo(liveBridge);
        liveBridge.onSessionStarted(opaqueSession);
        ui.pumpUi();

        assertEquals(ConnectionState.DEGRADED, liveBridge.getConnectionState());
        assertFalse(ui.viewState.isOffline());

        ui.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, ui.viewState.submitDraft(liveBridge, false));

        ui.awaitUntil(
                () -> ui.deliveredErrors.size() == 1 && !ui.viewState.isPending(),
                5_000L,
                "Expected JAVA_LIVE to surface live_provider_not_configured");
        ui.settle(80L);

        assertEquals(0, ui.replyCallbackCount.get(), "JAVA_LIVE MUST invoke onReplyReceived 0 times");
        assertEquals(0L, ui.countRole(DialogueViewState.EntryRole.ARIA), "JAVA_LIVE MUST NOT fabricate any ARIA reply");
        assertEquals(1L, ui.countRole(DialogueViewState.EntryRole.ERROR), "JAVA_LIVE MUST show explicit error entry");
        assertFalse(ui.viewState.isPending());

        RecordedError err = ui.deliveredErrors.get(0);
        assertEquals("live_provider_not_configured", err.errorCode());
        assertFalse(err.userMessage().contains("[离线测试模式]"));
        assertTrue(err.userMessage().contains("正式模式"));

        // 7b. Defense-in-depth: even if someone injects a test provider into JAVA_LIVE, it is NEVER invoked!
        AtomicInteger testProviderInvocations = new AtomicInteger(0);
        OfflineTestModelProvider realOffline = new OfflineTestModelProvider();
        NativeModelProvider spyTestProvider = testDouble("spy_offline_in_live", (req, token) -> {
            testProviderInvocations.incrementAndGet();
            return realOffline.generateReply(req, token);
        });
        JavaTurnRuntime guardedLiveRuntime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, spyTestProvider, 5_000L);
        AriaBridgeService guardedLiveBridge = track(new AriaBridgeService(guardedLiveRuntime, gameBridge, Runnable::run));
        UiTestHarness guardedUi = new UiTestHarness();
        guardedUi.attachTo(guardedLiveBridge);
        guardedLiveBridge.onSessionStarted(opaqueSession);
        guardedUi.pumpUi();

        guardedUi.viewState.setDraftInput(DEFAULT_QUESTION);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, guardedUi.viewState.submitDraft(guardedLiveBridge, false));
        guardedUi.awaitUntil(
                () -> guardedUi.deliveredErrors.size() == 1 && !guardedUi.viewState.isPending(),
                5_000L,
                "Expected guarded JAVA_LIVE to fail closed");
        guardedUi.settle(50L);

        assertEquals(0, testProviderInvocations.get(), "JAVA_LIVE MUST NEVER call any isTestProvider()==true provider");
        assertEquals(0, guardedUi.replyCallbackCount.get());
        assertEquals("live_provider_not_configured", guardedUi.deliveredErrors.get(0).errorCode());
    }

    @FunctionalInterface
    private interface ProviderReplyFn {
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> apply(
                NativeTurnRequest request, CancellationToken cancellationToken);
    }

    private static NativeModelProvider testDouble(String id, ProviderReplyFn fn) {
        return new NativeModelProvider() {
            @Override
            public String providerId() {
                return id;
            }

            @Override
            public String modeTag() {
                return OfflineTestModelProvider.MODE_TAG;
            }

            @Override
            public boolean isTestProvider() {
                return true;
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                return fn.apply(request, cancellationToken);
            }
        };
    }
}
