package com.aria.companion.planning;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Unified immutable snapshot input consumed by {@link AdventurePlanningService#planFromSnapshot}.
 *
 * <p>Both live Minecraft turns (assembled via {@link LivePlanningSnapshotBuilder}) and offline
 * snapshot evaluations feed this exact deterministic input structure into the same planning engine.
 * {@link #playFrequencyTelemetryNoteIgnored()} is carried purely so callers can pass telemetry notes
 * transparently while the engine guarantees they are NEVER converted into inferred player preferences.
 */
public record PlanningSnapshotInput(
        String requestId,
        SessionContext session,
        String playerMessage,
        String companionId,
        PlayerPreferenceProfile preferences,
        String playFrequencyTelemetryNoteIgnored,
        List<PlanningEvidenceItem> activeEvidence,
        List<InventoryAccountingRow> inventoryAccounting,
        boolean hasOpenVerifiedContainer,
        EvidenceStatus carriedStatus,
        List<PersistedGoalRecord> priorAcceptedGoals,
        List<PersistedGoalRecord> pausedGoals,
        ExplicitDecisionDelta explicitDecisionDelta,
        List<String> invalidatedEvidenceIds,
        long nowMs,
        PlanningQueryBudget queryBudget) {

    public PlanningSnapshotInput {
        requestId = (requestId == null || requestId.isBlank()) ? "plan-req" : requestId.trim();
        playerMessage = playerMessage == null ? "" : playerMessage.trim();
        companionId = PlanningCompanionId.fromId(companionId).id();
        preferences = preferences == null ? PlayerPreferenceProfile.empty(companionId) : preferences;
        playFrequencyTelemetryNoteIgnored = playFrequencyTelemetryNoteIgnored == null
                ? ""
                : playFrequencyTelemetryNoteIgnored.trim();
        activeEvidence = copyNonNull(activeEvidence);
        inventoryAccounting = copyNonNull(inventoryAccounting);
        carriedStatus = carriedStatus == null ? EvidenceStatus.UNKNOWN : carriedStatus;
        priorAcceptedGoals = copyNonNull(priorAcceptedGoals);
        pausedGoals = copyNonNull(pausedGoals);
        explicitDecisionDelta = explicitDecisionDelta == null
                ? ExplicitDecisionDelta.none()
                : explicitDecisionDelta;
        invalidatedEvidenceIds = copyNonBlankStrings(invalidatedEvidenceIds);
        nowMs = nowMs <= 0L ? System.currentTimeMillis() : nowMs;
        queryBudget = queryBudget == null ? PlanningQueryBudget.empty() : queryBudget;
    }

    /**
     * Explicit structured player decision delta for multi-turn evaluation or UI-driven goal actions.
     */
    public record ExplicitDecisionDelta(
            String action,
            String selectedRouteId,
            String rejectedSuggestion,
            String pausedGoalId,
            boolean explicitConfirmation) {

        public static final String ACTION_NONE = "none";
        public static final String ACTION_SELECT_ROUTE = "select_route";
        public static final String ACTION_REJECT_SUGGESTION = "reject_suggestion";
        public static final String ACTION_PAUSE_GOAL = "pause_goal";
        public static final String ACTION_ASK_CLARIFICATION = "ask_clarification";

        public ExplicitDecisionDelta {
            action = (action == null || action.isBlank())
                    ? ACTION_NONE
                    : action.trim().toLowerCase(Locale.ROOT);
            selectedRouteId = (selectedRouteId == null || selectedRouteId.isBlank())
                    ? null
                    : selectedRouteId.trim();
            rejectedSuggestion = (rejectedSuggestion == null || rejectedSuggestion.isBlank())
                    ? null
                    : rejectedSuggestion.trim();
            pausedGoalId = (pausedGoalId == null || pausedGoalId.isBlank())
                    ? null
                    : pausedGoalId.trim();
        }

        public static ExplicitDecisionDelta none() {
            return new ExplicitDecisionDelta(ACTION_NONE, null, null, null, false);
        }

        public boolean hasExplicitAction() {
            return !ACTION_NONE.equals(action);
        }
    }

    private static <T> List<T> copyNonNull(List<T> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<T> out = new ArrayList<>(source.size());
        for (T item : source) {
            if (item != null) {
                out.add(item);
            }
        }
        return List.copyOf(out);
    }

    private static List<String> copyNonBlankStrings(List<String> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(source.size());
        for (String item : source) {
            if (item != null && !item.isBlank()) {
                out.add(item.trim());
            }
        }
        return List.copyOf(out);
    }
}
