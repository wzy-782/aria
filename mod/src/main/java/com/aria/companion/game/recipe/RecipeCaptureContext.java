package com.aria.companion.game.recipe;

import com.aria.companion.game.recipe.mods.MachineRuleConfigSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;

/**
 * Single-capture-pass working context that hoists per-capture caches (machine config snapshots,
 * resolved tag alternatives, recipe type/serializer metadata, trusted display-name map identity),
 * tracks per-recipe consulted tags/config dependencies for conservative cross-reload caching,
 * and records deterministic work-counting stats for regression testing.
 *
 * <p>Scoped strictly to a single capture invocation (or incremental slice) on the calling thread
 * via {@link #enter()}; never leaks state across captures or threads. Strictly common-safe: ZERO
 * {@code net.minecraft.client.*} imports.
 */
public final class RecipeCaptureContext {
    private static final ThreadLocal<RecipeCaptureContext> CURRENT = new ThreadLocal<>();

    public record CaptureWorkStats(
            int machineConfigProbeCalls,
            int tagAlternativeRegistryScans,
            int tagAlternativeCacheHits,
            int plainStackFastPathHits,
            int boundJsonZeroCopyHits,
            int boundJsonDeepCopyCalls,
            int trustedDisplayNameFastHits,
            int provenanceUniquePacksSanitized,
            int itemMetaCacheHits,
            int itemMetaCacheMisses,
            int immutablePackCacheHits,
            int immutablePackCacheStores,
            int slicesExecuted) {
        public static final CaptureWorkStats EMPTY =
                new CaptureWorkStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /**
     * Per-recipe dependency summary captured while extracting one recipe record.
     */
    public record RecipeDependencyTrace(
            List<String> consultedItemTags,
            List<String> consultedNonItemTags,
            boolean consultedUncacheableDynamicSource,
            boolean usedCreateConfig,
            boolean usedMekanismConfig) {}

    /**
     * Hoisted Mekanism runtime config bundle preserving exact per-type {@code mekanismRuntimeLoaded}
     * semantics even when {@code general} config is unloaded while {@code usage} is partially loaded.
     */
    public record MekanismConfigBundle(
            boolean generalLoaded, MachineRuleConfigSnapshot loadedSnapshot) {
        public MachineRuleConfigSnapshot snapshotFor(String recipeType) {
            if (loadedSnapshot == null) {
                return MachineRuleConfigSnapshot.defaults();
            }
            if (generalLoaded) {
                return loadedSnapshot;
            }
            if (recipeType != null && loadedSnapshot.mekanismUsageJPerTickByType().containsKey(recipeType)) {
                return loadedSnapshot;
            }
            return MachineRuleConfigSnapshot.defaults();
        }
    }

    public final class Scope implements AutoCloseable {
        private final RecipeCaptureContext previous;
        private boolean closed;

        private Scope(RecipeCaptureContext previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                if (previous == null) {
                    CURRENT.remove();
                } else {
                    CURRENT.set(previous);
                }
            }
        }
    }

    private final HolderLookup.Provider registries;
    private final Map<String, String> trustedDisplayNameMap;

    private final Map<ResourceLocation, List<IngredientAlternative>> runtimeItemTagAlts = new HashMap<>(128);
    private final Map<ResourceLocation, List<IngredientAlternative>> runtimeBlockTagAlts = new HashMap<>(32);
    private final Map<String, List<IngredientAlternative>> jsonItemTagAlts = new HashMap<>(128);
    private final Map<String, List<IngredientAlternative>> jsonBlockTagAlts = new HashMap<>(32);
    private final Map<String, List<IngredientAlternative>> fluidTagAlts = new HashMap<>(32);
    private final Map<String, List<IngredientAlternative>> chemicalTagAlts = new HashMap<>(32);

    private final IdentityHashMap<RecipeType<?>, ResourceLocation> recipeTypeKeyCache = new IdentityHashMap<>(64);
    private final IdentityHashMap<RecipeType<?>, String> recipeTypeIdCache = new IdentityHashMap<>(64);
    private final IdentityHashMap<RecipeSerializer<?>, String> serializerIdCache = new IdentityHashMap<>(64);

    private MachineRuleConfigSnapshot cachedCreateConfig;
    private boolean hasCreateConfigFingerprint;
    private long cachedCreateConfigFingerprint;
    private MekanismConfigBundle cachedMekanismConfig;
    private boolean hasMekanismConfigFingerprint;
    private long cachedMekanismConfigFingerprint;

