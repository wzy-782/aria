package com.aria.companion.protocol;

/**
 * Typed failure reported by the native pure-Java runtime or model provider boundary.
 */
public final class NativeTurnException extends RuntimeException {
    private final String errorCode;
    private final String userMessage;
    private final boolean retryable;

    public NativeTurnException(String errorCode, String userMessage, boolean retryable) {
        this(errorCode, userMessage, retryable, null);
    }

    public NativeTurnException(String errorCode, String userMessage, boolean retryable, Throwable cause) {
        super(userMessage == null || userMessage.isBlank() ? errorCode : userMessage, cause);
        this.errorCode = (errorCode == null || errorCode.isBlank()) ? "provider_error" : errorCode.trim();
        this.userMessage = (userMessage == null || userMessage.isBlank())
                ? "本地推理暂时失败（" + this.errorCode + "），请稍后重试。"
                : userMessage;
        this.retryable = retryable;
    }

    public String errorCode() {
        return errorCode;
    }

    public String userMessage() {
        return userMessage;
    }

    public boolean retryable() {
        return retryable;
    }
}
