package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Bounded, lightweight observation of what a player has actually seen, visited, or encountered in a
 * specific save, strictly separating {@link EncounterState#OBSERVED},
 * {@link EncounterState#VISITED}, and {@link EncounterState#COMPLETED_UNKNOWN}.
 */
public record ExplorationObservation(
        ObservationKind kind,
        String registryId,
        String displayName,
        String modId,
        String dimension,
        String biomeId,
        EncounterState encounterState,
        VisibilityLevel visibility,
        long firstObservedAtMs,
        long lastObservedAtMs,
        int observationCount,
        String note) {

    public enum ObservationKind {
        BIOME_VISITED,
        ENTITY_ENCOUNTERED,
        BLOCK_OBSERVED,
        ITEM_OBSERVED,
        STRUCTURE_OBSERVED,
        LANDMARK_OBSERVED
    }

    public enum EncounterState {
        OBSERVED,
        VISITED,
        COMPLETED_UNKNOWN
    }

    public ExplorationObservation {
        kind = kind == null ? ObservationKind.LANDMARK_OBSERVED : kind;
        registryId = InstalledModMetadata.sanitizeToken(registryId, 160).toLowerCase(Locale.ROOT);
        displayName = InstalledModMetadata.sanitizeInline(displayName, 160);
        modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
        dimension = InstalledModMetadata.sanitizeToken(dimension, 120).toLowerCase(Locale.ROOT);
        biomeId = InstalledModMetadata.sanitizeToken(biomeId, 120).toLowerCase(Locale.ROOT);
        encounterState = encounterState == null ? EncounterState.OBSERVED : encounterState;
        visibility = visibility == null ? VisibilityLevel.UNKNOWN : visibility;
        if (firstObservedAtMs <= 0L) {
            firstObservedAtMs = Math.max(0L, lastObservedAtMs);
        }
        if (lastObservedAtMs <= 0L) {
            lastObservedAtMs = firstObservedAtMs;
        }
        if (lastObservedAtMs < firstObservedAtMs) {
            lastObservedAtMs = firstObservedAtMs;
        }
        observationCount = Math.max(1, observationCount);
        note = InstalledModMetadata.sanitizeInline(note, 160);
    }

    public boolean isPublic() {
        return visibility == VisibilityLevel.PUBLIC;
    }

    public String recencyCategory(long referenceNowMs) {
        if (lastObservedAtMs <= 0L || referenceNowMs <= 0L || referenceNowMs < lastObservedAtMs) {
            return "UNKNOWN";
        }
        long ageMs = referenceNowMs - lastObservedAtMs;
        if (ageMs <= 60_000L) {
            return "JUST_NOW";
        }
        if (ageMs <= 600_000L) {
            return "RECENT";
        }
        return "EARLIER_THIS_SAVE";
    }
}
