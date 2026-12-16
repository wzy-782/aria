package com.aria.companion.game.recipe.mods;

import static org.junit.jupiter.api.Assertions.assertAll;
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
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Evidence, config-awareness, and boundedness tests for {@link MekanismRecipeInterpreter} against
 * verified Mekanism 10.7.19 ({@code Mekanism-1.21.1-10.7.19.85.jar}) codecs and config semantics.
 */
class MekanismMachineEvidenceTest {
    private static final String ALLOY_INFUSED_JSON = """
            {
              "type": "mekanism:metallurgic_infusing",
              "chemical_input": {"amount": 10, "tag": "mekanism:redstone"},
              "item_input": {"count": 1, "tag": "c:ingots/copper"},
              "output": {"count": 1, "id": "mekanism:alloy_infused"},
              "per_tick_usage": false
            }
            """;

    private static final String POISON_TOSTRING = "POISONED_TOSTRING_CHEMICAL_fake_id@deadbeef";

    private static HolderLookup.Provider registries;
    private final MekanismRecipeInterpreter interpreter = new MekanismRecipeInterpreter();

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static EncodedRecipeEnvelope envelope(
            String recipeId, String recipeType, String json) {
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
        return new EncodedRecipeEnvelope(
                recipeId, "mekanism", recipeType, recipeType, true, false, false, true, obj, false, "");
    }

    private static EncodedRecipeEnvelope alloyInfusedEnvelope() {
        return envelope(
                "mekanism:metallurgic_infusing/alloy/infused",
                "mekanism:metallurgic_infusing",
                ALLOY_INFUSED_JSON);
    }

    // -------------------------------------------------------------------------
    // (a) Config modes on frozen sample: default_cfg vs runtime_cfg vs runtime_cfg_override
    // -------------------------------------------------------------------------

    @Test
    void alloyInfusedDistinguishesDefaultRuntimeAndOverriddenConfigWithoutFakeDuration() {
        EncodedRecipeEnvelope env = alloyInfusedEnvelope();

        // 1. Default / unloaded config mode (both direct defaults and probe fallback when Mekanism absent)
        InterpretedRecipeSchema viaProbe = ModRecipeInterpreters.interpret(env, null, registries, Map.of());
        InterpretedRecipeSchema viaDefaults =
                interpreter.interpret(env, null, registries, Map.of(), MachineRuleConfigSnapshot.defaults());
        InterpretedRecipeSchema viaNullSnapshot =
                interpreter.interpret(env, null, registries, Map.of(), null);
        // Unloaded snapshot must ignore test values and never masquerade as runtime_cfg_override
        InterpretedRecipeSchema unloadedIgnored = interpreter.interpret(
                env,
                null,
                registries,
                Map.of(),
                MachineRuleConfigSnapshot.withMekanismOverrides(
                        false, 5.0d, Map.of("mekanism:metallurgic_infusing", 150L)));

        for (InterpretedRecipeSchema schema : List.of(viaProbe, viaDefaults, viaNullSnapshot, unloadedIgnored)) {
            assertTrue(schema.handled());
            assertFalse(schema.dynamicOrIncomplete());
            assertEquals(MekanismRecipeInterpreter.ID, schema.interpreterId());
            assertNull(
                    schema.processMetadata().processingTimeTicks(),
                    "JSON without duration must keep processingTimeTicks null instead of hardcoded 200");
            assertEquals(Boolean.FALSE, schema.processMetadata().perTickConsumption());
            assertEquals(2, schema.inputs().size());
            assertEquals("c:ingots/copper", schema.inputs().get(0).tagId());
            assertEquals(1, schema.inputs().get(0).count());
            assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, schema.inputs().get(1).kind());
            assertEquals("mekanism:redstone", schema.inputs().get(1).tagId());
            assertEquals(10L, schema.inputs().get(1).exactAmount());
            assertEquals("mekanism:alloy_infused", schema.outputs().get(0).itemId());
            assertEquals(1, schema.outputs().get(0).count());

            List<String> known = schema.processMetadata().knownRequirements();
            List<String> unknown = schema.processMetadata().unknownRequirements();
            assertAll(
                    () -> assertTrue(known.contains("default_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)"),
                            "Expected default_cfg J/t->FE/t pre_upgrade token, got: " + known),
                    () -> assertTrue(known.contains("recipe:per_tick_chem=false"),
                            "Expected recipe:per_tick_chem=false, got: " + known),
                    () -> assertTrue(known.contains("dual_chem_path:extra_slot_convert_or_infusion_tank"),
                            "Expected dual extra-slot/tank path note, got: " + known),
                    () -> assertTrue(known.stream().noneMatch(s -> s.startsWith("runtime_cfg"))),
                    () -> assertTrue(known.stream().noneMatch(s -> s.contains("base_energy_j_per_tick:"))),
                    () -> assertTrue(known.stream().noneMatch(s -> s.contains("processing_ticks:"))),
                    () -> assertTrue(unknown.stream().anyMatch(s -> s.contains("energy")),
                            "Must contain 'energy' for RuntimeRegistryAndRecipeCapture:726: " + unknown),
                    () -> assertTrue(unknown.contains("fe_energy_supply_and_speed_energy_upgrades_unverified")),
                    () -> assertTrue(unknown.contains("next_check:infusion_tank_purity_or_dump_conflict")),
                    () -> assertTrue(unknown.contains("side_config_and_auto_eject_unverified")),
                    () -> assertTrue(unknown.contains("next_check:side_config_input_extra_output_faces")),
                    () -> assertTrue(unknown.contains("player_machine_ownership_unknown")));
        }

