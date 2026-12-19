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
        AriaProtocolModels.UsageStats usage,
        boolean moodExplicit) {

    public static final String STATUS_OK = "ok";
    public static final String STATUS_SKIPPED_MUTED = "skipped_muted";
    public static final String STATUS_SKIPPED_RATE_LIMITED = "skipped_rate_limited";
    public static final String STATUS_SKIPPED_UNCONFIGURED = "skipped_unconfigured";
    public static final String STATUS_SKIPPED_OFFLINE = "skipped_offline";
    public static final String STATUS_ERROR = "error";

    public static final int MAX_SYSTEM_NOTICE_CHARS = 72;

    public AmbientReactionResult {
        status = normalizeStatus(status);
        systemNotice = ConversationHistoryEntry.sanitizeSingleLine(systemNotice, MAX_SYSTEM_NOTICE_CHARS);
        boolean hasMood = mood != null;
        mood = hasMood ? mood : CompanionMood.CALM;
        gesture = gesture == null ? CompanionGesture.NONE : gesture;
        moodExplicit = hasMood && moodExplicit && STATUS_OK.equals(status) && !systemNotice.isEmpty();
    }

    public AmbientReactionResult(
            String status,
            String systemNotice,
            CompanionMood mood,
            CompanionGesture gesture,
            boolean lookAtTarget,
            AriaProtocolModels.UsageStats usage) {
        this(status, systemNotice, mood, gesture, lookAtTarget, usage, mood != null);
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
        return ok(systemNotice, mood, gesture, lookAtTarget, usage, mood != null);
    }

    public static AmbientReactionResult ok(
            String systemNotice,
            CompanionMood mood,
            CompanionGesture gesture,
            boolean lookAtTarget,
            AriaProtocolModels.UsageStats usage,
            boolean moodExplicit) {
        return new AmbientReactionResult(STATUS_OK, systemNotice, mood, gesture, lookAtTarget, usage, moodExplicit);
    }

    public static AmbientReactionResult skipped(String status) {
        return new AmbientReactionResult(status, "", CompanionMood.CALM, CompanionGesture.NONE, false, null, false);
    }

    public static AmbientReactionResult error() {
        return new AmbientReactionResult(STATUS_ERROR, "", CompanionMood.CALM, CompanionGesture.NONE, false, null, false);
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
}