    // Per-recipe dependency tracking (reset before each recipe extraction).
    private boolean trackingRecipeDeps;
    private final List<String> currentRecipeConsultedItemTags = new ArrayList<>(8);
    private final List<String> currentRecipeConsultedNonItemTags = new ArrayList<>(4);
    private boolean currentRecipeConsultedUncacheableSource;
    private boolean currentRecipeUsedCreateConfig;
    private boolean currentRecipeUsedMekanismConfig;

    private int machineConfigProbeCalls;
    private int tagAlternativeRegistryScans;
    private int tagAlternativeCacheHits;
    private int plainStackFastPathHits;
    private int boundJsonZeroCopyHits;
    private int boundJsonDeepCopyCalls;
    private int trustedDisplayNameFastHits;
    private int provenanceUniquePacksSanitized;
    private int itemMetaCacheHits;
    private int itemMetaCacheMisses;
    private int immutablePackCacheHits;
    private int immutablePackCacheStores;
    private int slicesExecuted;

    public RecipeCaptureContext(
            HolderLookup.Provider registries, Map<String, String> trustedDisplayNameMap) {
        this.registries = registries;
        this.trustedDisplayNameMap = trustedDisplayNameMap;
    }

    public static RecipeCaptureContext current() {
        return CURRENT.get();
    }

    public Scope enter() {
        RecipeCaptureContext prev = CURRENT.get();
        CURRENT.set(this);
        return new Scope(prev);
    }

    public HolderLookup.Provider registries() {
        return registries;
    }

    public boolean isTrustedDisplayNameMap(Map<String, String> map) {
        return map != null && map == trustedDisplayNameMap;
    }

    public void beginRecipeDependencyTracking() {
        trackingRecipeDeps = true;
        currentRecipeConsultedItemTags.clear();
        currentRecipeConsultedNonItemTags.clear();
        currentRecipeConsultedUncacheableSource = false;
        currentRecipeUsedCreateConfig = false;
        currentRecipeUsedMekanismConfig = false;
    }

    public RecipeDependencyTrace finishRecipeDependencyTracking() {
        trackingRecipeDeps = false;
        List<String> itemTags;
        if (currentRecipeConsultedItemTags.isEmpty()) {
            itemTags = List.of();
        } else if (currentRecipeConsultedItemTags.size() == 1) {
            itemTags = List.of(currentRecipeConsultedItemTags.get(0));
        } else {
            Set<String> dedup = new LinkedHashSet<>(currentRecipeConsultedItemTags);
            itemTags = List.copyOf(dedup);
        }
        List<String> nonItemTags;
        if (currentRecipeConsultedNonItemTags.isEmpty()) {
            nonItemTags = List.of();
        } else if (currentRecipeConsultedNonItemTags.size() == 1) {
            nonItemTags = List.of(currentRecipeConsultedNonItemTags.get(0));
        } else {
            Set<String> dedup = new LinkedHashSet<>(currentRecipeConsultedNonItemTags);
            nonItemTags = List.copyOf(dedup);
        }
        return new RecipeDependencyTrace(
                itemTags,
                nonItemTags,
                currentRecipeConsultedUncacheableSource,
                currentRecipeUsedCreateConfig,
                currentRecipeUsedMekanismConfig);
    }

    public void recordConsultedItemTag(String normTag) {
        if (trackingRecipeDeps && normTag != null && !normTag.isEmpty()) {
            currentRecipeConsultedItemTags.add(normTag);
        }
    }

    public void recordConsultedBlockTag(String normTag) {
        if (trackingRecipeDeps && normTag != null && !normTag.isEmpty()) {
            currentRecipeConsultedNonItemTags.add("block:" + normTag);
        }
    }

    public void recordConsultedFluidTag(String normTag) {
        if (trackingRecipeDeps && normTag != null && !normTag.isEmpty()) {
            currentRecipeConsultedNonItemTags.add("fluid:" + normTag);
        }
    }

    public void recordConsultedChemicalTag(String normTag) {
        if (trackingRecipeDeps && normTag != null && !normTag.isEmpty()) {
            currentRecipeConsultedNonItemTags.add("chemical:" + normTag);
        }
    }

