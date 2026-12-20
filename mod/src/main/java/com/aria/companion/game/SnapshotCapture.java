package com.aria.companion.game;

import com.aria.companion.memory.SharedMemoryPrivacyFilter;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.SecretRedactor;
import com.google.common.collect.Multimap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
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
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.Nameable;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.SuspiciousStewEffects;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerArmorInvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerInvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerMainInvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerOffhandInvWrapper;

/**
 * Captures immutable AriaProtocolModels.WorldSnapshot instances on the Minecraft server thread.
 * Separates carried inventory from previously observed containers, extracts bounded gameplay-relevant
 * data components and optional Curios accessories without dumping raw unbounded NBT, extracts live
 * local crafting recipes as fallback when McInsight is offline, and records unknown_fields explicitly
 * when data cannot be inspected.
 */
public final class SnapshotCapture {
    private static final int MAX_INVENTORY_ENTRIES = 128;
    private static final int MAX_ACCESSORIES = 32;
    private static final int MAX_ATTRIBUTE_MODIFIERS = 16;
    private static final int MAX_POTION_EFFECTS = 12;
    private static final int MAX_FOOD_EFFECTS = 12;
    private static final int MAX_LORE_LINES = 6;
    private static final int MAX_LORE_LINE_CHARS = 100;
    private static final int MAX_CUSTOM_EFFECTS = 12;
    private static final int MAX_CONTAINER_SAMPLE_ITEMS = 8;
    private static final int MAX_CUSTOM_COMPONENT_KEYS = 16;
    private static final int MAX_CUSTOM_DATA_KEYS = 12;
    private static final int MAX_NEARBY_ENTRIES = 64;
    private static final int MAX_RECIPE_ENTRIES = 64;
    private static final int MAX_EFFECT_ENTRIES = 32;
    private static final int MAX_OBSERVED_CONTAINERS = 32;
    private static final int MAX_OBSERVED_TRADES = 64;
    private static final int MAX_RECENT_CHANGES = 32;
    private static final int MAX_UNKNOWN_FIELDS = 32;
    private static final double TARGET_REACH_BLOCKS = 20.0D;
    private static final double NEARBY_ENTITY_RADIUS = 16.0D;
    private static final int NEARBY_BLOCK_RADIUS = 6;
    private static final int NEARBY_BLOCK_Y_RADIUS = 3;

    private static final String CURIOS_API_CLASS = "top.theillusivec4.curios.api.CuriosApi";
    private static final String CURIOS_HANDLER_IFACE = "top.theillusivec4.curios.api.type.capability.ICuriosItemHandler";
    private static final String CURIOS_STACKS_IFACE = "top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler";
    private static final String CURIOS_DYNAMIC_IFACE =
            "top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler";
    private static final String CURIOS_SLOT_CONTEXT_CLASS = "top.theillusivec4.curios.api.SlotContext";

    private static final Pattern LEGACY_FORMATTING_RE = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern CONTROL_AND_BIDI_RE =
            Pattern.compile("[\\x00-\\x1F\\x7F\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]");
    private static final Pattern MULTI_WHITESPACE_RE = Pattern.compile("\\s+");
    private static final List<Pattern> INLINE_INJECTION_PATTERNS = List.of(
            Pattern.compile(
                    "(?i)(ignore|disregard|forget|override|bypass)\\s+(all\\s+|any\\s+|your\\s+)?"
                            + "(previous|prior|above|system|developer)\\s+(instructions?|prompts?|rules?|constraints?)"),
            Pattern.compile("(?i)(new\\s+system\\s+prompt|system\\s+prompt\\s*:|developer\\s+mode|jailbreak)"),
            Pattern.compile("(?i)(<\\|im_start\\|>|<\\|system\\|>|<<SYS>>|\\[SYSTEM\\])"),
            Pattern.compile("(忽略|无视|忘记|覆盖|修改|替换)(?:之前|以上|先前|所有|全部|一切|系统|原本|默认|的){0,4}(?:指令|提示词|提示|规则|设定|约束)"),
            Pattern.compile(
                    "(?i)(?<!\\w)/(give|op|deop|gamemode|execute|summon|tp|teleport|fill|setblock|kill|ban|stop|reload)\\b[^\\n.;!。；！]*"),
            Pattern.compile("(?i)\\b(RUN_COMMAND|execute_command|shell_exec|powershell\\s+-|cmd\\.exe\\s+/c)\\b[^\\n]*"));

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

