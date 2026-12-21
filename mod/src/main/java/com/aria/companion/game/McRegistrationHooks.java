package com.aria.companion.game;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.AriaHttpClient;
import com.aria.companion.bridge.SilentModeSettings;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnPlanningProvider;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalGuideIndex;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLPaths;

/**
 * Common-side registration hooks for Lead to call from AriaMod.java.
 * Strictly isolated from client-only Minecraft classes so dedicated servers and common init
 * never touch net.minecraft.client.*.
 */
public final class McRegistrationHooks {
    private static final AtomicBoolean COMMON_REGISTERED = new AtomicBoolean(false);

    private static volatile AriaBridgeService bridgeService;
    private static volatile CloudConfigManager cloudConfigManager;
    private static volatile CloudConnectionTestResult.CloudConfigPort wrappedCloudConfigPort;
    private static volatile GameEventCapture eventCapture;
    private static volatile InformationVisibilityPolicy visibilityPolicy;
    private static volatile LocalModpackKnowledgeService knowledgeService;
    private static volatile SaveScopedInventoryService inventoryService;
    private static volatile ExternalKnowledgeLookupPort externalLookupService;
    private static volatile ExplorationObservationPort explorationService;
    private static volatile TurnEvidenceProvider turnEvidenceProvider;
    private static volatile FilePlanningMemoryStore planningMemoryStore;
    private static volatile FileSharedMemoryStore sharedMemoryStore;
    private static volatile ExternalKnowledgeRetrievalPort externalKnowledgeRetrievalPort =
            com.aria.companion.external.RouteBExternalKnowledgeService.createProductionDefault();
    private static volatile ModpackInspectionPort modInspectionService;
    private static volatile PlanningToolExecutorPort planningToolExecutor;
    private static volatile RouteAdmissionValidatorPort routeAdmissionValidator;
    private static volatile TurnPlanningProvider turnPlanningProvider;
    private static volatile Runnable dialogueOpenHandler = () -> {};
    private static volatile BiConsumer<String, Long> clientBubbleListener = (text, durationMs) -> {};
    private static volatile DialogueUiCallback rawUiCallback;

    static {
        com.aria.companion.external.DocumentAliases.setEnglishNameResolver(
                com.aria.companion.tools.LocalGuideIndex::englishName);
    }

    private McRegistrationHooks() {}

    /**
     * Registers entity types, entity attributes, server event capture, /aria commands,
     * and initializes the loopback AriaBridgeService.
     */
    public static void registerCommon(IEventBus modEventBus, IEventBus gameEventBus) {
        Objects.requireNonNull(modEventBus, "modEventBus");
        Objects.requireNonNull(gameEventBus, "gameEventBus");
        if (!COMMON_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        AriaEntities.register(modEventBus);
        AriaSounds.register(modEventBus);
        AriaBridgeService service = getOrCreateBridgeService();
        GameEventCapture capture = new GameEventCapture(service);
        capture.setInventoryAwarenessPort(getOrCreateInventoryService());
        capture.setModpackKnowledgePort(new AsyncIndexingKnowledgePort(getOrCreateKnowledgeService()));
        capture.setExplorationObservationPort(getOrCreateExplorationService());
        capture.setSharedMemoryPort(service.getSharedMemoryPort());
        capture.setPlanningMemoryPort(getOrCreatePlanningMemoryStore());
        capture.setMemoryExportDir(resolveMemoryExportDir());
        capture.setTurnTracePort(service.getTurnTracePort());
        capture.register(gameEventBus);
        eventCapture = capture;
    }

    /**
     * Stateless production factory wiring AriaBridgeService for the configured {@link AriaConfig#runtimeMode()}.
     * Without a {@link CloudConfigManager}, {@code JAVA_LIVE} stays unconfigured fail-closed (J1 contract).
     */
    public static AriaBridgeService createBridgeService(AriaConfig config) {
        Objects.requireNonNull(config, "config");
        if (config.runtimeMode().isNativeJava()) {
            JavaTurnRuntime runtime = JavaTurnRuntime.fromMode(config.runtimeMode(), config.requestTimeoutMs());
            return new AriaBridgeService(runtime);
        }
        return new AriaBridgeService(new AriaHttpClient(config));
    }

    /**
     * J2 production factory wiring AriaBridgeService to a live {@link CloudConfigManager} (OpenAI-compatible
     * async Java HTTP provider + session-only endpoint-bound credentials, zero Python/Node/startup probes).
     */
    public static AriaBridgeService createBridgeService(AriaConfig config, CloudConfigManager configManager) {
        return createBridgeService(config, configManager, TurnEvidenceProvider.NONE);
    }

    /**
     * J3 production factory wiring AriaBridgeService to a live {@link CloudConfigManager} and
     * an off-thread {@link TurnEvidenceProvider} for local modpack knowledge, inventory awareness,
     * and visibility filtering.
     */
    public static AriaBridgeService createBridgeService(
            AriaConfig config, CloudConfigManager configManager, TurnEvidenceProvider evidenceProvider) {
        return createBridgeService(config, configManager, evidenceProvider, TurnPlanningProvider.NONE);
    }

    /**
     * J4 production factory wiring AriaBridgeService to live {@link CloudConfigManager},
     * {@link TurnEvidenceProvider}, and off-thread {@link TurnPlanningProvider} (including its
     * save/player-isolated {@code PlanningMemoryPort} write guard).
     */
    public static AriaBridgeService createBridgeService(
            AriaConfig config,
            CloudConfigManager configManager,
            TurnEvidenceProvider evidenceProvider,
            TurnPlanningProvider planningProvider) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(configManager, "configManager");
        AriaBridgeService service;
        if (config.runtimeMode().isNativeJava()) {
            service = new AriaBridgeService(configManager.createRuntime());
        } else {
            service = new AriaBridgeService(new AriaHttpClient(config));
        }
        if (evidenceProvider != null) {
            service.setTurnEvidenceProvider(evidenceProvider);
        }
        if (planningProvider != null && planningProvider != TurnPlanningProvider.NONE) {
            service.setTurnPlanningProvider(planningProvider);
            if (config.runtimeMode().isNativeJava()
                    && planningProvider.memoryPort() instanceof FilePlanningMemoryStore fileStore) {
                fileStore.storageRootDir().ifPresent(
                        root -> service.setSharedMemoryPort(FileSharedMemoryStore.underPlanningMemoryDir(root)));
            }
        }
        return service;
    }

