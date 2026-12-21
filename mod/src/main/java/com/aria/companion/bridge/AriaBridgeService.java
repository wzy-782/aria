package com.aria.companion.bridge;

import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnPlanningProvider;
import com.aria.companion.protocol.TurnTracePort;
import com.aria.companion.runtime.JavaTurnRuntime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asynchronous bridge implementing DialogueActionPort.
 * Owns the bounded background executor, event coalescing queue, request cancellation,
 * stale-session/request discarding, game-thread action revalidation, and offline fallback.
 */
public final class AriaBridgeService implements DialogueActionPort {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.bridge");
    public static final long DEFAULT_BUBBLE_DURATION_MS = 6_000L;
    private static final long ACTION_APPLY_SAFETY_TIMEOUT_MS = 2_000L;
    private static final String NOTE_COMPANION_UNAVAILABLE =
            "（提示：同伴当前不在场，本次动作指令未生效。）";
    private static final String NOTE_ACTION_APPLY_TIMEOUT =
            "（提示：等待服务端确认超时，本次动作指令未执行。）";
    static final String NOTE_ACTION_SCHEDULE_FAILED =
            "（提示：服务端调度失败，本次动作指令未执行。）";
    private static final int WORKER_THREADS = 2;
    private static final int WORKER_QUEUE_CAPACITY = 32;

    private final AriaHttpClient httpClient;
    private final NativeTurnRuntimePort nativeRuntime;
    private final EventCoalescer eventCoalescer;
    private final ThreadPoolExecutor backgroundExecutor;
    private final ScheduledThreadPoolExecutor lifecycleTimeoutScheduler;

    private volatile GameThreadBridge gameBridge;
    private volatile DialogueUiCallback uiCallback;
    private volatile Executor uiExecutor;
    private volatile TurnEvidenceProvider turnEvidenceProvider = TurnEvidenceProvider.NONE;
    private volatile TurnPlanningProvider turnPlanningProvider = TurnPlanningProvider.NONE;
    private volatile SharedMemoryPort sharedMemoryPort = SharedMemoryPort.NONE;
    private volatile SilentModeSettings silentModeSettings;
    private volatile long actionApplySafetyTimeoutMs = ACTION_APPLY_SAFETY_TIMEOUT_MS;

    private final AtomicReference<SessionContext> activeSession = new AtomicReference<>(null);
    private final AtomicReference<ActiveTurn> activeTurn = new AtomicReference<>(null);
    private final AtomicReference<ConnectionState> connectionState = new AtomicReference<>(ConnectionState.DISCONNECTED);
    private final AtomicBoolean silentMode = new AtomicBoolean(false);
    private final AtomicBoolean eventFlushInFlight = new AtomicBoolean(false);
    private final AtomicBoolean shutdownFlag = new AtomicBoolean(false);
    private final AtomicLong characterSwitchSeq = new AtomicLong(0L);
    private final AtomicLong turnDispatchSeq = new AtomicLong(0L);
    private final Set<String> deliveredObservationIds = Collections.synchronizedSet(new LinkedHashSet<>());
    private final ConcurrentHashMap<String, CompanionMood> verifiedMoodByKey = new ConcurrentHashMap<>();
    private final AtomicReference<PendingAmbientOrigin> lastAmbientOrigin = new AtomicReference<>(null);

    private record PendingAmbientOrigin(
            SessionContext session,
            PlanningCompanionId companion,
            String dimension,
            CompanionMood baselineMood) {}

    private static final class ActiveTurn {
        final String requestId;
        final SessionContext session;
        final String playerMessage;
        final AllowedActionType directLocalAction;
        final PinnedCrosshairTarget pinnedTarget;
        final long startedSwitchSeq;
        final long startedTurnSeq;
        final boolean nativeTurn;
        final AtomicReference<PlanningCompanionId> startedCompanion =
                new AtomicReference<>(PlanningCompanionId.ARIA);
        final AtomicReference<CompanionMood> startedMood =
                new AtomicReference<>(CompanionMood.CALM);
        final AtomicReference<CompanionMood> pendingReplyMood =
                new AtomicReference<>(null);
        final AtomicReference<String> startedDimension =
                new AtomicReference<>("");
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicBoolean timedOut = new AtomicBoolean(false);
        final AtomicBoolean nativeCancelDispatched = new AtomicBoolean(false);
        final AtomicBoolean terminalDelivered = new AtomicBoolean(false);
        volatile String cancelReason = "";
        volatile CompletableFuture<?> inFlightFuture;
        volatile NativeTurnHandle nativeHandle;
        volatile ScheduledFuture<?> lifecycleTimeoutTask;

        ActiveTurn(
                String requestId,
                SessionContext session,
                String playerMessage,
                AllowedActionType directLocalAction,
                PinnedCrosshairTarget pinnedTarget,
                long startedSwitchSeq,
                long startedTurnSeq,
                boolean nativeTurn) {
            this.requestId = requestId;
            this.session = session;
            this.playerMessage = playerMessage;
            this.directLocalAction = directLocalAction;
            this.pinnedTarget = pinnedTarget;
            this.startedSwitchSeq = startedSwitchSeq;
            this.startedTurnSeq = startedTurnSeq;
            this.nativeTurn = nativeTurn;
        }
    }

    public AriaBridgeService(AriaHttpClient httpClient) {
        this(httpClient, GameThreadBridge.NO_OP, Runnable::run, new EventCoalescer());
    }

    public AriaBridgeService(
            AriaHttpClient httpClient,
            GameThreadBridge gameBridge,
            Executor uiExecutor,
            EventCoalescer eventCoalescer) {
        this(
                Objects.requireNonNull(httpClient, "httpClient"),
                null,
                gameBridge,
                uiExecutor,
                Objects.requireNonNull(eventCoalescer, "eventCoalescer"));
    }

    public AriaBridgeService(NativeTurnRuntimePort nativeRuntime) {
        this(nativeRuntime, GameThreadBridge.NO_OP, Runnable::run);
    }

    public AriaBridgeService(
            NativeTurnRuntimePort nativeRuntime,
            GameThreadBridge gameBridge,
            Executor uiExecutor) {
        this(
                null,
                validateNativeRuntime(nativeRuntime),
                gameBridge,
                uiExecutor,
                new EventCoalescer());
    }

    private AriaBridgeService(
            AriaHttpClient httpClient,
            NativeTurnRuntimePort nativeRuntime,
            GameThreadBridge gameBridge,
            Executor uiExecutor,
            EventCoalescer eventCoalescer) {
        this.httpClient = httpClient;
        this.nativeRuntime = nativeRuntime;
        this.gameBridge = gameBridge == null ? GameThreadBridge.NO_OP : gameBridge;
        if (this.nativeRuntime != null) {
            this.nativeRuntime.setUiCallback(createRuntimeUiForwarder());
            if (this.gameBridge != GameThreadBridge.NO_OP) {
                this.nativeRuntime.setActiveCompanionPort(this.gameBridge::activeCompanion);
            }
        }
        this.uiExecutor = uiExecutor == null ? Runnable::run : uiExecutor;
        this.eventCoalescer = Objects.requireNonNull(eventCoalescer, "eventCoalescer");
        AtomicInteger threadIndex = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "aria-bridge-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        this.backgroundExecutor = new ThreadPoolExecutor(
                WORKER_THREADS,
                WORKER_THREADS,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(WORKER_QUEUE_CAPACITY),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
        this.backgroundExecutor.allowCoreThreadTimeOut(true);
        ThreadFactory timeoutFactory = runnable -> {
            Thread thread = new Thread(runnable, "aria-bridge-timeout");
            thread.setDaemon(true);
            return thread;
        };
        this.lifecycleTimeoutScheduler = new ScheduledThreadPoolExecutor(1, timeoutFactory);
        this.lifecycleTimeoutScheduler.setRemoveOnCancelPolicy(true);
    }

    private static NativeTurnRuntimePort validateNativeRuntime(NativeTurnRuntimePort nativeRuntime) {
        Objects.requireNonNull(nativeRuntime, "nativeRuntime");
        NativeRuntimeMode mode = nativeRuntime.mode();
        if (mode == null || !mode.isNativeJava()) {
            throw new IllegalArgumentException(
                    "Native AriaBridgeService requires JAVA_LIVE or JAVA_OFFLINE_TEST mode, got: " + mode);
        }
        return nativeRuntime;
    }

    public boolean isNativeJavaMode() {
        return nativeRuntime != null;
    }

    public NativeRuntimeMode getRuntimeMode() {
        return nativeRuntime != null ? nativeRuntime.mode() : NativeRuntimeMode.LEGACY_PYTHON_HTTP;
    }

    public void setGameBridge(GameThreadBridge gameBridge) {
        GameThreadBridge next = gameBridge == null ? GameThreadBridge.NO_OP : gameBridge;
        this.gameBridge = next;
        if (this.nativeRuntime != null && next != GameThreadBridge.NO_OP) {
            this.nativeRuntime.setActiveCompanionPort(next::activeCompanion);
        }
    }

    public void bindActiveCompanionPort(ActiveCompanionPort port) {
        if (this.nativeRuntime != null && port != null) {
            this.nativeRuntime.setActiveCompanionPort(port);
        }
    }

    public boolean hasActiveTurnOrDispatch() {
        return activeTurn.get() != null;
    }

    public void setUiCallback(DialogueUiCallback uiCallback) {
        this.uiCallback = uiCallback;
    }

    public void setUiExecutor(Executor uiExecutor) {
        this.uiExecutor = uiExecutor == null ? Runnable::run : uiExecutor;
    }

    public void setTurnEvidenceProvider(TurnEvidenceProvider turnEvidenceProvider) {
        this.turnEvidenceProvider = turnEvidenceProvider == null ? TurnEvidenceProvider.NONE : turnEvidenceProvider;
    }

    public void setTurnPlanningProvider(TurnPlanningProvider turnPlanningProvider) {
        this.turnPlanningProvider = turnPlanningProvider == null ? TurnPlanningProvider.NONE : turnPlanningProvider;
        if (this.nativeRuntime instanceof JavaTurnRuntime jtr) {
            jtr.setTurnPlanningProvider(this.turnPlanningProvider);
            jtr.setPlanningMemoryPort(this.turnPlanningProvider.memoryPort());
            jtr.setPlanningToolExecutor(this.turnPlanningProvider.toolExecutorPort());
            jtr.setRouteAdmissionValidator(this.turnPlanningProvider.routeAdmissionValidator());
        }
    }

    public void setSharedMemoryPort(SharedMemoryPort sharedMemoryPort) {
        this.sharedMemoryPort = sharedMemoryPort == null ? SharedMemoryPort.NONE : sharedMemoryPort;
        if (this.nativeRuntime instanceof JavaTurnRuntime jtr) {
            jtr.setSharedMemoryPort(this.sharedMemoryPort);
        }
    }

    public SharedMemoryPort getSharedMemoryPort() {
        return this.sharedMemoryPort;
    }

    public PlanningMemoryPort getPlanningMemoryPort() {
        TurnPlanningProvider provider = this.turnPlanningProvider;
        return provider == null ? null : provider.memoryPort();
    }

    public TurnTracePort getTurnTracePort() {
        if (nativeRuntime == null) {
            return TurnTracePort.NONE;
        }
        TurnTracePort port = nativeRuntime.turnTracePort();
        return port == null ? TurnTracePort.NONE : port;
    }

    public void onSessionStarted(SessionContext newSession) {
        Objects.requireNonNull(newSession, "newSession");
        SessionContext previous = activeSession.get();
        characterSwitchSeq.incrementAndGet();
        turnDispatchSeq.incrementAndGet();
        cancelTurnInternal("session_rotated", false);
        eventCoalescer.clear();
        clearDeliveredObservations();
        verifiedMoodByKey.clear();
        lastAmbientOrigin.set(null);
        activeSession.set(newSession);
        if (previous != null && !previous.equals(newSession)) {
            safeNotifyPlanningSessionEnded(previous);
        }
        if (nativeRuntime != null) {
            safeNotifyNativeSessionChanged(newSession);
            notifyUi(cb -> cb.onSessionChanged(newSession));
            updateNativeConnectionState();
            return;
        }
        httpClient.resetBackoff();
        notifyUi(cb -> cb.onSessionChanged(newSession));
        probeHealthAsync();
    }

    public void onSessionEnded() {
        SessionContext previous = activeSession.get();
        characterSwitchSeq.incrementAndGet();
        turnDispatchSeq.incrementAndGet();
        cancelTurnInternal("session_ended", false);
        activeSession.set(null);
        eventCoalescer.clear();
        clearDeliveredObservations();
        verifiedMoodByKey.clear();
        lastAmbientOrigin.set(null);
        if (previous != null) {
            safeNotifyPlanningSessionEnded(previous);
            safeClearCompanionDialogueCues(previous);
        }
        if (nativeRuntime != null) {
            safeNotifyNativeSessionChanged(null);
        }
        notifyUi(cb -> cb.onSessionChanged(null));
        updateConnectionState(ConnectionState.DISCONNECTED, "已离开世界存档");
    }

