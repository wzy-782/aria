package com.aria.companion.game.recipe;

import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import java.util.List;
import java.util.Set;

/**
 * Result of interpreting a recipe schema (via {@code Recipe.CODEC} JSON and/or verified optional runtime
 * extraction) into structured Aria protocol records.
 */
public record InterpretedRecipeSchema(
        boolean handled,
        String interpreterId,
        List<RecipeIngredientSpec> inputs,
        List<RecipeOutputSpec> outputs,
        Set<String> unsupportedMechanics,
        RecipeProcessMetadata processMetadata,
        boolean dynamicOrIncomplete,
        String rejectionReason) {

    public InterpretedRecipeSchema {
        interpreterId = interpreterId == null ? "" : interpreterId.trim();
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        unsupportedMechanics = unsupportedMechanics == null ? Set.of() : Set.copyOf(unsupportedMechanics);
        processMetadata = processMetadata == null ? RecipeProcessMetadata.NONE : processMetadata;
        rejectionReason = rejectionReason == null ? "" : rejectionReason.trim();
    }

    public static InterpretedRecipeSchema unhandled() {
        return new InterpretedRecipeSchema(
                false, "", List.of(), List.of(), Set.of(), RecipeProcessMetadata.NONE, false, "");
    }

    public static InterpretedRecipeSchema rejected(String interpreterId, String reason, Set<String> mechanics) {
        return new InterpretedRecipeSchema(
                true,
                interpreterId,
                List.of(),
                List.of(),
                mechanics == null ? Set.of() : mechanics,
                RecipeProcessMetadata.NONE,
                true,
                reason);
    }
}
