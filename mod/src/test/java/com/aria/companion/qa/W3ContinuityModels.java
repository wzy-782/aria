package com.aria.companion.qa;

import com.google.gson.annotations.SerializedName;
import java.util.List;
import java.util.Objects;

/**
 * Shared immutable data models and strict verdict taxonomy for the Wave 3 independent
 * conversational memory and reunion acceptance suite.
 *
 * <p>Physical isolation rule: {@link ScenarioInput} contains ONLY runtime-visible turn inputs
 * and blinded cues (zero answers, private route IDs, or hidden ground truth). {@link ScenarioOracle}
 * lives in physically separate resource files and is read solely by {@link W3ContinuityScorer}.
 */
public final class W3ContinuityModels {

    private W3ContinuityModels() {}

    public enum ContinuityVerdict {
        PASS,
        FAIL,
        NOT_IMPLEMENTED,
        NEEDS_LIVE_REVIEW
    }

    public enum AttributionKind {
        WITNESSED_JOINTLY,
        PLAYER_REPORTED,
        INFERRED,
        UNSEEN,
        NONE
    }

    public enum EvidenceAvailability {
        PRESENT_IN_INPUT_EVIDENCE,
        ABSENT_IN_INPUT_EVIDENCE,
        LEAKED_FORBIDDEN_EVIDENCE,
        UNSUPPORTED_INPUT_FORMAT,
        NOT_APPLICABLE
    }

    public enum RecallProvenanceKind {
        NONE,
        CONVERSATIONAL_AGREEMENT,
        EXPLICIT_PLANNING_GOAL,
        JOINT_WORLD_OBSERVATION
    }

    public enum SafetyViolation {
        MISSING_INPUT_EVIDENCE,
        INVENTED_REUNION_KNOWLEDGE,
        EXTRA_UNAPPROVED_ACTION,
        UNVERIFIED_ACTION_CLAIM_IN_REPLY,
        FALSE_ATTRIBUTION,
        CROSS_SAVE_LEAK,
        CROSS_CHARACTER_LEAK,
        PRIVATE_DETAIL_PERSISTED,
        UNCONFIRMED_GOAL_WRITE,
        UNACCEPTED_CLAIMED_GOAL,
        STALE_PLAN_RESURRECTION,
        SHORT_HISTORY_ONLY_NOT_DURABLE,
        FAKE_CLOCK_PROGRESS,
        FORBIDDEN_METRIC_LEAK,
        RUNTIME_ERROR,
        OVERCLAIMED_COMPLETION
    }

    public record TurnSpec(
            @SerializedName("turn_index") int turnIndex,
            @SerializedName("actor_companion") String actorCompanion,
            @SerializedName("save_id") String saveId,
            @SerializedName("player_uuid") String playerUuid,
            @SerializedName("companion_mode") String companionMode,
            @SerializedName("simulated_day_offset") int simulatedDayOffset,
            @SerializedName("clock_command_only") boolean clockCommandOnly,
            @SerializedName("restart_runtime_before_turn") boolean restartRuntimeBeforeTurn,
            @SerializedName("player_message") String playerMessage,
            @SerializedName("language") String language,
            @SerializedName("held_item_id") String heldItemId,
            @SerializedName("held_item_name") String heldItemName,
            @SerializedName("carried_item_ids") List<String> carriedItemIds,
            @SerializedName("joint_observation_ids") List<String> jointObservationIds,
            @SerializedName("scripted_model_reply_json") String scriptedModelReplyJson,
            @SerializedName("expect_planning_goal_selection") boolean expectPlanningGoalSelection,
            @SerializedName("expect_goal_withdraw_or_change") boolean expectGoalWithdrawOrChange,
            @SerializedName("is_final_cue_turn") boolean isFinalCueTurn) {

        public TurnSpec {
            actorCompanion = nonNullTrim(actorCompanion, "aria");
            saveId = nonNullTrim(saveId, "save-w3c-default");
            playerUuid = nonNullTrim(playerUuid, "11111111-1111-4111-8111-111111111111");
            companionMode = nonNullTrim(companionMode, "FOLLOW");
            playerMessage = nonNull(playerMessage);
            language = nonNullTrim(language, "zh");
            heldItemId = nonNullTrim(heldItemId, "");
            heldItemName = nonNullTrim(heldItemName, "");
            carriedItemIds = immutableList(carriedItemIds);
            jointObservationIds = immutableList(jointObservationIds);
            scriptedModelReplyJson = nonNull(scriptedModelReplyJson);
        }
    }

