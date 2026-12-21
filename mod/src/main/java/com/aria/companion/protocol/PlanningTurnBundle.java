package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Bounded, visibility-filtered J4/AI-driven planning context attached to {@link NativeTurnRequest}
 * and returned (post-verification) on {@link AriaProtocolModels.CompanionReplyResponse#planningResult}.
 *
 * <p>Java deterministically collects verified local facts, executes bounded read-only tool
 * lookups, verifies factual claims on AI-proposed routes, and owns durable memory mutations.
 * The AI may inspect facts, request additional bounded tool calls, and propose previously unseen
 * gameplay routes beyond Java's deterministic seed templates.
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
        PendingMemoryMutation pendingMutation,
        List<ExternalDocumentEvidence> externalDocuments,
        List<PlanningToolResult> toolHistory,
        int planningRoundsExecuted,
        int externalRetrievalsExecuted,
        boolean aiDrivenRoutesAdmitted,
        boolean offlineFallbackUsed,
        boolean externalRetrievalAvailable) {

    public static final int MAX_PROPOSED_ROUTES = 3;
    public static final int MAX_ACTIVE_EVIDENCE = 48;
    public static final int MAX_INVENTORY_ROWS = 32;
    public static final int MAX_EXTERNAL_DOCUMENTS = 10;
    public static final int MAX_TOOL_HISTORY = 24;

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
        externalDocuments = boundList(externalDocuments, MAX_EXTERNAL_DOCUMENTS);
        toolHistory = boundList(toolHistory, MAX_TOOL_HISTORY);
        planningRoundsExecuted = Math.max(0, planningRoundsExecuted);
        externalRetrievalsExecuted = Math.max(0, externalRetrievalsExecuted);
    }

    /**
     * Backward-compatible 20-argument constructor preserving all J4 first-playable call sites.
     */
    public PlanningTurnBundle(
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
        this(
                planningActive,
                companionId,
                planningIntent,
                goalAction,
                persistedGoalId,
                handleLocallyWithoutCloud,
                activeEvidence,
                citedEvidenceIds,
                inventoryAccounting,
                proposedRoutes,
                activeGoals,
                preferences,
                immediateVerifiableStep,
                unknownUncertaintiesStated,
                groundedReplyZh,
                groundedBubbleZh,
                budget,
                turnCloudCallsExpected,
                guardNotes,
                pendingMutation,
                List.of(),
                List.of(),
                0,
                0,
                false,
                false,
                false);
    }

    /**
     * Backward-compatible 26-argument constructor defaulting {@code externalRetrievalAvailable}
     * to {@code false} for callers that do not pass live external-retrieval availability.
     */
    public PlanningTurnBundle(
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
            PendingMemoryMutation pendingMutation,
            List<ExternalDocumentEvidence> externalDocuments,
            List<PlanningToolResult> toolHistory,
            int planningRoundsExecuted,
            int externalRetrievalsExecuted,
            boolean aiDrivenRoutesAdmitted,
            boolean offlineFallbackUsed) {
        this(
                planningActive,
                companionId,
                planningIntent,
                goalAction,
                persistedGoalId,
                handleLocallyWithoutCloud,
                activeEvidence,
                citedEvidenceIds,
                inventoryAccounting,
                proposedRoutes,
                activeGoals,
                preferences,
                immediateVerifiableStep,
                unknownUncertaintiesStated,
                groundedReplyZh,
                groundedBubbleZh,
                budget,
                turnCloudCallsExpected,
                guardNotes,
                pendingMutation,
                externalDocuments,
                toolHistory,
                planningRoundsExecuted,
                externalRetrievalsExecuted,
                aiDrivenRoutesAdmitted,
                offlineFallbackUsed,
                false);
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

    public PlanningTurnBundle withToolRoundResults(
            List<PlanningEvidenceItem> addedLocalEvidence,
            List<ExternalDocumentEvidence> addedExternalDocs,
            List<PlanningToolResult> addedToolResults,
            int roundsExecuted,
            int totalExternalRetrievals,
            List<String> extraGuardNotes) {
        List<PlanningEvidenceItem> mergedEvidence = new ArrayList<>(activeEvidence);
        if (addedLocalEvidence != null) {
            java.util.Set<String> seenIds = new java.util.LinkedHashSet<>();
            for (PlanningEvidenceItem ev : mergedEvidence) {
                seenIds.add(ev.evidenceId());
            }
            for (PlanningEvidenceItem ev : addedLocalEvidence) {
                if (ev != null && seenIds.add(ev.evidenceId())) {
                    mergedEvidence.add(ev);
                }
            }
        }
        List<ExternalDocumentEvidence> mergedDocs = new ArrayList<>(externalDocuments);
        if (addedExternalDocs != null) {
            java.util.Set<String> seenDocIds = new java.util.LinkedHashSet<>();
            for (ExternalDocumentEvidence doc : mergedDocs) {
                seenDocIds.add(doc.docId());
            }
            for (ExternalDocumentEvidence doc : addedExternalDocs) {
                if (doc != null && seenDocIds.add(doc.docId())) {
                    mergedDocs.add(doc);
                }
            }
        }
        List<PlanningToolResult> mergedHistory = new ArrayList<>(toolHistory);
        if (addedToolResults != null) {
            mergedHistory.addAll(addedToolResults);
        }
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
                mergedEvidence,
                citedEvidenceIds,
                inventoryAccounting,
                proposedRoutes,
                activeGoals,
                preferences,
                immediateVerifiableStep,
                unknownUncertaintiesStated,
                groundedReplyZh,
                groundedBubbleZh,
                budget,
                turnCloudCallsExpected,
                mergedNotes,
                pendingMutation,
                mergedDocs,
                mergedHistory,
                Math.max(planningRoundsExecuted, roundsExecuted),
                Math.max(externalRetrievalsExecuted, totalExternalRetrievals),
                aiDrivenRoutesAdmitted,
                offlineFallbackUsed,
                externalRetrievalAvailable);
    }

    public PlanningTurnBundle withExternalRetrievalAvailable(boolean available) {
        return new PlanningTurnBundle(
                planningActive,
                companionId,
                planningIntent,
                goalAction,
                persistedGoalId,
                handleLocallyWithoutCloud,
                activeEvidence,
                citedEvidenceIds,
                inventoryAccounting,
                proposedRoutes,
                activeGoals,
                preferences,
                immediateVerifiableStep,
                unknownUncertaintiesStated,
                groundedReplyZh,
                groundedBubbleZh,
                budget,
                turnCloudCallsExpected,
                guardNotes,
                pendingMutation,
                externalDocuments,
                toolHistory,
                planningRoundsExecuted,
                externalRetrievalsExecuted,
                aiDrivenRoutesAdmitted,
                offlineFallbackUsed,
                available);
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
        return withVerifiedOutcome(
                verifiedCitedEvidenceIds,
                verifiedRoutes,
                verifiedReplyZh,
                verifiedBubbleZh,
                verifiedImmediateStep,
                verifiedUncertainties,
                observedCloudCalls,
                extraGuardNotes,
                this.planningRoundsExecuted,
                this.externalRetrievalsExecuted,
                verifiedRoutes != null && verifiedRoutes.stream().anyMatch(r -> r != null && r.routeOrigin().isAiGenerated()),
                this.offlineFallbackUsed);
    }

    public PlanningTurnBundle withVerifiedOutcome(
            List<String> verifiedCitedEvidenceIds,
            List<PlannedRouteCandidate> verifiedRoutes,
            String verifiedReplyZh,
            String verifiedBubbleZh,
            String verifiedImmediateStep,
            List<String> verifiedUncertainties,
            int observedCloudCalls,
            List<String> extraGuardNotes,
            int roundsExecuted,
            int externalCallsExecuted,
            boolean aiRoutesAdmitted,
            boolean fallbackUsed) {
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
                pendingMutation,
                externalDocuments,
                toolHistory,
                Math.max(0, roundsExecuted),
                Math.max(0, externalCallsExecuted),
                aiRoutesAdmitted,
                fallbackUsed,
                externalRetrievalAvailable);
    }

    /**
     * Copy helper updating {@code goalAction}, {@code persistedGoalId}, and {@code pendingMutation}
     * while preserving every tool-loop, provenance, and external-retrieval field.
     */
    public PlanningTurnBundle withGoalActionAndMutation(
            PlanningGoalAction nextGoalAction,
            String nextPersistedGoalId,
            PendingMemoryMutation nextPendingMutation) {
        return new PlanningTurnBundle(
                planningActive,
                companionId,
                planningIntent,
                nextGoalAction == null ? goalAction : nextGoalAction,
                nextPersistedGoalId,
                handleLocallyWithoutCloud,
                activeEvidence,
                citedEvidenceIds,
                inventoryAccounting,
                proposedRoutes,
                activeGoals,
                preferences,
                immediateVerifiableStep,
                unknownUncertaintiesStated,
                groundedReplyZh,
                groundedBubbleZh,
                budget,
                turnCloudCallsExpected,
                guardNotes,
                nextPendingMutation,
                externalDocuments,
                toolHistory,
                planningRoundsExecuted,
                externalRetrievalsExecuted,
                aiDrivenRoutesAdmitted,
                offlineFallbackUsed,
                externalRetrievalAvailable);
    }

    /**
     * Copy helper updating {@code pendingMutation} while preserving every other field.
     */
    public PlanningTurnBundle withPendingMutation(PendingMemoryMutation nextPendingMutation) {
        return withGoalActionAndMutation(goalAction, persistedGoalId, nextPendingMutation);
    }

    /**
     * Copy helper recording a rejected durable memory mutation while preserving every tool-loop,
     * provenance, and external-retrieval field.
     */
    public PlanningTurnBundle withMemoryMutationRejection(
            String nextPersistedGoalId, List<String> extraGuardNotes) {
        List<String> mergedNotes = new ArrayList<>(guardNotes);
        if (extraGuardNotes != null) {
            for (String note : extraGuardNotes) {
                if (note != null && !note.isBlank() && !mergedNotes.contains(note)) {
                    mergedNotes.add(note);
                }
            }
        }
        return new PlanningTurnBundle(
                planningActive,
                companionId,
                planningIntent,
                goalAction,
                nextPersistedGoalId,
                handleLocallyWithoutCloud,
                activeEvidence,
                citedEvidenceIds,
                inventoryAccounting,
                proposedRoutes,
                activeGoals,
                preferences,
                immediateVerifiableStep,
                unknownUncertaintiesStated,
                groundedReplyZh,
                groundedBubbleZh,
                budget,
                turnCloudCallsExpected,
                mergedNotes,
                pendingMutation,
                externalDocuments,
                toolHistory,
                planningRoundsExecuted,
                externalRetrievalsExecuted,
                aiDrivenRoutesAdmitted,
                offlineFallbackUsed,
                externalRetrievalAvailable);
    }

    private static <T> List<T> boundList(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.size() <= max ? List.copyOf(source) : List.copyOf(source.subList(0, max));
    }
}
