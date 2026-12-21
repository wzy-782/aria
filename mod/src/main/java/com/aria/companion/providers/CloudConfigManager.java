package com.aria.companion.providers;

import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages non-secret cloud provider configuration, session-only endpoint-bound credentials,
 * and {@link OpenAiCompatibleCloudProvider} wiring for both the runtime and in-game settings UI.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Persists ONLY non-secret fields ({@code provider_preset}, {@code base_url}, {@code model_id},
 *       {@code timeout_ms}, {@code max_output_tokens}) to an optional local JSON file outside world saves.</li>
 *   <li>NEVER writes API keys or tokens to disk, logs, or exceptions.</li>
 *   <li>NEVER initiates network calls during construction or config loading (zero startup probes).</li>
 *   <li>Wipes prior endpoint credentials whenever the configured endpoint changes without a new key.</li>
 * </ul>
 */
public final class CloudConfigManager implements CloudConnectionTestResult.CloudConfigPort {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.providers.config");
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .create();

    private static final String FIELD_PROVIDER_PRESET = "provider_preset";
    private static final String FIELD_BASE_URL = "base_url";
    private static final String FIELD_MODEL_ID = "model_id";
    private static final String FIELD_TIMEOUT_MS = "timeout_ms";
    private static final String FIELD_MAX_OUTPUT_TOKENS = "max_output_tokens";

    private final Object lock = new Object();
    private final NativeRuntimeMode runtimeMode;
    private final Path nonSecretConfigFile;
    private final SessionCredentialStore credentialStore;
    private final OpenAiCompatibleCloudProvider cloudProvider;

    private volatile CloudProviderConfig currentConfig;
    private volatile CloudConnectionTestResult lastTestResult;
    private volatile String lastTestConfigSignature = "";
    private volatile long lastTestCredentialRevision = 0L;

    public CloudConfigManager(NativeRuntimeMode runtimeMode, Path nonSecretConfigFile) {
        this(runtimeMode, nonSecretConfigFile, new SessionCredentialStore(), null);
    }

    public CloudConfigManager(
            NativeRuntimeMode runtimeMode,
            Path nonSecretConfigFile,
            HttpClient customHttpClient) {
        this(runtimeMode, nonSecretConfigFile, new SessionCredentialStore(), customHttpClient);
    }

    public CloudConfigManager(
            NativeRuntimeMode runtimeMode,
            Path nonSecretConfigFile,
            SessionCredentialStore credentialStore,
            HttpClient customHttpClient) {
        this.runtimeMode = runtimeMode == null ? NativeRuntimeMode.JAVA_LIVE : runtimeMode;
        this.nonSecretConfigFile = nonSecretConfigFile;
        this.credentialStore = Objects.requireNonNull(credentialStore, "credentialStore");
        this.currentConfig = loadNonSecretConfigOrDefaults(nonSecretConfigFile);
        this.cloudProvider = new OpenAiCompatibleCloudProvider(
                this::currentConfig,
                this.credentialStore,
                customHttpClient);
    }

    public static CloudConfigManager forInMemory(NativeRuntimeMode runtimeMode) {
        return new CloudConfigManager(runtimeMode, null);
    }

    public OpenAiCompatibleCloudProvider cloudProvider() {
        return cloudProvider;
    }

    public SessionCredentialStore credentialStore() {
        return credentialStore;
    }

    public Path nonSecretConfigFile() {
        return nonSecretConfigFile;
    }

    /**
     * Convenience factory for Lead wiring in {@code McRegistrationHooks}.
     * Binds dynamic per-turn timeouts to {@link #currentConfig()}.
     */
    public JavaTurnRuntime createRuntime() {
        return switch (runtimeMode) {
            case JAVA_LIVE -> JavaTurnRuntime.forLiveCloud(
                    cloudProvider, () -> currentConfig().timeoutMs(), this::activeApiKeyForRedaction);
            case JAVA_OFFLINE_TEST -> new JavaTurnRuntime(
                    NativeRuntimeMode.JAVA_OFFLINE_TEST,
                    new OfflineTestModelProvider(),
                    () -> currentConfig().timeoutMs());
            case LEGACY_PYTHON_HTTP -> throw new IllegalArgumentException(
                    "CloudConfigManager.createRuntime() only supports native Java modes, got: " + runtimeMode);
        };
    }

    private String activeApiKeyForRedaction() {
        CloudProviderConfig cfg = currentConfig;
        return cfg == null ? null : credentialStore.resolveApiKeyFor(cfg.baseUrl()).orElse(null);
    }

    public void shutdown() {
        credentialStore.clear();
        cloudProvider.shutdown();
    }

    @Override
    public NativeRuntimeMode runtimeMode() {
        return runtimeMode;
    }

    @Override
    public CloudProviderConfig currentConfig() {
        return currentConfig;
    }

    @Override
    public CredentialStorageMode credentialStorageMode() {
        return credentialStore.storageMode();
    }