        // 2. Loaded runtime config matching mod defaults -> runtime_cfg:
        MachineRuleConfigSnapshot runtimeDefaultSnap = MachineRuleConfigSnapshot.withMekanismOverrides(
                true, 2.5d, Map.of("mekanism:metallurgic_infusing", 50L));
        InterpretedRecipeSchema runtimeDefault =
                interpreter.interpret(env, null, registries, Map.of(), runtimeDefaultSnap);
        assertNull(runtimeDefault.processMetadata().processingTimeTicks());
        List<String> runtimeKnown = runtimeDefault.processMetadata().knownRequirements();
        assertTrue(runtimeKnown.contains("runtime_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)"),
                "Expected runtime_cfg token, got: " + runtimeKnown);
        assertTrue(runtimeKnown.stream().noneMatch(s -> s.startsWith("default_cfg:")));
        assertTrue(runtimeKnown.stream().noneMatch(s -> s.startsWith("runtime_cfg_override:")));

        // 3. Modpack override: usage=150 J/t & forgeConversionRate=5.0 -> 30 FE/t, runtime_cfg_override:
        MachineRuleConfigSnapshot overrideBothSnap = MachineRuleConfigSnapshot.withMekanismOverrides(
                true, 5.0d, Map.of("mekanism:metallurgic_infusing", 150L));
        InterpretedRecipeSchema overrideBoth =
                interpreter.interpret(env, null, registries, Map.of(), overrideBothSnap);
        assertNull(overrideBoth.processMetadata().processingTimeTicks());
        List<String> overrideKnown = overrideBoth.processMetadata().knownRequirements();
        assertTrue(overrideKnown.contains("runtime_cfg_override:pre_upgrade=150J/t(30FE/t,rate=5)"),
                "Expected runtime_cfg_override 150J/t -> 30FE/t token, got: " + overrideKnown);
        assertTrue(overrideKnown.stream().noneMatch(s -> s.startsWith("default_cfg:")));
        assertTrue(overrideKnown.stream().noneMatch(s -> s.startsWith("runtime_cfg:")));

