package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.tools.FakeExternalKnowledgeRetrievalPort;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end integration tests for Phase 2.1 ordinary questions through the real production stack:
 * {@link McRegistrationHooks}, {@link AriaBridgeService}, {@link JavaTurnRuntime},
 * {@code OpenAiCompatibleCloudProvider}, {@link AdventurePlanningService},
 * {@link DefaultPlanningToolExecutor}, and {@link FilePlanningMemoryStore} against a loopback HTTP mock.
 */
class OrdinaryQuestionBridgeTest {

    private static final long BASE_NOW_MS = 1_766_100_000_000L;

    @TempDir
    Path tempDir;

    private final List<AriaBridgeService> managedBridges = new ArrayList<>();
    private final List<CloudConfigManager> managedConfigs = new ArrayList<>();
    private final List<LocalModpackKnowledgeService> managedKnowledge = new ArrayList<>();
    private final List<HttpServer> managedServers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService b : managedBridges) {
            b.shutdown();
        }
        managedBridges.clear();
        for (CloudConfigManager c : managedConfigs) {
            c.shutdown();
        }
        managedConfigs.clear();
        for (LocalModpackKnowledgeService k : managedKnowledge) {
            k.shutdown();
        }
        managedKnowledge.clear();
        for (HttpServer s : managedServers) {
            s.stop(0);
        }
        managedServers.clear();
    }

    @Test
    void ordinaryQuestionEndToEndThroughBridgeExecutesToolRoundAndAppendsExternalAttribution() throws Exception {
        assertNull(System.getenv("ARIA_LLM_API_KEY"), "QA test must run with ARIA_LLM_API_KEY unset");

        SessionContext session = new SessionContext("sess-ord-br-1", "save-ord-br-1", "11111111-1111-4111-8111-111111111201");
        FakeExternalKnowledgeRetrievalPort fakeExternal = FakeExternalKnowledgeRetrievalPort.available();
        fakeExternal.addDocumentForQuery(
                "astral",
                new ExternalDocumentEvidence(
                        "ext-bridge-doc-1",
                        "Starweave Wiki",
                        "https://wiki.starweave.example/shard",
                        "Astral Shard Handbook",
                        "starweave",
                        "2.1.0",
                        "1.21.1",
                        "Hold an Astral Shard near a stone altar at night.",
                        true,
                        false,
                        false,
                        BASE_NOW_MS));

        AtomicInteger round = new AtomicInteger(0);
        BridgeStack stack = createStack(
                tempDir.resolve("case1"),
                session,
                fakeExternal,
                rawBody -> {
                    if (round.incrementAndGet() == 1) {
                        JsonObject userCtx = extractUserContext(rawBody);
                        assertFalse(userCtx.has("planning_context"),
                                "Ordinary factual question must NOT attach planning_context");
                        return completionJson("{\"tool_requests\":["
                                + "{\"call_id\":\"b1\",\"tool_name\":\"inspect_held_item\",\"arguments\":{},\"reason\":\"inspect shard\"},"
                                + "{\"call_id\":\"b2\",\"tool_name\":\"lookup_mod_documentation\",\"arguments\":{\"mod_id\":\"starweave\",\"query\":\"astral shard\"},\"reason\":\"check guide\"}"
                                + "]}");
                    }
                    JsonObject tc = extractUserContext(rawBody).getAsJsonObject("tool_context");
                    assertNotNull(tc, "Round 2 must carry tool_context");
                    assertEquals(1, tc.get("rounds_executed").getAsInt());
                    assertEquals(2, tc.getAsJsonArray("tool_history").size());
                    return completionJson("{\"dialogue\":\"手里的星织碎片属于 Starweave Arcana，本地可合成共鸣星核；外部文档还提到夜间祭坛用法。\",\"overhead_bubble\":\"星织碎片可合星核\"}");
                });

        stack.bridge.onSessionStarted(session);
        AriaProtocolModels.CompanionReplyResponse reply = stack.sendAndAwait("这个星织碎片有什么用？");

        assertEquals(2, stack.capturedBodies.size(), "Expected 2 cloud calls");
        assertEquals(2, stack.toolCallsCount.get(), "Expected 2 tool executions");
        assertNull(reply.planningResult, "Ordinary factual question must stay non-planning");
        assertEquals("NONE", reply.action.type);
        assertEquals("Aria", reply.speaker);
        assertNotNull(reply.usage);
        assertEquals(2, reply.usage.inferenceRequests);
        assertEquals(2, reply.usage.toolCalls);
        assertTrue(reply.dialogue.contains("参考来源（外部资料，未经本地验证）：《Astral Shard Handbook》（wiki.starweave.example）"),
                "Expected external attribution on ordinary bridge reply: " + reply.dialogue);
        assertTrue(reply.evidence.stream().anyMatch(e ->
                "ext-bridge-doc-1".equals(e.evidenceId)
                        && !e.verified
                        && "https://wiki.starweave.example/shard".equals(e.sourceUrl)));
        assertTrue(stack.memoryStore.loadSnapshot(session).activeAcceptedGoals().isEmpty(),
                "Ordinary question must write 0 durable goals");
    }

    @Test
    void ordinaryQuestionPropagatesActiveCompanionIdThroughAriaBridgeDispatchTurnNative() throws Exception {
        SessionContext session = new SessionContext("sess-ord-br-2", "save-ord-br-2", "11111111-1111-4111-8111-111111111202");

        BridgeStack stack = createStack(
                tempDir.resolve("case2"),
                session,
                ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                rawBody -> completionJson("{\"dialogue\":\"你手里拿着星织碎片，可以直接用于合成共鸣星核。\",\"overhead_bubble\":\"星织碎片用途\"}"));

        // Persist explicit companionId = "ember" into FilePlanningMemoryStore BEFORE ordinary turn!
        PlayerPreferenceProfile emberProfile = new PlayerPreferenceProfile(
                "ember",
                null,
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        var setupOutcome = stack.memoryStore.applyGuardedMutation(
                session,
                new PendingMemoryMutation(
                        session.sessionId(),
                        session.saveId(),
                        session.playerUuid(),
                        "req-setup-ember",
                        false,
                        null,
                        PlanningGoalAction.NONE,
                        null,
                        false,
                        "",
                        "",
                        null,
                        emberProfile,
                        true),
                true);
        assertTrue(setupOutcome.applied(), "Setup ember preference must apply: " + setupOutcome.rejectionReason());

        stack.bridge.onSessionStarted(session);
        AriaProtocolModels.CompanionReplyResponse reply = stack.sendAndAwait("我手里这是什么东西？");

        assertEquals(1, stack.capturedBodies.size());
        String sysPrompt = extractSystemPrompt(stack.capturedBodies.get(0));
        assertTrue(sysPrompt.startsWith("你是 Minecraft 冒险旅伴 Ember，"),
                "AriaBridgeService.dispatchTurnNative must propagate companionId 'ember' into system prompt: " + sysPrompt);
        assertEquals("Ember", reply.speaker, "Ordinary reply speaker must be Ember");
        assertEquals(List.of("Ember"), stack.uiBubbleSpeakers, "Overhead bubble speaker must also be Ember");
    }

    @Test
    void directLocalCommandsAndPassiveEventsTriggerZeroCloudAndZeroToolCalls() throws Exception {
        SessionContext session = new SessionContext("sess-ord-br-3", "save-ord-br-3", "11111111-1111-4111-8111-111111111203");

        BridgeStack stack = createStack(
                tempDir.resolve("case3"),
                session,
                ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                rawBody -> {
                    fail("Direct local commands and passive events must NEVER hit cloud HTTP");
                    return completionJson("{\"dialogue\":\"unexpected\"}");
                });

        stack.bridge.onSessionStarted(session);

        // 1) Direct local movement commands ("跟我来" / "留在这里")
        AriaProtocolModels.CompanionReplyResponse followReply = stack.sendAndAwait("跟我来");
        assertEquals(AllowedActionType.FOLLOW.name(), followReply.action.type);
        AriaProtocolModels.CompanionReplyResponse stayReply = stack.sendAndAwait("留在这里");
        assertEquals(AllowedActionType.STAY.name(), stayReply.action.type);

        // 2) Passive game events enqueued + flushed
        AriaProtocolModels.GameEvent event = new AriaProtocolModels.GameEvent();
        event.eventId = "evt-passive-1";
        event.dedupKey = "evt-passive-1";
        event.sessionId = session.sessionId();
        event.saveId = session.saveId();
        event.playerUuid = session.playerUuid();
        event.timestampMs = BASE_NOW_MS;
        event.eventType = "item_pickup";
        event.summary = "Picked up starweave:astral_shard";
        stack.bridge.enqueueEvent(event);
        stack.bridge.flushEventsAsync();
        Thread.sleep(60L);

        assertEquals(0, stack.capturedBodies.size(), "Direct local commands and passive events must trigger 0 cloud calls");
        assertEquals(0, stack.toolCallsCount.get(), "Direct local commands and passive events must trigger 0 tool calls");
        assertEquals(List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY), stack.appliedActions);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private BridgeStack createStack(
            Path rootDir,
            SessionContext session,
            ExternalKnowledgeRetrievalPort externalPort,
            Function<String, String> responseFn) throws Exception {
        List<String> captured = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "ord-bridge-mock-http");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            captured.add(body);
            String resp = responseFn.apply(body);
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        managedServers.add(server);

        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        CloudConfigManager cfgManager = new CloudConfigManager(
                NativeRuntimeMode.JAVA_LIVE, rootDir.resolve("cloud-config.json"));
        cfgManager.saveConfiguration(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, endpoint, "gpt-4.1-mini", 5_000, 512),
                "sk-ord-bridge-ephemeral",
                false);
        managedConfigs.add(cfgManager);

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        managedKnowledge.add(knowledge);
        InstalledModMetadata starweaveMod = InstalledModMetadata.minimal(
                "starweave", "Starweave Arcana", "2.1.0", "1.21.1", "neoforge", true);
        RecipeRecord recipe = new RecipeRecord(
                "starweave:resonant_focus",
                "minecraft:crafting_shaped",
                "starweave",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(new RecipeIngredientSpec(
                        0,
                        RecipeIngredientSpec.KIND_ITEM,
                        null,
                        List.of(IngredientAlternative.of("starweave:astral_shard", "星织碎片")),
                        1,
                        false,
                        "",
                        "starweave:astral_shard x1")),
                List.of(RecipeOutputSpec.of("starweave:resonant_focus", "共鸣星核", 1)),
                false,
                false,
                List.of(),
                "runtime_recipe_manager");
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                BASE_NOW_MS,
                List.of(
                        new ItemIdentity("starweave:astral_shard", "starweave", "astral_shard", "星织碎片",
                                "星界结晶。", List.of("starweave:catalysts"), true),
                        new ItemIdentity("starweave:resonant_focus", "starweave", "resonant_focus", "共鸣星核",
                                "法术核心。", List.of(), true)),
                Map.of("starweave:catalysts", List.of("starweave:astral_shard")),
                List.of(recipe),
                List.of(),
                true,
                List.of(),
                List.of(starweaveMod)));

        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
        DefaultExternalKnowledgeLookupService externalLookup = new DefaultExternalKnowledgeLookupService();
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
        FilePlanningMemoryStore memoryStore = new FilePlanningMemoryStore(rootDir.resolve("memory"));

        AtomicInteger toolCallsCount = new AtomicInteger(0);
        DefaultPlanningToolExecutor rawExecutor = new DefaultPlanningToolExecutor(
                knowledge,
                inventory,
                exploration,
                externalLookup,
                visibility,
                externalPort,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults());
        PlanningToolExecutorPort countingExecutor = new PlanningToolExecutorPort() {
            @Override
            public PlanningLoopConfig loopConfig() {
                return rawExecutor.loopConfig();
            }

            @Override
            public List<String> availableToolNames() {
                return rawExecutor.availableToolNames();
            }

            @Override
            public boolean isExternalRetrievalAvailable() {
                return rawExecutor.isExternalRetrievalAvailable();
            }

            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
                toolCallsCount.incrementAndGet();
                return rawExecutor.executeTool(request, context, cancellationToken);
            }
        };

        AdventurePlanningService planning = new AdventurePlanningService(
                knowledge,
                inventory,
                visibility,
                memoryStore,
                exploration,
                externalLookup,
                countingExecutor,
                new RouteProposalAdmissionValidator());

        AriaBridgeService bridge = McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000),
                cfgManager,
                evidenceProvider,
                planning);
        managedBridges.add(bridge);

        List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();
        HeldItemSnapshot shard = HeldItemSnapshot.of("starweave:astral_shard", "星织碎片", 1, 0, 0, List.of(), Map.of());
        TurnGameContextCapture gameCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(shard, "minecraft:overworld", BASE_NOW_MS),
                null,
                List.of(),
                List.of(ItemStackData.of("starweave:astral_shard", "星织碎片", 1, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                BASE_NOW_MS,
                "minecraft:overworld",
                List.of(),
                new PerceivedObjectSnapshot(
                        PerceivedObjectKind.ITEM,
                        "starweave:astral_shard",
                        "starweave",
                        "星织碎片",
                        "item.starweave.astral_shard",
                        ModOwnershipResolution.confirmed(starweaveMod, "test"),
                        List.of("starweave:catalysts"),
                        1,
                        0,
                        0,
                        List.of(),
                        Map.of(),
                        "",
                        "",
                        null,
                        null,
                        "",
                        EvidenceStatus.VERIFIED_CURRENT,
                        1,
                        List.of()),
                null,
                "minecraft:plains");

        bridge.setGameBridge(new GameThreadBridge() {
            @Override
            public void runOnServerThread(Runnable task) {
                task.run();
            }

            @Override
            public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                throw new AssertionError("Native mode should not call full WorldSnapshot");
            }

            @Override
            public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext s) {
                return CompletableFuture.completedFuture(gameCtx.mainHand());
            }

            @Override
            public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext s) {
                return CompletableFuture.completedFuture(gameCtx);
            }

            @Override
            public ApplyOutcome applyCompanionActionOnServerThread(
                    SessionContext s, AllowedActionType action, String reason) {
                appliedActions.add(action);
                return ApplyOutcome.APPLIED;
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

        List<String> uiBubbleSpeakers = new CopyOnWriteArrayList<>();
        return new BridgeStack(bridge, memoryStore, captured, toolCallsCount, appliedActions, uiBubbleSpeakers);
    }

    private static final class BridgeStack {
        final AriaBridgeService bridge;
        final FilePlanningMemoryStore memoryStore;
        final List<String> capturedBodies;
        final AtomicInteger toolCallsCount;
        final List<AllowedActionType> appliedActions;
        final List<String> uiBubbleSpeakers;

        BridgeStack(
                AriaBridgeService bridge,
                FilePlanningMemoryStore memoryStore,
                List<String> capturedBodies,
                AtomicInteger toolCallsCount,
                List<AllowedActionType> appliedActions,
                List<String> uiBubbleSpeakers) {
            this.bridge = bridge;
            this.memoryStore = memoryStore;
            this.capturedBodies = capturedBodies;
            this.toolCallsCount = toolCallsCount;
            this.appliedActions = appliedActions;
            this.uiBubbleSpeakers = uiBubbleSpeakers;
        }

        AriaProtocolModels.CompanionReplyResponse sendAndAwait(String message) throws InterruptedException {
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<AriaProtocolModels.CompanionReplyResponse> replyRef = new AtomicReference<>();
            AtomicReference<String> errorRef = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    replyRef.set(reply);
                    latch.countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errorRef.set(errorCode + ":" + userMessage);
                    latch.countDown();
                }

                @Override
                public void onPendingChanged(boolean isPending, String activeRequestId) {}

                @Override
                public void onConnectionStateChanged(ConnectionState state, String detail) {}

                @Override
                public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                    uiBubbleSpeakers.add(speaker);
                }

                @Override
                public void onSessionChanged(SessionContext newSession) {}
            });
            bridge.sendMessage(message, false);
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for bridge reply to: " + message);
            assertNotNull(replyRef.get(), "Expected reply without error for '" + message + "', err=" + errorRef.get());
            return replyRef.get();
        }
    }

    private static String completionJson(String assistantContent) {
        return "{\"id\":\"chatcmpl-ord-br\",\"model\":\"gpt-4.1-mini\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                + ProtocolConstants.GSON.toJson(assistantContent)
                + "}}],\"usage\":{\"prompt_tokens\":180,\"completion_tokens\":35,\"total_tokens\":215}}";
    }

    private static String extractSystemPrompt(String rawHttpBody) {
        JsonObject root = JsonParser.parseString(rawHttpBody).getAsJsonObject();
        return root.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
    }

    private static JsonObject extractUserContext(String rawHttpBody) {
        JsonObject root = JsonParser.parseString(rawHttpBody).getAsJsonObject();
        String userContent = root.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString();
        return JsonParser.parseString(userContent).getAsJsonObject();
    }
}
