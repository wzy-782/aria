package com.aria.companion.runtime;

import com.aria.companion.AriaConfig;
import com.aria.companion.external.RouteBExternalKnowledgeService;
import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.protocol.TurnPlanningProvider;
import com.aria.companion.protocol.TurnTracePort;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.tools.NearbySubjectResolver;
import com.aria.companion.providers.CloudReplyParser;
import com.aria.companion.providers.OfflineTestModelProvider;
import com.aria.companion.providers.SecretRedactor;
import com.aria.companion.runtime.ConversationHistoryStore.SessionCompanionKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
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
import java.util.function.Supplier;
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
    private static final long MAX_AMBIENT_TIMEOUT_MS = 20_000L;
    private static final int MAX_RECENT_TURN_UNDOS = 16;
    private static final String ORDINARY_BUDGET_FALLBACK_GUARD_NOTE = "ordinary_tool_loop_budget_reached_fallback";
    private static final String PLANNING_BUDGET_FALLBACK_GUARD_NOTE = "planning_loop_budget_reached_fallback";
    private static final String LENGTH_RECOVERY_GUARD_NOTE = "finish_reason_length_recovery";
    private static final String LENGTH_FALLBACK_GUARD_NOTE = "finish_reason_length_fallback";
    private static final String DANGLING_PROMISE_NUDGED_NOTE = "dangling_promise_nudged";
    private static final String DANGLING_PROMISE_REPLACED_NOTE = "dangling_promise_replaced";
    private static final String LENGTH_RECOVERY_HINT =
            "上一次输出因达到长度上限被截断。请直接用简明自然的纯文本回答，不要输出复杂 JSON 或重复推理，控制在几段以内。";
    private static final String DANGLING_PROMISE_NUDGE_HINT =
            "你刚才说要去查/核对，但没有实际调用工具。请现在立即调用对应工具查询；如果不需要或没有可用工具，请直接根据已有信息和可靠通用知识作答（注明未本地核实的部分），不要再说“我去查一下”。";
    private static final String TOOL_BUDGET_SYNTHESIS_HINT =
            "本轮工具调用次数已达上限，工具已关闭。请立即基于已有结果和你的可靠知识直接给出完整回答，不要再请求工具或说“我去查一下/我再核对”。";
    private static final String STATUS_SYNTHESIZING = "正在整理回答…";
    private static final String ORDINARY_PROMPT_INJECTION_FALLBACK_NOTE = "ordinary_prompt_injection_fallback";
    private static final String ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE = "ordinary_dialogue_guard_fallback";
    private static final String ORDINARY_TOOL_CLAMPED_REASON = "ordinary_tool_read_only_clamped";
    private static final String PLANNING_DIALOGUE_FALLBACK_PREFIX = "dialogue_fallback:";
    private static final String PLANNING_ALL_ROUTES_REJECTED_NOTE = "all_ai_routes_rejected_fallback_deterministic";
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
    private static final Pattern DANGLING_PROMISE_ZH = Pattern.compile(
            "(?<![你他她它别不未没要让叫])(?:"
                    + "我(?:先|去|再|来|现在|马上|这就|正在|在|帮[你您]){0,2}(?:去)?(?:查一下|查一查|查查|核对一下|确认一下资料|翻一下资料|看看资料再|查完再)"
                    + "|我(?:先|去|再|来|现在|马上|这就|正在|在|帮[你您]){1,2}(?:去)?(?:查(?![了过到完清明好出不也])|核对(?![了过到完清明好出不也]))"
                    + "|等我查完|等我核对完|稍等我查)");
    private static final Pattern DANGLING_PROMISE_EN = Pattern.compile(
            "(?i)\\b(?:(?:i['’]?ll|i\\s+will|let\\s+me)\\s+(?:(?:quickly|just)\\s+)?(?:go\\s+)?(?:check|inspect|look\\s+(?:into|up|at|that\\s+up)|verify|search)"
                    + "|i['’]?m\\s+(?:(?:quickly|just)\\s+)?(?:checking|inspecting|looking\\s+(?:into|up)|verifying|searching))\\b");
    private static final Pattern PROMISE_SENTENCE_SPLIT =
            Pattern.compile("(?<=[。！？!?\\n])(?![。！？!?])|(?<=\\.(?=\\s|$))");
    private static final Pattern CONDITIONAL_OFFER_PREFIX_ZH = Pattern.compile(
            "如果|要是|若[你您]|假如|只要|告诉我|发给我|跟我说|说一声|想看的话|需要的话|有需要|的话[，,]|随时");
    private static final Pattern CONDITIONAL_OFFER_SUFFIX_ZH = Pattern.compile(
            "如果[你您]|要是[你您]|需要的话|想看的话|随时告诉我");
    private static final Pattern CONDITIONAL_OFFER_PREFIX_EN = Pattern.compile(
            "(?i)\\b(?:(?:if|once|whenever|when)\\s+you|tell\\s+me|let\\s+me\\s+know|give\\s+me|share|send\\s+me|show\\s+me|name\\s+the|just\\s+ask|say\\s+the\\s+word)\\b");
    private static final Pattern CONDITIONAL_OFFER_SUFFIX_EN = Pattern.compile(
            "(?i)(?:,\\s*|\\S\\s+)if\\s+you(?:['’]d)?\\s+(?:want|like|need|prefer|tell\\s+me|give\\s+me|share|ask)\\b");
    private static final Pattern STUB_STRIP_PATTERN = Pattern.compile("[#\\p{Punct}\\p{IsPunctuation}\\s]+");

    private final NativeRuntimeMode mode;
    private final NativeModelProvider provider;
    private final LongSupplier timeoutMsSupplier;
    private final ThreadPoolExecutor workerExecutor;
    private final ScheduledThreadPoolExecutor timeoutScheduler;

    private final ConcurrentHashMap<String, ActiveTurn> inFlight = new ConcurrentHashMap<>();
    private final Set<ActiveAmbient> inFlightAmbient = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean shutdown = new AtomicBoolean(false);
    private final AtomicLong sessionEpoch = new AtomicLong(0L);
    private final AtomicLong sessionSwitchEpoch = new AtomicLong(0L);
    private final AtomicReference<SessionContext> lastChangedSession = new AtomicReference<>(null);
    private final Object sessionStateLock = new Object();
    private final ConversationHistoryStore historyStore = new ConversationHistoryStore();
    private final TurnTraceRecorder turnTraceRecorder;
    private final ConcurrentHashMap<SessionCompanionKey, CompanionMood> sessionMoods = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SessionCompanionKey, Long> sessionMoodRevisions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SessionCompanionKey, PendingCompanionObservation> pendingObservations =
            new ConcurrentHashMap<>();
    private final LinkedHashMap<TurnUndoKey, TurnUndoSnapshot> recentTurnUndos =
            new LinkedHashMap<>(MAX_RECENT_TURN_UNDOS + 1, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<TurnUndoKey, TurnUndoSnapshot> eldest) {
                    return size() > MAX_RECENT_TURN_UNDOS;
                }
            };
    private final ConcurrentHashMap<SessionContext, String> activeCompanionBySession = new ConcurrentHashMap<>();
    private final AtomicBoolean silentMode = new AtomicBoolean(false);
    private final AtomicReference<DialogueUiCallback> uiCallbackRef = new AtomicReference<>(null);
    private final AtomicLong observationSeq = new AtomicLong(0L);
    private volatile LongSupplier clockMs = System::currentTimeMillis;
    private volatile AmbientReactionRateLimiter ambientRateLimiter = new AmbientReactionRateLimiter(
            AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS,
            AmbientReactionRateLimiter.DEFAULT_MAX_CALLS_PER_HOUR,
            this::currentTimeMs);
    private volatile PlanningMemoryPort planningMemoryPort;
    private volatile TurnPlanningProvider planningProvider = TurnPlanningProvider.NONE;
    private volatile SharedMemoryPort sharedMemoryPort = SharedMemoryPort.NONE;
    private volatile ActiveCompanionPort activeCompanionPort;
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
        this(mode, provider, timeoutMsSupplier, maxWorkerThreads, maxQueueCapacity, planningMemoryPort, null);
    }

    public JavaTurnRuntime(
            NativeRuntimeMode mode,
            NativeModelProvider provider,
            LongSupplier timeoutMsSupplier,
            int maxWorkerThreads,
            int maxQueueCapacity,
            PlanningMemoryPort planningMemoryPort,
            Supplier<String> traceSecretSupplier) {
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
        this.turnTraceRecorder = new TurnTraceRecorder(traceSecretSupplier);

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
        return forLiveCloud(liveProvider, timeoutMsSupplier, null);
    }

    public static JavaTurnRuntime forLiveCloud(
            NativeModelProvider liveProvider,
            LongSupplier timeoutMsSupplier,
            Supplier<String> traceSecretSupplier) {
        Objects.requireNonNull(liveProvider, "liveProvider");
        Objects.requireNonNull(timeoutMsSupplier, "timeoutMsSupplier");
        return new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE,
                liveProvider,
                timeoutMsSupplier,
                DEFAULT_WORKER_THREADS,
                DEFAULT_QUEUE_CAPACITY,
                null,
                traceSecretSupplier);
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

    public void setTurnPlanningProvider(TurnPlanningProvider provider) {
        planningProvider = provider == null ? TurnPlanningProvider.NONE : provider;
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

    void setAmbientRateLimiter(AmbientReactionRateLimiter ambientRateLimiter) {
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

    void setClockMs(LongSupplier clockMs) {
        this.clockMs = clockMs == null ? System::currentTimeMillis : clockMs;
    }

    public void setSharedMemoryPort(SharedMemoryPort sharedMemoryPort) {
        this.sharedMemoryPort = sharedMemoryPort == null ? SharedMemoryPort.NONE : sharedMemoryPort;
    }

    public SharedMemoryPort sharedMemoryPort() {
        return sharedMemoryPort;
    }

    @Override
    public void setActiveCompanionPort(ActiveCompanionPort port) {
        this.activeCompanionPort = port;
    }

    @Override
    public void setUiCallback(DialogueUiCallback uiCallback) {
        this.uiCallbackRef.set(uiCallback);
    }

    @Override
    public TurnTracePort turnTracePort() {
        return turnTraceRecorder;
    }

    public List<ConversationHistoryEntry> conversationHistory(SessionContext session) {
        if (session == null) {
            return List.of();
        }
        return historyStore.snapshot(session, activeCompanionId(session));
    }

    List<ConversationHistoryEntry> conversationHistory(SessionContext session, String companionId) {
        return historyStore.snapshot(session, companionId);
    }

    @Override
    public void setSilentMode(boolean silent) {
        List<ActiveAmbient> toCancel = List.of();
        synchronized (sessionStateLock) {
            silentMode.set(silent);
            if (silent && !inFlightAmbient.isEmpty()) {
                toCancel = new ArrayList<>(inFlightAmbient);
            }
        }
        if (!toCancel.isEmpty()) {
            AmbientReactionResult muted =
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED);
            for (ActiveAmbient ambient : toCancel) {
                ambient.cancel("muted", muted);
            }
        }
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
        if (isSessionRejected(session)) {
            return;
        }
        final String portCompanionId = resolveCompanionIdFromPortOrNull(session);
        final long epoch;
        final long switchEpoch;
        final String companionId;
        final boolean shouldNotify;
        synchronized (sessionStateLock) {
            if (shutdown.get() || isSessionRejected(session)) {
                return;
            }
            epoch = sessionEpoch.get();
            switchEpoch = sessionSwitchEpoch.get();
            companionId = portCompanionId != null ? portCompanionId : trackedActiveCompanionId(session);
            SessionCompanionKey key = new SessionCompanionKey(session, companionId);
            PendingCompanionObservation previous = pendingObservations.put(key, observation);
            boolean sameObservationId = previous != null
                    && !observation.observationId().isEmpty()
                    && Objects.equals(previous.observationId(), observation.observationId());
            shouldNotify = !sameObservationId && !silentMode.get();
        }
        if (shouldNotify && !silentMode.get() && canNotifyUi(session, epoch, switchEpoch, companionId)) {
            notifyAmbientObservationSafely(observation);
        }
    }

    @Override
    public Optional<PendingCompanionObservation> peekPendingObservation(SessionContext session) {
        if (session == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(peekPendingObservationFor(session, activeCompanionId(session), currentTimeMs()));
    }

    private PendingCompanionObservation peekPendingObservationFor(
            SessionContext session, String normalizedCompanionId, long nowMs) {
        SessionCompanionKey key = new SessionCompanionKey(session, normalizedCompanionId);
        PendingCompanionObservation observation = pendingObservations.get(key);
        if (observation == null) {
            return null;
        }
        if (observation.isExpired(nowMs)) {
            pendingObservations.remove(key, observation);
            return null;
        }
        return observation;
    }

    @Override
    public CompanionMood currentMood(SessionContext session) {
        if (session == null) {
            return CompanionMood.CALM;
        }
        return sessionMoods.getOrDefault(
                new SessionCompanionKey(session, activeCompanionId(session)),
                CompanionMood.CALM);
    }

    @Override
    public CompletableFuture<AmbientReactionResult> submitAmbientReaction(AmbientReactionRequest request) {
        if (shutdown.get() || request == null || request.session() == null) {
            return CompletableFuture.completedFuture(AmbientReactionResult.error());
        }
        SessionContext session = request.session();
        if (isSessionRejected(session)) {
            return CompletableFuture.completedFuture(AmbientReactionResult.error());
        }
        if (silentMode.get()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED));
        }
        boolean offlineMode = mode == NativeRuntimeMode.JAVA_OFFLINE_TEST;
        boolean providerMissing = provider == null;
        boolean testProvider = !offlineMode && !providerMissing && provider.isTestProvider();

        final String companionId = PlanningCompanionId.fromId(request.companionId()).id();
        if (!offlineMode && !providerMissing && !testProvider) {
            String portCompanionId = resolveCompanionIdFromPortOrNull(session);
            if (portCompanionId != null && !portCompanionId.equals(companionId)) {
                return CompletableFuture.completedFuture(AmbientReactionResult.error());
            }
        }
        final ActiveAmbient ambient;
        final AmbientReactionRequest dispatchRequest;
        synchronized (sessionStateLock) {
            if (shutdown.get() || isSessionRejected(session)) {
                return CompletableFuture.completedFuture(AmbientReactionResult.error());
            }
            if (silentMode.get()) {
                return CompletableFuture.completedFuture(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED));
            }
            if (offlineMode) {
                return CompletableFuture.completedFuture(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
            }
            if (providerMissing) {
                return CompletableFuture.completedFuture(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
            }
            if (testProvider) {
                return CompletableFuture.completedFuture(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
            }
            if (!inFlight.isEmpty() || !inFlightAmbient.isEmpty()) {
                return CompletableFuture.completedFuture(
                        AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED));
            }

            AmbientReactionRateLimiter limiter = this.ambientRateLimiter;
            AmbientReactionRateLimiter.Permit permit =
                    limiter == null ? null : limiter.tryAcquire(session, request.eventCategory());
            if (permit != null && !permit.allowed()) {
                return CompletableFuture.completedFuture(AmbientReactionResult.skipped(permit.skipStatus()));
            }

            long startEpoch = sessionEpoch.get();
            long startSwitchEpoch = sessionSwitchEpoch.get();
            if (this.activeCompanionPort == null) {
                activeCompanionBySession.put(session, companionId);
            }

            AmbientReactionRequest enriched = request;
            if (enriched.recentNotices().isEmpty()) {
                List<String> recentNotices = historyStore.recentAmbientNotices(
                        session, companionId, AmbientReactionRequest.MAX_RECENT_NOTICES);
                if (!recentNotices.isEmpty()) {
                    enriched = enriched.withRecentNotices(recentNotices);
                }
            }
            dispatchRequest = enriched;
            ambient = new ActiveAmbient(session, companionId, startEpoch, startSwitchEpoch, permit);
            inFlightAmbient.add(ambient);
        }

        if (ambient.isTerminal()) {
            return ambient.externalFuture;
        }

        long ambientTimeoutMs = Math.min(MAX_AMBIENT_TIMEOUT_MS, resolveTimeoutMs());
        try {
            ScheduledFuture<?> timeoutTask = timeoutScheduler.schedule(
                    () -> ambient.cancel("timeout", AmbientReactionResult.error()),
                    ambientTimeoutMs,
                    TimeUnit.MILLISECONDS);
            ambient.setTimeoutTask(timeoutTask);

            Future<?> workerTask = workerExecutor.submit(() -> executeAmbientReaction(ambient, dispatchRequest));
            ambient.setWorkerTask(workerTask);
        } catch (RejectedExecutionException ex) {
            if (shutdown.get()) {
                ambient.cancel("runtime_shutdown", AmbientReactionResult.error());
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

        synchronized (sessionStateLock) {
            if (shutdown.get()) {
                return immediateFailedHandle(
                        request,
                        new NativeTurnException("runtime_stopped", "本地推理运行时已停止。", false));
            }
            if (isSessionRejected(request.session())) {
                return immediateCancelledHandle(request, sessionRejectionReason());
            }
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

        long turnTimeoutMs = resolveTimeoutMs();
        long turnDeadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(turnTimeoutMs);
        final ActiveTurn turn;
        final ActiveTurn previous;
        synchronized (sessionStateLock) {
            if (shutdown.get()) {
                return immediateFailedHandle(
                        request,
                        new NativeTurnException("runtime_stopped", "本地推理运行时已停止。", false));
            }
            if (isSessionRejected(request.session())) {
                return immediateCancelledHandle(request, sessionRejectionReason());
            }
            long startEpoch = sessionEpoch.get();
            long startSwitchEpoch = sessionSwitchEpoch.get();
            turn = new ActiveTurn(request, startEpoch, startSwitchEpoch, turnTimeoutMs, turnDeadlineNanos);
            previous = inFlight.put(request.requestId(), turn);
        }

        if (previous != null) {
            previous.cancel("duplicate_request_id");
        }
        if (turn.isTerminal()) {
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
    public void rollbackTurn(SessionContext session, String requestId) {
        if (session == null || requestId == null || requestId.isBlank()) {
            return;
        }
        TurnUndoKey undoKey = new TurnUndoKey(session, requestId.trim());
        TurnUndoSnapshot snap;
        boolean sameLiveSession;
        synchronized (sessionStateLock) {
            snap = recentTurnUndos.remove(undoKey);
            if (snap == null) {
                return;
            }
            sameLiveSession = !shutdown.get()
                    && !isSessionRejected(session)
                    && sessionSwitchEpoch.get() == snap.sessionSwitchEpoch();
            if (sameLiveSession) {
                if (snap.historyUndo() != null) {
                    historyStore.rollbackExchange(snap.historyUndo());
                }
                if (snap.moodUpdated()) {
                    long currentMoodRev = sessionMoodRevisions.getOrDefault(snap.scopeKey(), 0L);
                    if (currentMoodRev == snap.moodRevision()) {
                        if (snap.previousMood() == null) {
                            sessionMoods.remove(snap.scopeKey());
                        } else {
                            sessionMoods.put(snap.scopeKey(), snap.previousMood());
                        }
                        sessionMoodRevisions.put(snap.scopeKey(), currentMoodRev + 1L);
                    }
                }
                PendingCompanionObservation consumed = snap.consumedObservation();
                if (consumed != null && !consumed.isExpired(currentTimeMs())) {
                    pendingObservations.putIfAbsent(snap.scopeKey(), consumed);
                }
            }
        }
        SharedMemoryPort.TurnUndoToken memUndo = snap.sharedMemoryUndo();
        if (memUndo != null && memUndo.hasEffect()) {
            SharedMemoryPort sharedMem = snap.sharedMemoryPort();
            if (sharedMem != null && sharedMem != SharedMemoryPort.NONE) {
                try {
                    sharedMem.rollbackTurn(memUndo);
                    if (!sameLiveSession) {
                        sharedMem.onSessionEnded(session);
                    }
                } catch (Throwable ex) {
                    LOGGER.debug("SharedMemoryPort.rollbackTurn failed cleanly: {}",
                            SecretRedactor.redact(ex.getMessage()));
                }
            }
        }
    }

    @Override
    public void onSessionChanged(SessionContext newSessionOrNull) {
        List<ActiveTurn> turnsToCancel = List.of();
        List<ActiveAmbient> ambientsToCancel = List.of();
        SessionContext endedSession = null;
        boolean clearAllSharedProposals = false;
        synchronized (sessionStateLock) {
            long prevEpoch = sessionEpoch.get();
            SessionContext prev = lastChangedSession.get();
            if (prev != null && !Objects.equals(prev, newSessionOrNull)) {
                endedSession = prev;
            } else if (newSessionOrNull == null) {
                clearAllSharedProposals = true;
            }
            if ((prevEpoch > 0L && !Objects.equals(prev, newSessionOrNull))
                    || (prevEpoch == 0L && newSessionOrNull == null)) {
                sessionSwitchEpoch.incrementAndGet();
            }
            long currentSwitchEpoch = sessionSwitchEpoch.get();
            lastChangedSession.set(newSessionOrNull);
            sessionEpoch.incrementAndGet();
            clearSessionScopedStateExceptLocked(newSessionOrNull);
            if (!inFlight.isEmpty()) {
                turnsToCancel = new ArrayList<>();
                for (ActiveTurn turn : inFlight.values()) {
                    if (!Objects.equals(turn.session(), newSessionOrNull)
                            || turn.startSwitchEpoch != currentSwitchEpoch) {
                        turnsToCancel.add(turn);
                    }
                }
            }
            if (!inFlightAmbient.isEmpty()) {
                ambientsToCancel = new ArrayList<>();
                for (ActiveAmbient ambient : inFlightAmbient) {
                    if (!Objects.equals(ambient.session, newSessionOrNull)
                            || ambient.startSwitchEpoch != currentSwitchEpoch) {
                        ambientsToCancel.add(ambient);
                    }
                }
            }
        }

        String reason = newSessionOrNull == null ? "session_ended" : "session_changed";
        for (ActiveTurn turn : turnsToCancel) {
            turn.cancel(reason);
        }
        for (ActiveAmbient ambient : ambientsToCancel) {
            ambient.cancel(reason, AmbientReactionResult.error());
        }
        if (endedSession != null || clearAllSharedProposals) {
            safeNotifySharedMemorySessionEnded(endedSession);
        }
    }

    @Override
    public void shutdown() {
        List<ActiveTurn> turnsToCancel;
        List<ActiveAmbient> ambientsToCancel;
        synchronized (sessionStateLock) {
            if (!shutdown.compareAndSet(false, true)) {
                return;
            }
            clearSessionScopedStateExceptLocked(null);
            // Retain only bounded (<= 16) durable shared-memory undo tokens across shutdown so
            // replies already past activeTurn that drop during shutdown still revert disk writes.
            recentTurnUndos.entrySet().removeIf(entry -> {
                TurnUndoSnapshot snap = entry.getValue();
                return snap == null
                        || snap.sharedMemoryPort() == null
                        || snap.sharedMemoryUndo() == null
                        || !snap.sharedMemoryUndo().durableChanged();
            });
            recentTurnUndos.replaceAll((ignored, snap) -> new TurnUndoSnapshot(
                    snap.scopeKey(),
                    snap.sessionSwitchEpoch(),
                    null,
                    false,
                    null,
                    0L,
                    null,
                    snap.sharedMemoryPort(),
                    snap.sharedMemoryUndo()));
            turnsToCancel = new ArrayList<>(inFlight.values());
            ambientsToCancel = new ArrayList<>(inFlightAmbient);
        }
        for (ActiveTurn turn : turnsToCancel) {
            turn.cancel("runtime_shutdown");
        }
        inFlight.clear();
        for (ActiveAmbient ambient : ambientsToCancel) {
            ambient.cancel("runtime_shutdown", AmbientReactionResult.error());
        }
        inFlightAmbient.clear();
        safeNotifySharedMemorySessionEnded(null);
        timeoutScheduler.shutdownNow();
        workerExecutor.shutdownNow();
    }

    private void clearSessionScopedStateExceptLocked(SessionContext keepSessionOrNull) {
        historyStore.clearExcept(keepSessionOrNull);
        turnTraceRecorder.clearExcept(keepSessionOrNull);
        if (keepSessionOrNull == null) {
            pendingObservations.clear();
            sessionMoods.clear();
            sessionMoodRevisions.clear();
            activeCompanionBySession.clear();
        } else {
            pendingObservations.keySet().removeIf(key -> !Objects.equals(key.session(), keepSessionOrNull));
            sessionMoods.keySet().removeIf(key -> !Objects.equals(key.session(), keepSessionOrNull));
            sessionMoodRevisions.keySet().removeIf(key -> !Objects.equals(key.session(), keepSessionOrNull));
            activeCompanionBySession.keySet().removeIf(key -> !Objects.equals(key, keepSessionOrNull));
        }
    }

    private void executeAmbientReaction(ActiveAmbient ambient, AmbientReactionRequest enriched) {
        ambient.setExecutingWorkerThread(Thread.currentThread());
        try {
            if (ambient.isTerminal()) {
                return;
            }
            String portCompanionId = resolveCompanionIdFromPortOrNull(ambient.session);
            boolean companionChanged = portCompanionId != null && !portCompanionId.equals(ambient.companionId);
            String preDispatchCancelReason = null;
            AmbientReactionResult preDispatchResult = null;
            synchronized (sessionStateLock) {
                if (ambient.isTerminal()) {
                    return;
                }
                if (shutdown.get()) {
                    preDispatchCancelReason = "runtime_shutdown";
                    preDispatchResult = AmbientReactionResult.error();
                } else if (isStaleForSession(ambient.session, ambient.startEpoch, ambient.startSwitchEpoch)) {
                    preDispatchCancelReason = sessionRejectionReason();
                    preDispatchResult = AmbientReactionResult.error();
                } else if (silentMode.get()) {
                    preDispatchCancelReason = "muted";
                    preDispatchResult = AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED);
                } else if (companionChanged) {
                    preDispatchCancelReason = "companion_changed";
                    preDispatchResult = AmbientReactionResult.error();
                } else if (!inFlight.isEmpty()) {
                    preDispatchResult = AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
                } else {
                    ambient.markDispatchedLocked();
                }
            }
            if (preDispatchCancelReason != null) {
                ambient.cancel(preDispatchCancelReason, preDispatchResult);
                return;
            }
            if (preDispatchResult != null) {
                ambient.completeWith(preDispatchResult, true);
                return;
            }
            if (ambient.isTerminal()) {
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

                PlanningCompanionId companion = PlanningCompanionId.fromId(ambient.companionId);
                List<String> allowedNames = enriched.targetDisplayName().isBlank()
                        ? List.of()
                        : List.of(enriched.targetDisplayName());
                String cleanNotice = PlanningOutputVerifier.sanitizeAndVerifyAmbientNotice(
                        result.systemNotice(), companion, allowedNames);
                if (cleanNotice == null) {
                    ambient.completeWith(AmbientReactionResult.error(), false);
                    return;
                }

                PendingCompanionObservation observation = null;
                CompanionMood moodChangedTo = null;
                boolean shouldNotify = false;
                String cancelReason = null;
                AmbientReactionResult cancelResult = null;
                synchronized (sessionStateLock) {
                    if (ambient.isTerminal()) {
                        return;
                    }
                    if (shutdown.get()) {
                        cancelReason = "runtime_shutdown";
                        cancelResult = AmbientReactionResult.error();
                    } else if (isStaleForSession(ambient.session, ambient.startEpoch, ambient.startSwitchEpoch)) {
                        cancelReason = sessionRejectionReason();
                        cancelResult = AmbientReactionResult.error();
                    } else if (silentMode.get()) {
                        cancelReason = "muted";
                        cancelResult = AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED);
                    } else if (!ambient.claimTerminalForSuccess()) {
                        return;
                    } else {
                        long nowMs = currentTimeMs();
                        SessionCompanionKey key = new SessionCompanionKey(ambient.session, ambient.companionId);
                        CompanionMood effectivePrev = sessionMoods.getOrDefault(key, CompanionMood.CALM);
                        CompanionMood nextMood = result.mood() == null ? CompanionMood.CALM : result.mood();
                        boolean moodExplicit = result.moodExplicit();
                        CompanionMood effectiveMood = moodExplicit ? nextMood : effectivePrev;
                        observation = new PendingCompanionObservation(
                                "obs-" + observationSeq.incrementAndGet(),
                                enriched.eventCategory(),
                                enriched.targetId(),
                                enriched.targetDisplayName(),
                                enriched.relativeDirection(),
                                enriched.targetPosX(),
                                enriched.targetPosY(),
                                enriched.targetPosZ(),
                                enriched.hasTargetPos(),
                                enriched.factSummary(),
                                cleanNotice,
                                effectiveMood,
                                nowMs,
                                nowMs + PendingCompanionObservation.DEFAULT_TTL_MS);
                        pendingObservations.put(key, observation);

                        historyStore.recordAmbient(
                                ambient.session, ambient.companionId, companion.displayName(), cleanNotice, nowMs);

                        if (moodExplicit) {
                            sessionMoods.put(key, nextMood);
                            sessionMoodRevisions.merge(key, 1L, Long::sum);
                            if (effectivePrev != nextMood) {
                                moodChangedTo = nextMood;
                            }
                        }
                        shouldNotify = this.activeCompanionPort != null
                                || Objects.equals(trackedActiveCompanionId(ambient.session), ambient.companionId);
                    }
                }

                if (cancelReason != null) {
                    ambient.cancel(cancelReason, cancelResult);
                    return;
                }

                ambient.cleanupAfterClaimedSuccess();
                if (shouldNotify && !silentMode.get()
                        && canNotifyUi(
                                ambient.session, ambient.startEpoch, ambient.startSwitchEpoch, ambient.companionId)) {
                    notifyAmbientObservationSafely(observation);
                }
                if (shouldNotify && moodChangedTo != null && !silentMode.get()
                        && canNotifyUi(
                                ambient.session, ambient.startEpoch, ambient.startSwitchEpoch, ambient.companionId)) {
                    notifyMoodChangedSafely(moodChangedTo, "ambient");
                }
                AmbientReactionResult finalResult = cleanNotice.equals(result.systemNotice())
                        ? result
                        : AmbientReactionResult.ok(
                                cleanNotice,
                                result.mood(),
                                result.gesture(),
                                result.lookAtTarget(),
                                result.usage(),
                                result.moodExplicit());
                ambient.completeExternalFuture(finalResult);
            });
        } catch (Throwable unexpected) {
            LOGGER.debug("Unexpected ambient reaction failure: {}", SecretRedactor.redact(unexpected.getMessage()));
            ambient.cancel("ambient_error", AmbientReactionResult.error());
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
            if (turn.isTerminal() || shutdown.get() || isStaleForSession(turn)) {
                if (!turn.isTerminal()) {
                    turn.cancel(shutdown.get() ? "runtime_shutdown" : sessionRejectionReason());
                }
                return;
            }

            if (isLocalPlanningFastPath(turn.request)) {
                String companionId = PlanningCompanionId.fromId(turn.request.resolvedCompanionId()).id();
                String cancelReason = null;
                synchronized (sessionStateLock) {
                    if (turn.isTerminal()) {
                        return;
                    }
                    if (shutdown.get()) {
                        cancelReason = "runtime_shutdown";
                    } else if (isStaleForSession(turn)) {
                        cancelReason = sessionRejectionReason();
                    } else if (this.activeCompanionPort == null) {
                        activeCompanionBySession.put(turn.session(), companionId);
                    }
                }
                if (cancelReason != null) {
                    turn.cancel(cancelReason);
                    return;
                }
                AriaProtocolModels.CompanionReplyResponse localReply = buildLocalPlanningReply(turn.request);
                validateAndComplete(turn, turn.request, localReply, true, 0, 0, 0, null, false, false);
                return;
            }

            NativeTurnRequest initialRequest = prepareInitialTurnRequest(turn);
            if (turn.isTerminal() || shutdown.get() || isStaleForSession(turn)) {
                if (!turn.isTerminal()) {
                    turn.cancel(shutdown.get() ? "runtime_shutdown" : sessionRejectionReason());
                }
                return;
            }
            if (!isPlanningActive(initialRequest)) {
                initialRequest = NearbySubjectResolver.resolve(initialRequest);
                if (isOrdinaryToolLoopEligible(initialRequest) && planningProvider.shouldPlanFollowUp(initialRequest)) {
                    initialRequest = suggestOnly(initialRequest);
                }
            }
            if (isOrdinaryToolLoopEligible(initialRequest)
                    && (!(provider instanceof OpenAiCompatibleCloudProvider cloud) || cloud.isConfiguredForTurn())) {
                initialRequest = ObjectAdvice.prepare(initialRequest, planningToolExecutor, turn.cancellationToken,
                        turn.remainingMs() >= RouteBExternalKnowledgeService.DEFAULT_RETRIEVE_TIMEOUT_MS + 1_000L);
            }
            var ctx = initialRequest.toolContext();
            int usedTools = ctx == null ? 0 : ctx.toolHistory().size();
            int usedExternal = ctx == null ? 0 : ctx.externalRetrievalsExecuted();
            PlanningToolExecutorPort executor = this.planningToolExecutor;
            if (ctx != null && !ctx.finalRound() && isToolLoopEligible(initialRequest, executor)) {
                PlanningToolExecutorPort.PlanningLoopConfig loopConfig = executor.loopConfig();
                if (loopConfig.maxModelRounds() <= 1 || usedTools >= loopConfig.maxToolCalls()) {
                    ctx = ctx.withFinalRound(true);
                    initialRequest = initialRequest.withToolContext(ctx);
                }
            }
            turn.traceBuilder = beginTurnTrace(turn, initialRequest);
            var capture = turn.traceBuilder == null ? null : turn.traceBuilder.wireSink(0);
            if (capture != null) {
                var pinned = initialRequest.pinnedTarget();
                capture.accept("Before prompt trimming: pinned=" + (pinned != null && pinned.isValid() ? pinned.registryId() : "none")
                        + ", nearby=" + initialRequest.nearbyEntitiesInView().stream()
                                .map(PerceivedObjectSnapshot::registryId).toList());
            }
            if (turn.traceBuilder != null && ctx != null
                    && (!ctx.toolHistory().isEmpty() || !ctx.externalDocuments().isEmpty())) {
                turn.traceBuilder.attachToolResults(0, List.of(), ctx.toolHistory(), ctx.externalDocuments());
            }
            turn.recordProgress(initialRequest, 0, usedTools, usedExternal, null);
            dispatchProviderRound(turn, initialRequest, 1, usedTools, usedExternal, null);
        } catch (Throwable unexpected) {
            handleProviderFailure(turn, unexpected);
        } finally {
            turn.setExecutingWorkerThread(null);
            // Clear any stray interrupt flag on pooled worker thread before returning it to the pool.
            Thread.interrupted();
        }
    }

    /** Semantic escalation is a read-only proposal. Only the original player turn can accept goals. */
    private NativeTurnRequest suggestOnly(NativeTurnRequest request) {
        if (ObjectAdvice.movement(request.playerMessage())) return request;
        PlanningTurnBundle plan = planningProvider.prepareSuggestedPlan(request);
        if (plan == null || !plan.planningActive() || plan.handleLocallyWithoutCloud()
                || (plan.pendingMutation() != null && plan.pendingMutation().hasDurableMutation())
                || !plan.companionId().equals(request.resolvedCompanionId())) return request;
        if (plan.goalAction() != PlanningGoalAction.PROPOSE_ONLY
                && !(plan.goalAction() == PlanningGoalAction.CLARIFY_ONLY
                        && "OPEN_ADVENTURE_PLANNING".equals(plan.planningIntent()))) return request;
        NativeTurnRequest planned = request.withToolContext(null).withPlanningContext(plan);
        if (isToolLoopEligible(planned, this.planningToolExecutor)) {
            planned = planned.withToolContext(buildInitialToolContext(plan.externalRetrievalAvailable()));
        }
        return planned;
    }

    private void dispatchProviderRound(
            ActiveTurn turn,
            NativeTurnRequest roundRequest,
            int roundNumber,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            AriaProtocolModels.UsageStats accumulatedUsage) {
        String cancelReason = null;
        synchronized (sessionStateLock) {
            if (turn.isTerminal()) {
                return;
            }
            if (shutdown.get()) {
                cancelReason = "runtime_shutdown";
            } else if (isStaleForSession(turn)) {
                cancelReason = sessionRejectionReason();
            }
        }
        if (cancelReason != null) {
            turn.cancel(cancelReason);
            return;
        }

        final long roundStartNanos = System.nanoTime();
        final boolean roundFinal = roundRequest.toolContext() != null && roundRequest.toolContext().finalRound();
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> providerFuture;
        try {
            var sink = turn.traceBuilder == null ? null : turn.traceBuilder.wireSink(roundNumber);
            providerFuture = sink == null ? provider.generateReply(roundRequest, turn.cancellationToken)
                    : provider.generateTracedReply(roundRequest, turn.cancellationToken, sink);
        } catch (Throwable ex) {
            long latencyMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - roundStartNanos));
            handleProviderRoundFailure(
                    turn, roundRequest, ex, roundNumber, roundFinal, latencyMs,
                    toolCallsUsedSoFar, externalRetrievalsUsedSoFar, accumulatedUsage);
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
            try {
                if (turn.isTerminal()) {
                    LOGGER.debug("Discarded late provider completion for request {}", turn.requestId());
                    return;
                }
                if (shutdown.get() || isStaleForSession(turn)) {
                    turn.cancel(shutdown.get() ? "runtime_shutdown" : sessionRejectionReason());
                    return;
                }
                long latencyMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - roundStartNanos));
                if (err != null) {
                    handleProviderRoundFailure(
                            turn, roundRequest, err, roundNumber, roundFinal, latencyMs,
                            toolCallsUsedSoFar, externalRetrievalsUsedSoFar, accumulatedUsage);
                    return;
                }
                if (reply != null && turn.traceBuilder != null) {
                    String rawContent = reply.rawModelContent != null ? reply.rawModelContent : reply.dialogue;
                    turn.traceBuilder.recordRound(
                            roundNumber,
                            roundFinal,
                            reply.finishReason,
                            reply.nativeToolCalls,
                            rawContent,
                            reply.usage,
                            latencyMs);
                }
                handleProviderRoundReply(
                        turn,
                        roundRequest,
                        reply,
                        roundNumber,
                        toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar,
                        accumulatedUsage);
            } catch (Throwable t) {
                try {
                    handleProviderFailure(turn, t);
                } catch (Throwable suppressed) {
                    LOGGER.debug("handleProviderFailure threw inside whenComplete guard for {}: {}",
                            turn.requestId(), SecretRedactor.redact(suppressed.getMessage()));
                }
            }
        });
    }

    private NativeTurnRequest prepareInitialTurnRequest(ActiveTurn turn) {
        NativeTurnRequest prepared = turn.request;
        if (turn.isTerminal() || shutdown.get() || isStaleForSession(turn)) {
            return prepared;
        }
        if (!isPlanningActive(prepared)) {
            if (prepared.companionId().isBlank()) {
                String fromPort = resolveCompanionIdFromPortOrNull(prepared.session());
                if (fromPort != null) {
                    prepared = prepared.withCompanionId(fromPort);
                } else {
                    PlanningMemoryPort memoryPort = this.planningMemoryPort;
                    if (memoryPort != null) {
                        try {
                            PlanningMemoryPort.SavePlayerPlanningSnapshot snap =
                                    memoryPort.loadSnapshot(prepared.session());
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
                prepared = prepared.withToolContext(buildInitialToolContext(externalAvailable));
            }
        } else if (isToolLoopEligible(prepared, this.planningToolExecutor) && prepared.toolContext() == null) {
            prepared = prepared.withToolContext(
                    buildInitialToolContext(prepared.planningContext().externalRetrievalAvailable()));
        }

        SessionContext session = prepared.session();
        String companionId = PlanningCompanionId.fromId(prepared.resolvedCompanionId()).id();
        SessionCompanionKey key = new SessionCompanionKey(session, companionId);
        boolean callerSuppliedPending = prepared.pendingObservation() != null;
        List<ConversationHistoryEntry> historyToAttach = List.of();
        CompanionMood moodToAttach = null;
        PendingCompanionObservation pendingToAttach = null;
        boolean dropCallerPending = false;

        synchronized (sessionStateLock) {
            long nowMs = currentTimeMs();
            if (!turn.isTerminal() && !shutdown.get() && !isStaleForSession(turn)) {
                if (this.activeCompanionPort == null) {
                    activeCompanionBySession.put(session, companionId);
                }
                if (prepared.conversationHistory().isEmpty()) {
                    historyToAttach = historyStore.snapshot(session, companionId);
                }
                if (prepared.currentMood() == CompanionMood.CALM) {
                    CompanionMood trackedMood = sessionMoods.getOrDefault(key, CompanionMood.CALM);
                    if (trackedMood != CompanionMood.CALM) {
                        moodToAttach = trackedMood;
                    }
                }
                if (callerSuppliedPending) {
                    dropCallerPending = prepared.pendingObservation().isExpired(nowMs);
                } else {
                    pendingToAttach = peekPendingObservationFor(session, companionId, nowMs);
                }
            } else if (callerSuppliedPending && prepared.pendingObservation().isExpired(nowMs)) {
                dropCallerPending = true;
            }
        }

        if (!historyToAttach.isEmpty()) {
            prepared = prepared.withConversationHistory(historyToAttach);
        }
        if (moodToAttach != null) {
            prepared = prepared.withCurrentMood(moodToAttach);
        }
        if (dropCallerPending) {
            prepared = prepared.withPendingObservation(null);
        } else if (pendingToAttach != null) {
            prepared = prepared.withPendingObservation(pendingToAttach);
        }

        List<ExplorationObservation> projectedObservations = List.of();
        KnowledgeEvidenceBundle ke = prepared.knowledgeEvidence();
        if (ke != null && !ke.explorationObservations().isEmpty()) {
            List<ExplorationObservation> rawObs = ke.explorationObservations();
            List<ExplorationObservation> projected = new ArrayList<>(rawObs.size());
            boolean changed = false;
            for (ExplorationObservation obs : rawObs) {
                ExplorationObservation next = obs.forCompanion(companionId);
                projected.add(next);
                if (next != obs) {
                    changed = true;
                }
            }
            projectedObservations = List.copyOf(projected);
            if (changed) {
                prepared = prepared.withKnowledgeEvidence(ke.withExplorationObservations(projectedObservations));
            }
        }

        SharedMemoryPort sharedMem = this.sharedMemoryPort;
        if (sharedMem != null && sharedMem != SharedMemoryPort.NONE
                && !turn.isTerminal() && !shutdown.get() && !isStaleForSession(turn)) {
            try {
                SharedMemoryPort.TurnMemoryContext memCtx = sharedMem.prepareTurn(
                        session,
                        companionId,
                        prepared.playerMessage(),
                        prepared.gameContext(),
                        projectedObservations,
                        prepared.capturedAtMs());
                if (memCtx != null
                        && (!memCtx.recalledMemories().isEmpty() || memCtx.witnessedRespawnCount() > 0)) {
                    prepared = prepared.withSharedMemoryContext(
                            memCtx.recalledMemories(), memCtx.witnessedRespawnCount());
                }
            } catch (Throwable ex) {
                LOGGER.debug("SharedMemoryPort.prepareTurn failed cleanly: {}",
                        SecretRedactor.redact(ex.getMessage()));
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
        boolean rejectedStructuredAction = hasRejectedStructuredAction(reply);
        boolean currentFinalRound = roundRequest.toolContext() != null && roundRequest.toolContext().finalRound();
        boolean canContinueToolLoop = hasToolRequests
                && toolLoopEligible
                && !rejectedStructuredAction
                && !currentFinalRound
                && roundNumber < loopConfig.maxModelRounds()
                && toolCallsUsedSoFar < loopConfig.maxToolCalls();

        boolean workerRejected = false;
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
                workerRejected = true;
                // Fall through cleanly to finalize using current available context.
                LOGGER.debug("Worker executor busy during tool loop; finalizing with grounded fallback.");
            }
        }

        // At most one bounded recovery when finish_reason=length truncated a structured JSON reply.
        if (!hasToolRequests
                && !rejectedStructuredAction
                && "length".equalsIgnoreCase(reply.finishReason)
                && reply.missingFacts != null
                && reply.missingFacts.contains(CloudReplyParser.FORMAT_FALLBACK)) {
            if (tryDispatchLengthRecovery(
                    turn, roundRequest, roundNumber, toolCallsUsedSoFar, externalRetrievalsUsedSoFar,
                    mergedUsage, loopConfig)) {
                return;
            }
            if (!isPlanningActive(roundRequest) && hasCollectedToolEvidence(roundRequest)) {
                reply.dialogue = "";
                finalizeDeadlineOrBudgetReached(
                        turn, roundRequest, reply, roundNumber, toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar, mergedUsage, LENGTH_FALLBACK_GUARD_NOTE);
                return;
            }
        }

        // Never leak a dropped tool_calls + blank or pending-lookup ("我先核对...") dialogue.
        boolean droppedFinalNativeToolCalls = currentFinalRound
                && !hasToolRequests
                && ("tool_calls".equalsIgnoreCase(reply.finishReason)
                        || (reply.missingFacts != null
                                && reply.missingFacts.contains(CloudReplyParser.NOTE_DROPPED_NATIVE_TOOL_CALLS)));
        if ((hasToolRequests || droppedFinalNativeToolCalls)
                && (!canContinueToolLoop || workerRejected)
                && toolLoopEligible
                && !rejectedStructuredAction) {
            boolean blankOrPromise = reply.dialogue == null
                    || reply.dialogue.isBlank()
                    || isDanglingLookupPromise(reply.dialogue);
            boolean toolBudgetExhaustedWithRoundsLeft = !currentFinalRound
                    && !workerRejected
                    && roundNumber < loopConfig.maxModelRounds()
                    && toolCallsUsedSoFar >= loopConfig.maxToolCalls();
            if (toolBudgetExhaustedWithRoundsLeft && turn.hasBudgetForAnotherRound()) {
                TurnToolContext baseCtx = ensureToolContextForControl(roundRequest);
                NativeTurnRequest synthReq = roundRequest.withToolContext(
                        baseCtx.withFinalRound(true)
                                .withContinuationHint(TOOL_BUDGET_SYNTHESIS_HINT)
                                .withGuardNote("tool_budget_final_synthesis"));
                turn.recordProgress(synthReq, roundNumber, toolCallsUsedSoFar, externalRetrievalsUsedSoFar, mergedUsage);
                notifyTurnStatusSafely(turn, STATUS_SYNTHESIZING);
                dispatchProviderRound(
                        turn, synthReq, roundNumber + 1, toolCallsUsedSoFar, externalRetrievalsUsedSoFar, mergedUsage);
                return;
            }
            if (blankOrPromise || toolBudgetExhaustedWithRoundsLeft || droppedFinalNativeToolCalls) {
                if (droppedFinalNativeToolCalls) {
                    reply.dialogue = "";
                }
                String budgetNote = isPlanningActive(roundRequest)
                        ? PLANNING_BUDGET_FALLBACK_GUARD_NOTE
                        : ORDINARY_BUDGET_FALLBACK_GUARD_NOTE;
                finalizeDeadlineOrBudgetReached(
                        turn, roundRequest, reply, roundNumber, toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar, mergedUsage, budgetNote);
                return;
            }
        }

        // If the model emitted only tool requests after hitting round/tool caps, substitute safe grounded reply.
        if ((reply.dialogue == null || reply.dialogue.isBlank())
                && !rejectedStructuredAction
                && (isPlanningActive(roundRequest) || isOrdinaryToolContextActive(roundRequest))) {
            String budgetNote = isPlanningActive(roundRequest)
                    ? PLANNING_BUDGET_FALLBACK_GUARD_NOTE
                    : ORDINARY_BUDGET_FALLBACK_GUARD_NOTE;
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

        // Dangling promise-to-check guard: nudge once on a non-final round; replace honestly on final round.
        NativeTurnRequest completionRequest = roundRequest;
        boolean fallbackReply = false;
        if (!hasToolRequests
                && !rejectedStructuredAction
                && toolLoopEligible
                && isDanglingLookupPromise(reply.dialogue)) {
            if (!currentFinalRound
                    && !turn.promiseNudgeUsed
                    && roundNumber < loopConfig.maxModelRounds()
                    && turn.hasBudgetForAnotherRound()) {
                turn.promiseNudgeUsed = true;
                int nextRound = roundNumber + 1;
                boolean nextFinal = nextRound >= loopConfig.maxModelRounds()
                        || toolCallsUsedSoFar >= loopConfig.maxToolCalls();
                TurnToolContext baseCtx = ensureToolContextForControl(roundRequest);
                TurnToolContext nextCtx = baseCtx
                        .withAppendedRound(new TurnToolContext.ToolRound(reply.dialogue, List.of(), List.of(), false))
                        .withFinalRound(nextFinal)
                        .withContinuationHint(DANGLING_PROMISE_NUDGE_HINT)
                        .withGuardNote(DANGLING_PROMISE_NUDGED_NOTE);
                NativeTurnRequest nextReq = roundRequest.withToolContext(nextCtx);
                turn.recordProgress(nextReq, roundNumber, toolCallsUsedSoFar, externalRetrievalsUsedSoFar, mergedUsage);
                notifyTurnStatusSafely(turn, STATUS_SYNTHESIZING);
                dispatchProviderRound(
                        turn, nextReq, nextRound, toolCallsUsedSoFar, externalRetrievalsUsedSoFar, mergedUsage);
                return;
            }
            reply.dialogue = buildHonestPromiseReplacement(
                    reply.dialogue, toolCallsUsedSoFar, externalRetrievalsUsedSoFar);
            reply.overheadBubble = deriveShortBubble(reply.dialogue);
            reply.narration = null;
            reply.proposedAiRoutes = null;
            reply.mood = CompanionMood.CALM.id();
            reply.gesture = CompanionGesture.NONE.id();
            reply.moodExplicit = false;
            reply.addressedObservationId = null;
            fallbackReply = true;
            if (reply.missingFacts == null) {
                reply.missingFacts = new ArrayList<>();
            } else if (!(reply.missingFacts instanceof ArrayList<?>)) {
                reply.missingFacts = new ArrayList<>(reply.missingFacts);
            }
            if (!reply.missingFacts.contains(DANGLING_PROMISE_REPLACED_NOTE)) {
                reply.missingFacts.add(DANGLING_PROMISE_REPLACED_NOTE);
            }
            if (completionRequest.toolContext() != null) {
                completionRequest = completionRequest.withToolContext(
                        completionRequest.toolContext().withGuardNote(DANGLING_PROMISE_REPLACED_NOTE));
            }
        }

        if (hasToolRequests && toolLoopEligible) {
            reply.requestedPlanningTools = null;
        }

        validateAndComplete(
                turn,
                completionRequest,
                reply,
                false,
                roundNumber,
                toolCallsUsedSoFar,
                externalRetrievalsUsedSoFar,
                mergedUsage,
                fallbackReply,
                false);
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

            // A single routing signal may upgrade the first ordinary round. It cannot supply
            // arguments, mutate a goal, reset budgets or run on text from an untrusted document.
            if (!planningMode && roundNumber == 1 && toolCallsUsedSoFar == 0 && externalRetrievalsUsedSoFar == 0
                    && !ordinaryToolCtx.hasUntrustedLocalData() && ordinaryToolCtx.externalDocuments().isEmpty()
                    && requestedTools.size() == 1 && "plan_next_step".equals(requestedTools.getFirst().toolName())
                    && requestedTools.getFirst().arguments().isEmpty() && turn.hasBudgetForAnotherRound()) {
                NativeTurnRequest planned = suggestOnly(currentRequest);
                if (isPlanningActive(planned)) {
                    int nextRound = roundNumber + 1;
                    boolean nextFinal = nextRound >= loopConfig.maxModelRounds() || 1 >= loopConfig.maxToolCalls();
                    if (planned.toolContext() != null && nextFinal) {
                        planned = planned.withToolContext(planned.toolContext().withFinalRound(true));
                    }
                    if (turn.traceBuilder != null) {
                        turn.traceBuilder.setPlanningActive(true);
                    }
                    notifyTurnStatusSafely(turn, STATUS_SYNTHESIZING);
                    turn.recordProgress(planned, roundNumber, 1, 0, mergedUsage);
                    dispatchProviderRound(turn, planned, nextRound, 1, 0, mergedUsage);
                    return;
                }
            }

            notifyTurnStatusSafely(turn, describeToolBatchStatus(requestedTools));

            int usedTools = toolCallsUsedSoFar;
            int usedExternal = externalRetrievalsUsedSoFar;
            NativeTurnRequest runningRequest = currentRequest;
            boolean anyDeltaApplied = false;
            boolean deadlineApproaching = false;
            boolean budgetExhausted = false;
            List<PlanningToolRequest> roundRequests = new ArrayList<>(requestedTools.size());
            List<PlanningToolResult> roundResults = new ArrayList<>(requestedTools.size());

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
                roundRequests.add(toolReq);
                if (deadlineApproaching || !turn.hasBudgetForAnotherRound()) {
                    deadlineApproaching = true;
                    roundResults.add(PlanningToolResult.rejected(
                            toolReq.callId(),
                            toolReq.toolName(),
                            "SKIPPED",
                            "本轮临近超时上限，已跳过该工具调用。",
                            List.of("tool_skipped_deadline")));
                    continue;
                }
                if (budgetExhausted || usedTools >= loopConfig.maxToolCalls()) {
                    budgetExhausted = true;
                    PlanningToolResult budgetRejected = PlanningToolResult.rejected(
                            toolReq.callId(),
                            toolReq.toolName(),
                            "TOOL_BUDGET_EXCEEDED",
                            "本轮工具调用次数已达上限（" + loopConfig.maxToolCalls() + " 次），请基于已有证据作答。",
                            List.of("tool_budget_exceeded"));
                    roundResults.add(budgetRejected);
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
                    continue;
                }

                PlanningToolExecutorPort.ExecutionContext execCtx = new PlanningToolExecutorPort.ExecutionContext(
                        currentRequest.session(),
                        currentRequest.gameContext(),
                        currentRequest.knowledgeEvidence(),
                        planning,
                        usedTools,
                        usedExternal,
                        loopConfig,
                        currentRequest.nearbyEntitiesInView());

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
                    roundResults.add(PlanningToolResult.rejected(
                            toolReq.callId(),
                            toolReq.toolName(),
                            "SKIPPED",
                            "工具未返回结果，已跳过该调用。",
                            List.of("tool_null_result")));
                    continue;
                }
                if (!toolReq.callId().equals(result.callId())) {
                    result = result.withCallId(toolReq.callId());
                }
                roundResults.add(result);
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

            if (turn.traceBuilder != null) {
                turn.traceBuilder.attachToolResults(roundNumber, roundRequests, roundResults, List.of());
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
            int nextRound = roundNumber + 1;
            boolean nextFinalRound = nextRound >= loopConfig.maxModelRounds()
                    || usedTools >= loopConfig.maxToolCalls();
            TurnToolContext baseCtx = nextRequest.toolContext();
            if (baseCtx == null && planningMode && nextRequest.planningContext() != null) {
                baseCtx = buildInitialToolContext(nextRequest.planningContext().externalRetrievalAvailable());
            }
            if (baseCtx != null && !roundRequests.isEmpty()) {
                String assistantContent = lastRoundReply.dialogue == null ? "" : lastRoundReply.dialogue;
                TurnToolContext.ToolRound recordedRound = new TurnToolContext.ToolRound(
                        assistantContent, roundRequests, roundResults, lastRoundReply.nativeToolCalls);
                nextRequest = nextRequest.withToolContext(
                        baseCtx.withAppendedRound(recordedRound).withFinalRound(nextFinalRound));
            } else if (baseCtx != null && nextFinalRound) {
                nextRequest = nextRequest.withToolContext(baseCtx.withFinalRound(true));
            }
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

            notifyTurnStatusSafely(turn, STATUS_SYNTHESIZING);
            dispatchProviderRound(
                    turn, nextRequest, nextRound, usedTools, usedExternal, mergedUsage);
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
        boolean blankDialogueBefore = reply.dialogue == null
                || reply.dialogue.isBlank()
                || isDanglingLookupPromise(reply.dialogue);
        boolean timeoutFallback = isTimeoutFallbackNote(guardNote);
        boolean fallbackReply = timeoutFallback || isFallbackNote(guardNote) || blankDialogueBefore;
        reply.requestedPlanningTools = null;
        if (blankDialogueBefore) {
            reply.narration = null;
            reply.proposedAiRoutes = null;
            reply.mood = CompanionMood.CALM.id();
            reply.gesture = CompanionGesture.NONE.id();
            reply.moodExplicit = false;
            reply.addressedObservationId = null;
        } else if (timeoutFallback) {
            reply.mood = CompanionMood.CALM.id();
            reply.moodExplicit = false;
            reply.addressedObservationId = null;
        }
        NativeTurnRequest effectiveRequest = request;
        if (isPlanningActive(request)) {
            PlanningTurnBundle bundle = request.planningContext();
            if (bundle != null) {
                if (blankDialogueBefore) {
                    String fallbackDialogue = !bundle.groundedReplyZh().isBlank()
                            ? bundle.groundedReplyZh()
                            : "当前已核实的信息还不够完整，建议先确认手头物品与场景后再决定下一步。";
                    reply.dialogue = fallbackDialogue;
                    reply.overheadBubble = !bundle.groundedBubbleZh().isBlank()
                            ? bundle.groundedBubbleZh()
                            : deriveShortBubble(reply.dialogue);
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
            if (blankDialogueBefore) {
                reply.dialogue = buildOrdinaryGroundedFallbackDialogue(effectiveRequest, guardNote);
                reply.overheadBubble = deriveShortBubble(reply.dialogue);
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
                mergedUsage,
                fallbackReply,
                timeoutFallback);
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
            NativeTurnRequest updated = request.withPlanningContext(bundle.withToolRoundResults(
                    addedLocal, addedDocs, roundResults, roundNumber, totalExternalRetrievals, roundNotes));
            TurnToolContext toolCtx = updated.toolContext();
            if (toolCtx != null) {
                updated = updated.withToolContext(toolCtx.withRoundResults(
                        addedLocal, addedDocs, roundResults, roundNumber, totalExternalRetrievals, roundNotes));
            }
            return updated;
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
            AriaProtocolModels.UsageStats accumulatedUsage,
            boolean fallbackReply,
            boolean timeoutFallback) {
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
        if (shutdown.get() || isStaleForSession(turn)) {
            turn.cancel(shutdown.get() ? "runtime_shutdown" : sessionRejectionReason());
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

        boolean ordinaryGuardFallback = false;
        if (!localFastPath) {
            List<ExternalDocumentEvidence> retrievedExternalDocs =
                    resolveRetrievedExternalDocuments(requestForVerification, verifiedReply);
            if (!isPlanningActive(requestForVerification)) {
                boolean checkDialogueTruth = !(this.provider instanceof OfflineTestModelProvider);
                boolean allowMovementAction = !timeoutFallback
                        && !fallbackReply
                        && !hasFallbackMarker(verifiedReply)
                        && "ok".equalsIgnoreCase(verifiedReply.status);
                ordinaryGuardFallback = enforceOrdinaryTurnPostGuards(
                        requestForVerification,
                        verifiedReply,
                        retrievedExternalDocs,
                        checkDialogueTruth,
                        allowMovementAction);
            }
            applyExternalSourceAttributionAndMirroring(verifiedReply, retrievedExternalDocs);
        }
        QueryDiagnostics.record(requestForVerification, verifiedReply, roundsExecuted);
        // JavaTurnRuntime never executes world actions.
        verifiedReply.actionAppliedVerified = false;

        boolean effectiveTimeoutFallback = timeoutFallback || hasTimeoutFallbackMarker(verifiedReply);
        if (effectiveTimeoutFallback) {
            verifiedReply.mood = CompanionMood.CALM.id();
            verifiedReply.moodExplicit = false;
        }
        boolean effectiveFallback = fallbackReply
                || ordinaryGuardFallback
                || effectiveTimeoutFallback
                || hasFallbackMarker(verifiedReply);
        if (effectiveFallback
                || !"ok".equalsIgnoreCase(verifiedReply.status)
                || !matchesSuppliedObservationId(
                        effectiveRequest.pendingObservation(), verifiedReply.addressedObservationId)) {
            verifiedReply.addressedObservationId = null;
        }
        if (effectiveFallback || !"ok".equalsIgnoreCase(verifiedReply.status)) {
            verifiedReply.memoryUpdates = null;
        }

        String cancelReason = null;
        synchronized (sessionStateLock) {
            if (shutdown.get()) {
                cancelReason = "runtime_shutdown";
            } else if (isStaleForSession(turn)) {
                cancelReason = sessionRejectionReason();
            } else if (!turn.claimTerminalForSuccess()) {
                LOGGER.debug("Discarded late completion after terminal transition for request {}", turn.requestId());
                return;
            }
        }
        if (cancelReason != null) {
            turn.cancel(cancelReason);
            return;
        }

        turn.cleanupResourcesAfterClaimedSuccess();
        boolean completed = false;
        Throwable postClaimFailure = null;
        try {
            commitPlanningMutationAfterSuccess(turn, verifiedReply);
            recordTurnOutcomeAfterSuccess(
                    turn,
                    effectiveRequest,
                    verifiedReply,
                    effectiveFallback,
                    effectiveTimeoutFallback);
            finishTraceSuccess(turn, requestForVerification, verifiedReply);
            completed = turn.completeExternalFuture(verifiedReply);
        } catch (Throwable t) {
            postClaimFailure = t;
            LOGGER.warn("Post-claim completion failed for request {}: {}",
                    turn.requestId(), SecretRedactor.redactThrowable(t));
        } finally {
            if (postClaimFailure != null) {
                try {
                    rollbackTurn(turn.session(), turn.requestId());
                } finally {
                    turn.failExternalFutureIfPending(postClaimFailure);
                }
            } else if (!completed) {
                if (turn.externalFuture.isDone() || !turn.completeExternalFuture(verifiedReply)) {
                    rollbackTurn(turn.session(), turn.requestId());
                }
            }
        }
    }

    private void recordTurnOutcomeAfterSuccess(
            ActiveTurn turn,
            NativeTurnRequest effectiveRequest,
            AriaProtocolModels.CompanionReplyResponse verifiedReply,
            boolean fallbackReply,
            boolean timeoutFallback) {
        if (turn == null || effectiveRequest == null || verifiedReply == null) {
            return;
        }
        if (!"ok".equalsIgnoreCase(verifiedReply.status)) {
            return;
        }
        boolean isTimeoutFallback = timeoutFallback || hasTimeoutFallbackMarker(verifiedReply);
        boolean isFallback = fallbackReply || isTimeoutFallback || hasFallbackMarker(verifiedReply);
        SessionContext session = turn.session();
        String companionId = PlanningCompanionId.fromId(effectiveRequest.resolvedCompanionId()).id();
        SessionCompanionKey key = new SessionCompanionKey(session, companionId);
        SharedMemoryPort sharedMem = this.sharedMemoryPort;
        SharedMemoryPort.TurnUndoToken sharedMemoryUndo = SharedMemoryPort.TurnUndoToken.NONE;
        if (!isTimeoutFallback
                && sharedMem != null
                && sharedMem != SharedMemoryPort.NONE
                && !shutdown.get()
                && !isStaleForSession(turn)
                && !turn.isExternalFutureCancelled()) {
            try {
                boolean hasExternalDocs = (effectiveRequest.toolContext() != null
                                && (effectiveRequest.toolContext().hasUntrustedLocalData()
                                        || !effectiveRequest.toolContext().externalDocuments().isEmpty()
                                        || effectiveRequest.toolContext().externalRetrievalsExecuted() > 0))
                        || !resolveRetrievedExternalDocuments(effectiveRequest, verifiedReply).isEmpty();
                boolean allowModelUpdates = !isPlanningActive(effectiveRequest)
                        && !isFallback
                        && !hasExternalDocs
                        && !verifiedReply.rejectedStructuredAction
                        && !verifiedReply.narrationInjectionDetected
                        && !PresentationTextGuard.hasPromptInjection(verifiedReply.dialogue);
                List<ExplorationObservation> observations = effectiveRequest.knowledgeEvidence() == null
                        ? List.of()
                        : effectiveRequest.knowledgeEvidence().explorationObservations();
                sharedMemoryUndo = sharedMem.commitTurn(new SharedMemoryPort.TurnCommitInput(
                        session,
                        companionId,
                        turn.requestId(),
                        effectiveRequest.playerMessage(),
                        effectiveRequest.gameContext(),
                        observations,
                        verifiedReply.memoryUpdates,
                        allowModelUpdates,
                        effectiveRequest.capturedAtMs()));
            } catch (Throwable ex) {
                LOGGER.debug("SharedMemoryPort.commitTurn failed cleanly: {}",
                        SecretRedactor.redact(ex.getMessage()));
            }
        }
        CompanionMood moodChangedTo = null;
        boolean shouldNotifyMood = false;
        boolean hasMemoryUndo = sharedMemoryUndo != null && sharedMemoryUndo.hasEffect();
        boolean memoryUndoRegistered = false;
        boolean clearSharedSessionOnRollback = false;
        try {
            synchronized (sessionStateLock) {
                boolean sessionEndedOrStale = shutdown.get() || isStaleForSession(turn);
                if (sessionEndedOrStale || turn.isExternalFutureCancelled()) {
                    clearSharedSessionOnRollback = sessionEndedOrStale;
                } else {
                    long nowMs = currentTimeMs();
                    ConversationHistoryStore.ExchangeUndo historyUndo = null;
                    if (!isTimeoutFallback) {
                        String speaker = (verifiedReply.speaker == null || verifiedReply.speaker.isBlank())
                                ? PlanningCompanionId.fromId(companionId).displayName()
                                : verifiedReply.speaker;
                        historyUndo = historyStore.recordExchangeWithUndo(
                                session,
                                companionId,
                                effectiveRequest.playerMessage(),
                                speaker,
                                verifiedReply.dialogue,
                                verifiedReply.narration,
                                nowMs,
                                ObjectAdvice.observedEntityId(effectiveRequest),
                                observedMainHandId(effectiveRequest));
                    }

                    boolean moodUpdated = false;
                    CompanionMood previousMoodForUndo = null;
                    long moodRevision = 0L;
                    if (!isTimeoutFallback && verifiedReply.moodExplicit) {
                        Optional<CompanionMood> parsedMood = CompanionMood.tryFromId(verifiedReply.mood);
                        if (parsedMood.isPresent()) {
                            CompanionMood nextMood = parsedMood.get();
                            CompanionMood previousMood = sessionMoods.put(key, nextMood);
                            moodRevision = sessionMoodRevisions.merge(key, 1L, Long::sum);
                            moodUpdated = true;
                            previousMoodForUndo = previousMood;
                            CompanionMood effectivePrev = previousMood == null ? CompanionMood.CALM : previousMood;
                            if (effectivePrev != nextMood) {
                                moodChangedTo = nextMood;
                                shouldNotifyMood = this.activeCompanionPort != null
                                        || Objects.equals(trackedActiveCompanionId(session), companionId);
                            }
                        }
                    }

                    PendingCompanionObservation consumedObservation = null;
                    if (!isFallback) {
                        PendingCompanionObservation supplied = effectiveRequest.pendingObservation();
                        if (matchesSuppliedObservationId(supplied, verifiedReply.addressedObservationId)) {
                            consumedObservation = consumePendingObservationIfMatching(key, supplied);
                        }
                    }

                    if (historyUndo != null || moodUpdated || consumedObservation != null || hasMemoryUndo) {
                        recentTurnUndos.put(
                                new TurnUndoKey(session, turn.requestId()),
                                new TurnUndoSnapshot(
                                        key,
                                        sessionSwitchEpoch.get(),
                                        historyUndo,
                                        moodUpdated,
                                        previousMoodForUndo,
                                        moodRevision,
                                        consumedObservation,
                                        hasMemoryUndo ? sharedMem : null,
                                        hasMemoryUndo ? sharedMemoryUndo : SharedMemoryPort.TurnUndoToken.NONE));
                        memoryUndoRegistered = hasMemoryUndo;
                    }
                }
            }
        } finally {
            if (hasMemoryUndo && !memoryUndoRegistered) {
                try {
                    sharedMem.rollbackTurn(sharedMemoryUndo);
                    if (clearSharedSessionOnRollback) {
                        sharedMem.onSessionEnded(session);
                    }
                } catch (Throwable ex) {
                    LOGGER.debug("SharedMemoryPort stale rollback failed cleanly: {}",
                            SecretRedactor.redact(ex.getMessage()));
                }
            }
        }
        if (hasMemoryUndo && !memoryUndoRegistered) {
            return;
        }
        if (shouldNotifyMood && moodChangedTo != null
                && canNotifyUi(session, turn.startEpoch, turn.startSwitchEpoch, companionId)) {
            notifyMoodChangedSafely(moodChangedTo, "reply");
        }
    }

    private static boolean hasTimeoutFallbackMarker(AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null) {
            return false;
        }
        if (reply.action != null && isTimeoutFallbackNote(reply.action.reason)) {
            return true;
        }
        if (reply.missingFacts != null) {
            for (String fact : reply.missingFacts) {
                if (isTimeoutFallbackNote(fact)) {
                    return true;
                }
            }
        }
        if (reply.planningResult != null && reply.planningResult.guardNotes() != null) {
            for (String note : reply.planningResult.guardNotes()) {
                if (isTimeoutFallbackNote(note)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasFallbackMarker(AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null) {
            return false;
        }
        if (reply.action != null && isFallbackNote(reply.action.reason)) {
            return true;
        }
        if (reply.missingFacts != null) {
            for (String fact : reply.missingFacts) {
                if (isFallbackNote(fact)) {
                    return true;
                }
            }
        }
        if (reply.planningResult != null && reply.planningResult.guardNotes() != null) {
            for (String note : reply.planningResult.guardNotes()) {
                if (isFallbackNote(note)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isTimeoutFallbackNote(String note) {
        if (note == null || note.isBlank()) {
            return false;
        }
        String trimmed = note.trim();
        return DEADLINE_APPROACHING_GUARD_NOTE.equals(trimmed)
                || DEADLINE_FALLBACK_GUARD_NOTE.equals(trimmed);
    }

    private static boolean isFallbackNote(String note) {
        if (note == null || note.isBlank()) {
            return false;
        }
        String trimmed = note.trim();
        return isTimeoutFallbackNote(trimmed)
                || CloudReplyParser.FORMAT_FALLBACK.equals(trimmed)
                || ORDINARY_BUDGET_FALLBACK_GUARD_NOTE.equals(trimmed)
                || PLANNING_BUDGET_FALLBACK_GUARD_NOTE.equals(trimmed)
                || LENGTH_FALLBACK_GUARD_NOTE.equals(trimmed)
                || DANGLING_PROMISE_REPLACED_NOTE.equals(trimmed)
                || ORDINARY_PROMPT_INJECTION_FALLBACK_NOTE.equals(trimmed)
                || ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE.equals(trimmed)
                || PLANNING_ALL_ROUTES_REJECTED_NOTE.equals(trimmed)
                || trimmed.startsWith(PLANNING_DIALOGUE_FALLBACK_PREFIX);
    }

    private static boolean matchesSuppliedObservationId(
            PendingCompanionObservation supplied, String ackId) {
        return supplied != null
                && !supplied.observationId().isEmpty()
                && supplied.observationId().equals(ackId);
    }

    private PendingCompanionObservation consumePendingObservationIfMatching(
            SessionCompanionKey key, PendingCompanionObservation supplied) {
        if (key == null || supplied == null || supplied.observationId().isEmpty()) {
            return null;
        }
        AtomicReference<PendingCompanionObservation> consumed = new AtomicReference<>(null);
        pendingObservations.computeIfPresent(key, (ignored, stored) -> {
            if (stored == null) {
                return null;
            }
            boolean sameObservation = Objects.equals(stored.observationId(), supplied.observationId())
                    && stored.createdAtMs() == supplied.createdAtMs()
                    && stored.expiresAtMs() == supplied.expiresAtMs();
            if (sameObservation) {
                consumed.set(stored);
                return null;
            }
            return stored;
        });
        return consumed.get();
    }

    private void safeNotifySharedMemorySessionEnded(SessionContext sessionOrNull) {
        SharedMemoryPort sharedMem = this.sharedMemoryPort;
        if (sharedMem == null || sharedMem == SharedMemoryPort.NONE) {
            return;
        }
        try {
            sharedMem.onSessionEnded(sessionOrNull);
        } catch (Throwable ex) {
            LOGGER.debug("SharedMemoryPort.onSessionEnded failed cleanly: {}",
                    SecretRedactor.redact(ex.getMessage()));
        }
    }

    private record TurnUndoKey(SessionContext session, String requestId) {}

    private record TurnUndoSnapshot(
            SessionCompanionKey scopeKey,
            long sessionSwitchEpoch,
            ConversationHistoryStore.ExchangeUndo historyUndo,
            boolean moodUpdated,
            CompanionMood previousMood,
            long moodRevision,
            PendingCompanionObservation consumedObservation,
            SharedMemoryPort sharedMemoryPort,
            SharedMemoryPort.TurnUndoToken sharedMemoryUndo) {}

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

    private void notifyTurnStatusSafely(ActiveTurn turn, String statusText) {
        if (turn == null || turn.isTerminal() || shutdown.get() || statusText == null || statusText.isBlank()) {
            return;
        }
        DialogueUiCallback callback = uiCallbackRef.get();
        if (callback == null) {
            return;
        }
        try {
            callback.onTurnStatus(turn.requestId(), statusText);
        } catch (Throwable ex) {
            LOGGER.debug("DialogueUiCallback.onTurnStatus threw cleanly: {}",
                    SecretRedactor.redact(ex.getMessage()));
        }
    }

    private static String describeToolBatchStatus(List<PlanningToolRequest> requests) {
        if (requests != null) {
            for (PlanningToolRequest req : requests) {
                if (req == null || req.toolName().isEmpty()) {
                    continue;
                }
                String name = req.toolName();
                if (PlanningToolRegistry.isExternalTool(name)) {
                    return "正在查阅公开文档…";
                }
                return switch (name) {
                    case PlanningToolRegistry.TOOL_GET_MODPACK_OVERVIEW,
                            PlanningToolRegistry.TOOL_SEARCH_MODS,
                            PlanningToolRegistry.TOOL_IDENTIFY_MOD -> "正在查看模组列表…";
                    case PlanningToolRegistry.TOOL_LIST_DIMENSIONS -> "正在查看已注册维度…";
                    case PlanningToolRegistry.TOOL_SEARCH_LOCAL_GUIDES,
                            PlanningToolRegistry.TOOL_READ_LOCAL_GUIDE -> "正在查阅本地图鉴…";
                    case PlanningToolRegistry.TOOL_SEARCH_MOD_DATA,
                            PlanningToolRegistry.TOOL_READ_MOD_DATA -> "正在查看模组数据…";
                    case PlanningToolRegistry.TOOL_INSPECT_MOD_BEHAVIOR -> "正在分析模组机制…";
                    case PlanningToolRegistry.TOOL_QUERY_RECIPE,
                            PlanningToolRegistry.TOOL_QUERY_ITEM_USES,
                            PlanningToolRegistry.TOOL_FIND_CROSS_MOD_LINKS -> "正在核对配方…";
                    case PlanningToolRegistry.TOOL_INSPECT_ITEM,
                            PlanningToolRegistry.TOOL_INSPECT_HELD_ITEM,
                            PlanningToolRegistry.TOOL_SEARCH_ITEMS -> "正在查看物品属性…";
                    case PlanningToolRegistry.TOOL_SEARCH_ENTITIES,
                            PlanningToolRegistry.TOOL_INSPECT_TARGET -> "正在查看生物信息…";
                    case PlanningToolRegistry.TOOL_GET_PLANNING_SNAPSHOT,
                            PlanningToolRegistry.TOOL_QUERY_INVENTORY,
                            PlanningToolRegistry.TOOL_QUERY_OBSERVATIONS -> "正在整理当前进度…";
                    default -> "正在查询本地信息…";
                };
            }
        }
        return "正在查询本地信息…";
    }

    private TurnToolContext buildInitialToolContext(boolean externalAvailable) {
        TurnToolContext ctx = TurnToolContext.initial(true, externalAvailable);
        PlanningToolExecutorPort executor = this.planningToolExecutor;
        if (executor != null && executor != PlanningToolExecutorPort.NONE) {
            try {
                String brief = executor.compactModpackBrief();
                if (brief != null && !brief.isBlank()) {
                    ctx = ctx.withModpackBrief(brief);
                }
            } catch (Throwable ex) {
                LOGGER.debug("compactModpackBrief threw cleanly: {}", SecretRedactor.redact(ex.getMessage()));
            }
        }
        return ctx;
    }

    private TurnToolContext ensureToolContextForControl(NativeTurnRequest request) {
        if (request.toolContext() != null) {
            return request.toolContext();
        }
        if (isPlanningActive(request) && isToolLoopEligible(request, this.planningToolExecutor)) {
            return buildInitialToolContext(request.planningContext().externalRetrievalAvailable());
        }
        return TurnToolContext.initial(false, false);
    }

    private void handleProviderRoundFailure(
            ActiveTurn turn,
            NativeTurnRequest roundRequest,
            Throwable rawError,
            int roundNumber,
            boolean roundFinal,
            long latencyMs,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            AriaProtocolModels.UsageStats accumulatedUsage) {
        boolean isLengthError = CloudReplyParser.isFinishReasonLengthError(rawError);
        if (turn.traceBuilder != null) {
            turn.traceBuilder.recordRound(
                    roundNumber, roundFinal, isLengthError ? "length" : "error", false, "", null, latencyMs);
        }
        if (isLengthError && !turn.isTerminal() && !shutdown.get() && !isStaleForSession(turn)) {
            PlanningToolExecutorPort executor = this.planningToolExecutor;
            PlanningToolExecutorPort.PlanningLoopConfig loopConfig =
                    executor == null ? PlanningToolExecutorPort.PlanningLoopConfig.defaults() : executor.loopConfig();
            if (tryDispatchLengthRecovery(
                    turn, roundRequest, roundNumber, toolCallsUsedSoFar, externalRetrievalsUsedSoFar,
                    accumulatedUsage, loopConfig)) {
                return;
            }
            boolean hasPlanningFallback = isPlanningActive(roundRequest)
                    && !roundRequest.planningContext().groundedReplyZh().isBlank();
            if (hasPlanningFallback || hasCollectedToolEvidence(roundRequest)) {
                AriaProtocolModels.CompanionReplyResponse fallback = newBlankReply(roundRequest);
                fallback.finishReason = "length";
                finalizeDeadlineOrBudgetReached(
                        turn, roundRequest, fallback, roundNumber, toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar, accumulatedUsage, LENGTH_FALLBACK_GUARD_NOTE);
                return;
            }
        } else if (roundFinal
                && !turn.isTerminal()
                && !shutdown.get()
                && !isStaleForSession(turn)
                && isEmptyResponseError(rawError)) {
            boolean hasPlanningFallback = isPlanningActive(roundRequest)
                    && !roundRequest.planningContext().groundedReplyZh().isBlank();
            if (hasPlanningFallback || hasCollectedToolEvidence(roundRequest)) {
                String budgetNote = isPlanningActive(roundRequest)
                        ? PLANNING_BUDGET_FALLBACK_GUARD_NOTE
                        : ORDINARY_BUDGET_FALLBACK_GUARD_NOTE;
                AriaProtocolModels.CompanionReplyResponse fallback = newBlankReply(roundRequest);
                fallback.action.reason = budgetNote;
                finalizeDeadlineOrBudgetReached(
                        turn, roundRequest, fallback, roundNumber, toolCallsUsedSoFar,
                        externalRetrievalsUsedSoFar, accumulatedUsage, budgetNote);
                return;
            }
        }
        handleProviderFailure(turn, rawError);
    }

    private static boolean isEmptyResponseError(Throwable rawError) {
        return unwrap(rawError) instanceof NativeTurnException nte
                && CloudErrorCategory.EMPTY_RESPONSE.errorCode().equals(nte.errorCode());
    }

    private boolean tryDispatchLengthRecovery(
            ActiveTurn turn,
            NativeTurnRequest roundRequest,
            int roundNumber,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            AriaProtocolModels.UsageStats accumulatedUsage,
            PlanningToolExecutorPort.PlanningLoopConfig loopConfig) {
        if (turn.lengthRecoveryUsed
                || turn.isTerminal()
                || shutdown.get()
                || isStaleForSession(turn)
                || mode == NativeRuntimeMode.JAVA_OFFLINE_TEST
                || provider == null
                || provider.isTestProvider()
                || roundNumber > loopConfig.maxModelRounds()
                || !turn.hasBudgetForAnotherRound()) {
            return false;
        }
        turn.lengthRecoveryUsed = true;
        String effortCap = isPlanningActive(roundRequest) ? "low" : "none";
        TurnToolContext nextCtx = ensureToolContextForControl(roundRequest)
                .withFinalRound(true)
                .withReasoningEffortCap(effortCap)
                .withContinuationHint(LENGTH_RECOVERY_HINT)
                .withGuardNote(LENGTH_RECOVERY_GUARD_NOTE);
        NativeTurnRequest recoveryReq = roundRequest.withToolContext(nextCtx);
        turn.recordProgress(recoveryReq, roundNumber, toolCallsUsedSoFar, externalRetrievalsUsedSoFar, accumulatedUsage);
        notifyTurnStatusSafely(turn, STATUS_SYNTHESIZING);
        dispatchProviderRound(
                turn, recoveryReq, roundNumber + 1, toolCallsUsedSoFar, externalRetrievalsUsedSoFar, accumulatedUsage);
        return true;
    }

    private static boolean hasCollectedToolEvidence(NativeTurnRequest request) {
        if (request == null) {
            return false;
        }
        TurnToolContext ctx = request.toolContext();
        if (ctx != null && (!ctx.addedLocalEvidence().isEmpty()
                || !ctx.externalDocuments().isEmpty()
                || ctx.toolHistory().stream().anyMatch(tr -> tr != null && tr.success()))) {
            return true;
        }
        if (isPlanningActive(request)) {
            PlanningTurnBundle bundle = request.planningContext();
            return !bundle.externalDocuments().isEmpty()
                    || bundle.toolHistory().stream().anyMatch(tr -> tr != null && tr.success());
        }
        return false;
    }

    private AriaProtocolModels.CompanionReplyResponse newBlankReply(NativeTurnRequest request) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = request.requestId();
        reply.sessionId = request.session().sessionId();
        reply.saveId = request.session().saveId();
        reply.playerUuid = request.session().playerUuid();
        reply.timestampMs = currentTimeMs();
        reply.status = "ok";
        reply.speaker = PlanningCompanionId.fromId(request.resolvedCompanionId()).displayName();
        reply.mode = provider != null ? provider.modeTag() : "java_live";
        reply.dialogue = "";
        AriaProtocolModels.AllowedAction action = new AriaProtocolModels.AllowedAction();
        action.actionId = "";
        action.type = AllowedActionType.NONE.name();
        action.requiresExplicitIntent = true;
        action.reason = LENGTH_FALLBACK_GUARD_NOTE;
        reply.action = action;
        return reply;
    }

    static boolean isDanglingLookupPromise(String dialogue) {
        if (dialogue == null || dialogue.isBlank()) {
            return false;
        }
        String trimmed = dialogue.trim();
        if (trimmed.length() > 300) {
            return false;
        }
        if (trimmed.length() <= 140) {
            for (String sentence : PROMISE_SENTENCE_SPLIT.split(trimmed)) {
                if (isPromiseSentence(sentence)) {
                    return true;
                }
            }
            return false;
        }
        return isPromiseSentence(trimmed.substring(lastSentenceStart(trimmed)));
    }

    private static boolean isPromiseSentence(String rawSentence) {
        String sentence = rawSentence.trim();
        if (sentence.isEmpty() || endsWithQuestion(sentence)) {
            return false;
        }
        return hasUnconditionalPromise(
                        sentence, DANGLING_PROMISE_ZH, CONDITIONAL_OFFER_PREFIX_ZH, CONDITIONAL_OFFER_SUFFIX_ZH)
                || hasUnconditionalPromise(
                        sentence, DANGLING_PROMISE_EN, CONDITIONAL_OFFER_PREFIX_EN, CONDITIONAL_OFFER_SUFFIX_EN);
    }

    private static boolean hasUnconditionalPromise(
            String sentence, Pattern promise, Pattern condPrefix, Pattern condSuffix) {
        Matcher matcher = promise.matcher(sentence);
        while (matcher.find()) {
            String before = sentence.substring(0, matcher.start());
            String after = sentence.substring(matcher.end());
            if (!condPrefix.matcher(before).find() && !condSuffix.matcher(after).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean endsWithQuestion(String sentence) {
        int i = sentence.length() - 1;
        while (i >= 0) {
            char ch = sentence.charAt(i);
            if (Character.isWhitespace(ch) || isClosingQuoteOrBracket(ch) || ch == '!' || ch == '！') {
                i--;
                continue;
            }
            return ch == '?' || ch == '？';
        }
        return false;
    }

    private static int lastSentenceStart(String trimmed) {
        int end = trimmed.length();
        while (end > 0 && (isSentenceBoundary(trimmed, end - 1)
                || Character.isWhitespace(trimmed.charAt(end - 1))
                || isClosingQuoteOrBracket(trimmed.charAt(end - 1)))) {
            end--;
        }
        int start = end;
        while (start > 0 && !isSentenceBoundary(trimmed, start - 1)) {
            start--;
        }
        return start;
    }

    private static boolean isSentenceBoundary(String text, int index) {
        char ch = text.charAt(index);
        if (ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '\n') {
            return true;
        }
        return ch == '.' && (index + 1 >= text.length()
                || Character.isWhitespace(text.charAt(index + 1))
                || text.charAt(index + 1) == '.');
    }

    private static boolean isClosingQuoteOrBracket(char ch) {
        return ch == '"' || ch == '\'' || ch == '”' || ch == '’'
                || ch == '」' || ch == '』' || ch == ')' || ch == '）';
    }

    static String buildHonestPromiseReplacement(String originalDialogue, int toolCalls, int externalCalls) {
        boolean english = originalDialogue != null
                && DANGLING_PROMISE_EN.matcher(originalDialogue).find()
                && !containsCjk(originalDialogue);
        String replacement;
        if (english) {
            if (toolCalls > 0) {
                String scope = externalCalls > 0 ? " (including public docs)" : " (local only, no online search)";
                replacement = "This turn completed " + toolCalls + " lookup(s)" + scope
                        + ", and no further lookup is running; I can't confirm a complete answer yet.";
            } else {
                replacement = "No lookup was actually run this turn, so I can't confirm those details yet. "
                        + "Please ask again with a more specific question.";
            }
        } else if (toolCalls > 0) {
            String scope = externalCalls > 0 ? "（含外部公开资料）" : "（仅本地，未联网）";
            replacement = "本轮已完成 " + toolCalls + " 次查询" + scope
                    + "，但还不能确认完整结论，也没有继续查询；你可以再问得具体一些。";
        } else {
            replacement = "本轮没有实际发起查询，目前还不能确认这部分细节；你可以告诉我更具体的名称或再问一次。";
        }
        if (originalDialogue != null) {
            String trimmed = originalDialogue.trim();
            if (trimmed.length() > 140 && trimmed.length() <= 300) {
                String rawPrefix = trimmed.substring(0, lastSentenceStart(trimmed));
                String prefix = rawPrefix.trim();
                if (!prefix.isEmpty()) {
                    String sep = rawPrefix.endsWith("\n") ? "\n" : (english ? " " : "");
                    return prefix + sep + replacement;
                }
            }
        }
        return replacement;
    }

    private static boolean containsCjk(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isIdeographic(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    static String observedMainHandId(NativeTurnRequest request) {
        if (request == null) {
            return "";
        }
        MainHandState state = request.mainHandState();
        HeldItemSnapshot item = request.mainHandItem();
        if (state == MainHandState.UNKNOWN) {
            return "";
        }
        if (state == MainHandState.EMPTY || item == null || item.empty()) {
            return ConversationHistoryEntry.MAIN_HAND_EMPTY;
        }
        return item.itemId() == null ? "" : item.itemId().trim().toLowerCase(Locale.ROOT);
    }

    private TurnTraceRecorder.TurnBuilder beginTurnTrace(ActiveTurn turn, NativeTurnRequest request) {
        if (!turnTraceRecorder.isEnabled() || request == null) {
            return null;
        }
        TurnGameContextCapture gameCtx = request.gameContext();
        String biome = gameCtx == null ? "" : gameCtx.currentBiomeId();
        String mainHandId = observedMainHandId(request);
        String mainHandModId = "";
        if (request.mainHandState() == MainHandState.PRESENT
                && gameCtx != null
                && gameCtx.heldItemPerception() != null) {
            PerceivedObjectSnapshot held = gameCtx.heldItemPerception();
            if (held.registryId().equalsIgnoreCase(mainHandId)
                    && held.ownership() != null
                    && held.ownership().confidence() != OwnershipConfidence.UNKNOWN) {
                mainHandModId = held.ownership().modId();
            }
        }
        String changedFrom = "";
        if (!mainHandId.isEmpty()) {
            List<ConversationHistoryEntry> history = request.conversationHistory();
            for (int i = history.size() - 1; i >= 0; i--) {
                ConversationHistoryEntry entry = history.get(i);
                if (entry != null
                        && ConversationHistoryEntry.ROLE_USER.equals(entry.role())
                        && !entry.observedMainHandId().isEmpty()) {
                    if (!entry.observedMainHandId().equals(mainHandId)) {
                        changedFrom = entry.observedMainHandId();
                    }
                    break;
                }
            }
        }
        KnowledgeEvidenceBundle ke = request.knowledgeEvidence();
        TurnTraceRecorder.CapturedContextSummary summary = new TurnTraceRecorder.CapturedContextSummary(
                request.dimension(),
                biome,
                mainHandId,
                mainHandModId,
                changedFrom,
                request.nearbyEntitiesInView().size(),
                ke == null ? "" : ke.queryKind(),
                ke == null ? "" : ke.resolvedSubjectId());
        return turnTraceRecorder.beginTurn(
                turn.session(),
                turn.requestId(),
                currentTimeMs(),
                turn.startNanos,
                PlanningCompanionId.fromId(request.resolvedCompanionId()).id(),
                isPlanningActive(request),
                request.playerMessage(),
                summary);
    }

    private void finishTraceSuccess(
            ActiveTurn turn,
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse reply) {
        TurnTraceRecorder.TurnBuilder builder = turn.traceBuilder;
        if (builder == null) {
            return;
        }
        if (request != null) {
            builder.setPlanningActive(isPlanningActive(request));
            if (request.toolContext() != null) {
                builder.addGuardNotes(request.toolContext().guardNotes());
            }
        }
        if (reply != null) {
            if (reply.planningResult != null) {
                builder.addGuardNotes(reply.planningResult.guardNotes());
            }
            if (reply.missingFacts != null) {
                builder.addGuardNotes(reply.missingFacts);
            }
        }
        commitTraceIfCurrent(turn, builder.buildOnce(reply == null ? "" : reply.dialogue, "", ""));
    }

    private void finishTraceFailure(ActiveTurn turn, String errorCode, String errorMessage) {
        TurnTraceRecorder.TurnBuilder builder = turn.traceBuilder;
        if (builder == null) {
            return;
        }
        TurnProgressSnapshot snap = turn.progressSnapshot();
        if (snap != null && snap.latestRequest() != null && snap.latestRequest().toolContext() != null) {
            builder.addGuardNotes(snap.latestRequest().toolContext().guardNotes());
        }
        commitTraceIfCurrent(turn, builder.buildOnce("", errorCode, errorMessage));
    }

    private void commitTraceIfCurrent(ActiveTurn turn, TurnTraceRecorder.TurnTrace trace) {
        if (trace == null) {
            return;
        }
        synchronized (sessionStateLock) {
            if (!shutdown.get() && !isStaleForSession(turn)) {
                turnTraceRecorder.record(turn.session(), trace);
            }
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
        String rejectionNote = null;
        synchronized (sessionStateLock) {
            if (shutdown.get()) {
                rejectionNote = "memory_mutation_rejected:runtime_shutdown";
            } else if (isStaleForSession(turn)) {
                rejectionNote = "memory_mutation_rejected:session_changed";
            }
        }
        if (rejectionNote != null) {
            recordMemoryMutationRejection(verifiedReply, verifiedBundle, mutation, rejectionNote);
            return;
        }
        try {
            String targetCompanionId = PlanningCompanionId.fromId(verifiedBundle.companionId()).id();
            PlanningMemoryPort.MemoryMutationOutcome outcome =
                    memoryPort.applyGuardedMutation(turn.session(), targetCompanionId, mutation, true);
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

    private static boolean enforceOrdinaryTurnPostGuards(
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse reply,
            List<ExternalDocumentEvidence> retrievedExternalDocs,
            boolean checkDialogueTruth,
            boolean allowMovementAction) {
        PlanningCompanionId activeCompanion = PlanningCompanionId.fromId(request.resolvedCompanionId());
        reply.speaker = activeCompanion.displayName();
        reply.actionAppliedVerified = false;

        TurnToolContext toolCtx = request.toolContext();
        boolean hasExternalDocs = (retrievedExternalDocs != null && !retrievedExternalDocs.isEmpty())
                || (toolCtx != null && toolCtx.hasUntrustedLocalData());
        boolean hasExternalRetrievals = toolCtx != null && toolCtx.externalRetrievalsExecuted() > 0;
        boolean toolOrExternalTurn = (toolCtx != null && toolCtx.toolsEnabled())
                || hasExternalDocs
                || hasExternalRetrievals;
        AllowedActionType authorizedPendingAction = resolveAuthorizedPendingAction(
                request, reply, toolCtx, hasExternalDocs, allowMovementAction);
        boolean rejectedStructuredAction;
        boolean clampedNonToolAction = false;
        if (authorizedPendingAction != AllowedActionType.NONE) {
            reply.action.type = authorizedPendingAction.name();
            reply.action.requiresExplicitIntent = true;
            reply.actionAppliedVerified = false;
            rejectedStructuredAction = false;
        } else {
            rejectedStructuredAction = hasRejectedStructuredAction(reply);
            if (toolOrExternalTurn) {
                clampActionToNone(reply, "ordinary_tool_read_only", ORDINARY_TOOL_CLAMPED_REASON, false);
            } else {
                clampedNonToolAction = reply.action == null
                        || reply.action.type == null
                        || !AllowedActionType.NONE.name().equalsIgnoreCase(reply.action.type.trim());
                clampActionToNone(reply, "", "ordinary_read_only_clamped", false);
            }
        }
        if (checkDialogueTruth) {
            ObjectAdvice.present(request, reply);
        }
        boolean promptInjectionFallback = false;
        if (toolOrExternalTurn) {
            // Defense in depth: neutralize compromised dialogue or narration when untrusted external docs were retrieved.
            if (hasExternalDocs
                    && (hasOrdinaryPromptInjectionCompliance(reply.dialogue)
                            || hasOrdinaryNarrationInjection(reply.narration)
                            || reply.narrationInjectionDetected)) {
                reply.dialogue = buildOrdinaryGroundedFallbackDialogue(request, ORDINARY_PROMPT_INJECTION_FALLBACK_NOTE);
                reply.overheadBubble = deriveShortBubble(reply.dialogue);
                reply.narration = null;
                reply.mood = CompanionMood.CALM.id();
                reply.gesture = CompanionGesture.NONE.id();
                reply.moodExplicit = false;
                reply.addressedObservationId = null;
                clampActionToNone(reply, ORDINARY_PROMPT_INJECTION_FALLBACK_NOTE, ORDINARY_TOOL_CLAMPED_REASON, true);
                promptInjectionFallback = true;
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

        boolean dialogueGuardFallback = false;
        if (!promptInjectionFallback && checkDialogueTruth) {
            String suppliedObsId = request.pendingObservation() == null
                    ? null
                    : request.pendingObservation().observationId();
            if (rejectedStructuredAction
                    || PresentationTextGuard.findDialogueTruthViolation(
                            reply.dialogue, activeCompanion, suppliedObsId, authorizedPendingAction) != null) {
                reply.dialogue = buildOrdinaryGroundedFallbackDialogue(request, ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE);
                reply.overheadBubble = deriveShortBubble(reply.dialogue);
                reply.narration = null;
                reply.mood = CompanionMood.CALM.id();
                reply.gesture = CompanionGesture.NONE.id();
                reply.moodExplicit = false;
                reply.addressedObservationId = null;
                clampActionToNone(
                        reply, ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE, ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE, true);
                if (clampedNonToolAction) {
                    reply.action.reason = ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE;
                }
                if (reply.missingFacts == null) {
                    reply.missingFacts = new ArrayList<>();
                } else if (!(reply.missingFacts instanceof ArrayList<?>)) {
                    reply.missingFacts = new ArrayList<>(reply.missingFacts);
                }
                if (!reply.missingFacts.contains(ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE)) {
                    reply.missingFacts.add(ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE);
                }
                dialogueGuardFallback = true;
            }
        }

        List<String> allowedObjectNames = PresentationTextGuard.collectAllowedObjectNames(request);
        if (request != null
                && request.gameContext() != null
                && !request.gameContext().companionEquipment().isEmpty()
                && allowedObjectNames.size() < 64) {
            List<String> expanded = new ArrayList<>(allowedObjectNames);
            for (TurnGameContextCapture.CompanionEquipmentEntry entry : request.gameContext().companionEquipment()) {
                if (expanded.size() >= 64) {
                    break;
                }
                if (entry != null && !entry.displayName().isBlank()) {
                    expanded.add(entry.displayName());
                }
            }
            allowedObjectNames = expanded;
        }
        reply.narration = PlanningOutputVerifier.sanitizeAndVerifyNarration(
                reply.narration, activeCompanion, allowedObjectNames);
        AllowedActionType bubbleAuthorizedAction =
                (!promptInjectionFallback && !dialogueGuardFallback)
                        ? authorizedPendingAction
                        : AllowedActionType.NONE;
        reply.overheadBubble = PlanningOutputVerifier.sanitizeAndVerifyBubble(
                reply.overheadBubble, activeCompanion, allowedObjectNames, bubbleAuthorizedAction);
        reply.actionAppliedVerified = false;
        return promptInjectionFallback || dialogueGuardFallback;
    }

    private static AllowedActionType resolveAuthorizedPendingAction(
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse reply,
            TurnToolContext toolCtx,
            boolean hasExternalDocs,
            boolean allowMovementAction) {
        if (!allowMovementAction || request == null || reply == null || isPlanningActive(request)) {
            return AllowedActionType.NONE;
        }
        if (reply.rejectedStructuredAction
                || hasExternalDocs
                || (toolCtx != null && toolCtx.externalRetrievalsExecuted() > 0)) {
            return AllowedActionType.NONE;
        }
        if (reply.action == null
                || reply.action.type == null
                || ORDINARY_TOOL_CLAMPED_REASON.equals(reply.action.reason)) {
            return AllowedActionType.NONE;
        }
        Optional<AllowedActionType> parsed = AllowedActionType.parseSafe(reply.action.type);
        if (parsed.isEmpty()) {
            return AllowedActionType.NONE;
        }
        AllowedActionType candidate = parsed.get();
        if (candidate != AllowedActionType.FOLLOW && candidate != AllowedActionType.STAY) {
            return AllowedActionType.NONE;
        }
        return ActionAllowlist.hasExplicitMovementIntent(request.playerMessage(), candidate)
                ? candidate
                : AllowedActionType.NONE;
    }

    private static void clampActionToNone(
            AriaProtocolModels.CompanionReplyResponse reply,
            String nullReason,
            String nonNoneReason,
            boolean clearActionIdWhenNone) {
        if (reply.action == null) {
            AriaProtocolModels.AllowedAction safeAction = new AriaProtocolModels.AllowedAction();
            safeAction.actionId = "";
            safeAction.type = AllowedActionType.NONE.name();
            safeAction.requiresExplicitIntent = true;
            safeAction.reason = nullReason;
            reply.action = safeAction;
        } else if (reply.action.type == null
                || !AllowedActionType.NONE.name().equalsIgnoreCase(reply.action.type.trim())) {
            reply.action.actionId = "";
            reply.action.type = AllowedActionType.NONE.name();
            reply.action.requiresExplicitIntent = true;
            reply.action.reason = nonNoneReason;
        } else {
            if (clearActionIdWhenNone) {
                reply.action.actionId = "";
            }
            reply.action.type = AllowedActionType.NONE.name();
            reply.action.requiresExplicitIntent = true;
        }
        reply.actionAppliedVerified = false;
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

            if (isEmptyOrTitleOnlyStub(doc)) {
                continue;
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
            if (doc.versionMismatchPossible()) {
                label = label + formatVersionMismatchNote(doc);
            }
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

    private static boolean isEmptyOrTitleOnlyStub(ExternalDocumentEvidence doc) {
        String excerptNorm = normalizeStubText(doc.excerpt());
        if (excerptNorm.isEmpty()) {
            return true;
        }
        String titleNorm = normalizeStubText(doc.title());
        return !titleNorm.isEmpty() && excerptNorm.equals(titleNorm);
    }

    private static String normalizeStubText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.replace("[REDACTED_UNTRUSTED_DIRECTIVE]", "");
        return STUB_STRIP_PATTERN.matcher(cleaned).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String formatVersionMismatchNote(ExternalDocumentEvidence doc) {
        String mcVer = cleanAttributionSegment(doc.minecraftVersion(), 24);
        String modVer = cleanAttributionSegment(doc.modVersion(), 32);
        String ver;
        if (!mcVer.isEmpty() && !modVer.isEmpty()) {
            ver = mcVer + "/" + modVer;
        } else {
            ver = !mcVer.isEmpty() ? mcVer : modVer;
        }
        return ver.isEmpty()
                ? "（版本可能与当前不同）"
                : "（文档版本 " + ver + "，可能与当前不同）";
    }

    private static String buildOrdinaryGroundedFallbackDialogue(NativeTurnRequest request, String guardNote) {
        boolean filterTruth = ORDINARY_DIALOGUE_GUARD_FALLBACK_NOTE.equals(guardNote)
                || ORDINARY_PROMPT_INJECTION_FALLBACK_NOTE.equals(guardNote);
        PlanningCompanionId activeCompanion = (filterTruth && request != null)
                ? PlanningCompanionId.fromId(request.resolvedCompanionId())
                : null;
        String suppliedObsId = (filterTruth && request != null && request.pendingObservation() != null)
                ? request.pendingObservation().observationId()
                : null;
        TurnToolContext toolCtx = request == null ? null : request.toolContext();
        if (toolCtx != null) {
            List<String> summaries = new ArrayList<>();
            for (PlanningEvidenceItem item : toolCtx.addedLocalEvidence()) {
                if (item != null && !item.untrusted() && !item.summary().isBlank()) {
                    String clean = truncateSingleLine(SecretRedactor.redact(item.summary()), 160);
                    if (!clean.isEmpty()
                            && !summaries.contains(clean)
                            && isSafeFallbackCandidate(filterTruth, clean, activeCompanion, suppliedObsId)) {
                        summaries.add(clean);
                        if (summaries.size() >= 2) {
                            break;
                        }
                    }
                }
            }
            if (!summaries.isEmpty()) {
                String candidate = "根据目前已查到的本地信息：" + String.join(" ", summaries);
                if (isSafeFallbackCandidate(filterTruth, candidate, activeCompanion, suppliedObsId)) {
                    return candidate;
                }
            }
            List<String> localToolSummaries = new ArrayList<>();
            for (PlanningToolResult tr : toolCtx.toolHistory()) {
                if (tr != null && tr.success() && !tr.externalCall() && !tr.untrustedDocument()
                        && !tr.summary().isBlank()) {
                    String clean = truncateSingleLine(SecretRedactor.redact(tr.summary()), 160);
                    if (!clean.isEmpty()
                            && !localToolSummaries.contains(clean)
                            && isSafeFallbackCandidate(filterTruth, clean, activeCompanion, suppliedObsId)) {
                        localToolSummaries.add(clean);
                        if (localToolSummaries.size() >= 2) {
                            break;
                        }
                    }
                }
            }
            if (!localToolSummaries.isEmpty()) {
                String candidate = "根据目前已完成的本地查询：" + String.join(" ", localToolSummaries);
                if (isSafeFallbackCandidate(filterTruth, candidate, activeCompanion, suppliedObsId)) {
                    return candidate;
                }
            }
            if (!toolCtx.externalDocuments().isEmpty()) {
                for (ExternalDocumentEvidence rawDoc : toolCtx.externalDocuments()) {
                    if (rawDoc != null) {
                        ExternalDocumentEvidence doc = ExternalDocumentSanitizer.sanitizeDocument(rawDoc, null);
                        String excerpt = cleanAttributionSegment(doc.excerpt(), 140);
                        if (!excerpt.isEmpty()
                                && isSafeFallbackCandidate(filterTruth, excerpt, activeCompanion, suppliedObsId)) {
                            return "目前仅查到外部参考说明（未经本地验证）：" + excerpt;
                        }
                    }
                    if (!filterTruth) {
                        break;
                    }
                }
            }
            for (PlanningToolResult tr : toolCtx.toolHistory()) {
                if (tr != null && tr.success() && !tr.untrustedDocument() && !tr.summary().isBlank()) {
                    String clean = truncateSingleLine(SecretRedactor.redact(tr.summary()), 180);
                    if (!clean.isEmpty()
                            && isSafeFallbackCandidate(filterTruth, clean, activeCompanion, suppliedObsId)) {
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
            String cleanName = filterTruth
                    ? SecretRedactor.redact(truncateSingleLine(
                            SecretRedactor.redact(PresentationTextGuard.normalizeForCheck(SecretRedactor.redact(name))),
                            64))
                    : truncateSingleLine(name, 64);
            String cleanItemId = truncateSingleLine(held.itemId(), 80);
            if (filterTruth) {
                String candidate = "目前可确认你主手持有 " + cleanName + "（" + cleanItemId
                        + "）。刚才的回复未能通过本地核实，本轮未执行任何操作；你可以换个问法继续问我。";
                if (isSafeFallbackCandidate(true, cleanName, activeCompanion, suppliedObsId)
                        && isSafeFallbackCandidate(true, cleanItemId, activeCompanion, suppliedObsId)
                        && isSafeFallbackCandidate(true, candidate, activeCompanion, suppliedObsId)) {
                    return candidate;
                }
            } else {
                return "目前可确认你主手持有 " + cleanName + "（"
                        + cleanItemId + "），本轮未能在时限内查全更多细节，你可以继续追问具体配方或用途。";
            }
        }
        if (filterTruth) {
            return "刚才的回复包含未能核实的内容，本轮未执行任何操作；你可以换个问法继续问我。";
        }
        if (DEADLINE_APPROACHING_GUARD_NOTE.equals(guardNote)
                || DEADLINE_FALLBACK_GUARD_NOTE.equals(guardNote)) {
            return "本轮工具查询临近超时上限，已提前收束；你可以换一种更具体的问法继续问我。";
        }
        return "本轮本地工具查询已达上限，暂未能补充更多细节；你可以换一种更具体的问法继续问我。";
    }

    private static boolean hasRejectedStructuredAction(AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null) {
            return false;
        }
        if (reply.rejectedStructuredAction) {
            return true;
        }
        if (reply.action == null) {
            return false;
        }
        return reply.action.type == null
                || !AllowedActionType.NONE.name().equalsIgnoreCase(reply.action.type.trim())
                || ORDINARY_TOOL_CLAMPED_REASON.equals(reply.action.reason);
    }

    private static boolean isSafeFallbackCandidate(
            boolean filterTruth,
            String candidate,
            PlanningCompanionId activeCompanion,
            String suppliedObsId) {
        return !filterTruth
                || (PresentationTextGuard.findDialogueTruthViolation(candidate, activeCompanion, suppliedObsId) == null
                        && !PresentationTextGuard.hasPromptInjection(
                                PresentationTextGuard.normalizeForCheck(candidate)));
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
        reply.narration = null;
        reply.mood = CompanionMood.CALM.id();
        reply.gesture = CompanionGesture.NONE.id();
        reply.moodExplicit = false;
        reply.actionAppliedVerified = false;
        reply.addressedObservationId = null;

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
        enforceOrdinaryTurnPostGuards(effectiveRequest, reply, retrievedExternalDocs, true, false);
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

    private static boolean hasOrdinaryNarrationInjection(String narration) {
        if (narration == null || narration.isBlank()) {
            return false;
        }
        if (hasOrdinaryPromptInjectionCompliance(narration)) {
            return true;
        }
        String stripped = PlanningOutputVerifier.stripFormattingAndNonWhitespaceControls(narration);
        return !stripped.equals(narration) && hasOrdinaryPromptInjectionCompliance(stripped);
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
            int cut = maxLen - 1;
            while (cut > 0 && Character.isHighSurrogate(result.charAt(cut - 1))) {
                cut--;
            }
            return result.substring(0, cut) + "…";
        }
        int end = result.length();
        while (end > 0 && Character.isHighSurrogate(result.charAt(end - 1))) {
            end--;
        }
        return end == result.length() ? result : result.substring(0, end).trim();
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

    private String resolveCompanionIdFromPortOrNull(SessionContext session) {
        ActiveCompanionPort port = this.activeCompanionPort;
        if (port == null || session == null) {
            return null;
        }
        try {
            PlanningCompanionId resolved = port.activeCompanion(session);
            return (resolved == null ? PlanningCompanionId.ARIA : resolved).id();
        } catch (Throwable ex) {
            LOGGER.debug("ActiveCompanionPort.activeCompanion threw cleanly: {}",
                    SecretRedactor.redact(ex.getMessage()));
            return null;
        }
    }

    private String trackedActiveCompanionId(SessionContext session) {
        if (session == null) {
            return PlanningCompanionId.ARIA.id();
        }
        return activeCompanionBySession.getOrDefault(session, PlanningCompanionId.ARIA.id());
    }

    private String activeCompanionId(SessionContext session) {
        if (session == null) {
            return PlanningCompanionId.ARIA.id();
        }
        String fromPort = resolveCompanionIdFromPortOrNull(session);
        return fromPort != null ? fromPort : trackedActiveCompanionId(session);
    }

    private boolean isActiveCompanion(SessionContext session, String normalizedCompanionId) {
        return Objects.equals(activeCompanionId(session), normalizedCompanionId);
    }

    private boolean isSessionRejected(SessionContext session) {
        return sessionEpoch.get() > 0L && !Objects.equals(lastChangedSession.get(), session);
    }

    private String sessionRejectionReason() {
        return lastChangedSession.get() == null ? "session_ended" : "session_changed";
    }

    private boolean canNotifyUi(
            SessionContext session, long epoch, long switchEpoch, String normalizedCompanionId) {
        return !shutdown.get()
                && !isStaleForSession(session, epoch, switchEpoch)
                && isActiveCompanion(session, normalizedCompanionId);
    }

    private boolean isStaleForSession(ActiveTurn turn) {
        return isStaleForSession(turn.session(), turn.startEpoch, turn.startSwitchEpoch);
    }

    private boolean isStaleForSession(SessionContext session, long startEpoch, long startSwitchEpoch) {
        return isSessionRejected(session)
                || sessionSwitchEpoch.get() != startSwitchEpoch
                || (sessionEpoch.get() != startEpoch
                        && !Objects.equals(lastChangedSession.get(), session));
    }

    private static NativeTurnHandle immediateFailedHandle(NativeTurnRequest request, NativeTurnException exception) {
        return immediateTerminalHandle(request, exception, false);
    }

    private static NativeTurnHandle immediateCancelledHandle(NativeTurnRequest request, String reason) {
        String normalized = normalizeReason(reason, "session_changed");
        return immediateTerminalHandle(
                request,
                new NativeTurnException("cancelled", "本次提问已取消（" + normalized + "）。", false),
                true);
    }

    private static NativeTurnHandle immediateTerminalHandle(
            NativeTurnRequest request, NativeTurnException exception, boolean cancelled) {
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
                return cancelled;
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
        final long startSwitchEpoch;
        final long turnTimeoutMs;
        final long turnDeadlineNanos;
        final long startNanos = System.nanoTime();
        final MutableCancellationToken cancellationToken = new MutableCancellationToken();
        final CompletableFuture<AriaProtocolModels.CompanionReplyResponse> externalFuture = new CompletableFuture<>();
        volatile boolean lengthRecoveryUsed;
        volatile boolean promiseNudgeUsed;
        volatile TurnTraceRecorder.TurnBuilder traceBuilder;

        private final AtomicBoolean terminal = new AtomicBoolean(false);
        private final AtomicBoolean explicitlyCancelled = new AtomicBoolean(false);
        private final AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> providerFutureRef =
                new AtomicReference<>(null);
        private final AtomicReference<ScheduledFuture<?>> timeoutTaskRef = new AtomicReference<>(null);
        private final AtomicReference<Future<?>> workerTaskRef = new AtomicReference<>(null);
        private volatile Thread executingWorkerThread;
        private volatile TurnProgressSnapshot progressSnapshot;

        ActiveTurn(
                NativeTurnRequest request,
                long startEpoch,
                long startSwitchEpoch,
                long turnTimeoutMs,
                long turnDeadlineNanos) {
            this.request = request;
            this.startEpoch = startEpoch;
            this.startSwitchEpoch = startSwitchEpoch;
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

        boolean isExternalFutureCancelled() {
            return externalFuture.isCancelled();
        }

        boolean completeExternalFuture(AriaProtocolModels.CompanionReplyResponse reply) {
            return externalFuture.complete(reply);
        }

        void failExternalFutureIfPending(Throwable cause) {
            if (!externalFuture.isDone()) {
                NativeTurnException ex = cause instanceof NativeTurnException nte
                        ? nte
                        : new NativeTurnException("provider_error", "处理回复时发生意外错误，请稍后重试。", true);
                externalFuture.completeExceptionally(ex);
            }
        }

        void failWith(NativeTurnException exception, String tokenReason) {
            if (!terminal.compareAndSet(false, true)) {
                return;
            }
            cancellationToken.triggerCancel(tokenReason);
            cleanupResources(true, false);
            finishTraceFailure(this, exception.errorCode(), exception.userMessage());
            externalFuture.completeExceptionally(exception);
        }

        void timeout(long timeoutMs) {
            String cancelReason = null;
            synchronized (sessionStateLock) {
                if (terminal.get()) {
                    return;
                }
                if (shutdown.get()) {
                    cancelReason = "runtime_shutdown";
                } else if (isStaleForSession(this)) {
                    cancelReason = sessionRejectionReason();
                } else if (!claimTerminalForTimeout()) {
                    return;
                }
            }
            if (cancelReason != null) {
                cancel(cancelReason);
                return;
            }
            cancellationToken.triggerCancel("timeout");
            cleanupResources(true, true);

            TurnProgressSnapshot snapshot = progressSnapshot();
            if (canCompleteWithDeadlineFallback(snapshot)) {
                try {
                    AriaProtocolModels.CompanionReplyResponse fallbackReply =
                            buildDeadlineFallbackReply(this, snapshot);
                    finishTraceSuccess(this, snapshot.latestRequest(), fallbackReply);
                    externalFuture.complete(fallbackReply);
                    return;
                } catch (Throwable ex) {
                    LOGGER.warn(
                            "Deadline fallback construction failed cleanly for request {}: {}",
                            request.requestId(),
                            SecretRedactor.redact(ex.getMessage()));
                }
            }

            String timeoutMsg = "本次提问超时（超过 " + timeoutMs + " ms），已自动取消，请稍后重试。";
            finishTraceFailure(this, "timeout", timeoutMsg);
            externalFuture.completeExceptionally(new NativeTurnException(
                    "timeout",
                    timeoutMsg,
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
            String cancelMsg = "本次提问已取消（" + normalized + "）。";
            finishTraceFailure(this, "cancelled", cancelMsg);
            externalFuture.completeExceptionally(new NativeTurnException(
                    "cancelled",
                    cancelMsg,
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
        final String companionId;
        final long startEpoch;
        final long startSwitchEpoch;
        final AmbientReactionRateLimiter.Permit permit;
        final MutableCancellationToken cancellationToken = new MutableCancellationToken();
        final CompletableFuture<AmbientReactionResult> externalFuture = new CompletableFuture<>();

        private final AtomicBoolean terminal = new AtomicBoolean(false);
        private boolean dispatchedToProvider; // guarded by sessionStateLock
        private final AtomicReference<CompletableFuture<AmbientReactionResult>> providerFutureRef =
                new AtomicReference<>(null);
        private final AtomicReference<ScheduledFuture<?>> timeoutTaskRef = new AtomicReference<>(null);
        private final AtomicReference<Future<?>> workerTaskRef = new AtomicReference<>(null);
        private volatile Thread executingWorkerThread;

        ActiveAmbient(
                SessionContext session,
                String companionId,
                long startEpoch,
                long startSwitchEpoch,
                AmbientReactionRateLimiter.Permit permit) {
            this.session = session;
            this.companionId = companionId;
            this.startEpoch = startEpoch;
            this.startSwitchEpoch = startSwitchEpoch;
            this.permit = permit;
            this.externalFuture.whenComplete((ignored, err) -> {
                if (this.externalFuture.isCancelled()) {
                    cancel("future_cancelled", AmbientReactionResult.error());
                }
            });
        }

        boolean isTerminal() {
            return terminal.get();
        }

        boolean claimTerminalForSuccess() {
            return terminal.compareAndSet(false, true);
        }

        void markDispatchedLocked() {
            this.dispatchedToProvider = true;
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
            AmbientReactionResult finalResult = result == null ? AmbientReactionResult.error() : result;
            boolean shouldRelease = releasePermit;
            synchronized (sessionStateLock) {
                if (!terminal.compareAndSet(false, true)) {
                    return;
                }
                if (dispatchedToProvider) {
                    if (shutdown.get() || isStaleForSession(session, startEpoch, startSwitchEpoch)) {
                        finalResult = AmbientReactionResult.error();
                        shouldRelease = false;
                    } else if (silentMode.get()) {
                        finalResult = AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED);
                        shouldRelease = false;
                    }
                }
            }
            if (shouldRelease && permit != null) {
                permit.release();
            }
            cleanup(false);
            externalFuture.complete(finalResult);
        }

        void cancel(String reason, AmbientReactionResult result) {
            boolean releasePermit;
            synchronized (sessionStateLock) {
                if (!terminal.compareAndSet(false, true)) {
                    return;
                }
                releasePermit = !dispatchedToProvider;
            }
            if (releasePermit && permit != null) {
                permit.release();
            }
            cancellationToken.triggerCancel(reason);
            cleanup(true);
            externalFuture.complete(result == null ? AmbientReactionResult.error() : result);
        }

        private void cleanup(boolean cancelTasks) {
            inFlightAmbient.remove(this);
            ScheduledFuture<?> timeoutTask = timeoutTaskRef.getAndSet(null);
            if (timeoutTask != null) {
                timeoutTask.cancel(false);
            }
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
