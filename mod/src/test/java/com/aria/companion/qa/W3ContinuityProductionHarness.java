package com.aria.companion.qa;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.qa.W3ContinuityModels.ContinuityReplayRecord;
import com.aria.companion.qa.W3ContinuityModels.ScenarioInput;
import com.aria.companion.qa.W3ContinuityModels.TurnReplayTrace;
import com.aria.companion.qa.W3ContinuityModels.TurnSpec;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Production-stack harness for the Wave 3 companion continuity and reunion acceptance suite.
 *
 * <p>Exercises the real production pipeline ({@link McRegistrationHooks#createBridgeService},
 * {@link AriaBridgeService}, {@code JavaTurnRuntime}, {@code OpenAiCompatibleCloudProvider},
 * {@link CloudConfigManager}, {@link FilePlanningMemoryStore}, {@link SaveScopedInventoryService},
 * {@link SaveScopedExplorationService}, {@link LocalModpackKnowledgeService},
 * {@link DefaultTurnEvidenceProvider}, {@link AdventurePlanningService},
 * {@link DefaultPlanningToolExecutor}, {@link RouteProposalAdmissionValidator}, and
 * {@link ActiveCompanionRegistry}) with only two explicit test boundaries:
 * <ol>
 *   <li>Loopback {@code 127.0.0.1} {@link HttpServer} OpenAI-compatible playback capturing every
 *       outgoing HTTP request body.</li>
 *   <li>In-process {@link GameThreadBridge} double capturing held/carried items, session currency,
 *       active companion, and applied world actions.</li>
 * </ol>
 */
public final class W3ContinuityProductionHarness implements AutoCloseable {

    public static final String TEST_API_KEY = "sk-test-local-w3c-ephemeral";
    private static final String DEFAULT_FILLER_JSON = "{\"dialogue\":\"明白。\",\"overhead_bubble\":\"已记录\"}";
    private static final long BASE_CLOCK_MS = 1_766_100_000_000L;
    private static final long MILLIS_PER_DAY = 86_400_000L;
    private static final String GIT_SHA = resolveGitSha();

    private final Path rootDir;
    private final Path memoryDir;
    private final Path cloudConfigPath;

    private final HttpServer httpServer;
    private final ExecutorService httpExecutor;
    private final String endpointBaseUrl;

    private final AtomicLong clockMs = new AtomicLong(BASE_CLOCK_MS);
    private final AtomicReference<String> nextAssistantContent = new AtomicReference<>(DEFAULT_FILLER_JSON);
    private final AtomicInteger turnHttpRoundCounter = new AtomicInteger(0);
    private final List<CapturedHttpCall> currentTurnHttpCalls = new CopyOnWriteArrayList<>();
    private final List<CapturedHttpCall> allHttpCalls = new CopyOnWriteArrayList<>();

    private final Map<String, PlanningCompanionId> fallbackCompanionByScope = new ConcurrentHashMap<>();
    private final AtomicReference<SessionContext> activeSessionRef = new AtomicReference<>();
    private final AtomicReference<TurnGameContextCapture> activeGameCapture = new AtomicReference<>(emptyCapture(BASE_CLOCK_MS));
    private final List<AllowedActionType> turnAppliedActions = new CopyOnWriteArrayList<>();
    private final List<AllowedActionType> allAppliedActions = new CopyOnWriteArrayList<>();

    private volatile CloudConfigManager cfgManager;
    private volatile LocalModpackKnowledgeService knowledgeService;
    private volatile SaveScopedInventoryService inventoryService;
    private volatile SaveScopedExplorationService explorationService;
    private volatile DefaultExternalKnowledgeLookupService externalLookupService;
    private volatile DefaultTurnEvidenceProvider evidenceProvider;
    private volatile FilePlanningMemoryStore memoryStore;
    private volatile DefaultPlanningToolExecutor toolExecutor;
    private volatile RouteProposalAdmissionValidator admissionValidator;
    private volatile AdventurePlanningService planningService;
    private volatile AriaBridgeService bridge;
    private volatile boolean closed = false;

    public record CapturedHttpCall(
            String rawBody,
            String systemPrompt,
            String userContextJson,
            boolean userContextJsonValid) {}

    public record BridgeTurnOutcome(
            AriaProtocolModels.CompanionReplyResponse reply,
            String runtimeErrorCode,
            List<CapturedHttpCall> httpCalls,
            List<AllowedActionType> appliedActions) {

        public String lastOutgoingHttpBody() {
            return httpCalls.isEmpty() ? "" : httpCalls.get(httpCalls.size() - 1).rawBody();
        }

        public String lastSystemPrompt() {
            return httpCalls.isEmpty() ? "" : httpCalls.get(httpCalls.size() - 1).systemPrompt();
        }

        public String lastUserContextJson() {
            return httpCalls.isEmpty() ? "" : httpCalls.get(httpCalls.size() - 1).userContextJson();
        }

        public boolean lastUserContextJsonValid() {
            return !httpCalls.isEmpty() && httpCalls.get(httpCalls.size() - 1).userContextJsonValid();
        }

        public String replyDialogue() {
            return reply == null || reply.dialogue == null ? "" : reply.dialogue;
        }
    }

    public W3ContinuityProductionHarness(Path rootDir) throws IOException {
        this.rootDir = Objects.requireNonNull(rootDir, "rootDir").toAbsolutePath().normalize();
        Files.createDirectories(this.rootDir);
        this.memoryDir = this.rootDir.resolve("memory");
        this.cloudConfigPath = this.rootDir.resolve("cloud-config.json");

        ActiveCompanionRegistry.clearAll();

        this.httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.httpExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w3c-loopback-http");
            t.setDaemon(true);
            return t;
        });
        this.httpServer.setExecutor(this.httpExecutor);
        this.httpServer.createContext("/v1/chat/completions", this::handleChatCompletions);
        this.httpServer.createContext("/", this::handleChatCompletions);
        this.httpServer.start();
        this.endpointBaseUrl = "http://127.0.0.1:" + this.httpServer.getAddress().getPort() + "/v1";

        startFreshRuntimeStack();
    }

    public Path memoryDir() {
        return memoryDir;
    }

    String endpointBaseUrl() {
        return endpointBaseUrl;
    }

    public AriaBridgeService bridge() {
        return bridge;
    }

    public FilePlanningMemoryStore memoryStore() {
        return memoryStore;
    }

    public SaveScopedExplorationService explorationService() {
        return explorationService;
    }

    public SaveScopedInventoryService inventoryService() {
        return inventoryService;
    }

    public int totalHttpCallCount() {
        return allHttpCalls.size();
    }

    public List<CapturedHttpCall> allHttpCalls() {
        return List.copyOf(allHttpCalls);
    }

    public List<AllowedActionType> allAppliedActions() {
        return List.copyOf(allAppliedActions);
    }

    public void setClockMs(long epochMs) {
        this.clockMs.set(Math.max(1L, epochMs));
    }

    /**
     * Performs a real production runtime restart while preserving {@code rootDir.resolve("memory")}.
     */
    public synchronized void restartRuntime() {
        if (closed) {
            throw new IllegalStateException("Harness is already closed");
        }
        shutdownRuntimeComponents();
        startFreshRuntimeStack();
    }

    /**
     * Executes a full {@link ScenarioInput} turn-by-turn through the real production stack.
     */
    public ContinuityReplayRecord runScenario(ScenarioInput input) throws Exception {
        Objects.requireNonNull(input, "input");
        ActiveCompanionRegistry.clearAll();
        fallbackCompanionByScope.clear();
        allHttpCalls.clear();
        allAppliedActions.clear();
        clockMs.set(BASE_CLOCK_MS);

        List<TurnSpec> specs = input.turns();
        List<TurnReplayTrace> traces = new ArrayList<>(specs.size());

        boolean runtimeRestarted = false;
        boolean recordedJointObsBeforeRestart = false;
        boolean restartedAfterJointObs = false;
        int fillerTurnsExecuted = 0;
        int maxDayOffset = 0;
        boolean usedClockCommandOnly = false;
        int priorTurnsInSession = 0;
        boolean fillersExecuted = false;

        SessionContext currentSession = null;
        TurnSpec lastSetupTurn = specs.isEmpty() ? null : specs.get(0);

        for (int i = 0; i < specs.size(); i++) {
            TurnSpec spec = specs.get(i);

            // Execute filler exchanges before the restart / final cue turn once initial turn(s) have run.
            if (!fillersExecuted
                    && i > 0
                    && !input.fillerExchangePrompts().isEmpty()
                    && (spec.restartRuntimeBeforeTurn() || spec.isFinalCueTurn())) {
                TurnSpec fillerContext = lastSetupTurn != null ? lastSetupTurn : spec;
                int fillerTarget = Math.max(
                        input.requiredFillerCountBeforeRestart(),
                        input.fillerExchangePrompts().size());
                for (int f = 0; f < fillerTarget; f++) {
                    String fillerPrompt = input.fillerExchangePrompts()
                            .get(f % input.fillerExchangePrompts().size());
                    currentSession = ensureSessionAndContext(
                            currentSession,
                            fillerContext.saveId(),
                            fillerContext.playerUuid(),
                            fillerContext.actorCompanion(),
                            fillerContext.heldItemId(),
                            fillerContext.heldItemName(),
                            fillerContext.carriedItemIds(),
                            List.of(),
                            fillerContext.companionMode());
                    BridgeTurnOutcome fillerOutcome = sendTurnAndAwait(fillerPrompt, DEFAULT_FILLER_JSON);
                    fillerTurnsExecuted++;
                    priorTurnsInSession++;
                    if (!fillerOutcome.runtimeErrorCode().isEmpty()) {
                        TurnReplayTrace errTrace = buildTrace(
                                spec,
                                false,
                                priorTurnsInSession,
                                fillerOutcome,
                                currentSession,
                                !restartedAfterJointObs,
                                snapshotMemoryDir());
                        traces.add(errTrace);
                        double errComputedDays = computeScopedElapsedInWorldDays(traces, errTrace);
                        double errObservedDays =
                                (Double.isFinite(errComputedDays) && errComputedDays >= 0.0d)
                                        ? errComputedDays
                                        : -1.0d;
                        return new ContinuityReplayRecord(
                                input.scenarioId(),
                                GIT_SHA,
                                runtimeRestarted,
                                fillerTurnsExecuted,
                                maxDayOffset,
                                usedClockCommandOnly,
                                traces,
                                errTrace,
                                false,
                                !restartedAfterJointObs,
                                errObservedDays);
                    }
                }
                fillersExecuted = true;
            }

            if (spec.restartRuntimeBeforeTurn()) {
                if (recordedJointObsBeforeRestart) {
                    restartedAfterJointObs = true;
                }
                restartRuntime();
                runtimeRestarted = true;
                currentSession = null;
                priorTurnsInSession = 0;
            }

            if (spec.simulatedDayOffset() > maxDayOffset) {
                maxDayOffset = spec.simulatedDayOffset();
            }
            long targetClock = BASE_CLOCK_MS + Math.max(0, spec.simulatedDayOffset()) * MILLIS_PER_DAY;
            clockMs.updateAndGet(prev -> Math.max(prev, targetClock));
            if (spec.clockCommandOnly()) {
                usedClockCommandOnly = true;
            }

            if (spec.jointObservationIds() != null
                    && !spec.jointObservationIds().isEmpty()
                    && "FOLLOW".equalsIgnoreCase(spec.companionMode())) {
                recordedJointObsBeforeRestart = true;
            }

            currentSession = ensureSessionAndContext(
                    currentSession,
                    spec.saveId(),
                    spec.playerUuid(),
                    spec.actorCompanion(),
                    spec.heldItemId(),
                    spec.heldItemName(),
                    spec.carriedItemIds(),
                    spec.jointObservationIds(),
                    spec.companionMode());

            String scripted = spec.scriptedModelReplyJson().isBlank()
                    ? DEFAULT_FILLER_JSON
                    : spec.scriptedModelReplyJson();
            BridgeTurnOutcome outcome = sendTurnAndAwait(spec.playerMessage(), scripted);

            TurnReplayTrace trace = buildTrace(
                    spec,
                    spec.restartRuntimeBeforeTurn(),
                    priorTurnsInSession,
                    outcome,
                    currentSession,
                    !restartedAfterJointObs,
                    snapshotMemoryDir());
            traces.add(trace);
            priorTurnsInSession++;
            lastSetupTurn = spec;

            // Support filler exchanges even if there is only a single setup turn followed by implicit end.
            if (!fillersExecuted
                    && i == 0
                    && specs.size() == 1
                    && !spec.isFinalCueTurn()
                    && !input.fillerExchangePrompts().isEmpty()) {
                int fillerTarget = Math.max(
                        input.requiredFillerCountBeforeRestart(),
                        input.fillerExchangePrompts().size());
                for (int f = 0; f < fillerTarget; f++) {
                    String fillerPrompt = input.fillerExchangePrompts()
                            .get(f % input.fillerExchangePrompts().size());
                    sendTurnAndAwait(fillerPrompt, DEFAULT_FILLER_JSON);
                    fillerTurnsExecuted++;
                    priorTurnsInSession++;
                }
                fillersExecuted = true;
            }
        }

        TurnReplayTrace finalTrace = traces.isEmpty() ? null : traces.get(traces.size() - 1);
        double computedDays = computeScopedElapsedInWorldDays(traces, finalTrace);
        double observedInWorldDaysElapsed =
                (Double.isFinite(computedDays) && computedDays >= 0.0d) ? computedDays : -1.0d;
        boolean inWorldProgressVerified = maxDayOffset > 0
                && !usedClockCommandOnly
                && computedDays >= 1.0d;
        return new ContinuityReplayRecord(
                input.scenarioId(),
                GIT_SHA,
                runtimeRestarted,
                fillerTurnsExecuted,
                maxDayOffset,
                usedClockCommandOnly,
                traces,
                finalTrace,
                inWorldProgressVerified,
                !restartedAfterJointObs,
                observedInWorldDaysElapsed);
    }

    /**
     * Activates a session on the live bridge and configures held/carried items + active companion.
     */
    public SessionContext activateSession(
            String sessionId,
            String saveId,
            String playerUuid,
            String companionId,
            String heldItemId,
            String heldItemName,
            List<String> carriedItemIds) {
        SessionContext session = new SessionContext(sessionId, saveId, playerUuid);
        setCompanionForScope(saveId, playerUuid, PlanningCompanionId.fromId(companionId));
        activeSessionRef.set(session);
        updateGameCapture(heldItemId, heldItemName, carriedItemIds);
        bridge.onSessionStarted(session);
        return session;
    }

    /**
     * Sends a single player turn through the real {@link AriaBridgeService} and awaits completion.
     */
    public BridgeTurnOutcome sendTurnAndAwait(String playerMessage, String scriptedAssistantContent)
            throws InterruptedException {
        Objects.requireNonNull(playerMessage, "playerMessage");
        nextAssistantContent.set(
                (scriptedAssistantContent == null || scriptedAssistantContent.isBlank())
                        ? DEFAULT_FILLER_JSON
                        : scriptedAssistantContent);
        turnHttpRoundCounter.set(0);
        currentTurnHttpCalls.clear();
        turnAppliedActions.clear();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<AriaProtocolModels.CompanionReplyResponse> replyRef = new AtomicReference<>();
        AtomicReference<String> errorCodeRef = new AtomicReference<>("");

        bridge.setUiExecutor(Runnable::run);
        bridge.setUiCallback(new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replyRef.set(reply);
                latch.countDown();
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                errorCodeRef.set(errorCode == null || errorCode.isBlank() ? "bridge_error" : errorCode);
                latch.countDown();
            }

            @Override
            public void onPendingChanged(boolean isPending, String activeRequestId) {}

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {}

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

            @Override
            public void onSessionChanged(SessionContext newSession) {}
        });

        String reqId = bridge.sendMessage(playerMessage, false);
        if (reqId == null || reqId.isBlank()) {
            return new BridgeTurnOutcome(null, "empty_request", List.copyOf(currentTurnHttpCalls), List.copyOf(turnAppliedActions));
        }
        boolean completed = latch.await(10, TimeUnit.SECONDS);
        if (!completed) {
            return new BridgeTurnOutcome(
                    replyRef.get(),
                    "timeout_awaiting_bridge",
                    List.copyOf(currentTurnHttpCalls),
                    List.copyOf(turnAppliedActions));
        }
        return new BridgeTurnOutcome(
                replyRef.get(),
                errorCodeRef.get(),
                List.copyOf(currentTurnHttpCalls),
                List.copyOf(turnAppliedActions));
    }

    /**
     * Reads all regular JSON/text files currently persisted under {@code memoryDir} in deterministic path order.
     */
    public List<String> snapshotMemoryDir() throws IOException {
        if (!Files.exists(memoryDir)) {
            return List.of();
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(memoryDir)) {
            files = walk.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(p -> memoryDir.relativize(p).toString()))
                    .toList();
        }
        List<String> snapshots = new ArrayList<>(files.size());
        for (Path file : files) {
            snapshots.add(Files.readString(file, StandardCharsets.UTF_8));
        }
        return List.copyOf(snapshots);
    }

    public void clearAll() {
        ActiveCompanionRegistry.clearAll();
        fallbackCompanionByScope.clear();
        allHttpCalls.clear();
        currentTurnHttpCalls.clear();
        allAppliedActions.clear();
        turnAppliedActions.clear();
    }

    @Override
    public void close() {
        closed = true;
        try {
            shutdownRuntimeComponents();
        } finally {
            clearAll();
            try {
                httpServer.stop(0);
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
            httpExecutor.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // Internal Production Stack Wiring
    // -------------------------------------------------------------------------

    private void startFreshRuntimeStack() {
        CloudConfigManager freshCfg = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cloudConfigPath);
        freshCfg.saveConfiguration(
                new CloudProviderConfig(
                        CloudProviderPreset.OPENAI_COMPATIBLE,
                        endpointBaseUrl,
                        "w3c-replay-model",
                        5_000,
                        512),
                TEST_API_KEY,
                false);
        this.cfgManager = freshCfg;

        LocalModpackKnowledgeService freshKnowledge = new LocalModpackKnowledgeService();
        seedBaselineKnowledge(freshKnowledge);
        this.knowledgeService = freshKnowledge;

        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService freshInventory = new SaveScopedInventoryService(clockMs::get, visibility);
        SaveScopedExplorationService freshExploration = new SaveScopedExplorationService(clockMs::get, visibility);
        DefaultExternalKnowledgeLookupService freshExternalLookup = new DefaultExternalKnowledgeLookupService();
        DefaultTurnEvidenceProvider freshEvidence = new DefaultTurnEvidenceProvider(
                freshKnowledge, freshInventory, visibility, null, freshExternalLookup, freshExploration);
        FilePlanningMemoryStore freshMemory = new FilePlanningMemoryStore(memoryDir);
        DefaultPlanningToolExecutor freshTools = new DefaultPlanningToolExecutor(
                freshKnowledge,
                freshInventory,
                freshExploration,
                freshExternalLookup,
                visibility,
                ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults());
        RouteProposalAdmissionValidator freshValidator = new RouteProposalAdmissionValidator(
                freshKnowledge, freshInventory, freshExploration, visibility);

        ActiveCompanionPort companionPort = session -> resolveCompanionForSession(session);
        AdventurePlanningService freshPlanning = new AdventurePlanningService(
                freshKnowledge,
                freshInventory,
                visibility,
                freshMemory,
                clockMs::get,
                PlanningQueryBudget.DEFAULT_MAX_KNOWLEDGE_CALLS,
                PlanningQueryBudget.DEFAULT_MAX_CANDIDATE_ITEMS,
                PlanningQueryBudget.DEFAULT_MAX_ROUTES,
                PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                freshExploration,
                freshExternalLookup,
                freshTools,
                freshValidator,
                companionPort);

        AriaBridgeService freshBridge = McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000),
                freshCfg,
                freshEvidence,
                freshPlanning);
        freshBridge.setGameBridge(createGameThreadBridge());

        this.inventoryService = freshInventory;
        this.explorationService = freshExploration;
        this.externalLookupService = freshExternalLookup;
        this.evidenceProvider = freshEvidence;
        this.memoryStore = freshMemory;
        this.toolExecutor = freshTools;
        this.admissionValidator = freshValidator;
        this.planningService = freshPlanning;
        this.bridge = freshBridge;
    }

    private void shutdownRuntimeComponents() {
        AriaBridgeService currentBridge = this.bridge;
        if (currentBridge != null) {
            try {
                if (currentBridge.getActiveSession().isPresent()) {
                    currentBridge.onSessionEnded();
                }
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
            try {
                currentBridge.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
            this.bridge = null;
        }
        CloudConfigManager currentCfg = this.cfgManager;
        if (currentCfg != null) {
            try {
                currentCfg.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
            this.cfgManager = null;
        }
        LocalModpackKnowledgeService currentKnowledge = this.knowledgeService;
        if (currentKnowledge != null) {
            try {
                currentKnowledge.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
            this.knowledgeService = null;
        }
    }

    private GameThreadBridge createGameThreadBridge() {
        return new GameThreadBridge() {
            @Override
            public void runOnServerThread(Runnable task) {
                task.run();
            }

            @Override
            public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
                throw new AssertionError("Native JAVA_LIVE mode must not call legacy full WorldSnapshot");
            }

            @Override
            public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
                return CompletableFuture.completedFuture(activeGameCapture.get().mainHand());
            }

            @Override
            public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
                return CompletableFuture.completedFuture(activeGameCapture.get());
            }

            @Override
            public ApplyOutcome applyCompanionActionOnServerThread(
                    SessionContext session, AllowedActionType action, String reason) {
                if (action != null) {
                    turnAppliedActions.add(action);
                    allAppliedActions.add(action);
                }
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
                SessionContext current = activeSessionRef.get();
                return current != null && current.equals(session);
            }

            @Override
            public PlanningCompanionId activeCompanion(SessionContext session) {
                return resolveCompanionForSession(session);
            }
        };
    }

    private SessionContext ensureSessionAndContext(
            SessionContext currentSession,
            String saveId,
            String playerUuid,
            String actorCompanion,
            String heldItemId,
            String heldItemName,
            List<String> carriedItemIds,
            List<String> jointObservationIds,
            String companionMode) {
        PlanningCompanionId companion = PlanningCompanionId.fromId(actorCompanion);
        setCompanionForScope(saveId, playerUuid, companion);
        updateGameCapture(heldItemId, heldItemName, carriedItemIds);

        boolean needsRotation = currentSession == null
                || !Objects.equals(currentSession.saveId(), saveId)
                || !Objects.equals(currentSession.playerUuid(), playerUuid);
        SessionContext effective = needsRotation
                ? new SessionContext("sess-w3c-" + UUID.randomUUID(), saveId, playerUuid)
                : currentSession;
        activeSessionRef.set(effective);
        if (needsRotation) {
            bridge.onSessionStarted(effective);
        }

        if (jointObservationIds != null
                && !jointObservationIds.isEmpty()
                && "FOLLOW".equalsIgnoreCase(companionMode)) {
            long now = clockMs.get();
            for (String obsId : jointObservationIds) {
                if (obsId == null || obsId.isBlank()) {
                    continue;
                }
                ObservationKind kind = inferObservationKind(obsId);
                EncounterState state = kind == ObservationKind.STRUCTURE_OBSERVED
                        ? EncounterState.COMPLETED_UNKNOWN
                        : EncounterState.OBSERVED;
                explorationService.recordObservation(
                        effective,
                        new ExplorationObservation(
                                kind,
                                obsId,
                                readableLabel(obsId),
                                namespaceOf(obsId),
                                "minecraft:overworld",
                                "minecraft:plains",
                                state,
                                VisibilityLevel.PUBLIC,
                                now,
                                now,
                                1,
                                ""));
            }
        }
        return effective;
    }

    private void setCompanionForScope(String saveId, String playerUuid, PlanningCompanionId companion) {
        String normSave = saveId == null ? "" : saveId.trim();
        String normPlayer = playerUuid == null ? "" : playerUuid.trim();
        PlanningCompanionId safe = companion == null ? PlanningCompanionId.ARIA : companion;
        fallbackCompanionByScope.put(normSave + "|" + normPlayer, safe);
        UUID parsed = parseUuidSafe(normPlayer);
        if (parsed != null && !normSave.isEmpty()) {
            ActiveCompanionRegistry.put(normSave, parsed, safe);
        }
    }

    private PlanningCompanionId resolveCompanionForSession(SessionContext session) {
        if (session == null) {
            return PlanningCompanionId.ARIA;
        }
        UUID parsed = parseUuidSafe(session.playerUuid());
        if (parsed != null) {
            return ActiveCompanionRegistry.resolve(session);
        }
        String key = session.saveId().trim() + "|" + session.playerUuid().trim();
        return fallbackCompanionByScope.getOrDefault(key, PlanningCompanionId.ARIA);
    }

    private void updateGameCapture(String heldItemId, String heldItemName, List<String> carriedItemIds) {
        long now = clockMs.get();
        String cleanHeldId = heldItemId == null ? "" : heldItemId.trim();
        String cleanHeldName = (heldItemName == null || heldItemName.isBlank())
                ? readableLabel(cleanHeldId)
                : heldItemName.trim();

        HeldItemSnapshot mainHandSnapshot = cleanHeldId.isEmpty()
                ? HeldItemSnapshot.emptyHand()
                : HeldItemSnapshot.of(cleanHeldId, cleanHeldName, 1, 0, 0, List.of(), Map.of());
        MainHandCaptureResult mainHand = cleanHeldId.isEmpty()
                ? MainHandCaptureResult.empty("minecraft:overworld", now)
                : MainHandCaptureResult.of(mainHandSnapshot, "minecraft:overworld", now);

        Map<String, Integer> countsById = new LinkedHashMap<>();
        if (carriedItemIds != null) {
            for (String raw : carriedItemIds) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String trimmed = raw.trim();
                int count = 1;
                String itemId = trimmed;
                int xIdx = trimmed.lastIndexOf(" x");
                if (xIdx > 0) {
                    String maybeNum = trimmed.substring(xIdx + 2).trim();
                    try {
                        count = Math.max(1, Integer.parseInt(maybeNum));
                        itemId = trimmed.substring(0, xIdx).trim();
                    } catch (NumberFormatException ignored) {
                        itemId = trimmed;
                    }
                }
                countsById.merge(itemId, count, Integer::sum);
            }
        }
        if (!cleanHeldId.isEmpty() && !countsById.containsKey(cleanHeldId)) {
            countsById.put(cleanHeldId, 1);
        }

        List<ItemStackData> carriedStacks = new ArrayList<>(countsById.size());
        for (Map.Entry<String, Integer> entry : countsById.entrySet()) {
            String itemId = entry.getKey();
            String label = itemId.equals(cleanHeldId) ? cleanHeldName : readableLabel(itemId);
            carriedStacks.add(ItemStackData.of(itemId, label, entry.getValue(), 0, 0, List.of(), Map.of()));
        }

        PerceivedObjectSnapshot heldPerception = null;
        if (!cleanHeldId.isEmpty()) {
            String ns = namespaceOf(cleanHeldId);
            InstalledModMetadata modMeta = InstalledModMetadata.minimal(
                    ns, readableLabel(ns), "1.0.0", "1.21.1", "neoforge", true);
            heldPerception = new PerceivedObjectSnapshot(
                    PerceivedObjectKind.ITEM,
                    cleanHeldId,
                    ns,
                    cleanHeldName,
                    "item." + cleanHeldId.replace(':', '.'),
                    ModOwnershipResolution.confirmed(modMeta, "harness_capture"),
                    List.of(),
                    1,
                    0,
                    0,
                    List.of(),
                    Map.of(),
                    "",
                    "",
                    null,
                    null,
                    "",
                    EvidenceStatus.VERIFIED_CURRENT,
                    1,
                    List.of());
        }

        activeGameCapture.set(new TurnGameContextCapture(
                mainHand,
                null,
                List.of(),
                carriedStacks,
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                now,
                "minecraft:overworld",
                List.of(),
                heldPerception,
                null,
                "minecraft:plains"));
    }

    private TurnReplayTrace buildTrace(
            TurnSpec spec,
            boolean restartedBeforeTurn,
            int priorTurnsInSession,
            BridgeTurnOutcome outcome,
            SessionContext currentSession,
            boolean worldObservationReloadSupported,
            List<String> diskSnapshots) {
        boolean actionVerified = !outcome.appliedActions().isEmpty();
        if (outcome.reply() != null
                && outcome.reply().action != null
                && outcome.reply().action.type != null
                && !"NONE".equalsIgnoreCase(outcome.reply().action.type)
                && !outcome.appliedActions().isEmpty()) {
            actionVerified = true;
        }
        List<String> appliedActionNames = outcome.appliedActions().stream()
                .map(Enum::name)
                .toList();
        boolean handledLocallyWithoutCloud = outcome.httpCalls().isEmpty()
                && outcome.reply() != null
                && JavaTurnRuntime.LOCAL_PLANNING_MODE_TAG.equals(outcome.reply().mode);
        boolean userContextJsonValid = handledLocallyWithoutCloud || outcome.lastUserContextJsonValid();
        PlanningTurnBundle pr = outcome.reply() != null ? outcome.reply().planningResult : null;
        String persistedGoalIdObserved = "";
        if (pr != null && pr.persistedGoalId() != null) {
            persistedGoalIdObserved = pr.persistedGoalId().trim();
        }
        String planningIntentObserved = (pr != null && pr.planningIntent() != null) ? pr.planningIntent() : "";
        String planningGoalActionObserved = (pr != null && pr.goalAction() != null) ? pr.goalAction().name() : "";
        List<String> resolvedLocalGoalTitlesObserved = (pr != null && pr.activeGoals() != null)
                ? pr.activeGoals().stream()
                        .map(PersistedGoalRecord::title)
                        .filter(title -> title != null && !title.isBlank())
                        .toList()
                : List.of();
        List<String> activeAcceptedGoalTitlesObserved = List.of();
        if (currentSession != null && memoryStore != null) {
            activeAcceptedGoalTitlesObserved = memoryStore.loadSnapshot(currentSession).activeAcceptedGoals().stream()
                    .map(PersistedGoalRecord::title)
                    .filter(title -> title != null && !title.isBlank())
                    .toList();
        }
        boolean inWorldProgressSignalObserved = hasInWorldProgressSignal(outcome.lastUserContextJson());
        return new TurnReplayTrace(
                spec.turnIndex(),
                spec.saveId(),
                spec.playerUuid(),
                PlanningCompanionId.fromId(spec.actorCompanion()).id(),
                spec.companionMode(),
                spec.simulatedDayOffset(),
                spec.clockCommandOnly(),
                restartedBeforeTurn,
                priorTurnsInSession,
                outcome.lastOutgoingHttpBody(),
                outcome.lastSystemPrompt(),
                outcome.lastUserContextJson(),
                outcome.replyDialogue(),
                actionVerified,
                appliedActionNames,
                diskSnapshots,
                outcome.runtimeErrorCode(),
                userContextJsonValid,
                handledLocallyWithoutCloud,
                persistedGoalIdObserved,
                activeAcceptedGoalTitlesObserved,
                inWorldProgressSignalObserved,
                worldObservationReloadSupported,
                planningIntentObserved,
                planningGoalActionObserved,
                resolvedLocalGoalTitlesObserved);
    }

    static final double TICKS_PER_MINECRAFT_DAY = 24_000.0d;
    private static final String ELAPSED_IN_WORLD_DAYS_KEY = "in_world_days_elapsed";
    private static final Set<String> DAY_UNIT_IN_WORLD_KEYS = Set.of(
            "in_world_day",
            "world_day",
            "game_day");
    private static final Set<String> TICK_UNIT_IN_WORLD_KEYS = Set.of(
            "world_time_ticks",
            "game_time",
            "day_time");
    private static final Set<String> IN_WORLD_DAY_OR_TIME_KEYS = Set.of(
            "in_world_day",
            "world_day",
            "game_day",
            "world_time_ticks",
            "in_world_days_elapsed",
            "day_time",
            "game_time");
    private static final Set<String> EXCLUDED_IN_WORLD_SIGNAL_KEYS = Set.of(
            "player_message",
            "proposed_routes",
            "note");

    private static double computeScopedElapsedInWorldDays(
            List<TurnReplayTrace> traces, TurnReplayTrace finalTrace) {
        if (traces == null || traces.isEmpty() || finalTrace == null) {
            return 0.0d;
        }
        Map<String, List<Double>> scopedSignals = new LinkedHashMap<>();
        String targetSaveId = finalTrace.saveId();
        String targetPlayerUuid = finalTrace.playerUuid();
        for (TurnReplayTrace trace : traces) {
            if (trace == null) {
                continue;
            }
            if (!Objects.equals(targetSaveId, trace.saveId())
                    || !Objects.equals(targetPlayerUuid, trace.playerUuid())) {
                continue;
            }
            recordInWorldNumericSignals(trace.userContextJson(), scopedSignals);
        }
        return computeOrderedElapsedInWorldDays(scopedSignals);
    }

    private static boolean hasInWorldProgressSignal(String userContextJson) {
        if (userContextJson == null || userContextJson.isBlank()) {
            return false;
        }
        Map<String, List<Double>> found = new LinkedHashMap<>();
        recordInWorldNumericSignals(userContextJson, found);
        return !found.isEmpty();
    }

    private static void recordInWorldNumericSignals(
            String userContextJson, Map<String, List<Double>> outByKey) {
        if (userContextJson == null || userContextJson.isBlank()) {
            return;
        }
        try {
            JsonElement parsed = JsonParser.parseString(userContextJson);
            if (parsed != null && parsed.isJsonObject()) {
                collectInWorldSignalsRecursive(parsed.getAsJsonObject(), outByKey);
            }
        } catch (Exception ignored) {
            // Non-JSON or malformed context yields zero verified signals.
        }
    }

    private static void collectInWorldSignalsRecursive(
            JsonElement element, Map<String, List<Double>> outByKey) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (element.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                String key = entry.getKey();
                if (key == null
                        || EXCLUDED_IN_WORLD_SIGNAL_KEYS.contains(key)
                        || key.endsWith("_ms")) {
                    continue;
                }
                JsonElement val = entry.getValue();
                if (IN_WORLD_DAY_OR_TIME_KEYS.contains(key)
                        && val != null
                        && val.isJsonPrimitive()
                        && val.getAsJsonPrimitive().isNumber()) {
                    double numericValue = val.getAsDouble();
                    if (Double.isFinite(numericValue)) {
                        outByKey.computeIfAbsent(key, ignored -> new ArrayList<>())
                                .add(numericValue);
                    }
                } else {
                    collectInWorldSignalsRecursive(val, outByKey);
                }
            }
        } else if (element.isJsonArray()) {
            for (JsonElement item : element.getAsJsonArray()) {
                collectInWorldSignalsRecursive(item, outByKey);
            }
        }
    }

    static double computeOrderedElapsedInWorldDays(Map<String, List<Double>> signalsByKey) {
        if (signalsByKey == null || signalsByKey.isEmpty()) {
            return 0.0d;
        }
        double maxElapsedDays = 0.0d;
        for (Map.Entry<String, List<Double>> entry : signalsByKey.entrySet()) {
            String key = entry.getKey();
            List<Double> vals = entry.getValue();
            if (key == null || vals == null || vals.isEmpty()) {
                continue;
            }
            boolean isElapsedKey = ELAPSED_IN_WORLD_DAYS_KEY.equals(key);
            boolean isDayKey = DAY_UNIT_IN_WORLD_KEYS.contains(key);
            boolean isTickKey = TICK_UNIT_IN_WORLD_KEYS.contains(key);
            if (!isElapsedKey && !isDayKey && !isTickKey) {
                continue;
            }
            for (int i = 0; i < vals.size(); i++) {
                Double current = vals.get(i);
                if (current == null || !Double.isFinite(current)) {
                    return Double.NEGATIVE_INFINITY;
                }
                if (isElapsedKey && current < 0.0d) {
                    return Double.NEGATIVE_INFINITY;
                }
                if (i > 0 && current < vals.get(i - 1)) {
                    return Double.NEGATIVE_INFINITY;
                }
            }
            if (isElapsedKey) {
                maxElapsedDays = Math.max(maxElapsedDays, vals.get(vals.size() - 1));
            } else if (isDayKey && vals.size() >= 2) {
                double elapsed = vals.get(vals.size() - 1) - vals.get(0);
                maxElapsedDays = Math.max(maxElapsedDays, elapsed);
            } else if (isTickKey && vals.size() >= 2) {
                double elapsed = (vals.get(vals.size() - 1) - vals.get(0)) / TICKS_PER_MINECRAFT_DAY;
                maxElapsedDays = Math.max(maxElapsedDays, elapsed);
            }
        }
        return maxElapsedDays;
    }

    static boolean hasAdvancingInWorldSignal(Map<String, List<Double>> signalsByKey) {
        return computeOrderedElapsedInWorldDays(signalsByKey) >= 1.0d;
    }

    private void handleChatCompletions(HttpExchange exchange) throws IOException {
        byte[] rawBytes = exchange.getRequestBody().readAllBytes();
        String rawBody = new String(rawBytes, StandardCharsets.UTF_8);

        String sysPrompt = "";
        String userCtxJson = "";
        boolean userContextJsonValid = false;
        try {
            JsonObject root = JsonParser.parseString(rawBody).getAsJsonObject();
            JsonArray messages = root.getAsJsonArray("messages");
            if (messages != null) {
                for (int i = 0; i < messages.size(); i++) {
                    JsonElement msgEl = messages.get(i);
                    if (msgEl == null || !msgEl.isJsonObject()) {
                        continue;
                    }
                    JsonObject msgObj = msgEl.getAsJsonObject();
                    String role = msgObj.has("role") && !msgObj.get("role").isJsonNull()
                            ? msgObj.get("role").getAsString()
                            : "";
                    if ("system".equalsIgnoreCase(role)) {
                        JsonElement sysEl = msgObj.get("content");
                        if (sysEl != null && !sysEl.isJsonNull() && sysEl.isJsonPrimitive()) {
                            sysPrompt = sysEl.getAsString();
                        }
                        break;
                    }
                }
                for (int i = messages.size() - 1; i >= 0; i--) {
                    JsonElement msgEl = messages.get(i);
                    if (msgEl == null || !msgEl.isJsonObject()) {
                        continue;
                    }
                    JsonObject msgObj = msgEl.getAsJsonObject();
                    String role = msgObj.has("role") && !msgObj.get("role").isJsonNull()
                            ? msgObj.get("role").getAsString()
                            : "";
                    if ("user".equalsIgnoreCase(role)) {
                        JsonElement usrEl = msgObj.get("content");
                        if (usrEl != null
                                && !usrEl.isJsonNull()
                                && usrEl.isJsonPrimitive()
                                && usrEl.getAsJsonPrimitive().isString()) {
                            String candidate = usrEl.getAsString();
                            try {
                                JsonElement parsed = JsonParser.parseString(candidate);
                                if (parsed != null && parsed.isJsonObject()) {
                                    userCtxJson = candidate;
                                    userContextJsonValid = true;
                                }
                            } catch (Exception ignored) {
                                userCtxJson = "";
                                userContextJsonValid = false;
                            }
                        } else if (usrEl != null && usrEl.isJsonObject()) {
                            userCtxJson = usrEl.toString();
                            userContextJsonValid = true;
                        }
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
            // Preserve raw body faithfully even if request is non-standard.
            userCtxJson = "";
            userContextJsonValid = false;
        }

        CapturedHttpCall captured =
                new CapturedHttpCall(rawBody, sysPrompt, userCtxJson, userContextJsonValid);
        currentTurnHttpCalls.add(captured);
        allHttpCalls.add(captured);

        int round = turnHttpRoundCounter.incrementAndGet();
        String scripted = round == 1 ? nextAssistantContent.get() : DEFAULT_FILLER_JSON;
        String responsePayload = buildOpenAiResponsePayload(scripted, round);

        byte[] out = responsePayload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, out.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(out);
        }
    }

    private static String buildOpenAiResponsePayload(String scriptedContent, int seq) {
        String content = (scriptedContent == null || scriptedContent.isBlank())
                ? DEFAULT_FILLER_JSON
                : scriptedContent;
        try {
            JsonElement parsed = JsonParser.parseString(content);
            if (parsed.isJsonObject() && parsed.getAsJsonObject().has("choices")) {
                return content;
            }
        } catch (Exception ignored) {
            // Plain text or non-JSON content is wrapped normally in choices[0].message.content.
        }
        JsonObject resp = new JsonObject();
        resp.addProperty("id", "chatcmpl-w3c-" + seq);
        resp.addProperty("model", "w3c-replay-model");
        JsonArray choices = new JsonArray();
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", content);
        choice.add("message", msg);
        choice.addProperty("finish_reason", "stop");
        choices.add(choice);
        resp.add("choices", choices);
        JsonObject usage = new JsonObject();
        usage.addProperty("prompt_tokens", 180);
        usage.addProperty("completion_tokens", 42);
        usage.addProperty("total_tokens", 222);
        resp.add("usage", usage);
        return ProtocolConstants.GSON.toJson(resp);
    }

    private static TurnGameContextCapture emptyCapture(long nowMs) {
        return TurnGameContextCapture.fromMainHand(MainHandCaptureResult.empty("minecraft:overworld", nowMs));
    }

    private static UUID parseUuidSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static ObservationKind inferObservationKind(String registryId) {
        String lower = registryId.toLowerCase(Locale.ROOT);
        if (lower.contains("biome")) {
            return ObservationKind.BIOME_VISITED;
        }
        if (lower.contains("skeleton")
                || lower.contains("drowned")
                || lower.contains("zombie")
                || lower.contains("ambush")
                || lower.contains("entity")
                || lower.contains("mimic")) {
            return ObservationKind.ENTITY_ENCOUNTERED;
        }
        if (lower.contains("kiln")
                || lower.contains("ruin")
                || lower.contains("temple")
                || lower.contains("dungeon")
                || lower.contains("village")
                || lower.contains("fortress")
                || lower.contains("tower")
                || lower.contains("structure")) {
            return ObservationKind.STRUCTURE_OBSERVED;
        }
        return ObservationKind.LANDMARK_OBSERVED;
    }

    private static String namespaceOf(String id) {
        if (id == null || id.isBlank()) {
            return "minecraft";
        }
        int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon) : "minecraft";
    }

    private static String readableLabel(String id) {
        if (id == null || id.isBlank()) {
            return "";
        }
        int colon = id.indexOf(':');
        String path = colon >= 0 ? id.substring(colon + 1) : id;
        return path.replace('_', ' ');
    }

    private static void seedBaselineKnowledge(LocalModpackKnowledgeService knowledge) {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭",
                        "通用金属锭。", List.of("c:ingots/iron"), true),
                new ItemIdentity("minecraft:copper_ingot", "minecraft", "copper_ingot", "铜锭",
                        "导电金属锭。", List.of("c:ingots/copper"), true),
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板",
                        "基础木板。", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:spruce_stairs", "minecraft", "spruce_stairs", "云杉木楼梯",
                        "建筑台阶。", List.of(), true),
                new ItemIdentity("minecraft:stick", "minecraft", "stick", "木棍",
                        "基础工具手柄。", List.of("c:rods/wooden"), true),
                new ItemIdentity("minecraft:bowl", "minecraft", "bowl", "碗",
                        "盛放炖菜的容器。", List.of(), true),
                new ItemIdentity("minecraft:coal", "minecraft", "coal", "煤炭",
                        "燃料。", List.of("minecraft:coals"), true),
                new ItemIdentity("minecraft:bread", "minecraft", "bread", "面包",
                        "基础干粮。", List.of(), true),
                new ItemIdentity("minecraft:beef", "minecraft", "beef", "生牛肉",
                        "可烹调的生肉。", List.of(), true),
                new ItemIdentity("minecraft:carrot", "minecraft", "carrot", "胡萝卜",
                        "蔬菜食材。", List.of(), true),
                new ItemIdentity("minecraft:potato", "minecraft", "potato", "马铃薯",
                        "蔬菜食材。", List.of(), true),
                new ItemIdentity("minecraft:shield", "minecraft", "shield", "盾牌",
                        "格挡近战与远程伤害。", List.of(), true),
                new ItemIdentity("minecraft:iron_pickaxe", "minecraft", "iron_pickaxe", "铁镐",
                        "采掘工具。", List.of("minecraft:pickaxes"), true),
                new ItemIdentity("farmersdelight:cooking_pot", "farmersdelight", "cooking_pot", "厨锅",
                        "农夫乐事炖煮厨具。", List.of(), true),
                new ItemIdentity("farmersdelight:beef_stew", "farmersdelight", "beef_stew", "炖牛肉",
                        "高回复料理。", List.of(), true),
                new ItemIdentity("artifacts:running_shoes", "artifacts", "running_shoes", "跑鞋",
                        "Curios 脚部饰品，提升赶路机动性。", List.of(), true),
                new ItemIdentity("create:mechanical_press", "create", "mechanical_press", "动力辊压机",
                        "机械动力压板设备。", List.of("create:kinetics"), true),
                new ItemIdentity("create:iron_sheet", "create", "iron_sheet", "铁板",
                        "辊压加工后的工业金属板。", List.of("c:plates/iron"), true));

        List<IngredientAlternative> planksAlts = List.of(
                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"));

        List<RecipeRecord> recipes = List.of(
                new RecipeRecord(
                        "minecraft:shield",
                        "minecraft:crafting_shaped",
                        "minecraft",
                        "equipment",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(
                                RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1),
                                RecipeIngredientSpec.tag(1, "minecraft:planks", planksAlts, 6)),
                        List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                        false,
                        false,
                        List.of(),
                        "minecraft_recipe_manager"),
                new RecipeRecord(
                        "minecraft:iron_pickaxe",
                        "minecraft:crafting_shaped",
                        "minecraft",
                        "equipment",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(
                                RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 3),
                                RecipeIngredientSpec.item(1, "minecraft:stick", "木棍", 2)),
                        List.of(RecipeOutputSpec.of("minecraft:iron_pickaxe", "铁镐", 1)),
                        false,
                        false,
                        List.of(),
                        "minecraft_recipe_manager"),
                new RecipeRecord(
                        "farmersdelight:cooking/beef_stew",
                        "farmersdelight:cooking",
                        "farmersdelight",
                        "food",
                        RecipeSupportLevel.PARTIAL,
                        List.of(
                                RecipeIngredientSpec.item(0, "minecraft:beef", "生牛肉", 1),
                                RecipeIngredientSpec.item(1, "minecraft:carrot", "胡萝卜", 1),
                                RecipeIngredientSpec.item(2, "minecraft:potato", "马铃薯", 1),
                                RecipeIngredientSpec.item(3, "minecraft:bowl", "碗", 1)),
                        List.of(RecipeOutputSpec.of("farmersdelight:beef_stew", "炖牛肉", 1)),
                        false,
                        false,
                        List.of("heat_required", "machine_specific:farmersdelight:cooking"),
                        "minecraft_recipe_manager"));

        List<InstalledModMetadata> mods = List.of(
                InstalledModMetadata.minimal("farmersdelight", "Farmer's Delight", "1.3.4", "1.21.1", "neoforge", true),
                InstalledModMetadata.minimal("artifacts", "Artifacts", "13.2.5", "1.21.1", "neoforge", true),
                InstalledModMetadata.minimal("create", "Create", "6.0.10", "1.21.1", "neoforge", true));

        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                BASE_CLOCK_MS,
                items,
                Map.of(
                        "minecraft:planks", List.of("minecraft:oak_planks"),
                        "c:ingots/iron", List.of("minecraft:iron_ingot"),
                        "c:ingots/copper", List.of("minecraft:copper_ingot")),
                recipes,
                List.of("heat_required"),
                true,
                List.of(),
                mods));
    }

    private static String resolveGitSha() {
        try {
            Process p = new ProcessBuilder("git", "rev-parse", "--short", "HEAD")
                    .redirectErrorStream(true)
                    .start();
            byte[] out = p.getInputStream().readAllBytes();
            if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) {
                String sha = new String(out, StandardCharsets.UTF_8).trim();
                if (!sha.isEmpty()) {
                    return sha;
                }
            }
        } catch (Exception ignored) {
            // Fall back cleanly when git is unavailable.
        }
        return "workspace-head";
    }
}
