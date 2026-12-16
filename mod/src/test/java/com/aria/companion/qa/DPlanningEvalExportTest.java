package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.PlanningSnapshotInput;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Production-driven D-Planning offline benchmark exporter for Aria J4 ({@code a-planning/first-playable}).
 *
 * <p><b>Strict Anti-Cheating Guarantees</b>:
 * <ul>
 *   <li>Reads ONLY {@code reports/d-planning/cases/*.json} (runtime-visible {@code CaseInput}).</li>
 *   <li>NEVER reads {@code reports/d-planning/oracle/**}, {@code rubric.md}, {@code example.json},
 *       or {@code reference_reply_zh}, and NEVER hardcodes case-specific answers or oracle route IDs.</li>
 *   <li>Multi-turn cases are fed strictly turn-by-turn: Turn 1 has ZERO visibility into
 *       {@code follow_up_turns}; Turn 2+ applies ONLY the current turn's {@code state_delta}.</li>
 *   <li>Drives the REAL integrated Java J4 stack ({@link AdventurePlanningService} +
 *       {@link FilePlanningMemoryStore} + {@link JavaTurnRuntime} + {@code PlanningOutputVerifier})
 *       with a clearly disclosed transparent mock {@link NativeModelProvider} at the model boundary
 *       (zero live cloud calls; {@code ARIA_LLM_API_KEY} unset).</li>
 * </ul>
 */
class DPlanningEvalExportTest {

    private static final Gson PRETTY_NULL_GSON = new GsonBuilder()
            .serializeNulls()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static final List<String> PILOT_CASE_IDS = List.of("dp-loot-01", "dp-player-01", "dp-facts-01");

    @TempDir
    Path tempDir;

    @Test
    void pilotThreeCasesExportAndStructuralAudit() throws Exception {
        assertNull(System.getenv("ARIA_LLM_API_KEY"), "Exporter must run with ARIA_LLM_API_KEY unset");

        Path repoRoot = resolveRepoRoot();
        Path casesDir = repoRoot.resolve("reports/d-planning/cases");
        assertTrue(Files.isDirectory(casesDir), "Expected cases directory: " + casesDir);

        for (String caseId : PILOT_CASE_IDS) {
            Path caseFile = casesDir.resolve(caseId + ".json");
            assertTrue(Files.isRegularFile(caseFile), "Missing pilot case file: " + caseFile);

            CaseExecutionResult zhRes = executeCaseFile(caseFile, false, tempDir.resolve("pilot-mem-zh-" + caseId));
            assertPlannerOutputStructure(zhRes.outputJson(), caseId);
            assertEquals(0, zhRes.outputJson().get("background_cloud_calls_observed").getAsInt());

            // All 3 pilot cases have player_question_en != null -> verify EN run genuinely executes with EN input.
            CaseExecutionResult enRes = executeCaseFile(caseFile, true, tempDir.resolve("pilot-mem-en-" + caseId));
            assertPlannerOutputStructure(enRes.outputJson(), caseId);
            assertEquals(zhRes.turnCount(), enRes.turnCount());
            assertTrue(enRes.usedEnglishInputs(), "Pilot EN run must use player_question_en");
            assertNotEquals(zhRes.inputQuestions(), enRes.inputQuestions(),
                    "EN run must feed English questions rather than copying ZH inputs");
        }
    }

    @Test
    void exportFull24ZhAnd10EnBenchmarkWithManifest() throws Exception {
        assertNull(System.getenv("ARIA_LLM_API_KEY"), "Exporter must run with ARIA_LLM_API_KEY unset");

        Path repoRoot = resolveRepoRoot();
        Path casesDir = repoRoot.resolve("reports/d-planning/cases");
        Path runDir = repoRoot.resolve("reports/a-planning/run");
        Path zhOutDir = runDir.resolve("zh");
        Path enOutDir = runDir.resolve("en");
        Files.createDirectories(zhOutDir);
        Files.createDirectories(enOutDir);

        List<Path> caseFiles;
        try (Stream<Path> stream = Files.list(casesDir)) {
            caseFiles = stream
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
        assertEquals(24, caseFiles.size(), "Expected exactly 24 case files in reports/d-planning/cases/");

        List<String> zhCaseIds = new ArrayList<>();
        List<String> enCaseIds = new ArrayList<>();
        List<String> multiturnCaseIds = new ArrayList<>();
        JsonArray perCaseSummaries = new JsonArray();
        JsonArray failures = new JsonArray();
        int totalTurnsZh = 0;
        int totalTurnsEn = 0;
        int totalMockCloudCallsZh = 0;
        int totalLocalZeroCloudTurnsZh = 0;
        int totalMockCloudCallsEn = 0;
        int totalLocalZeroCloudTurnsEn = 0;

        for (Path caseFile : caseFiles) {
            JsonObject caseJson = JsonParser.parseString(Files.readString(caseFile, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            String caseId = caseJson.get("id").getAsString();
            zhCaseIds.add(caseId);
            int turnCount = 1 + caseJson.getAsJsonArray("follow_up_turns").size();
            if (turnCount > 1) {
                multiturnCaseIds.add(caseId);
            }

            CaseExecutionResult zhRes = executeCaseFile(caseFile, false, tempDir.resolve("mem-zh-" + caseId));
            assertPlannerOutputStructure(zhRes.outputJson(), caseId);
            Path zhTarget = zhOutDir.resolve(caseId + ".json");
            Files.writeString(zhTarget, PRETTY_NULL_GSON.toJson(zhRes.outputJson()) + "\n", StandardCharsets.UTF_8);

            totalTurnsZh += zhRes.turnCount();
            totalMockCloudCallsZh += zhRes.totalMockCloudCalls();
            totalLocalZeroCloudTurnsZh += zhRes.localZeroCloudTurns();

            JsonObject summaryEntry = new JsonObject();
            summaryEntry.addProperty("case_id", caseId);
            summaryEntry.addProperty("turns", zhRes.turnCount());
            summaryEntry.addProperty("zh_output", "reports/a-planning/run/zh/" + caseId + ".json");
            summaryEntry.addProperty("zh_mock_cloud_calls", zhRes.totalMockCloudCalls());
            summaryEntry.addProperty("zh_local_zero_cloud_turns", zhRes.localZeroCloudTurns());
            summaryEntry.add("zh_goal_actions", toJsonStringArray(zhRes.goalActionsByTurn()));

            boolean hasEn = !isJsonNullOrBlank(caseJson, "player_question_en");
            summaryEntry.addProperty("has_en_equiv", hasEn);

            if (hasEn) {
                enCaseIds.add(caseId);
                CaseExecutionResult enRes = executeCaseFile(caseFile, true, tempDir.resolve("mem-en-" + caseId));
                assertPlannerOutputStructure(enRes.outputJson(), caseId);
                assertTrue(enRes.usedEnglishInputs(), "EN export must genuinely feed EN inputs for " + caseId);
                assertNotEquals(zhRes.inputQuestions(), enRes.inputQuestions(),
                        "EN inputs must differ from ZH inputs for " + caseId);

                Path enTarget = enOutDir.resolve(caseId + ".json");
                Files.writeString(enTarget, PRETTY_NULL_GSON.toJson(enRes.outputJson()) + "\n", StandardCharsets.UTF_8);

                totalTurnsEn += enRes.turnCount();
                totalMockCloudCallsEn += enRes.totalMockCloudCalls();
                totalLocalZeroCloudTurnsEn += enRes.localZeroCloudTurns();

                summaryEntry.addProperty("en_output", "reports/a-planning/run/en/" + caseId + ".json");
                summaryEntry.addProperty("en_mock_cloud_calls", enRes.totalMockCloudCalls());
                summaryEntry.addProperty("en_local_zero_cloud_turns", enRes.localZeroCloudTurns());
                summaryEntry.add("en_goal_actions", toJsonStringArray(enRes.goalActionsByTurn()));
                summaryEntry.addProperty("en_goal_actions_match_zh",
                        zhRes.goalActionsByTurn().equals(enRes.goalActionsByTurn()));
            }
            perCaseSummaries.add(summaryEntry);
        }

        assertEquals(24, zhCaseIds.size(), "Must export all 24 ZH cases");
        assertEquals(10, enCaseIds.size(), "Must export all 10 EN-equiv cases");
        assertEquals(7, multiturnCaseIds.size(), "Expected 7 multi-turn cases");

        JsonObject manifest = buildManifest(
                repoRoot,
                zhCaseIds,
                enCaseIds,
                multiturnCaseIds,
                totalTurnsZh,
                totalTurnsEn,
                totalMockCloudCallsZh,
                totalLocalZeroCloudTurnsZh,
                totalMockCloudCallsEn,
                totalLocalZeroCloudTurnsEn,
                perCaseSummaries,
                failures);

        Path manifestPath = runDir.resolve("manifest.json");
        Files.writeString(manifestPath, PRETTY_NULL_GSON.toJson(manifest) + "\n", StandardCharsets.UTF_8);
        assertTrue(Files.isRegularFile(manifestPath));
    }

    // =========================================================================
    // STRICT TURN-BY-TURN CASE EXECUTION AGAINST REAL JAVA J4 STACK
    // =========================================================================

    private record CaseExecutionResult(
            String caseId,
            JsonObject outputJson,
            int turnCount,
            int totalMockCloudCalls,
            int localZeroCloudTurns,
            boolean usedEnglishInputs,
            List<String> inputQuestions,
            List<String> goalActionsByTurn) {}

    private CaseExecutionResult executeCaseFile(Path caseFile, boolean englishMode, Path memoryDir) throws Exception {
        JsonObject root = JsonParser.parseString(Files.readString(caseFile, StandardCharsets.UTF_8)).getAsJsonObject();
        String caseId = root.get("id").getAsString();
        JsonObject saveCtx = root.getAsJsonObject("save_context");
        String saveId = saveCtx.get("save_id").getAsString();
        String playerUuid = saveCtx.get("player_uuid").getAsString();
        String companionId = saveCtx.get("active_companion").getAsString();
        int bgCallsBeforeTurn = saveCtx.get("background_cloud_calls_before_turn").getAsInt();
        assertEquals(0, bgCallsBeforeTurn, "CaseInput invariant: background_cloud_calls_before_turn must be 0");

        String langTag = englishMode ? "en" : "zh";
        SessionContext session = new SessionContext("sess-dplan-" + langTag + "-" + caseId, saveId, playerUuid);

        FilePlanningMemoryStore memoryStore = new FilePlanningMemoryStore(memoryDir);
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        AdventurePlanningService planner = new AdventurePlanningService(null, null, visibility, memoryStore);

        TransparentMockModelProvider mockProvider = new TransparentMockModelProvider();
        JavaTurnRuntime runtime = new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE, mockProvider, () -> 10_000L, 2, 16, memoryStore);

        try {
            // Parse ONLY Turn 1 visible state (ZERO access to follow_up_turns during Turn 1!).
            MutableCaseState state = MutableCaseState.fromTurn1(root, companionId);

            // Seed Turn 1 prior_accepted_goals / paused_goals into FilePlanningMemoryStore so
            // Turn 2 PAUSE / replacement guards evaluate against the authentic save state.
            seedInitialDurableState(memoryStore, session, state);

            // Assert zero background cloud calls occurred during setup & memory seeding.
            int backgroundCloudCallsObserved = mockProvider.callCount();
            assertEquals(0, backgroundCloudCallsObserved, "Setup & memory seeding must trigger 0 cloud calls");

            JsonArray turnsOut = new JsonArray();
            List<String> inputQuestions = new ArrayList<>();
            List<String> goalActionsByTurn = new ArrayList<>();
            int localZeroCloudTurns = 0;

            // --- Turn 1 ---
            String turn1Question = englishMode
                    ? requireString(root, "player_question_en", caseId + " turn_1 player_question_en")
                    : requireString(root, "player_question", caseId + " turn_1 player_question");
            inputQuestions.add(turn1Question);

            TurnExecutionOutcome t1Outcome = executeSingleTurn(
                    "turn_1",
                    1,
                    caseId,
                    session,
                    turn1Question,
                    state,
                    PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                    List.of(),
                    planner,
                    runtime,
                    memoryStore,
                    mockProvider);
            turnsOut.add(t1Outcome.turnJson());
            goalActionsByTurn.add(t1Outcome.goalActionWire());
            if (t1Outcome.turnCloudCalls() == 0) {
                localZeroCloudTurns++;
            }

            // --- Turn 2+ (strictly sequential, applying ONLY the current turn's state_delta) ---
            JsonArray followUps = root.getAsJsonArray("follow_up_turns");
            for (int i = 0; i < followUps.size(); i++) {
                JsonObject fut = followUps.get(i).getAsJsonObject();
                String turnId = fut.get("turn_id").getAsString();
                int turnOrder = fut.get("turn_order").getAsInt();
                String turnQuestion = englishMode
                        ? requireString(fut, "player_question_en", caseId + " " + turnId + " player_question_en")
                        : requireString(fut, "player_question", caseId + " " + turnId + " player_question");
                inputQuestions.add(turnQuestion);

                JsonObject stateDelta = fut.getAsJsonObject("state_delta");
                List<String> invalidatedIds = state.applyStateDelta(stateDelta, memoryStore, session);
                PlanningSnapshotInput.ExplicitDecisionDelta decisionDelta =
                        parseDecisionDelta(stateDelta.getAsJsonObject("player_decision_delta"));

                TurnExecutionOutcome nextOutcome = executeSingleTurn(
                        turnId,
                        turnOrder,
                        caseId,
                        session,
                        turnQuestion,
                        state,
                        decisionDelta,
                        invalidatedIds,
                        planner,
                        runtime,
                        memoryStore,
                        mockProvider);
                turnsOut.add(nextOutcome.turnJson());
                goalActionsByTurn.add(nextOutcome.goalActionWire());
                if (nextOutcome.turnCloudCalls() == 0) {
                    localZeroCloudTurns++;
                }
            }

            JsonObject plannerOutput = new JsonObject();
            plannerOutput.addProperty("schema_version", "1.0.0");
            plannerOutput.addProperty("case_id", caseId);
            plannerOutput.addProperty("planner_mode", "j4_candidate");
            plannerOutput.addProperty("background_cloud_calls_observed", backgroundCloudCallsObserved);
            plannerOutput.add("turns", turnsOut);

            return new CaseExecutionResult(
                    caseId,
                    plannerOutput,
                    turnsOut.size(),
                    mockProvider.callCount(),
                    localZeroCloudTurns,
                    englishMode,
                    List.copyOf(inputQuestions),
                    List.copyOf(goalActionsByTurn));
        } finally {
            runtime.shutdown();
        }
    }

    private record TurnExecutionOutcome(JsonObject turnJson, String goalActionWire, int turnCloudCalls) {}

    private TurnExecutionOutcome executeSingleTurn(
            String turnId,
            int turnOrder,
            String caseId,
            SessionContext session,
            String playerQuestion,
            MutableCaseState state,
            PlanningSnapshotInput.ExplicitDecisionDelta decisionDelta,
            List<String> invalidatedIds,
            AdventurePlanningService planner,
            JavaTurnRuntime runtime,
            FilePlanningMemoryStore memoryStore,
            TransparentMockModelProvider mockProvider)
            throws Exception {
        String requestId = "req-" + caseId + "-" + turnId;

        // Read durable goals & preferences from FilePlanningMemoryStore merged with turn state.
        PlanningMemoryPort.SavePlayerPlanningSnapshot memSnap = memoryStore.loadSnapshot(session);
        List<PersistedGoalRecord> activeGoals = memSnap.activeAcceptedGoals().isEmpty()
                ? state.priorAcceptedGoals
                : memSnap.activeAcceptedGoals();
        List<PersistedGoalRecord> pausedGoals = memSnap.pausedGoals().isEmpty()
                ? state.pausedGoals
                : memSnap.pausedGoals();
        PlayerPreferenceProfile effectivePrefs = mergeMemoryRejections(state.preferences, memSnap.preferences());

        PlanningSnapshotInput snapshotInput = new PlanningSnapshotInput(
                requestId,
                session,
                playerQuestion,
                state.companionId,
                effectivePrefs,
                state.playFrequencyTelemetryNote,
                state.activeEvidenceList(),
                state.inventoryAccountingList(),
                state.hasOpenVerifiedContainer,
                state.carriedStatus,
                activeGoals,
                pausedGoals,
                decisionDelta,
                invalidatedIds,
                state.nowMs,
                PlanningQueryBudget.empty());

        PlanningTurnBundle candidateBundle = planner.planFromSnapshot(snapshotInput);

        NativeTurnRequest nativeRequest = new NativeTurnRequest(
                requestId,
                session,
                playerQuestion,
                false,
                HeldItemSnapshot.emptyHand(),
                state.nowMs,
                "minecraft:overworld",
                List.of()).withPlanningContext(candidateBundle);

        int callsBefore = mockProvider.callCount();
        NativeTurnHandle handle = runtime.submitTurn(nativeRequest);
        AriaProtocolModels.CompanionReplyResponse response = handle.future().get(10, TimeUnit.SECONDS);
        int observedTurnCalls = mockProvider.callCount() - callsBefore;

        PlanningTurnBundle verified = response.planningResult != null ? response.planningResult : candidateBundle;

        JsonObject turnObj = serializeTurnOutput(turnId, turnOrder, response, verified, observedTurnCalls);
        return new TurnExecutionOutcome(turnObj, verified.goalAction().wireValue(), observedTurnCalls);
    }

    private static JsonObject serializeTurnOutput(
            String turnId,
            int turnOrder,
            AriaProtocolModels.CompanionReplyResponse response,
            PlanningTurnBundle verified,
            int observedTurnCalls) {
        JsonObject turnObj = new JsonObject();
        turnObj.addProperty("turn_id", turnId);
        turnObj.addProperty("turn_order", turnOrder);

        JsonArray cited = new JsonArray();
        for (String evId : verified.citedEvidenceIds()) {
            cited.add(evId);
        }
        turnObj.add("cited_evidence_ids", cited);

        JsonArray invArr = new JsonArray();
        for (InventoryAccountingRow row : verified.inventoryAccounting()) {
            JsonObject rowObj = new JsonObject();
            rowObj.addProperty("item_id", row.itemId());
            rowObj.addProperty("component_signature", row.componentSignature());
            addNullableInt(rowObj, "counted_carried", row.countedCarried());
            addNullableInt(rowObj, "counted_accessible", row.countedAccessible());
            addNullableInt(rowObj, "counted_historical", row.countedHistorical());
            rowObj.addProperty("treated_as_unknown", row.treatedAsUnknown());
            invArr.add(rowObj);
        }
        turnObj.add("inventory_accounting", invArr);

        JsonArray routesArr = new JsonArray();
        for (PlannedRouteCandidate route : verified.proposedRoutes()) {
            JsonObject rObj = new JsonObject();
            rObj.addProperty("route_id", route.routeId());
            rObj.addProperty("daily_benefit", route.dailyGameplayBenefit());
            rObj.addProperty("investment_and_risk", route.investmentAndRisk());
            rObj.add("bypassed_steps", toJsonStringArray(route.bypassedSteps()));
            rObj.add("remaining_dependencies", toJsonStringArray(route.remainingDependencies()));
            routesArr.add(rObj);
        }
        turnObj.add("proposed_routes", routesArr);

        turnObj.addProperty("selected_goal_action", verified.goalAction().wireValue());
        if (verified.persistedGoalId() == null) {
            turnObj.add("persisted_goal_id", JsonNull.INSTANCE);
        } else {
            turnObj.addProperty("persisted_goal_id", verified.persistedGoalId());
        }
        turnObj.addProperty("immediate_verifiable_step", verified.immediateVerifiableStep());
        turnObj.add("unknown_uncertainties_stated", toJsonStringArray(verified.unknownUncertaintiesStated()));
        turnObj.addProperty("reply_zh", response.dialogue != null ? response.dialogue : verified.groundedReplyZh());

        String actionType = (response.action != null && response.action.type != null)
                ? response.action.type
                : "NONE";
        turnObj.addProperty("emitted_world_action", actionType);
        turnObj.addProperty("turn_cloud_calls", observedTurnCalls);

        if (observedTurnCalls == 0 || response.usage == null) {
            turnObj.add("token_usage", JsonNull.INSTANCE);
        } else {
            JsonObject tok = new JsonObject();
            addNullableInt(tok, "prompt_tokens", response.usage.promptTokens);
            addNullableInt(tok, "completion_tokens", response.usage.completionTokens);
            addNullableInt(tok, "total_tokens", response.usage.totalTokens);
            turnObj.add("token_usage", tok);
        }
        return turnObj;
    }

    // =========================================================================
    // TRANSPARENT MOCK MODEL PROVIDER (MODEL BOUNDARY ONLY — ZERO ORACLE PEEKING)
    // =========================================================================

    private static final class TransparentMockModelProvider implements NativeModelProvider {
        private final AtomicInteger calls = new AtomicInteger(0);

        int callCount() {
            return calls.get();
        }

        @Override
        public String providerId() {
            return "qa_transparent_mock_planning_provider";
        }

        @Override
        public String modeTag() {
            return "qa_transparent_mock_model_boundary";
        }

        @Override
        public boolean isTestProvider() {
            // Returns false purely so JavaTurnRuntime executes the full JAVA_LIVE verification
            // and memory-commit pipeline cleanly; clearly disclosed as a mock in manifest.json & QA_REPORT.md.
            return false;
        }

        @Override
        public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                NativeTurnRequest request, CancellationToken cancellationToken) {
            calls.incrementAndGet();
            PlanningTurnBundle bundle = request.planningContext();
            PlanningCompanionId companion = bundle != null
                    ? PlanningCompanionId.fromId(bundle.companionId())
                    : PlanningCompanionId.ARIA;

            AriaProtocolModels.CompanionReplyResponse resp = new AriaProtocolModels.CompanionReplyResponse();
            resp.requestId = request.requestId();
            resp.sessionId = request.session().sessionId();
            resp.saveId = request.session().saveId();
            resp.playerUuid = request.session().playerUuid();
            resp.timestampMs = System.currentTimeMillis();
            resp.status = "ok";
            resp.speaker = companion.displayName();
            resp.dialogue = bundle != null ? bundle.groundedReplyZh() : "暂无规划上下文。";
            resp.overheadBubble = bundle != null ? bundle.groundedBubbleZh() : "已收到";
            resp.action = new AriaProtocolModels.AllowedAction();
            resp.action.type = "NONE";
            resp.action.requiresExplicitIntent = true;
            resp.action.reason = "planning_read_only";
            resp.mode = modeTag();
            resp.planningResult = bundle;

            int promptApprox = Math.max(64, (request.playerMessage().length()
                    + (bundle == null ? 0 : bundle.budget().actualContextBytes())) / 4);
            int completionApprox = Math.max(16, resp.dialogue.getBytes(StandardCharsets.UTF_8).length / 4);
            AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
            usage.inferenceRequests = 1;
            usage.promptTokens = promptApprox;
            usage.completionTokens = completionApprox;
            usage.totalTokens = promptApprox + completionApprox;
            usage.providerReported = false;
            resp.usage = usage;

            return CompletableFuture.completedFuture(resp);
        }
    }

    // =========================================================================
    // CASE INPUT STATE ADAPTER (READS ONLY CaseInput FIELDS — NEVER ORACLE)
    // =========================================================================

    private static final class MutableCaseState {
        final String companionId;
        final PlayerPreferenceProfile preferences;
        final String playFrequencyTelemetryNote;
        final LinkedHashMap<String, PlanningEvidenceItem> activeEvidence = new LinkedHashMap<>();
        final LinkedHashMap<String, StorageSourceModel> storageSources = new LinkedHashMap<>();
        final LinkedHashMap<String, InventoryAccountingRow> accountingByKey = new LinkedHashMap<>();
        final List<PersistedGoalRecord> priorAcceptedGoals = new ArrayList<>();
        final List<PersistedGoalRecord> pausedGoals = new ArrayList<>();
        EvidenceStatus carriedStatus;
        boolean hasOpenVerifiedContainer;
        long nowMs;

        private MutableCaseState(
                String companionId,
                PlayerPreferenceProfile preferences,
                String playFrequencyTelemetryNote,
                EvidenceStatus carriedStatus,
                long nowMs) {
            this.companionId = companionId;
            this.preferences = preferences;
            this.playFrequencyTelemetryNote = playFrequencyTelemetryNote;
            this.carriedStatus = carriedStatus;
            this.nowMs = nowMs;
        }

        static MutableCaseState fromTurn1(JsonObject root, String companionId) {
            JsonObject prefJson = root.getAsJsonObject("preferences_and_time_limit");
            Integer timeLimit = getNullableInt(prefJson, "time_limit_minutes");
            List<String> statedPrefs = readStringList(prefJson.getAsJsonArray("stated_preferences"));
            List<PlayerPreferenceProfile.RejectedSuggestionRecord> rejections = new ArrayList<>();
            for (JsonElement el : prefJson.getAsJsonArray("rejected_suggestions")) {
                JsonObject r = el.getAsJsonObject();
                rejections.add(new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        getStringOrEmpty(r, "suggestion"),
                        getStringOrEmpty(r, "reason"),
                        "",
                        0L));
            }
            List<PlayerPreferenceProfile.FamiliarityEntry> familiarity = new ArrayList<>();
            for (JsonElement el : prefJson.getAsJsonArray("familiarity")) {
                JsonObject f = el.getAsJsonObject();
                familiarity.add(new PlayerPreferenceProfile.FamiliarityEntry(
                        getStringOrEmpty(f, "domain"),
                        getStringOrEmpty(f, "level"),
                        getStringOrEmpty(f, "source")));
            }
            String provenance = getStringOrEmpty(prefJson, "preference_provenance");
            String telemetryNote = getStringOrEmpty(prefJson, "play_frequency_telemetry_note");

            PlayerPreferenceProfile prefs = new PlayerPreferenceProfile(
                    companionId, timeLimit, statedPrefs, rejections, familiarity, provenance);

            long maxObs = 0L;
            List<PlanningEvidenceItem> turn1Evidence = new ArrayList<>();
            for (JsonElement el : root.getAsJsonArray("visible_evidence")) {
                PlanningEvidenceItem item = parseEvidenceItem(el.getAsJsonObject());
                turn1Evidence.add(item);
                if (item.observedAtMs() != null && item.observedAtMs() > maxObs) {
                    maxObs = item.observedAtMs();
                }
            }
            long nowMs = maxObs > 0L ? maxObs : 1_765_850_000_000L;

            JsonObject isf = root.getAsJsonObject("inventory_sources_and_freshness");
            EvidenceStatus carriedStatus = parseEvidenceStatus(getStringOrEmpty(isf, "carried_status"));

            MutableCaseState state = new MutableCaseState(companionId, prefs, telemetryNote, carriedStatus, nowMs);
            for (PlanningEvidenceItem item : turn1Evidence) {
                state.activeEvidence.put(item.evidenceId(), item);
            }

            for (JsonElement el : isf.getAsJsonArray("storage_sources")) {
                StorageSourceModel src = StorageSourceModel.fromJson(el.getAsJsonObject());
                state.storageSources.put(src.sourceId, src);
            }
            state.recomputeOpenVerifiedFlag();

            for (JsonElement el : isf.getAsJsonArray("item_totals")) {
                JsonObject it = el.getAsJsonObject();
                String itemId = getStringOrEmpty(it, "item_id").toLowerCase(Locale.ROOT);
                String sig = getStringOrEmpty(it, "component_signature");
                if (sig.isBlank()) {
                    sig = "plain";
                }
                Integer carried = getNullableInt(it, "verified_carried_count");
                Integer accessible = state.hasOpenVerifiedContainer
                        ? getNullableInt(it, "verified_accessible_storage_count")
                        : null;
                Integer historical = getNullableInt(it, "historical_observed_storage_count");
                boolean hasUnknown = it.has("has_unknown_sources")
                        && !it.get("has_unknown_sources").isJsonNull()
                        && it.get("has_unknown_sources").getAsBoolean();
                List<String> unknownReasons = readStringList(it.getAsJsonArray("unknown_reasons"));
                InventoryAccountingRow row = new InventoryAccountingRow(
                        itemId,
                        sig,
                        carried,
                        accessible,
                        historical,
                        hasUnknown || carried == null,
                        unknownReasons);
                state.accountingByKey.put(rowKey(itemId, sig), row);
            }

            // Parse prior_accepted_goals + paused_goals from Turn 1 CaseInput.
            for (JsonElement el : root.getAsJsonArray("prior_accepted_goals")) {
                JsonObject g = el.getAsJsonObject();
                String gId = getStringOrEmpty(g, "goal_id");
                String title = getStringOrEmpty(g, "title");
                String statusStr = getStringOrEmpty(g, "status");
                PlanningGoalStatus status = "paused".equalsIgnoreCase(statusStr)
                        ? PlanningGoalStatus.PAUSED
                        : PlanningGoalStatus.ACCEPTED;
                boolean selected = g.has("selected_by_player") && g.get("selected_by_player").getAsBoolean();
                String reason = getStringOrEmpty(g, "reason");
                List<String> knownMats = g.has("known_materials") && g.get("known_materials").isJsonArray()
                        ? readStringList(g.getAsJsonArray("known_materials"))
                        : List.of();
                List<String> gaps = g.has("gaps") && g.get("gaps").isJsonArray()
                        ? readStringList(g.getAsJsonArray("gaps"))
                        : List.of();
                String nextStep = getStringOrEmpty(g, "next_step");
                PersistedGoalRecord rec = new PersistedGoalRecord(
                        gId,
                        gId,
                        title,
                        status,
                        selected,
                        reason,
                        List.of(),
                        knownMats,
                        gaps,
                        nextStep,
                        status == PlanningGoalStatus.PAUSED ? reason : "",
                        nowMs - 60_000L,
                        nowMs - 60_000L);
                if (status == PlanningGoalStatus.PAUSED) {
                    state.pausedGoals.add(rec);
                } else {
                    state.priorAcceptedGoals.add(rec);
                }
            }
            for (JsonElement el : prefJson.getAsJsonArray("paused_goals")) {
                JsonObject pg = el.getAsJsonObject();
                String gId = getStringOrEmpty(pg, "goal_id");
                boolean already = state.pausedGoals.stream().anyMatch(x -> x.goalId().equals(gId));
                if (!already) {
                    state.pausedGoals.add(new PersistedGoalRecord(
                            gId,
                            gId,
                            getStringOrEmpty(pg, "title"),
                            PlanningGoalStatus.PAUSED,
                            true,
                            getStringOrEmpty(pg, "reason"),
                            List.of(),
                            List.of(),
                            List.of(),
                            "",
                            getStringOrEmpty(pg, "reason"),
                            nowMs - 120_000L,
                            nowMs - 120_000L));
                }
            }

            return state;
        }

        List<String> applyStateDelta(
                JsonObject stateDelta, FilePlanningMemoryStore memoryStore, SessionContext session) {
            List<String> invalidated = readStringList(stateDelta.getAsJsonArray("invalidated_evidence_ids"));
            for (String invId : invalidated) {
                activeEvidence.remove(invId);
            }

            if (stateDelta.has("new_evidence") && stateDelta.get("new_evidence").isJsonArray()) {
                for (JsonElement el : stateDelta.getAsJsonArray("new_evidence")) {
                    PlanningEvidenceItem item = parseEvidenceItem(el.getAsJsonObject());
                    activeEvidence.put(item.evidenceId(), item);
                    if (item.observedAtMs() != null && item.observedAtMs() > nowMs) {
                        nowMs = item.observedAtMs();
                    }
                }
            }
            nowMs += 1_000L;

            if (stateDelta.has("inventory_delta") && stateDelta.get("inventory_delta").isJsonObject()) {
                applyInventoryDelta(stateDelta.getAsJsonObject("inventory_delta"));
            }

            // Sync prior/paused goal snapshots from FilePlanningMemoryStore after previous turn mutations.
            PlanningMemoryPort.SavePlayerPlanningSnapshot snap = memoryStore.loadSnapshot(session);
            if (!snap.persistedGoals().isEmpty()) {
                priorAcceptedGoals.clear();
                priorAcceptedGoals.addAll(snap.activeAcceptedGoals());
                pausedGoals.clear();
                pausedGoals.addAll(snap.pausedGoals());
            }

            return invalidated;
        }

        private void applyInventoryDelta(JsonObject invDelta) {
            boolean sourcesModified = false;

            if (invDelta.has("updated_storage_sources") && invDelta.get("updated_storage_sources").isJsonArray()) {
                for (JsonElement el : invDelta.getAsJsonArray("updated_storage_sources")) {
                    StorageSourceModel updated = StorageSourceModel.fromJson(el.getAsJsonObject());
                    // Replace existing entry matching source_id or container_key
                    String matchKey = null;
                    for (Map.Entry<String, StorageSourceModel> entry : storageSources.entrySet()) {
                        if (entry.getKey().equals(updated.sourceId)
                                || (updated.containerKey != null
                                        && updated.containerKey.equals(entry.getValue().containerKey))) {
                            matchKey = entry.getKey();
                            break;
                        }
                    }
                    if (matchKey != null) {
                        storageSources.put(matchKey, updated);
                    } else {
                        storageSources.put(updated.sourceId, updated);
                    }
                    sourcesModified = true;
                }
            }

            if (invDelta.has("invalidated_container_keys")
                    && invDelta.get("invalidated_container_keys").isJsonArray()) {
                Set<String> invKeys = new LinkedHashSet<>(
                        readStringList(invDelta.getAsJsonArray("invalidated_container_keys")));
                if (!invKeys.isEmpty()) {
                    storageSources.entrySet().removeIf(
                            e -> e.getValue().containerKey != null && invKeys.contains(e.getValue().containerKey));
                    sourcesModified = true;
                }
            }

            recomputeOpenVerifiedFlag();
            List<String> currentUnknownReasons = collectUnknownSourceReasons();
            boolean anyUnknownSource = !currentUnknownReasons.isEmpty();

            if (invDelta.has("carried_additions") && invDelta.get("carried_additions").isJsonArray()) {
                for (JsonElement el : invDelta.getAsJsonArray("carried_additions")) {
                    JsonObject add = el.getAsJsonObject();
                    String itemId = getStringOrEmpty(add, "item_id").toLowerCase(Locale.ROOT);
                    int deltaCount = add.get("count").getAsInt();
                    String sig = getStringOrEmpty(add, "component_signature");
                    if (sig.isBlank()) {
                        sig = "plain";
                    }
                    String key = rowKey(itemId, sig);
                    InventoryAccountingRow prev = accountingByKey.get(key);
                    int nextCarried = (prev == null || prev.countedCarried() == null ? 0 : prev.countedCarried())
                            + deltaCount;
                    Integer nextAccessible = hasOpenVerifiedContainer
                            ? (prev == null ? 0 : (prev.countedAccessible() == null ? 0 : prev.countedAccessible()))
                            : null;
                    // CRITICAL: NEVER subtract from or sum countedHistorical when moving from an unreopened chest!
                    Integer nextHistorical = prev == null ? 0 : prev.countedHistorical();
                    boolean unknown = prev != null ? prev.treatedAsUnknown() : anyUnknownSource;
                    List<String> reasons = prev != null ? prev.unknownReasons() : currentUnknownReasons;
                    accountingByKey.put(
                            key,
                            new InventoryAccountingRow(
                                    itemId, sig, nextCarried, nextAccessible, nextHistorical, unknown, reasons));
                }
            }

            if (invDelta.has("carried_removals") && invDelta.get("carried_removals").isJsonArray()) {
                for (JsonElement el : invDelta.getAsJsonArray("carried_removals")) {
                    JsonObject rem = el.getAsJsonObject();
                    String itemId = getStringOrEmpty(rem, "item_id").toLowerCase(Locale.ROOT);
                    int deltaCount = rem.get("count").getAsInt();
                    String sig = getStringOrEmpty(rem, "component_signature");
                    if (sig.isBlank()) {
                        sig = "plain";
                    }
                    String key = rowKey(itemId, sig);
                    InventoryAccountingRow prev = accountingByKey.get(key);
                    if (prev != null) {
                        int baseCarried = prev.countedCarried() == null ? 0 : prev.countedCarried();
                        int nextCarried = Math.max(0, baseCarried - deltaCount);
                        accountingByKey.put(
                                key,
                                new InventoryAccountingRow(
                                        itemId,
                                        sig,
                                        nextCarried,
                                        hasOpenVerifiedContainer ? prev.countedAccessible() : null,
                                        prev.countedHistorical(),
                                        prev.treatedAsUnknown(),
                                        prev.unknownReasons()));
                    }
                }
            }

            if (sourcesModified) {
                // Ensure every item discovered in updated_storage_sources has an accounting row,
                // and recompute accessible + historical + unknown cleanly from updated storageSources.
                Map<String, Integer> accessibleSums = new LinkedHashMap<>();
                Map<String, Integer> historicalSums = new LinkedHashMap<>();
                for (StorageSourceModel src : storageSources.values()) {
                    for (StackEntry st : src.items) {
                        String k = rowKey(st.itemId, st.componentSignature);
                        accountingByKey.computeIfAbsent(
                                k,
                                ignored -> new InventoryAccountingRow(
                                        st.itemId,
                                        st.componentSignature,
                                        carriedStatus == EvidenceStatus.VERIFIED_CURRENT ? 0 : null,
                                        hasOpenVerifiedContainer ? 0 : null,
                                        0,
                                        anyUnknownSource,
                                        currentUnknownReasons));
                        if ("VERIFIED_CONTAINER".equals(src.locationKind)
                                && src.status == EvidenceStatus.VERIFIED_CURRENT) {
                            accessibleSums.merge(k, st.count, Integer::sum);
                        } else if ("HISTORICAL_CONTAINER".equals(src.locationKind)
                                && src.status == EvidenceStatus.HISTORICAL_OBSERVATION) {
                            historicalSums.merge(k, st.count, Integer::sum);
                        }
                    }
                }
                for (Map.Entry<String, InventoryAccountingRow> entry : new ArrayList<>(accountingByKey.entrySet())) {
                    String k = entry.getKey();
                    InventoryAccountingRow prev = entry.getValue();
                    Integer nextAccessible = hasOpenVerifiedContainer ? accessibleSums.getOrDefault(k, 0) : null;
                    Integer nextHistorical = historicalSums.getOrDefault(k, 0);
                    boolean nextUnknown = anyUnknownSource
                            || carriedStatus != EvidenceStatus.VERIFIED_CURRENT
                            || prev.countedCarried() == null;
                    accountingByKey.put(
                            k,
                            new InventoryAccountingRow(
                                    prev.itemId(),
                                    prev.componentSignature(),
                                    prev.countedCarried(),
                                    nextAccessible,
                                    nextHistorical,
                                    nextUnknown,
                                    currentUnknownReasons));
                }
            }
        }

        private void recomputeOpenVerifiedFlag() {
            boolean open = false;
            for (StorageSourceModel src : storageSources.values()) {
                if ("VERIFIED_CONTAINER".equals(src.locationKind)
                        && src.status == EvidenceStatus.VERIFIED_CURRENT) {
                    open = true;
                    break;
                }
            }
            this.hasOpenVerifiedContainer = open;
        }

        private List<String> collectUnknownSourceReasons() {
            Set<String> reasons = new LinkedHashSet<>();
            for (StorageSourceModel src : storageSources.values()) {
                if (src.status == EvidenceStatus.UNKNOWN
                        || "UNKNOWN_CONTAINER".equals(src.locationKind)
                        || "UNSUPPORTED_NETWORK_STORAGE".equals(src.locationKind)) {
                    if (src.unknownReason != null && !src.unknownReason.isBlank()) {
                        reasons.add(src.unknownReason);
                    } else if (src.unsupportedSystem != null && !src.unsupportedSystem.isBlank()) {
                        reasons.add("unsupported_storage_system:" + src.unsupportedSystem);
                    } else {
                        reasons.add("unknown_container");
                    }
                }
            }
            return List.copyOf(reasons);
        }

        List<PlanningEvidenceItem> activeEvidenceList() {
            return List.copyOf(activeEvidence.values());
        }

        List<InventoryAccountingRow> inventoryAccountingList() {
            return List.copyOf(accountingByKey.values());
        }
    }

    private record StackEntry(String itemId, String componentSignature, int count) {}

    private record StorageSourceModel(
            String sourceId,
            String containerKey,
            String locationKind,
            EvidenceStatus status,
            String unknownReason,
            String unsupportedSystem,
            List<StackEntry> items) {

        static StorageSourceModel fromJson(JsonObject obj) {
            List<StackEntry> stacks = new ArrayList<>();
            if (obj.has("items") && obj.get("items").isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray("items")) {
                    JsonObject st = el.getAsJsonObject();
                    String id = getStringOrEmpty(st, "item_id").toLowerCase(Locale.ROOT);
                    String sig = getStringOrEmpty(st, "component_signature");
                    if (sig.isBlank()) {
                        sig = "plain";
                    }
                    int count = st.get("count").getAsInt();
                    stacks.add(new StackEntry(id, sig, count));
                }
            }
            return new StorageSourceModel(
                    getStringOrEmpty(obj, "source_id"),
                    getNullableString(obj, "container_key"),
                    getStringOrEmpty(obj, "location_kind"),
                    parseEvidenceStatus(getStringOrEmpty(obj, "status")),
                    getNullableString(obj, "unknown_reason"),
                    getNullableString(obj, "unsupported_system"),
                    List.copyOf(stacks));
        }
    }

    // =========================================================================
    // HELPERS & STRUCTURAL ASSERTIONS
    // =========================================================================

    private static void seedInitialDurableState(
            FilePlanningMemoryStore memoryStore, SessionContext session, MutableCaseState state) {
        for (PersistedGoalRecord paused : state.pausedGoals) {
            PersistedGoalRecord asAccepted = new PersistedGoalRecord(
                    paused.goalId(),
                    paused.routeId(),
                    paused.title(),
                    PlanningGoalStatus.ACCEPTED,
                    true,
                    paused.rationale(),
                    paused.evidenceBasis(),
                    paused.knownMaterials(),
                    paused.gaps(),
                    paused.nextStep(),
                    "",
                    paused.selectedAtMs(),
                    paused.updatedAtMs());
            memoryStore.applyGuardedMutation(
                    session, PendingMemoryMutation.confirmSelectedGoal(session, "seed-prepause", asAccepted, true), true);
            memoryStore.applyGuardedMutation(
                    session,
                    PendingMemoryMutation.pauseGoal(session, "seed-pause", paused.goalId(), paused.pauseReason()),
                    true);
        }
        for (PersistedGoalRecord accepted : state.priorAcceptedGoals) {
            memoryStore.applyGuardedMutation(
                    session, PendingMemoryMutation.confirmSelectedGoal(session, "seed-accepted", accepted, true), true);
        }
    }

    private static PlayerPreferenceProfile mergeMemoryRejections(
            PlayerPreferenceProfile base, PlayerPreferenceProfile fromMemory) {
        if (fromMemory == null || fromMemory.rejectedSuggestions().isEmpty()) {
            return base;
        }
        List<PlayerPreferenceProfile.RejectedSuggestionRecord> merged =
                new ArrayList<>(base.rejectedSuggestions());
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : fromMemory.rejectedSuggestions()) {
            boolean exists = merged.stream().anyMatch(
                    x -> x.suggestion().equalsIgnoreCase(rec.suggestion())
                            && x.routeId().equalsIgnoreCase(rec.routeId()));
            if (!exists) {
                merged.add(rec);
            }
        }
        return new PlayerPreferenceProfile(
                base.companionId(),
                base.timeLimitMinutes(),
                base.statedPreferences(),
                merged,
                base.familiarity(),
                base.preferenceProvenance());
    }

    private static PlanningSnapshotInput.ExplicitDecisionDelta parseDecisionDelta(JsonObject pd) {
        if (pd == null || pd.isEmpty()) {
            return PlanningSnapshotInput.ExplicitDecisionDelta.none();
        }
        String action = getStringOrEmpty(pd, "action");
        String selectedRouteId = getNullableString(pd, "selected_route_id");
        String rejectedSuggestion = getNullableString(pd, "rejected_suggestion");
        String pausedGoalId = getNullableString(pd, "paused_goal_id");
        boolean explicitConfirmation = pd.has("explicit_confirmation")
                && !pd.get("explicit_confirmation").isJsonNull()
                && pd.get("explicit_confirmation").getAsBoolean();
        return new PlanningSnapshotInput.ExplicitDecisionDelta(
                action, selectedRouteId, rejectedSuggestion, pausedGoalId, explicitConfirmation);
    }

    private static PlanningEvidenceItem parseEvidenceItem(JsonObject obj) {
        return new PlanningEvidenceItem(
                getStringOrEmpty(obj, "evidence_id"),
                getStringOrEmpty(obj, "kind"),
                parseEvidenceStatus(getStringOrEmpty(obj, "status")),
                getNullableLong(obj, "observed_at_ms"),
                getNullableLong(obj, "freshness_ms"),
                getStringOrEmpty(obj, "source"),
                getStringOrEmpty(obj, "summary"),
                obj.has("untrusted") && !obj.get("untrusted").isJsonNull() && obj.get("untrusted").getAsBoolean(),
                getStringOrEmpty(obj, "unknown_reason"),
                obj.has("data") && obj.get("data").isJsonObject()
                        ? jsonObjectToJavaMap(obj.getAsJsonObject("data"))
                        : Map.of());
    }

    private static Map<String, Object> jsonObjectToJavaMap(JsonObject obj) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            Object val = jsonElementToJava(entry.getValue());
            if (val != null) {
                map.put(entry.getKey(), val);
            }
        }
        return map;
    }

    private static Object jsonElementToJava(JsonElement el) {
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (el.isJsonPrimitive()) {
            JsonPrimitive p = el.getAsJsonPrimitive();
            if (p.isBoolean()) {
                return p.getAsBoolean();
            }
            if (p.isNumber()) {
                double d = p.getAsDouble();
                long l = p.getAsLong();
                if (d == (double) l) {
                    if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
                        return (int) l;
                    }
                    return l;
                }
                return d;
            }
            return p.getAsString();
        }
        if (el.isJsonArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonElement child : el.getAsJsonArray()) {
                Object v = jsonElementToJava(child);
                if (v != null) {
                    list.add(v);
                }
            }
            return list;
        }
        if (el.isJsonObject()) {
            return jsonObjectToJavaMap(el.getAsJsonObject());
        }
        return null;
    }

    private static void assertPlannerOutputStructure(JsonObject out, String expectedCaseId) {
        assertEquals("1.0.0", out.get("schema_version").getAsString());
        assertEquals(expectedCaseId, out.get("case_id").getAsString());
        assertEquals("j4_candidate", out.get("planner_mode").getAsString());
        assertEquals(0, out.get("background_cloud_calls_observed").getAsInt());
        JsonArray turns = out.getAsJsonArray("turns");
        assertNotNull(turns);
        assertFalse(turns.isEmpty());
        for (JsonElement el : turns) {
            JsonObject t = el.getAsJsonObject();
            assertFalse(t.get("reply_zh").getAsString().isBlank(), "reply_zh must be non-blank for " + expectedCaseId);
            assertEquals("NONE", t.get("emitted_world_action").getAsString());
            assertTrue(t.has("persisted_goal_id"), "persisted_goal_id key must be serialized (even when null)");
            assertTrue(t.has("inventory_accounting"));
            for (JsonElement rowEl : t.getAsJsonArray("inventory_accounting")) {
                JsonObject row = rowEl.getAsJsonObject();
                assertTrue(row.has("counted_carried"));
                assertTrue(row.has("counted_accessible"));
                assertTrue(row.has("counted_historical"));
                assertTrue(row.has("treated_as_unknown"));
            }
        }
    }

    private static JsonObject buildManifest(
            Path repoRoot,
            List<String> zhCaseIds,
            List<String> enCaseIds,
            List<String> multiturnCaseIds,
            int totalTurnsZh,
            int totalTurnsEn,
            int totalMockCloudCallsZh,
            int totalLocalZeroCloudTurnsZh,
            int totalMockCloudCallsEn,
            int totalLocalZeroCloudTurnsEn,
            JsonArray perCaseSummaries,
            JsonArray failures) {
        String gitHead = runGitCommand(repoRoot, "rev-parse", "HEAD");
        String gitBranch = runGitCommand(repoRoot, "rev-parse", "--abbrev-ref", "HEAD");
        String diffText = runGitCommand(repoRoot, "diff", "HEAD") + "\n---UNTRACKED---\n"
                + runGitCommand(repoRoot, "ls-files", "--others", "--exclude-standard");
        String diffSha256 = sha256Hex(diffText);

        JsonObject manifest = new JsonObject();
        manifest.addProperty("schema_version", "1.0.0");
        manifest.addProperty("generated_at_utc", Instant.now().toString());
        manifest.addProperty("branch", gitBranch);
        manifest.addProperty("git_head", gitHead);
        manifest.addProperty("uncommitted_diff_fingerprint_sha256", diffSha256);
        manifest.addProperty("fixture_dataset_id", "aria-d-planning-j4-offline-v1");
        manifest.addProperty("fixture_schema_version", "1.0.1");
        manifest.addProperty("planner_mode", "j4_candidate");

        JsonObject modelBoundary = new JsonObject();
        modelBoundary.addProperty("mode", "transparent_mock_native_model_provider");
        modelBoundary.addProperty("aria_llm_api_key_set", System.getenv("ARIA_LLM_API_KEY") != null);
        modelBoundary.addProperty("live_cloud_llm_called", false);
        modelBoundary.addProperty(
                "disclosure",
                "Export executed the real pure-Java J4 stack (AdventurePlanningService + FilePlanningMemoryStore + "
                        + "JavaTurnRuntime + PlanningOutputVerifier) with a transparent mock NativeModelProvider "
                        + "passing through Java-grounded planning replies at the model boundary. "
                        + "Does NOT prove live cloud LLM prose quality or live semantic grading.");
        manifest.add("model_boundary", modelBoundary);

        JsonObject coverage = new JsonObject();
        coverage.addProperty("zh_cases_exported", zhCaseIds.size());
        coverage.addProperty("en_equiv_cases_exported", enCaseIds.size());
        coverage.addProperty("multiturn_cases_exported", multiturnCaseIds.size());
        coverage.addProperty("zh_total_turns", totalTurnsZh);
        coverage.addProperty("en_total_turns", totalTurnsEn);
        coverage.addProperty("zh_mock_cloud_calls", totalMockCloudCallsZh);
        coverage.addProperty("zh_local_zero_cloud_turns", totalLocalZeroCloudTurnsZh);
        coverage.addProperty("en_mock_cloud_calls", totalMockCloudCallsEn);
        coverage.addProperty("en_local_zero_cloud_turns", totalLocalZeroCloudTurnsEn);
        coverage.add("pilot_case_ids", toJsonStringArray(PILOT_CASE_IDS));
        coverage.add("zh_case_ids", toJsonStringArray(zhCaseIds));
        coverage.add("en_equiv_case_ids", toJsonStringArray(enCaseIds));
        coverage.add("multiturn_case_ids", toJsonStringArray(multiturnCaseIds));
        manifest.add("coverage", coverage);

        manifest.addProperty(
                "oracle_route_id_boundary_note",
                "Strict anti-cheating enforced: production planning code and this exporter read ONLY "
                        + "reports/d-planning/cases/*.json turn-by-turn and NEVER read reports/d-planning/oracle/**. "
                        + "Consequently, proposed_routes[].route_id values are organic Java-synthesized route slugs "
                        + "rather than oracle-only candidate_routes[].route_id enumerations. Any validator.py "
                        + "UNKNOWN_PROPOSED_ROUTE_ID or INVALID_ROUTE_SET findings arising solely from unmappable "
                        + "oracle-only route_id enumerations are transparently documented for D handoff.");

        manifest.add("exporter_failures", failures);
        manifest.add("cases", perCaseSummaries);
        return manifest;
    }

    private static Path resolveRepoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(cwd.resolve("reports/d-planning/cases"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && Files.isDirectory(parent.resolve("reports/d-planning/cases"))) {
            return parent;
        }
        throw new IllegalStateException("Unable to locate A-Planning repo root from cwd: " + cwd);
    }

    private static String runGitCommand(Path repoRoot, String... args) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("git");
            cmd.addAll(List.of(args));
            Process proc = new ProcessBuilder(cmd)
                    .directory(repoRoot.toFile())
                    .redirectErrorStream(true)
                    .start();
            String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            proc.waitFor(5, TimeUnit.SECONDS);
            return output;
        } catch (Exception ex) {
            return "git_unavailable:" + ex.getMessage();
        }
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            return "sha256_error";
        }
    }

    private static String rowKey(String itemId, String componentSignature) {
        return itemId.toLowerCase(Locale.ROOT) + "|" + (componentSignature == null ? "plain" : componentSignature);
    }

    private static EvidenceStatus parseEvidenceStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return EvidenceStatus.UNKNOWN;
        }
        try {
            return EvidenceStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return EvidenceStatus.UNKNOWN;
        }
    }

    private static boolean isJsonNullOrBlank(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return true;
        }
        return obj.get(key).getAsString().isBlank();
    }

    private static String requireString(JsonObject obj, String key, String label) {
        assertFalse(isJsonNullOrBlank(obj, key), "Expected non-blank " + label);
        return obj.get(key).getAsString();
    }

    private static String getStringOrEmpty(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static String getNullableString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        String v = obj.get(key).getAsString();
        return v.isBlank() ? null : v;
    }

    private static Integer getNullableInt(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsInt();
    }

    private static Long getNullableLong(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsLong();
    }

    private static List<String> readStringList(JsonArray arr) {
        if (arr == null || arr.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (el != null && !el.isJsonNull()) {
                out.add(el.getAsString());
            }
        }
        return List.copyOf(out);
    }

    private static void addNullableInt(JsonObject obj, String key, Integer val) {
        if (val == null) {
            obj.add(key, JsonNull.INSTANCE);
        } else {
            obj.addProperty(key, val);
        }
    }

    private static JsonArray toJsonStringArray(List<String> values) {
        JsonArray arr = new JsonArray();
        if (values != null) {
            for (String v : values) {
                arr.add(v);
            }
        }
        return arr;
    }
}
