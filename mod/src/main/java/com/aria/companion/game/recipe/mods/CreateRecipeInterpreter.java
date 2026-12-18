package com.aria.companion.game.recipe.mods;

import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.ModRecipeSchemaInterpreter;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeStageSpec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;

/**
 * Optional-dependency-free schema interpreter for Create 6.0.x machine recipes.
 *
 * <p>Covers processing recipes, deploying/item application (preserving {@code keep_held_item}
 * catalyst roles), multi-stage {@code create:sequenced_assembly} (stripping stage slot-0
 * transitional re-injections, scaling loop consumables, and normalizing weighted outputs), and
 * {@code create:mechanical_crafting}. Excludes {@code CustomRecipe} types such as
 * {@code create:toolbox_dyeing} and {@code create:item_copying}.
 */
public final class CreateRecipeInterpreter implements ModRecipeSchemaInterpreter {
    public static final String ID = "create_codec_v1";

    private static final String TYPE_SEQUENCED_ASSEMBLY = "create:sequenced_assembly";
    private static final String TYPE_MECHANICAL_CRAFTING = "create:mechanical_crafting";
    private static final String TYPE_DEPLOYING = "create:deploying";
    private static final String TYPE_ITEM_APPLICATION = "create:item_application";
    private static final String TYPE_SANDPAPER_POLISHING = "create:sandpaper_polishing";

    private static final Set<String> KINETIC_PROCESSING_TYPES = Set.of(
            "create:compacting",
            "create:crushing",
            "create:cutting",
            "create:haunting",
            "create:milling",
            "create:mixing",
            "create:pressing",
            "create:splashing",
            "create:basin",
            TYPE_DEPLOYING);

    private static final Set<String> NON_KINETIC_PROCESSING_TYPES = Set.of(
            "create:emptying",
            "create:filling",
            "create:conversion",
            TYPE_ITEM_APPLICATION,
            TYPE_SANDPAPER_POLISHING);

    private static final Set<String> BASIN_TYPES = Set.of("create:mixing", "create:compacting", "create:basin");
    private static final Set<String> FAN_TYPES = Set.of("create:haunting", "create:splashing");

    private static final int MAX_SEQUENCE_LOOPS = 1024;
    private static final int MAX_WIRE_REQUIREMENTS = 6;

    private record CreateMachineProfile(
            String blockId,
            boolean kinetic,
            boolean requiresMediumSpeed,
            double defaultStressImpact,
            boolean basinOperating,
            String stressScopeLabel,
            String placementKnownRule,
            String placementNextCheck,
            String speedScaleKnownRule,
            String legacyUnknownToken) {}

    private static final CreateMachineProfile FALLBACK_NON_KINETIC_PROFILE = new CreateMachineProfile(
            "",
            false,
            false,
            0.0d,
            false,
            "",
            "rule:machine_placement_and_automation",
            "next_check:verify_machine_placement_and_io",
            "",
            "machine_placement_and_automation_unverified");

