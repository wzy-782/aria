package com.aria.companion.memory;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort.HomeCoordinate;
import com.aria.companion.protocol.PlanningMemoryPort.SavePlayerPlanningSnapshot;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.SharedMemoryPort.DepartureState;
import com.aria.companion.protocol.SharedMemoryPort.ScopeSnapshot;
import com.aria.companion.protocol.SharedMemoryPort.TurnCommitInput;
import com.aria.companion.protocol.SharedMemoryPort.TurnMemoryContext;
import com.aria.companion.protocol.SharedMemoryPort.TurnUndoToken;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Wave4BMemoryAndFilterTest {

    private static final long BASE_MS = 1_765_800_000_000L;
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(BASE_MS), ZoneOffset.UTC);

    @TempDir
    Path tempDir;

    @Test
    void sharedMemoryClearScopeIsolatesAndBlocksStaleRollbackAcrossClear() throws Exception {
        FileSharedMemoryStore store = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("shared"));
        assertFalse(SharedMemoryPort.NONE.clearScope(new SessionContext("s", "save-1", "p1"), "aria"));
        assertFalse(store.clearScope(null, "aria"));
        assertFalse(store.clearScope(new SessionContext("s", "  ", "p1"), "aria"));
        assertFalse(store.clearScope(new SessionContext("s", "save-1", ""), "aria"));

        SessionContext s = new SessionContext("s1", "save-1", "p1");
        SessionContext otherPlayer = new SessionContext("s2", "save-1", "p2");
        SessionContext otherSave = new SessionContext("s3", "save-2", "p1");

        // Seed target scope: plan, withdrawal (removedEntries), departure + reunion (prevDeparture), respawn, pending proposal.
        TurnUndoToken addToken = store.commitTurn(commit(
                s, "aria", "r1", "说定了，等把水车装好就去松针灯塔。", followCtx(100L, BASE_MS + 100L), BASE_MS + 100L));
        TurnUndoToken withdrawToken = store.commitTurn(commit(
                s, "aria", "r2", "算了，松针灯塔不去了，取消这个计划。", followCtx(200L, BASE_MS + 200L), BASE_MS + 200L));
        store.commitTurn(commit(
                s, "aria", "r3", "说定了，等把码头修好就去白桦灯台。", followCtx(250L, BASE_MS + 250L), BASE_MS + 250L));
        assertTrue(store.recordDepartureIfAbsent(s, "aria", List.of("minecraft:torch"), "去东岸", 300L, BASE_MS + 300L));
        TurnUndoToken reunionToken = store.commitTurn(commit(
                s, "aria", "r4", "我回来了。", followCtx(400L, BASE_MS + 400L), BASE_MS + 400L));
        assertTrue(store.recordDepartureIfAbsent(s, "aria", List.of("minecraft:bread"), "去南谷", 450L, BASE_MS + 450L));
        store.recordWitnessedRespawn(s, "aria", 460L, BASE_MS + 460L);
        TurnUndoToken firstProposal = store.commitTurn(commit(
                s, "aria", "r5", "要不我们下次去霜峰哨塔，怎么样？", followCtx(500L, BASE_MS + 500L), BASE_MS + 500L));
        assertTrue(firstProposal.pendingProposalChanged(), "Expected proposal to be recorded");
        assertNotNull(firstProposal.nextPendingProposal());
        TurnUndoToken decay1 = store.commitTurn(commit(
                s, "aria", "r6a", "今天天气不错。", followCtx(510L, BASE_MS + 510L), BASE_MS + 510L));
        assertTrue(decay1.pendingProposalChanged());
        TurnUndoToken expiredProposalToken = store.commitTurn(commit(
                s, "aria", "r6b", "风也有点凉。", followCtx(515L, BASE_MS + 515L), BASE_MS + 515L));
        assertTrue(expiredProposalToken.pendingProposalChanged());
        assertNotNull(expiredProposalToken.previousPendingProposal());
        assertNull(expiredProposalToken.nextPendingProposal());
        // Leave a live pending proposal at clearScope time so we also verify clearScope removes it.
        TurnUndoToken liveProposal = store.commitTurn(commit(
                s, "aria", "r6c", "要不我们下次去银杉望楼，怎么样？", followCtx(518L, BASE_MS + 518L), BASE_MS + 518L));
        assertTrue(liveProposal.pendingProposalChanged());
        assertNotNull(liveProposal.nextPendingProposal());
        assertTrue(store.recordDepartureIfAbsent(s, "aria", List.of("minecraft:bread"), "去北岭", 520L, BASE_MS + 520L));

        // Seed sibling scopes that must stay untouched.
        store.commitTurn(commit(s, "ember", "e1", "说定了，等铁够了就去熔岩锻炉。", followCtx(100L, BASE_MS), BASE_MS));
        store.commitTurn(commit(otherPlayer, "aria", "p1", "说定了，等桥好了就去石桥镇。", followCtx(100L, BASE_MS), BASE_MS));
        store.commitTurn(commit(otherSave, "aria", "v1", "说定了，等船好了就去雾港。", followCtx(100L, BASE_MS), BASE_MS));

        Path ariaFile = store.storageFileFor("save-1", "p1", "aria").orElseThrow();
        assertTrue(Files.isRegularFile(ariaFile));

        assertTrue(store.clearScope(s, "aria"));
        assertFalse(Files.exists(ariaFile));
        ScopeSnapshot cleared = store.loadSnapshot(s, "aria");
        assertTrue(cleared.entries().isEmpty());
        assertEquals(0, cleared.witnessedRespawnCount());
        assertNull(cleared.activeDeparture());

        // Live pre-clear proposal was removed by clearScope; confirming right after clear creates nothing.
        store.commitTurn(commit(s, "aria", "r7a", "好，就这么定了。", followCtx(590L, BASE_MS + 590L), BASE_MS + 590L));
        assertTrue(store.loadSnapshot(s, "aria").entries().isEmpty(),
                "clearScope must drop live pending proposal");

        // Stale rollbacks (add, withdrawal with removedEntries, reunion with prevDeparture, expired pending proposal) are no-ops.
        store.rollbackTurn(addToken);
        store.rollbackTurn(withdrawToken);
        store.rollbackTurn(reunionToken);
        store.rollbackTurn(expiredProposalToken);
        assertFalse(Files.exists(ariaFile));
        ScopeSnapshot afterStale = store.loadSnapshot(s, "aria");
        assertTrue(afterStale.entries().isEmpty());
        assertNull(afterStale.activeDeparture());

        // Confirming a bare "好，就这么定了" must NOT commit the rolled-back pre-clear pending proposal.
        store.commitTurn(commit(s, "aria", "r7", "好，就这么定了。", followCtx(600L, BASE_MS + 600L), BASE_MS + 600L));
        assertTrue(store.loadSnapshot(s, "aria").entries().isEmpty(),
                "Stale rollbackTurn must not resurrect expired pre-clear pending proposal");

        // activeDepartureCache was cleared, so a new departure can be recorded immediately.
        assertTrue(store.recordDepartureIfAbsent(s, "aria", List.of("minecraft:apple"), "新出发", 700L, BASE_MS + 700L));
        assertEquals("新出发", store.loadSnapshot(s, "aria").activeDeparture().departureNote());

        // Post-clear durable rollback AND pending-proposal-only rollback (revision == clearedAt) still work.
        assertTrue(store.clearScope(s, "aria"));
        TurnUndoToken postProposal = store.commitTurn(commit(
                s, "aria", "r8", "要不我们下次去青苔石塔，怎么样？", followCtx(800L, BASE_MS + 800L), BASE_MS + 800L));
        assertFalse(postProposal.durableChanged());
        assertTrue(postProposal.pendingProposalChanged(), "Expected post-clear proposal token");
        assertNotNull(postProposal.nextPendingProposal());
        store.rollbackTurn(postProposal);
        store.commitTurn(commit(s, "aria", "r9", "好，就这么定了。", followCtx(810L, BASE_MS + 810L), BASE_MS + 810L));
        assertTrue(store.loadSnapshot(s, "aria").entries().isEmpty(),
                "Post-clear pending-proposal-only rollback must clear the pending proposal");

        // Positive control: the same proposal phrasing commits when confirmed without rollback.
        TurnUndoToken confirmable = store.commitTurn(commit(
                s, "aria", "r9b", "要不我们下次去青苔石塔，怎么样？", followCtx(820L, BASE_MS + 820L), BASE_MS + 820L));
        assertTrue(confirmable.pendingProposalChanged());
        store.commitTurn(commit(s, "aria", "r9c", "好，就这么定了。", followCtx(830L, BASE_MS + 830L), BASE_MS + 830L));
        assertEquals(1, store.loadSnapshot(s, "aria").entries().size());
        assertTrue(store.clearScope(s, "aria"));

        TurnUndoToken postDurable = store.commitTurn(commit(
                s, "aria", "r10", "说定了，等把高炉搭好就去赤岩哨所。", followCtx(900L, BASE_MS + 900L), BASE_MS + 900L));
        assertEquals(1, store.loadSnapshot(s, "aria").entries().size());
        store.rollbackTurn(postDurable);
        assertTrue(store.loadSnapshot(s, "aria").entries().isEmpty());
        assertFalse(Files.exists(ariaFile));

        // Sibling scopes remain intact.
        assertEquals(1, store.loadSnapshot(s, "ember").entries().size());
        assertEquals(1, store.loadSnapshot(otherPlayer, "aria").entries().size());
        assertEquals(1, store.loadSnapshot(otherSave, "aria").entries().size());

        // I/O failure (non-empty directory at target file path) returns false cleanly.
        Files.createDirectories(ariaFile);
        Files.writeString(ariaFile.resolve("blocker.txt"), "x", StandardCharsets.UTF_8);
        assertFalse(store.clearScope(s, "aria"));

        // In-memory store also clears cleanly.
        FileSharedMemoryStore mem = FileSharedMemoryStore.inMemory();
        mem.recordWitnessedRespawn(s, "aria", 10L, BASE_MS);
        assertTrue(mem.clearScope(s, "aria"));
        assertEquals(0, mem.loadSnapshot(s, "aria").witnessedRespawnCount());
    }

    @Test
    void planningMemoryClearScopePreservesSharedHomeAndIsolatesScopes() throws Exception {
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir.resolve("planning"), FIXED_CLOCK);
        assertFalse(store.clearScope(null, "aria"));
        assertFalse(store.clearScope(new SessionContext("s", "", "p1"), "aria"));
        assertFalse(store.clearScope(new SessionContext("s", "save-1", " "), "aria"));

        SessionContext s = new SessionContext("s1", "save-1", "p1");
        SessionContext otherPlayer = new SessionContext("s2", "save-1", "p2");
        SessionContext otherSave = new SessionContext("s3", "save-2", "p1");

        // Seed aria with goal, preferences, ephemeral proposal, and shared home.
        assertTrue(store.applyGuardedMutation(
                s, "aria", PendingMemoryMutation.confirmSelectedGoal(s, "g1", goal("g-aria", "做铁盾"), false), true)
                .applied());
        assertTrue(store.applyGuardedMutation(s, "aria", prefMutation(s, "aria", "优先探索"), true).applied());
        assertTrue(store.applyGuardedMutation(
                s, "aria", PendingMemoryMutation.sessionProposalsOnly(s, "pr-a", proposals(s, "r-a")), true).applied());
        HomeCoordinate home = new HomeCoordinate("minecraft:overworld", 128, 72, -256);
        store.setHome(s, home);

        // Seed ember, other player, and other save.
        assertTrue(store.applyGuardedMutation(
                s, "ember", PendingMemoryMutation.confirmSelectedGoal(s, "g2", goal("g-ember", "做高炉"), false), true)
                .applied());
        assertTrue(store.applyGuardedMutation(
                s, "ember", PendingMemoryMutation.sessionProposalsOnly(s, "pr-e", proposals(s, "r-e")), true).applied());
        assertTrue(store.applyGuardedMutation(
                otherPlayer, "aria",
                PendingMemoryMutation.confirmSelectedGoal(otherPlayer, "g3", goal("g-p2", "做水车"), false), true)
                .applied());
        assertTrue(store.applyGuardedMutation(
                otherSave, "aria",
                PendingMemoryMutation.confirmSelectedGoal(otherSave, "g4", goal("g-s2", "做木船"), false), true)
                .applied());

        Path ariaFile = store.storageFileFor(s, "aria").orElseThrow();
        Path emberFile = store.storageFileFor(s, "ember").orElseThrow();
        assertTrue(Files.isRegularFile(ariaFile));
        assertTrue(Files.isRegularFile(emberFile));

        // Clearing aria removes goals/prefs/proposals while keeping the file and shared home intact.
        assertTrue(store.clearScope(s, "aria"));
        assertTrue(Files.isRegularFile(ariaFile), "aria file must be rewritten to preserve shared home");
        assertTrue(store.getSessionProposals(s, "aria").isEmpty());
        SavePlayerPlanningSnapshot ariaAfter = store.loadSnapshot(s, "aria");
        assertTrue(ariaAfter.persistedGoals().isEmpty());
        assertTrue(ariaAfter.preferences().statedPreferences().isEmpty());
        assertNull(ariaAfter.preferences().timeLimitMinutes());
        assertEquals(home, store.getHome(s).orElseThrow());

        // Reopened store still sees shared home and empty aria goals.
        FilePlanningMemoryStore reopened = new FilePlanningMemoryStore(tempDir.resolve("planning"), FIXED_CLOCK);
        assertEquals(home, reopened.getHome(s).orElseThrow());
        assertTrue(reopened.loadSnapshot(s, "aria").persistedGoals().isEmpty());

        // Siblings remain untouched.
        assertEquals(1, store.loadSnapshot(s, "ember").persistedGoals().size());
        assertTrue(store.getSessionProposals(s, "ember").isPresent());
        assertEquals(1, store.loadSnapshot(otherPlayer, "aria").persistedGoals().size());
        assertEquals(1, store.loadSnapshot(otherSave, "aria").persistedGoals().size());

        // Clearing ember (no homeOrNull) deletes ember's file and preserves aria's shared home.
        assertTrue(store.clearScope(s, "ember"));
        assertFalse(Files.exists(emberFile));
        assertTrue(store.loadSnapshot(s, "ember").persistedGoals().isEmpty());
        assertTrue(store.getSessionProposals(s, "ember").isEmpty());
        assertEquals(home, store.getHome(s).orElseThrow());

        // In-memory store removes entry when homeOrNull == null and preserves home when set.
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();
        assertTrue(mem.applyGuardedMutation(
                s, "aria", PendingMemoryMutation.confirmSelectedGoal(s, "gm", goal("g-m", "做火把"), false), true)
                .applied());
        assertTrue(mem.clearScope(s, "aria"));
        assertTrue(mem.loadSnapshot(s, "aria").persistedGoals().isEmpty());
        mem.setHome(s, home);
        assertTrue(mem.applyGuardedMutation(
                s, "aria", PendingMemoryMutation.confirmSelectedGoal(s, "gm2", goal("g-m2", "做水桶"), false), true)
                .applied());
        assertTrue(mem.clearScope(s, "aria"));
        assertTrue(mem.loadSnapshot(s, "aria").persistedGoals().isEmpty());
        assertEquals(home, mem.getHome(s).orElseThrow());

        // Failure paths: non-empty directories at aria/ember return false without quarantining.
        Path errDir = tempDir.resolve("planning-err");
        Files.createDirectories(errDir);
        FilePlanningMemoryStore errStore = new FilePlanningMemoryStore(errDir, FIXED_CLOCK);
        SessionContext se = new SessionContext("se", "save-err", "p-err");
        for (String comp : List.of("aria", "ember")) {
            Path target = errStore.storageFileFor(se, comp).orElseThrow();
            Files.createDirectories(target);
            Files.writeString(target.resolve("blocker.txt"), "x", StandardCharsets.UTF_8);
            assertFalse(errStore.clearScope(se, comp), "Expected false for non-empty dir: " + comp);
            assertTrue(Files.isDirectory(target), "Directory must not be moved/quarantined: " + comp);
            Files.delete(target.resolve("blocker.txt"));
            Files.delete(target);
        }

        // Corrupt aria/ember JSON files are deleted directly without leaving .corrupt-* files.
        for (String comp : List.of("aria", "ember")) {
            Path target = errStore.storageFileFor(se, comp).orElseThrow();
            Files.writeString(target, "{not valid json", StandardCharsets.UTF_8);
            assertTrue(errStore.clearScope(se, comp), "Expected corrupt file deleted: " + comp);
            assertFalse(Files.exists(target));
        }

        // Unreadable aria file returns false without quarantining and keeps shared home intact (when non-root).
        errStore.setHome(se, home);
        Path unreadableAria = errStore.storageFileFor(se, "aria").orElseThrow();
        if (unreadableAria.toFile().setReadable(false, false) && !Files.isReadable(unreadableAria)) {
            try {
                assertFalse(errStore.clearScope(se, "aria"), "Unreadable aria file must fail closed");
                assertTrue(Files.isRegularFile(unreadableAria), "Unreadable aria file must not be quarantined");
            } finally {
                unreadableAria.toFile().setReadable(true, false);
            }
            assertEquals(home, errStore.getHome(se).orElseThrow());
        } else {
            unreadableAria.toFile().setReadable(true, false);
        }

        try (Stream<Path> files = Files.list(errDir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().contains(".corrupt-")),
                    "clearScope must never create .corrupt-* quarantine files");
        }
    }

    @Test
    void scopedMemoryExporterWritesSafeRedactedValidJsonWithoutHomeOrProposals() throws Exception {
        Path exportDir = tempDir.resolve("exports");
        assertThrows(IllegalArgumentException.class, () ->
                ScopedMemoryExporter.export(exportDir, new SessionContext("s", " ", "p1"), "aria", null, null));
        assertThrows(IllegalArgumentException.class, () ->
                ScopedMemoryExporter.export(exportDir, new SessionContext("s", "save", ""), "aria", null, null));

        SessionContext traversal = new SessionContext("s1", "../../etc/passwd", "player-1");
        Instant ts = Instant.parse("2026-12-20T12:34:56.789Z");

        SharedMemoryEntry entry = new SharedMemoryEntry(
                "m-1",
                SharedMemoryEntry.Kind.AGREED_PLAN,
                "去灯塔 sk-1234567890abcdefghijklmnop https://user\"quote:supersecret@example.com/x",
                "水车修好",
                MemoryAttribution.PLAYER_REPORTED,
                "",
                3L,
                BASE_MS,
                true);
        ScopeSnapshot sharedSnap = new ScopeSnapshot(
                traversal.saveId(), traversal.playerUuid(), "aria", 2,
                new DepartureState(List.of("minecraft:torch", "minecraft:bread"), "去北岸 sk-abcdef1234567890abcdef", 2L, BASE_MS),
                List.of(entry), BASE_MS, false, "");

        PlayerPreferenceProfile prefs = new PlayerPreferenceProfile(
                "aria", 30, List.of("偏好探索 https://a\"b:secretpass@example.org"),
                List.of(new PlayerPreferenceProfile.RejectedSuggestionRecord("建大厂", "太累", "r-1", BASE_MS)),
                List.of(new PlayerPreferenceProfile.FamiliarityEntry("create", "unfamiliar", "player_stated")),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        SavePlayerPlanningSnapshot planningSnap = new SavePlayerPlanningSnapshot(
                traversal.saveId(), traversal.playerUuid(), prefs,
                List.of(goal("g-1", "制作盾牌 sk-999988887777666655554444")),
                proposals(traversal, "ephemeral-secret-proposal"),
                new HomeCoordinate("minecraft:overworld", 7777, 88, -9999),
                false, "");

        ScopedMemoryExporter.ExportResult result =
                ScopedMemoryExporter.export(exportDir, traversal, "aria", sharedSnap, planningSnap, ts);

        assertTrue(result.fileName().matches("aria-memory-aria-[0-9a-f]{8}-20261220-123456-789\\.json"),
                "Unexpected filename: " + result.fileName());
        assertEquals(exportDir.toAbsolutePath().normalize(), result.filePath().getParent());
        assertEquals(".aria_runtime/exports/" + result.fileName(), result.relativePath());
        assertFalse(Path.of(result.relativePath()).isAbsolute());

        String raw = Files.readString(result.filePath(), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
        assertEquals(
                Set.of("schema_version", "exported_at_utc", "save_id", "player_uuid",
                        "companion_id", "shared_memory", "planning_memory"),
                root.keySet());
        assertEquals(1, root.get("schema_version").getAsInt());
        assertEquals("aria", root.get("companion_id").getAsString());

        JsonObject sharedObj = root.getAsJsonObject("shared_memory");
        assertEquals(2, sharedObj.get("witnessed_respawn_count").getAsInt());
        assertEquals(2, sharedObj.getAsJsonObject("active_departure").get("known_item_count").getAsInt());
        assertEquals(1, sharedObj.getAsJsonArray("entries").size());

        JsonObject planObj = root.getAsJsonObject("planning_memory");
        assertEquals(Set.of("preferences", "persisted_goals"), planObj.keySet());
        assertEquals(1, planObj.getAsJsonArray("persisted_goals").size());

        // Zero secrets, zero home coordinates, zero ephemeral proposals.
        assertFalse(raw.contains("sk-1234567890"));
        assertFalse(raw.contains("sk-abcdef1234"));
        assertFalse(raw.contains("sk-9999888877"));
        assertFalse(raw.contains("supersecret"));
        assertFalse(raw.contains("secretpass"));
        assertFalse(raw.contains("7777"));
        assertFalse(raw.contains("-9999"));
        assertFalse(raw.contains("ephemeral-secret-proposal"));

        // Export without active departure omits active_departure and leaves zero .tmp. files.
        ScopedMemoryExporter.ExportResult emptyRes = ScopedMemoryExporter.export(
                exportDir, new SessionContext("s2", "save-clean", "p1"), "ember",
                null, null, ts.plusMillis(1));
        JsonObject emptyRoot = JsonParser.parseString(
                Files.readString(emptyRes.filePath(), StandardCharsets.UTF_8)).getAsJsonObject();
        assertFalse(emptyRoot.getAsJsonObject("shared_memory").has("active_departure"));

        // Failed Files.move (non-empty directory at exact target path) throws IOException and cleans up .tmp. file.
        Instant failTs = ts.plusMillis(2);
        String blockedName = ScopedMemoryExporter.buildFileName("aria", "save-blocked", failTs);
        Path blockedTarget = exportDir.resolve(blockedName);
        Files.createDirectories(blockedTarget);
        Files.writeString(blockedTarget.resolve("keep.txt"), "x", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> ScopedMemoryExporter.export(
                exportDir, new SessionContext("s3", "save-blocked", "p1"), "aria", null, null, failTs));

        try (Stream<Path> files = Files.list(exportDir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().contains(".tmp.")));
        }
    }

    @Test
    void mergedItemObservedAndDepartureSnapshotGovernUnseenItem() {
        long departMs = BASE_MS + 10_000L;
        long reunionMs = BASE_MS + 50_000L;
        HeldItemSnapshot relic = HeldItemSnapshot.of("mist_mod:tide_compass", "潮汐罗盘", 1, 0, 0, List.of(), Map.of());
        HeldItemSnapshot emberOnlyRelic = HeldItemSnapshot.of("mist_mod:ember_bell", "余烬铃", 1, 0, 0, List.of(), Map.of());

        ExplorationObservation mergedReunionObs = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED, "mist_mod:tide_compass", "潮汐罗盘", "mist_mod",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED, VisibilityLevel.PUBLIC,
                departMs - 5_000L, reunionMs, 2, "", MemoryAttribution.WITNESSED_JOINTLY, "aria");
        ExplorationObservation strictlyBeforeObs = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED, "mist_mod:tide_compass", "潮汐罗盘", "mist_mod",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED, VisibilityLevel.PUBLIC,
                departMs - 5_000L, departMs - 1_000L, 2, "", MemoryAttribution.WITNESSED_JOINTLY, "aria");

        // (i) Merged row (first < depart, last == reunion) NOT in knownItemIds -> flagged UNSEEN_ITEM.
        FileSharedMemoryStore store1 = FileSharedMemoryStore.inMemory();
        SessionContext s1 = new SessionContext("s1", "save-m1", "p1");
        assertTrue(store1.recordDepartureIfAbsent(s1, "aria", List.of("minecraft:bread"), "外出", 0L, departMs));
        TurnMemoryContext mergedPrep = store1.prepareTurn(
                s1, "aria", "我回来了。",
                modeCtx("FOLLOW", relic, List.of("mist_mod:tide_compass"), 24_000L, reunionMs),
                List.of(mergedReunionObs), reunionMs);
        assertTrue(mergedPrep.recalledMemories().stream().anyMatch(e ->
                e.kind() == SharedMemoryEntry.Kind.UNSEEN_ITEM && "mist_mod:tide_compass".equals(e.itemId())));

        // (iii) Strictly pre-departure (lastObservedAtMs < departMs) -> NOT flagged UNSEEN_ITEM.
        TurnMemoryContext beforePrep = store1.prepareTurn(
                s1, "aria", "我回来了。",
                modeCtx("FOLLOW", relic, List.of("mist_mod:tide_compass"), 24_000L, reunionMs),
                List.of(strictlyBeforeObs), reunionMs);
        assertTrue(beforePrep.recalledMemories().stream()
                .noneMatch(e -> e.kind() == SharedMemoryEntry.Kind.UNSEEN_ITEM));

        // (ii-a) commitTurn in STAY snapshots Aria-witnessed ITEM_OBSERVED (not Ember-only) into knownItemIds.
        FileSharedMemoryStore store2 = FileSharedMemoryStore.inMemory();
        SessionContext s2 = new SessionContext("s2", "save-m2", "p1");
        ExplorationObservation emberObs = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED, "mist_mod:ember_bell", "余烬铃", "mist_mod",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED, VisibilityLevel.PUBLIC,
                departMs - 5_000L, departMs - 2_000L, 1, "", MemoryAttribution.WITNESSED_JOINTLY, "ember");
        store2.commitTurn(new TurnCommitInput(
                s2, "aria", "d1", "你先留在这儿等我，我去看看。",
                modeCtx("STAY", null, List.of("minecraft:bread"), 0L, departMs),
                List.of(strictlyBeforeObs, emberObs), List.of(), false, departMs));
        DepartureState dep = store2.loadSnapshot(s2, "aria").activeDeparture();
        assertNotNull(dep);
        assertTrue(dep.knownItemIds().contains("mist_mod:tide_compass"));
        assertFalse(dep.knownItemIds().contains("mist_mod:ember_bell"));

        TurnMemoryContext knownAtReunion = store2.prepareTurn(
                s2, "aria", "我回来了。",
                modeCtx("FOLLOW", relic, List.of("mist_mod:tide_compass"), 24_000L, reunionMs),
                List.of(mergedReunionObs), reunionMs);
        assertTrue(knownAtReunion.recalledMemories().stream()
                .noneMatch(e -> e.kind() == SharedMemoryEntry.Kind.UNSEEN_ITEM));

        ExplorationObservation emberMergedAtReunion = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED, "mist_mod:ember_bell", "余烬铃", "mist_mod",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED, VisibilityLevel.PUBLIC,
                departMs - 5_000L, reunionMs, 2, "", MemoryAttribution.WITNESSED_JOINTLY, "aria");
        TurnMemoryContext emberUnseen = store2.prepareTurn(
                s2, "aria", "我回来了。",
                modeCtx("FOLLOW", emberOnlyRelic, List.of("mist_mod:ember_bell"), 24_000L, reunionMs),
                List.of(emberMergedAtReunion), reunionMs);
        assertTrue(emberUnseen.recalledMemories().stream().anyMatch(e ->
                e.kind() == SharedMemoryEntry.Kind.UNSEEN_ITEM && "mist_mod:ember_bell".equals(e.itemId())));

        // (ii-b) recordDepartureIfAbsent with snapshotted item also suppresses UNSEEN_ITEM on re-observation.
        FileSharedMemoryStore store3 = FileSharedMemoryStore.inMemory();
        SessionContext s3 = new SessionContext("s3", "save-m3", "p1");
        assertTrue(store3.recordDepartureIfAbsent(
                s3, "aria", List.of("minecraft:bread", "mist_mod:tide_compass"), "外出", 0L, departMs));
        TurnMemoryContext knownViaRecord = store3.prepareTurn(
                s3, "aria", "我回来了。",
                modeCtx("FOLLOW", relic, List.of("mist_mod:tide_compass"), 24_000L, reunionMs),
                List.of(mergedReunionObs), reunionMs);
        assertTrue(knownViaRecord.recalledMemories().stream()
                .noneMatch(e -> e.kind() == SharedMemoryEntry.Kind.UNSEEN_ITEM));
    }

    @Test
    void privacyFilterAndExtractorP3Regressions() {
        // Nested coordinate revealed after first scrub is also scrubbed.
        String nested = SharedMemoryPrivacyFilter.sanitizeForStorage("去 1200 (1, 2, 3) 64 -3400 附近", 240);
        assertEquals("去 附近", nested);

        // >240-char coord-split phone number is rejected BEFORE truncation.
        String longSplitPhone = "去北边看风景".repeat(45) + " 联系 13800 (1, 2, 3) 138000";
        assertTrue(longSplitPhone.length() > 240);
        assertEquals("", SharedMemoryPrivacyFilter.sanitizeForStorage(longSplitPhone, 240));
        assertTrue(SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent(longSplitPhone));

        // Axis coordinates without separators.
        assertEquals("去 附近", SharedMemoryPrivacyFilter.sanitizeForStorage("去 x=1200y=64z=-3400 附近", 240));
        assertEquals("去 附近", SharedMemoryPrivacyFilter.sanitizeForStorage("去 x=1200z=-3400 附近", 240));

        // Non-breaking / figure / narrow spaces and U+180E / U+034F zero-width characters.
        assertTrue(SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent("13800\u00A0138000"));
        assertTrue(SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent("13800\u2007138000"));
        assertTrue(SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent("13800\u202F138000"));
        assertTrue(SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent("13800\u180E138000"));
        assertTrue(SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent("13800\u034F138000"));

        // TRAILING_QUESTION_EN strips trailing clauses with words after the alternation.
        String p1 = SharedMemoryExtractor.extractProposal("Let's visit the pine lighthouse, would you like to go?");
        assertEquals("Let's visit the pine lighthouse", p1);
        String p2 = SharedMemoryExtractor.extractProposal("Let's visit the pine lighthouse, sound good to you?");
        assertEquals("Let's visit the pine lighthouse", p2);
        String p3 = SharedMemoryExtractor.extractProposal("Let's go to the market and buy sound goods");
        assertEquals("Let's go to the market and buy sound goods", p3);

        // No catastrophic backtracking on 20k-char adversarial inputs.
        String adv = "Let's visit the tower" + ", would you like to ".repeat(1_000) + "!";
        assertTrue(adv.length() >= 20_000);
        long startNs = System.nanoTime();
        SharedMemoryExtractor.extractProposal(adv);
        SharedMemoryExtractor.extractProposal("Let's visit " + "a".repeat(20_000) + ", sound good " + "b".repeat(500) + ".");
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertTrue(elapsedMs < 500L, "Expected fast extraction on 20k-char input, took " + elapsedMs + " ms");
    }

    private static PersistedGoalRecord goal(String id, String title) {
        return new PersistedGoalRecord(
                id, "route-" + id, title, PlanningGoalStatus.ACCEPTED, true,
                "理由", List.of("ev-1"), List.of(), List.of(), "下一步", "", BASE_MS, BASE_MS);
    }

    private static PendingMemoryMutation prefMutation(SessionContext s, String companionId, String pref) {
        PlayerPreferenceProfile profile = new PlayerPreferenceProfile(
                companionId, 25, List.of(pref), List.of(), List.of(),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        return new PendingMemoryMutation(
                s.sessionId(), s.saveId(), s.playerUuid(), "req-pref", false, null,
                PlanningGoalAction.NONE, null, false, "", "", null, profile, true);
    }

    private static SessionProposalState proposals(SessionContext s, String routeId) {
        PlannedRouteCandidate candidate = new PlannedRouteCandidate(
                routeId, 1, "临时方案-" + routeId, "survival", "理由", "低风险",
                List.of("minecraft:shield"), List.of(), List.of(), "下一步",
                RouteFeasibilityState.craftableVerified(false), List.of("ev-1"), 10, true, "");
        return new SessionProposalState(s.sessionId(), s.saveId(), s.playerUuid(), "req-p", BASE_MS, List.of(candidate));
    }

    private static TurnCommitInput commit(
            SessionContext s, String companion, String reqId, String msg, TurnGameContextCapture ctx, long nowMs) {
        return new TurnCommitInput(s, companion, reqId, msg, ctx, List.of(), List.of(), false, nowMs);
    }

    private static TurnGameContextCapture followCtx(long gameTimeTicks, long nowMs) {
        return modeCtx("FOLLOW", null, List.of(), gameTimeTicks, nowMs);
    }

    private static TurnGameContextCapture modeCtx(
            String mode, HeldItemSnapshot held, List<String> carriedIds, long gameTimeTicks, long nowMs) {
        MainHandCaptureResult mh = held == null
                ? MainHandCaptureResult.empty("minecraft:overworld", nowMs)
                : MainHandCaptureResult.of(held, "minecraft:overworld", nowMs);
        List<ItemStackData> carried = carriedIds.stream()
                .map(id -> ItemStackData.of(id, id, 1, 0, 0, List.of(), Map.of()))
                .toList();
        return new TurnGameContextCapture(
                mh, null, List.of(), carried, EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null,
                nowMs, "minecraft:overworld", List.of())
                .withWorldClockAndMode(gameTimeTicks, mode);
    }
}
