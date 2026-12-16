package com.aria.companion.game.recipe;

import com.google.gson.JsonObject;
import java.util.Locale;

/**
 * Immutable bounded output of encoding a runtime {@link net.minecraft.world.item.crafting.Recipe}
 * through {@code Recipe.CODEC} with registry context.
 */
public record EncodedRecipeEnvelope(
        String recipeId,
        String modNamespace,
        String recipeType,
        String serializerId,
        boolean isSpecial,
        boolean isCustomRecipe,
        boolean isVanillaType,
        boolean codecEncoded,
        JsonObject encodedJson,
        boolean payloadTruncated,
        String codecError) {

    public EncodedRecipeEnvelope {
        recipeId = recipeId == null ? "" : recipeId.trim().toLowerCase(Locale.ROOT);
        modNamespace = modNamespace == null ? "" : modNamespace.trim().toLowerCase(Locale.ROOT);
        recipeType = recipeType == null ? "unknown" : recipeType.trim().toLowerCase(Locale.ROOT);
        serializerId = serializerId == null ? "unknown" : serializerId.trim().toLowerCase(Locale.ROOT);
        codecError = codecError == null ? "" : codecError.trim();
    }
}
