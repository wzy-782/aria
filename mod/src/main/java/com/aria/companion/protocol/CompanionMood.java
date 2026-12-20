package com.aria.companion.protocol;

import java.util.Locale;
import java.util.Optional;

/**
 * Structured companion mood cue shared between the dialogue brain, runtime state,
 * and client UI / entity animation layers.
 */
public enum CompanionMood {
    CALM("calm", "平静"),
    CURIOUS("curious", "好奇"),
    HAPPY("happy", "开心"),
    WORRIED("worried", "担心"),
    ALERT("alert", "警惕"),
    SURPRISED("surprised", "错愕"),
    FOCUSED("focused", "专注");

    private final String id;
    private final String displayNameZh;

    CompanionMood(String id, String displayNameZh) {
        this.id = id;
        this.displayNameZh = displayNameZh;
    }

    public String id() {
        return id;
    }

    public String displayNameZh() {
        return displayNameZh;
    }

    /**
     * Parses a wire/model mood identifier safely, returning {@link Optional#empty()} when null, blank, or unknown.
     */
    public static Optional<CompanionMood> tryFromId(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        String normalized = trimmed.toLowerCase(Locale.ROOT).replace('-', '_');
        for (CompanionMood mood : values()) {
            if (mood.id.equals(normalized) || mood.displayNameZh.equals(trimmed)) {
                return Optional.of(mood);
            }
        }
        return Optional.empty();
    }

    /**
     * Parses a wire/model mood identifier safely, defaulting to {@link #CALM} for null, blank, or unknown values.
     */
    public static CompanionMood fromId(String raw) {
        return tryFromId(raw).orElse(CALM);
    }
}
