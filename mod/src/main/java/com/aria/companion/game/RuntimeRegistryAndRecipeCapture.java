package com.aria.companion.game;

import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagKey;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;

/**
 * Dedicated server-thread extractor capturing live registered items, item tags, and active
 * {@link RecipeManager} recipes (including datapack overrides/removals and honest modded-machine
 * support classification) into deeply immutable {@link RuntimeKnowledgeCapture} snapshots.
 *
 * <p>Strictly common-safe: ZERO {@code net.minecraft.client.*} imports.
 */
public final class RuntimeRegistryAndRecipeCapture {
    private static final int MAX_TOOLTIP_LINES = 4;
    private static final int MAX_DESCRIPTION_CHARS = 240;
    private static final int MAX_TAG_DISPLAY_ALTERNATIVES = 128;
    private static final int MAX_EXACT_ALTERNATIVES = 4096;

    private RuntimeRegistryAndRecipeCapture() {}

    public static RuntimeKnowledgeCapture captureOnServerThread(MinecraftServer server, long generation) {
        Objects.requireNonNull(server, "server");
        if (!server.isSameThread()) {
            throw new IllegalStateException(
                    "RuntimeRegistryAndRecipeCapture.captureOnServerThread must run on the server thread");
        }
        return captureFrom(
                server.getRecipeManager(),
                server.registryAccess(),
                server.getResourceManager(),
                generation);
    }

    public static RuntimeKnowledgeCapture captureFrom(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager,
            long generation) {
        long capturedAtMs = System.currentTimeMillis();
        List<String> unknownReasons = new ArrayList<>();
        Set<String> unsupportedCategories = new TreeSet<>();

        // 1. Capture registered items + tags + tagToItemIds deterministically.
        Map<String, TreeSet<String>> tagToItemIdsMutable = new TreeMap<>();
        Map<String, String> displayNameById = new LinkedHashMap<>();
        List<ItemIdentity> registeredItems = captureRegisteredItems(
                registries, tagToItemIdsMutable, displayNameById, unknownReasons);

        Map<String, List<String>> tagToItemIds = new LinkedHashMap<>(tagToItemIdsMutable.size());
        for (Map.Entry<String, TreeSet<String>> entry : tagToItemIdsMutable.entrySet()) {
            tagToItemIds.put(entry.getKey(), List.copyOf(entry.getValue()));
        }

        // 2. Inspect datapack/mod pack provenance for active recipe JSON resources.
        Map<ResourceLocation, RecipePackProvenance> provenanceMap = inspectRecipeProvenance(resourceManager);

        // 3. Extract all loaded recipes from RecipeManager (already reflects datapack removals/replacements).
        List<RecipeRecord> loadedRecipes = new ArrayList<>();
        if (recipeManager == null) {
            unknownReasons.add("recipe_manager_unavailable");
        } else {
            Collection<RecipeHolder<?>> rawHolders;
            try {
                rawHolders = recipeManager.getRecipes();
            } catch (Throwable ex) {
                rawHolders = List.of();
                unknownReasons.add("recipe_manager_read_error:" + safeReason(ex));
            }
            List<RecipeHolder<?>> sortedHolders = new ArrayList<>(rawHolders);
            sortedHolders.sort(Comparator.comparing(h -> h.id().toString()));
            for (RecipeHolder<?> holder : sortedHolders) {
                if (holder == null || holder.id() == null || holder.value() == null) {
                    continue;
                }
                try {
                    RecipeRecord record = extractRecipeRecord(
                            holder, registries, provenanceMap, displayNameById, unsupportedCategories);
                    loadedRecipes.add(record);
                } catch (Throwable ex) {
                    String reason = "recipe_capture_exception:" + safeReason(ex);
                    unknownReasons.add(holder.id() + ":" + reason);
                    unsupportedCategories.add("recipe_capture_exception");
                    ResourceLocation id = holder.id();
                    RecipePackProvenance prov = provenanceMap.getOrDefault(
                            id, RecipePackProvenance.RUNTIME_FALLBACK);
                    loadedRecipes.add(new RecipeRecord(
                            id.toString(),
                            resolveRecipeTypeId(holder.value()),
                            id.getNamespace(),
                            "",
                            RecipeSupportLevel.UNSUPPORTED,
                            List.of(),
                            List.of(RecipeOutputSpec.dynamicOutput(id.toString())),
                            prov.datapackModifiedOrAdded(),
                            prov.overridesVanilla(),
                            List.of(reason),
                            prov.source()));
                }
            }
        }

        boolean complete = unknownReasons.isEmpty();
        return new RuntimeKnowledgeCapture(
                generation,
                capturedAtMs,
                registeredItems,
                tagToItemIds,
                loadedRecipes,
                List.copyOf(unsupportedCategories),
                complete,
                unknownReasons);
    }

