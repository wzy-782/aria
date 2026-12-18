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

    public PlanningToolRequest {
        callId = (callId == null || callId.isBlank()) ? "tool-call" : callId.trim();
        toolName = toolName == null ? "" : toolName.trim().toLowerCase(Locale.ROOT);
        Map<String, String> safeArgs = new LinkedHashMap<>();
        if (arguments != null) {
            int count = 0;
            for (Map.Entry<String, String> entry : arguments.entrySet()) {
                if (count >= 8) {
                    break;
                }
                if (entry.getKey() == null || entry.getKey().isBlank()) {
                    continue;
                }
                String val = entry.getValue() == null ? "" : entry.getValue().trim();
                if (val.length() > 160) {
                    val = val.substring(0, 160);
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

    public String arg(String key) {
        if (key == null) {
            return "";
        }
        return arguments.getOrDefault(key.trim().toLowerCase(Locale.ROOT), "");
    }
}