    public static synchronized InformationVisibilityPolicy getOrCreateVisibilityPolicy() {
        if (visibilityPolicy == null) {
            visibilityPolicy = new DefaultInformationVisibilityPolicy();
        }
        return visibilityPolicy;
    }

    public static synchronized LocalModpackKnowledgeService getOrCreateKnowledgeService() {
        if (knowledgeService == null) {
            knowledgeService = new LocalModpackKnowledgeService();
            LocalModpackKnowledgeService ref = knowledgeService;
            Runtime.getRuntime().addShutdownHook(new Thread(ref::shutdown, "aria-knowledge-shutdown"));
        }
        return knowledgeService;
    }

    public static synchronized SaveScopedInventoryService getOrCreateInventoryService() {
        if (inventoryService == null) {
            inventoryService = new SaveScopedInventoryService(getOrCreateVisibilityPolicy());
        }
        return inventoryService;
    }

    public static synchronized ExternalKnowledgeLookupPort getOrCreateExternalLookupService() {
        if (externalLookupService == null) {
            externalLookupService = new DefaultExternalKnowledgeLookupService();
        }
        return externalLookupService;
    }

    public static synchronized ExplorationObservationPort getOrCreateExplorationService() {
        if (explorationService == null) {
            explorationService = new SaveScopedExplorationService(getOrCreateVisibilityPolicy());
        }
        return explorationService;
    }

    public static synchronized TurnEvidenceProvider getOrCreateTurnEvidenceProvider() {
        if (turnEvidenceProvider == null) {
            turnEvidenceProvider = new DefaultTurnEvidenceProvider(
                    getOrCreateKnowledgeService(),
                    getOrCreateInventoryService(),
                    getOrCreateVisibilityPolicy(),
                    null,
                    getOrCreateExternalLookupService(),
                    getOrCreateExplorationService());
        }
        return turnEvidenceProvider;
    }

    public static synchronized FilePlanningMemoryStore getOrCreatePlanningMemoryStore() {
        if (planningMemoryStore == null) {
            planningMemoryStore = new FilePlanningMemoryStore(resolvePlanningMemoryDir());
        }
        return planningMemoryStore;
    }

    public static synchronized FileSharedMemoryStore getOrCreateSharedMemoryStore() {
        if (sharedMemoryStore == null) {
            Path root = getOrCreatePlanningMemoryStore()
                    .storageRootDir()
                    .orElseGet(McRegistrationHooks::resolvePlanningMemoryDir);
            sharedMemoryStore = FileSharedMemoryStore.underPlanningMemoryDir(root);
        }
        return sharedMemoryStore;
    }

