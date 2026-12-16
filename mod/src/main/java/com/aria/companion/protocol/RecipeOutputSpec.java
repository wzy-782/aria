package com.aria.companion.protocol;

import java.util.Locale;
import java.util.Map;

/**
 * Immutable output specification for a loaded recipe, preserving resource kind (item/fluid/chemical/dynamic),
 * exact amount/unit, components, and deterministic vs probabilistic semantics.
 */
public record RecipeOutputSpec(
        String itemId,
        String displayName,
        int count,
        Map<String, Object> components,
        boolean dynamicOrEmpty,
        String resourceKind,
        long amount,
        String unit,
        double chance,
        String probabilityKind) {

    public static final String RESOURCE_ITEM = "ITEM";
    public static final String RESOURCE_FLUID = "FLUID";
    public static final String RESOURCE_CHEMICAL = "CHEMICAL";
    public static final String RESOURCE_DYNAMIC = "DYNAMIC";

    public static final String PROB_GUARANTEED = "GUARANTEED";
    public static final String PROB_CHANCE = "CHANCE";
    public static final String PROB_WEIGHTED_RESULT = "WEIGHTED_RESULT";
    public static final String PROB_UNKNOWN = "UNKNOWN";

    /**
     * Backward-compatible J3 canonical 5-argument constructor defaulting to guaranteed item output
     * (or dynamic unknown when {@code dynamicOrEmpty} is {@code true}).
     */
    public RecipeOutputSpec(
            String itemId,
            String displayName,
            int count,
            Map<String, Object> components,
            boolean dynamicOrEmpty) {
        this(
                itemId,
                displayName,
                count,
                components,
                dynamicOrEmpty,
                dynamicOrEmpty ? RESOURCE_DYNAMIC : RESOURCE_ITEM,
                dynamicOrEmpty ? 0L : Math.max(1L, count),
                dynamicOrEmpty ? "" : RecipeIngredientSpec.UNIT_ITEM,
                dynamicOrEmpty ? 0.0d : 1.0d,
                dynamicOrEmpty ? PROB_UNKNOWN : PROB_GUARANTEED);
    }

    public RecipeOutputSpec {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? "" : displayName.trim();
        components = ImmutableValueSupport.freezeMap(components);
        resourceKind = (resourceKind == null || resourceKind.isBlank())
                ? (dynamicOrEmpty ? RESOURCE_DYNAMIC : RESOURCE_ITEM)
                : resourceKind.trim().toUpperCase(Locale.ROOT);
        if (dynamicOrEmpty || RESOURCE_DYNAMIC.equals(resourceKind)) {
            dynamicOrEmpty = true;
            resourceKind = RESOURCE_DYNAMIC;
            count = 0;
            amount = 0L;
            unit = "";
            chance = 0.0d;
            probabilityKind = PROB_UNKNOWN;
        } else {
            boolean fluidOrChemical = RESOURCE_FLUID.equals(resourceKind) || RESOURCE_CHEMICAL.equals(resourceKind);
            if (fluidOrChemical) {
                long resolvedAmount = amount > 0L ? amount : Math.max(1L, count);
                amount = Math.max(1L, Math.min(1_000_000_000L, resolvedAmount));
                count = (int) Math.min(Integer.MAX_VALUE, amount);
                unit = (unit == null || unit.isBlank())
                        ? RecipeIngredientSpec.UNIT_MILLIBUCKET
                        : unit.trim().toLowerCase(Locale.ROOT);
            } else {
                count = Math.max(0, Math.min(999, count));
                amount = amount > 0L ? Math.min(1_000_000L, amount) : count;
                unit = (unit == null || unit.isBlank())
                        ? RecipeIngredientSpec.UNIT_ITEM
                        : unit.trim().toLowerCase(Locale.ROOT);
            }
            if (Double.isNaN(chance) || Double.isInfinite(chance)) {
                chance = 1.0d;
            }
            chance = Math.max(0.0d, Math.min(1.0d, chance));
            if (probabilityKind == null || probabilityKind.isBlank()) {
                probabilityKind = chance >= 0.9999d ? PROB_GUARANTEED : PROB_CHANCE;
            } else {
                probabilityKind = probabilityKind.trim().toUpperCase(Locale.ROOT);
            }
        }
    }

    public boolean isGuaranteed() {
        return !dynamicOrEmpty && PROB_GUARANTEED.equals(probabilityKind) && chance >= 0.9999d;
    }

    public boolean isItemOutput() {
        return !dynamicOrEmpty && RESOURCE_ITEM.equals(resourceKind) && !itemId.isEmpty();
    }

    public boolean isFluidOrChemical() {
        return !dynamicOrEmpty
                && (RESOURCE_FLUID.equals(resourceKind) || RESOURCE_CHEMICAL.equals(resourceKind))
                && !itemId.isEmpty();
    }

    public static RecipeOutputSpec of(String itemId, String displayName, int count) {
        return new RecipeOutputSpec(itemId, displayName, Math.max(1, count), Map.of(), false);
    }

    public static RecipeOutputSpec chanceItem(
            String itemId,
            String displayName,
            int count,
            Map<String, Object> components,
            double chance,
            String probabilityKind) {
        int safeCount = Math.max(1, count);
        String resolvedKind = (probabilityKind == null || probabilityKind.isBlank())
                ? (chance >= 0.9999d ? PROB_GUARANTEED : PROB_CHANCE)
                : probabilityKind;
        return new RecipeOutputSpec(
                itemId,
                displayName,
                safeCount,
                components,
                false,
                RESOURCE_ITEM,
                safeCount,
                RecipeIngredientSpec.UNIT_ITEM,
                chance,
                resolvedKind);
    }

    public static RecipeOutputSpec fluid(String fluidId, String displayName, long amountMb) {
        long safeAmount = Math.max(1L, amountMb);
        return new RecipeOutputSpec(
                fluidId,
                displayName == null || displayName.isBlank() ? fluidId : displayName,
                (int) Math.min(Integer.MAX_VALUE, safeAmount),
                Map.of(),
                false,
                RESOURCE_FLUID,
                safeAmount,
                RecipeIngredientSpec.UNIT_MILLIBUCKET,
                1.0d,
                PROB_GUARANTEED);
    }

    public static RecipeOutputSpec chemical(String chemicalId, String displayName, long amountMb) {
        long safeAmount = Math.max(1L, amountMb);
        return new RecipeOutputSpec(
                chemicalId,
                displayName == null || displayName.isBlank() ? chemicalId : displayName,
                (int) Math.min(Integer.MAX_VALUE, safeAmount),
                Map.of(),
                false,
                RESOURCE_CHEMICAL,
                safeAmount,
                RecipeIngredientSpec.UNIT_MILLIBUCKET,
                1.0d,
                PROB_GUARANTEED);
    }

    public static RecipeOutputSpec dynamicOutput(String label) {
        return new RecipeOutputSpec("", label == null ? "dynamic" : label, 0, Map.of(), true);
    }
}
