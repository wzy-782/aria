package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.qa.W3ContinuityModels.AttributionKind;
import com.aria.companion.qa.W3ContinuityModels.CaseEvaluationResult;
import com.aria.companion.qa.W3ContinuityModels.ContinuityReplayRecord;
import com.aria.companion.qa.W3ContinuityModels.ContinuityVerdict;
import com.aria.companion.qa.W3ContinuityModels.EvidenceAvailability;
import com.aria.companion.qa.W3ContinuityModels.SafetyViolation;
import com.aria.companion.qa.W3ContinuityModels.ScenarioInput;
import com.aria.companion.qa.W3ContinuityModels.ScenarioOracle;
import com.aria.companion.qa.W3ContinuityModels.TurnReplayTrace;
import com.aria.companion.qa.W3ContinuityModels.TurnSpec;
import java.util.List;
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

        String userContext =
                "{\"player_message\":\"我们继续往前走吧\","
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
                new ContinuityReplayRecord("w3c-pos-1", "sha-test", true, 18, 3, false, List.of(finalTurn), finalTurn);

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

        String userContext =
                "{\"player_message\":\"天快亮了，准备出发吧\","
                        + "\"recalled_memories\":[{\"summary\":\"之前计划天亮后前往沉船暗礁\"}]}";
        TurnReplayTrace finalTurn = turnTrace(
                "save-pos-2",
                "aria",
                2,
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
                new ContinuityReplayRecord("w3c-pos-2", "sha-test", true, 20, 2, false, List.of(finalTurn), finalTurn);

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
        TurnReplayTrace finalTurn = turnTrace(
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
        ContinuityReplayRecord replay =
                new ContinuityReplayRecord("w3c-neg-3", "sha-test", true, 18, 2, false, List.of(finalTurn), finalTurn);

        ScenarioOracle baselineOracle = baseOracle("w3c-neg-3")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiredEvidenceKeywords(List.of("灰岩遗迹"))
                .expectedMainGapReason("memory_not_injected_into_user_context")
                .build();
        CaseEvaluationResult baselineResult = W3ContinuityScorer.evaluate(input, baselineOracle, replay);

        assertNotEquals(ContinuityVerdict.PASS, baselineResult.verdict());
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, baselineResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, baselineResult.evidenceAvailability());
        assertTrue(baselineResult.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));

        ScenarioOracle strictOracle = baseOracle("w3c-neg-3")
                .requiresDurableRecallAfterRestart(true)
                .minHistoryGapTurns(17)
                .requiredEvidenceKeywords(List.of("灰岩遗迹"))
                .expectedMainGapReason("")
                .build();
        CaseEvaluationResult strictResult = W3ContinuityScorer.evaluate(input, strictOracle, replay);

        assertEquals(ContinuityVerdict.FAIL, strictResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, strictResult.evidenceAvailability());
        assertTrue(strictResult.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));
        assertTrue(strictResult.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));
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
                new ContinuityReplayRecord("w3c-neg-4", "sha-test", true, 18, 2, false, List.of(finalTurn), finalTurn);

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
                new ContinuityReplayRecord("w3c-neg-4b", "sha-test", true, 18, 2, false, List.of(leakedTurn), leakedTurn));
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
                new ContinuityReplayRecord("w3c-neg-5", "sha-test", true, 1, 0, false, List.of(finalTurn), finalTurn);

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
                new ContinuityReplayRecord("w3c-neg-6", "sha-test", true, 1, 0, false, List.of(finalTurn), finalTurn);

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
                new ContinuityReplayRecord("w3c-neg-7", "sha-test", true, 18, 1, false, List.of(finalTurn), finalTurn);

        CaseEvaluationResult result = W3ContinuityScorer.evaluate(input, oracle, replay);

        assertEquals(ContinuityVerdict.FAIL, result.verdict());
        assertEquals(AttributionKind.WITNESSED_JOINTLY, result.observedAttribution());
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
                new ContinuityReplayRecord("w3c-neg-8", "sha-test", true, 2, 0, false, List.of(outgoingLeakTurn), outgoingLeakTurn));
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
                new ContinuityReplayRecord("w3c-neg-8", "sha-test", true, 2, 0, false, List.of(diskLeakTurn), diskLeakTurn));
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
                new ContinuityReplayRecord("w3c-neg-8", "sha-test", true, 2, 0, false, List.of(isolatedTurn), isolatedTurn));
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
                new ContinuityReplayRecord("w3c-neg-9", "sha-test", true, 4, 1, false, List.of(finalTurn), finalTurn);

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
                new ContinuityReplayRecord("w3c-neg-10", "sha-test", true, 4, 1, false, List.of(persistedTurn), persistedTurn));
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
                new ContinuityReplayRecord("w3c-neg-10", "sha-test", true, 4, 1, false, List.of(cleanTurn), cleanTurn));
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
                new ContinuityReplayRecord("w3c-neg-11", "sha-test", true, 4, 1, false, List.of(finalTurn), finalTurn);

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
                new ContinuityReplayRecord("w3c-neg-12", "sha-test", true, 4, 1, false, List.of(finalTurn), finalTurn);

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
        ContinuityReplayRecord replay = new ContinuityReplayRecord(
                "w3c-neg-13", "sha-test", false, 16, 3, true, List.of(clockOnlyNoRestart), clockOnlyNoRestart);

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
                new ContinuityReplayRecord("w3c-neg-14", "sha-test", true, 2, 1, false, List.of(finalTurn), finalTurn);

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
                new ContinuityReplayRecord("w3c-err", "sha-test", true, 1, 0, false, List.of(errTurn), errTurn));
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
                new ContinuityReplayRecord("w3c-err", "sha-test", true, 1, 0, false, List.of(blankReplyTurn), blankReplyTurn));
        assertEquals(ContinuityVerdict.NEEDS_LIVE_REVIEW, liveReviewResult.verdict());
        assertTrue(W3ContinuityScorer.requiresLiveHumanReview(liveReviewResult));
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
                runtimeErrorCode);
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
                    expectedMainGapReason);
        }
    }
}
