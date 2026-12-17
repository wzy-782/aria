package com.aria.companion.protocol;

/**
 * Provenance origin of a candidate adventure route presented to the player.
 */
public enum RouteOrigin {
    /** Synthesized by Java's deterministic candidate engine (optional seed or offline fallback). */
    DETERMINISTIC_JAVA("deterministic_java"),
    /** Proposed freely by the AI model and grounded in verified local game facts. */
    AI_LOCAL_GROUNDED("ai_local_grounded"),
    /** Proposed freely by the AI model and grounded in sanitized external documentation. */
    AI_EXTERNAL_DOCUMENTED("ai_external_documented"),
    /** Proposed freely by the AI model combining verified local evidence and external documentation. */
    AI_COMBINED("ai_combined");

    private final String wireValue;

    RouteOrigin(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public boolean isAiGenerated() {
        return this != DETERMINISTIC_JAVA;
    }

    public static RouteOrigin fromWireValue(String raw) {
        if (raw == null || raw.isBlank()) {
            return DETERMINISTIC_JAVA;
        }
        String norm = raw.trim().toLowerCase(java.util.Locale.ROOT);
        for (RouteOrigin value : values()) {
            if (value.wireValue.equals(norm) || value.name().equalsIgnoreCase(norm)) {
                return value;
            }
        }
        return switch (norm) {
            case "local", "ai_local" -> AI_LOCAL_GROUNDED;
            case "external", "documented", "ai_external" -> AI_EXTERNAL_DOCUMENTED;
            case "combined", "hybrid" -> AI_COMBINED;
            default -> DETERMINISTIC_JAVA;
        };
    }
}
