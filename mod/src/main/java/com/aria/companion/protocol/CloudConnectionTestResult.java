package com.aria.companion.protocol;

import java.util.concurrent.CompletableFuture;

/**
 * Result of an explicit user-triggered cloud connection test (never invoked automatically on startup).
 */
public record CloudConnectionTestResult(
        boolean success,
        CloudErrorCategory errorCategory,
        String errorCode,
        String userMessage,
        long latencyMs,
        String resolvedModel,
        AriaProtocolModels.UsageStats usage) {

    public static CloudConnectionTestResult ok(
            String userMessage, long latencyMs, String resolvedModel, AriaProtocolModels.UsageStats usage) {
        return new CloudConnectionTestResult(
                true,
                null,
                "",
                userMessage == null ? "连接测试成功。" : userMessage,
                Math.max(0L, latencyMs),
                resolvedModel == null ? "" : resolvedModel,
                usage);
    }

    public static CloudConnectionTestResult failure(
            CloudErrorCategory category, String userMessage, long latencyMs) {
        CloudErrorCategory safeCategory = category == null ? CloudErrorCategory.PROVIDER_ERROR : category;
        String msg = (userMessage == null || userMessage.isBlank())
                ? safeCategory.defaultUserMessageZh()
                : userMessage;
        return new CloudConnectionTestResult(
                false,
                safeCategory,
                safeCategory.errorCode(),
                msg,
                Math.max(0L, latencyMs),
                "",
                null);
    }

    /**
     * Port bridging UX in-game settings UI to BE cloud configuration & explicit connection testing.
     */
    public interface CloudConfigPort {
        NativeRuntimeMode runtimeMode();

        CloudProviderConfig currentConfig();

        CredentialStorageMode credentialStorageMode();

        boolean hasCredentialForCurrentEndpoint();

        boolean hasCredentialFor(String baseUrl);

        String maskedCredentialPreview(String baseUrl);

        String credentialBoundEndpointKey();

        ConnectionState currentConnectionState();

        String currentStatusDetail();

        /**
         * Saves non-secret provider config (persisted locally outside world saves) and optionally
         * sets or clears the session-only API key bound to {@code config.baseUrl()}.
         * If the endpoint changed and {@code newApiKeyOrNull} is blank, the prior endpoint's key
         * MUST NOT be forwarded to the new endpoint.
         */
        void saveConfiguration(CloudProviderConfig config, String newApiKeyOrNull, boolean clearApiKey);

        /**
         * Clears the session-only credential and resets non-secret provider config to defaults.
         */
        void clearConfiguration();

        /**
         * Explicitly tests connectivity using the supplied candidate config and optional candidate key
         * (if blank, reuses the stored session key ONLY if it is already bound to {@code candidateConfig.baseUrl()}).
         */
        CompletableFuture<CloudConnectionTestResult> testConnectionAsync(
                CloudProviderConfig candidateConfig, String candidateApiKeyOrNull);
    }
}