    public void recordConsultedUncacheableDynamicSource() {
        if (trackingRecipeDeps) {
            currentRecipeConsultedUncacheableSource = true;
        }
    }

    public MachineRuleConfigSnapshot getOrCaptureCreateConfig(Supplier<MachineRuleConfigSnapshot> probeSupplier) {
        if (trackingRecipeDeps) {
            currentRecipeUsedCreateConfig = true;
        }
        if (cachedCreateConfig == null) {
            machineConfigProbeCalls++;
            MachineRuleConfigSnapshot captured = probeSupplier.get();
            cachedCreateConfig = captured == null ? MachineRuleConfigSnapshot.defaults() : captured;
            cachedCreateConfigFingerprint = computeCreateConfigFingerprint(cachedCreateConfig);
            hasCreateConfigFingerprint = true;
        }
        return cachedCreateConfig;
    }

    public long getOrComputeCreateConfigFingerprint(Supplier<MachineRuleConfigSnapshot> probeSupplier) {
        if (!hasCreateConfigFingerprint) {
            boolean wasTracking = trackingRecipeDeps;
            trackingRecipeDeps = false;
            try {
                getOrCaptureCreateConfig(probeSupplier);
            } finally {
                trackingRecipeDeps = wasTracking;
            }
        }
        return cachedCreateConfigFingerprint;
    }

    public MachineRuleConfigSnapshot getOrCaptureMekanismConfig(
            String recipeType, Supplier<MekanismConfigBundle> probeSupplier) {
        if (trackingRecipeDeps) {
            currentRecipeUsedMekanismConfig = true;
        }
        if (cachedMekanismConfig == null) {
            machineConfigProbeCalls++;
            MekanismConfigBundle captured = probeSupplier.get();
            cachedMekanismConfig = captured == null
                    ? new MekanismConfigBundle(false, MachineRuleConfigSnapshot.defaults())
                    : captured;
            cachedMekanismConfigFingerprint = computeMekanismConfigFingerprint(cachedMekanismConfig);
            hasMekanismConfigFingerprint = true;
        }
        return cachedMekanismConfig.snapshotFor(recipeType);
    }

    public long getOrComputeMekanismConfigFingerprint(Supplier<MekanismConfigBundle> probeSupplier) {
        if (!hasMekanismConfigFingerprint) {
            boolean wasTracking = trackingRecipeDeps;
            trackingRecipeDeps = false;
            try {
                getOrCaptureMekanismConfig("", probeSupplier);
            } finally {
                trackingRecipeDeps = wasTracking;
            }
        }
        return cachedMekanismConfigFingerprint;
    }

