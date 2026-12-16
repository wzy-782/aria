package com.aria.probe;

import com.aria.probe.CodecRecipeSchemaExtractor.ExtractedSchema;
import com.aria.probe.OptionalModAdapter.AdapterExtraction;
import com.aria.probe.ProbeModels.ProbeCaptureReport;
import com.aria.probe.ProbeModels.ProbeInputSpec;
import com.aria.probe.ProbeModels.ProbeOutputSpec;
import com.aria.probe.ProbeModels.ProbeRecipeResult;
import com.aria.probe.ProbeModels.ProbeSupportLevel;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;

/**
 * Common-safe Path A recipe capture probe.
 *
 * <p>Strictly zero {@code net.minecraft.client.*} imports. Fixes baseline {@code isSpecial()}
 * over-blocking by separating genuine dynamic {@link CustomRecipe}/{@link SmithingTrimRecipe}
 * classes from modded recipes that set {@code isSpecial() == true} only to hide from the Vanilla
 * Recipe Book, extracts structured schema via {@link Recipe#CODEC} first, and falls back gracefully
 * to soft {@link OptionalModAdapter} and {@link Recipe#getResultItem}/{@link Recipe#getIngredients}
 * with explicit {@code missingFields}.
 */
public final class PathARecipeProbe {
    private PathARecipeProbe() {}

    public record ProbeOptions(
            boolean allowCodecExtraction,
            boolean allowOptionalAdapters,
            ClassLoader optionalModClassLoader) {

        public static final ProbeOptions FULL_PATH_A = new ProbeOptions(true, true, null);
    }

    public record PackProvenance(boolean datapackModifiedOrAdded, boolean overridesVanilla, String source) {
        static final PackProvenance RUNTIME_FALLBACK =
                new PackProvenance(false, false, "minecraft_recipe_manager");
    }

    public static ProbeCaptureReport captureFrom(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager,
            long generation,
            ProbeOptions options) {
        ProbeOptions opts = options == null ? ProbeOptions.FULL_PATH_A : options;
        Map<ResourceLocation, PackProvenance> provenanceMap = inspectRecipeProvenance(resourceManager);

        List<RecipeHolder<?>> sortedHolders = new ArrayList<>();
        if (recipeManager != null) {
            Collection<RecipeHolder<?>> raw = recipeManager.getRecipes();
            sortedHolders.addAll(raw);
            sortedHolders.sort(Comparator.comparing(h -> h.id().toString()));
        }

        List<ProbeRecipeResult> results = new ArrayList<>(sortedHolders.size());
        int supported = 0;
        int partial = 0;
        int unsupported = 0;

        for (RecipeHolder<?> holder : sortedHolders) {
            if (holder == null || holder.id() == null || holder.value() == null) {
                continue;
            }
            ProbeRecipeResult rec = extractRecipe(holder, registries, provenanceMap, opts);
            results.add(rec);
            switch (rec.supportLevel()) {
                case SUPPORTED -> supported++;
                case PARTIAL -> partial++;
                case UNSUPPORTED -> unsupported++;
            }
        }

        return new ProbeCaptureReport(
                generation,
                "standalone_path_a_common_probe",
                results.size(),
                supported,
                partial,
                unsupported,
                results);
    }

