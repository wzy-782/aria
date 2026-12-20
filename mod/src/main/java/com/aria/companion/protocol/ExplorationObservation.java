package com.aria.companion.protocol;

import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Pattern;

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
        String note,
        MemoryAttribution attribution,
        String witnessedCompanionId) {

    private static final Pattern COMPANION_TOKEN_PATTERN = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final int MAX_WITNESSED_COMPANIONS = 8;

    public ExplorationObservation(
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
        this(
                kind,
                registryId,
                displayName,
                modId,
                dimension,
                biomeId,
                encounterState,
                visibility,
                firstObservedAtMs,
                lastObservedAtMs,
                observationCount,
                note,
                MemoryAttribution.NONE,
                "");
    }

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
        attribution = attribution == null ? MemoryAttribution.NONE : attribution;
        witnessedCompanionId = attribution == MemoryAttribution.WITNESSED_JOINTLY
                ? normalizeWitnessedCompanionIds(witnessedCompanionId)
                : "";
    }

    public ExplorationObservation withAttribution(
            MemoryAttribution nextAttribution, String nextWitnessedCompanionId) {
        return new ExplorationObservation(
                kind,
                registryId,
                displayName,
                modId,
                dimension,
                biomeId,
                encounterState,
                visibility,
                firstObservedAtMs,
                lastObservedAtMs,
                observationCount,
                note,
                nextAttribution,
                nextWitnessedCompanionId);
    }

    public boolean wasWitnessedBy(String companionId) {
        if (attribution != MemoryAttribution.WITNESSED_JOINTLY || witnessedCompanionId.isEmpty()) {
            return false;
        }
        String normalized = normalizeSingleCompanionId(companionId);
        if (normalized.isEmpty()) {
            return false;
        }
        if (witnessedCompanionId.equals(normalized)) {
            return true;
        }
        int start = 0;
        int len = witnessedCompanionId.length();
        while (start < len) {
            int comma = witnessedCompanionId.indexOf(',', start);
            int end = comma < 0 ? len : comma;
            if (end - start == normalized.length()
                    && witnessedCompanionId.regionMatches(start, normalized, 0, normalized.length())) {
                return true;
            }
            start = end + 1;
        }
        return false;
    }

    public ExplorationObservation forCompanion(String companionId) {
        if (attribution != MemoryAttribution.WITNESSED_JOINTLY) {
            return this;
        }
        String normalized = normalizeSingleCompanionId(companionId);
        if (normalized.isEmpty() || !wasWitnessedBy(normalized)) {
            return withAttribution(MemoryAttribution.UNSEEN, "");
        }
        return witnessedCompanionId.equals(normalized)
                ? this
                : withAttribution(MemoryAttribution.WITNESSED_JOINTLY, normalized);
    }

    public static String mergeWitnessedCompanionIds(String first, String second) {
        TreeSet<String> merged = new TreeSet<>();
        collectCompanionTokens(first, merged);
        collectCompanionTokens(second, merged);
        return joinBounded(merged);
    }

    public static String normalizeWitnessedCompanionIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        TreeSet<String> tokens = new TreeSet<>();
        collectCompanionTokens(raw, tokens);
        return joinBounded(tokens);
    }

    private static String normalizeSingleCompanionId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String candidate = raw.trim().toLowerCase(Locale.ROOT);
        return COMPANION_TOKEN_PATTERN.matcher(candidate).matches() ? candidate : "";
    }

    private static void collectCompanionTokens(String raw, TreeSet<String> target) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        for (String part : raw.split(",")) {
            String token = normalizeSingleCompanionId(part);
            if (!token.isEmpty()) {
                target.add(token);
            }
        }
    }

    private static String joinBounded(TreeSet<String> tokens) {
        if (tokens.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String token : tokens) {
            if (count >= MAX_WITNESSED_COMPANIONS) {
                break;
            }
            if (count > 0) {
                sb.append(',');
            }
            sb.append(token);
            count++;
        }
        return sb.toString();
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
