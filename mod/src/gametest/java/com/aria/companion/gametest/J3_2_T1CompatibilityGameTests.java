package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Real MC 1.21.1 + NeoForge 21.1.268 live 22-mod integration tests for J3.2-T1 native recipe
 * compatibility expansion, per-recipe baseline comparison export, and wire serialization.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class J3_2_T1CompatibilityGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.j3_2_t1");

    private J3_2_T1CompatibilityGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3_2_t1Live22ModExtractionDisambiguationAndCoverageExport(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        long coldStartNs = System.nanoTime();
        RuntimeKnowledgeCapture coldCapture = RuntimeRegistryAndRecipeCapture.captureFrom(
                server.getRecipeManager(),
                server.registryAccess(),
                server.getResourceManager(),
                1L);
        long coldCaptureMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - coldStartNs);

        // Second capture measures cached/unchanged-recipe reuse on identical Recipe instances.
        long warmStartNs = System.nanoTime();
        RuntimeKnowledgeCapture warmCapture = RuntimeRegistryAndRecipeCapture.captureFrom(
                server.getRecipeManager(),
                server.registryAccess(),
                server.getResourceManager(),
                2L);
        long warmCaptureMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - warmStartNs);

        helper.assertTrue(coldCapture.complete(), "Expected complete capture on live 22-mod pack");
        helper.assertTrue(warmCapture.complete(), "Expected warm capture to remain complete");
        helper.assertTrue(
                coldCapture.loadedRecipes().size() >= 4500,
                "Expected >= 4500 loaded recipes, got " + coldCapture.loadedRecipes().size());

        Map<String, RecipeRecord> byId = new LinkedHashMap<>();
        for (RecipeRecord rec : coldCapture.loadedRecipes()) {
            byId.put(rec.recipeId(), rec);
        }

        // 1. Create brass mixing: UNSUPPORTED -> PARTIAL with HEATED + copper/zinc tags + brass x2.
        RecipeRecord brass = byId.get("create:mixing/brass_ingot");
        helper.assertTrue(brass != null, "Expected live create:mixing/brass_ingot recipe");
        helper.assertTrue(
                brass.supportLevel() == RecipeSupportLevel.PARTIAL,
                "Expected create:mixing/brass_ingot PARTIAL, got " + brass.supportLevel());
        helper.assertTrue(
                "create:mixing".equals(brass.serializerId()),
                "Expected serializerId=create:mixing, got " + brass.serializerId());
        helper.assertTrue(
                RecipeProcessMetadata.HEAT_HEATED.equals(brass.processMetadata().heatRequirement()),
                "Expected HEATED on create:mixing/brass_ingot, got " + brass.processMetadata().heatRequirement());
        helper.assertTrue(
                brass.inputs().stream().anyMatch(in -> "c:ingots/copper".equals(in.tagId()))
                        && brass.inputs().stream().anyMatch(in -> "c:ingots/zinc".equals(in.tagId())),
                "Expected copper & zinc tag inputs on create:mixing/brass_ingot");
        helper.assertTrue(
                brass.outputs().stream().anyMatch(out -> "create:brass_ingot".equals(out.itemId()) && out.count() == 2 && out.isGuaranteed()),
                "Expected guaranteed create:brass_ingot x2 output");

        // 2. Create crushing with chance output.
        boolean foundCreateChance = coldCapture.loadedRecipes().stream()
                .anyMatch(r -> "create:crushing".equals(r.recipeType())
                        && r.supportLevel() == RecipeSupportLevel.PARTIAL
                        && r.outputs().stream().anyMatch(o -> RecipeOutputSpec.PROB_CHANCE.equals(o.probabilityKind()) && o.chance() < 0.9999d));
        helper.assertTrue(foundCreateChance, "Expected live create:crushing chance output extracted");

        // 3. Create fluid mixing / filling / emptying.
        boolean foundCreateFluid = coldCapture.loadedRecipes().stream()
                .anyMatch(r -> "create".equals(r.modNamespace())
                        && r.supportLevel() == RecipeSupportLevel.PARTIAL
                        && (r.inputs().stream().anyMatch(in -> RecipeIngredientSpec.KIND_FLUID.equals(in.kind()))
                                || r.outputs().stream().anyMatch(out -> RecipeOutputSpec.RESOURCE_FLUID.equals(out.resourceKind()))));
        helper.assertTrue(foundCreateFluid, "Expected live Create fluid recipes with FLUID kind");

        // 4. Create sequenced_assembly multi-stage + weighted normalization (precision_mechanism or any live assembly).
        List<RecipeRecord> assemblies = coldCapture.loadedRecipes().stream()
                .filter(r -> "create:sequenced_assembly".equals(r.recipeType()))
                .toList();
        helper.assertTrue(!assemblies.isEmpty(), "Expected live create:sequenced_assembly recipes");
        for (RecipeRecord seq : assemblies) {
            helper.assertTrue(
                    seq.supportLevel() == RecipeSupportLevel.PARTIAL,
                    "Sequenced assembly must be PARTIAL: " + seq.recipeId());
            helper.assertTrue(
                    seq.processMetadata().isMultiStage(),
                    "Sequenced assembly must preserve multi-stage metadata: " + seq.recipeId());
            helper.assertTrue(
                    !seq.processMetadata().stages().isEmpty(),
                    "Sequenced assembly must preserve ordered stages: " + seq.recipeId());
        }

        // 5. Mekanism metallurgic_infusing/alloy/infused: CHEMICAL vs ITEM disambiguation, NOT FLUID.
        RecipeRecord alloy = byId.get("mekanism:metallurgic_infusing/alloy/infused");
        helper.assertTrue(alloy != null, "Expected live mekanism:metallurgic_infusing/alloy/infused");
        helper.assertTrue(alloy.supportLevel() == RecipeSupportLevel.PARTIAL, "Expected Mekanism alloy PARTIAL");
        helper.assertTrue(
                alloy.inputs().stream().anyMatch(in -> RecipeIngredientSpec.KIND_CHEMICAL.equals(in.kind())),
                "Expected CHEMICAL input on Mekanism alloy");
        helper.assertTrue(
                alloy.inputs().stream().noneMatch(in -> RecipeIngredientSpec.KIND_FLUID.equals(in.kind())),
                "Mekanism alloy must NEVER misclassify chemical input as FLUID");
        helper.assertTrue(
                alloy.outputs().stream().anyMatch(out -> "mekanism:alloy_infused".equals(out.itemId()) && out.count() == 1),
                "Expected mekanism:alloy_infused x1 output");

        // 6. Mekanism fluid + chemical recipes (e.g., washing / reaction / rotary).
        boolean foundMekFluidAndChem = coldCapture.loadedRecipes().stream()
                .anyMatch(r -> "mekanism".equals(r.modNamespace())
                        && r.supportLevel() == RecipeSupportLevel.PARTIAL
                        && r.inputs().stream().anyMatch(in -> RecipeIngredientSpec.KIND_FLUID.equals(in.kind()))
                        && (r.inputs().stream().anyMatch(in -> RecipeIngredientSpec.KIND_CHEMICAL.equals(in.kind()))
                                || r.outputs().stream().anyMatch(out -> RecipeOutputSpec.RESOURCE_CHEMICAL.equals(out.resourceKind()))));
        helper.assertTrue(foundMekFluidAndChem, "Expected Mekanism recipe cleanly separating FLUID & CHEMICAL");

        // 7. Farmer's Delight cutting & cooking.
        RecipeRecord fdCutting = byId.get("farmersdelight:cutting/acacia_log");
        helper.assertTrue(fdCutting != null, "Expected farmersdelight:cutting/acacia_log");
        helper.assertTrue(fdCutting.supportLevel() == RecipeSupportLevel.PARTIAL, "Expected FD cutting PARTIAL");
        helper.assertTrue(
                fdCutting.inputs().stream().anyMatch(in -> RecipeIngredientSpec.ROLE_TOOL.equals(in.ingredientRole()))
                        && fdCutting.inputs().stream().anyMatch(in -> RecipeIngredientSpec.ROLE_CONSUMABLE.equals(in.ingredientRole())),
                "FD cutting must distinguish ROLE_TOOL from ROLE_CONSUMABLE");

        boolean foundFdCooking = coldCapture.loadedRecipes().stream()
                .anyMatch(r -> "farmersdelight:cooking".equals(r.recipeType())
                        && r.supportLevel() == RecipeSupportLevel.PARTIAL
                        && r.processMetadata().requiresHeating());
        helper.assertTrue(foundFdCooking, "Expected FD cooking PARTIAL with heat requirement");

        // 8. Safety guards: dynamic vanilla special, CustomRecipe, SmithingTrim, AND all 6 Apotheosis smithing MUST remain UNSUPPORTED.
        for (String mustBeUnsupported : List.of(
                "apotheosis:sigil_add_sockets",
                "apotheosis:malice",
                "apotheosis:socketing",
                "apotheosis:supremacy",
                "apotheosis:unnaming",
                "apotheosis:widthdrawal",
                "create:crafting/curiosities/toolbox_dyeing",
                "farmersdelight:wheat_dough_from_water",
                "mekanism:bin_extract",
                "minecraft:map_extending")) {
            RecipeRecord r = byId.get(mustBeUnsupported);
            helper.assertTrue(r != null, "Expected live recipe present: " + mustBeUnsupported);
            helper.assertTrue(
                    r.supportLevel() == RecipeSupportLevel.UNSUPPORTED,
                    "Dynamic/unsafe recipe MUST remain UNSUPPORTED: " + mustBeUnsupported + " got " + r.supportLevel());
        }

        // 9. Modded machine recipes NEVER promoted to SUPPORTED.
        boolean anyModdedNonVanillaSupported = coldCapture.loadedRecipes().stream()
                .anyMatch(r -> !r.recipeType().startsWith("minecraft:")
                        && r.supportLevel() == RecipeSupportLevel.SUPPORTED);
        helper.assertTrue(
                !anyModdedNonVanillaSupported,
                "Modded non-vanilla machine recipes must NEVER claim RecipeSupportLevel.SUPPORTED");

        // 10. Index into LocalModpackKnowledgeService + export exact per-recipe post snapshot + metrics.
        LocalModpackKnowledgeService service = new LocalModpackKnowledgeService();
        try {
            service.updateFromCapture(coldCapture);
            ModpackKnowledgePort.KnowledgeMetrics metrics = service.getMetrics();
            long qStartNs = System.nanoTime();
            ModpackKnowledgePort.RecipeQueryResult brassQ = service.findRecipes("create:brass_ingot", true, 8);
            ModpackKnowledgePort.RecipeQueryResult mixerQ = service.findRecipes("create:mechanical_mixer", true, 8);
            ModpackKnowledgePort.UsageQueryResult zincUse = service.findItemUses("create:zinc_ingot", true, 12);
            long qUs = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - qStartNs);

            helper.assertTrue(
                    brassQ.recipes().stream().anyMatch(r -> "create:mixing/brass_ingot".equals(r.recipeId())),
                    "Brass recipe query must find create:mixing/brass_ingot");
            helper.assertTrue(!mixerQ.recipes().isEmpty(), "Machine query create:mechanical_mixer must return mixing recipes");
            helper.assertTrue(!zincUse.usages().isEmpty(), "Zinc ingot usages must include mixing recipes");

            exportPerRecipeAfterSnapshot(server, coldCapture);
            Map<String, Object> audit = new LinkedHashMap<>();
            audit.put("coldCaptureDurationMs", coldCaptureMs);
            audit.put("warmCachedCaptureDurationMs", warmCaptureMs);
            audit.put("indexBuildDurationMs", metrics.lastBuildDurationMs());
            audit.put("j32ThreeQueriesMicros", qUs);
            audit.put("indexedItemCount", metrics.indexedItemCount());
            audit.put("indexedTagCount", metrics.indexedTagCount());
            audit.put("indexedRecipeCount", metrics.indexedRecipeCount());
            audit.put("supportedRecipeCount", metrics.supportedRecipeCount());
            audit.put("partialRecipeCount", metrics.partialRecipeCount());
            audit.put("unsupportedRecipeCount", metrics.unsupportedRecipeCount());
            writeJ32MetricsSection("liveRuntimeAudit", audit);

            LOGGER.info(
                    "[ARIA_J3_2_T1_GAMETEST] Audit OK: recipes={} (supported={}, partial={}, unsupported={}), coldCaptureMs={}, warmCaptureMs={}, buildMs={}, 3queriesUs={}",
                    metrics.indexedRecipeCount(),
                    metrics.supportedRecipeCount(),
                    metrics.partialRecipeCount(),
                    metrics.unsupportedRecipeCount(),
                    coldCaptureMs,
                    warmCaptureMs,
                    metrics.lastBuildDurationMs(),
                    qUs);
            helper.succeed();
        } finally {
            service.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3_2_t1LiveEndToEndBrassMixingHeatingAndChestProjectionWireCheck(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel level = helper.getLevel();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                server.getRecipeManager(), server.registryAccess(), server.getResourceManager(), 1L);

        LocalModpackKnowledgeService localKnowledge = new LocalModpackKnowledgeService();
        localKnowledge.updateFromCapture(capture);
        SaveScopedInventoryService inventoryService = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());

        UUID playerUuid = UUID.randomUUID();
        String saveId = "gametest-j32-" + UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaJ32Tester"));
        SessionContext session = new SessionContext("sess-j32-" + playerUuid, saveId, playerUuid.toString());

        HttpServer mockHttp = null;
        AriaBridgeService bridge = null;
        Path tmpCfgDir = null;
        BlockPos absChest = helper.absolutePos(new BlockPos(4, 2, 4));
        try {
            level.setBlock(absChest.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absChest, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH), 2);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(absChest);
            helper.assertTrue(chestBe != null, "Expected chest block entity");

            var zincItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:zinc_ingot"));
            chestBe.setItem(0, new ItemStack(zincItem, 1));
            chestBe.setItem(1, new ItemStack(Items.DIAMOND, 3));

            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.COPPER_INGOT, 1));
            MenuProvider mp = level.getBlockState(absChest).getMenuProvider(level, absChest);
            AbstractContainerMenu menu = mp.createMenu(11, player.getInventory(), player);
            player.containerMenu = menu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, menu));
            TurnGameContextCapture openCtx = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            if (openCtx.openContainerNow() != null) {
                inventoryService.recordContainerObservation(session, openCtx.openContainerNow());
            }
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, menu));
            player.containerMenu = player.inventoryMenu;
            TurnGameContextCapture closedCtx = SnapshotCapture.captureTurnContextOnServerThread(player, session);

            AtomicReference<String> lastHttpBody = new AtomicReference<>("");
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                lastHttpBody.set(body);
                String replyJson = """
                        {
                          "id": "chatcmpl-j32-gt",
                          "usage": {"prompt_tokens": 220, "completion_tokens": 30},
                          "choices": [{
                            "index": 0,
                            "message": {
                              "role": "assistant",
                              "content": "{\\"dialogue\\":\\"黄铜合成需要加热。\\",\\"overhead_bubble\\":\\"已核查配方\\"}"
                            }
                          }]
                        }
                        """;
                byte[] bytes = replyJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            });
            mockHttp.start();

            tmpCfgDir = Files.createTempDirectory("aria_j32_gt_cfg_");
            CloudConfigManager cfgManager = new CloudConfigManager(
                    NativeRuntimeMode.JAVA_LIVE, tmpCfgDir.resolve("aria-cloud.json"));
            String endpointUrl = "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1";
            cfgManager.saveConfiguration(
                    new CloudProviderConfig(
                            CloudProviderPreset.OPENAI_COMPATIBLE, endpointUrl, "gpt-4.1-mini", 5_000, 512),
                    "sk-j32-gametest-mock-only",
                    false);

            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                    localKnowledge, inventoryService, new DefaultInformationVisibilityPolicy());

            bridge = McRegistrationHooks.createBridgeService(
                    AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000),
                    cfgManager,
                    evidenceProvider);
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
                    return CompletableFuture.completedFuture(SnapshotCapture.captureOnServerThread(
                            player, s, List.of(), List.of(), List.of()));
                }

                @Override
                public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(SnapshotCapture.captureMainHandOnServerThread(player));
                }

                @Override
                public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(closedCtx);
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
            bridge.onSessionStarted(session);

            AtomicReference<CountDownLatch> latch = new AtomicReference<>(new CountDownLatch(1));
            AtomicReference<String> errRef = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    latch.get().countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errRef.set(errorCode + ":" + userMessage);
                    latch.get().countDown();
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

            long turnStartNs = System.nanoTime();
            bridge.sendMessage("How do I make create:brass_ingot and does it require heating?", false);
            helper.assertTrue(
                    latch.get().await(8, TimeUnit.SECONDS) && errRef.get().isEmpty(),
                    "Expected J3.2 brass turn to succeed, err=" + errRef.get());
            long turnMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - turnStartNs);

            String wireRaw = lastHttpBody.get();
            JsonObject sent = JsonParser.parseString(wireRaw).getAsJsonObject();
            JsonObject userCtx = JsonParser.parseString(
                            sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                    .getAsJsonObject();
            JsonObject ke = userCtx.getAsJsonObject("knowledge_evidence");
            JsonArray recipes = ke.getAsJsonArray("recipes");
            helper.assertTrue(recipes != null && !recipes.isEmpty(), "Expected brass recipe on wire");
            JsonObject first = recipes.get(0).getAsJsonObject();
            helper.assertTrue(
                    "create:mixing/brass_ingot".equals(first.get("recipe_id").getAsString()),
                    "Expected create:mixing/brass_ingot on wire recipes[0], got " + first.get("recipe_id"));
            helper.assertTrue(
                    "HEATED".equals(first.getAsJsonObject("process_metadata").get("heat_requirement").getAsString()),
                    "Expected heat_requirement=HEATED to survive to wire JSON");
            helper.assertTrue(
                    !wireRaw.contains("minecraft:diamond"),
                    "P2-001 must still exclude unrelated diamond stack from chest evidence on wire");

            Map<String, Object> e2e = new LinkedHashMap<>();
            e2e.put("fullBrassTurnLatencyMs", turnMs);
            e2e.put("outboundHttpRequestBytes", wireRaw.getBytes(StandardCharsets.UTF_8).length);
            e2e.put("recipeCountInBundle", recipes.size());
            writeJ32MetricsSection("liveBrassE2ETurn", e2e);

            LOGGER.info(
                    "[ARIA_J3_2_T1_GAMETEST] Live brass E2E wire OK: turnMs={}, httpBytes={}",
                    turnMs,
                    wireRaw.getBytes(StandardCharsets.UTF_8).length);
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("j3_2_t1LiveEndToEndBrassMixingHeatingAndChestProjectionWireCheck failed: " + ex.getMessage());
        } finally {
            player.containerMenu = player.inventoryMenu;
            player.getInventory().clearContent();
            level.removeBlock(absChest, false);
            if (bridge != null) {
                bridge.shutdown();
            }
            if (mockHttp != null) {
                mockHttp.stop(0);
            }
            localKnowledge.shutdown();
            if (tmpCfgDir != null) {
                try (Stream<Path> walk = Files.walk(tmpCfgDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                } catch (IOException ignored) {
                    // Best effort cleanup.
                }
            }
        }
    }

    private static synchronized void exportPerRecipeAfterSnapshot(
            MinecraftServer server, RuntimeKnowledgeCapture capture) {
        try {
            Path repoRoot = findRepoRoot();
            if (repoRoot == null) {
                return;
            }
            Path outPath = repoRoot.resolve("reports").resolve("gametest").resolve("j3_2_t1_per_recipe_after.json");
            Files.createDirectories(outPath.getParent());

            Map<String, RecipeHolder<?>> holderById = new LinkedHashMap<>();
            for (RecipeHolder<?> h : server.getRecipeManager().getRecipes()) {
                if (h != null && h.id() != null) {
                    holderById.put(h.id().toString().toLowerCase(Locale.ROOT), h);
                }
            }

            List<Map<String, Object>> rows = new ArrayList<>(capture.loadedRecipes().size());
            for (RecipeRecord rec : capture.loadedRecipes()) {
                RecipeHolder<?> holder = holderById.get(rec.recipeId());
                boolean isSpecial = holder != null && holder.value() != null && holder.value().isSpecial();
                boolean isCustomRecipe = holder != null && holder.value() instanceof CustomRecipe;
                String serializerId = rec.serializerId();
                if (serializerId.isEmpty() && holder != null && holder.value() != null) {
                    try {
                        ResourceLocation serKey = BuiltInRegistries.RECIPE_SERIALIZER.getKey(holder.value().getSerializer());
                        serializerId = serKey == null ? "unknown" : serKey.toString().toLowerCase(Locale.ROOT);
                    } catch (Throwable ignored) {
                        serializerId = "unknown";
                    }
                }

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("recipeId", rec.recipeId());
                row.put("namespace", rec.modNamespace());
                row.put("recipeType", rec.recipeType());
                row.put("serializer", serializerId);
                row.put("isSpecial", isSpecial);
                row.put("isCustomRecipe", isCustomRecipe);
                row.put("supportLevel", rec.supportLevel().name());
                row.put("unsupportedReasons", rec.unsupportedMechanics());

                List<Map<String, Object>> inRows = new ArrayList<>(rec.inputs().size());
                for (RecipeIngredientSpec in : rec.inputs()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("slotIndex", in.slotIndex());
                    m.put("kind", in.kind());
                    if (in.tagId() != null) {
                        m.put("tagId", in.tagId());
                    }
                    m.put("count", in.count());
                    m.put("exactAmount", in.exactAmount());
                    m.put("unit", in.unit());
                    m.put("role", in.ingredientRole());
                    m.put("perTickUsage", in.perTickUsage());
                    m.put("alternativesCount", in.alternatives().size());
                    if (!in.alternatives().isEmpty()) {
                        m.put("firstAltItemId", in.alternatives().get(0).itemId());
                    }
                    m.put("customOrUnsupported", in.customOrUnsupported());
                    if (!in.unsupportedReason().isEmpty()) {
                        m.put("unsupportedReason", in.unsupportedReason());
                    }
                    inRows.add(m);
                }

                List<Map<String, Object>> outRows = new ArrayList<>(rec.outputs().size());
                for (RecipeOutputSpec out : rec.outputs()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("itemId", out.itemId());
                    m.put("resourceKind", out.resourceKind());
                    m.put("count", out.count());
                    m.put("amount", out.amount());
                    m.put("unit", out.unit());
                    m.put("chance", out.chance());
                    m.put("probabilityKind", out.probabilityKind());
                    m.put("dynamicOrEmpty", out.dynamicOrEmpty());
                    if (!out.components().isEmpty()) {
                        m.put("components", out.components());
                    }
                    outRows.add(m);
                }

                Map<String, Object> metaMap = new LinkedHashMap<>();
                RecipeProcessMetadata pm = rec.processMetadata();
                metaMap.put("extractionMethod", pm.extractionMethod());
                metaMap.put("machineCategory", pm.machineCategory());
                metaMap.put("processingTimeTicks", pm.processingTimeTicks());
                metaMap.put("heatRequirement", pm.heatRequirement());
                metaMap.put("perTickConsumption", pm.perTickConsumption());
                metaMap.put("stageCount", pm.stageCount());
                metaMap.put("loops", pm.loops());
                metaMap.put("knownRequirements", pm.knownRequirements());
                metaMap.put("unknownRequirements", pm.unknownRequirements());

                Map<String, Object> extracted = new LinkedHashMap<>();
                extracted.put("categoryLabel", rec.categoryLabel());
                extracted.put("source", rec.source());
                extracted.put("datapackModifiedOrAdded", rec.datapackModifiedOrAdded());
                extracted.put("overridesVanilla", rec.overridesVanilla());
                extracted.put("processMetadata", metaMap);
                extracted.put("inputs", inRows);
                extracted.put("outputs", outRows);
                row.put("extracted", extracted);
                rows.add(row);
            }

            Map<String, Object> root = new LinkedHashMap<>();
            root.put("contract", "j3_2_t1");
            root.put("registeredItemCount", capture.registeredItems().size());
            root.put("indexedTagCount", capture.tagToItemIds().size());
            root.put("totalRecipes", rows.size());
            root.put("recipes", rows);
            Files.writeString(
                    outPath,
                    new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[ARIA_J3_2_T1_AFTER] Exported {} per-recipe rows to {}", rows.size(), outPath);
        } catch (Throwable ex) {
            LOGGER.warn("Failed exporting j3_2_t1_per_recipe_after.json: {}", ex.getMessage());
        }
    }

    private static synchronized void writeJ32MetricsSection(String key, Map<String, Object> section) {
        try {
            Path repoRoot = findRepoRoot();
            if (repoRoot == null) {
                return;
            }
            Path reportPath = repoRoot.resolve("reports").resolve("gametest").resolve("j3_2_t1_gametest_metrics.json");
            Files.createDirectories(reportPath.getParent());
            Map<String, Object> root = new LinkedHashMap<>();
            if (Files.exists(reportPath)) {
                String existing = Files.readString(reportPath, StandardCharsets.UTF_8);
                if (!existing.isBlank()) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> parsed = ProtocolConstants.GSON.fromJson(existing, Map.class);
                    if (parsed != null) {
                        root.putAll(parsed);
                    }
                }
            }
            root.put(key, section);
            Files.writeString(
                    reportPath,
                    new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
        } catch (Throwable ex) {
            LOGGER.debug("Skipping j3_2_t1_gametest_metrics.json write: {}", ex.getMessage());
        }
    }

    private static Path findRepoRoot() {
        Path repoRoot = Path.of("").toAbsolutePath().normalize();
        while (repoRoot != null
                && !(Files.exists(repoRoot.resolve("AGENTS.md"))
                        && Files.isDirectory(repoRoot.resolve("mod")))) {
            repoRoot = repoRoot.getParent();
        }
        return repoRoot;
    }
}
