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
                String val = entry.getValue() == null ? "" : entry.getValue().trim();
                if (val.length() > MAX_ARG_VALUE_CHARS) {
                    val = val.substring(0, MAX_ARG_VALUE_CHARS);
                }
                safeArgs.put(entry.getKey().trim().toLowerCase(Locale.ROOT), val);
                count++;
            }
        }
        arguments = Map.copyOf(safeArgs);
        reason = reason == null ? "" : reason.trim();
        if (reason.length() > 160) {
            reason = reason.substring(0, 160);
        }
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