    private static long computeCreateConfigFingerprint(MachineRuleConfigSnapshot snap) {
        long h = 1469598103934665603L;
        h = (h ^ (snap.createRuntimeLoaded() ? 1L : 0L)) * 1099511628211L;
        h = (h ^ Double.doubleToLongBits(snap.createMediumSpeedRpm())) * 1099511628211L;
        h = (h ^ Double.doubleToLongBits(snap.createFastSpeedRpm())) * 1099511628211L;
        Map<String, Double> sorted = new TreeMap<>(snap.createStressImpactByBlock());
        for (Map.Entry<String, Double> e : sorted.entrySet()) {
            h = (h ^ e.getKey().hashCode()) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(e.getValue())) * 1099511628211L;
        }
        return h;
    }

    private static long computeMekanismConfigFingerprint(MekanismConfigBundle bundle) {
        long h = 1469598103934665603L;
        h = (h ^ (bundle.generalLoaded() ? 1L : 0L)) * 1099511628211L;
        MachineRuleConfigSnapshot snap = bundle.loadedSnapshot();
        if (snap != null) {
            h = (h ^ (snap.mekanismRuntimeLoaded() ? 1L : 0L)) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(snap.mekanismForgeConversionRate())) * 1099511628211L;
            Map<String, Long> sorted = new TreeMap<>(snap.mekanismUsageJPerTickByType());
            for (Map.Entry<String, Long> e : sorted.entrySet()) {
                h = (h ^ e.getKey().hashCode()) * 1099511628211L;
                h = (h ^ e.getValue()) * 1099511628211L;
            }
        }
        return h;
    }

    public List<IngredientAlternative> getRuntimeItemTagAlts(ResourceLocation tagLoc) {
        return runtimeItemTagAlts.get(tagLoc);
    }

    public void putRuntimeItemTagAlts(ResourceLocation tagLoc, List<IngredientAlternative> alts) {
        runtimeItemTagAlts.put(tagLoc, alts);
    }

    public List<IngredientAlternative> getRuntimeBlockTagAlts(ResourceLocation tagLoc) {
        return runtimeBlockTagAlts.get(tagLoc);
    }

    public void putRuntimeBlockTagAlts(ResourceLocation tagLoc, List<IngredientAlternative> alts) {
        runtimeBlockTagAlts.put(tagLoc, alts);
    }

    public List<IngredientAlternative> getJsonItemTagAlts(String normTag) {
        return jsonItemTagAlts.get(normTag);
    }

    public void putJsonItemTagAlts(String normTag, List<IngredientAlternative> alts) {
        jsonItemTagAlts.put(normTag, alts);
    }

    public List<IngredientAlternative> getJsonBlockTagAlts(String normTag) {
        return jsonBlockTagAlts.get(normTag);
    }

    public void putJsonBlockTagAlts(String normTag, List<IngredientAlternative> alts) {
        jsonBlockTagAlts.put(normTag, alts);
    }

    public List<IngredientAlternative> getFluidTagAlts(String normTag) {
        return fluidTagAlts.get(normTag);
    }

    public void putFluidTagAlts(String normTag, List<IngredientAlternative> alts) {
        fluidTagAlts.put(normTag, alts);
    }

    public List<IngredientAlternative> getChemicalTagAlts(String normTag) {
        return chemicalTagAlts.get(normTag);
    }

    public void putChemicalTagAlts(String normTag, List<IngredientAlternative> alts) {
        chemicalTagAlts.put(normTag, alts);
    }

    public ResourceLocation getCachedRecipeTypeKey(RecipeType<?> type) {
        return recipeTypeKeyCache.get(type);
    }

    public boolean hasCachedRecipeTypeKey(RecipeType<?> type) {
        return recipeTypeKeyCache.containsKey(type);
    }

    public void putCachedRecipeTypeKey(RecipeType<?> type, ResourceLocation key) {
        recipeTypeKeyCache.put(type, key);
    }

    public String getCachedRecipeTypeId(RecipeType<?> type) {
        return recipeTypeIdCache.get(type);
    }

    public void putCachedRecipeTypeId(RecipeType<?> type, String recipeTypeId) {
        recipeTypeIdCache.put(type, recipeTypeId);
    }

    public String getCachedSerializerId(RecipeSerializer<?> serializer) {
        return serializerIdCache.get(serializer);
    }

    public void putCachedSerializerId(RecipeSerializer<?> serializer, String serializerId) {
        serializerIdCache.put(serializer, serializerId);
    }

    public void recordTagAlternativeRegistryScan() {
        tagAlternativeRegistryScans++;
    }

    public void recordTagAlternativeCacheHit() {
        tagAlternativeCacheHits++;
    }

    public void recordPlainStackFastPathHit() {
        plainStackFastPathHits++;
    }

    public void recordBoundJsonZeroCopyHit() {
        boundJsonZeroCopyHits++;
    }

    public void recordBoundJsonDeepCopyCall() {
        boundJsonDeepCopyCalls++;
    }

    public void recordTrustedDisplayNameFastHit() {
        trustedDisplayNameFastHits++;
    }

    public void recordProvenanceUniquePackSanitized() {
        provenanceUniquePacksSanitized++;
    }

    public void recordItemMetaCacheHit() {
        itemMetaCacheHits++;
    }

    public void recordItemMetaCacheMiss() {
        itemMetaCacheMisses++;
    }

    public void recordImmutablePackCacheHit() {
        immutablePackCacheHits++;
    }

    public void recordImmutablePackCacheStore() {
        immutablePackCacheStores++;
    }

    public void recordSliceExecuted() {
        slicesExecuted++;
    }

    public CaptureWorkStats snapshotStats() {
        return new CaptureWorkStats(
                machineConfigProbeCalls,
                tagAlternativeRegistryScans,
                tagAlternativeCacheHits,
                plainStackFastPathHits,
                boundJsonZeroCopyHits,
                boundJsonDeepCopyCalls,
                trustedDisplayNameFastHits,
                provenanceUniquePacksSanitized,
                itemMetaCacheHits,
                itemMetaCacheMisses,
                immutablePackCacheHits,
                immutablePackCacheStores,
                slicesExecuted);
    }
}
