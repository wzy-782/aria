package com.aria.companion.game.recipe.mods;

import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.ModRecipeSchemaInterpreter;
import com.aria.companion.game.recipe.RecipeCaptureContext;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.material.Fluid;

/**
 * Registry of optional-dependency-free mod recipe schema interpreters (Create, Mekanism,
 * Farmer's Delight) and shared bounded JSON/registry helpers.
 *
 * <p>Strictly common-safe with ZERO compile-time or runtime imports on third-party mod classes.
 */
public final class ModRecipeInterpreters {
    static final int MAX_TAG_ALTERNATIVES = 128;
    private static final ResourceLocation MEKANISM_CHEMICAL_REGISTRY_ID =
            ResourceLocation.fromNamespaceAndPath("mekanism", "chemical");

    private static final List<ModRecipeSchemaInterpreter> DEFAULT_INTERPRETERS = List.of(
            new CreateRecipeInterpreter(),
            new MekanismRecipeInterpreter(),
            new FarmersDelightRecipeInterpreter());

    private ModRecipeInterpreters() {}

    public static List<ModRecipeSchemaInterpreter> defaultInterpreters() {
        return DEFAULT_INTERPRETERS;
    }

    public static long currentCreateConfigFingerprint(RecipeCaptureContext ctx) {
        return ctx.getOrComputeCreateConfigFingerprint(ModMachineConfigProbe::captureCreateAll);
    }

    public static long currentMekanismConfigFingerprint(RecipeCaptureContext ctx) {
        return ctx.getOrComputeMekanismConfigFingerprint(ModMachineConfigProbe::captureMekanismBundle);
    }

    public static InterpretedRecipeSchema interpret(
            EncodedRecipeEnvelope envelope,
            Recipe<?> recipeOrNull,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        if (envelope == null) {
            return InterpretedRecipeSchema.unhandled();
        }
        Map<String, String> safeNames = displayNameById == null ? Map.of() : displayNameById;
        for (ModRecipeSchemaInterpreter interpreter : DEFAULT_INTERPRETERS) {
            if (interpreter.supports(envelope, recipeOrNull)) {
                InterpretedRecipeSchema result =
                        interpreter.interpret(envelope, recipeOrNull, registriesOrNull, safeNames);
                if (result != null && result.handled()) {
                    return result;
                }
            }
        }
        return InterpretedRecipeSchema.unhandled();
    }

