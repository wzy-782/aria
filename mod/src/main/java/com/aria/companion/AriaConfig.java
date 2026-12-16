package com.aria.companion;

import com.aria.companion.protocol.NativeRuntimeMode;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Local client configuration for Aria's runtime mode and optional legacy Python loopback bridge.
 * J1 never reads or stores real cloud API keys (client key storage is designed separately in J2).
 */
public final class AriaConfig {
    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 8765;
    public static final int DEFAULT_REQUEST_TIMEOUT_MS = 28_000;
    public static final NativeRuntimeMode DEFAULT_RUNTIME_MODE = NativeRuntimeMode.JAVA_LIVE;

    private final String host;
    private final int port;
    private final Path secretFilePath;
    private final int requestTimeoutMs;
    private final NativeRuntimeMode runtimeMode;

    public AriaConfig(String host, int port, Path secretFilePath, int requestTimeoutMs) {
        this(host, port, secretFilePath, requestTimeoutMs, NativeRuntimeMode.LEGACY_PYTHON_HTTP);
    }

    public AriaConfig(
            String host,
            int port,
            Path secretFilePath,
            int requestTimeoutMs,
            NativeRuntimeMode runtimeMode) {
        if (!isLoopback(host)) {
            throw new IllegalArgumentException("Aria backend host must be loopback-only, got: " + host);
        }
        if (port < 1024 || port > 65535) {
            throw new IllegalArgumentException("Aria backend port out of range: " + port);
        }
        this.host = host;
        this.port = port;
        this.secretFilePath = secretFilePath;
        this.requestTimeoutMs = Math.max(1000, requestTimeoutMs);
        this.runtimeMode = runtimeMode == null ? DEFAULT_RUNTIME_MODE : runtimeMode;
    }

    public static AriaConfig forNativeMode(NativeRuntimeMode mode, int requestTimeoutMs) {
        NativeRuntimeMode safeMode = (mode == null || !mode.isNativeJava()) ? DEFAULT_RUNTIME_MODE : mode;
        return new AriaConfig(DEFAULT_HOST, DEFAULT_PORT, null, requestTimeoutMs, safeMode);
    }

    public static boolean isLoopback(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if ("localhost".equals(normalized) || "127.0.0.1".equals(normalized) || "::1".equals(normalized)) {
            return true;
        }
        try {
            return InetAddress.getByName(normalized).isLoopbackAddress();
        } catch (Exception ex) {
            return false;
        }
    }

    public static AriaConfig fromEnvironment() {
        String rawMode = propOrEnv("aria.runtime.mode", "ARIA_RUNTIME_MODE", "");
        NativeRuntimeMode mode = NativeRuntimeMode.parseOrDefault(rawMode, DEFAULT_RUNTIME_MODE);
        String host = envOrDefault("ARIA_HOST", DEFAULT_HOST);
        int port = parseIntOrDefault(System.getenv("ARIA_PORT"), DEFAULT_PORT);
        String secretEnvPath = envOrDefault("ARIA_SECRET_PATH", ".aria_runtime/secret.token");
        int timeoutMs = parseIntOrDefault(
                propOrEnv("aria.request.timeout_ms", "ARIA_HTTP_TIMEOUT_MS", ""), DEFAULT_REQUEST_TIMEOUT_MS);
        return new AriaConfig(host, port, Path.of(secretEnvPath), timeoutMs, mode);
    }

    public NativeRuntimeMode runtimeMode() {
        return runtimeMode;
    }

    public String baseUrl() {
        return "http://" + host + ":" + port;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public int requestTimeoutMs() {
        return requestTimeoutMs;
    }

    public Path secretFilePath() {
        return secretFilePath;
    }

    public String resolveAuthToken() {
        String envToken = System.getenv("ARIA_AUTH_TOKEN");
        if (envToken != null && !envToken.isBlank()) {
            return envToken.trim();
        }
        try {
            if (secretFilePath != null && Files.exists(secretFilePath)) {
                return Files.readString(secretFilePath, StandardCharsets.UTF_8).trim();
            }
        } catch (IOException ignored) {
            // Token unavailable while backend is not started; bridge enters offline state cleanly.
        }
        return "";
    }

    private static String propOrEnv(String propKey, String envKey, String fallback) {
        String prop = System.getProperty(propKey);
        if (prop != null && !prop.isBlank()) {
            return prop.trim();
        }
        return envOrDefault(envKey, fallback);
    }

    private static String envOrDefault(String key, String fallback) {
        String val = System.getenv(key);
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
