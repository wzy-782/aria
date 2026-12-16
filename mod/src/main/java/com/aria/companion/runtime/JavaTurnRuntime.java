package com.aria.companion.runtime;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.OfflineTestModelProvider;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java asynchronous turn runtime implementing {@link NativeTurnRuntimePort}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Never blocks calling threads (bounded daemon worker pool + daemon timeout scheduler).</li>
 *   <li>Fail-closed in {@link NativeRuntimeMode#JAVA_LIVE}: refuses {@code null} or test providers
 *       with {@code live_provider_not_configured} without ever invoking a test provider or fabricating replies.</li>
 *   <li>Enforces per-turn timeouts, explicit cancellation, session-change cancellation,
 *       strict response identity validation, late-reply suppression, and clean exception recovery.</li>
 * </ul>
 */
public final class JavaTurnRuntime implements NativeTurnRuntimePort {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.runtime");

    public static final int DEFAULT_WORKER_THREADS = 2;
    public static final int DEFAULT_QUEUE_CAPACITY = 16;
    public static final long FALLBACK_TIMEOUT_MS = 28_000L;
    public static final String LIVE_NOT_CONFIGURED_CODE = "live_provider_not_configured";
    public static final String LOCAL_PLANNING_MODE_TAG = "java_local_planning";
    public static final String LIVE_NOT_CONFIGURED_MESSAGE =
            "当前为正式模式，云端模型接口尚未在 J1 接入，不会伪造答复。如需离线联调请显式启用 java_offline_test 模式。";

    private final NativeRuntimeMode mode;
    private final NativeModelProvider provider;
    private final LongSupplier timeoutMsSupplier;
    private final ThreadPoolExecutor workerExecutor;
    private final ScheduledThreadPoolExecutor timeoutScheduler;

    private final ConcurrentHashMap<String, ActiveTurn> inFlight = new ConcurrentHashMap<>();
    private final AtomicBoolean shutdown = new AtomicBoolean(false);
    private final AtomicLong sessionEpoch = new AtomicLong(0L);
    private final AtomicReference<SessionContext> lastChangedSession = new AtomicReference<>(null);
    private final Object sessionStateLock = new Object();
    private volatile PlanningMemoryPort planningMemoryPort;

    public JavaTurnRuntime(NativeRuntimeMode mode, NativeModelProvider provider, long defaultTimeoutMs) {
        this(mode, provider, defaultTimeoutMs, DEFAULT_WORKER_THREADS, DEFAULT_QUEUE_CAPACITY);
    }

    public JavaTurnRuntime(
            NativeRuntimeMode mode,
            NativeModelProvider provider,
            long defaultTimeoutMs,
            int maxWorkerThreads,
            int maxQueueCapacity) {
        this(
                mode,
                provider,
                requirePositiveTimeoutSupplier(defaultTimeoutMs),
                maxWorkerThreads,
                maxQueueCapacity);
    }

    public JavaTurnRuntime(
            NativeRuntimeMode mode,
            NativeModelProvider provider,
            LongSupplier timeoutMsSupplier) {
        this(mode, provider, timeoutMsSupplier, DEFAULT_WORKER_THREADS, DEFAULT_QUEUE_CAPACITY);
    }

    public JavaTurnRuntime(
            NativeRuntimeMode mode,
            NativeModelProvider provider,
            LongSupplier timeoutMsSupplier,
            int maxWorkerThreads,
            int maxQueueCapacity) {
        this(mode, provider, timeoutMsSupplier, maxWorkerThreads, maxQueueCapacity, null);
    }

    public JavaTurnRuntime(
            NativeRuntimeMode mode,
            NativeModelProvider provider,
            LongSupplier timeoutMsSupplier,
            int maxWorkerThreads,
            int maxQueueCapacity,
            PlanningMemoryPort planningMemoryPort) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(timeoutMsSupplier, "timeoutMsSupplier");
        if (mode == NativeRuntimeMode.LEGACY_PYTHON_HTTP) {
            throw new IllegalArgumentException(
                    "JavaTurnRuntime only supports native Java modes (JAVA_LIVE / JAVA_OFFLINE_TEST), got: " + mode);
        }
        if (maxWorkerThreads <= 0) {
            throw new IllegalArgumentException("maxWorkerThreads must be > 0, got: " + maxWorkerThreads);
        }
        if (maxQueueCapacity <= 0) {
            throw new IllegalArgumentException("maxQueueCapacity must be > 0, got: " + maxQueueCapacity);
        }
        if (mode == NativeRuntimeMode.JAVA_OFFLINE_TEST && provider == null) {
            throw new IllegalArgumentException("provider must not be null in JAVA_OFFLINE_TEST mode");
        }

        this.mode = mode;
        this.provider = provider;
        this.timeoutMsSupplier = timeoutMsSupplier;
        this.planningMemoryPort = planningMemoryPort;

        AtomicInteger workerIndex = new AtomicInteger(1);
        ThreadFactory workerFactory = runnable -> {
            Thread thread = new Thread(runnable, "aria-java-runtime-" + workerIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        this.workerExecutor = new ThreadPoolExecutor(
                maxWorkerThreads,
                maxWorkerThreads,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(maxQueueCapacity),
                workerFactory,
                new ThreadPoolExecutor.AbortPolicy());
        this.workerExecutor.allowCoreThreadTimeOut(true);

        ThreadFactory timeoutFactory = runnable -> {
            Thread thread = new Thread(runnable, "aria-java-timeout");
            thread.setDaemon(true);
            return thread;
        };
        this.timeoutScheduler = new ScheduledThreadPoolExecutor(1, timeoutFactory);
        this.timeoutScheduler.setRemoveOnCancelPolicy(true);
    }

    public static JavaTurnRuntime forOfflineTest(long timeoutMs) {
        return new JavaTurnRuntime(NativeRuntimeMode.JAVA_OFFLINE_TEST, new OfflineTestModelProvider(), timeoutMs);
    }

    public static JavaTurnRuntime forLiveUnconfigured(long timeoutMs) {
        return new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, null, timeoutMs);
    }

    public static JavaTurnRuntime forLiveCloud(
            NativeModelProvider liveProvider, LongSupplier timeoutMsSupplier) {
        Objects.requireNonNull(liveProvider, "liveProvider");
        Objects.requireNonNull(timeoutMsSupplier, "timeoutMsSupplier");
        return new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, liveProvider, timeoutMsSupplier);
    }

    public static JavaTurnRuntime forLiveCloud(NativeModelProvider liveProvider, long timeoutMs) {
        Objects.requireNonNull(liveProvider, "liveProvider");
        return new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, liveProvider, timeoutMs);
    }

    public static JavaTurnRuntime fromMode(NativeRuntimeMode mode, long timeoutMs) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case JAVA_OFFLINE_TEST -> forOfflineTest(timeoutMs);
            case JAVA_LIVE -> forLiveUnconfigured(timeoutMs);
            case LEGACY_PYTHON_HTTP -> throw new IllegalArgumentException(
                    "JavaTurnRuntime does not handle LEGACY_PYTHON_HTTP");
        };
    }

    @Override
    public NativeRuntimeMode mode() {
        return mode;
    }

    @Override
    public long defaultTimeoutMs() {
        return resolveTimeoutMs();
    }

    public int inFlightCount() {
        return inFlight.size();
    }

    public boolean isShutdown() {
        return shutdown.get();
    }

    public void setPlanningMemoryPort(PlanningMemoryPort planningMemoryPort) {
        this.planningMemoryPort = planningMemoryPort;
    }

    public PlanningMemoryPort planningMemoryPort() {
        return planningMemoryPort;
    }

    @Override
    public NativeTurnHandle submitTurn(NativeTurnRequest request) {
        Objects.requireNonNull(request, "request");

        if (shutdown.get()) {
            return immediateFailedHandle(
                    request,
                    new NativeTurnException("runtime_stopped", "本地推理运行时已停止。", false));
        }

        boolean localPlanningFastPath = isLocalPlanningFastPath(request);
        if (!localPlanningFastPath) {
            // Fail-closed safety invariant: JAVA_LIVE MUST NEVER invoke a test provider or fabricate replies.
            if (mode == NativeRuntimeMode.JAVA_LIVE && (provider == null || provider.isTestProvider())) {
                return immediateFailedHandle(
                        request,
                        new NativeTurnException(LIVE_NOT_CONFIGURED_CODE, LIVE_NOT_CONFIGURED_MESSAGE, false));
            }

            if (provider == null) {
                return immediateFailedHandle(
                        request,
                        new NativeTurnException("provider_error", "模型提供方未配置。", false));
            }
        }

        long startEpoch = sessionEpoch.get();
        ActiveTurn turn = new ActiveTurn(request, startEpoch);

        ActiveTurn previous = inFlight.put(request.requestId(), turn);
        if (previous != null) {
            previous.cancel("duplicate_request_id");
        }

        // Re-check shutdown and concurrent session rotation after registering in inFlight.
        if (shutdown.get()) {
            turn.failWith(new NativeTurnException("runtime_stopped", "本地推理运行时已停止。", false), "runtime_stopped");
            return turn;
        }
        if (isStaleForSession(turn)) {
            turn.cancel("session_changed");
            return turn;
        }

        long turnTimeoutMs = resolveTimeoutMs();
        try {
            ScheduledFuture<?> timeoutTask = timeoutScheduler.schedule(
                    () -> turn.timeout(turnTimeoutMs),
                    turnTimeoutMs,
                    TimeUnit.MILLISECONDS);
            turn.setTimeoutTask(timeoutTask);

            Future<?> workerTask = workerExecutor.submit(() -> executeTurn(turn));
            turn.setWorkerTask(workerTask);
        } catch (RejectedExecutionException ex) {
            if (shutdown.get()) {
                turn.failWith(new NativeTurnException("runtime_stopped", "本地推理运行时已停止。", false), "runtime_stopped");
            } else {
                turn.failWith(new NativeTurnException("runtime_busy", "本地推理队列已满，请稍后再试。", true, ex), "runtime_busy");
            }
        }

        return turn;
    }

    @Override
    public boolean cancel(String requestId, String reason) {
        if (requestId == null || requestId.isBlank()) {
            return false;
        }
        ActiveTurn turn = inFlight.get(requestId.trim());
        return turn != null && turn.cancel(reason);
    }

    @Override
    public void onSessionChanged(SessionContext newSessionOrNull) {
        synchronized (sessionStateLock) {
            lastChangedSession.set(newSessionOrNull);
            sessionEpoch.incrementAndGet();
        }

        String reason = newSessionOrNull == null ? "session_ended" : "session_changed";
        for (ActiveTurn turn : inFlight.values()) {
            if (!Objects.equals(turn.session(), newSessionOrNull)) {
                turn.cancel(reason);
            }
        }
    }

    @Override
    public void shutdown() {
        if (!shutdown.compareAndSet(false, true)) {
            return;
        }
        for (ActiveTurn turn : inFlight.values()) {
            turn.cancel("runtime_shutdown");
        }
        inFlight.clear();
        timeoutScheduler.shutdownNow();
        workerExecutor.shutdownNow();
    }

    private void executeTurn(ActiveTurn turn) {
        turn.setExecutingWorkerThread(Thread.currentThread());
        try {
            if (turn.isTerminal() || isStaleForSession(turn)) {
                if (!turn.isTerminal()) {
                    turn.cancel("session_changed");
                }
                return;
            }

            if (isLocalPlanningFastPath(turn.request)) {
                AriaProtocolModels.CompanionReplyResponse localReply = buildLocalPlanningReply(turn.request);
                validateAndComplete(turn, localReply, true);
                return;
            }

            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture;
            try {
                providerFuture = provider.generateReply(turn.request, turn.cancellationToken);
            } catch (Throwable ex) {
                handleProviderFailure(turn, ex);
                return;
            }

            if (providerFuture == null) {
                turn.failWith(
                        new NativeTurnException("provider_error", "模型提供方未返回异步结果。", true),
                        "provider_null_future");
                return;
            }

            turn.attachProviderFuture(providerFuture);
            if (turn.isTerminal()) {
                providerFuture.cancel(true);
                return;
            }

            providerFuture.whenComplete((reply, err) -> {
                if (turn.isTerminal()) {
                    LOGGER.debug("Discarded late provider completion for request {}", turn.requestId());
                    return;
                }
                if (isStaleForSession(turn)) {
                    turn.cancel("session_changed");
                    return;
                }
                if (err != null) {
                    handleProviderFailure(turn, err);
                    return;
                }
                validateAndComplete(turn, reply, false);
            });
        } catch (Throwable unexpected) {
            handleProviderFailure(turn, unexpected);
        } finally {
            turn.setExecutingWorkerThread(null);
            // Clear any stray interrupt flag on pooled worker thread before returning it to the pool.
            Thread.interrupted();
        }
    }

    private void validateAndComplete(
            ActiveTurn turn, AriaProtocolModels.CompanionReplyResponse reply, boolean localFastPath) {
        if (turn.isTerminal()) {
            LOGGER.debug("Discarded late reply before validation for request {}", turn.requestId());
            return;
        }
        if (reply == null) {
            turn.failWith(
                    new NativeTurnException("provider_error", "模型提供方返回了空响应。", true),
                    "provider_null_reply");
            return;
        }
        if (!Objects.equals(turn.requestId(), reply.requestId)) {
            turn.failWith(
                    new NativeTurnException("provider_error", "模型回复的请求编号不匹配，已安全丢弃。", false),
                    "provider_request_id_mismatch");
            return;
        }
        if (!turn.session().matches(reply.sessionId, reply.saveId, reply.playerUuid)) {
            turn.failWith(
                    new NativeTurnException("provider_error", "模型回复的会话上下文与当前存档不匹配，已安全丢弃。", false),
                    "provider_session_mismatch");
            return;
        }
        if (isStaleForSession(turn)) {
            turn.cancel("session_changed");
            return;
        }

        normalizeInferenceRequestUsage(turn.request, reply, localFastPath);
        AriaProtocolModels.CompanionReplyResponse verifiedReply =
                PlanningOutputVerifier.verify(turn.request, reply);

        synchronized (sessionStateLock) {
            if (shutdown.get()) {
                turn.cancel("runtime_shutdown");
                return;
            }
            if (isStaleForSession(turn)) {
                turn.cancel("session_changed");
                return;
            }
            if (!turn.claimTerminalForSuccess()) {
                LOGGER.debug("Discarded late completion after terminal transition for request {}", turn.requestId());
                return;
            }
        }

        turn.cleanupResourcesAfterClaimedSuccess();
        commitPlanningMutationAfterSuccess(turn, verifiedReply);
        turn.completeExternalFuture(verifiedReply);
    }

    private void normalizeInferenceRequestUsage(
            NativeTurnRequest request, AriaProtocolModels.CompanionReplyResponse reply, boolean localFastPath) {
        if (localFastPath) {
            AriaProtocolModels.UsageStats stats =
                    reply.usage == null ? new AriaProtocolModels.UsageStats() : reply.usage;
            stats.inferenceRequests = 0;
            stats.providerReported = false;
            stats.toolCalls = 0;
            stats.retryCount = 0;
            stats.promptTokens = null;
            stats.completionTokens = null;
            stats.totalTokens = null;
            stats.cachedInputTokens = null;
            stats.reasoningTokens = null;
            stats.estimatedCostUsd = null;
            reply.usage = stats;
            return;
        }
        boolean isLiveNonTestProvider = provider != null && !provider.isTestProvider();
        if (isLiveNonTestProvider) {
            if (reply.usage != null && reply.usage.inferenceRequests <= 0) {
                reply.usage.inferenceRequests = 1;
            } else if (reply.usage == null && isPlanningActive(request)) {
                AriaProtocolModels.UsageStats stats = new AriaProtocolModels.UsageStats();
                stats.inferenceRequests = 1;
                stats.providerReported = false;
                stats.toolCalls = 0;
                stats.retryCount = 0;
                reply.usage = stats;
            }
        }
    }

    private void commitPlanningMutationAfterSuccess(
            ActiveTurn turn, AriaProtocolModels.CompanionReplyResponse verifiedReply) {
        PlanningMemoryPort memoryPort = this.planningMemoryPort;
        PlanningTurnBundle verifiedBundle = verifiedReply.planningResult;
        if (memoryPort == null || verifiedBundle == null || !verifiedBundle.planningActive()) {
            return;
        }
        PendingMemoryMutation mutation = verifiedBundle.pendingMutation();
        if (mutation == null) {
            return;
        }
        try {
            boolean stillCurrent = !shutdown.get() && !isStaleForSession(turn);
            PlanningMemoryPort.MemoryMutationOutcome outcome =
                    memoryPort.applyGuardedMutation(turn.session(), mutation, stillCurrent);
            if (outcome != null && !outcome.applied()) {
                String reason = outcome.rejectionReason().isBlank() ? "rejected" : outcome.rejectionReason();
                recordMemoryMutationRejection(verifiedReply, verifiedBundle, mutation, "memory_mutation_rejected:" + reason);
            }
        } catch (Throwable ex) {
            LOGGER.warn(
                    "PlanningMemoryPort.applyGuardedMutation failed cleanly for request {}: {}",
                    turn.requestId(),
                    SecretRedactor.redact(ex.getMessage()));
            recordMemoryMutationRejection(verifiedReply, verifiedBundle, mutation, "memory_mutation_error");
        }
    }

    private static void recordMemoryMutationRejection(
            AriaProtocolModels.CompanionReplyResponse reply,
            PlanningTurnBundle verifiedBundle,
            PendingMemoryMutation mutation,
            String note) {
        List<String> mergedNotes = new ArrayList<>(verifiedBundle.guardNotes());
        mergedNotes.add(note);
        String nextPersistedGoalId = verifiedBundle.persistedGoalId();
        if (mutation.goalMutationAction() == PlanningGoalAction.PERSIST_SELECTED) {
            nextPersistedGoalId = null;
            if (reply.proposedGoalChanges != null) {
                reply.proposedGoalChanges.removeIf(g -> g != null && "accepted".equalsIgnoreCase(g.targetStatus));
            }
        }
        reply.planningResult = new PlanningTurnBundle(
                verifiedBundle.planningActive(),
                verifiedBundle.companionId(),
                verifiedBundle.planningIntent(),
                verifiedBundle.goalAction(),
                nextPersistedGoalId,
                verifiedBundle.handleLocallyWithoutCloud(),
                verifiedBundle.activeEvidence(),
                verifiedBundle.citedEvidenceIds(),
                verifiedBundle.inventoryAccounting(),
                verifiedBundle.proposedRoutes(),
                verifiedBundle.activeGoals(),
                verifiedBundle.preferences(),
                verifiedBundle.immediateVerifiableStep(),
                verifiedBundle.unknownUncertaintiesStated(),
                verifiedBundle.groundedReplyZh(),
                verifiedBundle.groundedBubbleZh(),
                verifiedBundle.budget(),
                verifiedBundle.turnCloudCallsExpected(),
                mergedNotes,
                verifiedBundle.pendingMutation());
    }

    private static boolean isPlanningActive(NativeTurnRequest request) {
        PlanningTurnBundle planning = request.planningContext();
        return planning != null && planning.planningActive();
    }

    private static boolean isLocalPlanningFastPath(NativeTurnRequest request) {
        PlanningTurnBundle planning = request.planningContext();
        return planning != null && planning.planningActive() && planning.handleLocallyWithoutCloud();
    }

    private static AriaProtocolModels.CompanionReplyResponse buildLocalPlanningReply(NativeTurnRequest request) {
        PlanningTurnBundle planning = request.planningContext();
        PlanningCompanionId companion = PlanningCompanionId.fromId(planning.companionId());

        AriaProtocolModels.CompanionReplyResponse response = new AriaProtocolModels.CompanionReplyResponse();
        response.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        response.requestId = request.requestId();
        response.sessionId = request.session().sessionId();
        response.saveId = request.session().saveId();
        response.playerUuid = request.session().playerUuid();
        response.timestampMs = System.currentTimeMillis();
        response.status = "ok";
        response.speaker = companion.displayName();
        response.dialogue = planning.groundedReplyZh();
        response.overheadBubble = planning.groundedBubbleZh().isBlank() ? null : planning.groundedBubbleZh();
        response.mode = LOCAL_PLANNING_MODE_TAG;

        AriaProtocolModels.AllowedAction action = new AriaProtocolModels.AllowedAction();
        action.actionId = "";
        action.type = AllowedActionType.NONE.name();
        action.requiresExplicitIntent = true;
        action.reason = "java_local_planning_fast_path";
        response.action = action;

        AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
        usage.providerReported = false;
        usage.toolCalls = 0;
        usage.inferenceRequests = 0;
        usage.retryCount = 0;
        response.usage = usage;

        response.planningResult = planning;
        return response;
    }

    private void handleProviderFailure(ActiveTurn turn, Throwable rawError) {
        if (turn.isTerminal()) {
            LOGGER.debug("Ignored late provider error for already-finished request {}", turn.requestId());
            return;
        }
        Throwable cause = unwrap(rawError);
        if (cause instanceof NativeTurnException nte) {
            turn.failWith(nte, nte.errorCode());
            return;
        }
        if (cause instanceof CancellationException) {
            if (turn.cancellationToken.isCancelled()) {
                turn.cancel(turn.cancellationToken.cancellationReason());
            } else {
                turn.failWith(
                        new NativeTurnException("provider_error", "模型提供方意外取消了请求，请稍后重试。", true, cause),
                        "provider_cancelled");
            }
            return;
        }
        LOGGER.debug("Provider failed for request {}: {}", turn.requestId(), SecretRedactor.redact(cause.getMessage()));
        turn.failWith(
                new NativeTurnException("provider_error", "模型推理发生异常，请稍后重试。", true, cause),
                "provider_error");
    }

    private long resolveTimeoutMs() {
        try {
            long supplied = timeoutMsSupplier.getAsLong();
            return supplied > 0L ? supplied : FALLBACK_TIMEOUT_MS;
        } catch (Throwable ex) {
            LOGGER.debug("Timeout supplier threw; using fallback {} ms: {}",
                    FALLBACK_TIMEOUT_MS, SecretRedactor.redact(ex.getMessage()));
            return FALLBACK_TIMEOUT_MS;
        }
    }

    private static LongSupplier requirePositiveTimeoutSupplier(long defaultTimeoutMs) {
        if (defaultTimeoutMs <= 0L) {
            throw new IllegalArgumentException("defaultTimeoutMs must be > 0, got: " + defaultTimeoutMs);
        }
        return () -> defaultTimeoutMs;
    }

    private boolean isStaleForSession(ActiveTurn turn) {
        return sessionEpoch.get() != turn.startEpoch
                && !Objects.equals(lastChangedSession.get(), turn.session());
    }

    private static NativeTurnHandle immediateFailedHandle(NativeTurnRequest request, NativeTurnException exception) {
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> failed = CompletableFuture.failedFuture(exception);
        return new NativeTurnHandle() {
            @Override
            public String requestId() {
                return request.requestId();
            }

            @Override
            public SessionContext session() {
                return request.session();
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
                return failed;
            }

            @Override
            public boolean cancel(String reason) {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }
        };
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static String normalizeReason(String reason, String fallback) {
        return (reason == null || reason.isBlank()) ? fallback : reason.trim();
    }

    private final class ActiveTurn implements NativeTurnHandle {
        final NativeTurnRequest request;
        final long startEpoch;
        final MutableCancellationToken cancellationToken = new MutableCancellationToken();
        final CompletableFuture<AriaProtocolModels.CompanionReplyResponse> externalFuture = new CompletableFuture<>();

        private final AtomicBoolean terminal = new AtomicBoolean(false);
        private final AtomicBoolean explicitlyCancelled = new AtomicBoolean(false);
        private final AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> providerFutureRef =
                new AtomicReference<>(null);
        private final AtomicReference<ScheduledFuture<?>> timeoutTaskRef = new AtomicReference<>(null);
        private final AtomicReference<Future<?>> workerTaskRef = new AtomicReference<>(null);
        private volatile Thread executingWorkerThread;

        ActiveTurn(NativeTurnRequest request, long startEpoch) {
            this.request = request;
            this.startEpoch = startEpoch;
            this.externalFuture.whenComplete((ignored, err) -> {
                if (this.externalFuture.isCancelled()) {
                    cancel("future_cancelled");
                }
            });
        }

        @Override
        public String requestId() {
            return request.requestId();
        }

        @Override
        public SessionContext session() {
            return request.session();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future() {
            return externalFuture;
        }

        @Override
        public boolean isCancelled() {
            return explicitlyCancelled.get();
        }

        boolean isTerminal() {
            return terminal.get();
        }

        void setExecutingWorkerThread(Thread thread) {
            this.executingWorkerThread = thread;
        }

        void setTimeoutTask(ScheduledFuture<?> timeoutTask) {
            timeoutTaskRef.set(timeoutTask);
            if (terminal.get() && timeoutTask != null && timeoutTaskRef.compareAndSet(timeoutTask, null)) {
                timeoutTask.cancel(false);
            }
        }

        void setWorkerTask(Future<?> workerTask) {
            workerTaskRef.set(workerTask);
            if (terminal.get() && workerTask != null && workerTaskRef.compareAndSet(workerTask, null)) {
                workerTask.cancel(executingWorkerThread != Thread.currentThread());
            }
        }

        void attachProviderFuture(CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture) {
            providerFutureRef.set(providerFuture);
            if (terminal.get() && providerFuture != null && providerFutureRef.compareAndSet(providerFuture, null)) {
                providerFuture.cancel(true);
            }
        }

        boolean claimTerminalForSuccess() {
            return terminal.compareAndSet(false, true);
        }

        void cleanupResourcesAfterClaimedSuccess() {
            cleanupResources(false, false);
        }

        void completeExternalFuture(AriaProtocolModels.CompanionReplyResponse reply) {
            externalFuture.complete(reply);
        }

        void failWith(NativeTurnException exception, String tokenReason) {
            if (!terminal.compareAndSet(false, true)) {
                return;
            }
            cancellationToken.triggerCancel(tokenReason);
            cleanupResources(true, false);
            externalFuture.completeExceptionally(exception);
        }

        void timeout(long timeoutMs) {
            if (!terminal.compareAndSet(false, true)) {
                return;
            }
            cancellationToken.triggerCancel("timeout");
            cleanupResources(true, true);
            externalFuture.completeExceptionally(new NativeTurnException(
                    "timeout",
                    "本次提问超时（超过 " + timeoutMs + " ms），已自动取消，请稍后重试。",
                    true));
        }

        @Override
        public boolean cancel(String reason) {
            if (!terminal.compareAndSet(false, true)) {
                return false;
            }
            String normalized = normalizeReason(reason, "cancelled");
            explicitlyCancelled.set(true);
            cancellationToken.triggerCancel(normalized);
            cleanupResources(true, true);
            externalFuture.completeExceptionally(new NativeTurnException(
                    "cancelled",
                    "本次提问已取消（" + normalized + "）。",
                    false));
            return true;
        }

        private void cleanupResources(boolean cancelProviderFuture, boolean cancelWorkerTask) {
            inFlight.remove(request.requestId(), this);
            ScheduledFuture<?> timeoutTask = timeoutTaskRef.getAndSet(null);
            if (timeoutTask != null) {
                timeoutTask.cancel(false);
            }
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture =
                    providerFutureRef.getAndSet(null);
            if (cancelProviderFuture && providerFuture != null) {
                providerFuture.cancel(true);
            }
            Future<?> workerTask = workerTaskRef.getAndSet(null);
            if (cancelWorkerTask && workerTask != null) {
                workerTask.cancel(executingWorkerThread != Thread.currentThread());
            }
        }
    }

    private static final class MutableCancellationToken implements CancellationToken {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile String reason = "";
        private final List<Runnable> listeners = new ArrayList<>(2);

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public String cancellationReason() {
            return reason;
        }

        @Override
        public void onCancel(Runnable listener) {
            if (listener == null) {
                return;
            }
            boolean invokeImmediately = false;
            synchronized (listeners) {
                if (cancelled.get()) {
                    invokeImmediately = true;
                } else {
                    listeners.add(listener);
                }
            }
            if (invokeImmediately) {
                runListenerSafely(listener);
            }
        }

        void triggerCancel(String cancelReason) {
            String normalized = normalizeReason(cancelReason, "cancelled");
            List<Runnable> toNotify = null;
            synchronized (listeners) {
                if (cancelled.compareAndSet(false, true)) {
                    this.reason = normalized;
                    if (!listeners.isEmpty()) {
                        toNotify = new ArrayList<>(listeners);
                        listeners.clear();
                    }
                }
            }
            if (toNotify != null) {
                for (Runnable listener : toNotify) {
                    runListenerSafely(listener);
                }
            }
        }

        private static void runListenerSafely(Runnable listener) {
            try {
                listener.run();
            } catch (Throwable ex) {
                LOGGER.debug("CancellationToken listener threw exception: {}", SecretRedactor.redact(ex.getMessage()));
            }
        }
    }
}
