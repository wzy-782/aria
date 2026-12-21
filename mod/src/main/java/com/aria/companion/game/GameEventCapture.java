package com.aria.companion.game;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.memory.ScopedMemoryExporter;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnTracePort;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side NeoForge event hooks, local /aria commands, observed container/trade cache,
 * and live GameThreadBridge implementation for Aria.
 * All local controls (/aria summon, follow, stay, bookmark, mute, status) work even when
 * the Python backend is offline.
 */
public final class GameEventCapture {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.game.events");
    private static final int EVENT_FLUSH_INTERVAL_TICKS = 20;
    private static final int MAX_RECENT_CHANGES = 24;
    private static final int MAX_OBSERVED_CONTAINERS = 16;
    private static final int MAX_OBSERVED_TRADES = 32;

    private static final Set<String> ROUTINE_LOW_IMPORTANCE_ITEMS = Set.of(
            "minecraft:cobblestone",
            "minecraft:dirt",
            "minecraft:netherrack",
            "minecraft:gravel",
            "minecraft:sand",
            "minecraft:cobbled_deepslate",
            "minecraft:stone");

    private static final List<String> HIGH_IMPORTANCE_ITEM_TOKENS = List.of(
            "diamond", "emerald", "netherite", "ancient_debris", "totem", "elytra", "trident", "nether_star", "relic");

    private final AriaBridgeService bridgeService;
    private final Map<UUID, SessionContext> playerSessions = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<String>> recentChangesByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, AriaProtocolModels.ObservedContainer>> observedContainersByPlayer =
            new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, ContainerIdentity>> observedContainerIdentitiesByPlayer =
            new ConcurrentHashMap<>();
    private final Map<UUID, List<AriaProtocolModels.ObservedTrade>> observedTradesByPlayer =
            new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDimensionChangeMsByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> busyInCombatByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, PendingWitnessedDeath> pendingWitnessedDeaths = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> lastCompanionPresentByPlayer = new ConcurrentHashMap<>();
    private final AmbientObservationTracker ambientTracker = new AmbientObservationTracker();
    private final AtomicLong knowledgeGeneration = new AtomicLong(0L);

    private volatile MinecraftServer activeServer;
    private volatile InventoryAwarenessPort inventoryAwarenessPort;
    private volatile ModpackKnowledgePort modpackKnowledgePort;
    private volatile ExplorationObservationPort explorationObservationPort;
    private volatile ExplorationObservationRecorder explorationRecorder;
    private volatile SharedMemoryPort sharedMemoryPort;
    private volatile PlanningMemoryPort planningMemoryPort;
    private volatile TurnTracePort turnTracePort;
    private volatile Path memoryExportDir;
    private volatile Consumer<RuntimeKnowledgeCapture> knowledgeCaptureListener;
    private volatile RuntimeKnowledgeCapture latestKnowledgeCapture;
    private volatile RecipeManager lastCapturedRecipeManager;
    private volatile int lastCapturedTick = -1;
    private volatile String lastCaptureCause = "";
    private int tickCounter = 0;
    private int explorationTickCounter = 0;
    private volatile com.aria.companion.game.RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession activeCaptureSession;
    private volatile long activeCaptureGeneration = 0L;
    private volatile CompletableFuture<RuntimeKnowledgeCapture> activeCaptureFuture;
    private volatile String activeCaptureCause = "";
    private volatile RecipeManager activeCaptureRecipeManager;

    public GameEventCapture(AriaBridgeService bridgeService) {
        this.bridgeService = Objects.requireNonNull(bridgeService, "bridgeService");
    }

    /**
     * Optional Lead integration hook for J3 save/player-scoped inventory awareness.
     */
    public void setInventoryAwarenessPort(InventoryAwarenessPort inventoryAwarenessPort) {
        this.inventoryAwarenessPort = inventoryAwarenessPort;
    }

    public InventoryAwarenessPort getInventoryAwarenessPort() {
        return inventoryAwarenessPort;
    }

    /**
     * Optional Lead integration hook for J3 local modpack knowledge indexing.
     * Immediately replays the latest captured {@link RuntimeKnowledgeCapture} if available.
     */
    public void setModpackKnowledgePort(ModpackKnowledgePort modpackKnowledgePort) {
        this.modpackKnowledgePort = modpackKnowledgePort;
        RuntimeKnowledgeCapture latest = this.latestKnowledgeCapture;
        if (modpackKnowledgePort != null && latest != null && latest.complete()) {
            safeUpdateKnowledgePort(modpackKnowledgePort, latest);
        }
    }

    public ModpackKnowledgePort getModpackKnowledgePort() {
        return modpackKnowledgePort;
    }

    /**
     * Optional Lead integration hook for Team B bounded save/player-scoped exploration observations.
     */
    public void setExplorationObservationPort(ExplorationObservationPort explorationObservationPort) {
        this.explorationObservationPort = explorationObservationPort;
        this.explorationRecorder = explorationObservationPort == null
                ? null
                : new ExplorationObservationRecorder(explorationObservationPort, true);
    }

    public ExplorationObservationPort getExplorationObservationPort() {
        return explorationObservationPort;
    }

    public ExplorationObservationRecorder getExplorationRecorder() {
        return explorationRecorder;
    }

    public void setSharedMemoryPort(SharedMemoryPort sharedMemoryPort) {
        this.sharedMemoryPort = sharedMemoryPort;
    }

    public SharedMemoryPort getSharedMemoryPort() {
        return resolveSharedMemoryPort();
    }

    public void setPlanningMemoryPort(PlanningMemoryPort planningMemoryPort) {
        this.planningMemoryPort = planningMemoryPort;
    }

    public PlanningMemoryPort getPlanningMemoryPort() {
        return resolvePlanningMemoryPort();
    }

    public void setTurnTracePort(TurnTracePort turnTracePort) {
        this.turnTracePort = turnTracePort;
    }

    public TurnTracePort getTurnTracePort() {
        return resolveTurnTracePort();
    }

    public void setMemoryExportDir(Path memoryExportDir) {
        this.memoryExportDir = memoryExportDir;
    }

    public Path getMemoryExportDir() {
        return resolveMemoryExportDir();
    }

    /**
     * Optional listener notified on server start, datapack reload/tag update, and server stop.
     * Immediately receives the latest capture if already populated.
     */
    public void setKnowledgeCaptureListener(Consumer<RuntimeKnowledgeCapture> listener) {
        this.knowledgeCaptureListener = listener;
        RuntimeKnowledgeCapture latest = this.latestKnowledgeCapture;
        if (listener != null && latest != null) {
            safeNotifyKnowledgeListener(listener, latest);
        }
    }

    public long getKnowledgeGeneration() {
        return knowledgeGeneration.get();
    }

    public Optional<RuntimeKnowledgeCapture> getLatestKnowledgeCapture() {
        return Optional.ofNullable(latestKnowledgeCapture);
    }

    /**
     * Triggers an on-demand server-thread registry & recipe recapture (never invoked per-tick).
     *
     * <p>The returned future completes incrementally across subsequent server ticks via
     * {@code ServerTickEvent.Post} whenever capture work exceeds a single tick slice. Callers
     * must <strong>not</strong> synchronously block on it (e.g. {@code .get()} or {@code .join()})
     * from the server thread, as doing so would starve the tick loop and deadlock completion.
     */
    public CompletableFuture<RuntimeKnowledgeCapture> recaptureKnowledgeAsync() {
        MinecraftServer server = activeServer;
        if (server == null) {
            long gen = knowledgeGeneration.get();
            return CompletableFuture.completedFuture(
                    RuntimeKnowledgeCapture.empty(gen, "server_unavailable"));
        }
        try {
            if (server.isSameThread()) {
                return startIncrementalCaptureSession(server, "manual_recapture", true);
            }
            return server.submit(() -> startIncrementalCaptureSession(server, "manual_recapture", true))
                    .thenCompose(java.util.function.Function.identity());
        } catch (Exception ex) {
            long gen = knowledgeGeneration.get();
            return CompletableFuture.completedFuture(
                    RuntimeKnowledgeCapture.empty(gen, "server_unavailable"));
        }
    }

    public void register(IEventBus gameEventBus) {
        gameEventBus.addListener(this::onServerStarted);
        gameEventBus.addListener(this::onServerStopping);
        gameEventBus.addListener(this::onDatapackSync);
        gameEventBus.addListener(this::onTagsUpdated);
        gameEventBus.addListener(this::onPlayerLoggedIn);
        gameEventBus.addListener(this::onPlayerLoggedOut);
        gameEventBus.addListener(this::onPlayerChangedDimension);
        gameEventBus.addListener(this::onPlayerRespawn);
        gameEventBus.addListener(this::onItemPickupPost);
        gameEventBus.addListener(EventPriority.LOWEST, this::onLivingDeath);
        gameEventBus.addListener(this::onContainerOpen);
        gameEventBus.addListener(this::onContainerClose);
        gameEventBus.addListener(EventPriority.LOWEST, this::onBlockBreak);
        gameEventBus.addListener(EventPriority.LOW, this::onRightClickBlock);
        gameEventBus.addListener(EventPriority.LOW, this::onEntityInteract);
        gameEventBus.addListener(this::onServerTickPost);
        gameEventBus.addListener(this::onRegisterCommands);
        gameEventBus.addListener(EventPriority.LOWEST, this::onLivingDamagePre);
        gameEventBus.addListener(EventPriority.LOW, this::onLivingChangeTarget);
    }

    private void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        this.activeServer = server;
        this.bridgeService.setGameBridge(new LiveGameThreadBridge());
        startIncrementalCaptureSession(server, "ServerStartedEvent", true);
        LOGGER.info("Aria server game bridge attached (knowledgeGen={})", knowledgeGeneration.get());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        InventoryAwarenessPort invPort = this.inventoryAwarenessPort;
        if (invPort != null) {
            for (SessionContext session : playerSessions.values()) {
                try {
                    invPort.onSessionEnded(session);
                } catch (Throwable ex) {
                    LOGGER.debug("InventoryAwarenessPort onSessionEnded failed on stop: {}", ex.getMessage());
                }
            }
        }

        long stopGen = knowledgeGeneration.incrementAndGet();
        cancelActiveCaptureSession("server_stopping");
        this.activeCaptureGeneration = stopGen;
        RuntimeKnowledgeCapture emptyStop = RuntimeKnowledgeCapture.empty(stopGen, "server_stopping");
        this.latestKnowledgeCapture = emptyStop;
        this.lastCapturedRecipeManager = null;
        this.lastCapturedTick = -1;
        this.lastCaptureCause = "ServerStoppingEvent";

        ModpackKnowledgePort knowledgePort = this.modpackKnowledgePort;
        if (knowledgePort != null) {
            try {
                knowledgePort.invalidate("server_stopping");
            } catch (Throwable ex) {
                LOGGER.debug("ModpackKnowledgePort invalidate failed on stop: {}", ex.getMessage());
            }
        }
        Consumer<RuntimeKnowledgeCapture> listener = this.knowledgeCaptureListener;
        if (listener != null) {
            safeNotifyKnowledgeListener(listener, emptyStop);
        }

