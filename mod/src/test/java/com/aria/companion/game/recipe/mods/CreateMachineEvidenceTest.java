package com.aria.companion.game.recipe.mods;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Bytecode-verified machine rule, config-provenance, and adversarial evidence tests for {@link
 * CreateRecipeInterpreter} against Create 6.0.10.
 */
class CreateMachineEvidenceTest {
    private static HolderLookup.Provider registries;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static EncodedRecipeEnvelope envelope(String recipeId, String recipeType, String json) {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        return new EncodedRecipeEnvelope(
                recipeId, "create", recipeType, recipeType, true, false, false, true, obj, false, "");
    }

    private static void assertWireMetadataCaps(RecipeProcessMetadata meta, String context) {
        assertTrue(
                meta.knownRequirements().size() <= 6,
                context + " knownRequirements exceeded wire cap 6: " + meta.knownRequirements());
        assertTrue(
                meta.unknownRequirements().size() <= 6,
                context + " unknownRequirements exceeded wire cap 6: " + meta.unknownRequirements());
        for (String req : meta.knownRequirements()) {
            assertFalse(req.isBlank(), context + " blank knownRequirement");
            assertTrue(req.length() <= 80, context + " knownRequirement exceeded 80 chars: " + req);
        }
        for (String req : meta.unknownRequirements()) {
            assertFalse(req.isBlank(), context + " blank unknownRequirement");
            assertTrue(req.length() <= 80, context + " unknownRequirement exceeded 80 chars: " + req);
        }
    }

