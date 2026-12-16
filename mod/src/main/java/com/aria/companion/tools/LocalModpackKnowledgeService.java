package com.aria.companion.tools;

import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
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
                        snapshotRef.set(IndexSnapshot.unready(capture.generation(), reason));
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
                    snapshotRef.set(IndexSnapshot.unready(capture.generation(), reason));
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
            snapshotRef.set(IndexSnapshot.unready(current.generation, safeReason));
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
            // Fallback tag membership only if capture didn't declare that tag at all.
            for (RecipeIngredientSpec ing : normalized.inputs()) {
                if (ing != null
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
                if (ing == null || ing.customOrUnsupported() || RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
                    continue;
                }
                if (ing.tagId() != null && !ing.tagId().isBlank()) {
                    inputTagToRecipeIds.computeIfAbsent(ing.tagId(), k -> new LinkedHashSet<>()).add(recipe.recipeId());
                    List<String> members = frozenTagToItems.getOrDefault(ing.tagId(), List.of());
                    for (String member : members) {
                        inputItemToRecipeIds.computeIfAbsent(member, k -> new LinkedHashSet<>()).add(recipe.recipeId());
                    }
                }
                for (IngredientAlternative alt : ing.alternatives()) {
                    if (alt != null && !alt.itemId().isEmpty()) {
                        inputItemToRecipeIds.computeIfAbsent(alt.itemId(), k -> new LinkedHashSet<>())
                                .add(recipe.recipeId());
                    }
                }
            }
        }

        for (String cat : capture.unsupportedCategories()) {
            String normCat = KnowledgeTextNormalizer.normalizeId(cat);
            if (!normCat.isEmpty()) {
                unsupportedCounts.putIfAbsent(normCat, 1);
            }
        }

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
                supportedCount,
                partialCount,
                unsupportedCount,
                Map.copyOf(unsupportedCounts));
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
        boolean specialDynamic = type.startsWith("minecraft:crafting_special");
        if (specialDynamic) {
            mechanics.add("dynamic_special_recipe");
        } else if (!type.isEmpty() && !standardType) {
            inferUnsupportedMachineMechanics(type, raw.categoryLabel(), mechanics);
        }

        int usableInputs = 0;
        boolean hasUnsupportedIngredient = false;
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
            }
        }

        int concreteOutputs = 0;
        boolean hasDynamicOutput = false;
        for (RecipeOutputSpec out : raw.outputs()) {
            if (out == null) {
                continue;
            }
            if (out.dynamicOrEmpty() || out.itemId().isEmpty()) {
                hasDynamicOutput = true;
                mechanics.add("dynamic_or_empty_output");
            } else {
                concreteOutputs++;
            }
        }

        RecipeSupportLevel effective = raw.supportLevel();
        if (specialDynamic
                || concreteOutputs == 0
                || raw.inputs().isEmpty()
                || (usableInputs == 0 && hasUnsupportedIngredient)) {
            effective = RecipeSupportLevel.UNSUPPORTED;
        } else if ((!mechanics.isEmpty() || !standardType || hasUnsupportedIngredient || hasDynamicOutput)
                && effective == RecipeSupportLevel.SUPPORTED) {
            effective = RecipeSupportLevel.PARTIAL;
        }

        return new RecipeRecord(
                raw.recipeId(),
                raw.recipeType(),
                raw.modNamespace(),
                raw.categoryLabel(),
                effective,
                raw.inputs(),
                raw.outputs(),
                raw.datapackModifiedOrAdded(),
                raw.overridesVanilla(),
                List.copyOf(mechanics),
                raw.source());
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

        List<ScoredItem> scored = new ArrayList<>(candidateIds.size());
        for (String itemId : candidateIds) {
            ItemIdentity item = snap.itemsById.get(itemId);
            if (item == null) {
                continue;
            }
            int score = KnowledgeTextNormalizer.scoreItemMatch(rawQuery, item);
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

        // Exact item ID hit (direct input + tag membership)
        addUsagesForItemId(snap, normId, 1000, bestByRecipeId);

        // Also match items by name/path/token
        for (ItemIdentity item : findMatchingItems(snap, rawQuery)) {
            int score = item.itemId().equals(normId) ? 1000 : 750;
            addUsagesForItemId(snap, item.itemId(), score, bestByRecipeId);
        }

        // If query matched a tag directly without leading '#'
        String bareTag = ItemIdentity.normalizeTagId(normId);
        for (String rid : snap.inputTagToRecipeIds.getOrDefault(bareTag, Set.of())) {
            RecipeRecord rec = snap.recipesById.get(rid);
            if (rec != null) {
                bestByRecipeId.putIfAbsent(rid, new UsageCandidate(rec, "TAG_INGREDIENT", 700));
            }
        }
        return new ArrayList<>(bestByRecipeId.values());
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
            int score = "INGREDIENT".equals(role) ? baseScore : Math.max(0, baseScore - 20);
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
                int score = Math.max(0, baseScore - 20);
                UsageCandidate prev = out.get(rid);
                if (prev == null || score > prev.directMatchScore) {
                    out.put(rid, new UsageCandidate(rec, "TAG_INGREDIENT", score));
                }
            }
        }
    }

    private static String determineRoleForItem(RecipeRecord recipe, String itemId, Set<String> itemTags) {
        for (RecipeIngredientSpec ing : recipe.inputs()) {
            if (ing == null) {
                continue;
            }
            for (IngredientAlternative alt : ing.alternatives()) {
                if (alt != null && itemId.equals(alt.itemId())) {
                    return RecipeIngredientSpec.KIND_TAG.equals(ing.kind()) ? "TAG_INGREDIENT" : "INGREDIENT";
                }
            }
            if (ing.tagId() != null && itemTags.contains(ing.tagId())) {
                return "TAG_INGREDIENT";
            }
        }
        return "INGREDIENT";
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
        if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind()) && spec.tagId() != null) {
            return "#" + spec.tagId() + " x" + spec.count();
        }
        if (spec.alternatives().isEmpty()) {
            String raw = spec.rawSummary().isEmpty() ? "unknown" : spec.rawSummary();
            return raw + " x" + spec.count();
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
        return joined + " x" + spec.count();
    }

    private static String formatOutputSummary(RecipeOutputSpec out) {
        if (out.dynamicOrEmpty() || out.itemId().isEmpty()) {
            String label = out.displayName().isEmpty() ? "dynamic_output" : out.displayName();
            return "[动态产物] " + label;
        }
        String base = out.displayName().isEmpty()
                ? out.itemId()
                : out.displayName() + " (" + out.itemId() + ")";
        String comp = KnowledgeTextNormalizer.formatComponentBrief(out.components());
        return (comp.isEmpty() ? base : base + " " + comp) + " x" + out.count();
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
        final int supportedRecipeCount;
        final int partialRecipeCount;
        final int unsupportedRecipeCount;
        final Map<String, Integer> unsupportedCategoryCounts;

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
                int supportedRecipeCount,
                int partialRecipeCount,
                int unsupportedRecipeCount,
                Map<String, Integer> unsupportedCategoryCounts) {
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
            this.supportedRecipeCount = supportedCount(supportedRecipeCount);
            this.partialRecipeCount = partialRecipeCount;
            this.unsupportedRecipeCount = unsupportedRecipeCount;
            this.unsupportedCategoryCounts = unsupportedCategoryCounts;
        }

        private static int supportedCount(int val) {
            return Math.max(0, val);
        }

        static IndexSnapshot unready(long generation, String reason) {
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
                    0,
                    0,
                    0,
                    Map.of());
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
