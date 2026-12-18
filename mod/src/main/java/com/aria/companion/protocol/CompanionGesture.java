package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Structured companion physical gesture cue paired with dialogue or ambient observations.
 */
public enum CompanionGesture {
    NONE("none"),
    NOD("nod"),
    HEAD_TILT("head_tilt"),
    WAVE("wave"),
    LOOK_TARGET("look_target"),
    ALERT_STANCE("alert_stance");

    private final String id;

    CompanionGesture(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /**
     * Parses a wire/model gesture identifier safely, defaulting to {@link #NONE} for null, blank, or unknown values.
     */
    public static CompanionGesture fromId(String raw) {
        if (raw == null || raw.isBlank()) {
            return NONE;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        for (CompanionGesture gesture : values()) {
            if (gesture.id.equals(normalized)) {
                return gesture;
            }
        }
        return NONE;
    }
}