        this.bridgeService.onSessionEnded();
        this.bridgeService.setGameBridge(GameThreadBridge.NO_OP);
        this.playerSessions.clear();
        this.recentChangesByPlayer.clear();
        this.observedContainersByPlayer.clear();
        this.observedContainerIdentitiesByPlayer.clear();
        this.observedTradesByPlayer.clear();
        this.pendingWitnessedDeaths.clear();
        this.lastCompanionPresentByPlayer.clear();
        this.lastDimensionChangeMsByPlayer.clear();
        this.busyInCombatByPlayer.clear();
        this.ambientTracker.clearAll();
        this.activeServer = null;
        this.tickCounter = 0;
    }

    private void onDatapackSync(OnDatapackSyncEvent event) {
        MinecraftServer server = this.activeServer;
        if (server == null || !server.isSameThread()) {
            return;
        }
        // Per-player login sync (event.getPlayer() != null) is NOT a datapack reload;
        // only lazily initialize if we have no capture yet.
        if (event.getPlayer() != null) {
            if (this.latestKnowledgeCapture == null && this.activeCaptureSession == null) {
                startIncrementalCaptureSession(server, "OnDatapackSyncEvent.initial", true);
            }
            return;
        }
        // Full datapack reload (getPlayer() == null): avoid duplicate rebuild if TagsUpdatedEvent
        // already captured the exact same RecipeManager instance on this server tick.
        if (server.getRecipeManager() == this.lastCapturedRecipeManager
                && server.getTickCount() == this.lastCapturedTick
                && "TagsUpdatedEvent".equals(this.lastCaptureCause)) {
            return;
        }
        captureAndDispatchKnowledge(server, "OnDatapackSyncEvent.reload");
    }

    private void onTagsUpdated(TagsUpdatedEvent event) {
        if (event.getUpdateCause() != TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
            return;
        }
        handleServerTagsReload();
    }

    void handleServerTagsReload() {
        MinecraftServer server = this.activeServer;
        if (server != null && server.isSameThread()) {
            captureAndDispatchKnowledge(server, "TagsUpdatedEvent");
        } else if (server == null) {
            long gen = knowledgeGeneration.incrementAndGet();
            ModpackKnowledgePort port = this.modpackKnowledgePort;
            if (port != null) {
                try {
                    port.invalidate("tags_updated_before_server_start");
                } catch (Throwable ignored) {
                    // Safe fallback.
                }
            }
            Consumer<RuntimeKnowledgeCapture> listener = this.knowledgeCaptureListener;
            if (listener != null) {
                safeNotifyKnowledgeListener(
                        listener, RuntimeKnowledgeCapture.empty(gen, "tags_updated_before_server_start"));
            }
        }
    }

    private RuntimeKnowledgeCapture captureAndDispatchKnowledge(MinecraftServer server, String cause) {
        cancelActiveCaptureSession("superseded_by_" + cause);
        long nextGen = knowledgeGeneration.incrementAndGet();
        this.activeCaptureGeneration = nextGen;
        markKnowledgeReloadPending(nextGen);
        RuntimeKnowledgeCapture capture;
        try {
            capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, nextGen);
        } catch (Throwable ex) {
            LOGGER.warn("Runtime registry/recipe capture failed ({}): {}", cause, ex.getMessage());
            capture = RuntimeKnowledgeCapture.empty(nextGen, "runtime_capture_failed:" + ex.getClass().getSimpleName());
        }
        this.latestKnowledgeCapture = capture;
        this.lastCapturedRecipeManager = server.getRecipeManager();
        this.lastCapturedTick = server.getTickCount();
        this.lastCaptureCause = cause;
        dispatchKnowledgeCapture(capture);
        return capture;
    }

    private void cancelActiveCaptureSession(String cancelReason) {
        com.aria.companion.game.RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession prev =
                this.activeCaptureSession;
        this.activeCaptureSession = null;
        CompletableFuture<RuntimeKnowledgeCapture> prevFuture = this.activeCaptureFuture;
        this.activeCaptureFuture = null;
        this.activeCaptureCause = "";
        this.activeCaptureRecipeManager = null;
        if (prev != null) {
            prev.cancel();
        }
        if (prevFuture != null && !prevFuture.isDone()) {
            long gen = prev != null ? prev.generation() : this.activeCaptureGeneration;
            prevFuture.complete(RuntimeKnowledgeCapture.empty(gen, cancelReason));
        }
    }

    private CompletableFuture<RuntimeKnowledgeCapture> startIncrementalCaptureSession(
            MinecraftServer server, String cause, boolean advanceInitialSlice) {
        cancelActiveCaptureSession("superseded_by_" + cause);
        long nextGen = knowledgeGeneration.incrementAndGet();
        this.activeCaptureGeneration = nextGen;
        markKnowledgeReloadPending(nextGen);
        CompletableFuture<RuntimeKnowledgeCapture> future = new CompletableFuture<>();
        com.aria.companion.game.RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession session;
        try {
            session = com.aria.companion.game.RuntimeRegistryAndRecipeCapture.startIncrementalCapture(server, nextGen);
        } catch (Throwable ex) {
            LOGGER.warn("Failed to start incremental registry/recipe capture ({}): {}", cause, ex.getMessage());
            RuntimeKnowledgeCapture empty = RuntimeKnowledgeCapture.empty(
                    nextGen, "runtime_capture_failed:" + ex.getClass().getSimpleName());
            this.latestKnowledgeCapture = empty;
            this.lastCapturedRecipeManager = server.getRecipeManager();
            this.lastCapturedTick = server.getTickCount();
            this.lastCaptureCause = cause;
            dispatchKnowledgeCapture(empty);
            future.complete(empty);
            return future;
        }
        this.activeCaptureCause = cause;
        this.activeCaptureRecipeManager = server.getRecipeManager();
        this.activeCaptureFuture = future;
        this.activeCaptureSession = session;
        if (advanceInitialSlice) {
            advanceActiveCaptureSlice(server);
        }
        return future;
    }

    private void advanceActiveCaptureSlice(MinecraftServer server) {
        com.aria.companion.game.RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession session =
                this.activeCaptureSession;
        if (session == null) {
            return;
        }
        if (server == null || !server.isRunning()) {
            cancelActiveCaptureSession("server_stopped");
            return;
        }
        long expectedGen = session.generation();
        if (expectedGen != this.activeCaptureGeneration) {
            session.cancel();
            return;
        }
        try {
            com.aria.companion.game.RuntimeRegistryAndRecipeCapture.SliceResult slice = session.step(
                    com.aria.companion.game.RuntimeRegistryAndRecipeCapture.DEFAULT_TICK_SLICE_BUDGET_NANOS,
                    com.aria.companion.game.RuntimeRegistryAndRecipeCapture.DEFAULT_MAX_WORK_UNITS_PER_SLICE);
            if (expectedGen != this.activeCaptureGeneration) {
                session.cancel();
                return;
            }
            if (slice.done()) {
                this.activeCaptureSession = null;
                CompletableFuture<RuntimeKnowledgeCapture> future = this.activeCaptureFuture;
                this.activeCaptureFuture = null;
                String cause = this.activeCaptureCause;
                RecipeManager capturedMgr = this.activeCaptureRecipeManager;
                this.activeCaptureCause = "";
                this.activeCaptureRecipeManager = null;
                RuntimeKnowledgeCapture capture = slice.capture();
                if (capture == null) {
                    capture = RuntimeKnowledgeCapture.empty(expectedGen, "incremental_capture_cancelled");
                }
                this.latestKnowledgeCapture = capture;
                this.lastCapturedRecipeManager = capturedMgr != null ? capturedMgr : server.getRecipeManager();
                this.lastCapturedTick = server.getTickCount();
                this.lastCaptureCause = cause;
                dispatchKnowledgeCapture(capture);
                if (future != null) {
                    future.complete(capture);
                }
            }
        } catch (Throwable ex) {
            LOGGER.warn("Incremental registry/recipe capture failed: {}", ex.getMessage());
            this.activeCaptureSession = null;
            CompletableFuture<RuntimeKnowledgeCapture> future = this.activeCaptureFuture;
            this.activeCaptureFuture = null;
            String cause = this.activeCaptureCause;
            this.activeCaptureCause = "";
            this.activeCaptureRecipeManager = null;
            RuntimeKnowledgeCapture failed = RuntimeKnowledgeCapture.empty(
                    expectedGen, "runtime_capture_failed:" + ex.getClass().getSimpleName());
            if (expectedGen == this.activeCaptureGeneration) {
                this.latestKnowledgeCapture = failed;
                this.lastCapturedRecipeManager = server.getRecipeManager();
                this.lastCapturedTick = server.getTickCount();
                this.lastCaptureCause = cause;
                dispatchKnowledgeCapture(failed);
            }
            if (future != null) {
                future.complete(failed);
            }
        }
    }

    void dispatchKnowledgeCapture(RuntimeKnowledgeCapture capture) {
        if (capture == null) {
            return;
        }
        ModpackKnowledgePort knowledgePort = this.modpackKnowledgePort;
        if (knowledgePort != null) {
            safeUpdateKnowledgePort(knowledgePort, capture);
        }
        Consumer<RuntimeKnowledgeCapture> listener = this.knowledgeCaptureListener;
        if (listener != null) {
            safeNotifyKnowledgeListener(listener, capture);
        }
    }

    private void markKnowledgeReloadPending(long nextGeneration) {
        ModpackKnowledgePort knowledgePort = this.modpackKnowledgePort;
        if (knowledgePort != null) {
            try {
                knowledgePort.markReloadPending(nextGeneration);
            } catch (Throwable ex) {
                LOGGER.warn("ModpackKnowledgePort.markReloadPending failed: {}", ex.getMessage());
            }
        }
    }

    private static void safeUpdateKnowledgePort(ModpackKnowledgePort port, RuntimeKnowledgeCapture capture) {
        try {
            port.updateFromCapture(capture);
        } catch (Throwable ex) {
            LOGGER.warn("ModpackKnowledgePort.updateFromCapture failed: {}", ex.getMessage());
        }
    }

    private static void safeNotifyKnowledgeListener(
            Consumer<RuntimeKnowledgeCapture> listener, RuntimeKnowledgeCapture capture) {
        try {
            listener.accept(capture);
        } catch (Throwable ex) {
            LOGGER.warn("KnowledgeCaptureListener threw: {}", ex.getMessage());
        }
    }

    private void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        this.activeServer = server;
        AriaWorldData worldData = AriaWorldData.get(server);
        ActiveCompanionRegistry.put(
                worldData.getSaveId(), player.getUUID(), worldData.getActiveCharacter(player.getUUID()));
        SessionContext session = new SessionContext(
                "sess-" + UUID.randomUUID(),
                worldData.getSaveId(),
                player.getUUID().toString());
        playerSessions.put(player.getUUID(), session);
        recentChangesByPlayer.remove(player.getUUID());
        observedContainersByPlayer.remove(player.getUUID());
        observedContainerIdentitiesByPlayer.remove(player.getUUID());
        observedTradesByPlayer.remove(player.getUUID());
        lastDimensionChangeMsByPlayer.remove(player.getUUID());
        busyInCombatByPlayer.remove(player.getUUID());
        pendingWitnessedDeaths.remove(player.getUUID());
        lastCompanionPresentByPlayer.remove(player.getUUID());
        ambientTracker.recordLoginBaseline(player);
        bridgeService.onSessionStarted(session);
        ExplorationObservationRecorder expRecorder = this.explorationRecorder;
        if (expRecorder != null) {
            try {
                expRecorder.onPlayerLoggedIn(player, session);
            } catch (Throwable ex) {
                LOGGER.debug("Exploration login capture skipped: {}", ex.getMessage());
            }
        }

        // Ensure companion exists once on first join and deduplicate if any extra copies exist.
        Optional<AriaCompanionEntity> existing =
                AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID());
        if (existing.isPresent()) {
            existing.get().setCompanionMode(worldData.getCompanionMode(player.getUUID()));
        } else if (worldData.getCompanionUuid(player.getUUID()).isEmpty()) {
            try {
                String characterName = worldData.getActiveCharacter(player.getUUID()).displayName();
                AriaCompanionEntity.SummonResult result = AriaCompanionEntity.summonOrRecall(player);
                if (result.safeSpotFound()) {
                    player.sendSystemMessage(Component.translatableWithFallback(
                            "message.aria.first_join_hint",
                            "%s 已在附近。右键对话，Shift+右键打开装备，按 V 指物快问，按 G 呼唤；可在设置或用 /aria character 切换旅伴。",
                            characterName));
                } else {
                    LOGGER.info(
                            "Initial Aria summon deferred: no safe landing spot near player {}",
                            player.getGameProfile().getName());
                    player.sendSystemMessage(Component.translatableWithFallback(
                            "message.aria.first_join_no_safe_spot",
                            "周围暂时没有安全落脚点，%s 尚未出现；请移到开阔平地后按 G 或输入 /aria summon 呼唤。",
                            characterName));
                }
            } catch (Exception ex) {
                LOGGER.warn("Initial safe Aria summon skipped: {}", ex.getMessage());
            }
        }
    }

    private void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext removed = playerSessions.remove(player.getUUID());
        ActiveCompanionRegistry.clear(removed == null ? null : removed.saveId(), player.getUUID());
        recentChangesByPlayer.remove(player.getUUID());
        observedContainersByPlayer.remove(player.getUUID());
        observedContainerIdentitiesByPlayer.remove(player.getUUID());
        observedTradesByPlayer.remove(player.getUUID());
        lastDimensionChangeMsByPlayer.remove(player.getUUID());
        busyInCombatByPlayer.remove(player.getUUID());
        pendingWitnessedDeaths.remove(player.getUUID());
        lastCompanionPresentByPlayer.remove(player.getUUID());
        ambientTracker.onPlayerLoggedOut(player.getUUID());
        MinecraftServer server = player.serverLevel() != null ? player.serverLevel().getServer() : this.activeServer;
        if (server != null) {
            AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                    .ifPresent(companion -> companion.clearDialogueStateOnSwitchOrDisconnect(true));
        }
        if (removed != null) {
            InventoryAwarenessPort invPort = this.inventoryAwarenessPort;
            if (invPort != null) {
                try {
                    invPort.onSessionEnded(removed);
                } catch (Throwable ex) {
                    LOGGER.debug("InventoryAwarenessPort onSessionEnded failed on logout: {}", ex.getMessage());
                }
            }
            if (bridgeService.getActiveSession().map(removed::equals).orElse(false)) {
                bridgeService.onSessionEnded();
            }
        }
        ExplorationObservationRecorder expRecorder = this.explorationRecorder;
        if (expRecorder != null) {
            try {
                expRecorder.onPlayerLoggedOut(player.getUUID());
            } catch (Throwable ignored) {
                // Safe cleanup.
            }
        }
        if (server != null) {
            AriaCompanionEntity.clearFakeOwnerBinding(server, player.getUUID());
        }
    }

    private void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session != null) {
            String fromDim = event.getFrom().location().toString();
            String toDim = event.getTo().location().toString();
            long now = System.currentTimeMillis();

            if (!bridgeService.isNativeJavaMode()) {
                AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
                evt.eventType = "dimension_change";
                evt.dedupKey = "dim:" + fromDim + "->" + toDim + ":" + (now / 5_000L);
                evt.summary = "Changed dimension from " + fromDim + " to " + toDim;
                evt.importance = "medium";
                evt.untrusted = false;
                evt.payload.put("from_dimension", fromDim);
                evt.payload.put("to_dimension", toDim);
                bridgeService.enqueueEvent(evt);
            }
            recordRecentChange(player.getUUID(), "entered " + toDim);
            ExplorationObservationRecorder expRecorder = this.explorationRecorder;
            if (expRecorder != null) {
                try {
                    expRecorder.recordCurrentPlayerArea(player, session);
                } catch (Throwable ex) {
                    LOGGER.debug("Exploration dimension capture skipped: {}", ex.getMessage());
                }
            }
        }

        MinecraftServer server = player.serverLevel().getServer();
        lastDimensionChangeMsByPlayer.put(player.getUUID(), System.currentTimeMillis());
        busyInCombatByPlayer.put(player.getUUID(), false);
        ambientTracker.clearCombatState(player.getUUID());
        ambientTracker.recordLoginBaselineStructures(player);
        if (server == null) {
            return;
        }
        AriaWorldData worldData = AriaWorldData.get(server);
        if (worldData.getCompanionMode(player.getUUID()) == AriaCompanionMode.FOLLOW) {
            AriaCompanionEntity.SummonResult result = AriaCompanionEntity.relocateSurvivingCompanion(player);
            if (result.companion() != null && !result.safeSpotFound()) {
                player.sendSystemMessage(Component.translatable(
                        "message.aria.no_safe_landing",
                        worldData.getActiveCharacter(player.getUUID()).displayName()));
            }
        }
        AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                .ifPresent(companion -> companion.clearDialogueStateOnSwitchOrDisconnect(false));
        SessionContext dimSession = session != null ? session : resolvePlayerSession(player);
        if (dimSession != null) {
            CompanionPresencePolicy.PresenceCheckResult presence = CompanionPresencePolicy.evaluate(player, server);
            lastCompanionPresentByPlayer.put(player.getUUID(), presence.present());
            if (presence.status() == CompanionPresencePolicy.PresenceStatus.WRONG_DIMENSION) {
                recordDepartureIfAbsentForPlayer(player, dimSession, presence.activeCharacter().id());
            }
        }
        maybeDispatchLocationAmbient(player, server);
    }

    private void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        lastDimensionChangeMsByPlayer.put(player.getUUID(), System.currentTimeMillis());
        busyInCombatByPlayer.put(player.getUUID(), false);
        ambientTracker.clearCombatState(player.getUUID());
        ambientTracker.recordLoginBaselineStructures(player);
        if (event.isEndConquered()) {
            pendingWitnessedDeaths.remove(player.getUUID());
        } else {
            consumePendingWitnessedDeathOnRespawn(player, server);
        }
        if (server == null) {
            return;
        }
        AriaWorldData worldData = AriaWorldData.get(server);
        if (worldData.getCompanionMode(player.getUUID()) == AriaCompanionMode.FOLLOW) {
            AriaCompanionEntity.SummonResult result = AriaCompanionEntity.relocateSurvivingCompanion(player);
            if (result.companion() != null && !result.safeSpotFound()) {
                player.sendSystemMessage(Component.translatable(
                        "message.aria.no_safe_landing",
                        worldData.getActiveCharacter(player.getUUID()).displayName()));
            }
        }
        AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                .ifPresent(companion -> companion.clearDialogueStateOnSwitchOrDisconnect(false));
        maybeDispatchLocationAmbient(player, server);
    }

    private void onItemPickupPost(ItemEntityPickupEvent.Post event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        ItemStack original = event.getOriginalStack();
        if (original.isEmpty()) {
            return;
        }
        ItemStack remaining = event.getCurrentStack();
        int pickedCount = Math.max(1, original.getCount() - (remaining.isEmpty() ? 0 : remaining.getCount()));
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(original.getItem());
        String itemId = itemKey == null ? "unknown:item" : itemKey.toString();
        long now = System.currentTimeMillis();

        if (!bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "pickup";
            evt.dedupKey = "pickup:" + itemId + ":" + (now / 10_000L);
            evt.summary = "Picked up " + itemId + " x" + pickedCount;
            evt.importance = classifyPickupImportance(itemId);
            evt.untrusted = true;
            evt.payload.put("item_id", itemId);
            evt.payload.put("display_name", SnapshotCapture.truncate(original.getHoverName().getString(), 120));
            evt.payload.put("count", pickedCount);
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "picked up " + itemId + " x" + pickedCount);
        ExplorationObservationRecorder expRecorder = this.explorationRecorder;
        if (expRecorder != null) {
            try {
                expRecorder.recordItemPickup(player, session, original);
            } catch (Throwable ex) {
                LOGGER.debug("Exploration pickup capture skipped: {}", ex.getMessage());
            }
        }
    }

    private void onLivingDeath(LivingDeathEvent event) {
        if (event == null) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            maybeDispatchCombatAftermathOnKill(event);
            return;
        }
        if (!event.isCanceled()) {
            recordPendingWitnessedDeath(player);
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        DamageSource source = event.getSource();
        long now = System.currentTimeMillis();

        String msgId = source == null ? "unknown" : source.getMsgId();
        String localizedCause = source == null
                ? "unknown"
                : SnapshotCapture.truncate(source.getLocalizedDeathMessage(player).getString(), 240);
        String attackerType = "";
        if (source != null && source.getEntity() != null) {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(source.getEntity().getType());
            if (key != null) {
                attackerType = key.toString();
            }
        }
        String directEntityType = "";
        if (source != null && source.getDirectEntity() != null) {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(source.getDirectEntity().getType());
            if (key != null) {
                directEntityType = key.toString();
            }
        }

        if (!bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "death";
            evt.dedupKey = "death:" + player.getUUID() + ":" + (now / 2_000L);
            evt.summary = "Player died (" + msgId + "): " + localizedCause;
            evt.importance = "high";
            evt.untrusted = true;
            evt.payload.put("damage_msg_id", msgId);
            evt.payload.put("death_message", localizedCause);
            if (!attackerType.isEmpty()) {
                evt.payload.put("attacker_entity_type", attackerType);
            }
            if (!directEntityType.isEmpty()) {
                evt.payload.put("direct_entity_type", directEntityType);
            }
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "died from " + msgId);
        ExplorationObservationRecorder expRecorder = this.explorationRecorder;
        if (expRecorder != null && source != null && source.getEntity() != null) {
            try {
                expRecorder.recordEntityEncounter(player, session, source.getEntity());
            } catch (Throwable ex) {
                LOGGER.debug("Exploration entity encounter skipped: {}", ex.getMessage());
            }
        }
    }

    private void onContainerOpen(PlayerContainerEvent.Open event) {
        captureObservedMenu(event.getEntity(), event.getContainer(), false);
    }

    private void onContainerClose(PlayerContainerEvent.Close event) {
        captureObservedMenu(event.getEntity(), event.getContainer(), true);
    }

    private void onBlockBreak(BlockEvent.BreakEvent event) {
        if (event == null || event.isCanceled()) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        BlockPos pos = event.getPos();
        if (pos == null) {
            return;
        }
        String dim = level.dimension() == null ? "minecraft:overworld" : level.dimension().location().toString();
        UUID breakerUuid = event.getPlayer() != null ? event.getPlayer().getUUID() : null;
        String fallbackSaveId = null;
        if (breakerUuid != null && playerSessions.get(breakerUuid) == null && level.getServer() != null) {
            try {
                fallbackSaveId = AriaWorldData.get(level.getServer()).getSaveId();
            } catch (Throwable ignored) {
                fallbackSaveId = null;
            }
        }
        handleBlockBreakInvalidation(dim, pos.getX(), pos.getY(), pos.getZ(), breakerUuid, fallbackSaveId);
        if (event.getPlayer() instanceof ServerPlayer breakerPlayer) {
            maybeDispatchBlockAmbient(breakerPlayer, level, pos);
        }
    }

    private void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event == null || event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide()) {
            return;
        }
        BlockPos pos = event.getPos();
        if (pos == null) {
            return;
        }
        maybeDispatchBlockAmbient(player, player.serverLevel(), pos);
    }

    private void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event == null || event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide()) {
            return;
        }
        Entity target = event.getTarget();
        if (!(target instanceof LivingEntity) || TargetEntityExclusion.isExcludedEntity(target)) {
            return;
        }
        maybeDispatchEntityAmbient(player, target);
    }

    void handleBlockBreakInvalidation(
            String dimension,
            int x,
            int y,
            int z,
            UUID breakerUuidOrNull,
            String fallbackSaveIdOrNull) {
        String normDim = dimension == null ? "minecraft:overworld" : dimension.trim().toLowerCase(Locale.ROOT);
        String singleKey = normDim + ":" + x + "," + y + "," + z;

        for (Map.Entry<UUID, Map<String, AriaProtocolModels.ObservedContainer>> entry :
                observedContainersByPlayer.entrySet()) {
            UUID playerUuid = entry.getKey();
            Map<String, AriaProtocolModels.ObservedContainer> cache = entry.getValue();
            Map<String, ContainerIdentity> idCache = observedContainerIdentitiesByPlayer.get(playerUuid);
            synchronized (cache) {
                cache.remove(singleKey);
                if (idCache != null) {
                    idCache.remove(singleKey);
                    List<String> matchingKeys = new ArrayList<>();
                    for (Map.Entry<String, ContainerIdentity> idEntry : idCache.entrySet()) {
                        if (idEntry.getValue().occupiesBlock(normDim, x, y, z)) {
                            matchingKeys.add(idEntry.getKey());
                        }
                    }
                    for (String k : matchingKeys) {
                        cache.remove(k);
                        idCache.remove(k);
                    }
                }
            }
        }

        InventoryAwarenessPort invPort = this.inventoryAwarenessPort;
        if (invPort != null) {
            Map<String, SessionContext> dedupTargets = new LinkedHashMap<>();
            for (SessionContext s : playerSessions.values()) {
                if (s != null) {
                    dedupTargets.putIfAbsent(s.saveId() + "|" + s.playerUuid(), s);
                }
            }
            bridgeService.getActiveSession().ifPresent(s ->
                    dedupTargets.putIfAbsent(s.saveId() + "|" + s.playerUuid(), s));
            if (breakerUuidOrNull != null && fallbackSaveIdOrNull != null && !fallbackSaveIdOrNull.isBlank()) {
                String fallbackKey = fallbackSaveIdOrNull.trim() + "|" + breakerUuidOrNull;
                dedupTargets.putIfAbsent(
                        fallbackKey,
                        new SessionContext(
                                "sess-break-" + breakerUuidOrNull,
                                fallbackSaveIdOrNull.trim(),
                                breakerUuidOrNull.toString()));
            }
            for (SessionContext session : dedupTargets.values()) {
                try {
                    invPort.invalidateContainerAt(
                            session.saveId(),
                            session.playerUuid(),
                            normDim,
                            x,
                            y,
                            z,
                            "container_destroyed");
                } catch (Throwable ex) {
                    LOGGER.debug("InventoryAwarenessPort invalidateContainerAt failed: {}", ex.getMessage());
                }
            }
        }
    }

    private void captureObservedMenu(Entity entity, AbstractContainerMenu menu, boolean closing) {
        if (!(entity instanceof ServerPlayer player) || menu == null || menu == player.inventoryMenu) {
            return;
        }
        long now = System.currentTimeMillis();

        if (menu instanceof MerchantMenu merchantMenu) {
            List<AriaProtocolModels.ObservedTrade> trades = new ArrayList<>();
            for (MerchantOffer offer : merchantMenu.getOffers()) {
                if (trades.size() >= MAX_OBSERVED_TRADES) {
                    break;
                }
                AriaProtocolModels.ItemStackSummary out = SnapshotCapture.summarizeItemStack(offer.getResult());
                if (out == null) {
                    continue;
                }
                List<AriaProtocolModels.ItemStackSummary> inputs = new ArrayList<>(2);
                AriaProtocolModels.ItemStackSummary costA = SnapshotCapture.summarizeItemStack(offer.getCostA());
                if (costA != null) {
                    inputs.add(costA);
                }
                AriaProtocolModels.ItemStackSummary costB = SnapshotCapture.summarizeItemStack(offer.getCostB());
                if (costB != null) {
                    inputs.add(costB);
                }
                if (inputs.isEmpty()) {
                    continue;
                }
                AriaProtocolModels.ObservedTrade trade = new AriaProtocolModels.ObservedTrade();
                trade.tradeId = "trade-" + trades.size() + "-" + out.itemId;
                trade.villagerProfession = "villager";
                trade.locationLabel = player.serverLevel().dimension().location().toString();
                trade.inputs = inputs;
                trade.output = out;
                trade.uses = Math.max(0, offer.getUses());
                trade.maxUses = Math.max(0, offer.getMaxUses());
                trade.observedAtMs = now;
                trade.provenance = "observed_trade";
                trades.add(trade);
            }
            if (!trades.isEmpty()) {
                observedTradesByPlayer.put(player.getUUID(), trades);
            }
            return;
        }

        SessionContext session = resolveSessionForPlayer(player);
        ObservedContainerRecord record = SnapshotCapture.captureOpenContainerOnServerThread(
                player, session, menu, now, closing);
        if (record == null) {
            return;
        }

        InventoryAwarenessPort invPort = this.inventoryAwarenessPort;
        if (invPort != null) {
            try {
                invPort.recordContainerObservation(session, record);
                if (record.status() == EvidenceStatus.UNKNOWN
                        && record.unknownReason().startsWith("unsupported_storage_network")) {
                    invPort.recordUnsupportedStorage(
                            session.saveId(),
                            session.playerUuid(),
                            record.identity(),
                            record.identity().containerType(),
                            record.unknownReason());
                }
            } catch (Throwable ex) {
                LOGGER.debug("InventoryAwarenessPort container dispatch failed: {}", ex.getMessage());
            }
        }

        Map<String, AriaProtocolModels.ObservedContainer> cache = observedContainersByPlayer.computeIfAbsent(
                player.getUUID(), ignored -> new LinkedHashMap<>());
        Map<String, ContainerIdentity> idCache = observedContainerIdentitiesByPlayer.computeIfAbsent(
                player.getUUID(), ignored -> new LinkedHashMap<>());

        String canonicalKey = record.identity().canonicalKey();
        synchronized (cache) {
            // Never leak restricted/unknown container contents into legacy ObservedContainer snapshots.
            if (record.status() == EvidenceStatus.UNKNOWN) {
                cache.remove(canonicalKey);
                idCache.remove(canonicalKey);
                return;
            }
            // Supersede any overlapping single-chest entry when a double chest is observed.
            if (record.identity().doubleContainer()
                    && record.identity().secondaryX() != null
                    && record.identity().secondaryY() != null
                    && record.identity().secondaryZ() != null) {
                String singleA = record.identity().dimension() + ":" + record.identity().x() + ","
                        + record.identity().y() + "," + record.identity().z();
                String singleB = record.identity().secondaryDimension() + ":" + record.identity().secondaryX()
                        + "," + record.identity().secondaryY() + "," + record.identity().secondaryZ();
                cache.remove(singleA);
                cache.remove(singleB);
                idCache.remove(singleA);
                idCache.remove(singleB);
            }

            AriaProtocolModels.ObservedContainer observed = toLegacyObservedContainer(record);
            cache.remove(canonicalKey);
            idCache.remove(canonicalKey);
            while (cache.size() >= MAX_OBSERVED_CONTAINERS) {
                String oldestKey = cache.keySet().iterator().next();
                cache.remove(oldestKey);
                idCache.remove(oldestKey);
            }
            cache.put(canonicalKey, observed);
            idCache.put(canonicalKey, record.identity());
        }
    }

    private SessionContext resolveSessionForPlayer(ServerPlayer player) {
        SessionContext session = playerSessions.get(player.getUUID());
        if (session != null) {
            return session;
        }
        Optional<SessionContext> active = bridgeService.getActiveSession();
        String playerUuidStr = player.getUUID().toString();
        if (active.isPresent() && playerUuidStr.equals(active.get().playerUuid())) {
            return active.get();
        }
        String saveId = "save-unknown";
        try {
            MinecraftServer server = player.serverLevel().getServer();
            if (server != null) {
                saveId = AriaWorldData.get(server).getSaveId();
            }
        } catch (Throwable ignored) {
            // Fallback safely if server data storage is unavailable.
        }
        return new SessionContext("sess-" + playerUuidStr, saveId, playerUuidStr);
    }

    private static AriaProtocolModels.ObservedContainer toLegacyObservedContainer(ObservedContainerRecord record) {
        ContainerIdentity id = record.identity();
        AriaProtocolModels.ObservedContainer observed = new AriaProtocolModels.ObservedContainer();
        observed.containerId = SnapshotCapture.truncate(id.canonicalKey(), 128);
        observed.label = SnapshotCapture.truncate(
                id.label().isBlank() ? id.containerType() : id.label(), 200);
        observed.dimension = id.dimension();
        observed.position = new AriaProtocolModels.Position3D(id.x(), id.y(), id.z());
        observed.observedAtMs = record.observedAtMs() != null ? record.observedAtMs() : System.currentTimeMillis();
        observed.provenance = "observed_container";
        for (ItemStackData stack : record.stacks()) {
            if (observed.items.size() >= 128) {
                break;
            }
            AriaProtocolModels.ItemStackSummary sum = stack.toHeldItemSnapshot().toItemStackSummary();
            if (sum != null) {
                observed.items.add(sum);
            }
        }
        return observed;
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        if (this.activeCaptureSession != null) {
            advanceActiveCaptureSlice(this.activeServer);
        }
        ExplorationObservationRecorder expRecorder = this.explorationRecorder;
        boolean hasSharedMemory = resolveSharedMemoryPort() != SharedMemoryPort.NONE;
        MinecraftServer server = this.activeServer;
        if ((expRecorder != null || hasSharedMemory) && server != null && ++explorationTickCounter >= 20) {
            explorationTickCounter = 0;
            int tick = server.getTickCount();
            try {
                for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                    SessionContext sess = playerSessions.get(online.getUUID());
                    if (expRecorder != null && sess != null) {
                        expRecorder.maybeRecordPlayerAreaOnTick(online, sess, tick);
                    }
                    if (hasSharedMemory && sess != null) {
                        trackCompanionPresenceTransition(online, server, sess);
                    }
                    if (expRecorder != null) {
                        maybeDispatchTickAmbientAndCombatState(online, server);
                    }
                }
            } catch (Throwable ex) {
                LOGGER.debug("Exploration tick check skipped: {}", ex.getMessage());
            }
        }
        if (bridgeService.isNativeJavaMode()) {
            return;
        }
        if (++tickCounter >= EVENT_FLUSH_INTERVAL_TICKS) {
            tickCounter = 0;
            bridgeService.flushEventsAsync();
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        registerCommands(event.getDispatcher());
    }

    void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal("aria")
                        .then(Commands.literal("summon").executes(ctx -> executeSummon(ctx.getSource())))
                        .then(Commands.literal("follow").executes(ctx -> executeFollow(ctx.getSource())))
                        .then(Commands.literal("stay").executes(ctx -> executeStay(ctx.getSource())))
                        .then(Commands.literal("bookmark")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> executeBookmark(
                                                ctx.getSource(), StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("mute")
                                .executes(ctx -> executeMute(ctx.getSource(), null))
                                .then(Commands.literal("on").executes(ctx -> executeMute(ctx.getSource(), Boolean.TRUE)))
                                .then(Commands.literal("off").executes(ctx -> executeMute(ctx.getSource(), Boolean.FALSE))))
                        .then(Commands.literal("status").executes(ctx -> executeStatus(ctx.getSource())))
                        .then(Commands.literal("equipment").executes(ctx -> executeEquipment(ctx.getSource())))
                        .then(Commands.literal("memory")
                                .executes(ctx -> executeMemoryStatus(ctx.getSource()))
                                .then(Commands.literal("status")
                                        .executes(ctx -> executeMemoryStatus(ctx.getSource())))
                                .then(Commands.literal("export")
                                        .executes(ctx -> executeMemoryExport(ctx.getSource())))
                                .then(Commands.literal("reset")
                                        .executes(ctx -> executeMemoryResetPrompt(ctx.getSource()))
                                        .then(Commands.literal("confirm")
                                                .executes(ctx -> executeMemoryResetConfirm(ctx.getSource())))))
                        .then(Commands.literal("trace")
                                .executes(ctx -> executeTraceStatus(ctx.getSource()))
                                .then(Commands.literal("status")
                                        .executes(ctx -> executeTraceStatus(ctx.getSource())))
                                .then(Commands.literal("on")
                                        .executes(ctx -> executeTraceToggle(ctx.getSource(), true)))
                                .then(Commands.literal("off")
                                        .executes(ctx -> executeTraceToggle(ctx.getSource(), false)))
                                .then(Commands.literal("clear")
                                        .executes(ctx -> executeTraceClear(ctx.getSource())))
                                .then(Commands.literal("export")
                                        .executes(ctx -> executeTraceExport(ctx.getSource()))))
                        .then(Commands.literal("character")
                                .executes(ctx -> executeCharacterShow(ctx.getSource()))
                                .then(Commands.literal("aria")
                                        .executes(ctx -> executeCharacterSet(
                                                ctx.getSource(),
                                                com.aria.companion.protocol.PlanningCompanionId.ARIA)))
                                .then(Commands.literal("ember")
                                        .executes(ctx -> executeCharacterSet(
                                                ctx.getSource(),
                                                com.aria.companion.protocol.PlanningCompanionId.EMBER)))
                                .then(Commands.literal("lyra")
                                        .executes(ctx -> executeCharacterSet(
                                                ctx.getSource(),
                                                com.aria.companion.protocol.PlanningCompanionId.LYRA)))));
    }

    private int executeSummon(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        String characterName = AriaWorldData.get(server).getActiveCharacter(player.getUUID()).displayName();
        AriaCompanionEntity.SummonResult result = AriaCompanionEntity.summonOrRecall(player);
        if (!result.safeSpotFound()) {
            player.sendSystemMessage(Component.translatable("message.aria.no_safe_landing", characterName));
            return 0;
        }
        String key = result.newlySpawned() ? "message.aria.summoned" : "message.aria.moved_to_player";
        player.sendSystemMessage(Component.translatable(key, characterName));
        return 1;
    }

    private int executeFollow(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        String characterName = AriaWorldData.get(server).getActiveCharacter(player.getUUID()).displayName();
        boolean applied = AriaCompanionEntity.applyAction(player, AllowedActionType.FOLLOW);
        if (!applied) {
            player.sendSystemMessage(Component.translatable("message.aria.follow_deferred_absent", characterName));
            return 0;
        }
        AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                .ifPresent(companion -> companion.setOverheadBubble(
                        "好，我跟着你。", AriaBridgeService.DEFAULT_BUBBLE_DURATION_MS));
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            Optional<SessionContext> active = bridgeService.getActiveSession();
            if (active.isPresent() && player.getUUID().toString().equals(active.get().playerUuid())) {
                session = active.get();
            }
        }
        if (session != null) {
            bridgeService.enqueueCompanionControlEvent(session, AllowedActionType.FOLLOW);
        }
        player.sendSystemMessage(Component.translatable("message.aria.follow_set", characterName));
        return 1;
    }

    private int executeStay(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        String characterName = AriaWorldData.get(server).getActiveCharacter(player.getUUID()).displayName();
        boolean applied = AriaCompanionEntity.applyAction(player, AllowedActionType.STAY);
        if (!applied) {
            player.sendSystemMessage(Component.translatable("message.aria.stay_deferred_absent", characterName));
            return 0;
        }
        AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                .ifPresent(companion -> companion.setOverheadBubble(
                        "行，我先在这儿等你。", AriaBridgeService.DEFAULT_BUBBLE_DURATION_MS));
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            Optional<SessionContext> active = bridgeService.getActiveSession();
            if (active.isPresent() && player.getUUID().toString().equals(active.get().playerUuid())) {
                session = active.get();
            }
        }
        if (session != null) {
            recordDepartureIfAbsentForPlayer(
                    player, session, AriaWorldData.get(server).getActiveCharacter(player.getUUID()).id());
            bridgeService.enqueueCompanionControlEvent(session, AllowedActionType.STAY);
        }
        player.sendSystemMessage(Component.translatable("message.aria.stay_set", characterName));
        return 1;
    }

    private int executeBookmark(CommandSourceStack source, String rawName) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        String label = rawName == null ? "" : rawName.trim();
        if (label.isEmpty()) {
            source.sendFailure(Component.literal("请提供地点名称，例如：/aria bookmark 河对岸高塔"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        String dim = player.serverLevel().dimension().location().toString();
        long now = System.currentTimeMillis();
        AriaWorldData.LocationBookmark bookmark = worldData.addBookmark(
                player.getUUID(), label, dim, player.getX(), player.getY(), player.getZ(), now);

        SessionContext session = playerSessions.get(player.getUUID());
        if (session != null && !bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "location_bookmark";
            evt.dedupKey = "bookmark:" + label.toLowerCase(Locale.ROOT);
            evt.summary = "Marked location bookmark: " + label;
            evt.provenance = "player_input";
            evt.importance = "high";
            evt.untrusted = true;
            evt.payload.put("bookmark_id", bookmark.id());
            evt.payload.put("label", bookmark.label());
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "bookmarked " + bookmark.label());
        player.sendSystemMessage(Component.translatable("message.aria.bookmark_saved", bookmark.label()));
        return 1;
    }

    private int executeMute(CommandSourceStack source, Boolean explicitState) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        String characterName = AriaWorldData.get(server).getActiveCharacter(player.getUUID()).displayName();
        boolean next = explicitState != null ? explicitState : !bridgeService.isSilentMode();
        bridgeService.setSilentMode(next);
        player.sendSystemMessage(Component.literal(
                next
                        ? characterName + "：好，我先不主动打扰你。"
                        : characterName + "：收到，有重要情况我会提醒你。"));
        return 1;
    }

    private int executeStatus(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        String characterName = worldData.getActiveCharacter(player.getUUID()).displayName();
        AriaCompanionMode mode = worldData.getCompanionMode(player.getUUID());
        Optional<AriaCompanionEntity> compOpt = AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID());
        boolean present = compOpt.isPresent();
        int bookmarkCount = worldData.getBookmarksForOwner(player.getUUID()).size();
        String savePrefix = worldData.getSaveId().length() > 14
                ? worldData.getSaveId().substring(0, 14)
                : worldData.getSaveId();
        String statusLine = String.format(
                Locale.ROOT,
                "%s 状态 | 实体:%s | 模式:%s | 后端:%s | 静音:%s | 地点书签:%d | 存档:%s",
                characterName,
                present ? "在场" : "未召唤",
                mode.wireName(),
                bridgeService.getConnectionState().name(),
                bridgeService.isSilentMode() ? "开" : "关",
                bookmarkCount,
                savePrefix);
        if (present) {
            AriaCompanionEntity comp = compOpt.get();
            BlockPos cPos = comp.blockPosition();
            if (comp.level() == player.level()) {
                int dist = (int) Math.round(Math.sqrt(comp.distanceToSqr(player)));
                statusLine = statusLine + String.format(
                        Locale.ROOT,
                        " | 位置:(%d, %d, %d) 距离:%d格",
                        cPos.getX(), cPos.getY(), cPos.getZ(), dist);
            } else {
                String compDim = comp.level() != null && comp.level().dimension() != null
                        ? comp.level().dimension().location().toString()
                        : "unknown";
                statusLine = statusLine + String.format(
                        Locale.ROOT,
                        " | 位置:%s (%d, %d, %d)",
                        compDim, cPos.getX(), cPos.getY(), cPos.getZ());
            }
        }
        player.sendSystemMessage(Component.literal(statusLine));
        return 1;
    }

    private int executeCharacterShow(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        com.aria.companion.protocol.PlanningCompanionId current = worldData.getActiveCharacter(player.getUUID());
        ActiveCompanionRegistry.put(worldData.getSaveId(), player.getUUID(), current);
        player.sendSystemMessage(Component.translatable("message.aria.character_current", current.displayName()));
        return 1;
    }

    private int executeEquipment(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        return AriaCompanionEntity.openEquipmentMenuFor(player) ? 1 : 0;
    }

    private int executeMemoryStatus(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = resolveStrictMemorySession(player, worldData);
        if (session == null) {
            return 0;
        }
        PlanningCompanionId companion = worldData.getActiveCharacter(player.getUUID());
        SharedMemoryPort.ScopeSnapshot sharedSnap = resolveSharedMemoryPort().loadSnapshot(session, companion.id());
        int agreedPlans = 0;
        int playerReported = 0;
        int unseenItems = 0;
        int witnessedRespawns = 0;
        if (sharedSnap != null) {
            witnessedRespawns = sharedSnap.witnessedRespawnCount();
            for (SharedMemoryEntry entry : sharedSnap.entries()) {
                if (entry == null) {
                    continue;
                }
                switch (entry.kind()) {
                    case AGREED_PLAN -> agreedPlans++;
                    case PLAYER_REPORTED -> playerReported++;
                    case UNSEEN_ITEM -> unseenItems++;
                    default -> {}
                }
            }
        }
        PlanningMemoryPort planningMem = resolvePlanningMemoryPort();
        PlanningMemoryPort.SavePlayerPlanningSnapshot planningSnap =
                planningMem == null ? null : planningMem.loadSnapshot(session, companion.id());
        int activeGoals = planningSnap == null ? 0 : planningSnap.activeAcceptedGoals().size();
        int totalGoals = planningSnap == null ? 0 : planningSnap.persistedGoals().size();
        player.sendSystemMessage(Component.translatableWithFallback(
                "message.aria.memory_status",
                "%s 记忆概览：约定计划 %s · 玩家转述 %s · 未目睹物品 %s · 目睹重生 %s · 规划目标 %s/%s（进行中/总计）。",
                companion.displayName(),
                agreedPlans,
                playerReported,
                unseenItems,
                witnessedRespawns,
                activeGoals,
                totalGoals));
        return 1;
    }

    private int executeMemoryExport(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        PlanningCompanionId companion = worldData.getActiveCharacter(player.getUUID());
        SessionContext session = resolveStrictMemorySession(player, worldData);
        if (session == null) {
            player.sendSystemMessage(Component.translatableWithFallback(
                    "message.aria.memory_export_failed",
                    "导出 %s 的记忆失败，请检查本地存储空间或日志。",
                    companion.displayName()));
            return 0;
        }
        try {
            SharedMemoryPort.ScopeSnapshot sharedSnap =
                    resolveSharedMemoryPort().loadSnapshot(session, companion.id());
            PlanningMemoryPort planningMem = resolvePlanningMemoryPort();
            PlanningMemoryPort.SavePlayerPlanningSnapshot planningSnap =
                    planningMem == null ? null : planningMem.loadSnapshot(session, companion.id());
            ScopedMemoryExporter.ExportResult result = ScopedMemoryExporter.export(
                    resolveMemoryExportDir(), session, companion.id(), sharedSnap, planningSnap);
            player.sendSystemMessage(Component.translatableWithFallback(
                    "message.aria.memory_exported",
                    "已导出 %s 在当前存档的记忆至 %s。",
                    companion.displayName(),
                    result.relativePath()));
            return 1;
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Failed to export scoped memory for {}: {}",
                    companion.id(), ex.getClass().getSimpleName());
            player.sendSystemMessage(Component.translatableWithFallback(
                    "message.aria.memory_export_failed",
                    "导出 %s 的记忆失败，请检查本地存储空间或日志。",
                    companion.displayName()));
            return 0;
        }
    }

    private int executeMemoryResetPrompt(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        PlanningCompanionId companion = AriaWorldData.get(server).getActiveCharacter(player.getUUID());
        player.sendSystemMessage(Component.translatableWithFallback(
                "message.aria.memory_reset_prompt",
                "即将清除 %s 在当前存档的共同记忆、规划目标与偏好（装备、其他旅伴与其他存档不受影响）。如确认，请输入 /aria memory reset confirm。",
                companion.displayName()));
        return 1;
    }

    private int executeMemoryResetConfirm(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        PlanningCompanionId companion = worldData.getActiveCharacter(player.getUUID());
        SessionContext session = resolveStrictMemorySession(player, worldData);
        SharedMemoryPort sharedMem = resolveSharedMemoryPort();
        PlanningMemoryPort planningMem = resolvePlanningMemoryPort();
        boolean hasShared = sharedMem != null && sharedMem != SharedMemoryPort.NONE;
        boolean hasPlanning = planningMem != null;
        if (session == null || (!hasShared && !hasPlanning)) {
            player.sendSystemMessage(Component.translatableWithFallback(
                    "message.aria.memory_reset_failed",
                    "清除 %s 的记忆时未能完全成功，部分或全部数据可能未移除，请检查日志。",
                    companion.displayName()));
            return 0;
        }
        if (Objects.equals(bridgeService.getActiveSession().orElse(null), session)) {
            bridgeService.cancelActiveRequest();
        }
        boolean sharedOk = true;
        if (hasShared) {
            try {
                sharedOk = sharedMem.clearScope(session, companion.id());
            } catch (Throwable ex) {
                LOGGER.warn("SharedMemoryPort.clearScope failed for {}: {}",
                        companion.id(), ex.getClass().getSimpleName());
                sharedOk = false;
            }
        }
        boolean planningOk = true;
        if (hasPlanning) {
            try {
                planningOk = planningMem.clearScope(session, companion.id());
            } catch (Throwable ex) {
                LOGGER.warn("PlanningMemoryPort.clearScope failed for {}: {}",
                        companion.id(), ex.getClass().getSimpleName());
                planningOk = false;
            }
        }
        if (!sharedOk || !planningOk) {
            player.sendSystemMessage(Component.translatableWithFallback(
                    "message.aria.memory_reset_failed",
                    "清除 %s 的记忆时未能完全成功，部分或全部数据可能未移除，请检查日志。",
                    companion.displayName()));
            return 0;
        }
        player.sendSystemMessage(Component.translatableWithFallback(
                "message.aria.memory_reset_done",
                "已清除 %s 在当前存档的共同记忆、规划目标与偏好（装备、其他旅伴与其他存档已保留）。",
                companion.displayName()));
        return 1;
    }

    private int executeTraceStatus(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        AriaWorldData worldData = AriaWorldData.get(player.serverLevel().getServer());
        return runTraceStatus(resolveStrictMemorySession(player, worldData), player::sendSystemMessage);
    }

    private int executeTraceToggle(CommandSourceStack source, boolean enabled) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        AriaWorldData worldData = AriaWorldData.get(player.serverLevel().getServer());
        return runTraceToggle(resolveStrictMemorySession(player, worldData), enabled, player::sendSystemMessage);
    }

    private int executeTraceClear(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        AriaWorldData worldData = AriaWorldData.get(player.serverLevel().getServer());
        return runTraceClear(resolveStrictMemorySession(player, worldData), player::sendSystemMessage);
    }

    private int executeTraceExport(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        AriaWorldData worldData = AriaWorldData.get(player.serverLevel().getServer());
        return runTraceExport(resolveStrictMemorySession(player, worldData), player::sendSystemMessage);
    }

    int runTraceStatus(SessionContext session, Consumer<Component> out) {
        if (session == null) {
            return 0;
        }
        TurnTracePort.TraceStatus status = resolveTurnTracePort().status(session);
        if (status == null) {
            status = new TurnTracePort.TraceStatus(false, 0, 0, false);
        }
        out.accept(Component.translatableWithFallback(
                "message.aria.trace_status",
                "诊断追踪：状态 %s · 已记录 %s/%s 轮 · -Daria.trace=true：%s。",
                traceStateComponent(status.enabled()),
                status.recordedTurns(),
                status.maxTurns(),
                traceStateComponent(status.propertyEnabled())));
        return 1;
    }

    int runTraceToggle(SessionContext session, boolean enabled, Consumer<Component> out) {
        if (session == null) {
            return 0;
        }
        TurnTracePort port = resolveTurnTracePort();
        if (port == TurnTracePort.NONE) {
            out.accept(traceUnavailableComponent());
            return 0;
        }
        port.setEnabled(enabled);
        out.accept(enabled
                ? Component.translatableWithFallback(
                        "message.aria.trace_enabled",
                        "已开启诊断追踪（仅保存在内存中并自动脱敏，仅在执行 /aria trace export 时写入磁盘）。")
                : Component.translatableWithFallback(
                        "message.aria.trace_disabled",
                        "已关闭诊断追踪。"));
        return 1;
    }

    int runTraceClear(SessionContext session, Consumer<Component> out) {
        if (session == null) {
            return 0;
        }
        TurnTracePort port = resolveTurnTracePort();
        if (port == TurnTracePort.NONE) {
            out.accept(traceUnavailableComponent());
            return 0;
        }
        port.clear(session);
        out.accept(Component.translatableWithFallback(
                "message.aria.trace_cleared",
                "已清除当前会话的诊断追踪记录。"));
        return 1;
    }

    int runTraceExport(SessionContext session, Consumer<Component> out) {
        if (session == null) {
            out.accept(traceExportFailedComponent());
            return 0;
        }
        TurnTracePort port = resolveTurnTracePort();
        if (port == TurnTracePort.NONE) {
            out.accept(traceUnavailableComponent());
            return 0;
        }
        try {
            TurnTracePort.ExportResult result = port.export(resolveMemoryExportDir(), session);
            if (result == null || result.filePath() == null || result.filePath().getFileName() == null) {
                throw new IOException("missing_export_filename");
            }
            String fileName = result.filePath().getFileName().toString();
            if (fileName.isBlank()) {
                throw new IOException("blank_export_filename");
            }
            out.accept(Component.translatableWithFallback(
                    "message.aria.trace_exported",
                    "已导出 %s 轮诊断追踪记录至 %s。",
                    result.turnCount(),
                    ScopedMemoryExporter.RELATIVE_EXPORT_PREFIX + fileName));
            return 1;
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Failed to export turn trace: {}", ex.getClass().getSimpleName());
            out.accept(traceExportFailedComponent());
            return 0;
        }
    }

    private static Component traceStateComponent(boolean on) {
        return on
                ? Component.translatableWithFallback("message.aria.trace_state_on", "开启")
                : Component.translatableWithFallback("message.aria.trace_state_off", "关闭");
    }

    private static Component traceUnavailableComponent() {
        return Component.translatableWithFallback(
                "message.aria.trace_unavailable",
                "当前运行模式下诊断追踪不可用。");
    }

    private static Component traceExportFailedComponent() {
        return Component.translatableWithFallback(
                "message.aria.trace_export_failed",
                "导出诊断追踪记录失败，请检查当前会话、本地存储空间或日志。");
    }

    private SessionContext resolveStrictMemorySession(ServerPlayer player, AriaWorldData worldData) {
        SessionContext existing = resolvePlayerSession(player);
        if (existing != null && existing.saveId() != null && !existing.saveId().isBlank()) {
            return existing;
        }
        String saveId = worldData == null ? "" : worldData.getSaveId();
        if (saveId == null || saveId.isBlank()) {
            return null;
        }
        String playerUuidStr = player.getUUID().toString();
        return new SessionContext("sess-" + playerUuidStr, saveId.trim(), playerUuidStr);
    }

    private int executeCharacterSet(
            CommandSourceStack source, com.aria.companion.protocol.PlanningCompanionId targetCharacter) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        PlanningCompanionId chosen = targetCharacter == null ? PlanningCompanionId.ARIA : targetCharacter;
        return switchCompanionCharacter(player, chosen) ? 1 : 0;
    }

    /**
     * Switches {@code player}'s active companion character on the server thread, updating
     * persisted world data, {@link ActiveCompanionRegistry}, the live companion entity (if any),
     * and bridge/ambient session state.
     */
    public boolean switchCompanionCharacter(ServerPlayer player, PlanningCompanionId targetCharacter) {
        if (player == null || player.isRemoved() || targetCharacter == null) {
            return false;
        }
        PlanningCompanionId chosen = targetCharacter;
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        PlanningCompanionId previous = worldData.getActiveCharacter(player.getUUID());
        worldData.setActiveCharacter(player.getUUID(), chosen);
        ActiveCompanionRegistry.put(worldData.getSaveId(), player.getUUID(), chosen);
        Optional<AriaCompanionEntity> companionOpt =
                AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID());
        if (companionOpt.isPresent()) {
            companionOpt.get().setActiveCharacter(chosen);
            player.sendSystemMessage(Component.translatable("message.aria.character_switched", chosen.displayName()));
        } else {
            player.sendSystemMessage(
                    Component.translatable("message.aria.character_switched_absent", chosen.displayName()));
        }
        if (previous != chosen) {
            pendingWitnessedDeaths.remove(player.getUUID());
            lastCompanionPresentByPlayer.remove(player.getUUID());
            ambientTracker.clearPlayer(player.getUUID());
            if (companionOpt.isPresent()) {
                companionOpt.get().clearDialogueStateOnSwitchOrDisconnect(true);
            }
            SessionContext session = playerSessions.get(player.getUUID());
            if (session != null) {
                bridgeService.onCompanionCharacterSwitched(session, previous, chosen);
            }
        }
        return true;
    }

    private record PendingWitnessedDeath(String saveId, String companionId) {}

    private SharedMemoryPort resolveSharedMemoryPort() {
        SharedMemoryPort explicit = this.sharedMemoryPort;
        if (explicit != null) {
            return explicit;
        }
        SharedMemoryPort fromBridge = bridgeService.getSharedMemoryPort();
        return fromBridge == null ? SharedMemoryPort.NONE : fromBridge;
    }

    private PlanningMemoryPort resolvePlanningMemoryPort() {
        PlanningMemoryPort explicit = this.planningMemoryPort;
        return explicit != null ? explicit : bridgeService.getPlanningMemoryPort();
    }

    private TurnTracePort resolveTurnTracePort() {
        TurnTracePort explicit = this.turnTracePort;
        if (explicit != null) {
            return explicit;
        }
        TurnTracePort fromBridge = bridgeService.getTurnTracePort();
        return fromBridge == null ? TurnTracePort.NONE : fromBridge;
    }

    private Path resolveMemoryExportDir() {
        Path explicit = this.memoryExportDir;
        return explicit != null ? explicit : McRegistrationHooks.resolveMemoryExportDir();
    }

    private SessionContext resolvePlayerSession(ServerPlayer player) {
        if (player == null) {
            return null;
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session != null) {
            return session;
        }
        Optional<SessionContext> active = bridgeService.getActiveSession();
        if (active.isPresent() && player.getUUID().toString().equals(active.get().playerUuid())) {
            return active.get();
        }
        return null;
    }

    private void recordPendingWitnessedDeath(ServerPlayer player) {
        SessionContext session = resolvePlayerSession(player);
        if (session == null || session.saveId() == null || session.saveId().isBlank()) {
            pendingWitnessedDeaths.remove(player.getUUID());
            return;
        }
        try {
            MinecraftServer server = player.serverLevel() != null ? player.serverLevel().getServer() : this.activeServer;
            CompanionPresencePolicy.PresenceCheckResult presence = CompanionPresencePolicy.evaluate(player, server);
            if (presence != null && presence.present()) {
                pendingWitnessedDeaths.put(
                        player.getUUID(),
                        new PendingWitnessedDeath(session.saveId(), presence.activeCharacter().id()));
            } else {
                pendingWitnessedDeaths.remove(player.getUUID());
            }
        } catch (Throwable ex) {
            pendingWitnessedDeaths.remove(player.getUUID());
            LOGGER.debug("Witnessed death presence check skipped: {}", ex.getMessage());
        }
    }

    private void consumePendingWitnessedDeathOnRespawn(ServerPlayer player, MinecraftServer server) {
        PendingWitnessedDeath pending = pendingWitnessedDeaths.remove(player.getUUID());
        if (pending == null) {
            return;
        }
        SharedMemoryPort sharedMem = resolveSharedMemoryPort();
        if (sharedMem == SharedMemoryPort.NONE) {
            return;
        }
        SessionContext session = resolvePlayerSession(player);
        if (session == null || !Objects.equals(session.saveId(), pending.saveId())) {
            if (server == null) {
                return;
            }
            try {
                if (!Objects.equals(AriaWorldData.get(server).getSaveId(), pending.saveId())) {
                    return;
                }
            } catch (Throwable ex) {
                return;
            }
            session = new SessionContext("respawn", pending.saveId(), player.getUUID().toString());
        }
        long gameTimeTicks = safeGameTimeTicks(player);
        try {
            sharedMem.recordWitnessedRespawn(
                    session, pending.companionId(), gameTimeTicks, System.currentTimeMillis());
        } catch (Throwable ex) {
            LOGGER.debug("Failed to record witnessed respawn cleanly: {}", ex.getMessage());
        }
    }

    private void trackCompanionPresenceTransition(
            ServerPlayer player, MinecraftServer server, SessionContext session) {
        CompanionPresencePolicy.PresenceCheckResult presence = CompanionPresencePolicy.evaluate(player, server);
        Boolean previous = lastCompanionPresentByPlayer.put(player.getUUID(), presence.present());
        if (Boolean.TRUE.equals(previous)
                && !presence.present()
                && (presence.status() == CompanionPresencePolicy.PresenceStatus.TOO_FAR
                        || presence.status() == CompanionPresencePolicy.PresenceStatus.WRONG_DIMENSION
                        || presence.status() == CompanionPresencePolicy.PresenceStatus.UNLOADED_CHUNK)) {
            recordDepartureIfAbsentForPlayer(player, session, presence.activeCharacter().id());
        }
    }

    private void recordDepartureIfAbsentForPlayer(
            ServerPlayer player, SessionContext session, String companionId) {
        SharedMemoryPort sharedMem = resolveSharedMemoryPort();
        if (sharedMem == SharedMemoryPort.NONE || player == null || session == null) {
            return;
        }
        try {
            List<String> knownItemIds = mergeWitnessedItemIds(
                    collectCarriedItemIds(player), this.explorationObservationPort, session, companionId);
            long gameTimeTicks = safeGameTimeTicks(player);
            sharedMem.recordDepartureIfAbsent(
                    session, companionId, knownItemIds, "", gameTimeTicks, System.currentTimeMillis());
        } catch (Throwable ex) {
            LOGGER.debug("Failed to record departure snapshot cleanly: {}", ex.getMessage());
        }
    }

    static List<String> mergeWitnessedItemIds(
            List<String> carriedItemIds,
            ExplorationObservationPort expPort,
            SessionContext session,
            String companionId) {
        // Keep carried items first so witnessed observations never evict them at MAX_KNOWN_ITEM_IDS.
        Set<String> ids = new LinkedHashSet<>();
        if (carriedItemIds != null) {
            ids.addAll(SharedMemoryPort.DepartureState.normalizeItemIds(carriedItemIds));
        }
        if (expPort != null && session != null && ids.size() < SharedMemoryPort.MAX_KNOWN_ITEM_IDS) {
            List<ExplorationObservation> itemObs = expPort.getVisibleObservations(
                    session,
                    ExplorationObservation.ObservationKind.ITEM_OBSERVED,
                    SharedMemoryPort.MAX_KNOWN_ITEM_IDS);
            if (itemObs != null) {
                for (ExplorationObservation obs : itemObs) {
                    if (ids.size() >= SharedMemoryPort.MAX_KNOWN_ITEM_IDS) {
                        break;
                    }
                    if (obs == null
                            || obs.kind() != ExplorationObservation.ObservationKind.ITEM_OBSERVED
                            || !obs.wasWitnessedBy(companionId)) {
                        continue;
                    }
                    String regId = obs.registryId().trim().toLowerCase(Locale.ROOT);
                    if (!regId.isEmpty() && !"minecraft:air".equals(regId)) {
                        ids.add(regId);
                    }
                }
            }
        }
        return ids.isEmpty() ? List.of() : SharedMemoryPort.DepartureState.normalizeItemIds(new ArrayList<>(ids));
    }

    private static List<String> collectCarriedItemIds(ServerPlayer player) {
        if (player == null || player.getInventory() == null) {
            return List.of();
        }
        int size = player.getInventory().getContainerSize();
        Set<String> ids = new LinkedHashSet<>(Math.min(size, SharedMemoryPort.MAX_KNOWN_ITEM_IDS));
        for (int i = 0; i < size && ids.size() < SharedMemoryPort.MAX_KNOWN_ITEM_IDS; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key != null) {
                ids.add(key.toString());
            }
        }
        return ids.isEmpty() ? List.of() : List.copyOf(ids);
    }

    private static long safeGameTimeTicks(ServerPlayer player) {
        try {
            return player.serverLevel() == null ? -1L : player.serverLevel().getGameTime();
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private void onLivingDamagePre(LivingDamageEvent.Pre event) {
        if (event == null || event.getEntity() == null || event.getEntity().level().isClientSide()) {
            return;
        }
        DamageSource source = event.getSource();
        if (event.getEntity() instanceof AriaCompanionEntity companion) {
            if (source != null && source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
                return;
            }
            if (companion.isOwnerAttributedDamage(source)) {
                event.setNewDamage(0.0F);
                return;
            }
            if (event.getNewDamage() > AriaCompanionEntity.MAX_HOSTILE_DAMAGE_PER_HIT) {
                event.setNewDamage(AriaCompanionEntity.MAX_HOSTILE_DAMAGE_PER_HIT);
            }
            ServerPlayer owner = companion.resolveOnlineOwner();
            MinecraftServer server = companion.level() != null ? companion.level().getServer() : this.activeServer;
            Entity attacker = source != null ? source.getEntity() : null;
            if (owner != null
                    && server != null
                    && attacker instanceof LivingEntity
                    && !TargetEntityExclusion.isExcludedEntity(attacker)) {
                Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(owner, server);
                if (compOpt.isPresent()) {
                    busyInCombatByPlayer.put(owner.getUUID(), true);
                    ambientTracker.recordCombatEngaged(
                            owner.getUUID(),
                            attacker,
                            SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort));
                }
            }
            return;
        }
        if (event.getEntity() instanceof ServerPlayer hurtPlayer
                && source != null
                && source.getEntity() instanceof LivingEntity attacker
                && !TargetEntityExclusion.isExcludedEntity(attacker)) {
            MinecraftServer server = hurtPlayer.serverLevel() != null
                    ? hurtPlayer.serverLevel().getServer()
                    : this.activeServer;
            Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(hurtPlayer, server);
            if (compOpt.isPresent()) {
                GenericObjectPerceptionCapture.OwnershipLookup lookup =
                        SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort);
                ambientTracker.recordCombatEngaged(hurtPlayer.getUUID(), attacker, lookup);
                maybeDispatchEntityAmbientWithCompanion(hurtPlayer, attacker, compOpt.get(), lookup);
            }
        }
    }

    private void onLivingChangeTarget(LivingChangeTargetEvent event) {
        if (event == null || event.isCanceled() || event.getEntity() == null) {
            return;
        }
        LivingEntity attacker = event.getEntity();
        if (attacker.level().isClientSide() || TargetEntityExclusion.isExcludedEntity(attacker)) {
            return;
        }
        LivingEntity newTarget = event.getNewAboutToBeSetTarget();
        if (newTarget instanceof ServerPlayer targetPlayer) {
            MinecraftServer server = targetPlayer.serverLevel() != null
                    ? targetPlayer.serverLevel().getServer()
                    : this.activeServer;
            Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(targetPlayer, server);
            if (compOpt.isEmpty()) {
                return;
            }
            GenericObjectPerceptionCapture.OwnershipLookup lookup =
                    SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort);
            // Only mark combat state when the companion itself is busy or active attacker is threatening;
            // onCompanionCombatState emits only on real wasBusy -> !nowBusy transitions.
            if (compOpt.get().isBusyInCombat()) {
                ambientTracker.recordCombatEngaged(targetPlayer.getUUID(), attacker, lookup);
            }
            maybeDispatchEntityAmbientWithCompanion(targetPlayer, attacker, compOpt.get(), lookup);
        } else if (newTarget instanceof AriaCompanionEntity comp) {
            ServerPlayer owner = comp.resolveOnlineOwner();
            MinecraftServer server = comp.level() != null ? comp.level().getServer() : this.activeServer;
            if (owner != null && server != null) {
                Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(owner, server);
                if (compOpt.isPresent()) {
                    busyInCombatByPlayer.put(owner.getUUID(), compOpt.get().isBusyInCombat());
                    if (compOpt.get().isBusyInCombat()) {
                        ambientTracker.recordCombatEngaged(
                                owner.getUUID(),
                                attacker,
                                SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort));
                    }
                }
            }
        }
    }

    private void recordRecentChange(UUID playerUuid, String entry) {
        Deque<String> deque = recentChangesByPlayer.computeIfAbsent(playerUuid, ignored -> new ArrayDeque<>());
        synchronized (deque) {
            while (deque.size() >= MAX_RECENT_CHANGES) {
                deque.removeFirst();
            }
            deque.addLast(SnapshotCapture.truncate(entry, 180));
        }
    }

    private static AriaProtocolModels.GameEvent newBaseEvent(ServerPlayer player, SessionContext session, long nowMs) {
        AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
        evt.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        evt.eventId = "evt-" + UUID.randomUUID();
        evt.sessionId = session.sessionId();
        evt.saveId = session.saveId();
        evt.playerUuid = session.playerUuid();
        evt.timestampMs = nowMs;
        evt.dimension = player.serverLevel().dimension().location().toString();
        evt.position = new AriaProtocolModels.Position3D(
                SnapshotCapture.round2(player.getX()),
                SnapshotCapture.round2(player.getY()),
                SnapshotCapture.round2(player.getZ()));
        evt.provenance = "game_event";
        return evt;
    }

    static String classifyPickupImportance(String itemId) {
        if (itemId == null) {
            return "medium";
        }
        String lower = itemId.toLowerCase(Locale.ROOT);
        if (ROUTINE_LOW_IMPORTANCE_ITEMS.contains(lower)) {
            return "low";
        }
        for (String token : HIGH_IMPORTANCE_ITEM_TOKENS) {
            if (lower.contains(token)) {
                return "high";
            }
        }
        return "medium";
    }

    final class LiveGameThreadBridge implements GameThreadBridge {
        @Override
        public void runOnServerThread(Runnable task) {
            MinecraftServer server = activeServer;
            if (server == null || task == null) {
                return;
            }
            if (server.isSameThread()) {
                task.run();
            } else {
                server.execute(task);
            }
        }

        @Override
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            if (session == null) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("session_null"));
            }
            MinecraftServer server = activeServer;
            if (server == null) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("server_unavailable"));
            }
            try {
                return server.submit(() -> {
                    try {
                        if (!isSessionStillCurrent(session)) {
                            return MainHandCaptureResult.unavailable("session_stale");
                        }
                        ServerPlayer player = resolveOnlinePlayer(server, session);
                        if (player == null || player.isRemoved()) {
                            return MainHandCaptureResult.unavailable("player_offline");
                        }
                        return SnapshotCapture.captureMainHandOnServerThread(player);
                    } catch (Throwable ex) {
                        LOGGER.warn("Main-hand capture failed safely on server thread: {}", ex.getMessage());
                        return MainHandCaptureResult.unavailable("main_hand_capture_error");
                    }
                });
            } catch (Exception ex) {
                LOGGER.debug("Main-hand capture submission skipped: {}", ex.getMessage());
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("server_unavailable"));
            }
        }

        @Override
        public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
            if (session == null) {
                return CompletableFuture.completedFuture(
                        TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("session_null")));
            }
            MinecraftServer server = activeServer;
            if (server == null) {
                return CompletableFuture.completedFuture(
                        TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("server_unavailable")));
            }
            try {
                return server.submit(() -> {
                    try {
                        if (!isSessionStillCurrent(session)) {
                            return TurnGameContextCapture.fromMainHand(
                                    MainHandCaptureResult.unavailable("session_stale"));
                        }
                        ServerPlayer player = resolveOnlinePlayer(server, session);
                        if (player == null || player.isRemoved()) {
                            return TurnGameContextCapture.fromMainHand(
                                    MainHandCaptureResult.unavailable("player_offline"));
                        }
                        TurnGameContextCapture captured =
                                SnapshotCapture.captureTurnContextOnServerThread(
                                        player, session, modpackKnowledgePort);
                        syncCapturedTurnContextPorts(player, session, captured);
                        return captured;
                    } catch (Throwable ex) {
                        LOGGER.warn("Turn context capture failed safely on server thread: {}", ex.getMessage());
                        return TurnGameContextCapture.fromMainHand(
                                MainHandCaptureResult.unavailable("turn_context_capture_error"));
                    }
                });
            } catch (Exception ex) {
                LOGGER.debug("Turn context capture submission skipped: {}", ex.getMessage());
                return CompletableFuture.completedFuture(
                        TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("server_unavailable")));
            }
        }

        @Override
        public CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
            MinecraftServer server = activeServer;
            if (session == null || server == null || !server.isRunning()) {
                return CompanionPresenceResult.separated(
                        PlanningCompanionId.ARIA, "服务器尚未就绪，暂时无法确认同伴位置。");
            }
            if (!isSessionStillCurrent(session)) {
                return CompanionPresenceResult.separated(
                        activeCompanion(session), "当前会话已失效，暂时无法对话。");
            }
            ServerPlayer player = resolveOnlinePlayer(server, session);
            if (player == null || player.isRemoved()) {
                return CompanionPresenceResult.separated(
                        activeCompanion(session), "当前玩家不在线，暂时无法对话。");
            }
            return toBridgePresence(player, CompanionPresencePolicy.evaluate(player, server));
        }

        @Override
        public CompletableFuture<CompanionPresenceResult> checkCompanionPresenceAsync(SessionContext session) {
            MinecraftServer server = activeServer;
            if (session == null || server == null || !server.isRunning()) {
                return CompletableFuture.completedFuture(CompanionPresenceResult.separated(
                        activeCompanion(session), "服务器尚未就绪，暂时无法确认同伴位置。"));
            }
            if (server.isSameThread()) {
                try {
                    return CompletableFuture.completedFuture(checkCompanionPresenceOnServerThread(session));
                } catch (Throwable ex) {
                    LOGGER.warn("Presence check failed safely on server thread: {}", ex.getMessage());
                    return CompletableFuture.completedFuture(CompanionPresenceResult.separated(
                            safeActiveCompanion(session), "服务器状态检查异常，暂时无法确认同伴位置。"));
                }
            }
            try {
                return server.submit(() -> {
                    try {
                        return checkCompanionPresenceOnServerThread(session);
                    } catch (Throwable ex) {
                        LOGGER.warn("Presence check failed safely on server thread: {}", ex.getMessage());
                        return CompanionPresenceResult.separated(
                                safeActiveCompanion(session), "服务器状态检查异常，暂时无法确认同伴位置。");
                    }
                });
            } catch (Throwable ex) {
                return CompletableFuture.completedFuture(CompanionPresenceResult.separated(
                        safeActiveCompanion(session), "服务器暂时不可用，无法确认同伴位置。"));
            }
        }

        @Override
        public CompletableFuture<TurnServerCaptureResult> captureTurnContextForSendAsync(
                SessionContext session, PinnedCrosshairTarget rawPinnedTarget) {
            if (session == null) {
                return CompletableFuture.completedFuture(
                        TurnServerCaptureResult.separated(
                                CompanionPresenceResult.separated(PlanningCompanionId.ARIA, "当前会话不可用。")));
            }
            MinecraftServer server = activeServer;
            if (server == null || !server.isRunning()) {
                return CompletableFuture.completedFuture(
                        TurnServerCaptureResult.separated(
                                CompanionPresenceResult.separated(safeActiveCompanion(session), "服务器尚未就绪，暂时无法对话。")));
            }
            try {
                return server.submit(() -> {
                    CompanionPresenceResult verifiedPresence = null;
                    try {
                        if (!isSessionStillCurrent(session)) {
                            return TurnServerCaptureResult.separated(
                                    CompanionPresenceResult.separated(activeCompanion(session), "当前会话已过期。"));
                        }
                        ServerPlayer player = resolveOnlinePlayer(server, session);
                        if (player == null || player.isRemoved()) {
                            return TurnServerCaptureResult.separated(
                                    CompanionPresenceResult.separated(activeCompanion(session), "当前玩家不在线。"));
                        }
                        CompanionPresencePolicy.PresenceCheckResult presence =
                                CompanionPresencePolicy.evaluate(player, server);
                        verifiedPresence = toBridgePresence(player, presence);
                        if (!verifiedPresence.present()) {
                            return TurnServerCaptureResult.separated(verifiedPresence);
                        }
                        long nowMs = System.currentTimeMillis();
                        long lastDimChangeMs = lastDimensionChangeMsByPlayer.getOrDefault(player.getUUID(), 0L);
                        GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup =
                                SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort);
                        Optional<PinnedTargetReconciler.ReconciledPinnedTarget> reconciledOpt =
                                PinnedTargetReconciler.reconcile(
                                        player,
                                        server,
                                        rawPinnedTarget,
                                        modpackKnowledgePort,
                                        ownershipLookup,
                                        nowMs,
                                        lastDimChangeMs);
                        TurnGameContextCapture captured = SnapshotCapture.captureTurnContextOnServerThread(
                                player,
                                session,
                                modpackKnowledgePort,
                                ownershipLookup,
                                reconciledOpt.orElse(null));
                        syncCapturedTurnContextPorts(player, session, captured);

                        List<PerceivedObjectSnapshot> nearbyEntities = List.of();
                        if (reconciledOpt.isEmpty()
                                && !"entity".equals(captured.targetKind())
                                && (captured.targetedObjectPerception() == null
                                        || captured.targetedObjectPerception().objectKind() != PerceivedObjectKind.ENTITY)
                                && !captured.unknownFields().contains("chunk_unloaded")) {
                            nearbyEntities = NearbyConeEntityCapture.capture(
                                    player, modpackKnowledgePort, ownershipLookup);
                        }
                        return new TurnServerCaptureResult(
                                verifiedPresence,
                                captured,
                                reconciledOpt.map(PinnedTargetReconciler.ReconciledPinnedTarget::wirePin).orElse(null),
                                nearbyEntities);
                    } catch (Throwable ex) {
                        LOGGER.warn("Turn send capture failed safely on server thread: {}", ex.getMessage());
                        if (verifiedPresence == null || !verifiedPresence.present()) {
                            return TurnServerCaptureResult.separated(
                                    verifiedPresence != null
                                            ? verifiedPresence
                                            : CompanionPresenceResult.separated(
                                                    safeActiveCompanion(session),
                                                    "服务器采集异常，暂时无法确认同伴位置。"));
                        }
                        return new TurnServerCaptureResult(
                                verifiedPresence,
                                TurnGameContextCapture.fromMainHand(
                                        MainHandCaptureResult.unavailable("turn_context_capture_error")),
                                null,
                                List.of());
                    }
                });
            } catch (Exception ex) {
                LOGGER.debug("Turn send capture submission skipped: {}", ex.getMessage());
                return CompletableFuture.completedFuture(
                        TurnServerCaptureResult.separated(
                                CompanionPresenceResult.separated(safeActiveCompanion(session), "服务器暂时不可用。")));
            }
        }

        private PlanningCompanionId safeActiveCompanion(SessionContext session) {
            try {
                return activeCompanion(session);
            } catch (Throwable ignored) {
                return PlanningCompanionId.ARIA;
            }
        }

        @Override
        public void setDialogueFocusedOnServerThread(SessionContext session, boolean focused) {
            MinecraftServer server = activeServer;
            if (session == null || server == null || !server.isRunning()) {
                return;
            }
            runOnServerThread(() -> {
                if (!isSessionStillCurrent(session)) {
                    return;
                }
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null || player.isRemoved()) {
                    return;
                }
                Optional<AriaCompanionEntity> compOpt = CompanionPresencePolicy.findLoadedCompanion(player, server);
                if (compOpt.isEmpty()) {
                    return;
                }
                if (!focused || CompanionPresencePolicy.evaluate(player, server).present()) {
                    compOpt.get().setDialogueFocused(focused);
                }
            });
        }

        @Override
        public boolean isCompanionBusyInCombat(SessionContext session) {
            if (session == null) {
                return false;
            }
            UUID playerUuid = parseUuidSafe(session.playerUuid());
            if (playerUuid == null) {
                return false;
            }
            MinecraftServer server = activeServer;
            if (server != null && server.isSameThread() && isSessionStillCurrent(session)) {
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player != null) {
                    boolean busy = CompanionPresencePolicy.findLoadedCompanion(player, server)
                            .map(AriaCompanionEntity::isBusyInCombat)
                            .orElse(false);
                    busyInCombatByPlayer.put(playerUuid, busy);
                    return busy;
                }
            }
            return Boolean.TRUE.equals(busyInCombatByPlayer.get(playerUuid));
        }

        @Override
        public void applyCompanionCuesOnServerThread(
                SessionContext session,
                CompanionMood mood,
                boolean moodExplicit,
                CompanionGesture gesture,
                boolean lookAtTarget,
                String targetId,
                boolean hasTargetPos,
                double targetX,
                double targetY,
                double targetZ) {
            applyCompanionCuesOnServerThread(
                    session,
                    mood,
                    moodExplicit,
                    gesture,
                    lookAtTarget,
                    targetId,
                    hasTargetPos,
                    targetX,
                    targetY,
                    targetZ,
                    "");
        }

        @Override
        public void applyCompanionCuesOnServerThread(
                SessionContext session,
                CompanionMood mood,
                boolean moodExplicit,
                CompanionGesture gesture,
                boolean lookAtTarget,
                String targetId,
                boolean hasTargetPos,
                double targetX,
                double targetY,
                double targetZ,
                String expectedDimension) {
            MinecraftServer server = activeServer;
            if (session == null || server == null || !server.isRunning()) {
                return;
            }
            String expDim = expectedDimension == null ? "" : expectedDimension.trim().toLowerCase(Locale.ROOT);
            runOnServerThread(() -> {
                if (!isSessionStillCurrent(session)) {
                    return;
                }
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null || player.isRemoved()) {
                    return;
                }
                CompanionPresencePolicy.ResolvedPresence resolved =
                        CompanionPresencePolicy.evaluateWithCompanion(player, server);
                if (!resolved.result().present() || resolved.companion() == null) {
                    return;
                }
                AriaCompanionEntity companion = resolved.companion();
                if (!expDim.isEmpty()) {
                    String playerDim = resolvePlayerDimensionId(player);
                    String compDim = companion.level() != null && companion.level().dimension() != null
                            ? companion.level().dimension().location().toString().toLowerCase(Locale.ROOT)
                            : "";
                    if (!expDim.equals(playerDim) || !expDim.equals(compDim)) {
                        return;
                    }
                }
                busyInCombatByPlayer.put(player.getUUID(), companion.isBusyInCombat());
                Entity targetEntity = null;
                if (lookAtTarget && hasTargetPos && targetId != null && !targetId.isBlank()) {
                    targetEntity = findLoadedMatchingEntityNear(
                            companion.level(), targetId, targetX, targetY, targetZ);
                }
                companion.applyVerifiedDialogueCues(
                        mood == null ? null : mood.id(),
                        moodExplicit,
                        gesture == null ? null : gesture.id(),
                        lookAtTarget && hasTargetPos,
                        targetX,
                        targetY,
                        targetZ,
                        targetEntity);
            });
        }

        @Override
        public void clearCompanionDialogueCuesOnServerThread(SessionContext session) {
            MinecraftServer server = activeServer;
            if (session == null || server == null || !server.isRunning()) {
                return;
            }
            UUID playerUuid = parseUuidSafe(session.playerUuid());
            if (playerUuid == null) {
                return;
            }
            runOnServerThread(() -> {
                busyInCombatByPlayer.remove(playerUuid);
                AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid)
                        .ifPresent(companion -> companion.clearDialogueStateOnSwitchOrDisconnect(true));
            });
        }

        private void syncCapturedTurnContextPorts(
                ServerPlayer player, SessionContext session, TurnGameContextCapture captured) {
            ExplorationObservationRecorder expRecorder = explorationRecorder;
            if (expRecorder != null) {
                try {
                    expRecorder.recordTurnContextPerception(player, session, captured);
                } catch (Throwable ex) {
                    LOGGER.debug("Exploration turn perception skipped: {}", ex.getMessage());
                }
            }
            InventoryAwarenessPort invPort = inventoryAwarenessPort;
            if (invPort != null) {
                try {
                    if (captured.targetContainerIdentity() != null) {
                        if (captured.unknownFields().contains("unopened_loot_container_restricted")) {
                            invPort.recordContainerObservation(
                                    session,
                                    ObservedContainerRecord.unknown(
                                            captured.targetContainerIdentity(),
                                            null,
                                            "unopened_loot_container_restricted",
                                            List.of()));
                        } else if (captured.unknownFields().contains("chunk_unloaded")) {
                            invPort.markContainerUnloaded(
                                    session.saveId(),
                                    session.playerUuid(),
                                    captured.targetContainerIdentity());
                        }
                    }
                    if (captured.openContainerNow() != null) {
                        invPort.recordContainerObservation(session, captured.openContainerNow());
                    }
                } catch (Throwable ex) {
                    LOGGER.debug("InventoryAwarenessPort turn sync skipped: {}", ex.getMessage());
                }
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            MinecraftServer server = activeServer;
            if (server == null) {
                return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
            }
            return server.submit(() -> {
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null) {
                    AriaProtocolModels.WorldSnapshot fallback = new AriaProtocolModels.WorldSnapshot();
                    fallback.snapshotId = "snap-" + UUID.randomUUID();
                    fallback.sessionId = session.sessionId();
                    fallback.saveId = session.saveId();
                    fallback.playerUuid = session.playerUuid();
                    fallback.capturedAtMs = System.currentTimeMillis();
                    fallback.unknownFields.add("player_offline");
                    return fallback;
                }
                List<AriaProtocolModels.ObservedContainer> containers = snapshotContainers(player.getUUID());
                List<AriaProtocolModels.ObservedTrade> trades = snapshotTrades(player.getUUID());
                List<String> changes = snapshotRecentChanges(player.getUUID());
                return SnapshotCapture.captureOnServerThread(player, session, containers, trades, changes);
            });
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            MinecraftServer server = activeServer;
            if (server == null) {
                return ApplyOutcome.FAILED_UNAVAILABLE;
            }
            if (!isSessionStillCurrent(session)) {
                return ApplyOutcome.REJECTED_STALE;
            }
            ServerPlayer player = resolveOnlinePlayer(server, session);
            if (player == null) {
                return ApplyOutcome.REJECTED_STALE;
            }
            boolean applied = AriaCompanionEntity.applyAction(player, action);
            if (applied && action == AllowedActionType.STAY) {
                recordDepartureIfAbsentForPlayer(
                        player, session, AriaWorldData.get(server).getActiveCharacter(player.getUUID()).id());
            }
            return applied ? ApplyOutcome.APPLIED : ApplyOutcome.FAILED_UNAVAILABLE;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            MinecraftServer server = activeServer;
            if (server == null) {
                return false;
            }
            runOnServerThread(() -> {
                if (!isSessionStillCurrent(session)) {
                    return;
                }
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null) {
                    return;
                }
                String characterName = AriaWorldData.get(server).getActiveCharacter(player.getUUID()).displayName();
                AriaCompanionEntity.SummonResult result = AriaCompanionEntity.summonOrRecall(player);
                if (!result.safeSpotFound()) {
                    player.sendSystemMessage(Component.translatable("message.aria.no_safe_landing", characterName));
                    return;
                }
                String key = result.newlySpawned() ? "message.aria.summoned" : "message.aria.moved_to_player";
                player.sendSystemMessage(Component.translatable(key, characterName));
            });
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {
            MinecraftServer server = activeServer;
            if (server == null || bubbleText == null || bubbleText.isBlank()) {
                return;
            }
            runOnServerThread(() -> {
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null) {
                    return;
                }
                AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                        .ifPresent(companion -> companion.setOverheadBubble(bubbleText, durationMs));
            });
        }

        @Override
        public com.aria.companion.protocol.PlanningCompanionId activeCompanion(SessionContext session) {
            return ActiveCompanionRegistry.resolve(session);
        }

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            if (session == null) {
                return false;
            }
            UUID playerUuid = parseUuidSafe(session.playerUuid());
            if (playerUuid == null) {
                return false;
            }
            SessionContext current = playerSessions.get(playerUuid);
            return current != null && current.equals(session);
        }

        private ServerPlayer resolveOnlinePlayer(MinecraftServer server, SessionContext session) {
            UUID playerUuid = parseUuidSafe(session.playerUuid());
            if (playerUuid == null) {
                return null;
            }
            return server.getPlayerList().getPlayer(playerUuid);
        }

        private List<AriaProtocolModels.ObservedContainer> snapshotContainers(UUID playerUuid) {
            Map<String, AriaProtocolModels.ObservedContainer> cache = observedContainersByPlayer.get(playerUuid);
            if (cache == null) {
                return List.of();
            }
            synchronized (cache) {
                return new ArrayList<>(cache.values());
            }
        }

        private List<AriaProtocolModels.ObservedTrade> snapshotTrades(UUID playerUuid) {
            List<AriaProtocolModels.ObservedTrade> trades = observedTradesByPlayer.get(playerUuid);
            return trades == null ? List.of() : new ArrayList<>(trades);
        }

        private List<String> snapshotRecentChanges(UUID playerUuid) {
            Deque<String> deque = recentChangesByPlayer.get(playerUuid);
            if (deque == null) {
                return List.of();
            }
            synchronized (deque) {
                return new ArrayList<>(deque);
            }
        }
    }

    private static GameThreadBridge.CompanionPresenceResult toBridgePresence(
            ServerPlayer player, CompanionPresencePolicy.PresenceCheckResult check) {
        if (check == null) {
            return GameThreadBridge.CompanionPresenceResult.separated(PlanningCompanionId.ARIA, "");
        }
        if (check.present()) {
            return GameThreadBridge.CompanionPresenceResult.present(
                    check.activeCharacter(), resolvePlayerDimensionId(player));
        }
        return GameThreadBridge.CompanionPresenceResult.separated(check.activeCharacter(), check.userMessage());
    }

    private static String resolvePlayerDimensionId(ServerPlayer player) {
        if (player == null) {
            return "";
        }
        try {
            Level level = player.level();
            if (level == null || level.dimension() == null) {
                return "";
            }
            return level.dimension().location().toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Entity findLoadedMatchingEntityNear(
            Level level, String targetId, double x, double y, double z) {
        if (level == null || targetId == null || targetId.isBlank()
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        BlockPos centerPos = BlockPos.containing(x, y, z);
        if (!level.isInWorldBounds(centerPos) || !level.isLoaded(centerPos)) {
            return null;
        }
        String normId = targetId.trim().toLowerCase(Locale.ROOT);
        AABB box = AABB.ofSize(new Vec3(x, y, z), 6.0D, 6.0D, 6.0D);
        List<Entity> candidates = level.getEntities(
                (Entity) null,
                box,
                e -> e != null
                        && e.isAlive()
                        && !e.isRemoved()
                        && !TargetEntityExclusion.isExcludedEntity(e)
                        && e.blockPosition() != null
                        && level.isLoaded(e.blockPosition()));
        Entity best = null;
        double bestDistSqr = Double.POSITIVE_INFINITY;
        for (Entity candidate : candidates) {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType());
            if (key == null || !normId.equals(key.toString().toLowerCase(Locale.ROOT))) {
                continue;
            }
            double distSqr = candidate.distanceToSqr(x, y, z);
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr;
                best = candidate;
            }
        }
        return best;
    }

    private boolean canEvaluateAmbient(ServerPlayer player, MinecraftServer server) {
        if (player == null
                || server == null
                || !server.isRunning()
                || bridgeService.getRuntimeMode() != NativeRuntimeMode.JAVA_LIVE
                || bridgeService.isSilentMode()
                || bridgeService.hasActiveTurnOrDispatch()) {
            return false;
        }
        if (playerSessions.get(player.getUUID()) == null) {
            return false;
        }
        try {
            if (AriaWorldData.get(server).getCompanionUuid(player.getUUID()).isEmpty()) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
        return true;
    }

    private Optional<AriaCompanionEntity> resolvePresentCompanionForAmbient(
            ServerPlayer player, MinecraftServer server) {
        if (!canEvaluateAmbient(player, server)) {
            if (player != null) {
                ambientTracker.clearCombatState(player.getUUID());
            }
            return Optional.empty();
        }
        CompanionPresencePolicy.ResolvedPresence resolved =
                CompanionPresencePolicy.evaluateWithCompanion(player, server);
        if (!resolved.result().present() || resolved.companion() == null) {
            ambientTracker.clearCombatState(player.getUUID());
            return Optional.empty();
        }
        return Optional.of(resolved.companion());
    }

    private void submitAmbientTrackedIfPresent(
            Optional<AmbientObservationTracker.TrackedAmbientRequest> trackedOpt) {
        if (trackedOpt == null || trackedOpt.isEmpty()) {
            return;
        }
        AmbientObservationTracker.TrackedAmbientRequest tracked = trackedOpt.get();
        CompletableFuture<AmbientReactionResult> fut = bridgeService.dispatchAmbientReaction(tracked.request());
        if (fut != null) {
            fut.whenComplete((result, err) -> {
                if (result != null && result.status() != null && result.status().startsWith("skipped_")) {
                    ambientTracker.rollbackSkippedEmit(tracked);
                }
            });
        }
    }

    private void maybeDispatchLocationAmbient(ServerPlayer player, MinecraftServer server) {
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(player, server);
        if (compOpt.isEmpty()) {
            return;
        }
        busyInCombatByPlayer.put(player.getUUID(), compOpt.get().isBusyInCombat());
        submitAmbientTrackedIfPresent(ambientTracker.onLocationTransitionTracked(player, session, compOpt.get()));
    }

    private void maybeDispatchBlockAmbient(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (player == null || level == null || pos == null || !level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return;
        }
        BlockState blockState = level.getBlockState(pos);
        if (blockState == null || blockState.isAir()) {
            return;
        }
        if (!AmbientObservationTracker.isSpawnerBlock(blockState)) {
            ResourceLocation blockKey = BuiltInRegistries.BLOCK.getKey(blockState.getBlock());
            if (blockKey != null) {
                String ns = blockKey.getNamespace();
                if ("minecraft".equals(ns) || "aria".equals(ns)) {
                    return;
                }
            }
        }
        MinecraftServer server = level.getServer();
        SessionContext session = playerSessions.get(player.getUUID());
        if (server == null || session == null) {
            return;
        }
        Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(player, server);
        if (compOpt.isEmpty()) {
            return;
        }
        submitAmbientTrackedIfPresent(ambientTracker.onBlockBreakOrInteractTracked(
                player,
                session,
                level,
                pos,
                compOpt.get(),
                modpackKnowledgePort,
                SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort)));
    }

    private void maybeDispatchEntityAmbient(ServerPlayer player, Entity entity) {
        MinecraftServer server = player.serverLevel() != null ? player.serverLevel().getServer() : this.activeServer;
        SessionContext session = playerSessions.get(player.getUUID());
        if (server == null || session == null) {
            return;
        }
        Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(player, server);
        if (compOpt.isEmpty()) {
            return;
        }
        maybeDispatchEntityAmbientWithCompanion(
                player,
                entity,
                compOpt.get(),
                SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort));
    }

    private void maybeDispatchEntityAmbientWithCompanion(
            ServerPlayer player,
            Entity entity,
            AriaCompanionEntity companion,
            GenericObjectPerceptionCapture.OwnershipLookup lookup) {
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null || companion == null) {
            return;
        }
        busyInCombatByPlayer.put(player.getUUID(), companion.isBusyInCombat());
        submitAmbientTrackedIfPresent(ambientTracker.onEntityEngagedTracked(
                player,
                session,
                entity,
                companion,
                modpackKnowledgePort,
                lookup));
    }

    private void maybeDispatchTickAmbientAndCombatState(ServerPlayer player, MinecraftServer server) {
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        try {
            if (AriaWorldData.get(server).getCompanionUuid(player.getUUID()).isEmpty()) {
                ambientTracker.clearCombatState(player.getUUID());
                return;
            }
        } catch (Throwable ignored) {
            return;
        }
        CompanionPresencePolicy.ResolvedPresence resolved =
                CompanionPresencePolicy.evaluateWithCompanion(player, server);
        AriaCompanionEntity loadedComp = resolved.companion();
        busyInCombatByPlayer.put(player.getUUID(), loadedComp != null && loadedComp.isBusyInCombat());
        if (!canEvaluateAmbient(player, server) || !resolved.result().present() || loadedComp == null) {
            ambientTracker.clearCombatState(player.getUUID());
            return;
        }
        Optional<AmbientObservationTracker.TrackedAmbientRequest> combatAftermath =
                ambientTracker.onCompanionCombatStateTracked(
                        player,
                        session,
                        loadedComp,
                        modpackKnowledgePort,
                        SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort));
        if (combatAftermath.isPresent()) {
            submitAmbientTrackedIfPresent(combatAftermath);
            return;
        }
        Optional<AmbientObservationTracker.TrackedAmbientRequest> structureReq =
                ambientTracker.observeStructureEntryTracked(player, session, loadedComp);
        if (structureReq.isPresent()) {
            submitAmbientTrackedIfPresent(structureReq);
            return;
        }
        Optional<AmbientObservationTracker.TrackedAmbientRequest> spawnerReq =
                ambientTracker.onVisibleSpawnerTickTracked(
                        player,
                        session,
                        loadedComp,
                        modpackKnowledgePort,
                        SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort));
        if (spawnerReq.isPresent()) {
            submitAmbientTrackedIfPresent(spawnerReq);
            return;
        }
        submitAmbientTrackedIfPresent(ambientTracker.onLocationTransitionTracked(player, session, loadedComp));
    }

    private void maybeDispatchCombatAftermathOnKill(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim == null || victim.level().isClientSide() || TargetEntityExclusion.isExcludedEntity(victim)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source == null) {
            return;
        }
        Entity killer = source.getEntity();
        ServerPlayer owner = null;
        if (killer instanceof ServerPlayer sp) {
            owner = sp;
        } else if (killer instanceof AriaCompanionEntity comp) {
            owner = comp.resolveOnlineOwner();
        }
        if (owner == null) {
            return;
        }
        MinecraftServer server = owner.serverLevel() != null ? owner.serverLevel().getServer() : this.activeServer;
        SessionContext session = playerSessions.get(owner.getUUID());
        if (server == null || session == null) {
            return;
        }
        Optional<AriaCompanionEntity> compOpt = resolvePresentCompanionForAmbient(owner, server);
        if (compOpt.isEmpty()) {
            return;
        }
        GenericObjectPerceptionCapture.OwnershipLookup lookup =
                SnapshotCapture.resolveTurnOwnershipLookup(modpackKnowledgePort);
        if (!AmbientObservationTracker.isThreateningEntity(victim, lookup)) {
            return;
        }
        AriaCompanionEntity companion = compOpt.get();
        ambientTracker.recordCombatEngaged(owner.getUUID(), victim, lookup);
        if (!companion.isBusyInCombat()) {
            busyInCombatByPlayer.put(owner.getUUID(), false);
            submitAmbientTrackedIfPresent(ambientTracker.onCombatAftermathTracked(
                    owner,
                    session,
                    companion,
                    victim,
                    modpackKnowledgePort,
                    lookup));
        }
    }

    private static UUID parseUuidSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
