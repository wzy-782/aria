package com.aria.companion.memory;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningMemoryPort.HomeCoordinate;
import com.aria.companion.protocol.PlanningMemoryPort.MemoryMutationOutcome;
import com.aria.companion.protocol.PlanningMemoryPort.SavePlayerPlanningSnapshot;
import com.aria.companion.protocol.PlanningMemoryPort.SelectionResolution;
import com.aria.companion.protocol.PlanningMemoryPort.SelectionStatus;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FilePlanningMemoryStoreTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.ofEpochMilli(1_765_800_000_000L), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    private static SessionContext session(String sessionId, String saveId, String playerUuid) {
        return new SessionContext(sessionId, saveId, playerUuid);
    }

    private static PlannedRouteCandidate route(String routeId, int ordinal, String title) {
        return new PlannedRouteCandidate(
                routeId,
                ordinal,
                title,
                "survival",
                "提升下矿安全与日常续航",
                "低投入低风险",
                List.of("minecraft:shield"),
                List.of("无需烧炼铁矿"),
                List.of("木板 6 个"),
                "先打开工作台合成一面盾牌",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-inv-1"),
                10,
                true,
                "");
    }

    private static PersistedGoalRecord acceptedGoal(String goalId, String routeId, String title) {
        return new PersistedGoalRecord(
                goalId,
                routeId,
                title,
                PlanningGoalStatus.ACCEPTED,
                true,
                "先做防身装备能立即降低地牢和下矿死亡风险",
                List.of("ev-inv-1", "ev-recipe-shield"),
                List.of("minecraft:iron_ingot x1", "minecraft:oak_planks x6"),
                List.of("缺 2 个木板"),
                "在工作台把铁锭和木板合成盾牌并装备到副手",
                "",
                1_765_800_000_100L,
                1_765_800_000_100L);
    }

    @Test
    void persistsGoalsPreferencesPausedStateAndHomeAcrossRestartWhileKeepingProposalsEphemeral() throws Exception {
        SessionContext s1 = session("sess-1", "world-alpha", "player-1111");
        FilePlanningMemoryStore store1 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);

        // 1. Record ephemeral proposals — must NEVER write to disk.
        SessionProposalState proposals = new SessionProposalState(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-propose-1",
                1_765_800_000_010L,
                List.of(
                        route("route-shield", 1, "制作铁盾牌"),
                        route("route-press", 2, "搭建机械动力辊压机"),
                        route("route-farm", 3, "扩建烤马铃薯补给站")));
        MemoryMutationOutcome propOutcome = store1.applyGuardedMutation(
                s1, PendingMemoryMutation.sessionProposalsOnly(s1, "req-propose-1", proposals), true);
        assertTrue(propOutcome.applied());
        assertFalse(propOutcome.durableWritePerformed());
        Path expectedFile = store1.storageFileFor(s1).orElseThrow();
        assertFalse(Files.exists(expectedFile), "Ephemeral proposals must never create a disk file");
        assertTrue(store1.getSessionProposals(s1).isPresent());

        // 2. Confirm first goal, then confirm replacement with second goal so first becomes PAUSED.
        PersistedGoalRecord shieldGoal = acceptedGoal("goal-shield", "route-shield", "制作铁盾牌");
        MemoryMutationOutcome g1Outcome = store1.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-sel-1", shieldGoal, false), true);
        assertTrue(g1Outcome.applied());
        assertTrue(g1Outcome.durableWritePerformed());
        assertEquals("goal-shield", g1Outcome.persistedGoalId());

        // Pause shield goal explicitly with reason, then select a new accepted goal.
        MemoryMutationOutcome pauseOutcome = store1.applyGuardedMutation(
                s1, PendingMemoryMutation.pauseGoal(s1, "req-pause-1", "goal-shield", "先回去整理箱子"), true);
        assertTrue(pauseOutcome.applied());
        assertTrue(pauseOutcome.durableWritePerformed());
        assertEquals("goal-shield", pauseOutcome.persistedGoalId());

        PersistedGoalRecord pressGoal = new PersistedGoalRecord(
                "goal-press",
                "route-press",
                "搭建机械动力辊压机",
                PlanningGoalStatus.ACCEPTED,
                true,
                "已捡到辊压机，可加速铁板制作",
                List.of("ev-inv-press", "ev-recipe-press"),
                List.of("create:mechanical_press x1"),
                List.of("缺少水车与应力传动轴"),
                "先在基地找一处水流放置水车并测试应力",
                "",
                1_765_800_000_200L,
                1_765_800_000_250L);
        MemoryMutationOutcome g2Outcome = store1.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-sel-2", pressGoal, false), true);
        assertTrue(g2Outcome.applied());
        assertTrue(g2Outcome.durableWritePerformed());
        assertEquals("goal-press", g2Outcome.persistedGoalId());

        // 3. Persist explicit player-stated preferences + rejection + home coordinate.
        PlayerPreferenceProfile explicitPrefs = new PlayerPreferenceProfile(
                "ember",
                30,
                List.of("不要大型建厂", "优先探索补给"),
                List.of(),
                List.of(
                        new PlayerPreferenceProfile.FamiliarityEntry("redstone", "familiar", "player_stated"),
                        new PlayerPreferenceProfile.FamiliarityEntry("create", "unfamiliar", "player_stated")),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        PendingMemoryMutation prefMutation = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-pref-1",
                false,
                null,
                PlanningGoalAction.NONE,
                null,
                false,
                "",
                "",
                new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        "搭建大型自动化流水线", "时间不够", "route-megafactory", 1_765_800_000_300L),
                explicitPrefs,
                true);
        MemoryMutationOutcome prefOutcome = store1.applyGuardedMutation(s1, prefMutation, true);
        assertTrue(prefOutcome.applied());
        assertTrue(prefOutcome.durableWritePerformed());

        HomeCoordinate home = new HomeCoordinate("minecraft:overworld", 128, 72, -256);
        store1.setHome(s1, home);

        // Verify disk JSON schema_version = 1 and ZERO ephemeral proposal or transcript leakage.
        String rawJson = Files.readString(expectedFile, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
        assertEquals(1, root.get("schema_version").getAsInt());
        assertFalse(rawJson.contains("displayed_routes"));
        assertFalse(rawJson.contains("session_proposals"));
        assertFalse(rawJson.contains("chat_history"));
        assertFalse(rawJson.contains("req-propose-1"));

        // 4. Simulate full restart: brand-new FilePlanningMemoryStore over same dir + new sessionId.
        FilePlanningMemoryStore restartedStore = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s2 = session("sess-after-restart", "world-alpha", "player-1111");
        SavePlayerPlanningSnapshot snap = restartedStore.loadSnapshot(s2);

        assertFalse(snap.recoveredFromCorruption());
        assertEquals("", snap.loadWarning());
        assertEquals("world-alpha", snap.saveId());
        assertEquals("player-1111", snap.playerUuid());

        // Ephemeral proposals MUST start empty after restart.
        assertNull(snap.activeSessionProposals());
        assertTrue(restartedStore.getSessionProposals(s2).isEmpty());
        assertEquals(
                SelectionStatus.NO_ACTIVE_PROPOSALS,
                restartedStore.resolvePlayerSelection(s2, "第二个", null).status());

        // Durable accepted goal & paused goal restored with full fidelity.
        assertEquals(1, snap.activeAcceptedGoals().size());
        PersistedGoalRecord restoredAccepted = snap.activeAcceptedGoals().get(0);
        assertEquals("goal-press", restoredAccepted.goalId());
        assertEquals("route-press", restoredAccepted.routeId());
        assertEquals("搭建机械动力辊压机", restoredAccepted.title());
        assertEquals("已捡到辊压机，可加速铁板制作", restoredAccepted.rationale());
        assertEquals(List.of("ev-inv-press", "ev-recipe-press"), restoredAccepted.evidenceBasis());
        assertEquals(List.of("create:mechanical_press x1"), restoredAccepted.knownMaterials());
        assertEquals(List.of("缺少水车与应力传动轴"), restoredAccepted.gaps());
        assertEquals("先在基地找一处水流放置水车并测试应力", restoredAccepted.nextStep());

        assertEquals(1, snap.pausedGoals().size());
        PersistedGoalRecord restoredPaused = snap.pausedGoals().get(0);
        assertEquals("goal-shield", restoredPaused.goalId());
        assertEquals(PlanningGoalStatus.PAUSED, restoredPaused.status());
        assertEquals("先回去整理箱子", restoredPaused.pauseReason());

        // Durable preferences restored with provenance.
        assertEquals("ember", snap.preferences().companionId());
        assertEquals(30, snap.preferences().timeLimitMinutes());
        assertEquals(List.of("不要大型建厂", "优先探索补给"), snap.preferences().statedPreferences());
        assertEquals(1, snap.preferences().rejectedSuggestions().size());
        assertEquals("route-megafactory", snap.preferences().rejectedSuggestions().get(0).routeId());
        assertEquals(2, snap.preferences().familiarity().size());
        assertEquals(PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED, snap.preferences().preferenceProvenance());

        // Durable home coordinate restored.
        assertEquals(home, snap.homeOrNull());
        assertEquals(Optional.of(home), restartedStore.getHome(s2));
    }

    @Test
    void recoversSafelyFromCorruptFilesWithoutCrashingOrAffectingOtherSaves() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext healthy = session("sess-h", "save-healthy", "player-1");
        SessionContext broken = session("sess-b", "save-broken", "player-1");

        // Persist valid goal in healthy save first.
        MemoryMutationOutcome ok = store.applyGuardedMutation(
                healthy,
                PendingMemoryMutation.confirmSelectedGoal(
                        healthy, "req-h1", acceptedGoal("g-healthy", "r-healthy", "健康存档目标"), false),
                true);
        assertTrue(ok.applied());

        Path brokenFile = store.storageFileFor(broken).orElseThrow();
        List<String> corruptPayloads = List.of(
                "{\"schema_version\": 1, \"persisted_goals\": [", // truncated JSON
                "not-json-garbage!!!",                            // garbage
                "[\"array-instead-of-object\"]",                    // wrong root type
                "{\"schema_version\": 99, \"persisted_goals\": []}",// unknown future schema
                "{\"schema_version\": 1, \"save_id\": \"other-save\", \"player_uuid\": \"player-1\"}", // scope mismatch
                "",                                                 // empty 0-byte file
                "{\"schema_version\": 1, \"persisted_goals\": [{\"goal_id\":\"g1\",\"status\":\"bogus\",\"selected_by_player\":true}]}"
        );

        int quarantinedCountBefore = countCorruptFiles(tempDir);
        for (String payload : corruptPayloads) {
            Files.writeString(brokenFile, payload, StandardCharsets.UTF_8);

            SavePlayerPlanningSnapshot recovered = store.loadSnapshot(broken);
            assertTrue(recovered.recoveredFromCorruption(), "Should recover from payload: " + payload);
            assertFalse(recovered.loadWarning().isBlank(), "Warning must be non-empty for payload: " + payload);
            assertTrue(recovered.persistedGoals().isEmpty());
            assertNull(recovered.homeOrNull());
            assertFalse(Files.exists(brokenFile), "Corrupt original file should have been quarantined");

            // Second load after quarantine must be clean.
            SavePlayerPlanningSnapshot cleanAgain = store.loadSnapshot(broken);
            assertFalse(cleanAgain.recoveredFromCorruption());
            assertEquals("", cleanAgain.loadWarning());
        }

        int quarantinedCountAfter = countCorruptFiles(tempDir);
        assertEquals(quarantinedCountBefore + corruptPayloads.size(), quarantinedCountAfter);

        // Healthy save must remain 100% intact.
        SavePlayerPlanningSnapshot healthySnap = store.loadSnapshot(healthy);
        assertFalse(healthySnap.recoveredFromCorruption());
        assertEquals(1, healthySnap.activeAcceptedGoals().size());
        assertEquals("g-healthy", healthySnap.activeAcceptedGoals().get(0).goalId());

        // Writing a new valid goal to the previously corrupted save succeeds cleanly.
        MemoryMutationOutcome postRecover = store.applyGuardedMutation(
                broken,
                PendingMemoryMutation.confirmSelectedGoal(
                        broken, "req-b-new", acceptedGoal("g-new", "r-new", "恢复后的新目标"), false),
                true);
        assertTrue(postRecover.applied());
        assertTrue(postRecover.durableWritePerformed());
        assertEquals(1, store.loadSnapshot(broken).activeAcceptedGoals().size());
    }

    @Test
    void enforcesStrictSaveAndPlayerIsolationAndRejectsBlankScopeFailClosed() {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);

        SessionContext saveAPlayer1 = session("s-1", "save-A", "uuid-player-1");
        SessionContext saveBPlayer1 = session("s-1", "save-B", "uuid-player-1");
        SessionContext saveAPlayer2 = session("s-1", "save-A", "uuid-player-2");

        // Distinct files for Save A vs Save B and Player 1 vs Player 2.
        Path fileA1 = store.storageFileFor(saveAPlayer1).orElseThrow();
        Path fileB1 = store.storageFileFor(saveBPlayer1).orElseThrow();
        Path fileA2 = store.storageFileFor(saveAPlayer2).orElseThrow();
        assertNotEquals(fileA1, fileB1);
        assertNotEquals(fileA1, fileA2);
        assertNotEquals(fileB1, fileA2);

        // Special characters / path traversal attempts stay strictly inside storageRootDir and never collide.
        Path weird1 = store.storageFileFor("../save/a", "p/1").orElseThrow();
        Path weird2 = store.storageFileFor("../save?a", "p/1").orElseThrow();
        assertTrue(weird1.startsWith(tempDir.toAbsolutePath().normalize()));
        assertTrue(weird2.startsWith(tempDir.toAbsolutePath().normalize()));
        assertNotEquals(weird1, weird2);

        // Write distinct goals, homes, and ephemeral proposals into Save A / Player 1.
        store.recordSessionProposals(
                saveAPlayer1,
                new SessionProposalState(
                        saveAPlayer1.sessionId(),
                        saveAPlayer1.saveId(),
                        saveAPlayer1.playerUuid(),
                        "req-a1",
                        100L,
                        List.of(route("route-a1", 1, "Save A 路线"))));
        assertTrue(store.applyGuardedMutation(
                        saveAPlayer1,
                        PendingMemoryMutation.confirmSelectedGoal(
                                saveAPlayer1, "req-ga1", acceptedGoal("goal-a1", "route-a1", "Save A 目标"), false),
                        true)
                .applied());
        store.setHome(saveAPlayer1, new HomeCoordinate("minecraft:overworld", 10, 64, 10));

        // Write distinct goal into Save B / Player 1.
        assertTrue(store.applyGuardedMutation(
                        saveBPlayer1,
                        PendingMemoryMutation.confirmSelectedGoal(
                                saveBPlayer1, "req-gb1", acceptedGoal("goal-b1", "route-b1", "Save B 目标"), false),
                        true)
                .applied());
        store.setHome(saveBPlayer1, new HomeCoordinate("minecraft:the_nether", -50, 40, 80));

        // Same player switching Save A <-> Save B sees strictly isolated goals, homes, and proposals.
        SavePlayerPlanningSnapshot snapA1 = store.loadSnapshot(saveAPlayer1);
        SavePlayerPlanningSnapshot snapB1 = store.loadSnapshot(saveBPlayer1);
        assertEquals(List.of("goal-a1"), snapA1.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals(List.of("goal-b1"), snapB1.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals("minecraft:overworld", snapA1.homeOrNull().dimension());
        assertEquals("minecraft:the_nether", snapB1.homeOrNull().dimension());
        assertNotNull(snapA1.activeSessionProposals());
        assertNull(snapB1.activeSessionProposals());
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(saveBPlayer1, "第一个", null).status());

        // Same save, Player 2 sees ZERO data from Player 1.
        SavePlayerPlanningSnapshot snapA2 = store.loadSnapshot(saveAPlayer2);
        assertTrue(snapA2.persistedGoals().isEmpty());
        assertNull(snapA2.homeOrNull());
        assertNull(snapA2.activeSessionProposals());
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(saveAPlayer2, "第一个", null).status());

        // Blank saveId or blank playerUuid rejected fail-closed.
        assertThrows(IllegalArgumentException.class, () -> store.storageFileFor("", "uuid-1"));
        assertThrows(IllegalArgumentException.class, () -> store.storageFileFor("   ", "uuid-1"));
        assertThrows(IllegalArgumentException.class, () -> store.storageFileFor("save-A", ""));
        assertThrows(IllegalArgumentException.class, () -> store.storageFileFor("save-A", null));

        SessionContext blankSave = session("s-x", "  ", "uuid-1");
        SessionContext blankPlayer = session("s-x", "save-A", "");
        assertFalse(store.loadSnapshot(blankSave).loadWarning().isBlank());
        assertTrue(store.loadSnapshot(blankPlayer).persistedGoals().isEmpty());
        store.setHome(blankSave, new HomeCoordinate("minecraft:overworld", 1, 2, 3));
        assertTrue(store.getHome(blankSave).isEmpty());
        assertFalse(store.applyGuardedMutation(
                        blankSave,
                        PendingMemoryMutation.confirmSelectedGoal(
                                blankSave, "req-bad", acceptedGoal("g-bad", "r-bad", "bad"), false),
                        true)
                .applied());
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(blankPlayer, "1", null).status());
    }

    @Test
    void bindsOrdinalsStrictlyToDisplayedOrderAndHandlesOutOfRangeNoProposalsAndAmbiguousReplies() {
        FilePlanningMemoryStore store = FilePlanningMemoryStore.inMemory(FIXED_CLOCK);
        SessionContext s1 = session("sess-ord", "save-ord", "player-ord");

        // No active proposals -> NO_ACTIVE_PROPOSALS.
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(s1, "第二个", null).status());
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(s1, "option 1", "route-a").status());

        PlannedRouteCandidate routeA = route("route-shield", 1, "制作铁盾牌");
        PlannedRouteCandidate routeB = route("route-press", 2, "搭建机械动力辊压机");
        PlannedRouteCandidate routeC = route("route-farm", 3, "扩建烤马铃薯补给站");

        // Displayed order [A, B, C] -> "第二个" MUST select B.
        store.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-1", 10L, List.of(routeA, routeB, routeC)));

        for (String expr : List.of("第一个", "选一", "第1个", "1", "first", "option 1", "1st", "方案1")) {
            SelectionResolution res = store.resolvePlayerSelection(s1, expr, null);
            assertTrue(res.isMatched(), "Expected match for: " + expr + " got " + res);
            assertEquals("route-shield", res.matchedRoute().routeId(), "Wrong route for: " + expr);
            assertEquals(1, res.requestedOrdinal());
        }
        for (String expr : List.of("第二个", "选二", "第2个", "2", "second", "option 2", "2nd", "我选第二个", "我还是选第二个吧")) {
            SelectionResolution res = store.resolvePlayerSelection(s1, expr, null);
            assertTrue(res.isMatched(), "Expected match for: " + expr + " got " + res);
            assertEquals("route-press", res.matchedRoute().routeId(), "Wrong route for: " + expr);
            assertEquals(2, res.requestedOrdinal());
        }
        for (String expr : List.of("第三个", "选三", "第3个", "3", "third", "option 3", "3rd", "选3吧")) {
            SelectionResolution res = store.resolvePlayerSelection(s1, expr, null);
            assertTrue(res.isMatched(), "Expected match for: " + expr + " got " + res);
            assertEquals("route-farm", res.matchedRoute().routeId(), "Wrong route for: " + expr);
            assertEquals(3, res.requestedOrdinal());
        }

        // Exact explicit routeId and unambiguous title match.
        SelectionResolution explicitMatch = store.resolvePlayerSelection(s1, "", "route-farm");
        assertTrue(explicitMatch.isMatched());
        assertEquals("route-farm", explicitMatch.matchedRoute().routeId());
        assertEquals(3, explicitMatch.requestedOrdinal());

        SelectionResolution titleMatch = store.resolvePlayerSelection(s1, "我就做烤马铃薯补给站", null);
        assertTrue(titleMatch.isMatched());
        assertEquals("route-farm", titleMatch.matchedRoute().routeId());

        // Ambiguous / hesitant / negated / inquiry / multi-option replies MUST NEVER match.
        for (String ambiguous : List.of(
                "再看看",
                "都行",
                "不确定",
                "算准再决定",
                "第一个还是第二个",
                "1还是2",
                "option 1 or option 2",
                "第一个和第二个",
                "不要第二个",
                "第二个是什么？",
                "选第二个好吗？",
                "选一个",
                "pick one",
                "wait a second",
                "我只有30分钟",
                "我有2个铁锭",
                "not sure",
                "maybe later")) {
            SelectionResolution res = store.resolvePlayerSelection(s1, ambiguous, null);
            assertEquals(SelectionStatus.AMBIGUOUS, res.status(), "Expected AMBIGUOUS for: " + ambiguous + " got " + res);
            assertFalse(res.isMatched());
        }

        // Conflicting explicitRouteId vs ordinal -> AMBIGUOUS.
        SelectionResolution conflict = store.resolvePlayerSelection(s1, "选第二个", "route-shield");
        assertEquals(SelectionStatus.AMBIGUOUS, conflict.status());

        // Change displayed order to [C, A] (only 2 routes!):
        // Now "第二个" MUST select A (NOT B!), and "第三个" MUST be OUT_OF_RANGE!
        store.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-2", 20L, List.of(routeC, routeA)));

        SelectionResolution reorderedSecond = store.resolvePlayerSelection(s1, "第二个", null);
        assertTrue(reorderedSecond.isMatched());
        assertEquals("route-shield", reorderedSecond.matchedRoute().routeId());
        assertEquals(2, reorderedSecond.requestedOrdinal());

        SelectionResolution outOfRange3 = store.resolvePlayerSelection(s1, "第三个", null);
        assertEquals(SelectionStatus.OUT_OF_RANGE, outOfRange3.status());
        assertEquals(3, outOfRange3.requestedOrdinal());
        assertFalse(outOfRange3.isMatched());

        SelectionResolution outOfRangeEn = store.resolvePlayerSelection(s1, "option 3", null);
        assertEquals(SelectionStatus.OUT_OF_RANGE, outOfRangeEn.status());
        assertEquals(3, outOfRangeEn.requestedOrdinal());

        // Ending session drops ephemeral proposals while preserving disk goals.
        store.applyGuardedMutation(
                s1,
                PendingMemoryMutation.confirmSelectedGoal(s1, "req-save", acceptedGoal("g1", "route-shield", "制作铁盾牌"), false),
                true);
        store.onSessionEnded(s1);
        assertTrue(store.getSessionProposals(s1).isEmpty());
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(s1, "第二个", null).status());
        assertEquals(1, store.loadSnapshot(s1).activeAcceptedGoals().size());
    }

    @Test
    void writeGuardRejectsStaleCancelledTimedOutSwitchUnconfirmedAndUnconfirmedOverwriteWithZeroDiskWrites()
            throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s1 = session("sess-1", "save-guard", "player-guard");
        Path file = store.storageFileFor(s1).orElseThrow();
        PersistedGoalRecord goal1 = acceptedGoal("goal-1", "route-1", "初始目标");
        PersistedGoalRecord goal2 = acceptedGoal("goal-2", "route-2", "替换目标");

        // 1. Interrupted / cancelled / timed-out / stale turn (turnStillCurrentAndUninterrupted == false).
        MemoryMutationOutcome cancelled = store.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-cancel", goal1, false), false);
        assertFalse(cancelled.applied());
        assertFalse(cancelled.durableWritePerformed());
        assertEquals(PlanPersistenceGuard.REASON_TURN_INTERRUPTED, cancelled.rejectionReason());
        assertFalse(Files.exists(file));

        // 2. Save switch / session switch / player switch mismatch.
        SessionContext switchedSave = session("sess-1", "save-OTHER", "player-guard");
        MemoryMutationOutcome saveSwitch = store.applyGuardedMutation(
                switchedSave, PendingMemoryMutation.confirmSelectedGoal(s1, "req-sw", goal1, false), true);
        assertFalse(saveSwitch.applied());
        assertEquals(PlanPersistenceGuard.REASON_SESSION_MISMATCH, saveSwitch.rejectionReason());

        SessionContext switchedSession = session("sess-2", "save-guard", "player-guard");
        MemoryMutationOutcome sessSwitch = store.applyGuardedMutation(
                switchedSession, PendingMemoryMutation.confirmSelectedGoal(s1, "req-ss", goal1, false), true);
        assertFalse(sessSwitch.applied());
        assertEquals(PlanPersistenceGuard.REASON_SESSION_MISMATCH, sessSwitch.rejectionReason());

        // 3. Model self-claimed consent (explicitPlayerConfirmed == false) for goal & preference.
        PendingMemoryMutation unconfirmedGoal = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-model-claim",
                false,
                null,
                PlanningGoalAction.PERSIST_SELECTED,
                goal1,
                false,
                "",
                "",
                null,
                null,
                false);
        MemoryMutationOutcome unconfirmedGoalRes = store.applyGuardedMutation(s1, unconfirmedGoal, true);
        assertFalse(unconfirmedGoalRes.applied());
        assertEquals(PlanPersistenceGuard.REASON_EXPLICIT_CONFIRMATION_REQUIRED, unconfirmedGoalRes.rejectionReason());

        // Goal with selectedByPlayer == false even when explicitPlayerConfirmed == true.
        PersistedGoalRecord notSelected = new PersistedGoalRecord(
                "goal-unselected",
                "route-1",
                "未确认目标",
                PlanningGoalStatus.ACCEPTED,
                false,
                "model guess",
                List.of(),
                List.of(),
                List.of(),
                "",
                "",
                100L,
                100L);
        MemoryMutationOutcome notSelectedRes = store.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-nsel", notSelected, false), true);
        assertFalse(notSelectedRes.applied());
        assertEquals(PlanPersistenceGuard.REASON_GOAL_NOT_PLAYER_SELECTED, notSelectedRes.rejectionReason());

        // Inferred preference (PROVENANCE_NONE_STATED) or unknown-source familiarity rejected.
        PlayerPreferenceProfile noneStatedPrefs = PlayerPreferenceProfile.empty("aria");
        PendingMemoryMutation noneStatedMut = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-inferred",
                false,
                null,
                PlanningGoalAction.NONE,
                null,
                false,
                "",
                "",
                null,
                noneStatedPrefs,
                true);
        MemoryMutationOutcome noneStatedRes = store.applyGuardedMutation(s1, noneStatedMut, true);
        assertFalse(noneStatedRes.applied());
        assertEquals(PlanPersistenceGuard.REASON_PREFERENCE_PROVENANCE_REQUIRED, noneStatedRes.rejectionReason());

        PlayerPreferenceProfile inferredFam = new PlayerPreferenceProfile(
                "aria",
                null,
                List.of("喜欢探索"),
                List.of(),
                List.of(new PlayerPreferenceProfile.FamiliarityEntry("mekanism", "familiar", "inferred")),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        PendingMemoryMutation inferredFamMut = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-inferred-fam",
                false,
                null,
                PlanningGoalAction.NONE,
                null,
                false,
                "",
                "",
                null,
                inferredFam,
                true);
        MemoryMutationOutcome inferredFamRes = store.applyGuardedMutation(s1, inferredFamMut, true);
        assertFalse(inferredFamRes.applied());
        assertEquals(PlanPersistenceGuard.REASON_INFERRED_FAMILIARITY_REJECTED, inferredFamRes.rejectionReason());

        // Confirm zero files written so far.
        assertFalse(Files.exists(file), "All rejected mutations must perform zero disk writes");

        // 4. Legitimately persist goal1, then verify unconfirmed overwrite by goal2 is rejected with zero disk change!
        MemoryMutationOutcome g1Ok = store.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-ok-1", goal1, false), true);
        assertTrue(g1Ok.applied());
        assertTrue(g1Ok.durableWritePerformed());
        String diskContentBefore = Files.readString(file, StandardCharsets.UTF_8);

        MemoryMutationOutcome silentOverwrite = store.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-overwrite-no", goal2, false), true);
        assertFalse(silentOverwrite.applied());
        assertFalse(silentOverwrite.durableWritePerformed());
        assertEquals(PlanPersistenceGuard.REASON_ACTIVE_GOAL_REPLACE_UNCONFIRMED, silentOverwrite.rejectionReason());
        assertEquals(diskContentBefore, Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(List.of("goal-1"), store.loadSnapshot(s1).activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());

        // 5. Rejecting a suggestion preserves active goal1 untouched and records rejection + next proposals.
        SessionProposalState altProposals = new SessionProposalState(
                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-rej", 500L, List.of(route("route-alt", 1, "备选路线")));
        MemoryMutationOutcome rejRes = store.applyGuardedMutation(
                s1,
                PendingMemoryMutation.recordRejectionAndProposals(
                        s1,
                        "req-rej",
                        new PlayerPreferenceProfile.RejectedSuggestionRecord("建大型工厂", "不想建厂", "route-factory", 500L),
                        altProposals),
                true);
        assertTrue(rejRes.applied());
        assertTrue(rejRes.durableWritePerformed());
        SavePlayerPlanningSnapshot afterReject = store.loadSnapshot(s1);
        assertEquals(List.of("goal-1"), afterReject.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals(1, afterReject.preferences().rejectedSuggestions().size());
        assertNotNull(afterReject.activeSessionProposals());
        assertEquals("route-alt", afterReject.activeSessionProposals().displayedRoutes().get(0).routeId());

        // 6. Explicitly confirmed replacement (replaceActiveGoalConfirmed == true) transitions goal1 -> PAUSED and persists goal2.
        MemoryMutationOutcome confirmedReplace = store.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-overwrite-yes", goal2, true), true);
        assertTrue(confirmedReplace.applied());
        assertTrue(confirmedReplace.durableWritePerformed());
        assertEquals("goal-2", confirmedReplace.persistedGoalId());

        SavePlayerPlanningSnapshot afterReplace = store.loadSnapshot(s1);
        assertEquals(List.of("goal-2"), afterReplace.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals(1, afterReplace.pausedGoals().size());
        assertEquals("goal-1", afterReplace.pausedGoals().get(0).goalId());
        assertTrue(afterReplace.pausedGoals().get(0).pauseReason().contains("goal-2"));
    }

    @Test
    void pauseWithBlankGoalIdPausesSingleActiveGoalAndRejectsWhenNoneExists() {
        FilePlanningMemoryStore store = FilePlanningMemoryStore.inMemory(FIXED_CLOCK);
        SessionContext s1 = session("sess-p", "save-p", "player-p");

        // Pausing when no active goal exists fails closed.
        MemoryMutationOutcome noneToPause = store.applyGuardedMutation(
                s1, PendingMemoryMutation.pauseGoal(s1, "req-p0", "", "先歇会儿"), true);
        assertFalse(noneToPause.applied());
        assertEquals(PlanPersistenceGuard.REASON_NO_ACTIVE_GOAL_TO_PAUSE, noneToPause.rejectionReason());

        // Persist one accepted goal, then pause with blank goalIdToPause.
        assertTrue(store.applyGuardedMutation(
                        s1,
                        PendingMemoryMutation.confirmSelectedGoal(
                                s1, "req-g", acceptedGoal("goal-solo", "route-solo", "单目标"), false),
                        true)
                .applied());

        MemoryMutationOutcome paused = store.applyGuardedMutation(
                s1, PendingMemoryMutation.pauseGoal(s1, "req-p1", "", "先去挖煤"), true);
        assertTrue(paused.applied());
        assertTrue(paused.durableWritePerformed());
        assertEquals("goal-solo", paused.persistedGoalId());

        SavePlayerPlanningSnapshot snap = store.loadSnapshot(s1);
        assertTrue(snap.activeAcceptedGoals().isEmpty());
        assertEquals(1, snap.pausedGoals().size());
        assertEquals("先去挖煤", snap.pausedGoals().get(0).pauseReason());
    }

    @Test
    void supportsPausedGoalResumeIncrementalPreferencesHomeClearAndAtomicRejectionRollback() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s1 = session("sess-life", "save-life", "player-life");

        // 1. Accept -> Pause -> Resume same goalId without creating duplicate goal records.
        PersistedGoalRecord g1 = acceptedGoal("goal-resume", "route-resume", "恢复测试目标");
        assertTrue(store.applyGuardedMutation(
                        s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-1", g1, false), true)
                .applied());
        assertTrue(store.applyGuardedMutation(
                        s1, PendingMemoryMutation.pauseGoal(s1, "req-2", "goal-resume", "临时去打怪"), true)
                .applied());
        assertTrue(store.applyGuardedMutation(
                        s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-3", g1, false), true)
                .applied());

        SavePlayerPlanningSnapshot afterResume = store.loadSnapshot(s1);
        assertEquals(1, afterResume.persistedGoals().size(), "Resuming a paused goal must not duplicate records");
        assertEquals(1, afterResume.activeAcceptedGoals().size());
        assertEquals("", afterResume.activeAcceptedGoals().get(0).pauseReason());

        // 2. Rejected composite mutation (valid ephemeral proposals + unconfirmed durable goal) must NOT mutate proposals!
        SessionProposalState existingProps = new SessionProposalState(
                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-p-orig", 10L, List.of(route("route-orig", 1, "原始候选")));
        store.recordSessionProposals(s1, existingProps);

        SessionProposalState badNextProps = new SessionProposalState(
                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-p-bad", 20L, List.of(route("route-bad", 1, "未确认候选")));
        PendingMemoryMutation compositeUnconfirmed = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-comp-bad",
                true,
                badNextProps,
                PlanningGoalAction.PERSIST_SELECTED,
                acceptedGoal("goal-bad", "route-bad", "未确认目标"),
                true,
                "",
                "",
                null,
                null,
                false);
        MemoryMutationOutcome compRes = store.applyGuardedMutation(s1, compositeUnconfirmed, true);
        assertFalse(compRes.applied());
        assertEquals("route-orig", store.getSessionProposals(s1).orElseThrow().displayedRoutes().get(0).routeId());

        // 3. Incremental explicit player-stated preference merging across turns.
        PlayerPreferenceProfile turn1Prefs = new PlayerPreferenceProfile(
                "lyra", 30, List.of("先做补给"), List.of(), List.of(), PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        assertTrue(store.applyGuardedMutation(
                        s1,
                        new PendingMemoryMutation(
                                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-pref-1",
                                false, null, PlanningGoalAction.NONE, null, false, "", "", null, turn1Prefs, true),
                        true)
                .applied());

        PlayerPreferenceProfile turn2Prefs = new PlayerPreferenceProfile(
                "lyra",
                null,
                List.of("不要大型工厂"),
                List.of(),
                List.of(new PlayerPreferenceProfile.FamiliarityEntry("botania", "unfamiliar", "player_stated")),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        assertTrue(store.applyGuardedMutation(
                        s1,
                        new PendingMemoryMutation(
                                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-pref-2",
                                false, null, PlanningGoalAction.NONE, null, false, "", "", null, turn2Prefs, true),
                        true)
                .applied());

        SavePlayerPlanningSnapshot mergedSnap = store.loadSnapshot(s1);
        assertEquals("lyra", mergedSnap.preferences().companionId());
        assertEquals(30, mergedSnap.preferences().timeLimitMinutes());
        assertEquals(List.of("先做补给", "不要大型工厂"), mergedSnap.preferences().statedPreferences());
        assertEquals(1, mergedSnap.preferences().familiarity().size());

        // 4. Home set & clear preserves persisted goals and preferences.
        store.setHome(s1, new HomeCoordinate("minecraft:overworld", 10, 65, -20));
        assertTrue(store.getHome(s1).isPresent());
        store.setHome(s1, null);
        assertTrue(store.getHome(s1).isEmpty());
        assertEquals(1, store.loadSnapshot(s1).activeAcceptedGoals().size());
        assertEquals(30, store.loadSnapshot(s1).preferences().timeLimitMinutes());
    }

    @Test
    void isolatesProposalsAcrossSessionIdsRejectsCrossScopeProposalsAndHandlesAmbiguousTitles() {
        FilePlanningMemoryStore store = FilePlanningMemoryStore.inMemory(FIXED_CLOCK);
        SessionContext sess1 = session("sess-1", "save-same", "player-same");
        SessionContext sess2 = session("sess-2", "save-same", "player-same");
        SessionContext otherSave = session("sess-1", "save-other", "player-same");

        SessionProposalState props1 = new SessionProposalState(
                sess1.sessionId(),
                sess1.saveId(),
                sess1.playerUuid(),
                "req-s1",
                100L,
                List.of(
                        route("route-equip", 1, "升级矿镐装备"),
                        route("route-farm", 2, "升级农场补给")));
        store.recordSessionProposals(sess1, props1);

        // Cross-scope proposal injection is rejected fail-closed.
        store.recordSessionProposals(otherSave, props1);
        assertTrue(store.getSessionProposals(otherSave).isEmpty());

        // New sessionId on same (saveId, playerUuid) does NOT inherit stale ephemeral proposals from sess-1.
        assertTrue(store.getSessionProposals(sess2).isEmpty());
        assertEquals(SelectionStatus.NO_ACTIVE_PROPOSALS, store.resolvePlayerSelection(sess2, "第一个", null).status());

        // Ambiguous partial title matching two routes -> AMBIGUOUS; exact unambiguous title -> MATCHED.
        assertEquals(SelectionStatus.AMBIGUOUS, store.resolvePlayerSelection(sess1, "升级", null).status());
        SelectionResolution exactTitle = store.resolvePlayerSelection(sess1, "升级农场补给", null);
        assertTrue(exactTitle.isMatched());
        assertEquals("route-farm", exactTitle.matchedRoute().routeId());
        assertEquals(2, exactTitle.requestedOrdinal());

        // Full-width digits and trailing period ordinals work cleanly.
        assertEquals("route-farm", store.resolvePlayerSelection(sess1, "第２个", null).matchedRoute().routeId());
        assertEquals("route-farm", store.resolvePlayerSelection(sess1, "2.", null).matchedRoute().routeId());
    }

    @Test
    void atomicWritesAndConcurrentScopeAccessLeaveZeroTempFilesAndPreserveConsistency() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s1 = session("sess-c1", "save-conc", "player-conc");

        // Corrupt file before direct mutation: mutation must quarantine corrupt file and write cleanly.
        Path targetFile = store.storageFileFor(s1).orElseThrow();
        Files.writeString(targetFile, "{truncated-before-write", StandardCharsets.UTF_8);

        MemoryMutationOutcome afterCorruptWrite = store.applyGuardedMutation(
                s1,
                PendingMemoryMutation.confirmSelectedGoal(
                        s1, "req-c0", acceptedGoal("goal-c0", "route-c0", "并发起始目标"), false),
                true);
        assertTrue(afterCorruptWrite.applied());
        assertTrue(afterCorruptWrite.durableWritePerformed());
        assertEquals(1, countCorruptFiles(tempDir));

        // Concurrent readers and confirmed replacements on the same scope must never throw or leave .tmp files.
        List<Thread> workers = new java.util.ArrayList<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        for (int i = 1; i <= 8; i++) {
            final int idx = i;
            Thread t = new Thread(() -> {
                try {
                    store.setHome(s1, new HomeCoordinate("minecraft:overworld", idx * 10, 64, idx * -5));
                    PersistedGoalRecord next = acceptedGoal("goal-c" + idx, "route-c" + idx, "并发目标" + idx);
                    MemoryMutationOutcome res = store.applyGuardedMutation(
                            s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-c" + idx, next, true), true);
                    assertTrue(res.applied());
                    SavePlayerPlanningSnapshot snap = store.loadSnapshot(s1);
                    assertFalse(snap.recoveredFromCorruption());
                    assertEquals(1, snap.activeAcceptedGoals().size());
                } catch (Throwable ex) {
                    failure.compareAndSet(null, ex);
                }
            });
            workers.add(t);
            t.start();
        }
        for (Thread t : workers) {
            t.join(10_000L);
        }
        assertNull(failure.get(), () -> "Unexpected concurrency error: " + failure.get());

        // Reload in fresh store instance and verify valid JSON + zero leftover .tmp files.
        FilePlanningMemoryStore reloaded = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SavePlayerPlanningSnapshot finalSnap = reloaded.loadSnapshot(s1);
        assertFalse(finalSnap.recoveredFromCorruption());
        assertEquals(1, finalSnap.activeAcceptedGoals().size());
        assertNotNull(finalSnap.homeOrNull());
        try (Stream<Path> files = Files.list(tempDir)) {
            long tmpCount = files.filter(p -> p.getFileName().toString().contains(".tmp.")).count();
            assertEquals(0L, tmpCount, "Atomic writes must never leave orphan .tmp files behind");
        }
    }

    @Test
    void cancelledGoalPersistsAsRejectedAndNeverSilentlyReturnsAcrossReload() throws Exception {
        FilePlanningMemoryStore store1 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s1 = session("sess-cancel-1", "save-cancel", "player-cancel");

        // 1. Confirm an active goal and record session proposals.
        PersistedGoalRecord activeGoal = acceptedGoal("goal-shield", "route-shield", "制作铁盾牌");
        assertTrue(store1.applyGuardedMutation(
                        s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-sel", activeGoal, false), true)
                .applied());
        store1.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-prop", 100L,
                        List.of(route("route-shield", 1, "制作铁盾牌"))));

        // 2. Cancelling an unknown goalId fails closed with REASON_CANCEL_TARGET_NOT_FOUND.
        PendingMemoryMutation badCancel = new PendingMemoryMutation(
                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-bad-cancel",
                true, null, PlanningGoalAction.REJECT, null, false,
                "goal-does-not-exist", "cancelled_by_player",
                new PlayerPreferenceProfile.RejectedSuggestionRecord("不存在", "取消", "route-none", 200L),
                null, true);
        MemoryMutationOutcome badRes = store1.applyGuardedMutation(s1, badCancel, true);
        assertFalse(badRes.applied());
        assertEquals(PlanPersistenceGuard.REASON_CANCEL_TARGET_NOT_FOUND, badRes.rejectionReason());
        assertEquals(1, store1.loadSnapshot(s1).activeAcceptedGoals().size());

        // 3. Explicitly cancel active goal -> status transitions to REJECTED on disk and proposals clear.
        PendingMemoryMutation cancelActive = new PendingMemoryMutation(
                s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-cancel-1",
                true, null, PlanningGoalAction.REJECT, null, false,
                "goal-shield", "取消当前目标",
                new PlayerPreferenceProfile.RejectedSuggestionRecord("制作铁盾牌", "取消当前目标", "route-shield", 300L),
                null, true);
        MemoryMutationOutcome cancelRes = store1.applyGuardedMutation(s1, cancelActive, true);
        assertTrue(cancelRes.applied());
        assertTrue(cancelRes.durableWritePerformed());
        assertNull(cancelRes.persistedGoalId());

        SavePlayerPlanningSnapshot afterCancel = store1.loadSnapshot(s1);
        assertTrue(afterCancel.activeAcceptedGoals().isEmpty(), "Cancelled goal must leave activeAcceptedGoals");
        assertTrue(afterCancel.pausedGoals().isEmpty(), "Cancelled goal must not become PAUSED");
        assertNull(afterCancel.activeSessionProposals(), "Cancelling goal clears stale session proposals");
        assertEquals(1, afterCancel.persistedGoals().size());
        assertEquals(PlanningGoalStatus.REJECTED, afterCancel.persistedGoals().get(0).status());

        // 4. Reload in a brand-new FilePlanningMemoryStore -> cancelled goal NEVER silently returns!
        FilePlanningMemoryStore reloadedStore = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s2 = session("sess-cancel-2", "save-cancel", "player-cancel");
        SavePlayerPlanningSnapshot reloaded = reloadedStore.loadSnapshot(s2);
        assertFalse(reloaded.recoveredFromCorruption());
        assertTrue(reloaded.activeAcceptedGoals().isEmpty(), "Cancelled goal must NOT return after reload");
        assertTrue(reloaded.pausedGoals().isEmpty(), "Cancelled goal must NOT appear as paused after reload");
        assertEquals(1, reloaded.persistedGoals().size());
        assertEquals(PlanningGoalStatus.REJECTED, reloaded.persistedGoals().get(0).status());
        assertEquals(1, reloaded.preferences().rejectedSuggestions().size());
        assertEquals("route-shield", reloaded.preferences().rejectedSuggestions().get(0).routeId());

        // 5. Also verify a PAUSED goal can be explicitly cancelled to REJECTED and stays REJECTED across reload.
        PersistedGoalRecord secondGoal = acceptedGoal("goal-press", "route-press", "搭建机械动力辊压机");
        assertTrue(reloadedStore.applyGuardedMutation(
                        s2, PendingMemoryMutation.confirmSelectedGoal(s2, "req-sel-2", secondGoal, false), true)
                .applied());
        assertTrue(reloadedStore.applyGuardedMutation(
                        s2, PendingMemoryMutation.pauseGoal(s2, "req-pause-2", "goal-press", "先暂停"), true)
                .applied());
        assertEquals(1, reloadedStore.loadSnapshot(s2).pausedGoals().size());

        PendingMemoryMutation cancelPaused = new PendingMemoryMutation(
                s2.sessionId(), s2.saveId(), s2.playerUuid(), "req-cancel-paused",
                true, null, PlanningGoalAction.REJECT, null, false,
                "goal-press", "cancel my current goal",
                new PlayerPreferenceProfile.RejectedSuggestionRecord("搭建机械动力辊压机", "cancel my current goal", "route-press", 400L),
                null, true);
        assertTrue(reloadedStore.applyGuardedMutation(s2, cancelPaused, true).applied());

        FilePlanningMemoryStore reloadedAgain = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SavePlayerPlanningSnapshot finalSnap = reloadedAgain.loadSnapshot(session("sess-cancel-3", "save-cancel", "player-cancel"));
        assertTrue(finalSnap.activeAcceptedGoals().isEmpty());
        assertTrue(finalSnap.pausedGoals().isEmpty());
        assertTrue(finalSnap.persistedGoals().stream().allMatch(g -> g.status() == PlanningGoalStatus.REJECTED));
    }

    @Test
    void persistsAndReloadsNovelAiGeneratedRoutesWithFullProvenanceAcrossLifecycleTransitions() throws Exception {
        FilePlanningMemoryStore store1 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s1 = session("sess-ai-1", "world-magic-pack", "player-ai-1");

        PersistedGoalRecord blankTitleGoal = new PersistedGoalRecord(
                "goal-blank-title",
                "ai-blank-title",
                "   ",
                PlanningGoalStatus.ACCEPTED,
                true,
                "missing title",
                List.of("ev-1"),
                List.of(),
                List.of(),
                "next",
                "",
                1_765_800_000_100L,
                1_765_800_000_100L,
                RouteOrigin.AI_LOCAL_GROUNDED,
                "magic",
                List.of(),
                List.of());
        MemoryMutationOutcome blankTitleOutcome = store1.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-blank-title", blankTitleGoal, false), true);
        assertFalse(blankTitleOutcome.applied());
        assertFalse(blankTitleOutcome.durableWritePerformed());
        assertEquals(PlanPersistenceGuard.REASON_BLANK_GOAL_TITLE, blankTitleOutcome.rejectionReason());

        PersistedGoalRecord aiMagicGoal = new PersistedGoalRecord(
                "goal-starlight-altar",
                "ai-starlight-ritual-altar",
                "搭建星辉秘术祭坛",
                PlanningGoalStatus.ACCEPTED,
                true,
                "利用跨模组星辉晶尘与已发现的仪式文档开启早期法术增益",
                List.of("ev-inv-starlight", "ev-mod-lumina"),
                List.of("lumina:starlight_dust x4", "minecraft:polished_deepslate x8"),
                List.of("缺少 1 个共鸣棱镜"),
                "在露天平地摆放基底石并测试星辉共鸣",
                "",
                1_765_800_000_100L,
                1_765_800_000_150L,
                RouteOrigin.AI_COMBINED,
                "magic",
                List.of("ext-doc:lumina-wiki#starlight-altar", "ext-doc:crossmod-tags#c:gems/starlight"),
                List.of("未核实夜晚月相条件", "未核实基地附近是否有露天祭坛空间"));

        // Model-initiated unconfirmed mutation for a novel AI goal MUST still fail closed.
        PendingMemoryMutation unconfirmedAi = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-ai-unconfirmed",
                false,
                null,
                PlanningGoalAction.PERSIST_SELECTED,
                aiMagicGoal,
                false,
                "",
                "",
                null,
                null,
                false);
        MemoryMutationOutcome unconfirmedRes = store1.applyGuardedMutation(s1, unconfirmedAi, true);
        assertFalse(unconfirmedRes.applied());
        assertEquals(PlanPersistenceGuard.REASON_EXPLICIT_CONFIRMATION_REQUIRED, unconfirmedRes.rejectionReason());
        Path file = store1.storageFileFor(s1).orElseThrow();
        assertFalse(Files.exists(file), "Rejected AI goal mutation must not touch disk");

        // Confirmed novel AI goal persists cleanly with schema_version = 1 and full provenance.
        MemoryMutationOutcome confirmRes = store1.applyGuardedMutation(
                s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-ai-confirm", aiMagicGoal, false), true);
        assertTrue(confirmRes.applied());
        assertTrue(confirmRes.durableWritePerformed());
        assertEquals("goal-starlight-altar", confirmRes.persistedGoalId());

        String rawJson = Files.readString(file, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(rawJson).getAsJsonObject();
        assertEquals(1, root.get("schema_version").getAsInt());
        JsonObject goalJson = root.getAsJsonArray("persisted_goals").get(0).getAsJsonObject();
        assertEquals("ai_combined", goalJson.get("route_origin").getAsString());
        assertEquals("magic", goalJson.get("objective_kind").getAsString());
        assertEquals(2, goalJson.getAsJsonArray("external_evidence_refs").size());
        assertEquals(2, goalJson.getAsJsonArray("unknown_prerequisites").size());

        // Reload in a brand-new store and verify all additive fields round-trip identically.
        FilePlanningMemoryStore store2 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s2 = session("sess-ai-2", "world-magic-pack", "player-ai-1");
        SavePlayerPlanningSnapshot reloaded = store2.loadSnapshot(s2);
        assertFalse(reloaded.recoveredFromCorruption());
        assertEquals("", reloaded.loadWarning());
        assertEquals(1, reloaded.activeAcceptedGoals().size());
        PersistedGoalRecord restored = reloaded.activeAcceptedGoals().get(0);
        assertEquals("goal-starlight-altar", restored.goalId());
        assertEquals("ai-starlight-ritual-altar", restored.routeId());
        assertEquals("搭建星辉秘术祭坛", restored.title());
        assertEquals(RouteOrigin.AI_COMBINED, restored.routeOrigin());
        assertEquals("magic", restored.objectiveKind());
        assertEquals(
                List.of("ext-doc:lumina-wiki#starlight-altar", "ext-doc:crossmod-tags#c:gems/starlight"),
                restored.externalEvidenceRefs());
        assertEquals(
                List.of("未核实夜晚月相条件", "未核实基地附近是否有露天祭坛空间"),
                restored.unknownPrerequisites());

        // Silent overwrite of an active AI goal without replaceActiveGoalConfirmed MUST still be rejected.
        PersistedGoalRecord aiExploreGoal = new PersistedGoalRecord(
                "goal-ruin-explore",
                "ai-explore-ruin",
                "探索先前发现的遗迹",
                PlanningGoalStatus.ACCEPTED,
                true,
                "利用已知遗迹线索探明未知掉落",
                List.of("ev-obs-ruin-1"),
                List.of("minecraft:torch x16"),
                List.of("需备好回城补给"),
                "带上火把与食物前往先前目击的遗迹外围侦察",
                "",
                1_765_800_000_300L,
                1_765_800_000_300L,
                RouteOrigin.AI_LOCAL_GROUNDED,
                "exploration",
                List.of(),
                List.of("遗迹内部结构与敌怪分布未核实"));
        MemoryMutationOutcome silentOverwrite = store2.applyGuardedMutation(
                s2, PendingMemoryMutation.confirmSelectedGoal(s2, "req-silent-overwrite", aiExploreGoal, false), true);
        assertFalse(silentOverwrite.applied());
        assertEquals(PlanPersistenceGuard.REASON_ACTIVE_GOAL_REPLACE_UNCONFIRMED, silentOverwrite.rejectionReason());

        // Explicitly confirmed replacement transitions previous AI goal to PAUSED while preserving its AI provenance!
        MemoryMutationOutcome confirmedReplace = store2.applyGuardedMutation(
                s2, PendingMemoryMutation.confirmSelectedGoal(s2, "req-confirm-replace", aiExploreGoal, true), true);
        assertTrue(confirmedReplace.applied());
        assertTrue(confirmedReplace.durableWritePerformed());

        // Pause the new exploration goal as well and reload in a third fresh store -> provenance preserved everywhere.
        MemoryMutationOutcome pauseExplore = store2.applyGuardedMutation(
                s2, PendingMemoryMutation.pauseGoal(s2, "req-pause-explore", "goal-ruin-explore", "天黑先回基地"), true);
        assertTrue(pauseExplore.applied());

        FilePlanningMemoryStore store3 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SavePlayerPlanningSnapshot finalSnap = store3.loadSnapshot(session("sess-ai-3", "world-magic-pack", "player-ai-1"));
        assertFalse(finalSnap.recoveredFromCorruption());
        assertTrue(finalSnap.activeAcceptedGoals().isEmpty());
        assertEquals(2, finalSnap.pausedGoals().size());
        PersistedGoalRecord pausedMagic = finalSnap.pausedGoals().stream()
                .filter(g -> g.goalId().equals("goal-starlight-altar"))
                .findFirst()
                .orElseThrow();
        assertEquals(RouteOrigin.AI_COMBINED, pausedMagic.routeOrigin());
        assertEquals("magic", pausedMagic.objectiveKind());
        assertEquals(2, pausedMagic.externalEvidenceRefs().size());
        assertEquals(2, pausedMagic.unknownPrerequisites().size());

        PersistedGoalRecord pausedExplore = finalSnap.pausedGoals().stream()
                .filter(g -> g.goalId().equals("goal-ruin-explore"))
                .findFirst()
                .orElseThrow();
        assertEquals(RouteOrigin.AI_LOCAL_GROUNDED, pausedExplore.routeOrigin());
        assertEquals("exploration", pausedExplore.objectiveKind());
        assertEquals(List.of("遗迹内部结构与敌怪分布未核实"), pausedExplore.unknownPrerequisites());
    }

    @Test
    void loadsLegacySchemaVersion1JsonWithoutAiRouteFieldsCleanlyWithDefaults() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext legacySession = session("sess-legacy", "save-v1-legacy", "player-legacy-42");
        Path legacyFile = store.storageFileFor(legacySession).orElseThrow();

        // Exact legacy v1 save JSON lacking route_origin, objective_kind, external_evidence_refs, unknown_prerequisites.
        String legacyV1Json = """
                {
                  "schema_version": 1,
                  "save_id": "save-v1-legacy",
                  "player_uuid": "player-legacy-42",
                  "updated_at_ms": 1765800000100,
                  "preferences": {
                    "companion_id": "aria",
                    "time_limit_minutes": 25,
                    "stated_preferences": ["先做防身装备"],
                    "rejected_suggestions": [],
                    "familiarity": [],
                    "preference_provenance": "player_stated"
                  },
                  "persisted_goals": [
                    {
                      "goal_id": "goal-legacy-shield",
                      "route_id": "route-shield",
                      "title": "制作铁盾牌",
                      "status": "accepted",
                      "selected_by_player": true,
                      "rationale": "基础生存防护",
                      "evidence_basis": ["ev-inv-1"],
                      "known_materials": ["minecraft:iron_ingot x1"],
                      "gaps": ["缺 2 个木板"],
                      "next_step": "在工作台合成盾牌",
                      "pause_reason": "",
                      "selected_at_ms": 1765800000050,
                      "updated_at_ms": 1765800000100
                    }
                  ],
                  "home": {
                    "dimension": "minecraft:overworld",
                    "x": 16,
                    "y": 64,
                    "z": -32
                  }
                }
                """;
        Files.writeString(legacyFile, legacyV1Json, StandardCharsets.UTF_8);

        SavePlayerPlanningSnapshot snap = store.loadSnapshot(legacySession);
        assertFalse(snap.recoveredFromCorruption(), "Legacy v1 file must load without corruption recovery");
        assertEquals("", snap.loadWarning(), "Legacy v1 file must produce zero load warnings");
        assertEquals(0, countCorruptFiles(tempDir), "Legacy v1 file must never be quarantined");
        assertEquals(1, snap.activeAcceptedGoals().size());
        PersistedGoalRecord loadedGoal = snap.activeAcceptedGoals().get(0);
        assertEquals("goal-legacy-shield", loadedGoal.goalId());
        assertEquals("制作铁盾牌", loadedGoal.title());
        assertEquals(RouteOrigin.DETERMINISTIC_JAVA, loadedGoal.routeOrigin());
        assertEquals("general", loadedGoal.objectiveKind());
        assertTrue(loadedGoal.externalEvidenceRefs().isEmpty());
        assertTrue(loadedGoal.unknownPrerequisites().isEmpty());
        assertEquals(new HomeCoordinate("minecraft:overworld", 16, 64, -32), snap.homeOrNull());

        // Malformed JSON types in the 4 new optional fields are safely quarantined as corrupt.
        SessionContext corruptAiFieldSession = session("sess-bad-ai", "save-bad-ai-field", "player-1");
        Path badFieldFile = store.storageFileFor(corruptAiFieldSession).orElseThrow();
        String badTypesJson = """
                {
                  "schema_version": 1,
                  "save_id": "save-bad-ai-field",
                  "player_uuid": "player-1",
                  "persisted_goals": [
                    {
                      "goal_id": "goal-bad",
                      "title": "坏字段目标",
                      "status": "accepted",
                      "selected_by_player": true,
                      "external_evidence_refs": "not-an-array"
                    }
                  ]
                }
                """;
        Files.writeString(badFieldFile, badTypesJson, StandardCharsets.UTF_8);
        SavePlayerPlanningSnapshot recovered = store.loadSnapshot(corruptAiFieldSession);
        assertTrue(recovered.recoveredFromCorruption());
        assertFalse(recovered.loadWarning().isBlank());
        assertEquals(1, countCorruptFiles(tempDir));
    }

    @Test
    void resolvesNaturalFollowUpSelectionsAndUniqueNovelRouteTopicsWhileRejectingAmbiguousAndCancelReplies() {
        FilePlanningMemoryStore store = FilePlanningMemoryStore.inMemory(FIXED_CLOCK);
        SessionContext s1 = session("sess-natural", "save-natural", "player-natural");

        PlannedRouteCandidate pickaxeRoute = new PlannedRouteCandidate(
                "ai-craft-iron-pickaxe",
                1,
                "制作铁镐",
                "crafting",
                "解锁更高级矿石采集",
                "低投入低风险",
                List.of("minecraft:iron_pickaxe"),
                List.of(),
                List.of(),
                "用木棍和铁锭合成铁镐",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-inv-1"),
                5,
                true,
                "",
                RouteOrigin.AI_LOCAL_GROUNDED,
                "crafting",
                List.of(),
                List.of("minecraft:iron_ingot x3"),
                List.of(),
                List.of(),
                List.of(),
                "ai_local_grounded");
        PlannedRouteCandidate ruinRoute = new PlannedRouteCandidate(
                "ai-explore-discovered-ruin",
                2,
                "探索先前发现的遗迹",
                "exploration",
                "查明未知遗迹机关与战利品线索",
                "中风险，建议带齐火把和食物",
                List.of(),
                List.of(),
                List.of("带足火把与回血食物"),
                "先在遗迹外围插火把确认安全入口",
                RouteFeasibilityState.equipOrExploreVerified(),
                List.of("ev-obs-ruin-1"),
                15,
                true,
                "",
                RouteOrigin.AI_LOCAL_GROUNDED,
                "exploration",
                List.of(),
                List.of("minecraft:torch x16"),
                List.of(),
                List.of("遗迹内部刷怪情况未核实"),
                List.of(),
                "ai_local_grounded");
        PlannedRouteCandidate magicRoute = new PlannedRouteCandidate(
                "ai-starlight-altar",
                3,
                "搭建星辉秘术祭坛",
                "magic",
                "开启早期法术与星辉共鸣",
                "需确认露天与夜晚条件",
                List.of("lumina:starlight_altar"),
                List.of(),
                List.of("确认露天平地"),
                "在平地先摆出祭坛基底",
                RouteFeasibilityState.equipOrExploreVerified(),
                List.of("ev-mod-lumina"),
                20,
                true,
                "",
                RouteOrigin.AI_COMBINED,
                "magic",
                List.of("ext-doc:lumina#altar"),
                List.of("lumina:starlight_dust x4"),
                List.of(),
                List.of("月相条件未核实"),
                List.of(),
                "ai_combined");

        store.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(),
                        s1.saveId(),
                        s1.playerUuid(),
                        "req-ai-props",
                        100L,
                        List.of(pickaxeRoute, ruinRoute, magicRoute)));

        // Required natural decisive Chinese & English follow-ups.
        SelectionResolution firstZh = store.resolvePlayerSelection(s1, "就做第一个吧。", null);
        assertTrue(firstZh.isMatched(), "Expected match for 就做第一个吧。 got " + firstZh);
        assertEquals("ai-craft-iron-pickaxe", firstZh.matchedRoute().routeId());
        assertEquals(1, firstZh.requestedOrdinal());

        for (String ruinExpr : List.of(
                "还是先去那个遗迹。",
                "还是去那个遗迹。",
                "好的，还是先去那个遗迹。",
                "好的，先去那个遗迹。",
                "那还是先去那个遗迹吧。",
                "我还是先探索那个古代遗迹吧。",
                "就去那个遗迹吧。",
                "还是那个遗迹吧。")) {
            SelectionResolution ruinRes = store.resolvePlayerSelection(s1, ruinExpr, null);
            assertTrue(ruinRes.isMatched(), "Expected unique ruin match for: " + ruinExpr + " got " + ruinRes);
            assertEquals("ai-explore-discovered-ruin", ruinRes.matchedRoute().routeId(), "Wrong route for: " + ruinExpr);
            assertEquals(2, ruinRes.requestedOrdinal());
        }

        SelectionResolution haishiOrdinal = store.resolvePlayerSelection(s1, "还是做第一个吧。", null);
        assertTrue(haishiOrdinal.isMatched());
        assertEquals("ai-craft-iron-pickaxe", haishiOrdinal.matchedRoute().routeId());

        SelectionResolution haishiMagic = store.resolvePlayerSelection(s1, "还是选星辉祭坛吧。", null);
        assertTrue(haishiMagic.isMatched());
        assertEquals("ai-starlight-altar", haishiMagic.matchedRoute().routeId());
        assertEquals(3, haishiMagic.requestedOrdinal());

        SelectionResolution secondEn = store.resolvePlayerSelection(s1, "Let's do the second one.", null);
        assertTrue(secondEn.isMatched(), "Expected match for Let's do the second one. got " + secondEn);
        assertEquals("ai-explore-discovered-ruin", secondEn.matchedRoute().routeId());
        assertEquals(2, secondEn.requestedOrdinal());

        // Strict rejections: multi-option, questions, cancellations, negations, observations, and unmatched topics.
        for (String rejected : List.of(
                "选第一个还是第二个",
                "还是去遗迹还是做铁镐",
                "还是先去遗迹或者做铁镐",
                "还是先去那个遗迹？",
                "算了，不做这个了。",
                "不做这个了。",
                "取消当前目标",
                "不要去那个遗迹了",
                "我看到前面有个遗迹",
                "那个遗迹里有什么",
                "还是先去那个海底神殿。")) {
            SelectionResolution res = store.resolvePlayerSelection(s1, rejected, null);
            assertEquals(SelectionStatus.AMBIGUOUS, res.status(), "Must reject as AMBIGUOUS: " + rejected + " got " + res);
            assertFalse(res.isMatched());
        }

        // Ambiguous topic matching >=2 routes MUST remain strictly AMBIGUOUS.
        store.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(),
                        s1.saveId(),
                        s1.playerUuid(),
                        "req-two-ruins",
                        200L,
                        List.of(
                                route("ai-north-ruin", 1, "探索北边遗迹"),
                                route("ai-south-ruin", 2, "探索南边遗迹"))));
        SelectionResolution twoRuins = store.resolvePlayerSelection(s1, "还是先去那个遗迹。", null);
        assertEquals(SelectionStatus.AMBIGUOUS, twoRuins.status());
        assertFalse(twoRuins.isMatched());

        // Ambiguous split-topic matching two different routes MUST remain strictly AMBIGUOUS.
        store.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(),
                        s1.saveId(),
                        s1.playerUuid(),
                        "req-split-topics",
                        250L,
                        List.of(
                                route("ai-mystic-altar", 1, "探索神秘祭坛"),
                                route("ai-ancient-ruin", 2, "探索古代遗迹"))));
        SelectionResolution splitTopics = store.resolvePlayerSelection(s1, "还是先去那个神秘遗迹。", null);
        assertEquals(SelectionStatus.AMBIGUOUS, splitTopics.status());
        assertFalse(splitTopics.isMatched());

        // English novel route titles: unique topic match succeeds while cancel/negation is rejected.
        store.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(),
                        s1.saveId(),
                        s1.playerUuid(),
                        "req-en-novel",
                        300L,
                        List.of(
                                route("ai-en-pickaxe", 1, "Craft an iron pickaxe"),
                                route("ai-en-ruin", 2, "Explore the previously discovered ruin"))));
        SelectionResolution enSecond = store.resolvePlayerSelection(s1, "Let's do the second one.", null);
        assertTrue(enSecond.isMatched());
        assertEquals("ai-en-ruin", enSecond.matchedRoute().routeId());

        SelectionResolution enRuinTopic = store.resolvePlayerSelection(s1, "Let's go explore that ruin.", null);
        assertTrue(enRuinTopic.isMatched());
        assertEquals("ai-en-ruin", enRuinTopic.matchedRoute().routeId());

        for (String enRejected : List.of(
                "Never mind, cancel the ruin goal.",
                "Don't go to the ruin.",
                "I saw a ruin earlier.")) {
            SelectionResolution res = store.resolvePlayerSelection(s1, enRejected, null);
            assertEquals(SelectionStatus.AMBIGUOUS, res.status(), "Must reject English non-selection: " + enRejected);
            assertFalse(res.isMatched());
        }
    }

    @Test
    void cancelledNovelAiGoalPersistsAsRejectedWithProvenanceAndNeverResurrectsAcrossReload() throws Exception {
        FilePlanningMemoryStore store1 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s1 = session("sess-ai-cancel-1", "save-ai-cancel", "player-ai-cancel");

        PersistedGoalRecord aiGoal = new PersistedGoalRecord(
                "goal-ai-ruin",
                "ai-explore-ruin",
                "探索先前发现的遗迹",
                PlanningGoalStatus.ACCEPTED,
                true,
                "根据探索记录排查遗迹外围",
                List.of("ev-obs-ruin-1"),
                List.of("minecraft:torch x16"),
                List.of("缺少远程武器"),
                "先准备食物与火把再接近遗迹",
                "",
                1_765_800_000_100L,
                1_765_800_000_100L,
                RouteOrigin.AI_COMBINED,
                "exploration",
                List.of("ext-doc:ruins-mod#stone-ruin"),
                List.of("遗迹内部宝箱与刷怪笼未知"));

        assertTrue(store1.applyGuardedMutation(
                        s1, PendingMemoryMutation.confirmSelectedGoal(s1, "req-confirm-ai", aiGoal, false), true)
                .applied());
        store1.recordSessionProposals(
                s1,
                new SessionProposalState(
                        s1.sessionId(), s1.saveId(), s1.playerUuid(), "req-prop-ai", 100L,
                        List.of(route("ai-explore-ruin", 1, "探索先前发现的遗迹"))));

        // Cancel via explicit REJECT mutation (as routed from "算了，不做这个了。").
        PendingMemoryMutation cancelAi = new PendingMemoryMutation(
                s1.sessionId(),
                s1.saveId(),
                s1.playerUuid(),
                "req-cancel-ai",
                true,
                null,
                PlanningGoalAction.REJECT,
                null,
                false,
                "goal-ai-ruin",
                "算了，不做这个了。",
                new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        "探索先前发现的遗迹", "算了，不做这个了。", "ai-explore-ruin", 200L),
                null,
                true);
        MemoryMutationOutcome cancelOutcome = store1.applyGuardedMutation(s1, cancelAi, true);
        assertTrue(cancelOutcome.applied());
        assertTrue(cancelOutcome.durableWritePerformed());
        assertNull(cancelOutcome.persistedGoalId());

        // Reload in a brand-new store -> cancelled novel AI goal MUST NEVER resurrect and keeps its provenance!
        FilePlanningMemoryStore reloadedStore = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s2 = session("sess-ai-cancel-2", "save-ai-cancel", "player-ai-cancel");
        SavePlayerPlanningSnapshot snap = reloadedStore.loadSnapshot(s2);
        assertFalse(snap.recoveredFromCorruption());
        assertTrue(snap.activeAcceptedGoals().isEmpty(), "Cancelled AI goal must never return as active");
        assertTrue(snap.pausedGoals().isEmpty(), "Cancelled AI goal must never return as paused");
        assertNull(snap.activeSessionProposals());
        assertEquals(1, snap.persistedGoals().size());
        PersistedGoalRecord cancelled = snap.persistedGoals().get(0);
        assertEquals("goal-ai-ruin", cancelled.goalId());
        assertEquals(PlanningGoalStatus.REJECTED, cancelled.status());
        assertEquals(RouteOrigin.AI_COMBINED, cancelled.routeOrigin());
        assertEquals("exploration", cancelled.objectiveKind());
        assertEquals(List.of("ext-doc:ruins-mod#stone-ruin"), cancelled.externalEvidenceRefs());
        assertEquals(List.of("遗迹内部宝箱与刷怪笼未知"), cancelled.unknownPrerequisites());
        assertEquals(1, snap.preferences().rejectedSuggestions().size());
        assertEquals("ai-explore-ruin", snap.preferences().rejectedSuggestions().get(0).routeId());
    }

    @Test
    void memoryPackageContainsZeroMinecraftNeoforgeOrHttpDependencies() throws Exception {
        Path memorySrcDir = Path.of("src/main/java/com/aria/companion/memory");
        assertTrue(Files.isDirectory(memorySrcDir));
        try (Stream<Path> files = Files.list(memorySrcDir)) {
            List<Path> javaFiles = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(javaFiles.isEmpty());
            for (Path javaFile : javaFiles) {
                String src = Files.readString(javaFile, StandardCharsets.UTF_8);
                assertFalse(src.contains("net.minecraft."), "Forbidden Minecraft import in " + javaFile);
                assertFalse(src.contains("net.neoforged."), "Forbidden NeoForge import in " + javaFile);
                assertFalse(src.contains("java.net.http."), "Forbidden HTTP import in " + javaFile);
                assertFalse(src.contains("AriaClient"), "Forbidden client reference in " + javaFile);
            }
        }
    }

    @Test
    void persistsTopLevelCompanionIdForDefaultAriaScope() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s = session("sess-cid-1", "save-cid-1", "player-cid-1");

        MemoryMutationOutcome outcome = store.applyGuardedMutation(
                s,
                PendingMemoryMutation.confirmSelectedGoal(
                        s, "req-cid-1", acceptedGoal("goal-aria-shield", "route-shield", "制作铁盾牌"), false),
                true);
        assertTrue(outcome.applied());
        assertTrue(outcome.durableWritePerformed());

        Path file = store.storageFileFor(s).orElseThrow();
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue(root.has("companion_id") && !root.get("companion_id").isJsonNull(),
                "Saved planning memory JSON must include top-level companion_id");
        assertEquals("aria", root.get("companion_id").getAsString());
    }

    @Test
    void rejectsTamperedTopLevelCompanionIdFailClosed() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        for (String tamperedId : List.of("ember", "unknown_bot")) {
            SessionContext s = session("sess-tamper-" + tamperedId, "save-tamper-" + tamperedId, "player-tamper");
            Path file = store.storageFileFor(s).orElseThrow();
            String tamperedJson = """
                    {
                      "schema_version": 1,
                      "save_id": "%s",
                      "player_uuid": "player-tamper",
                      "companion_id": "%s",
                      "updated_at_ms": 1765800000100,
                      "preferences": {
                        "companion_id": "aria"
                      },
                      "persisted_goals": [
                        {
                          "goal_id": "goal-tampered",
                          "route_id": "route-tampered",
                          "title": "不应泄露的目标",
                          "status": "accepted",
                          "selected_by_player": true
                        }
                      ]
                    }
                    """.formatted(s.saveId(), tamperedId);
            Files.writeString(file, tamperedJson, StandardCharsets.UTF_8);

            SavePlayerPlanningSnapshot snap = store.loadSnapshot(s);
            assertTrue(snap.persistedGoals().isEmpty(),
                    "Tampered top-level companion_id=" + tamperedId + " must not load goals for Aria");
            assertTrue(snap.activeAcceptedGoals().isEmpty());
            assertTrue(snap.recoveredFromCorruption(),
                    "Tampered top-level companion_id=" + tamperedId + " must be rejected fail-closed");
            assertFalse(snap.loadWarning().isBlank());
        }
    }

    @Test
    void legacyFileWithEmberPreferenceDoesNotLeakGoalsToAriaAndStaysIntactOnDisk() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext legacySession = session("sess-legacy-ember", "save-legacy-ember", "player-legacy-ember");
        Path legacyFile = store.storageFileFor(legacySession).orElseThrow();
        String legacyEmberJson = """
                {
                  "schema_version": 1,
                  "save_id": "save-legacy-ember",
                  "player_uuid": "player-legacy-ember",
                  "updated_at_ms": 1765800000100,
                  "preferences": {
                    "companion_id": "ember",
                    "time_limit_minutes": 20,
                    "stated_preferences": ["偏好近战推进"],
                    "rejected_suggestions": [
                      {
                        "suggestion": "搭建复杂产线",
                        "reason": "太耗时",
                        "route_id": "route-factory",
                        "rejected_at_ms": 1765800000050
                      }
                    ],
                    "familiarity": [
                      {
                        "domain": "create",
                        "level": "beginner",
                        "source": "player_stated"
                      }
                    ],
                    "preference_provenance": "player_stated"
                  },
                  "persisted_goals": [
                    {
                      "goal_id": "goal-legacy-ember",
                      "route_id": "route-ember-1",
                      "title": "Ember 旧档目标",
                      "status": "accepted",
                      "selected_by_player": true
                    }
                  ],
                  "home": {
                    "dimension": "minecraft:overworld",
                    "x": 10,
                    "y": 64,
                    "z": -20
                  }
                }
                """;
        Files.writeString(legacyFile, legacyEmberJson, StandardCharsets.UTF_8);

        SavePlayerPlanningSnapshot snap = store.loadSnapshot(legacySession);
        assertTrue(snap.persistedGoals().isEmpty(), "Legacy ember goals must not leak to Aria");
        assertTrue(snap.activeAcceptedGoals().isEmpty());
        assertTrue(snap.preferences().statedPreferences().isEmpty(),
                "Legacy ember stated preferences must not leak to Aria");
        assertTrue(snap.preferences().rejectedSuggestions().isEmpty(),
                "Legacy ember rejected suggestions must not leak to Aria");
        assertTrue(snap.preferences().familiarity().isEmpty(),
                "Legacy ember familiarity must not leak to Aria");
        assertFalse(snap.recoveredFromCorruption(), "Legacy ember file must not be treated as corrupt");
        assertTrue(Files.exists(legacyFile), "Legacy ember file must remain on disk");
        assertEquals(legacyEmberJson, Files.readString(legacyFile, StandardCharsets.UTF_8),
                "Legacy ember file must remain intact on disk");
        assertEquals(0, countCorruptFiles(tempDir), "Legacy ember file must not be quarantined");
    }

    @Test
    void storageFileForCompanionOverloadsAreDeterministicIsolatedAndTraversalSafe() {
        FilePlanningMemoryStore store1 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        FilePlanningMemoryStore store2 = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        Path root = tempDir.toAbsolutePath().normalize();
        SessionContext s = session("sess-path", "save-path", "player-path");

        Path legacy = store1.storageFileFor(s).orElseThrow();
        assertEquals(legacy, store1.storageFileFor(s.saveId(), s.playerUuid()).orElseThrow());
        for (String ariaAlias : java.util.Arrays.asList("aria", "ARIA", "", "   ", null)) {
            assertEquals(legacy, store1.storageFileFor(s, ariaAlias).orElseThrow());
            assertEquals(legacy, store1.storageFileFor(s.saveId(), s.playerUuid(), ariaAlias).orElseThrow());
        }

        Path ember = store1.storageFileFor(s, "ember").orElseThrow();
        Path lyra = store1.storageFileFor(s, "lyra").orElseThrow();
        assertEquals(ember, store2.storageFileFor(s.saveId(), s.playerUuid(), "EMBER").orElseThrow());
        assertEquals(lyra, store2.storageFileFor(s.saveId(), s.playerUuid(), "lyra").orElseThrow());
        assertNotEquals(legacy, ember);
        assertNotEquals(legacy, lyra);
        assertNotEquals(ember, lyra);
        for (Path p : List.of(legacy, ember, lyra)) {
            assertEquals(root, p.toAbsolutePath().normalize().getParent());
        }

        for (String cid : List.of("ember", "lyra", "../../ember", "..\\..\\lyra")) {
            Path traversal = store1.storageFileFor("../../etc/passwd", "..\\..\\evil", cid).orElseThrow();
            assertEquals(root, traversal.toAbsolutePath().normalize().getParent());
            String name = traversal.getFileName().toString();
            assertFalse(name.contains("..") || name.contains("/") || name.contains("\\"), name);
        }

        assertTrue(FilePlanningMemoryStore.inMemory(FIXED_CLOCK).storageFileFor(s, "ember").isEmpty());
    }

    @Test
    void isolatesGoalsPreferencesRejectionsAndProposalsAcrossAllThreeCompanionsAndRejectsMismatch() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s = session("sess-3c", "save-3c", "player-3c");
        SessionContext otherSession = session("sess-3c-other", "save-3c", "player-3c");

        // Ephemeral proposals scoped across aria, ember, lyra.
        for (String cid : List.of("aria", "ember", "lyra")) {
            store.recordSessionProposals(s, cid, new SessionProposalState(
                    s.sessionId(), s.saveId(), s.playerUuid(), "req-p-" + cid, 100L,
                    List.of(route("route-" + cid, 1, "路线-" + cid))));
        }
        store.recordSessionProposals(otherSession, "ember", new SessionProposalState(
                otherSession.sessionId(), otherSession.saveId(), otherSession.playerUuid(), "req-other", 100L,
                List.of(route("route-other", 1, "其他会话路线"))));

        for (String cid : List.of("aria", "ember", "lyra")) {
            SelectionResolution res = store.resolvePlayerSelection(s, cid, "第一个", null);
            assertTrue(res.isMatched());
            assertEquals("route-" + cid, res.matchedRoute().routeId());
        }
        store.clearSessionProposals(s, "ember");
        assertTrue(store.getSessionProposals(s, "ember").isEmpty());
        assertTrue(store.getSessionProposals(s, "aria").isPresent());
        assertTrue(store.getSessionProposals(s, "lyra").isPresent());

        store.recordSessionProposals(s, "ember", new SessionProposalState(
                s.sessionId(), s.saveId(), s.playerUuid(), "req-p-ember-2", 120L,
                List.of(route("route-ember-2", 1, "路线-ember-2"))));
        store.onSessionEnded(s);
        for (String cid : List.of("aria", "ember", "lyra")) {
            assertTrue(store.getSessionProposals(s, cid).isEmpty(), "Expected cleared proposals for " + cid);
        }
        assertTrue(store.getSessionProposals(otherSession, "ember").isPresent());

        // Durable goals, statedPreferences, and rejectedSuggestions isolated across companions.
        PendingMemoryMutation ariaMut = new PendingMemoryMutation(
                s.sessionId(), s.saveId(), s.playerUuid(), "req-aria-save",
                false, null, PlanningGoalAction.PERSIST_SELECTED,
                acceptedGoal("goal-aria-only", "route-aria", "Aria 专属目标"), false, "", "",
                new PlayerPreferenceProfile.RejectedSuggestionRecord("建铁厂", "太吵", "r-iron", 200L),
                new PlayerPreferenceProfile("aria", null, List.of("喜欢探索遗迹"), List.of(), List.of(),
                        PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED),
                true).withExpectedCompanionId("aria");
        PendingMemoryMutation emberMut = new PendingMemoryMutation(
                s.sessionId(), s.saveId(), s.playerUuid(), "req-ember-save",
                false, null, PlanningGoalAction.PERSIST_SELECTED,
                acceptedGoal("goal-ember-only", "route-ember", "Ember 专属目标"), false, "", "",
                new PlayerPreferenceProfile.RejectedSuggestionRecord("种田", "太慢", "r-farm", 210L),
                new PlayerPreferenceProfile("ember", null, List.of("喜欢近战"), List.of(), List.of(),
                        PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED),
                true).withExpectedCompanionId("ember");
        assertTrue(store.applyGuardedMutation(s, "aria", ariaMut, true).applied());
        assertTrue(store.applyGuardedMutation(s, "ember", emberMut, true).applied());

        Path emberFile = store.storageFileFor(s, "ember").orElseThrow();
        String emberRaw = Files.readString(emberFile, StandardCharsets.UTF_8);
        JsonObject emberJson = JsonParser.parseString(emberRaw).getAsJsonObject();
        assertEquals("ember", emberJson.get("companion_id").getAsString());
        assertFalse(emberRaw.contains("goal-aria-only"));
        assertFalse(emberRaw.contains("喜欢探索遗迹"));
        assertFalse(emberRaw.contains("建铁厂"));

        FilePlanningMemoryStore reloaded = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SavePlayerPlanningSnapshot ariaSnap = reloaded.loadSnapshot(s, "aria");
        SavePlayerPlanningSnapshot emberSnap = reloaded.loadSnapshot(s, "ember");
        SavePlayerPlanningSnapshot lyraSnap = reloaded.loadSnapshot(s, "lyra");
        assertEquals(List.of("goal-aria-only"), ariaSnap.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals(List.of("喜欢探索遗迹"), ariaSnap.preferences().statedPreferences());
        assertEquals(List.of("建铁厂"), ariaSnap.preferences().rejectedSuggestions().stream()
                .map(PlayerPreferenceProfile.RejectedSuggestionRecord::suggestion).toList());
        assertEquals(List.of("goal-ember-only"), emberSnap.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals(List.of("喜欢近战"), emberSnap.preferences().statedPreferences());
        assertEquals(List.of("种田"), emberSnap.preferences().rejectedSuggestions().stream()
                .map(PlayerPreferenceProfile.RejectedSuggestionRecord::suggestion).toList());
        assertTrue(lyraSnap.persistedGoals().isEmpty());
        assertTrue(lyraSnap.preferences().statedPreferences().isEmpty());
        assertTrue(lyraSnap.preferences().rejectedSuggestions().isEmpty());
        assertFalse(Files.exists(reloaded.storageFileFor(s, "lyra").orElseThrow()));

        // 3-arg applyGuardedMutation routes by non-blank expectedCompanionId.
        MemoryMutationOutcome lyraOut = reloaded.applyGuardedMutation(
                s,
                PendingMemoryMutation.confirmSelectedGoal(
                                s, "req-lyra-save", acceptedGoal("goal-lyra-only", "route-lyra", "Lyra 目标"), false)
                        .withExpectedCompanionId("lyra"),
                true);
        assertTrue(lyraOut.applied());
        assertEquals(List.of("goal-lyra-only"),
                reloaded.loadSnapshot(s, "lyra").activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertEquals(List.of("goal-aria-only"),
                reloaded.loadSnapshot(s, "aria").activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());

        // expectedCompanionId mismatch -> companion_mismatch with 0 disk reads/writes and 0 proposal writes.
        SessionContext sMismatch = session("sess-mm", "save-mm", "player-mm");
        Path corruptAriaFile = reloaded.storageFileFor(sMismatch, "aria").orElseThrow();
        Path absentEmberFile = reloaded.storageFileFor(sMismatch, "ember").orElseThrow();
        Files.writeString(corruptAriaFile, "{not-json", StandardCharsets.UTF_8);
        SessionProposalState mmProps = new SessionProposalState(
                sMismatch.sessionId(), sMismatch.saveId(), sMismatch.playerUuid(), "req-mm", 300L,
                List.of(route("route-mm", 1, "不应写入")));
        PendingMemoryMutation mismatch = new PendingMemoryMutation(
                sMismatch.sessionId(), sMismatch.saveId(), sMismatch.playerUuid(), "req-mm",
                true, mmProps, PlanningGoalAction.PERSIST_SELECTED,
                acceptedGoal("goal-mm", "route-mm", "不应写入"), false, "", "",
                null, null, true).withExpectedCompanionId("ember");

        MemoryMutationOutcome mmOut = reloaded.applyGuardedMutation(sMismatch, "aria", mismatch, true);
        assertFalse(mmOut.applied());
        assertFalse(mmOut.durableWritePerformed());
        assertEquals(PlanPersistenceGuard.REASON_COMPANION_MISMATCH, mmOut.rejectionReason());
        assertEquals("companion_mismatch", mmOut.rejectionReason());
        assertTrue(Files.exists(corruptAriaFile), "Corrupt target file must not be read or quarantined on mismatch");
        assertEquals("{not-json", Files.readString(corruptAriaFile, StandardCharsets.UTF_8));
        assertFalse(Files.exists(absentEmberFile));
        assertEquals(0, countCorruptFiles(tempDir));
        assertTrue(reloaded.getSessionProposals(sMismatch, "aria").isEmpty());
        assertTrue(reloaded.getSessionProposals(sMismatch, "ember").isEmpty());
    }

    @Test
    void legacyFileWithAriaOrOmittedCompanionLoadsForAriaWithoutLeakingToEmber() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        List<String> prefBlocks = List.of(
                "\"companion_id\": \"aria\", \"stated_preferences\": [\"偏好盾牌\"]",
                "\"stated_preferences\": [\"偏好盾牌\"]");
        for (int i = 0; i < prefBlocks.size(); i++) {
            SessionContext s = session("sess-leg-" + i, "save-leg-" + i, "player-leg");
            Path file = store.storageFileFor(s, "aria").orElseThrow();
            String json = """
                    {
                      "schema_version": 1,
                      "save_id": "%s",
                      "player_uuid": "player-leg",
                      "preferences": { %s },
                      "persisted_goals": [
                        {
                          "goal_id": "goal-leg-%d",
                          "title": "旧档盾牌",
                          "status": "accepted",
                          "selected_by_player": true
                        }
                      ]
                    }
                    """.formatted(s.saveId(), prefBlocks.get(i), i);
            Files.writeString(file, json, StandardCharsets.UTF_8);

            SavePlayerPlanningSnapshot ariaSnap = store.loadSnapshot(s, "aria");
            assertFalse(ariaSnap.recoveredFromCorruption());
            assertEquals("", ariaSnap.loadWarning());
            assertEquals(List.of("goal-leg-" + i),
                    ariaSnap.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
            assertEquals(json, Files.readString(file, StandardCharsets.UTF_8));

            SavePlayerPlanningSnapshot emberSnap = store.loadSnapshot(s, "ember");
            assertFalse(emberSnap.recoveredFromCorruption());
            assertEquals("", emberSnap.loadWarning());
            assertTrue(emberSnap.persistedGoals().isEmpty());
            assertTrue(emberSnap.preferences().statedPreferences().isEmpty());
        }
        assertEquals(0, countCorruptFiles(tempDir));
    }

    @Test
    void legacyMismatchedOwnerFileIsBackedUpSafelyOnSubsequentAriaWrite() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        Path root = tempDir.toAbsolutePath().normalize();
        HomeCoordinate expectedHome = new HomeCoordinate("minecraft:overworld", 12, 65, -34);
        List<List<String>> cases = List.of(
                List.of("ember", "ember"),
                List.of("../../evil_owner", "evil_owner"));

        for (List<String> entry : cases) {
            String rawOwner = entry.get(0);
            String sanitizedOwner = entry.get(1);
            SessionContext s = session("sess-bk-" + sanitizedOwner, "save-bk-" + sanitizedOwner, "player-bk");
            Path ariaFile = store.storageFileFor(s, "aria").orElseThrow();
            String legacyJson = """
                    {
                      "schema_version": 1,
                      "save_id": "%s",
                      "player_uuid": "player-bk",
                      "preferences": { "companion_id": "%s" },
                      "persisted_goals": [
                        {
                          "goal_id": "goal-legacy-%s",
                          "title": "旧档异角色目标",
                          "status": "accepted",
                          "selected_by_player": true
                        }
                      ],
                      "home": { "dimension": "minecraft:overworld", "x": 12, "y": 65, "z": -34 }
                    }
                    """.formatted(s.saveId(), rawOwner, sanitizedOwner);
            byte[] originalBytes = legacyJson.getBytes(StandardCharsets.UTF_8);
            Files.write(ariaFile, originalBytes);

            SavePlayerPlanningSnapshot before = store.loadSnapshot(s, "aria");
            assertFalse(before.recoveredFromCorruption());
            assertEquals("legacy_companion_scope_skipped:" + sanitizedOwner, before.loadWarning());
            assertTrue(before.persistedGoals().isEmpty());
            assertEquals(expectedHome, before.homeOrNull());

            MemoryMutationOutcome writeOut = store.applyGuardedMutation(
                    s,
                    "aria",
                    PendingMemoryMutation.confirmSelectedGoal(
                            s, "req-bk-" + sanitizedOwner,
                            acceptedGoal("goal-new-aria", "route-shield", "新 Aria 目标"), false),
                    true);
            assertTrue(writeOut.applied() && writeOut.durableWritePerformed());

            String expectedPrefix = ariaFile.getFileName().toString() + ".legacy-" + sanitizedOwner + "-";
            List<Path> backups;
            try (Stream<Path> files = Files.list(tempDir)) {
                backups = files.filter(p -> p.getFileName().toString().startsWith(expectedPrefix)).toList();
            }
            assertEquals(1, backups.size(), "Expected one legacy backup for " + rawOwner);
            Path backup = backups.get(0);
            assertEquals(root, backup.toAbsolutePath().normalize().getParent());
            assertArrayEquals(originalBytes, Files.readAllBytes(backup));

            SavePlayerPlanningSnapshot after = store.loadSnapshot(s, "aria");
            assertEquals("", after.loadWarning());
            assertEquals(List.of("goal-new-aria"),
                    after.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
            assertEquals(expectedHome, after.homeOrNull());
            JsonObject written = JsonParser.parseString(Files.readString(ariaFile, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("aria", written.get("companion_id").getAsString());
        }
        assertEquals(0, countCorruptFiles(tempDir));
    }

    @Test
    void sharedHomeIsVisibleToEmberWithoutLeakingGoalsOrQuarantiningCorruptAriaFile() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir, FIXED_CLOCK);
        SessionContext s = session("sess-home", "save-home", "player-home");
        HomeCoordinate home = new HomeCoordinate("minecraft:overworld", 42, 70, -84);

        assertTrue(store.applyGuardedMutation(
                        s, "aria",
                        PendingMemoryMutation.confirmSelectedGoal(
                                s, "req-home-aria", acceptedGoal("goal-aria-home", "route-shield", "Aria 目标"), false),
                        true)
                .applied());
        store.setHome(s, home);
        assertEquals(Optional.of(home), store.getHome(s));

        SavePlayerPlanningSnapshot emberSnap = store.loadSnapshot(s, "ember");
        assertEquals(home, emberSnap.homeOrNull());
        assertTrue(emberSnap.persistedGoals().isEmpty());
        assertFalse(emberSnap.recoveredFromCorruption());

        // Corrupt aria file must NOT be quarantined when loading ember's snapshot.
        SessionContext sCorrupt = session("sess-home-c", "save-home-c", "player-home-c");
        assertTrue(store.applyGuardedMutation(
                        sCorrupt, "ember",
                        PendingMemoryMutation.confirmSelectedGoal(
                                sCorrupt, "req-home-ember", acceptedGoal("goal-ember-ok", "route-e", "Ember 目标"), false),
                        true)
                .applied());
        Path corruptAria = store.storageFileFor(sCorrupt, "aria").orElseThrow();
        Files.writeString(corruptAria, "{corrupt-aria", StandardCharsets.UTF_8);

        SavePlayerPlanningSnapshot emberWithCorruptAria = store.loadSnapshot(sCorrupt, "ember");
        assertFalse(emberWithCorruptAria.recoveredFromCorruption());
        assertEquals("", emberWithCorruptAria.loadWarning());
        assertNull(emberWithCorruptAria.homeOrNull());
        assertEquals(List.of("goal-ember-ok"),
                emberWithCorruptAria.activeAcceptedGoals().stream().map(PersistedGoalRecord::goalId).toList());
        assertTrue(Files.exists(corruptAria));
        assertEquals("{corrupt-aria", Files.readString(corruptAria, StandardCharsets.UTF_8));
        assertEquals(0, countCorruptFiles(tempDir));
    }

    private static int countCorruptFiles(Path dir) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return (int) files.filter(p -> p.getFileName().toString().contains(".corrupt-")).count();
        }
    }
}
