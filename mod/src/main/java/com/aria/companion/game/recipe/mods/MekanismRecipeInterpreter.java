package com.aria.companion.game.recipe.mods;

import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.ModRecipeSchemaInterpreter;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.crafting.Recipe;

/**
 * Optional-dependency-free schema interpreter for Mekanism 10.7.x machine recipes.
 *
 * <p>Covers all 26 Mekanism machine recipe types using strict field- and serializer-context
 * disambiguation so Fluid, Chemical, and Item shapes are never inferred from {@code "amount"} and
 * {@code "id"} alone. Excludes {@code mekanism:mek_data}, {@code clear_configuration}, and bin
 * {@code CustomRecipe} serializers.
 */
public final class MekanismRecipeInterpreter implements ModRecipeSchemaInterpreter {
    public static final String ID = "mekanism_codec_v1";

    private enum ShapeKind {
        ITEM_TO_ITEM,
        COMBINING,
        ITEM_CHEM_TO_ITEM,
        NUCLEOSYNTHESIZING,
        CHEM_TO_ITEM,
        SAWING,
        REACTION,
        CHEM_CHEM_TO_CHEM,
        ITEM_TO_CHEM,
        ITEM_CHEM_TO_CHEM,
        FLUID_CHEM_TO_CHEM,
        CHEM_TO_CHEM,
        SEPARATING,
        EVAPORATING,
        ROTARY,
        ENERGY_CONVERSION
    }

    private record MachineDescriptor(
            ShapeKind shape,
            long baseUsageJoulesPerTick,
            Integer defaultProcessingTicks,
            String heatRequirement,
            boolean isMultiblock,
            boolean solarOnly) {}

