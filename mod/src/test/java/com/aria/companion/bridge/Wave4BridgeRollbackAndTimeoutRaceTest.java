package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MemoryUpdateProposal;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.runtime.JavaTurnRuntime;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Wave4BridgeRollbackAndTimeoutRaceTest {

    @TempDir
    Path tempDir;

    @Test
    void bareBridgeDefaultsToZeroDiskSharedMemoryNone() {
        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, happyProvider(false), 5_000L);
        AriaBridgeService bridge = new AriaBridgeService(runtime);
        try {
            assertSame(SharedMemoryPort.NONE, bridge.getSharedMemoryPort());
            assertSame(SharedMemoryPort.NONE, runtime.sharedMemoryPort());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void midTurnSeparationCompanionSwitchAndDimensionMismatchRollBackAllState() throws Exception {
        assertDropPathRollsBack("sep",
                GameThreadBridge.CompanionPresenceResult.separated(PlanningCompanionId.ARIA, "太远了"), true);
        assertDropPathRollsBack("switch",
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.EMBER, "minecraft:overworld"), false);
        assertDropPathRollsBack("dim",
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:the_nether"), false);
    }

    @Test
    void staleSessionDropDuringPresenceCheckRollsBackDurableMemory() throws Exception {
        FileSharedMemoryStore store = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem-stale"));
        SessionContext s1 = new SessionContext("sess-1", "save-stale", "player-1");
        SessionContext s2 = new SessionContext("sess-2", "save-stale-2", "player-1");
        Path file = store.storageFileFor("save-stale", "player-1", "aria").orElseThrow();

        CompletableFuture<GameThreadBridge.CompanionPresenceResult> presenceGate = new CompletableFuture<>();
        CountDownLatch enteredPresence = new CountDownLatch(1);
        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, happyProvider(false), 5_000L);
        AriaBridgeService bridge = new AriaBridgeService(runtime, new FakeBridge() {
            @Override
            public CompletableFuture<CompanionPresenceResult> checkCompanionPresenceAsync(SessionContext session) {
                enteredPresence.countDown();
                return presenceGate;
            }
        }, Runnable::run);
        bridge.setSharedMemoryPort(store);
        AtomicInteger replies = new AtomicInteger();
        bridge.setUiCallback(new RecordingCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replies.incrementAndGet();
            }
        });
        try {
            bridge.onSessionStarted(s1);
            bridge.sendMessage("说定了，等把水车装好就去松针灯塔。", false);
            assertTrue(enteredPresence.await(5, TimeUnit.SECONDS));
            // Runtime already completed and wrote durable memory before presence check returned.
            assertTrue(Files.isRegularFile(file));

            // Rotate session, then release presence future.
            bridge.onSessionStarted(s2);
            presenceGate.complete(GameThreadBridge.CompanionPresenceResult.present(
                    PlanningCompanionId.ARIA, "minecraft:overworld"));

            assertEquals(0, replies.get());
            assertFalse(Files.exists(file));
            assertTrue(runtime.conversationHistory(s1).isEmpty());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void postReplyTurnDispatchSeqSupersessionRollsBackFirstTurnAndPreservesSecond() throws Exception {
        FileSharedMemoryStore store = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem-sup"));
        SessionContext s = new SessionContext("sess-sup", "save-sup", "player-1");
        BlockingQueue<Runnable> serverQueue = new LinkedBlockingQueue<>();
        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, happyProvider(true), 5_000L);
        AriaBridgeService bridge = new AriaBridgeService(runtime, new FakeBridge() {
            @Override
            public void runOnServerThread(Runnable task) {
                serverQueue.add(task);
            }
        }, Runnable::run);
        bridge.setActionApplySafetyTimeoutMsForTest(10_000L);
        bridge.setSharedMemoryPort(store);

        CountDownLatch secondReplyLatch = new CountDownLatch(1);
        AtomicReference<String> deliveredReqId = new AtomicReference<>();
        AtomicInteger replyCount = new AtomicInteger();
        bridge.setUiCallback(new RecordingCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replyCount.incrementAndGet();
                deliveredReqId.set(reply.requestId);
                secondReplyLatch.countDown();
            }
        });
        try {
            bridge.onSessionStarted(s);
            String req1 = bridge.sendNativeMessageBypassingDirectLocalForTest("跟着我");
            Runnable queuedAction = serverQueue.poll(5, TimeUnit.SECONDS);
            assertNotNull(queuedAction, "Expected movement action queued on server thread");
            assertEquals(1, store.loadSnapshot(s, "aria").entries().size());

            // Dispatch a second turn (advances turnDispatchSeq) and let it complete.
            String req2 = bridge.sendMessage("说定了，等把码头修好就去白桦灯台。", false);
            assertTrue(secondReplyLatch.await(5, TimeUnit.SECONDS));
            assertEquals(req2, deliveredReqId.get());

            // Now run the stale queued server-thread action for req1 -> dropped and rolled back.
            queuedAction.run();
            assertEquals(1, replyCount.get());
            assertNotEquals(req1, deliveredReqId.get());
            assertEquals(1, store.loadSnapshot(s, "aria").entries().size());
            assertTrue(store.loadSnapshot(s, "aria").entries().get(0).summary().contains("白桦灯台"));
            assertEquals(2, runtime.conversationHistory(s).size());
            assertTrue(runtime.conversationHistory(s).get(0).text().contains("白桦灯台"));
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void lifecycleTimeoutAndReplyClaimCannotBothDropReply() throws Exception {
        Field activeTurnField = AriaBridgeService.class.getDeclaredField("activeTurn");
        activeTurnField.setAccessible(true);
        Class<?> activeTurnClass = Class.forName(AriaBridgeService.class.getName() + "$ActiveTurn");
        Method timeoutMethod = AriaBridgeService.class.getDeclaredMethod("handleNativeLifecycleTimeout", activeTurnClass);
        timeoutMethod.setAccessible(true);

        // 1. Deterministic post-claim invocation: timeout fires right inside onPendingChanged(false, null),
        //    after activeTurn.compareAndSet(turn, null) succeeded and before deliverNativeReplyBody runs.
        SessionContext s = new SessionContext("sess-race", "save-race", "player-1");
        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, happyProvider(false), 10_000L);
        AtomicReference<CompletableFuture<GameThreadBridge.CompanionPresenceResult>> gateRef = new AtomicReference<>();
        AtomicReference<CountDownLatch> enteredRef = new AtomicReference<>(new CountDownLatch(1));
        AriaBridgeService bridge = new AriaBridgeService(runtime, new FakeBridge() {
            @Override
            public CompletableFuture<CompanionPresenceResult> checkCompanionPresenceAsync(SessionContext session) {
                CompletableFuture<CompanionPresenceResult> g = gateRef.get();
                enteredRef.get().countDown();
                return g;
            }
        }, Runnable::run);

        AtomicReference<Object> capturedTurn = new AtomicReference<>();
        AtomicInteger replies = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        AtomicReference<CountDownLatch> doneRef = new AtomicReference<>(new CountDownLatch(1));
        AtomicReference<Boolean> invokeTimeoutOnPendingFalse = new AtomicReference<>(true);

        bridge.setUiCallback(new RecordingCallback() {
            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                if (!pending && Boolean.TRUE.equals(invokeTimeoutOnPendingFalse.get())) {
                    Object t = capturedTurn.get();
                    if (t != null) {
                        try {
                            timeoutMethod.invoke(bridge, t);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    }
                }
            }

            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replies.incrementAndGet();
                doneRef.get().countDown();
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                errors.incrementAndGet();
                doneRef.get().countDown();
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            bridge.onSessionStarted(s);
            @SuppressWarnings("unchecked")
            AtomicReference<Object> activeTurnRef = (AtomicReference<Object>) activeTurnField.get(bridge);

            gateRef.set(new CompletableFuture<>());
            bridge.sendMessage("你好", false);
            assertTrue(enteredRef.get().await(5, TimeUnit.SECONDS));
            capturedTurn.set(activeTurnRef.get());
            assertNotNull(capturedTurn.get());
            gateRef.get().complete(GameThreadBridge.CompanionPresenceResult.present(
                    PlanningCompanionId.ARIA, "minecraft:overworld"));
            assertTrue(doneRef.get().await(5, TimeUnit.SECONDS));
            assertEquals(1, replies.get(), "Reply must not be dropped by post-claim timeout");
            assertEquals(0, errors.get());

            // 2. Concurrent barrier race across 30 rounds: strictly 1 terminal outcome per turn.
            invokeTimeoutOnPendingFalse.set(false);
            for (int i = 0; i < 30; i++) {
                replies.set(0);
                errors.set(0);
                enteredRef.set(new CountDownLatch(1));
                doneRef.set(new CountDownLatch(1));
                CompletableFuture<GameThreadBridge.CompanionPresenceResult> gate = new CompletableFuture<>();
                gateRef.set(gate);

                bridge.sendMessage("round " + i, false);
                assertTrue(enteredRef.get().await(5, TimeUnit.SECONDS));
                Object turnObj = activeTurnRef.get();
                assertNotNull(turnObj);

                CyclicBarrier barrier = new CyclicBarrier(2);
                CompletableFuture<Void> f1 = CompletableFuture.runAsync(() -> {
                    try {
                        barrier.await(5, TimeUnit.SECONDS);
                        timeoutMethod.invoke(bridge, turnObj);
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, pool);
                CompletableFuture<Void> f2 = CompletableFuture.runAsync(() -> {
                    try {
                        barrier.await(5, TimeUnit.SECONDS);
                        gate.complete(GameThreadBridge.CompanionPresenceResult.present(
                                PlanningCompanionId.ARIA, "minecraft:overworld"));
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, pool);
                CompletableFuture.allOf(f1, f2).get(5, TimeUnit.SECONDS);
                assertTrue(doneRef.get().await(5, TimeUnit.SECONDS), "Round " + i + " dropped both outcomes");
                assertEquals(1, replies.get() + errors.get(), "Round " + i + " terminal count");
            }
        } finally {
            pool.shutdownNow();
            bridge.shutdown();
        }
    }

    private void assertDropPathRollsBack(
            String label,
            GameThreadBridge.CompanionPresenceResult deliveryPresence,
            boolean expectError) throws Exception {
        FileSharedMemoryStore store = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem-" + label));
        SessionContext s = new SessionContext("sess-" + label, "save-" + label, "player-1");
        Path file = store.storageFileFor("save-" + label, "player-1", "aria").orElseThrow();

        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, happyProvider(false), 5_000L);
        AriaBridgeService bridge = new AriaBridgeService(runtime, new FakeBridge() {
            @Override
            public CompletableFuture<CompanionPresenceResult> checkCompanionPresenceAsync(SessionContext session) {
                return CompletableFuture.completedFuture(deliveryPresence);
            }
        }, Runnable::run);
        bridge.setSharedMemoryPort(store);

        CountDownLatch pendingDone = new CountDownLatch(1);
        CountDownLatch errorDone = new CountDownLatch(1);
        AtomicInteger replies = new AtomicInteger();
        bridge.setUiCallback(new RecordingCallback() {
            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                if (!pending) {
                    pendingDone.countDown();
                }
            }

            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replies.incrementAndGet();
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                errorDone.countDown();
            }
        });
        try {
            bridge.onSessionStarted(s);
            long now = System.currentTimeMillis();
            runtime.recordPendingObservation(s, new PendingCompanionObservation(
                    "obs-" + label, PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                    "demo:arch", "Arch", "前方", 0, 0, 0, false,
                    "石拱门", "看到石拱门", CompanionMood.CURIOUS, now, now + 60_000L));

            bridge.sendMessage("说定了，等把水车装好就去松针灯塔。", false);
            assertTrue(pendingDone.await(5, TimeUnit.SECONDS), label);
            if (expectError) {
                assertTrue(errorDone.await(5, TimeUnit.SECONDS), label);
            }
            assertEquals(0, replies.get(), label);
            assertTrue(runtime.conversationHistory(s).isEmpty(), label);
            assertEquals(CompanionMood.CALM, runtime.currentMood(s), label);
            assertEquals("obs-" + label, runtime.peekPendingObservation(s).orElseThrow().observationId(), label);
            assertFalse(Files.exists(file), label);
        } finally {
            bridge.shutdown();
        }
    }

    private static NativeModelProvider happyProvider(boolean followActionOnFollowMsg) {
        return new NativeModelProvider() {
            @Override
            public String providerId() {
                return "wave4-bridge-test";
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
                AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
                r.requestId = request.requestId();
                r.sessionId = request.session().sessionId();
                r.saveId = request.session().saveId();
                r.playerUuid = request.session().playerUuid();
                r.status = "ok";
                r.mode = "java_live";
                r.speaker = "Aria";
                r.dialogue = "好，我们走吧。";
                r.mood = CompanionMood.HAPPY.id();
                r.moodExplicit = true;
                if (request.pendingObservation() != null) {
                    r.addressedObservationId = request.pendingObservation().observationId();
                }
                if (followActionOnFollowMsg && "跟着我".equals(request.playerMessage())) {
                    r.action.type = AllowedActionType.FOLLOW.name();
                    r.action.reason = "cloud_authorized_movement";
                    r.memoryUpdates = List.of(new MemoryUpdateProposal(
                            MemoryUpdateProposal.Op.ADD_PLAN, "去松针灯塔", ""));
                }
                return CompletableFuture.completedFuture(r);
            }
        };
    }

    private static class FakeBridge implements GameThreadBridge {
        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return CompletableFuture.completedFuture(new AriaProtocolModels.WorldSnapshot());
        }

        @Override
        public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
            long now = System.currentTimeMillis();
            return CompletableFuture.completedFuture(TurnGameContextCapture.fromMainHand(
                    MainHandCaptureResult.empty("minecraft:overworld", now)).withWorldClockAndMode(0L, "FOLLOW"));
        }

        @Override
        public CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
            return CompanionPresenceResult.present(PlanningCompanionId.ARIA, "minecraft:overworld");
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            return ApplyOutcome.APPLIED;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return true;
        }
    }

    private static class RecordingCallback implements DialogueUiCallback {
        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {}

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {}

        @Override
        public void onPendingChanged(boolean pending, String activeRequestId) {}

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {}

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

        @Override
        public void onSessionChanged(SessionContext newSession) {}
    }
}