    private static ProbeRecipeResult extractRecipe(
            RecipeHolder<?> holder,
            HolderLookup.Provider registries,
            Map<ResourceLocation, PackProvenance> provenanceMap,
            ProbeOptions opts) {
        ResourceLocation recipeLoc = holder.id();
        String recipeId = recipeLoc.toString().toLowerCase(Locale.ROOT);
        String modNamespace = recipeLoc.getNamespace().toLowerCase(Locale.ROOT);
        Recipe<?> recipe = holder.value();

        ResourceLocation typeKey = resolveRecipeTypeKey(recipe);
        String recipeType = typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
        String typeNamespace = typeKey == null ? "" : typeKey.getNamespace().toLowerCase(Locale.ROOT);
        PackProvenance prov = provenanceMap.getOrDefault(recipeLoc, PackProvenance.RUNTIME_FALLBACK);

        boolean isDynamicCustom = recipe instanceof CustomRecipe;
        boolean isSmithingTrim = recipe instanceof SmithingTrimRecipe;
        boolean isVanillaType = "minecraft".equals(typeNamespace);

        // 1. Gate ONLY true dynamic recipes (CustomRecipe / SmithingTrimRecipe), never recipe.isSpecial()!
        if (isDynamicCustom || isSmithingTrim) {
            List<String> unsupportedMechs = new ArrayList<>();
            unsupportedMechs.add(isSmithingTrim ? "dynamic_armor_trim_output" : "dynamic_special_crafting");
            String label = isSmithingTrim ? "minecraft:armor_trim" : recipeId;
            return new ProbeRecipeResult(
                    recipeId,
                    recipeType,
                    modNamespace,
                    prov.source(),
                    prov.datapackModifiedOrAdded(),
                    prov.overridesVanilla(),
                    ProbeSupportLevel.UNSUPPORTED,
                    "custom_dynamic_gated",
                    List.of(),
                    List.of(ProbeOutputSpec.dynamicOutput(label)),
                    Map.of(),
                    unsupportedMechs,
                    List.of("dynamic_runtime_output"));
        }

        // 2. Primary Path A extraction: live Recipe.CODEC.encodeStart(RegistryOps, recipe) BEFORE getResultItem().isEmpty()
        List<ProbeInputSpec> inputs = List.of();
        List<ProbeOutputSpec> outputs = List.of();
        Map<String, Object> mechanics = new LinkedHashMap<>();
        List<String> missingFields = new ArrayList<>();
        Set<String> unsupportedMechanics = new LinkedHashSet<>();
        String extractionPath = "standard_recipe_fallback";
        boolean codecSucceeded = false;

        if (opts.allowCodecExtraction()) {
            Optional<JsonObject> encodedOpt = tryEncodeRecipeCodec(recipe, registries);
            if (encodedOpt.isPresent()) {
                ExtractedSchema schema = CodecRecipeSchemaExtractor.extractFromEncodedJson(encodedOpt.get());
                inputs = schema.inputs();
                outputs = schema.outputs();
                mechanics.putAll(schema.mechanics());
                unsupportedMechanics.addAll(schema.unresolvedReasons());
                if (!inputs.isEmpty() || !outputs.isEmpty()) {
                    codecSucceeded = true;
                    extractionPath = "recipe_codec";
                }
            } else if (!isVanillaType) {
                missingFields.add("recipe_codec_unavailable_or_failed");
            }
        } else if (!isVanillaType) {
            missingFields.add("recipe_codec_disabled");
        }

        // 3. Soft OptionalModAdapter fallback when Recipe.CODEC unavailable/incomplete
        if (!codecSucceeded && !isVanillaType) {
            Optional<AdapterExtraction> adapterOpt = OptionalModAdapter.tryExtract(
                    recipe,
                    typeNamespace,
                    registries,
                    opts.allowOptionalAdapters(),
                    opts.optionalModClassLoader());
            if (adapterOpt.isPresent()) {
                AdapterExtraction ext = adapterOpt.get();
                inputs = ext.inputs();
                outputs = ext.outputs();
                mechanics.putAll(ext.mechanics());
                missingFields.addAll(ext.missingFields());
                extractionPath = ext.adapterName();
            } else {
                missingFields.add("optional_mod_adapter_unavailable:" + typeNamespace);
            }
        }

        // 4. Standard Recipe.getResultItem() + Recipe.getIngredients() fallback for any unpopulated outputs/inputs
        if (outputs.isEmpty()) {
            outputs = extractStandardOutput(recipe, registries, recipeId);
            if (outputs.stream().anyMatch(ProbeOutputSpec::dynamicOrEmpty)) {
                unsupportedMechanics.add("dynamic_or_non_item_output");
            }
        }
        if (inputs.isEmpty()) {
            inputs = extractStandardIngredients(recipe);
        }

        // 5. Honest modded machine mechanic tags & machine-level missingFields
        if (!isVanillaType) {
            collectMachineMechanicsAndMissingFields(
                    recipeType, typeNamespace, inputs, outputs, mechanics, unsupportedMechanics, missingFields,
                    codecSucceeded || extractionPath.startsWith("optional_mod_adapter"));
        }

        // 6. Classify support level honestly
        boolean hasConcreteOutput = !outputs.isEmpty() && outputs.stream().noneMatch(ProbeOutputSpec::dynamicOrEmpty);
        boolean hasUsableInput = inputs.stream().anyMatch(i -> !i.customOrUnsupported());
        boolean allCustomUnsupported = !inputs.isEmpty() && inputs.stream().allMatch(ProbeInputSpec::customOrUnsupported);
        boolean isStandardVanillaClass = recipe instanceof CraftingRecipe
                || recipe instanceof AbstractCookingRecipe
                || recipe instanceof StonecutterRecipe
                || recipe instanceof SmithingTransformRecipe
                || recipe instanceof SingleItemRecipe;

        ProbeSupportLevel supportLevel;
        if (!hasConcreteOutput) {
            supportLevel = ProbeSupportLevel.UNSUPPORTED;
        } else if (inputs.isEmpty() || allCustomUnsupported) {
            if (inputs.isEmpty()) {
                unsupportedMechanics.add(
                        isVanillaType ? "no_extractable_ingredients" : "custom_machine_inputs_unextractable");
                missingFields.add("inputs_unextractable");
            }
            supportLevel = ProbeSupportLevel.UNSUPPORTED;
        } else if (!isVanillaType) {
            // Modded machines with extracted inputs + outputs classify PARTIAL (preserving required machine context).
            supportLevel = ProbeSupportLevel.PARTIAL;
        } else if (!isStandardVanillaClass || !unsupportedMechanics.isEmpty() || !hasUsableInput) {
            supportLevel = ProbeSupportLevel.PARTIAL;
        } else {
            supportLevel = ProbeSupportLevel.SUPPORTED;
        }

        return new ProbeRecipeResult(
                recipeId,
                recipeType,
                modNamespace,
                prov.source(),
                prov.datapackModifiedOrAdded(),
                prov.overridesVanilla(),
                supportLevel,
                extractionPath,
                inputs,
                outputs,
                mechanics,
                List.copyOf(unsupportedMechanics),
                List.copyOf(new LinkedHashSet<>(missingFields)));
    }

