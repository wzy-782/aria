package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.CompanionPresencePolicy;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.PlanningMemoryPort.HomeCoordinate;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnPlanningProvider;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Independent Wave 3B bridge and presence verification suite covering:
 * - {@link CompanionPresencePolicy#evaluateGeometry} 48.0 vs 48.1, STAY, unloaded, dead, cross-dim, return
 * - Separation before dispatch (0 HTTP / evidence / planning / memory writes; local summon & mute still work)
 * - Mid-turn separation and mid-turn character switch suppression
 * - Immutable {@link PinnedCrosshairTarget} binding across async capture and tool rounds vs direct local commands
 * - Strict {@code actionAppliedVerified} gating
 * - P2 #1 {@link ConnectionState} retention across {@code java_local_planning} and {@code offline_fallback}
 * - Single-delivery ambient/mood forwarding, mute + in-flight cancellation, dedup, TTL, and pending preservation
 * - Active-turn priority, unconfigured/offline fail-closed ambient guards, and bridge port forwarding
 */
class Wave3BPresenceAndBridgeTest {

    private static final String LOOPBACK_API_KEY = "sk-wave3b-loopback-only-test";
    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-w3b-alpha",
            "save-w3b-alpha",
            "aaaaaaaa-1111-2222-3333-444444444444");

    private final List<AriaBridgeService> services = new ArrayList<>();
    private final List<JavaTurnRuntime> runtimes = new ArrayList<>();
    private final List<OpenAiCompatibleCloudProvider> cloudProviders = new ArrayList<>();
    private final List<LocalModpackKnowledgeService> knowledgeServices = new ArrayList<>();
    private final List<LoopbackHttpServer> servers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService s : services) {
            try {
                s.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        services.clear();
        for (JavaTurnRuntime r : runtimes) {
            try {
                r.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        runtimes.clear();
        for (OpenAiCompatibleCloudProvider p : cloudProviders) {
            try {
                p.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        cloudProviders.clear();
        for (LocalModpackKnowledgeService k : knowledgeServices) {
            try {
                k.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        knowledgeServices.clear();
        for (LoopbackHttpServer srv : servers) {
            srv.close();
        }
        servers.clear();
        ActiveCompanionRegistry.clearAll();
    }

    @Test
    void evaluateGeometryEnforces48BlockBoundaryStayUnloadedDeadWrongDimAndReturn() {
        // Exactly 48.0 blocks (48.0^2 = 2304.0): allowed (even when companion is in STAY mode or occluded).
        CompanionPresencePolicy.PresenceCheckResult atBoundary = CompanionPresencePolicy.evaluateGeometry(
                true, false, true, true, true, 48.0D * 48.0D, PlanningCompanionId.EMBER);
        assertTrue(atBoundary.present(), "Exact 48.0 blocks must remain PRESENT");
        assertEquals(CompanionPresencePolicy.PresenceStatus.PRESENT, atBoundary.status());
        assertEquals(PlanningCompanionId.EMBER, atBoundary.activeCharacter());
        assertEquals("", atBoundary.errorCode());
        assertEquals("", atBoundary.userMessage());

        // 48.1 blocks (2313.61 > 2304.0): rejected with companion_separated and Simplified Chinese recall hint.
        CompanionPresencePolicy.PresenceCheckResult beyondBoundary = CompanionPresencePolicy.evaluateGeometry(
                true, false, true, true, true, 48.1D * 48.1D, PlanningCompanionId.EMBER);
        assertFalse(beyondBoundary.present(), "48.1 blocks must be rejected");
        assertEquals(CompanionPresencePolicy.PresenceStatus.TOO_FAR, beyondBoundary.status());
        assertEquals("companion_separated", beyondBoundary.errorCode());
        assertTrue(beyondBoundary.userMessage().contains("Ember"), beyondBoundary.userMessage());
        assertTrue(beyondBoundary.userMessage().contains("/aria summon"), beyondBoundary.userMessage());
        assertTrue(beyondBoundary.userMessage().contains("召唤按键"), beyondBoundary.userMessage());

        // Unloaded chunk -> rejected without force-loading.
        CompanionPresencePolicy.PresenceCheckResult unloadedCompanion = CompanionPresencePolicy.evaluateGeometry(
                true, false, true, false, true, 16.0D, PlanningCompanionId.LYRA);
        assertFalse(unloadedCompanion.present());
        assertEquals(CompanionPresencePolicy.PresenceStatus.UNLOADED_CHUNK, unloadedCompanion.status());
        assertEquals("companion_separated", unloadedCompanion.errorCode());
        assertTrue(unloadedCompanion.userMessage().contains("Lyra"));
        assertTrue(unloadedCompanion.userMessage().contains("/aria summon"));
        assertTrue(unloadedCompanion.userMessage().contains("召唤按键"));

        CompanionPresencePolicy.PresenceCheckResult unloadedOwner = CompanionPresencePolicy.evaluateGeometry(
                true, false, false, true, true, 16.0D, PlanningCompanionId.ARIA);
        assertFalse(unloadedOwner.present());
        assertEquals(CompanionPresencePolicy.PresenceStatus.UNLOADED_CHUNK, unloadedOwner.status());
        assertEquals("companion_separated", unloadedOwner.errorCode());

        // Dead / removed -> rejected.
        CompanionPresencePolicy.PresenceCheckResult dead = CompanionPresencePolicy.evaluateGeometry(
                false, false, true, true, true, 4.0D, PlanningCompanionId.ARIA);
        assertFalse(dead.present());
        assertEquals(CompanionPresencePolicy.PresenceStatus.COMPANION_MISSING_OR_DEAD, dead.status());
        assertEquals("companion_separated", dead.errorCode());
        assertTrue(dead.userMessage().contains("Aria"));
        assertTrue(dead.userMessage().contains("/aria summon"));
        assertTrue(dead.userMessage().contains("召唤按键"));

        CompanionPresencePolicy.PresenceCheckResult removed = CompanionPresencePolicy.evaluateGeometry(
                true, true, true, true, true, 4.0D, PlanningCompanionId.ARIA);
        assertFalse(removed.present());
        assertEquals(CompanionPresencePolicy.PresenceStatus.COMPANION_MISSING_OR_DEAD, removed.status());
        assertEquals("companion_separated", removed.errorCode());

        // Wrong dimension -> rejected.
        CompanionPresencePolicy.PresenceCheckResult wrongDim = CompanionPresencePolicy.evaluateGeometry(
                true, false, true, true, false, -1.0D, PlanningCompanionId.EMBER);
        assertFalse(wrongDim.present());
        assertEquals(CompanionPresencePolicy.PresenceStatus.WRONG_DIMENSION, wrongDim.status());
        assertEquals("companion_separated", wrongDim.errorCode());
        assertTrue(wrongDim.userMessage().contains("Ember"));
        assertTrue(wrongDim.userMessage().contains("/aria summon"));
        assertTrue(wrongDim.userMessage().contains("召唤按键"));

        // Returning back within 48 blocks -> allowed again.
        CompanionPresencePolicy.PresenceCheckResult returned = CompanionPresencePolicy.evaluateGeometry(
                true, false, true, true, true, 10.0D * 10.0D, PlanningCompanionId.EMBER);
        assertTrue(returned.present());
        assertEquals(CompanionPresencePolicy.PresenceStatus.PRESENT, returned.status());
        assertEquals("", returned.errorCode());
    }

    @Test
    void separationBeforeDispatchStopsHttpEvidencePlanningMemoryWritesAndKeepsSummonAndMuteWorking()
            throws Exception {
        LoopbackHttpServer http = startServer((exchange, body) ->
                chatJsonResponse("{\"dialogue\":\"你好\",\"overhead_bubble\":\"你好\"}"));
        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 5_000L));

        AtomicInteger evidenceCalls = new AtomicInteger(0);
        AtomicInteger planningCalls = new AtomicInteger(0);
        AtomicInteger memoryWrites = new AtomicInteger(0);
        CountingPlanningMemoryPort memoryPort = new CountingPlanningMemoryPort(memoryWrites);

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(emptyKnowledge(1L)));
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider realEvidence = new DefaultTurnEvidenceProvider(
                knowledge,
                new SaveScopedInventoryService(vis),
                vis,
                null,
                new DefaultExternalKnowledgeLookupService(),
                new SaveScopedExplorationService(vis));
        AdventurePlanningService realPlanning = new AdventurePlanningService(
                knowledge,
                new SaveScopedInventoryService(vis),
                vis,
                memoryPort);

        TurnEvidenceProvider countingEvidence = (session, msg, ctx) -> {
            evidenceCalls.incrementAndGet();
            return realEvidence.resolveEvidence(session, msg, ctx);
        };
        TurnPlanningProvider countingPlanning = new TurnPlanningProvider() {
            @Override
            public PlanningTurnBundle preparePlanningTurn(
                    String requestId,
                    SessionContext session,
                    String playerMessage,
                    TurnGameContextCapture gameContext,
                    KnowledgeEvidenceBundle knowledgeBundle) {
                planningCalls.incrementAndGet();
                return realPlanning.preparePlanningTurn(requestId, session, playerMessage, gameContext, knowledgeBundle);
            }

            @Override
            public PlanningMemoryPort memoryPort() {
                return memoryPort;
            }
        };

        ControllableBridge bridge = new ControllableBridge();
        bridge.activeCompanion.set(PlanningCompanionId.EMBER);
        RecordingUi ui = new RecordingUi();

        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setTurnEvidenceProvider(countingEvidence);
        service.setTurnPlanningProvider(countingPlanning);
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // First complete one live turn so connectionState is CONNECTED_LIVE.
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("你好", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());
        int baselineHttp = http.hitCount();
        int baselineEvidence = evidenceCalls.get();
        int baselinePlanning = planningCalls.get();
        int baselineMemoryWrites = memoryWrites.get();

        // Separate companion before dispatch.
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.separated(
                PlanningCompanionId.EMBER,
                "Ember 离得太远了（超过 48 格），暂时听不到你说话。你可以按召唤按键或输入 /aria summon 把她叫回来。"));

        // 2-arg sendMessage while separated.
        ui.clearEvents();
        ui.errorLatch = new CountDownLatch(1);
        String req2 = service.sendMessage("前面有什么？", false);
        assertFalse(req2.isBlank());
        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS));
        assertFalse(ui.pending.get());
        assertFalse(service.hasActiveTurnOrDispatch());
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());
        assertEquals(List.of("companion_separated"), ui.errorCodes);
        assertTrue(ui.errorMessages.get(0).contains("Ember"));
        assertTrue(ui.errorMessages.get(0).contains("/aria summon"));
        assertTrue(ui.errorMessages.get(0).contains("召唤按键"));

        // 3-arg sendMessage with PinnedCrosshairTarget while separated.
        PinnedCrosshairTarget pin = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY, "astral_fauna:void_stalker", "Void Stalker", "astral_fauna",
                10.0D, 64.0D, 10.0D, true, 5.0D, System.currentTimeMillis(), "pinned");
        ui.clearEvents();
        ui.errorLatch = new CountDownLatch(1);
        String req3 = service.sendMessage("这个生物危险吗？", false, pin);
        assertFalse(req3.isBlank());
        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS));
        assertFalse(ui.pending.get());
        assertFalse(service.hasActiveTurnOrDispatch());
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());
        assertEquals(List.of("companion_separated"), ui.errorCodes);
        assertTrue(ui.replies.isEmpty());

        assertEquals(baselineHttp, http.hitCount(), "Separated dispatch must trigger 0 cloud HTTP calls");
        assertEquals(baselineEvidence, evidenceCalls.get(), "Separated dispatch must trigger 0 TurnEvidenceProvider calls");
        assertEquals(baselinePlanning, planningCalls.get(), "Separated dispatch must trigger 0 TurnPlanningProvider calls");
        assertEquals(baselineMemoryWrites, memoryWrites.get(), "Separated dispatch must trigger 0 memory writes");

        // Summon and mute still work while separated.
        assertTrue(service.summonOrCallCompanion());
        assertEquals(1, bridge.summonCalls.get());
        service.setSilentMode(true);
        assertTrue(service.isSilentMode());
        assertTrue(runtime.isSilentMode());
        service.setSilentMode(false);
        assertFalse(service.isSilentMode());
        assertFalse(runtime.isSilentMode());
    }

    @Test
    void midTurnSeparationSuppressesReplyBubbleMoodGestureAndKeepsConnectionState() throws Exception {
        CountDownLatch serverEntered = new CountDownLatch(1);
        CountDownLatch releaseReply = new CountDownLatch(1);
        AtomicInteger callIdx = new AtomicInteger(0);
        LoopbackHttpServer http = startServer((exchange, body) -> {
            int n = callIdx.incrementAndGet();
            if (n == 1) {
                return chatJsonResponse("{\"dialogue\":\"初始连接成功。\",\"overhead_bubble\":\"就绪\"}");
            }
            serverEntered.countDown();
            try {
                assertTrue(releaseReply.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return chatJsonResponse(
                    "{\"dialogue\":\"我感觉很开心！\",\"overhead_bubble\":\"真开心\","
                            + "\"mood\":\"happy\",\"gesture\":\"nod\"}");
        });
        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 10_000L));
        ControllableBridge bridge = new ControllableBridge();
        RecordingUi ui = new RecordingUi();

        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // Establish CONNECTED_LIVE first.
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("你好", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());

        ui.clearEvents();
        bridge.appliedCues.clear();
        bridge.bubbles.clear();
        ui.errorLatch = new CountDownLatch(1);

        String reqId = service.sendMessage("今天天气怎么样？", false);
        assertTrue(serverEntered.await(5, TimeUnit.SECONDS), "HTTP turn must reach loopback server");

        // Companion separates > 48.1 blocks mid-turn while model call is in flight.
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.separated(
                PlanningCompanionId.ARIA,
                "Aria 离得太远了（超过 48 格），暂时听不到你说话。你可以按召唤按键或输入 /aria summon 把她叫回来。"));
        releaseReply.countDown();

        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS), "Mid-turn separation must emit companion_separated");
        Thread.sleep(50L);

        assertFalse(ui.pending.get());
        assertFalse(service.hasActiveTurnOrDispatch());
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());
        assertEquals(List.of("companion_separated"), ui.errorCodes);
        assertEquals(List.of(reqId), ui.errorRequestIds);
        assertTrue(ui.replies.isEmpty(), "Mid-turn separation must suppress reply");
        assertTrue(ui.bubbles.isEmpty(), "Mid-turn separation must suppress UI overhead bubble");
        assertTrue(bridge.bubbles.isEmpty(), "Mid-turn separation must suppress entity overhead bubble");
        assertTrue(bridge.appliedCues.isEmpty(), "Mid-turn separation must suppress entity mood & gesture cues");
        assertAll(
                "Mid-turn separation must suppress mood callback and prevent tracked mood mutation",
                () -> assertTrue(ui.moodChanges.isEmpty(),
                        "Mid-turn separation must suppress UI onMoodChanged callback, got: " + ui.moodChanges),
                () -> assertEquals(CompanionMood.CALM, service.getCurrentMood(),
                        "Mid-turn separation must not mutate tracked mood"));
    }

    @Test
    void midTurnCharacterSwitchSuppressesReplyBubbleMoodGestureAndKeepsConnectionState() throws Exception {
        CountDownLatch serverEntered = new CountDownLatch(1);
        CountDownLatch releaseReply = new CountDownLatch(1);
        AtomicInteger callIdx = new AtomicInteger(0);
        LoopbackHttpServer http = startServer((exchange, body) -> {
            int n = callIdx.incrementAndGet();
            if (n == 1) {
                return chatJsonResponse("{\"dialogue\":\"准备好了。\",\"overhead_bubble\":\"就绪\"}");
            }
            serverEntered.countDown();
            try {
                assertTrue(releaseReply.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return chatJsonResponse(
                    "{\"dialogue\":\"我是 Aria！\",\"overhead_bubble\":\"Aria 气泡\","
                            + "\"mood\":\"happy\",\"gesture\":\"wave\"}");
        });
        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 10_000L));
        ControllableBridge bridge = new ControllableBridge();
        RecordingUi ui = new RecordingUi();

        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // Establish CONNECTED_LIVE.
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("你好", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());

        // Case A: Active character switches on GameThreadBridge mid-turn before reply settles.
        ui.clearEvents();
        bridge.appliedCues.clear();
        bridge.bubbles.clear();
        service.sendMessage("聊聊吧", false);
        assertTrue(serverEntered.await(5, TimeUnit.SECONDS));

        bridge.activeCompanion.set(PlanningCompanionId.EMBER);
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.EMBER));
        releaseReply.countDown();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (service.hasActiveTurnOrDispatch() && System.nanoTime() < deadline) {
            Thread.sleep(5L);
        }
        Thread.sleep(50L);

        assertFalse(ui.pending.get());
        assertFalse(service.hasActiveTurnOrDispatch());
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());
        assertTrue(ui.replies.isEmpty(), "Mid-turn character switch must suppress stale companion reply");
        assertTrue(ui.bubbles.isEmpty(), "Mid-turn character switch must suppress stale overhead bubble");
        assertTrue(bridge.bubbles.isEmpty());
        assertTrue(bridge.appliedCues.isEmpty(), "Mid-turn character switch must suppress stale mood & gesture");
        assertTrue(ui.moodChanges.isEmpty(),
                "Mid-turn character switch before notification must suppress stale mood change");
        assertTrue(ui.errorCodes.isEmpty());

        // Case B: Explicit onCompanionCharacterSwitched mid-turn cancels in-flight turn and clears entity cues.
        CountDownLatch slowEntered = new CountDownLatch(1);
        CountDownLatch slowRelease = new CountDownLatch(1);
        LoopbackHttpServer http2 = startServer((exchange, body) -> {
            slowEntered.countDown();
            try {
                slowRelease.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return chatJsonResponse("{\"dialogue\":\"迟到的 Lyra 回复\",\"mood\":\"curious\",\"gesture\":\"nod\"}");
        });
        OpenAiCompatibleCloudProvider cloud2 = createCloudProvider(http2.baseUrl());
        JavaTurnRuntime runtime2 = track(JavaTurnRuntime.forLiveCloud(cloud2, 10_000L));
        ControllableBridge bridge2 = new ControllableBridge();
        bridge2.activeCompanion.set(PlanningCompanionId.LYRA);
        bridge2.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.LYRA));
        RecordingUi ui2 = new RecordingUi();
        AriaBridgeService service2 = track(new AriaBridgeService(runtime2, bridge2, Runnable::run));
        service2.setUiCallback(ui2);
        service2.onSessionStarted(SESSION_ALPHA);

        service2.sendMessage("看看周围", false);
        assertTrue(slowEntered.await(5, TimeUnit.SECONDS));
        bridge2.activeCompanion.set(PlanningCompanionId.ARIA);
        bridge2.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA));
        service2.onCompanionCharacterSwitched(SESSION_ALPHA, PlanningCompanionId.LYRA, PlanningCompanionId.ARIA);
        slowRelease.countDown();
        Thread.sleep(60L);

        assertFalse(ui2.pending.get());
        assertTrue(ui2.replies.isEmpty());
        assertTrue(ui2.bubbles.isEmpty());
        assertTrue(bridge2.appliedCues.isEmpty());
        assertEquals(1, bridge2.clearedCuesCalls.get(),
                "onCompanionCharacterSwitched must invoke clearCompanionDialogueCuesOnServerThread");
    }

    @Test
    void pinnedTargetRemainsBoundImmutablyAcrossAsyncCaptureAndToolRoundWhileDirectLocalBypasses()
            throws Exception {
        AtomicInteger roundCounter = new AtomicInteger(0);
        List<String> capturedHttpBodies = new CopyOnWriteArrayList<>();
        LoopbackHttpServer http = startServer((exchange, body) -> {
            capturedHttpBodies.add(body);
            if (roundCounter.incrementAndGet() == 1) {
                return chatJsonResponse(
                        "{\"tool_requests\":[{\"call_id\":\"t1\",\"tool_name\":\"get_mod_list\","
                                + "\"arguments\":{},\"reason\":\"check mods\"}]}");
            }
            return chatJsonResponse(
                    "{\"dialogue\":\"这是虚空潜行者，当前生命未知但属于敌对目标。\",\"overhead_bubble\":\"注意安全\"}");
        });

        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 10_000L));
        List<String> observedToolNames = new CopyOnWriteArrayList<>();
        runtime.setPlanningToolExecutor(new PlanningToolExecutorPort() {
            @Override
            public PlanningLoopConfig loopConfig() {
                return PlanningLoopConfig.defaults();
            }

            @Override
            public List<String> availableToolNames() {
                return List.of();
            }

            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest request,
                    ExecutionContext context,
                    com.aria.companion.protocol.CancellationToken cancellationToken) {
                observedToolNames.add(request.toolName());
                return new PlanningToolResult(
                        request.callId(),
                        request.toolName(),
                        true,
                        false,
                        "ok",
                        "installed: astral_fauna",
                        List.of(),
                        List.of(),
                        List.of());
            }

            @Override
            public boolean isExternalRetrievalAvailable() {
                return false;
            }
        });

        PinnedCrosshairTarget rawPin = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "Void Stalker",
                "astral_fauna",
                12.5D,
                65.0D,
                8.5D,
                true,
                4.2D,
                100_000L,
                "pinned_entity");
        CompletableFuture<GameThreadBridge.TurnServerCaptureResult> deferredCapture = new CompletableFuture<>();
        ControllableBridge bridge = new ControllableBridge();
        bridge.customSendCapture = (session, pin) -> deferredCapture;
        RecordingUi ui = new RecordingUi();

        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("这个生物危险吗？", false, rawPin);
        assertTrue(ui.pending.get());
        assertTrue(service.hasActiveTurnOrDispatch());

        // Complete async capture with reconciled pinned target.
        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 100_000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "entity",
                "astral_fauna:void_stalker",
                "Void Stalker",
                null,
                null,
                null,
                null,
                null,
                100_000L,
                "minecraft:overworld",
                List.of(),
                null,
                null,
                "minecraft:plains");
        deferredCapture.complete(new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                ctx,
                rawPin,
                List.of()));

        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("get_mod_list"), observedToolNames);
        assertEquals(2, capturedHttpBodies.size(), "Expected 2 HTTP rounds (tool request + final answer)");
        for (int i = 0; i < capturedHttpBodies.size(); i++) {
            JsonObject userCtx = extractUserContext(capturedHttpBodies.get(i));
            assertTrue(userCtx.has("pinned_target"), "Round " + (i + 1) + " must keep pinned_target");
            assertEquals("astral_fauna:void_stalker",
                    userCtx.getAsJsonObject("pinned_target").get("registry_id").getAsString());
        }

        // Direct local command ("跟我来") with a pinned target still bypasses cloud & pins cleanly.
        int hitsBeforeDirect = http.hitCount();
        bridge.customSendCapture = null;
        ui.clearEvents();
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("跟我来", false, rawPin);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(hitsBeforeDirect, http.hitCount(), "Direct local command must bypass cloud HTTP");
        assertEquals(1, ui.replies.size());
        assertTrue(ui.replies.get(0).actionAppliedVerified);
        assertEquals("FOLLOW", ui.replies.get(0).action.type);
    }

    @Test
    void actionAppliedVerifiedOnlyTrueOnAppliedForCurrentSessionAndCompanion() throws Exception {
        QueuedOutcomeBridge bridge = new QueuedOutcomeBridge();
        AtomicInteger submitCalls = new AtomicInteger(0);
        LoopbackHttpServer http = startServer((exchange, body) ->
                chatJsonResponse("{\"dialogue\":\"我先看看。\",\"action\":{\"type\":\"FOLLOW\"}}"));
        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 5_000L));
        RecordingUi ui = new RecordingUi();

        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // 1. ApplyOutcome.APPLIED for current session & companion -> actionAppliedVerified == true
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("跟我来", false);
        assertEquals(1, bridge.drainServerTasks());
        assertTrue(ui.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(1, ui.replies.size());
        assertTrue(ui.replies.get(0).actionAppliedVerified);

        // 2. ApplyOutcome.FAILED_UNAVAILABLE -> companion_absent error, 0 replies
        ui.clearEvents();
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        ui.errorLatch = new CountDownLatch(1);
        service.sendMessage("留在这里", false);
        assertEquals(1, bridge.drainServerTasks());
        assertTrue(ui.errorLatch.await(3, TimeUnit.SECONDS));
        assertTrue(ui.replies.isEmpty());
        assertEquals(List.of("companion_absent"), ui.errorCodes);
        assertTrue(ui.errorMessages.get(0).contains("按召唤按键"),
                () -> "Expected '按召唤按键' recall hint in companion_absent message, got: " + ui.errorMessages.get(0));

        // 3. ApplyOutcome.REJECTED_STALE -> suppressed, 0 replies
        ui.clearEvents();
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
        service.sendMessage("跟我来", false);
        assertEquals(1, bridge.drainServerTasks());
        Thread.sleep(40L);
        assertTrue(ui.replies.isEmpty());
        assertTrue(ui.errorCodes.isEmpty());

        // 4. Companion switched before server thread apply -> rejected, 0 replies
        ui.clearEvents();
        bridge.nextOutcome.set(GameThreadBridge.ApplyOutcome.APPLIED);
        bridge.activeCompanion.set(PlanningCompanionId.ARIA);
        service.sendMessage("跟我来", false);
        bridge.activeCompanion.set(PlanningCompanionId.EMBER);
        assertEquals(1, bridge.drainServerTasks());
        Thread.sleep(40L);
        assertTrue(ui.replies.isEmpty(), "Companion switch before apply must suppress verified action reply");

        // 5. LLM reply (even if model emitted action.type = FOLLOW) -> actionAppliedVerified == false
        ui.clearEvents();
        bridge.runSync.set(true);
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("附近有什么？", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(1, ui.replies.size());
        assertFalse(ui.replies.get(0).actionAppliedVerified,
                "Cloud LLM reply must never set actionAppliedVerified=true");
        assertEquals(0, submitCalls.get());
    }

    @Test
    void p2ConnectionStatePreservesConnectedLiveAndDegradedAcrossLocalPlanningAndOfflineFallback()
            throws Exception {
        AtomicInteger nextHttpStatus = new AtomicInteger(200);
        LoopbackHttpServer http = startServer((exchange, body) -> {
            if (nextHttpStatus.get() == 401) {
                return new HttpResponsePayload(401, "{\"error\":{\"message\":\"bad api key\"}}");
            }
            return chatJsonResponse("{\"dialogue\":\"云端回复成功。\",\"overhead_bubble\":\"已连接\"}");
        });
        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 5_000L));
        ControllableBridge bridge = new ControllableBridge();
        RecordingUi ui = new RecordingUi();

        AtomicBoolean returnLocalPlanning = new AtomicBoolean(false);
        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setTurnPlanningProvider(new TurnPlanningProvider() {
            @Override
            public PlanningTurnBundle preparePlanningTurn(
                    String requestId,
                    SessionContext session,
                    String playerMessage,
                    TurnGameContextCapture gameContext,
                    KnowledgeEvidenceBundle knowledgeBundle) {
                if (!returnLocalPlanning.get()) {
                    return PlanningTurnBundle.passthrough("aria");
                }
                return new PlanningTurnBundle(
                        true,
                        "aria",
                        "GOAL_LIFECYCLE",
                        PlanningGoalAction.PAUSE,
                        "goal-1",
                        true,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        PlayerPreferenceProfile.empty("aria"),
                        "已暂停当前目标。",
                        List.of(),
                        "好的，当前目标已暂停。",
                        "已暂停目标",
                        PlanningQueryBudget.empty(),
                        0,
                        List.of(),
                        null,
                        List.of(),
                        List.of(),
                        0,
                        0,
                        false,
                        false,
                        false);
            }
        });
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        // 1. Live turn -> CONNECTED_LIVE
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("你好", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());

        // 2. Local planning fast-path (status="ok", mode="java_local_planning") while CONNECTED_LIVE -> stays CONNECTED_LIVE
        returnLocalPlanning.set(true);
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("先暂停目标", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        AriaProtocolModels.CompanionReplyResponse localReply1 = ui.replies.get(ui.replies.size() - 1);
        assertEquals("ok", localReply1.status);
        assertEquals(JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG, localReply1.mode);
        assertEquals(ConnectionState.CONNECTED_LIVE, service.getConnectionState());

        // 3. HTTP 401 -> transitions to DEGRADED
        returnLocalPlanning.set(false);
        nextHttpStatus.set(401);
        ui.errorLatch = new CountDownLatch(1);
        service.sendMessage("再问一句", false);
        assertTrue(ui.errorLatch.await(5, TimeUnit.SECONDS));
        assertEquals(ConnectionState.DEGRADED, service.getConnectionState());

        // 4. Local planning fast-path while DEGRADED -> stays DEGRADED
        returnLocalPlanning.set(true);
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("继续暂停", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        AriaProtocolModels.CompanionReplyResponse localReply2 = ui.replies.get(ui.replies.size() - 1);
        assertEquals("ok", localReply2.status);
        assertEquals(JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG, localReply2.mode);
        assertEquals(ConnectionState.DEGRADED, service.getConnectionState());

        // 5. "offline_fallback" reply from CONNECTED_LIVE -> transitions to DEGRADED;
        //    "java_local_planning" with status="ok" keeps CONNECTED_LIVE while status="error" transitions to DEGRADED (#9).
        AtomicReference<String> modeToEmit = new AtomicReference<>("java_live");
        AtomicReference<String> statusToEmit = new AtomicReference<>("ok");
        NativeTurnRuntimePort stubRuntime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest req) {
                AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
                r.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
                r.requestId = req.requestId();
                r.sessionId = req.session().sessionId();
                r.saveId = req.session().saveId();
                r.playerUuid = req.session().playerUuid();
                r.status = statusToEmit.get();
                r.mode = modeToEmit.get();
                r.dialogue = "回复";
                return new SimpleHandle(req.requestId(), req.session(), CompletableFuture.completedFuture(r));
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
        RecordingUi ui2 = new RecordingUi();
        AriaBridgeService service2 = track(new AriaBridgeService(stubRuntime, bridge, Runnable::run));
        service2.setUiCallback(ui2);
        service2.onSessionStarted(SESSION_ALPHA);

        ui2.replyLatch = new CountDownLatch(1);
        service2.sendMessage("第一问", false);
        assertTrue(ui2.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service2.getConnectionState());

        modeToEmit.set(JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG);
        statusToEmit.set("ok");
        ui2.replyLatch = new CountDownLatch(1);
        service2.sendMessage("本地规划正常", false);
        assertTrue(ui2.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service2.getConnectionState());

        statusToEmit.set("error");
        ui2.replyLatch = new CountDownLatch(1);
        service2.sendMessage("本地规划异常", false);
        assertTrue(ui2.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(ConnectionState.DEGRADED, service2.getConnectionState());

        modeToEmit.set("java_live");
        statusToEmit.set("ok");
        ui2.replyLatch = new CountDownLatch(1);
        service2.sendMessage("恢复连接", false);
        assertTrue(ui2.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(ConnectionState.CONNECTED_LIVE, service2.getConnectionState());

        modeToEmit.set("offline_fallback");
        statusToEmit.set("degraded");
        ui2.replyLatch = new CountDownLatch(1);
        service2.sendMessage("第二问", false);
        assertTrue(ui2.replyLatch.await(3, TimeUnit.SECONDS));
        assertEquals(ConnectionState.DEGRADED, service2.getConnectionState());
    }

    @Test
    void ambientAndMoodForwardingRespectsMuteCancelsInFlightDedupsRejectsExpiredAndPreservesPending()
            throws Exception {
        CountDownLatch ambientEntered = new CountDownLatch(1);
        CountDownLatch releaseInFlightAmbient = new CountDownLatch(1);
        AtomicBoolean holdAmbient = new AtomicBoolean(true);
        List<String> capturedTurnBodies = new CopyOnWriteArrayList<>();

        LoopbackHttpServer http = startServer((exchange, body) -> {
            if (body.contains("event_category")) {
                if (holdAmbient.get()) {
                    ambientEntered.countDown();
                    try {
                        releaseInFlightAmbient.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return chatJsonResponse(
                        "{\"system_notice\":\"前面有发光的植物，小心点。\",\"mood\":\"curious\","
                                + "\"gesture\":\"head_tilt\",\"look_at_target\":true}");
            }
            capturedTurnBodies.add(body);
            JsonObject userCtx = extractUserContext(body);
            if (userCtx.has("pending_observation")
                    && userCtx.get("player_message").getAsString().contains("刚才")) {
                String obsId = userCtx.getAsJsonObject("pending_observation")
                        .get("observation_id").getAsString();
                return chatJsonResponse(
                        "{\"dialogue\":\"我刚才留意到了那株发光植物。\",\"addressed_observation_id\":\""
                                + obsId + "\"}");
            }
            return chatJsonResponse("{\"dialogue\":\"火把可用木棍和煤炭合成。\",\"overhead_bubble\":\"火把配方\"}");
        });

        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime mutedRuntime = track(JavaTurnRuntime.forLiveCloud(cloud, 10_000L));
        ControllableBridge mutedBridge = new ControllableBridge();
        RecordingUi mutedUi = new RecordingUi();
        AriaBridgeService mutedService = track(new AriaBridgeService(mutedRuntime, mutedBridge, Runnable::run));
        mutedService.setUiCallback(mutedUi);
        mutedService.onSessionStarted(SESSION_ALPHA);

        // 1. In-flight ambient callback cancelled/suppressed when muted mid-flight.
        AmbientReactionRequest ambientReq1 = new AmbientReactionRequest(
                SESSION_ALPHA,
                "aria",
                CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "发现未见过的模组方块：「星光花」",
                "星光花",
                "前方",
                "minecraft:overworld",
                "day",
                1.0D,
                List.of())
                .withTarget("lumina_flora:starlight_bloom", 10.5D, 64.0D, 12.5D);

        CompletableFuture<AmbientReactionResult> inFlightFuture = mutedService.dispatchAmbientReaction(ambientReq1);
        assertTrue(ambientEntered.await(5, TimeUnit.SECONDS));

        mutedService.setSilentMode(true);
        AmbientReactionResult mutedResult = inFlightFuture.get(5, TimeUnit.SECONDS);
        releaseInFlightAmbient.countDown();
        Thread.sleep(50L);

        assertEquals(AmbientReactionResult.STATUS_SKIPPED_MUTED, mutedResult.status());
        assertTrue(mutedUi.ambientObservations.isEmpty(), "Muted in-flight ambient must deliver 0 UI callbacks");
        assertTrue(mutedUi.moodChanges.isEmpty(), "Muted in-flight ambient must deliver 0 mood changes");
        assertTrue(mutedBridge.appliedCues.isEmpty(), "Muted in-flight ambient must apply 0 entity cues");

        // 2. Fresh unmuted service: test live ambient delivery once + pending preservation across unrelated turn.
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 10_000L));
        ControllableBridge bridge = new ControllableBridge();
        RecordingUi ui = new RecordingUi();
        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        bridge.cueLatch = new CountDownLatch(1);
        holdAmbient.set(false);
        ui.ambientLatch = new CountDownLatch(1);
        ui.moodLatch = new CountDownLatch(1);
        AmbientReactionResult liveAmbient = service.dispatchAmbientReaction(ambientReq1).get(5, TimeUnit.SECONDS);
        assertTrue(liveAmbient.isOk(), () -> "Expected ok ambient result, got status=" + liveAmbient.status());
        assertTrue(ui.ambientLatch.await(5, TimeUnit.SECONDS));
        assertTrue(ui.moodLatch.await(5, TimeUnit.SECONDS));
        assertTrue(bridge.cueLatch.await(5, TimeUnit.SECONDS));

        assertEquals(1, ui.ambientObservations.size());
        assertEquals(1, ui.moodChanges.size());
        assertEquals(CompanionMood.CURIOUS, ui.moodChanges.get(0).mood());
        assertEquals("ambient", ui.moodChanges.get(0).source());
        assertEquals(CompanionMood.CURIOUS, service.getCurrentMood());
        assertEquals(1, bridge.appliedCues.size());
        assertTrue(bridge.appliedCues.get(0).lookAtTarget());
        assertTrue(service.getPendingObservation().isPresent());
        String obsId = service.getPendingObservation().get().observationId();

        // 3. Intervening unrelated turn must NOT consume pendingObservation.
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("火把怎么合成？", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(service.getPendingObservation().isPresent(),
                "Unrelated turn without addressed_observation_id must preserve pendingObservation");

        // 4. Follow-up "刚才你发现什么了？" receives pending_observation on wire and consumes it cleanly.
        ui.replyLatch = new CountDownLatch(1);
        service.sendMessage("刚才你发现什么了？", false);
        assertTrue(ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(service.getPendingObservation().isEmpty(),
                "Follow-up addressing pending observation must consume it");
        JsonObject followUpCtx = extractUserContext(capturedTurnBodies.get(capturedTurnBodies.size() - 1));
        assertTrue(followUpCtx.has("pending_observation"));
        assertEquals(obsId, followUpCtx.getAsJsonObject("pending_observation").get("observation_id").getAsString());

        // 5. Dedup duplicate observationId and reject expired observations.
        ui.clearEvents();
        long now = System.currentTimeMillis();
        PendingCompanionObservation dupA = new PendingCompanionObservation(
                "obs-dup-fixed",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "lumina_flora:starlight_bloom",
                "星光花",
                "前方",
                1.0D, 64.0D, 2.0D, true,
                "发现星光花",
                "前面有星光花。",
                CompanionMood.CURIOUS,
                now,
                now + 60_000L);
        PendingCompanionObservation otherB = new PendingCompanionObservation(
                "obs-other-fixed",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "lumina_flora:moon_reed",
                "月光芦苇",
                "左侧",
                2.0D, 64.0D, 2.0D, true,
                "发现月光芦苇",
                "左边有月光芦苇。",
                CompanionMood.CURIOUS,
                now,
                now + 60_000L);
        PendingCompanionObservation expired = new PendingCompanionObservation(
                "obs-expired-fixed",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "lumina_flora:moon_reed",
                "月光芦苇",
                "左侧",
                2.0D, 64.0D, 2.0D, true,
                "已过期观察",
                "已过期提示。",
                CompanionMood.CURIOUS,
                now - 10_000L,
                now - 1_000L);

        runtime.recordPendingObservation(SESSION_ALPHA, dupA);
        runtime.recordPendingObservation(SESSION_ALPHA, dupA);
        runtime.recordPendingObservation(SESSION_ALPHA, otherB);
        runtime.recordPendingObservation(SESSION_ALPHA, dupA);
        runtime.recordPendingObservation(SESSION_ALPHA, expired);
        Thread.sleep(40L);

        long dupDeliveries = ui.ambientObservations.stream()
                .filter(o -> "obs-dup-fixed".equals(o.observationId()))
                .count();
        long expiredDeliveries = ui.ambientObservations.stream()
                .filter(o -> "obs-expired-fixed".equals(o.observationId()))
                .count();
        assertEquals(1L, dupDeliveries, "Duplicate observationId must be delivered exactly once");
        assertEquals(0L, expiredDeliveries, "Expired observation must be rejected");
        assertEquals("obs-dup-fixed", service.getPendingObservation().map(PendingCompanionObservation::observationId).orElse(""));
    }

    @Test
    void offlineUnconfiguredOfflineTestActiveTurnPriorityAndForwardingWorkCleanly() throws Exception {
        AtomicInteger unexpectedHttpHits = new AtomicInteger(0);
        LoopbackHttpServer http = startServer((exchange, body) -> {
            unexpectedHttpHits.incrementAndGet();
            return chatJsonResponse("{\"dialogue\":\"不应触发\"}");
        });

        AmbientReactionRequest sampleReq = new AmbientReactionRequest(
                SESSION_ALPHA,
                "aria",
                CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_BIOME_OR_DIMENSION,
                "玩家进入了新的群系：「starlight_glade」。",
                "starlight_glade",
                "",
                "minecraft:overworld",
                "day",
                1.0D,
                List.of());

        // 1. JAVA_OFFLINE_TEST -> skipped_offline, 0 fabricated notices
        JavaTurnRuntime offlineRuntime = track(JavaTurnRuntime.forOfflineTest(5_000L));
        RecordingUi offlineUi = new RecordingUi();
        AriaBridgeService offlineService = track(new AriaBridgeService(offlineRuntime, GameThreadBridge.NO_OP, Runnable::run));
        offlineService.setUiCallback(offlineUi);
        offlineService.onSessionStarted(SESSION_ALPHA);
        AmbientReactionResult offlineRes = offlineService.dispatchAmbientReaction(sampleReq).get(3, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_MUTED, offlineRes.status());
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_OFFLINE,
                offlineRuntime.submitAmbientReaction(sampleReq).get(3, TimeUnit.SECONDS).status());
        assertTrue(offlineUi.ambientObservations.isEmpty());

        // 2. JAVA_LIVE unconfigured -> skipped_unconfigured, 0 fabricated notices
        JavaTurnRuntime unconfRuntime = track(JavaTurnRuntime.forLiveUnconfigured(5_000L));
        RecordingUi unconfUi = new RecordingUi();
        AriaBridgeService unconfService = track(new AriaBridgeService(unconfRuntime, GameThreadBridge.NO_OP, Runnable::run));
        unconfService.setUiCallback(unconfUi);
        unconfService.onSessionStarted(SESSION_ALPHA);
        AmbientReactionResult unconfRes = unconfService.dispatchAmbientReaction(sampleReq).get(3, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED, unconfRes.status());
        assertTrue(unconfUi.ambientObservations.isEmpty());

        // 3. Active-turn priority: pending capture before submitTurn makes hasActiveTurnOrDispatch() true and blocks ambient!
        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime liveRuntime = track(JavaTurnRuntime.forLiveCloud(cloud, 5_000L));
        ControllableBridge bridge = new ControllableBridge();
        CompletableFuture<GameThreadBridge.TurnServerCaptureResult> pendingCapture = new CompletableFuture<>();
        bridge.customSendCapture = (session, pin) -> pendingCapture;

        AriaBridgeService liveService = track(new AriaBridgeService(liveRuntime, bridge, Runnable::run));
        liveService.onSessionStarted(SESSION_ALPHA);

        // Forwarding checks: getCurrentMood, getPendingObservation, isCompanionBusyInCombat, setDialogueFocused
        assertEquals(CompanionMood.CALM, liveService.getCurrentMood());
        assertTrue(liveService.getPendingObservation().isEmpty());
        bridge.busyInCombat.set(true);
        assertTrue(liveService.isCompanionBusyInCombat());
        bridge.busyInCombat.set(false);
        assertFalse(liveService.isCompanionBusyInCombat());
        liveService.setDialogueFocused(true);
        liveService.setDialogueFocused(false);
        assertEquals(List.of(Boolean.TRUE, Boolean.FALSE), bridge.dialogueFocusHistory);

        // Start turn while capture future is still incomplete (before submitTurn).
        liveService.sendMessage("我手里这是什么？", false);
        assertTrue(liveService.hasActiveTurnOrDispatch(),
                "hasActiveTurnOrDispatch() must be true while bridge capture is pending before submitTurn");

        AmbientReactionResult blockedAmbient = liveService.dispatchAmbientReaction(sampleReq).get(3, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_MUTED, blockedAmbient.status());
        assertEquals(0, unexpectedHttpHits.get(), "Active turn capture must block ambient HTTP calls");

        liveService.cancelActiveRequest();
        pendingCapture.cancel(true);
        assertFalse(liveService.hasActiveTurnOrDispatch());

        // Offline / ended session -> skipped_offline
        liveService.onSessionEnded();
        AmbientReactionResult afterEnd = liveService.dispatchAmbientReaction(sampleReq).get(3, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_OFFLINE, afterEnd.status());
        assertEquals(0, unexpectedHttpHits.get());
    }

    @Test
    void crossDimensionAndSwitchGuardsSuppressStaleAmbientRepliesMoodAndUnvalidatedPins() throws Exception {
        // #5(a) + #5(d): Cross-dimension ambient suppression, cross-dim sendMessage suppression, and pre-submit separated ambient guard.
        CountDownLatch ambientEntered = new CountDownLatch(1);
        CountDownLatch releaseAmbient = new CountDownLatch(1);
        CountDownLatch turnEntered = new CountDownLatch(1);
        CountDownLatch releaseTurn = new CountDownLatch(1);
        LoopbackHttpServer http = startServer((exchange, body) -> {
            if (body.contains("event_category")) {
                ambientEntered.countDown();
                try {
                    assertTrue(releaseAmbient.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return chatJsonResponse(
                        "{\"system_notice\":\"前面有发光的植物。\",\"mood\":\"curious\","
                                + "\"gesture\":\"head_tilt\",\"look_at_target\":true}");
            }
            turnEntered.countDown();
            try {
                assertTrue(releaseTurn.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return chatJsonResponse(
                    "{\"dialogue\":\"这是主世界的对话。\",\"overhead_bubble\":\"主世界气泡\","
                            + "\"mood\":\"happy\",\"gesture\":\"nod\"}");
        });

        OpenAiCompatibleCloudProvider cloud = createCloudProvider(http.baseUrl());
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(cloud, 10_000L));
        ControllableBridge bridge = new ControllableBridge();
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(
                PlanningCompanionId.ARIA, "minecraft:overworld"));
        RecordingUi ui = new RecordingUi();
        AriaBridgeService service = track(new AriaBridgeService(runtime, bridge, Runnable::run));
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION_ALPHA);

        AmbientReactionRequest overworldAmbient = new AmbientReactionRequest(
                SESSION_ALPHA,
                "aria",
                CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "发现未见过的模组方块：「星光花」",
                "星光花",
                "前方",
                "minecraft:overworld",
                "day",
                1.0D,
                List.of())
                .withTarget("lumina_flora:starlight_bloom", 10.5D, 64.0D, 12.5D);

        // #5(a) part 1: Start ambient in overworld, move both player & FOLLOW companion to the_nether mid-flight.
        CompletableFuture<AmbientReactionResult> ambientFuture = service.dispatchAmbientReaction(overworldAmbient);
        assertTrue(ambientEntered.await(5, TimeUnit.SECONDS));
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(
                PlanningCompanionId.ARIA, "minecraft:the_nether"));
        releaseAmbient.countDown();
        AmbientReactionResult ambientRes = ambientFuture.get(5, TimeUnit.SECONDS);
        assertTrue(ambientRes.isOk());
        Thread.sleep(60L);

        assertTrue(ui.ambientObservations.isEmpty(),
                "Cross-dimension ambient observation must be suppressed");
        assertTrue(ui.moodChanges.isEmpty(),
                "Cross-dimension ambient mood callback must be suppressed, got: " + ui.moodChanges);
        assertTrue(bridge.appliedCues.isEmpty(),
                "Cross-dimension ambient cues must be suppressed");
        assertEquals(CompanionMood.CALM, service.getCurrentMood(),
                "Suppressed cross-dimension ambient mood must preserve prior verified CALM mood");

        // #5(a) part 2: Cross-dimension sendMessage reply suppression.
        ui.clearEvents();
        bridge.appliedCues.clear();
        bridge.bubbles.clear();
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(
                PlanningCompanionId.ARIA, "minecraft:overworld"));
        service.sendMessage("附近安全吗？", false);
        assertTrue(turnEntered.await(5, TimeUnit.SECONDS));
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.present(
                PlanningCompanionId.ARIA, "minecraft:the_nether"));
        releaseTurn.countDown();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (service.hasActiveTurnOrDispatch() && System.nanoTime() < deadline) {
            Thread.sleep(5L);
        }
        Thread.sleep(60L);

        assertFalse(service.hasActiveTurnOrDispatch());
        assertFalse(ui.pending.get());
        assertTrue(ui.replies.isEmpty(), "Cross-dimension sendMessage reply must be suppressed");
        assertTrue(ui.bubbles.isEmpty(), "Cross-dimension UI overhead bubble must be suppressed");
        assertTrue(bridge.bubbles.isEmpty(), "Cross-dimension entity overhead bubble must be suppressed");
        assertTrue(bridge.appliedCues.isEmpty(), "Cross-dimension reply cues must be suppressed");
        assertTrue(ui.moodChanges.isEmpty(), "Cross-dimension reply mood change must be suppressed");
        assertTrue(ui.errorCodes.isEmpty(), "Cross-dimension mutual move must suppress cleanly without error");
        assertEquals(CompanionMood.CALM, service.getCurrentMood());

        // #5(d): Direct dispatchAmbientReaction while separated -> STATUS_SKIPPED_OFFLINE with 0 HTTP calls.
        int hitsBeforeSeparated = http.hitCount();
        bridge.presenceResult.set(GameThreadBridge.CompanionPresenceResult.separated(
                PlanningCompanionId.ARIA, "Aria 离得太远了"));
        AmbientReactionResult separatedRes =
                service.dispatchAmbientReaction(overworldAmbient).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_OFFLINE, separatedRes.status());
        assertEquals(hitsBeforeSeparated, http.hitCount(),
                "Separated dispatchAmbientReaction must trigger 0 HTTP calls");

        // #5(b) & #5(c): Companion switch during async checkCompanionPresenceAsync and stray isReply mood with no active turn.
        AtomicReference<DialogueUiCallback> capturedForwarder = new AtomicReference<>();
        NativeTurnRuntimePort forwarderTestRuntime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public void setUiCallback(DialogueUiCallback callback) {
                capturedForwarder.set(callback);
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                throw new UnsupportedOperationException("not needed");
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
        ControllableBridge switchBridge = new ControllableBridge();
        RecordingUi switchUi = new RecordingUi();
        AriaBridgeService switchService = track(new AriaBridgeService(forwarderTestRuntime, switchBridge, Runnable::run));
        switchService.setUiCallback(switchUi);
        switchService.onSessionStarted(SESSION_ALPHA);
        DialogueUiCallback forwarder = capturedForwarder.get();
        assertNotNull(forwarder);

        // #5(c): isReply mood notification when activeTurn == null -> ignored completely.
        forwarder.onMoodChanged(CompanionMood.HAPPY, "reply");
        assertTrue(switchUi.moodChanges.isEmpty(),
                "Stray isReply mood with no active turn must be ignored");
        assertEquals(CompanionMood.CALM, switchService.getCurrentMood());

        // #5(b): Switch companion while checkCompanionPresenceAsync is pending for onAmbientObservation & onMoodChanged.
        CompletableFuture<GameThreadBridge.CompanionPresenceResult> delayedObsPresence = new CompletableFuture<>();
        switchBridge.activeCompanion.set(PlanningCompanionId.ARIA);
        switchBridge.customPresenceCheck = s -> delayedObsPresence;
        long now = System.currentTimeMillis();
        PendingCompanionObservation obs = new PendingCompanionObservation(
                "obs-switch-async-1",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "lumina_flora:star_altar",
                "星坛",
                "前方",
                1.0D, 64.0D, 2.0D, true,
                "发现星坛",
                "前面有星坛。",
                CompanionMood.CURIOUS,
                now,
                now + 60_000L);
        forwarder.onAmbientObservation(obs);
        switchBridge.activeCompanion.set(PlanningCompanionId.EMBER);
        delayedObsPresence.complete(GameThreadBridge.CompanionPresenceResult.present(
                PlanningCompanionId.EMBER, "minecraft:overworld"));
        assertTrue(switchUi.ambientObservations.isEmpty(),
                "Ambient observation must be suppressed when companion switched during async presence check");

        CompletableFuture<GameThreadBridge.CompanionPresenceResult> delayedMoodPresence = new CompletableFuture<>();
        switchBridge.activeCompanion.set(PlanningCompanionId.ARIA);
        switchBridge.customPresenceCheck = s -> delayedMoodPresence;
        forwarder.onMoodChanged(CompanionMood.CURIOUS, "ambient");
        switchBridge.activeCompanion.set(PlanningCompanionId.EMBER);
        delayedMoodPresence.complete(GameThreadBridge.CompanionPresenceResult.present(
                PlanningCompanionId.EMBER, "minecraft:overworld"));
        assertTrue(switchUi.moodChanges.isEmpty(),
                "Ambient mood change must be suppressed when companion switched during async presence check");
        assertEquals(CompanionMood.CALM, switchService.getCurrentMood());

        // #6: When captureTurnContextForSendAsync returns null or throws synchronously, fallback turn request has pinnedTarget == null.
        List<String> wireBodies = new CopyOnWriteArrayList<>();
        LoopbackHttpServer pinHttp = startServer((exchange, body) -> {
            wireBodies.add(body);
            return chatJsonResponse("{\"dialogue\":\"无法确认目标。\",\"overhead_bubble\":\"未锁定\"}");
        });
        OpenAiCompatibleCloudProvider pinCloud = createCloudProvider(pinHttp.baseUrl());
        JavaTurnRuntime pinRuntime = track(JavaTurnRuntime.forLiveCloud(pinCloud, 5_000L));
        ControllableBridge pinBridge = new ControllableBridge();
        RecordingUi pinUi = new RecordingUi();
        AriaBridgeService pinService = track(new AriaBridgeService(pinRuntime, pinBridge, Runnable::run));
        pinService.setUiCallback(pinUi);
        pinService.onSessionStarted(SESSION_ALPHA);

        PinnedCrosshairTarget unvalidatedPin = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "Void Stalker",
                "astral_fauna",
                12.0D, 64.0D, 12.0D, true, 5.0D, now, "raw_unvalidated_pin");

        pinBridge.customSendCapture = (sess, rawPin) -> null;
        pinUi.replyLatch = new CountDownLatch(1);
        pinService.sendMessage("这个生物危险吗？", false, unvalidatedPin);
        assertTrue(pinUi.replyLatch.await(5, TimeUnit.SECONDS));

        pinBridge.customSendCapture = (sess, rawPin) -> {
            throw new IllegalStateException("simulated capture failure");
        };
        pinUi.replyLatch = new CountDownLatch(1);
        pinService.sendMessage("这个生物危险吗？", false, unvalidatedPin);
        assertTrue(pinUi.replyLatch.await(5, TimeUnit.SECONDS));

        assertEquals(2, wireBodies.size());
        for (String wireBody : wireBodies) {
            JsonObject userCtx = extractUserContext(wireBody);
            assertFalse(userCtx.has("pinned_target"),
                    "Fallback capture after null/throwing captureTurnContextForSendAsync must clear pinnedTarget (no raw pin on wire)");
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private <T> T track(T resource) {
        if (resource instanceof AriaBridgeService s) {
            services.add(s);
        } else if (resource instanceof JavaTurnRuntime r) {
            runtimes.add(r);
        } else if (resource instanceof OpenAiCompatibleCloudProvider p) {
            cloudProviders.add(p);
        } else if (resource instanceof LocalModpackKnowledgeService k) {
            knowledgeServices.add(k);
        }
        return resource;
    }

    private OpenAiCompatibleCloudProvider createCloudProvider(String baseUrl) {
        SessionCredentialStore creds = new SessionCredentialStore();
        creds.setSessionCredential(LOOPBACK_API_KEY, baseUrl);
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "wave3b-test-model", 10_000, 256);
        return track(new OpenAiCompatibleCloudProvider(() -> cfg, creds));
    }

    private LoopbackHttpServer startServer(HttpHandlerFn fn) throws IOException {
        LoopbackHttpServer srv = new LoopbackHttpServer(fn);
        servers.add(srv);
        return srv;
    }

    private static RuntimeKnowledgeCapture emptyKnowledge(long gen) {
        return new RuntimeKnowledgeCapture(
                gen, 1_000_000L, List.of(), Map.of(), List.of(), List.of(), true, List.of(), List.of());
    }

    private static HttpResponsePayload chatJsonResponse(String assistantContentJson) {
        String resp = "{\"id\":\"w3b-chat\",\"model\":\"wave3b-test-model\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                + ProtocolConstants.GSON.toJson(assistantContentJson)
                + "},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":50,\"completion_tokens\":20,\"total_tokens\":70}}";
        return new HttpResponsePayload(200, resp);
    }

    private static JsonObject extractUserContext(String rawBody) {
        JsonObject root = JsonParser.parseString(rawBody).getAsJsonObject();
        JsonArray messages = root.getAsJsonArray("messages");
        String userContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        return JsonParser.parseString(userContent).getAsJsonObject();
    }

    @FunctionalInterface
    private interface HttpHandlerFn {
        HttpResponsePayload handle(HttpExchange exchange, String body) throws IOException;
    }

    private record HttpResponsePayload(int status, String body) {}

    private static final class LoopbackHttpServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor = Executors.newCachedThreadPool();
        private final AtomicInteger hits = new AtomicInteger(0);

        LoopbackHttpServer(HttpHandlerFn handler) throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.setExecutor(executor);
            this.server.createContext("/v1/chat/completions", exchange -> {
                try {
                    hits.incrementAndGet();
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    HttpResponsePayload payload = handler.handle(exchange, body);
                    byte[] bytes = payload.body().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(payload.status(), bytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(bytes);
                    }
                } finally {
                    exchange.close();
                }
            });
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        }

        int hitCount() {
            return hits.get();
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private record AppliedCue(
            CompanionMood mood,
            boolean moodExplicit,
            CompanionGesture gesture,
            boolean lookAtTarget,
            String targetId) {}

    private record MoodChangeEvent(CompanionMood mood, String source) {}

    private static final class ControllableBridge implements GameThreadBridge {
        final AtomicReference<SessionContext> liveSession = new AtomicReference<>(SESSION_ALPHA);
        final AtomicReference<PlanningCompanionId> activeCompanion =
                new AtomicReference<>(PlanningCompanionId.ARIA);
        final AtomicReference<CompanionPresenceResult> presenceResult =
                new AtomicReference<>(CompanionPresenceResult.present(PlanningCompanionId.ARIA));
        final AtomicBoolean busyInCombat = new AtomicBoolean(false);
        final AtomicInteger summonCalls = new AtomicInteger(0);
        final AtomicInteger clearedCuesCalls = new AtomicInteger(0);
        final List<String> bubbles = new CopyOnWriteArrayList<>();
        final List<AppliedCue> appliedCues = new CopyOnWriteArrayList<>();
        final List<Boolean> dialogueFocusHistory = new CopyOnWriteArrayList<>();
        volatile CountDownLatch cueLatch = new CountDownLatch(0);
        volatile java.util.function.Function<SessionContext, CompletableFuture<CompanionPresenceResult>>
                customPresenceCheck;
        volatile java.util.function.BiFunction<
                SessionContext, PinnedCrosshairTarget, CompletableFuture<TurnServerCaptureResult>> customSendCapture;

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
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            return CompletableFuture.completedFuture(MainHandCaptureResult.of(
                    HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of()),
                    "minecraft:overworld",
                    100_000L));
        }

        @Override
        public CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
            CompanionPresenceResult res = presenceResult.get();
            return res != null ? res : CompanionPresenceResult.present(activeCompanion.get());
        }

        @Override
        public CompletableFuture<CompanionPresenceResult> checkCompanionPresenceAsync(SessionContext session) {
            var fn = this.customPresenceCheck;
            if (fn != null) {
                return fn.apply(session);
            }
            return GameThreadBridge.super.checkCompanionPresenceAsync(session);
        }

        @Override
        public CompletableFuture<TurnServerCaptureResult> captureTurnContextForSendAsync(
                SessionContext session, PinnedCrosshairTarget rawPinnedTarget) {
            var fn = this.customSendCapture;
            if (fn != null) {
                return fn.apply(session, rawPinnedTarget);
            }
            return GameThreadBridge.super.captureTurnContextForSendAsync(session, rawPinnedTarget);
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            return ApplyOutcome.APPLIED;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            summonCalls.incrementAndGet();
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

        @Override
        public PlanningCompanionId activeCompanion(SessionContext session) {
            return activeCompanion.get();
        }

        @Override
        public void setDialogueFocusedOnServerThread(SessionContext session, boolean focused) {
            dialogueFocusHistory.add(focused);
        }

        @Override
        public boolean isCompanionBusyInCombat(SessionContext session) {
            return busyInCombat.get();
        }

        @Override
        public void applyCompanionCuesOnServerThread(
                SessionContext session,
                CompanionMood mood,
                boolean moodExplicit,
                CompanionGesture gesture,
                boolean lookAtTarget,
                String targetId,
                boolean hasTargetPos,
                double targetX,
                double targetY,
                double targetZ) {
            appliedCues.add(new AppliedCue(mood, moodExplicit, gesture, lookAtTarget, targetId));
            cueLatch.countDown();
        }

        @Override
        public void clearCompanionDialogueCuesOnServerThread(SessionContext session) {
            clearedCuesCalls.incrementAndGet();
        }
    }

    private static final class QueuedOutcomeBridge implements GameThreadBridge {
        final Queue<Runnable> serverTasks = new ConcurrentLinkedQueue<>();
        final AtomicBoolean runSync = new AtomicBoolean(false);
        final AtomicReference<ApplyOutcome> nextOutcome = new AtomicReference<>(ApplyOutcome.APPLIED);
        final AtomicReference<PlanningCompanionId> activeCompanion =
                new AtomicReference<>(PlanningCompanionId.ARIA);

        int drainServerTasks() {
            int n = 0;
            Runnable task;
            while ((task = serverTasks.poll()) != null) {
                task.run();
                n++;
            }
            return n;
        }

        @Override
        public void runOnServerThread(Runnable task) {
            if (runSync.get()) {
                task.run();
            } else {
                serverTasks.add(task);
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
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
            return SESSION_ALPHA.equals(session);
        }

        @Override
        public PlanningCompanionId activeCompanion(SessionContext session) {
            return activeCompanion.get();
        }
    }

    private static final class RecordingUi implements DialogueUiCallback {
        final List<AriaProtocolModels.CompanionReplyResponse> replies = new CopyOnWriteArrayList<>();
        final List<String> errorCodes = new CopyOnWriteArrayList<>();
        final List<String> errorRequestIds = new CopyOnWriteArrayList<>();
        final List<String> errorMessages = new CopyOnWriteArrayList<>();
        final List<String> bubbles = new CopyOnWriteArrayList<>();
        final List<PendingCompanionObservation> ambientObservations = new CopyOnWriteArrayList<>();
        final List<MoodChangeEvent> moodChanges = new CopyOnWriteArrayList<>();
        final AtomicBoolean pending = new AtomicBoolean(false);
        volatile CountDownLatch replyLatch = new CountDownLatch(1);
        volatile CountDownLatch errorLatch = new CountDownLatch(1);
        volatile CountDownLatch ambientLatch = new CountDownLatch(1);
        volatile CountDownLatch moodLatch = new CountDownLatch(1);

        void clearEvents() {
            replies.clear();
            errorCodes.clear();
            errorRequestIds.clear();
            errorMessages.clear();
            bubbles.clear();
            ambientObservations.clear();
            moodChanges.clear();
        }

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
            replies.add(reply);
            replyLatch.countDown();
        }

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {
            errorRequestIds.add(requestId);
            errorCodes.add(errorCode);
            errorMessages.add(userMessage);
            errorLatch.countDown();
        }

        @Override
        public void onPendingChanged(boolean isPending, String activeRequestId) {
            pending.set(isPending);
        }

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {}

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
            bubbles.add(bubbleText);
        }

        @Override
        public void onSessionChanged(SessionContext newSession) {}

        @Override
        public void onAmbientObservation(PendingCompanionObservation observation) {
            ambientObservations.add(observation);
            ambientLatch.countDown();
        }

        @Override
        public void onMoodChanged(CompanionMood mood, String source) {
            moodChanges.add(new MoodChangeEvent(mood, source));
            moodLatch.countDown();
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

    private static final class CountingPlanningMemoryPort implements PlanningMemoryPort {
        private final AtomicInteger writes;

        CountingPlanningMemoryPort(AtomicInteger writes) {
            this.writes = writes;
        }

        @Override
        public SavePlayerPlanningSnapshot loadSnapshot(SessionContext session) {
            return new SavePlayerPlanningSnapshot(
                    session.saveId(),
                    session.playerUuid(),
                    PlayerPreferenceProfile.empty("aria"),
                    List.of(),
                    null,
                    null,
                    false,
                    "");
        }

        @Override
        public Optional<SessionProposalState> getSessionProposals(SessionContext session) {
            return Optional.empty();
        }

        @Override
        public void recordSessionProposals(SessionContext session, SessionProposalState proposals) {
            writes.incrementAndGet();
        }

        @Override
        public void clearSessionProposals(SessionContext session) {
            writes.incrementAndGet();
        }

        @Override
        public SelectionResolution resolvePlayerSelection(
                SessionContext session, String playerMessage, String explicitRouteIdOrNull) {
            return SelectionResolution.noActiveProposals();
        }

        @Override
        public MemoryMutationOutcome applyGuardedMutation(
                SessionContext session, PendingMemoryMutation mutation, boolean turnStillCurrentAndUninterrupted) {
            writes.incrementAndGet();
            return MemoryMutationOutcome.rejected("not_expected");
        }

        @Override
        public void onSessionEnded(SessionContext session) {}

        @Override
        public Optional<HomeCoordinate> getHome(SessionContext session) {
            return Optional.empty();
        }

        @Override
        public void setHome(SessionContext session, HomeCoordinate home) {
            writes.incrementAndGet();
        }
    }
}
