package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Bounded, evidence-grounded candidate adventure route proposed to the player.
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
        String teachingBreakdownZh) {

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
                teachingBreakdownZh);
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
