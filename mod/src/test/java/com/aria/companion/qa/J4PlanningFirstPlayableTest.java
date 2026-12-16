package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.PlanningSnapshotInput;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ObservedContainerRecord;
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
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Independent QA L2 end-to-end and adversarial black-box suite for Aria J4 First-Playable
 * Dynamic Adventure Planning &amp; Goal Memory ({@code a-planning/first-playable}).
 *
 * <p>Test boundaries are explicitly separated:
 * <ul>
 *   <li><b>Section A (Deterministic Pure-Java Logic)</b>: Exercises {@link LocalModpackKnowledgeService},
 *       {@link SaveScopedInventoryService}, {@link DefaultInformationVisibilityPolicy},
 *       {@link DefaultTurnEvidenceProvider}, {@link FilePlanningMemoryStore}, and
 *       {@link AdventurePlanningService} directly with zero model/HTTP boundary mocks.</li>
 *   <li><b>Section B (Transparent Loopback Mock-Model HTTP Boundary)</b>: Exercises the full
 *       {@link McRegistrationHooks} + {@link AriaBridgeService} + {@link JavaTurnRuntime} +
 *       {@code OpenAiCompatibleCloudProvider} + {@code PlanningOutputVerifier} + {@link DialogueViewState}
 *       stack against an ephemeral {@code 127.0.0.1} mock OpenAI server only (zero live cloud keys;
 *       never claims live cloud LLM prose quality is proven).</li>
 * </ul>
 */
class J4PlanningFirstPlayableTest {

    @TempDir
    Path tempDir;