    @Override
    public boolean hasCredentialForCurrentEndpoint() {
        CloudProviderConfig cfg = currentConfig;
        return cfg != null && credentialStore.hasCredentialFor(cfg.baseUrl());
    }

    @Override
    public boolean hasCredentialFor(String baseUrl) {
        return credentialStore.hasCredentialFor(baseUrl);
    }

    @Override
    public String maskedCredentialPreview(String baseUrl) {
        return credentialStore.maskedPreviewFor(baseUrl);
    }

    @Override
    public String credentialBoundEndpointKey() {
        return credentialStore.boundEndpointKey();
    }

    @Override
    public ConnectionState currentConnectionState() {
        if (runtimeMode == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
            return ConnectionState.CONNECTED_FAKE;
        }
        if (runtimeMode == NativeRuntimeMode.LEGACY_PYTHON_HTTP) {
            return ConnectionState.OFFLINE;
        }
        CloudProviderConfig cfg = currentConfig;
        if (cfg == null || cfg.validateForLiveCall().isPresent()) {
            return ConnectionState.DEGRADED;
        }
        if (!credentialStore.hasCredentialFor(cfg.baseUrl())) {
            return ConnectionState.DEGRADED;
        }
        CloudConnectionTestResult test = matchingLastTestResult(cfg);
        if (test != null && !test.success()) {
            return ConnectionState.DEGRADED;
        }
        return ConnectionState.CONNECTED_LIVE;
    }

    @Override
    public String currentStatusDetail() {
        if (runtimeMode == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
            return "纯 Java 离线测试模式（无外部云端调用）";
        }
        if (runtimeMode == NativeRuntimeMode.LEGACY_PYTHON_HTTP) {
            return "传统 Python 本地回环模式";
        }
        CloudProviderConfig cfg = currentConfig;
        if (cfg == null) {
            return "云端模型配置未初始化";
        }
        Optional<String> validationErr = cfg.validateForLiveCall();
        if (validationErr.isPresent()) {
            return validationErr.get();
        }
        if (!credentialStore.hasCredentialFor(cfg.baseUrl())) {
            return "尚未填写当前接口的 API Key（正式模式不会伪造答复）";
        }
        CloudConnectionTestResult test = matchingLastTestResult(cfg);
        if (test != null && test.userMessage() != null && !test.userMessage().isBlank()) {
            return test.userMessage();
        }
        return "已配置云端接口与本次会话密钥（模型：" + cfg.modelId() + "）";
    }

    @Override
    public void saveConfiguration(CloudProviderConfig config, String newApiKeyOrNull, boolean clearApiKey) {
        Objects.requireNonNull(config, "config");
        synchronized (lock) {
            String trimmedKey = newApiKeyOrNull == null ? "" : newApiKeyOrNull.trim();
            boolean credentialMutated = false;
            if (clearApiKey) {
                credentialStore.clear();
                credentialMutated = true;
            } else if (!trimmedKey.isEmpty()) {
                credentialStore.setSessionCredential(trimmedKey, config.baseUrl());
                credentialMutated = true;
            } else if (!credentialStore.hasCredentialFor(config.baseUrl())) {
                // Endpoint changed without a new API key: wipe old credential so it can never be reused.
                credentialStore.clear();
                credentialMutated = true;
            }

            boolean configChanged = !config.equals(this.currentConfig);
            this.currentConfig = config;
            if (credentialMutated) {
                cloudProvider.clearResponsesOutputCache();
            }
            if (configChanged || credentialMutated) {
                this.lastTestResult = null;
                this.lastTestConfigSignature = "";
                this.lastTestCredentialRevision = 0L;
            }
            writeNonSecretConfigQuietly(config);
        }
    }

    @Override
    public void clearConfiguration() {
        synchronized (lock) {
            credentialStore.clear();
            cloudProvider.clearResponsesOutputCache();
            cloudProvider.clearCapabilityCache();
            this.currentConfig = CloudProviderConfig.defaults();
            this.lastTestResult = null;
            this.lastTestConfigSignature = "";
            this.lastTestCredentialRevision = 0L;
            deleteOrResetNonSecretConfigQuietly(this.currentConfig);
        }
    }

    @Override
    public CompletableFuture<CloudConnectionTestResult> testConnectionAsync(
            CloudProviderConfig candidateConfig, String candidateApiKeyOrNull) {
        final long testedCredentialRevision = candidateConfig == null
                ? 0L
                : credentialStore.matchingRevisionFor(candidateConfig.baseUrl(), candidateApiKeyOrNull);
        return cloudProvider.testConnectionAsync(candidateConfig, candidateApiKeyOrNull)
                .whenComplete((result, err) -> {
                    if (err != null || result == null || candidateConfig == null || testedCredentialRevision <= 0L) {
                        return;
                    }
                    synchronized (lock) {
                        CloudProviderConfig active = this.currentConfig;
                        long activeRevision = active == null ? 0L : credentialStore.revisionFor(active.baseUrl());
                        if (active != null
                                && testedCredentialRevision == activeRevision
                                && signatureFor(candidateConfig).equals(signatureFor(active))) {
                            this.lastTestResult = result;
                            this.lastTestConfigSignature = signatureFor(candidateConfig);
                            this.lastTestCredentialRevision = testedCredentialRevision;
                        }
                    }
                });
    }