    private static List<ItemIdentity> captureRegisteredItems(
            HolderLookup.Provider registries,
            Map<String, TreeSet<String>> tagToItemIdsMutable,
            Map<String, String> displayNameById,
            List<String> unknownReasons) {
        List<ResourceLocation> sortedKeys = new ArrayList<>(BuiltInRegistries.ITEM.keySet());
        sortedKeys.sort(Comparator.comparing(ResourceLocation::toString));

        Item.TooltipContext tooltipContext =
                registries != null ? Item.TooltipContext.of(registries) : Item.TooltipContext.EMPTY;
        List<ItemIdentity> items = new ArrayList<>(sortedKeys.size());

        for (ResourceLocation key : sortedKeys) {
            if (key == null) {
                continue;
            }
            String itemId = key.toString().toLowerCase(Locale.ROOT);
            String namespace = key.getNamespace().toLowerCase(Locale.ROOT);
            String path = key.getPath().toLowerCase(Locale.ROOT);

            Item item;
            try {
                item = BuiltInRegistries.ITEM.get(key);
            } catch (Throwable ex) {
                unknownReasons.add("item_lookup_error:" + itemId);
                items.add(new ItemIdentity(itemId, namespace, path, itemId, "", List.of(), true));
                displayNameById.put(itemId, itemId);
                continue;
            }

            Set<String> itemTags = new TreeSet<>();
            try {
                Optional<Holder.Reference<Item>> holderOpt = BuiltInRegistries.ITEM.getHolder(key);
                if (holderOpt.isPresent()) {
                    holderOpt.get().tags().forEach(tagKey -> {
                        String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                        if (!norm.isEmpty()) {
                            itemTags.add(norm);
                            tagToItemIdsMutable.computeIfAbsent(norm, ignored -> new TreeSet<>()).add(itemId);
                        }
                    });
                }
            } catch (Throwable ignored) {
                // Keep item entry even if a registry holder tag lookup fails in partial test setups.
            }

            ItemStack defaultStack = ItemStack.EMPTY;
            try {
                defaultStack = new ItemStack(item);
            } catch (Throwable ignored) {
                // Some special items may fail default stack creation outside full world init.
            }

            String displayName = extractSafeDisplayName(item, defaultStack, itemId);
            String description = extractSafeItemDescription(
                    item, defaultStack, namespace, displayName, tooltipContext);
            displayNameById.put(itemId, displayName);
            items.add(new ItemIdentity(
                    itemId,
                    namespace,
                    path,
                    displayName,
                    description,
                    List.copyOf(itemTags),
                    true));
        }

        // Also sweep BuiltInRegistries.ITEM.getTags() to ensure all bound tag sets (including empty tags)
        // are represented in tagToItemIds deterministically.
        try {
            BuiltInRegistries.ITEM.getTags().forEach((Pair<TagKey<Item>, HolderSet.Named<Item>> pair) -> {
                String normTag = ItemIdentity.normalizeTagId(pair.getFirst().location().toString());
                if (normTag.isEmpty()) {
                    return;
                }
                TreeSet<String> members = tagToItemIdsMutable.computeIfAbsent(normTag, ignored -> new TreeSet<>());
                for (Holder<Item> member : pair.getSecond()) {
                    member.unwrapKey().ifPresent(rk -> members.add(rk.location().toString().toLowerCase(Locale.ROOT)));
                }
            });
        } catch (Throwable ignored) {
            // Safe fallback when tags are unbound in minimal unit tests.
        }

        return items;
    }

    private static String extractSafeDisplayName(Item item, ItemStack stack, String fallbackItemId) {
        String raw = "";
        try {
            if (stack != null && !stack.isEmpty()) {
                raw = stack.getHoverName().getString();
            } else if (item != null) {
                raw = item.getDescription().getString();
            }
        } catch (Throwable ignored) {
            raw = "";
        }
        String sanitized = SnapshotCapture.sanitizeUntrustedInline(raw, 200);
        if (sanitized.isBlank() && item != null) {
            try {
                sanitized = SnapshotCapture.sanitizeUntrustedInline(item.getDescription().getString(), 200);
            } catch (Throwable ignored) {
                sanitized = "";
            }
        }
        return sanitized.isBlank() ? fallbackItemId : sanitized;
    }

    private static String extractSafeItemDescription(
            Item item,
            ItemStack stack,
            String itemNamespace,
            String displayName,
            Item.TooltipContext tooltipContext) {
        if (item == null || stack == null || stack.isEmpty()) {
            return "";
        }
        List<String> fragments = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        // 1. Common-safe Item.appendHoverText (never invokes client-only ItemTooltipEvent or net.minecraft.client.*).
        // On Dist.DEDICATED_SERVER, third-party mod items (e.g., Create/Apotheosis) may reference
        // client-only LocalPlayer inside appendHoverText, triggering RuntimeDistCleaner ERROR logs;
        // preserve appendHoverText for vanilla ("minecraft") items and always extract DataComponents below.
        if (shouldInvokeAppendHoverText(itemNamespace, isDedicatedServerDist())) {
            try {
                List<Component> hoverLines = new ArrayList<>();
                item.appendHoverText(stack, tooltipContext, hoverLines, TooltipFlag.NORMAL);
                for (Component line : hoverLines) {
                    if (fragments.size() >= MAX_TOOLTIP_LINES) {
                        break;
                    }
                    if (line == null) {
                        continue;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 120);
                    if (!clean.isEmpty() && !clean.equals(displayName) && seen.add(clean)) {
                        fragments.add(clean);
                    }
                }
            } catch (Throwable ignored) {
                // Defensive: third-party mods might assume client classes in appendHoverText on dedicated server.
            }
        }

        // 2. Default ItemLore component if present.
        try {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null && !lore.lines().isEmpty()) {
                for (Component line : lore.lines()) {
                    if (fragments.size() >= MAX_TOOLTIP_LINES) {
                        break;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 120);
                    if (!clean.isEmpty() && !clean.equals(displayName) && seen.add(clean)) {
                        fragments.add(clean);
                    }
                }
            }
        } catch (Throwable ignored) {
            // Keep safe on non-standard components.
        }

