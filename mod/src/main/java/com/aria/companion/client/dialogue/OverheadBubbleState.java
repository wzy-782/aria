package com.aria.companion.client.dialogue;

import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Thread-safe holder for Aria's short overhead reply bubble (<= 48 chars with TTL).
 * Pure Java and Minecraft-independent so MC's entity renderer can poll it safely on the render thread
 * and unit tests can drive expiration deterministically via a custom clock.
 */
public final class OverheadBubbleState {
    public static final int MAX_BUBBLE_CHARS = 48;
    public static final long DEFAULT_DURATION_MS = 6_000L;
    public static final long MIN_DURATION_MS = 1_500L;
    public static final long MAX_DURATION_MS = 15_000L;

    public record BubbleSnapshot(String speaker, String text, long shownAtMs, long expiresAtMs) {
        public boolean isExpiredAt(long nowMs) {
            return nowMs >= expiresAtMs;
        }

        public long remainingMs(long nowMs) {
            return Math.max(0L, expiresAtMs - nowMs);
        }
    }

    private final LongSupplier clockMs;
    private volatile BubbleSnapshot current;

    public OverheadBubbleState() {
        this(System::currentTimeMillis);
    }

    public OverheadBubbleState(LongSupplier clockMs) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    public boolean show(String speaker, String rawText, long durationMs) {
        String normalized = normalizeBubbleText(rawText);
        if (normalized.isEmpty()) {
            clear();
            return false;
        }
        String safeSpeaker = (speaker == null || speaker.isBlank())
                ? "Aria"
                : truncateWithEllipsis(sanitizeSingleLine(speaker), 24);
        long effectiveDuration = durationMs <= 0L
                ? DEFAULT_DURATION_MS
                : Math.min(MAX_DURATION_MS, Math.max(MIN_DURATION_MS, durationMs));
        long now = clockMs.getAsLong();
        this.current = new BubbleSnapshot(safeSpeaker, normalized, now, now + effectiveDuration);
        return true;
    }

    public void clear() {
        this.current = null;
    }

    public Optional<BubbleSnapshot> getActiveBubble() {
        return getActiveBubble(clockMs.getAsLong());
    }

    public Optional<BubbleSnapshot> getActiveBubble(long nowMs) {
        BubbleSnapshot snapshot = this.current;
        if (snapshot == null) {
            return Optional.empty();
        }
        if (snapshot.isExpiredAt(nowMs)) {
            this.current = null;
            return Optional.empty();
        }
        return Optional.of(snapshot);
    }

    public Optional<String> getActiveText() {
        return getActiveBubble().map(BubbleSnapshot::text);
    }

    public static String normalizeBubbleText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String singleLine = sanitizeSingleLine(raw);
        if (singleLine.isEmpty()) {
            return "";
        }
        return truncateWithEllipsis(singleLine, MAX_BUBBLE_CHARS);
    }

    static String sanitizeSingleLine(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        boolean prevSpace = true;
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            // Strip Minecraft formatting codes (§x) from untrusted text.
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F || Character.isWhitespace(ch)) {
                if (!prevSpace) {
                    out.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            out.append(ch);
            prevSpace = false;
        }
        int end = out.length();
        while (end > 0 && out.charAt(end - 1) == ' ') {
            end--;
        }
        return out.substring(0, end);
    }

    static String truncateWithEllipsis(String text, int maxChars) {
        if (text == null || maxChars <= 0) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        if (maxChars == 1) {
            return "…";
        }
        int limit = maxChars - 1;
        int cut = 0;
        while (cut < text.length()) {
            int cp = text.codePointAt(cut);
            int charCount = Character.charCount(cp);
            if (cut + charCount > limit) {
                break;
            }
            cut += charCount;
        }
        String prefix = text.substring(0, cut).stripTrailing();
        return prefix + "…";
    }
}
