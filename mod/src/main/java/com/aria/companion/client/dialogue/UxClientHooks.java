package com.aria.companion.client.dialogue;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaMenus;
import com.aria.companion.game.CompanionEquipmentMenu;
import com.aria.companion.game.CompanionEquipmentNetwork;
import com.aria.companion.game.CompanionSelectNetwork;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client-only registration entrypoints for Lead to wire into NeoForge client setup.
 * Strictly never referenced from common or dedicated-server initialization paths.
 */
@OnlyIn(Dist.CLIENT)
public final class UxClientHooks {
    private static final OverheadBubbleState OVERHEAD_BUBBLE_STATE = new OverheadBubbleState();
    private static final DialogueViewState VIEW_STATE = new DialogueViewState(OVERHEAD_BUBBLE_STATE);
    private static final DialogueUiCallback CLIENT_THREAD_CALLBACK = new ClientThreadUiCallback(VIEW_STATE);
    private static final DialogueCameraController CAMERA_CONTROLLER = new DialogueCameraController();
    private static final CompanionClientSync COMPANION_SYNC = new CompanionClientSync();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final AtomicLong CALLBACK_SESSION_EPOCH = new AtomicLong(0L);
    private static final AtomicLong FOCUS_INVALIDATION_EPOCH = new AtomicLong(0L);

    private static volatile long appliedCallbackSessionEpoch = 0L;
    private static volatile SessionContext pendingCallbackSession = null;
    private static volatile DialogueActionPort actionPort;
    private static volatile CloudConnectionTestResult.CloudConfigPort cloudConfigPort;
    private static volatile CompanionHudSnapshot currentSnapshot = CompanionHudSnapshot.absentDefault();
    private static volatile Consumer<Component> ambientMessageSinkForTesting;
    private static volatile boolean globalDialogueFocused = false;
    private static volatile DialogueActionPort focusedPort;
    private static volatile WeakReference<AriaDialogueScreen> focusedScreenRef;
    private static boolean lastPlayerAlive = false;

    static {
        VIEW_STATE.setPendingStateListener(UxClientHooks::onPendingStateChanged);
        VIEW_STATE.setAmbientNoticeListener(UxClientHooks::displayLocalAmbientNotice);
        VIEW_STATE.setSummonKeyLabelSupplier(AriaClientKeybinds::getSummonKeyLabel);
    }

    private UxClientHooks() {}

    /**
     * Registers client-only key mappings, client tick handlers, reversible camera framing,
     * owner-scoped thinking-pose hooks, and world-unload/disconnect cleanup.
     * Call ONLY on {@code Dist.CLIENT} from Lead's client bootstrap.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void registerClient(IEventBus modEventBus) {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        if (modEventBus != null) {
            modEventBus.addListener(AriaClientKeybinds::onRegisterKeyMappings);
            modEventBus.addListener(UxClientHooks::onRegisterMenuScreens);
        }
        NeoForge.EVENT_BUS.addListener(AriaClientKeybinds::onClientTick);
        NeoForge.EVENT_BUS.addListener(UxClientHooks::onClientTick);
        NeoForge.EVENT_BUS.addListener(UxClientHooks::onClientLoggingOut);
        NeoForge.EVENT_BUS.addListener(UxClientHooks::onClientPlayerClone);
        NeoForge.EVENT_BUS.addListener(UxClientHooks::onLevelUnload);
        NeoForge.EVENT_BUS.addListener(CAMERA_CONTROLLER::onComputeCameraAngles);
        NeoForge.EVENT_BUS.addListener(
                EventPriority.LOWEST,
                false,
                (Class<RenderLivingEvent.Pre>) (Class<?>) RenderLivingEvent.Pre.class,
                event -> COMPANION_SYNC.onRenderLivingPre(event));
        NeoForge.EVENT_BUS.addListener(
                EventPriority.NORMAL,
                false,
                (Class<RenderLivingEvent.Post>) (Class<?>) RenderLivingEvent.Post.class,
                event -> COMPANION_SYNC.onRenderLivingPost(event));
    }

    /**
     * Binds the MC/Bridge {@link DialogueActionPort} implementation used by the dialogue UI and keybinds.
     */
    public static void bindActionPort(DialogueActionPort port) {
        DialogueActionPort previous = actionPort;
        actionPort = port;
        if (previous != port) {
            runOnClientThread(() -> {
                DialogueActionPort current = actionPort;
                if (globalDialogueFocused && focusedPort != null && focusedPort != current) {
                    releaseDialogueFocus(true);
                } else if (previous != null && !globalDialogueFocused) {
                    FOCUS_INVALIDATION_EPOCH.incrementAndGet();
                }
            });
        }
        if (port != null) {
            runOnClientThread(() -> VIEW_STATE.syncFromActionPort(port));
        }
    }

