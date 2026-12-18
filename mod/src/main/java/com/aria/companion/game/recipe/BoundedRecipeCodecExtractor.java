package com.aria.companion.game.recipe;

import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.common.crafting.BlockTagIngredient;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
import net.neoforged.neoforge.common.crafting.DifferenceIngredient;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IntersectionIngredient;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Bounded, registry-aware {@code Recipe.CODEC} encoder and shared JSON/runtime extraction
 * utilities. Uses shared {@link RegistryOps} reuse and bounded memoization by {@link Recipe}
 * identity (capped at {@value #MAX_MEMO_ENTRIES} entries) without relying on {@code toString()}
 * for ingredient or chemical classification.
 *
 * <p>Strictly common-safe: ZERO {@code net.minecraft.client.*} imports.
 */
public final class BoundedRecipeCodecExtractor {
    public static final int MAX_JSON_DEPTH = 12;
    public static final int MAX_COLLECTION_ELEMENTS = 256;
    public static final int MAX_EXACT_ALTERNATIVES = 4096;
    static final int MAX_TAG_DISPLAY_ALTERNATIVES = 128;
    static final int MAX_MEMO_ENTRIES = 8192;
    private static final int MAX_OPS_CACHE_ENTRIES = 16;

    private static final Map<MemoKey, EncodedRecipeEnvelope> MEMO_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<MemoKey, EncodedRecipeEnvelope> eldest) {
                    return size() > MAX_MEMO_ENTRIES;
                }
            });

    private static final Map<IdentityBox<HolderLookup.Provider>, DynamicOps<JsonElement>> OPS_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<IdentityBox<HolderLookup.Provider>, DynamicOps<JsonElement>> eldest) {
                    return size() > MAX_OPS_CACHE_ENTRIES;
                }
            });

    private BoundedRecipeCodecExtractor() {}

    /**
     * Returns a reusable JSON {@link DynamicOps} backed by {@code registriesOrNull} when non-null,
     * caching one {@link RegistryOps} per registry provider identity.
     */
    public static DynamicOps<JsonElement> createRegistryJsonOps(HolderLookup.Provider registriesOrNull) {
        if (registriesOrNull == null) {
            return JsonOps.INSTANCE;
        }
        IdentityBox<HolderLookup.Provider> key = new IdentityBox<>(registriesOrNull);
        DynamicOps<JsonElement> cached = OPS_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        DynamicOps<JsonElement> created = RegistryOps.create(JsonOps.INSTANCE, registriesOrNull);
        OPS_CACHE.put(key, created);
        return created;
    }

    public static EncodedRecipeEnvelope encode(
            RecipeHolder<?> holder, HolderLookup.Provider registriesOrNull) {
        return encode(holder, registriesOrNull, null, null);
    }

    public static EncodedRecipeEnvelope encode(
            RecipeHolder<?> holder,
            HolderLookup.Provider registriesOrNull,
            DynamicOps<JsonElement> cachedRegistryOps,
            String resolvedSerializerId) {
        if (holder == null || holder.value() == null) {
            return new EncodedRecipeEnvelope(
                    "", "", "unknown", "unknown", false, false, false, false, null, false, "null_recipe");
        }

        Recipe<?> recipe = holder.value();
        ResourceLocation recipeLoc = holder.id();
        String recipeId = recipeLoc == null ? "" : recipeLoc.toString().toLowerCase(Locale.ROOT);
        String modNamespace = recipeLoc == null ? "" : recipeLoc.getNamespace().toLowerCase(Locale.ROOT);

        ResourceLocation typeKey = RecipeFilterPolicy.safeResolveRecipeTypeKey(recipe);
        String recipeType = typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
        String typeNamespace = typeKey == null ? "" : typeKey.getNamespace().toLowerCase(Locale.ROOT);
        boolean isVanillaType = "minecraft".equals(typeNamespace);
        String serializerId = (resolvedSerializerId != null && !resolvedSerializerId.isBlank())
                ? resolvedSerializerId.trim().toLowerCase(Locale.ROOT)
                : safeResolveSerializerId(recipe);
        boolean isCustomRecipe = recipe instanceof CustomRecipe;
        boolean isSpecial = RecipeFilterPolicy.safeIsSpecial(recipe);

        return encodePreclassified(
                recipe,
                registriesOrNull,
                cachedRegistryOps,
                recipeId,
                modNamespace,
                recipeType,
                isVanillaType,
                serializerId,
                isSpecial,
                isCustomRecipe);
    }

    public static EncodedRecipeEnvelope encodePreclassified(
            Recipe<?> recipe,
            HolderLookup.Provider registriesOrNull,
            DynamicOps<JsonElement> cachedRegistryOps,
            String recipeId,
            String modNamespace,
            String recipeType,
            boolean isVanillaType,
            String serializerId,
            boolean isSpecial,
            boolean isCustomRecipe) {
        if (recipe == null) {
            return new EncodedRecipeEnvelope(
                    "", "", "unknown", "unknown", false, false, false, false, null, false, "null_recipe");
        }
        Object registryContextKey = registriesOrNull != null ? registriesOrNull : cachedRegistryOps;
        MemoKey memoKey = new MemoKey(recipe, registryContextKey, recipeId, serializerId);
        EncodedRecipeEnvelope memoized = MEMO_CACHE.get(memoKey);
        if (memoized != null) {
            return memoized;
        }

        DynamicOps<JsonElement> ops = cachedRegistryOps != null
                ? cachedRegistryOps
                : createRegistryJsonOps(registriesOrNull);

        EncodedRecipeEnvelope encoded;
        try {
            DataResult<JsonElement> result = Recipe.CODEC.encodeStart(ops, recipe);
            Optional<JsonElement> ok = result.result();
            if (ok.isPresent() && ok.get() instanceof JsonObject rawObj) {
                RecipeCaptureContext ctx = RecipeCaptureContext.current();
                JsonObject bounded;
                boolean wasTruncated;
                if (isObjectWithinBounds(rawObj, 0)) {
                    bounded = rawObj;
                    wasTruncated = false;
                    if (ctx != null) {
                        ctx.recordBoundJsonZeroCopyHit();
                    }
                } else {
                    boolean[] truncated = new boolean[1];
                    bounded = boundJsonObject(rawObj, 0, truncated);
                    wasTruncated = truncated[0];
                    if (ctx != null) {
                        ctx.recordBoundJsonDeepCopyCall();
                    }
                }
                encoded = new EncodedRecipeEnvelope(
                        recipeId,
                        modNamespace,
                        recipeType,
                        serializerId,
                        isSpecial,
                        isCustomRecipe,
                        isVanillaType,
                        true,
                        bounded,
                        wasTruncated,
                        "");
            } else {
                String errorMsg = result.error()
                        .map(DataResult.Error::message)
                        .orElse("recipe_codec_non_object_or_empty");
                encoded = new EncodedRecipeEnvelope(
                        recipeId,
                        modNamespace,
                        recipeType,
                        serializerId,
                        isSpecial,
                        isCustomRecipe,
                        isVanillaType,
                        false,
                        null,
                        false,
                        sanitizeShortError(errorMsg));
            }
        } catch (Throwable ex) {
            encoded = new EncodedRecipeEnvelope(
                    recipeId,
                    modNamespace,
                    recipeType,
                    serializerId,
                    isSpecial,
                    isCustomRecipe,
                    isVanillaType,
                    false,
                    null,
                    false,
                    sanitizeThrowable(ex));
        }

        MEMO_CACHE.put(memoKey, encoded);
        return encoded;
    }

    public static RecipeIngredientSpec parseItemOrTagIngredientJson(
            JsonElement element,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        return parseItemOrTagIngredientInternal(
                element, slotIndex, registriesOrNull, displayNameById, 0, 1);
    }

    private static RecipeIngredientSpec parseItemOrTagIngredientInternal(
            JsonElement element,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            int depth,
            int inheritedCount) {
        int safeSlot = Math.max(0, slotIndex);
        if (depth > MAX_JSON_DEPTH) {
            return RecipeIngredientSpec.unsupported(
                    safeSlot, "ingredient_depth_exceeded", "depth>" + MAX_JSON_DEPTH);
        }
        if (element == null || element.isJsonNull()) {
            return emptyIngredientSpec(safeSlot);
        }
        if (element.isJsonArray()) {
            return parseCompoundChildren(
                    element.getAsJsonArray(),
                    safeSlot,
                    registriesOrNull,
                    displayNameById,
                    depth,
                    inheritedCount,
                    "array");
        }
        if (!element.isJsonObject()) {
            return RecipeIngredientSpec.unsupported(
                    safeSlot, "malformed_ingredient_json", "non_object_ingredient");
        }

        JsonObject obj = element.getAsJsonObject();
        if (obj.isEmpty()) {
            return emptyIngredientSpec(safeSlot);
        }

        int count = Math.max(1, Math.min(999, inheritedCount));
        if (obj.has("count")) {
            Integer parsedCount = parsePositiveCountStrict(obj.get("count"));
            if (parsedCount == null) {
                return RecipeIngredientSpec.unsupported(
                        safeSlot, "invalid_ingredient_count", "invalid_count");
            }
            count = Math.min(999, parsedCount);
        }

        // Wrapped SizedIngredient shape: {"ingredient": {...}, "count": N}
        if (obj.has("ingredient")) {
            return parseItemOrTagIngredientInternal(
                    obj.get("ingredient"), safeSlot, registriesOrNull, displayNameById, depth + 1, count);
        }

        // Reject fluid/chemical ingredient payloads from being misread as item ingredients.
        if (obj.has("fluid")
                || obj.has("fluid_tag")
                || obj.has("chemical")
                || (obj.has("amount") && !obj.has("item") && !obj.has("tag") && !obj.has("items"))) {
            return RecipeIngredientSpec.unsupported(
                    safeSlot,
                    "non_item_ingredient",
                    obj.has("chemical") ? "chemical" : "fluid");
        }

        String rawType = safeJsonString(obj, "type", "").trim().toLowerCase(Locale.ROOT);
        if (!rawType.isEmpty()) {
            switch (rawType) {
                case "neoforge:compound" -> {
                    JsonElement childrenEl = obj.has("children") ? obj.get("children") : obj.get("ingredients");
                    if (childrenEl == null || !childrenEl.isJsonArray()) {
                        return RecipeIngredientSpec.unsupported(
                                safeSlot, "malformed_compound_ingredient", "neoforge:compound");
                    }
                    return parseCompoundChildren(
                            childrenEl.getAsJsonArray(),
                            safeSlot,
                            registriesOrNull,
                            displayNameById,
                            depth,
                            count,
                            "neoforge:compound");
                }
                case "neoforge:components" -> {
                    return parseDataComponentIngredientJson(
                            obj, safeSlot, registriesOrNull, displayNameById, count);
                }
                case "neoforge:difference" -> {
                    return parseDifferenceIngredientJson(
                            obj, safeSlot, registriesOrNull, displayNameById, depth, count);
                }
                case "neoforge:intersection" -> {
                    return parseIntersectionIngredientJson(
                            obj, safeSlot, registriesOrNull, displayNameById, depth, count);
                }
                case "neoforge:block_tag" -> {
                    String rawTag = safeJsonString(obj, "tag", "");
                    String normTag = ItemIdentity.normalizeTagId(rawTag);
                    if (normTag.isEmpty() || ResourceLocation.tryParse(normTag) == null) {
                        return RecipeIngredientSpec.unsupported(
                                safeSlot, "malformed_tag_id", rawTag);
                    }
                    List<IngredientAlternative> alts =
                            resolveBlockTagAlternatives(normTag, registriesOrNull, displayNameById);
                    return RecipeIngredientSpec.tag(safeSlot, normTag, alts, count);
                }
                case "neoforge:empty", "minecraft:empty" -> {
                    return emptyIngredientSpec(safeSlot);
                }
                default -> {
                    return RecipeIngredientSpec.unsupported(
                            safeSlot, "custom_ingredient:" + rawType, rawType);
                }
            }
        }

        if (obj.has("tag")) {
            if (!obj.get("tag").isJsonPrimitive() || !obj.get("tag").getAsJsonPrimitive().isString()) {
                return RecipeIngredientSpec.unsupported(
                        safeSlot, "malformed_tag_id", "non_string_tag");
            }
            String rawTag = obj.get("tag").getAsString();
            String normTag = ItemIdentity.normalizeTagId(rawTag);
            if (normTag.isEmpty() || ResourceLocation.tryParse(normTag) == null) {
                return RecipeIngredientSpec.unsupported(safeSlot, "malformed_tag_id", rawTag);
            }
            List<IngredientAlternative> alts =
                    resolveItemTagAlternatives(normTag, registriesOrNull, displayNameById);
            return RecipeIngredientSpec.tag(safeSlot, normTag, alts, count);
        }

        if (obj.has("item")) {
            if (!obj.get("item").isJsonPrimitive() || !obj.get("item").getAsJsonPrimitive().isString()) {
                return RecipeIngredientSpec.unsupported(
                        safeSlot, "malformed_item_id", "non_string_item");
            }
            String rawItem = obj.get("item").getAsString();
            String itemId = rawItem.trim().toLowerCase(Locale.ROOT);
            if (itemId.isEmpty()
                    || "minecraft:air".equals(itemId)
                    || ResourceLocation.tryParse(itemId) == null) {
                return RecipeIngredientSpec.unsupported(safeSlot, "malformed_item_id", rawItem);
            }
            String displayName = resolveDisplayName(itemId, null, registriesOrNull, displayNameById);
            return RecipeIngredientSpec.item(safeSlot, itemId, displayName, count);
        }

        return RecipeIngredientSpec.unsupported(
                safeSlot, "unrecognized_ingredient_json", "unrecognized_object");
    }

    private static RecipeIngredientSpec parseCompoundChildren(
            JsonArray arr,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            int depth,
            int count,
            String sourceLabel) {
        if (arr.isEmpty()) {
            return emptyIngredientSpec(slotIndex);
        }
        if (arr.size() == 1) {
            return parseItemOrTagIngredientInternal(
                    arr.get(0), slotIndex, registriesOrNull, displayNameById, depth + 1, count);
        }

        boolean collectionTruncated = arr.size() > MAX_COLLECTION_ELEMENTS;
        int scanLimit = Math.min(arr.size(), MAX_COLLECTION_ELEMENTS);
        List<RecipeIngredientSpec> usableChildren = new ArrayList<>();
        List<RecipeIngredientSpec> customChildren = new ArrayList<>();

        for (int i = 0; i < scanLimit; i++) {
            RecipeIngredientSpec child = parseItemOrTagIngredientInternal(
                    arr.get(i), slotIndex, registriesOrNull, displayNameById, depth + 1, count);
            if (child == null || RecipeIngredientSpec.KIND_EMPTY.equals(child.kind())) {
                continue;
            }
            if (child.customOrUnsupported()
                    || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(child.kind())) {
                customChildren.add(child);
            } else {
                usableChildren.add(child);
            }
        }

        if (usableChildren.isEmpty()) {
            if (customChildren.isEmpty()) {
                return emptyIngredientSpec(slotIndex);
            }
            RecipeIngredientSpec firstCustom = customChildren.get(0);
            String reason = firstCustom.unsupportedReason().isEmpty()
                    ? "custom_compound_unextractable"
                    : firstCustom.unsupportedReason();
            return RecipeIngredientSpec.unsupported(slotIndex, reason, sourceLabel);
        }

        if (usableChildren.size() == 1) {
            RecipeIngredientSpec sole = usableChildren.get(0);
            if (collectionTruncated) {
                return withTruncationFlag(sole, count);
            }
            return withCount(sole, count);
        }

        List<IngredientAlternative> combined = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        boolean altTruncated = collectionTruncated;
        String firstTagId = null;

        for (RecipeIngredientSpec child : usableChildren) {
            if (firstTagId == null && RecipeIngredientSpec.KIND_TAG.equals(child.kind())) {
                firstTagId = child.tagId();
            }
            for (IngredientAlternative alt : child.alternatives()) {
                String dedupKey = alt.itemId() + "|" + alt.requiredComponents();
                if (seen.add(dedupKey)) {
                    if (combined.size() < MAX_EXACT_ALTERNATIVES) {
                        combined.add(alt);
                    } else {
                        altTruncated = true;
                        break;
                    }
                }
            }
            if (altTruncated && combined.size() >= MAX_EXACT_ALTERNATIVES) {
                break;
            }
        }

        if (combined.isEmpty() && firstTagId != null) {
            return new RecipeIngredientSpec(
                    slotIndex,
                    RecipeIngredientSpec.KIND_TAG,
                    firstTagId,
                    List.of(),
                    count,
                    altTruncated,
                    altTruncated ? "alternatives_truncated" : "",
                    "#" + firstTagId);
        }
        if (combined.isEmpty()) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "empty_or_unextractable_compound", sourceLabel);
        }
        String kind = combined.size() == 1
                ? RecipeIngredientSpec.KIND_ITEM
                : RecipeIngredientSpec.KIND_ALTERNATIVES;
        String summary = buildSummaryFromAlternatives(combined);
        return new RecipeIngredientSpec(
                slotIndex,
                kind,
                null,
                combined,
                count,
                altTruncated,
                altTruncated ? "alternatives_truncated" : "",
                summary);
    }

    private static RecipeIngredientSpec parseDataComponentIngredientJson(
            JsonObject obj,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            int count) {
        Map<String, Object> reqComponents = parseComponentsJson(obj.get("components"));
        JsonElement itemsEl = obj.get("items");
        if (itemsEl == null || itemsEl.isJsonNull()) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "malformed_data_component_ingredient", "neoforge:components");
        }

        if (itemsEl.isJsonPrimitive() && itemsEl.getAsJsonPrimitive().isString()) {
            String raw = itemsEl.getAsString().trim();
            if (raw.startsWith("#")) {
                String normTag = ItemIdentity.normalizeTagId(raw);
                if (normTag.isEmpty() || ResourceLocation.tryParse(normTag) == null) {
                    return RecipeIngredientSpec.unsupported(slotIndex, "malformed_tag_id", raw);
                }
                List<IngredientAlternative> tagAlts =
                        resolveItemTagAlternatives(normTag, registriesOrNull, displayNameById);
                List<IngredientAlternative> withComp = attachComponents(tagAlts, reqComponents);
                return new RecipeIngredientSpec(
                        slotIndex,
                        RecipeIngredientSpec.KIND_TAG,
                        normTag,
                        withComp,
                        count,
                        false,
                        "",
                        "#" + normTag + (reqComponents.isEmpty() ? "" : "[components]"));
            }
            String itemId = raw.toLowerCase(Locale.ROOT);
            if (itemId.isEmpty()
                    || "minecraft:air".equals(itemId)
                    || ResourceLocation.tryParse(itemId) == null) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_item_id", raw);
            }
            String displayName = resolveDisplayName(itemId, null, registriesOrNull, displayNameById);
            IngredientAlternative alt = new IngredientAlternative(itemId, displayName, reqComponents);
            return new RecipeIngredientSpec(
                    slotIndex,
                    RecipeIngredientSpec.KIND_ITEM,
                    null,
                    List.of(alt),
                    count,
                    false,
                    "",
                    itemId + (reqComponents.isEmpty() ? "" : "[components]"));
        }

        if (itemsEl.isJsonArray()) {
            JsonArray arr = itemsEl.getAsJsonArray();
            boolean truncated = arr.size() > MAX_COLLECTION_ELEMENTS;
            int limit = Math.min(arr.size(), MAX_COLLECTION_ELEMENTS);
            List<IngredientAlternative> alts = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < limit; i++) {
                JsonElement child = arr.get(i);
                if (child == null || !child.isJsonPrimitive() || !child.getAsJsonPrimitive().isString()) {
                    continue;
                }
                String itemId = child.getAsString().trim().toLowerCase(Locale.ROOT);
                if (itemId.isEmpty()
                        || "minecraft:air".equals(itemId)
                        || ResourceLocation.tryParse(itemId) == null) {
                    continue;
                }
                if (seen.add(itemId)) {
                    String displayName = resolveDisplayName(itemId, null, registriesOrNull, displayNameById);
                    alts.add(new IngredientAlternative(itemId, displayName, reqComponents));
                }
            }
            if (alts.isEmpty()) {
                return RecipeIngredientSpec.unsupported(
                        slotIndex, "malformed_data_component_ingredient", "neoforge:components");
            }
            String kind = alts.size() == 1
                    ? RecipeIngredientSpec.KIND_ITEM
                    : RecipeIngredientSpec.KIND_ALTERNATIVES;
            String summary = alts.size() == 1
                    ? alts.get(0).itemId() + (reqComponents.isEmpty() ? "" : "[components]")
                    : buildSummaryFromAlternatives(alts);
            return new RecipeIngredientSpec(
                    slotIndex,
                    kind,
                    null,
                    alts,
                    count,
                    truncated,
                    truncated ? "alternatives_truncated" : "",
                    summary);
        }

        return RecipeIngredientSpec.unsupported(
                slotIndex, "malformed_data_component_ingredient", "neoforge:components");
    }

    private static RecipeIngredientSpec parseDifferenceIngredientJson(
            JsonObject obj,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            int depth,
            int count) {
        if (!obj.has("base") || !obj.has("subtracted")) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "malformed_difference_ingredient", "neoforge:difference");
        }
        RecipeIngredientSpec base = parseItemOrTagIngredientInternal(
                obj.get("base"), slotIndex, registriesOrNull, displayNameById, depth + 1, count);
        RecipeIngredientSpec sub = parseItemOrTagIngredientInternal(
                obj.get("subtracted"), slotIndex, registriesOrNull, displayNameById, depth + 1, 1);
        if (base.customOrUnsupported() || RecipeIngredientSpec.KIND_EMPTY.equals(base.kind())) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex,
                    base.unsupportedReason().isEmpty() ? "empty_difference_base" : base.unsupportedReason(),
                    "neoforge:difference");
        }
        if (base.alternatives().isEmpty() && RecipeIngredientSpec.KIND_TAG.equals(base.kind())) {
            return new RecipeIngredientSpec(
                    slotIndex,
                    RecipeIngredientSpec.KIND_TAG,
                    base.tagId(),
                    List.of(),
                    count,
                    false,
                    "",
                    "#" + base.tagId() + " (difference)");
        }
        Set<String> excluded = new LinkedHashSet<>();
        for (IngredientAlternative alt : sub.alternatives()) {
            excluded.add(alt.itemId() + "|" + alt.requiredComponents());
        }
        List<IngredientAlternative> remaining = new ArrayList<>();
        for (IngredientAlternative alt : base.alternatives()) {
            if (!excluded.contains(alt.itemId() + "|" + alt.requiredComponents())) {
                remaining.add(alt);
            }
        }
        if (remaining.isEmpty()) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "empty_difference_ingredient", "neoforge:difference");
        }
        String kind = remaining.size() == 1
                ? RecipeIngredientSpec.KIND_ITEM
                : RecipeIngredientSpec.KIND_ALTERNATIVES;
        return new RecipeIngredientSpec(
                slotIndex,
                kind,
                null,
                remaining,
                count,
                false,
                "",
                buildSummaryFromAlternatives(remaining));
    }

    private static RecipeIngredientSpec parseIntersectionIngredientJson(
            JsonObject obj,
            int slotIndex,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            int depth,
            int count) {
        JsonElement childrenEl = obj.get("children");
        if (childrenEl == null || !childrenEl.isJsonArray()) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "malformed_intersection_ingredient", "neoforge:intersection");
        }
        JsonArray arr = childrenEl.getAsJsonArray();
        if (arr.isEmpty()) {
            return emptyIngredientSpec(slotIndex);
        }
        boolean truncated = arr.size() > MAX_COLLECTION_ELEMENTS;
        int limit = Math.min(arr.size(), MAX_COLLECTION_ELEMENTS);
        Map<String, IngredientAlternative> intersection = null;
        for (int i = 0; i < limit; i++) {
            RecipeIngredientSpec child = parseItemOrTagIngredientInternal(
                    arr.get(i), slotIndex, registriesOrNull, displayNameById, depth + 1, count);
            if (child.customOrUnsupported() || child.alternatives().isEmpty()) {
                return RecipeIngredientSpec.unsupported(
                        slotIndex,
                        child.unsupportedReason().isEmpty()
                                ? "unresolvable_intersection_child"
                                : child.unsupportedReason(),
                        "neoforge:intersection");
            }
            Map<String, IngredientAlternative> childMap = new LinkedHashMap<>();
            for (IngredientAlternative alt : child.alternatives()) {
                childMap.put(alt.itemId() + "|" + alt.requiredComponents(), alt);
            }
            if (intersection == null) {
                intersection = childMap;
            } else {
                intersection.keySet().retainAll(childMap.keySet());
            }
        }
        if (intersection == null || intersection.isEmpty()) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "empty_intersection_ingredient", "neoforge:intersection");
        }
        List<IngredientAlternative> merged = List.copyOf(intersection.values());
        String kind = merged.size() == 1
                ? RecipeIngredientSpec.KIND_ITEM
                : RecipeIngredientSpec.KIND_ALTERNATIVES;
        return new RecipeIngredientSpec(
                slotIndex,
                kind,
                null,
                merged,
                count,
                truncated,
                truncated ? "alternatives_truncated" : "",
                buildSummaryFromAlternatives(merged));
    }

    public static RecipeOutputSpec parseItemOutputJson(
            JsonElement element,
            Map<String, String> displayNameById,
            Double chanceOverride,
            String probabilityKindOverride) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (element.isJsonPrimitive()) {
            JsonPrimitive prim = element.getAsJsonPrimitive();
            if (!prim.isString()) {
                return null;
            }
            String itemId = prim.getAsString().trim().toLowerCase(Locale.ROOT);
            if (!isValidNonAirItemId(itemId)) {
                return null;
            }
            double chance = normalizeChance(chanceOverride != null ? chanceOverride : 1.0d);
            String probKind = resolveProbabilityKind(probabilityKindOverride, chance);
            String displayName = resolveDisplayName(itemId, null, null, displayNameById);
            return new RecipeOutputSpec(
                    itemId,
                    displayName,
                    1,
                    Map.of(),
                    false,
                    RecipeOutputSpec.RESOURCE_ITEM,
                    1L,
                    RecipeIngredientSpec.UNIT_ITEM,
                    chance,
                    probKind);
        }
        if (!element.isJsonObject()) {
            return null;
        }

        JsonObject outerObj = element.getAsJsonObject();
        JsonObject itemObj = outerObj;
        if (outerObj.has("item") && outerObj.get("item").isJsonObject()) {
            itemObj = outerObj.getAsJsonObject("item");
        }

        // Guard against fluid/chemical entries being misclassified as ITEM outputs.
        if (itemObj.has("fluid")
                || itemObj.has("fluid_id")
                || itemObj.has("chemical")
                || (itemObj.has("amount") && !itemObj.has("count"))) {
            return null;
        }

        String rawId = safeJsonString(itemObj, "id", "");
        if (rawId.isBlank()) {
            rawId = safeJsonString(itemObj, "item", "");
        }
        String itemId = rawId.trim().toLowerCase(Locale.ROOT);
        if (!isValidNonAirItemId(itemId)) {
            return null;
        }

        int count = 1;
        if (itemObj.has("count")) {
            Integer parsedCount = parsePositiveCountStrict(itemObj.get("count"));
            if (parsedCount == null) {
                return null;
            }
            count = Math.min(999, parsedCount);
        }

        JsonElement compEl = itemObj.has("components")
                ? itemObj.get("components")
                : outerObj.get("components");
        Map<String, Object> components = parseComponentsJson(compEl);

        double rawChance = 1.0d;
        if (chanceOverride != null) {
            rawChance = chanceOverride;
        } else if (outerObj.has("chance")) {
            rawChance = safeJsonDouble(outerObj.get("chance"), 1.0d);
        } else if (itemObj.has("chance")) {
            rawChance = safeJsonDouble(itemObj.get("chance"), 1.0d);
        }
        double chance = normalizeChance(rawChance);
        String probKind = resolveProbabilityKind(probabilityKindOverride, chance);
        String displayName = resolveDisplayName(itemId, null, null, displayNameById);
        return new RecipeOutputSpec(
                itemId,
                displayName,
                count,
                components,
                false,
                RecipeOutputSpec.RESOURCE_ITEM,
                count,
                RecipeIngredientSpec.UNIT_ITEM,
                chance,
                probKind);
    }

    public static Map<String, Object> parseComponentsJson(JsonElement componentsElement) {
        if (componentsElement == null || componentsElement.isJsonNull() || !componentsElement.isJsonObject()) {
            return Map.of();
        }
        Object parsed = parseComponentValueBounded(componentsElement, 0);
        if (!(parsed instanceof Map<?, ?> map) || map.isEmpty()) {
            return Map.of();
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> typed = (Map<String, Object>) map;
        return typed;
    }

    private static Object parseComponentValueBounded(JsonElement el, int depth) {
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (depth > MAX_JSON_DEPTH) {
            return "[truncated_depth]";
        }
        if (el.isJsonPrimitive()) {
            JsonPrimitive prim = el.getAsJsonPrimitive();
            if (prim.isBoolean()) {
                return prim.getAsBoolean();
            }
            if (prim.isNumber()) {
                return parseJsonNumber(prim);
            }
            if (prim.isString()) {
                return SnapshotCapture.sanitizeUntrustedInline(prim.getAsString(), 240);
            }
            return null;
        }
        if (el.isJsonArray()) {
            if (depth >= MAX_JSON_DEPTH) {
                return "[truncated_depth]";
            }
            JsonArray arr = el.getAsJsonArray();
            int limit = Math.min(arr.size(), MAX_COLLECTION_ELEMENTS);
            List<Object> list = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                Object item = parseComponentValueBounded(arr.get(i), depth + 1);
                if (item != null) {
                    list.add(item);
                }
            }
            return Collections.unmodifiableList(list);
        }
        if (el.isJsonObject()) {
            JsonObject obj = el.getAsJsonObject();
            if (depth >= MAX_JSON_DEPTH) {
                return obj.isEmpty() ? Map.of() : "[truncated_depth]";
            }
            Map<String, Object> map = new LinkedHashMap<>(Math.min(obj.size(), MAX_COLLECTION_ELEMENTS));
            int count = 0;
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                if (count >= MAX_COLLECTION_ELEMENTS) {
                    map.put("_truncated_collection", true);
                    break;
                }
                if (entry.getKey() == null) {
                    continue;
                }
                String safeKey = SnapshotCapture.sanitizeUntrustedInline(entry.getKey(), 120);
                if (safeKey.isEmpty()) {
                    continue;
                }
                Object val = parseComponentValueBounded(entry.getValue(), depth + 1);
                if (val != null) {
                    map.put(safeKey, val);
                    count++;
                }
            }
            return Collections.unmodifiableMap(map);
        }
        return null;
    }

    public static RecipeIngredientSpec extractRuntimeIngredientSpec(
            Ingredient ingredient, int slotIndex, Map<String, String> displayNameById) {
        return extractRuntimeIngredientSpec(
                ingredient, slotIndex, displayNameById, MAX_EXACT_ALTERNATIVES);
    }

    public static RecipeIngredientSpec extractRuntimeIngredientSpec(
            Ingredient ingredient,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives) {
        return extractRuntimeIngredientInternal(
                ingredient, slotIndex, displayNameById, maxExactAlternatives, 0);
    }

    public static RecipeIngredientSpec extractRuntimeSizedIngredientSpec(
            SizedIngredient sized,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives) {
        if (sized == null) {
            return emptyIngredientSpec(Math.max(0, slotIndex));
        }
        RecipeIngredientSpec base = extractRuntimeIngredientSpec(
                sized.ingredient(), slotIndex, displayNameById, maxExactAlternatives);
        if (RecipeIngredientSpec.KIND_EMPTY.equals(base.kind())) {
            return base;
        }
        return withCount(base, Math.max(1, Math.min(999, sized.count())));
    }

    private static RecipeIngredientSpec extractRuntimeIngredientInternal(
            Ingredient ingredient,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives,
            int depth) {
        int safeSlot = Math.max(0, slotIndex);
        if (depth > MAX_JSON_DEPTH) {
            return RecipeIngredientSpec.unsupported(
                    safeSlot, "ingredient_depth_exceeded", "depth>" + MAX_JSON_DEPTH);
        }
        if (ingredient == null) {
            return emptyIngredientSpec(safeSlot);
        }
        try {
            if (ingredient.isEmpty()) {
                return emptyIngredientSpec(safeSlot);
            }
        } catch (Throwable ex) {
            return RecipeIngredientSpec.unsupported(
                    safeSlot, "ingredient_access_error", sanitizeThrowable(ex));
        }

        int effectiveMax = Math.max(1, maxExactAlternatives);
        if (ingredient.isCustom()) {
            return extractCustomRuntimeIngredientSpec(
                    ingredient, safeSlot, displayNameById, effectiveMax, depth);
        }

        Ingredient.Value[] values = null;
        try {
            values = ingredient.getValues();
        } catch (Throwable ignored) {
            values = null;
        }

        if (values != null && values.length == 1 && values[0] instanceof Ingredient.TagValue tagVal) {
            String tagId = ItemIdentity.normalizeTagId(tagVal.tag().location().toString());
            RecipeCaptureContext ctx = RecipeCaptureContext.current();
            if (ctx != null) {
                ctx.recordConsultedItemTag(tagId);
            }
            List<IngredientAlternative> alts =
                    resolveTagAlternatives(tagVal.tag(), displayNameById);
            return RecipeIngredientSpec.tag(safeSlot, tagId, alts, 1);
        }

        if (values != null) {
            RecipeCaptureContext ctx = RecipeCaptureContext.current();
            if (ctx != null) {
                for (Ingredient.Value v : values) {
                    if (v instanceof Ingredient.TagValue tv) {
                        ctx.recordConsultedItemTag(ItemIdentity.normalizeTagId(tv.tag().location().toString()));
                    } else if (!(v instanceof Ingredient.ItemValue)) {
                        ctx.recordConsultedUncacheableDynamicSource();
                    }
                }
            }
        } else {
            RecipeCaptureContext ctx = RecipeCaptureContext.current();
            if (ctx != null) {
                ctx.recordConsultedUncacheableDynamicSource();
            }
        }

        boolean[] truncatedOut = new boolean[1];
        List<IngredientAlternative> alternatives =
                extractAlternativesFromIngredient(ingredient, displayNameById, effectiveMax, truncatedOut);
        if (alternatives.isEmpty()) {
            return RecipeIngredientSpec.unsupported(
                    safeSlot,
                    "empty_or_unextractable_ingredient",
                    safeValueLabel(values));
        }
        if (truncatedOut[0]) {
            return new RecipeIngredientSpec(
                    safeSlot,
                    RecipeIngredientSpec.KIND_ALTERNATIVES,
                    null,
                    alternatives,
                    1,
                    true,
                    "alternatives_truncated",
                    buildSummaryFromValuesOrAlts(values, alternatives));
        }
        if (alternatives.size() == 1 && (values == null || values.length <= 1)) {
            IngredientAlternative sole = alternatives.get(0);
            if (sole.requiredComponents().isEmpty()) {
                return RecipeIngredientSpec.item(safeSlot, sole.itemId(), sole.displayName(), 1);
            }
            return new RecipeIngredientSpec(
                    safeSlot,
                    RecipeIngredientSpec.KIND_ITEM,
                    null,
                    alternatives,
                    1,
                    false,
                    "",
                    sole.itemId() + "[components]");
        }
        return new RecipeIngredientSpec(
                safeSlot,
                RecipeIngredientSpec.KIND_ALTERNATIVES,
                null,
                alternatives,
                1,
                false,
                "",
                buildSummaryFromValuesOrAlts(values, alternatives));
    }

    private static RecipeIngredientSpec extractCustomRuntimeIngredientSpec(
            Ingredient ingredient,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives,
            int depth) {
        ICustomIngredient custom;
        try {
            custom = ingredient.getCustomIngredient();
        } catch (Throwable ex) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "custom_ingredient_access_error", sanitizeThrowable(ex));
        }
        if (custom == null) {
            return RecipeIngredientSpec.unsupported(slotIndex, "custom_ingredient_null", "custom");
        }

        String customClass = custom.getClass().getName();
        String lowerClass = customClass.toLowerCase(Locale.ROOT);
        String customLabel = resolveCustomIngredientLabel(custom);

        if (custom instanceof CompoundIngredient compound) {
            List<Ingredient> children = compound.children();
            if (children == null || children.isEmpty()) {
                return emptyIngredientSpec(slotIndex);
            }
            if (children.size() == 1) {
                return extractRuntimeIngredientInternal(
                        children.get(0), slotIndex, displayNameById, maxExactAlternatives, depth + 1);
            }
            boolean truncated = children.size() > MAX_COLLECTION_ELEMENTS;
            int scanLimit = Math.min(children.size(), MAX_COLLECTION_ELEMENTS);
            List<RecipeIngredientSpec> usable = new ArrayList<>();
            List<RecipeIngredientSpec> unsupported = new ArrayList<>();

            for (int i = 0; i < scanLimit; i++) {
                RecipeIngredientSpec childSpec = extractRuntimeIngredientInternal(
                        children.get(i), slotIndex, displayNameById, maxExactAlternatives, depth + 1);
                if (RecipeIngredientSpec.KIND_EMPTY.equals(childSpec.kind())) {
                    continue;
                }
                if (childSpec.customOrUnsupported()
                        || RecipeIngredientSpec.KIND_CUSTOM_UNSUPPORTED.equals(childSpec.kind())) {
                    unsupported.add(childSpec);
                } else {
                    usable.add(childSpec);
                }
            }

            if (usable.isEmpty()) {
                if (unsupported.isEmpty()) {
                    return emptyIngredientSpec(slotIndex);
                }
                RecipeIngredientSpec firstBad = unsupported.get(0);
                return RecipeIngredientSpec.unsupported(
                        slotIndex,
                        firstBad.unsupportedReason(),
                        "compound:" + firstBad.rawSummary());
            }

            // Preserve usable child(ren) even when sibling predicates (e.g. FD ItemAbilityIngredient) are custom.
            if (usable.size() == 1) {
                RecipeIngredientSpec sole = usable.get(0);
                return truncated ? withTruncationFlag(sole, sole.count()) : sole;
            }

            List<IngredientAlternative> combined = new ArrayList<>();
            Set<String> dedup = new LinkedHashSet<>();
            String firstTagId = null;
            for (RecipeIngredientSpec spec : usable) {
                if (firstTagId == null && RecipeIngredientSpec.KIND_TAG.equals(spec.kind())) {
                    firstTagId = spec.tagId();
                }
                for (IngredientAlternative alt : spec.alternatives()) {
                    String key = alt.itemId() + "|" + alt.requiredComponents();
                    if (dedup.add(key)) {
                        if (combined.size() < maxExactAlternatives) {
                            combined.add(alt);
                        } else {
                            truncated = true;
                            break;
                        }
                    }
                }
                if (truncated && combined.size() >= maxExactAlternatives) {
                    break;
                }
            }
            if (combined.isEmpty() && firstTagId != null) {
                return RecipeIngredientSpec.tag(slotIndex, firstTagId, List.of(), 1);
            }
            if (!combined.isEmpty()) {
                String kind = combined.size() == 1
                        ? RecipeIngredientSpec.KIND_ITEM
                        : RecipeIngredientSpec.KIND_ALTERNATIVES;
                return new RecipeIngredientSpec(
                        slotIndex,
                        kind,
                        null,
                        combined,
                        1,
                        truncated,
                        truncated ? "alternatives_truncated" : "",
                        buildSummaryFromAlternatives(combined));
            }
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "empty_or_unextractable_compound", customLabel);
        }

        if (custom instanceof BlockTagIngredient blockTag) {
            ResourceLocation tagLoc = blockTag.getTag().location();
            String tagId = ItemIdentity.normalizeTagId(tagLoc.toString());
            RecipeCaptureContext ctx = RecipeCaptureContext.current();
            if (ctx != null) {
                ctx.recordConsultedBlockTag(tagId);
            }
            boolean cacheable = ctx != null && ctx.isTrustedDisplayNameMap(displayNameById);
            if (cacheable) {
                List<IngredientAlternative> cached = ctx.getRuntimeBlockTagAlts(tagLoc);
                if (cached != null) {
                    ctx.recordTagAlternativeCacheHit();
                    return RecipeIngredientSpec.tag(slotIndex, tagId, cached, 1);
                }
                ctx.recordTagAlternativeRegistryScan();
            }
            List<IngredientAlternative> alts = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            try {
                for (Holder<Block> holder : BuiltInRegistries.BLOCK.getTagOrEmpty(blockTag.getTag())) {
                    ItemStack stack = new ItemStack(holder.value());
                    if (stack.isEmpty()) {
                        continue;
                    }
                    ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    if (key == null) {
                        continue;
                    }
                    String itemId = key.toString().toLowerCase(Locale.ROOT);
                    if (!"minecraft:air".equals(itemId) && seen.add(itemId)) {
                        String displayName = resolveDisplayName(itemId, stack, null, displayNameById);
                        alts.add(IngredientAlternative.of(itemId, displayName));
                        if (alts.size() >= MAX_TAG_DISPLAY_ALTERNATIVES) {
                            break;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Keep empty alternatives if unbound.
            }
            List<IngredientAlternative> frozen = List.copyOf(alts);
            if (cacheable) {
                ctx.putRuntimeBlockTagAlts(tagLoc, frozen);
            }
            return RecipeIngredientSpec.tag(slotIndex, tagId, frozen, 1);
        }

        boolean isKnownSafeCustom = custom instanceof DataComponentIngredient
                || custom instanceof DifferenceIngredient
                || custom instanceof IntersectionIngredient
                || customClass.startsWith("net.neoforged.neoforge.common.crafting.");
        boolean impliesUnsupportedMechanic = lowerClass.contains("fluid")
                || lowerClass.contains("gas")
                || lowerClass.contains("chemical")
                || lowerClass.contains("energy");

        RecipeCaptureContext customCtx = RecipeCaptureContext.current();
        if (customCtx != null) {
            customCtx.recordConsultedUncacheableDynamicSource();
        }

        boolean[] truncatedOut = new boolean[1];
        List<IngredientAlternative> alternatives = extractAlternativesFromIngredient(
                ingredient, displayNameById, maxExactAlternatives, truncatedOut);
        if (!alternatives.isEmpty() && !impliesUnsupportedMechanic) {
            if (truncatedOut[0]) {
                return new RecipeIngredientSpec(
                        slotIndex,
                        RecipeIngredientSpec.KIND_ALTERNATIVES,
                        null,
                        alternatives,
                        1,
                        true,
                        "alternatives_truncated",
                        buildSummaryFromAlternatives(alternatives));
            }
            if (isKnownSafeCustom) {
                String kind = alternatives.size() == 1
                        ? RecipeIngredientSpec.KIND_ITEM
                        : RecipeIngredientSpec.KIND_ALTERNATIVES;
                String summary = alternatives.size() == 1
                        ? alternatives.get(0).itemId()
                                + (alternatives.get(0).requiredComponents().isEmpty() ? "" : "[components]")
                        : buildSummaryFromAlternatives(alternatives);
                return new RecipeIngredientSpec(
                        slotIndex, kind, null, alternatives, 1, false, "", summary);
            }
            return new RecipeIngredientSpec(
                    slotIndex,
                    alternatives.size() == 1
                            ? RecipeIngredientSpec.KIND_ITEM
                            : RecipeIngredientSpec.KIND_ALTERNATIVES,
                    null,
                    alternatives,
                    1,
                    true,
                    "custom_ingredient:" + customLabel,
                    buildSummaryFromAlternatives(alternatives));
        }

        String reason = impliesUnsupportedMechanic
                ? "custom_ingredient_non_item_mechanic:" + customLabel
                : "custom_ingredient_unextractable:" + customLabel;
        return RecipeIngredientSpec.unsupported(slotIndex, reason, customLabel);
    }

    public static List<RecipeOutputSpec> extractRuntimeResultOutputs(
            Recipe<?> recipe,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            String fallbackLabel) {
        String safeFallback = (fallbackLabel == null || fallbackLabel.isBlank())
                ? "dynamic"
                : fallbackLabel.trim().toLowerCase(Locale.ROOT);
        if (recipe == null) {
            return List.of(RecipeOutputSpec.dynamicOutput(safeFallback));
        }
        ItemStack result;
        try {
            result = recipe.getResultItem(registriesOrNull);
        } catch (Throwable ignored) {
            result = ItemStack.EMPTY;
        }
        if (result == null || result.isEmpty()) {
            return List.of(RecipeOutputSpec.dynamicOutput(safeFallback));
        }
        ResourceLocation outKey;
        try {
            outKey = BuiltInRegistries.ITEM.getKey(result.getItem());
        } catch (Throwable ignored) {
            outKey = null;
        }
        if (outKey == null || "minecraft:air".equals(outKey.toString())) {
            return List.of(RecipeOutputSpec.dynamicOutput(safeFallback));
        }
        String outId = outKey.toString().toLowerCase(Locale.ROOT);
        String outName = resolveDisplayName(outId, result, registriesOrNull, displayNameById);
        Map<String, Object> components;
        try {
            components = summarizeStackComponentsFast(result);
        } catch (Throwable ignored) {
            components = Map.of();
        }
        int count = Math.max(1, Math.min(999, result.getCount()));
        return List.of(new RecipeOutputSpec(
                outId,
                outName,
                count,
                components,
                false,
                RecipeOutputSpec.RESOURCE_ITEM,
                count,
                RecipeIngredientSpec.UNIT_ITEM,
                1.0d,
                RecipeOutputSpec.PROB_GUARANTEED));
    }

    public static String safeJsonString(JsonObject obj, String field, String fallback) {
        if (obj == null || field == null || !obj.has(field)) {
            return fallback;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return fallback;
        }
        return el.getAsString();
    }

    public static int memoizedEnvelopeCount() {
        return MEMO_CACHE.size();
    }

    static void clearMemoCacheForTesting() {
        MEMO_CACHE.clear();
        OPS_CACHE.clear();
    }

    /**
     * Fast path for recipe stack component extraction: skips allocating a default {@link ItemStack}
     * inside {@link SnapshotCapture#summarizeStackComponentsForRecipe(ItemStack)} whenever the
     * stack's component patch is empty (guaranteed identical to {@code new ItemStack(item)}).
     */
    public static Map<String, Object> summarizeStackComponentsFast(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Map.of();
        }
        try {
            if (stack.isComponentsPatchEmpty()) {
                RecipeCaptureContext ctx = RecipeCaptureContext.current();
                if (ctx != null) {
                    ctx.recordPlainStackFastPathHit();
                }
                return Map.of();
            }
        } catch (Throwable ignored) {
            // Fall through defensively on exotic modded stacks.
        }
        return SnapshotCapture.summarizeStackComponentsForRecipe(stack);
    }

    private static List<IngredientAlternative> resolveItemTagAlternatives(
            String normTag,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (registriesOrNull == null || normTag == null || normTag.isEmpty()) {
            return List.of();
        }
        RecipeCaptureContext ctx = RecipeCaptureContext.current();
        if (ctx != null) {
            ctx.recordConsultedItemTag(normTag);
        }
        boolean cacheable = ctx != null
                && registriesOrNull == ctx.registries()
                && ctx.isTrustedDisplayNameMap(displayNameById);
        if (cacheable) {
            List<IngredientAlternative> cached = ctx.getJsonItemTagAlts(normTag);
            if (cached != null) {
                ctx.recordTagAlternativeCacheHit();
                return cached;
            }
            ctx.recordTagAlternativeRegistryScan();
        }
        List<IngredientAlternative> resolved = resolveRegistryTagAlternatives(
                normTag,
                Registries.ITEM,
                BuiltInRegistries.ITEM,
                registriesOrNull,
                item -> item,
                displayNameById);
        if (cacheable) {
            ctx.putJsonItemTagAlts(normTag, resolved);
        }
        return resolved;
    }

    private static List<IngredientAlternative> resolveBlockTagAlternatives(
            String normTag,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (registriesOrNull == null || normTag == null || normTag.isEmpty()) {
            return List.of();
        }
        RecipeCaptureContext ctx = RecipeCaptureContext.current();
        if (ctx != null) {
            ctx.recordConsultedBlockTag(normTag);
        }
        boolean cacheable = ctx != null
                && registriesOrNull == ctx.registries()
                && ctx.isTrustedDisplayNameMap(displayNameById);
        if (cacheable) {
            List<IngredientAlternative> cached = ctx.getJsonBlockTagAlts(normTag);
            if (cached != null) {
                ctx.recordTagAlternativeCacheHit();
                return cached;
            }
            ctx.recordTagAlternativeRegistryScan();
        }
        List<IngredientAlternative> resolved = resolveRegistryTagAlternatives(
                normTag,
                Registries.BLOCK,
                BuiltInRegistries.BLOCK,
                registriesOrNull,
                block -> {
                    Item item = block == null ? Items.AIR : block.asItem();
                    return item == Items.AIR ? null : item;
                },
                displayNameById);
        if (cacheable) {
            ctx.putJsonBlockTagAlts(normTag, resolved);
        }
        return resolved;
    }

    private static <T> List<IngredientAlternative> resolveRegistryTagAlternatives(
            String normTag,
            net.minecraft.resources.ResourceKey<net.minecraft.core.Registry<T>> registryKey,
            net.minecraft.core.Registry<T> builtInRegistry,
            HolderLookup.Provider registriesOrNull,
            java.util.function.Function<T, Item> toItem,
            Map<String, String> displayNameById) {
        if (registriesOrNull == null || normTag == null || normTag.isEmpty()) {
            return List.of();
        }
        ResourceLocation loc = ResourceLocation.tryParse(normTag);
        if (loc == null) {
            return List.of();
        }
        TagKey<T> tagKey = TagKey.create(registryKey, loc);
        List<IngredientAlternative> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        try {
            Optional<HolderLookup.RegistryLookup<T>> lookupOpt = registriesOrNull.lookup(registryKey);
            if (lookupOpt.isPresent()) {
                Optional<HolderSet.Named<T>> namedOpt = lookupOpt.get().get(tagKey);
                if (namedOpt.isPresent()) {
                    for (Holder<T> holder : namedOpt.get()) {
                        addTagMember(toItem.apply(holder.value()), registriesOrNull, displayNameById, out, seen);
                        if (out.size() >= MAX_TAG_DISPLAY_ALTERNATIVES) {
                            return List.copyOf(out);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall through to builtInRegistry tag lookup.
        }

        if (out.isEmpty()) {
            try {
                for (Holder<T> holder : builtInRegistry.getTagOrEmpty(tagKey)) {
                    addTagMember(toItem.apply(holder.value()), registriesOrNull, displayNameById, out, seen);
                    if (out.size() >= MAX_TAG_DISPLAY_ALTERNATIVES) {
                        break;
                    }
                }
            } catch (Throwable ignored) {
                // Safe empty fallback when unbound.
            }
        }
        return List.copyOf(out);
    }

    private static void addTagMember(
            Item item,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            List<IngredientAlternative> out,
            Set<String> seen) {
        if (item == null) {
            return;
        }
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        if (key == null) {
            return;
        }
        String itemId = key.toString().toLowerCase(Locale.ROOT);
        if ("minecraft:air".equals(itemId) || !seen.add(itemId)) {
            return;
        }
        String displayName = resolveDisplayName(itemId, null, registriesOrNull, displayNameById);
        out.add(IngredientAlternative.of(itemId, displayName));
    }

    private static List<IngredientAlternative> resolveTagAlternatives(
            TagKey<Item> tagKey, Map<String, String> displayNameById) {
        if (tagKey == null) {
            return List.of();
        }
        ResourceLocation tagLoc = tagKey.location();
        RecipeCaptureContext ctx = RecipeCaptureContext.current();
        boolean cacheable = ctx != null && tagLoc != null && ctx.isTrustedDisplayNameMap(displayNameById);
        if (cacheable) {
            List<IngredientAlternative> cached = ctx.getRuntimeItemTagAlts(tagLoc);
            if (cached != null) {
                ctx.recordTagAlternativeCacheHit();
                return cached;
            }
            ctx.recordTagAlternativeRegistryScan();
        }
        List<IngredientAlternative> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try {
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(tagKey)) {
                Item item = holder.value();
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
                if (key == null) {
                    continue;
                }
                String itemId = key.toString().toLowerCase(Locale.ROOT);
                if ("minecraft:air".equals(itemId) || !seen.add(itemId)) {
                    continue;
                }
                String displayName = resolveDisplayNameFromItem(item, null, itemId, displayNameById);
                out.add(IngredientAlternative.of(itemId, displayName));
                if (out.size() >= MAX_TAG_DISPLAY_ALTERNATIVES) {
                    break;
                }
            }
        } catch (Throwable ignored) {
            // Keep empty alternatives when tag is unbound.
        }
        List<IngredientAlternative> frozen = List.copyOf(out);
        if (cacheable) {
            ctx.putRuntimeItemTagAlts(tagLoc, frozen);
        }
        return frozen;
    }

    private static List<IngredientAlternative> extractAlternativesFromIngredient(
            Ingredient ingredient,
            Map<String, String> displayNameById,
            int maxAlternatives,
            boolean[] truncatedOut) {
        ItemStack[] stacks;
        try {
            stacks = ingredient.getItems();
        } catch (Throwable ex) {
            return List.of();
        }
        if (stacks == null || stacks.length == 0) {
            return List.of();
        }
        if (stacks.length == 1) {
            ItemStack stack = stacks[0];
            if (stack == null || stack.isEmpty() || isNeoForgeEmptyTagPlaceholder(stack)) {
                return List.of();
            }
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key == null) {
                return List.of();
            }
            String itemId = key.toString().toLowerCase(Locale.ROOT);
            if ("minecraft:air".equals(itemId)) {
                return List.of();
            }
            String displayName = resolveDisplayNameFromItem(stack.getItem(), stack, itemId, displayNameById);
            Map<String, Object> reqComponents;
            try {
                reqComponents = summarizeStackComponentsFast(stack);
            } catch (Throwable ignored) {
                reqComponents = Map.of();
            }
            if (maxAlternatives <= 0) {
                if (truncatedOut != null && truncatedOut.length > 0) {
                    truncatedOut[0] = true;
                }
                return List.of();
            }
            return List.of(new IngredientAlternative(itemId, displayName, reqComponents));
        }
        List<IngredientAlternative> out = new ArrayList<>(Math.min(stacks.length, maxAlternatives));
        Set<String> seen = new LinkedHashSet<>(Math.min(stacks.length, maxAlternatives) * 2);
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty() || isNeoForgeEmptyTagPlaceholder(stack)) {
                continue;
            }
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key == null) {
                continue;
            }
            String itemId = key.toString().toLowerCase(Locale.ROOT);
            if ("minecraft:air".equals(itemId)) {
                continue;
            }
            String displayName = resolveDisplayNameFromItem(stack.getItem(), stack, itemId, displayNameById);
            Map<String, Object> reqComponents;
            try {
                reqComponents = summarizeStackComponentsFast(stack);
            } catch (Throwable ignored) {
                reqComponents = Map.of();
            }
            String dedupKey = reqComponents.isEmpty() ? itemId : (itemId + "|" + reqComponents);
            if (seen.add(dedupKey)) {
                if (out.size() >= maxAlternatives) {
                    if (truncatedOut != null && truncatedOut.length > 0) {
                        truncatedOut[0] = true;
                    }
                    break;
                }
                out.add(new IngredientAlternative(itemId, displayName, reqComponents));
            }
        }
        return List.copyOf(out);
    }

    private static boolean isNeoForgeEmptyTagPlaceholder(ItemStack stack) {
        if (stack == null || stack.getItem() != Items.BARRIER) {
            return false;
        }
        try {
            Component customName = stack.get(DataComponents.CUSTOM_NAME);
            return customName != null && customName.getString().startsWith("Empty Tag: ");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isObjectWithinBounds(JsonObject obj, int depth) {
        if (obj == null || depth >= MAX_JSON_DEPTH || obj.size() > MAX_COLLECTION_ELEMENTS) {
            return false;
        }
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            if (entry.getKey() == null) {
                return false;
            }
            if (!isElementWithinBounds(entry.getValue(), depth + 1)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isElementWithinBounds(JsonElement el, int depth) {
        if (el == null) {
            return false;
        }
        if (el.isJsonNull() || el.isJsonPrimitive()) {
            return true;
        }
        if (el.isJsonObject()) {
            return isObjectWithinBounds(el.getAsJsonObject(), depth);
        }
        if (el.isJsonArray()) {
            if (depth >= MAX_JSON_DEPTH) {
                return false;
            }
            JsonArray arr = el.getAsJsonArray();
            int size = arr.size();
            if (size > MAX_COLLECTION_ELEMENTS) {
                return false;
            }
            for (int i = 0; i < size; i++) {
                if (!isElementWithinBounds(arr.get(i), depth + 1)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static JsonObject boundJsonObject(JsonObject obj, int depth, boolean[] truncated) {
        if (obj == null) {
            return null;
        }
        if (depth >= MAX_JSON_DEPTH) {
            if (!obj.isEmpty()) {
                truncated[0] = true;
            }
            return new JsonObject();
        }
        JsonObject out = new JsonObject();
        int count = 0;
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            if (count >= MAX_COLLECTION_ELEMENTS) {
                truncated[0] = true;
                break;
            }
            if (entry.getKey() == null) {
                continue;
            }
            out.add(entry.getKey(), boundJsonElement(entry.getValue(), depth + 1, truncated));
            count++;
        }
        return out;
    }

    private static JsonElement boundJsonElement(JsonElement el, int depth, boolean[] truncated) {
        if (el == null || el.isJsonNull()) {
            return JsonNull.INSTANCE;
        }
        if (el.isJsonPrimitive()) {
            return el;
        }
        if (el.isJsonObject()) {
            if (depth >= MAX_JSON_DEPTH) {
                if (!el.getAsJsonObject().isEmpty()) {
                    truncated[0] = true;
                }
                return JsonNull.INSTANCE;
            }
            return boundJsonObject(el.getAsJsonObject(), depth, truncated);
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            if (depth >= MAX_JSON_DEPTH) {
                if (!arr.isEmpty()) {
                    truncated[0] = true;
                }
                return JsonNull.INSTANCE;
            }
            JsonArray out = new JsonArray();
            int limit = Math.min(arr.size(), MAX_COLLECTION_ELEMENTS);
            if (arr.size() > MAX_COLLECTION_ELEMENTS) {
                truncated[0] = true;
            }
            for (int i = 0; i < limit; i++) {
                out.add(boundJsonElement(arr.get(i), depth + 1, truncated));
            }
            return out;
        }
        return JsonNull.INSTANCE;
    }

    private static RecipeIngredientSpec emptyIngredientSpec(int slotIndex) {
        return new RecipeIngredientSpec(
                slotIndex, RecipeIngredientSpec.KIND_EMPTY, null, List.of(), 1, false, "", "");
    }

    private static RecipeIngredientSpec withCount(RecipeIngredientSpec spec, int count) {
        int safeCount = Math.max(1, Math.min(999, count));
        if (spec.count() == safeCount && spec.exactAmount() == safeCount) {
            return spec;
        }
        return new RecipeIngredientSpec(
                spec.slotIndex(),
                spec.kind(),
                spec.tagId(),
                spec.alternatives(),
                safeCount,
                spec.customOrUnsupported(),
                spec.unsupportedReason(),
                spec.rawSummary(),
                safeCount,
                spec.unit(),
                spec.ingredientRole(),
                spec.perTickUsage());
    }

    private static RecipeIngredientSpec withTruncationFlag(RecipeIngredientSpec spec, int count) {
        int safeCount = Math.max(1, Math.min(999, count));
        return new RecipeIngredientSpec(
                spec.slotIndex(),
                spec.kind(),
                spec.tagId(),
                spec.alternatives(),
                safeCount,
                true,
                "alternatives_truncated",
                spec.rawSummary(),
                safeCount,
                spec.unit(),
                spec.ingredientRole(),
                spec.perTickUsage());
    }

    private static List<IngredientAlternative> attachComponents(
            List<IngredientAlternative> base, Map<String, Object> reqComponents) {
        if (base == null || base.isEmpty() || reqComponents == null || reqComponents.isEmpty()) {
            return base == null ? List.of() : base;
        }
        List<IngredientAlternative> out = new ArrayList<>(base.size());
        for (IngredientAlternative alt : base) {
            out.add(new IngredientAlternative(alt.itemId(), alt.displayName(), reqComponents));
        }
        return List.copyOf(out);
    }

    private static Integer parsePositiveCountStrict(JsonElement countEl) {
        if (countEl == null || !countEl.isJsonPrimitive() || !countEl.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            double d = countEl.getAsDouble();
            if (Double.isNaN(d) || Double.isInfinite(d) || d < 1.0d) {
                return null;
            }
            int val = countEl.getAsInt();
            return val >= 1 ? val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static double safeJsonDouble(JsonElement el, double fallback) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return fallback;
        }
        try {
            double val = el.getAsDouble();
            return (Double.isNaN(val) || Double.isInfinite(val)) ? fallback : val;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static Object parseJsonNumber(JsonPrimitive prim) {
        String raw = prim.getAsString();
        if (raw != null && !raw.contains(".") && !raw.contains("e") && !raw.contains("E")) {
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException ignored) {
                // Fall through to double.
            }
        }
        try {
            double d = prim.getAsDouble();
            if (Double.isFinite(d)) {
                return d;
            }
        } catch (Throwable ignored) {
            // Fall through to sanitized string.
        }
        return SnapshotCapture.sanitizeUntrustedInline(raw, 64);
    }

    private static double normalizeChance(double rawChance) {
        if (Double.isNaN(rawChance) || Double.isInfinite(rawChance)) {
            return 1.0d;
        }
        return Math.max(0.0d, Math.min(1.0d, rawChance));
    }

    private static String resolveProbabilityKind(String override, double chance) {
        if (override != null && !override.isBlank()) {
            return override.trim().toUpperCase(Locale.ROOT);
        }
        return chance >= 0.9999d ? RecipeOutputSpec.PROB_GUARANTEED : RecipeOutputSpec.PROB_CHANCE;
    }

    private static boolean isValidNonAirItemId(String itemId) {
        if (itemId == null || itemId.isBlank() || "minecraft:air".equals(itemId)) {
            return false;
        }
        return ResourceLocation.tryParse(itemId) != null;
    }

    private static String resolveDisplayName(
            String itemId,
            ItemStack stackOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (displayNameById != null) {
            String mapped = displayNameById.get(itemId);
            if (mapped != null && !mapped.isBlank()) {
                RecipeCaptureContext ctx = RecipeCaptureContext.current();
                if (ctx != null && ctx.isTrustedDisplayNameMap(displayNameById)) {
                    ctx.recordTrustedDisplayNameFastHit();
                    return mapped;
                }
                return SnapshotCapture.sanitizeUntrustedInline(mapped, 200);
            }
        }
        if (stackOrNull != null && !stackOrNull.isEmpty()) {
            try {
                String clean = SnapshotCapture.sanitizeUntrustedInline(
                        stackOrNull.getHoverName().getString(), 200);
                if (!clean.isEmpty()) {
                    return clean;
                }
            } catch (Throwable ignored) {
                // Fall back to itemId.
            }
        }
        if (registriesOrNull != null) {
            try {
                ResourceLocation loc = ResourceLocation.tryParse(itemId);
                if (loc != null) {
                    Optional<Holder.Reference<Item>> holder = BuiltInRegistries.ITEM.getHolder(loc);
                    if (holder.isPresent()) {
                        Item item = holder.get().value();
                        String clean = SnapshotCapture.sanitizeUntrustedInline(
                                item.getDescription().getString(), 200);
                        if (!clean.isEmpty()) {
                            return clean;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Fall back to itemId.
            }
        }
        return itemId;
    }

    private static String resolveDisplayNameFromItem(
            Item item, ItemStack stackOrNull, String itemId, Map<String, String> displayNameById) {
        if (displayNameById != null) {
            String mapped = displayNameById.get(itemId);
            if (mapped != null && !mapped.isBlank()) {
                RecipeCaptureContext ctx = RecipeCaptureContext.current();
                if (ctx != null && ctx.isTrustedDisplayNameMap(displayNameById)) {
                    ctx.recordTrustedDisplayNameFastHit();
                    return mapped;
                }
                return SnapshotCapture.sanitizeUntrustedInline(mapped, 200);
            }
        }
        try {
            String raw = stackOrNull != null && !stackOrNull.isEmpty()
                    ? stackOrNull.getHoverName().getString()
                    : item.getDescription().getString();
            String clean = SnapshotCapture.sanitizeUntrustedInline(raw, 200);
            if (!clean.isEmpty()) {
                return clean;
            }
        } catch (Throwable ignored) {
            // Fall back to itemId.
        }
        return itemId;
    }

    private static String buildSummaryFromValuesOrAlts(
            Ingredient.Value[] values, List<IngredientAlternative> alternatives) {
        List<String> parts = new ArrayList<>();
        if (values != null) {
            for (Ingredient.Value val : values) {
                if (val instanceof Ingredient.TagValue tagVal) {
                    parts.add("#" + ItemIdentity.normalizeTagId(tagVal.tag().location().toString()));
                } else if (val instanceof Ingredient.ItemValue itemVal) {
                    ResourceLocation key = BuiltInRegistries.ITEM.getKey(itemVal.item().getItem());
                    if (key != null) {
                        parts.add(key.toString());
                    }
                }
                if (parts.size() >= 6) {
                    break;
                }
            }
        }
        if (parts.isEmpty()) {
            return buildSummaryFromAlternatives(alternatives);
        }
        String joined = String.join(" | ", parts);
        if (alternatives.size() > parts.size()) {
            joined += " (+" + (alternatives.size() - parts.size()) + " more)";
        }
        return truncate(joined, 180);
    }

    private static String buildSummaryFromAlternatives(List<IngredientAlternative> alternatives) {
        if (alternatives == null || alternatives.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>(Math.min(6, alternatives.size()));
        for (int i = 0; i < alternatives.size() && i < 6; i++) {
            parts.add(alternatives.get(i).itemId());
        }
        String joined = String.join(" | ", parts);
        if (alternatives.size() > parts.size()) {
            joined += " (+" + (alternatives.size() - parts.size()) + " more)";
        }
        return truncate(joined, 180);
    }

    private static String safeValueLabel(Ingredient.Value[] values) {
        if (values == null || values.length == 0) {
            return "empty_ingredient";
        }
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < values.length && i < 4; i++) {
            Ingredient.Value v = values[i];
            if (v instanceof Ingredient.TagValue tv) {
                parts.add("#" + ItemIdentity.normalizeTagId(tv.tag().location().toString()));
            } else if (v instanceof Ingredient.ItemValue iv) {
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(iv.item().getItem());
                parts.add(key == null ? "unknown_item" : key.toString());
            } else if (v != null) {
                parts.add(v.getClass().getSimpleName());
            }
        }
        return parts.isEmpty() ? "empty_ingredient" : truncate(String.join("|", parts), 120);
    }

    private static String resolveCustomIngredientLabel(ICustomIngredient custom) {
        try {
            var type = custom.getType();
            if (type != null) {
                ResourceLocation key = NeoForgeRegistries.INGREDIENT_TYPES.getKey(type);
                if (key != null) {
                    return key.toString().toLowerCase(Locale.ROOT);
                }
            }
        } catch (Throwable ignored) {
            // Fall through to simple class name without relying on custom.toString().
        }
        String simple = custom.getClass().getSimpleName();
        return simple.isBlank() ? "custom_ingredient" : simple;
    }

    private static String safeResolveSerializerId(Recipe<?> recipe) {
        if (recipe == null) {
            return "unknown";
        }
        try {
            var serializer = recipe.getSerializer();
            if (serializer != null) {
                ResourceLocation key = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
                if (key != null) {
                    return key.toString().toLowerCase(Locale.ROOT);
                }
            }
        } catch (Throwable ignored) {
            // Safe fallback below.
        }
        String simple = recipe.getClass().getSimpleName();
        return simple.isBlank() ? "unknown" : simple.toLowerCase(Locale.ROOT);
    }

    private static String sanitizeShortError(String msg) {
        if (msg == null || msg.isBlank()) {
            return "codec_error";
        }
        return truncate(SnapshotCapture.sanitizeUntrustedInline(msg, 120), 120);
    }

    private static String sanitizeThrowable(Throwable ex) {
        if (ex == null) {
            return "unknown_error";
        }
        String name = ex.getClass().getSimpleName();
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return name;
        }
        return truncate(name + ":" + SnapshotCapture.sanitizeUntrustedInline(msg, 80), 100);
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    private static final class IdentityBox<T> {
        private final T ref;

        IdentityBox(T ref) {
            this.ref = ref;
        }

        @Override
        public boolean equals(Object obj) {
            return this == obj || (obj instanceof IdentityBox<?> other && this.ref == other.ref);
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(ref);
        }
    }

    private static final class MemoKey {
        private final WeakReference<Recipe<?>> recipeRef;
        private final boolean registryContextIsNull;
        private final WeakReference<Object> registryContextRef;
        private final String recipeId;
        private final String serializerId;
        private final int hash;

        MemoKey(Recipe<?> recipe, Object registryContext, String recipeId, String serializerId) {
            this.recipeRef = new WeakReference<>(recipe);
            this.registryContextIsNull = registryContext == null;
            this.registryContextRef = registryContext == null ? null : new WeakReference<>(registryContext);
            this.recipeId = recipeId;
            this.serializerId = serializerId;
            int h = System.identityHashCode(recipe);
            h = 31 * h + System.identityHashCode(registryContext);
            h = 31 * h + Objects.hashCode(recipeId);
            h = 31 * h + Objects.hashCode(serializerId);
            this.hash = h;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof MemoKey other)) {
                return false;
            }
            Recipe<?> r1 = this.recipeRef.get();
            Recipe<?> r2 = other.recipeRef.get();
            if (r1 == null || r1 != r2) {
                return false;
            }
            if (this.registryContextIsNull != other.registryContextIsNull) {
                return false;
            }
            if (!this.registryContextIsNull) {
                Object c1 = this.registryContextRef.get();
                Object c2 = other.registryContextRef.get();
                if (c1 == null || c1 != c2) {
                    return false;
                }
            }
            return Objects.equals(this.recipeId, other.recipeId)
                    && Objects.equals(this.serializerId, other.serializerId);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
