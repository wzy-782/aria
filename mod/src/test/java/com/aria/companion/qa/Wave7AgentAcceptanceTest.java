package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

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
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackInspectionPort.DimensionInfo;
import com.aria.companion.protocol.ModpackInspectionPort.EntityInfo;
import com.aria.companion.protocol.ModpackInspectionPort.ModDataEntry;
import com.aria.companion.protocol.ModpackInspectionPort.ModDataRead;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackIdentity;
import com.aria.companion.protocol.ModpackInspectionPort.Page;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalGuideIndex;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end offline acceptance tests exercising the integrated Wave 7 agent stack against
 * BMC5-style playtest scenarios, a 300-mod catalog, and three-persona parity (zero hardcoded
 * per-mod answers; simulated loopback OpenAI-compatible provider).
 */
class Wave7AgentAcceptanceTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-w7-acc", "save-w7-acc", "22222222-3333-4444-5555-666666666666");

    @TempDir
    Path tempDir;

    private HttpServer server;
    private final Deque<String> queuedResponses = new ArrayDeque<>();
    private final List<JsonObject> capturedRequests = new CopyOnWriteArrayList<>();
    private final AtomicInteger reqSeq = new AtomicInteger();
    private final AtomicReference<PlanningCompanionId> activeCompanion =
            new AtomicReference<>(PlanningCompanionId.LYRA);

    private LocalModpackKnowledgeService knowledge;
    private DefaultTurnEvidenceProvider evidenceProvider;
    private FilePlanningMemoryStore memoryStore;
    private AdventurePlanningService planningService;
    private CloudConfigManager configManager;
    private JavaTurnRuntime runtime;

    @BeforeEach
    void setUp() throws Exception {
        LocalGuideIndex.Builder guides = new LocalGuideIndex.Builder();
        guides.addMod(
                "wildfauna",
                Map.of("item.wildfauna.spectral_pick", "Spectral Pickaxe", "entity.wildfauna.crow", "Crow"),
                Map.of("item.wildfauna.spectral_pick", "幽影矿镐", "entity.wildfauna.crow", "乌鸦"),
                List.of(
                        new LocalGuideIndex.Article("book/manual/zh_cn/delver", "delver", "地底掘者",
                                "它能挖出隐藏在矿井墙壁里的矿石。掉落的幽影矿镐挖掘很快，背包满时可暂存 9 组物品，可用幻翼膜修复。",
                                true, "manual", ""),
                        new LocalGuideIndex.Article("book/manual/en_us/crow", "crow", "Crow",
                                "Crows can be tamed with pumpkin seeds. They gather dropped items and deliver them to chests marked with an item frame.",
                                false, "manual", "")));
        guides.build().publish();

        knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(build300ModCapture());

        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
        DefaultExternalKnowledgeLookupService extLookup = new DefaultExternalKnowledgeLookupService();
        evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, null, extLookup, exploration);
        memoryStore = new FilePlanningMemoryStore(tempDir.resolve("mem"));

        DefaultPlanningToolExecutor executor = new DefaultPlanningToolExecutor(
                knowledge, inventory, exploration, extLookup, visibility,
                ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults());
        executor.setLocalGuidePort(LocalGuideIndex.port());
        executor.setPlanningMemoryPort(memoryStore);
        executor.setActiveCompanionPort(s -> activeCompanion.get());
        executor.setModInspectionPort(new ModpackInspectionPort() {
            @Override
            public Page<ModDataEntry> searchModData(String modId, String query, int offset, int limit) {
                if (!"zzz_dragons".equals(modId)) return Page.empty(offset, limit);
                return Page.slice(List.of(
                        new ModDataEntry("zzz_dragons", "data/zzz_dragons/breeds/fire.json", 120),
                        new ModDataEntry("zzz_dragons", "data/zzz_dragons/breeds/ice.json", 115)), offset, limit);
            }

            @Override
            public ModDataRead readModData(String modId, String path, int offset, int maxChars) {
                if (path.endsWith("fire.json")) {
                    String json = "{\"breed\":\"fire\",\"immunities\":[\"on_fire\",\"lava\"],\"habitats\":[\"nether\"]}";
                    return new ModDataRead(true, modId, path, json, 0, json.length(), false, "OK", "");
                }
                if (path.endsWith("ice.json")) {
                    String json = "{\"breed\":\"ice\",\"immunities\":[\"freeze\"],\"habitats\":[\"snowy\"]}";
                    return new ModDataRead(true, modId, path, json, 0, json.length(), false, "OK", "");
                }
                return ModDataRead.missing(modId, path, "NOT_FOUND", "missing");
            }
        });

        planningService = new AdventurePlanningService(
                knowledge, inventory, visibility, memoryStore, exploration, extLookup, executor,
                new RouteProposalAdmissionValidator(knowledge, inventory, exploration, visibility),
                s -> activeCompanion.get());

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w7-acc-http");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/v1/chat/completions", ex -> {
            String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedRequests.add(JsonParser.parseString(raw).getAsJsonObject());
            String resp;
            synchronized (queuedResponses) {
                resp = queuedResponses.isEmpty() ? textReply("默认回复。") : queuedResponses.removeFirst();
            }
            byte[] out = resp.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        configManager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, tempDir.resolve("aria-cloud.json"));
        configManager.saveConfiguration(
                new CloudProviderConfig(CloudProviderPreset.OPENAI, baseUrl, "gpt-6-luna", 15_000, 8_192),
                "sk-w7-acc-secret-123456", false);
        runtime = configManager.createRuntime();
        runtime.setTurnPlanningProvider(planningService);
        runtime.setPlanningMemoryPort(planningService.memoryPort());
        runtime.setPlanningToolExecutor(planningService.toolExecutorPort());
        runtime.setRouteAdmissionValidator(planningService.routeAdmissionValidator());
        runtime.setActiveCompanionPort(s -> activeCompanion.get());
    }

    @AfterEach
    void tearDown() {
        LocalGuideIndex.EMPTY.publish();
        if (runtime != null) runtime.shutdown();
        if (configManager != null) configManager.shutdown();
        if (server != null) server.stop(0);
        if (knowledge != null) knowledge.shutdown();
    }

    @Test
    void modpack300CatalogOverviewDimensionsAndTypedToolArgReplay() throws Exception {
        TurnGameContextCapture holdingPick = heldContext("wildfauna:spectral_pick", "幽影矿镐", "wildfauna", "Wild Fauna");
        enqueue(toolCallsReply(
                "{\"id\":\"call_mods\",\"type\":\"function\",\"function\":{\"name\":\"search_mods\",\"arguments\":\"{\\\"content_only\\\":true,\\\"offset\\\":0,\\\"limit\\\":40}\"}}",
                "{\"id\":\"call_dims\",\"type\":\"function\",\"function\":{\"name\":\"list_dimensions\",\"arguments\":\"{}\"}}"));
        enqueue(textReply("You are playing Sample Adventure Pack v5 with 300 mods, including Twilight Forest, Waystones, and Zzz Dragons."));

        AriaProtocolModels.CompanionReplyResponse reply = ask(
                "What modpack am I playing? Do you know what mods? What are the mods in it?", holdingPick);
        assertNull(reply.planningResult, "Modpack question must not trigger planning");
        assertEquals(2, capturedRequests.size());

        JsonObject r1User = firstUserContext(capturedRequests.get(0));
        String overview = r1User.get("modpack_overview").getAsString();
        assertTrue(overview.contains("Sample Adventure Pack") && overview.contains("300"), overview);
        assertTrue(overview.contains("twilightforest") && overview.contains("zzz_dragons"), overview);
        if (r1User.has("knowledge_evidence")) {
            JsonObject ke = r1User.getAsJsonObject("knowledge_evidence");
            assertFalse(ke.has("resolved_subject_id")
                    && "wildfauna:spectral_pick".equals(ke.get("resolved_subject_id").getAsString()),
                    "Modpack question must not bind 'it' to held pickaxe");
        }

        // Verify replayed function.arguments keeps integer and boolean JSON types.
        JsonArray r2Msgs = capturedRequests.get(1).getAsJsonArray("messages");
        JsonObject assistantReplay = findByRole(r2Msgs, "assistant").getLast();
        JsonObject replayedArgs = JsonParser.parseString(
                assistantReplay.getAsJsonArray("tool_calls").get(0).getAsJsonObject()
                        .getAsJsonObject("function").get("arguments").getAsString()).getAsJsonObject();
        assertTrue(replayedArgs.get("content_only").getAsJsonPrimitive().isBoolean());
        assertTrue(replayedArgs.get("limit").getAsJsonPrimitive().isNumber());
        assertEquals(40, replayedArgs.get("limit").getAsInt());

        List<JsonObject> toolMsgs = findByRole(r2Msgs, "tool");
        assertEquals(2, toolMsgs.size());
        assertTrue(toolMsgs.get(0).get("content").getAsString().contains("zzz_dragons"));
        assertTrue(toolMsgs.get(0).get("content").getAsString().contains("waystones"));
        assertTrue(toolMsgs.get(1).get("content").getAsString().contains("twilightforest:twilight_forest"));

        // Dimensions question stays ordinary passthrough.
        capturedRequests.clear();
        enqueue(textReply("Besides the Nether and the End, Twilight Forest is registered here."));
        AriaProtocolModels.CompanionReplyResponse dimReply = ask(
                "What other dimensions and worlds can I go to?", holdingPick);
        assertNull(dimReply.planningResult);
    }

    @Test
    void itemSwapPickaxeFollowUpsAndDanglingPromiseNudge() throws Exception {
        // Turn 1: bread
        enqueue(textReply("你手里拿着面包。"));
        ask("我手上拿的是什么？", heldContext("minecraft:bread", "面包", "minecraft", "Minecraft"));

        // Turn 2: swap to wolf armor -> main_hand_changed_from present
        capturedRequests.clear();
        enqueue(textReply("换成狼铠了，这是给狼穿的。"));
        ask("我手上拿的是什么？", heldContext("minecraft:wolf_armor", "狼铠", "minecraft", "Minecraft"));
        JsonObject hand2 = firstUserContext(capturedRequests.get(0)).getAsJsonObject("main_hand_item");
        assertEquals("minecraft:bread", hand2.get("main_hand_changed_from").getAsString());

        // Turn 3: swap to modded pickaxe, ask comparison; model makes dangling promise -> nudged -> calls guide!
        capturedRequests.clear();
        TurnGameContextCapture pick = heldContext("wildfauna:spectral_pick", "幽影矿镐", "wildfauna", "Wild Fauna");
        enqueue(textReply("我查一下这把矿镐的公开说明再跟你比。"));
        enqueue(toolCallsReply(
                "{\"id\":\"call_g\",\"type\":\"function\",\"function\":{\"name\":\"search_local_guides\",\"arguments\":\"{\\\"query\\\":\\\"幽影矿镐\\\",\\\"mod_id\\\":\\\"wildfauna\\\"}\"}}"));
        enqueue(textReply("它来自 Wild Fauna，背包满时能暂存 9 组物品，用幻翼膜修复。"));
        AriaProtocolModels.CompanionReplyResponse r3 = ask("我手上的幽影矿镐跟普通镐有什么区别？", pick);
        assertTrue(r3.dialogue.contains("幻翼膜"), r3.dialogue);
        assertEquals(3, capturedRequests.size());
        String guideToolOut = findByRole(capturedRequests.get(2).getAsJsonArray("messages"), "tool")
                .getFirst().get("content").getAsString();
        assertTrue(guideToolOut.contains("幻翼膜") && guideToolOut.contains("9 组"), guideToolOut);

        // Turn 4: follow-up retains mod_id/mod_name and catches false online-search claim.
        capturedRequests.clear();
        enqueue(textReply("我刚才联网查了公开资料，没找到更多条目。"));
        AriaProtocolModels.CompanionReplyResponse r4 = ask("你可以联网查一下它的资料吗？", pick);
        JsonObject hand4 = firstUserContext(capturedRequests.get(0)).getAsJsonObject("main_hand_item");
        assertEquals("wildfauna", hand4.get("mod_id").getAsString());
        assertEquals("Wild Fauna", hand4.get("mod_name").getAsString());
        assertFalse(r4.dialogue.contains("我刚才联网查了"), "False online-search claim must be rewritten: " + r4.dialogue);
    }

    @Test
    void creatureQuestionDragonComparisonAndPlanningLengthRecovery() throws Exception {
        TurnGameContextCapture empty = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", System.currentTimeMillis()));

        // "我想要一只鹦鹉怎么做？" must not become CRAFTING_RECIPE.
        KnowledgeEvidenceBundle parrotEv = evidenceProvider.resolveEvidence(SESSION, "我想要一只鹦鹉怎么做？", empty);
        assertNotEquals("CRAFTING_RECIPE", parrotEv.queryKind());

        // "Alive, I want to tame it." -> searches local guides & entities.
        enqueue(toolCallsReply(
                "{\"id\":\"call_crow\",\"type\":\"function\",\"function\":{\"name\":\"search_local_guides\",\"arguments\":\"{\\\"query\\\":\\\"乌鸦\\\",\\\"mod_id\\\":\\\"wildfauna\\\"}\"}}"));
        enqueue(textReply("Feed a crow pumpkin seeds to tame it."));
        AriaProtocolModels.CompanionReplyResponse tameReply = ask("Alive, I want to tame it.", empty);
        assertNull(tameReply.planningResult);
        String crowOut = findByRole(capturedRequests.get(1).getAsJsonArray("messages"), "tool")
                .getFirst().get("content").getAsString();
        assertTrue(crowOut.contains("pumpkin seeds"), "Expected bilingual 乌鸦 -> crow guide hit: " + crowOut);

        // Dragon comparison must NOT be hijacked into planning or overwritten with crafting-table fallback.
        capturedRequests.clear();
        enqueue(toolCallsReply(
                "{\"id\":\"c_f\",\"type\":\"function\",\"function\":{\"name\":\"read_mod_data\",\"arguments\":\"{\\\"mod_id\\\":\\\"zzz_dragons\\\",\\\"path\\\":\\\"data/zzz_dragons/breeds/fire.json\\\"}\"}}",
                "{\"id\":\"c_i\",\"type\":\"function\",\"function\":{\"name\":\"read_mod_data\",\"arguments\":\"{\\\"mod_id\\\":\\\"zzz_dragons\\\",\\\"path\\\":\\\"data/zzz_dragons/breeds/ice.json\\\"}\"}}"));
        enqueue(textReply("Fire resists lava for the Nether, while Ice resists freezing in snowy biomes."));
        AriaProtocolModels.CompanionReplyResponse dragonReply = ask(
                "What's the difference between the dragons? Which one should I tame?", empty);
        assertNull(dragonReply.planningResult, "Dragon comparison must not be hijacked into planning");
        assertTrue(dragonReply.dialogue.contains("Fire resists lava"), dragonReply.dialogue);
        assertFalse(dragonReply.dialogue.contains("工作台"));

        // "我也不知道我要去哪里。" enters planning cleanly.
        capturedRequests.clear();
        enqueue(textReply("先砍三块原木做工作台和木镐，再挑一条路去看看暮色森林的前置。"));
        AriaProtocolModels.CompanionReplyResponse lostReply = ask("我也不知道我要去哪里。", empty);
        assertNotNull(lostReply.planningResult);
        assertTrue(lostReply.planningResult.planningActive());

        // 3-direction planning with finish_reason=length empty response recovers once cleanly.
        capturedRequests.clear();
        enqueue("{\"id\":\"len1\",\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"finish_reason\":\"length\",\"message\":{\"role\":\"assistant\",\"content\":\"\"}}],\"usage\":{\"prompt_tokens\":500,\"completion_tokens\":8192,\"total_tokens\":8692}}");
        enqueue(textReply("1. 维度探索：去 Twilight Forest，先做基础铁装。\n2. 生物驯养：玩 Wild Fauna，先采南瓜种子。\n3. 养龙冒险：看 Zzz Dragons，先准备下界或雪原装备。"));
        AriaProtocolModels.CompanionReplyResponse planReply = ask(
                "我刚开始玩这个整合包，请根据我安装的模组给我推荐三个发展方向，并告诉我第一步做什么。", empty);
        assertEquals(2, capturedRequests.size(), "Expected 1 initial + 1 bounded recovery call");
        assertTrue(planReply.dialogue.contains("Twilight Forest") && planReply.dialogue.contains("Zzz Dragons"),
                planReply.dialogue);
    }

    @Test
    void threePersonaParityAndOrdinaryTurnPlanningSnapshotScoping() throws Exception {
        long now = System.currentTimeMillis();
        memoryStore.applyGuardedMutation(SESSION, "aria",
                PendingMemoryMutation.confirmSelectedGoal(SESSION, "ga",
                        new PersistedGoalRecord("g-aria", "r-aria", "绘制北岸地图", PlanningGoalStatus.ACCEPTED,
                                true, "reason", List.of(), List.of(), List.of(), "next", "", now, now), false), true);
        memoryStore.applyGuardedMutation(SESSION, "ember",
                PendingMemoryMutation.confirmSelectedGoal(SESSION, "ge",
                        new PersistedGoalRecord("g-ember", "r-ember", "搭建水力磨坊", PlanningGoalStatus.ACCEPTED,
                                true, "reason", List.of(), List.of(), List.of(), "next", "", now, now), false), true);

        TurnGameContextCapture empty = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", now));
        JsonArray baselineTools = null;
        String baselineOverview = null;
        List<String> systemPrompts = new ArrayList<>();

        for (PlanningCompanionId cid : List.of(PlanningCompanionId.ARIA, PlanningCompanionId.EMBER, PlanningCompanionId.LYRA)) {
            activeCompanion.set(cid);
            capturedRequests.clear();
            enqueue(textReply("收到。"));
            ask("你好", empty);
            JsonObject req = capturedRequests.getFirst();
            JsonArray tools = req.getAsJsonArray("tools");
            assertEquals(PlanningToolRegistry.localToolNames().size(), tools.size());
            String overview = firstUserContext(req).get("modpack_overview").getAsString();
            String sys = req.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            if (baselineTools == null) {
                baselineTools = tools;
                baselineOverview = overview;
            } else {
                assertEquals(baselineTools, tools, "All 3 companions must share identical tools[]");
                assertEquals(baselineOverview, overview, "All 3 companions must share identical modpack_overview");
            }
            assertTrue(sys.contains("你是 " + cid.displayName()), "Missing persona header for " + cid);
            systemPrompts.add(sys);
        }
        assertEquals(3, systemPrompts.stream().distinct().count());

        // Ordinary-turn get_planning_snapshot under Ember sees Ember's goal, NOT Aria's.
        activeCompanion.set(PlanningCompanionId.EMBER);
        capturedRequests.clear();
        enqueue(toolCallsReply(
                "{\"id\":\"c_snap\",\"type\":\"function\",\"function\":{\"name\":\"get_planning_snapshot\",\"arguments\":\"{}\"}}"));
        enqueue(textReply("咱们手头记着搭建水力磨坊。"));
        AriaProtocolModels.CompanionReplyResponse snapReply = ask("对了，顺便看看我现在身上有什么。", empty);
        assertNull(snapReply.planningResult);
        String snapOut = findByRole(capturedRequests.get(1).getAsJsonArray("messages"), "tool")
                .getFirst().get("content").getAsString();
        assertTrue(snapOut.contains("搭建水力磨坊"), snapOut);
        assertFalse(snapOut.contains("绘制北岸地图"), "Must not leak Aria's goal into Ember's snapshot: " + snapOut);
    }

    private AriaProtocolModels.CompanionReplyResponse ask(String message, TurnGameContextCapture ctx) throws Exception {
        String id = "req-" + reqSeq.incrementAndGet();
        KnowledgeEvidenceBundle ev = evidenceProvider.resolveEvidence(SESSION, message, ctx);
        PlanningTurnBundle plan = planningService.preparePlanningTurn(id, SESSION, message, ctx, ev);
        NativeTurnRequest req = NativeTurnRequest.fromCapture(id, SESSION, message, false, ctx.mainHand())
                .withGameContext(ctx)
                .withKnowledgeEvidence(ev);
        if (plan != null && plan.planningActive()) {
            req = req.withPlanningContext(plan);
        }
        return runtime.submitTurn(req).future().get(10, TimeUnit.SECONDS);
    }

    private void enqueue(String json) {
        synchronized (queuedResponses) {
            queuedResponses.addLast(json);
        }
    }

    private static String textReply(String content) {
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", content);
        return "{\"id\":\"c\",\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":"
                + msg + "}],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":20,\"total_tokens\":120}}";
    }

    private static String toolCallsReply(String... calls) {
        return "{\"id\":\"ct\",\"model\":\"gpt-6-luna\",\"choices\":[{\"index\":0,\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":["
                + String.join(",", calls)
                + "]}}],\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":30,\"total_tokens\":150}}";
    }

    private static JsonObject firstUserContext(JsonObject payload) {
        List<JsonObject> users = findByRole(payload.getAsJsonArray("messages"), "user");
        return JsonParser.parseString(users.getLast().get("content").getAsString()).getAsJsonObject();
    }

    private static List<JsonObject> findByRole(JsonArray messages, String role) {
        List<JsonObject> out = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            JsonObject m = messages.get(i).getAsJsonObject();
            if (role.equals(m.get("role").getAsString())) {
                out.add(m);
            }
        }
        return out;
    }

    private static TurnGameContextCapture heldContext(String itemId, String name, String modId, String modName) {
        long now = System.currentTimeMillis();
        HeldItemSnapshot snap = HeldItemSnapshot.of(itemId, name, 1, 0, 700, List.of(), Map.of());
        MainHandCaptureResult mh = MainHandCaptureResult.of(snap, "minecraft:overworld", now);
        ModOwnershipResolution own = new ModOwnershipResolution(
                modId, modName, "1.0.0", "1.21.1", "neoforge", List.of(),
                OwnershipConfidence.CONFIRMED, List.of(modId), "modlist");
        PerceivedObjectSnapshot perceived = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM, itemId, modId, name, "item." + itemId.replace(':', '.'),
                own, List.of(), 1, 0, 700, List.of(), Map.of(), "", "", null, null, "",
                EvidenceStatus.VERIFIED_CURRENT, null, List.of());
        return TurnGameContextCapture.fromMainHand(mh).withPerceptions(perceived, null, "minecraft:plains");
    }

    private static RuntimeKnowledgeCapture build300ModCapture() {
        List<InstalledModMetadata> mods = new ArrayList<>();
        for (int i = 0; i < 296; i++) {
            String id = String.format("aaa_lib_%03d", i);
            mods.add(InstalledModMetadata.minimal(id, "Lib " + i, "1.0.0", "1.21.1", "neoforge", true));
        }
        mods.add(InstalledModMetadata.minimal("twilightforest", "The Twilight Forest", "4.6.0", "1.21.1", "neoforge", true));
        mods.add(InstalledModMetadata.minimal("waystones", "Waystones", "21.1.0", "1.21.1", "neoforge", true));
        mods.add(InstalledModMetadata.minimal("wildfauna", "Wild Fauna", "2.0.0", "1.21.1", "neoforge", true));
        mods.add(InstalledModMetadata.minimal("zzz_dragons", "Zzz Dragons", "1.8.0", "1.21.1", "neoforge", true));

        List<ItemIdentity> items = new ArrayList<>();
        items.add(new ItemIdentity("wildfauna:spectral_pick", "wildfauna", "spectral_pick", "幽影矿镐", "", List.of(), true));
        items.add(new ItemIdentity("waystones:waystone", "waystones", "waystone", "Waystone", "", List.of(), true));
        items.add(new ItemIdentity("twilightforest:naga_scale", "twilightforest", "naga_scale", "Naga Scale", "", List.of(), true));
        items.add(new ItemIdentity("zzz_dragons:dragon_egg", "zzz_dragons", "dragon_egg", "Dragon Egg", "", List.of(), true));

        List<EntityInfo> entities = List.of(
                new EntityInfo("wildfauna:crow", "wildfauna", "乌鸦", "CREATURE", true, false, 0.4, 0.5, 8.0, 1.0, 0.25, 0.0, List.of()),
                new EntityInfo("zzz_dragons:dragon", "zzz_dragons", "Dragon", "CREATURE", true, false, 2.0, 2.0, 60.0, 8.0, 0.3, 4.0, List.of()),
                new EntityInfo("minecraft:parrot", "minecraft", "鹦鹉", "CREATURE", true, false, 0.5, 0.9, 6.0, null, 0.4, 0.0, List.of()));

        List<DimensionInfo> dims = List.of(
                new DimensionInfo("minecraft:overworld", "minecraft", "主世界", true, false, true, true, -64, 384),
                new DimensionInfo("minecraft:the_nether", "minecraft", "下界", false, true, false, false, 0, 128),
                new DimensionInfo("minecraft:the_end", "minecraft", "末地", false, false, false, false, 0, 256),
                new DimensionInfo("twilightforest:twilight_forest", "twilightforest", "Twilight Forest", true, false, true, true, -32, 256));

        Map<String, Integer> blocks = new LinkedHashMap<>();
        blocks.put("twilightforest", 40);
        blocks.put("waystones", 12);
        blocks.put("zzz_dragons", 6);

        return new RuntimeKnowledgeCapture(
                1L, System.currentTimeMillis(), items, Map.of(), List.of(), List.of(), true, List.of(),
                mods, entities, dims, blocks,
                new ModpackIdentity("Sample Adventure Pack", "v5", "bcc-common.toml"));
    }
}