    private CloudConnectionTestResult matchingLastTestResult(CloudProviderConfig cfg) {
        CloudConnectionTestResult test = this.lastTestResult;
        if (test == null || cfg == null) {
            return null;
        }
        long currentRevision = credentialStore.revisionFor(cfg.baseUrl());
        if (currentRevision <= 0L || currentRevision != this.lastTestCredentialRevision) {
            return null;
        }
        return signatureFor(cfg).equals(this.lastTestConfigSignature) ? test : null;
    }

    private static String signatureFor(CloudProviderConfig cfg) {
        if (cfg == null) {
            return "";
        }
        return cfg.endpointBindingKey() + "|" + cfg.modelId();
    }

    private static CloudProviderConfig loadNonSecretConfigOrDefaults(Path file) {
        if (file == null || !Files.exists(file)) {
            return CloudProviderConfig.defaults();
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return CloudProviderConfig.defaults();
            }
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                LOGGER.warn("Ignoring non-object Aria cloud config at {}; falling back to defaults.", file);
                return CloudProviderConfig.defaults();
            }
            JsonObject obj = parsed.getAsJsonObject();
            CloudProviderPreset preset = CloudProviderPreset.fromId(readString(obj, FIELD_PROVIDER_PRESET, ""));
            String baseUrl = readString(obj, FIELD_BASE_URL, preset.defaultBaseUrl());
            String modelId = readString(obj, FIELD_MODEL_ID, preset.defaultModelId());
            int timeoutMs = readInt(obj, FIELD_TIMEOUT_MS, CloudProviderConfig.DEFAULT_TIMEOUT_MS);
            int maxOutputTokens = readInt(obj, FIELD_MAX_OUTPUT_TOKENS, CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS);
            return new CloudProviderConfig(preset, baseUrl, modelId, timeoutMs, maxOutputTokens);
        } catch (IOException | JsonParseException | IllegalStateException ex) {
            LOGGER.warn(
                    "Failed to load non-secret Aria cloud config from {}; falling back to defaults ({}).",
                    file,
                    SecretRedactor.redactThrowable(ex));
            return CloudProviderConfig.defaults();
        }
    }

    private void writeNonSecretConfigQuietly(CloudProviderConfig config) {
        if (nonSecretConfigFile == null) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty(FIELD_PROVIDER_PRESET, config.providerPreset().id());
        json.addProperty(FIELD_BASE_URL, config.baseUrl());
        json.addProperty(FIELD_MODEL_ID, config.modelId());
        json.addProperty(FIELD_TIMEOUT_MS, config.timeoutMs());
        json.addProperty(FIELD_MAX_OUTPUT_TOKENS, config.maxOutputTokens());
        String serialized = PRETTY_GSON.toJson(json) + "\n";

        Path parent = nonSecretConfigFile.toAbsolutePath().getParent();
        Path tmpFile = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String tmpName = nonSecretConfigFile.getFileName().toString() + ".tmp." + UUID.randomUUID();
            tmpFile = parent == null ? Path.of(tmpName) : parent.resolve(tmpName);
            Files.writeString(tmpFile, serialized, StandardCharsets.UTF_8);
            try {
                Files.move(tmpFile, nonSecretConfigFile,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, nonSecretConfigFile, StandardCopyOption.REPLACE_EXISTING);
            }
            tmpFile = null;
        } catch (IOException ex) {
            LOGGER.warn(
                    "Failed to persist non-secret Aria cloud config to {} ({}).",
                    nonSecretConfigFile,
                    SecretRedactor.redactThrowable(ex));
        } finally {
            if (tmpFile != null) {
                try {
                    Files.deleteIfExists(tmpFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp file.
                }
            }
        }
    }

    private void deleteOrResetNonSecretConfigQuietly(CloudProviderConfig defaults) {
        if (nonSecretConfigFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(nonSecretConfigFile);
        } catch (IOException ex) {
            LOGGER.warn(
                    "Failed to delete Aria cloud config at {} ({}); rewriting defaults instead.",
                    nonSecretConfigFile,
                    SecretRedactor.redactThrowable(ex));
            writeNonSecretConfigQuietly(defaults);
        }
    }

    private static String readString(JsonObject obj, String key, String fallback) {
        if (!obj.has(key)) {
            return fallback;
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return fallback;
        }
        return el.getAsString();
    }

    private static int readInt(JsonObject obj, String key, int fallback) {
        if (!obj.has(key)) {
            return fallback;
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return fallback;
        }
        try {
            return el.getAsInt();
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
