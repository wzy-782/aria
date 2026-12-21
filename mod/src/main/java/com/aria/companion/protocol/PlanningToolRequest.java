package com.aria.companion.protocol;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Bounded read-only tool invocation requested by the AI during multi-round planning.
 */
public record PlanningToolRequest(
        String callId,
        String toolName,
        Map<String, String> arguments,
        String reason) {

    public static final int MAX_CALL_ID_CHARS = 128;
    public static final int MAX_ARG_KEYS = 8;
    public static final int MAX_ARG_KEY_CHARS = 64;
    public static final int MAX_ARG_VALUE_CHARS = 320;

    public PlanningToolRequest {
        callId = sanitizeCallId(callId);
        toolName = toolName == null ? "" : toolName.trim().toLowerCase(Locale.ROOT);
        Map<String, String> safeArgs = new LinkedHashMap<>();
        if (arguments != null) {
            int count = 0;
            for (Map.Entry<String, String> entry : arguments.entrySet()) {
                if (count >= MAX_ARG_KEYS) {
                    break;
                }
                if (entry.getKey() == null || entry.getKey().isBlank()) {
                    continue;
                }
                String key = truncateSafe(entry.getKey().trim().toLowerCase(Locale.ROOT), MAX_ARG_KEY_CHARS);
                if (key.isEmpty()) {
                    continue;
                }
                String val = truncateSafe(entry.getValue() == null ? "" : entry.getValue().trim(), MAX_ARG_VALUE_CHARS);
                safeArgs.put(key, val);
                count++;
            }
        }
        arguments = Map.copyOf(safeArgs);
        reason = truncateSafe(reason == null ? "" : reason.trim(), 160);
    }

    private static String truncateSafe(String raw, int maxChars) {
        if (raw.length() <= maxChars) {
            return raw;
        }
        int end = Character.isHighSurrogate(raw.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
        return raw.substring(0, end);
    }

    private static String sanitizeCallId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "tool-call";
        }
        String trimmed = raw.trim();
        StringBuilder sb = new StringBuilder(Math.min(trimmed.length(), MAX_CALL_ID_CHARS));
        for (int i = 0; i < trimmed.length() && sb.length() < MAX_CALL_ID_CHARS; i++) {
            char ch = trimmed.charAt(i);
            if (ch > 0x20 && ch != 0x7F && !Character.isISOControl(ch)) {
                sb.append(ch);
            }
        }
        return sb.isEmpty() ? "tool-call" : sb.toString();
    }

    public String arg(String key) {
        if (key == null) {
            return "";
        }
        return arguments.getOrDefault(key.trim().toLowerCase(Locale.ROOT), "");
    }
}
