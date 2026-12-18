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
import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Real MC 1.21.1 / NeoForge GameTest verifying that an ordinary (non-planning) gameplay question
 * routed through the real {@link AriaBridgeService} + {@link JavaTurnRuntime} +
 * {@link DefaultPlanningToolExecutor} executes a bounded read-only tool round (2 cloud calls,
 * 1 real local tool execution against the live Minecraft recipe manager) and returns a grounded answer.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OrdinaryQuestionToolsGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.ordinary_tools");

    private OrdinaryQuestionToolsGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void ordinaryQuestionExecutesBoundedLocalToolRoundAgainstLiveServer(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel level = helper.getLevel();
        HttpServer mockHttp = null;
        AriaBridgeService bridge = null;
        CloudConfigManager cfgManager = null;
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        Path tmpRoot = null;

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaOrdToolsPlayer"));
        String saveId = "save-ord-tools-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("sess-ord-gt-1", saveId, playerUuid.toString());

        try {
            tmpRoot = Files.createTempDirectory("aria-ordinary-tools-gt");
            Path memoryDir = tmpRoot.resolve("memory");
            Path cfgPath = tmpRoot.resolve("aria-cloud.json");

            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                    server.getRecipeManager(), server.registryAccess(), server.getResourceManager(), 1L);
            knowledge.updateFromCapture(capture);

            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
            SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
            DefaultExternalKnowledgeLookupService externalLookup = new DefaultExternalKnowledgeLookupService();
            DefaultTurnEvidenceProvider evidenceProvider =
                    new DefaultTurnEvidenceProvider(knowledge, inventory, visibility);
            FilePlanningMemoryStore memoryStore = new FilePlanningMemoryStore(memoryDir);

            AtomicInteger toolCallsObserved = new AtomicInteger(0);
            DefaultPlanningToolExecutor realExecutor = new DefaultPlanningToolExecutor(
                    knowledge,
                    inventory,
                    exploration,
                    externalLookup,
                    visibility,
                    ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                    PlanningToolExecutorPort.PlanningLoopConfig.defaults());
            PlanningToolExecutorPort countingExecutor = new PlanningToolExecutorPort() {
                @Override
                public PlanningLoopConfig loopConfig() {
                    return realExecutor.loopConfig();
                }

                @Override
                public List<String> availableToolNames() {
                    return realExecutor.availableToolNames();
                }

                @Override
                public boolean isExternalRetrievalAvailable() {
                    return realExecutor.isExternalRetrievalAvailable();
                }

                @Override
                public PlanningToolResult executeTool(
                        PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
                    toolCallsObserved.incrementAndGet();
                    return realExecutor.executeTool(request, context, cancellationToken);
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

            List<String> capturedBodies = new CopyOnWriteArrayList<>();
            AtomicInteger httpHits = new AtomicInteger(0);
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                String rawBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                capturedBodies.add(rawBody);
                int hit = httpHits.incrementAndGet();
                String assistantContent = (hit == 1)
                        ? "{\"tool_requests\":[{\"call_id\":\"gt-ord-1\",\"tool_name\":\"query_item_uses\",\"arguments\":{\"item\":\"minecraft:iron_ingot\"},\"reason\":\"check live server recipes using iron ingot\"}]}"
                        : "{\"dialogue\":\"根据当前服务器已加载配方，你手里的铁锭可用于合成铁工具、铁护甲与铁桶等常见物品。\",\"overhead_bubble\":\"铁锭可合工具护甲\"}";
                String resp = "{\"id\":\"ord-gt-" + hit + "\",\"model\":\"ord-gt-model\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                        + ProtocolConstants.GSON.toJson(assistantContent)
                        + "}}],\"usage\":{\"prompt_tokens\":220,\"completion_tokens\":38,\"total_tokens\":258}}";
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            mockHttp.start();

            String mockEndpoint = "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1";
            cfgManager = new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgPath);
            cfgManager.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mockEndpoint, "ord-gt-model", 5_000, 512),
                    "sk-gametest-ord-ephemeral",
                    false);

            player.getInventory().clearContent();
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_INGOT, 6));
            player.getInventory().setItem(1, new ItemStack(Items.STICK, 4));

            AriaConfig ariaConfig = AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000);
            bridge = McRegistrationHooks.createBridgeService(ariaConfig, cfgManager, evidenceProvider, planning);
            bridge.setGameBridge(liveGameBridge(server, player, session));
            bridge.onSessionStarted(session);

            AriaProtocolModels.CompanionReplyResponse reply =
                    sendAndAwait(helper, bridge, "我手里的铁锭能用来合成什么？");

            helper.assertTrue(httpHits.get() == 2,
                    "Expected exactly 2 cloud calls (1 tool round), got " + httpHits.get());
            helper.assertTrue(toolCallsObserved.get() == 1,
                    "Expected exactly 1 real local tool call, got " + toolCallsObserved.get());
            helper.assertTrue(reply.planningResult == null,
                    "Ordinary factual question must NOT activate planningResult");
            helper.assertTrue(reply.action != null && "NONE".equals(reply.action.type),
                    "Ordinary tool turn must keep action.type == NONE");
            helper.assertTrue(reply.usage != null && reply.usage.inferenceRequests == 2 && reply.usage.toolCalls == 1,
                    "Expected usage.inferenceRequests=2 and usage.toolCalls=1");
            helper.assertTrue(reply.dialogue != null && reply.dialogue.contains("铁锭"),
                    "Expected grounded reply mentioning iron ingot, got: " + reply.dialogue);
            helper.assertTrue(!reply.dialogue.contains(JavaTurnRuntime.EXTERNAL_ATTRIBUTION_PREFIX),
                    "Local-only tool round must not append external source attribution");

            // Verify Round 1 prompt omitted external tools and planning_context
            JsonObject r1Payload = JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject();
            String r1System = r1Payload.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            for (String localTool : PlanningToolRegistry.localToolNames()) {
                helper.assertTrue(r1System.contains(localTool), "Round 1 system prompt missing local tool: " + localTool);
            }
            for (String extTool : PlanningToolRegistry.externalToolNames()) {
                helper.assertTrue(!r1System.contains(extTool), "Round 1 system prompt leaked external tool: " + extTool);
            }
            JsonObject r1User = JsonParser.parseString(
                            r1Payload.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                    .getAsJsonObject();
            helper.assertTrue(!r1User.has("planning_context"), "Ordinary question must omit planning_context");

            // Verify Round 2 payload carried bounded tool_context with live query_item_uses result
            JsonObject r2Payload = JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject();
            JsonObject r2User = JsonParser.parseString(
                            r2Payload.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                    .getAsJsonObject();
            JsonObject toolCtx = r2User.getAsJsonObject("tool_context");
            helper.assertTrue(toolCtx != null && toolCtx.get("rounds_executed").getAsInt() == 1,
                    "Round 2 must include tool_context with rounds_executed == 1");
            JsonArray history = toolCtx.getAsJsonArray("tool_history");
            helper.assertTrue(history != null && history.size() == 1
                            && "query_item_uses".equals(history.get(0).getAsJsonObject().get("tool_name").getAsString())
                            && "OK".equals(history.get(0).getAsJsonObject().get("status_code").getAsString()),
                    "Round 2 tool_history must record OK query_item_uses execution");
            JsonArray addedEv = toolCtx.getAsJsonArray("tool_added_evidence");
            helper.assertTrue(addedEv != null && !addedEv.isEmpty(),
                    "Live server query_item_uses must add local recipe evidence");

            LOGGER.info("[ARIA_ORD_TOOLS_GAMETEST] Ordinary question tool loop OK: cloudHits={}, toolCalls={}, r1Bytes={}, r2Bytes={}",
                    httpHits.get(),
                    toolCallsObserved.get(),
                    capturedBodies.get(0).getBytes(StandardCharsets.UTF_8).length,
                    capturedBodies.get(1).getBytes(StandardCharsets.UTF_8).length);
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("ordinaryQuestionExecutesBoundedLocalToolRoundAgainstLiveServer failed: " + ex.getMessage());
        } finally {
            player.getInventory().clearContent();
            if (bridge != null) {
                bridge.shutdown();
            }
            if (cfgManager != null) {
                cfgManager.shutdown();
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
