package com.aria.companion.protocol;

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
    public static final int DEFAULT_TIMEOUT_MS = 45_000;
    public static final int MIN_MAX_OUTPUT_TOKENS = 64;
    public static final int MAX_MAX_OUTPUT_TOKENS = 16_384;
    public static final int DEFAULT_MAX_OUTPUT_TOKENS = 2_048;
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

    /**
     * Validates strictly local loopback host literals without performing any blocking DNS resolution.
     * Supports {@code localhost}, strict decimal IPv4 {@code 127.0.0.0/8} literals, and strict IPv6
     * {@code ::1} / {@code 0:0:0:0:0:0:0:1} loopback literals (optionally bracketed).
     */
    public static boolean isLoopbackHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String cleaned = host.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("[") && cleaned.endsWith("]")) {
            String inner = cleaned.substring(1, cleaned.length() - 1);
            if (!inner.contains(":")) {
                return false;
            }
            cleaned = inner;
        }
        if ("localhost".equals(cleaned)) {
            return true;
        }
        return isStrictIpv4Loopback(cleaned) || isStrictIpv6Loopback(cleaned);
    }

    private static boolean isStrictIpv4Loopback(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                return false;
            }
            int value = 0;
            for (int j = 0; j < part.length(); j++) {
                char ch = part.charAt(j);
                if (ch < '0' || ch > '9') {
                    return false;
                }
                value = value * 10 + (ch - '0');
            }
            if (value < 0 || value > 255) {
                return false;
            }
            octets[i] = value;
        }
        return octets[0] == 127;
    }

    private static boolean isStrictIpv6Loopback(String host) {
        if (!host.contains(":") || host.indexOf('%') >= 0 || host.indexOf('.') >= 0) {
            return false;
        }
        int firstDoubleColon = host.indexOf("::");
        if (firstDoubleColon >= 0) {
            if (host.indexOf("::", firstDoubleColon + 2) >= 0) {
                return false;
            }
            String left = host.substring(0, firstDoubleColon);
            String right = host.substring(firstDoubleColon + 2);
            String[] leftParts = left.isEmpty() ? new String[0] : left.split(":", -1);
            String[] rightParts = right.isEmpty() ? new String[0] : right.split(":", -1);
            int explicitGroups = leftParts.length + rightParts.length;
            if (explicitGroups >= 8) {
                return false;
            }
            int zeroPad = 8 - explicitGroups;
            int[] hextets = new int[8];
            int idx = 0;
            for (String p : leftParts) {
                int val = parseHexGroup(p);
                if (val < 0) {
                    return false;
                }
                hextets[idx++] = val;
            }
            idx += zeroPad;
            for (String p : rightParts) {
                int val = parseHexGroup(p);
                if (val < 0) {
                    return false;
                }
                hextets[idx++] = val;
            }
            return isLoopbackHextets(hextets);
        }
        String[] parts = host.split(":", -1);
        if (parts.length != 8) {
            return false;
        }
        int[] hextets = new int[8];
        for (int i = 0; i < 8; i++) {
            int val = parseHexGroup(parts[i]);
            if (val < 0) {
                return false;
            }
            hextets[i] = val;
        }
        return isLoopbackHextets(hextets);
    }

    private static int parseHexGroup(String group) {
        if (group.isEmpty() || group.length() > 4) {
            return -1;
        }
        int value = 0;
        for (int i = 0; i < group.length(); i++) {
            char ch = group.charAt(i);
            int digit;
            if (ch >= '0' && ch <= '9') {
                digit = ch - '0';
            } else if (ch >= 'a' && ch <= 'f') {
                digit = 10 + (ch - 'a');
            } else {
                return -1;
            }
            value = (value << 4) | digit;
        }
        return value;
    }

    private static boolean isLoopbackHextets(int[] hextets) {
        for (int i = 0; i < 7; i++) {
            if (hextets[i] != 0) {
                return false;
            }
        }
        return hextets[7] == 1;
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
