package com.aria.companion.game;

import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Shared game-side exclusion and ray-occlusion helpers so companions and players are never
 * classified as unidentified loot/creatures or allowed to fall through to hidden objects behind
 * them.
 */
final class TargetEntityExclusion {
    static final String CANONICAL_COMPANION_ID = "aria:companion";
    static final String OBSOLETE_COMPANION_ID = "aria:aria_companion";
    static final String PLAYER_ID = "minecraft:player";

    static final String REASON_COMPANION_SELF_EXCLUDED = "companion_self_excluded";
    static final String REASON_PLAYER_TARGET_EXCLUDED = "player_target_excluded";
    static final String REASON_TARGET_RAY_AMBIGUOUS = "target_ray_ambiguous";

    static final double TIE_TOLERANCE_BLOCKS = 0.05D;

    enum ExclusionKind {
        NONE,
        COMPANION,
        PLAYER
    }

    enum RayStatus {
        NONE,
        HIT,
        EXCLUDED_COMPANION,
        EXCLUDED_PLAYER,
        AMBIGUOUS
    }

    record RayResolution(RayStatus status, Entity entity, Vec3 hitLocation, String reason) {
        static RayResolution none() {
            return new RayResolution(RayStatus.NONE, null, null, "");
        }

        static RayResolution hit(Entity entity, Vec3 hitLocation) {
            return new RayResolution(RayStatus.HIT, entity, hitLocation, "");
        }

        static RayResolution excluded(ExclusionKind kind, Vec3 hitLocation) {
            if (kind == ExclusionKind.COMPANION) {
                return new RayResolution(
                        RayStatus.EXCLUDED_COMPANION, null, hitLocation, REASON_COMPANION_SELF_EXCLUDED);
            }
            if (kind == ExclusionKind.PLAYER) {
                return new RayResolution(
                        RayStatus.EXCLUDED_PLAYER, null, hitLocation, REASON_PLAYER_TARGET_EXCLUDED);
            }
            return none();
        }

        static RayResolution ambiguous(Vec3 hitLocation) {
            return new RayResolution(
                    RayStatus.AMBIGUOUS, null, hitLocation, REASON_TARGET_RAY_AMBIGUOUS);
        }
    }

    private record RayCandidateHit(
            Entity entity, ExclusionKind exclusion, Vec3 hitLocation, double distance) {}

    private TargetEntityExclusion() {}

    static ExclusionKind classifyExcludedEntity(Entity entity) {
        if (entity == null) {
            return ExclusionKind.NONE;
        }
        if (entity instanceof AriaCompanionEntity) {
            return ExclusionKind.COMPANION;
        }
        try {
            if (AriaEntities.ARIA_COMPANION != null
                    && AriaEntities.ARIA_COMPANION.isBound()
                    && entity.getType() == AriaEntities.ARIA_COMPANION.get()) {
                return ExclusionKind.COMPANION;
            }
        } catch (Throwable ignored) {
            // Registry holders may be unbound in isolated unit tests.
        }
        if (entity instanceof Player) {
            return ExclusionKind.PLAYER;
        }
        String typeId = resolveEntityTypeId(entity);
        if (CANONICAL_COMPANION_ID.equals(typeId)) {
            return ExclusionKind.COMPANION;
        }
        if (PLAYER_ID.equals(typeId)) {
            return ExclusionKind.PLAYER;
        }
        return ExclusionKind.NONE;
    }

    static boolean isExcludedEntity(Entity entity) {
        return classifyExcludedEntity(entity) != ExclusionKind.NONE;
    }

    static boolean isExcludedEntityId(String registryId, boolean includeObsoleteCompanionId) {
        if (registryId == null || registryId.isBlank()) {
            return false;
        }
        String normalized = registryId.trim().toLowerCase(Locale.ROOT);
        if (CANONICAL_COMPANION_ID.equals(normalized) || PLAYER_ID.equals(normalized)) {
            return true;
        }
        return includeObsoleteCompanionId && OBSOLETE_COMPANION_ID.equals(normalized);
    }

    static boolean isExcludedObservation(
            ExplorationObservation obs, boolean includeObsoleteCompanionId) {
        if (obs == null) {
            return true;
        }
        if (obs.kind() == ObservationKind.ENTITY_ENCOUNTERED) {
            return isExcludedEntityId(obs.registryId(), includeObsoleteCompanionId);
        }
        return false;
    }

    static String exclusionReason(ExclusionKind kind) {
        if (kind == ExclusionKind.COMPANION) {
            return REASON_COMPANION_SELF_EXCLUDED;
        }
        if (kind == ExclusionKind.PLAYER) {
            return REASON_PLAYER_TARGET_EXCLUDED;
        }
        return "";
    }

