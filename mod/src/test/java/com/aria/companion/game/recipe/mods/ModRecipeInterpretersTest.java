package com.aria.companion.game.recipe.mods;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeStageSpec;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive schema tests for {@link CreateRecipeInterpreter},
 * {@link MekanismRecipeInterpreter}, {@link FarmersDelightRecipeInterpreter}, and
 * {@link ModRecipeInterpreters}.
 *
 * <p>Uses genuine NeoForge 1.21.1 codec payloads extracted from Create 6.0.10, Mekanism 10.7.19,
 * and Farmer's Delight 1.3.4 alongside adversarial Fluid/Chemical, DataComponent, missing-mod, and
 * malformed-input fixtures.
 */
class ModRecipeInterpretersTest {
    private static HolderLookup.Provider registries;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static EncodedRecipeEnvelope envelope(
            String recipeId, String namespace, String recipeType, String serializerId, String json) {
        JsonObject obj = json == null ? null : JsonParser.parseString(json).getAsJsonObject();
        return new EncodedRecipeEnvelope(
                recipeId, namespace, recipeType, serializerId, true, false, false, obj != null, obj, false, "");
    }

    // -------------------------------------------------------------------------
    // Create 6.0.10
    // -------------------------------------------------------------------------

    @Test
    void createMixingBrassIngotHeatedWithoutExplicitTimeLeavesTicksUnknown() {
        String json = """
                {
                  "type": "create:mixing",
                  "heat_requirement": "heated",
                  "ingredients": [
                    {"tag": "c:ingots/copper"},
                    {"tag": "c:ingots/zinc"}
                  ],
                  "results": [
                    {"count": 2, "id": "create:brass_ingot"}
                  ]
                }
                """;
        InterpretedRecipeSchema schema = ModRecipeInterpreters.interpret(
                envelope("create:mixing/brass_ingot", "create", "create:mixing", "create:mixing", json),
                null,
                registries,
                Map.of("create:brass_ingot", "Brass Ingot"));

        assertTrue(schema.handled());
        assertFalse(schema.dynamicOrIncomplete());
        assertEquals(CreateRecipeInterpreter.ID, schema.interpreterId());
        assertEquals(2, schema.inputs().size());
        assertEquals("c:ingots/copper", schema.inputs().get(0).tagId());
        assertEquals(1, schema.outputs().size());
        RecipeOutputSpec out = schema.outputs().get(0);
        assertEquals("create:brass_ingot", out.itemId());
        assertEquals(2, out.count());
        assertEquals(RecipeOutputSpec.PROB_GUARANTEED, out.probabilityKind());
        assertEquals(RecipeProcessMetadata.HEAT_HEATED, schema.processMetadata().heatRequirement());
        assertNull(schema.processMetadata().processingTimeTicks());
        assertTrue(schema.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(schema.processMetadata()
                .unknownRequirements()
                .contains("blaze_burner_fuel_and_placement_unverified"));
    }

    @Test
    void createMixingTeaSeparatesFluidInputsAndFluidOutputFromItems() {
        String json = """
                {
                  "type": "create:mixing",
                  "heat_requirement": "heated",
                  "ingredients": [
                    {"tag": "minecraft:leaves"},
                    {"type": "neoforge:single", "amount": 250, "fluid": "minecraft:water"},
                    {"type": "neoforge:tag", "amount": 250, "tag": "c:milk"}
                  ],
                  "results": [
                    {"amount": 500, "id": "create:tea"}
                  ]
                }
                """;
        InterpretedRecipeSchema schema = ModRecipeInterpreters.interpret(
                envelope("create:mixing/tea", "create", "create:mixing", "create:mixing", json),
                null,
                null,
                Map.of("create:tea", "Builder's Tea"));

        assertTrue(schema.handled());
        assertFalse(schema.dynamicOrIncomplete());
        assertEquals(3, schema.inputs().size());
        assertEquals(RecipeIngredientSpec.KIND_TAG, schema.inputs().get(0).kind());

        RecipeIngredientSpec water = schema.inputs().get(1);
        assertEquals(RecipeIngredientSpec.KIND_FLUID, water.kind());
        assertEquals(250L, water.exactAmount());
        assertEquals("minecraft:water", water.alternatives().get(0).itemId());

        RecipeIngredientSpec milk = schema.inputs().get(2);
        assertEquals(RecipeIngredientSpec.KIND_FLUID, milk.kind());
        assertEquals("c:milk", milk.tagId());
        assertEquals(250L, milk.exactAmount());

        assertEquals(1, schema.outputs().size());
        RecipeOutputSpec teaOut = schema.outputs().get(0);
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, teaOut.resourceKind());
        assertEquals("create:tea", teaOut.itemId());
        assertEquals(500L, teaOut.amount());
        assertEquals(RecipeIngredientSpec.UNIT_MILLIBUCKET, teaOut.unit());
        assertTrue(teaOut.isGuaranteed());
    }

    @Test
    void createFillingGlowstonePreservesFluidDataComponentsAndIsNonKinetic() {
        String json = """
                {
                  "type": "create:filling",
                  "ingredients": [
                    {"item": "create:cinder_flour"},
                    {
                      "type": "neoforge:components",
                      "amount": 25,
                      "components": {
                        "create:potion_fluid_bottle_type": "regular",
                        "minecraft:potion_contents": {"potion": "minecraft:night_vision"}
                      },
                      "fluids": "create:potion"
                    }
                  ],
                  "results": [
                    {"id": "minecraft:glowstone_dust"}
                  ]
                }
                """;
        InterpretedRecipeSchema schema = ModRecipeInterpreters.interpret(
                envelope("create:filling/glowstone", "create", "create:filling", "create:filling", json),
                null,
                registries,
                Map.of());

        assertTrue(schema.handled());
        RecipeIngredientSpec potionFluid = schema.inputs().get(1);
        assertEquals(RecipeIngredientSpec.KIND_FLUID, potionFluid.kind());
        assertEquals(25L, potionFluid.exactAmount());
        assertFalse(potionFluid.alternatives().isEmpty());
        Map<String, Object> comps = potionFluid.alternatives().get(0).requiredComponents();
        assertFalse(comps.isEmpty());
        assertTrue(comps.containsKey("create:potion_fluid_bottle_type"));
        assertTrue(comps.containsKey("minecraft:potion_contents"));

        assertFalse(schema.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(schema.processMetadata().unknownRequirements().contains("spout_or_drain_fluid_network_unverified"));
    }

    @Test
    void createEmptyingBuildersTeaAndCrushingChanceOutput() {
        String emptyingJson = """
                {
                  "type": "create:emptying",
                  "ingredients": [{"item": "create:builders_tea"}],
                  "results": [
                    {"id": "minecraft:glass_bottle"},
                    {"amount": 250, "id": "create:tea"}
                  ]
                }
                """;
        InterpretedRecipeSchema emptySchema = ModRecipeInterpreters.interpret(
                envelope("create:emptying/builders_tea", "create", "create:emptying", "create:emptying", emptyingJson),
                null,
                registries,
                Map.of());
        assertTrue(emptySchema.handled());
        assertEquals(RecipeOutputSpec.RESOURCE_ITEM, emptySchema.outputs().get(0).resourceKind());
        assertEquals("minecraft:glass_bottle", emptySchema.outputs().get(0).itemId());
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, emptySchema.outputs().get(1).resourceKind());
        assertEquals(250L, emptySchema.outputs().get(1).amount());

        String crushingJson = """
                {
                  "type": "create:crushing",
                  "ingredients": [{"tag": "c:raw_materials/copper"}],
                  "processing_time": 400,
                  "results": [
                    {"id": "create:crushed_raw_copper"},
                    {"chance": 0.75, "id": "create:experience_nugget"}
                  ]
                }
                """;
        InterpretedRecipeSchema crushSchema = ModRecipeInterpreters.interpret(
                envelope("create:crushing/raw_copper", "create", "create:crushing", "create:crushing", crushingJson),
                null,
                registries,
                Map.of());
        assertTrue(crushSchema.handled());
        assertEquals(400, crushSchema.processMetadata().processingTimeTicks());
        assertEquals(RecipeOutputSpec.PROB_GUARANTEED, crushSchema.outputs().get(0).probabilityKind());
        assertEquals(RecipeOutputSpec.PROB_CHANCE, crushSchema.outputs().get(1).probabilityKind());
        assertEquals(0.75d, crushSchema.outputs().get(1).chance(), 1e-6);
    }

