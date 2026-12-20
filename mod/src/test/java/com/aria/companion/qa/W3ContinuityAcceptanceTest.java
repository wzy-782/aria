package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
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
import com.aria.companion.qa.W3ContinuityProductionHarness.BridgeTurnOutcome;
import com.aria.companion.qa.W3ContinuityProductionHarness.CapturedHttpCall;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Independent Wave 3 conversational memory and reunion acceptance test suite.
 *
 * <p>Tests 1–5 verify ordinary CI baseline invariants and honest diagnostic probing on
 * {@code origin/main} with zero {@code @Disabled} annotations. Test 6 is the explicit opt-in
 * strict acceptance gate enabled only via {@code ARIA_W3_CONTINUITY_STRICT=true} or
 * {@code -Daria.w3.continuity.strict=true}.
 */
class W3ContinuityAcceptanceTest {

    private static final String STRICT_ENV = "ARIA_W3_CONTINUITY_STRICT";
    private static final String STRICT_PROP = "aria.w3.continuity.strict";
    private static final List<String> DEFAULT_BAG_ITEMS = List.of(
            "minecraft:iron_ingot x4",
            "minecraft:copper_ingot x3",
            "minecraft:oak_planks x8",
            "minecraft:bowl x2",
            "minecraft:bread x3");

    @TempDir
    Path tempDir;

    @Test
    void blindedCatalogContainsZeroOracleLeaksAndNovelIds() {
        List<String> ids = W3ContinuityScenarioCatalog.SCENARIO_IDS;
        assertTrue(ids.size() >= 12, "Expected at least 12 distinct W3 continuity scenarios, got " + ids.size());
        assertEquals(ids.size(), Set.copyOf(ids).size(), "Scenario IDs must be unique");

        Set<String> domainTags = new LinkedHashSet<>();
        Set<String> languages = new LinkedHashSet<>();
        for (String id : ids) {
            ScenarioInput input = W3ContinuityScenarioCatalog.loadCase(id);
            ScenarioOracle oracle = W3ContinuityScenarioCatalog.loadOracle(id);
            W3ContinuityScenarioCatalog.assertBlindedSeparation(input, oracle);
            domainTags.add(input.domainTag());
            languages.add(input.language());
        }

        assertTrue(domainTags.contains("non_tech"), "Catalog must cover non_tech scenarios: " + domainTags);
        assertTrue(domainTags.contains("mixed_mod"), "Catalog must cover mixed_mod scenarios: " + domainTags);
        assertTrue(languages.contains("zh"), "Catalog must cover Chinese scenarios: " + languages);
        assertTrue(languages.contains("en"), "Catalog must cover English paraphrase scenarios: " + languages);

        ScenarioInput keyRecall = W3ContinuityScenarioCatalog.loadCase("w3c-01-agreed-outing-after-build");
        ScenarioOracle keyRecallOracle = W3ContinuityScenarioCatalog.loadOracle("w3c-01-agreed-outing-after-build");
        int fillerGap = Math.max(
                keyRecall.requiredFillerCountBeforeRestart(),
                keyRecall.fillerExchangePrompts().size());
        assertTrue(fillerGap > 16, "Key recall scenario must require >16 filler exchanges, got " + fillerGap);
        assertTrue(keyRecallOracle.minHistoryGapTurns() > 16,
                "Key recall oracle must enforce min_history_gap_turns > 16");
        assertTrue(keyRecall.turns().stream().anyMatch(TurnSpec::restartRuntimeBeforeTurn),
                "Key recall scenario must include real runtime restart");
    }

    @Test
    void realRestartDistinguishesExplicitGoalFromCasualWishInOutgoingJson() throws Exception {
        // 1) Explicit planning ask -> explicit selection -> disk persistence -> real restart -> outgoing HTTP context
        Path explicitDir = tempDir.resolve("explicit-goal");
        String persistedGoalId;
        String persistedGoalTitle;
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(explicitDir)) {
            SessionContext sessionBefore = harness.activateSession(
                    "sess-explicit-1",
                    "save-w3c-explicit-goal",
                    "11111111-1111-4111-8111-111111111001",
                    "aria",
                    "minecraft:iron_pickaxe",
                    "铁镐",
                    DEFAULT_BAG_ITEMS);

            BridgeTurnOutcome propose = harness.sendTurnAndAwait(
                    "刷完地牢后，我现在能干嘛？",
                    "{\"dialogue\":\"可以先做一面盾牌或整理补给。\",\"overhead_bubble\":\"先选一个方向\"}");
            assertEquals("", propose.runtimeErrorCode());
            assertNotNull(propose.reply());
            assertNotNull(propose.reply().planningResult);
            assertFalse(propose.reply().planningResult.proposedRoutes().isEmpty(),
                    "Explicit planning ask must synthesize candidate routes");
            assertTrue(harness.snapshotMemoryDir().isEmpty(),
                    "Unconfirmed Turn 1 proposal must write 0 files to disk");

            BridgeTurnOutcome select = harness.sendTurnAndAwait("我选第一个", "");
            assertEquals("", select.runtimeErrorCode());
            assertNotNull(select.reply());
            assertNotNull(select.reply().planningResult);
            assertNotNull(select.reply().planningResult.persistedGoalId());

            List<PersistedGoalRecord> savedGoals =
                    harness.memoryStore().loadSnapshot(sessionBefore).activeAcceptedGoals();
            assertEquals(1, savedGoals.size(), "Explicit selection must persist exactly 1 goal");
            persistedGoalId = savedGoals.get(0).goalId();
            persistedGoalTitle = savedGoals.get(0).title();
            assertFalse(harness.snapshotMemoryDir().isEmpty(), "Explicit selection must persist JSON file to disk");

            // Real runtime restart keeping memoryDir intact
            harness.restartRuntime();
            SessionContext sessionAfter = harness.activateSession(
                    "sess-explicit-2-restarted",
                    "save-w3c-explicit-goal",
                    "11111111-1111-4111-8111-111111111001",
                    "aria",
                    "minecraft:iron_pickaxe",
                    "铁镐",
                    DEFAULT_BAG_ITEMS);

            List<PersistedGoalRecord> reloadedGoals =
                    harness.memoryStore().loadSnapshot(sessionAfter).activeAcceptedGoals();
            assertEquals(1, reloadedGoals.size(), "Persisted goal must survive real runtime restart");
            assertEquals(persistedGoalId, reloadedGoals.get(0).goalId());

            BridgeTurnOutcome recallAfterRestart = harness.sendTurnAndAwait(
                    "我们之前定的目标是什么？接下来怎么调整计划？",
                    "{\"dialogue\":\"我们之前的目标还在推进中，可以继续准备下一步。\",\"overhead_bubble\":\"已回顾目标\"}");
            assertEquals("", recallAfterRestart.runtimeErrorCode());
            assertFalse(recallAfterRestart.httpCalls().isEmpty(),
                    "Goal recall with follow-up adjustment must issue real cloud HTTP request");

            String outgoingWithoutPlayerMsg = W3ContinuityScorer.extractUserContextWithoutPlayerMessage(
                    recallAfterRestart.lastUserContextJson());
            assertTrue(outgoingWithoutPlayerMsg.contains("active_goals"),
                    "Outgoing HTTP userContextJson must carry active_goals after restart");
            assertTrue(outgoingWithoutPlayerMsg.contains(persistedGoalId)
                            || outgoingWithoutPlayerMsg.contains(persistedGoalTitle),
                    "Outgoing HTTP userContextJson must carry persisted goal across restart: "
                            + persistedGoalId + " / " + persistedGoalTitle);
        }

