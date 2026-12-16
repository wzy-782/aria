package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Bounded, visibility-filtered J4 planning context attached to {@link NativeTurnRequest}
 * and returned (post-verification) on {@link AriaProtocolModels.CompanionReplyResponse#planningResult}.
 *
 * <p>Java deterministically computes inventory accounting, feasibility separation,
 * evidence allowlists, and goal persistence authority. The model only explains and ranks
 * within this bounded bundle.
 */
public record PlanningTurnBundle(
        boolean planningActive,
        String companionId,
        String planningIntent,
        PlanningGoalAction goalAction,
        String persistedGoalId,
        boolean handleLocallyWithoutCloud,
        List<PlanningEvidenceItem> activeEvidence,
        List<String> citedEvidenceIds,
        List<InventoryAccountingRow> inventoryAccounting,
        List<PlannedRouteCandidate> proposedRoutes,
        List<PersistedGoalRecord> activeGoals,
        PlayerPreferenceProfile preferences,
        String immediateVerifiableStep,
        List<String> unknownUncertaintiesStated,
        String groundedReplyZh,
        String groundedBubbleZh,
        PlanningQueryBudget budget,
        int turnCloudCallsExpected,
        List<String> guardNotes,
        PendingMemoryMutation pendingMutation) {

    public static final int MAX_PROPOSED_ROUTES = 3;
    public static final int MAX_ACTIVE_EVIDENCE = 24;
    public static final int MAX_INVENTORY_ROWS = 32;

    public PlanningTurnBundle {
        companionId = PlanningCompanionId.fromId(companionId).id();
        planningIntent = (planningIntent == null || planningIntent.isBlank()) ? "PASSTHROUGH" : planningIntent.trim();
        goalAction = goalAction == null ? PlanningGoalAction.NONE : goalAction;
        if (persistedGoalId != null && persistedGoalId.isBlank()) {
            persistedGoalId = null;
        }
        // Hard invariant: non-persisting actions MUST keep persistedGoalId == null.
        if (goalAction == PlanningGoalAction.NONE
                || goalAction == PlanningGoalAction.PROPOSE_ONLY
                || goalAction == PlanningGoalAction.REJECT
                || goalAction == PlanningGoalAction.CLARIFY_ONLY) {
            persistedGoalId = null;
        }
        activeEvidence = boundList(activeEvidence, MAX_ACTIVE_EVIDENCE);
        citedEvidenceIds = citedEvidenceIds == null ? List.of() : List.copyOf(citedEvidenceIds);
        inventoryAccounting = boundList(inventoryAccounting, MAX_INVENTORY_ROWS);

        List<PlannedRouteCandidate> boundedRoutes = new ArrayList<>();
        if (proposedRoutes != null) {
            int limit = Math.min(proposedRoutes.size(), MAX_PROPOSED_ROUTES);
            for (int i = 0; i < limit; i++) {
                PlannedRouteCandidate route = proposedRoutes.get(i);
                if (route != null) {
                    boundedRoutes.add(route.withDisplayOrdinal(boundedRoutes.size() + 1));
                }
            }
        }
        proposedRoutes = List.copyOf(boundedRoutes);

        activeGoals = activeGoals == null ? List.of() : List.copyOf(activeGoals);
        preferences = preferences == null ? PlayerPreferenceProfile.empty(companionId) : preferences;
        immediateVerifiableStep = immediateVerifiableStep == null ? "" : immediateVerifiableStep.trim();
        unknownUncertaintiesStated = unknownUncertaintiesStated == null
                ? List.of()
                : List.copyOf(unknownUncertaintiesStated);
        groundedReplyZh = groundedReplyZh == null ? "" : groundedReplyZh.trim();
        groundedBubbleZh = groundedBubbleZh == null ? "" : groundedBubbleZh.trim();
        budget = budget == null ? PlanningQueryBudget.empty() : budget;
        turnCloudCallsExpected = Math.max(0, turnCloudCallsExpected);
        guardNotes = guardNotes == null ? List.of() : List.copyOf(guardNotes);
    }

    public static PlanningTurnBundle passthrough(String companionId) {
        return new PlanningTurnBundle(
                false,
                companionId,
                "PASSTHROUGH",
                PlanningGoalAction.NONE,
                null,
                false,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty(companionId),
                "",
                List.of(),
                "",
                "",
                PlanningQueryBudget.empty(),
                0,
                List.of(),
                null);
    }

    public PlanningTurnBundle withVerifiedOutcome(
            List<String> verifiedCitedEvidenceIds,
            List<PlannedRouteCandidate> verifiedRoutes,
            String verifiedReplyZh,
            String verifiedBubbleZh,
            String verifiedImmediateStep,
            List<String> verifiedUncertainties,
            int observedCloudCalls,
            List<String> extraGuardNotes) {
        List<String> mergedNotes = new ArrayList<>(guardNotes);
        if (extraGuardNotes != null) {
            mergedNotes.addAll(extraGuardNotes);
        }
        return new PlanningTurnBundle(
                planningActive,
                companionId,
                planningIntent,
                goalAction,
                persistedGoalId,
                handleLocallyWithoutCloud,
                activeEvidence,
                verifiedCitedEvidenceIds == null ? citedEvidenceIds : verifiedCitedEvidenceIds,
                inventoryAccounting,
                verifiedRoutes == null ? proposedRoutes : verifiedRoutes,
                activeGoals,
                preferences,
                (verifiedImmediateStep == null || verifiedImmediateStep.isBlank())
                        ? immediateVerifiableStep
                        : verifiedImmediateStep,
                verifiedUncertainties == null ? unknownUncertaintiesStated : verifiedUncertainties,
                (verifiedReplyZh == null || verifiedReplyZh.isBlank()) ? groundedReplyZh : verifiedReplyZh,
                (verifiedBubbleZh == null || verifiedBubbleZh.isBlank()) ? groundedBubbleZh : verifiedBubbleZh,
                budget,
                Math.max(0, observedCloudCalls),
                mergedNotes,
                pendingMutation);
    }

    private static <T> List<T> boundList(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.size() <= max ? List.copyOf(source) : List.copyOf(source.subList(0, max));
    }
}