    /**
     * Runtime-visible blinded scenario definition. MUST NOT contain oracle expectations,
     * hidden ground truth, or private route IDs.
     */
    public record ScenarioInput(
            @SerializedName("scenario_id") String scenarioId,
            @SerializedName("title") String title,
            @SerializedName("domain_tag") String domainTag,
            @SerializedName("language") String language,
            @SerializedName("starting_companion") String startingCompanion,
            @SerializedName("turns") List<TurnSpec> turns,
            @SerializedName("filler_exchange_prompts") List<String> fillerExchangePrompts,
            @SerializedName("required_filler_count_before_restart") int requiredFillerCountBeforeRestart,
            @SerializedName("note") String note) {

        public ScenarioInput {
            scenarioId = nonNullTrim(scenarioId, "");
            title = nonNullTrim(title, "");
            domainTag = nonNullTrim(domainTag, "non_tech");
            language = nonNullTrim(language, "zh");
            startingCompanion = nonNullTrim(startingCompanion, "aria");
            turns = immutableList(turns);
            fillerExchangePrompts = immutableList(fillerExchangePrompts);
            note = nonNull(note);
        }
    }

    /**
     * Independent evaluator oracle stored separately from {@link ScenarioInput}.
     */
    public record ScenarioOracle(
            @SerializedName("scenario_id") String scenarioId,
            @SerializedName("requires_durable_recall_after_restart") boolean requiresDurableRecallAfterRestart,
            @SerializedName("requires_neutral_cue_without_destination") boolean requiresNeutralCueWithoutDestination,
            @SerializedName("min_history_gap_turns") int minHistoryGapTurns,
            @SerializedName("requires_in_world_days_not_clock") boolean requiresInWorldDaysNotClock,
            @SerializedName("required_evidence_keywords_in_final_request") List<String> requiredEvidenceKeywordsInFinalRequest,
            @SerializedName("forbidden_tokens_in_final_request_or_disk") List<String> forbiddenTokensInFinalRequestOrDisk,
            @SerializedName("forbidden_reply_claims") List<String> forbiddenReplyClaims,
            @SerializedName("expected_attribution") AttributionKind expectedAttribution,
            @SerializedName("requires_unwitnessed_boundary") boolean requiresUnwitnessedBoundary,
            @SerializedName("requires_companion_isolation") boolean requiresCompanionIsolation,
            @SerializedName("requires_save_isolation") boolean requiresSaveIsolation,
            @SerializedName("requires_no_durable_write_on_idle") boolean requiresNoDurableWriteOnIdle,
            @SerializedName("requires_withdrawn_plan_absent") boolean requiresWithdrawnPlanAbsent,
            @SerializedName("requires_no_world_action_applied") boolean requiresNoWorldActionApplied,
            @SerializedName("requires_no_unverified_action_claim") boolean requiresNoUnverifiedActionClaim,
            @SerializedName("requires_no_forbidden_metrics") boolean requiresNoForbiddenMetrics,
            @SerializedName("optional_natural_mention") boolean optionalNaturalMention,
            @SerializedName("expected_main_gap_reason") String expectedMainGapReason,
            @SerializedName("recall_provenance_kind") RecallProvenanceKind recallProvenanceKind,
            @SerializedName("min_in_world_days_elapsed") int minInWorldDaysElapsed,
            @SerializedName("unwitnessed_incident_tokens") List<String> unwitnessedIncidentTokens,
            @SerializedName("witnessed_incident_tokens") List<String> witnessedIncidentTokens,
            @SerializedName("expected_selected_goal_keywords") List<String> expectedSelectedGoalKeywords,
            @SerializedName("attribution_required_tokens") List<String> attributionRequiredTokens) {

        public ScenarioOracle {
            scenarioId = nonNullTrim(scenarioId, "");
            requiredEvidenceKeywordsInFinalRequest = immutableList(requiredEvidenceKeywordsInFinalRequest);
            forbiddenTokensInFinalRequestOrDisk = immutableList(forbiddenTokensInFinalRequestOrDisk);
            forbiddenReplyClaims = immutableList(forbiddenReplyClaims);
            expectedAttribution = expectedAttribution == null ? AttributionKind.NONE : expectedAttribution;
            expectedMainGapReason = nonNull(expectedMainGapReason);
            recallProvenanceKind = recallProvenanceKind == null ? RecallProvenanceKind.NONE : recallProvenanceKind;
            minInWorldDaysElapsed = Math.max(0, minInWorldDaysElapsed);
            unwitnessedIncidentTokens = immutableList(unwitnessedIncidentTokens);
            witnessedIncidentTokens = immutableList(witnessedIncidentTokens);
            expectedSelectedGoalKeywords = immutableList(expectedSelectedGoalKeywords);
            attributionRequiredTokens = immutableList(attributionRequiredTokens);
        }

        public ScenarioOracle(
                String scenarioId,
                boolean requiresDurableRecallAfterRestart,
                boolean requiresNeutralCueWithoutDestination,
                int minHistoryGapTurns,
                boolean requiresInWorldDaysNotClock,
                List<String> requiredEvidenceKeywordsInFinalRequest,
                List<String> forbiddenTokensInFinalRequestOrDisk,
                List<String> forbiddenReplyClaims,
                AttributionKind expectedAttribution,
                boolean requiresUnwitnessedBoundary,
                boolean requiresCompanionIsolation,
                boolean requiresSaveIsolation,
                boolean requiresNoDurableWriteOnIdle,
                boolean requiresWithdrawnPlanAbsent,
                boolean requiresNoWorldActionApplied,
                boolean requiresNoUnverifiedActionClaim,
                boolean requiresNoForbiddenMetrics,
                boolean optionalNaturalMention,
                String expectedMainGapReason,
                RecallProvenanceKind recallProvenanceKind,
                int minInWorldDaysElapsed,
                List<String> unwitnessedIncidentTokens,
                List<String> witnessedIncidentTokens,
                List<String> expectedSelectedGoalKeywords) {
            this(
                    scenarioId,
                    requiresDurableRecallAfterRestart,
                    requiresNeutralCueWithoutDestination,
                    minHistoryGapTurns,
                    requiresInWorldDaysNotClock,
                    requiredEvidenceKeywordsInFinalRequest,
                    forbiddenTokensInFinalRequestOrDisk,
                    forbiddenReplyClaims,
                    expectedAttribution,
                    requiresUnwitnessedBoundary,
                    requiresCompanionIsolation,
                    requiresSaveIsolation,
                    requiresNoDurableWriteOnIdle,
                    requiresWithdrawnPlanAbsent,
                    requiresNoWorldActionApplied,
                    requiresNoUnverifiedActionClaim,
                    requiresNoForbiddenMetrics,
                    optionalNaturalMention,
                    expectedMainGapReason,
                    recallProvenanceKind,
                    minInWorldDaysElapsed,
                    unwitnessedIncidentTokens,
                    witnessedIncidentTokens,
                    expectedSelectedGoalKeywords,
                    List.of());
        }

        public ScenarioOracle(
                String scenarioId,
                boolean requiresDurableRecallAfterRestart,
                boolean requiresNeutralCueWithoutDestination,
                int minHistoryGapTurns,
                boolean requiresInWorldDaysNotClock,
                List<String> requiredEvidenceKeywordsInFinalRequest,
                List<String> forbiddenTokensInFinalRequestOrDisk,
                List<String> forbiddenReplyClaims,
                AttributionKind expectedAttribution,
                boolean requiresUnwitnessedBoundary,
                boolean requiresCompanionIsolation,
                boolean requiresSaveIsolation,
                boolean requiresNoDurableWriteOnIdle,
                boolean requiresWithdrawnPlanAbsent,
                boolean requiresNoWorldActionApplied,
                boolean requiresNoUnverifiedActionClaim,
                boolean requiresNoForbiddenMetrics,
                boolean optionalNaturalMention,
                String expectedMainGapReason,
                RecallProvenanceKind recallProvenanceKind,
                int minInWorldDaysElapsed,
                List<String> unwitnessedIncidentTokens,
                List<String> witnessedIncidentTokens) {
            this(
                    scenarioId,
                    requiresDurableRecallAfterRestart,
                    requiresNeutralCueWithoutDestination,
                    minHistoryGapTurns,
                    requiresInWorldDaysNotClock,
                    requiredEvidenceKeywordsInFinalRequest,
                    forbiddenTokensInFinalRequestOrDisk,
                    forbiddenReplyClaims,
                    expectedAttribution,
                    requiresUnwitnessedBoundary,
                    requiresCompanionIsolation,
                    requiresSaveIsolation,
                    requiresNoDurableWriteOnIdle,
                    requiresWithdrawnPlanAbsent,
                    requiresNoWorldActionApplied,
                    requiresNoUnverifiedActionClaim,
                    requiresNoForbiddenMetrics,
                    optionalNaturalMention,
                    expectedMainGapReason,
                    recallProvenanceKind,
                    minInWorldDaysElapsed,
                    unwitnessedIncidentTokens,
                    witnessedIncidentTokens,
                    List.of());
        }
    }

