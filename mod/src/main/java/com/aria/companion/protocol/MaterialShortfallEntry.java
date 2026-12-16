package com.aria.companion.protocol;

/**
 * Deterministic Java calculation of material availability and missing counts for one recipe ingredient.
 * Count and missing fields remain {@code null} if carried inventory cannot be verified.
 */
public record MaterialShortfallEntry(
        String recipeId,
        String outputItemId,
        int outputCount,
        String ingredientLabel,
        String requiredItemOrTag,
        int requiredCount,
        Integer verifiedCarriedCount,
        Integer verifiedAccessibleCount,
        Integer historicalObservedCount,
        Integer missingFromCarried,
        boolean hasUnknownStorage,
        String note) {

    public MaterialShortfallEntry {
        recipeId = recipeId == null ? "" : recipeId.trim();
        outputItemId = outputItemId == null ? "" : outputItemId.trim();
        outputCount = Math.max(1, outputCount);
        ingredientLabel = ingredientLabel == null ? "" : ingredientLabel.trim();
        requiredItemOrTag = requiredItemOrTag == null ? "" : requiredItemOrTag.trim();
        requiredCount = Math.max(1, requiredCount);
        if (verifiedCarriedCount != null && verifiedCarriedCount < 0) {
            verifiedCarriedCount = 0;
        }
        if (verifiedAccessibleCount != null && verifiedAccessibleCount < 0) {
            verifiedAccessibleCount = 0;
        }
        if (historicalObservedCount != null && historicalObservedCount < 0) {
            historicalObservedCount = 0;
        }
        if (verifiedCarriedCount == null) {
            missingFromCarried = null;
        } else if (missingFromCarried == null) {
            missingFromCarried = Math.max(0, requiredCount - verifiedCarriedCount);
        } else {
            missingFromCarried = Math.max(0, missingFromCarried);
        }
        note = note == null ? "" : note.trim();
    }
}
