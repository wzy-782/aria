package com.aria.companion.providers;

import java.util.regex.Pattern;

/**
 * Pure text sanitization helpers for untrusted game inputs and cloud model outputs.
 */
final class CloudTextSanitizer {

    static final int MAX_DIALOGUE_CHARS = 4_000;
    static final int MAX_BUBBLE_CHARS = 64;

    private static final Pattern THINK_BLOCK_PATTERN =
            Pattern.compile("(?is)<think\\b[^>]*>.*?</think>");
    private static final Pattern UNCLOSED_THINK_PATTERN =
            Pattern.compile("(?is)<think\\b[^>]*>.*$");

    private CloudTextSanitizer() {}

    static String stripThinkBlocks(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String cleaned = THINK_BLOCK_PATTERN.matcher(raw).replaceAll("");
        cleaned = UNCLOSED_THINK_PATTERN.matcher(cleaned).replaceAll("");
        return cleaned;
    }

    static String stripMarkdownCodeFence(String trimmed) {
        if (!trimmed.startsWith("```") || !trimmed.endsWith("```") || trimmed.length() < 6) {
            return trimmed;
        }
        int firstNewline = trimmed.indexOf('\n');
        if (firstNewline < 0 || firstNewline >= trimmed.length() - 3) {
            return trimmed;
        }
        return trimmed.substring(firstNewline + 1, trimmed.length() - 3).trim();
    }

    static String sanitizeDialogue(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), MAX_DIALOGUE_CHARS));
        int len = raw.length();
        boolean prevNewline = false;
        for (int i = 0; i < len && out.length() < MAX_DIALOGUE_CHARS; i++) {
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
        return stripTrailingHighSurrogates(out.toString().trim());
    }

    static String sanitizeMultiline(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        int len = raw.length();
        boolean prevNewline = false;
        boolean truncated = false;
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch == '\r' || ch == '\n') {
                if (ch == '\r' && i + 1 < len && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                if (!prevNewline && !out.isEmpty()) {
                    if (out.length() >= maxLen) {
                        truncated = true;
                        break;
                    }
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch == '\t') {
                ch = ' ';
            } else if (ch < 0x20 || ch == 0x7F) {
                continue;
            }
            if (out.length() >= maxLen) {
                truncated = true;
                break;
            }
            out.append(ch);
            prevNewline = false;
        }
        String result = out.toString().trim();
        if (truncated && result.length() == maxLen && maxLen > 1) {
            int cut = maxLen - 1;
            while (cut > 0 && Character.isHighSurrogate(result.charAt(cut - 1))) {
                cut--;
            }
            return result.substring(0, cut) + "…";
        }
        return stripTrailingHighSurrogates(result);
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
        String result = out.toString().trim();
        if (raw.length() > maxLen && result.length() == maxLen && maxLen > 1) {
            int cut = maxLen - 1;
            while (cut > 0 && Character.isHighSurrogate(result.charAt(cut - 1))) {
                cut--;
            }
            return result.substring(0, cut) + "…";
        }
        return stripTrailingHighSurrogates(result);
    }

    private static String stripTrailingHighSurrogates(String text) {
        int end = text.length();
        while (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return end == text.length() ? text : text.substring(0, end).trim();
    }

    static String sanitizeUntrustedPreservingLength(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F) {
                if (ch == '\n' || ch == '\r' || ch == '\t') {
                    out.append(' ');
                }
                continue;
            }
            out.append(ch);
        }
        return out.toString().trim();
    }

    static String deriveOverheadBubble(String dialogue) {
        if (dialogue == null || dialogue.isBlank()) {
            return null;
        }
        String firstLine = dialogue;
        int newline = firstLine.indexOf('\n');
        if (newline >= 0) {
            firstLine = firstLine.substring(0, newline);
        }
        String cleaned = sanitizeSingleLine(firstLine, MAX_BUBBLE_CHARS);
        return cleaned.isEmpty() ? null : cleaned;
    }

    static boolean containsControlChars(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }
}
