package com.aria.companion.gametest;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.ExplorationObservationRecorder;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.sun.management.ThreadMXBean;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wave-2 H-Benchmark live 22-mod NeoForge 1.21.1 GameTestServer performance &amp; correctness probe.
 *
 * <p>Measures server-thread registry/recipe capture (cold cache-miss, real {@code /reload} cache-miss,
 * warm repeat, sub-phase breakdown), per-turn server-thread context capture, steady per-tick &amp; event
 * hook costs (with byte-exact thread allocation deltas), off-thread per-question evidence resolution,
 * off-thread planning &amp; all 8 local planning tools (measure-only, zero external calls), index build
 * &amp; GC-settled retained heap, real {@code /reload} stale-answer window, and zero passive model calls.
 *
 * <p>Exports structured JSON to {@code System.getenv("ARIA_HBENCH_PROBE_OUT")} (defaulting to a file in
 * {@code java.io.tmpdir} when unset so ordinary {@code ./gradlew runGameTestServer} never writes inside
 * the repository).
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HBenchmarkMainPerfGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.hbench_main");
    private static final String SCHEMA_VERSION = "h-benchmark-main-gametest-probe-v1";
    private static final String DUMMY_LOOPBACK_API_KEY = "hbench-main-loopback-dummy-key";
    private static final int LOW_SAMPLE_P95_THRESHOLD = 10;

    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .serializeNulls()
            .create();

    private static final List<GarbageCollectorMXBean> GC_BEANS =
            ManagementFactory.getGarbageCollectorMXBeans();

    private static final ThreadMXBean ALLOC_THREAD_MX = resolveAllocThreadMxBean();
    private static final Map<String, Object> REPORT_ROOT = new LinkedHashMap<>();
    private static volatile long RETAINED_HEAP_SINK = 0L;

    private HBenchmarkMainPerfGameTests() {}

    // =========================================================================
    // Batch 1: Server-Thread Registry/Recipe Capture, Index Build, Retained Heap
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = 800, batch = "hbench_main_1_capture")
    public static void hbenchMain01ServerCaptureAndIndexBuild(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(server.isSameThread(), "Batch 1 must run on Minecraft server thread");

        final Map<String, Object> section = new LinkedHashMap<>();
        final AtomicBoolean syncPartDone = new AtomicBoolean(false);
        final AtomicReference<RuntimeKnowledgeCapture> syncRefCapture = new AtomicReference<>();
        final AtomicReference<RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession> activeIncSession =
                new AtomicReference<>();
        final AtomicInteger incRunIdx = new AtomicInteger(0);
        final int totalIncRuns = 3;
        final List<SampleMeasurement> allIncSliceSamples = new ArrayList<>();
        final List<Map<String, Object>> incRunSummaries = new ArrayList<>();
        final List<Map<String, Object>> incCacheClearAudits = new ArrayList<>();
        final Map<String, Double> perPhaseMaxMs = new LinkedHashMap<>();
        final AtomicInteger currentRunSlices = new AtomicInteger(0);
        final AtomicInteger currentRunWorkUnits = new AtomicInteger(0);
        final AtomicInteger currentRunRecipes = new AtomicInteger(0);
        final AtomicBoolean allIncIdentical = new AtomicBoolean(true);

        helper.onEachTick(() -> {
            if (eventCapture != null && eventCapture.getLatestKnowledgeCapture().isEmpty()) {
                return;
            }
            try {
                if (!syncPartDone.get()) {
                    runBatch1SyncCaptureAndIndexBenchmarks(helper, server, eventCapture, section, syncRefCapture);
                    syncPartDone.set(true);
                    return;
                }

                // 6. Real tick-spread IncrementalCaptureSession cold benchmark (3 full cold cycles, 1 slice/tick)
                RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession session = activeIncSession.get();
                if (session == null) {
                    int run = incRunIdx.get();
                    if (run >= totalIncRuns) {
                        Map<String, Object> incSection = new LinkedHashMap<>();
                        incSection.put("runs", totalIncRuns);
                        incSection.put("budgetNanos", RuntimeRegistryAndRecipeCapture.DEFAULT_TICK_SLICE_BUDGET_NANOS);
                        incSection.put("maxWorkUnitsPerSlice",
                                RuntimeRegistryAndRecipeCapture.DEFAULT_MAX_WORK_UNITS_PER_SLICE);
                        incSection.put("cacheClearAudits", incCacheClearAudits);
                        incSection.put("perSliceSummary",
                                summarizeSamples("server_capture.incremental_cold_slice", 0, allIncSliceSamples));
                        incSection.put("perPhaseMaxMs", perPhaseMaxMs);
                        incSection.put("runSummaries", incRunSummaries);
                        incSection.put("outputIdenticalToSyncCapture", allIncIdentical.get());
                        // Verify 100% provenance parity against upstream ResourceManager.listResourceStacks fallback
                        java.lang.reflect.Method fastProvM = RuntimeRegistryAndRecipeCapture.class.getDeclaredMethod(
                                "inspectRecipeProvenance", net.minecraft.server.packs.resources.ResourceManager.class);
                        fastProvM.setAccessible(true);
                        java.lang.reflect.Method fallbackProvM = RuntimeRegistryAndRecipeCapture.class.getDeclaredMethod(
                                "inspectRecipeProvenanceFallbackForTesting",
                                net.minecraft.server.packs.resources.ResourceManager.class);
                        fallbackProvM.setAccessible(true);
                        Object fastProv = fastProvM.invoke(null, server.getResourceManager());
                        Object fallbackProv = fallbackProvM.invoke(null, server.getResourceManager());
                        boolean provIdentical = fastProv != null && fastProv.equals(fallbackProv);
                        helper.assertTrue(
                                provIdentical,
                                "MultiPack incremental/cached provenance MUST equal ResourceManager.listResourceStacks");
                        incSection.put("provenanceIdenticalToFallback", provIdentical);
                        section.put("incrementalTickSpreadColdCapture", incSection);

                        writeProbeSection("serverCaptureAndIndexBuild", section);
                        @SuppressWarnings("unchecked")
                        Map<String, Object> sliceSummary = (Map<String, Object>) incSection.get("perSliceSummary");
                        LOGGER.info(
                                "[HBENCH_MAIN_01] OK: coldN={}, warmN={}, incSlicesN={}, incSliceP95={}ms, incSliceMax={}ms, items={}, recipes={}, retainedMedianMiB={}",
                                ((Map<?, ?>) section.get("serverThreadCaptureColdCacheCleared")).get("sampleCount"),
                                ((Map<?, ?>) section.get("serverThreadCaptureWarmSameRecipeManager")).get("sampleCount"),
                                sliceSummary.get("sampleCount"),
                                sliceSummary.get("p95Ms"),
                                sliceSummary.get("maxMs"),
                                syncRefCapture.get().registeredItems().size(),
                                syncRefCapture.get().loadedRecipes().size(),
                                ((Map<?, ?>) section.get("retainedHeap22Mod")).get("medianRetainedHeapMiB"));
                        helper.succeed();
                        return;
                    }
                    Map<String, Object> clearAudit = clearAllCachesIncludingItemMetaForColdMeasurement();
                    incCacheClearAudits.add(clearAudit);
                    currentRunSlices.set(0);
                    currentRunWorkUnits.set(0);
                    currentRunRecipes.set(0);
                    session = RuntimeRegistryAndRecipeCapture.startIncrementalCapture(server, 1500L + run);
                    activeIncSession.set(session);
                }

                final RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession stepSession = session;
                SampleMeasurement sliceM = measureOnce(() -> stepSession.step(
                        RuntimeRegistryAndRecipeCapture.DEFAULT_TICK_SLICE_BUDGET_NANOS,
                        RuntimeRegistryAndRecipeCapture.DEFAULT_MAX_WORK_UNITS_PER_SLICE));
                RuntimeRegistryAndRecipeCapture.SliceResult sr =
                        (RuntimeRegistryAndRecipeCapture.SliceResult) sliceM.result;
                allIncSliceSamples.add(sliceM);
                currentRunSlices.incrementAndGet();
                currentRunWorkUnits.addAndGet(sr.workUnitsProcessed());
                currentRunRecipes.addAndGet(sr.recipesProcessed());
                double sliceMs = round4(sliceM.durationNs / 1_000_000.0);
                perPhaseMaxMs.merge(sr.phase(), sliceMs, Math::max);

                if (sr.done()) {
                    RuntimeKnowledgeCapture incCap = sr.capture();
                    RuntimeKnowledgeCapture syncCap = syncRefCapture.get();
                    helper.assertTrue(incCap != null && incCap.complete(),
                            "Incremental cold capture must complete cleanly");
                    boolean identical = syncCap != null
                            && incCap.complete() == syncCap.complete()
                            && incCap.registeredItems().equals(syncCap.registeredItems())
                            && incCap.tagToItemIds().equals(syncCap.tagToItemIds())
                            && incCap.loadedRecipes().equals(syncCap.loadedRecipes())
                            && incCap.unsupportedCategories().equals(syncCap.unsupportedCategories())
                            && incCap.unknownReasons().equals(syncCap.unknownReasons())
                            && incCap.installedMods().equals(syncCap.installedMods());
                    helper.assertTrue(identical,
                            "Incremental tick-spread capture output MUST be 100% identical to synchronous capture");
                    if (!identical) {
                        allIncIdentical.set(false);
                    }
                    Map<String, Object> runRow = new LinkedHashMap<>();
                    runRow.put("runIndex", incRunIdx.get());
                    runRow.put("sliceCount", currentRunSlices.get());
                    runRow.put("totalWorkUnits", currentRunWorkUnits.get());
                    runRow.put("totalRecipesProcessed", currentRunRecipes.get());
                    runRow.put("outputIdentical", identical);
                    incRunSummaries.add(runRow);
                    activeIncSession.set(null);
                    incRunIdx.incrementAndGet();
                }
            } catch (Exception ex) {
                helper.fail("hbenchMain01ServerCaptureAndIndexBuild failed: " + ex);
            }
        });
    }

    private static void runBatch1SyncCaptureAndIndexBenchmarks(
            GameTestHelper helper,
            MinecraftServer server,
            GameEventCapture eventCapture,
            Map<String, Object> section,
            AtomicReference<RuntimeKnowledgeCapture> syncRefCaptureOut) throws Exception {
        section.put("serverThreadName", Thread.currentThread().getName());
        section.put("serverTickAtStart", server.getTickCount());

        // 0. Boot-time ServerStartedEvent capture info
        Map<String, Object> bootInfo = new LinkedHashMap<>();
        bootInfo.put("eventCaptureKnowledgeGenAtStart",
                eventCapture == null ? -1L : eventCapture.getKnowledgeGeneration());
        Optional<RuntimeKnowledgeCapture> bootCapOpt =
                eventCapture == null ? Optional.empty() : eventCapture.getLatestKnowledgeCapture();
        bootInfo.put("bootCapturePresent", bootCapOpt.isPresent());
        bootCapOpt.ifPresent(cap -> {
            bootInfo.put("bootCaptureGeneration", cap.generation());
            bootInfo.put("bootCaptureComplete", cap.complete());
            bootInfo.put("bootItems", cap.registeredItems().size());
            bootInfo.put("bootTags", cap.tagToItemIds().size());
            bootInfo.put("bootRecipes", cap.loadedRecipes().size());
            bootInfo.put("bootInstalledMods", cap.installedMods().size());
        });
        section.put("bootServerStartedCapture", bootInfo);
            // 1. Cold cache-cleared server-thread capture (N=5, raw-only p95=null) simulating world-load / cache-miss
            List<SampleMeasurement> coldCaptureSamples = new ArrayList<>();
            List<Map<String, Object>> cacheClearAudit = new ArrayList<>();
            RuntimeKnowledgeCapture lastVerifiedCapture = null;

            for (int i = 0; i < 5; i++) {
                Map<String, Object> clearInfo = clearRecipeCachesForColdMeasurement();
                cacheClearAudit.add(clearInfo);

                final int iter = i;
                final long gen = 1000L + iter;
                SampleMeasurement m = measureOnce(() -> {
                    RuntimeKnowledgeCapture cap =
                            RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, gen);
                    helper.assertTrue(cap.complete(), "Cold capture must complete on iter " + iter);
                    helper.assertTrue(cap.generation() == gen, "Cold capture generation mismatch");
                    helper.assertTrue(cap.registeredItems().size() >= 2500,
                            "Expected >= 2500 items, got " + cap.registeredItems().size());
                    helper.assertTrue(cap.tagToItemIds().size() >= 700,
                            "Expected >= 700 tags, got " + cap.tagToItemIds().size());
                    helper.assertTrue(cap.loadedRecipes().size() >= 4500,
                            "Expected >= 4500 recipes, got " + cap.loadedRecipes().size());
                    return cap;
                });
                lastVerifiedCapture = (RuntimeKnowledgeCapture) m.result;
                coldCaptureSamples.add(m);
            }
            section.put("recipeCacheClearAudit", cacheClearAudit);
            section.put("serverThreadCaptureColdCacheCleared",
                    summarizeSamples("server_capture.cold_cache_cleared", 0, coldCaptureSamples));

            // 2. Warm same-RecipeManager repeat capture (warmup=2, N=10, RECIPE_RECORD_CACHE hits)
            for (int w = 0; w < 2; w++) {
                RuntimeKnowledgeCapture cap =
                        RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 1100L + w);
                helper.assertTrue(cap.complete(), "Warmup capture failed");
            }
            List<SampleMeasurement> warmCaptureSamples = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                long gen = 1200L + i;
                SampleMeasurement m = measureOnce(() -> {
                    RuntimeKnowledgeCapture cap =
                            RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, gen);
                    helper.assertTrue(cap.complete() && cap.loadedRecipes().size() >= 4500,
                            "Warm repeat capture failed");
                    return cap;
                });
                warmCaptureSamples.add(m);
            }
            section.put("serverThreadCaptureWarmSameRecipeManager",
                    summarizeSamples("server_capture.warm_same_recipe_manager", 2, warmCaptureSamples));

            // 3. Sub-phase decomposition (5 iterations, comparing cold cache-miss vs warm cache-hit recipe extraction)
            List<Map<String, Object>> subphases = new ArrayList<>();
            FileToIdConverter recipeConverter = FileToIdConverter.json("recipe");
            for (int i = 0; i < 5; i++) {
                long subGen = 1300L + i;

                SampleMeasurement mItemsTags = measureOnce(() -> {
                    RuntimeKnowledgeCapture cap = RuntimeRegistryAndRecipeCapture.captureFrom(
                            null, server.registryAccess(), null, subGen);
                    helper.assertTrue(cap.registeredItems().size() >= 2500 && cap.loadedRecipes().isEmpty(),
                            "Items+tags capture invariant failed");
                    return cap;
                });

                SampleMeasurement mProvOnly = measureOnce(() -> {
                    Map<ResourceLocation, List<Resource>> stacks =
                            recipeConverter.listMatchingResourceStacks(server.getResourceManager());
                    helper.assertTrue(stacks.size() >= 4000, "Expected >= 4000 recipe resources");
                    return stacks.size();
                });

                SampleMeasurement mItemsTagsProv = measureOnce(() -> {
                    RuntimeKnowledgeCapture cap = RuntimeRegistryAndRecipeCapture.captureFrom(
                            null, server.registryAccess(), server.getResourceManager(), subGen);
                    helper.assertTrue(cap.registeredItems().size() >= 2500 && cap.loadedRecipes().isEmpty(),
                            "Items+tags+provenance capture invariant failed");
                    return cap;
                });

                clearRecipeCachesForColdMeasurement();
                SampleMeasurement mFullCold = measureOnce(() -> {
                    RuntimeKnowledgeCapture cap =
                            RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, subGen);
                    helper.assertTrue(cap.complete() && cap.loadedRecipes().size() >= 4500,
                            "Subphase cold full capture invariant failed");
                    return cap;
                });

                SampleMeasurement mFullWarm = measureOnce(() -> {
                    RuntimeKnowledgeCapture cap =
                            RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, subGen);
                    helper.assertTrue(cap.complete() && cap.loadedRecipes().size() >= 4500,
                            "Subphase warm full capture invariant failed");
                    return cap;
                });

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("iterationIndex", i);
                row.put("itemsAndTagsMs", round3(mItemsTags.durationNs / 1_000_000.0));
                row.put("provenanceListOnlyMs", round3(mProvOnly.durationNs / 1_000_000.0));
                row.put("provenanceResourceFileCount", mProvOnly.result);
                row.put("itemsTagsAndProvenanceMs", round3(mItemsTagsProv.durationNs / 1_000_000.0));
                row.put("fullCaptureColdCacheMissMs", round3(mFullCold.durationNs / 1_000_000.0));
                row.put("fullCaptureWarmCacheHitMs", round3(mFullWarm.durationNs / 1_000_000.0));
                row.put("derivedProvenanceDeltaMs",
                        round3((mItemsTagsProv.durationNs - mItemsTags.durationNs) / 1_000_000.0));
                row.put("derivedRecipeExtractionColdMissDeltaMs",
                        round3((mFullCold.durationNs - mItemsTagsProv.durationNs) / 1_000_000.0));
                row.put("derivedRecipeExtractionWarmHitDeltaMs",
                        round3((mFullWarm.durationNs - mItemsTagsProv.durationNs) / 1_000_000.0));
                subphases.add(row);
            }
            section.put("subphaseDecomposition", subphases);

            // 4. Off-thread async index build (1 first-in-probe + 10 warm fresh services)
            helper.assertTrue(lastVerifiedCapture != null, "Expected verified 22-mod capture");
            final RuntimeKnowledgeCapture capForIndex = lastVerifiedCapture;
            List<SampleMeasurement> syncBuildWarmSamples = new ArrayList<>();
            List<SampleMeasurement> asyncSubmitWarmSamples = new ArrayList<>();
            List<SampleMeasurement> asyncWallWarmSamples = new ArrayList<>();
            List<Long> reportedBuildMsWarm = new ArrayList<>();
            boolean daemonThreadObserved = false;

            // First-in-probe sample
            Map<String, Object> firstIndexCycle = new LinkedHashMap<>();
            {
                LocalModpackKnowledgeService firstSvc = new LocalModpackKnowledgeService();
                try {
                    GcMemSnap before = GcMemSnap.take();
                    long t0 = System.nanoTime();
                    CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> fut =
                            firstSvc.updateFromCaptureAsync(capForIndex);
                    long tSubmit = System.nanoTime();
                    ModpackKnowledgePort.KnowledgeMetrics metrics = fut.get(15, TimeUnit.SECONDS);
                    long tDone = System.nanoTime();
                    GcMemSnap after = GcMemSnap.take();

                    daemonThreadObserved = Thread.getAllStackTraces().keySet().stream()
                            .anyMatch(t -> "aria-knowledge-indexer".equals(t.getName()) && t.isDaemon());
                    verify22ModIndexMetrics(helper, capForIndex, metrics);
                    firstIndexCycle.put("asyncSubmitMs", round3((tSubmit - t0) / 1_000_000.0));
                    firstIndexCycle.put("asyncBuildWallMs", round3((tDone - t0) / 1_000_000.0));
                    firstIndexCycle.put("serviceReportedLastBuildDurationMs", metrics.lastBuildDurationMs());
                    firstIndexCycle.put("gcCountDelta", Math.max(0L, after.gcCount - before.gcCount));
                    firstIndexCycle.put("gcTimeMsDelta", Math.max(0L, after.gcTimeMs - before.gcTimeMs));
                    firstIndexCycle.put("counts", buildCountsMap(metrics, capForIndex));
                } finally {
                    firstSvc.shutdown();
                }
            }
            section.put("indexBuildFirstInProbe", firstIndexCycle);

            // Warmup (2) + measured (10) async and sync builds on fresh LocalModpackKnowledgeService instances
            for (int w = 0; w < 2; w++) {
                LocalModpackKnowledgeService svc = new LocalModpackKnowledgeService();
                try {
                    ModpackKnowledgePort.KnowledgeMetrics m =
                            svc.updateFromCaptureAsync(capForIndex).get(15, TimeUnit.SECONDS);
                    verify22ModIndexMetrics(helper, capForIndex, m);
                } finally {
                    svc.shutdown();
                }
            }
            for (int i = 0; i < 10; i++) {
                // Async cycle
                LocalModpackKnowledgeService asyncSvc = new LocalModpackKnowledgeService();
                try {
                    GcMemSnap before = GcMemSnap.take();
                    long allocBefore = currentThreadAllocatedBytes();
                    long t0 = System.nanoTime();
                    CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> fut =
                            asyncSvc.updateFromCaptureAsync(capForIndex);
                    long tSubmit = System.nanoTime();
                    ModpackKnowledgePort.KnowledgeMetrics metrics = fut.get(15, TimeUnit.SECONDS);
                    long tDone = System.nanoTime();
                    long allocAfter = currentThreadAllocatedBytes();
                    GcMemSnap after = GcMemSnap.take();
                    verify22ModIndexMetrics(helper, capForIndex, metrics);
                    if (!daemonThreadObserved) {
                        daemonThreadObserved = Thread.getAllStackTraces().keySet().stream()
                                .anyMatch(t -> "aria-knowledge-indexer".equals(t.getName()) && t.isDaemon());
                    }
                    asyncSubmitWarmSamples.add(new SampleMeasurement(
                            tSubmit - t0, 0L, 0L, Math.max(0L, allocAfter - allocBefore), 0L, metrics));
                    asyncWallWarmSamples.add(new SampleMeasurement(
                            tDone - t0,
                            Math.max(0L, after.gcCount - before.gcCount),
                            Math.max(0L, after.gcTimeMs - before.gcTimeMs),
                            -1L,
                            after.usedHeapBytes - before.usedHeapBytes,
                            metrics));
                    reportedBuildMsWarm.add(metrics.lastBuildDurationMs());
                } finally {
                    asyncSvc.shutdown();
                }

                // Direct sync updateFromCapture cycle
                LocalModpackKnowledgeService syncSvc = new LocalModpackKnowledgeService();
                try {
                    SampleMeasurement sm = measureOnce(() -> {
                        syncSvc.updateFromCapture(capForIndex);
                        ModpackKnowledgePort.KnowledgeMetrics m = syncSvc.getMetrics();
                        verify22ModIndexMetrics(helper, capForIndex, m);
                        return m;
                    });
                    syncBuildWarmSamples.add(sm);
                } finally {
                    syncSvc.shutdown();
                }
            }
            helper.assertTrue(daemonThreadObserved, "Expected daemon thread aria-knowledge-indexer");
            section.put("offThreadIndexerDaemonVerified", daemonThreadObserved);
            section.put("indexBuildAsyncSubmitWarm",
                    summarizeSamples("index_build_22mod.async_submit", 2, asyncSubmitWarmSamples));
            section.put("indexBuildAsyncWallWarm",
                    summarizeSamples("index_build_22mod.async_wall", 2, asyncWallWarmSamples));
            section.put("indexBuildSyncWarm",
                    summarizeSamples("index_build_22mod.sync", 2, syncBuildWarmSamples));
            section.put("indexBuildReportedLastBuildDurationMsWarm", reportedBuildMsWarm);

            // 5. GC-settled retained heap of 22-mod LocalModpackKnowledgeService (3 fresh trials)
            section.put("retainedHeap22Mod", measureRetainedHeap22Mod(helper, capForIndex, 3));
            syncRefCaptureOut.set(capForIndex);
    }

    // =========================================================================
    // Batch 2: Per-Turn Server-Thread Context Capture & Steady Per-Tick Hooks
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = 600, batch = "hbench_main_2_turn_tick")
    public static void hbenchMain02TurnContextAndSteadyTickHooks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        helper.assertTrue(server.isSameThread(), "Batch 2 must run on Minecraft server thread");

        RuntimeKnowledgeCapture liveCap = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 2001L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(liveCap);
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService invService = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService expService = new SaveScopedExplorationService(visibility);
        ExplorationObservationRecorder directRecorder = new ExplorationObservationRecorder(expService, false);

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaHBenchPlayer"));
        String saveId = "hbench-save-turn-tick-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("hbench-sess-turn-tick", saveId, playerUuid.toString());

        BlockPos standPos = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos targetPos = helper.absolutePos(new BlockPos(5, 2, 3));
        BlockPos chestPos = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockPos breakPos = helper.absolutePos(new BlockPos(2, 2, 5));

        Zombie targetZombie = null;
        ItemEntity pickupEntity = null;
        AriaBridgeService isolatedBridge = null;
        ExecutorService bridgeCallerExec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aria-hbench-bridge-caller");
            t.setDaemon(true);
            return t;
        });

        try {
            // Prepare player with realistic modded held item + 18 carried stacks + armor
            Item moddedHeld = findFirstItemForNamespace(
                    List.of("artifacts:umbrella", "farmersdelight:skillet", "patchouli:guide_book"), "artifacts");
            helper.assertTrue(moddedHeld != null, "Expected modded held item in 22-mod pack");
            ItemStack heldStack = new ItemStack(moddedHeld, 1);
            player.getInventory().clearContent();
            player.setItemSlot(EquipmentSlot.MAINHAND, heldStack);
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            populateRealisticCarriedInventory(player, moddedHeld);

            // Clear sightline and place a real modded block at targetPos
            clearSightline(level, standPos, targetPos);
            Block moddedBlock = findFirstBlockForNamespace(
                    List.of("farmersdelight:cooking_pot", "farmersdelight:cutting_board", "create:basin"), "farmersdelight");
            helper.assertTrue(moddedBlock != null, "Expected modded block in 22-mod pack");
            String moddedBlockId = BuiltInRegistries.BLOCK.getKey(moddedBlock).toString();
            level.setBlock(targetPos, moddedBlock.defaultBlockState(), 3);
            aimPlayerAtPositiveX(player, standPos);

            // (a.2a) Per-turn context capture targeting modded block (warmup=5, N=30)
            TurnGameContextCapture sampleBlockCtx = null;
            for (int w = 0; w < 5; w++) {
                sampleBlockCtx = SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
                verifyTurnCtxModdedBlock(helper, sampleBlockCtx, moddedBlockId);
            }
            List<SampleMeasurement> turnBlockSamples = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                SampleMeasurement m = measureOnce(() -> {
                    TurnGameContextCapture ctx =
                            SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
                    verifyTurnCtxModdedBlock(helper, ctx, moddedBlockId);
                    return ctx;
                });
                turnBlockSamples.add(m);
            }

            // (a.2b) Per-turn context capture targeting real entity (warmup=5, N=30)
            level.setBlock(targetPos, Blocks.AIR.defaultBlockState(), 3);
            targetZombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(targetZombie != null, "Expected Zombie entity");
            targetZombie.setNoAi(true);
            targetZombie.setAggressive(false);
            targetZombie.setTarget(null);
            targetZombie.setPos(targetPos.getX() + 0.5, targetPos.getY() - 0.5, targetPos.getZ() + 0.5);
            level.addFreshEntity(targetZombie);

            for (int w = 0; w < 5; w++) {
                TurnGameContextCapture ctx =
                        SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
                verifyTurnCtxEntity(helper, ctx);
            }
            List<SampleMeasurement> turnEntitySamples = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                SampleMeasurement m = measureOnce(() -> {
                    TurnGameContextCapture ctx =
                            SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
                    verifyTurnCtxEntity(helper, ctx);
                    return ctx;
                });
                turnEntitySamples.add(m);
            }

            // Restore modded block for GameThreadBridge.captureTurnContextAsync round-trip (warmup=5, N=30)
            targetZombie.discard();
            targetZombie = null;
            level.setBlock(targetPos, moddedBlock.defaultBlockState(), 3);

            GameThreadBridge benchBridge = new GameThreadBridge() {
                @Override
                public void runOnServerThread(Runnable task) {
                    if (task != null) server.execute(task);
                }

                @Override
                public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext sess) {
                    return server.submit(() -> {
                        TurnGameContextCapture captured =
                                SnapshotCapture.captureTurnContextOnServerThread(player, sess, knowledge);
                        directRecorder.recordTurnContextPerception(player, sess, captured);
                        return captured;
                    });
                }

                @Override
                public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext sess) {
                    return GameThreadBridge.NO_OP.captureSnapshotAsync(sess);
                }

                @Override
                public ApplyOutcome applyCompanionActionOnServerThread(
                        SessionContext sess, AllowedActionType action, String reason) {
                    return ApplyOutcome.APPLIED;
                }

                @Override
                public boolean summonOrCallCompanion(SessionContext sess) {
                    return false;
                }

                @Override
                public void showOverheadBubbleOnCompanion(SessionContext sess, String text, long durationMs) {}

                @Override
                public boolean isSessionStillCurrent(SessionContext sess) {
                    return session.equals(sess);
                }
            };

            for (int w = 0; w < 5; w++) {
                CompletableFuture<TurnGameContextCapture> fut = CompletableFuture.supplyAsync(
                        () -> benchBridge.captureTurnContextAsync(session), bridgeCallerExec)
                        .thenCompose(f -> f);
                server.managedBlock(fut::isDone);
                verifyTurnCtxModdedBlock(helper, fut.join(), moddedBlockId);
            }
            List<SampleMeasurement> bridgeTurnSamples = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                GcMemSnap before = GcMemSnap.take();
                long t0 = System.nanoTime();
                CompletableFuture<TurnGameContextCapture> fut = CompletableFuture.supplyAsync(
                        () -> benchBridge.captureTurnContextAsync(session), bridgeCallerExec)
                        .thenCompose(f -> f);
                server.managedBlock(fut::isDone);
                TurnGameContextCapture res = fut.join();
                long elapsedNs = System.nanoTime() - t0;
                GcMemSnap after = GcMemSnap.take();
                verifyTurnCtxModdedBlock(helper, res, moddedBlockId);
                bridgeTurnSamples.add(new SampleMeasurement(
                        elapsedNs,
                        Math.max(0L, after.gcCount - before.gcCount),
                        Math.max(0L, after.gcTimeMs - before.gcTimeMs),
                        -1L,
                        after.usedHeapBytes - before.usedHeapBytes,
                        res));
            }

            // (a.3) Steady per-tick & event hooks cost on an isolated private IEventBus (N=60 each after 10 warmups)
            isolatedBridge = new AriaBridgeService(
                    JavaTurnRuntime.fromMode(com.aria.companion.protocol.NativeRuntimeMode.JAVA_OFFLINE_TEST, 5_000L),
                    GameThreadBridge.NO_OP,
                    Runnable::run);
            GameEventCapture isolatedEvents = new GameEventCapture(isolatedBridge);
            isolatedEvents.setInventoryAwarenessPort(invService);
            isolatedEvents.setExplorationObservationPort(expService);
            isolatedEvents.setModpackKnowledgePort(knowledge);
            IEventBus privateBus = BusBuilder.builder().build();
            isolatedEvents.register(privateBus);

            // Simulate login so isolatedEvents binds activeServer + session without touching global NeoForge bus
            privateBus.post(new PlayerEvent.PlayerLoggedInEvent(player));
            // Discard any companion entity spawned by onPlayerLoggedIn
            AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).ifPresent(Entity::discard);

            // Seed 16 historical containers in invService so BlockEvent.BreakEvent exercises realistic scope size
            long nowMs = System.currentTimeMillis();
            for (int c = 0; c < 16; c++) {
                ContainerIdentity cid = ContainerIdentity.single(
                        saveId, playerUuid.toString(), "minecraft:overworld",
                        chestPos.getX() + 20 + c * 2, chestPos.getY(), chestPos.getZ(),
                        "minecraft:chest", "BenchChest" + c);
                invService.recordContainerObservation(
                        session,
                        ObservedContainerRecord.historical(
                                cid, nowMs - 5_000L,
                                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 8, 0, 0, List.of(), Map.of()))));
            }

            // Real chest menu for PlayerContainerEvent.Open / Close
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(chestPos);
            helper.assertTrue(chestBe != null, "Expected ChestBlockEntity for container event benchmark");
            chestBe.setItem(0, new ItemStack(Items.IRON_INGOT, 12));
            chestBe.setItem(1, new ItemStack(Items.OAK_PLANKS, 24));
            chestBe.setItem(2, new ItemStack(moddedHeld, 1));
            MenuProvider menuProvider = (MenuProvider) chestBe;
            AbstractContainerMenu chestMenu = menuProvider.createMenu(1, player.getInventory(), player);
            helper.assertTrue(chestMenu != null, "Expected real chest AbstractContainerMenu");

            // 1) ServerTickEvent.Post quiet ticks (non-20th) vs 20th-tick check
            ServerTickEvent.Post tickEvt = new ServerTickEvent.Post(() -> true, server);
            // Warmup 20 ticks (1 full cycle)
            for (int w = 0; w < 20; w++) {
                privateBus.post(tickEvt);
            }
            List<SampleMeasurement> tickQuietSamples = new ArrayList<>();
            List<SampleMeasurement> tick20thSamples = new ArrayList<>();
            // Fire 60 full 20-tick cycles -> collect first 60 quiet ticks & all 60 20th ticks
            for (int cycle = 0; cycle < 60; cycle++) {
                for (int t = 1; t <= 19; t++) {
                    if (tickQuietSamples.size() < 60) {
                        tickQuietSamples.add(measureOnce(() -> {
                            privateBus.post(tickEvt);
                            return Boolean.TRUE;
                        }));
                    } else {
                        privateBus.post(tickEvt);
                    }
                }
                tick20thSamples.add(measureOnce(() -> {
                    privateBus.post(tickEvt);
                    return Boolean.TRUE;
                }));
            }

            // 2) ExplorationObservationRecorder.maybeRecordPlayerAreaOnTick: quiet (non-20th) vs moving across blocks & chunks (20th)
            List<BlockPos> loadedMovePositions = collectLoadedMovePositions(level, standPos, 72);
            helper.assertTrue(loadedMovePositions.size() >= 60,
                    "Expected >= 60 loaded move positions across chunks, got " + loadedMovePositions.size());

            // Warmup 10
            for (int w = 0; w < 10; w++) {
                BlockPos wp = loadedMovePositions.get(w % loadedMovePositions.size());
                player.setPos(wp.getX() + 0.5, wp.getY(), wp.getZ() + 0.5);
                directRecorder.maybeRecordPlayerAreaOnTick(player, session, 1);
                directRecorder.maybeRecordPlayerAreaOnTick(player, session, 20);
            }
            List<SampleMeasurement> expTickQuietSamples = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                final int tickNum = 20 * i + 7;
                expTickQuietSamples.add(measureOnce(() -> {
                    directRecorder.maybeRecordPlayerAreaOnTick(player, session, tickNum);
                    return Boolean.TRUE;
                }));
            }
            List<SampleMeasurement> expTick20thMovingSamples = new ArrayList<>();
            Set<Long> visitedChunks = new LinkedHashSet<>();
            for (int i = 0; i < 60; i++) {
                BlockPos mp = loadedMovePositions.get(i);
                visitedChunks.add((((long) (mp.getX() >> 4)) << 32) | ((mp.getZ() >> 4) & 0xffffffffL));
                player.setPos(mp.getX() + 0.5, mp.getY(), mp.getZ() + 0.5);
                final int tickNum = 20 * (i + 1);
                expTick20thMovingSamples.add(measureOnce(() -> {
                    directRecorder.maybeRecordPlayerAreaOnTick(player, session, tickNum);
                    return Boolean.TRUE;
                }));
            }
            // Restore player pos to standPos
            aimPlayerAtPositiveX(player, standPos);

            // 3) BlockEvent.BreakEvent (warmup=10, N=60)
            BlockState stoneState = Blocks.STONE.defaultBlockState();
            for (int w = 0; w < 10; w++) {
                privateBus.post(new BlockEvent.BreakEvent(level, breakPos.offset(w, 0, 0), stoneState, player));
            }
            List<SampleMeasurement> blockBreakSamples = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                BlockPos bp = breakPos.offset(i % 16, 0, i / 16);
                BlockEvent.BreakEvent evt = new BlockEvent.BreakEvent(level, bp, stoneState, player);
                blockBreakSamples.add(measureOnce(() -> {
                    privateBus.post(evt);
                    return Boolean.TRUE;
                }));
            }

            // 4) ItemEntityPickupEvent.Post (warmup=10, N=60)
            pickupEntity = new ItemEntity(level, standPos.getX() + 0.5, standPos.getY(), standPos.getZ() + 0.5,
                    new ItemStack(Items.IRON_INGOT, 1));
            ItemStack[] pickupPool = new ItemStack[] {
                    new ItemStack(Items.IRON_INGOT, 2),
                    new ItemStack(Items.DIAMOND, 1),
                    new ItemStack(moddedHeld, 1),
                    new ItemStack(Items.COBBLESTONE, 4)
            };
            for (int w = 0; w < 10; w++) {
                ItemStack orig = pickupPool[w % pickupPool.length].copy();
                pickupEntity.setItem(ItemStack.EMPTY);
                privateBus.post(new ItemEntityPickupEvent.Post(player, pickupEntity, orig));
            }
            List<SampleMeasurement> itemPickupEventSamples = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                ItemStack orig = pickupPool[i % pickupPool.length].copy();
                pickupEntity.setItem(ItemStack.EMPTY);
                ItemEntityPickupEvent.Post evt = new ItemEntityPickupEvent.Post(player, pickupEntity, orig);
                itemPickupEventSamples.add(measureOnce(() -> {
                    privateBus.post(evt);
                    return Boolean.TRUE;
                }));
            }

            // 5) PlayerContainerEvent.Open & Close (warmup=10, N=60 each)
            PlayerContainerEvent.Open openEvt = new PlayerContainerEvent.Open(player, chestMenu);
            PlayerContainerEvent.Close closeEvt = new PlayerContainerEvent.Close(player, chestMenu);
            for (int w = 0; w < 10; w++) {
                privateBus.post(openEvt);
                privateBus.post(closeEvt);
            }
            List<SampleMeasurement> containerOpenSamples = new ArrayList<>();
            List<SampleMeasurement> containerCloseSamples = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                containerOpenSamples.add(measureOnce(() -> {
                    privateBus.post(openEvt);
                    return Boolean.TRUE;
                }));
                containerCloseSamples.add(measureOnce(() -> {
                    privateBus.post(closeEvt);
                    return Boolean.TRUE;
                }));
            }

            // 6) ExplorationObservationRecorder direct hooks: recordItemPickup, recordEntityEncounter, recordTurnContextPerception (warmup=10, N=60)
            Zombie encZombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(encZombie != null, "Expected Zombie for recordEntityEncounter");
            try {
                for (int w = 0; w < 10; w++) {
                    directRecorder.recordItemPickup(player, session, pickupPool[w % pickupPool.length]);
                    directRecorder.recordEntityEncounter(player, session, encZombie);
                    directRecorder.recordTurnContextPerception(player, session, sampleBlockCtx);
                }
                List<SampleMeasurement> recPickupSamples = new ArrayList<>();
                List<SampleMeasurement> recEntitySamples = new ArrayList<>();
                List<SampleMeasurement> recTurnSamples = new ArrayList<>();
                for (int i = 0; i < 60; i++) {
                    final ItemStack st = pickupPool[i % pickupPool.length];
                    final TurnGameContextCapture ctxRef = sampleBlockCtx;
                    recPickupSamples.add(measureOnce(() -> {
                        directRecorder.recordItemPickup(player, session, st);
                        return Boolean.TRUE;
                    }));
                    recEntitySamples.add(measureOnce(() -> {
                        directRecorder.recordEntityEncounter(player, session, encZombie);
                        return Boolean.TRUE;
                    }));
                    recTurnSamples.add(measureOnce(() -> {
                        directRecorder.recordTurnContextPerception(player, session, ctxRef);
                        return Boolean.TRUE;
                    }));
                }

                // Logout cleanup on private bus
                privateBus.post(new PlayerEvent.PlayerLoggedOutEvent(player));

                Map<String, Object> section = new LinkedHashMap<>();
                section.put("heldModdedItemId", BuiltInRegistries.ITEM.getKey(moddedHeld).toString());
                section.put("targetedModdedBlockId", moddedBlockId);
                section.put("distinctChunksTraversedInMovingTick", visitedChunks.size());
                section.put("threadAllocationMetricAvailable", ALLOC_THREAD_MX != null);
                section.put("turnContext_moddedBlock",
                        summarizeSamples("turn_context.server_thread_modded_block", 5, turnBlockSamples));
                section.put("turnContext_entity",
                        summarizeSamples("turn_context.server_thread_entity", 5, turnEntitySamples));
                section.put("turnContext_asyncBridgeRoundTrip",
                        summarizeSamples("turn_context.async_bridge_round_trip", 5, bridgeTurnSamples));

                Map<String, Object> hooks = new LinkedHashMap<>();
                hooks.put("serverTickEventPost_quietNon20th",
                        summarizeSamples("hook.server_tick_post_quiet", 20, tickQuietSamples));
                hooks.put("serverTickEventPost_20thTick",
                        summarizeSamples("hook.server_tick_post_20th", 20, tick20thSamples));
                hooks.put("explorationRecorder_tickQuietNon20th",
                        summarizeSamples("hook.exploration_tick_quiet", 10, expTickQuietSamples));
                hooks.put("explorationRecorder_tick20thMovingBlocksAndChunks",
                        summarizeSamples("hook.exploration_tick_20th_moving", 10, expTick20thMovingSamples));
                hooks.put("blockEvent_breakEvent",
                        summarizeSamples("hook.block_break_event", 10, blockBreakSamples));
                hooks.put("itemEntityPickupEvent_post",
                        summarizeSamples("hook.item_pickup_post", 10, itemPickupEventSamples));
                hooks.put("playerContainerEvent_open",
                        summarizeSamples("hook.container_open", 10, containerOpenSamples));
                hooks.put("playerContainerEvent_close",
                        summarizeSamples("hook.container_close", 10, containerCloseSamples));
                hooks.put("explorationRecorder_recordItemPickup",
                        summarizeSamples("hook.exploration_record_item_pickup", 10, recPickupSamples));
                hooks.put("explorationRecorder_recordEntityEncounter",
                        summarizeSamples("hook.exploration_record_entity_encounter", 10, recEntitySamples));
                hooks.put("explorationRecorder_recordTurnContextPerception",
                        summarizeSamples("hook.exploration_record_turn_context", 10, recTurnSamples));
                section.put("steadyTickAndEventHooks", hooks);

                writeProbeSection("turnContextAndSteadyTickHooks", section);
                LOGGER.info("[HBENCH_MAIN_02] OK: turnBlockP95={}ms, tickMovingP95={}ms, breakP95={}ms, containerOpenP95={}ms",
                        ((Map<?, ?>) section.get("turnContext_moddedBlock")).get("p95Ms"),
                        ((Map<?, ?>) hooks.get("explorationRecorder_tick20thMovingBlocksAndChunks")).get("p95Ms"),
                        ((Map<?, ?>) hooks.get("blockEvent_breakEvent")).get("p95Ms"),
                        ((Map<?, ?>) hooks.get("playerContainerEvent_open")).get("p95Ms"));
                helper.succeed();
            } finally {
                encZombie.discard();
            }
        } catch (Exception ex) {
            helper.fail("hbenchMain02TurnContextAndSteadyTickHooks failed: " + ex);
        } finally {
            if (targetZombie != null) targetZombie.discard();
            if (pickupEntity != null) pickupEntity.discard();
            if (isolatedBridge != null) isolatedBridge.shutdown();
            AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).ifPresent(Entity::discard);
            bridgeCallerExec.shutdownNow();
            knowledge.shutdown();
        }
    }

    // =========================================================================
    // Batch 3: Off-Thread Per-Question Evidence & Planning (22-Mod Live Fixture)
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = 600, batch = "hbench_main_3_offthread")
    public static void hbenchMain03OffThreadEvidenceAndPlanning(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();

        RuntimeKnowledgeCapture liveCap = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 3001L);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(liveCap);
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService invService = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService expService = new SaveScopedExplorationService(visibility);
        DefaultExternalKnowledgeLookupService extLookup = new DefaultExternalKnowledgeLookupService();
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, invService, visibility, null, extLookup, expService);
        InMemoryPlanningMemoryStub planningMemory = new InMemoryPlanningMemoryStub();
        DefaultPlanningToolExecutor toolExecutor = new DefaultPlanningToolExecutor(
                knowledge,
                invService,
                expService,
                extLookup,
                visibility,
                ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults());
        RouteProposalAdmissionValidator routeValidator = new RouteProposalAdmissionValidator(
                knowledge, invService, expService, visibility);
        AdventurePlanningService planningService = new AdventurePlanningService(
                knowledge, invService, visibility, planningMemory, expService, extLookup, toolExecutor, routeValidator);

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaOffThreadTester"));
        String saveId = "hbench-save-offthread-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("hbench-sess-offthread", saveId, playerUuid.toString());

        BlockPos standPos = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos targetPos = helper.absolutePos(new BlockPos(5, 2, 3));
        BlockPos chestPos = helper.absolutePos(new BlockPos(2, 2, 2));
        Zombie targetZombie = null;
        ExecutorService workerExec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aria-hbench-offthread-worker");
            t.setDaemon(true);
            return t;
        });

        try {
            // Find large tag in real 22-mod pack (prefer c:dyed >= 192 members, fallback to largest tag)
            String largeTag = selectLargest22ModTag(liveCap, "c:dyed");
            List<String> largeTagMembers = liveCap.tagToItemIds().getOrDefault(largeTag, List.of());
            helper.assertTrue(largeTagMembers.size() >= 100,
                    "Expected large 22-mod tag >= 100 members, got #" + largeTag + " size=" + largeTagMembers.size());
            String largeTagTailItemId = largeTagMembers.get(largeTagMembers.size() - 1);
            Item largeTagTailItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse(largeTagTailItemId));

            // Select real modded item & modded block & modded recipe
            Item moddedHeld = findFirstItemForNamespace(
                    List.of("artifacts:umbrella", "farmersdelight:skillet", "patchouli:guide_book"), "artifacts");
            String moddedHeldId = BuiltInRegistries.ITEM.getKey(moddedHeld).toString();
            Block moddedBlock = findFirstBlockForNamespace(
                    List.of("farmersdelight:cooking_pot", "farmersdelight:cutting_board", "create:basin"), "farmersdelight");
            String moddedBlockId = BuiltInRegistries.BLOCK.getKey(moddedBlock).toString();
            String moddedRecipeTarget = findModdedRecipeOutput(knowledge,
                    List.of("farmersdelight:cutting_board", "farmersdelight:cooking_pot", "create:cogwheel"));

            // Populate player inventory (including tail member of #c:dyed x5 + iron_ingot x3 + oak_planks x5!)
            player.getInventory().clearContent();
            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(moddedHeld, 1));
            player.getInventory().setItem(1, new ItemStack(Items.IRON_INGOT, 3));
            player.getInventory().setItem(2, new ItemStack(Items.OAK_PLANKS, 5));
            player.getInventory().setItem(3, new ItemStack(Items.STICK, 4));
            player.getInventory().setItem(4, new ItemStack(Items.COPPER_INGOT, 6));
            if (largeTagTailItem != Items.AIR) {
                player.getInventory().setItem(5, new ItemStack(largeTagTailItem, 5));
            }

            // Capture live TurnGameContextCapture targeting modded block
            clearSightline(level, standPos, targetPos);
            level.setBlock(targetPos, moddedBlock.defaultBlockState(), 3);
            aimPlayerAtPositiveX(player, standPos);
            final TurnGameContextCapture blockTurnCtx =
                    SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
            verifyTurnCtxModdedBlock(helper, blockTurnCtx, moddedBlockId);

            // Capture live TurnGameContextCapture targeting real Zombie entity
            level.setBlock(targetPos, Blocks.AIR.defaultBlockState(), 3);
            targetZombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(targetZombie != null, "Expected Zombie entity");
            targetZombie.setNoAi(true);
            targetZombie.setAggressive(false);
            targetZombie.setTarget(null);
            targetZombie.setPos(targetPos.getX() + 0.5, targetPos.getY() - 0.5, targetPos.getZ() + 0.5);
            level.addFreshEntity(targetZombie);
            final TurnGameContextCapture entityTurnCtx =
                    SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);
            verifyTurnCtxEntity(helper, entityTurnCtx);
            targetZombie.discard();
            targetZombie = null;

            // Populate live chest + 20 historical chests in invService
            long nowMs = System.currentTimeMillis();
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(chestPos);
            helper.assertTrue(chestBe != null, "Expected ChestBlockEntity");
            chestBe.setItem(0, new ItemStack(Items.IRON_INGOT, 4));
            chestBe.setItem(1, new ItemStack(Items.OAK_PLANKS, 8));
            AbstractContainerMenu chestMenu = ((MenuProvider) chestBe).createMenu(1, player.getInventory(), player);
            ObservedContainerRecord liveOpenChest = SnapshotCapture.captureOpenContainerOnServerThread(
                    player, session, chestMenu, nowMs, false);
            helper.assertTrue(liveOpenChest != null, "Expected captured open chest");
            invService.recordContainerObservation(session, liveOpenChest);

            for (int c = 0; c < 20; c++) {
                ContainerIdentity cid = ContainerIdentity.single(
                        saveId, playerUuid.toString(), "minecraft:overworld",
                        chestPos.getX() + 10 + c * 2, chestPos.getY(), chestPos.getZ(),
                        "minecraft:chest", "SupplyChest" + c);
                invService.recordContainerObservation(
                        session,
                        ObservedContainerRecord.historical(
                                cid, nowMs - 10_000L,
                                List.of(
                                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 2, 0, 0, List.of(), Map.of()),
                                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()))));
            }

            final TurnGameContextCapture chestTurnCtx = new TurnGameContextCapture(
                    blockTurnCtx.mainHand(),
                    blockTurnCtx.offHandItem(),
                    blockTurnCtx.equipmentAndAccessories(),
                    blockTurnCtx.carriedInventory(),
                    blockTurnCtx.carriedStatus(),
                    "block",
                    liveOpenChest.identity().containerType(),
                    liveOpenChest.identity().label(),
                    liveOpenChest.identity().x(),
                    liveOpenChest.identity().y(),
                    liveOpenChest.identity().z(),
                    liveOpenChest.identity(),
                    liveOpenChest,
                    nowMs,
                    blockTurnCtx.dimension(),
                    List.of()).withPerceptions(blockTurnCtx.heldItemPerception(), null, blockTurnCtx.currentBiomeId());

            // Record realistic public exploration observations via ExplorationObservationRecorder
            ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(expService, false);
            recorder.recordCurrentPlayerArea(player, session);
            recorder.recordTurnContextPerception(player, session, blockTurnCtx);
            expService.recordObservation(session, new ExplorationObservation(
                    ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                    "minecraft:village_plains", "平原村庄", "minecraft",
                    "minecraft:overworld", blockTurnCtx.currentBiomeId(),
                    ExplorationObservation.EncounterState.COMPLETED_UNKNOWN, VisibilityLevel.PUBLIC,
                    nowMs - 60_000L, nowMs - 5_000L, 1, "completion_unknown"));

            // Execute ALL off-thread queries strictly on workerExec (!server.isSameThread())
            Map<String, Object> offThreadResults = CompletableFuture.supplyAsync(() -> {
                if (server.isSameThread()) {
                    throw new AssertionError("Off-thread benchmark accidentally ran on Minecraft Server thread!");
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("workerThreadName", Thread.currentThread().getName());
                out.put("offThreadVerified", true);
                out.put("largeTagTested", "#" + largeTag);
                out.put("largeTagMemberCount", largeTagMembers.size());
                out.put("largeTagTailItemCarried", largeTagTailItemId);
                out.put("moddedHeldItemId", moddedHeldId);
                out.put("moddedBlockId", moddedBlockId);
                out.put("moddedRecipeTarget", moddedRecipeTarget);

                // Tag API comparison on 22-mod large tag
                List<String> cappedMembers = knowledge.resolveTagMembers(largeTag, largeTagMembers.size());
                ModpackKnowledgePort.TagMembershipResolution completeMembers =
                        knowledge.resolveCompleteTagMembership(largeTag);
                Map<String, Object> tagGapCheck = new LinkedHashMap<>();
                tagGapCheck.put("tag", "#" + largeTag);
                tagGapCheck.put("trueMemberCount", largeTagMembers.size());
                tagGapCheck.put("resolveTagMembersReturned", cappedMembers.size());
                tagGapCheck.put("resolveCompleteTagMembershipReturned", completeMembers.memberItemIds().size());
                tagGapCheck.put("resolveCompleteTagMembershipComplete", completeMembers.complete());
                out.put("largeTagResolutionCheck", tagGapCheck);

                final int warmup = 5;
                final int iters = 25;
                Map<String, Object> evidenceOps = new LinkedHashMap<>();

                // (b.1) Identify held item + held mod
                AtomicReference<KnowledgeEvidenceBundle> heldBundleRef = new AtomicReference<>();
                evidenceOps.put("identify_held_item", runWarmBench(
                        "evidence_22mod.identify_held_item", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What am I holding in my main hand?", blockTurnCtx),
                        b -> {
                            require("HELD_ITEM".equals(b.queryKind()), "Expected HELD_ITEM, got " + b.queryKind());
                            require(moddedHeldId.equalsIgnoreCase(b.resolvedSubjectId()),
                                    "Held item subject mismatch: " + b.resolvedSubjectId());
                            heldBundleRef.set(b);
                        }));

                evidenceOps.put("identify_held_mod", runWarmBench(
                        "evidence_22mod.identify_held_mod", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "Which mod is the item in my main hand from?", blockTurnCtx),
                        b -> {
                            require(moddedHeldId.equalsIgnoreCase(b.resolvedSubjectId()),
                                    "Held mod subject mismatch: " + b.resolvedSubjectId());
                            require(b.perceivedObjects().stream().anyMatch(
                                            p -> p.ownership() != null && p.ownership().confidence() == OwnershipConfidence.CONFIRMED),
                                    "Expected CONFIRMED ownership for held modded item");
                        }));

                // (b.2) Recipe (vanilla shield + modded)
                AtomicReference<KnowledgeEvidenceBundle> recipeBundleRef = new AtomicReference<>();
                evidenceOps.put("crafting_recipe", runWarmBench(
                        "evidence_22mod.crafting_recipe", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "How do I craft minecraft:shield?", blockTurnCtx),
                        b -> {
                            require("CRAFTING_RECIPE".equals(b.queryKind()), "Expected CRAFTING_RECIPE, got " + b.queryKind());
                            require(!b.recipes().isEmpty(), "Expected minecraft:shield recipe");
                            recipeBundleRef.set(b);
                        }));

                if (!moddedRecipeTarget.isEmpty()) {
                    evidenceOps.put("crafting_recipe_modded", runWarmBench(
                            "evidence_22mod.crafting_recipe_modded", warmup, iters, null,
                            () -> evidenceProvider.resolveEvidence(session, "How do I craft " + moddedRecipeTarget + "?", blockTurnCtx),
                            b -> {
                                require("CRAFTING_RECIPE".equals(b.queryKind()), "Expected CRAFTING_RECIPE");
                                require(!b.recipes().isEmpty(), "Expected modded recipe for " + moddedRecipeTarget);
                            }));
                }

                // (b.3) Item uses
                evidenceOps.put("item_uses", runWarmBench(
                        "evidence_22mod.item_uses", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What is minecraft:iron_ingot used for?", blockTurnCtx),
                        b -> {
                            require("ITEM_USES".equals(b.queryKind()), "Expected ITEM_USES, got " + b.queryKind());
                            require(!b.usages().isEmpty(), "Expected minecraft:iron_ingot usages");
                        }));

                // (b.4) Tag count (concrete + #minecraft:planks + large tag #c:dyed)
                evidenceOps.put("item_count_concrete", runWarmBench(
                        "evidence_22mod.item_count_concrete", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "How many minecraft:iron_ingot do I have?", blockTurnCtx),
                        b -> {
                            require("ITEM_COUNT".equals(b.queryKind()), "Expected ITEM_COUNT");
                            AggregatedItemCount row = b.relevantItemCounts().stream()
                                    .filter(c -> "minecraft:iron_ingot".equals(c.itemId())).findFirst().orElse(null);
                            require(row != null && Integer.valueOf(3).equals(row.verifiedCarriedCount()),
                                    "Expected 3 carried iron_ingot, got " + row);
                        }));

                evidenceOps.put("item_count_tag_planks", runWarmBench(
                        "evidence_22mod.item_count_tag_planks", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "How many #minecraft:planks do I have?", blockTurnCtx),
                        b -> {
                            require("ITEM_COUNT".equals(b.queryKind()), "Expected ITEM_COUNT");
                            AggregatedItemCount row = b.relevantItemCounts().stream()
                                    .filter(c -> "#minecraft:planks".equalsIgnoreCase(c.itemId())).findFirst().orElse(null);
                            require(row != null && Integer.valueOf(5).equals(row.verifiedCarriedCount()),
                                    "Expected 5 carried #minecraft:planks, got " + row);
                        }));

                evidenceOps.put("item_count_tag_large", runWarmBench(
                        "evidence_22mod.item_count_tag_large", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "How many #" + largeTag + " do I have?", blockTurnCtx),
                        b -> {
                            require("ITEM_COUNT".equals(b.queryKind()), "Expected ITEM_COUNT");
                            AggregatedItemCount row = b.relevantItemCounts().stream()
                                    .filter(c -> ("#" + largeTag).equalsIgnoreCase(c.itemId())).findFirst().orElse(null);
                            require(row != null, "Missing #" + largeTag + " count row");
                            if (largeTagTailItem != Items.AIR) {
                                require(row.verifiedCarriedCount() != null && row.verifiedCarriedCount() >= 5,
                                        "Tail member of #" + largeTag + " not counted! actual=" + row.verifiedCarriedCount());
                            }
                        }));

                // (b.5) Material shortfall
                evidenceOps.put("material_shortfall", runWarmBench(
                        "evidence_22mod.material_shortfall", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What materials am I missing to craft minecraft:shield?", blockTurnCtx),
                        b -> {
                            require("MATERIAL_SHORTFALL".equals(b.queryKind()), "Expected MATERIAL_SHORTFALL");
                            require(!b.shortfalls().isEmpty(), "Expected shield shortfalls");
                        }));

                // (b.6) Targeted modded block & targeted entity
                AtomicReference<KnowledgeEvidenceBundle> blockBundleRef = new AtomicReference<>();
                evidenceOps.put("targeted_modded_block", runWarmBench(
                        "evidence_22mod.targeted_modded_block", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What block am I looking at?", blockTurnCtx),
                        b -> {
                            require(moddedBlockId.equalsIgnoreCase(b.resolvedSubjectId()),
                                    "Targeted block mismatch: " + b.resolvedSubjectId());
                            require(b.perceivedObjects().stream().anyMatch(
                                            p -> p.objectKind() == PerceivedObjectKind.BLOCK
                                                    && moddedBlockId.equalsIgnoreCase(p.registryId())),
                                    "Missing BLOCK PerceivedObjectSnapshot");
                            blockBundleRef.set(b);
                        }));

                evidenceOps.put("targeted_entity", runWarmBench(
                        "evidence_22mod.targeted_entity", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What creature am I looking at? Is it hostile?", entityTurnCtx),
                        b -> {
                            require("minecraft:zombie".equalsIgnoreCase(b.resolvedSubjectId()),
                                    "Targeted entity mismatch: " + b.resolvedSubjectId());
                            require(b.perceivedObjects().stream().anyMatch(
                                            p -> p.objectKind() == PerceivedObjectKind.ENTITY),
                                    "Missing ENTITY PerceivedObjectSnapshot");
                        }));

                // (b.7) Exploration
                AtomicReference<KnowledgeEvidenceBundle> expBundleRef = new AtomicReference<>();
                evidenceOps.put("exploration", runWarmBench(
                        "evidence_22mod.exploration", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What biomes or structures have I explored so far?", blockTurnCtx),
                        b -> {
                            require(!b.explorationObservations().isEmpty(), "Expected exploration observations");
                            for (ExplorationObservation obs : b.explorationObservations()) {
                                require(obs.isPublic(), "Non-public exploration leaked");
                            }
                            expBundleRef.set(b);
                        }));

                // (b.8) Chest contents & Recipe diagnosis
                evidenceOps.put("chest_contents", runWarmBench(
                        "evidence_22mod.chest_contents", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "What useful items are in this chest?", chestTurnCtx),
                        b -> {
                            require("CHEST_CONTENTS".equals(b.queryKind()), "Expected CHEST_CONTENTS");
                            require(b.dataFreshness().status() == EvidenceStatus.VERIFIED_CURRENT,
                                    "Expected VERIFIED_CURRENT for live open chest");
                        }));

                evidenceOps.put("recipe_diagnosis", runWarmBench(
                        "evidence_22mod.recipe_diagnosis", warmup, iters, null,
                        () -> evidenceProvider.resolveEvidence(session, "Why isn't minecraft:shield crafting working?", blockTurnCtx),
                        b -> {
                            require("RECIPE_DIAGNOSIS".equals(b.queryKind()), "Expected RECIPE_DIAGNOSIS");
                            require(!b.recipes().isEmpty(), "Expected recipe in diagnosis");
                        }));

                out.put("perQuestionEvidence22Mod", evidenceOps);

                // (c) Off-thread planning (MEASURE ONLY, 0 external calls)
                require(!toolExecutor.isExternalRetrievalAvailable(),
                        "External retrieval must remain UNAVAILABLE");
                Map<String, Object> planningOps = new LinkedHashMap<>();

                planningOps.put("prepare_turn_passthrough", runWarmBench(
                        "planning_22mod.prepare_turn_passthrough", warmup, iters, null,
                        () -> planningService.preparePlanningTurn(
                                "hbench-22m-pt", session, "How do I craft minecraft:shield?",
                                blockTurnCtx, recipeBundleRef.get()),
                        b -> require(!b.planningActive(), "Expected passthrough")));

                planningOps.put("prepare_turn_open_ended", runWarmBench(
                        "planning_22mod.prepare_turn_open_ended", warmup, iters, null,
                        () -> planningService.preparePlanningTurn(
                                "hbench-22m-oe", session, "What should I do next with my tools and resources?",
                                blockTurnCtx, expBundleRef.get()),
                        b -> {
                            require(b.planningActive(), "Expected planningActive=true");
                            require(!b.activeEvidence().isEmpty(), "Expected activeEvidence");
                            require(!b.externalRetrievalAvailable(), "External must be unavailable");
                        }));

                PlanningToolExecutorPort.ExecutionContext execCtx = new PlanningToolExecutorPort.ExecutionContext(
                        session, blockTurnCtx, expBundleRef.get(), null, 0, 0,
                        PlanningToolExecutorPort.PlanningLoopConfig.defaults());

                Map<String, Object> toolOps = new LinkedHashMap<>();

                PlanningToolRequest rInspectTarget = new PlanningToolRequest(
                        "t1", PlanningToolRegistry.TOOL_INSPECT_TARGET, Map.of(), "hbench");
                toolOps.put("inspect_target", runWarmBench(
                        "planning_tool_22mod.inspect_target", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rInspectTarget, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_INSPECT_TARGET)));

                PlanningToolRequest rInspectHeld = new PlanningToolRequest(
                        "t2", PlanningToolRegistry.TOOL_INSPECT_HELD_ITEM, Map.of(), "hbench");
                toolOps.put("inspect_held_item", runWarmBench(
                        "planning_tool_22mod.inspect_held_item", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rInspectHeld, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_INSPECT_HELD_ITEM)));

                PlanningToolRequest rIdentifyMod = new PlanningToolRequest(
                        "t3", PlanningToolRegistry.TOOL_IDENTIFY_MOD, Map.of("query", moddedHeldId), "hbench");
                toolOps.put("identify_mod", runWarmBench(
                        "planning_tool_22mod.identify_mod", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rIdentifyMod, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_IDENTIFY_MOD)));

                PlanningToolRequest rQueryInv = new PlanningToolRequest(
                        "t4a", PlanningToolRegistry.TOOL_QUERY_INVENTORY, Map.of("item", "minecraft:iron_ingot"), "hbench");
                toolOps.put("query_inventory", runWarmBench(
                        "planning_tool_22mod.query_inventory", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rQueryInv, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_QUERY_INVENTORY)));

                PlanningToolRequest rQueryInvTag = new PlanningToolRequest(
                        "t4b", PlanningToolRegistry.TOOL_QUERY_INVENTORY, Map.of("item", "#" + largeTag), "hbench");
                toolOps.put("query_inventory_tag_large", runWarmBench(
                        "planning_tool_22mod.query_inventory_tag_large", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rQueryInvTag, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_QUERY_INVENTORY)));

                PlanningToolRequest rQueryRecipe = new PlanningToolRequest(
                        "t5", PlanningToolRegistry.TOOL_QUERY_RECIPE, Map.of("item", "minecraft:shield"), "hbench");
                toolOps.put("query_recipe", runWarmBench(
                        "planning_tool_22mod.query_recipe", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rQueryRecipe, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_QUERY_RECIPE)));

                // Cache-hit comparison immediately after Tool 5 without clearCaches
                toolOps.put("query_recipe_cached_hit", runWarmBench(
                        "planning_tool_22mod.query_recipe_cached_hit", warmup, iters, null,
                        () -> toolExecutor.executeTool(rQueryRecipe, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_QUERY_RECIPE)));

                PlanningToolRequest rQueryUses = new PlanningToolRequest(
                        "t6", PlanningToolRegistry.TOOL_QUERY_ITEM_USES, Map.of("item", "minecraft:iron_ingot"), "hbench");
                toolOps.put("query_item_uses", runWarmBench(
                        "planning_tool_22mod.query_item_uses", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rQueryUses, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_QUERY_ITEM_USES)));

                PlanningToolRequest rQueryObs = new PlanningToolRequest(
                        "t7", PlanningToolRegistry.TOOL_QUERY_OBSERVATIONS, Map.of(), "hbench");
                toolOps.put("query_observations", runWarmBench(
                        "planning_tool_22mod.query_observations", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rQueryObs, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_QUERY_OBSERVATIONS)));

                PlanningToolRequest rCrossMod = new PlanningToolRequest(
                        "t8", PlanningToolRegistry.TOOL_FIND_CROSS_MOD_LINKS, Map.of("item", "minecraft:iron_ingot"), "hbench");
                toolOps.put("find_cross_mod_links", runWarmBench(
                        "planning_tool_22mod.find_cross_mod_links", warmup, iters, toolExecutor::clearCaches,
                        () -> toolExecutor.executeTool(rCrossMod, execCtx, CancellationToken.NONE),
                        r -> verifyToolOk(r, PlanningToolRegistry.TOOL_FIND_CROSS_MOD_LINKS)));

                planningOps.put("localTools", toolOps);
                out.put("planning22ModMeasureOnly", planningOps);
                return out;
            }, workerExec).get(60, TimeUnit.SECONDS);

            writeProbeSection("offThreadEvidenceAndPlanning", offThreadResults);
            LOGGER.info("[HBENCH_MAIN_03] OK: off-thread 22-mod evidence + planning (8 local tools) completed");
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("hbenchMain03OffThreadEvidenceAndPlanning failed: " + ex);
        } finally {
            if (targetZombie != null) targetZombie.discard();
            workerExec.shutdownNow();
            knowledge.shutdown();
        }
    }

    // =========================================================================
    // Batch 4: Real /reload Hitch, Cache-Bust Proof, and Stale-Answer Window
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = 600, batch = "hbench_main_4_reload")
    public static void hbenchMain04RealReloadHitchAndStaleWindow(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledgeService = McRegistrationHooks.getOrCreateKnowledgeService();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(eventCapture != null, "Expected common GameEventCapture wired via McRegistrationHooks");

        final AtomicBoolean started = new AtomicBoolean(false);
        helper.onEachTick(() -> {
            if (started.get()) {
                return;
            }
            if (eventCapture.getLatestKnowledgeCapture().isEmpty() || !knowledgeService.getMetrics().indexReady()) {
                return;
            }
            started.set(true);
            runBatch4ReloadProbe(helper, server, knowledgeService, eventCapture);
        });
    }

    private static void runBatch4ReloadProbe(
            GameTestHelper helper,
            MinecraftServer server,
            LocalModpackKnowledgeService knowledgeService,
            GameEventCapture eventCapture) {
        PackRepository packRepo = server.getPackRepository();
        List<String> originalSelected = new ArrayList<>(packRepo.getSelectedIds());
        Path datapackRoot = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve("aria_hbench_main_probe_pack");
        ReloadEventObserver observer = new ReloadEventObserver();

        try {
            long settledGen = Math.max(1L, eventCapture.getKnowledgeGeneration());
            awaitGenerationAtLeast(knowledgeService, settledGen, 10_000L);
            helper.assertTrue(knowledgeService.getMetrics().indexReady(),
                    "Knowledge index must be ready prior to reload probe");

            Optional<RecipeRecord> preShield = findExactRecipe(knowledgeService, "minecraft:shield");
            helper.assertTrue(preShield.isPresent()
                            && recipeConsumesItem(preShield.get(), "minecraft:iron_ingot")
                            && !recipeConsumesItem(preShield.get(), "minecraft:copper_ingot"),
                    "Pre-reload minecraft:shield must consume iron_ingot");

            // Create temporary datapack overriding minecraft:shield -> copper + adding aria_hbench:probe_recipe
            deleteRecursivelyIfExists(datapackRoot);
            Files.createDirectories(datapackRoot.resolve("data/minecraft/recipe"));
            Files.createDirectories(datapackRoot.resolve("data/aria_hbench/recipe"));
            Files.writeString(
                    datapackRoot.resolve("pack.mcmeta"),
                    "{\"pack\":{\"pack_format\":48,\"description\":\"Aria Wave-2 Reload Probe Pack\"}}",
                    StandardCharsets.UTF_8);
            Files.writeString(
                    datapackRoot.resolve("data/minecraft/recipe/shield.json"),
                    """
                    {
                      "type": "minecraft:crafting_shaped",
                      "category": "equipment",
                      "pattern": ["SCS", "SSS", " S "],
                      "key": {
                        "C": { "item": "minecraft:copper_ingot" },
                        "S": { "item": "minecraft:stick" }
                      },
                      "result": { "id": "minecraft:shield", "count": 1 }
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
                      "result": { "id": "minecraft:torch", "count": 4 }
                    }
                    """,
                    StandardCharsets.UTF_8);

            packRepo.reload();
            String probePackId = "file/aria_hbench_main_probe_pack";
            helper.assertTrue(packRepo.getAvailableIds().contains(probePackId),
                    "PackRepository must discover probe datapack");
            List<String> withPack = new ArrayList<>(originalSelected);
            withPack.add(probePackId);

            NeoForge.EVENT_BUS.register(observer);

            Map<String, Object> loadResult = runObservedReload(
                    server, knowledgeService, eventCapture, observer,
                    withPack, "datapack_load_override_and_add", true, helper);

            Optional<RecipeRecord> postLoadShield = findExactRecipe(knowledgeService, "minecraft:shield");
            helper.assertTrue(postLoadShield.isPresent()
                            && postLoadShield.get().datapackModifiedOrAdded()
                            && postLoadShield.get().overridesVanilla()
                            && recipeConsumesItem(postLoadShield.get(), "minecraft:copper_ingot")
                            && !recipeConsumesItem(postLoadShield.get(), "minecraft:iron_ingot"),
                    "Post-load shield must be copper datapack override");
            helper.assertTrue(hasRecipeForOutput(knowledgeService, "minecraft:torch", "aria_hbench:probe_recipe"),
                    "Post-load aria_hbench:probe_recipe missing");

            // Phase 2: Removal rollback
            deleteRecursivelyIfExists(datapackRoot);
            packRepo.reload();
            Map<String, Object> removeResult = runObservedReload(
                    server, knowledgeService, eventCapture, observer,
                    originalSelected, "datapack_removal_rollback", false, helper);

            Optional<RecipeRecord> postRemoveShield = findExactRecipe(knowledgeService, "minecraft:shield");
            helper.assertTrue(postRemoveShield.isPresent()
                            && recipeConsumesItem(postRemoveShield.get(), "minecraft:iron_ingot")
                            && !recipeConsumesItem(postRemoveShield.get(), "minecraft:copper_ingot"),
                    "Restored shield must use iron_ingot");
            helper.assertTrue(!hasRecipeForOutput(knowledgeService, "minecraft:torch", "aria_hbench:probe_recipe"),
                    "Removed aria_hbench:probe_recipe still present");

            Map<String, Object> section = new LinkedHashMap<>();
            section.put("datapackLoad", loadResult);
            section.put("datapackRemoval", removeResult);
            writeProbeSection("realReloadHitchAndStaleWindow", section);

            LOGGER.info("[HBENCH_MAIN_04] OK: loadTotalMs={}, loadTagsBracketMs={}, loadCacheBusted={}, removeTotalMs={}",
                    ((Map<?, ?>) loadResult.get("reloadResourcesTotalServerBlock")).get("durationMs"),
                    ((Map<?, ?>) loadResult.get("tagsUpdatedEventServerBracket")).get("durationMs"),
                    loadResult.get("recipeObjectIdentityChangedAcrossReload"),
                    ((Map<?, ?>) removeResult.get("reloadResourcesTotalServerBlock")).get("durationMs"));
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("hbenchMain04RealReloadHitchAndStaleWindow failed: " + ex);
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

    // =========================================================================
    // Batch 5: Zero Model Calls on Ordinary Game Events + Positive Control
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = 400, batch = "hbench_main_5_zero_calls")
    public static void hbenchMain05ZeroModelCallsGuard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();

        HttpServer httpServer = null;
        ExecutorService httpExec = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "aria-hbench-zero-calls-http");
            t.setDaemon(true);
            return t;
        });
        AtomicInteger httpHits = new AtomicInteger(0);
        AtomicReference<byte[]> lastBody = new AtomicReference<>(new byte[0]);
        SessionCredentialStore credStore = new SessionCredentialStore();
        OpenAiCompatibleCloudProvider cloudProvider = null;
        AriaBridgeService bridge = null;
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaZeroCallPlayer"));
        String saveId = "hbench-zero-call-" + playerUuid.toString().substring(0, 8);
        SessionContext session = new SessionContext("hbench-sess-zero-call", saveId, playerUuid.toString());

        try {
            httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            httpServer.createContext("/v1/chat/completions", exchange -> {
                try {
                    httpHits.incrementAndGet();
                    byte[] body = exchange.getRequestBody().readAllBytes();
                    lastBody.set(body);
                    byte[] resp = ("{\"id\":\"hbench-pos\",\"model\":\"hbench-model\","
                            + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
                            + "\"content\":\"{\\\"dialogue\\\":\\\"你手里拿着铁剑。\\\",\\\"overhead_bubble\\\":\\\"铁剑\\\"}\"},"
                            + "\"finish_reason\":\"stop\"}],"
                            + "\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":14,\"total_tokens\":74}}")
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(200, resp.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(resp);
                    }
                } finally {
                    exchange.close();
                }
            });
            httpServer.setExecutor(httpExec);
            httpServer.start();

            String baseUrl = "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/v1";
            credStore.setSessionCredential(DUMMY_LOOPBACK_API_KEY, baseUrl);
            CloudProviderConfig cfg = new CloudProviderConfig(
                    CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "hbench-model", 10_000, 128);
            cloudProvider = new OpenAiCompatibleCloudProvider(() -> cfg, credStore);

            RuntimeKnowledgeCapture cap = RuntimeRegistryAndRecipeCapture.captureOnServerThread(server, 5001L);
            knowledge.updateFromCapture(cap);
            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService invService = new SaveScopedInventoryService(visibility);
            SaveScopedExplorationService expService = new SaveScopedExplorationService(visibility);
            DefaultExternalKnowledgeLookupService extLookup = new DefaultExternalKnowledgeLookupService();
            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                    knowledge, invService, visibility, null, extLookup, expService);
            DefaultPlanningToolExecutor toolExecutor = new DefaultPlanningToolExecutor(
                    knowledge, invService, expService, extLookup, visibility,
                    ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                    PlanningToolExecutorPort.PlanningLoopConfig.defaults());
            AdventurePlanningService planningService = new AdventurePlanningService(
                    knowledge, invService, visibility, new InMemoryPlanningMemoryStub(),
                    expService, extLookup, toolExecutor,
                    new RouteProposalAdmissionValidator(knowledge, invService, expService, visibility));

            player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD, 1));
            final TurnGameContextCapture liveCtx =
                    SnapshotCapture.captureTurnContextOnServerThread(player, session, knowledge);

            GameThreadBridge localBridge = new GameThreadBridge() {
                @Override
                public void runOnServerThread(Runnable task) {
                    if (task != null) task.run();
                }

                @Override
                public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(liveCtx);
                }

                @Override
                public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                    return GameThreadBridge.NO_OP.captureSnapshotAsync(s);
                }

                @Override
                public ApplyOutcome applyCompanionActionOnServerThread(
                        SessionContext s, AllowedActionType a, String r) {
                    return ApplyOutcome.APPLIED;
                }

                @Override
                public boolean summonOrCallCompanion(SessionContext s) {
                    return true;
                }

                @Override
                public void showOverheadBubbleOnCompanion(SessionContext s, String t, long d) {}

                @Override
                public boolean isSessionStillCurrent(SessionContext s) {
                    return session.equals(s);
                }
            };

            JavaTurnRuntime runtime = JavaTurnRuntime.forLiveCloud(cloudProvider, 10_000L);
            bridge = new AriaBridgeService(runtime, localBridge, Runnable::run);
            bridge.setTurnEvidenceProvider(evidenceProvider);
            bridge.setTurnPlanningProvider(planningService);
            bridge.onSessionStarted(session);

            // Wire isolated GameEventCapture to the SAME live-cloud bridge and fire ordinary events
            GameEventCapture events = new GameEventCapture(bridge);
            events.setInventoryAwarenessPort(invService);
            events.setExplorationObservationPort(expService);
            events.setModpackKnowledgePort(knowledge);
            IEventBus privateBus = BusBuilder.builder().build();
            events.register(privateBus);

            BlockPos chestPos = helper.absolutePos(new BlockPos(2, 2, 2));
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(chestPos);
            chestBe.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
            AbstractContainerMenu menu = ((MenuProvider) chestBe).createMenu(1, player.getInventory(), player);

            // Ordinary events: container open/close, block break, item pickup, 40 ticks, local controls, passive GameEvents
            privateBus.post(new PlayerContainerEvent.Open(player, menu));
            privateBus.post(new PlayerContainerEvent.Close(player, menu));
            privateBus.post(new BlockEvent.BreakEvent(level, chestPos.east(), Blocks.STONE.defaultBlockState(), player));
            ItemEntity pickupEnt = new ItemEntity(level, chestPos.getX(), chestPos.getY(), chestPos.getZ(), ItemStack.EMPTY);
            privateBus.post(new ItemEntityPickupEvent.Post(player, pickupEnt, new ItemStack(Items.DIAMOND, 1)));
            pickupEnt.discard();
            for (int t = 0; t < 40; t++) {
                privateBus.post(new ServerTickEvent.Post(() -> true, server));
            }
            bridge.issueLocalControl(AllowedActionType.FOLLOW);
            bridge.issueLocalControl(AllowedActionType.STAY);
            bridge.sendMessage("跟我来", false);
            bridge.sendMessage("留在这里", false);
            bridge.flushEventsAsync();
            Thread.sleep(60L);

            int passiveHits = httpHits.get();
            helper.assertTrue(passiveHits == 0,
                    "ZERO-MODEL-CALLS FAILED: ordinary events triggered " + passiveHits + " HTTP hits");

            // Positive control: 1 explicit player turn MUST trigger exactly 1 loopback HTTP hit
            CountDownLatch replyLatch = new CountDownLatch(1);
            AtomicReference<String> replyStatus = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse response) {
                    replyStatus.set(response == null ? "null" : response.status);
                    replyLatch.countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    replyStatus.set("error:" + errorCode + ":" + userMessage);
                    replyLatch.countDown();
                }

                @Override
                public void onPendingChanged(boolean pending, String activeRequestId) {}

                @Override
                public void onConnectionStateChanged(com.aria.companion.protocol.ConnectionState state, String detail) {}

                @Override
                public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}

                @Override
                public void onSessionChanged(SessionContext newSession) {}
            });

            String reqId = bridge.sendMessage("我现在拿着什么物品？", false);
            helper.assertTrue(!reqId.isEmpty(), "Expected positive-control turn requestId");
            helper.assertTrue(replyLatch.await(10, TimeUnit.SECONDS), "Positive-control turn timed out");
            int hitsAfterExplicitTurn = httpHits.get();
            byte[] capturedReqBody = lastBody.get();
            String bodyStr = new String(capturedReqBody, StandardCharsets.UTF_8);

            helper.assertTrue(hitsAfterExplicitTurn == 1,
                    "Expected exactly 1 HTTP hit after explicit turn, got " + hitsAfterExplicitTurn);
            helper.assertTrue(capturedReqBody.length > 0
                            && capturedReqBody.length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                    "Positive-control HTTP body size out of bounds: " + capturedReqBody.length);
            helper.assertTrue(!bodyStr.contains(DUMMY_LOOPBACK_API_KEY),
                    "API key leaked into outbound request body!");

            Map<String, Object> section = new LinkedHashMap<>();
            section.put("passed", passiveHits == 0 && hitsAfterExplicitTurn == 1);
            section.put("httpHitsOnOrdinaryGameEvents", passiveHits);
            section.put("httpHitsAfterOneExplicitPlayerTurn", hitsAfterExplicitTurn);
            section.put("positiveControlReplyStatus", replyStatus.get());
            section.put("positiveControlOutboundBodyBytes", capturedReqBody.length);
            section.put("maxRequestBytesCap", OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
            writeProbeSection("zeroModelCallsGuard", section);

            LOGGER.info("[HBENCH_MAIN_05] OK: passiveHits={}, positiveControlHits={}, bodyBytes={}",
                    passiveHits, hitsAfterExplicitTurn, capturedReqBody.length);
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("hbenchMain05ZeroModelCallsGuard failed: " + ex);
        } finally {
            if (bridge != null) bridge.shutdown();
            if (cloudProvider != null) cloudProvider.shutdown();
            knowledge.shutdown();
            credStore.clear();
            if (httpServer != null) httpServer.stop(0);
            httpExec.shutdownNow();
            AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).ifPresent(Entity::discard);
        }
    }

    // =========================================================================
    // Reload & Stale-Window Observer Helper
    // =========================================================================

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
        int shieldIdentityBefore = recipeIdentityHash(server, "minecraft:shield");

        observer.reset();
        AtomicBoolean armed = new AtomicBoolean(false);
        AtomicInteger captureCallbacks = new AtomicInteger(0);
        AtomicLong capturedGen = new AtomicLong(-1L);
        AtomicLong captureDispatchedNs = new AtomicLong(0L);
        AtomicReference<String> captureThreadName = new AtomicReference<>("");
        CountDownLatch reloadStartedLatch = new CountDownLatch(1);
        CountDownLatch dispatchLatch = new CountDownLatch(1);

        // Concurrent reader monitors BOTH pre-dispatch (during server-thread capture) AND async-rebuild window!
        AtomicBoolean preDispatchOldVerifiedObserved = new AtomicBoolean(false);
        AtomicInteger preDispatchPolls = new AtomicInteger(0);

        AtomicBoolean rebuildingWindowObserved = new AtomicBoolean(false);
        AtomicInteger rebuildingPolls = new AtomicInteger(0);
        AtomicInteger totalPostDispatchPolls = new AtomicInteger(0);
        AtomicLong firstReqGenDuringRebuild = new AtomicLong(-1L);
        AtomicLong firstPubGenDuringRebuild = new AtomicLong(-1L);
        AtomicLong firstCurGenDuringRebuild = new AtomicLong(-1L);
        AtomicReference<String> firstFreshnessStatusDuringRebuild = new AtomicReference<>("");
        AtomicReference<String> firstFreshnessReasonDuringRebuild = new AtomicReference<>("");
        AtomicBoolean oldShieldReturnedDuringRebuild = new AtomicBoolean(false);
        AtomicBoolean oldShieldReturnedAsVerifiedCurrentDuringRebuild = new AtomicBoolean(false);
        AtomicLong readerFreshNs = new AtomicLong(0L);
        AtomicLong readerFinalGen = new AtomicLong(-1L);

        Thread concurrentReader = new Thread(() -> {
            try {
                if (!reloadStartedLatch.await(15, TimeUnit.SECONDS)) {
                    return;
                }
                long deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                // Phase A: poll while reload/capture is executing BEFORE dispatchLatch counts down
                while (dispatchLatch.getCount() > 0 && System.nanoTime() < deadlineNs) {
                    ModpackKnowledgePort.RecipeQueryResult res =
                            knowledgeService.findRecipes("minecraft:shield", true, 8);
                    preDispatchPolls.incrementAndGet();
                    Optional<RecipeRecord> sh = extractExactRecipe(res.recipes(), "minecraft:shield");
                    if (sh.isPresent()
                            && res.freshness().status() == EvidenceStatus.VERIFIED_CURRENT
                            && hasExpectedOldIngredient(sh.get(), expectCopperAfterSwap)) {
                        preDispatchOldVerifiedObserved.set(true);
                    }
                    Thread.onSpinWait();
                }

                // Phase B: poll immediately after dispatch until publishedGeneration >= targetGen
                long targetGen = capturedGen.get();
                while (targetGen > 0 && System.nanoTime() < deadlineNs) {
                    long curGen = knowledgeService.currentGeneration();
                    long reqGen = knowledgeService.requestedGeneration();
                    long pubGen = knowledgeService.publishedGeneration();
                    ModpackKnowledgePort.RecipeQueryResult res =
                            knowledgeService.findRecipes("minecraft:shield", true, 8);
                    DataFreshness freshness = res.freshness();
                    totalPostDispatchPolls.incrementAndGet();

                    if (curGen >= targetGen && pubGen >= targetGen && knowledgeService.getMetrics().indexReady()) {
                        readerFreshNs.set(System.nanoTime());
                        readerFinalGen.set(curGen);
                        return;
                    }

                    rebuildingWindowObserved.set(true);
                    rebuildingPolls.incrementAndGet();
                    if (firstCurGenDuringRebuild.get() < 0L) {
                        firstCurGenDuringRebuild.set(curGen);
                        firstReqGenDuringRebuild.set(reqGen);
                        firstPubGenDuringRebuild.set(pubGen);
                        firstFreshnessStatusDuringRebuild.set(freshness.status().name());
                        firstFreshnessReasonDuringRebuild.set(freshness.unknownReason());
                    }
                    Optional<RecipeRecord> sh = extractExactRecipe(res.recipes(), "minecraft:shield");
                    if (sh.isPresent() && hasExpectedOldIngredient(sh.get(), expectCopperAfterSwap)) {
                        oldShieldReturnedDuringRebuild.set(true);
                        if (freshness.status() == EvidenceStatus.VERIFIED_CURRENT) {
                            oldShieldReturnedAsVerifiedCurrentDuringRebuild.set(true);
                        }
                    }
                    Thread.onSpinWait();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "aria-hbench-main-stale-reader");
        concurrentReader.setDaemon(true);
        concurrentReader.start();

        eventCapture.setKnowledgeCaptureListener(cap -> {
            if (!armed.get() || cap == null || cap.generation() <= eventGenBefore) {
                return;
            }
            long nowNs = System.nanoTime();
            if (captureCallbacks.incrementAndGet() == 1) {
                captureDispatchedNs.set(nowNs);
                capturedGen.set(cap.generation());
                captureThreadName.set(Thread.currentThread().getName());
                dispatchLatch.countDown();
            }
        });

        GcMemSnap beforeReload = GcMemSnap.take();
        armed.set(true);
        observer.arm();
        reloadStartedLatch.countDown();
        long reloadStartNs = System.nanoTime();
        CompletableFuture<Void> reloadFuture = server.reloadResources(targetPacks);
        server.managedBlock(reloadFuture::isDone);
        reloadFuture.join();
        long reloadJoinDoneNs = System.nanoTime();
        GcMemSnap afterReload = GcMemSnap.take();
        long ariaOwnCaptureNs = RuntimeRegistryAndRecipeCapture.lastCaptureDurationNs();
        com.aria.companion.game.recipe.RecipeCaptureContext.CaptureWorkStats reloadCaptureStats =
                RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats();
        observer.disarm();
        armed.set(false);
        eventCapture.setKnowledgeCaptureListener(null);

        int shieldIdentityAfter = recipeIdentityHash(server, "minecraft:shield");
        long targetGen = capturedGen.get();
        helper.assertTrue(targetGen > genBefore,
                phaseName + ": expected capturedGen > " + genBefore + ", got " + targetGen);

        // Immediately after reloadResources.join() returns on server thread, observe post-join window
        long postJoinStartNs = System.nanoTime();
        long postJoinFirstCurGen = -1L;
        long postJoinFirstReqGen = -1L;
        long postJoinFirstPubGen = -1L;
        String postJoinFirstFreshnessStatus = "";
        String postJoinFirstFreshnessReason = "";
        boolean postJoinFirstReturnedOldShield = false;
        boolean postJoinStaleObserved = false;
        int postJoinStalePolls = 0;
        int postJoinTotalPolls = 0;
        long postJoinFreshNs = postJoinStartNs;
        long postDeadlineNs = postJoinStartNs + TimeUnit.SECONDS.toNanos(10);

        while (System.nanoTime() < postDeadlineNs) {
            long curGen = knowledgeService.currentGeneration();
            long reqGen = knowledgeService.requestedGeneration();
            long pubGen = knowledgeService.publishedGeneration();
            ModpackKnowledgePort.RecipeQueryResult res =
                    knowledgeService.findRecipes("minecraft:shield", true, 8);
            Optional<RecipeRecord> sh = extractExactRecipe(res.recipes(), "minecraft:shield");
            boolean hasOld = sh.isPresent() && hasExpectedOldIngredient(sh.get(), expectCopperAfterSwap);
            if (postJoinTotalPolls == 0) {
                postJoinFirstCurGen = curGen;
                postJoinFirstReqGen = reqGen;
                postJoinFirstPubGen = pubGen;
                postJoinFirstFreshnessStatus = res.freshness().status().name();
                postJoinFirstFreshnessReason = res.freshness().unknownReason();
                postJoinFirstReturnedOldShield = hasOld;
            }
            postJoinTotalPolls++;
            if (curGen >= targetGen && pubGen >= targetGen && knowledgeService.getMetrics().indexReady()) {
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
                phaseName + ": async index did not settle at targetGen=" + targetGen);

        long reloadTotalNs = reloadJoinDoneNs - reloadStartNs;
        long tagsBracketNs = (observer.tagsLowestNs > 0 && observer.tagsHighestNs > 0)
                ? (observer.tagsLowestNs - observer.tagsHighestNs) : -1L;
        long tagsHighestToCaptureDoneNs = (captureDispatchedNs.get() > 0 && observer.tagsHighestNs > 0)
                ? (captureDispatchedNs.get() - observer.tagsHighestNs) : -1L;
        long datapackSyncBracketNs = (observer.datapackSyncLowestNs > 0 && observer.datapackSyncHighestNs > 0)
                ? (observer.datapackSyncLowestNs - observer.datapackSyncHighestNs) : -1L;
        long concurrentStaleNs = (readerFreshNs.get() > 0 && captureDispatchedNs.get() > 0)
                ? Math.max(0L, readerFreshNs.get() - captureDispatchedNs.get()) : -1L;
        long postJoinStaleNs = Math.max(0L, postJoinFreshNs - postJoinStartNs);
        long asyncFinishRelToJoinNs = (readerFreshNs.get() > 0)
                ? (readerFreshNs.get() - reloadJoinDoneNs) : 0L;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("phase", phaseName);
        out.put("generationBefore", genBefore);
        out.put("capturedGeneration", targetGen);
        out.put("generationAfterSwap", knowledgeService.currentGeneration());
        out.put("requestedGenerationAfterSwap", knowledgeService.requestedGeneration());
        out.put("publishedGenerationAfterSwap", knowledgeService.publishedGeneration());
        out.put("captureThreadName", captureThreadName.get());
        out.put("ariaCaptureInvocationCount", captureCallbacks.get());
        out.put("shieldRecipeIdentityHashBefore", shieldIdentityBefore);
        out.put("shieldRecipeIdentityHashAfter", shieldIdentityAfter);
        out.put("recipeObjectIdentityChangedAcrossReload",
                shieldIdentityBefore != 0 && shieldIdentityAfter != 0 && shieldIdentityBefore != shieldIdentityAfter);
        out.put("tagsUpdatedServerDataLoadEvents", observer.tagsEventCount.get());
        out.put("datapackSyncGlobalEvents", observer.datapackSyncEventCount.get());
        out.put("reloadResourcesTotalServerBlock", timingWithGc(reloadTotalNs, beforeReload, afterReload));
        out.put("tagsUpdatedEventServerBracket", timingNullable(tagsBracketNs));
        out.put("tagsHighestToAriaCaptureDispatch", timingNullable(tagsHighestToCaptureDoneNs));
        out.put("ariaOwnCaptureServerThread", timingNullable(ariaOwnCaptureNs));
        Map<String, Object> reloadStatsMap = new LinkedHashMap<>();
        reloadStatsMap.put("immutablePackCacheHits", reloadCaptureStats.immutablePackCacheHits());
        reloadStatsMap.put("immutablePackCacheStores", reloadCaptureStats.immutablePackCacheStores());
        reloadStatsMap.put("machineConfigProbeCalls", reloadCaptureStats.machineConfigProbeCalls());
        reloadStatsMap.put("tagAlternativeRegistryScans", reloadCaptureStats.tagAlternativeRegistryScans());
        reloadStatsMap.put("tagAlternativeCacheHits", reloadCaptureStats.tagAlternativeCacheHits());
        reloadStatsMap.put("provenanceUniquePacksSanitized", reloadCaptureStats.provenanceUniquePacksSanitized());
        out.put("ariaReloadCaptureWorkStats", reloadStatsMap);
        out.put("datapackSyncEventServerBracket", timingNullable(datapackSyncBracketNs));
        out.put("serviceReportedLastBuildDurationMs", knowledgeService.getMetrics().lastBuildDurationMs());

        Map<String, Object> preDispatch = new LinkedHashMap<>();
        preDispatch.put("pollsDuringServerReloadAndCapture", preDispatchPolls.get());
        preDispatch.put("oldShieldReturnedAsVerifiedCurrentBeforeDispatch", preDispatchOldVerifiedObserved.get());
        out.put("preDispatchWindow", preDispatch);

        Map<String, Object> concurrentWindow = new LinkedHashMap<>();
        concurrentWindow.put("rebuildingWindowObserved", rebuildingWindowObserved.get());
        concurrentWindow.put("rebuildingPollCount", rebuildingPolls.get());
        concurrentWindow.put("totalPostDispatchPollCount", totalPostDispatchPolls.get());
        concurrentWindow.put("firstCurrentGenerationDuringRebuild", firstCurGenDuringRebuild.get());
        concurrentWindow.put("firstRequestedGenerationDuringRebuild", firstReqGenDuringRebuild.get());
        concurrentWindow.put("firstPublishedGenerationDuringRebuild", firstPubGenDuringRebuild.get());
        concurrentWindow.put("firstFreshnessStatusDuringRebuild", firstFreshnessStatusDuringRebuild.get());
        concurrentWindow.put("firstFreshnessReasonDuringRebuild", firstFreshnessReasonDuringRebuild.get());
        concurrentWindow.put("oldShieldRecipeReturnedDuringAsyncBuild", oldShieldReturnedDuringRebuild.get());
        concurrentWindow.put("oldShieldReturnedAsVerifiedCurrentDuringAsyncBuild",
                oldShieldReturnedAsVerifiedCurrentDuringRebuild.get());
        concurrentWindow.put("finalGenerationObserved", readerFinalGen.get());
        concurrentWindow.putAll(timingNullable(concurrentStaleNs));
        out.put("concurrentReaderAsyncRebuildWindow", concurrentWindow);

        Map<String, Object> postJoinWindow = new LinkedHashMap<>();
        postJoinWindow.put("firstCurrentGenerationAfterReloadJoin", postJoinFirstCurGen);
        postJoinWindow.put("firstRequestedGenerationAfterReloadJoin", postJoinFirstReqGen);
        postJoinWindow.put("firstPublishedGenerationAfterReloadJoin", postJoinFirstPubGen);
        postJoinWindow.put("firstFreshnessStatusAfterReloadJoin", postJoinFirstFreshnessStatus);
        postJoinWindow.put("firstFreshnessReasonAfterReloadJoin", postJoinFirstFreshnessReason);
        postJoinWindow.put("firstPollReturnedOldShieldRecipe", postJoinFirstReturnedOldShield);
        postJoinWindow.put("staleObservedAfterReloadJoin", postJoinStaleObserved);
        postJoinWindow.put("stalePollCountAfterReloadJoin", postJoinStalePolls);
        postJoinWindow.put("totalPollCountAfterReloadJoin", postJoinTotalPolls);
        postJoinWindow.putAll(timingOnly(postJoinStaleNs));
        postJoinWindow.put("asyncSwapFinishedAfterReloadJoin", asyncFinishRelToJoinNs > 0L);
        postJoinWindow.put("asyncFinishRelativeToReloadJoinMs", round3(asyncFinishRelToJoinNs / 1_000_000.0));
        out.put("postReloadJoinWindow", postJoinWindow);
        return out;
    }

    // =========================================================================
    // Measurement, Retained Heap, Cache-Clear & Statistics Helpers
    // =========================================================================

    private record SampleMeasurement(
            long durationNs,
            long gcCountDelta,
            long gcTimeMsDelta,
            long threadAllocBytes,
            long heapUsedDeltaBytes,
            Object result) {}

    private record GcMemSnap(long gcCount, long gcTimeMs, long usedHeapBytes, long totalHeapBytes, long maxHeapBytes) {
        static GcMemSnap take() {
            long count = 0L;
            long timeMs = 0L;
            for (GarbageCollectorMXBean b : GC_BEANS) {
                long c = b.getCollectionCount();
                long t = b.getCollectionTime();
                if (c > 0L) count += c;
                if (t > 0L) timeMs += t;
            }
            Runtime rt = Runtime.getRuntime();
            long total = rt.totalMemory();
            return new GcMemSnap(count, timeMs, total - rt.freeMemory(), total, rt.maxMemory());
        }
    }

    private static SampleMeasurement measureOnce(Supplier<Object> action) {
        GcMemSnap before = GcMemSnap.take();
        long allocBefore = currentThreadAllocatedBytes();
        long t0 = System.nanoTime();
        Object result = action.get();
        long elapsedNs = System.nanoTime() - t0;
        long allocAfter = currentThreadAllocatedBytes();
        GcMemSnap after = GcMemSnap.take();
        long allocDelta = (allocBefore >= 0L && allocAfter >= 0L) ? Math.max(0L, allocAfter - allocBefore) : -1L;
        return new SampleMeasurement(
                elapsedNs,
                Math.max(0L, after.gcCount - before.gcCount),
                Math.max(0L, after.gcTimeMs - before.gcTimeMs),
                allocDelta,
                after.usedHeapBytes - before.usedHeapBytes,
                result);
    }

    private static <T> Map<String, Object> runWarmBench(
            String opName,
            int warmup,
            int iters,
            Runnable preHookOutsideTimer,
            Supplier<T> action,
            java.util.function.Consumer<T> verifier) {
        T lastWarmup = null;
        for (int w = 0; w < warmup; w++) {
            if (preHookOutsideTimer != null) preHookOutsideTimer.run();
            lastWarmup = action.get();
        }
        if (lastWarmup == null) {
            if (preHookOutsideTimer != null) preHookOutsideTimer.run();
            lastWarmup = action.get();
        }
        verifier.accept(lastWarmup);

        List<SampleMeasurement> samples = new ArrayList<>(iters);
        for (int i = 0; i < iters; i++) {
            if (preHookOutsideTimer != null) preHookOutsideTimer.run();
            GcMemSnap before = GcMemSnap.take();
            long allocBefore = currentThreadAllocatedBytes();
            long t0 = System.nanoTime();
            T res = action.get();
            long elapsedNs = System.nanoTime() - t0;
            long allocAfter = currentThreadAllocatedBytes();
            GcMemSnap after = GcMemSnap.take();
            verifier.accept(res);
            long allocDelta = (allocBefore >= 0L && allocAfter >= 0L) ? Math.max(0L, allocAfter - allocBefore) : -1L;
            samples.add(new SampleMeasurement(
                    elapsedNs,
                    Math.max(0L, after.gcCount - before.gcCount),
                    Math.max(0L, after.gcTimeMs - before.gcTimeMs),
                    allocDelta,
                    after.usedHeapBytes - before.usedHeapBytes,
                    null));
        }
        return summarizeSamples(opName, warmup, samples);
    }

    private static Map<String, Object> summarizeSamples(
            String opName, int warmupIters, List<SampleMeasurement> samples) {
        int n = samples.size();
        long[] ns = new long[n];
        List<Long> rawNs = new ArrayList<>(n);
        List<Double> rawMs = new ArrayList<>(n);
        List<Long> gcCounts = new ArrayList<>(n);
        List<Long> gcTimes = new ArrayList<>(n);
        List<Long> allocBytes = new ArrayList<>(n);
        List<Double> heapDeltaMiB = new ArrayList<>(n);

        long sumNs = 0L;
        long totalGcCount = 0L;
        long totalGcTimeMs = 0L;
        long allocSum = 0L;
        int allocValidCount = 0;

        for (int i = 0; i < n; i++) {
            SampleMeasurement s = samples.get(i);
            ns[i] = s.durationNs;
            sumNs += s.durationNs;
            rawNs.add(s.durationNs);
            rawMs.add(round4(s.durationNs / 1_000_000.0));
            gcCounts.add(s.gcCountDelta);
            gcTimes.add(s.gcTimeMsDelta);
            totalGcCount += s.gcCountDelta;
            totalGcTimeMs += s.gcTimeMsDelta;
            if (s.threadAllocBytes >= 0L) {
                allocBytes.add(s.threadAllocBytes);
                allocSum += s.threadAllocBytes;
                allocValidCount++;
            }
            heapDeltaMiB.add(round3(s.heapUsedDeltaBytes / (1024.0 * 1024.0)));
        }

        List<Long> sortedNs = new ArrayList<>(rawNs);
        Collections.sort(sortedNs);
        boolean lowSampleRawOnly = n < LOW_SAMPLE_P95_THRESHOLD;
        double minMs = sortedNs.get(0) / 1_000_000.0;
        double p50Ms = percentileR7(sortedNs, 0.50) / 1_000_000.0;
        Double p95Ms = lowSampleRawOnly ? null : percentileR7(sortedNs, 0.95) / 1_000_000.0;
        double maxMs = sortedNs.get(n - 1) / 1_000_000.0;
        double meanMs = (sumNs / (double) n) / 1_000_000.0;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("opName", opName);
        out.put("sampleCount", n);
        out.put("warmupIterations", warmupIters);
        out.put("lowSampleRawOnly", lowSampleRawOnly);
        out.put("minMs", round4(minMs));
        out.put("p50Ms", round4(p50Ms));
        out.put("p95Ms", p95Ms == null ? null : round4(p95Ms));
        out.put("maxMs", round4(maxMs));
        out.put("meanMs", round4(meanMs));
        out.put("gcTotalCount", totalGcCount);
        out.put("gcTotalTimeMs", totalGcTimeMs);
        out.put("rawSamplesMs", rawMs);
        out.put("rawSamplesNs", rawNs);
        out.put("heapUsedDeltaMiBPerSample", heapDeltaMiB);
        if (allocValidCount == n && n > 0) {
            List<Long> sortedAlloc = new ArrayList<>(allocBytes);
            Collections.sort(sortedAlloc);
            out.put("threadAllocBytesMean", Math.round(allocSum / (double) n));
            out.put("threadAllocBytesP50", Math.round(percentileR7(sortedAlloc, 0.50)));
            out.put("threadAllocBytesP95", lowSampleRawOnly ? null : Math.round(percentileR7(sortedAlloc, 0.95)));
            out.put("threadAllocBytesMax", sortedAlloc.get(n - 1));
            out.put("threadAllocMiBMean", round4((allocSum / (double) n) / (1024.0 * 1024.0)));
        }
        return out;
    }

    private static double percentileR7(List<Long> sorted, double q) {
        int n = sorted.size();
        if (n == 1) return sorted.get(0);
        double pos = (n - 1) * q;
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        if (lo == hi) return sorted.get(lo);
        double frac = pos - lo;
        return sorted.get(lo) + frac * (sorted.get(hi) - sorted.get(lo));
    }

    private static Map<String, Object> measureRetainedHeap22Mod(
            GameTestHelper helper, RuntimeKnowledgeCapture capture, int trials) throws Exception {
        List<Map<String, Object>> trialRows = new ArrayList<>();
        List<Long> bytesList = new ArrayList<>();
        for (int t = 0; t < trials; t++) {
            long before = settleAndReadUsedHeapBytes();
            LocalModpackKnowledgeService live = new LocalModpackKnowledgeService();
            try {
                live.updateFromCapture(capture);
                ModpackKnowledgePort.KnowledgeMetrics m = live.getMetrics();
                verify22ModIndexMetrics(helper, capture, m);
                long after = settleAndReadUsedHeapBytes();
                RETAINED_HEAP_SINK ^= live.currentGeneration() + m.indexedItemCount() + m.indexedRecipeCount();
                long signed = after - before;
                long clamped = Math.max(0L, signed);
                bytesList.add(clamped);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("trialIndex", t);
                row.put("heapBeforeBytes", before);
                row.put("heapAfterBytes", after);
                row.put("signedDeltaBytes", signed);
                row.put("retainedHeapBytes", clamped);
                row.put("retainedHeapMiB", round3(clamped / (1024.0 * 1024.0)));
                trialRows.add(row);
            } finally {
                live.shutdown();
            }
            live = null;
            settleAndReadUsedHeapBytes();
        }
        Collections.sort(bytesList);
        long medianBytes = bytesList.get(bytesList.size() / 2);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("method", "gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before/after holding live LocalModpackKnowledgeService)");
        out.put("trialCount", trials);
        out.put("indexedItems", capture.registeredItems().size());
        out.put("indexedRecipes", capture.loadedRecipes().size());
        out.put("indexedTags", capture.tagToItemIds().size());
        out.put("trials", trialRows);
        out.put("medianRetainedHeapBytes", medianBytes);
        out.put("medianRetainedHeapMiB", round3(medianBytes / (1024.0 * 1024.0)));
        out.put("minRetainedHeapMiB", round3(bytesList.get(0) / (1024.0 * 1024.0)));
        out.put("maxRetainedHeapMiB", round3(bytesList.get(bytesList.size() - 1) / (1024.0 * 1024.0)));
        return out;
    }

    private static long settleAndReadUsedHeapBytes() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(20L);
        }
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    private static Map<String, Object> clearRecipeCachesForColdMeasurement() {
        Map<String, Object> info = new LinkedHashMap<>();
        boolean clearedRecordCache = false;
        boolean clearedMemoCache = false;
        boolean clearedImmutablePackCache = false;
        boolean clearedImmutableProvCache = false;
        int recordCacheSizeBefore = -1;
        int memoCacheSizeBefore = -1;
        int immutablePackCacheSizeBefore = -1;
        int immutableProvCacheSizeBefore = -1;
        try {
            Field f = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("RECIPE_RECORD_CACHE");
            f.setAccessible(true);
            Object mapObj = f.get(null);
            if (mapObj instanceof Map<?, ?> m) {
                synchronized (m) {
                    recordCacheSizeBefore = m.size();
                    m.clear();
                    clearedRecordCache = true;
                }
            }
        } catch (Throwable ex) {
            info.put("recordCacheClearError", ex.toString());
        }
        try {
            Field f = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("IMMUTABLE_PACK_RECIPE_CACHE");
            f.setAccessible(true);
            Object mapObj = f.get(null);
            if (mapObj instanceof Map<?, ?> m) {
                synchronized (m) {
                    immutablePackCacheSizeBefore = m.size();
                    m.clear();
                    clearedImmutablePackCache = true;
                }
            }
        } catch (Throwable ex) {
            info.put("immutablePackCacheClearError", ex.toString());
        }
        try {
            Field f = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("IMMUTABLE_PACK_PROVENANCE_CACHE");
            f.setAccessible(true);
            Object mapObj = f.get(null);
            if (mapObj instanceof Map<?, ?> m) {
                synchronized (m) {
                    immutableProvCacheSizeBefore = m.size();
                    m.clear();
                    clearedImmutableProvCache = true;
                }
            }
        } catch (Throwable ex) {
            info.put("immutableProvCacheClearError", ex.toString());
        }
        try {
            Field f = BoundedRecipeCodecExtractor.class.getDeclaredField("MEMO_CACHE");
            f.setAccessible(true);
            Object mapObj = f.get(null);
            if (mapObj instanceof Map<?, ?> m) {
                synchronized (m) {
                    memoCacheSizeBefore = m.size();
                    m.clear();
                    clearedMemoCache = true;
                }
            }
        } catch (Throwable ex) {
            info.put("memoCacheClearError", ex.toString());
        }
        info.put("recipeRecordCacheCleared", clearedRecordCache);
        info.put("recipeRecordCacheSizeBeforeClear", recordCacheSizeBefore);
        info.put("immutablePackCacheCleared", clearedImmutablePackCache);
        info.put("immutablePackCacheSizeBeforeClear", immutablePackCacheSizeBefore);
        info.put("immutablePackProvenanceCacheCleared", clearedImmutableProvCache);
        info.put("immutablePackProvenanceCacheSizeBeforeClear", immutableProvCacheSizeBefore);
        info.put("codecMemoCacheCleared", clearedMemoCache);
        info.put("codecMemoCacheSizeBeforeClear", memoCacheSizeBefore);
        return info;
    }

    private static Map<String, Object> clearAllCachesIncludingItemMetaForColdMeasurement() {
        Map<String, Object> info = clearRecipeCachesForColdMeasurement();
        boolean clearedItemMeta = false;
        try {
            Field lockField = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("ITEM_CACHE_LOCK");
            lockField.setAccessible(true);
            Object lock = lockField.get(null);
            Field metaField = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("itemMetaCache");
            metaField.setAccessible(true);
            Field sortedField = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("sortedItemsCache");
            sortedField.setAccessible(true);
            synchronized (lock) {
                metaField.set(null, null);
                sortedField.set(null, null);
                clearedItemMeta = true;
            }
        } catch (Throwable ex) {
            info.put("itemMetaCacheClearError", ex.toString());
        }
        info.put("itemMetaCacheCleared", clearedItemMeta);
        return info;
    }

    private static ThreadMXBean resolveAllocThreadMxBean() {
        try {
            java.lang.management.ThreadMXBean mx = ManagementFactory.getThreadMXBean();
            if (mx instanceof ThreadMXBean sunMx && sunMx.isThreadAllocatedMemorySupported()) {
                if (!sunMx.isThreadAllocatedMemoryEnabled()) {
                    sunMx.setThreadAllocatedMemoryEnabled(true);
                }
                return sunMx;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static long currentThreadAllocatedBytes() {
        if (ALLOC_THREAD_MX == null) return -1L;
        try {
            return ALLOC_THREAD_MX.getCurrentThreadAllocatedBytes();
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    // =========================================================================
    // World, Fixture & Assertion Helpers
    // =========================================================================

    private static void verify22ModIndexMetrics(
            GameTestHelper helper, RuntimeKnowledgeCapture cap, ModpackKnowledgePort.KnowledgeMetrics m) {
        helper.assertTrue(m.indexReady(), "22-mod index must be ready");
        helper.assertTrue(m.generation() == cap.generation(), "Generation mismatch");
        helper.assertTrue(m.indexedItemCount() == cap.registeredItems().size(), "Item count mismatch");
        helper.assertTrue(m.indexedRecipeCount() == cap.loadedRecipes().size(), "Recipe count mismatch");
    }

    private static Map<String, Object> buildCountsMap(
            ModpackKnowledgePort.KnowledgeMetrics m, RuntimeKnowledgeCapture cap) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("items", m.indexedItemCount());
        map.put("tags", m.indexedTagCount());
        map.put("recipes", m.indexedRecipeCount());
        map.put("supported", m.supportedRecipeCount());
        map.put("partial", m.partialRecipeCount());
        map.put("unsupported", m.unsupportedRecipeCount());
        map.put("installedMods", cap.installedMods().size());
        return map;
    }

    private static void verifyTurnCtxModdedBlock(
            GameTestHelper helper, TurnGameContextCapture ctx, String expectedBlockId) {
        helper.assertTrue(ctx != null && ctx.heldItemPerception() != null && ctx.heldItemPerception().isValidTarget(),
                "Expected valid heldItemPerception");
        helper.assertTrue("block".equals(ctx.targetKind()) && expectedBlockId.equals(ctx.targetId()),
                "Expected target block=" + expectedBlockId + ", got " + ctx.targetKind() + "/" + ctx.targetId());
        helper.assertTrue(ctx.targetedObjectPerception() != null
                        && ctx.targetedObjectPerception().objectKind() == PerceivedObjectKind.BLOCK
                        && expectedBlockId.equals(ctx.targetedObjectPerception().registryId()),
                "Expected valid BLOCK targetedObjectPerception");
        helper.assertTrue(!ctx.currentBiomeId().isBlank(), "Expected non-blank currentBiomeId");
    }

    private static void verifyTurnCtxEntity(GameTestHelper helper, TurnGameContextCapture ctx) {
        helper.assertTrue(ctx != null && "entity".equals(ctx.targetKind()),
                "Expected entity targetKind, got " + (ctx == null ? "null" : ctx.targetKind()));
        helper.assertTrue(ctx.targetedObjectPerception() != null
                        && ctx.targetedObjectPerception().objectKind() == PerceivedObjectKind.ENTITY,
                "Expected valid ENTITY targetedObjectPerception");
    }

    private static void verifyToolOk(PlanningToolResult res, String expectedTool) {
        require(res != null && expectedTool.equals(res.toolName()),
                "Tool mismatch: expected " + expectedTool + ", got " + res);
        require(!res.externalCall(), expectedTool + " unexpectedly made external call");
        require(res.success() && PlanningToolRegistry.STATUS_OK.equals(res.statusCode()),
                expectedTool + " failed: " + res.statusCode() + " " + res.summary());
        require(!res.addedLocalEvidence().isEmpty(), expectedTool + " returned empty evidence");
    }

    private static void require(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("HBenchmarkMain assertion failed: " + msg);
        }
    }

    private static void clearSightline(ServerLevel level, BlockPos standPos, BlockPos targetPos) {
        for (int dx = 0; dx <= (targetPos.getX() - standPos.getX()); dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                level.setBlock(standPos.offset(dx, dy, 0), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    private static void aimPlayerAtPositiveX(ServerPlayer player, BlockPos standPos) {
        player.setPos(
                standPos.getX() + 0.5,
                standPos.getY() + 0.5 - player.getEyeHeight(),
                standPos.getZ() + 0.5);
        player.setYRot(-90.0f);
        player.setYHeadRot(-90.0f);
        player.setXRot(0.0f);
    }

    private static List<BlockPos> collectLoadedMovePositions(ServerLevel level, BlockPos origin, int targetCount) {
        List<BlockPos> positions = new ArrayList<>();
        for (int dz = 0; dz <= 48 && positions.size() < targetCount; dz += 4) {
            for (int dx = 0; dx <= 48 && positions.size() < targetCount; dx += 4) {
                BlockPos p = origin.offset(dx, 0, dz);
                if (level.isInWorldBounds(p) && level.isLoaded(p)
                        && level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null) {
                    positions.add(p);
                }
            }
        }
        return positions;
    }

    private static void populateRealisticCarriedInventory(ServerPlayer player, Item moddedHeld) {
        ItemStack[] stacks = new ItemStack[] {
                new ItemStack(Items.IRON_INGOT, 12),
                new ItemStack(Items.OAK_PLANKS, 32),
                new ItemStack(Items.STICK, 16),
                new ItemStack(Items.COPPER_INGOT, 18),
                new ItemStack(Items.COAL, 24),
                new ItemStack(Items.COBBLESTONE, 64),
                new ItemStack(Items.TORCH, 32),
                new ItemStack(Items.BREAD, 16),
                new ItemStack(Items.IRON_PICKAXE, 1),
                new ItemStack(Items.WATER_BUCKET, 1),
                new ItemStack(Items.REDSTONE, 16),
                new ItemStack(Items.GOLD_INGOT, 6),
                new ItemStack(Items.DIAMOND, 3),
                new ItemStack(Items.LEATHER, 8),
                new ItemStack(Items.STRING, 12),
                new ItemStack(Items.ENDER_PEARL, 2),
                new ItemStack(moddedHeld, 1)
        };
        for (int i = 0; i < stacks.length; i++) {
            player.getInventory().setItem(i + 1, stacks[i]);
        }
    }

    private static Item findFirstItemForNamespace(List<String> preferredIds, String fallbackNamespace) {
        for (String id : preferredIds) {
            ResourceLocation rl = ResourceLocation.parse(id);
            if (BuiltInRegistries.ITEM.containsKey(rl)) {
                Item item = BuiltInRegistries.ITEM.get(rl);
                if (item != Items.AIR) return item;
            }
        }
        for (ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
            if (fallbackNamespace.equals(key.getNamespace())) {
                Item item = BuiltInRegistries.ITEM.get(key);
                if (item != Items.AIR) return item;
            }
        }
        return null;
    }

    private static Block findFirstBlockForNamespace(List<String> preferredIds, String fallbackNamespace) {
        for (String id : preferredIds) {
            ResourceLocation rl = ResourceLocation.parse(id);
            if (BuiltInRegistries.BLOCK.containsKey(rl)) {
                Block block = BuiltInRegistries.BLOCK.get(rl);
                if (block != Blocks.AIR) return block;
            }
        }
        for (ResourceLocation key : BuiltInRegistries.BLOCK.keySet()) {
            if (fallbackNamespace.equals(key.getNamespace())) {
                Block block = BuiltInRegistries.BLOCK.get(key);
                if (block != Blocks.AIR) return block;
            }
        }
        return null;
    }

    private static String selectLargest22ModTag(RuntimeKnowledgeCapture cap, String preferredTag) {
        List<String> pref = cap.tagToItemIds().get(preferredTag);
        if (pref != null && pref.size() >= 129) {
            return preferredTag;
        }
        String bestTag = preferredTag;
        int bestSize = pref == null ? 0 : pref.size();
        for (Map.Entry<String, List<String>> e : cap.tagToItemIds().entrySet()) {
            if (e.getValue().size() > bestSize) {
                bestSize = e.getValue().size();
                bestTag = e.getKey();
            }
        }
        return bestTag;
    }

    private static String findModdedRecipeOutput(
            LocalModpackKnowledgeService knowledge, List<String> candidates) {
        for (String c : candidates) {
            if (!knowledge.findRecipes(c, true, 2).recipes().isEmpty()) {
                return c;
            }
        }
        return "";
    }

    private static int recipeIdentityHash(MinecraftServer server, String recipeId) {
        try {
            ResourceLocation rl = ResourceLocation.parse(recipeId);
            Optional<RecipeHolder<?>> opt = server.getRecipeManager().byKey(rl);
            return opt.map(h -> System.identityHashCode(h.value())).orElse(0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Optional<RecipeRecord> findExactRecipe(
            LocalModpackKnowledgeService service, String recipeId) {
        ModpackKnowledgePort.RecipeQueryResult res = service.findRecipes(recipeId, true, 16);
        return extractExactRecipe(res.recipes(), recipeId);
    }

    private static Optional<RecipeRecord> extractExactRecipe(List<RecipeRecord> recipes, String recipeId) {
        for (RecipeRecord r : recipes) {
            if (recipeId.equals(r.recipeId())) {
                return Optional.of(r);
            }
        }
        return Optional.empty();
    }

    private static boolean hasRecipeForOutput(
            LocalModpackKnowledgeService service, String outputId, String recipeId) {
        for (RecipeRecord r : service.findRecipes(outputId, true, 64).recipes()) {
            if (recipeId.equals(r.recipeId())) return true;
        }
        return false;
    }

    private static boolean recipeConsumesItem(RecipeRecord recipe, String itemId) {
        for (RecipeIngredientSpec spec : recipe.inputs()) {
            for (IngredientAlternative alt : spec.alternatives()) {
                if (itemId.equals(alt.itemId())) return true;
            }
        }
        return false;
    }

    private static boolean hasExpectedOldIngredient(RecipeRecord shield, boolean expectCopperAfterSwap) {
        return expectCopperAfterSwap
                ? recipeConsumesItem(shield, "minecraft:iron_ingot")
                : recipeConsumesItem(shield, "minecraft:copper_ingot");
    }

    private static void awaitGenerationAtLeast(
            LocalModpackKnowledgeService service, long targetGen, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (service.currentGeneration() >= targetGen && service.getMetrics().indexReady()) {
                return;
            }
            Thread.sleep(10L);
        }
    }

    private static void deleteRecursivelyIfExists(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    // =========================================================================
    // Probe JSON Writer & Timing Formatters
    // =========================================================================

    private static synchronized void writeProbeSection(String key, Map<String, Object> sectionData) {
        if (REPORT_ROOT.isEmpty()) {
            REPORT_ROOT.put("schemaVersion", SCHEMA_VERSION);
            REPORT_ROOT.put("generatedAtUtc", Instant.now().toString());
            REPORT_ROOT.put("environment", collectEnvironmentInfo());
            REPORT_ROOT.put("sections", new LinkedHashMap<String, Object>());
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> sections = (Map<String, Object>) REPORT_ROOT.get("sections");
        sections.put(key, sectionData);

        Path outPath = resolveProbeOutPath();
        try {
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, PRETTY_GSON.toJson(REPORT_ROOT), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            LOGGER.warn("Failed to write H-Benchmark main probe JSON to {}: {}", outPath, ex.getMessage());
        }
    }

    private static Path resolveProbeOutPath() {
        String envOut = System.getenv("ARIA_HBENCH_PROBE_OUT");
        if (envOut != null && !envOut.isBlank()) {
            return Path.of(envOut.trim());
        }
        return Path.of(System.getProperty("java.io.tmpdir"), "aria_hbench_main_probe.json");
    }

    private static Map<String, Object> collectEnvironmentInfo() {
        RuntimeMXBean rtMx = ManagementFactory.getRuntimeMXBean();
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("jvmPid", ProcessHandle.current().pid());
        env.put("javaVersion", System.getProperty("java.version", ""));
        env.put("javaRuntimeVersion", System.getProperty("java.runtime.version", ""));
        env.put("javaVendor", System.getProperty("java.vendor", ""));
        env.put("osName", System.getProperty("os.name", ""));
        env.put("osArch", System.getProperty("os.arch", ""));
        env.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        env.put("heapMaxMiB", round3(Runtime.getRuntime().maxMemory() / (1024.0 * 1024.0)));
        env.put("jvmInputArguments", rtMx.getInputArguments());
        env.put("loadedFmlModCount", ModList.get() == null ? -1 : ModList.get().size());
        return env;
    }

    private static Map<String, Object> timingOnly(long ns) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("durationNs", ns);
        m.put("durationUs", round3(ns / 1_000.0));
        m.put("durationMs", round4(ns / 1_000_000.0));
        return m;
    }

    private static Map<String, Object> timingNullable(long ns) {
        if (ns < 0L) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("durationNs", null);
            m.put("durationUs", null);
            m.put("durationMs", null);
            return m;
        }
        return timingOnly(ns);
    }

    private static Map<String, Object> timingWithGc(long ns, GcMemSnap before, GcMemSnap after) {
        Map<String, Object> m = timingOnly(ns);
        m.put("gcCountDelta", Math.max(0L, after.gcCount - before.gcCount));
        m.put("gcTimeMsDelta", Math.max(0L, after.gcTimeMs - before.gcTimeMs));
        m.put("heapUsedBeforeMiB", round3(before.usedHeapBytes / (1024.0 * 1024.0)));
        m.put("heapUsedAfterMiB", round3(after.usedHeapBytes / (1024.0 * 1024.0)));
        m.put("heapUsedDeltaMiB", round3((after.usedHeapBytes - before.usedHeapBytes) / (1024.0 * 1024.0)));
        return m;
    }

    private static double round3(double v) {
        return Math.round(v * 1_000.0) / 1_000.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }

    // =========================================================================
    // Reload Event Observer & In-Memory PlanningMemoryPort Stub
    // =========================================================================

    private static final class ReloadEventObserver {
        final AtomicBoolean armed = new AtomicBoolean(false);
        final AtomicInteger tagsEventCount = new AtomicInteger(0);
        final AtomicInteger datapackSyncEventCount = new AtomicInteger(0);
        volatile long tagsHighestNs = -1L;
        volatile long tagsLowestNs = -1L;
        volatile long datapackSyncHighestNs = -1L;
        volatile long datapackSyncLowestNs = -1L;

        void reset() {
            armed.set(false);
            tagsEventCount.set(0);
            datapackSyncEventCount.set(0);
            tagsHighestNs = -1L;
            tagsLowestNs = -1L;
            datapackSyncHighestNs = -1L;
            datapackSyncLowestNs = -1L;
        }

        void arm() {
            armed.set(true);
        }

        void disarm() {
            armed.set(false);
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onTagsHighest(TagsUpdatedEvent event) {
            if (armed.get() && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                tagsEventCount.incrementAndGet();
                if (tagsHighestNs < 0L) tagsHighestNs = System.nanoTime();
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onTagsLowest(TagsUpdatedEvent event) {
            if (armed.get() && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                tagsLowestNs = System.nanoTime();
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onDatapackSyncHighest(OnDatapackSyncEvent event) {
            if (armed.get() && event.getPlayer() == null) {
                datapackSyncEventCount.incrementAndGet();
                if (datapackSyncHighestNs < 0L) datapackSyncHighestNs = System.nanoTime();
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onDatapackSyncLowest(OnDatapackSyncEvent event) {
            if (armed.get() && event.getPlayer() == null) {
                datapackSyncLowestNs = System.nanoTime();
            }
        }
    }

    private static final class InMemoryPlanningMemoryStub implements PlanningMemoryPort {
        private final Map<String, SessionProposalState> proposalsByScope = new HashMap<>();
        private final Map<String, HomeCoordinate> homeByScope = new HashMap<>();

        private static String scopeKey(SessionContext s) {
            return s == null ? "" : s.saveId() + "|" + s.playerUuid();
        }

        @Override
        public SavePlayerPlanningSnapshot loadSnapshot(SessionContext session) {
            if (session == null) {
                return new SavePlayerPlanningSnapshot(
                        "", "", PlayerPreferenceProfile.empty("aria"), List.of(), null, null, false, "");
            }
            String key = scopeKey(session);
            return new SavePlayerPlanningSnapshot(
                    session.saveId(),
                    session.playerUuid(),
                    PlayerPreferenceProfile.empty("aria"),
                    List.of(),
                    proposalsByScope.get(key),
                    homeByScope.get(key),
                    false,
                    "");
        }

        @Override
        public Optional<SessionProposalState> getSessionProposals(SessionContext session) {
            return Optional.ofNullable(proposalsByScope.get(scopeKey(session)));
        }

        @Override
        public void recordSessionProposals(SessionContext session, SessionProposalState proposals) {
            if (session != null && proposals != null) {
                proposalsByScope.put(scopeKey(session), proposals);
            }
        }

        @Override
        public void clearSessionProposals(SessionContext session) {
            proposalsByScope.remove(scopeKey(session));
        }

        @Override
        public SelectionResolution resolvePlayerSelection(
                SessionContext session, String playerMessage, String explicitRouteIdOrNull) {
            return SelectionResolution.noActiveProposals();
        }

        @Override
        public MemoryMutationOutcome applyGuardedMutation(
                SessionContext session, PendingMemoryMutation mutation, boolean turnStillCurrentAndUninterrupted) {
            return MemoryMutationOutcome.rejected("hbench_read_only_stub");
        }

        @Override
        public void onSessionEnded(SessionContext session) {
            proposalsByScope.remove(scopeKey(session));
        }

        @Override
        public Optional<HomeCoordinate> getHome(SessionContext session) {
            return Optional.ofNullable(homeByScope.get(scopeKey(session)));
        }

        @Override
        public void setHome(SessionContext session, HomeCoordinate home) {
            if (session != null && home != null) {
                homeByScope.put(scopeKey(session), home);
            }
        }
    }
}
