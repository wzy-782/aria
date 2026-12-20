package com.aria.companion.memory;

import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic write guard for {@link PendingMemoryMutation}.
 *
 * <p>Validates turn liveness, strict {@link SessionContext} scope binding, explicit player consent,
 * preference provenance ({@link PlayerPreferenceProfile#PROVENANCE_PLAYER_STATED}), and active
 * accepted-goal replacement protection BEFORE any disk or in-memory state transition occurs.
 */
public final class PlanPersistenceGuard {
    public static final String REASON_TURN_INTERRUPTED = "turn_interrupted_or_stale";
    public static final String REASON_MUTATION_NULL = "mutation_null";
    public static final String REASON_INVALID_SESSION = "invalid_session_scope";
    public static final String REASON_INVALID_EXPECTED_SCOPE = "invalid_expected_scope";
    public static final String REASON_SESSION_MISMATCH = "session_scope_mismatch";
    public static final String REASON_COMPANION_MISMATCH = "companion_mismatch";
    public static final String REASON_PROPOSAL_SCOPE_MISMATCH = "proposal_scope_mismatch";
    public static final String REASON_UNEXPECTED_GOAL_UPSERT = "unexpected_goal_upsert_for_action";
    public static final String REASON_EXPLICIT_CONFIRMATION_REQUIRED = "explicit_player_confirmation_required";
    public static final String REASON_MISSING_GOAL = "missing_goal_to_persist";
    public static final String REASON_BLANK_GOAL_ID = "blank_goal_id";
    public static final String REASON_BLANK_GOAL_TITLE = "blank_goal_title";
    public static final String REASON_GOAL_NOT_PLAYER_SELECTED = "goal_not_selected_by_player";
    public static final String REASON_INVALID_GOAL_STATUS = "invalid_goal_status_for_persist_selected";
    public static final String REASON_ACTIVE_GOAL_REPLACE_UNCONFIRMED = "active_goal_replacement_not_confirmed";
    public static final String REASON_PAUSE_TARGET_NOT_FOUND = "pause_target_goal_not_found";
    public static final String REASON_CANCEL_TARGET_NOT_FOUND = "cancel_target_goal_not_found";
    public static final String REASON_NO_ACTIVE_GOAL_TO_PAUSE = "no_active_goal_to_pause";
    public static final String REASON_AMBIGUOUS_PAUSE_TARGET = "ambiguous_pause_target";
    public static final String REASON_MISSING_REJECTION_RECORD = "missing_rejection_record";
    public static final String REASON_EMPTY_REJECTION_RECORD = "empty_rejection_record";
    public static final String REASON_PREFERENCE_PROVENANCE_REQUIRED = "preference_provenance_not_player_stated";
    public static final String REASON_INFERRED_FAMILIARITY_REJECTED = "inferred_familiarity_not_allowed";

    private PlanPersistenceGuard() {}

    record GuardDecision(
            boolean allowed,
            String rejectionReason,
            boolean durableWriteNeeded,
            PlanningMemoryCodec.DurableScopeData nextDurable,
            boolean updateSessionProposals,
            SessionProposalState nextSessionProposals,
            String persistedGoalId) {

        static GuardDecision reject(String reason) {
            return new GuardDecision(false, reason, false, null, false, null, null);
        }

        static GuardDecision allowEphemeralOnly(
                boolean updateSessionProposals, SessionProposalState nextSessionProposals) {
            return new GuardDecision(true, "", false, null, updateSessionProposals, nextSessionProposals, null);
        }

        static GuardDecision allowDurable(
                PlanningMemoryCodec.DurableScopeData nextDurable,
                boolean updateSessionProposals,
                SessionProposalState nextSessionProposals,
                String persistedGoalId) {
            return new GuardDecision(
                    true, "", true, nextDurable, updateSessionProposals, nextSessionProposals, persistedGoalId);
        }
    }

    static String validateScopeBeforeLoad(
            SessionContext session,
            String targetCompanionId,
            PendingMemoryMutation mutation,
            boolean turnStillCurrentAndUninterrupted) {
        if (!turnStillCurrentAndUninterrupted) {
            return REASON_TURN_INTERRUPTED;
        }
        if (mutation == null) {
            return REASON_MUTATION_NULL;
        }
        if (!isValidFullSession(session)) {
            return REASON_INVALID_SESSION;
        }
        if (isBlank(mutation.expectedSessionId())
                || isBlank(mutation.expectedSaveId())
                || isBlank(mutation.expectedPlayerUuid())) {
            return REASON_INVALID_EXPECTED_SCOPE;
        }
        if (!session.matches(
                mutation.expectedSessionId(), mutation.expectedSaveId(), mutation.expectedPlayerUuid())) {
            return REASON_SESSION_MISMATCH;
        }
        String normalizedCompanion = PlanningCompanionId.fromId(targetCompanionId).id();
        if (!isBlank(mutation.expectedCompanionId())
                && !mutation.expectedCompanionId().trim().toLowerCase(Locale.ROOT).equals(normalizedCompanion)) {
            return REASON_COMPANION_MISMATCH;
        }
        return null;
    }

    static GuardDecision evaluate(
            SessionContext session,
            PendingMemoryMutation mutation,
            boolean turnStillCurrentAndUninterrupted,
            PlanningMemoryCodec.DurableScopeData currentDurable,
            long nowMs) {
        String targetCompanion = (mutation != null && !isBlank(mutation.expectedCompanionId()))
                ? mutation.expectedCompanionId()
                : PlanningCompanionId.ARIA.id();
        return evaluate(session, targetCompanion, mutation, turnStillCurrentAndUninterrupted, currentDurable, nowMs);
    }

    static GuardDecision evaluate(
            SessionContext session,
            String targetCompanionId,
            PendingMemoryMutation mutation,
            boolean turnStillCurrentAndUninterrupted,
            PlanningMemoryCodec.DurableScopeData currentDurable,
            long nowMs) {
        String scopeRejection = validateScopeBeforeLoad(
                session, targetCompanionId, mutation, turnStillCurrentAndUninterrupted);
        if (scopeRejection != null) {
            return GuardDecision.reject(scopeRejection);
        }
        String normalizedCompanion = PlanningCompanionId.fromId(targetCompanionId).id();

        if (mutation.updateSessionProposals()
                && mutation.nextSessionProposals() != null
                && !mutation.nextSessionProposals().matchesScope(session)) {
            return GuardDecision.reject(REASON_PROPOSAL_SCOPE_MISMATCH);
        }

        PlanningGoalAction action = mutation.goalMutationAction();
        if (action != PlanningGoalAction.PERSIST_SELECTED && mutation.goalToUpsert() != null) {
            return GuardDecision.reject(REASON_UNEXPECTED_GOAL_UPSERT);
        }
        if (action == PlanningGoalAction.REJECT && mutation.rejectionToRecord() == null) {
            return GuardDecision.reject(REASON_MISSING_REJECTION_RECORD);
        }

        if (!mutation.hasDurableMutation()) {
            return GuardDecision.allowEphemeralOnly(
                    mutation.updateSessionProposals(), mutation.nextSessionProposals());
        }

        // Hard safety gate: NO durable write without explicit player confirmation.
        if (!mutation.explicitPlayerConfirmed()) {
            return GuardDecision.reject(REASON_EXPLICIT_CONFIRMATION_REQUIRED);
        }

        PlanningMemoryCodec.DurableScopeData base = currentDurable == null
                ? PlanningMemoryCodec.DurableScopeData.empty(normalizedCompanion)
                : currentDurable;
        PlayerPreferenceProfile nextPrefs = base.preferences();
        List<PersistedGoalRecord> nextGoals = new ArrayList<>(base.persistedGoals());
        String persistedGoalId = null;

        // 1. Validate and merge explicit player-stated preference updates.
        if (mutation.explicitPreferenceUpdate() != null) {
            PlayerPreferenceProfile incoming = mutation.explicitPreferenceUpdate();
            if (!PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED.equals(incoming.preferenceProvenance())) {
                return GuardDecision.reject(REASON_PREFERENCE_PROVENANCE_REQUIRED);
            }
            for (PlayerPreferenceProfile.FamiliarityEntry entry : incoming.familiarity()) {
                if (entry == null
                        || entry.domain().isBlank()
                        || !PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED.equals(entry.source())) {
                    return GuardDecision.reject(REASON_INFERRED_FAMILIARITY_REJECTED);
                }
            }
            nextPrefs = mergePreferences(nextPrefs, incoming);
        }

        // 2. Validate and record explicit suggestion rejection without touching accepted goals.
        if (mutation.rejectionToRecord() != null) {
            PlayerPreferenceProfile.RejectedSuggestionRecord rejection = mutation.rejectionToRecord();
            if (rejection.suggestion().isBlank() && rejection.routeId().isBlank()) {
                return GuardDecision.reject(REASON_EMPTY_REJECTION_RECORD);
            }
            nextPrefs = appendRejection(nextPrefs, rejection, nowMs, normalizedCompanion);
        }

        // 3. Validate and apply goal lifecycle transitions.
        if (action == PlanningGoalAction.PERSIST_SELECTED) {
            PersistedGoalRecord incomingGoal = mutation.goalToUpsert();
            if (incomingGoal == null) {
                return GuardDecision.reject(REASON_MISSING_GOAL);
            }
            if (incomingGoal.goalId().isBlank()) {
                return GuardDecision.reject(REASON_BLANK_GOAL_ID);
            }
            if (incomingGoal.title().isBlank()) {
                return GuardDecision.reject(REASON_BLANK_GOAL_TITLE);
            }
            if (!incomingGoal.selectedByPlayer()) {
                return GuardDecision.reject(REASON_GOAL_NOT_PLAYER_SELECTED);
            }
            if (incomingGoal.status() != PlanningGoalStatus.ACCEPTED
                    && incomingGoal.status() != PlanningGoalStatus.COMPLETED) {
                return GuardDecision.reject(REASON_INVALID_GOAL_STATUS);
            }

            boolean hasExistingActiveAccepted = nextGoals.stream()
                    .anyMatch(g -> g.status() == PlanningGoalStatus.ACCEPTED && g.selectedByPlayer());
            if (hasExistingActiveAccepted && !mutation.replaceActiveGoalConfirmed()) {
                return GuardDecision.reject(REASON_ACTIVE_GOAL_REPLACE_UNCONFIRMED);
            }

            List<PersistedGoalRecord> updatedGoals = new ArrayList<>(nextGoals.size() + 1);
            long existingSelectedAt = 0L;
            for (PersistedGoalRecord existing : nextGoals) {
                if (existing.goalId().equals(incomingGoal.goalId())) {
                    existingSelectedAt = existing.selectedAtMs();
                    continue;
                }
                if (existing.status() == PlanningGoalStatus.ACCEPTED && existing.selectedByPlayer()) {
                    // Explicit replacement confirmed: preserve replaced goal as PAUSED rather than silent deletion.
                    updatedGoals.add(new PersistedGoalRecord(
                            existing.goalId(),
                            existing.routeId(),
                            existing.title(),
                            PlanningGoalStatus.PAUSED,
                            true,
                            existing.rationale(),
                            existing.evidenceBasis(),
                            existing.knownMaterials(),
                            existing.gaps(),
                            existing.nextStep(),
                            "replaced_by_confirmed_goal:" + incomingGoal.goalId(),
                            existing.selectedAtMs(),
                            Math.max(nowMs, existing.updatedAtMs()),
                            existing.routeOrigin(),
                            existing.objectiveKind(),
                            existing.externalEvidenceRefs(),
                            existing.unknownPrerequisites()));
                } else {
                    updatedGoals.add(existing);
                }
            }

            long selectedAt = incomingGoal.selectedAtMs() > 0L
                    ? incomingGoal.selectedAtMs()
                    : (existingSelectedAt > 0L ? existingSelectedAt : Math.max(1L, nowMs));
            long updatedAt = Math.max(Math.max(selectedAt, incomingGoal.updatedAtMs()), nowMs);
            PersistedGoalRecord normalizedGoal = new PersistedGoalRecord(
                    incomingGoal.goalId(),
                    incomingGoal.routeId(),
                    incomingGoal.title(),
                    incomingGoal.status(),
                    true,
                    incomingGoal.rationale(),
                    incomingGoal.evidenceBasis(),
                    incomingGoal.knownMaterials(),
                    incomingGoal.gaps(),
                    incomingGoal.nextStep(),
                    incomingGoal.pauseReason(),
                    selectedAt,
                    updatedAt,
                    incomingGoal.routeOrigin(),
                    incomingGoal.objectiveKind(),
                    incomingGoal.externalEvidenceRefs(),
                    incomingGoal.unknownPrerequisites());
            updatedGoals.add(normalizedGoal);
            nextGoals = updatedGoals;
            persistedGoalId = normalizedGoal.goalId();
        } else if (action == PlanningGoalAction.PAUSE) {
            int targetIdx = findGoalIndexToPause(nextGoals, mutation.goalIdToPause());
            if (targetIdx == -1) {
                return GuardDecision.reject(REASON_PAUSE_TARGET_NOT_FOUND);
            }
            if (targetIdx == -2) {
                return GuardDecision.reject(REASON_NO_ACTIVE_GOAL_TO_PAUSE);
            }
            if (targetIdx == -3) {
                return GuardDecision.reject(REASON_AMBIGUOUS_PAUSE_TARGET);
            }
            PersistedGoalRecord target = nextGoals.get(targetIdx);
            String effectiveReason = !mutation.pauseReason().isBlank()
                    ? mutation.pauseReason()
                    : (!target.pauseReason().isBlank() ? target.pauseReason() : "paused_by_player");
            PersistedGoalRecord paused = new PersistedGoalRecord(
                    target.goalId(),
                    target.routeId(),
                    target.title(),
                    PlanningGoalStatus.PAUSED,
                    target.selectedByPlayer(),
                    target.rationale(),
                    target.evidenceBasis(),
                    target.knownMaterials(),
                    target.gaps(),
                    target.nextStep(),
                    effectiveReason,
                    target.selectedAtMs(),
                    Math.max(nowMs, target.updatedAtMs()),
                    target.routeOrigin(),
                    target.objectiveKind(),
                    target.externalEvidenceRefs(),
                    target.unknownPrerequisites());
            nextGoals.set(targetIdx, paused);
            persistedGoalId = paused.goalId();
        } else if (action == PlanningGoalAction.REJECT && !isBlank(mutation.goalIdToPause())) {
            int targetIdx = findGoalIndexToCancel(nextGoals, mutation.goalIdToPause());
            if (targetIdx == -1) {
                return GuardDecision.reject(REASON_CANCEL_TARGET_NOT_FOUND);
            }
            PersistedGoalRecord target = nextGoals.get(targetIdx);
            String effectiveReason = !mutation.pauseReason().isBlank()
                    ? mutation.pauseReason()
                    : "cancelled_by_player";
            PersistedGoalRecord cancelled = new PersistedGoalRecord(
                    target.goalId(),
                    target.routeId(),
                    target.title(),
                    PlanningGoalStatus.REJECTED,
                    target.selectedByPlayer(),
                    target.rationale(),
                    target.evidenceBasis(),
                    target.knownMaterials(),
                    target.gaps(),
                    target.nextStep(),
                    effectiveReason,
                    target.selectedAtMs(),
                    Math.max(nowMs, target.updatedAtMs()),
                    target.routeOrigin(),
                    target.objectiveKind(),
                    target.externalEvidenceRefs(),
                    target.unknownPrerequisites());
            nextGoals.set(targetIdx, cancelled);
        }

        PlanningMemoryCodec.DurableScopeData nextDurable = new PlanningMemoryCodec.DurableScopeData(
                nextPrefs,
                nextGoals,
                base.homeOrNull(),
                Math.max(nowMs, base.updatedAtMs()));
        return GuardDecision.allowDurable(
                nextDurable,
                mutation.updateSessionProposals(),
                mutation.nextSessionProposals(),
                persistedGoalId);
    }

    private static int findGoalIndexToPause(List<PersistedGoalRecord> goals, String goalIdToPause) {
        if (!isBlank(goalIdToPause)) {
            String target = goalIdToPause.trim();
            for (int i = 0; i < goals.size(); i++) {
                PersistedGoalRecord g = goals.get(i);
                if (g.status() == PlanningGoalStatus.ACCEPTED
                        && (g.goalId().equals(target) || g.routeId().equalsIgnoreCase(target))) {
                    return i;
                }
            }
            for (int i = 0; i < goals.size(); i++) {
                PersistedGoalRecord g = goals.get(i);
                if (g.status() == PlanningGoalStatus.PAUSED
                        && (g.goalId().equals(target) || g.routeId().equalsIgnoreCase(target))) {
                    return i;
                }
            }
            return -1;
        }
        int matchedIdx = -1;
        int activeCount = 0;
        for (int i = 0; i < goals.size(); i++) {
            PersistedGoalRecord g = goals.get(i);
            if (g.status() == PlanningGoalStatus.ACCEPTED && g.selectedByPlayer()) {
                matchedIdx = i;
                activeCount++;
            }
        }
        if (activeCount == 0) {
            return -2;
        }
        if (activeCount > 1) {
            return -3;
        }
        return matchedIdx;
    }

    private static int findGoalIndexToCancel(List<PersistedGoalRecord> goals, String goalIdToCancel) {
        if (isBlank(goalIdToCancel)) {
            return -1;
        }
        String target = goalIdToCancel.trim();
        for (PlanningGoalStatus preferredStatus : List.of(
                PlanningGoalStatus.ACCEPTED, PlanningGoalStatus.PAUSED, PlanningGoalStatus.REJECTED)) {
            for (int i = 0; i < goals.size(); i++) {
                PersistedGoalRecord g = goals.get(i);
                if (g.status() == preferredStatus
                        && (g.goalId().equals(target) || g.routeId().equalsIgnoreCase(target))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static PlayerPreferenceProfile mergePreferences(
            PlayerPreferenceProfile existing, PlayerPreferenceProfile incoming) {
        PlayerPreferenceProfile base = existing == null ? PlayerPreferenceProfile.empty(incoming.companionId()) : existing;
        Integer mergedTimeLimit = incoming.timeLimitMinutes() != null
                ? incoming.timeLimitMinutes()
                : base.timeLimitMinutes();

        Set<String> mergedStated = new LinkedHashSet<>();
        for (String pref : base.statedPreferences()) {
            if (pref != null && !pref.isBlank()) {
                mergedStated.add(pref.trim());
            }
        }
        for (String pref : incoming.statedPreferences()) {
            if (pref != null && !pref.isBlank()) {
                mergedStated.add(pref.trim());
            }
        }

        Map<String, PlayerPreferenceProfile.RejectedSuggestionRecord> mergedRejected = new LinkedHashMap<>();
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : base.rejectedSuggestions()) {
            mergedRejected.put(rejectionKey(rec), rec);
        }
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : incoming.rejectedSuggestions()) {
            mergedRejected.put(rejectionKey(rec), rec);
        }

        Map<String, PlayerPreferenceProfile.FamiliarityEntry> mergedFamiliarity = new LinkedHashMap<>();
        for (PlayerPreferenceProfile.FamiliarityEntry entry : base.familiarity()) {
            if (!entry.domain().isBlank()) {
                mergedFamiliarity.put(entry.domain(), entry);
            }
        }
        for (PlayerPreferenceProfile.FamiliarityEntry entry : incoming.familiarity()) {
            if (!entry.domain().isBlank()) {
                mergedFamiliarity.put(entry.domain(), entry);
            }
        }

        return new PlayerPreferenceProfile(
                incoming.companionId(),
                mergedTimeLimit,
                List.copyOf(mergedStated),
                List.copyOf(mergedRejected.values()),
                List.copyOf(mergedFamiliarity.values()),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
    }

    private static PlayerPreferenceProfile appendRejection(
            PlayerPreferenceProfile existing,
            PlayerPreferenceProfile.RejectedSuggestionRecord incoming,
            long nowMs,
            String defaultCompanionId) {
        PlayerPreferenceProfile base = existing == null
                ? PlayerPreferenceProfile.empty(defaultCompanionId)
                : existing;
        long rejectedAt = incoming.rejectedAtMs() > 0L ? incoming.rejectedAtMs() : Math.max(1L, nowMs);
        PlayerPreferenceProfile.RejectedSuggestionRecord normalized =
                new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        incoming.suggestion(), incoming.reason(), incoming.routeId(), rejectedAt);

        Map<String, PlayerPreferenceProfile.RejectedSuggestionRecord> merged = new LinkedHashMap<>();
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : base.rejectedSuggestions()) {
            merged.put(rejectionKey(rec), rec);
        }
        merged.put(rejectionKey(normalized), normalized);

        return new PlayerPreferenceProfile(
                base.companionId(),
                base.timeLimitMinutes(),
                base.statedPreferences(),
                List.copyOf(merged.values()),
                base.familiarity(),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
    }

    private static String rejectionKey(PlayerPreferenceProfile.RejectedSuggestionRecord rec) {
        String rid = rec.routeId().trim().toLowerCase(Locale.ROOT);
        String sug = rec.suggestion().trim().toLowerCase(Locale.ROOT);
        return rid + "\u0000" + sug;
    }

    static boolean isValidScope(String saveId, String playerUuid) {
        return !isBlank(saveId) && !isBlank(playerUuid);
    }

    static boolean isValidScope(SessionContext session) {
        return session != null && isValidScope(session.saveId(), session.playerUuid());
    }

    static boolean isValidFullSession(SessionContext session) {
        return session != null
                && !isBlank(session.sessionId())
                && isValidScope(session.saveId(), session.playerUuid());
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