    static String normalizeId(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    static boolean isValidNamespacedId(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(raw.trim().toLowerCase(Locale.ROOT));
        return parsed != null && !"minecraft:air".equals(parsed.toString());
    }

    static long parseStrictPositiveLong(JsonObject obj, String field) {
        if (obj == null || field == null || !obj.has(field)) {
            return -1L;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive()) {
            return -1L;
        }
        JsonPrimitive prim = el.getAsJsonPrimitive();
        if (!prim.isNumber()) {
            return -1L;
        }
        try {
            double d = prim.getAsDouble();
            if (!Double.isFinite(d) || d <= 0.0d || d > 1_000_000_000.0d) {
                return -1L;
            }
            long val = prim.getAsLong();
            return val > 0L ? val : -1L;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    static long parsePositiveLongOrDefault(JsonObject obj, String field, long fallback) {
        if (obj == null || field == null || !obj.has(field)) {
            return fallback;
        }
        return parseStrictPositiveLong(obj, field);
    }

    static Integer parseOptionalPositiveInt(JsonObject obj, String field) {
        if (obj == null || field == null || !obj.has(field)) {
            return null;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            int val = el.getAsInt();
            return val > 0 ? val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Integer parseOptionalIntStrict(JsonObject obj, String field) {
        if (obj == null || field == null || !obj.has(field)) {
            return null;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return Integer.MIN_VALUE;
        }
        try {
            return el.getAsInt();
        } catch (Throwable ignored) {
            return Integer.MIN_VALUE;
        }
    }

    static Double parseOptionalDoubleStrict(JsonObject obj, String field, double defaultVal) {
        if (obj == null || field == null || !obj.has(field)) {
            return defaultVal;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return Double.NaN;
        }
        try {
            return el.getAsDouble();
        } catch (Throwable ignored) {
            return Double.NaN;
        }
    }

    static boolean parseBooleanOrDefault(JsonObject obj, String field, boolean fallback) {
        if (obj == null || field == null || !obj.has(field)) {
            return fallback;
        }
        JsonElement el = obj.get(field);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            return el.getAsBoolean();
        }
        return fallback;
    }

    static Boolean parseRequiredBoolean(JsonObject obj, String field) {
        if (obj == null || field == null || !obj.has(field)) {
            return null;
        }
        JsonElement el = obj.get(field);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            return el.getAsBoolean();
        }
        return null;
    }

    static List<IngredientAlternative> resolveFluidAlternatives(
            String fluidOrTagId,
            boolean isTag,
            Map<String, Object> components,
            Map<String, String> displayNameById) {
        String norm = normalizeId(fluidOrTagId);
        if (norm.isEmpty()) {
            return List.of();
        }
        Map<String, Object> safeComponents = components == null ? Map.of() : components;
        if (!isTag) {
            String display = displayNameById.getOrDefault(norm, norm);
            return List.of(new IngredientAlternative(norm, display, safeComponents));
        }
        String tagPath = ItemIdentity.normalizeTagId(norm);
        ResourceLocation tagLoc = ResourceLocation.tryParse(tagPath);
        if (tagLoc == null) {
            return List.of();
        }
        RecipeCaptureContext ctx = RecipeCaptureContext.current();
        if (ctx != null) {
            ctx.recordConsultedFluidTag(tagPath);
        }
        boolean cacheable = ctx != null && safeComponents.isEmpty() && ctx.isTrustedDisplayNameMap(displayNameById);
        if (cacheable) {
            List<IngredientAlternative> cached = ctx.getFluidTagAlts(tagPath);
            if (cached != null) {
                ctx.recordTagAlternativeCacheHit();
                return cached;
            }
            ctx.recordTagAlternativeRegistryScan();
        }
        List<IngredientAlternative> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try {
            TagKey<Fluid> tagKey = TagKey.create(Registries.FLUID, tagLoc);
            for (Holder<Fluid> holder : BuiltInRegistries.FLUID.getTagOrEmpty(tagKey)) {
                ResourceLocation key = BuiltInRegistries.FLUID.getKey(holder.value());
                if (key == null) {
                    continue;
                }
                String fluidId = key.toString().toLowerCase(Locale.ROOT);
                if ("minecraft:empty".equals(fluidId) || !seen.add(fluidId)) {
                    continue;
                }
                String display = displayNameById.getOrDefault(fluidId, fluidId);
                out.add(new IngredientAlternative(fluidId, display, safeComponents));
                if (out.size() >= MAX_TAG_ALTERNATIVES) {
                    break;
                }
            }
        } catch (Throwable ignored) {
            // Unbound or absent fluid tags in isolated unit tests cleanly yield empty alternatives.
        }
        List<IngredientAlternative> frozen = List.copyOf(out);
        if (cacheable) {
            ctx.putFluidTagAlts(tagPath, frozen);
        }
        return frozen;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static List<IngredientAlternative> resolveChemicalAlternatives(
            String chemicalOrTagId,
            boolean isTag,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById) {
        String norm = normalizeId(chemicalOrTagId);
        if (norm.isEmpty()) {
            return List.of();
        }
        if (!isTag) {
            String display = displayNameById.getOrDefault(norm, norm);
            return List.of(IngredientAlternative.of(norm, display));
        }
        if (registriesOrNull == null) {
            return List.of();
        }
        String tagPath = ItemIdentity.normalizeTagId(norm);
        ResourceLocation tagLoc = ResourceLocation.tryParse(tagPath);
        if (tagLoc == null) {
            return List.of();
        }
        RecipeCaptureContext ctx = RecipeCaptureContext.current();
        if (ctx != null) {
            ctx.recordConsultedChemicalTag(tagPath);
        }
        boolean cacheable = ctx != null
                && registriesOrNull == ctx.registries()
                && ctx.isTrustedDisplayNameMap(displayNameById);
        if (cacheable) {
            List<IngredientAlternative> cached = ctx.getChemicalTagAlts(tagPath);
            if (cached != null) {
                ctx.recordTagAlternativeCacheHit();
                return cached;
            }
            ctx.recordTagAlternativeRegistryScan();
        }
        List<IngredientAlternative> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try {
            ResourceKey regKey = ResourceKey.createRegistryKey(MEKANISM_CHEMICAL_REGISTRY_ID);
            Optional<? extends HolderLookup.RegistryLookup<Object>> lookupOpt = registriesOrNull.lookup(regKey);
            if (lookupOpt.isPresent()) {
                TagKey tagKey = TagKey.create(regKey, tagLoc);
                Optional<HolderSet.Named<Object>> namedOpt = lookupOpt.get().get(tagKey);
                if (namedOpt.isPresent()) {
                    for (Holder<Object> holder : namedOpt.get()) {
                        Optional<ResourceKey<Object>> keyOpt = holder.unwrapKey();
                        if (keyOpt.isEmpty()) {
                            continue;
                        }
                        String chemId = keyOpt.get().location().toString().toLowerCase(Locale.ROOT);
                        if ("mekanism:empty".equals(chemId) || !seen.add(chemId)) {
                            continue;
                        }
                        out.add(IngredientAlternative.of(chemId, displayNameById.getOrDefault(chemId, chemId)));
                        if (out.size() >= MAX_TAG_ALTERNATIVES) {
                            break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Optional Mekanism chemical registry may be absent; keep tagId without failing.
        }
        List<IngredientAlternative> frozen = List.copyOf(out);
        if (cacheable) {
            ctx.putChemicalTagAlts(tagPath, frozen);
        }
        return frozen;
    }

    /**
     * Parses a fluid ingredient JSON exclusively under verified fluid field/serializer context.
     * Supports NeoForge {@code SizedFluidIngredient} ({@code flat}/{@code nested}), Create's
     * {@code FluidIngredientOld} ({@code fluid_stack}/{@code fluid_tag}), {@code neoforge:single},
     * {@code neoforge:tag}, {@code neoforge:components}, {@code neoforge:compound},
     * {@code neoforge:difference}, {@code neoforge:intersection}, and JSON arrays.
     */
    static RecipeIngredientSpec parseFluidIngredientJson(
            JsonElement element,
            int slotIndex,
            boolean perTickUsage,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            Set<String> mechanicsOut,
            int depth) {
        if (element == null || element.isJsonNull() || depth > BoundedRecipeCodecExtractor.MAX_JSON_DEPTH) {
            return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_ingredient", "null_or_too_deep");
        }
        if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            return parseFluidCompoundList(
                    arr, 1000L, slotIndex, perTickUsage, registriesOrNull, displayNameById, mechanicsOut, depth);
        }
        if (!element.isJsonObject()) {
            return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_ingredient", "non_object");
        }
        JsonObject obj = element.getAsJsonObject();

        // Check nested SizedFluidIngredient: {"ingredient": ..., "amount": N}
        if (obj.has("ingredient") && obj.get("ingredient").isJsonObject()) {
            long amount = parsePositiveLongOrDefault(obj, "amount", 1000L);
            if (amount <= 0L) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_amount", "invalid_amount");
            }
            RecipeIngredientSpec inner = parseFluidIngredientJson(
                    obj.get("ingredient"),
                    slotIndex,
                    perTickUsage,
                    registriesOrNull,
                    displayNameById,
                    mechanicsOut,
                    depth + 1);
            if (inner.customOrUnsupported() || RecipeIngredientSpec.KIND_EMPTY.equals(inner.kind())) {
                return inner;
            }
            String summary = (inner.tagId() != null ? "#" + inner.tagId() : firstAltId(inner)) + " " + amount + " mb";
            return RecipeIngredientSpec.fluid(
                    slotIndex,
                    inner.tagId() != null ? inner.tagId() : firstAltId(inner),
                    inner.tagId() != null,
                    inner.alternatives(),
                    amount,
                    perTickUsage,
                    summary);
        }

        long amount = parsePositiveLongOrDefault(obj, "amount", 1000L);
        if (amount <= 0L) {
            return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_amount", "invalid_amount");
        }

        String type = normalizeId(BoundedRecipeCodecExtractor.safeJsonString(obj, "type", ""));
        if ("neoforge:empty".equals(type)) {
            return new RecipeIngredientSpec(
                    slotIndex, RecipeIngredientSpec.KIND_EMPTY, null, List.of(), 1, false, "", "");
        }
        if ("neoforge:single".equals(type)
                || "fluid_stack".equals(type)
                || (type.isEmpty() && obj.has("fluid"))) {
            String fluidId = normalizeId(BoundedRecipeCodecExtractor.safeJsonString(obj, "fluid", ""));
            if (!isValidNamespacedId(fluidId) || "minecraft:empty".equals(fluidId)) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_id", fluidId);
            }
            Map<String, Object> components = obj.has("components")
                    ? BoundedRecipeCodecExtractor.parseComponentsJson(obj.get("components"))
                    : Map.of();
            List<IngredientAlternative> alts =
                    resolveFluidAlternatives(fluidId, false, components, displayNameById);
            return RecipeIngredientSpec.fluid(
                    slotIndex, fluidId, false, alts, amount, perTickUsage, fluidId + " " + amount + " mb");
        }
        if ("neoforge:tag".equals(type) || (type.isEmpty() && obj.has("tag"))) {
            String tagId = ItemIdentity.normalizeTagId(BoundedRecipeCodecExtractor.safeJsonString(obj, "tag", ""));
            if (!isValidNamespacedId(tagId)) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_tag", tagId);
            }
            List<IngredientAlternative> alts =
                    resolveFluidAlternatives(tagId, true, Map.of(), displayNameById);
            return RecipeIngredientSpec.fluid(
                    slotIndex, tagId, true, alts, amount, perTickUsage, "#" + tagId + " " + amount + " mb");
        }
        if ("fluid_tag".equals(type)) {
            String tagId = ItemIdentity.normalizeTagId(
                    BoundedRecipeCodecExtractor.safeJsonString(obj, "fluid_tag", ""));
            if (!isValidNamespacedId(tagId)) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_tag", tagId);
            }
            List<IngredientAlternative> alts =
                    resolveFluidAlternatives(tagId, true, Map.of(), displayNameById);
            return RecipeIngredientSpec.fluid(
                    slotIndex, tagId, true, alts, amount, perTickUsage, "#" + tagId + " " + amount + " mb");
        }
        if ("neoforge:components".equals(type)) {
            Map<String, Object> components = obj.has("components")
                    ? BoundedRecipeCodecExtractor.parseComponentsJson(obj.get("components"))
                    : Map.of();
            JsonElement fluidsEl = obj.has("fluids") ? obj.get("fluids") : obj.get("fluid");
            if (fluidsEl == null || fluidsEl.isJsonNull()) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_components", "missing_fluids");
            }
            List<IngredientAlternative> alts = new ArrayList<>();
            String tagCandidate = null;
            if (fluidsEl.isJsonPrimitive() && fluidsEl.getAsJsonPrimitive().isString()) {
                String raw = normalizeId(fluidsEl.getAsString());
                if (raw.startsWith("#")) {
                    tagCandidate = ItemIdentity.normalizeTagId(raw);
                    alts.addAll(resolveFluidAlternatives(tagCandidate, true, components, displayNameById));
                } else if (isValidNamespacedId(raw)) {
                    alts.addAll(resolveFluidAlternatives(raw, false, components, displayNameById));
                }
            } else if (fluidsEl.isJsonArray()) {
                JsonArray arr = fluidsEl.getAsJsonArray();
                int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
                for (int i = 0; i < limit; i++) {
                    JsonElement item = arr.get(i);
                    if (item != null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                        String id = normalizeId(item.getAsString());
                        if (isValidNamespacedId(id)) {
                            alts.addAll(resolveFluidAlternatives(id, false, components, displayNameById));
                        }
                    }
                }
            }
            if (tagCandidate != null && !tagCandidate.isEmpty()) {
                return RecipeIngredientSpec.fluid(
                        slotIndex,
                        tagCandidate,
                        true,
                        alts,
                        amount,
                        perTickUsage,
                        "#" + tagCandidate + "[components] " + amount + " mb");
            }
            if (alts.isEmpty()) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_fluid_components", "empty_fluids");
            }
            String primaryId = alts.get(0).itemId();
            return RecipeIngredientSpec.fluid(
                    slotIndex,
                    primaryId,
                    false,
                    alts,
                    amount,
                    perTickUsage,
                    primaryId + "[components] " + amount + " mb");
        }
        if ("neoforge:compound".equals(type) || "neoforge:intersection".equals(type)) {
            JsonElement childrenEl = obj.has("children") ? obj.get("children") : obj.get("ingredients");
            if (childrenEl != null && childrenEl.isJsonArray()) {
                if ("neoforge:intersection".equals(type) && mechanicsOut != null) {
                    mechanicsOut.add("fluid_intersection_predicate");
                }
                return parseFluidCompoundList(
                        childrenEl.getAsJsonArray(),
                        amount,
                        slotIndex,
                        perTickUsage,
                        registriesOrNull,
                        displayNameById,
                        mechanicsOut,
                        depth);
            }
        }
        if ("neoforge:difference".equals(type)) {
            if (mechanicsOut != null) {
                mechanicsOut.add("fluid_difference_predicate");
            }
            if (obj.has("base")) {
                RecipeIngredientSpec base = parseFluidIngredientJson(
                        obj.get("base"),
                        slotIndex,
                        perTickUsage,
                        registriesOrNull,
                        displayNameById,
                        mechanicsOut,
                        depth + 1);
                if (!base.customOrUnsupported()) {
                    return RecipeIngredientSpec.fluid(
                            slotIndex,
                            base.tagId() != null ? base.tagId() : firstAltId(base),
                            base.tagId() != null,
                            base.alternatives(),
                            amount,
                            perTickUsage,
                            base.rawSummary());
                }
            }
        }

        return RecipeIngredientSpec.unsupported(
                slotIndex,
                "unsupported_fluid_ingredient:" + (type.isEmpty() ? "unknown" : type),
                type.isEmpty() ? "unknown_fluid" : type);
    }

    private static RecipeIngredientSpec parseFluidCompoundList(
            JsonArray arr,
            long amount,
            int slotIndex,
            boolean perTickUsage,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            Set<String> mechanicsOut,
            int depth) {
        if (arr == null || arr.isEmpty()) {
            return RecipeIngredientSpec.unsupported(slotIndex, "empty_fluid_compound", "empty_array");
        }
        List<IngredientAlternative> merged = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        String singleTag = null;
        int validChildren = 0;
        for (int i = 0; i < limit; i++) {
            RecipeIngredientSpec child = parseFluidIngredientJson(
                    arr.get(i), slotIndex, perTickUsage, registriesOrNull, displayNameById, mechanicsOut, depth + 1);
            if (!child.customOrUnsupported() && !RecipeIngredientSpec.KIND_EMPTY.equals(child.kind())) {
                validChildren++;
                if (child.tagId() != null && arr.size() == 1) {
                    singleTag = child.tagId();
                }
                for (IngredientAlternative alt : child.alternatives()) {
                    String key = alt.itemId() + "|" + alt.requiredComponents();
                    if (seen.add(key) && merged.size() < BoundedRecipeCodecExtractor.MAX_EXACT_ALTERNATIVES) {
                        merged.add(alt);
                    }
                }
            }
        }
        if (validChildren == 0) {
            return RecipeIngredientSpec.unsupported(slotIndex, "empty_fluid_compound", "no_valid_children");
        }
        if (singleTag != null) {
            return RecipeIngredientSpec.fluid(
                    slotIndex, singleTag, true, merged, amount, perTickUsage, "#" + singleTag + " " + amount + " mb");
        }
        String primaryId = merged.isEmpty() ? "" : merged.get(0).itemId();
        String summary = (primaryId.isEmpty() ? "compound_fluid" : primaryId)
                + (merged.size() > 1 ? " (+" + (merged.size() - 1) + ")" : "")
                + " " + amount + " mb";
        return RecipeIngredientSpec.fluid(slotIndex, primaryId, false, merged, amount, perTickUsage, summary);
    }

    static RecipeOutputSpec parseFluidStackOutputJson(JsonElement el, Map<String, String> displayNameById) {
        if (el == null || !el.isJsonObject()) {
            return null;
        }
        JsonObject obj = el.getAsJsonObject();
        String fluidId = normalizeId(BoundedRecipeCodecExtractor.safeJsonString(obj, "id", ""));
        long amount = parseStrictPositiveLong(obj, "amount");
        if (!isValidNamespacedId(fluidId) || "minecraft:empty".equals(fluidId) || amount <= 0L) {
            return null;
        }
        Map<String, Object> components = obj.has("components")
                ? BoundedRecipeCodecExtractor.parseComponentsJson(obj.get("components"))
                : Map.of();
        String display = displayNameById.getOrDefault(fluidId, fluidId);
        return new RecipeOutputSpec(
                fluidId,
                display,
                (int) Math.min(Integer.MAX_VALUE, amount),
                components,
                false,
                RecipeOutputSpec.RESOURCE_FLUID,
                amount,
                RecipeIngredientSpec.UNIT_MILLIBUCKET,
                1.0d,
                RecipeOutputSpec.PROB_GUARANTEED);
    }

    /**
     * Parses a Mekanism {@code ChemicalStackIngredient} JSON strictly under verified chemical
     * field/serializer context.
     */
    static RecipeIngredientSpec parseChemicalIngredientJson(
            JsonElement element,
            int slotIndex,
            boolean perTickUsage,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            Set<String> mechanicsOut,
            int depth) {
        if (element == null || element.isJsonNull() || depth > BoundedRecipeCodecExtractor.MAX_JSON_DEPTH) {
            return RecipeIngredientSpec.unsupported(slotIndex, "malformed_chemical_ingredient", "null_or_too_deep");
        }
        if (element.isJsonArray()) {
            return parseChemicalCompoundList(
                    element.getAsJsonArray(),
                    1L,
                    slotIndex,
                    perTickUsage,
                    registriesOrNull,
                    displayNameById,
                    mechanicsOut,
                    depth);
        }
        if (!element.isJsonObject()) {
            return RecipeIngredientSpec.unsupported(slotIndex, "malformed_chemical_ingredient", "non_object");
        }
        JsonObject obj = element.getAsJsonObject();
        long amount = obj.has("amount") ? parseStrictPositiveLong(obj, "amount") : (depth > 0 ? 1L : -1L);
        if (amount <= 0L) {
            return RecipeIngredientSpec.unsupported(slotIndex, "malformed_chemical_amount", "invalid_amount");
        }

        String type = normalizeId(BoundedRecipeCodecExtractor.safeJsonString(obj, "type", ""));
        if ("mekanism:empty".equals(type)) {
            return new RecipeIngredientSpec(
                    slotIndex, RecipeIngredientSpec.KIND_EMPTY, null, List.of(), 1, false, "", "");
        }
        if ("mekanism:single".equals(type) || (type.isEmpty() && obj.has("chemical"))) {
            String chemId = normalizeId(BoundedRecipeCodecExtractor.safeJsonString(obj, "chemical", ""));
            if (!isValidNamespacedId(chemId) || "mekanism:empty".equals(chemId)) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_chemical_id", chemId);
            }
            List<IngredientAlternative> alts =
                    resolveChemicalAlternatives(chemId, false, registriesOrNull, displayNameById);
            return RecipeIngredientSpec.chemical(
                    slotIndex, chemId, false, alts, amount, perTickUsage, chemId + " " + amount + " mb");
        }
        if ("mekanism:tag".equals(type) || (type.isEmpty() && obj.has("tag"))) {
            String tagId = ItemIdentity.normalizeTagId(BoundedRecipeCodecExtractor.safeJsonString(obj, "tag", ""));
            if (!isValidNamespacedId(tagId)) {
                return RecipeIngredientSpec.unsupported(slotIndex, "malformed_chemical_tag", tagId);
            }
            List<IngredientAlternative> alts =
                    resolveChemicalAlternatives(tagId, true, registriesOrNull, displayNameById);
            return RecipeIngredientSpec.chemical(
                    slotIndex, tagId, true, alts, amount, perTickUsage, "#" + tagId + " " + amount + " mb");
        }
        if ("mekanism:compound".equals(type) || "mekanism:intersection".equals(type)) {
            JsonElement childrenEl = obj.has("children") ? obj.get("children") : obj.get("ingredients");
            if (childrenEl != null && childrenEl.isJsonArray()) {
                if ("mekanism:intersection".equals(type) && mechanicsOut != null) {
                    mechanicsOut.add("chemical_intersection_predicate");
                }
                return parseChemicalCompoundList(
                        childrenEl.getAsJsonArray(),
                        amount,
                        slotIndex,
                        perTickUsage,
                        registriesOrNull,
                        displayNameById,
                        mechanicsOut,
                        depth);
            }
        }
        if ("mekanism:difference".equals(type)) {
            if (mechanicsOut != null) {
                mechanicsOut.add("chemical_difference_predicate");
            }
            if (obj.has("base")) {
                RecipeIngredientSpec base = parseChemicalIngredientJson(
                        obj.get("base"),
                        slotIndex,
                        perTickUsage,
                        registriesOrNull,
                        displayNameById,
                        mechanicsOut,
                        depth + 1);
                if (!base.customOrUnsupported()) {
                    return RecipeIngredientSpec.chemical(
                            slotIndex,
                            base.tagId() != null ? base.tagId() : firstAltId(base),
                            base.tagId() != null,
                            base.alternatives(),
                            amount,
                            perTickUsage,
                            base.rawSummary());
                }
            }
        }
        return RecipeIngredientSpec.unsupported(
                slotIndex,
                "unsupported_chemical_ingredient:" + (type.isEmpty() ? "unknown" : type),
                type.isEmpty() ? "unknown_chemical" : type);
    }

