package com.aria.companion.tools;

import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackInspectionPort.DimensionInfo;
import com.aria.companion.protocol.ModpackInspectionPort.EntityInfo;
import com.aria.companion.protocol.ModpackInspectionPort.ModSummary;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackIdentity;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackOverview;
import com.aria.companion.protocol.ModpackInspectionPort.Page;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Pure-Java bounded, local, read-only item &amp; recipe knowledge engine implementing {@link ModpackKnowledgePort}.
 * Builds thread-safe inverted indexes from immutable {@link RuntimeKnowledgeCapture} snapshots with
 * atomic snapshot swaps and generation-safe invalidation on datapack reloads.
 *
 * <p>Zero {@code net.minecraft.*} imports, zero network calls, and zero Python/Node dependencies.
 * Modded machine recipes with non-standard types or custom mechanics are never misrepresented as
 * fully understood: unsupported fluid, gas, energy, multiblock, and machine-specific mechanics are
 * surfaced explicitly.
 */
public final class LocalModpackKnowledgeService implements ModpackKnowledgePort {
    private static final int HARD_MAX_ITEM_RESULTS = 64;
    private static final int HARD_MAX_RECIPE_RESULTS = 64;
    private static final int HARD_MAX_USAGE_RESULTS = 64;
    private static final int HARD_MAX_TAG_MEMBERS = 128;
    private static final Set<String> PLATFORM_MOD_IDS = Set.of("minecraft", "neoforge", "aria");
    private static final Comparator<DimensionInfo> DIMENSION_ORDER = Comparator
            .comparing((DimensionInfo d) -> !"minecraft".equals(d.namespace()))
            .thenComparing(DimensionInfo::dimensionId);
    private static final Comparator<ModSummary> MOD_CONTENT_ORDER = Comparator
            .comparingInt(ModSummary::contentScore).reversed()
            .thenComparing(ModSummary::modId);

    private static final Set<String> STANDARD_RECIPE_TYPES = Set.of(
            "minecraft:crafting",
            "minecraft:crafting_shaped",
            "minecraft:crafting_shapeless",
            "minecraft:smelting",
            "minecraft:blasting",
            "minecraft:smoking",
            "minecraft:campfire_cooking",
            "minecraft:stonecutting",
            "minecraft:smithing",
            "minecraft:smithing_transform",
            "minecraft:smithing_trim");

    private static final Map<String, List<String>> KNOWN_MACHINE_TO_RECIPE_TYPES = buildKnownMachineMap();

