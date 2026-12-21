package com.aria.companion.game;

import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.EvidenceStatus;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.Nameable;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.capabilities.Capabilities;

/**
 * Common/server-safe generic perception capture for any vanilla or modded item, block, or entity
 * without hardcoded mod adapters or client-only calls.
 *
 * <p>Preserves loaded-chunk bounds, unopened {@link RandomizableContainer} guards, controlled public
 * component inspection (never dumping arbitrary raw NBT), and accurate observable entity
 * aggression states.
 */
public final class GenericObjectPerceptionCapture {
    public static final PerceivedObjectSnapshot EMPTY_TARGET = null;
    private static final double TARGET_REACH_BLOCKS = 20.0D;
    private static final int MAX_TAGS = 32;
    private static final int MAX_TOOLTIPS = 8;
    private static final int MAX_BLOCK_STATES = 16;
    private static final Pattern VARIANT_KEY = Pattern.compile("[a-z0-9_.-]+(?:[$][a-z0-9_.-]+)?");
    private static final Pattern UUID_IN_KEY = Pattern.compile("[a-f0-9]{8}(?:-?[a-f0-9]{4}){3}-?[a-f0-9]{12}");

    /**
     * Query key passed to an injected ownership resolution delegate.
     */
    public record NamespaceAndModule(String namespaceOrId, String moduleHint) {
        public NamespaceAndModule {
            namespaceOrId = namespaceOrId == null ? "" : namespaceOrId.trim();
            moduleHint = moduleHint == null ? "" : moduleHint.trim();
        }
    }

    /**
     * Delegate interface for resolving mod ownership without hardcoding mod lists or FML globals.
     */
    @FunctionalInterface
    public interface OwnershipLookup {
        ModOwnershipResolution resolve(String namespaceOrId, String optionalModuleHint);
    }

    private GenericObjectPerceptionCapture() {}

    public static OwnershipLookup ownershipLookupFrom(ModpackKnowledgePort knowledgePort) {
        if (knowledgePort == null) {
            return defaultOwnershipLookup();
        }
        return (nsOrId, moduleHint) -> knowledgePort.resolveObjectOwnership(nsOrId, moduleHint);
    }

    public static OwnershipLookup ownershipLookupFrom(
            Function<NamespaceAndModule, ModOwnershipResolution> ownershipFn) {
        if (ownershipFn == null) {
            return defaultOwnershipLookup();
        }
        return (nsOrId, moduleHint) -> ownershipFn.apply(new NamespaceAndModule(nsOrId, moduleHint));
    }

    public static OwnershipLookup ownershipLookupFrom(Collection<InstalledModMetadata> installedMods) {
        if (installedMods == null || installedMods.isEmpty()) {
            return defaultOwnershipLookup();
        }
        List<InstalledModMetadata> snapshot = new ArrayList<>();
        for (InstalledModMetadata mod : installedMods) {
            if (mod != null) {
                snapshot.add(mod);
            }
        }
        if (snapshot.isEmpty()) {
            return defaultOwnershipLookup();
        }
        return (nsOrId, moduleHint) -> resolveFromInstalledCatalog(snapshot, nsOrId, moduleHint);
    }

    public static OwnershipLookup defaultOwnershipLookup() {
        return (nsOrId, moduleHint) -> inferNamespaceOnly(nsOrId, "ownership_catalog_unavailable");
    }

    // -------------------------------------------------------------------------
    // A. Held / Inspected Item Perception
    // -------------------------------------------------------------------------

    public static PerceivedObjectSnapshot captureHeldOrInspectItem(ItemStack stack) {
        return captureHeldOrInspectItem(stack, Item.TooltipContext.EMPTY, defaultOwnershipLookup());
    }

    public static PerceivedObjectSnapshot captureHeldOrInspectItem(
            ItemStack stack, ModpackKnowledgePort knowledgePort) {
        return captureHeldOrInspectItem(stack, Item.TooltipContext.EMPTY, ownershipLookupFrom(knowledgePort));
    }

    public static PerceivedObjectSnapshot captureHeldOrInspectItem(
            ItemStack stack, OwnershipLookup ownershipLookup) {
        return captureHeldOrInspectItem(stack, Item.TooltipContext.EMPTY, ownershipLookup);
    }

    public static PerceivedObjectSnapshot captureHeldOrInspectItem(
            ItemStack stack,
            HolderLookup.Provider registries,
            Function<NamespaceAndModule, ModOwnershipResolution> ownershipFn) {
        Item.TooltipContext tooltipCtx = safeTooltipContext(registries);
        return captureHeldOrInspectItem(stack, tooltipCtx, ownershipLookupFrom(ownershipFn));
    }

    public static PerceivedObjectSnapshot captureHeldOrInspectItem(
            ItemStack stack, Collection<InstalledModMetadata> installedMods) {
        return captureHeldOrInspectItem(stack, Item.TooltipContext.EMPTY, ownershipLookupFrom(installedMods));
    }

    public static PerceivedObjectSnapshot captureHeldOrInspectItem(
            ItemStack stack,
            Item.TooltipContext tooltipContext,
            OwnershipLookup ownershipLookup) {
        return captureHeldOrInspectItem(stack, tooltipContext, ownershipLookup, isDedicatedServerDist());
    }

