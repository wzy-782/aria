package com.aria.companion.game;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.AriaHttpClient;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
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
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(configManager, "configManager");
        if (config.runtimeMode().isNativeJava()) {
            return new AriaBridgeService(configManager.createRuntime());
        }
        return new AriaBridgeService(new AriaHttpClient(config));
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
            bridgeService = createBridgeService(config, getOrCreateCloudConfigManager());
            if (rawUiCallback != null) {
                bridgeService.setUiCallback(wrapUiCallback(rawUiCallback));
            }
        }
        return bridgeService;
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
