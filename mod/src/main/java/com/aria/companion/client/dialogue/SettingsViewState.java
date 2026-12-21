package com.aria.companion.client.dialogue;

import com.aria.companion.external.ExternalKnowledgeSettings;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

/**
 * Pure Java, Minecraft-independent state machine for Aria's in-game cloud LLM settings screen.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>NEVER imports {@code net.minecraft.*} so every branch is 100% unit-testable under JUnit 5.</li>
 *   <li>NEVER auto-triggers {@link CloudConfigPort#testConnectionAsync} on construction or screen open.</li>
 *   <li>NEVER loads, retains, logs, or echoes back raw stored API keys from the backend port.</li>
 *   <li>Masks typed API keys by default ({@code maskApiKey = true}) and wipes transient input buffers
 *       on save, clear, endpoint change, or {@link #dispose()}.</li>
 *   <li>Detects normalized endpoint changes and prevents forwarding a previously bound key to a new URL.</li>
 * </ul>
 */
public final class SettingsViewState {
    public static final int MAX_API_KEY_LENGTH = 512;
    public static final char MASK_CHAR = '\u2022';
    public static final String ENDPOINT_CHANGED_WARNING_ZH =
            "接口地址已变更：原地址绑定的 API Key 不会自动转发，请为新地址重新输入密钥。";
    public static final String CLEARED_NOTICE_ZH = "已清除本次会话 API Key 并重置默认配置。";
    public static final String AMBIENT_INFERENCE_DISCLOSURE_ZH =
            "环境观察说明：按事件触发，并非定时轮询。仅在进入新群系或维度、踏入结构或看见刷怪笼、首次遇到陌生模组方块或生物、或真实战斗结束后触发；挂机站立、捡取物品和破坏原版方块均为 0 次调用。启用云端后，仅向所配置的云端模型发送简短事实摘要（不含坐标、背包或聊天），可能消耗 Token。常规冷却 100 秒（群系或维度提示后，高优先级的结构、刷怪笼或战后事件最快 25 秒可触发），默认上限每小时 18 次（硬上限 24 次）。可随时通过上方「免打扰」开关或 /aria mute 关闭，与「联网查阅官方文档」相互独立。";
    public static final String EXTERNAL_KNOWLEDGE_DISCLOSURE_ZH =
            "隐私说明：仅发送模组名、物品名与问题关键词至 Modrinth、GitHub、Minecraft Wiki 及模组官方文档站；绝不发送背包、坐标或账号信息。";

    static final int[] MAX_OUTPUT_TOKEN_STEPS = {512, 1024, 2048, 4096, 8192, 16384};
    static final int[] TIMEOUT_MS_STEPS = {15_000, 30_000, 45_000, 60_000, 90_000, 120_000};

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{6,}");
    private static final Pattern SK_KEY_PATTERN =
            Pattern.compile("\\bsk-[A-Za-z0-9_-]{6,}\\b");
    private static final Pattern HEADER_SECRET_PATTERN =
            Pattern.compile("(?i)(x-aria-token|authorization)\\s*[:=]\\s*\\S+");

    public enum StatusTone {
        INFO,
        SUCCESS,
        WARNING,
        ERROR
    }

    private CloudProviderPreset providerPreset = CloudProviderPreset.OPENAI;
    private String baseUrl = CloudProviderPreset.OPENAI.defaultBaseUrl();
    private String modelId = CloudProviderPreset.OPENAI.defaultModelId();
    private int timeoutMs = CloudProviderConfig.DEFAULT_TIMEOUT_MS;
    private int maxOutputTokens = CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS;

    // Transient in-memory input only; NEVER pre-populated with backend secrets.
    private String apiKeyInput = "";
    private boolean maskApiKey = true;
    private boolean clearKeyRequested = false;

    private boolean hasStoredCredentialForCurrentEndpoint = false;
    private String storedCredentialMaskedPreview = "";
    private String credentialBoundEndpointKey = "";
    private CredentialStorageMode credentialStorageMode = CredentialStorageMode.SESSION_ONLY;
    private NativeRuntimeMode runtimeMode = NativeRuntimeMode.JAVA_LIVE;
    private ConnectionState connectionState = ConnectionState.OFFLINE;
    private String portStatusDetail = "";

    private String lastEditedEndpointKey =
            CloudProviderConfig.normalizeEndpointBindingKey(CloudProviderPreset.OPENAI.defaultBaseUrl());
    private boolean endpointChangedWarning = false;
    private String endpointWarningMessage = "";

    private boolean testing = false;
    private boolean disposed = false;
    private long activeTestSeq = 0L;

    private String statusMessage = "";
    private StatusTone statusTone = StatusTone.INFO;
    private CloudConnectionTestResult lastTestResult = null;
    private Runnable changeListener;