    private static RecipeIngredientSpec parseChemicalCompoundList(
            JsonArray arr,
            long amount,
            int slotIndex,
            boolean perTickUsage,
            HolderLookup.Provider registriesOrNull,
            Map<String, String> displayNameById,
            Set<String> mechanicsOut,
            int depth) {
        if (arr == null || arr.isEmpty()) {
            return RecipeIngredientSpec.unsupported(slotIndex, "empty_chemical_compound", "empty_array");
        }
        List<IngredientAlternative> merged = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
        String singleTag = null;
        int validChildren = 0;
        for (int i = 0; i < limit; i++) {
            RecipeIngredientSpec child = parseChemicalIngredientJson(
                    arr.get(i), slotIndex, perTickUsage, registriesOrNull, displayNameById, mechanicsOut, depth + 1);
            if (!child.customOrUnsupported() && !RecipeIngredientSpec.KIND_EMPTY.equals(child.kind())) {
                validChildren++;
                if (child.tagId() != null && arr.size() == 1) {
                    singleTag = child.tagId();
                }
                for (IngredientAlternative alt : child.alternatives()) {
                    if (seen.add(alt.itemId()) && merged.size() < BoundedRecipeCodecExtractor.MAX_EXACT_ALTERNATIVES) {
                        merged.add(alt);
                    }
                }
            }
        }
        if (validChildren == 0) {
            return RecipeIngredientSpec.unsupported(slotIndex, "empty_chemical_compound", "no_valid_children");
        }
        if (singleTag != null) {
            return RecipeIngredientSpec.chemical(
                    slotIndex, singleTag, true, merged, amount, perTickUsage, "#" + singleTag + " " + amount + " mb");
        }
        String primaryId = merged.isEmpty() ? "" : merged.get(0).itemId();
        String summary = (primaryId.isEmpty() ? "compound_chemical" : primaryId)
                + (merged.size() > 1 ? " (+" + (merged.size() - 1) + ")" : "")
                + " " + amount + " mb";
        return RecipeIngredientSpec.chemical(slotIndex, primaryId, false, merged, amount, perTickUsage, summary);
    }

