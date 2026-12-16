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

    private static int countCorruptFiles(Path dir) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return (int) files.filter(p -> p.getFileName().toString().contains(".corrupt-")).count();
        }
    }
}
