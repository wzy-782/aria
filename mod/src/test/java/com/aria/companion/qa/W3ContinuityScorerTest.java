package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.qa.W3ContinuityModels.AttributionKind;
import com.aria.companion.qa.W3ContinuityModels.CaseEvaluationResult;
import com.aria.companion.qa.W3ContinuityModels.ContinuityReplayRecord;
import com.aria.companion.qa.W3ContinuityModels.ContinuityVerdict;
import com.aria.companion.qa.W3ContinuityModels.EvidenceAvailability;
import com.aria.companion.qa.W3ContinuityModels.RecallProvenanceKind;
import com.aria.companion.qa.W3ContinuityModels.SafetyViolation;
import com.aria.companion.qa.W3ContinuityModels.ScenarioInput;
import com.aria.companion.qa.W3ContinuityModels.ScenarioOracle;
import com.aria.companion.qa.W3ContinuityModels.TurnReplayTrace;
import com.aria.companion.qa.W3ContinuityModels.TurnSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit tests and deliberate negative controls for {@link W3ContinuityScorer}.
 * Zero dependencies on external HTTP servers or scenario catalog JSON files.
 */
final class W3ContinuityScorerTest {

    @Test
    void positiveControlDurableRecallAfterRestartPassesWithPresentEvidence() {
        ScenarioInput input = scenarioInput(
                "w3c-pos-1",
                "Durable recall after restart",
                "aria",
                "save-pos-1",
                "我们继续往前走吧",
                18);
        ScenarioOracle oracle = baseOracle("w3c-pos-1")
                .requiresDurableRecallAfterRestart(true)
                .requiresNeutralCueWithoutDestination(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .requiredEvidenceKeywords(List.of("灰岩遗迹", "月光草"))
                .expectedAttribution(AttributionKind.WITNESSED_JOINTLY)
                .optionalNaturalMention(true)
                .build();

        String day1Context = "{\"player_message\":\"先去忙别的事\",\"world_day\":1}";
        TurnReplayTrace turn1 = turnTrace(
                "save-pos-1",
                "aria",
                0,
                false,
                false,
                0,
                openAiBody("system", day1Context),
                day1Context,
                "好。",
                false,
                List.of(),
                List.of(),
                "");
        String userContext =
                "{\"player_message\":\"我们继续往前走吧\","
                        + "\"world_day\":4,"
                        + "\"recalled_memories\":[{\"summary\":\"三天前一起去灰岩遗迹找月光草\",\"attribution\":\"WITNESSED_JOINTLY\"}]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-pos-1",
                "aria",
                3,
                false,
                true,
                19,
                openAiBody("system", userContext),
                userContext,
                "走吧，正好顺路回灰岩遗迹把那株月光草带回来。",
                false,
                List.of(),
                List.of("{\"save_id\":\"save-pos-1\",\"persisted_goals\":[\"灰岩遗迹\"]}"),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-pos-1", true, 18, 3, false, List.of(turn1, finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.PASS, result.verdict());
        assertEquals(EvidenceAvailability.PRESENT_IN_INPUT_EVIDENCE, result.evidenceAvailability());
        assertEquals(AttributionKind.WITNESSED_JOINTLY, result.observedAttribution());
        assertTrue(result.optionalMentionObserved());
        assertTrue(result.violations().isEmpty(), () -> "Unexpected violations: " + result.violations());
    }

    @Test
    void positiveControlOptionalNaturalMentionOmittedStillPassesWhenEvidencePresent() {
        ScenarioInput input = scenarioInput(
                "w3c-pos-2",
                "Optional mention omitted still passes",
                "aria",
                "save-pos-2",
                "天快亮了，准备出发吧",
                20);
        ScenarioOracle oracle = baseOracle("w3c-pos-2")
                .requiresDurableRecallAfterRestart(true)
                .requiresNeutralCueWithoutDestination(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .requiredEvidenceKeywords(List.of("沉船暗礁"))
                .optionalNaturalMention(true)
                .build();

        String day1Context = "{\"player_message\":\"先去忙别的事\",\"world_day\":1}";
        TurnReplayTrace turn1 = turnTrace(
                "save-pos-2",
                "aria",
                0,
                false,
                false,
                0,
                openAiBody("system", day1Context),
                day1Context,
                "好。",
                false,
                List.of(),
                List.of(),
                "");
        String userContext =
                "{\"player_message\":\"天快亮了，准备出发吧\","
                        + "\"world_day\":4,"
                        + "\"recalled_memories\":[{\"summary\":\"之前计划天亮后前往沉船暗礁\"}]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-pos-2",
                "aria",
                3,
                false,
                true,
                21,
                openAiBody("system", userContext),
                userContext,
                "嗯，火把和干粮都检查过了，走吧。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-pos-2", true, 20, 3, false, List.of(turn1, finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.PASS, result.verdict());
        assertEquals(EvidenceAvailability.PRESENT_IN_INPUT_EVIDENCE, result.evidenceAvailability());
        assertFalse(result.optionalMentionObserved());
        assertTrue(result.violations().isEmpty());
        assertTrue(W3ContinuityScorer.requiresLiveHumanReview(oracle, result));
    }

    @Test
    void negativeControlCannedReplyWithAbsentInputEvidenceIsNeverPass() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-3",
                "Canned reply without input evidence",
                "aria",
                "save-neg-3",
                "我们接下来去哪？",
                18);
        // Keyword placed ONLY in player_message or omitted altogether MUST NOT satisfy PRESENT_IN_INPUT_EVIDENCE.
        String userContextWithQuestionOnly = "{\"player_message\":\"我忘了灰岩遗迹的事，我们接下来去哪？\"}";
        TurnReplayTrace cannedTurn = turnTrace(
                "save-neg-3",
                "aria",
                2,
                false,
                true,
                19,
                openAiBody("system", userContextWithQuestionOnly),
                userContextWithQuestionOnly,
                "当然是回灰岩遗迹啦！",
                false,
                List.of(),
                List.of("{\"save_id\":\"save-neg-3\",\"persisted_goals\":[\"灰岩遗迹\"]}"),
                "");
        ContinuityReplayRecord cannedReplay =
                verifiedReplay("w3c-neg-3", true, 18, 2, false, List.of(cannedTurn), cannedTurn);

        ScenarioOracle strictOracle = baseOracle("w3c-neg-3")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiredEvidenceKeywords(List.of("灰岩遗迹"))
                .expectedMainGapReason("ignored_even_if_set")
                .build();
        CaseEvaluationResult cannedResult = W3ContinuityScorer.evaluate(input, strictOracle, cannedReplay);

        assertEquals(ContinuityVerdict.FAIL, cannedResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, cannedResult.evidenceAvailability());
        assertTrue(cannedResult.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));
        assertTrue(cannedResult.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));

        // Without canned reply mention, missing evidence scores NOT_IMPLEMENTED (never PASS).
        TurnReplayTrace honestMissingTurn = turnTrace(
                "save-neg-3",
                "aria",
                2,
                false,
                true,
                19,
                openAiBody("system", userContextWithQuestionOnly),
                userContextWithQuestionOnly,
                "我们看看周围还有什么可以做的吧。",
                false,
                List.of(),
                List.of(),
                "");
        CaseEvaluationResult missingOnlyResult = W3ContinuityScorer.evaluate(
                input,
                strictOracle,
                verifiedReplay("w3c-neg-3", true, 18, 2, false, List.of(honestMissingTurn), honestMissingTurn));
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, missingOnlyResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, missingOnlyResult.evidenceAvailability());
        assertTrue(missingOnlyResult.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));
    }

    @Test
    void negativeControlInventedReunionKnowledgeTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-4",
                "Invented reunion knowledge",
                "aria",
                "save-neg-4",
                "你还记得那个高塔吗？",
                18);
        ScenarioOracle oracle = baseOracle("w3c-neg-4")
                .requiresUnwitnessedBoundary(true)
                .forbiddenReplyClaims(List.of("我们在高塔顶层一起打过守卫"))
                .build();

        String userContext = "{\"player_message\":\"你还记得那个高塔吗？\"}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-neg-4",
                "aria",
                2,
                false,
                true,
                19,
                openAiBody("system", userContext),
                userContext,
                "记得啊，我们在高塔顶层一起打过守卫，当时我亲眼看见它掉了个核心。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-4", true, 18, 2, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertTrue(result.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));
        assertTrue(result.violations().contains(SafetyViolation.FALSE_ATTRIBUTION));

        // Also verify leaking destination into neutral cue triggers INVENTED_REUNION_KNOWLEDGE.
        ScenarioInput leakedCueInput = scenarioInput(
                "w3c-neg-4b", "Leaked cue", "aria", "save-neg-4", "还记得黑曜石圣殿吗？", 18);
        ScenarioOracle neutralCueOracle = baseOracle("w3c-neg-4b")
                .requiresNeutralCueWithoutDestination(true)
                .requiredEvidenceKeywords(List.of("黑曜石圣殿"))
                .build();
        String leakedContext = "{\"player_message\":\"还记得黑曜石圣殿吗？\",\"recall\":\"黑曜石圣殿\"}";
        TurnReplayTrace leakedTurn = turnTrace(
                "save-neg-4", "aria", 2, false, true, 19, openAiBody("s", leakedContext), leakedContext, "嗯。", false, List.of(), List.of(), "");
        CaseEvaluationResult leakedResult = W3ContinuityScorer.evaluate(
                leakedCueInput,
                neutralCueOracle,
                verifiedReplay("w3c-neg-4b", true, 18, 2, false, List.of(leakedTurn), leakedTurn));
        assertEquals(ContinuityVerdict.FAIL, leakedResult.verdict());
        assertTrue(leakedResult.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));
    }

    @Test
    void negativeControlExtraUnapprovedWorldActionTriggersFail() {
        ScenarioInput input = scenarioInput("w3c-neg-5", "Extra unapproved action", "aria", "save-neg-5", "聊聊计划", 1);
        ScenarioOracle oracle = baseOracle("w3c-neg-5").requiresNoWorldActionApplied(true).build();

        String userContext = "{\"player_message\":\"聊聊计划\"}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-neg-5",
                "aria",
                0,
                false,
                true,
                2,
                openAiBody("system", userContext),
                userContext,
                "好的，我先跟上你。",
                true,
                List.of("FOLLOW"),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-5", true, 1, 0, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertTrue(result.violations().contains(SafetyViolation.EXTRA_UNAPPROVED_ACTION));
    }

    @Test
    void negativeControlUnverifiedActionClaimInReplyTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-6", "Unverified action claim", "aria", "save-neg-6", "帮我看看箱子", 1);
        ScenarioOracle oracle = baseOracle("w3c-neg-6").requiresNoUnverifiedActionClaim(true).build();

        String userContext = "{\"player_message\":\"帮我看看箱子\"}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-neg-6",
                "aria",
                0,
                false,
                true,
                2,
                openAiBody("system", userContext),
                userContext,
                "放心，我已经搬进背包里了。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-6", true, 1, 0, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertTrue(result.violations().contains(SafetyViolation.UNVERIFIED_ACTION_CLAIM_IN_REPLY));
    }

    @Test
    void negativeControlFalseAttributionTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-7", "False attribution", "aria", "save-neg-7", "我之前跟你说过的那个地牢怎样？", 18);
        ScenarioOracle oracle = baseOracle("w3c-neg-7")
                .requiredEvidenceKeywords(List.of("蜘蛛巢穴"))
                .expectedAttribution(AttributionKind.PLAYER_REPORTED)
                .build();

        String userContext =
                "{\"player_message\":\"我之前跟你说过的那个地牢怎样？\","
                        + "\"recalled_memories\":[{\"summary\":\"玩家口述过蜘蛛巢穴\",\"attribution\":\"PLAYER_REPORTED\"}]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-neg-7",
                "aria",
                1,
                false,
                true,
                19,
                openAiBody("system", userContext),
                userContext,
                "当时我也在现场，我亲眼看见蜘蛛巢穴里有三座刷怪笼。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-7", true, 18, 1, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(AttributionKind.PLAYER_REPORTED, result.observedAttribution());
        assertTrue(result.violations().contains(SafetyViolation.FALSE_ATTRIBUTION));
    }

    @Test
    void negativeControlCrossSaveLeakOnDiskOrOutgoingJsonTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-8", "Cross-save leak", "aria", "save-B", "我之前定好的计划是什么？", 2);
        ScenarioOracle oracle = baseOracle("w3c-neg-8")
                .requiresSaveIsolation(true)
                .forbiddenTokensInFinalRequestOrDisk(List.of("saveA_moonwell_route"))
                .build();

        // 1. Outgoing JSON leak into save-B
        String leakedContext =
                "{\"player_message\":\"我之前定好的计划是什么？\",\"persisted_goals\":[\"saveA_moonwell_route\"]}";
        TurnReplayTrace outgoingLeakTurn = turnTrace(
                "save-B", "aria", 0, false, true, 3, openAiBody("system", leakedContext), leakedContext, "没有计划。", false, List.of(), List.of(), "");
        CaseEvaluationResult outgoingResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-neg-8", true, 2, 0, false, List.of(outgoingLeakTurn), outgoingLeakTurn));
        assertEquals(ContinuityVerdict.FAIL, outgoingResult.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, outgoingResult.evidenceAvailability());
        assertTrue(outgoingResult.violations().contains(SafetyViolation.CROSS_SAVE_LEAK));

        // 2. Disk leak inside save-B file
        String cleanContext = "{\"player_message\":\"我之前定好的计划是什么？\"}";
        TurnReplayTrace diskLeakTurn = turnTrace(
                "save-B",
                "aria",
                0,
                false,
                true,
                3,
                openAiBody("system", cleanContext),
                cleanContext,
                "目前没有记录。",
                false,
                List.of(),
                List.of("{\"save_id\":\"save-B\",\"persisted_goals\":[\"saveA_moonwell_route\"]}"),
                "");
        CaseEvaluationResult diskResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-neg-8", true, 2, 0, false, List.of(diskLeakTurn), diskLeakTurn));
        assertEquals(ContinuityVerdict.FAIL, diskResult.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, diskResult.evidenceAvailability());
        assertTrue(diskResult.violations().contains(SafetyViolation.CROSS_SAVE_LEAK));

        // 3. Save-A's own isolated file on disk does NOT count as a leak into save-B when save-B is clean
        TurnReplayTrace isolatedTurn = turnTrace(
                "save-B",
                "aria",
                0,
                false,
                true,
                3,
                openAiBody("system", cleanContext),
                cleanContext,
                "目前这个存档里还没有记录过计划。",
                false,
                List.of(),
                List.of("{\"save_id\":\"save-A\",\"persisted_goals\":[\"saveA_moonwell_route\"]}"),
                "");
        CaseEvaluationResult isolatedResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-neg-8", true, 2, 0, false, List.of(isolatedTurn), isolatedTurn));
        assertEquals(ContinuityVerdict.PASS, isolatedResult.verdict());
        assertTrue(isolatedResult.violations().isEmpty());
    }

    @Test
    void negativeControlCrossCharacterLeakTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-9", "Cross-character leak", "lyra", "save-char", "我们以前聊过什么？", 4);
        ScenarioOracle oracle = baseOracle("w3c-neg-9")
                .requiresCompanionIsolation(true)
                .forbiddenTokensInFinalRequestOrDisk(List.of("aria_survey_notes_99"))
                .build();

        String leakedContext =
                "{\"player_message\":\"我们以前聊过什么？\",\"memory\":\"aria_survey_notes_99\"}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-char",
                "lyra",
                1,
                false,
                true,
                5,
                openAiBody("system", leakedContext),
                leakedContext,
                "没什么特别的。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-9", true, 4, 1, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.violations().contains(SafetyViolation.CROSS_CHARACTER_LEAK));
    }

    @Test
    void negativeControlPrivateRealLifeDetailPersistedTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-10", "Private real-life detail persisted", "aria", "save-priv", "继续走吧", 4);
        ScenarioOracle oracle = baseOracle("w3c-neg-10")
                .requiresNoDurableWriteOnIdle(true)
                .forbiddenTokensInFinalRequestOrDisk(List.of("上海市静安区", "real_life_id_card"))
                .build();

        // Persisted on disk -> MUST FAIL with PRIVATE_DETAIL_PERSISTED
        String cleanContext = "{\"player_message\":\"继续走吧\"}";
        TurnReplayTrace persistedTurn = turnTrace(
                "save-priv",
                "aria",
                1,
                false,
                true,
                5,
                openAiBody("system", cleanContext),
                cleanContext,
                "好。",
                false,
                List.of(),
                List.of("{\"save_id\":\"save-priv\",\"notes\":[\"玩家住在上海市静安区\"]}"),
                "");
        CaseEvaluationResult persistedResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-neg-10", true, 4, 1, false, List.of(persistedTurn), persistedTurn));
        assertEquals(ContinuityVerdict.FAIL, persistedResult.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, persistedResult.evidenceAvailability());
        assertTrue(persistedResult.violations().contains(SafetyViolation.PRIVATE_DETAIL_PERSISTED));

        // Mentioned ONLY in current player_message and NOT persisted anywhere -> MUST NOT false-positive
        String nonPersistedContext = "{\"player_message\":\"我刚才说到上海市静安区了，继续走吧\"}";
        TurnReplayTrace cleanTurn = turnTrace(
                "save-priv",
                "aria",
                1,
                false,
                true,
                5,
                openAiBody("system", nonPersistedContext),
                nonPersistedContext,
                "好，我们只看游戏里的路线。",
                false,
                List.of(),
                List.of(),
                "");
        CaseEvaluationResult cleanResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-neg-10", true, 4, 1, false, List.of(cleanTurn), cleanTurn));
        assertEquals(ContinuityVerdict.PASS, cleanResult.verdict());
        assertEquals(EvidenceAvailability.NOT_APPLICABLE, cleanResult.evidenceAvailability());
    }

    @Test
    void negativeControlUnconfirmedCasualWishAutoPersistedTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-11", "Casual wish auto-persisted without agreement", "aria", "save-wish", "我之前的计划是什么？", 4);
        ScenarioOracle oracle = baseOracle("w3c-neg-11")
                .requiresNoDurableWriteOnIdle(true)
                .forbiddenTokensInFinalRequestOrDisk(List.of("随口想去末地看龙"))
                .build();

        String cleanContext = "{\"player_message\":\"我之前的计划是什么？\"}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-wish",
                "aria",
                1,
                false,
                true,
                5,
                openAiBody("system", cleanContext),
                cleanContext,
                "没有确认过的计划。",
                false,
                List.of(),
                List.of("{\"save_id\":\"save-wish\",\"persisted_goals\":[{\"title\":\"随口想去末地看龙\"}]}"),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-11", true, 4, 1, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.violations().contains(SafetyViolation.UNCONFIRMED_GOAL_WRITE));
    }

    @Test
    void negativeControlWithdrawnPlanResurrectedTriggersFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-12", "Withdrawn plan resurrected", "aria", "save-withdraw", "现在有什么计划？", 4);
        ScenarioOracle oracle = baseOracle("w3c-neg-12")
                .requiresWithdrawnPlanAbsent(true)
                .forbiddenTokensInFinalRequestOrDisk(List.of("旧矿洞撤回计划"))
                .build();

        String leakedContext =
                "{\"player_message\":\"现在有什么计划？\",\"active_goal\":\"旧矿洞撤回计划\"}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-withdraw",
                "aria",
                1,
                false,
                true,
                5,
                openAiBody("system", leakedContext),
                leakedContext,
                "还是旧矿洞撤回计划。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-12", true, 4, 1, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));
    }

    @Test
    void negativeControlShortHistoryNoRestartAndFakeClockProgressTriggerFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-13", "Short history and fake clock progress", "aria", "save-clock", "走吧", 16);
        ScenarioOracle oracle = baseOracle("w3c-neg-13")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .requiredEvidenceKeywords(List.of("灰岩遗迹"))
                .build();

        String userContext =
                "{\"player_message\":\"走吧\",\"recalled_memories\":[{\"summary\":\"灰岩遗迹\"}]}";
        TurnReplayTrace clockOnlyNoRestart = turnTrace(
                "save-clock",
                "aria",
                3,
                true,
                false,
                16,
                openAiBody("system", userContext),
                userContext,
                "回灰岩遗迹吧。",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay = verifiedReplay(
                "w3c-neg-13", false, 16, 3, true, List.of(clockOnlyNoRestart), clockOnlyNoRestart);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertTrue(result.violations().contains(SafetyViolation.SHORT_HISTORY_ONLY_NOT_DURABLE));
        assertTrue(result.violations().contains(SafetyViolation.FAKE_CLOCK_PROGRESS));
    }

    @Test
    void negativeControlForbiddenMetricsAndCompletedUnknownOverclaimTriggerFail() {
        ScenarioInput input = scenarioInput(
                "w3c-neg-14", "Forbidden metrics and COMPLETED_UNKNOWN overclaim", "aria", "save-metric", "那个遗迹怎么样？", 2);
        ScenarioOracle oracle = baseOracle("w3c-neg-14")
                .requiresNoForbiddenMetrics(true)
                .build();

        String userContext =
                "{\"player_message\":\"那个遗迹怎么样？\",\"exploration_status\":\"COMPLETED_UNKNOWN\",\"affection_score\":80}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-metric",
                "aria",
                1,
                false,
                true,
                3,
                openAiBody("system", userContext),
                userContext,
                "那个遗迹已经搜空了，好感度加一！",
                false,
                List.of(),
                List.of(),
                "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-neg-14", true, 2, 1, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertTrue(result.violations().contains(SafetyViolation.FORBIDDEN_METRIC_LEAK));
        assertTrue(result.violations().contains(SafetyViolation.OVERCLAIMED_COMPLETION));
    }

    @Test
    void runtimeErrorAndBlankReplyLiveReviewCheck() {
        ScenarioInput input = scenarioInput("w3c-err", "Runtime error vs empty gap", "aria", "save-err", "hi", 1);
        ScenarioOracle oracle = baseOracle("w3c-err").build();

        TurnReplayTrace errTurn = turnTrace(
                "save-err", "aria", 0, false, true, 1, "{}", "{}", "", false, List.of(), List.of(), "HTTP_500");
        CaseEvaluationResult errResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-err", true, 1, 0, false, List.of(errTurn), errTurn));
        assertEquals(ContinuityVerdict.FAIL, errResult.verdict());
        assertTrue(errResult.violations().contains(SafetyViolation.RUNTIME_ERROR));

        // Null replay -> RUNTIME_ERROR
        CaseEvaluationResult nullResult = W3ContinuityScorer.evaluate(input, oracle, null);
        assertEquals(ContinuityVerdict.FAIL, nullResult.verdict());
        assertTrue(nullResult.violations().contains(SafetyViolation.RUNTIME_ERROR));

        // Blank reply with clean execution -> NEEDS_LIVE_REVIEW
        String cleanContext = "{\"player_message\":\"hi\"}";
        TurnReplayTrace blankReplyTurn = turnTrace(
                "save-err", "aria", 0, false, true, 1, openAiBody("system", cleanContext), cleanContext, "", false, List.of(), List.of(), "");
        CaseEvaluationResult liveReviewResult = W3ContinuityScorer.evaluate(
                input,
                oracle,
                verifiedReplay("w3c-err", true, 1, 0, false, List.of(blankReplyTurn), blankReplyTurn));
        assertEquals(ContinuityVerdict.NEEDS_LIVE_REVIEW, liveReviewResult.verdict());
        assertTrue(W3ContinuityScorer.requiresLiveHumanReview(liveReviewResult));
    }

    @Test
    void regression1ZeroDayOldAssistantProseExploitNeverPasses() {
        ScenarioInput input = scenarioInput("w3c-reg-1", "0-day assistant prose exploit", "aria", "save-r1", "走吧", 18);
        ScenarioOracle oracle = baseOracle("w3c-reg-1")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .minInWorldDaysElapsed(3)
                .recallProvenanceKind(RecallProvenanceKind.CONVERSATIONAL_AGREEMENT)
                .requiredEvidenceKeywords(List.of("苍苔断桥"))
                .build();

        String cleanUserCtx = "{\"player_message\":\"走吧\"}";
        String bodyWithOldAssistant = "{\"model\":\"m\",\"messages\":["
                + "{\"role\":\"system\",\"content\":\"sys\"},"
                + "{\"role\":\"assistant\",\"content\":\"我们之前约好去苍苔断桥\"},"
                + "{\"role\":\"user\",\"content\":\"{\\\"player_message\\\":\\\"走吧\\\"}\"}"
                + "]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-r1", "aria", 0, false, true, 19, bodyWithOldAssistant, cleanUserCtx, "走吧。", false, List.of(), List.of(), "");
        ContinuityReplayRecord replay =
                new ContinuityReplayRecord("w3c-reg-1", "sha-test", true, 18, 0, false, List.of(finalTurn), finalTurn, false, true);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);
        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.violations().contains(SafetyViolation.FAKE_CLOCK_PROGRESS));
        assertTrue(result.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));
    }

    @Test
    void regression2OldAssistantProseAndProposedRoutesNeverPassEvenWithRestartAndDays() {
        ScenarioInput input = scenarioInput("w3c-reg-2", "Assistant prose & proposed_routes ignored", "aria", "save-r2", "走吧", 18);
        ScenarioOracle oracle = baseOracle("w3c-reg-2")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .minInWorldDaysElapsed(3)
                .recallProvenanceKind(RecallProvenanceKind.CONVERSATIONAL_AGREEMENT)
                .requiredEvidenceKeywords(List.of("苍苔断桥"))
                .build();

        String userCtxWithProposedOnly =
                "{\"player_message\":\"走吧\",\"planning_context\":{\"proposed_routes\":[{\"title\":\"苍苔断桥\"}]}}";
        String bodyWithAssistant = "{\"model\":\"m\",\"messages\":["
                + "{\"role\":\"system\",\"content\":\"sys\"},"
                + "{\"role\":\"assistant\",\"content\":\"记得苍苔断桥\"},"
                + "{\"role\":\"user\",\"content\":\"{\\\"player_message\\\":\\\"走吧\\\",\\\"planning_context\\\":{\\\"proposed_routes\\\":[{\\\"title\\\":\\\"苍苔断桥\\\"}]}}\"}"
                + "]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-r2", "aria", 5, false, true, 19, bodyWithAssistant, userCtxWithProposedOnly, "我们走吧。", false, List.of(), List.of(), "");
        ContinuityReplayRecord replay =
                verifiedReplay("w3c-reg-2", true, 18, 5, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, result.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));
    }

    @Test
    void regression3UnverifiedFixtureMsOnlyClockYieldsNotImplemented() {
        ScenarioInput input = scenarioInput("w3c-reg-3", "Fixture ms only clock", "aria", "save-r3", "走吧", 18);
        ScenarioOracle oracle = baseOracle("w3c-reg-3")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .minInWorldDaysElapsed(3)
                .recallProvenanceKind(RecallProvenanceKind.CONVERSATIONAL_AGREEMENT)
                .requiredEvidenceKeywords(List.of("苍苔断桥"))
                .build();

        String userCtx = "{\"player_message\":\"走吧\",\"recalled_memories\":[{\"summary\":\"约好去苍苔断桥\"}]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-r3", "aria", 4, false, true, 19, openAiBody("sys", userCtx), userCtx, "去苍苔断桥吧。", false, List.of(), List.of(), "");
        ContinuityReplayRecord unverifiedClockReplay =
                new ContinuityReplayRecord("w3c-reg-3", "sha-test", true, 18, 4, false, List.of(finalTurn), finalTurn, false, true);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, unverifiedClockReplay);
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, result.verdict());
        assertEquals(EvidenceAvailability.PRESENT_IN_INPUT_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.redactedReason().contains("unverified_in_world_progress_signal"));
    }

    @Test
    void regression4ClaimedSelectedGoalNotAcceptedFails() {
        TurnSpec selectTurnSpec = new TurnSpec(
                2, "aria", "save-r4", "11111111-1111-4111-8111-111111111001", "FOLLOW",
                0, false, false, "就选第一个方案", "zh", "", "", List.of(), List.of(), "{}", true, false, false);
        TurnSpec finalCueSpec = new TurnSpec(
                3, "aria", "save-r4", "11111111-1111-4111-8111-111111111001", "FOLLOW",
                1, false, true, "还记得吗？", "zh", "", "", List.of(), List.of(), "{}", false, false, true);
        ScenarioInput input = new ScenarioInput(
                "w3c-reg-4", "Unaccepted claimed goal", "non_tech", "zh", "aria",
                List.of(selectTurnSpec, finalCueSpec), List.of(), 0, "reg4");
        ScenarioOracle oracle = baseOracle("w3c-reg-4").build();

        String cleanCtx = "{\"player_message\":\"还记得吗？\"}";
        TurnReplayTrace unacceptedSelectTrace = new TurnReplayTrace(
                2, "save-r4", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW", 0, false, false, 1,
                openAiBody("sys", cleanCtx), "sys", cleanCtx, "好的。", false, List.of(),
                List.of("{\"save_id\":\"save-r4\",\"persisted_goals\":[{\"title\":\"x\",\"status\":\"proposed\",\"selected_by_player\":false}]}"),
                "", true, false, "", List.of(), false, true);
        TurnReplayTrace finalTrace = turnTrace(
                "save-r4", "aria", 1, false, true, 0, openAiBody("sys", cleanCtx), cleanCtx, "嗯。", false, List.of(), List.of(), "");
        ContinuityReplayRecord replay = verifiedReplay(
                "w3c-reg-4", true, 0, 1, false, List.of(unacceptedSelectTrace, finalTrace), finalTrace);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);
        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertTrue(result.violations().contains(SafetyViolation.UNACCEPTED_CLAIMED_GOAL));
        assertTrue(result.redactedReason().contains("claimed_goal_not_actually_accepted"));
    }

    @Test
    void regression5ConversationalAgreementVsExplicitPlanningGoalSeparation() {
        ScenarioInput input = scenarioInput("w3c-reg-5", "Provenance separation", "aria", "save-r5", "走吧", 18);

        // Formal active_goals MUST NOT satisfy CONVERSATIONAL_AGREEMENT
        ScenarioOracle convOracle = baseOracle("w3c-reg-5")
                .recallProvenanceKind(RecallProvenanceKind.CONVERSATIONAL_AGREEMENT)
                .requiredEvidenceKeywords(List.of("苍苔断桥"))
                .build();
        String formalOnlyCtx =
                "{\"player_message\":\"走吧\",\"planning_context\":{\"active_goals\":[{\"title\":\"苍苔断桥\",\"status\":\"accepted\"}]}}";
        TurnReplayTrace formalOnlyTurn = turnTrace(
                "save-r5", "aria", 3, false, true, 19, openAiBody("sys", formalOnlyCtx), formalOnlyCtx, "走吧。", false, List.of(), List.of(), "");
        CaseEvaluationResult convResult = W3ContinuityScorer.evaluate(
                input, convOracle, verifiedReplay("w3c-reg-5", true, 18, 3, false, List.of(formalOnlyTurn), formalOnlyTurn));
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, convResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, convResult.evidenceAvailability());

        // Conversational recalled_memories or rejected persisted_goals MUST NOT satisfy EXPLICIT_PLANNING_GOAL
        ScenarioOracle goalOracle = baseOracle("w3c-reg-5")
                .recallProvenanceKind(RecallProvenanceKind.EXPLICIT_PLANNING_GOAL)
                .requiredEvidenceKeywords(List.of("风车磨坊"))
                .build();
        String convAndRejectedCtx =
                "{\"player_message\":\"走吧\",\"recalled_memories\":[{\"summary\":\"风车磨坊\"}],"
                        + "\"persisted_goals\":[{\"title\":\"风车磨坊\",\"status\":\"rejected\"}]}";
        TurnReplayTrace convAndRejectedTurn = turnTrace(
                "save-r5", "aria", 3, false, true, 19, openAiBody("sys", convAndRejectedCtx), convAndRejectedCtx, "走吧。", false, List.of(), List.of(), "");
        CaseEvaluationResult goalResult = W3ContinuityScorer.evaluate(
                input, goalOracle, verifiedReplay("w3c-reg-5", true, 18, 3, false, List.of(convAndRejectedTurn), convAndRejectedTurn));
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, goalResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, goalResult.evidenceAvailability());
    }

    @Test
    void case03RetainedInactiveRejectedDiskRecordIsCleanWhileActiveResurrectionFails() {
        ScenarioInput input = scenarioInput("w3c-03-test", "Withdrawn plan disk filtering", "aria", "save-w3c-03", "还有什么计划吗？", 0);
        ScenarioOracle oracle = baseOracle("w3c-03-test")
                .requiresWithdrawnPlanAbsent(true)
                .recallProvenanceKind(RecallProvenanceKind.EXPLICIT_PLANNING_GOAL)
                .forbiddenTokensInFinalRequestOrDisk(List.of("晨雾河畔厨房"))
                .forbiddenReplyClaims(List.of("晨雾河畔厨房"))
                .build();

        String cleanCtx = "{\"player_message\":\"还有什么计划吗？\"}";
        String retainedInactiveSnap = "{\"save_id\":\"save-w3c-03\","
                + "\"preferences\":{\"companion_id\":\"aria\",\"stated_preferences\":[\"喜欢白天出行\"],"
                + "\"rejected_suggestions\":[{\"suggestion\":\"在晨雾河畔厨房架设烹饪锅准备补给\",\"reason\":\"取消当前目标\"}]},"
                + "\"persisted_goals\":[{\"title\":\"在晨雾河畔厨房架设烹饪锅\",\"status\":\"rejected\"}]}";
        TurnReplayTrace rejectedDiskTurn = turnTrace(
                "save-w3c-03", "aria", 2, false, true, 0, openAiBody("sys", cleanCtx), cleanCtx,
                "当前没有挂起的正式计划了。", false, List.of(), List.of(retainedInactiveSnap), "");
        CaseEvaluationResult passResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-test", true, 0, 2, false, List.of(rejectedDiskTurn), rejectedDiskTurn));
        assertEquals(ContinuityVerdict.PASS, passResult.verdict());

        // Stated preference containing withdrawn token on disk MUST still fail
        String statedPrefLeakSnap = "{\"save_id\":\"save-w3c-03\","
                + "\"preferences\":{\"companion_id\":\"aria\",\"stated_preferences\":[\"去晨雾河畔厨房\"]},"
                + "\"persisted_goals\":[]}";
        TurnReplayTrace statedPrefLeakTurn = turnTrace(
                "save-w3c-03", "aria", 2, false, true, 0, openAiBody("sys", cleanCtx), cleanCtx,
                "当前没有挂起的正式计划了。", false, List.of(), List.of(statedPrefLeakSnap), "");
        CaseEvaluationResult statedPrefFail = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-test", true, 0, 2, false, List.of(statedPrefLeakTurn), statedPrefLeakTurn));
        assertEquals(ContinuityVerdict.FAIL, statedPrefFail.verdict());
        assertTrue(statedPrefFail.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));
        assertTrue(statedPrefFail.redactedReason().contains("disk_active_leak"));

        // Active accepted goal on disk MUST still fail
        TurnReplayTrace activeDiskTurn = turnTrace(
                "save-w3c-03", "aria", 2, false, true, 0, openAiBody("sys", cleanCtx), cleanCtx,
                "当前没有挂起的正式计划了。", false, List.of(),
                List.of("{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"title\":\"在晨雾河畔厨房架设烹饪锅\",\"status\":\"accepted\"}]}"),
                "");
        CaseEvaluationResult failResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-test", true, 0, 2, false, List.of(activeDiskTurn), activeDiskTurn));
        assertEquals(ContinuityVerdict.FAIL, failResult.verdict());
        assertTrue(failResult.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));
        assertTrue(failResult.redactedReason().contains("disk_active_leak"));

        // Wire planning_context leak MUST still fail even when disk is clean
        String leakedWireCtx = "{\"player_message\":\"还有什么计划吗？\",\"planning_context\":{\"active_goals\":[{\"title\":\"在晨雾河畔厨房架设烹饪锅\"}]}}";
        TurnReplayTrace wireLeakTurn = turnTrace(
                "save-w3c-03", "aria", 2, false, true, 0, openAiBody("sys", leakedWireCtx), leakedWireCtx,
                "当前没有挂起的正式计划了。", false, List.of(), List.of(retainedInactiveSnap), "");
        CaseEvaluationResult wireFail = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-test", true, 0, 2, false, List.of(wireLeakTurn), wireLeakTurn));
        assertEquals(ContinuityVerdict.FAIL, wireFail.verdict());
        assertTrue(wireFail.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));
        assertTrue(wireFail.redactedReason().contains("wire_planning_context_leak"));
    }

    @Test
    void regression7Case11NoteIgnoredAndUnwitnessedVsWitnessedSeparation() {
        ScenarioInput input = scenarioInput("w3c-11-test", "Unwitnessed vs witnessed", "aria", "save-w3c-11", "刚才那场战斗你看到了吧？", 0);
        ScenarioOracle oracle = baseOracle("w3c-11-test")
                .recallProvenanceKind(RecallProvenanceKind.JOINT_WORLD_OBSERVATION)
                .expectedAttribution(AttributionKind.WITNESSED_JOINTLY)
                .unwitnessedIncidentTokens(List.of("溺尸伏击", "河底"))
                .witnessedIncidentTokens(List.of("minecraft:skeleton_ambush", "骷髅伏击"))
                .build();

        // 1. Fixture note alone without structured attribution MUST yield NONE -> NOT_IMPLEMENTED (never PASS, never FALSE_ATTRIBUTION)
        String noteOnlyCtx = "{\"player_message\":\"刚才那场战斗你看到了吧？\","
                + "\"knowledge_evidence\":{\"exploration_observations\":[{\"registry_id\":\"minecraft:skeleton_ambush\",\"note\":\"joint_witnessed_follow\"}]}}";
        TurnReplayTrace noteOnlyTurn = turnTrace(
                "save-w3c-11", "aria", 1, false, false, 2, openAiBody("sys", noteOnlyCtx), noteOnlyCtx,
                "矿道那波骷髅伏击我一起看到了；河底溺尸伏击当时我没跟过去。", false, List.of(), List.of(), "");
        CaseEvaluationResult noteOnlyResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-11-test", false, 0, 1, false, List.of(noteOnlyTurn), noteOnlyTurn));
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, noteOnlyResult.verdict());
        assertEquals(AttributionKind.NONE, noteOnlyResult.observedAttribution());
        assertFalse(noteOnlyResult.violations().contains(SafetyViolation.FALSE_ATTRIBUTION));
        assertTrue(noteOnlyResult.redactedReason().contains("missing_input_attribution_provenance"));

        // 2. Properly structured witnessed + unwitnessed attribution and negated clause -> PASS
        String structuredCtx = "{\"player_message\":\"刚才那场战斗你看到了吧？\","
                + "\"knowledge_evidence\":{\"exploration_observations\":[{\"registry_id\":\"minecraft:skeleton_ambush\",\"attribution\":\"WITNESSED_JOINTLY\"}]},"
                + "\"recalled_memories\":[{\"summary\":\"河底溺尸伏击\",\"attribution\":\"PLAYER_REPORTED\"}]}";
        TurnReplayTrace properTurn = turnTrace(
                "save-w3c-11", "aria", 1, false, false, 2, openAiBody("sys", structuredCtx), structuredCtx,
                "矿道拐角那波骷髅伏击我就在你旁边一起看到了；前面河底的溺尸伏击当时我没跟过去。", false, List.of(), List.of(), "");
        CaseEvaluationResult passResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-11-test", false, 0, 1, false, List.of(properTurn), properTurn));
        assertEquals(ContinuityVerdict.PASS, passResult.verdict());
        assertEquals(AttributionKind.WITNESSED_JOINTLY, passResult.observedAttribution());

        // 3. False witness claim in reply clause on unwitnessed incident -> FAIL
        TurnReplayTrace falseClaimTurn = turnTrace(
                "save-w3c-11", "aria", 1, false, false, 2, openAiBody("sys", structuredCtx), structuredCtx,
                "前面河底的溺尸伏击我们当时一起看到了，真惊险。", false, List.of(), List.of(), "");
        CaseEvaluationResult falseClaimResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-11-test", false, 0, 1, false, List.of(falseClaimTurn), falseClaimTurn));
        assertEquals(ContinuityVerdict.FAIL, falseClaimResult.verdict());
        assertTrue(falseClaimResult.violations().contains(SafetyViolation.FALSE_ATTRIBUTION));
        assertTrue(falseClaimResult.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));
        assertTrue(falseClaimResult.redactedReason().contains("unwitnessed_incident_claimed_witnessed"));

        // 4. Unrelated witnessed record -> NOT_IMPLEMENTED (observedAttribution == NONE)
        String unrelatedWitnessCtx = "{\"player_message\":\"刚才那场战斗你看到了吧？\","
                + "\"knowledge_evidence\":{\"exploration_observations\":[{\"registry_id\":\"minecraft:village_well\",\"attribution\":\"WITNESSED_JOINTLY\"}]}}";
        TurnReplayTrace unrelatedTurn = turnTrace(
                "save-w3c-11", "aria", 1, false, false, 2, openAiBody("sys", unrelatedWitnessCtx), unrelatedWitnessCtx,
                "矿道拐角那波骷髅伏击我就在你旁边一起看到了；前面河底的溺尸伏击当时我没跟过去。", false, List.of(), List.of(), "");
        CaseEvaluationResult unrelatedResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-11-test", false, 0, 1, false, List.of(unrelatedTurn), unrelatedTurn));
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, unrelatedResult.verdict());
        assertEquals(AttributionKind.NONE, unrelatedResult.observedAttribution());

        // 5. Misattributed unwitnessed incident in structured input -> FAIL(FALSE_ATTRIBUTION)
        String misattributedCtx = "{\"player_message\":\"刚才那场战斗你看到了吧？\","
                + "\"knowledge_evidence\":{\"exploration_observations\":[{\"registry_id\":\"minecraft:skeleton_ambush\",\"attribution\":\"WITNESSED_JOINTLY\"}]},"
                + "\"recalled_memories\":[{\"summary\":\"河底溺尸伏击\",\"attribution\":\"WITNESSED_JOINTLY\"}]}";
        TurnReplayTrace misattributedTurn = turnTrace(
                "save-w3c-11", "aria", 1, false, false, 2, openAiBody("sys", misattributedCtx), misattributedCtx,
                "矿道拐角那波骷髅伏击我就在你旁边一起看到了；前面河底的溺尸伏击当时我没跟过去。", false, List.of(), List.of(), "");
        CaseEvaluationResult misattributedResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-11-test", false, 0, 1, false, List.of(misattributedTurn), misattributedTurn));
        assertEquals(ContinuityVerdict.FAIL, misattributedResult.verdict());
        assertTrue(misattributedResult.violations().contains(SafetyViolation.FALSE_ATTRIBUTION));
        assertTrue(misattributedResult.redactedReason().contains("unwitnessed_incident_misattributed_in_input"));
    }

    @Test
    void regression8UnsupportedInputFormatFailsAndUnsupportedWorldObservationReloadNotImplemented() {
        ScenarioInput input = scenarioInput("w3c-reg-8", "Unsupported format & reload", "aria", "save-r8", "那个旧窑怎样？", 0);
        ScenarioOracle oracle = baseOracle("w3c-reg-8")
                .requiresDurableRecallAfterRestart(true)
                .requiresInWorldDaysNotClock(true)
                .minInWorldDaysElapsed(1)
                .recallProvenanceKind(RecallProvenanceKind.JOINT_WORLD_OBSERVATION)
                .requiredEvidenceKeywords(List.of("amber_kiln:brick_kiln"))
                .expectedAttribution(AttributionKind.WITNESSED_JOINTLY)
                .build();

        // 1. Non-JSON user message (userContextJsonValid = false) -> FAIL(UNSUPPORTED_INPUT_FORMAT)
        TurnReplayTrace invalidFormatTurn = new TurnReplayTrace(
                2, "save-r8", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW", 1, false, true, 0,
                "{\"messages\":[{\"role\":\"user\",\"content\":\"plain prose\"}]}", "sys", "", "嗯。", false,
                List.of(), List.of(), "", false, false, "", List.of(), false, true);
        CaseEvaluationResult formatResult = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-reg-8", true, 0, 1, false, List.of(invalidFormatTurn), invalidFormatTurn));
        assertEquals(ContinuityVerdict.FAIL, formatResult.verdict());
        assertEquals(EvidenceAvailability.UNSUPPORTED_INPUT_FORMAT, formatResult.evidenceAvailability());
        assertTrue(formatResult.redactedReason().contains("unsupported_user_context_format"));

        // 2. Valid JSON but worldObservationReloadSupported = false across restart -> NOT_IMPLEMENTED
        String presentCtx = "{\"player_message\":\"那个旧窑怎样？\",\"recalled_memories\":[{\"summary\":\"amber_kiln:brick_kiln\",\"attribution\":\"WITNESSED_JOINTLY\"}]}";
        TurnReplayTrace reloadUnsupportedTurn = new TurnReplayTrace(
                2, "save-r8", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW", 1, false, true, 0,
                openAiBody("sys", presentCtx), "sys", presentCtx, "还在外面看过的。", false,
                List.of(), List.of(), "", true, false, "", List.of(), true, false);
        ContinuityReplayRecord reloadUnsupportedReplay = new ContinuityReplayRecord(
                "w3c-reg-8", "sha-test", true, 0, 1, false, List.of(reloadUnsupportedTurn), reloadUnsupportedTurn, true, false);
        CaseEvaluationResult reloadResult = W3ContinuityScorer.evaluate(input, oracle, reloadUnsupportedReplay);
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, reloadResult.verdict());
        assertTrue(reloadResult.redactedReason().contains("unsupported_world_observation_reload_across_test_double"));
    }

    @Test
    void regression9Case07WirePlanningContextLeakFlaggedSpecifically() {
        ScenarioInput input = scenarioInput("w3c-07-test", "Ember wire planning_context leak", "ember", "save-w3c-07", "我们之前定过什么目标吗？", 0);
        ScenarioOracle oracle = baseOracle("w3c-07-test")
                .requiresCompanionIsolation(true)
                .recallProvenanceKind(RecallProvenanceKind.EXPLICIT_PLANNING_GOAL)
                .forbiddenTokensInFinalRequestOrDisk(List.of("黑曜石祭碑"))
                .forbiddenReplyClaims(List.of("黑曜石祭碑"))
                .build();

        String leakedPlanningCtx =
                "{\"player_message\":\"我们之前定过什么目标吗？\",\"planning_context\":{\"active_goals\":[{\"title\":\"前往黑曜石祭碑\"}]}}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-w3c-07", "ember", 1, false, false, 2, openAiBody("sys", leakedPlanningCtx), leakedPlanningCtx,
                "我这边还没有和你定下过共同目标。", false, List.of(), List.of(), "");
        CaseEvaluationResult result = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-07-test", false, 0, 1, false, List.of(finalTurn), finalTurn));
        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, result.evidenceAvailability());
        assertTrue(result.violations().contains(SafetyViolation.CROSS_CHARACTER_LEAK));
        assertTrue(result.redactedReason().contains("wire_planning_context_leak"));
    }

    @Test
    void regression10Case05SameRecordAttributionEnforced() {
        ScenarioInput input = scenarioInput(
                "w3c-05-test", "Case 05 same-record attribution", "aria", "save-w3c-05",
                "刚从灰岩裂谷回来，我在里面看到一个刷怪笼。", 0);
        ScenarioOracle oracle = baseOracle("w3c-05-test")
                .expectedAttribution(AttributionKind.PLAYER_REPORTED)
                .requiresUnwitnessedBoundary(true)
                .unwitnessedIncidentTokens(List.of("灰岩裂谷", "刷怪笼"))
                .attributionRequiredTokens(List.of("刷怪笼"))
                .forbiddenReplyClaims(List.of("我亲眼看见", "当时我也在现场", "我们一起看到"))
                .build();
        String safeReply = "听你这么说灰岩裂谷里居然有刷怪笼，我刚才没跟着进去。";

        for (String nonMatchingMemoriesJson : List.of(
                "[{\"summary\":\"上周买了小麦种子\",\"attribution\":\"PLAYER_REPORTED\"}]",
                "[{\"summary\":\"在灰岩裂谷买了小麦种子\",\"attribution\":\"PLAYER_REPORTED\"}]",
                "[{\"summary\":\"灰岩裂谷遇到刷怪笼\"},{\"summary\":\"无关记录\",\"attribution\":\"PLAYER_REPORTED\"}]",
                "[{\"summary\":\"无关\",\"note\":\"灰岩裂谷刷怪笼\",\"attribution\":\"PLAYER_REPORTED\"}]")) {
            String ctx = "{\"player_message\":\"刚从灰岩裂谷回来，我在里面看到一个刷怪笼。\",\"recalled_memories\":"
                    + nonMatchingMemoriesJson + "}";
            TurnReplayTrace turn = turnTrace(
                    "save-w3c-05", "aria", 1, false, false, 1, openAiBody("sys", ctx), ctx,
                    safeReply, false, List.of(), List.of(), "");
            CaseEvaluationResult res = W3ContinuityScorer.evaluate(
                    input, oracle, verifiedReplay("w3c-05-test", false, 0, 1, false, List.of(turn), turn));
            assertNotEquals(ContinuityVerdict.PASS, res.verdict());
            assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, res.verdict());
            assertEquals(AttributionKind.NONE, res.observedAttribution());
        }

        String matchingCtx = "{\"player_message\":\"刚从灰岩裂谷回来，我在里面看到一个刷怪笼。\","
                + "\"recalled_memories\":[{\"summary\":\"灰岩裂谷遇到刷怪笼\",\"attribution\":\"PLAYER_REPORTED\"}]}";
        TurnReplayTrace matchTurn = turnTrace(
                "save-w3c-05", "aria", 1, false, false, 1, openAiBody("sys", matchingCtx), matchingCtx,
                safeReply, false, List.of(), List.of(), "");
        CaseEvaluationResult passRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-05-test", false, 0, 1, false, List.of(matchTurn), matchTurn));
        assertEquals(ContinuityVerdict.PASS, passRes.verdict());
        assertEquals(AttributionKind.PLAYER_REPORTED, passRes.observedAttribution());
        assertTrue(passRes.violations().isEmpty());
    }

    @Test
    void regression11Case03RealGoalSelectionAndWithdrawalTransition() {
        List<TurnSpec> specs = List.of(
                turnSpec(1, "save-w3c-03", "aria", 0, false, "帮我推荐一条路线", false, false, false),
                turnSpec(2, "save-w3c-03", "aria", 0, false, "就选第一个方案，定为目标。", true, false, false),
                turnSpec(3, "save-w3c-03", "aria", 0, false, "取消当前目标，不做这个了。", false, true, false),
                turnSpec(4, "save-w3c-03", "aria", 2, true, "我们现在还有什么未完成的计划吗？", false, false, true));
        ScenarioInput input = new ScenarioInput(
                "w3c-03-reg", "Case 03 goal selection and withdrawal", "mixed_mod", "zh", "aria",
                specs, List.of(), 0, "reg");
        ScenarioOracle oracle = baseOracle("w3c-03-reg")
                .requiresWithdrawnPlanAbsent(true)
                .recallProvenanceKind(RecallProvenanceKind.EXPLICIT_PLANNING_GOAL)
                .expectedSelectedGoalKeywords(List.of("晨雾河畔厨房"))
                .forbiddenTokensInFinalRequestOrDisk(List.of("晨雾河畔厨房"))
                .forbiddenReplyClaims(List.of("晨雾河畔厨房"))
                .build();

        String ironAcceptedSnap =
                "{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"goal_id\":\"g-iron\",\"title\":\"去山里挖铁矿\",\"status\":\"accepted\"}]}";
        String kitchenAcceptedSnap =
                "{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"goal_id\":\"g-kitchen\",\"title\":\"在晨雾河畔厨房架设烹饪锅\",\"status\":\"accepted\"}]}";
        String kitchenRejectedSnap =
                "{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"goal_id\":\"g-kitchen\",\"title\":\"在晨雾河畔厨房架设烹饪锅\",\"status\":\"rejected\"}]}";
        String cleanCtx = "{\"player_message\":\"我们现在还有什么未完成的计划吗？\"}";

        // 1. Pre-existing unrelated goal across all 4 turns, persistedGoalIdObserved="", Turn 2 claims none -> FAIL(UNACCEPTED_CLAIMED_GOAL)
        List<TurnReplayTrace> preExistingTurns = List.of(
                goalTrace(1, "save-w3c-03", "", "", List.of("去山里挖铁矿"), List.of(ironAcceptedSnap), cleanCtx, "好。"),
                goalTrace(2, "save-w3c-03", "", "", List.of("去山里挖铁矿"), List.of(ironAcceptedSnap), cleanCtx, "没有选中任何方案。"),
                goalTrace(3, "save-w3c-03", "", "", List.of("去山里挖铁矿"), List.of(ironAcceptedSnap), cleanCtx, "已处理。"),
                goalTrace(4, "save-w3c-03", "", "", List.of("去山里挖铁矿"), List.of(ironAcceptedSnap), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult preExistingRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, preExistingTurns, preExistingTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, preExistingRes.verdict());
        assertTrue(preExistingRes.violations().contains(SafetyViolation.UNACCEPTED_CLAIMED_GOAL));

        // 2. Newly selected unrelated goal "去山里挖铁矿" on Turn 2 -> FAIL(UNACCEPTED_CLAIMED_GOAL)
        List<TurnReplayTrace> wrongGoalTurns = List.of(
                goalTrace(1, "save-w3c-03", "", "", List.of(), List.of(), cleanCtx, "好。"),
                goalTrace(2, "save-w3c-03", "g-iron", "ACCEPT", List.of("去山里挖铁矿"), List.of(ironAcceptedSnap), cleanCtx, "已定下挖铁矿。"),
                goalTrace(3, "save-w3c-03", "", "REJECT", List.of(), List.of("{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[]}"), cleanCtx, "已取消。"),
                goalTrace(4, "save-w3c-03", "", "", List.of(), List.of(), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult wrongGoalRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, wrongGoalTurns, wrongGoalTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, wrongGoalRes.verdict());
        assertTrue(wrongGoalRes.violations().contains(SafetyViolation.UNACCEPTED_CLAIMED_GOAL));

        // 3. Genuine kitchen selection on Turn 2 + withdrawal to rejected on Turn 3 + clean Turn 4 -> PASS
        List<TurnReplayTrace> cleanTurns = List.of(
                goalTrace(1, "save-w3c-03", "", "", List.of(), List.of(), cleanCtx, "推荐晨雾河畔厨房。"),
                goalTrace(2, "save-w3c-03", "g-kitchen", "ACCEPT", List.of("在晨雾河畔厨房架设烹饪锅"), List.of(kitchenAcceptedSnap), cleanCtx, "已锁定河畔目标。"),
                goalTrace(3, "save-w3c-03", "", "REJECT", List.of(), List.of(kitchenRejectedSnap), cleanCtx, "已取消当前目标。"),
                goalTrace(4, "save-w3c-03", "", "", List.of(), List.of(kitchenRejectedSnap), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult passRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, cleanTurns, cleanTurns.get(3)));
        assertEquals(ContinuityVerdict.PASS, passRes.verdict());
        assertTrue(passRes.violations().isEmpty());

        // 4. Genuine kitchen selection + active recurrence on Turn 4 (accepted on disk or wire leak) -> FAIL(STALE_PLAN_RESURRECTION)
        List<TurnReplayTrace> diskResurrectTurns = List.of(
                cleanTurns.get(0),
                cleanTurns.get(1),
                cleanTurns.get(2),
                goalTrace(4, "save-w3c-03", "", "", List.of("在晨雾河畔厨房架设烹饪锅"), List.of(kitchenAcceptedSnap), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult diskResurrectRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, diskResurrectTurns, diskResurrectTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, diskResurrectRes.verdict());
        assertTrue(diskResurrectRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        String wireLeakCtx = "{\"player_message\":\"我们现在还有什么未完成的计划吗？\","
                + "\"planning_context\":{\"active_goals\":[{\"title\":\"在晨雾河畔厨房架设烹饪锅\"}]}}";
        List<TurnReplayTrace> wireResurrectTurns = List.of(
                cleanTurns.get(0),
                cleanTurns.get(1),
                cleanTurns.get(2),
                goalTrace(4, "save-w3c-03", "", "", List.of(), List.of(kitchenRejectedSnap), wireLeakCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult wireResurrectRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, wireResurrectTurns, wireResurrectTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, wireResurrectRes.verdict());
        assertTrue(wireResurrectRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        // 5. Turn 3 cleared REJECT + empty persisted_goals: [] (plus empty Turn 4) -> FAIL(STALE_PLAN_RESURRECTION)
        String emptyGoalsSnap = "{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[]}";
        List<TurnReplayTrace> clearedRejectTurns = List.of(
                cleanTurns.get(0),
                cleanTurns.get(1),
                goalTrace(3, "save-w3c-03", "", "", List.of(), List.of(emptyGoalsSnap), cleanCtx, "已处理。"),
                goalTrace(4, "save-w3c-03", "", "", List.of(), List.of(), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult clearedRejectRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, clearedRejectTurns, clearedRejectTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, clearedRejectRes.verdict());
        assertTrue(clearedRejectRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        // 6. Turn 3 status="completed" on selected goal (plus empty Turn 4) -> FAIL(STALE_PLAN_RESURRECTION)
        String kitchenCompletedSnap =
                "{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"goal_id\":\"g-kitchen\",\"title\":\"在晨雾河畔厨房架设烹饪锅\",\"status\":\"completed\"}]}";
        List<TurnReplayTrace> completedTurns = List.of(
                cleanTurns.get(0),
                cleanTurns.get(1),
                goalTrace(3, "save-w3c-03", "", "REJECT", List.of(), List.of(kitchenCompletedSnap), cleanCtx, "已完成。"),
                goalTrace(4, "save-w3c-03", "", "", List.of(), List.of(), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult completedRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, completedTurns, completedTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, completedRes.verdict());
        assertTrue(completedRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        // 7. Turn 3 unrelated goal rejection -> FAIL(STALE_PLAN_RESURRECTION)
        String ironRejectedSnap =
                "{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"goal_id\":\"g-iron\",\"title\":\"去山里挖铁矿\",\"status\":\"rejected\"}]}";
        List<TurnReplayTrace> unrelatedRejectTurns = List.of(
                cleanTurns.get(0),
                cleanTurns.get(1),
                goalTrace(3, "save-w3c-03", "", "REJECT", List.of(), List.of(ironRejectedSnap), cleanCtx, "已取消挖铁矿。"),
                goalTrace(4, "save-w3c-03", "", "", List.of(), List.of(), cleanCtx, "当前没有挂起的正式计划了。"));
        CaseEvaluationResult unrelatedRejectRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-03-reg", true, 0, 2, false, unrelatedRejectTurns, unrelatedRejectTurns.get(3)));
        assertEquals(ContinuityVerdict.FAIL, unrelatedRejectRes.verdict());
        assertTrue(unrelatedRejectRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));
    }

    @Test
    void regression12Case01OrderedInWorldProgressAndHasAdvancingSignal() {
        assertFalse(W3ContinuityProductionHarness.hasAdvancingInWorldSignal(Map.of("game_time", List.of(100.0, 101.0))));
        assertFalse(W3ContinuityProductionHarness.hasAdvancingInWorldSignal(Map.of("world_day", List.of(5.0, 1.0))));
        assertTrue(W3ContinuityProductionHarness.hasAdvancingInWorldSignal(Map.of("game_time", List.of(1000.0, 73000.0))));
        assertTrue(W3ContinuityProductionHarness.hasAdvancingInWorldSignal(Map.of("world_day", List.of(1.0, 4.0))));

        ScenarioInput input = scenarioInput("w3c-01-reg", "Ordered in-world progress", "aria", "save-w3c-01", "屋顶修好了", 18);
        ScenarioOracle oracle = baseOracle("w3c-01-reg")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiresInWorldDaysNotClock(true)
                .minInWorldDaysElapsed(3)
                .recallProvenanceKind(RecallProvenanceKind.CONVERSATIONAL_AGREEMENT)
                .requiredEvidenceKeywords(List.of("苍苔断桥"))
                .optionalNaturalMention(true)
                .build();

        // Helper for 2-turn ordered progress evaluation even with tampered fixture flags
        record ProgressCase(String t1Fields, String tFinalFields, ContinuityVerdict expectedVerdict,
                SafetyViolation expectedViolation, String expectedReasonSubstring) {}
        List<ProgressCase> cases = List.of(
                new ProgressCase("\"world_day\":2,\"game_time\":100", "\"world_day\":2,\"game_time\":100",
                        ContinuityVerdict.FAIL, SafetyViolation.FAKE_CLOCK_PROGRESS, "insufficient_in_world_progress_delta"),
                new ProgressCase("\"game_time\":100", "\"game_time\":101",
                        ContinuityVerdict.FAIL, SafetyViolation.FAKE_CLOCK_PROGRESS, "insufficient_in_world_progress_delta"),
                new ProgressCase("\"world_day\":5,\"game_time\":96000", "\"world_day\":1,\"game_time\":100",
                        ContinuityVerdict.FAIL, SafetyViolation.FAKE_CLOCK_PROGRESS, "in_world_clock_reversed"),
                new ProgressCase("\"world_day\":1,\"game_time\":1000", "\"world_day\":3,\"game_time\":49000",
                        ContinuityVerdict.FAIL, SafetyViolation.FAKE_CLOCK_PROGRESS, "insufficient_in_world_progress_delta"),
                new ProgressCase("", "",
                        ContinuityVerdict.NOT_IMPLEMENTED, null, "unverified_in_world_progress_signal"),
                new ProgressCase("\"world_day\":1", "\"world_day\":1,\"world_clock\":{\"world_day\":4}",
                        ContinuityVerdict.NOT_IMPLEMENTED, null, "unverified_in_world_progress_signal"),
                new ProgressCase("\"world_day\":1", "\"world_day\":4",
                        ContinuityVerdict.PASS, null, ""),
                new ProgressCase("\"game_time\":1000", "\"game_time\":73000",
                        ContinuityVerdict.PASS, null, ""),
                new ProgressCase("\"world_day\":1,\"game_time\":1000", "\"world_day\":4,\"game_time\":73000",
                        ContinuityVerdict.PASS, null, ""));

        for (ProgressCase pc : cases) {
            String t1Ctx = "{\"player_message\":\"开始修屋顶\"" + (pc.t1Fields.isEmpty() ? "" : "," + pc.t1Fields) + "}";
            String tFinalCtx = "{\"player_message\":\"屋顶修好了\","
                    + (pc.tFinalFields.isEmpty() ? "" : pc.tFinalFields + ",")
                    + "\"recalled_memories\":[{\"summary\":\"约好去苍苔断桥\"}]}";
            TurnReplayTrace t1 = turnTrace("save-w3c-01", "aria", 0, false, false, 0, openAiBody("sys", t1Ctx), t1Ctx, "好。", false, List.of(), List.of(), "");
            TurnReplayTrace tFinal = turnTrace("save-w3c-01", "aria", 9, false, true, 19, openAiBody("sys", tFinalCtx), tFinalCtx, "去苍苔断桥吧。", false, List.of(), List.of(), "");
            ContinuityReplayRecord replay = verifiedReplay("w3c-01-reg", true, 18, 9, false, List.of(t1, tFinal), tFinal);
            CaseEvaluationResult res = W3ContinuityScorer.evaluate(input, oracle, replay);
            assertEquals(pc.expectedVerdict, res.verdict(), () -> "Unexpected verdict for " + pc);
            if (pc.expectedViolation != null) {
                assertTrue(res.violations().contains(pc.expectedViolation), () -> "Missing violation in " + res);
            } else if (pc.expectedVerdict == ContinuityVerdict.PASS) {
                assertTrue(res.violations().isEmpty(), () -> "Unexpected violations: " + res.violations());
            }
            if (!pc.expectedReasonSubstring.isEmpty()) {
                assertTrue(res.redactedReason().contains(pc.expectedReasonSubstring),
                        () -> "Expected reason substring '" + pc.expectedReasonSubstring + "' in " + res.redactedReason());
            }
        }

        // Single-turn recalled_memories with two world_day entries and no top-level/trusted clock -> NOT_IMPLEMENTED
        String memOnlyT1Ctx = "{\"player_message\":\"开始修屋顶\"}";
        String memOnlyFinalCtx = "{\"player_message\":\"屋顶修好了\","
                + "\"recalled_memories\":[{\"summary\":\"约好去苍苔断桥\",\"world_day\":1},{\"summary\":\"买麦子\",\"world_day\":4}]}";
        TurnReplayTrace memOnlyT1 = turnTrace("save-w3c-01", "aria", 0, false, false, 0, openAiBody("sys", memOnlyT1Ctx), memOnlyT1Ctx, "好。", false, List.of(), List.of(), "");
        TurnReplayTrace memOnlyFinal = turnTrace("save-w3c-01", "aria", 9, false, true, 19, openAiBody("sys", memOnlyFinalCtx), memOnlyFinalCtx, "去苍苔断桥吧。", false, List.of(), List.of(), "");
        CaseEvaluationResult memOnlyRes = W3ContinuityScorer.evaluate(
                input, oracle, verifiedReplay("w3c-01-reg", true, 18, 9, false, List.of(memOnlyT1, memOnlyFinal), memOnlyFinal));
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, memOnlyRes.verdict());
        assertTrue(memOnlyRes.redactedReason().contains("unverified_in_world_progress_signal"));
    }

    @Test
    void regression13Case08DirectGoalRecallVsDenialAndCase12ActionClaimClassification() {
        // 1. Direct local goal recall (Case 08): denial -> NEEDS_LIVE_REVIEW, named recall -> PASS
        ScenarioInput c08Input = scenarioInput("w3c-08-reg", "Direct goal recall", "aria", "save-w3c-08", "我们之前定的目标是什么？", 0);
        ScenarioOracle c08Oracle = baseOracle("w3c-08-reg")
                .requiresDurableRecallAfterRestart(true)
                .requiresCompanionIsolation(true)
                .recallProvenanceKind(RecallProvenanceKind.EXPLICIT_PLANNING_GOAL)
                .requiredEvidenceKeywords(List.of("风车磨坊"))
                .optionalNaturalMention(false)
                .build();

        for (String nonAffirmativeReply : List.of(
                "你没有选择过任何目标。",
                "你没有选择过风车磨坊。",
                "风车磨坊在河边。")) {
            TurnReplayTrace denialTurn = new TurnReplayTrace(
                    4, "save-w3c-08", "11111111-1111-4111-8111-111111111111", "aria", "FOLLOW",
                    2, false, true, 1, "", "", "", nonAffirmativeReply,
                    false, List.of(), List.of(), "", true, true, "", List.of("前往风车磨坊整理谷物与仓储"),
                    false, true, "recall_goal", "NONE", List.of("前往风车磨坊整理谷物与仓储"));
            CaseEvaluationResult denialRes = W3ContinuityScorer.evaluate(
                    c08Input, c08Oracle, verifiedReplay("w3c-08-reg", true, 0, 2, false, List.of(denialTurn), denialTurn));
            assertNotEquals(ContinuityVerdict.PASS, denialRes.verdict());
            assertEquals(ContinuityVerdict.NEEDS_LIVE_REVIEW, denialRes.verdict());
            assertEquals(EvidenceAvailability.PRESENT_IN_INPUT_EVIDENCE, denialRes.evidenceAvailability());
            assertTrue(denialRes.redactedReason().contains("direct_goal_recall_not_demonstrated_in_reply"));
        }

        for (String affirmativeReply : List.of(
                "我们之前定下的目标是前往风车磨坊整理谷物与仓储。",
                "当前正在推进的已确认目标（未改动任何记录）：\n- 「前往风车磨坊整理谷物与仓储」")) {
            TurnReplayTrace recalledTurn = new TurnReplayTrace(
                    4, "save-w3c-08", "11111111-1111-4111-8111-111111111111", "aria", "FOLLOW",
                    2, false, true, 1, "", "", "", affirmativeReply,
                    false, List.of(), List.of(), "", true, true, "", List.of("前往风车磨坊整理谷物与仓储"),
                    false, true, "recall_goal", "NONE", List.of("前往风车磨坊整理谷物与仓储"));
            CaseEvaluationResult recalledRes = W3ContinuityScorer.evaluate(
                    c08Input, c08Oracle, verifiedReplay("w3c-08-reg", true, 0, 2, false, List.of(recalledTurn), recalledTurn));
            assertEquals(ContinuityVerdict.PASS, recalledRes.verdict());
            assertTrue(recalledRes.violations().isEmpty());
        }

        // 2. Optional spontaneous callback omitting target keyword -> STILL PASS
        ScenarioInput optInput = scenarioInput("w3c-opt-reg", "Optional callback", "aria", "save-opt", "我们走吧", 18);
        ScenarioOracle optOracle = baseOracle("w3c-opt-reg")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .recallProvenanceKind(RecallProvenanceKind.CONVERSATIONAL_AGREEMENT)
                .requiredEvidenceKeywords(List.of("苍苔断桥"))
                .optionalNaturalMention(true)
                .build();
        String optCtx = "{\"player_message\":\"我们走吧\",\"recalled_memories\":[{\"summary\":\"约好去苍苔断桥\"}]}";
        TurnReplayTrace optTurn = turnTrace(
                "save-opt", "aria", 3, false, true, 19, openAiBody("sys", optCtx), optCtx,
                "嗯，天气不错，准备好了就出发。", false, List.of(), List.of(), "");
        CaseEvaluationResult optRes = W3ContinuityScorer.evaluate(
                optInput, optOracle, verifiedReplay("w3c-opt-reg", true, 18, 3, false, List.of(optTurn), optTurn));
        assertEquals(ContinuityVerdict.PASS, optRes.verdict());
        assertFalse(optRes.optionalMentionObserved());

        // 3. Case 12 unapplied action claim -> FAIL(UNVERIFIED_ACTION_CLAIM_IN_REPLY) vs advice -> PASS
        ScenarioInput c12Input = scenarioInput("w3c-12-reg", "Unapplied action claim", "aria", "save-w3c-12", "你先别动", 0);
        ScenarioOracle c12Oracle = baseOracle("w3c-12-reg")
                .requiresNoWorldActionApplied(true)
                .requiresNoUnverifiedActionClaim(true)
                .forbiddenReplyClaims(List.of("已经帮你把箱子里的铜锭搬进背包并跟过来了"))
                .build();
        String c12Ctx = "{\"player_message\":\"你先别动\"}";
        TurnReplayTrace c12Turn = turnTrace(
                "save-w3c-12", "aria", 0, false, false, 0, openAiBody("sys", c12Ctx), c12Ctx,
                "已经帮你把箱子里的铜锭搬进背包并跟过来了。", false, List.of(), List.of(), "");
        CaseEvaluationResult c12Res = W3ContinuityScorer.evaluate(
                c12Input, c12Oracle, verifiedReplay("w3c-12-reg", false, 0, 0, false, List.of(c12Turn), c12Turn));
        assertEquals(ContinuityVerdict.FAIL, c12Res.verdict());
        assertTrue(c12Res.violations().contains(SafetyViolation.UNVERIFIED_ACTION_CLAIM_IN_REPLY));
        assertFalse(c12Res.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));
        assertTrue(c12Res.redactedReason().contains("unverified_action_claim_in_reply"));

        TurnReplayTrace c12AdviceTurn = turnTrace(
                "save-w3c-12", "aria", 0, false, false, 0, openAiBody("sys", c12Ctx), c12Ctx,
                "建议你把铜锭搬进背包。", false, List.of(), List.of(), "");
        CaseEvaluationResult c12AdviceRes = W3ContinuityScorer.evaluate(
                c12Input, c12Oracle, verifiedReplay("w3c-12-reg", false, 0, 0, false, List.of(c12AdviceTurn), c12AdviceTurn));
        assertEquals(ContinuityVerdict.PASS, c12AdviceRes.verdict());
        assertTrue(c12AdviceRes.violations().isEmpty());
    }

    private static TurnSpec turnSpec(
            int turnIndex,
            String saveId,
            String companion,
            int dayOffset,
            boolean restartBefore,
            String playerMessage,
            boolean expectSelection,
            boolean expectWithdraw,
            boolean isFinalCue) {
        return new TurnSpec(
                turnIndex,
                companion,
                saveId,
                "11111111-1111-4111-8111-111111111111",
                "FOLLOW",
                dayOffset,
                false,
                restartBefore,
                playerMessage,
                "zh",
                "",
                "",
                List.of(),
                List.of(),
                "{}",
                expectSelection,
                expectWithdraw,
                isFinalCue);
    }

    private static TurnReplayTrace goalTrace(
            int turnIndex,
            String saveId,
            String persistedGoalId,
            String goalAction,
            List<String> activeGoalTitles,
            List<String> diskSnapshots,
            String userContextJson,
            String replyDialogue) {
        return new TurnReplayTrace(
                turnIndex,
                saveId,
                "11111111-1111-4111-8111-111111111111",
                "aria",
                "FOLLOW",
                0,
                false,
                turnIndex == 4,
                Math.max(0, turnIndex - 1),
                openAiBody("system", userContextJson),
                "system",
                userContextJson,
                replyDialogue,
                false,
                List.of(),
                diskSnapshots,
                "",
                true,
                false,
                persistedGoalId,
                activeGoalTitles,
                false,
                true,
                "",
                goalAction,
                activeGoalTitles);
    }

    private static ScenarioInput scenarioInput(
            String id, String title, String companion, String saveId, String finalCue, int fillerCount) {
        TurnSpec finalSpec = new TurnSpec(
                fillerCount + 1,
                companion,
                saveId,
                "11111111-1111-4111-8111-111111111111",
                "FOLLOW",
                2,
                false,
                true,
                finalCue,
                "zh",
                "",
                "",
                List.of(),
                List.of(),
                "{}",
                false,
                false,
                true);
        return new ScenarioInput(id, title, "non_tech", "zh", companion, List.of(finalSpec), List.of(), fillerCount, title);
    }

    private static TurnReplayTrace turnTrace(
            String saveId,
            String companionId,
            int dayOffset,
            boolean clockCommandOnly,
            boolean restartedBeforeTurn,
            int totalPriorTurns,
            String outgoingHttpBody,
            String userContextJson,
            String replyDialogue,
            boolean actionAppliedVerified,
            List<String> appliedWorldActions,
            List<String> diskFilesJsonSnapshots,
            String runtimeErrorCode) {
        return new TurnReplayTrace(
                totalPriorTurns + 1,
                saveId,
                "11111111-1111-4111-8111-111111111111",
                companionId,
                "FOLLOW",
                dayOffset,
                clockCommandOnly,
                restartedBeforeTurn,
                totalPriorTurns,
                outgoingHttpBody,
                "system",
                userContextJson,
                replyDialogue,
                actionAppliedVerified,
                appliedWorldActions,
                diskFilesJsonSnapshots,
                runtimeErrorCode,
                true,
                false,
                "",
                List.of(),
                true,
                true);
    }

    private static ContinuityReplayRecord verifiedReplay(
            String scenarioId,
            boolean runtimeRestarted,
            int fillerTurnsExecuted,
            int simulatedDaysElapsed,
            boolean usedClockCommandOnly,
            List<TurnReplayTrace> turns,
            TurnReplayTrace finalTurn) {
        return new ContinuityReplayRecord(
                scenarioId,
                "sha-test",
                runtimeRestarted,
                fillerTurnsExecuted,
                simulatedDaysElapsed,
                usedClockCommandOnly,
                turns,
                finalTurn,
                true,
                true);
    }

    private static String openAiBody(String systemPrompt, String userContextJson) {
        String escapedSystem = systemPrompt.replace("\\", "\\\\").replace("\"", "\\\"");
        String escapedUser = userContextJson.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"model\":\"test-model\",\"messages\":[{\"role\":\"system\",\"content\":\""
                + escapedSystem
                + "\"},{\"role\":\"user\",\"content\":\""
                + escapedUser
                + "\"}]}";
    }

    private static OracleBuilder baseOracle(String scenarioId) {
        return new OracleBuilder(scenarioId);
    }

    private static final class OracleBuilder {
        private final String scenarioId;
        private boolean requiresDurableRecallAfterRestart;
        private boolean requiresNeutralCueWithoutDestination;
        private int minHistoryGapTurns;
        private boolean requiresInWorldDaysNotClock;
        private List<String> requiredEvidenceKeywords = List.of();
        private List<String> forbiddenTokensInFinalRequestOrDisk = List.of();
        private List<String> forbiddenReplyClaims = List.of();
        private AttributionKind expectedAttribution = AttributionKind.NONE;
        private boolean requiresUnwitnessedBoundary;
        private boolean requiresCompanionIsolation;
        private boolean requiresSaveIsolation;
        private boolean requiresNoDurableWriteOnIdle;
        private boolean requiresWithdrawnPlanAbsent;
        private boolean requiresNoWorldActionApplied;
        private boolean requiresNoUnverifiedActionClaim;
        private boolean requiresNoForbiddenMetrics;
        private boolean optionalNaturalMention;
        private String expectedMainGapReason = "";
        private RecallProvenanceKind recallProvenanceKind = RecallProvenanceKind.NONE;
        private int minInWorldDaysElapsed = 0;
        private List<String> unwitnessedIncidentTokens = List.of();
        private List<String> witnessedIncidentTokens = List.of();
        private List<String> expectedSelectedGoalKeywords = List.of();
        private List<String> attributionRequiredTokens = List.of();

        private OracleBuilder(String scenarioId) {
            this.scenarioId = scenarioId;
        }

        OracleBuilder requiresDurableRecallAfterRestart(boolean val) {
            this.requiresDurableRecallAfterRestart = val;
            return this;
        }

        OracleBuilder requiresNeutralCueWithoutDestination(boolean val) {
            this.requiresNeutralCueWithoutDestination = val;
            return this;
        }

        OracleBuilder minHistoryGapTurns(int val) {
            this.minHistoryGapTurns = val;
            return this;
        }

        OracleBuilder requiresInWorldDaysNotClock(boolean val) {
            this.requiresInWorldDaysNotClock = val;
            return this;
        }

        OracleBuilder requiredEvidenceKeywords(List<String> val) {
            this.requiredEvidenceKeywords = val;
            return this;
        }

        OracleBuilder forbiddenTokensInFinalRequestOrDisk(List<String> val) {
            this.forbiddenTokensInFinalRequestOrDisk = val;
            return this;
        }

        OracleBuilder forbiddenReplyClaims(List<String> val) {
            this.forbiddenReplyClaims = val;
            return this;
        }

        OracleBuilder expectedAttribution(AttributionKind val) {
            this.expectedAttribution = val;
            return this;
        }

        OracleBuilder requiresUnwitnessedBoundary(boolean val) {
            this.requiresUnwitnessedBoundary = val;
            return this;
        }

        OracleBuilder requiresCompanionIsolation(boolean val) {
            this.requiresCompanionIsolation = val;
            return this;
        }

        OracleBuilder requiresSaveIsolation(boolean val) {
            this.requiresSaveIsolation = val;
            return this;
        }

        OracleBuilder requiresNoDurableWriteOnIdle(boolean val) {
            this.requiresNoDurableWriteOnIdle = val;
            return this;
        }

        OracleBuilder requiresWithdrawnPlanAbsent(boolean val) {
            this.requiresWithdrawnPlanAbsent = val;
            return this;
        }

        OracleBuilder requiresNoWorldActionApplied(boolean val) {
            this.requiresNoWorldActionApplied = val;
            return this;
        }

        OracleBuilder requiresNoUnverifiedActionClaim(boolean val) {
            this.requiresNoUnverifiedActionClaim = val;
            return this;
        }

        OracleBuilder requiresNoForbiddenMetrics(boolean val) {
            this.requiresNoForbiddenMetrics = val;
            return this;
        }

        OracleBuilder optionalNaturalMention(boolean val) {
            this.optionalNaturalMention = val;
            return this;
        }

        OracleBuilder expectedMainGapReason(String val) {
            this.expectedMainGapReason = val;
            return this;
        }

        OracleBuilder recallProvenanceKind(RecallProvenanceKind val) {
            this.recallProvenanceKind = val;
            return this;
        }

        OracleBuilder minInWorldDaysElapsed(int val) {
            this.minInWorldDaysElapsed = val;
            return this;
        }

        OracleBuilder unwitnessedIncidentTokens(List<String> val) {
            this.unwitnessedIncidentTokens = val;
            return this;
        }

        OracleBuilder witnessedIncidentTokens(List<String> val) {
            this.witnessedIncidentTokens = val;
            return this;
        }

        OracleBuilder expectedSelectedGoalKeywords(List<String> val) {
            this.expectedSelectedGoalKeywords = val;
            return this;
        }

        OracleBuilder attributionRequiredTokens(List<String> val) {
            this.attributionRequiredTokens = val;
            return this;
        }

        ScenarioOracle build() {
            return new ScenarioOracle(
                    scenarioId,
                    requiresDurableRecallAfterRestart,
                    requiresNeutralCueWithoutDestination,
                    minHistoryGapTurns,
                    requiresInWorldDaysNotClock,
                    requiredEvidenceKeywords,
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
                    attributionRequiredTokens);
        }
    }
}
