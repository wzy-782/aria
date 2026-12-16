package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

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
