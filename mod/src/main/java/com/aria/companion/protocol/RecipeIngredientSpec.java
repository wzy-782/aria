package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Immutable specification for one recipe input slot, preserving tag membership, alternatives,
 * component constraints, fluid/chemical resource inputs, tool/catalyst roles, or explicit
 * unsupported-ingredient markers.
 */
public record RecipeIngredientSpec(
        int slotIndex,
        String kind,
        String tagId,
        List<IngredientAlternative> alternatives,
        int count,
        boolean customOrUnsupported,
        String unsupportedReason,
        String rawSummary,
        long exactAmount,
        String unit,
        String ingredientRole,
        boolean perTickUsage) {

    public static final String KIND_ITEM = "ITEM";
    public static final String KIND_TAG = "TAG";
    public static final String KIND_ALTERNATIVES = "ALTERNATIVES";
    public static final String KIND_EMPTY = "EMPTY";
    public static final String KIND_FLUID = "FLUID";
    public static final String KIND_CHEMICAL = "CHEMICAL";
    public static final String KIND_CUSTOM_UNSUPPORTED = "CUSTOM_UNSUPPORTED";

    public static final String ROLE_CONSUMABLE = "CONSUMABLE";
    public static final String ROLE_CATALYST = "CATALYST";
    public static final String ROLE_TOOL = "TOOL";

    public static final String UNIT_ITEM = "item";
    public static final String UNIT_MILLIBUCKET = "mb";

    /**
     * Backward-compatible J3 canonical 8-argument constructor defaulting to consumable item units.
     */
    public RecipeIngredientSpec(
            int slotIndex,
            String kind,
            String tagId,
            List<IngredientAlternative> alternatives,
            int count,
            boolean customOrUnsupported,
            String unsupportedReason,
            String rawSummary) {
        this(
                slotIndex,
                kind,
                tagId,
                alternatives,
                count,
                customOrUnsupported,
                unsupportedReason,
                rawSummary,
                Math.max(1L, count),
                UNIT_ITEM,
                ROLE_CONSUMABLE,
                false);
    }

    public RecipeIngredientSpec {
        slotIndex = Math.max(0, slotIndex);
        kind = (kind == null || kind.isBlank()) ? KIND_ITEM : kind.trim().toUpperCase(Locale.ROOT);
        tagId = (tagId == null || tagId.isBlank()) ? null : ItemIdentity.normalizeTagId(tagId);
        alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
        boolean fluidOrChemical = KIND_FLUID.equals(kind) || KIND_CHEMICAL.equals(kind);
        if (fluidOrChemical) {
            long resolvedAmount = exactAmount > 0L ? exactAmount : Math.max(1L, count);
            exactAmount = Math.max(1L, Math.min(1_000_000_000L, resolvedAmount));
            count = (int) Math.min(Integer.MAX_VALUE, exactAmount);
            unit = (unit == null || unit.isBlank()) ? UNIT_MILLIBUCKET : unit.trim().toLowerCase(Locale.ROOT);
        } else {
            count = Math.max(1, Math.min(999, count));
            exactAmount = exactAmount > 0L ? Math.min(1_000_000L, exactAmount) : count;
            unit = (unit == null || unit.isBlank()) ? UNIT_ITEM : unit.trim().toLowerCase(Locale.ROOT);
        }
        unsupportedReason = unsupportedReason == null ? "" : unsupportedReason.trim();
        rawSummary = rawSummary == null ? "" : rawSummary.trim();
        ingredientRole = (ingredientRole == null || ingredientRole.isBlank())
                ? ROLE_CONSUMABLE
                : ingredientRole.trim().toUpperCase(Locale.ROOT);
    }

    public boolean isFluidOrChemical() {
        return KIND_FLUID.equals(kind) || KIND_CHEMICAL.equals(kind);
    }

    public boolean isToolOrCatalyst() {
        return ROLE_TOOL.equals(ingredientRole) || ROLE_CATALYST.equals(ingredientRole);
    }

    public boolean isConsumableItem() {
        return !customOrUnsupported
                && !KIND_EMPTY.equals(kind)
                && !isFluidOrChemical()
                && ROLE_CONSUMABLE.equals(ingredientRole);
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

    public static RecipeIngredientSpec fluid(
            int slotIndex,
            String fluidOrTagId,
            boolean isTag,
            List<IngredientAlternative> alternatives,
            long amountMb,
            boolean perTickUsage,
            String rawSummary) {
        String normTag = isTag ? ItemIdentity.normalizeTagId(fluidOrTagId) : null;
        List<IngredientAlternative> alts = (alternatives == null || alternatives.isEmpty()) && !isTag
                && fluidOrTagId != null && !fluidOrTagId.isBlank()
                ? List.of(IngredientAlternative.of(fluidOrTagId, fluidOrTagId))
                : (alternatives == null ? List.of() : alternatives);
        long safeAmount = Math.max(1L, amountMb);
        return new RecipeIngredientSpec(
                slotIndex,
                KIND_FLUID,
                normTag,
                alts,
                (int) Math.min(Integer.MAX_VALUE, safeAmount),
                false,
                "",
                rawSummary == null || rawSummary.isBlank()
                        ? (isTag ? "#" + normTag : fluidOrTagId) + " " + safeAmount + " mb"
                        : rawSummary,
                safeAmount,
                UNIT_MILLIBUCKET,
                ROLE_CONSUMABLE,
                perTickUsage);
    }

    public static RecipeIngredientSpec chemical(
            int slotIndex,
            String chemicalOrTagId,
            boolean isTag,
            List<IngredientAlternative> alternatives,
            long amountMb,
            boolean perTickUsage,
            String rawSummary) {
        String normTag = isTag ? ItemIdentity.normalizeTagId(chemicalOrTagId) : null;
        List<IngredientAlternative> alts = (alternatives == null || alternatives.isEmpty()) && !isTag
                && chemicalOrTagId != null && !chemicalOrTagId.isBlank()
                ? List.of(IngredientAlternative.of(chemicalOrTagId, chemicalOrTagId))
                : (alternatives == null ? List.of() : alternatives);
        long safeAmount = Math.max(1L, amountMb);
        return new RecipeIngredientSpec(
                slotIndex,
                KIND_CHEMICAL,
                normTag,
                alts,
                (int) Math.min(Integer.MAX_VALUE, safeAmount),
                false,
                "",
                rawSummary == null || rawSummary.isBlank()
                        ? (isTag ? "#" + normTag : chemicalOrTagId) + " " + safeAmount + " mb"
                        : rawSummary,
                safeAmount,
                UNIT_MILLIBUCKET,
                ROLE_CONSUMABLE,
                perTickUsage);
    }

    public RecipeIngredientSpec withRole(String newRole) {
        return new RecipeIngredientSpec(
                slotIndex,
                kind,
                tagId,
                alternatives,
                count,
                customOrUnsupported,
                unsupportedReason,
                rawSummary,
                exactAmount,
                unit,
                newRole,
                perTickUsage);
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
