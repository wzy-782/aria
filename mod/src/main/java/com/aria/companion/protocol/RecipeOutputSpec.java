package com.aria.companion.protocol;

import java.util.Locale;
import java.util.Map;

/**
 * Immutable output specification for a loaded recipe.
 */
public record RecipeOutputSpec(
        String itemId,
        String displayName,
        int count,
        Map<String, Object> components,
        boolean dynamicOrEmpty) {

    public RecipeOutputSpec {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? "" : displayName.trim();
        count = Math.max(0, Math.min(999, count));
        components = ImmutableValueSupport.freezeMap(components);
    }

    public static RecipeOutputSpec of(String itemId, String displayName, int count) {
        return new RecipeOutputSpec(itemId, displayName, Math.max(1, count), Map.of(), false);
    }

    public static RecipeOutputSpec dynamicOutput(String label) {
        return new RecipeOutputSpec("", label == null ? "dynamic" : label, 0, Map.of(), true);
    }
}
