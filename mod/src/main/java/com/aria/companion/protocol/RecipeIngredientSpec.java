package com.aria.companion.protocol;

import java.util.List;

/**
 * Immutable specification for one recipe input slot, preserving tag membership, alternatives,
 * component constraints, or explicit unsupported-ingredient markers.
 */
public record RecipeIngredientSpec(
        int slotIndex,
        String kind,
        String tagId,
        List<IngredientAlternative> alternatives,
        int count,
        boolean customOrUnsupported,
        String unsupportedReason,
        String rawSummary) {

    public static final String KIND_ITEM = "ITEM";
    public static final String KIND_TAG = "TAG";
    public static final String KIND_ALTERNATIVES = "ALTERNATIVES";
    public static final String KIND_EMPTY = "EMPTY";
    public static final String KIND_CUSTOM_UNSUPPORTED = "CUSTOM_UNSUPPORTED";

    public RecipeIngredientSpec {
        slotIndex = Math.max(0, slotIndex);
        kind = (kind == null || kind.isBlank()) ? KIND_ITEM : kind.trim().toUpperCase();
        tagId = (tagId == null || tagId.isBlank()) ? null : ItemIdentity.normalizeTagId(tagId);
        alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
        count = Math.max(1, Math.min(999, count));
        unsupportedReason = unsupportedReason == null ? "" : unsupportedReason.trim();
        rawSummary = rawSummary == null ? "" : rawSummary.trim();
    }

    public static RecipeIngredientSpec item(int slotIndex, String itemId, String displayName, int count) {
        return new RecipeIngredientSpec(
                slotIndex,
                KIND_ITEM,
                null,
                List.of(IngredientAlternative.of(itemId, displayName)),
                count,
                false,
                "",
                itemId);
    }

    public static RecipeIngredientSpec tag(
            int slotIndex, String tagId, List<IngredientAlternative> alternatives, int count) {
        String normTag = ItemIdentity.normalizeTagId(tagId);
        return new RecipeIngredientSpec(
                slotIndex,
                KIND_TAG,
                normTag,
                alternatives,
                count,
                false,
                "",
                "#" + normTag);
    }

    public static RecipeIngredientSpec unsupported(int slotIndex, String reason, String rawSummary) {
        String safeReason = (reason == null || reason.isBlank()) ? "custom_ingredient_unsupported" : reason.trim();
        return new RecipeIngredientSpec(
                slotIndex,
                KIND_CUSTOM_UNSUPPORTED,
                null,
                List.of(),
                1,
                true,
                safeReason,
                rawSummary);
    }
}