        // 4. Single-axis overrides (usage-only and conversionRate-only) also emit runtime_cfg_override:
        InterpretedRecipeSchema usageOnlyOverride = interpreter.interpret(
                env,
                null,
                registries,
                Map.of(),
                MachineRuleConfigSnapshot.withMekanismOverrides(
                        true, 2.5d, Map.of("mekanism:metallurgic_infusing", 100L)));
        assertTrue(usageOnlyOverride.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:pre_upgrade=100J/t(40FE/t,rate=2.5)"));

        InterpretedRecipeSchema rateOnlyOverride = interpreter.interpret(
                env,
                null,
                registries,
                Map.of(),
                MachineRuleConfigSnapshot.withMekanismOverrides(true, 5.0d, Map.of()));
        assertTrue(rateOnlyOverride.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:pre_upgrade=50J/t(10FE/t,rate=5)"));
    }

    @Test
    void nonDurationMachinesEmitNullTicksWhileJsonDurationRecipesPreserveExactTicks() {
        Map<String, String> noDurationSamples = Map.ofEntries(
                Map.entry("mekanism:crushing", """
                        {"type":"mekanism:crushing","input":{"item":"minecraft:cobblestone","count":1},"output":{"id":"minecraft:gravel","count":1}}"""),
                Map.entry("mekanism:enriching", """
                        {"type":"mekanism:enriching","input":{"item":"minecraft:raw_iron","count":3},"output":{"id":"mekanism:dust_iron","count":4}}"""),
                Map.entry("mekanism:smelting", """
                        {"type":"mekanism:smelting","input":{"item":"minecraft:iron_ore","count":1},"output":{"id":"minecraft:iron_ingot","count":1}}"""),
                Map.entry("mekanism:combining", """
                        {"type":"mekanism:combining","main_input":{"item":"minecraft:raw_iron","count":8},"extra_input":{"item":"minecraft:cobblestone","count":1},"output":{"id":"minecraft:iron_ore","count":1}}"""),
                Map.entry("mekanism:compressing", """
                        {"type":"mekanism:compressing","chemical_input":{"amount":1,"chemical":"mekanism:osmium"},"item_input":{"item":"minecraft:iron_ingot","count":1},"output":{"id":"mekanism:ingot_refined_obsidian","count":1},"per_tick_usage":true}"""),
                Map.entry("mekanism:purifying", """
                        {"type":"mekanism:purifying","chemical_input":{"amount":1,"chemical":"mekanism:oxygen"},"item_input":{"item":"minecraft:iron_ore","count":1},"output":{"id":"mekanism:clump_iron","count":3},"per_tick_usage":true}"""),
                Map.entry("mekanism:injecting", """
                        {"type":"mekanism:injecting","chemical_input":{"amount":1,"chemical":"mekanism:hydrogen_chloride"},"item_input":{"item":"minecraft:iron_ore","count":1},"output":{"id":"mekanism:shard_iron","count":4},"per_tick_usage":true}"""),
                Map.entry("mekanism:metallurgic_infusing", ALLOY_INFUSED_JSON),
                Map.entry("mekanism:painting", """
                        {"type":"mekanism:painting","chemical_input":{"amount":256,"chemical":"mekanism:black"},"item_input":{"item":"minecraft:white_wool","count":1},"output":{"id":"minecraft:black_wool","count":1},"per_tick_usage":false}"""),
                Map.entry("mekanism:sawing", """
                        {"type":"mekanism:sawing","input":{"tag":"minecraft:oak_logs","count":1},"main_output":{"id":"minecraft:oak_planks","count":6}}"""));

        for (Map.Entry<String, String> entry : noDurationSamples.entrySet()) {
            InterpretedRecipeSchema schema = ModRecipeInterpreters.interpret(
                    envelope(entry.getKey() + "/test", entry.getKey(), entry.getValue()),
                    null,
                    registries,
                    Map.of());
            assertTrue(schema.handled(), "Expected handled for " + entry.getKey());
            assertNull(
                    schema.processMetadata().processingTimeTicks(),
                    "Non-duration machine must leave processingTimeTicks null: " + entry.getKey());
        }

        // Explicit JSON duration machines preserve exact recipe duration facts:
        InterpretedRecipeSchema reaction = ModRecipeInterpreters.interpret(
                envelope("mekanism:reaction/test", "mekanism:reaction", """
                        {
                          "type": "mekanism:reaction",
                          "duration": 100,
                          "energy_required": 5000,
                          "item_input": {"item": "minecraft:coal", "count": 1},
                          "fluid_input": {"tag": "minecraft:water", "amount": 100},
                          "chemical_input": {"chemical": "mekanism:oxygen", "amount": 100},
                          "item_output": {"id": "mekanism:substrate", "count": 1}
                        }
                        """),
                null,
                registries,
                Map.of());
        assertEquals(100, reaction.processMetadata().processingTimeTicks());
        assertTrue(reaction.processMetadata().knownRequirements().contains("recipe:duration_ticks=100"));
        assertTrue(reaction.processMetadata().knownRequirements().contains("extra_energy_required_joules:5000"));

        InterpretedRecipeSchema nucleo = ModRecipeInterpreters.interpret(
                envelope("mekanism:nucleosynthesizing/diamond", "mekanism:nucleosynthesizing", """
                        {
                          "type": "mekanism:nucleosynthesizing",
                          "chemical_input": {"amount": 5, "chemical": "mekanism:antimatter"},
                          "duration": 1250,
                          "item_input": {"item": "minecraft:coal", "count": 1},
                          "output": {"id": "minecraft:diamond", "count": 1},
                          "per_tick_usage": false
                        }
                        """),
                null,
                registries,
                Map.of());
        assertEquals(1250, nucleo.processMetadata().processingTimeTicks());
        assertTrue(nucleo.processMetadata().knownRequirements().contains("recipe:duration_ticks=1250"));
        assertTrue(nucleo.processMetadata().unknownRequirements().stream()
                .noneMatch(r -> r.contains("speed_energy_upgrades")));
    }

    // -------------------------------------------------------------------------
    // (b) per_tick_usage contrast, redstone conversion rates, rotary id+amount disambiguation
    // -------------------------------------------------------------------------

    @Test
    void perTickUsageTrueVsFalseAndRedstoneChemicalConversionRates() {
        InterpretedRecipeSchema injecting = ModRecipeInterpreters.interpret(
                envelope("mekanism:injecting/iron_ore", "mekanism:injecting", """
                        {
                          "type": "mekanism:injecting",
                          "chemical_input": {"amount": 1, "chemical": "mekanism:hydrogen_chloride"},
                          "item_input": {"count": 1, "item": "minecraft:iron_ore"},
                          "output": {"count": 4, "id": "mekanism:shard_iron"},
                          "per_tick_usage": true
                        }
                        """),
                null,
                registries,
                Map.of());
        InterpretedRecipeSchema infusing = ModRecipeInterpreters.interpret(
                alloyInfusedEnvelope(), null, registries, Map.of());

        assertTrue(injecting.processMetadata().perTickConsumption());
        assertTrue(injecting.inputs().get(1).perTickUsage());
        assertTrue(injecting.processMetadata().knownRequirements().contains("per_tick_chemical_usage:true"));
        assertTrue(injecting.processMetadata().knownRequirements()
                .contains("default_cfg:pre_upgrade=400J/t(160FE/t,rate=2.5)"));
        assertNull(injecting.processMetadata().processingTimeTicks());

        assertFalse(infusing.processMetadata().perTickConsumption());
        assertFalse(infusing.inputs().get(1).perTickUsage());
        assertTrue(infusing.processMetadata().knownRequirements().contains("recipe:per_tick_chem=false"));
        assertTrue(infusing.processMetadata().knownRequirements()
                .contains("default_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)"));

        // Exact chemical_conversion/redstone/* recipes from Mekanism 10.7.19:
        InterpretedRecipeSchema fromDust = ModRecipeInterpreters.interpret(
                envelope("mekanism:chemical_conversion/redstone/from_dust", "mekanism:chemical_conversion", """
                        {"type":"mekanism:chemical_conversion","input":{"count":1,"tag":"c:dusts/redstone"},"output":{"amount":10,"id":"mekanism:redstone"}}"""),
                null,
                registries,
                Map.of());
        InterpretedRecipeSchema fromEnriched = ModRecipeInterpreters.interpret(
                envelope("mekanism:chemical_conversion/redstone/from_enriched", "mekanism:chemical_conversion", """
                        {"type":"mekanism:chemical_conversion","input":{"count":1,"tag":"mekanism:enriched/redstone"},"output":{"amount":80,"id":"mekanism:redstone"}}"""),
                null,
                registries,
                Map.of());
        InterpretedRecipeSchema fromBlock = ModRecipeInterpreters.interpret(
                envelope("mekanism:chemical_conversion/redstone/from_block", "mekanism:chemical_conversion", """
                        {"type":"mekanism:chemical_conversion","input":{"count":1,"tag":"c:storage_blocks/redstone"},"output":{"amount":90,"id":"mekanism:redstone"}}"""),
                null,
                registries,
                Map.of());

        assertEquals(10L, fromDust.outputs().get(0).amount());
        assertEquals(80L, fromEnriched.outputs().get(0).amount());
        assertEquals(90L, fromBlock.outputs().get(0).amount());
        assertEquals(8L, fromEnriched.outputs().get(0).amount() / fromDust.outputs().get(0).amount());

        for (InterpretedRecipeSchema conv : List.of(fromDust, fromEnriched, fromBlock)) {
            assertTrue(conv.handled());
            assertNull(conv.processMetadata().processingTimeTicks());
            assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, conv.outputs().get(0).resourceKind());
            assertEquals("mekanism:redstone", conv.outputs().get(0).itemId());
            assertEquals(RecipeIngredientSpec.UNIT_MILLIBUCKET, conv.outputs().get(0).unit());
            assertTrue(conv.processMetadata().knownRequirements().contains("zero_base_machine_energy_cost"));
            assertTrue(conv.processMetadata().knownRequirements()
                    .contains("extra_slot_or_infusion_conversion_only"));
            assertTrue(conv.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("energy")));
        }
    }

    @Test
    void rotarySameIdFluidAndChemicalDisambiguationAndSpecialMachineFlags() {
        InterpretedRecipeSchema rotary = ModRecipeInterpreters.interpret(
                envelope("mekanism:rotary/brine", "mekanism:rotary", """
                        {
                          "type": "mekanism:rotary",
                          "chemical_input": {"amount": 1, "chemical": "mekanism:brine"},
                          "chemical_output": {"amount": 1, "id": "mekanism:brine"},
                          "fluid_input": {"amount": 1, "tag": "c:brine"},
                          "fluid_output": {"amount": 1, "id": "mekanism:brine"}
                        }
                        """),
                null,
                registries,
                Map.of());
        assertTrue(rotary.handled());
        assertNull(rotary.processMetadata().processingTimeTicks());
        assertEquals(RecipeIngredientSpec.KIND_FLUID, rotary.inputs().get(0).kind());
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, rotary.inputs().get(1).kind());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, rotary.outputs().get(0).resourceKind());
        assertEquals("mekanism:brine", rotary.outputs().get(0).itemId());
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, rotary.outputs().get(1).resourceKind());
        assertEquals("mekanism:brine", rotary.outputs().get(1).itemId());
        assertTrue(rotary.processMetadata().knownRequirements()
                .contains("rotary_mode:decondensentrating_fluid_to_gas"));
        assertTrue(rotary.processMetadata().knownRequirements()
                .contains("rotary_mode:condensentrating_gas_to_fluid"));
        assertTrue(rotary.processMetadata().unknownRequirements()
                .contains("next_check:rotary_machine_mode_toggle_unverified"));

        // Separating: NOT zero_base_machine_energy_cost, keeps energy_multiplier & triggers energy_required
        EncodedRecipeEnvelope sepEnv = envelope("mekanism:separator/water", "mekanism:separating", """
                {
                  "type": "mekanism:separating",
                  "energy_multiplier": 2,
                  "input": {"type": "neoforge:single", "fluid": "minecraft:water", "amount": 2},
                  "left_chemical_output": {"id": "mekanism:hydrogen", "amount": 2},
                  "right_chemical_output": {"id": "mekanism:oxygen", "amount": 1}
                }
                """);
        InterpretedRecipeSchema sepDefault = ModRecipeInterpreters.interpret(sepEnv, null, registries, Map.of());
        assertTrue(sepDefault.processMetadata().knownRequirements().contains("energy_multiplier:2"));
        assertFalse(sepDefault.processMetadata().knownRequirements().contains("zero_base_machine_energy_cost"));
        assertTrue(sepDefault.processMetadata().unknownRequirements().stream().anyMatch(r -> r.contains("energy")),
                "Separating must include 'energy' in unknownRequirements to trigger energy_required");

        InterpretedRecipeSchema sepOverride = interpreter.interpret(
                sepEnv,
                null,
                registries,
                Map.of(),
                MachineRuleConfigSnapshot.withMekanismOverrides(true, 5.0d, Map.of()));
        assertTrue(sepOverride.processMetadata().knownRequirements().stream()
                .anyMatch(s -> s.startsWith("runtime_cfg_override:") && s.contains("rate=5")));

        // Evaporating, Activating, EnergyConversion required tokens preserved:
        InterpretedRecipeSchema evaporating = ModRecipeInterpreters.interpret(
                envelope("mekanism:evaporating/brine", "mekanism:evaporating", """
                        {"type":"mekanism:evaporating","input":{"type":"neoforge:single","fluid":"minecraft:water","amount":10},"output":{"id":"mekanism:brine","amount":1}}"""),
                null,
                registries,
                Map.of());
        assertEquals(RecipeProcessMetadata.HEAT_BLOCK_SOURCE, evaporating.processMetadata().heatRequirement());
        assertTrue(evaporating.processMetadata().knownRequirements().contains("zero_base_machine_energy_cost"));
        assertTrue(evaporating.processMetadata().knownRequirements().contains("multiblock_machine"));
        assertTrue(evaporating.processMetadata().unknownRequirements()
                .contains("multiblock_structure_and_height_unverified"));
        assertTrue(evaporating.processMetadata().unknownRequirements()
                .contains("side_config_and_auto_eject_unverified"));
        assertTrue(evaporating.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("energy")));

        InterpretedRecipeSchema activating = ModRecipeInterpreters.interpret(
                envelope("mekanism:activating/polonium", "mekanism:activating", """
                        {"type":"mekanism:activating","input":{"chemical":"mekanism:nuclear_waste","amount":10},"output":{"id":"mekanism:polonium","amount":1}}"""),
                null,
                registries,
                Map.of());
        assertTrue(activating.processMetadata().knownRequirements().contains("zero_base_machine_energy_cost"));
        assertTrue(activating.processMetadata().unknownRequirements()
                .contains("direct_sky_access_and_daylight_unverified"));
        assertTrue(activating.processMetadata().unknownRequirements()
                .contains("side_config_and_auto_eject_unverified"));
        assertTrue(activating.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("energy")));

        EncodedRecipeEnvelope energyConvEnv = envelope(
                "mekanism:energy_conversion/redstone", "mekanism:energy_conversion", """
                        {"type":"mekanism:energy_conversion","input":{"item":"minecraft:redstone","count":1},"output":10000}""");
        InterpretedRecipeSchema energyConv = ModRecipeInterpreters.interpret(energyConvEnv, null, registries, Map.of());
        assertTrue(energyConv.dynamicOrIncomplete());
        assertTrue(energyConv.processMetadata().knownRequirements().contains("energy_output_joules:10000"));
        assertTrue(energyConv.processMetadata().knownRequirements().contains("zero_base_machine_energy_cost"));
        assertTrue(energyConv.processMetadata().knownRequirements().contains("default_cfg:energy_out=4000FE(rate=2.5)"));
        assertTrue(energyConv.processMetadata().unknownRequirements().stream().noneMatch(r -> r.contains("energy")));

        InterpretedRecipeSchema energyConvOverride = interpreter.interpret(
                energyConvEnv,
                null,
                registries,
                Map.of(),
                MachineRuleConfigSnapshot.withMekanismOverrides(true, 5.0d, Map.of()));
        assertTrue(energyConvOverride.processMetadata().knownRequirements()
                .contains("runtime_cfg_override:energy_out=2000FE(rate=5)"));
    }

    // -------------------------------------------------------------------------
    // (c) All 26 machine types: <=6 entries, <=80 chars, zero toString() reliance
    // -------------------------------------------------------------------------

    @Test
    void all26MekanismTypesRespectWireBoundsAndZeroToStringReliance() {
        List<EncodedRecipeEnvelope> all26 = List.of(
                envelope("mekanism:crushing/t", "mekanism:crushing",
                        "{\"type\":\"mekanism:crushing\",\"input\":{\"item\":\"minecraft:cobblestone\",\"count\":1},\"output\":{\"id\":\"minecraft:gravel\",\"count\":1}}"),
                envelope("mekanism:enriching/t", "mekanism:enriching",
                        "{\"type\":\"mekanism:enriching\",\"input\":{\"item\":\"minecraft:raw_iron\",\"count\":3},\"output\":{\"id\":\"minecraft:iron_ingot\",\"count\":4}}"),
                envelope("mekanism:smelting/t", "mekanism:smelting",
                        "{\"type\":\"mekanism:smelting\",\"input\":{\"item\":\"minecraft:iron_ore\",\"count\":1},\"output\":{\"id\":\"minecraft:iron_ingot\",\"count\":1}}"),
                envelope("mekanism:combining/t", "mekanism:combining",
                        "{\"type\":\"mekanism:combining\",\"main_input\":{\"item\":\"minecraft:raw_iron\",\"count\":8},\"extra_input\":{\"item\":\"minecraft:cobblestone\",\"count\":1},\"output\":{\"id\":\"minecraft:iron_ore\",\"count\":1}}"),
                envelope("mekanism:compressing/t", "mekanism:compressing",
                        "{\"type\":\"mekanism:compressing\",\"chemical_input\":{\"amount\":1,\"chemical\":\"mekanism:osmium\"},\"item_input\":{\"item\":\"minecraft:iron_ingot\",\"count\":1},\"output\":{\"id\":\"minecraft:iron_block\",\"count\":1},\"per_tick_usage\":true}"),
                envelope("mekanism:purifying/t", "mekanism:purifying",
                        "{\"type\":\"mekanism:purifying\",\"chemical_input\":{\"amount\":1,\"chemical\":\"mekanism:oxygen\"},\"item_input\":{\"item\":\"minecraft:iron_ore\",\"count\":1},\"output\":{\"id\":\"minecraft:iron_ingot\",\"count\":3},\"per_tick_usage\":true}"),
                envelope("mekanism:injecting/t", "mekanism:injecting",
                        "{\"type\":\"mekanism:injecting\",\"chemical_input\":{\"amount\":1,\"chemical\":\"mekanism:hydrogen_chloride\"},\"item_input\":{\"item\":\"minecraft:iron_ore\",\"count\":1},\"output\":{\"id\":\"minecraft:iron_ingot\",\"count\":4},\"per_tick_usage\":true}"),
                alloyInfusedEnvelope(),
                envelope("mekanism:painting/t", "mekanism:painting",
                        "{\"type\":\"mekanism:painting\",\"chemical_input\":{\"amount\":256,\"chemical\":\"mekanism:black\"},\"item_input\":{\"item\":\"minecraft:white_wool\",\"count\":1},\"output\":{\"id\":\"minecraft:black_wool\",\"count\":1},\"per_tick_usage\":false}"),
                envelope("mekanism:nucleosynthesizing/t", "mekanism:nucleosynthesizing",
                        "{\"type\":\"mekanism:nucleosynthesizing\",\"chemical_input\":{\"amount\":5,\"chemical\":\"mekanism:antimatter\"},\"duration\":1000,\"item_input\":{\"item\":\"minecraft:coal\",\"count\":1},\"output\":{\"id\":\"minecraft:diamond\",\"count\":1},\"per_tick_usage\":false}"),
                envelope("mekanism:crystallizing/t", "mekanism:crystallizing",
                        "{\"type\":\"mekanism:crystallizing\",\"input\":{\"chemical\":\"mekanism:antimatter\",\"amount\":1000},\"output\":{\"id\":\"minecraft:diamond\",\"count\":1}}"),
                envelope("mekanism:sawing/t", "mekanism:sawing",
                        "{\"type\":\"mekanism:sawing\",\"input\":{\"tag\":\"minecraft:oak_logs\",\"count\":1},\"main_output\":{\"id\":\"minecraft:oak_planks\",\"count\":6},\"secondary_output\":{\"id\":\"minecraft:stick\",\"count\":1},\"secondary_chance\":0.25}"),
                envelope("mekanism:reaction/t", "mekanism:reaction",
                        "{\"type\":\"mekanism:reaction\",\"duration\":100,\"energy_required\":5000,\"item_input\":{\"item\":\"minecraft:coal\",\"count\":1},\"fluid_input\":{\"tag\":\"minecraft:water\",\"amount\":100},\"chemical_input\":{\"chemical\":\"mekanism:oxygen\",\"amount\":100},\"item_output\":{\"id\":\"minecraft:diamond\",\"count\":1}}"),
                envelope("mekanism:chemical_infusing/t", "mekanism:chemical_infusing",
                        "{\"type\":\"mekanism:chemical_infusing\",\"left_input\":{\"chemical\":\"mekanism:hydrogen\",\"amount\":2},\"right_input\":{\"chemical\":\"mekanism:oxygen\",\"amount\":1},\"output\":{\"id\":\"mekanism:water_vapor\",\"amount\":2}}"),
                envelope("mekanism:pigment_mixing/t", "mekanism:pigment_mixing",
                        "{\"type\":\"mekanism:pigment_mixing\",\"left_input\":{\"chemical\":\"mekanism:red\",\"amount\":1},\"right_input\":{\"chemical\":\"mekanism:white\",\"amount\":1},\"output\":{\"id\":\"mekanism:pink\",\"amount\":2}}"),
                envelope("mekanism:chemical_conversion/t", "mekanism:chemical_conversion",
                        "{\"type\":\"mekanism:chemical_conversion\",\"input\":{\"tag\":\"c:dusts/redstone\",\"count\":1},\"output\":{\"id\":\"mekanism:redstone\",\"amount\":10}}"),
                envelope("mekanism:oxidizing/t", "mekanism:oxidizing",
                        "{\"type\":\"mekanism:oxidizing\",\"input\":{\"item\":\"minecraft:redstone\",\"count\":1},\"output\":{\"id\":\"mekanism:redstone\",\"amount\":10}}"),
                envelope("mekanism:pigment_extracting/t", "mekanism:pigment_extracting",
                        "{\"type\":\"mekanism:pigment_extracting\",\"input\":{\"item\":\"minecraft:red_dye\",\"count\":1},\"output\":{\"id\":\"mekanism:red\",\"amount\":256}}"),
                envelope("mekanism:dissolution/t", "mekanism:dissolution",
                        "{\"type\":\"mekanism:dissolution\",\"chemical_input\":{\"chemical\":\"mekanism:sulfuric_acid\",\"amount\":1},\"item_input\":{\"tag\":\"c:ores/copper\",\"count\":1},\"output\":{\"id\":\"mekanism:dirty_copper\",\"amount\":1000},\"per_tick_usage\":true}"),
                envelope("mekanism:washing/t", "mekanism:washing",
                        "{\"type\":\"mekanism:washing\",\"fluid_input\":{\"tag\":\"minecraft:water\",\"amount\":5},\"chemical_input\":{\"chemical\":\"mekanism:dirty_copper\",\"amount\":1},\"output\":{\"id\":\"mekanism:clean_copper\",\"amount\":1}}"),
                envelope("mekanism:activating/t", "mekanism:activating",
                        "{\"type\":\"mekanism:activating\",\"input\":{\"chemical\":\"mekanism:nuclear_waste\",\"amount\":10},\"output\":{\"id\":\"mekanism:polonium\",\"amount\":1}}"),
                envelope("mekanism:centrifuging/t", "mekanism:centrifuging",
                        "{\"type\":\"mekanism:centrifuging\",\"input\":{\"chemical\":\"mekanism:uranium_hexafluoride\",\"amount\":1},\"output\":{\"id\":\"mekanism:fissile_fuel\",\"amount\":1}}"),
                envelope("mekanism:separating/t", "mekanism:separating",
                        "{\"type\":\"mekanism:separating\",\"energy_multiplier\":2,\"input\":{\"fluid\":\"minecraft:water\",\"amount\":2},\"left_chemical_output\":{\"id\":\"mekanism:hydrogen\",\"amount\":2},\"right_chemical_output\":{\"id\":\"mekanism:oxygen\",\"amount\":1}}"),
                envelope("mekanism:evaporating/t", "mekanism:evaporating",
                        "{\"type\":\"mekanism:evaporating\",\"input\":{\"fluid\":\"minecraft:water\",\"amount\":10},\"output\":{\"id\":\"mekanism:brine\",\"amount\":1}}"),
                envelope("mekanism:rotary/t", "mekanism:rotary",
                        "{\"type\":\"mekanism:rotary\",\"chemical_input\":{\"chemical\":\"mekanism:brine\",\"amount\":1},\"fluid_output\":{\"id\":\"mekanism:brine\",\"amount\":1}}"),
                envelope("mekanism:energy_conversion/t", "mekanism:energy_conversion",
                        "{\"type\":\"mekanism:energy_conversion\",\"input\":{\"item\":\"minecraft:redstone\",\"count\":1},\"output\":10000}"));

        assertEquals(26, all26.size());
        Set<String> zeroEnergyTypes = Set.of(
                "mekanism:chemical_conversion",
                "mekanism:activating",
                "mekanism:evaporating",
                "mekanism:energy_conversion");
        Set<String> explicitDurationTypes = Set.of("mekanism:reaction", "mekanism:nucleosynthesizing");

        Recipe<?> hostileRecipe = new HostileToStringRecipe();

        for (EncodedRecipeEnvelope env : all26) {
            InterpretedRecipeSchema schema = interpreter.interpret(
                    env,
                    hostileRecipe,
                    registries,
                    Map.of(),
                    MachineRuleConfigSnapshot.withMekanismOverrides(
                            true, 5.0d, Map.of(env.recipeType(), 999_999L)));

            assertTrue(schema.handled(), "Expected handled for " + env.recipeType());
            assertEquals("mekanism:energy_conversion".equals(env.recipeType()), schema.dynamicOrIncomplete());

            RecipeProcessMetadata meta = schema.processMetadata();
            assertNotNull(meta);
            if (explicitDurationTypes.contains(env.recipeType())) {
                assertNotNull(meta.processingTimeTicks(), "Duration expected for " + env.recipeType());
            } else {
                assertNull(meta.processingTimeTicks(), "Expected null ticks for " + env.recipeType());
            }

            List<String> known = meta.knownRequirements();
            List<String> unknown = meta.unknownRequirements();
            assertFalse(known.isEmpty(), "knownRequirements empty for " + env.recipeType());
            assertFalse(unknown.isEmpty(), "unknownRequirements empty for " + env.recipeType());
            assertTrue(known.size() <= 6, "knownRequirements > 6 for " + env.recipeType() + ": " + known);
            assertTrue(unknown.size() <= 6, "unknownRequirements > 6 for " + env.recipeType() + ": " + unknown);

            for (String req : known) {
                assertFalse(req.isBlank());
                assertTrue(req.length() <= 80, "knownReq > 80 chars (" + req.length() + "): " + req);
                assertFalse(req.contains("\n") || req.contains("\r") || req.contains("\u00A7"));
            }
            for (String req : unknown) {
                assertFalse(req.isBlank());
                assertTrue(req.length() <= 80, "unknownReq > 80 chars (" + req.length() + "): " + req);
                assertFalse(req.contains("\n") || req.contains("\r") || req.contains("\u00A7"));
            }

            if (zeroEnergyTypes.contains(env.recipeType())) {
                assertTrue(unknown.stream().noneMatch(r -> r.contains("energy")),
                        "Zero-energy machine must not falsely emit energy unknown: " + env.recipeType());
            } else {
                assertTrue(unknown.stream().anyMatch(r -> r.contains("energy")),
                        "Energy-consuming machine must contain 'energy' in unknownRequirements: " + env.recipeType());
            }

            assertFalse(schema.inputs().toString().contains("POISONED_TOSTRING"));
            assertFalse(schema.outputs().toString().contains("POISONED_TOSTRING"));
            assertFalse(known.toString().contains("POISONED_TOSTRING"));
            assertFalse(unknown.toString().contains("POISONED_TOSTRING"));
            assertFalse(schema.inputs().toString().contains("@deadbeef"));
        }
    }

    private static final class HostileToStringRecipe implements Recipe<RecipeInput> {
        private final NonNullList<Ingredient> ingredients;

        private HostileToStringRecipe() {
            this.ingredients = NonNullList.create();
            this.ingredients.add(new Ingredient(new ICustomIngredient() {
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

                @Override
                public String toString() {
                    return POISON_TOSTRING;
                }
            }));
        }

        @Override
        public boolean matches(RecipeInput input, Level level) {
            return false;
        }

        @Override
        public ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) {
            return new ItemStack(Items.STONE);
        }

        @Override
        public boolean canCraftInDimensions(int width, int height) {
            return true;
        }

        @Override
        public ItemStack getResultItem(HolderLookup.Provider registries) {
            return new ItemStack(Items.STONE);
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
            return RecipeType.CRAFTING;
        }

        @Override
        public String toString() {
            return POISON_TOSTRING;
        }
    }
}
