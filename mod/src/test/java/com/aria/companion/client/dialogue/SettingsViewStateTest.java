package com.aria.companion.client.dialogue;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.external.ExternalKnowledgeSettings;
import com.aria.companion.external.RouteBExternalKnowledgeService;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettingsViewStateTest {

    @AfterEach
    void resetSharedExternalKnowledgeSettings() {
        ExternalKnowledgeSettings.resetSharedForTesting();
    }

    private static final class StubCloudConfigPort implements CloudConfigPort {
        NativeRuntimeMode runtimeMode = NativeRuntimeMode.JAVA_LIVE;
        CloudProviderConfig config = CloudProviderConfig.defaults();
        CredentialStorageMode storageMode = CredentialStorageMode.SESSION_ONLY;
        String storedKey = null;
        String boundEndpointKey = "";
        ConnectionState connectionState = ConnectionState.OFFLINE;
        String statusDetail = "";

        final AtomicInteger testConnectionCalls = new AtomicInteger(0);
        final AtomicInteger saveCalls = new AtomicInteger(0);
        final AtomicInteger clearCalls = new AtomicInteger(0);

        CloudProviderConfig lastSavedConfig;
        String lastSavedKey;
        boolean lastSavedClearFlag;

        CloudProviderConfig lastTestConfig;
        String lastTestCandidateKey;
        final List<CompletableFuture<CloudConnectionTestResult>> pendingTestFutures = new ArrayList<>();
        CompletableFuture<CloudConnectionTestResult> nextTestFuture = null;

        void seedBoundCredential(String baseUrl, String key) {
            this.storedKey = key;
            this.boundEndpointKey = CloudProviderConfig.normalizeEndpointBindingKey(baseUrl);
            this.connectionState = ConnectionState.CONNECTED_LIVE;
        }

        @Override
        public NativeRuntimeMode runtimeMode() {
            return runtimeMode;
        }

        @Override
        public CloudProviderConfig currentConfig() {
            return config;
        }

        @Override
        public CredentialStorageMode credentialStorageMode() {
            return storageMode;
        }

        @Override
        public boolean hasCredentialForCurrentEndpoint() {
            return hasCredentialFor(config.baseUrl());
        }

        @Override
        public boolean hasCredentialFor(String baseUrl) {
            if (storedKey == null || storedKey.isBlank() || boundEndpointKey.isEmpty()) {
                return false;
            }
            return Objects.equals(
                    CloudProviderConfig.normalizeEndpointBindingKey(baseUrl),
                    boundEndpointKey);
        }

        @Override
        public String maskedCredentialPreview(String baseUrl) {
            if (!hasCredentialFor(baseUrl)) {
                return "";
            }
            return "••••••••";
        }

        @Override
        public String credentialBoundEndpointKey() {
            return boundEndpointKey;
        }

        @Override
        public ConnectionState currentConnectionState() {
            return connectionState;
        }

        @Override
        public String currentStatusDetail() {
            return statusDetail;
        }

        @Override
        public void saveConfiguration(CloudProviderConfig config, String newApiKeyOrNull, boolean clearApiKey) {
            saveCalls.incrementAndGet();
            this.lastSavedConfig = config;
            this.lastSavedKey = newApiKeyOrNull;
            this.lastSavedClearFlag = clearApiKey;
            this.config = config;

            if (clearApiKey) {
                this.storedKey = null;
                this.boundEndpointKey = "";
                this.connectionState = ConnectionState.OFFLINE;
            } else if (newApiKeyOrNull != null && !newApiKeyOrNull.isBlank()) {
                this.storedKey = newApiKeyOrNull.trim();
                this.boundEndpointKey = config.endpointBindingKey();
                this.connectionState = ConnectionState.CONNECTED_LIVE;
            } else if (!hasCredentialFor(config.baseUrl())) {
                // Endpoint changed with blank key: NEVER forward old key to new endpoint.
                this.connectionState = ConnectionState.OFFLINE;
            }
        }

        @Override
        public void clearConfiguration() {
            clearCalls.incrementAndGet();
            this.config = CloudProviderConfig.defaults();
            this.storedKey = null;
            this.boundEndpointKey = "";
            this.connectionState = ConnectionState.OFFLINE;
            this.statusDetail = "";
        }

        @Override
        public CompletableFuture<CloudConnectionTestResult> testConnectionAsync(
                CloudProviderConfig candidateConfig, String candidateApiKeyOrNull) {
            testConnectionCalls.incrementAndGet();
            this.lastTestConfig = candidateConfig;
            this.lastTestCandidateKey = candidateApiKeyOrNull;
            if (nextTestFuture != null) {
                CompletableFuture<CloudConnectionTestResult> f = nextTestFuture;
                nextTestFuture = null;
                return f;
            }
            CompletableFuture<CloudConnectionTestResult> future = new CompletableFuture<>();
            pendingTestFutures.add(future);
            return future;
        }
    }

    @Test
    void openingSettingsNeverAutoTestsConnectionAndMasksByDefault() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        port.seedBoundCredential(CloudProviderPreset.OPENAI.defaultBaseUrl(), "sk-real-secret-never-shown-123456");

        SettingsViewState state = new SettingsViewState(port);

        assertEquals(0, port.testConnectionCalls.get(), "Opening settings must NEVER invoke testConnectionAsync");
        assertTrue(state.isMaskApiKey(), "API key masking must be enabled by default");
        assertEquals("", state.getApiKeyInput(), "Raw stored API key must NEVER be loaded into edit buffer");
        assertEquals("", state.getDisplayApiKey());
        assertTrue(state.hasStoredCredentialForCurrentEndpoint());
        assertEquals(CloudProviderPreset.OPENAI, state.getProviderPreset());
        assertEquals(CloudProviderPreset.OPENAI.defaultBaseUrl(), state.getBaseUrl());
        assertEquals(CloudProviderPreset.OPENAI.defaultModelId(), state.getModelId());
        assertEquals(CredentialStorageMode.SESSION_ONLY, state.getCredentialStorageMode());
        assertTrue(
                state.getStoragePolicyDescriptionZh().contains(CredentialStorageMode.SESSION_ONLY.descriptionZh()),
                "Storage policy description must cite CredentialStorageMode.SESSION_ONLY");
        assertTrue(state.getStoragePolicyDescriptionZh().contains("本地客户端配置"));
        assertFalse(state.toString().contains("sk-real-secret"));
    }

    @Test
    void selectingAndCyclingPresetsUpdatesDefaultsAndSupportsCustomCompatibleEndpoint() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        SettingsViewState state = new SettingsViewState(port);

        assertEquals(CloudProviderPreset.OPENAI, state.getProviderPreset());
        assertEquals("https://api.openai.com/v1", state.getBaseUrl());
        assertEquals(CloudProviderPreset.OPENAI.defaultModelId(), state.getModelId());

        // Cycle OPENAI -> DEEPSEEK
        assertEquals(CloudProviderPreset.DEEPSEEK, state.cyclePreset());
        assertEquals("https://api.deepseek.com/v1", state.getBaseUrl());
        assertEquals("deepseek-flash", state.getModelId());

        // Cycle DEEPSEEK -> OPENAI_COMPATIBLE (clears built-in preset defaults for free custom entry)
        assertEquals(CloudProviderPreset.OPENAI_COMPATIBLE, state.cyclePreset());
        assertEquals("", state.getBaseUrl());
        assertEquals("", state.getModelId());

        // Custom OpenAI-compatible loopback server + custom model
        state.setBaseUrl("http://127.0.0.1:18080/v1");
        state.setModelId("qwen2.5-14b-instruct");
        assertTrue(state.validateCandidate().isEmpty());

        // Explicit select back to OPENAI restores OpenAI defaults
        state.selectPreset(CloudProviderPreset.OPENAI);
        assertEquals("https://api.openai.com/v1", state.getBaseUrl());
        assertEquals(CloudProviderPreset.OPENAI.defaultModelId(), state.getModelId());
    }

    @Test
    void maskingHidesPlaintextAndSaveClearDisposeWipeMemoryAndRestoreMask() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        SettingsViewState state = new SettingsViewState(port);

        String secret = "sk-test-super-secret-987654321";
        state.setApiKeyInput(secret);

        assertTrue(state.isMaskApiKey());
        String masked = state.getDisplayApiKey();
        assertEquals("•".repeat(secret.length()), masked);
        assertEquals(masked, SettingsViewState.formatMaskedKey(secret));
        assertFalse(masked.contains("sk-"));
        assertFalse(masked.contains("9876"));
        assertFalse(state.toString().contains(secret), "toString() must never leak raw API key");

        // Explicit toggle to reveal plaintext
        assertFalse(state.toggleMaskApiKey());
        assertEquals(secret, state.getDisplayApiKey());

        // Save wipes transient key input and immediately re-enables default mask
        assertTrue(state.save(port));
        assertEquals("", state.getApiKeyInput());
        assertTrue(state.isMaskApiKey());
        assertEquals("", state.getDisplayApiKey());
        assertTrue(state.hasStoredCredentialForCurrentEndpoint());
        assertTrue(state.getStatusMessage().contains("已保存配置与本次会话"));

        // Clear wipes key input, resets mask, and resets default config
        state.setApiKeyInput("sk-temp-unsaved-key");
        state.setMaskApiKey(false);
        assertTrue(state.clear(port));
        assertEquals("", state.getApiKeyInput());
        assertTrue(state.isMaskApiKey());
        assertFalse(state.hasStoredCredentialForCurrentEndpoint());
        assertEquals(SettingsViewState.CLEARED_NOTICE_ZH, state.getStatusMessage());

        // Dispose wipes unsaved key input and restores default mask
        state.setApiKeyInput("sk-dispose-check-key");
        state.setMaskApiKey(false);
        state.dispose();
        assertTrue(state.isDisposed());
        assertEquals("", state.getApiKeyInput());
        assertTrue(state.isMaskApiKey());
    }

    @Test
    void endpointChangeGuardWarnsClearsDraftAndBlocksForwardingOldKeyToNewEndpoint() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        port.seedBoundCredential("https://api.openai.com/v1", "sk-openai-bound-secret");

        SettingsViewState state = new SettingsViewState(port);
        assertTrue(state.hasStoredCredentialForCurrentEndpoint());
        assertFalse(state.isEndpointChangedWarning());

        // Trailing slash only has identical normalized binding key -> NO false warning, draft intact
        state.setApiKeyInput("sk-draft-for-a");
        state.setBaseUrl("https://api.openai.com/v1/");
        assertFalse(state.isEndpointChangedWarning());
        assertTrue(state.hasStoredCredentialForCurrentEndpoint());
        assertEquals("sk-draft-for-a", state.getApiKeyInput());

        // Change endpoint from A (OpenAI) -> B (DeepSeek)
        state.setBaseUrl("https://api.deepseek.com/v1");
        assertTrue(state.isEndpointChangedWarning(), "Changing endpoint must trigger endpoint change warning");
        assertEquals(SettingsViewState.ENDPOINT_CHANGED_WARNING_ZH, state.getEndpointWarningMessage());
        assertFalse(state.hasStoredCredentialForCurrentEndpoint());
        assertEquals("", state.getApiKeyInput(), "Unsaved draft key from endpoint A must be wiped on switch to B");
        assertTrue(state.isMaskApiKey());

        // Attempting to test connection on B without entering a new key must be blocked locally (0 network calls)
        boolean dispatched = state.testConnection(port, Runnable::run);
        assertFalse(dispatched, "Testing changed endpoint without a new key must be blocked locally");
        assertEquals(0, port.testConnectionCalls.get(), "Old endpoint A key must NEVER trigger a call to B");
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, state.getLastTestResult().errorCategory());
        assertEquals(SettingsViewState.ENDPOINT_CHANGED_WARNING_ZH, state.getStatusMessage());

        // Saving B without entering a new key must NOT forward A's key
        assertTrue(state.save(port));
        assertNull(port.lastSavedKey, "Save on endpoint B without new input must pass null key");
        assertFalse(state.hasStoredCredentialForCurrentEndpoint());
        assertEquals(SettingsViewState.StatusTone.WARNING, state.getStatusTone());
        assertTrue(state.getStatusMessage().contains("尚未填写 API Key"));

        // Entering a brand-new key for B and saving binds B and clears the warning
        state.setApiKeyInput("sk-deepseek-new-key");
        assertTrue(state.save(port));
        assertEquals("sk-deepseek-new-key", port.lastSavedKey);
        assertEquals("", state.getApiKeyInput());
        assertTrue(state.isMaskApiKey());
        assertTrue(state.hasStoredCredentialForCurrentEndpoint());
        assertFalse(state.isEndpointChangedWarning());
        assertEquals(SettingsViewState.StatusTone.SUCCESS, state.getStatusTone());
    }

    @Test
    void explicitTestConnectionHandlesSuccessUsageRedactedErrorConcurrencyAndDisposeDiscard() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        SettingsViewState state = new SettingsViewState(port);
        String candidateSecret = "sk-candidate-secret-555555";
        state.setApiKeyInput(candidateSecret);

        // 1. Explicit test dispatch + re-entrancy guard
        CompletableFuture<CloudConnectionTestResult> firstFuture = new CompletableFuture<>();
        port.nextTestFuture = firstFuture;
        assertTrue(state.testConnection(port, Runnable::run));
        assertTrue(state.isTesting());
        assertEquals(1, port.testConnectionCalls.get());
        assertEquals(candidateSecret, port.lastTestCandidateKey);

        // Concurrent duplicate click while testing is ignored
        assertFalse(state.testConnection(port, Runnable::run));
        assertEquals(1, port.testConnectionCalls.get());

        // Complete with success + provider-reported usage
        AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
        usage.providerReported = true;
        usage.promptTokens = 21;
        usage.completionTokens = 9;
        usage.totalTokens = 30;
        firstFuture.complete(CloudConnectionTestResult.ok("OK", 245L, "gpt-4.1-mini-2025-04-14", usage));

        assertFalse(state.isTesting());
        assertEquals(SettingsViewState.StatusTone.SUCCESS, state.getStatusTone());
        assertTrue(state.getStatusMessage().contains("245 ms"));
        assertTrue(state.getStatusMessage().contains("gpt-4.1-mini-2025-04-14"));
        assertTrue(state.getStatusMessage().contains("Token：30"));
        assertTrue(state.getStatusMessage().contains("输入 21 / 输出 9"));
        // Unsaved key remains available in memory so user can click Save right after a green test
        assertEquals(candidateSecret, state.getApiKeyInput());

        // 2. Failure result with accidental secret echo gets redacted cleanly
        CompletableFuture<CloudConnectionTestResult> errorFuture = new CompletableFuture<>();
        port.nextTestFuture = errorFuture;
        assertTrue(state.testConnection(port, Runnable::run));
        errorFuture.complete(CloudConnectionTestResult.failure(
                CloudErrorCategory.AUTHENTICATION_FAILED,
                "401 Unauthorized for Bearer " + candidateSecret + " (sk-extra-leaked-token)",
                110L));

        assertFalse(state.isTesting());
        assertEquals(SettingsViewState.StatusTone.ERROR, state.getStatusTone());
        assertTrue(state.getStatusMessage().contains("鉴权失败"));
        assertTrue(state.getStatusMessage().contains("auth_failed"));
        assertFalse(state.getStatusMessage().contains(candidateSecret), "Candidate key must be redacted");
        assertFalse(state.getStatusMessage().contains("sk-extra-leaked-token"), "sk- pattern must be redacted");
        assertFalse(state.getLastTestResult().userMessage().contains(candidateSecret));

        // 3. Exceptional completion with NativeTurnException maps category cleanly
        CompletableFuture<CloudConnectionTestResult> exFuture = new CompletableFuture<>();
        port.nextTestFuture = exFuture;
        assertTrue(state.testConnection(port, Runnable::run));
        exFuture.completeExceptionally(new NativeTurnException(
                CloudErrorCategory.RATE_LIMITED.errorCode(),
                "429 触发限流，已停止请求，Bearer " + candidateSecret,
                true));

        assertFalse(state.isTesting());
        assertEquals(SettingsViewState.StatusTone.ERROR, state.getStatusTone());
        assertTrue(state.getStatusMessage().contains("触发限流"));
        assertFalse(state.getStatusMessage().contains(candidateSecret));

        // 4. Closing screen (dispose) discards late test completion cleanly
        CompletableFuture<CloudConnectionTestResult> lateFuture = new CompletableFuture<>();
        port.nextTestFuture = lateFuture;
        assertTrue(state.testConnection(port, Runnable::run));
        assertTrue(state.isTesting());

        List<String> listenerCallsAfterDispose = new ArrayList<>();
        state.setChangeListener(() -> listenerCallsAfterDispose.add("changed"));
        state.dispose();
        String statusBeforeLate = state.getStatusMessage();

        lateFuture.complete(CloudConnectionTestResult.ok("Late OK", 999L, "gpt-late", null));
        assertTrue(state.isDisposed());
        assertFalse(state.isTesting());
        assertEquals("", state.getApiKeyInput());
        assertEquals(statusBeforeLate, state.getStatusMessage(), "Late callback after dispose must be discarded");
        assertTrue(listenerCallsAfterDispose.isEmpty());
    }

    @Test
    void validationRejectsInvalidUrlsAndBlankModelsBeforeSavingOrTesting() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        SettingsViewState state = new SettingsViewState(port);
        state.setApiKeyInput("sk-valid-shape-key-123456");

        // Remote plain HTTP rejected (only loopback HTTP allowed)
        state.selectPreset(CloudProviderPreset.OPENAI_COMPATIBLE);
        state.setBaseUrl("http://api.example.com/v1");
        state.setModelId("custom-model");
        assertFalse(state.save(port));
        assertEquals(0, port.saveCalls.get());
        assertEquals(SettingsViewState.StatusTone.ERROR, state.getStatusTone());
        assertTrue(state.getStatusMessage().contains("HTTPS"));

        assertFalse(state.testConnection(port, Runnable::run));
        assertEquals(0, port.testConnectionCalls.get());

        // URL with embedded userinfo rejected
        state.setBaseUrl("https://user:pass@api.example.com/v1");
        assertFalse(state.save(port));
        assertEquals(0, port.saveCalls.get());

        // Blank model rejected
        state.setBaseUrl("https://api.example.com/v1");
        state.setModelId("   ");
        assertFalse(state.save(port));
        assertEquals(0, port.saveCalls.get());
        assertTrue(state.getStatusMessage().contains("模型"));

        // Valid loopback HTTP + valid model succeeds
        state.setBaseUrl("http://127.0.0.1:8787/v1");
        state.setModelId("mock-model");
        state.setApiKeyInput("sk-local-mock-key-123456");
        assertTrue(state.save(port));
        assertEquals(1, port.saveCalls.get());
        assertEquals("http://127.0.0.1:8787/v1", port.lastSavedConfig.baseUrl());
        assertEquals("mock-model", port.lastSavedConfig.modelId());
        assertEquals(SettingsViewState.StatusTone.SUCCESS, state.getStatusTone());
    }

    @Test
    void revertingToBoundEndpointClearsWarningAndAllowsStoredKeyTestWithoutFabricatingUsage() {
        StubCloudConfigPort port = new StubCloudConfigPort();
        port.seedBoundCredential("https://api.openai.com/v1", "sk-bound-openai-secret");

        SettingsViewState state = new SettingsViewState(port);
        state.selectPreset(CloudProviderPreset.DEEPSEEK);
        assertTrue(state.isEndpointChangedWarning());
        assertFalse(state.hasStoredCredentialForCurrentEndpoint());

        // Revert back to OpenAI preset (bound endpoint)
        state.selectPreset(CloudProviderPreset.OPENAI);
        assertFalse(state.isEndpointChangedWarning());
        assertTrue(state.hasStoredCredentialForCurrentEndpoint());

        // Test connection reuses stored key via null candidate key argument
        CompletableFuture<CloudConnectionTestResult> future = new CompletableFuture<>();
        port.nextTestFuture = future;
        assertTrue(state.testConnection(port, Runnable::run));
        assertNull(port.lastTestCandidateKey, "Reusing bound key must pass null candidate key");

        // Unreported usage (providerReported=false) must NOT display fabricated token counts
        AriaProtocolModels.UsageStats unreported = new AriaProtocolModels.UsageStats();
        unreported.providerReported = false;
        future.complete(CloudConnectionTestResult.ok("OK", 180L, "gpt-4.1-mini", unreported));

        assertFalse(state.isTesting());
        assertEquals(SettingsViewState.StatusTone.SUCCESS, state.getStatusTone());
        assertTrue(state.getStatusMessage().contains("180 ms"));
        assertTrue(state.getStatusMessage().contains("gpt-4.1-mini"));
        assertFalse(state.getStatusMessage().contains("Token"));
    }

    @Test
    void handlesNullPortGracefullyWithoutThrowing() {
        SettingsViewState state = new SettingsViewState(null);
        assertTrue(state.isMaskApiKey());
        assertEquals(SettingsViewState.StatusTone.WARNING, state.getStatusTone());
        assertFalse(state.save(null));
        assertFalse(state.testConnection(null, Runnable::run));
        assertTrue(state.clear(null));
        assertEquals(SettingsViewState.CLEARED_NOTICE_ZH, state.getStatusMessage());
    }

    @Test
    void externalKnowledgeTogglePersistsToIsolatedFileAndFlipsServiceAvailabilityLive(
            @TempDir Path tempDir) throws Exception {
        Path isolatedConfig = tempDir.resolve("aria-external-knowledge.json");
        ExternalKnowledgeSettings isolated = new ExternalKnowledgeSettings(
                () -> isolatedConfig,
                key -> null,
                key -> null);
        ExternalKnowledgeSettings.setSharedOverrideForTesting(isolated);

        RouteBExternalKnowledgeService liveService = RouteBExternalKnowledgeService.createProductionDefault();
        SettingsViewState state = new SettingsViewState(new StubCloudConfigPort());
        AtomicInteger notifications = new AtomicInteger(0);
        state.setChangeListener(notifications::incrementAndGet);

        // Default is enabled without requiring a pre-existing config file
        assertFalse(Files.exists(isolatedConfig), "Reading default preference must not create a file");
        assertEquals(ExternalKnowledgeSettings.DEFAULT_ENABLED, state.isExternalKnowledgeEnabled());
        assertTrue(state.isExternalKnowledgeEnabled());
        assertFalse(state.isExternalKnowledgeOverridden());
        assertEquals("已开启", state.getExternalKnowledgeToggleLabelZh());
        assertEquals("screen.aria.settings.external_knowledge_on", state.getExternalKnowledgeToggleLabelKey());
        assertTrue(liveService.isAvailable(), "Production service should reflect default enabled state live");

        // Privacy disclosure explains exactly what leaves the machine and what never does
        String disclosure = state.getExternalKnowledgeDisclosureZh();
        assertTrue(disclosure.contains("Modrinth"));
        assertTrue(disclosure.contains("GitHub"));
        assertTrue(disclosure.contains("Minecraft Wiki"));
        assertTrue(disclosure.contains("背包") && disclosure.contains("坐标") && disclosure.contains("账号"));

        // Toggle OFF -> persists immediately to aria-external-knowledge.json and flips service live
        assertFalse(state.toggleExternalKnowledgeEnabled());
        assertEquals(1, notifications.get());
        assertFalse(state.isExternalKnowledgeEnabled());
        assertEquals("已关闭", state.getExternalKnowledgeToggleLabelZh());
        assertEquals("screen.aria.settings.external_knowledge_off", state.getExternalKnowledgeToggleLabelKey());
        assertFalse(liveService.isAvailable(), "Toggling OFF must flip RouteBExternalKnowledgeService live");
        assertTrue(Files.isRegularFile(isolatedConfig), "Toggle must persist aria-external-knowledge.json");
        String persistedOff = Files.readString(isolatedConfig, StandardCharsets.UTF_8);
        assertTrue(persistedOff.contains("\"enabled\": false"), "Persisted JSON must record enabled=false: " + persistedOff);

        // Fresh settings instance reloads persisted false from disk lazily
        ExternalKnowledgeSettings reloaded = new ExternalKnowledgeSettings(
                () -> isolatedConfig,
                key -> null,
                key -> null);
        assertFalse(reloaded.isEffectivelyEnabled());
        assertFalse(reloaded.isPlayerPreferenceEnabled());

        // Toggle ON -> persists immediately and restores availability live
        assertTrue(state.toggleExternalKnowledgeEnabled());
        assertEquals(2, notifications.get());
        assertTrue(state.isExternalKnowledgeEnabled());
        assertEquals("已开启", state.getExternalKnowledgeToggleLabelZh());
        assertTrue(liveService.isAvailable(), "Toggling ON must flip RouteBExternalKnowledgeService back live");
        String persistedOn = Files.readString(isolatedConfig, StandardCharsets.UTF_8);
        assertTrue(persistedOn.contains("\"enabled\": true"), "Persisted JSON must record enabled=true: " + persistedOn);
    }

    @Test
    void externalKnowledgeLaunchFlagsOverridePlayerPreferenceAndLockToggle(@TempDir Path tempDir) throws Exception {
        Path isolatedConfig = tempDir.resolve("aria-external-knowledge.json");
        Files.writeString(isolatedConfig, "{\"enabled\": true}\n", StandardCharsets.UTF_8);

        // 1) System property = false overrides saved file = true
        ExternalKnowledgeSettings sysPropOff = new ExternalKnowledgeSettings(
                () -> isolatedConfig,
                key -> ExternalKnowledgeSettings.SYS_PROP_ENABLED.equals(key) ? "false" : null,
                key -> ExternalKnowledgeSettings.ENV_VAR_ENABLED.equals(key) ? "true" : null);
        ExternalKnowledgeSettings.setSharedOverrideForTesting(sysPropOff);

        SettingsViewState state = new SettingsViewState(new StubCloudConfigPort());
        RouteBExternalKnowledgeService liveService = RouteBExternalKnowledgeService.createProductionDefault();

        assertFalse(state.isExternalKnowledgeEnabled());
        assertTrue(state.isExternalKnowledgeOverridden());
        assertEquals("已由启动参数禁用", state.getExternalKnowledgeToggleLabelZh());
        assertEquals("screen.aria.settings.external_knowledge_forced_off", state.getExternalKnowledgeToggleLabelKey());
        assertFalse(liveService.isAvailable());

        // Attempting to toggle while overridden by launch flag keeps effective value locked
        assertFalse(state.toggleExternalKnowledgeEnabled());
        assertFalse(state.setExternalKnowledgeEnabled(true));
        assertTrue(Files.readString(isolatedConfig, StandardCharsets.UTF_8).contains("\"enabled\": true"));

        // 2) Environment variable = false overrides saved file = true when sysprop is absent
        ExternalKnowledgeSettings envOff = new ExternalKnowledgeSettings(
                () -> isolatedConfig,
                key -> null,
                key -> ExternalKnowledgeSettings.ENV_VAR_ENABLED.equals(key) ? "false" : null);
        ExternalKnowledgeSettings.setSharedOverrideForTesting(envOff);
        assertFalse(state.isExternalKnowledgeEnabled());
        assertTrue(state.isExternalKnowledgeOverridden());
        assertEquals("已由启动参数禁用", state.getExternalKnowledgeToggleLabelZh());

        // 3) System property = true takes priority over env = false
        ExternalKnowledgeSettings sysPropBeatsEnv = new ExternalKnowledgeSettings(
                () -> isolatedConfig,
                key -> ExternalKnowledgeSettings.SYS_PROP_ENABLED.equals(key) ? "true" : null,
                key -> ExternalKnowledgeSettings.ENV_VAR_ENABLED.equals(key) ? "false" : null);
        ExternalKnowledgeSettings.setSharedOverrideForTesting(sysPropBeatsEnv);
        assertTrue(state.isExternalKnowledgeEnabled());
        assertTrue(state.isExternalKnowledgeOverridden());
        assertEquals("已由启动参数启用", state.getExternalKnowledgeToggleLabelZh());
        assertEquals("screen.aria.settings.external_knowledge_forced_on", state.getExternalKnowledgeToggleLabelKey());
        assertTrue(liveService.isAvailable());
    }

    @Test
    void externalKnowledgeSettingsDoesZeroIoOnConstructionAndFallsBackOnCorruptJson(
            @TempDir Path tempDir) throws Exception {
        AtomicInteger pathResolutions = new AtomicInteger(0);
        ExternalKnowledgeSettings lazy = new ExternalKnowledgeSettings(
                () -> {
                    pathResolutions.incrementAndGet();
                    return tempDir.resolve("aria-external-knowledge.json");
                },
                key -> ExternalKnowledgeSettings.SYS_PROP_ENABLED.equals(key) ? "false" : null,
                key -> null);

        assertEquals(0, pathResolutions.get(), "Constructor must perform ZERO I/O or path resolution");
        assertFalse(lazy.isEffectivelyEnabled());
        assertEquals(0, pathResolutions.get(), "Launch override should short-circuit without touching disk");

        Path corruptFile = tempDir.resolve("corrupt-external-knowledge.json");
        Files.writeString(corruptFile, "{not valid json", StandardCharsets.UTF_8);
        ExternalKnowledgeSettings corrupt = new ExternalKnowledgeSettings(
                () -> corruptFile,
                key -> null,
                key -> null);
        assertEquals(
                ExternalKnowledgeSettings.DEFAULT_ENABLED,
                corrupt.isEffectivelyEnabled(),
                "Corrupt JSON must fall back cleanly to DEFAULT_ENABLED");
    }
}
