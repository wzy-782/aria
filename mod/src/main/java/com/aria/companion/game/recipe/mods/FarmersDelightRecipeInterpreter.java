package com.aria.companion.game.recipe.mods;

import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.ModRecipeSchemaInterpreter;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;

/**
 * Optional-dependency-free schema interpreter for Farmer's Delight 1.3.x recipes.
 *
 * <p>Covers {@code farmersdelight:cutting} (preserving {@code ROLE_TOOL}, compound tool tag
 * fallbacks alongside {@code farmersdelight:item_ability}, and {@code ChanceResult} guaranteed vs.
 * chance outputs) and {@code farmersdelight:cooking} (container + {@code craftingRemainingItem}
 * inference, 200-tick default {@code cookingtime}, and required heat source metadata). Excludes
 * {@code CustomRecipe} types ({@code farmersdelight:dough}, {@code farmersdelight:food_serving}).
 */
public final class FarmersDelightRecipeInterpreter implements ModRecipeSchemaInterpreter {
    public static final String ID = "farmersdelight_codec_v1";

    private static final String TYPE_CUTTING = "farmersdelight:cutting";
    private static final String TYPE_COOKING = "farmersdelight:cooking";
    private static final int DEFAULT_COOKING_TIME_TICKS = 200;
    private static final int MAX_COOKING_INGREDIENTS = 6;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean supports(EncodedRecipeEnvelope envelope, Recipe<?> recipeOrNull) {
        if (envelope == null) {
            return false;
        }
        String type = ModRecipeInterpreters.normalizeId(envelope.recipeType());
        String serializer = ModRecipeInterpreters.normalizeId(envelope.serializerId());
        return TYPE_CUTTING.equals(type)
                || TYPE_COOKING.equals(type)
                || TYPE_CUTTING.equals(serializer)
                || TYPE_COOKING.equals(serializer);
    }