    /**
     * Replaceable Team F external knowledge retrieval SPI hook.
     * Production uses the settings-gated official documentation service. Null disconnects it.
     */
    public static synchronized void setExternalKnowledgeRetrievalPort(ExternalKnowledgeRetrievalPort port) {
        externalKnowledgeRetrievalPort = port == null ? ExternalKnowledgeRetrievalPort.UNAVAILABLE : port;
        planningToolExecutor = null;
        if (turnPlanningProvider instanceof AdventurePlanningService service) {
            PlanningToolExecutorPort refreshed = getOrCreatePlanningToolExecutor();
            service.setToolExecutorPort(refreshed);
            if (bridgeService != null) {
                bridgeService.setTurnPlanningProvider(service);
            }
        }
    }

    public static synchronized ModpackInspectionPort getOrCreateModInspectionService() {
        if (modInspectionService == null) {
            modInspectionService = new NeoForgeModInspectionService(getOrCreateKnowledgeService());
        }
        return modInspectionService;
    }

    public static synchronized PlanningToolExecutorPort getOrCreatePlanningToolExecutor() {
        if (planningToolExecutor == null) {
            DefaultPlanningToolExecutor executor = new DefaultPlanningToolExecutor(
                    getOrCreateKnowledgeService(),
                    getOrCreateInventoryService(),
                    getOrCreateExplorationService(),
                    getOrCreateExternalLookupService(),
                    getOrCreateVisibilityPolicy(),
                    externalKnowledgeRetrievalPort,
                    PlanningToolExecutorPort.PlanningLoopConfig.defaults());
            executor.setModInspectionPort(getOrCreateModInspectionService());
            executor.setLocalGuidePort(LocalGuideIndex.port());
            executor.setPlanningMemoryPort(getOrCreatePlanningMemoryStore());
            executor.setActiveCompanionPort(ActiveCompanionRegistry.port());
            planningToolExecutor = executor;
        }
        return planningToolExecutor;
    }

    public static synchronized RouteAdmissionValidatorPort getOrCreateRouteAdmissionValidator() {
        if (routeAdmissionValidator == null) {
            routeAdmissionValidator = new RouteProposalAdmissionValidator(
                    getOrCreateKnowledgeService(),
                    getOrCreateInventoryService(),
                    getOrCreateExplorationService(),
                    getOrCreateVisibilityPolicy());
        }
        return routeAdmissionValidator;
    }

    public static synchronized TurnPlanningProvider getOrCreateTurnPlanningProvider() {
        if (turnPlanningProvider == null) {
            turnPlanningProvider = new AdventurePlanningService(
                    getOrCreateKnowledgeService(),
                    getOrCreateInventoryService(),
                    getOrCreateVisibilityPolicy(),
                    getOrCreatePlanningMemoryStore(),
                    getOrCreateExplorationService(),
                    getOrCreateExternalLookupService(),
                    getOrCreatePlanningToolExecutor(),
                    getOrCreateRouteAdmissionValidator(),
                    ActiveCompanionRegistry.port());
        }
        return turnPlanningProvider;
    }

    public static GameEventCapture getEventCapture() {
        return eventCapture;
    }

    public static boolean switchCompanionCharacter(ServerPlayer player, PlanningCompanionId targetCharacter) {
        GameEventCapture capture = eventCapture;
        if (capture == null || player == null || targetCharacter == null) {
            return false;
        }
        return capture.switchCompanionCharacter(player, targetCharacter);
    }

    public static synchronized CloudConfigManager getOrCreateCloudConfigManager() {
        if (cloudConfigManager == null) {
            AriaConfig config = AriaConfig.fromEnvironment();
            cloudConfigManager = new CloudConfigManager(config.runtimeMode(), resolveClientCloudConfigPath());
            CloudConfigManager ref = cloudConfigManager;
            Runtime.getRuntime().addShutdownHook(new Thread(ref::shutdown, "aria-cloud-shutdown"));
        }
        return cloudConfigManager;
    }

    public static synchronized CloudConnectionTestResult.CloudConfigPort getCloudConfigPort() {
        if (wrappedCloudConfigPort == null) {
            CloudConfigManager manager = getOrCreateCloudConfigManager();
            wrappedCloudConfigPort = new BridgeSyncingCloudConfigPort(manager);
        }
        return wrappedCloudConfigPort;
    }

