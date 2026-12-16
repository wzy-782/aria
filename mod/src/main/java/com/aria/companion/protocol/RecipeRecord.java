package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Immutable representation of a loaded game recipe reflecting active datapack/modpack overrides and removals,
 * optional serializer provenance, and structured processing conditions.
 */
public record RecipeRecord(
        String recipeId,
        String recipeType,
        String modNamespace,
        String categoryLabel,
        RecipeSupportLevel supportLevel,
        List<RecipeIngredientSpec> inputs,
        List<RecipeOutputSpec> outputs,
        boolean datapackModifiedOrAdded,
        boolean overridesVanilla,
        List<String> unsupportedMechanics,
        String source,
        String serializerId,
        RecipeProcessMetadata processMetadata) {

    /**
     * Backward-compatible J3 11-argument constructor defaulting serializerId to empty and
     * processMetadata to {@link RecipeProcessMetadata#NONE}.
     */
    public RecipeRecord(
            String recipeId,
            String recipeType,
            String modNamespace,
            String categoryLabel,
            RecipeSupportLevel supportLevel,
            List<RecipeIngredientSpec> inputs,
            List<RecipeOutputSpec> outputs,
            boolean datapackModifiedOrAdded,
            boolean overridesVanilla,
            List<String> unsupportedMechanics,
            String source) {
        this(
                recipeId,
                recipeType,
                modNamespace,
                categoryLabel,
                supportLevel,
                inputs,
                outputs,
                datapackModifiedOrAdded,
                overridesVanilla,
                unsupportedMechanics,
                source,
                "",
                RecipeProcessMetadata.NONE);
    }

    public RecipeRecord {
        recipeId = recipeId == null ? "" : recipeId.trim().toLowerCase(Locale.ROOT);
        recipeType = recipeType == null ? "" : recipeType.trim().toLowerCase(Locale.ROOT);
        String parsedNs = "";
        int colon = recipeId.indexOf(':');
        if (colon > 0) {
            parsedNs = recipeId.substring(0, colon);
        }
        modNamespace = (modNamespace == null || modNamespace.isBlank())
                ? parsedNs
                : modNamespace.trim().toLowerCase(Locale.ROOT);
        categoryLabel = categoryLabel == null ? "" : categoryLabel.trim();
        supportLevel = supportLevel == null ? RecipeSupportLevel.UNSUPPORTED : supportLevel;
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        unsupportedMechanics = unsupportedMechanics == null ? List.of() : List.copyOf(unsupportedMechanics);
        source = (source == null || source.isBlank()) ? "minecraft_recipe_manager" : source.trim();
        serializerId = serializerId == null ? "" : serializerId.trim().toLowerCase(Locale.ROOT);
        processMetadata = processMetadata == null ? RecipeProcessMetadata.NONE : processMetadata;
    }

    public RecipeRecord withNormalizedSupport(
            RecipeSupportLevel effectiveSupport, List<String> effectiveMechanics) {
        return new RecipeRecord(
                recipeId,
                recipeType,
                modNamespace,
                categoryLabel,
                effectiveSupport,
                inputs,
                outputs,
                datapackModifiedOrAdded,
                overridesVanilla,
                effectiveMechanics,
                source,
                serializerId,
                processMetadata);
    }
}
