package com.aria.companion.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.mods.MachineRuleConfigSnapshot;
import com.aria.companion.game.recipe.mods.ModRecipeInterpreters;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Deterministic work-counting regression tests for Step 2 Fix #1 ({@code P0a}: single-pass
 * registry/recipe capture optimizations) and Fix #2 ({@code P0b}: tick-spread
 * {@code IncrementalCaptureSession} + conservative cross-reload immutable-pack cache).
 *
 * <p>Contains ZERO wall-clock assertions; verifies bounded work units, cache reuse, and strict
 * semantic equivalence with synchronous capture.
 */
class CaptureWorkCountingRegressionTest {

    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        bindDefaultTestTags();
    }

    private static void bindDefaultTestTags() {
        Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
        BuiltInRegistries.ITEM.getTags().forEach(pair ->
                tags.put(pair.getFirst(), pair.getSecond().stream().toList()));
        tags.put(
                ItemTags.PLANKS,
                List.of(
                        holderOf(Items.OAK_PLANKS),
                        holderOf(Items.BIRCH_PLANKS),
                        holderOf(Items.SPRUCE_PLANKS)));
        tags.put(
                ItemTags.COALS,
                List.of(holderOf(Items.COAL), holderOf(Items.CHARCOAL)));
        BuiltInRegistries.ITEM.bindTags(tags);
    }

    private static Holder<Item> holderOf(Item item) {
        return BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(item)).orElseThrow();
    }

    @Test
    void p0aSinglePassCaptureHoistsConfigProbesDeduplicatesTagsAndPacks() throws Exception {
        PerfReflectionSupport.clearCaptureCachesIfPresent();

        int recipeCount = 40;
        PackResources vanillaPack = new StubPackResources(new PackLocationInfo(
                "vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));
        List<RecipeHolder<?>> holders = buildPlankTagRecipes(recipeCount, Items.STICK);
        ResourceManager resourceManager = buildResourceManager(holders, vanillaPack, null, null);
        RecipeManager recipeManager = new RecipeManager(registries);
        recipeManager.replaceRecipes(holders);

        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                recipeManager, registries, resourceManager, 101L);

        assertEquals(recipeCount, capture.loadedRecipes().size());
        assertTrue(capture.complete());

        // 1. Verify P0a CaptureWorkStats work counts on a single cold pass
        Object stats = PerfReflectionSupport.invokeZeroArg(
                RuntimeRegistryAndRecipeCapture.class, "lastCaptureWorkStats", "P0a");
        assertNotNull(stats);

        int uniquePacksSanitized = PerfReflectionSupport.invokeInt(stats, "provenanceUniquePacksSanitized", "P0a");
        int tagRegistryScans = PerfReflectionSupport.invokeInt(stats, "tagAlternativeRegistryScans", "P0a");
        int tagCacheHits = PerfReflectionSupport.invokeInt(stats, "tagAlternativeCacheHits", "P0a");
        int plainStackHits = PerfReflectionSupport.invokeInt(stats, "plainStackFastPathHits", "P0a");
        int configProbes = PerfReflectionSupport.invokeInt(stats, "machineConfigProbeCalls", "P0a");

        assertTrue(
                uniquePacksSanitized <= 1,
                "P0a regression: 40 recipes from 1 pack sanitized provenance " + uniquePacksSanitized + " times (expected <= 1)");
        assertTrue(
                tagRegistryScans <= 1,
                "P0a regression: 40 recipes sharing #minecraft:planks scanned tag registry " + tagRegistryScans + " times (expected <= 1)");
        assertTrue(
                tagCacheHits >= recipeCount - 1,
                "P0a regression: expected >= " + (recipeCount - 1) + " per-capture tag-alternative cache hits, got " + tagCacheHits);
        assertTrue(
                plainStackHits >= recipeCount,
                "P0a regression: expected >= " + recipeCount + " plain-stack zero-alloc fast-path hits, got " + plainStackHits);
        assertTrue(
                configProbes <= 2,
                "P0a regression: machineConfigProbeCalls=" + configProbes + " (expected <= 2)");

        // 2. Verify P0a hoisted ModMachineConfigProbe inside a single RecipeCaptureContext across 25 Create recipes
        Class<?> ctxClass = Class.forName("com.aria.companion.game.recipe.RecipeCaptureContext");
        Constructor<?> ctor = ctxClass.getConstructor(HolderLookup.Provider.class, Map.class);
        Object ctx = ctor.newInstance(registries, Map.of("minecraft:iron_ingot", "Iron Ingot"));
        Method enterMethod = ctxClass.getMethod("enter");
        AtomicInteger supplierCalls = new AtomicInteger(0);
        Method getOrCaptureCreate = ctxClass.getMethod("getOrCaptureCreateConfig", Supplier.class);
        try (AutoCloseable ignored = (AutoCloseable) enterMethod.invoke(ctx)) {
            for (int i = 0; i < 25; i++) {
                JsonObject createJson = new JsonObject();
                createJson.addProperty("type", "create:mixing");
                createJson.addProperty("heat_requirement", "heated");
                JsonArray ings = new JsonArray();
                JsonObject ing = new JsonObject();
                ing.addProperty("item", "minecraft:iron_ingot");
                ings.add(ing);
                createJson.add("ingredients", ings);
                JsonArray res = new JsonArray();
                JsonObject out = new JsonObject();
                out.addProperty("id", "minecraft:iron_ingot");
                out.addProperty("count", 1);
                res.add(out);
                createJson.add("results", res);

                EncodedRecipeEnvelope env = new EncodedRecipeEnvelope(
                        "create:perf_mix_" + i,
                        "create",
                        "create:mixing",
                        "create:mixing",
                        false,
                        false,
                        false,
                        true,
                        createJson,
                        false,
                        "");
                ModRecipeInterpreters.interpret(env, null, registries, Map.of("minecraft:iron_ingot", "Iron Ingot"));
                getOrCaptureCreate.invoke(ctx, (Supplier<MachineRuleConfigSnapshot>) () -> {
                    supplierCalls.incrementAndGet();
                    return MachineRuleConfigSnapshot.defaults();
                });
            }
        }
        Object ctxStats = PerfReflectionSupport.invokeZeroArg(ctx, "snapshotStats", "P0a");
        int hoistedProbes = PerfReflectionSupport.invokeInt(ctxStats, "machineConfigProbeCalls", "P0a");
        assertEquals(
                1,
                hoistedProbes,
                "P0a regression: 25 Create recipes inside one RecipeCaptureContext probed config " + hoistedProbes + " times (expected 1)");
        assertEquals(0, supplierCalls.get(), "P0a regression: cached Create config snapshot was recomputed");

        // 3. Verify P0a zero-copy fast path in BoundedRecipeCodecExtractor.encode
        //    (isObjectWithinBounds -> boundJsonZeroCopyHits >= 1, boundJsonDeepCopyCalls == 0)
        PerfReflectionSupport.clearCaptureCachesIfPresent();
        Object codecCtx = ctor.newInstance(registries, Map.of("minecraft:stick", "Stick"));
        try (AutoCloseable ignored = (AutoCloseable) enterMethod.invoke(codecCtx)) {
            NonNullList<Ingredient> ings = NonNullList.create();
            ings.add(Ingredient.of(ItemTags.PLANKS));
            ShapelessRecipe recipe = new ShapelessRecipe(
                    "", CraftingBookCategory.MISC, new ItemStack(Items.STICK, 4), ings);
            RecipeHolder<ShapelessRecipe> holder = new RecipeHolder<>(
                    ResourceLocation.parse("minecraft:perf_zero_copy_stick"), recipe);
            EncodedRecipeEnvelope encoded = BoundedRecipeCodecExtractor.encode(holder, registries);
            assertTrue(encoded.codecEncoded());
            assertFalse(encoded.payloadTruncated());
            assertNotNull(encoded.encodedJson());
        }
        Object codecStats = PerfReflectionSupport.invokeZeroArg(codecCtx, "snapshotStats", "P0a");
        int zeroCopyHits = PerfReflectionSupport.invokeInt(codecStats, "boundJsonZeroCopyHits", "P0a");
        int deepCopyCalls = PerfReflectionSupport.invokeInt(codecStats, "boundJsonDeepCopyCalls", "P0a");
        assertTrue(
                zeroCopyHits >= 1,
                "P0a regression: in-bounds encoded recipe JSON had boundJsonZeroCopyHits=" + zeroCopyHits + " (expected >= 1)");
        assertEquals(
                0,
                deepCopyCalls,
                "P0a regression: in-bounds encoded recipe JSON triggered " + deepCopyCalls + " deep copies (expected 0)");
    }

    @Test
    void p0bIncrementalCaptureBoundsWorkUnitsPerSliceAndMatchesSyncCapture() {
        PerfReflectionSupport.clearCaptureCachesIfPresent();

        int recipeCount = 45;
        int maxWorkUnitsPerSlice = 10;
        PackResources vanillaPack = new StubPackResources(new PackLocationInfo(
                "vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));
        List<RecipeHolder<?>> holders = buildPlankTagRecipes(recipeCount, Items.STICK);
        ResourceManager resourceManager = buildResourceManager(holders, vanillaPack, null, null);
        RecipeManager recipeManager = new RecipeManager(registries);
        recipeManager.replaceRecipes(holders);

        // Step incrementally using Long.MAX_VALUE time budget so slicing is 100% deterministic by maxWorkUnits.
        Object session = PerfReflectionSupport.invokeMethod(
                RuntimeRegistryAndRecipeCapture.class,
                "startIncrementalCaptureFrom",
                new Class<?>[] {RecipeManager.class, HolderLookup.Provider.class, ResourceManager.class, long.class},
                new Object[] {recipeManager, registries, resourceManager, 202L},
                "P0b");
        assertNotNull(session);

        int totalSlices = 0;
        int recipeBatchSlices = 0;
        int totalRecipesStepped = 0;
        RuntimeKnowledgeCapture incrementalCapture = null;

        while (true) {
            Object slice = PerfReflectionSupport.invokeMethod(
                    session,
                    "step",
                    new Class<?>[] {long.class, int.class},
                    new Object[] {Long.MAX_VALUE, maxWorkUnitsPerSlice},
                    "P0b");
            totalSlices++;
            String phase = String.valueOf(PerfReflectionSupport.invokeZeroArg(slice, "phase", "P0b"));
            int workUnits = PerfReflectionSupport.invokeInt(slice, "workUnitsProcessed", "P0b");
            int recipesProcessed = PerfReflectionSupport.invokeInt(slice, "recipesProcessed", "P0b");
            boolean done = PerfReflectionSupport.invokeBoolean(slice, "done", "P0b");

            if ("RECIPES_BATCH".equals(phase)) {
                recipeBatchSlices++;
                totalRecipesStepped += recipesProcessed;
                assertTrue(
                        recipesProcessed <= maxWorkUnitsPerSlice,
                        "P0b regression: RECIPES_BATCH slice processed " + recipesProcessed
                                + " recipes > maxWorkUnits=" + maxWorkUnitsPerSlice);
                assertTrue(
                        workUnits <= maxWorkUnitsPerSlice,
                        "P0b regression: RECIPES_BATCH slice processed " + workUnits
                                + " workUnits > maxWorkUnits=" + maxWorkUnitsPerSlice);
            }
            if (done) {
                incrementalCapture = (RuntimeKnowledgeCapture) PerfReflectionSupport.invokeZeroArg(slice, "capture", "P0b");
                break;
            }
            assertTrue(totalSlices < 5000, "P0b regression: IncrementalCaptureSession failed to converge");
        }

        assertNotNull(incrementalCapture);
        assertTrue(totalSlices > 1, "P0b regression: capture completed in 1 slice instead of spreading across slices");
        assertTrue(
                recipeBatchSlices >= 5,
                "P0b regression: expected >= 5 RECIPES_BATCH slices for 45 recipes @ 10/slice, got " + recipeBatchSlices);
        assertEquals(recipeCount, totalRecipesStepped);

        // Compare byte/semantic equivalence against synchronous captureFrom (ignoring capturedAtMs wall clock)
        PerfReflectionSupport.clearCaptureCachesIfPresent();
        RuntimeKnowledgeCapture syncCapture = RuntimeRegistryAndRecipeCapture.captureFrom(
                recipeManager, registries, resourceManager, 202L);

        assertEquals(syncCapture.generation(), incrementalCapture.generation());
        assertEquals(syncCapture.complete(), incrementalCapture.complete());
        assertEquals(syncCapture.unknownReasons(), incrementalCapture.unknownReasons());
        assertEquals(syncCapture.unsupportedCategories(), incrementalCapture.unsupportedCategories());
        assertEquals(syncCapture.registeredItems(), incrementalCapture.registeredItems());
        assertEquals(syncCapture.tagToItemIds(), incrementalCapture.tagToItemIds());
        assertEquals(syncCapture.loadedRecipes(), incrementalCapture.loadedRecipes());

        // Verify generation superseding / cancel stops work cleanly
        Object cancelledSession = PerfReflectionSupport.invokeMethod(
                RuntimeRegistryAndRecipeCapture.class,
                "startIncrementalCaptureFrom",
                new Class<?>[] {RecipeManager.class, HolderLookup.Provider.class, ResourceManager.class, long.class},
                new Object[] {recipeManager, registries, resourceManager, 203L},
                "P0b");
        PerfReflectionSupport.invokeZeroArg(cancelledSession, "cancel", "P0b");
        assertTrue(PerfReflectionSupport.invokeBoolean(cancelledSession, "isCancelled", "P0b"));
        Object cancelledSlice = PerfReflectionSupport.invokeMethod(
                cancelledSession,
                "step",
                new Class<?>[] {long.class, int.class},
                new Object[] {Long.MAX_VALUE, maxWorkUnitsPerSlice},
                "P0b");
        assertEquals(0, PerfReflectionSupport.invokeInt(cancelledSlice, "workUnitsProcessed", "P0b"));
        assertTrue(PerfReflectionSupport.invokeBoolean(cancelledSlice, "done", "P0b"));
    }

    @Test
    void p0bCrossReloadImmutablePackCacheHitsUnchangedAndInvalidatesOnOverrideOrTagChange() {
        PerfReflectionSupport.clearCaptureCachesIfPresent();
        try {
            int recipeCount = 30;
            PackResources vanillaPack = new StubPackResources(new PackLocationInfo(
                    "vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));

            // Reload #1: fresh RecipeManager + fresh Recipe objects from immutable vanilla pack
            List<RecipeHolder<?>> holders1 = buildPlankTagRecipes(recipeCount, Items.STICK);
            ResourceManager rm1 = buildResourceManager(holders1, vanillaPack, null, null);
            RecipeManager manager1 = new RecipeManager(registries);
            manager1.replaceRecipes(holders1);

            RuntimeKnowledgeCapture cap1 = RuntimeRegistryAndRecipeCapture.captureFrom(manager1, registries, rm1, 301L);
            assertEquals(recipeCount, cap1.loadedRecipes().size());
            Object stats1 = PerfReflectionSupport.invokeZeroArg(
                    RuntimeRegistryAndRecipeCapture.class, "lastCaptureWorkStats", "P0b");
            int stores1 = PerfReflectionSupport.invokeInt(stats1, "immutablePackCacheStores", "P0b");
            assertEquals(
                    recipeCount,
                    stores1,
                    "P0b regression: expected " + recipeCount + " immutable-pack cache stores on cold capture, got " + stores1);

            // Reload #2: brand-new RecipeManager & brand-new Recipe<?> instances (simulating real /reload!)
            List<RecipeHolder<?>> holders2 = buildPlankTagRecipes(recipeCount, Items.STICK);
            ResourceManager rm2 = buildResourceManager(holders2, vanillaPack, null, null);
            RecipeManager manager2 = new RecipeManager(registries);
            manager2.replaceRecipes(holders2);

            RuntimeKnowledgeCapture cap2 = RuntimeRegistryAndRecipeCapture.captureFrom(manager2, registries, rm2, 302L);
            assertEquals(cap1.loadedRecipes(), cap2.loadedRecipes());
            Object stats2 = PerfReflectionSupport.invokeZeroArg(
                    RuntimeRegistryAndRecipeCapture.class, "lastCaptureWorkStats", "P0b");
            int hits2 = PerfReflectionSupport.invokeInt(stats2, "immutablePackCacheHits", "P0b");
            assertEquals(
                    recipeCount,
                    hits2,
                    "P0b regression: expected " + recipeCount + " cross-reload immutable-pack cache hits, got " + hits2);

            // Reload #3: external datapack overrides recipe_000 (output changed STICK -> TORCH, packCount=2)
            PackResources datapack = new StubPackResources(new PackLocationInfo(
                    "file/custom_dp", Component.literal("Custom DP"), PackSource.WORLD, Optional.empty()));
            List<RecipeHolder<?>> holders3 = buildPlankTagRecipes(recipeCount, Items.STICK);
            ResourceLocation overrideId = ResourceLocation.parse("minecraft:perf_plank_recipe_000");
            NonNullList<Ingredient> overrideIngs = NonNullList.create();
            overrideIngs.add(Ingredient.of(ItemTags.PLANKS));
            holders3.set(
                    0,
                    new RecipeHolder<>(
                            overrideId,
                            new ShapelessRecipe(
                                    "", CraftingBookCategory.MISC, new ItemStack(Items.TORCH, 2), overrideIngs)));
            ResourceManager rm3 = buildResourceManager(holders3, vanillaPack, overrideId, datapack);
            RecipeManager manager3 = new RecipeManager(registries);
            manager3.replaceRecipes(holders3);

            RuntimeKnowledgeCapture cap3 = RuntimeRegistryAndRecipeCapture.captureFrom(manager3, registries, rm3, 303L);
            RecipeRecord overridden = cap3.loadedRecipes().stream()
                    .filter(r -> r.recipeId().equals("minecraft:perf_plank_recipe_000"))
                    .findFirst()
                    .orElseThrow();
            assertEquals("minecraft:torch", overridden.outputs().get(0).itemId());
            assertEquals(2, overridden.outputs().get(0).count());
            assertTrue(overridden.datapackModifiedOrAdded());
            assertTrue(overridden.overridesVanilla());
            Object stats3 = PerfReflectionSupport.invokeZeroArg(
                    RuntimeRegistryAndRecipeCapture.class, "lastCaptureWorkStats", "P0b");
            assertEquals(
                    recipeCount - 1,
                    PerfReflectionSupport.invokeInt(stats3, "immutablePackCacheHits", "P0b"),
                    "P0b regression: overridden recipe must NOT hit immutable-pack cache while unchanged 29 recipes do");

            // Reload #4: mutate bound #minecraft:planks tag (add JUNGLE_PLANKS) -> ALL plank-tag recipes must miss cache!
            Map<TagKey<Item>, List<Holder<Item>>> mutatedTags = new LinkedHashMap<>();
            BuiltInRegistries.ITEM.getTags().forEach(pair ->
                    mutatedTags.put(pair.getFirst(), pair.getSecond().stream().toList()));
            mutatedTags.put(
                    ItemTags.PLANKS,
                    List.of(
                            holderOf(Items.OAK_PLANKS),
                            holderOf(Items.BIRCH_PLANKS),
                            holderOf(Items.SPRUCE_PLANKS),
                            holderOf(Items.JUNGLE_PLANKS)));
            BuiltInRegistries.ITEM.bindTags(mutatedTags);

            List<RecipeHolder<?>> holders4 = buildPlankTagRecipes(recipeCount, Items.STICK);
            ResourceManager rm4 = buildResourceManager(holders4, vanillaPack, null, null);
            RecipeManager manager4 = new RecipeManager(registries);
            manager4.replaceRecipes(holders4);

            RuntimeKnowledgeCapture cap4 = RuntimeRegistryAndRecipeCapture.captureFrom(manager4, registries, rm4, 304L);
            assertTrue(cap4.tagToItemIds().get("minecraft:planks").contains("minecraft:jungle_planks"));
            RecipeRecord refreshed = cap4.loadedRecipes().get(0);
            assertTrue(
                    refreshed.inputs().get(0).alternatives().stream()
                            .anyMatch(a -> "minecraft:jungle_planks".equals(a.itemId())),
                    "P0b safety regression: tag mutation must invalidate consulted-tag immutable-pack cache entries");
            Object stats4 = PerfReflectionSupport.invokeZeroArg(
                    RuntimeRegistryAndRecipeCapture.class, "lastCaptureWorkStats", "P0b");
            assertEquals(
                    0,
                    PerfReflectionSupport.invokeInt(stats4, "immutablePackCacheHits", "P0b"),
                    "P0b safety regression: tag-mutated recipes must have 0 stale immutable-pack cache hits");
        } finally {
            bindDefaultTestTags();
            PerfReflectionSupport.clearCaptureCachesIfPresent();
        }
    }

    private static List<RecipeHolder<?>> buildPlankTagRecipes(int count, Item outputItem) {
        List<RecipeHolder<?>> holders = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            NonNullList<Ingredient> ings = NonNullList.create();
            ings.add(Ingredient.of(ItemTags.PLANKS));
            ResourceLocation id = ResourceLocation.parse(String.format("minecraft:perf_plank_recipe_%03d", i));
            holders.add(new RecipeHolder<>(
                    id,
                    new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(outputItem, 1), ings)));
        }
        return holders;
    }

    private static ResourceManager buildResourceManager(
            List<RecipeHolder<?>> holders,
            PackResources basePack,
            ResourceLocation overrideRecipeId,
            PackResources overridePack) {
        Map<ResourceLocation, List<Resource>> stacks = new LinkedHashMap<>();
        IoSupplier<InputStream> emptyJson = () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8));
        for (RecipeHolder<?> holder : holders) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(
                    holder.id().getNamespace(), "recipe/" + holder.id().getPath() + ".json");
            List<Resource> stack = new ArrayList<>();
            stack.add(new Resource(basePack, emptyJson));
            if (overrideRecipeId != null && overridePack != null && overrideRecipeId.equals(holder.id())) {
                stack.add(new Resource(overridePack, emptyJson));
            }
            stacks.put(loc, stack);
        }
        return new StubResourceManager(stacks);
    }

    private static final class StubPackResources implements PackResources {
        private final PackLocationInfo info;

        StubPackResources(PackLocationInfo info) {
            this.info = info;
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
            return null;
        }

        @Override
        public void listResources(PackType type, String namespace, String path, ResourceOutput out) {}

        @Override
        public Set<String> getNamespaces(PackType type) {
            return Set.of();
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionSerializer<T> deserializer) {
            return null;
        }

        @Override
        public PackLocationInfo location() {
            return info;
        }

        @Override
        public void close() {}
    }

    private static final class StubResourceManager implements ResourceManager {
        private final Map<ResourceLocation, List<Resource>> stacks;

        StubResourceManager(Map<ResourceLocation, List<Resource>> stacks) {
            this.stacks = stacks;
        }

        @Override
        public Set<String> getNamespaces() {
            return Set.of();
        }

        @Override
        public List<Resource> getResourceStack(ResourceLocation location) {
            return stacks.getOrDefault(location, List.of());
        }

        @Override
        public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(
                String path, Predicate<ResourceLocation> filter) {
            Map<ResourceLocation, List<Resource>> filtered = new LinkedHashMap<>();
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                if (entry.getKey().getPath().startsWith(path + "/") && filter.test(entry.getKey())) {
                    filtered.put(entry.getKey(), entry.getValue());
                }
            }
            return filtered;
        }

        @Override
        public Stream<PackResources> listPacks() {
            return Stream.empty();
        }

        @Override
        public Optional<Resource> getResource(ResourceLocation location) {
            List<Resource> s = stacks.get(location);
            return (s == null || s.isEmpty()) ? Optional.empty() : Optional.of(s.get(s.size() - 1));
        }
    }
}