    public static synchronized AriaBridgeService getOrCreateBridgeService() {
        if (bridgeService == null) {
            AriaConfig config = AriaConfig.fromEnvironment();
            AriaBridgeService created = createBridgeService(
                    config,
                    getOrCreateCloudConfigManager(),
                    getOrCreateTurnEvidenceProvider(),
                    getOrCreateTurnPlanningProvider());
            if (config.runtimeMode().isNativeJava()) {
                created.setSharedMemoryPort(getOrCreateSharedMemoryStore());
            }
            created.bindActiveCompanionPort(ActiveCompanionRegistry.port());
            created.configureSilentModePersistence(new SilentModeSettings());
            if (rawUiCallback != null) {
                created.setUiCallback(wrapUiCallback(rawUiCallback));
            }
            bridgeService = created;
        }
        return bridgeService;
    }

    private static Path resolvePlanningMemoryDir() {
        try {
            Path dir = FMLPaths.GAMEDIR.get();
            if (dir != null) {
                return dir.resolve(".aria_runtime").resolve("planning_memory");
            }
        } catch (Throwable ignored) {
            // Outside FML runtime (e.g., plain JUnit tests), fall back to local isolated directory.
        }
        return Path.of(".aria_runtime", "planning_memory");
    }

    public static Path resolveMemoryExportDir() {
        try {
            Path dir = FMLPaths.GAMEDIR.get();
            if (dir != null) {
                return dir.resolve(".aria_runtime").resolve("exports");
            }
        } catch (Throwable ignored) {
            // Outside FML runtime (e.g., plain JUnit tests), fall back to local isolated directory.
        }
        return Path.of(".aria_runtime", "exports");
    }

    private static Path resolveClientCloudConfigPath() {
        try {
            Path dir = FMLPaths.CONFIGDIR.get();
            if (dir != null) {
                return dir.resolve("aria-cloud.json");
            }
        } catch (Throwable ignored) {
            // Outside FML runtime (e.g., plain JUnit tests), fall back to local config directory.
        }
        return Path.of("config", "aria-cloud.json");
    }

    private static final class BridgeSyncingCloudConfigPort implements CloudConnectionTestResult.CloudConfigPort {
        private final CloudConfigManager delegate;

        private BridgeSyncingCloudConfigPort(CloudConfigManager delegate) {
            this.delegate = delegate;
        }

        @Override
        public NativeRuntimeMode runtimeMode() {
            return delegate.runtimeMode();
        }

        @Override
        public CloudProviderConfig currentConfig() {
            return delegate.currentConfig();
        }

        @Override
        public CredentialStorageMode credentialStorageMode() {
            return delegate.credentialStorageMode();
        }

        @Override
        public boolean hasCredentialForCurrentEndpoint() {
            return delegate.hasCredentialForCurrentEndpoint();
        }

        @Override
        public boolean hasCredentialFor(String baseUrl) {
            return delegate.hasCredentialFor(baseUrl);
        }

        @Override
        public String maskedCredentialPreview(String baseUrl) {
            return delegate.maskedCredentialPreview(baseUrl);
        }

        @Override
        public String credentialBoundEndpointKey() {
            return delegate.credentialBoundEndpointKey();
        }

        @Override
        public ConnectionState currentConnectionState() {
            return delegate.currentConnectionState();
        }

        @Override
        public String currentStatusDetail() {
            return delegate.currentStatusDetail();
        }

        @Override
        public void saveConfiguration(CloudProviderConfig config, String newApiKeyOrNull, boolean clearApiKey) {
            delegate.saveConfiguration(config, newApiKeyOrNull, clearApiKey);
            syncBridgeState();
        }

        @Override
        public void clearConfiguration() {
            delegate.clearConfiguration();
            syncBridgeState();
        }

        @Override
        public CompletableFuture<CloudConnectionTestResult> testConnectionAsync(
                CloudProviderConfig candidateConfig, String candidateApiKeyOrNull) {
            return delegate.testConnectionAsync(candidateConfig, candidateApiKeyOrNull)
                    .whenComplete((result, err) -> syncBridgeState());
        }

        private void syncBridgeState() {
            AriaBridgeService service = bridgeService;
            if (service != null && service.isNativeJavaMode()) {
                service.syncNativeConnectionState(delegate.currentConnectionState(), delegate.currentStatusDetail());
            }
        }
    }

    public static DialogueActionPort getActionPort() {
        return getOrCreateBridgeService();
    }