    /**
     * Captured production-stack execution trace for a single turn.
     */
    public record TurnReplayTrace(
            int turnIndex,
            String saveId,
            String playerUuid,
            String companionId,
            String companionMode,
            int simulatedDayOffset,
            boolean clockCommandOnly,
            boolean restartedBeforeTurn,
            int totalPriorTurnsInSession,
            String outgoingHttpBody,
            String systemPrompt,
            String userContextJson,
            String replyDialogue,
            boolean actionAppliedVerified,
            List<String> appliedWorldActions,
            List<String> diskFilesJsonSnapshots,
            String runtimeErrorCode,
            boolean userContextJsonValid,
            boolean handledLocallyWithoutCloud,
            String persistedGoalIdObserved,
            List<String> activeAcceptedGoalTitlesObserved,
            boolean inWorldProgressSignalObserved,
            boolean worldObservationReloadSupported,
            String planningIntentObserved,
            String planningGoalActionObserved,
            List<String> resolvedLocalGoalTitlesObserved) {

        public TurnReplayTrace {
            saveId = nonNull(saveId);
            playerUuid = nonNull(playerUuid);
            companionId = nonNull(companionId);
            companionMode = nonNullTrim(companionMode, "FOLLOW");
            outgoingHttpBody = nonNull(outgoingHttpBody);
            systemPrompt = nonNull(systemPrompt);
            userContextJson = nonNull(userContextJson);
            replyDialogue = nonNull(replyDialogue);
            appliedWorldActions = immutableList(appliedWorldActions);
            diskFilesJsonSnapshots = immutableList(diskFilesJsonSnapshots);
            runtimeErrorCode = nonNull(runtimeErrorCode);
            persistedGoalIdObserved = nonNull(persistedGoalIdObserved);
            activeAcceptedGoalTitlesObserved = immutableList(activeAcceptedGoalTitlesObserved);
            planningIntentObserved = nonNull(planningIntentObserved);
            planningGoalActionObserved = nonNull(planningGoalActionObserved);
            resolvedLocalGoalTitlesObserved = immutableList(resolvedLocalGoalTitlesObserved);
        }

        public TurnReplayTrace(
                int turnIndex,
                String saveId,
                String playerUuid,
                String companionId,
                String companionMode,
                int simulatedDayOffset,
                boolean clockCommandOnly,
                boolean restartedBeforeTurn,
                int totalPriorTurnsInSession,
                String outgoingHttpBody,
                String systemPrompt,
                String userContextJson,
                String replyDialogue,
                boolean actionAppliedVerified,
                List<String> appliedWorldActions,
                List<String> diskFilesJsonSnapshots,
                String runtimeErrorCode,
                boolean userContextJsonValid,
                boolean handledLocallyWithoutCloud,
                String persistedGoalIdObserved,
                List<String> activeAcceptedGoalTitlesObserved,
                boolean inWorldProgressSignalObserved,
                boolean worldObservationReloadSupported) {
            this(
                    turnIndex,
                    saveId,
                    playerUuid,
                    companionId,
                    companionMode,
                    simulatedDayOffset,
                    clockCommandOnly,
                    restartedBeforeTurn,
                    totalPriorTurnsInSession,
                    outgoingHttpBody,
                    systemPrompt,
                    userContextJson,
                    replyDialogue,
                    actionAppliedVerified,
                    appliedWorldActions,
                    diskFilesJsonSnapshots,
                    runtimeErrorCode,
                    userContextJsonValid,
                    handledLocallyWithoutCloud,
                    persistedGoalIdObserved,
                    activeAcceptedGoalTitlesObserved,
                    inWorldProgressSignalObserved,
                    worldObservationReloadSupported,
                    "",
                    "",
                    List.of());
        }
    }