    public static DialogueActionPort getActionPort() {
        return actionPort;
    }

    /**
     * Binds the BE {@link CloudConnectionTestResult.CloudConfigPort} implementation used by the
     * in-game cloud model settings screen.
     */
    public static void bindCloudConfigPort(CloudConnectionTestResult.CloudConfigPort port) {
        cloudConfigPort = port;
    }

    public static CloudConnectionTestResult.CloudConfigPort getCloudConfigPort() {
        return cloudConfigPort;
    }

    static void syncDialogueConnectionFromCloudPort() {
        DialogueActionPort actPort = actionPort;
        CloudConnectionTestResult.CloudConfigPort cloudPort = cloudConfigPort;
        runOnClientThread(() -> {
            DialogueViewState.recordCloudReconfiguration();
            if (actPort != null) {
                VIEW_STATE.syncFromActionPort(actPort);
            }
            if (cloudPort != null
                    && cloudPort.runtimeMode() == NativeRuntimeMode.JAVA_LIVE
                    && VIEW_STATE.getCurrentSession().isPresent()) {
                ConnectionState cloudState = cloudPort.currentConnectionState();
                if (cloudState != null) {
                    VIEW_STATE.onConnectionStateChanged(cloudState, cloudPort.currentStatusDetail());
                }
            }
        });
    }

    static void syncSilentModeFromActionPort(DialogueActionPort sourcePort, boolean silent) {
        if (sourcePort == null || sourcePort != actionPort) {
            return;
        }
        runOnClientThread(() -> VIEW_STATE.syncSilentMode(silent));
    }

    /**
     * Returns the thread-safe {@link DialogueUiCallback} that marshals all updates
     * onto {@code Minecraft.getInstance().execute(...)}.
     */
    public static DialogueUiCallback getUiCallback() {
        return CLIENT_THREAD_CALLBACK;
    }

    public static DialogueViewState getViewState() {
        return VIEW_STATE;
    }

    /**
     * Returns the shared overhead bubble holder polled by MC's companion entity renderer.
     */
    public static OverheadBubbleState getOverheadBubbleState() {
        return OVERHEAD_BUBBLE_STATE;
    }

    /**
     * Opens Aria's private Chinese dialogue screen from the in-person companion interaction hook
     * ({@code McRegistrationHooks.setDialogueOpenHandler(UxClientHooks::openDialogueScreen)}).
     * Keyboard opens go through {@link AriaClientKeybinds} and never frame the camera.
     */
    public static void openDialogueScreen() {
        AriaClientKeybinds.openDialogueScreenFromInteraction();
    }

