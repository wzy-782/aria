package com.aria.probe;

import com.aria.probe.ProbeModels.ProbeInputSpec;
import com.aria.probe.ProbeModels.ProbeOutputSpec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * Normalizes JSON produced by {@code Recipe.CODEC.encodeStart(RegistryOps, recipe)} and standard
 * NeoForge {@link Ingredient}s into structured {@link ProbeInputSpec}, {@link ProbeOutputSpec},
 * and mechanic maps.
 */
public final class CodecRecipeSchemaExtractor {
    private static final int MAX_ALTERNATIVES = 128;

    private CodecRecipeSchemaExtractor() {}

    public record ExtractedSchema(
            List<ProbeInputSpec> inputs,
            List<ProbeOutputSpec> outputs,
            Map<String, Object> mechanics,
            List<String> unresolvedReasons) {}

    public static ExtractedSchema extractFromEncodedJson(JsonObject json) {
        List<ProbeInputSpec> rawInputs = new ArrayList<>();
        List<ProbeOutputSpec> outputs = new ArrayList<>();
        Map<String, Object> mechanics = new LinkedHashMap<>();
        List<String> unresolvedReasons = new ArrayList<>();

        int slot = 0;

        // 1. Standard / Create / FD "ingredients" array (supports item, tag, alternatives, SizedIngredient, SizedFluidIngredient)
        if (json.has("ingredients") && json.get("ingredients").isJsonArray()) {
            JsonArray arr = json.getAsJsonArray("ingredients");
            for (JsonElement el : arr) {
                Optional<ProbeInputSpec> parsed = parseJsonIngredient(el, slot);
                if (parsed.isPresent()) {
                    rawInputs.add(parsed.get());
                    slot++;
                }
            }
        }

        // 2. Single-input fields ("ingredient", Mekanism "item_input", "base", "template", "addition")
        for (String key : List.of("ingredient", "item_input", "template", "base", "addition")) {
            if (json.has(key)) {
                Optional<ProbeInputSpec> parsed = parseJsonIngredient(json.get(key), slot);
                if (parsed.isPresent()) {
                    rawInputs.add(parsed.get());
                    slot++;
                }
            }
        }

        // 3. Mekanism "chemical_input" / "fluid_input"
        if (json.has("chemical_input") && json.get("chemical_input").isJsonObject()) {
            rawInputs.add(parseChemicalInput(json.getAsJsonObject("chemical_input"), slot++));
        }
        if (json.has("fluid_input") && json.get("fluid_input").isJsonObject()) {
            rawInputs.add(parseFluidInput(json.getAsJsonObject("fluid_input"), slot++));
        }

        // 4. Create SequencedAssembly "transitional_item" / "sequence" / "loops"
        if (json.has("loops") && json.get("loops").isJsonPrimitive()) {
            mechanics.put("loops", json.get("loops").getAsInt());
        }
        if (json.has("sequence") && json.get("sequence").isJsonArray()) {
            mechanics.put("sequence_steps", json.getAsJsonArray("sequence").size());
        }

        // 5. Machine parameters
        if (json.has("heat_requirement") && json.get("heat_requirement").isJsonPrimitive()) {
            String heat = json.get("heat_requirement").getAsString().trim().toLowerCase(Locale.ROOT);
            if (!heat.isEmpty() && !"none".equals(heat)) {
                mechanics.put("heat_requirement", heat);
            }
        }
        if (json.has("processing_time") && json.get("processing_time").isJsonPrimitive()) {
            int time = json.get("processing_time").getAsInt();
            if (time > 0) {
                mechanics.put("processing_time", time);
            }
        }
        if (json.has("cookingtime") && json.get("cookingtime").isJsonPrimitive()) {
            int time = json.get("cookingtime").getAsInt();
            if (time > 0) {
                mechanics.put("cooking_time", time);
            }
        }
        if (json.has("per_tick_usage") && json.get("per_tick_usage").isJsonPrimitive()) {
            mechanics.put("per_tick_usage", json.get("per_tick_usage").getAsBoolean());
        }

        // 6. Outputs: "results" (Create ProcessingOutput / FluidStack), "result" (vanilla), "output" (Mekanism)
        if (json.has("results") && json.get("results").isJsonArray()) {
            for (JsonElement el : json.getAsJsonArray("results")) {
                parseOutputElement(el).ifPresent(outputs::add);
            }
        }
        if (json.has("result")) {
            parseOutputElement(json.get("result")).ifPresent(outputs::add);
        }
        if (json.has("output")) {
            parseOutputElement(json.get("output")).ifPresent(outputs::add);
        }

        List<ProbeInputSpec> collapsedInputs = collapseIdenticalInputs(rawInputs);
        for (ProbeInputSpec spec : collapsedInputs) {
            if ("TAG".equals(spec.kind()) && spec.alternatives().isEmpty()) {
                unresolvedReasons.add("unresolved_tag:#" + spec.idOrTag());
            } else if (spec.customOrUnsupported() && !spec.unsupportedReason().isBlank()) {
                unresolvedReasons.add(spec.unsupportedReason());
            }
        }

        return new ExtractedSchema(collapsedInputs, outputs, mechanics, unresolvedReasons);
    }

