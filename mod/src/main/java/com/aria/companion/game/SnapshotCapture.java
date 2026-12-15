package com.aria.companion.game;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Captures immutable AriaProtocolModels.WorldSnapshot instances on the Minecraft server thread.
 * Separates carried inventory from previously observed containers, extracts live local crafting
 * recipes as fallback when McInsight is offline, and records unknown_fields explicitly when data
 * cannot be inspected.
 */
public final class SnapshotCapture {
    private static final int MAX_INVENTORY_ENTRIES = 128;
    private static final int MAX_NEARBY_ENTRIES = 64;
    private static final int MAX_RECIPE_ENTRIES = 64;
    private static final int MAX_EFFECT_ENTRIES = 32;
    private static final int MAX_OBSERVED_CONTAINERS = 32;
    private static final int MAX_OBSERVED_TRADES = 64;
    private static final int MAX_RECENT_CHANGES = 32;
    private static final int MAX_UNKNOWN_FIELDS = 32;
    private static final double TARGET_REACH_BLOCKS = 6.0D;
    private static final double NEARBY_ENTITY_RADIUS = 16.0D;
    private static final int NEARBY_BLOCK_RADIUS = 6;
    private static final int NEARBY_BLOCK_Y_RADIUS = 3;

    private static final Set<String> CORE_FALLBACK_RECIPE_OUTPUTS = Set.of(
            "minecraft:shield",
            "minecraft:crafting_table",
            "minecraft:furnace",
            "minecraft:torch",
            "minecraft:chest",
            "minecraft:bread",
            "minecraft:stone_sword",
            "minecraft:stone_pickaxe",
            "minecraft:iron_sword",
            "minecraft:iron_pickaxe",
            "minecraft:iron_helmet",
            "minecraft:iron_chestplate",
            "minecraft:iron_leggings",
            "minecraft:iron_boots",
            "minecraft:bucket",
            "minecraft:bow",
            "minecraft:arrow",
            "minecraft:oak_planks",
            "minecraft:stick");

    private static final List<String> INTERESTING_BLOCK_TOKENS = List.of(
            "crafting_table",
            "furnace",
            "smoker",
            "anvil",
            "smithing_table",
            "enchanting_table",
            "brewing_stand",
            "cartography_table",
            "stonecutter",
            "grindstone",
            "loom",
            "chest",
            "barrel",
            "shulker_box",
            "_bed",
            "_log",
            "_ore",
            "spawner",
            "portal",
            "lectern",
            "composter",
            "cauldron",
            "beacon",
            "campfire");

    private SnapshotCapture() {}

    public static AriaProtocolModels.WorldSnapshot captureOnServerThread(
            ServerPlayer player,
            SessionContext session,
            Collection<AriaProtocolModels.ObservedContainer> observedContainers,
            Collection<AriaProtocolModels.ObservedTrade> observedTrades,
            Collection<String> recentChanges) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(session, "session");
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        if (!server.isSameThread()) {
            throw new IllegalStateException("SnapshotCapture.captureOnServerThread must run on the server thread");
        }

        AriaProtocolModels.WorldSnapshot snap = new AriaProtocolModels.WorldSnapshot();
        snap.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        snap.snapshotId = "snap-" + UUID.randomUUID();
        snap.sessionId = session.sessionId();
        snap.saveId = session.saveId();
        snap.playerUuid = session.playerUuid();
        snap.capturedAtMs = System.currentTimeMillis();
        snap.gameTick = Math.max(0L, level.getGameTime());

        snap.dimension = level.dimension().location().toString();
        snap.biome = level.getBiome(player.blockPosition())
                .unwrapKey()
                .map(key -> key.location().toString())
                .orElse("unknown");
        if ("unknown".equals(snap.biome)) {
            addUnknownField(snap, "biome");
        }

        long rawDayTime = level.getDayTime();
        snap.timeOfDay = Math.floorMod(rawDayTime, 24_000L);
        snap.isDay = level.isDay();
        snap.position = new AriaProtocolModels.Position3D(
                round2(player.getX()), round2(player.getY()), round2(player.getZ()));

        capturePlayerState(player, snap.playerState);
        captureEquipment(player, snap.equipment);

        Set<String> carriedItemIds = new HashSet<>();
        captureCarriedInventory(player, snap.inventory, carriedItemIds);
        captureTarget(player, level, snap);
        captureNearbySummary(player, level, server, snap.nearbySummary);