    private static Optional<JsonObject> tryEncodeRecipeCodec(Recipe<?> recipe, HolderLookup.Provider registries) {
        try {
            DynamicOps<JsonElement> ops = registries != null
                    ? RegistryOps.create(JsonOps.INSTANCE, registries)
                    : JsonOps.INSTANCE;
            Optional<JsonElement> encoded = Recipe.CODEC.encodeStart(ops, recipe).result();
            if (encoded.isPresent() && encoded.get() instanceof JsonObject obj) {
                return Optional.of(obj);
            }
        } catch (Throwable ignored) {
            // Fall back safely when codec or serializer is absent/asymmetric.
        }
        return Optional.empty();
    }

    private static List<ProbeOutputSpec> extractStandardOutput(
            Recipe<?> recipe, HolderLookup.Provider registries, String recipeId) {
        ItemStack result;
        try {
            result = recipe.getResultItem(registries);
        } catch (Throwable ignored) {
            result = ItemStack.EMPTY;
        }
        if (result == null || result.isEmpty()) {
            return List.of(ProbeOutputSpec.dynamicOutput(recipeId));
        }
        ResourceLocation outKey = BuiltInRegistries.ITEM.getKey(result.getItem());
        if (outKey == null || "minecraft:air".equals(outKey.toString())) {
            return List.of(ProbeOutputSpec.dynamicOutput(recipeId));
        }
        return List.of(new ProbeOutputSpec(
                "ITEM",
                outKey.toString().toLowerCase(Locale.ROOT),
                Math.max(1, result.getCount()),
                1.0,
                "item",
                Map.of(),
                false));
    }

