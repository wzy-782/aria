package com.aria.probe;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.probe.OptionalModAdapter.AdapterAvailability;
import com.aria.probe.PathARecipeProbe.ProbeOptions;
import com.aria.probe.ProbeModels.ProbeCaptureReport;
import com.aria.probe.ProbeModels.ProbeInputSpec;
import com.aria.probe.ProbeModels.ProbeOutputSpec;
import com.aria.probe.ProbeModels.ProbeRecipeResult;
import com.aria.probe.ProbeModels.ProbeSupportLevel;
import com.aria.probe.ProbeTestFixtures.ProbeCreateProcessingRecipe;
import com.aria.probe.ProbeTestFixtures.ProbeMekInfusingRecipe;
import com.aria.probe.ProbeTestFixtures.StubPackResources;
import com.aria.probe.ProbeTestFixtures.StubResourceManager;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.ArmorDyeRecipe;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * End-to-end verification of Path A PoC across:
 * 1. Common-safety (zero client imports),
 * 2. create:mixing/brass_ingot (primary sample),
 * 3. create:crushing/raw_copper (chance=0.75 multi-output),
 * 4. mekanism:metallurgic_infusing/alloy/infused (secondary sample, SizedIngredient + chemical_input),
 * 5. minecraft:armor_dye (CustomRecipe preserved UNSUPPORTED),
 * 6. Optional dependency present vs missing (Class.forName + fallback without NoClassDefFoundError),
 * 7. Reload Gen 1 -> Gen 2 (datapack override, addition, removal).
 */
class PathARecipeProbeTest {
    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static void init() {
        registries = ProbeTestFixtures.bootstrap();
    }

