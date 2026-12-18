package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Result of an event-driven ambient companion reaction request.
 */
public record AmbientReactionResult(
        String status,
        String systemNotice,
        CompanionMood mood,
        CompanionGesture gesture,
        boolean lookAtTarget,
        AriaProtocolModels.UsageStats usage) {

    public static final String STATUS_OK = "ok";
    public static final String STATUS_SKIPPED_MUTED = "skipped_muted";
    public static final String STATUS_SKIPPED_RATE_LIMITED = "skipped_rate_limited";
    public static final String STATUS_SKIPPED_UNCONFIGURED = "skipped_unconfigured";
    public static final String STATUS_SKIPPED_OFFLINE = "skipped_offline";
    public static final String STATUS_ERROR = "error";

    public static final int MAX_SYSTEM_NOTICE_CHARS = 72;

    public AmbientReactionResult {
        status = normalizeStatus(status);
        systemNotice = sanitizeNotice(systemNotice, MAX_SYSTEM_NOTICE_CHARS);
        mood = mood == null ? CompanionMood.CALM : mood;
        gesture = gesture == null ? CompanionGesture.NONE : gesture;
    }

    public boolean isOk() {
        return STATUS_OK.equals(status) && !systemNotice.isEmpty();
    }

    public static AmbientReactionResult ok(
            String systemNotice,
            CompanionMood mood,
            CompanionGesture gesture,
            boolean lookAtTarget,
            AriaProtocolModels.UsageStats usage) {
        return new AmbientReactionResult(STATUS_OK, systemNotice, mood, gesture, lookAtTarget, usage);
    }

    public static AmbientReactionResult skipped(String status) {
        return new AmbientReactionResult(status, "", CompanionMood.CALM, CompanionGesture.NONE, false, null);
    }

    public static AmbientReactionResult error() {
        return new AmbientReactionResult(STATUS_ERROR, "", CompanionMood.CALM, CompanionGesture.NONE, false, null);
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return STATUS_ERROR;
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case STATUS_OK,
                    STATUS_SKIPPED_MUTED,
                    STATUS_SKIPPED_RATE_LIMITED,
                    STATUS_SKIPPED_UNCONFIGURED,
                    STATUS_SKIPPED_OFFLINE,
                    STATUS_ERROR -> lower;
            default -> STATUS_ERROR;
        };
    }

    private static String sanitizeNotice(String raw, int maxLen) {
        if (raw == null || raw.isBlank() || maxLen <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        int len = raw.length();
        for (int i = 0; i < len && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F || Character.isWhitespace(ch)) {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            out.append(ch);
            prevSpace = false;
        }
        return out.toString().trim();
    }
}