    static RecipeOutputSpec parseChemicalStackOutputJson(JsonElement el, Map<String, String> displayNameById) {
        if (el == null || !el.isJsonObject()) {
            return null;
        }
        JsonObject obj = el.getAsJsonObject();
        String chemId = normalizeId(BoundedRecipeCodecExtractor.safeJsonString(obj, "id", ""));
        long amount = parseStrictPositiveLong(obj, "amount");
        if (!isValidNamespacedId(chemId) || "mekanism:empty".equals(chemId) || amount <= 0L) {
            return null;
        }
        String display = displayNameById.getOrDefault(chemId, chemId);
        return RecipeOutputSpec.chemical(chemId, display, amount);
    }

    static RecipeOutputSpec supplementRuntimeOutputComponents(
            RecipeOutputSpec parsed, Recipe<?> recipeOrNull, HolderLookup.Provider registriesOrNull) {
        if (parsed == null || !parsed.isItemOutput() || !parsed.components().isEmpty() || recipeOrNull == null) {
            return parsed;
        }
        try {
            ItemStack result = recipeOrNull.getResultItem(registriesOrNull);
            if (result == null || result.isEmpty()) {
                return parsed;
            }
            if (result.isComponentsPatchEmpty()) {
                RecipeCaptureContext ctx = RecipeCaptureContext.current();
                if (ctx != null) {
                    ctx.recordPlainStackFastPathHit();
                }
                return parsed;
            }
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(result.getItem());
            if (key == null || !parsed.itemId().equals(key.toString().toLowerCase(Locale.ROOT))) {
                return parsed;
            }
            Map<String, Object> runtimeComponents =
                    BoundedRecipeCodecExtractor.summarizeStackComponentsFast(result);
            if (runtimeComponents.isEmpty()) {
                return parsed;
            }
            return new RecipeOutputSpec(
                    parsed.itemId(),
                    parsed.displayName(),
                    parsed.count(),
                    runtimeComponents,
                    parsed.dynamicOrEmpty(),
                    parsed.resourceKind(),
                    parsed.amount(),
                    parsed.unit(),
                    parsed.chance(),
                    parsed.probabilityKind());
        } catch (Throwable ignored) {
            return parsed;
        }
    }