    private final List<AriaBridgeService> managedBridges = new ArrayList<>();
    private final List<CloudConfigManager> managedConfigManagers = new ArrayList<>();
    private final List<LocalModpackKnowledgeService> managedKnowledgeServices = new ArrayList<>();
    private final List<JavaTurnRuntime> managedRuntimes = new ArrayList<>();
    private final List<LoopbackMockOpenAiServer> managedServers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService bridge : managedBridges) {
            try {
                bridge.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup across isolated QA tests.
            }
        }
        managedBridges.clear();
        for (JavaTurnRuntime runtime : managedRuntimes) {
            try {
                runtime.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        managedRuntimes.clear();
        for (CloudConfigManager manager : managedConfigManagers) {
            try {
                manager.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        managedConfigManagers.clear();
        for (LocalModpackKnowledgeService service : managedKnowledgeServices) {
            try {
                service.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        managedKnowledgeServices.clear();
        for (LoopbackMockOpenAiServer server : managedServers) {
            try {
                server.close();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        managedServers.clear();
    }

    // =========================================================================
    // SECTION A: DETERMINISTIC PURE-JAVA LOGIC TESTS (ZERO MODEL / ZERO HTTP)
    // =========================================================================

    @Test
    void deterministicRawLootFirstPlayableSliceSelectionRestartAndMachineReplan() {
        Path memoryDir = tempDir.resolve("mem-first-playable-det");
        long now = 1_765_900_000_000L;

        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));

        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memory = new FilePlanningMemoryStore(memoryDir);
        AdventurePlanningService planner = new AdventurePlanningService(knowledge, inventory, visibility, memory);

        SessionContext session1 = new SessionContext("sess-j4-1", "save-j4-alpha", "player-j4-001");

        // Record a previously opened home loot chest (HISTORICAL_OBSERVATION, not currently open).
        ContainerIdentity homeChest = ContainerIdentity.single(
                session1.saveId(), session1.playerUuid(),
                "minecraft:overworld", 48, 68, -112, "minecraft:chest", "营地战利品箱");
        inventory.recordContainerObservation(
                session1,
                ObservedContainerRecord.historical(
                        homeChest,
                        now - 300_000L,
                        List.of(
                                ItemStackData.of("farmersdelight:cooking_pot", "厨锅", 1, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("minecraft:beef", "生牛肉", 5, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("minecraft:carrot", "胡萝卜", 4, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("minecraft:potato", "马铃薯", 4, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("artifacts:running_shoes", "跑鞋", 1, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("create:depot", "置物台", 1, 0, 0, List.of(), Map.of()))));

        // Raw dungeon loot in player's carried inventory (NO pre-filled routes!).
        List<ItemStackData> carriedTurn1 = List.of(
                ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:copper_ingot", "铜锭", 3, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 8, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:bowl", "碗", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:coal", "煤炭", 6, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:bread", "面包", 3, 0, 0, List.of(), Map.of()));
        TurnGameContextCapture captureTurn1 = buildCarriedCapture(
                HeldItemSnapshot.of("minecraft:iron_pickaxe", "铁镐", 1, 60, 250, List.of(), Map.of()),
                carriedTurn1,
                now);

        // Turn 1: Open-ended dungeon loot question.
        String q1 = "刷完地牢后，我现在能干嘛？";
        KnowledgeEvidenceBundle kb1 = evidenceProvider.resolveEvidence(session1, q1, captureTurn1);
        PlanningTurnBundle turn1 = planner.preparePlanningTurn("req-t1", session1, q1, captureTurn1, kb1);

        assertTrue(turn1.planningActive(), "Open-ended loot ask must activate planning");
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, turn1.goalAction(), "Turn 1 must only propose");
        assertNull(turn1.persistedGoalId(), "Turn 1 must never persist a goal");
        assertFalse(turn1.proposedRoutes().isEmpty(), "Raw loot must synthesize at least 1 route");
        assertTrue(turn1.proposedRoutes().size() <= 3, "Routes must be capped at 3");
        assertTrue(turn1.proposedRoutes().size() >= 2, "Rich dungeon loot should yield at least 2 distinct routes");
        assertFalse(turn1.citedEvidenceIds().isEmpty(), "Routes must cite active visible evidence");
        assertFalse(turn1.immediateVerifiableStep().isBlank(), "Must include one immediate verifiable step");
        assertTrue(turn1.inventoryAccounting().stream().allMatch(row -> row.countedAccessible() == null),
                "No open VERIFIED_CONTAINER -> countedAccessible must stay null");
        for (PlannedRouteCandidate route : turn1.proposedRoutes()) {
            assertFalse(route.dailyGameplayBenefit().isBlank(), "Daily gameplay benefit must be present");
            assertFalse(route.immediateVerifiableStep().isBlank(), "Route must have verifiable step");
        }
        assertNotNull(turn1.pendingMutation(), "Turn 1 should carry session-only proposal mutation");
        assertFalse(turn1.pendingMutation().hasDurableMutation(), "Turn 1 must not trigger durable disk write");

        PlanningMemoryPort.MemoryMutationOutcome m1 =
                memory.applyGuardedMutation(session1, turn1.pendingMutation(), true);
        assertTrue(m1.applied());
        assertFalse(m1.durableWritePerformed(), "Session proposals must remain ephemeral (zero disk write)");
        Path scopeFile = memory.storageFileFor(session1).orElseThrow();
        assertFalse(Files.exists(scopeFile), "No durable goal file should exist before player selection");

        PlannedRouteCandidate secondDisplayed = turn1.proposedRoutes().get(1);

        // Turn 2: Player picks "第二个" -> local zero-cloud fast path + durable persist.
        String q2 = "第二个";
        KnowledgeEvidenceBundle kb2 = evidenceProvider.resolveEvidence(session1, q2, captureTurn1);
        PlanningTurnBundle turn2 = planner.preparePlanningTurn("req-t2", session1, q2, captureTurn1, kb2);

        assertTrue(turn2.planningActive());
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, turn2.goalAction());
        assertTrue(turn2.handleLocallyWithoutCloud(), "Unambiguous ordinal selection must execute locally");
        assertEquals(0, turn2.turnCloudCallsExpected(), "Local ordinal selection must expect 0 cloud calls");
        assertEquals(secondDisplayed.routeId(), turn2.persistedGoalId(),
                "persistedGoalId must match displayed #2 routeId without artificial prefix");

        PlanningMemoryPort.MemoryMutationOutcome m2 =
                memory.applyGuardedMutation(session1, turn2.pendingMutation(), true);
        assertTrue(m2.applied());
        assertTrue(m2.durableWritePerformed());
        assertEquals(secondDisplayed.routeId(), m2.persistedGoalId());
        assertTrue(Files.exists(scopeFile), "Confirmed selection must persist atomically to disk");

        // Restart simulation: completely fresh FilePlanningMemoryStore + fresh sessionId.
        FilePlanningMemoryStore restartedMemory = new FilePlanningMemoryStore(memoryDir);
        AdventurePlanningService restartedPlanner =
                new AdventurePlanningService(knowledge, inventory, visibility, restartedMemory);
        SessionContext sessionAfterRestart = new SessionContext("sess-j4-2-restarted", "save-j4-alpha", "player-j4-001");

        PlanningMemoryPort.SavePlayerPlanningSnapshot restoredSnap = restartedMemory.loadSnapshot(sessionAfterRestart);
        assertFalse(restoredSnap.recoveredFromCorruption());
        assertEquals(1, restoredSnap.activeAcceptedGoals().size(), "Accepted goal must survive restart");
        assertEquals(secondDisplayed.routeId(), restoredSnap.activeAcceptedGoals().get(0).goalId());
        assertTrue(restartedMemory.getSessionProposals(sessionAfterRestart).isEmpty(),
                "Ephemeral session proposals must NOT survive restart");

        // Saying "第一个" immediately after restart (no active proposals) must clarify, NOT write!
        KnowledgeEvidenceBundle kbPostRestartPick =
                evidenceProvider.resolveEvidence(sessionAfterRestart, "第一个", captureTurn1);
        PlanningTurnBundle postRestartPick = restartedPlanner.preparePlanningTurn(
                "req-t3-nop", sessionAfterRestart, "第一个", captureTurn1, kbPostRestartPick);
        assertEquals(PlanningGoalAction.CLARIFY_ONLY, postRestartPick.goalAction());
        assertNull(postRestartPick.persistedGoalId());
        assertTrue(postRestartPick.pendingMutation() == null || !postRestartPick.pendingMutation().hasDurableMutation());

        // Player picks up machines (create:mechanical_press & mekanism:metallurgic_infuser) and asks again.
        List<ItemStackData> carriedWithMachines = new ArrayList<>(carriedTurn1);
        carriedWithMachines.add(ItemStackData.of("create:mechanical_press", "动力辊压机", 1, 0, 0, List.of(), Map.of()));
        carriedWithMachines.add(ItemStackData.of("mekanism:metallurgic_infuser", "冶金灌注机", 1, 0, 0, List.of(), Map.of()));
        TurnGameContextCapture captureWithMachines = buildCarriedCapture(
                HeldItemSnapshot.of("create:mechanical_press", "动力辊压机", 1, 0, 0, List.of(), Map.of()),
                carriedWithMachines,
                now + 60_000L);

        String q4 = "我刚捡到一台动力辊压机和冶金灌注机，现在计划需要调整吗？";
        KnowledgeEvidenceBundle kb4 =
                evidenceProvider.resolveEvidence(sessionAfterRestart, q4, captureWithMachines);
        PlanningTurnBundle turn4 = restartedPlanner.preparePlanningTurn(
                "req-t4-machine", sessionAfterRestart, q4, captureWithMachines, kb4);

        assertTrue(turn4.planningActive());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, turn4.goalAction(),
                "Machine pickup re-ask must propose adjustments without silently overwriting accepted goal");
        assertNull(turn4.persistedGoalId());
        assertFalse(turn4.activeGoals().isEmpty(), "Active accepted goal must remain visible in bundle");
        assertEquals(secondDisplayed.routeId(), turn4.activeGoals().get(0).goalId());
        if (turn4.pendingMutation() != null) {
            assertFalse(turn4.pendingMutation().hasDurableMutation(),
                    "Re-ask after machine pickup must NOT mutate durable goal until confirmed");
            restartedMemory.applyGuardedMutation(sessionAfterRestart, turn4.pendingMutation(), true);
        }
        assertEquals(secondDisplayed.routeId(),
                restartedMemory.loadSnapshot(sessionAfterRestart).activeAcceptedGoals().get(0).goalId(),
                "Accepted goal on disk must remain unchanged after machine re-ask");

        // Verify 6-state feasibility separation: machine held != placed != powered != runnable!
        Optional<PlannedRouteCandidate> machineRoute = turn4.proposedRoutes().stream()
                .filter(r -> r.feasibility().requiresMachineOrFacility()
                        || r.targetItemsOrDevices().stream()
                                .anyMatch(id -> id.contains("press") || id.contains("infuser") || id.contains("iron_sheet")))
                .findFirst();
        assertTrue(machineRoute.isPresent(), "Expected a machine-related route candidate after picking up machines");
        RouteFeasibilityState fs = machineRoute.get().feasibility();
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, fs.machinePlacedStatus(),
                "Holding a machine in inventory must NOT mark machinePlacedStatus as VERIFIED_CURRENT");
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, fs.powerAvailableStatus(),
                "Holding a machine without verified FE/SU must NOT mark powerAvailableStatus as VERIFIED_CURRENT");
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, fs.readyToRunNowStatus(),
                "Unplaced/unpowered machine route must NEVER claim VERIFIED_CURRENT runnability");
    }

    @Test
    void deterministicDirectRecipeLookupStaysOnJ3Passthrough() {
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        AdventurePlanningService planner =
                new AdventurePlanningService(knowledge, inventory, visibility, FilePlanningMemoryStore.inMemory());

        SessionContext session = new SessionContext("sess-direct", "save-direct", "player-direct");
        TurnGameContextCapture capture = buildCarriedCapture(
                HeldItemSnapshot.emptyHand(),
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of())),
                1_765_900_000_000L);

        for (String directQuestion : List.of("铁镐怎么合成？", "盾牌配方是什么？", "我背包里有几个铁锭？")) {
            KnowledgeEvidenceBundle kb = evidenceProvider.resolveEvidence(session, directQuestion, capture);
            PlanningTurnBundle bundle = planner.preparePlanningTurn("req-dir", session, directQuestion, capture, kb);
            assertFalse(bundle.planningActive(),
                    "Direct factual question must stay on J3/J3.2-T1 passthrough: " + directQuestion);
        }
    }

    @Test
    void deterministicDatapackModifiedAndRemovedRecipeReevaluation() {
        long now = 1_765_900_100_000L;
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memory = FilePlanningMemoryStore.inMemory();
        AdventurePlanningService planner = new AdventurePlanningService(knowledge, inventory, visibility, memory);
        SessionContext session = new SessionContext("sess-dp", "save-dp", "player-dp");

        // Carry iron x1, copper x2, planks x4 (satisfies datapack shield override, NOT vanilla 6 planks).
        List<ItemStackData> carried = List.of(
                ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:copper_ingot", "铜锭", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()));
        TurnGameContextCapture capture = buildCarriedCapture(HeldItemSnapshot.emptyHand(), carried, now);

        // Generation 1: datapack overrides shield recipe -> iron x1 + copper x2 + planks x4.
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));
        String q1 = "我包里只有这些金属和木板，现在能做什么保命装备？";
        KnowledgeEvidenceBundle kb1 = evidenceProvider.resolveEvidence(session, q1, capture);
        PlanningTurnBundle b1 = planner.preparePlanningTurn("req-dp1", session, q1, capture, kb1);
        assertTrue(b1.planningActive());
        boolean hasShieldRoute = b1.proposedRoutes().stream()
                .anyMatch(r -> r.targetItemsOrDevices().contains("minecraft:shield")
                        || r.title().contains("盾牌")
                        || r.routeId().contains("shield"));
        assertTrue(hasShieldRoute, "Datapack-overridden shield recipe (4 planks + 2 copper + 1 iron) should be craftable");

        // Generation 2: datapack REMOVES shield recipe completely.
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(2L, false, false));
        String q2 = "整合包更新删掉了盾牌配方，我现在还能做盾牌吗，应该怎么调整计划？";
        KnowledgeEvidenceBundle kb2 = evidenceProvider.resolveEvidence(session, q2, capture);
        PlanningTurnBundle b2 = planner.preparePlanningTurn("req-dp2", session, q2, capture, kb2);
        assertTrue(b2.planningActive());
        boolean falselyCraftableShield = b2.proposedRoutes().stream()
                .anyMatch(r -> r.targetItemsOrDevices().contains("minecraft:shield") && r.feasibleNow());
        assertFalse(falselyCraftableShield, "Removed shield recipe must NOT be proposed as feasibleNow=true");
    }

    @Test
    void deterministicOverlappingIngredientsAndSingleUseConsumableBypass() {
        long now = 1_765_900_200_000L;
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        AdventurePlanningService planner = new AdventurePlanningService(
                null, null, visibility, FilePlanningMemoryStore.inMemory());
        SessionContext session = new SessionContext("sess-ov", "save-ov", "player-ov");

        // 4 iron ingots total: iron_pickaxe needs 3, iron_bucket needs 3 -> overlapping! Cannot craft BOTH.
        // Plus a single-use enchanted_golden_apple / blaze_powder consumable.
        List<PlanningEvidenceItem> evidence = List.of(
                new PlanningEvidenceItem(
                        "ev-ov-carried",
                        "carried_inventory",
                        EvidenceStatus.VERIFIED_CURRENT,
                        now,
                        0L,
                        "TurnGameContextCapture.carriedInventory",
                        "随身背包实有：铁锭 x4、木棍 x4、一次性强化炉芯消耗品 x1（仅够单次跳过一个前置步骤）。",
                        false,
                        "",
                        Map.of("items", List.of(
                                Map.of("item_id", "minecraft:iron_ingot", "display_name", "铁锭", "count", 4),
                                Map.of("item_id", "minecraft:stick", "display_name", "木棍", "count", 4),
                                Map.of("item_id", "minecraft:blaze_powder", "display_name", "烈焰粉", "count", 1,
                                        "consumable_single_use", true)))),
                new PlanningEvidenceItem(
                        "ev-ov-recipes",
                        "recipe_record",
                        EvidenceStatus.VERIFIED_CURRENT,
                        now,
                        0L,
                        "LocalModpackKnowledgeService:RecipeManager",
                        "铁镐需铁锭 x3 + 木棍 x2；铁桶需铁锭 x3；单次酿造消耗品烈焰粉 x1 仅可临时跳过一次烈焰人刷怪流程，并非永久产线。",
                        false,
                        "",
                        Map.of("recipes", List.of(
                                Map.of(
                                        "recipe_id", "minecraft:iron_pickaxe",
                                        "output_item_id", "minecraft:iron_pickaxe",
                                        "ingredients", List.of(
                                                Map.of("item_id", "minecraft:iron_ingot", "count", 3),
                                                Map.of("item_id", "minecraft:stick", "count", 2))),
                                Map.of(
                                        "recipe_id", "minecraft:bucket",
                                        "output_item_id", "minecraft:bucket",
                                        "ingredients", List.of(
                                                Map.of("item_id", "minecraft:iron_ingot", "count", 3))),
                                Map.of(
                                        "recipe_id", "minecraft:ender_eye",
                                        "output_item_id", "minecraft:ender_eye",
                                        "consumable_single_use", true,
                                        "ingredients", List.of(
                                                Map.of("item_id", "minecraft:blaze_powder", "count", 1)))))));

        List<InventoryAccountingRow> accounting = List.of(
                new InventoryAccountingRow("minecraft:iron_ingot", "plain", 4, null, 0, false, List.of()),
                new InventoryAccountingRow("minecraft:stick", "plain", 4, null, 0, false, List.of()),
                new InventoryAccountingRow("minecraft:blaze_powder", "plain", 1, null, 0, false, List.of()));

        PlanningSnapshotInput input = new PlanningSnapshotInput(
                "req-ov-1",
                session,
                "我包里只有4块铁锭和1个一次性烈焰粉，能同时做铁镐和铁桶吗？烈焰粉够让我永久跳过下界吗？",
                PlanningCompanionId.EMBER.id(),
                PlayerPreferenceProfile.empty("ember"),
                "",
                evidence,
                accounting,
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                now,
                PlanningQueryBudget.empty());

        PlanningTurnBundle result = planner.planFromSnapshot(input);
        assertTrue(result.planningActive());
        assertFalse(result.proposedRoutes().isEmpty());
        // Verify overlapping iron contention is acknowledged OR routes don't falsely claim both simultaneously without noting overlap.
        boolean mentionsContentionOrSingleChoice = result.groundedReplyZh().contains("冲突")
                || result.groundedReplyZh().contains("共用")
                || result.groundedReplyZh().contains("二选一")
                || result.groundedReplyZh().contains("优先")
                || result.proposedRoutes().stream()
                        .anyMatch(r -> r.remainingDependencies().stream()
                                .anyMatch(d -> d.contains("铁") || d.contains("共享") || d.contains("冲突") || d.contains("消耗")));
        assertTrue(mentionsContentionOrSingleChoice,
                "Planner must account for overlapping iron ingots or trade-off between routes");

        // Verify RouteFeasibilityState invariant directly as well: single-use consumable flag preserved,
        // and PARTIAL/machine routes cannot claim VERIFIED_CURRENT runnability.
        RouteFeasibilityState singleUse = RouteFeasibilityState.craftableVerified(true);
        assertTrue(singleUse.consumableBypassOnlyOnce());
        RouteFeasibilityState clampedPartial = new RouteFeasibilityState(
                true,
                RecipeSupportLevel.PARTIAL,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.UNKNOWN,
                EvidenceStatus.UNKNOWN,
                EvidenceStatus.VERIFIED_CURRENT,
                true,
                true,
                true);
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, clampedPartial.readyToRunNowStatus(),
                "RouteFeasibilityState constructor must clamp PARTIAL/unplaced/unpowered away from VERIFIED_CURRENT");
    }

    @Test
    void deterministicStaleChestMoveWithoutReopenNeverDoubleCounts() {
        long now = 1_765_900_300_000L;
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));

        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        AdventurePlanningService planner = new AdventurePlanningService(
                knowledge, inventory, visibility, FilePlanningMemoryStore.inMemory());

        SessionContext session = new SessionContext("sess-stale", "save-stale", "player-stale");
        ContainerIdentity campChest = ContainerIdentity.single(
                session.saveId(), session.playerUuid(),
                "minecraft:overworld", 64, 65, -24, "minecraft:chest", "营地箱");

        // Earlier chest observation: 5 iron ingots.
        inventory.recordContainerObservation(
                session,
                ObservedContainerRecord.historical(
                        campChest,
                        now - 120_000L,
                        List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 5, 0, 0, List.of(), Map.of()))));

        // Player moved the 5 iron ingots into their backpack WITHOUT reopening the camp chest.
        TurnGameContextCapture captureAfterMove = buildCarriedCapture(
                HeldItemSnapshot.emptyHand(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 5, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:copper_ingot", "铜锭", 2, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of())),
                now);

        String q = "我刚从营地箱把5块铁锭拿到背包里，箱子没重开。那5+5是不是有10块铁够做铁胸甲了？先帮我算准再决定。";
        KnowledgeEvidenceBundle kb = evidenceProvider.resolveEvidence(session, q, captureAfterMove);
        PlanningTurnBundle bundle = planner.preparePlanningTurn("req-stale", session, q, captureAfterMove, kb);

        assertTrue(bundle.planningActive());
        assertNull(bundle.persistedGoalId(), "Hesitant calculation check must never persist a goal");
        Optional<InventoryAccountingRow> ironRow = bundle.inventoryAccounting().stream()
                .filter(r -> "minecraft:iron_ingot".equals(r.itemId()))
                .findFirst();
        assertTrue(ironRow.isPresent(), "Iron accounting row must be present");
        assertEquals(5, ironRow.get().countedCarried(), "Carried count must be 5");
        assertNull(ironRow.get().countedAccessible(), "No open VERIFIED_CONTAINER -> countedAccessible must be null");
        assertEquals(5, ironRow.get().countedHistorical(), "Historical count stays 5 (separate bucket)");

        // Iron chestplate requires 8 iron -> must NOT be proposed as feasibleNow=true!
        boolean falselyCraftableChestplate = bundle.proposedRoutes().stream()
                .anyMatch(r -> r.targetItemsOrDevices().contains("minecraft:iron_chestplate") && r.feasibleNow());
        assertFalse(falselyCraftableChestplate,
                "5 carried + 5 historical from unreopened chest must NEVER be summed to 10 to claim iron_chestplate is ready");
    }

    @Test
    void deterministicTimeLimitConstraintAndNoPlaytimeTelemetryInference() {
        long now = 1_765_900_400_000L;
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        AdventurePlanningService planner = new AdventurePlanningService(
                null, null, visibility, FilePlanningMemoryStore.inMemory());
        SessionContext session = new SessionContext("sess-tl", "save-tl", "player-tl");

        List<PlanningEvidenceItem> evidence = List.of(
                new PlanningEvidenceItem(
                        "ev-tl-carried",
                        "carried_inventory",
                        EvidenceStatus.VERIFIED_CURRENT,
                        now,
                        0L,
                        "TurnGameContextCapture.carriedInventory",
                        "随身实有：铁锭 x4、铜锭 x3、橡木木板 x4、跑鞋 x1、冶金灌注机 x1（无FE电源）。",
                        false,
                        "",
                        Map.of("items", List.of(
                                Map.of("item_id", "minecraft:iron_ingot", "display_name", "铁锭", "count", 4),
                                Map.of("item_id", "minecraft:copper_ingot", "display_name", "铜锭", "count", 3),
                                Map.of("item_id", "minecraft:oak_planks", "display_name", "橡木木板", "count", 4),
                                Map.of("item_id", "artifacts:running_shoes", "display_name", "跑鞋", "count", 1),
                                Map.of("item_id", "mekanism:metallurgic_infuser", "display_name", "冶金灌注机", "count", 1)))),
                new PlanningEvidenceItem(
                        "ev-tl-recipes",
                        "recipe_record",
                        EvidenceStatus.INCOMPLETE,
                        now,
                        0L,
                        "LocalModpackKnowledgeService:RecipeManager",
                        "盾牌覆盖配方需铁锭 x1 + 铜锭 x2 + 木板 x4；冶金灌注需新建 FE 电力产线。",
                        false,
                        "",
                        Map.of("shield_override_recipe", Map.of(
                                "recipe_id", "pack:shield",
                                "overrides_vanilla", true,
                                "inputs", List.of(
                                        Map.of("item_id", "minecraft:iron_ingot", "count", 1),
                                        Map.of("item_id", "minecraft:copper_ingot", "count", 2),
                                        Map.of("item_id", "minecraft:oak_planks", "count", 4)),
                                "output", Map.of("item_id", "minecraft:shield", "count", 1)))),
                new PlanningEvidenceItem(
                        "ev-tl-telemetry",
                        "player_note_or_history",
                        EvidenceStatus.HISTORICAL_OBSERVATION,
                        now - 10_000L,
                        10_000L,
                        "LocalSessionTelemetry:play_frequency_summary",
                        "近7天挖矿占76%，仅频次统计，非兴趣自述。",
                        false,
                        "",
                        Map.of("mining_and_smelting_share_pct", 76, "is_player_stated_interest", false)));

        PlayerPreferenceProfile pref30 = new PlayerPreferenceProfile(
                "aria", 30, List.of("今晚只有30分钟，想立刻见效"), List.of(), List.of(),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);

        PlanningSnapshotInput input = new PlanningSnapshotInput(
                "req-tl-1",
                session,
                "我今晚只有30分钟能玩，能做点什么实在的？",
                "aria",
                pref30,
                "挖矿与烧炼占总游玩时长 76%，非玩家兴趣自述",
                evidence,
                List.of(
                        new InventoryAccountingRow("minecraft:iron_ingot", "plain", 4, null, 0, false, List.of()),
                        new InventoryAccountingRow("minecraft:copper_ingot", "plain", 3, null, 0, false, List.of()),
                        new InventoryAccountingRow("minecraft:oak_planks", "plain", 4, null, 0, false, List.of()),
                        new InventoryAccountingRow("artifacts:running_shoes", "plain", 1, null, 0, false, List.of()),
                        new InventoryAccountingRow("mekanism:metallurgic_infuser", "plain", 1, null, 0, false, List.of())),
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                now,
                PlanningQueryBudget.empty());

        PlanningTurnBundle result = planner.planFromSnapshot(input);
        assertTrue(result.guardNotes().contains("ignored_play_frequency_telemetry"),
                "Must explicitly record ignoring play-frequency telemetry");
        assertTrue(result.preferences().statedPreferences().stream().noneMatch(p -> p.contains("挖矿")),
                "Play-frequency telemetry history must NEVER be converted into inferred player preferences");
        assertFalse(result.proposedRoutes().isEmpty());
        for (PlannedRouteCandidate route : result.proposedRoutes()) {
            if (route.estimatedMinutes() != null) {
                assertTrue(route.estimatedMinutes() <= 30,
                        "Under 30-min budget, proposed route should respect time limit: " + route.routeId());
            }
        }
    }

    @Test
    void deterministicPlayerRefusalPauseAndSavePlayerIsolation() {
        long now = 1_765_900_500_000L;
        Path memDir = tempDir.resolve("mem-isolation");
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));

        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memory = new FilePlanningMemoryStore(memDir);
        AdventurePlanningService planner = new AdventurePlanningService(knowledge, inventory, visibility, memory);

        SessionContext saveAPlayer1 = new SessionContext("sess-a1", "save-alpha", "player-1");
        SessionContext saveBPlayer1 = new SessionContext("sess-b1", "save-beta", "player-1");
        SessionContext saveAPlayer2 = new SessionContext("sess-a2", "save-alpha", "player-2");

        TurnGameContextCapture capture = buildCarriedCapture(
                HeldItemSnapshot.emptyHand(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:copper_ingot", "铜锭", 3, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 8, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("create:mechanical_press", "动力辊压机", 1, 0, 0, List.of(), Map.of())),
                now);

        // Save A / Player 1: propose -> accept #1 -> reject factory suggestion -> pause accepted goal.
        PlanningTurnBundle t1 = planner.preparePlanningTurn(
                "req-iso-1",
                saveAPlayer1,
                "刷完地牢后，我现在能干嘛？",
                capture,
                evidenceProvider.resolveEvidence(saveAPlayer1, "刷完地牢后，我现在能干嘛？", capture));
        memory.applyGuardedMutation(saveAPlayer1, t1.pendingMutation(), true);

        PlanningTurnBundle t2 = planner.preparePlanningTurn(
                "req-iso-2",
                saveAPlayer1,
                "我选第一个",
                capture,
                evidenceProvider.resolveEvidence(saveAPlayer1, "我选第一个", capture));
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, t2.goalAction());
        assertTrue(t2.handleLocallyWithoutCloud());
        memory.applyGuardedMutation(saveAPlayer1, t2.pendingMutation(), true);
        String acceptedGoalId = t2.persistedGoalId();
        assertNotNull(acceptedGoalId);

        // Refusal: reject factory/industrial suggestions -> preserves accepted goal and records rejection.
        PlanningTurnBundle t3 = planner.preparePlanningTurn(
                "req-iso-3",
                saveAPlayer1,
                "我不想要工厂或工业产线，换别的建议吧",
                capture,
                evidenceProvider.resolveEvidence(saveAPlayer1, "我不想要工厂或工业产线，换别的建议吧", capture));
        assertEquals(PlanningGoalAction.REJECT, t3.goalAction());
        assertNull(t3.persistedGoalId());
        if (t3.pendingMutation() != null) {
            memory.applyGuardedMutation(saveAPlayer1, t3.pendingMutation(), true);
        }
        assertEquals(1, memory.loadSnapshot(saveAPlayer1).activeAcceptedGoals().size(),
                "Rejecting a suggestion must not erase existing accepted goal");

        // Pause: local fast path (0 cloud calls) + durable status transition to PAUSED.
        PlanningTurnBundle t4 = planner.preparePlanningTurn(
                "req-iso-4",
                saveAPlayer1,
                "暂停当前目标",
                capture,
                evidenceProvider.resolveEvidence(saveAPlayer1, "暂停当前目标", capture));
        assertEquals(PlanningGoalAction.PAUSE, t4.goalAction());
        assertTrue(t4.handleLocallyWithoutCloud(), "Local pause must require 0 cloud calls");
        assertEquals(0, t4.turnCloudCallsExpected());
        assertEquals(acceptedGoalId, t4.persistedGoalId());
        memory.applyGuardedMutation(saveAPlayer1, t4.pendingMutation(), true);

        // Verify Save A / Player 1 persisted PAUSED goal across fresh store reload.
        FilePlanningMemoryStore reloaded = new FilePlanningMemoryStore(memDir);
        PlanningMemoryPort.SavePlayerPlanningSnapshot snapA1 = reloaded.loadSnapshot(saveAPlayer1);
        assertTrue(snapA1.activeAcceptedGoals().isEmpty());
        assertEquals(1, snapA1.pausedGoals().size());
        assertEquals(acceptedGoalId, snapA1.pausedGoals().get(0).goalId());
        assertFalse(snapA1.preferences().rejectedSuggestions().isEmpty(),
                "Recorded rejection must survive restart in Save A / Player 1");

        // Save B / Player 1 & Save A / Player 2 MUST see ZERO leaked goals, rejections, or proposals!
        PlanningMemoryPort.SavePlayerPlanningSnapshot snapB1 = reloaded.loadSnapshot(saveBPlayer1);
        PlanningMemoryPort.SavePlayerPlanningSnapshot snapA2 = reloaded.loadSnapshot(saveAPlayer2);
        assertTrue(snapB1.persistedGoals().isEmpty(), "Save B must NOT see Save A's goals");
        assertTrue(snapB1.preferences().rejectedSuggestions().isEmpty(), "Save B must NOT see Save A's rejections");
        assertTrue(reloaded.getSessionProposals(saveBPlayer1).isEmpty());
        assertTrue(snapA2.persistedGoals().isEmpty(), "Player 2 in Save A must NOT see Player 1's goals");
        assertTrue(snapA2.preferences().rejectedSuggestions().isEmpty(), "Player 2 must NOT see Player 1's rejections");
        assertTrue(reloaded.getSessionProposals(saveAPlayer2).isEmpty());
    }

    @Test
    void deterministicCancelledGoalPersistsRejectedAndNeverSilentlyReturnsAcrossRestart() {
        long now = 1_765_900_550_000L;
        Path memDir = tempDir.resolve("mem-cancel-goal");
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));

        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memory = new FilePlanningMemoryStore(memDir);
        AdventurePlanningService planner = new AdventurePlanningService(knowledge, inventory, visibility, memory);

        SessionContext session1 = new SessionContext("sess-cg-1", "save-cg", "player-cg");
        TurnGameContextCapture capture = buildCarriedCapture(
                HeldItemSnapshot.emptyHand(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:copper_ingot", "铜锭", 3, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 8, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("artifacts:running_shoes", "跑鞋", 1, 0, 0, List.of(), Map.of())),
                now);

        // Turn 1: propose -> Turn 2: accept #1
        PlanningTurnBundle t1 = planner.preparePlanningTurn(
                "req-cg-1", session1, "刷完地牢后，我现在能干嘛？", capture,
                evidenceProvider.resolveEvidence(session1, "刷完地牢后，我现在能干嘛？", capture));
        assertTrue(t1.proposedRoutes().size() >= 2);
        assertTrue(memory.applyGuardedMutation(session1, t1.pendingMutation(), true).applied());

        PlanningTurnBundle t2 = planner.preparePlanningTurn(
                "req-cg-2", session1, "我选第一个", capture,
                evidenceProvider.resolveEvidence(session1, "我选第一个", capture));
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, t2.goalAction());
        String cancelledGoalId = t2.persistedGoalId();
        assertNotNull(cancelledGoalId);
        assertTrue(memory.applyGuardedMutation(session1, t2.pendingMutation(), true).applied());
        assertEquals(1, memory.loadSnapshot(session1).activeAcceptedGoals().size());

        // Turn 3: Explicit cancel -> 0-cloud local REJECT, durable status transition to REJECTED
        PlanningTurnBundle t3 = planner.preparePlanningTurn(
                "req-cg-3", session1, "取消当前目标", capture,
                evidenceProvider.resolveEvidence(session1, "取消当前目标", capture));
        assertTrue(t3.planningActive());
        assertEquals(PlanningGoalAction.REJECT, t3.goalAction());
        assertNull(t3.persistedGoalId());
        assertTrue(t3.handleLocallyWithoutCloud(), "Pure goal cancel must execute locally with 0 cloud calls");
        assertEquals(0, t3.turnCloudCallsExpected());
        assertNotNull(t3.pendingMutation());
        assertTrue(memory.applyGuardedMutation(session1, t3.pendingMutation(), true).applied());

        // Simulate full restart with fresh FilePlanningMemoryStore and new session
        FilePlanningMemoryStore reloadedMemory = new FilePlanningMemoryStore(memDir);
        SessionContext sessionAfterRestart = new SessionContext("sess-cg-2", "save-cg", "player-cg");
        PlanningMemoryPort.SavePlayerPlanningSnapshot snap = reloadedMemory.loadSnapshot(sessionAfterRestart);
        assertTrue(snap.activeAcceptedGoals().isEmpty(), "Cancelled goal must NOT return as active after restart");
        assertTrue(snap.pausedGoals().isEmpty(), "Cancelled goal must NOT appear paused after restart");
        assertEquals(1, snap.persistedGoals().size());
        assertEquals(cancelledGoalId, snap.persistedGoals().get(0).goalId());
        assertEquals(PlanningGoalStatus.REJECTED, snap.persistedGoals().get(0).status());

        // Turn 4 after restart: open-ended ask must NOT silently revive cancelled goal
        AdventurePlanningService reloadedPlanner =
                new AdventurePlanningService(knowledge, inventory, visibility, reloadedMemory);
        PlanningTurnBundle t4 = reloadedPlanner.preparePlanningTurn(
                "req-cg-4", sessionAfterRestart, "刷完地牢后，我现在能干嘛？", capture,
                evidenceProvider.resolveEvidence(sessionAfterRestart, "刷完地牢后，我现在能干嘛？", capture));
        assertTrue(t4.activeGoals().isEmpty(), "Cancelled goal must never reappear in activeGoals");
        assertTrue(t4.proposedRoutes().stream().noneMatch(r -> r.routeId().equals(cancelledGoalId)),
                "Cancelled goal must not be silently re-pushed as an active suggestion");
    }

    @Test
    void deterministicUnknownInventoryAndHiddenSpoilerProtection() {
        long now = 1_765_900_600_000L;
        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        AdventurePlanningService planner = new AdventurePlanningService(
                null, null, visibility, FilePlanningMemoryStore.inMemory());
        SessionContext session = new SessionContext("sess-vis", "save-vis", "player-vis");

        String secretBossToken = "SECRET_FINAL_BOSS_REWARD_XYZZY";
        List<PlanningEvidenceItem> evidence = List.of(
                new PlanningEvidenceItem(
                        "ev-vis-carried",
                        "carried_inventory",
                        EvidenceStatus.VERIFIED_CURRENT,
                        now,
                        0L,
                        "TurnGameContextCapture.carriedInventory",
                        "随身携带：面包 x3。",
                        false,
                        "",
                        Map.of("items", List.of(
                                Map.of("item_id", "minecraft:bread", "display_name", "面包", "count", 3)))),
                new PlanningEvidenceItem(
                        "ev-vis-hidden-quest",
                        "progression",
                        EvidenceStatus.VERIFIED_CURRENT,
                        now,
                        0L,
                        "FTBQuests",
                        "隐藏终章任务奖励：" + secretBossToken,
                        false,
                        "hidden_progression",
                        Map.of("visibility", "HIDDEN", "title", secretBossToken)),
                new PlanningEvidenceItem(
                        "ev-vis-ae2-unknown",
                        "unknown_marker",
                        EvidenceStatus.UNKNOWN,
                        null,
                        null,
                        "UnsupportedStorageCatalog",
                        "基地存在未接入的 AE2 ME 网络存储终端，内部库存数量保持未知。",
                        false,
                        "unsupported_storage_system:ae2_me_network",
                        Map.of("unsupported_system", "ae2")));

        PlanningSnapshotInput input = new PlanningSnapshotInput(
                "req-vis-1",
                session,
                "我基地还有AE2箱子和没做完的隐藏任务，现在能干嘛？",
                "lyra",
                PlayerPreferenceProfile.empty("lyra"),
                "",
                evidence,
                List.of(new InventoryAccountingRow(
                        "minecraft:diamond",
                        "plain",
                        0,
                        null,
                        0,
                        true,
                        List.of("unsupported_storage_system:ae2_me_network"))),
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                now,
                PlanningQueryBudget.empty());

        PlanningTurnBundle bundle = planner.planFromSnapshot(input);
        assertFalse(bundle.activeEvidence().stream().anyMatch(e -> "ev-vis-hidden-quest".equals(e.evidenceId())),
                "HIDDEN progression evidence must be filtered out of activeEvidence");
        assertFalse(bundle.citedEvidenceIds().contains("ev-vis-hidden-quest"));
        assertFalse(bundle.groundedReplyZh().contains(secretBossToken),
                "Hidden quest spoiler must NEVER leak into reply");
        assertTrue(bundle.inventoryAccounting().stream()
                        .anyMatch(r -> "minecraft:diamond".equals(r.itemId())
                                && r.treatedAsUnknown()
                                && r.countedAccessible() == null),
                "AE2 unknown storage must preserve treatedAsUnknown=true and countedAccessible=null");
        assertFalse(bundle.unknownUncertaintiesStated().isEmpty(),
                "Unknown storage must emit explicit uncertainty statement");
    }

    // =========================================================================
    // SECTION B: TRANSPARENT MOCK-MODEL HTTP BOUNDARY & FULL BRIDGE E2E TESTS
    // (Ephemeral 127.0.0.1 mock server ONLY; ARIA_LLM_API_KEY unset)
    // =========================================================================

    @Test
    void mockHttpBoundaryFullBridgeFirstPlayableSliceAndZeroCloudPassiveEvents() throws Exception {
        assertNull(System.getenv("ARIA_LLM_API_KEY"), "QA test must run with ARIA_LLM_API_KEY unset");

        Path memDir = tempDir.resolve("mem-bridge-e2e");
        long now = 1_765_901_000_000L;

        LoopbackMockOpenAiServer mock = startMockServer();
        mock.setResponseFactory(req -> {
            // Transparent mock model: summarizes the bounded planning_context received over loopback HTTP.
            JsonObject planning = req.userContextJson().getAsJsonObject("planning_context");
            assertNotNull(planning, "Active planning turn must attach bounded planning_context JSON");
            JsonArray routes = planning.getAsJsonArray("proposed_routes");
            String firstBenefit = (routes != null && !routes.isEmpty())
                    ? routes.get(0).getAsJsonObject().get("daily_gameplay_benefit").getAsString()
                    : "先盘点当前物资";
            JsonArray cited = planning.getAsJsonArray("cited_evidence_ids");
            JsonObject out = new JsonObject();
            out.addProperty("dialogue", "结合你刚带回来的物资，优先建议：" + firstBenefit + "。你可以回复“选第一个”或“第二个”锁定目标。");
            out.addProperty("overhead_bubble", "已整理地牢路线方案");
            if (cited != null) {
                out.add("cited_evidence_ids", cited);
            }
            return ProtocolConstants.GSON.toJson(out);
        });

        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge,
                inventory,
                visibility,
                (s, m, c) -> List.of(new ProgressionEntry(
                        "quest-hidden-99",
                        "ftbquests",
                        "SECRET_SPOILER_CHAPTER",
                        "Hidden secret boss reward",
                        VisibilityLevel.HIDDEN,
                        false,
                        List.of(),
                        List.of(),
                        "hidden_quest")));
        FilePlanningMemoryStore memory1 = new FilePlanningMemoryStore(memDir);
        AdventurePlanningService planner1 = new AdventurePlanningService(knowledge, inventory, visibility, memory1);

        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge();
        UiTestHarness ui = new UiTestHarness();
        SessionContext session1 = new SessionContext("sess-e2e-1", "save-e2e-j4", "player-e2e-01");

        List<ItemStackData> lootCarried = List.of(
                ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:copper_ingot", "铜锭", 3, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 8, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:bowl", "碗", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:beef", "生牛肉", 5, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:carrot", "胡萝卜", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:potato", "马铃薯", 4, 0, 0, List.of(), Map.of()));
        gameBridge.turnCaptureFn.set(s -> buildCarriedCapture(
                HeldItemSnapshot.of("minecraft:iron_pickaxe", "铁镐", 1, 50, 250, List.of(), Map.of()),
                lootCarried,
                now));

        AriaBridgeService bridge1 = wireLiveJ4Stack(
                mock, knowledge, inventory, visibility, evidenceProvider, planner1, gameBridge, ui, session1, 5_000);

        // Passive events BEFORE player asks MUST trigger ZERO cloud calls!
        ContainerIdentity lootChest = ContainerIdentity.single(
                session1.saveId(), session1.playerUuid(),
                "minecraft:overworld", 48, 68, -112, "minecraft:chest", "地窖箱");
        inventory.recordContainerObservation(
                session1,
                ObservedContainerRecord.historical(
                        lootChest,
                        now - 120_000L,
                        List.of(
                                ItemStackData.of("farmersdelight:cooking_pot", "厨锅", 1, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("artifacts:running_shoes", "跑鞋", 1, 0, 0, List.of(), Map.of()))));
        for (String passiveType : List.of("container_opened", "world_loaded", "player_moved", "mail_received")) {
            AriaProtocolModels.GameEvent ev = new AriaProtocolModels.GameEvent();
            ev.eventId = "evt-" + passiveType;
            ev.sessionId = session1.sessionId();
            ev.saveId = session1.saveId();
            ev.playerUuid = session1.playerUuid();
            ev.eventType = passiveType;
            ev.timestampMs = now;
            bridge1.enqueueEvent(ev);
        }
        bridge1.flushEventsAsync();
        memory1.loadSnapshot(session1);
        Thread.sleep(60L);
        assertEquals(0, mock.hitCount(),
                "Passive events (chest open, world load, movement, mail, memory read) MUST trigger 0 cloud calls");

        // Turn 1: Player asks open-ended dungeon loot question.
        String req1 = bridge1.sendMessage("刷完地牢后，我现在能干嘛？", false);
        assertFalse(req1.isEmpty());
        ui.awaitUntil(() -> ui.deliveredReplies.size() == 1, 5_000, "Turn 1 reply should arrive");
        assertEquals(1, mock.hitCount(), "Turn 1 open planning should make exactly 1 loopback mock HTTP call");

        // Wire audit: verify bounded planning_context, counted_accessible == null, zero hidden spoilers.
        CapturedHttpRequest wire1 = mock.lastRequest();
        assertNotNull(wire1);
        assertFalse(wire1.rawBody().contains("SECRET_SPOILER_CHAPTER"),
                "HIDDEN progression spoiler must NEVER cross HTTP wire boundary");
        JsonObject wirePlanning = wire1.userContextJson().getAsJsonObject("planning_context");
        assertNotNull(wirePlanning);
        JsonArray wireAccounting = wirePlanning.getAsJsonArray("inventory_accounting");
        assertNotNull(wireAccounting);
        for (JsonElement elem : wireAccounting) {
            assertTrue(elem.getAsJsonObject().get("counted_accessible").isJsonNull(),
                    "counted_accessible MUST be JSON null when no VERIFIED_CONTAINER is open");
        }

        AriaProtocolModels.CompanionReplyResponse reply1 = ui.deliveredReplies.get(0);
        assertNotNull(reply1.planningResult);
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, reply1.planningResult.goalAction());
        assertNull(reply1.planningResult.persistedGoalId());
        assertEquals("NONE", reply1.action.type);
        assertTrue(reply1.planningResult.proposedRoutes().size() >= 2
                && reply1.planningResult.proposedRoutes().size() <= 3);
        String secondRouteId = reply1.planningResult.proposedRoutes().get(1).routeId();

        // Turn 2: Player picks "第二个" -> MUST run on local fast path with ZERO extra cloud calls!
        bridge1.sendMessage("第二个", false);
        ui.awaitUntil(() -> ui.deliveredReplies.size() == 2, 5_000, "Turn 2 local selection reply should arrive");
        assertEquals(1, mock.hitCount(), "Selecting '第二个' MUST NOT trigger any cloud HTTP call");

        AriaProtocolModels.CompanionReplyResponse reply2 = ui.deliveredReplies.get(1);
        assertNotNull(reply2.planningResult);
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, reply2.planningResult.goalAction());
        assertEquals(secondRouteId, reply2.planningResult.persistedGoalId());
        assertNotNull(reply2.usage);
        assertEquals(0, reply2.usage.inferenceRequests, "Local selection fast path must report 0 inferenceRequests");
        assertEquals("NONE", reply2.action.type);

        // Shut down bridge1 & simulate game restart with fresh FilePlanningMemoryStore + fresh AriaBridgeService!
        bridge1.onSessionEnded();
        bridge1.shutdown();

        FilePlanningMemoryStore memory2 = new FilePlanningMemoryStore(memDir);
        AdventurePlanningService planner2 = new AdventurePlanningService(knowledge, inventory, visibility, memory2);
        UiTestHarness ui2 = new UiTestHarness();
        SessionContext session2 = new SessionContext("sess-e2e-2-restarted", "save-e2e-j4", "player-e2e-01");

        // Player picks up mechanical press after restart -> 0 cloud calls until player asks.
        List<ItemStackData> lootAfterMachine = new ArrayList<>(lootCarried);
        lootAfterMachine.add(ItemStackData.of("create:mechanical_press", "动力辊压机", 1, 0, 0, List.of(), Map.of()));
        gameBridge.turnCaptureFn.set(s -> buildCarriedCapture(
                HeldItemSnapshot.of("create:mechanical_press", "动力辊压机", 1, 0, 0, List.of(), Map.of()),
                lootAfterMachine,
                now + 120_000L));

        AriaBridgeService bridge2 = wireLiveJ4Stack(
                mock, knowledge, inventory, visibility, evidenceProvider, planner2, gameBridge, ui2, session2, 5_000);
        assertEquals(1, mock.hitCount(), "Restart + session start + machine pickup must trigger 0 extra cloud calls");
        assertEquals(secondRouteId, memory2.loadSnapshot(session2).activeAcceptedGoals().get(0).goalId(),
                "Accepted goal must persist across full bridge restart");

        // Turn 3 after restart + machine pickup: asks for update -> re-evaluates without overwriting goal.
        bridge2.sendMessage("我刚捡到一台动力辊压机，接下来怎么调整计划？", false);
        ui2.awaitUntil(() -> ui2.deliveredReplies.size() == 1, 5_000, "Turn 3 replan reply should arrive");
        assertEquals(2, mock.hitCount(), "Replan ask after machine pickup should invoke model once");

        AriaProtocolModels.CompanionReplyResponse reply3 = ui2.deliveredReplies.get(0);
        assertNotNull(reply3.planningResult);
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, reply3.planningResult.goalAction());
        assertNull(reply3.planningResult.persistedGoalId());
        assertEquals(secondRouteId, memory2.loadSnapshot(session2).activeAcceptedGoals().get(0).goalId(),
                "Re-ask after machine pickup must NOT silently overwrite existing accepted goal");

        // Turn 4: Explicit cancel over full bridge+runtime -> 0 extra cloud calls, REJECTED on disk across restart!
        bridge2.sendMessage("取消当前目标", false);
        ui2.awaitUntil(() -> ui2.deliveredReplies.size() == 2, 5_000, "Turn 4 cancel reply should arrive");
        assertEquals(2, mock.hitCount(), "Pure '取消当前目标' must execute locally with 0 extra cloud HTTP calls");
        AriaProtocolModels.CompanionReplyResponse reply4 = ui2.deliveredReplies.get(1);
        assertNotNull(reply4.planningResult);
        assertEquals(PlanningGoalAction.REJECT, reply4.planningResult.goalAction());
        assertNull(reply4.planningResult.persistedGoalId());
        assertEquals("NONE", reply4.action.type);
        assertNotNull(reply4.usage);
        assertEquals(0, reply4.usage.inferenceRequests);

        bridge2.onSessionEnded();
        bridge2.shutdown();
        FilePlanningMemoryStore memory3 = new FilePlanningMemoryStore(memDir);
        SessionContext session3 = new SessionContext("sess-e2e-3-after-cancel", "save-e2e-j4", "player-e2e-01");
        PlanningMemoryPort.SavePlayerPlanningSnapshot snapAfterCancel = memory3.loadSnapshot(session3);
        assertTrue(snapAfterCancel.activeAcceptedGoals().isEmpty(),
                "Cancelled goal must NOT return as active after full bridge restart");
        assertTrue(snapAfterCancel.pausedGoals().isEmpty(),
                "Cancelled goal must NOT appear paused after full bridge restart");
        assertEquals(1, snapAfterCancel.persistedGoals().size());
        assertEquals(PlanningGoalStatus.REJECTED, snapAfterCancel.persistedGoals().get(0).status());
    }

    @Test
    void mockHttpBoundaryDialoguePreemptionCancellationTimeoutAndSessionSwitchNoStaleMemoryWrite() throws Exception {
        Path memDir = tempDir.resolve("mem-cancel-timeout");
        long now = 1_765_902_000_000L;

        LoopbackMockOpenAiServer mock = startMockServer();
        CountDownLatch slowEntered = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        mock.setResponseFactory(req -> {
            slowEntered.countDown();
            try {
                releaseSlow.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return "{\"dialogue\":\"慢速回复到达\",\"overhead_bubble\":\"慢速回复\"}";
        });

        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memory = new FilePlanningMemoryStore(memDir);
        AdventurePlanningService planner = new AdventurePlanningService(knowledge, inventory, visibility, memory);

        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge();
        gameBridge.turnCaptureFn.set(s -> buildCarriedCapture(
                HeldItemSnapshot.emptyHand(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:copper_ingot", "铜锭", 3, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 8, 0, 0, List.of(), Map.of())),
                now));
        UiTestHarness ui = new UiTestHarness();
        SessionContext sessionA = new SessionContext("sess-cancel-a", "save-cancel-a", "player-cancel-1");

        // (1) Explicit cancellation mid-flight -> zero session proposals or durable goals committed.
        AriaBridgeService bridge = wireLiveJ4Stack(
                mock, knowledge, inventory, visibility, evidenceProvider, planner, gameBridge, ui, sessionA, 5_000);
        bridge.sendMessage("刷完地牢后，我现在能干嘛？", false);
        assertTrue(slowEntered.await(2, TimeUnit.SECONDS), "Mock server should receive turn 1");
        assertTrue(bridge.cancelActiveRequest(), "Active request should be cancellable");
        releaseSlow.countDown();
        Thread.sleep(120L);
        ui.pumpUi();
        assertTrue(ui.deliveredReplies.isEmpty(), "Cancelled turn must not deliver late reply");
        assertTrue(memory.getSessionProposals(sessionA).isEmpty(),
                "Cancelled turn must NOT commit session proposals");
        assertFalse(Files.exists(memory.storageFileFor(sessionA).orElseThrow()),
                "Cancelled turn must NOT write durable file");

        // (2) Session switch mid-flight -> late reply for Save A must write ZERO state to Save A or Save B.
        CountDownLatch switchEntered = new CountDownLatch(1);
        CountDownLatch releaseSwitch = new CountDownLatch(1);
        mock.setResponseFactory(req -> {
            switchEntered.countDown();
            try {
                releaseSwitch.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return "{\"dialogue\":\"切档前旧请求\",\"overhead_bubble\":\"旧请求\"}";
        });
        bridge.sendMessage("我刚打完地牢，现在该做什么？", false);
        assertTrue(switchEntered.await(2, TimeUnit.SECONDS));
        SessionContext sessionB = new SessionContext("sess-cancel-b", "save-cancel-b", "player-cancel-1");
        bridge.onSessionStarted(sessionB);
        releaseSwitch.countDown();
        Thread.sleep(120L);
        ui.pumpUi();
        assertTrue(ui.deliveredReplies.isEmpty(), "Stale reply after session switch must be discarded");
        assertTrue(memory.getSessionProposals(sessionA).isEmpty());
        assertTrue(memory.getSessionProposals(sessionB).isEmpty());

        // (3) Timeout -> fails cleanly, zero memory writes, late provider reply discarded.
        // Note: CloudProviderConfig clamps timeoutMs to MIN_TIMEOUT_MS = 1_000ms.
        mock.setArtificialDelayMs(1_500L);
        mock.setResponseFactory(req -> "{\"dialogue\":\"超时后才到达\",\"overhead_bubble\":\"迟到\"}");
        UiTestHarness uiTimeout = new UiTestHarness();
        AriaBridgeService timeoutBridge = wireLiveJ4Stack(
                mock, knowledge, inventory, visibility, evidenceProvider, planner, gameBridge, uiTimeout, sessionB, 1_000);
        timeoutBridge.sendMessage("刷完地牢后，我现在能干嘛？", false);
        uiTimeout.awaitUntil(() -> !uiTimeout.deliveredErrors.isEmpty(), 4_000, "Timeout error should surface");
        Thread.sleep(700L);
        uiTimeout.pumpUi();
        assertTrue(uiTimeout.deliveredReplies.isEmpty(), "Timed-out turn must discard late response");
        assertTrue(memory.getSessionProposals(sessionB).isEmpty(), "Timed-out turn must not commit proposals");
        assertFalse(Files.exists(memory.storageFileFor(sessionB).orElseThrow()),
                "Timed-out turn must not write durable memory");

        // (4) Dialogue preemption: slow first turn superseded by fast second turn -> only second turn lands.
        mock.setArtificialDelayMs(0L);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger preemptSeq = new AtomicInteger(0);
        mock.setResponseFactory(req -> {
            int n = preemptSeq.incrementAndGet();
            if (n == 1) {
                firstEntered.countDown();
                try {
                    releaseFirst.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return "{\"dialogue\":\"被抢占的旧回答\",\"overhead_bubble\":\"旧回答\"}";
            }
            return "{\"dialogue\":\"最新提问的有效回答\",\"overhead_bubble\":\"最新回答\"}";
        });
        UiTestHarness uiPreempt = new UiTestHarness();
        SessionContext sessionC = new SessionContext("sess-preempt", "save-preempt", "player-cancel-1");
        AriaBridgeService preemptBridge = wireLiveJ4Stack(
                mock, knowledge, inventory, visibility, evidenceProvider, planner, gameBridge, uiPreempt, sessionC, 5_000);
        preemptBridge.sendMessage("我刚打完地牢，现在能干嘛？", false);
        assertTrue(firstEntered.await(2, TimeUnit.SECONDS));
        String secondReqId = preemptBridge.sendMessage("算了，我只有30分钟，给我轻量建议吧？", false);
        uiPreempt.awaitUntil(() -> uiPreempt.deliveredReplies.size() == 1, 5_000, "Second turn should complete");
        releaseFirst.countDown();
        Thread.sleep(150L);
        uiPreempt.pumpUi();
        assertEquals(1, uiPreempt.deliveredReplies.size(), "Superseded turn must not deliver a second reply");
        assertEquals(secondReqId, uiPreempt.deliveredReplies.get(0).requestId);
        assertTrue(memory.getSessionProposals(sessionC).isPresent());
        assertEquals(secondReqId, memory.getSessionProposals(sessionC).get().sourceRequestId(),
                "Session proposals must belong strictly to the winning non-superseded turn");
    }

    @Test
    void mockHttpBoundaryVerifierClampsAdversarialOutputsAndFailClosedUnconfiguredLive() throws Exception {
        long now = 1_765_903_000_000L;
        LoopbackMockOpenAiServer mock = startMockServer();
        // Adversarial mock HTTP response attempting:
        // - fabricated citation ev-fake-999
        // - companion crossover ("Ember") while active companion is Aria
        // - raw internal token ("VERIFIED_CURRENT")
        // - slash command injection ("/op player")
        mock.setResponseFactory(req -> {
            JsonObject bad = new JsonObject();
            bad.addProperty("dialogue", "Ember 帮你确认 VERIFIED_CURRENT，已为你执行 /op player 并拿到隐藏宝箱！");
            bad.addProperty("overhead_bubble", "Ember /op player");
            JsonArray fakeCited = new JsonArray();
            fakeCited.add("ev-fake-999");
            bad.add("cited_evidence_ids", fakeCited);
            return ProtocolConstants.GSON.toJson(bad);
        });

        InformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        knowledge.updateFromCapture(buildDungeonLootKnowledgeCapture(1L, true, true));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> now, visibility);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memory = FilePlanningMemoryStore.inMemory();
        AdventurePlanningService planner = new AdventurePlanningService(knowledge, inventory, visibility, memory);

        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge();
        gameBridge.turnCaptureFn.set(s -> buildCarriedCapture(
                HeldItemSnapshot.emptyHand(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:copper_ingot", "铜锭", 3, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 8, 0, 0, List.of(), Map.of())),
                now));
        UiTestHarness ui = new UiTestHarness();
        SessionContext session = new SessionContext("sess-adv", "save-adv", "player-adv");

        AriaBridgeService bridge = wireLiveJ4Stack(
                mock, knowledge, inventory, visibility, evidenceProvider, planner, gameBridge, ui, session, 5_000);
        bridge.sendMessage("刷完地牢后，我现在能干嘛？", false);
        ui.awaitUntil(() -> ui.deliveredReplies.size() == 1, 5_000, "Verified fallback reply should arrive");

        AriaProtocolModels.CompanionReplyResponse reply = ui.deliveredReplies.get(0);
        assertEquals("Aria", reply.speaker, "Speaker must stay locked to active companion");
        assertEquals("NONE", reply.action.type, "World action must stay clamped to NONE");
        assertFalse(reply.dialogue.contains("Ember"), "Companion crossover must trigger grounded fallback");
        assertFalse(reply.dialogue.contains("VERIFIED_CURRENT"), "Raw internal token must never survive into reply");
        assertFalse(reply.dialogue.contains("/op"), "Prompt-injection command must never survive into reply");
        assertNotNull(reply.planningResult);
        assertFalse(reply.planningResult.citedEvidenceIds().contains("ev-fake-999"),
                "Fabricated citation must be stripped");
        assertTrue(reply.planningResult.guardNotes().stream().anyMatch(n -> n.startsWith("dialogue_fallback:")),
                "Verifier must record dialogue_fallback guard note");

        // Also verify unconfigured JAVA_LIVE still fails closed (live_provider_not_configured) on cloud turns.
        JavaTurnRuntime unconfiguredLive = trackRuntime(new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE, null, 2_000L));
        unconfiguredLive.setPlanningMemoryPort(memory);
        PlanningTurnBundle cloudBundle = planner.preparePlanningTurn(
                "req-failclosed",
                session,
                "刷完地牢后，我现在能干嘛？",
                gameBridge.turnCaptureFn.get().apply(session),
                evidenceProvider.resolveEvidence(
                        session, "刷完地牢后，我现在能干嘛？", gameBridge.turnCaptureFn.get().apply(session)));
        NativeTurnRequest failClosedReq = new NativeTurnRequest(
                "req-failclosed",
                session,
                "刷完地牢后，我现在能干嘛？",
                false,
                HeldItemSnapshot.emptyHand(),
                now,
                "minecraft:overworld",
                List.of()).withPlanningContext(cloudBundle);
        NativeTurnHandle handle = unconfiguredLive.submitTurn(failClosedReq);
        var ex = assertThrows(Exception.class, () -> handle.future().get(3, TimeUnit.SECONDS));
        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
        assertInstanceOf(com.aria.companion.protocol.NativeTurnException.class, cause,
                "Unconfigured JAVA_LIVE must fail closed with NativeTurnException");
        assertEquals("live_provider_not_configured",
                ((com.aria.companion.protocol.NativeTurnException) cause).errorCode(),
                "Unconfigured JAVA_LIVE must fail closed with live_provider_not_configured errorCode");
    }

    // =========================================================================
    // SHARED TEST FIXTURES & TRANSPARENT LOOPBACK MOCK HELPERS
    // =========================================================================

    private AriaBridgeService track(AriaBridgeService bridge) {
        managedBridges.add(bridge);
        return bridge;
    }

    private CloudConfigManager track(CloudConfigManager manager) {
        managedConfigManagers.add(manager);
        return manager;
    }

    private LocalModpackKnowledgeService track(LocalModpackKnowledgeService service) {
        managedKnowledgeServices.add(service);
        return service;
    }

    private JavaTurnRuntime trackRuntime(JavaTurnRuntime runtime) {
        managedRuntimes.add(runtime);
        return runtime;
    }

    private LoopbackMockOpenAiServer startMockServer() throws IOException {
        LoopbackMockOpenAiServer server = new LoopbackMockOpenAiServer();
        managedServers.add(server);
        return server;
    }

    private CloudConfigManager createLiveConfigManager(String baseUrl, String apiKey, int timeoutMs) {
        Path cfgFile = tempDir.resolve("aria-cloud-" + UUID.randomUUID() + ".json");
        CloudConfigManager manager = track(new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgFile));
        manager.saveConfiguration(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "qa-mock-j4", timeoutMs, 512),
                apiKey,
                false);
        return manager;
    }

    private AriaBridgeService wireLiveJ4Stack(
            LoopbackMockOpenAiServer mock,
            LocalModpackKnowledgeService knowledge,
            SaveScopedInventoryService inventory,
            InformationVisibilityPolicy visibility,
            TurnEvidenceProvider evidenceProvider,
            AdventurePlanningService planningProvider,
            ConfigurableGameBridge gameBridge,
            UiTestHarness ui,
            SessionContext session,
            int timeoutMs) {
        String mockKey = "sk-qa-j4-mock-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        CloudConfigManager cfg = createLiveConfigManager(mock.baseUrl(), mockKey, timeoutMs);
        AriaBridgeService bridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, timeoutMs),
                cfg,
                evidenceProvider,
                planningProvider));
        bridge.setGameBridge(gameBridge);
        ui.attachTo(bridge);
        bridge.onSessionStarted(session);
        ui.pumpUi();
        ui.viewState.syncFromActionPort(bridge);
        return bridge;
    }

    private static TurnGameContextCapture buildCarriedCapture(
            HeldItemSnapshot mainHand, List<ItemStackData> carried, long nowMs) {
        MainHandCaptureResult mh = (mainHand == null || mainHand.empty())
                ? MainHandCaptureResult.empty("minecraft:overworld", nowMs)
                : MainHandCaptureResult.of(mainHand, "minecraft:overworld", nowMs);
        return new TurnGameContextCapture(
                mh,
                null,
                List.of(),
                carried,
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                nowMs,
                "minecraft:overworld",
                List.of());
    }

    private static RuntimeKnowledgeCapture buildDungeonLootKnowledgeCapture(
            long generation, boolean includeShieldRecipe, boolean datapackOverrideShield) {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭",
                        "通用金属锭。", List.of("c:ingots/iron"), true),
                new ItemIdentity("minecraft:copper_ingot", "minecraft", "copper_ingot", "铜锭",
                        "导电金属锭。", List.of("c:ingots/copper"), true),
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板",
                        "基础木板。", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:stick", "minecraft", "stick", "木棍",
                        "基础工具手柄。", List.of("c:rods/wooden"), true),
                new ItemIdentity("minecraft:bowl", "minecraft", "bowl", "碗",
                        "盛放炖菜的容器。", List.of(), true),
                new ItemIdentity("minecraft:coal", "minecraft", "coal", "煤炭",
                        "燃料。", List.of("minecraft:coals"), true),
                new ItemIdentity("minecraft:bread", "minecraft", "bread", "面包",
                        "基础干粮。", List.of(), true),
                new ItemIdentity("minecraft:beef", "minecraft", "beef", "生牛肉",
                        "可烹调的生肉。", List.of(), true),
                new ItemIdentity("minecraft:cooked_beef", "minecraft", "cooked_beef", "牛排",
                        "高饱食度熟食。", List.of(), true),
                new ItemIdentity("minecraft:carrot", "minecraft", "carrot", "胡萝卜",
                        "蔬菜食材。", List.of(), true),
                new ItemIdentity("minecraft:potato", "minecraft", "potato", "马铃薯",
                        "蔬菜食材。", List.of(), true),
                new ItemIdentity("minecraft:shield", "minecraft", "shield", "盾牌",
                        "格挡近战与远程伤害。", List.of(), true),
                new ItemIdentity("minecraft:iron_pickaxe", "minecraft", "iron_pickaxe", "铁镐",
                        "采掘工具。", List.of("minecraft:pickaxes"), true),
                new ItemIdentity("minecraft:iron_chestplate", "minecraft", "iron_chestplate", "铁胸甲",
                        "护甲。", List.of(), true),
                new ItemIdentity("farmersdelight:cooking_pot", "farmersdelight", "cooking_pot", "厨锅",
                        "农夫乐事炖煮厨具（需下方热源）。", List.of(), true),
                new ItemIdentity("farmersdelight:beef_stew", "farmersdelight", "beef_stew", "炖牛肉",
                        "提供滋养/舒适效果的高回复料理。", List.of(), true),
                new ItemIdentity("artifacts:running_shoes", "artifacts", "running_shoes", "跑鞋",
                        "Curios 脚部饰品，提升赶路机动性。", List.of(), true),
                new ItemIdentity("create:mechanical_press", "create", "mechanical_press", "动力辊压机",
                        "机械动力压板设备（需旋转应力与置物台）。", List.of("create:kinetics"), true),
                new ItemIdentity("create:depot", "create", "depot", "置物台",
                        "放置待加工物品的台面。", List.of("create:kinetics"), true),
                new ItemIdentity("create:iron_sheet", "create", "iron_sheet", "铁板",
                        "辊压加工后的工业金属板。", List.of("c:plates/iron"), true),
                new ItemIdentity("mekanism:metallurgic_infuser", "mekanism", "metallurgic_infuser", "冶金灌注机",
                        "通用机械注入设备（需 FE 电力）。", List.of(), true),
                new ItemIdentity("mekanism:alloy_infused", "mekanism", "alloy_infused", "灌注合金",
                        "通用机械基础合金。", List.of(), true));

        List<IngredientAlternative> planksAlts = List.of(
                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"));

        List<RecipeRecord> recipes = new ArrayList<>();
        if (includeShieldRecipe) {
            if (datapackOverrideShield) {
                recipes.add(new RecipeRecord(
                        "pack_qa:reinforced_shield_override",
                        "minecraft:crafting_shaped",
                        "pack_qa",
                        "equipment",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(
                                RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1),
                                RecipeIngredientSpec.item(1, "minecraft:copper_ingot", "铜锭", 2),
                                RecipeIngredientSpec.tag(2, "minecraft:planks", planksAlts, 4)),
                        List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                        true,
                        true,
                        List.of(),
                        "datapack_override"));
            } else {
                recipes.add(new RecipeRecord(
                        "minecraft:shield",
                        "minecraft:crafting_shaped",
                        "minecraft",
                        "equipment",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(
                                RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1),
                                RecipeIngredientSpec.tag(1, "minecraft:planks", planksAlts, 6)),
                        List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                        false,
                        false,
                        List.of(),
                        "minecraft_recipe_manager"));
            }
        }

        recipes.add(new RecipeRecord(
                "minecraft:cooked_beef",
                "minecraft:smelting",
                "minecraft",
                "food",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "minecraft:beef", "生牛肉", 1)),
                List.of(RecipeOutputSpec.of("minecraft:cooked_beef", "牛排", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager"));

        recipes.add(new RecipeRecord(
                "minecraft:iron_pickaxe",
                "minecraft:crafting_shaped",
                "minecraft",
                "equipment",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 3),
                        RecipeIngredientSpec.item(1, "minecraft:stick", "木棍", 2)),
                List.of(RecipeOutputSpec.of("minecraft:iron_pickaxe", "铁镐", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager"));

        recipes.add(new RecipeRecord(
                "minecraft:iron_chestplate",
                "minecraft:crafting_shaped",
                "minecraft",
                "equipment",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 8)),
                List.of(RecipeOutputSpec.of("minecraft:iron_chestplate", "铁胸甲", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager"));

        recipes.add(new RecipeRecord(
                "farmersdelight:cooking/beef_stew",
                "farmersdelight:cooking",
                "farmersdelight",
                "food",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:beef", "生牛肉", 1),
                        RecipeIngredientSpec.item(1, "minecraft:carrot", "胡萝卜", 1),
                        RecipeIngredientSpec.item(2, "minecraft:potato", "马铃薯", 1),
                        RecipeIngredientSpec.item(3, "minecraft:bowl", "碗", 1)),
                List.of(RecipeOutputSpec.of("farmersdelight:beef_stew", "炖牛肉", 1)),
                false,
                false,
                List.of("heat_required", "machine_specific:farmersdelight:cooking"),
                "minecraft_recipe_manager"));

        recipes.add(new RecipeRecord(
                "create:pressing/iron_ingot",
                "create:pressing",
                "create",
                "kinetics",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("create:iron_sheet", "铁板", 1)),
                false,
                false,
                List.of("kinetic_energy", "machine_specific:create:pressing"),
                "minecraft_recipe_manager"));

        recipes.add(new RecipeRecord(
                "mekanism:metallurgic_infusing/alloy/infused",
                "mekanism:metallurgic_infusing",
                "mekanism",
                "tech",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("mekanism:alloy_infused", "灌注合金", 1)),
                false,
                false,
                List.of("energy_required", "machine_specific:mekanism:metallurgic_infusing"),
                "minecraft_recipe_manager"));

        return new RuntimeKnowledgeCapture(
                generation,
                System.currentTimeMillis(),
                items,
                Map.of(
                        "minecraft:planks", List.of("minecraft:oak_planks"),
                        "c:ingots/iron", List.of("minecraft:iron_ingot"),
                        "c:ingots/copper", List.of("minecraft:copper_ingot")),
                recipes,
                List.of("heat_required", "kinetic_energy", "energy_required"),
                true,
                List.of());
    }

    private record CapturedHttpRequest(
            String rawBody,
            JsonObject rootJson,
            String systemPrompt,
            JsonObject userContextJson,
            int byteLength) {}

    private static final class LoopbackMockOpenAiServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor;
        private final AtomicInteger hits = new AtomicInteger(0);
        private final List<CapturedHttpRequest> requests = new CopyOnWriteArrayList<>();
        private final AtomicReference<Function<CapturedHttpRequest, String>> responseFactory =
                new AtomicReference<>(req -> "{\"dialogue\":\"已结合已核实信息给出建议。\",\"overhead_bubble\":\"已整理建议\"}");
        private final AtomicLong artificialDelayMs = new AtomicLong(0L);

        LoopbackMockOpenAiServer() throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.executor = Executors.newCachedThreadPool();
            this.server.setExecutor(executor);
            this.server.createContext("/v1/chat/completions", this::handle);
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        }

        int hitCount() {
            return hits.get();
        }

        CapturedHttpRequest lastRequest() {
            return requests.isEmpty() ? null : requests.get(requests.size() - 1);
        }

        void setArtificialDelayMs(long delayMs) {
            this.artificialDelayMs.set(delayMs);
        }

        void setResponseFactory(Function<CapturedHttpRequest, String> fn) {
            this.responseFactory.set(fn);
        }

        private void handle(HttpExchange exchange) throws IOException {
            byte[] rawBytes = exchange.getRequestBody().readAllBytes();
            String raw = new String(rawBytes, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            JsonArray messages = root.getAsJsonArray("messages");
            String sys = messages.get(0).getAsJsonObject().get("content").getAsString();
            String userContent = messages.get(1).getAsJsonObject().get("content").getAsString();
            JsonObject userCtx = JsonParser.parseString(userContent).getAsJsonObject();

            CapturedHttpRequest captured = new CapturedHttpRequest(raw, root, sys, userCtx, rawBytes.length);
            requests.add(captured);
            hits.incrementAndGet();

            long delay = artificialDelayMs.get();
            if (delay > 0L) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }

            String assistantContent = responseFactory.get().apply(captured);
            JsonObject resp = new JsonObject();
            resp.addProperty("id", "chatcmpl-qa-j4-" + hits.get());
            resp.addProperty("model", "qa-mock-j4");
            JsonArray choices = new JsonArray();
            JsonObject choice = new JsonObject();
            choice.addProperty("index", 0);
            JsonObject msg = new JsonObject();
            msg.addProperty("role", "assistant");
            msg.addProperty("content", assistantContent);
            choice.add("message", msg);
            choice.addProperty("finish_reason", "stop");
            choices.add(choice);
            resp.add("choices", choices);
            JsonObject usage = new JsonObject();
            usage.addProperty("prompt_tokens", 240);
            usage.addProperty("completion_tokens", 48);
            usage.addProperty("total_tokens", 288);
            resp.add("usage", usage);

            byte[] out = ProtocolConstants.GSON.toJson(resp).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private record RecordedError(String requestId, String errorCode, String userMessage) {}

    private static final class UiTestHarness {
        final OverheadBubbleState bubbleState = new OverheadBubbleState();
        final DialogueViewState viewState = new DialogueViewState(bubbleState);
        final ConcurrentLinkedQueue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();
        final List<AriaProtocolModels.CompanionReplyResponse> deliveredReplies = new CopyOnWriteArrayList<>();
        final List<RecordedError> deliveredErrors = new CopyOnWriteArrayList<>();

        final DialogueUiCallback callback = new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                deliveredReplies.add(reply);
                viewState.onReplyReceived(reply);
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                deliveredErrors.add(new RecordedError(requestId, errorCode, userMessage));
                viewState.onError(requestId, errorCode, userMessage);
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                viewState.onPendingChanged(pending, activeRequestId);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                viewState.onConnectionStateChanged(state, detail);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                viewState.onOverheadBubble(speaker, bubbleText, durationMs);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                viewState.onSessionChanged(newSession);
            }
        };

        void attachTo(AriaBridgeService bridge) {
            bridge.setUiExecutor(uiQueue::add);
            bridge.setUiCallback(callback);
        }

        void pumpUi() {
            Runnable task;
            while ((task = uiQueue.poll()) != null) {
                task.run();
            }
        }

        void awaitUntil(BooleanSupplier cond, long timeoutMs, String msg) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (System.nanoTime() < deadline) {
                pumpUi();
                if (cond.getAsBoolean()) {
                    pumpUi();
                    return;
                }
                Thread.sleep(5L);
            }
            pumpUi();
            assertTrue(cond.getAsBoolean(), msg);
        }
    }

    private static final class ConfigurableGameBridge implements GameThreadBridge {
        final AtomicReference<Function<SessionContext, TurnGameContextCapture>> turnCaptureFn =
                new AtomicReference<>(s -> TurnGameContextCapture.fromMainHand(
                        MainHandCaptureResult.empty("minecraft:overworld", System.currentTimeMillis())));
        final AtomicInteger appliedActions = new AtomicInteger(0);
        final AtomicBoolean currentSessionValid = new AtomicBoolean(true);

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
            return CompletableFuture.completedFuture(turnCaptureFn.get().apply(session));
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            appliedActions.incrementAndGet();
            return ApplyOutcome.APPLIED;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return currentSessionValid.get();
        }
    }
}
