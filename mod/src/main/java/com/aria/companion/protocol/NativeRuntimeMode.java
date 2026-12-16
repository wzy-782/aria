package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Execution mode for Aria's turn runtime inside the Minecraft mod.
 * Production mode ({@link #JAVA_LIVE}) never silently falls back to test replies.
 */
public enum NativeRuntimeMode {
    JAVA_LIVE,
    JAVA_OFFLINE_TEST,
    LEGACY_PYTHON_HTTP;

    public static NativeRuntimeMode parseOrDefault(String raw, NativeRuntimeMode fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return switch (normalized) {
            case "java_live", "live" -> JAVA_LIVE;
            case "java_offline_test", "offline_test", "java_test", "test" -> JAVA_OFFLINE_TEST;
            case "legacy_python_http", "legacy_http", "python", "legacy" -> LEGACY_PYTHON_HTTP;
            default -> fallback;
        };
    }

    public boolean isNativeJava() {
        return this == JAVA_LIVE || this == JAVA_OFFLINE_TEST;
    }
}