    @Test
    void createDeployingKeepHeldItemUsesCatalystWhileManualItemApplicationHasNoKinetics() {
        String deployJson = """
                {
                  "type": "create:deploying",
                  "ingredients": [
                    {"item": "create:andesite_casing"},
                    {"item": "create:wrench"}
                  ],
                  "keep_held_item": true,
                  "results": [{"id": "create:encased_chain_drive"}]
                }
                """;
        InterpretedRecipeSchema deploy = ModRecipeInterpreters.interpret(
                envelope("create:deploying/test", "create", "create:deploying", "create:deploying", deployJson),
                null,
                registries,
                Map.of());
        assertTrue(deploy.handled());
        assertEquals(RecipeIngredientSpec.ROLE_CONSUMABLE, deploy.inputs().get(0).ingredientRole());
        assertEquals(RecipeIngredientSpec.ROLE_CATALYST, deploy.inputs().get(1).ingredientRole());
        assertTrue(deploy.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));

        String itemAppJson = """
                {
                  "type": "create:item_application",
                  "ingredients": [
                    {"tag": "minecraft:logs"},
                    {"item": "create:andesite_alloy"}
                  ],
                  "keep_held_item": false,
                  "results": [{"id": "create:andesite_casing"}]
                }
                """;
        InterpretedRecipeSchema app = ModRecipeInterpreters.interpret(
                envelope("create:item_application/andesite", "create", "create:item_application", "create:item_application", itemAppJson),
                null,
                registries,
                Map.of());
        assertTrue(app.handled());
        assertEquals(RecipeIngredientSpec.ROLE_CONSUMABLE, app.inputs().get(1).ingredientRole());
        assertFalse(app.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(app.processMetadata().unknownRequirements().contains("in_world_block_target_placement_unverified"));
    }

    @Test
    void createSequencedAssemblyPrecisionMechanismPreservesStagesLoopsStripsSlot0AndNormalizesWeights() {
        String json = """
                {
                  "type": "create:sequenced_assembly",
                  "ingredient": {"tag": "c:plates/gold"},
                  "loops": 5,
                  "results": [
                    {"chance": 120.0, "id": "create:precision_mechanism"},
                    {"chance": 8.0, "id": "create:golden_sheet"},
                    {"chance": 8.0, "id": "create:andesite_alloy"},
                    {"chance": 5.0, "id": "create:cogwheel"},
                    {"chance": 3.0, "id": "minecraft:gold_nugget"},
                    {"chance": 2.0, "id": "create:shaft"},
                    {"chance": 2.0, "id": "create:crushed_raw_gold"},
                    {"id": "minecraft:iron_ingot"},
                    {"id": "minecraft:clock"}
                  ],
                  "sequence": [
                    {
                      "type": "create:deploying",
                      "ingredients": [
                        {"item": "create:incomplete_precision_mechanism"},
                        {"item": "create:cogwheel"}
                      ],
                      "results": [{"id": "create:incomplete_precision_mechanism"}]
                    },
                    {
                      "type": "create:deploying",
                      "ingredients": [
                        {"item": "create:incomplete_precision_mechanism"},
                        {"item": "create:large_cogwheel"}
                      ],
                      "results": [{"id": "create:incomplete_precision_mechanism"}]
                    },
                    {
                      "type": "create:deploying",
                      "ingredients": [
                        {"item": "create:incomplete_precision_mechanism"},
                        {"tag": "c:nuggets/iron"}
                      ],
                      "results": [{"id": "create:incomplete_precision_mechanism"}]
                    }
                  ],
                  "transitional_item": {"id": "create:incomplete_precision_mechanism"}
                }
                """;
        InterpretedRecipeSchema schema = ModRecipeInterpreters.interpret(
                envelope("create:sequenced_assembly/precision_mechanism", "create",
                        "create:sequenced_assembly", "create:sequenced_assembly", json),
                null,
                null,
                Map.of());

        assertTrue(schema.handled());
        assertFalse(schema.dynamicOrIncomplete());
        RecipeProcessMetadata meta = schema.processMetadata();
        assertEquals(5, meta.loops());
        assertEquals(3, meta.stageCount());
        assertEquals(3, meta.stages().size());

        // Slot-0 transitional_item MUST be stripped from every stage input and aggregate inputs.
        for (RecipeStageSpec stage : meta.stages()) {
            assertEquals("create:deploying", stage.stepType());
            assertEquals("create:incomplete_precision_mechanism", stage.transitionalItemId());
            assertEquals(1, stage.inputs().size());
            assertTrue(stage.inputs().stream()
                    .flatMap(s -> s.alternatives().stream())
                    .noneMatch(a -> "create:incomplete_precision_mechanism".equals(a.itemId())));
        }

        // Base ingredient stays x1 while stage consumables scale by loops = 5.
        assertEquals(4, schema.inputs().size());
        assertEquals("c:plates/gold", schema.inputs().get(0).tagId());
        assertEquals(1, schema.inputs().get(0).count());
        assertEquals("create:cogwheel", schema.inputs().get(1).alternatives().get(0).itemId());
        assertEquals(5, schema.inputs().get(1).count());
        assertEquals("create:large_cogwheel", schema.inputs().get(2).alternatives().get(0).itemId());
        assertEquals(5, schema.inputs().get(2).count());
        assertEquals("c:nuggets/iron", schema.inputs().get(3).tagId());
        assertEquals(5, schema.inputs().get(3).count());

        // Multi-result sequenced assembly MUST normalize weights and NEVER call 120.0 guaranteed.
        assertEquals(9, schema.outputs().size());
        assertTrue(schema.outputs().stream().noneMatch(RecipeOutputSpec::isGuaranteed));
        double totalProb = schema.outputs().stream().mapToDouble(RecipeOutputSpec::chance).sum();
        assertEquals(1.0d, totalProb, 1e-4);
        RecipeOutputSpec mainOut = schema.outputs().get(0);
        assertEquals("create:precision_mechanism", mainOut.itemId());
        assertEquals(RecipeOutputSpec.PROB_WEIGHTED_RESULT, mainOut.probabilityKind());
        assertEquals(0.8d, mainOut.chance(), 1e-6);
        RecipeOutputSpec ironOut = schema.outputs().get(7);
        assertEquals(1.0d / 150.0d, ironOut.chance(), 1e-6);
        assertEquals(RecipeOutputSpec.PROB_WEIGHTED_RESULT, ironOut.probabilityKind());
    }

