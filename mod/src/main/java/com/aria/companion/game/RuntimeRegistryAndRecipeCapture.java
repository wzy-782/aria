package com.aria.companion.game;

import com.aria.companion.game.recipe.BoundedRecipeCodecExtractor;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.RecipeCaptureContext;
import com.aria.companion.game.recipe.RecipeFilterPolicy;
import com.aria.companion.game.recipe.mods.ModRecipeInterpreters;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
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
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.neoforged.fml.loading.FMLEnvironment;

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
    private static final int MAX_EXACT_ALTERNATIVES = 4096;
    private static final int MAX_CACHED_RECIPE_RECORDS = 32768;
    private static final Map<Integer, List<CachedRecipeEntry>> RECIPE_RECORD_CACHE = new LinkedHashMap<>();
    private static final Object ITEM_CACHE_LOCK = new Object();
    private static SortedItemsCache sortedItemsCache;
    private static ItemMetaCache itemMetaCache;
    private static volatile RecipeCaptureContext.CaptureWorkStats lastCaptureWorkStats =
            RecipeCaptureContext.CaptureWorkStats.EMPTY;

    private static final ClassValue<ModdedRecipeClassProbe> MODDED_RECIPE_PROBES = new ClassValue<>() {
        @Override
        protected ModdedRecipeClassProbe computeValue(Class<?> type) {
            return new ModdedRecipeClassProbe(
                    findNoArgMethod(type, "getFluidIngredients"),
                    findNoArgMethod(type, "getFluidResults"),
                    findNoArgMethod(type, "getRequiredHeat"),
                    findNoArgMethod(type, "getTool") != null,
                    findNoArgMethod(type, "getRollableResults"));
        }
    };

    private static final ClassValue<Optional<Method>> CHANCE_METHOD_CACHE = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            return Optional.ofNullable(findNoArgMethod(type, "getChance"));
        }
    };

    private RuntimeRegistryAndRecipeCapture() {}

    /**
     * Returns deterministic work-counting statistics from the most recent {@link #captureFrom}
     * invocation (for regression testing without wall-clock assertions).
     */
    public static RecipeCaptureContext.CaptureWorkStats lastCaptureWorkStats() {
        return lastCaptureWorkStats;
    }

    static void clearItemMetadataCacheForTesting() {
        synchronized (ITEM_CACHE_LOCK) {
            sortedItemsCache = null;
            itemMetaCache = null;
        }
    }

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

        // 0. Capture installed mod metadata from active FML ModList (gracefully empty if unavailable).
        List<InstalledModMetadata> installedMods = InstalledModMetadataCapture.captureInstalledMods();

        // 1. Capture registered items + tags + tagToItemIds deterministically.
        Map<String, TreeSet<String>> tagToItemIdsMutable = new TreeMap<>();
        Map<String, String> displayNameById = new LinkedHashMap<>(Math.max(16, BuiltInRegistries.ITEM.size() * 2));
        RecipeCaptureContext captureCtx = new RecipeCaptureContext(registries, displayNameById);
        List<ItemIdentity> registeredItems;
        Map<String, List<String>> tagToItemIds;
        List<RecipeRecord> loadedRecipes;
        try (RecipeCaptureContext.Scope ignoredScope = captureCtx.enter()) {
            registeredItems = captureRegisteredItems(
                    registries, tagToItemIdsMutable, displayNameById, unknownReasons, captureCtx);

            tagToItemIds = new LinkedHashMap<>(tagToItemIdsMutable.size() * 2);
            for (Map.Entry<String, TreeSet<String>> entry : tagToItemIdsMutable.entrySet()) {
                tagToItemIds.put(entry.getKey(), List.copyOf(entry.getValue()));
            }

            // 2. Inspect datapack/mod pack provenance for active recipe JSON resources.
            Map<ResourceLocation, RecipePackProvenance> provenanceMap =
                    inspectRecipeProvenance(resourceManager, captureCtx);

            // 3. Extract all loaded recipes from RecipeManager (already reflects datapack removals/replacements).
            long contextFingerprint =
                    computeContextFingerprint(tagToItemIdsMutable, registeredItems.size(), registries);
            loadedRecipes = extractAllRecipeRecords(
                    recipeManager,
                    registries,
                    provenanceMap,
                    displayNameById,
                    contextFingerprint,
                    unsupportedCategories,
                    unknownReasons,
                    null,
                    captureCtx);
        } finally {
            lastCaptureWorkStats = captureCtx.snapshotStats();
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
                unknownReasons,
                installedMods);
    }

    private static SortedItemsCache getOrBuildSortedItemsCache() {
        int currentSize = BuiltInRegistries.ITEM.size();
        synchronized (ITEM_CACHE_LOCK) {
            if (sortedItemsCache != null && sortedItemsCache.registrySize() == currentSize) {
                return sortedItemsCache;
            }
        }
        List<ResourceLocation> sortedKeys = new ArrayList<>(BuiltInRegistries.ITEM.keySet());
        sortedKeys.sort(Comparator.comparing(ResourceLocation::toString));

        List<SortedItemEntry> entries = new ArrayList<>(sortedKeys.size());
        IdentityHashMap<Item, String> itemToId = new IdentityHashMap<>(Math.max(16, sortedKeys.size()));
        for (ResourceLocation key : sortedKeys) {
            if (key == null) {
                continue;
            }
            String itemId = key.toString().toLowerCase(Locale.ROOT);
            String namespace = key.getNamespace().toLowerCase(Locale.ROOT);
            String path = key.getPath().toLowerCase(Locale.ROOT);
            Item item = null;
            boolean lookupFailed = false;
            try {
                item = BuiltInRegistries.ITEM.get(key);
            } catch (Throwable ex) {
                lookupFailed = true;
            }
            entries.add(new SortedItemEntry(key, item, itemId, namespace, path, lookupFailed));
            if (item != null && !lookupFailed) {
                itemToId.put(item, itemId);
            }
        }
        SortedItemsCache built = new SortedItemsCache(currentSize, List.copyOf(entries), itemToId);
        synchronized (ITEM_CACHE_LOCK) {
            sortedItemsCache = built;
        }
        return built;
    }

    private static IdentityHashMap<Item, BaseItemMeta> getOrBuildItemMetaCache(
            SortedItemsCache sorted,
            HolderLookup.Provider registries,
            boolean dedicatedServer,
            RecipeCaptureContext ctx) {
        boolean nullRegistries = registries == null;
        synchronized (ITEM_CACHE_LOCK) {
            if (itemMetaCache != null
                    && itemMetaCache.dedicatedServer() == dedicatedServer
                    && itemMetaCache.registrySize() == sorted.registrySize()
                    && itemMetaCache.nullRegistries() == nullRegistries
                    && (nullRegistries || itemMetaCache.registriesRef().get() == registries)) {
                return itemMetaCache.byItem();
            }
        }
        Item.TooltipContext tooltipContext =
                registries != null ? Item.TooltipContext.of(registries) : Item.TooltipContext.EMPTY;
        IdentityHashMap<Item, BaseItemMeta> byItem = new IdentityHashMap<>(Math.max(16, sorted.entries().size()));
        List<Component> reusableHoverLines = new ArrayList<>(8);

        for (SortedItemEntry entry : sorted.entries()) {
            if (entry.lookupFailed() || entry.item() == null) {
                continue;
            }
            Item item = entry.item();
            ItemStack defaultStack = ItemStack.EMPTY;
            try {
                defaultStack = new ItemStack(item);
            } catch (Throwable ignored) {
                // Some special items may fail default stack creation outside full world init.
            }
            String displayName = extractSafeDisplayName(item, defaultStack, entry.itemId());
            String description = extractSafeItemDescription(
                    item, defaultStack, entry.namespace(), displayName, tooltipContext, dedicatedServer, reusableHoverLines);
            byItem.put(item, new BaseItemMeta(displayName, description));
            if (ctx != null) {
                ctx.recordItemMetaCacheMiss();
            }
        }

        ItemMetaCache built = new ItemMetaCache(
                nullRegistries,
                nullRegistries ? null : new WeakReference<>(registries),
                dedicatedServer,
                sorted.registrySize(),
                byItem);
        synchronized (ITEM_CACHE_LOCK) {
            itemMetaCache = built;
        }
        return byItem;
    }

    private static List<ItemIdentity> captureRegisteredItems(
            HolderLookup.Provider registries,
            Map<String, TreeSet<String>> tagToItemIdsMutable,
            Map<String, String> displayNameById,
            List<String> unknownReasons,
            RecipeCaptureContext ctx) {
        SortedItemsCache sorted = getOrBuildSortedItemsCache();
        List<SortedItemEntry> entries = sorted.entries();
        IdentityHashMap<Item, String> itemToId = sorted.itemToId();
        boolean dedicatedServer = isDedicatedServerDist();

        // 1. Freshly sweep live BuiltInRegistries.ITEM.getTags() on EVERY capture (never cached across reloads).
        boolean sawRegistryTags = false;
        try {
            BuiltInRegistries.ITEM.getTags().forEach((Pair<TagKey<Item>, HolderSet.Named<Item>> pair) -> {
                String normTag = ItemIdentity.normalizeTagId(pair.getFirst().location().toString());
                if (normTag.isEmpty()) {
                    return;
                }
                TreeSet<String> members = tagToItemIdsMutable.computeIfAbsent(normTag, ignored -> new TreeSet<>());
                for (Holder<Item> member : pair.getSecond()) {
                    String fastId = null;
                    try {
                        fastId = itemToId.get(member.value());
                    } catch (Throwable ignored) {
                        fastId = null;
                    }
                    if (fastId != null) {
                        members.add(fastId);
                    } else {
                        member.unwrapKey().ifPresent(rk -> members.add(rk.location().toString().toLowerCase(Locale.ROOT)));
                    }
                }
            });
            sawRegistryTags = !tagToItemIdsMutable.isEmpty();
        } catch (Throwable ignored) {
            sawRegistryTags = false;
        }

        // Build per-item sorted tag lists directly from the already-sorted TreeMap tagToItemIdsMutable.
        Map<String, List<String>> itemTagsByItemId = sawRegistryTags
                ? new HashMap<>(Math.max(16, entries.size() * 2))
                : null;
        if (sawRegistryTags) {
            for (Map.Entry<String, TreeSet<String>> tagEntry : tagToItemIdsMutable.entrySet()) {
                String normTag = tagEntry.getKey();
                for (String memberId : tagEntry.getValue()) {
                    itemTagsByItemId.computeIfAbsent(memberId, ignored -> new ArrayList<>(4)).add(normTag);
                }
            }
        }

        // 2. Reuse immutable base (displayName, description) keyed by (Item, registries, dist); live tags are always fresh.
        boolean cacheWasWarm = false;
        synchronized (ITEM_CACHE_LOCK) {
            cacheWasWarm = itemMetaCache != null
                    && itemMetaCache.dedicatedServer() == dedicatedServer
                    && itemMetaCache.registrySize() == sorted.registrySize()
                    && itemMetaCache.nullRegistries() == (registries == null)
                    && (registries == null || itemMetaCache.registriesRef().get() == registries);
        }
        IdentityHashMap<Item, BaseItemMeta> metaByItem =
                getOrBuildItemMetaCache(sorted, registries, dedicatedServer, ctx);

        List<ItemIdentity> items = new ArrayList<>(entries.size());
        for (SortedItemEntry entry : entries) {
            String itemId = entry.itemId();
            if (entry.lookupFailed() || entry.item() == null) {
                unknownReasons.add("item_lookup_error:" + itemId);
                items.add(new ItemIdentity(itemId, entry.namespace(), entry.path(), itemId, "", List.of(), true));
                displayNameById.put(itemId, itemId);
                continue;
            }

            List<String> itemTagsList;
            if (sawRegistryTags) {
                List<String> rawTags = itemTagsByItemId.get(itemId);
                itemTagsList = (rawTags == null || rawTags.isEmpty()) ? List.of() : List.copyOf(rawTags);
            } else {
                Set<String> itemTags = new TreeSet<>();
                try {
                    Optional<Holder.Reference<Item>> holderOpt = BuiltInRegistries.ITEM.getHolder(entry.key());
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
                itemTagsList = itemTags.isEmpty() ? List.of() : List.copyOf(itemTags);
            }

            BaseItemMeta meta = metaByItem.get(entry.item());
            String displayName;
            String description;
            if (meta != null) {
                displayName = meta.displayName();
                description = meta.description();
                if (cacheWasWarm && ctx != null) {
                    ctx.recordItemMetaCacheHit();
                }
            } else {
                displayName = itemId;
                description = "";
            }
            displayNameById.put(itemId, displayName);
            items.add(new ItemIdentity(
                    itemId,
                    entry.namespace(),
                    entry.path(),
                    displayName,
                    description,
                    itemTagsList,
                    true));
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
            Item.TooltipContext tooltipContext,
            boolean dedicatedServer,
            List<Component> reusableHoverLines) {
        if (item == null || stack == null || stack.isEmpty()) {
            return "";
        }
        List<String> fragments = null;
        Set<String> seen = null;

        // 1. Common-safe Item.appendHoverText (never invokes client-only ItemTooltipEvent or net.minecraft.client.*).
        // On Dist.DEDICATED_SERVER, third-party mod items (e.g., Create/Apotheosis) may reference
        // client-only LocalPlayer inside appendHoverText, triggering RuntimeDistCleaner ERROR logs;
        // preserve appendHoverText for vanilla ("minecraft") items and always extract DataComponents below.
        if (shouldInvokeAppendHoverText(itemNamespace, dedicatedServer)) {
            try {
                reusableHoverLines.clear();
                item.appendHoverText(stack, tooltipContext, reusableHoverLines, TooltipFlag.NORMAL);
                for (int i = 0; i < reusableHoverLines.size(); i++) {
                    if (fragments != null && fragments.size() >= MAX_TOOLTIP_LINES) {
                        break;
                    }
                    Component line = reusableHoverLines.get(i);
                    if (line == null) {
                        continue;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 120);
                    if (!clean.isEmpty() && !clean.equals(displayName)) {
                        if (seen == null) {
                            seen = new LinkedHashSet<>(4);
                            fragments = new ArrayList<>(4);
                        }
                        if (seen.add(clean)) {
                            fragments.add(clean);
                        }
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
                    if (fragments != null && fragments.size() >= MAX_TOOLTIP_LINES) {
                        break;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 120);
                    if (!clean.isEmpty() && !clean.equals(displayName)) {
                        if (seen == null) {
                            seen = new LinkedHashSet<>(4);
                            fragments = new ArrayList<>(4);
                        }
                        if (seen.add(clean)) {
                            fragments.add(clean);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Keep safe on non-standard components.
        }

        // 3. Common-safe food / durability hints if no explicit tooltip lines exist.
        if (fragments == null || fragments.isEmpty()) {
            try {
                FoodProperties food = stack.getFoodProperties(null);
                if (food == null) {
                    food = stack.get(DataComponents.FOOD);
                }
                if (food != null) {
                    if (fragments == null) {
                        fragments = new ArrayList<>(2);
                    }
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
                    if (fragments == null) {
                        fragments = new ArrayList<>(2);
                    }
                    fragments.add("durability=" + stack.getMaxDamage());
                }
            } catch (Throwable ignored) {
                // Ignore custom damageable checks.
            }
        }

        if (fragments == null || fragments.isEmpty()) {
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
        return inspectRecipeProvenance(resourceManager, RecipeCaptureContext.current());
    }

    private static Map<ResourceLocation, RecipePackProvenance> inspectRecipeProvenance(
            ResourceManager resourceManager, RecipeCaptureContext ctx) {
        if (resourceManager == null) {
            return Map.of();
        }
        try {
            FileToIdConverter converter = FileToIdConverter.json("recipe");
            Map<ResourceLocation, List<Resource>> stacks = converter.listMatchingResourceStacks(resourceManager);
            if (stacks.isEmpty()) {
                return Map.of();
            }
            Map<ResourceLocation, RecipePackProvenance> out =
                    new HashMap<>(Math.max(16, (int) (stacks.size() / 0.75f) + 1));
            IdentityHashMap<PackResources, CachedPackMeta> packCache = new IdentityHashMap<>(32);
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                List<Resource> stack = entry.getValue();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                ResourceLocation recipeId = converter.fileToId(entry.getKey());
                out.put(recipeId, classifyResourceStackCached(recipeId, stack, true, packCache, ctx));
            }
            return out;
        } catch (Throwable ignored) {
            // Fall back cleanly if ResourceManager is minimal or throws.
            return Map.of();
        }
    }

    private static CachedPackMeta resolvePackMeta(
            Resource resource, IdentityHashMap<PackResources, CachedPackMeta> packCache, RecipeCaptureContext ctx) {
        if (resource == null) {
            return CachedPackMeta.FALLBACK;
        }
        PackResources pack;
        try {
            pack = resource.source();
        } catch (Throwable ignored) {
            pack = null;
        }
        if (pack == null) {
            return CachedPackMeta.FALLBACK;
        }
        CachedPackMeta cached = packCache.get(pack);
        if (cached != null) {
            return cached;
        }
        boolean isVanilla = isVanillaBuiltinResource(resource);
        boolean isExternalDatapack = isExternalDatapackResource(resource);
        String sourceNormal;
        String sourceModified;
        if (isVanilla) {
            sourceNormal = "vanilla";
            sourceModified = "vanilla";
        } else {
            String packId;
            try {
                packId = resource.sourcePackId();
            } catch (Throwable ignored) {
                packId = null;
            }
            if (isExternalDatapack) {
                String clean = SnapshotCapture.sanitizeUntrustedInline(packId, 80);
                if (ctx != null) {
                    ctx.recordProvenanceUniquePackSanitized();
                }
                sourceNormal = "datapack:" + clean;
                sourceModified = sourceNormal;
            } else if (packId != null && packId.startsWith("mod/")) {
                String clean = SnapshotCapture.sanitizeUntrustedInline(packId, 80);
                if (ctx != null) {
                    ctx.recordProvenanceUniquePackSanitized();
                }
                sourceNormal = "mod:" + clean;
                sourceModified = "mod_override:" + clean;
            } else if (packId != null && !packId.isBlank()) {
                String clean = SnapshotCapture.sanitizeUntrustedInline(packId, 80);
                if (ctx != null) {
                    ctx.recordProvenanceUniquePackSanitized();
                }
                sourceNormal = "pack:" + clean;
                sourceModified = sourceNormal;
            } else {
                sourceNormal = "minecraft_recipe_manager";
                sourceModified = "minecraft_recipe_manager";
            }
        }
        CachedPackMeta built = new CachedPackMeta(
                isVanilla,
                isExternalDatapack,
                new RecipePackProvenance(false, false, sourceNormal),
                new RecipePackProvenance(true, false, sourceModified),
                new RecipePackProvenance(true, true, sourceModified));
        packCache.put(pack, built);
        return built;
    }

    private static RecipePackProvenance classifyResourceStackCached(
            ResourceLocation recipeId,
            List<Resource> stack,
            boolean ascendingPriority,
            IdentityHashMap<PackResources, CachedPackMeta> packCache,
            RecipeCaptureContext ctx) {
        if (stack == null || stack.isEmpty()) {
            return RecipePackProvenance.RUNTIME_FALLBACK;
        }
        int size = stack.size();
        Resource winning = ascendingPriority ? stack.get(size - 1) : stack.get(0);
        CachedPackMeta winningMeta = resolvePackMeta(winning, packCache, ctx);
        boolean winningIsVanilla = winningMeta.isVanilla();
        boolean winningIsDatapack = winningMeta.isExternalDatapack();
        boolean overridden = size > 1;
        boolean hasVanillaBase = winningIsVanilla;
        if (!hasVanillaBase && overridden) {
            for (int i = 0; i < size; i++) {
                if (resolvePackMeta(stack.get(i), packCache, ctx).isVanilla()) {
                    hasVanillaBase = true;
                    break;
                }
            }
        }
        boolean inMinecraftNamespace = recipeId != null && "minecraft".equals(recipeId.getNamespace());

        boolean datapackModifiedOrAdded = winningIsDatapack
                || (overridden && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla);
        boolean overridesVanilla = (hasVanillaBase && !winningIsVanilla)
                || (inMinecraftNamespace && !winningIsVanilla && overridden);

        if (!datapackModifiedOrAdded && !overridesVanilla) {
            return winningMeta.normalProv();
        }
        if (datapackModifiedOrAdded && !overridesVanilla) {
            return winningMeta.modifiedProv();
        }
        if (datapackModifiedOrAdded && overridesVanilla) {
            return winningMeta.overrideVanillaProv();
        }
        return new RecipePackProvenance(false, true, winningMeta.normalProv().source());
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

    private static List<RecipeRecord> extractAllRecipeRecords(
            RecipeManager recipeManager,
            HolderLookup.Provider registries,
            Map<ResourceLocation, RecipePackProvenance> provenanceMap,
            Map<String, String> displayNameById,
            long contextFingerprint,
            Set<String> unsupportedCategories,
            List<String> unknownReasons,
            List<ExtractedHolderRecord> holderRecordsOut,
            RecipeCaptureContext ctx) {
        if (recipeManager == null) {
            unknownReasons.add("recipe_manager_unavailable");
            return new ArrayList<>();
        }
        Collection<RecipeHolder<?>> rawHolders;
        try {
            rawHolders = recipeManager.getRecipes();
        } catch (Throwable ex) {
            unknownReasons.add("recipe_manager_read_error:" + safeReason(ex));
            return new ArrayList<>();
        }
        List<HolderWithId> sortedHolders = new ArrayList<>(rawHolders.size());
        for (RecipeHolder<?> holder : rawHolders) {
            if (holder == null || holder.id() == null || holder.value() == null) {
                continue;
            }
            String rawIdStr = holder.id().toString();
            String recipeId = rawIdStr.toLowerCase(Locale.ROOT);
            sortedHolders.add(new HolderWithId(holder, rawIdStr, recipeId));
        }
        sortedHolders.sort(Comparator.comparing(HolderWithId::rawIdStr));

        int total = sortedHolders.size();
        List<RecipeRecord> loadedRecipes = new ArrayList<>(total);
        RecipePackProvenance[] provenances = new RecipePackProvenance[total];
        RecipeRecord[] cachedRecords = new RecipeRecord[total];
        boolean anyMiss = false;
        synchronized (RECIPE_RECORD_CACHE) {
            boolean cacheNonEmpty = !RECIPE_RECORD_CACHE.isEmpty();
            for (int i = 0; i < total; i++) {
                HolderWithId hwi = sortedHolders.get(i);
                RecipePackProvenance prov =
                        provenanceMap.getOrDefault(hwi.holder().id(), RecipePackProvenance.RUNTIME_FALLBACK);
                provenances[i] = prov;
                if (cacheNonEmpty) {
                    RecipeRecord hit = lookupCachedRecipeRecordLocked(
                            hwi.holder().value(), hwi.recipeId(), prov, registries, contextFingerprint);
                    if (hit != null) {
                        cachedRecords[i] = hit;
                        continue;
                    }
                }
                anyMiss = true;
            }
        }

        DynamicOps<JsonElement> cachedRegistryOps = anyMiss
                ? BoundedRecipeCodecExtractor.createRegistryJsonOps(registries)
                : JsonOps.INSTANCE;

        List<PendingCacheStore> pendingStores = anyMiss ? new ArrayList<>(total) : null;

        for (int i = 0; i < total; i++) {
            HolderWithId hwi = sortedHolders.get(i);
            RecipeHolder<?> holder = hwi.holder();
            ResourceLocation id = holder.id();
            String recipeId = hwi.recipeId();
            RecipePackProvenance prov = provenances[i];
            Recipe<?> recipe = holder.value();
            try {
                RecipeRecord record = cachedRecords[i];
                if (record == null) {
                    record = extractRecipeRecord(
                            holder, recipeId, registries, cachedRegistryOps, prov, displayNameById, ctx);
                    pendingStores.add(new PendingCacheStore(recipe, recipeId, prov, record));
                }
                if (!record.unsupportedMechanics().isEmpty()) {
                    unsupportedCategories.addAll(record.unsupportedMechanics());
                }
                loadedRecipes.add(record);
                if (holderRecordsOut != null) {
                    holderRecordsOut.add(new ExtractedHolderRecord(holder, record));
                }
            } catch (Throwable ex) {
                String reason = "recipe_capture_exception:" + safeReason(ex);
                unknownReasons.add(id + ":" + reason);
                unsupportedCategories.add("recipe_capture_exception");
                String serializerId = resolveSerializerId(recipe, ctx);
                RecipeProcessMetadata errMeta = new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_UNSUPPORTED_SCHEMA,
                        "",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of(reason));
                RecipeRecord failed = new RecipeRecord(
                        recipeId,
                        resolveRecipeTypeId(recipe, ctx),
                        id.getNamespace(),
                        "",
                        RecipeSupportLevel.UNSUPPORTED,
                        List.of(),
                        List.of(RecipeOutputSpec.dynamicOutput(recipeId)),
                        prov.datapackModifiedOrAdded(),
                        prov.overridesVanilla(),
                        List.of(reason),
                        prov.source(),
                        serializerId,
                        errMeta);
                loadedRecipes.add(failed);
                if (holderRecordsOut != null) {
                    holderRecordsOut.add(new ExtractedHolderRecord(holder, failed));
                }
            }
        }

        if (pendingStores != null && !pendingStores.isEmpty()) {
            storeCachedRecipeRecordsBatch(pendingStores, registries, contextFingerprint);
        }
        return loadedRecipes;
    }

    private static RecipeRecord extractRecipeRecord(
            RecipeHolder<?> holder,
            String recipeId,
            HolderLookup.Provider registries,
            DynamicOps<JsonElement> cachedRegistryOps,
            RecipePackProvenance prov,
            Map<String, String> displayNameById,
            RecipeCaptureContext ctx) {
        ResourceLocation recipeLoc = holder.id();
        String modNamespace = recipeLoc.getNamespace().toLowerCase(Locale.ROOT);
        Recipe<?> recipe = holder.value();

        ResourceLocation typeKey = resolveRecipeTypeKey(recipe, ctx);
        String recipeType = typeKey == null ? "unknown" : typeKey.toString().toLowerCase(Locale.ROOT);
        String typeNamespace = typeKey == null ? "" : typeKey.getNamespace().toLowerCase(Locale.ROOT);
        String serializerId = resolveSerializerId(recipe, ctx);

        // 1. Apply precise RecipeFilterPolicy (replaces broad recipe.isSpecial() rejection).
        RecipeFilterPolicy.FilterDecision initial =
                RecipeFilterPolicy.classifyInitial(holder, typeKey, serializerId);
        String categoryLabel = (initial.categoryLabel() != null && !initial.categoryLabel().isBlank())
                ? initial.categoryLabel()
                : (typeKey == null ? "recipe" : typeKey.getPath().toLowerCase(Locale.ROOT));
        Set<String> mechanics = new LinkedHashSet<>();
        if (initial.baseMechanics() != null) {
            mechanics.addAll(initial.baseMechanics());
        }

        if (initial.rejectedDynamic()) {
            if (!initial.rejectionReason().isBlank()) {
                mechanics.add(initial.rejectionReason());
            }
            String dynLabel = (recipe instanceof SmithingTrimRecipe) ? "minecraft:armor_trim" : recipeId;
            RecipeProcessMetadata rejectedMeta = new RecipeProcessMetadata(
                    RecipeProcessMetadata.METHOD_REJECTED_DYNAMIC,
                    categoryLabel,
                    null,
                    "",
                    null,
                    1,
                    1,
                    List.of(),
                    List.of(),
                    List.of(initial.rejectionReason().isBlank() ? "dynamic_recipe" : initial.rejectionReason()));
            return new RecipeRecord(
                    recipeId,
                    recipeType,
                    modNamespace,
                    categoryLabel,
                    RecipeSupportLevel.UNSUPPORTED,
                    List.of(),
                    List.of(RecipeOutputSpec.dynamicOutput(dynLabel)),
                    prov.datapackModifiedOrAdded(),
                    prov.overridesVanilla(),
                    List.copyOf(mechanics),
                    prov.source(),
                    serializerId,
                    rejectedMeta);
        }

        boolean isVanillaType = "minecraft".equals(typeNamespace);
        boolean isFastVanilla = isVanillaType
                && !recipe.isSpecial()
                && !(recipe instanceof SmithingTransformRecipe)
                && !(recipe instanceof SmithingTrimRecipe)
                && (recipe instanceof CraftingRecipe
                        || recipe instanceof AbstractCookingRecipe
                        || recipe instanceof StonecutterRecipe
                        || recipe instanceof SingleItemRecipe)
                && (serializerId.isEmpty() || serializerId.startsWith("minecraft:"));

        if (isFastVanilla) {
            return extractFastVanillaRecipe(
                    recipeId, recipeType, modNamespace, categoryLabel, serializerId, prov,
                    recipe, registries, displayNameById, mechanics);
        }

        // 2. Encode non-fast-path recipe via bounded Recipe.CODEC with per-recipe exception isolation.
        boolean isCustomRecipe = recipe instanceof CustomRecipe;
        boolean isSpecial;
        try {
            isSpecial = recipe.isSpecial();
        } catch (Throwable ignored) {
            isSpecial = false;
        }
        EncodedRecipeEnvelope envelope;
        try {
            envelope = BoundedRecipeCodecExtractor.encodePreclassified(
                    recipe,
                    registries,
                    cachedRegistryOps,
                    recipeId,
                    modNamespace,
                    recipeType,
                    isVanillaType,
                    serializerId,
                    isSpecial,
                    isCustomRecipe);
        } catch (Throwable ex) {
            String err = "codec_encode_exception:" + safeReason(ex);
            mechanics.add(err);
            envelope = new EncodedRecipeEnvelope(
                    recipeId, modNamespace, recipeType, serializerId,
                    isSpecial, isCustomRecipe, isVanillaType,
                    false, null, false, err);
        }

        // 3. Try optional-dep-free ModRecipeInterpreters (Create, Mekanism, Farmer's Delight)
        // when Codec JSON succeeded (or ShapedRecipe mechanical crafting runtime fallback applies).
        InterpretedRecipeSchema interpreted = InterpretedRecipeSchema.unhandled();
        if (envelope.codecEncoded() || recipe instanceof ShapedRecipe) {
            try {
                interpreted = ModRecipeInterpreters.interpret(envelope, recipe, registries, displayNameById);
            } catch (Throwable ex) {
                mechanics.add("interpreter_exception:" + safeReason(ex));
            }
        }

        if (interpreted != null && interpreted.handled()) {
            mechanics.addAll(interpreted.unsupportedMechanics());
            if (!interpreted.rejectionReason().isBlank()) {
                mechanics.add(interpreted.rejectionReason());
            }
            List<RecipeIngredientSpec> inputs = interpreted.inputs();
            List<RecipeOutputSpec> outputs = interpreted.outputs();
            boolean dynamicOrIncomplete = interpreted.dynamicOrIncomplete();

            if (outputs.isEmpty() && !dynamicOrIncomplete) {
                outputs = safeExtractRuntimeOutputs(recipe, registries, displayNameById, recipeId);
            }
            if (outputs.isEmpty()) {
                dynamicOrIncomplete = true;
                outputs = List.of(RecipeOutputSpec.dynamicOutput(recipeId));
            }
            collectIngredientAndOutputMechanics(inputs, outputs, mechanics);
            if (!isVanillaType && !dynamicOrIncomplete) {
                mechanics.add("machine_specific:" + recipeType);
            }

            RecipeProcessMetadata meta = normalizeProcessMetadata(
                    interpreted.processMetadata(),
                    envelope.codecEncoded() ? RecipeProcessMetadata.METHOD_CODEC_JSON : RecipeProcessMetadata.METHOD_FALLBACK_MIXED,
                    categoryLabel,
                    null);
            if (meta.requiresHeating()) {
                mechanics.add("heat_required");
            }
            if (meta.isMultiStage()) {
                mechanics.add("multi_stage_sequence");
            }
            if (containsAny(recipeType, "mechanical_crafting", "multiblock", "evaporating",
                    "nucleosynthesizing", "sps", "boiler")
                    || meta.knownRequirements().contains("multiblock_machine")) {
                mechanics.add("multiblock");
            }
            if ("create".equals(typeNamespace)
                    && meta.unknownRequirements().stream().anyMatch(r -> r.contains("kinetic"))) {
                mechanics.add("kinetic_energy");
            }
            if ("mekanism".equals(typeNamespace)
                    && (meta.unknownRequirements().stream().anyMatch(r -> r.contains("energy"))
                            || meta.knownRequirements().stream().anyMatch(r -> r.contains("base_energy_j_per_tick")))) {
                mechanics.add("energy_required");
            }

            RecipeSupportLevel supportLevel = RecipeFilterPolicy.classifyFinalSupport(
                    envelope, inputs, outputs, mechanics, dynamicOrIncomplete);
            return new RecipeRecord(
                    recipeId,
                    recipeType,
                    modNamespace,
                    categoryLabel,
                    supportLevel,
                    inputs,
                    outputs,
                    prov.datapackModifiedOrAdded(),
                    prov.overridesVanilla(),
                    List.copyOf(mechanics),
                    prov.source(),
                    serializerId,
                    meta);
        }

        // 4. Generic Codec JSON + runtime fallback path (SmithingTransformRecipe, generic/unknown mods).
        List<RecipeIngredientSpec> inputs = List.of();
        List<RecipeOutputSpec> outputs = List.of();
        boolean usedCodecJson = false;
        boolean usedRuntimeFallback = false;
        Integer processingTimeTicks = null;
        String heatRequirement = "";
        List<String> extraUnknownReqs = new ArrayList<>();
        if (!isVanillaType) {
            extraUnknownReqs.add("machine_placement_and_runtime_state");
        }

        if (envelope.codecEncoded() && envelope.encodedJson() != null) {
            JsonObject json = envelope.encodedJson();
            List<RecipeIngredientSpec> jsonInputs = extractGenericJsonIngredients(json, registries, displayNameById);
            List<RecipeOutputSpec> jsonOutputs = extractGenericJsonOutputs(json, displayNameById);
            if (!jsonInputs.isEmpty()) {
                inputs = collapseIdenticalSpecs(jsonInputs);
                usedCodecJson = true;
            }
            if (!jsonOutputs.isEmpty()) {
                outputs = jsonOutputs;
                usedCodecJson = true;
            }
            processingTimeTicks = extractJsonInt(json, "processing_time");
            if (processingTimeTicks == null) {
                processingTimeTicks = extractJsonInt(json, "cookingtime");
            }
            heatRequirement = extractSanitizedHeatRequirement(json, mechanics, extraUnknownReqs);
            if (!heatRequirement.isEmpty()
                    && !RecipeProcessMetadata.HEAT_NONE.equals(heatRequirement)
                    && !"UNKNOWN".equals(heatRequirement)) {
                mechanics.add("heat_required");
            }
        }

        if (inputs.isEmpty()) {
            List<Ingredient> rawIngredients = extractRawIngredients(recipe, registries);
            List<RecipeIngredientSpec> extractedSpecs = new ArrayList<>();
            for (int i = 0; i < rawIngredients.size(); i++) {
                Ingredient ing = rawIngredients.get(i);
                if (ing == null || ing.isEmpty()) {
                    continue;
                }
                extractedSpecs.add(extractIngredientSpec(ing, i, displayNameById));
            }
            inputs = collapseIdenticalSpecs(extractedSpecs);
            usedRuntimeFallback = true;
        }

        if (outputs.isEmpty()) {
            outputs = safeExtractRuntimeOutputs(recipe, registries, displayNameById, recipeId);
            usedRuntimeFallback = true;
        }
        if (outputs.isEmpty()) {
            outputs = List.of(RecipeOutputSpec.dynamicOutput(recipeId));
        }

        boolean dynamicOutput = outputs.stream().anyMatch(o -> o == null || o.dynamicOrEmpty());
        if (dynamicOutput) {
            mechanics.add("dynamic_or_non_item_output");
        }
        collectIngredientAndOutputMechanics(inputs, outputs, mechanics);

        if (inputs.isEmpty()) {
            mechanics.add(isVanillaType ? "no_extractable_ingredients" : "custom_machine_inputs_unextractable");
        }
        if (!isVanillaType) {
            collectModdedMachineMechanics(recipe, recipeType, typeNamespace, mechanics);
        }

        RecipeSupportLevel supportLevel = RecipeFilterPolicy.classifyFinalSupport(
                envelope, inputs, outputs, mechanics, dynamicOutput);

        String method = usedCodecJson
                ? (usedRuntimeFallback ? RecipeProcessMetadata.METHOD_FALLBACK_MIXED : RecipeProcessMetadata.METHOD_CODEC_JSON)
                : (isVanillaType ? RecipeProcessMetadata.METHOD_STANDARD : RecipeProcessMetadata.METHOD_FALLBACK_MIXED);
        RecipeProcessMetadata meta = new RecipeProcessMetadata(
                method,
                categoryLabel,
                processingTimeTicks,
                heatRequirement,
                null,
                1,
                1,
                List.of(),
                List.of(),
                extraUnknownReqs);

        return new RecipeRecord(
                recipeId,
                recipeType,
                modNamespace,
                categoryLabel,
                supportLevel,
                inputs,
                outputs,
                prov.datapackModifiedOrAdded(),
                prov.overridesVanilla(),
                List.copyOf(mechanics),
                prov.source(),
                serializerId,
                meta);
    }

    /**
     * Sanitizes and allowlist-normalizes generic JSON {@code heat_requirement} tokens so untrusted
     * datapack strings never pass raw formatting/control/injection text through metadata.
     */
    static String extractSanitizedHeatRequirement(
            JsonObject json, Collection<String> mechanics, Collection<String> unknownReqs) {
        if (json == null) {
            return "";
        }
        String rawHeat = SnapshotCapture.sanitizeUntrustedInline(
                BoundedRecipeCodecExtractor.safeJsonString(json, "heat_requirement", ""), 48);
        if (rawHeat.isBlank()) {
            return "";
        }
        String normalized = rawHeat.trim().toUpperCase(Locale.ROOT);
        switch (normalized) {
            case RecipeProcessMetadata.HEAT_NONE,
                    RecipeProcessMetadata.HEAT_HEATED,
                    RecipeProcessMetadata.HEAT_SUPERHEATED,
                    RecipeProcessMetadata.HEAT_BLOCK_SOURCE -> {
                return normalized;
            }
            default -> {
                if (mechanics != null) {
                    mechanics.add("unrecognized_heat_requirement");
                }
                if (unknownReqs != null) {
                    unknownReqs.add("unrecognized_heat_requirement");
                }
                return "UNKNOWN";
            }
        }
    }

    private static RecipeRecord extractFastVanillaRecipe(
            String recipeId,
            String recipeType,
            String modNamespace,
            String categoryLabel,
            String serializerId,
            RecipePackProvenance prov,
            Recipe<?> recipe,
            HolderLookup.Provider registries,
            Map<String, String> displayNameById,
            Set<String> mechanics) {
        List<RecipeOutputSpec> outputs = safeExtractRuntimeOutputs(recipe, registries, displayNameById, recipeId);
        if (outputs.isEmpty()) {
            outputs = List.of(RecipeOutputSpec.dynamicOutput(recipeId));
        }
        boolean dynamicOutput = outputs.stream().anyMatch(o -> o == null || o.dynamicOrEmpty());
        if (dynamicOutput) {
            mechanics.add("dynamic_or_non_item_output");
        }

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
        collectIngredientAndOutputMechanics(collapsedInputs, outputs, mechanics);
        if (collapsedInputs.isEmpty()) {
            mechanics.add("no_extractable_ingredients");
        }

        EncodedRecipeEnvelope syntheticEnvelope = new EncodedRecipeEnvelope(
                recipeId, modNamespace, recipeType, serializerId,
                recipe.isSpecial(), recipe instanceof CustomRecipe, true, false, null, false, "");
        RecipeSupportLevel supportLevel = RecipeFilterPolicy.classifyFinalSupport(
                syntheticEnvelope, collapsedInputs, outputs, mechanics, dynamicOutput);

        Integer cookingTicks = null;
        if (recipe instanceof AbstractCookingRecipe cooking && cooking.getCookingTime() > 0) {
            cookingTicks = cooking.getCookingTime();
        }
        RecipeProcessMetadata meta = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_STANDARD,
                categoryLabel,
                cookingTicks,
                "",
                null,
                1,
                1,
                List.of(),
                List.of(),
                List.of());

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
                prov.source(),
                serializerId,
                meta);
    }

    private static List<RecipeOutputSpec> safeExtractRuntimeOutputs(
            Recipe<?> recipe,
            HolderLookup.Provider registries,
            Map<String, String> displayNameById,
            String fallbackLabel) {
        try {
            List<RecipeOutputSpec> outs = BoundedRecipeCodecExtractor.extractRuntimeResultOutputs(
                    recipe, registries, displayNameById, fallbackLabel);
            return outs == null ? List.of() : outs;
        } catch (Throwable ex) {
            return List.of(RecipeOutputSpec.dynamicOutput(fallbackLabel));
        }
    }

    private static List<RecipeIngredientSpec> extractGenericJsonIngredients(
            JsonObject json,
            HolderLookup.Provider registries,
            Map<String, String> displayNameById) {
        List<RecipeIngredientSpec> out = new ArrayList<>();
        int slot = 0;
        if (json.has("ingredients") && json.get("ingredients").isJsonArray()) {
            JsonArray arr = json.getAsJsonArray("ingredients");
            int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
            for (int i = 0; i < limit; i++) {
                RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                        arr.get(i), slot, registries, displayNameById);
                if (parsed != null && !RecipeIngredientSpec.KIND_EMPTY.equals(parsed.kind())) {
                    out.add(parsed);
                    slot++;
                }
            }
        }
        for (String key : List.of("ingredient", "template", "base", "addition", "item_input", "input")) {
            if (json.has(key) && !json.get(key).isJsonNull()) {
                RecipeIngredientSpec parsed = BoundedRecipeCodecExtractor.parseItemOrTagIngredientJson(
                        json.get(key), slot, registries, displayNameById);
                if (parsed != null && !RecipeIngredientSpec.KIND_EMPTY.equals(parsed.kind())) {
                    out.add(parsed);
                    slot++;
                }
            }
        }
        return out;
    }

    private static List<RecipeOutputSpec> extractGenericJsonOutputs(
            JsonObject json, Map<String, String> displayNameById) {
        List<RecipeOutputSpec> out = new ArrayList<>();
        if (json.has("results") && json.get("results").isJsonArray()) {
            JsonArray arr = json.getAsJsonArray("results");
            int limit = Math.min(arr.size(), BoundedRecipeCodecExtractor.MAX_COLLECTION_ELEMENTS);
            for (int i = 0; i < limit; i++) {
                RecipeOutputSpec spec = BoundedRecipeCodecExtractor.parseItemOutputJson(
                        arr.get(i), displayNameById, null, null);
                if (spec != null && !spec.dynamicOrEmpty()) {
                    out.add(spec);
                }
            }
        }
        for (String key : List.of("result", "output")) {
            if (json.has(key) && !json.get(key).isJsonNull()) {
                RecipeOutputSpec spec = BoundedRecipeCodecExtractor.parseItemOutputJson(
                        json.get(key), displayNameById, null, null);
                if (spec != null && !spec.dynamicOrEmpty()) {
                    out.add(spec);
                }
            }
        }
        return out;
    }

    private static void collectIngredientAndOutputMechanics(
            List<RecipeIngredientSpec> inputs,
            List<RecipeOutputSpec> outputs,
            Set<String> mechanics) {
        for (RecipeIngredientSpec spec : inputs) {
            if (spec == null) {
                continue;
            }
            if (spec.customOrUnsupported()) {
                if (!spec.unsupportedReason().isBlank()) {
                    mechanics.add(spec.unsupportedReason());
                }
            } else if (RecipeIngredientSpec.KIND_TAG.equals(spec.kind())
                    && spec.tagId() != null
                    && !spec.tagId().isBlank()
                    && spec.alternatives().isEmpty()) {
                mechanics.add("unresolved_tag:#" + spec.tagId());
            }
            if (RecipeIngredientSpec.KIND_FLUID.equals(spec.kind())) {
                mechanics.add("fluid_mechanics");
            } else if (RecipeIngredientSpec.KIND_CHEMICAL.equals(spec.kind())) {
                mechanics.add("gas_or_chemical_mechanics");
            }
            if (RecipeIngredientSpec.ROLE_TOOL.equals(spec.ingredientRole())) {
                mechanics.add("tool_action_required");
            } else if (RecipeIngredientSpec.ROLE_CATALYST.equals(spec.ingredientRole())) {
                mechanics.add("catalyst_required");
            }
        }
        for (RecipeOutputSpec out : outputs) {
            if (out == null) {
                continue;
            }
            if (RecipeOutputSpec.RESOURCE_FLUID.equals(out.resourceKind())) {
                mechanics.add("fluid_mechanics");
            } else if (RecipeOutputSpec.RESOURCE_CHEMICAL.equals(out.resourceKind())) {
                mechanics.add("gas_or_chemical_mechanics");
            }
            if (!out.dynamicOrEmpty() && !out.isGuaranteed()) {
                mechanics.add("chance_based_output");
            }
        }
    }

    private static RecipeProcessMetadata normalizeProcessMetadata(
            RecipeProcessMetadata meta,
            String fallbackMethod,
            String fallbackCategory,
            Integer fallbackTicks) {
        if (meta == null || RecipeProcessMetadata.NONE.equals(meta)) {
            return new RecipeProcessMetadata(
                    fallbackMethod, fallbackCategory, fallbackTicks, "", null, 1, 1,
                    List.of(), List.of(), List.of());
        }
        String method = meta.extractionMethod().isEmpty() ? fallbackMethod : meta.extractionMethod();
        String category = meta.machineCategory().isEmpty() ? fallbackCategory : meta.machineCategory();
        Integer ticks = meta.processingTimeTicks() != null ? meta.processingTimeTicks() : fallbackTicks;
        return new RecipeProcessMetadata(
                method,
                category,
                ticks,
                meta.heatRequirement(),
                meta.perTickConsumption(),
                meta.stageCount(),
                meta.loops(),
                meta.stages(),
                meta.knownRequirements(),
                meta.unknownRequirements());
    }

    private static Integer extractJsonInt(JsonObject json, String field) {
        if (json == null || !json.has(field)) {
            return null;
        }
        JsonElement el = json.get(field);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            try {
                int v = el.getAsInt();
                return v > 0 ? v : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static long computeContextFingerprint(
            Map<String, TreeSet<String>> tagToItemIdsMutable,
            int itemCount,
            HolderLookup.Provider registries) {
        long h = 1469598103934665603L;
        h = (h ^ itemCount) * 1099511628211L;
        h = (h ^ (registries == null ? 0 : System.identityHashCode(registries))) * 1099511628211L;
        for (Map.Entry<String, TreeSet<String>> entry : tagToItemIdsMutable.entrySet()) {
            h = (h ^ entry.getKey().hashCode()) * 1099511628211L;
            h = (h ^ entry.getValue().size()) * 1099511628211L;
            if (!entry.getValue().isEmpty()) {
                h = (h ^ entry.getValue().first().hashCode()) * 1099511628211L;
                h = (h ^ entry.getValue().last().hashCode()) * 1099511628211L;
            }
        }
        return h;
    }

    private static RecipeRecord lookupCachedRecipeRecordLocked(
            Recipe<?> recipe,
            String recipeId,
            RecipePackProvenance prov,
            HolderLookup.Provider registries,
            long contextFingerprint) {
        if (recipe == null) {
            return null;
        }
        int idHash = System.identityHashCode(recipe);
        List<CachedRecipeEntry> bucket = RECIPE_RECORD_CACHE.get(idHash);
        if (bucket == null) {
            return null;
        }
        for (int i = bucket.size() - 1; i >= 0; i--) {
            CachedRecipeEntry entry = bucket.get(i);
            Recipe<?> ref = entry.recipeRef.get();
            if (ref == null) {
                bucket.remove(i);
                continue;
            }
            if (ref == recipe
                    && entry.contextFingerprint == contextFingerprint
                    && entry.registriesRef.get() == registries
                    && entry.recipeId.equals(recipeId)
                    && entry.provenance.equals(prov)) {
                return entry.record;
            }
        }
        if (bucket.isEmpty()) {
            RECIPE_RECORD_CACHE.remove(idHash);
        }
        return null;
    }

    private static void storeCachedRecipeRecordsBatch(
            List<PendingCacheStore> pendingStores,
            HolderLookup.Provider registries,
            long contextFingerprint) {
        WeakReference<HolderLookup.Provider> sharedRegistriesRef = new WeakReference<>(registries);
        synchronized (RECIPE_RECORD_CACHE) {
            for (PendingCacheStore item : pendingStores) {
                Recipe<?> recipe = item.recipe();
                RecipeRecord record = item.record();
                if (recipe == null || record == null) {
                    continue;
                }
                if (RECIPE_RECORD_CACHE.size() >= MAX_CACHED_RECIPE_RECORDS) {
                    evictStaleOrOldestCacheBucketsLocked();
                }
                int idHash = System.identityHashCode(recipe);
                List<CachedRecipeEntry> bucket = RECIPE_RECORD_CACHE.computeIfAbsent(idHash, k -> new ArrayList<>(1));
                bucket.removeIf(e -> e.recipeRef.get() == null || e.recipeRef.get() == recipe);
                bucket.add(new CachedRecipeEntry(
                        new WeakReference<>(recipe),
                        sharedRegistriesRef,
                        item.recipeId(),
                        item.provenance(),
                        contextFingerprint,
                        record));
            }
        }
    }

    private static void evictStaleOrOldestCacheBucketsLocked() {
        // First prune entries whose Recipe<?> instances have been garbage-collected (e.g. after /reload).
        Iterator<Map.Entry<Integer, List<CachedRecipeEntry>>> it = RECIPE_RECORD_CACHE.entrySet().iterator();
        while (it.hasNext()) {
            List<CachedRecipeEntry> bucket = it.next().getValue();
            bucket.removeIf(e -> e.recipeRef.get() == null);
            if (bucket.isEmpty()) {
                it.remove();
            }
        }
        // Only if live entries still exceed cap, evict the oldest ~25% buckets (never full-clear mid-loop).
        int targetSize = MAX_CACHED_RECIPE_RECORDS - (MAX_CACHED_RECIPE_RECORDS / 4);
        if (RECIPE_RECORD_CACHE.size() > targetSize) {
            Iterator<Integer> oldest = RECIPE_RECORD_CACHE.keySet().iterator();
            while (oldest.hasNext() && RECIPE_RECORD_CACHE.size() > targetSize) {
                oldest.next();
                oldest.remove();
            }
        }
    }

    private static String resolveSerializerId(Recipe<?> recipe, RecipeCaptureContext ctx) {
        if (recipe == null) {
            return "unknown";
        }
        try {
            RecipeSerializer<?> serializer = recipe.getSerializer();
            if (serializer != null) {
                if (ctx != null) {
                    String cached = ctx.getCachedSerializerId(serializer);
                    if (cached != null) {
                        return cached;
                    }
                }
                ResourceLocation serKey = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
                if (serKey != null) {
                    String id = serKey.toString().toLowerCase(Locale.ROOT);
                    if (ctx != null) {
                        ctx.putCachedSerializerId(serializer, id);
                    }
                    return id;
                }
            }
        } catch (Throwable ignored) {
            // Fall through safely when serializer is null or unregistered in unit tests.
        }
        return recipe.getClass().getSimpleName();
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
            DynamicOps<JsonElement> ops = BoundedRecipeCodecExtractor.createRegistryJsonOps(registries);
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
        return BoundedRecipeCodecExtractor.extractRuntimeIngredientSpec(
                ingredient, slotIndex, displayNameById, maxExactAlternatives);
    }

    private static List<RecipeIngredientSpec> collapseIdenticalSpecs(List<RecipeIngredientSpec> specs) {
        if (specs.isEmpty()) {
            return List.of();
        }
        if (specs.size() == 1) {
            RecipeIngredientSpec sole = specs.get(0);
            if (sole == null || RecipeIngredientSpec.KIND_EMPTY.equals(sole.kind())) {
                return List.of();
            }
            return List.of(sole);
        }
        Map<SpecCollapseKey, RecipeIngredientSpec> grouped = new LinkedHashMap<>(specs.size() * 2);
        for (RecipeIngredientSpec spec : specs) {
            if (spec == null || RecipeIngredientSpec.KIND_EMPTY.equals(spec.kind())) {
                continue;
            }
            SpecCollapseKey key = new SpecCollapseKey(
                    spec.kind(),
                    spec.tagId() == null ? "" : spec.tagId(),
                    spec.ingredientRole(),
                    spec.unit(),
                    spec.perTickUsage(),
                    spec.customOrUnsupported(),
                    spec.unsupportedReason(),
                    spec.customOrUnsupported() ? spec.rawSummary() : "",
                    spec.alternatives());
            RecipeIngredientSpec existing = grouped.get(key);
            if (existing == null) {
                grouped.put(key, spec);
            } else if (existing.isToolOrCatalyst()) {
                long maxExact = Math.max(existing.exactAmount(), spec.exactAmount());
                int maxCount = Math.max(existing.count(), spec.count());
                grouped.put(key, new RecipeIngredientSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.tagId(),
                        existing.alternatives(),
                        maxCount,
                        existing.customOrUnsupported(),
                        existing.unsupportedReason(),
                        existing.rawSummary(),
                        maxExact,
                        existing.unit(),
                        existing.ingredientRole(),
                        existing.perTickUsage()));
            } else if (existing.isFluidOrChemical()) {
                long mergedExact = Math.min(1_000_000_000L, existing.exactAmount() + spec.exactAmount());
                int mergedCount = (int) Math.min(Integer.MAX_VALUE, mergedExact);
                grouped.put(key, new RecipeIngredientSpec(
                        existing.slotIndex(),
                        existing.kind(),
                        existing.tagId(),
                        existing.alternatives(),
                        mergedCount,
                        existing.customOrUnsupported(),
                        existing.unsupportedReason(),
                        existing.rawSummary(),
                        mergedExact,
                        existing.unit(),
                        existing.ingredientRole(),
                        existing.perTickUsage()));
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
                        existing.rawSummary(),
                        mergedCount,
                        existing.unit(),
                        existing.ingredientRole(),
                        existing.perTickUsage()));
            }
        }
        return List.copyOf(grouped.values());
    }

    private static void collectModdedMachineMechanics(
            Recipe<?> recipe, String recipeType, String typeNamespace, Set<String> out) {
        out.add("machine_specific:" + recipeType);
        String lowerType = recipeType.toLowerCase(Locale.ROOT);
        ModdedRecipeClassProbe probe = MODDED_RECIPE_PROBES.get(recipe.getClass());

        // Safe reflection probes for common mod recipe fields (Create, Farmer's Delight, etc.)
        if (hasNonEmptyCollectionMethod(recipe, probe.getFluidIngredients())
                || hasNonEmptyCollectionMethod(recipe, probe.getFluidResults())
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
        if (hasNonNoneHeat(recipe, probe.getRequiredHeat()) || "farmersdelight:cooking".equals(lowerType)) {
            out.add("heat_required");
        }
        if ("farmersdelight:cutting".equals(lowerType) || probe.hasGetTool()) {
            out.add("tool_action_required");
        }
        if (hasChanceOrMultiRollableOutputs(recipe, probe.getRollableResults())) {
            out.add("chance_based_output");
        }
        if ("apotheosis".equals(typeNamespace)
                || "apothic_enchanting".equals(typeNamespace)
                || "apothic_spawners".equals(typeNamespace)) {
            out.add("modded_altar_or_enchanting_mechanics");
        }
    }

    private static Method findNoArgMethod(Class<?> type, String methodName) {
        try {
            return type.getMethod(methodName);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean hasNonEmptyCollectionMethod(Object target, Method m) {
        if (m == null) {
            return false;
        }
        try {
            Object res = m.invoke(target);
            return res instanceof Collection<?> col && !col.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasNonNoneHeat(Object recipe, Method m) {
        if (m == null) {
            return false;
        }
        try {
            Object heat = m.invoke(recipe);
            return heat != null && !"NONE".equalsIgnoreCase(heat.toString());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasChanceOrMultiRollableOutputs(Object recipe, Method m) {
        if (m == null) {
            return false;
        }
        try {
            Object res = m.invoke(recipe);
            if (!(res instanceof Collection<?> col) || col.isEmpty()) {
                return false;
            }
            if (col.size() > 1) {
                return true;
            }
            Object first = col.iterator().next();
            if (first != null) {
                Optional<Method> getChanceOpt = CHANCE_METHOD_CACHE.get(first.getClass());
                if (getChanceOpt.isPresent()) {
                    try {
                        Object chanceObj = getChanceOpt.get().invoke(first);
                        if (chanceObj instanceof Number n && n.floatValue() < 0.999F) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                        // Ignore if ProcessingOutput signature differs.
                    }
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

    private static ResourceLocation resolveRecipeTypeKey(Recipe<?> recipe, RecipeCaptureContext ctx) {
        if (recipe == null) {
            return null;
        }
        RecipeType<?> recipeType = recipe.getType();
        if (recipeType == null) {
            return null;
        }
        if (ctx != null && ctx.hasCachedRecipeTypeKey(recipeType)) {
            return ctx.getCachedRecipeTypeKey(recipeType);
        }
        ResourceLocation registered = BuiltInRegistries.RECIPE_TYPE.getKey(recipeType);
        ResourceLocation resolved;
        if (registered != null) {
            resolved = registered;
        } else {
            String raw = recipeType.toString();
            resolved = raw == null ? null : ResourceLocation.tryParse(raw.trim());
        }
        if (ctx != null) {
            ctx.putCachedRecipeTypeKey(recipeType, resolved);
        }
        return resolved;
    }

    private static String resolveRecipeTypeId(Recipe<?> recipe, RecipeCaptureContext ctx) {
        try {
            ResourceLocation typeKey = resolveRecipeTypeKey(recipe, ctx);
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
        Map<String, TreeSet<String>> tagToItemIdsMutable = new TreeMap<>();
        Map<String, String> displayNameById = new LinkedHashMap<>(Math.max(16, BuiltInRegistries.ITEM.size() * 2));
        List<String> ignoredReasons = new ArrayList<>();
        RecipeCaptureContext captureCtx = new RecipeCaptureContext(registries, displayNameById);
        List<ExtractedHolderRecord> extracted = new ArrayList<>();
        try (RecipeCaptureContext.Scope ignoredScope = captureCtx.enter()) {
            List<ItemIdentity> registeredItems = captureRegisteredItems(
                    registries, tagToItemIdsMutable, displayNameById, ignoredReasons, captureCtx);
            Map<ResourceLocation, RecipePackProvenance> provenanceMap =
                    inspectRecipeProvenance(resourceManager, captureCtx);

            if (recipeManager == null) {
                return new RecipeCoverageReport(0, 0, 0, 0, List.of());
            }

            long contextFingerprint =
                    computeContextFingerprint(tagToItemIdsMutable, registeredItems.size(), registries);
            Set<String> localMechs = new TreeSet<>();
            List<String> localUnknowns = new ArrayList<>();
            extractAllRecipeRecords(
                    recipeManager,
                    registries,
                    provenanceMap,
                    displayNameById,
                    contextFingerprint,
                    localMechs,
                    localUnknowns,
                    extracted,
                    captureCtx);
        }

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

        for (ExtractedHolderRecord item : extracted) {
            Recipe<?> recipe = item.holder().value();
            RecipeRecord record = item.record();
            switch (record.supportLevel()) {
                case SUPPORTED -> supported++;
                case PARTIAL -> partial++;
                case UNSUPPORTED -> unsupported++;
            }
            String serializerId = resolveSerializerId(recipe, captureCtx);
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

    private record SortedItemEntry(
            ResourceLocation key,
            Item item,
            String itemId,
            String namespace,
            String path,
            boolean lookupFailed) {}

    private record SortedItemsCache(
            int registrySize, List<SortedItemEntry> entries, IdentityHashMap<Item, String> itemToId) {}

    private record BaseItemMeta(String displayName, String description) {}

    private record ItemMetaCache(
            boolean nullRegistries,
            WeakReference<HolderLookup.Provider> registriesRef,
            boolean dedicatedServer,
            int registrySize,
            IdentityHashMap<Item, BaseItemMeta> byItem) {}

    private record CachedPackMeta(
            boolean isVanilla,
            boolean isExternalDatapack,
            RecipePackProvenance normalProv,
            RecipePackProvenance modifiedProv,
            RecipePackProvenance overrideVanillaProv) {
        static final CachedPackMeta FALLBACK = new CachedPackMeta(
                false,
                false,
                RecipePackProvenance.RUNTIME_FALLBACK,
                new RecipePackProvenance(true, false, "minecraft_recipe_manager"),
                new RecipePackProvenance(true, true, "minecraft_recipe_manager"));
    }

    private record HolderWithId(RecipeHolder<?> holder, String rawIdStr, String recipeId) {}

    private record PendingCacheStore(
            Recipe<?> recipe, String recipeId, RecipePackProvenance provenance, RecipeRecord record) {}

    private record SpecCollapseKey(
            String kind,
            String tagId,
            String ingredientRole,
            String unit,
            boolean perTickUsage,
            boolean customOrUnsupported,
            String unsupportedReason,
            String rawSummaryIfCustom,
            List<IngredientAlternative> alternatives) {}

    private record ModdedRecipeClassProbe(
            Method getFluidIngredients,
            Method getFluidResults,
            Method getRequiredHeat,
            boolean hasGetTool,
            Method getRollableResults) {}

    private record ExtractedHolderRecord(RecipeHolder<?> holder, RecipeRecord record) {}

    private record CachedRecipeEntry(
            WeakReference<Recipe<?>> recipeRef,
            WeakReference<HolderLookup.Provider> registriesRef,
            String recipeId,
            RecipePackProvenance provenance,
            long contextFingerprint,
            RecipeRecord record) {}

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