        if (observedContainers != null) {
            int added = 0;
            for (AriaProtocolModels.ObservedContainer container : observedContainers) {
                if (container != null && added < MAX_OBSERVED_CONTAINERS) {
                    snap.observedContainers.add(copyContainer(container));
                    added++;
                }
            }
        }
        if (observedTrades != null) {
            int added = 0;
            for (AriaProtocolModels.ObservedTrade trade : observedTrades) {
                if (trade != null && added < MAX_OBSERVED_TRADES) {
                    snap.observedTrades.add(copyTrade(trade));
                    added++;
                }
            }
        }

        captureLocalFallbackRecipes(server, carriedItemIds, snap);

        if (recentChanges != null) {
            int added = 0;
            for (String change : recentChanges) {
                if (change != null && !change.isBlank() && added < MAX_RECENT_CHANGES) {
                    snap.recentChanges.add(truncate(change.trim(), 200));
                    added++;
                }
            }
        }
        return snap;
    }

    public static AriaProtocolModels.ItemStackSummary summarizeItemStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        AriaProtocolModels.ItemStackSummary summary = new AriaProtocolModels.ItemStackSummary();
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
        summary.itemId = itemKey == null ? "minecraft:air" : truncate(itemKey.toString(), 160);
        summary.displayName = truncate(stack.getHoverName().getString(), 200);
        summary.count = Math.max(0, Math.min(999_999, stack.getCount()));
        summary.damage = Math.max(0, stack.getDamageValue());
        summary.maxDamage = Math.max(0, stack.getMaxDamage());

        extractEnchantments(stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY), summary.enchantments);
        extractEnchantments(
                stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY), summary.enchantments);

        if (stack.has(DataComponents.CUSTOM_NAME)) {
            summary.components.put("has_custom_name", true);
        }
        if (stack.has(DataComponents.WRITTEN_BOOK_CONTENT) || stack.has(DataComponents.WRITABLE_BOOK_CONTENT)) {
            // Never copy untrusted arbitrary book bodies directly into prompt-critical fields.
            summary.components.put("untrusted_book", true);
        }
        return summary;
    }

    private static void capturePlayerState(ServerPlayer player, AriaProtocolModels.PlayerStateSummary out) {
        out.health = Math.max(0.0D, round2(player.getHealth()));
        out.maxHealth = Math.max(1.0D, round2(player.getMaxHealth()));
        out.foodLevel = clampInt(player.getFoodData().getFoodLevel(), 0, 20);
        out.saturation = Math.max(0.0D, round2(player.getFoodData().getSaturationLevel()));
        out.xpLevel = Math.max(0, player.experienceLevel);

        int lastHurtByMob = player.getLastHurtByMobTimestamp();
        int lastHurtMob = player.getLastHurtMobTimestamp();
        out.inCombat = (lastHurtByMob > 0 && (player.tickCount - lastHurtByMob) < 100)
                || (lastHurtMob > 0 && (player.tickCount - lastHurtMob) < 100);
        out.inScreen = player.containerMenu != player.inventoryMenu;

        for (MobEffectInstance effect : player.getActiveEffects()) {
            if (out.activeEffects.size() >= MAX_EFFECT_ENTRIES) {
                break;
            }
            String effectId = effect.getEffect()
                    .unwrapKey()
                    .map(key -> key.location().toString())
                    .orElse("unknown_effect");
            out.activeEffects.add(effectId + " lv" + (effect.getAmplifier() + 1));
        }
    }

    private static void captureEquipment(ServerPlayer player, AriaProtocolModels.EquipmentSummary eq) {
        eq.mainHand = summarizeItemStack(player.getItemBySlot(EquipmentSlot.MAINHAND));
        eq.offHand = summarizeItemStack(player.getItemBySlot(EquipmentSlot.OFFHAND));
        eq.head = summarizeItemStack(player.getItemBySlot(EquipmentSlot.HEAD));
        eq.chest = summarizeItemStack(player.getItemBySlot(EquipmentSlot.CHEST));
        eq.legs = summarizeItemStack(player.getItemBySlot(EquipmentSlot.LEGS));
        eq.feet = summarizeItemStack(player.getItemBySlot(EquipmentSlot.FEET));
    }

    private static void captureCarriedInventory(
            ServerPlayer player,
            List<AriaProtocolModels.ItemStackSummary> outInventory,
            Set<String> carriedItemIds) {
        Map<String, AriaProtocolModels.ItemStackSummary> aggregated = new LinkedHashMap<>();
        List<AriaProtocolModels.ItemStackSummary> uniqueStacks = new ArrayList<>();

        for (ItemStack stack : player.getInventory().items) {
            if (stack.isEmpty()) {
                continue;
            }
            AriaProtocolModels.ItemStackSummary summary = summarizeItemStack(stack);
            if (summary == null) {
                continue;
            }
            carriedItemIds.add(summary.itemId);
            boolean plainStackable = summary.damage == 0
                    && summary.maxDamage == 0
                    && summary.enchantments.isEmpty()
                    && summary.components.isEmpty();
            if (plainStackable) {
                AriaProtocolModels.ItemStackSummary existing = aggregated.get(summary.itemId);
                if (existing == null) {
                    aggregated.put(summary.itemId, summary);
                } else {
                    existing.count = Math.min(999_999, existing.count + summary.count);
                }
            } else {
                uniqueStacks.add(summary);
            }
        }

        // Also record offhand/mainhand item IDs for recipe relevance matching.
        ItemStack offhand = player.getOffhandItem();
        if (!offhand.isEmpty()) {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(offhand.getItem());
            if (key != null) {
                carriedItemIds.add(key.toString());
            }
        }

        for (AriaProtocolModels.ItemStackSummary s : aggregated.values()) {
            if (outInventory.size() >= MAX_INVENTORY_ENTRIES) {
                break;
            }
            outInventory.add(s);
        }
        for (AriaProtocolModels.ItemStackSummary s : uniqueStacks) {
            if (outInventory.size() >= MAX_INVENTORY_ENTRIES) {
                break;
            }
            outInventory.add(s);
        }
    }

    private static void captureTarget(ServerPlayer player, ServerLevel level, AriaProtocolModels.WorldSnapshot snap) {
        try {
            Vec3 eyePos = player.getEyePosition();
            Vec3 lookVec = player.getViewVector(1.0F);
            Vec3 endPos = eyePos.add(lookVec.scale(TARGET_REACH_BLOCKS));

            BlockHitResult blockHit = level.clip(new ClipContext(
                    eyePos, endPos, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            double maxEntityDistSqr = blockHit.getType() != HitResult.Type.MISS
                    ? blockHit.getLocation().distanceToSqr(eyePos)
                    : TARGET_REACH_BLOCKS * TARGET_REACH_BLOCKS;

            AABB searchBox = player.getBoundingBox().expandTowards(lookVec.scale(TARGET_REACH_BLOCKS)).inflate(1.0D);
            EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
                    player,
                    eyePos,
                    endPos,
                    searchBox,
                    candidate -> !candidate.isSpectator() && candidate.isPickable(),
                    maxEntityDistSqr);

            if (entityHit != null) {
                Entity entity = entityHit.getEntity();
                ResourceLocation typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                snap.target.kind = "entity";
                snap.target.id = typeKey == null ? "unknown" : truncate(typeKey.toString(), 160);
                snap.target.displayName = truncate(entity.getDisplayName().getString(), 200);
                snap.target.position = new AriaProtocolModels.Position3D(
                        round2(entity.getX()), round2(entity.getY()), round2(entity.getZ()));
            } else if (blockHit.getType() == HitResult.Type.BLOCK) {
                BlockPos pos = blockHit.getBlockPos();
                BlockState state = level.getBlockState(pos);
                Block block = state.getBlock();
                ResourceLocation blockKey = BuiltInRegistries.BLOCK.getKey(block);
                snap.target.kind = "block";
                snap.target.id = blockKey == null ? "unknown" : truncate(blockKey.toString(), 160);
                snap.target.displayName = truncate(block.getName().getString(), 200);
                snap.target.position = new AriaProtocolModels.Position3D(pos.getX(), pos.getY(), pos.getZ());
            } else {
                snap.target.kind = "none";
                snap.target.id = "";
                snap.target.displayName = "";
                snap.target.position = null;
            }
        } catch (Exception ex) {
            snap.target.kind = "none";
            addUnknownField(snap, "target");
        }
    }

    private static void captureNearbySummary(
            ServerPlayer player,
            ServerLevel level,
            MinecraftServer server,
            AriaProtocolModels.NearbySummary nearby) {
        AABB box = player.getBoundingBox().inflate(NEARBY_ENTITY_RADIUS);
        List<Entity> entities = level.getEntities(player, box, e -> e.isAlive() && !e.isSpectator());
        Set<String> entityIds = new LinkedHashSet<>();
        boolean hostiles = false;
        for (Entity entity : entities) {
            if (entity instanceof Enemy) {
                hostiles = true;
            }
            if (entityIds.size() < MAX_NEARBY_ENTRIES) {
                ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                if (key != null) {
                    entityIds.add(key.toString());
                }
            }
        }
        nearby.hostilesNearby = hostiles;
        nearby.nearbyEntities.addAll(entityIds);

        Set<String> blocksOfInterest = new LinkedHashSet<>();
        BlockPos origin = player.blockPosition();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -NEARBY_BLOCK_RADIUS; dx <= NEARBY_BLOCK_RADIUS && blocksOfInterest.size() < MAX_NEARBY_ENTRIES; dx++) {
            for (int dy = -NEARBY_BLOCK_Y_RADIUS; dy <= NEARBY_BLOCK_Y_RADIUS && blocksOfInterest.size() < MAX_NEARBY_ENTRIES; dy++) {
                for (int dz = -NEARBY_BLOCK_RADIUS; dz <= NEARBY_BLOCK_RADIUS && blocksOfInterest.size() < MAX_NEARBY_ENTRIES; dz++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    BlockState state = level.getBlockState(cursor);
                    if (state.isAir()) {
                        continue;
                    }
                    ResourceLocation blockKey = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                    if (blockKey != null) {
                        String id = blockKey.toString();
                        if (isInterestingBlock(id)) {
                            blocksOfInterest.add(id);
                        }
                    }
                }
            }
        }
        nearby.nearbyBlocksOfInterest.addAll(blocksOfInterest);

        Optional<AriaCompanionEntity> companionOpt =
                AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID());
        if (companionOpt.isPresent()) {
            AriaCompanionEntity companion = companionOpt.get();
            nearby.companionPresent = true;
            nearby.companionMode = companion.getCompanionMode().wireName();
            if (companion.level() == level) {
                nearby.companionDistance = round2(companion.distanceTo(player));
            } else {
                nearby.companionDistance = null;
            }
        } else {
            nearby.companionPresent = false;
            nearby.companionMode = "absent";
            nearby.companionDistance = null;
        }
    }

    private static void captureLocalFallbackRecipes(
            MinecraftServer server, Set<String> carriedItemIds, AriaProtocolModels.WorldSnapshot snap) {
        try {
            RecipeManager recipeManager = server.getRecipeManager();
            HolderLookup.Provider registries = server.registryAccess();
            List<RecipeHolder<CraftingRecipe>> allCrafting = recipeManager.getAllRecipesFor(RecipeType.CRAFTING);
            List<AriaProtocolModels.RecipeSnapshot> prioritized = new ArrayList<>();
            List<AriaProtocolModels.RecipeSnapshot> secondary = new ArrayList<>();

            for (RecipeHolder<CraftingRecipe> holder : allCrafting) {
                CraftingRecipe recipe = holder.value();
                if (recipe.isSpecial()) {
                    continue;
                }
                ItemStack result = recipe.getResultItem(registries);
                if (result.isEmpty()) {
                    continue;
                }
                ResourceLocation outputKey = BuiltInRegistries.ITEM.getKey(result.getItem());
                if (outputKey == null) {
                    continue;
                }
                String outputId = outputKey.toString();
                boolean isCore = CORE_FALLBACK_RECIPE_OUTPUTS.contains(outputId);

                List<AriaProtocolModels.RecipeIngredient> collapsed = collapseIngredients(recipe.getIngredients());
                if (collapsed.isEmpty()) {
                    continue;
                }
                boolean matchesCarried = false;
                for (AriaProtocolModels.RecipeIngredient ing : collapsed) {
                    if (carriedItemIds.contains(ing.itemId)) {
                        matchesCarried = true;
                        break;
                    }
                }
                if (!isCore && !matchesCarried) {
                    continue;
                }

                AriaProtocolModels.RecipeSnapshot rs = new AriaProtocolModels.RecipeSnapshot();
                rs.recipeId = truncate(holder.id().toString(), 200);
                ResourceLocation typeKey = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
                rs.recipeType = typeKey == null ? "minecraft:crafting" : truncate(typeKey.toString(), 160);
                rs.outputItemId = truncate(outputId, 160);
                rs.outputCount = Math.max(1, result.getCount());
                rs.ingredients = collapsed;
                rs.source = "mc_fallback";
                rs.overridesVanilla = !"minecraft".equals(holder.id().getNamespace());

                if (isCore) {
                    prioritized.add(rs);
                } else if (secondary.size() < MAX_RECIPE_ENTRIES) {
                    secondary.add(rs);
                }
            }

            for (AriaProtocolModels.RecipeSnapshot rs : prioritized) {
                if (snap.availableLocalRecipes.size() >= MAX_RECIPE_ENTRIES) {
                    break;
                }
                snap.availableLocalRecipes.add(rs);
            }
            for (AriaProtocolModels.RecipeSnapshot rs : secondary) {
                if (snap.availableLocalRecipes.size() >= MAX_RECIPE_ENTRIES) {
                    break;
                }
                snap.availableLocalRecipes.add(rs);
            }
        } catch (Exception ex) {
            addUnknownField(snap, "available_local_recipes");
        }
    }

    private static List<AriaProtocolModels.RecipeIngredient> collapseIngredients(List<Ingredient> ingredients) {
        Map<String, AriaProtocolModels.RecipeIngredient> byKey = new LinkedHashMap<>();
        for (Ingredient ingredient : ingredients) {
            if (ingredient == null || ingredient.isEmpty()) {
                continue;
            }
            String tagName = null;
            for (Ingredient.Value val : ingredient.getValues()) {
                if (val instanceof Ingredient.TagValue tagVal) {
                    tagName = "#" + tagVal.tag().location();
                    break;
                }
            }
            ItemStack[] matching = ingredient.getItems();
            String representativeItemId = null;
            if (matching != null && matching.length > 0 && !matching[0].isEmpty()) {
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(matching[0].getItem());
                if (key != null) {
                    representativeItemId = key.toString();
                }
            }
            if (representativeItemId == null || representativeItemId.isBlank()) {
                continue;
            }
            String mapKey = tagName != null ? tagName : representativeItemId;
            AriaProtocolModels.RecipeIngredient existing = byKey.get(mapKey);
            if (existing == null) {
                if (byKey.size() >= 32) {
                    break;
                }
                AriaProtocolModels.RecipeIngredient entry = new AriaProtocolModels.RecipeIngredient();
                entry.itemId = truncate(representativeItemId, 160);
                entry.count = 1;
                entry.tag = tagName == null ? null : truncate(tagName, 160);
                byKey.put(mapKey, entry);
            } else {
                existing.count = Math.min(999, existing.count + 1);
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static void extractEnchantments(ItemEnchantments enchantments, List<String> out) {
        if (enchantments == null || enchantments.isEmpty()) {
            return;
        }
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchantments.entrySet()) {
            if (out.size() >= 32) {
                break;
            }
            String id = entry.getKey()
                    .unwrapKey()
                    .map(key -> key.location().toString())
                    .orElse("unknown_enchantment");
            out.add(id + " " + entry.getIntValue());
        }
    }

    static boolean isInterestingBlock(String blockId) {
        if (blockId == null || blockId.isEmpty()) {
            return false;
        }
        String lower = blockId.toLowerCase(Locale.ROOT);
        for (String token : INTERESTING_BLOCK_TOKENS) {
            if (lower.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static AriaProtocolModels.ObservedContainer copyContainer(AriaProtocolModels.ObservedContainer src) {
        AriaProtocolModels.ObservedContainer copy = new AriaProtocolModels.ObservedContainer();
        copy.containerId = src.containerId;
        copy.label = src.label;
        copy.dimension = src.dimension;
        copy.position = src.position == null
                ? null
                : new AriaProtocolModels.Position3D(src.position.x, src.position.y, src.position.z);
        copy.observedAtMs = src.observedAtMs;
        copy.provenance = "observed_container";
        if (src.items != null) {
            for (AriaProtocolModels.ItemStackSummary item : src.items) {
                if (copy.items.size() >= 128) {
                    break;
                }
                copy.items.add(item);
            }
        }
        return copy;
    }

    private static AriaProtocolModels.ObservedTrade copyTrade(AriaProtocolModels.ObservedTrade src) {
        AriaProtocolModels.ObservedTrade copy = new AriaProtocolModels.ObservedTrade();
        copy.tradeId = src.tradeId;
        copy.villagerProfession = src.villagerProfession;
        copy.locationLabel = src.locationLabel;
        copy.inputs = new ArrayList<>(src.inputs);
        copy.output = src.output;
        copy.uses = src.uses;
        copy.maxUses = src.maxUses;
        copy.observedAtMs = src.observedAtMs;
        copy.provenance = "observed_trade";
        return copy;
    }

    private static void addUnknownField(AriaProtocolModels.WorldSnapshot snap, String field) {
        if (snap.unknownFields.size() < MAX_UNKNOWN_FIELDS && !snap.unknownFields.contains(field)) {
            snap.unknownFields.add(field);
        }
    }

    static double round2(double value) {
        return Math.round(value * 100.0D) / 100.0D;
    }

    static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    static String truncate(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        return raw.length() <= maxLen ? raw : raw.substring(0, maxLen);
    }
}
