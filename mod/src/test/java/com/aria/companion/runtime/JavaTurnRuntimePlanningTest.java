package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AiRouteProposal;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JavaTurnRuntimePlanningTest {

    private static final SessionContext SESSION_A =
            new SessionContext("sess-j4-a", "save-j4-a", "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_B =
            new SessionContext("sess-j4-b", "save-j4-b", "11111111-2222-3333-4444-555555555555");

    private JavaTurnRuntime runtime;

    @AfterEach
    void tearDown() {
        if (runtime != null) {
            runtime.shutdown();
        }
    }

    @Test
    void executesLocalSelectionFastPathWithZeroCloudCallsInBothJavaLiveAndOfflineModes() throws Exception {
        RecordingMemoryPort memory = new RecordingMemoryPort();
        AtomicInteger providerCalls = new AtomicInteger(0);
        NativeModelProvider neverCalledLiveProvider = liveProvider((req, token) -> {
            providerCalls.incrementAndGet();
            return CompletableFuture.completedFuture(matchingReply(req, "should not be called", "java_live", 1));
        });

        // 1) JAVA_LIVE with configured live provider -> 0 cloud calls, commits confirmed selection!
        runtime = JavaTurnRuntime.forLiveCloud(neverCalledLiveProvider, 5_000L);
        runtime.setPlanningMemoryPort(memory);

        PlanningTurnBundle localSelect = localSelectionBundle(SESSION_A, "req-local-live-1", "ember", "route-2");
        NativeTurnHandle handle = runtime.submitTurn(planningReq("req-local-live-1", SESSION_A, "我选第二个", localSelect));
        AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(5, TimeUnit.SECONDS);

        assertEquals(0, providerCalls.get(), "Local fast path must invoke provider 0 times");
        assertEquals(JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG, reply.mode);
        assertEquals("Ember", reply.speaker);
        assertEquals("NONE", reply.action.type);
        assertNotNull(reply.usage);
        assertEquals(0, reply.usage.inferenceRequests);
        assertFalse(reply.usage.providerReported);
        assertNull(reply.usage.totalTokens);
        assertNotNull(reply.planningResult);
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, reply.planningResult.goalAction());
        assertEquals("route-2", reply.planningResult.persistedGoalId());
        assertEquals(0, reply.planningResult.turnCloudCallsExpected());
        assertEquals(1, memory.appliedMutations.size());
        assertEquals("req-local-live-1", memory.appliedMutations.get(0).sourceRequestId());
        assertTrue(memory.appliedFlags.get(0));
        runtime.shutdown();

        // 2) JAVA_LIVE with NULL provider -> local fast path STILL works cleanly, while non-local MUST fail closed!
        RecordingMemoryPort liveNullMemory = new RecordingMemoryPort();
        runtime = JavaTurnRuntime.forLiveUnconfigured(5_000L);
        runtime.setPlanningMemoryPort(liveNullMemory);

        PlanningTurnBundle localPause = localSelectionBundle(SESSION_A, "req-local-null-1", "aria", "route-2");
        AriaProtocolModels.CompanionReplyResponse localOk =
                runtime.submitTurn(planningReq("req-local-null-1", SESSION_A, "就第二个", localPause))
                        .future()
                        .get(5, TimeUnit.SECONDS);
        assertEquals(JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG, localOk.mode);
        assertEquals(0, localOk.usage.inferenceRequests);
        assertEquals(1, liveNullMemory.appliedMutations.size());

        // Non-local planning turn in JAVA_LIVE with null provider MUST STILL fail closed with live_provider_not_configured!
        PlanningTurnBundle cloudNeeded = cloudProposalBundle(SESSION_A, "req-cloud-needed-1", "aria");
        NativeTurnException ex = assertFailsWithTurnException(
                runtime.submitTurn(planningReq("req-cloud-needed-1", SESSION_A, "刷完地牢后，我现在能干嘛？", cloudNeeded))
                        .future());
        assertEquals(JavaTurnRuntime.LIVE_NOT_CONFIGURED_CODE, ex.errorCode());
        assertEquals(1, liveNullMemory.appliedMutations.size(), "Failed non-local turn must write ZERO memory mutations");
        runtime.shutdown();

        // 3) JAVA_OFFLINE_TEST mode also honors local fast path with 0 provider calls.
        RecordingMemoryPort offlineMemory = new RecordingMemoryPort();
        runtime = JavaTurnRuntime.forOfflineTest(5_000L);
        runtime.setPlanningMemoryPort(offlineMemory);
        PlanningTurnBundle offlineLocal = localSelectionBundle(SESSION_A, "req-local-off-1", "lyra", "route-2");
        AriaProtocolModels.CompanionReplyResponse offReply =
                runtime.submitTurn(planningReq("req-local-off-1", SESSION_A, "第二个", offlineLocal))
                        .future()
                        .get(5, TimeUnit.SECONDS);
        assertEquals(JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG, offReply.mode);
        assertEquals("Lyra", offReply.speaker);
        assertEquals(0, offReply.usage.inferenceRequests);
        assertEquals(1, offlineMemory.appliedMutations.size());
    }

    @Test
    void neverCommitsPendingMutationOnCancellationTimeoutSessionSwitchOrLateProviderReply() throws Exception {
        RecordingMemoryPort memory = new RecordingMemoryPort();

        // 1) Explicit cancellation + late provider completion -> ZERO memory writes!
        CountDownLatch cancelInvoked = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> cancelDelayedSource = new CompletableFuture<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> cancelExposed =
                cancelDelayedSource.thenApply(r -> r);

        CountDownLatch timeoutInvoked = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> timeoutDelayedSource = new CompletableFuture<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> timeoutExposed =
                timeoutDelayedSource.thenApply(r -> r);

        CountDownLatch sessionInvoked = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> sessionDelayedSource = new CompletableFuture<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> sessionExposed =
                sessionDelayedSource.thenApply(r -> r);

        NativeModelProvider slowLiveProvider = liveProvider((req, token) -> switch (req.requestId()) {
            case "req-cancel-mem" -> {
                cancelInvoked.countDown();
                yield cancelExposed;
            }
            case "req-timeout-mem" -> {
                timeoutInvoked.countDown();
                yield timeoutExposed;
            }
            case "req-session-mem" -> {
                sessionInvoked.countDown();
                yield sessionExposed;
            }
            default -> CompletableFuture.completedFuture(matchingReply(req, "正常规划建议", "java_live", 1));
        });

        runtime = JavaTurnRuntime.forLiveCloud(slowLiveProvider, 5_000L);
        runtime.setPlanningMemoryPort(memory);

        NativeTurnRequest cancelReq = planningReq(
                "req-cancel-mem", SESSION_A, "接下来干嘛？", cloudProposalBundle(SESSION_A, "req-cancel-mem", "aria"));
        NativeTurnHandle cancelHandle = runtime.submitTurn(cancelReq);
        assertTrue(cancelInvoked.await(3, TimeUnit.SECONDS));
        assertTrue(cancelHandle.cancel("player_cancelled"));
        assertEquals("cancelled", assertFailsWithTurnException(cancelHandle.future()).errorCode());
        cancelDelayedSource.complete(matchingReply(cancelReq, "晚到的回复", "java_live", 1));
        Thread.sleep(60L);
        assertEquals(0, memory.appliedMutations.size(), "Cancelled turn + late reply MUST perform 0 memory writes");

        // 2) Session switch + late provider completion -> ZERO memory writes!
        NativeTurnRequest sessReq = planningReq(
                "req-session-mem", SESSION_A, "接下来干嘛？", cloudProposalBundle(SESSION_A, "req-session-mem", "aria"));
        NativeTurnHandle sessHandle = runtime.submitTurn(sessReq);
        assertTrue(sessionInvoked.await(3, TimeUnit.SECONDS));
        runtime.onSessionChanged(SESSION_B);
        assertEquals("cancelled", assertFailsWithTurnException(sessHandle.future()).errorCode());
        sessionDelayedSource.complete(matchingReply(sessReq, "切存档后的晚到回复", "java_live", 1));
        Thread.sleep(60L);
        assertEquals(0, memory.appliedMutations.size(), "Session-switched turn + late reply MUST perform 0 memory writes");
        runtime.shutdown();

        // 3) Timeout + late provider completion -> ZERO memory writes!
        runtime = JavaTurnRuntime.forLiveCloud(slowLiveProvider, 80L);
        runtime.setPlanningMemoryPort(memory);
        NativeTurnRequest timeoutReq = planningReq(
                "req-timeout-mem", SESSION_A, "接下来干嘛？", cloudProposalBundle(SESSION_A, "req-timeout-mem", "aria"));
        NativeTurnHandle timeoutHandle = runtime.submitTurn(timeoutReq);
        assertTrue(timeoutInvoked.await(3, TimeUnit.SECONDS));
        assertEquals("timeout", assertFailsWithTurnException(timeoutHandle.future()).errorCode());
        timeoutDelayedSource.complete(matchingReply(timeoutReq, "超时后的晚到回复", "java_live", 1));
        Thread.sleep(60L);
        assertEquals(0, memory.appliedMutations.size(), "Timed-out turn + late reply MUST perform 0 memory writes");
    }

    @Test
    void verifiesModelOutputRecordsExactInferenceRequestsAndCommitsGuardedMutationOnSuccess() throws Exception {
        RecordingMemoryPort memory = new RecordingMemoryPort();
        NativeModelProvider liveModel = liveProvider((req, token) -> {
            // Provider forgets to set inferenceRequests (>0) and returns an illegal FOLLOW action + Ember crossover!
            AriaProtocolModels.CompanionReplyResponse reply =
                    matchingReply(req, "找 Ember 帮你合成吧，然后我跟着你。", "java_live", 0);
            reply.action.type = "FOLLOW";
            return CompletableFuture.completedFuture(reply);
        });

        runtime = JavaTurnRuntime.forLiveCloud(liveModel, 5_000L);
        runtime.setPlanningMemoryPort(memory);

        PlanningTurnBundle bundle = cloudProposalBundle(SESSION_A, "req-ver-live-1", "aria");
        NativeTurnHandle handle = runtime.submitTurn(planningReq("req-ver-live-1", SESSION_A, "刷完地牢后，我现在能干嘛？", bundle));
        AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(5, TimeUnit.SECONDS);

        // Verified output clamped action, fell back to groundedReplyZh, recorded inferenceRequests == 1, and committed mutation!
        assertEquals("NONE", reply.action.type);
        assertEquals(bundle.groundedReplyZh(), reply.dialogue);
        assertNotNull(reply.usage);
        assertEquals(1, reply.usage.inferenceRequests);
        assertEquals(1, reply.planningResult.turnCloudCallsExpected());
        assertEquals(1, memory.appliedMutations.size());
        assertEquals("req-ver-live-1", memory.appliedMutations.get(0).sourceRequestId());
    }

    @Test
    void clearsPersistedGoalIdHonestyWhenMemoryPortRejectsGuardedMutation() throws Exception {
        RecordingMemoryPort rejectingMemory = new RecordingMemoryPort();
        rejectingMemory.nextOutcome.set(PlanningMemoryPort.MemoryMutationOutcome.rejected("active_goal_unconfirmed_replace"));

        runtime = JavaTurnRuntime.forLiveUnconfigured(5_000L);
        runtime.setPlanningMemoryPort(rejectingMemory);

        PlanningTurnBundle localSelect = localSelectionBundle(SESSION_A, "req-rej-1", "aria", "route-2");
        AriaProtocolModels.CompanionReplyResponse reply =
                runtime.submitTurn(planningReq("req-rej-1", SESSION_A, "选第二个", localSelect))
                        .future()
                        .get(5, TimeUnit.SECONDS);

        assertEquals(1, rejectingMemory.appliedMutations.size());
        assertNull(reply.planningResult.persistedGoalId(), "Rejected durable write must not claim persistedGoalId");
        assertTrue(reply.planningResult.guardNotes().stream()
                .anyMatch(n -> n.contains("memory_mutation_rejected:active_goal_unconfirmed_replace")));
    }

    @Test
    void executesBoundedMultiRoundToolLoopAndAdmitsNovelAiRoute() throws Exception {
        RecordingMemoryPort memory = new RecordingMemoryPort();
        AtomicInteger roundCounter = new AtomicInteger(0);
        AtomicInteger toolExecutions = new AtomicInteger(0);
        AtomicReference<PlanningTurnBundle> round2PlanningSeen = new AtomicReference<>();

        PlanningToolExecutorPort stubExecutor = new PlanningToolExecutorPort() {
            @Override
            public PlanningLoopConfig loopConfig() {
                return PlanningLoopConfig.defaults();
            }

            @Override
            public List<String> availableToolNames() {
                return List.of("query_observations", "lookup_mod_documentation");
            }

            @Override
            public boolean isExternalRetrievalAvailable() {
                return true;
            }

            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
                toolExecutions.incrementAndGet();
                if ("lookup_mod_documentation".equals(request.toolName())) {
                    ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
                            "ext-doc-starlight-1",
                            "Mystic Arcana Guide",
                            "https://docs.example.test/mysticarcana/ritual",
                            "Starlight Shard Ritual",
                            "mysticarcana",
                            "1.2.0",
                            "1.21.1",
                            "Place a Starlight Shard on a Runic Pedestal at night to begin attunement.",
                            true,
                            false,
                            false,
                            10_000L);
                    return new PlanningToolResult(
                            request.callId(),
                            request.toolName(),
                            true,
                            true,
                            "OK",
                            "Retrieved external guide for Mystic Arcana",
                            List.of(),
                            List.of(doc),
                            List.of());
                }
                PlanningEvidenceItem obsEv = new PlanningEvidenceItem(
                        "ev-obs-ruin-1",
                        "exploration_observation",
                        EvidenceStatus.VERIFIED_CURRENT,
                        10_000L,
                        0L,
                        "exploration_observation",
                        "已观察到的废墟：mysticarcana:starlight_ruin（是否探索完未知）",
                        false,
                        "",
                        Map.of("registry_id", "mysticarcana:starlight_ruin", "encounter_state", "COMPLETED_UNKNOWN"));
                return new PlanningToolResult(
                        request.callId(),
                        request.toolName(),
                        true,
                        false,
                        "OK",
                        "Found 1 observed ruin",
                        List.of(obsEv),
                        List.of(),
                        List.of());
            }
        };

        NativeModelProvider multiRoundProvider = liveProvider((req, token) -> {
            int round = roundCounter.incrementAndGet();
            if (round == 1) {
                AriaProtocolModels.CompanionReplyResponse r1 = matchingReply(req, "", "java_live", 1);
                r1.requestedPlanningTools = List.of(
                        new PlanningToolRequest("call-1", "query_observations", Map.of("kind", "STRUCTURE"), "check ruins"),
                        new PlanningToolRequest("call-2", "lookup_mod_documentation", Map.of("query", "starlight_shard"), "check magic docs"));
                return CompletableFuture.completedFuture(r1);
            }
            round2PlanningSeen.set(req.planningContext());
            AriaProtocolModels.CompanionReplyResponse r2 = matchingReply(
                    req,
                    "结合已观察到的星光遗迹和文档说明，建议先带着手头材料重访遗迹核对祭坛结构（外部文档仅供参考，具体需现场确认）。",
                    "java_live",
                    1);
            r2.proposedAiRoutes = List.of(new AiRouteProposal(
                    "ai_starlight_ritual",
                    "重访星光遗迹并尝试基础共鸣",
                    "magic",
                    RouteOrigin.AI_COMBINED,
                    "了解陌生魔法模组的入门机制，无需造任何机器",
                    "先带好火把和护甲回到先前观察到的星光遗迹，确认是否已有符文基座。",
                    List.of("ev-obs-ruin-1"),
                    List.of("ext-doc-starlight-1"),
                    List.of("minecraft:iron_ingot x6"),
                    List.of(),
                    List.of("尚未确认遗迹内是否存在符文基座与夜间条件"),
                    List.of("核对模组版本是否一致"),
                    List.of(),
                    List.of(),
                    List.of("mysticarcana:starlight_ruin"),
                    "conditional",
                    15));
            return CompletableFuture.completedFuture(r2);
        });

        runtime = JavaTurnRuntime.forLiveCloud(multiRoundProvider, 5_000L);
        runtime.setPlanningMemoryPort(memory);
        runtime.setPlanningToolExecutor(stubExecutor);
        runtime.setRouteAdmissionValidator(new RouteProposalAdmissionValidator());

        PlanningTurnBundle bundle = cloudProposalBundle(SESSION_A, "req-multi-1", "aria");
        AriaProtocolModels.CompanionReplyResponse finalReply =
                runtime.submitTurn(planningReq("req-multi-1", SESSION_A, "我现在该干什么？", bundle))
                        .future()
                        .get(5, TimeUnit.SECONDS);

        assertEquals(2, roundCounter.get(), "Expected exactly 2 model rounds");
        assertEquals(2, toolExecutions.get(), "Expected 2 tool invocations");
        assertNotNull(round2PlanningSeen.get());
        assertEquals(1, round2PlanningSeen.get().externalDocuments().size());
        assertEquals(2, round2PlanningSeen.get().toolHistory().size());

        assertNotNull(finalReply.usage);
        assertEquals(2, finalReply.usage.inferenceRequests);
        assertEquals(2, finalReply.usage.toolCalls);
        assertNotNull(finalReply.planningResult);
        assertEquals(2, finalReply.planningResult.planningRoundsExecuted());
        assertEquals(1, finalReply.planningResult.externalRetrievalsExecuted());
        assertTrue(finalReply.planningResult.aiDrivenRoutesAdmitted());
        assertEquals(1, finalReply.planningResult.proposedRoutes().size());
        PlannedRouteCandidate admitted = finalReply.planningResult.proposedRoutes().get(0);
        assertEquals("ai_starlight_ritual", admitted.routeId());
        assertEquals(RouteOrigin.AI_COMBINED, admitted.routeOrigin());
        assertEquals("magic", admitted.objectiveKind());

        assertEquals(1, memory.appliedMutations.size());
        PendingMemoryMutation savedMutation = memory.appliedMutations.get(0);
        assertTrue(savedMutation.updateSessionProposals());
        assertNotNull(savedMutation.nextSessionProposals());
        assertEquals("ai_starlight_ritual", savedMutation.nextSessionProposals().displayedRoutes().get(0).routeId());
    }

    @Test
    void stopsToolLoopGracefullyWhenRoundBudgetExhausted() throws Exception {
        RecordingMemoryPort memory = new RecordingMemoryPort();
        AtomicInteger roundCounter = new AtomicInteger(0);
        PlanningToolExecutorPort stubExecutor = new PlanningToolExecutorPort() {
            @Override
            public PlanningLoopConfig loopConfig() {
                return PlanningLoopConfig.defaults();
            }

            @Override
            public List<String> availableToolNames() {
                return List.of("query_observations");
            }

            @Override
            public boolean isExternalRetrievalAvailable() {
                return false;
            }

            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest req, ExecutionContext ctx, CancellationToken token) {
                return new PlanningToolResult(
                        req.callId(), req.toolName(), true, false, "OK", "ok", List.of(), List.of(), List.of());
            }
        };

        NativeModelProvider greedyToolProvider = liveProvider((req, token) -> {
            roundCounter.incrementAndGet();
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "", "java_live", 1);
            r.requestedPlanningTools = List.of(
                    new PlanningToolRequest("loop-call-" + roundCounter.get(), "query_observations", Map.of(), "loop"));
            return CompletableFuture.completedFuture(r);
        });

        runtime = JavaTurnRuntime.forLiveCloud(greedyToolProvider, 5_000L);
        runtime.setPlanningMemoryPort(memory);
        runtime.setPlanningToolExecutor(stubExecutor);
        runtime.setRouteAdmissionValidator(new RouteProposalAdmissionValidator());

        PlanningTurnBundle bundle = cloudProposalBundle(SESSION_A, "req-budget-1", "aria");
        AriaProtocolModels.CompanionReplyResponse reply =
                runtime.submitTurn(planningReq("req-budget-1", SESSION_A, "接下来干什么？", bundle))
                        .future()
                        .get(5, TimeUnit.SECONDS);

        assertEquals(
                PlanningToolExecutorPort.PlanningLoopConfig.DEFAULT_MAX_MODEL_ROUNDS,
                roundCounter.get(),
                "Must cap strictly at default maxModelRounds");
        assertEquals(bundle.groundedReplyZh(), reply.dialogue, "Empty final tool-only round must fall back to grounded reply");
        assertTrue(reply.planningResult.guardNotes().contains("planning_loop_budget_reached_fallback"));
        assertTrue(reply.planningResult.offlineFallbackUsed());
    }

    @Test
    void cancelsMidToolLoopWithoutExecutingRound2OrWritingMemory() throws Exception {
        RecordingMemoryPort memory = new RecordingMemoryPort();
        AtomicInteger roundCounter = new AtomicInteger(0);
        CountDownLatch inTool = new CountDownLatch(1);
        CountDownLatch releaseTool = new CountDownLatch(1);

        PlanningToolExecutorPort blockingExecutor = new PlanningToolExecutorPort() {
            @Override
            public PlanningLoopConfig loopConfig() {
                return PlanningLoopConfig.defaults();
            }

            @Override
            public List<String> availableToolNames() {
                return List.of("query_observations");
            }

            @Override
            public boolean isExternalRetrievalAvailable() {
                return false;
            }

            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest req, ExecutionContext ctx, CancellationToken token) {
                inTool.countDown();
                try {
                    releaseTool.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return PlanningToolResult.rejected(req.callId(), req.toolName(), "CANCELLED", "cancelled", List.of());
            }
        };

        NativeModelProvider provider = liveProvider((req, token) -> {
            roundCounter.incrementAndGet();
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "", "java_live", 1);
            r.requestedPlanningTools = List.of(
                    new PlanningToolRequest("slow-call", "query_observations", Map.of(), "slow"));
            return CompletableFuture.completedFuture(r);
        });

        runtime = JavaTurnRuntime.forLiveCloud(provider, 5_000L);
        runtime.setPlanningMemoryPort(memory);
        runtime.setPlanningToolExecutor(blockingExecutor);

        NativeTurnHandle handle = runtime.submitTurn(
                planningReq("req-cancel-tool-1", SESSION_A, "现在能干嘛？", cloudProposalBundle(SESSION_A, "req-cancel-tool-1", "aria")));
        assertTrue(inTool.await(3, TimeUnit.SECONDS), "Tool must have started");
        assertTrue(handle.cancel("player_cancelled_mid_tool"));
        releaseTool.countDown();

        NativeTurnException ex = assertFailsWithTurnException(handle.future());
        assertEquals("cancelled", ex.errorCode());
        Thread.sleep(60L);
        assertEquals(1, roundCounter.get(), "Round 2 MUST NOT run after cancellation");
        assertEquals(0, memory.appliedMutations.size(), "Cancelled mid-tool turn MUST write 0 memory mutations");
    }

    @Test
    void multiRoundToolLoopThroughCloudProviderPreservesExternalRetrievalAvailableOnRound2() throws Exception {
        List<String> capturedBodies = new CopyOnWriteArrayList<>();
        AtomicInteger callSeq = new AtomicInteger(0);
        AtomicReference<String> round1Json = new AtomicReference<>();
        AtomicReference<String> round2Json = new AtomicReference<>();

        HttpServer mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "runtime-planning-mock-http");
            t.setDaemon(true);
            return t;
        }));
        mockServer.createContext("/", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBodies.add(reqBody);
            int seq = callSeq.incrementAndGet();
            String respJson = (seq == 1) ? round1Json.get() : round2Json.get();
            byte[] bytes = respJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockServer.start();
        OpenAiCompatibleCloudProvider cloudProvider = null;
        try {
            String baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/v1";
            SessionCredentialStore store = new SessionCredentialStore();
            store.setSessionCredential("sk-runtime-round2-test-key", baseUrl);
            CloudProviderConfig cfg = new CloudProviderConfig(
                    CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", 5_000, 512);
            cloudProvider = new OpenAiCompatibleCloudProvider(() -> cfg, store);

            // Part 1: externalRetrievalAvailable == true -> BOTH Round 1 AND Round 2 advertise all 11 tools!
            round1Json.set("""
                    {
                      "model": "gpt-4.1-mini",
                      "choices": [{
                        "index": 0,
                        "message": {
                          "role": "assistant",
                          "content": "{\\"tool_requests\\":[{\\"call_id\\":\\"c1\\",\\"tool_name\\":\\"query_observations\\",\\"arguments\\":{\\"kind\\":\\"STRUCTURE\\"},\\"reason\\":\\"check ruins\\"},{\\"call_id\\":\\"c2\\",\\"tool_name\\":\\"lookup_mod_documentation\\",\\"arguments\\":{\\"query\\":\\"starlight_shard\\"},\\"reason\\":\\"check docs\\"}]}"
                        }
                      }],
                      "usage": { "prompt_tokens": 100, "completion_tokens": 20, "total_tokens": 120 }
                    }
                    """);
            round2Json.set("""
                    {
                      "model": "gpt-4.1-mini",
                      "choices": [{
                        "index": 0,
                        "message": {
                          "role": "assistant",
                          "content": "{\\"dialogue\\":\\"结合已观察到的星光遗迹和文档参考，建议先带上火把与铁锭重访遗迹核对结构（外部文档仅供参考，以游戏内实际表现为准）。\\",\\"overhead_bubble\\":\\"先重访星光遗迹\\",\\"cited_evidence_ids\\":[\\"ev-obs-ruin-r2\\"],\\"immediate_verifiable_step\\":\\"带上火把回到先前观察到的星光遗迹入口核对基座\\",\\"proposed_routes\\":[{\\"route_id\\":\\"ai_starlight_revisit\\",\\"objective\\":\\"重访星光遗迹确认祭坛结构\\",\\"objective_kind\\":\\"magic\\",\\"origin\\":\\"ai_combined\\",\\"explanation\\":\\"利用刚获得的线索探索陌生魔法模组\\",\\"recommended_next_action\\":\\"带火把返回先前观察到的星光遗迹确认是否存在符文基座\\",\\"local_evidence_refs\\":[\\"ev-obs-ruin-r2\\"],\\"external_evidence_refs\\":[\\"ext-doc-r2\\"],\\"claimed_available_resources\\":[\\"minecraft:iron_ingot x6\\"],\\"unknown_prerequisites\\":[\\"尚未确认遗迹内部基座状态\\"],\\"claimed_observed_locations\\":[\\"mysticarcana:starlight_ruin\\"],\\"claimed_feasibility\\":\\"conditional\\",\\"estimated_minutes\\":15}]}"
                        }
                      }],
                      "usage": { "prompt_tokens": 160, "completion_tokens": 60, "total_tokens": 220 }
                    }
                    """);

            PlanningToolExecutorPort externalOnExecutor = new PlanningToolExecutorPort() {
                @Override
                public PlanningLoopConfig loopConfig() {
                    return PlanningLoopConfig.defaults();
                }

                @Override
                public List<String> availableToolNames() {
                    return PlanningToolRegistry.availableToolNames(true);
                }

                @Override
                public boolean isExternalRetrievalAvailable() {
                    return true;
                }

                @Override
                public PlanningToolResult executeTool(
                        PlanningToolRequest req, ExecutionContext ctx, CancellationToken token) {
                    if ("lookup_mod_documentation".equals(req.toolName())) {
                        ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
                                "ext-doc-r2",
                                "Mystic Arcana Guide",
                                "https://docs.example.test/mysticarcana/ritual",
                                "Starlight Shard Ritual",
                                "mysticarcana",
                                "1.2.0",
                                "1.21.1",
                                "Place a Starlight Shard on a Runic Pedestal at night.",
                                true,
                                false,
                                false,
                                10_000L);
                        return new PlanningToolResult(
                                req.callId(), req.toolName(), true, true, "OK",
                                "Retrieved external guide", List.of(), List.of(doc), List.of());
                    }
                    PlanningEvidenceItem obsEv = new PlanningEvidenceItem(
                            "ev-obs-ruin-r2",
                            "exploration_observation",
                            EvidenceStatus.VERIFIED_CURRENT,
                            10_000L,
                            0L,
                            "exploration_observation",
                            "已观察到的废墟：mysticarcana:starlight_ruin（完成度未知）",
                            false,
                            "",
                            Map.of("registry_id", "mysticarcana:starlight_ruin", "encounter_state", "COMPLETED_UNKNOWN"));
                    return new PlanningToolResult(
                            req.callId(), req.toolName(), true, false, "OK",
                            "Found 1 observed ruin", List.of(obsEv), List.of(), List.of());
                }
            };

            RecordingMemoryPort memoryOn = new RecordingMemoryPort();
            runtime = JavaTurnRuntime.forLiveCloud(cloudProvider, 5_000L);
            runtime.setPlanningMemoryPort(memoryOn);
            runtime.setPlanningToolExecutor(externalOnExecutor);
            runtime.setRouteAdmissionValidator(new RouteProposalAdmissionValidator());

            PlanningTurnBundle bundleOn = cloudProposalBundle(SESSION_A, "req-r2-ext-on", "aria")
                    .withExternalRetrievalAvailable(true);
            AriaProtocolModels.CompanionReplyResponse replyOn = runtime
                    .submitTurn(planningReq("req-r2-ext-on", SESSION_A, "我现在该干什么？", bundleOn))
                    .future()
                    .get(5, TimeUnit.SECONDS);

            assertEquals(2, capturedBodies.size(), "Expected exactly 2 outbound HTTP rounds");
            List<String> allTools = PlanningToolRegistry.availableToolNames(true);
            assertEquals(23, allTools.size());

            for (int i = 0; i < 2; i++) {
                String rawBody = capturedBodies.get(i);
                assertTrue(
                        rawBody.getBytes(StandardCharsets.UTF_8).length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                        "Round " + (i + 1) + " payload exceeded MAX_REQUEST_BYTES cap");
                JsonObject sent = JsonParser.parseString(rawBody).getAsJsonObject();
                String sysPrompt = sent.getAsJsonArray("messages").get(0).getAsJsonObject()
                        .get("content").getAsString();
                assertEquals(allTools, extractWireToolNames(sent),
                        "Round " + (i + 1) + " native tools[] must preserve all 23 tools");
                assertEquals("auto", sent.get("tool_choice").getAsString());
                assertFalse(
                        sysPrompt.contains("当前外部文档检索服务未连接"),
                        "Round " + (i + 1) + " system prompt must NOT claim external retrieval is disconnected");

                JsonObject userCtx = JsonParser.parseString(
                                sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                        .getAsJsonObject();
                JsonObject pc = userCtx.getAsJsonObject("planning_context");
                assertTrue(
                        pc.toString().getBytes(StandardCharsets.UTF_8).length
                                <= PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                        "Round " + (i + 1) + " planning_context exceeded 12KB cap");
                if (i == 1) {
                    assertEquals(1, pc.get("planning_rounds_executed").getAsInt());
                    assertEquals(1, pc.get("external_retrievals_executed").getAsInt());
                    assertEquals(1, pc.getAsJsonArray("external_documents").size());
                    assertEquals(2, pc.getAsJsonArray("tool_history").size());
                }
            }

            assertNotNull(replyOn.planningResult);
            assertEquals(2, replyOn.planningResult.planningRoundsExecuted());
            assertEquals(1, replyOn.planningResult.externalRetrievalsExecuted());
            assertTrue(replyOn.planningResult.aiDrivenRoutesAdmitted());
            runtime.shutdown();

            // Part 2: externalRetrievalAvailable == false -> BOTH Round 1 AND Round 2 omit all 3 external tools!
            capturedBodies.clear();
            callSeq.set(0);
            round1Json.set("""
                    {
                      "model": "gpt-4.1-mini",
                      "choices": [{
                        "index": 0,
                        "message": {
                          "role": "assistant",
                          "content": "{\\"tool_requests\\":[{\\"call_id\\":\\"c-local\\",\\"tool_name\\":\\"query_observations\\",\\"arguments\\":{\\"kind\\":\\"STRUCTURE\\"},\\"reason\\":\\"check local ruins\\"}]}"
                        }
                      }]
                    }
                    """);
            round2Json.set("""
                    {
                      "model": "gpt-4.1-mini",
                      "choices": [{
                        "index": 0,
                        "message": {
                          "role": "assistant",
                          "content": "{\\"dialogue\\":\\"依据本地已观察到的遗迹记录，建议先带火把前往勘察。\\",\\"overhead_bubble\\":\\"按本地线索勘察\\"}"
                        }
                      }]
                    }
                    """);

            PlanningToolExecutorPort localOnlyExecutor = new PlanningToolExecutorPort() {
                @Override
                public PlanningLoopConfig loopConfig() {
                    return PlanningLoopConfig.defaults();
                }

                @Override
                public List<String> availableToolNames() {
                    return PlanningToolRegistry.availableToolNames(false);
                }

                @Override
                public boolean isExternalRetrievalAvailable() {
                    return false;
                }

                @Override
                public PlanningToolResult executeTool(
                        PlanningToolRequest req, ExecutionContext ctx, CancellationToken token) {
                    return new PlanningToolResult(
                            req.callId(), req.toolName(), true, false, "OK",
                            "Local observation checked", List.of(), List.of(), List.of());
                }
            };

            runtime = JavaTurnRuntime.forLiveCloud(cloudProvider, 5_000L);
            runtime.setPlanningMemoryPort(new RecordingMemoryPort());
            runtime.setPlanningToolExecutor(localOnlyExecutor);
            runtime.setRouteAdmissionValidator(new RouteProposalAdmissionValidator());

            PlanningTurnBundle bundleOff = cloudProposalBundle(SESSION_A, "req-r2-ext-off", "aria")
                    .withExternalRetrievalAvailable(false);
            runtime.submitTurn(planningReq("req-r2-ext-off", SESSION_A, "我现在该干什么？", bundleOff))
                    .future()
                    .get(5, TimeUnit.SECONDS);

            assertEquals(2, capturedBodies.size(), "Expected 2 outbound HTTP rounds for local-only loop");
            for (int i = 0; i < 2; i++) {
                JsonObject sent = JsonParser.parseString(capturedBodies.get(i)).getAsJsonObject();
                String sysPrompt = sent.getAsJsonArray("messages").get(0).getAsJsonObject()
                        .get("content").getAsString();
                List<String> wireTools = extractWireToolNames(sent);
                assertEquals(PlanningToolRegistry.localToolNames(), wireTools,
                        "Round " + (i + 1) + " local-only tools[] mismatch");
                for (String externalTool : PlanningToolRegistry.externalToolNames()) {
                    assertFalse(wireTools.contains(externalTool),
                            "Round " + (i + 1) + " local-only tools[] leaked external tool: " + externalTool);
                    assertFalse(
                            sysPrompt.contains(externalTool),
                            "Round " + (i + 1) + " local-only prompt leaked external tool: " + externalTool);
                }
            }
        } finally {
            if (cloudProvider != null) {
                cloudProvider.shutdown();
            }
            mockServer.stop(0);
        }
    }

    private static List<String> extractWireToolNames(JsonObject sent) {
        var arr = sent.getAsJsonArray("tools");
        assertNotNull(arr, "Expected native tools[] array");
        List<String> names = new ArrayList<>(arr.size());
        for (int i = 0; i < arr.size(); i++) {
            names.add(arr.get(i).getAsJsonObject().getAsJsonObject("function").get("name").getAsString());
        }
        return names;
    }

    @Test
    void inFlightAriaPlanningTurnCommitsToAriaScopeWhenActiveCompanionSwitchesToEmber(@TempDir Path tempDir)
            throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir);
        AtomicReference<PlanningCompanionId> active = new AtomicReference<>(PlanningCompanionId.ARIA);
        AdventurePlanningService planner = new AdventurePlanningService(
                null, null, new DefaultInformationVisibilityPolicy(), store);
        planner.setActiveCompanionPort(s -> active.get());

        CountDownLatch ariaStarted = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> ariaDelayed = new CompletableFuture<>();
        CountDownLatch emberStarted = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> emberDelayed = new CompletableFuture<>();

        NativeModelProvider gatedProvider = liveProvider((req, token) -> switch (req.requestId()) {
            case "req-inflight-aria" -> {
                ariaStarted.countDown();
                yield ariaDelayed;
            }
            case "req-inflight-ember" -> {
                emberStarted.countDown();
                yield emberDelayed;
            }
            default -> CompletableFuture.completedFuture(matchingReply(req, "正常规划建议", "java_live", 1));
        });

        runtime = JavaTurnRuntime.forLiveCloud(gatedProvider, 5_000L);
        runtime.setPlanningMemoryPort(store);
        runtime.setActiveCompanionPort(s -> active.get());

        // Prepare and submit Aria's turn while active == ARIA, then switch to EMBER before completion.
        PlanningTurnBundle ariaBundle = cloudProposalBundle(SESSION_A, "req-inflight-aria", "aria");
        NativeTurnRequest ariaReq = planningReq("req-inflight-aria", SESSION_A, "接下来干嘛？", ariaBundle);
        NativeTurnHandle ariaHandle = runtime.submitTurn(ariaReq);
        assertTrue(ariaStarted.await(3, TimeUnit.SECONDS));

        active.set(PlanningCompanionId.EMBER);
        ariaDelayed.complete(matchingReply(ariaReq, ariaBundle.groundedReplyZh(), "java_live", 1));
        AriaProtocolModels.CompanionReplyResponse ariaReply = ariaHandle.future().get(5, TimeUnit.SECONDS);
        assertEquals("aria", ariaReply.planningResult.companionId());
        assertEquals("req-inflight-aria", store.getSessionProposals(SESSION_A).orElseThrow().sourceRequestId());

        // Ember must NOT receive Aria's in-flight proposals; Aria must still hold them.
        PlanningTurnBundle emberCheck = planner.preparePlanningTurn(
                "req-ember-check", SESSION_A, "第一个", null, null);
        assertEquals(PlanningGoalAction.CLARIFY_ONLY, emberCheck.goalAction(),
                "In-flight Aria planning turn must not commit proposals to Ember's scope");
        assertNull(emberCheck.persistedGoalId());

        active.set(PlanningCompanionId.ARIA);
        PlanningTurnBundle ariaCheck = planner.preparePlanningTurn(
                "req-aria-check", SESSION_A, "第一个", null, null);
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, ariaCheck.goalAction());
        assertEquals("route-1", ariaCheck.persistedGoalId());

        // Symmetric check: in-flight Ember turn with legacy-constructed mutation commits to Ember, not Aria.
        active.set(PlanningCompanionId.EMBER);
        PlanningTurnBundle emberBundle = cloudProposalBundle(SESSION_A, "req-inflight-ember", "ember");
        NativeTurnRequest emberReq = planningReq("req-inflight-ember", SESSION_A, "接下来干嘛？", emberBundle);
        NativeTurnHandle emberHandle = runtime.submitTurn(emberReq);
        assertTrue(emberStarted.await(3, TimeUnit.SECONDS));

        active.set(PlanningCompanionId.ARIA);
        emberDelayed.complete(matchingReply(emberReq, emberBundle.groundedReplyZh(), "java_live", 1));
        AriaProtocolModels.CompanionReplyResponse emberReply = emberHandle.future().get(5, TimeUnit.SECONDS);
        assertEquals("ember", emberReply.planningResult.companionId());
        assertEquals("req-inflight-aria", store.getSessionProposals(SESSION_A).orElseThrow().sourceRequestId(),
                "In-flight Ember proposal must not overwrite Aria's proposals");

        active.set(PlanningCompanionId.EMBER);
        PlanningTurnBundle emberOwnCheck = planner.preparePlanningTurn(
                "req-ember-own-check", SESSION_A, "第一个", null, null);
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, emberOwnCheck.goalAction());

        // Ending the session clears proposals for both companions.
        store.onSessionEnded(SESSION_A);
        for (PlanningCompanionId companion : List.of(PlanningCompanionId.ARIA, PlanningCompanionId.EMBER)) {
            active.set(companion);
            PlanningTurnBundle cleared = planner.preparePlanningTurn(
                    "req-cleared-" + companion.id(), SESSION_A, "第一个", null, null);
            assertEquals(PlanningGoalAction.CLARIFY_ONLY, cleared.goalAction());
        }
    }

    @Test
    void commitsEmberLocalSelectionToEmberScopeWithoutWritingAriaStorage(@TempDir Path tempDir) throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir);
        AtomicReference<PlanningCompanionId> active = new AtomicReference<>(PlanningCompanionId.EMBER);
        AdventurePlanningService planner = new AdventurePlanningService(
                null, null, new DefaultInformationVisibilityPolicy(), store);
        planner.setActiveCompanionPort(s -> active.get());

        runtime = JavaTurnRuntime.forLiveUnconfigured(5_000L);
        runtime.setPlanningMemoryPort(store);
        runtime.setActiveCompanionPort(s -> active.get());

        PlanningTurnBundle emberSelect = localSelectionBundle(SESSION_A, "req-ember-local-iso", "ember", "route-2");
        AriaProtocolModels.CompanionReplyResponse reply = runtime
                .submitTurn(planningReq("req-ember-local-iso", SESSION_A, "我选第二个", emberSelect))
                .future()
                .get(5, TimeUnit.SECONDS);
        assertEquals("route-2", reply.planningResult.persistedGoalId());

        assertTrue(store.loadSnapshot(SESSION_A).activeAcceptedGoals().isEmpty(),
                "Ember goal committed via JavaTurnRuntime must not leak into Aria's snapshot");
        assertFalse(Files.exists(store.storageFileFor(SESSION_A).orElseThrow()),
                "Ember goal must not write to Aria's storage file");

        PlanningTurnBundle emberRecall = planner.preparePlanningTurn(
                "req-ember-recall", SESSION_A, "刷完地牢后，我现在能干嘛？", null, null);
        assertTrue(emberRecall.activeGoals().stream().anyMatch(g -> "route-2".equals(g.goalId())),
                "Ember must recall her own committed goal");
    }

    private static PlanningTurnBundle localSelectionBundle(
            SessionContext session, String requestId, String companionId, String routeId) {
        PersistedGoalRecord confirmed = new PersistedGoalRecord(
                routeId,
                routeId,
                "准备机械冲压机",
                PlanningGoalStatus.ACCEPTED,
                true,
                "玩家确认选择第二条路线",
                List.of("ev-carried-01"),
                List.of("铁锭 x6"),
                List.of("尚未搭建动力源"),
                "先确认水车摆放位置",
                "",
                10_000L,
                10_000L);
        PendingMemoryMutation mutation = PendingMemoryMutation.confirmSelectedGoal(session, requestId, confirmed, false);
        PlanningEvidenceItem ev = new PlanningEvidenceItem(
                "ev-carried-01",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "inventory_awareness",
                "背包铁锭 x6",
                false,
                "",
                Map.of());
        return new PlanningTurnBundle(
                true,
                companionId,
                "GOAL_SELECTION_CONFIRM",
                PlanningGoalAction.PERSIST_SELECTED,
                routeId,
                true,
                List.of(ev),
                List.of("ev-carried-01"),
                List.of(),
                List.of(),
                List.of(confirmed),
                PlayerPreferenceProfile.empty(companionId),
                "先确认水车摆放位置",
                List.of(),
                "好的，已记下你的目标：准备机械冲压机。下一步可以先确认水车摆放位置。",
                "已记下目标：机械冲压机",
                PlanningQueryBudget.empty(),
                0,
                List.of(),
                mutation);
    }

    private static PlanningTurnBundle cloudProposalBundle(
            SessionContext session, String requestId, String companionId) {
        PlannedRouteCandidate route = new PlannedRouteCandidate(
                "route-1",
                1,
                "先做铁护甲",
                "survival",
                "提升下矿生存能力",
                "低投入",
                List.of("minecraft:iron_chestplate"),
                List.of(),
                List.of("差 2 铁锭"),
                "打开工作台核对铁锭",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-carried-01"),
                10,
                true,
                "");
        SessionProposalState proposals = new SessionProposalState(
                session.sessionId(), session.saveId(), session.playerUuid(), requestId, 10_000L, List.of(route));
        PendingMemoryMutation mutation = PendingMemoryMutation.sessionProposalsOnly(session, requestId, proposals);
        PlanningEvidenceItem ev = new PlanningEvidenceItem(
                "ev-carried-01",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "inventory_awareness",
                "背包铁锭 x6",
                false,
                "",
                Map.of());
        return new PlanningTurnBundle(
                true,
                companionId,
                "OPEN_LOOT_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(ev),
                List.of("ev-carried-01"),
                List.of(),
                List.of(route),
                List.of(),
                PlayerPreferenceProfile.empty(companionId),
                "打开工作台核对铁锭",
                List.of(),
                "当前建议先做铁护甲来提升下矿生存，先打开工作台核对铁锭数量。",
                "建议先做铁护甲",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                mutation);
    }

    private static NativeTurnRequest planningReq(
            String requestId, SessionContext session, String message, PlanningTurnBundle bundle) {
        return new NativeTurnRequest(
                        requestId,
                        session,
                        message,
                        false,
                        HeldItemSnapshot.emptyHand(),
                        10_000L,
                        "minecraft:overworld",
                        List.of())
                .withPlanningContext(bundle);
    }

    private static AriaProtocolModels.CompanionReplyResponse matchingReply(
            NativeTurnRequest req, String dialogue, String mode, int inferenceRequests) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = req.requestId();
        reply.sessionId = req.session().sessionId();
        reply.saveId = req.session().saveId();
        reply.playerUuid = req.session().playerUuid();
        reply.timestampMs = System.currentTimeMillis();
        reply.status = "ok";
        reply.speaker = "Aria";
        reply.dialogue = dialogue;
        reply.overheadBubble = "规划回复";
        reply.mode = mode;
        reply.usage = new AriaProtocolModels.UsageStats();
        reply.usage.inferenceRequests = inferenceRequests;
        return reply;
    }

    private static NativeTurnException assertFailsWithTurnException(
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future) {
        ExecutionException exec = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertInstanceOf(NativeTurnException.class, exec.getCause());
        return (NativeTurnException) exec.getCause();
    }

    @FunctionalInterface
    private interface ReplyFn {
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> apply(
                NativeTurnRequest req, CancellationToken token);
    }

    private static NativeModelProvider liveProvider(ReplyFn fn) {
        return new NativeModelProvider() {
            @Override
            public String providerId() {
                return "stub_live_planning_provider";
            }

            @Override
            public String modeTag() {
                return "java_live";
            }

            @Override
            public boolean isTestProvider() {
                return false;
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                return fn.apply(request, cancellationToken);
            }
        };
    }

    private static final class RecordingMemoryPort implements PlanningMemoryPort {
        final List<PendingMemoryMutation> appliedMutations = new ArrayList<>();
        final List<Boolean> appliedFlags = new ArrayList<>();
        final AtomicReference<MemoryMutationOutcome> nextOutcome = new AtomicReference<>(null);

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
        public void recordSessionProposals(SessionContext session, SessionProposalState proposals) {}

        @Override
        public void clearSessionProposals(SessionContext session) {}

        @Override
        public SelectionResolution resolvePlayerSelection(
                SessionContext session, String playerMessage, String explicitRouteIdOrNull) {
            return SelectionResolution.noActiveProposals();
        }

        @Override
        public synchronized MemoryMutationOutcome applyGuardedMutation(
                SessionContext session, PendingMemoryMutation mutation, boolean turnStillCurrentAndUninterrupted) {
            appliedMutations.add(mutation);
            appliedFlags.add(turnStillCurrentAndUninterrupted);
            MemoryMutationOutcome preset = nextOutcome.get();
            if (preset != null) {
                return preset;
            }
            String persistedId = mutation.goalToUpsert() != null ? mutation.goalToUpsert().goalId() : null;
            return MemoryMutationOutcome.applied(mutation.hasDurableMutation(), persistedId);
        }

        @Override
        public void onSessionEnded(SessionContext session) {}

        @Override
        public Optional<HomeCoordinate> getHome(SessionContext session) {
            return Optional.empty();
        }

        @Override
        public void setHome(SessionContext session, HomeCoordinate home) {}
    }
}