    private static Map<String, List<String>> buildKnownMachineMap() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        // Create machines
        map.put("create:mechanical_mixer", List.of("create:mixing"));
        map.put("mechanical mixer", List.of("create:mixing"));
        map.put("动力搅拌器", List.of("create:mixing"));
        map.put("搅拌器", List.of("create:mixing"));
        map.put("create:basin", List.of("create:mixing", "create:compacting"));
        map.put("工作盆", List.of("create:mixing", "create:compacting"));
        map.put("create:blaze_burner", List.of("create:mixing", "create:compacting"));
        map.put("烈焰人燃烧室", List.of("create:mixing", "create:compacting"));
        map.put("create:mechanical_press", List.of("create:pressing", "create:compacting"));
        map.put("mechanical press", List.of("create:pressing", "create:compacting"));
        map.put("动力压路机", List.of("create:pressing", "create:compacting"));
        map.put("动力辊压机", List.of("create:pressing", "create:compacting"));
        map.put("create:crushing_wheel", List.of("create:crushing"));
        map.put("crushing wheel", List.of("create:crushing"));
        map.put("粉碎轮", List.of("create:crushing"));
        map.put("create:millstone", List.of("create:milling"));
        map.put("millstone", List.of("create:milling"));
        map.put("石磨", List.of("create:milling"));
        map.put("create:mechanical_saw", List.of("create:cutting"));
        map.put("mechanical saw", List.of("create:cutting"));
        map.put("动力锯", List.of("create:cutting"));
        map.put("create:deployer", List.of("create:deploying"));
        map.put("deployer", List.of("create:deploying"));
        map.put("机械手", List.of("create:deploying"));
        map.put("create:spout", List.of("create:filling"));
        map.put("spout", List.of("create:filling"));
        map.put("注液器", List.of("create:filling"));
        map.put("create:item_drain", List.of("create:emptying"));
        map.put("item drain", List.of("create:emptying"));
        map.put("分液池", List.of("create:emptying"));
        map.put("create:mechanical_crafter", List.of("create:mechanical_crafting"));
        map.put("mechanical crafter", List.of("create:mechanical_crafting"));
        map.put("动力合成器", List.of("create:mechanical_crafting"));
        map.put("create:sand_paper", List.of("create:sandpaper_polishing"));
        map.put("create:red_sand_paper", List.of("create:sandpaper_polishing"));
        map.put("sandpaper", List.of("create:sandpaper_polishing"));
        map.put("砂纸", List.of("create:sandpaper_polishing"));
        map.put("create:encased_fan", List.of("create:splashing", "create:haunting", "minecraft:smelting", "minecraft:smoking", "minecraft:blasting"));
        map.put("encased fan", List.of("create:splashing", "create:haunting", "minecraft:smelting", "minecraft:smoking", "minecraft:blasting"));
        map.put("鼓风机", List.of("create:splashing", "create:haunting", "minecraft:smelting", "minecraft:smoking", "minecraft:blasting"));
        // Mekanism machines
        map.put("mekanism:metallurgic_infuser", List.of("mekanism:metallurgic_infusing"));
        map.put("metallurgic infuser", List.of("mekanism:metallurgic_infusing"));
        map.put("冶金灌注机", List.of("mekanism:metallurgic_infusing"));
        map.put("mekanism:enrichment_chamber", List.of("mekanism:enriching"));
        map.put("enrichment chamber", List.of("mekanism:enriching"));
        map.put("富集仓", List.of("mekanism:enriching"));
        map.put("mekanism:crusher", List.of("mekanism:crushing"));
        map.put("粉碎机", List.of("mekanism:crushing"));
        map.put("mekanism:osmium_compressor", List.of("mekanism:compressing"));
        map.put("osmium compressor", List.of("mekanism:compressing"));
        map.put("锇压缩机", List.of("mekanism:compressing"));
        map.put("mekanism:combiner", List.of("mekanism:combining"));
        map.put("合成机", List.of("mekanism:combining"));
        map.put("mekanism:purification_chamber", List.of("mekanism:purifying"));
        map.put("purification chamber", List.of("mekanism:purifying"));
        map.put("提纯仓", List.of("mekanism:purifying"));
        map.put("mekanism:chemical_injection_chamber", List.of("mekanism:injecting"));
        map.put("chemical injection chamber", List.of("mekanism:injecting"));
        map.put("化学压射室", List.of("mekanism:injecting"));
        map.put("mekanism:precision_sawmill", List.of("mekanism:sawing"));
        map.put("precision sawmill", List.of("mekanism:sawing"));
        map.put("精密锯木机", List.of("mekanism:sawing"));
        map.put("mekanism:chemical_oxidizer", List.of("mekanism:oxidizing"));
        map.put("chemical oxidizer", List.of("mekanism:oxidizing"));
        map.put("化学氧化机", List.of("mekanism:oxidizing"));
        map.put("mekanism:chemical_infuser", List.of("mekanism:chemical_infusing"));
        map.put("chemical infuser", List.of("mekanism:chemical_infusing"));
        map.put("化学灌注机", List.of("mekanism:chemical_infusing"));
        map.put("mekanism:chemical_dissolution_chamber", List.of("mekanism:dissolution"));
        map.put("chemical dissolution chamber", List.of("mekanism:dissolution"));
        map.put("化学溶解室", List.of("mekanism:dissolution"));
        map.put("mekanism:chemical_washer", List.of("mekanism:washing"));
        map.put("chemical washer", List.of("mekanism:washing"));
        map.put("化学清洗机", List.of("mekanism:washing"));
        map.put("mekanism:chemical_crystallizer", List.of("mekanism:crystallizing"));
        map.put("chemical crystallizer", List.of("mekanism:crystallizing"));
        map.put("化学结晶器", List.of("mekanism:crystallizing"));
        map.put("mekanism:pressurized_reaction_chamber", List.of("mekanism:reaction"));
        map.put("pressurized reaction chamber", List.of("mekanism:reaction"));
        map.put("加压反应室", List.of("mekanism:reaction"));
        map.put("mekanism:rotary_condensentrator", List.of("mekanism:rotary"));
        map.put("rotary condensentrator", List.of("mekanism:rotary"));
        map.put("回转式气液转换机", List.of("mekanism:rotary"));
        map.put("mekanism:electrolytic_separator", List.of("mekanism:separating"));
        map.put("electrolytic separator", List.of("mekanism:separating"));
        map.put("电解分离器", List.of("mekanism:separating"));
        map.put("mekanism:solar_neutron_activator", List.of("mekanism:activating"));
        map.put("solar neutron activator", List.of("mekanism:activating"));
        map.put("太阳能中子活化器", List.of("mekanism:activating"));
        map.put("mekanism:isotopic_centrifuge", List.of("mekanism:centrifuging"));
        map.put("isotopic centrifuge", List.of("mekanism:centrifuging"));
        map.put("同位素离心机", List.of("mekanism:centrifuging"));
        map.put("mekanism:thermal_evaporation_controller", List.of("mekanism:evaporating"));
        map.put("thermal evaporation controller", List.of("mekanism:evaporating"));
        map.put("mekanism:antiprotonic_nucleosynthesizer", List.of("mekanism:nucleosynthesizing"));
        map.put("antiprotonic nucleosynthesizer", List.of("mekanism:nucleosynthesizing"));
        map.put("反质子核合成器", List.of("mekanism:nucleosynthesizing"));
        map.put("mekanism:painting_machine", List.of("mekanism:painting"));
        map.put("painting machine", List.of("mekanism:painting"));
        map.put("喷漆机", List.of("mekanism:painting"));
        map.put("mekanism:pigment_extractor", List.of("mekanism:pigment_extracting"));
        map.put("pigment extractor", List.of("mekanism:pigment_extracting"));
        map.put("mekanism:pigment_mixer", List.of("mekanism:pigment_mixing"));
        map.put("pigment mixer", List.of("mekanism:pigment_mixing"));
        map.put("mekanism:energized_smelter", List.of("mekanism:smelting", "minecraft:smelting"));
        map.put("energized smelter", List.of("mekanism:smelting", "minecraft:smelting"));
        map.put("电力熔炉", List.of("mekanism:smelting", "minecraft:smelting"));
        // Farmer's Delight
        map.put("farmersdelight:cutting_board", List.of("farmersdelight:cutting"));
        map.put("cutting board", List.of("farmersdelight:cutting"));
        map.put("砧板", List.of("farmersdelight:cutting"));
        map.put("farmersdelight:cooking_pot", List.of("farmersdelight:cooking"));
        map.put("cooking pot", List.of("farmersdelight:cooking"));
        map.put("厨锅", List.of("farmersdelight:cooking"));
        // Vanilla stations
        map.put("minecraft:furnace", List.of("minecraft:smelting"));
        map.put("furnace", List.of("minecraft:smelting"));
        map.put("熔炉", List.of("minecraft:smelting"));
        map.put("minecraft:blast_furnace", List.of("minecraft:blasting"));
        map.put("blast furnace", List.of("minecraft:blasting"));
        map.put("高炉", List.of("minecraft:blasting"));
        map.put("minecraft:smoker", List.of("minecraft:smoking"));
        map.put("smoker", List.of("minecraft:smoking"));
        map.put("烟熏炉", List.of("minecraft:smoking"));
        map.put("minecraft:campfire", List.of("minecraft:campfire_cooking"));
        map.put("minecraft:soul_campfire", List.of("minecraft:campfire_cooking"));
        map.put("campfire", List.of("minecraft:campfire_cooking"));
        map.put("营火", List.of("minecraft:campfire_cooking"));
        map.put("minecraft:stonecutter", List.of("minecraft:stonecutting"));
        map.put("stonecutter", List.of("minecraft:stonecutting"));
        map.put("切石机", List.of("minecraft:stonecutting"));
        map.put("minecraft:smithing_table", List.of("minecraft:smithing_transform"));
        map.put("smithing table", List.of("minecraft:smithing_transform"));
        map.put("锻造台", List.of("minecraft:smithing_transform"));
        return Map.copyOf(map);
    }

    private static final Comparator<RecipeRecord> RECIPE_PRIORITY_COMPARATOR = (a, b) -> {
        int cmp = Boolean.compare(b.overridesVanilla(), a.overridesVanilla());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Boolean.compare(b.datapackModifiedOrAdded(), a.datapackModifiedOrAdded());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Integer.compare(supportRank(a.supportLevel()), supportRank(b.supportLevel()));
        if (cmp != 0) {
            return cmp;
        }
        return a.recipeId().compareTo(b.recipeId());
    };

    private final AtomicReference<IndexSnapshot> snapshotRef =
            new AtomicReference<>(IndexSnapshot.unready(0L, "not_initialized"));
    private final Object stateLock = new Object();
    private final AtomicLong requestedGeneration = new AtomicLong(0L);
    private final AtomicLong publishedGeneration = new AtomicLong(0L);
    private final AtomicLong invalidationEpoch = new AtomicLong(0L);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private long invalidatedPendingGeneration = -1L; // guarded by stateLock
    private final Executor indexExecutor;
    private final ExecutorService ownedExecutor;
    private final Consumer<RuntimeKnowledgeCapture> beforeBuildHook;
    private volatile int lastFindItemUsesCandidateScanCount;
    private volatile int lastFindMatchingItemsCandidateScanCount;
    private volatile int lastFindMatchingItemsPostingVisits;

    public LocalModpackKnowledgeService() {
        ExecutorService single = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "aria-knowledge-indexer");
            thread.setDaemon(true);
            return thread;
        });
        this.indexExecutor = single;
        this.ownedExecutor = single;
        this.beforeBuildHook = null;
    }

    public LocalModpackKnowledgeService(RuntimeKnowledgeCapture initialCapture) {
        this();
        if (initialCapture != null) {
            updateFromCapture(initialCapture);
        }
    }

    /**
     * Package-private constructor for deterministic concurrency/barrier lifecycle tests.
     */
    LocalModpackKnowledgeService(
            Executor customExecutor,
            Consumer<RuntimeKnowledgeCapture> beforeBuildHook) {
        if (customExecutor == null) {
            ExecutorService single = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "aria-knowledge-indexer");
                thread.setDaemon(true);
                return thread;
            });
            this.indexExecutor = single;
            this.ownedExecutor = single;
        } else {
            this.indexExecutor = customExecutor;
            this.ownedExecutor = null;
        }
        this.beforeBuildHook = beforeBuildHook;
    }

    /**
     * Test factory for cross-package lifecycle integration tests with deterministic build barriers.
     */
    public static LocalModpackKnowledgeService createForLifecycleTesting(
            Executor customExecutor,
            Consumer<RuntimeKnowledgeCapture> beforeBuildHook) {
        return new LocalModpackKnowledgeService(customExecutor, beforeBuildHook);
    }

    @Override
    public void markReloadPending(long nextGeneration) {
        if (nextGeneration <= 0L) {
            return;
        }
        synchronized (stateLock) {
            if (shuttingDown.get()
                    || nextGeneration <= requestedGeneration.get()
                    || nextGeneration <= publishedGeneration.get()) {
                return;
            }
            requestedGeneration.set(nextGeneration);
        }
    }

    @Override
    public void updateFromCapture(RuntimeKnowledgeCapture capture) {
        if (capture == null) {
            invalidate("capture_null");
            return;
        }
        long expectedEpoch;
        synchronized (stateLock) {
            if (shuttingDown.get()) {
                return;
            }
            if (capture.generation() < requestedGeneration.get()
                    || capture.generation() < publishedGeneration.get()
                    || capture.generation() <= invalidatedPendingGeneration) {
                return;
            }
            expectedEpoch = invalidationEpoch.get();
            requestedGeneration.set(Math.max(requestedGeneration.get(), capture.generation()));
        }
        executeBuildAndPublish(capture, expectedEpoch);
    }

    /**
     * Offloads inverted-index construction onto the dedicated daemon indexer thread and atomically
     * swaps the read-only snapshot once complete.
     *
     * <p>Synchronously advances {@link #requestedGeneration()} before returning so concurrent reads
     * immediately stop treating a superseded index as {@link EvidenceStatus#VERIFIED_CURRENT}.
     */
    public CompletableFuture<KnowledgeMetrics> updateFromCaptureAsync(RuntimeKnowledgeCapture capture) {
        if (capture == null) {
            invalidate("capture_null");
            return CompletableFuture.completedFuture(getMetrics());
        }
        final long expectedEpoch;
        synchronized (stateLock) {
            if (shuttingDown.get()) {
                return CompletableFuture.completedFuture(getMetrics());
            }
            if (capture.generation() < requestedGeneration.get()
                    || capture.generation() < publishedGeneration.get()
                    || capture.generation() <= invalidatedPendingGeneration) {
                return CompletableFuture.completedFuture(getMetrics());
            }
            expectedEpoch = invalidationEpoch.get();
            requestedGeneration.set(Math.max(requestedGeneration.get(), capture.generation()));
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                executeBuildAndPublish(capture, expectedEpoch);
                return getMetrics();
            }, indexExecutor);
        } catch (RejectedExecutionException ex) {
            synchronized (stateLock) {
                if (!shuttingDown.get()
                        && expectedEpoch == invalidationEpoch.get()
                        && capture.generation() >= requestedGeneration.get()) {
                    invalidate("index_executor_rejected");
                }
            }
            return CompletableFuture.completedFuture(getMetrics());
        }
    }

    private void executeBuildAndPublish(RuntimeKnowledgeCapture capture, long expectedEpoch) {
        try {
            if (shuttingDown.get() || expectedEpoch != invalidationEpoch.get()) {
                return;
            }
            if (capture.generation() < requestedGeneration.get()) {
                return;
            }
            if (beforeBuildHook != null) {
                beforeBuildHook.accept(capture);
            }
            if (shuttingDown.get() || expectedEpoch != invalidationEpoch.get()) {
                return;
            }
            if (capture.generation() < requestedGeneration.get()) {
                return;
            }
            if (!capture.complete()
                    && capture.registeredItems().isEmpty()
                    && capture.loadedRecipes().isEmpty()) {
                String reason = capture.unknownReasons().isEmpty()
                        ? "runtime_capture_failed"
                        : String.join(",", capture.unknownReasons());
                synchronized (stateLock) {
                    if (!shuttingDown.get()
                            && expectedEpoch == invalidationEpoch.get()
                            && capture.generation() >= requestedGeneration.get()) {
                        InstalledModCatalogService preservedCatalog = capture.installedMods().isEmpty()
                                ? snapshotRef.get().modCatalog
                                : new InstalledModCatalogService(capture.installedMods());
                        snapshotRef.set(IndexSnapshot.unready(capture.generation(), reason, preservedCatalog));
                    }
                }
                return;
            }

            IndexSnapshot built = buildSnapshot(capture);
            synchronized (stateLock) {
                if (shuttingDown.get() || expectedEpoch != invalidationEpoch.get()) {
                    return;
                }
                if (capture.generation() < requestedGeneration.get()
                        || capture.generation() < publishedGeneration.get()) {
                    return;
                }
                snapshotRef.set(built);
                publishedGeneration.set(built.generation);
            }
        } catch (Throwable ex) {
            String reason = "index_build_failed:" + ex.getClass().getSimpleName();
            synchronized (stateLock) {
                if (!shuttingDown.get()
                        && expectedEpoch == invalidationEpoch.get()
                        && capture.generation() >= requestedGeneration.get()) {
                    InstalledModCatalogService preservedCatalog = capture.installedMods().isEmpty()
                            ? snapshotRef.get().modCatalog
                            : new InstalledModCatalogService(capture.installedMods());
                    snapshotRef.set(IndexSnapshot.unready(capture.generation(), reason, preservedCatalog));
                }
            }
        }
    }

    @Override
    public void invalidate(String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "invalidated" : reason.trim();
        synchronized (stateLock) {
            invalidationEpoch.incrementAndGet();
            long req = requestedGeneration.get();
            if (req > publishedGeneration.get()) {
                invalidatedPendingGeneration = Math.max(invalidatedPendingGeneration, req);
            }
            IndexSnapshot current = snapshotRef.get();
            InstalledModCatalogService preservedCatalog = "service_shutdown".equals(safeReason)
                    ? new InstalledModCatalogService()
                    : current.modCatalog;
            snapshotRef.set(IndexSnapshot.unready(current.generation, safeReason, preservedCatalog));
        }
    }

    public void shutdown() {
        shuttingDown.set(true);
        invalidate("service_shutdown");
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }

    @Override
    public long currentGeneration() {
        return snapshotRef.get().generation;
    }

    @Override
    public long requestedGeneration() {
        return requestedGeneration.get();
    }

    @Override
    public long publishedGeneration() {
        return publishedGeneration.get();
    }

    /**
     * Package-private deterministic work counter returning the total number of edges stored in
     * {@code inputItemToRecipeIds} in the active snapshot (must not expand tag members).
     */
    int currentInputItemToRecipeEdgeCount() {
        return snapshotRef.get().inputItemToRecipeEdgeCount;
    }

    /**
     * Package-private deterministic work counter returning how many candidate items were scanned
     * via {@code findMatchingItems} during the most recent {@link #findItemUses} call.
     */
    int lastFindItemUsesCandidateScanCount() {
        return lastFindItemUsesCandidateScanCount;
    }

    /**
     * Package-private deterministic work counter returning how many candidate items were scored
     * by {@code scoreItemMatch} during the most recent {@code findMatchingItems} call.
     */
    int lastFindMatchingItemsCandidateScanCount() {
        return lastFindMatchingItemsCandidateScanCount;
    }

    /**
     * Package-private deterministic work counter returning how many posting/namespace entries were
     * inspected during the most recent {@code findMatchingItems} call.
     */
    int lastFindMatchingItemsPostingVisits() {
        return lastFindMatchingItemsPostingVisits;
    }

    private DataFreshness effectiveFreshness(IndexSnapshot snap) {
        if (!snap.indexReady) {
            return DataFreshness.unknown("local_modpack_index", snap.invalidationReason);
        }
        long reqGen = requestedGeneration.get();
        if (reqGen > snap.generation) {
            return DataFreshness.incomplete(
                    snap.capturedAtMs,
                    "local_modpack_index",
                    "index_rebuilding_pending_gen_" + reqGen);
        }
        return snap.baseFreshness();
    }

    @Override
    public ItemLookupResult inspectItem(String queryOrItemId, int maxResults) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return new ItemLookupResult(
                    DataFreshness.unknown("local_modpack_index", snap.invalidationReason),
                    CompletenessInfo.bounded(0, 0, List.of(snap.invalidationReason), List.of()),
                    List.of());
        }
        DataFreshness freshness = effectiveFreshness(snap);
        String query = queryOrItemId == null ? "" : queryOrItemId.trim();
        if (query.isEmpty()) {
            return new ItemLookupResult(
                    freshness,
                    CompletenessInfo.bounded(0, 0, List.of("blank_query"), List.of()),
                    List.of());
        }

        int cap = clampCap(maxResults, HARD_MAX_ITEM_RESULTS);
        List<ItemIdentity> ranked = findMatchingItems(snap, query);
        int total = ranked.size();
        List<ItemIdentity> bounded = ranked.size() <= cap ? ranked : List.copyOf(ranked.subList(0, cap));
        List<String> omitted = bounded.size() < total ? List.of("bounded_by_max_results") : List.of();
        return new ItemLookupResult(
                freshness,
                CompletenessInfo.bounded(total, bounded.size(), omitted, snap.captureUnsupportedCategories),
                bounded);
    }

    @Override
    public RecipeQueryResult findRecipes(String outputItemOrQuery, boolean includePartialAndUnsupported, int maxRecipes) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return new RecipeQueryResult(
                    DataFreshness.unknown("local_modpack_index", snap.invalidationReason),
                    CompletenessInfo.bounded(0, 0, List.of(snap.invalidationReason), List.of()),
                    List.of(),
                    List.of());
        }
        DataFreshness freshness = effectiveFreshness(snap);
        String query = outputItemOrQuery == null ? "" : outputItemOrQuery.trim();
        if (query.isEmpty()) {
            return new RecipeQueryResult(
                    freshness,
                    CompletenessInfo.bounded(0, 0, List.of("blank_query"), List.of()),
                    List.of(),
                    List.of());
        }

        LinkedHashSet<String> candidateRecipeIds = collectCandidateRecipeIdsForOutput(snap, query);
        List<RecipeRecord> allMatches = new ArrayList<>();
        for (String recipeId : candidateRecipeIds) {
            RecipeRecord recipe = snap.recipesById.get(recipeId);
            if (recipe != null) {
                allMatches.add(recipe);
            }
        }
        String normQuery = KnowledgeTextNormalizer.normalizeId(query);
        allMatches.sort((a, b) -> {
            int exactA = hasExactOutputId(a, normQuery) ? 1 : 0;
            int exactB = hasExactOutputId(b, normQuery) ? 1 : 0;
            if (exactA != exactB) {
                return Integer.compare(exactB, exactA);
            }
            return RECIPE_PRIORITY_COMPARATOR.compare(a, b);
        });

        List<RecipeRecord> filtered = new ArrayList<>();
        LinkedHashSet<String> mechanics = new LinkedHashSet<>();
        int omittedUnsupportedCount = 0;
        for (RecipeRecord recipe : allMatches) {
            mechanics.addAll(recipe.unsupportedMechanics());
            if (!includePartialAndUnsupported && recipe.supportLevel() != RecipeSupportLevel.SUPPORTED) {
                omittedUnsupportedCount++;
                continue;
            }
            filtered.add(recipe);
        }

        int cap = clampCap(maxRecipes, HARD_MAX_RECIPE_RESULTS);
        List<RecipeRecord> bounded = filtered.size() <= cap ? List.copyOf(filtered) : List.copyOf(filtered.subList(0, cap));
        List<String> omittedReasons = new ArrayList<>();
        if (omittedUnsupportedCount > 0) {
            omittedReasons.add("partial_or_unsupported_recipes_excluded:" + omittedUnsupportedCount);
        }
        if (bounded.size() < filtered.size()) {
            omittedReasons.add("bounded_by_max_recipes");
        }
        return new RecipeQueryResult(
                freshness,
                CompletenessInfo.bounded(
                        allMatches.size(),
                        bounded.size(),
                        omittedReasons,
                        List.copyOf(mechanics)),
                bounded,
                List.copyOf(mechanics));
    }

    /**
     * Direct O(1) indexed lookup for a specific recipe by its canonical {@code namespace:path} ID.
     */
    public RecipeRecord findRecipeById(String recipeId) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady || recipeId == null || recipeId.isBlank()) {
            return null;
        }
        return snap.recipesById.get(KnowledgeTextNormalizer.normalizeId(recipeId));
    }

    /**
     * Resolves active {@code recipeType} IDs associated with a machine item ID, EN/ZH machine name,
     * or process query without scanning the full recipe registry.
     */
    public List<String> resolveMachineRecipeTypes(String machineOrProcessQuery) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady || machineOrProcessQuery == null || machineOrProcessQuery.isBlank()) {
            return List.of();
        }
        return List.copyOf(resolveMachineRecipeTypesInternal(snap, machineOrProcessQuery));
    }

    /**
     * Indexed machine/process recipe query ("What does this machine process?", "create:mixing",
     * "create:mechanical_mixer", "metallurgic infuser", "cutting board") avoiding full scans.
     */
    public RecipeQueryResult findRecipesByMachineOrProcess(
            String machineOrProcessQuery, boolean includePartialAndUnsupported, int maxRecipes) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return new RecipeQueryResult(
                    DataFreshness.unknown("local_modpack_index", snap.invalidationReason),
                    CompletenessInfo.bounded(0, 0, List.of(snap.invalidationReason), List.of()),
                    List.of(),
                    List.of());
        }
        DataFreshness freshness = effectiveFreshness(snap);
        String query = machineOrProcessQuery == null ? "" : machineOrProcessQuery.trim();
        if (query.isEmpty()) {
            return new RecipeQueryResult(
                    freshness,
                    CompletenessInfo.bounded(0, 0, List.of("blank_query"), List.of()),
                    List.of(),
                    List.of());
        }

        LinkedHashSet<String> candidateRecipeIds = collectCandidateRecipeIdsForProcess(snap, query);
        List<RecipeRecord> allMatches = new ArrayList<>();
        for (String recipeId : candidateRecipeIds) {
            RecipeRecord recipe = snap.recipesById.get(recipeId);
            if (recipe != null) {
                allMatches.add(recipe);
            }
        }
        allMatches.sort(RECIPE_PRIORITY_COMPARATOR);

        List<RecipeRecord> filtered = new ArrayList<>();
        LinkedHashSet<String> mechanics = new LinkedHashSet<>();
        int omittedUnsupportedCount = 0;
        for (RecipeRecord recipe : allMatches) {
            mechanics.addAll(recipe.unsupportedMechanics());
            if (!includePartialAndUnsupported && recipe.supportLevel() != RecipeSupportLevel.SUPPORTED) {
                omittedUnsupportedCount++;
                continue;
            }
            filtered.add(recipe);
        }

        int cap = clampCap(maxRecipes, HARD_MAX_RECIPE_RESULTS);
        List<RecipeRecord> bounded = filtered.size() <= cap ? List.copyOf(filtered) : List.copyOf(filtered.subList(0, cap));
        List<String> omittedReasons = new ArrayList<>();
        if (omittedUnsupportedCount > 0) {
            omittedReasons.add("partial_or_unsupported_recipes_excluded:" + omittedUnsupportedCount);
        }
        if (bounded.size() < filtered.size()) {
            omittedReasons.add("bounded_by_max_recipes");
        }
        return new RecipeQueryResult(
                freshness,
                CompletenessInfo.bounded(
                        allMatches.size(),
                        bounded.size(),
                        omittedReasons,
                        List.copyOf(mechanics)),
                bounded,
                List.copyOf(mechanics));
    }

    @Override
    public UsageQueryResult findItemUses(String inputItemOrQuery, boolean includePartialAndUnsupported, int maxUsages) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return new UsageQueryResult(
                    DataFreshness.unknown("local_modpack_index", snap.invalidationReason),
                    CompletenessInfo.bounded(0, 0, List.of(snap.invalidationReason), List.of()),
                    List.of(),
                    List.of());
        }
        DataFreshness freshness = effectiveFreshness(snap);
        String query = inputItemOrQuery == null ? "" : inputItemOrQuery.trim();
        if (query.isEmpty()) {
            return new UsageQueryResult(
                    freshness,
                    CompletenessInfo.bounded(0, 0, List.of("blank_query"), List.of()),
                    List.of(),
                    List.of());
        }

        List<UsageCandidate> allCandidates = collectCandidateUsages(snap, query);
        allCandidates.sort((a, b) -> {
            int roleCmp = Integer.compare(b.directMatchScore, a.directMatchScore);
            if (roleCmp != 0) {
                return roleCmp;
            }
            return RECIPE_PRIORITY_COMPARATOR.compare(a.recipe, b.recipe);
        });

        List<ItemUsageEntry> filtered = new ArrayList<>();
        LinkedHashSet<String> mechanics = new LinkedHashSet<>();
        int omittedUnsupportedCount = 0;
        for (UsageCandidate cand : allCandidates) {
            RecipeRecord recipe = cand.recipe;
            mechanics.addAll(recipe.unsupportedMechanics());
            if (!includePartialAndUnsupported && recipe.supportLevel() != RecipeSupportLevel.SUPPORTED) {
                omittedUnsupportedCount++;
                continue;
            }
            filtered.add(new ItemUsageEntry(
                    recipe.recipeId(),
                    recipe.recipeType(),
                    recipe.modNamespace(),
                    recipe.supportLevel(),
                    cand.roleInRecipe,
                    recipe.outputs(),
                    recipe.unsupportedMechanics()));
        }

        int cap = clampCap(maxUsages, HARD_MAX_USAGE_RESULTS);
        List<ItemUsageEntry> bounded = filtered.size() <= cap ? List.copyOf(filtered) : List.copyOf(filtered.subList(0, cap));
        List<String> omittedReasons = new ArrayList<>();
        if (omittedUnsupportedCount > 0) {
            omittedReasons.add("partial_or_unsupported_usages_excluded:" + omittedUnsupportedCount);
        }
        if (bounded.size() < filtered.size()) {
            omittedReasons.add("bounded_by_max_usages");
        }
        return new UsageQueryResult(
                freshness,
                CompletenessInfo.bounded(
                        allCandidates.size(),
                        bounded.size(),
                        omittedReasons,
                        List.copyOf(mechanics)),
                bounded,
                List.copyOf(mechanics));
    }

    @Override
    public List<InstalledModMetadata> listInstalledMods() {
        return snapshotRef.get().modCatalog.listInstalledMods();
    }

    @Override
    public java.util.Optional<InstalledModMetadata> findInstalledMod(String modIdOrQuery) {
        return snapshotRef.get().modCatalog.findInstalledMod(modIdOrQuery);
    }

    @Override
    public ModOwnershipResolution resolveObjectOwnership(
            String registryNamespaceOrId, String optionalClassOrModuleHint) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady && !snap.modCatalog.isReady()) {
            return ModOwnershipResolution.unknown(
                    snap.invalidationReason.isEmpty() ? "mod_catalog_unavailable" : snap.invalidationReason);
        }
        return snap.modCatalog.resolveOwnership(
                registryNamespaceOrId, optionalClassOrModuleHint);
    }

    public List<InstalledModMetadata> searchInstalledMods(String query, int maxResults) {
        return snapshotRef.get().modCatalog.searchMods(query, maxResults);
    }

    @Override
    public ModpackOverview getModpackOverview(int maxTopMods) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady && snap.modSummaries.isEmpty()) {
            return ModpackOverview.EMPTY;
        }
        int cap = Math.max(1, Math.min(ModpackInspectionPort.MAX_PAGE_LIMIT, maxTopMods <= 0 ? 40 : maxTopMods));
        int totalMods = snap.modSummaries.size();
        int contentCount = 0;
        List<ModSummary> top = new ArrayList<>();
        for (ModSummary summary : snap.modSummaries) {
            if (summary.contentMod()) {
                contentCount++;
                if (!PLATFORM_MOD_IDS.contains(summary.modId())) {
                    top.add(summary);
                }
            }
        }
        top.sort(MOD_CONTENT_ORDER);
        if (top.size() > cap) {
            top = top.subList(0, cap);
        }
        return new ModpackOverview(
                snap.modpackIdentity,
                snap.minecraftVersion,
                snap.loader,
                totalMods,
                contentCount,
                totalMods - contentCount,
                snap.itemsById.size(),
                snap.entities.size(),
                snap.recipesById.size(),
                snap.dimensions,
                top,
                snap.indexReady && requestedGeneration.get() <= snap.generation);
    }

    @Override
    public Page<ModSummary> searchMods(String query, boolean contentOnly, int offset, int limit) {
        IndexSnapshot snap = snapshotRef.get();
        if (snap.modSummaries.isEmpty()) {
            return Page.empty(offset, limit);
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            List<ModSummary> matched = new ArrayList<>();
            for (ModSummary summary : snap.modSummaries) {
                if (!contentOnly || summary.contentMod()) {
                    matched.add(summary);
                }
            }
            matched.sort(MOD_CONTENT_ORDER);
            return Page.slice(matched, offset, limit);
        }
        record ScoredMod(ModSummary summary, int tier) {}
        List<ScoredMod> scored = new ArrayList<>();
        for (ModSummary summary : snap.modSummaries) {
            if (contentOnly && !summary.contentMod()) {
                continue;
            }
            InstalledModMetadata meta = snap.modCatalog.findInstalledMod(summary.modId()).orElse(null);
            int tier = scoreModMatch(summary, meta, q);
            if (tier > 0) {
                scored.add(new ScoredMod(summary, tier));
            }
        }
        scored.sort(Comparator.comparingInt(ScoredMod::tier).reversed()
                .thenComparing(ScoredMod::summary, MOD_CONTENT_ORDER));
        List<ModSummary> ranked = new ArrayList<>(scored.size());
        for (ScoredMod entry : scored) {
            ranked.add(entry.summary());
        }
        return Page.slice(ranked, offset, limit);
    }

    @Override
    public List<DimensionInfo> listDimensions() {
        IndexSnapshot snap = snapshotRef.get();
        return snap.indexReady ? snap.dimensions : List.of();
    }

    @Override
    public Page<ItemIdentity> searchItems(String query, String modId, String tag, int offset, int limit) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return Page.empty(offset, limit);
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String normMod = modId == null ? "" : modId.trim().toLowerCase(Locale.ROOT);
        String normTag = ItemIdentity.normalizeTagId(tag);
        if (q.isEmpty() && normMod.isEmpty() && normTag.isEmpty()) {
            return Page.empty(offset, limit);
        }
        Set<String> allowedNs = normMod.isEmpty() ? null : resolveModNamespaces(snap.modCatalog, normMod);
        List<ItemIdentity> candidates = new ArrayList<>();
        if (!normTag.isEmpty()) {
            Set<String> members = snap.tagToMemberSet.get(normTag);
            if (members == null || members.isEmpty()) {
                return Page.empty(offset, limit);
            }
            for (String memberId : members) {
                ItemIdentity item = snap.itemsById.get(memberId);
                if (item != null && (allowedNs == null || allowedNs.contains(item.namespace()))) {
                    candidates.add(item);
                }
            }
        } else if (allowedNs != null) {
            for (String ns : allowedNs) {
                candidates.addAll(snap.itemsByNamespace.getOrDefault(ns, List.of()));
            }
        } else {
            candidates.addAll(snap.itemsById.values());
        }
        if (candidates.isEmpty()) {
            return Page.empty(offset, limit);
        }
        if (q.isEmpty()) {
            candidates.sort(Comparator.comparing(ItemIdentity::itemId));
            return Page.slice(candidates, offset, limit);
        }
        String qSpaced = q.replace('_', ' ');
        String[] tokens = qSpaced.indexOf(' ') >= 0 ? qSpaced.split("\\s+") : null;
        List<ScoredItem> scored = new ArrayList<>();
        for (ItemIdentity item : candidates) {
            String id = item.itemId();
            int score = scoreBilingualMatch(
                    q, qSpaced, tokens, id, item.path(), item.displayName(),
                    LocalGuideIndex.englishName(id, "ITEM"),
                    LocalGuideIndex.chineseName(id, "ITEM"),
                    item.description());
            if (score > 0) {
                scored.add(new ScoredItem(item, score));
            }
        }
        scored.sort(Comparator.comparingInt(ScoredItem::score).reversed()
                .thenComparing(s -> s.item().itemId()));
        List<ItemIdentity> ranked = new ArrayList<>(scored.size());
        for (ScoredItem s : scored) {
            ranked.add(s.item());
        }
        return Page.slice(ranked, offset, limit);
    }

    @Override
    public Page<EntityInfo> searchEntities(String query, String modId, int offset, int limit) {
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady || snap.entities.isEmpty()) {
            return Page.empty(offset, limit);
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String normMod = modId == null ? "" : modId.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty() && normMod.isEmpty()) {
            return Page.empty(offset, limit);
        }
        List<EntityInfo> candidates;
        if (!normMod.isEmpty()) {
            Set<String> allowedNs = resolveModNamespaces(snap.modCatalog, normMod);
            candidates = new ArrayList<>();
            for (String ns : allowedNs) {
                candidates.addAll(snap.entitiesByNamespace.getOrDefault(ns, List.of()));
            }
            if (q.isEmpty() && allowedNs.size() > 1) {
                candidates.sort(Comparator.comparing(EntityInfo::entityId));
            }
        } else {
            candidates = snap.entities;
        }
        if (candidates.isEmpty()) {
            return Page.empty(offset, limit);
        }
        if (q.isEmpty()) {
            return Page.slice(candidates, offset, limit);
        }
        String qSpaced = q.replace('_', ' ');
        String[] tokens = qSpaced.indexOf(' ') >= 0 ? qSpaced.split("\\s+") : null;
        record ScoredEntity(EntityInfo entity, int score) {}
        List<ScoredEntity> scored = new ArrayList<>();
        for (EntityInfo entity : candidates) {
            String id = entity.entityId();
            int colon = id.indexOf(':');
            String path = colon >= 0 ? id.substring(colon + 1) : id;
            int score = scoreBilingualMatch(
                    q, qSpaced, tokens, id, path, entity.displayName(),
                    LocalGuideIndex.englishName(id, "ENTITY"),
                    LocalGuideIndex.chineseName(id, "ENTITY"),
                    "");
            if (score > 0) {
                scored.add(new ScoredEntity(entity, score));
            }
        }
        scored.sort(Comparator.comparingInt(ScoredEntity::score).reversed()
                .thenComparing(s -> s.entity().entityId()));
        List<EntityInfo> ranked = new ArrayList<>(scored.size());
        for (ScoredEntity s : scored) {
            ranked.add(s.entity());
        }
        return Page.slice(ranked, offset, limit);
    }

    private static int scoreModMatch(ModSummary summary, InstalledModMetadata meta, String q) {
        String id = summary.modId();
        String name = summary.displayName().toLowerCase(Locale.ROOT);
        if (id.equals(q) || name.equals(q)) {
            return 4;
        }
        if (id.startsWith(q) || name.startsWith(q)) {
            return 3;
        }
        if (id.contains(q) || name.contains(q)) {
            return 2;
        }
        if (meta != null) {
            for (String ns : meta.declaredNamespaces()) {
                if (ns.contains(q)) {
                    return 2;
                }
            }
        }
        if (summary.description().toLowerCase(Locale.ROOT).contains(q)) {
            return 1;
        }
        return 0;
    }

    private static int scoreBilingualMatch(
            String q,
            String qSpaced,
            String[] tokens,
            String id,
            String path,
            String displayName,
            String enName,
            String zhName,
            String description) {
        if (id.equals(q)) {
            return 6;
        }
        String pathSpaced = path.replace('_', ' ');
        String disp = displayName.toLowerCase(Locale.ROOT);
        String en = enName.toLowerCase(Locale.ROOT);
        String zh = zhName.toLowerCase(Locale.ROOT);
        if (equalsAny(q, qSpaced, path, pathSpaced, disp, en, zh)) {
            return 5;
        }
        if (id.startsWith(q) || startsWithAny(q, qSpaced, path, pathSpaced, disp, en, zh)) {
            return 4;
        }
        if (id.contains(q) || containsAnyField(q, qSpaced, path, pathSpaced, disp, en, zh)) {
            return 3;
        }
        if (tokens != null && tokens.length > 1) {
            String combined = id + " " + pathSpaced + " " + disp + " " + en + " " + zh;
            boolean all = true;
            for (String tok : tokens) {
                if (!tok.isEmpty() && !combined.contains(tok)) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return 2;
            }
        }
        if (!description.isEmpty()) {
            String desc = description.toLowerCase(Locale.ROOT);
            if (desc.contains(q) || (!qSpaced.equals(q) && desc.contains(qSpaced))) {
                return 1;
            }
        }
        return 0;
    }

    private static boolean equalsAny(String q, String qSpaced, String... fields) {
        for (String f : fields) {
            if (!f.isEmpty() && (f.equals(q) || f.equals(qSpaced))) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWithAny(String q, String qSpaced, String... fields) {
        for (String f : fields) {
            if (!f.isEmpty() && (f.startsWith(q) || f.startsWith(qSpaced))) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAnyField(String q, String qSpaced, String... fields) {
        for (String f : fields) {
            if (!f.isEmpty() && (f.contains(q) || f.contains(qSpaced))) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> resolveModNamespaces(InstalledModCatalogService catalog, String modId) {
        InstalledModMetadata meta = catalog.findInstalledMod(modId).orElse(null);
        return meta == null ? Set.of(modId) : ownedNamespaces(meta);
    }

    private static Set<String> ownedNamespaces(InstalledModMetadata mod) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String id = mod.modId();
        if (!id.isEmpty()) {
            out.add(id);
        }
        for (String ns : mod.declaredNamespaces()) {
            if (ns.isEmpty() || "c".equals(ns)) {
                continue;
            }
            // Do not credit vanilla/loader registry counts to a third-party mod declaring an override namespace.
            if (!ns.equals(id) && ("minecraft".equals(ns) || "neoforge".equals(ns))) {
                continue;
            }
            out.add(ns);
        }
        return out;
    }

    private static List<ModSummary> buildModSummaries(
            List<InstalledModMetadata> mods,
            Map<String, List<ItemIdentity>> itemsByNamespace,
            Map<String, Integer> blockCounts,
            Map<String, List<EntityInfo>> entitiesByNamespace,
            Map<String, Integer> dimensionCounts,
            Map<String, Integer> recipeCounts) {
        if (mods.isEmpty()) {
            return List.of();
        }
        List<ModSummary> out = new ArrayList<>(mods.size());
        for (InstalledModMetadata mod : mods) {
            if (mod == null || mod.modId().isEmpty()) {
                continue;
            }
            int items = 0;
            int blocks = 0;
            int entities = 0;
            int dims = 0;
            int recipes = 0;
            for (String ns : ownedNamespaces(mod)) {
                List<ItemIdentity> nsItems = itemsByNamespace.get(ns);
                if (nsItems != null) items += nsItems.size();
                blocks += blockCounts.getOrDefault(ns, 0);
                List<EntityInfo> nsEntities = entitiesByNamespace.get(ns);
                if (nsEntities != null) entities += nsEntities.size();
                dims += dimensionCounts.getOrDefault(ns, 0);
                recipes += recipeCounts.getOrDefault(ns, 0);
            }
            boolean content = (items + blocks + entities + dims + recipes) > 0;
            out.add(new ModSummary(
                    mod.modId(), mod.displayName(), mod.version(), mod.description(),
                    items, blocks, entities, dims, recipes, content));
        }
        return List.copyOf(out);
    }

    @Override
    public IngredientResolutionResult resolveIngredient(RecipeIngredientSpec ingredient, int maxAlternatives) {
        IndexSnapshot snap = snapshotRef.get();
        DataFreshness freshness = effectiveFreshness(snap);
        if (ingredient == null) {
            return new IngredientResolutionResult(
                    freshness,
                    CompletenessInfo.bounded(0, 0, List.of("ingredient_null"), List.of()),
                    null,
                    List.of(),
                    true,
                    "ingredient_null");
        }
        if (ingredient.customOrUnsupported() || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(ingredient.kind())) {
            String reason = ingredient.unsupportedReason().isEmpty()
                    ? "custom_ingredient_unsupported"
                    : ingredient.unsupportedReason();
            return new IngredientResolutionResult(
                    freshness,
                    CompletenessInfo.bounded(0, 0, List.of("custom_or_unsupported_ingredient"), List.of(reason)),
                    ingredient,
                    List.of(),
                    true,
                    reason);
        }

        LinkedHashMap<String, IngredientAlternative> deduped = new LinkedHashMap<>();
        for (IngredientAlternative alt : ingredient.alternatives()) {
            if (alt != null && !alt.itemId().isEmpty()) {
                deduped.putIfAbsent(altKey(alt), enrichAlternativeDisplayName(snap, alt));
            }
        }
        if (ingredient.tagId() != null && !ingredient.tagId().isBlank()) {
            List<String> tagMembers = snap.tagToItems.getOrDefault(ingredient.tagId(), List.of());
            for (String memberId : tagMembers) {
                IngredientAlternative alt = enrichAlternativeDisplayName(
                        snap, IngredientAlternative.of(memberId, ""));
                deduped.putIfAbsent(altKey(alt), alt);
            }
        }

        List<IngredientAlternative> all = List.copyOf(deduped.values());
        int cap = clampCap(maxAlternatives, HARD_MAX_TAG_MEMBERS);
        List<IngredientAlternative> bounded = all.size() <= cap ? all : List.copyOf(all.subList(0, cap));
        List<String> omitted = bounded.size() < all.size() ? List.of("bounded_by_max_alternatives") : List.of();
        return new IngredientResolutionResult(
                freshness,
                CompletenessInfo.bounded(all.size(), bounded.size(), omitted, List.of()),
                ingredient,
                bounded,
                false,
                "");
    }

    @Override
    public List<String> getRecipeInputsSummary(RecipeRecord recipe, int maxInputs) {
        if (recipe == null || maxInputs <= 0) {
            return List.of();
        }
        int cap = Math.min(maxInputs, 32);
        List<String> summaries = new ArrayList<>();
        for (RecipeIngredientSpec spec : recipe.inputs()) {
            if (spec == null || RecipeIngredientSpec.KIND_EMPTY.equals(spec.kind())) {
                continue;
            }
            if (summaries.size() >= cap) {
                break;
            }
            summaries.add(formatIngredientSummary(spec));
        }
        return List.copyOf(summaries);
    }

    @Override
    public List<String> getRecipeOutputsSummary(RecipeRecord recipe, int maxOutputs) {
        if (recipe == null || maxOutputs <= 0) {
            return List.of();
        }
        int cap = Math.min(maxOutputs, 16);
        List<String> summaries = new ArrayList<>();
        for (RecipeOutputSpec out : recipe.outputs()) {
            if (out == null) {
                continue;
            }
            if (summaries.size() >= cap) {
                break;
            }
            summaries.add(formatOutputSummary(out));
        }
        return List.copyOf(summaries);
    }

    @Override
    public List<IngredientAlternative> getAvailableAlternatives(
            RecipeIngredientSpec ingredient,
            InventoryEvidenceSnapshot inventoryOrNull,
            int maxAlternatives) {
        if (ingredient == null || maxAlternatives <= 0) {
            return List.of();
        }
        if (ingredient.customOrUnsupported() || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(ingredient.kind())) {
            return List.of();
        }
        IndexSnapshot snap = snapshotRef.get();
        LinkedHashMap<String, IngredientAlternative> deduped = new LinkedHashMap<>();
        for (IngredientAlternative alt : ingredient.alternatives()) {
            if (alt != null && !alt.itemId().isEmpty()) {
                deduped.putIfAbsent(altKey(alt), enrichAlternativeDisplayName(snap, alt));
            }
        }
        if (ingredient.tagId() != null && !ingredient.tagId().isBlank()) {
            Set<String> fullMembers = snap.tagToMemberSet.getOrDefault(
                    ItemIdentity.normalizeTagId(ingredient.tagId()), Set.of());
            for (String memberId : fullMembers) {
                IngredientAlternative alt = enrichAlternativeDisplayName(
                        snap, IngredientAlternative.of(memberId, ""));
                deduped.putIfAbsent(altKey(alt), alt);
            }
        }
        if (deduped.isEmpty()) {
            return List.of();
        }
        List<IngredientAlternative> all = new ArrayList<>(deduped.values());
        if (inventoryOrNull != null) {
            Map<String, Integer> carriedRank = collectInventoryMatchScores(inventoryOrNull);
            all.sort((a, b) -> {
                int availA = availabilityTier(a, inventoryOrNull, carriedRank);
                int availB = availabilityTier(b, inventoryOrNull, carriedRank);
                return Integer.compare(availB, availA);
            });
        }
        int cap = clampCap(maxAlternatives, HARD_MAX_TAG_MEMBERS);
        return all.size() <= cap ? List.copyOf(all) : List.copyOf(all.subList(0, cap));
    }

    @Override
    public List<String> resolveTagMembers(String tagId, int maxMembers) {
        if (tagId == null || tagId.isBlank() || maxMembers <= 0) {
            return List.of();
        }
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return List.of();
        }
        String normTag = ItemIdentity.normalizeTagId(tagId);
        List<String> members = snap.tagToItems.getOrDefault(normTag, List.of());
        int cap = clampCap(maxMembers, HARD_MAX_TAG_MEMBERS);
        return members.size() <= cap ? members : List.copyOf(members.subList(0, cap));
    }

    @Override
    public TagMembershipResolution resolveCompleteTagMembership(String tagId) {
        String normTag = ItemIdentity.normalizeTagId(tagId);
        if (normTag.isEmpty()) {
            return TagMembershipResolution.unresolved("", "blank_tag");
        }
        IndexSnapshot snap = snapshotRef.get();
        if (!snap.indexReady) {
            return TagMembershipResolution.unresolved(normTag, snap.invalidationReason);
        }
        Set<String> members = snap.tagToMemberSet.get(normTag);
        if (members == null) {
            return TagMembershipResolution.unresolved(normTag, "unresolved_tag:#" + normTag);
        }
        long reqGen = requestedGeneration.get();
        if (reqGen > snap.generation) {
            return TagMembershipResolution.incompleteTag(
                    normTag, members, members.size(), "index_rebuilding_pending_gen_" + reqGen);
        }
        if (!snap.complete) {
            String reason = snap.captureUnknownReasons.isEmpty()
                    ? "capture_incomplete"
                    : String.join(",", snap.captureUnknownReasons);
            return TagMembershipResolution.incompleteTag(normTag, members, members.size(), reason);
        }
        return TagMembershipResolution.completeTag(normTag, members);
    }

    @Override
    public KnowledgeMetrics getMetrics() {
        IndexSnapshot snap = snapshotRef.get();
        return new KnowledgeMetrics(
                snap.generation,
                snap.indexReady,
                snap.lastBuildDurationMs,
                snap.itemsById.size(),
                snap.tagToItems.size(),
                snap.recipesById.size(),
                snap.supportedRecipeCount,
                snap.partialRecipeCount,
                snap.unsupportedRecipeCount,
                snap.unsupportedCategoryCounts,
                snap.invalidationReason);
    }

    private static IndexSnapshot buildSnapshot(RuntimeKnowledgeCapture capture) {
        long startNanos = System.nanoTime();

        List<ItemIdentity> registeredItems = capture.registeredItems();
        Map<String, List<String>> captureTags = capture.tagToItemIds();
        List<RecipeRecord> loadedRecipes = capture.loadedRecipes();

        int itemCap = Math.max(16, (int) (registeredItems.size() / 0.75f) + 1);
        int tagCap = Math.max(16, (int) (captureTags.size() / 0.75f) + 1);
        int recipeCap = Math.max(16, (int) (loadedRecipes.size() / 0.75f) + 1);

        Map<String, ItemIdentity> itemsById = new LinkedHashMap<>(itemCap);
        Map<String, List<ItemIdentity>> itemsByNamespace = new HashMap<>(64);
        Map<String, Object> itemsByPath = new HashMap<>(itemCap);
        Map<String, Object> tokenToItemIds = new HashMap<>(Math.max(16, itemCap * 2));

        Map<String, Set<String>> tagMembersBuilder = new LinkedHashMap<>(tagCap);
        for (Map.Entry<String, List<String>> entry : captureTags.entrySet()) {
            String normTag = ItemIdentity.normalizeTagId(entry.getKey());
            if (normTag.isEmpty()) {
                continue;
            }
            List<String> rawMembers = entry.getValue();
            int memberCap = rawMembers == null ? 16 : Math.max(16, (int) (rawMembers.size() / 0.75f) + 1);
            Set<String> members = tagMembersBuilder.computeIfAbsent(normTag, k -> new LinkedHashSet<>(memberCap));
            if (rawMembers != null) {
                for (int i = 0; i < rawMembers.size(); i++) {
                    String memberId = fastNormalizeId(rawMembers.get(i));
                    if (!memberId.isEmpty()) {
                        members.add(memberId);
                    }
                }
            }
        }

        for (int i = 0; i < registeredItems.size(); i++) {
            ItemIdentity item = registeredItems.get(i);
            if (item == null || item.itemId().isEmpty()) {
                continue;
            }
            String itemId = item.itemId();
            ItemIdentity prev = itemsById.get(itemId);
            if (prev == null || (!prev.registered() && item.registered())) {
                itemsById.put(itemId, item);
            }
            List<String> itemTags = item.tags();
            for (int t = 0; t < itemTags.size(); t++) {
                String tag = itemTags.get(t);
                if (!tag.isEmpty()) {
                    tagMembersBuilder.computeIfAbsent(tag, k -> new LinkedHashSet<>()).add(itemId);
                }
            }
        }

        Map<String, Object> itemToTagsBuilder = new HashMap<>(itemCap);
        Map<String, String[]> tagTokensCache = new HashMap<>(Math.max(16, (int) (tagMembersBuilder.size() / 0.75f) + 1));
        for (Map.Entry<String, Set<String>> entry : tagMembersBuilder.entrySet()) {
            String tag = entry.getKey();
            tagTokensCache.put(tag, extractSearchableTokens(tag));
            for (String memberId : entry.getValue()) {
                addPosting(itemToTagsBuilder, memberId, tag);
            }
        }

        for (ItemIdentity item : itemsById.values()) {
            String itemId = item.itemId();
            itemsByNamespace.computeIfAbsent(item.namespace(), k -> new ArrayList<>()).add(item);
            addItemPosting(itemsByPath, item.path(), item);
            emitSearchableTokens(itemId, itemId, tokenToItemIds);
            String displayName = item.displayName();
            if (!displayName.isEmpty() && !displayName.equals(itemId)) {
                emitSearchableTokens(displayName, itemId, tokenToItemIds);
            }
            Object itemTagsObj = itemToTagsBuilder.get(itemId);
            if (itemTagsObj instanceof String singleTag) {
                emitCachedTagTokens(singleTag, tagTokensCache, itemId, tokenToItemIds);
            } else if (itemTagsObj instanceof ArrayList<?> tagList) {
                for (int t = 0; t < tagList.size(); t++) {
                    emitCachedTagTokens((String) tagList.get(t), tagTokensCache, itemId, tokenToItemIds);
                }
            }
        }

        // Normalize recipes, deduplicate identical recipeIds (preferring overrides), and classify support honestly.
        Map<String, RecipeRecord> recipesById = new LinkedHashMap<>(recipeCap);
        Map<String, List<String>> inferredMechanicsCache = new HashMap<>(64);
        for (int i = 0; i < loadedRecipes.size(); i++) {
            RecipeRecord raw = loadedRecipes.get(i);
            if (raw == null) {
                continue;
            }
            RecipeRecord normalized = normalizeRecipe(raw, inferredMechanicsCache);
            String key = normalized.recipeId().isEmpty()
                    ? ("anon:" + recipesById.size())
                    : normalized.recipeId();
            RecipeRecord existing = recipesById.get(key);
            if (existing == null || RECIPE_PRIORITY_COMPARATOR.compare(normalized, existing) < 0) {
                recipesById.put(key, normalized);
            }
            // Fallback tag membership only if capture didn't declare that tag at all (items only, never fluids/chemicals).
            List<RecipeIngredientSpec> inputs = normalized.inputs();
            for (int j = 0; j < inputs.size(); j++) {
                RecipeIngredientSpec ing = inputs.get(j);
                if (ing != null
                        && !ing.isFluidOrChemical()
                        && ing.tagId() != null
                        && !ing.tagId().isBlank()
                        && !tagMembersBuilder.containsKey(ing.tagId())
                        && !ing.alternatives().isEmpty()) {
                    String ingTag = ing.tagId();
                    Set<String> fallbackMembers = tagMembersBuilder.computeIfAbsent(
                            ingTag, k -> new LinkedHashSet<>());
                    List<IngredientAlternative> alts = ing.alternatives();
                    for (int a = 0; a < alts.size(); a++) {
                        IngredientAlternative alt = alts.get(a);
                        if (alt != null && !alt.itemId().isEmpty()) {
                            fallbackMembers.add(alt.itemId());
                            addUniquePosting(itemToTagsBuilder, alt.itemId(), ingTag);
                        }
                    }
                }
            }
        }

        int finalTagCap = Math.max(16, (int) (tagMembersBuilder.size() / 0.75f) + 1);
        Map<String, List<String>> frozenTagToItems = new HashMap<>(finalTagCap);
        Map<String, Set<String>> frozenTagToMemberSet = new HashMap<>(finalTagCap);
        for (Map.Entry<String, Set<String>> entry : tagMembersBuilder.entrySet()) {
            String tag = entry.getKey();
            Set<String> members = entry.getValue();
            frozenTagToItems.put(tag, List.copyOf(members));
            frozenTagToMemberSet.put(tag, Set.copyOf(members));
        }

        Map<String, Object> outputItemToRecipeIds = new HashMap<>(recipeCap);
        Map<String, Object> outputTokenToRecipeIds = new HashMap<>(Math.max(16, recipeCap * 2));
        Map<String, Object> inputItemToRecipeIds = new HashMap<>(itemCap);
        Map<String, Object> inputTagToRecipeIds = new HashMap<>(finalTagCap);
        Map<String, Object> recipeTypeToRecipeIds = new HashMap<>(64);
        Map<String, Object> processTokenToRecipeIds = new HashMap<>(256);
        Map<String, Set<String>> machineItemToRecipeTypes = new HashMap<>(128);
        Map<String, Integer> unsupportedCounts = new TreeMap<>();
        Map<String, String[]> processFieldTokensCache = new HashMap<>(128);
        Map<String, String[]> processComboTokensCache = new HashMap<>(128);

        int supportedCount = 0;
        int partialCount = 0;
        int unsupportedCount = 0;

        for (RecipeRecord recipe : recipesById.values()) {
            String recipeId = recipe.recipeId();
            switch (recipe.supportLevel()) {
                case SUPPORTED -> supportedCount++;
                case PARTIAL -> partialCount++;
                case UNSUPPORTED -> unsupportedCount++;
            }
            List<String> uMechs = recipe.unsupportedMechanics();
            if (!uMechs.isEmpty()) {
                for (int m = 0; m < uMechs.size(); m++) {
                    String normMech = fastNormalizeId(uMechs.get(m));
                    if (!normMech.isEmpty()) {
                        unsupportedCounts.merge(normMech, 1, Integer::sum);
                    }
                }
            } else if (recipe.supportLevel() == RecipeSupportLevel.UNSUPPORTED) {
                unsupportedCounts.merge("unsupported_recipe", 1, Integer::sum);
            }

            if (!recipe.recipeType().isEmpty()) {
                addPosting(recipeTypeToRecipeIds, recipe.recipeType(), recipeId);
            }
            indexProcessTokens(recipe, processTokenToRecipeIds, processFieldTokensCache, processComboTokensCache);

            List<RecipeOutputSpec> outputs = recipe.outputs();
            for (int o = 0; o < outputs.size(); o++) {
                RecipeOutputSpec out = outputs.get(o);
                if (out == null || out.dynamicOrEmpty() || out.itemId().isEmpty()) {
                    continue;
                }
                String outItemId = out.itemId();
                addPosting(outputItemToRecipeIds, outItemId, recipeId);
                String outDisplayName = out.displayName();
                if (outItemId.length() + 1 + outDisplayName.length() <= 256) {
                    emitSearchableTokens(outItemId, recipeId, outputTokenToRecipeIds);
                    if (!outDisplayName.isEmpty() && !outDisplayName.equals(outItemId)) {
                        emitSearchableTokens(outDisplayName, recipeId, outputTokenToRecipeIds);
                    }
                } else {
                    emitSearchableTokens(outItemId + " " + outDisplayName, recipeId, outputTokenToRecipeIds);
                }
            }

            List<RecipeIngredientSpec> inputs = recipe.inputs();
            for (int j = 0; j < inputs.size(); j++) {
                indexIngredientIntoRecipeMaps(
                        inputs.get(j), recipeId, inputItemToRecipeIds, inputTagToRecipeIds);
            }
            List<RecipeStageSpec> stages = recipe.processMetadata().stages();
            for (int s = 0; s < stages.size(); s++) {
                RecipeStageSpec stage = stages.get(s);
                if (stage == null) {
                    continue;
                }
                if (!stage.transitionalItemId().isEmpty()) {
                    addPosting(inputItemToRecipeIds, stage.transitionalItemId(), recipeId);
                }
                List<RecipeIngredientSpec> stageInputs = stage.inputs();
                for (int si = 0; si < stageInputs.size(); si++) {
                    indexIngredientIntoRecipeMaps(
                            stageInputs.get(si), recipeId, inputItemToRecipeIds, inputTagToRecipeIds);
                }
            }
        }

        populateMachineMappings(itemsById, recipeTypeToRecipeIds, machineItemToRecipeTypes);

        for (String cat : capture.unsupportedCategories()) {
            String normCat = fastNormalizeId(cat);
            if (!normCat.isEmpty()) {
                unsupportedCounts.putIfAbsent(normCat, 1);
            }
        }

        int inputItemEdgeCount = countPostingEdges(inputItemToRecipeIds);
        InstalledModCatalogService modCatalog = new InstalledModCatalogService(capture.installedMods());

        Map<String, EntityInfo> entityMap = new TreeMap<>();
        for (EntityInfo entity : capture.registeredEntities()) {
            if (entity != null && !entity.entityId().isEmpty()) {
                entityMap.putIfAbsent(entity.entityId(), entity);
            }
        }
        List<EntityInfo> entities = List.copyOf(entityMap.values());
        Map<String, List<EntityInfo>> entitiesByNsBuilder = new HashMap<>();
        for (EntityInfo entity : entities) {
            entitiesByNsBuilder.computeIfAbsent(entity.namespace(), k -> new ArrayList<>()).add(entity);
        }
        Map<String, List<EntityInfo>> entitiesByNamespace = new HashMap<>(entitiesByNsBuilder.size());
        entitiesByNsBuilder.forEach((k, v) -> entitiesByNamespace.put(k, List.copyOf(v)));

        Map<String, DimensionInfo> dimMap = new LinkedHashMap<>();
        for (DimensionInfo dim : capture.registeredDimensions()) {
            if (dim != null && !dim.dimensionId().isEmpty()) {
                dimMap.putIfAbsent(dim.dimensionId(), dim);
            }
        }
        List<DimensionInfo> dimList = new ArrayList<>(dimMap.values());
        dimList.sort(DIMENSION_ORDER);
        List<DimensionInfo> dimensions = List.copyOf(dimList);

        Map<String, Integer> dimensionCounts = new HashMap<>();
        for (DimensionInfo dim : dimensions) {
            dimensionCounts.merge(dim.namespace(), 1, Integer::sum);
        }
        Map<String, Integer> recipeCounts = new HashMap<>();
        for (RecipeRecord recipe : recipesById.values()) {
            if (!recipe.modNamespace().isEmpty()) {
                recipeCounts.merge(recipe.modNamespace(), 1, Integer::sum);
            }
        }
        List<ModSummary> modSummaries = buildModSummaries(
                modCatalog.listInstalledMods(),
                itemsByNamespace,
                capture.blockCountsByNamespace(),
                entitiesByNamespace,
                dimensionCounts,
                recipeCounts);

        long durationMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
        return new IndexSnapshot(
                capture.generation(),
                true,
                capture.capturedAtMs(),
                capture.complete(),
                capture.unknownReasons(),
                capture.unsupportedCategories(),
                durationMs,
                "",
                Map.copyOf(itemsById),
                freezeListMapInPlace(itemsByNamespace),
                freezeItemPostingMap(itemsByPath),
                freezePostingMap(tokenToItemIds),
                Map.copyOf(frozenTagToItems),
                Map.copyOf(frozenTagToMemberSet),
                freezePostingMap(itemToTagsBuilder),
                Map.copyOf(recipesById),
                freezePostingMap(outputItemToRecipeIds),
                freezePostingMap(outputTokenToRecipeIds),
                freezePostingMap(inputItemToRecipeIds),
                inputItemEdgeCount,
                freezePostingMap(inputTagToRecipeIds),
                freezePostingMap(recipeTypeToRecipeIds),
                freezePostingMap(processTokenToRecipeIds),
                freezeSetMapInPlace(machineItemToRecipeTypes),
                supportedCount,
                partialCount,
                unsupportedCount,
                Map.copyOf(unsupportedCounts),
                modCatalog,
                entities,
                Map.copyOf(entitiesByNamespace),
                dimensions,
                capture.modpackIdentity(),
                modSummaries);
    }

    private static void indexIngredientIntoRecipeMaps(
            RecipeIngredientSpec ing,
            String recipeId,
            Map<String, Object> inputItemToRecipeIds,
            Map<String, Object> inputTagToRecipeIds) {
        if (ing == null || ing.customOrUnsupported() || RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
            return;
        }
        if (ing.tagId() != null && !ing.tagId().isBlank()) {
            addPosting(inputTagToRecipeIds, ing.tagId(), recipeId);
        }
        List<IngredientAlternative> alts = ing.alternatives();
        for (int i = 0; i < alts.size(); i++) {
            IngredientAlternative alt = alts.get(i);
            if (alt != null && !alt.itemId().isEmpty()) {
                addPosting(inputItemToRecipeIds, alt.itemId(), recipeId);
            }
        }
    }

    private static void indexProcessTokens(
            RecipeRecord recipe,
            Map<String, Object> processTokenToRecipeIds,
            Map<String, String[]> fieldTokensCache,
            Map<String, String[]> comboTokensCache) {
        String recipeId = recipe.recipeId();
        String recipeType = recipe.recipeType();
        String categoryLabel = recipe.categoryLabel();
        String serializerId = recipe.serializerId();
        RecipeProcessMetadata meta = recipe.processMetadata();
        String machineCategory = meta.machineCategory();

        String comboKey = recipeType + '\0' + categoryLabel + '\0' + serializerId + '\0' + machineCategory;
        String[] baseTokens = comboTokensCache.get(comboKey);
        if (baseTokens == null) {
            LinkedHashSet<String> collected = new LinkedHashSet<>(16);
            addCachedFieldTokens(recipeType, fieldTokensCache, collected);
            addCachedFieldTokens(categoryLabel, fieldTokensCache, collected);
            addCachedFieldTokens(serializerId, fieldTokensCache, collected);
            addCachedFieldTokens(machineCategory, fieldTokensCache, collected);
            baseTokens = collected.isEmpty() ? EMPTY_STRINGS : collected.toArray(new String[0]);
            comboTokensCache.put(comboKey, baseTokens);
        }
        for (int i = 0; i < baseTokens.length; i++) {
            addPosting(processTokenToRecipeIds, baseTokens[i], recipeId);
        }

        List<RecipeStageSpec> stages = meta.stages();
        for (int s = 0; s < stages.size(); s++) {
            RecipeStageSpec stage = stages.get(s);
            if (stage != null && !stage.stepType().isEmpty()) {
                String[] stageToks = fieldTokensCache.computeIfAbsent(
                        stage.stepType(), LocalModpackKnowledgeService::extractSearchableTokens);
                for (int i = 0; i < stageToks.length; i++) {
                    addPosting(processTokenToRecipeIds, stageToks[i], recipeId);
                }
            }
        }
    }

    private static void addCachedFieldTokens(
            String text, Map<String, String[]> fieldTokensCache, Set<String> out) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String[] toks = fieldTokensCache.computeIfAbsent(
                text, LocalModpackKnowledgeService::extractSearchableTokens);
        for (int i = 0; i < toks.length; i++) {
            out.add(toks[i]);
        }
    }

    private static void populateMachineMappings(
            Map<String, ItemIdentity> itemsById,
            Map<String, Object> recipeTypeToRecipeIds,
            Map<String, Set<String>> machineItemToRecipeTypes) {
        for (Map.Entry<String, List<String>> entry : KNOWN_MACHINE_TO_RECIPE_TYPES.entrySet()) {
            String key = entry.getKey();
            LinkedHashSet<String> activeTypes = new LinkedHashSet<>();
            for (String rt : entry.getValue()) {
                if (recipeTypeToRecipeIds.containsKey(rt)) {
                    activeTypes.add(rt);
                }
            }
            if (activeTypes.isEmpty()) {
                continue;
            }
            machineItemToRecipeTypes.computeIfAbsent(key, k -> new LinkedHashSet<>()).addAll(activeTypes);
            String normLookup = KnowledgeTextNormalizer.normalizeLookup(key);
            if (!normLookup.isEmpty()) {
                machineItemToRecipeTypes.computeIfAbsent(normLookup, k -> new LinkedHashSet<>()).addAll(activeTypes);
            }
            ItemIdentity item = itemsById.get(key);
            if (item != null && !item.displayName().isBlank()) {
                String dispNorm = KnowledgeTextNormalizer.normalizeLookup(item.displayName());
                if (!dispNorm.isEmpty()) {
                    machineItemToRecipeTypes.computeIfAbsent(dispNorm, k -> new LinkedHashSet<>()).addAll(activeTypes);
                }
                String dispId = fastNormalizeId(item.displayName());
                if (!dispId.isEmpty()) {
                    machineItemToRecipeTypes.computeIfAbsent(dispId, k -> new LinkedHashSet<>()).addAll(activeTypes);
                }
            }
        }
        for (String recipeType : recipeTypeToRecipeIds.keySet()) {
            machineItemToRecipeTypes.computeIfAbsent(recipeType, k -> new LinkedHashSet<>()).add(recipeType);
        }
    }

    private static final String[] EMPTY_STRINGS = new String[0];

    private static void emitCachedTagTokens(
            String tag,
            Map<String, String[]> tagTokensCache,
            String itemId,
            Map<String, Object> tokenToItemIds) {
        String[] toks = tagTokensCache.get(tag);
        if (toks == null) {
            toks = extractSearchableTokens(tag);
            tagTokensCache.put(tag, toks);
        }
        for (int i = 0; i < toks.length; i++) {
            addPosting(tokenToItemIds, toks[i], itemId);
        }
    }

    private static String fastNormalizeId(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int len = raw.length();
        int start = 0;
        while (start < len && raw.charAt(start) <= ' ') {
            start++;
        }
        int end = len;
        while (end > start && raw.charAt(end - 1) <= ' ') {
            end--;
        }
        if (start == end) {
            return "";
        }
        boolean allLowerAscii = true;
        for (int i = start; i < end; i++) {
            char ch = raw.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || ch >= 0x80) {
                allLowerAscii = false;
                break;
            }
        }
        if (allLowerAscii) {
            return (start == 0 && end == len) ? raw : raw.substring(start, end);
        }
        String trimmed = (start == 0 && end == len) ? raw : raw.substring(start, end);
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static boolean isIndexSeparator(char ch) {
        return switch (ch) {
            case ' ', '\t', '\n', '\r', '\f', '\u000B',
                    '_', '-', '/', ':', '.', ',', '\'', '"', '(', ')', '[', ']', '{', '}', '#' -> true;
            default -> false;
        };
    }

    private static boolean hasSanitizeStrippedChars(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\u00A7'
                    || (ch < 0x20 && ch != '\n' && ch != '\r' && ch != '\t')
                    || ch == 0x7F
                    || (ch >= 0x202A && ch <= 0x202E)
                    || (ch >= 0x2066 && ch <= 0x2069)) {
                return true;
            }
        }
        return false;
    }

    private static String prepareCleanForIndex(String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return "";
        }
        int len = rawText.length();
        boolean needsSanitize = len > 256;
        boolean needsLower = false;
        if (!needsSanitize) {
            for (int i = 0; i < len; i++) {
                char ch = rawText.charAt(i);
                if (ch == '\u00A7'
                        || (ch < 0x20 && ch != '\n' && ch != '\r' && ch != '\t')
                        || ch == 0x7F
                        || (ch >= 0x202A && ch <= 0x202E)
                        || (ch >= 0x2066 && ch <= 0x2069)
                        || (ch >= 0x80 && Character.isWhitespace(ch))) {
                    needsSanitize = true;
                    break;
                }
                if ((ch >= 'A' && ch <= 'Z') || (ch >= 0x80 && Character.isUpperCase(ch))) {
                    needsLower = true;
                }
            }
        }
        if (needsSanitize) {
            return KnowledgeTextNormalizer.sanitizeSingleLine(rawText, 256).toLowerCase(Locale.ROOT);
        }
        return needsLower ? rawText.toLowerCase(Locale.ROOT) : rawText;
    }

    /**
     * Zero-regex exact equivalent of {@link KnowledgeTextNormalizer#indexTokens(String)} restricted
     * to separator-free tokens reachable by {@link KnowledgeTextNormalizer#queryTokens(String)}.
     */
    private static void emitSearchableTokens(
            String rawText, String postingValue, Map<String, Object> targetMap) {
        String clean = prepareCleanForIndex(rawText);
        int len = clean.length();
        int i = 0;
        while (i < len) {
            while (i < len && isIndexSeparator(clean.charAt(i))) {
                i++;
            }
            if (i >= len) {
                break;
            }
            int start = i;
            boolean hasCjk = false;
            while (i < len && !isIndexSeparator(clean.charAt(i))) {
                char ch = clean.charAt(i);
                if (ch >= 0x3040 && KnowledgeTextNormalizer.isCjk(ch)) {
                    hasCjk = true;
                }
                i++;
            }
            String part = (start == 0 && i == len) ? clean : clean.substring(start, i);
            addPosting(targetMap, part, postingValue);
            if (hasCjk) {
                emitCjkAndNonCjkRunsIntoMap(part, postingValue, targetMap);
            }
        }
    }

    private static void emitCjkAndNonCjkRunsIntoMap(
            String part, String postingValue, Map<String, Object> targetMap) {
        int len = part.length();
        int i = 0;
        while (i < len) {
            boolean cjk = part.charAt(i) >= 0x3040 && KnowledgeTextNormalizer.isCjk(part.charAt(i));
            int runStart = i;
            i++;
            while (i < len) {
                char ch = part.charAt(i);
                boolean chCjk = ch >= 0x3040 && KnowledgeTextNormalizer.isCjk(ch);
                if (chCjk != cjk) {
                    break;
                }
                i++;
            }
            if (cjk) {
                int runLen = i - runStart;
                if (runStart > 0 || i < len) {
                    addPosting(targetMap, part.substring(runStart, i), postingValue);
                }
                for (int p = 0; p < runLen; p++) {
                    int base = runStart + p;
                    addPosting(targetMap, part.substring(base, base + 1), postingValue);
                    if (p + 2 <= runLen) {
                        addPosting(targetMap, part.substring(base, base + 2), postingValue);
                    }
                    if (p + 3 <= runLen) {
                        addPosting(targetMap, part.substring(base, base + 3), postingValue);
                    }
                }
            } else if (len > 1 && (runStart > 0 || i < len)) {
                addPosting(targetMap, part.substring(runStart, i), postingValue);
            }
        }
    }

    static String[] extractSearchableTokens(String rawText) {
        String clean = prepareCleanForIndex(rawText);
        int len = clean.length();
        if (len == 0) {
            return EMPTY_STRINGS;
        }
        LinkedHashSet<String> out = new LinkedHashSet<>(8);
        int i = 0;
        while (i < len) {
            while (i < len && isIndexSeparator(clean.charAt(i))) {
                i++;
            }
            if (i >= len) {
                break;
            }
            int start = i;
            boolean hasCjk = false;
            while (i < len && !isIndexSeparator(clean.charAt(i))) {
                char ch = clean.charAt(i);
                if (ch >= 0x3040 && KnowledgeTextNormalizer.isCjk(ch)) {
                    hasCjk = true;
                }
                i++;
            }
            String part = (start == 0 && i == len) ? clean : clean.substring(start, i);
            out.add(part);
            if (hasCjk) {
                emitCjkAndNonCjkRunsIntoSet(part, out);
            }
        }
        return out.isEmpty() ? EMPTY_STRINGS : out.toArray(new String[0]);
    }

    private static void emitCjkAndNonCjkRunsIntoSet(String part, Set<String> out) {
        int len = part.length();
        int i = 0;
        while (i < len) {
            boolean cjk = part.charAt(i) >= 0x3040 && KnowledgeTextNormalizer.isCjk(part.charAt(i));
            int runStart = i;
            i++;
            while (i < len) {
                char ch = part.charAt(i);
                boolean chCjk = ch >= 0x3040 && KnowledgeTextNormalizer.isCjk(ch);
                if (chCjk != cjk) {
                    break;
                }
                i++;
            }
            if (cjk) {
                int runLen = i - runStart;
                out.add(part.substring(runStart, i));
                for (int p = 0; p < runLen; p++) {
                    int base = runStart + p;
                    out.add(part.substring(base, base + 1));
                    if (p + 2 <= runLen) {
                        out.add(part.substring(base, base + 2));
                    }
                    if (p + 3 <= runLen) {
                        out.add(part.substring(base, base + 3));
                    }
                }
            } else if (len > 1) {
                out.add(part.substring(runStart, i));
            }
        }
    }

    private static RecipeRecord normalizeRecipe(
            RecipeRecord raw, Map<String, List<String>> inferredMechanicsCache) {
        LinkedHashSet<String> mechanics = null;
        List<String> rawMechanics = raw.unsupportedMechanics();
        if (!rawMechanics.isEmpty()) {
            mechanics = new LinkedHashSet<>(Math.max(4, rawMechanics.size() * 2));
            for (int i = 0; i < rawMechanics.size(); i++) {
                String mech = rawMechanics.get(i);
                if (mech != null && !mech.isBlank()) {
                    mechanics.add(mech.trim());
                }
            }
        }

        String type = raw.recipeType();
        boolean standardType = STANDARD_RECIPE_TYPES.contains(type);
        boolean isVanillaType = type.isEmpty() ? "minecraft".equals(raw.modNamespace()) : type.startsWith("minecraft:");
        RecipeProcessMetadata meta = raw.processMetadata();
        boolean specialDynamic = type.startsWith("minecraft:crafting_special")
                || "minecraft:smithing_trim".equals(type)
                || RecipeProcessMetadata.METHOD_REJECTED_DYNAMIC.equals(meta.extractionMethod())
                || (mechanics != null
                        && (mechanics.contains("dynamic_special_crafting")
                                || mechanics.contains("dynamic_armor_trim_output")
                                || mechanics.contains("dynamic_special_recipe")));
        if (specialDynamic) {
            if (mechanics == null) {
                mechanics = new LinkedHashSet<>(4);
            }
            mechanics.add("dynamic_special_recipe");
        } else if (!type.isEmpty() && !standardType) {
            String inferKey = type + '\0' + raw.categoryLabel();
            List<String> inferred = inferredMechanicsCache.get(inferKey);
            if (inferred == null) {
                LinkedHashSet<String> tmp = new LinkedHashSet<>(4);
                inferUnsupportedMachineMechanics(type, raw.categoryLabel(), tmp);
                inferred = List.copyOf(tmp);
                inferredMechanicsCache.put(inferKey, inferred);
            }
            if (!inferred.isEmpty()) {
                if (mechanics == null) {
                    mechanics = new LinkedHashSet<>(Math.max(4, inferred.size() * 2));
                }
                mechanics.addAll(inferred);
            }
        }

        int usableInputs = 0;
        boolean hasUnsupportedIngredient = false;
        boolean hasFluidIo = false;
        boolean hasChemicalIo = false;
        boolean hasTool = false;
        boolean hasCatalyst = false;
        List<RecipeIngredientSpec> inputs = raw.inputs();
        for (int i = 0; i < inputs.size(); i++) {
            RecipeIngredientSpec ing = inputs.get(i);
            if (ing == null || RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
                continue;
            }
            if (ing.customOrUnsupported() || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(ing.kind())) {
                hasUnsupportedIngredient = true;
                String reason = ing.unsupportedReason().isEmpty()
                        ? "custom_ingredient_unsupported"
                        : ing.unsupportedReason();
                if (mechanics == null) {
                    mechanics = new LinkedHashSet<>(4);
                }
                mechanics.add(reason);
            } else {
                usableInputs++;
                if (RecipeIngredientSpec.KIND_FLUID.equals(ing.kind())) {
                    hasFluidIo = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("fluid_mechanics");
                } else if (RecipeIngredientSpec.KIND_CHEMICAL.equals(ing.kind())) {
                    hasChemicalIo = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("gas_or_chemical_mechanics");
                }
                if (RecipeIngredientSpec.ROLE_TOOL.equals(ing.ingredientRole())) {
                    hasTool = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("tool_action_required");
                } else if (RecipeIngredientSpec.ROLE_CATALYST.equals(ing.ingredientRole())) {
                    hasCatalyst = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("catalyst_required");
                }
            }
        }

        int concreteOutputs = 0;
        boolean hasDynamicOutput = false;
        boolean hasChanceOutput = false;
        List<RecipeOutputSpec> outputs = raw.outputs();
        for (int i = 0; i < outputs.size(); i++) {
            RecipeOutputSpec out = outputs.get(i);
            if (out == null) {
                continue;
            }
            if (out.dynamicOrEmpty() || out.itemId().isEmpty()) {
                hasDynamicOutput = true;
                if (mechanics == null) {
                    mechanics = new LinkedHashSet<>(4);
                }
                mechanics.add("dynamic_or_empty_output");
            } else {
                concreteOutputs++;
                if (RecipeOutputSpec.RESOURCE_FLUID.equals(out.resourceKind())) {
                    hasFluidIo = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("fluid_mechanics");
                } else if (RecipeOutputSpec.RESOURCE_CHEMICAL.equals(out.resourceKind())) {
                    hasChemicalIo = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("gas_or_chemical_mechanics");
                }
                if (!out.isGuaranteed()) {
                    hasChanceOutput = true;
                    if (mechanics == null) {
                        mechanics = new LinkedHashSet<>(4);
                    }
                    mechanics.add("chance_based_output");
                }
            }
        }

        if (meta.requiresHeating()) {
            if (mechanics == null) {
                mechanics = new LinkedHashSet<>(4);
            }
            mechanics.add("heat_required");
        }
        if (meta.isMultiStage()) {
            if (mechanics == null) {
                mechanics = new LinkedHashSet<>(4);
            }
            mechanics.add("multiblock_or_process_mechanics");
        }

        boolean hasMechanics = mechanics != null && !mechanics.isEmpty();
        RecipeSupportLevel effective = raw.supportLevel();
        if (specialDynamic
                || concreteOutputs == 0
                || inputs.isEmpty()
                || (usableInputs == 0 && hasUnsupportedIngredient)
                || raw.supportLevel() == RecipeSupportLevel.UNSUPPORTED) {
            effective = RecipeSupportLevel.UNSUPPORTED;
        } else if ((hasMechanics
                || !standardType
                || !isVanillaType
                || hasUnsupportedIngredient
                || hasDynamicOutput
                || hasFluidIo
                || hasChemicalIo
                || hasTool
                || hasCatalyst
                || hasChanceOutput
                || meta.requiresHeating()
                || meta.isMultiStage()
                || meta.hasUnknownRequirements())
                && effective == RecipeSupportLevel.SUPPORTED) {
            effective = RecipeSupportLevel.PARTIAL;
        }

        if (effective == raw.supportLevel() && mechanicsMatchesRaw(mechanics, rawMechanics)) {
            return raw;
        }
        return raw.withNormalizedSupport(effective, hasMechanics ? List.copyOf(mechanics) : List.of());
    }

    private static boolean mechanicsMatchesRaw(LinkedHashSet<String> mechanics, List<String> rawMechanics) {
        if (mechanics == null || mechanics.isEmpty()) {
            return rawMechanics.isEmpty();
        }
        if (mechanics.size() != rawMechanics.size()) {
            return false;
        }
        int idx = 0;
        for (String m : mechanics) {
            if (!m.equals(rawMechanics.get(idx++))) {
                return false;
            }
        }
        return true;
    }

    private static void inferUnsupportedMachineMechanics(
            String recipeType, String categoryLabel, Set<String> outMechanics) {
        String combined = (recipeType + " " + categoryLabel).toLowerCase(Locale.ROOT);
        boolean addedSpecific = false;
        if (containsAny(combined, "fluid", "liquid", "tank", "mixing", "fill", "drain", "spout", "wash", "steam", "coolant")) {
            outMechanics.add("fluid_mechanics");
            addedSpecific = true;
        }
        if (containsAny(combined, "gas", "chemical", "slurry", "infus", "pigment", "isotope", "oxidiz", "dissolv", "crystalliz")) {
            outMechanics.add("gas_or_chemical_mechanics");
            addedSpecific = true;
        }
        if (containsAny(combined, "energy", "power", "fe", "rf", "eu", "kinetic", "stress", "heat", "superheat", "laser", "mana", "aura", "source")) {
            outMechanics.add("energy_or_stress_mechanics");
            addedSpecific = true;
        }
        if (containsAny(combined, "multiblock", "sequenced", "assembly", "reactor", "turbine", "fission", "fusion")) {
            outMechanics.add("multiblock_or_process_mechanics");
            addedSpecific = true;
        }
        if (!addedSpecific || outMechanics.isEmpty()) {
            outMechanics.add("machine_specific_mechanics:" + recipeType);
        } else {
            outMechanics.add("machine_specific_mechanics:" + recipeType);
        }
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private List<ItemIdentity> findMatchingItems(IndexSnapshot snap, String rawQuery) {
        String normId = fastNormalizeId(rawQuery);

        if (normId.startsWith("#")) {
            String normTag = ItemIdentity.normalizeTagId(normId);
            List<String> tagMembers = snap.tagToItems.getOrDefault(normTag, List.of());
            List<ItemIdentity> out = new ArrayList<>(tagMembers.size());
            for (int i = 0; i < tagMembers.size(); i++) {
                ItemIdentity item = snap.itemsById.get(tagMembers.get(i));
                if (item != null) {
                    out.add(item);
                }
            }
            if (out.size() > 1) {
                out.sort(Comparator.comparing(ItemIdentity::itemId));
            }
            this.lastFindMatchingItemsCandidateScanCount = out.size();
            this.lastFindMatchingItemsPostingVisits = tagMembers.size();
            return out;
        }

        int colonIdx = normId.indexOf(':');
        boolean namespacedSingleId = colonIdx > 0 && !normId.contains(" ");
        if (namespacedSingleId) {
            return findMatchingItemsNamespaced(snap, rawQuery, normId, colonIdx);
        }

        boolean hasExactId = snap.itemsById.containsKey(normId);
        Object pathObj = snap.itemsByPath.get(normId);
        List<ItemIdentity> nsMatches = snap.itemsByNamespace.get(normId);
        List<String> qTokens = KnowledgeTextNormalizer.queryTokens(rawQuery);

        String qRaw = fastSanitize200Lower(rawQuery);
        String qNorm = fastNormalizeLookup(qRaw);
        String qTag = qRaw.startsWith("#") ? ItemIdentity.normalizeTagId(qRaw) : "";
        List<String> scoreQToks = KnowledgeTextNormalizer.queryTokens(qRaw);

        // Fast zero-Set path when candidates come exclusively from a single deduplicated token posting.
        if (!hasExactId && pathObj == null && nsMatches == null && qTokens.size() == 1) {
            Object singleHits = snap.tokenToItemIds.get(qTokens.get(0));
            if (singleHits == null) {
                this.lastFindMatchingItemsCandidateScanCount = 0;
                this.lastFindMatchingItemsPostingVisits = 0;
                return List.of();
            }
            if (singleHits instanceof String hitId) {
                ItemIdentity item = snap.itemsById.get(hitId);
                this.lastFindMatchingItemsPostingVisits = 1;
                if (item == null) {
                    this.lastFindMatchingItemsCandidateScanCount = 0;
                    return List.of();
                }
                this.lastFindMatchingItemsCandidateScanCount = 1;
                int score = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, item);
                return score > 0 ? List.of(item) : List.of();
            }
            String[] hitIds = (String[]) singleHits;
            List<ScoredItem> scored = new ArrayList<>(Math.min(hitIds.length, 64));
            int itemsScored = 0;
            for (int i = 0; i < hitIds.length; i++) {
                ItemIdentity item = snap.itemsById.get(hitIds[i]);
                if (item == null) {
                    continue;
                }
                itemsScored++;
                int score = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, item);
                if (score > 0) {
                    scored.add(new ScoredItem(item, score));
                }
            }
            this.lastFindMatchingItemsCandidateScanCount = itemsScored;
            this.lastFindMatchingItemsPostingVisits = hitIds.length;
            return sortAndExtractItems(scored);
        }

        int estSize = (hasExactId ? 1 : 0)
                + (pathObj instanceof ItemIdentity ? 1 : (pathObj instanceof ItemIdentity[] arr ? arr.length : 0))
                + (nsMatches == null ? 0 : nsMatches.size());
        for (int t = 0; t < qTokens.size(); t++) {
            estSize += postingSize(snap.tokenToItemIds.get(qTokens.get(t)));
        }
        LinkedHashSet<String> candidateIds = new LinkedHashSet<>(Math.max(16, (int) (estSize / 0.75f) + 1));
        int postingVisits = 0;
        if (hasExactId) {
            candidateIds.add(normId);
        }
        if (pathObj instanceof ItemIdentity singleItem) {
            candidateIds.add(singleItem.itemId());
            postingVisits++;
        } else if (pathObj instanceof ItemIdentity[] multiItems) {
            for (int i = 0; i < multiItems.length; i++) {
                candidateIds.add(multiItems[i].itemId());
            }
            postingVisits += multiItems.length;
        }
        if (nsMatches != null) {
            for (int i = 0; i < nsMatches.size(); i++) {
                candidateIds.add(nsMatches.get(i).itemId());
            }
            postingVisits += nsMatches.size();
        }
        for (int t = 0; t < qTokens.size(); t++) {
            Object hits = snap.tokenToItemIds.get(qTokens.get(t));
            if (hits instanceof String hitId) {
                candidateIds.add(hitId);
                postingVisits++;
            } else if (hits instanceof String[] hitIds) {
                for (int i = 0; i < hitIds.length; i++) {
                    candidateIds.add(hitIds[i]);
                }
                postingVisits += hitIds.length;
            }
        }

        List<ScoredItem> scored = new ArrayList<>(candidateIds.size());
        int itemsScored = 0;
        for (String itemId : candidateIds) {
            ItemIdentity item = snap.itemsById.get(itemId);
            if (item == null) {
                continue;
            }
            itemsScored++;
            int score = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, item);
            if (score > 0) {
                scored.add(new ScoredItem(item, score));
            }
        }
        this.lastFindMatchingItemsCandidateScanCount = itemsScored;
        this.lastFindMatchingItemsPostingVisits = postingVisits;
        return sortAndExtractItems(scored);
    }

    private List<ItemIdentity> findMatchingItemsNamespaced(
            IndexSnapshot snap, String rawQuery, String normId, int colonIdx) {
        String reqNs = normId.substring(0, colonIdx);
        String reqPath = normId.substring(colonIdx + 1);
        List<ItemIdentity> nsItems = snap.itemsByNamespace.get(reqNs);
        int nsSize = nsItems == null ? 0 : nsItems.size();

        List<ScoredItem> scored = new ArrayList<>(4);
        int itemsScored = 0;
        int postingVisits = 0;

        String qRaw = fastSanitize200Lower(rawQuery);
        String qNorm = null;
        String qTag = null;
        List<String> scoreQToks = null;

        ItemIdentity exactItem = snap.itemsById.get(normId);
        if (exactItem != null) {
            itemsScored++;
            int exactScore;
            if (exactItem.itemId().equals(qRaw)) {
                exactScore = 1000;
            } else {
                qNorm = fastNormalizeLookup(qRaw);
                qTag = qRaw.startsWith("#") ? ItemIdentity.normalizeTagId(qRaw) : "";
                scoreQToks = KnowledgeTextNormalizer.queryTokens(qRaw);
                exactScore = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, exactItem);
            }
            if (exactScore > 0) {
                scored.add(new ScoredItem(exactItem, exactScore));
            }
        }

        List<String> reqPathTokens = KnowledgeTextNormalizer.queryTokens(reqPath);
        if (nsSize == 0 || reqPathTokens.isEmpty()) {
            this.lastFindMatchingItemsCandidateScanCount = itemsScored;
            this.lastFindMatchingItemsPostingVisits = postingVisits;
            return sortAndExtractItems(scored);
        }

        int tokCount = reqPathTokens.size();
        Object[] postings = new Object[tokCount];
        int[] postingSizes = new int[tokCount];
        long tokenSum = 0L;
        for (int i = 0; i < tokCount; i++) {
            Object p = snap.tokenToItemIds.get(reqPathTokens.get(i));
            postings[i] = p;
            int sz = postingSize(p);
            postingSizes[i] = sz;
            tokenSum += sz;
        }
        if (tokenSum == 0L) {
            this.lastFindMatchingItemsCandidateScanCount = itemsScored;
            this.lastFindMatchingItemsPostingVisits = postingVisits;
            return sortAndExtractItems(scored);
        }

        boolean fastFilterSafe = isFastAsciiLowerFilterSafe(rawQuery, reqPathTokens);
        String[] filterTokens = fastFilterSafe
                ? buildOrderedFilterTokens(reqNs, reqPathTokens, postingSizes)
                : EMPTY_STRINGS;

        if (tokenSum <= nsSize) {
            String nsPrefix = reqNs + ":";
            Set<String> seen = tokCount > 1 ? new java.util.HashSet<>(16) : null;
            for (int t = 0; t < tokCount; t++) {
                Object p = postings[t];
                if (p instanceof String hitId) {
                    postingVisits++;
                    if (hitId.startsWith(nsPrefix)
                            && !hitId.equals(normId)
                            && (seen == null || seen.add(hitId))) {
                        ItemIdentity item = snap.itemsById.get(hitId);
                        if (item != null
                                && (!fastFilterSafe || fastMayMatchAllTokens(item, filterTokens))) {
                            if (qNorm == null) {
                                qNorm = fastNormalizeLookup(qRaw);
                                qTag = qRaw.startsWith("#") ? ItemIdentity.normalizeTagId(qRaw) : "";
                                scoreQToks = KnowledgeTextNormalizer.queryTokens(qRaw);
                            }
                            itemsScored++;
                            int score = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, item);
                            if (score >= 540) {
                                scored.add(new ScoredItem(item, score));
                            }
                        }
                    }
                } else if (p instanceof String[] hitIds) {
                    for (int i = 0; i < hitIds.length; i++) {
                        String hitId = hitIds[i];
                        postingVisits++;
                        if (hitId.startsWith(nsPrefix)
                                && !hitId.equals(normId)
                                && (seen == null || seen.add(hitId))) {
                            ItemIdentity item = snap.itemsById.get(hitId);
                            if (item != null
                                    && (!fastFilterSafe || fastMayMatchAllTokens(item, filterTokens))) {
                                if (qNorm == null) {
                                    qNorm = fastNormalizeLookup(qRaw);
                                    qTag = qRaw.startsWith("#") ? ItemIdentity.normalizeTagId(qRaw) : "";
                                    scoreQToks = KnowledgeTextNormalizer.queryTokens(qRaw);
                                }
                                itemsScored++;
                                int score = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, item);
                                if (score >= 540) {
                                    scored.add(new ScoredItem(item, score));
                                }
                            }
                        }
                    }
                }
            }
        } else {
            for (int i = 0; i < nsSize; i++) {
                ItemIdentity item = nsItems.get(i);
                if (item.itemId().equals(normId)) {
                    continue;
                }
                postingVisits++;
                if (fastFilterSafe && !fastMayMatchAllTokens(item, filterTokens)) {
                    continue;
                }
                if (!itemHasAnyExactToken(item, snap.itemToTags.get(item.itemId()), reqPathTokens)) {
                    continue;
                }
                if (qNorm == null) {
                    qNorm = fastNormalizeLookup(qRaw);
                    qTag = qRaw.startsWith("#") ? ItemIdentity.normalizeTagId(qRaw) : "";
                    scoreQToks = KnowledgeTextNormalizer.queryTokens(qRaw);
                }
                itemsScored++;
                int score = fastScoreItemMatch(qRaw, qNorm, qTag, scoreQToks, item);
                if (score >= 540) {
                    scored.add(new ScoredItem(item, score));
                }
            }
        }

        this.lastFindMatchingItemsCandidateScanCount = itemsScored;
        this.lastFindMatchingItemsPostingVisits = postingVisits;
        return sortAndExtractItems(scored);
    }

    private static String fastSanitize200Lower(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int len = raw.length();
        if (len > 200) {
            return KnowledgeTextNormalizer.sanitizeSingleLine(raw, 200).toLowerCase(Locale.ROOT);
        }
        char first = raw.charAt(0);
        char last = raw.charAt(len - 1);
        if (Character.isWhitespace(first) || Character.isWhitespace(last)) {
            return KnowledgeTextNormalizer.sanitizeSingleLine(raw, 200).toLowerCase(Locale.ROOT);
        }
        boolean needsLower = false;
        boolean prevSpace = false;
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7'
                    || ch < 0x20
                    || ch == 0x7F
                    || (ch >= 0x202A && ch <= 0x202E)
                    || (ch >= 0x2066 && ch <= 0x2069)
                    || (ch >= 0x80 && Character.isWhitespace(ch))) {
                return KnowledgeTextNormalizer.sanitizeSingleLine(raw, 200).toLowerCase(Locale.ROOT);
            }
            if (ch == ' ') {
                if (prevSpace) {
                    return KnowledgeTextNormalizer.sanitizeSingleLine(raw, 200).toLowerCase(Locale.ROOT);
                }
                prevSpace = true;
            } else {
                prevSpace = false;
                if ((ch >= 'A' && ch <= 'Z') || (ch >= 0x80 && Character.isUpperCase(ch))) {
                    needsLower = true;
                }
            }
        }
        return needsLower ? raw.toLowerCase(Locale.ROOT) : raw;
    }

    static String fastNormalizeLookup(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String clean = prepareCleanForIndex(raw);
        int len = clean.length();
        if (len == 0) {
            return "";
        }
        boolean alreadyNormalized = !isIndexSeparator(clean.charAt(0)) && !isIndexSeparator(clean.charAt(len - 1));
        if (alreadyNormalized) {
            boolean prevSpace = false;
            for (int i = 0; i < len; i++) {
                char ch = clean.charAt(i);
                if (ch == ' ') {
                    if (prevSpace) {
                        alreadyNormalized = false;
                        break;
                    }
                    prevSpace = true;
                } else if (isIndexSeparator(ch)) {
                    alreadyNormalized = false;
                    break;
                } else {
                    prevSpace = false;
                }
            }
            if (alreadyNormalized) {
                return clean;
            }
        }
        StringBuilder sb = new StringBuilder(len);
        boolean prevSpace = false;
        for (int i = 0; i < len; i++) {
            char ch = clean.charAt(i);
            if (isIndexSeparator(ch)) {
                if (!prevSpace && sb.length() > 0) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(ch);
                prevSpace = false;
            }
        }
        int outLen = sb.length();
        if (outLen > 0 && sb.charAt(outLen - 1) == ' ') {
            sb.setLength(outLen - 1);
        }
        return sb.toString();
    }

    /**
     * Zero-regex hoisted equivalent of {@link KnowledgeTextNormalizer#scoreItemMatch(String, ItemIdentity)}.
     */
    private static int fastScoreItemMatch(
            String qRaw, String qNorm, String qTag, List<String> qToks, ItemIdentity item) {
        if (item == null || qRaw.isEmpty()) {
            return 0;
        }
        if (!qTag.isEmpty()) {
            return item.tags().contains(qTag) ? 850 : 0;
        }
        String id = item.itemId();
        if (id.equals(qRaw)) {
            return 1000;
        }
        String name = fastSanitize200Lower(item.displayName());
        String nameNorm = fastNormalizeLookup(name);
        if ((!name.isEmpty() && name.equals(qRaw)) || (!nameNorm.isEmpty() && nameNorm.equals(qNorm))) {
            return 920;
        }
        String path = item.path();
        String pathNorm = fastNormalizeLookup(path);
        if (path.equals(qRaw) || (!pathNorm.isEmpty() && pathNorm.equals(qNorm))) {
            return 880;
        }
        if (!name.isEmpty() && name.startsWith(qRaw)) {
            return 760;
        }
        if ((!name.isEmpty() && name.contains(qRaw))
                || (!nameNorm.isEmpty() && !qNorm.isEmpty() && nameNorm.contains(qNorm))) {
            return 700;
        }
        if (id.contains(qRaw) || (!pathNorm.isEmpty() && !qNorm.isEmpty() && pathNorm.contains(qNorm))) {
            return 620;
        }
        String ns = item.namespace();
        if (ns.equals(qRaw)) {
            return 450;
        }
        if (!qToks.isEmpty()) {
            int hits = 0;
            for (int i = 0; i < qToks.size(); i++) {
                String tok = qToks.get(i);
                if (nameNorm.contains(tok) || pathNorm.contains(tok) || ns.contains(tok)) {
                    hits++;
                }
            }
            if (hits == qToks.size()) {
                return 540;
            }
            if (hits > 0 && hits * 2 >= qToks.size()) {
                return 320 + hits;
            }
        }
        List<String> tags = item.tags();
        for (int i = 0; i < tags.size(); i++) {
            String tag = tags.get(i);
            if (tag.equals(qRaw) || (!qNorm.isEmpty() && fastNormalizeLookup(tag).contains(qNorm))) {
                return 260;
            }
        }
        return 0;
    }

    private static List<ItemIdentity> sortAndExtractItems(List<ScoredItem> scored) {
        int n = scored.size();
        if (n == 0) {
            return List.of();
        }
        if (n == 1) {
            return List.of(scored.get(0).item);
        }
        scored.sort((a, b) -> {
            int cmp = Integer.compare(b.score, a.score);
            if (cmp != 0) {
                return cmp;
            }
            return a.item.itemId().compareTo(b.item.itemId());
        });
        List<ItemIdentity> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(scored.get(i).item);
        }
        return out;
    }

    private static boolean isFastAsciiLowerFilterSafe(String rawQuery, List<String> reqPathTokens) {
        if (rawQuery == null || rawQuery.length() > 200 || hasSanitizeStrippedChars(rawQuery)) {
            return false;
        }
        for (int i = 0; i < reqPathTokens.size(); i++) {
            String tok = reqPathTokens.get(i);
            for (int j = 0; j < tok.length(); j++) {
                char ch = tok.charAt(j);
                if (ch >= 0x80 || (ch >= 'A' && ch <= 'Z')) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String[] buildOrderedFilterTokens(
            String reqNs, List<String> reqPathTokens, int[] postingSizes) {
        int n = reqPathTokens.size();
        String[] toks = new String[n];
        int[] szs = new int[n];
        int kept = 0;
        for (int i = 0; i < n; i++) {
            String tok = reqPathTokens.get(i);
            if (!reqNs.contains(tok)) {
                toks[kept] = tok;
                szs[kept] = postingSizes[i];
                kept++;
            }
        }
        if (kept == 0) {
            return EMPTY_STRINGS;
        }
        // Insertion sort by ascending posting size so rarest token rejects first.
        for (int i = 1; i < kept; i++) {
            String tk = toks[i];
            int sz = szs[i];
            int j = i - 1;
            while (j >= 0 && szs[j] > sz) {
                toks[j + 1] = toks[j];
                szs[j + 1] = szs[j];
                j--;
            }
            toks[j + 1] = tk;
            szs[j + 1] = sz;
        }
        return kept == n ? toks : Arrays.copyOf(toks, kept);
    }

    private static boolean fastMayMatchAllTokens(ItemIdentity item, String[] orderedLowerAsciiTokens) {
        if (orderedLowerAsciiTokens.length == 0) {
            return true;
        }
        String displayName = item.displayName();
        if (hasSanitizeStrippedChars(displayName)) {
            return true;
        }
        String path = item.path();
        for (int i = 0; i < orderedLowerAsciiTokens.length; i++) {
            String tok = orderedLowerAsciiTokens[i];
            if (!path.contains(tok) && !containsAsciiIgnoreCase(displayName, tok)) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsAsciiIgnoreCase(String haystack, String lowerAsciiNeedle) {
        if (haystack == null) {
            return false;
        }
        int nLen = lowerAsciiNeedle.length();
        if (nLen == 0) {
            return true;
        }
        int maxStart = haystack.length() - nLen;
        if (maxStart < 0) {
            return false;
        }
        char first = lowerAsciiNeedle.charAt(0);
        for (int i = 0; i <= maxStart; i++) {
            char ch = haystack.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                ch = (char) (ch + 32);
            }
            if (ch != first) {
                continue;
            }
            boolean match = true;
            for (int j = 1; j < nLen; j++) {
                char hc = haystack.charAt(i + j);
                if (hc >= 'A' && hc <= 'Z') {
                    hc = (char) (hc + 32);
                }
                if (hc != lowerAsciiNeedle.charAt(j)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return true;
            }
        }
        return false;
    }

    private static boolean itemHasAnyExactToken(
            ItemIdentity item, Object itemTagsObj, List<String> reqPathTokens) {
        if (textHasAnyExactToken(item.itemId(), reqPathTokens)) {
            return true;
        }
        String displayName = item.displayName();
        if (!displayName.isEmpty()
                && !displayName.equals(item.itemId())
                && textHasAnyExactToken(displayName, reqPathTokens)) {
            return true;
        }
        if (itemTagsObj instanceof String singleTag) {
            return textHasAnyExactToken(singleTag, reqPathTokens);
        } else if (itemTagsObj instanceof String[] tags) {
            for (int i = 0; i < tags.length; i++) {
                if (textHasAnyExactToken(tags[i], reqPathTokens)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean textHasAnyExactToken(String rawText, List<String> targets) {
        String[] toks = extractSearchableTokens(rawText);
        for (int i = 0; i < toks.length; i++) {
            String tok = toks[i];
            for (int j = 0; j < targets.size(); j++) {
                if (tok.equals(targets.get(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    private LinkedHashSet<String> collectCandidateRecipeIdsForOutput(IndexSnapshot snap, String rawQuery) {
        LinkedHashSet<String> recipeIds = new LinkedHashSet<>();
        String normId = fastNormalizeId(rawQuery);

        // 1. Direct exact output itemId hit.
        addAllPostings(snap.outputItemToRecipeIds.get(normId), recipeIds);

        // 2. Tag query (#minecraft:planks -> recipes producing any member item).
        if (normId.startsWith("#")) {
            String tag = ItemIdentity.normalizeTagId(normId);
            List<String> members = snap.tagToItems.getOrDefault(tag, List.of());
            for (int i = 0; i < members.size(); i++) {
                addAllPostings(snap.outputItemToRecipeIds.get(members.get(i)), recipeIds);
            }
            return recipeIds;
        }

        // 3. Matched registered items by EN/ZH name, path, or token.
        List<ItemIdentity> matchedItems = findMatchingItems(snap, rawQuery);
        for (int i = 0; i < matchedItems.size(); i++) {
            addAllPostings(snap.outputItemToRecipeIds.get(matchedItems.get(i).itemId()), recipeIds);
        }

        // 4. Output tokens directly (covers outputs not duplicated in registeredItems).
        if (recipeIds.isEmpty()) {
            List<String> qTokens = KnowledgeTextNormalizer.queryTokens(rawQuery);
            if (!qTokens.isEmpty()) {
                int tokCount = qTokens.size();
                Object[] postings = new Object[tokCount];
                int[] postingSizes = new int[tokCount];
                boolean anyHits = false;
                for (int t = 0; t < tokCount; t++) {
                    Object p = snap.outputTokenToRecipeIds.get(qTokens.get(t));
                    postings[t] = p;
                    int sz = postingSize(p);
                    postingSizes[t] = sz;
                    if (sz > 0) {
                        anyHits = true;
                    }
                }
                if (anyHits) {
                    String qNorm = fastNormalizeLookup(rawQuery);
                    boolean fastAsciiSafe = isFastAsciiLowerFilterSafe(rawQuery, qTokens);
                    String[] orderedAsciiTokens = fastAsciiSafe
                            ? buildOrderedOutputFilterTokens(qTokens, postingSizes)
                            : EMPTY_STRINGS;
                    for (int t = 0; t < tokCount; t++) {
                        Object hits = postings[t];
                        if (hits instanceof String rid) {
                            if (!recipeIds.contains(rid)) {
                                RecipeRecord rec = snap.recipesById.get(rid);
                                if (rec != null
                                        && outputMatchesQueryFast(
                                                rec, qNorm, qTokens, fastAsciiSafe, orderedAsciiTokens)) {
                                    recipeIds.add(rid);
                                }
                            }
                        } else if (hits instanceof String[] rids) {
                            for (int i = 0; i < rids.length; i++) {
                                String rid = rids[i];
                                if (!recipeIds.contains(rid)) {
                                    RecipeRecord rec = snap.recipesById.get(rid);
                                    if (rec != null
                                            && outputMatchesQueryFast(
                                                    rec, qNorm, qTokens, fastAsciiSafe, orderedAsciiTokens)) {
                                        recipeIds.add(rid);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return recipeIds;
    }

    private static String[] buildOrderedOutputFilterTokens(List<String> qTokens, int[] postingSizes) {
        int n = qTokens.size();
        String[] toks = new String[n];
        int[] szs = new int[n];
        for (int i = 0; i < n; i++) {
            toks[i] = qTokens.get(i);
            szs[i] = postingSizes[i];
        }
        for (int i = 1; i < n; i++) {
            String tk = toks[i];
            int sz = szs[i];
            int j = i - 1;
            while (j >= 0 && szs[j] > sz) {
                toks[j + 1] = toks[j];
                szs[j + 1] = szs[j];
                j--;
            }
            toks[j + 1] = tk;
            szs[j + 1] = sz;
        }
        return toks;
    }

    private static boolean outputMatchesQueryFast(
            RecipeRecord recipe,
            String qNorm,
            List<String> qTokens,
            boolean fastAsciiSafe,
            String[] orderedAsciiTokens) {
        List<RecipeOutputSpec> outputs = recipe.outputs();
        for (int o = 0; o < outputs.size(); o++) {
            RecipeOutputSpec out = outputs.get(o);
            if (out == null || out.dynamicOrEmpty()) {
                continue;
            }
            String outItemId = out.itemId();
            String outDisplayName = out.displayName();
            if (fastAsciiSafe
                    && orderedAsciiTokens.length > 0
                    && outItemId.length() + 1 + outDisplayName.length() <= 256
                    && !hasSanitizeStrippedChars(outDisplayName)) {
                boolean allPresent = true;
                for (int i = 0; i < orderedAsciiTokens.length; i++) {
                    String tok = orderedAsciiTokens[i];
                    if (!outItemId.contains(tok) && !containsAsciiIgnoreCase(outDisplayName, tok)) {
                        allPresent = false;
                        break;
                    }
                }
                if (!allPresent) {
                    continue;
                }
            }
            String combined = fastNormalizeLookup(outItemId + " " + outDisplayName);
            if (!qNorm.isEmpty() && combined.contains(qNorm)) {
                return true;
            }
            if (!qTokens.isEmpty()) {
                boolean allToks = true;
                for (int i = 0; i < qTokens.size(); i++) {
                    if (!combined.contains(qTokens.get(i))) {
                        allToks = false;
                        break;
                    }
                }
                if (allToks) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<UsageCandidate> collectCandidateUsages(IndexSnapshot snap, String rawQuery) {
        this.lastFindItemUsesCandidateScanCount = 0;
        String normId = fastNormalizeId(rawQuery);
        Map<String, UsageCandidate> bestByRecipeId = new LinkedHashMap<>();

        if (normId.startsWith("#")) {
            String tag = ItemIdentity.normalizeTagId(normId);
            Object directTagRids = snap.inputTagToRecipeIds.get(tag);
            if (directTagRids instanceof String rid) {
                RecipeRecord rec = snap.recipesById.get(rid);
                if (rec != null) {
                    bestByRecipeId.put(rid, new UsageCandidate(rec, "TAG_INGREDIENT", 900));
                }
            } else if (directTagRids instanceof String[] rids) {
                for (int i = 0; i < rids.length; i++) {
                    String rid = rids[i];
                    RecipeRecord rec = snap.recipesById.get(rid);
                    if (rec != null) {
                        bestByRecipeId.put(rid, new UsageCandidate(rec, "TAG_INGREDIENT", 900));
                    }
                }
            }
            Set<String> relatedTags = null;
            List<String> members = snap.tagToItems.getOrDefault(tag, List.of());
            for (int m = 0; m < members.size(); m++) {
                String member = members.get(m);
                Object memberDirectRids = snap.inputItemToRecipeIds.get(member);
                if (memberDirectRids instanceof String rid) {
                    if (!bestByRecipeId.containsKey(rid)) {
                        RecipeRecord rec = snap.recipesById.get(rid);
                        if (rec != null) {
                            bestByRecipeId.put(rid, new UsageCandidate(rec, "TAG_MEMBER_INGREDIENT", 800));
                        }
                    }
                } else if (memberDirectRids instanceof String[] rids) {
                    for (int i = 0; i < rids.length; i++) {
                        String rid = rids[i];
                        if (!bestByRecipeId.containsKey(rid)) {
                            RecipeRecord rec = snap.recipesById.get(rid);
                            if (rec != null) {
                                bestByRecipeId.put(rid, new UsageCandidate(rec, "TAG_MEMBER_INGREDIENT", 800));
                            }
                        }
                    }
                }
                Object memberTagsObj = snap.itemToTags.get(member);
                if (memberTagsObj instanceof String otherTag) {
                    if (!otherTag.equals(tag)) {
                        if (relatedTags == null) {
                            relatedTags = new LinkedHashSet<>();
                        }
                        relatedTags.add(otherTag);
                    }
                } else if (memberTagsObj instanceof String[] otherTags) {
                    for (int t = 0; t < otherTags.length; t++) {
                        String otherTag = otherTags[t];
                        if (!otherTag.equals(tag)) {
                            if (relatedTags == null) {
                                relatedTags = new LinkedHashSet<>();
                            }
                            relatedTags.add(otherTag);
                        }
                    }
                }
            }
            if (relatedTags != null) {
                for (String otherTag : relatedTags) {
                    Object otherTagRids = snap.inputTagToRecipeIds.get(otherTag);
                    if (otherTagRids instanceof String rid) {
                        addTransitiveTagUsage(snap, rid, otherTag, bestByRecipeId);
                    } else if (otherTagRids instanceof String[] rids) {
                        for (int i = 0; i < rids.length; i++) {
                            addTransitiveTagUsage(snap, rids[i], otherTag, bestByRecipeId);
                        }
                    }
                }
            }
            return new ArrayList<>(bestByRecipeId.values());
        }

        // Exact item/fluid/chemical ID hit (direct input + tag membership)
        addUsagesForItemId(snap, normId, 1000, bestByRecipeId);

        boolean namespacedSingleId = normId.contains(":") && !normId.contains(" ");
        if (!namespacedSingleId || (bestByRecipeId.isEmpty() && !snap.itemsById.containsKey(normId))) {
            // Also match items by name/path/token
            List<ItemIdentity> matchedItems = findMatchingItems(snap, rawQuery);
            this.lastFindItemUsesCandidateScanCount = this.lastFindMatchingItemsCandidateScanCount;
            for (int i = 0; i < matchedItems.size(); i++) {
                ItemIdentity item = matchedItems.get(i);
                int score = item.itemId().equals(normId) ? 1000 : 750;
                addUsagesForItemId(snap, item.itemId(), score, bestByRecipeId);
            }
        }

        // If query matched a tag directly without leading '#'
        String bareTag = ItemIdentity.normalizeTagId(normId);
        Object bareTagRids = snap.inputTagToRecipeIds.get(bareTag);
        if (bareTagRids instanceof String rid) {
            if (!bestByRecipeId.containsKey(rid)) {
                RecipeRecord rec = snap.recipesById.get(rid);
                if (rec != null) {
                    String tagRole = determineRoleForTag(rec, bareTag);
                    bestByRecipeId.put(rid, new UsageCandidate(rec, tagRole, 700));
                }
            }
        } else if (bareTagRids instanceof String[] rids) {
            for (int i = 0; i < rids.length; i++) {
                String rid = rids[i];
                if (!bestByRecipeId.containsKey(rid)) {
                    RecipeRecord rec = snap.recipesById.get(rid);
                    if (rec != null) {
                        String tagRole = determineRoleForTag(rec, bareTag);
                        bestByRecipeId.put(rid, new UsageCandidate(rec, tagRole, 700));
                    }
                }
            }
        }
        return new ArrayList<>(bestByRecipeId.values());
    }

    private static void addTransitiveTagUsage(
            IndexSnapshot snap, String rid, String otherTag, Map<String, UsageCandidate> bestByRecipeId) {
        if (bestByRecipeId.containsKey(rid)) {
            return;
        }
        RecipeRecord rec = snap.recipesById.get(rid);
        if (rec != null && hasNonFluidTagInput(rec, otherTag)) {
            bestByRecipeId.put(rid, new UsageCandidate(rec, "TAG_MEMBER_INGREDIENT", 800));
        }
    }

    private static boolean hasNonFluidTagInput(RecipeRecord rec, String tagId) {
        List<RecipeIngredientSpec> inputs = rec.inputs();
        for (int i = 0; i < inputs.size(); i++) {
            RecipeIngredientSpec ing = inputs.get(i);
            if (ing != null && !ing.isFluidOrChemical() && tagId.equals(ing.tagId())) {
                return true;
            }
        }
        List<RecipeStageSpec> stages = rec.processMetadata().stages();
        for (int s = 0; s < stages.size(); s++) {
            RecipeStageSpec stage = stages.get(s);
            if (stage == null) {
                continue;
            }
            List<RecipeIngredientSpec> sInputs = stage.inputs();
            for (int i = 0; i < sInputs.size(); i++) {
                RecipeIngredientSpec ing = sInputs.get(i);
                if (ing != null && !ing.isFluidOrChemical() && tagId.equals(ing.tagId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private Set<String> resolveMachineRecipeTypesInternal(IndexSnapshot snap, String query) {
        String normId = fastNormalizeId(query);
        String normLookup = KnowledgeTextNormalizer.normalizeLookup(query);
        LinkedHashSet<String> resolved = new LinkedHashSet<>();

        if (snap.recipeTypeToRecipeIds.containsKey(normId)) {
            resolved.add(normId);
        }
        Set<String> direct = snap.machineItemToRecipeTypes.get(normId);
        if (direct != null) {
            resolved.addAll(direct);
        }
        Set<String> lookupDirect = snap.machineItemToRecipeTypes.get(normLookup);
        if (lookupDirect != null) {
            resolved.addAll(lookupDirect);
        }
        if (resolved.isEmpty()) {
            for (ItemIdentity matched : findMatchingItems(snap, query)) {
                if (KnowledgeTextNormalizer.scoreItemMatch(query, matched) < 620) {
                    continue;
                }
                Set<String> itemTypes = snap.machineItemToRecipeTypes.get(matched.itemId());
                if (itemTypes != null) {
                    resolved.addAll(itemTypes);
                }
                if (resolved.size() >= 6) {
                    break;
                }
            }
        }
        return resolved;
    }

    private LinkedHashSet<String> collectCandidateRecipeIdsForProcess(IndexSnapshot snap, String query) {
        LinkedHashSet<String> recipeIds = new LinkedHashSet<>();
        String normId = fastNormalizeId(query);

        RecipeRecord exactRecipe = snap.recipesById.get(normId);
        if (exactRecipe != null) {
            recipeIds.add(exactRecipe.recipeId());
            return recipeIds;
        }

        Set<String> machineTypes = resolveMachineRecipeTypesInternal(snap, query);
        for (String rt : machineTypes) {
            addAllPostings(snap.recipeTypeToRecipeIds.get(rt), recipeIds);
        }
        if (!recipeIds.isEmpty()) {
            return recipeIds;
        }

        List<String> tokens = KnowledgeTextNormalizer.queryTokens(query);
        if (tokens.isEmpty()) {
            return recipeIds;
        }
        Map<String, Integer> hitCounts = new LinkedHashMap<>();
        int significantTokens = 0;
        for (int t = 0; t < tokens.size(); t++) {
            String tok = tokens.get(t);
            if (tok.length() < 2 && !KnowledgeTextNormalizer.isCjk(tok.charAt(0))) {
                continue;
            }
            significantTokens++;
            Object hits = snap.processTokenToRecipeIds.get(tok);
            if (hits instanceof String rid) {
                hitCounts.merge(rid, 1, Integer::sum);
            } else if (hits instanceof String[] rids) {
                for (int i = 0; i < rids.length; i++) {
                    hitCounts.merge(rids[i], 1, Integer::sum);
                }
            }
        }
        int minHits = significantTokens <= 1 ? 1 : Math.max(1, (significantTokens + 1) / 2);
        for (Map.Entry<String, Integer> entry : hitCounts.entrySet()) {
            if (entry.getValue() >= minHits) {
                recipeIds.add(entry.getKey());
            }
        }
        return recipeIds;
    }

    private static void addUsagesForItemId(
            IndexSnapshot snap,
            String itemId,
            int baseScore,
            Map<String, UsageCandidate> out) {
        if (itemId == null || itemId.isEmpty()) {
            return;
        }
        Object itemTagsObj = snap.itemToTags.get(itemId);
        Object directObj = snap.inputItemToRecipeIds.get(itemId);
        if (directObj instanceof String rid) {
            addDirectUsageForItem(snap, itemId, itemTagsObj, rid, baseScore, out);
        } else if (directObj instanceof String[] rids) {
            for (int i = 0; i < rids.length; i++) {
                addDirectUsageForItem(snap, itemId, itemTagsObj, rids[i], baseScore, out);
            }
        }
        if (itemTagsObj instanceof String tag) {
            addTagUsagesForItem(snap, tag, baseScore, out);
        } else if (itemTagsObj instanceof String[] tags) {
            for (int i = 0; i < tags.length; i++) {
                addTagUsagesForItem(snap, tags[i], baseScore, out);
            }
        }
    }

    private static void addDirectUsageForItem(
            IndexSnapshot snap,
            String itemId,
            Object itemTagsObj,
            String rid,
            int baseScore,
            Map<String, UsageCandidate> out) {
        RecipeRecord rec = snap.recipesById.get(rid);
        if (rec == null) {
            return;
        }
        String role = determineRoleForItem(rec, itemId, itemTagsObj);
        int score = ("TAG_INGREDIENT".equals(role) || "TRANSITIONAL_ITEM".equals(role))
                ? Math.max(0, baseScore - 20)
                : baseScore;
        UsageCandidate prev = out.get(rid);
        if (prev == null || score > prev.directMatchScore) {
            out.put(rid, new UsageCandidate(rec, role, score));
        }
    }

    private static void addTagUsagesForItem(
            IndexSnapshot snap,
            String tag,
            int baseScore,
            Map<String, UsageCandidate> out) {
        Object tagRidsObj = snap.inputTagToRecipeIds.get(tag);
        if (tagRidsObj instanceof String rid) {
            addSingleTagUsageForItem(snap, tag, rid, baseScore, out);
        } else if (tagRidsObj instanceof String[] rids) {
            for (int i = 0; i < rids.length; i++) {
                addSingleTagUsageForItem(snap, tag, rids[i], baseScore, out);
            }
        }
    }

    private static void addSingleTagUsageForItem(
            IndexSnapshot snap,
            String tag,
            String rid,
            int baseScore,
            Map<String, UsageCandidate> out) {
        UsageCandidate prev = out.get(rid);
        if (prev != null && prev.directMatchScore >= baseScore) {
            return;
        }
        RecipeRecord rec = snap.recipesById.get(rid);
        if (rec == null) {
            return;
        }
        String tagRole = determineRoleForTag(rec, tag);
        int score = ("TAG_INGREDIENT".equals(tagRole)
                || RecipeIngredientSpec.KIND_FLUID.equals(tagRole)
                || RecipeIngredientSpec.KIND_CHEMICAL.equals(tagRole))
                ? Math.max(0, baseScore - 20)
                : baseScore;
        if (prev == null || score > prev.directMatchScore) {
            out.put(rid, new UsageCandidate(rec, tagRole, score));
        }
    }

    private static boolean itemTagsContains(Object itemTagsObj, String tagId) {
        if (itemTagsObj == null || tagId == null) {
            return false;
        }
        if (itemTagsObj instanceof String single) {
            return tagId.equals(single);
        }
        if (itemTagsObj instanceof String[] tags) {
            for (int i = 0; i < tags.length; i++) {
                if (tagId.equals(tags[i])) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String determineRoleForItem(RecipeRecord recipe, String itemId, Object itemTagsObj) {
        String tagFallback = null;
        for (RecipeIngredientSpec ing : recipe.inputs()) {
            if (ing == null) {
                continue;
            }
            for (IngredientAlternative alt : ing.alternatives()) {
                if (alt != null && itemId.equals(alt.itemId())) {
                    return roleLabelForIngredient(ing);
                }
            }
            if (ing.tagId() != null && itemTagsContains(itemTagsObj, ing.tagId()) && tagFallback == null) {
                tagFallback = roleLabelForTagIngredient(ing);
            }
        }
        if (tagFallback != null) {
            return tagFallback;
        }
        for (RecipeStageSpec stage : recipe.processMetadata().stages()) {
            if (stage == null) {
                continue;
            }
            for (RecipeIngredientSpec stageIng : stage.inputs()) {
                if (stageIng == null) {
                    continue;
                }
                for (IngredientAlternative alt : stageIng.alternatives()) {
                    if (alt != null && itemId.equals(alt.itemId())) {
                        return roleLabelForIngredient(stageIng);
                    }
                }
                if (stageIng.tagId() != null && itemTagsContains(itemTagsObj, stageIng.tagId())) {
                    return roleLabelForTagIngredient(stageIng);
                }
            }
            if (itemId.equals(stage.transitionalItemId())) {
                return "TRANSITIONAL_ITEM";
            }
        }
        return "INGREDIENT";
    }

    private static String determineRoleForTag(RecipeRecord recipe, String tagId) {
        for (RecipeIngredientSpec ing : recipe.inputs()) {
            if (ing != null && tagId.equals(ing.tagId())) {
                return roleLabelForTagIngredient(ing);
            }
        }
        for (RecipeStageSpec stage : recipe.processMetadata().stages()) {
            if (stage == null) {
                continue;
            }
            for (RecipeIngredientSpec stageIng : stage.inputs()) {
                if (stageIng != null && tagId.equals(stageIng.tagId())) {
                    return roleLabelForTagIngredient(stageIng);
                }
            }
        }
        return "TAG_INGREDIENT";
    }

    private static String roleLabelForIngredient(RecipeIngredientSpec ing) {
        if (RecipeIngredientSpec.ROLE_TOOL.equals(ing.ingredientRole())) {
            return RecipeIngredientSpec.ROLE_TOOL;
        }
        if (RecipeIngredientSpec.ROLE_CATALYST.equals(ing.ingredientRole())) {
            return RecipeIngredientSpec.ROLE_CATALYST;
        }
        if (RecipeIngredientSpec.KIND_FLUID.equals(ing.kind())) {
            return RecipeIngredientSpec.KIND_FLUID;
        }
        if (RecipeIngredientSpec.KIND_CHEMICAL.equals(ing.kind())) {
            return RecipeIngredientSpec.KIND_CHEMICAL;
        }
        return RecipeIngredientSpec.KIND_TAG.equals(ing.kind()) ? "TAG_INGREDIENT" : "INGREDIENT";
    }

    private static String roleLabelForTagIngredient(RecipeIngredientSpec ing) {
        if (RecipeIngredientSpec.ROLE_TOOL.equals(ing.ingredientRole())) {
            return RecipeIngredientSpec.ROLE_TOOL;
        }
        if (RecipeIngredientSpec.ROLE_CATALYST.equals(ing.ingredientRole())) {
            return RecipeIngredientSpec.ROLE_CATALYST;
        }
        if (RecipeIngredientSpec.KIND_FLUID.equals(ing.kind())) {
            return RecipeIngredientSpec.KIND_FLUID;
        }
        if (RecipeIngredientSpec.KIND_CHEMICAL.equals(ing.kind())) {
            return RecipeIngredientSpec.KIND_CHEMICAL;
        }
        return "TAG_INGREDIENT";
    }

    private static boolean hasExactOutputId(RecipeRecord recipe, String normQuery) {
        for (RecipeOutputSpec out : recipe.outputs()) {
            if (out != null && normQuery.equals(out.itemId())) {
                return true;
            }
        }
        return false;
    }

    private static IngredientAlternative enrichAlternativeDisplayName(IndexSnapshot snap, IngredientAlternative alt) {
        if (!alt.displayName().isEmpty()) {
            return alt;
        }
        ItemIdentity found = snap.itemsById.get(alt.itemId());
        if (found != null && !found.displayName().isEmpty()) {
            return new IngredientAlternative(alt.itemId(), found.displayName(), alt.requiredComponents());
        }
        return alt;
    }

    private static String altKey(IngredientAlternative alt) {
        return alt.itemId() + "|" + KnowledgeTextNormalizer.formatComponentBrief(alt.requiredComponents());
    }

    private static String formatIngredientSummary(RecipeIngredientSpec spec) {
        if (spec.customOrUnsupported() || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(spec.kind())) {
            String label = spec.rawSummary().isEmpty() ? "custom_ingredient" : spec.rawSummary();
            String reason = spec.unsupportedReason().isEmpty() ? "unsupported" : spec.unsupportedReason();
            return "[不支持的原料] " + label + " (" + reason + ")";
        }
        if (spec.isFluidOrChemical()) {
            String prefix = RecipeIngredientSpec.KIND_CHEMICAL.equals(spec.kind()) ? "[化学品] " : "[流体] ";
            String target = spec.tagId() != null && !spec.tagId().isBlank()
                    ? "#" + spec.tagId()
                    : (!spec.alternatives().isEmpty()
                            ? spec.alternatives().get(0).itemId()
                            : (spec.rawSummary().isEmpty() ? "unknown" : spec.rawSummary()));
            String rate = spec.perTickUsage() ? "/tick" : "";
            return prefix + target + " " + spec.exactAmount() + " " + spec.unit() + rate;
        }
        String roleSuffix = "";
        if (RecipeIngredientSpec.ROLE_TOOL.equals(spec.ingredientRole())) {
            roleSuffix = " [工具/不消耗]";
        } else if (RecipeIngredientSpec.ROLE_CATALYST.equals(spec.ingredientRole())) {
            roleSuffix = " [催化剂/不消耗]";
        }
        if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind()) && spec.tagId() != null) {
            return "#" + spec.tagId() + " x" + spec.count() + roleSuffix;
        }
        if (spec.alternatives().isEmpty()) {
            String raw = spec.rawSummary().isEmpty() ? "unknown" : spec.rawSummary();
            return raw + " x" + spec.count() + roleSuffix;
        }
        List<String> labels = new ArrayList<>();
        int shown = Math.min(3, spec.alternatives().size());
        for (int i = 0; i < shown; i++) {
            IngredientAlternative alt = spec.alternatives().get(i);
            String base = alt.displayName().isEmpty()
                    ? alt.itemId()
                    : alt.displayName() + " (" + alt.itemId() + ")";
            String comp = KnowledgeTextNormalizer.formatComponentBrief(alt.requiredComponents());
            labels.add(comp.isEmpty() ? base : base + " " + comp);
        }
        String joined = String.join(" / ", labels);
        if (spec.alternatives().size() > shown) {
            joined += " 等" + spec.alternatives().size() + "种";
        }
        return joined + " x" + spec.count() + roleSuffix;
    }

    private static String formatOutputSummary(RecipeOutputSpec out) {
        if (out.dynamicOrEmpty() || out.itemId().isEmpty()) {
            String label = out.displayName().isEmpty() ? "dynamic_output" : out.displayName();
            return "[动态产物] " + label;
        }
        String probSuffix = "";
        if (!out.isGuaranteed()) {
            long pct = Math.round(out.chance() * 100.0d);
            probSuffix = RecipeOutputSpec.PROB_WEIGHTED_RESULT.equals(out.probabilityKind())
                    ? " [权重 " + pct + "%]"
                    : " [概率 " + pct + "%]";
        }
        if (out.isFluidOrChemical()) {
            String prefix = RecipeOutputSpec.RESOURCE_CHEMICAL.equals(out.resourceKind()) ? "[化学品] " : "[流体] ";
            String base = out.displayName().isEmpty() || out.displayName().equals(out.itemId())
                    ? out.itemId()
                    : out.displayName() + " (" + out.itemId() + ")";
            return prefix + base + " " + out.amount() + " " + out.unit() + probSuffix;
        }
        String base = out.displayName().isEmpty()
                ? out.itemId()
                : out.displayName() + " (" + out.itemId() + ")";
        String comp = KnowledgeTextNormalizer.formatComponentBrief(out.components());
        return (comp.isEmpty() ? base : base + " " + comp) + " x" + out.count() + probSuffix;
    }

    private static Map<String, Integer> collectInventoryMatchScores(InventoryEvidenceSnapshot inventory) {
        Map<String, Integer> bestTier = new HashMap<>();
        for (ItemStackData stack : inventory.carriedEquipmentAndHands()) {
            if (stack != null && !stack.isEmpty()) {
                bestTier.merge(stack.itemId(), 3, Math::max);
            }
        }
        for (ItemStackData stack : inventory.carriedInventory()) {
            if (stack != null && !stack.isEmpty()) {
                bestTier.merge(stack.itemId(), 3, Math::max);
            }
        }
        for (ObservedContainerRecord container : inventory.containers()) {
            if (container != null && container.status() == EvidenceStatus.VERIFIED_CURRENT) {
                for (ItemStackData stack : container.stacks()) {
                    if (stack != null && !stack.isEmpty()) {
                        bestTier.merge(stack.itemId(), 2, Math::max);
                    }
                }
            }
        }
        return bestTier;
    }

    private static int availabilityTier(
            IngredientAlternative alt,
            InventoryEvidenceSnapshot inventory,
            Map<String, Integer> quickTier) {
        if (alt == null || inventory == null) {
            return 0;
        }
        if (alt.requiredComponents().isEmpty()) {
            return quickTier.getOrDefault(alt.itemId(), 0);
        }
        for (ItemStackData stack : inventory.carriedEquipmentAndHands()) {
            if (stack != null && alt.itemId().equals(stack.itemId())
                    && KnowledgeTextNormalizer.matchesRequiredComponents(alt.requiredComponents(), stack)) {
                return 3;
            }
        }
        for (ItemStackData stack : inventory.carriedInventory()) {
            if (stack != null && alt.itemId().equals(stack.itemId())
                    && KnowledgeTextNormalizer.matchesRequiredComponents(alt.requiredComponents(), stack)) {
                return 3;
            }
        }
        for (ObservedContainerRecord container : inventory.containers()) {
            if (container != null && container.status() == EvidenceStatus.VERIFIED_CURRENT) {
                for (ItemStackData stack : container.stacks()) {
                    if (stack != null && alt.itemId().equals(stack.itemId())
                            && KnowledgeTextNormalizer.matchesRequiredComponents(alt.requiredComponents(), stack)) {
                        return 2;
                    }
                }
            }
        }
        return 0;
    }

    private static int supportRank(RecipeSupportLevel level) {
        return switch (level) {
            case SUPPORTED -> 0;
            case PARTIAL -> 1;
            case UNSUPPORTED -> 2;
        };
    }

    private static int clampCap(int requested, int hardMax) {
        if (requested <= 0) {
            return 0;
        }
        return Math.min(requested, hardMax);
    }

    private static void addPosting(Map<String, Object> map, String key, String value) {
        Object existing = map.get(key);
        if (existing == null) {
            map.put(key, value);
        } else if (existing instanceof String prev) {
            if (!prev.equals(value)) {
                ArrayList<String> list = new ArrayList<>(4);
                list.add(prev);
                list.add(value);
                map.put(key, list);
            }
        } else {
            @SuppressWarnings("unchecked")
            ArrayList<String> list = (ArrayList<String>) existing;
            if (!list.get(list.size() - 1).equals(value)) {
                list.add(value);
            }
        }
    }

    private static void addUniquePosting(Map<String, Object> map, String key, String value) {
        Object existing = map.get(key);
        if (existing == null) {
            map.put(key, value);
        } else if (existing instanceof String prev) {
            if (!prev.equals(value)) {
                ArrayList<String> list = new ArrayList<>(4);
                list.add(prev);
                list.add(value);
                map.put(key, list);
            }
        } else {
            @SuppressWarnings("unchecked")
            ArrayList<String> list = (ArrayList<String>) existing;
            if (!list.contains(value)) {
                list.add(value);
            }
        }
    }

    private static void addItemPosting(Map<String, Object> map, String key, ItemIdentity value) {
        Object existing = map.get(key);
        if (existing == null) {
            map.put(key, value);
        } else if (existing instanceof ItemIdentity prev) {
            ArrayList<ItemIdentity> list = new ArrayList<>(2);
            list.add(prev);
            list.add(value);
            map.put(key, list);
        } else {
            @SuppressWarnings("unchecked")
            ArrayList<ItemIdentity> list = (ArrayList<ItemIdentity>) existing;
            list.add(value);
        }
    }

    private static int postingSize(Object posting) {
        if (posting == null) {
            return 0;
        }
        if (posting instanceof String) {
            return 1;
        }
        if (posting instanceof String[] arr) {
            return arr.length;
        }
        return 0;
    }

    private static void addAllPostings(Object posting, Set<String> out) {
        if (posting instanceof String single) {
            out.add(single);
        } else if (posting instanceof String[] arr) {
            for (int i = 0; i < arr.length; i++) {
                out.add(arr[i]);
            }
        }
    }

    private static int countPostingEdges(Map<String, Object> raw) {
        int total = 0;
        for (Object val : raw.values()) {
            if (val instanceof String) {
                total++;
            } else if (val instanceof ArrayList<?> list) {
                total += list.size();
            } else if (val instanceof String[] arr) {
                total += arr.length;
            }
        }
        return total;
    }

    private static Map<String, Object> freezePostingMap(Map<String, Object> raw) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            Object val = entry.getValue();
            if (val instanceof ArrayList<?> list) {
                entry.setValue(list.toArray(new String[0]));
            }
        }
        return Map.copyOf(raw);
    }

    private static Map<String, Object> freezeItemPostingMap(Map<String, Object> raw) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            Object val = entry.getValue();
            if (val instanceof ArrayList<?> list) {
                entry.setValue(list.toArray(new ItemIdentity[0]));
            }
        }
        return Map.copyOf(raw);
    }

    private static <T> Map<String, List<T>> freezeListMapInPlace(Map<String, List<T>> raw) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        for (Map.Entry<String, List<T>> entry : raw.entrySet()) {
            entry.setValue(List.copyOf(entry.getValue()));
        }
        return Map.copyOf(raw);
    }

    private static Map<String, Set<String>> freezeSetMapInPlace(Map<String, Set<String>> raw) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        for (Map.Entry<String, Set<String>> entry : raw.entrySet()) {
            entry.setValue(Set.copyOf(entry.getValue()));
        }
        return Map.copyOf(raw);
    }

    private record ScoredItem(ItemIdentity item, int score) {}

    private record UsageCandidate(RecipeRecord recipe, String roleInRecipe, int directMatchScore) {}

    private static final class IndexSnapshot {
        final long generation;
        final boolean indexReady;
        final long capturedAtMs;
        final boolean complete;
        final List<String> captureUnknownReasons;
        final List<String> captureUnsupportedCategories;
        final long lastBuildDurationMs;
        final String invalidationReason;
        final Map<String, ItemIdentity> itemsById;
        final Map<String, List<ItemIdentity>> itemsByNamespace;
        final Map<String, Object> itemsByPath;
        final Map<String, Object> tokenToItemIds;
        final Map<String, List<String>> tagToItems;
        final Map<String, Set<String>> tagToMemberSet;
        final Map<String, Object> itemToTags;
        final Map<String, RecipeRecord> recipesById;
        final Map<String, Object> outputItemToRecipeIds;
        final Map<String, Object> outputTokenToRecipeIds;
        final Map<String, Object> inputItemToRecipeIds;
        final int inputItemToRecipeEdgeCount;
        final Map<String, Object> inputTagToRecipeIds;
        final Map<String, Object> recipeTypeToRecipeIds;
        final Map<String, Object> processTokenToRecipeIds;
        final Map<String, Set<String>> machineItemToRecipeTypes;
        final int supportedRecipeCount;
        final int partialRecipeCount;
        final int unsupportedRecipeCount;
        final Map<String, Integer> unsupportedCategoryCounts;
        final InstalledModCatalogService modCatalog;
        final List<EntityInfo> entities;
        final Map<String, List<EntityInfo>> entitiesByNamespace;
        final List<DimensionInfo> dimensions;
        final ModpackIdentity modpackIdentity;
        final List<ModSummary> modSummaries;
        final String minecraftVersion;
        final String loader;

        private IndexSnapshot(
                long generation,
                boolean indexReady,
                long capturedAtMs,
                boolean complete,
                List<String> captureUnknownReasons,
                List<String> captureUnsupportedCategories,
                long lastBuildDurationMs,
                String invalidationReason,
                Map<String, ItemIdentity> itemsById,
                Map<String, List<ItemIdentity>> itemsByNamespace,
                Map<String, Object> itemsByPath,
                Map<String, Object> tokenToItemIds,
                Map<String, List<String>> tagToItems,
                Map<String, Set<String>> tagToMemberSet,
                Map<String, Object> itemToTags,
                Map<String, RecipeRecord> recipesById,
                Map<String, Object> outputItemToRecipeIds,
                Map<String, Object> outputTokenToRecipeIds,
                Map<String, Object> inputItemToRecipeIds,
                int inputItemToRecipeEdgeCount,
                Map<String, Object> inputTagToRecipeIds,
                Map<String, Object> recipeTypeToRecipeIds,
                Map<String, Object> processTokenToRecipeIds,
                Map<String, Set<String>> machineItemToRecipeTypes,
                int supportedRecipeCount,
                int partialRecipeCount,
                int unsupportedRecipeCount,
                Map<String, Integer> unsupportedCategoryCounts,
                InstalledModCatalogService modCatalog,
                List<EntityInfo> entities,
                Map<String, List<EntityInfo>> entitiesByNamespace,
                List<DimensionInfo> dimensions,
                ModpackIdentity modpackIdentity,
                List<ModSummary> modSummaries) {
            this.generation = generation;
            this.indexReady = indexReady;
            this.capturedAtMs = capturedAtMs;
            this.complete = complete;
            this.captureUnknownReasons = captureUnknownReasons;
            this.captureUnsupportedCategories = captureUnsupportedCategories;
            this.lastBuildDurationMs = lastBuildDurationMs;
            this.invalidationReason = invalidationReason;
            this.itemsById = itemsById;
            this.itemsByNamespace = itemsByNamespace;
            this.itemsByPath = itemsByPath;
            this.tokenToItemIds = tokenToItemIds;
            this.tagToItems = tagToItems;
            this.tagToMemberSet = tagToMemberSet;
            this.itemToTags = itemToTags;
            this.recipesById = recipesById;
            this.outputItemToRecipeIds = outputItemToRecipeIds;
            this.outputTokenToRecipeIds = outputTokenToRecipeIds;
            this.inputItemToRecipeIds = inputItemToRecipeIds;
            this.inputItemToRecipeEdgeCount = inputItemToRecipeEdgeCount;
            this.inputTagToRecipeIds = inputTagToRecipeIds;
            this.recipeTypeToRecipeIds = recipeTypeToRecipeIds;
            this.processTokenToRecipeIds = processTokenToRecipeIds;
            this.machineItemToRecipeTypes = machineItemToRecipeTypes;
            this.supportedRecipeCount = supportedCount(supportedRecipeCount);
            this.partialRecipeCount = partialRecipeCount;
            this.unsupportedRecipeCount = unsupportedRecipeCount;
            this.unsupportedCategoryCounts = unsupportedCategoryCounts;
            this.modCatalog = modCatalog != null ? modCatalog : new InstalledModCatalogService();
            this.entities = entities != null ? entities : List.of();
            this.entitiesByNamespace = entitiesByNamespace != null ? entitiesByNamespace : Map.of();
            this.dimensions = dimensions != null ? dimensions : List.of();
            this.modpackIdentity = modpackIdentity != null ? modpackIdentity : ModpackIdentity.EMPTY;
            this.modSummaries = modSummaries != null ? modSummaries : List.of();
            String mcVer = "";
            String ldr = "";
            for (InstalledModMetadata mod : this.modCatalog.listInstalledMods()) {
                if (mcVer.isEmpty() && !mod.minecraftVersion().isEmpty()) mcVer = mod.minecraftVersion();
                if (ldr.isEmpty() && !mod.loader().isEmpty()) ldr = mod.loader();
                if (!mcVer.isEmpty() && !ldr.isEmpty()) break;
            }
            this.minecraftVersion = mcVer;
            this.loader = ldr;
        }

        private static int supportedCount(int val) {
            return Math.max(0, val);
        }

        static IndexSnapshot unready(long generation, String reason) {
            return unready(generation, reason, new InstalledModCatalogService());
        }

        static IndexSnapshot unready(long generation, String reason, InstalledModCatalogService preservedCatalog) {
            InstalledModCatalogService safeCatalog =
                    preservedCatalog != null ? preservedCatalog : new InstalledModCatalogService();
            List<ModSummary> unreadySummaries = buildModSummaries(
                    safeCatalog.listInstalledMods(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
            return new IndexSnapshot(
                    generation,
                    false,
                    0L,
                    false,
                    List.of(reason),
                    List.of(),
                    0L,
                    reason,
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    0,
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    0,
                    0,
                    0,
                    Map.of(),
                    safeCatalog,
                    List.of(),
                    Map.of(),
                    List.of(),
                    ModpackIdentity.EMPTY,
                    unreadySummaries);
        }

        DataFreshness baseFreshness() {
            if (!indexReady) {
                return DataFreshness.unknown("local_modpack_index", invalidationReason);
            }
            if (complete) {
                return DataFreshness.verifiedCurrent(capturedAtMs, "local_modpack_index");
            }
            String reason = captureUnknownReasons.isEmpty()
                    ? "capture_incomplete"
                    : String.join(",", captureUnknownReasons);
            return DataFreshness.incomplete(capturedAtMs, "local_modpack_index", reason);
        }
    }
}