    @Test
    void brassIngotFieldByFieldDefaultConfigVsRuntimeMatchVsRuntimeOverride() {
        String brassJson = """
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
        EncodedRecipeEnvelope env = envelope("create:mixing/brass_ingot", "create:mixing", brassJson);
        CreateRecipeInterpreter interpreter = new CreateRecipeInterpreter();
        Map<String, String> names = Map.of("create:brass_ingot", "Brass Ingot");

        // 1. Default probe without Create JAR loaded in L1 unit test environment -> default_cfg:
        InterpretedRecipeSchema probedDefault = interpreter.interpret(env, null, registries, names);
        assertTrue(probedDefault.handled());
        assertFalse(probedDefault.dynamicOrIncomplete());
        assertEquals(CreateRecipeInterpreter.ID, probedDefault.interpreterId());

        assertEquals(2, probedDefault.inputs().size());
        RecipeIngredientSpec copperIn = probedDefault.inputs().get(0);
        assertEquals(0, copperIn.slotIndex());
        assertEquals(RecipeIngredientSpec.KIND_TAG, copperIn.kind());
        assertEquals("c:ingots/copper", copperIn.tagId());
        assertEquals(1, copperIn.count());
        assertEquals(RecipeIngredientSpec.ROLE_CONSUMABLE, copperIn.ingredientRole());
        assertFalse(copperIn.perTickUsage());

        RecipeIngredientSpec zincIn = probedDefault.inputs().get(1);
        assertEquals(1, zincIn.slotIndex());
        assertEquals(RecipeIngredientSpec.KIND_TAG, zincIn.kind());
        assertEquals("c:ingots/zinc", zincIn.tagId());
        assertEquals(1, zincIn.count());
        assertEquals(RecipeIngredientSpec.ROLE_CONSUMABLE, zincIn.ingredientRole());
        assertFalse(zincIn.perTickUsage());

        assertEquals(1, probedDefault.outputs().size());
        RecipeOutputSpec brassOut = probedDefault.outputs().get(0);
        assertEquals("create:brass_ingot", brassOut.itemId());
        assertEquals(RecipeOutputSpec.RESOURCE_ITEM, brassOut.resourceKind());
        assertEquals(2, brassOut.count());
        assertEquals(2L, brassOut.amount());
        assertEquals(RecipeOutputSpec.PROB_GUARANTEED, brassOut.probabilityKind());
        assertTrue(brassOut.isGuaranteed());

        RecipeProcessMetadata defaultMeta = probedDefault.processMetadata();
        assertEquals(RecipeProcessMetadata.METHOD_CODEC_JSON, defaultMeta.extractionMethod());
        assertEquals("create:mixing", defaultMeta.machineCategory());
        assertNull(defaultMeta.processingTimeTicks());
        assertEquals(RecipeProcessMetadata.HEAT_HEATED, defaultMeta.heatRequirement());
        assertEquals(Boolean.FALSE, defaultMeta.perTickConsumption());
        assertEquals(1, defaultMeta.stageCount());
        assertEquals(1, defaultMeta.loops());
        assertWireMetadataCaps(defaultMeta, "brass_ingot_default");

        assertTrue(defaultMeta.knownRequirements().contains("heat:HEATED"));
        assertTrue(defaultMeta.knownRequirements().contains("default_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));
        assertTrue(defaultMeta.knownRequirements().contains("rule:heated=kindled_burner_1_below_basin"));
        assertTrue(defaultMeta.knownRequirements().contains("rule:mixer_2_above_basin(1_air_gap)"));
        assertTrue(defaultMeta.knownRequirements().contains("recipe:duration_varies_with_rpm"));
        assertTrue(defaultMeta.knownRequirements().stream().noneMatch(r -> r.startsWith("runtime_cfg")));

        assertTrue(defaultMeta.unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(defaultMeta.unknownRequirements().contains("blaze_burner_fuel_and_placement_unverified"));
        assertTrue(defaultMeta.unknownRequirements().contains("next_check:verify_speed>=30rpm_and_su>=120"));
        assertTrue(defaultMeta.unknownRequirements().contains("next_check:mixer_2_above_basin(1gap),kindled_1_below"));
        assertTrue(defaultMeta.unknownRequirements().contains("next_check:basin_slot_tank_space_no_fluid_conflict"));
        assertTrue(defaultMeta.unknownRequirements().contains("player_machine_ownership_unknown"));

        // 2. Runtime loaded matching defaults -> runtime_cfg:
        MachineRuleConfigSnapshot runtimeDefaultMatch = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 30.0d, 100.0d, Map.of("create:mechanical_mixer", 4.0d));
        InterpretedRecipeSchema runtimeMatchSchema =
                interpreter.interpret(env, null, registries, names, runtimeDefaultMatch);
        RecipeProcessMetadata runtimeMatchMeta = runtimeMatchSchema.processMetadata();
        assertWireMetadataCaps(runtimeMatchMeta, "brass_ingot_runtime_match");
        assertTrue(runtimeMatchMeta.knownRequirements().contains("runtime_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));
        assertTrue(runtimeMatchMeta.knownRequirements().stream().noneMatch(r -> r.startsWith("default_cfg:")));
        assertTrue(runtimeMatchMeta.knownRequirements().stream().noneMatch(r -> r.startsWith("runtime_cfg_override:")));
        assertTrue(runtimeMatchMeta.unknownRequirements().contains("next_check:verify_speed>=30rpm_and_su>=120"));

        // 3. Runtime config override on mediumSpeed and stress -> runtime_cfg_override:
        MachineRuleConfigSnapshot runtimeOverride = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 48.0d, 100.0d, Map.of("create:mechanical_mixer", 6.0d));
        InterpretedRecipeSchema overrideSchema =
                interpreter.interpret(env, null, registries, names, runtimeOverride);
        RecipeProcessMetadata overrideMeta = overrideSchema.processMetadata();
        assertWireMetadataCaps(overrideMeta, "brass_ingot_runtime_override");
        assertNull(overrideMeta.processingTimeTicks());
        assertEquals(2, overrideSchema.outputs().get(0).count());
        assertTrue(overrideMeta.knownRequirements().contains("heat:HEATED"));
        assertTrue(overrideMeta.knownRequirements()
                .contains("runtime_cfg_override:min_rpm>=48,stress=6su/rpm(min_288su)"));
        assertTrue(overrideMeta.unknownRequirements().contains("next_check:verify_speed>=48rpm_and_su>=288"));

        // 4. Single-field overrides: mediumSpeed only vs stress only
        MachineRuleConfigSnapshot speedOnlyOverride = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 40.0d, 100.0d, Map.of("create:mechanical_mixer", 4.0d));
        InterpretedRecipeSchema speedOnlySchema =
                interpreter.interpret(env, null, registries, names, speedOnlyOverride);
        assertTrue(speedOnlySchema.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:min_rpm>=40,stress=4su/rpm(min_160su)"));
        assertTrue(speedOnlySchema.processMetadata().unknownRequirements()
                .contains("next_check:verify_speed>=40rpm_and_su>=160"));

        MachineRuleConfigSnapshot stressOnlyOverride = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 30.0d, 100.0d, Map.of("create:mechanical_mixer", 7.0d));
        InterpretedRecipeSchema stressOnlySchema =
                interpreter.interpret(env, null, registries, names, stressOnlyOverride);
        assertTrue(stressOnlySchema.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:min_rpm>=30,stress=7su/rpm(min_210su)"));
        assertTrue(stressOnlySchema.processMetadata().unknownRequirements()
                .contains("next_check:verify_speed>=30rpm_and_su>=210"));

        // 5. Unloaded config MUST stay default_cfg: even if non-default numbers are present in snapshot.
        MachineRuleConfigSnapshot unloadedWithNumbers = MachineRuleConfigSnapshot.withCreateOverrides(
                false, 64.0d, 128.0d, Map.of("create:mechanical_mixer", 10.0d));
        InterpretedRecipeSchema unloadedSchema =
                interpreter.interpret(env, null, registries, names, unloadedWithNumbers);
        assertTrue(unloadedSchema.processMetadata().knownRequirements()
                .contains("default_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));
        assertTrue(unloadedSchema.processMetadata().unknownRequirements()
                .contains("next_check:verify_speed>=30rpm_and_su>=120"));
    }

    @Test
    void superheatedBlazeCakeAndUnheatedMixingCounterexamples() {
        CreateRecipeInterpreter interpreter = new CreateRecipeInterpreter();

        // SUPERHEATED mixing (requires SEETHING Blaze Burner / Blaze Cake)
        String superheatedJson = """
                {
                  "type": "create:mixing",
                  "heat_requirement": "superheated",
                  "ingredients": [{"tag": "c:cobblestones"}],
                  "results": [{"amount": 50, "id": "minecraft:lava"}]
                }
                """;
        InterpretedRecipeSchema superheated = interpreter.interpret(
                envelope("create:mixing/lava_from_cobble", "create:mixing", superheatedJson),
                null,
                null,
                Map.of());
        assertTrue(superheated.handled());
        assertFalse(superheated.dynamicOrIncomplete());
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, superheated.outputs().get(0).resourceKind());
        assertEquals("minecraft:lava", superheated.outputs().get(0).itemId());
        assertEquals(50L, superheated.outputs().get(0).amount());
        RecipeProcessMetadata superMeta = superheated.processMetadata();
        assertWireMetadataCaps(superMeta, "superheated_mixing");
        assertEquals(RecipeProcessMetadata.HEAT_SUPERHEATED, superMeta.heatRequirement());
        assertTrue(superMeta.knownRequirements().contains("heat:SUPERHEATED"));
        assertTrue(superMeta.knownRequirements().contains("rule:superheated=seething(blaze_cake)_1_below"));
        assertTrue(superMeta.unknownRequirements().contains("blaze_burner_superheated_blaze_cake_unverified"));
        assertFalse(superMeta.unknownRequirements().contains("blaze_burner_fuel_and_placement_unverified"));
        assertTrue(superMeta.unknownRequirements().contains("next_check:mixer_2_above_basin(1gap),seething_1_below"));

        // Unheated mixing (NONE)
        String unheatedJson = """
                {
                  "type": "create:mixing",
                  "ingredients": [
                    {"item": "minecraft:andesite"},
                    {"tag": "c:nuggets/iron"}
                  ],
                  "results": [{"id": "create:andesite_alloy"}]
                }
                """;
        InterpretedRecipeSchema unheated = interpreter.interpret(
                envelope("create:mixing/andesite_alloy", "create:mixing", unheatedJson),
                null,
                registries,
                Map.of());
        assertTrue(unheated.handled());
        RecipeProcessMetadata unheatedMeta = unheated.processMetadata();
        assertWireMetadataCaps(unheatedMeta, "unheated_mixing");
        assertEquals(RecipeProcessMetadata.HEAT_NONE, unheatedMeta.heatRequirement());
        assertTrue(unheatedMeta.knownRequirements().stream().noneMatch(r -> r.startsWith("heat:")));
        assertTrue(unheatedMeta.knownRequirements().contains("default_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));
        assertTrue(unheatedMeta.unknownRequirements().stream().noneMatch(r -> r.contains("blaze_burner")));
        assertTrue(unheatedMeta.unknownRequirements().contains("next_check:mixer_2_above_basin(1_air_gap)"));
    }

    @Test
    void crushingPressCompactingMillingCuttingFanDeployingDoNotLeakMixerRules() {
        CreateRecipeInterpreter interpreter = new CreateRecipeInterpreter();

        // Crushing: SpeedLevel.NONE, 8 SU/RPM per wheel, explicit 400 ticks, chance=0.75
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
        MachineRuleConfigSnapshot medOnlyOverride =
                MachineRuleConfigSnapshot.withCreateOverrides(true, 64.0d, 100.0d, Map.of());
        InterpretedRecipeSchema crushing = interpreter.interpret(
                envelope("create:crushing/raw_copper", "create:crushing", crushingJson),
                null,
                registries,
                Map.of(),
                medOnlyOverride);
        assertTrue(crushing.handled());
        assertEquals(400, crushing.processMetadata().processingTimeTicks());
        assertEquals(RecipeOutputSpec.PROB_GUARANTEED, crushing.outputs().get(0).probabilityKind());
        assertEquals(RecipeOutputSpec.PROB_CHANCE, crushing.outputs().get(1).probabilityKind());
        assertEquals(0.75d, crushing.outputs().get(1).chance(), 1e-6);
        assertWireMetadataCaps(crushing.processMetadata(), "crushing_raw_copper");
        assertTrue(crushing.processMetadata().knownRequirements().contains("chance_outputs_present"));
        assertTrue(crushing.processMetadata().knownRequirements().contains("base_processing_time_ticks:400"));
        assertTrue(crushing.processMetadata().knownRequirements().contains("runtime_cfg:min_rpm>0,stress=8su/rpm_per_wheel"));
        assertTrue(crushing.processMetadata().knownRequirements().contains("recipe:duration_scales_with_wheel_rpm"));
        assertTrue(crushing.processMetadata().knownRequirements().stream()
                .noneMatch(r -> r.contains("mixer") || r.contains("basin") || r.contains("min_rpm>=64")));
        assertTrue(crushing.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(crushing.processMetadata().unknownRequirements()
                .contains("next_check:pair_opposite_wheels_1_gap_input_top"));

        // Crushing stress override triggers runtime_cfg_override:
        MachineRuleConfigSnapshot wheelStressOverride = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 30.0d, 100.0d, Map.of("create:crushing_wheel", 12.0d));
        InterpretedRecipeSchema crushingOverride = interpreter.interpret(
                envelope("create:crushing/raw_copper", "create:crushing", crushingJson),
                null,
                registries,
                Map.of(),
                wheelStressOverride);
        assertTrue(crushingOverride.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:min_rpm>0,stress=12su/rpm_per_wheel"));
        assertTrue(crushingOverride.processMetadata().unknownRequirements()
                .contains("next_check:verify_wheel_rpm>0_and_su>=12x_rpm_each"));

        // Pressing (no basin, SpeedLevel.NONE, 8 SU/RPM)
        String pressingJson = """
                {
                  "type": "create:pressing",
                  "ingredients": [{"tag": "c:ingots/brass"}],
                  "results": [{"id": "create:brass_sheet"}]
                }
                """;
        InterpretedRecipeSchema pressing = interpreter.interpret(
                envelope("create:pressing/brass_ingot", "create:pressing", pressingJson),
                null,
                registries,
                Map.of());
        assertWireMetadataCaps(pressing.processMetadata(), "pressing");
        assertTrue(pressing.processMetadata().knownRequirements().contains("default_cfg:min_rpm>0,stress=8su/rpm"));
        assertTrue(pressing.processMetadata().knownRequirements().contains("rule:press_over_depot_or_belt(no_basin)"));
        assertTrue(pressing.processMetadata().unknownRequirements().contains("next_check:press_over_depot_or_belt_not_basin"));
        assertTrue(pressing.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("mixer")));

        // Compacting (press + basin, SpeedLevel.NONE, 8 SU/RPM)
        String compactingJson = """
                {
                  "type": "create:compacting",
                  "ingredients": [{"item": "minecraft:sugar"}, {"item": "create:cinder_flour"}],
                  "results": [{"id": "create:blaze_cake_base"}]
                }
                """;
        InterpretedRecipeSchema compacting = interpreter.interpret(
                envelope("create:compacting/blaze_cake", "create:compacting", compactingJson),
                null,
                null,
                Map.of());
        assertWireMetadataCaps(compacting.processMetadata(), "compacting");
        assertTrue(compacting.processMetadata().knownRequirements().contains("default_cfg:min_rpm>0,stress=8su/rpm"));
        assertTrue(compacting.processMetadata().knownRequirements().contains("rule:press_2_above_basin(1_air_gap)"));
        assertTrue(compacting.processMetadata().unknownRequirements().contains("next_check:press_2_above_basin(1_air_gap)"));
        assertTrue(compacting.processMetadata().unknownRequirements().stream()
                .noneMatch(r -> r.contains("mixer") || r.contains("30rpm")));

        // Milling, Cutting, Splashing, Deploying, Filling: spot checks for accurate profiles & preserved legacy tokens
        String millingJson = """
                {
                  "type": "create:milling",
                  "ingredients": [{"item": "minecraft:cobblestone"}],
                  "processing_time": 250,
                  "results": [{"id": "minecraft:gravel"}]
                }
                """;
        InterpretedRecipeSchema milling = interpreter.interpret(
                envelope("create:milling/cobblestone", "create:milling", millingJson), null, registries, Map.of());
        assertWireMetadataCaps(milling.processMetadata(), "milling");
        assertEquals(250, milling.processMetadata().processingTimeTicks());
        assertTrue(milling.processMetadata().knownRequirements().contains("default_cfg:min_rpm>0,stress=4su/rpm"));
        assertTrue(milling.processMetadata().knownRequirements().contains("recipe:duration_scales_by_rpm/16"));

        String cuttingJson = """
                {
                  "type": "create:cutting",
                  "ingredients": [{"item": "create:andesite_alloy"}],
                  "processing_time": 200,
                  "results": [{"count": 6, "id": "create:shaft"}]
                }
                """;
        InterpretedRecipeSchema cutting = interpreter.interpret(
                envelope("create:cutting/andesite_alloy", "create:cutting", cuttingJson), null, registries, Map.of());
        assertWireMetadataCaps(cutting.processMetadata(), "cutting");
        assertEquals(200, cutting.processMetadata().processingTimeTicks());
        assertTrue(cutting.processMetadata().knownRequirements().contains("recipe:duration_scales_by_rpm/24"));

        String splashingJson = """
                {
                  "type": "create:splashing",
                  "ingredients": [{"item": "minecraft:gravel"}],
                  "results": [{"chance": 0.25, "id": "minecraft:flint"}]
                }
                """;
        InterpretedRecipeSchema splashing = interpreter.interpret(
                envelope("create:splashing/gravel", "create:splashing", splashingJson), null, registries, Map.of());
        assertWireMetadataCaps(splashing.processMetadata(), "splashing");
        assertNull(splashing.processMetadata().processingTimeTicks());
        assertTrue(splashing.processMetadata().knownRequirements().contains("default_cfg:min_rpm>0,stress=2su/rpm"));
        assertTrue(splashing.processMetadata().unknownRequirements().contains("encased_fan_airflow_catalyst_unverified"));

        String deployingJson = """
                {
                  "type": "create:deploying",
                  "ingredients": [{"item": "create:andesite_casing"}, {"item": "create:wrench"}],
                  "keep_held_item": true,
                  "results": [{"id": "create:encased_chain_drive"}]
                }
                """;
        InterpretedRecipeSchema deploying = interpreter.interpret(
                envelope("create:deploying/test", "create:deploying", deployingJson), null, registries, Map.of());
        assertWireMetadataCaps(deploying.processMetadata(), "deploying");
        assertTrue(deploying.processMetadata().knownRequirements().contains("keep_held_item_catalyst_retained"));
        assertTrue(deploying.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(deploying.processMetadata().unknownRequirements().contains("deployer_contraption_or_hand_reach_unverified"));

        // Haunting (soul fire catalyst, 2 SU/RPM, SpeedLevel.NONE)
        String hauntingJson = """
                {
                  "type": "create:haunting",
                  "ingredients": [{"tag": "minecraft:sand"}],
                  "results": [{"id": "minecraft:soul_sand"}]
                }
                """;
        InterpretedRecipeSchema haunting = interpreter.interpret(
                envelope("create:haunting/soul_sand", "create:haunting", hauntingJson), null, registries, Map.of());
        assertWireMetadataCaps(haunting.processMetadata(), "haunting");
        assertTrue(haunting.processMetadata().knownRequirements().contains("rule:fan_airflow_soul_fire(base_150t)"));
        assertTrue(haunting.processMetadata().unknownRequirements().contains("encased_fan_airflow_catalyst_unverified"));
        assertTrue(haunting.processMetadata().unknownRequirements().contains("next_check:soul_fire_or_campfire_in_airflow"));

        // Non-kinetic: Filling & Item Application MUST NOT emit kinetic tokens
        String fillingJson = """
                {
                  "type": "create:filling",
                  "ingredients": [
                    {"item": "create:blaze_cake_base"},
                    {"type": "neoforge:single", "amount": 250, "fluid": "minecraft:lava"}
                  ],
                  "results": [{"id": "create:blaze_cake"}]
                }
                """;
        InterpretedRecipeSchema filling = interpreter.interpret(
                envelope("create:filling/blaze_cake", "create:filling", fillingJson), null, registries, Map.of());
        assertWireMetadataCaps(filling.processMetadata(), "filling");
        assertTrue(filling.processMetadata().knownRequirements().contains("default_cfg:non_kinetic_no_su_cost"));
        assertTrue(filling.processMetadata().unknownRequirements().contains("spout_or_drain_fluid_network_unverified"));
        assertTrue(filling.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("kinetic")));

        String itemAppJson = """
                {
                  "type": "create:item_application",
                  "ingredients": [{"tag": "c:stripped_logs"}, {"item": "create:andesite_alloy"}],
                  "results": [{"id": "create:andesite_casing"}]
                }
                """;
        InterpretedRecipeSchema itemApp = interpreter.interpret(
                envelope("create:item_application/andesite_casing", "create:item_application", itemAppJson),
                null, registries, Map.of());
        assertWireMetadataCaps(itemApp.processMetadata(), "item_application");
        assertTrue(itemApp.processMetadata().unknownRequirements().contains("in_world_block_target_placement_unverified"));
        assertTrue(itemApp.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("kinetic")));

        // Mechanical Crafting: preserves accept_mirrored & crafter_grid + stress override
        String crafterJson = """
                {
                  "type": "create:mechanical_crafting",
                  "accept_mirrored": false,
                  "pattern": ["AA", "AA"],
                  "key": {"A": {"item": "create:andesite_alloy"}},
                  "result": {"id": "create:crushing_wheel"}
                }
                """;
        MachineRuleConfigSnapshot crafterOverride = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 30.0d, 100.0d, Map.of("create:mechanical_crafter", 5.0d));
        InterpretedRecipeSchema crafter = interpreter.interpret(
                envelope("create:mechanical_crafting/test", "create:mechanical_crafting", crafterJson),
                null, registries, Map.of(), crafterOverride);
        assertWireMetadataCaps(crafter.processMetadata(), "mechanical_crafting");
        assertTrue(crafter.processMetadata().knownRequirements().contains("accept_mirrored:false"));
        assertTrue(crafter.processMetadata().knownRequirements().contains("crafter_grid:2x2"));
        assertTrue(crafter.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:min_rpm>0,stress=5su/rpm_per_crafter"));
        assertTrue(crafter.processMetadata().unknownRequirements().contains("mechanical_crafter_setup:2x2"));
    }

    @Test
    void sequencedAssemblyFluidMixingAndMissingCreateConfigFallbackSafety() {
        CreateRecipeInterpreter interpreter = new CreateRecipeInterpreter();

        // 1. Sequenced assembly with loops + weighted result pool + null registries
        String seqJson = """
                {
                  "type": "create:sequenced_assembly",
                  "ingredient": {"tag": "c:plates/gold"},
                  "loops": 5,
                  "results": [
                    {"chance": 120.0, "id": "create:precision_mechanism"},
                    {"chance": 8.0, "id": "create:golden_sheet"},
                    {"chance": 22.0, "id": "create:andesite_alloy"}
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
                      "type": "create:pressing",
                      "ingredients": [{"item": "create:incomplete_precision_mechanism"}],
                      "results": [{"id": "create:incomplete_precision_mechanism"}]
                    }
                  ],
                  "transitional_item": {"id": "create:incomplete_precision_mechanism"}
                }
                """;
        InterpretedRecipeSchema seq = interpreter.interpret(
                envelope("create:sequenced_assembly/precision_mechanism", "create:sequenced_assembly", seqJson),
                null,
                null,
                Map.of());
        assertTrue(seq.handled());
        assertFalse(seq.dynamicOrIncomplete());
        assertEquals(5, seq.processMetadata().loops());
        assertEquals(2, seq.processMetadata().stageCount());
        assertNull(seq.processMetadata().processingTimeTicks());
        assertEquals(RecipeOutputSpec.PROB_WEIGHTED_RESULT, seq.outputs().get(0).probabilityKind());
        assertEquals(0.8d, seq.outputs().get(0).chance(), 1e-6);
        assertWireMetadataCaps(seq.processMetadata(), "sequenced_assembly");
        assertTrue(seq.processMetadata().knownRequirements().contains("sequenced_loops:5"));
        assertTrue(seq.processMetadata().knownRequirements().contains("weighted_probabilistic_outputs"));
        assertTrue(seq.processMetadata().knownRequirements().contains("default_cfg:step_machines_require_rpm>0_and_su"));
        assertTrue(seq.processMetadata().unknownRequirements().contains("kinetic_rpm_su_not_verified"));
        assertTrue(seq.processMetadata().unknownRequirements().contains("sequenced_assembly_line_layout_unverified"));

        // 1b. Sequenced assembly with explicit step time + superheated heat_requirement
        String heatedSeqJson = """
                {
                  "type": "create:sequenced_assembly",
                  "ingredient": {"item": "minecraft:iron_ingot"},
                  "loops": 3,
                  "results": [{"id": "minecraft:gold_ingot"}],
                  "sequence": [
                    {
                      "type": "create:cutting",
                      "processing_time": 40,
                      "heat_requirement": "superheated",
                      "ingredients": [{"item": "create:incomplete_part"}],
                      "results": [{"id": "create:incomplete_part"}]
                    }
                  ],
                  "transitional_item": {"id": "create:incomplete_part"}
                }
                """;
        InterpretedRecipeSchema heatedSeq = interpreter.interpret(
                envelope("create:sequenced_assembly/heated_test", "create:sequenced_assembly", heatedSeqJson),
                null, registries, Map.of());
        assertTrue(heatedSeq.handled());
        assertEquals(120, heatedSeq.processMetadata().processingTimeTicks());
        assertEquals(RecipeProcessMetadata.HEAT_SUPERHEATED, heatedSeq.processMetadata().heatRequirement());
        assertWireMetadataCaps(heatedSeq.processMetadata(), "heated_sequenced_assembly");
        assertTrue(heatedSeq.processMetadata().knownRequirements().contains("heat:SUPERHEATED"));
        assertTrue(heatedSeq.processMetadata().unknownRequirements()
                .contains("blaze_burner_superheated_blaze_cake_unverified"));

        // 2. Fluid mixing (create:mixing/tea) with missing Create classes & null registries
        String teaJson = """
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
        MachineRuleConfigSnapshot probed = ModMachineConfigProbe.captureCreateFor("create:mixing");
        assertFalse(probed.createRuntimeLoaded(), "Create config probe must fall back safely without Create JAR");
        assertEquals(MachineRuleConfigSnapshot.DEFAULT_CREATE_MEDIUM_SPEED_RPM, probed.createMediumSpeedRpm(), 1e-6);

