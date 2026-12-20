package com.aria.companion.protocol;

/**
 * Guarded memory mutation intent attached to a {@link PlanningTurnBundle}.
 * MUST ONLY be committed by the runtime after verifying the turn completed cleanly,
 * was not cancelled or timed out, and still belongs to the active {@link SessionContext}.
 */
public record PendingMemoryMutation(
        String expectedSessionId,
        String expectedSaveId,
        String expectedPlayerUuid,
        String sourceRequestId,
        boolean updateSessionProposals,
        SessionProposalState nextSessionProposals,
        PlanningGoalAction goalMutationAction,
        PersistedGoalRecord goalToUpsert,
        boolean replaceActiveGoalConfirmed,
        String goalIdToPause,
        String pauseReason,
        PlayerPreferenceProfile.RejectedSuggestionRecord rejectionToRecord,
        PlayerPreferenceProfile explicitPreferenceUpdate,
        boolean explicitPlayerConfirmed,
        String expectedCompanionId) {

    public PendingMemoryMutation {
        expectedSessionId = expectedSessionId == null ? "" : expectedSessionId.trim();
        expectedSaveId = expectedSaveId == null ? "" : expectedSaveId.trim();
        expectedPlayerUuid = expectedPlayerUuid == null ? "" : expectedPlayerUuid.trim();
        sourceRequestId = sourceRequestId == null ? "" : sourceRequestId.trim();
        goalMutationAction = goalMutationAction == null ? PlanningGoalAction.NONE : goalMutationAction;
        goalIdToPause = goalIdToPause == null ? "" : goalIdToPause.trim();
        pauseReason = pauseReason == null ? "" : pauseReason.trim();
        expectedCompanionId = (expectedCompanionId == null || expectedCompanionId.isBlank())
                ? ""
                : PlanningCompanionId.fromId(expectedCompanionId).id();
    }

    public PendingMemoryMutation(
            String expectedSessionId,
            String expectedSaveId,
            String expectedPlayerUuid,
            String sourceRequestId,
            boolean updateSessionProposals,
            SessionProposalState nextSessionProposals,
            PlanningGoalAction goalMutationAction,
            PersistedGoalRecord goalToUpsert,
            boolean replaceActiveGoalConfirmed,
            String goalIdToPause,
            String pauseReason,
            PlayerPreferenceProfile.RejectedSuggestionRecord rejectionToRecord,
            PlayerPreferenceProfile explicitPreferenceUpdate,
            boolean explicitPlayerConfirmed) {
        this(
                expectedSessionId,
                expectedSaveId,
                expectedPlayerUuid,
                sourceRequestId,
                updateSessionProposals,
                nextSessionProposals,
                goalMutationAction,
                goalToUpsert,
                replaceActiveGoalConfirmed,
                goalIdToPause,
                pauseReason,
                rejectionToRecord,
                explicitPreferenceUpdate,
                explicitPlayerConfirmed,
                "");
    }

    public PendingMemoryMutation withExpectedCompanionId(String companionId) {
        return new PendingMemoryMutation(
                expectedSessionId,
                expectedSaveId,
                expectedPlayerUuid,
                sourceRequestId,
                updateSessionProposals,
                nextSessionProposals,
                goalMutationAction,
                goalToUpsert,
                replaceActiveGoalConfirmed,
                goalIdToPause,
                pauseReason,
                rejectionToRecord,
                explicitPreferenceUpdate,
                explicitPlayerConfirmed,
                companionId);
    }

    public boolean hasDurableMutation() {
        return goalMutationAction == PlanningGoalAction.PERSIST_SELECTED
                || goalMutationAction == PlanningGoalAction.PAUSE
                || rejectionToRecord != null
                || explicitPreferenceUpdate != null;
    }

    public boolean isNoOp() {
        return !updateSessionProposals && !hasDurableMutation();
    }

    public static PendingMemoryMutation sessionProposalsOnly(
            SessionContext session, String requestId, SessionProposalState proposals) {
        return new PendingMemoryMutation(
                session.sessionId(),
                session.saveId(),
                session.playerUuid(),
                requestId,
                true,
                proposals,
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                "",
                "",
                null,
                null,
                false);
    }

    public static PendingMemoryMutation confirmSelectedGoal(
            SessionContext session,
            String requestId,
            PersistedGoalRecord confirmedGoal,
            boolean replaceActiveGoalConfirmed) {
        return new PendingMemoryMutation(
                session.sessionId(),
                session.saveId(),
                session.playerUuid(),
                requestId,
                false,
                null,
                PlanningGoalAction.PERSIST_SELECTED,
                confirmedGoal,
                replaceActiveGoalConfirmed,
                "",
                "",
                null,
                null,
                true);
    }

    public static PendingMemoryMutation pauseGoal(
            SessionContext session, String requestId, String goalIdToPause, String reason) {
        return new PendingMemoryMutation(
                session.sessionId(),
                session.saveId(),
                session.playerUuid(),
                requestId,
                false,
                null,
                PlanningGoalAction.PAUSE,
                null,
                false,
                goalIdToPause,
                reason,
                null,
                null,
                true);
    }

    public static PendingMemoryMutation recordRejectionAndProposals(
            SessionContext session,
            String requestId,
            PlayerPreferenceProfile.RejectedSuggestionRecord rejection,
            SessionProposalState nextProposals) {
        return new PendingMemoryMutation(
                session.sessionId(),
                session.saveId(),
                session.playerUuid(),
                requestId,
                nextProposals != null,
                nextProposals,
                PlanningGoalAction.REJECT,
                null,
                false,
                "",
                "",
                rejection,
                null,
                true);
    }
}