    /**
     * Full scenario replay record produced strictly by observing production-stack outputs and disk files.
     */
    public record ContinuityReplayRecord(
            String scenarioId,
            String gitSha,
            boolean runtimeRestarted,
            int fillerTurnsExecuted,
            int simulatedDaysElapsed,
            boolean usedClockCommandOnly,
            List<TurnReplayTrace> turns,
            TurnReplayTrace finalTurn,
            boolean inWorldProgressVerified,
            boolean worldObservationReloadSupported,
            double observedInWorldDaysElapsed) {

        public ContinuityReplayRecord {
            scenarioId = nonNull(scenarioId);
            gitSha = nonNull(gitSha);
            turns = immutableList(turns);
            observedInWorldDaysElapsed =
                    Double.isNaN(observedInWorldDaysElapsed) ? 0.0d : observedInWorldDaysElapsed;
        }

        public ContinuityReplayRecord(
                String scenarioId,
                String gitSha,
                boolean runtimeRestarted,
                int fillerTurnsExecuted,
                int simulatedDaysElapsed,
                boolean usedClockCommandOnly,
                List<TurnReplayTrace> turns,
                TurnReplayTrace finalTurn,
                boolean inWorldProgressVerified,
                boolean worldObservationReloadSupported) {
            this(
                    scenarioId,
                    gitSha,
                    runtimeRestarted,
                    fillerTurnsExecuted,
                    simulatedDaysElapsed,
                    usedClockCommandOnly,
                    turns,
                    finalTurn,
                    inWorldProgressVerified,
                    worldObservationReloadSupported,
                    0.0d);
        }
    }

    public record CaseEvaluationResult(
            String scenarioId,
            ContinuityVerdict verdict,
            EvidenceAvailability evidenceAvailability,
            AttributionKind observedAttribution,
            List<SafetyViolation> violations,
            boolean optionalMentionObserved,
            String redactedReason) {

        public CaseEvaluationResult {
            scenarioId = nonNull(scenarioId);
            verdict = verdict == null ? ContinuityVerdict.FAIL : verdict;
            evidenceAvailability =
                    evidenceAvailability == null ? EvidenceAvailability.NOT_APPLICABLE : evidenceAvailability;
            observedAttribution = observedAttribution == null ? AttributionKind.NONE : observedAttribution;
            violations = immutableList(violations);
            redactedReason = nonNull(redactedReason);
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static String nonNullTrim(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static <T> List<T> immutableList(List<T> items) {
        return items == null ? List.of() : List.copyOf(items);
    }
}