    @Override
    public InterpretedRecipeSchema interpret(
            EncodedRecipeEnvelope envelope,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (envelope == null) {
            return InterpretedRecipeSchema.unhandled();
        }
        String machineType = resolveMachineType(envelope);
        if (machineType.isEmpty()) {
            return InterpretedRecipeSchema.unhandled();
        }
        if (envelope.payloadTruncated()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "truncated_fd_encoded_payload", Set.of("payload_truncated"));
        }
        JsonObject root = envelope.encodedJson();
        if (root == null) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_fd_encoded_payload", Set.of("missing_codec_payload"));
        }
        Map<String, String> safeNames = displayNameById == null ? Map.of() : displayNameById;

        return switch (machineType) {
            case TYPE_CUTTING -> interpretCutting(root, registriesOrNull, safeNames);
            case TYPE_COOKING -> interpretCooking(root, recipeOrNull, registriesOrNull, safeNames);
            default -> InterpretedRecipeSchema.unhandled();
        };
    }

    private static String resolveMachineType(EncodedRecipeEnvelope envelope) {
        String type = ModRecipeInterpreters.normalizeId(envelope.recipeType());
        if (TYPE_CUTTING.equals(type) || TYPE_COOKING.equals(type)) {
            return type;
        }
        String serializer = ModRecipeInterpreters.normalizeId(envelope.serializerId());
        return (TYPE_CUTTING.equals(serializer) || TYPE_COOKING.equals(serializer)) ? serializer : "";
    }

    private InterpretedRecipeSchema interpretCutting(
            JsonObject root, HolderLookup.Provider registriesOrNull, Map<String, String> displayNameById) {
        if (!root.has("ingredients") || !root.get("ingredients").isJsonArray()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_or_invalid_cutting_ingredients", Set.of("malformed_cutting_ingredients"));
        }
        if (!root.has("tool")) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_cutting_tool", Set.of("malformed_cutting_tool"));
        }
        if (!root.has("result") || !root.get("result").isJsonArray()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_or_invalid_cutting_result", Set.of("malformed_cutting_result"));
        }
        JsonArray ingArr = root.getAsJsonArray("ingredients");
        JsonArray resArr = root.getAsJsonArray("result");
        if (ingArr.isEmpty() || resArr.isEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "empty_cutting_ingredients_or_result", Set.of("malformed_cutting_payload"));
        }

        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        int ingLimit = Math.min(ingArr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        int nextSlot = 0;
        for (int i = 0; i < ingLimit; i++) {
            RecipeIngredientSpec spec = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                    ingArr.get(i), nextSlot++, registriesOrNull, displayNameById);
            if (spec == null || spec.customOrUnsupported()) {
                return InterpretedRecipeSchema.rejected(
                        ID,
                        "unsupported_cutting_ingredient:"
                                + (spec == null ? "null" : spec.unsupportedReason()),
                        Set.of(spec == null ? "unsupported_ingredient" : spec.unsupportedReason()));
            }
            inputs.add(spec);
        }

        List<String> knownReqs = new ArrayList<>();
        knownReqs.add("cutting_board_manual_action");
        JsonElement toolEl = root.get("tool");
        collectItemAbilityActions(toolEl, knownReqs, 0);

        RecipeIngredientSpec toolSpec = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                toolEl, nextSlot, registriesOrNull, displayNameById);
        if (toolSpec == null || toolSpec.customOrUnsupported()) {
            String reason = toolSpec == null || toolSpec.unsupportedReason().isEmpty()
                    ? "unsupported_cutting_tool"
                    : toolSpec.unsupportedReason();
            return InterpretedRecipeSchema.rejected(ID, reason, Set.of(reason));
        }
        inputs.add(toolSpec.withRole(RecipeIngredientSpec.ROLE_TOOL));

        List<RecipeOutputSpec> outputs = new ArrayList<>();
        boolean hasChanceOutput = false;
        int resLimit = Math.min(resArr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        for (int i = 0; i < resLimit; i++) {
            JsonElement resEl = resArr.get(i);
            if (resEl == null || !resEl.isJsonObject()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_cutting_result_entry", Set.of("malformed_cutting_result"));
            }
            JsonObject chanceObj = resEl.getAsJsonObject();
            double chance = ModRecipeInterpreters.parseOptionalDoubleStrict(chanceObj, "chance", 1.0d);
            if (!Double.isFinite(chance) || chance <= 0.0d || chance > 1.0d) {
                return InterpretedRecipeSchema.rejected(
                        ID, "invalid_cutting_result_chance", Set.of("malformed_cutting_chance"));
            }
            if (!chanceObj.has("item") || !chanceObj.get("item").isJsonObject()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "missing_cutting_chance_item", Set.of("malformed_cutting_result"));
            }
            String probKind = chance >= 0.9999d
                    ? RecipeOutputSpec.PROB_GUARANTEED
                    : RecipeOutputSpec.PROB_CHANCE;
            RecipeOutputSpec parsedOut = BoundedRecipeCodecExtractor.parseItemOutputJson(
                    chanceObj.get("item"), displayNameById, chance, probKind);
            if (parsedOut == null || !parsedOut.isItemOutput() || parsedOut.dynamicOrEmpty()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_cutting_result_item", Set.of("malformed_cutting_result"));
            }
            if (!parsedOut.isGuaranteed()) {
                hasChanceOutput = true;
            }
            outputs.add(parsedOut);
        }

        if (hasChanceOutput) {
            knownReqs.add("chance_outputs_present");
        }
        if (root.has("sound")) {
            knownReqs.add("cutting_sound_present");
        }

        List<String> unknownReqs = List.of(
                "cutting_board_block_placement_unverified",
                "tool_durability_or_player_hand_unverified");

        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                TYPE_CUTTING,
                null,
                RecipeProcessMetadata.HEAT_NONE,
                Boolean.FALSE,
                1,
                1,
                List.of(),
                knownReqs,
                unknownReqs);

        return new InterpretedRecipeSchema(
                true, ID, inputs, outputs, Set.of(), metadata, false, "");
    }

    private InterpretedRecipeSchema interpretCooking(
            JsonObject root,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (!root.has("ingredients") || !root.get("ingredients").isJsonArray()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_or_invalid_cooking_ingredients", Set.of("malformed_cooking_ingredients"));
        }
        if (!root.has("result") || !root.get("result").isJsonObject()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "missing_or_invalid_cooking_result", Set.of("malformed_cooking_result"));
        }
        JsonArray ingArr = root.getAsJsonArray("ingredients");
        if (ingArr.isEmpty() || ingArr.size() > MAX_COOKING_INGREDIENTS) {
            return InterpretedRecipeSchema.rejected(
                    ID, "invalid_cooking_ingredient_count:" + ingArr.size(), Set.of("malformed_cooking_ingredients"));
        }

        Integer rawCookingTime = ModRecipeInterpreters.parseOptionalIntStrict(root, "cookingtime");
        if (Integer.valueOf(Integer.MIN_VALUE).equals(rawCookingTime)
                || (rawCookingTime != null && rawCookingTime <= 0)) {
            return InterpretedRecipeSchema.rejected(
                    ID, "invalid_cooking_time", Set.of("malformed_cooking_time"));
        }
        int cookingTimeTicks = rawCookingTime == null ? DEFAULT_COOKING_TIME_TICKS : rawCookingTime;

        double experience = ModRecipeInterpreters.parseOptionalDoubleStrict(root, "experience", 0.0d);
        if (!Double.isFinite(experience) || experience < 0.0d) {
            return InterpretedRecipeSchema.rejected(
                    ID, "invalid_cooking_experience", Set.of("malformed_cooking_experience"));
        }

        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        int nextSlot = 0;
        for (int i = 0; i < ingArr.size(); i++) {
            RecipeIngredientSpec spec = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                    ingArr.get(i), nextSlot++, registriesOrNull, displayNameById);
            if (spec == null || spec.customOrUnsupported()) {
                return InterpretedRecipeSchema.rejected(
                        ID,
                        "unsupported_cooking_ingredient:"
                                + (spec == null ? "null" : spec.unsupportedReason()),
                        Set.of(spec == null ? "unsupported_ingredient" : spec.unsupportedReason()));
            }
            inputs.add(spec);
        }

        RecipeOutputSpec resultOut = BoundedRecipeCodecExtractor.parseItemOutputJson(
                root.get("result"), displayNameById, 1.0d, RecipeOutputSpec.PROB_GUARANTEED);
        if (resultOut == null || !resultOut.isItemOutput() || resultOut.dynamicOrEmpty()) {
            return InterpretedRecipeSchema.rejected(
                    ID, "malformed_cooking_result", Set.of("malformed_cooking_result"));
        }
        resultOut = ModRecipeInterpreters.supplementRuntimeOutputComponents(
                resultOut, recipeOrNull, registriesOrNull);

        List<String> knownReqs = new ArrayList<>();
        knownReqs.add("cooking_pot_heat_source_required");
        knownReqs.add("cooking_time_ticks:" + cookingTimeTicks);

        if (root.has("container")) {
            if (!root.get("container").isJsonObject()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_cooking_container", Set.of("malformed_cooking_container"));
            }
            RecipeOutputSpec containerOut = BoundedRecipeCodecExtractor.parseItemOutputJson(
                    root.get("container"), displayNameById, 1.0d, RecipeOutputSpec.PROB_GUARANTEED);
            if (containerOut == null || !containerOut.isItemOutput() || containerOut.dynamicOrEmpty()) {
                return InterpretedRecipeSchema.rejected(
                        ID, "malformed_cooking_container_item", Set.of("malformed_cooking_container"));
            }
            inputs.add(buildContainerIngredient(
                    nextSlot,
                    containerOut.itemId(),
                    containerOut.displayName(),
                    containerOut.count(),
                    containerOut.components(),
                    containerOut.itemId() + " x" + containerOut.count() + " (container)"));
            knownReqs.add("container:" + containerOut.itemId());
        } else {
            RecipeIngredientSpec inferredContainer =
                    inferCraftingRemainingContainer(nextSlot, resultOut.itemId(), recipeOrNull, registriesOrNull, displayNameById);
            if (inferredContainer != null) {
                inputs.add(inferredContainer);
                String containerId = inferredContainer.alternatives().get(0).itemId();
                knownReqs.add("inferred_container:" + containerId);
            }
        }

        if (experience > 0.0d) {
            knownReqs.add("experience:" + experience);
        }
        String tab = ModRecipeInterpreters.normalizeId(
                BoundedRecipeCodecExtractor.safeJsonString(root, "recipe_book_tab", ""));
        if (!tab.isEmpty()) {
            knownReqs.add("recipe_book_tab:" + tab);
        }

        List<String> unknownReqs = List.of(
                "heat_source_below_pot_unverified",
                "cooking_pot_placement_and_player_ownership_unverified");

        RecipeProcessMetadata metadata = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                TYPE_COOKING,
                cookingTimeTicks,
                RecipeProcessMetadata.HEAT_BLOCK_SOURCE,
                Boolean.FALSE,
                1,
                1,
                List.of(),
                knownReqs,
                unknownReqs);

        return new InterpretedRecipeSchema(
                true, ID, inputs, List.of(resultOut), Set.of(), metadata, false, "");
    }

    private static void collectItemAbilityActions(JsonElement el, List<String> knownReqs, int depth) {
        if (el == null || el.isJsonNull() || depth > BoundedRecipeCodecExtractor.MAX_JSON_DEPTH) {
            return;
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
            for (int i = 0; i < limit; i++) {
                collectItemAbilityActions(arr.get(i), knownReqs, depth + 1);
            }
            return;
        }
        if (!el.isJsonObject()) {
            return;
        }
        JsonObject obj = el.getAsJsonObject();
        String type = ModRecipeInterpreters.normalizeId(
                BoundedRecipeCodecExtractor.safeJsonString(obj, "type", ""));
        if ("farmersdelight:item_ability".equals(type)) {
            String action = ModRecipeInterpreters.normalizeId(
                    BoundedRecipeCodecExtractor.safeJsonString(obj, "action", ""));
            if (!action.isEmpty()) {
                String tag = "tool_ability:" + action;
                if (!knownReqs.contains(tag)) {
                    knownReqs.add(tag);
                }
            }
        }
        if (obj.has("children")) {
            collectItemAbilityActions(obj.get("children"), knownReqs, depth + 1);
        }
        if (obj.has("base")) {
            collectItemAbilityActions(obj.get("base"), knownReqs, depth + 1);
        }
    }

    private static RecipeIngredientSpec inferCraftingRemainingContainer(
            int slotIndex,
            String resultItemId,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        ItemStack remaining = ItemStack.EMPTY;
        try {
            if (recipeOrNull != null) {
                ItemStack result = recipeOrNull.getResultItem(registriesOrNull);
                if (result != null && !result.isEmpty()) {
                    remaining = result.getCraftingRemainingItem();
                }
            } else {
                ResourceLocation loc = ResourceLocation.tryParse(resultItemId);
                if (loc != null) {
                    Optional<Item> itemOpt = BuiltInRegistries.ITEM.getOptional(loc);
                    if (itemOpt.isPresent()) {
                        remaining = new ItemStack(itemOpt.get()).getCraftingRemainingItem();
                    }
                }
            }
        } catch (Throwable ignored) {
            return null;
        }
        if (remaining == null || remaining.isEmpty()) {
            return null;
        }
        ResourceLocation remKey = BuiltInRegistries.ITEM.getKey(remaining.getItem());
        if (remKey == null) {
            return null;
        }
        String remId = remKey.toString().toLowerCase(Locale.ROOT);
        if ("minecraft:air".equals(remId)) {
            return null;
        }
        String display = displayNameById.getOrDefault(remId, remId);
        Map<String, Object> components = SnapshotCapture.summarizeStackComponentsForRecipe(remaining);
        return buildContainerIngredient(
                slotIndex,
                remId,
                display,
                Math.max(1, remaining.getCount()),
                components,
                remId + " (crafting remaining container)");
    }

    private static RecipeIngredientSpec buildContainerIngredient(
            int slotIndex,
            String itemId,
            String displayName,
            int count,
            Map<String, Object> components,
            String summary) {
        IngredientAlternative alt = new IngredientAlternative(
                itemId, displayName, components == null ? Map.of() : components);
        return new RecipeIngredientSpec(
                slotIndex,
                RecipeIngredientSpec.KIND_ITEM,
                null,
                List.of(alt),
                count,
                false,
                "",
                summary,
                count,
                RecipeIngredientSpec.UNIT_ITEM,
                RecipeIngredientSpec.ROLE_CONSUMABLE,
                false);
    }
}
