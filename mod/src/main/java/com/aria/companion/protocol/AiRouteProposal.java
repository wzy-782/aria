package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Unverified open-ended route proposal emitted by the AI model before Java claim-level
 * validation and admission ({@link RouteAdmissionValidatorPort}).
 *
 * <p>Supports arbitrary gameplay objectives (exploration, magic, farming, artifact investigation,
 * cross-mod synergy, crafting, dimension prep, etc.) without requiring a predetermined Java route template.
 */
public record AiRouteProposal(
        String routeId,
        String objective,
        String objectiveKind,
        RouteOrigin proposedOrigin,
        String explanation,
        String recommendedNextAction,
        List<String> localEvidenceRefs,
        List<String> externalEvidenceRefs,
        List<String> claimedAvailableResources,
        List<String> claimedMissingResources,
        List<String> unknownPrerequisites,
        List<String> potentialDependencies,
        List<String> claimedCraftTargets,
        List<String> claimedRecipeIds,
        List<String> claimedObservedLocations,
        String claimedFeasibility,
        Integer estimatedMinutes) {

    public AiRouteProposal {
        routeId = normalizeSlug(routeId);
        objective = objective == null ? "" : objective.trim();
        objectiveKind = (objectiveKind == null || objectiveKind.isBlank())
                ? "general"
                : objectiveKind.trim().toLowerCase(Locale.ROOT);
        proposedOrigin = proposedOrigin == null ? RouteOrigin.AI_LOCAL_GROUNDED : proposedOrigin;
        explanation = explanation == null ? "" : explanation.trim();
        recommendedNextAction = recommendedNextAction == null ? "" : recommendedNextAction.trim();
        localEvidenceRefs = localEvidenceRefs == null ? List.of() : List.copyOf(localEvidenceRefs);
        externalEvidenceRefs = externalEvidenceRefs == null ? List.of() : List.copyOf(externalEvidenceRefs);
        claimedAvailableResources = claimedAvailableResources == null ? List.of() : List.copyOf(claimedAvailableResources);
        claimedMissingResources = claimedMissingResources == null ? List.of() : List.copyOf(claimedMissingResources);
        unknownPrerequisites = unknownPrerequisites == null ? List.of() : List.copyOf(unknownPrerequisites);
        potentialDependencies = potentialDependencies == null ? List.of() : List.copyOf(potentialDependencies);
        claimedCraftTargets = claimedCraftTargets == null ? List.of() : List.copyOf(claimedCraftTargets);
        claimedRecipeIds = claimedRecipeIds == null ? List.of() : List.copyOf(claimedRecipeIds);
        claimedObservedLocations = claimedObservedLocations == null ? List.of() : List.copyOf(claimedObservedLocations);
        claimedFeasibility = claimedFeasibility == null ? "conditional" : claimedFeasibility.trim().toLowerCase(Locale.ROOT);
        if (estimatedMinutes != null && estimatedMinutes < 1) {
            estimatedMinutes = 1;
        }
    }

    private static String normalizeSlug(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String lowered = raw.trim().toLowerCase(Locale.ROOT);
        return lowered.replaceAll("[^a-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
    }
}
