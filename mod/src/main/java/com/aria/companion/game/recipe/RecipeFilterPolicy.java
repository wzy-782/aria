package com.aria.companion.game.recipe;

import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;

/**
 * Precise recipe filtering policy separating genuinely dynamic crafting/smithing recipes
 * and opaque unverified serializers from structurally interpretable modded processing recipes
 * whose {@code isSpecial()} merely hides them from the vanilla recipe book.
 *
 * <p>Strictly common-safe: ZERO {@code net.minecraft.client.*} imports.
 */
public final class RecipeFilterPolicy {
    private static final Set<String> VERIFIED_MODDED_NAMESPACES = Set.of(
            "create",
            "mekanism",
            "farmersdelight");

    private RecipeFilterPolicy() {}

    public record FilterDecision(
            boolean rejectedDynamic,
            String categoryLabel,
            Set<String> baseMechanics,
            String rejectionReason) {}

    public static FilterDecision classifyInitial(
            RecipeHolder<?> holder, ResourceLocation typeKey, String serializerId) {
        if (holder == null || holder.value() == null) {
            return new FilterDecision(true, "recipe", Set.of("null_recipe"), "null_recipe");
        }
        Recipe<?> recipe = holder.value();
        ResourceLocation resolvedType = typeKey != null ? typeKey : safeResolveRecipeTypeKey(recipe);
        String categoryLabel = (resolvedType != null && !resolvedType.getPath().isBlank())
                ? resolvedType.getPath().toLowerCase(Locale.ROOT)
                : "recipe";
        String typeNs = resolvedType == null ? "" : resolvedType.getNamespace().toLowerCase(Locale.ROOT);
        String recipeType = resolvedType == null ? "unknown" : resolvedType.toString().toLowerCase(Locale.ROOT);
        boolean isVanillaType = "minecraft".equals(typeNs);
        String normSerializer = normalizeSerializerId(serializerId, recipe);

        boolean isCustomRecipe = recipe instanceof CustomRecipe;
        if (isCustomRecipe) {
            return new FilterDecision(
                    true,
                    categoryLabel,
                    Set.of("dynamic_special_crafting"),
                    "dynamic_special_crafting");
        }

        if (recipe instanceof SmithingTrimRecipe) {
            return new FilterDecision(
                    true,
                    categoryLabel,
                    Set.of("dynamic_armor_trim_output"),
                    "dynamic_armor_trim_output");
        }

        boolean isSpecial = safeIsSpecial(recipe);
        if (isVanillaType && (isSpecial || normSerializer.startsWith("minecraft:crafting_special"))) {
            Set<String> mechs = new LinkedHashSet<>();
            mechs.add("dynamic_special_crafting");
            if ("minecraft:smithing".equals(recipeType)) {
                mechs.add("dynamic_smithing_modifier");
            }
            return new FilterDecision(
                    true,
                    categoryLabel,
                    Set.copyOf(mechs),
                    "dynamic_special_crafting");
        }

        if (!isVanillaType && isOpaqueUnverifiedNonVanilla(typeNs, normSerializer, isSpecial)) {
            if (isApotheosisFamily(typeNs, normSerializer)) {
                return new FilterDecision(
                        true,
                        categoryLabel,
                        Set.of("modded_altar_or_enchanting_mechanics", "opaque_unverified_serializer"),
                        "modded_altar_or_enchanting_mechanics");
            }
            return new FilterDecision(
                    true,
                    categoryLabel,
                    Set.of("opaque_unverified_serializer"),
                    "opaque_unverified_serializer");
        }

        Set<String> baseMechanics = new LinkedHashSet<>();
        if (!isVanillaType) {
            baseMechanics.add("machine_specific:" + recipeType);
        }
        return new FilterDecision(false, categoryLabel, Set.copyOf(baseMechanics), "");
    }