    static RecipeIngredientSpec withSlotIndex(RecipeIngredientSpec spec, int slotIndex) {
        if (spec == null || spec.slotIndex() == slotIndex) {
            return spec;
        }
        return new RecipeIngredientSpec(
                slotIndex,
                spec.kind(),
                spec.tagId(),
                spec.alternatives(),
                spec.count(),
                spec.customOrUnsupported(),
                spec.unsupportedReason(),
                spec.rawSummary(),
                spec.exactAmount(),
                spec.unit(),
                spec.ingredientRole(),
                spec.perTickUsage());
    }

    static RecipeIngredientSpec multiplyConsumableForLoops(RecipeIngredientSpec spec, int loops, int slotIndex) {
        if (spec == null) {
            return null;
        }
        if (loops <= 1 || spec.isToolOrCatalyst() || spec.customOrUnsupported()
                || RecipeIngredientSpec.KIND_EMPTY.equals(spec.kind())) {
            return withSlotIndex(spec, slotIndex);
        }
        if (spec.isFluidOrChemical()) {
            long scaled = Math.min(1_000_000_000L, Math.multiplyExact(spec.exactAmount(), (long) loops));
            return new RecipeIngredientSpec(
                    slotIndex,
                    spec.kind(),
                    spec.tagId(),
                    spec.alternatives(),
                    (int) Math.min(Integer.MAX_VALUE, scaled),
                    false,
                    "",
                    spec.rawSummary(),
                    scaled,
                    spec.unit(),
                    spec.ingredientRole(),
                    spec.perTickUsage());
        }
        int scaledCount = (int) Math.min(999L, (long) spec.count() * loops);
        return new RecipeIngredientSpec(
                slotIndex,
                spec.kind(),
                spec.tagId(),
                spec.alternatives(),
                scaledCount,
                false,
                "",
                spec.rawSummary(),
                scaledCount,
                spec.unit(),
                spec.ingredientRole(),
                spec.perTickUsage());
    }

    private static String firstAltId(RecipeIngredientSpec spec) {
        if (spec == null || spec.alternatives().isEmpty()) {
            return "";
        }
        return spec.alternatives().get(0).itemId();
    }
}