    private static List<ProbeInputSpec> extractStandardIngredients(Recipe<?> recipe) {
        List<Ingredient> raw;
        try {
            raw = recipe.getIngredients();
        } catch (Throwable ignored) {
            return List.of();
        }
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<ProbeInputSpec> extracted = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Ingredient ing = raw.get(i);
            if (ing == null || ing.isEmpty()) {
                continue;
            }
            extracted.add(CodecRecipeSchemaExtractor.extractVanillaIngredient(ing, i));
        }
        return CodecRecipeSchemaExtractor.collapseIdenticalInputs(extracted);
    }

    private static void collectMachineMechanicsAndMissingFields(
            String recipeType,
            String typeNamespace,
            List<ProbeInputSpec> inputs,
            List<ProbeOutputSpec> outputs,
            Map<String, Object> mechanics,
            Set<String> unsupportedMechanics,
            List<String> missingFields,
            boolean structuredSchemaExtracted) {
        unsupportedMechanics.add("machine_specific:" + recipeType);
        if (inputs.stream().anyMatch(i -> "FLUID".equals(i.kind()))
                || outputs.stream().anyMatch(o -> "FLUID".equals(o.kind()))) {
            unsupportedMechanics.add("fluid_mechanics");
        }
        if (inputs.stream().anyMatch(i -> "CHEMICAL".equals(i.kind()))) {
            unsupportedMechanics.add("gas_or_chemical_mechanics");
        }
        if (outputs.stream().anyMatch(o -> o.chance() < 0.999) || outputs.size() > 1) {
            unsupportedMechanics.add("chance_based_output");
        }
        if (mechanics.containsKey("heat_requirement")) {
            unsupportedMechanics.add("heat_required");
        }
        if ("create".equals(typeNamespace)) {
            if (!recipeType.endsWith(":item_application") && !recipeType.endsWith(":sandpaper_polishing")) {
                unsupportedMechanics.add("kinetic_energy");
                missingFields.add("machine_kinetic_rpm_minimum");
                missingFields.add("machine_stress_su_impact");
            }
            if (recipeType.endsWith(":mixing") || recipeType.endsWith(":compacting")) {
                missingFields.add("machine_placement_basin_below_processor");
            }
            if (!structuredSchemaExtracted) {
                missingFields.add("heat_requirement");
                missingFields.add("secondary_chance_outputs");
                missingFields.add("fluid_ingredients_or_results");
            }
        } else if ("mekanism".equals(typeNamespace)) {
            unsupportedMechanics.add("energy_required");
            missingFields.add("machine_energy_fe_per_tick");
            missingFields.add("machine_side_config");
            if (!structuredSchemaExtracted) {
                missingFields.add("chemical_input");
                missingFields.add("per_tick_usage");
            }
        }
    }

    static Map<ResourceLocation, PackProvenance> inspectRecipeProvenance(ResourceManager resourceManager) {
        if (resourceManager == null) {
            return Map.of();
        }
        Map<ResourceLocation, PackProvenance> out = new LinkedHashMap<>();
        try {
            FileToIdConverter converter = FileToIdConverter.json("recipe");
            Map<ResourceLocation, List<Resource>> stacks = converter.listMatchingResourceStacks(resourceManager);
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                List<Resource> stack = entry.getValue();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                ResourceLocation recipeId = converter.fileToId(entry.getKey());
                out.put(recipeId, classifyResourceStack(recipeId, stack));
            }
        } catch (Throwable ignored) {
            // Safe empty fallback.
        }
        return out;
    }

    private static PackProvenance classifyResourceStack(ResourceLocation recipeId, List<Resource> stack) {
        Resource winning = stack.get(stack.size() - 1);
        boolean hasVanillaBase = false;
        for (Resource res : stack) {
            if (isVanillaResource(res)) {
                hasVanillaBase = true;
                break;
            }
        }
        boolean winningVanilla = isVanillaResource(winning);
        boolean winningDatapack = isDatapackResource(winning);
        boolean overridden = stack.size() > 1;
        boolean inMinecraftNs = recipeId != null && "minecraft".equals(recipeId.getNamespace());

        boolean datapackModifiedOrAdded = winningDatapack
                || (overridden && !winningVanilla)
                || (inMinecraftNs && !winningVanilla);
        boolean overridesVanilla = (hasVanillaBase && !winningVanilla)
                || (inMinecraftNs && !winningVanilla && overridden);

        String source = describePackSource(winning, datapackModifiedOrAdded);
        return new PackProvenance(datapackModifiedOrAdded, overridesVanilla, source);
    }

    private static boolean isVanillaResource(Resource resource) {
        try {
            PackResources pack = resource.source();
            if (pack != null && pack.location() != null && "vanilla".equals(pack.location().id())) {
                return true;
            }
            Optional<KnownPack> kp = resource.knownPackInfo();
            return kp.isPresent() && kp.get().isVanilla();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isDatapackResource(Resource resource) {
        try {
            PackResources pack = resource.source();
            if (pack != null && pack.location() != null) {
                PackSource src = pack.location().source();
                if (src == PackSource.WORLD || src == PackSource.SERVER) {
                    return true;
                }
                String id = pack.location().id();
                if (id != null && (id.startsWith("file/") || id.startsWith("server/"))) {
                    return true;
                }
            }
            String packId = resource.sourcePackId();
            return packId != null && (packId.startsWith("file/") || packId.startsWith("server/"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String describePackSource(Resource winning, boolean datapackModifiedOrAdded) {
        try {
            if (isVanillaResource(winning)) {
                return "vanilla";
            }
            String packId = winning.sourcePackId();
            if (isDatapackResource(winning)) {
                return "datapack:" + packId;
            }
            if (packId != null && packId.startsWith("mod/")) {
                return (datapackModifiedOrAdded ? "mod_override:" : "mod:") + packId;
            }
            if (packId != null && !packId.isBlank()) {
                return "pack:" + packId;
            }
        } catch (Throwable ignored) {
            // Fall through.
        }
        return "minecraft_recipe_manager";
    }

    private static ResourceLocation resolveRecipeTypeKey(Recipe<?> recipe) {
        if (recipe == null || recipe.getType() == null) {
            return null;
        }
        ResourceLocation registered = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        if (registered != null) {
            return registered;
        }
        return ResourceLocation.tryParse(recipe.getType().toString().trim());
    }
}