    private static Optional<ProbeInputSpec> parseJsonIngredient(JsonElement el, int slot) {
        if (el == null || el.isJsonNull()) {
            return Optional.empty();
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            if (arr.isEmpty()) {
                return Optional.empty();
            }
            if (arr.size() == 1) {
                return parseJsonIngredient(arr.get(0), slot);
            }
            Set<String> alts = new LinkedHashSet<>();
            for (JsonElement child : arr) {
                parseJsonIngredient(child, slot).ifPresent(spec -> {
                    if (!spec.alternatives().isEmpty()) {
                        alts.addAll(spec.alternatives());
                    } else if ("ITEM".equals(spec.kind()) && !spec.idOrTag().isEmpty()) {
                        alts.add(spec.idOrTag());
                    }
                });
            }
            if (alts.isEmpty()) {
                return Optional.of(new ProbeInputSpec(
                        slot, "CUSTOM_UNSUPPORTED", "", 1, "item", List.of(), true, "empty_or_unextractable_array"));
            }
            return Optional.of(new ProbeInputSpec(
                    slot, "ALTERNATIVES", "", 1, "item", List.copyOf(alts), false, ""));
        }
        if (!el.isJsonObject()) {
            return Optional.empty();
        }
        JsonObject obj = el.getAsJsonObject();

        // Check fluid ingredient shapes (NeoForge SizedFluidIngredient: "amount" + "fluid"/"tag"/"neoforge:single"/"neoforge:tag")
        if (obj.has("fluid") || obj.has("fluid_tag") || obj.has("amount")
                || (obj.has("type") && obj.get("type").getAsString().contains("fluid"))) {
            return Optional.of(parseFluidInput(obj, slot));
        }

        int count = obj.has("count") && obj.get("count").isJsonPrimitive()
                ? Math.max(1, obj.get("count").getAsInt())
                : 1;

        // Nested SizedIngredient shape: {"ingredient": {...}, "count": N}
        if (obj.has("ingredient")) {
            Optional<ProbeInputSpec> innerOpt = parseJsonIngredient(obj.get("ingredient"), slot);
            if (innerOpt.isPresent()) {
                ProbeInputSpec inner = innerOpt.get();
                return Optional.of(new ProbeInputSpec(
                        slot,
                        inner.kind(),
                        inner.idOrTag(),
                        count,
                        inner.unit(),
                        inner.alternatives(),
                        inner.customOrUnsupported(),
                        inner.unsupportedReason()));
            }
        }

        if (obj.has("tag") && obj.get("tag").isJsonPrimitive()) {
            String tagId = normalizeTagId(obj.get("tag").getAsString());
            List<String> alts = resolveTagMembers(tagId);
            return Optional.of(new ProbeInputSpec(slot, "TAG", tagId, count, "item", alts, false, ""));
        }

        if (obj.has("item") && obj.get("item").isJsonPrimitive()) {
            String itemId = obj.get("item").getAsString().trim().toLowerCase(Locale.ROOT);
            return Optional.of(new ProbeInputSpec(
                    slot, "ITEM", itemId, count, "item", List.of(itemId), false, ""));
        }

        String customType = obj.has("type") ? obj.get("type").getAsString() : "custom_json_ingredient";
        return Optional.of(new ProbeInputSpec(
                slot, "CUSTOM_UNSUPPORTED", customType, count, "item", List.of(), true, "custom_ingredient:" + customType));
    }

