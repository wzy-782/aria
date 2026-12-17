package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Bounded, evidence-grounded candidate adventure route proposed to the player.
 * Supports deterministic Java seeds, AI-generated local-grounded routes, AI-generated
 * external-documented routes, and combined cross-mod / non-crafting objectives.
 */
public record PlannedRouteCandidate(
        String routeId,
        int displayOrdinal,
        String title,
        String orientation,
        String dailyGameplayBenefit,
        String investmentAndRisk,
        List<String> targetItemsOrDevices,
        List<String> bypassedSteps,
        List<String> remainingDependencies,
        String immediateVerifiableStep,
        RouteFeasibilityState feasibility,
        List<String> supportingEvidenceIds,
        Integer estimatedMinutes,
        boolean feasibleNow,
        String teachingBreakdownZh,
        RouteOrigin routeOrigin,
        String objectiveKind,
        List<String> externalEvidenceRefs,
        List<String> confirmedAvailableResources,
        List<String> confirmedMissingResources,
        List<String> unknownPrerequisites,
        List<VerifiedRouteClaim> verifiedClaims,
        String evidenceProvenance) {

    public PlannedRouteCandidate {
        routeId = normalizeSlug(routeId);
        displayOrdinal = Math.max(1, displayOrdinal);
        title = title == null ? "" : title.trim();
        orientation = (orientation == null || orientation.isBlank()) ? "general" : orientation.trim().toLowerCase(Locale.ROOT);
        dailyGameplayBenefit = dailyGameplayBenefit == null ? "" : dailyGameplayBenefit.trim();
        investmentAndRisk = investmentAndRisk == null ? "" : investmentAndRisk.trim();
        targetItemsOrDevices = targetItemsOrDevices == null ? List.of() : List.copyOf(targetItemsOrDevices);
        bypassedSteps = bypassedSteps == null ? List.of() : List.copyOf(bypassedSteps);
        remainingDependencies = remainingDependencies == null ? List.of() : List.copyOf(remainingDependencies);
        immediateVerifiableStep = immediateVerifiableStep == null ? "" : immediateVerifiableStep.trim();
        feasibility = feasibility == null ? RouteFeasibilityState.equipOrExploreVerified() : feasibility;
        supportingEvidenceIds = supportingEvidenceIds == null ? List.of() : List.copyOf(supportingEvidenceIds);
        if (estimatedMinutes != null && estimatedMinutes < 1) {
            estimatedMinutes = 1;
        }
        teachingBreakdownZh = teachingBreakdownZh == null ? "" : teachingBreakdownZh.trim();
        routeOrigin = routeOrigin == null ? RouteOrigin.DETERMINISTIC_JAVA : routeOrigin;
        objectiveKind = (objectiveKind == null || objectiveKind.isBlank())
                ? orientation
                : objectiveKind.trim().toLowerCase(Locale.ROOT);
        externalEvidenceRefs = externalEvidenceRefs == null ? List.of() : List.copyOf(externalEvidenceRefs);
        confirmedAvailableResources = confirmedAvailableResources == null ? List.of() : List.copyOf(confirmedAvailableResources);
        confirmedMissingResources = confirmedMissingResources == null ? List.of() : List.copyOf(confirmedMissingResources);
        unknownPrerequisites = unknownPrerequisites == null ? List.of() : List.copyOf(unknownPrerequisites);
        verifiedClaims = verifiedClaims == null ? List.of() : List.copyOf(verifiedClaims);
        evidenceProvenance = (evidenceProvenance == null || evidenceProvenance.isBlank())
                ? routeOrigin.wireValue()
                : evidenceProvenance.trim();
    }

    /**
     * Backward-compatible 15-argument constructor for deterministic Java route candidates.
     */
    public PlannedRouteCandidate(
            String routeId,
            int displayOrdinal,
            String title,
            String orientation,
            String dailyGameplayBenefit,
            String investmentAndRisk,
            List<String> targetItemsOrDevices,
            List<String> bypassedSteps,
            List<String> remainingDependencies,
            String immediateVerifiableStep,
            RouteFeasibilityState feasibility,
            List<String> supportingEvidenceIds,
            Integer estimatedMinutes,
            boolean feasibleNow,
            String teachingBreakdownZh) {
        this(
                routeId,
                displayOrdinal,
                title,
                orientation,
                dailyGameplayBenefit,
                investmentAndRisk,
                targetItemsOrDevices,
                bypassedSteps,
                remainingDependencies,
                immediateVerifiableStep,
                feasibility,
                supportingEvidenceIds,
                estimatedMinutes,
                feasibleNow,
                teachingBreakdownZh,
                RouteOrigin.DETERMINISTIC_JAVA,
                orientation,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                RouteOrigin.DETERMINISTIC_JAVA.wireValue());
    }

    public PlannedRouteCandidate withDisplayOrdinal(int ordinal) {
        return new PlannedRouteCandidate(
                routeId,
                ordinal,
                title,
                orientation,
                dailyGameplayBenefit,
                investmentAndRisk,
                targetItemsOrDevices,
                bypassedSteps,
                remainingDependencies,
                immediateVerifiableStep,
                feasibility,
                supportingEvidenceIds,
                estimatedMinutes,
                feasibleNow,
                teachingBreakdownZh,
                routeOrigin,
                objectiveKind,
                externalEvidenceRefs,
                confirmedAvailableResources,
                confirmedMissingResources,
                unknownPrerequisites,
                verifiedClaims,
                evidenceProvenance);
    }

    private static String normalizeSlug(String raw) {
        if (raw == null || raw.isBlank()) {
            return "route-unnamed";
        }
        String lowered = raw.trim().toLowerCase(Locale.ROOT);
        String sanitized = lowered.replaceAll("[^a-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
        return sanitized.isEmpty() ? "route-unnamed" : sanitized;
    }
}
