package com.aria.companion.protocol;

import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/**
 * Immutable non-secret cloud provider configuration.
 *
 * <p>Security invariant: this record NEVER stores API keys or authorization tokens so it can be
 * safely persisted to a local non-world settings file or logged without credential exposure.
 */
public record CloudProviderConfig(
        CloudProviderPreset providerPreset,
        String baseUrl,
        String modelId,
        int timeoutMs,
        int maxOutputTokens) {

    public static final int MIN_TIMEOUT_MS = 1_000;
    public static final int MAX_TIMEOUT_MS = 120_000;
    public static final int DEFAULT_TIMEOUT_MS = 28_000;
    public static final int MIN_MAX_OUTPUT_TOKENS = 64;
    public static final int MAX_MAX_OUTPUT_TOKENS = 4_096;
    public static final int DEFAULT_MAX_OUTPUT_TOKENS = 512;
    public static final int MAX_MODEL_ID_LENGTH = 128;
    public static final int MAX_URL_LENGTH = 512;

    public CloudProviderConfig {
        providerPreset = providerPreset == null ? CloudProviderPreset.OPENAI : providerPreset;
        baseUrl = normalizeBaseUrl(baseUrl);
        modelId = sanitizeModelId(modelId);
        timeoutMs = clamp(timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
        maxOutputTokens = clamp(
                maxOutputTokens <= 0 ? DEFAULT_MAX_OUTPUT_TOKENS : maxOutputTokens,
                MIN_MAX_OUTPUT_TOKENS,
                MAX_MAX_OUTPUT_TOKENS);
    }

    public static CloudProviderConfig defaults() {
        return new CloudProviderConfig(
                CloudProviderPreset.OPENAI,
                CloudProviderPreset.OPENAI.defaultBaseUrl(),
                CloudProviderPreset.OPENAI.defaultModelId(),
                DEFAULT_TIMEOUT_MS,
                DEFAULT_MAX_OUTPUT_TOKENS);
    }

    /**
     * Validates that the endpoint URL and model identifier are safe and well-formed for a cloud call.
     * Allows HTTPS anywhere and HTTP strictly on loopback hosts (for local mock testing or local compatible servers).
     * Rejects embedded URL credentials (userinfo), non-HTTP(S) schemes, query strings, fragments, and blank models.
     */
    public Optional<String> validateForLiveCall() {
        if (baseUrl.isEmpty()) {
            return Optional.of("请先填写云端接口 Base URL（例如 https://api.openai.com/v1）。");
        }
        if (baseUrl.length() > MAX_URL_LENGTH) {
            return Optional.of("接口地址过长（超过 512 字符）。");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException ex) {
            return Optional.of("接口地址格式无效，请检查 Base URL。");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return Optional.of("接口地址缺少有效主机名。");
        }
        if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isBlank()) {
            return Optional.of("接口地址不允许内嵌用户名或密码。");
        }
        if ((uri.getRawQuery() != null && !uri.getRawQuery().isBlank())
                || (uri.getRawFragment() != null && !uri.getRawFragment().isBlank())) {
            return Optional.of("接口 Base URL 不允许包含查询参数或锚点。");
        }
        if ("http".equals(scheme)) {
            if (!isLoopbackHost(host)) {
                return Optional.of("远程接口必须使用 HTTPS；仅本地回环地址允许 HTTP。");
            }
        } else if (!"https".equals(scheme)) {
            return Optional.of("接口地址仅支持 HTTPS（或本地回环 HTTP）。");
        }
        if (modelId.isEmpty()) {
            return Optional.of("请先填写模型名称（Model ID）。");
        }
        if (modelId.length() > MAX_MODEL_ID_LENGTH || containsWhitespaceOrControl(modelId)) {
            return Optional.of("模型名称包含非法空白或控制字符。");
        }
        return Optional.empty();
    }

    /**
     * Canonical destination key used to bind session credentials to a specific endpoint so changing
     * endpoints can never silently forward an existing API key to a different destination.
     */
    public String endpointBindingKey() {
        return normalizeEndpointBindingKey(baseUrl);
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public static String normalizeEndpointBindingKey(String rawBaseUrl) {
        String normalized = normalizeBaseUrl(rawBaseUrl);
        if (normalized.isEmpty()) {
            return "";
        }
        try {
            URI uri = URI.create(normalized);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            int effectivePort = port >= 0 ? port : ("https".equals(scheme) ? 443 : ("http".equals(scheme) ? 80 : -1));
            String path = uri.getPath() == null ? "" : uri.getPath();
            while (path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            if (scheme.isEmpty() || host.isEmpty()) {
                return normalized.toLowerCase(Locale.ROOT);
            }
            return scheme + "://" + host + ":" + effectivePort + path;
        } catch (IllegalArgumentException ex) {
            return normalized.toLowerCase(Locale.ROOT);
        }
    }

    public static boolean isLoopbackHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String cleaned = host.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("[") && cleaned.endsWith("]")) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        if ("localhost".equals(cleaned) || "127.0.0.1".equals(cleaned) || "::1".equals(cleaned)) {
            return true;
        }
        try {
            return InetAddress.getByName(cleaned).isLoopbackAddress();
        } catch (Exception ex) {
            return false;
        }
    }

    private static String sanitizeModelId(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static boolean containsWhitespaceOrControl(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch <= 0x20 || ch == 0x7F || Character.isWhitespace(ch)) {
                return true;
            }
        }
        return false;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
