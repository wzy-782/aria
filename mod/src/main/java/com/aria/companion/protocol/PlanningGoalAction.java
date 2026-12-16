package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Goal persistence action emitted for a planning turn, aligned 1-to-1 with D-Planning GoalAction.
 */
public enum PlanningGoalAction {
    NONE("none"),
    PROPOSE_ONLY("propose_only"),
    PERSIST_SELECTED("persist_selected"),
    PAUSE("pause"),
    REJECT("reject"),
    CLARIFY_ONLY("clarify_only");

    private final String wireValue;

    PlanningGoalAction(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static PlanningGoalAction fromWireValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return NONE;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (PlanningGoalAction action : values()) {
            if (action.wireValue.equals(norm) || action.name().equalsIgnoreCase(norm)) {
                return action;
            }
        }
        return NONE;
    }
}