    /**
     * Requests the server to open the active companion's 6-slot equipment menu using an empty
     * serverbound payload. Never sends chat messages or slash commands.
     */
    public static boolean requestOpenEquipment() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return false;
        }
        ClientPacketListener connection = mc.getConnection();
        if (connection == null
                || connection.getConnection() == null
                || !connection.getConnection().isConnected()
                || !connection.hasChannel(CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.TYPE)) {
            return false;
        }
        AriaCompanionEntity companion = CompanionClientSync.findOwnedCompanion(mc);
        if (companion != null
                && companion.level() == mc.player.level()
                && rejectEquipmentIfTooFar(
                        companion.distanceToSqr(mc.player),
                        CompanionEquipmentScreen.resolveCompanionName(companion),
                        VIEW_STATE)) {
            return false;
        }
        PacketDistributor.sendToServer(CompanionEquipmentNetwork.OpenCompanionEquipmentPayload.INSTANCE);
        return true;
    }

    /**
     * Returns {@code true} when the local client is in a world with a connected channel that
     * supports {@link CompanionSelectNetwork.SelectCompanionPayload}.
     */
    public static boolean canSelectCompanion() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return false;
        }
        ClientPacketListener connection = mc.getConnection();
        return connection != null
                && connection.getConnection() != null
                && connection.getConnection().isConnected()
                && connection.hasChannel(CompanionSelectNetwork.SelectCompanionPayload.TYPE);
    }

    /**
     * Requests the server to switch the active companion character via a bounded serverbound
     * payload. Never sends chat messages or slash commands.
     */
    public static boolean requestSelectCompanion(PlanningCompanionId target) {
        if (target == null || !canSelectCompanion()) {
            return false;
        }
        PacketDistributor.sendToServer(new CompanionSelectNetwork.SelectCompanionPayload(target.id()));
        return true;
    }

    static PlanningCompanionId resolveActiveCompanionForSelect() {
        SessionContext session = VIEW_STATE.getCurrentSession().orElse(null);
        CompanionHudSnapshot snapshot = CompanionClientSync.captureSnapshot(Minecraft.getInstance(), session);
        return PlanningCompanionId.fromId(snapshot.characterId());
    }

    static boolean rejectEquipmentIfTooFar(double distanceSqr, String displayName, DialogueViewState targetViewState) {
        if (!(distanceSqr > AriaCompanionEntity.EQUIPMENT_INTERACT_MAX_DIST_SQR)) {
            return false;
        }
        DialogueViewState state = targetViewState != null ? targetViewState : VIEW_STATE;
        String name = (displayName == null || displayName.isBlank()) ? state.getActiveSpeakerName() : displayName;
        String notice = Component.translatableWithFallback(
                        "message.aria.equipment_too_far",
                        "%s 离你太远了，请靠近到 8 格以内再打开装备。",
                        name)
                .getString();
        runOnClientThread(() -> state.addLocalNotice(notice));
        return true;
    }

    private static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.<CompanionEquipmentMenu, CompanionEquipmentScreen>register(
                AriaMenus.COMPANION_EQUIPMENT.get(), CompanionEquipmentScreen::new);
    }

    static DialogueCameraController getCameraController() {
        return CAMERA_CONTROLLER;
    }

    static CompanionClientSync getCompanionSync() {
        return COMPANION_SYNC;
    }

    static CompanionHudSnapshot getCurrentCompanionSnapshot() {
        return currentSnapshot;
    }

    static long getFocusInvalidationEpoch() {
        return FOCUS_INVALIDATION_EPOCH.get();
    }

    static boolean isDialogueFocused() {
        return globalDialogueFocused;
    }

    static void setDialogueFocus(AriaDialogueScreen owner, DialogueActionPort port, boolean focused) {
        if (owner == null) {
            return;
        }
        AriaDialogueScreen currentOwner = focusedScreenRef != null ? focusedScreenRef.get() : null;
        if (focused) {
            if (port == null) {
                return;
            }
            if (globalDialogueFocused && focusedPort == port && currentOwner == owner) {
                return;
            }
            DialogueActionPort prevPort = focusedPort;
            boolean releasePrev = globalDialogueFocused && prevPort != null && prevPort != port;
            focusedPort = port;
            focusedScreenRef = new WeakReference<>(owner);
            globalDialogueFocused = true;
            if (releasePrev) {
                safeSetFocused(prevPort, false);
            }
            safeSetFocused(port, true);
            return;
        }
        if (currentOwner != owner) {
            return;
        }
        DialogueActionPort targetPort = focusedPort != null ? focusedPort : port;
        boolean wasFocused = globalDialogueFocused;
        globalDialogueFocused = false;
        focusedPort = null;
        focusedScreenRef = null;
        if (wasFocused) {
            safeSetFocused(targetPort, false);
        }
    }

    static void releaseDialogueFocus(boolean invalidateEpoch) {
        AriaDialogueScreen currentOwner = focusedScreenRef != null ? focusedScreenRef.get() : null;
        if (invalidateEpoch) {
            FOCUS_INVALIDATION_EPOCH.incrementAndGet();
            if (currentOwner != null) {
                currentOwner.markFocusInvalidated();
            }
        }
        boolean wasFocused = globalDialogueFocused;
        DialogueActionPort targetPort = focusedPort != null ? focusedPort : actionPort;
        globalDialogueFocused = false;
        focusedPort = null;
        focusedScreenRef = null;
        if (wasFocused) {
            safeSetFocused(targetPort, false);
        }
    }

    private static void safeSetFocused(DialogueActionPort port, boolean focused) {
        if (port == null) {
            return;
        }
        try {
            port.setDialogueFocused(focused);
        } catch (RuntimeException ignored) {
            // Never let a bridge error prevent UI cleanup or trap focus state.
        }
    }

    static void setAmbientMessageSinkForTesting(Consumer<Component> sink) {
        ambientMessageSinkForTesting = sink;
    }

    private static void displayLocalAmbientNotice(String cleanText) {
        if (cleanText == null || cleanText.isBlank()) {
            return;
        }
        Component message = Component.literal(cleanText).withStyle(ChatFormatting.GRAY);
        Consumer<Component> testSink = ambientMessageSinkForTesting;
        if (testSink != null) {
            testSink.accept(message);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        // Strictly local client system message area (never sent to server/public chat or opened as a modal).
        mc.player.displayClientMessage(message, false);
    }

    static CompanionHudSnapshot refreshCompanionSnapshot() {
        return refreshCompanionSnapshot(Minecraft.getInstance());
    }

    private static CompanionHudSnapshot refreshCompanionSnapshot(Minecraft mc) {
        SessionContext session = VIEW_STATE.getCurrentSession().orElse(null);
        CompanionHudSnapshot snapshot = CompanionClientSync.captureSnapshot(mc, session);
        String currentId = VIEW_STATE.getActiveCompanionId();
        String authId = COMPANION_SYNC.resolveAuthoritativeCompanionId(snapshot, session, currentId);
        if (authId == null && !snapshot.present() && currentId != null) {
            snapshot = CompanionHudSnapshot.absent(currentId, VIEW_STATE.getActiveSpeakerName());
        }
        // Publish snapshot before mutating VIEW_STATE so listeners read the matching companion snapshot.
        currentSnapshot = snapshot;
        if (authId != null && VIEW_STATE.setActiveCompanionId(authId)) {
            releaseDialogueFocus(true);
            CAMERA_CONTROLLER.clear();
        }
        VIEW_STATE.setActiveSpeakerName(snapshot.displayName());
        return snapshot;
    }

    /**
     * Opens Aria's in-game cloud model settings screen safely on the client thread, returning to
     * {@code parent} when closed. Never triggers any automatic connection test.
     */
    public static void openSettingsScreen(Screen parent) {
        runOnClientThread(() -> {
            CAMERA_CONTROLLER.onSettingsOpened(parent);
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            mc.setScreen(new AriaSettingsScreen(parent, cloudConfigPort, getActionPort()));
        });
    }

    /**
     * Invokes the local summon/call action via the bound {@link DialogueActionPort}.
     */
    public static boolean summonOrCallCompanion() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.isSameThread()) {
            refreshCompanionSnapshot(mc);
        }
        return summonOrCallCompanion(actionPort, VIEW_STATE);
    }

    static boolean summonOrCallCompanion(DialogueActionPort port, DialogueViewState targetViewState) {
        DialogueViewState state = targetViewState != null ? targetViewState : VIEW_STATE;
        String speaker = state.getActiveSpeakerName();
        if (port == null) {
            runOnClientThread(() -> state.addLocalNotice("同伴连接尚未初始化，暂时无法呼唤 " + speaker + "。"));
            return false;
        }
        boolean ok;
        try {
            ok = port.summonOrCallCompanion();
        } catch (RuntimeException ex) {
            ok = false;
        }
        if (!ok) {
            runOnClientThread(() -> state.addLocalNotice("当前无法召唤或呼唤 " + speaker + "。"));
        }
        return ok;
    }

    private static void onPendingStateChanged() {
        runOnClientThread(() -> {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc != null ? mc.player : null;
            boolean playerAlive = player != null && mc.level != null && player.isAlive() && !player.isRemoved();
            boolean explicitPending = VIEW_STATE.isExplicitQuestionPending();
            CompanionHudSnapshot snapshot = explicitPending ? refreshCompanionSnapshot(mc) : currentSnapshot;
            COMPANION_SYNC.updateThinking(
                    explicitPending,
                    VIEW_STATE.getActiveRequestId(),
                    playerAlive,
                    snapshot);
        });
    }

    static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        ClientLevel level = mc.level;
        String dimensionId = dimensionIdOf(level);
        if (COMPANION_SYNC.observeWorld(level, dimensionId)) {
            CAMERA_CONTROLLER.clear();
            VIEW_STATE.clearPinnedTarget();
            releaseDialogueFocus(true);
        }
        LocalPlayer player = mc.player;
        boolean playerAlive = player != null && level != null && player.isAlive() && !player.isRemoved();
        boolean wasAlive = lastPlayerAlive;
        lastPlayerAlive = playerAlive;
        if (!playerAlive) {
            if (VIEW_STATE.getPinnedTarget().isPresent()) {
                VIEW_STATE.clearPinnedTarget();
            }
            if (wasAlive || globalDialogueFocused) {
                releaseDialogueFocus(true);
            }
        }
        boolean onDialogueScreen = mc.screen instanceof AriaDialogueScreen;
        boolean onSelectScreen = mc.screen instanceof CompanionSelectScreen;
        boolean onSettingsScreen = mc.screen instanceof AriaSettingsScreen || onSelectScreen;
        if (VIEW_STATE.getPinnedTarget().isPresent()) {
            String pinDim = VIEW_STATE.getPinnedDimensionId();
            if ((pinDim != null && !pinDim.equals(dimensionId)) || (!onDialogueScreen && !onSettingsScreen)) {
                VIEW_STATE.clearPinnedTarget();
            }
        }
        if (globalDialogueFocused && !onDialogueScreen) {
            releaseDialogueFocus(!onSettingsScreen);
        }
        boolean explicitPending = VIEW_STATE.isExplicitQuestionPending();
        boolean needsSnapshot = onDialogueScreen
                || onSelectScreen
                || CAMERA_CONTROLLER.isActive()
                || explicitPending
                || COMPANION_SYNC.isThinkingActive()
                || globalDialogueFocused;
        if (!needsSnapshot) {
            if (level == null || player == null) {
                currentSnapshot = CompanionHudSnapshot.absentDefault();
            }
            return;
        }
        UUID ownerUuid = player != null ? player.getUUID() : null;
        CompanionHudSnapshot snapshot = refreshCompanionSnapshot(mc);
        CAMERA_CONTROLLER.validateState(mc.screen, playerAlive, ownerUuid, dimensionId, snapshot);
        COMPANION_SYNC.updateThinking(
                explicitPending,
                VIEW_STATE.getActiveRequestId(),
                playerAlive,
                snapshot);
    }

    static void onLevelUnload(LevelEvent.Unload event) {
        if (event == null || event.getLevel() == null || !event.getLevel().isClientSide()) {
            return;
        }
        runOnClientThread(() -> {
            VIEW_STATE.clearPinnedTarget();
            releaseDialogueFocus(true);
            COMPANION_SYNC.onLevelUnloadEvent(event, CAMERA_CONTROLLER);
            CompanionHudSnapshot prev = currentSnapshot;
            currentSnapshot = CompanionHudSnapshot.absent(prev.characterId(), prev.displayName());
        });
    }

    static void onClientPlayerClone(ClientPlayerNetworkEvent.Clone event) {
        runOnClientThread(() -> {
            CAMERA_CONTROLLER.clear();
            if (event == null) {
                VIEW_STATE.clearPinnedTarget();
                releaseDialogueFocus(true);
                COMPANION_SYNC.onPlayerClone(null, null, true);
                return;
            }
            LocalPlayer oldPlayer = event.getOldPlayer();
            LocalPlayer newPlayer = event.getNewPlayer();
            String oldDim = oldPlayer != null ? dimensionIdOf(oldPlayer.level()) : null;
            String newDim = newPlayer != null ? dimensionIdOf(newPlayer.level()) : null;
            boolean oldDead = oldPlayer != null && (!oldPlayer.isAlive() || oldPlayer.isDeadOrDying());
            if (!Objects.equals(oldDim, newDim) || oldDead) {
                VIEW_STATE.clearPinnedTarget();
                releaseDialogueFocus(true);
            }
            COMPANION_SYNC.onPlayerClone(oldDim, newDim, oldDead);
        });
    }

    static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        final long epoch;
        synchronized (CALLBACK_SESSION_EPOCH) {
            pendingCallbackSession = null;
            epoch = CALLBACK_SESSION_EPOCH.incrementAndGet();
        }
        runOnClientThread(() -> {
            if (epoch < appliedCallbackSessionEpoch) {
                return;
            }
            releaseDialogueFocus(true);
            CAMERA_CONTROLLER.clear();
            currentSnapshot = CompanionHudSnapshot.absentDefault();
            VIEW_STATE.onSessionChanged(null);
            VIEW_STATE.clearPinnedTarget();
            OVERHEAD_BUBBLE_STATE.clear();
            COMPANION_SYNC.onClientLogout();
            lastPlayerAlive = false;
            if (epoch > appliedCallbackSessionEpoch) {
                appliedCallbackSessionEpoch = epoch;
            }
        });
    }

    private static void runOnClientThread(Runnable task) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.isSameThread()) {
            task.run();
        } else {
            mc.execute(task);
        }
    }

    static String dimensionIdOf(Level level) {
        if (level == null || level.dimension() == null || level.dimension().location() == null) {
            return null;
        }
        return level.dimension().location().toString();
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientThreadUiCallback implements DialogueUiCallback {
        private final DialogueViewState delegate;

        private ClientThreadUiCallback(DialogueViewState delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
            runOnClientThread(() -> delegate.onReplyReceived(reply));
        }

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {
            runOnClientThread(() -> delegate.onError(requestId, errorCode, userMessage));
        }

        @Override
        public void onPendingChanged(boolean pending, String activeRequestId) {
            runOnClientThread(() -> delegate.onPendingChanged(pending, activeRequestId));
        }

        @Override
        public void onConnectionStateChanged(ConnectionState state, String detail) {
            runOnClientThread(() -> delegate.onConnectionStateChanged(state, detail));
        }

        @Override
        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
            runOnClientThread(() -> delegate.onOverheadBubble(speaker, bubbleText, durationMs));
        }

        @Override
        public void onAmbientObservation(PendingCompanionObservation observation) {
            final long capturedEpoch;
            final SessionContext pendingSession;
            synchronized (CALLBACK_SESSION_EPOCH) {
                capturedEpoch = CALLBACK_SESSION_EPOCH.get();
                pendingSession = pendingCallbackSession;
            }
            boolean settled = capturedEpoch == appliedCallbackSessionEpoch;
            long capturedGen = settled ? delegate.getSessionGeneration() : -1L;
            SessionContext expectedSession = settled ? null : pendingSession;
            runOnClientThread(() -> {
                if (isStaleCallback(capturedEpoch, capturedGen, expectedSession)) {
                    return;
                }
                syncSilentAndRegistryForCallback();
                delegate.onAmbientObservation(observation);
            });
        }

        @Override
        public void onMoodChanged(CompanionMood mood, String reason) {
            final long capturedEpoch;
            final SessionContext pendingSession;
            synchronized (CALLBACK_SESSION_EPOCH) {
                capturedEpoch = CALLBACK_SESSION_EPOCH.get();
                pendingSession = pendingCallbackSession;
            }
            boolean settled = capturedEpoch == appliedCallbackSessionEpoch;
            long capturedGen = settled ? delegate.getSessionGeneration() : -1L;
            SessionContext expectedSession = settled ? null : pendingSession;
            runOnClientThread(() -> {
                if (isStaleCallback(capturedEpoch, capturedGen, expectedSession)) {
                    return;
                }
                syncSilentAndRegistryForCallback();
                delegate.onMoodChanged(mood, reason);
            });
        }

        @Override
        public void onCompanionModeChanged(AllowedActionType mode) {
            final long capturedEpoch;
            final SessionContext pendingSession;
            synchronized (CALLBACK_SESSION_EPOCH) {
                capturedEpoch = CALLBACK_SESSION_EPOCH.get();
                pendingSession = pendingCallbackSession;
            }
            boolean settled = capturedEpoch == appliedCallbackSessionEpoch;
            long capturedGen = settled ? delegate.getSessionGeneration() : -1L;
            SessionContext expectedSession = settled ? null : pendingSession;
            runOnClientThread(() -> {
                if (isStaleCallback(capturedEpoch, capturedGen, expectedSession)) {
                    return;
                }
                syncSilentAndRegistryForCallback();
                delegate.onCompanionModeChanged(mode);
            });
        }

        @Override
        public void onTurnStatus(String requestId, String statusText) {
            final long capturedEpoch;
            final SessionContext pendingSession;
            synchronized (CALLBACK_SESSION_EPOCH) {
                capturedEpoch = CALLBACK_SESSION_EPOCH.get();
                pendingSession = pendingCallbackSession;
            }
            boolean settled = capturedEpoch == appliedCallbackSessionEpoch;
            long capturedGen = settled ? delegate.getSessionGeneration() : -1L;
            SessionContext expectedSession = settled ? null : pendingSession;
            runOnClientThread(() -> {
                if (isStaleCallback(capturedEpoch, capturedGen, expectedSession)) {
                    return;
                }
                syncSilentAndRegistryForCallback();
                delegate.onTurnStatus(requestId, statusText);
            });
        }

        @Override
        public void onSessionChanged(SessionContext newSession) {
            final long epoch;
            synchronized (CALLBACK_SESSION_EPOCH) {
                pendingCallbackSession = newSession;
                epoch = CALLBACK_SESSION_EPOCH.incrementAndGet();
            }
            runOnClientThread(() -> {
                if (epoch < appliedCallbackSessionEpoch) {
                    return;
                }
                SessionContext prev = delegate.getCurrentSession().orElse(null);
                boolean changed = !Objects.equals(prev, newSession)
                        || (newSession == null && !delegate.isSessionEnded());
                if (changed) {
                    releaseDialogueFocus(true);
                    COMPANION_SYNC.resetRegistryTracking();
                    // Reset before notifying listeners so an open screen cannot re-bind the new session to a stale companion.
                    currentSnapshot = CompanionHudSnapshot.absentDefault();
                }
                if (newSession == null) {
                    CAMERA_CONTROLLER.clear();
                    currentSnapshot = CompanionHudSnapshot.absentDefault();
                    delegate.onSessionChanged(null);
                    delegate.clearPinnedTarget();
                } else {
                    delegate.onSessionChanged(newSession);
                    refreshCompanionSnapshot(Minecraft.getInstance());
                }
                if (epoch > appliedCallbackSessionEpoch) {
                    appliedCallbackSessionEpoch = epoch;
                }
            });
        }

        private boolean isStaleCallback(long capturedEpoch, long capturedGen, SessionContext expectedSession) {
            if (CALLBACK_SESSION_EPOCH.get() != capturedEpoch) {
                return true;
            }
            if (capturedGen >= 0L) {
                return delegate.getSessionGeneration() != capturedGen;
            }
            return expectedSession == null || !Objects.equals(expectedSession, delegate.getCurrentSession().orElse(null));
        }

        private void syncSilentAndRegistryForCallback() {
            DialogueActionPort port = actionPort;
            if (port != null) {
                try {
                    delegate.syncSilentMode(port.isSilentMode());
                } catch (RuntimeException ignored) {
                    // Keep last known silentMode if port query fails.
                }
            }
            SessionContext session = delegate.getCurrentSession().orElse(null);
            if (session != null) {
                String authId = COMPANION_SYNC.resolveAuthoritativeCompanionIdFromRegistry(
                        session, delegate.getActiveCompanionId());
                if (authId != null) {
                    String displayName = PlanningCompanionId.fromId(authId).displayName();
                    boolean snapshotDiffers = !Objects.equals(currentSnapshot.characterId(), authId);
                    if (snapshotDiffers) {
                        // Publish matching snapshot before mutating delegate so open-screen listeners cannot bounce back.
                        currentSnapshot = CompanionHudSnapshot.absent(authId, displayName);
                    }
                    if (delegate.setActiveCompanionId(authId)) {
                        releaseDialogueFocus(true);
                        CAMERA_CONTROLLER.clear();
                        delegate.setActiveSpeakerName(displayName);
                    } else if (snapshotDiffers) {
                        delegate.setActiveSpeakerName(displayName);
                    }
                }
            }
        }
    }
}
