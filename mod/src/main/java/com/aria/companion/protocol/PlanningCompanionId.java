package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Single active companion persona per save.
 * Persona affects phrasing and focus only; it never blocks normal commands or unlocks gated tools.
 */
public enum PlanningCompanionId {
    ARIA("aria", "Aria", "艾莉娅"),
    EMBER("ember", "Ember", "艾姆柏"),
    LYRA("lyra", "Lyra", "莉拉");

    private final String id;
    private final String displayName;
    private final String displayNameZh;

    PlanningCompanionId(String id, String displayName, String displayNameZh) {
        this.id = id;
        this.displayName = displayName;
        this.displayNameZh = displayNameZh;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String displayNameZh() {
        return displayNameZh;
    }

    public List<String> otherCompanionIds() {
        List<String> others = new ArrayList<>(2);
        for (PlanningCompanionId value : values()) {
            if (value != this) {
                others.add(value.id);
            }
        }
        return List.copyOf(others);
    }

    public static PlanningCompanionId fromId(String raw) {
        if (raw == null || raw.isBlank()) {
            return ARIA;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (PlanningCompanionId value : values()) {
            if (value.id.equals(norm)) {
                return value;
            }
        }
        return ARIA;
    }
}