    static PerceivedObjectSnapshot captureHeldOrInspectItem(
            ItemStack stack,
            Item.TooltipContext tooltipContext,
            OwnershipLookup ownershipLookup,
            boolean dedicatedServerDist) {
        if (stack == null || stack.isEmpty()) {
            return PerceivedObjectSnapshot.unknown("empty_item_stack");
        }

        Item item = stack.getItem();
        ResourceLocation key = safeItemKey(item);
        String registryId = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
        String namespace = key == null ? "" : key.getNamespace().toLowerCase(Locale.ROOT);

        List<String> unknownFields = new ArrayList<>();
        if (registryId.isEmpty()) {
            unknownFields.add("registry_id_unknown");
        }

        String displayName = extractSafeItemDisplayName(item, stack, registryId);
        String translationKey = extractSafeItemTranslationKey(item, stack);
        ModOwnershipResolution ownership = safeResolveOwnership(
                ownershipLookup,
                registryId.isEmpty() ? namespace : registryId,
                resolveModuleHint(item));
        if (ownership.confidence() == OwnershipConfidence.UNKNOWN) {
            unknownFields.add("ownership_unknown");
        }

        List<String> tags = extractItemTags(item, key);
        int count = Math.max(0, Math.min(999, stack.getCount()));
        int damage = 0;
        int maxDamage = 0;
        try {
            if (stack.isDamageableItem() || stack.getMaxDamage() > 0) {
                damage = Math.max(0, stack.getDamageValue());
                maxDamage = Math.max(0, stack.getMaxDamage());
            }
        } catch (Throwable ignored) {
            unknownFields.add("durability_unreadable");
        }

        Item.TooltipContext effectiveCtx = tooltipContext == null ? Item.TooltipContext.EMPTY : tooltipContext;
        List<String> tooltipSummaries = extractSafeItemTooltipsAndComponents(
                item, stack, namespace, displayName, effectiveCtx, dedicatedServerDist, unknownFields);

        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM,
                registryId,
                namespace,
                displayName,
                translationKey,
                ownership,
                tags,
                count,
                damage,
                maxDamage,
                tooltipSummaries,
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.UNKNOWN,
                null,
                unknownFields);
    }

    // -------------------------------------------------------------------------
    // B. Targeted Block Perception
    // -------------------------------------------------------------------------

    public static PerceivedObjectSnapshot captureTargetedBlock(BlockState state, BlockEntity blockEntityOrNull) {
        return captureTargetedBlock(state, blockEntityOrNull, defaultOwnershipLookup());
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            BlockState state, BlockEntity blockEntityOrNull, ModpackKnowledgePort knowledgePort) {
        return captureTargetedBlock(state, blockEntityOrNull, ownershipLookupFrom(knowledgePort));
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            BlockState state,
            BlockEntity blockEntityOrNull,
            Collection<InstalledModMetadata> installedMods) {
        return captureTargetedBlock(state, blockEntityOrNull, ownershipLookupFrom(installedMods));
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            BlockState state,
            BlockEntity blockEntityOrNull,
            OwnershipLookup ownershipLookup) {
        return captureBlockStateInternal(null, null, state, blockEntityOrNull, ownershipLookup);
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            Level level, BlockPos pos, ModpackKnowledgePort knowledgePort) {
        return captureTargetedBlock(level, pos, ownershipLookupFrom(knowledgePort));
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            Level level, BlockPos pos, Function<NamespaceAndModule, ModOwnershipResolution> ownershipFn) {
        return captureTargetedBlock(level, pos, ownershipLookupFrom(ownershipFn));
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            Level level, BlockPos pos, Collection<InstalledModMetadata> installedMods) {
        return captureTargetedBlock(level, pos, ownershipLookupFrom(installedMods));
    }

    public static PerceivedObjectSnapshot captureTargetedBlock(
            Level level, BlockPos pos, OwnershipLookup ownershipLookup) {
        if (level == null || pos == null) {
            return PerceivedObjectSnapshot.unknown("block_position_null");
        }
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return PerceivedObjectSnapshot.unknown("chunk_unloaded");
        }
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) {
            return PerceivedObjectSnapshot.unknown("empty_block");
        }
        BlockEntity be = null;
        try {
            if (state.hasBlockEntity()) {
                be = level.getBlockEntity(pos);
            }
        } catch (Throwable ignored) {
            be = null;
        }
        return captureBlockStateInternal(level, pos, state, be, ownershipLookup);
    }

    private static PerceivedObjectSnapshot captureBlockStateInternal(
            Level level,
            BlockPos pos,
            BlockState state,
            BlockEntity blockEntityOrNull,
            OwnershipLookup ownershipLookup) {
        if (state == null || state.isAir()) {
            return PerceivedObjectSnapshot.unknown("empty_block");
        }

        Block block = state.getBlock();
        ResourceLocation key = safeBlockKey(block);
        String registryId = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
        String namespace = key == null ? "" : key.getNamespace().toLowerCase(Locale.ROOT);

        List<String> unknownFields = new ArrayList<>();
        if (registryId.isEmpty()) {
            unknownFields.add("registry_id_unknown");
        }

        BlockEntity activeBe = (blockEntityOrNull != null && !blockEntityOrNull.isRemoved())
                ? blockEntityOrNull
                : null;
        boolean unopenedLoot = isUnopenedLootContainerSafe(activeBe);
        if (unopenedLoot) {
            unknownFields.add("unopened_loot_container_restricted");
        }

        String displayName = extractSafeBlockDisplayName(block, registryId);
        String translationKey = extractSafeBlockTranslationKey(block);

        String moduleHint = resolveModuleHint(block);
        if (moduleHint.isEmpty() && activeBe != null) {
            moduleHint = resolveModuleHint(activeBe);
        }
        ModOwnershipResolution ownership = safeResolveOwnership(
                ownershipLookup,
                registryId.isEmpty() ? namespace : registryId,
                moduleHint);
        if (ownership.confidence() == OwnershipConfidence.UNKNOWN) {
            unknownFields.add("ownership_unknown");
        }

        List<String> tags = extractBlockTags(state, block, key);
        Map<String, String> stateProperties = extractBlockStateProperties(state);
        String blockEntityTypeId = extractBlockEntityTypeId(activeBe);
        String interactionHint = buildBlockInteractionHint(level, pos, state, block, activeBe, unopenedLoot);

        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK,
                registryId,
                namespace,
                displayName,
                translationKey,
                ownership,
                tags,
                0,
                0,
                0,
                List.of(),
                stateProperties,
                blockEntityTypeId,
                interactionHint,
                null,
                null,
                "",
                EvidenceStatus.UNKNOWN,
                null,
                unknownFields);
    }

    // -------------------------------------------------------------------------
    // C. Targeted Entity Perception
    // -------------------------------------------------------------------------

    public static PerceivedObjectSnapshot captureTargetedEntity(Entity entity) {
        return captureTargetedEntity(entity, defaultOwnershipLookup());
    }

    public static PerceivedObjectSnapshot captureTargetedEntity(
            Entity entity, ModpackKnowledgePort knowledgePort) {
        return captureTargetedEntity(entity, ownershipLookupFrom(knowledgePort));
    }

    public static PerceivedObjectSnapshot captureTargetedEntity(
            Entity entity, Function<NamespaceAndModule, ModOwnershipResolution> ownershipFn) {
        return captureTargetedEntity(entity, ownershipLookupFrom(ownershipFn));
    }

    public static PerceivedObjectSnapshot captureTargetedEntity(
            Entity entity, Collection<InstalledModMetadata> installedMods) {
        return captureTargetedEntity(entity, ownershipLookupFrom(installedMods));
    }

    public static PerceivedObjectSnapshot captureTargetedEntity(Entity entity, OwnershipLookup ownershipLookup) {
        if (entity == null) {
            return PerceivedObjectSnapshot.unknown("entity_null");
        }
        TargetEntityExclusion.ExclusionKind excluded = TargetEntityExclusion.classifyExcludedEntity(entity);
        if (excluded != TargetEntityExclusion.ExclusionKind.NONE) {
            return PerceivedObjectSnapshot.unknown(TargetEntityExclusion.exclusionReason(excluded));
        }

        ResourceLocation key = safeEntityKey(entity);
        String registryId = key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
        String namespace = key == null ? "" : key.getNamespace().toLowerCase(Locale.ROOT);

        List<String> unknownFields = new ArrayList<>();
        if (registryId.isEmpty()) {
            unknownFields.add("registry_id_unknown");
        }

        String displayName = extractSafeEntityDisplayName(entity, registryId);
        String translationKey = extractSafeEntityTranslationKey(entity);
        ModOwnershipResolution ownership = safeResolveOwnership(
                ownershipLookup,
                registryId.isEmpty() ? namespace : registryId,
                resolveModuleHint(entity));
        if (ownership.confidence() == OwnershipConfidence.UNKNOWN) {
            unknownFields.add("ownership_unknown");
        }

        List<String> tags = extractEntityTags(entity);

        Double health = null;
        Double maxHealth = null;
        if (entity instanceof LivingEntity living) {
            try {
                float rawHealth = living.getHealth();
                if (Float.isFinite(rawHealth) && rawHealth >= 0.0f) {
                    health = round2(rawHealth);
                }
            } catch (Throwable ignored) {
                unknownFields.add("health_unreadable");
            }
            try {
                float rawMax = living.getMaxHealth();
                if (Float.isFinite(rawMax) && rawMax > 0.0f) {
                    maxHealth = round2(rawMax);
                }
            } catch (Throwable ignored) {
                unknownFields.add("max_health_unreadable");
            }
        }

        String aggressionState = classifyEntityBehaviorOrAggression(entity);
        String interactionHint = buildEntityInteractionHint(entity);
        String variant = publicVariant(entity, key, translationKey);
        if (!variant.isEmpty()) {
            interactionHint += ", variant=" + variant;
        }

        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                registryId,
                namespace,
                displayName,
                translationKey,
                ownership,
                tags,
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                interactionHint,
                health,
                maxHealth,
                aggressionState,
                EvidenceStatus.UNKNOWN,
                null,
                unknownFields);
    }

    /**
     * Classifies observable entity aggression/behavior state without ever assuming a potentially
     * hostile mob type is currently attacking when it has no active target and is not aggressive.
     */
    public static String classifyEntityBehaviorOrAggression(Entity entity) {
        if (!(entity instanceof LivingEntity)) {
            return PerceivedObjectSnapshot.AGGRESSION_UNKNOWN;
        }

        boolean mobAggressive = false;
        boolean hasTarget = false;
        if (entity instanceof Mob mob) {
            try {
                mobAggressive = mob.isAggressive();
            } catch (Throwable ignored) {
                mobAggressive = false;
            }
            try {
                hasTarget = mob.getTarget() != null;
            } catch (Throwable ignored) {
                hasTarget = false;
            }
        }

        boolean neutralAngry = false;
        if (entity instanceof NeutralMob neutral) {
            try {
                neutralAngry = neutral.isAngry() || neutral.getRemainingPersistentAngerTime() > 0;
            } catch (Throwable ignored) {
                neutralAngry = false;
            }
        }

        if (mobAggressive || hasTarget) {
            return PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE;
        }
        if (neutralAngry) {
            return PerceivedObjectSnapshot.AGGRESSION_ANGRY_NEUTRAL;
        }
        try {
            if (entity instanceof TamableAnimal tamable && tamable.isTame()) {
                return PerceivedObjectSnapshot.AGGRESSION_TAMED_OR_ALLY;
            }
        } catch (Throwable ignored) {
            // Fall through safely.
        }
        if (entity instanceof NeutralMob) {
            return PerceivedObjectSnapshot.AGGRESSION_NEUTRAL_CALM;
        }
        if (entity instanceof Enemy || safeMobCategory(entity) == MobCategory.MONSTER) {
            return PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE;
        }
        if (entity instanceof Player || entity instanceof ArmorStand) {
            return PerceivedObjectSnapshot.AGGRESSION_UNKNOWN;
        }
        ResourceLocation type = safeEntityKey(entity);
        return type != null && "minecraft".equals(type.getNamespace())
                ? PerceivedObjectSnapshot.AGGRESSION_PASSIVE
                : PerceivedObjectSnapshot.AGGRESSION_UNKNOWN;
    }

    // -------------------------------------------------------------------------
    // D. Crosshair Target Capture (Loaded-Chunk Safe)
    // -------------------------------------------------------------------------

    public static PerceivedObjectSnapshot captureCrosshairTarget(ServerPlayer player) {
        return captureCrosshairTarget(player, defaultOwnershipLookup());
    }

    public static PerceivedObjectSnapshot captureCrosshairTarget(
            ServerPlayer player, ModpackKnowledgePort knowledgePort) {
        return captureCrosshairTarget(player, ownershipLookupFrom(knowledgePort));
    }

    public static PerceivedObjectSnapshot captureCrosshairTarget(
            ServerPlayer player, Function<NamespaceAndModule, ModOwnershipResolution> ownershipFn) {
        return captureCrosshairTarget(player, ownershipLookupFrom(ownershipFn));
    }

    public static PerceivedObjectSnapshot captureCrosshairTarget(
            ServerPlayer player, Collection<InstalledModMetadata> installedMods) {
        return captureCrosshairTarget(player, ownershipLookupFrom(installedMods));
    }

    public static PerceivedObjectSnapshot captureCrosshairTarget(
            ServerPlayer player, OwnershipLookup ownershipLookup) {
        if (player == null) {
            return PerceivedObjectSnapshot.unknown("player_null");
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return PerceivedObjectSnapshot.unknown("server_unavailable");
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "GenericObjectPerceptionCapture.captureCrosshairTarget must run on the server thread");
        }
        return captureCrosshairTarget(level, player, ownershipLookup);
    }

    /**
     * Common raycast entry usable with any {@link Level} + viewer {@link Entity} (including test
     * levels) while strictly enforcing loaded-chunk boundaries and returning {@code null}
     * ({@link #EMPTY_TARGET}) on an empty crosshair.
     */
    public static PerceivedObjectSnapshot captureCrosshairTarget(
            Level level, Entity viewer, OwnershipLookup ownershipLookup) {
        if (level == null) {
            return PerceivedObjectSnapshot.unknown("server_unavailable");
        }
        if (viewer == null) {
            return PerceivedObjectSnapshot.unknown("viewer_null");
        }
        try {
            Vec3 eyePos = viewer.getEyePosition();
            Vec3 lookVec = viewer.getViewVector(1.0F);
            Vec3 endPos = eyePos.add(lookVec.scale(TARGET_REACH_BLOCKS));

            boolean[] hitUnloaded = new boolean[] {false};
            BlockHitResult blockHit = clipLoadedBlocksOnly(level, viewer, eyePos, endPos, hitUnloaded);
            boolean blockedByTerrainOrBoundary = blockHit.getType() != HitResult.Type.MISS || hitUnloaded[0];
            double maxEntityDistSqr = blockedByTerrainOrBoundary
                    ? blockHit.getLocation().distanceToSqr(eyePos)
                    : TARGET_REACH_BLOCKS * TARGET_REACH_BLOCKS;

            AABB searchBox = viewer.getBoundingBox().expandTowards(lookVec.scale(TARGET_REACH_BLOCKS)).inflate(1.0D);
            TargetEntityExclusion.RayResolution entityResolution = TargetEntityExclusion.resolveEntityAlongRay(
                    level,
                    viewer,
                    eyePos,
                    endPos,
                    searchBox,
                    maxEntityDistSqr,
                    blockedByTerrainOrBoundary);

            if (entityResolution.status() == TargetEntityExclusion.RayStatus.HIT) {
                return captureTargetedEntity(entityResolution.entity(), ownershipLookup);
            }
            if (entityResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_COMPANION
                    || entityResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_PLAYER
                    || entityResolution.status() == TargetEntityExclusion.RayStatus.AMBIGUOUS) {
                return PerceivedObjectSnapshot.unknown(entityResolution.reason());
            }
            if (hitUnloaded[0]) {
                return PerceivedObjectSnapshot.unknown("chunk_unloaded");
            }
            if (blockHit.getType() == HitResult.Type.BLOCK) {
                BlockPos pos = blockHit.getBlockPos();
                if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                    return PerceivedObjectSnapshot.unknown("chunk_unloaded");
                }
                return captureTargetedBlock(level, pos, ownershipLookup);
            }
            return EMPTY_TARGET;
        } catch (Throwable ex) {
            return PerceivedObjectSnapshot.unknown("crosshair_target_error");
        }
    }

    static BlockHitResult clipLoadedBlocksOnly(
            Level level, Entity viewer, Vec3 eyePos, Vec3 endPos, boolean[] hitUnloadedOut) {
        return clipLoadedBlocksOnly(
                level, viewer, eyePos, endPos, ClipContext.Block.OUTLINE, hitUnloadedOut);
    }

    static BlockHitResult clipLoadedBlocksOnly(
            Level level,
            Entity viewer,
            Vec3 eyePos,
            Vec3 endPos,
            ClipContext.Block blockMode,
            boolean[] hitUnloadedOut) {
        ClipContext ctx = new ClipContext(
                eyePos,
                endPos,
                blockMode == null ? ClipContext.Block.OUTLINE : blockMode,
                ClipContext.Fluid.NONE,
                viewer);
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

    // -------------------------------------------------------------------------
    // Tooltip & Component Extraction (Dedicated-Server & Untrusted-Data Safe)
    // -------------------------------------------------------------------------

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

    private static List<String> extractSafeItemTooltipsAndComponents(
            Item item,
            ItemStack stack,
            String namespace,
            String displayName,
            Item.TooltipContext tooltipContext,
            boolean dedicatedServerDist,
            List<String> unknownFields) {
        Set<String> lines = new LinkedHashSet<>();

        // 1. Safe appendHoverText: strictly vanilla-only on DEDICATED_SERVER to avoid RuntimeDistCleaner.
        if (shouldInvokeAppendHoverText(namespace, dedicatedServerDist)) {
            try {
                List<Component> hoverLines = new ArrayList<>();
                item.appendHoverText(stack, tooltipContext, hoverLines, TooltipFlag.NORMAL);
                for (Component comp : hoverLines) {
                    if (lines.size() >= MAX_TOOLTIPS) {
                        break;
                    }
                    if (comp == null) {
                        continue;
                    }
                    String clean = SnapshotCapture.sanitizeUntrustedInline(comp.getString(), 160);
                    if (!clean.isEmpty() && !clean.equals(displayName)) {
                        lines.add(clean);
                    }
                }
            } catch (Throwable ignored) {
                unknownFields.add("hover_text_unavailable");
            }
        }

        // 2. Controlled public DataComponents (never raw CUSTOM_DATA / arbitrary NBT / book text / loot).
        extractRaritySummary(stack, lines);
        extractEnchantmentSummary(stack, DataComponents.ENCHANTMENTS, "enchantments", lines);
        extractEnchantmentSummary(stack, DataComponents.STORED_ENCHANTMENTS, "stored_enchantments", lines);
        extractPotionSummary(stack, lines);
        extractArmorTrimSummary(stack, lines);
        extractLoreSummary(stack, displayName, lines);
        extractSecondarySafeComponents(stack, lines);

        return lines.isEmpty() ? List.of() : List.copyOf(lines);
    }

    private static void extractRaritySummary(ItemStack stack, Set<String> out) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        try {
            Rarity rarity = stack.getRarity();
            if (rarity == null) {
                rarity = stack.get(DataComponents.RARITY);
            }
            if (rarity != null && rarity != Rarity.COMMON) {
                String name = rarity.getSerializedName();
                if (name != null && !name.isBlank()) {
                    addBoundedLine(out, "rarity: " + name.toLowerCase(Locale.ROOT));
                }
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
    }

    private static void extractEnchantmentSummary(
            ItemStack stack,
            net.minecraft.core.component.DataComponentType<ItemEnchantments> componentType,
            String label,
            Set<String> out) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        try {
            ItemEnchantments enchantments = stack.get(componentType);
            if (enchantments == null || enchantments.isEmpty()) {
                return;
            }
            List<String> entries = new ArrayList<>();
            for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchantments.entrySet()) {
                if (entries.size() >= 6) {
                    break;
                }
                String id = entry.getKey()
                        .unwrapKey()
                        .map(k -> k.location().toString())
                        .orElseGet(() -> {
                            try {
                                String desc = SnapshotCapture.sanitizeUntrustedInline(
                                        entry.getKey().value().description().getString(), 64);
                                return desc.isEmpty() ? "unknown_enchantment" : desc;
                            } catch (Throwable ignored) {
                                return "unknown_enchantment";
                            }
                        });
                entries.add(id + " " + entry.getIntValue());
            }
            if (!entries.isEmpty()) {
                addBoundedLine(out, label + ": " + String.join(", ", entries));
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
    }

    private static void extractPotionSummary(ItemStack stack, Set<String> out) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        try {
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null) {
                return;
            }
            Optional<String> potionId = contents.potion()
                    .flatMap(Holder::unwrapKey)
                    .map(k -> k.location().toString());
            List<String> effects = new ArrayList<>();
            for (MobEffectInstance eff : contents.getAllEffects()) {
                if (effects.size() >= 4) {
                    break;
                }
                if (eff == null) {
                    continue;
                }
                String effId = eff.getEffect()
                        .unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("unknown_effect");
                effects.add(effId + " lv" + (eff.getAmplifier() + 1) + " (" + eff.getDuration() + "t)");
            }
            if (potionId.isPresent() || !effects.isEmpty()) {
                String base = potionId.orElse("custom");
                String summary = effects.isEmpty()
                        ? "potion: " + base
                        : "potion: " + base + " [" + String.join(", ", effects) + "]";
                addBoundedLine(out, summary);
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
    }

    private static void extractArmorTrimSummary(ItemStack stack, Set<String> out) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        try {
            ArmorTrim trim = stack.get(DataComponents.TRIM);
            if (trim == null) {
                return;
            }
            String patternStr = trim.pattern()
                    .unwrapKey()
                    .map(k -> k.location().toString())
                    .orElseGet(() -> {
                        try {
                            ResourceLocation asset = trim.pattern().value().assetId();
                            return asset != null ? asset.toString() : "present";
                        } catch (Throwable ignored) {
                            return "present";
                        }
                    });
            String materialStr = trim.material()
                    .unwrapKey()
                    .map(k -> k.location().toString())
                    .orElseGet(() -> {
                        try {
                            String assetName = trim.material().value().assetName();
                            return (assetName != null && !assetName.isBlank()) ? assetName : "present";
                        } catch (Throwable ignored) {
                            return "present";
                        }
                    });
            addBoundedLine(out, "armor_trim: pattern=" + patternStr + ", material=" + materialStr);
        } catch (Throwable ignored) {
            // Safe fallback.
        }
    }

    private static void extractLoreSummary(ItemStack stack, String displayName, Set<String> out) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        try {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null || lore.lines().isEmpty()) {
                return;
            }
            int added = 0;
            for (Component line : lore.lines()) {
                if (out.size() >= MAX_TOOLTIPS || added >= 4) {
                    break;
                }
                if (line == null) {
                    continue;
                }
                String clean = SnapshotCapture.sanitizeUntrustedInline(line.getString(), 140);
                if (!clean.isEmpty() && !clean.equals(displayName) && !out.contains(clean)) {
                    addBoundedLine(out, "lore: " + clean);
                    added++;
                }
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
    }

    private static void extractSecondarySafeComponents(ItemStack stack, Set<String> out) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        try {
            if (stack.has(DataComponents.UNBREAKABLE)) {
                addBoundedLine(out, "unbreakable");
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            FoodProperties food = stack.getFoodProperties(null);
            if (food == null) {
                food = stack.get(DataComponents.FOOD);
            }
            if (food != null) {
                addBoundedLine(out, String.format(
                        Locale.ROOT, "food: nutrition=%d, saturation=%.1f", food.nutrition(), food.saturation()));
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            DyedItemColor dyed = stack.get(DataComponents.DYED_COLOR);
            if (dyed != null) {
                addBoundedLine(out, String.format(Locale.ROOT, "dyed_color: #%06X", dyed.rgb() & 0xFFFFFF));
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            if (stack.has(DataComponents.FIRE_RESISTANT)) {
                addBoundedLine(out, "item_immune_to_fire_and_lava (dropped item only, not wearer effect)");
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            if (stack.has(DataComponents.WRITTEN_BOOK_CONTENT) || stack.has(DataComponents.WRITABLE_BOOK_CONTENT)) {
                addBoundedLine(out, "book_content: untrusted_redacted");
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            if (!stack.has(DataComponents.CONTAINER_LOOT)) {
                ItemContainerContents container = stack.get(DataComponents.CONTAINER);
                if (container != null) {
                    int occupied = 0;
                    for (ItemStack inner : container.nonEmptyItems()) {
                        if (inner != null && !inner.isEmpty()) {
                            occupied++;
                        }
                    }
                    if (occupied > 0) {
                        addBoundedLine(out, "container_slots_occupied=" + occupied);
                    }
                } else {
                    BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
                    if (bundle != null && !bundle.isEmpty()) {
                        addBoundedLine(out, "bundle_entries=" + bundle.size());
                    }
                }
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
    }

    private static void addBoundedLine(Set<String> out, String rawLine) {
        if (out.size() >= MAX_TOOLTIPS) {
            return;
        }
        String clean = SnapshotCapture.sanitizeUntrustedInline(rawLine, 160);
        if (!clean.isEmpty()) {
            out.add(clean);
        }
    }

    // -------------------------------------------------------------------------
    // Registry, Tag, BlockState & Interaction Metadata Helpers
    // -------------------------------------------------------------------------

    private static Item.TooltipContext safeTooltipContext(HolderLookup.Provider registries) {
        if (registries == null) {
            return Item.TooltipContext.EMPTY;
        }
        try {
            return Item.TooltipContext.of(registries);
        } catch (Throwable ignored) {
            return Item.TooltipContext.EMPTY;
        }
    }

    private static ResourceLocation safeItemKey(Item item) {
        if (item == null) {
            return null;
        }
        try {
            return BuiltInRegistries.ITEM.getKey(item);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ResourceLocation safeBlockKey(Block block) {
        if (block == null) {
            return null;
        }
        try {
            return BuiltInRegistries.BLOCK.getKey(block);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ResourceLocation safeEntityKey(Entity entity) {
        if (entity == null) {
            return null;
        }
        try {
            return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String extractSafeItemDisplayName(Item item, ItemStack stack, String fallback) {
        // Prefer canonical registry item name over stack.getHoverName() so anvil/player custom
        // names never propagate into external Team F lookup descriptors or public perception records.
        try {
            String desc = item.getDescription().getString();
            String clean = SnapshotCapture.sanitizeUntrustedInline(desc, 160);
            if (!clean.isEmpty()) {
                return clean;
            }
        } catch (Throwable ignored) {
            // Fall through to registry id.
        }
        return fallback;
    }

    private static String extractSafeItemTranslationKey(Item item, ItemStack stack) {
        try {
            String key = item.getDescriptionId(stack);
            if (key != null && !key.isBlank()) {
                return InstalledModMetadata.sanitizeToken(key, 160);
            }
        } catch (Throwable ignored) {
            // Fall back to item-level key.
        }
        try {
            String key = item.getDescriptionId();
            return key == null ? "" : InstalledModMetadata.sanitizeToken(key, 160);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String extractSafeBlockDisplayName(Block block, String fallback) {
        try {
            String clean = SnapshotCapture.sanitizeUntrustedInline(block.getName().getString(), 160);
            if (!clean.isEmpty()) {
                return clean;
            }
        } catch (Throwable ignored) {
            // Fall through.
        }
        return fallback;
    }

    private static String extractSafeBlockTranslationKey(Block block) {
        try {
            String key = block.getDescriptionId();
            return key == null ? "" : InstalledModMetadata.sanitizeToken(key, 160);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String extractSafeEntityDisplayName(Entity entity, String fallback) {
        // Prefer canonical EntityType registry name over entity.getDisplayName() so name tags or
        // usernames never propagate into external Team F lookup descriptors or public records.
        try {
            String clean = SnapshotCapture.sanitizeUntrustedInline(entity.getType().getDescription().getString(), 160);
            if (!clean.isEmpty()) {
                return clean;
            }
        } catch (Throwable ignored) {
            // Fall through to registry id.
        }
        return fallback;
    }

    // An unnamed entity's getName() delegates to the mod's protected getTypeName(). Only
    // keep a bare, type-scoped localization key; never flatten arbitrary component text.
    private static String publicVariant(Entity entity, ResourceLocation type, String baseKey) {
        if (type == null || "minecraft".equals(type.getNamespace())) {
            return "";
        }
        try {
            if (entity.hasCustomName() || entity.getCustomName() != null) {
                return "";
            }
            Component name = entity.getName();
            if (!(name.getContents() instanceof TranslatableContents translation)
                    || translation.getArgs().length != 0 || translation.getFallback() != null
                    || !name.getSiblings().isEmpty()) {
                return "";
            }
            String key = translation.getKey();
            String prefix = type.getNamespace() + "." + type.getPath().replace('/', '.');
            if (key.equals(baseKey) || key.length() > 64 || !VARIANT_KEY.matcher(key).matches()
                    || UUID_IN_KEY.matcher(key).find() || key.endsWith(".")
                    || !(key.startsWith(prefix + ".") || key.startsWith("entity." + prefix + ".")
                            || key.startsWith(prefix + "_") && key.indexOf('.', prefix.length()) > 0)) {
                return "";
            }
            return key;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String extractSafeEntityTranslationKey(Entity entity) {
        try {
            String key = entity.getType().getDescriptionId();
            return key == null ? "" : InstalledModMetadata.sanitizeToken(key, 160);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static List<String> extractItemTags(Item item, ResourceLocation key) {
        TreeSet<String> tags = new TreeSet<>();
        try {
            item.builtInRegistryHolder().tags().forEach(tagKey -> {
                String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                if (!norm.isEmpty()) {
                    tags.add(norm);
                }
            });
        } catch (Throwable ignored) {
            // Fall back to registry holder lookup if needed.
        }
        if (tags.isEmpty() && key != null) {
            try {
                BuiltInRegistries.ITEM.getHolder(key).ifPresent(holder ->
                        holder.tags().forEach(tagKey -> {
                            String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                            if (!norm.isEmpty()) {
                                tags.add(norm);
                            }
                        }));
            } catch (Throwable ignored) {
                // Safe fallback.
            }
        }
        return boundTagSet(tags);
    }

    private static List<String> extractBlockTags(BlockState state, Block block, ResourceLocation key) {
        TreeSet<String> tags = new TreeSet<>();
        try {
            state.getTags().forEach(tagKey -> {
                String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                if (!norm.isEmpty()) {
                    tags.add(norm);
                }
            });
        } catch (Throwable ignored) {
            // Fall back to block holder tags.
        }
        if (tags.isEmpty() && key != null) {
            try {
                BuiltInRegistries.BLOCK.getHolder(key).ifPresent(holder ->
                        holder.tags().forEach(tagKey -> {
                            String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                            if (!norm.isEmpty()) {
                                tags.add(norm);
                            }
                        }));
            } catch (Throwable ignored) {
                // Safe fallback.
            }
        }
        return boundTagSet(tags);
    }

    private static List<String> extractEntityTags(Entity entity) {
        TreeSet<String> tags = new TreeSet<>();
        try {
            entity.getType().builtInRegistryHolder().tags().forEach(tagKey -> {
                String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                if (!norm.isEmpty()) {
                    tags.add(norm);
                }
            });
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        return boundTagSet(tags);
    }

    private static List<String> boundTagSet(TreeSet<String> tags) {
        if (tags.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(Math.min(MAX_TAGS, tags.size()));
        for (String tag : tags) {
            if (out.size() >= MAX_TAGS) {
                break;
            }
            out.add(tag);
        }
        return List.copyOf(out);
    }

    private static Map<String, String> extractBlockStateProperties(BlockState state) {
        try {
            Map<Property<?>, Comparable<?>> values = state.getValues();
            if (values == null || values.isEmpty()) {
                return Map.of();
            }
            TreeMap<String, String> sorted = new TreeMap<>();
            for (Map.Entry<Property<?>, Comparable<?>> entry : values.entrySet()) {
                Property<?> prop = entry.getKey();
                Comparable<?> val = entry.getValue();
                if (prop == null || val == null) {
                    continue;
                }
                String propName = InstalledModMetadata.sanitizeToken(prop.getName(), 64);
                String propVal = InstalledModMetadata.sanitizeInline(propertyValueName(prop, val), 64);
                if (!propName.isEmpty() && !propVal.isEmpty()) {
                    sorted.put(propName, propVal);
                }
            }
            if (sorted.isEmpty()) {
                return Map.of();
            }
            Map<String, String> bounded = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : sorted.entrySet()) {
                if (bounded.size() >= MAX_BLOCK_STATES) {
                    break;
                }
                bounded.put(entry.getKey(), entry.getValue());
            }
            return Map.copyOf(bounded);
        } catch (Throwable ignored) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propertyValueName(Property<T> prop, Comparable<?> val) {
        return prop.getName((T) val);
    }

    private static String extractBlockEntityTypeId(BlockEntity be) {
        if (be == null) {
            return "";
        }
        try {
            ResourceLocation key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
            return key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String buildBlockInteractionHint(
            Level level,
            BlockPos pos,
            BlockState state,
            Block block,
            BlockEntity be,
            boolean unopenedLoot) {
        List<String> hints = new ArrayList<>();
        if (unopenedLoot) {
            hints.add("unopened_loot_container(contents_restricted)");
        } else {
            boolean hasMenu = be instanceof MenuProvider || block instanceof MenuProvider;
            if (!hasMenu && level != null && pos != null) {
                try {
                    hasMenu = state.getMenuProvider(level, pos) != null;
                } catch (Throwable ignored) {
                    hasMenu = false;
                }
            }
            if (hasMenu) {
                hints.add("menu_provider");
            }
            if (be instanceof Container || be instanceof RandomizableContainer) {
                hints.add("container");
            }
            if (level != null && pos != null && be != null) {
                try {
                    if (level.getCapability(Capabilities.ItemHandler.BLOCK, pos, state, be, null) != null) {
                        hints.add("item_handler");
                    }
                } catch (Throwable ignored) {
                    // Safe in minimal test levels without capability setup.
                }
            }
            if (be instanceof Nameable nameable) {
                hints.add("nameable");
                try {
                    if (nameable.hasCustomName()) {
                        hints.add("has_custom_name");
                    }
                } catch (Throwable ignored) {
                    // Safe fallback.
                }
            }
            if (be != null && hints.isEmpty()) {
                hints.add("block_entity");
            }
        }

        try {
            if (state.hasAnalogOutputSignal()) {
                hints.add("comparator_signal");
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            if (!state.getFluidState().isEmpty()) {
                hints.add("fluid_block");
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        try {
            Item itemForm = block.asItem();
            if (itemForm != null && itemForm != Items.AIR) {
                ResourceLocation itemKey = safeItemKey(itemForm);
                if (itemKey != null) {
                    hints.add("as_item=" + itemKey.toString().toLowerCase(Locale.ROOT));
                }
            } else {
                hints.add("no_item_form");
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }

        return hints.isEmpty() ? "" : SnapshotCapture.sanitizeUntrustedInline(String.join(", ", hints), 160);
    }

    private static String buildEntityInteractionHint(Entity entity) {
        List<String> hints = new ArrayList<>();
        if (entity instanceof TamableAnimal tamable) {
            try {
                hints.add(tamable.isTame() ? "tamable(tamed)" : "tamable(untamed)");
            } catch (Throwable ignored) {
                hints.add("tamable");
            }
        } else if (entity instanceof NeutralMob) {
            hints.add("neutral_mob");
        } else if (entity instanceof Enemy || safeMobCategory(entity) == MobCategory.MONSTER) {
            hints.add("hostile_category");
        } else if (entity instanceof LivingEntity) {
            hints.add("living_entity");
        } else {
            hints.add("non_living_entity");
        }
        if (entity instanceof Container) {
            hints.add("container_entity");
        }
        return String.join(", ", hints);
    }

    private static boolean isUnopenedLootContainerSafe(BlockEntity be) {
        if (be == null) {
            return false;
        }
        try {
            return SnapshotCapture.isUnopenedLootContainer(be);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static MobCategory safeMobCategory(Entity entity) {
        try {
            return entity.getType().getCategory();
        } catch (Throwable ignored) {
            return MobCategory.MISC;
        }
    }

    static String resolveModuleHint(Object instance) {
        if (instance == null) {
            return "";
        }
        try {
            Module mod = instance.getClass().getModule();
            if (mod != null && mod.isNamed()) {
                String name = mod.getName();
                if (name != null && !name.isBlank()) {
                    return InstalledModMetadata.sanitizeToken(name, 128);
                }
            }
        } catch (Throwable ignored) {
            // Safe fallback.
        }
        return "";
    }

    // -------------------------------------------------------------------------
    // Ownership Delegate Helpers (No Hardcoded Mod Lists)
    // -------------------------------------------------------------------------

    static ModOwnershipResolution resolveOwnershipSafe(
            OwnershipLookup lookup, String namespaceOrId, String moduleHint) {
        return safeResolveOwnership(lookup, namespaceOrId, moduleHint);
    }

    private static ModOwnershipResolution safeResolveOwnership(
            OwnershipLookup lookup, String namespaceOrId, String moduleHint) {
        if (lookup == null) {
            return inferNamespaceOnly(namespaceOrId, "ownership_lookup_null");
        }
        try {
            ModOwnershipResolution res = lookup.resolve(namespaceOrId, moduleHint);
            return res == null ? ModOwnershipResolution.unknown("ownership_resolution_null") : res;
        } catch (Throwable ex) {
            return ModOwnershipResolution.unknown("ownership_lookup_error");
        }
    }

    private static ModOwnershipResolution resolveFromInstalledCatalog(
            List<InstalledModMetadata> mods, String namespaceOrId, String moduleHint) {
        String cleanHint = InstalledModMetadata.sanitizeToken(moduleHint, 128);
        if (!cleanHint.isEmpty()) {
            List<InstalledModMetadata> moduleMatches = new ArrayList<>();
            for (InstalledModMetadata mod : mods) {
                if (!mod.moduleName().isEmpty() && mod.moduleName().equalsIgnoreCase(cleanHint)) {
                    moduleMatches.add(mod);
                }
            }
            if (moduleMatches.size() == 1) {
                InstalledModMetadata hit = moduleMatches.get(0);
                return hit.metadataPresent()
                        ? ModOwnershipResolution.confirmed(hit, "matched_module_name")
                        : ModOwnershipResolution.inferred(
                                hit.modId(),
                                hit.displayName(),
                                hit.minecraftVersion(),
                                hit.loader(),
                                "matched_module_without_metadata");
            }
        }

        String ns = extractNamespace(namespaceOrId);
        if (ns.isEmpty() || "unknown".equals(ns)) {
            return ModOwnershipResolution.unknown("namespace_missing");
        }

        List<InstalledModMetadata> nsMatches = new ArrayList<>();
        for (InstalledModMetadata mod : mods) {
            if (mod.declaredNamespaces().contains(ns) || mod.modId().equals(ns)) {
                nsMatches.add(mod);
            }
        }
        if (nsMatches.size() == 1) {
            InstalledModMetadata hit = nsMatches.get(0);
            return hit.metadataPresent()
                    ? ModOwnershipResolution.confirmed(hit, "matched_declared_namespace")
                    : ModOwnershipResolution.inferred(
                            hit.modId(),
                            hit.displayName(),
                            hit.minecraftVersion(),
                            hit.loader(),
                            "namespace_matched_without_metadata");
        }
        if (nsMatches.size() > 1) {
            List<String> candidates = new ArrayList<>(nsMatches.size());
            for (InstalledModMetadata mod : nsMatches) {
                if (!mod.modId().isEmpty()) {
                    candidates.add(mod.modId());
                }
            }
            return ModOwnershipResolution.ambiguous(candidates, "shared_namespace:" + ns);
        }
        return ModOwnershipResolution.inferred(ns, "", "", "", "namespace_not_in_installed_catalog");
    }

    private static ModOwnershipResolution inferNamespaceOnly(String namespaceOrId, String reason) {
        String ns = extractNamespace(namespaceOrId);
        if (ns.isEmpty() || "unknown".equals(ns)) {
            return ModOwnershipResolution.unknown(reason);
        }
        return ModOwnershipResolution.inferred(ns, "", "", "", reason);
    }

    private static String extractNamespace(String namespaceOrId) {
        if (namespaceOrId == null || namespaceOrId.isBlank()) {
            return "";
        }
        String norm = InstalledModMetadata.sanitizeToken(namespaceOrId, 160).toLowerCase(Locale.ROOT);
        while (norm.startsWith("#")) {
            norm = norm.substring(1);
        }
        int colon = norm.indexOf(':');
        return colon > 0 ? norm.substring(0, colon) : norm;
    }

    private static double round2(float value) {
        return Math.round((double) value * 100.0D) / 100.0D;
    }
}
