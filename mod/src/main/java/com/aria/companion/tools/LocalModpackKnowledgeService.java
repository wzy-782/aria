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
    private final Executor indexExecutor;
    private final ExecutorService ownedExecutor;
    private final Consumer<RuntimeKnowledgeCapture> beforeBuildHook;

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
                    || capture.generation() < publishedGeneration.get()) {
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
                    || capture.generation() < publishedGeneration.get()) {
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
            invalidate("index_executor_rejected");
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

        Map<String, ItemIdentity> itemsById = new LinkedHashMap<>();
        Map<String, List<ItemIdentity>> itemsByNamespace = new HashMap<>();
        Map<String, List<ItemIdentity>> itemsByPath = new HashMap<>();
        Map<String, Set<String>> tokenToItemIds = new HashMap<>();

        Map<String, Set<String>> tagMembersBuilder = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : capture.tagToItemIds().entrySet()) {
            String normTag = ItemIdentity.normalizeTagId(entry.getKey());
            if (normTag.isEmpty()) {
                continue;
            }
            Set<String> members = tagMembersBuilder.computeIfAbsent(normTag, k -> new LinkedHashSet<>());
            if (entry.getValue() != null) {
                for (String rawMember : entry.getValue()) {
                    String memberId = KnowledgeTextNormalizer.normalizeId(rawMember);
                    if (!memberId.isEmpty()) {
                        members.add(memberId);
                    }
                }
            }
        }

        for (ItemIdentity item : capture.registeredItems()) {
            if (item == null || item.itemId().isEmpty()) {
                continue;
            }
            ItemIdentity prev = itemsById.get(item.itemId());
            if (prev == null || (!prev.registered() && item.registered())) {
                itemsById.put(item.itemId(), item);
            }
            for (String tag : item.tags()) {
                if (!tag.isEmpty()) {
                    tagMembersBuilder.computeIfAbsent(tag, k -> new LinkedHashSet<>()).add(item.itemId());
                }
            }
        }

        Map<String, Set<String>> itemToTags = new HashMap<>();
        for (Map.Entry<String, Set<String>> entry : tagMembersBuilder.entrySet()) {
            String tag = entry.getKey();
            for (String memberId : entry.getValue()) {
                itemToTags.computeIfAbsent(memberId, k -> new LinkedHashSet<>()).add(tag);
            }
        }

        for (ItemIdentity item : itemsById.values()) {
            itemsByNamespace.computeIfAbsent(item.namespace(), k -> new ArrayList<>()).add(item);
            itemsByPath.computeIfAbsent(item.path(), k -> new ArrayList<>()).add(item);
            indexItemTokens(item, itemToTags.getOrDefault(item.itemId(), Set.of()), tokenToItemIds);
        }

        // Normalize recipes, deduplicate identical recipeIds (preferring overrides), and classify support honestly.
        Map<String, RecipeRecord> recipesById = new LinkedHashMap<>();
        for (RecipeRecord raw : capture.loadedRecipes()) {
            if (raw == null) {
                continue;
            }
            RecipeRecord normalized = normalizeRecipe(raw);
            String key = normalized.recipeId().isEmpty()
                    ? ("anon:" + recipesById.size())
                    : normalized.recipeId();
            RecipeRecord existing = recipesById.get(key);
            if (existing == null || RECIPE_PRIORITY_COMPARATOR.compare(normalized, existing) < 0) {
                recipesById.put(key, normalized);
            }
            // Fallback tag membership only if capture didn't declare that tag at all (items only, never fluids/chemicals).
            for (RecipeIngredientSpec ing : normalized.inputs()) {
                if (ing != null
                        && !ing.isFluidOrChemical()
                        && ing.tagId() != null
                        && !ing.tagId().isBlank()
                        && !tagMembersBuilder.containsKey(ing.tagId())
                        && !ing.alternatives().isEmpty()) {
                    Set<String> fallbackMembers = tagMembersBuilder.computeIfAbsent(
                            ing.tagId(), k -> new LinkedHashSet<>());
                    for (IngredientAlternative alt : ing.alternatives()) {
                        if (alt != null && !alt.itemId().isEmpty()) {
                            fallbackMembers.add(alt.itemId());
                            itemToTags.computeIfAbsent(alt.itemId(), k -> new LinkedHashSet<>()).add(ing.tagId());
                        }
                    }
                }
            }
        }

        Map<String, List<String>> frozenTagToItems = new LinkedHashMap<>(tagMembersBuilder.size());
        for (Map.Entry<String, Set<String>> entry : tagMembersBuilder.entrySet()) {
            frozenTagToItems.put(entry.getKey(), List.copyOf(entry.getValue()));
        }

        Map<String, Set<String>> outputItemToRecipeIds = new HashMap<>();
        Map<String, Set<String>> outputTokenToRecipeIds = new HashMap<>();
        Map<String, Set<String>> inputItemToRecipeIds = new HashMap<>();
        Map<String, Set<String>> inputTagToRecipeIds = new HashMap<>();
        Map<String, Set<String>> recipeTypeToRecipeIds = new HashMap<>();
        Map<String, Set<String>> processTokenToRecipeIds = new HashMap<>();
        Map<String, Set<String>> machineItemToRecipeTypes = new HashMap<>();
        Map<String, Integer> unsupportedCounts = new TreeMap<>();

        int supportedCount = 0;
        int partialCount = 0;
        int unsupportedCount = 0;

        for (RecipeRecord recipe : recipesById.values()) {
            switch (recipe.supportLevel()) {
                case SUPPORTED -> supportedCount++;
                case PARTIAL -> partialCount++;
                case UNSUPPORTED -> unsupportedCount++;
            }
            if (!recipe.unsupportedMechanics().isEmpty()) {
                for (String mech : recipe.unsupportedMechanics()) {
                    String normMech = KnowledgeTextNormalizer.normalizeId(mech);
                    if (!normMech.isEmpty()) {
                        unsupportedCounts.merge(normMech, 1, Integer::sum);
                    }
                }
            } else if (recipe.supportLevel() == RecipeSupportLevel.UNSUPPORTED) {
                unsupportedCounts.merge("unsupported_recipe", 1, Integer::sum);
            }

            if (!recipe.recipeType().isEmpty()) {
                recipeTypeToRecipeIds.computeIfAbsent(recipe.recipeType(), k -> new LinkedHashSet<>())
                        .add(recipe.recipeId());
            }
            indexProcessTokens(recipe, processTokenToRecipeIds);

            for (RecipeOutputSpec out : recipe.outputs()) {
                if (out == null || out.dynamicOrEmpty() || out.itemId().isEmpty()) {
                    continue;
                }
                outputItemToRecipeIds.computeIfAbsent(out.itemId(), k -> new LinkedHashSet<>()).add(recipe.recipeId());
                for (String tok : KnowledgeTextNormalizer.indexTokens(out.itemId() + " " + out.displayName())) {
                    outputTokenToRecipeIds.computeIfAbsent(tok, k -> new LinkedHashSet<>()).add(recipe.recipeId());
                }
            }

            for (RecipeIngredientSpec ing : recipe.inputs()) {
                indexIngredientIntoRecipeMaps(
                        ing, recipe.recipeId(), frozenTagToItems, inputItemToRecipeIds, inputTagToRecipeIds);
            }
            for (RecipeStageSpec stage : recipe.processMetadata().stages()) {
                if (stage == null) {
                    continue;
                }
                if (!stage.transitionalItemId().isEmpty()) {
                    inputItemToRecipeIds.computeIfAbsent(stage.transitionalItemId(), k -> new LinkedHashSet<>())
                            .add(recipe.recipeId());
                }
                for (RecipeIngredientSpec stageIng : stage.inputs()) {
                    indexIngredientIntoRecipeMaps(
                            stageIng, recipe.recipeId(), frozenTagToItems, inputItemToRecipeIds, inputTagToRecipeIds);
                }
            }
        }

        populateMachineMappings(itemsById, recipeTypeToRecipeIds, machineItemToRecipeTypes);

        for (String cat : capture.unsupportedCategories()) {
            String normCat = KnowledgeTextNormalizer.normalizeId(cat);
            if (!normCat.isEmpty()) {
                unsupportedCounts.putIfAbsent(normCat, 1);
            }
        }

        InstalledModCatalogService modCatalog = new InstalledModCatalogService(capture.installedMods());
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
                freezeListMap(itemsByNamespace),
                freezeListMap(itemsByPath),
                freezeSetMap(tokenToItemIds),
                Map.copyOf(frozenTagToItems),
                freezeSetMap(tagMembersBuilder),
                freezeSetMap(itemToTags),
                Map.copyOf(recipesById),
                freezeSetMap(outputItemToRecipeIds),
                freezeSetMap(outputTokenToRecipeIds),
                freezeSetMap(inputItemToRecipeIds),
                freezeSetMap(inputTagToRecipeIds),
                freezeSetMap(recipeTypeToRecipeIds),
                freezeSetMap(processTokenToRecipeIds),
                freezeSetMap(machineItemToRecipeTypes),
                supportedCount,
                partialCount,
                unsupportedCount,
                Map.copyOf(unsupportedCounts),
                modCatalog);
    }

    private static void indexIngredientIntoRecipeMaps(
            RecipeIngredientSpec ing,
            String recipeId,
            Map<String, List<String>> frozenTagToItems,
            Map<String, Set<String>> inputItemToRecipeIds,
            Map<String, Set<String>> inputTagToRecipeIds) {
        if (ing == null || ing.customOrUnsupported() || RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
            return;
        }
        if (ing.tagId() != null && !ing.tagId().isBlank()) {
            inputTagToRecipeIds.computeIfAbsent(ing.tagId(), k -> new LinkedHashSet<>()).add(recipeId);
            if (!ing.isFluidOrChemical()) {
                List<String> members = frozenTagToItems.getOrDefault(ing.tagId(), List.of());
                for (String member : members) {
                    inputItemToRecipeIds.computeIfAbsent(member, k -> new LinkedHashSet<>()).add(recipeId);
                }
            }
        }
        for (IngredientAlternative alt : ing.alternatives()) {
            if (alt != null && !alt.itemId().isEmpty()) {
                inputItemToRecipeIds.computeIfAbsent(alt.itemId(), k -> new LinkedHashSet<>()).add(recipeId);
            }
        }
    }

    private static void indexProcessTokens(
            RecipeRecord recipe, Map<String, Set<String>> processTokenToRecipeIds) {
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        if (!recipe.recipeType().isEmpty()) {
            tokens.add(recipe.recipeType());
            tokens.addAll(KnowledgeTextNormalizer.indexTokens(recipe.recipeType()));
        }
        if (!recipe.categoryLabel().isEmpty()) {
            tokens.addAll(KnowledgeTextNormalizer.indexTokens(recipe.categoryLabel()));
        }
        if (!recipe.serializerId().isEmpty()) {
            tokens.add(recipe.serializerId());
            tokens.addAll(KnowledgeTextNormalizer.indexTokens(recipe.serializerId()));
        }
        RecipeProcessMetadata meta = recipe.processMetadata();
        if (!meta.machineCategory().isEmpty()) {
            tokens.add(meta.machineCategory());
            tokens.addAll(KnowledgeTextNormalizer.indexTokens(meta.machineCategory()));
        }
        for (RecipeStageSpec stage : meta.stages()) {
            if (stage != null && !stage.stepType().isEmpty()) {
                tokens.add(stage.stepType());
                tokens.addAll(KnowledgeTextNormalizer.indexTokens(stage.stepType()));
            }
        }
        for (String token : tokens) {
            if (!token.isEmpty()) {
                processTokenToRecipeIds.computeIfAbsent(token, k -> new LinkedHashSet<>()).add(recipe.recipeId());
            }
        }
    }

    private static void populateMachineMappings(
            Map<String, ItemIdentity> itemsById,
            Map<String, Set<String>> recipeTypeToRecipeIds,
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
                String dispId = KnowledgeTextNormalizer.normalizeId(item.displayName());
                if (!dispId.isEmpty()) {
                    machineItemToRecipeTypes.computeIfAbsent(dispId, k -> new LinkedHashSet<>()).addAll(activeTypes);
                }
            }
        }
        for (String recipeType : recipeTypeToRecipeIds.keySet()) {
            machineItemToRecipeTypes.computeIfAbsent(recipeType, k -> new LinkedHashSet<>()).add(recipeType);
        }
    }

    private static void indexItemTokens(
            ItemIdentity item,
            Set<String> mergedTags,
            Map<String, Set<String>> tokenToItemIds) {
        LinkedHashSet<String> allTokens = new LinkedHashSet<>();
        allTokens.addAll(KnowledgeTextNormalizer.indexTokens(item.itemId()));
        allTokens.addAll(KnowledgeTextNormalizer.indexTokens(item.displayName()));
        for (String tag : mergedTags) {
            allTokens.add(tag);
            allTokens.addAll(KnowledgeTextNormalizer.indexTokens(tag));
        }
        for (String token : allTokens) {
            tokenToItemIds.computeIfAbsent(token, k -> new LinkedHashSet<>()).add(item.itemId());
        }
    }

    private static RecipeRecord normalizeRecipe(RecipeRecord raw) {
        LinkedHashSet<String> mechanics = new LinkedHashSet<>();
        for (String mech : raw.unsupportedMechanics()) {
            if (mech != null && !mech.isBlank()) {
                mechanics.add(mech.trim());
            }
        }

        String type = raw.recipeType();
        boolean standardType = STANDARD_RECIPE_TYPES.contains(type);
        boolean isVanillaType = type.isEmpty() ? "minecraft".equals(raw.modNamespace()) : type.startsWith("minecraft:");
        RecipeProcessMetadata meta = raw.processMetadata();
        boolean specialDynamic = type.startsWith("minecraft:crafting_special")
                || "minecraft:smithing_trim".equals(type)
                || RecipeProcessMetadata.METHOD_REJECTED_DYNAMIC.equals(meta.extractionMethod())
                || mechanics.contains("dynamic_special_crafting")
                || mechanics.contains("dynamic_armor_trim_output")
                || mechanics.contains("dynamic_special_recipe");
        if (specialDynamic) {
            mechanics.add("dynamic_special_recipe");
        } else if (!type.isEmpty() && !standardType) {
            inferUnsupportedMachineMechanics(type, raw.categoryLabel(), mechanics);
        }

        int usableInputs = 0;
        boolean hasUnsupportedIngredient = false;
        boolean hasFluidIo = false;
        boolean hasChemicalIo = false;
        boolean hasTool = false;
        boolean hasCatalyst = false;
        for (RecipeIngredientSpec ing : raw.inputs()) {
            if (ing == null || RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
                continue;
            }
            if (ing.customOrUnsupported() || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(ing.kind())) {
                hasUnsupportedIngredient = true;
                String reason = ing.unsupportedReason().isEmpty()
                        ? "custom_ingredient_unsupported"
                        : ing.unsupportedReason();
                mechanics.add(reason);
            } else {
                usableInputs++;
                if (RecipeIngredientSpec.KIND_FLUID.equals(ing.kind())) {
                    hasFluidIo = true;
                    mechanics.add("fluid_mechanics");
                } else if (RecipeIngredientSpec.KIND_CHEMICAL.equals(ing.kind())) {
                    hasChemicalIo = true;
                    mechanics.add("gas_or_chemical_mechanics");
                }
                if (RecipeIngredientSpec.ROLE_TOOL.equals(ing.ingredientRole())) {
                    hasTool = true;
                    mechanics.add("tool_action_required");
                } else if (RecipeIngredientSpec.ROLE_CATALYST.equals(ing.ingredientRole())) {
                    hasCatalyst = true;
                    mechanics.add("catalyst_required");
                }
            }
        }

        int concreteOutputs = 0;
        boolean hasDynamicOutput = false;
        boolean hasChanceOutput = false;
        for (RecipeOutputSpec out : raw.outputs()) {
            if (out == null) {
                continue;
            }
            if (out.dynamicOrEmpty() || out.itemId().isEmpty()) {
                hasDynamicOutput = true;
                mechanics.add("dynamic_or_empty_output");
            } else {
                concreteOutputs++;
                if (RecipeOutputSpec.RESOURCE_FLUID.equals(out.resourceKind())) {
                    hasFluidIo = true;
                    mechanics.add("fluid_mechanics");
                } else if (RecipeOutputSpec.RESOURCE_CHEMICAL.equals(out.resourceKind())) {
                    hasChemicalIo = true;
                    mechanics.add("gas_or_chemical_mechanics");
                }
                if (!out.isGuaranteed()) {
                    hasChanceOutput = true;
                    mechanics.add("chance_based_output");
                }
            }
        }

        if (meta.requiresHeating()) {
            mechanics.add("heat_required");
        }
        if (meta.isMultiStage()) {
            mechanics.add("multiblock_or_process_mechanics");
        }

        RecipeSupportLevel effective = raw.supportLevel();
        if (specialDynamic
                || concreteOutputs == 0
                || raw.inputs().isEmpty()
                || (usableInputs == 0 && hasUnsupportedIngredient)
                || raw.supportLevel() == RecipeSupportLevel.UNSUPPORTED) {
            effective = RecipeSupportLevel.UNSUPPORTED;
        } else if ((!mechanics.isEmpty()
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

        return raw.withNormalizedSupport(effective, List.copyOf(mechanics));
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

    private static List<ItemIdentity> findMatchingItems(IndexSnapshot snap, String rawQuery) {
        String normId = KnowledgeTextNormalizer.normalizeId(rawQuery);
        LinkedHashSet<String> candidateIds = new LinkedHashSet<>();

        if (normId.startsWith("#")) {
            String normTag = ItemIdentity.normalizeTagId(normId);
            List<String> tagMembers = snap.tagToItems.getOrDefault(normTag, List.of());
            List<ItemIdentity> out = new ArrayList<>(tagMembers.size());
            for (String memberId : tagMembers) {
                ItemIdentity item = snap.itemsById.get(memberId);
                if (item != null) {
                    out.add(item);
                }
            }
            out.sort(Comparator.comparing(ItemIdentity::itemId));
            return out;
        }

        if (snap.itemsById.containsKey(normId)) {
            candidateIds.add(normId);
        }
        int colonIdx = normId.indexOf(':');
        boolean namespacedSingleId = colonIdx > 0 && !normId.contains(" ");
        if (namespacedSingleId) {
            String reqNs = normId.substring(0, colonIdx);
            String reqPath = normId.substring(colonIdx + 1);
            for (ItemIdentity pathMatch : snap.itemsByPath.getOrDefault(reqPath, List.of())) {
                if (reqNs.equals(pathMatch.namespace())) {
                    candidateIds.add(pathMatch.itemId());
                }
            }
            for (String token : KnowledgeTextNormalizer.queryTokens(reqPath)) {
                Set<String> hits = snap.tokenToItemIds.get(token);
                if (hits != null) {
                    for (String hitId : hits) {
                        if (hitId.startsWith(reqNs + ":")) {
                            candidateIds.add(hitId);
                        }
                    }
                }
            }
        } else {
            for (ItemIdentity pathMatch : snap.itemsByPath.getOrDefault(normId, List.of())) {
                candidateIds.add(pathMatch.itemId());
            }
            for (ItemIdentity nsMatch : snap.itemsByNamespace.getOrDefault(normId, List.of())) {
                candidateIds.add(nsMatch.itemId());
            }

            for (String token : KnowledgeTextNormalizer.queryTokens(rawQuery)) {
                Set<String> hits = snap.tokenToItemIds.get(token);
                if (hits != null) {
                    candidateIds.addAll(hits);
                }
            }
        }

        List<ScoredItem> scored = new ArrayList<>(candidateIds.size());
        for (String itemId : candidateIds) {
            ItemIdentity item = snap.itemsById.get(itemId);
            if (item == null) {
                continue;
            }
            int score = KnowledgeTextNormalizer.scoreItemMatch(rawQuery, item);
            if (namespacedSingleId && !item.itemId().equals(normId) && score < 540) {
                continue;
            }
            if (score > 0) {
                scored.add(new ScoredItem(item, score));
            }
        }

        scored.sort((a, b) -> {
            int cmp = Integer.compare(b.score, a.score);
            if (cmp != 0) {
                return cmp;
            }
            return a.item.itemId().compareTo(b.item.itemId());
        });

        List<ItemIdentity> out = new ArrayList<>(scored.size());
        for (ScoredItem entry : scored) {
            out.add(entry.item);
        }
        return out;
    }

    private static LinkedHashSet<String> collectCandidateRecipeIdsForOutput(IndexSnapshot snap, String rawQuery) {
        LinkedHashSet<String> recipeIds = new LinkedHashSet<>();
        String normId = KnowledgeTextNormalizer.normalizeId(rawQuery);

        // 1. Direct exact output itemId hit.
        Set<String> exact = snap.outputItemToRecipeIds.get(normId);
        if (exact != null) {
            recipeIds.addAll(exact);
        }

        // 2. Tag query (#minecraft:planks -> recipes producing any member item).
        if (normId.startsWith("#")) {
            String tag = ItemIdentity.normalizeTagId(normId);
            for (String member : snap.tagToItems.getOrDefault(tag, List.of())) {
                Set<String> memberRecipes = snap.outputItemToRecipeIds.get(member);
                if (memberRecipes != null) {
                    recipeIds.addAll(memberRecipes);
                }
            }
            return recipeIds;
        }

        // 3. Matched registered items by EN/ZH name, path, or token.
        for (ItemIdentity matched : findMatchingItems(snap, rawQuery)) {
            Set<String> itemRecipes = snap.outputItemToRecipeIds.get(matched.itemId());
            if (itemRecipes != null) {
                recipeIds.addAll(itemRecipes);
            }
        }

        // 4. Output tokens directly (covers outputs not duplicated in registeredItems).
        List<String> qTokens = KnowledgeTextNormalizer.queryTokens(rawQuery);
        if (recipeIds.isEmpty() && !qTokens.isEmpty()) {
            for (String tok : qTokens) {
                Set<String> hits = snap.outputTokenToRecipeIds.get(tok);
                if (hits != null) {
                    for (String rid : hits) {
                        RecipeRecord rec = snap.recipesById.get(rid);
                        if (rec != null && outputMatchesQuery(rec, rawQuery, qTokens)) {
                            recipeIds.add(rid);
                        }
                    }
                }
            }
        }
        return recipeIds;
    }

    private static boolean outputMatchesQuery(RecipeRecord recipe, String rawQuery, List<String> qTokens) {
        String qNorm = KnowledgeTextNormalizer.normalizeLookup(rawQuery);
        for (RecipeOutputSpec out : recipe.outputs()) {
            if (out == null || out.dynamicOrEmpty()) {
                continue;
            }
            String combined = KnowledgeTextNormalizer.normalizeLookup(out.itemId() + " " + out.displayName());
            if (!qNorm.isEmpty() && combined.contains(qNorm)) {
                return true;
            }
            if (!qTokens.isEmpty() && qTokens.stream().allMatch(combined::contains)) {
                return true;
            }
        }
        return false;
    }

    private static List<UsageCandidate> collectCandidateUsages(IndexSnapshot snap, String rawQuery) {
        String normId = KnowledgeTextNormalizer.normalizeId(rawQuery);
        Map<String, UsageCandidate> bestByRecipeId = new LinkedHashMap<>();

        if (normId.startsWith("#")) {
            String tag = ItemIdentity.normalizeTagId(normId);
            for (String rid : snap.inputTagToRecipeIds.getOrDefault(tag, Set.of())) {
                RecipeRecord rec = snap.recipesById.get(rid);
                if (rec != null) {
                    bestByRecipeId.put(rid, new UsageCandidate(rec, "TAG_INGREDIENT", 900));
                }
            }
            for (String member : snap.tagToItems.getOrDefault(tag, List.of())) {
                for (String rid : snap.inputItemToRecipeIds.getOrDefault(member, Set.of())) {
                    RecipeRecord rec = snap.recipesById.get(rid);
                    if (rec != null) {
                        bestByRecipeId.putIfAbsent(rid, new UsageCandidate(rec, "TAG_MEMBER_INGREDIENT", 800));
                    }
                }
            }
            return new ArrayList<>(bestByRecipeId.values());
        }

        // Exact item/fluid/chemical ID hit (direct input + tag membership)
        addUsagesForItemId(snap, normId, 1000, bestByRecipeId);

        boolean namespacedSingleId = normId.contains(":") && !normId.contains(" ");
        if (!namespacedSingleId || bestByRecipeId.isEmpty() || snap.itemsById.containsKey(normId)) {
            // Also match items by name/path/token
            for (ItemIdentity item : findMatchingItems(snap, rawQuery)) {
                int score = item.itemId().equals(normId) ? 1000 : 750;
                addUsagesForItemId(snap, item.itemId(), score, bestByRecipeId);
            }
        }

        // If query matched a tag directly without leading '#'
        String bareTag = ItemIdentity.normalizeTagId(normId);
        for (String rid : snap.inputTagToRecipeIds.getOrDefault(bareTag, Set.of())) {
            RecipeRecord rec = snap.recipesById.get(rid);
            if (rec != null) {
                String tagRole = determineRoleForTag(rec, bareTag);
                bestByRecipeId.putIfAbsent(rid, new UsageCandidate(rec, tagRole, 700));
            }
        }
        return new ArrayList<>(bestByRecipeId.values());
    }

    private static Set<String> resolveMachineRecipeTypesInternal(IndexSnapshot snap, String query) {
        String normId = KnowledgeTextNormalizer.normalizeId(query);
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

    private static LinkedHashSet<String> collectCandidateRecipeIdsForProcess(IndexSnapshot snap, String query) {
        LinkedHashSet<String> recipeIds = new LinkedHashSet<>();
        String normId = KnowledgeTextNormalizer.normalizeId(query);

        RecipeRecord exactRecipe = snap.recipesById.get(normId);
        if (exactRecipe != null) {
            recipeIds.add(exactRecipe.recipeId());
            return recipeIds;
        }

        Set<String> machineTypes = resolveMachineRecipeTypesInternal(snap, query);
        for (String rt : machineTypes) {
            Set<String> ids = snap.recipeTypeToRecipeIds.get(rt);
            if (ids != null) {
                recipeIds.addAll(ids);
            }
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
        for (String tok : tokens) {
            if (tok.length() < 2 && !KnowledgeTextNormalizer.isCjk(tok.charAt(0))) {
                continue;
            }
            significantTokens++;
            Set<String> hits = snap.processTokenToRecipeIds.get(tok);
            if (hits != null) {
                for (String rid : hits) {
                    hitCounts.merge(rid, 1, Integer::sum);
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
        Set<String> directRecipeIds = snap.inputItemToRecipeIds.getOrDefault(itemId, Set.of());
        for (String rid : directRecipeIds) {
            RecipeRecord rec = snap.recipesById.get(rid);
            if (rec == null) {
                continue;
            }
            String role = determineRoleForItem(rec, itemId, snap.itemToTags.getOrDefault(itemId, Set.of()));
            int score = ("TAG_INGREDIENT".equals(role) || "TRANSITIONAL_ITEM".equals(role))
                    ? Math.max(0, baseScore - 20)
                    : baseScore;
            UsageCandidate prev = out.get(rid);
            if (prev == null || score > prev.directMatchScore) {
                out.put(rid, new UsageCandidate(rec, role, score));
            }
        }
        for (String tag : snap.itemToTags.getOrDefault(itemId, Set.of())) {
            for (String rid : snap.inputTagToRecipeIds.getOrDefault(tag, Set.of())) {
                RecipeRecord rec = snap.recipesById.get(rid);
                if (rec == null) {
                    continue;
                }
                String tagRole = determineRoleForTag(rec, tag);
                int score = Math.max(0, baseScore - 20);
                UsageCandidate prev = out.get(rid);
                if (prev == null || score > prev.directMatchScore) {
                    out.put(rid, new UsageCandidate(rec, tagRole, score));
                }
            }
        }
    }

    private static String determineRoleForItem(RecipeRecord recipe, String itemId, Set<String> itemTags) {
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
            if (ing.tagId() != null && itemTags.contains(ing.tagId()) && tagFallback == null) {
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
                if (stageIng.tagId() != null && itemTags.contains(stageIng.tagId())) {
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

    private static <T> Map<String, List<T>> freezeListMap(Map<String, List<T>> raw) {
        Map<String, List<T>> out = new HashMap<>(raw.size());
        for (Map.Entry<String, List<T>> entry : raw.entrySet()) {
            out.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Map.copyOf(out);
    }

    private static Map<String, Set<String>> freezeSetMap(Map<String, Set<String>> raw) {
        Map<String, Set<String>> out = new HashMap<>(raw.size());
        for (Map.Entry<String, Set<String>> entry : raw.entrySet()) {
            out.put(entry.getKey(), Set.copyOf(entry.getValue()));
        }
        return Map.copyOf(out);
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
        final Map<String, List<ItemIdentity>> itemsByPath;
        final Map<String, Set<String>> tokenToItemIds;
        final Map<String, List<String>> tagToItems;
        final Map<String, Set<String>> tagToMemberSet;
        final Map<String, Set<String>> itemToTags;
        final Map<String, RecipeRecord> recipesById;
        final Map<String, Set<String>> outputItemToRecipeIds;
        final Map<String, Set<String>> outputTokenToRecipeIds;
        final Map<String, Set<String>> inputItemToRecipeIds;
        final Map<String, Set<String>> inputTagToRecipeIds;
        final Map<String, Set<String>> recipeTypeToRecipeIds;
        final Map<String, Set<String>> processTokenToRecipeIds;
        final Map<String, Set<String>> machineItemToRecipeTypes;
        final int supportedRecipeCount;
        final int partialRecipeCount;
        final int unsupportedRecipeCount;
        final Map<String, Integer> unsupportedCategoryCounts;
        final InstalledModCatalogService modCatalog;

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
                Map<String, List<ItemIdentity>> itemsByPath,
                Map<String, Set<String>> tokenToItemIds,
                Map<String, List<String>> tagToItems,
                Map<String, Set<String>> tagToMemberSet,
                Map<String, Set<String>> itemToTags,
                Map<String, RecipeRecord> recipesById,
                Map<String, Set<String>> outputItemToRecipeIds,
                Map<String, Set<String>> outputTokenToRecipeIds,
                Map<String, Set<String>> inputItemToRecipeIds,
                Map<String, Set<String>> inputTagToRecipeIds,
                Map<String, Set<String>> recipeTypeToRecipeIds,
                Map<String, Set<String>> processTokenToRecipeIds,
                Map<String, Set<String>> machineItemToRecipeTypes,
                int supportedRecipeCount,
                int partialRecipeCount,
                int unsupportedRecipeCount,
                Map<String, Integer> unsupportedCategoryCounts,
                InstalledModCatalogService modCatalog) {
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
            this.inputTagToRecipeIds = inputTagToRecipeIds;
            this.recipeTypeToRecipeIds = recipeTypeToRecipeIds;
            this.processTokenToRecipeIds = processTokenToRecipeIds;
            this.machineItemToRecipeTypes = machineItemToRecipeTypes;
            this.supportedRecipeCount = supportedCount(supportedRecipeCount);
            this.partialRecipeCount = partialRecipeCount;
            this.unsupportedRecipeCount = unsupportedRecipeCount;
            this.unsupportedCategoryCounts = unsupportedCategoryCounts;
            this.modCatalog = modCatalog != null ? modCatalog : new InstalledModCatalogService();
        }

        private static int supportedCount(int val) {
            return Math.max(0, val);
        }

        static IndexSnapshot unready(long generation, String reason) {
            return unready(generation, reason, new InstalledModCatalogService());
        }

        static IndexSnapshot unready(long generation, String reason, InstalledModCatalogService preservedCatalog) {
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
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    0,
                    0,
                    0,
                    Map.of(),
                    preservedCatalog);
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