    private static final Map<String, MachineDescriptor> DESCRIPTORS = Map.ofEntries(
            Map.entry("mekanism:crushing", new MachineDescriptor(ShapeKind.ITEM_TO_ITEM, 50L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:enriching", new MachineDescriptor(ShapeKind.ITEM_TO_ITEM, 50L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:smelting", new MachineDescriptor(ShapeKind.ITEM_TO_ITEM, 50L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:combining", new MachineDescriptor(ShapeKind.COMBINING, 50L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:compressing", new MachineDescriptor(ShapeKind.ITEM_CHEM_TO_ITEM, 100L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:purifying", new MachineDescriptor(ShapeKind.ITEM_CHEM_TO_ITEM, 200L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:injecting", new MachineDescriptor(ShapeKind.ITEM_CHEM_TO_ITEM, 400L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:metallurgic_infusing", new MachineDescriptor(ShapeKind.ITEM_CHEM_TO_ITEM, 50L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:painting", new MachineDescriptor(ShapeKind.ITEM_CHEM_TO_ITEM, 100L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:nucleosynthesizing", new MachineDescriptor(ShapeKind.NUCLEOSYNTHESIZING, 100_000L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:crystallizing", new MachineDescriptor(ShapeKind.CHEM_TO_ITEM, 400L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:sawing", new MachineDescriptor(ShapeKind.SAWING, 50L, 200, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:reaction", new MachineDescriptor(ShapeKind.REACTION, 5L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:chemical_infusing", new MachineDescriptor(ShapeKind.CHEM_CHEM_TO_CHEM, 200L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:pigment_mixing", new MachineDescriptor(ShapeKind.CHEM_CHEM_TO_CHEM, 200L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:chemical_conversion", new MachineDescriptor(ShapeKind.ITEM_TO_CHEM, 0L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:oxidizing", new MachineDescriptor(ShapeKind.ITEM_TO_CHEM, 200L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:pigment_extracting", new MachineDescriptor(ShapeKind.ITEM_TO_CHEM, 200L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:dissolution", new MachineDescriptor(ShapeKind.ITEM_CHEM_TO_CHEM, 400L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:washing", new MachineDescriptor(ShapeKind.FLUID_CHEM_TO_CHEM, 200L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:activating", new MachineDescriptor(ShapeKind.CHEM_TO_CHEM, 0L, null, RecipeProcessMetadata.HEAT_NONE, false, true)),
            Map.entry("mekanism:centrifuging", new MachineDescriptor(ShapeKind.CHEM_TO_CHEM, 200L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:separating", new MachineDescriptor(ShapeKind.SEPARATING, 0L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:evaporating", new MachineDescriptor(ShapeKind.EVAPORATING, 0L, null, RecipeProcessMetadata.HEAT_BLOCK_SOURCE, true, false)),
            Map.entry("mekanism:rotary", new MachineDescriptor(ShapeKind.ROTARY, 50L, null, RecipeProcessMetadata.HEAT_NONE, false, false)),
            Map.entry("mekanism:energy_conversion", new MachineDescriptor(ShapeKind.ENERGY_CONVERSION, 0L, null, RecipeProcessMetadata.HEAT_NONE, false, false)));

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(EncodedRecipeEnvelope envelope, Recipe<?> recipeOrNull) {
        if (envelope == null) {
            return false;
        }
        String type = ModRecipeInterpreters.normalizeId(envelope.recipeType());
        String serializer = ModRecipeInterpreters.normalizeId(envelope.serializerId());
        return DESCRIPTORS.containsKey(type) || DESCRIPTORS.containsKey(serializer);
    }

    @Override
    public InterpretedRecipeSchema interpret(
            EncodedRecipeEnvelope envelope,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (envelope == null) {
            return InterpretedRecipeSchema.unhandled();
        }
        String machineType = resolveMachineType(envelope);
        MachineDescriptor desc = DESCRIPTORS.get(machineType);
        if (desc == null) {
            return InterpretedRecipeSchema.unhandled();
        }
        if (envelope.payloadTruncated()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "truncated_mekanism_encoded_payload", Set.of("payload_truncated"));
        }
        JsonObject root = envelope.encodedJson();
        if (root == null) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_mekanism_encoded_payload", Set.of("missing_codec_payload"));
        }
        Map<String, String> safeNames = displayNameById == null ? Map.of() : displayNameById;

        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        List<RecipeOutputSpec> outputs = new ArrayList<>();
        Set<String> unsupportedMechanics = new LinkedHashSet<>();
        List<String> knownReqs = new ArrayList<>();
        List<String> unknownReqs = new ArrayList<>();

        Boolean perTickUsage = Boolean.FALSE;
        Integer processingTicks = desc.defaultProcessingTicks();
        boolean dynamicOrIncomplete = false;
        String rejectionReason = null;

        switch (desc.shape()) {
            case ITEM_TO_ITEM -> {
                rejectionReason = addItemInput(root, "input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addItemOutput(root, "output", 1.0d, RecipeOutputSpec.PROB_GUARANTEED, recipeOrNull, registriesOrNull, safeNames, outputs);
                }
            }
            case COMBINING -> {
                rejectionReason = addItemInput(root, "main_input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addItemInput(root, "extra_input", 1, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                if (rejectionReason == null) {
                    rejectionReason = addItemOutput(root, "output", 1.0d, RecipeOutputSpec.PROB_GUARANTEED, recipeOrNull, registriesOrNull, safeNames, outputs);
                }
            }
            case ITEM_CHEM_TO_ITEM, NUCLEOSYNTHESIZING -> {
                perTickUsage = ModRecipeInterpreters.parseRequiredBoolean(root, "per_tick_usage");
                if (perTickUsage == null) {
                    rejectionReason = "missing_or_invalid_per_tick_usage";
                    break;
                }
                if (desc.shape() == ShapeKind.NUCLEOSYNTHESIZING) {
                    processingTicks = ModRecipeInterpreters.parseOptionalPositiveInt(root, "duration");
                    if (processingTicks == null) {
                        rejectionReason = "missing_or_invalid_nucleosynthesizing_duration";
                        break;
                    }
                }
                rejectionReason = addItemInput(root, "item_input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalInput(root, "chemical_input", 1, perTickUsage, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                if (rejectionReason == null) {
                    rejectionReason = addItemOutput(root, "output", 1.0d, RecipeOutputSpec.PROB_GUARANTEED, recipeOrNull, registriesOrNull, safeNames, outputs);
                }
            }
            case CHEM_TO_ITEM -> {
                rejectionReason = addChemicalInput(root, "input", 0, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addItemOutput(root, "output", 1.0d, RecipeOutputSpec.PROB_GUARANTEED, recipeOrNull, registriesOrNull, safeNames, outputs);
                }
            }
            case SAWING -> {
                rejectionReason = addItemInput(root, "input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason != null) {
                    break;
                }
                boolean hasMain = root.has("main_output");
                boolean hasSecondary = root.has("secondary_output");
                if (!hasMain && !hasSecondary) {
                    rejectionReason = "missing_sawing_outputs";
                    break;
                }
                if (hasMain) {
                    rejectionReason = addItemOutput(root, "main_output", 1.0d, RecipeOutputSpec.PROB_GUARANTEED, recipeOrNull, registriesOrNull, safeNames, outputs);
                }
                if (rejectionReason == null && hasSecondary) {
                    double secondaryChance = ModRecipeInterpreters.parseOptionalDoubleStrict(root, "secondary_chance", 1.0d);
                    if (!Double.isFinite(secondaryChance) || secondaryChance <= 0.0d || secondaryChance > 1.0d) {
                        rejectionReason = "invalid_sawing_secondary_chance";
                        break;
                    }
                    String probKind = secondaryChance >= 0.9999d
                            ? RecipeOutputSpec.PROB_GUARANTEED
                            : RecipeOutputSpec.PROB_CHANCE;
                    rejectionReason = addItemOutput(root, "secondary_output", secondaryChance, probKind, recipeOrNull, registriesOrNull, safeNames, outputs);
                    if (rejectionReason == null && !RecipeOutputSpec.PROB_GUARANTEED.equals(probKind)) {
                        knownReqs.add("sawing_secondary_chance:" + secondaryChance);
                    }
                }
            }
            case REACTION -> {
                processingTicks = ModRecipeInterpreters.parseOptionalPositiveInt(root, "duration");
                if (processingTicks == null) {
                    rejectionReason = "missing_or_invalid_reaction_duration";
                    break;
                }
                long energyRequired = 0L;
                if (root.has("energy_required")) {
                    Integer rawZeroCheck = ModRecipeInterpreters.parseOptionalIntStrict(root, "energy_required");
                    long strictLong = ModRecipeInterpreters.parseStrictPositiveLong(root, "energy_required");
                    if (Integer.valueOf(Integer.MIN_VALUE).equals(rawZeroCheck)
                            || (rawZeroCheck != null && rawZeroCheck < 0)) {
                        rejectionReason = "invalid_reaction_energy_required";
                        break;
                    }
                    energyRequired = Math.max(0L, strictLong);
                }
                rejectionReason = addItemInput(root, "item_input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addFluidInput(root, "fluid_input", 1, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                if (rejectionReason == null) {
                    rejectionReason = addChemicalInput(root, "chemical_input", 2, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                boolean hasItemOut = root.has("item_output");
                boolean hasChemOut = root.has("chemical_output");
                if (rejectionReason == null && !hasItemOut && !hasChemOut) {
                    rejectionReason = "missing_reaction_outputs";
                    break;
                }
                if (rejectionReason == null && hasItemOut) {
                    rejectionReason = addItemOutput(root, "item_output", 1.0d, RecipeOutputSpec.PROB_GUARANTEED, recipeOrNull, registriesOrNull, safeNames, outputs);
                }
                if (rejectionReason == null && hasChemOut) {
                    rejectionReason = addChemicalOutput(root, "chemical_output", safeNames, outputs);
                }
                if (energyRequired > 0L) {
                    knownReqs.add("extra_energy_required_joules:" + energyRequired);
                }
            }
            case CHEM_CHEM_TO_CHEM -> {
                rejectionReason = addChemicalInput(root, "left_input", 0, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalInput(root, "right_input", 1, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "output", safeNames, outputs);
                }
            }
            case ITEM_TO_CHEM -> {
                rejectionReason = addItemInput(root, "input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "output", safeNames, outputs);
                }
            }
            case ITEM_CHEM_TO_CHEM -> {
                perTickUsage = ModRecipeInterpreters.parseRequiredBoolean(root, "per_tick_usage");
                if (perTickUsage == null) {
                    rejectionReason = "missing_or_invalid_per_tick_usage";
                    break;
                }
                rejectionReason = addItemInput(root, "item_input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalInput(root, "chemical_input", 1, perTickUsage, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "output", safeNames, outputs);
                }
            }
            case FLUID_CHEM_TO_CHEM -> {
                rejectionReason = addFluidInput(root, "fluid_input", 0, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalInput(root, "chemical_input", 1, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                }
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "output", safeNames, outputs);
                }
            }
            case CHEM_TO_CHEM -> {
                rejectionReason = addChemicalInput(root, "input", 0, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "output", safeNames, outputs);
                }
            }
            case SEPARATING -> {
                long multiplier = ModRecipeInterpreters.parsePositiveLongOrDefault(root, "energy_multiplier", 1L);
                if (multiplier <= 0L) {
                    rejectionReason = "invalid_separating_energy_multiplier";
                    break;
                }
                rejectionReason = addFluidInput(root, "input", 0, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "left_chemical_output", safeNames, outputs);
                }
                if (rejectionReason == null) {
                    rejectionReason = addChemicalOutput(root, "right_chemical_output", safeNames, outputs);
                }
                knownReqs.add("energy_multiplier:" + multiplier);
                unknownReqs.add("electrolytic_separator_fe_per_tick_unknown");
            }
            case EVAPORATING -> {
                rejectionReason = addFluidInput(root, "input", 0, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    rejectionReason = addFluidOutput(root, "output", safeNames, outputs);
                }
            }
            case ROTARY -> {
                boolean hasFluidIn = root.has("fluid_input");
                boolean hasChemOut = root.has("chemical_output");
                boolean hasChemIn = root.has("chemical_input");
                boolean hasFluidOut = root.has("fluid_output");
                if ((hasFluidIn != hasChemOut) || (hasChemIn != hasFluidOut) || (!hasFluidIn && !hasChemIn)) {
                    rejectionReason = "malformed_rotary_conversion_pair";
                    break;
                }
                int slot = 0;
                if (hasFluidIn) {
                    rejectionReason = addFluidInput(root, "fluid_input", slot++, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                    if (rejectionReason == null) {
                        rejectionReason = addChemicalOutput(root, "chemical_output", safeNames, outputs);
                    }
                    knownReqs.add("rotary_mode:decondensentrating_fluid_to_gas");
                }
                if (rejectionReason == null && hasChemIn) {
                    rejectionReason = addChemicalInput(root, "chemical_input", slot, false, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                    if (rejectionReason == null) {
                        rejectionReason = addFluidOutput(root, "fluid_output", safeNames, outputs);
                    }
                    knownReqs.add("rotary_mode:condensentrating_gas_to_fluid");
                }
            }
            case ENERGY_CONVERSION -> {
                rejectionReason = addItemInput(root, "input", 0, registriesOrNull, safeNames, inputs, unsupportedMechanics);
                if (rejectionReason == null) {
                    long joules = ModRecipeInterpreters.parseStrictPositiveLong(root, "output");
                    if (joules <= 0L) {
                        rejectionReason = "invalid_energy_conversion_output";
                        break;
                    }
                    outputs.add(RecipeOutputSpec.dynamicOutput("energy:" + joules + "_j"));
                    knownReqs.add("energy_output_joules:" + joules);
                    dynamicOrIncomplete = true;
                }
            }
        }

        if (rejectionReason != null) {
            Set<String> reasons = new LinkedHashSet<>(unsupportedMechanics);
            reasons.add(rejectionReason);
            return InterpretedRecipeSchema.rejected(ID, rejectionReason, reasons);
        }

        populateMekanismMetadata(
                machineType, desc, perTickUsage, processingTicks, knownReqs, unknownReqs);

        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                machineType,
                processingTicks,
                desc.heatRequirement(),
                perTickUsage,
                1,
                1,
                List.of(),
                knownReqs,
                unknownReqs);

        return new InterpretedRecipeSchema(
                true, ID, inputs, outputs, unsupportedMechanics, metadata, dynamicOrIncomplete, "");
    }

    private static String resolveMachineType(EncodedRecipeEnvelope envelope) {
        String type = ModRecipeInterpreters.normalizeId(envelope.recipeType());
        if (DESCRIPTORS.containsKey(type)) {
            return type;
        }
        String serializer = ModRecipeInterpreters.normalizeId(envelope.serializerId());
        return DESCRIPTORS.containsKey(serializer) ? serializer : "";
    }

    private static String addItemInput(
            JsonObject root,
            String field,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            List<RecipeIngredientSpec> outInputs,
            Set<String> unsupportedMechanics) {
        if (!root.has(field)) {
            return "missing_item_input:" + field;
        }
        RecipeIngredientSpec spec = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                root.get(field), slotIndex, registriesOrNull, displayNameById);
        if (spec == null || spec.customOrUnsupported()) {
            String reason = spec == null || spec.unsupportedReason().isEmpty()
                    ? "unsupported_item_input:" + field
                    : spec.unsupportedReason();
            unsupportedMechanics.add(reason);
            return reason;
        }
        outInputs.add(spec);
        return null;
    }

    private static String addFluidInput(
            JsonObject root,
            String field,
            int slotIndex,
            boolean perTickUsage,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            List<RecipeIngredientSpec> outInputs,
            Set<String> unsupportedMechanics) {
        if (!root.has(field)) {
            return "missing_fluid_input:" + field;
        }
        RecipeIngredientSpec spec = ModRecipeInterpreters.parseFluidIngredientJson(
                root.get(field), slotIndex, perTickUsage, registriesOrNull, displayNameById, unsupportedMechanics, 0);
        if (spec.customOrUnsupported()) {
            String reason = spec.unsupportedReason().isEmpty()
                    ? "unsupported_fluid_input:" + field
                    : spec.unsupportedReason();
            unsupportedMechanics.add(reason);
            return reason;
        }
        outInputs.add(spec);
        return null;
    }

    private static String addChemicalInput(
            JsonObject root,
            String field,
            int slotIndex,
            boolean perTickUsage,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            List<RecipeIngredientSpec> outInputs,
            Set<String> unsupportedMechanics) {
        if (!root.has(field)) {
            return "missing_chemical_input:" + field;
        }
        RecipeIngredientSpec spec = ModRecipeInterpreters.parseChemicalIngredientJson(
                root.get(field), slotIndex, perTickUsage, registriesOrNull, displayNameById, unsupportedMechanics, 0);
        if (spec.customOrUnsupported()) {
            String reason = spec.unsupportedReason().isEmpty()
                    ? "unsupported_chemical_input:" + field
                    : spec.unsupportedReason();
            unsupportedMechanics.add(reason);
            return reason;
        }
        outInputs.add(spec);
        return null;
    }

    private static String addItemOutput(
            JsonObject root,
            String field,
            double chance,
            String probabilityKind,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            List<RecipeOutputSpec> outOutputs) {
        if (!root.has(field)) {
            return "missing_item_output:" + field;
        }
        RecipeOutputSpec out = BoundedRecipeCodecExtractor.parseItemOutputJson(
                root.get(field), displayNameById, chance, probabilityKind);
        if (out == null || !out.isItemOutput() || out.dynamicOrEmpty()) {
            return "malformed_item_output:" + field;
        }
        outOutputs.add(
                ModRecipeInterpreters.supplementRuntimeOutputComponents(out, recipeOrNull, registriesOrNull));
        return null;
    }

    private static String addFluidOutput(
            JsonObject root,
            String field,
            Map<String, String> displayNameById,
            List<RecipeOutputSpec> outOutputs) {
        if (!root.has(field)) {
            return "missing_fluid_output:" + field;
        }
        JsonElement el = root.get(field);
        RecipeOutputSpec out = ModRecipeInterpreters.parseFluidStackOutputJson(el, displayNameById);
        if (out == null) {
            return "malformed_fluid_output:" + field;
        }
        outOutputs.add(out);
        return null;
    }

    private static String addChemicalOutput(
            JsonObject root,
            String field,
            Map<String, String> displayNameById,
            List<RecipeOutputSpec> outOutputs) {
        if (!root.has(field)) {
            return "missing_chemical_output:" + field;
        }
        JsonElement el = root.get(field);
        RecipeOutputSpec out = ModRecipeInterpreters.parseChemicalStackOutputJson(el, displayNameById);
        if (out == null) {
            return "malformed_chemical_output:" + field;
        }
        outOutputs.add(out);
        return null;
    }

    private static void populateMekanismMetadata(
            String machineType,
            MachineDescriptor desc,
            Boolean perTickUsage,
            Integer processingTicks,
            List<String> knownReqs,
            List<String> unknownReqs) {
        if (desc.baseUsageJoulesPerTick() > 0L) {
            knownReqs.add("base_energy_j_per_tick:" + desc.baseUsageJoulesPerTick());
        } else {
            knownReqs.add("zero_base_machine_energy_cost");
        }
        if (processingTicks != null) {
            knownReqs.add("processing_ticks:" + processingTicks);
        }
        if (Boolean.TRUE.equals(perTickUsage)) {
            knownReqs.add("per_tick_chemical_usage:true");
        }
        if (desc.isMultiblock()) {
            knownReqs.add("multiblock_machine");
            unknownReqs.add("multiblock_structure_and_height_unverified");
            unknownReqs.add("evaporation_solar_or_resistive_heat_unverified");
        }
        if (desc.solarOnly()) {
            unknownReqs.add("direct_sky_access_and_daylight_unverified");
        }
        if (desc.baseUsageJoulesPerTick() > 0L) {
            unknownReqs.add("fe_energy_supply_and_upgrade_scaling_unverified");
        }
        if (!"mekanism:energy_conversion".equals(machineType)
                && !"mekanism:chemical_conversion".equals(machineType)) {
            unknownReqs.add("side_config_and_auto_eject_unverified");
        }
        unknownReqs.add("player_machine_ownership_unknown");
    }
}
