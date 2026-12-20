package com.aria.companion.client.dialogue;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.entity.PartEntity;

/**
 * Client-only capture of the current crosshair target into an immutable
 * {@link PinnedCrosshairTarget}.
 *
 * <p>Captures once on quick-ask via a {@value #MAX_PIN_RAYCAST_BLOCKS}-block visual raycast
 * restricted to loaded, in-bounds chunks, and never re-raycasts on Send. Reads only registered
 * block/entity type metadata and localized type names; never inspects block entities, NBT, or
 * custom entity names.
 */
@OnlyIn(Dist.CLIENT)
final class CrosshairPinCapture {
    static final double MAX_PIN_RAYCAST_BLOCKS = 20.0D;
    private static final double MIN_LOOK_LENGTH_SQR = 1.0E-12D;
    private static final double UNLOADED_STEP_BACK = 1.0E-4D;
    private static final int MAX_UNLOADED_STEP_BACK_ATTEMPTS = 6;
    private static final double BLOCK_HIT_DIST_SQR_EPSILON = 1.0E-9D;
    private static final int MAX_PART_UNWRAP_HOPS = 4;
    private static final int MAX_REGISTRY_ID_LEN = 160;

    private static final String CANONICAL_COMPANION_ID = "aria:companion";
    private static final String OBSOLETE_COMPANION_ID = "aria:aria_companion";
    private static final String PLAYER_ID = "minecraft:player";

    private static final String AIR_ID = "minecraft:air";
    private static final String CAVE_AIR_ID = "minecraft:cave_air";
    private static final String VOID_AIR_ID = "minecraft:void_air";

    @OnlyIn(Dist.CLIENT)
    record EntityCandidate(
            boolean sameAsPlayer,
            boolean sameLevel,
            boolean alive,
            boolean removed,
            boolean spectator,
            boolean pickable,
            boolean invisible,
            boolean invisibleToPlayer,
            boolean isCompanionInstance,
            boolean isPlayerInstance,
            boolean sameRootVehicle,
            boolean canRiderInteract,
            String registryId,
            String modId,
            String rawDisplayName,
            double posX,
            double posY,
            double posZ,
            double distanceBlocks,
            long nowMs) {}

    private CrosshairPinCapture() {}

    static PinnedCrosshairTarget capture(Minecraft mc) {
        return capture(mc, System.currentTimeMillis());
    }

