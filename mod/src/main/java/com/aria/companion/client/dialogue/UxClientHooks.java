package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.SessionContext;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Client-only registration entrypoints for Lead to wire into NeoForge client setup.
 * Strictly never referenced from common or dedicated-server initialization paths.
 */
public final class UxClientHooks {
    private static final OverheadBubbleState OVERHEAD_BUBBLE_STATE = new OverheadBubbleState();
    private static final DialogueViewState VIEW_STATE = new DialogueViewState(OVERHEAD_BUBBLE_STATE);
    private static final DialogueUiCallback CLIENT_THREAD_CALLBACK = new ClientThreadUiCallback(VIEW_STATE);
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private static volatile DialogueActionPort actionPort;
    private static volatile CloudConnectionTestResult.CloudConfigPort cloudConfigPort;

    private UxClientHooks() {}

    /**
     * Registers client-only key mappings, client tick handlers, and disconnect cleanup.
     * Call ONLY on {@code Dist.CLIENT} from Lead's client bootstrap.
     */
    public static void registerClient(IEventBus modEventBus) {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        if (modEventBus != null) {
            modEventBus.addListener(AriaClientKeybinds::onRegisterKeyMappings);
        }
        NeoForge.EVENT_BUS.addListener(AriaClientKeybinds::onClientTick);
        NeoForge.EVENT_BUS.addListener(UxClientHooks::onClientLoggingOut);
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
     * Opens Aria's private Chinese dialogue screen safely on the client thread.
     * Safe to call from MC's right-click NPC interaction hook.
     */
    public static void openDialogueScreen() {
        AriaClientKeybinds.openDialogueScreen();
    }

    /**
     * Opens Aria's in-game cloud model settings screen safely on the client thread, returning to
     * {@code parent} when closed. Never triggers any automatic connection test.
     */
    public static void openSettingsScreen(Screen parent) {
        runOnClientThread(() -> {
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
        DialogueActionPort port = actionPort;
        if (port == null) {
            runOnClientThread(() -> VIEW_STATE.addLocalNotice("同伴连接尚未初始化，暂时无法呼唤 Aria。"));
            return false;
        }
        boolean ok;
        try {
            ok = port.summonOrCallCompanion();
        } catch (RuntimeException ex) {
            ok = false;
        }
        if (!ok) {
            runOnClientThread(() -> VIEW_STATE.addLocalNotice("当前无法召唤或呼唤 Aria。"));
        }
        return ok;
    }

    private static void onClientLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        runOnClientThread(() -> {
            VIEW_STATE.onSessionChanged(null);
            OVERHEAD_BUBBLE_STATE.clear();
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
            runOnClientThread(() -> delegate.onSessionChanged(newSession));
        }
    }
}