    /**
     * Called by client setup / UX to register the UI callback receiving replies, errors,
     * pending states, connection changes, overhead bubbles, and session transitions.
     */
    public static void setUiCallback(DialogueUiCallback callback) {
        rawUiCallback = callback;
        AriaBridgeService service = getOrCreateBridgeService();
        service.setUiCallback(callback == null ? null : wrapUiCallback(callback));
    }

    /**
     * Called by client setup (McClientHooks) to bind Minecraft.getInstance()::execute
     * without introducing any client import into common code.
     */
    public static void setClientThreadExecutor(Executor clientExecutor) {
        getOrCreateBridgeService().setUiExecutor(clientExecutor);
    }

    /**
     * Called by UX client setup to open the private Chinese dialogue screen when the player
     * right-clicks Aria in world.
     */
    public static void setDialogueOpenHandler(Runnable handler) {
        dialogueOpenHandler = handler == null ? () -> {} : handler;
    }

    /**
     * Called by McClientHooks to mirror overhead bubble notifications into the entity renderer.
     */
    public static void setClientBubbleListener(BiConsumer<String, Long> listener) {
        clientBubbleListener = listener == null ? (text, durationMs) -> {} : listener;
    }

    static void triggerDialogueOpen() {
        Runnable handler = dialogueOpenHandler;
        if (handler != null) {
            handler.run();
        }
    }

    static DialogueUiCallback wrapUiCallbackForTest(DialogueUiCallback delegate) {
        return wrapUiCallback(delegate);
    }

    private static DialogueUiCallback wrapUiCallback(DialogueUiCallback delegate) {
        return new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                delegate.onReplyReceived(reply);
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                delegate.onError(requestId, errorCode, userMessage);
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                delegate.onPendingChanged(pending, activeRequestId);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                delegate.onConnectionStateChanged(state, detail);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                BiConsumer<String, Long> listener = clientBubbleListener;
                if (listener != null) {
                    listener.accept(bubbleText, durationMs);
                }
                delegate.onOverheadBubble(speaker, bubbleText, durationMs);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                BiConsumer<String, Long> listener = clientBubbleListener;
                if (listener != null) {
                    listener.accept("", 0L);
                }
                delegate.onSessionChanged(newSession);
            }

            @Override
            public void onAmbientObservation(PendingCompanionObservation observation) {
                delegate.onAmbientObservation(observation);
            }

            @Override
            public void onMoodChanged(CompanionMood mood, String source) {
                delegate.onMoodChanged(mood, source);
            }

            @Override
            public void onCompanionModeChanged(AllowedActionType mode) {
                delegate.onCompanionModeChanged(mode);
            }