    @Test
    void mainProbeSourcesContainZeroClientImports() throws IOException {
        Path mainSrcDir = Path.of(System.getProperty("probe.dir", ".")).resolve("src/main/java/com/aria/probe");
        try (var stream = Files.list(mainSrcDir)) {
            List<Path> files = stream.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(files.isEmpty());
            for (Path file : files) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) {
                        continue;
                    }
                    assertFalse(
                            trimmed.contains("net.minecraft.client."),
                            file.getFileName() + " line " + (i + 1) + " must not touch net.minecraft.client.*");
                }
            }
        }
    }

    @Test
    void extractsBrassIngotRawCopperMekanismAlloyAndPreservesCustomDynamicAcrossReload() throws IOException {
        JsonObject brassJson = ProbeTestFixtures.loadFixtureJson("create_mixing_brass_ingot.json");
        JsonObject copperJson = ProbeTestFixtures.loadFixtureJson("create_crushing_raw_copper.json");
        JsonObject mekJson = ProbeTestFixtures.loadFixtureJson("mekanism_metallurgic_alloy_infused.json");

        RecipeHolder<?> brassHolder = ProbeTestFixtures.parseViaRecipeManager(
                "create:mixing/brass_ingot", brassJson, registries);
        RecipeHolder<?> copperHolder = ProbeTestFixtures.parseViaRecipeManager(
                "create:crushing/raw_copper", copperJson, registries);
        RecipeHolder<?> mekHolder = ProbeTestFixtures.parseViaRecipeManager(
                "mekanism:metallurgic_infusing/alloy/infused", mekJson, registries);

        // Confirm test recipes reproduce real mod behavior: isSpecial() == true, and Mekanism getIngredients() empty!
        assertTrue(brassHolder.value().isSpecial());
        assertTrue(copperHolder.value().isSpecial());
        assertTrue(mekHolder.value().isSpecial());
        assertTrue(mekHolder.value().getIngredients().isEmpty(), "MekanismRecipe returns empty getIngredients()");

        ShapedRecipe vanillaShield = new ShapedRecipe(
                "",
                CraftingBookCategory.EQUIPMENT,
                ShapedRecipePattern.of(Map.of('W', Ingredient.of(ItemTags.PLANKS)), "W W", "WWW", " W "),
                new ItemStack(Items.SHIELD, 1));
        ShapedRecipe vanillaBread = new ShapedRecipe(
                "",
                CraftingBookCategory.MISC,
                ShapedRecipePattern.of(Map.of('W', Ingredient.of(Items.WHEAT)), "WWW"),
                new ItemStack(Items.BREAD, 1));

        RecipeManager mgrGen1 = new RecipeManager(registries);
        mgrGen1.replaceRecipes(List.of(
                brassHolder,
                copperHolder,
                mekHolder,
                new RecipeHolder<>(ResourceLocation.parse("minecraft:shield"), vanillaShield),
                new RecipeHolder<>(ResourceLocation.parse("minecraft:bread"), vanillaBread),
                new RecipeHolder<>(
                        ResourceLocation.parse("minecraft:armor_dye"),
                        new ArmorDyeRecipe(CraftingBookCategory.EQUIPMENT))));

        PackResources vanillaPack = StubPackResources.vanilla();
        PackResources createPack = StubPackResources.mod("create");
        PackResources mekPack = StubPackResources.mod("mekanism");
        StubResourceManager rmGen1 = new StubResourceManager(Map.of(
                ResourceLocation.parse("create:recipe/mixing/brass_ingot.json"), List.of(dummyResource(createPack)),
                ResourceLocation.parse("create:recipe/crushing/raw_copper.json"), List.of(dummyResource(createPack)),
                ResourceLocation.parse("mekanism:recipe/metallurgic_infusing/alloy/infused.json"),
                        List.of(dummyResource(mekPack)),
                ResourceLocation.parse("minecraft:recipe/shield.json"), List.of(dummyResource(vanillaPack)),
                ResourceLocation.parse("minecraft:recipe/bread.json"), List.of(dummyResource(vanillaPack))));

        ProbeCaptureReport gen1 = PathARecipeProbe.captureFrom(
                mgrGen1, registries, rmGen1, 1L, ProbeOptions.FULL_PATH_A);

        writeReport("poc_capture_gen1.json", ProbeModels.toJson(gen1));

        assertEquals(6, gen1.totalRecipes());
        assertEquals(2, gen1.supportedCount()); // shield, bread
        assertEquals(3, gen1.partialCount());   // brass_ingot, raw_copper, alloy/infused
        assertEquals(1, gen1.unsupportedCount()); // armor_dye

        // 1. Primary sample: create:mixing/brass_ingot
        ProbeRecipeResult brass = find(gen1, "create:mixing/brass_ingot");
        assertEquals("create:mixing", brass.recipeType());
        assertEquals("mod:mod/create", brass.source());
        assertFalse(brass.datapackModifiedOrAdded());
        assertEquals(ProbeSupportLevel.PARTIAL, brass.supportLevel());
        assertEquals("recipe_codec", brass.extractionPath());
        assertEquals(2, brass.inputs().size());
        assertEquals("c:ingots/copper", brass.inputs().get(0).idOrTag());
        assertEquals(1, brass.inputs().get(0).countOrAmount());
        assertTrue(brass.inputs().get(0).alternatives().contains("minecraft:copper_ingot"));
        assertEquals("c:ingots/zinc", brass.inputs().get(1).idOrTag());
        assertTrue(brass.inputs().get(1).alternatives().contains("create:zinc_ingot"));
        assertEquals(1, brass.outputs().size());
        assertEquals("create:brass_ingot", brass.outputs().get(0).itemOrFluidId());
        assertEquals(2, brass.outputs().get(0).countOrAmount());
        assertEquals(1.0, brass.outputs().get(0).chance(), 0.001);
        assertEquals("heated", brass.mechanics().get("heat_requirement"));
        assertTrue(brass.unsupportedMechanics().contains("heat_required"));
        assertTrue(brass.unsupportedMechanics().contains("kinetic_energy"));
        assertTrue(brass.missingFields().contains("machine_kinetic_rpm_minimum"));
        assertTrue(brass.missingFields().contains("machine_placement_basin_below_processor"));

        // 2. Chance-output sample: create:crushing/raw_copper
        ProbeRecipeResult rawCopper = find(gen1, "create:crushing/raw_copper");
        assertEquals(ProbeSupportLevel.PARTIAL, rawCopper.supportLevel());
        assertEquals(2, rawCopper.outputs().size());
        assertEquals("create:crushed_raw_copper", rawCopper.outputs().get(0).itemOrFluidId());
        assertEquals(1.0, rawCopper.outputs().get(0).chance(), 0.001);
        assertEquals("create:experience_nugget", rawCopper.outputs().get(1).itemOrFluidId());
        assertEquals(0.75, rawCopper.outputs().get(1).chance(), 0.001);
        assertEquals(400, rawCopper.mechanics().get("processing_time"));
        assertTrue(rawCopper.unsupportedMechanics().contains("chance_based_output"));

        // 3. Secondary sample: mekanism:metallurgic_infusing/alloy/infused
        ProbeRecipeResult mek = find(gen1, "mekanism:metallurgic_infusing/alloy/infused");
        assertEquals("mekanism:metallurgic_infusing", mek.recipeType());
        assertEquals("mod:mod/mekanism", mek.source());
        assertEquals(ProbeSupportLevel.PARTIAL, mek.supportLevel());
        assertEquals("recipe_codec", mek.extractionPath());
        assertEquals(2, mek.inputs().size());
        ProbeInputSpec mekItemIn = mek.inputs().get(0);
        assertEquals("TAG", mekItemIn.kind());
        assertEquals("c:ingots/copper", mekItemIn.idOrTag());
        assertEquals(1, mekItemIn.countOrAmount());
        assertEquals("item", mekItemIn.unit());
        assertTrue(mekItemIn.alternatives().contains("minecraft:copper_ingot"));
        ProbeInputSpec mekChemIn = mek.inputs().get(1);
        assertEquals("CHEMICAL", mekChemIn.kind());
        assertEquals("#mekanism:redstone", mekChemIn.idOrTag());
        assertEquals(10, mekChemIn.countOrAmount());
        assertEquals("chemical_mb", mekChemIn.unit());
        assertEquals("mekanism:alloy_infused", mek.outputs().get(0).itemOrFluidId());
        assertEquals(1, mek.outputs().get(0).countOrAmount());
        assertEquals(Boolean.FALSE, mek.mechanics().get("per_tick_usage"));
        assertTrue(mek.unsupportedMechanics().contains("gas_or_chemical_mechanics"));
        assertTrue(mek.unsupportedMechanics().contains("energy_required"));
        assertTrue(mek.missingFields().contains("machine_energy_fe_per_tick"));

        // 4. Fluid-only Create recipe: getResultItem() is ItemStack.EMPTY, yet Recipe.CODEC recovers fluid output!
        JsonObject lavaJson = ProbeTestFixtures.loadFixtureJson("create_mixing_lava_from_cobble.json");
        RecipeHolder<?> lavaHolder = ProbeTestFixtures.parseViaRecipeManager(
                "create:mixing/lava_from_cobble", lavaJson, registries);
        assertTrue(lavaHolder.value().getResultItem(registries).isEmpty(), "Fluid-only recipe returns EMPTY ItemStack");

        RecipeManager fluidMgr = new RecipeManager(registries);
        fluidMgr.replaceRecipes(List.of(lavaHolder));
        ProbeCaptureReport fluidReport = PathARecipeProbe.captureFrom(
                fluidMgr,
                registries,
                new StubResourceManager(Map.of(
                        ResourceLocation.parse("create:recipe/mixing/lava_from_cobble.json"),
                                List.of(dummyResource(createPack)))),
                3L,
                ProbeOptions.FULL_PATH_A);
        writeReport("poc_capture_fluid_mixing.json", ProbeModels.toJson(fluidReport));
        ProbeRecipeResult lavaRec = find(fluidReport, "create:mixing/lava_from_cobble");
        assertEquals(ProbeSupportLevel.PARTIAL, lavaRec.supportLevel());
        assertEquals("recipe_codec", lavaRec.extractionPath());
        assertEquals("FLUID", lavaRec.outputs().get(0).kind());
        assertEquals("minecraft:lava", lavaRec.outputs().get(0).itemOrFluidId());
        assertEquals(50, lavaRec.outputs().get(0).countOrAmount());
        assertEquals("mB", lavaRec.outputs().get(0).unit());
        assertEquals("superheated", lavaRec.mechanics().get("heat_requirement"));
        assertTrue(lavaRec.unsupportedMechanics().contains("fluid_mechanics"));
        assertFalse(lavaRec.unsupportedMechanics().contains("dynamic_or_non_item_output"));

        // Also verify fluid-ingredient schema normalization (NeoForge "neoforge:tag" + "neoforge:single")
        JsonObject teaSchema = JsonParser.parseString("""
                {
                  "type": "create:mixing",
                  "heat_requirement": "heated",
                  "ingredients": [
                    {"tag": "c:cobblestones"},
                    {"type": "neoforge:single", "amount": 250, "fluid": "minecraft:water"},
                    {"type": "neoforge:tag", "amount": 250, "tag": "c:milk"}
                  ],
                  "results": [{"amount": 500, "id": "create:tea"}]
                }
                """).getAsJsonObject();
        var teaParsed = CodecRecipeSchemaExtractor.extractFromEncodedJson(teaSchema);
        assertEquals(3, teaParsed.inputs().size());
        assertEquals("TAG", teaParsed.inputs().get(0).kind());
        assertEquals("FLUID", teaParsed.inputs().get(1).kind());
        assertEquals(250, teaParsed.inputs().get(1).countOrAmount());
        assertEquals("FLUID", teaParsed.inputs().get(2).kind());
        assertEquals("#c:milk", teaParsed.inputs().get(2).idOrTag());
        assertEquals(250, teaParsed.inputs().get(2).countOrAmount());

        // 5. Genuine CustomRecipe stays UNSUPPORTED
        ProbeRecipeResult armorDye = find(gen1, "minecraft:armor_dye");
        assertEquals(ProbeSupportLevel.UNSUPPORTED, armorDye.supportLevel());
        assertEquals("custom_dynamic_gated", armorDye.extractionPath());
        assertTrue(armorDye.outputs().get(0).dynamicOrEmpty());
        assertTrue(armorDye.unsupportedMechanics().contains("dynamic_special_crafting"));

        // 6. Gen 2 Reload: datapack overrides create:mixing/brass_ingot (count=4, superheated) & minecraft:shield, removes bread
        JsonObject brassOverrideJson = brassJson.deepCopy();
        brassOverrideJson.addProperty("heat_requirement", "superheated");
        brassOverrideJson.getAsJsonArray("results").get(0).getAsJsonObject().addProperty("count", 4);
        RecipeHolder<?> brassOverrideHolder = ProbeTestFixtures.parseViaRecipeManager(
                "create:mixing/brass_ingot", brassOverrideJson, registries);

        ShapedRecipe dpShield = new ShapedRecipe(
                "",
                CraftingBookCategory.EQUIPMENT,
                ShapedRecipePattern.of(Map.of('D', Ingredient.of(Items.DIAMOND)), "D"),
                new ItemStack(Items.SHIELD, 1));
        ShapedRecipe dpCustomAlloy = new ShapedRecipe(
                "",
                CraftingBookCategory.MISC,
                ShapedRecipePattern.of(Map.of('C', Ingredient.of(Items.COPPER_INGOT)), "C"),
                new ItemStack(Items.GOLD_INGOT, 1));

        RecipeManager mgrGen2 = new RecipeManager(registries);
        mgrGen2.replaceRecipes(List.of(
                brassOverrideHolder,
                copperHolder,
                mekHolder,
                new RecipeHolder<>(ResourceLocation.parse("minecraft:shield"), dpShield),
                new RecipeHolder<>(ResourceLocation.parse("custompack:copper_transmute"), dpCustomAlloy),
                new RecipeHolder<>(
                        ResourceLocation.parse("minecraft:armor_dye"),
                        new ArmorDyeRecipe(CraftingBookCategory.EQUIPMENT))));

        PackResources dpPack = StubPackResources.datapack("aria_compat_pack");
        StubResourceManager rmGen2 = new StubResourceManager(Map.of(
                ResourceLocation.parse("create:recipe/mixing/brass_ingot.json"),
                        List.of(dummyResource(createPack), dummyResource(dpPack)),
                ResourceLocation.parse("create:recipe/crushing/raw_copper.json"),
                        List.of(dummyResource(createPack)),
                ResourceLocation.parse("mekanism:recipe/metallurgic_infusing/alloy/infused.json"),
                        List.of(dummyResource(mekPack)),
                ResourceLocation.parse("minecraft:recipe/shield.json"),
                        List.of(dummyResource(vanillaPack), dummyResource(dpPack)),
                ResourceLocation.parse("custompack:recipe/copper_transmute.json"),
                        List.of(dummyResource(dpPack))));

        ProbeCaptureReport gen2 = PathARecipeProbe.captureFrom(
                mgrGen2, registries, rmGen2, 2L, ProbeOptions.FULL_PATH_A);
        writeReport("poc_capture_gen2_reload.json", ProbeModels.toJson(gen2));

        assertEquals(2L, gen2.generation());
        assertNull(findOrNull(gen2, "minecraft:bread"), "Removed recipe must vanish on reload");

        ProbeRecipeResult brassGen2 = find(gen2, "create:mixing/brass_ingot");
        assertEquals("datapack:file/aria_compat_pack", brassGen2.source());
        assertTrue(brassGen2.datapackModifiedOrAdded());
        assertFalse(brassGen2.overridesVanilla());
        assertEquals(4, brassGen2.outputs().get(0).countOrAmount());
        assertEquals("superheated", brassGen2.mechanics().get("heat_requirement"));

        ProbeRecipeResult shieldGen2 = find(gen2, "minecraft:shield");
        assertTrue(shieldGen2.datapackModifiedOrAdded());
        assertTrue(shieldGen2.overridesVanilla());
        assertEquals("datapack:file/aria_compat_pack", shieldGen2.source());
        assertEquals("minecraft:diamond", shieldGen2.inputs().get(0).idOrTag());

        ProbeRecipeResult customAdded = find(gen2, "custompack:copper_transmute");
        assertEquals(ProbeSupportLevel.SUPPORTED, customAdded.supportLevel());
        assertTrue(customAdded.datapackModifiedOrAdded());
    }

    @Test
    void verifiesOptionalDependencyPresentVsMissingWithoutNoClassDefFoundError() throws IOException {
        // 1. Real read-only JAR class presence detection via isolated URLClassLoader
        Path modsDir = Path.of(System.getProperty("probe.modsDir", "/home/wangziyi_google_com/aria/mod/.gametest_mods"));
        Path createJar = modsDir.resolve("create-1.21.1-6.0.10.jar");
        Path mekJar = modsDir.resolve("Mekanism-1.21.1-10.7.19.85.jar");

        AdapterAvailability withoutMods = OptionalModAdapter.detectAvailability(
                new URLClassLoader(new URL[0], PathARecipeProbe.class.getClassLoader()));
        assertFalse(withoutMods.createPresent());
        assertFalse(withoutMods.mekanismPresent());

        AdapterAvailability withRealModJars;
        try (URLClassLoader modLoader = new URLClassLoader(
                new URL[] {createJar.toUri().toURL(), mekJar.toUri().toURL()},
                PathARecipeProbe.class.getClassLoader())) {
            withRealModJars = OptionalModAdapter.detectAvailability(modLoader);
        }
        assertTrue(withRealModJars.createPresent(), "Create ProcessingRecipe class detected in real JAR");
        assertTrue(withRealModJars.mekanismPresent(), "Mekanism ItemStackChemicalToObjectRecipe detected in real JAR");

        // 2. Fallback behavior when Recipe.CODEC is unavailable/disabled:
        //    Compare OptionalModAdapter PRESENT vs MISSING on real Create/Mekanism-shaped Recipe instances.
        JsonObject brassJson = ProbeTestFixtures.loadFixtureJson("create_mixing_brass_ingot.json");
        JsonObject copperJson = ProbeTestFixtures.loadFixtureJson("create_crushing_raw_copper.json");
        JsonObject mekJson = ProbeTestFixtures.loadFixtureJson("mekanism_metallurgic_alloy_infused.json");

        RecipeHolder<?> brassHolder = ProbeTestFixtures.parseViaRecipeManager(
                "create:mixing/brass_ingot", brassJson, registries);
        RecipeHolder<?> copperHolder = ProbeTestFixtures.parseViaRecipeManager(
                "create:crushing/raw_copper", copperJson, registries);
        RecipeHolder<?> mekHolder = ProbeTestFixtures.parseViaRecipeManager(
                "mekanism:metallurgic_infusing/alloy/infused", mekJson, registries);

        RecipeManager mgr = new RecipeManager(registries);
        mgr.replaceRecipes(List.of(brassHolder, copperHolder, mekHolder));

        PackResources createPack = StubPackResources.mod("create");
        PackResources mekPack = StubPackResources.mod("mekanism");
        StubResourceManager rm = new StubResourceManager(Map.of(
                ResourceLocation.parse("create:recipe/mixing/brass_ingot.json"), List.of(dummyResource(createPack)),
                ResourceLocation.parse("create:recipe/crushing/raw_copper.json"), List.of(dummyResource(createPack)),
                ResourceLocation.parse("mekanism:recipe/metallurgic_infusing/alloy/infused.json"),
                        List.of(dummyResource(mekPack))));

        // Case A: Recipe.CODEC unavailable, OptionalModAdapter PRESENT
        ProbeCaptureReport adapterOnly = PathARecipeProbe.captureFrom(
                mgr, registries, rm, 10L, new ProbeOptions(false, true, PathARecipeProbeTest.class.getClassLoader()));
        ProbeRecipeResult brassAdapter = find(adapterOnly, "create:mixing/brass_ingot");
        assertEquals("optional_mod_adapter:create", brassAdapter.extractionPath());
        assertEquals(ProbeSupportLevel.PARTIAL, brassAdapter.supportLevel());
        assertEquals("heated", brassAdapter.mechanics().get("heat_requirement"));
        assertEquals(2, find(adapterOnly, "create:crushing/raw_copper").outputs().size());
        assertEquals(0.75, find(adapterOnly, "create:crushing/raw_copper").outputs().get(1).chance(), 0.001);

        ProbeRecipeResult mekAdapter = find(adapterOnly, "mekanism:metallurgic_infusing/alloy/infused");
        assertEquals("optional_mod_adapter:mekanism", mekAdapter.extractionPath());
        assertEquals(ProbeSupportLevel.PARTIAL, mekAdapter.supportLevel());
        assertEquals(2, mekAdapter.inputs().size());
        assertEquals(10, mekAdapter.inputs().get(1).countOrAmount());
        assertEquals(Boolean.FALSE, mekAdapter.mechanics().get("per_tick_usage"));

        // Case B: Recipe.CODEC unavailable AND OptionalModAdapter MISSING
        ProbeCaptureReport missingDepFallback = PathARecipeProbe.captureFrom(
                mgr, registries, rm, 11L, new ProbeOptions(false, false, null));

        ProbeRecipeResult brassMissing = find(missingDepFallback, "create:mixing/brass_ingot");
        assertEquals("standard_recipe_fallback", brassMissing.extractionPath());
        assertEquals(ProbeSupportLevel.PARTIAL, brassMissing.supportLevel());
        assertEquals(2, brassMissing.outputs().get(0).countOrAmount());
        assertTrue(brassMissing.missingFields().contains("recipe_codec_disabled"));
        assertTrue(brassMissing.missingFields().contains("optional_mod_adapter_unavailable:create"));
        assertTrue(brassMissing.missingFields().contains("heat_requirement"));

        ProbeRecipeResult rawCopperMissing = find(missingDepFallback, "create:crushing/raw_copper");
        assertEquals(1, rawCopperMissing.outputs().size(), "Fallback getResultItem only sees primary output");
        assertTrue(rawCopperMissing.missingFields().contains("secondary_chance_outputs"));

        ProbeRecipeResult mekMissing = find(missingDepFallback, "mekanism:metallurgic_infusing/alloy/infused");
        assertEquals("standard_recipe_fallback", mekMissing.extractionPath());
        assertEquals(ProbeSupportLevel.UNSUPPORTED, mekMissing.supportLevel());
        assertEquals("mekanism:alloy_infused", mekMissing.outputs().get(0).itemOrFluidId());
        assertTrue(mekMissing.inputs().isEmpty());
        assertTrue(mekMissing.missingFields().contains("optional_mod_adapter_unavailable:mekanism"));
        assertTrue(mekMissing.missingFields().contains("chemical_input"));
        assertTrue(mekMissing.missingFields().contains("inputs_unextractable"));

        Map<String, Object> matrixReport = new LinkedHashMap<>();
        matrixReport.put("urlClassLoaderDetection_withoutModJars", withoutMods);
        matrixReport.put("urlClassLoaderDetection_withRealModJars", withRealModJars);
        matrixReport.put("codecDisabled_optionalAdapterPresent", adapterOnly);
        matrixReport.put("codecDisabled_optionalAdapterMissing", missingDepFallback);

        // Case C: Real Recipe.CODEC DataResult.error(...) failure with OptionalModAdapter MISSING
        ProbeMekInfusingRecipe realFailingCodecMek = new ProbeMekInfusingRecipe(
                SizedIngredient.of(net.minecraft.tags.TagKey.create(
                        net.minecraft.core.registries.Registries.ITEM,
                        ResourceLocation.parse("c:ingots/copper")), 1),
                new ProbeTestFixtures.ProbeChemicalInput(10, "mekanism:redstone"),
                new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                        ResourceLocation.parse("mekanism:alloy_infused")), 1),
                false,
                ProbeTestFixtures.nonEncodableMekSerializer);
        RecipeManager failingMgr = new RecipeManager(registries);
        failingMgr.replaceRecipes(List.of(new RecipeHolder<>(
                ResourceLocation.parse("mekanism:metallurgic_infusing/alloy/infused"),
                realFailingCodecMek)));
        ProbeCaptureReport realCodecErrorReport = PathARecipeProbe.captureFrom(
                failingMgr,
                registries,
                new StubResourceManager(Map.of(
                        ResourceLocation.parse("mekanism:recipe/metallurgic_infusing/alloy/infused.json"),
                                List.of(dummyResource(mekPack)))),
                12L,
                new ProbeOptions(true, false, null));
        ProbeRecipeResult realCodecErrorRec = find(realCodecErrorReport, "mekanism:metallurgic_infusing/alloy/infused");
        assertEquals("standard_recipe_fallback", realCodecErrorRec.extractionPath());
        assertEquals(ProbeSupportLevel.UNSUPPORTED, realCodecErrorRec.supportLevel());
        assertTrue(realCodecErrorRec.missingFields().contains("recipe_codec_unavailable_or_failed"));
        assertTrue(realCodecErrorRec.missingFields().contains("optional_mod_adapter_unavailable:mekanism"));
        matrixReport.put("realCodecError_optionalAdapterMissing", realCodecErrorReport);

        writeReport("poc_optional_dep_matrix.json", ProbeModels.toJson(matrixReport));
    }

    private static Resource dummyResource(PackResources pack) {
        return new Resource(pack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)));
    }

    private static ProbeRecipeResult find(ProbeCaptureReport report, String recipeId) {
        ProbeRecipeResult found = findOrNull(report, recipeId);
        assertNotNull(found, "Expected recipe " + recipeId);
        return found;
    }

    private static ProbeRecipeResult findOrNull(ProbeCaptureReport report, String recipeId) {
        return report.recipes().stream().filter(r -> recipeId.equals(r.id())).findFirst().orElse(null);
    }

    private static void writeReport(String filename, String json) throws IOException {
        Path reportDir = Path.of(System.getProperty("probe.reportDir", "build/reports"));
        Files.createDirectories(reportDir);
        Files.writeString(reportDir.resolve(filename), json, StandardCharsets.UTF_8);
    }
}
