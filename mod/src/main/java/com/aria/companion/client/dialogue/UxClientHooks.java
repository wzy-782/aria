package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.SessionContext;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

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

    private static volatile DialogueActionPort actionPort;
    private static volatile CloudConnectionTestResult.CloudConfigPort cloudConfigPort;
    private static volatile CompanionHudSnapshot currentSnapshot = CompanionHudSnapshot.absentDefault();

    static {
        VIEW_STATE.setPendingStateListener(UxClientHooks::onPendingStateChanged);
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
        actionPort = port;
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

    static DialogueCameraController getCameraController() {
        return CAMERA_CONTROLLER;
    }

    static CompanionClientSync getCompanionSync() {
        return COMPANION_SYNC;
    }

    static CompanionHudSnapshot getCurrentCompanionSnapshot() {
        return currentSnapshot;
    }

    static CompanionHudSnapshot refreshCompanionSnapshot() {
        return refreshCompanionSnapshot(Minecraft.getInstance());
    }

    private static CompanionHudSnapshot refreshCompanionSnapshot(Minecraft mc) {
        SessionContext session = VIEW_STATE.getCurrentSession().orElse(null);
        CompanionHudSnapshot snapshot = CompanionClientSync.captureSnapshot(mc, session);
        currentSnapshot = snapshot;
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
            mc.setScreen(new AriaSettingsScreen(parent, cloudConfigPort));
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
        }
        LocalPlayer player = mc.player;
        boolean playerAlive = player != null && level != null && player.isAlive() && !player.isRemoved();
        boolean explicitPending = VIEW_STATE.isExplicitQuestionPending();
        boolean needsSnapshot = mc.screen instanceof AriaDialogueScreen
                || CAMERA_CONTROLLER.isActive()
                || explicitPending
                || COMPANION_SYNC.isThinkingActive();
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
            COMPANION_SYNC.onLevelUnloadEvent(event, CAMERA_CONTROLLER);
            CompanionHudSnapshot prev = currentSnapshot;
            currentSnapshot = CompanionHudSnapshot.absent(prev.characterId(), prev.displayName());
        });
    }

    static void onClientPlayerClone(ClientPlayerNetworkEvent.Clone event) {
        runOnClientThread(() -> {
            CAMERA_CONTROLLER.clear();
            if (event == null) {
                COMPANION_SYNC.onPlayerClone(null, null, true);
                return;
            }
            LocalPlayer oldPlayer = event.getOldPlayer();
            LocalPlayer newPlayer = event.getNewPlayer();
            String oldDim = oldPlayer != null ? dimensionIdOf(oldPlayer.level()) : null;
            String newDim = newPlayer != null ? dimensionIdOf(newPlayer.level()) : null;
            boolean oldDead = oldPlayer != null && (!oldPlayer.isAlive() || oldPlayer.isDeadOrDying());
            COMPANION_SYNC.onPlayerClone(oldDim, newDim, oldDead);
        });
    }

    static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        runOnClientThread(() -> {
            CAMERA_CONTROLLER.clear();
            currentSnapshot = CompanionHudSnapshot.absentDefault();
            VIEW_STATE.onSessionChanged(null);
            OVERHEAD_BUBBLE_STATE.clear();
            COMPANION_SYNC.onClientLogout();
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

    private static String dimensionIdOf(Level level) {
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
        public void onSessionChanged(SessionContext newSession) {
            runOnClientThread(() -> {
                if (newSession == null) {
                    CAMERA_CONTROLLER.clear();
                    currentSnapshot = CompanionHudSnapshot.absentDefault();
                } else {
                    currentSnapshot = CompanionClientSync.captureSnapshot(Minecraft.getInstance(), newSession);
                }
                delegate.onSessionChanged(newSession);
                if (newSession != null) {
                    delegate.setActiveSpeakerName(currentSnapshot.displayName());
                }
            });
        }
    }
}