        // 3. Common-safe food / durability hints if no explicit tooltip lines exist.
        if (fragments.isEmpty()) {
            try {
                FoodProperties food = stack.getFoodProperties(null);
                if (food == null) {
                    food = stack.get(DataComponents.FOOD);
                }
                if (food != null) {
                    fragments.add(String.format(
                            Locale.ROOT,
                            "food: nutrition=%d, saturation=%.1f",
                            food.nutrition(),
                            food.saturation()));
                }
            } catch (Throwable ignored) {
                // Ignore custom food hooks.
            }
            try {
                if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
                    fragments.add("durability=" + stack.getMaxDamage());
                }
            } catch (Throwable ignored) {
                // Ignore custom damageable checks.
            }
        }

        if (fragments.isEmpty()) {
            return "";
        }
        return SnapshotCapture.truncate(String.join("; ", fragments), MAX_DESCRIPTION_CHARS);
    }

    static boolean shouldInvokeAppendHoverText(String itemNamespace, boolean dedicatedServer) {
        return !dedicatedServer || "minecraft".equals(itemNamespace);
    }

    private static boolean isDedicatedServerDist() {
        try {
            return FMLEnvironment.dist != null && FMLEnvironment.dist.isDedicatedServer();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Map<ResourceLocation, RecipePackProvenance> inspectRecipeProvenance(ResourceManager resourceManager) {
        if (resourceManager == null) {
            return Map.of();
        }
        Map<ResourceLocation, RecipePackProvenance> out = new LinkedHashMap<>();
        try {
            FileToIdConverter converter = FileToIdConverter.json("recipe");
            Map<ResourceLocation, List<Resource>> stacks = converter.listMatchingResourceStacks(resourceManager);
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                List<Resource> stack = entry.getValue();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                ResourceLocation recipeId = converter.fileToId(entry.getKey());
                out.put(recipeId, classifyResourceStack(recipeId, stack, true));
            }
        } catch (Throwable ignored) {
            // Fall back cleanly if ResourceManager is minimal or throws.
        }
        return out;
    }

    /**
     * Classifies a resource stack for a recipe JSON.
     *
     * @param ascendingPriority true for {@link ResourceManager#listResourceStacks} (index 0 = lowest/base,
     *     last = winning override); false for {@link ResourceManager#getResourceStack} (index 0 = winning).
     */
    static RecipePackProvenance classifyResourceStack(
            ResourceLocation recipeId, List<Resource> stack, boolean ascendingPriority) {
        if (stack == null || stack.isEmpty()) {
            return RecipePackProvenance.RUNTIME_FALLBACK;
        }
        Resource winning = ascendingPriority ? stack.get(stack.size() - 1) : stack.get(0);
        boolean hasVanillaBase = false;
        for (Resource res : stack) {
            if (isVanillaBuiltinResource(res)) {
                hasVanillaBase = true;
                break;
            }
        }
        boolean winningIsVanilla = isVanillaBuiltinResource(winning);
        boolean winningIsDatapack = isExternalDatapackResource(winning);
        boolean overridden = stack.size() > 1;
        boolean inMinecraftNamespace = recipeId != null && "minecraft".equals(recipeId.getNamespace());

        boolean datapackModifiedOrAdded = winningIsDatapack
                || (overridden && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla);
        boolean overridesVanilla = (hasVanillaBase && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla && overridden);

        String source = describePackSource(winning, datapackModifiedOrAdded);
        return new RecipePackProvenance(datapackModifiedOrAdded, overridesVanilla, source);
    }

    private static boolean isVanillaBuiltinResource(Resource resource) {
        if (resource == null) {
            return false;
        }
        try {
            PackResources pack = resource.source();
            if (pack == null) {
                return false;
            }
            PackLocationInfo info = pack.location();
            if (info != null && "vanilla".equals(info.id())) {
                return true;
            }
            Optional<KnownPack> kp = resource.knownPackInfo();
            if (kp.isPresent() && kp.get().isVanilla()) {
                return true;
            }
            String packId = resource.sourcePackId();
            return "vanilla".equals(packId);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isExternalDatapackResource(Resource resource) {
        if (resource == null) {
            return false;
        }
        try {
            PackResources pack = resource.source();
            if (pack == null) {
                return false;
            }
            PackLocationInfo info = pack.location();
            if (info != null) {
                PackSource src = info.source();
                if (src == PackSource.WORLD || src == PackSource.SERVER) {
                    return true;
                }
                String id = info.id();
                if (id != null && (id.startsWith("file/") || id.startsWith("server/"))) {
                    return true;
                }
            }
            String packId = resource.sourcePackId();
            return packId != null && (packId.startsWith("file/") || packId.startsWith("server/"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String describePackSource(Resource winning, boolean datapackModifiedOrAdded) {
        if (winning == null) {
            return "minecraft_recipe_manager";
        }
        try {
            String packId = winning.sourcePackId();
            if (isVanillaBuiltinResource(winning)) {
                return "vanilla";
            }
            if (isExternalDatapackResource(winning)) {
                return "datapack:" + SnapshotCapture.sanitizeUntrustedInline(packId, 80);
            }
            if (packId != null && packId.startsWith("mod/")) {
                return (datapackModifiedOrAdded ? "mod_override:" : "mod:")
                        + SnapshotCapture.sanitizeUntrustedInline(packId, 80);
            }
            if (packId != null && !packId.isBlank()) {
                return "pack:" + SnapshotCapture.sanitizeUntrustedInline(packId, 80);
            }
        } catch (Throwable ignored) {
            // Fall through safely.
        }
        return "minecraft_recipe_manager";
    }

    private static RecipeRecord extractRecipeRecord(
            RecipeHolder<?> holder,
            HolderLookup.Provider registries,
            Map<ResourceLocation, RecipePackProvenance> provenanceMap,
            Map<String, String> displayNameById,
            Set<String> unsupportedCategories) {
        ResourceLocation recipeLoc = holder.id();
        String recipeId = recipeLoc.toString().toLowerCase(Locale.ROOT);
        String modNamespace = recipeLoc.getNamespace().toLowerCase(Locale.ROOT);
        Recipe<?> recipe = holder.value();

        ResourceLocation typeKey = resolveRecipeTypeKey(recipe);
        String recipeType = typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
        String typeNamespace = typeKey == null ? "" : typeKey.getNamespace().toLowerCase(Locale.ROOT);
        String categoryLabel = typeKey == null ? "recipe" : typeKey.getPath().toLowerCase(Locale.ROOT);

        RecipePackProvenance prov = provenanceMap.getOrDefault(recipeLoc, RecipePackProvenance.RUNTIME_FALLBACK);

        boolean isSpecialOrDynamic = recipe.isSpecial() || recipe instanceof CustomRecipe;
        boolean isSmithingTrim = recipe instanceof SmithingTrimRecipe;
        boolean isVanillaType = "minecraft".equals(typeNamespace);

        // 1. Extract outputs
        List<RecipeOutputSpec> outputs = new ArrayList<>();
        boolean dynamicOutput = false;
        if (isSpecialOrDynamic) {
            dynamicOutput = true;
            outputs.add(RecipeOutputSpec.dynamicOutput(recipeId));
        } else if (isSmithingTrim) {
            dynamicOutput = true;
            outputs.add(RecipeOutputSpec.dynamicOutput("minecraft:armor_trim"));
        } else {
            ItemStack result = null;
            try {
                result = recipe.getResultItem(registries);
            } catch (Throwable ignored) {
                result = ItemStack.EMPTY;
            }
            if (result == null || result.isEmpty()) {
                dynamicOutput = true;
                outputs.add(RecipeOutputSpec.dynamicOutput(recipeId));
            } else {
                ResourceLocation outKey = BuiltInRegistries.ITEM.getKey(result.getItem());
                if (outKey == null || "minecraft:air".equals(outKey.toString())) {
                    dynamicOutput = true;
                    outputs.add(RecipeOutputSpec.dynamicOutput(recipeId));
                } else {
                    String outId = outKey.toString().toLowerCase(Locale.ROOT);
                    String outName = displayNameById.getOrDefault(
                            outId, extractSafeDisplayName(result.getItem(), result, outId));
                    Map<String, Object> outComponents = SnapshotCapture.summarizeStackComponentsForRecipe(result);
                    outputs.add(new RecipeOutputSpec(
                            outId,
                            outName,
                            Math.max(1, result.getCount()),
                            outComponents,
                            false));
                }
            }
        }

        // 2. Extract raw ingredients
        List<Ingredient> rawIngredients = extractRawIngredients(recipe, registries);
        List<RecipeIngredientSpec> extractedSpecs = new ArrayList<>();
        for (int i = 0; i < rawIngredients.size(); i++) {
            Ingredient ing = rawIngredients.get(i);
            if (ing == null || ing.isEmpty()) {
                continue;
            }
            extractedSpecs.add(extractIngredientSpec(ing, i, displayNameById));
        }
        List<RecipeIngredientSpec> collapsedInputs = collapseIdenticalSpecs(extractedSpecs);

        // 3. Probe modded mechanics & classify RecipeSupportLevel honestly
        Set<String> mechanics = new LinkedHashSet<>();
        if (isSpecialOrDynamic) {
            mechanics.add("dynamic_special_crafting");
        }
        if (isSmithingTrim) {
            mechanics.add("dynamic_armor_trim_output");
        }
        if (dynamicOutput && !isSpecialOrDynamic && !isSmithingTrim) {
            mechanics.add("dynamic_or_non_item_output");
        }

        int customUnsupportedCount = 0;
        boolean hasEmptyTagIngredient = false;
        for (RecipeIngredientSpec spec : collapsedInputs) {
            if (spec.customOrUnsupported()) {
                customUnsupportedCount++;
                if (!spec.unsupportedReason().isBlank()) {
                    mechanics.add(spec.unsupportedReason());
                }
            } else if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind()) && spec.alternatives().isEmpty()) {
                hasEmptyTagIngredient = true;
                mechanics.add("unresolved_tag:#" + spec.tagId());
            }
        }

        if (!isVanillaType) {
            collectModdedMachineMechanics(recipe, recipeType, typeNamespace, mechanics);
        }

        boolean isStandardVanillaClass = recipe instanceof CraftingRecipe
                || recipe instanceof AbstractCookingRecipe
                || recipe instanceof StonecutterRecipe
                || recipe instanceof SmithingTransformRecipe
                || recipe instanceof SingleItemRecipe;

        RecipeSupportLevel supportLevel;
        if (isSpecialOrDynamic || isSmithingTrim || dynamicOutput) {
            supportLevel = RecipeSupportLevel.UNSUPPORTED;
        } else if (collapsedInputs.isEmpty()) {
            mechanics.add(isVanillaType ? "no_extractable_ingredients" : "custom_machine_inputs_unextractable");
            if (!isVanillaType) {
                collectModdedMachineMechanics(recipe, recipeType, typeNamespace, mechanics);
            }
            supportLevel = RecipeSupportLevel.UNSUPPORTED;
        } else if (customUnsupportedCount == collapsedInputs.size()) {
            supportLevel = RecipeSupportLevel.UNSUPPORTED;
        } else if (!isVanillaType) {
            // Modded machine recipes with extractable item inputs are NEVER claimed fully SUPPORTED.
            if (mechanics.isEmpty()) {
                mechanics.add("machine_specific:" + recipeType);
            }
            supportLevel = RecipeSupportLevel.PARTIAL;
        } else if (!isStandardVanillaClass || customUnsupportedCount > 0 || hasEmptyTagIngredient) {
            if (mechanics.isEmpty()) {
                mechanics.add("non_standard_recipe_mechanics");
            }
            supportLevel = RecipeSupportLevel.PARTIAL;
        } else {
            supportLevel = RecipeSupportLevel.SUPPORTED;
        }

        unsupportedCategories.addAll(mechanics);
        return new RecipeRecord(
                recipeId,
                recipeType,
                modNamespace,
                categoryLabel,
                supportLevel,
                collapsedInputs,
                outputs,
                prov.datapackModifiedOrAdded(),
                prov.overridesVanilla(),
                List.copyOf(mechanics),
                prov.source());
    }

    private static List<Ingredient> extractRawIngredients(Recipe<?> recipe, HolderLookup.Provider registries) {
        if (recipe instanceof SmithingTransformRecipe || recipe instanceof SmithingTrimRecipe) {
            List<Ingredient> smithing = extractSmithingIngredients(recipe, registries);
            if (!smithing.isEmpty()) {
                return smithing;
            }
        }
        try {
            List<Ingredient> list = recipe.getIngredients();
            return list == null ? List.of() : list;
        } catch (Throwable ex) {
            return List.of();
        }
    }

    private static List<Ingredient> extractSmithingIngredients(Recipe<?> recipe, HolderLookup.Provider registries) {
        // Primary path: public Recipe.CODEC serialization avoids brittle field assumptions.
        try {
            DynamicOps<JsonElement> ops = registries != null
                    ? RegistryOps.create(JsonOps.INSTANCE, registries)
                    : JsonOps.INSTANCE;
            Optional<JsonElement> encoded = Recipe.CODEC.encodeStart(ops, recipe).result();
            if (encoded.isPresent() && encoded.get() instanceof JsonObject obj) {
                List<Ingredient> out = new ArrayList<>(3);
                for (String field : List.of("template", "base", "addition")) {
                    JsonElement el = obj.get(field);
                    if (el != null && !el.isJsonNull()) {
                        Ingredient.CODEC.parse(ops, el).result().ifPresent(out::add);
                    }
                }
                if (!out.isEmpty()) {
                    return out;
                }
            }
        } catch (Throwable ignored) {
            // Fall back to direct package field read if Codec fails in minimal test context.
        }

        // Fallback path for minimal unit test environments without RegistryOps lookup entries.
        List<Ingredient> out = new ArrayList<>(3);
        for (String fieldName : List.of("template", "base", "addition")) {
            try {
                Field f = recipe.getClass().getDeclaredField(fieldName);
                f.setAccessible(true);
                Object val = f.get(recipe);
                if (val instanceof Ingredient ing) {
                    out.add(ing);
                }
            } catch (Throwable ignored) {
                // Skip unavailable field.
            }
        }
        return out;
    }

    static RecipeIngredientSpec extractIngredientSpec(
            Ingredient ingredient, int slotIndex, Map<String, String> displayNameById) {
        return extractIngredientSpec(ingredient, slotIndex, displayNameById, MAX_EXACT_ALTERNATIVES);
    }

    static RecipeIngredientSpec extractIngredientSpec(
            Ingredient ingredient,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives) {
        if (ingredient == null || ingredient.isEmpty()) {
            return new RecipeIngredientSpec(
                    slotIndex, RecipeIngredientSpec.KIND_EMPTY, null, List.of(), 1, false, "", "");
        }
        int effectiveExactMax = Math.max(1, maxExactAlternatives);

        if (ingredient.isCustom()) {
            return extractCustomIngredientSpec(ingredient, slotIndex, displayNameById, effectiveExactMax);
        }

        Ingredient.Value[] values = null;
        try {
            values = ingredient.getValues();
        } catch (Throwable ignored) {
            values = null;
        }

        if (values != null && values.length == 1 && values[0] instanceof Ingredient.TagValue tagVal) {
            String tagId = ItemIdentity.normalizeTagId(tagVal.tag().location().toString());
            // Tag display list stays bounded at 128 because tagToItemIds carries complete membership.
            List<IngredientAlternative> alternatives = extractTagAlternatives(tagVal.tag(), displayNameById);
            return RecipeIngredientSpec.tag(slotIndex, tagId, alternatives, 1);
        }

        boolean[] truncatedOut = new boolean[1];
        List<IngredientAlternative> alternatives =
                extractAlternatives(ingredient, displayNameById, effectiveExactMax, truncatedOut);
        if (alternatives.isEmpty()) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "empty_or_unextractable_ingredient", ingredient.toString());
        }
        if (truncatedOut[0]) {
            String rawSummary = buildAlternativesSummary(values, alternatives);
            return new RecipeIngredientSpec(
                    slotIndex,
                    RecipeIngredientSpec.KIND_ALTERNATIVES,
                    null,
                    alternatives,
                    1,
                    true,
                    "alternatives_truncated",
                    rawSummary);
        }
        if (alternatives.size() == 1 && (values == null || values.length <= 1)) {
            IngredientAlternative sole = alternatives.get(0);
            if (sole.requiredComponents().isEmpty()) {
                return RecipeIngredientSpec.item(slotIndex, sole.itemId(), sole.displayName(), 1);
            }
            return new RecipeIngredientSpec(
                    slotIndex,
                    RecipeIngredientSpec.KIND_ITEM,
                    null,
                    alternatives,
                    1,
                    false,
                    "",
                    sole.itemId() + "[components]");
        }

        String rawSummary = buildAlternativesSummary(values, alternatives);
        return new RecipeIngredientSpec(
                slotIndex,
                RecipeIngredientSpec.KIND_ALTERNATIVES,
                null,
                alternatives,
                1,
                false,
                "",
                rawSummary);
    }

    private static RecipeIngredientSpec extractCustomIngredientSpec(
            Ingredient ingredient,
            int slotIndex,
            Map<String, String> displayNameById,
            int maxExactAlternatives) {
        ICustomIngredient custom = null;
        try {
            custom = ingredient.getCustomIngredient();
        } catch (Throwable ex) {
            return RecipeIngredientSpec.unsupported(
                    slotIndex, "custom_ingredient_access_error", safeReason(ex));
        }
        if (custom == null) {
            return RecipeIngredientSpec.unsupported(slotIndex, "custom_ingredient_null", "custom");
        }

        String customClass = custom.getClass().getName();
        String lowerClass = customClass.toLowerCase(Locale.ROOT);

        if (custom instanceof CompoundIngredient compound) {
            List<Ingredient> children = compound.children();
            if (children != null && children.size() == 1) {
                return extractIngredientSpec(children.get(0), slotIndex, displayNameById, maxExactAlternatives);
            }
            List<IngredientAlternative> combined = new ArrayList<>();
            Set<String> dedup = new LinkedHashSet<>();
            boolean truncated = false;
            if (children != null) {
                for (Ingredient child : children) {
                    RecipeIngredientSpec childSpec =
                            extractIngredientSpec(child, slotIndex, displayNameById, maxExactAlternatives);
                    if (childSpec.customOrUnsupported()) {
                        return RecipeIngredientSpec.unsupported(
                                slotIndex, childSpec.unsupportedReason(), "compound:" + childSpec.rawSummary());
                    }
                    for (IngredientAlternative alt : childSpec.alternatives()) {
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
                    if (truncated) {
                        break;
                    }
                }
            }
            if (!combined.isEmpty()) {
                return new RecipeIngredientSpec(
                        slotIndex,
                        RecipeIngredientSpec.KIND_ALTERNATIVES,
                        null,
                        combined,
                        1,
                        truncated,
                        truncated ? "alternatives_truncated" : "",
                        buildAlternativesSummary(null, combined));
            }
        }

        // Standard NeoForge DataComponentIngredient / DifferenceIngredient / IntersectionIngredient
        // or extractable custom ingredients
        boolean isKnownSafeCustom = custom instanceof DataComponentIngredient
                || customClass.startsWith("net.neoforged.neoforge.common.crafting.");
        boolean impliesUnsupportedMechanic = lowerClass.contains("fluid")
                || lowerClass.contains("gas")
                || lowerClass.contains("chemical")
                || lowerClass.contains("energy");

        boolean[] truncatedOut = new boolean[1];
        List<IngredientAlternative> alternatives =
                extractAlternatives(ingredient, displayNameById, maxExactAlternatives, truncatedOut);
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
                        buildAlternativesSummary(null, alternatives));
            }
            if (isKnownSafeCustom || custom instanceof DataComponentIngredient) {
                String kind = alternatives.size() == 1
                        ? RecipeIngredientSpec.KIND_ITEM
                        : RecipeIngredientSpec.KIND_ALTERNATIVES;
                String summary = alternatives.size() == 1
                        ? alternatives.get(0).itemId()
                                + (alternatives.get(0).requiredComponents().isEmpty() ? "" : "[components]")
                        : buildAlternativesSummary(null, alternatives);
                return new RecipeIngredientSpec(
                        slotIndex, kind, null, alternatives, 1, false, "", summary);
            }
            // Third-party custom ingredient whose items are enumerable, but predicate may have extra checks
            return new RecipeIngredientSpec(
                    slotIndex,
                    alternatives.size() == 1
                            ? RecipeIngredientSpec.KIND_ITEM
                            : RecipeIngredientSpec.KIND_ALTERNATIVES,
                    null,
                    alternatives,
                    1,
                    true,
                    "custom_ingredient:" + custom.getClass().getSimpleName(),
                    buildAlternativesSummary(null, alternatives));
        }

        String reason = impliesUnsupportedMechanic
                ? "custom_ingredient_non_item_mechanic:" + custom.getClass().getSimpleName()
                : "custom_ingredient_unextractable:" + custom.getClass().getSimpleName();
        return RecipeIngredientSpec.unsupported(slotIndex, reason, custom.getClass().getSimpleName());
    }

    private static List<IngredientAlternative> extractTagAlternatives(
            TagKey<Item> tagKey, Map<String, String> displayNameById) {
        if (tagKey == null) {
            return List.of();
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
                String displayName = displayNameById.getOrDefault(
                        itemId, extractSafeDisplayName(item, new ItemStack(item), itemId));
                out.add(IngredientAlternative.of(itemId, displayName));
                if (out.size() >= MAX_TAG_DISPLAY_ALTERNATIVES) {
                    break;
                }
            }
        } catch (Throwable ignored) {
            // Return empty alternatives when tag cannot be resolved.
        }
        return out;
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

    private static List<IngredientAlternative> extractAlternatives(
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
        List<IngredientAlternative> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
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
            String displayName = displayNameById.getOrDefault(
                    itemId, extractSafeDisplayName(stack.getItem(), stack, itemId));
            Map<String, Object> reqComponents = SnapshotCapture.summarizeStackComponentsForRecipe(stack);
            String dedupKey = itemId + "|" + reqComponents;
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
        return out;
    }

    private static String buildAlternativesSummary(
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
            for (IngredientAlternative alt : alternatives) {
                parts.add(alt.itemId());
                if (parts.size() >= 6) {
                    break;
                }
            }
        }
        String joined = String.join(" | ", parts);
        if (alternatives.size() > parts.size()) {
            joined += " (+" + (alternatives.size() - parts.size()) + " more)";
        }
        return SnapshotCapture.truncate(joined, 180);
    }

    private static List<RecipeIngredientSpec> collapseIdenticalSpecs(List<RecipeIngredientSpec> specs) {
        if (specs.isEmpty()) {
            return List.of();
        }
        Map<String, RecipeIngredientSpec> grouped = new LinkedHashMap<>();
        for (RecipeIngredientSpec spec : specs) {
            if (spec == null || RecipeIngredientSpec.KIND_EMPTY.equals(spec.kind())) {
                continue;
            }
            String key = spec.kind()
                    + "|" + Objects.toString(spec.tagId(), "")
                    + "|" + spec.customOrUnsupported()
                    + "|" + spec.unsupportedReason()
                    + "|" + (spec.customOrUnsupported() ? spec.rawSummary() : "")
                    + "|" + spec.alternatives();
            RecipeIngredientSpec existing = grouped.get(key);
            if (existing == null) {
                grouped.put(key, spec);
            } else {
                int mergedCount = Math.min(999, existing.count() + spec.count());
                grouped.put(key, new RecipeIngredientSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.tagId(),
                        existing.alternatives(),
                        mergedCount,
                        existing.customOrUnsupported(),
                        existing.unsupportedReason(),
                        existing.rawSummary()));
            }
        }
        return List.copyOf(grouped.values());
    }

    private static void collectModdedMachineMechanics(
            Recipe<?> recipe, String recipeType, String typeNamespace, Set<String> out) {
        out.add("machine_specific:" + recipeType);
        String lowerType = recipeType.toLowerCase(Locale.ROOT);

        // Safe reflection probes for common mod recipe fields (Create, Farmer's Delight, etc.)
        if (hasNonEmptyCollectionMethod(recipe, "getFluidIngredients")
                || hasNonEmptyCollectionMethod(recipe, "getFluidResults")
                || containsAny(lowerType, "fluid", "filling", "emptying", "washing", "splashing",
                        "dissolution", "evaporating", "rotary", "separating", "crystallizing")) {
            out.add("fluid_mechanics");
        }
        if (containsAny(lowerType, "chemical", "gas", "infus", "inject", "purify", "oxidiz",
                "pigment", "nucleo", "activat", "centrifug", "slurry")) {
            out.add("gas_or_chemical_mechanics");
        }
        if ("create".equals(typeNamespace)) {
            out.add("kinetic_energy");
        } else if ("mekanism".equals(typeNamespace)
                || containsAny(lowerType, "energy", "energiz", "crush", "enrich", "compress",
                        "combin", "saw", "smelt", "reaction")) {
            out.add("energy_required");
        }
        if (containsAny(lowerType, "mechanical_crafting", "sequenced_assembly", "multiblock",
                "nucleo", "sps", "boiler", "reaction")) {
            out.add("multiblock");
        }
        if (hasNonNoneHeat(recipe) || "farmersdelight:cooking".equals(lowerType)) {
            out.add("heat_required");
        }
        if ("farmersdelight:cutting".equals(lowerType) || hasMethod(recipe, "getTool")) {
            out.add("tool_action_required");
        }
        if (hasChanceOrMultiRollableOutputs(recipe)) {
            out.add("chance_based_output");
        }
        if ("apotheosis".equals(typeNamespace)
                || "apothic_enchanting".equals(typeNamespace)
                || "apothic_spawners".equals(typeNamespace)) {
            out.add("modded_altar_or_enchanting_mechanics");
        }
    }

    private static boolean hasNonEmptyCollectionMethod(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            Object res = m.invoke(target);
            return res instanceof Collection<?> col && !col.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasMethod(Object target, String methodName) {
        try {
            target.getClass().getMethod(methodName);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasNonNoneHeat(Object recipe) {
        try {
            Method m = recipe.getClass().getMethod("getRequiredHeat");
            Object heat = m.invoke(recipe);
            return heat != null && !"NONE".equalsIgnoreCase(heat.toString());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasChanceOrMultiRollableOutputs(Object recipe) {
        try {
            Method m = recipe.getClass().getMethod("getRollableResults");
            Object res = m.invoke(recipe);
            if (!(res instanceof Collection<?> col) || col.isEmpty()) {
                return false;
            }
            if (col.size() > 1) {
                return true;
            }
            Object first = col.iterator().next();
            if (first != null) {
                try {
                    Method getChance = first.getClass().getMethod("getChance");
                    Object chanceObj = getChance.invoke(first);
                    if (chanceObj instanceof Number n && n.floatValue() < 0.999F) {
                        return true;
                    }
                } catch (Throwable ignored) {
                    // Ignore if ProcessingOutput signature differs.
                }
            }
        } catch (Throwable ignored) {
            // Not a rollable-output recipe.
        }
        return false;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static ResourceLocation resolveRecipeTypeKey(Recipe<?> recipe) {
        if (recipe == null || recipe.getType() == null) {
            return null;
        }
        ResourceLocation registered = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        if (registered != null) {
            return registered;
        }
        String raw = recipe.getType().toString();
        return raw == null ? null : ResourceLocation.tryParse(raw.trim());
    }

    private static String resolveRecipeTypeId(Recipe<?> recipe) {
        try {
            ResourceLocation typeKey = resolveRecipeTypeKey(recipe);
            return typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "unknown";
        }
    }

    private static String safeReason(Throwable ex) {
        if (ex == null) {
            return "unknown_error";
        }
        String name = ex.getClass().getSimpleName();
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return name;
        }
        return SnapshotCapture.truncate(name + ":" + SnapshotCapture.sanitizeUntrustedInline(msg, 80), 100);
    }

    public static RecipeCoverageReport captureRecipeCoverageReport(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            ResourceManager resourceManager) {
        Map<String, TreeSet<String>> ignoredTags = new TreeMap<>();
        Map<String, String> displayNameById = new LinkedHashMap<>();
        List<String> ignoredReasons = new ArrayList<>();
        captureRegisteredItems(registries, ignoredTags, displayNameById, ignoredReasons);
        Map<ResourceLocation, RecipePackProvenance> provenanceMap = inspectRecipeProvenance(resourceManager);

        if (recipeManager == null) {
            return new RecipeCoverageReport(0, 0, 0, 0, List.of());
        }
        List<RecipeHolder<?>> sortedHolders = new ArrayList<>(recipeManager.getRecipes());
        sortedHolders.sort(Comparator.comparing(h -> h.id().toString()));

        record BucketKey(
                String modNamespace,
                String recipeType,
                String recipeSerializer,
                RecipeSupportLevel supportLevel,
                boolean isSpecial,
                boolean isCustomRecipe,
                String primaryReason) {}

        Map<BucketKey, List<String>> sampleIdsByKey = new LinkedHashMap<>();
        Map<BucketKey, Integer> countByKey = new LinkedHashMap<>();
        int supported = 0;
        int partial = 0;
        int unsupported = 0;

        for (RecipeHolder<?> holder : sortedHolders) {
            if (holder == null || holder.id() == null || holder.value() == null) {
                continue;
            }
            Recipe<?> recipe = holder.value();
            Set<String> localMechs = new TreeSet<>();
            RecipeRecord record = extractRecipeRecord(
                    holder, registries, provenanceMap, displayNameById, localMechs);
            switch (record.supportLevel()) {
                case SUPPORTED -> supported++;
                case PARTIAL -> partial++;
                case UNSUPPORTED -> unsupported++;
            }
            ResourceLocation serKey = null;
            try {
                serKey = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
            } catch (Throwable ignored) {
                serKey = null;
            }
            String serializerId = serKey == null
                    ? recipe.getClass().getSimpleName()
                    : serKey.toString().toLowerCase(Locale.ROOT);
            String primaryReason = record.unsupportedMechanics().isEmpty()
                    ? record.supportLevel().name().toLowerCase(Locale.ROOT)
                    : record.unsupportedMechanics().get(0);
            BucketKey key = new BucketKey(
                    record.modNamespace(),
                    record.recipeType(),
                    serializerId,
                    record.supportLevel(),
                    recipe.isSpecial(),
                    recipe instanceof CustomRecipe,
                    primaryReason);
            countByKey.merge(key, 1, Integer::sum);
            List<String> samples = sampleIdsByKey.computeIfAbsent(key, ignored -> new ArrayList<>());
            if (samples.size() < 3) {
                samples.add(record.recipeId());
            }
        }

        List<RecipeSerializerBucket> buckets = new ArrayList<>(countByKey.size());
        for (Map.Entry<BucketKey, Integer> entry : countByKey.entrySet()) {
            BucketKey k = entry.getKey();
            buckets.add(new RecipeSerializerBucket(
                    k.modNamespace(),
                    k.recipeType(),
                    k.recipeSerializer(),
                    k.supportLevel(),
                    k.isSpecial(),
                    k.isCustomRecipe(),
                    k.primaryReason(),
                    entry.getValue(),
                    List.copyOf(sampleIdsByKey.getOrDefault(k, List.of()))));
        }
        buckets.sort(Comparator.comparingInt(RecipeSerializerBucket::count).reversed()
                .thenComparing(RecipeSerializerBucket::modNamespace)
                .thenComparing(RecipeSerializerBucket::recipeSerializer));
        return new RecipeCoverageReport(
                supported + partial + unsupported,
                supported,
                partial,
                unsupported,
                List.copyOf(buckets));
    }

    public record RecipeCoverageReport(
            int totalRecipes,
            int supportedCount,
            int partialCount,
            int unsupportedCount,
            List<RecipeSerializerBucket> buckets) {}

    public record RecipeSerializerBucket(
            String modNamespace,
            String recipeType,
            String recipeSerializer,
            RecipeSupportLevel supportLevel,
            boolean isSpecial,
            boolean isCustomRecipe,
            String primaryReason,
            int count,
            List<String> sampleRecipeIds) {}

    record RecipePackProvenance(boolean datapackModifiedOrAdded, boolean overridesVanilla, String source) {
        static final RecipePackProvenance RUNTIME_FALLBACK =
                new RecipePackProvenance(false, false, "minecraft_recipe_manager");
    }
}
