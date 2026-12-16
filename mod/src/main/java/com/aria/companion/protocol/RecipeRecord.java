package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Immutable representation of a loaded game recipe reflecting active datapack/modpack overrides and removals.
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
        String source) {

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
    }
}