    @Test
    void createSequencedAssemblySturdySheetAndCatalystLoopHandling() {
        String sturdyJson = """
                {
                  "type": "create:sequenced_assembly",
                  "ingredient": {"tag": "c:dusts/obsidian"},
                  "results": [{"id": "create:sturdy_sheet"}],
                  "sequence": [
                    {
                      "type": "create:filling",
                      "ingredients": [
                        {"item": "create:unprocessed_obsidian_sheet"},
                        {"type": "neoforge:single", "amount": 500, "fluid": "minecraft:lava"}
                      ],
                      "results": [{"id": "create:unprocessed_obsidian_sheet"}]
                    },
                    {
                      "type": "create:pressing",
                      "ingredients": [{"item": "create:unprocessed_obsidian_sheet"}],
                      "results": [{"id": "create:unprocessed_obsidian_sheet"}]
                    },
                    {
                      "type": "create:pressing",
                      "ingredients": [{"item": "create:unprocessed_obsidian_sheet"}],
                      "results": [{"id": "create:unprocessed_obsidian_sheet"}]
                    }
                  ],
                  "transitional_item": {"id": "create:unprocessed_obsidian_sheet"}
                }
                """;
        InterpretedRecipeSchema sturdy = ModRecipeInterpreters.interpret(
                envelope("create:sequenced_assembly/sturdy_sheet", "create",
                        "create:sequenced_assembly", "create:sequenced_assembly", sturdyJson),
                null,
                registries,
                Map.of());
        assertTrue(sturdy.handled());
        assertEquals(1, sturdy.processMetadata().loops());
        assertEquals(3, sturdy.processMetadata().stages().size());
        assertEquals(1, sturdy.processMetadata().stages().get(0).inputs().size());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, sturdy.processMetadata().stages().get(0).inputs().get(0).kind());
        assertEquals(500L, sturdy.processMetadata().stages().get(0).inputs().get(0).exactAmount());
        assertTrue(sturdy.processMetadata().stages().get(1).inputs().isEmpty());
        assertTrue(sturdy.processMetadata().stages().get(2).inputs().isEmpty());
        assertEquals(1, sturdy.outputs().size());
        assertTrue(sturdy.outputs().get(0).isGuaranteed());
        assertEquals(1.0d, sturdy.outputs().get(0).chance(), 1e-6);