    static PinnedCrosshairTarget capture(Minecraft mc, long nowMs) {
        try {
            if (mc == null || !mc.isSameThread() || mc.player == null || mc.level == null) {
                return null;
            }
            Level level = mc.level;
            Player player = mc.player;
            Entity cameraEntity = mc.getCameraEntity();
            if (cameraEntity != null && cameraEntity != player) {
                return null;
            }
            HitResult hit = raycastVisualTarget(level, player, MAX_PIN_RAYCAST_BLOCKS);
            if (hit == null) {
                return null;
            }
            return capture(level, player, hit, nowMs);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static HitResult raycastVisualTarget(Level level, Player player, double maxDistance) {
        try {
            if (level == null
                    || player == null
                    || player.level() != level
                    || !player.isAlive()
                    || player.isRemoved()
                    || !Double.isFinite(maxDistance)
                    || maxDistance <= 0.0D) {
                return null;
            }
            double reach = Math.min(maxDistance, MAX_PIN_RAYCAST_BLOCKS);
            Vec3 eye = player.getEyePosition(1.0F);
            Vec3 rawLook = player.getViewVector(1.0F);
            if (!isFinite(eye) || !isFinite(rawLook)) {
                return null;
            }
            double lookLenSqr = rawLook.lengthSqr();
            if (!Double.isFinite(lookLenSqr) || lookLenSqr <= MIN_LOOK_LENGTH_SQR) {
                return null;
            }
            Vec3 look = rawLook.normalize();
            if (!isFinite(look)) {
                return null;
            }
            Vec3 rawEnd = eye.add(look.scale(reach));
            if (!isFinite(rawEnd) || rawEnd.equals(eye)) {
                return null;
            }
            Vec3 loadedEnd = clampToLoadedSegment(level, eye, rawEnd, look, reach);
            if (loadedEnd == null) {
                return null;
            }

            double loadedDistSqr = Math.min(reach * reach, eye.distanceToSqr(loadedEnd));
            if (!Double.isFinite(loadedDistSqr) || loadedDistSqr <= 0.0D) {
                return null;
            }

            BlockHitResult blockHit = level.clip(
                    new ClipContext(eye, loadedEnd, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            boolean hasBlockHit = false;
            double blockDistSqr = loadedDistSqr;
            if (blockHit != null
                    && blockHit.getType() == HitResult.Type.BLOCK
                    && isFinite(blockHit.getLocation())
                    && blockHit.getBlockPos() != null
                    && isLoadedInBounds(level, blockHit.getBlockPos())) {
                double candidateDistSqr = eye.distanceToSqr(blockHit.getLocation());
                if (Double.isFinite(candidateDistSqr)
                        && candidateDistSqr <= loadedDistSqr + BLOCK_HIT_DIST_SQR_EPSILON) {
                    hasBlockHit = true;
                    blockDistSqr = candidateDistSqr;
                }
            }

            double maxDistSqr = hasBlockHit ? Math.min(loadedDistSqr, blockDistSqr) : loadedDistSqr;
            Vec3 entityEnd = hasBlockHit ? blockHit.getLocation() : loadedEnd;

            EntityHitResult entityHit = null;
            AABB playerBox = player.getBoundingBox();
            // ProjectileUtil.getEntityHitResult treats maxDistSqr == 0.0D as unbounded along the segment.
            if (maxDistSqr > 0.0D && playerBox != null) {
                AABB searchBox = playerBox.expandTowards(entityEnd.subtract(eye)).inflate(1.0D);
                // Keep companions, other players, and invisible entities in the predicate so they act as
                // foreground occluders; capture(...) rejects them instead of pinning through them.
                entityHit = ProjectileUtil.getEntityHitResult(
                        player,
                        eye,
                        entityEnd,
                        searchBox,
                        e -> e != null && e.isAlive() && !e.isRemoved() && !e.isSpectator() && e.isPickable(),
                        maxDistSqr);
            }

            if (entityHit != null && isFinite(entityHit.getLocation())) {
                double entityDistSqr = eye.distanceToSqr(entityHit.getLocation());
                if (Double.isFinite(entityDistSqr)
                        && (hasBlockHit ? entityDistSqr < blockDistSqr : entityDistSqr <= loadedDistSqr)) {
                    return entityHit;
                }
            }
            return hasBlockHit ? blockHit : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static PinnedCrosshairTarget capture(Level level, Player player, HitResult hitResult, long nowMs) {
        try {
            if (level == null || player == null || hitResult == null) {
                return null;
            }
            if (!player.isAlive() || player.isRemoved()) {
                return null;
            }
            HitResult.Type type = hitResult.getType();
            if (type == null || type == HitResult.Type.MISS) {
                return null;
            }
            if (type == HitResult.Type.BLOCK && hitResult instanceof BlockHitResult blockHit) {
                return captureBlock(level, player, blockHit, nowMs);
            }
            if (type == HitResult.Type.ENTITY && hitResult instanceof EntityHitResult entityHit) {
                return captureEntity(level, player, entityHit, nowMs);
            }
            return null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static boolean isExcludedEntityId(String registryId) {
        String normalized = normalizeRegistryId(registryId);
        return normalized.isEmpty()
                || CANONICAL_COMPANION_ID.equals(normalized)
                || OBSOLETE_COMPANION_ID.equals(normalized)
                || PLAYER_ID.equals(normalized);
    }

    static boolean isExcludedBlockId(String registryId) {
        String normalized = normalizeRegistryId(registryId);
        return normalized.isEmpty()
                || AIR_ID.equals(normalized)
                || CAVE_AIR_ID.equals(normalized)
                || VOID_AIR_ID.equals(normalized);
    }

    static PinnedCrosshairTarget buildBlockTarget(
            String registryId,
            String modId,
            String rawDisplayName,
            boolean inBounds,
            boolean loaded,
            boolean isAir,
            double posX,
            double posY,
            double posZ,
            double distanceBlocks,
            long nowMs) {
        if (!inBounds || !loaded || isAir) {
            return null;
        }
        String normalizedId = normalizeRegistryId(registryId);
        if (isExcludedBlockId(normalizedId)) {
            return null;
        }
        String safeModId = normalizeModId(modId);
        String safeDisplayName = sanitizeDisplayName(rawDisplayName);
        boolean hasPos = Double.isFinite(posX) && Double.isFinite(posY) && Double.isFinite(posZ);
        PinnedCrosshairTarget target = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                normalizedId,
                safeDisplayName,
                safeModId,
                posX,
                posY,
                posZ,
                hasPos,
                distanceBlocks,
                nowMs,
                "");
        if (!target.isValid() || isExcludedBlockId(target.registryId())) {
            return null;
        }
        return target;
    }

    static PinnedCrosshairTarget buildEntityTarget(EntityCandidate candidate) {
        if (candidate == null
                || candidate.sameAsPlayer()
                || !candidate.sameLevel()
                || !candidate.alive()
                || candidate.removed()
                || candidate.spectator()
                || !candidate.pickable()
                || candidate.invisible()
                || candidate.invisibleToPlayer()
                || candidate.isCompanionInstance()
                || candidate.isPlayerInstance()
                || (candidate.sameRootVehicle() && !candidate.canRiderInteract())) {
            return null;
        }
        String normalizedId = normalizeRegistryId(candidate.registryId());
        if (isExcludedEntityId(normalizedId)) {
            return null;
        }
        String safeModId = normalizeModId(candidate.modId());
        String safeDisplayName = sanitizeDisplayName(candidate.rawDisplayName());
        boolean hasPos = Double.isFinite(candidate.posX())
                && Double.isFinite(candidate.posY())
                && Double.isFinite(candidate.posZ());
        PinnedCrosshairTarget target = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                normalizedId,
                safeDisplayName,
                safeModId,
                candidate.posX(),
                candidate.posY(),
                candidate.posZ(),
                hasPos,
                candidate.distanceBlocks(),
                candidate.nowMs(),
                "");
        if (!target.isValid() || isExcludedEntityId(target.registryId())) {
            return null;
        }
        return target;
    }

    private static PinnedCrosshairTarget captureBlock(
            Level level, Player player, BlockHitResult blockHit, long nowMs) {
        BlockPos pos = blockHit.getBlockPos();
        if (pos == null) {
            return null;
        }
        boolean inBounds = level.isInWorldBounds(pos);
        if (!inBounds) {
            return null;
        }
        boolean loaded = level.isLoaded(pos);
        if (!loaded) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        if (state == null || state.isAir()) {
            return null;
        }
        Block block = state.getBlock();
        if (block == null) {
            return null;
        }
        ResourceLocation key = BuiltInRegistries.BLOCK.getResourceKey(block)
                .map(ResourceKey::location)
                .orElse(null);
        if (key == null) {
            return null;
        }
        String registryId = key.toString();
        if (isExcludedBlockId(registryId)) {
            return null;
        }
        Component nameComponent = block.getName();
        String rawDisplayName = nameComponent != null ? nameComponent.getString() : "";
        double posX = pos.getX() + 0.5d;
        double posY = pos.getY() + 0.5d;
        double posZ = pos.getZ() + 0.5d;
        double distanceBlocks = computeDistance(player, blockHit.getLocation(), posX, posY, posZ);
        return buildBlockTarget(
                registryId,
                key.getNamespace(),
                rawDisplayName,
                true,
                true,
                false,
                posX,
                posY,
                posZ,
                distanceBlocks,
                nowMs);
    }

    private static PinnedCrosshairTarget captureEntity(
            Level level, Player player, EntityHitResult entityHit, long nowMs) {
        Entity raw = entityHit.getEntity();
        if (raw == null) {
            return null;
        }
        Entity entity = unwrapPartEntity(raw);
        if (entity == null) {
            return null;
        }
        if (raw == player || entity == player) {
            return null;
        }
        if (entity instanceof AriaCompanionEntity || entity instanceof Player) {
            return null;
        }
        if (raw.level() != level || entity.level() != level) {
            return null;
        }
        if (raw.isRemoved() || entity.isRemoved() || !entity.isAlive()) {
            return null;
        }
        if (entity.isSpectator()) {
            return null;
        }
        // Multipart parents such as EnderDragon return isPickable() == false and delegate picking to parts.
        boolean pickable = raw.isPickable()
                && (entity == raw || entity.isPickable() || entity.isMultipartEntity());
        if (!pickable) {
            return null;
        }
        if (raw.isInvisible() || raw.isInvisibleTo(player)) {
            return null;
        }
        if (entity != raw && (entity.isInvisible() || entity.isInvisibleTo(player))) {
            return null;
        }
        EntityType<?> type = entity.getType();
        if (type == null || isBoundCompanionType(type)) {
            return null;
        }
        Entity playerRoot = player.getRootVehicle();
        boolean sameRootVehicle = playerRoot != null && entity.getRootVehicle() == playerRoot;
        boolean canRiderInteract = sameRootVehicle && entity.canRiderInteract();
        if (sameRootVehicle && !canRiderInteract) {
            return null;
        }
        // Use getResourceKey so unregistered entity types never default-alias to minecraft:pig.
        ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getResourceKey(type)
                .map(ResourceKey::location)
                .orElse(null);
        if (key == null) {
            return null;
        }
        String registryId = key.toString();
        if (isExcludedEntityId(registryId)) {
            return null;
        }
        Component description = type.getDescription();
        String rawDisplayName = description != null ? description.getString() : "";
        Vec3 entityPos = entity.position();
        double posX = entityPos != null ? entityPos.x : Double.NaN;
        double posY = entityPos != null ? entityPos.y : Double.NaN;
        double posZ = entityPos != null ? entityPos.z : Double.NaN;
        double distanceBlocks = computeDistance(player, entityHit.getLocation(), posX, posY, posZ);
        return buildEntityTarget(new EntityCandidate(
                false,
                true,
                true,
                false,
                false,
                true,
                false,
                false,
                false,
                false,
                sameRootVehicle,
                canRiderInteract,
                registryId,
                key.getNamespace(),
                rawDisplayName,
                posX,
                posY,
                posZ,
                distanceBlocks,
                nowMs));
    }

    private static Entity unwrapPartEntity(Entity raw) {
        Entity current = raw;
        int hops = 0;
        while (current instanceof PartEntity<?> part) {
            if (hops >= MAX_PART_UNWRAP_HOPS) {
                return null;
            }
            Entity parent = part.getParent();
            if (parent == null || parent == current) {
                return null;
            }
            current = parent;
            hops++;
        }
        return current;
    }

    private static boolean isBoundCompanionType(EntityType<?> type) {
        try {
            return AriaEntities.ARIA_COMPANION != null
                    && AriaEntities.ARIA_COMPANION.isBound()
                    && AriaEntities.ARIA_COMPANION.get() == type;
        } catch (RuntimeException | LinkageError ignored) {
            // Registry holders may be unbound in isolated unit tests.
            return false;
        }
    }

    private static double computeDistance(
            Player player, Vec3 hitLocation, double fallbackX, double fallbackY, double fallbackZ) {
        Vec3 eyePos = player.getEyePosition();
        if (!isFinite(eyePos)) {
            return -1.0d;
        }
        Vec3 target = isFinite(hitLocation) ? hitLocation : new Vec3(fallbackX, fallbackY, fallbackZ);
        if (!isFinite(target)) {
            return -1.0d;
        }
        double distance = eyePos.distanceTo(target);
        return Double.isFinite(distance) && distance >= 0.0d ? distance : -1.0d;
    }

    private static Vec3 clampToLoadedSegment(
            Level level, Vec3 eye, Vec3 rawEnd, Vec3 look, double reach) {
        if (!isLoadedInBounds(level, BlockPos.containing(eye))) {
            return null;
        }
        BlockPos unloaded = findFirstUnloadedBlock(level, eye, rawEnd);
        if (unloaded == null) {
            BlockPos endPos = BlockPos.containing(rawEnd);
            if (isLoadedInBounds(level, endPos)) {
                return rawEnd;
            }
            unloaded = endPos;
        }
        double entryDist = computeUnloadedEntryDistance(unloaded, eye, rawEnd, look, reach);
        if (!Double.isFinite(entryDist) || entryDist <= UNLOADED_STEP_BACK) {
            return null;
        }
        double stepBack = UNLOADED_STEP_BACK;
        for (int attempt = 0; attempt < MAX_UNLOADED_STEP_BACK_ATTEMPTS; attempt++) {
            double candidateDist = entryDist - stepBack;
            if (!(candidateDist > 0.0D)) {
                return null;
            }
            Vec3 candidate = eye.add(look.scale(candidateDist));
            if (!isFinite(candidate) || candidate.equals(eye)) {
                return null;
            }
            if (isLoadedInBounds(level, BlockPos.containing(candidate))) {
                // Re-run the exact traversal used by level.clip (including its -1.0E-7 endpoint lerp)
                // so diagonal corner-grazing or rounding can never step into an unloaded chunk.
                BlockPos nextUnloaded = findFirstUnloadedBlock(level, eye, candidate);
                if (nextUnloaded == null) {
                    return candidate;
                }
                double nextEntry = computeUnloadedEntryDistance(nextUnloaded, eye, candidate, look, candidateDist);
                if (!Double.isFinite(nextEntry) || nextEntry <= UNLOADED_STEP_BACK) {
                    return null;
                }
                if (nextEntry < entryDist) {
                    entryDist = nextEntry;
                }
            }
            stepBack *= 10.0D;
        }
        return null;
    }

    private static BlockPos findFirstUnloadedBlock(Level level, Vec3 from, Vec3 to) {
        return BlockGetter.traverseBlocks(
                from,
                to,
                level,
                (lvl, pos) -> isLoadedInBounds(lvl, pos) ? null : pos.immutable(),
                lvl -> null);
    }

    private static double computeUnloadedEntryDistance(
            BlockPos pos, Vec3 eye, Vec3 end, Vec3 look, double maxDist) {
        Optional<Vec3> clipped = new AABB(pos).clip(eye, end);
        if (clipped.isPresent() && isFinite(clipped.get())) {
            return Math.min(maxDist, eye.distanceTo(clipped.get()));
        }
        // AABB.clip requires strict d0 < 1.0 and skips axes with |delta| <= 1.0E-7; fall back to
        // ray-slab entry distance for exact-endpoint (1.0E-7 overshoot) and shallow grazing hits.
        double tMin = Double.NEGATIVE_INFINITY;
        if (look.x != 0.0D) {
            double faceX = look.x > 0.0D ? pos.getX() : pos.getX() + 1.0D;
            tMin = Math.max(tMin, (faceX - eye.x) / look.x);
        }
        if (look.y != 0.0D) {
            double faceY = look.y > 0.0D ? pos.getY() : pos.getY() + 1.0D;
            tMin = Math.max(tMin, (faceY - eye.y) / look.y);
        }
        if (look.z != 0.0D) {
            double faceZ = look.z > 0.0D ? pos.getZ() : pos.getZ() + 1.0D;
            tMin = Math.max(tMin, (faceZ - eye.z) / look.z);
        }
        if (!Double.isFinite(tMin) || tMin <= 0.0D) {
            return -1.0D;
        }
        return Math.min(maxDist, tMin);
    }

    private static boolean isLoadedInBounds(Level level, BlockPos pos) {
        // ClientLevel.hasChunk unconditionally returns true in MC 1.21.1; isLoaded queries ChunkSource.hasChunk.
        return level.isInWorldBounds(pos) && level.isLoaded(pos);
    }

    private static boolean isFinite(Vec3 vec) {
        return vec != null && Double.isFinite(vec.x) && Double.isFinite(vec.y) && Double.isFinite(vec.z);
    }

    private static String normalizeRegistryId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return InstalledModMetadata.sanitizeToken(raw.strip(), MAX_REGISTRY_ID_LEN)
                .strip()
                .toLowerCase(Locale.ROOT);
    }

    private static String normalizeModId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.strip().toLowerCase(Locale.ROOT);
    }

    private static String sanitizeDisplayName(String rawDisplayName) {
        if (rawDisplayName == null || rawDisplayName.isBlank()) {
            return "";
        }
        String redacted = DialogueViewState.redactSingleLine(rawDisplayName);
        return redacted == null ? "" : redacted;
    }
}