    public static RecipeSupportLevel classifyFinalSupport(
            EncodedRecipeEnvelope envelope,
            List<RecipeIngredientSpec> inputs,
            List<RecipeOutputSpec> outputs,
            Set<String> mechanics,
            boolean dynamicOrIncomplete) {
        if (envelope == null) {
            return RecipeSupportLevel.UNSUPPORTED;
        }
        if (envelope.isCustomRecipe() || (envelope.isVanillaType() && envelope.isSpecial())) {
            return RecipeSupportLevel.UNSUPPORTED;
        }
        String serializerId = envelope.serializerId();
        if ("minecraft:smithing_trim".equals(serializerId)
                || serializerId.startsWith("minecraft:crafting_special")) {
            return RecipeSupportLevel.UNSUPPORTED;
        }

        String typeNs = namespaceOf(envelope.recipeType());
        if (!envelope.isVanillaType()
                && isOpaqueUnverifiedNonVanilla(typeNs, serializerId, envelope.isSpecial())) {
            return RecipeSupportLevel.UNSUPPORTED;
        }
        if (dynamicOrIncomplete) {
            return RecipeSupportLevel.UNSUPPORTED;
        }

        int concreteOutputs = 0;
        boolean hasDynamicOutput = false;
        boolean hasNonGuaranteedOutput = false;
        if (outputs != null) {
            for (RecipeOutputSpec out : outputs) {
                if (out == null) {
                    continue;
                }
                if (out.dynamicOrEmpty() || out.itemId().isEmpty()) {
                    hasDynamicOutput = true;
                } else if (out.isItemOutput() || out.isFluidOrChemical()) {
                    concreteOutputs++;
                    if (!out.isGuaranteed()) {
                        hasNonGuaranteedOutput = true;
                    }
                }
            }
        }
        if (concreteOutputs == 0 || hasDynamicOutput) {
            return RecipeSupportLevel.UNSUPPORTED;
        }

        int nonEmptyInputs = 0;
        int usableInputs = 0;
        int customUnsupportedCount = 0;
        boolean hasUnresolvedTag = false;
        boolean hasNonStandardVanillaResource = false;
        if (inputs != null) {
            for (RecipeIngredientSpec ing : inputs) {
                if (ing == null || RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
                    continue;
                }
                nonEmptyInputs++;
                if (ing.customOrUnsupported()
                        || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(ing.kind())) {
                    customUnsupportedCount++;
                } else if (isUsableStructuredInput(ing)) {
                    usableInputs++;
                    if (RecipeIngredientSpec.KIND_TAG.equals(ing.kind())
                            && ing.alternatives().isEmpty()) {
                        hasUnresolvedTag = true;
                    }
                    if (ing.isFluidOrChemical() || ing.isToolOrCatalyst() || ing.perTickUsage()) {
                        hasNonStandardVanillaResource = true;
                    }
                }
            }
        }
        if (usableInputs == 0 || customUnsupportedCount == nonEmptyInputs) {
            return RecipeSupportLevel.UNSUPPORTED;
        }

        // Modded machine recipes (!isVanillaType) MUST NEVER become SUPPORTED.
        if (!envelope.isVanillaType()) {
            return RecipeSupportLevel.PARTIAL;
        }

        if (customUnsupportedCount > 0
                || hasUnresolvedTag
                || hasNonStandardVanillaResource
                || hasNonGuaranteedOutput
                || hasNonEmptyMechanics(mechanics)) {
            return RecipeSupportLevel.PARTIAL;
        }
        return RecipeSupportLevel.SUPPORTED;
    }

    private static boolean isUsableStructuredInput(RecipeIngredientSpec ing) {
        if (ing == null || ing.customOrUnsupported()) {
            return false;
        }
        String kind = ing.kind();
        if (RecipeIngredientSpec.KIND_EMPTY.equals(kind)
                || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(kind)) {
            return false;
        }
        if (RecipeIngredientSpec.KIND_TAG.equals(kind)) {
            return ing.tagId() != null && !ing.tagId().isBlank();
        }
        if (RecipeIngredientSpec.KIND_FLUID.equals(kind)
                || RecipeIngredientSpec.KIND_CHEMICAL.equals(kind)) {
            boolean hasTarget = (ing.tagId() != null && !ing.tagId().isBlank())
                    || !ing.alternatives().isEmpty();
            return hasTarget && ing.exactAmount() > 0L;
        }
        // ITEM or ALTERNATIVES (CONSUMABLE, TOOL, or CATALYST)
        return !ing.alternatives().isEmpty() && ing.count() > 0;
    }

    private static boolean hasNonEmptyMechanics(Set<String> mechanics) {
        if (mechanics == null || mechanics.isEmpty()) {
            return false;
        }
        for (String mech : mechanics) {
            if (mech != null && !mech.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOpaqueUnverifiedNonVanilla(
            String typeNs, String serializerId, boolean isSpecial) {
        if (isApotheosisFamily(typeNs, serializerId)) {
            return true;
        }
        return isSpecial && !isHandledModdedMachine(typeNs, serializerId);
    }

    private static boolean isApotheosisFamily(String typeNs, String serializerId) {
        String serNs = namespaceOf(serializerId);
        return "apotheosis".equals(typeNs)
                || typeNs.startsWith("apothic_")
                || "apotheosis".equals(serNs)
                || serNs.startsWith("apothic_");
    }

    private static boolean isHandledModdedMachine(String typeNs, String serializerId) {
        String serNs = namespaceOf(serializerId);
        return VERIFIED_MODDED_NAMESPACES.contains(typeNs)
                || VERIFIED_MODDED_NAMESPACES.contains(serNs);
    }

    private static String normalizeSerializerId(String rawSerializerId, Recipe<?> recipe) {
        if (rawSerializerId != null && !rawSerializerId.isBlank()) {
            return rawSerializerId.trim().toLowerCase(Locale.ROOT);
        }
        if (recipe != null) {
            try {
                ResourceLocation key = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
                if (key != null) {
                    return key.toString().toLowerCase(Locale.ROOT);
                }
            } catch (Throwable ignored) {
                // Keep safe fallback when serializer registry lookup is unavailable in unit tests.
            }
            return recipe.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        }
        return "unknown";
    }

    static ResourceLocation safeResolveRecipeTypeKey(Recipe<?> recipe) {
        if (recipe == null) {
            return null;
        }
        try {
            if (recipe.getType() == null) {
                return null;
            }
            ResourceLocation registered = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
            if (registered != null) {
                return registered;
            }
            return ResourceLocation.tryParse(recipe.getType().toString().trim());
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean safeIsSpecial(Recipe<?> recipe) {
        try {
            return recipe != null && recipe.isSpecial();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String namespaceOf(String id) {
        if (id == null || id.isBlank()) {
            return "";
        }
        int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon).trim().toLowerCase(Locale.ROOT) : "";
    }
}
