package com.aria.companion.game;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.AriaHttpClient;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.runtime.JavaTurnRuntime;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import net.neoforged.bus.api.IEventBus;

/**
 * Common-side registration hooks for Lead to call from AriaMod.java.
 * Strictly isolated from client-only Minecraft classes so dedicated servers and common init
 * never touch net.minecraft.client.*.
 */
public final class McRegistrationHooks {
    private static final AtomicBoolean COMMON_REGISTERED = new AtomicBoolean(false);

    private static volatile AriaBridgeService bridgeService;
    private static volatile GameEventCapture eventCapture;
    private static volatile Runnable dialogueOpenHandler = () -> {};
    private static volatile BiConsumer<String, Long> clientBubbleListener = (text, durationMs) -> {};
    private static volatile DialogueUiCallback rawUiCallback;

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
        AriaBridgeService service = getOrCreateBridgeService();
        GameEventCapture capture = new GameEventCapture(service);
        capture.register(gameEventBus);
        eventCapture = capture;
    }

    /**
     * Stateless production factory wiring AriaBridgeService for the configured {@link AriaConfig#runtimeMode()}.
     * Pure-Java modes ({@code JAVA_OFFLINE_TEST}, {@code JAVA_LIVE}) instantiate {@link JavaTurnRuntime}
     * directly with zero {@link AriaHttpClient} or Python/Node dependencies.
     */
    public static AriaBridgeService createBridgeService(AriaConfig config) {
        Objects.requireNonNull(config, "config");
        if (config.runtimeMode().isNativeJava()) {
            JavaTurnRuntime runtime = JavaTurnRuntime.fromMode(config.runtimeMode(), config.requestTimeoutMs());
            return new AriaBridgeService(runtime);
        }
        return new AriaBridgeService(new AriaHttpClient(config));
    }

    public static synchronized AriaBridgeService getOrCreateBridgeService() {
        if (bridgeService == null) {
            bridgeService = createBridgeService(AriaConfig.fromEnvironment());
            if (rawUiCallback != null) {
                bridgeService.setUiCallback(wrapUiCallback(rawUiCallback));
            }
        }
        return bridgeService;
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
        };
    }
}