    private static ProbeInputSpec parseChemicalInput(JsonObject obj, int slot) {
        int amount = obj.has("amount") && obj.get("amount").isJsonPrimitive()
                ? Math.max(1, obj.get("amount").getAsInt())
                : 1;
        if (obj.has("tag") && obj.get("tag").isJsonPrimitive()) {
            String tagId = "#" + normalizeTagId(obj.get("tag").getAsString());
            return new ProbeInputSpec(slot, "CHEMICAL", tagId, amount, "chemical_mb", List.of(), false, "");
        }
        String chemId = obj.has("chemical")
                ? obj.get("chemical").getAsString().trim().toLowerCase(Locale.ROOT)
                : (obj.has("id") ? obj.get("id").getAsString().trim().toLowerCase(Locale.ROOT) : "unknown_chemical");
        return new ProbeInputSpec(slot, "CHEMICAL", chemId, amount, "chemical_mb", List.of(chemId), false, "");
    }

    private static ProbeInputSpec parseFluidInput(JsonObject obj, int slot) {
        int amount = obj.has("amount") && obj.get("amount").isJsonPrimitive()
                ? Math.max(1, obj.get("amount").getAsInt())
                : 1;
        if (obj.has("tag") && obj.get("tag").isJsonPrimitive()) {
            String tagId = "#" + normalizeTagId(obj.get("tag").getAsString());
            return new ProbeInputSpec(slot, "FLUID", tagId, amount, "mB", List.of(), false, "");
        }
        String fluidId = obj.has("fluid")
                ? obj.get("fluid").getAsString().trim().toLowerCase(Locale.ROOT)
                : (obj.has("id") ? obj.get("id").getAsString().trim().toLowerCase(Locale.ROOT) : "unknown_fluid");
        return new ProbeInputSpec(slot, "FLUID", fluidId, amount, "mB", List.of(fluidId), false, "");
    }

    private static Optional<ProbeOutputSpec> parseOutputElement(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return Optional.empty();
        }
        JsonObject obj = el.getAsJsonObject();
        double chance = obj.has("chance") && obj.get("chance").isJsonPrimitive()
                ? obj.get("chance").getAsDouble()
                : 1.0;

        if (obj.has("amount") && (obj.has("fluid") || obj.has("id"))) {
            String fluidId = (obj.has("fluid") ? obj.get("fluid") : obj.get("id"))
                    .getAsString().trim().toLowerCase(Locale.ROOT);
            int amount = Math.max(1, obj.get("amount").getAsInt());
            return Optional.of(new ProbeOutputSpec("FLUID", fluidId, amount, chance, "mB", Map.of(), false));
        }

