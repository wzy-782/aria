package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MemoryUpdateProposal;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnToolContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Wave4TurnRollbackAndGuardTest {

    @TempDir
    Path tempDir;

    @Test
    void rollbackRevertsHistoryMoodPendingObservationAndDurableMemoryAndPreservesNewerTurn() throws Exception {
        FileSharedMemoryStore store = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem"));
        SessionContext s = new SessionContext("sess-1", "save-1", "player-1");
        Path file = store.storageFileFor("save-1", "player-1", "aria").orElseThrow();

        JavaTurnRuntime runtime = new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE,
                provider(req -> {
                    AriaProtocolModels.CompanionReplyResponse r = okReply(req, "好，到时候一起去。");
                    r.mood = CompanionMood.HAPPY.id();
                    r.moodExplicit = true;
                    r.addressedObservationId = req.pendingObservation() == null
                            ? null
                            : req.pendingObservation().observationId();
                    return CompletableFuture.completedFuture(r);
                }),
                5_000L);
        runtime.setSharedMemoryPort(store);
        try {
            runtime.onSessionChanged(s);
            long now = System.currentTimeMillis();
            PendingCompanionObservation obs = new PendingCompanionObservation(
                    "obs-1", PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                    "demo:lantern", "Lantern", "前方", 0, 0, 0, false,
                    "有盏陌生灯笼", "前方有盏灯笼", CompanionMood.CURIOUS, now, now + 60_000L);
            runtime.recordPendingObservation(s, obs);

            runtime.submitTurn(turnReq("req-1", s, "说定了，等把水车装好就去松针灯塔。"))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals(2, runtime.conversationHistory(s).size());
            assertEquals(CompanionMood.HAPPY, runtime.currentMood(s));
            assertTrue(runtime.peekPendingObservation(s).isEmpty());
            assertTrue(Files.isRegularFile(file));

            // Full rollback of latest turn restores everything and deletes the empty file.
            runtime.rollbackTurn(s, "req-1");
            assertTrue(runtime.conversationHistory(s).isEmpty());
            assertEquals(CompanionMood.CALM, runtime.currentMood(s));
            assertEquals("obs-1", runtime.peekPendingObservation(s).orElseThrow().observationId());
            assertFalse(Files.exists(file));

            // Duplicate rollback is a safe no-op.
            runtime.rollbackTurn(s, "req-1");

            // When a newer turn also explicitly sets HAPPY, rolling back the older turn keeps newer turn & mood.
            runtime.submitTurn(turnReq("req-2", s, "说定了，等把水车装好就去松针灯塔。"))
                    .future().get(5, TimeUnit.SECONDS);
            runtime.submitTurn(turnReq("req-3", s, "说定了，等把码头修好就去白桦灯台。"))
                    .future().get(5, TimeUnit.SECONDS);
            runtime.rollbackTurn(s, "req-2");
            assertEquals(2, runtime.conversationHistory(s).size());
            assertTrue(runtime.conversationHistory(s).get(0).text().contains("白桦灯台"));
            assertEquals(CompanionMood.HAPPY, runtime.currentMood(s));
            assertEquals(1, store.loadSnapshot(s, "aria").entries().size());
            assertTrue(store.loadSnapshot(s, "aria").entries().get(0).summary().contains("白桦灯台"));

            // Late rollback after session rotation still reverts durable memory without resurrecting history.
            SessionContext s2 = new SessionContext("sess-2", "save-2", "player-1");
            runtime.onSessionChanged(s2);
            runtime.rollbackTurn(s, "req-3");
            assertFalse(Files.exists(file));
            assertTrue(runtime.conversationHistory(s).isEmpty());
            assertEquals(CompanionMood.CALM, runtime.currentMood(s));
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void modelMemoryUpdatesIgnoredOnFallbackAndExternalRetrievalTurns() throws Exception {
        FileSharedMemoryStore store = FileSharedMemoryStore.inMemory();
        SessionContext s = new SessionContext("sess-f", "save-f", "player-f");
        MemoryUpdateProposal proposal = new MemoryUpdateProposal(
                MemoryUpdateProposal.Op.ADD_PLAN, "去灰岩哨塔", "");

        JavaTurnRuntime runtime = new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE,
                provider(req -> {
                    AriaProtocolModels.CompanionReplyResponse r = okReply(req, "明白了。");
                    r.memoryUpdates = List.of(proposal);
                    if ("req-fallback".equals(req.requestId())) {
                        r.missingFacts.add("ordinary_dialogue_guard_fallback");
                    }
                    return CompletableFuture.completedFuture(r);
                }),
                5_000L);
        runtime.setSharedMemoryPort(store);
        try {
            runtime.onSessionChanged(s);
            runtime.submitTurn(turnReq("req-fallback", s, "嗯。")).future().get(5, TimeUnit.SECONDS);
            TurnToolContext ext = new TurnToolContext(true, true, List.of(), List.of(), List.of(), 1, 1, List.of());
            runtime.submitTurn(turnReq("req-ext", s, "嗯。").withToolContext(ext)).future().get(5, TimeUnit.SECONDS);
            assertTrue(store.loadSnapshot(s, "aria").isEmpty());

            runtime.submitTurn(turnReq("req-ok", s, "嗯。")).future().get(5, TimeUnit.SECONDS);
            assertEquals(1, store.loadSnapshot(s, "aria").entries().size());
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void whenCompleteThrowableGuardFailsTurnPromptlyInsteadOfHanging() {
        SessionContext s = new SessionContext("sess-err", "save-err", "player-err");
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> deferred = new CompletableFuture<>();
        JavaTurnRuntime runtime = new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE,
                provider(req -> deferred),
                15_000L);
        try {
            runtime.onSessionChanged(s);
            NativeTurnRequest req = turnReq("req-boom", s, "你好");
            NativeTurnHandle handle = runtime.submitTurn(req);

            AriaProtocolModels.CompanionReplyResponse poisoned = okReply(req, "你好");
            poisoned.requestedPlanningTools = new AbstractList<>() {
                @Override
                public PlanningToolRequest get(int index) {
                    throw new AssertionError("boom-in-whenComplete");
                }

                @Override
                public int size() {
                    throw new AssertionError("boom-in-whenComplete");
                }
            };
            deferred.complete(poisoned);

            ExecutionException ex = assertThrows(
                    ExecutionException.class, () -> handle.future().get(3, TimeUnit.SECONDS));
            assertInstanceOf(NativeTurnException.class, ex.getCause());
        } finally {
            runtime.shutdown();
        }
    }

    private static NativeTurnRequest turnReq(String id, SessionContext s, String msg) {
        long now = System.currentTimeMillis();
        MainHandCaptureResult mh = MainHandCaptureResult.empty("minecraft:overworld", now);
        return NativeTurnRequest.fromCapture(id, s, msg, false, mh)
                .withGameContext(TurnGameContextCapture.fromMainHand(mh).withWorldClockAndMode(0L, "FOLLOW"))
                .withCompanionId("aria");
    }

    private static AriaProtocolModels.CompanionReplyResponse okReply(NativeTurnRequest req, String dialogue) {
        AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
        r.requestId = req.requestId();
        r.sessionId = req.session().sessionId();
        r.saveId = req.session().saveId();
        r.playerUuid = req.session().playerUuid();
        r.status = "ok";
        r.mode = "java_live";
        r.speaker = "Aria";
        r.dialogue = dialogue;
        return r;
    }

    private static NativeModelProvider provider(
            Function<NativeTurnRequest, CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> fn) {
        return new NativeModelProvider() {
            @Override
            public String providerId() {
                return "wave4-test";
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
                return fn.apply(request);
            }
        };
    }
}