        InterpretedRecipeSchema tea = interpreter.interpret(
                envelope("create:mixing/tea", "create:mixing", teaJson), null, null, Map.of());
        assertTrue(tea.handled());
        assertFalse(tea.dynamicOrIncomplete());
        assertEquals(3, tea.inputs().size());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, tea.inputs().get(1).kind());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, tea.inputs().get(2).kind());
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, tea.outputs().get(0).resourceKind());
        assertEquals(500L, tea.outputs().get(0).amount());
        assertWireMetadataCaps(tea.processMetadata(), "fluid_mixing_tea");
        assertTrue(tea.processMetadata().knownRequirements().contains("default_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));
        assertTrue(tea.processMetadata().unknownRequirements().contains("next_check:basin_slot_tank_space_no_fluid_conflict"));
    }

    @Test
    void rejectsMalformedProcessingTimeZeroNegativeAndUnknownHeatCleanly() {
        CreateRecipeInterpreter interpreter = new CreateRecipeInterpreter();
        List<EncodedRecipeEnvelope> malformed = List.of(
                envelope(
                        "create:crushing/zero_time",
                        "create:crushing",
                        """
                        {
                          "type": "create:crushing",
                          "ingredients": [{"item": "minecraft:cobblestone"}],
                          "processing_time": 0,
                          "results": [{"id": "minecraft:gravel"}]
                        }
                        """),
                envelope(
                        "create:mixing/zero_time",
                        "create:mixing",
                        """
                        {
                          "type": "create:mixing",
                          "ingredients": [{"item": "minecraft:andesite"}],
                          "processing_time": 0,
                          "results": [{"id": "create:andesite_alloy"}]
                        }
                        """),
                envelope(
                        "create:milling/negative_time",
                        "create:milling",
                        """
                        {
                          "type": "create:milling",
                          "ingredients": [{"item": "minecraft:cobblestone"}],
                          "processing_time": -20,
                          "results": [{"id": "minecraft:gravel"}]
                        }
                        """),
                envelope(
                        "create:sequenced_assembly/zero_step_time",
                        "create:sequenced_assembly",
                        """
                        {
                          "type": "create:sequenced_assembly",
                          "ingredient": {"item": "minecraft:iron_ingot"},
                          "loops": 1,
                          "transitional_item": {"id": "create:incomplete"},
                          "sequence": [
                            {
                              "type": "create:cutting",
                              "processing_time": 0,
                              "ingredients": [
                                {"item": "create:incomplete"}
                              ],
                              "results": [{"id": "create:incomplete"}]
                            }
                          ],
                          "results": [{"id": "minecraft:iron_plate"}]
                        }
                        """),
                envelope(
                        "create:mixing/unknown_heat_plasma",
                        "create:mixing",
                        """
                        {
                          "type": "create:mixing",
                          "heat_requirement": "plasma",
                          "ingredients": [{"item": "minecraft:copper_ingot"}],
                          "results": [{"id": "create:brass_ingot"}]
                        }
                        """),
                envelope(
                        "create:mixing/numeric_heat",
                        "create:mixing",
                        """
                        {
                          "type": "create:mixing",
                          "heat_requirement": 2,
                          "ingredients": [{"item": "minecraft:copper_ingot"}],
                          "results": [{"id": "create:brass_ingot"}]
                        }
                        """));

        for (EncodedRecipeEnvelope bad : malformed) {
            InterpretedRecipeSchema rejected = interpreter.interpret(bad, null, registries, Map.of());
            assertTrue(rejected.handled(), "Expected Create interpreter to handle and reject: " + bad.recipeId());
            assertTrue(rejected.dynamicOrIncomplete(), "Expected rejection for: " + bad.recipeId());
            assertTrue(rejected.outputs().isEmpty(), "Rejected recipe must emit no outputs: " + bad.recipeId());
            assertFalse(rejected.rejectionReason().isEmpty(), "Expected rejectionReason for: " + bad.recipeId());
            assertFalse(rejected.rejectionReason().contains("@"), "Must not leak Object.toString(): " + bad.recipeId());
        }
    }
}
