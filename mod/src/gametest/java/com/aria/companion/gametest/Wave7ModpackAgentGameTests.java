package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.NeoForgeModInspectionService;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackInspectionPort.DimensionInfo;
import com.aria.companion.protocol.ModpackInspectionPort.EntityInfo;
import com.aria.companion.protocol.ModpackInspectionPort.ItemMechanics;
import com.aria.companion.protocol.ModpackInspectionPort.ModBehaviorSummary;
import com.aria.companion.protocol.ModpackInspectionPort.ModDataEntry;
import com.aria.companion.protocol.ModpackInspectionPort.ModDataRead;
import com.aria.companion.protocol.ModpackInspectionPort.ModSummary;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackOverview;
import com.aria.companion.protocol.ModpackInspectionPort.Page;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnTracePort;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalGuideIndex;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Headless NeoForge 1.21.1 GameTests for Wave 7 modpack awareness, live runtime item mechanics,
 * owning-mod datapack JSON / ASM bytecode inspection, native tool-calling turns, and /aria trace.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave7ModpackAgentGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.wave7");

    private Wave7ModpackAgentGameTests() {}

    @GameTest(template = "empty", batch = "wave7_01", timeoutTicks = 400)
    public static void w7_01LiveCatalogOverviewDimensionsAndEntities(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        try {
            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L);
            knowledge.updateFromCapture(capture);

            ModpackOverview overview = knowledge.getModpackOverview(30);
            helper.assertTrue(overview.indexReady(), "Expected indexReady");
            helper.assertTrue(overview.totalMods() >= 15, "Expected >= 15 loaded mods, got " + overview.totalMods());
            helper.assertTrue(overview.contentModCount() >= 5,
                    "Expected >= 5 content mods, got " + overview.contentModCount());
            helper.assertTrue(overview.totalEntities() >= 80,
                    "Expected >= 80 registered entities, got " + overview.totalEntities());

            Set<String> topIds = overview.topContentMods().stream()
                    .map(ModSummary::modId)
                    .collect(Collectors.toSet());
            for (String expected : List.of("create", "mekanism", "farmersdelight", "apotheosis", "artifacts")) {
                helper.assertTrue(topIds.contains(expected),
                        "Expected fixture content mod in topContentMods: " + expected + ", got " + topIds);
            }
            helper.assertTrue(!topIds.contains("minecraft") && !topIds.contains("aria"),
                    "topContentMods must exclude minecraft and aria: " + topIds);

            List<DimensionInfo> dims = knowledge.listDimensions();
            Set<String> dimIds = dims.stream().map(DimensionInfo::dimensionId).collect(Collectors.toSet());
            helper.assertTrue(dimIds.contains("minecraft:overworld")
                            && dimIds.contains("minecraft:the_nether")
                            && dimIds.contains("minecraft:the_end"),
                    "Expected 3 vanilla dimensions from server.levelKeys(), got " + dimIds);

            Page<EntityInfo> wolves = knowledge.searchEntities("wolf", "minecraft", 0, 10);
            Optional<EntityInfo> wolf = wolves.items().stream()
                    .filter(e -> "minecraft:wolf".equals(e.entityId()))
                    .findFirst();
            helper.assertTrue(wolf.isPresent() && wolf.get().maxHealth() != null && wolf.get().maxHealth() > 0.0,
                    "Expected minecraft:wolf with default maxHealth, got " + wolves.items());

            Page<EntityInfo> ariaEntities = knowledge.searchEntities("", "aria", 0, 10);
            helper.assertTrue(ariaEntities.items().isEmpty(), "Expected aria:* entities excluded");
            Page<EntityInfo> players = knowledge.searchEntities("minecraft:player", "minecraft", 0, 10);
            helper.assertTrue(players.items().stream().noneMatch(e -> "minecraft:player".equals(e.entityId())),
                    "Expected minecraft:player excluded");

            Page<ItemIdentity> knives = knowledge.searchItems("knife", "farmersdelight", "", 0, 20);
            helper.assertTrue(knives.items().stream().anyMatch(i -> "farmersdelight:iron_knife".equals(i.itemId())),
                    "Expected farmersdelight:iron_knife in searchItems");

            PlanningToolExecutorPort prodExec = McRegistrationHooks.getOrCreatePlanningToolExecutor();
            int expectedTools = prodExec.isExternalRetrievalAvailable()
                    ? PlanningToolRegistry.allToolNames().size()
                    : PlanningToolRegistry.localToolNames().size();
            helper.assertTrue(prodExec.availableToolNames().size() == expectedTools,
                    "Unexpected production tool count: " + prodExec.availableToolNames().size());

            LOGGER.info("[ARIA_W7_GT] w7_01 PASS: mods={}, content={}, dims={}, entities={}, top={}",
                    overview.totalMods(), overview.contentModCount(), dims.size(), overview.totalEntities(), topIds);
            helper.succeed();
        } catch (Throwable ex) {
            LOGGER.error("[ARIA_W7_GT] w7_01 FAILED", ex);
            helper.fail("w7_01 failed: " + ex);
        } finally {
            knowledge.shutdown();
        }
    }

    @GameTest(template = "empty", batch = "wave7_02", timeoutTicks = 400)
    public static void w7_02LiveItemMechanicsModDataAndAsmBehavior(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        try {
            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L);
            knowledge.updateFromCapture(capture);
            ModpackInspectionPort inspector = new NeoForgeModInspectionService(knowledge);

            // Run off the server thread to match JavaTurnRuntime tool-worker execution.
            CompletableFuture.runAsync(() -> {
                ItemMechanics ironPick = inspector.inspectItemMechanics("minecraft:iron_pickaxe")
                        .orElseThrow(() -> new AssertionError("missing minecraft:iron_pickaxe"));
                if (!ironPick.repairItems().contains("minecraft:iron_ingot")) {
                    throw new AssertionError("iron_pickaxe missing iron_ingot repair: " + ironPick.repairItems());
                }
                if (!Boolean.TRUE.equals(ironPick.correctToolForDrops().get("diamond_ore"))
                        && !Boolean.TRUE.equals(ironPick.correctToolForDrops().get("minecraft:diamond_ore"))) {
                    throw new AssertionError("iron_pickaxe should harvest diamond_ore: " + ironPick.correctToolForDrops());
                }
                if (Boolean.TRUE.equals(ironPick.correctToolForDrops().get("obsidian"))
                        || Boolean.TRUE.equals(ironPick.correctToolForDrops().get("minecraft:obsidian"))) {
                    throw new AssertionError("iron_pickaxe must not harvest obsidian: " + ironPick.correctToolForDrops());
                }

                ItemMechanics wolfArmor = inspector.inspectItemMechanics("minecraft:wolf_armor")
                        .orElseThrow(() -> new AssertionError("missing minecraft:wolf_armor"));
                if (!"CANINE".equals(wolfArmor.animalArmorBodyType())) {
                    throw new AssertionError("wolf_armor expected CANINE, got " + wolfArmor.animalArmorBodyType());
                }

                ItemMechanics bread = inspector.inspectItemMechanics("minecraft:bread")
                        .orElseThrow(() -> new AssertionError("missing minecraft:bread"));
                if (bread.foodNutrition() == null || bread.foodNutrition() != 5) {
                    throw new AssertionError("bread expected nutrition 5, got " + bread.foodNutrition());
                }

                ItemMechanics knife = inspector.inspectItemMechanics("farmersdelight:iron_knife")
                        .orElseThrow(() -> new AssertionError("missing farmersdelight:iron_knife"));
                if (!"farmersdelight".equals(knife.modId()) || knife.maxDamage() <= 0) {
                    throw new AssertionError("unexpected iron_knife mechanics: " + knife);
                }

                ItemMechanics wrench = inspector.inspectItemMechanics("create:wrench")
                        .orElseThrow(() -> new AssertionError("missing create:wrench"));
                if (!"create".equals(wrench.modId())) {
                    throw new AssertionError("unexpected create:wrench modId: " + wrench.modId());
                }

                // Real owning-mod datapack JSON search/read via FML ModList + SecureJar/UnionFS.
                Page<ModDataEntry> fdData = inspector.searchModData("farmersdelight", "tags", 0, 20);
                if (fdData.items().isEmpty()) {
                    throw new AssertionError("expected farmersdelight tag JSONs in searchModData");
                }
                ModDataEntry first = fdData.items().getFirst();
                ModDataRead read = inspector.readModData("farmersdelight", first.path(), 0, 2000);
                if (!read.found() || !read.content().contains("{")) {
                    throw new AssertionError("failed reading " + first.path() + ": " + read);
                }

                // Security & spoiler blocks on live ModList.
                if (!inspector.searchModData("aria", "", 0, 10).items().isEmpty()) {
                    throw new AssertionError("aria searchModData must be empty");
                }
                if (inspector.readModData("farmersdelight", "data/farmersdelight/../../META-INF/neoforge.mods.toml", 0, 500).found()) {
                    throw new AssertionError("traversal readModData must be rejected");
                }
                Page<ModDataEntry> fdChests = inspector.searchModData("farmersdelight", "loot_table/chests", 0, 20);
                if (!fdChests.items().isEmpty()) {
                    throw new AssertionError("chest loot tables must be excluded: " + fdChests.items());
                }
                Page<ModDataEntry> artifactsMineshaft =
                        inspector.searchModData("artifacts", "abandoned_mineshaft", 0, 10);
                if (!artifactsMineshaft.items().isEmpty()) {
                    throw new AssertionError(
                            "injected chest loot tables must be excluded: " + artifactsMineshaft.items());
                }
                ModDataRead artifactsChestRead = inspector.readModData(
                        "artifacts", "data/artifacts/loot_table/inject/chests/abandoned_mineshaft.json", 0, 500);
                if (artifactsChestRead.found()
                        || (!"FORBIDDEN".equals(artifactsChestRead.statusCode())
                                && !"REJECTED".equals(artifactsChestRead.statusCode())
                                && !"NOT_FOUND".equals(artifactsChestRead.statusCode()))) {
                    throw new AssertionError(
                            "injected chest loot table read must be rejected/not found: " + artifactsChestRead);
                }

                // Real non-executing ASM bytecode summary on modded items.
                ModBehaviorSummary wrenchAsm = inspector.inspectModBehavior("create:wrench", "", "");
                if (!wrenchAsm.found() || wrenchAsm.content().isBlank() || !wrenchAsm.content().contains("useOn")) {
                    throw new AssertionError("expected create:wrench ASM summary with useOn, got: " + wrenchAsm);
                }
                ModBehaviorSummary knifeAsm = inspector.inspectModBehavior("farmersdelight:iron_knife", "", "");
                if (!knifeAsm.found() || knifeAsm.content().isBlank()) {
                    throw new AssertionError("expected farmersdelight:iron_knife ASM summary, got: " + knifeAsm);
                }
                ModBehaviorSummary stoveAsm = inspector.inspectModBehavior("farmersdelight:stove", "", "");
                if (!stoveAsm.found() || !"OK".equals(stoveAsm.statusCode())
                        || !stoveAsm.className().contains("StoveBlock") || stoveAsm.content().isBlank()) {
                    throw new AssertionError(
                            "expected farmersdelight:stove ASM summary for StoveBlock, got: " + stoveAsm);
                }
                if (inspector.inspectModBehavior("aria:companion", "", "").found()) {
                    throw new AssertionError("aria:companion ASM inspection must be rejected");
                }
                if (inspector.inspectModBehavior("minecraft:iron_pickaxe", "", "").found()) {
                    throw new AssertionError("minecraft:iron_pickaxe ASM inspection must be rejected");
                }
                LOGGER.info("[ARIA_W7_GT] w7_02 PASS: fdTags={}, sample={}, wrenchAsmLen={}, knifeAsmLen={}",
                        fdData.totalMatched(), first.path(), wrenchAsm.content().length(), knifeAsm.content().length());
            }).get(20, TimeUnit.SECONDS);

            helper.succeed();
        } catch (Throwable ex) {
            LOGGER.error("[ARIA_W7_GT] w7_02 FAILED", ex);
            helper.fail("w7_02 failed: " + ex);
        } finally {
            knowledge.shutdown();
        }
    }

    @GameTest(template = "empty", batch = "wave7_03", timeoutTicks = 400)
    public static void w7_03LiveNativeToolTurnStatusAndTraceCommand(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        GameEventCapture globalCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(globalCapture != null, "Expected global GameEventCapture");
        TurnTracePort prevTrace = globalCapture.getTurnTracePort();
        Path prevExportDir = globalCapture.getMemoryExportDir();

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        HttpServer mockHttp = null;
        AriaBridgeService bridge = null;
        CloudConfigManager cfgManager = null;
        Path tmpRoot = null;
        UUID ownerId = UUID.randomUUID();
        RecordingFakePlayer owner = new RecordingFakePlayer(level, new GameProfile(ownerId, "W7TraceOwner"));
        String saveId = AriaWorldData.get(server).getSaveId();
        SessionContext session = new SessionContext("sess-" + ownerId, saveId, ownerId.toString());

        try {
            tmpRoot = Files.createTempDirectory("aria-w7-gt-");
            Path exportDir = tmpRoot.resolve("exports");
            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1L);
            knowledge.updateFromCapture(capture);

            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
            SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
            DefaultExternalKnowledgeLookupService extLookup = new DefaultExternalKnowledgeLookupService();
            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                    knowledge, inventory, visibility, null, extLookup, exploration);
            FilePlanningMemoryStore memoryStore = new FilePlanningMemoryStore(tmpRoot.resolve("mem"));
            DefaultPlanningToolExecutor executor = new DefaultPlanningToolExecutor(
                    knowledge, inventory, exploration, extLookup, visibility,
                    ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                    PlanningToolExecutorPort.PlanningLoopConfig.defaults());
            executor.setModInspectionPort(new NeoForgeModInspectionService(knowledge));
            executor.setLocalGuidePort(LocalGuideIndex.port());
            executor.setPlanningMemoryPort(memoryStore);
            executor.setActiveCompanionPort(ActiveCompanionRegistry.port());
            AdventurePlanningService planning = new AdventurePlanningService(
                    knowledge, inventory, visibility, memoryStore, exploration, extLookup, executor,
                    new RouteProposalAdmissionValidator(knowledge, inventory, exploration, visibility),
                    ActiveCompanionRegistry.port());

            List<String> bodies = new CopyOnWriteArrayList<>();
            AtomicInteger hits = new AtomicInteger();
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "w7-gt-http");
                t.setDaemon(true);
                return t;
            }));
            mockHttp.createContext("/v1/chat/completions", ex -> {
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                int n = hits.incrementAndGet();
                String resp = n == 1
                        ? """
                          {"id":"c1","model":"gpt-6-luna","choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[
                            {"id":"call_ov","type":"function","function":{"name":"get_modpack_overview","arguments":"{\\"max_mods\\":10}"}},
                            {"id":"call_dim","type":"function","function":{"name":"list_dimensions","arguments":"{}"}},
                            {"id":"call_item","type":"function","function":{"name":"inspect_item","arguments":"{\\"item\\":\\"minecraft:wolf_armor\\"}"}}
                          ]}}],"usage":{"prompt_tokens":200,"completion_tokens":40,"total_tokens":240}}
                          """
                        : """
                          {"id":"c2","model":"gpt-6-luna","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"这里装了 Create 等模组，目前有主世界、下界和末地三个已注册维度；你手里的是给狼穿的狼铠。"}}],"usage":{"prompt_tokens":400,"completion_tokens":35,"total_tokens":435}}
                          """;
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(out);
                }
            });
            mockHttp.start();
            String baseUrl = "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1";
            String secretKey = "sk-w7-gametest-secret-999999";

            cfgManager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, tmpRoot.resolve("aria-cloud.json"));
            cfgManager.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-6-luna", 15_000, 8_192),
                    secretKey, false);
            AriaConfig ariaCfg = AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 15_000);
            bridge = McRegistrationHooks.createBridgeService(
                    ariaCfg, cfgManager, evidenceProvider, planning);

            owner.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WOLF_ARMOR));
            AriaProtocolModels.WorldSnapshot frozenSnap =
                    SnapshotCapture.captureOnServerThread(owner, session, List.of(), List.of(), List.of());
            TurnGameContextCapture frozenCtx = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            bridge.setGameBridge(new GameThreadBridge() {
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
                    return CompletableFuture.completedFuture(frozenSnap);
                }

                @Override
                public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(frozenCtx.mainHand());
                }

                @Override
                public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(frozenCtx);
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
                    return session.equals(s);
                }
            });
            bridge.setUiExecutor(Runnable::run);

            List<String> statuses = new CopyOnWriteArrayList<>();
            AtomicReference<AriaProtocolModels.CompanionReplyResponse> replyRef = new AtomicReference<>();
            AtomicReference<String> errRef = new AtomicReference<>();
            CountDownLatch done = new CountDownLatch(1);
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    replyRef.set(reply);
                    done.countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errRef.set(errorCode + ":" + userMessage);
                    done.countDown();
                }

                @Override
                public void onPendingChanged(boolean pending, String activeRequestId) {}

                @Override
                public void onConnectionStateChanged(ConnectionState state, String detail) {}

                @Override
                public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

                @Override
                public void onSessionChanged(SessionContext newSession) {}

                @Override
                public void onTurnStatus(String requestId, String statusText) {
                    statuses.add(statusText);
                }
            });
            bridge.onSessionStarted(session);

            // Wire /aria trace command to this isolated runtime & temp export dir.
            globalCapture.setTurnTracePort(bridge.getTurnTracePort());
            globalCapture.setMemoryExportDir(exportDir);
            CommandDispatcher<CommandSourceStack> dispatcher = server.getCommands().getDispatcher();
            CommandSourceStack playerSrc = owner.createCommandSourceStack();
            helper.assertTrue(dispatcher.execute("aria trace", server.createCommandSourceStack()) == 0,
                    "Console /aria trace must return 0");
            helper.assertTrue(dispatcher.execute("aria trace status", playerSrc) == 1, "/aria trace status failed");
            helper.assertTrue(!bridge.getTurnTracePort().isEnabled(), "Trace must default OFF");
            helper.assertTrue(dispatcher.execute("aria trace on", playerSrc) == 1, "/aria trace on failed");
            helper.assertTrue(bridge.getTurnTracePort().isEnabled(), "Trace must be ON after /aria trace on");

            bridge.sendMessage("What modpack am I playing and what is this wolf armor?", false);
            helper.assertTrue(done.await(15, TimeUnit.SECONDS), "Timed out waiting for native tool turn");
            helper.assertTrue(errRef.get() == null, "Unexpected error: " + errRef.get());
            helper.assertTrue(replyRef.get() != null && replyRef.get().dialogue.contains("狼铠"),
                    "Unexpected reply: " + (replyRef.get() == null ? "null" : replyRef.get().dialogue));
            helper.assertTrue(hits.get() == 2, "Expected 2 HTTP hits, got " + hits.get());
            helper.assertTrue(!statuses.isEmpty(), "Expected live onTurnStatus notifications");

            // Verify Round 2 replayed assistant(tool_calls) + 3 matching role=tool messages with live data.
            JsonObject r2 = JsonParser.parseString(bodies.get(1)).getAsJsonObject();
            JsonArray msgs = r2.getAsJsonArray("messages");
            List<String> toolIds = new ArrayList<>();
            boolean sawCanine = false;
            boolean sawNether = false;
            for (int i = 0; i < msgs.size(); i++) {
                JsonObject m = msgs.get(i).getAsJsonObject();
                if ("tool".equals(m.get("role").getAsString())) {
                    toolIds.add(m.get("tool_call_id").getAsString());
                    String c = m.get("content").getAsString();
                    if (c.contains("CANINE")) sawCanine = true;
                    if (c.contains("minecraft:the_nether")) sawNether = true;
                }
            }
            helper.assertTrue(toolIds.equals(List.of("call_ov", "call_dim", "call_item")),
                    "Expected 1:1 tool_call_id replay, got " + toolIds);
            helper.assertTrue(sawCanine && sawNether, "Expected CANINE and the_nether in role=tool content");

            // Export, inspect redaction, clear, and turn off via /aria trace.
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria trace export", playerSrc) == 1, "/aria trace export failed");
            boolean sawExportMsg = owner.messages.stream()
                    .anyMatch(c -> c.getContents() instanceof TranslatableContents tc
                            && "message.aria.trace_exported".equals(tc.getKey())
                            && String.valueOf(tc.getArgs()[1]).startsWith(".aria_runtime/exports/"));
            helper.assertTrue(sawExportMsg, "Expected relative .aria_runtime/exports/ message");
            try (Stream<Path> files = Files.list(exportDir)) {
                List<Path> exported = files.filter(p -> p.getFileName().toString().endsWith(".md")).toList();
                helper.assertTrue(exported.size() == 1, "Expected 1 exported trace markdown file");
                String md = Files.readString(exported.getFirst(), StandardCharsets.UTF_8);
                helper.assertTrue(md.contains("get_modpack_overview") && md.contains("CANINE"),
                        "Trace markdown missing tool details");
                helper.assertTrue(!md.contains(secretKey), "Trace markdown leaked API key!");
            }
            helper.assertTrue(dispatcher.execute("aria trace clear", playerSrc) == 1, "/aria trace clear failed");
            helper.assertTrue(bridge.getTurnTracePort().status(session).recordedTurns() == 0,
                    "Expected 0 recorded turns after clear");
            helper.assertTrue(dispatcher.execute("aria trace off", playerSrc) == 1, "/aria trace off failed");
            helper.assertTrue(!bridge.getTurnTracePort().isEnabled(), "Expected trace OFF");

            LOGGER.info("[ARIA_W7_GT] w7_03 PASS: statuses={}, toolIds={}", statuses, toolIds);
            helper.succeed();
        } catch (Throwable ex) {
            LOGGER.error("[ARIA_W7_GT] w7_03 FAILED", ex);
            helper.fail("w7_03 failed: " + ex);
        } finally {
            globalCapture.setTurnTracePort(prevTrace);
            globalCapture.setMemoryExportDir(prevExportDir);
            if (bridge != null) bridge.shutdown();
            if (cfgManager != null) cfgManager.shutdown();
            if (mockHttp != null) mockHttp.stop(0);
            knowledge.shutdown();
            deleteTree(tmpRoot);
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    private static final class RecordingFakePlayer extends FakePlayer {
        final List<Component> messages = new ArrayList<>();

        RecordingFakePlayer(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        @Override
        public void sendSystemMessage(Component component) {
            if (component != null) {
                messages.add(component);
            }
        }
    }
}
