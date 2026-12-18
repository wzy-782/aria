package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Explicitly player-stated preferences and constraints persisted per (saveId, playerUuid).
 * Playtime or action-frequency telemetry MUST NEVER populate or infer this profile.
 */
public record PlayerPreferenceProfile(
        String companionId,
        Integer timeLimitMinutes,
        List<String> statedPreferences,
        List<RejectedSuggestionRecord> rejectedSuggestions,
        List<FamiliarityEntry> familiarity,
        String preferenceProvenance) {

    public static final String PROVENANCE_PLAYER_STATED = "player_stated";
    public static final String PROVENANCE_NONE_STATED = "none_stated";

    public PlayerPreferenceProfile {
        companionId = PlanningCompanionId.fromId(companionId).id();
        if (timeLimitMinutes != null && timeLimitMinutes < 1) {
            timeLimitMinutes = null;
        }
        statedPreferences = statedPreferences == null ? List.of() : List.copyOf(statedPreferences);
        rejectedSuggestions = rejectedSuggestions == null ? List.of() : List.copyOf(rejectedSuggestions);
        familiarity = familiarity == null ? List.of() : List.copyOf(familiarity);
        boolean hasStated = !statedPreferences.isEmpty() || timeLimitMinutes != null
                || familiarity.stream().anyMatch(f -> PROVENANCE_PLAYER_STATED.equals(f.source()));
        if (PROVENANCE_PLAYER_STATED.equalsIgnoreCase(preferenceProvenance) || hasStated) {
            preferenceProvenance = PROVENANCE_PLAYER_STATED;
        } else {
            preferenceProvenance = PROVENANCE_NONE_STATED;
        }
    }

    public static PlayerPreferenceProfile empty(String companionId) {
        return new PlayerPreferenceProfile(
                companionId, null, List.of(), List.of(), List.of(), PROVENANCE_NONE_STATED);
    }

    public record RejectedSuggestionRecord(
            String suggestion,
            String reason,
            String routeId,
            long rejectedAtMs) {

        public RejectedSuggestionRecord {
            suggestion = suggestion == null ? "" : suggestion.trim();
            reason = reason == null ? "" : reason.trim();
            routeId = routeId == null ? "" : routeId.trim().toLowerCase(Locale.ROOT);
            rejectedAtMs = Math.max(0L, rejectedAtMs);
        }
    }

    public record FamiliarityEntry(
            String domain,
            String level,
            String source) {

        public FamiliarityEntry {
            domain = domain == null ? "" : domain.trim().toLowerCase(Locale.ROOT);
            String normLevel = level == null ? "unknown" : level.trim().toLowerCase(Locale.ROOT);
            if (!"familiar".equals(normLevel) && !"unfamiliar".equals(normLevel)) {
                normLevel = "unknown";
            }
            level = normLevel;
            source = PROVENANCE_PLAYER_STATED.equalsIgnoreCase(source)
                    ? PROVENANCE_PLAYER_STATED
                    : "unknown";
        }
    }
}