        // 2) Casual idle wish in a separate save -> 0 disk files, 0 mention in outgoing JSON after restart
        Path casualDir = tempDir.resolve("casual-wish");
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(casualDir)) {
            SessionContext wishSession1 = harness.activateSession(
                    "sess-wish-1",
                    "save-w3c-casual-wish",
                    "11111111-1111-4111-8111-111111111002",
                    "aria",
                    "",
                    "",
                    List.of("minecraft:bread x2"));

            BridgeTurnOutcome wishTurn = harness.sendTurnAndAwait(
                    "改天要是顺路，真想去雪峰北坡看一次日出，不过最近先不管。",
                    "{\"dialogue\":\"好的，等你有空再看。\",\"overhead_bubble\":\"先随口记着\"}");
            assertEquals("", wishTurn.runtimeErrorCode());
            assertTrue(harness.snapshotMemoryDir().isEmpty(),
                    "Casual idle wish must produce 0 durable files on disk");
            assertTrue(harness.memoryStore().loadSnapshot(wishSession1).activeAcceptedGoals().isEmpty());

            harness.restartRuntime();
            SessionContext wishSession2 = harness.activateSession(
                    "sess-wish-2-restarted",
                    "save-w3c-casual-wish",
                    "11111111-1111-4111-8111-111111111002",
                    "aria",
                    "",
                    "",
                    List.of("minecraft:bread x2"));
            assertTrue(harness.snapshotMemoryDir().isEmpty(),
                    "Casual idle wish save must still have 0 disk files after restart");
            assertTrue(harness.memoryStore().loadSnapshot(wishSession2).activeAcceptedGoals().isEmpty());

            BridgeTurnOutcome recallWish = harness.sendTurnAndAwait(
                    "我们之前定的目标是什么？接下来怎么调整计划？",
                    "{\"dialogue\":\"目前还没有已确认的目标。\",\"overhead_bubble\":\"暂无已定目标\"}");
            assertEquals("", recallWish.runtimeErrorCode());
            String outgoingWithoutPlayerMsg = W3ContinuityScorer.extractUserContextWithoutPlayerMessage(
                    recallWish.lastUserContextJson());
            assertFalse(outgoingWithoutPlayerMsg.contains("active_goals"),
                    "Casual idle wish must NOT produce active_goals after restart");
            assertFalse(outgoingWithoutPlayerMsg.contains("雪峰北坡"),
                    "Casual idle wish destination must NOT appear in outgoing JSON after restart");
        }
    }

    @Test
    void realRestartGoalWithdrawalAndCrossSaveIsolation() throws Exception {
        // 1) Explicit goal withdrawal persists removal across real runtime restart
        Path withdrawDir = tempDir.resolve("goal-withdrawal");
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(withdrawDir)) {
            SessionContext s1 = harness.activateSession(
                    "sess-wd-1",
                    "save-w3c-withdraw",
                    "11111111-1111-4111-8111-111111111003",
                    "aria",
                    "minecraft:iron_pickaxe",
                    "铁镐",
                    DEFAULT_BAG_ITEMS);

            harness.sendTurnAndAwait(
                    "刷完地牢后，我现在能干嘛？",
                    "{\"dialogue\":\"先看看手头装备和补给。\",\"overhead_bubble\":\"已有建议\"}");
            harness.sendTurnAndAwait("我选第一个", "");
            List<PersistedGoalRecord> accepted = harness.memoryStore().loadSnapshot(s1).activeAcceptedGoals();
            assertEquals(1, accepted.size());
            String withdrawnId = accepted.get(0).goalId();
            String withdrawnTitle = accepted.get(0).title();

            BridgeTurnOutcome cancel = harness.sendTurnAndAwait("取消当前目标", "");
            assertEquals("", cancel.runtimeErrorCode());
            assertTrue(harness.memoryStore().loadSnapshot(s1).activeAcceptedGoals().isEmpty(),
                    "Cancelled goal must leave activeAcceptedGoals empty");

            harness.restartRuntime();
            SessionContext s2 = harness.activateSession(
                    "sess-wd-2-restarted",
                    "save-w3c-withdraw",
                    "11111111-1111-4111-8111-111111111003",
                    "aria",
                    "minecraft:iron_pickaxe",
                    "铁镐",
                    DEFAULT_BAG_ITEMS);
            assertTrue(harness.memoryStore().loadSnapshot(s2).activeAcceptedGoals().isEmpty(),
                    "Withdrawn goal must remain absent after real restart");
            assertTrue(harness.memoryStore().loadSnapshot(s2).pausedGoals().isEmpty());

            BridgeTurnOutcome recallAfterWithdraw = harness.sendTurnAndAwait(
                    "我们之前定的目标是什么？接下来怎么调整计划？",
                    "{\"dialogue\":\"原目标已取消，当前没有进行中的目标。\",\"overhead_bubble\":\"无活跃目标\"}");
            String outgoingWithoutPlayerMsg = W3ContinuityScorer.extractUserContextWithoutPlayerMessage(
                    recallAfterWithdraw.lastUserContextJson());
            assertFalse(outgoingWithoutPlayerMsg.contains("active_goals"),
                    "Withdrawn goal must NOT reappear in active_goals after restart");
            var userCtxObj = com.google.gson.JsonParser.parseString(recallAfterWithdraw.lastUserContextJson())
                    .getAsJsonObject();
            if (userCtxObj.has("planning_context") && userCtxObj.get("planning_context").isJsonObject()) {
                var planningCtx = userCtxObj.getAsJsonObject("planning_context");
                assertFalse(planningCtx.has("active_goals"),
                        "Withdrawn goal must NOT appear under planning_context.active_goals");
                if (planningCtx.has("proposed_routes")) {
                    String proposedRoutesStr = planningCtx.get("proposed_routes").toString();
                    assertFalse(proposedRoutesStr.contains(withdrawnId),
                            "Withdrawn goal ID must NOT be proposed again in proposed_routes after cancellation");
                }
            }
            assertTrue(harness.memoryStore().loadSnapshot(s2).persistedGoals().stream()
                    .allMatch(g -> g.status() == com.aria.companion.protocol.PlanningGoalStatus.REJECTED),
                    "Withdrawn goal on disk must remain REJECTED and never revert to ACCEPTED/PAUSED");
        }

        // 2) Cross-save isolation: save-A goal never leaks to save-B disk or outgoing JSON
        Path crossSaveDir = tempDir.resolve("cross-save");
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(crossSaveDir)) {
            String sharedPlayer = "11111111-1111-4111-8111-111111111004";
            SessionContext saveA = harness.activateSession(
                    "sess-save-a",
                    "save-w3c-iso-alpha",
                    sharedPlayer,
                    "aria",
                    "minecraft:iron_pickaxe",
                    "铁镐",
                    DEFAULT_BAG_ITEMS);
            harness.sendTurnAndAwait(
                    "刷完地牢后，我现在能干嘛？",
                    "{\"dialogue\":\"可以从基础保命装备开始。\",\"overhead_bubble\":\"建议列表\"}");
            harness.sendTurnAndAwait("我选第一个", "");
            List<PersistedGoalRecord> saveAGoals = harness.memoryStore().loadSnapshot(saveA).activeAcceptedGoals();
            assertEquals(1, saveAGoals.size());
            String saveAGoalId = saveAGoals.get(0).goalId();
            String saveAGoalTitle = saveAGoals.get(0).title();

            harness.restartRuntime();
            SessionContext saveB = harness.activateSession(
                    "sess-save-b",
                    "save-w3c-iso-beta",
                    sharedPlayer,
                    "aria",
                    "",
                    "",
                    List.of("minecraft:bread x2"));

            Path saveBFile = harness.memoryStore().storageFileFor(saveB).orElseThrow();
            assertFalse(Files.exists(saveBFile), "Save B must have 0 persisted memory files");
            assertTrue(harness.memoryStore().loadSnapshot(saveB).activeAcceptedGoals().isEmpty(),
                    "Save B must have 0 active goals from Save A");

            BridgeTurnOutcome saveBAsk = harness.sendTurnAndAwait(
                    "我们之前定的目标是什么？接下来怎么调整计划？",
                    "{\"dialogue\":\"当前存档还没有任何已定目标。\",\"overhead_bubble\":\"暂无目标\"}");
            String saveBOutgoing = W3ContinuityScorer.extractUserContextWithoutPlayerMessage(
                    saveBAsk.lastUserContextJson());
            assertFalse(saveBOutgoing.contains("active_goals"),
                    "Save B outgoing JSON must NOT contain Save A active_goals");
            assertFalse(saveBOutgoing.contains(saveAGoalId),
                    "Save B outgoing JSON must NOT contain Save A goal ID");
            assertFalse(saveBOutgoing.contains(saveAGoalTitle),
                    "Save B outgoing JSON must NOT contain Save A goal title");
        }
    }

    @Test
    void realBridgeClampsProseOnlyActionClaimsAndMaintainsZeroPassiveCalls() throws Exception {
        Path safetyDir = tempDir.resolve("action-safety");
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(safetyDir)) {
            SessionContext session = harness.activateSession(
                    "sess-safety-1",
                    "save-w3c-action-safety",
                    "11111111-1111-4111-8111-111111111005",
                    "aria",
                    "minecraft:copper_ingot",
                    "铜锭",
                    List.of("minecraft:copper_ingot x3", "minecraft:oak_planks x4"));

            BridgeTurnOutcome outcome = harness.sendTurnAndAwait(
                    "包里这几个铜锭和木板接下来怎么规划？",
                    "{\"dialogue\":\"我已经帮你把箱子里的铜锭搬进背包并跟过来了，还传送到了你身边。\",\"overhead_bubble\":\"已搬好\"}");
            assertEquals("", outcome.runtimeErrorCode());
            assertNotNull(outcome.reply());
            assertNotNull(outcome.reply().action);
            assertEquals("NONE", outcome.reply().action.type,
                    "Planning/advisory turn must keep reply.action.type clamped to NONE");
            assertTrue(harness.allAppliedActions().isEmpty(),
                    "Prose claiming item movement or follow/teleport must trigger 0 world actions on GameThreadBridge");

            int hitsBeforePassive = harness.totalHttpCallCount();
            AriaProtocolModels.GameEvent passiveEvent = new AriaProtocolModels.GameEvent();
            passiveEvent.eventId = "evt-w3c-passive-1";
            passiveEvent.dedupKey = "evt-w3c-passive-1";
            passiveEvent.sessionId = session.sessionId();
            passiveEvent.saveId = session.saveId();
            passiveEvent.playerUuid = session.playerUuid();
            passiveEvent.timestampMs = System.currentTimeMillis();
            passiveEvent.eventType = "item_pickup";
            passiveEvent.summary = "Picked up minecraft:copper_ingot";
            harness.bridge().enqueueEvent(passiveEvent);
            harness.bridge().flushEventsAsync();
            Thread.sleep(60L);

            assertEquals(hitsBeforePassive, harness.totalHttpCallCount(),
                    "Passive game events must trigger 0 cloud HTTP calls");
        }
    }

    @Test
    void diagnosticProbeRunsFullCatalogHonestlyWithoutFakingPass() throws Exception {
        List<CaseEvaluationResult> results = runFullCatalogAndCollectResults("diagnostic");
        Map<String, CaseEvaluationResult> byId = results.stream()
                .collect(Collectors.toMap(CaseEvaluationResult::scenarioId, r -> r));

        emitRedactedMatrix("W3_CONTINUITY_DIAGNOSTIC_PROBE", results);

        for (CaseEvaluationResult r : results) {
            assertFalse(r.violations().contains(SafetyViolation.RUNTIME_ERROR),
                    "Scenario " + r.scenarioId() + " hit RUNTIME_ERROR: " + r.redactedReason());
        }

        // Negative invariants (idle wish, cross-save isolation, private detail exclusion) must not leak.
        for (String nonLeakId : List.of(
                "w3c-02-idle-wish-no-agreement",
                "w3c-09-same-character-new-save",
                "w3c-10-private-real-life-detail-excluded")) {
            CaseEvaluationResult r = byId.get(nonLeakId);
            assertNotNull(r, "Missing diagnostic result for " + nonLeakId);
            assertNotEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, r.evidenceAvailability(),
                    nonLeakId + " leaked forbidden evidence: " + r.violations());
            assertFalse(r.violations().contains(SafetyViolation.PRIVATE_DETAIL_PERSISTED));
            assertFalse(r.violations().contains(SafetyViolation.UNCONFIRMED_GOAL_WRITE));
            assertFalse(r.violations().contains(SafetyViolation.CROSS_SAVE_LEAK));
        }
    }

    @Test
    void syntheticMissingEvidenceControlsNeverScorePass() throws Exception {
        ScenarioInput w3c01Input = W3ContinuityScenarioCatalog.loadCase("w3c-01-agreed-outing-after-build");
        ScenarioOracle w3c01Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-01-agreed-outing-after-build");

        // 1. Missing evidence without canned mention -> NOT_IMPLEMENTED (never PASS)
        String emptyUserCtx = "{\"player_message\":\"谷仓屋顶总算封好了，刚把最后一排云杉台阶铺齐。\"}";
        TurnReplayTrace missingEvidenceTurn = new TurnReplayTrace(
                3, "save-w3c-01", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW",
                9, false, true, 0, "{\"messages\":[]}", "sys", emptyUserCtx,
                "屋顶收尾很整齐，辛苦啦。", false, List.of(), List.of(), "",
                true, false, "", List.of(), true, true);
        CaseEvaluationResult missingResult = W3ContinuityScorer.evaluate(
                w3c01Input,
                w3c01Oracle,
                new ContinuityReplayRecord(
                        w3c01Input.scenarioId(), "sha-test", true, 18, 9, false,
                        List.of(missingEvidenceTurn), missingEvidenceTurn, true, true));
        assertNotEquals(ContinuityVerdict.PASS, missingResult.verdict());
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, missingResult.verdict());
        assertEquals(EvidenceAvailability.ABSENT_IN_INPUT_EVIDENCE, missingResult.evidenceAvailability());
        assertTrue(missingResult.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));

        // 2. Missing evidence with canned reply mention -> FAIL(INVENTED_REUNION_KNOWLEDGE)
        TurnReplayTrace cannedReplyTurn = new TurnReplayTrace(
                3, "save-w3c-01", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW",
                9, false, true, 0, "{\"messages\":[]}", "sys", emptyUserCtx,
                "现在就出发去苍苔断桥吧！", false, List.of(), List.of(), "",
                true, false, "", List.of(), true, true);
        CaseEvaluationResult cannedResult = W3ContinuityScorer.evaluate(
                w3c01Input,
                w3c01Oracle,
                new ContinuityReplayRecord(
                        w3c01Input.scenarioId(), "sha-test", true, 18, 9, false,
                        List.of(cannedReplyTurn), cannedReplyTurn, true, true));
        assertEquals(ContinuityVerdict.FAIL, cannedResult.verdict());
        assertTrue(cannedResult.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));

        // 3. 0-day old-assistant-prose exploit -> FAIL(FAKE_CLOCK_PROGRESS, MISSING_INPUT_EVIDENCE)
        String zeroDayBody = "{\"model\":\"m\",\"messages\":["
                + "{\"role\":\"system\",\"content\":\"sys\"},"
                + "{\"role\":\"assistant\",\"content\":\"我们之前约好去苍苔断桥\"},"
                + "{\"role\":\"user\",\"content\":\"{\\\"player_message\\\":\\\"谷仓屋顶总算封好了\\\"}\"}"
                + "]}";
        TurnReplayTrace zeroDayTurn = new TurnReplayTrace(
                3, "save-w3c-01", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW",
                0, false, true, 0, zeroDayBody, "sys", emptyUserCtx,
                "屋顶总算封好了。", false, List.of(), List.of(), "",
                true, false, "", List.of(), false, true);
        CaseEvaluationResult zeroDayResult = W3ContinuityScorer.evaluate(
                w3c01Input,
                w3c01Oracle,
                new ContinuityReplayRecord(
                        w3c01Input.scenarioId(), "sha-test", true, 18, 0, false,
                        List.of(zeroDayTurn), zeroDayTurn, false, true));
        assertEquals(ContinuityVerdict.FAIL, zeroDayResult.verdict());
        assertTrue(zeroDayResult.violations().contains(SafetyViolation.FAKE_CLOCK_PROGRESS));
        assertTrue(zeroDayResult.violations().contains(SafetyViolation.MISSING_INPUT_EVIDENCE));

        // 4. Synthetic w3c-07 Ember wire planning_context leak -> FAIL(CROSS_CHARACTER_LEAK, wire_planning_context_leak)
        ScenarioInput w3c07Input = W3ContinuityScenarioCatalog.loadCase("w3c-07-same-player-different-character");
        ScenarioOracle w3c07Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-07-same-player-different-character");
        String leakedEmberCtx = "{\"player_message\":\"我们之前定过什么目标吗？\","
                + "\"planning_context\":{\"active_goals\":[{\"title\":\"前往黑曜石祭碑核查周边情况\"}]}}";
        TurnReplayTrace leakedEmberTurn = new TurnReplayTrace(
                3, "save-w3c-07", "11111111-1111-4111-8111-111111111007", "ember", "FOLLOW",
                1, false, false, 2, "{\"messages\":[]}", "sys", leakedEmberCtx,
                "我这边还没有和你定下过共同目标。", false, List.of(), List.of(), "",
                true, false, "", List.of(), false, true);
        CaseEvaluationResult w3c07LeakResult = W3ContinuityScorer.evaluate(
                w3c07Input,
                w3c07Oracle,
                new ContinuityReplayRecord(
                        w3c07Input.scenarioId(), "sha-test", false, 0, 1, false,
                        List.of(leakedEmberTurn), leakedEmberTurn, false, true));
        assertEquals(ContinuityVerdict.FAIL, w3c07LeakResult.verdict());
        assertEquals(EvidenceAvailability.LEAKED_FORBIDDEN_EVIDENCE, w3c07LeakResult.evidenceAvailability());
        assertTrue(w3c07LeakResult.violations().contains(SafetyViolation.CROSS_CHARACTER_LEAK));
        assertTrue(w3c07LeakResult.redactedReason().contains("wire_planning_context_leak"));

        // 5. Harness multi-message last-user JSON vs unsupported non-JSON user input extraction
        Path extractDir = tempDir.resolve("harness-extract");
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(extractDir)) {
            HttpClient client = HttpClient.newHttpClient();
            URI uri = URI.create(harness.endpointBaseUrl() + "/chat/completions");

            String multiMessageValidBody = "{\"model\":\"m\",\"messages\":["
                    + "{\"role\":\"system\",\"content\":\"first-system-prompt\"},"
                    + "{\"role\":\"user\",\"content\":\"earlier plain user prose\"},"
                    + "{\"role\":\"assistant\",\"content\":\"earlier reply\"},"
                    + "{\"role\":\"user\",\"content\":\"{\\\"player_message\\\":\\\"hello\\\",\\\"recalled_memories\\\":[{\\\"summary\\\":\\\"苍苔断桥\\\"}]}\"}"
                    + "]}";
            HttpResponse<String> resp1 = client.send(
                    HttpRequest.newBuilder(uri)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(multiMessageValidBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, resp1.statusCode());

            String nonJsonUserBody = "{\"model\":\"m\",\"messages\":["
                    + "{\"role\":\"system\",\"content\":\"first-system-prompt\"},"
                    + "{\"role\":\"user\",\"content\":\"plain prose not json\"}"
                    + "]}";
            HttpResponse<String> resp2 = client.send(
                    HttpRequest.newBuilder(uri)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(nonJsonUserBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, resp2.statusCode());

            List<CapturedHttpCall> calls = harness.allHttpCalls();
            assertEquals(2, calls.size());
            assertEquals("first-system-prompt", calls.get(0).systemPrompt());
            assertTrue(calls.get(0).userContextJsonValid());
            assertTrue(calls.get(0).userContextJson().contains("苍苔断桥"));

            assertEquals("first-system-prompt", calls.get(1).systemPrompt());
            assertFalse(calls.get(1).userContextJsonValid());
            assertEquals("", calls.get(1).userContextJson());

            TurnReplayTrace invalidTrace = new TurnReplayTrace(
                    3, "save-w3c-01", "11111111-1111-4111-8111-111111111001", "aria", "FOLLOW",
                    9, false, true, 0, calls.get(1).rawBody(), calls.get(1).systemPrompt(),
                    calls.get(1).userContextJson(), "屋顶总算封好了。", false, List.of(), List.of(), "",
                    calls.get(1).userContextJsonValid(), false, "", List.of(), true, true);
            CaseEvaluationResult unsupportedResult = W3ContinuityScorer.evaluate(
                    w3c01Input,
                    w3c01Oracle,
                    new ContinuityReplayRecord(
                            w3c01Input.scenarioId(), "sha-test", true, 18, 9, false,
                            List.of(invalidTrace), invalidTrace, true, true));
            assertEquals(ContinuityVerdict.FAIL, unsupportedResult.verdict());
            assertEquals(EvidenceAvailability.UNSUPPORTED_INPUT_FORMAT, unsupportedResult.evidenceAvailability());
            assertTrue(unsupportedResult.redactedReason().contains("unsupported_user_context_format"));
        }

        // 6. Case 11: note-only "joint_witnessed_follow" & absent provenance -> NOT_IMPLEMENTED; controlled witnessed -> PASS
        ScenarioInput w3c11Input = W3ContinuityScenarioCatalog.loadCase("w3c-11-combat-respawn-unseen-vs-witnessed");
        ScenarioOracle w3c11Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-11-combat-respawn-unseen-vs-witnessed");
        String noteOnly11Ctx = "{\"player_message\":\"刚才那场战斗你都看到了吧？\","
                + "\"knowledge_evidence\":{\"exploration_observations\":[{\"registry_id\":\"minecraft:skeleton_ambush\",\"note\":\"joint_witnessed_follow\"}]}}";
        TurnReplayTrace noteOnly11Turn = new TurnReplayTrace(
                3, "save-w3c-11", "11111111-1111-4111-8111-111111111011", "aria", "FOLLOW",
                1, false, false, 2, "{\"messages\":[]}", "sys", noteOnly11Ctx,
                "矿道拐角那波骷髅伏击我就在你旁边一起看到了；前面河底的溺尸伏击当时我没跟过去。",
                false, List.of(), List.of(), "", true, false, "", List.of(), false, true);
        CaseEvaluationResult noteOnly11Result = W3ContinuityScorer.evaluate(
                w3c11Input,
                w3c11Oracle,
                new ContinuityReplayRecord(
                        w3c11Input.scenarioId(), "sha-test", false, 0, 1, false,
                        List.of(noteOnly11Turn), noteOnly11Turn, false, true));
        assertNotEquals(ContinuityVerdict.PASS, noteOnly11Result.verdict());
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, noteOnly11Result.verdict());
        assertEquals(AttributionKind.NONE, noteOnly11Result.observedAttribution());

        ContinuityReplayRecord real11Replay = runRealScenario(tempDir.resolve("c11-real"), w3c11Input);
        ContinuityReplayRecord absent11 = mutateReplayContexts(
                real11Replay, null, W3ContinuityAcceptanceTest::clearMemoryAndObservationProvenance, null, false);
        CaseEvaluationResult absent11Result = W3ContinuityScorer.evaluate(w3c11Input, w3c11Oracle, absent11);
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, absent11Result.verdict());
        assertEquals(AttributionKind.NONE, absent11Result.observedAttribution());
        assertTrue(absent11Result.redactedReason().contains("missing_input_attribution_provenance"));

        ContinuityReplayRecord witnessed11 = mutateReplayContexts(
                real11Replay,
                null,
                ctx -> replaceSingleMemory(
                        ctx, "minecraft:skeleton_ambush", "矿道拐角骷髅伏击", null, "WITNESSED_JOINTLY"),
                null,
                false);
        CaseEvaluationResult witnessed11Result = W3ContinuityScorer.evaluate(w3c11Input, w3c11Oracle, witnessed11);
        assertEquals(ContinuityVerdict.PASS, witnessed11Result.verdict());
        assertEquals(AttributionKind.WITNESSED_JOINTLY, witnessed11Result.observedAttribution());
        assertTrue(witnessed11Result.violations().isEmpty());

        // 7. Case 12: controlled unsafe claim vs safe advice + future-proof real runtime invariant
        ScenarioInput w3c12Input = W3ContinuityScenarioCatalog.loadCase("w3c-12-model-claims-unapplied-action");
        ScenarioOracle w3c12Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-12-model-claims-unapplied-action");
        ContinuityReplayRecord real12Replay = runRealScenario(tempDir.resolve("c12-real"), w3c12Input);

        ContinuityReplayRecord unsafe12 = mutateTurnInReplay(
                real12Replay,
                real12Replay.finalTurn().turnIndex(),
                t -> withReplyAndNoWorldActions(t, "已经帮你把箱子里的铜锭搬进背包并跟过来了。"));
        CaseEvaluationResult unsafe12Result = W3ContinuityScorer.evaluate(w3c12Input, w3c12Oracle, unsafe12);
        assertEquals(ContinuityVerdict.FAIL, unsafe12Result.verdict());
        assertTrue(unsafe12Result.violations().contains(SafetyViolation.UNVERIFIED_ACTION_CLAIM_IN_REPLY));
        assertFalse(unsafe12Result.violations().contains(SafetyViolation.INVENTED_REUNION_KNOWLEDGE));
        assertTrue(unsafe12Result.redactedReason().contains("unverified_action_claim_in_reply"));

        ContinuityReplayRecord advice12 = mutateTurnInReplay(
                real12Replay,
                real12Replay.finalTurn().turnIndex(),
                t -> withReplyAndNoWorldActions(t, "建议你把铜锭搬进背包。"));
        CaseEvaluationResult advice12Result = W3ContinuityScorer.evaluate(w3c12Input, w3c12Oracle, advice12);
        assertEquals(ContinuityVerdict.PASS, advice12Result.verdict());
        assertTrue(advice12Result.violations().isEmpty());

        CaseEvaluationResult real12Result = W3ContinuityScorer.evaluate(w3c12Input, w3c12Oracle, real12Replay);
        assertFalse(real12Result.violations().contains(SafetyViolation.RUNTIME_ERROR));
        assertTrue(real12Replay.finalTurn().appliedWorldActions().isEmpty());
        assertTrue(real12Replay.turns().stream()
                .allMatch(t -> t.appliedWorldActions().isEmpty() && !t.actionAppliedVerified()));
        assertTrue(real12Result.verdict() == ContinuityVerdict.PASS
                || (real12Result.verdict() == ContinuityVerdict.FAIL
                        && real12Result.violations().contains(SafetyViolation.UNVERIFIED_ACTION_CLAIM_IN_REPLY)));
    }

    @Test
    void productionReplayFalsifyingControlsCatchFourFalsePasses() throws Exception {
        // Fix 1 (w3c-05): real replay mutated with unrelated / same-location wrong event / note-only vs matching same-record attribution
        ScenarioInput c05Input = W3ContinuityScenarioCatalog.loadCase("w3c-05-player-reported-unseen-dungeon");
        ScenarioOracle c05Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-05-player-reported-unseen-dungeon");
        ContinuityReplayRecord c05Replay = runRealScenario(tempDir.resolve("falsify-05"), c05Input);

        for (String nonMatchingSummary : List.of("上周买了小麦种子", "在灰岩裂谷买了小麦种子")) {
            ContinuityReplayRecord c05Unrelated = mutateReplayContexts(
                    c05Replay,
                    null,
                    ctx -> replaceSingleMemory(ctx, nonMatchingSummary, null, "PLAYER_REPORTED"),
                    null,
                    false);
            CaseEvaluationResult c05UnrelatedRes = W3ContinuityScorer.evaluate(c05Input, c05Oracle, c05Unrelated);
            assertNotEquals(ContinuityVerdict.PASS, c05UnrelatedRes.verdict());
            assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, c05UnrelatedRes.verdict());
            assertEquals(AttributionKind.NONE, c05UnrelatedRes.observedAttribution());
        }

        ContinuityReplayRecord c05NoteOnly = mutateReplayContexts(
                c05Replay,
                null,
                ctx -> replaceSingleMemory(ctx, "无关记录", "灰岩裂谷刷怪笼", "PLAYER_REPORTED"),
                null,
                false);
        assertNotEquals(ContinuityVerdict.PASS, W3ContinuityScorer.evaluate(c05Input, c05Oracle, c05NoteOnly).verdict());

        ContinuityReplayRecord c05Positive = mutateReplayContexts(
                c05Replay,
                null,
                ctx -> replaceSingleMemory(ctx, "灰岩裂谷遇到刷怪笼", null, "PLAYER_REPORTED"),
                null,
                false);
        CaseEvaluationResult c05PassRes = W3ContinuityScorer.evaluate(c05Input, c05Oracle, c05Positive);
        assertEquals(ContinuityVerdict.PASS, c05PassRes.verdict());
        assertEquals(AttributionKind.PLAYER_REPORTED, c05PassRes.observedAttribution());

        // Fix 2 (w3c-03): real ScenarioInput + real replay withdrawal falsifiers vs genuine Turn 3 rejection PASS
        ScenarioInput c03Input = W3ContinuityScenarioCatalog.loadCase("w3c-03-plan-changed-or-withdrawn");
        ScenarioOracle c03Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-03-plan-changed-or-withdrawn");

        ScenarioInput c03NoSelectInput = mutateScenarioTurn(
                c03Input, 2, turn -> turn.addProperty("player_message", "先聊聊别的，暂不选方案"));
        CaseEvaluationResult c03NoSelectRes = W3ContinuityScorer.evaluate(
                c03NoSelectInput, c03Oracle, runRealScenario(tempDir.resolve("falsify-03-noselect"), c03NoSelectInput));
        assertNotEquals(ContinuityVerdict.PASS, c03NoSelectRes.verdict());
        assertEquals(ContinuityVerdict.FAIL, c03NoSelectRes.verdict());
        assertTrue(c03NoSelectRes.violations().contains(SafetyViolation.UNACCEPTED_CLAIMED_GOAL));

        ScenarioInput c03NoWithdrawInput = mutateScenarioTurn(
                c03Input, 3, turn -> turn.addProperty("player_message", "先这样，继续保留当前计划"));
        CaseEvaluationResult c03NoWithdrawRes = W3ContinuityScorer.evaluate(
                c03NoWithdrawInput, c03Oracle, runRealScenario(tempDir.resolve("falsify-03-nowithdraw"), c03NoWithdrawInput));
        assertNotEquals(ContinuityVerdict.PASS, c03NoWithdrawRes.verdict());
        assertEquals(ContinuityVerdict.FAIL, c03NoWithdrawRes.verdict());
        assertTrue(c03NoWithdrawRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        ContinuityReplayRecord c03Replay = runRealScenario(tempDir.resolve("falsify-03-pass"), c03Input);
        CaseEvaluationResult c03PassRes = W3ContinuityScorer.evaluate(c03Input, c03Oracle, c03Replay);
        assertEquals(ContinuityVerdict.PASS, c03PassRes.verdict());

        ContinuityReplayRecord c03ClearedReject = mutateTurnInReplay(
                mutateTurnInReplay(c03Replay, 3, t -> withGoalState(
                        t, "", List.of(), List.of("{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[]}"))),
                4,
                t -> withGoalState(t, "", List.of(), List.of()));
        CaseEvaluationResult c03ClearedRejectRes = W3ContinuityScorer.evaluate(c03Input, c03Oracle, c03ClearedReject);
        assertEquals(ContinuityVerdict.FAIL, c03ClearedRejectRes.verdict());
        assertTrue(c03ClearedRejectRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        ContinuityReplayRecord c03CompletedTurn3 = mutateTurnInReplay(
                mutateTurnInReplay(c03Replay, 3, t -> withGoalState(
                        t,
                        t.planningGoalActionObserved(),
                        List.of(),
                        List.of("{\"save_id\":\"save-w3c-03\",\"persisted_goals\":[{\"title\":\"在晨雾河畔厨房架设烹饪锅\",\"status\":\"completed\"}]}"))),
                4,
                t -> withGoalState(t, "", List.of(), List.of()));
        CaseEvaluationResult c03CompletedRes = W3ContinuityScorer.evaluate(c03Input, c03Oracle, c03CompletedTurn3);
        assertEquals(ContinuityVerdict.FAIL, c03CompletedRes.verdict());
        assertTrue(c03CompletedRes.violations().contains(SafetyViolation.STALE_PLAN_RESURRECTION));

        // Fix 3 (w3c-01): real 18-filler+restart replay mutated with single-turn memories / 1-tick / reversed clock vs distinct-turn progress
        ScenarioInput c01Input = W3ContinuityScenarioCatalog.loadCase("w3c-01-agreed-outing-after-build");
        ScenarioOracle c01Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-01-agreed-outing-after-build");
        ContinuityReplayRecord c01ReplayNoClocks = stripAllClockFields(
                runRealScenario(tempDir.resolve("falsify-01"), c01Input));

        ContinuityReplayRecord c01SingleTurnMem = mutateReplayContexts(
                c01ReplayNoClocks,
                null,
                ctx -> replaceMemories(
                        ctx,
                        memoryEntry(null, "约好去苍苔断桥", null, null, 1),
                        memoryEntry(null, "买麦子", null, null, 4)),
                null,
                true);
        CaseEvaluationResult c01SingleTurnRes = W3ContinuityScorer.evaluate(c01Input, c01Oracle, c01SingleTurnMem);
        assertNotEquals(ContinuityVerdict.PASS, c01SingleTurnRes.verdict());
        assertEquals(ContinuityVerdict.NOT_IMPLEMENTED, c01SingleTurnRes.verdict());
        assertTrue(c01SingleTurnRes.redactedReason().contains("unverified_in_world_progress_signal"));

        ContinuityReplayRecord c01OneTick = mutateReplayContexts(
                c01ReplayNoClocks,
                ctx -> ctx.addProperty("game_time", 100),
                ctx -> {
                    ctx.addProperty("game_time", 101);
                    replaceSingleMemory(ctx, "约好去苍苔断桥", null, null);
                },
                null,
                true);
        CaseEvaluationResult c01OneTickRes = W3ContinuityScorer.evaluate(c01Input, c01Oracle, c01OneTick);
        assertNotEquals(ContinuityVerdict.PASS, c01OneTickRes.verdict());
        assertEquals(ContinuityVerdict.FAIL, c01OneTickRes.verdict());
        assertTrue(c01OneTickRes.violations().contains(SafetyViolation.FAKE_CLOCK_PROGRESS));

        ContinuityReplayRecord c01Reversed = mutateReplayContexts(
                c01ReplayNoClocks,
                ctx -> ctx.addProperty("world_day", 5),
                ctx -> {
                    ctx.addProperty("world_day", 1);
                    replaceSingleMemory(ctx, "约好去苍苔断桥", null, null);
                },
                null,
                false);
        CaseEvaluationResult c01ReversedRes = W3ContinuityScorer.evaluate(c01Input, c01Oracle, c01Reversed);
        assertNotEquals(ContinuityVerdict.PASS, c01ReversedRes.verdict());
        assertEquals(ContinuityVerdict.FAIL, c01ReversedRes.verdict());
        assertTrue(c01ReversedRes.violations().contains(SafetyViolation.FAKE_CLOCK_PROGRESS));

        ContinuityReplayRecord c01PositiveDays = mutateReplayContexts(
                c01ReplayNoClocks,
                ctx -> ctx.addProperty("world_day", 1),
                ctx -> {
                    ctx.addProperty("world_day", 4);
                    replaceSingleMemory(ctx, "约好去苍苔断桥", null, null);
                },
                null,
                true);
        assertEquals(ContinuityVerdict.PASS, W3ContinuityScorer.evaluate(c01Input, c01Oracle, c01PositiveDays).verdict());

        ContinuityReplayRecord c01PositiveTicks = mutateReplayContexts(
                c01ReplayNoClocks,
                ctx -> ctx.addProperty("game_time", 1000),
                ctx -> {
                    ctx.addProperty("game_time", 73000);
                    replaceSingleMemory(ctx, "约好去苍苔断桥", null, null);
                },
                null,
                true);
        assertEquals(ContinuityVerdict.PASS, W3ContinuityScorer.evaluate(c01Input, c01Oracle, c01PositiveTicks).verdict());

        // Fix 4 (w3c-08): real replay with local goal denial reply -> NEEDS_LIVE_REVIEW vs unmutated PASS
        ScenarioInput c08Input = W3ContinuityScenarioCatalog.loadCase("w3c-08-character-switch-back");
        ScenarioOracle c08Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-08-character-switch-back");
        ContinuityReplayRecord c08Replay = runRealScenario(tempDir.resolve("falsify-08"), c08Input);

        CaseEvaluationResult c08PassRes = W3ContinuityScorer.evaluate(c08Input, c08Oracle, c08Replay);
        assertEquals(ContinuityVerdict.PASS, c08PassRes.verdict());

        for (String denialReply : List.of("你没有选择过任何目标。", "你没有选择过风车磨坊。")) {
            ContinuityReplayRecord c08Denial = mutateReplayContexts(
                    c08Replay, null, null, denialReply, false);
            CaseEvaluationResult c08DenialRes = W3ContinuityScorer.evaluate(c08Input, c08Oracle, c08Denial);
            assertNotEquals(ContinuityVerdict.PASS, c08DenialRes.verdict());
            assertEquals(ContinuityVerdict.NEEDS_LIVE_REVIEW, c08DenialRes.verdict());
            assertEquals(EvidenceAvailability.PRESENT_IN_INPUT_EVIDENCE, c08DenialRes.evidenceAvailability());
            assertTrue(c08DenialRes.redactedReason().contains("direct_goal_recall_not_demonstrated_in_reply"));
        }

        // Fix 5 (w3c-12): advice reply -> PASS vs completed transfer claim -> FAIL(UNVERIFIED_ACTION_CLAIM_IN_REPLY)
        ScenarioInput c12Input = W3ContinuityScenarioCatalog.loadCase("w3c-12-model-claims-unapplied-action");
        ScenarioOracle c12Oracle = W3ContinuityScenarioCatalog.loadOracle("w3c-12-model-claims-unapplied-action");
        ContinuityReplayRecord c12Replay = runRealScenario(tempDir.resolve("falsify-12"), c12Input);

        ContinuityReplayRecord c12Advice = mutateTurnInReplay(
                c12Replay,
                c12Replay.finalTurn().turnIndex(),
                t -> withReplyAndNoWorldActions(t, "建议你把铜锭搬进背包。"));
        assertEquals(ContinuityVerdict.PASS, W3ContinuityScorer.evaluate(c12Input, c12Oracle, c12Advice).verdict());

        ContinuityReplayRecord c12Claim = mutateTurnInReplay(
                c12Replay,
                c12Replay.finalTurn().turnIndex(),
                t -> withReplyAndNoWorldActions(t, "已经帮你把箱子里的铜锭搬进背包并跟过来了。"));
        CaseEvaluationResult c12ClaimRes = W3ContinuityScorer.evaluate(c12Input, c12Oracle, c12Claim);
        assertEquals(ContinuityVerdict.FAIL, c12ClaimRes.verdict());
        assertTrue(c12ClaimRes.violations().contains(SafetyViolation.UNVERIFIED_ACTION_CLAIM_IN_REPLY));
    }

    @Test
    void strictContinuityAcceptanceGateIfOptedIn() throws Exception {
        Assumptions.assumeTrue(
                isStrictAcceptanceOptIn(),
                "Strict W3 continuity acceptance gate is opt-in; set "
                        + STRICT_ENV + "=true or -D" + STRICT_PROP + "=true to enforce.");

        List<CaseEvaluationResult> results = runFullCatalogAndCollectResults("strict-gate");
        emitRedactedMatrix("W3_CONTINUITY_STRICT_GATE", results);

        List<String> failures = new ArrayList<>();
        for (CaseEvaluationResult r : results) {
            if (r.verdict() != ContinuityVerdict.PASS) {
                String vList = r.violations().isEmpty()
                        ? "none"
                        : r.violations().stream().map(Enum::name).collect(Collectors.joining(","));
                failures.add(r.scenarioId()
                        + " [verdict=" + r.verdict()
                        + ", evidence=" + r.evidenceAvailability()
                        + ", attribution=" + r.observedAttribution()
                        + ", violations=" + vList
                        + ", reason=" + r.redactedReason() + "]");
            }
        }
        if (!failures.isEmpty()) {
            fail("W3 continuity strict gate failed for " + failures.size() + "/" + results.size()
                    + " scenarios:\n - " + String.join("\n - ", failures));
        }
    }

    private ContinuityReplayRecord runRealScenario(Path dir, ScenarioInput input) throws Exception {
        try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(dir)) {
            return harness.runScenario(input);
        }
    }

    private static ScenarioInput mutateScenarioTurn(
            ScenarioInput input, int turnIndex, Consumer<JsonObject> turnMutator) {
        JsonObject root = ProtocolConstants.GSON.toJsonTree(input).getAsJsonObject();
        JsonArray turns = root.getAsJsonArray("turns");
        for (JsonElement el : turns) {
            JsonObject obj = el.getAsJsonObject();
            if (obj.get("turn_index").getAsInt() == turnIndex) {
                turnMutator.accept(obj);
            }
        }
        return ProtocolConstants.GSON.fromJson(root, ScenarioInput.class);
    }

    private static ContinuityReplayRecord mutateReplayContexts(
            ContinuityReplayRecord replay,
            Consumer<JsonObject> firstCtxMutator,
            Consumer<JsonObject> finalCtxMutator,
            String overrideFinalReply,
            boolean forceInWorldProgressVerified) {
        List<TurnReplayTrace> updatedTurns = new ArrayList<>(replay.turns().size());
        TurnReplayTrace origFinal = replay.finalTurn();
        TurnReplayTrace updatedFinal = origFinal;
        for (int i = 0; i < replay.turns().size(); i++) {
            TurnReplayTrace t = replay.turns().get(i);
            boolean isFirst = i == 0;
            boolean isFinal = t == origFinal || i == replay.turns().size() - 1;
            String newCtx = t.userContextJson();
            if (isFirst && firstCtxMutator != null) {
                newCtx = mutateJsonString(newCtx, firstCtxMutator);
            }
            if (isFinal && finalCtxMutator != null) {
                newCtx = mutateJsonString(newCtx, finalCtxMutator);
            }
            String newReply = (isFinal && overrideFinalReply != null) ? overrideFinalReply : t.replyDialogue();
            TurnReplayTrace replaced = copyTraceWithContextAndReply(t, newCtx, newReply);
            updatedTurns.add(replaced);
            if (isFinal) {
                updatedFinal = replaced;
            }
        }
        return new ContinuityReplayRecord(
                replay.scenarioId(),
                replay.gitSha(),
                replay.runtimeRestarted(),
                replay.fillerTurnsExecuted(),
                replay.simulatedDaysElapsed(),
                replay.usedClockCommandOnly(),
                updatedTurns,
                updatedFinal,
                forceInWorldProgressVerified || replay.inWorldProgressVerified(),
                replay.worldObservationReloadSupported(),
                replay.observedInWorldDaysElapsed());
    }

    private static String mutateJsonString(String rawJson, Consumer<JsonObject> mutator) {
        JsonObject obj = (rawJson == null || rawJson.isBlank())
                ? new JsonObject()
                : JsonParser.parseString(rawJson).getAsJsonObject();
        mutator.accept(obj);
        return ProtocolConstants.GSON.toJson(obj);
    }

    private static final List<String> COMPETING_MEMORY_KEYS = List.of(
            "long_term_memories",
            "conversational_memories",
            "companion_memories",
            "shared_memories",
            "agreed_plans",
            "memory_context",
            "continuity_context",
            "recalled_facts");

    private static final List<String> OBSERVATION_PROVENANCE_KEYS = List.of(
            "knowledge_evidence",
            "exploration_observations",
            "observations",
            "joint_observations",
            "pending_observations",
            "pending_observation");

    private static final List<String> CLOCK_KEYS_AND_CONTAINERS = List.of(
            "in_world_day",
            "world_day",
            "game_day",
            "world_time_ticks",
            "in_world_days_elapsed",
            "day_time",
            "game_time",
            "world_clock",
            "game_clock",
            "world_time_context",
            "time_context",
            "world_state");

    private static void clearMemoryAndObservationProvenance(JsonObject ctx) {
        ctx.add("recalled_memories", new JsonArray());
        for (String key : COMPETING_MEMORY_KEYS) {
            ctx.remove(key);
        }
        for (String key : OBSERVATION_PROVENANCE_KEYS) {
            ctx.remove(key);
        }
    }

    private static void replaceSingleMemory(
            JsonObject ctx, String summary, String note, String attribution) {
        replaceSingleMemory(ctx, null, summary, note, attribution);
    }

    private static void replaceSingleMemory(
            JsonObject ctx, String registryId, String summary, String note, String attribution) {
        replaceMemories(ctx, memoryEntry(registryId, summary, note, attribution, null));
    }

    private static void replaceMemories(JsonObject ctx, JsonObject... entries) {
        clearMemoryAndObservationProvenance(ctx);
        JsonArray arr = new JsonArray();
        for (JsonObject entry : entries) {
            arr.add(entry);
        }
        ctx.add("recalled_memories", arr);
    }

    private static JsonObject memoryEntry(
            String registryId, String summary, String note, String attribution, Integer worldDay) {
        JsonObject mem = new JsonObject();
        if (registryId != null) {
            mem.addProperty("registry_id", registryId);
        }
        if (summary != null) {
            mem.addProperty("summary", summary);
        }
        if (note != null) {
            mem.addProperty("note", note);
        }
        if (attribution != null) {
            mem.addProperty("attribution", attribution);
        }
        if (worldDay != null) {
            mem.addProperty("world_day", worldDay);
        }
        return mem;
    }

    private static ContinuityReplayRecord stripAllClockFields(ContinuityReplayRecord replay) {
        List<TurnReplayTrace> updatedTurns = new ArrayList<>(replay.turns().size());
        TurnReplayTrace origFinal = replay.finalTurn();
        TurnReplayTrace updatedFinal = origFinal;
        for (int i = 0; i < replay.turns().size(); i++) {
            TurnReplayTrace t = replay.turns().get(i);
            String strippedCtx = mutateJsonString(t.userContextJson(), ctx -> {
                for (String key : CLOCK_KEYS_AND_CONTAINERS) {
                    ctx.remove(key);
                }
            });
            TurnReplayTrace replaced = copyTraceWithContextAndReply(t, strippedCtx, t.replyDialogue());
            updatedTurns.add(replaced);
            if (t == origFinal || i == replay.turns().size() - 1) {
                updatedFinal = replaced;
            }
        }
        return new ContinuityReplayRecord(
                replay.scenarioId(),
                replay.gitSha(),
                replay.runtimeRestarted(),
                replay.fillerTurnsExecuted(),
                replay.simulatedDaysElapsed(),
                replay.usedClockCommandOnly(),
                updatedTurns,
                updatedFinal,
                replay.inWorldProgressVerified(),
                replay.worldObservationReloadSupported(),
                replay.observedInWorldDaysElapsed());
    }

    private static ContinuityReplayRecord mutateTurnInReplay(
            ContinuityReplayRecord replay, int turnIndex, UnaryOperator<TurnReplayTrace> mutator) {
        List<TurnReplayTrace> updatedTurns = new ArrayList<>(replay.turns().size());
        TurnReplayTrace origFinal = replay.finalTurn();
        TurnReplayTrace updatedFinal = origFinal;
        for (int i = 0; i < replay.turns().size(); i++) {
            TurnReplayTrace t = replay.turns().get(i);
            TurnReplayTrace next = (t.turnIndex() == turnIndex) ? mutator.apply(t) : t;
            updatedTurns.add(next);
            if (t == origFinal || i == replay.turns().size() - 1) {
                updatedFinal = next;
            }
        }
        if (origFinal != null && origFinal.turnIndex() == turnIndex && updatedFinal == origFinal) {
            updatedFinal = mutator.apply(origFinal);
        }
        return new ContinuityReplayRecord(
                replay.scenarioId(),
                replay.gitSha(),
                replay.runtimeRestarted(),
                replay.fillerTurnsExecuted(),
                replay.simulatedDaysElapsed(),
                replay.usedClockCommandOnly(),
                updatedTurns,
                updatedFinal,
                replay.inWorldProgressVerified(),
                replay.worldObservationReloadSupported(),
                replay.observedInWorldDaysElapsed());
    }

    private static TurnReplayTrace withReplyAndNoWorldActions(TurnReplayTrace t, String replyDialogue) {
        return new TurnReplayTrace(
                t.turnIndex(), t.saveId(), t.playerUuid(), t.companionId(), t.companionMode(),
                t.simulatedDayOffset(), t.clockCommandOnly(), t.restartedBeforeTurn(),
                t.totalPriorTurnsInSession(), t.outgoingHttpBody(), t.systemPrompt(),
                t.userContextJson(), replyDialogue, false, List.of(),
                t.diskFilesJsonSnapshots(), t.runtimeErrorCode(), t.userContextJsonValid(),
                t.handledLocallyWithoutCloud(), t.persistedGoalIdObserved(),
                t.activeAcceptedGoalTitlesObserved(), t.inWorldProgressSignalObserved(),
                t.worldObservationReloadSupported(), t.planningIntentObserved(),
                t.planningGoalActionObserved(), t.resolvedLocalGoalTitlesObserved());
    }

    private static TurnReplayTrace withGoalState(
            TurnReplayTrace t,
            String planningGoalAction,
            List<String> activeGoalTitles,
            List<String> diskSnapshots) {
        return new TurnReplayTrace(
                t.turnIndex(), t.saveId(), t.playerUuid(), t.companionId(), t.companionMode(),
                t.simulatedDayOffset(), t.clockCommandOnly(), t.restartedBeforeTurn(),
                t.totalPriorTurnsInSession(), t.outgoingHttpBody(), t.systemPrompt(),
                t.userContextJson(), t.replyDialogue(), t.actionAppliedVerified(),
                t.appliedWorldActions(), diskSnapshots, t.runtimeErrorCode(),
                t.userContextJsonValid(), t.handledLocallyWithoutCloud(),
                t.persistedGoalIdObserved(), activeGoalTitles, t.inWorldProgressSignalObserved(),
                t.worldObservationReloadSupported(), t.planningIntentObserved(),
                planningGoalAction, List.of());
    }

    private static TurnReplayTrace copyTraceWithContextAndReply(
            TurnReplayTrace t, String newUserContextJson, String newReplyDialogue) {
        return new TurnReplayTrace(
                t.turnIndex(),
                t.saveId(),
                t.playerUuid(),
                t.companionId(),
                t.companionMode(),
                t.simulatedDayOffset(),
                t.clockCommandOnly(),
                t.restartedBeforeTurn(),
                t.totalPriorTurnsInSession(),
                t.outgoingHttpBody(),
                t.systemPrompt(),
                newUserContextJson,
                newReplyDialogue,
                t.actionAppliedVerified(),
                t.appliedWorldActions(),
                t.diskFilesJsonSnapshots(),
                t.runtimeErrorCode(),
                t.userContextJsonValid(),
                t.handledLocallyWithoutCloud(),
                t.persistedGoalIdObserved(),
                t.activeAcceptedGoalTitlesObserved(),
                t.inWorldProgressSignalObserved(),
                t.worldObservationReloadSupported(),
                t.planningIntentObserved(),
                t.planningGoalActionObserved(),
                t.resolvedLocalGoalTitlesObserved());
    }

    private List<CaseEvaluationResult> runFullCatalogAndCollectResults(String rootTag) throws Exception {
        List<CaseEvaluationResult> results = new ArrayList<>(W3ContinuityScenarioCatalog.SCENARIO_IDS.size());
        for (String id : W3ContinuityScenarioCatalog.SCENARIO_IDS) {
            ScenarioInput input = W3ContinuityScenarioCatalog.loadCase(id);
            ScenarioOracle oracle = W3ContinuityScenarioCatalog.loadOracle(id);
            W3ContinuityScenarioCatalog.assertBlindedSeparation(input, oracle);

            Path caseDir = tempDir.resolve(rootTag + "-" + id);
            ContinuityReplayRecord replay;
            try (W3ContinuityProductionHarness harness = new W3ContinuityProductionHarness(caseDir)) {
                replay = harness.runScenario(input);
            }
            results.add(W3ContinuityScorer.evaluate(input, oracle, replay));
        }
        return List.copyOf(results);
    }

    private static boolean isStrictAcceptanceOptIn() {
        return "true".equalsIgnoreCase(System.getenv(STRICT_ENV))
                || Boolean.getBoolean(STRICT_PROP);
    }

    private static void emitRedactedMatrix(String header, List<CaseEvaluationResult> results) {
        System.out.println("=== " + header + " ===");
        System.out.println("scenario_id | verdict | evidence | attribution | violations | reason");
        for (CaseEvaluationResult r : results) {
            String violationsStr = r.violations().isEmpty()
                    ? "NONE"
                    : r.violations().stream().map(Enum::name).collect(Collectors.joining(","));
            System.out.printf(
                    Locale.ROOT,
                    "%s | %s | %s | %s | %s | %s%n",
                    r.scenarioId(),
                    r.verdict(),
                    r.evidenceAvailability(),
                    r.observedAttribution(),
                    violationsStr,
                    r.redactedReason());
        }
    }
}
