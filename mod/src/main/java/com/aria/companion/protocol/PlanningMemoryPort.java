package com.aria.companion.protocol;

import java.util.List;
import java.util.Optional;

/**
 * Save-, player-, and companion-scoped persistence port for J4 goals, explicit player preferences,
 * rejections, minimal home coordinates, and ephemeral in-session route proposals.
 *
 * <p>Implementations MUST strictly isolate goals, preferences, rejections, and ephemeral proposals
 * by {@code (saveId, playerUuid, companionId)} (with minimal home coordinates shared per
 * {@code (saveId, playerUuid)}), and MUST NEVER persist unconfirmed proposals, inferred
 * preferences, or full chat logs.
 */
public interface PlanningMemoryPort {

    SavePlayerPlanningSnapshot loadSnapshot(SessionContext session);

    default SavePlayerPlanningSnapshot loadSnapshot(SessionContext session, String companionId) {
        return loadSnapshot(session);
    }

    Optional<SessionProposalState> getSessionProposals(SessionContext session);

    default Optional<SessionProposalState> getSessionProposals(SessionContext session, String companionId) {
        return getSessionProposals(session);
    }

    void recordSessionProposals(SessionContext session, SessionProposalState proposals);

    default void recordSessionProposals(
            SessionContext session, String companionId, SessionProposalState proposals) {
        recordSessionProposals(session, proposals);
    }

    void clearSessionProposals(SessionContext session);

    default void clearSessionProposals(SessionContext session, String companionId) {
        clearSessionProposals(session);
    }

    SelectionResolution resolvePlayerSelection(
            SessionContext session,
            String playerMessage,
            String explicitRouteIdOrNull);

    default SelectionResolution resolvePlayerSelection(
            SessionContext session,
            String companionId,
            String playerMessage,
            String explicitRouteIdOrNull) {
        return resolvePlayerSelection(session, playerMessage, explicitRouteIdOrNull);
    }

    MemoryMutationOutcome applyGuardedMutation(
            SessionContext session,
            PendingMemoryMutation mutation,
            boolean turnStillCurrentAndUninterrupted);

    default MemoryMutationOutcome applyGuardedMutation(
            SessionContext session,
            String companionId,
            PendingMemoryMutation mutation,
            boolean turnStillCurrentAndUninterrupted) {
        return applyGuardedMutation(session, mutation, turnStillCurrentAndUninterrupted);
    }

    void onSessionEnded(SessionContext session);

    default boolean clearScope(SessionContext session, String companionId) {
        return false;
    }

    Optional<HomeCoordinate> getHome(SessionContext session);

    void setHome(SessionContext session, HomeCoordinate home);

    record SavePlayerPlanningSnapshot(
            String saveId,
            String playerUuid,
            PlayerPreferenceProfile preferences,
            List<PersistedGoalRecord> persistedGoals,
            SessionProposalState activeSessionProposals,
            HomeCoordinate homeOrNull,
            boolean recoveredFromCorruption,
            String loadWarning) {

        public SavePlayerPlanningSnapshot {
            saveId = saveId == null ? "" : saveId.trim();
            playerUuid = playerUuid == null ? "" : playerUuid.trim();
            preferences = preferences == null ? PlayerPreferenceProfile.empty("aria") : preferences;
            persistedGoals = persistedGoals == null ? List.of() : List.copyOf(persistedGoals);
            loadWarning = loadWarning == null ? "" : loadWarning.trim();
        }

        public List<PersistedGoalRecord> activeAcceptedGoals() {
            return persistedGoals.stream()
                    .filter(g -> g.status() == PlanningGoalStatus.ACCEPTED && g.selectedByPlayer())
                    .toList();
        }

        public List<PersistedGoalRecord> pausedGoals() {
            return persistedGoals.stream()
                    .filter(g -> g.status() == PlanningGoalStatus.PAUSED && g.selectedByPlayer())
                    .toList();
        }
    }

    record SelectionResolution(
            SelectionStatus status,
            PlannedRouteCandidate matchedRoute,
            int requestedOrdinal,
            String reason) {

        public SelectionResolution {
            status = status == null ? SelectionStatus.AMBIGUOUS : status;
            reason = reason == null ? "" : reason.trim();
        }

        public boolean isMatched() {
            return status == SelectionStatus.MATCHED && matchedRoute != null;
        }

        public static SelectionResolution matched(PlannedRouteCandidate route, int ordinal) {
            return new SelectionResolution(SelectionStatus.MATCHED, route, ordinal, "matched");
        }

        public static SelectionResolution noActiveProposals() {
            return new SelectionResolution(
                    SelectionStatus.NO_ACTIVE_PROPOSALS, null, 0, "no_active_session_proposals");
        }

        public static SelectionResolution outOfRange(int requestedOrdinal, int availableCount) {
            return new SelectionResolution(
                    SelectionStatus.OUT_OF_RANGE,
                    null,
                    requestedOrdinal,
                    "requested_ordinal_" + requestedOrdinal + "_exceeds_" + availableCount);
        }

        public static SelectionResolution ambiguous(String reason) {
            return new SelectionResolution(SelectionStatus.AMBIGUOUS, null, 0, reason);
        }
    }

    enum SelectionStatus {
        MATCHED,
        NO_ACTIVE_PROPOSALS,
        OUT_OF_RANGE,
        AMBIGUOUS
    }

    record MemoryMutationOutcome(
            boolean applied,
            boolean durableWritePerformed,
            String persistedGoalId,
            String rejectionReason) {

        public MemoryMutationOutcome {
            if (persistedGoalId != null && persistedGoalId.isBlank()) {
                persistedGoalId = null;
            }
            rejectionReason = rejectionReason == null ? "" : rejectionReason.trim();
        }

        public static MemoryMutationOutcome applied(boolean durableWrite, String persistedGoalId) {
            return new MemoryMutationOutcome(true, durableWrite, persistedGoalId, "");
        }

        public static MemoryMutationOutcome rejected(String reason) {
            return new MemoryMutationOutcome(false, false, null, reason);
        }
    }

    record HomeCoordinate(String dimension, int x, int y, int z) {
        public HomeCoordinate {
            dimension = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension.trim();
        }
    }
}