    // Verified against create-1.21.1-6.0.10.jar bytecode:
    // MechanicalMixerBlock -> SpeedLevel.MEDIUM (CKinetics.mediumSpeed = 30.0f) & CStress.setImpact(4.0);
    // BasinOperatingBlockEntity.getBasin() -> below(2); BasinBlockEntity.getHeatLevelOf() -> below(1);
    // Press/CrushingWheel/Millstone/Saw/Fan/Deployer/Crafter inherit SpeedLevel.NONE (>0 RPM).
    private static final Map<String, CreateMachineProfile> MACHINE_PROFILES = Map.ofEntries(
            Map.entry(
                    "create:mixing",
                    new CreateMachineProfile(
                            "create:mechanical_mixer",
                            true,
                            true,
                            4.0d,
                            true,
                            "su/rpm",
                            "rule:mixer_2_above_basin(1_air_gap)",
                            "next_check:mixer_2_above_basin(1_air_gap)",
                            "recipe:duration_varies_with_rpm",
                            "")),
            Map.entry(
                    "create:compacting",
                    new CreateMachineProfile(
                            "create:mechanical_press",
                            true,
                            false,
                            8.0d,
                            true,
                            "su/rpm",
                            "rule:press_2_above_basin(1_air_gap)",
                            "next_check:press_2_above_basin(1_air_gap)",
                            "",
                            "")),
            Map.entry(
                    "create:basin",
                    new CreateMachineProfile(
                            "create:mechanical_press",
                            true,
                            false,
                            8.0d,
                            true,
                            "su/rpm",
                            "rule:press_2_above_basin(1_air_gap)",
                            "next_check:press_2_above_basin(1_air_gap)",
                            "",
                            "")),
            Map.entry(
                    "create:pressing",
                    new CreateMachineProfile(
                            "create:mechanical_press",
                            true,
                            false,
                            8.0d,
                            false,
                            "su/rpm",
                            "rule:press_over_depot_or_belt(no_basin)",
                            "next_check:press_over_depot_or_belt_not_basin",
                            "",
                            "")),
            Map.entry(
                    "create:crushing",
                    new CreateMachineProfile(
                            "create:crushing_wheel",
                            true,
                            false,
                            8.0d,
                            false,
                            "su/rpm_per_wheel",
                            "rule:dual_opposite_wheels_1_gap",
                            "next_check:pair_opposite_wheels_1_gap_input_top",
                            "recipe:duration_scales_with_wheel_rpm",
                            "")),
            Map.entry(
                    "create:milling",
                    new CreateMachineProfile(
                            "create:millstone",
                            true,
                            false,
                            4.0d,
                            false,
                            "su/rpm",
                            "rule:millstone_top_in_side_out",
                            "next_check:millstone_input_and_output_space",
                            "recipe:duration_scales_by_rpm/16",
                            "")),
            Map.entry(
                    "create:cutting",
                    new CreateMachineProfile(
                            "create:mechanical_saw",
                            true,
                            false,
                            4.0d,
                            false,
                            "su/rpm",
                            "rule:upright_saw_belt_or_drop_path",
                            "next_check:upright_saw_placement_and_filter",
                            "recipe:duration_scales_by_rpm/24",
                            "")),
            Map.entry(
                    "create:splashing",
                    new CreateMachineProfile(
                            "create:encased_fan",
                            true,
                            false,
                            2.0d,
                            false,
                            "su/rpm",
                            "rule:fan_airflow_water(base_150t)",
                            "next_check:water_catalyst_in_fan_airflow_path",
                            "",
                            "encased_fan_airflow_catalyst_unverified")),
            Map.entry(
                    "create:haunting",
                    new CreateMachineProfile(
                            "create:encased_fan",
                            true,
                            false,
                            2.0d,
                            false,
                            "su/rpm",
                            "rule:fan_airflow_soul_fire(base_150t)",
                            "next_check:soul_fire_or_campfire_in_airflow",
                            "",
                            "encased_fan_airflow_catalyst_unverified")),
            Map.entry(
                    TYPE_DEPLOYING,
                    new CreateMachineProfile(
                            "create:deployer",
                            true,
                            false,
                            4.0d,
                            false,
                            "su/rpm",
                            "rule:deployer_faces_belt_or_depot",
                            "next_check:deployer_held_item_and_target_depot",
                            "",
                            "deployer_contraption_or_hand_reach_unverified")),
            Map.entry(
                    "create:filling",
                    new CreateMachineProfile(
                            "create:spout",
                            false,
                            false,
                            0.0d,
                            false,
                            "",
                            "rule:spout_2_above_depot_or_belt(20t)",
                            "next_check:spout_2_above_depot_with_fluid_supply",
                            "",
                            "spout_or_drain_fluid_network_unverified")),
            Map.entry(
                    "create:emptying",
                    new CreateMachineProfile(
                            "create:item_drain",
                            false,
                            false,
                            0.0d,
                            false,
                            "",
                            "rule:item_drain_extracts_fluid(20t)",
                            "next_check:item_drain_with_pipe_and_tank_space",
                            "",
                            "spout_or_drain_fluid_network_unverified")),
            Map.entry(
                    TYPE_ITEM_APPLICATION,
                    new CreateMachineProfile(
                            "",
                            false,
                            false,
                            0.0d,
                            false,
                            "",
                            "rule:apply_held_item_to_world_block",
                            "next_check:place_target_block_and_apply_item",
                            "",
                            "in_world_block_target_placement_unverified")),
            Map.entry(
                    TYPE_SANDPAPER_POLISHING,
                    new CreateMachineProfile(
                            "",
                            false,
                            false,
                            0.0d,
                            false,
                            "",
                            "rule:sandpaper_in_hand_or_deployer",
                            "next_check:check_sandpaper_durability_or_deployer",
                            "",
                            "sandpaper_offhand_or_deployer_unverified")),
            Map.entry(
                    "create:conversion",
                    new CreateMachineProfile(
                            "",
                            false,
                            false,
                            0.0d,
                            false,
                            "",
                            "rule:world_item_conversion",
                            "next_check:verify_world_conversion_conditions",
                            "",
                            "machine_placement_and_automation_unverified")));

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
        return isKnownCreateMachineType(type) || isKnownCreateMachineType(serializer);
    }

    private static boolean isKnownCreateMachineType(String id) {
        return KINETIC_PROCESSING_TYPES.contains(id)
                || NON_KINETIC_PROCESSING_TYPES.contains(id)
                || TYPE_SEQUENCED_ASSEMBLY.equals(id)
                || TYPE_MECHANICAL_CRAFTING.equals(id);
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
        if (machineType.isEmpty()) {
            return InterpretedRecipeSchema.unhandled();
        }
        com.aria.companion.game.recipe.RecipeCaptureContext ctx =
                com.aria.companion.game.recipe.RecipeCaptureContext.current();
        MachineRuleConfigSnapshot snapshot = ctx != null
                ? ctx.getOrCaptureCreateConfig(ModMachineConfigProbe::captureCreateAll)
                : ModMachineConfigProbe.captureCreateFor(machineType);
        return interpret(envelope, recipeOrNull, registriesOrNull, displayNameById, snapshot);
    }

    /**
     * Interprets a Create recipe using an explicit {@link MachineRuleConfigSnapshot} so callers and
     * tests can distinguish static mod defaults ({@code default_cfg:}) from live server config
     * ({@code runtime_cfg:} / {@code runtime_cfg_override:}).
     */
    public InterpretedRecipeSchema interpret(
            EncodedRecipeEnvelope envelope,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            MachineRuleConfigSnapshot configSnapshot) {
        if (envelope == null) {
            return InterpretedRecipeSchema.unhandled();
        }
        String machineType = resolveMachineType(envelope);
        if (machineType.isEmpty()) {
            return InterpretedRecipeSchema.unhandled();
        }
        if (envelope.payloadTruncated()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "truncated_create_encoded_payload", Set.of("payload_truncated"));
        }
        MachineRuleConfigSnapshot snapshot =
                configSnapshot == null ? MachineRuleConfigSnapshot.defaults() : configSnapshot;
        Map<String, String> safeNames = displayNameById == null ? Map.of() : displayNameById;
        JsonObject root = envelope.encodedJson();
        if (root == null) {
            if (TYPE_MECHANICAL_CRAFTING.equals(machineType) && recipeOrNull instanceof ShapedRecipe shaped) {
                return interpretMechanicalCraftingFromRuntime(shaped, registriesOrNull, safeNames, snapshot);
            }
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_create_encoded_payload", Set.of("missing_codec_payload"));
        }

        return switch (machineType) {
            case TYPE_SEQUENCED_ASSEMBLY ->
                    interpretSequencedAssembly(root, recipeOrNull, registriesOrNull, safeNames, snapshot);
            case TYPE_MECHANICAL_CRAFTING ->
                    interpretMechanicalCrafting(root, recipeOrNull, registriesOrNull, safeNames, snapshot);
            default -> interpretProcessing(machineType, root, recipeOrNull, registriesOrNull, safeNames, snapshot);
        };
    }

    private static String resolveMachineType(EncodedRecipeEnvelope envelope) {
        String type = ModRecipeInterpreters.normalizeId(envelope.recipeType());
        if (isKnownCreateMachineType(type)) {
            return type;
        }
        String serializer = ModRecipeInterpreters.normalizeId(envelope.serializerId());
        return isKnownCreateMachineType(serializer) ? serializer : "";
    }

    private InterpretedRecipeSchema interpretProcessing(
            String machineType,
            JsonObject root,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            MachineRuleConfigSnapshot snapshot) {
        if (!root.has("ingredients") || !root.get("ingredients").isJsonArray()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_or_invalid_create_ingredients", Set.of("malformed_create_ingredients"));
        }
        if (!root.has("results") || !root.get("results").isJsonArray()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_or_invalid_create_results", Set.of("malformed_create_results"));
        }
        JsonArray ingArr = root.getAsJsonArray("ingredients");
        JsonArray resArr = root.getAsJsonArray("results");
        if (ingArr.isEmpty() || resArr.isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "empty_create_ingredients_or_results", Set.of("malformed_create_payload"));
        }

        boolean isApplication =
                TYPE_DEPLOYING.equals(machineType) || TYPE_ITEM_APPLICATION.equals(machineType);
        boolean keepHeldItem = false;
        if (isApplication && root.has("keep_held_item")) {
            Boolean parsedKeep = ModRecipeInterpreters.parseRequiredBoolean(root, "keep_held_item");
            if (parsedKeep == null) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_keep_held_item", Set.of("malformed_keep_held_item"));
            }
            keepHeldItem = parsedKeep;
        }

        String heat = parseHeatCondition(root);
        if (heat == null) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_create_heat_requirement", Set.of("malformed_heat_requirement"));
        }

        Integer rawTime = ModRecipeInterpreters.parseOptionalIntStrict(root, "processing_time");
        if (Integer.valueOf(Integer.MIN_VALUE).equals(rawTime) || (rawTime != null && rawTime <= 0)) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_create_processing_time", Set.of("malformed_processing_time"));
        }
        Integer processingTimeTicks = rawTime;

        Set<String> unsupportedMechanics = new LinkedHashSet<>();
        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        int ingLimit = Math.min(ingArr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        for (int i = 0; i < ingLimit; i++) {
            RecipeIngredientSpec spec = parseCreateIngredientElement(
                    ingArr.get(i), i, registriesOrNull, displayNameById, unsupportedMechanics);
            if (isApplication && i == 1 && keepHeldItem && !spec.customOrUnsupported()) {
                spec = spec.withRole(RecipeIngredientSpec.ROLE_CATALYST);
            }
            if (spec.customOrUnsupported()) {
                return InterpretedRecipeSchema.rejected(
                        ID,
                        "unsupported_create_ingredient:" + spec.unsupportedReason(),
                        Set.of(
                                spec.unsupportedReason().isEmpty()
                                        ? "unsupported_create_ingredient"
                                        : spec.unsupportedReason()));
            }
            inputs.add(spec);
        }

        List<String> knownReqs = new ArrayList<>();
        List<String> unknownReqs = new ArrayList<>();
        List<RecipeOutputSpec> outputs = new ArrayList<>();
        boolean hasChanceOutput = false;
        int resLimit = Math.min(resArr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        for (int i = 0; i < resLimit; i++) {
            RecipeOutputSpec out = parseCreateResultElement(
                    resArr.get(i), recipeOrNull, registriesOrNull, displayNameById, unsupportedMechanics);
            if (out == null) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_create_result_entry", Set.of("malformed_create_results"));
            }
            if (!out.isGuaranteed()) {
                hasChanceOutput = true;
            }
            outputs.add(out);
        }

        if (keepHeldItem) {
            addWireToken(knownReqs, "keep_held_item_catalyst_retained");
        }
        if (hasChanceOutput) {
            addWireToken(knownReqs, "chance_outputs_present");
        }
        if (processingTimeTicks != null) {
            addWireToken(knownReqs, "base_processing_time_ticks:" + processingTimeTicks);
        }
        if (!RecipeProcessMetadata.HEAT_NONE.equals(heat)) {
            addWireToken(knownReqs, "heat:" + heat);
        }
        populateCreateProcessingEvidence(
                machineType, heat, processingTimeTicks, snapshot, knownReqs, unknownReqs);

        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                machineType,
                processingTimeTicks,
                heat,
                Boolean.FALSE,
                1,
                1,
                List.of(),
                knownReqs,
                unknownReqs);

        return new InterpretedRecipeSchema(
                true, ID, inputs, outputs, unsupportedMechanics, metadata, false, "");
    }

    private InterpretedRecipeSchema interpretSequencedAssembly(
            JsonObject root,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            MachineRuleConfigSnapshot snapshot) {
        if (!root.has("ingredient")) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_sequenced_assembly_ingredient", Set.of("malformed_sequenced_assembly"));
        }
        if (!root.has("transitional_item") || !root.get("transitional_item").isJsonObject()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_sequenced_transitional_item", Set.of("malformed_sequenced_assembly"));
        }
        if (!root.has("sequence") || !root.get("sequence").isJsonArray() || root.getAsJsonArray("sequence").isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_sequenced_assembly_steps", Set.of("malformed_sequenced_assembly"));
        }
        if (!root.has("results") || !root.get("results").isJsonArray() || root.getAsJsonArray("results").isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_sequenced_assembly_results", Set.of("malformed_sequenced_assembly"));
        }

        Integer parsedLoops = ModRecipeInterpreters.parseOptionalIntStrict(root, "loops");
        if (Integer.valueOf(Integer.MIN_VALUE).equals(parsedLoops)) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_sequenced_assembly_loops", Set.of("malformed_sequenced_loops"));
        }
        int loops = parsedLoops == null ? 1 : parsedLoops;
        if (loops <= 0 || loops > MAX_SEQUENCE_LOOPS) {
            return InterpretedRecipeSchema.rejected(
                    ID, "out_of_range_sequenced_assembly_loops", Set.of("malformed_sequenced_loops"));
        }

        RecipeIngredientSpec baseInput = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                root.get("ingredient"), 0, registriesOrNull, displayNameById);
        if (baseInput == null || baseInput.customOrUnsupported()) {
            return InterpretedRecipeSchema.rejected(
                    ID,
                    "unsupported_sequenced_base_ingredient",
                    Set.of(baseInput == null ? "malformed_sequenced_base" : baseInput.unsupportedReason()));
        }

        RecipeOutputSpec transitionalOut = BoundedRecipeCodecExtractor.parseItemOutputJson(
                root.get("transitional_item"), displayNameById, 1.0d, RecipeOutputSpec.PROB_GUARANTEED);
        if (transitionalOut == null || !transitionalOut.isItemOutput() || transitionalOut.dynamicOrEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_sequenced_transitional_item", Set.of("malformed_sequenced_transitional_item"));
        }
        String transitionalId = transitionalOut.itemId();

        Set<String> unsupportedMechanics = new LinkedHashSet<>();
        List<RecipeIngredientSpec> aggregateInputs = new ArrayList<>();
        aggregateInputs.add(baseInput);
        int nextSlot = 1;

        JsonArray seqArr = root.getAsJsonArray("sequence");
        List<RecipeStageSpec> stages = new ArrayList<>();
        List<String> knownReqs = new ArrayList<>();
        List<String> unknownReqs = new ArrayList<>();
        String overallHeat = RecipeProcessMetadata.HEAT_NONE;
        long totalKnownTicks = 0L;
        Set<String> stepTypes = new LinkedHashSet<>();

        int stageLimit = Math.min(seqArr.size(), RecipeStageSpec.MAX_STAGES_PER_RECIPE);
        boolean stagesExceededCap = seqArr.size() > RecipeStageSpec.MAX_STAGES_PER_RECIPE;

        for (int idx = 0; idx < stageLimit; idx++) {
            JsonElement stepEl = seqArr.get(idx);
            if (stepEl == null || !stepEl.isJsonObject()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_sequence_step_object", Set.of("malformed_sequenced_step"));
            }
            JsonObject stepObj = stepEl.getAsJsonObject();
            String stepType = ModRecipeInterpreters.normalizeId(
                    BoundedRecipeCodecExtractor.safeJsonString(stepObj, "type", ""));
            if (stepType.isEmpty()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "missing_sequence_step_type", Set.of("malformed_sequenced_step"));
            }
            stepTypes.add(stepType);
            boolean isDeployingStep = TYPE_DEPLOYING.equals(stepType) || TYPE_ITEM_APPLICATION.equals(stepType);
            boolean stepKeepHeld = false;
            if (isDeployingStep && stepObj.has("keep_held_item")) {
                Boolean parsedKeep = ModRecipeInterpreters.parseRequiredBoolean(stepObj, "keep_held_item");
                if (parsedKeep == null) {
                    return InterpretedRecipeSchema.rejected(
                            ID, "malformed_sequence_step_keep_held_item", Set.of("malformed_keep_held_item"));
                }
                stepKeepHeld = parsedKeep;
            }
            String stepHeat = parseHeatCondition(stepObj);
            if (stepHeat == null) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_sequence_step_heat", Set.of("malformed_heat_requirement"));
            }
            overallHeat = strongerHeat(overallHeat, stepHeat);

            Integer rawStepTime = ModRecipeInterpreters.parseOptionalIntStrict(stepObj, "processing_time");
            if (Integer.valueOf(Integer.MIN_VALUE).equals(rawStepTime) || (rawStepTime != null && rawStepTime <= 0)) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_sequence_step_time", Set.of("malformed_processing_time"));
            }
            Integer stepTime = rawStepTime;
            if (stepTime != null) {
                totalKnownTicks += (long) stepTime * loops;
            }

            List<RecipeIngredientSpec> stageInputs = new ArrayList<>();
            List<String> stageNotes = new ArrayList<>();
            stageNotes.add("slot0_transitional_skipped");
            if (loops > 1) {
                stageNotes.add("repeated_per_loop");
            }
            if (stepKeepHeld) {
                stageNotes.add("keep_held_item_catalyst");
            }

            if (stepObj.has("ingredients")) {
                if (!stepObj.get("ingredients").isJsonArray()) {
                    return InterpretedRecipeSchema.rejected(
                            ID, "malformed_sequence_step_ingredients", Set.of("malformed_sequenced_step"));
                }
                JsonArray stepIngs = stepObj.getAsJsonArray("ingredients");
                int limit = Math.min(stepIngs.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
                // Index 0 in Create SequencedRecipe is always replaced at runtime with transitional_item.
                for (int k = 1; k < limit; k++) {
                    RecipeIngredientSpec stageSpec = parseCreateIngredientElement(
                            stepIngs.get(k), k - 1, registriesOrNull, displayNameById, unsupportedMechanics);
                    if (isDeployingStep && k == 1 && stepKeepHeld && !stageSpec.customOrUnsupported()) {
                        stageSpec = stageSpec.withRole(RecipeIngredientSpec.ROLE_CATALYST);
                    }
                    if (stageSpec.customOrUnsupported()) {
                        return InterpretedRecipeSchema.rejected(
                                ID,
                                "unsupported_sequenced_step_ingredient:" + stageSpec.unsupportedReason(),
                                Set.of(
                                        stageSpec.unsupportedReason().isEmpty()
                                                ? "unsupported_sequenced_step_ingredient"
                                                : stageSpec.unsupportedReason()));
                    }
                    stageInputs.add(stageSpec);
                    aggregateInputs.add(
                            ModRecipeInterpreters.multiplyConsumableForLoops(stageSpec, loops, nextSlot++));
                }
            }

            stages.add(new RecipeStageSpec(
                    idx, stepType, transitionalId, stageInputs, stepHeat, stepTime, stageNotes));
        }

        List<RecipeOutputSpec> normalizedOutputs =
                parseAndNormalizeSequencedResults(root.getAsJsonArray("results"), displayNameById);
        if (normalizedOutputs == null || normalizedOutputs.isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_sequenced_assembly_results", Set.of("malformed_sequenced_results"));
        }

        populateSequencedAssemblyEvidence(
                loops,
                transitionalId,
                normalizedOutputs.size() > 1,
                overallHeat,
                stepTypes,
                stagesExceededCap ? seqArr.size() : -1,
                snapshot,
                knownReqs,
                unknownReqs);

        Integer totalProcessingTicks =
                totalKnownTicks > 0L ? (int) Math.min(Integer.MAX_VALUE, totalKnownTicks) : null;
        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                TYPE_SEQUENCED_ASSEMBLY,
                totalProcessingTicks,
                overallHeat,
                Boolean.FALSE,
                stages.size(),
                loops,
                stages,
                knownReqs,
                unknownReqs);

        return new InterpretedRecipeSchema(
                true, ID, aggregateInputs, normalizedOutputs, unsupportedMechanics, metadata, false, "");
    }

    private List<RecipeOutputSpec> parseAndNormalizeSequencedResults(
            JsonArray resArr, Map<String, String> displayNameById) {
        record RawWeightedResult(RecipeOutputSpec item, double rawWeight) {}
        List<RawWeightedResult> rawEntries = new ArrayList<>();
        double totalWeight = 0.0d;

        int limit = Math.min(resArr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        for (int i = 0; i < limit; i++) {
            JsonElement el = resArr.get(i);
            if (el == null || !el.isJsonObject()) {
                return null;
            }
            JsonObject resObj = el.getAsJsonObject();
            double weight = ModRecipeInterpreters.parseOptionalDoubleStrict(resObj, "chance", 1.0d);
            if (!Double.isFinite(weight) || weight <= 0.0d) {
                return null;
            }
            RecipeOutputSpec parsed = BoundedRecipeCodecExtractor.parseItemOutputJson(
                    resObj, displayNameById, 1.0d, RecipeOutputSpec.PROB_UNKNOWN);
            if (parsed == null || !parsed.isItemOutput() || parsed.dynamicOrEmpty()) {
                return null;
            }
            totalWeight += weight;
            rawEntries.add(new RawWeightedResult(parsed, weight));
        }

        if (rawEntries.isEmpty() || !Double.isFinite(totalWeight) || totalWeight <= 0.0d) {
            return null;
        }

        List<RecipeOutputSpec> normalized = new ArrayList<>(rawEntries.size());
        if (rawEntries.size() == 1) {
            RecipeOutputSpec sole = rawEntries.get(0).item();
            normalized.add(new RecipeOutputSpec(
                    sole.itemId(),
                    sole.displayName(),
                    sole.count(),
                    sole.components(),
                    false,
                    RecipeOutputSpec.RESOURCE_ITEM,
                    sole.amount(),
                    RecipeIngredientSpec.UNIT_ITEM,
                    1.0d,
                    RecipeOutputSpec.PROB_GUARANTEED));
            return normalized;
        }

        for (RawWeightedResult entry : rawEntries) {
            RecipeOutputSpec item = entry.item();
            double normalizedChance = Math.min(0.999999d, Math.max(0.0d, entry.rawWeight() / totalWeight));
            normalized.add(new RecipeOutputSpec(
                    item.itemId(),
                    item.displayName(),
                    item.count(),
                    item.components(),
                    false,
                    RecipeOutputSpec.RESOURCE_ITEM,
                    item.amount(),
                    RecipeIngredientSpec.UNIT_ITEM,
                    normalizedChance,
                    RecipeOutputSpec.PROB_WEIGHTED_RESULT));
        }
        return normalized;
    }

    private InterpretedRecipeSchema interpretMechanicalCrafting(
            JsonObject root,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            MachineRuleConfigSnapshot snapshot) {
        if (!root.has("pattern") || !root.has("key") || !root.has("result")) {
            if (recipeOrNull instanceof ShapedRecipe shaped) {
                return interpretMechanicalCraftingFromRuntime(shaped, registriesOrNull, displayNameById, snapshot);
            }
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_mechanical_crafting_fields", Set.of("malformed_mechanical_crafting"));
        }
        if (!root.get("pattern").isJsonArray() || !root.get("key").isJsonObject()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_mechanical_crafting_pattern_or_key", Set.of("malformed_mechanical_crafting"));
        }
        boolean acceptMirrored = true;
        if (root.has("accept_mirrored")) {
            Boolean parsedMirror = ModRecipeInterpreters.parseRequiredBoolean(root, "accept_mirrored");
            if (parsedMirror == null) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_accept_mirrored", Set.of("malformed_mechanical_crafting"));
            }
            acceptMirrored = parsedMirror;
        }

        JsonArray patternArr = root.getAsJsonArray("pattern");
        if (patternArr.isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "empty_mechanical_crafting_pattern", Set.of("malformed_mechanical_crafting"));
        }
        JsonObject keyObj = root.getAsJsonObject("key");

        Map<String, Integer> symbolCounts = new LinkedHashMap<>();
        int width = 0;
        int height = Math.min(patternArr.size(), 16);
        for (int r = 0; r < height; r++) {
            JsonElement rowEl = patternArr.get(r);
            if (rowEl == null || !rowEl.isJsonPrimitive() || !rowEl.getAsJsonPrimitive().isString()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_mechanical_crafting_row", Set.of("malformed_mechanical_crafting"));
            }
            String row = rowEl.getAsString();
            width = Math.max(width, row.length());
            for (int c = 0; c < row.length(); c++) {
                char ch = row.charAt(c);
                if (ch != ' ') {
                    String sym = String.valueOf(ch);
                    if (!keyObj.has(sym)) {
                        return InterpretedRecipeSchema.rejected(
                                ID,
                                "missing_mechanical_crafting_key:" + sym,
                                Set.of("malformed_mechanical_crafting"));
                    }
                    symbolCounts.merge(sym, 1, Integer::sum);
                }
            }
        }
        if (symbolCounts.isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "empty_mechanical_crafting_ingredients", Set.of("malformed_mechanical_crafting"));
        }

        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        int slot = 0;
        for (Map.Entry<String, Integer> entry : symbolCounts.entrySet()) {
            RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                    keyObj.get(entry.getKey()), slot, registriesOrNull, displayNameById);
            if (parsed == null || parsed.customOrUnsupported()) {
                return InterpretedRecipeSchema.rejected(
                        ID,
                        "unsupported_mechanical_crafting_ingredient:"
                                + (parsed == null ? "null" : parsed.unsupportedReason()),
                        Set.of(parsed == null ? "unsupported_ingredient" : parsed.unsupportedReason()));
            }
            inputs.add(ModRecipeInterpreters.multiplyConsumableForLoops(parsed, entry.getValue(), slot++));
        }

        RecipeOutputSpec resultOut = BoundedRecipeCodecExtractor.parseItemOutputJson(
                root.get("result"), displayNameById, 1.0d, RecipeOutputSpec.PROB_GUARANTEED);
        if (resultOut == null || !resultOut.isItemOutput() || resultOut.dynamicOrEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_mechanical_crafting_result", Set.of("malformed_mechanical_crafting"));
        }
        resultOut = ModRecipeInterpreters.supplementRuntimeOutputComponents(resultOut, recipeOrNull, registriesOrNull);

        List<String> knownReqs = new ArrayList<>();
        List<String> unknownReqs = new ArrayList<>();
        populateMechanicalCraftingEvidence(
                width + "x" + height, Boolean.valueOf(acceptMirrored), snapshot, knownReqs, unknownReqs);

        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                TYPE_MECHANICAL_CRAFTING,
                null,
                RecipeProcessMetadata.HEAT_NONE,
                Boolean.FALSE,
                1,
                1,
                List.of(),
                knownReqs,
                unknownReqs);

        return new InterpretedRecipeSchema(
                true, ID, inputs, List.of(resultOut), Set.of(), metadata, false, "");
    }

    private InterpretedRecipeSchema interpretMechanicalCraftingFromRuntime(
            ShapedRecipe shaped,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            MachineRuleConfigSnapshot snapshot) {
        List<RecipeOutputSpec> outputs = BoundedRecipeCodecExtractor.extractRuntimeResultOutputs(
                shaped, registriesOrNull, displayNameById, "Mechanical Crafting");
        if (outputs.isEmpty() || outputs.stream().noneMatch(RecipeOutputSpec::isGuaranteed)) {
            return InterpretedRecipeSchema.rejected(
                    ID, "empty_runtime_mechanical_crafting_result", Set.of("empty_runtime_result"));
        }
        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        int slot = 0;
        for (Ingredient ing : shaped.getIngredients()) {
            if (ing == null) {
                continue;
            }
            boolean isEmptyIng;
            try {
                isEmptyIng = ing.isEmpty();
            } catch (Throwable ignored) {
                isEmptyIng = false;
            }
            if (isEmptyIng) {
                continue;
            }
            RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.extractRuntimeIngredientSpec(
                    ing, slot++, displayNameById, BoundedRecipeCodecExtractor.MAX_EXACT_ALTERNATIVES);
            if (parsed.customOrUnsupported()) {
                return InterpretedRecipeSchema.rejected(
                        ID,
                        "unsupported_runtime_mechanical_crafting_ingredient",
                        Set.of(parsed.unsupportedReason()));
            }
            inputs.add(parsed);
        }
        if (inputs.isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "empty_runtime_mechanical_crafting_inputs", Set.of("empty_runtime_inputs"));
        }
        String grid = shaped.getWidth() + "x" + shaped.getHeight();
        List<String> knownReqs = new ArrayList<>();
        List<String> unknownReqs = new ArrayList<>();
        populateMechanicalCraftingEvidence(grid, null, snapshot, knownReqs, unknownReqs);
        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_STANDARD,
                TYPE_MECHANICAL_CRAFTING,
                null,
                RecipeProcessMetadata.HEAT_NONE,
                Boolean.FALSE,
                1,
                1,
                List.of(),
                knownReqs,
                unknownReqs);
        return new InterpretedRecipeSchema(
                true, ID, inputs, outputs, Set.of(), metadata, false, "");
    }

    private RecipeIngredientSpec parseCreateIngredientElement(
            JsonElement element,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            Set<String> unsupportedMechanics) {
        if (isCreateFluidIngredientJson(element, 0)) {
            return ModRecipeInterpreters.parseFluidIngredientJson(
                    element, slotIndex, false, registriesOrNull, displayNameById, unsupportedMechanics, 0);
        }
        RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                element, slotIndex, registriesOrNull, displayNameById);
        return parsed == null
                ? RecipeIngredientSpec.unsupported(slotIndex, "null_create_ingredient", "null")
                : parsed;
    }

    private static boolean isCreateFluidIngredientJson(JsonElement el, int depth) {
        if (el == null || el.isJsonNull() || depth > BoundedRecipeCodecExtractor.MAX_JSON_DEPTH) {
            return false;
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            return !arr.isEmpty() && isCreateFluidIngredientJson(arr.get(0), depth + 1);
        }
        if (!el.isJsonObject()) {
            return false;
        }
        JsonObject obj = el.getAsJsonObject();
        if (obj.has("fluid") || obj.has("fluid_tag") || obj.has("fluids")) {
            return true;
        }
        String type = ModRecipeInterpreters.normalizeId(
                BoundedRecipeCodecExtractor.safeJsonString(obj, "type", ""));
        if ("fluid_stack".equals(type)
                || "fluid_tag".equals(type)
                || "neoforge:single".equals(type)
                || "neoforge:tag".equals(type)
                || "neoforge:empty".equals(type)) {
            return true;
        }
        if (obj.has("ingredient") && isCreateFluidIngredientJson(obj.get("ingredient"), depth + 1)) {
            return true;
        }
        if (obj.has("base") && isCreateFluidIngredientJson(obj.get("base"), depth + 1)) {
            return true;
        }
        if (obj.has("children") && isCreateFluidIngredientJson(obj.get("children"), depth + 1)) {
            return true;
        }
        // Only fluid SizedFluidIngredient carries "amount" without "item"/"items"/"count".
        return obj.has("amount") && !obj.has("item") && !obj.has("items") && !obj.has("count");
    }

    private static RecipeOutputSpec parseCreateResultElement(
            JsonElement el,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            Set<String> unsupportedMechanics) {
        if (el == null || !el.isJsonObject()) {
            return null;
        }
        JsonObject obj = el.getAsJsonObject();
        // Create Either<FluidStack, ProcessingOutput>: FluidStack always carries "amount", never "count"/"chance".
        if (obj.has("amount") && !obj.has("count") && !obj.has("chance")) {
            return ModRecipeInterpreters.parseFluidStackOutputJson(obj, displayNameById);
        }
        double chance = ModRecipeInterpreters.parseOptionalDoubleStrict(obj, "chance", 1.0d);
        if (!Double.isFinite(chance) || chance <= 0.0d || chance > 1.0d) {
            return null;
        }
        String probKind = chance >= 0.9999d ? RecipeOutputSpec.PROB_GUARANTEED : RecipeOutputSpec.PROB_CHANCE;
        RecipeOutputSpec parsed =
                BoundedRecipeCodecExtractor.parseItemOutputJson(obj, displayNameById, chance, probKind);
        if (parsed == null || !parsed.isItemOutput() || parsed.dynamicOrEmpty()) {
            return null;
        }
        return ModRecipeInterpreters.supplementRuntimeOutputComponents(parsed, recipeOrNull, registriesOrNull);
    }

    private static String parseHeatCondition(JsonObject obj) {
        if (obj == null || !obj.has("heat_requirement")) {
            return RecipeProcessMetadata.HEAT_NONE;
        }
        JsonElement el = obj.get("heat_requirement");
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return null;
        }
        String raw = ModRecipeInterpreters.normalizeId(el.getAsString());
        return switch (raw) {
            case "", "none" -> RecipeProcessMetadata.HEAT_NONE;
            case "heated" -> RecipeProcessMetadata.HEAT_HEATED;
            case "superheated" -> RecipeProcessMetadata.HEAT_SUPERHEATED;
            default -> null;
        };
    }

    private static String strongerHeat(String a, String b) {
        if (RecipeProcessMetadata.HEAT_SUPERHEATED.equals(a)
                || RecipeProcessMetadata.HEAT_SUPERHEATED.equals(b)) {
            return RecipeProcessMetadata.HEAT_SUPERHEATED;
        }
        if (RecipeProcessMetadata.HEAT_HEATED.equals(a) || RecipeProcessMetadata.HEAT_HEATED.equals(b)) {
            return RecipeProcessMetadata.HEAT_HEATED;
        }
        return RecipeProcessMetadata.HEAT_NONE;
    }

    private static void populateCreateProcessingEvidence(
            String machineType,
            String heat,
            Integer processingTimeTicks,
            MachineRuleConfigSnapshot snapshot,
            List<String> knownReqs,
            List<String> unknownReqs) {
        CreateMachineProfile profile = MACHINE_PROFILES.getOrDefault(machineType, FALLBACK_NON_KINETIC_PROFILE);
        boolean runtimeLoaded = snapshot.createRuntimeLoaded();
        double medRpm = runtimeLoaded
                ? snapshot.createMediumSpeedRpm()
                : MachineRuleConfigSnapshot.DEFAULT_CREATE_MEDIUM_SPEED_RPM;
        double impact = profile.defaultStressImpact();
        if (runtimeLoaded && !profile.blockId().isEmpty()) {
            impact = snapshot.createStressImpactOrDefault(profile.blockId(), profile.defaultStressImpact());
        }
        boolean medOverridden = runtimeLoaded
                && profile.requiresMediumSpeed()
                && Math.abs(medRpm - MachineRuleConfigSnapshot.DEFAULT_CREATE_MEDIUM_SPEED_RPM) > 1e-6d;
        boolean stressOverridden = runtimeLoaded
                && profile.kinetic()
                && !profile.blockId().isEmpty()
                && snapshot.hasCreateStressOverride(profile.blockId(), profile.defaultStressImpact());
        String cfgPrefix = ModMachineConfigProbe.configTagPrefix(runtimeLoaded, medOverridden || stressOverridden);

        if (profile.kinetic()) {
            if (profile.requiresMediumSpeed()) {
                double minSu = medRpm * impact;
                addWireToken(
                        knownReqs,
                        cfgPrefix
                                + "min_rpm>="
                                + ModMachineConfigProbe.formatCompactDouble(medRpm)
                                + ",stress="
                                + ModMachineConfigProbe.formatCompactDouble(impact)
                                + profile.stressScopeLabel()
                                + "(min_"
                                + ModMachineConfigProbe.formatCompactDouble(minSu)
                                + "su)");
            } else {
                addWireToken(
                        knownReqs,
                        cfgPrefix
                                + "min_rpm>0,stress="
                                + ModMachineConfigProbe.formatCompactDouble(impact)
                                + profile.stressScopeLabel());
            }
        } else {
            addWireToken(knownReqs, cfgPrefix + "non_kinetic_no_su_cost");
        }

        if (RecipeProcessMetadata.HEAT_HEATED.equals(heat)) {
            addWireToken(knownReqs, "rule:heated=kindled_burner_1_below_basin");
        } else if (RecipeProcessMetadata.HEAT_SUPERHEATED.equals(heat)) {
            addWireToken(knownReqs, "rule:superheated=seething(blaze_cake)_1_below");
        }
        addWireToken(knownReqs, profile.placementKnownRule());
        if ("create:mixing".equals(machineType)) {
            addWireToken(
                    knownReqs,
                    processingTimeTicks == null
                            ? "recipe:duration_varies_with_rpm"
                            : "recipe:duration_scales_with_rpm");
        } else if (!profile.speedScaleKnownRule().isEmpty() && processingTimeTicks != null) {
            addWireToken(knownReqs, profile.speedScaleKnownRule());
        }

        if (profile.kinetic()) {
            addWireToken(unknownReqs, "kinetic_rpm_su_not_verified");
        }
        if (!profile.legacyUnknownToken().isEmpty()) {
            addWireToken(unknownReqs, profile.legacyUnknownToken());
        }
        if (RecipeProcessMetadata.HEAT_HEATED.equals(heat)) {
            addWireToken(unknownReqs, "blaze_burner_fuel_and_placement_unverified");
        } else if (RecipeProcessMetadata.HEAT_SUPERHEATED.equals(heat)) {
            addWireToken(unknownReqs, "blaze_burner_superheated_blaze_cake_unverified");
        }

        if (profile.kinetic()) {
            if (profile.requiresMediumSpeed()) {
                double minSu = medRpm * impact;
                addWireToken(
                        unknownReqs,
                        "next_check:verify_speed>="
                                + ModMachineConfigProbe.formatCompactDouble(medRpm)
                                + "rpm_and_su>="
                                + ModMachineConfigProbe.formatCompactDouble(minSu));
            } else if ("create:crushing".equals(machineType)) {
                addWireToken(
                        unknownReqs,
                        "next_check:verify_wheel_rpm>0_and_su>="
                                + ModMachineConfigProbe.formatCompactDouble(impact)
                                + "x_rpm_each");
            } else {
                addWireToken(
                        unknownReqs,
                        "next_check:verify_"
                                + shortMachineLabel(machineType)
                                + "_rpm>0_and_su>="
                                + ModMachineConfigProbe.formatCompactDouble(impact)
                                + "x_rpm");
            }
        }

        if (profile.basinOperating()) {
            if (RecipeProcessMetadata.HEAT_HEATED.equals(heat)) {
                addWireToken(unknownReqs, shortBasinCheckPrefix(machineType) + ",kindled_1_below");
            } else if (RecipeProcessMetadata.HEAT_SUPERHEATED.equals(heat)) {
                addWireToken(unknownReqs, shortBasinCheckPrefix(machineType) + ",seething_1_below");
            } else {
                addWireToken(unknownReqs, profile.placementNextCheck());
            }
            addWireToken(unknownReqs, "next_check:basin_slot_tank_space_no_fluid_conflict");
        } else {
            addWireToken(unknownReqs, profile.placementNextCheck());
            if ("create:crushing".equals(machineType) || "create:pressing".equals(machineType)) {
                addWireToken(unknownReqs, "next_check:output_space_and_belt_extraction");
            } else if ("create:filling".equals(machineType) || "create:emptying".equals(machineType)) {
                addWireToken(unknownReqs, "next_check:target_item_and_output_slot_available");
            } else if (FAN_TYPES.contains(machineType)) {
                addWireToken(unknownReqs, "next_check:item_in_airflow_range_unblocked");
            }
        }
        addWireToken(unknownReqs, "player_machine_ownership_unknown");
    }

    private static void populateSequencedAssemblyEvidence(
            int loops,
            String transitionalId,
            boolean multiWeightedOutputs,
            String overallHeat,
            Set<String> stepTypes,
            int rawStageCountIfExceeded,
            MachineRuleConfigSnapshot snapshot,
            List<String> knownReqs,
            List<String> unknownReqs) {
        addWireToken(knownReqs, "sequenced_loops:" + loops);
        addWireToken(knownReqs, "transitional_item:" + transitionalId);
        if (multiWeightedOutputs) {
            addWireToken(knownReqs, "weighted_probabilistic_outputs");
        }
        if (!RecipeProcessMetadata.HEAT_NONE.equals(overallHeat)) {
            addWireToken(knownReqs, "heat:" + overallHeat);
        }

        boolean runtimeLoaded = snapshot.createRuntimeLoaded();
        boolean stepOverridden = false;
        boolean stepNeedsMedium = false;
        if (runtimeLoaded) {
            for (String stepType : stepTypes) {
                CreateMachineProfile stepProfile = MACHINE_PROFILES.get(stepType);
                if (stepProfile != null) {
                    if (stepProfile.requiresMediumSpeed()) {
                        stepNeedsMedium = true;
                    }
                    if (stepProfile.kinetic()
                            && !stepProfile.blockId().isEmpty()
                            && snapshot.hasCreateStressOverride(
                                    stepProfile.blockId(), stepProfile.defaultStressImpact())) {
                        stepOverridden = true;
                    }
                }
            }
            if (stepNeedsMedium
                    && Math.abs(
                                    snapshot.createMediumSpeedRpm()
                                            - MachineRuleConfigSnapshot.DEFAULT_CREATE_MEDIUM_SPEED_RPM)
                            > 1e-6d) {
                stepOverridden = true;
            }
        }
        String cfgPrefix = ModMachineConfigProbe.configTagPrefix(runtimeLoaded, stepOverridden);
        addWireToken(knownReqs, cfgPrefix + "step_machines_require_rpm>0_and_su");
        addWireToken(knownReqs, "rule:slot0_is_transitional_item_per_step");

        addWireToken(unknownReqs, "kinetic_rpm_su_not_verified");
        addWireToken(unknownReqs, "sequenced_assembly_line_layout_unverified");
        if (RecipeProcessMetadata.HEAT_HEATED.equals(overallHeat)) {
            addWireToken(unknownReqs, "blaze_burner_fuel_and_placement_unverified");
        } else if (RecipeProcessMetadata.HEAT_SUPERHEATED.equals(overallHeat)) {
            addWireToken(unknownReqs, "blaze_burner_superheated_blaze_cake_unverified");
        }
        if (rawStageCountIfExceeded > 0) {
            addWireToken(unknownReqs, "sequence_stages_exceeded_cap:" + rawStageCountIfExceeded);
        }
        addWireToken(unknownReqs, "next_check:verify_step_rpm_su,belt_order_and_loops");
        addWireToken(unknownReqs, "player_machine_ownership_unknown");
    }

    private static void populateMechanicalCraftingEvidence(
            String grid,
            Boolean acceptMirroredOrNull,
            MachineRuleConfigSnapshot snapshot,
            List<String> knownReqs,
            List<String> unknownReqs) {
        if (acceptMirroredOrNull != null) {
            addWireToken(knownReqs, "accept_mirrored:" + acceptMirroredOrNull);
        }
        addWireToken(knownReqs, "crafter_grid:" + grid);
        boolean runtimeLoaded = snapshot.createRuntimeLoaded();
        double impact = runtimeLoaded
                ? snapshot.createStressImpactOrDefault("create:mechanical_crafter", 2.0d)
                : 2.0d;
        boolean stressOverridden =
                runtimeLoaded && snapshot.hasCreateStressOverride("create:mechanical_crafter", 2.0d);
        String cfgPrefix = ModMachineConfigProbe.configTagPrefix(runtimeLoaded, stressOverridden);
        addWireToken(
                knownReqs,
                cfgPrefix
                        + "min_rpm>0,stress="
                        + ModMachineConfigProbe.formatCompactDouble(impact)
                        + "su/rpm_per_crafter");
        addWireToken(knownReqs, "rule:connected_crafters_converge_to_output");

        addWireToken(unknownReqs, "kinetic_rpm_su_not_verified");
        addWireToken(unknownReqs, "mechanical_crafter_setup:" + grid);
        addWireToken(
                unknownReqs,
                "next_check:verify_crafter_rpm>0_and_su>="
                        + ModMachineConfigProbe.formatCompactDouble(impact)
                        + "x_rpm_per");
        addWireToken(unknownReqs, "next_check:connected_crafter_arrows_and_slot_covers");
        addWireToken(unknownReqs, "player_machine_ownership_unknown");
    }

    private static String shortMachineLabel(String machineType) {
        return switch (machineType) {
            case "create:compacting", "create:basin", "create:pressing" -> "press";
            case "create:milling" -> "millstone";
            case "create:cutting" -> "saw";
            case "create:splashing", "create:haunting" -> "fan";
            case TYPE_DEPLOYING -> "deployer";
            default -> "machine";
        };
    }

    private static String shortBasinCheckPrefix(String machineType) {
        return "create:mixing".equals(machineType)
                ? "next_check:mixer_2_above_basin(1gap)"
                : "next_check:press_2_above_basin(1gap)";
    }

    private static void addWireToken(List<String> target, String token) {
        if (target == null || target.size() >= MAX_WIRE_REQUIREMENTS || token == null || token.isBlank()) {
            return;
        }
        String bounded = ModMachineConfigProbe.boundWireToken(token);
        if (!bounded.isEmpty() && !target.contains(bounded)) {
            target.add(bounded);
        }
    }
}