    public void onCompanionCharacterSwitched(
            SessionContext session, PlanningCompanionId previous, PlanningCompanionId next) {
        if (session == null || previous == next) {
            return;
        }
        SessionContext current = activeSession.get();
        if (current != null && current.equals(session)) {
            characterSwitchSeq.incrementAndGet();
            turnDispatchSeq.incrementAndGet();
            cancelTurnInternal("companion_switched", false);
            clearDeliveredObservations();
            lastAmbientOrigin.set(null);
            CompanionMood nextMood = resolveVerifiedMoodOrRuntime(session, next);
            notifyUi(cb -> cb.onMoodChanged(nextMood == null ? CompanionMood.CALM : nextMood, "character_switch"));
        }
        safeClearCompanionDialogueCues(session);
    }

    private void safeNotifyPlanningSessionEnded(SessionContext endedSession) {
        if (endedSession == null) {
            return;
        }
        TurnPlanningProvider provider = this.turnPlanningProvider;
        if (provider != null) {
            try {
                PlanningMemoryPort mem = provider.memoryPort();
                if (mem != null) {
                    mem.onSessionEnded(endedSession);
                }
            } catch (Throwable ex) {
                LOGGER.debug("PlanningMemoryPort.onSessionEnded failed cleanly: {}", ex.getMessage());
            }
        }
        SharedMemoryPort sharedMem = this.sharedMemoryPort;
        if (sharedMem != null && sharedMem != SharedMemoryPort.NONE) {
            try {
                sharedMem.onSessionEnded(endedSession);
            } catch (Throwable ex) {
                LOGGER.debug("SharedMemoryPort.onSessionEnded failed cleanly: {}", ex.getMessage());
            }
        }
    }

    private void safeRollbackNativeTurn(ActiveTurn turn) {
        if (turn == null || !turn.nativeTurn || nativeRuntime == null || turn.session == null) {
            return;
        }
        try {
            nativeRuntime.rollbackTurn(turn.session, turn.requestId);
        } catch (Throwable ex) {
            LOGGER.debug("NativeTurnRuntimePort.rollbackTurn failed cleanly for {}: {}",
                    turn.requestId, ex.getMessage());
        }
    }

    public void probeHealthAsync() {
        if (shutdownFlag.get()) {
            return;
        }
        if (nativeRuntime != null) {
            if (activeSession.get() != null) {
                updateNativeConnectionState();
            }
            return;
        }
        updateConnectionState(ConnectionState.CONNECTING, "正在连接本地 Aria 服务…");
        try {
            backgroundExecutor.execute(() -> {
                try {
                    AriaHttpClient.HealthResponse health = httpClient.fetchHealth();
                    if ("live".equalsIgnoreCase(health.mode)) {
                        updateConnectionState(ConnectionState.CONNECTED_LIVE, "已连接本地后端（云端模式）");
                    } else if ("fake".equalsIgnoreCase(health.mode)) {
                        updateConnectionState(ConnectionState.CONNECTED_FAKE, "已连接本地后端（离线演示模式）");
                    } else {
                        updateConnectionState(ConnectionState.DEGRADED, "已连接本地后端（降级模式）");
                    }
                } catch (AriaHttpClient.AriaHttpException ex) {
                    updateConnectionState(ConnectionState.OFFLINE, "本地后端未连接，本地跟随/停留控制可用");
                } catch (Exception ex) {
                    LOGGER.debug("Unexpected health probe failure: {}", ex.getMessage());
                    updateConnectionState(ConnectionState.OFFLINE, "本地后端未连接，本地跟随/停留控制可用");
                }
            });
        } catch (RejectedExecutionException ex) {
            LOGGER.debug("Health probe skipped because bridge queue is saturated");
        }
    }

    @Override
    public String sendMessage(String text, boolean detailRequested) {
        return sendMessage(text, detailRequested, null);
    }

    @Override
    public String sendMessage(String text, boolean detailRequested, PinnedCrosshairTarget pinnedTarget) {
        return sendMessageInternal(text, detailRequested, pinnedTarget, false);
    }

    void setActionApplySafetyTimeoutMsForTest(long timeoutMs) {
        this.actionApplySafetyTimeoutMs = Math.max(1L, timeoutMs);
    }

    String sendNativeMessageBypassingDirectLocalForTest(String message) {
        if (nativeRuntime == null) {
            return "";
        }
        return sendMessageInternal(message, false, null, true);
    }

    private String sendMessageInternal(
            String text,
            boolean detailRequested,
            PinnedCrosshairTarget pinnedTarget,
            boolean bypassDirectLocal) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        SessionContext session = activeSession.get();
        if (session == null) {
            notifyUi(cb -> cb.onError("", "no_active_session", "尚未进入存档，无法向 Aria 提问。"));
            return "";
        }
        if (shutdownFlag.get()) {
            notifyUi(cb -> cb.onError("", "bridge_stopped", "Aria 服务桥已停止。"));
            return "";
        }

        String requestId = "req-" + UUID.randomUUID();
        if (!bypassDirectLocal) {
            Optional<Boolean> directSilent = ActionAllowlist.detectDirectSilentModeCommand(trimmed);
            if (directSilent.isPresent()) {
                boolean target = directSilent.get();
                setSilentMode(target);
                deliverLocalSilentModeReply(requestId, session, target);
                return requestId;
            }
        }

        // Cancel any previous in-flight turn immediately before dispatching the new turn.
        cancelTurnInternal("superseded_by_new_message", true);
        long turnSeq = turnDispatchSeq.incrementAndGet();
        AllowedActionType directAction = bypassDirectLocal
                ? null
                : ActionAllowlist.detectDirectLocalCommand(trimmed).orElse(null);

        CompletableFuture<GameThreadBridge.ApplyOutcome> directOutcomeFuture = null;
        if (directAction != null) {
            directOutcomeFuture = applyDirectLocalActionAsync(session, directAction, "direct_player_message");
        }

        if (nativeRuntime != null) {
            if (directAction != null) {
                deliverLocalDirectReply(requestId, session, directAction, directOutcomeFuture);
                return requestId;
            }
            return sendMessageNative(requestId, session, trimmed, detailRequested, pinnedTarget, turnSeq);
        }

        // If this is a direct local control AND backend is currently offline in backoff,
        // respond locally based on the actual server-thread outcome with zero blocking.
        if (directAction != null
                && (connectionState.get() == ConnectionState.OFFLINE || httpClient.isInBackoffWindow())) {
            deliverLocalDirectReply(requestId, session, directAction, directOutcomeFuture);
            return requestId;
        }

        if (directAction != null) {
            pendingDirectLocalOutcome.set(java.util.Map.entry(requestId, directOutcomeFuture));
        } else {
            pendingDirectLocalOutcome.set(null);
        }

        ActiveTurn turn = new ActiveTurn(
                requestId,
                session,
                trimmed,
                directAction,
                pinnedTarget,
                characterSwitchSeq.get(),
                turnSeq,
                false);
        turn.startedCompanion.set(resolveActiveCompanion(this.gameBridge, session));
        activeTurn.set(turn);
        notifyUi(cb -> cb.onPendingChanged(true, requestId));

        GameThreadBridge bridge = this.gameBridge;
        CompletableFuture<AriaProtocolModels.WorldSnapshot> snapshotFuture;
        try {
            snapshotFuture = bridge.captureSnapshotAsync(session);
        } catch (Exception ex) {
            LOGGER.debug("Snapshot capture threw synchronously: {}", ex.getMessage());
            snapshotFuture = CompletableFuture.completedFuture(buildFallbackSnapshot(session, "snapshot_capture_error"));
        }

        turn.inFlightFuture = snapshotFuture;
        snapshotFuture.whenComplete((snapshot, snapErr) -> {
            if (!isTurnStillActive(turn)) {
                return;
            }
            AriaProtocolModels.WorldSnapshot effectiveSnapshot =
                    (snapErr != null || snapshot == null)
                            ? buildFallbackSnapshot(session, "snapshot_capture_failed")
                            : snapshot;
            dispatchTurnHttp(turn, effectiveSnapshot, detailRequested);
        });

