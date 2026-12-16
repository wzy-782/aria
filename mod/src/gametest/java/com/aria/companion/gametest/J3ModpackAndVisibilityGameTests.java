package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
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
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Independent L3 NeoForge GameTests for Aria J3 running inside a live MC 1.21.1 + NeoForge 21.1.268
 * headless server with all 22 loaded mods.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class J3ModpackAndVisibilityGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.j3");

    private J3ModpackAndVisibilityGameTests() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3RuntimeRegistryRecipeAndModdedSupportAudit(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        long captureStartNs = System.nanoTime();
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                server.getRecipeManager(),
                server.registryAccess(),
                server.getResourceManager(),
                1L);
        long captureDurationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - captureStartNs);

        helper.assertTrue(capture.complete(), "Expected complete runtime knowledge capture");
        helper.assertTrue(
                capture.registeredItems().size() >= 2500,
                "Expected >= 2500 registered items across loaded mods, got " + capture.registeredItems().size());
        helper.assertTrue(
                capture.loadedRecipes().size() >= 4500,
                "Expected >= 4500 loaded recipes across loaded mods, got " + capture.loadedRecipes().size());

        LocalModpackKnowledgeService service = new LocalModpackKnowledgeService();
        try {
            service.updateFromCapture(capture);
            ModpackKnowledgePort.KnowledgeMetrics metrics = service.getMetrics();
            helper.assertTrue(metrics.indexReady(), "Index must be ready after updateFromCapture");
            helper.assertTrue(metrics.supportedRecipeCount() > 0, "Expected supported recipes > 0");
            helper.assertTrue(
                    metrics.partialRecipeCount() + metrics.unsupportedRecipeCount() > 0,
                    "Expected modded pack to contain PARTIAL or UNSUPPORTED recipes");

            RuntimeRegistryAndRecipeCapture.RecipeCoverageReport coverageReport =
                    RuntimeRegistryAndRecipeCapture.captureRecipeCoverageReport(
                            server.getRecipeManager(),
                            server.registryAccess(),
                            server.getResourceManager());
            writeStandaloneJsonReport("j3_recipe_coverage.json", coverageReport);
            exportPerRecipeBaselineIfAbsent(server, capture);

            long qStartNs = System.nanoTime();
            ModpackKnowledgePort.ItemLookupResult brassLookup = service.inspectItem("create:brass_hand", 8);
            ModpackKnowledgePort.RecipeQueryResult shieldRecipes = service.findRecipes("minecraft:shield", true, 8);
            ModpackKnowledgePort.UsageQueryResult ironUses = service.findItemUses("minecraft:iron_ingot", true, 10);
            long qDurationUs = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - qStartNs);

            helper.assertTrue(
                    brassLookup.items().stream().anyMatch(it -> "create:brass_hand".equals(it.itemId())),
                    "Expected create:brass_hand indexed in live 22-mod pack");
            helper.assertTrue(
                    !shieldRecipes.recipes().isEmpty()
                            && shieldRecipes.recipes().get(0).supportLevel() == RecipeSupportLevel.SUPPORTED,
                    "Expected vanilla shield recipe indexed cleanly");
            helper.assertTrue(!ironUses.usages().isEmpty(), "Expected iron_ingot usages indexed");

            boolean hasUnsupportedMechanicsNote = capture.loadedRecipes().stream()
                    .anyMatch(r -> r.supportLevel() != RecipeSupportLevel.SUPPORTED
                            && !r.unsupportedMechanics().isEmpty());
            helper.assertTrue(
                    hasUnsupportedMechanicsNote,
                    "Expected modded PARTIAL/UNSUPPORTED recipes to declare explicit unsupportedMechanics");

            Map<String, Object> audit = new LinkedHashMap<>();
            audit.put("captureDurationMs", captureDurationMs);
            audit.put("indexBuildDurationMs", metrics.lastBuildDurationMs());
            audit.put("sampleThreeQueryTotalMicros", qDurationUs);
            audit.put("indexedItemCount", metrics.indexedItemCount());
            audit.put("indexedTagCount", metrics.indexedTagCount());
            audit.put("indexedRecipeCount", metrics.indexedRecipeCount());
            audit.put("supportedRecipeCount", metrics.supportedRecipeCount());
            audit.put("partialRecipeCount", metrics.partialRecipeCount());
            audit.put("unsupportedRecipeCount", metrics.unsupportedRecipeCount());
            audit.put("unsupportedCategoryCounts", metrics.unsupportedCategoryCounts());
            writeMetricsReportSection("runtimeAudit", audit);

            LOGGER.info(
                    "[ARIA_J3_GAMETEST] Audit OK: items={}, tags={}, recipes={} (supported={}, partial={}, unsupported={}), captureMs={}, buildMs={}, 3queriesUs={}",
                    metrics.indexedItemCount(),
                    metrics.indexedTagCount(),
                    metrics.indexedRecipeCount(),
                    metrics.supportedRecipeCount(),
                    metrics.partialRecipeCount(),
                    metrics.unsupportedRecipeCount(),
                    captureDurationMs,
                    metrics.lastBuildDurationMs(),
                    qDurationUs);
            helper.succeed();
        } finally {
            service.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3RealDatapackRecipeOverrideAndRemovalAndReload(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledgeService = McRegistrationHooks.getOrCreateKnowledgeService();
        GameEventCapture capture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(capture != null, "Expected common GameEventCapture wired via McRegistrationHooks");

        // Ensure baseline live knowledge index is warm before measuring reload generation increments.
        if (!knowledgeService.getMetrics().indexReady()) {
            knowledgeService.updateFromCapture(RuntimeRegistryAndRecipeCapture.captureFrom(
                    server.getRecipeManager(),
                    server.registryAccess(),
                    server.getResourceManager(),
                    Math.max(1L, capture.getKnowledgeGeneration())));
        }
        long genBefore = knowledgeService.currentGeneration();

        PackRepository packRepo = server.getPackRepository();
        List<String> originalSelected = new ArrayList<>(packRepo.getSelectedIds());
        Path datapackRoot = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve("aria_j3_test_pack");

        try {
            deleteRecursivelyIfExists(datapackRoot);
            Files.createDirectories(datapackRoot.resolve("data/minecraft/recipe"));
            Files.createDirectories(datapackRoot.resolve("data/aria_j3_test/recipe"));

            Files.writeString(
                    datapackRoot.resolve("pack.mcmeta"),
                    "{\"pack\":{\"pack_format\":48,\"description\":\"Aria J3 GameTest Temporary Datapack\"}}",
                    StandardCharsets.UTF_8);

            // Override vanilla minecraft:shield recipe to use copper ingots instead of iron ingot.
            Files.writeString(
                    datapackRoot.resolve("data/minecraft/recipe/shield.json"),
                    """
                    {
                      "type": "minecraft:crafting_shaped",
                      "category": "equipment",
                      "pattern": [
                        "SCS",
                        "SSS",
                        " S "
                      ],
                      "key": {
                        "C": { "item": "minecraft:copper_ingot" },
                        "S": { "item": "minecraft:stick" }
                      },
                      "result": {
                        "id": "minecraft:shield",
                        "count": 1
                      }
                    }
                    """,
                    StandardCharsets.UTF_8);

            // Add a custom recipe so we can also prove complete removal on datapack removal reload.
            Files.writeString(
                    datapackRoot.resolve("data/aria_j3_test/recipe/copper_torch.json"),
                    """
                    {
                      "type": "minecraft:crafting_shapeless",
                      "category": "misc",
                      "ingredients": [
                        { "item": "minecraft:copper_ingot" },
                        { "item": "minecraft:stick" }
                      ],
                      "result": {
                        "id": "minecraft:torch",
                        "count": 4
                      }
                    }
                    """,
                    StandardCharsets.UTF_8);

            packRepo.reload();
            List<String> withPack = new ArrayList<>(originalSelected);
            String testPackId = "file/aria_j3_test_pack";
            helper.assertTrue(
                    packRepo.getAvailableIds().contains(testPackId),
                    "PackRepository must discover temporary datapack: " + packRepo.getAvailableIds());
            withPack.add(testPackId);

            CompletableFuture<Void> loadFuture = server.reloadResources(withPack);
            server.managedBlock(loadFuture::isDone);
            loadFuture.join();

            // Wait for asynchronous knowledge index swap triggered by TagsUpdatedEvent / OnDatapackSyncEvent.
            long genAfterOverride = awaitGenerationAdvance(knowledgeService, genBefore, 8_000L);
            helper.assertTrue(
                    genAfterOverride > genBefore,
                    "Expected async knowledge index generation advance after datapack load; before="
                            + genBefore + ", after=" + genAfterOverride);

            ModpackKnowledgePort.RecipeQueryResult shieldQuery =
                    knowledgeService.findRecipes("minecraft:shield", true, 8);
            Optional<RecipeRecord> shieldOpt = shieldQuery.recipes().stream()
                    .filter(r -> "minecraft:shield".equals(r.recipeId()))
                    .findFirst();
            helper.assertTrue(shieldOpt.isPresent(), "Overridden minecraft:shield recipe must exist");
            RecipeRecord shield = shieldOpt.get();
            helper.assertTrue(shield.datapackModifiedOrAdded(), "Shield should be marked datapackModifiedOrAdded");
            helper.assertTrue(shield.overridesVanilla(), "Shield should be marked overridesVanilla");
            boolean usesCopper = shield.inputs().stream()
                    .flatMap(in -> in.alternatives().stream())
                    .anyMatch(alt -> "minecraft:copper_ingot".equals(alt.itemId()));
            boolean usesIron = shield.inputs().stream()
                    .flatMap(in -> in.alternatives().stream())
                    .anyMatch(alt -> "minecraft:iron_ingot".equals(alt.itemId()));
            helper.assertTrue(usesCopper, "Overridden shield recipe must consume minecraft:copper_ingot");
            helper.assertTrue(!usesIron, "Overridden shield recipe must no longer consume minecraft:iron_ingot");

            ModpackKnowledgePort.RecipeQueryResult torchQuery =
                    knowledgeService.findRecipes("minecraft:torch", true, 16);
            boolean customTorchPresent = torchQuery.recipes().stream()
                    .anyMatch(r -> "aria_j3_test:copper_torch".equals(r.recipeId()));
            helper.assertTrue(customTorchPresent, "Temporary added recipe aria_j3_test:copper_torch must be indexed");

            // Now remove datapack & reload original pack selection to verify removal + override rollback.
            deleteRecursivelyIfExists(datapackRoot);
            packRepo.reload();
            CompletableFuture<Void> restoreFuture = server.reloadResources(originalSelected);
            server.managedBlock(restoreFuture::isDone);
            restoreFuture.join();

            long genAfterRemove = awaitGenerationAdvance(knowledgeService, genAfterOverride, 8_000L);
            helper.assertTrue(
                    genAfterRemove > genAfterOverride,
                    "Expected async knowledge index advance after datapack removal");

            ModpackKnowledgePort.RecipeQueryResult torchAfterRemove =
                    knowledgeService.findRecipes("minecraft:torch", true, 16);
            boolean customTorchStillThere = torchAfterRemove.recipes().stream()
                    .anyMatch(r -> "aria_j3_test:copper_torch".equals(r.recipeId()));
            helper.assertTrue(!customTorchStillThere, "Removed recipe aria_j3_test:copper_torch must disappear");

            Optional<RecipeRecord> restoredShield = knowledgeService.findRecipes("minecraft:shield", true, 8).recipes().stream()
                    .filter(r -> "minecraft:shield".equals(r.recipeId()))
                    .findFirst();
            helper.assertTrue(restoredShield.isPresent(), "Vanilla shield recipe must return after datapack removal");
            boolean restoredIron = restoredShield.get().inputs().stream()
                    .flatMap(in -> in.alternatives().stream())
                    .anyMatch(alt -> "minecraft:iron_ingot".equals(alt.itemId()));
            helper.assertTrue(restoredIron, "Restored shield recipe must consume minecraft:iron_ingot again");

            LOGGER.info(
                    "[ARIA_J3_GAMETEST] Datapack reload & removal OK: gen {} -> {} -> {}",
                    genBefore, genAfterOverride, genAfterRemove);
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("j3RealDatapackRecipeOverrideAndRemovalAndReload failed: " + ex.getMessage());
        } finally {
            try {
                if (Files.exists(datapackRoot)) {
                    deleteRecursivelyIfExists(datapackRoot);
                    packRepo.reload();
                    CompletableFuture<Void> cleanupFuture = server.reloadResources(originalSelected);
                    server.managedBlock(cleanupFuture::isDone);
                }
            } catch (Exception ignored) {
                // Best-effort cleanup on failure path.
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SaveScopedInventoryService inventoryService = McRegistrationHooks.getOrCreateInventoryService();
        String saveId = "gametest-save-" + UUID.randomUUID();
        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaJ3ContainerTester"));
        SessionContext session = new SessionContext("sess-" + playerUuid, saveId, playerUuid.toString());

        BlockPos relLeft = new BlockPos(2, 2, 2);
        BlockPos absLeft = helper.absolutePos(relLeft);
        BlockState leftState = Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH)
                .setValue(ChestBlock.TYPE, ChestType.LEFT);
        Direction partnerDir = ChestBlock.getConnectedDirection(leftState);
        BlockPos absRight = absLeft.relative(partnerDir);
        BlockState rightState = Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH)
                .setValue(ChestBlock.TYPE, ChestType.RIGHT);

        BlockPos absLoot = helper.absolutePos(new BlockPos(5, 2, 2));
        BlockPos absBreakable = helper.absolutePos(new BlockPos(6, 2, 2));

        McRegistrationHooks.getOrCreateBridgeService().onSessionStarted(session);
        try {
            level.setBlock(absLeft.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absRight.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absLeft, leftState, 2);
            level.setBlock(absRight, rightState, 2);

            ChestBlockEntity leftBe = (ChestBlockEntity) level.getBlockEntity(absLeft);
            ChestBlockEntity rightBe = (ChestBlockEntity) level.getBlockEntity(absRight);
            helper.assertTrue(leftBe != null && rightBe != null, "Double chest block entities must exist");

            // Populate two separate halves + distinct component potion variants; put decoy gold in player inventory.
            leftBe.setItem(0, new ItemStack(Items.IRON_INGOT, 17));
            leftBe.setItem(1, PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING));
            rightBe.setItem(0, new ItemStack(Items.IRON_INGOT, 25));
            rightBe.setItem(1, PotionContents.createItemStack(Items.POTION, Potions.POISON));

            player.getInventory().clearContent();
            player.getInventory().setItem(0, new ItemStack(Items.GOLD_INGOT, 11));
            player.moveTo(absLeft.getX() + 0.5, absLeft.getY() + 1.0, absLeft.getZ() + 0.5);

            // 1. Open left half via real MenuProvider + PlayerContainerEvent.Open -> verified current double chest.
            BlockState liveLeftState = level.getBlockState(absLeft);
            BlockState liveRightState = level.getBlockState(absRight);
            MenuProvider leftProvider = liveLeftState.getMenuProvider(level, absLeft);
            helper.assertTrue(
                    leftProvider != null,
                    "Expected MenuProvider for left half of double chest (left="
                            + liveLeftState + ", right=" + liveRightState
                            + ", aboveLeft=" + level.getBlockState(absLeft.above())
                            + ", aboveRight=" + level.getBlockState(absRight.above()) + ")");
            AbstractContainerMenu leftMenu = leftProvider.createMenu(1, player.getInventory(), player);
            helper.assertTrue(leftMenu != null && leftMenu.slots.size() >= 90, "Expected 54+36 slots in double chest menu");
            player.containerMenu = leftMenu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, leftMenu));

            TurnGameContextCapture duringLeftOpen = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            ContainerIdentity dblIdentity = duringLeftOpen.openContainerNow() != null
                    ? duringLeftOpen.openContainerNow().identity()
                    : null;
            helper.assertTrue(dblIdentity != null && dblIdentity.doubleContainer(), "Expected canonical doubleContainer identity");

            List<AggregatedItemCount> ironAfterLeft = inventoryService.countItems(
                    session, duringLeftOpen, List.of("minecraft:iron_ingot"), Map.of());
            helper.assertTrue(
                    ironAfterLeft.size() == 1
                            && Integer.valueOf(0).equals(ironAfterLeft.get(0).verifiedCarriedCount())
                            && Integer.valueOf(42).equals(ironAfterLeft.get(0).verifiedAccessibleStorageCount()),
                    "Expected 17+25=42 verified iron in open double chest and 0 carried; actual="
                            + ironAfterLeft);

            // Verify player's own gold ingots did NOT leak into double chest observation.
            List<AggregatedItemCount> goldAfterLeft = inventoryService.countItems(
                    session, duringLeftOpen, List.of("minecraft:gold_ingot"), Map.of());
            helper.assertTrue(
                    goldAfterLeft.size() == 1
                            && Integer.valueOf(11).equals(goldAfterLeft.get(0).verifiedCarriedCount())
                            && (goldAfterLeft.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(goldAfterLeft.get(0).verifiedAccessibleStorageCount())),
                    "Player inventory slots must be excluded from observed container stacks; actual=" + goldAfterLeft);

            // Distinct potion variants remain distinct rows.
            List<AggregatedItemCount> potionRows = inventoryService.countItems(
                    session, duringLeftOpen, List.of("minecraft:potion"), Map.of());
            helper.assertTrue(
                    potionRows.size() == 2,
                    "Expected 2 component-distinct potion variants in double chest, got " + potionRows.size());

            // 2. Close left, then open RIGHT half -> identical canonicalKey and NO double counting.
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, leftMenu));
            MenuProvider rightProvider = rightState.getMenuProvider(level, absRight);
            AbstractContainerMenu rightMenu = rightProvider.createMenu(2, player.getInventory(), player);
            player.containerMenu = rightMenu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, rightMenu));

            TurnGameContextCapture duringRightOpen = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            helper.assertTrue(
                    duringRightOpen.openContainerNow() != null
                            && dblIdentity.canonicalKey().equals(duringRightOpen.openContainerNow().identity().canonicalKey()),
                    "Left and right halves must resolve to identical canonicalKey");
            List<AggregatedItemCount> ironAfterRight = inventoryService.countItems(
                    session, duringRightOpen, List.of("minecraft:iron_ingot"), Map.of());
            helper.assertTrue(
                    Integer.valueOf(42).equals(ironAfterRight.get(0).verifiedAccessibleStorageCount()),
                    "Re-opening right half must deduplicate, expected 42 not 84");

            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, rightMenu));
            player.containerMenu = player.inventoryMenu;

            TurnGameContextCapture afterClose = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            List<AggregatedItemCount> ironHistorical = inventoryService.countItems(
                    session, afterClose, List.of("minecraft:iron_ingot"), Map.of());
            helper.assertTrue(
                    (ironHistorical.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(ironHistorical.get(0).verifiedAccessibleStorageCount()))
                            && Integer.valueOf(42).equals(ironHistorical.get(0).historicalObservedStorageCount()),
                    "Closed double chest must move to HISTORICAL_OBSERVATION with 42 observed; actual=" + ironHistorical);

            // 3. Real unopened loot chest stays UNKNOWN without unpacking lootTable.
            level.setBlock(absLoot, Blocks.CHEST.defaultBlockState(), 3);
            BlockEntity rawLootBe = level.getBlockEntity(absLoot);
            helper.assertTrue(rawLootBe instanceof ChestBlockEntity, "Loot chest block entity expected");
            ChestBlockEntity lootBe = (ChestBlockEntity) rawLootBe;
            ResourceKey<net.minecraft.world.level.storage.loot.LootTable> dungeonLoot = ResourceKey.create(
                    Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon"));
            lootBe.setLootTable(dungeonLoot, 42L);

            Optional<ObservedContainerRecord> restricted = SnapshotCapture.probeRestrictedOrUnloadedContainerAt(
                    level, absLoot, saveId, playerUuid.toString());
            helper.assertTrue(restricted.isPresent(), "Unopened loot chest must be flagged restricted");
            helper.assertTrue(
                    restricted.get().status() == EvidenceStatus.UNKNOWN
                            && restricted.get().stacks().isEmpty()
                            && "unopened_loot_container_restricted".equals(restricted.get().unknownReason()),
                    "Unopened loot chest must stay UNKNOWN with empty stacks");
            helper.assertTrue(
                    dungeonLoot.equals(lootBe.getLootTable()),
                    "Loot table MUST remain unopened/unpacked");
            inventoryService.recordContainerObservation(session, restricted.get());

            // 4. Observe single chest with emeralds, then break it via BlockEvent.BreakEvent -> purge stale items.
            level.setBlock(absBreakable.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absBreakable, Blocks.CHEST.defaultBlockState(), 2);
            ChestBlockEntity breakableBe = (ChestBlockEntity) level.getBlockEntity(absBreakable);
            breakableBe.setItem(0, new ItemStack(Items.EMERALD, 10));
            MenuProvider breakProvider = level.getBlockState(absBreakable).getMenuProvider(level, absBreakable);
            helper.assertTrue(breakProvider != null, "Expected MenuProvider for breakable single chest");
            AbstractContainerMenu breakMenu = breakProvider.createMenu(3, player.getInventory(), player);
            player.containerMenu = breakMenu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, breakMenu));
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, breakMenu));
            player.containerMenu = player.inventoryMenu;

            List<AggregatedItemCount> emeraldsBeforeBreak = inventoryService.countItems(
                    session, afterClose, List.of("minecraft:emerald"), Map.of());
            helper.assertTrue(
                    Integer.valueOf(10).equals(emeraldsBeforeBreak.get(0).historicalObservedStorageCount()),
                    "Expected 10 observed emeralds before breaking chest");

            BlockEvent.BreakEvent breakEvent = new BlockEvent.BreakEvent(
                    level, absBreakable, level.getBlockState(absBreakable), player);
            NeoForge.EVENT_BUS.post(breakEvent);
            level.removeBlock(absBreakable, false);

            List<AggregatedItemCount> emeraldsAfterBreak = inventoryService.countItems(
                    session, afterClose, List.of("minecraft:emerald"), Map.of());
            helper.assertTrue(
                    (emeraldsAfterBreak.get(0).historicalObservedStorageCount() == null
                                    || Integer.valueOf(0).equals(emeraldsAfterBreak.get(0).historicalObservedStorageCount()))
                            && (emeraldsAfterBreak.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(emeraldsAfterBreak.get(0).verifiedAccessibleStorageCount())),
                    "Destroyed chest must invalidate stale emeralds; actual=" + emeraldsAfterBreak);

            // 5. Distant unloaded chunk must report UNKNOWN(chunk_unloaded) without force-loading chunk.
            BlockPos unloadedPos = absLeft.offset(4096, 0, 4096);
            helper.assertTrue(!level.isLoaded(unloadedPos), "Distant test pos must start unloaded");
            Optional<ObservedContainerRecord> unloadedProbe = SnapshotCapture.probeRestrictedOrUnloadedContainerAt(
                    level, unloadedPos, saveId, playerUuid.toString());
            helper.assertTrue(!level.isLoaded(unloadedPos), "Probing unloaded pos MUST NOT force-load chunk");
            helper.assertTrue(
                    unloadedProbe.isPresent()
                            && unloadedProbe.get().status() == EvidenceStatus.UNKNOWN
                            && "chunk_unloaded".equals(unloadedProbe.get().unknownReason()),
                    "Unloaded chunk must report UNKNOWN with reason chunk_unloaded");

            inventoryService.markContainerUnloaded(saveId, playerUuid.toString(), dblIdentity);
            TurnGameContextCapture postUnload = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            List<AggregatedItemCount> ironUnloaded = inventoryService.countItems(
                    session, postUnload, List.of("minecraft:iron_ingot"), Map.of());
            helper.assertTrue(
                    ironUnloaded.get(0).hasUnknownSources()
                            && ironUnloaded.get(0).unknownReasons().contains("chunk_unloaded"),
                    "Unloaded double chest must preserve chunk_unloaded unknown marker instead of collapsing to 0");

            LOGGER.info("[ARIA_J3_GAMETEST] Double chest dedup, unopened loot restriction, block-break invalidation, and unloaded chunk safety OK");
            helper.succeed();
        } finally {
            player.containerMenu = player.inventoryMenu;
            player.getInventory().clearContent();
            inventoryService.onSessionEnded(session);
            level.removeBlock(absLeft, false);
            level.removeBlock(absRight, false);
            level.removeBlock(absLoot, false);
            level.removeBlock(absBreakable, false);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3FullEndToEndTurnWithMockHttpAndVisibilityAndPerf(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel level = helper.getLevel();
        HttpServer mockHttp = null;
        AriaBridgeService bridge = null;
        LocalModpackKnowledgeService localKnowledge = new LocalModpackKnowledgeService();

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaJ3E2EPlayer"));
        String saveId = "save-j3-e2e-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("sess-j3-e2e", saveId, playerUuid.toString());

        try {
            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                    server.getRecipeManager(), server.registryAccess(), server.getResourceManager(), 1L);
            localKnowledge.updateFromCapture(capture);

            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);

            DefaultTurnEvidenceProvider evidenceProvider =
                    DefaultTurnEvidenceProvider.withSessionProgression(
                            localKnowledge,
                            inventory,
                            visibility,
                            s -> List.of(
                                    ProgressionEntry.publicEntry(
                                            "quest:iron_age",
                                            "gametest_pack",
                                            "铁器时代",
                                            "收集铁锭制作铁镐",
                                            false,
                                            List.of("经验 +50"),
                                            List.of("minecraft:iron_ingot x3")),
                                    ProgressionEntry.hidden("quest:secret_dragon", "gametest_pack")));

            // Start ephemeral loopback mock OpenAI endpoint and inspect raw serialized HTTP payload.
            AtomicInteger httpHits = new AtomicInteger(0);
            AtomicReference<String> rawOutboundBody = new AtomicReference<>("");
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                byte[] body = exchange.getRequestBody().readAllBytes();
                rawOutboundBody.set(new String(body, StandardCharsets.UTF_8));
                httpHits.incrementAndGet();
                String resp = """
                        {
                          "id": "chatcmpl-j3-gametest",
                          "choices": [{
                            "index": 0,
                            "message": {
                              "role": "assistant",
                              "content": "{\\"dialogue\\":\\"当前随身携带 2 个铁锭，制作铁镐还需要 1 个铁锭。\\",\\"overhead_bubble\\":\\"铁镐还缺 1 个铁锭\\"}"
                            }
                          }],
                          "usage": { "prompt_tokens": 220, "completion_tokens": 24, "total_tokens": 244 }
                        }
                        """;
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            mockHttp.start();

            int port = mockHttp.getAddress().getPort();
            Path tmpCfgDir = Files.createTempDirectory("aria-j3-gametest-cfg");
            CloudConfigManager cfgManager = new CloudConfigManager(
                    NativeRuntimeMode.JAVA_LIVE, tmpCfgDir.resolve("aria-cloud.json"));
            String mockEndpoint = "http://127.0.0.1:" + port + "/v1";
            String mockApiKey = "sk-gametest-j3-ephemeral-0001";
            cfgManager.saveConfiguration(
                    new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mockEndpoint, "j3-test-model", 5_000, 512),
                    mockApiKey,
                    false);

            AriaConfig ariaConfig = AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000);
            bridge = McRegistrationHooks.createBridgeService(ariaConfig, cfgManager, evidenceProvider);

            // Place modded/vanilla items on real ServerPlayer & measure server-thread capture latency.
            Item brassHand = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("create:brass_hand"))
                    .filter(it -> it != Items.AIR)
                    .orElse(Items.IRON_PICKAXE);
            player.getInventory().clearContent();
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(brassHand, 1));
            player.getInventory().setItem(1, new ItemStack(Items.IRON_INGOT, 2));

            AtomicReference<Long> serverCaptureMicros = new AtomicReference<>(0L);
            GameThreadBridge realBridge = new GameThreadBridge() {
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
                    long startNs = System.nanoTime();
                    TurnGameContextCapture captured = SnapshotCapture.captureTurnContextOnServerThread(player, s);
                    serverCaptureMicros.set(TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNs));
                    return CompletableFuture.completedFuture(captured);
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
            };
            bridge.setGameBridge(realBridge);
            bridge.onSessionStarted(session);

            CountDownLatch replyLatch = new CountDownLatch(1);
            AtomicReference<AriaProtocolModels.CompanionReplyResponse> replyRef = new AtomicReference<>();
            AtomicReference<String> errorRef = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    replyRef.set(reply);
                    replyLatch.countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errorRef.set(errorCode + ":" + userMessage);
                    replyLatch.countDown();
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

            // Passive events & invalidations must trigger 0 HTTP requests.
            inventory.recordContainerObservation(session, ObservedContainerRecord.historical(
                    ContainerIdentity.single(saveId, playerUuid.toString(), "minecraft:overworld", 1, 64, 1, "chest", "箱子"),
                    1_000L,
                    List.of()));
            helper.assertTrue(httpHits.get() == 0, "Passive storage observations must trigger 0 HTTP calls");

            long e2eStartNs = System.nanoTime();
            bridge.sendMessage("怎么做 minecraft:iron_pickaxe，我缺什么材料？", false);
            helper.assertTrue(replyLatch.await(8, TimeUnit.SECONDS), "Timed out waiting for J3 E2E mock reply");
            long e2eMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - e2eStartNs);

            AriaProtocolModels.CompanionReplyResponse reply = replyRef.get();
            helper.assertTrue(
                    reply != null,
                    "Expected J3 E2E reply without error; got error=" + errorRef.get());
            helper.assertTrue("NONE".equals(reply.action.type), "J3 cloud action must remain NONE");
            helper.assertTrue(httpHits.get() == 1, "Expected exactly 1 mock HTTP call");

            String outboundRaw = rawOutboundBody.get();
            int outboundBytes = outboundRaw.getBytes(StandardCharsets.UTF_8).length;
            helper.assertTrue(
                    outboundBytes > 0 && outboundBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                    "Outbound JSON must be bounded <= 65,536 bytes, got " + outboundBytes);
            helper.assertTrue(!outboundRaw.contains(mockApiKey), "API key must never leak in prompt body");
            helper.assertTrue(!outboundRaw.contains("quest:secret_dragon"), "Hidden quest ID must be stripped pre-LLM");
            helper.assertTrue(outboundRaw.contains("铁器时代"), "Public progression title should be included");

            JsonObject outbound = JsonParser.parseString(outboundRaw).getAsJsonObject();
            JsonObject userCtx = JsonParser.parseString(
                            outbound.getAsJsonArray("messages").get(1).getAsJsonObject().get("content").getAsString())
                    .getAsJsonObject();
            helper.assertTrue(userCtx.has("knowledge_evidence"), "Expected bounded knowledge_evidence in request");
            JsonObject ke = userCtx.getAsJsonObject("knowledge_evidence");
            helper.assertTrue(ke.has("recipes") && !ke.getAsJsonArray("recipes").isEmpty(), "Expected iron_pickaxe recipe");
            helper.assertTrue(ke.has("shortfalls") && !ke.getAsJsonArray("shortfalls").isEmpty(), "Expected material shortfalls");
            helper.assertTrue(
                    ke.has("has_unknown_visibility_progression") && ke.get("has_unknown_visibility_progression").getAsBoolean()
                            || !outboundRaw.contains("quest:secret_dragon"),
                    "Hidden quest must remain invisible");

            Map<String, Object> e2ePerf = new LinkedHashMap<>();
            e2ePerf.put("serverThreadCaptureMicros", serverCaptureMicros.get());
            e2ePerf.put("fullTurnLatencyMs", e2eMs);
            e2ePerf.put("outboundHttpRequestBytes", outboundBytes);
            e2ePerf.put("mainHandItem", BuiltInRegistries.ITEM.getKey(brassHand).toString());
            writeMetricsReportSection("e2eTurn", e2ePerf);

            cfgManager.shutdown();
            deleteRecursivelyIfExists(tmpCfgDir);
            LOGGER.info(
                    "[ARIA_J3_GAMETEST] E2E OK: serverCaptureUs={}, e2eMs={}, payloadBytes={}, held={}",
                    serverCaptureMicros.get(), e2eMs, outboundBytes, BuiltInRegistries.ITEM.getKey(brassHand));
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("j3FullEndToEndTurnWithMockHttpAndVisibilityAndPerf failed: " + ex.getMessage());
        } finally {
            player.getInventory().clearContent();
            if (bridge != null) {
                bridge.shutdown();
            }
            if (mockHttp != null) {
                mockHttp.stop(0);
            }
            localKnowledge.shutdown();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400)
    public static void j3_1LargeLiveTagAndMixedChestStackProjectionAndHttpWireCheck(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel level = helper.getLevel();
        HttpServer mockHttp = null;
        AriaBridgeService bridge = null;
        LocalModpackKnowledgeService localKnowledge = new LocalModpackKnowledgeService();

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaJ31Player"));
        String saveId = "save-j31-live-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("sess-j31-live", saveId, playerUuid.toString());
        BlockPos absChest = helper.absolutePos(new BlockPos(2, 2, 2));

        try {
            RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                    server.getRecipeManager(), server.registryAccess(), server.getResourceManager(), 1L);
            localKnowledge.updateFromCapture(capture);

            // 1. Live >128-member tag audit: verify complete membership resolves last member beyond 128 cap
            Optional<Map.Entry<String, List<String>>> largeTag = capture.tagToItemIds().entrySet().stream()
                    .filter(e -> e.getValue().size() > 128)
                    .max(Comparator.comparingInt(e -> e.getValue().size()));
            helper.assertTrue(largeTag.isPresent(), "Expected at least one live tag with >128 members in 22-mod pack");
            String tagId = largeTag.get().getKey();
            List<String> tagList = largeTag.get().getValue();
            String tailMemberId = tagList.get(tagList.size() - 1);
            helper.assertTrue(
                    localKnowledge.resolveTagMembers(tagId, 500).size() == 128,
                    "Display tag cap stays 128");
            ModpackKnowledgePort.TagMembershipResolution completeTag =
                    localKnowledge.resolveCompleteTagMembership(tagId);
            helper.assertTrue(completeTag.resolved() && completeTag.complete(), "Expected complete live tag resolution");
            helper.assertTrue(
                    completeTag.memberItemIds().size() == tagList.size(),
                    "Complete tag member count mismatch");
            helper.assertTrue(completeTag.memberItemIds().contains(tailMemberId), "Missing tail member beyond 128");

            // 2. Real mixed chest with iron ingots + diamonds + custom-named book
            level.setBlock(absChest.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absChest, Blocks.CHEST.defaultBlockState(), 2);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(absChest);
            helper.assertTrue(chestBe != null, "Expected mixed ChestBlockEntity");
            chestBe.setItem(0, new ItemStack(Items.IRON_INGOT, 32));
            chestBe.setItem(1, new ItemStack(Items.DIAMOND, 12));
            ItemStack secretBook = new ItemStack(Items.WRITTEN_BOOK, 1);
            secretBook.set(DataComponents.CUSTOM_NAME, Component.literal("Secret Diary"));
            chestBe.setItem(2, secretBook);

            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(localKnowledge, inventory, visibility);

            MenuProvider mp = level.getBlockState(absChest).getMenuProvider(level, absChest);
            AbstractContainerMenu menu = mp.createMenu(7, player.getInventory(), player);
            player.containerMenu = menu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, menu));
            TurnGameContextCapture duringOpen = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            if (duringOpen.openContainerNow() != null) {
                inventory.recordContainerObservation(session, duringOpen.openContainerNow());
            }
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, menu));
            player.containerMenu = player.inventoryMenu;

            TurnGameContextCapture closedCtx = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            AtomicReference<TurnGameContextCapture> activeCtxRef = new AtomicReference<>(closedCtx);

            AtomicReference<String> rawOutboundBody = new AtomicReference<>("");
            mockHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockHttp.setExecutor(Executors.newCachedThreadPool());
            mockHttp.createContext("/v1/chat/completions", exchange -> {
                rawOutboundBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                String resp = "{\"id\":\"j31\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"dialogue\\\":\\\"共有 32 个铁锭。\\\",\\\"overhead_bubble\\\":\\\"32 个铁锭\\\"}\"}}]}";
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            mockHttp.start();

            Path tmpCfgDir = Files.createTempDirectory("aria-j31-gametest-cfg");
            CloudConfigManager cfgManager = new CloudConfigManager(
                    NativeRuntimeMode.JAVA_LIVE, tmpCfgDir.resolve("aria-cloud.json"));
            cfgManager.saveConfiguration(
                    new CloudProviderConfig(
                            CloudProviderPreset.OPENAI_COMPATIBLE,
                            "http://127.0.0.1:" + mockHttp.getAddress().getPort() + "/v1",
                            "j31-test-model",
                            5_000,
                            512),
                    "sk-gametest-j31-ephemeral",
                    false);
            AriaConfig ariaConfig = AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000);
            bridge = McRegistrationHooks.createBridgeService(ariaConfig, cfgManager, evidenceProvider);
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
                    return CompletableFuture.completedFuture(activeCtxRef.get());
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

            AtomicReference<CountDownLatch> turnLatch = new AtomicReference<>(new CountDownLatch(1));
            AtomicReference<String> errorRef = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    turnLatch.get().countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    errorRef.set(errorCode + ":" + userMessage);
                    turnLatch.get().countDown();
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

            bridge.sendMessage("How many minecraft:iron_ingot do I have?", false);
            helper.assertTrue(
                    turnLatch.get().await(8, TimeUnit.SECONDS) && errorRef.get().isEmpty(),
                    "Expected iron query turn to succeed, err=" + errorRef.get());
            String ironHttp = rawOutboundBody.get();
            helper.assertTrue(ironHttp.contains("minecraft:iron_ingot"), "Iron query HTTP must include iron_ingot");
            helper.assertTrue(!ironHttp.contains("minecraft:diamond"), "Iron query HTTP must NOT disclose diamond");
            helper.assertTrue(!ironHttp.contains("Secret Diary"), "Iron query HTTP must NOT disclose Secret Diary");

            activeCtxRef.set(duringOpen);
            turnLatch.set(new CountDownLatch(1));
            bridge.sendMessage("What useful items are in this chest?", false);
            helper.assertTrue(
                    turnLatch.get().await(8, TimeUnit.SECONDS) && errorRef.get().isEmpty(),
                    "Expected chest contents turn to succeed, err=" + errorRef.get());
            String chestHttp = rawOutboundBody.get();
            helper.assertTrue(chestHttp.contains("minecraft:diamond"), "Explicit CHEST_CONTENTS must keep diamond");
            helper.assertTrue(chestHttp.contains("Secret Diary"), "Explicit CHEST_CONTENTS must keep Secret Diary");

            cfgManager.shutdown();
            deleteRecursivelyIfExists(tmpCfgDir);
            LOGGER.info(
                    "[ARIA_J3_1_GAMETEST] OK: largeTag={} ({} members, tail={}), mixedChest http wire redaction verified",
                    tagId,
                    tagList.size(),
                    tailMemberId);
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("j3_1LargeLiveTagAndMixedChestStackProjectionAndHttpWireCheck failed: " + ex.getMessage());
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
        }
    }

    private static long awaitGenerationAdvance(
            LocalModpackKnowledgeService service, long priorGen, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long current = service.currentGeneration();
            if (current > priorGen && service.getMetrics().indexReady()) {
                return current;
            }
            Thread.sleep(25L);
        }
        return service.currentGeneration();
    }

    private static void deleteRecursivelyIfExists(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best effort cleanup.
                }
            });
        }
    }

    private static synchronized void exportPerRecipeBaselineIfAbsent(
            MinecraftServer server, RuntimeKnowledgeCapture capture) {
        try {
            Path repoRoot = Path.of("").toAbsolutePath().normalize();
            while (repoRoot != null
                    && !(Files.exists(repoRoot.resolve("AGENTS.md"))
                            && Files.isDirectory(repoRoot.resolve("mod")))) {
                repoRoot = repoRoot.getParent();
            }
            if (repoRoot == null) {
                return;
            }
            Path outPath = repoRoot.resolve("reports").resolve("gametest").resolve("j3_1_per_recipe_baseline.json");
            if (Files.exists(outPath)) {
                return;
            }
            Files.createDirectories(outPath.getParent());

            Map<String, net.minecraft.world.item.crafting.RecipeHolder<?>> holderById = new LinkedHashMap<>();
            for (var h : server.getRecipeManager().getRecipes()) {
                if (h != null && h.id() != null) {
                    holderById.put(h.id().toString().toLowerCase(Locale.ROOT), h);
                }
            }

            List<Map<String, Object>> recipesOut = new ArrayList<>(capture.loadedRecipes().size());
            for (RecipeRecord rec : capture.loadedRecipes()) {
                var holder = holderById.get(rec.recipeId());
                String serializerId = "unknown";
                boolean isSpecial = false;
                boolean isCustomRecipe = false;
                if (holder != null && holder.value() != null) {
                    var recipe = holder.value();
                    isSpecial = recipe.isSpecial();
                    isCustomRecipe = recipe instanceof net.minecraft.world.item.crafting.CustomRecipe;
                    try {
                        ResourceLocation serKey = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
                        serializerId = serKey == null
                                ? recipe.getClass().getSimpleName()
                                : serKey.toString().toLowerCase(Locale.ROOT);
                    } catch (Throwable ignored) {
                        serializerId = recipe.getClass().getSimpleName();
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
                for (var in : rec.inputs()) {
                    Map<String, Object> inMap = new LinkedHashMap<>();
                    inMap.put("slotIndex", in.slotIndex());
                    inMap.put("kind", in.kind());
                    if (in.tagId() != null) {
                        inMap.put("tagId", in.tagId());
                    }
                    inMap.put("count", in.count());
                    inMap.put("alternativesCount", in.alternatives().size());
                    if (!in.alternatives().isEmpty()) {
                        inMap.put("firstAltItemId", in.alternatives().get(0).itemId());
                    }
                    inMap.put("customOrUnsupported", in.customOrUnsupported());
                    if (!in.unsupportedReason().isEmpty()) {
                        inMap.put("unsupportedReason", in.unsupportedReason());
                    }
                    inRows.add(inMap);
                }
                List<Map<String, Object>> outRows = new ArrayList<>(rec.outputs().size());
                for (var out : rec.outputs()) {
                    Map<String, Object> outMap = new LinkedHashMap<>();
                    outMap.put("itemId", out.itemId());
                    outMap.put("count", out.count());
                    outMap.put("dynamicOrEmpty", out.dynamicOrEmpty());
                    if (!out.components().isEmpty()) {
                        outMap.put("components", out.components());
                    }
                    outRows.add(outMap);
                }
                Map<String, Object> extracted = new LinkedHashMap<>();
                extracted.put("categoryLabel", rec.categoryLabel());
                extracted.put("source", rec.source());
                extracted.put("datapackModifiedOrAdded", rec.datapackModifiedOrAdded());
                extracted.put("overridesVanilla", rec.overridesVanilla());
                extracted.put("inputs", inRows);
                extracted.put("outputs", outRows);
                row.put("extracted", extracted);
                recipesOut.add(row);
            }

            Map<String, Object> root = new LinkedHashMap<>();
            root.put("baselineContract", "j3_1");
            root.put("registeredItemCount", capture.registeredItems().size());
            root.put("indexedTagCount", capture.tagToItemIds().size());
            root.put("totalRecipes", recipesOut.size());
            root.put("recipes", recipesOut);
            Files.writeString(
                    outPath,
                    new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[ARIA_J3_1_BASELINE] Exported {} per-recipe rows to {}", recipesOut.size(), outPath);
        } catch (Throwable ex) {
            LOGGER.warn("Failed exporting j3_1_per_recipe_baseline.json: {}", ex.getMessage());
        }
    }

    private static synchronized void writeStandaloneJsonReport(String fileName, Object payload) {
        try {
            Path repoRoot = Path.of("").toAbsolutePath().normalize();
            while (repoRoot != null
                    && !(Files.exists(repoRoot.resolve("AGENTS.md"))
                            && Files.isDirectory(repoRoot.resolve("mod")))) {
                repoRoot = repoRoot.getParent();
            }
            if (repoRoot == null) {
                return;
            }
            Path reportPath = repoRoot.resolve("reports").resolve("gametest").resolve(fileName);
            Files.createDirectories(reportPath.getParent());
            Files.writeString(
                    reportPath,
                    new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(payload),
                    StandardCharsets.UTF_8);
        } catch (Throwable ex) {
            LOGGER.debug("Skipping {} write: {}", fileName, ex.getMessage());
        }
    }

    private static synchronized void writeMetricsReportSection(String key, Map<String, Object> section) {
        try {
            Path repoRoot = Path.of("").toAbsolutePath().normalize();
            while (repoRoot != null
                    && !(Files.exists(repoRoot.resolve("AGENTS.md"))
                            && Files.isDirectory(repoRoot.resolve("mod")))) {
                repoRoot = repoRoot.getParent();
            }
            if (repoRoot == null) {
                return;
            }
            Path reportPath = repoRoot.resolve("reports").resolve("gametest").resolve("j3_gametest_metrics.json");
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
            LOGGER.debug("Skipping j3_gametest_metrics.json write: {}", ex.getMessage());
        }
    }
}
