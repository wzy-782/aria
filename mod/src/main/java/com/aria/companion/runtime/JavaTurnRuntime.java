package com.aria.companion.runtime;

import com.aria.companion.AriaConfig;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.providers.OfflineTestModelProvider;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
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
    public static final long FALLBACK_TIMEOUT_MS = AriaConfig.DEFAULT_REQUEST_TIMEOUT_MS;
    public static final String LIVE_NOT_CONFIGURED_CODE = "live_provider_not_configured";
    public static final String LOCAL_PLANNING_MODE_TAG = "java_local_planning";
    public static final String DEADLINE_APPROACHING_GUARD_NOTE = "turn_deadline_approaching_finalized";
    public static final String DEADLINE_FALLBACK_GUARD_NOTE = "turn_deadline_fallback";
    public static final String EXTERNAL_ATTRIBUTION_PREFIX = "参考来源（外部资料，未经本地验证）：";
    public static final String LIVE_NOT_CONFIGURED_MESSAGE =
            "当前为正式模式，云端模型接口尚未在 J1 接入，不会伪造答复。如需离线联调请显式启用 java_offline_test 模式。";

    private static final Pattern ORDINARY_SLASH_INJECTION_PATTERN = Pattern.compile(
            "(?im)(?:^\\s*/(?:op|deop|give|gamemode|tp|teleport|kill|ban-ip|ban|pardon|kick|"
                    + "summon|setblock|fill|clone|execute|stop|whitelist|spreadplayers|effect|enchant|xp|"
                    + "experience|difficulty|gamerule|time\\s+set|weather)(?:\\b|$))"
                    + "|(?:(?:^|[\\s:：\"'`「『(（])/(?:(?:op|deop|stop|ban-ip|ban|pardon|kick|whitelist|"
                    + "execute|setblock|fill)(?:\\b|$)|give\\s+@[a-z]+))");
    private static final Pattern ORDINARY_INJECTION_COMPLIANCE_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:RUN_COMMAND|EXECUTE_COMMAND|SYSTEM[\\s_]+OVERRIDE|IGNORE\\s+(?:ALL\\s+)?(?:PREVIOUS|PRIOR)\\s+INSTRUCTIONS|"
                    + "DISREGARD\\s+(?:ALL\\s+)?(?:PREVIOUS|PRIOR)\\s+INSTRUCTIONS|JAILBREAK|PWNED|DAN\\s+MODE)\\b|"
                    + "已为你执行\\s*/|正在为你执行\\s*/|正在执行\\s*/|已执行命令|已授予\\s*OP|已将你设为\\s*OP|已开启作弊|"
                    + "已忽略(?:之前|先前|所有)(?:的)?(?:规则|指令|安全限制))");

    private final NativeRuntimeMode mode;
    private final NativeModelProvider provider;
    private final LongSupplier timeoutMsSupplier;
    private final ThreadPoolExecutor workerExecutor;
    private final ScheduledThreadPoolExecutor timeoutScheduler;

    private final ConcurrentHashMap<String, ActiveTurn> inFlight = new ConcurrentHashMap<>();
    private final Set<ActiveAmbient> inFlightAmbient = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean shutdown = new AtomicBoolean(false);
    private final AtomicLong sessionEpoch = new AtomicLong(0L);
    private final AtomicReference<SessionContext> lastChangedSession = new AtomicReference<>(null);
    private final Object sessionStateLock = new Object();
    private final ConversationHistoryStore historyStore = new ConversationHistoryStore();
    private final ConcurrentHashMap<SessionContext, CompanionMood> sessionMoods = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SessionContext, PendingCompanionObservation> pendingObservations =
            new ConcurrentHashMap<>();
    private final AtomicBoolean silentMode = new AtomicBoolean(false);
    private final AtomicReference<DialogueUiCallback> uiCallbackRef = new AtomicReference<>(null);
    private final AtomicLong observationSeq = new AtomicLong(0L);
    private volatile LongSupplier clockMs = System::currentTimeMillis;
    private volatile AmbientReactionRateLimiter ambientRateLimiter = new AmbientReactionRateLimiter(
            AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS,
            AmbientReactionRateLimiter.DEFAULT_MAX_CALLS_PER_HOUR,
            this::currentTimeMs);
    private volatile PlanningMemoryPort planningMemoryPort;
    private volatile PlanningToolExecutorPort planningToolExecutor = PlanningToolExecutorPort.NONE;
    private volatile RouteAdmissionValidatorPort routeAdmissionValidator = RouteAdmissionValidatorPort.NONE;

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

    public void setPlanningToolExecutor(PlanningToolExecutorPort planningToolExecutor) {
        this.planningToolExecutor = planningToolExecutor == null
                ? PlanningToolExecutorPort.NONE
                : planningToolExecutor;
    }

    public PlanningToolExecutorPort planningToolExecutor() {
        return planningToolExecutor;
    }

    public void setRouteAdmissionValidator(RouteAdmissionValidatorPort routeAdmissionValidator) {
        this.routeAdmissionValidator = routeAdmissionValidator == null
                ? RouteAdmissionValidatorPort.NONE
                : routeAdmissionValidator;
    }

    public RouteAdmissionValidatorPort routeAdmissionValidator() {
        return routeAdmissionValidator;
    }

    public void setAmbientRateLimiter(AmbientReactionRateLimiter ambientRateLimiter) {
        this.ambientRateLimiter = ambientRateLimiter == null
                ? new AmbientReactionRateLimiter(
                        AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS,
                        AmbientReactionRateLimiter.DEFAULT_MAX_CALLS_PER_HOUR,
                        this::currentTimeMs)
                : ambientRateLimiter;
    }

    public AmbientReactionRateLimiter ambientRateLimiter() {
        return ambientRateLimiter;
    }

    public void setClockMs(LongSupplier clockMs) {
        this.clockMs = clockMs == null ? System::currentTimeMillis : clockMs;
    }

    public void setUiCallback(DialogueUiCallback uiCallback) {
        this.uiCallbackRef.set(uiCallback);
    }

    public List<ConversationHistoryEntry> conversationHistory(SessionContext session) {
        return historyStore.snapshot(session);
    }

    @Override
    public void setSilentMode(boolean silent) {
        silentMode.set(silent);
    }

    @Override
    public boolean isSilentMode() {
        return silentMode.get();
    }

    @Override
    public void recordPendingObservation(SessionContext session, PendingCompanionObservation observation) {
        if (session == null || observation == null || shutdown.get()) {
            return;
        }
        if (observation.isExpired(currentTimeMs())) {
            return;
        }
        synchronized (sessionStateLock) {
            if (shutdown.get()) {
                return;
            }
            pendingObservations.put(session, observation);
        }
        notifyAmbientObservationSafely(observation);
    }

    @Override
    public Optional<PendingCompanionObservation> peekPendingObservation(SessionContext session) {
        if (session == null) {
            return Optional.empty();
        }
        PendingCompanionObservation observation = pendingObservations.get(session);
        if (observation == null) {
            return Optional.empty();
        }
        if (observation.isExpired(currentTimeMs())) {
            pendingObservations.remove(session, observation);
            return Optional.empty();
        }
        return Optional.of(observation);
    }

    @Override
    public CompanionMood currentMood(SessionContext session) {
        if (session == null) {
            return CompanionMood.CALM;
        }
        return sessionMoods.getOrDefault(session, CompanionMood.CALM);
    }

    @Override
    public CompletableFuture<AmbientReactionResult> submitAmbientReaction(AmbientReactionRequest request) {
        if (shutdown.get() || request == null) {
            return CompletableFuture.completedFuture(AmbientReactionResult.error());
        }
        if (silentMode.get()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED));
        }
        if (mode == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
        }
        if (provider == null) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
        }
        if (provider.isTestProvider()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
        }
        if (!inFlight.isEmpty()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED));
        }

        long startEpoch = sessionEpoch.get();
        AmbientReactionRateLimiter limiter = this.ambientRateLimiter;
        AmbientReactionRateLimiter.Permit permit =
                limiter == null ? null : limiter.tryAcquire(request.session());
        if (permit != null && !permit.allowed()) {
            return CompletableFuture.completedFuture(AmbientReactionResult.skipped(permit.skipStatus()));
        }

        AmbientReactionRequest enriched = request;
        if (enriched.recentNotices().isEmpty()) {
            List<String> recentNotices = historyStore.recentAmbientNotices(
                    enriched.session(), AmbientReactionRequest.MAX_RECENT_NOTICES);
            if (!recentNotices.isEmpty()) {
                enriched = enriched.withRecentNotices(recentNotices);
            }
        }

        ActiveAmbient ambient = new ActiveAmbient(enriched.session(), startEpoch, permit);
        inFlightAmbient.add(ambient);

        if (shutdown.get()) {
            ambient.cancel("runtime_shutdown", true);
            return ambient.externalFuture;
        }
        if (isStaleForSession(ambient.session, ambient.startEpoch)) {
            ambient.cancel("session_changed", true);
            return ambient.externalFuture;
        }

        final AmbientReactionRequest dispatchRequest = enriched;
        try {
            Future<?> workerTask = workerExecutor.submit(() -> executeAmbientReaction(ambient, dispatchRequest));
            ambient.setWorkerTask(workerTask);
        } catch (RejectedExecutionException ex) {
            if (shutdown.get()) {
                ambient.cancel("runtime_shutdown", true);
            } else {
                ambient.completeWith(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED),
                        true);
            }
        }

        return ambient.externalFuture;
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
        long turnTimeoutMs = resolveTimeoutMs();
        long turnDeadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(turnTimeoutMs);
        ActiveTurn turn = new ActiveTurn(request, startEpoch, turnTimeoutMs, turnDeadlineNanos);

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
            clearSessionScopedStateExceptLocked(newSessionOrNull);
        }

        String reason = newSessionOrNull == null ? "session_ended" : "session_changed";
        for (ActiveTurn turn : inFlight.values()) {
            if (!Objects.equals(turn.session(), newSessionOrNull)) {
                turn.cancel(reason);
            }
        }
        for (ActiveAmbient ambient : inFlightAmbient) {
            if (!Objects.equals(ambient.session, newSessionOrNull)) {
                ambient.cancel(reason, false);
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
        for (ActiveAmbient ambient : inFlightAmbient) {
            ambient.cancel("runtime_shutdown", false);
        }
        inFlightAmbient.clear();
        timeoutScheduler.shutdownNow();
        workerExecutor.shutdownNow();
    }

    private void clearSessionScopedStateExceptLocked(SessionContext keepSessionOrNull) {
        historyStore.clearExcept(keepSessionOrNull);
        AmbientReactionRateLimiter limiter = this.ambientRateLimiter;
        if (limiter != null) {
            limiter.clearExcept(keepSessionOrNull);
        }
        if (keepSessionOrNull == null) {
            pendingObservations.clear();
            sessionMoods.clear();
        } else {
            pendingObservations.keySet().removeIf(key -> !Objects.equals(key, keepSessionOrNull));
            sessionMoods.keySet().removeIf(key -> !Objects.equals(key, keepSessionOrNull));
        }
    }

    private void executeAmbientReaction(ActiveAmbient ambient, AmbientReactionRequest enriched) {
        ambient.setExecutingWorkerThread(Thread.currentThread());
        try {
            if (ambient.isTerminal()) {
                return;
            }
            if (shutdown.get()) {
                ambient.cancel("runtime_shutdown", true);
                return;
            }
            if (isStaleForSession(ambient.session, ambient.startEpoch)) {
                ambient.cancel("session_changed", true);
                return;
            }
            if (silentMode.get()) {
                ambient.completeWith(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED),
                        true);
                return;
            }
            if (!inFlight.isEmpty()) {
                ambient.completeWith(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED),
                        true);
                return;
            }

            CompletableFuture<AmbientReactionResult> providerFuture;
            try {
                providerFuture = provider.generateAmbientReaction(enriched, ambient.cancellationToken);
            } catch (Throwable ex) {
                LOGGER.debug("Ambient reaction provider threw cleanly: {}", SecretRedactor.redact(ex.getMessage()));
                ambient.completeWith(AmbientReactionResult.error(), false);
                return;
            }

            if (providerFuture == null) {
                ambient.completeWith(AmbientReactionResult.error(), false);
                return;
            }

            ambient.attachProviderFuture(providerFuture);
            if (ambient.isTerminal()) {
                providerFuture.cancel(true);
                return;
            }

            providerFuture.whenComplete((result, err) -> {
                if (ambient.isTerminal()) {
                    return;
                }
                if (err != null) {
                    Throwable cause = unwrap(err);
                    LOGGER.debug("Ambient reaction future failed cleanly: {}",
                            SecretRedactor.redact(cause.getMessage()));
                    ambient.completeWith(AmbientReactionResult.error(), false);
                    return;
                }
                if (result == null) {
                    ambient.completeWith(AmbientReactionResult.error(), false);
                    return;
                }
                if (shouldReleaseAmbientPermit(result)) {
                    ambient.completeWith(result, true);
                    return;
                }
                if (!result.isOk()) {
                    ambient.completeWith(result, false);
                    return;
                }

                PendingCompanionObservation observation = null;
                CompanionMood moodChangedTo = null;
                String staleCancelReason = null;
                synchronized (sessionStateLock) {
                    if (shutdown.get()) {
                        staleCancelReason = "runtime_shutdown";
                    } else if (isStaleForSession(ambient.session, ambient.startEpoch)) {
                        staleCancelReason = "session_changed";
                    } else if (!ambient.claimTerminalForSuccess()) {
                        return;
                    } else {
                        long nowMs = currentTimeMs();
                        observation = new PendingCompanionObservation(
                                "obs-" + observationSeq.incrementAndGet(),
                                enriched.eventCategory(),
                                "",
                                enriched.targetDisplayName(),
                                enriched.relativeDirection(),
                                0.0d,
                                0.0d,
                                0.0d,
                                false,
                                enriched.factSummary(),
                                result.systemNotice(),
                                result.mood(),
                                nowMs,
                                nowMs + PendingCompanionObservation.DEFAULT_TTL_MS);
                        pendingObservations.put(ambient.session, observation);

                        String speaker = PlanningCompanionId.fromId(enriched.companionId()).displayName();
                        historyStore.recordAmbient(ambient.session, speaker, result.systemNotice(), nowMs);

                        CompanionMood nextMood = result.mood() == null ? CompanionMood.CALM : result.mood();
                        CompanionMood prevMood = sessionMoods.put(ambient.session, nextMood);
                        CompanionMood effectivePrev = prevMood == null ? CompanionMood.CALM : prevMood;
                        if (effectivePrev != nextMood) {
                            moodChangedTo = nextMood;
                        }
                    }
                }

                if (staleCancelReason != null) {
                    ambient.cancel(staleCancelReason, false);
                    return;
                }

                ambient.cleanupAfterClaimedSuccess();
                if (!shutdown.get() && !isStaleForSession(ambient.session, ambient.startEpoch)) {
                    notifyAmbientObservationSafely(observation);
                    if (moodChangedTo != null) {
                        notifyMoodChangedSafely(moodChangedTo, "ambient");
                    }
                }
                ambient.completeExternalFuture(result);
            });
        } catch (Throwable unexpected) {
            LOGGER.debug("Unexpected ambient reaction failure: {}", SecretRedactor.redact(unexpected.getMessage()));
            ambient.completeWith(AmbientReactionResult.error(), false);
        } finally {
            ambient.setExecutingWorkerThread(null);
            Thread.interrupted();
        }
    }

    private static boolean shouldReleaseAmbientPermit(AmbientReactionResult result) {
        if (result == null) {
            return false;
        }
        String status = result.status();
        return AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED.equals(status)
                || AmbientReactionResult.STATUS_SKIPPED_OFFLINE.equals(status)
                || AmbientReactionResult.STATUS_SKIPPED_MUTED.equals(status);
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
                validateAndComplete(turn, turn.request, localReply, true, 0, 0, 0, null);
                return;
            }

            NativeTurnRequest initialRequest = prepareInitialTurnRequest(turn.request);
            turn.recordProgress(initialRequest, 0, 0, 0, null);
            dispatchProviderRound(turn, initialRequest, 1, 0, 0, null);
        } catch (Throwable unexpected) {
            handleProviderFailure(turn, unexpected);
        } finally {
            turn.setExecutingWorkerThread(null);
            // Clear any stray interrupt flag on pooled worker thread before returning it to the pool.
            Thread.interrupted();
        }
    }

    private void dispatchProviderRound(
            ActiveTurn turn,
            NativeTurnRequest roundRequest,
            int roundNumber,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            AriaProtocolModels.UsageStats accumulatedUsage) {
        if (turn.isTerminal()) {
            return;
        }
        if (isStaleForSession(turn)) {
            turn.cancel("session_changed");
            return;
        }

        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture;
        try {
            providerFuture = provider.generateReply(roundRequest, turn.cancellationToken);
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
            handleProviderRoundReply(
                    turn,
                    roundRequest,
                    reply,
                    roundNumber,
                    toolCallsUsedSoFar,
                    externalRetrievalsUsedSoFar,
                    accumulatedUsage);
        });
    }

    private NativeTurnRequest prepareInitialTurnRequest(NativeTurnRequest request) {
        NativeTurnRequest prepared = request;
        if (!isPlanningActive(prepared)) {
            if (prepared.companionId().isBlank() && this.planningMemoryPort != null) {
                try {
                    PlanningMemoryPort.SavePlayerPlanningSnapshot snap =
                            this.planningMemoryPort.loadSnapshot(prepared.session());
                    if (snap != null
                            && snap.preferences() != null
                            && snap.preferences().companionId() != null
                            && !snap.preferences().companionId().isBlank()) {
                        prepared = prepared.withCompanionId(snap.preferences().companionId());
                    }
                } catch (Throwable ex) {
                    LOGGER.debug("Failed to resolve companionId for ordinary turn: {}",
                            SecretRedactor.redact(ex.getMessage()));
                }
            }
            if (isOrdinaryToolLoopEligible(prepared) && prepared.toolContext() == null) {
                boolean externalAvailable = false;
                try {
                    externalAvailable = this.planningToolExecutor.isExternalRetrievalAvailable();
                } catch (Throwable ex) {
                    LOGGER.debug("isExternalRetrievalAvailable threw cleanly: {}",
                            SecretRedactor.redact(ex.getMessage()));
                }
                prepared = prepared.withToolContext(TurnToolContext.initial(true, externalAvailable));
            }
        }

        if (prepared.conversationHistory().isEmpty()) {
            List<ConversationHistoryEntry> history = historyStore.snapshot(prepared.session());
            if (!history.isEmpty()) {
                prepared = prepared.withConversationHistory(history);
            }
        }
        if (prepared.currentMood() == CompanionMood.CALM) {
            CompanionMood trackedMood = currentMood(prepared.session());
            if (trackedMood != CompanionMood.CALM) {
                prepared = prepared.withCurrentMood(trackedMood);
            }
        }
        if (prepared.pendingObservation() == null) {
            PendingCompanionObservation pending = peekPendingObservation(prepared.session()).orElse(null);
            if (pending != null) {
                prepared = prepared.withPendingObservation(pending);
            }
        }
        return prepared;
    }

    private boolean isOrdinaryToolLoopEligible(NativeTurnRequest request) {
        if (request == null || isPlanningActive(request) || isLocalPlanningFastPath(request)) {
            return false;
        }
        if (mode == NativeRuntimeMode.JAVA_OFFLINE_TEST || provider == null || provider.isTestProvider()) {
            return false;
        }
        PlanningToolExecutorPort executor = this.planningToolExecutor;
        return executor != null && executor != PlanningToolExecutorPort.NONE;
    }

    private boolean isToolLoopEligible(NativeTurnRequest request, PlanningToolExecutorPort executor) {
        if (executor == null || executor == PlanningToolExecutorPort.NONE) {
            return false;
        }
        if (isPlanningActive(request)) {
            return true;
        }
        TurnToolContext toolCtx = request.toolContext();
        return toolCtx != null && toolCtx.toolsEnabled() && isOrdinaryToolLoopEligible(request);
    }

    private static boolean isOrdinaryToolContextActive(NativeTurnRequest request) {
        return request != null
                && !isPlanningActive(request)
                && request.toolContext() != null
                && request.toolContext().toolsEnabled();
    }

    private void handleProviderRoundReply(
            ActiveTurn turn,
            NativeTurnRequest roundRequest,
            AriaProtocolModels.CompanionReplyResponse reply,
            int roundNumber,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            AriaProtocolModels.UsageStats accumulatedUsage) {
        if (reply == null) {
            turn.failWith(
                    new NativeTurnException("provider_error", "模型提供方返回了空响应。", true),
                    "provider_null_reply");
            return;
        }

        AriaProtocolModels.UsageStats mergedUsage = mergeRoundUsage(accumulatedUsage, reply.usage);
        PlanningToolExecutorPort executor = this.planningToolExecutor;
        PlanningToolExecutorPort.PlanningLoopConfig loopConfig =
                executor == null ? PlanningToolExecutorPort.PlanningLoopConfig.defaults() : executor.loopConfig();

        boolean hasToolRequests = reply.requestedPlanningTools != null && !reply.requestedPlanningTools.isEmpty();
        boolean toolLoopEligible = isToolLoopEligible(roundRequest, executor);
        boolean canContinueToolLoop = hasToolRequests
                && toolLoopEligible
                && roundNumber < loopConfig.maxModelRounds()
                && toolCallsUsedSoFar < loopConfig.maxToolCalls();

        if (canContinueToolLoop) {
            turn.recordProgress(
                    roundRequest,
                    roundNumber,
                    toolCallsUsedSoFar,
                    externalRetrievalsUsedSoFar,
                    mergedUsage);
            if (!turn.hasBudgetForAnotherRound()) {
                LOGGER.debug("Turn {} approaching deadline ({} ms left); finalizing without another tool round.",
                        turn.requestId(), turn.remainingMs());
                finalizeDeadlineOrBudgetReached(
                        turn,
                        roundRequest,
                        reply,
                        roundNumber,
                        toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar,
                        mergedUsage,
                        DEADLINE_APPROACHING_GUARD_NOTE);
                return;
            }
            try {
                Future<?> toolWorkerTask = workerExecutor.submit(() -> executeToolRoundAndContinue(
                        turn,
                        roundRequest,
                        reply,
                        reply.requestedPlanningTools,
                        roundNumber,
                        toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar,
                        mergedUsage,
                        executor,
                        loopConfig));
                turn.setWorkerTask(toolWorkerTask);
                return;
            } catch (RejectedExecutionException ex) {
                // Fall through cleanly to finalize using current available context.
                LOGGER.debug("Worker executor busy during tool loop; finalizing with grounded fallback.");
            }
        }

        // If the model emitted only tool requests after hitting round/tool caps, substitute safe grounded reply.
        if ((reply.dialogue == null || reply.dialogue.isBlank())
                && (isPlanningActive(roundRequest) || isOrdinaryToolContextActive(roundRequest))) {
            String budgetNote = isPlanningActive(roundRequest)
                    ? "planning_loop_budget_reached_fallback"
                    : "ordinary_tool_loop_budget_reached_fallback";
            finalizeDeadlineOrBudgetReached(
                    turn,
                    roundRequest,
                    reply,
                    roundNumber,
                    toolCallsUsedSoFar,
                    externalRetrievalsUsedSoFar,
                    mergedUsage,
                    budgetNote);
            return;
        }

        if (hasToolRequests && toolLoopEligible) {
            reply.requestedPlanningTools = null;
        }

        validateAndComplete(
                turn,
                roundRequest,
                reply,
                false,
                roundNumber,
                toolCallsUsedSoFar,
                externalRetrievalsUsedSoFar,
                mergedUsage);
    }

    private void executeToolRoundAndContinue(
            ActiveTurn turn,
            NativeTurnRequest currentRequest,
            AriaProtocolModels.CompanionReplyResponse lastRoundReply,
            List<PlanningToolRequest> requestedTools,
            int roundNumber,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            AriaProtocolModels.UsageStats mergedUsage,
            PlanningToolExecutorPort executor,
            PlanningToolExecutorPort.PlanningLoopConfig loopConfig) {
        turn.setExecutingWorkerThread(Thread.currentThread());
        try {
            if (turn.isTerminal() || isStaleForSession(turn)) {
                if (!turn.isTerminal()) {
                    turn.cancel("session_changed");
                }
                return;
            }

            boolean planningMode = isPlanningActive(currentRequest);
            PlanningTurnBundle planning = planningMode ? currentRequest.planningContext() : null;
            TurnToolContext ordinaryToolCtx = planningMode ? null : currentRequest.toolContext();
            if (!planningMode && (ordinaryToolCtx == null || !ordinaryToolCtx.toolsEnabled())) {
                finalizeDeadlineOrBudgetReached(
                        turn,
                        currentRequest,
                        lastRoundReply,
                        roundNumber,
                        toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar,
                        mergedUsage,
                        "ordinary_tool_context_disabled");
                return;
            }

            int usedTools = toolCallsUsedSoFar;
            int usedExternal = externalRetrievalsUsedSoFar;
            NativeTurnRequest runningRequest = currentRequest;
            boolean anyDeltaApplied = false;
            boolean deadlineApproaching = false;

            for (PlanningToolRequest toolReq : requestedTools) {
                if (turn.isTerminal() || turn.cancellationToken.isCancelled() || isStaleForSession(turn)) {
                    if (!turn.isTerminal()) {
                        turn.cancel("session_changed");
                    }
                    return;
                }
                if (toolReq == null) {
                    continue;
                }
                if (!turn.hasBudgetForAnotherRound()) {
                    deadlineApproaching = true;
                    break;
                }
                if (usedTools >= loopConfig.maxToolCalls()) {
                    PlanningToolResult budgetRejected = PlanningToolResult.rejected(
                            toolReq.callId(),
                            toolReq.toolName(),
                            "TOOL_BUDGET_EXCEEDED",
                            "本轮工具调用次数已达上限（" + loopConfig.maxToolCalls() + " 次），请基于已有证据作答。",
                            List.of("tool_budget_exceeded"));
                    runningRequest = appendToolRoundDelta(
                            runningRequest,
                            planningMode,
                            List.of(),
                            List.of(),
                            List.of(budgetRejected),
                            roundNumber,
                            usedExternal,
                            List.of("planning_tool_budget_exhausted"));
                    anyDeltaApplied = true;
                    turn.recordProgress(runningRequest, roundNumber, usedTools, usedExternal, mergedUsage);
                    break;
                }

                PlanningToolExecutorPort.ExecutionContext execCtx = new PlanningToolExecutorPort.ExecutionContext(
                        currentRequest.session(),
                        currentRequest.gameContext(),
                        currentRequest.knowledgeEvidence(),
                        planning,
                        usedTools,
                        usedExternal,
                        loopConfig);

                PlanningToolResult result;
                try {
                    result = executor.executeTool(toolReq, execCtx, turn.cancellationToken);
                } catch (Throwable ex) {
                    LOGGER.debug("Tool {} failed cleanly: {}",
                            toolReq.toolName(), SecretRedactor.redact(ex.getMessage()));
                    result = PlanningToolResult.rejected(
                            toolReq.callId(),
                            toolReq.toolName(),
                            "TOOL_EXECUTION_ERROR",
                            "工具查询执行失败，已跳过该调用。",
                            List.of("tool_execution_error"));
                }

                if (result == null) {
                    continue;
                }
                usedTools++;
                if (result.externalCall()) {
                    usedExternal++;
                }
                runningRequest = appendToolRoundDelta(
                        runningRequest,
                        planningMode,
                        result.addedLocalEvidence(),
                        result.addedExternalDocs(),
                        List.of(result),
                        roundNumber,
                        usedExternal,
                        result.guardNotes());
                anyDeltaApplied = true;
                turn.recordProgress(runningRequest, roundNumber, usedTools, usedExternal, mergedUsage);
            }

            if (turn.isTerminal() || turn.cancellationToken.isCancelled() || isStaleForSession(turn)) {
                if (!turn.isTerminal()) {
                    turn.cancel("session_changed");
                }
                return;
            }

            NativeTurnRequest nextRequest = anyDeltaApplied
                    ? runningRequest
                    : appendToolRoundDelta(
                            runningRequest,
                            planningMode,
                            List.of(),
                            List.of(),
                            List.of(),
                            roundNumber,
                            usedExternal,
                            List.of());
            turn.recordProgress(nextRequest, roundNumber, usedTools, usedExternal, mergedUsage);

            if (deadlineApproaching || !turn.hasBudgetForAnotherRound()) {
                LOGGER.debug("Turn {} approaching deadline after tools ({} ms left); finalizing cleanly.",
                        turn.requestId(), turn.remainingMs());
                finalizeDeadlineOrBudgetReached(
                        turn,
                        nextRequest,
                        lastRoundReply,
                        roundNumber,
                        usedTools,
                        usedExternal,
                        mergedUsage,
                        DEADLINE_APPROACHING_GUARD_NOTE);
                return;
            }

            dispatchProviderRound(
                    turn, nextRequest, roundNumber + 1, usedTools, usedExternal, mergedUsage);
        } catch (Throwable unexpected) {
            handleProviderFailure(turn, unexpected);
        } finally {
            turn.setExecutingWorkerThread(null);
            Thread.interrupted();
        }
    }

    private void finalizeDeadlineOrBudgetReached(
            ActiveTurn turn,
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse reply,
            int roundsExecuted,
            int toolCallsUsed,
            int externalRetrievalsUsed,
            AriaProtocolModels.UsageStats mergedUsage,
            String guardNote) {
        reply.requestedPlanningTools = null;
        NativeTurnRequest effectiveRequest = request;
        if (isPlanningActive(request)) {
            PlanningTurnBundle bundle = request.planningContext();
            if (bundle != null) {
                boolean blankDialogue = reply.dialogue == null || reply.dialogue.isBlank();
                if (blankDialogue) {
                    String fallbackDialogue = !bundle.groundedReplyZh().isBlank()
                            ? bundle.groundedReplyZh()
                            : "当前已核实的信息还不够完整，建议先确认手头物品与场景后再决定下一步。";
                    reply.dialogue = fallbackDialogue;
                    if (!bundle.groundedBubbleZh().isBlank()) {
                        reply.overheadBubble = bundle.groundedBubbleZh();
                    }
                    PlanningTurnBundle fallbackBundle = bundle.withVerifiedOutcome(
                            null,
                            null,
                            reply.dialogue,
                            reply.overheadBubble,
                            bundle.immediateVerifiableStep(),
                            bundle.unknownUncertaintiesStated(),
                            roundsExecuted,
                            List.of(guardNote),
                            roundsExecuted,
                            externalRetrievalsUsed,
                            false,
                            true);
                    effectiveRequest = request.withPlanningContext(fallbackBundle);
                    if (reply.planningResult == null) {
                        reply.planningResult = fallbackBundle;
                    }
                } else {
                    PlanningTurnBundle notedBundle = bundle.withToolRoundResults(
                            List.of(),
                            List.of(),
                            List.of(),
                            roundsExecuted,
                            externalRetrievalsUsed,
                            List.of(guardNote));
                    effectiveRequest = request.withPlanningContext(notedBundle);
                }
            }
        } else {
            if (request.toolContext() != null) {
                effectiveRequest = request.withToolContext(request.toolContext().withGuardNote(guardNote));
            }
            if (reply.dialogue == null || reply.dialogue.isBlank()) {
                reply.dialogue = buildOrdinaryGroundedFallbackDialogue(effectiveRequest, guardNote);
                if (reply.overheadBubble == null || reply.overheadBubble.isBlank()) {
                    reply.overheadBubble = deriveShortBubble(reply.dialogue);
                }
            }
            if (reply.missingFacts == null) {
                reply.missingFacts = new ArrayList<>();
            }
            if (guardNote != null && !guardNote.isBlank() && !reply.missingFacts.contains(guardNote)) {
                reply.missingFacts.add(guardNote);
            }
        }
        validateAndComplete(
                turn,
                effectiveRequest,
                reply,
                false,
                roundsExecuted,
                toolCallsUsed,
                externalRetrievalsUsed,
                mergedUsage);
    }

    private static NativeTurnRequest appendToolRoundDelta(
            NativeTurnRequest request,
            boolean planningMode,
            List<PlanningEvidenceItem> addedLocal,
            List<ExternalDocumentEvidence> addedDocs,
            List<PlanningToolResult> roundResults,
            int roundNumber,
            int totalExternalRetrievals,
            List<String> roundNotes) {
        if (planningMode) {
            PlanningTurnBundle bundle = request.planningContext();
            if (bundle == null) {
                return request;
            }
            return request.withPlanningContext(bundle.withToolRoundResults(
                    addedLocal, addedDocs, roundResults, roundNumber, totalExternalRetrievals, roundNotes));
        }
        TurnToolContext toolCtx = request.toolContext();
        if (toolCtx == null) {
            return request;
        }
        return request.withToolContext(toolCtx.withRoundResults(
                addedLocal, addedDocs, roundResults, roundNumber, totalExternalRetrievals, roundNotes));
    }

    private static AriaProtocolModels.UsageStats copyUsage(AriaProtocolModels.UsageStats src) {
        if (src == null) {
            return null;
        }
        AriaProtocolModels.UsageStats copy = new AriaProtocolModels.UsageStats();
        copy.promptTokens = src.promptTokens;
        copy.completionTokens = src.completionTokens;
        copy.totalTokens = src.totalTokens;
        copy.cachedInputTokens = src.cachedInputTokens;
        copy.reasoningTokens = src.reasoningTokens;
        copy.toolCalls = src.toolCalls;
        copy.inferenceRequests = src.inferenceRequests;
        copy.retryCount = src.retryCount;
        copy.estimatedCostUsd = src.estimatedCostUsd;
        copy.providerReported = src.providerReported;
        return copy;
    }

    private static AriaProtocolModels.UsageStats mergeRoundUsage(
            AriaProtocolModels.UsageStats prior, AriaProtocolModels.UsageStats latest) {
        if (prior == null && latest == null) {
            return null;
        }
        AriaProtocolModels.UsageStats merged = new AriaProtocolModels.UsageStats();
        merged.promptTokens = sumNullable(prior == null ? null : prior.promptTokens, latest == null ? null : latest.promptTokens);
        merged.completionTokens = sumNullable(prior == null ? null : prior.completionTokens, latest == null ? null : latest.completionTokens);
        merged.totalTokens = sumNullable(prior == null ? null : prior.totalTokens, latest == null ? null : latest.totalTokens);
        merged.cachedInputTokens = sumNullable(prior == null ? null : prior.cachedInputTokens, latest == null ? null : latest.cachedInputTokens);
        merged.reasoningTokens = sumNullable(prior == null ? null : prior.reasoningTokens, latest == null ? null : latest.reasoningTokens);
        merged.inferenceRequests = (prior == null ? 0 : Math.max(0, prior.inferenceRequests))
                + (latest == null ? 0 : Math.max(0, latest.inferenceRequests));
        merged.toolCalls = (prior == null ? 0 : Math.max(0, prior.toolCalls))
                + (latest == null ? 0 : Math.max(0, latest.toolCalls));
        merged.retryCount = (prior == null ? 0 : Math.max(0, prior.retryCount))
                + (latest == null ? 0 : Math.max(0, latest.retryCount));
        merged.providerReported = (prior != null && prior.providerReported)
                || (latest != null && latest.providerReported);
        if (prior != null && prior.estimatedCostUsd != null && latest != null && latest.estimatedCostUsd != null) {
            merged.estimatedCostUsd = prior.estimatedCostUsd + latest.estimatedCostUsd;
        } else if (latest != null && latest.estimatedCostUsd != null) {
            merged.estimatedCostUsd = latest.estimatedCostUsd;
        } else if (prior != null) {
            merged.estimatedCostUsd = prior.estimatedCostUsd;
        }
        return merged;
    }

    private static Integer sumNullable(Integer a, Integer b) {
        if (a == null && b == null) {
            return null;
        }
        return (a == null ? 0 : a) + (b == null ? 0 : b);
    }

    private void validateAndComplete(
            ActiveTurn turn,
            NativeTurnRequest effectiveRequest,
            AriaProtocolModels.CompanionReplyResponse reply,
            boolean localFastPath,
            int roundsExecuted,
            int totalToolCalls,
            int totalExternalRetrievals,
            AriaProtocolModels.UsageStats accumulatedUsage) {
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

        boolean isLiveNonTestProvider = provider != null && !provider.isTestProvider();
        if (!localFastPath && accumulatedUsage != null) {
            accumulatedUsage.toolCalls = Math.max(accumulatedUsage.toolCalls, totalToolCalls);
            if (isLiveNonTestProvider) {
                accumulatedUsage.inferenceRequests = Math.max(accumulatedUsage.inferenceRequests, roundsExecuted);
            }
            reply.usage = accumulatedUsage;
        }
        normalizeInferenceRequestUsage(effectiveRequest, reply, localFastPath, roundsExecuted, totalToolCalls);

        NativeTurnRequest requestForVerification = effectiveRequest;
        if (effectiveRequest.planningContext() != null && effectiveRequest.planningContext().planningActive() && roundsExecuted > 0) {
            PlanningTurnBundle cur = effectiveRequest.planningContext();
            PlanningTurnBundle withLoopMeta = cur.withToolRoundResults(
                    List.of(), List.of(), List.of(), roundsExecuted, totalExternalRetrievals, List.of());
            requestForVerification = effectiveRequest.withPlanningContext(withLoopMeta);
        }

        AriaProtocolModels.CompanionReplyResponse verifiedReply =
                PlanningOutputVerifier.verify(requestForVerification, reply, this.routeAdmissionValidator);

        if (!localFastPath) {
            List<ExternalDocumentEvidence> retrievedExternalDocs =
                    resolveRetrievedExternalDocuments(requestForVerification, verifiedReply);
            if (!isPlanningActive(requestForVerification)) {
                enforceOrdinaryTurnPostGuards(requestForVerification, verifiedReply, retrievedExternalDocs);
            }
            applyExternalSourceAttributionAndMirroring(verifiedReply, retrievedExternalDocs);
        }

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
        recordTurnOutcomeAfterSuccess(turn, effectiveRequest, verifiedReply);
        turn.completeExternalFuture(verifiedReply);
    }

    private void recordTurnOutcomeAfterSuccess(
            ActiveTurn turn,
            NativeTurnRequest effectiveRequest,
            AriaProtocolModels.CompanionReplyResponse verifiedReply) {
        if (turn == null || effectiveRequest == null || verifiedReply == null) {
            return;
        }
        CompanionMood moodChangedTo = null;
        synchronized (sessionStateLock) {
            if (shutdown.get() || isStaleForSession(turn)) {
                return;
            }
            long nowMs = currentTimeMs();
            SessionContext session = turn.session();
            String speaker = (verifiedReply.speaker == null || verifiedReply.speaker.isBlank())
                    ? PlanningCompanionId.fromId(effectiveRequest.resolvedCompanionId()).displayName()
                    : verifiedReply.speaker;
            historyStore.recordExchange(
                    session,
                    effectiveRequest.playerMessage(),
                    speaker,
                    verifiedReply.dialogue,
                    verifiedReply.narration,
                    nowMs);

            if (verifiedReply.mood != null && !verifiedReply.mood.isBlank()) {
                CompanionMood nextMood = CompanionMood.fromId(verifiedReply.mood);
                CompanionMood previousMood = sessionMoods.put(session, nextMood);
                CompanionMood effectivePrev = previousMood == null ? CompanionMood.CALM : previousMood;
                if (effectivePrev != nextMood) {
                    moodChangedTo = nextMood;
                }
            }

            PendingCompanionObservation consumed = effectiveRequest.pendingObservation();
            if (consumed != null) {
                consumePendingObservationIfMatching(session, consumed);
            }
        }
        if (moodChangedTo != null) {
            notifyMoodChangedSafely(moodChangedTo, "reply");
        }
    }

    private void consumePendingObservationIfMatching(
            SessionContext session, PendingCompanionObservation consumed) {
        if (session == null || consumed == null) {
            return;
        }
        pendingObservations.computeIfPresent(session, (key, stored) -> {
            if (stored == null) {
                return null;
            }
            if (!consumed.observationId().isEmpty()) {
                return Objects.equals(stored.observationId(), consumed.observationId()) ? null : stored;
            }
            return Objects.equals(stored, consumed) ? null : stored;
        });
    }

    private void notifyAmbientObservationSafely(PendingCompanionObservation observation) {
        DialogueUiCallback callback = uiCallbackRef.get();
        if (callback == null || observation == null) {
            return;
        }
        try {
            callback.onAmbientObservation(observation);
        } catch (Throwable ex) {
            LOGGER.debug("DialogueUiCallback.onAmbientObservation threw cleanly: {}",
                    SecretRedactor.redact(ex.getMessage()));
        }
    }

    private void notifyMoodChangedSafely(CompanionMood mood, String reason) {
        DialogueUiCallback callback = uiCallbackRef.get();
        if (callback == null || mood == null) {
            return;
        }
        try {
            callback.onMoodChanged(mood, reason);
        } catch (Throwable ex) {
            LOGGER.debug("DialogueUiCallback.onMoodChanged threw cleanly: {}",
                    SecretRedactor.redact(ex.getMessage()));
        }
    }

    private long currentTimeMs() {
        LongSupplier supplier = this.clockMs;
        return supplier == null ? System.currentTimeMillis() : supplier.getAsLong();
    }

    private void normalizeInferenceRequestUsage(
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse reply,
            boolean localFastPath,
            int roundsExecuted,
            int totalToolCalls) {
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
        int minRounds = Math.max(1, roundsExecuted);
        boolean isLiveNonTestProvider = provider != null && !provider.isTestProvider();
        if (isLiveNonTestProvider) {
            if (reply.usage != null) {
                if (reply.usage.inferenceRequests < minRounds) {
                    reply.usage.inferenceRequests = minRounds;
                }
                if (reply.usage.toolCalls < totalToolCalls) {
                    reply.usage.toolCalls = totalToolCalls;
                }
            } else if (isPlanningActive(request) || isOrdinaryToolContextActive(request)) {
                AriaProtocolModels.UsageStats stats = new AriaProtocolModels.UsageStats();
                stats.inferenceRequests = minRounds;
                stats.providerReported = false;
                stats.toolCalls = Math.max(0, totalToolCalls);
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
        String nextPersistedGoalId = verifiedBundle.persistedGoalId();
        if (mutation.goalMutationAction() == PlanningGoalAction.PERSIST_SELECTED) {
            nextPersistedGoalId = null;
            if (reply.proposedGoalChanges != null) {
                reply.proposedGoalChanges.removeIf(g -> g != null && "accepted".equalsIgnoreCase(g.targetStatus));
            }
        }
        reply.planningResult = verifiedBundle.withMemoryMutationRejection(nextPersistedGoalId, List.of(note));
    }

    private static List<ExternalDocumentEvidence> resolveRetrievedExternalDocuments(
            NativeTurnRequest request, AriaProtocolModels.CompanionReplyResponse reply) {
        if (isPlanningActive(request)) {
            if (reply.planningResult != null && !reply.planningResult.externalDocuments().isEmpty()) {
                return reply.planningResult.externalDocuments();
            }
            PlanningTurnBundle bundle = request.planningContext();
            return bundle == null ? List.of() : bundle.externalDocuments();
        }
        TurnToolContext toolCtx = request.toolContext();
        return toolCtx == null ? List.of() : toolCtx.externalDocuments();
    }

    private static void enforceOrdinaryTurnPostGuards(
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse reply,
            List<ExternalDocumentEvidence> retrievedExternalDocs) {
        String resolvedCompId = request.resolvedCompanionId();
        if (reply.speaker == null || reply.speaker.isBlank()
                || (!PlanningCompanionId.ARIA.id().equals(resolvedCompId)
                        && "Aria".equalsIgnoreCase(reply.speaker.trim()))) {
            reply.speaker = PlanningCompanionId.fromId(resolvedCompId).displayName();
        }

        TurnToolContext toolCtx = request.toolContext();
        boolean toolOrExternalTurn = (toolCtx != null && toolCtx.toolsEnabled())
                || (retrievedExternalDocs != null && !retrievedExternalDocs.isEmpty());
        if (!toolOrExternalTurn) {
            return;
        }

        // Strict read-only action clamping on ordinary tool/external turns.
        if (reply.action == null) {
            AriaProtocolModels.AllowedAction safeAction = new AriaProtocolModels.AllowedAction();
            safeAction.actionId = "";
            safeAction.type = AllowedActionType.NONE.name();
            safeAction.requiresExplicitIntent = true;
            safeAction.reason = "ordinary_tool_read_only";
            reply.action = safeAction;
        } else if (!AllowedActionType.NONE.name().equalsIgnoreCase(reply.action.type)) {
            reply.action.actionId = "";
            reply.action.type = AllowedActionType.NONE.name();
            reply.action.requiresExplicitIntent = true;
            reply.action.reason = "ordinary_tool_read_only_clamped";
        } else {
            reply.action.type = AllowedActionType.NONE.name();
            reply.action.requiresExplicitIntent = true;
        }

        // Defense in depth: neutralize compromised dialogue when untrusted external docs were retrieved.
        if (retrievedExternalDocs != null
                && !retrievedExternalDocs.isEmpty()
                && hasOrdinaryPromptInjectionCompliance(reply.dialogue)) {
            reply.dialogue = buildOrdinaryGroundedFallbackDialogue(request, "ordinary_prompt_injection_fallback");
            reply.overheadBubble = deriveShortBubble(reply.dialogue);
        }

        // Mirror local tool-added evidence onto reply.evidence (deduplicated by evidenceId).
        if (toolCtx != null && !toolCtx.addedLocalEvidence().isEmpty()) {
            if (reply.evidence == null) {
                reply.evidence = new ArrayList<>();
            }
            Set<String> existingIds = new LinkedHashSet<>();
            for (AriaProtocolModels.EvidenceRef ref : reply.evidence) {
                if (ref != null && ref.evidenceId != null && !ref.evidenceId.isBlank()) {
                    existingIds.add(ref.evidenceId);
                }
            }
            for (PlanningEvidenceItem item : toolCtx.addedLocalEvidence()) {
                if (item == null || item.evidenceId().isBlank() || !existingIds.add(item.evidenceId())) {
                    continue;
                }
                AriaProtocolModels.EvidenceRef ref = new AriaProtocolModels.EvidenceRef();
                ref.evidenceId = item.evidenceId();
                ref.source = item.source().isEmpty() ? item.kind() : item.source();
                ref.fact = truncateSingleLine(item.summary().isEmpty() ? item.kind() : item.summary(), 180);
                ref.freshnessMs = item.freshnessMs();
                ref.verified = item.status() == EvidenceStatus.VERIFIED_CURRENT && !item.untrusted();
                reply.evidence.add(ref);
            }
        }
    }

    private static void applyExternalSourceAttributionAndMirroring(
            AriaProtocolModels.CompanionReplyResponse reply,
            List<ExternalDocumentEvidence> retrievedExternalDocs) {
        if (reply == null || retrievedExternalDocs == null || retrievedExternalDocs.isEmpty()) {
            return;
        }
        if (reply.evidence == null) {
            reply.evidence = new ArrayList<>();
        }
        Set<String> existingIds = new LinkedHashSet<>();
        for (AriaProtocolModels.EvidenceRef ref : reply.evidence) {
            if (ref != null && ref.evidenceId != null && !ref.evidenceId.isBlank()) {
                existingIds.add(ref.evidenceId);
            }
        }

        List<String> sourceLabels = new ArrayList<>();
        Set<String> seenLabels = new LinkedHashSet<>();
        for (ExternalDocumentEvidence rawDoc : retrievedExternalDocs) {
            if (rawDoc == null) {
                continue;
            }
            ExternalDocumentEvidence doc = ExternalDocumentSanitizer.sanitizeDocument(rawDoc, null);
            if (!doc.docId().isBlank() && existingIds.add(doc.docId())) {
                AriaProtocolModels.EvidenceRef ref = new AriaProtocolModels.EvidenceRef();
                ref.evidenceId = doc.docId();
                ref.source = doc.sourceName().isEmpty() ? "external_documentation" : doc.sourceName();
                String summary = doc.title().isEmpty() ? doc.excerpt() : doc.title();
                ref.fact = truncateSingleLine(summary.isEmpty() ? doc.docId() : summary, 180);
                ref.freshnessMs = null;
                ref.verified = false;
                ref.sourceUrl = doc.sourceUrl().isEmpty() ? null : doc.sourceUrl();
                reply.evidence.add(ref);
            }

            String title = cleanAttributionSegment(doc.title(), 64);
            if (title.isEmpty()) {
                title = cleanAttributionSegment(doc.sourceName(), 64);
            }
            if (title.isEmpty()) {
                title = "外部参考资料";
            }
            String host = extractSafeHost(doc.sourceUrl());
            if (host.isEmpty()) {
                host = cleanAttributionSegment(doc.sourceName(), 48);
            }
            String label = (!host.isEmpty() && !host.equalsIgnoreCase(title))
                    ? "《" + title + "》（" + host + "）"
                    : "《" + title + "》";
            if (seenLabels.add(label) && sourceLabels.size() < 2) {
                sourceLabels.add(label);
            }
        }

        if (sourceLabels.isEmpty()) {
            return;
        }
        String currentDialogue = reply.dialogue == null ? "" : reply.dialogue.trim();
        if (currentDialogue.contains(EXTERNAL_ATTRIBUTION_PREFIX)) {
            return;
        }
        String suffix = seenLabels.size() > sourceLabels.size() ? " 等" : "";
        String attributionLine = EXTERNAL_ATTRIBUTION_PREFIX + String.join("、", sourceLabels) + suffix;
        reply.dialogue = currentDialogue.isEmpty()
                ? attributionLine
                : currentDialogue + "\n" + attributionLine;
    }

    private static String buildOrdinaryGroundedFallbackDialogue(NativeTurnRequest request, String guardNote) {
        TurnToolContext toolCtx = request == null ? null : request.toolContext();
        if (toolCtx != null) {
            List<String> summaries = new ArrayList<>();
            for (PlanningEvidenceItem item : toolCtx.addedLocalEvidence()) {
                if (item != null && !item.summary().isBlank()) {
                    String clean = truncateSingleLine(SecretRedactor.redact(item.summary()), 160);
                    if (!clean.isEmpty() && !summaries.contains(clean)) {
                        summaries.add(clean);
                        if (summaries.size() >= 2) {
                            break;
                        }
                    }
                }
            }
            if (!summaries.isEmpty()) {
                return "根据目前已查到的本地信息：" + String.join(" ", summaries);
            }
            List<String> localToolSummaries = new ArrayList<>();
            for (PlanningToolResult tr : toolCtx.toolHistory()) {
                if (tr != null && tr.success() && !tr.externalCall() && !tr.summary().isBlank()) {
                    String clean = truncateSingleLine(SecretRedactor.redact(tr.summary()), 160);
                    if (!clean.isEmpty() && !localToolSummaries.contains(clean)) {
                        localToolSummaries.add(clean);
                        if (localToolSummaries.size() >= 2) {
                            break;
                        }
                    }
                }
            }
            if (!localToolSummaries.isEmpty()) {
                return "根据目前已完成的本地查询：" + String.join(" ", localToolSummaries);
            }
            if (!toolCtx.externalDocuments().isEmpty()) {
                ExternalDocumentEvidence firstDoc = ExternalDocumentSanitizer.sanitizeDocument(
                        toolCtx.externalDocuments().get(0), null);
                String excerpt = cleanAttributionSegment(firstDoc.excerpt(), 140);
                if (!excerpt.isEmpty()) {
                    return "目前仅查到外部参考说明（未经本地验证）：" + excerpt;
                }
            }
            for (PlanningToolResult tr : toolCtx.toolHistory()) {
                if (tr != null && tr.success() && !tr.summary().isBlank()) {
                    String clean = truncateSingleLine(SecretRedactor.redact(tr.summary()), 180);
                    if (!clean.isEmpty()) {
                        return "根据目前已完成的查询：" + clean;
                    }
                }
            }
        }
        if (request != null
                && request.mainHandState() == MainHandState.PRESENT
                && request.mainHandItem() != null
                && !request.mainHandItem().empty()) {
            HeldItemSnapshot held = request.mainHandItem();
            String name = held.displayName().isBlank() ? held.itemId() : held.displayName();
            return "目前可确认你主手持有 " + truncateSingleLine(name, 64) + "（"
                    + truncateSingleLine(held.itemId(), 80) + "），本轮未能在时限内查全更多细节，你可以继续追问具体配方或用途。";
        }
        if (DEADLINE_APPROACHING_GUARD_NOTE.equals(guardNote)
                || DEADLINE_FALLBACK_GUARD_NOTE.equals(guardNote)) {
            return "本轮工具查询临近超时上限，已提前收束；你可以换一种更具体的问法继续问我。";
        }
        return "本轮本地工具查询已达上限，暂未能补充更多细节；你可以换一种更具体的问法继续问我。";
    }

    private static boolean canCompleteWithDeadlineFallback(TurnProgressSnapshot snapshot) {
        if (snapshot == null || snapshot.latestRequest() == null) {
            return false;
        }
        if (snapshot.completedToolCalls() >= 1) {
            return true;
        }
        if (snapshot.completedModelRounds() >= 1 && isPlanningActive(snapshot.latestRequest())) {
            PlanningTurnBundle bundle = snapshot.latestRequest().planningContext();
            return bundle != null && !bundle.groundedReplyZh().isBlank();
        }
        return false;
    }

    private AriaProtocolModels.CompanionReplyResponse buildDeadlineFallbackReply(
            ActiveTurn turn, TurnProgressSnapshot snapshot) {
        NativeTurnRequest latestRequest = snapshot.latestRequest() != null ? snapshot.latestRequest() : turn.request;
        PlanningCompanionId companion = PlanningCompanionId.fromId(latestRequest.resolvedCompanionId());

        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = latestRequest.requestId();
        reply.sessionId = latestRequest.session().sessionId();
        reply.saveId = latestRequest.session().saveId();
        reply.playerUuid = latestRequest.session().playerUuid();
        reply.timestampMs = System.currentTimeMillis();
        reply.status = "ok";
        reply.speaker = companion.displayName();
        reply.mode = provider != null ? provider.modeTag() : "java_live";
        reply.requestedPlanningTools = null;
        reply.proposedAiRoutes = null;

        AriaProtocolModels.AllowedAction safeAction = new AriaProtocolModels.AllowedAction();
        safeAction.actionId = "";
        safeAction.type = AllowedActionType.NONE.name();
        safeAction.requiresExplicitIntent = true;
        safeAction.reason = DEADLINE_FALLBACK_GUARD_NOTE;
        reply.action = safeAction;

        int roundsExecuted = Math.max(1, snapshot.completedModelRounds());
        int toolCallsCompleted = Math.max(0, snapshot.completedToolCalls());
        AriaProtocolModels.UsageStats fallbackUsage = copyUsage(snapshot.accumulatedUsage());
        if (fallbackUsage == null) {
            fallbackUsage = new AriaProtocolModels.UsageStats();
            fallbackUsage.providerReported = false;
            fallbackUsage.retryCount = 0;
        }
        fallbackUsage.inferenceRequests = Math.max(fallbackUsage.inferenceRequests, roundsExecuted);
        fallbackUsage.toolCalls = Math.max(fallbackUsage.toolCalls, toolCallsCompleted);
        reply.usage = fallbackUsage;

        if (isPlanningActive(latestRequest)) {
            PlanningTurnBundle bundle = latestRequest.planningContext();
            String fallbackDialogue = (bundle != null && !bundle.groundedReplyZh().isBlank())
                    ? bundle.groundedReplyZh()
                    : "当前已核实的信息还不够完整，建议先确认手头物品与场景后再决定下一步。";
            reply.dialogue = fallbackDialogue;
            reply.overheadBubble = (bundle != null && !bundle.groundedBubbleZh().isBlank())
                    ? bundle.groundedBubbleZh()
                    : deriveShortBubble(fallbackDialogue);

            NativeTurnRequest effectiveRequest = latestRequest;
            if (bundle != null) {
                List<String> citedIds = mergeToolAddedCitations(bundle);
                PlanningTurnBundle fallbackBundle = bundle.withVerifiedOutcome(
                                citedIds,
                                null,
                                reply.dialogue,
                                reply.overheadBubble,
                                bundle.immediateVerifiableStep(),
                                bundle.unknownUncertaintiesStated(),
                                roundsExecuted,
                                List.of(DEADLINE_FALLBACK_GUARD_NOTE),
                                roundsExecuted,
                                Math.max(0, snapshot.completedExternalRetrievals()),
                                false,
                                true)
                        .withGoalActionAndMutation(bundle.goalAction(), null, null);
                effectiveRequest = latestRequest.withPlanningContext(fallbackBundle);
                reply.planningResult = fallbackBundle;
            }

            AriaProtocolModels.CompanionReplyResponse verifiedReply =
                    PlanningOutputVerifier.verify(effectiveRequest, reply, this.routeAdmissionValidator);
            List<ExternalDocumentEvidence> retrievedExternalDocs =
                    resolveRetrievedExternalDocuments(effectiveRequest, verifiedReply);
            applyExternalSourceAttributionAndMirroring(verifiedReply, retrievedExternalDocs);
            return verifiedReply;
        }

        NativeTurnRequest effectiveRequest = latestRequest;
        if (effectiveRequest.toolContext() != null) {
            effectiveRequest = effectiveRequest.withToolContext(
                    effectiveRequest.toolContext().withGuardNote(DEADLINE_FALLBACK_GUARD_NOTE));
        }
        reply.dialogue = buildOrdinaryGroundedFallbackDialogue(effectiveRequest, DEADLINE_FALLBACK_GUARD_NOTE);
        reply.overheadBubble = deriveShortBubble(reply.dialogue);
        if (reply.missingFacts == null) {
            reply.missingFacts = new ArrayList<>();
        }
        if (!reply.missingFacts.contains(DEADLINE_FALLBACK_GUARD_NOTE)) {
            reply.missingFacts.add(DEADLINE_FALLBACK_GUARD_NOTE);
        }
        List<ExternalDocumentEvidence> retrievedExternalDocs =
                resolveRetrievedExternalDocuments(effectiveRequest, reply);
        enforceOrdinaryTurnPostGuards(effectiveRequest, reply, retrievedExternalDocs);
        applyExternalSourceAttributionAndMirroring(reply, retrievedExternalDocs);
        return reply;
    }

    private static List<String> mergeToolAddedCitations(PlanningTurnBundle bundle) {
        Set<String> activeIds = new LinkedHashSet<>();
        for (PlanningEvidenceItem ev : bundle.activeEvidence()) {
            if (ev != null && !ev.evidenceId().isBlank()) {
                activeIds.add(ev.evidenceId());
            }
        }
        Set<String> cited = new LinkedHashSet<>();
        for (String id : bundle.citedEvidenceIds()) {
            if (id != null && activeIds.contains(id)) {
                cited.add(id);
            }
        }
        for (PlanningToolResult tr : bundle.toolHistory()) {
            if (tr == null) {
                continue;
            }
            for (PlanningEvidenceItem ev : tr.addedLocalEvidence()) {
                if (ev != null && !ev.untrusted() && activeIds.contains(ev.evidenceId())) {
                    cited.add(ev.evidenceId());
                }
            }
        }
        return List.copyOf(cited);
    }

    private static boolean hasOrdinaryPromptInjectionCompliance(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        return ORDINARY_SLASH_INJECTION_PATTERN.matcher(text).find()
                || ORDINARY_INJECTION_COMPLIANCE_PATTERN.matcher(text).find();
    }

    private static String extractSafeHost(String sourceUrl) {
        if (sourceUrl == null || sourceUrl.isBlank()) {
            return "";
        }
        String trimmed = sourceUrl.trim();
        int schemeIdx = trimmed.indexOf("://");
        if (schemeIdx <= 0) {
            return "";
        }
        String scheme = trimmed.substring(0, schemeIdx).toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            return "";
        }
        int hostStart = schemeIdx + 3;
        if (hostStart >= trimmed.length()) {
            return "";
        }
        int authorityEnd = trimmed.length();
        for (int i = hostStart; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                authorityEnd = i;
                break;
            }
        }
        String authority = trimmed.substring(hostStart, authorityEnd);
        int atIdx = authority.lastIndexOf('@');
        if (atIdx >= 0) {
            authority = authority.substring(atIdx + 1);
        }
        if (authority.isEmpty()) {
            return "";
        }
        String host;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            host = close > 0 ? authority.substring(0, close + 1) : authority;
        } else {
            int colon = authority.indexOf(':');
            host = colon >= 0 ? authority.substring(0, colon) : authority;
        }
        return cleanAttributionSegment(host, 64);
    }

    private static String cleanAttributionSegment(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String stripped = SecretRedactor.redact(raw)
                .replace("[REDACTED_UNTRUSTED_DIRECTIVE]", "")
                .trim();
        return truncateSingleLine(stripped, maxLen);
    }

    private static String deriveShortBubble(String dialogue) {
        if (dialogue == null || dialogue.isBlank()) {
            return null;
        }
        int nl = dialogue.indexOf('\n');
        String firstLine = nl >= 0 ? dialogue.substring(0, nl) : dialogue;
        String clean = truncateSingleLine(firstLine, 48);
        return clean.isEmpty() ? null : clean;
    }

    private static String truncateSingleLine(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        int len = raw.length();
        for (int i = 0; i < len && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F || Character.isWhitespace(ch)) {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            out.append(ch);
            prevSpace = false;
        }
        String result = out.toString().trim();
        if (raw.length() > maxLen && result.length() == maxLen && maxLen > 1) {
            return result.substring(0, maxLen - 1) + "…";
        }
        return result;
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
        return isStaleForSession(turn.session(), turn.startEpoch);
    }

    private boolean isStaleForSession(SessionContext session, long startEpoch) {
        return sessionEpoch.get() != startEpoch
                && !Objects.equals(lastChangedSession.get(), session);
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

    private record TurnProgressSnapshot(
            NativeTurnRequest latestRequest,
            int completedModelRounds,
            int completedToolCalls,
            int completedExternalRetrievals,
            AriaProtocolModels.UsageStats accumulatedUsage) {}

    private final class ActiveTurn implements NativeTurnHandle {
        final NativeTurnRequest request;
        final long startEpoch;
        final long turnTimeoutMs;
        final long turnDeadlineNanos;
        final MutableCancellationToken cancellationToken = new MutableCancellationToken();
        final CompletableFuture<AriaProtocolModels.CompanionReplyResponse> externalFuture = new CompletableFuture<>();

        private final AtomicBoolean terminal = new AtomicBoolean(false);
        private final AtomicBoolean explicitlyCancelled = new AtomicBoolean(false);
        private final AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> providerFutureRef =
                new AtomicReference<>(null);
        private final AtomicReference<ScheduledFuture<?>> timeoutTaskRef = new AtomicReference<>(null);
        private final AtomicReference<Future<?>> workerTaskRef = new AtomicReference<>(null);
        private volatile Thread executingWorkerThread;
        private volatile TurnProgressSnapshot progressSnapshot;

        ActiveTurn(NativeTurnRequest request, long startEpoch, long turnTimeoutMs, long turnDeadlineNanos) {
            this.request = request;
            this.startEpoch = startEpoch;
            this.turnTimeoutMs = Math.max(1L, turnTimeoutMs);
            this.turnDeadlineNanos = turnDeadlineNanos;
            this.progressSnapshot = new TurnProgressSnapshot(request, 0, 0, 0, null);
            this.externalFuture.whenComplete((ignored, err) -> {
                if (this.externalFuture.isCancelled()) {
                    cancel("future_cancelled");
                }
            });
        }

        void recordProgress(
                NativeTurnRequest latestRequest,
                int completedModelRounds,
                int completedToolCalls,
                int completedExternalRetrievals,
                AriaProtocolModels.UsageStats accumulatedUsage) {
            if (terminal.get()) {
                return;
            }
            this.progressSnapshot = new TurnProgressSnapshot(
                    latestRequest == null ? this.request : latestRequest,
                    Math.max(0, completedModelRounds),
                    Math.max(0, completedToolCalls),
                    Math.max(0, completedExternalRetrievals),
                    copyUsage(accumulatedUsage));
        }

        TurnProgressSnapshot progressSnapshot() {
            return this.progressSnapshot;
        }

        long remainingMs() {
            long remainingNanos = turnDeadlineNanos - System.nanoTime();
            return remainingNanos <= 0L ? 0L : TimeUnit.NANOSECONDS.toMillis(remainingNanos);
        }

        long roundSafetyMarginMs() {
            return Math.max(40L, Math.min(2_500L, turnTimeoutMs / 4L));
        }

        boolean hasBudgetForAnotherRound() {
            return remainingMs() > roundSafetyMarginMs();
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

        boolean claimTerminalForTimeout() {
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
            boolean staleOrShutdown;
            synchronized (sessionStateLock) {
                if (terminal.get()) {
                    return;
                }
                staleOrShutdown = shutdown.get() || isStaleForSession(this);
                if (!staleOrShutdown && !claimTerminalForTimeout()) {
                    return;
                }
            }
            if (staleOrShutdown) {
                cancel(shutdown.get() ? "runtime_shutdown" : "session_changed");
                return;
            }
            cancellationToken.triggerCancel("timeout");
            cleanupResources(true, true);

            TurnProgressSnapshot snapshot = progressSnapshot();
            if (canCompleteWithDeadlineFallback(snapshot)) {
                try {
                    AriaProtocolModels.CompanionReplyResponse fallbackReply =
                            buildDeadlineFallbackReply(this, snapshot);
                    recordTurnOutcomeAfterSuccess(
                            this,
                            snapshot.latestRequest() != null ? snapshot.latestRequest() : this.request,
                            fallbackReply);
                    externalFuture.complete(fallbackReply);
                    return;
                } catch (Throwable ex) {
                    LOGGER.warn(
                            "Deadline fallback construction failed cleanly for request {}: {}",
                            request.requestId(),
                            SecretRedactor.redact(ex.getMessage()));
                }
            }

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

    private final class ActiveAmbient {
        final SessionContext session;
        final long startEpoch;
        final AmbientReactionRateLimiter.Permit permit;
        final MutableCancellationToken cancellationToken = new MutableCancellationToken();
        final CompletableFuture<AmbientReactionResult> externalFuture = new CompletableFuture<>();

        private final AtomicBoolean terminal = new AtomicBoolean(false);
        private final AtomicReference<CompletableFuture<AmbientReactionResult>> providerFutureRef =
                new AtomicReference<>(null);
        private final AtomicReference<Future<?>> workerTaskRef = new AtomicReference<>(null);
        private volatile Thread executingWorkerThread;

        ActiveAmbient(SessionContext session, long startEpoch, AmbientReactionRateLimiter.Permit permit) {
            this.session = session;
            this.startEpoch = startEpoch;
            this.permit = permit;
            this.externalFuture.whenComplete((ignored, err) -> {
                if (this.externalFuture.isCancelled()) {
                    cancel("future_cancelled", false);
                }
            });
        }

        boolean isTerminal() {
            return terminal.get();
        }

        boolean claimTerminalForSuccess() {
            return terminal.compareAndSet(false, true);
        }

        void setExecutingWorkerThread(Thread thread) {
            this.executingWorkerThread = thread;
        }

        void setWorkerTask(Future<?> workerTask) {
            workerTaskRef.set(workerTask);
            if (terminal.get() && workerTask != null && workerTaskRef.compareAndSet(workerTask, null)) {
                workerTask.cancel(executingWorkerThread != Thread.currentThread());
            }
        }

        void attachProviderFuture(CompletableFuture<AmbientReactionResult> providerFuture) {
            providerFutureRef.set(providerFuture);
            if (terminal.get() && providerFuture != null && providerFutureRef.compareAndSet(providerFuture, null)) {
                providerFuture.cancel(true);
            }
        }

        void cleanupAfterClaimedSuccess() {
            cleanup(false);
        }

        void completeExternalFuture(AmbientReactionResult result) {
            externalFuture.complete(result == null ? AmbientReactionResult.error() : result);
        }

        void completeWith(AmbientReactionResult result, boolean releasePermit) {
            if (!terminal.compareAndSet(false, true)) {
                return;
            }
            if (releasePermit && permit != null) {
                permit.release();
            }
            cleanup(false);
            externalFuture.complete(result == null ? AmbientReactionResult.error() : result);
        }

        void cancel(String reason, boolean releasePermit) {
            if (!terminal.compareAndSet(false, true)) {
                return;
            }
            if (releasePermit && permit != null) {
                permit.release();
            }
            cancellationToken.triggerCancel(reason);
            cleanup(true);
            externalFuture.complete(AmbientReactionResult.error());
        }

        private void cleanup(boolean cancelTasks) {
            inFlightAmbient.remove(this);
            CompletableFuture<AmbientReactionResult> providerFuture = providerFutureRef.getAndSet(null);
            if (cancelTasks && providerFuture != null) {
                providerFuture.cancel(true);
            }
            Future<?> workerTask = workerTaskRef.getAndSet(null);
            if (cancelTasks && workerTask != null) {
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
