package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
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
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Deterministic unit regression tests for Team H lead-review surgical fixes in capture and
 * server-stopping lifecycle: P1-1a ({@link SmeltingRecipe} cookingTime), P1-1b
 * ({@link SmithingTransformRecipe}), P1-1c (recipe-script mod / virtual pack bypass + non-vanilla
 * shallow signature), P1-2 ({@link GameEventCapture} {@code onServerStopping} incremental session
 * cancellation), and P2-2 ({@code ItemMetaCache} language switch).
 *
 * <p>Contains ZERO wall-clock assertions.
 */
class CaptureLeadReviewRegressionTest {

    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (BuiltInRegistries.ITEM.getTag(ItemTags.PLANKS).map(hs -> hs.size() == 0).orElse(true)) {
            Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
            BuiltInRegistries.ITEM.getTags().forEach(pair ->
                    tags.put(pair.getFirst(), pair.getSecond().stream().toList()));
            tags.put(
                    ItemTags.PLANKS,
                    List.of(
                            holderOf(Items.OAK_PLANKS),
                            holderOf(Items.BIRCH_PLANKS),
                            holderOf(Items.SPRUCE_PLANKS)));
            BuiltInRegistries.ITEM.bindTags(tags);
        }
    }

    private static Holder<Item> holderOf(Item item) {
        return BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(item)).orElseThrow();
    }

    @Test
    void p1_1a_smeltingRecipeCookingTimeChangeInvalidatesImmutablePackCache() throws Exception {
        clearAllCaptureCaches();
        try {
            PackResources vanillaPack = vanillaPack();
            ResourceLocation recipeId = ResourceLocation.parse("minecraft:lead_review_iron_smelt");

            // Capture #1: cookingTime = 200
            SmeltingRecipe smelt200 = new SmeltingRecipe(
                    "",
                    CookingBookCategory.MISC,
                    Ingredient.of(Items.RAW_IRON),
                    new ItemStack(Items.IRON_INGOT, 1),
                    0.7F,
                    200);
            List<RecipeHolder<?>> holders1 = List.of(new RecipeHolder<>(recipeId, smelt200));
            RecipeManager mgr1 = new RecipeManager(registries);
            mgr1.replaceRecipes(holders1);
            ResourceManager rm1 = singlePackResourceManager(holders1, vanillaPack, List.of(vanillaPack));

            RuntimeKnowledgeCapture cap1 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr1, registries, rm1, 1001L, List.of());
            RecipeRecord rec1 = findRecipe(cap1, "minecraft:lead_review_iron_smelt");
            assertEquals(200, rec1.processMetadata().processingTimeTicks());
            assertEquals(
                    1,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheStores(),
                    "Cold capture should store smelting recipe in immutable-pack cache");

            // Capture #2: brand-new SmeltingRecipe with cookingTime = 400 (same registries & provenance)
            SmeltingRecipe smelt400 = new SmeltingRecipe(
                    "",
                    CookingBookCategory.MISC,
                    Ingredient.of(Items.RAW_IRON),
                    new ItemStack(Items.IRON_INGOT, 1),
                    0.7F,
                    400);
            List<RecipeHolder<?>> holders2 = List.of(new RecipeHolder<>(recipeId, smelt400));
            RecipeManager mgr2 = new RecipeManager(registries);
            mgr2.replaceRecipes(holders2);
            ResourceManager rm2 = singlePackResourceManager(holders2, vanillaPack, List.of(vanillaPack));

            RuntimeKnowledgeCapture cap2 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr2, registries, rm2, 1002L, List.of());
            RecipeRecord rec2 = findRecipe(cap2, "minecraft:lead_review_iron_smelt");
            assertEquals(
                    400,
                    rec2.processMetadata().processingTimeTicks(),
                    "P1-1a regression: cookingTime change 200 -> 400 must not return stale cached record");
            assertEquals(
                    0,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits(),
                    "P1-1a regression: cookingTime mismatch must produce 0 immutable-pack cache hits");

            // Capture #3: unchanged cookingTime = 400 should now hit immutable-pack cache cleanly
            SmeltingRecipe smelt400Reload = new SmeltingRecipe(
                    "",
                    CookingBookCategory.MISC,
                    Ingredient.of(Items.RAW_IRON),
                    new ItemStack(Items.IRON_INGOT, 1),
                    0.7F,
                    400);
            List<RecipeHolder<?>> holders3 = List.of(new RecipeHolder<>(recipeId, smelt400Reload));
            RecipeManager mgr3 = new RecipeManager(registries);
            mgr3.replaceRecipes(holders3);
            ResourceManager rm3 = singlePackResourceManager(holders3, vanillaPack, List.of(vanillaPack));

            RuntimeKnowledgeCapture cap3 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr3, registries, rm3, 1003L, List.of());
            RecipeRecord rec3 = findRecipe(cap3, "minecraft:lead_review_iron_smelt");
            assertEquals(400, rec3.processMetadata().processingTimeTicks());
            assertEquals(
                    1,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits(),
                    "Unchanged cookingTime across reload should hit immutable-pack cache");
        } finally {
            clearAllCaptureCaches();
        }
    }

    @Test
    void p1_1b_smithingTransformRecipeAlwaysRefreshesAcrossReload() throws Exception {
        clearAllCaptureCaches();
        try {
            PackResources vanillaPack = vanillaPack();
            ResourceLocation recipeId = ResourceLocation.parse("minecraft:lead_review_smithing_upgrade");

            // Capture #1: diamond sword + netherite ingot -> netherite sword
            SmithingTransformRecipe smithing1 = new SmithingTransformRecipe(
                    Ingredient.of(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE),
                    Ingredient.of(Items.DIAMOND_SWORD),
                    Ingredient.of(Items.NETHERITE_INGOT),
                    new ItemStack(Items.NETHERITE_SWORD, 1));
            List<RecipeHolder<?>> holders1 = List.of(new RecipeHolder<>(recipeId, smithing1));
            RecipeManager mgr1 = new RecipeManager(registries);
            mgr1.replaceRecipes(holders1);
            ResourceManager rm1 = singlePackResourceManager(holders1, vanillaPack, List.of(vanillaPack));

            RuntimeKnowledgeCapture cap1 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr1, registries, rm1, 2001L, List.of());
            RecipeRecord rec1 = findRecipe(cap1, "minecraft:lead_review_smithing_upgrade");
            assertEquals("minecraft:netherite_sword", rec1.outputs().get(0).itemId());
            assertTrue(hasInputAlternative(rec1, "minecraft:netherite_ingot"));
            assertEquals(
                    0,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheStores(),
                    "P1-1b regression: SmithingTransformRecipe must not be stored in immutable-pack cache");

            // Capture #2: modified SmithingTransformRecipe (same ID, registries & immutable vanilla provenance)
            SmithingTransformRecipe smithing2 = new SmithingTransformRecipe(
                    Ingredient.of(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE),
                    Ingredient.of(Items.DIAMOND_PICKAXE),
                    Ingredient.of(Items.GOLD_INGOT),
                    new ItemStack(Items.NETHERITE_PICKAXE, 1));
            List<RecipeHolder<?>> holders2 = List.of(new RecipeHolder<>(recipeId, smithing2));
            RecipeManager mgr2 = new RecipeManager(registries);
            mgr2.replaceRecipes(holders2);
            ResourceManager rm2 = singlePackResourceManager(holders2, vanillaPack, List.of(vanillaPack));

            RuntimeKnowledgeCapture cap2 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr2, registries, rm2, 2002L, List.of());
            RecipeRecord rec2 = findRecipe(cap2, "minecraft:lead_review_smithing_upgrade");
            assertEquals(
                    "minecraft:netherite_pickaxe",
                    rec2.outputs().get(0).itemId(),
                    "P1-1b regression: modified SmithingTransformRecipe output must be captured cleanly");
            assertTrue(
                    hasInputAlternative(rec2, "minecraft:diamond_pickaxe"),
                    "P1-1b regression: modified SmithingTransformRecipe base ingredient must be captured");
            assertTrue(
                    hasInputAlternative(rec2, "minecraft:gold_ingot"),
                    "P1-1b regression: modified SmithingTransformRecipe addition ingredient must be captured");
            assertEquals(0, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits());
        } finally {
            clearAllCaptureCaches();
        }
    }

    @Test
    void p1_1c_recipeScriptModAndVirtualPackBypassUnvalidatedCacheAndNonVanillaShallowSigDetectsMutation()
            throws Exception {
        clearAllCaptureCaches();
        try {
            // 1. Direct detector predicates (no false positives on standard NeoForge / Create built-in packs)
            InstalledModMetadata createMod = InstalledModMetadata.minimal(
                    "create", "Create", "6.0.0", "1.21.1", "neoforge", true);
            InstalledModMetadata kubejsMod = InstalledModMetadata.minimal(
                    "kubejs", "KubeJS", "2101.7.0", "1.21.1", "neoforge", true);
            InstalledModMetadata craftTweakerMod = InstalledModMetadata.minimal(
                    "CraftTweaker", "CraftTweaker", "21.0.0", "1.21.1", "neoforge", true);

            assertFalse(RuntimeRegistryAndRecipeCapture.hasRecipeMutatorMod(List.of(createMod)));
            assertTrue(RuntimeRegistryAndRecipeCapture.hasRecipeMutatorMod(List.of(createMod, kubejsMod)));
            assertTrue(RuntimeRegistryAndRecipeCapture.hasRecipeMutatorMod(List.of(craftTweakerMod)));

            PackResources vanilla = vanillaPack();
            PackResources modCreate = modPack("mod/create", "Create");
            PackResources modData = new StubPackResources(new PackLocationInfo(
                    "mod_data", Component.literal("Mod Data"), PackSource.DEFAULT, Optional.empty()));
            PackResources createDynamic = new StubPackResources(new PackLocationInfo(
                    "create:dynamic_data", Component.literal("Create Dynamic"), PackSource.BUILT_IN, Optional.empty()));
            PackResources kubejsPack = new StubPackResources(new PackLocationInfo(
                    "kubejs:data", Component.literal("KubeJS Data"), PackSource.BUILT_IN, Optional.empty()));
            PackResources virtualScriptPack = new StubPackResources(new PackLocationInfo(
                    "virtual/custom_scripts", Component.literal("Virtual Scripts"), PackSource.DEFAULT, Optional.empty()));

            assertFalse(RuntimeRegistryAndRecipeCapture.hasVirtualScriptPack(
                    List.of(vanilla, modCreate, modData, createDynamic)));
            assertTrue(RuntimeRegistryAndRecipeCapture.hasVirtualScriptPack(List.of(vanilla, kubejsPack)));
            assertTrue(RuntimeRegistryAndRecipeCapture.hasVirtualScriptPack(List.of(vanilla, modCreate, virtualScriptPack)));

            // 2. KubeJS / CraftTweaker present: modded Recipe<?> with patched components (shallowVanillaSig == null)
            //    changes in memory under single-pack mod:create provenance -> MUST NOT serve stale cached record!
            RecipeType<Recipe<RecipeInput>> mixingType = RecipeType.simple(ResourceLocation.parse("create:mixing"));
            ResourceLocation scriptedId = ResourceLocation.parse("create:mixing/scripted_elixir");

            ItemStack healingPotion = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
            ItemStack poisonPotion = PotionContents.createItemStack(Items.POTION, Potions.POISON);

            // First: KubeJS active from cold start -> neither stores nor hits unvalidated cache
            List<RecipeHolder<?>> kubeHolders1 = List.of(new RecipeHolder<>(
                    scriptedId,
                    new TestModdedRecipe(
                            mixingType,
                            NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT)),
                            healingPotion)));
            RecipeManager kubeMgr1 = new RecipeManager(registries);
            kubeMgr1.replaceRecipes(kubeHolders1);
            ResourceManager kubeRm1 = singlePackResourceManager(kubeHolders1, modCreate, List.of(vanilla, modCreate));

            RuntimeKnowledgeCapture kubeCap1 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    kubeMgr1, registries, kubeRm1, 3001L, List.of(createMod, kubejsMod));
            RecipeRecord kubeRec1 = findRecipe(kubeCap1, "create:mixing/scripted_elixir");
            assertTrue(String.valueOf(kubeRec1.outputs().get(0).components()).contains("strong_healing"));
            assertEquals(
                    0,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheStores(),
                    "P1-1c regression: kubejs mode must not store unvalidated non-vanilla entry");

            List<RecipeHolder<?>> kubeHolders2 = List.of(new RecipeHolder<>(
                    scriptedId,
                    new TestModdedRecipe(
                            mixingType,
                            NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT)),
                            poisonPotion)));
            RecipeManager kubeMgr2 = new RecipeManager(registries);
            kubeMgr2.replaceRecipes(kubeHolders2);
            ResourceManager kubeRm2 = singlePackResourceManager(kubeHolders2, modCreate, List.of(vanilla, modCreate));

            RuntimeKnowledgeCapture kubeCap2 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    kubeMgr2, registries, kubeRm2, 3002L, List.of(createMod, kubejsMod));
            RecipeRecord kubeRec2 = findRecipe(kubeCap2, "create:mixing/scripted_elixir");
            assertTrue(
                    String.valueOf(kubeRec2.outputs().get(0).components()).contains("poison"),
                    "P1-1c regression: kubejs reload must reflect in-memory mutated modded recipe");
            assertEquals(0, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits());

            // Also verify CraftTweaker bypasses even an already-populated cache entry
            clearAllCaptureCaches();
            RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    kubeMgr1, registries, kubeRm1, 3003L, List.of(createMod));
            assertEquals(1, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheStores());

            RuntimeKnowledgeCapture ctCap = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    kubeMgr2, registries, kubeRm2, 3004L, List.of(createMod, craftTweakerMod));
            RecipeRecord ctRec = findRecipe(ctCap, "create:mixing/scripted_elixir");
            assertTrue(
                    String.valueOf(ctRec.outputs().get(0).components()).contains("poison"),
                    "P1-1c regression: crafttweaker must bypass pre-existing unvalidated cache entry");
            assertEquals(0, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits());

            // 3. Non-standard virtual PackResources present in ResourceManager.listPacks() (no script mod ID!)
            clearAllCaptureCaches();
            ResourceManager virtRm1 = singlePackResourceManager(
                    kubeHolders1, modCreate, List.of(vanilla, modCreate, virtualScriptPack));
            RuntimeKnowledgeCapture virtCap1 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    kubeMgr1, registries, virtRm1, 3005L, List.of(createMod));
            assertTrue(String.valueOf(findRecipe(virtCap1, "create:mixing/scripted_elixir").outputs().get(0).components())
                    .contains("strong_healing"));
            assertEquals(
                    0,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheStores(),
                    "P1-1c regression: virtual script pack must disable unvalidated cache stores");

            ResourceManager virtRm2 = singlePackResourceManager(
                    kubeHolders2, modCreate, List.of(vanilla, modCreate, virtualScriptPack));
            RuntimeKnowledgeCapture virtCap2 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    kubeMgr2, registries, virtRm2, 3006L, List.of(createMod));
            RecipeRecord virtRec2 = findRecipe(virtCap2, "create:mixing/scripted_elixir");
            assertTrue(
                    String.valueOf(virtRec2.outputs().get(0).components()).contains("poison"),
                    "P1-1c regression: virtual script pack must prevent stale modded cache hit");
            assertEquals(0, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits());

            // 4. Non-vanilla recipe WITH plain item ingredients/result detects in-memory mutation via live
            //    shallow signature EVEN WITHOUT a script mod or virtual pack!
            clearAllCaptureCaches();
            ResourceLocation brassId = ResourceLocation.parse("create:mixing/lead_review_brass");
            List<RecipeHolder<?>> moddedHolders1 = List.of(new RecipeHolder<>(
                    brassId,
                    new TestModdedRecipe(
                            mixingType,
                            NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT), Ingredient.of(Items.GOLD_INGOT)),
                            new ItemStack(Items.GOLD_NUGGET, 2))));
            RecipeManager modMgr1 = new RecipeManager(registries);
            modMgr1.replaceRecipes(moddedHolders1);
            ResourceManager modRm1 = singlePackResourceManager(moddedHolders1, modCreate, List.of(vanilla, modCreate));

            RuntimeKnowledgeCapture modCap1 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    modMgr1, registries, modRm1, 3007L, List.of(createMod));
            RecipeRecord modRec1 = findRecipe(modCap1, "create:mixing/lead_review_brass");
            assertEquals("minecraft:gold_nugget", modRec1.outputs().get(0).itemId());
            assertEquals(2, modRec1.outputs().get(0).count());
            assertEquals(1, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheStores());

            // Unchanged reload hits cache
            List<RecipeHolder<?>> moddedHoldersSame = List.of(new RecipeHolder<>(
                    brassId,
                    new TestModdedRecipe(
                            mixingType,
                            NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT), Ingredient.of(Items.GOLD_INGOT)),
                            new ItemStack(Items.GOLD_NUGGET, 2))));
            RecipeManager modMgrSame = new RecipeManager(registries);
            modMgrSame.replaceRecipes(moddedHoldersSame);
            ResourceManager modRmSame = singlePackResourceManager(moddedHoldersSame, modCreate, List.of(vanilla, modCreate));

            RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    modMgrSame, registries, modRmSame, 3008L, List.of(createMod));
            assertEquals(1, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits());

            // Mutated result (GOLD_NUGGET x2 -> IRON_NUGGET x3) under SAME single-pack mod:create provenance
            // without any script mod MUST miss live shallow signature and capture updated result!
            List<RecipeHolder<?>> moddedHoldersMutResult = List.of(new RecipeHolder<>(
                    brassId,
                    new TestModdedRecipe(
                            mixingType,
                            NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT), Ingredient.of(Items.GOLD_INGOT)),
                            new ItemStack(Items.IRON_NUGGET, 3))));
            RecipeManager modMgrMutResult = new RecipeManager(registries);
            modMgrMutResult.replaceRecipes(moddedHoldersMutResult);
            ResourceManager modRmMutResult = singlePackResourceManager(
                    moddedHoldersMutResult, modCreate, List.of(vanilla, modCreate));

            RuntimeKnowledgeCapture modCapMutResult = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    modMgrMutResult, registries, modRmMutResult, 3009L, List.of(createMod));
            RecipeRecord modRecMutResult = findRecipe(modCapMutResult, "create:mixing/lead_review_brass");
            assertEquals("minecraft:iron_nugget", modRecMutResult.outputs().get(0).itemId());
            assertEquals(3, modRecMutResult.outputs().get(0).count());
            assertEquals(
                    0,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits(),
                    "P1-1c regression: non-vanilla item recipe output mutation must miss live shallow signature");

            // Mutated ingredient (GOLD_INGOT -> DIAMOND) without any script mod MUST also miss live shallow signature!
            List<RecipeHolder<?>> moddedHoldersMutIng = List.of(new RecipeHolder<>(
                    brassId,
                    new TestModdedRecipe(
                            mixingType,
                            NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT), Ingredient.of(Items.DIAMOND)),
                            new ItemStack(Items.IRON_NUGGET, 3))));
            RecipeManager modMgrMutIng = new RecipeManager(registries);
            modMgrMutIng.replaceRecipes(moddedHoldersMutIng);
            ResourceManager modRmMutIng = singlePackResourceManager(
                    moddedHoldersMutIng, modCreate, List.of(vanilla, modCreate));

            RuntimeKnowledgeCapture modCapMutIng = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    modMgrMutIng, registries, modRmMutIng, 3010L, List.of(createMod));
            RecipeRecord modRecMutIng = findRecipe(modCapMutIng, "create:mixing/lead_review_brass");
            assertTrue(hasInputAlternative(modRecMutIng, "minecraft:diamond"));
            assertEquals(
                    0,
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().immutablePackCacheHits(),
                    "P1-1c regression: non-vanilla item recipe ingredient mutation must miss live shallow signature");
        } finally {
            clearAllCaptureCaches();
        }
    }

    @Test
    void p1_2_onServerStoppingCancelsActiveIncrementalSessionAndAdvancesActiveCaptureGeneration()
            throws Exception {
        clearAllCaptureCaches();
        AriaBridgeService bridgeService = new AriaBridgeService(new DummyRuntime());
        try {
            PackResources vanilla = vanillaPack();
            List<RecipeHolder<?>> holders = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                NonNullList<Ingredient> ings = NonNullList.create();
                ings.add(Ingredient.of(ItemTags.PLANKS));
                holders.add(new RecipeHolder<>(
                        ResourceLocation.parse(String.format("minecraft:stop_test_recipe_%02d", i)),
                        new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.STICK, 2), ings)));
            }
            RecipeManager recipeManager = new RecipeManager(registries);
            recipeManager.replaceRecipes(holders);
            ResourceManager rm = singlePackResourceManager(holders, vanilla, List.of(vanilla));

            GameEventCapture capture = new GameEventCapture(bridgeService);

            Field kgField = GameEventCapture.class.getDeclaredField("knowledgeGeneration");
            kgField.setAccessible(true);
            AtomicLong kg = (AtomicLong) kgField.get(capture);
            long sessionGen = kg.incrementAndGet();

            RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession session =
                    RuntimeRegistryAndRecipeCapture.startIncrementalCaptureFrom(
                            recipeManager, registries, rm, sessionGen);
            // Advance 1 minimal slice so the multi-slice session is actively in flight (not yet done).
            RuntimeRegistryAndRecipeCapture.SliceResult firstSlice = session.step(Long.MAX_VALUE, 1);
            assertFalse(firstSlice.done(), "Expected multi-slice IncrementalCaptureSession to remain in progress");
            assertFalse(session.isCancelled());

            CompletableFuture<RuntimeKnowledgeCapture> inFlightFuture = new CompletableFuture<>();

            Field activeSessionField = GameEventCapture.class.getDeclaredField("activeCaptureSession");
            activeSessionField.setAccessible(true);
            activeSessionField.set(capture, session);

            Field activeGenField = GameEventCapture.class.getDeclaredField("activeCaptureGeneration");
            activeGenField.setAccessible(true);
            activeGenField.setLong(capture, sessionGen);

            Field activeFutureField = GameEventCapture.class.getDeclaredField("activeCaptureFuture");
            activeFutureField.setAccessible(true);
            activeFutureField.set(capture, inFlightFuture);

            Method onStopping = GameEventCapture.class.getDeclaredMethod("onServerStopping", ServerStoppingEvent.class);
            onStopping.setAccessible(true);
            onStopping.invoke(capture, new Object[] {null});

            long stopGen = capture.getKnowledgeGeneration();
            assertEquals(sessionGen + 1L, stopGen, "onServerStopping should increment knowledgeGeneration");
            assertNull(
                    activeSessionField.get(capture),
                    "P1-2 regression: activeCaptureSession must be cleared to null on server stopping");
            assertTrue(
                    session.isCancelled(),
                    "P1-2 regression: in-flight IncrementalCaptureSession must be cancelled on server stopping");
            assertTrue(
                    inFlightFuture.isDone(),
                    "P1-2 regression: activeCaptureFuture must be completed on server stopping");
            assertNull(
                    activeFutureField.get(capture),
                    "P1-2 regression: activeCaptureFuture field must be cleared to null on server stopping");
            assertTrue(
                    inFlightFuture.join().unknownReasons().contains("server_stopping"),
                    "Cancelled future should record server_stopping reason");
            assertEquals(
                    stopGen,
                    activeGenField.getLong(capture),
                    "P1-2 regression: activeCaptureGeneration must equal stopGen after onServerStopping");

            // Stepping the cancelled session afterwards must perform zero work and immediately report done.
            RuntimeRegistryAndRecipeCapture.SliceResult afterStopSlice = session.step(Long.MAX_VALUE, 10);
            assertEquals(0, afterStopSlice.workUnitsProcessed());
            assertTrue(afterStopSlice.done());
        } finally {
            bridgeService.shutdown();
            clearAllCaptureCaches();
        }
    }

    @Test
    void p2_2_itemMetaCacheInvalidatesWhenLanguageChangesWithSameRegistries() throws Exception {
        clearAllCaptureCaches();
        Language originalLanguage = Language.getInstance();
        try {
            PackResources vanilla = vanillaPack();
            ResourceLocation recipeId = ResourceLocation.parse("minecraft:lead_review_lang_iron");
            SmeltingRecipe smelt = new SmeltingRecipe(
                    "",
                    CookingBookCategory.MISC,
                    Ingredient.of(Items.RAW_IRON),
                    new ItemStack(Items.IRON_INGOT, 1),
                    0.7F,
                    200);
            List<RecipeHolder<?>> holders = List.of(new RecipeHolder<>(recipeId, smelt));
            RecipeManager mgr = new RecipeManager(registries);
            mgr.replaceRecipes(holders);
            ResourceManager rm = singlePackResourceManager(holders, vanilla, List.of(vanilla));

            // Language A
            Language langA = overrideLanguage(originalLanguage, Map.of("item.minecraft.iron_ingot", "Iron Ingot Alpha"));
            Language.inject(langA);

            RuntimeKnowledgeCapture capA1 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr, registries, rm, 4001L, List.of());
            assertEquals("Iron Ingot Alpha", findItem(capA1, "minecraft:iron_ingot").displayName());
            assertEquals("Iron Ingot Alpha", findRecipe(capA1, "minecraft:lead_review_lang_iron").outputs().get(0).displayName());
            assertTrue(RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().itemMetaCacheMisses() > 0);

            // Warm capture under same Language A & same registries -> 0 ItemMetaCache misses
            RuntimeKnowledgeCapture capA2 = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr, registries, rm, 4002L, List.of());
            assertEquals("Iron Ingot Alpha", findItem(capA2, "minecraft:iron_ingot").displayName());
            assertEquals(0, RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().itemMetaCacheMisses());

            // Language B (same registries & same RecipeManager!) -> ItemMetaCache MUST miss and refresh displayName
            Language langB = overrideLanguage(originalLanguage, Map.of("item.minecraft.iron_ingot", "铁锭 Beta"));
            Language.inject(langB);

            RuntimeKnowledgeCapture capB = RuntimeRegistryAndRecipeCapture.captureFromWithModsForTesting(
                    mgr, registries, rm, 4003L, List.of());
            assertEquals(
                    "铁锭 Beta",
                    findItem(capB, "minecraft:iron_ingot").displayName(),
                    "P2-2 regression: ItemMetaCache served stale Language A displayName after Language.inject(langB)");
            assertEquals(
                    "铁锭 Beta",
                    findRecipe(capB, "minecraft:lead_review_lang_iron").outputs().get(0).displayName(),
                    "P2-2 regression: recipe displayName must also refresh after language switch");
            assertTrue(
                    RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats().itemMetaCacheMisses() > 0,
                    "P2-2 regression: language switch must invalidate ItemMetaCache");
        } finally {
            Language.inject(originalLanguage);
            clearAllCaptureCaches();
        }
    }

    private static Language overrideLanguage(Language delegate, Map<String, String> overrides) {
        return new Language() {
            @Override
            public String getOrDefault(String key, String defaultValue) {
                String overridden = overrides.get(key);
                if (overridden != null) {
                    return overridden;
                }
                return delegate.getOrDefault(key, defaultValue);
            }

            @Override
            public boolean has(String key) {
                return overrides.containsKey(key) || delegate.has(key);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return delegate.isDefaultRightToLeft();
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return delegate.getVisualOrder(text);
            }
        };
    }

    private static void clearAllCaptureCaches() throws Exception {
        RuntimeRegistryAndRecipeCapture.clearItemMetadataCacheForTesting();
        RuntimeRegistryAndRecipeCapture.clearImmutablePackCacheForTesting();
        Field f = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("RECIPE_RECORD_CACHE");
        f.setAccessible(true);
        Object map = f.get(null);
        if (map instanceof Map<?, ?> m) {
            synchronized (m) {
                m.clear();
            }
        }
    }

    private static PackResources vanillaPack() {
        return new StubPackResources(new PackLocationInfo(
                "vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));
    }

    private static PackResources modPack(String id, String title) {
        return new StubPackResources(new PackLocationInfo(
                id, Component.literal(title), PackSource.DEFAULT, Optional.empty()));
    }

    private static ResourceManager singlePackResourceManager(
            List<RecipeHolder<?>> holders, PackResources recipePack, List<PackResources> activePacks) {
        Map<ResourceLocation, List<Resource>> stacks = new LinkedHashMap<>();
        IoSupplier<InputStream> emptyJson = () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8));
        for (RecipeHolder<?> holder : holders) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(
                    holder.id().getNamespace(), "recipe/" + holder.id().getPath() + ".json");
            stacks.put(loc, List.of(new Resource(recipePack, emptyJson)));
        }
        return new StubResourceManager(stacks, activePacks);
    }

    private static RecipeRecord findRecipe(RuntimeKnowledgeCapture capture, String recipeId) {
        RecipeRecord rec = capture.loadedRecipes().stream()
                .filter(r -> recipeId.equals(r.recipeId()))
                .findFirst()
                .orElse(null);
        assertNotNull(rec, "Expected recipe " + recipeId);
        return rec;
    }

    private static ItemIdentity findItem(RuntimeKnowledgeCapture capture, String itemId) {
        ItemIdentity item = capture.registeredItems().stream()
                .filter(i -> itemId.equals(i.itemId()))
                .findFirst()
                .orElse(null);
        assertNotNull(item, "Expected item " + itemId);
        return item;
    }

    private static boolean hasInputAlternative(RecipeRecord rec, String itemId) {
        return rec.inputs().stream()
                .flatMap(in -> in.alternatives().stream())
                .anyMatch(alt -> itemId.equals(alt.itemId()));
    }

    private static final class TestModdedRecipe implements Recipe<RecipeInput> {
        private final RecipeType<Recipe<RecipeInput>> type;
        private final NonNullList<Ingredient> ingredients;
        private final ItemStack result;

        TestModdedRecipe(
                RecipeType<Recipe<RecipeInput>> type, NonNullList<Ingredient> ingredients, ItemStack result) {
            this.type = type;
            this.ingredients = ingredients;
            this.result = result;
        }

        @Override
        public boolean matches(RecipeInput input, Level level) {
            return false;
        }

        @Override
        public ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) {
            return result.copy();
        }

        @Override
        public boolean canCraftInDimensions(int width, int height) {
            return true;
        }

        @Override
        public ItemStack getResultItem(HolderLookup.Provider registries) {
            return result;
        }

        @Override
        public NonNullList<Ingredient> getIngredients() {
            return ingredients;
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return null;
        }

        @Override
        public RecipeType<?> getType() {
            return type;
        }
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
        private final List<PackResources> activePacks;

        StubResourceManager(Map<ResourceLocation, List<Resource>> stacks, List<PackResources> activePacks) {
            this.stacks = stacks;
            this.activePacks = activePacks;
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
            return activePacks.stream();
        }

        @Override
        public Optional<Resource> getResource(ResourceLocation location) {
            List<Resource> s = stacks.get(location);
            return (s == null || s.isEmpty()) ? Optional.empty() : Optional.of(s.get(s.size() - 1));
        }
    }

    private static final class DummyRuntime implements NativeTurnRuntimePort {
        @Override
        public NativeRuntimeMode mode() {
            return NativeRuntimeMode.JAVA_OFFLINE_TEST;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            throw new AssertionError("No turn expected");
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            return false;
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {}

        @Override
        public void shutdown() {}
    }
}