    public SettingsViewState() {
        refreshEndpointBindingState();
    }

    public SettingsViewState(CloudConfigPort port) {
        loadFromPort(port);
    }

    public void setChangeListener(Runnable changeListener) {
        this.changeListener = changeListener;
    }

    /**
     * Loads non-secret provider configuration and credential binding status from {@code port}.
     * Never retrieves raw keys and never invokes {@link CloudConfigPort#testConnectionAsync}.
     */
    public void loadFromPort(CloudConfigPort port) {
        this.disposed = false;
        this.activeTestSeq++;
        this.testing = false;
        this.apiKeyInput = "";
        this.maskApiKey = true;
        this.clearKeyRequested = false;
        this.lastTestResult = null;

        if (port == null) {
            CloudProviderConfig defaults = CloudProviderConfig.defaults();
            applyConfigFields(defaults);
            this.runtimeMode = NativeRuntimeMode.JAVA_LIVE;
            this.credentialStorageMode = CredentialStorageMode.SESSION_ONLY;
            this.credentialBoundEndpointKey = "";
            this.hasStoredCredentialForCurrentEndpoint = false;
            this.storedCredentialMaskedPreview = "";
            this.connectionState = ConnectionState.OFFLINE;
            this.portStatusDetail = "";
            this.statusTone = StatusTone.WARNING;
            this.statusMessage = "云端配置服务尚未初始化，当前仅可预览设置。";
            refreshEndpointBindingState();
            notifyChanged();
            return;
        }

        syncNonSecretStateFromPort(port);
        this.statusTone = StatusTone.INFO;
        this.statusMessage = "";
        notifyChanged();
    }

