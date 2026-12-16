package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Canonical error classification shared across BE cloud provider, JavaTurnRuntime,
 * AriaBridgeService, and UX settings/dialogue screens.
 */
public enum CloudErrorCategory {
    MISSING_CREDENTIALS(
            "missing_api_key",
            false,
            "尚未配置当前接口的 API Key，请点击「设置」填写后再向 Aria 提问（正式模式不会伪造答复）。"),
    AUTHENTICATION_FAILED(
            "auth_failed",
            false,
            "API Key 鉴权失败（401/403），请检查密钥是否正确且拥有该模型权限。"),
    RATE_LIMITED(
            "rate_limited",
            true,
            "云端接口触发限流或配额不足（429），已停止本次请求且未自动重试，请稍后再试。"),
    INVALID_CONFIGURATION(
            "invalid_configuration",
            false,
            "云端模型或接口地址配置无效，请在「设置」中检查 Base URL 与模型名称。"),
    TIMEOUT(
            "timeout",
            true,
            "请求云端模型超时，已安全取消，请稍后重试。"),
    CANCELLED(
            "cancelled",
            false,
            "本次请求已取消。"),
    NETWORK_ERROR(
            "network_error",
            true,
            "无法连接到云端接口，请检查网络与接口地址后重试。"),
    PROVIDER_ERROR(
            "provider_error",
            true,
            "云端服务返回异常，已安全中止且未自动重试，请稍后再试。"),
    MALFORMED_RESPONSE(
            "malformed_response",
            false,
            "云端返回的数据格式异常，已安全忽略，请检查接口是否兼容 OpenAI Chat Completions。"),
    EMPTY_RESPONSE(
            "empty_response",
            false,
            "云端模型返回了空内容，未生成有效答复，请稍后重试。"),
    REQUEST_TOO_LARGE(
            "request_too_large",
            false,
            "本次请求内容超过安全上限，已拦截。"),
    RESPONSE_TOO_LARGE(
            "response_too_large",
            false,
            "云端返回内容超过安全大小上限，已安全截断并忽略。");

    private final String errorCode;
    private final boolean retryable;
    private final String defaultUserMessageZh;

    CloudErrorCategory(String errorCode, boolean retryable, String defaultUserMessageZh) {
        this.errorCode = errorCode;
        this.retryable = retryable;
        this.defaultUserMessageZh = defaultUserMessageZh;
    }

    public String errorCode() {
        return errorCode;
    }

    public boolean retryable() {
        return retryable;
    }

    public String defaultUserMessageZh() {
        return defaultUserMessageZh;
    }

    public NativeTurnException toException() {
        return new NativeTurnException(errorCode, defaultUserMessageZh, retryable);
    }

    public NativeTurnException toException(String customUserMessage, Throwable cause) {
        String msg = (customUserMessage == null || customUserMessage.isBlank())
                ? defaultUserMessageZh
                : customUserMessage;
        return new NativeTurnException(errorCode, msg, retryable, cause);
    }

    public static CloudErrorCategory fromErrorCode(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return PROVIDER_ERROR;
        }
        String normalized = rawCode.trim().toLowerCase(Locale.ROOT);
        for (CloudErrorCategory category : values()) {
            if (category.errorCode.equals(normalized)) {
                return category;
            }
        }
        if ("live_provider_not_configured".equals(normalized)) {
            return MISSING_CREDENTIALS;
        }
        return PROVIDER_ERROR;
    }
}
