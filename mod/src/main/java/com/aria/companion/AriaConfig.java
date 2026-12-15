package com.aria.companion;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Loopback-only local client configuration for connecting to the Python Aria service.
 * Cloud API keys are never stored or read by the Minecraft mod.
 */
public final class AriaConfig {
    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 8765;

    private final String host;
    private final int port;
    private final Path secretFilePath;
    private final int requestTimeoutMs;

    public AriaConfig(String host, int port, Path secretFilePath, int requestTimeoutMs) {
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
        String host = envOrDefault("ARIA_HOST", DEFAULT_HOST);
        int port = parseIntOrDefault(System.getenv("ARIA_PORT"), DEFAULT_PORT);
        String secretEnvPath = envOrDefault("ARIA_SECRET_PATH", ".aria_runtime/secret.token");
        int timeoutMs = parseIntOrDefault(System.getenv("ARIA_HTTP_TIMEOUT_MS"), 28_000);
        return new AriaConfig(host, port, Path.of(secretEnvPath), timeoutMs);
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