        if (obj.has("id") && obj.get("id").isJsonPrimitive()) {
            String itemId = obj.get("id").getAsString().trim().toLowerCase(Locale.ROOT);
            if (itemId.isEmpty() || "minecraft:air".equals(itemId)) {
                return Optional.empty();
            }
            int count = obj.has("count") && obj.get("count").isJsonPrimitive()
                    ? Math.max(1, obj.get("count").getAsInt())
                    : 1;
            return Optional.of(new ProbeOutputSpec("ITEM", itemId, count, chance, "item", Map.of(), false));
        }
        return Optional.empty();
    }

    public static ProbeInputSpec extractVanillaIngredient(Ingredient ingredient, int slotIndex) {
        if (ingredient == null || ingredient.isEmpty()) {
            return new ProbeInputSpec(slotIndex, "EMPTY", "", 0, "item", List.of(), false, "");
        }
        try {
            Ingredient.Value[] values = ingredient.getValues();
            if (!ingredient.isCustom() && values != null && values.length == 1
                    && values[0] instanceof Ingredient.TagValue tagVal) {
                String tagId = normalizeTagId(tagVal.tag().location().toString());
                return new ProbeInputSpec(
                        slotIndex, "TAG", tagId, 1, "item", resolveTagMembers(tagId), false, "");
            }
        } catch (Throwable ignored) {
            // Fall through to getItems() extraction.
        }

        List<String> alts = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try {
            ItemStack[] stacks = ingredient.getItems();
            if (stacks != null) {
                for (ItemStack stack : stacks) {
                    if (stack == null || stack.isEmpty() || isNeoForgeEmptyTagPlaceholder(stack)) {
                        continue;
                    }
                    ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    if (key != null) {
                        String id = key.toString().toLowerCase(Locale.ROOT);
                        if (!"minecraft:air".equals(id) && seen.add(id)) {
                            alts.add(id);
                            if (alts.size() >= MAX_ALTERNATIVES) {
                                break;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            return new ProbeInputSpec(
                    slotIndex, "CUSTOM_UNSUPPORTED", "", 1, "item", List.of(), true, "ingredient_access_error");
        }

        if (alts.isEmpty()) {
            return new ProbeInputSpec(
                    slotIndex, "CUSTOM_UNSUPPORTED", "", 1, "item", List.of(), true, "empty_or_unextractable_ingredient");
        }
        if (alts.size() == 1) {
            return new ProbeInputSpec(slotIndex, "ITEM", alts.get(0), 1, "item", alts, false, "");
        }
        return new ProbeInputSpec(slotIndex, "ALTERNATIVES", "", 1, "item", alts, false, "");
    }

    public static List<ProbeInputSpec> collapseIdenticalInputs(List<ProbeInputSpec> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<String, ProbeInputSpec> grouped = new LinkedHashMap<>();
        for (ProbeInputSpec spec : raw) {
            if (spec == null || "EMPTY".equals(spec.kind()) || spec.countOrAmount() == 0) {
                continue;
            }
            String key = spec.kind() + "|" + spec.idOrTag() + "|" + spec.unit()
                    + "|" + spec.customOrUnsupported() + "|" + spec.unsupportedReason() + "|" + spec.alternatives();
            ProbeInputSpec existing = grouped.get(key);
            if (existing == null) {
                grouped.put(key, spec);
            } else {
                grouped.put(key, new ProbeInputSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.idOrTag(),
                        Math.min(999_999, existing.countOrAmount() + spec.countOrAmount()),
                        existing.unit(),
                        existing.alternatives(),
                        existing.customOrUnsupported(),
                        existing.unsupportedReason()));
            }
        }
        return List.copyOf(grouped.values());
    }

    public static List<String> resolveTagMembers(String tagId) {
        String norm = normalizeTagId(tagId);
        if (norm.isEmpty()) {
            return List.of();
        }
        ResourceLocation loc = ResourceLocation.tryParse(norm);
        if (loc == null) {
            return List.of();
        }
        TagKey<Item> tagKey = TagKey.create(Registries.ITEM, loc);
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        try {
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(tagKey)) {
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(holder.value());
                if (key != null) {
                    String itemId = key.toString().toLowerCase(Locale.ROOT);
                    if (!"minecraft:air".equals(itemId) && seen.add(itemId)) {
                        out.add(itemId);
                        if (out.size() >= MAX_ALTERNATIVES) {
                            break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Safe empty list when tag is unbound.
        }
        return List.copyOf(out);
    }

    public static String normalizeTagId(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        while (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed;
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
}
