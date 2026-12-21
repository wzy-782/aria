package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Bounded, immutable single turn entry stored in session-scoped conversation history.
 */
public record ConversationHistoryEntry(
        String role,
        String speaker,
        String text,
        String narration,
        long timestampMs,
        String observedEntityId,
        String observedMainHandId) {

    public static final String MAIN_HAND_EMPTY = "empty";

    public ConversationHistoryEntry(String role, String speaker, String text, String narration, long timestampMs) {
        this(role, speaker, text, narration, timestampMs, "", "");
    }

    public ConversationHistoryEntry(
            String role, String speaker, String text, String narration, long timestampMs, String observedEntityId) {
        this(role, speaker, text, narration, timestampMs, observedEntityId, "");
    }

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_AMBIENT = "ambient";

    public static final int MAX_SPEAKER_CHARS = 48;
    public static final int MAX_TEXT_CHARS = 1_000;
    public static final int MAX_NARRATION_CHARS = 80;

    public ConversationHistoryEntry {
        role = normalizeRole(role);
        speaker = sanitizeSingleLine(speaker, MAX_SPEAKER_CHARS);
        text = sanitizeMultiline(text, MAX_TEXT_CHARS);
        String cleanNarration = sanitizeSingleLine(narration, MAX_NARRATION_CHARS);
        narration = cleanNarration.isEmpty() ? null : cleanNarration;
        timestampMs = Math.max(0L, timestampMs);
        // Local reference only. Never copy private entity names, positions or instance UUIDs into history.
        if (!ROLE_USER.equals(role) || observedEntityId == null || observedEntityId.length() > 256
                || !observedEntityId.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) observedEntityId = "";
        // Registry ID or "empty" only; never store custom names, NBT, or enchantments in history.
        if (!ROLE_USER.equals(role) || observedMainHandId == null || observedMainHandId.length() > 256
                || (!MAIN_HAND_EMPTY.equals(observedMainHandId)
                        && !observedMainHandId.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))) {
            observedMainHandId = "";
        }
    }

    public static ConversationHistoryEntry user(String speaker, String text, long timestampMs) {
        return new ConversationHistoryEntry(ROLE_USER, speaker, text, null, timestampMs);
    }

    public static ConversationHistoryEntry assistant(
            String speaker, String text, String narration, long timestampMs) {
        return new ConversationHistoryEntry(ROLE_ASSISTANT, speaker, text, narration, timestampMs);
    }

    public static ConversationHistoryEntry ambient(String speaker, String text, long timestampMs) {
        return new ConversationHistoryEntry(ROLE_AMBIENT, speaker, text, null, timestampMs);
    }

    private static String normalizeRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return ROLE_USER;
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case ROLE_USER -> ROLE_USER;
            case ROLE_ASSISTANT -> ROLE_ASSISTANT;
            case ROLE_AMBIENT -> ROLE_AMBIENT;
            default -> ROLE_USER;
        };
    }

    static String sanitizeSingleLine(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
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
        if (!out.isEmpty() && Character.isHighSurrogate(out.charAt(out.length() - 1))) {
            out.setLength(out.length() - 1);
        }
        return out.toString().trim();
    }

    private static String sanitizeMultiline(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevNewline = false;
        int len = raw.length();
        for (int i = 0; i < len && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch == '\r') {
                if (i + 1 < len && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                if (!prevNewline && !out.isEmpty()) {
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch == '\n') {
                if (!prevNewline && !out.isEmpty()) {
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F) {
                continue;
            }
            out.append(ch);
            prevNewline = false;
        }
        if (!out.isEmpty() && Character.isHighSurrogate(out.charAt(out.length() - 1))) {
            out.setLength(out.length() - 1);
        }
        return out.toString().trim();
    }
}
