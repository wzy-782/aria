package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Real MC 1.21.1 + NeoForge 21.1.268 L3 GameTest for Aria J4 first-playable adventure planning:
 * raw dungeon loot -> evidenced routes -> ordinal selection (0 cloud calls) -> restart persistence
 * -> pick up real modded machine -> updated recommendation without overwriting confirmed goal.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class J4AdventurePlanningGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.j4");

    private J4AdventurePlanningGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j4FirstPlayableLootSelectionRestartAndMachineReplan(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel level = helper.getLevel();
        HttpServer mockHttp = null;
        AriaBridgeService bridge1 = null;
        AriaBridgeService bridge2 = null;
        CloudConfigManager cfgManager1 = null;
        CloudConfigManager cfgManager2 = null;
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        Path tmpRoot = null;

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaJ4Player"));
        String saveId = "save-j4-live-" + playerUuid.toString().substring(0, 8);
        SessionContext session1 = new SessionContext("sess-j4-1", saveId, playerUuid.toString());
        SessionContext session2 = new SessionContext("sess-j4-2", saveId, playerUuid.toString());
        BlockPos absChest = helper.absolutePos(new BlockPos(2, 2, 2));

        try {
            tmpRoot = Files.createTempDirectory("aria-j4-gametest");
            Path memoryDir = tmpRoot.resolve("memory");
            Path cfgPath = tmpRoot.resolve("aria-cloud.json");

            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                    server.getRecipeManager(), server.registryAccess(), server.getResourceManager(), 1L);
            knowledge.updateFromCapture(capture);

            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
            DefaultTurnEvidenceProvider evidenceProvider =
                    new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
            FilePlanningMemoryStore memoryStore1 = new FilePlanningMemoryStore(memoryDir);
            AdventurePlanningService planning1 =
                    new AdventurePlanningService(knowledge, inventory, visibility, memoryStore1);

            AtomicInteger httpHits = new AtomicInteger(0);
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                exchange.getRequestBody().readAllBytes();
                int hit = httpHits.incrementAndGet();
                String content = hit == 1
                        ? "{\"dialogue\":\"刚刷完地牢回来，先推荐两条见效快的路线：第一条直接改善日常补给，第二条用现货先补齐防护装备，先打开营地箱子核对材料再定目标。\",\"overhead_bubble\":\"先看这两条路线\"}"
                        : "{\"dialogue\":\"你刚捡到了动力辊压机，可以省掉造机身这一步，但现在只确认持有机器、尚未安装也还没确认旋转应力动力源，建议先保留原目标并核对水车或传动件后再决定是否调整。\",\"overhead_bubble\":\"新机器还差动力源\"}";
                String resp = "{\"id\":\"j4-gt-" + hit + "\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                        + com.aria.companion.protocol.ProtocolConstants.GSON.toJson(content)
                        + "}}],\"usage\":{\"prompt_tokens\":310,\"completion_tokens\":48,\"total_tokens\":358}}";
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            mockHttp.start();

            String mockEndpoint = "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1";
            cfgManager1 = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgPath);
            cfgManager1.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mockEndpoint, "j4-gt-model", 5_000, 512),
                    "sk-gametest-j4-ephemeral",
                    false);

            // Populate real dungeon loot in chest + player backpack (NO pre-filled routes!)
            Item cookingPot = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("farmersdelight:cooking_pot"))
                    .filter(it -> it != Items.AIR).orElse(Items.FURNACE);
            Item runningShoes = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("artifacts:running_shoes"))
                    .filter(it -> it != Items.AIR).orElse(Items.IRON_BOOTS);
            Item mechPress = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("create:mechanical_press"))
                    .filter(it -> it != Items.AIR).orElse(Items.ANVIL);

            player.getInventory().clearContent();
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_PICKAXE, 1));
            player.getInventory().setItem(1, new ItemStack(Items.IRON_INGOT, 4));
            player.getInventory().setItem(2, new ItemStack(Items.OAK_PLANKS, 8));
            player.getInventory().setItem(3, new ItemStack(Items.BOWL, 2));
            player.getInventory().setItem(4, new ItemStack(Items.COAL, 6));

            level.setBlock(absChest.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absChest, Blocks.CHEST.defaultBlockState(), 2);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(absChest);
            helper.assertTrue(chestBe != null, "Expected real ChestBlockEntity");
            chestBe.setItem(0, new ItemStack(cookingPot, 1));
            chestBe.setItem(1, new ItemStack(runningShoes, 1));
            chestBe.setItem(2, new ItemStack(Items.BEEF, 5));
            chestBe.setItem(3, new ItemStack(Items.CARROT, 4));
            chestBe.setItem(4, new ItemStack(Items.POTATO, 4));

            // Observe dungeon chest passively -> 0 cloud calls
            MenuProvider mp = level.getBlockState(absChest).getMenuProvider(level, absChest);
            AbstractContainerMenu menu = mp.createMenu(11, player.getInventory(), player);
            player.containerMenu = menu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, menu));
            TurnGameContextCapture duringOpen = SnapshotCapture.captureTurnContextOnServerThread(player, session1);
            if (duringOpen.openContainerNow() != null) {
                inventory.recordContainerObservation(session1, duringOpen.openContainerNow());
            }
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, menu));
            player.containerMenu = player.inventoryMenu;
            helper.assertTrue(httpHits.get() == 0, "Passive chest observation must trigger 0 cloud calls");

            AriaConfig ariaConfig = AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000);
            bridge1 = McRegistrationHooks.createBridgeService(ariaConfig, cfgManager1, evidenceProvider, planning1);
            bridge1.setGameBridge(liveGameBridge(server, player, session1));
            bridge1.onSessionStarted(session1);

            // Turn 1: "刷完地牢后，我现在能干嘛？" -> 1..3 evidenced routes, PROPOSE_ONLY, 0 persisted goals
            AriaProtocolModels.CompanionReplyResponse turn1 = sendAndAwait(helper, bridge1, "刷完地牢后，我现在能干嘛？");
            helper.assertTrue(turn1.planningResult != null && turn1.planningResult.planningActive(),
                    "Turn 1 must activate J4 planning");
            int routeCount = turn1.planningResult.proposedRoutes().size();
            helper.assertTrue(routeCount >= 2 && routeCount <= 3,
                    "Expected 2..3 routes from dungeon loot, got " + routeCount);
            helper.assertTrue(turn1.planningResult.goalAction() == PlanningGoalAction.PROPOSE_ONLY,
                    "Turn 1 must be PROPOSE_ONLY, got " + turn1.planningResult.goalAction());
            helper.assertTrue(turn1.planningResult.persistedGoalId() == null,
                    "Turn 1 must not persist goal before player selection");
            helper.assertTrue(httpHits.get() == 1, "Turn 1 should execute 1 cloud call, got " + httpHits.get());
            helper.assertTrue(memoryStore1.loadSnapshot(session1).activeAcceptedGoals().isEmpty(),
                    "Disk memory must remain empty before selection");

            String expectedSecondRouteId = turn1.planningResult.proposedRoutes().get(1).routeId();

            // Turn 2: Player picks "第二个" -> local zero-cloud fast path persists selected goal!
            AriaProtocolModels.CompanionReplyResponse turn2 = sendAndAwait(helper, bridge1, "我选第二个");
            helper.assertTrue(turn2.planningResult != null
                            && turn2.planningResult.goalAction() == PlanningGoalAction.PERSIST_SELECTED,
                    "Turn 2 must persist explicitly selected route");
            helper.assertTrue(expectedSecondRouteId.equals(turn2.planningResult.persistedGoalId()),
                    "Ordinal selection '第二个' must bind to displayed route #2: expected=" + expectedSecondRouteId
                            + ", actual=" + turn2.planningResult.persistedGoalId());
            helper.assertTrue(httpHits.get() == 1,
                    "Explicit local selection must NOT trigger extra cloud call, actual hits=" + httpHits.get());

            bridge1.onSessionEnded();
            bridge1.shutdown();
            bridge1 = null;
            cfgManager1.shutdown();
            cfgManager1 = null;

            // Simulated restart: brand-new FilePlanningMemoryStore + AdventurePlanningService + Bridge
            FilePlanningMemoryStore memoryStoreAfterRestart = new FilePlanningMemoryStore(memoryDir);
            PlanningMemoryPort.SavePlayerPlanningSnapshot restored = memoryStoreAfterRestart.loadSnapshot(session2);
            helper.assertTrue(restored.activeAcceptedGoals().size() == 1
                            && expectedSecondRouteId.equals(restored.activeAcceptedGoals().get(0).routeId()),
                    "Accepted goal must survive restart cleanly");
            helper.assertTrue(restored.activeSessionProposals() == null,
                    "Ephemeral session proposals must NOT persist across restart");

            // Player picks up a real modded machine (create:mechanical_press) -> still 0 extra cloud calls before asking!
            player.getInventory().setItem(5, new ItemStack(mechPress, 1));
            helper.assertTrue(httpHits.get() == 1, "Picking up machine must trigger 0 background cloud calls");

            cfgManager2 = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgPath);
            cfgManager2.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mockEndpoint, "j4-gt-model", 5_000, 512),
                    "sk-gametest-j4-ephemeral",
                    false);
            AdventurePlanningService planning2 =
                    new AdventurePlanningService(knowledge, inventory, visibility, memoryStoreAfterRestart);
            bridge2 = McRegistrationHooks.createBridgeService(ariaConfig, cfgManager2, evidenceProvider, planning2);
            bridge2.setGameBridge(liveGameBridge(server, player, session2));
            bridge2.onSessionStarted(session2);

            // Turn 3: Ask again after picking up machine -> updates recommendation, keeps prior goal intact
            AriaProtocolModels.CompanionReplyResponse turn3 =
                    sendAndAwait(helper, bridge2, "我又捡到一台动力辊压机，现在该怎么更新建议？");
            helper.assertTrue(turn3.planningResult != null && turn3.planningResult.planningActive(),
                    "Turn 3 must activate planning re-evaluation");
            helper.assertTrue("NONE".equals(turn3.action.type), "World action must stay NONE");
            helper.assertTrue(httpHits.get() == 2, "Turn 3 should execute 1 cloud call (total 2), got " + httpHits.get());
            boolean anyMachineNotMarkedReady = turn3.planningResult.proposedRoutes().stream()
                    .filter(r -> r.feasibility().requiresMachineOrFacility())
                    .allMatch(r -> r.feasibility().readyToRunNowStatus() != EvidenceStatus.VERIFIED_CURRENT);
            helper.assertTrue(anyMachineNotMarkedReady,
                    "Machine route without verified placement/power must NOT be marked VERIFIED_CURRENT ready");
            List<PersistedGoalRecord> goalsAfterTurn3 = memoryStoreAfterRestart.loadSnapshot(session2).activeAcceptedGoals();
            helper.assertTrue(goalsAfterTurn3.size() == 1 && expectedSecondRouteId.equals(goalsAfterTurn3.get(0).routeId()),
                    "Existing accepted goal must stay preserved until player confirms replacement");

            LOGGER.info("[ARIA_J4_GAMETEST] First-playable vertical slice OK: routes={}, selected={}, cloudHits={}",
                    routeCount, expectedSecondRouteId, httpHits.get());
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("j4FirstPlayableLootSelectionRestartAndMachineReplan failed: " + ex.getMessage());
        } finally {
            player.containerMenu = player.inventoryMenu;
            player.getInventory().clearContent();
            level.removeBlock(absChest, false);
            if (bridge1 != null) {
                bridge1.shutdown();
            }
            if (bridge2 != null) {
                bridge2.shutdown();
            }
            if (cfgManager1 != null) {
                cfgManager1.shutdown();
            }
            if (cfgManager2 != null) {
                cfgManager2.shutdown();
            }
            if (mockHttp != null) {
                mockHttp.stop(0);
            }
            knowledge.shutdown();
            deleteQuietly(tmpRoot);
        }
    }

    /**
     * Real MC 1.21.1 + NeoForge 21.1.268 L3 GameTest for AI-driven open-ended planning:
     * multi-round bounded tool loop (real Team B exploration + real 22-mod registry + fail-closed
     * Team F UNAVAILABLE fallback) -> novel AI route admitted without Java template ->
     * natural selection (0 cloud calls) -> disk restart -> recall (0 cloud calls) -> cancel (0 cloud calls).
     */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j4AiDrivenOpenEndedMultiRoundToolLoopAndGoalLifecycle(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel level = helper.getLevel();
        HttpServer mockHttp = null;
        AriaBridgeService bridge1 = null;
        AriaBridgeService bridge2 = null;
        CloudConfigManager cfgManager1 = null;
        CloudConfigManager cfgManager2 = null;
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        Path tmpRoot = null;

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaAiPlanPlayer"));
        String saveId = "save-ai-live-" + playerUuid.toString().substring(0, 8);
        SessionContext session1 = new SessionContext("sess-ai-1", saveId, playerUuid.toString());
        SessionContext session2 = new SessionContext("sess-ai-2", saveId, playerUuid.toString());

        try {
            tmpRoot = Files.createTempDirectory("aria-ai-plan-gametest");
            Path memoryDir = tmpRoot.resolve("memory");
            Path cfgPath = tmpRoot.resolve("aria-cloud.json");

            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                    server.getRecipeManager(), server.registryAccess(), server.getResourceManager(), 1L);
            knowledge.updateFromCapture(capture);

            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
            SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
            DefaultExternalKnowledgeLookupService externalLookup = new DefaultExternalKnowledgeLookupService();
            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                    knowledge, inventory, visibility, null, externalLookup, exploration);

            // Real passive observation of an exploration ruin (COMPLETED_UNKNOWN, zero coordinates)
            long nowMs = System.currentTimeMillis();
            exploration.recordObservation(
                    session1,
                    new ExplorationObservation(
                            ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                            "minecraft:ruined_portal",
                            "荒野废弃传送门遗迹",
                            "minecraft",
                            "minecraft:overworld",
                            "minecraft:plains",
                            ExplorationObservation.EncounterState.COMPLETED_UNKNOWN,
                            VisibilityLevel.PUBLIC,
                            nowMs,
                            nowMs,
                            1,
                            "live_player_sighting"));

            // Real held modded item (fallback to iron_sword if absent)
            Item heldItem = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("artifacts:running_shoes"))
                    .filter(it -> it != Items.AIR)
                    .orElse(Items.IRON_SWORD);
            String heldItemId = BuiltInRegistries.ITEM.getKey(heldItem).toString();
            player.getInventory().clearContent();
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(heldItem, 1));
            player.getInventory().setItem(1, new ItemStack(Items.TORCH, 12));
            player.getInventory().setItem(2, new ItemStack(Items.BREAD, 8));

            DefaultPlanningToolExecutor toolExecutor = new DefaultPlanningToolExecutor(
                    knowledge,
                    inventory,
                    exploration,
                    externalLookup,
                    visibility,
                    ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                    PlanningToolExecutorPort.PlanningLoopConfig.defaults());
            RouteProposalAdmissionValidator admissionValidator =
                    new RouteProposalAdmissionValidator(knowledge, inventory, exploration, visibility);

            FilePlanningMemoryStore memoryStore1 = new FilePlanningMemoryStore(memoryDir);
            AdventurePlanningService planning1 = new AdventurePlanningService(
                    knowledge,
                    inventory,
                    visibility,
                    memoryStore1,
                    exploration,
                    externalLookup,
                    toolExecutor,
                    admissionValidator);

            AtomicInteger httpHits = new AtomicInteger(0);
            AtomicReference<String> round2HttpBody = new AtomicReference<>("");
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                int hit = httpHits.incrementAndGet();
                String content;
                if (hit == 1) {
                    // Round 1: request local observation + mod identification + unavailable external docs
                    content = "{\"tool_requests\":["
                            + "{\"call_id\":\"gt-c1\",\"tool_name\":\"query_observations\",\"arguments\":{\"kind\":\"STRUCTURE\"},\"reason\":\"check observed ruins\"},"
                            + "{\"call_id\":\"gt-c2\",\"tool_name\":\"identify_mod\",\"arguments\":{\"registry_id\":"
                            + com.aria.companion.protocol.ProtocolConstants.GSON.toJson(heldItemId)
                            + "},\"reason\":\"identify held item\"},"
                            + "{\"call_id\":\"gt-c3\",\"tool_name\":\"lookup_mod_documentation\",\"arguments\":{\"query\":\"ruined_portal\"},\"reason\":\"check public guide\"}"
                            + "]}";
                } else {
                    round2HttpBody.set(reqBody);
                    // Extract a real observation/local evidence id present in Round 2 payload (no hardcoded guesses)
                    String citedObsId = "";
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("\"evidence_id\"\\s*:\\s*\"(ev-[a-zA-Z0-9_.:-]+)\"")
                            .matcher(reqBody);
                    while (m.find()) {
                        String id = m.group(1);
                        if (id.contains("obs") || citedObsId.isEmpty()) {
                            citedObsId = id;
                            if (id.contains("obs")) {
                                break;
                            }
                        }
                    }
                    String refsJson = citedObsId.isEmpty()
                            ? "[]"
                            : "[" + com.aria.companion.protocol.ProtocolConstants.GSON.toJson(citedObsId) + "]";
                    // Round 2: propose a novel AI exploration route NOT hardcoded in RouteCandidateEngine
                    content = "{\"dialogue\":\"结合你刚观察到的荒野废弃传送门遗迹和手头火把补给，建议先重访那处遗迹摸清周边情况（是否探索完仍待现场核对，外部文档服务当前未接入）。\","
                            + "\"overhead_bubble\":\"重访荒野遗迹\","
                            + "\"proposed_routes\":[{"
                            + "\"route_id\":\"ai_live_revisit_ruin\","
                            + "\"title\":\"重访已发现的荒野遗迹并核对周边\","
                            + "\"objective_kind\":\"exploration\","
                            + "\"why_worth_it\":\"利用已有火把与面包先确认先前见过的遗迹情况，无需建厂\","
                            + "\"explanation\":\"基于本档公开探索记录提出的探索路线，不臆测未开箱内容\","
                            + "\"immediate_verifiable_step\":\"带上火把和面包返回之前观察到的荒野废弃传送门遗迹，先在安全位置观察周边环境。\","
                            + "\"local_evidence_refs\":" + refsJson + ","
                            + "\"external_evidence_refs\":[],"
                            + "\"confirmed_available_resources\":[\"minecraft:torch x12\",\"minecraft:bread x8\"],"
                            + "\"confirmed_missing_resources\":[],"
                            + "\"unknown_prerequisites\":[\"尚未确认遗迹是否已探索完以及周边危险程度\"],"
                            + "\"estimated_effort\":\"低\""
                            + "}]}";
                }
                String resp = "{\"id\":\"ai-gt-" + hit + "\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                        + com.aria.companion.protocol.ProtocolConstants.GSON.toJson(content)
                        + "}}],\"usage\":{\"prompt_tokens\":380,\"completion_tokens\":90,\"total_tokens\":470}}";
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            mockHttp.start();

            String mockEndpoint = "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1";
            cfgManager1 = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgPath);
            cfgManager1.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mockEndpoint, "ai-gt-model", 5_000, 512),
                    "sk-gametest-ai-ephemeral",
                    false);

            AriaConfig config = AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000);
            bridge1 = McRegistrationHooks.createBridgeService(config, cfgManager1, evidenceProvider, planning1);
            bridge1.setGameBridge(liveGameBridge(server, player, session1));
            bridge1.onSessionStarted(session1);

            // Passive setup must have caused 0 cloud calls
            helper.assertTrue(httpHits.get() == 0, "Passive setup must cause 0 cloud calls, got " + httpHits.get());

            // Turn 1: Broad open-ended ask -> 2-round tool-assisted AI proposal
            AriaProtocolModels.CompanionReplyResponse turn1 = sendAndAwait(helper, bridge1, "我现在该干什么？");
            helper.assertTrue(turn1.planningResult != null && turn1.planningResult.planningActive(),
                    "Turn 1 must activate open-ended planning");
            helper.assertTrue("NONE".equals(turn1.action.type), "World action must remain NONE");
            helper.assertTrue(httpHits.get() == 2, "Expected 2 HTTP rounds (tool call + final proposal), got " + httpHits.get());
            helper.assertTrue(turn1.planningResult.planningRoundsExecuted() == 2,
                    "Expected planningRoundsExecuted == 2, got " + turn1.planningResult.planningRoundsExecuted());
            helper.assertTrue(turn1.planningResult.externalRetrievalsExecuted() == 0,
                    "UNAVAILABLE Team F port must execute 0 external retrievals");
            helper.assertTrue(turn1.planningResult.aiDrivenRoutesAdmitted(),
                    "Novel AI exploration route must be admitted");
            helper.assertTrue(turn1.planningResult.goalAction() == PlanningGoalAction.PROPOSE_ONLY,
                    "Turn 1 must remain PROPOSE_ONLY");
            helper.assertTrue(turn1.planningResult.persistedGoalId() == null,
                    "Turn 1 must NOT persist goal before explicit confirmation");
            helper.assertTrue(round2HttpBody.get().contains("EXTERNAL_SERVICE_UNAVAILABLE")
                            || round2HttpBody.get().contains("tool_history"),
                    "Round 2 payload must include tool_history from Round 1");
            helper.assertTrue(!turn1.planningResult.proposedRoutes().isEmpty(),
                    "Expected admitted AI route in proposedRoutes");
            PlannedRouteCandidate admittedRoute = turn1.planningResult.proposedRoutes().get(0);
            helper.assertTrue("ai_live_revisit_ruin".equals(admittedRoute.routeId()),
                    "Expected novel AI route id ai_live_revisit_ruin, got " + admittedRoute.routeId());
            helper.assertTrue(admittedRoute.routeOrigin() == RouteOrigin.AI_LOCAL_GROUNDED,
                    "Expected AI_LOCAL_GROUNDED origin, got " + admittedRoute.routeOrigin());
            helper.assertTrue("exploration".equals(admittedRoute.objectiveKind()),
                    "Expected objectiveKind=exploration, got " + admittedRoute.objectiveKind());

            // Turn 2: Natural selection ("就做第一个吧。") -> 0 cloud calls, persists novel AI route!
            AriaProtocolModels.CompanionReplyResponse turn2 = sendAndAwait(helper, bridge1, "就做第一个吧。");
            helper.assertTrue(httpHits.get() == 2, "Local selection must trigger 0 cloud calls, got " + httpHits.get());
            helper.assertTrue(turn2.planningResult.goalAction() == PlanningGoalAction.PERSIST_SELECTED,
                    "Turn 2 must persist selected AI route");
            helper.assertTrue("ai_live_revisit_ruin".equals(turn2.planningResult.persistedGoalId()),
                    "Turn 2 must persist ai_live_revisit_ruin");

            // Simulated restart: fresh FilePlanningMemoryStore from disk + bridge2
            bridge1.shutdown();
            bridge1 = null;
            cfgManager1.shutdown();
            cfgManager1 = null;

            FilePlanningMemoryStore memoryAfterRestart = new FilePlanningMemoryStore(memoryDir);
            PlanningMemoryPort.SavePlayerPlanningSnapshot reloaded = memoryAfterRestart.loadSnapshot(session2);
            helper.assertTrue(reloaded.activeAcceptedGoals().size() == 1,
                    "Novel AI goal must survive save reload");
            PersistedGoalRecord restoredGoal = reloaded.activeAcceptedGoals().get(0);
            helper.assertTrue("ai_live_revisit_ruin".equals(restoredGoal.routeId()),
                    "Restored goal routeId mismatch: " + restoredGoal.routeId());
            helper.assertTrue(restoredGoal.routeOrigin() == RouteOrigin.AI_LOCAL_GROUNDED,
                    "Restored goal must preserve routeOrigin AI_LOCAL_GROUNDED");
            helper.assertTrue("exploration".equals(restoredGoal.objectiveKind()),
                    "Restored goal must preserve objectiveKind exploration");

            cfgManager2 = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgPath);
            cfgManager2.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mockEndpoint, "ai-gt-model", 5_000, 512),
                    "sk-gametest-ai-ephemeral-2",
                    false);
            AdventurePlanningService planning2 = new AdventurePlanningService(
                    knowledge,
                    inventory,
                    visibility,
                    memoryAfterRestart,
                    exploration,
                    externalLookup,
                    toolExecutor,
                    admissionValidator);
            bridge2 = McRegistrationHooks.createBridgeService(config, cfgManager2, evidenceProvider, planning2);
            bridge2.setGameBridge(liveGameBridge(server, player, session2));
            bridge2.onSessionStarted(session2);

            // Turn 3: Natural recall ("之前我们准备做什么来着？") -> 0 cloud calls
            AriaProtocolModels.CompanionReplyResponse turn3 = sendAndAwait(helper, bridge2, "之前我们准备做什么来着？");
            helper.assertTrue(httpHits.get() == 2, "Pure recall must trigger 0 cloud calls, got " + httpHits.get());
            helper.assertTrue(turn3.dialogue != null && turn3.dialogue.contains("重访已发现的荒野遗迹"),
                    "Recall reply must accurately name restored novel AI goal, got: " + turn3.dialogue);

            // Turn 4: Natural cancellation ("算了，不做这个了。") -> 0 cloud calls, goal stays cancelled across reload
            AriaProtocolModels.CompanionReplyResponse turn4 = sendAndAwait(helper, bridge2, "算了，不做这个了。");
            helper.assertTrue(httpHits.get() == 2, "Pure local cancellation must trigger 0 cloud calls, got " + httpHits.get());
            helper.assertTrue(turn4.planningResult.goalAction() == PlanningGoalAction.REJECT,
                    "Turn 4 must emit REJECT for natural cancellation");

            FilePlanningMemoryStore memoryAfterCancelReload = new FilePlanningMemoryStore(memoryDir);
            helper.assertTrue(memoryAfterCancelReload.loadSnapshot(session2).activeAcceptedGoals().isEmpty(),
                    "Cancelled novel AI goal must stay absent after second reload");

            LOGGER.info("[ARIA_AI_GAMETEST] AI-driven open-ended multi-round tool loop + persistence lifecycle OK: "
                    + "held={}, rounds={}, cloudHits={}",
                    heldItemId, turn1.planningResult.planningRoundsExecuted(), httpHits.get());
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("j4AiDrivenOpenEndedMultiRoundToolLoopAndGoalLifecycle failed: " + ex.getMessage());
        } finally {
            player.getInventory().clearContent();
            if (bridge1 != null) {
                bridge1.shutdown();
            }
            if (bridge2 != null) {
                bridge2.shutdown();
            }
            if (cfgManager1 != null) {
                cfgManager1.shutdown();
            }
            if (cfgManager2 != null) {
                cfgManager2.shutdown();
            }
            if (mockHttp != null) {
                mockHttp.stop(0);
            }
            knowledge.shutdown();
            deleteQuietly(tmpRoot);
        }
    }

    private static GameThreadBridge liveGameBridge(
            MinecraftServer server, ServerPlayer player, SessionContext activeSession) {
        return new GameThreadBridge() {
            @Override
            public void runOnServerThread(Runnable task) {
                if (server.isSameThread()) {
                    task.run();
                } else {
                    server.execute(task);
                }
            }

            @Override
            public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                return CompletableFuture.completedFuture(
                        SnapshotCapture.captureOnServerThread(player, s, List.of(), List.of(), List.of()));
            }

            @Override
            public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext s) {
                return CompletableFuture.completedFuture(SnapshotCapture.captureMainHandOnServerThread(player));
            }

            @Override
            public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext s) {
                return CompletableFuture.completedFuture(SnapshotCapture.captureTurnContextOnServerThread(player, s));
            }

            @Override
            public ApplyOutcome applyCompanionActionOnServerThread(
                    SessionContext s, com.aria.companion.protocol.AllowedActionType action, String reason) {
                return ApplyOutcome.REJECTED_STALE;
            }

            @Override
            public boolean summonOrCallCompanion(SessionContext s) {
                return true;
            }

            @Override
            public void showOverheadBubbleOnCompanion(SessionContext s, String bubbleText, long durationMs) {}

            @Override
            public boolean isSessionStillCurrent(SessionContext s) {
                return activeSession.equals(s);
            }
        };
    }

    private static AriaProtocolModels.CompanionReplyResponse sendAndAwait(
            GameTestHelper helper, AriaBridgeService bridge, String message) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<AriaProtocolModels.CompanionReplyResponse> replyRef = new AtomicReference<>();
        AtomicReference<String> errRef = new AtomicReference<>("");
        bridge.setUiCallback(new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                replyRef.set(reply);
                latch.countDown();
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                errRef.set(errorCode + ":" + userMessage);
                latch.countDown();
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {}

            @Override
            public void onConnectionStateChanged(
                    com.aria.companion.protocol.ConnectionState state, String detail) {}

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

            @Override
            public void onSessionChanged(SessionContext newSession) {}
        });
        bridge.sendMessage(message, false);
        helper.assertTrue(latch.await(8, TimeUnit.SECONDS), "Timed out waiting for reply to: " + message);
        helper.assertTrue(replyRef.get() != null, "Expected reply without error for '" + message + "', err=" + errRef.get());
        return replyRef.get();
    }

    private static void deleteQuietly(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup.
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }
}
