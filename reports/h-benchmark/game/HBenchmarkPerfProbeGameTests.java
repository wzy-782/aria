package com.aria.companion.gametest;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Test-only H-Benchmark performance, reload hitch, stale-window, session-switch cleanup,
 * and zero-model-call probe running inside the real headless 22-mod NeoForge 1.21.1 GameTestServer.
 *
 * <p>Lives strictly in {@code src/gametest/} — zero production code modifications.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HBenchmarkPerfProbeGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.hbench");
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .serializeNulls()
            .create();
    private static final Map<String, Object> IN_MEMORY_REPORT_ROOT = new LinkedHashMap<>();

    private HBenchmarkPerfProbeGameTests() {}

    /**
     * Probe 2(a): Server-thread capture vs off-thread async index build split
     * (1 first-in-probe + 5 warm full cycles, plus separate sub-phase decomposition).
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "hbench_1_capture_split")
    public static void hbenchCaptureVsAsyncIndexBuildSplit(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(server.isSameThread(), "Probe 2(a) must execute on Minecraft server thread");

        Map<String, Object> section = new LinkedHashMap<>();
        section.put("serverThreadName", Thread.currentThread().getName());
        section.put("serverTickAtStart", server.getTickCount());
        section.put(
                "eventCaptureKnowledgeGenAtStart",
                eventCapture == null ? -1L : eventCapture.getKnowledgeGeneration());
        section.put(
                "jvmWarmthDisclosure",
                "GameTestServer already executed ServerStartedEvent capture during boot and defaultBatch tests "
                        + "before this batch; iteration 0 is first-in-probe fresh-service cycle, iterations 1..5 are warm cycles.");

        List<Map<String, Object>> fullCycles = new ArrayList<>();
        boolean observedOffThreadIndexer = false;

        try {
            int totalIterations = 6; // 1 first-in-probe + 5 warm
            for (int i = 0; i < totalIterations; i++) {
                long gen = 100L + i;
                String phase = (i == 0) ? "first_in_probe" : "warm";

                // 1) Measure server-thread capture via unmodified production entry point.
                GcMemSnap capBefore = GcMemSnap.take();
                long capStartNs = System.nanoTime();
                RuntimeKnowledgeCapture capture =
                        RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, gen);
                long capEndNs = System.nanoTime();
                GcMemSnap capAfter = GcMemSnap.take();
                long capNs = capEndNs - capStartNs;

                // Assert correctness BEFORE recording timing.
                helper.assertTrue(capture.complete(), "Expected complete capture on iteration " + i);
                helper.assertTrue(
                        capture.generation() == gen,
                        "Expected capture generation=" + gen + ", got " + capture.generation());
                helper.assertTrue(
                        capture.registeredItems().size() >= 2500,
                        "Expected >= 2500 registered items, got " + capture.registeredItems().size());
                helper.assertTrue(
                        capture.tagToItemIds().size() >= 700,
                        "Expected >= 700 item tags, got " + capture.tagToItemIds().size());
                helper.assertTrue(
                        capture.loadedRecipes().size() >= 4500,
                        "Expected >= 4500 recipes, got " + capture.loadedRecipes().size());

                // 2) Measure off-thread async index build on a fresh LocalModpackKnowledgeService.
                LocalModpackKnowledgeService service = new LocalModpackKnowledgeService();
                try {
                    GcMemSnap buildBefore = GcMemSnap.take();
                    long submitStartNs = System.nanoTime();
                    CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> future =
                            service.updateFromCaptureAsync(capture);
                    long submitEndNs = System.nanoTime();
                    ModpackKnowledgePort.KnowledgeMetrics metrics = future.get(15, TimeUnit.SECONDS);
                    long asyncDoneNs = System.nanoTime();
                    GcMemSnap buildAfter = GcMemSnap.take();

                    long submitNs = submitEndNs - submitStartNs;
                    long asyncBuildWallNs = asyncDoneNs - submitStartNs;

                    // Verify off-thread daemon indexer thread exists (not Server thread).
                    boolean hasIndexerThread = Thread.getAllStackTraces().keySet().stream()
                            .anyMatch(t -> "aria-knowledge-indexer".equals(t.getName()) && t.isDaemon());
                    if (hasIndexerThread) {
                        observedOffThreadIndexer = true;
                    }

                    // Assert build correctness BEFORE recording timing.
                    helper.assertTrue(metrics.indexReady(), "Async index must be ready on iteration " + i);
                    helper.assertTrue(
                            metrics.generation() == gen,
                            "Expected index generation=" + gen + ", got " + metrics.generation());
                    helper.assertTrue(
                            metrics.indexedItemCount() == capture.registeredItems().size(),
                            "Indexed item count mismatch");
                    helper.assertTrue(
                            metrics.indexedRecipeCount() == capture.loadedRecipes().size(),
                            "Indexed recipe count mismatch");
                    helper.assertTrue(
                            metrics.supportedRecipeCount() > 0
                                    && (metrics.partialRecipeCount() + metrics.unsupportedRecipeCount()) > 0,
                            "Expected supported + partial/unsupported recipes");

                    // Sanity verification queries (timed separately from capture & build).
                    long qStartNs = System.nanoTime();
                    ModpackKnowledgePort.ItemLookupResult brass = service.inspectItem("create:brass_hand", 8);
                    ModpackKnowledgePort.RecipeQueryResult shield =
                            service.findRecipes("minecraft:shield", true, 8);
                    ModpackKnowledgePort.UsageQueryResult ironUses =
                            service.findItemUses("minecraft:iron_ingot", true, 10);
                    long qNs = System.nanoTime() - qStartNs;
                    helper.assertTrue(
                            brass.items().stream().anyMatch(it -> "create:brass_hand".equals(it.itemId())),
                            "Expected create:brass_hand in index");
                    helper.assertTrue(!shield.recipes().isEmpty(), "Expected minecraft:shield recipe");
                    helper.assertTrue(!ironUses.usages().isEmpty(), "Expected minecraft:iron_ingot usages");

                    Map<String, Object> iterRec = new LinkedHashMap<>();
                    iterRec.put("iterationIndex", i);
                    iterRec.put("phase", phase);
                    iterRec.put("generation", gen);
                    iterRec.put("correctnessPassed", true);
                    iterRec.put("serverThreadCapture", timingWithGc(capNs, capBefore, capAfter));
                    iterRec.put("asyncSubmitOnServerThread", timingOnly(submitNs));
                    iterRec.put("asyncIndexBuildOffThreadWall", timingWithGc(asyncBuildWallNs, buildBefore, buildAfter));
                    iterRec.put("serviceReportedLastBuildDurationMs", metrics.lastBuildDurationMs());
                    iterRec.put("offThreadIndexerDaemonVerified", hasIndexerThread);
                    iterRec.put("verificationThreeQueries", timingOnly(qNs));
                    iterRec.put("counts", Map.of(
                            "items", metrics.indexedItemCount(),
                            "tags", metrics.indexedTagCount(),
                            "recipes", metrics.indexedRecipeCount(),
                            "supported", metrics.supportedRecipeCount(),
                            "partial", metrics.partialRecipeCount(),
                            "unsupported", metrics.unsupportedRecipeCount()));
                    fullCycles.add(iterRec);
                } finally {
                    service.shutdown();
                }
            }

            helper.assertTrue(observedOffThreadIndexer, "Expected daemon thread aria-knowledge-indexer");

            // 3) Sub-phase decomposition via separate unmodified calls (5 warm iterations).
            //    - items + tags only: captureFrom(null, registries, null, gen)
            //    - items + tags + provenance: captureFrom(null, registries, resourceManager, gen)
            //    - provenance scan only: FileToIdConverter.json("recipe").listMatchingResourceStacks(rm)
            //    - full capture reference: captureOnServerThread(server, gen)
            List<Map<String, Object>> subphaseSamples = new ArrayList<>();
            FileToIdConverter recipeConverter = FileToIdConverter.json("recipe");
            for (int i = 0; i < 5; i++) {
                long subGen = 200L + i;

                long t1Start = System.nanoTime();
                RuntimeKnowledgeCapture itemsTagsCap = RuntimeRegistryAndRecipeCapture.captureFrom(
                        null, server.registryAccess(), null, subGen);
                long itemsTagsNs = System.nanoTime() - t1Start;
                helper.assertTrue(
                        itemsTagsCap.registeredItems().size() >= 2500
                                && itemsTagsCap.tagToItemIds().size() >= 700
                                && itemsTagsCap.loadedRecipes().isEmpty(),
                        "Items+tags-only capture invariant failed");

                long t2Start = System.nanoTime();
                Map<ResourceLocation, List<Resource>> rawProvStacks =
                        recipeConverter.listMatchingResourceStacks(server.getResourceManager());
                long rawProvScanNs = System.nanoTime() - t2Start;
                helper.assertTrue(rawProvStacks.size() >= 4000, "Expected >= 4000 recipe JSON resources");

                long t3Start = System.nanoTime();
                RuntimeKnowledgeCapture itemsTagsProvCap = RuntimeRegistryAndRecipeCapture.captureFrom(
                        null, server.registryAccess(), server.getResourceManager(), subGen);
                long itemsTagsProvNs = System.nanoTime() - t3Start;
                helper.assertTrue(
                        itemsTagsProvCap.registeredItems().size() == itemsTagsCap.registeredItems().size()
                                && itemsTagsProvCap.loadedRecipes().isEmpty(),
                        "Items+tags+provenance capture invariant failed");

                long t4Start = System.nanoTime();
                RuntimeKnowledgeCapture fullRefCap =
                        RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, subGen);
                long fullRefNs = System.nanoTime() - t4Start;
                helper.assertTrue(
                        fullRefCap.complete() && fullRefCap.loadedRecipes().size() >= 4500,
                        "Full capture reference invariant failed");

                Map<String, Object> subRec = new LinkedHashMap<>();
                subRec.put("iterationIndex", i);
                subRec.put("itemsAndTagsOnly", timingOnly(itemsTagsNs));
                subRec.put("provenanceResourceListOnly", timingOnly(rawProvScanNs));
                subRec.put("provenanceResourceFileCount", rawProvStacks.size());
                subRec.put("itemsTagsAndProvenanceCombined", timingOnly(itemsTagsProvNs));
                subRec.put("fullCaptureReference", timingOnly(fullRefNs));
                subRec.put("derivedProvenanceDeltaMs", round3((itemsTagsProvNs - itemsTagsNs) / 1_000_000.0));
                subRec.put("derivedRecipeExtractionDeltaMs", round3((fullRefNs - itemsTagsProvNs) / 1_000_000.0));
                subphaseSamples.add(subRec);
            }

            section.put("fullCycles", fullCycles);
            section.put(
                    "subphaseDecompositionNote",
                    "Measured via separate unmodified calls to RuntimeRegistryAndRecipeCapture.captureFrom(...) "
                            + "and FileToIdConverter.json(\"recipe\").listMatchingResourceStacks(...); deltas are derived differences across separate calls.");
            section.put("subphaseDecompositionSeparateCalls", subphaseSamples);
            writeProbeSection("captureVsAsyncIndexBuildSplit", section);

            LOGGER.info(
                    "[HBENCH_PROBE_A] OK: 1 first-in-probe + 5 warm cycles & 5 subphase samples recorded (items={}, recipes={})",
                    ((Map<?, ?>) fullCycles.get(0).get("counts")).get("items"),
                    ((Map<?, ?>) fullCycles.get(0).get("counts")).get("recipes"));
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("hbenchCaptureVsAsyncIndexBuildSplit failed: " + ex.getMessage());
        }
    }

    /**
     * Probe 2(b): Real temporary datapack load (minecraft:shield copper override + aria_hbench:probe_recipe)
     * and removal via server.reloadResources(...), measuring server-thread reload block duration,
     * GameEventCapture server-thread capture hitch, async swap completion, and stale-result window.
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "hbench_2_datapack_reload")
    public static void hbenchDatapackReloadHitchAndStaleWindow(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledgeService = McRegistrationHooks.getOrCreateKnowledgeService();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(eventCapture != null, "Expected common GameEventCapture wired via McRegistrationHooks");

        PackRepository packRepo = server.getPackRepository();
        List<String> originalSelected = new ArrayList<>(packRepo.getSelectedIds());
        Path datapackRoot = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve("aria_hbench_probe_pack");
        ReloadEventObserver observer = new ReloadEventObserver();

        try {
            // Wait for any prior async index build to settle before measuring reload.
            long expectedSettledGen = Math.max(1L, eventCapture.getKnowledgeGeneration());
            awaitGenerationAtLeast(knowledgeService, expectedSettledGen, 8_000L);
            helper.assertTrue(
                    knowledgeService.getMetrics().indexReady(),
                    "Knowledge index must be ready prior to reload probe");

            // Verify pre-reload baseline recipes (vanilla iron shield, no aria_hbench:probe_recipe).
            Optional<RecipeRecord> preShield = findExactRecipe(knowledgeService, "minecraft:shield");
            helper.assertTrue(preShield.isPresent(), "Pre-reload minecraft:shield must exist");
            helper.assertTrue(
                    recipeConsumesItem(preShield.get(), "minecraft:iron_ingot")
                            && !recipeConsumesItem(preShield.get(), "minecraft:copper_ingot"),
                    "Pre-reload shield must consume iron_ingot and not copper_ingot");
            helper.assertTrue(
                    !hasRecipeForOutput(knowledgeService, "minecraft:torch", "aria_hbench:probe_recipe"),
                    "Pre-reload aria_hbench:probe_recipe must not exist");

            // Prepare temporary datapack on disk (outside timed reload window).
            deleteRecursivelyIfExists(datapackRoot);
            Files.createDirectories(datapackRoot.resolve("data/minecraft/recipe"));
            Files.createDirectories(datapackRoot.resolve("data/aria_hbench/recipe"));
            Files.writeString(
                    datapackRoot.resolve("pack.mcmeta"),
                    "{\"pack\":{\"pack_format\":48,\"description\":\"Aria H-Benchmark Probe Datapack\"}}",
                    StandardCharsets.UTF_8);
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
            Files.writeString(
                    datapackRoot.resolve("data/aria_hbench/recipe/probe_recipe.json"),
                    """
                    {
                      "type": "minecraft:crafting_shapeless",
                      "category": "misc",
                      "ingredients": [
                        { "item": "minecraft:copper_ingot" },
                        { "item": "minecraft:coal" }
                      ],
                      "result": {
                        "id": "minecraft:torch",
                        "count": 4
                      }
                    }
                    """,
                    StandardCharsets.UTF_8);

            packRepo.reload();
            String probePackId = "file/aria_hbench_probe_pack";
            helper.assertTrue(
                    packRepo.getAvailableIds().contains(probePackId),
                    "PackRepository must discover probe datapack: " + packRepo.getAvailableIds());
            List<String> withPack = new ArrayList<>(originalSelected);
            withPack.add(probePackId);

            NeoForge.EVENT_BUS.register(observer);

            // Phase 1: Datapack LOAD (override minecraft:shield -> copper + add aria_hbench:probe_recipe).
            Map<String, Object> loadResult = runObservedReload(
                    server,
                    knowledgeService,
                    eventCapture,
                    observer,
                    withPack,
                    "datapack_load_override_and_add",
                    true,
                    helper);

            // Verify post-load correctness.
            Optional<RecipeRecord> postLoadShield = findExactRecipe(knowledgeService, "minecraft:shield");
            helper.assertTrue(postLoadShield.isPresent(), "Post-load minecraft:shield must exist");
            helper.assertTrue(
                    postLoadShield.get().datapackModifiedOrAdded() && postLoadShield.get().overridesVanilla(),
                    "Overridden shield must be marked datapackModifiedOrAdded & overridesVanilla");
            helper.assertTrue(
                    recipeConsumesItem(postLoadShield.get(), "minecraft:copper_ingot")
                            && !recipeConsumesItem(postLoadShield.get(), "minecraft:iron_ingot"),
                    "Overridden shield must consume copper_ingot and not iron_ingot");
            helper.assertTrue(
                    hasRecipeForOutput(knowledgeService, "minecraft:torch", "aria_hbench:probe_recipe"),
                    "Added aria_hbench:probe_recipe must be indexed after load");

            // Phase 2: Datapack REMOVAL (restore vanilla minecraft:shield + remove aria_hbench:probe_recipe).
            deleteRecursivelyIfExists(datapackRoot);
            packRepo.reload();
            Map<String, Object> removeResult = runObservedReload(
                    server,
                    knowledgeService,
                    eventCapture,
                    observer,
                    originalSelected,
                    "datapack_removal_rollback",
                    false,
                    helper);

            // Verify post-removal correctness.
            Optional<RecipeRecord> postRemoveShield = findExactRecipe(knowledgeService, "minecraft:shield");
            helper.assertTrue(postRemoveShield.isPresent(), "Restored vanilla minecraft:shield must exist");
            helper.assertTrue(
                    recipeConsumesItem(postRemoveShield.get(), "minecraft:iron_ingot")
                            && !recipeConsumesItem(postRemoveShield.get(), "minecraft:copper_ingot"),
                    "Restored shield must consume iron_ingot again and not copper_ingot");
            helper.assertTrue(
                    !hasRecipeForOutput(knowledgeService, "minecraft:torch", "aria_hbench:probe_recipe"),
                    "Removed aria_hbench:probe_recipe must disappear after removal");

            Map<String, Object> section = new LinkedHashMap<>();
            section.put("datapackLoad", loadResult);
            section.put("datapackRemoval", removeResult);
            writeProbeSection("datapackReloadHitchAndStaleWindow", section);

            LOGGER.info(
                    "[HBENCH_PROBE_B] OK: loadReloadMs={}, loadConcurrentStaleMs={}, removeReloadMs={}, removeConcurrentStaleMs={}",
                    ((Map<?, ?>) loadResult.get("reloadResourcesTotalServerBlock")).get("durationMs"),
                    ((Map<?, ?>) loadResult.get("concurrentReaderStaleWindow")).get("durationMs"),
                    ((Map<?, ?>) removeResult.get("reloadResourcesTotalServerBlock")).get("durationMs"),
                    ((Map<?, ?>) removeResult.get("concurrentReaderStaleWindow")).get("durationMs"));
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("hbenchDatapackReloadHitchAndStaleWindow failed: " + ex.getMessage());
        } finally {
            eventCapture.setKnowledgeCaptureListener(null);
            try {
                NeoForge.EVENT_BUS.unregister(observer);
            } catch (Exception ignored) {
            }
            try {
                if (Files.exists(datapackRoot)) {
                    deleteRecursivelyIfExists(datapackRoot);
                    packRepo.reload();
                    CompletableFuture<Void> restore = server.reloadResources(originalSelected);
                    server.managedBlock(restore::isDone);
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static Map<String, Object> runObservedReload(
            MinecraftServer server,
            LocalModpackKnowledgeService knowledgeService,
            GameEventCapture eventCapture,
            ReloadEventObserver observer,
            List<String> targetPacks,
            String phaseName,
            boolean expectCopperAfterSwap,
            GameTestHelper helper) throws Exception {
        long genBefore = knowledgeService.currentGeneration();
        long eventGenBefore = eventCapture.getKnowledgeGeneration();

        observer.reset();
        AtomicBoolean armed = new AtomicBoolean(false);
        AtomicInteger captureCallbacks = new AtomicInteger(0);
        AtomicLong capturedGen = new AtomicLong(-1L);
        AtomicLong captureDispatchedNs = new AtomicLong(0L);
        AtomicLong genAtDispatchInstant = new AtomicLong(-1L);
        AtomicBoolean staleShieldAtDispatchInstant = new AtomicBoolean(false);
        AtomicReference<String> captureThreadName = new AtomicReference<>("");
        CountDownLatch dispatchLatch = new CountDownLatch(1);

        // Background concurrent reader thread (simulating Aria's off-thread TurnEvidenceProvider
        // querying LocalModpackKnowledgeService concurrently while async rebuild is in flight).
        AtomicBoolean readerStaleObserved = new AtomicBoolean(false);
        AtomicInteger readerStalePolls = new AtomicInteger(0);
        AtomicInteger readerTotalPolls = new AtomicInteger(0);
        AtomicLong readerObservedOldGen = new AtomicLong(-1L);
        AtomicBoolean readerReturnedOldShieldRecipe = new AtomicBoolean(false);
        AtomicLong readerFreshNs = new AtomicLong(0L);
        AtomicLong readerFinalGen = new AtomicLong(-1L);

        Thread concurrentReader = new Thread(() -> {
            try {
                if (!dispatchLatch.await(15, TimeUnit.SECONDS)) {
                    return;
                }
                long targetGen = capturedGen.get();
                long deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (System.nanoTime() < deadlineNs) {
                    long curGen = knowledgeService.currentGeneration();
                    boolean ready = knowledgeService.getMetrics().indexReady();
                    Optional<RecipeRecord> shieldOpt = findExactRecipe(knowledgeService, "minecraft:shield");
                    readerTotalPolls.incrementAndGet();
                    if (curGen >= targetGen && ready) {
                        readerFreshNs.set(System.nanoTime());
                        readerFinalGen.set(curGen);
                        return;
                    }
                    readerStaleObserved.set(true);
                    readerStalePolls.incrementAndGet();
                    if (readerObservedOldGen.get() < 0L) {
                        readerObservedOldGen.set(curGen);
                    }
                    if (shieldOpt.isPresent()) {
                        boolean hasOldIngredient = expectCopperAfterSwap
                                ? recipeConsumesItem(shieldOpt.get(), "minecraft:iron_ingot")
                                : recipeConsumesItem(shieldOpt.get(), "minecraft:copper_ingot");
                        if (hasOldIngredient) {
                            readerReturnedOldShieldRecipe.set(true);
                        }
                    }
                    Thread.onSpinWait();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "aria-hbench-stale-observer");
        concurrentReader.setDaemon(true);
        concurrentReader.start();

        eventCapture.setKnowledgeCaptureListener(cap -> {
            if (!armed.get() || cap == null || cap.generation() <= eventGenBefore) {
                return;
            }
            long nowNs = System.nanoTime();
            int count = captureCallbacks.incrementAndGet();
            if (count == 1) {
                captureDispatchedNs.set(nowNs);
                capturedGen.set(cap.generation());
                captureThreadName.set(Thread.currentThread().getName());
                long curGenNow = knowledgeService.currentGeneration();
                genAtDispatchInstant.set(curGenNow);
                Optional<RecipeRecord> shieldNow = findExactRecipe(knowledgeService, "minecraft:shield");
                boolean oldIng = shieldNow.isPresent()
                        && (expectCopperAfterSwap
                                ? recipeConsumesItem(shieldNow.get(), "minecraft:iron_ingot")
                                : recipeConsumesItem(shieldNow.get(), "minecraft:copper_ingot"));
                staleShieldAtDispatchInstant.set(curGenNow < cap.generation() && oldIng);
                dispatchLatch.countDown();
            }
        });

        GcMemSnap beforeReload = GcMemSnap.take();
        armed.set(true);
        observer.arm();
        long reloadStartNs = System.nanoTime();
        CompletableFuture<Void> reloadFuture = server.reloadResources(targetPacks);
        server.managedBlock(reloadFuture::isDone);
        reloadFuture.join();
        long reloadJoinDoneNs = System.nanoTime();
        GcMemSnap afterReload = GcMemSnap.take();
        observer.disarm();
        armed.set(false);
        eventCapture.setKnowledgeCaptureListener(null);

        long targetGen = capturedGen.get();
        helper.assertTrue(
                targetGen > genBefore,
                phaseName + ": Expected GameEventCapture to capture new generation > " + genBefore
                        + ", got " + targetGen);

        // Immediately after server.reloadResources join returns, poll on server thread until swap completes.
        long postJoinStartNs = System.nanoTime();
        long postJoinFirstGen = -1L;
        boolean postJoinFirstHadOldRecipe = false;
        boolean postJoinStaleObserved = false;
        int postJoinStalePolls = 0;
        int postJoinTotalPolls = 0;
        long postJoinFreshNs = postJoinStartNs;
        long postDeadlineNs = postJoinStartNs + TimeUnit.SECONDS.toNanos(10);

        while (System.nanoTime() < postDeadlineNs) {
            long curGen = knowledgeService.currentGeneration();
            boolean ready = knowledgeService.getMetrics().indexReady();
            Optional<RecipeRecord> shieldOpt = findExactRecipe(knowledgeService, "minecraft:shield");
            boolean hasOldIng = shieldOpt.isPresent()
                    && (expectCopperAfterSwap
                            ? recipeConsumesItem(shieldOpt.get(), "minecraft:iron_ingot")
                            : recipeConsumesItem(shieldOpt.get(), "minecraft:copper_ingot"));
            if (postJoinTotalPolls == 0) {
                postJoinFirstGen = curGen;
                postJoinFirstHadOldRecipe = hasOldIng;
            }
            postJoinTotalPolls++;
            if (curGen >= targetGen && ready) {
                postJoinFreshNs = System.nanoTime();
                break;
            }
            postJoinStaleObserved = true;
            postJoinStalePolls++;
            Thread.onSpinWait();
        }

        concurrentReader.join(10_000L);
        helper.assertTrue(
                knowledgeService.currentGeneration() >= targetGen && knowledgeService.getMetrics().indexReady(),
                phaseName + ": Async index failed to reach targetGen=" + targetGen);

        long reloadTotalNs = reloadJoinDoneNs - reloadStartNs;
        long tagsBracketNs = (observer.tagsLowestNs > 0 && observer.tagsHighestNs > 0)
                ? (observer.tagsLowestNs - observer.tagsHighestNs)
                : -1L;
        long tagsHighestToCaptureDoneNs = (captureDispatchedNs.get() > 0 && observer.tagsHighestNs > 0)
                ? (captureDispatchedNs.get() - observer.tagsHighestNs)
                : -1L;
        long datapackSyncBracketNs = (observer.datapackSyncLowestNs > 0 && observer.datapackSyncHighestNs > 0)
                ? (observer.datapackSyncLowestNs - observer.datapackSyncHighestNs)
                : -1L;
        long concurrentStaleNs = (readerFreshNs.get() > 0 && captureDispatchedNs.get() > 0)
                ? Math.max(0L, readerFreshNs.get() - captureDispatchedNs.get())
                : -1L;
        long postJoinStaleNs = Math.max(0L, postJoinFreshNs - postJoinStartNs);
        long asyncFinishRelativeToJoinNs = (readerFreshNs.get() > 0)
                ? (readerFreshNs.get() - reloadJoinDoneNs)
                : 0L;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("phase", phaseName);
        out.put("generationBefore", genBefore);
        out.put("capturedGeneration", targetGen);
        out.put("generationAfterSwap", knowledgeService.currentGeneration());
        out.put("captureThreadName", captureThreadName.get());
        out.put("ariaCaptureInvocationCount", captureCallbacks.get());
        out.put("tagsUpdatedServerDataLoadEvents", observer.tagsEventCount.get());
        out.put("datapackSyncGlobalEvents", observer.datapackSyncEventCount.get());
        out.put("reloadResourcesTotalServerBlock", timingWithGc(reloadTotalNs, beforeReload, afterReload));
        out.put("tagsUpdatedEventServerBracket", timingOnlyNullable(tagsBracketNs));
        out.put("tagsHighestToAriaCaptureDispatch", timingOnlyNullable(tagsHighestToCaptureDoneNs));
        out.put("datapackSyncEventServerBracket", timingOnlyNullable(datapackSyncBracketNs));
        out.put("serviceReportedLastBuildDurationMs", knowledgeService.getMetrics().lastBuildDurationMs());
        out.put("dispatchInstantCheck", Map.of(
                "knowledgeGenAtDispatchInstant", genAtDispatchInstant.get(),
                "staleOldShieldReturnedAtDispatchInstant", staleShieldAtDispatchInstant.get()));
        Map<String, Object> concurrentWindow = new LinkedHashMap<>();
        concurrentWindow.put("staleObserved", readerStaleObserved.get());
        concurrentWindow.put("stalePollCount", readerStalePolls.get());
        concurrentWindow.put("totalPollCount", readerTotalPolls.get());
        concurrentWindow.put("observedOldGeneration", readerObservedOldGen.get());
        concurrentWindow.put("oldShieldRecipeReturnedDuringAsyncBuild", readerReturnedOldShieldRecipe.get());
        concurrentWindow.put("finalGenerationObserved", readerFinalGen.get());
        if (concurrentStaleNs >= 0) {
            concurrentWindow.putAll(timingOnly(concurrentStaleNs));
        } else {
            concurrentWindow.put("durationNs", null);
            concurrentWindow.put("durationUs", null);
            concurrentWindow.put("durationMs", null);
        }
        out.put("concurrentReaderStaleWindow", concurrentWindow);

        Map<String, Object> postJoinWindow = new LinkedHashMap<>();
        postJoinWindow.put("firstPollGenerationAfterReloadJoin", postJoinFirstGen);
        postJoinWindow.put("firstPollReturnedOldShieldRecipe", postJoinFirstHadOldRecipe);
        postJoinWindow.put("staleObservedAfterReloadJoin", postJoinStaleObserved);
        postJoinWindow.put("stalePollCountAfterReloadJoin", postJoinStalePolls);
        postJoinWindow.put("totalPollCountAfterReloadJoin", postJoinTotalPolls);
        postJoinWindow.putAll(timingOnly(postJoinStaleNs));
        postJoinWindow.put("asyncSwapFinishedAfterReloadJoin", asyncFinishRelativeToJoinNs > 0L);
        postJoinWindow.put("asyncFinishRelativeToReloadJoinMs", round3(asyncFinishRelativeToJoinNs / 1_000_000.0));
        out.put("postReloadJoinStaleWindow", postJoinWindow);
        return out;
    }

    /**
     * Probe 2(c): Session / world switch, SaveScopedInventoryService cleanup + verified-to-historical downgrade,
     * zero cross-save bleed, and LocalModpackKnowledgeService.invalidate() verification.
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "hbench_3_session_switch")
    public static void hbenchSessionSwitchCleanupAndInvalidate(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        String playerUuid = UUID.randomUUID().toString();
        SessionContext saveA = new SessionContext("hbench-sess-A", "hbench-save-alpha", playerUuid);
        SessionContext saveB = new SessionContext("hbench-sess-B", "hbench-save-beta", playerUuid);

        SaveScopedInventoryService inv = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();

        try {
            // 1) Populate Save A with 4 verified open containers, 60 historical containers,
            //    2 UNKNOWN containers, and 1 unsupported storage record.
            long nowMs = System.currentTimeMillis();
            for (int i = 0; i < 4; i++) {
                ContainerIdentity cid = ContainerIdentity.single(
                        saveA.saveId(), playerUuid, "minecraft:overworld", i * 2, 64, 0, "minecraft:chest", "OpenChest" + i);
                inv.recordContainerObservation(
                        saveA,
                        ObservedContainerRecord.verifiedCurrent(
                                cid,
                                nowMs,
                                List.of(ItemStackData.of("minecraft:diamond", "钻石", 10, 0, 0, List.of(), Map.of()))));
            }
            for (int i = 0; i < 60; i++) {
                ContainerIdentity cid = ContainerIdentity.single(
                        saveA.saveId(), playerUuid, "minecraft:overworld", i * 2, 64, 10, "minecraft:chest", "HistChest" + i);
                inv.recordContainerObservation(
                        saveA,
                        ObservedContainerRecord.historical(
                                cid,
                                nowMs - 5_000L,
                                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 5, 0, 0, List.of(), Map.of()))));
            }
            inv.recordContainerObservation(
                    saveA,
                    ObservedContainerRecord.unknown(
                            ContainerIdentity.single(
                                    saveA.saveId(), playerUuid, "minecraft:overworld", 0, 64, 30, "minecraft:chest", "Loot"),
                            null,
                            "unopened_loot_container_restricted",
                            List.of()));
            inv.markContainerUnloaded(
                    saveA.saveId(),
                    playerUuid,
                    ContainerIdentity.single(
                            saveA.saveId(), playerUuid, "minecraft:overworld", 4096, 64, 4096, "minecraft:chest", "FarChest"));
            inv.recordUnsupportedStorage(
                    saveA.saveId(),
                    playerUuid,
                    ContainerIdentity.single(
                            saveA.saveId(), playerUuid, "minecraft:overworld", -10, 64, -10, "ae2:crafting_terminal", "ME"),
                    "AE2 ME Networks",
                    "digital_network_storage_unsupported");

            TurnGameContextCapture emptyCarriedCtx = new TurnGameContextCapture(
                    null, null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null, nowMs, "minecraft:overworld", List.of());

            // Pre-switch verification on Save A and Save B.
            List<AggregatedItemCount> preADiamonds =
                    inv.countItems(saveA, emptyCarriedCtx, List.of("minecraft:diamond"), Map.of());
            List<AggregatedItemCount> preAIron =
                    inv.countItems(saveA, emptyCarriedCtx, List.of("minecraft:iron_ingot"), Map.of());
            List<AggregatedItemCount> preBDiamonds =
                    inv.countItems(saveB, emptyCarriedCtx, List.of("minecraft:diamond"), Map.of());
            helper.assertTrue(
                    preADiamonds.size() == 1
                            && Integer.valueOf(40).equals(preADiamonds.get(0).verifiedAccessibleStorageCount()),
                    "Save A must have 40 verified diamonds before onSessionEnded");
            helper.assertTrue(
                    preAIron.size() == 1
                            && Integer.valueOf(300).equals(preAIron.get(0).historicalObservedStorageCount()),
                    "Save A must have 300 historical iron ingots before onSessionEnded");
            helper.assertTrue(
                    preBDiamonds.size() == 1
                            && (preBDiamonds.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(preBDiamonds.get(0).verifiedAccessibleStorageCount()))
                            && (preBDiamonds.get(0).historicalObservedStorageCount() == null
                                    || Integer.valueOf(0).equals(preBDiamonds.get(0).historicalObservedStorageCount())),
                    "Save B must see 0 diamonds from Save A");

            // Measure onSessionEnded(saveA) cleanup/downgrade latency.
            long endStartNs = System.nanoTime();
            inv.onSessionEnded(saveA);
            long endNs = System.nanoTime() - endStartNs;

            // Verify verified->historical downgrade in Save A.
            List<AggregatedItemCount> postADiamonds =
                    inv.countItems(saveA, emptyCarriedCtx, List.of("minecraft:diamond"), Map.of());
            helper.assertTrue(
                    postADiamonds.size() == 1
                            && (postADiamonds.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(postADiamonds.get(0).verifiedAccessibleStorageCount()))
                            && Integer.valueOf(40).equals(postADiamonds.get(0).historicalObservedStorageCount()),
                    "onSessionEnded must downgrade VERIFIED_CURRENT diamonds to HISTORICAL_OBSERVATION (40); actual="
                            + postADiamonds);

            // Switch to Save B, populate distinct item, verify zero cross-save bleed in BOTH directions.
            InventoryEvidenceSnapshot saveBEmptySnap = inv.inspectInventory(saveB, emptyCarriedCtx, null, null, 64, 64);
            helper.assertTrue(
                    saveBEmptySnap.containers().isEmpty()
                            && saveBEmptySnap.unsupportedSystems().isEmpty(),
                    "Save B must have 0 containers and 0 unsupported storage systems from Save A");

            inv.recordContainerObservation(
                    saveB,
                    ObservedContainerRecord.verifiedCurrent(
                            ContainerIdentity.single(
                                    saveB.saveId(), playerUuid, "minecraft:overworld", 0, 64, 0, "minecraft:chest", "SaveBChest"),
                            nowMs + 100L,
                            List.of(ItemStackData.of("minecraft:netherite_ingot", "下界合金锭", 7, 0, 0, List.of(), Map.of()))));
            List<AggregatedItemCount> saveBNetherite =
                    inv.countItems(saveB, emptyCarriedCtx, List.of("minecraft:netherite_ingot"), Map.of());
            List<AggregatedItemCount> saveANetherite =
                    inv.countItems(saveA, emptyCarriedCtx, List.of("minecraft:netherite_ingot"), Map.of());
            List<AggregatedItemCount> saveBAfterDiamonds =
                    inv.countItems(saveB, emptyCarriedCtx, List.of("minecraft:diamond"), Map.of());
            helper.assertTrue(
                    Integer.valueOf(7).equals(saveBNetherite.get(0).verifiedAccessibleStorageCount()),
                    "Save B must see its own 7 netherite ingots");
            helper.assertTrue(
                    (saveANetherite.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(saveANetherite.get(0).verifiedAccessibleStorageCount()))
                            && (saveANetherite.get(0).historicalObservedStorageCount() == null
                                    || Integer.valueOf(0).equals(saveANetherite.get(0).historicalObservedStorageCount())),
                    "Save A must not see Save B's netherite ingots");
            helper.assertTrue(
                    (saveBAfterDiamonds.get(0).verifiedAccessibleStorageCount() == null
                                    || Integer.valueOf(0).equals(saveBAfterDiamonds.get(0).verifiedAccessibleStorageCount()))
                            && (saveBAfterDiamonds.get(0).historicalObservedStorageCount() == null
                                    || Integer.valueOf(0).equals(saveBAfterDiamonds.get(0).historicalObservedStorageCount())),
                    "Save B must never see Save A's diamonds");

            // Also run 20 warm onSessionEnded micro-samples (64 containers each: 8 verified + 56 historical).
            List<Double> warmEndMicros = new ArrayList<>();
            for (int iter = 0; iter < 20; iter++) {
                SaveScopedInventoryService tmpInv = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
                SessionContext tmpSess = new SessionContext("warm-sess-" + iter, "warm-save-" + iter, playerUuid);
                for (int c = 0; c < 64; c++) {
                    ContainerIdentity cid = ContainerIdentity.single(
                            tmpSess.saveId(), playerUuid, "minecraft:overworld", c * 2, 64, 0, "minecraft:chest", "C" + c);
                    ObservedContainerRecord rec = (c < 8)
                            ? ObservedContainerRecord.verifiedCurrent(
                                    cid, nowMs, List.of(ItemStackData.of("minecraft:emerald", "绿宝石", 3, 0, 0, List.of(), Map.of())))
                            : ObservedContainerRecord.historical(
                                    cid, nowMs - 1000L, List.of(ItemStackData.of("minecraft:coal", "煤炭", 4, 0, 0, List.of(), Map.of())));
                    tmpInv.recordContainerObservation(tmpSess, rec);
                }
                long sNs = System.nanoTime();
                tmpInv.onSessionEnded(tmpSess);
                long dNs = System.nanoTime() - sNs;
                warmEndMicros.add(round3(dNs / 1_000.0));
            }

            // 2) Verify LocalModpackKnowledgeService.invalidate(...) resets indexReady=false and returns UNKNOWN.
            RuntimeKnowledgeCapture liveCap = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 500L);
            knowledge.updateFromCapture(liveCap);
            helper.assertTrue(knowledge.getMetrics().indexReady(), "Knowledge service must be ready before invalidate");
            ModpackKnowledgePort.RecipeQueryResult shieldBeforeInv =
                    knowledge.findRecipes("minecraft:shield", true, 8);
            helper.assertTrue(
                    shieldBeforeInv.freshness().status() == EvidenceStatus.VERIFIED_CURRENT
                            && !shieldBeforeInv.recipes().isEmpty(),
                    "Pre-invalidate shield query must be VERIFIED_CURRENT with recipes");

            long invStartNs = System.nanoTime();
            knowledge.invalidate("hbench_world_switch");
            long invNs = System.nanoTime() - invStartNs;

            ModpackKnowledgePort.KnowledgeMetrics afterInvMetrics = knowledge.getMetrics();
            ModpackKnowledgePort.RecipeQueryResult shieldAfterInv =
                    knowledge.findRecipes("minecraft:shield", true, 8);
            ModpackKnowledgePort.ItemLookupResult itemAfterInv =
                    knowledge.inspectItem("create:brass_hand", 8);
            ModpackKnowledgePort.UsageQueryResult usageAfterInv =
                    knowledge.findItemUses("minecraft:iron_ingot", true, 8);
            List<String> tagAfterInv = knowledge.resolveTagMembers("minecraft:planks", 64);

            helper.assertTrue(!afterInvMetrics.indexReady(), "indexReady must be false immediately after invalidate");
            helper.assertTrue(
                    "hbench_world_switch".equals(afterInvMetrics.invalidationReason()),
                    "invalidationReason must match");
            helper.assertTrue(
                    shieldAfterInv.freshness().status() == EvidenceStatus.UNKNOWN
                            && shieldAfterInv.recipes().isEmpty(),
                    "Post-invalidate findRecipes must return UNKNOWN and zero stale recipes");
            helper.assertTrue(
                    itemAfterInv.freshness().status() == EvidenceStatus.UNKNOWN
                            && itemAfterInv.items().isEmpty(),
                    "Post-invalidate inspectItem must return UNKNOWN and zero stale items");
            helper.assertTrue(
                    usageAfterInv.freshness().status() == EvidenceStatus.UNKNOWN
                            && usageAfterInv.usages().isEmpty(),
                    "Post-invalidate findItemUses must return UNKNOWN and zero stale usages");
            helper.assertTrue(tagAfterInv.isEmpty(), "Post-invalidate resolveTagMembers must return empty list");

            // Stale-generation guard + clean recovery with gen 501.
            RuntimeKnowledgeCapture staleGenCap = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 499L);
            knowledge.updateFromCapture(staleGenCap);
            helper.assertTrue(
                    !knowledge.getMetrics().indexReady(),
                    "Stale generation 499 < 500 must be ignored after invalidate");

            RuntimeKnowledgeCapture nextGenCap = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 501L);
            ModpackKnowledgePort.KnowledgeMetrics recovered =
                    knowledge.updateFromCaptureAsync(nextGenCap).get(15, TimeUnit.SECONDS);
            helper.assertTrue(
                    recovered.indexReady() && recovered.generation() == 501L,
                    "Knowledge service must recover cleanly on generation 501");
            helper.assertTrue(
                    !knowledge.findRecipes("minecraft:shield", true, 8).recipes().isEmpty(),
                    "Shield recipe must be queryable again after recovery");

            Map<String, Object> section = new LinkedHashMap<>();
            section.put("inventorySessionCleanup", Map.of(
                    "saveAContainerCount", 66,
                    "verifiedOpenBefore", 4,
                    "historicalBefore", 60,
                    "unknownBefore", 2,
                    "onSessionEndedPrimary", timingOnly(endNs),
                    "verifiedDowngradedToHistorical", true,
                    "zeroCrossSaveBleedVerified", true,
                    "warmOnSessionEndedMicros64ContainersN20", warmEndMicros));
            section.put("knowledgeServiceInvalidation", Map.of(
                    "invalidateCall", timingOnly(invNs),
                    "indexReadyAfterInvalidate", afterInvMetrics.indexReady(),
                    "invalidationReason", afterInvMetrics.invalidationReason(),
                    "findRecipesStatusAfterInvalidate", shieldAfterInv.freshness().status().name(),
                    "findRecipesCountAfterInvalidate", shieldAfterInv.recipes().size(),
                    "inspectItemStatusAfterInvalidate", itemAfterInv.freshness().status().name(),
                    "findItemUsesStatusAfterInvalidate", usageAfterInv.freshness().status().name(),
                    "resolveTagMembersCountAfterInvalidate", tagAfterInv.size(),
                    "staleGenerationRejectedAfterInvalidate", true,
                    "recoveredCleanlyOnNextGeneration", true));
            writeProbeSection("sessionSwitchCleanupAndInvalidate", section);

            LOGGER.info(
                    "[HBENCH_PROBE_C] OK: onSessionEndedUs={}, invalidateUs={}, zeroBleed=true, unknownAfterInvalidate=true",
                    round3(endNs / 1_000.0), round3(invNs / 1_000.0));
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("hbenchSessionSwitchCleanupAndInvalidate failed: " + ex.getMessage());
        } finally {
            knowledge.shutdown();
        }
    }

    /**
     * Probe 2(d): Wire live AriaBridgeService + loopback 127.0.0.1 counting HttpServer during real
     * PlayerContainerEvent.Open/Close, BlockEvent.BreakEvent, datapack reload, local controls, and
     * 25 real server ticks -> assert 0 outbound HTTP requests (followed by 1 explicit player turn
     * positive control asserting hits increment 0 -> 1 to prove endpoint wiring was live).
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "hbench_4_zero_calls")
    public static void hbenchZeroModelCallsOnOrdinaryGameEvents(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        AriaBridgeService liveBridge = McRegistrationHooks.getOrCreateBridgeService();
        CloudConnectionTestResult.CloudConfigPort cloudPort = McRegistrationHooks.getCloudConfigPort();
        SaveScopedInventoryService liveInv = McRegistrationHooks.getOrCreateInventoryService();
        LocalModpackKnowledgeService liveKnowledge = McRegistrationHooks.getOrCreateKnowledgeService();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();

        UUID playerUuid = UUID.randomUUID();
        String saveId = "hbench-zero-call-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("sess-zero-" + playerUuid, saveId, playerUuid.toString());
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaHBenchZeroCall"));
        BlockPos absChest = helper.absolutePos(new BlockPos(3, 2, 2));

        AtomicInteger httpHits = new AtomicInteger(0);
        List<String> observedPaths = new CopyOnWriteArrayList<>();
        HttpServer countingHttp;
        try {
            countingHttp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            countingHttp.setExecutor(Executors.newCachedThreadPool());
            countingHttp.createContext("/", exchange -> {
                httpHits.incrementAndGet();
                observedPaths.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().toString());
                exchange.getRequestBody().readAllBytes();
                String resp = """
                        {
                          "id": "chatcmpl-hbench-posctrl",
                          "choices": [{
                            "index": 0,
                            "message": {
                              "role": "assistant",
                              "content": "{\\"dialogue\\":\\"本地回环连通性正向校验通过。\\",\\"overhead_bubble\\":\\"连通校验通过\\"}"
                            }
                          }],
                          "usage": { "prompt_tokens": 64, "completion_tokens": 12, "total_tokens": 76 }
                        }
                        """;
                byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            });
            countingHttp.start();
        } catch (IOException ex) {
            helper.fail("Failed to start loopback counting HttpServer: " + ex.getMessage());
            return;
        }

        int port = countingHttp.getAddress().getPort();
        String loopbackEndpoint = "http://127.0.0.1:" + port + "/v1";

        // Arm the REAL production McRegistrationHooks bridge + CloudConfigManager with loopback endpoint & key.
        cloudPort.saveConfiguration(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, loopbackEndpoint, "hbench-mock", 5_000, 256),
                "loopback-test-token-not-a-secret",
                false);
        liveBridge.onSessionStarted(session);

        final int tickStart = server.getTickCount();
        final boolean[] containerRecorded = {false};
        final boolean[] containerInvalidated = {false};
        final long[] reloadGenDelta = {0L};

        try {
            // 1) Real PlayerContainerEvent.Open + Close on a real chest block.
            level.setBlock(absChest.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(absChest, Blocks.CHEST.defaultBlockState(), 2);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(absChest);
            helper.assertTrue(chestBe != null, "Expected ChestBlockEntity at " + absChest);
            chestBe.setItem(0, new ItemStack(Items.IRON_INGOT, 16));
            player.moveTo(absChest.getX() + 0.5, absChest.getY() + 1.0, absChest.getZ() + 0.5);

            BlockState chestState = level.getBlockState(absChest);
            MenuProvider menuProvider = chestState.getMenuProvider(level, absChest);
            helper.assertTrue(menuProvider != null, "Expected MenuProvider for test chest");
            AbstractContainerMenu chestMenu = menuProvider.createMenu(11, player.getInventory(), player);
            helper.assertTrue(chestMenu != null, "Expected non-null chest AbstractContainerMenu");

            player.containerMenu = chestMenu;
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, chestMenu));
            NeoForge.EVENT_BUS.post(new PlayerContainerEvent.Close(player, chestMenu));
            player.containerMenu = player.inventoryMenu;

            TurnGameContextCapture ctxAfterClose = SnapshotCapture.captureTurnContextOnServerThread(player, session);
            List<AggregatedItemCount> ironSeen =
                    liveInv.countItems(session, ctxAfterClose, List.of("minecraft:iron_ingot"), Map.of());
            containerRecorded[0] = ironSeen.size() == 1
                    && Integer.valueOf(16).equals(ironSeen.get(0).historicalObservedStorageCount());
            helper.assertTrue(containerRecorded[0], "Real PlayerContainerEvent.Open/Close must record 16 iron ingots");

            // 2) Real BlockEvent.BreakEvent on that chest.
            NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, absChest, chestState, player));
            level.removeBlock(absChest, false);
            List<AggregatedItemCount> ironAfterBreak =
                    liveInv.countItems(session, ctxAfterClose, List.of("minecraft:iron_ingot"), Map.of());
            containerInvalidated[0] = ironAfterBreak.size() == 1
                    && (ironAfterBreak.get(0).historicalObservedStorageCount() == null
                            || Integer.valueOf(0).equals(ironAfterBreak.get(0).historicalObservedStorageCount()));
            helper.assertTrue(containerInvalidated[0], "Real BlockEvent.BreakEvent must invalidate destroyed chest");

            // 3) Local controls (FOLLOW / STAY) must trigger 0 HTTP requests.
            liveBridge.issueLocalControl(AllowedActionType.FOLLOW);
            liveBridge.issueLocalControl(AllowedActionType.STAY);

            // 4) Real datapack reload (TagsUpdatedEvent + OnDatapackSyncEvent) -> 0 HTTP requests.
            long genBeforeReload = liveKnowledge.currentGeneration();
            List<String> selected = new ArrayList<>(server.getPackRepository().getSelectedIds());
            CompletableFuture<Void> reloadFuture = server.reloadResources(selected);
            server.managedBlock(reloadFuture::isDone);
            reloadFuture.join();
            long genAfterReload = awaitGenerationAtLeast(
                    liveKnowledge,
                    Math.max(genBeforeReload + 1L, eventCapture != null ? eventCapture.getKnowledgeGeneration() : genBeforeReload + 1L),
                    8_000L);
            reloadGenDelta[0] = genAfterReload - genBeforeReload;
            helper.assertTrue(reloadGenDelta[0] > 0L, "Real datapack reload must advance knowledge generation");

            // 5) Allow 25 real Minecraft server ticks (> EVENT_FLUSH_INTERVAL_TICKS=20) to execute.
            helper.runAfterDelay(25, () -> {
                try {
                    int ticksElapsed = server.getTickCount() - tickStart;
                    int hitsAfterOrdinaryEvents = httpHits.get();
                    List<String> pathsDuringEvents = new ArrayList<>(observedPaths);

                    helper.assertTrue(
                            ticksElapsed >= 25,
                            "Expected >= 25 real server ticks elapsed, got " + ticksElapsed);
                    helper.assertTrue(
                            hitsAfterOrdinaryEvents == 0,
                            "Ordinary game events (container open/close, block break, datapack reload, local controls, "
                                    + ticksElapsed + " server ticks) MUST trigger 0 HTTP model calls, got "
                                    + hitsAfterOrdinaryEvents + " paths=" + pathsDuringEvents);

                    // 6) Positive control: 1 explicit player turn proves the counting HttpServer + live bridge
                    //    WAS genuinely armed and reachable during all ordinary events above.
                    CountDownLatch posLatch = new CountDownLatch(1);
                    AtomicReference<AriaProtocolModels.CompanionReplyResponse> posReply = new AtomicReference<>();
                    AtomicReference<String> posError = new AtomicReference<>("");
                    liveBridge.setUiCallback(new DialogueUiCallback() {
                        @Override
                        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                            posReply.set(reply);
                            posLatch.countDown();
                        }

                        @Override
                        public void onError(String requestId, String errorCode, String userMessage) {
                            posError.set(errorCode + ":" + userMessage);
                            posLatch.countDown();
                        }

                        @Override
                        public void onPendingChanged(boolean pending, String activeRequestId) {}

                        @Override
                        public void onConnectionStateChanged(ConnectionState state, String detail) {}

                        @Override
                        public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

                        @Override
                        public void onSessionChanged(SessionContext newSession) {}
                    });

                    liveBridge.sendMessage("怎么做铁镐？", false);
                    long waitDeadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    server.managedBlock(() -> posLatch.getCount() == 0 || System.nanoTime() >= waitDeadlineNs);
                    int hitsAfterExplicitTurn = httpHits.get();
                    helper.assertTrue(
                            posReply.get() != null && hitsAfterExplicitTurn == 1,
                            "Positive control explicit player turn must produce exactly 1 HTTP hit; hits="
                                    + hitsAfterExplicitTurn + ", err=" + posError.get());

                    Map<String, Object> section = new LinkedHashMap<>();
                    section.put("runtimeMode", liveBridge.getRuntimeMode().name());
                    section.put("loopbackEndpointArmed", loopbackEndpoint);
                    section.put("eventsExercised", List.of(
                            "PlayerContainerEvent.Open",
                            "PlayerContainerEvent.Close",
                            "BlockEvent.BreakEvent",
                            "issueLocalControl(FOLLOW,STAY)",
                            "server.reloadResources (TagsUpdatedEvent + OnDatapackSyncEvent)",
                            "ServerTickEvent (" + ticksElapsed + " real server ticks)"));
                    section.put("realContainerEventVerified", containerRecorded[0]);
                    section.put("realBlockBreakInvalidationVerified", containerInvalidated[0]);
                    section.put("realReloadGenerationDelta", reloadGenDelta[0]);
                    section.put("serverTicksElapsed", ticksElapsed);
                    section.put("httpHitsDuringOrdinaryEvents", hitsAfterOrdinaryEvents);
                    section.put("httpHitsAfterPositiveControlExplicitTurn", hitsAfterExplicitTurn);
                    section.put("positiveControlPaths", new ArrayList<>(observedPaths));
                    writeProbeSection("zeroModelCallsOnOrdinaryGameEvents", section);

                    LOGGER.info(
                            "[HBENCH_PROBE_D] OK: ordinaryEventsHttpHits={} (ticks={}, reloadGenDelta={}), positiveControlExplicitTurnHits={}",
                            hitsAfterOrdinaryEvents, ticksElapsed, reloadGenDelta[0], hitsAfterExplicitTurn);
                    helper.succeed();
                } catch (Throwable ex) {
                    helper.fail("hbenchZeroModelCallsOnOrdinaryGameEvents delayed assertion failed: " + ex.getMessage());
                } finally {
                    cleanupZeroCallTest(liveBridge, cloudPort, liveInv, session, player, level, absChest, countingHttp);
                }
            });
        } catch (Throwable ex) {
            cleanupZeroCallTest(liveBridge, cloudPort, liveInv, session, player, level, absChest, countingHttp);
            helper.fail("hbenchZeroModelCallsOnOrdinaryGameEvents failed: " + ex.getMessage());
        }
    }

    private static void cleanupZeroCallTest(
            AriaBridgeService liveBridge,
            CloudConnectionTestResult.CloudConfigPort cloudPort,
            SaveScopedInventoryService liveInv,
            SessionContext session,
            ServerPlayer player,
            ServerLevel level,
            BlockPos absChest,
            HttpServer countingHttp) {
        try {
            player.containerMenu = player.inventoryMenu;
            player.getInventory().clearContent();
        } catch (Throwable ignored) {
        }
        try {
            liveBridge.setUiCallback(null);
            liveBridge.onSessionEnded();
        } catch (Throwable ignored) {
        }
        try {
            cloudPort.clearConfiguration();
        } catch (Throwable ignored) {
        }
        try {
            liveInv.onSessionEnded(session);
        } catch (Throwable ignored) {
        }
        try {
            level.removeBlock(absChest, false);
        } catch (Throwable ignored) {
        }
        try {
            countingHttp.stop(0);
        } catch (Throwable ignored) {
        }
    }

    public static final class ReloadEventObserver {
        private final AtomicBoolean armed = new AtomicBoolean(false);
        final AtomicInteger tagsEventCount = new AtomicInteger(0);
        final AtomicInteger datapackSyncEventCount = new AtomicInteger(0);
        volatile long tagsHighestNs = 0L;
        volatile long tagsLowestNs = 0L;
        volatile long datapackSyncHighestNs = 0L;
        volatile long datapackSyncLowestNs = 0L;

        void reset() {
            armed.set(false);
            tagsEventCount.set(0);
            datapackSyncEventCount.set(0);
            tagsHighestNs = 0L;
            tagsLowestNs = 0L;
            datapackSyncHighestNs = 0L;
            datapackSyncLowestNs = 0L;
        }

        void arm() {
            armed.set(true);
        }

        void disarm() {
            armed.set(false);
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onTagsHighest(TagsUpdatedEvent event) {
            if (!armed.get() || event.getUpdateCause() != TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                return;
            }
            if (tagsHighestNs == 0L) {
                tagsHighestNs = System.nanoTime();
            }
            tagsEventCount.incrementAndGet();
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onTagsLowest(TagsUpdatedEvent event) {
            if (!armed.get() || event.getUpdateCause() != TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                return;
            }
            tagsLowestNs = System.nanoTime();
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onDatapackSyncHighest(OnDatapackSyncEvent event) {
            if (!armed.get() || event.getPlayer() != null) {
                return;
            }
            if (datapackSyncHighestNs == 0L) {
                datapackSyncHighestNs = System.nanoTime();
            }
            datapackSyncEventCount.incrementAndGet();
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onDatapackSyncLowest(OnDatapackSyncEvent event) {
            if (!armed.get() || event.getPlayer() != null) {
                return;
            }
            datapackSyncLowestNs = System.nanoTime();
        }
    }

    private record GcMemSnap(long gcCount, long gcTimeMs, long heapUsedBytes) {
        static GcMemSnap take() {
            long count = 0L;
            long timeMs = 0L;
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                long c = bean.getCollectionCount();
                if (c > 0) {
                    count += c;
                }
                long t = bean.getCollectionTime();
                if (t > 0) {
                    timeMs += t;
                }
            }
            Runtime rt = Runtime.getRuntime();
            long used = rt.totalMemory() - rt.freeMemory();
            return new GcMemSnap(count, timeMs, used);
        }
    }

    private static Map<String, Object> timingOnly(long durationNs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("durationNs", durationNs);
        m.put("durationUs", round3(durationNs / 1_000.0));
        m.put("durationMs", round3(durationNs / 1_000_000.0));
        return m;
    }

    private static Map<String, Object> timingOnlyNullable(long durationNs) {
        if (durationNs < 0L) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("durationNs", null);
            m.put("durationUs", null);
            m.put("durationMs", null);
            return m;
        }
        return timingOnly(durationNs);
    }

    private static Map<String, Object> timingWithGc(long durationNs, GcMemSnap before, GcMemSnap after) {
        Map<String, Object> m = timingOnly(durationNs);
        m.put("gcCountDelta", Math.max(0L, after.gcCount() - before.gcCount()));
        m.put("gcTimeMsDelta", Math.max(0L, after.gcTimeMs() - before.gcTimeMs()));
        m.put("heapUsedBeforeBytes", before.heapUsedBytes());
        m.put("heapUsedAfterBytes", after.heapUsedBytes());
        m.put("heapDeltaBytes", after.heapUsedBytes() - before.heapUsedBytes());
        return m;
    }

    private static Optional<RecipeRecord> findExactRecipe(
            LocalModpackKnowledgeService service, String recipeId) {
        ModpackKnowledgePort.RecipeQueryResult res = service.findRecipes(recipeId, true, 16);
        return res.recipes().stream()
                .filter(r -> recipeId.equals(r.recipeId()))
                .findFirst();
    }

    private static boolean hasRecipeForOutput(
            LocalModpackKnowledgeService service, String outputItemId, String expectedRecipeId) {
        ModpackKnowledgePort.RecipeQueryResult res = service.findRecipes(outputItemId, true, 32);
        return res.recipes().stream().anyMatch(r -> expectedRecipeId.equals(r.recipeId()));
    }

    private static boolean recipeConsumesItem(RecipeRecord recipe, String itemId) {
        return recipe.inputs().stream()
                .flatMap(in -> in.alternatives().stream())
                .anyMatch(alt -> itemId.equals(alt.itemId()));
    }

    private static long awaitGenerationAtLeast(
            LocalModpackKnowledgeService service, long targetGen, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long cur = service.currentGeneration();
            if (cur >= targetGen && service.getMetrics().indexReady()) {
                return cur;
            }
            Thread.sleep(10L);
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
                }
            });
        }
    }

    private static double round3(double v) {
        return Math.round(v * 1_000.0) / 1_000.0;
    }

    private static Map<String, Object> buildEnvironmentMetadata() {
        RuntimeMXBean rtBean = ManagementFactory.getRuntimeMXBean();
        Runtime rt = Runtime.getRuntime();
        List<String> gcNames = ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(GarbageCollectorMXBean::getName)
                .toList();

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("schemaVersion", "h-benchmark-gametest-probe-v1");
        meta.put("commitSha", Optional.ofNullable(System.getenv("ARIA_HBENCH_COMMIT_SHA"))
                .filter(s -> !s.isBlank())
                .orElse("30363f3fce92d64a106391eed2f660282293e095"));
        meta.put("runLabel", Optional.ofNullable(System.getenv("ARIA_HBENCH_RUN_LABEL"))
                .filter(s -> !s.isBlank())
                .orElse("probe_unlabeled"));
        meta.put("timestampUtc", Instant.now().toString());
        meta.put("minecraftVersion", System.getProperty("aria.gametest.minecraftVersion", "1.21.1"));
        meta.put("neoforgeVersion", System.getProperty("aria.gametest.neoforgeVersion", "unknown"));
        meta.put("loadedModCount", ModList.get().getMods().size());
        meta.put("javaVersion", System.getProperty("java.version", "unknown"));
        meta.put("javaVendor", System.getProperty("java.vendor", "unknown"));
        meta.put("javaVmName", System.getProperty("java.vm.name", "unknown"));
        meta.put("javaVmVersion", System.getProperty("java.vm.version", "unknown"));
        meta.put("javacVersion", System.getProperty("aria.gametest.javacVersion", ""));
        meta.put("jvmInputArguments", rtBean.getInputArguments());
        meta.put("osName", System.getProperty("os.name", "unknown"));
        meta.put("osVersion", System.getProperty("os.version", "unknown"));
        meta.put("osArch", System.getProperty("os.arch", "unknown"));
        meta.put("availableProcessors", rt.availableProcessors());
        meta.put("heapMaxBytes", rt.maxMemory());
        meta.put("heapTotalBytes", rt.totalMemory());
        meta.put("gcCollectorNames", gcNames);
        return meta;
    }

    private static synchronized void writeProbeSection(String key, Map<String, Object> section) {
        try {
            String envOut = System.getenv("ARIA_HBENCH_PROBE_OUT");
            Path outPath = (envOut != null && !envOut.isBlank())
                    ? Path.of(envOut.trim())
                    : Path.of("/home/wangziyi_google_com/H-Benchmark/scratch/game/probe_latest.json");
            Files.createDirectories(outPath.getParent());
            if (!IN_MEMORY_REPORT_ROOT.containsKey("metadata")) {
                IN_MEMORY_REPORT_ROOT.put("metadata", buildEnvironmentMetadata());
            }
            IN_MEMORY_REPORT_ROOT.put(key, section);
            Files.writeString(
                    outPath,
                    PRETTY_GSON.toJson(IN_MEMORY_REPORT_ROOT) + "\n",
                    StandardCharsets.UTF_8);
        } catch (Throwable ex) {
            LOGGER.error("Failed writing H-Benchmark probe output section {}: {}", key, ex.getMessage(), ex);
            throw new IllegalStateException("Failed writing probe output JSON: " + ex.getMessage(), ex);
        }
    }
}
