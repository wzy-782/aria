package com.aria.companion.game;

import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.RecipeCaptureContext;
import com.aria.companion.game.recipe.RecipeFilterPolicy;
import com.aria.companion.game.recipe.mods.ModRecipeInterpreters;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.CompositePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceFilterSection;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagKey;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;

/**
 * Dedicated server-thread extractor capturing live registered items, item tags, and active
 * {@link RecipeManager} recipes (including datapack overrides/removals and honest modded-machine
 * support classification) into deeply immutable {@link RuntimeKnowledgeCapture} snapshots.
 *
 * <p>Strictly common-safe: ZERO {@code net.minecraft.client.*} imports.
 */
public final class RuntimeRegistryAndRecipeCapture {
    public static final long DEFAULT_TICK_SLICE_BUDGET_NANOS = 12_000_000L;
    public static final int DEFAULT_MAX_WORK_UNITS_PER_SLICE = 500;

    private static final int MAX_TOOLTIP_LINES = 4;
    private static final int MAX_DESCRIPTION_CHARS = 240;
    private static final int MAX_EXACT_ALTERNATIVES = 4096;
    private static final int MAX_CACHED_RECIPE_RECORDS = 32768;
    private static final int MAX_IMMUTABLE_PACK_CACHE_ENTRIES = 32768;
    private static final int MAX_IMMUTABLE_PACK_PROVENANCE_ENTRIES = 512;
    private static final FileToIdConverter RECIPE_FILE_CONVERTER = FileToIdConverter.json("recipe");
    private static final Map<Integer, List<CachedRecipeEntry>> RECIPE_RECORD_CACHE = new LinkedHashMap<>();
    private static final Map<String, ImmutablePackCacheEntry> IMMUTABLE_PACK_RECIPE_CACHE =
            new LinkedHashMap<>();
    private static final Map<ImmutablePackListingKey, CachedImmutablePackRecipes> IMMUTABLE_PACK_PROVENANCE_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<ImmutablePackListingKey, CachedImmutablePackRecipes> eldest) {
                    return size() > MAX_IMMUTABLE_PACK_PROVENANCE_ENTRIES;
                }
            };
    private static final ResourceLocation MEKANISM_CHEMICAL_REGISTRY_ID =
            ResourceLocation.fromNamespaceAndPath("mekanism", "chemical");
    private static final Set<String> RUNTIME_RECIPE_MUTATOR_MOD_IDS = Set.of(
            "kubejs", "crafttweaker", "zenscript", "morejs");
    private static final Object ITEM_CACHE_LOCK = new Object();
    private static SortedItemsCache sortedItemsCache;
    private static ItemMetaCache itemMetaCache;
    private static volatile RecipeCaptureContext.CaptureWorkStats lastCaptureWorkStats =
            RecipeCaptureContext.CaptureWorkStats.EMPTY;
    private static volatile long lastCaptureDurationNs = -1L;

    private static final ClassValue<ModdedRecipeClassProbe> MODDED_RECIPE_PROBES = new ClassValue<>() {
        @Override
        protected ModdedRecipeClassProbe computeValue(Class<?> type) {
            return new ModdedRecipeClassProbe(
                    findNoArgMethod(type, "getFluidIngredients"),
                    findNoArgMethod(type, "getFluidResults"),
                    findNoArgMethod(type, "getRequiredHeat"),
                    findNoArgMethod(type, "getTool") != null,
                    findNoArgMethod(type, "getRollableResults"));
        }
    };

    private static final ClassValue<Optional<Method>> CHANCE_METHOD_CACHE = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            return Optional.ofNullable(findNoArgMethod(type, "getChance"));
        }
    };

    private RuntimeRegistryAndRecipeCapture() {}

    /**
     * Returns deterministic work-counting statistics from the most recent {@link #captureFrom}
     * invocation (for regression testing without wall-clock assertions).
     */
    public static RecipeCaptureContext.CaptureWorkStats lastCaptureWorkStats() {
        return lastCaptureWorkStats;
    }

    /**
     * Returns the cumulative server-thread execution time (nanoseconds) of the most recently
     * finalized {@link #captureFrom} or {@link IncrementalCaptureSession} capture.
     */
    public static long lastCaptureDurationNs() {
        return lastCaptureDurationNs;
    }

    static void clearItemMetadataCacheForTesting() {
        synchronized (ITEM_CACHE_LOCK) {
            sortedItemsCache = null;
            itemMetaCache = null;
        }
    }

    static void clearImmutablePackCacheForTesting() {
        synchronized (IMMUTABLE_PACK_RECIPE_CACHE) {
            IMMUTABLE_PACK_RECIPE_CACHE.clear();
        }
        synchronized (IMMUTABLE_PACK_PROVENANCE_CACHE) {
            IMMUTABLE_PACK_PROVENANCE_CACHE.clear();
        }
    }

    static RuntimeKnowledgeCapture captureFromWithModsForTesting(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager,
            long generation,
            List<InstalledModMetadata> installedModsOverride) {
        return new IncrementalCaptureSession(
                        recipeManager, registries, resourceManager, generation, null, installedModsOverride)
                .completeSynchronously();
    }

    static boolean detectRuntimeRecipeMutatorEnvironment(
            Collection<InstalledModMetadata> installedMods, ResourceManager resourceManager) {
        if (hasRecipeMutatorMod(installedMods)) {
            return true;
        }
        if (resourceManager == null) {
            return false;
        }
        try {
            return hasVirtualScriptPack(resourceManager.listPacks().toList());
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean hasRecipeMutatorMod(Collection<InstalledModMetadata> installedMods) {
        if (installedMods == null || installedMods.isEmpty()) {
            return false;
        }
        for (InstalledModMetadata mod : installedMods) {
            if (mod == null) {
                continue;
            }
            String id = mod.modId();
            if (id != null && RUNTIME_RECIPE_MUTATOR_MOD_IDS.contains(id.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    static boolean hasVirtualScriptPack(Collection<? extends PackResources> packs) {
        if (packs == null || packs.isEmpty()) {
            return false;
        }
        for (PackResources pack : packs) {
            if (isPotentialRuntimeScriptPack(pack)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPotentialRuntimeScriptPack(PackResources pack) {
        if (pack == null) {
            return false;
        }
        String packId = null;
        try {
            packId = pack.packId();
        } catch (Throwable ignored) {
            packId = null;
        }
        PackLocationInfo info = null;
        try {
            info = pack.location();
        } catch (Throwable ignored) {
            info = null;
        }
        String infoId = info != null ? info.id() : null;
        if (containsKnownRecipeMutatorToken(packId) || containsKnownRecipeMutatorToken(infoId)) {
            return true;
        }
        String effectiveId = (packId != null && !packId.isBlank()) ? packId : infoId;
        String lowerId = effectiveId == null ? "" : effectiveId.trim().toLowerCase(Locale.ROOT);
        if (isVanillaBuiltinPack(pack)
                || "vanilla".equals(lowerId)
                || "mod_data".equals(lowerId)
                || "mod_resources".equals(lowerId)
                || "programer_art".equals(lowerId)
                || "programmer_art".equals(lowerId)
                || "high_contrast".equals(lowerId)
                || lowerId.startsWith("mod/")
                || lowerId.startsWith("file/")
                || lowerId.startsWith("server/")) {
            return false;
        }
        PackSource source = info != null ? info.source() : null;
        if (source == PackSource.BUILT_IN
                || source == PackSource.WORLD
                || source == PackSource.SERVER
                || source == PackSource.FEATURE) {
            return false;
        }
        return true;
    }

    private static boolean containsKnownRecipeMutatorToken(String rawPackId) {
        if (rawPackId == null || rawPackId.isBlank()) {
            return false;
        }
        String lower = rawPackId.trim().toLowerCase(Locale.ROOT);
        return lower.contains("kubejs")
                || lower.contains("crafttweaker")
                || lower.contains("zenscript")
                || lower.contains("morejs");
    }

    private static Language safeCurrentLanguage() {
        try {
            return Language.getInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public record SliceResult(
            String phase,
            int workUnitsProcessed,
            int recipesProcessed,
            boolean done,
            RuntimeKnowledgeCapture capture) {}

    /**
     * Starts an incremental tick-spread capture session on the Minecraft server thread.
     * Call {@link IncrementalCaptureSession#step(long, int)} once per server tick until
     * {@link SliceResult#done()} returns {@code true}.
     */
    public static IncrementalCaptureSession startIncrementalCapture(MinecraftServer server, long generation) {
        Objects.requireNonNull(server, "server");
        if (!server.isSameThread()) {
            throw new IllegalStateException(
                    "RuntimeRegistryAndRecipeCapture.startIncrementalCapture must run on the server thread");
        }
        return new IncrementalCaptureSession(
                server.getRecipeManager(),
                server.registryAccess(),
                server.getResourceManager(),
                generation,
                null,
                null,
                server);
    }

    /**
     * Starts an incremental capture session from explicit registry/recipe/resource handles
     * (usable on the server thread and in standalone unit tests without a live server).
     */
    public static IncrementalCaptureSession startIncrementalCaptureFrom(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager,
            long generation) {
        return new IncrementalCaptureSession(recipeManager, registries, resourceManager, generation, null);
    }

    /**
     * Stateful incremental capture session that spreads server-thread item/tag/provenance/recipe
     * extraction across bounded slices so no single server tick stalls. Produces a deeply immutable
     * {@link RuntimeKnowledgeCapture} byte/semantically identical to {@link #captureFrom}.
     */
    public static final class IncrementalCaptureSession {
        private enum Phase {
            INIT_AND_ITEMS,
            TAGS_SWEEP,
            PROVENANCE,
            RECIPES_INIT,
            RECIPES_BATCH,
            FINALIZE,
            DONE,
            CANCELLED
        }

        private final long generation;
        private final long capturedAtMs;
        private RecipeManager recipeManager;
        private final HolderLookup.Provider registries;
        private ResourceManager resourceManager;
        private final List<ExtractedHolderRecord> holderRecordsOut;
        private final List<InstalledModMetadata> installedModsOverride;
        private MinecraftServer server;

        private final List<String> unknownReasons = new ArrayList<>();
        private final Set<String> unsupportedCategories = new TreeSet<>();
        private final Map<String, TreeSet<String>> tagToItemIdsMutable = new TreeMap<>();
        private final Map<String, String> displayNameById;
        private final RecipeCaptureContext captureCtx;

        private Phase phase = Phase.INIT_AND_ITEMS;
        private boolean cancelled;
        private boolean done;
        private int totalSlicesExecuted;
        private int totalRecipesProcessed;
        private long cumulativeStepNanos;
        private RuntimeKnowledgeCapture finalCapture;

        // Phase 1 (INIT_AND_ITEMS) working state
        private List<InstalledModMetadata> installedMods = List.of();
        private boolean runtimeRecipeMutatorDetected;
        private SortedItemsCache sortedItems;
        private boolean dedicatedServer;
        private Language capturedLanguage;
        private boolean itemMetaCacheWasWarm;
        private boolean itemPhaseInitialized;
        private Item.TooltipContext tooltipContext;
        private IdentityHashMap<Item, BaseItemMeta> workingMetaByItem;
        private List<Component> reusableHoverLines;
        private int itemMetaCursor;

        // Phase 2 (TAGS_SWEEP) output
        private List<ItemIdentity> registeredItems = List.of();
        private Map<String, List<String>> tagToItemIds = Map.of();
        private Map<String, Long> tagMemberHashes = Map.of();
        private final Map<String, Long> nonItemTagHashCache = new HashMap<>(64);
        private long displayNamesFingerprint;
        private long contextFingerprint;

        // Phase 3 (PROVENANCE) incremental working state & output
        private boolean provInitialized;
        private List<PackResources> provPacks;
        private int provPackCursor;
        private List<String> provCurrentNamespaces;
        private int provNsCursor;
        private CachedPackMeta provCurrentPackMeta;
        private ImmutablePackListingKey provCurrentCacheKey;
        private ResourceFilterSection provCurrentFilterSection;
        private List<ResourceLocation> provCurrentCollectedRecipes;
        private IdentityHashMap<PackResources, CachedPackMeta> provPackMetaCache;
        private Map<ResourceLocation, Object> provAccMap;
        private Map<ResourceLocation, RecipePackProvenance> provenanceMap = Map.of();

        // Phase 4/5 (RECIPES_INIT & RECIPES_BATCH) working state
        private List<HolderWithId> sortedHolders = List.of();
        private RecipePackProvenance[] provenances;
        private RecipeRecord[] cachedRecords;
        private ImmutablePackCacheEntry[] candidateImmutableEntries;
        private DynamicOps<JsonElement> cachedRegistryOps = JsonOps.INSTANCE;
        private List<RecipeRecord> loadedRecipes = List.of();
        private List<PendingCacheStore> pendingRecordStores;
        private List<PendingImmutablePackStore> pendingImmutableStores;
        private int recipeCursor;

        IncrementalCaptureSession(
                RecipeManager recipeManager,
                HolderLookup.Provider registries,
                ResourceManager resourceManager,
                long generation,
                List<ExtractedHolderRecord> holderRecordsOut) {
            this(recipeManager, registries, resourceManager, generation, holderRecordsOut, null);
        }

        IncrementalCaptureSession(
                RecipeManager recipeManager,
                HolderLookup.Provider registries,
                ResourceManager resourceManager,
                long generation,
                List<ExtractedHolderRecord> holderRecordsOut,
                List<InstalledModMetadata> installedModsOverride) {
            this(recipeManager, registries, resourceManager, generation, holderRecordsOut, installedModsOverride, null);
        }

        private IncrementalCaptureSession(
                RecipeManager recipeManager,
                HolderLookup.Provider registries,
                ResourceManager resourceManager,
                long generation,
                List<ExtractedHolderRecord> holderRecordsOut,
                List<InstalledModMetadata> installedModsOverride,
                MinecraftServer server) {
            this.generation = generation;
            this.capturedAtMs = System.currentTimeMillis();
            this.recipeManager = recipeManager;
            this.registries = registries;
            this.resourceManager = resourceManager;
            this.holderRecordsOut = holderRecordsOut;
            this.installedModsOverride = installedModsOverride;
            this.server = server;
            this.displayNameById = new LinkedHashMap<>(Math.max(16, BuiltInRegistries.ITEM.size() * 2));
            this.captureCtx = new RecipeCaptureContext(registries, this.displayNameById);
        }

        boolean isRuntimeRecipeMutatorDetected() {
            return runtimeRecipeMutatorDetected;
        }

        public long generation() {
            return generation;
        }

        public boolean isDone() {
            return done;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public String currentPhase() {
            return phase.name();
        }

        public int totalSlicesExecuted() {
            return totalSlicesExecuted;
        }

        public int totalRecipesProcessed() {
            return totalRecipesProcessed;
        }

        public RecipeCaptureContext.CaptureWorkStats currentWorkStats() {
            return captureCtx.snapshotStats();
        }

        public void cancel() {
            if (!done) {
                cancelled = true;
                done = true;
                phase = Phase.CANCELLED;
                releaseTransientReferences();
            }
        }

        RuntimeKnowledgeCapture completeSynchronously() {
            SliceResult res;
            do {
                res = step(Long.MAX_VALUE, Integer.MAX_VALUE);
            } while (!res.done());
            return res.capture();
        }

        public SliceResult step(long maxSliceNanos, int maxWorkUnits) {
            if (cancelled) {
                return new SliceResult(Phase.CANCELLED.name(), 0, 0, true, null);
            }
            if (done) {
                return new SliceResult(Phase.DONE.name(), 0, 0, true, finalCapture);
            }
            long budgetNanos = Math.max(1L, maxSliceNanos);
            int workCap = Math.max(1, maxWorkUnits);
            long sliceStartNs = System.nanoTime();
            totalSlicesExecuted++;
            captureCtx.recordSliceExecuted();

            try (RecipeCaptureContext.Scope ignoredScope = captureCtx.enter()) {
                return switch (phase) {
                    case INIT_AND_ITEMS -> stepInitAndItems(sliceStartNs, budgetNanos, workCap);
                    case TAGS_SWEEP -> stepTagsSweep();
                    case PROVENANCE -> stepProvenance(sliceStartNs, budgetNanos);
                    case RECIPES_INIT -> stepRecipesInit();
                    case RECIPES_BATCH -> stepRecipesBatch(sliceStartNs, budgetNanos, workCap);
                    case FINALIZE -> stepFinalize(sliceStartNs);
                    case DONE -> new SliceResult(Phase.DONE.name(), 0, 0, true, finalCapture);
                    case CANCELLED -> new SliceResult(Phase.CANCELLED.name(), 0, 0, true, null);
                };
            } finally {
                if (phase != Phase.DONE) {
                    cumulativeStepNanos += Math.max(0L, System.nanoTime() - sliceStartNs);
                }
            }
        }

        private SliceResult stepInitAndItems(long sliceStartNs, long budgetNanos, int workCap) {
            if (!itemPhaseInitialized) {
                itemPhaseInitialized = true;
                installedMods = installedModsOverride != null
                        ? List.copyOf(installedModsOverride)
                        : InstalledModMetadataCapture.captureInstalledMods();
                runtimeRecipeMutatorDetected = hasRecipeMutatorMod(installedMods);
                sortedItems = getOrBuildSortedItemsCache();
                dedicatedServer = isDedicatedServerDist();
                Language currentLanguage = safeCurrentLanguage();
                capturedLanguage = currentLanguage;
                boolean nullRegistries = registries == null;
                synchronized (ITEM_CACHE_LOCK) {
                    if (itemMetaCache != null
                            && currentLanguage != null
                            && itemMetaCache.languageRef() != null
                            && itemMetaCache.languageRef().get() == currentLanguage
                            && itemMetaCache.dedicatedServer() == dedicatedServer
                            && itemMetaCache.registrySize() == sortedItems.registrySize()
                            && itemMetaCache.nullRegistries() == nullRegistries
                            && (nullRegistries || itemMetaCache.registriesRef().get() == registries)) {
                        itemMetaCacheWasWarm = true;
                        workingMetaByItem = itemMetaCache.byItem();
                    }
                }
                if (!itemMetaCacheWasWarm) {
                    tooltipContext = registries != null ? Item.TooltipContext.of(registries) : Item.TooltipContext.EMPTY;
                    workingMetaByItem = new IdentityHashMap<>(Math.max(16, sortedItems.entries().size()));
                    reusableHoverLines = new ArrayList<>(8);
                    itemMetaCursor = 0;
                }
            }

            if (itemMetaCacheWasWarm) {
                phase = Phase.TAGS_SWEEP;
                return stepTagsSweep();
            }

            List<SortedItemEntry> entries = sortedItems.entries();
            int totalEntries = entries.size();
            int processed = 0;
            while (itemMetaCursor < totalEntries) {
                SortedItemEntry entry = entries.get(itemMetaCursor++);
                processed++;
                if (!entry.lookupFailed() && entry.item() != null) {
                    Item item = entry.item();
                    ItemStack defaultStack = ItemStack.EMPTY;
                    try {
                        defaultStack = new ItemStack(item);
                    } catch (Throwable ignored) {
                        // Some special items may fail default stack creation outside full world init.
                    }
                    String displayName = extractSafeDisplayName(item, defaultStack, entry.itemId());
                    String description = extractSafeItemDescription(
                            item,
                            defaultStack,
                            entry.namespace(),
                            displayName,
                            tooltipContext,
                            dedicatedServer,
                            reusableHoverLines);
                    workingMetaByItem.put(item, new BaseItemMeta(displayName, description));
                    captureCtx.recordItemMetaCacheMiss();
                }
                if (processed >= workCap || (System.nanoTime() - sliceStartNs) >= budgetNanos) {
                    break;
                }
            }

            if (itemMetaCursor >= totalEntries) {
                if (capturedLanguage != null && safeCurrentLanguage() == capturedLanguage) {
                    boolean nullRegistries = registries == null;
                    ItemMetaCache built = new ItemMetaCache(
                            nullRegistries,
                            nullRegistries ? null : new WeakReference<>(registries),
                            new WeakReference<>(capturedLanguage),
                            dedicatedServer,
                            sortedItems.registrySize(),
                            workingMetaByItem);
                    synchronized (ITEM_CACHE_LOCK) {
                        itemMetaCache = built;
                    }
                }
                reusableHoverLines = null;
                phase = Phase.TAGS_SWEEP;
            }
            return new SliceResult(Phase.INIT_AND_ITEMS.name(), Math.max(1, processed), 0, false, null);
        }

        private SliceResult stepTagsSweep() {
            registeredItems = assembleRegisteredItemsAndLiveTags(
                    sortedItems,
                    workingMetaByItem,
                    itemMetaCacheWasWarm,
                    tagToItemIdsMutable,
                    displayNameById,
                    unknownReasons,
                    captureCtx);

            Map<String, List<String>> frozenTags = new LinkedHashMap<>(tagToItemIdsMutable.size() * 2);
            Map<String, Long> tagHashes = new HashMap<>(Math.max(16, tagToItemIdsMutable.size() * 2));
            for (Map.Entry<String, TreeSet<String>> entry : tagToItemIdsMutable.entrySet()) {
                TreeSet<String> members = entry.getValue();
                frozenTags.put(entry.getKey(), List.copyOf(members));
                tagHashes.put(entry.getKey(), computeTagMemberHash(members));
            }
            tagToItemIds = frozenTags;
            tagMemberHashes = tagHashes;
            displayNamesFingerprint = computeDisplayNamesFingerprint(displayNameById);
            contextFingerprint = computeContextFingerprint(
                    tagToItemIdsMutable, registeredItems.size(), registries, displayNamesFingerprint);
            phase = Phase.PROVENANCE;
            return new SliceResult(Phase.TAGS_SWEEP.name(), 1, 0, false, null);
        }

        private SliceResult stepProvenance(long sliceStartNs, long budgetNanos) {
            if (!provInitialized) {
                provInitialized = true;
                if (resourceManager == null) {
                    provenanceMap = Map.of();
                    phase = Phase.RECIPES_INIT;
                    return new SliceResult(Phase.PROVENANCE.name(), 1, 0, false, null);
                }
                if (!(resourceManager instanceof MultiPackResourceManager)) {
                    if (!runtimeRecipeMutatorDetected) {
                        try {
                            List<PackResources> activePacks = resourceManager.listPacks().toList();
                            if (hasVirtualScriptPack(activePacks)) {
                                runtimeRecipeMutatorDetected = true;
                            }
                        } catch (Throwable ignored) {
                            // Ignore minimal test ResourceManagers whose listPacks() throws.
                        }
                    }
                    provenanceMap = inspectRecipeProvenanceFallback(resourceManager, captureCtx);
                    phase = Phase.RECIPES_INIT;
                    return new SliceResult(Phase.PROVENANCE.name(), 1, 0, false, null);
                }
                try {
                    provPacks = resourceManager.listPacks().toList();
                } catch (Throwable ignored) {
                    provenanceMap = inspectRecipeProvenanceFallback(resourceManager, captureCtx);
                    phase = Phase.RECIPES_INIT;
                    return new SliceResult(Phase.PROVENANCE.name(), 1, 0, false, null);
                }
                if (!runtimeRecipeMutatorDetected && hasVirtualScriptPack(provPacks)) {
                    runtimeRecipeMutatorDetected = true;
                }
                if (provPacks.isEmpty()) {
                    provenanceMap = Map.of();
                    provPacks = null;
                    phase = Phase.RECIPES_INIT;
                    return new SliceResult(Phase.PROVENANCE.name(), 1, 0, false, null);
                }
                provPackCursor = 0;
                provCurrentNamespaces = null;
                provNsCursor = 0;
                provPackMetaCache = new IdentityHashMap<>(Math.max(16, provPacks.size() * 2));
                provAccMap = new HashMap<>(8192);
            }

            int unitsProcessed = 0;
            int totalPacks = provPacks.size();
            while (provPackCursor < totalPacks) {
                PackResources pack = provPacks.get(provPackCursor);
                if (provCurrentNamespaces == null) {
                    CachedPackMeta meta = resolvePackMetaFromPack(pack, provPackMetaCache, captureCtx);
                    ImmutablePackListingKey cacheKey = immutablePackListingKey(pack, meta);
                    CachedImmutablePackRecipes cached = null;
                    if (cacheKey != null) {
                        synchronized (IMMUTABLE_PACK_PROVENANCE_CACHE) {
                            cached = IMMUTABLE_PACK_PROVENANCE_CACHE.get(cacheKey);
                        }
                    }
                    if (cached != null) {
                        applyPackFilterToAccumulator(cached.filterSection(), provAccMap);
                        List<ResourceLocation> cachedIds = cached.recipeIds();
                        for (int i = 0; i < cachedIds.size(); i++) {
                            recordProvenanceHit(provAccMap, cachedIds.get(i), meta);
                        }
                        provPackCursor++;
                        unitsProcessed++;
                        if (provPackCursor < totalPacks && (System.nanoTime() - sliceStartNs) >= budgetNanos) {
                            break;
                        }
                        continue;
                    }

                    provCurrentFilterSection = readPackFilterSection(pack);
                    applyPackFilterToAccumulator(provCurrentFilterSection, provAccMap);
                    provCurrentPackMeta = meta;
                    provCurrentCacheKey = cacheKey;
                    provCurrentCollectedRecipes = cacheKey != null ? new ArrayList<>(64) : null;
                    Set<String> nsSet;
                    try {
                        nsSet = pack.getNamespaces(PackType.SERVER_DATA);
                    } catch (Throwable ignored) {
                        nsSet = Set.of();
                    }
                    provCurrentNamespaces = (nsSet == null || nsSet.isEmpty()) ? List.of() : new ArrayList<>(nsSet);
                    provNsCursor = 0;
                }

                while (provNsCursor < provCurrentNamespaces.size()) {
                    String ns = provCurrentNamespaces.get(provNsCursor++);
                    try {
                        pack.listResources(PackType.SERVER_DATA, ns, "recipe", (fileLoc, ioSupplier) -> {
                            if (fileLoc == null) {
                                return;
                            }
                            String path = fileLoc.getPath();
                            if (path.endsWith(".json") && path.startsWith("recipe/") && path.length() >= 12) {
                                ResourceLocation recipeId = RECIPE_FILE_CONVERTER.fileToId(fileLoc);
                                recordProvenanceHit(provAccMap, recipeId, provCurrentPackMeta);
                                if (provCurrentCollectedRecipes != null) {
                                    provCurrentCollectedRecipes.add(recipeId);
                                }
                            }
                        });
                    } catch (Throwable ignored) {
                        // Ignore unreadable pack namespace so remaining packs continue cleanly.
                    }
                    unitsProcessed++;
                    if (provNsCursor < provCurrentNamespaces.size()
                            && (System.nanoTime() - sliceStartNs) >= budgetNanos) {
                        return new SliceResult(Phase.PROVENANCE.name(), Math.max(1, unitsProcessed), 0, false, null);
                    }
                }

                if (provCurrentCacheKey != null) {
                    CachedImmutablePackRecipes built = new CachedImmutablePackRecipes(
                            provCurrentFilterSection,
                            provCurrentCollectedRecipes == null || provCurrentCollectedRecipes.isEmpty()
                                    ? List.of()
                                    : List.copyOf(provCurrentCollectedRecipes));
                    synchronized (IMMUTABLE_PACK_PROVENANCE_CACHE) {
                        IMMUTABLE_PACK_PROVENANCE_CACHE.put(provCurrentCacheKey, built);
                    }
                }
                provCurrentNamespaces = null;
                provCurrentPackMeta = null;
                provCurrentCacheKey = null;
                provCurrentFilterSection = null;
                provCurrentCollectedRecipes = null;
                provPackCursor++;
                if (provPackCursor < totalPacks && (System.nanoTime() - sliceStartNs) >= budgetNanos) {
                    break;
                }
            }

            if (provPackCursor >= totalPacks) {
                provenanceMap = finalizeProvenanceAccumulator(provAccMap);
                provPacks = null;
                provPackMetaCache = null;
                provAccMap = null;
                phase = Phase.RECIPES_INIT;
            }
            return new SliceResult(Phase.PROVENANCE.name(), Math.max(1, unitsProcessed), 0, false, null);
        }

        private SliceResult stepRecipesInit() {
            if (recipeManager == null) {
                unknownReasons.add("recipe_manager_unavailable");
                loadedRecipes = List.of();
                phase = Phase.FINALIZE;
                return new SliceResult(Phase.RECIPES_INIT.name(), 1, 0, false, null);
            }
            Collection<RecipeHolder<?>> rawHolders;
            try {
                rawHolders = recipeManager.getRecipes();
            } catch (Throwable ex) {
                unknownReasons.add("recipe_manager_read_error:" + safeReason(ex));
                loadedRecipes = List.of();
                phase = Phase.FINALIZE;
                return new SliceResult(Phase.RECIPES_INIT.name(), 1, 0, false, null);
            }

            sortedHolders = new ArrayList<>(rawHolders.size());
            for (RecipeHolder<?> holder : rawHolders) {
                if (holder == null || holder.id() == null || holder.value() == null) {
                    continue;
                }
                String rawIdStr = holder.id().toString();
                String recipeId = rawIdStr.toLowerCase(Locale.ROOT);
                sortedHolders.add(new HolderWithId(holder, rawIdStr, recipeId));
            }
            sortedHolders.sort(Comparator.comparing(HolderWithId::rawIdStr));

            int total = sortedHolders.size();
            loadedRecipes = new ArrayList<>(total);
            provenances = new RecipePackProvenance[total];
            cachedRecords = new RecipeRecord[total];
            boolean anyMiss = false;
            synchronized (RECIPE_RECORD_CACHE) {
                boolean cacheNonEmpty = !RECIPE_RECORD_CACHE.isEmpty();
                for (int i = 0; i < total; i++) {
                    HolderWithId hwi = sortedHolders.get(i);
                    RecipePackProvenance prov =
                            provenanceMap.getOrDefault(hwi.holder().id(), RecipePackProvenance.RUNTIME_FALLBACK);
                    provenances[i] = prov;
                    if (cacheNonEmpty) {
                        RecipeRecord hit = lookupCachedRecipeRecordLocked(
                                hwi.holder().value(), hwi.recipeId(), prov, registries, contextFingerprint);
                        if (hit != null) {
                            cachedRecords[i] = hit;
                            continue;
                        }
                    }
                    anyMiss = true;
                }
            }
            if (anyMiss) {
                synchronized (IMMUTABLE_PACK_RECIPE_CACHE) {
                    if (!IMMUTABLE_PACK_RECIPE_CACHE.isEmpty()) {
                        candidateImmutableEntries = new ImmutablePackCacheEntry[total];
                        for (int i = 0; i < total; i++) {
                            if (cachedRecords[i] == null && isImmutablePackEligible(provenances[i])) {
                                HolderWithId hwi = sortedHolders.get(i);
                                if (!isSmithingRecipe(hwi.holder().value())) {
                                    ImmutablePackCacheEntry cand =
                                            IMMUTABLE_PACK_RECIPE_CACHE.get(hwi.recipeId());
                                    if (cand != null
                                            && (!runtimeRecipeMutatorDetected
                                                    || (cand.shallowVanillaSig() != null
                                                            && cand.shallowSigComplete()))) {
                                        candidateImmutableEntries[i] = cand;
                                    }
                                }
                            }
                        }
                    } else {
                        candidateImmutableEntries = null;
                    }
                }
            } else {
                candidateImmutableEntries = null;
            }
            cachedRegistryOps = anyMiss
                    ? BoundedRecipeCodecExtractor.createRegistryJsonOps(registries)
                    : JsonOps.INSTANCE;
            pendingRecordStores = anyMiss ? new ArrayList<>(total) : null;
            pendingImmutableStores = anyMiss ? new ArrayList<>(total) : null;
            recipeCursor = 0;
            phase = total == 0 ? Phase.FINALIZE : Phase.RECIPES_BATCH;
            return new SliceResult(Phase.RECIPES_INIT.name(), 1, 0, false, null);
        }

        private SliceResult stepRecipesBatch(long sliceStartNs, long budgetNanos, int workCap) {
            int total = sortedHolders.size();
            int processedInSlice = 0;
            while (recipeCursor < total) {
                int idx = recipeCursor++;
                HolderWithId hwi = sortedHolders.get(idx);
                RecipeHolder<?> holder = hwi.holder();
                ResourceLocation id = holder.id();
                String recipeId = hwi.recipeId();
                RecipePackProvenance prov = provenances[idx];
                Recipe<?> recipe = holder.value();
                try {
                    RecipeRecord record = cachedRecords[idx];
                    if (record == null) {
                        ImmutablePackCacheEntry candidate =
                                candidateImmutableEntries != null ? candidateImmutableEntries[idx] : null;
                        if (candidate != null) {
                            record = validateImmutablePackCandidate(
                                    candidate,
                                    recipe,
                                    prov,
                                    registries,
                                    displayNamesFingerprint,
                                    tagMemberHashes,
                                    nonItemTagHashCache,
                                    runtimeRecipeMutatorDetected,
                                    captureCtx);
                        }
                        if (record != null) {
                            if (pendingRecordStores != null) {
                                pendingRecordStores.add(new PendingCacheStore(recipe, recipeId, prov, record));
                            }
                        } else {
                            boolean immutableEligible = isImmutablePackEligible(prov) && !isSmithingRecipe(recipe);
                            if (immutableEligible) {
                                captureCtx.beginRecipeDependencyTracking();
                            }
                            RecipeCaptureContext.RecipeDependencyTrace depTrace = null;
                            try {
                                record = extractRecipeRecord(
                                        holder,
                                        recipeId,
                                        registries,
                                        cachedRegistryOps,
                                        prov,
                                        displayNameById,
                                        captureCtx);
                            } finally {
                                if (immutableEligible) {
                                    depTrace = captureCtx.finishRecipeDependencyTracking();
                                }
                            }
                            if (pendingRecordStores != null) {
                                pendingRecordStores.add(new PendingCacheStore(recipe, recipeId, prov, record));
                            }
                            if (immutableEligible
                                    && pendingImmutableStores != null
                                    && depTrace != null
                                    && record.supportLevel() != RecipeSupportLevel.UNSUPPORTED
                                    && !depTrace.consultedUncacheableDynamicSource()) {
                                PendingImmutablePackStore immStore = buildPendingImmutablePackStore(
                                        recipe,
                                        recipeId,
                                        prov,
                                        registries,
                                        displayNamesFingerprint,
                                        tagMemberHashes,
                                        nonItemTagHashCache,
                                        depTrace,
                                        record,
                                        runtimeRecipeMutatorDetected,
                                        captureCtx);
                                if (immStore != null) {
                                    pendingImmutableStores.add(immStore);
                                }
                            }
                        }
                    }
                    if (!record.unsupportedMechanics().isEmpty()) {
                        unsupportedCategories.addAll(record.unsupportedMechanics());
                    }
                    loadedRecipes.add(record);
                    if (holderRecordsOut != null) {
                        holderRecordsOut.add(new ExtractedHolderRecord(holder, record));
                    }
                } catch (Throwable ex) {
                    String reason = "recipe_capture_exception:" + safeReason(ex);
                    unknownReasons.add(id + ":" + reason);
                    unsupportedCategories.add("recipe_capture_exception");
                    String serializerId = resolveSerializerId(recipe, captureCtx);
                    RecipeProcessMetadata errMeta = new RecipeProcessMetadata(
                            RecipeProcessMetadata.METHOD_UNSUPPORTED_SCHEMA,
                            "",
                            null,
                            "",
                            null,
                            1,
                            1,
                            List.of(),
                            List.of(),
                            List.of(reason));
                    RecipeRecord failed = new RecipeRecord(
                            recipeId,
                            resolveRecipeTypeId(recipe, captureCtx),
                            id.getNamespace(),
                            "",
                            RecipeSupportLevel.UNSUPPORTED,
                            List.of(),
                            List.of(RecipeOutputSpec.dynamicOutput(recipeId)),
                            prov.datapackModifiedOrAdded(),
                            prov.overridesVanilla(),
                            List.of(reason),
                            prov.source(),
                            serializerId,
                            errMeta);
                    loadedRecipes.add(failed);
                    if (holderRecordsOut != null) {
                        holderRecordsOut.add(new ExtractedHolderRecord(holder, failed));
                    }
                }
                processedInSlice++;
                totalRecipesProcessed++;
                if (processedInSlice >= workCap || (System.nanoTime() - sliceStartNs) >= budgetNanos) {
                    break;
                }
            }
            if (recipeCursor >= total) {
                phase = Phase.FINALIZE;
            }
            return new SliceResult(Phase.RECIPES_BATCH.name(), processedInSlice, processedInSlice, false, null);
        }

        private SliceResult stepFinalize(long sliceStartNs) {
            if (pendingRecordStores != null && !pendingRecordStores.isEmpty()) {
                storeCachedRecipeRecordsBatch(pendingRecordStores, registries, contextFingerprint);
            }
            if (pendingImmutableStores != null && !pendingImmutableStores.isEmpty()) {
                storeImmutablePackCacheBatch(pendingImmutableStores, captureCtx);
            }
            boolean complete = unknownReasons.isEmpty();
            finalCapture = new RuntimeKnowledgeCapture(
                    generation,
                    capturedAtMs,
                    registeredItems,
                    tagToItemIds,
                    loadedRecipes,
                    List.copyOf(unsupportedCategories),
                    complete,
                    unknownReasons,
                    installedMods,
                    ModpackCatalogCapture.captureEntities(),
                    ModpackCatalogCapture.captureDimensions(server, registries),
                    ModpackCatalogCapture.captureBlockCountsByNamespace(),
                    ModpackCatalogCapture.cachedModpackIdentityOrEmpty());
            cumulativeStepNanos += Math.max(0L, System.nanoTime() - sliceStartNs);
            lastCaptureWorkStats = captureCtx.snapshotStats();
            lastCaptureDurationNs = cumulativeStepNanos;
            phase = Phase.DONE;
            done = true;
            releaseTransientReferences();
            return new SliceResult(Phase.FINALIZE.name(), 1, 0, true, finalCapture);
        }

        private void releaseTransientReferences() {
            recipeManager = null;
            resourceManager = null;
            server = null;
            sortedHolders = List.of();
            provenances = null;
            cachedRecords = null;
            candidateImmutableEntries = null;
            provPacks = null;
            provCurrentNamespaces = null;
            provCurrentPackMeta = null;
            provCurrentCacheKey = null;
            provCurrentFilterSection = null;
            provCurrentCollectedRecipes = null;
            provPackMetaCache = null;
            provAccMap = null;
            provenanceMap = Map.of();
            pendingRecordStores = null;
            pendingImmutableStores = null;
            reusableHoverLines = null;
            capturedLanguage = null;
        }
    }

    public static RuntimeKnowledgeCapture captureOnServerThread(MinecraftServer server, long generation) {
        Objects.requireNonNull(server, "server");
        if (!server.isSameThread()) {
            throw new IllegalStateException(
                    "RuntimeRegistryAndRecipeCapture.captureOnServerThread must run on the server thread");
        }
        RuntimeKnowledgeCapture capture = startIncrementalCapture(server, generation).completeSynchronously();
        return ModpackCatalogCapture.withModpackIdentity(capture, ModpackCatalogCapture.detectModpackIdentityCached());
    }

    public static RuntimeKnowledgeCapture captureFrom(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager,
            long generation) {
        return startIncrementalCaptureFrom(recipeManager, registries, resourceManager, generation)
                .completeSynchronously();
    }

    private static SortedItemsCache getOrBuildSortedItemsCache() {
        int currentSize = BuiltInRegistries.ITEM.size();
        synchronized (ITEM_CACHE_LOCK) {
            if (sortedItemsCache != null && sortedItemsCache.registrySize() == currentSize) {
                return sortedItemsCache;
            }
        }
        List<ResourceLocation> sortedKeys = new ArrayList<>(BuiltInRegistries.ITEM.keySet());
        sortedKeys.sort(Comparator.comparing(ResourceLocation::toString));

        List<SortedItemEntry> entries = new ArrayList<>(sortedKeys.size());
        IdentityHashMap<Item, String> itemToId = new IdentityHashMap<>(Math.max(16, sortedKeys.size()));
        for (ResourceLocation key : sortedKeys) {
            if (key == null) {
                continue;
            }
            String itemId = key.toString().toLowerCase(Locale.ROOT);
            String namespace = key.getNamespace().toLowerCase(Locale.ROOT);
            String path = key.getPath().toLowerCase(Locale.ROOT);
            Item item = null;
            boolean lookupFailed = false;
            try {
                item = BuiltInRegistries.ITEM.get(key);
            } catch (Throwable ex) {
                lookupFailed = true;
            }
            entries.add(new SortedItemEntry(key, item, itemId, namespace, path, lookupFailed));
            if (item != null && !lookupFailed) {
                itemToId.put(item, itemId);
            }
        }
        SortedItemsCache built = new SortedItemsCache(currentSize, List.copyOf(entries), itemToId);
        synchronized (ITEM_CACHE_LOCK) {
            sortedItemsCache = built;
        }
        return built;
    }

    private static List<ItemIdentity> assembleRegisteredItemsAndLiveTags(
            SortedItemsCache sorted,
            IdentityHashMap<Item, BaseItemMeta> metaByItem,
            boolean cacheWasWarm,
            Map<String, TreeSet<String>> tagToItemIdsMutable,
            Map<String, String> displayNameById,
            List<String> unknownReasons,
            RecipeCaptureContext ctx) {
        List<SortedItemEntry> entries = sorted.entries();
        IdentityHashMap<Item, String> itemToId = sorted.itemToId();

        // 1. Freshly sweep live BuiltInRegistries.ITEM.getTags() on EVERY capture (never cached across reloads).
        boolean sawRegistryTags = false;
        try {
            BuiltInRegistries.ITEM.getTags().forEach((Pair<TagKey<Item>, HolderSet.Named<Item>> pair) -> {
                String normTag = ItemIdentity.normalizeTagId(pair.getFirst().location().toString());
                if (normTag.isEmpty()) {
                    return;
                }
                TreeSet<String> members = tagToItemIdsMutable.computeIfAbsent(normTag, ignored -> new TreeSet<>());
                for (Holder<Item> member : pair.getSecond()) {
                    String fastId = null;
                    try {
                        fastId = itemToId.get(member.value());
                    } catch (Throwable ignored) {
                        fastId = null;
                    }
                    if (fastId != null) {
                        members.add(fastId);
                    } else {
                        member.unwrapKey().ifPresent(rk -> members.add(rk.location().toString().toLowerCase(Locale.ROOT)));
                    }
                }
            });
            sawRegistryTags = !tagToItemIdsMutable.isEmpty();
        } catch (Throwable ignored) {
            sawRegistryTags = false;
        }

        // Build per-item sorted tag lists directly from the already-sorted TreeMap tagToItemIdsMutable.
        Map<String, List<String>> itemTagsByItemId = sawRegistryTags
                ? new HashMap<>(Math.max(16, entries.size() * 2))
                : null;
        if (sawRegistryTags) {
            for (Map.Entry<String, TreeSet<String>> tagEntry : tagToItemIdsMutable.entrySet()) {
                String normTag = tagEntry.getKey();
                for (String memberId : tagEntry.getValue()) {
                    itemTagsByItemId.computeIfAbsent(memberId, ignored -> new ArrayList<>(4)).add(normTag);
                }
            }
        }

        List<ItemIdentity> items = new ArrayList<>(entries.size());
        for (SortedItemEntry entry : entries) {
            String itemId = entry.itemId();
            if (entry.lookupFailed() || entry.item() == null) {
                unknownReasons.add("item_lookup_error:" + itemId);
                items.add(new ItemIdentity(itemId, entry.namespace(), entry.path(), itemId, "", List.of(), true));
                displayNameById.put(itemId, itemId);
                continue;
            }

            List<String> itemTagsList;
            if (sawRegistryTags) {
                List<String> rawTags = itemTagsByItemId.get(itemId);
                itemTagsList = (rawTags == null || rawTags.isEmpty()) ? List.of() : List.copyOf(rawTags);
            } else {
                Set<String> itemTags = new TreeSet<>();
                try {
                    Optional<Holder.Reference<Item>> holderOpt = BuiltInRegistries.ITEM.getHolder(entry.key());
                    if (holderOpt.isPresent()) {
                        holderOpt.get().tags().forEach(tagKey -> {
                            String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                            if (!norm.isEmpty()) {
                                itemTags.add(norm);
                                tagToItemIdsMutable.computeIfAbsent(norm, ignored -> new TreeSet<>()).add(itemId);
                            }
                        });
                    }
                } catch (Throwable ignored) {
                    // Keep item entry even if a registry holder tag lookup fails in partial test setups.
                }
                itemTagsList = itemTags.isEmpty() ? List.of() : List.copyOf(itemTags);
            }

            BaseItemMeta meta = metaByItem.get(entry.item());
            String displayName;
            String description;
            if (meta != null) {
                displayName = meta.displayName();
                description = meta.description();
                if (cacheWasWarm && ctx != null) {
                    ctx.recordItemMetaCacheHit();
                }
            } else {
                displayName = itemId;
                description = "";
            }
            displayNameById.put(itemId, displayName);
            items.add(new ItemIdentity(
                    itemId,
                    entry.namespace(),
                    entry.path(),
                    displayName,
                    description,
                    itemTagsList,
                    true));
        }

        return items;
    }

    private static String extractSafeDisplayName(Item item, ItemStack stack, String fallbackItemId) {
        String raw = "";
        try {
            if (stack != null && !stack.isEmpty()) {
                raw = stack.getHoverName().getString();
            } else if (item != null) {
                raw = item.getDescription().getString();
            }
        } catch (Throwable ignored) {
            raw = "";
        }
        String sanitized = SnapshotCapture.sanitizeUntrustedInline(raw, 200);
        if (sanitized.isBlank() && item != null) {
            try {
                sanitized = SnapshotCapture.sanitizeUntrustedInline(item.getDescription().getString(), 200);
            } catch (Throwable ignored) {
                sanitized = "";
            }
        }
        return sanitized.isBlank() ? fallbackItemId : sanitized;
    }

    private static String extractSafeItemDescription(
            Item item,
            ItemStack stack,
            String itemNamespace,
            String displayName,
            Item.TooltipContext tooltipContext,
            boolean dedicatedServer,
            List<Component> reusableHoverLines) {
        if (item == null || stack == null || stack.isEmpty()) {
            return "";
        }
        List<String> fragments = null;
        Set<String> seen = null;

        // 1. Common-safe Item.appendHoverText (never invokes client-only ItemTooltipEvent or net.minecraft.client.*).
        // On Dist.DEDICATED_SERVER, third-party mod items (e.g., Create/Apotheosis) may reference
        // client-only LocalPlayer inside appendHoverText, triggering RuntimeDistCleaner ERROR logs;
        // preserve appendHoverText for vanilla ("minecraft") items and always extract DataComponents below.
        if (shouldInvokeAppendHoverText(itemNamespace, dedicatedServer)) {
            try {
                reusableHoverLines.clear();
                item.appendHoverText(stack, tooltipContext, reusableHoverLines, TooltipFlag.NORMAL);
                for (int i = 0; i < reusableHoverLines.size(); i++) {
                    if (fragments != null && fragments.size() >= MAX_TOOLTIP_LINES) {
                        break;
                    }
                    Component line = reusableHoverLines.get(i);
                    if (line == null) {
                        continue;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 120);
                    if (!clean.isEmpty() && !clean.equals(displayName)) {
                        if (seen == null) {
                            seen = new LinkedHashSet<>(4);
                            fragments = new ArrayList<>(4);
                        }
                        if (seen.add(clean)) {
                            fragments.add(clean);
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Defensive: third-party mods might assume client classes in appendHoverText on dedicated server.
            }
        }

        // 2. Default ItemLore component if present.
        try {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null && !lore.lines().isEmpty()) {
                for (Component line : lore.lines()) {
                    if (fragments != null && fragments.size() >= MAX_TOOLTIP_LINES) {
                        break;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 120);
                    if (!clean.isEmpty() && !clean.equals(displayName)) {
                        if (seen == null) {
                            seen = new LinkedHashSet<>(4);
                            fragments = new ArrayList<>(4);
                        }
                        if (seen.add(clean)) {
                            fragments.add(clean);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Keep safe on non-standard components.
        }

        // 3. Common-safe food / durability hints if no explicit tooltip lines exist.
        if (fragments == null || fragments.isEmpty()) {
            try {
                FoodProperties food = stack.getFoodProperties(null);
                if (food == null) {
                    food = stack.get(DataComponents.FOOD);
                }
                if (food != null) {
                    if (fragments == null) {
                        fragments = new ArrayList<>(2);
                    }
                    fragments.add(String.format(
                            Locale.ROOT,
                            "food: nutrition=%d, saturation=%.1f",
                            food.nutrition(),
                            food.saturation()));
                }
            } catch (Throwable ignored) {
                // Ignore custom food hooks.
            }
            try {
                if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
                    if (fragments == null) {
                        fragments = new ArrayList<>(2);
                    }
                    fragments.add("durability=" + stack.getMaxDamage());
                }
            } catch (Throwable ignored) {
                // Ignore custom damageable checks.
            }
        }

        if (fragments == null || fragments.isEmpty()) {
            return "";
        }
        return SnapshotCapture.truncate(String.join("; ", fragments), MAX_DESCRIPTION_CHARS);
    }

    static boolean shouldInvokeAppendHoverText(String itemNamespace, boolean dedicatedServer) {
        return !dedicatedServer || "minecraft".equals(itemNamespace);
    }

    private static boolean isDedicatedServerDist() {
        try {
            return FMLEnvironment.dist != null && FMLEnvironment.dist.isDedicatedServer();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Map<ResourceLocation, RecipePackProvenance> inspectRecipeProvenance(ResourceManager resourceManager) {
        return inspectRecipeProvenance(resourceManager, RecipeCaptureContext.current());
    }

    static Map<ResourceLocation, RecipePackProvenance> inspectRecipeProvenanceFallbackForTesting(
            ResourceManager resourceManager) {
        return inspectRecipeProvenanceFallback(resourceManager, RecipeCaptureContext.current());
    }

    private static Map<ResourceLocation, RecipePackProvenance> inspectRecipeProvenance(
            ResourceManager resourceManager, RecipeCaptureContext ctx) {
        if (resourceManager == null) {
            return Map.of();
        }
        if (!(resourceManager instanceof MultiPackResourceManager)) {
            return inspectRecipeProvenanceFallback(resourceManager, ctx);
        }
        try {
            List<PackResources> packs = resourceManager.listPacks().toList();
            if (packs.isEmpty()) {
                return Map.of();
            }
            IdentityHashMap<PackResources, CachedPackMeta> packCache =
                    new IdentityHashMap<>(Math.max(16, packs.size() * 2));
            Map<ResourceLocation, Object> accMap = new HashMap<>(8192);
            for (PackResources pack : packs) {
                CachedPackMeta meta = resolvePackMetaFromPack(pack, packCache, ctx);
                ImmutablePackListingKey cacheKey = immutablePackListingKey(pack, meta);
                CachedImmutablePackRecipes cached = null;
                if (cacheKey != null) {
                    synchronized (IMMUTABLE_PACK_PROVENANCE_CACHE) {
                        cached = IMMUTABLE_PACK_PROVENANCE_CACHE.get(cacheKey);
                    }
                }
                if (cached != null) {
                    applyPackFilterToAccumulator(cached.filterSection(), accMap);
                    List<ResourceLocation> cachedIds = cached.recipeIds();
                    for (int i = 0; i < cachedIds.size(); i++) {
                        recordProvenanceHit(accMap, cachedIds.get(i), meta);
                    }
                    continue;
                }
                ResourceFilterSection filterSection = readPackFilterSection(pack);
                applyPackFilterToAccumulator(filterSection, accMap);
                List<ResourceLocation> collected = cacheKey != null ? new ArrayList<>(64) : null;
                Set<String> nsSet = pack.getNamespaces(PackType.SERVER_DATA);
                if (nsSet != null && !nsSet.isEmpty()) {
                    for (String ns : nsSet) {
                        pack.listResources(PackType.SERVER_DATA, ns, "recipe", (fileLoc, ioSupplier) -> {
                            if (fileLoc == null) {
                                return;
                            }
                            String path = fileLoc.getPath();
                            if (path.endsWith(".json") && path.startsWith("recipe/") && path.length() >= 12) {
                                ResourceLocation recipeId = RECIPE_FILE_CONVERTER.fileToId(fileLoc);
                                recordProvenanceHit(accMap, recipeId, meta);
                                if (collected != null) {
                                    collected.add(recipeId);
                                }
                            }
                        });
                    }
                }
                if (cacheKey != null) {
                    CachedImmutablePackRecipes built = new CachedImmutablePackRecipes(
                            filterSection,
                            collected == null || collected.isEmpty() ? List.of() : List.copyOf(collected));
                    synchronized (IMMUTABLE_PACK_PROVENANCE_CACHE) {
                        IMMUTABLE_PACK_PROVENANCE_CACHE.put(cacheKey, built);
                    }
                }
            }
            return finalizeProvenanceAccumulator(accMap);
        } catch (Throwable ignored) {
            return inspectRecipeProvenanceFallback(resourceManager, ctx);
        }
    }

    private static Map<ResourceLocation, RecipePackProvenance> inspectRecipeProvenanceFallback(
            ResourceManager resourceManager, RecipeCaptureContext ctx) {
        if (resourceManager == null) {
            return Map.of();
        }
        try {
            FileToIdConverter converter = RECIPE_FILE_CONVERTER;
            Map<ResourceLocation, List<Resource>> stacks = converter.listMatchingResourceStacks(resourceManager);
            if (stacks.isEmpty()) {
                return Map.of();
            }
            Map<ResourceLocation, RecipePackProvenance> out =
                    new HashMap<>(Math.max(16, (int) (stacks.size() / 0.75f) + 1));
            IdentityHashMap<PackResources, CachedPackMeta> packCache = new IdentityHashMap<>(32);
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                List<Resource> stack = entry.getValue();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                ResourceLocation recipeId = converter.fileToId(entry.getKey());
                out.put(recipeId, classifyResourceStackCached(recipeId, stack, true, packCache, ctx));
            }
            return out;
        } catch (Throwable ignored) {
            // Fall back cleanly if ResourceManager is minimal or throws.
            return Map.of();
        }
    }

    private static ResourceFilterSection readPackFilterSection(PackResources pack) {
        if (pack == null) {
            return null;
        }
        try {
            return pack.getMetadataSection(ResourceFilterSection.TYPE);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void applyPackFilterToAccumulator(
            ResourceFilterSection filterSection, Map<ResourceLocation, Object> accMap) {
        if (filterSection == null || accMap == null || accMap.isEmpty()) {
            return;
        }
        Iterator<ResourceLocation> it = accMap.keySet().iterator();
        while (it.hasNext()) {
            ResourceLocation recipeId = it.next();
            if (filterSection.isNamespaceFiltered(recipeId.getNamespace())) {
                String filePath = "recipe/" + recipeId.getPath() + ".json";
                if (filterSection.isPathFiltered(filePath)) {
                    it.remove();
                }
            }
        }
    }

    private static void recordProvenanceHit(
            Map<ResourceLocation, Object> accMap, ResourceLocation recipeId, CachedPackMeta meta) {
        Object prev = accMap.putIfAbsent(recipeId, meta);
        if (prev != null) {
            if (prev instanceof MultiPackProvenanceAcc multi) {
                multi.add(meta);
            } else {
                accMap.put(recipeId, new MultiPackProvenanceAcc((CachedPackMeta) prev, meta));
            }
        }
    }

    private static Map<ResourceLocation, RecipePackProvenance> finalizeProvenanceAccumulator(
            Map<ResourceLocation, Object> accMap) {
        if (accMap == null || accMap.isEmpty()) {
            return Map.of();
        }
        Map<ResourceLocation, RecipePackProvenance> out =
                new HashMap<>(Math.max(16, (int) (accMap.size() / 0.75f) + 1));
        for (Map.Entry<ResourceLocation, Object> entry : accMap.entrySet()) {
            ResourceLocation recipeId = entry.getKey();
            boolean inMinecraftNamespace = "minecraft".equals(recipeId.getNamespace());
            Object val = entry.getValue();
            if (val instanceof CachedPackMeta winningMeta) {
                boolean winningIsVanilla = winningMeta.isVanilla();
                boolean winningIsDatapack = winningMeta.isExternalDatapack();
                boolean datapackModifiedOrAdded =
                        winningIsDatapack || (inMinecraftNamespace && !winningIsVanilla);
                out.put(
                        recipeId,
                        datapackModifiedOrAdded ? winningMeta.modifiedProv() : winningMeta.normalProv());
            } else {
                MultiPackProvenanceAcc acc = (MultiPackProvenanceAcc) val;
                CachedPackMeta winningMeta = acc.winningMeta;
                boolean winningIsVanilla = winningMeta.isVanilla();
                boolean winningIsDatapack = winningMeta.isExternalDatapack();
                boolean datapackModifiedOrAdded = winningIsDatapack || !winningIsVanilla;
                boolean overridesVanilla = (acc.hasVanillaBase && !winningIsVanilla)
                        || (inMinecraftNamespace && !winningIsVanilla);
                String src = datapackModifiedOrAdded
                        ? winningMeta.modifiedProv().source()
                        : winningMeta.normalProv().source();
                out.put(
                        recipeId,
                        new RecipePackProvenance(
                                datapackModifiedOrAdded,
                                overridesVanilla,
                                src,
                                acc.count,
                                acc.allImmutable));
            }
        }
        return out;
    }

    private static ImmutablePackListingKey immutablePackListingKey(PackResources pack, CachedPackMeta meta) {
        if (pack == null || meta == null || !meta.isImmutableBuiltinOrMod() || meta.isExternalDatapack()) {
            return null;
        }
        Optional<KnownPack> kpOpt;
        try {
            kpOpt = pack.knownPackInfo();
        } catch (Throwable ignored) {
            return null;
        }
        if (kpOpt == null || kpOpt.isEmpty()) {
            return null;
        }
        KnownPack kp = kpOpt.get();
        String packId;
        try {
            packId = pack.packId();
        } catch (Throwable ignored) {
            return null;
        }
        if (packId == null) {
            return null;
        }
        if (meta.isVanilla()) {
            if (!kp.isVanilla()) {
                return null;
            }
            return new ImmutablePackListingKey(packId, kp, pack.getClass());
        }
        if (!packId.startsWith("mod/")) {
            return null;
        }
        if (!"neoforge".equals(kp.namespace())) {
            return null;
        }
        if (!(pack instanceof PathPackResources || pack instanceof CompositePackResources)) {
            return null;
        }
        return new ImmutablePackListingKey(packId, kp, pack.getClass());
    }

    private static boolean isVanillaBuiltinPack(PackResources pack) {
        if (pack == null) {
            return false;
        }
        try {
            PackLocationInfo info = pack.location();
            if (info != null && "vanilla".equals(info.id())) {
                return true;
            }
            Optional<KnownPack> kp = pack.knownPackInfo();
            if (kp != null && kp.isPresent() && kp.get().isVanilla()) {
                return true;
            }
            return "vanilla".equals(pack.packId());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isExternalDatapackPack(PackResources pack) {
        if (pack == null) {
            return false;
        }
        try {
            PackLocationInfo info = pack.location();
            if (info != null) {
                PackSource src = info.source();
                if (src == PackSource.WORLD || src == PackSource.SERVER) {
                    return true;
                }
                String id = info.id();
                if (id != null && (id.startsWith("file/") || id.startsWith("server/"))) {
                    return true;
                }
            }
            String packId = pack.packId();
            return packId != null && (packId.startsWith("file/") || packId.startsWith("server/"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static CachedPackMeta resolvePackMetaFromPack(
            PackResources pack, IdentityHashMap<PackResources, CachedPackMeta> packCache, RecipeCaptureContext ctx) {
        if (pack == null) {
            return CachedPackMeta.FALLBACK;
        }
        CachedPackMeta cached = packCache.get(pack);
        if (cached != null) {
            return cached;
        }
        boolean isVanilla = isVanillaBuiltinPack(pack);
        boolean isExternalDatapack = isExternalDatapackPack(pack);
        boolean isImmutableBuiltinOrMod = isVanilla;
        String sourceNormal;
        String sourceModified;
        if (isVanilla) {
            sourceNormal = "vanilla";
            sourceModified = "vanilla";
        } else {
            String packId;
            try {
                packId = pack.packId();
            } catch (Throwable ignored) {
                packId = null;
            }
            if (isExternalDatapack) {
                String clean = SnapshotCapture.sanitizeUntrustedInline(packId, 80);
                if (ctx != null) {
                    ctx.recordProvenanceUniquePackSanitized();
                }
                sourceNormal = "datapack:" + clean;
                sourceModified = sourceNormal;
            } else if (packId != null && packId.startsWith("mod/")) {
                isImmutableBuiltinOrMod = true;
                String clean = SnapshotCapture.sanitizeUntrustedInline(packId, 80);
                if (ctx != null) {
                    ctx.recordProvenanceUniquePackSanitized();
                }
                sourceNormal = "mod:" + clean;
                sourceModified = "mod_override:" + clean;
            } else if (packId != null && !packId.isBlank()) {
                String clean = SnapshotCapture.sanitizeUntrustedInline(packId, 80);
                if (ctx != null) {
                    ctx.recordProvenanceUniquePackSanitized();
                }
                sourceNormal = "pack:" + clean;
                sourceModified = sourceNormal;
            } else {
                sourceNormal = "minecraft_recipe_manager";
                sourceModified = "minecraft_recipe_manager";
            }
        }
        CachedPackMeta built = new CachedPackMeta(
                isVanilla,
                isExternalDatapack,
                isImmutableBuiltinOrMod,
                new RecipePackProvenance(false, false, sourceNormal, 1, isImmutableBuiltinOrMod),
                new RecipePackProvenance(true, false, sourceModified, 1, isImmutableBuiltinOrMod),
                new RecipePackProvenance(true, true, sourceModified, 1, isImmutableBuiltinOrMod));
        packCache.put(pack, built);
        return built;
    }

    private static CachedPackMeta resolvePackMeta(
            Resource resource, IdentityHashMap<PackResources, CachedPackMeta> packCache, RecipeCaptureContext ctx) {
        if (resource == null) {
            return CachedPackMeta.FALLBACK;
        }
        PackResources pack;
        try {
            pack = resource.source();
        } catch (Throwable ignored) {
            pack = null;
        }
        return resolvePackMetaFromPack(pack, packCache, ctx);
    }

    private static RecipePackProvenance classifyResourceStackCached(
            ResourceLocation recipeId,
            List<Resource> stack,
            boolean ascendingPriority,
            IdentityHashMap<PackResources, CachedPackMeta> packCache,
            RecipeCaptureContext ctx) {
        if (stack == null || stack.isEmpty()) {
            return RecipePackProvenance.RUNTIME_FALLBACK;
        }
        int size = stack.size();
        Resource winning = ascendingPriority ? stack.get(size - 1) : stack.get(0);
        CachedPackMeta winningMeta = resolvePackMeta(winning, packCache, ctx);
        boolean winningIsVanilla = winningMeta.isVanilla();
        boolean winningIsDatapack = winningMeta.isExternalDatapack();
        boolean overridden = size > 1;
        boolean hasVanillaBase = winningIsVanilla;
        boolean allImmutable = winningMeta.isImmutableBuiltinOrMod();
        if (overridden) {
            for (int i = 0; i < size; i++) {
                CachedPackMeta m = resolvePackMeta(stack.get(i), packCache, ctx);
                if (m.isVanilla()) {
                    hasVanillaBase = true;
                }
                if (!m.isImmutableBuiltinOrMod()) {
                    allImmutable = false;
                }
            }
        }
        boolean inMinecraftNamespace = recipeId != null && "minecraft".equals(recipeId.getNamespace());

        boolean datapackModifiedOrAdded = winningIsDatapack
                || (overridden && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla);
        boolean overridesVanilla = (hasVanillaBase && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla && overridden);

        if (size == 1) {
            if (!datapackModifiedOrAdded && !overridesVanilla) {
                return winningMeta.normalProv();
            }
            if (datapackModifiedOrAdded && !overridesVanilla) {
                return winningMeta.modifiedProv();
            }
            if (datapackModifiedOrAdded && overridesVanilla) {
                return winningMeta.overrideVanillaProv();
            }
            return new RecipePackProvenance(false, true, winningMeta.normalProv().source(), 1, allImmutable);
        }
        String src = datapackModifiedOrAdded ? winningMeta.modifiedProv().source() : winningMeta.normalProv().source();
        return new RecipePackProvenance(datapackModifiedOrAdded, overridesVanilla, src, size, allImmutable);
    }

    /**
     * Classifies a resource stack for a recipe JSON.
     *
     * @param ascendingPriority true for {@link ResourceManager#listResourceStacks} (index 0 = lowest/base,
     *     last = winning override); false for {@link ResourceManager#getResourceStack} (index 0 = winning).
     */
    static RecipePackProvenance classifyResourceStack(
            ResourceLocation recipeId, List<Resource> stack, boolean ascendingPriority) {
        if (stack == null || stack.isEmpty()) {
            return RecipePackProvenance.RUNTIME_FALLBACK;
        }
        Resource winning = ascendingPriority ? stack.get(stack.size() - 1) : stack.get(0);
        boolean hasVanillaBase = false;
        for (Resource res : stack) {
            if (isVanillaBuiltinResource(res)) {
                hasVanillaBase = true;
                break;
            }
        }
        boolean winningIsVanilla = isVanillaBuiltinResource(winning);
        boolean winningIsDatapack = isExternalDatapackResource(winning);
        boolean overridden = stack.size() > 1;
        boolean inMinecraftNamespace = recipeId != null && "minecraft".equals(recipeId.getNamespace());

        boolean datapackModifiedOrAdded = winningIsDatapack
                || (overridden && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla);
        boolean overridesVanilla = (hasVanillaBase && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla && overridden);

        String source = describePackSource(winning, datapackModifiedOrAdded);
        return new RecipePackProvenance(datapackModifiedOrAdded, overridesVanilla, source, stack.size());
    }

    private static boolean isVanillaBuiltinResource(Resource resource) {
        if (resource == null) {
            return false;
        }
        try {
            PackResources pack = resource.source();
            if (pack == null) {
                return false;
            }
            PackLocationInfo info = pack.location();
            if (info != null && "vanilla".equals(info.id())) {
                return true;
            }
            Optional<KnownPack> kp = resource.knownPackInfo();
            if (kp.isPresent() && kp.get().isVanilla()) {
                return true;
            }
            String packId = resource.sourcePackId();
            return "vanilla".equals(packId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isExternalDatapackResource(Resource resource) {
        if (resource == null) {
            return false;
        }
        try {
            PackResources pack = resource.source();
            if (pack == null) {
                return false;
            }
            PackLocationInfo info = pack.location();
            if (info != null) {
                PackSource src = info.source();
                if (src == PackSource.WORLD || src == PackSource.SERVER) {
                    return true;
                }
                String id = info.id();
                if (id != null && (id.startsWith("file/") || id.startsWith("server/"))) {
                    return true;
                }
            }
            String packId = resource.sourcePackId();
            return packId != null && (packId.startsWith("file/") || packId.startsWith("server/"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String describePackSource(Resource winning, boolean datapackModifiedOrAdded) {
        if (winning == null) {
            return "minecraft_recipe_manager";
        }
        try {
            String packId = winning.sourcePackId();
            if (isVanillaBuiltinResource(winning)) {
                return "vanilla";
            }
            if (isExternalDatapackResource(winning)) {
                return "datapack:" + SnapshotCapture.sanitizeUntrustedInline(packId, 80);
            }
            if (packId != null && packId.startsWith("mod/")) {
                return (datapackModifiedOrAdded ? "mod_override:" : "mod:")
                        + SnapshotCapture.sanitizeUntrustedInline(packId, 80);
            }
            if (packId != null && !packId.isBlank()) {
                return "pack:" + SnapshotCapture.sanitizeUntrustedInline(packId, 80);
            }
        } catch (Throwable ignored) {
            // Fall through safely.
        }
        return "minecraft_recipe_manager";
    }

    private static long computeTagMemberHash(TreeSet<String> members) {
        if (members == null || members.isEmpty()) {
            return 0L;
        }
        long h = 1469598103934665603L;
        h = (h ^ members.size()) * 1099511628211L;
        for (String member : members) {
            h = (h ^ member.hashCode()) * 1099511628211L;
        }
        return h == 0L ? 1L : h;
    }

    private static long computeDisplayNamesFingerprint(Map<String, String> displayNameById) {
        long h = 1469598103934665603L;
        h = (h ^ displayNameById.size()) * 1099511628211L;
        for (Map.Entry<String, String> e : displayNameById.entrySet()) {
            h = (h ^ e.getKey().hashCode()) * 1099511628211L;
            h = (h ^ Objects.hashCode(e.getValue())) * 1099511628211L;
        }
        return h;
    }

    private static boolean isImmutablePackEligible(RecipePackProvenance prov) {
        if (prov == null || prov.packCount() <= 0 || !prov.allPacksImmutableBuiltinOrMod()) {
            return false;
        }
        String src = prov.source();
        if (src == null) {
            return false;
        }
        if (!prov.datapackModifiedOrAdded() && !prov.overridesVanilla() && prov.packCount() == 1) {
            return "vanilla".equals(src) || src.startsWith("mod:");
        }
        // Immutable mod-over-vanilla stack (e.g. [vanilla, mod/neoforge]) with zero external datapacks:
        // permitted ONLY when shallow-verified live on reload (enforced in buildPendingImmutablePackStore).
        return src.startsWith("mod_override:");
    }

    private static boolean isSmithingRecipe(Recipe<?> recipe) {
        return recipe instanceof SmithingTransformRecipe || recipe instanceof SmithingTrimRecipe;
    }

    private static boolean isModOverrideOnlyEligible(RecipePackProvenance prov) {
        return prov != null && prov.source() != null && prov.source().startsWith("mod_override:");
    }

    private static boolean isFastVanillaRecipeCandidate(
            Recipe<?> recipe, String typeNamespace, String serializerId) {
        if (!"minecraft".equals(typeNamespace)) {
            return false;
        }
        boolean isSpecial;
        try {
            isSpecial = recipe.isSpecial();
        } catch (Throwable ignored) {
            return false;
        }
        return !isSpecial
                && !(recipe instanceof SmithingTransformRecipe)
                && !(recipe instanceof SmithingTrimRecipe)
                && (recipe instanceof CraftingRecipe
                        || recipe instanceof AbstractCookingRecipe
                        || recipe instanceof StonecutterRecipe
                        || recipe instanceof SingleItemRecipe)
                && (serializerId.isEmpty() || serializerId.startsWith("minecraft:"));
    }

    private static ShallowVanillaSignature computeShallowVanillaSignature(
            Recipe<?> recipe, HolderLookup.Provider registries) {
        try {
            ItemStack res = recipe.getResultItem(registries);
            Item resItem = null;
            int resCount = 0;
            if (res != null && !res.isEmpty()) {
                if (!res.isComponentsPatchEmpty()) {
                    return null;
                }
                resItem = res.getItem();
                resCount = res.getCount();
            }
            List<Ingredient> ings = recipe.getIngredients();
            if (ings == null) {
                return null;
            }
            long shapeHash = 1469598103934665603L;
            int size = ings.size();
            boolean hasNonEmptyIngredient = false;
            shapeHash = (shapeHash ^ size) * 1099511628211L;
            for (int i = 0; i < size; i++) {
                Ingredient ing = ings.get(i);
                if (ing != null && !ing.isEmpty()) {
                    hasNonEmptyIngredient = true;
                }
                long nextHash = hashIngredientShape(ing, shapeHash, 0);
                if (nextHash == Long.MIN_VALUE) {
                    return null;
                }
                shapeHash = nextHash;
            }
            int cookingTime = (recipe instanceof AbstractCookingRecipe cooking)
                    ? cooking.getCookingTime()
                    : -1;
            return new ShallowVanillaSignature(
                    size, shapeHash, resItem, resCount, cookingTime, hasNonEmptyIngredient);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean matchesShallowVanillaSignature(
            Recipe<?> recipe, HolderLookup.Provider registries, ShallowVanillaSignature expected) {
        if (expected == null) {
            return false;
        }
        try {
            int cookingTime = (recipe instanceof AbstractCookingRecipe cooking)
                    ? cooking.getCookingTime()
                    : -1;
            if (cookingTime != expected.cookingTime()) {
                return false;
            }
            ItemStack res = recipe.getResultItem(registries);
            Item resItem = null;
            int resCount = 0;
            if (res != null && !res.isEmpty()) {
                if (!res.isComponentsPatchEmpty()) {
                    return false;
                }
                resItem = res.getItem();
                resCount = res.getCount();
            }
            if (!Objects.equals(resItem, expected.resultItem()) || resCount != expected.resultCount()) {
                return false;
            }
            List<Ingredient> ings = recipe.getIngredients();
            if (ings == null || ings.size() != expected.ingredientCount()) {
                return false;
            }
            long shapeHash = 1469598103934665603L;
            int size = ings.size();
            boolean hasNonEmptyIngredient = false;
            shapeHash = (shapeHash ^ size) * 1099511628211L;
            for (int i = 0; i < size; i++) {
                Ingredient ing = ings.get(i);
                if (ing != null && !ing.isEmpty()) {
                    hasNonEmptyIngredient = true;
                }
                long nextHash = hashIngredientShape(ing, shapeHash, 0);
                if (nextHash == Long.MIN_VALUE) {
                    return false;
                }
                shapeHash = nextHash;
            }
            return shapeHash == expected.ingredientShapeHash()
                    && hasNonEmptyIngredient == expected.hasNonEmptyIngredient();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static long hashIngredientShape(Ingredient ing, long h, int depth) {
        if (depth > 4) {
            return Long.MIN_VALUE;
        }
        if (ing == null || ing.isEmpty()) {
            long next = (h ^ 0x9E3779B9L) * 1099511628211L;
            return next == Long.MIN_VALUE ? 1L : next;
        }
        if (ing.isCustom()) {
            ICustomIngredient custom = ing.getCustomIngredient();
            if (custom instanceof CompoundIngredient compound) {
                List<Ingredient> children = compound.children();
                if (children == null) {
                    return Long.MIN_VALUE;
                }
                long next = (h ^ 0x243F6A8885A308D3L ^ children.size()) * 1099511628211L;
                for (int i = 0; i < children.size(); i++) {
                    next = hashIngredientShape(children.get(i), next, depth + 1);
                    if (next == Long.MIN_VALUE) {
                        return Long.MIN_VALUE;
                    }
                }
                return next == Long.MIN_VALUE ? 1L : next;
            }
            return Long.MIN_VALUE;
        }
        Ingredient.Value[] values = ing.getValues();
        if (values == null) {
            return Long.MIN_VALUE;
        }
        long next = (h ^ values.length) * 1099511628211L;
        for (Ingredient.Value v : values) {
            if (v instanceof Ingredient.ItemValue iv) {
                ItemStack st = iv.item();
                if (st == null || !st.isComponentsPatchEmpty()) {
                    return Long.MIN_VALUE;
                }
                next = (next ^ System.identityHashCode(st.getItem())) * 1099511628211L;
            } else if (v instanceof Ingredient.TagValue tv) {
                next = (next ^ (0x517CC1B727220A95L ^ tv.tag().location().hashCode())) * 1099511628211L;
            } else {
                return Long.MIN_VALUE;
            }
        }
        return next == Long.MIN_VALUE ? 1L : next;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static long resolveNonItemTagHash(
            String typedTagKey, HolderLookup.Provider registries, Map<String, Long> cache) {
        Long cached = cache.get(typedTagKey);
        if (cached != null) {
            return cached;
        }
        long hash = 0L;
        int colon = typedTagKey.indexOf(':');
        if (colon > 0 && colon + 1 < typedTagKey.length()) {
            String kind = typedTagKey.substring(0, colon);
            String normTag = typedTagKey.substring(colon + 1);
            ResourceLocation loc = ResourceLocation.tryParse(normTag);
            if (loc != null) {
                long h = 1469598103934665603L;
                int count = 0;
                try {
                    if ("fluid".equals(kind)) {
                        TagKey<Fluid> tk = TagKey.create(Registries.FLUID, loc);
                        for (Holder<Fluid> holder : BuiltInRegistries.FLUID.getTagOrEmpty(tk)) {
                            ResourceLocation rk = BuiltInRegistries.FLUID.getKey(holder.value());
                            if (rk != null) {
                                h = (h ^ rk.toString().hashCode()) * 1099511628211L;
                                count++;
                            }
                        }
                    } else if ("block".equals(kind)) {
                        TagKey<Block> tk = TagKey.create(Registries.BLOCK, loc);
                        for (Holder<Block> holder : BuiltInRegistries.BLOCK.getTagOrEmpty(tk)) {
                            ResourceLocation rk = BuiltInRegistries.BLOCK.getKey(holder.value());
                            if (rk != null) {
                                h = (h ^ rk.toString().hashCode()) * 1099511628211L;
                                count++;
                            }
                        }
                    } else if ("chemical".equals(kind) && registries != null) {
                        ResourceKey regKey = ResourceKey.createRegistryKey(MEKANISM_CHEMICAL_REGISTRY_ID);
                        Optional<? extends HolderLookup.RegistryLookup<Object>> lookupOpt = registries.lookup(regKey);
                        if (lookupOpt.isPresent()) {
                            TagKey tk = TagKey.create(regKey, loc);
                            Optional<HolderSet.Named<Object>> namedOpt = lookupOpt.get().get(tk);
                            if (namedOpt.isPresent()) {
                                for (Holder<Object> holder : namedOpt.get()) {
                                    Optional<ResourceKey<Object>> rkOpt = holder.unwrapKey();
                                    if (rkOpt.isPresent()) {
                                        h = (h ^ rkOpt.get().location().toString().hashCode()) * 1099511628211L;
                                        count++;
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                    count = 0;
                }
                if (count > 0) {
                    h = (h ^ count) * 1099511628211L;
                    hash = h == 0L ? 1L : h;
                }
            }
        }
        cache.put(typedTagKey, hash);
        return hash;
    }

    private static RecipeRecord validateImmutablePackCandidate(
            ImmutablePackCacheEntry entry,
            Recipe<?> recipe,
            RecipePackProvenance prov,
            HolderLookup.Provider registries,
            long displayNamesFingerprint,
            Map<String, Long> tagMemberHashes,
            Map<String, Long> nonItemTagHashCache,
            boolean runtimeRecipeMutatorDetected,
            RecipeCaptureContext ctx) {
        if (isSmithingRecipe(recipe)) {
            return null;
        }
        if (runtimeRecipeMutatorDetected
                && (entry.shallowVanillaSig() == null || !entry.shallowSigComplete())) {
            return null;
        }
        if (entry.recipeClass() != recipe.getClass()) {
            return null;
        }
        if (!entry.provenance().equals(prov)) {
            return null;
        }
        String recipeType = resolveRecipeTypeId(recipe, ctx);
        if (!entry.recipeType().equals(recipeType)) {
            return null;
        }
        String serializerId = resolveSerializerId(recipe, ctx);
        if (!entry.serializerId().equals(serializerId)) {
            return null;
        }
        boolean nullRegistries = registries == null;
        if (entry.nullRegistries() != nullRegistries) {
            return null;
        }
        if (!nullRegistries && entry.registriesRef().get() != registries) {
            return null;
        }
        if (entry.displayNamesFingerprint() != displayNamesFingerprint) {
            return null;
        }
        if (entry.usedCreateConfig()
                && entry.createConfigFingerprint() != ModRecipeInterpreters.currentCreateConfigFingerprint(ctx)) {
            return null;
        }
        if (entry.usedMekanismConfig()
                && entry.mekanismConfigFingerprint() != ModRecipeInterpreters.currentMekanismConfigFingerprint(ctx)) {
            return null;
        }
        ConsultedTagHash[] consulted = entry.consultedItemTags();
        if (consulted != null) {
            for (ConsultedTagHash ct : consulted) {
                long actualHash = tagMemberHashes.getOrDefault(ct.tagId(), 0L);
                if (actualHash != ct.memberHash()) {
                    return null;
                }
            }
        }
        ConsultedTagHash[] consultedNonItem = entry.consultedNonItemTags();
        if (consultedNonItem != null) {
            for (ConsultedTagHash ct : consultedNonItem) {
                long actualHash = resolveNonItemTagHash(ct.tagId(), registries, nonItemTagHashCache);
                if (actualHash != ct.memberHash()) {
                    return null;
                }
            }
        }
        if (entry.shallowVanillaSig() != null) {
            if (!matchesShallowVanillaSignature(recipe, registries, entry.shallowVanillaSig())) {
                return null;
            }
        }
        ctx.recordImmutablePackCacheHit();
        return entry.record();
    }

    private static PendingImmutablePackStore buildPendingImmutablePackStore(
            Recipe<?> recipe,
            String recipeId,
            RecipePackProvenance prov,
            HolderLookup.Provider registries,
            long displayNamesFingerprint,
            Map<String, Long> tagMemberHashes,
            Map<String, Long> nonItemTagHashCache,
            RecipeCaptureContext.RecipeDependencyTrace depTrace,
            RecipeRecord record,
            boolean runtimeRecipeMutatorDetected,
            RecipeCaptureContext ctx) {
        if (isSmithingRecipe(recipe)) {
            return null;
        }
        ResourceLocation typeKey = resolveRecipeTypeKey(recipe, ctx);
        String recipeType = resolveRecipeTypeId(recipe, ctx);
        String typeNamespace = typeKey == null ? "" : typeKey.getNamespace().toLowerCase(Locale.ROOT);
        String serializerId = resolveSerializerId(recipe, ctx);

        boolean fastVanilla = isFastVanillaRecipeCandidate(recipe, typeNamespace, serializerId);
        ShallowVanillaSignature shallowSig = null;
        boolean shallowSigComplete = false;
        if (fastVanilla) {
            shallowSig = computeShallowVanillaSignature(recipe, registries);
            if (shallowSig == null) {
                return null;
            }
            shallowSigComplete = true;
        } else {
            if (runtimeRecipeMutatorDetected || isModOverrideOnlyEligible(prov)) {
                // Never store non-vanilla entries lacking a complete live shallow signature when a
                // runtime recipe-mutator mod/virtual pack is active, nor under mod_override stacks.
                return null;
            }
            ShallowVanillaSignature nonVanillaSig = computeShallowVanillaSignature(recipe, registries);
            if (nonVanillaSig != null
                    && (nonVanillaSig.hasNonEmptyIngredient() || nonVanillaSig.resultItem() != null)) {
                shallowSig = nonVanillaSig;
            }
        }

        List<String> tagIds = depTrace.consultedItemTags();
        ConsultedTagHash[] consultedHashes;
        if (tagIds.isEmpty()) {
            consultedHashes = EMPTY_CONSULTED_TAGS;
        } else {
            consultedHashes = new ConsultedTagHash[tagIds.size()];
            for (int i = 0; i < tagIds.size(); i++) {
                String tid = tagIds.get(i);
                consultedHashes[i] = new ConsultedTagHash(tid, tagMemberHashes.getOrDefault(tid, 0L));
            }
        }

        List<String> nonItemTagIds = depTrace.consultedNonItemTags();
        ConsultedTagHash[] consultedNonItemHashes;
        if (nonItemTagIds.isEmpty()) {
            consultedNonItemHashes = EMPTY_CONSULTED_TAGS;
        } else {
            consultedNonItemHashes = new ConsultedTagHash[nonItemTagIds.size()];
            for (int i = 0; i < nonItemTagIds.size(); i++) {
                String tid = nonItemTagIds.get(i);
                consultedNonItemHashes[i] = new ConsultedTagHash(
                        tid, resolveNonItemTagHash(tid, registries, nonItemTagHashCache));
            }
        }

        long createFp = depTrace.usedCreateConfig()
                ? ModRecipeInterpreters.currentCreateConfigFingerprint(ctx)
                : 0L;
        long mekFp = depTrace.usedMekanismConfig()
                ? ModRecipeInterpreters.currentMekanismConfigFingerprint(ctx)
                : 0L;
        boolean nullRegistries = registries == null;
        ImmutablePackCacheEntry entry = new ImmutablePackCacheEntry(
                recipeType,
                serializerId,
                recipe.getClass(),
                nullRegistries,
                nullRegistries ? null : new WeakReference<>(registries),
                prov,
                displayNamesFingerprint,
                depTrace.usedCreateConfig(),
                createFp,
                depTrace.usedMekanismConfig(),
                mekFp,
                consultedHashes,
                consultedNonItemHashes,
                shallowSig,
                shallowSigComplete,
                record);
        return new PendingImmutablePackStore(recipeId, entry);
    }

    private static void storeImmutablePackCacheBatch(
            List<PendingImmutablePackStore> pendingStores, RecipeCaptureContext ctx) {
        synchronized (IMMUTABLE_PACK_RECIPE_CACHE) {
            for (PendingImmutablePackStore item : pendingStores) {
                if (IMMUTABLE_PACK_RECIPE_CACHE.size() >= MAX_IMMUTABLE_PACK_CACHE_ENTRIES) {
                    evictImmutablePackCacheLocked();
                }
                IMMUTABLE_PACK_RECIPE_CACHE.put(item.recipeId(), item.entry());
                if (ctx != null) {
                    ctx.recordImmutablePackCacheStore();
                }
            }
        }
    }

    private static void evictImmutablePackCacheLocked() {
        Iterator<Map.Entry<String, ImmutablePackCacheEntry>> it =
                IMMUTABLE_PACK_RECIPE_CACHE.entrySet().iterator();
        while (it.hasNext()) {
            ImmutablePackCacheEntry entry = it.next().getValue();
            if (!entry.nullRegistries() && entry.registriesRef().get() == null) {
                it.remove();
            }
        }
        int targetSize = MAX_IMMUTABLE_PACK_CACHE_ENTRIES - (MAX_IMMUTABLE_PACK_CACHE_ENTRIES / 4);
        if (IMMUTABLE_PACK_RECIPE_CACHE.size() > targetSize) {
            Iterator<String> oldest = IMMUTABLE_PACK_RECIPE_CACHE.keySet().iterator();
            while (oldest.hasNext() && IMMUTABLE_PACK_RECIPE_CACHE.size() > targetSize) {
                oldest.next();
                oldest.remove();
            }
        }
    }

    private static final ConsultedTagHash[] EMPTY_CONSULTED_TAGS = new ConsultedTagHash[0];

    private static RecipeRecord extractRecipeRecord(
            RecipeHolder<?> holder,
            String recipeId,
            HolderLookup.Provider registries,
            DynamicOps<JsonElement> cachedRegistryOps,
            RecipePackProvenance prov,
            Map<String, String> displayNameById,
            RecipeCaptureContext ctx) {
        ResourceLocation recipeLoc = holder.id();
        String modNamespace = recipeLoc.getNamespace().toLowerCase(Locale.ROOT);
        Recipe<?> recipe = holder.value();

        ResourceLocation typeKey = resolveRecipeTypeKey(recipe, ctx);
        String recipeType = typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
        String typeNamespace = typeKey == null ? "" : typeKey.getNamespace().toLowerCase(Locale.ROOT);
        String serializerId = resolveSerializerId(recipe, ctx);

        // 1. Apply precise RecipeFilterPolicy (replaces broad recipe.isSpecial() rejection).
        RecipeFilterPolicy.FilterDecision initial =
                RecipeFilterPolicy.classifyInitial(holder, typeKey, serializerId);
        String categoryLabel = (initial.categoryLabel() != null && !initial.categoryLabel().isBlank())
                ? initial.categoryLabel()
                : (typeKey == null ? "recipe" : typeKey.getPath().toLowerCase(Locale.ROOT));
        Set<String> mechanics = new LinkedHashSet<>();
        if (initial.baseMechanics() != null) {
            mechanics.addAll(initial.baseMechanics());
        }

        if (initial.rejectedDynamic()) {
            if (!initial.rejectionReason().isBlank()) {
                mechanics.add(initial.rejectionReason());
            }
            String dynLabel = (recipe instanceof SmithingTrimRecipe) ? "minecraft:armor_trim" : recipeId;
            RecipeProcessMetadata rejectedMeta = new RecipeProcessMetadata(
                    RecipeProcessMetadata.METHOD_REJECTED_DYNAMIC,
                    categoryLabel,
                    null,
                    "",
                    null,
                    1,
                    1,
                    List.of(),
                    List.of(),
                    List.of(initial.rejectionReason().isBlank() ? "dynamic_recipe" : initial.rejectionReason()));
            return new RecipeRecord(
                    recipeId,
                    recipeType,
                    modNamespace,
                    categoryLabel,
                    RecipeSupportLevel.UNSUPPORTED,
                    List.of(),
                    List.of(RecipeOutputSpec.dynamicOutput(dynLabel)),
                    prov.datapackModifiedOrAdded(),
                    prov.overridesVanilla(),
                    List.copyOf(mechanics),
                    prov.source(),
                    serializerId,
                    rejectedMeta);
        }

        boolean isVanillaType = "minecraft".equals(typeNamespace);
        boolean isFastVanilla = isVanillaType
                && !recipe.isSpecial()
                && !(recipe instanceof SmithingTransformRecipe)
                && !(recipe instanceof SmithingTrimRecipe)
                && (recipe instanceof CraftingRecipe
                        || recipe instanceof AbstractCookingRecipe
                        || recipe instanceof StonecutterRecipe
                        || recipe instanceof SingleItemRecipe)
                && (serializerId.isEmpty() || serializerId.startsWith("minecraft:"));

        if (isFastVanilla) {
            return extractFastVanillaRecipe(
                    recipeId, recipeType, modNamespace, categoryLabel, serializerId, prov,
                    recipe, registries, displayNameById, mechanics);
        }

        // 2. Encode non-fast-path recipe via bounded Recipe.CODEC with per-recipe exception isolation.
        boolean isCustomRecipe = recipe instanceof CustomRecipe;
        boolean isSpecial;
        try {
            isSpecial = recipe.isSpecial();
        } catch (Throwable ignored) {
            isSpecial = false;
        }
        EncodedRecipeEnvelope envelope;
        try {
            envelope = BoundedRecipeCodecExtractor.encodePreclassified(
                    recipe,
                    registries,
                    cachedRegistryOps,
                    recipeId,
                    modNamespace,
                    recipeType,
                    isVanillaType,
                    serializerId,
                    isSpecial,
                    isCustomRecipe);
        } catch (Throwable ex) {
            String err = "codec_encode_exception:" + safeReason(ex);
            mechanics.add(err);
            envelope = new EncodedRecipeEnvelope(
                    recipeId, modNamespace, recipeType, serializerId,
                    isSpecial, isCustomRecipe, isVanillaType,
                    false, null, false, err);
        }

        // 3. Try optional-dep-free ModRecipeInterpreters (Create, Mekanism, Farmer's Delight)
        // when Codec JSON succeeded (or ShapedRecipe mechanical crafting runtime fallback applies).
        InterpretedRecipeSchema interpreted = InterpretedRecipeSchema.unhandled();
        if (envelope.codecEncoded() || recipe instanceof ShapedRecipe) {
            try {
                interpreted = ModRecipeInterpreters.interpret(envelope, recipe, registries, displayNameById);
            } catch (Throwable ex) {
                mechanics.add("interpreter_exception:" + safeReason(ex));
            }
        }

        if (interpreted != null && interpreted.handled()) {
            mechanics.addAll(interpreted.unsupportedMechanics());
            if (!interpreted.rejectionReason().isBlank()) {
                mechanics.add(interpreted.rejectionReason());
            }
            List<RecipeIngredientSpec> inputs = interpreted.inputs();
            List<RecipeOutputSpec> outputs = interpreted.outputs();
            boolean dynamicOrIncomplete = interpreted.dynamicOrIncomplete();

            if (outputs.isEmpty() && !dynamicOrIncomplete) {
                outputs = safeExtractRuntimeOutputs(recipe, registries, displayNameById, recipeId);
            }
            if (outputs.isEmpty()) {
                dynamicOrIncomplete = true;
                outputs = List.of(RecipeOutputSpec.dynamicOutput(recipeId));
            }
            collectIngredientAndOutputMechanics(inputs, outputs, mechanics);
            if (!isVanillaType && !dynamicOrIncomplete) {
                mechanics.add("machine_specific:" + recipeType);
            }

            RecipeProcessMetadata meta = normalizeProcessMetadata(
                    interpreted.processMetadata(),
                    envelope.codecEncoded() ? RecipeProcessMetadata.METHOD_CODEC_JSON : RecipeProcessMetadata.METHOD_FALLBACK_MIXED,
                    categoryLabel,
                    null);
            if (meta.requiresHeating()) {
                mechanics.add("heat_required");
            }
            if (meta.isMultiStage()) {
                mechanics.add("multi_stage_sequence");
            }
            if (containsAny(recipeType, "mechanical_crafting", "multiblock", "evaporating",
                    "nucleosynthesizing", "sps", "boiler")
                    || meta.knownRequirements().contains("multiblock_machine")) {
                mechanics.add("multiblock");
            }
            if ("create".equals(typeNamespace)
                    && meta.unknownRequirements().stream().anyMatch(r -> r.contains("kinetic"))) {
                mechanics.add("kinetic_energy");
            }
            if ("mekanism".equals(typeNamespace)
                    && (meta.unknownRequirements().stream().anyMatch(r -> r.contains("energy"))
                            || meta.knownRequirements().stream().anyMatch(r -> r.contains("base_energy_j_per_tick")))) {
                mechanics.add("energy_required");
            }

            RecipeSupportLevel supportLevel = RecipeFilterPolicy.classifyFinalSupport(
                    envelope, inputs, outputs, mechanics, dynamicOrIncomplete);
            return new RecipeRecord(
                    recipeId,
                    recipeType,
                    modNamespace,
                    categoryLabel,
                    supportLevel,
                    inputs,
                    outputs,
                    prov.datapackModifiedOrAdded(),
                    prov.overridesVanilla(),
                    List.copyOf(mechanics),
                    prov.source(),
                    serializerId,
                    meta);
        }

        // 4. Generic Codec JSON + runtime fallback path (SmithingTransformRecipe, generic/unknown mods).
        List<RecipeIngredientSpec> inputs = List.of();
        List<RecipeOutputSpec> outputs = List.of();
        boolean usedCodecJson = false;
        boolean usedRuntimeFallback = false;
        Integer processingTimeTicks = null;
        String heatRequirement = "";
        List<String> extraUnknownReqs = new ArrayList<>();
        if (!isVanillaType) {
            extraUnknownReqs.add("machine_placement_and_runtime_state");
        }

        if (envelope.codecEncoded() && envelope.encodedJson() != null) {
            JsonObject json = envelope.encodedJson();
            List<RecipeIngredientSpec> jsonInputs = extractGenericJsonIngredients(json, registries, displayNameById);
            List<RecipeOutputSpec> jsonOutputs = extractGenericJsonOutputs(json, displayNameById);
            if (!jsonInputs.isEmpty()) {
                inputs = collapseIdenticalSpecs(jsonInputs);
                usedCodecJson = true;
            }
            if (!jsonOutputs.isEmpty()) {
                outputs = jsonOutputs;
                usedCodecJson = true;
            }
            processingTimeTicks = extractJsonInt(json, "processing_time");
            if (processingTimeTicks == null) {
                processingTimeTicks = extractJsonInt(json, "cookingtime");
            }
            heatRequirement = extractSanitizedHeatRequirement(json, mechanics, extraUnknownReqs);
            if (!heatRequirement.isEmpty()
                    && !RecipeProcessMetadata.HEAT_NONE.equals(heatRequirement)
                    && !"UNKNOWN".equals(heatRequirement)) {
                mechanics.add("heat_required");
            }
        }

        if (inputs.isEmpty()) {
            List<Ingredient> rawIngredients = extractRawIngredients(recipe, registries);
            List<RecipeIngredientSpec> extractedSpecs = new ArrayList<>();
            for (int i = 0; i < rawIngredients.size(); i++) {
                Ingredient ing = rawIngredients.get(i);
                if (ing == null || ing.isEmpty()) {
                    continue;
                }
                extractedSpecs.add(extractIngredientSpec(ing, i, displayNameById));
            }
            inputs = collapseIdenticalSpecs(extractedSpecs);
            usedRuntimeFallback = true;
        }

        if (outputs.isEmpty()) {
            outputs = safeExtractRuntimeOutputs(recipe, registries, displayNameById, recipeId);
            usedRuntimeFallback = true;
        }
        if (outputs.isEmpty()) {
            outputs = List.of(RecipeOutputSpec.dynamicOutput(recipeId));
        }

        boolean dynamicOutput = outputs.stream().anyMatch(o -> o == null || o.dynamicOrEmpty());
        if (dynamicOutput) {
            mechanics.add("dynamic_or_non_item_output");
        }
        collectIngredientAndOutputMechanics(inputs, outputs, mechanics);

        if (inputs.isEmpty()) {
            mechanics.add(isVanillaType ? "no_extractable_ingredients" : "custom_machine_inputs_unextractable");
        }
        if (!isVanillaType) {
            collectModdedMachineMechanics(recipe, recipeType, typeNamespace, mechanics);
        }

        RecipeSupportLevel supportLevel = RecipeFilterPolicy.classifyFinalSupport(
                envelope, inputs, outputs, mechanics, dynamicOutput);

        String method = usedCodecJson
                ? (usedRuntimeFallback ? RecipeProcessMetadata.METHOD_FALLBACK_MIXED : RecipeProcessMetadata.METHOD_CODEC_JSON)
                : (isVanillaType ? RecipeProcessMetadata.METHOD_STANDARD : RecipeProcessMetadata.METHOD_FALLBACK_MIXED);
        RecipeProcessMetadata meta = new RecipeProcessMetadata(
                method,
                categoryLabel,
                processingTimeTicks,
                heatRequirement,
                null,
                1,
                1,
                List.of(),
                List.of(),
                extraUnknownReqs);

        return new RecipeRecord(
                recipeId,
                recipeType,
                modNamespace,
                categoryLabel,
                supportLevel,
                inputs,
                outputs,
                prov.datapackModifiedOrAdded(),
                prov.overridesVanilla(),
                List.copyOf(mechanics),
                prov.source(),
                serializerId,
                meta);
    }

    /**
     * Sanitizes and allowlist-normalizes generic JSON {@code heat_requirement} tokens so untrusted
     * datapack strings never pass raw formatting/control/injection text through metadata.
     */
    static String extractSanitizedHeatRequirement(
            JsonObject json, Collection<String> mechanics, Collection<String> unknownReqs) {
        if (json == null) {
            return "";
        }
        String rawHeat = SnapshotCapture.sanitizeUntrustedInline(
                BoundedRecipeCodecExtractor.safeJsonString(json, "heat_requirement", ""), 48);
        if (rawHeat.isBlank()) {
            return "";
        }
        String normalized = rawHeat.trim().toUpperCase(Locale.ROOT);
        switch (normalized) {
            case RecipeProcessMetadata.HEAT_NONE,
                    RecipeProcessMetadata.HEAT_HEATED,
                    RecipeProcessMetadata.HEAT_SUPERHEATED,
                    RecipeProcessMetadata.HEAT_BLOCK_SOURCE -> {
                return normalized;
            }
            default -> {
                if (mechanics != null) {
                    mechanics.add("unrecognized_heat_requirement");
                }
                if (unknownReqs != null) {
                    unknownReqs.add("unrecognized_heat_requirement");
                }
                return "UNKNOWN";
            }
        }
    }

    private static RecipeRecord extractFastVanillaRecipe(
            String recipeId,
            String recipeType,
            String modNamespace,
            String categoryLabel,
            String serializerId,
            RecipePackProvenance prov,
            Recipe<?> recipe,
            HolderLookup.Provider registries,
            Map<String, String> displayNameById,
            Set<String> mechanics) {
        List<RecipeOutputSpec> outputs = safeExtractRuntimeOutputs(recipe, registries, displayNameById, recipeId);
        if (outputs.isEmpty()) {
            outputs = List.of(RecipeOutputSpec.dynamicOutput(recipeId));
        }
        boolean dynamicOutput = outputs.stream().anyMatch(o -> o == null || o.dynamicOrEmpty());
        if (dynamicOutput) {
            mechanics.add("dynamic_or_non_item_output");
        }

        List<Ingredient> rawIngredients = extractRawIngredients(recipe, registries);
        List<RecipeIngredientSpec> extractedSpecs = new ArrayList<>();
        for (int i = 0; i < rawIngredients.size(); i++) {
            Ingredient ing = rawIngredients.get(i);
            if (ing == null || ing.isEmpty()) {
                continue;
            }
            extractedSpecs.add(extractIngredientSpec(ing, i, displayNameById));
        }
        List<RecipeIngredientSpec> collapsedInputs = collapseIdenticalSpecs(extractedSpecs);
        collectIngredientAndOutputMechanics(collapsedInputs, outputs, mechanics);
        if (collapsedInputs.isEmpty()) {
            mechanics.add("no_extractable_ingredients");
        }

        EncodedRecipeEnvelope syntheticEnvelope = new EncodedRecipeEnvelope(
                recipeId, modNamespace, recipeType, serializerId,
                recipe.isSpecial(), recipe instanceof CustomRecipe, true, false, null, false, "");
        RecipeSupportLevel supportLevel = RecipeFilterPolicy.classifyFinalSupport(
                syntheticEnvelope, collapsedInputs, outputs, mechanics, dynamicOutput);

        Integer cookingTicks = null;
        if (recipe instanceof AbstractCookingRecipe cooking && cooking.getCookingTime() > 0) {
            cookingTicks = cooking.getCookingTime();
        }
        RecipeProcessMetadata meta = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_STANDARD,
                categoryLabel,
                cookingTicks,
                "",
                null,
                1,
                1,
                List.of(),
                List.of(),
                List.of());

        return new RecipeRecord(
                recipeId,
                recipeType,
                modNamespace,
                categoryLabel,
                supportLevel,
                collapsedInputs,
                outputs,
                prov.datapackModifiedOrAdded(),
                prov.overridesVanilla(),
                List.copyOf(mechanics),
                prov.source(),
                serializerId,
                meta);
    }

    private static List<RecipeOutputSpec> safeExtractRuntimeOutputs(
            Recipe<?> recipe,
            HolderLookup.Provider registries,
            Map<String, String> displayNameById,
            String fallbackLabel) {
        try {
            List<RecipeOutputSpec> outs = BoundedRecipeCodecExtractor.extractRuntimeResultOutputs(
                    recipe, registries, displayNameById, fallbackLabel);
            return outs == null ? List.of() : outs;
        } catch (Throwable ex) {
            return List.of(RecipeOutputSpec.dynamicOutput(fallbackLabel));
        }
    }

    private static List<RecipeIngredientSpec> extractGenericJsonIngredients(
            JsonObject json,
            HolderLookup.Provider registries,
            Map<String, String> displayNameById) {
        List<RecipeIngredientSpec> out = new ArrayList<>();
        int slot = 0;
        if (json.has("ingredients") && json.get("ingredients").isJsonArray()) {
            JsonArray arr = json.getAsJsonArray("ingredients");
            int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
            for (int i = 0; i < limit; i++) {
                RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                        arr.get(i), slot, registries, displayNameById);
                if (parsed != null && !RecipeIngredientSpec.KIND_EMPTY.equals(parsed.kind())) {
                    out.add(parsed);
                    slot++;
                }
            }
        }
        for (String key : List.of("ingredient", "template", "base", "addition", "item_input", "input")) {
            if (json.has(key) && !json.get(key).isJsonNull()) {
                RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                        json.get(key), slot, registries, displayNameById);
                if (parsed != null && !RecipeIngredientSpec.KIND_EMPTY.equals(parsed.kind())) {
                    out.add(parsed);
                    slot++;
                }
            }
        }
        return out;
    }

    private static List<RecipeOutputSpec> extractGenericJsonOutputs(
            JsonObject json, Map<String, String> displayNameById) {
        List<RecipeOutputSpec> out = new ArrayList<>();
        if (json.has("results") && json.get("results").isJsonArray()) {
            JsonArray arr = json.getAsJsonArray("results");
            int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
            for (int i = 0; i < limit; i++) {
                RecipeOutputSpec spec = BoundedRecipeCodecExtractor.parseItemOutputJson(
                        arr.get(i), displayNameById, null, null);
                if (spec != null && !spec.dynamicOrEmpty()) {
                    out.add(spec);
                }
            }
        }
        for (String key : List.of("result", "output")) {
            if (json.has(key) && !json.get(key).isJsonNull()) {
                RecipeOutputSpec spec = BoundedRecipeCodecExtractor.parseItemOutputJson(
                        json.get(key), displayNameById, null, null);
                if (spec != null && !spec.dynamicOrEmpty()) {
                    out.add(spec);
                }
            }
        }
        return out;
    }

    private static void collectIngredientAndOutputMechanics(
            List<RecipeIngredientSpec> inputs,
            List<RecipeOutputSpec> outputs,
            Set<String> mechanics) {
        for (RecipeIngredientSpec spec : inputs) {
            if (spec == null) {
                continue;
            }
            if (spec.customOrUnsupported()) {
                if (!spec.unsupportedReason().isBlank()) {
                    mechanics.add(spec.unsupportedReason());
                }
            } else if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind())
                    && spec.tagId() != null
                    && !spec.tagId().isBlank()
                    && spec.alternatives().isEmpty()) {
                mechanics.add("unresolved_tag:#" + spec.tagId());
            }
            if (RecipeIngredientSpec.KIND_FLUID.equals(spec.kind())) {
                mechanics.add("fluid_mechanics");
            } else if (RecipeIngredientSpec.KIND_CHEMICAL.equals(spec.kind())) {
                mechanics.add("gas_or_chemical_mechanics");
            }
            if (RecipeIngredientSpec.ROLE_TOOL.equals(spec.ingredientRole())) {
                mechanics.add("tool_action_required");
            } else if (RecipeIngredientSpec.ROLE_CATALYST.equals(spec.ingredientRole())) {
                mechanics.add("catalyst_required");
            }
        }
        for (RecipeOutputSpec out : outputs) {
            if (out == null) {
                continue;
            }
            if (RecipeOutputSpec.RESOURCE_FLUID.equals(out.resourceKind())) {
                mechanics.add("fluid_mechanics");
            } else if (RecipeOutputSpec.RESOURCE_CHEMICAL.equals(out.resourceKind())) {
                mechanics.add("gas_or_chemical_mechanics");
            }
            if (!out.dynamicOrEmpty() && !out.isGuaranteed()) {
                mechanics.add("chance_based_output");
            }
        }
    }

    private static RecipeProcessMetadata normalizeProcessMetadata(
            RecipeProcessMetadata meta,
            String fallbackMethod,
            String fallbackCategory,
            Integer fallbackTicks) {
        if (meta == null || RecipeProcessMetadata.NONE.equals(meta)) {
            return new RecipeProcessMetadata(
                    fallbackMethod, fallbackCategory, fallbackTicks, "", null, 1, 1,
                    List.of(), List.of(), List.of());
        }
        String method = meta.extractionMethod().isEmpty() ? fallbackMethod : meta.extractionMethod();
        String category = meta.machineCategory().isEmpty() ? fallbackCategory : meta.machineCategory();
        Integer ticks = meta.processingTimeTicks() != null ? meta.processingTimeTicks() : fallbackTicks;
        return new RecipeProcessMetadata(
                method,
                category,
                ticks,
                meta.heatRequirement(),
                meta.perTickConsumption(),
                meta.stageCount(),
                meta.loops(),
                meta.stages(),
                meta.knownRequirements(),
                meta.unknownRequirements());
    }

    private static Integer extractJsonInt(JsonObject json, String field) {
        if (json == null || !json.has(field)) {
            return null;
        }
        JsonElement el = json.get(field);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            try {
                int v = el.getAsInt();
                return v > 0 ? v : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static long computeContextFingerprint(
            Map<String, TreeSet<String>> tagToItemIdsMutable,
            int itemCount,
            HolderLookup.Provider registries,
            long displayNamesFingerprint) {
        long h = 1469598103934665603L;
        h = (h ^ itemCount) * 1099511628211L;
        h = (h ^ (registries == null ? 0 : System.identityHashCode(registries))) * 1099511628211L;
        h = (h ^ displayNamesFingerprint) * 1099511628211L;
        for (Map.Entry<String, TreeSet<String>> entry : tagToItemIdsMutable.entrySet()) {
            h = (h ^ entry.getKey().hashCode()) * 1099511628211L;
            h = (h ^ entry.getValue().size()) * 1099511628211L;
            if (!entry.getValue().isEmpty()) {
                h = (h ^ entry.getValue().first().hashCode()) * 1099511628211L;
                h = (h ^ entry.getValue().last().hashCode()) * 1099511628211L;
            }
        }
        return h;
    }

    private static RecipeRecord lookupCachedRecipeRecordLocked(
            Recipe<?> recipe,
            String recipeId,
            RecipePackProvenance prov,
            HolderLookup.Provider registries,
            long contextFingerprint) {
        if (recipe == null) {
            return null;
        }
        int idHash = System.identityHashCode(recipe);
        List<CachedRecipeEntry> bucket = RECIPE_RECORD_CACHE.get(idHash);
        if (bucket == null) {
            return null;
        }
        for (int i = bucket.size() - 1; i >= 0; i--) {
            CachedRecipeEntry entry = bucket.get(i);
            Recipe<?> ref = entry.recipeRef.get();
            if (ref == null) {
                bucket.remove(i);
                continue;
            }
            if (ref == recipe
                    && entry.contextFingerprint == contextFingerprint
                    && entry.registriesRef.get() == registries
                    && entry.recipeId.equals(recipeId)
                    && entry.provenance.equals(prov)) {
                return entry.record;
            }
        }
        if (bucket.isEmpty()) {
            RECIPE_RECORD_CACHE.remove(idHash);
        }
        return null;
    }

    private static void storeCachedRecipeRecordsBatch(
            List<PendingCacheStore> pendingStores,
            HolderLookup.Provider registries,
            long contextFingerprint) {
        WeakReference<HolderLookup.Provider> sharedRegistriesRef = new WeakReference<>(registries);
        synchronized (RECIPE_RECORD_CACHE) {
            for (PendingCacheStore item : pendingStores) {
                Recipe<?> recipe = item.recipe();
                RecipeRecord record = item.record();
                if (recipe == null || record == null) {
                    continue;
                }
                if (RECIPE_RECORD_CACHE.size() >= MAX_CACHED_RECIPE_RECORDS) {
                    evictStaleOrOldestCacheBucketsLocked();
                }
                int idHash = System.identityHashCode(recipe);
                List<CachedRecipeEntry> bucket = RECIPE_RECORD_CACHE.computeIfAbsent(idHash, k -> new ArrayList<>(1));
                bucket.removeIf(e -> e.recipeRef.get() == null || e.recipeRef.get() == recipe);
                bucket.add(new CachedRecipeEntry(
                        new WeakReference<>(recipe),
                        sharedRegistriesRef,
                        item.recipeId(),
                        item.provenance(),
                        contextFingerprint,
                        record));
            }
        }
    }

    private static void evictStaleOrOldestCacheBucketsLocked() {
        // First prune entries whose Recipe<?> instances have been garbage-collected (e.g. after /reload).
        Iterator<Map.Entry<Integer, List<CachedRecipeEntry>>> it = RECIPE_RECORD_CACHE.entrySet().iterator();
        while (it.hasNext()) {
            List<CachedRecipeEntry> bucket = it.next().getValue();
            bucket.removeIf(e -> e.recipeRef.get() == null);
            if (bucket.isEmpty()) {
                it.remove();
            }
        }
        // Only if live entries still exceed cap, evict the oldest ~25% buckets (never full-clear mid-loop).
        int targetSize = MAX_CACHED_RECIPE_RECORDS - (MAX_CACHED_RECIPE_RECORDS / 4);
        if (RECIPE_RECORD_CACHE.size() > targetSize) {
            Iterator<Integer> oldest = RECIPE_RECORD_CACHE.keySet().iterator();
            while (oldest.hasNext() && RECIPE_RECORD_CACHE.size() > targetSize) {
                oldest.next();
                oldest.remove();
            }
        }
    }

    private static String resolveSerializerId(Recipe<?> recipe, RecipeCaptureContext ctx) {
        if (recipe == null) {
            return "unknown";
        }
        try {
            RecipeSerializer<?> serializer = recipe.getSerializer();
            if (serializer != null) {
                if (ctx != null) {
                    String cached = ctx.getCachedSerializerId(serializer);
                    if (cached != null) {
                        return cached;
                    }
                }
                ResourceLocation serKey = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
                if (serKey != null) {
                    String id = serKey.toString().toLowerCase(Locale.ROOT);
                    if (ctx != null) {
                        ctx.putCachedSerializerId(serializer, id);
                    }
                    return id;
                }
            }
        } catch (Throwable ignored) {
            // Fall through safely when serializer is null or unregistered in unit tests.
        }
        return recipe.getClass().getSimpleName();
    }

    private static List<Ingredient> extractRawIngredients(Recipe<?> recipe, HolderLookup.Provider registries) {
        if (recipe instanceof SmithingTransformRecipe || recipe instanceof SmithingTrimRecipe) {
            List<Ingredient> smithing = extractSmithingIngredients(recipe, registries);
            if (!smithing.isEmpty()) {
                return smithing;
            }
        }
        try {
            List<Ingredient> list = recipe.getIngredients();
            return list == null ? List.of() : list;
        } catch (Throwable ex) {
            return List.of();
        }
    }

    private static List<Ingredient> extractSmithingIngredients(Recipe<?> recipe, HolderLookup.Provider registries) {
        // Primary path: public Recipe.CODEC serialization avoids brittle field assumptions.
        try {
            DynamicOps<JsonElement> ops = BoundedRecipeCodecExtractor.createRegistryJsonOps(registries);
            Optional<JsonElement> encoded = Recipe.CODEC.encodeStart(ops, recipe).result();
            if (encoded.isPresent() && encoded.get() instanceof JsonObject obj) {
                List<Ingredient> out = new ArrayList<>(3);
                for (String field : List.of("template", "base", "addition")) {
                    JsonElement el = obj.get(field);
                    if (el != null && !el.isJsonNull()) {
                        Ingredient.CODEC.parse(ops, el).result().ifPresent(out::add);
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        } catch (Throwable ignored) {
            // Fall back to direct package field read if Codec fails in minimal test context.
        }

        // Fallback path for minimal unit test environments without RegistryOps lookup entries.
        List<Ingredient> out = new ArrayList<>(3);
        for (String fieldName : List.of("template", "base", "addition")) {
            try {
                Field f = recipe.getClass().getDeclaredField(fieldName);
                f.setAccessible(true);
                Object val = f.get(recipe);
                if (val instanceof Ingredient ing) {
                    out.add(ing);
                }
            } catch (Throwable ignored) {
                // Skip unavailable field.
            }
        }
        return out;
    }

    static RecipeIngredientSpec extractIngredientSpec(
            Ingredient ingredient, int slotIndex, Map<String, String> displayNameById) {
        return extractIngredientSpec(ingredient, slotIndex, displayNameById, MAX_EXACT_ALTERNATIVES);
    }

    static RecipeIngredientSpec extractIngredientSpec(
            Ingredient ingredient,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives) {
        return BoundedRecipeCodecExtractor.extractRuntimeIngredientSpec(
                ingredient, slotIndex, displayNameById, maxExactAlternatives);
    }

    private static List<RecipeIngredientSpec> collapseIdenticalSpecs(List<RecipeIngredientSpec> specs) {
        if (specs.isEmpty()) {
            return List.of();
        }
        if (specs.size() == 1) {
            RecipeIngredientSpec sole = specs.get(0);
            if (sole == null || RecipeIngredientSpec.KIND_EMPTY.equals(sole.kind())) {
                return List.of();
            }
            return List.of(sole);
        }
        Map<SpecCollapseKey, RecipeIngredientSpec> grouped = new LinkedHashMap<>(specs.size() * 2);
        for (RecipeIngredientSpec spec : specs) {
            if (spec == null || RecipeIngredientSpec.KIND_EMPTY.equals(spec.kind())) {
                continue;
            }
            SpecCollapseKey key = new SpecCollapseKey(
                    spec.kind(),
                    spec.tagId() == null ? "" : spec.tagId(),
                    spec.ingredientRole(),
                    spec.unit(),
                    spec.perTickUsage(),
                    spec.customOrUnsupported(),
                    spec.unsupportedReason(),
                    spec.customOrUnsupported() ? spec.rawSummary() : "",
                    spec.alternatives());
            RecipeIngredientSpec existing = grouped.get(key);
            if (existing == null) {
                grouped.put(key, spec);
            } else if (existing.isToolOrCatalyst()) {
                long maxExact = Math.max(existing.exactAmount(), spec.exactAmount());
                int maxCount = Math.max(existing.count(), spec.count());
                grouped.put(key, new RecipeIngredientSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.tagId(),
                        existing.alternatives(),
                        maxCount,
                        existing.customOrUnsupported(),
                        existing.unsupportedReason(),
                        existing.rawSummary(),
                        maxExact,
                        existing.unit(),
                        existing.ingredientRole(),
                        existing.perTickUsage()));
            } else if (existing.isFluidOrChemical()) {
                long mergedExact = Math.min(1_000_000_000L, existing.exactAmount() + spec.exactAmount());
                int mergedCount = (int) Math.min(Integer.MAX_VALUE, mergedExact);
                grouped.put(key, new RecipeIngredientSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.tagId(),
                        existing.alternatives(),
                        mergedCount,
                        existing.customOrUnsupported(),
                        existing.unsupportedReason(),
                        existing.rawSummary(),
                        mergedExact,
                        existing.unit(),
                        existing.ingredientRole(),
                        existing.perTickUsage()));
            } else {
                int mergedCount = Math.min(999, existing.count() + spec.count());
                grouped.put(key, new RecipeIngredientSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.tagId(),
                        existing.alternatives(),
                        mergedCount,
                        existing.customOrUnsupported(),
                        existing.unsupportedReason(),
                        existing.rawSummary(),
                        mergedCount,
                        existing.unit(),
                        existing.ingredientRole(),
                        existing.perTickUsage()));
            }
        }
        return List.copyOf(grouped.values());
    }

    private static void collectModdedMachineMechanics(
            Recipe<?> recipe, String recipeType, String typeNamespace, Set<String> out) {
        out.add("machine_specific:" + recipeType);
        String lowerType = recipeType.toLowerCase(Locale.ROOT);
        ModdedRecipeClassProbe probe = MODDED_RECIPE_PROBES.get(recipe.getClass());

        // Safe reflection probes for common mod recipe fields (Create, Farmer's Delight, etc.)
        if (hasNonEmptyCollectionMethod(recipe, probe.getFluidIngredients())
                || hasNonEmptyCollectionMethod(recipe, probe.getFluidResults())
                || containsAny(lowerType, "fluid", "filling", "emptying", "washing", "splashing",
                        "dissolution", "evaporating", "rotary", "separating", "crystallizing")) {
            out.add("fluid_mechanics");
        }
        if (containsAny(lowerType, "chemical", "gas", "infus", "inject", "purify", "oxidiz",
                "pigment", "nucleo", "activat", "centrifug", "slurry")) {
            out.add("gas_or_chemical_mechanics");
        }
        if ("create".equals(typeNamespace)) {
            out.add("kinetic_energy");
        } else if ("mekanism".equals(typeNamespace)
                || containsAny(lowerType, "energy", "energiz", "crush", "enrich", "compress",
                        "combin", "saw", "smelt", "reaction")) {
            out.add("energy_required");
        }
        if (containsAny(lowerType, "mechanical_crafting", "sequenced_assembly", "multiblock",
                "nucleo", "sps", "boiler", "reaction")) {
            out.add("multiblock");
        }
        if (hasNonNoneHeat(recipe, probe.getRequiredHeat()) || "farmersdelight:cooking".equals(lowerType)) {
            out.add("heat_required");
        }
        if ("farmersdelight:cutting".equals(lowerType) || probe.hasGetTool()) {
            out.add("tool_action_required");
        }
        if (hasChanceOrMultiRollableOutputs(recipe, probe.getRollableResults())) {
            out.add("chance_based_output");
        }
        if ("apotheosis".equals(typeNamespace)
                || "apothic_enchanting".equals(typeNamespace)
                || "apothic_spawners".equals(typeNamespace)) {
            out.add("modded_altar_or_enchanting_mechanics");
        }
    }

    private static Method findNoArgMethod(Class<?> type, String methodName) {
        try {
            return type.getMethod(methodName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean hasNonEmptyCollectionMethod(Object target, Method m) {
        if (m == null) {
            return false;
        }
        try {
            Object res = m.invoke(target);
            return res instanceof Collection<?> col && !col.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasNonNoneHeat(Object recipe, Method m) {
        if (m == null) {
            return false;
        }
        try {
            Object heat = m.invoke(recipe);
            return heat != null && !"NONE".equalsIgnoreCase(heat.toString());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasChanceOrMultiRollableOutputs(Object recipe, Method m) {
        if (m == null) {
            return false;
        }
        try {
            Object res = m.invoke(recipe);
            if (!(res instanceof Collection<?> col) || col.isEmpty()) {
                return false;
            }
            if (col.size() > 1) {
                return true;
            }
            Object first = col.iterator().next();
            if (first != null) {
                Optional<Method> getChanceOpt = CHANCE_METHOD_CACHE.get(first.getClass());
                if (getChanceOpt.isPresent()) {
                    try {
                        Object chanceObj = getChanceOpt.get().invoke(first);
                        if (chanceObj instanceof Number n && n.floatValue() < 0.999F) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                        // Ignore if ProcessingOutput signature differs.
                    }
                }
            }
        } catch (Throwable ignored) {
            // Not a rollable-output recipe.
        }
        return false;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static ResourceLocation resolveRecipeTypeKey(Recipe<?> recipe, RecipeCaptureContext ctx) {
        if (recipe == null) {
            return null;
        }
        RecipeType<?> recipeType = recipe.getType();
        if (recipeType == null) {
            return null;
        }
        if (ctx != null && ctx.hasCachedRecipeTypeKey(recipeType)) {
            return ctx.getCachedRecipeTypeKey(recipeType);
        }
        ResourceLocation registered = BuiltInRegistries.RECIPE_TYPE.getKey(recipeType);
        ResourceLocation resolved;
        if (registered != null) {
            resolved = registered;
        } else {
            String raw = recipeType.toString();
            resolved = raw == null ? null : ResourceLocation.tryParse(raw.trim());
        }
        if (ctx != null) {
            ctx.putCachedRecipeTypeKey(recipeType, resolved);
        }
        return resolved;
    }

    private static String resolveRecipeTypeId(Recipe<?> recipe, RecipeCaptureContext ctx) {
        if (recipe == null) {
            return "unknown";
        }
        try {
            RecipeType<?> rt = recipe.getType();
            if (rt != null && ctx != null) {
                String cached = ctx.getCachedRecipeTypeId(rt);
                if (cached != null) {
                    return cached;
                }
            }
            ResourceLocation typeKey = resolveRecipeTypeKey(recipe, ctx);
            String resolved = typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
            if (rt != null && ctx != null) {
                ctx.putCachedRecipeTypeId(rt, resolved);
            }
            return resolved;
        } catch (Throwable ignored) {
            return "unknown";
        }
    }

    private static String safeReason(Throwable ex) {
        if (ex == null) {
            return "unknown_error";
        }
        String name = ex.getClass().getSimpleName();
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return name;
        }
        return SnapshotCapture.truncate(name + ":" + SnapshotCapture.sanitizeUntrustedInline(msg, 80), 100);
    }

    public static RecipeCoverageReport captureRecipeCoverageReport(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager) {
        if (recipeManager == null) {
            return new RecipeCoverageReport(0, 0, 0, 0, List.of());
        }
        List<ExtractedHolderRecord> extracted = new ArrayList<>();
        IncrementalCaptureSession session = new IncrementalCaptureSession(
                recipeManager, registries, resourceManager, 0L, extracted);
        session.completeSynchronously();
        RecipeCaptureContext captureCtx = session.captureCtx;

        record BucketKey(
                String modNamespace,
                String recipeType,
                String recipeSerializer,
                RecipeSupportLevel supportLevel,
                boolean isSpecial,
                boolean isCustomRecipe,
                String primaryReason) {}

        Map<BucketKey, List<String>> sampleIdsByKey = new LinkedHashMap<>();
        Map<BucketKey, Integer> countByKey = new LinkedHashMap<>();
        int supported = 0;
        int partial = 0;
        int unsupported = 0;

        for (ExtractedHolderRecord item : extracted) {
            Recipe<?> recipe = item.holder().value();
            RecipeRecord record = item.record();
            switch (record.supportLevel()) {
                case SUPPORTED -> supported++;
                case PARTIAL -> partial++;
                case UNSUPPORTED -> unsupported++;
            }
            String serializerId = resolveSerializerId(recipe, captureCtx);
            String primaryReason = record.unsupportedMechanics().isEmpty()
                    ? record.supportLevel().name().toLowerCase(Locale.ROOT)
                    : record.unsupportedMechanics().get(0);
            BucketKey key = new BucketKey(
                    record.modNamespace(),
                    record.recipeType(),
                    serializerId,
                    record.supportLevel(),
                    recipe.isSpecial(),
                    recipe instanceof CustomRecipe,
                    primaryReason);
            countByKey.merge(key, 1, Integer::sum);
            List<String> samples = sampleIdsByKey.computeIfAbsent(key, ignored -> new ArrayList<>());
            if (samples.size() < 3) {
                samples.add(record.recipeId());
            }
        }

        List<RecipeSerializerBucket> buckets = new ArrayList<>(countByKey.size());
        for (Map.Entry<BucketKey, Integer> entry : countByKey.entrySet()) {
            BucketKey k = entry.getKey();
            buckets.add(new RecipeSerializerBucket(
                    k.modNamespace(),
                    k.recipeType(),
                    k.recipeSerializer(),
                    k.supportLevel(),
                    k.isSpecial(),
                    k.isCustomRecipe(),
                    k.primaryReason(),
                    entry.getValue(),
                    List.copyOf(sampleIdsByKey.getOrDefault(k, List.of()))));
        }
        buckets.sort(Comparator.comparingInt(RecipeSerializerBucket::count).reversed()
                .thenComparing(RecipeSerializerBucket::modNamespace)
                .thenComparing(RecipeSerializerBucket::recipeSerializer));
        return new RecipeCoverageReport(
                supported + partial + unsupported,
                supported,
                partial,
                unsupported,
                List.copyOf(buckets));
    }

    private record SortedItemEntry(
            ResourceLocation key,
            Item item,
            String itemId,
            String namespace,
            String path,
            boolean lookupFailed) {}

    private record SortedItemsCache(
            int registrySize, List<SortedItemEntry> entries, IdentityHashMap<Item, String> itemToId) {}

    private record BaseItemMeta(String displayName, String description) {}

    private record ItemMetaCache(
            boolean nullRegistries,
            WeakReference<HolderLookup.Provider> registriesRef,
            WeakReference<Language> languageRef,
            boolean dedicatedServer,
            int registrySize,
            IdentityHashMap<Item, BaseItemMeta> byItem) {}

    private record CachedPackMeta(
            boolean isVanilla,
            boolean isExternalDatapack,
            boolean isImmutableBuiltinOrMod,
            RecipePackProvenance normalProv,
            RecipePackProvenance modifiedProv,
            RecipePackProvenance overrideVanillaProv) {
        static final CachedPackMeta FALLBACK = new CachedPackMeta(
                false,
                false,
                false,
                RecipePackProvenance.RUNTIME_FALLBACK,
                new RecipePackProvenance(true, false, "minecraft_recipe_manager", 0, false),
                new RecipePackProvenance(true, true, "minecraft_recipe_manager", 0, false));
    }

    private record HolderWithId(RecipeHolder<?> holder, String rawIdStr, String recipeId) {}

    private record PendingCacheStore(
            Recipe<?> recipe, String recipeId, RecipePackProvenance provenance, RecipeRecord record) {}

    private record ConsultedTagHash(String tagId, long memberHash) {}

    private record ShallowVanillaSignature(
            int ingredientCount,
            long ingredientShapeHash,
            Item resultItem,
            int resultCount,
            int cookingTime,
            boolean hasNonEmptyIngredient) {}

    private record ImmutablePackCacheEntry(
            String recipeType,
            String serializerId,
            Class<?> recipeClass,
            boolean nullRegistries,
            WeakReference<HolderLookup.Provider> registriesRef,
            RecipePackProvenance provenance,
            long displayNamesFingerprint,
            boolean usedCreateConfig,
            long createConfigFingerprint,
            boolean usedMekanismConfig,
            long mekanismConfigFingerprint,
            ConsultedTagHash[] consultedItemTags,
            ConsultedTagHash[] consultedNonItemTags,
            ShallowVanillaSignature shallowVanillaSig,
            boolean shallowSigComplete,
            RecipeRecord record) {}

    private record PendingImmutablePackStore(
            String recipeId, ImmutablePackCacheEntry entry) {}

    private record ImmutablePackListingKey(
            String packId, KnownPack knownPack, Class<?> packClass) {}

    private record CachedImmutablePackRecipes(
            ResourceFilterSection filterSection, List<ResourceLocation> recipeIds) {}

    private static final class MultiPackProvenanceAcc {
        int count;
        boolean hasVanillaBase;
        boolean allImmutable;
        CachedPackMeta winningMeta;

        MultiPackProvenanceAcc(CachedPackMeta first, CachedPackMeta second) {
            this.count = 2;
            this.hasVanillaBase = first.isVanilla() || second.isVanilla();
            this.allImmutable = first.isImmutableBuiltinOrMod() && second.isImmutableBuiltinOrMod();
            this.winningMeta = second;
        }

        void add(CachedPackMeta next) {
            this.count++;
            if (next.isVanilla()) {
                this.hasVanillaBase = true;
            }
            if (!next.isImmutableBuiltinOrMod()) {
                this.allImmutable = false;
            }
            this.winningMeta = next;
        }
    }

    private record SpecCollapseKey(
            String kind,
            String tagId,
            String ingredientRole,
            String unit,
            boolean perTickUsage,
            boolean customOrUnsupported,
            String unsupportedReason,
            String rawSummaryIfCustom,
            List<IngredientAlternative> alternatives) {}

    private record ModdedRecipeClassProbe(
            Method getFluidIngredients,
            Method getFluidResults,
            Method getRequiredHeat,
            boolean hasGetTool,
            Method getRollableResults) {}

    private record ExtractedHolderRecord(RecipeHolder<?> holder, RecipeRecord record) {}

    private record CachedRecipeEntry(
            WeakReference<Recipe<?>> recipeRef,
            WeakReference<HolderLookup.Provider> registriesRef,
            String recipeId,
            RecipePackProvenance provenance,
            long contextFingerprint,
            RecipeRecord record) {}

    public record RecipeCoverageReport(
            int totalRecipes,
            int supportedCount,
            int partialCount,
            int unsupportedCount,
            List<RecipeSerializerBucket> buckets) {}

    public record RecipeSerializerBucket(
            String modNamespace,
            String recipeType,
            String recipeSerializer,
            RecipeSupportLevel supportLevel,
            boolean isSpecial,
            boolean isCustomRecipe,
            String primaryReason,
            int count,
            List<String> sampleRecipeIds) {}

    record RecipePackProvenance(
            boolean datapackModifiedOrAdded,
            boolean overridesVanilla,
            String source,
            int packCount,
            boolean allPacksImmutableBuiltinOrMod) {
        static final RecipePackProvenance RUNTIME_FALLBACK =
                new RecipePackProvenance(false, false, "minecraft_recipe_manager", 0, false);

        RecipePackProvenance(boolean datapackModifiedOrAdded, boolean overridesVanilla, String source) {
            this(datapackModifiedOrAdded, overridesVanilla, source, 0, false);
        }

        RecipePackProvenance(
                boolean datapackModifiedOrAdded, boolean overridesVanilla, String source, int packCount) {
            this(datapackModifiedOrAdded, overridesVanilla, source, packCount, false);
        }
    }
}