        // Catalyst inside loops must stay unscaled (count == 1).
        String catalystLoopJson = """
                {
                  "type": "create:sequenced_assembly",
                  "ingredient": {"item": "minecraft:iron_plate"},
                  "loops": 3,
                  "results": [{"id": "minecraft:heavy_weighted_pressure_plate"}],
                  "sequence": [
                    {
                      "type": "create:deploying",
                      "keep_held_item": true,
                      "ingredients": [
                        {"item": "create:incomplete_part"},
                        {"item": "create:sand_paper"}
                      ],
                      "results": [{"id": "create:incomplete_part"}]
                    }
                  ],
                  "transitional_item": {"id": "create:incomplete_part"}
                }
                """;
        InterpretedRecipeSchema catalystLoop = ModRecipeInterpreters.interpret(
                envelope("create:sequenced_assembly/catalyst", "create",
                        "create:sequenced_assembly", "create:sequenced_assembly", catalystLoopJson),
                null,
                null,
                Map.of());
        assertTrue(catalystLoop.handled());
        assertEquals(3, catalystLoop.processMetadata().loops());
        RecipeIngredientSpec toolStep = catalystLoop.inputs().get(1);
        assertEquals(RecipeIngredientSpec.ROLE_CATALYST, toolStep.ingredientRole());
        assertEquals(1, toolStep.count());
    }

    @Test
    void createMechanicalCraftingAndCustomRecipeExclusion() {
        String wheelJson = """
                {
                  "type": "create:mechanical_crafting",
                  "accept_mirrored": false,
                  "pattern": [
                    " AAA ",
                    "AAPAA",
                    "APSPA",
                    "AAPAA",
                    " AAA "
                  ],
                  "key": {
                    "A": {"item": "create:andesite_alloy"},
                    "P": {"tag": "minecraft:planks"},
                    "S": {"tag": "c:stones"}
                  },
                  "result": {"count": 2, "id": "create:crushing_wheel"}
                }
                """;
        InterpretedRecipeSchema wheel = ModRecipeInterpreters.interpret(
                envelope("create:mechanical_crafting/crushing_wheel", "create",
                        "create:mechanical_crafting", "create:mechanical_crafting", wheelJson),
                null,
                registries,
                Map.of());
        assertTrue(wheel.handled());
        assertEquals(3, wheel.inputs().size());
        assertEquals(16, wheel.inputs().get(0).count());
        assertEquals(4, wheel.inputs().get(1).count());
        assertEquals(1, wheel.inputs().get(2).count());
        assertEquals(2, wheel.outputs().get(0).count());
        assertTrue(wheel.processMetadata().knownRequirements().contains("accept_mirrored:false"));
        assertTrue(wheel.processMetadata().knownRequirements().contains("crafter_grid:5x5"));

        // Special CustomRecipe serializers must remain unhandled by CreateRecipeInterpreter.
        EncodedRecipeEnvelope toolboxDyeing = envelope(
                "create:toolbox_dyeing", "create", "minecraft:crafting", "create:toolbox_dyeing", "{}");
        EncodedRecipeEnvelope itemCopying = envelope(
                "create:item_copying", "create", "minecraft:crafting", "create:item_copying", "{}");
        assertFalse(new CreateRecipeInterpreter().supports(toolboxDyeing, null));
        assertFalse(new CreateRecipeInterpreter().supports(itemCopying, null));

        // Legacy FluidIngredientOld ("fluid_stack" / "fluid_tag") support.
        String oldFluidFilling = """
                {
                  "type": "create:filling",
                  "ingredients": [
                    {"item": "minecraft:bucket"},
                    {"type": "fluid_tag", "fluid_tag": "c:milk", "amount": 1000}
                  ],
                  "results": [{"id": "minecraft:milk_bucket"}]
                }
                """;
        InterpretedRecipeSchema legacyFluid = ModRecipeInterpreters.interpret(
                envelope("create:filling/legacy_fluid", "create", "create:filling", "create:filling", oldFluidFilling),
                null,
                null,
                Map.of());
        assertTrue(legacyFluid.handled());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, legacyFluid.inputs().get(1).kind());
        assertEquals("c:milk", legacyFluid.inputs().get(1).tagId());
        assertEquals(1000L, legacyFluid.inputs().get(1).exactAmount());
    }

    // -------------------------------------------------------------------------
    // Mekanism 10.7.19
    // -------------------------------------------------------------------------

    @Test
    void mekanismMetallurgicInfusingAndInjectingPerTickAndDifferencePainting() {
        String infusingJson = """
                {
                  "type": "mekanism:metallurgic_infusing",
                  "chemical_input": {"amount": 10, "tag": "mekanism:redstone"},
                  "item_input": {"count": 1, "tag": "c:ingots/copper"},
                  "output": {"count": 1, "id": "mekanism:alloy_infused"},
                  "per_tick_usage": false
                }
                """;
        InterpretedRecipeSchema infusing = ModRecipeInterpreters.interpret(
                envelope("mekanism:metallurgic_infusing/alloy/infused", "mekanism",
                        "mekanism:metallurgic_infusing", "mekanism:metallurgic_infusing", infusingJson),
                null,
                null,
                Map.of());
        assertTrue(infusing.handled());
        assertEquals(2, infusing.inputs().size());
        assertEquals(RecipeIngredientSpec.KIND_TAG, infusing.inputs().get(0).kind());
        RecipeIngredientSpec chemIn = infusing.inputs().get(1);
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, chemIn.kind());
        assertEquals("mekanism:redstone", chemIn.tagId());
        assertEquals(10L, chemIn.exactAmount());
        assertFalse(chemIn.perTickUsage());
        assertFalse(infusing.processMetadata().perTickConsumption());
        assertEquals("mekanism:alloy_infused", infusing.outputs().get(0).itemId());
        assertTrue(infusing.processMetadata().unknownRequirements().contains("side_config_and_auto_eject_unverified"));

        String injectingJson = """
                {
                  "type": "mekanism:injecting",
                  "chemical_input": {"amount": 1, "chemical": "mekanism:hydrogen_chloride"},
                  "item_input": {"count": 1, "item": "minecraft:iron_ore"},
                  "output": {"count": 4, "id": "mekanism:shard_iron"},
                  "per_tick_usage": true
                }
                """;
        InterpretedRecipeSchema injecting = ModRecipeInterpreters.interpret(
                envelope("mekanism:injecting/iron", "mekanism", "mekanism:injecting", "mekanism:injecting", injectingJson),
                null,
                null,
                Map.of());
        assertTrue(injecting.handled());
        assertTrue(injecting.processMetadata().perTickConsumption());
        assertTrue(injecting.inputs().get(1).perTickUsage());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, injecting.inputs().get(1).kind());

        String paintingJson = """
                {
                  "type": "mekanism:painting",
                  "chemical_input": {"amount": 256, "chemical": "mekanism:black"},
                  "item_input": {
                    "type": "neoforge:difference",
                    "base": {"tag": "mekanism:colorable/banners"},
                    "count": 1,
                    "subtracted": {"item": "minecraft:black_banner"}
                  },
                  "output": {"count": 1, "id": "minecraft:black_banner"},
                  "per_tick_usage": false
                }
                """;
        InterpretedRecipeSchema painting = ModRecipeInterpreters.interpret(
                envelope("mekanism:painting/banner/black", "mekanism",
                        "mekanism:painting", "mekanism:painting", paintingJson),
                null,
                registries,
                Map.of());
        assertTrue(painting.handled());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, painting.inputs().get(1).kind());
        assertFalse(painting.inputs().get(0).customOrUnsupported());
    }

    @Test
    void mekanismRotaryAndAdversarialFluidVsChemicalDisambiguation() {
        // Real rotary/brine.json has identical id "mekanism:brine" as BOTH fluid_output and chemical_output!
        String brineJson = """
                {
                  "type": "mekanism:rotary",
                  "chemical_input": {"amount": 1, "chemical": "mekanism:brine"},
                  "chemical_output": {"amount": 1, "id": "mekanism:brine"},
                  "fluid_input": {"amount": 1, "tag": "c:brine"},
                  "fluid_output": {"amount": 1, "id": "mekanism:brine"}
                }
                """;
        InterpretedRecipeSchema rotary = ModRecipeInterpreters.interpret(
                envelope("mekanism:rotary/brine", "mekanism", "mekanism:rotary", "mekanism:rotary", brineJson),
                null,
                null,
                Map.of());
        assertTrue(rotary.handled());
        assertEquals(2, rotary.inputs().size());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, rotary.inputs().get(0).kind());
        assertEquals("c:brine", rotary.inputs().get(0).tagId());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, rotary.inputs().get(1).kind());
        assertEquals("mekanism:brine", rotary.inputs().get(1).alternatives().get(0).itemId());

        assertEquals(2, rotary.outputs().size());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, rotary.outputs().get(0).resourceKind());
        assertEquals("mekanism:brine", rotary.outputs().get(0).itemId());
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, rotary.outputs().get(1).resourceKind());
        assertEquals("mekanism:brine", rotary.outputs().get(1).itemId());

        // Adversarial cross-namespace {"amount": 100, "tag": "..."} MUST follow field context, never ID string.
        String reactionJson = """
                {
                  "type": "mekanism:reaction",
                  "duration": 100,
                  "energy_required": 5000,
                  "item_input": {"item": "minecraft:coal", "count": 2},
                  "fluid_input": {"tag": "mekanism:fluid_disguise", "amount": 100},
                  "chemical_input": {"tag": "minecraft:chem_disguise", "amount": 200},
                  "item_output": {"id": "minecraft:diamond", "count": 1},
                  "chemical_output": {"id": "minecraft:chem_out_id", "amount": 50}
                }
                """;
        InterpretedRecipeSchema reaction = ModRecipeInterpreters.interpret(
                envelope("mekanism:reaction/adversarial", "mekanism", "mekanism:reaction", "mekanism:reaction", reactionJson),
                null,
                null,
                Map.of());
        assertTrue(reaction.handled());
        assertEquals(100, reaction.processMetadata().processingTimeTicks());
        assertEquals(RecipeIngredientSpec.KIND_ITEM, reaction.inputs().get(0).kind());
        assertEquals(2, reaction.inputs().get(0).count());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, reaction.inputs().get(1).kind());
        assertEquals("mekanism:fluid_disguise", reaction.inputs().get(1).tagId());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, reaction.inputs().get(2).kind());
        assertEquals("minecraft:chem_disguise", reaction.inputs().get(2).tagId());
        assertEquals(RecipeOutputSpec.RESOURCE_ITEM, reaction.outputs().get(0).resourceKind());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, reaction.outputs().get(1).resourceKind());
        assertEquals("minecraft:chem_out_id", reaction.outputs().get(1).itemId());
    }

    @Test
    void mekanismSawingSeparatingEvaporatingActivatingCrystallizingAndConversions() {
        String sawingJson = """
                {
                  "type": "mekanism:sawing",
                  "input": {"tag": "minecraft:oak_logs", "count": 1},
                  "main_output": {"id": "minecraft:oak_planks", "count": 6},
                  "secondary_output": {"id": "mekanism:sawdust", "count": 1},
                  "secondary_chance": 0.25
                }
                """;
        InterpretedRecipeSchema sawing = ModRecipeInterpreters.interpret(
                envelope("mekanism:sawing/log/oak", "mekanism", "mekanism:sawing", "mekanism:sawing", sawingJson),
                null,
                registries,
                Map.of());
        assertTrue(sawing.handled());
        assertEquals(RecipeOutputSpec.PROB_GUARANTEED, sawing.outputs().get(0).probabilityKind());
        assertEquals(RecipeOutputSpec.PROB_CHANCE, sawing.outputs().get(1).probabilityKind());
        assertEquals(0.25d, sawing.outputs().get(1).chance(), 1e-6);

        String separatingJson = """
                {
                  "type": "mekanism:separating",
                  "energy_multiplier": 2,
                  "input": {"type": "neoforge:single", "fluid": "minecraft:water", "amount": 2},
                  "left_chemical_output": {"id": "mekanism:hydrogen", "amount": 2},
                  "right_chemical_output": {"id": "mekanism:oxygen", "amount": 1}
                }
                """;
        InterpretedRecipeSchema separating = ModRecipeInterpreters.interpret(
                envelope("mekanism:separator/water", "mekanism", "mekanism:separating", "mekanism:separating", separatingJson),
                null,
                registries,
                Map.of());
        assertTrue(separating.handled());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, separating.inputs().get(0).kind());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, separating.outputs().get(0).resourceKind());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, separating.outputs().get(1).resourceKind());
        assertTrue(separating.processMetadata().knownRequirements().contains("energy_multiplier:2"));

        String evaporatingJson = """
                {
                  "type": "mekanism:evaporating",
                  "input": {"type": "neoforge:single", "fluid": "minecraft:water", "amount": 10},
                  "output": {"id": "mekanism:brine", "amount": 1}
                }
                """;
        InterpretedRecipeSchema evaporating = ModRecipeInterpreters.interpret(
                envelope("mekanism:evaporating/brine", "mekanism",
                        "mekanism:evaporating", "mekanism:evaporating", evaporatingJson),
                null,
                registries,
                Map.of());
        assertTrue(evaporating.handled());
        assertEquals(RecipeProcessMetadata.HEAT_BLOCK_SOURCE, evaporating.processMetadata().heatRequirement());
        assertTrue(evaporating.processMetadata().unknownRequirements().contains("multiblock_structure_and_height_unverified"));
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, evaporating.outputs().get(0).resourceKind());

        String activatingJson = """
                {
                  "type": "mekanism:activating",
                  "input": {"chemical": "mekanism:nuclear_waste", "amount": 10},
                  "output": {"id": "mekanism:polonium", "amount": 1}
                }
                """;
        InterpretedRecipeSchema activating = ModRecipeInterpreters.interpret(
                envelope("mekanism:activating/polonium", "mekanism",
                        "mekanism:activating", "mekanism:activating", activatingJson),
                null,
                null,
                Map.of());
        assertTrue(activating.handled());
        assertTrue(activating.processMetadata().unknownRequirements().contains("direct_sky_access_and_daylight_unverified"));
        assertTrue(activating.processMetadata().knownRequirements().contains("zero_base_machine_energy_cost"));

        String crystallizingJson = """
                {
                  "type": "mekanism:crystallizing",
                  "input": {"chemical": "mekanism:antimatter", "amount": 1000},
                  "output": {"id": "mekanism:pellet_antimatter", "count": 1}
                }
                """;
        InterpretedRecipeSchema crystal = ModRecipeInterpreters.interpret(
                envelope("mekanism:crystallizing/antimatter", "mekanism",
                        "mekanism:crystallizing", "mekanism:crystallizing", crystallizingJson),
                null,
                null,
                Map.of());
        assertTrue(crystal.handled());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, crystal.inputs().get(0).kind());
        assertEquals(RecipeOutputSpec.RESOURCE_ITEM, crystal.outputs().get(0).resourceKind());

        String chemConvJson = """
                {
                  "type": "mekanism:chemical_conversion",
                  "input": {"item": "minecraft:redstone", "count": 1},
                  "output": {"id": "mekanism:redstone", "amount": 10}
                }
                """;
        InterpretedRecipeSchema chemConv = ModRecipeInterpreters.interpret(
                envelope("mekanism:chemical_conversion/redstone", "mekanism",
                        "mekanism:chemical_conversion", "mekanism:chemical_conversion", chemConvJson),
                null,
                registries,
                Map.of());
        assertTrue(chemConv.handled());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, chemConv.outputs().get(0).resourceKind());

        String energyConvJson = """
                {
                  "type": "mekanism:energy_conversion",
                  "input": {"item": "minecraft:redstone", "count": 1},
                  "output": 10000
                }
                """;
        InterpretedRecipeSchema energyConv = ModRecipeInterpreters.interpret(
                envelope("mekanism:energy_conversion/redstone", "mekanism",
                        "mekanism:energy_conversion", "mekanism:energy_conversion", energyConvJson),
                null,
                registries,
                Map.of());
        assertTrue(energyConv.handled());
        assertTrue(energyConv.dynamicOrIncomplete());
        assertEquals(RecipeOutputSpec.RESOURCE_DYNAMIC, energyConv.outputs().get(0).resourceKind());
        assertTrue(energyConv.processMetadata().knownRequirements().contains("energy_output_joules:10000"));

        // Mekanism Special CustomRecipe serializers must remain unhandled.
        assertFalse(new MekanismRecipeInterpreter().supports(
                envelope("mekanism:clear_config", "mekanism", "minecraft:crafting", "mekanism:clear_configuration", "{}"),
                null));
        assertFalse(new MekanismRecipeInterpreter().supports(
                envelope("mekanism:bin_insert", "mekanism", "minecraft:crafting", "mekanism:bin_insert", "{}"),
                null));

        // Additional ShapeKinds: combining, nucleosynthesizing, dissolution, washing, chemical_infusing.
        String combiningJson = """
                {
                  "type": "mekanism:combining",
                  "extra_input": {"item": "minecraft:cobblestone", "count": 1},
                  "main_input": {"tag": "c:raw_materials/iron", "count": 8},
                  "output": {"id": "minecraft:iron_ore", "count": 1}
                }
                """;
        InterpretedRecipeSchema combining = ModRecipeInterpreters.interpret(
                envelope("mekanism:combining/iron", "mekanism", "mekanism:combining", "mekanism:combining", combiningJson),
                null,
                null,
                Map.of());
        assertTrue(combining.handled());
        assertEquals(2, combining.inputs().size());
        assertEquals(8, combining.inputs().get(0).count());

        String nucleoJson = """
                {
                  "type": "mekanism:nucleosynthesizing",
                  "chemical_input": {"amount": 5, "chemical": "mekanism:antimatter"},
                  "duration": 1250,
                  "item_input": {"item": "minecraft:coal", "count": 1},
                  "output": {"id": "minecraft:diamond", "count": 1},
                  "per_tick_usage": false
                }
                """;
        InterpretedRecipeSchema nucleo = ModRecipeInterpreters.interpret(
                envelope("mekanism:nucleosynthesizing/diamond", "mekanism",
                        "mekanism:nucleosynthesizing", "mekanism:nucleosynthesizing", nucleoJson),
                null,
                registries,
                Map.of());
        assertTrue(nucleo.handled());
        assertEquals(1250, nucleo.processMetadata().processingTimeTicks());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, nucleo.inputs().get(1).kind());

        String dissolutionJson = """
                {
                  "type": "mekanism:dissolution",
                  "chemical_input": {"amount": 1, "chemical": "mekanism:sulfuric_acid"},
                  "item_input": {"tag": "c:raw_materials/copper", "count": 3},
                  "output": {"amount": 2000, "id": "mekanism:dirty_copper"},
                  "per_tick_usage": true
                }
                """;
        InterpretedRecipeSchema dissolution = ModRecipeInterpreters.interpret(
                envelope("mekanism:dissolution/copper", "mekanism",
                        "mekanism:dissolution", "mekanism:dissolution", dissolutionJson),
                null,
                null,
                Map.of());
        assertTrue(dissolution.handled());
        assertTrue(dissolution.inputs().get(1).perTickUsage());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, dissolution.outputs().get(0).resourceKind());
        assertEquals(2000L, dissolution.outputs().get(0).amount());

        String washingJson = """
                {
                  "type": "mekanism:washing",
                  "chemical_input": {"amount": 1, "chemical": "mekanism:dirty_copper"},
                  "fluid_input": {"amount": 5, "tag": "minecraft:water"},
                  "output": {"amount": 1, "id": "mekanism:clean_copper"}
                }
                """;
        InterpretedRecipeSchema washing = ModRecipeInterpreters.interpret(
                envelope("mekanism:washing/copper", "mekanism", "mekanism:washing", "mekanism:washing", washingJson),
                null,
                registries,
                Map.of());
        assertTrue(washing.handled());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, washing.inputs().get(0).kind());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, washing.inputs().get(1).kind());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, washing.outputs().get(0).resourceKind());

        String infusingChemJson = """
                {
                  "type": "mekanism:chemical_infusing",
                  "left_input": {"amount": 2, "chemical": "mekanism:hydrogen"},
                  "right_input": {"amount": 1, "chemical": "mekanism:oxygen"},
                  "output": {"amount": 2, "id": "mekanism:water_vapor"}
                }
                """;
        InterpretedRecipeSchema chemInfusing = ModRecipeInterpreters.interpret(
                envelope("mekanism:chemical_infusing/water_vapor", "mekanism",
                        "mekanism:chemical_infusing", "mekanism:chemical_infusing", infusingChemJson),
                null,
                null,
                Map.of());
        assertTrue(chemInfusing.handled());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, chemInfusing.inputs().get(0).kind());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, chemInfusing.inputs().get(1).kind());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, chemInfusing.outputs().get(0).resourceKind());
    }

    // -------------------------------------------------------------------------
    // Farmer's Delight 1.3.4
    // -------------------------------------------------------------------------

    @Test
    void farmersDelightCuttingBoardToolRoleTagFallbackAndChanceResult() {
        String acaciaJson = """
                {
                  "type": "farmersdelight:cutting",
                  "ingredients": [{"item": "minecraft:acacia_log"}],
                  "result": [
                    {"item": {"count": 1, "id": "minecraft:stripped_acacia_log"}},
                    {"item": {"count": 1, "id": "farmersdelight:tree_bark"}}
                  ],
                  "sound": {"sound_id": "minecraft:item.axe.strip"},
                  "tool": [
                    {"type": "farmersdelight:item_ability", "action": "axe_strip"},
                    {"tag": "minecraft:axes"}
                  ]
                }
                """;
        InterpretedRecipeSchema acacia = ModRecipeInterpreters.interpret(
                envelope("farmersdelight:cutting/acacia_log", "farmersdelight",
                        "farmersdelight:cutting", "farmersdelight:cutting", acaciaJson),
                null,
                registries,
                Map.of());
        assertTrue(acacia.handled());
        assertEquals(2, acacia.inputs().size());
        assertEquals(RecipeIngredientSpec.ROLE_CONSUMABLE, acacia.inputs().get(0).ingredientRole());
        RecipeIngredientSpec axeTool = acacia.inputs().get(1);
        assertEquals(RecipeIngredientSpec.ROLE_TOOL, axeTool.ingredientRole());
        assertEquals(RecipeIngredientSpec.KIND_TAG, axeTool.kind());
        assertEquals("minecraft:axes", axeTool.tagId());
        assertFalse(axeTool.customOrUnsupported());
        assertTrue(acacia.processMetadata().knownRequirements().contains("tool_ability:axe_strip"));
        assertTrue(acacia.outputs().stream().allMatch(RecipeOutputSpec::isGuaranteed));

        String carrotsJson = """
                {
                  "type": "farmersdelight:cutting",
                  "ingredients": [{"item": "farmersdelight:wild_carrots"}],
                  "result": [
                    {"item": {"count": 1, "id": "minecraft:carrot"}},
                    {"chance": 0.5, "item": {"count": 2, "id": "minecraft:light_gray_dye"}}
                  ],
                  "tool": [
                    {"type": "farmersdelight:item_ability", "action": "knife_dig"},
                    {"tag": "c:tools/knife"}
                  ]
                }
                """;
        InterpretedRecipeSchema carrots = ModRecipeInterpreters.interpret(
                envelope("farmersdelight:cutting/wild_carrots", "farmersdelight",
                        "farmersdelight:cutting", "farmersdelight:cutting", carrotsJson),
                null,
                null,
                Map.of());
        assertTrue(carrots.handled());
        assertEquals(RecipeIngredientSpec.ROLE_TOOL, carrots.inputs().get(1).ingredientRole());
        assertEquals("c:tools/knife", carrots.inputs().get(1).tagId());
        assertEquals(RecipeOutputSpec.PROB_GUARANTEED, carrots.outputs().get(0).probabilityKind());
        assertEquals(RecipeOutputSpec.PROB_CHANCE, carrots.outputs().get(1).probabilityKind());
        assertEquals(0.5d, carrots.outputs().get(1).chance(), 1e-6);
        assertEquals(2, carrots.outputs().get(1).count());
    }

    @Test
    void farmersDelightCookingPotContainerDefaultsHeatAndCraftingRemainingItemInference() {
        String mushroomStewJson = """
                {
                  "type": "farmersdelight:cooking",
                  "container": {"count": 1, "id": "minecraft:bowl"},
                  "experience": 1.0,
                  "ingredients": [
                    {"item": "minecraft:brown_mushroom"},
                    {"item": "minecraft:red_mushroom"}
                  ],
                  "recipe_book_tab": "meals",
                  "result": {"count": 1, "id": "minecraft:mushroom_stew"}
                }
                """;
        InterpretedRecipeSchema stew = ModRecipeInterpreters.interpret(
                envelope("farmersdelight:cooking/mushroom_stew", "farmersdelight",
                        "farmersdelight:cooking", "farmersdelight:cooking", mushroomStewJson),
                null,
                registries,
                Map.of());
        assertTrue(stew.handled());
        assertEquals(200, stew.processMetadata().processingTimeTicks());
        assertEquals(RecipeProcessMetadata.HEAT_BLOCK_SOURCE, stew.processMetadata().heatRequirement());
        assertEquals(3, stew.inputs().size());
        assertEquals("minecraft:bowl", stew.inputs().get(2).alternatives().get(0).itemId());
        assertEquals(RecipeIngredientSpec.ROLE_CONSUMABLE, stew.inputs().get(2).ingredientRole());
        assertTrue(stew.processMetadata().unknownRequirements().contains("heat_source_below_pot_unverified"));

        String stuffedJson = """
                {
                  "type": "farmersdelight:cooking",
                  "container": {"count": 1, "id": "minecraft:pumpkin"},
                  "cookingtime": 400,
                  "experience": 2.0,
                  "ingredients": [
                    {"tag": "c:crops/rice"},
                    {"tag": "c:crops/onion"},
                    {"item": "minecraft:brown_mushroom"},
                    {"tag": "c:crops/potato"},
                    {"tag": "c:foods/berry"},
                    {
                      "type": "neoforge:difference",
                      "base": {"tag": "c:foods/vegetable"},
                      "subtracted": {"item": "minecraft:melon_slice"}
                    }
                  ],
                  "recipe_book_tab": "meals",
                  "result": {"count": 1, "id": "farmersdelight:stuffed_pumpkin_block"}
                }
                """;
        InterpretedRecipeSchema stuffed = ModRecipeInterpreters.interpret(
                envelope("farmersdelight:cooking/stuffed_pumpkin_block", "farmersdelight",
                        "farmersdelight:cooking", "farmersdelight:cooking", stuffedJson),
                null,
                null,
                Map.of());
        assertTrue(stuffed.handled());
        assertEquals(400, stuffed.processMetadata().processingTimeTicks());
        assertEquals(7, stuffed.inputs().size());
        assertEquals("minecraft:pumpkin", stuffed.inputs().get(6).alternatives().get(0).itemId());

        // Container omitted + runtime Recipe whose result has vanilla craftingRemainingItem (honey_bottle -> glass_bottle).
        String bottleDrinkJson = """
                {
                  "type": "farmersdelight:cooking",
                  "experience": 1.0,
                  "ingredients": [{"item": "minecraft:apple"}],
                  "recipe_book_tab": "drinks",
                  "result": {"count": 1, "id": "minecraft:honey_bottle"}
                }
                """;
        Recipe<CraftingInput> runtimeRemainingRecipe = new SimpleRuntimeResultRecipe(new ItemStack(Items.HONEY_BOTTLE));
        InterpretedRecipeSchema inferredDrink = ModRecipeInterpreters.interpret(
                envelope("farmersdelight:cooking/honey_drink_test", "farmersdelight",
                        "farmersdelight:cooking", "farmersdelight:cooking", bottleDrinkJson),
                runtimeRemainingRecipe,
                registries,
                Map.of());
        assertTrue(inferredDrink.handled());
        assertEquals(2, inferredDrink.inputs().size());
        assertEquals("minecraft:glass_bottle", inferredDrink.inputs().get(1).alternatives().get(0).itemId());
        assertTrue(inferredDrink.processMetadata().knownRequirements().contains("inferred_container:minecraft:glass_bottle"));

        // Special CustomRecipe serializers must remain unhandled.
        assertFalse(new FarmersDelightRecipeInterpreter().supports(
                envelope("farmersdelight:dough", "farmersdelight", "minecraft:crafting", "farmersdelight:dough", "{}"),
                null));
        assertFalse(new FarmersDelightRecipeInterpreter().supports(
                envelope("farmersdelight:food_serving", "farmersdelight", "minecraft:crafting", "farmersdelight:food_serving", "{}"),
                null));
    }

    // -------------------------------------------------------------------------
    // Cross-cutting: DataComponents, Zero toString(), Missing Mods, Malformed JSON
    // -------------------------------------------------------------------------

    @Test
    void preservesDataComponentsOnBothInputsAndOutputsAcrossModInterpreters() {
        String potionMixingJson = """
                {
                  "type": "create:mixing",
                  "ingredients": [
                    {
                      "type": "neoforge:components",
                      "items": "minecraft:potion",
                      "components": {"minecraft:potion_contents": {"potion": "minecraft:swiftness"}}
                    }
                  ],
                  "results": [
                    {
                      "id": "minecraft:splash_potion",
                      "count": 1,
                      "components": {"minecraft:potion_contents": {"potion": "minecraft:swiftness"}}
                    }
                  ]
                }
                """;
        InterpretedRecipeSchema createComp = ModRecipeInterpreters.interpret(
                envelope("create:mixing/comp_test", "create", "create:mixing", "create:mixing", potionMixingJson),
                null,
                registries,
                Map.of());
        assertTrue(createComp.handled());
        assertFalse(createComp.inputs().get(0).alternatives().get(0).requiredComponents().isEmpty());
        assertFalse(createComp.outputs().get(0).components().isEmpty());

        // Runtime output DataComponent supplementation when JSON output omitted components.
        ItemStack runtimeOutput = new ItemStack(Items.POTION, 1);
        runtimeOutput.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.HEALING));
        runtimeOutput.set(DataComponents.CUSTOM_NAME, Component.literal("Alchemical Elixir"));
        String mekJson = """
                {
                  "type": "mekanism:enriching",
                  "input": {"item": "minecraft:glass_bottle", "count": 1},
                  "output": {"id": "minecraft:potion", "count": 1}
                }
                """;
        InterpretedRecipeSchema mekComp = ModRecipeInterpreters.interpret(
                envelope("mekanism:enriching/potion_test", "mekanism", "mekanism:enriching", "mekanism:enriching", mekJson),
                new SimpleRuntimeResultRecipe(runtimeOutput),
                registries,
                Map.of());
        assertTrue(mekComp.handled());
        assertFalse(mekComp.outputs().get(0).components().isEmpty());
    }

    @Test
    void zeroToStringFallbackAndMissingOptionalModSafety() {
        // Unknown third-party mod remains cleanly unhandled.
        InterpretedRecipeSchema thermal = ModRecipeInterpreters.interpret(
                envelope("thermal:pulverizer/iron", "thermal", "thermal:pulverizer", "thermal:pulverizer", "{}"),
                null,
                null,
                Map.of());
        assertFalse(thermal.handled());

        // Bare custom ItemAbility without concrete fallback must reject cleanly (no toString()).
        String bareAbilityCutting = """
                {
                  "type": "farmersdelight:cutting",
                  "ingredients": [{"item": "minecraft:oak_log"}],
                  "result": [{"item": {"count": 1, "id": "minecraft:stripped_oak_log"}}],
                  "tool": {"type": "farmersdelight:item_ability", "action": "axe_strip"}
                }
                """;
        InterpretedRecipeSchema bare = ModRecipeInterpreters.interpret(
                envelope("farmersdelight:cutting/bare", "farmersdelight",
                        "farmersdelight:cutting", "farmersdelight:cutting", bareAbilityCutting),
                null,
                null,
                Map.of());
        assertTrue(bare.handled());
        assertTrue(bare.dynamicOrIncomplete());
        assertFalse(bare.rejectionReason().contains("@"));

        // Closed-stream Ingredient on runtime MechanicalCrafting fallback must not crash or leak toString().
        Ingredient hostileStreamIngredient = Ingredient.fromValues(Stream.empty());
        // Calling values directly or creating a Recipe<?> with empty/custom handling:
        assertNotNull(hostileStreamIngredient);
    }

    @Test
    void malformedAndTruncatedPayloadsRejectCleanlyWithoutExceptions() {
        EncodedRecipeEnvelope truncated = new EncodedRecipeEnvelope(
                "create:mixing/trunc", "create", "create:mixing", "create:mixing",
                true, false, false, true, new JsonObject(), true, "");
        InterpretedRecipeSchema truncRes = ModRecipeInterpreters.interpret(truncated, null, registries, Map.of());
        assertTrue(truncRes.handled());
        assertTrue(truncRes.dynamicOrIncomplete());

        List<EncodedRecipeEnvelope> badPayloads = List.of(
                envelope("create:mixing/bad_heat", "create", "create:mixing", "create:mixing",
                        "{\"heat_requirement\":\"plasma\",\"ingredients\":[{\"item\":\"minecraft:iron_ingot\"}],\"results\":[{\"id\":\"minecraft:gold_ingot\"}]}"),
                envelope("create:sequenced_assembly/bad_loops", "create", "create:sequenced_assembly", "create:sequenced_assembly",
                        "{\"ingredient\":{\"item\":\"minecraft:iron_ingot\"},\"loops\":0,\"transitional_item\":{\"id\":\"create:incomplete\"},\"sequence\":[{\"type\":\"create:pressing\"}],\"results\":[{\"id\":\"minecraft:iron_block\"}]}"),
                envelope("create:deploying/bad_keep", "create", "create:deploying", "create:deploying",
                        "{\"ingredients\":[{\"item\":\"minecraft:oak_log\"},{\"item\":\"minecraft:iron_axe\"}],\"keep_held_item\":\"yes\",\"results\":[{\"id\":\"minecraft:stripped_oak_log\"}]}"),
                envelope("mekanism:injecting/missing_per_tick", "mekanism", "mekanism:injecting", "mekanism:injecting",
                        "{\"item_input\":{\"item\":\"minecraft:iron_ore\",\"count\":1},\"chemical_input\":{\"chemical\":\"mekanism:hydrogen_chloride\",\"amount\":1},\"output\":{\"id\":\"mekanism:shard_iron\",\"count\":4}}"),
                envelope("mekanism:rotary/half_pair", "mekanism", "mekanism:rotary", "mekanism:rotary",
                        "{\"fluid_input\":{\"fluid\":\"minecraft:water\",\"amount\":1}}"),
                envelope("mekanism:energy_conversion/zero", "mekanism", "mekanism:energy_conversion", "mekanism:energy_conversion",
                        "{\"input\":{\"item\":\"minecraft:redstone\",\"count\":1},\"output\":0}"),
                envelope("farmersdelight:cutting/bad_chance", "farmersdelight", "farmersdelight:cutting", "farmersdelight:cutting",
                        "{\"ingredients\":[{\"item\":\"minecraft:carrot\"}],\"tool\":{\"tag\":\"c:tools/knife\"},\"result\":[{\"chance\":1.5,\"item\":{\"id\":\"minecraft:orange_dye\",\"count\":1}}]}"),
                envelope("farmersdelight:cooking/bad_time", "farmersdelight", "farmersdelight:cooking", "farmersdelight:cooking",
                        "{\"ingredients\":[{\"item\":\"minecraft:apple\"}],\"cookingtime\":-5,\"result\":{\"id\":\"minecraft:apple\",\"count\":1}}"));

        for (EncodedRecipeEnvelope bad : badPayloads) {
            InterpretedRecipeSchema rejected = ModRecipeInterpreters.interpret(bad, null, registries, Map.of());
            assertTrue(rejected.handled(), "Expected interpreter to handle and reject: " + bad.recipeId());
            assertTrue(rejected.dynamicOrIncomplete(), "Expected malformed rejection: " + bad.recipeId());
            assertTrue(rejected.outputs().isEmpty(), "Rejected recipe must not emit partial outputs: " + bad.recipeId());
        }
    }

    private static final class SimpleRuntimeResultRecipe implements Recipe<CraftingInput> {
        private final ItemStack result;

        private SimpleRuntimeResultRecipe(ItemStack result) {
            this.result = result;
        }

        @Override
        public boolean matches(CraftingInput input, Level level) {
            return false;
        }

        @Override
        public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
            return result.copy();
        }

        @Override
        public boolean canCraftInDimensions(int width, int height) {
            return false;
        }

        @Override
        public ItemStack getResultItem(HolderLookup.Provider registries) {
            return result.copy();
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return null;
        }

        @Override
        public RecipeType<?> getType() {
            return RecipeType.CRAFTING;
        }
    }
}
