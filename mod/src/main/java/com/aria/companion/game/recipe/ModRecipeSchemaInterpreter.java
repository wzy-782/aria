package com.aria.companion.game.recipe;

import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.crafting.Recipe;

/**
 * SPI for mod-specific or codec-backed recipe schema interpretation without introducing mandatory
 * compile-time or runtime dependencies on third-party mods.
 *
 * <p>Implementations MUST be stateless, deterministic, and strictly bounded in recursion/collections.
 */
public interface ModRecipeSchemaInterpreter {
    String id();

    boolean supports(EncodedRecipeEnvelope envelope, Recipe<?> recipeOrNull);

    InterpretedRecipeSchema interpret(
            EncodedRecipeEnvelope envelope,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById);
}
