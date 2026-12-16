package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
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
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.ArmorDyeRecipe;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * JUnit 5 tests for {@link RuntimeRegistryAndRecipeCapture}: item & tag capture, common-safe
 * descriptions (zero client imports), recipe ingredient/output extraction, honest modded-machine
 * classification, and datapack override/removal detection.
 */
class RuntimeRegistryAndRecipeCaptureTest {
    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);

        // Bind representative item tags on BuiltInRegistries.ITEM only if not already populated,
        // preserving any tags loaded by FML JUnit harness.
        if (BuiltInRegistries.ITEM.getTag(ItemTags.PLANKS).map(hs -> hs.size() == 0).orElse(true)) {
            Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
            BuiltInRegistries.ITEM.getTags().forEach(pair ->
                    tags.put(pair.getFirst(), pair.getSecond().stream().toList()));
            tags.put(
                    ItemTags.PLANKS,
                    List.of(
                            BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(Items.OAK_PLANKS)).orElseThrow(),
                            BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(Items.BIRCH_PLANKS)).orElseThrow(),
                            BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(Items.SPRUCE_PLANKS)).orElseThrow()));
            tags.put(
                    ItemTags.COALS,
                    List.of(
                            BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(Items.COAL)).orElseThrow(),
                            BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(Items.CHARCOAL)).orElseThrow()));
            BuiltInRegistries.ITEM.bindTags(tags);
        }
    }

    @Test
    void commonMcClassesHaveZeroClientImports() throws IOException {
        for (Path p : List.of(
                Path.of("src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java"),
                Path.of("src/main/java/com/aria/companion/game/SnapshotCapture.java"),
                Path.of("src/main/java/com/aria/companion/game/GameEventCapture.java"),
                Path.of("src/main/java/com/aria/companion/game/McRegistrationHooks.java"))) {
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String trimmed = lines.get(i).trim();
                if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) {
                    continue;
                }
                assertFalse(
                        trimmed.contains("net.minecraft.client."),
                        p + " line " + (i + 1) + " MUST NOT reference net.minecraft.client.* classes");
            }
        }
    }

    @Test
    void dedicatedServerSkipsModdedAppendHoverTextWhileKeepingVanillaTooltips() {
        assertTrue(RuntimeRegistryAndRecipeCapture.shouldInvokeAppendHoverText("minecraft", true));
        assertTrue(RuntimeRegistryAndRecipeCapture.shouldInvokeAppendHoverText("minecraft", false));
        assertFalse(RuntimeRegistryAndRecipeCapture.shouldInvokeAppendHoverText("create", true));
        assertFalse(RuntimeRegistryAndRecipeCapture.shouldInvokeAppendHoverText("apotheosis", true));
        assertTrue(RuntimeRegistryAndRecipeCapture.shouldInvokeAppendHoverText("create", false));
    }

    @Test
    void capturesAllRegisteredItemsTagsAndCommonSafeDescriptionsIntoImmutableSnapshot() {
        RecipeManager emptyRecipes = new RecipeManager(registries);
        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                emptyRecipes, registries, ResourceManager.Empty.INSTANCE, 7L);

        assertEquals(7L, capture.generation());
        assertTrue(capture.complete());
        assertTrue(capture.unknownReasons().isEmpty());
        assertTrue(capture.registeredItems().size() >= 1300);

        ItemIdentity oakPlanks = findItem(capture, "minecraft:oak_planks");
        assertNotNull(oakPlanks);
        assertEquals("minecraft", oakPlanks.namespace());
        assertEquals("oak_planks", oakPlanks.path());
        assertFalse(oakPlanks.displayName().isBlank());
        assertTrue(oakPlanks.tags().contains("minecraft:planks"));
        assertTrue(oakPlanks.registered());

        ItemIdentity smithingTemplate = findItem(capture, "minecraft:netherite_upgrade_smithing_template");
        assertNotNull(smithingTemplate);
        assertFalse(smithingTemplate.description().isBlank(), "Common-safe appendHoverText should populate description");

        List<String> plankMembers = capture.tagToItemIds().get("minecraft:planks");
        assertNotNull(plankMembers);
        assertTrue(plankMembers.contains("minecraft:oak_planks"));
        assertTrue(plankMembers.contains("minecraft:birch_planks"));

        assertThrows(UnsupportedOperationException.class, () -> capture.registeredItems().add(oakPlanks));
        assertThrows(UnsupportedOperationException.class, () -> capture.tagToItemIds().put("x", List.of()));
        assertThrows(UnsupportedOperationException.class, () -> oakPlanks.tags().add("fake"));
    }

    @Test
    void extractsAndClassifiesVanillaSupportedModdedPartialAndUnsupportedRecipesHonestly() {
        List<RecipeHolder<?>> holders = new ArrayList<>();

        // 1. Shaped crafting with #minecraft:planks tag -> SUPPORTED, collapsed count=8
        ShapedRecipe chestRecipe = new ShapedRecipe(
                "",
                CraftingBookCategory.MISC,
                ShapedRecipePattern.of(
                        Map.of('P', Ingredient.of(ItemTags.PLANKS)),
                        "PPP", "P P", "PPP"),
                new ItemStack(Items.CHEST, 1));
        holders.add(new RecipeHolder<>(ResourceLocation.parse("minecraft:chest"), chestRecipe));

        // 2. Shapeless crafting with multi-alternative ingredient (coal | charcoal) -> SUPPORTED
        NonNullList<Ingredient> torchIngs = NonNullList.create();
        torchIngs.add(Ingredient.of(Items.COAL, Items.CHARCOAL));
        torchIngs.add(Ingredient.of(Items.STICK));
        ShapelessRecipe torchRecipe = new ShapelessRecipe(
                "",
                CraftingBookCategory.MISC,
                new ItemStack(Items.TORCH, 4),
                torchIngs);
        holders.add(new RecipeHolder<>(ResourceLocation.parse("minecraft:torch"), torchRecipe));

        // 3. Smelting recipe -> SUPPORTED
        SmeltingRecipe ironSmelt = new SmeltingRecipe(
                "",
                CookingBookCategory.MISC,
                Ingredient.of(Items.RAW_IRON),
                new ItemStack(Items.IRON_INGOT, 1),
                0.7F,
                200);
        holders.add(new RecipeHolder<>(ResourceLocation.parse("minecraft:iron_ingot_from_smelting_raw_iron"), ironSmelt));

        // 4. Stonecutting recipe -> SUPPORTED
        StonecutterRecipe stoneBrickCut = new StonecutterRecipe(
                "",
                Ingredient.of(Items.STONE),
                new ItemStack(Items.STONE_BRICKS, 1));
        holders.add(new RecipeHolder<>(ResourceLocation.parse("minecraft:stone_bricks_from_stone_stonecutting"), stoneBrickCut));

        // 5. SmithingTransformRecipe -> SUPPORTED with template + base + addition extracted!
        SmithingTransformRecipe netheriteSword = new SmithingTransformRecipe(
                Ingredient.of(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE),
                Ingredient.of(Items.DIAMOND_SWORD),
                Ingredient.of(Items.NETHERITE_INGOT),
                new ItemStack(Items.NETHERITE_SWORD, 1));
        holders.add(new RecipeHolder<>(ResourceLocation.parse("minecraft:netherite_sword_smithing"), netheriteSword));

        // 6. SmithingTrimRecipe -> UNSUPPORTED (dynamic armor trim; never pretends to craft iron_chestplate)
        SmithingTrimRecipe armorTrim = new SmithingTrimRecipe(
                Ingredient.of(Items.WILD_ARMOR_TRIM_SMITHING_TEMPLATE),
                Ingredient.of(Items.IRON_CHESTPLATE),
                Ingredient.of(Items.DIAMOND));
        holders.add(new RecipeHolder<>(ResourceLocation.parse("minecraft:wild_armor_trim"), armorTrim));

        // 7. Special dynamic crafting -> UNSUPPORTED
        holders.add(new RecipeHolder<>(
                ResourceLocation.parse("minecraft:armor_dye"),
                new ArmorDyeRecipe(CraftingBookCategory.EQUIPMENT)));

        // 8. Component-sensitive ingredient & output (Potion healing -> splash potion healing)
        ItemStack healingPotion = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
        ItemStack splashHealing = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING);
        NonNullList<Ingredient> compIngs = NonNullList.create();
        compIngs.add(DataComponentIngredient.of(true, healingPotion));
        compIngs.add(Ingredient.of(Items.GUNPOWDER));
        ShapelessRecipe compRecipe = new ShapelessRecipe(
                "",
                CraftingBookCategory.MISC,
                splashHealing,
                compIngs);
        holders.add(new RecipeHolder<>(ResourceLocation.parse("custom:splash_healing"), compRecipe));

        // 9. Modded machine recipe WITH extractable item inputs -> PARTIAL with explicit mechanics
        RecipeType<Recipe<RecipeInput>> createMixingType = RecipeType.simple(ResourceLocation.parse("create:mixing"));
        holders.add(new RecipeHolder<>(
                ResourceLocation.parse("create:mixing/brass_ingot"),
                new TestModdedRecipe(
                        createMixingType,
                        NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.COPPER_INGOT), Ingredient.of(Items.GOLD_INGOT)),
                        new ItemStack(Items.GOLD_NUGGET, 2))));

        // 10. Modded fluid/gas/chemical recipe WITHOUT extractable item inputs -> UNSUPPORTED
        RecipeType<Recipe<RecipeInput>> mekDissolutionType =
                RecipeType.simple(ResourceLocation.parse("mekanism:dissolution"));
        holders.add(new RecipeHolder<>(
                ResourceLocation.parse("mekanism:processing/uranium/slurry/dirty"),
                new TestModdedRecipe(
                        mekDissolutionType,
                        NonNullList.create(),
                        ItemStack.EMPTY)));

        // 11. Custom unextractable ingredient -> UNSUPPORTED
        NonNullList<Ingredient> customIngList = NonNullList.create();
        customIngList.add(new Ingredient(new EmptyOpaqueFluidIngredient()));
        holders.add(new RecipeHolder<>(
                ResourceLocation.parse("custom:opaque_fluid_craft"),
                new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.BUCKET), customIngList)));

        // 12. Unresolved/empty tag ingredient -> MUST NOT emit NeoForge's dummy minecraft:barrier!
        TagKey<Item> missingTag = TagKey.create(
                net.minecraft.core.registries.Registries.ITEM,
                ResourceLocation.parse("custom:empty_missing_tag"));
        NonNullList<Ingredient> emptyTagIngs = NonNullList.create();
        emptyTagIngs.add(Ingredient.of(missingTag));
        holders.add(new RecipeHolder<>(
                ResourceLocation.parse("custom:empty_tag_craft"),
                new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.STICK), emptyTagIngs)));

        RecipeManager recipeManager = new RecipeManager(registries);
        recipeManager.replaceRecipes(holders);

        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                recipeManager, registries, ResourceManager.Empty.INSTANCE, 10L);

        assertTrue(capture.complete());

        RecipeRecord chestRec = findRecipe(capture, "minecraft:chest");
        assertEquals(RecipeSupportLevel.SUPPORTED, chestRec.supportLevel());
        assertEquals(1, chestRec.inputs().size());
        RecipeIngredientSpec plankSpec = chestRec.inputs().get(0);
        assertEquals(RecipeIngredientSpec.KIND_TAG, plankSpec.kind());
        assertEquals("minecraft:planks", plankSpec.tagId());
        assertEquals(8, plankSpec.count());
        assertTrue(plankSpec.alternatives().stream().anyMatch(a -> "minecraft:oak_planks".equals(a.itemId())));

        RecipeRecord torchRec = findRecipe(capture, "minecraft:torch");
        assertEquals(RecipeSupportLevel.SUPPORTED, torchRec.supportLevel());
        RecipeIngredientSpec fuelSpec = torchRec.inputs().stream()
                .filter(i -> RecipeIngredientSpec.KIND_ALTERNATIVES.equals(i.kind()))
                .findFirst()
                .orElseThrow();
        assertTrue(fuelSpec.alternatives().stream().anyMatch(a -> "minecraft:coal".equals(a.itemId())));
        assertTrue(fuelSpec.alternatives().stream().anyMatch(a -> "minecraft:charcoal".equals(a.itemId())));

        assertEquals(RecipeSupportLevel.SUPPORTED,
                findRecipe(capture, "minecraft:iron_ingot_from_smelting_raw_iron").supportLevel());
        assertEquals(RecipeSupportLevel.SUPPORTED,
                findRecipe(capture, "minecraft:stone_bricks_from_stone_stonecutting").supportLevel());

        RecipeRecord smithingRec = findRecipe(capture, "minecraft:netherite_sword_smithing");
        assertEquals(RecipeSupportLevel.SUPPORTED, smithingRec.supportLevel());
        assertEquals(3, smithingRec.inputs().size());
        assertEquals("minecraft:netherite_sword", smithingRec.outputs().get(0).itemId());

        RecipeRecord trimRec = findRecipe(capture, "minecraft:wild_armor_trim");
        assertEquals(RecipeSupportLevel.UNSUPPORTED, trimRec.supportLevel());
        assertTrue(trimRec.outputs().get(0).dynamicOrEmpty());
        assertTrue(trimRec.unsupportedMechanics().contains("dynamic_armor_trim_output"));

        RecipeRecord dyeRec = findRecipe(capture, "minecraft:armor_dye");
        assertEquals(RecipeSupportLevel.UNSUPPORTED, dyeRec.supportLevel());
        assertTrue(dyeRec.unsupportedMechanics().contains("dynamic_special_crafting"));

        RecipeRecord compRec = findRecipe(capture, "custom:splash_healing");
        assertEquals(RecipeSupportLevel.SUPPORTED, compRec.supportLevel());
        assertFalse(compRec.outputs().get(0).components().isEmpty());
        IngredientAlternative potionAlt = compRec.inputs().stream()
                .flatMap(i -> i.alternatives().stream())
                .filter(a -> "minecraft:potion".equals(a.itemId()))
                .findFirst()
                .orElseThrow();
        assertFalse(potionAlt.requiredComponents().isEmpty());

        RecipeRecord mixingRec = findRecipe(capture, "create:mixing/brass_ingot");
        assertEquals(RecipeSupportLevel.PARTIAL, mixingRec.supportLevel());
        assertTrue(mixingRec.unsupportedMechanics().contains("machine_specific:create:mixing"));
        assertTrue(mixingRec.unsupportedMechanics().contains("kinetic_energy"));

        RecipeRecord mekRec = findRecipe(capture, "mekanism:processing/uranium/slurry/dirty");
        assertEquals(RecipeSupportLevel.UNSUPPORTED, mekRec.supportLevel());
        assertTrue(mekRec.unsupportedMechanics().contains("fluid_mechanics"));
        assertTrue(mekRec.unsupportedMechanics().contains("energy_required"));

        RecipeRecord opaqueRec = findRecipe(capture, "custom:opaque_fluid_craft");
        assertEquals(RecipeSupportLevel.UNSUPPORTED, opaqueRec.supportLevel());
        assertTrue(opaqueRec.inputs().get(0).customOrUnsupported());

        RecipeRecord emptyTagRec = findRecipe(capture, "custom:empty_tag_craft");
        assertEquals(RecipeSupportLevel.PARTIAL, emptyTagRec.supportLevel());
        assertEquals("custom:empty_missing_tag", emptyTagRec.inputs().get(0).tagId());
        assertTrue(emptyTagRec.inputs().get(0).alternatives().isEmpty(),
                "Empty tag must NOT return NeoForge's synthetic Empty Tag barrier item");
        assertTrue(emptyTagRec.unsupportedMechanics().contains("unresolved_tag:#custom:empty_missing_tag"));
    }

    @Test
    void tracksDatapackOverridesAdditionsAndRemovalsAcrossGenerations() {
        PackResources vanillaPack = new StubPackResources(
                new PackLocationInfo("vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));
        PackResources worldDatapack = new StubPackResources(
                new PackLocationInfo("file/aria_test_pack", Component.literal("aria_test_pack"), PackSource.WORLD, Optional.empty()));
        PackResources modPack = new StubPackResources(
                new PackLocationInfo("mod/create", Component.literal("Create"), PackSource.DEFAULT, Optional.empty()));

        // Gen 1: vanilla shield + vanilla bread + mod recipe
        ShapedRecipe vanillaShield = new ShapedRecipe(
                "", CraftingBookCategory.EQUIPMENT,
                ShapedRecipePattern.of(Map.of('W', Ingredient.of(ItemTags.PLANKS)), "W W", "WWW", " W "),
                new ItemStack(Items.SHIELD, 1));
        ShapedRecipe vanillaBread = new ShapedRecipe(
                "", CraftingBookCategory.MISC,
                ShapedRecipePattern.of(Map.of('W', Ingredient.of(Items.WHEAT)), "WWW"),
                new ItemStack(Items.BREAD, 1));
        ShapedRecipe modRecipe = new ShapedRecipe(
                "", CraftingBookCategory.MISC,
                ShapedRecipePattern.of(Map.of('I', Ingredient.of(Items.GOLD_INGOT)), "I"),
                new ItemStack(Items.CLOCK, 1));

        RecipeManager mgr1 = new RecipeManager(registries);
        mgr1.replaceRecipes(List.of(
                new RecipeHolder<>(ResourceLocation.parse("minecraft:shield"), vanillaShield),
                new RecipeHolder<>(ResourceLocation.parse("minecraft:bread"), vanillaBread),
                new RecipeHolder<>(ResourceLocation.parse("create:clock_alt"), modRecipe)));

        StubResourceManager rm1 = new StubResourceManager(Map.of(
                ResourceLocation.parse("minecraft:recipe/shield.json"), List.of(new Resource(vanillaPack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)))),
                ResourceLocation.parse("minecraft:recipe/bread.json"), List.of(new Resource(vanillaPack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)))),
                ResourceLocation.parse("create:recipe/clock_alt.json"), List.of(new Resource(modPack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8))))));

        RuntimeKnowledgeCapture cap1 = RuntimeRegistryAndRecipeCapture.captureFrom(mgr1, registries, rm1, 1L);
        RecipeRecord shield1 = findRecipe(cap1, "minecraft:shield");
        assertFalse(shield1.datapackModifiedOrAdded());
        assertFalse(shield1.overridesVanilla());
        assertEquals("vanilla", shield1.source());
        assertNotNull(findRecipeOrNull(cap1, "minecraft:bread"));
        RecipeRecord mod1 = findRecipe(cap1, "create:clock_alt");
        assertFalse(mod1.datapackModifiedOrAdded());
        assertFalse(mod1.overridesVanilla());

        // Gen 2: datapack overrides minecraft:shield, removes minecraft:bread, adds custompack:super_torch
        ShapedRecipe dpShield = new ShapedRecipe(
                "", CraftingBookCategory.EQUIPMENT,
                ShapedRecipePattern.of(Map.of('D', Ingredient.of(Items.DIAMOND)), "D"),
                new ItemStack(Items.SHIELD, 1));
        ShapedRecipe dpCustom = new ShapedRecipe(
                "", CraftingBookCategory.MISC,
                ShapedRecipePattern.of(Map.of('G', Ingredient.of(Items.GLOWSTONE_DUST)), "G"),
                new ItemStack(Items.TORCH, 8));

        RecipeManager mgr2 = new RecipeManager(registries);
        mgr2.replaceRecipes(List.of(
                new RecipeHolder<>(ResourceLocation.parse("minecraft:shield"), dpShield),
                new RecipeHolder<>(ResourceLocation.parse("custompack:super_torch"), dpCustom),
                new RecipeHolder<>(ResourceLocation.parse("create:clock_alt"), modRecipe)));

        StubResourceManager rm2 = new StubResourceManager(Map.of(
                ResourceLocation.parse("minecraft:recipe/shield.json"), List.of(
                        new Resource(vanillaPack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8))),
                        new Resource(worldDatapack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)))),
                ResourceLocation.parse("custompack:recipe/super_torch.json"), List.of(
                        new Resource(worldDatapack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)))),
                ResourceLocation.parse("create:recipe/clock_alt.json"), List.of(
                        new Resource(modPack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8))))));

        RuntimeKnowledgeCapture cap2 = RuntimeRegistryAndRecipeCapture.captureFrom(mgr2, registries, rm2, 2L);
        RecipeRecord shield2 = findRecipe(cap2, "minecraft:shield");
        assertTrue(shield2.datapackModifiedOrAdded());
        assertTrue(shield2.overridesVanilla());
        assertTrue(shield2.source().startsWith("datapack:"));
        assertEquals("minecraft:diamond", shield2.inputs().get(0).alternatives().get(0).itemId());

        RecipeRecord custom2 = findRecipe(cap2, "custompack:super_torch");
        assertTrue(custom2.datapackModifiedOrAdded());
        assertFalse(custom2.overridesVanilla());

        assertNull(findRecipeOrNull(cap2, "minecraft:bread"), "Removed recipe must disappear after reload");
    }

    @Test
    void nonTagMultiItemAlternativesDoNotSilentlyTruncateAt128AndFlagExplicitTruncation() {
        List<ItemStack> twoHundredDistinct = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item != Items.AIR) {
                twoHundredDistinct.add(new ItemStack(item));
                if (twoHundredDistinct.size() >= 200) {
                    break;
                }
            }
        }
        assertEquals(200, twoHundredDistinct.size());

        Ingredient multi200 = Ingredient.of(twoHundredDistinct.toArray(ItemStack[]::new));
        RecipeIngredientSpec fullSpec =
                RuntimeRegistryAndRecipeCapture.extractIngredientSpec(multi200, 0, Map.of());
        assertFalse(fullSpec.customOrUnsupported());
        assertEquals(200, fullSpec.alternatives().size(), "200 non-tag alternatives must not truncate at 128");

        RecipeIngredientSpec truncatedSpec =
                RuntimeRegistryAndRecipeCapture.extractIngredientSpec(multi200, 0, Map.of(), 150);
        assertTrue(truncatedSpec.customOrUnsupported(), "Truncated non-tag ingredient must be marked incomplete/unsupported");
        assertEquals("alternatives_truncated", truncatedSpec.unsupportedReason());
        assertEquals(150, truncatedSpec.alternatives().size());
    }

    @Test
    void recipeCoverageReportGroupsByNamespaceSerializerAndReasonWithoutAlteringClassification() {
        RegistryAccess.Frozen registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        RecipeManager mgr = new RecipeManager(registries);
        ShapelessRecipe stick = new ShapelessRecipe(
                "",
                CraftingBookCategory.MISC,
                new ItemStack(Items.STICK, 2),
                NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.OAK_PLANKS)));
        mgr.replaceRecipes(List.of(
                new RecipeHolder<>(ResourceLocation.parse("minecraft:test_stick"), stick),
                new RecipeHolder<>(
                        ResourceLocation.parse("minecraft:armor_dye"),
                        new ArmorDyeRecipe(CraftingBookCategory.EQUIPMENT))));

        RuntimeRegistryAndRecipeCapture.RecipeCoverageReport report =
                RuntimeRegistryAndRecipeCapture.captureRecipeCoverageReport(
                        mgr, registries, ResourceManager.Empty.INSTANCE);
        assertEquals(2, report.totalRecipes());
        assertEquals(1, report.supportedCount());
        assertEquals(1, report.unsupportedCount());
        assertEquals(2, report.buckets().size());
        assertTrue(report.buckets().stream().anyMatch(
                b -> "minecraft".equals(b.modNamespace())
                        && "minecraft:crafting_special_armordye".equals(b.recipeSerializer())
                        && b.isSpecial()
                        && b.isCustomRecipe()
                        && "dynamic_special_crafting".equals(b.primaryReason())));
    }

    private static ItemIdentity findItem(RuntimeKnowledgeCapture capture, String itemId) {
        return capture.registeredItems().stream()
                .filter(i -> itemId.equals(i.itemId()))
                .findFirst()
                .orElse(null);
    }

    private static RecipeRecord findRecipe(RuntimeKnowledgeCapture capture, String recipeId) {
        RecipeRecord rec = findRecipeOrNull(capture, recipeId);
        assertNotNull(rec, "Expected recipe " + recipeId);
        return rec;
    }

    private static RecipeRecord findRecipeOrNull(RuntimeKnowledgeCapture capture, String recipeId) {
        return capture.loadedRecipes().stream()
                .filter(r -> recipeId.equals(r.recipeId()))
                .findFirst()
                .orElse(null);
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

    private static final class EmptyOpaqueFluidIngredient implements ICustomIngredient {
        @Override
        public boolean test(ItemStack stack) {
            return false;
        }

        @Override
        public Stream<ItemStack> getItems() {
            return Stream.empty();
        }

        @Override
        public boolean isSimple() {
            return false;
        }

        @Override
        public IngredientType<?> getType() {
            return null;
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
        public Map<ResourceLocation, Resource> listResources(String path, java.util.function.Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(
                String path, java.util.function.Predicate<ResourceLocation> filter) {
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