        return requestId;
    }

    @Override
    public boolean cancelActiveRequest() {
        return cancelTurnInternal("player_cancelled", true);
    }

    @Override
    public boolean issueLocalControl(AllowedActionType action) {
        if (action == null || action == AllowedActionType.NONE || shutdownFlag.get()) {
            return false;
        }
        SessionContext session = activeSession.get();
        if (session == null) {
            return false;
        }
        String requestId = "local-" + UUID.randomUUID();
        CompletableFuture<GameThreadBridge.ApplyOutcome> outcomeFuture =
                applyDirectLocalActionAsync(session, action, "local_control");
        deliverLocalDirectReply(requestId, session, action, outcomeFuture);
        return true;
    }

    /**
     * Configures optional disk persistence for silent mode.
     * Bare {@code new AriaBridgeService(...)} keeps in-memory {@code false} with zero disk I/O.
     */
    public void configureSilentModePersistence(SilentModeSettings settings) {
        this.silentModeSettings = settings;
        if (settings == null) {
            return;
        }
        boolean persisted;
        try {
            persisted = settings.isSilentModeEnabled();
        } catch (Throwable ex) {
            LOGGER.debug("SilentModeSettings load failed cleanly: {}", ex.getMessage());
            persisted = SilentModeSettings.DEFAULT_SILENT_MODE;
        }
        silentMode.set(persisted);
        if (nativeRuntime != null) {
            try {
                nativeRuntime.setSilentMode(persisted);
            } catch (Throwable ex) {
                LOGGER.debug("Native runtime setSilentMode failed cleanly: {}", ex.getMessage());
            }
        }
    }

    @Override
    public void setSilentMode(boolean silent) {
        silentMode.set(silent);
        if (nativeRuntime != null) {
            try {
                nativeRuntime.setSilentMode(silent);
            } catch (Throwable ex) {
                LOGGER.debug("Native runtime setSilentMode failed cleanly: {}", ex.getMessage());
            }
        }
        SilentModeSettings settings = this.silentModeSettings;
        if (settings != null) {
            try {
                settings.setSilentMode(silent);
            } catch (Throwable ex) {
                LOGGER.debug("SilentModeSettings persistence failed cleanly: {}", ex.getMessage());
            }
        }
    }

    @Override
    public boolean isSilentMode() {
        return silentMode.get();
    }

    @Override
    public void setDialogueFocused(boolean focused) {
        if (shutdownFlag.get()) {
            return;
        }
        SessionContext session = activeSession.get();
        if (session == null) {
            return;
        }
        GameThreadBridge bridge = this.gameBridge;
        if (bridge == null || bridge == GameThreadBridge.NO_OP) {
            return;
        }
        try {
            bridge.setDialogueFocusedOnServerThread(session, focused);
        } catch (Throwable ex) {
            LOGGER.debug("setDialogueFocusedOnServerThread failed cleanly: {}", ex.getMessage());
        }
    }

    @Override
    public CompanionMood getCurrentMood() {
        SessionContext session = activeSession.get();
        if (nativeRuntime == null || session == null) {
            return CompanionMood.CALM;
        }
        PlanningCompanionId companion = resolveActiveCompanion(this.gameBridge, session);
        return resolveVerifiedMoodOrRuntime(session, companion);
    }

    private CompanionMood resolveVerifiedMoodOrRuntime(SessionContext session, PlanningCompanionId companion) {
        if (session == null) {
            return CompanionMood.CALM;
        }
        CompanionMood tracked = verifiedMoodByKey.get(moodKey(session, companion));
        if (tracked != null) {
            return tracked;
        }
        if (nativeRuntime == null) {
            return CompanionMood.CALM;
        }
        try {
            CompanionMood mood = nativeRuntime.currentMood(session);
            return mood == null ? CompanionMood.CALM : mood;
        } catch (Throwable ex) {
            return CompanionMood.CALM;
        }
    }

    private static String moodKey(SessionContext session, PlanningCompanionId companion) {
        PlanningCompanionId safe = companion == null ? PlanningCompanionId.ARIA : companion;
        return session.sessionId() + "|" + session.saveId() + "|" + session.playerUuid() + "|" + safe.id();
    }

    @Override
    public Optional<PendingCompanionObservation> getPendingObservation() {
        SessionContext session = activeSession.get();
        if (nativeRuntime == null || session == null) {
            return Optional.empty();
        }
        try {
            Optional<PendingCompanionObservation> obs = nativeRuntime.peekPendingObservation(session);
            return obs == null ? Optional.empty() : obs;
        } catch (Throwable ex) {
            return Optional.empty();
        }
    }

    @Override
    public boolean isCompanionBusyInCombat() {
        SessionContext session = activeSession.get();
        GameThreadBridge bridge = this.gameBridge;
        if (session == null || bridge == null || bridge == GameThreadBridge.NO_OP) {
            return false;
        }
        try {
            return bridge.isCompanionBusyInCombat(session);
        } catch (Throwable ex) {
            return false;
        }
    }

    public CompletableFuture<AmbientReactionResult> dispatchAmbientReaction(AmbientReactionRequest request) {
        if (request == null
                || shutdownFlag.get()
                || nativeRuntime == null
                || nativeRuntime.mode() != NativeRuntimeMode.JAVA_LIVE
                || silentMode.get()
                || hasActiveTurnOrDispatch()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED));
        }
        SessionContext current = activeSession.get();
        if (current == null || !current.equals(request.session())) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
        }
        GameThreadBridge bridge = this.gameBridge;
        PlanningCompanionId reqCompanion = PlanningCompanionId.fromId(request.companionId());
        String reqDim = normalizeDimension(request.dimension());

        CompletableFuture<GameThreadBridge.CompanionPresenceResult> preCheckFuture;
        if (bridge == null) {
            preCheckFuture = CompletableFuture.completedFuture(null);
        } else {
            try {
                preCheckFuture = bridge.checkCompanionPresenceAsync(request.session());
            } catch (Throwable ex) {
                LOGGER.debug("Pre-submit ambient presence check threw cleanly: {}", ex.getMessage());
                preCheckFuture = null;
            }
        }
        if (preCheckFuture == null) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
        }

        return preCheckFuture
                .handle((prePresence, presErr) -> presErr != null ? null : prePresence)
                .thenCompose(prePresence -> {
                    if (shutdownFlag.get() || silentMode.get() || hasActiveTurnOrDispatch()) {
                        return CompletableFuture.completedFuture(
                                AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_MUTED));
                    }
                    SessionContext livePre = activeSession.get();
                    if (livePre == null || !livePre.equals(request.session())) {
                        return CompletableFuture.completedFuture(
                                AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
                    }
                    if (prePresence == null
                            || !prePresence.present()
                            || prePresence.activeCompanion() != reqCompanion
                            || !dimensionsMatch(reqDim, prePresence.dimension())) {
                        return CompletableFuture.completedFuture(
                                AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
                    }

                    String expectedDim = !reqDim.isEmpty() ? reqDim : normalizeDimension(prePresence.dimension());
                    CompanionMood baselineMood = resolveVerifiedMoodOrRuntime(request.session(), reqCompanion);
                    lastAmbientOrigin.set(new PendingAmbientOrigin(
                            request.session(), reqCompanion, expectedDim, baselineMood));

                    CompletableFuture<AmbientReactionResult> future;
                    try {
                        future = nativeRuntime.submitAmbientReaction(request);
                    } catch (Throwable ex) {
                        LOGGER.debug("submitAmbientReaction threw cleanly: {}", ex.getMessage());
                        return CompletableFuture.completedFuture(AmbientReactionResult.error());
                    }
                    if (future == null) {
                        return CompletableFuture.completedFuture(AmbientReactionResult.error());
                    }
                    future.whenComplete((result, err) -> {
                        if (err != null || result == null || !result.isOk() || shutdownFlag.get() || silentMode.get()) {
                            return;
                        }
                        SessionContext live = activeSession.get();
                        if (live == null || !live.equals(request.session())) {
                            return;
                        }
                        CompanionMood explicitMood = result.moodExplicit() ? result.mood() : null;
                        CompanionGesture gesture = result.gesture() == null ? CompanionGesture.NONE : result.gesture();
                        boolean shouldLook = result.lookAtTarget() && request.hasTargetPos();
                        if (explicitMood == null && gesture == CompanionGesture.NONE && !shouldLook) {
                            return;
                        }
                        GameThreadBridge deliveryBridge = this.gameBridge;
                        if (deliveryBridge == null || deliveryBridge == GameThreadBridge.NO_OP) {
                            return;
                        }
                        CompletableFuture<GameThreadBridge.CompanionPresenceResult> presenceFuture;
                        try {
                            presenceFuture = deliveryBridge.checkCompanionPresenceAsync(request.session());
                        } catch (Throwable ex) {
                            return;
                        }
                        if (presenceFuture == null) {
                            return;
                        }
                        presenceFuture.whenComplete((presence, deliveryErr) -> {
                            if (deliveryErr != null
                                    || presence == null
                                    || !presence.present()
                                    || shutdownFlag.get()
                                    || silentMode.get()
                                    || !Objects.equals(activeSession.get(), request.session())
                                    || presence.activeCompanion() != reqCompanion
                                    || !dimensionsMatch(expectedDim, presence.dimension())) {
                                return;
                            }
                            String cueExpectedDim = !expectedDim.isEmpty()
                                    ? expectedDim
                                    : normalizeDimension(presence.dimension());
                            try {
                                deliveryBridge.applyCompanionCuesOnServerThread(
                                        request.session(),
                                        explicitMood,
                                        result.moodExplicit(),
                                        gesture,
                                        shouldLook,
                                        request.targetId(),
                                        request.hasTargetPos(),
                                        request.targetPosX(),
                                        request.targetPosY(),
                                        request.targetPosZ(),
                                        cueExpectedDim);
                            } catch (Throwable ex) {
                                LOGGER.debug("applyCompanionCuesOnServerThread failed cleanly: {}", ex.getMessage());
                            }
                        });
                    });
                    return future;
                });
    }

    @Override
    public boolean summonOrCallCompanion() {
        SessionContext session = activeSession.get();
        if (session == null) {
            return false;
        }
        return gameBridge.summonOrCallCompanion(session);
    }

    @Override
    public ConnectionState getConnectionState() {
        return connectionState.get();
    }

    @Override
    public Optional<SessionContext> getActiveSession() {
        return Optional.ofNullable(activeSession.get());
    }

    public EventCoalescer.EnqueueResult enqueueEvent(AriaProtocolModels.GameEvent event) {
        if (event == null || shutdownFlag.get()) {
            return EventCoalescer.EnqueueResult.REJECTED;
        }
        SessionContext current = activeSession.get();
        if (current == null || !current.matches(event.sessionId, event.saveId, event.playerUuid)) {
            return EventCoalescer.EnqueueResult.REJECTED;
        }
        return eventCoalescer.enqueue(event);
    }

    public int pendingEventCount() {
        return eventCoalescer.pendingCount();
    }

    public void flushEventsAsync() {
        if (shutdownFlag.get() || nativeRuntime != null) {
            return;
        }
        SessionContext session = activeSession.get();
        if (session == null || eventCoalescer.pendingCount() == 0 || httpClient.isInBackoffWindow()) {
            return;
        }
        if (!eventFlushInFlight.compareAndSet(false, true)) {
            return;
        }
        List<AriaProtocolModels.GameEvent> drained = eventCoalescer.drainBatch(EventCoalescer.MAX_BATCH_SIZE);
        List<AriaProtocolModels.GameEvent> scoped = new ArrayList<>(drained.size());
        for (AriaProtocolModels.GameEvent evt : drained) {
            if (session.matches(evt.sessionId, evt.saveId, evt.playerUuid)) {
                scoped.add(evt);
            }
        }
        if (scoped.isEmpty()) {
            eventFlushInFlight.set(false);
            return;
        }

        try {
            backgroundExecutor.execute(() -> {
                try {
                    AriaProtocolModels.EventBatchRequest batch = new AriaProtocolModels.EventBatchRequest();
                    batch.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
                    batch.sessionId = session.sessionId();
                    batch.saveId = session.saveId();
                    batch.playerUuid = session.playerUuid();
                    batch.events = scoped;
                    batch.snapshot = null;

                    AriaProtocolModels.EventAckResponse ack = httpClient.postEvents(batch);
                    if (ack != null && ack.proactiveReply != null) {
                        handleProactiveReply(session, ack.proactiveReply);
                    }
                } catch (AriaHttpClient.AriaHttpException ex) {
                    if ("backend_offline".equals(ex.errorCode()) || "missing_auth_token".equals(ex.errorCode())) {
                        updateConnectionState(ConnectionState.OFFLINE, "本地后端未连接，本地跟随/停留控制可用");
                    }
                    LOGGER.debug("Event batch flush skipped ({}): {}", ex.errorCode(), ex.getMessage());
                } catch (Exception ex) {
                    LOGGER.debug("Event batch flush error: {}", ex.getMessage());
                } finally {
                    eventFlushInFlight.set(false);
                }
            });
        } catch (RejectedExecutionException ex) {
            eventFlushInFlight.set(false);
        }
    }

    public void shutdown() {
        shutdownFlag.set(true);
        cancelTurnInternal("shutdown", false);
        eventCoalescer.clear();
        if (nativeRuntime != null) {
            try {
                nativeRuntime.shutdown();
            } catch (Exception ex) {
                LOGGER.debug("Native runtime shutdown threw: {}", ex.getMessage());
            }
        }
        backgroundExecutor.shutdownNow();
        lifecycleTimeoutScheduler.shutdownNow();
    }

    private String sendMessageNative(
            String requestId,
            SessionContext session,
            String trimmed,
            boolean detailRequested,
            PinnedCrosshairTarget pinnedTarget,
            long startedTurnSeq) {
        ActiveTurn turn = new ActiveTurn(
                requestId,
                session,
                trimmed,
                null,
                pinnedTarget,
                characterSwitchSeq.get(),
                startedTurnSeq,
                true);
        turn.startedCompanion.set(resolveActiveCompanion(this.gameBridge, session));
        activeTurn.set(turn);
        notifyUi(cb -> cb.onPendingChanged(true, requestId));

        long timeoutMs = Math.max(1L, nativeRuntime.defaultTimeoutMs());
        try {
            turn.lifecycleTimeoutTask = lifecycleTimeoutScheduler.schedule(
                    () -> handleNativeLifecycleTimeout(turn),
                    timeoutMs,
                    TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            if (activeTurn.compareAndSet(turn, null) && turn.terminalDelivered.compareAndSet(false, true)) {
                notifyUi(cb -> cb.onPendingChanged(false, null));
                notifyUi(cb -> cb.onError(turn.requestId, "bridge_stopped", "Aria 服务桥已停止。"));
            }
            return requestId;
        }

        GameThreadBridge bridge = this.gameBridge;
        CompletableFuture<GameThreadBridge.TurnServerCaptureResult> captureFuture;
        try {
            captureFuture = bridge.captureTurnContextForSendAsync(session, pinnedTarget);
            if (captureFuture == null) {
                captureFuture = CompletableFuture.completedFuture(new GameThreadBridge.TurnServerCaptureResult(
                        GameThreadBridge.CompanionPresenceResult.present(resolveActiveCompanion(bridge, session)),
                        TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("capture_null")),
                        null,
                        List.of()));
            }
        } catch (Exception ex) {
            LOGGER.debug("Turn context capture threw synchronously: {}", ex.getMessage());
            captureFuture = CompletableFuture.completedFuture(new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(resolveActiveCompanion(bridge, session)),
                    TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("main_hand_capture_error")),
                    null,
                    List.of()));
        }

        turn.inFlightFuture = captureFuture;
        if (turn.cancelled.get() || turn.timedOut.get() || activeTurn.get() != turn) {
            cancelLifecycleTimeout(turn);
            captureFuture.cancel(true);
            return requestId;
        }

        captureFuture.whenComplete((captureResult, captureErr) -> {
            if (!isTurnStillActive(turn)) {
                return;
            }
            if (captureErr == null
                    && captureResult != null
                    && captureResult.presence() != null
                    && !captureResult.presence().present()) {
                if (activeTurn.compareAndSet(turn, null)
                        && turn.terminalDelivered.compareAndSet(false, true)) {
                    cancelLifecycleTimeout(turn);
                    notifyUi(cb -> cb.onPendingChanged(false, null));
                    GameThreadBridge.CompanionPresenceResult sep = captureResult.presence();
                    notifyUi(cb -> cb.onError(turn.requestId, sep.errorCode(), sep.userMessage()));
                }
                return;
            }
            PlanningCompanionId startCompanion =
                    (captureResult != null && captureResult.presence() != null)
                            ? captureResult.presence().activeCompanion()
                            : resolveActiveCompanion(bridge, session);
            turn.startedCompanion.set(startCompanion);
            turn.startedMood.set(resolveVerifiedMoodOrRuntime(session, startCompanion));
            String startedDim = (captureResult != null && captureResult.presence() != null)
                    ? normalizeDimension(captureResult.presence().dimension())
                    : "";
            TurnGameContextCapture effectiveCapture =
                    (captureErr != null || captureResult == null || captureResult.turnContext() == null)
                            ? TurnGameContextCapture.fromMainHand(
                                    MainHandCaptureResult.unavailable("main_hand_capture_failed"))
                            : captureResult.turnContext();
            if (startedDim.isEmpty() && effectiveCapture.mainHand() != null) {
                startedDim = normalizeDimension(effectiveCapture.mainHand().dimension());
            }
            turn.startedDimension.set(startedDim);
            PinnedCrosshairTarget reconciledPin =
                    (captureErr != null || captureResult == null) ? null : captureResult.reconciledPinnedTarget();
            List<PerceivedObjectSnapshot> nearbyEntities =
                    (captureErr != null || captureResult == null)
                            ? List.of()
                            : captureResult.nearbyEntitiesInView();
            dispatchTurnNative(turn, effectiveCapture, reconciledPin, nearbyEntities, detailRequested);
        });
        return requestId;
    }

    private void handleNativeLifecycleTimeout(ActiveTurn turn) {
        if (turn.cancelled.get() || turn.timedOut.get()) {
            return;
        }
        if (!activeTurn.compareAndSet(turn, null)) {
            return;
        }
        if (!turn.timedOut.compareAndSet(false, true)) {
            return;
        }
        cancelLifecycleTimeout(turn);
        if (!turn.terminalDelivered.compareAndSet(false, true)) {
            return;
        }
        cancelNativeHandleOnce(turn, "timeout");
        CompletableFuture<?> future = turn.inFlightFuture;
        if (future != null) {
            future.cancel(true);
        }
        safeRollbackNativeTurn(turn);
        SessionContext currentSession = activeSession.get();
        if (currentSession == null || !currentSession.equals(turn.session)) {
            notifyUi(cb -> cb.onPendingChanged(false, null));
            return;
        }
        notifyUi(cb -> cb.onPendingChanged(false, null));
        notifyUi(cb -> cb.onError(turn.requestId, "timeout", "请求超时（等待采集或推理超过时限），已安全取消，请稍后重试。"));
    }

    private static void cancelLifecycleTimeout(ActiveTurn turn) {
        if (turn == null) {
            return;
        }
        ScheduledFuture<?> task = turn.lifecycleTimeoutTask;
        if (task != null) {
            task.cancel(false);
        }
    }

    private void dispatchTurnNative(
            ActiveTurn turn,
            TurnGameContextCapture gameContext,
            PinnedCrosshairTarget reconciledPinnedTarget,
            List<PerceivedObjectSnapshot> nearbyEntitiesInView,
            boolean detailRequested) {
        if (shutdownFlag.get() || !isTurnStillActive(turn)) {
            return;
        }
        MainHandCaptureResult capture = gameContext == null
                ? MainHandCaptureResult.unavailable("main_hand_capture_failed")
                : gameContext.mainHand();
        NativeTurnRequest initialBaseReq = NativeTurnRequest.fromCapture(
                        turn.requestId,
                        turn.session,
                        turn.playerMessage,
                        detailRequested,
                        capture)
                .withGameContext(gameContext)
                .withPinnedTarget(reconciledPinnedTarget);
        if (reconciledPinnedTarget == null && nearbyEntitiesInView != null && !nearbyEntitiesInView.isEmpty()) {
            initialBaseReq = initialBaseReq.withNearbyEntitiesInView(nearbyEntitiesInView);
        }
        final NativeTurnRequest baseReq = initialBaseReq;

        try {
            backgroundExecutor.execute(() -> {
                if (shutdownFlag.get() || !isTurnStillActive(turn)) {
                    return;
                }
                KnowledgeEvidenceBundle evidence = null;
                TurnEvidenceProvider evidenceProvider = this.turnEvidenceProvider;
                if (evidenceProvider != null) {
                    try {
                        evidence = evidenceProvider.resolveEvidence(turn.session, turn.playerMessage, gameContext);
                    } catch (Throwable ex) {
                        LOGGER.warn("TurnEvidenceProvider failed cleanly: {}", ex.getMessage());
                    }
                }
                if (shutdownFlag.get() || !isTurnStillActive(turn)) {
                    return;
                }
                PlanningTurnBundle planning = null;
                TurnPlanningProvider planningProvider = this.turnPlanningProvider;
                if (planningProvider != null && planningProvider != TurnPlanningProvider.NONE) {
                    try {
                        planning = planningProvider.preparePlanningTurn(
                                turn.requestId, turn.session, turn.playerMessage, gameContext, evidence);
                    } catch (Throwable ex) {
                        LOGGER.warn("TurnPlanningProvider failed cleanly: {}", ex.getMessage());
                    }
                }
                if (shutdownFlag.get() || !isTurnStillActive(turn)) {
                    return;
                }
                NativeTurnRequest req = evidence == null ? baseReq : baseReq.withKnowledgeEvidence(evidence);
                if (planning != null && planning.planningActive()) {
                    req = req.withPlanningContext(planning);
                } else if (planning != null && !planning.companionId().isBlank()) {
                    req = req.withCompanionId(planning.companionId());
                } else {
                    req = req.withCompanionId(resolveActiveCompanion(this.gameBridge, turn.session).id());
                }
                NativeTurnHandle handle;
                try {
                    handle = nativeRuntime.submitTurn(req);
                } catch (Throwable ex) {
                    handleNativeTurnFailure(turn, ex);
                    return;
                }
                if (handle == null) {
                    handleNativeTurnFailure(
                            turn,
                            new NativeTurnException("provider_error", "原生运行时返回了空句柄，已安全忽略。", false));
                    return;
                }
                turn.nativeHandle = handle;
                CompletableFuture<AriaProtocolModels.CompanionReplyResponse> replyFuture;
                try {
                    replyFuture = handle.future();
                } catch (Throwable ex) {
                    handleNativeTurnFailure(turn, ex);
                    return;
                }
                if (replyFuture == null) {
                    handleNativeTurnFailure(
                            turn,
                            new NativeTurnException("provider_error", "原生运行时返回了空异步结果，已安全忽略。", false));
                    return;
                }
                turn.inFlightFuture = replyFuture;

                if (turn.cancelled.get() || !isTurnStillActive(turn)) {
                    String reason = (turn.cancelReason == null || turn.cancelReason.isBlank())
                            ? "turn_no_longer_active"
                            : turn.cancelReason;
                    cancelNativeHandleOnce(turn, reason);
                    replyFuture.cancel(true);
                    safeRollbackNativeTurn(turn);
                    return;
                }

                replyFuture.whenComplete((reply, err) -> {
                    if (err != null) {
                        handleNativeTurnFailure(turn, err);
                        return;
                    }
                    handleNativeTurnReply(turn, reply);
                });
            });
        } catch (RejectedExecutionException ex) {
            if (activeTurn.compareAndSet(turn, null) && turn.terminalDelivered.compareAndSet(false, true)) {
                notifyUi(cb -> cb.onPendingChanged(false, null));
                notifyUi(cb -> cb.onError(turn.requestId, "bridge_busy", "请求队列已满，请稍后再试。"));
            }
        }
    }

    private void handleNativeTurnReply(ActiveTurn turn, AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null) {
            handleNativeTurnFailure(
                    turn,
                    new NativeTurnException("provider_error", "本地运行时返回了空回复，已安全忽略。", false));
            return;
        }
        SessionContext currentSession = activeSession.get();
        boolean matchesSession = currentSession != null
                && currentSession.equals(turn.session)
                && currentSession.matches(reply.sessionId, reply.saveId, reply.playerUuid);
        boolean matchesTurn = !turn.cancelled.get()
                && !turn.timedOut.get()
                && activeTurn.get() == turn
                && Objects.equals(turn.requestId, reply.requestId);

        if (!matchesSession || !matchesTurn) {
            safeRollbackNativeTurn(turn);
            LOGGER.debug(
                    "Discarded stale native Aria reply (req={}, replySession={})",
                    reply.requestId,
                    reply.sessionId);
            return;
        }

        GameThreadBridge bridge = this.gameBridge;
        CompletableFuture<GameThreadBridge.CompanionPresenceResult> presenceFuture;
        try {
            presenceFuture = bridge.checkCompanionPresenceAsync(turn.session);
            if (presenceFuture == null) {
                presenceFuture = CompletableFuture.completedFuture(
                        GameThreadBridge.CompanionPresenceResult.present(resolveActiveCompanion(bridge, turn.session)));
            }
        } catch (Throwable ex) {
            presenceFuture = CompletableFuture.completedFuture(
                    GameThreadBridge.CompanionPresenceResult.present(resolveActiveCompanion(bridge, turn.session)));
        }

        presenceFuture.whenComplete((presence, presErr) -> {
            if (shutdownFlag.get() || turn.cancelled.get() || turn.timedOut.get()) {
                safeRollbackNativeTurn(turn);
                return;
            }
            SessionContext liveSession = activeSession.get();
            if (liveSession == null
                    || !liveSession.equals(turn.session)
                    || !liveSession.matches(reply.sessionId, reply.saveId, reply.playerUuid)) {
                safeRollbackNativeTurn(turn);
                return;
            }
            if (!activeTurn.compareAndSet(turn, null)) {
                safeRollbackNativeTurn(turn);
                return;
            }
            if (!turn.terminalDelivered.compareAndSet(false, true)) {
                safeRollbackNativeTurn(turn);
                return;
            }
            cancelLifecycleTimeout(turn);

            if (presErr == null && presence != null && !presence.present()) {
                preserveStartedMoodIfAbsent(turn);
                turn.pendingReplyMood.set(null);
                safeRollbackNativeTurn(turn);
                notifyUi(cb -> cb.onPendingChanged(false, null));
                notifyUi(cb -> cb.onError(turn.requestId, presence.errorCode(), presence.userMessage()));
                return;
            }
            if (presErr == null
                    && presence != null
                    && presence.activeCompanion() != turn.startedCompanion.get()) {
                preserveStartedMoodIfAbsent(turn);
                turn.pendingReplyMood.set(null);
                safeRollbackNativeTurn(turn);
                notifyUi(cb -> cb.onPendingChanged(false, null));
                LOGGER.debug("Discarded mid-turn reply after companion switch ({} -> {})",
                        turn.startedCompanion.get(), presence.activeCompanion());
                return;
            }
            String startDim = normalizeDimension(turn.startedDimension.get());
            String deliveryDim = (presErr == null && presence != null)
                    ? normalizeDimension(presence.dimension())
                    : "";
            if (!dimensionsMatch(startDim, deliveryDim)) {
                preserveStartedMoodIfAbsent(turn);
                turn.pendingReplyMood.set(null);
                safeRollbackNativeTurn(turn);
                notifyUi(cb -> cb.onPendingChanged(false, null));
                LOGGER.debug("Discarded mid-turn reply after dimension change ({} -> {})", startDim, deliveryDim);
                return;
            }
            notifyUi(cb -> cb.onPendingChanged(false, null));

            if (nativeRuntime.mode() == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
                updateConnectionState(ConnectionState.CONNECTED_FAKE, "纯 Java 离线测试模式（无外部后端）");
            } else if ("java_live".equalsIgnoreCase(reply.mode) || "live".equalsIgnoreCase(reply.mode)) {
                updateConnectionState(ConnectionState.CONNECTED_LIVE, "纯 Java 正式模式（已连接云端模型）");
            } else if ("ok".equalsIgnoreCase(reply.status)
                    && ("java_local_planning".equalsIgnoreCase(reply.mode)
                            || "local_command".equalsIgnoreCase(reply.mode))) {
                // Keep existing connectionState unchanged on ok local planning / local control replies (P2 #1).
            } else {
                updateConnectionState(ConnectionState.DEGRADED, "纯 Java 正式模式（J2 接入云端模型）");
            }

            validateAndApplyReplyAction(
                    turn,
                    reply,
                    bridge,
                    () -> deliverNativeReplyBody(turn, reply, bridge, startDim, deliveryDim));
        });
    }

    private void deliverNativeReplyBody(
            ActiveTurn turn,
            AriaProtocolModels.CompanionReplyResponse reply,
            GameThreadBridge bridge,
            String startDim,
            String deliveryDim) {
        if (shutdownFlag.get() || turn.cancelled.get()) {
            turn.pendingReplyMood.set(null);
            safeRollbackNativeTurn(turn);
            return;
        }
        if ("ok".equalsIgnoreCase(reply.status)) {
            CompanionMood explicitMood =
                    reply.moodExplicit ? CompanionMood.tryFromId(reply.mood).orElse(null) : null;
            CompanionMood deferredReplyMood = turn.pendingReplyMood.getAndSet(null);
            CompanionMood prevVerified =
                    resolveVerifiedMoodOrRuntime(turn.session, turn.startedCompanion.get());
            CompanionMood nextVerifiedMood = deferredReplyMood != null
                    ? deferredReplyMood
                    : (explicitMood != null && explicitMood != prevVerified ? explicitMood : null);
            if (nextVerifiedMood != null) {
                verifiedMoodByKey.put(moodKey(turn.session, turn.startedCompanion.get()), nextVerifiedMood);
                notifyUi(cb -> cb.onMoodChanged(nextVerifiedMood, "reply"));
            }

            CompanionGesture gesture = CompanionGesture.fromId(reply.gesture);
            if (explicitMood != null || (gesture != null && gesture != CompanionGesture.NONE)) {
                String expectedCueDim = !deliveryDim.isEmpty() ? deliveryDim : startDim;
                try {
                    bridge.applyCompanionCuesOnServerThread(
                            turn.session,
                            explicitMood,
                            reply.moodExplicit,
                            gesture,
                            false,
                            "",
                            false,
                            0.0D,
                            0.0D,
                            0.0D,
                            expectedCueDim);
                } catch (Throwable ex) {
                    LOGGER.debug("applyCompanionCuesOnServerThread failed cleanly: {}", ex.getMessage());
                }
            }
        } else {
            turn.pendingReplyMood.set(null);
        }

        if (!"silent".equalsIgnoreCase(reply.status) && !"cancelled".equalsIgnoreCase(reply.status)) {
            notifyUi(cb -> cb.onReplyReceived(reply));
            if (reply.overheadBubble != null && !reply.overheadBubble.isBlank()) {
                String speaker = (reply.speaker == null || reply.speaker.isBlank()) ? "Aria" : reply.speaker;
                String bubble = truncate(reply.overheadBubble.trim(), 64);
                notifyUi(cb -> cb.onOverheadBubble(speaker, bubble, DEFAULT_BUBBLE_DURATION_MS));
                bridge.showOverheadBubbleOnCompanion(turn.session, bubble, DEFAULT_BUBBLE_DURATION_MS);
            }
        }
    }

    private void handleNativeTurnFailure(ActiveTurn turn, Throwable rawErr) {
        Throwable unwrapped = unwrap(rawErr);
        if (turn.cancelled.get()
                || turn.timedOut.get()
                || unwrapped instanceof java.util.concurrent.CancellationException
                || (unwrapped instanceof NativeTurnException nte
                        && "cancelled".equalsIgnoreCase(nte.errorCode()))) {
            cancelLifecycleTimeout(turn);
            if (activeTurn.compareAndSet(turn, null)) {
                notifyUi(cb -> cb.onPendingChanged(false, null));
            }
            return;
        }
        SessionContext currentSession = activeSession.get();
        if (currentSession == null || !currentSession.equals(turn.session)) {
            cancelLifecycleTimeout(turn);
            if (activeTurn.compareAndSet(turn, null)) {
                notifyUi(cb -> cb.onPendingChanged(false, null));
            }
            return;
        }
        if (!activeTurn.compareAndSet(turn, null)) {
            return;
        }
        if (!turn.terminalDelivered.compareAndSet(false, true)) {
            return;
        }
        cancelLifecycleTimeout(turn);

        String errorCode;
        String userMessage;
        if (unwrapped instanceof NativeTurnException nte) {
            errorCode = nte.errorCode();
            userMessage = nte.userMessage();
        } else {
            errorCode = "provider_error";
            String detail = unwrapped == null ? "" : unwrapped.getMessage();
            userMessage = (detail == null || detail.isBlank())
                    ? "本地推理暂时失败（provider_error），请稍后重试。"
                    : "本地推理暂时失败：" + truncate(detail, 200);
        }

        if ("live_provider_not_configured".equals(errorCode)) {
            updateConnectionState(ConnectionState.DEGRADED, "纯 Java 正式模式（尚未配置云端模型）");
        } else if ("missing_api_key".equals(errorCode)
                || "auth_failed".equals(errorCode)
                || "invalid_configuration".equals(errorCode)) {
            updateConnectionState(ConnectionState.DEGRADED, userMessage);
        }

        String finalCode = errorCode;
        String finalMsg = userMessage;
        notifyUi(cb -> cb.onPendingChanged(false, null));
        notifyUi(cb -> cb.onError(turn.requestId, finalCode, finalMsg));
    }

    /**
     * Synchronizes native connection badge state after in-game cloud settings are saved or cleared.
     */
    public void syncNativeConnectionState(ConnectionState state, String detail) {
        if (nativeRuntime == null || state == null) {
            return;
        }
        if (activeSession.get() != null) {
            updateConnectionState(state, detail == null ? "" : detail);
        }
    }

    private void updateNativeConnectionState() {
        if (nativeRuntime == null) {
            return;
        }
        if (nativeRuntime.mode() == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
            updateConnectionState(ConnectionState.CONNECTED_FAKE, "纯 Java 离线测试模式（无外部后端）");
        } else {
            updateConnectionState(ConnectionState.DEGRADED, "纯 Java 正式模式（J2 接入云端模型）");
        }
    }

    private void safeNotifyNativeSessionChanged(SessionContext newSessionOrNull) {
        if (nativeRuntime == null) {
            return;
        }
        try {
            nativeRuntime.onSessionChanged(newSessionOrNull);
        } catch (Exception ex) {
            LOGGER.debug("Native runtime onSessionChanged threw: {}", ex.getMessage());
        }
    }

    private void cancelNativeHandleOnce(ActiveTurn turn, String reason) {
        if (nativeRuntime == null || turn == null) {
            return;
        }
        NativeTurnHandle handle = turn.nativeHandle;
        if (handle == null) {
            return;
        }
        if (!turn.nativeCancelDispatched.compareAndSet(false, true)) {
            return;
        }
        try {
            handle.cancel(reason);
        } catch (Exception ex) {
            LOGGER.debug("Native handle cancel threw for {}: {}", turn.requestId, ex.getMessage());
        }
        safeCancelNativeRuntime(turn.requestId, reason);
    }

    private void safeCancelNativeRuntime(String requestId, String reason) {
        if (nativeRuntime == null || requestId == null || requestId.isBlank()) {
            return;
        }
        try {
            nativeRuntime.cancel(requestId, reason);
        } catch (Exception ex) {
            LOGGER.debug("Native runtime cancel threw for {}: {}", requestId, ex.getMessage());
        }
    }

    private void dispatchTurnHttp(
            ActiveTurn turn, AriaProtocolModels.WorldSnapshot snapshot, boolean detailRequested) {
        if (shutdownFlag.get() || !isTurnStillActive(turn)) {
            return;
        }
        AriaProtocolModels.PlayerMessageRequest req = new AriaProtocolModels.PlayerMessageRequest();
        req.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        req.requestId = turn.requestId;
        req.sessionId = turn.session.sessionId();
        req.saveId = turn.session.saveId();
        req.playerUuid = turn.session.playerUuid();
        req.timestampMs = System.currentTimeMillis();
        req.message = turn.playerMessage;
        req.snapshot = snapshot;
        req.directLocalCommand = turn.directLocalAction == null ? null : turn.directLocalAction.name();
        req.silentMode = silentMode.get();
        req.detailRequested = detailRequested;

        try {
            backgroundExecutor.execute(() -> {
                if (!isTurnStillActive(turn)) {
                    return;
                }
                CompletableFuture<AriaProtocolModels.CompanionReplyResponse> httpFuture;
                try {
                    httpFuture = httpClient.postTurnAsync(req);
                } catch (AriaHttpClient.AriaHttpException ex) {
                    handleTurnFailure(turn, ex);
                    return;
                } catch (Exception ex) {
                    handleTurnFailure(turn, new AriaHttpClient.AriaHttpException(
                            "bridge_error", 0, true, ex.getMessage(), ex));
                    return;
                }
                turn.inFlightFuture = httpFuture;
                if (turn.cancelled.get()) {
                    httpFuture.cancel(true);
                    return;
                }
                httpFuture.whenComplete((reply, err) -> {
                    if (err != null) {
                        Throwable unwrapped = unwrap(err);
                        if (turn.cancelled.get() || unwrapped instanceof java.util.concurrent.CancellationException) {
                            return;
                        }
                        AriaHttpClient.AriaHttpException httpEx = (unwrapped instanceof AriaHttpClient.AriaHttpException h)
                                ? h
                                : new AriaHttpClient.AriaHttpException("backend_offline", 0, true,
                                        unwrapped.getMessage() == null ? "Request failed" : unwrapped.getMessage(),
                                        unwrapped);
                        handleTurnFailure(turn, httpEx);
                        return;
                    }
                    handleTurnReply(turn, reply);
                });
            });
        } catch (RejectedExecutionException ex) {
            if (activeTurn.compareAndSet(turn, null)) {
                notifyUi(cb -> cb.onPendingChanged(false, null));
                notifyUi(cb -> cb.onError(turn.requestId, "bridge_busy", "请求队列已满，请稍后再试。"));
            }
        }
    }

    private void handleTurnReply(ActiveTurn turn, AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null) {
            handleTurnFailure(turn, new AriaHttpClient.AriaHttpException(
                    "malformed_response", 200, false, "Null reply from backend"));
            return;
        }
        SessionContext currentSession = activeSession.get();
        boolean matchesSession = currentSession != null
                && currentSession.equals(turn.session)
                && currentSession.matches(reply.sessionId, reply.saveId, reply.playerUuid);
        boolean matchesTurn = !turn.cancelled.get()
                && activeTurn.get() == turn
                && Objects.equals(turn.requestId, reply.requestId);

        if (!matchesSession || !matchesTurn) {
            LOGGER.debug("Discarded stale Aria reply (req={}, replySession={})", reply.requestId, reply.sessionId);
            if (reply.action != null && reply.action.type != null && !"NONE".equalsIgnoreCase(reply.action.type)) {
                String safeType = AllowedActionType.parseSafe(reply.action.type)
                        .map(Enum::name)
                        .orElse(AllowedActionType.NONE.name());
                submitActionResultAsync(
                        reply.action.actionId,
                        reply.requestId,
                        new SessionContext(reply.sessionId, reply.saveId, reply.playerUuid),
                        safeType,
                        "rejected_stale",
                        "Session, save, or active request changed before reply arrived");
            }
            return;
        }

        if (!activeTurn.compareAndSet(turn, null)) {
            return;
        }
        notifyUi(cb -> cb.onPendingChanged(false, null));

        if ("live".equalsIgnoreCase(reply.mode)) {
            updateConnectionState(ConnectionState.CONNECTED_LIVE, "已连接本地后端（云端模式）");
        } else if ("fake".equalsIgnoreCase(reply.mode)) {
            updateConnectionState(ConnectionState.CONNECTED_FAKE, "已连接本地后端（离线演示模式）");
        } else {
            updateConnectionState(ConnectionState.DEGRADED, "已连接本地后端（降级模式）");
        }

        GameThreadBridge bridge = this.gameBridge;
        validateAndApplyReplyAction(turn, reply, bridge, () -> {
            if (shutdownFlag.get() || turn.cancelled.get()) {
                return;
            }
            if (!"silent".equalsIgnoreCase(reply.status) && !"cancelled".equalsIgnoreCase(reply.status)) {
                notifyUi(cb -> cb.onReplyReceived(reply));
                if (reply.overheadBubble != null && !reply.overheadBubble.isBlank()) {
                    String speaker = (reply.speaker == null || reply.speaker.isBlank()) ? "Aria" : reply.speaker;
                    String bubble = truncate(reply.overheadBubble.trim(), 64);
                    notifyUi(cb -> cb.onOverheadBubble(speaker, bubble, DEFAULT_BUBBLE_DURATION_MS));
                    if (bridge != null) {
                        bridge.showOverheadBubbleOnCompanion(turn.session, bubble, DEFAULT_BUBBLE_DURATION_MS);
                    }
                }
            }
        });
    }

    private void validateAndApplyReplyAction(
            ActiveTurn turn,
            AriaProtocolModels.CompanionReplyResponse reply,
            GameThreadBridge bridge,
            Runnable deliverReply) {
        reply.actionAppliedVerified = false;
        if (reply.action == null) {
            reply.action = new AriaProtocolModels.AllowedAction();
            deliverReply.run();
            return;
        }
        String rawType = reply.action.type == null ? "NONE" : reply.action.type.trim();
        String actionId = (reply.action.actionId == null || reply.action.actionId.isBlank())
                ? "act-" + UUID.randomUUID()
                : reply.action.actionId;
        ActionAllowlist.ValidationResult validation =
                ActionAllowlist.validate(rawType, turn.playerMessage, false);

        if (validation == ActionAllowlist.ValidationResult.REJECTED_INVALID) {
            reply.action.type = AllowedActionType.NONE.name();
            submitActionResultAsync(
                    actionId,
                    reply.requestId,
                    turn.session,
                    AllowedActionType.NONE.name(),
                    "rejected_invalid",
                    "Rejected unknown or malformed action type: " + truncate(rawType, 80));
            deliverReply.run();
            return;
        }

        AllowedActionType parsedAction = AllowedActionType.parseSafe(rawType).orElse(AllowedActionType.NONE);
        if (validation == ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED) {
            reply.action.type = AllowedActionType.NONE.name();
            submitActionResultAsync(
                    actionId,
                    reply.requestId,
                    turn.session,
                    parsedAction.name(),
                    "rejected_unauthorized",
                    "Movement action rejected without explicit player command intent");
            deliverReply.run();
            return;
        }

        if (parsedAction == AllowedActionType.NONE) {
            deliverReply.run();
            return;
        }

        if (turn.directLocalAction == parsedAction) {
            submitActionResultAsync(
                    actionId,
                    reply.requestId,
                    turn.session,
                    parsedAction.name(),
                    "applied",
                    "Already applied immediately via direct local player command");
            deliverReply.run();
            return;
        }

        if (!"ok".equalsIgnoreCase(reply.status)) {
            reply.action.type = AllowedActionType.NONE.name();
            clearUnappliedMovementBubble(reply, parsedAction);
            deliverReply.run();
            return;
        }

        if (bridge == null || bridge == GameThreadBridge.NO_OP) {
            finishUnappliedReplyAction(
                    turn,
                    reply,
                    bridge,
                    actionId,
                    parsedAction,
                    GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE,
                    "No server bridge attached for action execution",
                    NOTE_COMPANION_UNAVAILABLE,
                    deliverReply);
            return;
        }

        final String reason = reply.action.reason == null ? "" : reply.action.reason;
        final AtomicBoolean delivered = new AtomicBoolean(false);
        final AtomicReference<ScheduledFuture<?>> safetyTimeoutRef = new AtomicReference<>(null);

        try {
            bridge.runOnServerThread(() -> {
                if (!delivered.compareAndSet(false, true)) {
                    return;
                }
                cancelScheduledTask(safetyTimeoutRef.get());
                if (shutdownFlag.get() || turn.cancelled.get()) {
                    preserveStartedMoodIfAbsent(turn);
                    turn.pendingReplyMood.set(null);
                    safeRollbackNativeTurn(turn);
                    submitActionResultAsync(
                            actionId,
                            reply.requestId,
                            turn.session,
                            parsedAction.name(),
                            "rejected_stale",
                            "Turn cancelled, timed out, or shut down before server-thread action application");
                    return;
                }
                if (!isReplyActionSessionCurrent(bridge, turn)) {
                    finishUnappliedReplyAction(
                            turn,
                            reply,
                            bridge,
                            actionId,
                            parsedAction,
                            GameThreadBridge.ApplyOutcome.REJECTED_STALE,
                            "Session or active companion became stale before server-thread action application",
                            null,
                            deliverReply);
                    return;
                }
                if (turn.nativeTurn) {
                    GameThreadBridge.CompanionPresenceResult presence =
                            safeCheckCompanionPresenceOnServerThread(bridge, turn);
                    if (presence != null && !presence.present()) {
                        reply.actionAppliedVerified = false;
                        reply.action.type = AllowedActionType.NONE.name();
                        preserveStartedMoodIfAbsent(turn);
                        turn.pendingReplyMood.set(null);
                        safeRollbackNativeTurn(turn);
                        submitActionResultAsync(
                                actionId,
                                reply.requestId,
                                turn.session,
                                parsedAction.name(),
                                "failed_unavailable",
                                "Companion became separated before server-thread action application");
                        notifyUi(cb -> cb.onError(turn.requestId, presence.errorCode(), presence.userMessage()));
                        return;
                    }
                    if (presence != null
                            && (presence.activeCompanion() != turn.startedCompanion.get()
                                    || !dimensionsMatch(
                                            normalizeDimension(turn.startedDimension.get()),
                                            normalizeDimension(presence.dimension())))) {
                        preserveStartedMoodIfAbsent(turn);
                        turn.pendingReplyMood.set(null);
                        safeRollbackNativeTurn(turn);
                        submitActionResultAsync(
                                actionId,
                                reply.requestId,
                                turn.session,
                                parsedAction.name(),
                                "rejected_stale",
                                "Companion or dimension changed before server-thread action application");
                        return;
                    }
                }

                GameThreadBridge.ApplyOutcome outcome = executeCompanionActionSafely(
                        bridge, turn, parsedAction, reason);

                if (shutdownFlag.get() || turn.cancelled.get()) {
                    preserveStartedMoodIfAbsent(turn);
                    turn.pendingReplyMood.set(null);
                    safeRollbackNativeTurn(turn);
                    submitActionResultAsync(
                            actionId,
                            reply.requestId,
                            turn.session,
                            parsedAction.name(),
                            "rejected_stale",
                            "Turn cancelled, timed out, or shut down during server-thread action application");
                    return;
                }

                if (outcome == GameThreadBridge.ApplyOutcome.APPLIED) {
                    reply.action.type = parsedAction.name();
                    reply.actionAppliedVerified = true;
                    submitActionResultAsync(
                            actionId,
                            reply.requestId,
                            turn.session,
                            parsedAction.name(),
                            "applied",
                            "Server-thread action execution outcome: applied");
                    deliverReply.run();
                    return;
                }

                finishUnappliedReplyAction(
                        turn,
                        reply,
                        bridge,
                        actionId,
                        parsedAction,
                        outcome,
                        "Server-thread action execution outcome: " + toOutcomeWire(outcome),
                        NOTE_COMPANION_UNAVAILABLE,
                        deliverReply);
            });
        } catch (Throwable ex) {
            LOGGER.debug("Failed to schedule server-thread reply action: {}", ex.getMessage());
            if (delivered.compareAndSet(false, true)) {
                cancelScheduledTask(safetyTimeoutRef.get());
                finishUnappliedReplyAction(
                        turn,
                        reply,
                        bridge,
                        actionId,
                        parsedAction,
                        GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE,
                        "Server-thread scheduling threw: " + truncate(ex.getMessage(), 120),
                        NOTE_ACTION_SCHEDULE_FAILED,
                        deliverReply);
            }
            return;
        }

        long safetyTimeoutMs = Math.max(1L, this.actionApplySafetyTimeoutMs);
        if (!delivered.get() && !shutdownFlag.get() && !turn.cancelled.get()) {
            try {
                ScheduledFuture<?> timeoutTask = lifecycleTimeoutScheduler.schedule(() -> {
                    if (!delivered.compareAndSet(false, true)) {
                        return;
                    }
                    finishUnappliedReplyAction(
                            turn,
                            reply,
                            bridge,
                            actionId,
                            parsedAction,
                            GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE,
                            "Server-thread action application timed out before reply delivery",
                            NOTE_ACTION_APPLY_TIMEOUT,
                            deliverReply);
                }, safetyTimeoutMs, TimeUnit.MILLISECONDS);
                safetyTimeoutRef.set(timeoutTask);
                if (delivered.get()) {
                    timeoutTask.cancel(false);
                }
            } catch (RejectedExecutionException ignored) {
                // Bridge is shutting down.
            }
        }
    }

    private void preserveStartedMoodIfAbsent(ActiveTurn turn) {
        if (turn == null || turn.session == null) {
            return;
        }
        verifiedMoodByKey.putIfAbsent(
                moodKey(turn.session, turn.startedCompanion.get()),
                turn.startedMood.get() == null ? CompanionMood.CALM : turn.startedMood.get());
    }

    private static GameThreadBridge.CompanionPresenceResult safeCheckCompanionPresenceOnServerThread(
            GameThreadBridge bridge, ActiveTurn turn) {
        if (bridge == null || turn == null) {
            return null;
        }
        try {
            return bridge.checkCompanionPresenceOnServerThread(turn.session);
        } catch (Throwable ex) {
            LOGGER.debug("checkCompanionPresenceOnServerThread threw cleanly: {}", ex.getMessage());
            return null;
        }
    }

    private GameThreadBridge.ApplyOutcome executeCompanionActionSafely(
            GameThreadBridge bridge,
            ActiveTurn turn,
            AllowedActionType parsedAction,
            String reason) {
        GameThreadBridge.ApplyOutcome outcome;
        try {
            outcome = bridge.applyCompanionActionOnServerThread(turn.session, parsedAction, reason);
        } catch (Throwable ex) {
            LOGGER.debug("Server-thread reply action application threw cleanly: {}", ex.getMessage());
            outcome = GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE;
        }
        if (outcome == null) {
            outcome = GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE;
        }
        if (outcome == GameThreadBridge.ApplyOutcome.APPLIED
                && (shutdownFlag.get()
                        || turn.cancelled.get()
                        || !isReplyActionSessionCurrent(bridge, turn))) {
            return GameThreadBridge.ApplyOutcome.REJECTED_STALE;
        }
        return outcome;
    }

    private void finishUnappliedReplyAction(
            ActiveTurn turn,
            AriaProtocolModels.CompanionReplyResponse reply,
            GameThreadBridge bridge,
            String actionId,
            AllowedActionType parsedAction,
            GameThreadBridge.ApplyOutcome outcome,
            String detail,
            String unavailableNote,
            Runnable deliverReply) {
        reply.actionAppliedVerified = false;
        reply.action.type = AllowedActionType.NONE.name();
        boolean bridgeCurrent = (bridge == null || bridge == GameThreadBridge.NO_OP)
                || isReplyActionSessionCurrent(bridge, turn);
        boolean current = !shutdownFlag.get()
                && !turn.cancelled.get()
                && Objects.equals(activeSession.get(), turn.session)
                && turn.startedSwitchSeq == characterSwitchSeq.get()
                && turn.startedTurnSeq == turnDispatchSeq.get()
                && bridgeCurrent;
        GameThreadBridge.ApplyOutcome effectiveOutcome = current
                ? outcome
                : GameThreadBridge.ApplyOutcome.REJECTED_STALE;
        submitActionResultAsync(
                actionId,
                reply.requestId,
                turn.session,
                parsedAction.name(),
                toOutcomeWire(effectiveOutcome),
                detail);
        if (!current) {
            preserveStartedMoodIfAbsent(turn);
            turn.pendingReplyMood.set(null);
            safeRollbackNativeTurn(turn);
            return;
        }
        if (effectiveOutcome == GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE) {
            appendUnappliedActionNote(reply, parsedAction, unavailableNote);
        }
        clearUnappliedMovementBubble(reply, parsedAction);
        deliverReply.run();
    }

    private static void clearUnappliedMovementBubble(
            AriaProtocolModels.CompanionReplyResponse reply, AllowedActionType parsedAction) {
        if ((parsedAction == AllowedActionType.FOLLOW || parsedAction == AllowedActionType.STAY)
                && reply != null
                && reply.overheadBubble != null
                && PresentationTextGuard.hasUnsupportedActionAssertion(reply.overheadBubble)) {
            reply.overheadBubble = null;
        }
    }

    private static String toOutcomeWire(GameThreadBridge.ApplyOutcome outcome) {
        return switch (outcome) {
            case APPLIED -> "applied";
            case REJECTED_STALE -> "rejected_stale";
            case FAILED_UNAVAILABLE -> "failed_unavailable";
        };
    }

    private boolean isReplyActionSessionCurrent(GameThreadBridge bridge, ActiveTurn turn) {
        SessionContext liveSession = activeSession.get();
        if (liveSession == null || !liveSession.equals(turn.session)) {
            return false;
        }
        if (!safeIsSessionStillCurrent(bridge, turn.session)) {
            return false;
        }
        return turn.startedSwitchSeq == characterSwitchSeq.get()
                && turn.startedTurnSeq == turnDispatchSeq.get()
                && resolveActiveCompanion(bridge, turn.session) == turn.startedCompanion.get();
    }

    private static boolean safeIsSessionStillCurrent(GameThreadBridge bridge, SessionContext session) {
        if (bridge == null || session == null) {
            return false;
        }
        try {
            return bridge.isSessionStillCurrent(session);
        } catch (Throwable ex) {
            return false;
        }
    }

    private static void cancelScheduledTask(ScheduledFuture<?> task) {
        if (task != null) {
            task.cancel(false);
        }
    }

    private static void appendUnappliedActionNote(
            AriaProtocolModels.CompanionReplyResponse reply, AllowedActionType action, String note) {
        if (reply == null
                || note == null
                || note.isBlank()
                || (action != AllowedActionType.FOLLOW && action != AllowedActionType.STAY)) {
            return;
        }
        if (reply.dialogue == null || reply.dialogue.isBlank()) {
            reply.dialogue = note;
        } else if (!reply.dialogue.contains(note)) {
            reply.dialogue = reply.dialogue + "\n" + note;
        }
    }

    private void handleProactiveReply(SessionContext session, AriaProtocolModels.CompanionReplyResponse proactive) {
        if (silentMode.get() || proactive == null || "silent".equalsIgnoreCase(proactive.status)) {
            return;
        }
        SessionContext live = activeSession.get();
        if (live == null || !live.equals(session)
                || !live.matches(proactive.sessionId, proactive.saveId, proactive.playerUuid)) {
            return;
        }
        // Proactive notes MUST NEVER trigger unrequested movement.
        proactive.actionAppliedVerified = false;
        if (proactive.action != null && proactive.action.type != null) {
            ActionAllowlist.ValidationResult check =
                    ActionAllowlist.validate(proactive.action.type, "", false);
            if (check != ActionAllowlist.ValidationResult.ALLOWED) {
                proactive.action.type = AllowedActionType.NONE.name();
            }
        }
        notifyUi(cb -> cb.onReplyReceived(proactive));
        if (proactive.overheadBubble != null && !proactive.overheadBubble.isBlank()) {
            String speaker = (proactive.speaker == null || proactive.speaker.isBlank()) ? "Aria" : proactive.speaker;
            String bubble = truncate(proactive.overheadBubble.trim(), 64);
            notifyUi(cb -> cb.onOverheadBubble(speaker, bubble, DEFAULT_BUBBLE_DURATION_MS));
            gameBridge.showOverheadBubbleOnCompanion(session, bubble, DEFAULT_BUBBLE_DURATION_MS);
        }
    }

    private void handleTurnFailure(ActiveTurn turn, AriaHttpClient.AriaHttpException ex) {
        if (turn.cancelled.get() || !activeTurn.compareAndSet(turn, null)) {
            return;
        }
        notifyUi(cb -> cb.onPendingChanged(false, null));

        String code = ex.errorCode() == null ? "backend_offline" : ex.errorCode();
        if ("backend_offline".equals(code) || "missing_auth_token".equals(code)) {
            updateConnectionState(ConnectionState.OFFLINE, "本地后端未连接，本地跟随/停留控制可用");
        } else if ("unauthorized".equals(code)) {
            updateConnectionState(ConnectionState.DEGRADED, "本地令牌验证失败，请重启 Aria 后端");
        } else {
            updateConnectionState(ConnectionState.DEGRADED, "本地后端响应异常（" + code + "）");
        }

        // If this turn was already a direct local command, reflect its real server-thread outcome.
        if (turn.directLocalAction != null) {
            java.util.Map.Entry<String, CompletableFuture<GameThreadBridge.ApplyOutcome>> pending =
                    pendingDirectLocalOutcome.get();
            CompletableFuture<GameThreadBridge.ApplyOutcome> outcomeFuture;
            if (pending != null && Objects.equals(turn.requestId, pending.getKey())) {
                pendingDirectLocalOutcome.compareAndSet(pending, null);
                outcomeFuture = pending.getValue();
            } else {
                outcomeFuture = applyDirectLocalActionAsync(
                        turn.session, turn.directLocalAction, "direct_player_message");
            }
            deliverLocalDirectReply(turn.requestId, turn.session, turn.directLocalAction, outcomeFuture);
            return;
        }

        String userMsg = switch (code) {
            case "missing_auth_token", "backend_offline" ->
                    "本地 Aria 后端尚未连接，暂时无法推理；跟随/停留等本地指令仍可直接使用。";
            case "unauthorized" ->
                    "本地服务鉴权失败，请检查并重启 Aria Python 服务。";
            case "malformed_response" ->
                    "收到格式异常的回复，已安全忽略，请重试。";
            case "payload_too_large" ->
                    "本次状态快照体积过大，已安全拦截。";
            default ->
                    "本地 Aria 服务暂时没有响应（" + code + "），你可以稍后再试或继续使用本地跟随/停留。";
        };
        notifyUi(cb -> cb.onError(turn.requestId, code, userMsg));
    }

    private final AtomicReference<java.util.Map.Entry<String, CompletableFuture<GameThreadBridge.ApplyOutcome>>>
            pendingDirectLocalOutcome = new AtomicReference<>(null);

    private void deliverLocalSilentModeReply(String requestId, SessionContext session, boolean silent) {
        GameThreadBridge bridge = this.gameBridge;
        String speaker = resolveActiveCompanionSpeaker(bridge, session);
        String text = silent ? "好，我先不主动打扰你。" : "收到，有重要情况我会提醒你。";
        AriaProtocolModels.CompanionReplyResponse localReply = new AriaProtocolModels.CompanionReplyResponse();
        localReply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        localReply.requestId = requestId;
        localReply.sessionId = session.sessionId();
        localReply.saveId = session.saveId();
        localReply.playerUuid = session.playerUuid();
        localReply.timestampMs = System.currentTimeMillis();
        localReply.status = "ok";
        localReply.speaker = speaker;
        localReply.dialogue = text;
        localReply.overheadBubble = text;
        localReply.mode = "local_command";
        localReply.action = new AriaProtocolModels.AllowedAction();
        localReply.action.actionId = "act-local-" + UUID.randomUUID();
        localReply.action.type = AllowedActionType.NONE.name();
        localReply.action.requiresExplicitIntent = false;
        localReply.action.reason = "Silent mode updated locally without model inference.";
        localReply.actionAppliedVerified = false;
        notifyUi(cb -> {
            if (isDirectLocalSessionCurrent(bridge, session)) {
                cb.onReplyReceived(localReply);
            }
        });
    }

    private void deliverLocalDirectReply(
            String requestId,
            SessionContext session,
            AllowedActionType action,
            CompletableFuture<GameThreadBridge.ApplyOutcome> outcomeFuture) {
        if (session == null || action == null || action == AllowedActionType.NONE) {
            return;
        }
        GameThreadBridge bridge = this.gameBridge;
        PlanningCompanionId companionAtIssue = resolveActiveCompanion(bridge, session);
        CompletableFuture<GameThreadBridge.ApplyOutcome> effectiveFuture = outcomeFuture != null
                ? outcomeFuture
                : CompletableFuture.completedFuture(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        AtomicBoolean delivered = new AtomicBoolean(false);
        effectiveFuture.whenComplete((rawOutcome, err) -> {
            if (!delivered.compareAndSet(false, true)) {
                return;
            }
            if (shutdownFlag.get()) {
                return;
            }
            GameThreadBridge.ApplyOutcome outcome =
                    (err != null || rawOutcome == null) ? GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE : rawOutcome;
            if (outcome == GameThreadBridge.ApplyOutcome.REJECTED_STALE) {
                return;
            }
            if (!isDirectLocalSessionCurrent(bridge, session)) {
                return;
            }
            PlanningCompanionId currentCompanion = resolveActiveCompanion(bridge, session);
            if (outcome == GameThreadBridge.ApplyOutcome.APPLIED && currentCompanion != companionAtIssue) {
                return;
            }

            String speaker = resolveActiveCompanionSpeaker(bridge, session);
            if (outcome != GameThreadBridge.ApplyOutcome.APPLIED) {
                String absentMsg = buildCompanionAbsentMessage(speaker, action);
                notifyUi(cb -> {
                    if (!isDirectLocalSessionCurrent(bridge, session)) {
                        return;
                    }
                    cb.onError(requestId, "companion_absent", absentMsg);
                });
                return;
            }

            String text = switch (action) {
                case FOLLOW -> "好，我跟着你。";
                case STAY -> "行，我先在这儿等你。";
                case LOOK_AT_PLAYER -> "我在听。";
                case NONE -> "";
            };
            AriaProtocolModels.CompanionReplyResponse localReply = new AriaProtocolModels.CompanionReplyResponse();
            localReply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
            localReply.requestId = requestId;
            localReply.sessionId = session.sessionId();
            localReply.saveId = session.saveId();
            localReply.playerUuid = session.playerUuid();
            localReply.timestampMs = System.currentTimeMillis();
            localReply.status = nativeRuntime != null ? "ok" : "degraded";
            localReply.speaker = speaker;
            localReply.dialogue = text;
            localReply.overheadBubble = text;
            localReply.mode = nativeRuntime != null ? "local_command" : "offline_fallback";
            localReply.action = new AriaProtocolModels.AllowedAction();
            localReply.action.actionId = "act-local-" + UUID.randomUUID();
            localReply.action.type = action.name();
            localReply.action.requiresExplicitIntent = true;
            localReply.action.reason = nativeRuntime != null
                    ? "Executed locally on game thread without model inference."
                    : "Executed locally without backend.";
            localReply.actionAppliedVerified = true;

            notifyUi(cb -> {
                if (!isDirectLocalSessionCurrent(bridge, session)
                        || resolveActiveCompanion(bridge, session) != companionAtIssue) {
                    return;
                }
                cb.onReplyReceived(localReply);
            });
            if (!text.isEmpty()) {
                notifyUi(cb -> {
                    if (!isDirectLocalSessionCurrent(bridge, session)) {
                        return;
                    }
                    cb.onOverheadBubble(speaker, text, DEFAULT_BUBBLE_DURATION_MS);
                });
                if (bridge != null) {
                    try {
                        bridge.showOverheadBubbleOnCompanion(session, text, DEFAULT_BUBBLE_DURATION_MS);
                    } catch (Throwable ex) {
                        LOGGER.debug("showOverheadBubbleOnCompanion failed safely: {}", ex.getMessage());
                    }
                }
            }
            enqueueCompanionControlEvent(session, action);
        });
    }

    private boolean isDirectLocalSessionCurrent(GameThreadBridge bridge, SessionContext session) {
        if (shutdownFlag.get() || session == null) {
            return false;
        }
        SessionContext current = activeSession.get();
        if (current == null || !current.equals(session)) {
            return false;
        }
        if (bridge != null && bridge != GameThreadBridge.NO_OP) {
            try {
                return bridge.isSessionStillCurrent(session);
            } catch (Throwable ex) {
                return false;
            }
        }
        return true;
    }

    private static com.aria.companion.protocol.PlanningCompanionId resolveActiveCompanion(
            GameThreadBridge bridge, SessionContext session) {
        if (bridge == null) {
            return com.aria.companion.protocol.PlanningCompanionId.ARIA;
        }
        try {
            com.aria.companion.protocol.PlanningCompanionId companion = bridge.activeCompanion(session);
            return companion == null ? com.aria.companion.protocol.PlanningCompanionId.ARIA : companion;
        } catch (Throwable ex) {
            return com.aria.companion.protocol.PlanningCompanionId.ARIA;
        }
    }

    private static String resolveActiveCompanionSpeaker(GameThreadBridge bridge, SessionContext session) {
        String displayName = resolveActiveCompanion(bridge, session).displayName();
        return (displayName == null || displayName.isBlank()) ? "Aria" : displayName;
    }

    private static String buildCompanionAbsentMessage(String speaker, AllowedActionType action) {
        String name = (speaker == null || speaker.isBlank()) ? "Aria" : speaker;
        String actionLabel = switch (action) {
            case FOLLOW -> "跟随";
            case STAY -> "原地停留";
            case LOOK_AT_PLAYER -> "互动";
            case NONE -> "该指令";
        };
        return "当前附近没有已召唤的 " + name + "，本次“" + actionLabel
                + "”指令未生效。请先按召唤按键或输入 /aria summon 呼唤 " + name + "。";
    }

    private CompletableFuture<GameThreadBridge.ApplyOutcome> applyDirectLocalActionAsync(
            SessionContext session, AllowedActionType action, String reason) {
        if (shutdownFlag.get() || session == null) {
            return CompletableFuture.completedFuture(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
        }
        if (action == null || action == AllowedActionType.NONE) {
            return CompletableFuture.completedFuture(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        }
        GameThreadBridge bridge = this.gameBridge;
        if (bridge == null || bridge == GameThreadBridge.NO_OP) {
            return CompletableFuture.completedFuture(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        }
        CompletableFuture<GameThreadBridge.ApplyOutcome> outcomeFuture = new CompletableFuture<>();
        try {
            bridge.runOnServerThread(() -> {
                try {
                    if (shutdownFlag.get()) {
                        outcomeFuture.complete(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
                        return;
                    }
                    SessionContext current = activeSession.get();
                    if (current == null
                            || !current.equals(session)
                            || !bridge.isSessionStillCurrent(session)) {
                        outcomeFuture.complete(GameThreadBridge.ApplyOutcome.REJECTED_STALE);
                        return;
                    }
                    PlanningCompanionId companionBefore = resolveActiveCompanion(bridge, session);
                    GameThreadBridge.ApplyOutcome applied =
                            bridge.applyCompanionActionOnServerThread(session, action, reason);
                    if (applied == GameThreadBridge.ApplyOutcome.APPLIED
                            && resolveActiveCompanion(bridge, session) != companionBefore) {
                        applied = GameThreadBridge.ApplyOutcome.REJECTED_STALE;
                    }
                    outcomeFuture.complete(
                            applied == null ? GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE : applied);
                } catch (Throwable ex) {
                    LOGGER.debug("Direct local action execution failed on server thread: {}", ex.getMessage());
                    outcomeFuture.complete(GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
                }
            });
        } catch (Throwable ex) {
            LOGGER.debug("Failed to schedule direct local action on server thread: {}", ex.getMessage());
            outcomeFuture.complete(shutdownFlag.get()
                    ? GameThreadBridge.ApplyOutcome.REJECTED_STALE
                    : GameThreadBridge.ApplyOutcome.FAILED_UNAVAILABLE);
        }
        return outcomeFuture;
    }

    private boolean cancelTurnInternal(String reason, boolean notifyBackend) {
        turnDispatchSeq.incrementAndGet();
        ActiveTurn existing = activeTurn.getAndSet(null);
        if (existing == null) {
            return false;
        }
        existing.cancelReason = reason == null ? "cancelled" : reason;
        existing.cancelled.set(true);
        cancelLifecycleTimeout(existing);

        if (nativeRuntime != null) {
            if (existing.nativeHandle != null) {
                cancelNativeHandleOnce(existing, existing.cancelReason);
            } else if (notifyBackend) {
                safeCancelNativeRuntime(existing.requestId, existing.cancelReason);
            }
            CompletableFuture<?> future = existing.inFlightFuture;
            if (future != null) {
                future.cancel(true);
            }
            safeRollbackNativeTurn(existing);
            notifyUi(cb -> cb.onPendingChanged(false, null));
            return true;
        }

        CompletableFuture<?> future = existing.inFlightFuture;
        if (future != null) {
            future.cancel(true);
        }
        notifyUi(cb -> cb.onPendingChanged(false, null));

        if (notifyBackend && !shutdownFlag.get()) {
            try {
                backgroundExecutor.execute(() -> {
                    AriaProtocolModels.CancellationRequest req = new AriaProtocolModels.CancellationRequest();
                    req.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
                    req.requestId = existing.requestId;
                    req.sessionId = existing.session.sessionId();
                    req.saveId = existing.session.saveId();
                    req.playerUuid = existing.session.playerUuid();
                    req.timestampMs = System.currentTimeMillis();
                    req.reason = reason;
                    try {
                        httpClient.postCancel(existing.requestId, req);
                    } catch (Exception ex) {
                        LOGGER.debug("Best-effort cancel notification failed for {}: {}",
                                existing.requestId, ex.getMessage());
                    }
                });
            } catch (RejectedExecutionException ignored) {
                // Local cancellation already took effect immediately.
            }
        }
        return true;
    }

    private void submitActionResultAsync(
            String actionId,
            String requestId,
            SessionContext session,
            String actionType,
            String outcome,
            String detail) {
        if (nativeRuntime != null) {
            return;
        }
        if (shutdownFlag.get() || session == null
                || session.sessionId() == null || session.sessionId().isBlank()
                || session.saveId() == null || session.saveId().isBlank()
                || session.playerUuid() == null || session.playerUuid().isBlank()) {
            return;
        }
        AriaProtocolModels.ActionResultReport report = new AriaProtocolModels.ActionResultReport();
        report.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        report.actionId = (actionId == null || actionId.isBlank()) ? "act-" + UUID.randomUUID() : actionId;
        report.requestId = (requestId == null || requestId.isBlank()) ? "req-unknown" : requestId;
        report.sessionId = session.sessionId();
        report.saveId = session.saveId();
        report.playerUuid = session.playerUuid();
        report.timestampMs = System.currentTimeMillis();
        report.actionType = AllowedActionType.parseSafe(actionType).map(Enum::name).orElse(AllowedActionType.NONE.name());
        report.outcome = outcome;
        report.detail = truncate(detail, 390);
        try {
            backgroundExecutor.execute(() -> httpClient.postActionResult(report));
        } catch (RejectedExecutionException ignored) {
            LOGGER.debug("Dropped action result report due to saturated bridge queue");
        }
    }

    public void enqueueCompanionControlEvent(SessionContext session, AllowedActionType action) {
        if (session == null || action == null || action == AllowedActionType.NONE) {
            return;
        }
        long now = System.currentTimeMillis();
        String speaker = resolveActiveCompanionSpeaker(this.gameBridge, session);
        AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
        evt.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        evt.eventId = "evt-" + UUID.randomUUID();
        evt.dedupKey = "companion_control:" + action.name() + ":" + (now / 2_000L);
        evt.sessionId = session.sessionId();
        evt.saveId = session.saveId();
        evt.playerUuid = session.playerUuid();
        evt.timestampMs = now;
        evt.eventType = "companion_control";
        evt.summary = "Player set " + speaker + " mode to " + action.name();
        evt.provenance = "player_input";
        evt.importance = "low";
        evt.untrusted = false;
        evt.payload.put("action", action.name());
        enqueueEvent(evt);
        if (!shutdownFlag.get()
                && (action == AllowedActionType.FOLLOW || action == AllowedActionType.STAY)
                && Objects.equals(activeSession.get(), session)) {
            notifyUi(cb -> {
                if (Objects.equals(activeSession.get(), session)) {
                    cb.onCompanionModeChanged(action);
                }
            });
        }
    }

    private boolean isTurnStillActive(ActiveTurn turn) {
        SessionContext current = activeSession.get();
        return !turn.cancelled.get()
                && !turn.timedOut.get()
                && activeTurn.get() == turn
                && current != null
                && current.equals(turn.session);
    }

    private void updateConnectionState(ConnectionState newState, String detail) {
        ConnectionState prev = connectionState.getAndSet(newState);
        if (prev != newState) {
            notifyUi(cb -> cb.onConnectionStateChanged(newState, detail));
        }
    }

    private void notifyUi(java.util.function.Consumer<DialogueUiCallback> action) {
        DialogueUiCallback callback = this.uiCallback;
        if (callback == null) {
            return;
        }
        Executor executor = this.uiExecutor;
        try {
            executor.execute(() -> {
                try {
                    action.accept(callback);
                } catch (Exception ex) {
                    LOGGER.warn("UI callback threw exception: {}", ex.getMessage());
                }
            });
        } catch (Exception ex) {
            LOGGER.warn("Failed to schedule UI callback: {}", ex.getMessage());
        }
    }

    private static AriaProtocolModels.WorldSnapshot buildFallbackSnapshot(SessionContext session, String unknownReason) {
        AriaProtocolModels.WorldSnapshot snapshot = new AriaProtocolModels.WorldSnapshot();
        snapshot.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        snapshot.snapshotId = "snap-" + UUID.randomUUID();
        snapshot.sessionId = session.sessionId();
        snapshot.saveId = session.saveId();
        snapshot.playerUuid = session.playerUuid();
        snapshot.capturedAtMs = System.currentTimeMillis();
        snapshot.unknownFields.add(unknownReason);
        return snapshot;
    }

    private static Throwable unwrap(Throwable t) {
        Throwable current = t;
        int depth = 0;
        while (current != null
                && depth < 8
                && (current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
            depth++;
        }
        return current;
    }

    private DialogueUiCallback createRuntimeUiForwarder() {
        return new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse response) {}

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

            @Override
            public void onAmbientObservation(PendingCompanionObservation observation) {
                if (shutdownFlag.get() || observation == null || silentMode.get()) {
                    return;
                }
                SessionContext session = activeSession.get();
                long nowMs = System.currentTimeMillis();
                if (session == null || observation.isExpired(nowMs)) {
                    return;
                }
                String obsId = observation.observationId();
                if (obsId != null && !obsId.isBlank() && hasDeliveredObservation(obsId)) {
                    return;
                }
                GameThreadBridge bridge = gameBridge;
                PlanningCompanionId expectedCompanion = resolveActiveCompanion(bridge, session);
                PendingAmbientOrigin origin = lastAmbientOrigin.get();
                String expectedDim = (origin != null
                        && Objects.equals(origin.session(), session)
                        && origin.companion() == expectedCompanion)
                        ? origin.dimension()
                        : "";
                CompletableFuture<GameThreadBridge.CompanionPresenceResult> presenceFuture =
                        (bridge == null || bridge == GameThreadBridge.NO_OP)
                                ? CompletableFuture.completedFuture(
                                        GameThreadBridge.CompanionPresenceResult.present(expectedCompanion, expectedDim))
                                : safeCheckCompanionPresenceAsync(bridge, session);
                if (presenceFuture == null) {
                    return;
                }
                presenceFuture.whenComplete((presence, err) -> {
                    if (err != null
                            || presence == null
                            || !presence.present()
                            || presence.activeCompanion() != expectedCompanion
                            || !dimensionsMatch(expectedDim, presence.dimension())
                            || shutdownFlag.get()
                            || silentMode.get()
                            || !Objects.equals(activeSession.get(), session)
                            || resolveActiveCompanion(this.gameBridgeSnapshot(), session) != expectedCompanion
                            || observation.isExpired(System.currentTimeMillis())) {
                        return;
                    }
                    if (!claimObservationDelivery(obsId)) {
                        return;
                    }
                    notifyUi(cb -> cb.onAmbientObservation(observation));
                });
            }

            private GameThreadBridge gameBridgeSnapshot() {
                return gameBridge;
            }

            @Override
            public void onMoodChanged(CompanionMood mood, String source) {
                if (shutdownFlag.get() || mood == null) {
                    return;
                }
                boolean isAmbient = "ambient".equalsIgnoreCase(source);
                boolean isReply = "reply".equalsIgnoreCase(source);
                if (isAmbient && silentMode.get()) {
                    return;
                }
                SessionContext session = activeSession.get();
                if (session == null) {
                    return;
                }
                if (isReply) {
                    ActiveTurn inFlight = activeTurn.get();
                    if (inFlight != null
                            && Objects.equals(inFlight.session, session)
                            && !inFlight.cancelled.get()
                            && !inFlight.timedOut.get()) {
                        inFlight.pendingReplyMood.set(mood);
                    }
                    return;
                }
                if (!isAmbient) {
                    notifyUi(cb -> {
                        if (Objects.equals(activeSession.get(), session)) {
                            cb.onMoodChanged(mood, source);
                        }
                    });
                    return;
                }
                GameThreadBridge bridge = gameBridge;
                PlanningCompanionId expectedCompanion = resolveActiveCompanion(bridge, session);
                PendingAmbientOrigin origin = lastAmbientOrigin.get();
                String expectedDim = (origin != null
                        && Objects.equals(origin.session(), session)
                        && origin.companion() == expectedCompanion)
                        ? origin.dimension()
                        : "";
                CompanionMood priorVerifiedMood = verifiedMoodByKey.get(moodKey(session, expectedCompanion));
                CompanionMood baselineToPreserve = priorVerifiedMood != null
                        ? priorVerifiedMood
                        : ((origin != null
                                && Objects.equals(origin.session(), session)
                                && origin.companion() == expectedCompanion
                                && origin.baselineMood() != null)
                                ? origin.baselineMood()
                                : CompanionMood.CALM);

                CompletableFuture<GameThreadBridge.CompanionPresenceResult> presenceFuture =
                        (bridge == null || bridge == GameThreadBridge.NO_OP)
                                ? CompletableFuture.completedFuture(
                                        GameThreadBridge.CompanionPresenceResult.present(expectedCompanion, expectedDim))
                                : safeCheckCompanionPresenceAsync(bridge, session);
                if (presenceFuture == null) {
                    verifiedMoodByKey.putIfAbsent(moodKey(session, expectedCompanion), baselineToPreserve);
                    return;
                }
                presenceFuture.whenComplete((presence, err) -> {
                    if (err != null
                            || presence == null
                            || !presence.present()
                            || presence.activeCompanion() != expectedCompanion
                            || !dimensionsMatch(expectedDim, presence.dimension())
                            || shutdownFlag.get()
                            || silentMode.get()
                            || !Objects.equals(activeSession.get(), session)
                            || resolveActiveCompanion(this.gameBridgeSnapshot(), session) != expectedCompanion) {
                        verifiedMoodByKey.putIfAbsent(moodKey(session, expectedCompanion), baselineToPreserve);
                        return;
                    }
                    verifiedMoodByKey.put(moodKey(session, expectedCompanion), mood);
                    notifyUi(cb -> cb.onMoodChanged(mood, source));
                });
            }

            @Override
            public void onCompanionModeChanged(AllowedActionType mode) {
                if (shutdownFlag.get()
                        || (mode != AllowedActionType.FOLLOW && mode != AllowedActionType.STAY)) {
                    return;
                }
                SessionContext session = activeSession.get();
                if (session == null) {
                    return;
                }
                notifyUi(cb -> {
                    if (Objects.equals(activeSession.get(), session)) {
                        cb.onCompanionModeChanged(mode);
                    }
                });
            }

            @Override
            public void onTurnStatus(String requestId, String statusText) {
                if (shutdownFlag.get() || requestId == null || requestId.isBlank()) {
                    return;
                }
                ActiveTurn inFlight = activeTurn.get();
                if (inFlight == null
                        || !requestId.equals(inFlight.requestId)
                        || inFlight.terminalDelivered.get()
                        || !isTurnStillActive(inFlight)) {
                    return;
                }
                notifyUi(cb -> {
                    if (!shutdownFlag.get()
                            && !inFlight.terminalDelivered.get()
                            && isTurnStillActive(inFlight)) {
                        cb.onTurnStatus(requestId, statusText);
                    }
                });
            }
        };
    }

    private static CompletableFuture<GameThreadBridge.CompanionPresenceResult> safeCheckCompanionPresenceAsync(
            GameThreadBridge bridge, SessionContext session) {
        try {
            return bridge.checkCompanionPresenceAsync(session);
        } catch (Throwable ex) {
            return null;
        }
    }

    private static String normalizeDimension(String dimension) {
        if (dimension == null || dimension.isBlank()) {
            return "";
        }
        return dimension.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean dimensionsMatch(String expectedDim, String actualDim) {
        String exp = normalizeDimension(expectedDim);
        String act = normalizeDimension(actualDim);
        return exp.isEmpty() || act.isEmpty() || exp.equals(act);
    }

    private boolean hasDeliveredObservation(String observationId) {
        if (observationId == null || observationId.isBlank()) {
            return false;
        }
        synchronized (deliveredObservationIds) {
            return deliveredObservationIds.contains(observationId);
        }
    }

    private boolean claimObservationDelivery(String observationId) {
        if (observationId == null || observationId.isBlank()) {
            return true;
        }
        synchronized (deliveredObservationIds) {
            if (deliveredObservationIds.contains(observationId)) {
                return false;
            }
            if (deliveredObservationIds.size() >= 128) {
                String oldest = deliveredObservationIds.iterator().next();
                deliveredObservationIds.remove(oldest);
            }
            deliveredObservationIds.add(observationId);
            return true;
        }
    }

    private void clearDeliveredObservations() {
        synchronized (deliveredObservationIds) {
            deliveredObservationIds.clear();
        }
    }

    private void safeClearCompanionDialogueCues(SessionContext session) {
        GameThreadBridge bridge = this.gameBridge;
        if (session == null || bridge == null || bridge == GameThreadBridge.NO_OP) {
            return;
        }
        try {
            bridge.clearCompanionDialogueCuesOnServerThread(session);
        } catch (Throwable ex) {
            LOGGER.debug("clearCompanionDialogueCuesOnServerThread failed cleanly: {}", ex.getMessage());
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
