package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Provenance classification describing how the active companion knows a memory or observation.
 *
 * <p>Hard invariant: only server-verified, companion-present world observations or events may carry
 * {@link #WITNESSED_JOINTLY}. Player text and model output must never produce it.
 */
public enum MemoryAttribution {
    NONE,
    WITNESSED_JOINTLY,
    PLAYER_REPORTED,
    UNSEEN,
    INFERRED;

    public static MemoryAttribution fromWireSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return NONE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (MemoryAttribution value : values()) {
            if (value.name().equals(normalized)) {
                return value;
            }
        }
        return NONE;
    }
}