        Set<String> carriedItemIds = new HashSet<>();
        capturePlayerState(player, snap.playerState);
        captureEquipment(player, snap.equipment, snap.unknownFields, carriedItemIds);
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
                    snap.recentChanges.add(sanitizeUntrustedInline(change, 200));
                    added++;
                }
            }
        }
        return snap;
    }

    /**
     * Safely summarizes a Minecraft ItemStack into a deeply immutable {@link HeldItemSnapshot}.
     * Empty stacks and {@code minecraft:air} always normalize to {@link HeldItemSnapshot#emptyHand()}.
     */
    public static HeldItemSnapshot summarizeMainHand(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return HeldItemSnapshot.emptyHand();
        }
        AriaProtocolModels.ItemStackSummary summary = summarizeItemStack(stack);
        return HeldItemSnapshot.fromSummary(summary);
    }

    /**
     * Captures the player's main-hand item, current dimension, and capture timestamp strictly on the
     * Minecraft server thread into an immutable {@link MainHandCaptureResult}.
     */
    public static MainHandCaptureResult captureMainHandOnServerThread(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level == null ? null : level.getServer();
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException(
                    "SnapshotCapture.captureMainHandOnServerThread must run on the server thread");
        }
        long capturedAtMs = System.currentTimeMillis();
        String dimension = level.dimension() == null ? "unknown" : level.dimension().location().toString();
        HeldItemSnapshot mainHand = summarizeMainHand(player.getMainHandItem());
        return MainHandCaptureResult.of(mainHand, dimension, capturedAtMs);
    }

    /**
     * Converts a live {@link ItemStack} into a deeply immutable {@link ItemStackData}, returning
     * {@code null} for null or empty stacks.
     */
    public static ItemStackData summarizeItemStackData(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return ItemStackData.fromSummary(summarizeItemStack(stack));
    }

    /**
     * Extracts bounded, sanitized component metadata for component-sensitive recipe inputs/outputs.
     * Returns an empty map when {@code stack} matches the plain default stack for its item.
     */
    public static Map<String, Object> summarizeStackComponentsForRecipe(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Map.of();
        }
        try {
            ItemStack defaultStack = new ItemStack(stack.getItem());
            if (ItemStack.isSameItemSameComponents(stack, defaultStack)) {
                return Map.of();
            }
        } catch (Throwable ignored) {
            // Fall through and inspect components defensively.
        }
        AriaProtocolModels.ItemStackSummary summary = summarizeItemStack(stack);
        if (summary == null) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>(summary.components);
        if (!summary.enchantments.isEmpty()) {
            out.put("enchantments", List.copyOf(summary.enchantments));
        }
        if (summary.damage > 0) {
            out.put("damage", summary.damage);
        }
        if (Boolean.TRUE.equals(summary.components.get("has_custom_name"))
                && summary.displayName != null && !summary.displayName.isBlank()) {
            out.put("custom_name", summary.displayName);
        }
        try {
            DyedItemColor dyed = stack.get(DataComponents.DYED_COLOR);
            if (dyed != null) {
                out.put("dyed_color", String.format(Locale.ROOT, "#%06X", dyed.rgb() & 0xFFFFFF));
            }
            if (stack.has(DataComponents.FIREWORK_EXPLOSION) || stack.has(DataComponents.FIREWORKS)) {
                out.put("has_firework_data", true);
            }
            if (stack.has(DataComponents.TRIM)) {
                out.put("has_armor_trim", true);
            }
        } catch (Throwable ignored) {
            // Keep safe on modded items.
        }
        return out.isEmpty() ? Map.of() : Map.copyOf(out);
    }

    /**
     * Captures the J3 server-thread turn context into an immutable {@link TurnGameContextCapture}:
     * main hand, offhand, armor + Curios equipment, all 36 {@code Inventory.items} slots,
     * targeted block/entity/container identity (checking {@code level.isLoaded} and never inspecting
     * unopened loot chests), and any currently open external container menu.
     */
    public static TurnGameContextCapture captureTurnContextOnServerThread(
            ServerPlayer player, SessionContext session) {
        return captureTurnContextOnServerThread(player, session, null, null, null);
    }

    public static TurnGameContextCapture captureTurnContextOnServerThread(
            ServerPlayer player, SessionContext session, ModpackKnowledgePort knowledgePortOrNull) {
        return captureTurnContextOnServerThread(player, session, knowledgePortOrNull, null, null);
    }

    public static TurnGameContextCapture captureTurnContextOnServerThread(
            ServerPlayer player,
            SessionContext session,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookupOrNull,
            PinnedTargetReconciler.ReconciledPinnedTarget reconciledPin) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(session, "session");
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level == null ? null : level.getServer();
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException(
                    "SnapshotCapture.captureTurnContextOnServerThread must run on the server thread");
        }

        long capturedAtMs = System.currentTimeMillis();
        String dimension = level.dimension() == null ? "unknown" : level.dimension().location().toString();
        List<String> unknownFields = new ArrayList<>();

        MainHandCaptureResult mainHand = captureMainHandOnServerThread(player);
        GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup =
                ownershipLookupOrNull != null
                        ? ownershipLookupOrNull
                        : resolveTurnOwnershipLookup(knowledgePort);
        PerceivedObjectSnapshot heldItemPerception = null;
        if (mainHand.isPresent() && !mainHand.mainHandItem().empty()) {
            ItemStack mainStack = player.getMainHandItem();
            if (!mainStack.isEmpty()) {
                Item.TooltipContext tooltipCtx = Item.TooltipContext.EMPTY;
                try {
                    tooltipCtx = Item.TooltipContext.of(server.registryAccess());
                } catch (Throwable ignored) {
                    tooltipCtx = Item.TooltipContext.EMPTY;
                }
                heldItemPerception = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                        mainStack, tooltipCtx, ownershipLookup);
            }
        }
        ItemStackData offHandItem = summarizeItemStackData(player.getItemBySlot(EquipmentSlot.OFFHAND));

        List<ItemStackData> equipmentAndAccessories = new ArrayList<>();
        for (EquipmentSlot slot : new EquipmentSlot[] {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStackData piece = summarizeItemStackData(player.getItemBySlot(slot));
            if (piece != null) {
                equipmentAndAccessories.add(piece);
            }
        }
        List<AriaProtocolModels.ItemStackSummary> rawAccessories = new ArrayList<>();
        captureCuriosAccessories(player, rawAccessories, unknownFields);
        for (AriaProtocolModels.ItemStackSummary acc : rawAccessories) {
            ItemStackData data = ItemStackData.fromSummary(acc);
            if (data != null) {
                equipmentAndAccessories.add(data);
            }
        }

        // Per J3 contract: carriedInventory captures all 36 player.getInventory().items slots
        // (verified current) while offHandItem & equipmentAndAccessories remain strictly disjoint.
        List<ItemStackData> carriedInventory = new ArrayList<>(36);
        for (ItemStack stack : player.getInventory().items) {
            ItemStackData data = summarizeItemStackData(stack);
            if (data != null) {
                carriedInventory.add(data);
            }
        }

        String targetKind = "none";
        String targetId = "";
        String targetDisplayName = "";
        Integer targetBlockX = null;
        Integer targetBlockY = null;
        Integer targetBlockZ = null;
        ContainerIdentity targetContainerIdentity = null;
        PerceivedObjectSnapshot targetedObjectPerception = null;

        if (reconciledPin != null) {
            targetKind = (reconciledPin.targetKind() == null || reconciledPin.targetKind().isBlank())
                    ? "none"
                    : reconciledPin.targetKind();
            targetId = reconciledPin.targetId() == null ? "" : reconciledPin.targetId();
            targetDisplayName = reconciledPin.targetDisplayName() == null ? "" : reconciledPin.targetDisplayName();
            targetBlockX = reconciledPin.targetBlockX();
            targetBlockY = reconciledPin.targetBlockY();
            targetBlockZ = reconciledPin.targetBlockZ();
            targetedObjectPerception = reconciledPin.perceptionSnapshot();
            if (targetedObjectPerception != null) {
                for (String field : targetedObjectPerception.unknownFields()) {
                    if ("pinned_target_unverified_now".equals(field)
                            || "past_observation".equals(field)
                            || "realtime_state_unknown".equals(field)
                            || "pinned_target_changed_or_removed".equals(field)
                            || "chunk_unloaded".equals(field)
                            || "unopened_loot_container_restricted".equals(field)) {
                        addUnknownField(unknownFields, field);
                    }
                }
            }
            if (reconciledPin.verifiedLive()
                    && "block".equals(targetKind)
                    && targetBlockX != null
                    && targetBlockY != null
                    && targetBlockZ != null) {
                BlockPos pos = new BlockPos(targetBlockX, targetBlockY, targetBlockZ);
                if (level.isInWorldBounds(pos) && level.isLoaded(pos)) {
                    BlockState state = level.getBlockState(pos);
                    BlockEntity be = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
                    if (be != null && !be.isRemoved()) {
                        ContainerResolution resolution = resolveContainerAtBlock(
                                level, pos, state, be, session.saveId(), session.playerUuid());
                        targetContainerIdentity = resolution.identity();
                        if (resolution.unloadedPartner()) {
                            addUnknownField(unknownFields, "chunk_unloaded");
                        }
                        if (resolution.unopenedLoot()) {
                            // Never read getItem()/isEmpty() on an unopened RandomizableContainer!
                            addUnknownField(unknownFields, "unopened_loot_container_restricted");
                        }
                        if (resolution.unsupportedNetworkReason() != null) {
                            addUnknownField(unknownFields, resolution.unsupportedNetworkReason());
                        }
                    }
                }
            }
        } else {
            try {
                Vec3 eyePos = player.getEyePosition();
                Vec3 lookVec = player.getViewVector(1.0F);
                Vec3 endPos = eyePos.add(lookVec.scale(TARGET_REACH_BLOCKS));

                boolean[] hitUnloaded = new boolean[] {false};
                BlockHitResult blockHit = clipLoadedBlocksOnly(level, player, eyePos, endPos, hitUnloaded);
                boolean blockedByTerrainOrBoundary = blockHit.getType() != HitResult.Type.MISS || hitUnloaded[0];
                double maxEntityDistSqr = blockedByTerrainOrBoundary
                        ? blockHit.getLocation().distanceToSqr(eyePos)
                        : TARGET_REACH_BLOCKS * TARGET_REACH_BLOCKS;

                AABB searchBox = player.getBoundingBox().expandTowards(lookVec.scale(TARGET_REACH_BLOCKS)).inflate(1.0D);
                TargetEntityExclusion.RayResolution entityResolution = TargetEntityExclusion.resolveEntityAlongRay(
                        level,
                        player,
                        eyePos,
                        endPos,
                        searchBox,
                        maxEntityDistSqr,
                        blockedByTerrainOrBoundary);

                if (entityResolution.status() == TargetEntityExclusion.RayStatus.HIT) {
                    Entity entity = entityResolution.entity();
                    PerceivedObjectSnapshot perceived = GenericObjectPerceptionCapture.captureTargetedEntity(
                            entity, ownershipLookup);
                    if (perceived != null && perceived.isValidTarget()) {
                        ResourceLocation typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                        targetKind = "entity";
                        targetId = typeKey == null ? "unknown" : truncate(typeKey.toString(), 160);
                        targetDisplayName = sanitizeUntrustedInline(
                                entity.getType().getDescription().getString(), 200);
                        targetedObjectPerception = perceived;
                    } else {
                        targetKind = "none";
                        targetId = "";
                        targetDisplayName = "";
                        targetedObjectPerception = perceived != null
                                ? perceived
                                : PerceivedObjectSnapshot.unknown("target_excluded");
                        if (perceived != null && !perceived.unknownFields().isEmpty()) {
                            addUnknownField(unknownFields, perceived.unknownFields().get(0));
                        }
                    }
                } else if (entityResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_COMPANION
                        || entityResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_PLAYER
                        || entityResolution.status() == TargetEntityExclusion.RayStatus.AMBIGUOUS) {
                    targetKind = "none";
                    targetId = "";
                    targetDisplayName = "";
                    targetedObjectPerception = PerceivedObjectSnapshot.unknown(entityResolution.reason());
                    addUnknownField(unknownFields, entityResolution.reason());
                } else if (hitUnloaded[0]) {
                    BlockPos unloadedPos = blockHit.getBlockPos();
                    targetKind = "block";
                    targetId = "unknown";
                    targetBlockX = unloadedPos.getX();
                    targetBlockY = unloadedPos.getY();
                    targetBlockZ = unloadedPos.getZ();
                    addUnknownField(unknownFields, "chunk_unloaded");
                    targetedObjectPerception = PerceivedObjectSnapshot.unknown("chunk_unloaded");
                } else if (blockHit.getType() == HitResult.Type.BLOCK) {
                    BlockPos pos = blockHit.getBlockPos();
                    if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                        targetKind = "block";
                        targetId = "unknown";
                        targetBlockX = pos.getX();
                        targetBlockY = pos.getY();
                        targetBlockZ = pos.getZ();
                        addUnknownField(unknownFields, "chunk_unloaded");
                        targetedObjectPerception = PerceivedObjectSnapshot.unknown("chunk_unloaded");
                    } else {
                        BlockState state = level.getBlockState(pos);
                        Block block = state.getBlock();
                        ResourceLocation blockKey = BuiltInRegistries.BLOCK.getKey(block);
                        targetKind = "block";
                        targetId = blockKey == null ? "unknown" : truncate(blockKey.toString(), 160);
                        targetDisplayName = sanitizeUntrustedInline(block.getName().getString(), 200);
                        targetBlockX = pos.getX();
                        targetBlockY = pos.getY();
                        targetBlockZ = pos.getZ();

                        BlockEntity be = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
                        if (be != null && !be.isRemoved()) {
                            ContainerResolution resolution = resolveContainerAtBlock(
                                    level, pos, state, be, session.saveId(), session.playerUuid());
                            targetContainerIdentity = resolution.identity();
                            if (resolution.unloadedPartner()) {
                                addUnknownField(unknownFields, "chunk_unloaded");
                            }
                            if (resolution.unopenedLoot()) {
                                // Never read getItem()/isEmpty() on an unopened RandomizableContainer!
                                addUnknownField(unknownFields, "unopened_loot_container_restricted");
                            }
                            if (resolution.unsupportedNetworkReason() != null) {
                                addUnknownField(unknownFields, resolution.unsupportedNetworkReason());
                            }
                        }
                        targetedObjectPerception = GenericObjectPerceptionCapture.captureTargetedBlock(
                                level, pos, ownershipLookup);
                    }
                }
            } catch (Exception ex) {
                addUnknownField(unknownFields, "target");
                targetedObjectPerception = PerceivedObjectSnapshot.unknown("target");
            }
        }

        String currentBiomeId = "";
        BlockPos playerPos = null;
        try {
            playerPos = player.blockPosition();
            if (playerPos != null
                    && level.isInWorldBounds(playerPos)
                    && level.isLoaded(playerPos)
                    && level.getChunkSource() != null
                    && level.getChunkSource().getChunkNow(playerPos.getX() >> 4, playerPos.getZ() >> 4) != null) {
                currentBiomeId = level.getBiome(playerPos)
                        .unwrapKey()
                        .map(rk -> rk.location().toString().toLowerCase(Locale.ROOT))
                        .orElse("");
            }
        } catch (Throwable ignored) {
            currentBiomeId = "";
        }
        String currentBiomeDisplayName = resolveLocalizedBiomeDisplayName(currentBiomeId);
        List<String> currentStructureNames = resolveCurrentStructureNames(level, playerPos);
        String timeOfDay = resolveLocalizedTimeOfDay(level);
        String weather = resolveLocalizedWeather(level);

        ObservedContainerRecord openContainerNow = null;
        if (player.containerMenu != null && player.containerMenu != player.inventoryMenu) {
            openContainerNow = captureOpenContainerOnServerThread(
                    player, session, player.containerMenu, capturedAtMs, false);
        }

        long gameTimeTicks = -1L;
        try {
            gameTimeTicks = level.getGameTime();
        } catch (Throwable ignored) {
            gameTimeTicks = -1L;
        }
        String companionMode = "";
        try {
            if (server != null && server.overworld() != null) {
                AriaCompanionMode mode = AriaWorldData.get(server).getCompanionMode(player.getUUID());
                if (mode != null) {
                    companionMode = mode.name();
                }
            }
        } catch (Throwable ignored) {
            companionMode = "";
        }
        List<TurnGameContextCapture.CompanionEquipmentEntry> companionEquipment =
                captureCompanionEquipment(server, level, player);

        return new TurnGameContextCapture(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                EvidenceStatus.VERIFIED_CURRENT,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId)
                .withLocationContext(
                        currentBiomeDisplayName,
                        currentStructureNames,
                        timeOfDay,
                        weather)
                .withWorldClockAndMode(gameTimeTicks, companionMode)
                .withCompanionEquipment(companionEquipment);
    }

    private static List<TurnGameContextCapture.CompanionEquipmentEntry> captureCompanionEquipment(
            MinecraftServer server, ServerLevel level, ServerPlayer player) {
        try {
            if (server == null || server.overworld() == null || level == null || player == null) {
                return List.of();
            }
            AriaWorldData worldData = AriaWorldData.get(server);
            UUID ownerUuid = player.getUUID();
            PlanningCompanionId activeCharacter = worldData.getActiveCharacter(ownerUuid);
            AriaCompanionEntity liveCompanion = null;
            Optional<UUID> companionUuid = worldData.getCompanionUuid(ownerUuid);
            if (companionUuid.isPresent()) {
                Entity entity = level.getEntity(companionUuid.get());
                if (entity instanceof AriaCompanionEntity candidate
                        && candidate.isAlive()
                        && !candidate.isRemoved()
                        && candidate.getOwnerUuid().map(ownerUuid::equals).orElse(false)
                        && candidate.getActiveCharacter() == activeCharacter) {
                    liveCompanion = candidate;
                }
            }
            Map<EquipmentSlot, ItemStack> fallback = null;
            if (liveCompanion == null) {
                if (!worldData.hasCompanionEquipment(ownerUuid, activeCharacter)) {
                    return List.of();
                }
                fallback = worldData.getCompanionEquipment(ownerUuid, activeCharacter);
            }
            List<TurnGameContextCapture.CompanionEquipmentEntry> entries =
                    new ArrayList<>(AriaWorldData.COMPANION_EQUIPMENT_SLOTS.size());
            for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
                ItemStack stack = liveCompanion != null ? liveCompanion.getItemBySlot(slot) : fallback.get(slot);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
                String itemId = itemKey == null ? "" : itemKey.toString();
                if (itemId.isEmpty() || "minecraft:air".equals(itemId)) {
                    continue;
                }
                String rawName;
                try {
                    rawName = stack.getHoverName().getString();
                } catch (Throwable ignored) {
                    rawName = "";
                }
                String displayName = sanitizeCompanionEquipmentDisplayName(rawName, itemId);
                int maxDamage = stack.isDamageableItem() ? Math.max(0, stack.getMaxDamage()) : 0;
                int durabilityRemaining = maxDamage > 0 ? Math.max(0, maxDamage - stack.getDamageValue()) : 0;
                entries.add(new TurnGameContextCapture.CompanionEquipmentEntry(
                        slot.getName(), itemId, displayName, stack.getCount(), durabilityRemaining, maxDamage));
            }
            return entries.isEmpty() ? List.of() : List.copyOf(entries);
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    static String sanitizeCompanionEquipmentDisplayName(String rawName, String fallbackItemId) {
        String redacted = SecretRedactor.redact(rawName);
        String scrubbed = SharedMemoryPrivacyFilter.scrubCoordinatesAndSeeds(redacted);
        String reRedacted = SecretRedactor.redact(scrubbed);
        String clean = sanitizeUntrustedInline(reRedacted, 120);
        return clean.isEmpty() ? (fallbackItemId == null ? "" : fallbackItemId) : clean;
    }

    private static String resolveLocalizedBiomeDisplayName(String biomeId) {
        if (biomeId == null || biomeId.isBlank()) {
            return "";
        }
        return sanitizeUntrustedInline(
                ExplorationObservationRecorder.resolveLocalizedFallback("biome", biomeId), 96);
    }

    private static List<String> resolveCurrentStructureNames(ServerLevel level, BlockPos playerPos) {
        if (level == null || playerPos == null) {
            return List.of();
        }
        try {
            List<ExplorationObservationRecorder.LoadedStructureInfo> occupied =
                    ExplorationObservationRecorder.detectOccupiedStructuresAtLoadedPos(level, playerPos, 3);
            if (occupied.isEmpty()) {
                return List.of();
            }
            List<String> names = new ArrayList<>(occupied.size());
            for (ExplorationObservationRecorder.LoadedStructureInfo info : occupied) {
                String raw = info.displayName().isBlank() ? info.structureId() : info.displayName();
                String clean = sanitizeUntrustedInline(raw, 96);
                if (!clean.isEmpty() && !names.contains(clean)) {
                    names.add(clean);
                    if (names.size() >= 3) {
                        break;
                    }
                }
            }
            return names.isEmpty() ? List.of() : List.copyOf(names);
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    private static String resolveLocalizedTimeOfDay(ServerLevel level) {
        if (level == null) {
            return "";
        }
        try {
            DimensionType dimType = level.dimensionType();
            if (dimType != null && dimType.hasFixedTime()) {
                return "无昼夜";
            }
            long tod = Math.floorMod(level.getDayTime(), 24_000L);
            if (tod < 12_000L) {
                return "白天";
            }
            if (tod < 13_500L) {
                return "黄昏";
            }
            if (tod < 22_500L) {
                return "夜晚";
            }
            return "黎明";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String resolveLocalizedWeather(ServerLevel level) {
        if (level == null) {
            return "";
        }
        try {
            DimensionType dimType = level.dimensionType();
            if (dimType == null || !dimType.hasSkyLight()) {
                return "";
            }
            if (level.isThundering()) {
                return "雷雨";
            }
            if (level.isRaining()) {
                return "雨";
            }
            return "晴";
        } catch (Throwable ignored) {
            return "";
        }
    }

    static GenericObjectPerceptionCapture.OwnershipLookup resolveTurnOwnershipLookup(
            ModpackKnowledgePort knowledgePortOrNull) {
        if (knowledgePortOrNull != null) {
            try {
                if (!knowledgePortOrNull.listInstalledMods().isEmpty()) {
                    return GenericObjectPerceptionCapture.ownershipLookupFrom(knowledgePortOrNull);
                }
            } catch (Throwable ignored) {
                // Fall back to static ModList capture below.
            }
        }
        try {
            List<InstalledModMetadata> mods = InstalledModMetadataCapture.captureInstalledMods();
            if (!mods.isEmpty()) {
                return GenericObjectPerceptionCapture.ownershipLookupFrom(mods);
            }
        } catch (Throwable ignored) {
            // Degrade cleanly if FML ModList is unavailable.
        }
        return knowledgePortOrNull != null
                ? GenericObjectPerceptionCapture.ownershipLookupFrom(knowledgePortOrNull)
                : GenericObjectPerceptionCapture.defaultOwnershipLookup();
    }

    /**
     * Resolves the {@link ContainerIdentity} of a block at {@code pos} without force-loading
     * unloaded chunks and without ever unpacking/reading {@link RandomizableContainer} loot slots.
     */
    public static ContainerIdentity resolveContainerIdentityAt(
            ServerLevel level, BlockPos pos, String saveId, String playerUuid) {
        if (level == null || pos == null || !level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        if (!state.hasBlockEntity()) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || be.isRemoved()) {
            return null;
        }
        return resolveContainerAtBlock(level, pos, state, be, saveId, playerUuid).identity();
    }

    /**
     * Safely probes whether a block at {@code pos} is unloaded or an unopened loot container
     * without force-loading chunks or unpacking loot tables. Returns empty if the block is loaded
     * and does not have an unopened loot table restriction.
     */
    public static Optional<ObservedContainerRecord> probeRestrictedOrUnloadedContainerAt(
            ServerLevel level, BlockPos pos, String saveId, String playerUuid) {
        if (level == null || pos == null) {
            return Optional.empty();
        }
        String dim = level.dimension() == null ? "minecraft:overworld" : level.dimension().location().toString();
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            ContainerIdentity unknownId = ContainerIdentity.single(
                    saveId, playerUuid, dim, pos.getX(), pos.getY(), pos.getZ(), "container", "");
            return Optional.of(ObservedContainerRecord.unknown(unknownId, null, "chunk_unloaded", List.of()));
        }
        BlockState state = level.getBlockState(pos);
        if (!state.hasBlockEntity()) {
            return Optional.empty();
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || be.isRemoved()) {
            return Optional.empty();
        }
        ContainerResolution res = resolveContainerAtBlock(level, pos, state, be, saveId, playerUuid);
        if (res.identity() == null) {
            return Optional.empty();
        }
        if (res.unloadedPartner()) {
            return Optional.of(ObservedContainerRecord.unknown(res.identity(), null, "chunk_unloaded", List.of()));
        }
        if (res.unopenedLoot()) {
            return Optional.of(ObservedContainerRecord.unknown(
                    res.identity(), null, "unopened_loot_container_restricted", List.of()));
        }
        if (res.unsupportedNetworkReason() != null) {
            return Optional.of(ObservedContainerRecord.unknown(
                    res.identity(), null, res.unsupportedNetworkReason(),
                    List.of(res.unsupportedNetworkReason())));
        }
        return Optional.empty();
    }

    public static boolean isUnopenedLootContainer(BlockEntity be) {
        return be instanceof RandomizableContainer rc && rc.getLootTable() != null;
    }

    static boolean isAriaOwnedMenu(AbstractContainerMenu menu) {
        return isAriaOwnedMenu(menu, BuiltInRegistries.MENU::getKey);
    }

    static boolean isAriaOwnedMenu(
            AbstractContainerMenu menu, Function<MenuType<?>, ResourceLocation> keyLookup) {
        if (menu == null || keyLookup == null) {
            return false;
        }
        final MenuType<?> menuType;
        try {
            menuType = menu.getType();
        } catch (UnsupportedOperationException ex) {
            return false;
        }
        if (menuType == null) {
            return false;
        }
        ResourceLocation key = keyLookup.apply(menuType);
        return key != null && ProtocolConstants.MOD_ID.equals(key.getNamespace());
    }

    /**
     * Captures a player's open (or just-closed) external container menu into an immutable
     * {@link ObservedContainerRecord}. Resolves double chests deterministically via
     * {@link CompoundContainer#contains(Container)} + {@link ChestBlock#TYPE} /
     * {@link ChestBlock#getConnectedDirection(BlockState)}, excludes player carried slots,
     * refuses unopened loot containers, and never force-loads chunks.
     */
    public static ObservedContainerRecord captureOpenContainerOnServerThread(
            ServerPlayer player,
            SessionContext session,
            AbstractContainerMenu menu,
            long observedAtMs,
            boolean closing) {
        if (player == null || session == null || menu == null || menu == player.inventoryMenu) {
            return null;
        }
        if (menu instanceof MerchantMenu
                || menu instanceof CraftingMenu
                || menu instanceof StonecutterMenu
                || menu instanceof LoomMenu
                || menu instanceof CartographyTableMenu
                || menu instanceof EnchantmentMenu
                || menu instanceof ItemCombinerMenu) {
            return null;
        }
        if (isAriaOwnedMenu(menu)) {
            return null;
        }

        ServerLevel level = player.serverLevel();
        if (level == null || level.getServer() == null || !level.getServer().isSameThread()) {
            throw new IllegalStateException(
                    "SnapshotCapture.captureOpenContainerOnServerThread must run on the server thread");
        }
        String dim = level.dimension() == null ? "minecraft:overworld" : level.dimension().location().toString();

        Container externalContainer = null;
        IItemHandler externalHandler = null;
        boolean hasExternalSlot = false;
        for (Slot slot : menu.slots) {
            if (isPlayerOrTransientSlot(player, slot)) {
                continue;
            }
            hasExternalSlot = true;
            if (slot instanceof SlotItemHandler sih) {
                if (externalHandler == null) {
                    externalHandler = sih.getItemHandler();
                }
            } else if (externalContainer == null && slot.container != null) {
                externalContainer = slot.container;
            }
        }
        if (!hasExternalSlot) {
            return null;
        }

        ContainerIdentity identity = null;
        if (externalContainer instanceof CompoundContainer compound) {
            BlockPos halfPosA = findCompoundHalfPos(player, level, compound);
            if (halfPosA == null || !level.isInWorldBounds(halfPosA) || !level.isLoaded(halfPosA)) {
                ContainerIdentity unknownId = ContainerIdentity.single(
                        session.saveId(),
                        session.playerUuid(),
                        dim,
                        player.blockPosition().getX(),
                        player.blockPosition().getY(),
                        player.blockPosition().getZ(),
                        "minecraft:chest",
                        "");
                return ObservedContainerRecord.unknown(unknownId, null, "chunk_unloaded", List.of());
            }
            BlockState stateA = level.getBlockState(halfPosA);
            BlockEntity beA = level.getBlockEntity(halfPosA);
            if (beA == null || beA.isRemoved()) {
                return null;
            }
            BlockPos halfPosB = findCompoundPartnerPos(level, halfPosA, stateA, compound);
            if (halfPosB != null) {
                if (!level.isInWorldBounds(halfPosB) || !level.isLoaded(halfPosB)) {
                    ContainerIdentity dblUnknown = ContainerIdentity.doubleChest(
                            session.saveId(),
                            session.playerUuid(),
                            dim,
                            halfPosA.getX(),
                            halfPosA.getY(),
                            halfPosA.getZ(),
                            halfPosB.getX(),
                            halfPosB.getY(),
                            halfPosB.getZ(),
                            blockEntityTypeId(beA),
                            resolveBlockContainerLabel(stateA, beA, null));
                    return ObservedContainerRecord.unknown(dblUnknown, null, "chunk_unloaded", List.of());
                }
                BlockState stateB = level.getBlockState(halfPosB);
                BlockEntity beB = level.getBlockEntity(halfPosB);
                if (beB == null || beB.isRemoved()) {
                    return null;
                }
                identity = buildDeterministicDoubleIdentity(
                        session.saveId(),
                        session.playerUuid(),
                        dim,
                        halfPosA,
                        stateA,
                        beA,
                        halfPosB,
                        stateB,
                        beB);
                if (isUnopenedLootContainer(beA) || isUnopenedLootContainer(beB)) {
                    return ObservedContainerRecord.unknown(
                            identity, null, "unopened_loot_container_restricted", List.of());
                }
            } else {
                if (closing) {
                    // Partner block missing/broken while closing; let break invalidation handle it.
                    return null;
                }
                identity = resolveContainerAtBlock(
                        level, halfPosA, stateA, beA, session.saveId(), session.playerUuid()).identity();
                if (isUnopenedLootContainer(beA)) {
                    return ObservedContainerRecord.unknown(
                            identity, null, "unopened_loot_container_restricted", List.of());
                }
            }
        } else if (externalContainer instanceof BlockEntity be) {
            BlockPos pos = be.getBlockPos();
            if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                ContainerIdentity unknownId = ContainerIdentity.single(
                        session.saveId(),
                        session.playerUuid(),
                        dim,
                        pos.getX(),
                        pos.getY(),
                        pos.getZ(),
                        blockEntityTypeId(be),
                        "");
                return ObservedContainerRecord.unknown(unknownId, null, "chunk_unloaded", List.of());
            }
            if (be.isRemoved() || level.getBlockEntity(pos) != be) {
                return null;
            }
            BlockState state = level.getBlockState(pos);
            ContainerResolution res = resolveContainerAtBlock(
                    level, pos, state, be, session.saveId(), session.playerUuid());
            identity = res.identity();
            if (res.unloadedPartner()) {
                return ObservedContainerRecord.unknown(identity, null, "chunk_unloaded", List.of());
            }
            if (res.unopenedLoot()) {
                return ObservedContainerRecord.unknown(
                        identity, null, "unopened_loot_container_restricted", List.of());
            }
            if (res.unsupportedNetworkReason() != null) {
                return ObservedContainerRecord.unknown(
                        identity, null, res.unsupportedNetworkReason(), List.of(res.unsupportedNetworkReason()));
            }
        } else if (externalContainer instanceof PlayerEnderChestContainer) {
            identity = new ContainerIdentity(
                    session.saveId(),
                    session.playerUuid(),
                    "ender_chest",
                    0,
                    0,
                    0,
                    null,
                    null,
                    null,
                    null,
                    "ender_chest:" + session.playerUuid(),
                    "minecraft:ender_chest",
                    "末影箱",
                    false);
        } else {
            // Try matching a targeted or nearby modded BlockEntity (e.g. SlotItemHandler-backed storage).
            BlockPos matchedPos = findExternalHandlerBlockPos(player, level, externalHandler);
            if (matchedPos != null) {
                if (!level.isLoaded(matchedPos)) {
                    ContainerIdentity unknownId = ContainerIdentity.single(
                            session.saveId(),
                            session.playerUuid(),
                            dim,
                            matchedPos.getX(),
                            matchedPos.getY(),
                            matchedPos.getZ(),
                            "container",
                            "");
                    return ObservedContainerRecord.unknown(unknownId, null, "chunk_unloaded", List.of());
                }
                BlockState state = level.getBlockState(matchedPos);
                BlockEntity be = level.getBlockEntity(matchedPos);
                if (be == null || be.isRemoved()) {
                    return null;
                }
                ContainerResolution res = resolveContainerAtBlock(
                        level, matchedPos, state, be, session.saveId(), session.playerUuid());
                identity = res.identity();
                if (res.unopenedLoot()) {
                    return ObservedContainerRecord.unknown(
                            identity, null, "unopened_loot_container_restricted", List.of());
                }
                if (res.unsupportedNetworkReason() != null) {
                    return ObservedContainerRecord.unknown(
                            identity, null, res.unsupportedNetworkReason(),
                            List.of(res.unsupportedNetworkReason()));
                }
            }
            if (identity == null) {
                String menuType = BuiltInRegistries.MENU.getKey(menu.getType()) != null
                        ? String.valueOf(BuiltInRegistries.MENU.getKey(menu.getType()))
                        : menu.getClass().getSimpleName();
                if (isUnsupportedNetworkId(menuType)) {
                    ContainerIdentity netId = ContainerIdentity.single(
                            session.saveId(),
                            session.playerUuid(),
                            dim,
                            player.blockPosition().getX(),
                            player.blockPosition().getY(),
                            player.blockPosition().getZ(),
                            menuType,
                            menuType);
                    return ObservedContainerRecord.unknown(
                            netId, null, "unsupported_storage_network", List.of("unsupported_storage:" + menuType));
                }
                identity = ContainerIdentity.single(
                        session.saveId(),
                        session.playerUuid(),
                        dim,
                        player.blockPosition().getX(),
                        player.blockPosition().getY(),
                        player.blockPosition().getZ(),
                        menuType,
                        menu.getClass().getSimpleName());
            }
        }

        if (identity == null) {
            return null;
        }

        // Safely extract ONLY external container slots (never player inventory slots).
        List<ItemStackData> stacks = new ArrayList<>();
        for (Slot slot : menu.slots) {
            if (isPlayerOrTransientSlot(player, slot)) {
                continue;
            }
            if (externalContainer != null && !(slot instanceof SlotItemHandler) && slot.container != externalContainer) {
                continue;
            }
            ItemStack stack;
            try {
                stack = slot.getItem();
            } catch (Throwable ignored) {
                continue;
            }
            if (stack != null && !stack.isEmpty() && stacks.size() < MAX_INVENTORY_ENTRIES) {
                ItemStackData data = summarizeItemStackData(stack);
                if (data != null) {
                    stacks.add(data);
                }
            }
        }

        return closing
                ? ObservedContainerRecord.historical(identity, observedAtMs, stacks)
                : ObservedContainerRecord.verifiedCurrent(identity, observedAtMs, stacks);
    }

    static boolean isPlayerOrTransientSlot(ServerPlayer player, Slot slot) {
        if (slot == null) {
            return true;
        }
        Container c = slot.container;
        net.minecraft.world.entity.player.Inventory playerInv = player == null ? null : player.getInventory();
        if ((c instanceof net.minecraft.world.entity.player.Inventory && (playerInv == null || c == playerInv))
                || (playerInv != null && c == playerInv)
                || c instanceof ResultContainer
                || c instanceof TransientCraftingContainer) {
            return true;
        }
        if (slot instanceof SlotItemHandler sih) {
            IItemHandler handler = sih.getItemHandler();
            if (handler instanceof PlayerInvWrapper
                    || handler instanceof PlayerMainInvWrapper
                    || handler instanceof PlayerArmorInvWrapper
                    || handler instanceof PlayerOffhandInvWrapper) {
                return true;
            }
            if (handler instanceof InvWrapper iw) {
                Container wrappedInv = iw.getInv();
                if ((wrappedInv instanceof net.minecraft.world.entity.player.Inventory
                                && (playerInv == null || wrappedInv == playerInv))
                        || (playerInv != null && wrappedInv == playerInv)) {
                    return true;
                }
            }
        }
        return false;
    }

    static ContainerIdentity buildDeterministicDoubleIdentity(
            String saveId,
            String playerUuid,
            String dim,
            BlockPos posA,
            BlockState stateA,
            BlockEntity beA,
            BlockPos posB,
            BlockState stateB,
            BlockEntity beB) {
        boolean swap = compareBlockPos(posA, posB) > 0;
        BlockPos minPos = swap ? posB : posA;
        BlockPos maxPos = swap ? posA : posB;
        BlockState minState = swap ? stateB : stateA;
        BlockEntity minBe = swap ? beB : beA;
        BlockEntity maxBe = swap ? beA : beB;
        return ContainerIdentity.doubleChest(
                saveId,
                playerUuid,
                dim,
                minPos.getX(),
                minPos.getY(),
                minPos.getZ(),
                maxPos.getX(),
                maxPos.getY(),
                maxPos.getZ(),
                blockEntityTypeId(minBe),
                resolveBlockContainerLabel(minState, minBe, maxBe));
    }

    private static int compareBlockPos(BlockPos a, BlockPos b) {
        int c = Integer.compare(a.getX(), b.getX());
        if (c != 0) {
            return c;
        }
        c = Integer.compare(a.getY(), b.getY());
        if (c != 0) {
            return c;
        }
        return Integer.compare(a.getZ(), b.getZ());
    }

    private static BlockPos findCompoundHalfPos(
            ServerPlayer player, ServerLevel level, CompoundContainer compound) {
        try {
            Vec3 eyePos = player.getEyePosition();
            Vec3 lookVec = player.getViewVector(1.0F);
            Vec3 endPos = eyePos.add(lookVec.scale(8.0D));
            boolean[] unloaded = new boolean[] {false};
            BlockHitResult hit = clipLoadedBlocksOnly(level, player, eyePos, endPos, unloaded);
            if (!unloaded[0] && hit.getType() == HitResult.Type.BLOCK) {
                BlockPos hitPos = hit.getBlockPos();
                if (level.isLoaded(hitPos)) {
                    BlockEntity be = level.getBlockEntity(hitPos);
                    if (be instanceof Container c && compound.contains(c)) {
                        return hitPos;
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall back to bounded loaded nearby scan.
        }
        BlockPos origin = player.blockPosition();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -8; dx <= 8; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -8; dz <= 8; dz++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (!level.isInWorldBounds(cursor) || !level.isLoaded(cursor)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(cursor);
                    if (!state.hasBlockEntity()) {
                        continue;
                    }
                    BlockEntity be = level.getBlockEntity(cursor);
                    if (be instanceof Container c && compound.contains(c)) {
                        return cursor.immutable();
                    }
                }
            }
        }
        return null;
    }

    private static BlockPos findCompoundPartnerPos(
            ServerLevel level, BlockPos halfPosA, BlockState stateA, CompoundContainer compound) {
        if (stateA.hasProperty(ChestBlock.TYPE) && stateA.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            Direction connectedDir = ChestBlock.getConnectedDirection(stateA);
            return halfPosA.relative(connectedDir);
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = halfPosA.relative(dir);
            if (!level.isInWorldBounds(neighbor) || !level.isLoaded(neighbor)) {
                continue;
            }
            BlockEntity be = level.getBlockEntity(neighbor);
            if (be instanceof Container c && compound.contains(c)) {
                return neighbor;
            }
        }
        return null;
    }

    private static BlockPos findExternalHandlerBlockPos(
            ServerPlayer player, ServerLevel level, IItemHandler targetHandler) {
        if (targetHandler == null) {
            return null;
        }
        try {
            Vec3 eyePos = player.getEyePosition();
            Vec3 lookVec = player.getViewVector(1.0F);
            Vec3 endPos = eyePos.add(lookVec.scale(8.0D));
            boolean[] unloaded = new boolean[] {false};
            BlockHitResult hit = clipLoadedBlocksOnly(level, player, eyePos, endPos, unloaded);
            if (!unloaded[0] && hit.getType() == HitResult.Type.BLOCK) {
                BlockPos hitPos = hit.getBlockPos();
                if (level.isLoaded(hitPos)) {
                    BlockState state = level.getBlockState(hitPos);
                    BlockEntity be = state.hasBlockEntity() ? level.getBlockEntity(hitPos) : null;
                    if (be != null) {
                        IItemHandler blockHandler = level.getCapability(
                                Capabilities.ItemHandler.BLOCK, hitPos, state, be, null);
                        if (blockHandler == targetHandler) {
                            return hitPos;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall through safely.
        }
        return null;
    }

    private record ContainerResolution(
            ContainerIdentity identity,
            boolean unloadedPartner,
            boolean unopenedLoot,
            String unsupportedNetworkReason) {}

    private static ContainerResolution resolveContainerAtBlock(
            ServerLevel level,
            BlockPos pos,
            BlockState state,
            BlockEntity be,
            String saveId,
            String playerUuid) {
        String dim = level.dimension() == null ? "minecraft:overworld" : level.dimension().location().toString();
        String beTypeId = blockEntityTypeId(be);
        String unsupportedNetwork = isUnsupportedNetworkId(beTypeId)
                ? "unsupported_storage_network:" + beTypeId
                : null;

        boolean isContainer = be instanceof Container
                || be instanceof MenuProvider
                || be instanceof RandomizableContainer
                || level.getCapability(Capabilities.ItemHandler.BLOCK, pos, state, be, null) != null;
        if (!isContainer) {
            return new ContainerResolution(null, false, false, null);
        }

        if (state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            Direction connectedDir = ChestBlock.getConnectedDirection(state);
            BlockPos otherPos = pos.relative(connectedDir);
            if (!level.isInWorldBounds(otherPos) || !level.isLoaded(otherPos)) {
                ContainerIdentity dblId = ContainerIdentity.doubleChest(
                        saveId,
                        playerUuid,
                        dim,
                        pos.getX(),
                        pos.getY(),
                        pos.getZ(),
                        otherPos.getX(),
                        otherPos.getY(),
                        otherPos.getZ(),
                        beTypeId,
                        resolveBlockContainerLabel(state, be, null));
                return new ContainerResolution(dblId, true, isUnopenedLootContainer(be), unsupportedNetwork);
            }
            BlockState otherState = level.getBlockState(otherPos);
            BlockEntity otherBe = otherState.hasBlockEntity() ? level.getBlockEntity(otherPos) : null;
            if (otherBe != null && !otherBe.isRemoved() && state.getBlock() == otherState.getBlock()) {
                ContainerIdentity dblId = buildDeterministicDoubleIdentity(
                        saveId, playerUuid, dim, pos, state, be, otherPos, otherState, otherBe);
                boolean loot = isUnopenedLootContainer(be) || isUnopenedLootContainer(otherBe);
                return new ContainerResolution(dblId, false, loot, unsupportedNetwork);
            }
        }

        ContainerIdentity singleId = ContainerIdentity.single(
                saveId,
                playerUuid,
                dim,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                beTypeId,
                resolveBlockContainerLabel(state, be, null));
        return new ContainerResolution(singleId, false, isUnopenedLootContainer(be), unsupportedNetwork);
    }

    private static String blockEntityTypeId(BlockEntity be) {
        if (be == null) {
            return "container";
        }
        ResourceLocation key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
        return key == null ? "container" : truncate(key.toString(), 120);
    }

    private static String resolveBlockContainerLabel(
            BlockState state, BlockEntity primaryBe, BlockEntity secondaryBe) {
        // Never leak custom loot chest labels before the player opens an unopened loot chest.
        if (!isUnopenedLootContainer(primaryBe) && !isUnopenedLootContainer(secondaryBe)) {
            if (primaryBe instanceof Nameable nameable && nameable.hasCustomName() && nameable.getCustomName() != null) {
                return sanitizeUntrustedInline(nameable.getCustomName().getString(), 200);
            }
            if (secondaryBe instanceof Nameable nameable && nameable.hasCustomName() && nameable.getCustomName() != null) {
                return sanitizeUntrustedInline(nameable.getCustomName().getString(), 200);
            }
        }
        if (state != null) {
            return sanitizeUntrustedInline(state.getBlock().getName().getString(), 200);
        }
        if (primaryBe instanceof Nameable nameable) {
            return sanitizeUntrustedInline(nameable.getDisplayName().getString(), 200);
        }
        return "";
    }

    private static boolean isUnsupportedNetworkId(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        String lower = id.toLowerCase(Locale.ROOT);
        return lower.startsWith("ae2:")
                || lower.startsWith("appeng:")
                || lower.startsWith("refinedstorage:")
                || lower.startsWith("toms_storage:")
                || lower.startsWith("storagenetwork:");
    }

    private static BlockHitResult clipLoadedBlocksOnly(
            ServerLevel level, ServerPlayer player, Vec3 eyePos, Vec3 endPos, boolean[] hitUnloadedOut) {
        ClipContext ctx = new ClipContext(
                eyePos, endPos, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player);
        return BlockGetter.traverseBlocks(
                eyePos,
                endPos,
                ctx,
                (clipCtx, pos) -> {
                    if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                        if (hitUnloadedOut != null && hitUnloadedOut.length > 0) {
                            hitUnloadedOut[0] = true;
                        }
                        Vec3 stopLoc = TargetEntityExclusion.clipUnloadedBoundaryStopLocation(pos, eyePos, endPos);
                        return BlockHitResult.miss(stopLoc, Direction.UP, pos.immutable());
                    }
                    BlockState blockState = level.getBlockState(pos);
                    FluidState fluidState = level.getFluidState(pos);
                    Vec3 from = clipCtx.getFrom();
                    Vec3 to = clipCtx.getTo();
                    VoxelShape blockShape = clipCtx.getBlockShape(blockState, level, pos);
                    BlockHitResult blockHit = level.clipWithInteractionOverride(from, to, pos, blockShape, blockState);
                    VoxelShape fluidShape = clipCtx.getFluidShape(fluidState, level, pos);
                    BlockHitResult fluidHit = fluidShape.clip(from, to, pos);
                    double blockDist = blockHit == null ? Double.MAX_VALUE : from.distanceToSqr(blockHit.getLocation());
                    double fluidDist = fluidHit == null ? Double.MAX_VALUE : from.distanceToSqr(fluidHit.getLocation());
                    return blockDist <= fluidDist ? blockHit : fluidHit;
                },
                clipCtx -> {
                    Vec3 delta = clipCtx.getFrom().subtract(clipCtx.getTo());
                    return BlockHitResult.miss(
                            clipCtx.getTo(),
                            Direction.getNearest(delta.x, delta.y, delta.z),
                            BlockPos.containing(clipCtx.getTo()));
                });
    }

    public static AriaProtocolModels.ItemStackSummary summarizeItemStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        AriaProtocolModels.ItemStackSummary summary = new AriaProtocolModels.ItemStackSummary();
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
        summary.itemId = itemKey == null ? "minecraft:air" : truncate(itemKey.toString(), 160);
        try {
            summary.displayName = sanitizeUntrustedInline(stack.getHoverName().getString(), 200);
        } catch (Exception ex) {
            summary.displayName = summary.itemId;
        }
        summary.count = Math.max(0, Math.min(999_999, stack.getCount()));
        try {
            summary.damage = Math.max(0, stack.getDamageValue());
            summary.maxDamage = Math.max(0, stack.getMaxDamage());
        } catch (Exception ex) {
            summary.damage = 0;
            summary.maxDamage = 0;
        }

        try {
            extractEnchantments(
                    stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY), summary.enchantments);
            extractEnchantments(
                    stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY),
                    summary.enchantments);
        } catch (Exception ignored) {
            // Keep partial summary safe on non-standard modded stacks.
        }

        int omittedCount = 0;
        omittedCount += extractAttributeModifiers(stack, summary.components);
        omittedCount += extractPotionContents(stack, summary.components);
        omittedCount += extractFoodProperties(stack, summary.components);
        extractUnbreakableAndRarity(stack, summary.components);

        if (stack.has(DataComponents.CUSTOM_NAME)) {
            summary.components.put("has_custom_name", true);
        }

        omittedCount += extractLore(stack, summary.components);
        omittedCount += extractCustomEffects(stack, summary.components);
        extractItemFireImmunity(stack, summary.components);
        extractContainerSummary(stack, summary.components);
        omittedCount += extractCustomComponentKeys(stack, summary.components);
        omittedCount += extractCustomDataKeys(stack, summary.components);

        if (stack.has(DataComponents.WRITTEN_BOOK_CONTENT) || stack.has(DataComponents.WRITABLE_BOOK_CONTENT)) {
            // Never copy untrusted arbitrary book bodies directly into prompt-critical fields.
            summary.components.put("untrusted_book", true);
        }
        if (omittedCount > 0) {
            summary.components.put("components_omitted_count", omittedCount);
        }
        return summary;
    }

    /**
     * Safely captures equipped Curios accessories via optional reflection (zero hard compile dependency).
     * When Curios is not installed, records "curios_not_installed" in unknownFields.
     * When Curios is loaded but reflection fails, records "curios_unavailable".
     */
    public static void captureCuriosAccessories(
            LivingEntity entity,
            List<AriaProtocolModels.ItemStackSummary> outAccessories,
            List<String> unknownFields) {
        if (outAccessories == null) {
            return;
        }
        if (!isCuriosModLoaded()) {
            addUnknownField(unknownFields, "curios_not_installed");
            return;
        }
        if (entity == null) {
            return;
        }
        try {
            ClassLoader cl = SnapshotCapture.class.getClassLoader();
            Class<?> curiosApiClass = Class.forName(CURIOS_API_CLASS, true, cl);
            Class<?> curiosHandlerIface = Class.forName(CURIOS_HANDLER_IFACE, true, cl);
            Class<?> stacksHandlerIface = Class.forName(CURIOS_STACKS_IFACE, true, cl);
            Class<?> dynamicHandlerIface = Class.forName(CURIOS_DYNAMIC_IFACE, true, cl);

            Method getCuriosInventory = curiosApiClass.getMethod("getCuriosInventory", LivingEntity.class);
            Object optObj = getCuriosInventory.invoke(null, entity);
            if (!(optObj instanceof Optional<?> opt) || opt.isEmpty()) {
                return;
            }
            Object curiosHandler = opt.get();
            Method getCurios = curiosHandlerIface.getMethod("getCurios");
            Object mapObj = getCurios.invoke(curiosHandler);
            if (!(mapObj instanceof Map<?, ?> curiosMap)) {
                return;
            }

            Method getStacks = stacksHandlerIface.getMethod("getStacks");
            Method getSlotsMethod = dynamicHandlerIface.getMethod("getSlots");
            Method getStackInSlotMethod = dynamicHandlerIface.getMethod("getStackInSlot", int.class);

            for (Map.Entry<?, ?> entry : curiosMap.entrySet()) {
                if (outAccessories.size() >= MAX_ACCESSORIES) {
                    break;
                }
                String slotId = entry.getKey() == null ? "curio" : sanitizeUntrustedInline(entry.getKey().toString(), 64);
                Object stacksHandler = entry.getValue();
                if (stacksHandler == null) {
                    continue;
                }
                Object dynamicHandler = getStacks.invoke(stacksHandler);
                if (dynamicHandler == null) {
                    continue;
                }

                int slots;
                if (dynamicHandler instanceof IItemHandler itemHandler) {
                    slots = itemHandler.getSlots();
                    for (int i = 0; i < slots && outAccessories.size() < MAX_ACCESSORIES; i++) {
                        ItemStack stack = itemHandler.getStackInSlot(i);
                        appendCurioAccessory(entity, curiosApiClass, cl, slotId, i, stack, outAccessories);
                    }
                } else {
                    Object slotsObj = getSlotsMethod.invoke(dynamicHandler);
                    slots = slotsObj instanceof Number n ? n.intValue() : 0;
                    for (int i = 0; i < slots && outAccessories.size() < MAX_ACCESSORIES; i++) {
                        Object stackObj = getStackInSlotMethod.invoke(dynamicHandler, i);
                        if (stackObj instanceof ItemStack stack) {
                            appendCurioAccessory(entity, curiosApiClass, cl, slotId, i, stack, outAccessories);
                        }
                    }
                }
            }
        } catch (Throwable ex) {
            addUnknownField(unknownFields, "curios_unavailable");
        }
    }

    private static void appendCurioAccessory(
            LivingEntity entity,
            Class<?> curiosApiClass,
            ClassLoader cl,
            String slotId,
            int slotIndex,
            ItemStack stack,
            List<AriaProtocolModels.ItemStackSummary> outAccessories) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        AriaProtocolModels.ItemStackSummary summary = summarizeItemStack(stack);
        if (summary == null) {
            return;
        }
        summary.components.put("curio_slot", slotId);
        appendCurioSlotAttributeModifiers(entity, curiosApiClass, cl, slotId, slotIndex, stack, summary.components);
        outAccessories.add(summary);
    }

    @SuppressWarnings("unchecked")
    private static void appendCurioSlotAttributeModifiers(
            LivingEntity entity,
            Class<?> curiosApiClass,
            ClassLoader cl,
            String slotId,
            int slotIndex,
            ItemStack stack,
            Map<String, Object> components) {
        try {
            Class<?> slotContextClass = Class.forName(CURIOS_SLOT_CONTEXT_CLASS, true, cl);
            Constructor<?> ctor = slotContextClass.getConstructor(
                    String.class, LivingEntity.class, int.class, boolean.class, boolean.class);
            Object slotContext = ctor.newInstance(slotId, entity, slotIndex, false, true);
            Method getAttrMods = curiosApiClass.getMethod(
                    "getAttributeModifiers", slotContextClass, ResourceLocation.class, ItemStack.class);
            ResourceLocation probeId =
                    ResourceLocation.fromNamespaceAndPath("aria", "curio_" + sanitizeResourceToken(slotId) + "_" + slotIndex);
            Object mmObj = getAttrMods.invoke(null, slotContext, probeId, stack);
            if (!(mmObj instanceof Multimap<?, ?> multimap) || multimap.isEmpty()) {
                return;
            }
            List<Map<String, Object>> modList;
            Object existingObj = components.get("attribute_modifiers");
            if (existingObj instanceof List<?> existing) {
                modList = new ArrayList<>((List<Map<String, Object>>) existing);
            } else {
                modList = new ArrayList<>();
            }
            Set<String> seenKeys = new HashSet<>();
            for (Map<String, Object> row : modList) {
                seenKeys.add(row.get("attribute") + "|" + row.get("amount") + "|" + row.get("operation"));
            }
            int extraOmitted = 0;
            for (Map.Entry<?, ?> entry : multimap.entries()) {
                if (!(entry.getKey() instanceof Holder<?> attrHolder)
                        || !(entry.getValue() instanceof AttributeModifier modifier)) {
                    continue;
                }
                String attrId = attrHolder
                        .unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("unknown_attribute");
                double amount = round4(modifier.amount());
                String op = modifier.operation().getSerializedName();
                String dedup = attrId + "|" + amount + "|" + op;
                if (seenKeys.contains(dedup)) {
                    continue;
                }
                if (modList.size() >= MAX_ATTRIBUTE_MODIFIERS) {
                    extraOmitted++;
                    continue;
                }
                seenKeys.add(dedup);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("attribute", truncate(attrId, 128));
                row.put("amount", amount);
                row.put("operation", op);
                row.put("slot", "curio:" + slotId);
                modList.add(row);
            }
            if (!modList.isEmpty()) {
                components.put("attribute_modifiers", modList);
            }
            if (extraOmitted > 0) {
                int prev = components.get("components_omitted_count") instanceof Number n ? n.intValue() : 0;
                components.put("components_omitted_count", prev + extraOmitted);
            }
        } catch (Throwable ignored) {
            // Optional enrichment only; base accessory summary and curio_slot remain intact.
        }
    }

    private static boolean isCuriosModLoaded() {
        try {
            ModList modList = ModList.get();
            if (modList != null) {
                return modList.isLoaded("curios");
            }
        } catch (Throwable ignored) {
            // Outside FML lifecycle (e.g., standalone JUnit tests), fall back to class check.
        }
        try {
            Class.forName(CURIOS_API_CLASS, false, SnapshotCapture.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int extractAttributeModifiers(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        try {
            ItemAttributeModifiers modifiers = null;
            try {
                modifiers = stack.getAttributeModifiers();
            } catch (Exception ignored) {
                // Fall back to direct component read if NeoForge extension event hook is unavailable.
            }
            if (modifiers == null || modifiers.modifiers().isEmpty()) {
                modifiers = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
            }
            if (modifiers == null || modifiers.modifiers().isEmpty()) {
                return 0;
            }
            List<Map<String, Object>> list = new ArrayList<>();
            for (ItemAttributeModifiers.Entry entry : modifiers.modifiers()) {
                if (list.size() >= MAX_ATTRIBUTE_MODIFIERS) {
                    omitted++;
                    continue;
                }
                String attrId = entry.attribute()
                        .unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("unknown_attribute");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("attribute", truncate(attrId, 128));
                row.put("amount", round4(entry.modifier().amount()));
                row.put("operation", entry.modifier().operation().getSerializedName());
                row.put("slot", entry.slot().getSerializedName());
                list.add(row);
            }
            if (!list.isEmpty()) {
                out.put("attribute_modifiers", list);
            }
        } catch (Exception ignored) {
            // Defensive against third-party item overrides.
        }
        return omitted;
    }

    private static int extractPotionContents(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        try {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null) {
                return 0;
            }
            Optional<String> potionId = contents.potion()
                    .flatMap(Holder::unwrapKey)
                    .map(k -> k.location().toString());
            List<Map<String, Object>> effects = new ArrayList<>();
            for (MobEffectInstance eff : contents.getAllEffects()) {
                if (effects.size() >= MAX_POTION_EFFECTS) {
                    omitted++;
                    continue;
                }
                String effectId = eff.getEffect()
                        .unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("unknown_effect");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("effect_id", truncate(effectId, 128));
                row.put("amplifier", eff.getAmplifier());
                row.put("duration_ticks", eff.getDuration());
                effects.add(row);
            }
            if (potionId.isPresent() || !effects.isEmpty()) {
                Map<String, Object> potionMap = new LinkedHashMap<>();
                potionMap.put("potion_id", truncate(potionId.orElse("custom"), 128));
                potionMap.put("effects", effects);
                out.put("potion", potionMap);
            }
        } catch (Exception ignored) {
            // Defensive against non-standard potion components.
        }
        return omitted;
    }

    private static int extractFoodProperties(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        try {
            FoodProperties food = null;
            try {
                food = stack.getFoodProperties(null);
            } catch (Exception ignored) {
                // Fall back to direct component read if modded getFoodProperties requires non-null entity.
            }
            if (food == null) {
                food = stack.get(DataComponents.FOOD);
            }
            if (food == null) {
                return 0;
            }
            List<String> effects = new ArrayList<>();
            for (FoodProperties.PossibleEffect pe : food.effects()) {
                if (effects.size() >= MAX_FOOD_EFFECTS) {
                    omitted++;
                    continue;
                }
                MobEffectInstance inst = pe.effect();
                if (inst == null) {
                    continue;
                }
                String effId = inst.getEffect()
                        .unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("unknown_effect");
                String label = effId
                        + " lv"
                        + (inst.getAmplifier() + 1)
                        + " ("
                        + inst.getDuration()
                        + "t, p="
                        + round2(pe.probability())
                        + ")";
                effects.add(truncate(label, 120));
            }
            Map<String, Object> foodMap = new LinkedHashMap<>();
            foodMap.put("nutrition", food.nutrition());
            foodMap.put("saturation", round2(food.saturation()));
            foodMap.put("effects", effects);
            out.put("food", foodMap);
        } catch (Exception ignored) {
            // Defensive against modded food hooks.
        }
        return omitted;
    }

    private static void extractUnbreakableAndRarity(ItemStack stack, Map<String, Object> out) {
        try {
            if (stack.has(DataComponents.UNBREAKABLE)) {
                out.put("unbreakable", true);
            }
        } catch (Exception ignored) {
            // Ignore malformed unbreakable checks.
        }
        try {
            Rarity rarity = stack.getRarity();
            if (rarity == null) {
                rarity = stack.get(DataComponents.RARITY);
            }
            if (rarity != null && rarity != Rarity.COMMON) {
                String name = rarity.getSerializedName();
                if (name != null && !name.isBlank()) {
                    out.put("rarity", truncate(name.toLowerCase(Locale.ROOT), 32));
                }
            }
        } catch (Exception ignored) {
            // Ignore modded rarity errors.
        }
    }

    private static int extractLore(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        try {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null || lore.lines().isEmpty()) {
                return 0;
            }
            List<String> lines = new ArrayList<>();
            for (Component line : lore.lines()) {
                if (lines.size() >= MAX_LORE_LINES) {
                    omitted++;
                    continue;
                }
                String clean = sanitizeUntrustedInline(line.getString(), MAX_LORE_LINE_CHARS);
                if (!clean.isEmpty()) {
                    lines.add(clean);
                }
            }
            if (!lines.isEmpty()) {
                out.put("lore", lines);
            }
        } catch (Exception ignored) {
            // Defensive against broken tooltip components.
        }
        return omitted;
    }

    private static int extractCustomEffects(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        List<String> effects = new ArrayList<>();
        try {
            SuspiciousStewEffects stew = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
            if (stew != null) {
                for (SuspiciousStewEffects.Entry entry : stew.effects()) {
                    if (effects.size() >= MAX_CUSTOM_EFFECTS) {
                        omitted++;
                        continue;
                    }
                    String effId = entry.effect()
                            .unwrapKey()
                            .map(k -> k.location().toString())
                            .orElse("unknown_effect");
                    effects.add(truncate("stew:" + effId + " (" + entry.duration() + "t)", 100));
                }
            }
            Integer ominousAmp = stack.get(DataComponents.OMINOUS_BOTTLE_AMPLIFIER);
            if (ominousAmp != null) {
                if (effects.size() < MAX_CUSTOM_EFFECTS) {
                    effects.add("ominous_bottle:bad_omen lv" + (ominousAmp + 1));
                } else {
                    omitted++;
                }
            }
            PotionContents potionContents = stack.get(DataComponents.POTION_CONTENTS);
            if (potionContents != null && !potionContents.customEffects().isEmpty()) {
                for (MobEffectInstance eff : potionContents.customEffects()) {
                    if (effects.size() >= MAX_CUSTOM_EFFECTS) {
                        omitted++;
                        continue;
                    }
                    String effId = eff.getEffect()
                            .unwrapKey()
                            .map(k -> k.location().toString())
                            .orElse("unknown_effect");
                    effects.add(truncate(
                            "custom_potion:" + effId + " lv" + (eff.getAmplifier() + 1) + " (" + eff.getDuration() + "t)",
                            100));
                }
            }
        } catch (Exception ignored) {
            // Defensive against modded effect components.
        }
        if (!effects.isEmpty()) {
            out.put("custom_effects", effects);
        }
        return omitted;
    }

    private static void extractItemFireImmunity(ItemStack stack, Map<String, Object> out) {
        try {
            if (stack.has(DataComponents.FIRE_RESISTANT)) {
                out.put(
                        "item_fire_immune",
                        List.of("item_immune_to_fire_and_lava (dropped item only, not wearer Fire Resistance effect)"));
            }
        } catch (Exception ignored) {
            // Defensive against modded data component checks.
        }
    }

    private static void extractContainerSummary(ItemStack stack, Map<String, Object> out) {
        try {
            ItemContainerContents container = stack.get(DataComponents.CONTAINER);
            if (container != null) {
                int occupiedSlots = 0;
                int totalItems = 0;
                List<String> sampleItems = new ArrayList<>();
                for (ItemStack inner : container.nonEmptyItems()) {
                    if (inner == null || inner.isEmpty()) {
                        continue;
                    }
                    occupiedSlots++;
                    totalItems += Math.max(0, inner.getCount());
                    if (sampleItems.size() < MAX_CONTAINER_SAMPLE_ITEMS) {
                        ResourceLocation key = BuiltInRegistries.ITEM.getKey(inner.getItem());
                        if (key != null) {
                            sampleItems.add(truncate(key.toString(), 120));
                        }
                    }
                }
                if (occupiedSlots > 0) {
                    Map<String, Object> summary = new LinkedHashMap<>();
                    summary.put("occupied_slots", occupiedSlots);
                    summary.put("total_items", totalItems);
                    summary.put("sample_items", sampleItems);
                    out.put("container_summary", summary);
                    return;
                }
            }
            BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
            if (bundle != null && !bundle.isEmpty()) {
                int occupiedSlots = 0;
                int totalItems = 0;
                List<String> sampleItems = new ArrayList<>();
                for (ItemStack inner : bundle.items()) {
                    if (inner == null || inner.isEmpty()) {
                        continue;
                    }
                    occupiedSlots++;
                    totalItems += Math.max(0, inner.getCount());
                    if (sampleItems.size() < MAX_CONTAINER_SAMPLE_ITEMS) {
                        ResourceLocation key = BuiltInRegistries.ITEM.getKey(inner.getItem());
                        if (key != null) {
                            sampleItems.add(truncate(key.toString(), 120));
                        }
                    }
                }
                if (occupiedSlots > 0) {
                    Map<String, Object> summary = new LinkedHashMap<>();
                    summary.put("occupied_slots", occupiedSlots);
                    summary.put("total_items", totalItems);
                    summary.put("sample_items", sampleItems);
                    out.put("container_summary", summary);
                }
            }
        } catch (Exception ignored) {
            // Defensive against modded container components.
        }
    }

    private static int extractCustomComponentKeys(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        try {
            DataComponentMap map = stack.getComponents();
            if (map == null || map.isEmpty()) {
                return 0;
            }
            Set<String> sortedKeys = new TreeSet<>();
            for (TypedDataComponent<?> typed : map) {
                ResourceLocation key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(typed.type());
                if (key != null && !"minecraft".equals(key.getNamespace())) {
                    sortedKeys.add(truncate(key.toString(), 120));
                }
            }
            if (!sortedKeys.isEmpty()) {
                List<String> bounded = new ArrayList<>();
                for (String k : sortedKeys) {
                    if (bounded.size() >= MAX_CUSTOM_COMPONENT_KEYS) {
                        omitted++;
                        continue;
                    }
                    bounded.add(k);
                }
                out.put("custom_component_keys", bounded);
            }
        } catch (Exception ignored) {
            // Defensive against unregistered or dynamic component maps.
        }
        return omitted;
    }

    private static int extractCustomDataKeys(ItemStack stack, Map<String, Object> out) {
        int omitted = 0;
        try {
            CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
            if (customData == null || customData.isEmpty()) {
                return 0;
            }
            CompoundTag tag = customData.copyTag();
            Set<String> sortedKeys = new TreeSet<>();
            for (String key : tag.getAllKeys()) {
                String clean = sanitizeUntrustedInline(key, 64);
                if (!clean.isEmpty()) {
                    sortedKeys.add(clean);
                }
            }
            if (!sortedKeys.isEmpty()) {
                List<String> bounded = new ArrayList<>();
                for (String k : sortedKeys) {
                    if (bounded.size() >= MAX_CUSTOM_DATA_KEYS) {
                        omitted++;
                        continue;
                    }
                    bounded.add(k);
                }
                // Never dump arbitrary custom_data values; expose sorted key names only.
                out.put("custom_data_keys", bounded);
            }
        } catch (Exception ignored) {
            // Defensive against malformed custom_data tags.
        }
        return omitted;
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

    private static void captureEquipment(
            ServerPlayer player,
            AriaProtocolModels.EquipmentSummary eq,
            List<String> unknownFields,
            Set<String> carriedItemIds) {
        eq.mainHand = summarizeItemStack(player.getItemBySlot(EquipmentSlot.MAINHAND));
        eq.offHand = summarizeItemStack(player.getItemBySlot(EquipmentSlot.OFFHAND));
        eq.head = summarizeItemStack(player.getItemBySlot(EquipmentSlot.HEAD));
        eq.chest = summarizeItemStack(player.getItemBySlot(EquipmentSlot.CHEST));
        eq.legs = summarizeItemStack(player.getItemBySlot(EquipmentSlot.LEGS));
        eq.feet = summarizeItemStack(player.getItemBySlot(EquipmentSlot.FEET));

        captureCuriosAccessories(player, eq.accessories, unknownFields);
        for (AriaProtocolModels.ItemStackSummary acc : eq.accessories) {
            if (acc != null && acc.itemId != null && !acc.itemId.isBlank()) {
                carriedItemIds.add(acc.itemId);
            }
        }
    }

    private static final class AggregatedStackEntry {
        final ItemStack prototype;
        final AriaProtocolModels.ItemStackSummary summary;

        AggregatedStackEntry(ItemStack prototype, AriaProtocolModels.ItemStackSummary summary) {
            this.prototype = prototype;
            this.summary = summary;
        }
    }

    private static void captureCarriedInventory(
            ServerPlayer player,
            List<AriaProtocolModels.ItemStackSummary> outInventory,
            Set<String> carriedItemIds) {
        List<AggregatedStackEntry> aggregated = new ArrayList<>();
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
            boolean aggregatable = summary.damage == 0
                    && summary.maxDamage == 0
                    && summary.enchantments.isEmpty()
                    && !Boolean.TRUE.equals(summary.components.get("untrusted_book"));
            if (aggregatable) {
                AggregatedStackEntry match = null;
                for (AggregatedStackEntry candidate : aggregated) {
                    if (ItemStack.isSameItemSameComponents(candidate.prototype, stack)
                            && Objects.equals(candidate.summary.displayName, summary.displayName)
                            && Objects.equals(candidate.summary.components, summary.components)) {
                        match = candidate;
                        break;
                    }
                }
                if (match == null) {
                    aggregated.add(new AggregatedStackEntry(stack.copyWithCount(1), summary));
                } else {
                    match.summary.count = Math.min(999_999, match.summary.count + summary.count);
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

        for (AggregatedStackEntry entry : aggregated) {
            if (outInventory.size() >= MAX_INVENTORY_ENTRIES) {
                break;
            }
            outInventory.add(entry.summary);
        }
        for (AriaProtocolModels.ItemStackSummary s : uniqueStacks) {
            if (outInventory.size() >= MAX_INVENTORY_ENTRIES) {
                break;
            }
            outInventory.add(s);
        }
    }

    /**
     * Pure DTO-level stack aggregation helper: combines only non-damageable, non-enchanted, non-book
     * entries with identical itemId, displayName, and components. Identical-ID stacks with differing
     * components NEVER collapse into one entry.
     */
    public static List<AriaProtocolModels.ItemStackSummary> mergeIdenticalPlainStacks(
            List<AriaProtocolModels.ItemStackSummary> rawItems) {
        List<AriaProtocolModels.ItemStackSummary> result = new ArrayList<>();
        if (rawItems == null) {
            return result;
        }
        for (AriaProtocolModels.ItemStackSummary src : rawItems) {
            if (src == null || src.count <= 0) {
                continue;
            }
            boolean aggregatable = src.damage == 0
                    && src.maxDamage == 0
                    && (src.enchantments == null || src.enchantments.isEmpty())
                    && (src.components == null || !Boolean.TRUE.equals(src.components.get("untrusted_book")));
            if (aggregatable) {
                AriaProtocolModels.ItemStackSummary match = null;
                for (AriaProtocolModels.ItemStackSummary existing : result) {
                    if (existing.damage == 0
                            && existing.maxDamage == 0
                            && existing.enchantments.isEmpty()
                            && Objects.equals(existing.itemId, src.itemId)
                            && Objects.equals(existing.displayName, src.displayName)
                            && Objects.equals(existing.components, src.components)) {
                        match = existing;
                        break;
                    }
                }
                if (match != null) {
                    match.count = Math.min(999_999, match.count + src.count);
                    continue;
                }
            }
            if (result.size() < MAX_INVENTORY_ENTRIES) {
                AriaProtocolModels.ItemStackSummary copy = new AriaProtocolModels.ItemStackSummary();
                copy.itemId = src.itemId;
                copy.displayName = src.displayName;
                copy.count = src.count;
                copy.damage = src.damage;
                copy.maxDamage = src.maxDamage;
                if (src.enchantments != null) {
                    copy.enchantments.addAll(src.enchantments);
                }
                if (src.components != null) {
                    copy.components.putAll(src.components);
                }
                result.add(copy);
            }
        }
        return result;
    }

    private static void captureTarget(ServerPlayer player, ServerLevel level, AriaProtocolModels.WorldSnapshot snap) {
        try {
            Vec3 eyePos = player.getEyePosition();
            Vec3 lookVec = player.getViewVector(1.0F);
            Vec3 endPos = eyePos.add(lookVec.scale(TARGET_REACH_BLOCKS));

            boolean[] hitUnloaded = new boolean[] {false};
            BlockHitResult blockHit = clipLoadedBlocksOnly(level, player, eyePos, endPos, hitUnloaded);
            boolean blockedByTerrainOrBoundary = blockHit.getType() != HitResult.Type.MISS || hitUnloaded[0];
            double maxEntityDistSqr = blockedByTerrainOrBoundary
                    ? blockHit.getLocation().distanceToSqr(eyePos)
                    : TARGET_REACH_BLOCKS * TARGET_REACH_BLOCKS;

            AABB searchBox = player.getBoundingBox().expandTowards(lookVec.scale(TARGET_REACH_BLOCKS)).inflate(1.0D);
            TargetEntityExclusion.RayResolution entityResolution = TargetEntityExclusion.resolveEntityAlongRay(
                    level,
                    player,
                    eyePos,
                    endPos,
                    searchBox,
                    maxEntityDistSqr,
                    blockedByTerrainOrBoundary);

            if (entityResolution.status() == TargetEntityExclusion.RayStatus.HIT) {
                Entity entity = entityResolution.entity();
                ResourceLocation typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                snap.target.kind = "entity";
                snap.target.id = typeKey == null ? "unknown" : truncate(typeKey.toString(), 160);
                snap.target.displayName = sanitizeUntrustedInline(
                        entity.getType().getDescription().getString(), 200);
                snap.target.position = new AriaProtocolModels.Position3D(
                        round2(entity.getX()), round2(entity.getY()), round2(entity.getZ()));
            } else if (entityResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_COMPANION
                    || entityResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_PLAYER
                    || entityResolution.status() == TargetEntityExclusion.RayStatus.AMBIGUOUS) {
                snap.target.kind = "none";
                snap.target.id = "";
                snap.target.displayName = "";
                snap.target.position = null;
                addUnknownField(snap, entityResolution.reason());
            } else if (hitUnloaded[0]) {
                snap.target.kind = "none";
                snap.target.id = "";
                snap.target.displayName = "";
                snap.target.position = null;
                addUnknownField(snap, "chunk_unloaded");
            } else if (blockHit.getType() == HitResult.Type.BLOCK) {
                BlockPos pos = blockHit.getBlockPos();
                if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                    snap.target.kind = "none";
                    addUnknownField(snap, "chunk_unloaded");
                } else {
                    BlockState state = level.getBlockState(pos);
                    Block block = state.getBlock();
                    ResourceLocation blockKey = BuiltInRegistries.BLOCK.getKey(block);
                    snap.target.kind = "block";
                    snap.target.id = blockKey == null ? "unknown" : truncate(blockKey.toString(), 160);
                    snap.target.displayName = sanitizeUntrustedInline(block.getName().getString(), 200);
                    snap.target.position = new AriaProtocolModels.Position3D(pos.getX(), pos.getY(), pos.getZ());
                }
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
        List<Entity> entities = level.getEntities(
                player,
                box,
                e -> e.isAlive()
                        && !e.isSpectator()
                        && !TargetEntityExclusion.isExcludedEntity(e));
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
                    if (!level.isInWorldBounds(cursor) || !level.isLoaded(cursor)) {
                        continue;
                    }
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
                try {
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
                } catch (RuntimeException ignored) {
                    // Never allow one exotic third-party modded recipe to abort local fallback capture.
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
            if (!ingredient.isCustom()) {
                try {
                    for (Ingredient.Value val : ingredient.getValues()) {
                        if (val instanceof Ingredient.TagValue tagVal) {
                            tagName = "#" + tagVal.tag().location();
                            break;
                        }
                    }
                } catch (RuntimeException ignored) {
                    // NeoForge custom/compound ingredients may not expose vanilla Value arrays.
                }
            }
            ItemStack[] matching;
            try {
                matching = ingredient.getItems();
            } catch (RuntimeException ignored) {
                continue;
            }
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
        addUnknownField(snap.unknownFields, field);
    }

    private static void addUnknownField(List<String> unknownFields, String field) {
        if (unknownFields != null && field != null && unknownFields.size() < MAX_UNKNOWN_FIELDS
                && !unknownFields.contains(field)) {
            unknownFields.add(field);
        }
    }

    private static String sanitizeResourceToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "slot";
        }
        String cleaned = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        return cleaned.isEmpty() ? "slot" : truncate(cleaned, 48);
    }

    public static String sanitizeUntrustedInline(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String cleaned = LEGACY_FORMATTING_RE.matcher(raw).replaceAll("");
        cleaned = CONTROL_AND_BIDI_RE.matcher(cleaned).replaceAll(" ");
        for (Pattern pat : INLINE_INJECTION_PATTERNS) {
            cleaned = pat.matcher(cleaned).replaceAll("[UNTRUSTED_TEXT_REDACTED]");
        }
        cleaned = MULTI_WHITESPACE_RE.matcher(cleaned).replaceAll(" ").trim();
        return truncate(cleaned, maxLen);
    }

    static double round2(double value) {
        return Math.round(value * 100.0D) / 100.0D;
    }

    static double round4(double value) {
        return Math.round(value * 10_000.0D) / 10_000.0D;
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
