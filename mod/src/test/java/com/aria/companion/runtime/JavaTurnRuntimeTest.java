package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.OfflineTestModelProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class JavaTurnRuntimeTest {

    private static final SessionContext SESSION_A =
            new SessionContext("sess-j1-alpha-001", "save-j1-alpha-0001", "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_B =
            new SessionContext("sess-j1-beta-002", "save-j1-beta-0002", "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot ITEM_COMPASS = HeldItemSnapshot.of(
            "minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());
    private static final HeldItemSnapshot ITEM_BRASS_HAND = HeldItemSnapshot.of(
            "create:brass_hand", "黄铜手部零件", 2, 0, 0, List.of(), Map.of("rarity", "uncommon"));

    private JavaTurnRuntime runtime;

    @AfterEach
    void tearDown() {
        if (runtime != null) {
            runtime.shutdown();
        }
    }

    @Test
    void executesOfflineTestItemAItemBAndEmptyHandAsynchronously() throws Exception {
        runtime = JavaTurnRuntime.forOfflineTest(5_000L);
        assertEquals(NativeRuntimeMode.JAVA_OFFLINE_TEST, runtime.mode());

        NativeTurnHandle hCompass = runtime.submitTurn(request("req-compass", SESSION_A, ITEM_COMPASS));
        NativeTurnHandle hBrass = runtime.submitTurn(request("req-brass", SESSION_A, ITEM_BRASS_HAND));
        NativeTurnHandle hEmpty = runtime.submitTurn(request("req-empty", SESSION_A, HeldItemSnapshot.emptyHand()));

        AriaProtocolModels.CompanionReplyResponse rCompass = hCompass.future().get(5, TimeUnit.SECONDS);
        AriaProtocolModels.CompanionReplyResponse rBrass = hBrass.future().get(5, TimeUnit.SECONDS);
        AriaProtocolModels.CompanionReplyResponse rEmpty = hEmpty.future().get(5, TimeUnit.SECONDS);

        assertEquals("ok", rCompass.status);
        assertEquals("java_offline_test", rCompass.mode);
        assertTrue(rCompass.dialogue.contains("[离线测试模式]"));
        assertTrue(rCompass.dialogue.contains("指南针"));
        assertTrue(rCompass.dialogue.contains("minecraft:compass"));
        assertFalse(rCompass.dialogue.contains("create:brass_hand"));

        assertEquals("ok", rBrass.status);
        assertEquals("java_offline_test", rBrass.mode);
        assertTrue(rBrass.dialogue.contains("[离线测试模式]"));
        assertTrue(rBrass.dialogue.contains("黄铜手部零件"));
        assertTrue(rBrass.dialogue.contains("create:brass_hand"));
        assertFalse(rBrass.dialogue.contains("minecraft:compass"));

        assertEquals("ok", rEmpty.status);
        assertTrue(rEmpty.dialogue.contains("[离线测试模式]"));
        assertTrue(rEmpty.dialogue.contains("空手"));

        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void executesProviderOnBoundedDaemonWorkerThreadWithoutBlockingCaller() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> workerThreadName = new AtomicReference<>();
        AtomicBoolean workerIsDaemon = new AtomicBoolean(false);

        NativeModelProvider asyncProvider = testProvider((req, token) -> {
            workerThreadName.set(Thread.currentThread().getName());
            workerIsDaemon.set(Thread.currentThread().isDaemon());
            started.countDown();
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future = new CompletableFuture<>();
            CompletableFuture.runAsync(() -> {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                future.complete(matchingReply(req, "async ok"));
            });
            return future;
        });

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, asyncProvider, 5_000L);
        NativeTurnHandle handle = runtime.submitTurn(request("req-async", SESSION_A, ITEM_COMPASS));
        assertFalse(handle.future().isDone(), "submitTurn must return immediately without blocking caller");

        assertTrue(started.await(3, TimeUnit.SECONDS));
        assertNotNull(workerThreadName.get());
        assertTrue(workerThreadName.get().startsWith("aria-java-runtime-"), "Unexpected thread: " + workerThreadName.get());
        assertTrue(workerIsDaemon.get(), "Runtime worker thread must be daemon");

        release.countDown();
        AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(5, TimeUnit.SECONDS);
        assertEquals("async ok", reply.dialogue);
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void timesOutSlowProviderCancelsTokenAndSuppressesLateReply() throws Exception {
        CountDownLatch invoked = new CountDownLatch(1);
        CountDownLatch cancelListenerFired = new CountDownLatch(1);
        AtomicReference<CancellationToken> capturedToken = new AtomicReference<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture = new CompletableFuture<>();
        AtomicReference<AriaProtocolModels.CompanionReplyResponse> lateObservedReply = new AtomicReference<>();

        NativeModelProvider slowProvider = testProvider((req, token) -> {
            capturedToken.set(token);
            token.onCancel(cancelListenerFired::countDown);
            invoked.countDown();
            return providerFuture;
        });

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, slowProvider, 80L);
        NativeTurnRequest req = request("req-timeout", SESSION_A, ITEM_COMPASS);
        NativeTurnHandle handle = runtime.submitTurn(req);
        handle.future().thenAccept(lateObservedReply::set);

        assertTrue(invoked.await(3, TimeUnit.SECONDS));

        NativeTurnException ex = assertFailsWithTurnException(handle.future());
        assertEquals("timeout", ex.errorCode());
        assertTrue(ex.retryable());
        assertTrue(cancelListenerFired.await(3, TimeUnit.SECONDS));
        assertTrue(capturedToken.get().isCancelled());
        assertEquals("timeout", capturedToken.get().cancellationReason());
        assertTrue(providerFuture.isCancelled());
        assertEquals(0, runtime.inFlightCount());

        // Late provider completion MUST be completely ignored.
        providerFuture.complete(matchingReply(req, "LATE_REPLY_SHOULD_NOT_DELIVER"));
        assertNull(lateObservedReply.get());
    }

    @Test
    void supportsExplicitHandleCancelAndRuntimeCancelAndNotifiesCancellationToken() throws Exception {
        CountDownLatch invoked1 = new CountDownLatch(1);
        CountDownLatch listener1 = new CountDownLatch(1);
        AtomicReference<CancellationToken> token1 = new AtomicReference<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture1 = new CompletableFuture<>();

        CountDownLatch invoked2 = new CountDownLatch(1);
        CountDownLatch listener2 = new CountDownLatch(1);
        AtomicReference<CancellationToken> token2 = new AtomicReference<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture2 = new CompletableFuture<>();

        NativeModelProvider controllable = testProvider((req, token) -> {
            if ("req-cancel-1".equals(req.requestId())) {
                token1.set(token);
                token.onCancel(listener1::countDown);
                invoked1.countDown();
                return providerFuture1;
            }
            token2.set(token);
            token.onCancel(listener2::countDown);
            invoked2.countDown();
            return providerFuture2;
        });

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, controllable, 5_000L);

        // 1) handle.cancel(...)
        NativeTurnRequest req1 = request("req-cancel-1", SESSION_A, ITEM_COMPASS);
        NativeTurnHandle handle1 = runtime.submitTurn(req1);
        assertTrue(invoked1.await(3, TimeUnit.SECONDS));

        assertTrue(handle1.cancel("player_cancelled"));
        assertFalse(handle1.cancel("player_cancelled"), "Second cancel must be idempotent false");
        assertTrue(handle1.isCancelled());
        assertTrue(listener1.await(3, TimeUnit.SECONDS));
        assertTrue(token1.get().isCancelled());
        assertEquals("player_cancelled", token1.get().cancellationReason());
        assertTrue(providerFuture1.isCancelled());

        // Listeners registered after cancellation must run immediately once.
        AtomicInteger postCancelRuns = new AtomicInteger(0);
        token1.get().onCancel(postCancelRuns::incrementAndGet);
        assertEquals(1, postCancelRuns.get());

        NativeTurnException ex1 = assertFailsWithTurnException(handle1.future());
        assertEquals("cancelled", ex1.errorCode());

        // 2) runtime.cancel(requestId, reason)
        NativeTurnRequest req2 = request("req-cancel-2", SESSION_A, ITEM_BRASS_HAND);
        NativeTurnHandle handle2 = runtime.submitTurn(req2);
        assertTrue(invoked2.await(3, TimeUnit.SECONDS));

        assertTrue(runtime.cancel("req-cancel-2", "superseded_by_new_message"));
        assertFalse(runtime.cancel("req-nonexistent", "ignored"));
        assertTrue(handle2.isCancelled());
        assertTrue(listener2.await(3, TimeUnit.SECONDS));
        assertTrue(token2.get().isCancelled());
        assertEquals("superseded_by_new_message", token2.get().cancellationReason());
        assertTrue(providerFuture2.isCancelled());

        NativeTurnException ex2 = assertFailsWithTurnException(handle2.future());
        assertEquals("cancelled", ex2.errorCode());
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void dropsLateRepliesAfterCancellationOrSessionChange() throws Exception {
        CountDownLatch invokedA = new CountDownLatch(1);
        AtomicReference<CancellationToken> tokenA = new AtomicReference<>();
        // Provider intentionally ignores cancel and completes a separate reply later to prove runtime isolation.
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> delayedHolder = new CompletableFuture<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> exposedProviderFuture =
                delayedHolder.thenApply(r -> r);
        AtomicReference<AriaProtocolModels.CompanionReplyResponse> deliveredForA = new AtomicReference<>();

        NativeModelProvider provider = testProvider((req, token) -> {
            if (SESSION_A.equals(req.session())) {
                tokenA.set(token);
                invokedA.countDown();
                return exposedProviderFuture;
            }
            return CompletableFuture.completedFuture(matchingReply(req, "[离线测试模式] 会话 B 回复"));
        });

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, provider, 5_000L);
        NativeTurnRequest reqA = request("req-sess-a", SESSION_A, ITEM_COMPASS);
        NativeTurnHandle handleA = runtime.submitTurn(reqA);
        handleA.future().thenAccept(deliveredForA::set);

        assertTrue(invokedA.await(3, TimeUnit.SECONDS));

        // Switch session to SESSION_B while SESSION_A request is still in flight.
        runtime.onSessionChanged(SESSION_B);

        assertTrue(handleA.isCancelled());
        assertTrue(tokenA.get().isCancelled());
        NativeTurnException exA = assertFailsWithTurnException(handleA.future());
        assertEquals("cancelled", exA.errorCode());

        // Provider finishes SESSION_A late; runtime MUST discard it completely.
        delayedHolder.complete(matchingReply(reqA, "LATE_SESSION_A_REPLY"));
        assertNull(deliveredForA.get());

        // Subsequent request on SESSION_B succeeds cleanly.
        NativeTurnHandle handleB = runtime.submitTurn(request("req-sess-b", SESSION_B, ITEM_BRASS_HAND));
        AriaProtocolModels.CompanionReplyResponse replyB = handleB.future().get(5, TimeUnit.SECONDS);
        assertEquals("req-sess-b", replyB.requestId);
        assertEquals(SESSION_B.saveId(), replyB.saveId);
        assertEquals("[离线测试模式] 会话 B 回复", replyB.dialogue);
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void onSessionChangedNullCancelsAllInFlightButSameSessionPreservesTurn() throws Exception {
        CountDownLatch invoked = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> pending = new CompletableFuture<>();

        runtime = new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                testProvider((req, token) -> {
                    invoked.countDown();
                    return pending;
                }),
                5_000L);

        NativeTurnRequest req = request("req-same-sess", SESSION_A, ITEM_COMPASS);
        NativeTurnHandle handle = runtime.submitTurn(req);
        assertTrue(invoked.await(3, TimeUnit.SECONDS));

        // Same session notification must NOT cancel matching in-flight turn.
        runtime.onSessionChanged(SESSION_A);
        assertFalse(handle.isCancelled());
        assertFalse(handle.future().isDone());

        // Leaving world (null session) cancels all in-flight turns.
        runtime.onSessionChanged(null);
        assertTrue(handle.isCancelled());
        assertEquals("cancelled", assertFailsWithTurnException(handle.future()).errorCode());
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void recoversCleanlyAfterSyncThrowAsyncFailureAndMalformedReplies() throws Exception {
        AtomicInteger callSeq = new AtomicInteger(0);
        NativeModelProvider flakyProvider = testProvider((req, token) -> {
            int n = callSeq.incrementAndGet();
            return switch (n) {
                case 1 -> throw new RuntimeException("sync_boom");
                case 2 -> CompletableFuture.failedFuture(new IllegalStateException("async_boom"));
                case 3 -> null;
                case 4 -> CompletableFuture.completedFuture(null);
                case 5 -> {
                    AriaProtocolModels.CompanionReplyResponse wrongReq = matchingReply(req, "wrong req");
                    wrongReq.requestId = "req-other";
                    yield CompletableFuture.completedFuture(wrongReq);
                }
                case 6 -> {
                    AriaProtocolModels.CompanionReplyResponse wrongSess = matchingReply(req, "wrong save");
                    wrongSess.saveId = SESSION_B.saveId();
                    yield CompletableFuture.completedFuture(wrongSess);
                }
                default -> new OfflineTestModelProvider().generateReply(req, token);
            };
        });

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, flakyProvider, 5_000L);

        for (int i = 1; i <= 6; i++) {
            NativeTurnHandle failedHandle = runtime.submitTurn(request("req-fail-" + i, SESSION_A, ITEM_COMPASS));
            NativeTurnException ex = assertFailsWithTurnException(failedHandle.future());
            assertEquals("provider_error", ex.errorCode(), "Failure #" + i + " should map to provider_error");
            assertEquals(0, runtime.inFlightCount(), "Slot must be cleaned up after failure #" + i);
        }

        // Next normal request succeeds completely without queue or thread contamination.
        NativeTurnHandle recovered = runtime.submitTurn(request("req-recovered", SESSION_A, ITEM_BRASS_HAND));
        AriaProtocolModels.CompanionReplyResponse ok = recovered.future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", ok.status);
        assertTrue(ok.dialogue.contains("create:brass_hand"));
        assertTrue(ok.dialogue.contains("黄铜手部零件"));
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void enforcesFailClosedInJavaLiveModeForNullAndTestProviderAndRejectsLegacyMode() {
        // 1) JAVA_LIVE with null provider -> fail-closed live_provider_not_configured
        JavaTurnRuntime liveNull = JavaTurnRuntime.forLiveUnconfigured(5_000L);
        try {
            assertEquals(NativeRuntimeMode.JAVA_LIVE, liveNull.mode());
            NativeTurnHandle handle = liveNull.submitTurn(request("req-live-null", SESSION_A, ITEM_COMPASS));
            NativeTurnException ex = assertFailsWithTurnException(handle.future());
            assertEquals("live_provider_not_configured", ex.errorCode());
            assertFalse(ex.retryable());
            assertTrue(ex.userMessage().contains("正式模式"));
            assertTrue(ex.userMessage().contains("java_offline_test"));
            assertEquals(0, liveNull.inFlightCount());
        } finally {
            liveNull.shutdown();
        }

        // 2) JAVA_LIVE even when passed OfflineTestModelProvider or any isTestProvider()==true -> NEVER invokes provider!
        AtomicInteger testProviderCalls = new AtomicInteger(0);
        NativeModelProvider spyOfflineProvider = new NativeModelProvider() {
            private final OfflineTestModelProvider delegate = new OfflineTestModelProvider();

            @Override
            public String providerId() {
                return delegate.providerId();
            }

            @Override
            public String modeTag() {
                return delegate.modeTag();
            }

            @Override
            public boolean isTestProvider() {
                return true;
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest req, CancellationToken token) {
                testProviderCalls.incrementAndGet();
                return delegate.generateReply(req, token);
            }
        };

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, spyOfflineProvider, 5_000L);
        NativeTurnHandle liveWithTest = runtime.submitTurn(request("req-live-test", SESSION_A, ITEM_COMPASS));
        NativeTurnException ex = assertFailsWithTurnException(liveWithTest.future());
        assertEquals("live_provider_not_configured", ex.errorCode());
        assertFalse(ex.retryable());
        assertEquals(0, testProviderCalls.get(), "JAVA_LIVE must NEVER invoke a test provider");

        // 3) LEGACY_PYTHON_HTTP is rejected on construction
        assertThrows(
                IllegalArgumentException.class,
                () -> new JavaTurnRuntime(NativeRuntimeMode.LEGACY_PYTHON_HTTP, new OfflineTestModelProvider(), 5_000L));
        assertThrows(
                IllegalArgumentException.class,
                () -> JavaTurnRuntime.fromMode(NativeRuntimeMode.LEGACY_PYTHON_HTTP, 5_000L));
    }

    @Test
    void rejectsOverflowWhenBoundedQueueSaturatedAndStopsCleanlyOnShutdown() throws Exception {
        CountDownLatch workerBlocked = new CountDownLatch(1);
        CountDownLatch unblockWorker = new CountDownLatch(1);

        NativeModelProvider blockingSyncProvider = testProvider((req, token) -> {
            workerBlocked.countDown();
            try {
                unblockWorker.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return CompletableFuture.completedFuture(matchingReply(req, "done"));
        });

        // 1 worker + 1 queue slot -> 3rd concurrent submit triggers runtime_busy
        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, blockingSyncProvider, 5_000L, 1, 1);

        NativeTurnHandle h1 = runtime.submitTurn(request("req-q1", SESSION_A, ITEM_COMPASS));
        assertTrue(workerBlocked.await(3, TimeUnit.SECONDS));
        NativeTurnHandle h2 = runtime.submitTurn(request("req-q2", SESSION_A, ITEM_COMPASS));
        NativeTurnHandle h3 = runtime.submitTurn(request("req-q3", SESSION_A, ITEM_COMPASS));

        NativeTurnException busyEx = assertFailsWithTurnException(h3.future());
        assertEquals("runtime_busy", busyEx.errorCode());
        assertTrue(busyEx.retryable());

        // Shutdown cancels remaining in-flight turns and rejects subsequent turns with runtime_stopped.
        runtime.shutdown();
        unblockWorker.countDown();
        assertTrue(runtime.isShutdown());
        assertEquals("cancelled", assertFailsWithTurnException(h1.future()).errorCode());
        assertEquals("cancelled", assertFailsWithTurnException(h2.future()).errorCode());
        assertEquals(0, runtime.inFlightCount());

        NativeTurnHandle afterStop = runtime.submitTurn(request("req-after-stop", SESSION_A, ITEM_COMPASS));
        NativeTurnException stoppedEx = assertFailsWithTurnException(afterStop.future());
        assertEquals("runtime_stopped", stoppedEx.errorCode());
        assertFalse(stoppedEx.retryable());
    }

    @Test
    void dropsLateReplyAfterExplicitHandleCancelAndPropagatesDirectFutureCancel() throws Exception {
        CountDownLatch invoked1 = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> delayedSource1 = new CompletableFuture<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture1 = delayedSource1.thenApply(r -> r);
        AtomicReference<AriaProtocolModels.CompanionReplyResponse> delivered1 = new AtomicReference<>();

        CountDownLatch invoked2 = new CountDownLatch(1);
        AtomicReference<CancellationToken> token2 = new AtomicReference<>();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture2 = new CompletableFuture<>();

        NativeModelProvider provider = testProvider((req, token) -> {
            if ("req-late-cancel".equals(req.requestId())) {
                invoked1.countDown();
                return providerFuture1;
            }
            token2.set(token);
            invoked2.countDown();
            return providerFuture2;
        });

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, provider, 5_000L);

        // 1) Explicit handle.cancel(...) suppresses late completion from provider.
        NativeTurnRequest req1 = request("req-late-cancel", SESSION_A, ITEM_COMPASS);
        NativeTurnHandle handle1 = runtime.submitTurn(req1);
        handle1.future().thenAccept(delivered1::set);
        assertTrue(invoked1.await(3, TimeUnit.SECONDS));

        assertTrue(handle1.cancel("player_cancelled"));
        assertEquals("cancelled", assertFailsWithTurnException(handle1.future()).errorCode());
        delayedSource1.complete(matchingReply(req1, "LATE_AFTER_CANCEL"));
        assertNull(delivered1.get());

        // 2) Direct handle.future().cancel(true) also propagates to CancellationToken and frees in-flight slot.
        NativeTurnHandle handle2 = runtime.submitTurn(request("req-future-cancel", SESSION_A, ITEM_BRASS_HAND));
        assertTrue(invoked2.await(3, TimeUnit.SECONDS));
        assertTrue(handle2.future().cancel(true));
        assertTrue(handle2.isCancelled());
        assertTrue(token2.get().isCancelled());
        assertTrue(providerFuture2.isCancelled());
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void allowsNonTestProviderInJavaLiveModeForJ2Readiness() throws Exception {
        NativeModelProvider fakeLiveDouble = new NativeModelProvider() {
            @Override
            public String providerId() {
                return "stub_live_provider";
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
                AriaProtocolModels.CompanionReplyResponse reply = matchingReply(request, "live double reply");
                reply.mode = "java_live";
                return CompletableFuture.completedFuture(reply);
            }
        };

        runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, fakeLiveDouble, 5_000L);
        NativeTurnHandle handle = runtime.submitTurn(request("req-live-ok", SESSION_A, ITEM_COMPASS));
        AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(5, TimeUnit.SECONDS);
        assertEquals("java_live", reply.mode);
        assertEquals("live double reply", reply.dialogue);
        assertEquals(0, runtime.inFlightCount());
    }

    @Test
    void supportsForLiveCloudWithDynamicTimeoutSupplierAndPreservesCloudErrorCodes() throws Exception {
        AtomicLong dynamicTimeoutMs = new AtomicLong(5_000L);
        CountDownLatch slowStarted = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> hangingFuture = new CompletableFuture<>();

        NativeModelProvider liveDouble = new NativeModelProvider() {
            @Override
            public String providerId() {
                return "dynamic_live_double";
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
                if ("req-missing-key".equals(request.requestId())) {
                    return CompletableFuture.failedFuture(
                            new NativeTurnException("missing_api_key", "请先填写 API Key", false));
                }
                if ("req-slow".equals(request.requestId())) {
                    slowStarted.countDown();
                    return hangingFuture;
                }
                AriaProtocolModels.CompanionReplyResponse reply = matchingReply(request, "live ok");
                reply.mode = "java_live";
                return CompletableFuture.completedFuture(reply);
            }
        };

        runtime = JavaTurnRuntime.forLiveCloud(liveDouble, dynamicTimeoutMs::get);
        assertEquals(NativeRuntimeMode.JAVA_LIVE, runtime.mode());
        assertEquals(5_000L, runtime.defaultTimeoutMs());

        // Dynamic timeout update is observed immediately by defaultTimeoutMs() and subsequent turns.
        dynamicTimeoutMs.set(70L);
        assertEquals(70L, runtime.defaultTimeoutMs());

        NativeTurnHandle slowHandle = runtime.submitTurn(request("req-slow", SESSION_A, ITEM_COMPASS));
        assertTrue(slowStarted.await(3, TimeUnit.SECONDS));
        NativeTurnException timeoutEx = assertFailsWithTurnException(slowHandle.future());
        assertEquals("timeout", timeoutEx.errorCode());
        assertTrue(timeoutEx.userMessage().contains("70 ms"));

        // Preserves typed provider NativeTurnException (e.g., missing_api_key).
        dynamicTimeoutMs.set(5_000L);
        NativeTurnHandle missingHandle = runtime.submitTurn(request("req-missing-key", SESSION_A, ITEM_COMPASS));
        NativeTurnException missingEx = assertFailsWithTurnException(missingHandle.future());
        assertEquals("missing_api_key", missingEx.errorCode());
        assertFalse(missingEx.retryable());

        // Invalid (<= 0) or throwing dynamic supplier safely falls back to FALLBACK_TIMEOUT_MS.
        dynamicTimeoutMs.set(0L);
        assertEquals(JavaTurnRuntime.FALLBACK_TIMEOUT_MS, runtime.defaultTimeoutMs());
        runtime.shutdown();

        runtime = JavaTurnRuntime.forLiveCloud(liveDouble, () -> {
            throw new IllegalStateException("supplier_boom");
        });
        assertEquals(JavaTurnRuntime.FALLBACK_TIMEOUT_MS, runtime.defaultTimeoutMs());
        AriaProtocolModels.CompanionReplyResponse ok =
                runtime.submitTurn(request("req-fallback-ok", SESSION_A, ITEM_COMPASS))
                        .future().get(5, TimeUnit.SECONDS);
        assertEquals("live ok", ok.dialogue);
    }

    @Test
    void forLiveCloudStillRefusesTestProviderFailClosed() {
        AtomicInteger calls = new AtomicInteger(0);
        NativeModelProvider spyTest = testProvider((req, token) -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(matchingReply(req, "should not run"));
        });
        runtime = JavaTurnRuntime.forLiveCloud(spyTest, () -> 5_000L);
        NativeTurnException ex = assertFailsWithTurnException(
                runtime.submitTurn(request("req-live-cloud-test-blocked", SESSION_A, ITEM_COMPASS)).future());
        assertEquals("live_provider_not_configured", ex.errorCode());
        assertEquals(0, calls.get());
    }

    @Test
    void hasZeroNetworkOrLegacyServiceDependenciesInSource() throws Exception {
        Path runtimeSrc = Path.of("src/main/java/com/aria/companion/runtime/JavaTurnRuntime.java");
        String source = Files.readString(runtimeSrc, StandardCharsets.UTF_8);

        assertFalse(source.contains("java.net"));
        assertFalse(source.contains("HttpClient"));
        assertFalse(source.contains("127.0.0.1"));
        assertFalse(source.contains("8765"));
        assertFalse(source.contains("AriaHttpClient"));
        assertFalse(source.contains("ARIA_LLM_API_KEY"));
        assertFalse(source.contains(".env"));
    }

    private static NativeTurnRequest request(String requestId, SessionContext session, HeldItemSnapshot item) {
        return new NativeTurnRequest(
                requestId,
                session,
                "这个有什么用？",
                false,
                item,
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of());
    }

    private static AriaProtocolModels.CompanionReplyResponse matchingReply(NativeTurnRequest req, String dialogue) {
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
        reply.mode = "java_offline_test";
        return reply;
    }

    private static NativeTurnException assertFailsWithTurnException(
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future) {
        ExecutionException exec = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        assertInstanceOf(
                NativeTurnException.class,
                exec.getCause(),
                "Expected NativeTurnException, got: " + exec.getCause());
        return (NativeTurnException) exec.getCause();
    }

    @FunctionalInterface
    private interface ReplyFn {
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> apply(
                NativeTurnRequest req, CancellationToken token);
    }

    private static NativeModelProvider testProvider(ReplyFn fn) {
        return new NativeModelProvider() {
            @Override
            public String providerId() {
                return "test_double_provider";
            }

            @Override
            public String modeTag() {
                return "java_offline_test";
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