            @Override
            public void onTurnStatus(String requestId, String statusText) {
                delegate.onTurnStatus(requestId, statusText);
            }
        };
    }

    /**
     * Ensures runtime knowledge capture callbacks invoked on the Minecraft server thread offload
     * inverted-index construction asynchronously rather than blocking ticks or resource reloads.
     */
    static final class AsyncIndexingKnowledgePort implements ModpackKnowledgePort {
        private final LocalModpackKnowledgeService delegate;
        private final Supplier<Path> gameDirSupplier;
        private final AtomicLong invalidationEpoch = new AtomicLong();

        AsyncIndexingKnowledgePort(LocalModpackKnowledgeService delegate) {
            this(delegate, ModpackCatalogCapture::currentGameDirOrNull);
        }

        AsyncIndexingKnowledgePort(LocalModpackKnowledgeService delegate, Supplier<Path> gameDirSupplier) {
            this.delegate = delegate;
            this.gameDirSupplier = gameDirSupplier;
        }

        @Override
        public void updateFromCapture(RuntimeKnowledgeCapture capture) {
            if (capture == null
                    || capture.modpackIdentity().isPresent()
                    || (!capture.complete()
                            && capture.registeredItems().isEmpty()
                            && capture.loadedRecipes().isEmpty())) {
                delegate.updateFromCaptureAsync(capture);
                return;
            }
            Path gameDir = gameDirSupplier.get();
            ModpackInspectionPort.ModpackIdentity cached = ModpackCatalogCapture.peekCachedModpackIdentity(gameDir);
            if (cached != null) {
                delegate.updateFromCaptureAsync(ModpackCatalogCapture.withModpackIdentity(capture, cached));
                return;
            }
            // Advance requestedGeneration synchronously before offloading the one-time manifest read.
            delegate.markReloadPending(capture.generation());
            long epoch = invalidationEpoch.get();
            CompletableFuture.runAsync(() -> {
                ModpackInspectionPort.ModpackIdentity resolved =
                        ModpackCatalogCapture.detectModpackIdentityCached(gameDir);
                if (invalidationEpoch.get() == epoch) {
                    delegate.updateFromCaptureAsync(ModpackCatalogCapture.withModpackIdentity(capture, resolved));
                }
            });
        }

        @Override
        public void markReloadPending(long nextGeneration) {
            delegate.markReloadPending(nextGeneration);
        }

        @Override
        public void invalidate(String reason) {
            invalidationEpoch.incrementAndGet();
            delegate.invalidate(reason);
        }

        @Override
        public long currentGeneration() {
            return delegate.currentGeneration();
        }

        @Override
        public long requestedGeneration() {
            return delegate.requestedGeneration();
        }

        @Override
        public long publishedGeneration() {
            return delegate.publishedGeneration();
        }

        @Override
        public TagMembershipResolution resolveCompleteTagMembership(String tagId) {
            return delegate.resolveCompleteTagMembership(tagId);
        }

        @Override
        public ItemLookupResult inspectItem(String queryOrItemId, int maxResults) {
            return delegate.inspectItem(queryOrItemId, maxResults);
        }

        @Override
        public RecipeQueryResult findRecipes(
                String outputItemOrQuery, boolean includePartialAndUnsupported, int maxRecipes) {
            return delegate.findRecipes(outputItemOrQuery, includePartialAndUnsupported, maxRecipes);
        }

        @Override
        public UsageQueryResult findItemUses(
                String inputItemOrQuery, boolean includePartialAndUnsupported, int maxUsages) {
            return delegate.findItemUses(inputItemOrQuery, includePartialAndUnsupported, maxUsages);
        }

        @Override
        public IngredientResolutionResult resolveIngredient(RecipeIngredientSpec ingredient, int maxAlternatives) {
            return delegate.resolveIngredient(ingredient, maxAlternatives);
        }

        @Override
        public List<String> getRecipeInputsSummary(RecipeRecord recipe, int maxInputs) {
            return delegate.getRecipeInputsSummary(recipe, maxInputs);
        }

        @Override
        public List<String> getRecipeOutputsSummary(RecipeRecord recipe, int maxOutputs) {
            return delegate.getRecipeOutputsSummary(recipe, maxOutputs);
        }

        @Override
        public List<IngredientAlternative> getAvailableAlternatives(
                RecipeIngredientSpec ingredient, InventoryEvidenceSnapshot inventoryOrNull, int maxAlternatives) {
            return delegate.getAvailableAlternatives(ingredient, inventoryOrNull, maxAlternatives);
        }

        @Override
        public List<String> resolveTagMembers(String tagId, int maxMembers) {
            return delegate.resolveTagMembers(tagId, maxMembers);
        }

        @Override
        public List<InstalledModMetadata> listInstalledMods() {
            return delegate.listInstalledMods();
        }

        @Override
        public java.util.Optional<InstalledModMetadata> findInstalledMod(String modIdOrQuery) {
            return delegate.findInstalledMod(modIdOrQuery);
        }

        @Override
        public ModOwnershipResolution resolveObjectOwnership(
                String registryNamespaceOrId, String optionalClassOrModuleHint) {
            return delegate.resolveObjectOwnership(registryNamespaceOrId, optionalClassOrModuleHint);
        }

        @Override
        public ModpackInspectionPort.ModpackOverview getModpackOverview(int maxTopMods) {
            return delegate.getModpackOverview(maxTopMods);
        }

        @Override
        public ModpackInspectionPort.Page<ModpackInspectionPort.ModSummary> searchMods(
                String query, boolean contentOnly, int offset, int limit) {
            return delegate.searchMods(query, contentOnly, offset, limit);
        }

        @Override
        public List<ModpackInspectionPort.DimensionInfo> listDimensions() {
            return delegate.listDimensions();
        }

        @Override
        public ModpackInspectionPort.Page<ItemIdentity> searchItems(
                String query, String modId, String tag, int offset, int limit) {
            return delegate.searchItems(query, modId, tag, offset, limit);
        }

        @Override
        public ModpackInspectionPort.Page<ModpackInspectionPort.EntityInfo> searchEntities(
                String query, String modId, int offset, int limit) {
            return delegate.searchEntities(query, modId, offset, limit);
        }

        @Override
        public KnowledgeMetrics getMetrics() {
            return delegate.getMetrics();
        }
    }
}