    public CloudProviderPreset getProviderPreset() {
        return providerPreset;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getModelId() {
        return modelId;
    }

    public String getModelIdHint() {
        CloudProviderPreset preset = this.providerPreset;
        if (preset != null && preset.defaultModelId() != null && !preset.defaultModelId().isBlank()) {
            return preset.defaultModelId();
        }
        return CloudProviderPreset.OPENAI.defaultModelId();
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public String getApiKeyInput() {
        return apiKeyInput;
    }

    public boolean isMaskApiKey() {
        return maskApiKey;
    }

    public boolean isClearKeyRequested() {
        return clearKeyRequested;
    }

    public boolean hasStoredCredentialForCurrentEndpoint() {
        return hasStoredCredentialForCurrentEndpoint;
    }

    public String getStoredCredentialMaskedPreview() {
        return storedCredentialMaskedPreview;
    }

    public String getCredentialBoundEndpointKey() {
        return credentialBoundEndpointKey;
    }

    public CredentialStorageMode getCredentialStorageMode() {
        return credentialStorageMode;
    }

    public NativeRuntimeMode getRuntimeMode() {
        return runtimeMode;
    }

    public ConnectionState getConnectionState() {
        return connectionState;
    }

    public String getPortStatusDetail() {
        return portStatusDetail;
    }

    public boolean isEndpointChangedWarning() {
        return endpointChangedWarning;
    }

    public String getEndpointWarningMessage() {
        return endpointWarningMessage;
    }

    public boolean isTesting() {
        return testing;
    }

    public boolean isDisposed() {
        return disposed;
    }

    public String getStatusMessage() {
        return statusMessage;
    }

    public StatusTone getStatusTone() {
        return statusTone;
    }

    public CloudConnectionTestResult getLastTestResult() {
        return lastTestResult;
    }

    /**
     * Explicit Simplified Chinese explanation distinguishing temporary in-memory session keys
     * from locally persisted non-secret provider configuration.
     */
    public String getStoragePolicyDescriptionZh() {
        CredentialStorageMode mode = this.credentialStorageMode != null
                ? this.credentialStorageMode
                : CredentialStorageMode.SESSION_ONLY;
        return "密钥存储：" + mode.descriptionZh()
                + "；非敏感的服务商、接口地址与模型名称保存在本地客户端配置。";
    }

    public String getCredentialStatusSummaryZh() {
        if (hasStoredCredentialForCurrentEndpoint) {
            if (!storedCredentialMaskedPreview.isEmpty()) {
                return "当前接口密钥：已绑定本次会话密钥（" + storedCredentialMaskedPreview + "）";
            }
            return "当前接口密钥：已绑定本次会话 API Key";
        }
        if (endpointChangedWarning) {
            return "当前接口密钥：接口地址已变更，尚未为新地址绑定密钥";
        }
        return "当前接口密钥：尚未填写 API Key";
    }

    public String getDisplayApiKey() {
        return maskApiKey ? formatMaskedKey(apiKeyInput) : apiKeyInput;
    }

    public boolean isExternalKnowledgeEnabled() {
        return ExternalKnowledgeSettings.isEffectivelyEnabledShared();
    }

    public boolean isExternalKnowledgePlayerPreferenceEnabled() {
        return ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared();
    }

    public boolean isExternalKnowledgeOverridden() {
        return ExternalKnowledgeSettings.isOverriddenByEnvironmentOrPropertyShared();
    }

    public boolean toggleExternalKnowledgeEnabled() {
        if (ExternalKnowledgeSettings.isOverriddenByEnvironmentOrPropertyShared()) {
            return ExternalKnowledgeSettings.isEffectivelyEnabledShared();
        }
        boolean next = !ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared();
        ExternalKnowledgeSettings.setPlayerPreferenceEnabledShared(next);
        notifyChanged();
        return ExternalKnowledgeSettings.isEffectivelyEnabledShared();
    }

    public boolean setExternalKnowledgeEnabled(boolean enabled) {
        if (ExternalKnowledgeSettings.isOverriddenByEnvironmentOrPropertyShared()) {
            return ExternalKnowledgeSettings.isEffectivelyEnabledShared();
        }
        ExternalKnowledgeSettings.setPlayerPreferenceEnabledShared(enabled);
        notifyChanged();
        return ExternalKnowledgeSettings.isEffectivelyEnabledShared();
    }

    public String getExternalKnowledgeToggleLabelKey() {
        boolean enabled = isExternalKnowledgeEnabled();
        if (isExternalKnowledgeOverridden()) {
            return enabled
                    ? "screen.aria.settings.external_knowledge_forced_on"
                    : "screen.aria.settings.external_knowledge_forced_off";
        }
        return enabled
                ? "screen.aria.settings.external_knowledge_on"
                : "screen.aria.settings.external_knowledge_off";
    }

    public String getExternalKnowledgeToggleLabelZh() {
        boolean enabled = isExternalKnowledgeEnabled();
        if (isExternalKnowledgeOverridden()) {
            return enabled ? "已由启动参数启用" : "已由启动参数禁用";
        }
        return enabled ? "已开启" : "已关闭";
    }

    public String getAmbientInferenceDisclosureZh() {
        return AMBIENT_INFERENCE_DISCLOSURE_ZH;
    }

    public String getExternalKnowledgeDisclosureZh() {
        return EXTERNAL_KNOWLEDGE_DISCLOSURE_ZH;
    }

    public static String formatMaskedKey(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int codePoints = raw.codePointCount(0, raw.length());
        return String.valueOf(MASK_CHAR).repeat(codePoints);
    }

    public boolean toggleMaskApiKey() {
        this.maskApiKey = !this.maskApiKey;
        notifyChanged();
        return this.maskApiKey;
    }

    public void setMaskApiKey(boolean mask) {
        if (this.maskApiKey != mask) {
            this.maskApiKey = mask;
            notifyChanged();
        }
    }

    public void setClearKeyRequested(boolean clearKeyRequested) {
        this.clearKeyRequested = clearKeyRequested;
        if (clearKeyRequested) {
            this.apiKeyInput = "";
            this.maskApiKey = true;
        }
        notifyChanged();
    }

    public void selectPreset(CloudProviderPreset preset) {
        CloudProviderPreset target = preset == null ? CloudProviderPreset.OPENAI : preset;
        if (target == this.providerPreset) {
            return;
        }
        String previousEndpointKey = this.lastEditedEndpointKey;
        this.providerPreset = target;
        if (target.usesCustomEndpoint()) {
            if (isBuiltInPresetBaseUrl(this.baseUrl)) {
                this.baseUrl = "";
            }
            if (isBuiltInPresetModelId(this.modelId)) {
                this.modelId = "";
            }
        } else {
            this.baseUrl = target.defaultBaseUrl();
            this.modelId = target.defaultModelId();
        }
        onEndpointPossiblyChanged(previousEndpointKey);
        notifyChanged();
    }

    public CloudProviderPreset cyclePreset() {
        CloudProviderPreset next = this.providerPreset.next();
        selectPreset(next);
        return this.providerPreset;
    }

    public void setBaseUrl(String rawBaseUrl) {
        String sanitized = sanitizeInlineInput(rawBaseUrl, CloudProviderConfig.MAX_URL_LENGTH);
        if (Objects.equals(this.baseUrl, sanitized)) {
            return;
        }
        String previousEndpointKey = this.lastEditedEndpointKey;
        this.baseUrl = sanitized;
        onEndpointPossiblyChanged(previousEndpointKey);
        notifyChanged();
    }

    public void setModelId(String rawModelId) {
        String sanitized = sanitizeInlineInput(rawModelId, CloudProviderConfig.MAX_MODEL_ID_LENGTH);
        if (Objects.equals(this.modelId, sanitized)) {
            return;
        }
        this.modelId = sanitized;
        notifyChanged();
    }

    public void setTimeoutMs(int timeoutMs) {
        int clamped = Math.max(
                CloudProviderConfig.MIN_TIMEOUT_MS,
                Math.min(CloudProviderConfig.MAX_TIMEOUT_MS, timeoutMs <= 0
                        ? CloudProviderConfig.DEFAULT_TIMEOUT_MS
                        : timeoutMs));
        if (this.timeoutMs != clamped) {
            this.timeoutMs = clamped;
            notifyChanged();
        }
    }

    public void setMaxOutputTokens(int maxOutputTokens) {
        int clamped = Math.max(
                CloudProviderConfig.MIN_MAX_OUTPUT_TOKENS,
                Math.min(CloudProviderConfig.MAX_MAX_OUTPUT_TOKENS, maxOutputTokens <= 0
                        ? CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS
                        : maxOutputTokens));
        if (this.maxOutputTokens != clamped) {
            this.maxOutputTokens = clamped;
            notifyChanged();
        }
    }

    public int cycleTimeoutMs() {
        setTimeoutMs(nextCycleStep(
                this.timeoutMs,
                TIMEOUT_MS_STEPS,
                CloudProviderConfig.MIN_TIMEOUT_MS,
                CloudProviderConfig.MAX_TIMEOUT_MS));
        return this.timeoutMs;
    }

    public int cycleMaxOutputTokens() {
        setMaxOutputTokens(nextCycleStep(
                this.maxOutputTokens,
                MAX_OUTPUT_TOKEN_STEPS,
                CloudProviderConfig.MIN_MAX_OUTPUT_TOKENS,
                CloudProviderConfig.MAX_MAX_OUTPUT_TOKENS));
        return this.maxOutputTokens;
    }

    static int nextCycleStep(int current, int[] steps, int min, int max) {
        int firstAllowed = -1;
        for (int step : steps) {
            if (step < min || step > max) {
                continue;
            }
            if (firstAllowed < 0) {
                firstAllowed = step;
            }
            if (step > current) {
                return step;
            }
        }
        return firstAllowed >= 0 ? firstAllowed : Math.max(min, Math.min(max, current));
    }

    static String formatTimeoutSeconds(int timeoutMs) {
        if (timeoutMs % 1_000 == 0) {
            return Integer.toString(timeoutMs / 1_000);
        }
        return BigDecimal.valueOf(timeoutMs, 3).stripTrailingZeros().toPlainString();
    }

    public void setApiKeyInput(String rawApiKey) {
        String cleaned = stripLineBreaksAndControl(rawApiKey, MAX_API_KEY_LENGTH);
        if (Objects.equals(this.apiKeyInput, cleaned)) {
            return;
        }
        this.apiKeyInput = cleaned;
        if (!cleaned.isBlank()) {
            this.clearKeyRequested = false;
        }
        notifyChanged();
    }

    public CloudProviderConfig buildCandidateConfig() {
        return new CloudProviderConfig(
                this.providerPreset,
                this.baseUrl,
                this.modelId,
                this.timeoutMs,
                this.maxOutputTokens);
    }

    public Optional<String> validateCandidate() {
        return buildCandidateConfig().validateForLiveCall();
    }

    /**
     * Validates and saves non-secret configuration (plus optional session-only key for the current endpoint).
     * Never forwards an older endpoint's stored key to a different endpoint.
     */
    public boolean save(CloudConfigPort port) {
        if (port == null) {
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = "云端配置服务尚未初始化，无法保存配置。";
            notifyChanged();
            return false;
        }

        CloudProviderConfig candidate = buildCandidateConfig();
        Optional<String> validationError = candidate.validateForLiveCall();
        if (validationError.isPresent()) {
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = validationError.get();
            notifyChanged();
            return false;
        }

        // Invalidate any in-flight test against pre-save edits.
        this.activeTestSeq++;
        this.testing = false;

        String trimmedKey = this.apiKeyInput == null ? "" : this.apiKeyInput.trim();
        String keyToSubmit = trimmedKey.isEmpty() ? null : trimmedKey;
        boolean shouldClearKey = this.clearKeyRequested && keyToSubmit == null;

        try {
            port.saveConfiguration(candidate, keyToSubmit, shouldClearKey);
        } catch (RuntimeException ex) {
            String safeDetail = sanitizeUiMessage(ex.getMessage(), trimmedKey);
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = safeDetail.isEmpty()
                    ? "保存配置失败，请检查输入后重试。"
                    : "保存配置失败：" + safeDetail;
            notifyChanged();
            return false;
        }

        // Immediately wipe transient plaintext key buffer and restore default mask.
        this.apiKeyInput = "";
        this.maskApiKey = true;
        this.clearKeyRequested = false;

        syncNonSecretStateFromPort(port);

        if (this.hasStoredCredentialForCurrentEndpoint) {
            this.statusTone = StatusTone.SUCCESS;
            if (keyToSubmit != null) {
                this.statusMessage = "已保存配置与本次会话 API Key（仅内存暂存）。";
            } else {
                this.statusMessage = "已保存配置，继续使用当前接口已绑定的会话 API Key。";
            }
        } else {
            this.statusTone = StatusTone.WARNING;
            this.statusMessage = "已保存配置，当前接口地址尚未填写 API Key。";
        }

        notifyChanged();
        return true;
    }

    /**
     * Clears session-only API key and resets non-secret provider config to defaults.
     */
    public boolean clear(CloudConfigPort port) {
        this.activeTestSeq++;
        this.testing = false;
        this.apiKeyInput = "";
        this.maskApiKey = true;
        this.clearKeyRequested = false;
        this.lastTestResult = null;

        if (port != null) {
            try {
                port.clearConfiguration();
            } catch (RuntimeException ex) {
                String safeDetail = sanitizeUiMessage(ex.getMessage());
                this.statusTone = StatusTone.ERROR;
                this.statusMessage = safeDetail.isEmpty()
                        ? "清除配置失败，请稍后重试。"
                        : "清除配置失败：" + safeDetail;
                notifyChanged();
                return false;
            }
            syncNonSecretStateFromPort(port);
        } else {
            applyConfigFields(CloudProviderConfig.defaults());
            this.credentialBoundEndpointKey = "";
            this.hasStoredCredentialForCurrentEndpoint = false;
            this.storedCredentialMaskedPreview = "";
            refreshEndpointBindingState();
        }

        this.statusTone = StatusTone.INFO;
        this.statusMessage = CLEARED_NOTICE_ZH;
        notifyChanged();
        return true;
    }

    /**
     * Explicitly tests connectivity against the candidate configuration.
     * Must ONLY be triggered by an explicit player click on "测试连接".
     *
     * @return {@code true} if an asynchronous connection test was dispatched; {@code false} if blocked
     *         locally (already testing, disposed, invalid config, or missing endpoint-bound key).
     */
    public boolean testConnection(CloudConfigPort port, Executor uiExecutor) {
        if (this.disposed || this.testing) {
            return false;
        }
        if (port == null) {
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = "云端配置服务尚未初始化，无法测试连接。";
            notifyChanged();
            return false;
        }

        CloudProviderConfig candidate = buildCandidateConfig();
        Optional<String> validationError = candidate.validateForLiveCall();
        if (validationError.isPresent()) {
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = validationError.get();
            this.lastTestResult = CloudConnectionTestResult.failure(
                    CloudErrorCategory.INVALID_CONFIGURATION, validationError.get(), 0L);
            notifyChanged();
            return false;
        }

        String trimmedKey = this.apiKeyInput == null ? "" : this.apiKeyInput.trim();
        boolean hasBoundKeyForCandidate = hasBoundCredentialForCandidate(port, candidate);

        if (trimmedKey.isEmpty() && !hasBoundKeyForCandidate) {
            String msg = this.endpointChangedWarning
                    ? ENDPOINT_CHANGED_WARNING_ZH
                    : "当前接口地址尚未填写 API Key，请先输入密钥后再测试连接。";
            this.statusTone = StatusTone.WARNING;
            this.statusMessage = msg;
            this.lastTestResult = CloudConnectionTestResult.failure(
                    CloudErrorCategory.MISSING_CREDENTIALS, msg, 0L);
            notifyChanged();
            return false;
        }

        this.testing = true;
        long testSeq = ++this.activeTestSeq;
        this.lastTestResult = null;
        this.statusTone = StatusTone.INFO;
        this.statusMessage = "正在测试云端连接…";
        notifyChanged();

        String candidateKeyArg = trimmedKey.isEmpty() ? null : trimmedKey;
        Executor executor = uiExecutor != null ? uiExecutor : Runnable::run;

        CompletableFuture<CloudConnectionTestResult> future;
        try {
            future = port.testConnectionAsync(candidate, candidateKeyArg);
        } catch (RuntimeException ex) {
            this.testing = false;
            String safeMsg = sanitizeUiMessage(ex.getMessage(), candidateKeyArg);
            String finalMsg = safeMsg.isEmpty()
                    ? CloudErrorCategory.NETWORK_ERROR.defaultUserMessageZh()
                    : formatFailureMessage(CloudErrorCategory.NETWORK_ERROR, safeMsg);
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = finalMsg;
            this.lastTestResult = CloudConnectionTestResult.failure(
                    CloudErrorCategory.NETWORK_ERROR, finalMsg, 0L);
            notifyChanged();
            return false;
        }

        if (future == null) {
            this.testing = false;
            String msg = "连接测试未返回有效结果，请稍后重试。";
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = msg;
            this.lastTestResult = CloudConnectionTestResult.failure(
                    CloudErrorCategory.PROVIDER_ERROR, msg, 0L);
            notifyChanged();
            return false;
        }

        future.whenComplete((result, throwable) -> executor.execute(() -> {
            if (this.disposed || testSeq != this.activeTestSeq) {
                return;
            }
            this.testing = false;
            applyTestCompletion(candidate, result, throwable, candidateKeyArg);
            notifyChanged();
        }));

        return true;
    }

    /**
     * Disposes the screen view state on close: clears transient plaintext API key memory,
     * restores default masking, invalidates in-flight callbacks, and detaches listeners.
     */
    public void dispose() {
        this.disposed = true;
        this.activeTestSeq++;
        if (this.testing) {
            this.statusMessage = "";
        }
        this.testing = false;
        this.apiKeyInput = "";
        this.maskApiKey = true;
        this.clearKeyRequested = false;
        this.changeListener = null;
    }

    /**
     * Re-activates a disposed view state when returning from a child screen.
     * Keeps transient API key input empty and masked, preserves unsaved non-secret fields,
     * and never triggers {@link CloudConfigPort#testConnectionAsync}.
     */
    public void reopen() {
        this.disposed = false;
        this.apiKeyInput = "";
        this.maskApiKey = true;
    }

    @Override
    public String toString() {
        return "SettingsViewState{"
                + "providerPreset=" + providerPreset
                + ", baseUrl='" + baseUrl + '\''
                + ", modelId='" + modelId + '\''
                + ", timeoutMs=" + timeoutMs
                + ", hasStoredCredentialForCurrentEndpoint=" + hasStoredCredentialForCurrentEndpoint
                + ", apiKeyInputPresent=" + (apiKeyInput != null && !apiKeyInput.isEmpty())
                + ", maskApiKey=" + maskApiKey
                + ", endpointChangedWarning=" + endpointChangedWarning
                + ", testing=" + testing
                + ", disposed=" + disposed
                + '}';
    }

    private void syncNonSecretStateFromPort(CloudConfigPort port) {
        CloudProviderConfig cfg = port.currentConfig();
        applyConfigFields(cfg != null ? cfg : CloudProviderConfig.defaults());

        NativeRuntimeMode mode = port.runtimeMode();
        this.runtimeMode = mode != null ? mode : NativeRuntimeMode.JAVA_LIVE;

        CredentialStorageMode storageMode = port.credentialStorageMode();
        this.credentialStorageMode = storageMode != null ? storageMode : CredentialStorageMode.SESSION_ONLY;

        String rawBoundKey = safeTrim(port.credentialBoundEndpointKey());
        String boundKey = rawBoundKey.isEmpty()
                ? ""
                : CloudProviderConfig.normalizeEndpointBindingKey(rawBoundKey);
        boolean hasForCurrent = port.hasCredentialFor(this.baseUrl);
        if (boundKey.isEmpty() && (hasForCurrent || port.hasCredentialForCurrentEndpoint())) {
            boundKey = CloudProviderConfig.normalizeEndpointBindingKey(this.baseUrl);
            hasForCurrent = true;
        }
        this.credentialBoundEndpointKey = boundKey;
        this.hasStoredCredentialForCurrentEndpoint = hasForCurrent
                && !boundKey.isEmpty()
                && Objects.equals(boundKey, this.lastEditedEndpointKey);

        this.storedCredentialMaskedPreview = this.hasStoredCredentialForCurrentEndpoint
                ? sanitizeMaskedPreview(port.maskedCredentialPreview(this.baseUrl))
                : "";

        ConnectionState state = port.currentConnectionState();
        this.connectionState = state != null ? state : ConnectionState.OFFLINE;
        this.portStatusDetail = sanitizeUiMessage(port.currentStatusDetail());
        refreshEndpointBindingState();
    }

    private void applyConfigFields(CloudProviderConfig cfg) {
        this.providerPreset = cfg.providerPreset();
        this.baseUrl = cfg.baseUrl();
        this.modelId = cfg.modelId();
        this.timeoutMs = cfg.timeoutMs();
        this.maxOutputTokens = cfg.maxOutputTokens();
        this.lastEditedEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(this.baseUrl);
    }

    private void onEndpointPossiblyChanged(String previousEndpointKey) {
        String currentEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(this.baseUrl);
        this.lastEditedEndpointKey = currentEndpointKey;
        if (!Objects.equals(previousEndpointKey, currentEndpointKey)) {
            // Never carry an unsaved key typed for a previous endpoint over to a new endpoint.
            this.apiKeyInput = "";
            this.maskApiKey = true;
            this.clearKeyRequested = false;
        }
        refreshEndpointBindingState();
    }

    private void refreshEndpointBindingState() {
        String currentEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(this.baseUrl);
        this.lastEditedEndpointKey = currentEndpointKey;
        if (this.credentialBoundEndpointKey.isEmpty()) {
            this.hasStoredCredentialForCurrentEndpoint = false;
            this.endpointChangedWarning = false;
            this.endpointWarningMessage = "";
            return;
        }

        boolean matchesBound = Objects.equals(currentEndpointKey, this.credentialBoundEndpointKey);
        this.hasStoredCredentialForCurrentEndpoint = matchesBound;
        if (matchesBound) {
            this.endpointChangedWarning = false;
            this.endpointWarningMessage = "";
        } else {
            this.endpointChangedWarning = true;
            this.endpointWarningMessage = ENDPOINT_CHANGED_WARNING_ZH;
        }
    }

    private boolean hasBoundCredentialForCandidate(CloudConfigPort port, CloudProviderConfig candidate) {
        String candidateKey = candidate.endpointBindingKey();
        if (candidateKey.isEmpty()) {
            return false;
        }
        if (!this.credentialBoundEndpointKey.isEmpty()
                && !Objects.equals(candidateKey, this.credentialBoundEndpointKey)) {
            return false;
        }
        return port.hasCredentialFor(candidate.baseUrl());
    }

    private void applyTestCompletion(
            CloudProviderConfig candidate,
            CloudConnectionTestResult result,
            Throwable throwable,
            String secretToRedact) {
        if (throwable != null) {
            Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                    ? throwable.getCause()
                    : throwable;
            CloudErrorCategory category = (cause instanceof NativeTurnException nte)
                    ? CloudErrorCategory.fromErrorCode(nte.errorCode())
                    : CloudErrorCategory.NETWORK_ERROR;
            String rawMsg = (cause instanceof NativeTurnException nte)
                    ? nte.userMessage()
                    : cause.getMessage();
            String safeMsg = sanitizeUiMessage(rawMsg, secretToRedact);
            if (safeMsg.isEmpty()) {
                safeMsg = category.defaultUserMessageZh();
            }
            String formatted = formatFailureMessage(category, safeMsg);
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = formatted;
            this.lastTestResult = CloudConnectionTestResult.failure(category, formatted, 0L);
            return;
        }

        if (result == null) {
            String msg = formatFailureMessage(
                    CloudErrorCategory.EMPTY_RESPONSE,
                    CloudErrorCategory.EMPTY_RESPONSE.defaultUserMessageZh());
            this.statusTone = StatusTone.ERROR;
            this.statusMessage = msg;
            this.lastTestResult = CloudConnectionTestResult.failure(
                    CloudErrorCategory.EMPTY_RESPONSE, msg, 0L);
            return;
        }

        if (result.success()) {
            String resolvedModel = sanitizeUiMessage(
                    (result.resolvedModel() == null || result.resolvedModel().isBlank())
                            ? candidate.modelId()
                            : result.resolvedModel(),
                    secretToRedact);
            StringBuilder sb = new StringBuilder();
            sb.append("连接成功（").append(Math.max(0L, result.latencyMs())).append(" ms");
            if (!resolvedModel.isEmpty()) {
                sb.append("，模型：").append(resolvedModel);
            }
            String usageSummary = formatUsageSummary(result.usage());
            if (!usageSummary.isEmpty()) {
                sb.append("，").append(usageSummary);
            }
            sb.append("）");
            String safeSuccessMsg = sanitizeUiMessage(sb.toString(), secretToRedact);
            this.statusTone = StatusTone.SUCCESS;
            this.statusMessage = safeSuccessMsg;
            this.lastTestResult = CloudConnectionTestResult.ok(
                    safeSuccessMsg, result.latencyMs(), resolvedModel, result.usage());
            return;
        }

        CloudErrorCategory category = result.errorCategory() != null
                ? result.errorCategory()
                : CloudErrorCategory.fromErrorCode(result.errorCode());
        String safeReason = sanitizeUiMessage(result.userMessage(), secretToRedact);
        if (safeReason.isEmpty()) {
            safeReason = category.defaultUserMessageZh();
        }
        String formatted = formatFailureMessage(category, safeReason);
        this.statusTone = StatusTone.ERROR;
        this.statusMessage = formatted;
        this.lastTestResult = CloudConnectionTestResult.failure(category, formatted, result.latencyMs());
    }

    private static String formatUsageSummary(com.aria.companion.protocol.AriaProtocolModels.UsageStats usage) {
        if (usage == null || !usage.providerReported) {
            return "";
        }
        if (usage.totalTokens != null && usage.promptTokens != null && usage.completionTokens != null) {
            return "Token：" + usage.totalTokens
                    + "（输入 " + usage.promptTokens + " / 输出 " + usage.completionTokens + "）";
        }
        if (usage.totalTokens != null) {
            return "Token：" + usage.totalTokens;
        }
        if (usage.promptTokens != null || usage.completionTokens != null) {
            StringBuilder sb = new StringBuilder("Token：");
            boolean first = true;
            if (usage.promptTokens != null) {
                sb.append("输入 ").append(usage.promptTokens);
                first = false;
            }
            if (usage.completionTokens != null) {
                if (!first) {
                    sb.append(" / ");
                }
                sb.append("输出 ").append(usage.completionTokens);
            }
            return sb.toString();
        }
        return "";
    }

    private static String formatFailureMessage(CloudErrorCategory category, String safeReason) {
        CloudErrorCategory effective = category != null ? category : CloudErrorCategory.PROVIDER_ERROR;
        String label = errorCategoryLabelZh(effective);
        return "连接失败 [" + label + "/" + effective.errorCode() + "]：" + safeReason;
    }

    public static String errorCategoryLabelZh(CloudErrorCategory category) {
        if (category == null) {
            return "服务异常";
        }
        return switch (category) {
            case MISSING_CREDENTIALS -> "缺少密钥";
            case AUTHENTICATION_FAILED -> "鉴权失败";
            case RATE_LIMITED -> "触发限流";
            case INVALID_CONFIGURATION -> "配置无效";
            case TIMEOUT -> "请求超时";
            case CANCELLED -> "已取消";
            case NETWORK_ERROR -> "网络错误";
            case PROVIDER_ERROR -> "服务异常";
            case MALFORMED_RESPONSE -> "格式异常";
            case EMPTY_RESPONSE -> "空响应";
            case REQUEST_TOO_LARGE -> "请求过大";
            case RESPONSE_TOO_LARGE -> "响应过大";
        };
    }

    private static boolean isBuiltInPresetBaseUrl(String rawBaseUrl) {
        String key = CloudProviderConfig.normalizeEndpointBindingKey(rawBaseUrl);
        if (key.isEmpty()) {
            return true;
        }
        for (CloudProviderPreset preset : CloudProviderPreset.values()) {
            if (!preset.usesCustomEndpoint()
                    && key.equals(CloudProviderConfig.normalizeEndpointBindingKey(preset.defaultBaseUrl()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBuiltInPresetModelId(String rawModelId) {
        String trimmed = safeTrim(rawModelId);
        if (trimmed.isEmpty()) {
            return true;
        }
        for (CloudProviderPreset preset : CloudProviderPreset.values()) {
            if (!preset.usesCustomEndpoint() && trimmed.equals(preset.defaultModelId())) {
                return true;
            }
        }
        return false;
    }

    private static String sanitizeMaskedPreview(String raw) {
        String singleLine = OverheadBubbleState.sanitizeSingleLine(raw);
        if (singleLine.isEmpty()) {
            return "";
        }
        // Defense in depth: never display an unmasked preview if a port returned raw text.
        if (singleLine.indexOf(MASK_CHAR) < 0 && singleLine.indexOf('*') < 0) {
            return formatMaskedKey(singleLine);
        }
        return redactSecrets(singleLine);
    }

    static String sanitizeUiMessage(String raw, String... extraSecrets) {
        String singleLine = OverheadBubbleState.sanitizeSingleLine(raw);
        if (singleLine.isEmpty()) {
            return "";
        }
        return redactSecrets(singleLine, extraSecrets);
    }

    static String redactSecrets(String text, String... extraSecrets) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String result = text;
        if (extraSecrets != null) {
            for (String secret : extraSecrets) {
                if (secret != null) {
                    String trimmed = secret.trim();
                    if (trimmed.length() >= 4) {
                        result = result.replace(trimmed, "[REDACTED]");
                    }
                }
            }
        }
        result = BEARER_PATTERN.matcher(result).replaceAll("Bearer [REDACTED]");
        result = SK_KEY_PATTERN.matcher(result).replaceAll("[REDACTED]");
        result = HEADER_SECRET_PATTERN.matcher(result).replaceAll("$1: [REDACTED]");
        return result;
    }

    private static String sanitizeInlineInput(String raw, int maxLen) {
        String stripped = stripLineBreaksAndControl(raw, maxLen);
        return stripped;
    }

    private static String stripLineBreaksAndControl(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        for (int i = 0; i < raw.length() && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                continue;
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static String safeTrim(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private void notifyChanged() {
        Runnable listener = this.changeListener;
        if (listener != null) {
            listener.run();
        }
    }
}