    static RayResolution resolveEntityAlongRay(
            Level level,
            Entity viewer,
            Vec3 eyePos,
            Vec3 endPos,
            AABB searchBox,
            double maxEntityDistSqr,
            boolean blockedByTerrainOrBoundary) {
        if (level == null
                || viewer == null
                || eyePos == null
                || endPos == null
                || searchBox == null
                || !Double.isFinite(maxEntityDistSqr)
                || maxEntityDistSqr < 0.0D) {
            return RayResolution.none();
        }

        List<Entity> candidates = level.getEntities(
                viewer,
                searchBox,
                candidate -> candidate != null
                        && candidate != viewer
                        && !candidate.isSpectator()
                        && candidate.isPickable());
        if (candidates == null || candidates.isEmpty()) {
            return RayResolution.none();
        }

        List<RayCandidateHit> hits = new ArrayList<>();
        double minDist = Double.POSITIVE_INFINITY;
        for (Entity candidate : candidates) {
            if (candidate == null || candidate == viewer) {
                continue;
            }
            ExclusionKind exclusion = classifyExcludedEntity(candidate);
            if (exclusion == ExclusionKind.NONE
                    && candidate.getRootVehicle() == viewer.getRootVehicle()
                    && !candidate.canRiderInteract()) {
                continue;
            }
            AABB aabb = candidate.getBoundingBox().inflate(candidate.getPickRadius());
            Vec3 hitLoc;
            double distSqr;
            if (aabb.contains(eyePos)) {
                hitLoc = eyePos;
                distSqr = 0.0D;
            } else {
                Optional<Vec3> clip = aabb.clip(eyePos, endPos);
                if (clip.isEmpty()) {
                    continue;
                }
                hitLoc = clip.get();
                distSqr = eyePos.distanceToSqr(hitLoc);
            }
            if (!Double.isFinite(distSqr)) {
                continue;
            }
            if (blockedByTerrainOrBoundary ? distSqr >= maxEntityDistSqr : distSqr > maxEntityDistSqr) {
                continue;
            }
            double dist = Math.sqrt(distSqr);
            if (!Double.isFinite(dist)) {
                continue;
            }
            hits.add(new RayCandidateHit(candidate, exclusion, hitLoc, dist));
            if (dist < minDist) {
                minDist = dist;
            }
        }

        if (hits.isEmpty()) {
            return RayResolution.none();
        }

        double threshold = minDist + TIE_TOLERANCE_BLOCKS;
        Map<Entity, RayCandidateHit> nearestDistinct = new IdentityHashMap<>();
        RayCandidateHit companionHit = null;
        RayCandidateHit playerHit = null;
        RayCandidateHit firstValidHit = null;
        for (RayCandidateHit hit : hits) {
            if (hit.distance() <= threshold) {
                nearestDistinct.putIfAbsent(hit.entity(), hit);
                if (hit.exclusion() == ExclusionKind.COMPANION && companionHit == null) {
                    companionHit = hit;
                } else if (hit.exclusion() == ExclusionKind.PLAYER && playerHit == null) {
                    playerHit = hit;
                } else if (hit.exclusion() == ExclusionKind.NONE && firstValidHit == null) {
                    firstValidHit = hit;
                }
            }
        }

        if (companionHit != null) {
            return RayResolution.excluded(ExclusionKind.COMPANION, companionHit.hitLocation());
        }
        if (playerHit != null) {
            return RayResolution.excluded(ExclusionKind.PLAYER, playerHit.hitLocation());
        }
        if (nearestDistinct.size() > 1) {
            Vec3 loc = firstValidHit != null ? firstValidHit.hitLocation() : hits.get(0).hitLocation();
            return RayResolution.ambiguous(loc);
        }
        RayCandidateHit only = nearestDistinct.values().iterator().next();
        return RayResolution.hit(only.entity(), only.hitLocation());
    }

    static Vec3 clipUnloadedBoundaryStopLocation(BlockPos pos, Vec3 eyePos, Vec3 endPos) {
        if (eyePos == null) {
            return pos != null ? Vec3.atCenterOf(pos) : (endPos != null ? endPos : Vec3.ZERO);
        }
        if (pos == null || endPos == null) {
            return eyePos;
        }
        Optional<Vec3> clip = new AABB(pos).clip(eyePos, endPos);
        if (clip.isPresent()) {
            return clip.get();
        }
        double eyeDistSqr = distSqrToBlockBox(pos, eyePos);
        double endDistSqr = distSqrToBlockBox(pos, endPos);
        if (!Double.isFinite(endDistSqr)) {
            return eyePos;
        }
        return eyeDistSqr <= endDistSqr ? eyePos : endPos;
    }

    private static double distSqrToBlockBox(BlockPos pos, Vec3 point) {
        double dx = Math.max(0.0D, Math.max(pos.getX() - point.x, point.x - (pos.getX() + 1.0D)));
        double dy = Math.max(0.0D, Math.max(pos.getY() - point.y, point.y - (pos.getY() + 1.0D)));
        double dz = Math.max(0.0D, Math.max(pos.getZ() - point.z, point.z - (pos.getZ() + 1.0D)));
        return dx * dx + dy * dy + dz * dz;
    }

    private static String resolveEntityTypeId(Entity entity) {
        try {
            EntityType<?> type = entity.getType();
            if (type == null) {
                return "";
            }
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            return key == null ? "" : key.toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
