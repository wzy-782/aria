package com.aria.companion.protocol;

import java.util.Locale;
import java.util.Map;

/**
 * Single concrete item alternative that satisfies a recipe ingredient slot.
 */
public record IngredientAlternative(
        String itemId,
        String displayName,
        Map<String, Object> requiredComponents) {

    public IngredientAlternative {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? "" : displayName.trim();
        requiredComponents = ImmutableValueSupport.freezeMap(requiredComponents);
    }

    public static IngredientAlternative of(String itemId, String displayName) {
        return new IngredientAlternative(itemId, displayName, Map.of());
    }
}
