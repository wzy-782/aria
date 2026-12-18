package com.aria.companion.protocol;

import java.util.List;

/**
 * Durable player-confirmed goal record persisted per (saveId, playerUuid).
 * Only goals explicitly confirmed by the player may be stored with {@code selectedByPlayer == true}.
 * Preserves full origin and evidence provenance for both deterministic and novel AI-generated routes.
 */
public record PersistedGoalRecord(
        String goalId,
        String routeId,
        String title,
        PlanningGoalStatus status,
        boolean selectedByPlayer,
        String rationale,
        List<String> evidenceBasis,
        List<String> knownMaterials,
        List<String> gaps,
        String nextStep,
        String pauseReason,
        long selectedAtMs,
        long updatedAtMs,
        RouteOrigin routeOrigin,
        String objectiveKind,
        List<String> externalEvidenceRefs,
        List<String> unknownPrerequisites) {

    public PersistedGoalRecord {
        goalId = goalId == null ? "" : goalId.trim();
        routeId = (routeId == null || routeId.isBlank()) ? goalId : routeId.trim();
        title = title == null ? "" : title.trim();
        status = status == null ? PlanningGoalStatus.ACCEPTED : status;
        rationale = rationale == null ? "" : rationale.trim();
        evidenceBasis = evidenceBasis == null ? List.of() : List.copyOf(evidenceBasis);
        knownMaterials = knownMaterials == null ? List.of() : List.copyOf(knownMaterials);
        gaps = gaps == null ? List.of() : List.copyOf(gaps);
        nextStep = nextStep == null ? "" : nextStep.trim();
        pauseReason = pauseReason == null ? "" : pauseReason.trim();
        selectedAtMs = Math.max(0L, selectedAtMs);
        updatedAtMs = Math.max(selectedAtMs, updatedAtMs);
        routeOrigin = routeOrigin == null ? RouteOrigin.DETERMINISTIC_JAVA : routeOrigin;
        objectiveKind = (objectiveKind == null || objectiveKind.isBlank()) ? "general" : objectiveKind.trim();
        externalEvidenceRefs = externalEvidenceRefs == null ? List.of() : List.copyOf(externalEvidenceRefs);
        unknownPrerequisites = unknownPrerequisites == null ? List.of() : List.copyOf(unknownPrerequisites);
    }

    /**
     * Backward-compatible 13-argument constructor for existing callers and v1 save migrations.
     */
    public PersistedGoalRecord(
            String goalId,
            String routeId,
            String title,
            PlanningGoalStatus status,
            boolean selectedByPlayer,
            String rationale,
            List<String> evidenceBasis,
            List<String> knownMaterials,
            List<String> gaps,
            String nextStep,
            String pauseReason,
            long selectedAtMs,
            long updatedAtMs) {
        this(
                goalId,
                routeId,
                title,
                status,
                selectedByPlayer,
                rationale,
                evidenceBasis,
                knownMaterials,
                gaps,
                nextStep,
                pauseReason,
                selectedAtMs,
                updatedAtMs,
                RouteOrigin.DETERMINISTIC_JAVA,
                "general",
                List.of(),
                List.of());
    }
}
