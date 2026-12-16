package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Immutable usage record describing how an item participates in a loaded recipe.
 */
public record ItemUsageEntry(
        String recipeId,
        String recipeType,
        String modNamespace,
        RecipeSupportLevel supportLevel,
        String roleInRecipe,
        List<RecipeOutputSpec> outputs,
        List<String> unsupportedMechanics) {

    public ItemUsageEntry {
        recipeId = recipeId == null ? "" : recipeId.trim().toLowerCase(Locale.ROOT);
        recipeType = recipeType == null ? "" : recipeType.trim().toLowerCase(Locale.ROOT);
        modNamespace = modNamespace == null ? "" : modNamespace.trim().toLowerCase(Locale.ROOT);
        supportLevel = supportLevel == null ? RecipeSupportLevel.UNSUPPORTED : supportLevel;
        roleInRecipe = (roleInRecipe == null || roleInRecipe.isBlank()) ? "INGREDIENT" : roleInRecipe.trim().toUpperCase(Locale.ROOT);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        unsupportedMechanics = unsupportedMechanics == null ? List.of() : List.copyOf(unsupportedMechanics);
    }
}
