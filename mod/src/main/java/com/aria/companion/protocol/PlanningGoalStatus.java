package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Lifecycle state for player-confirmed persisted goals.
 */
public enum PlanningGoalStatus {
    ACCEPTED("accepted"),
    PAUSED("paused"),
    REJECTED("rejected"),
    COMPLETED("completed");

    private final String wireValue;

    PlanningGoalStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static PlanningGoalStatus fromWireValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return ACCEPTED;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (PlanningGoalStatus status : values()) {
            if (status.wireValue.equals(norm) || status.name().equalsIgnoreCase(norm)) {
                return status;
            }
        }
        return ACCEPTED;
    }
}
