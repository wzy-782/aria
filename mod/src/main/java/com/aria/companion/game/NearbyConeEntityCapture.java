package com.aria.companion.game;

import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Bounded forward-cone nearby entity perception fallback when the player's crosshair misses and no
 * pinned target is active. Captures up to {@value #MAX_ENTITIES} nearest visible non-excluded
 * entities within {@value #MAX_DISTANCE_BLOCKS} blocks and a {@value #MAX_CONE_HALF_ANGLE_DEGREES}
 * degree forward half-angle, strictly respecting loaded chunks, block LOS, and foreground
 * companion/player occlusion without ever auto-pinning.
 */
public final class NearbyConeEntityCapture {
    public static final int MAX_ENTITIES = 5;
    public static final double MAX_DISTANCE_BLOCKS = 16.0D;
    public static final double MAX_DISTANCE_SQR = MAX_DISTANCE_BLOCKS * MAX_DISTANCE_BLOCKS;
    public static final double MAX_CONE_HALF_ANGLE_DEGREES = 50.0D;
    public static final double MIN_FORWARD_COS = Math.cos(Math.toRadians(MAX_CONE_HALF_ANGLE_DEGREES));

    private record VisibleCandidate(Entity entity, double distanceSqr, int entityId) {}

    private NearbyConeEntityCapture() {}

    public static List<PerceivedObjectSnapshot> capture(
            ServerPlayer player,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (player == null || player.isRemoved() || player.isSpectator()) {
            return List.of();
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return List.of();
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "NearbyConeEntityCapture.capture must run on the server thread");
        }
        GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                ownershipLookup != null
                        ? ownershipLookup
                        : SnapshotCapture.resolveTurnOwnershipLookup(knowledgePort);
        return capture(level, player, effectiveLookup);
    }

    public static List<PerceivedObjectSnapshot> capture(
            Level level,
            Entity viewer,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (level == null || viewer == null || viewer.isRemoved() || viewer.isSpectator()) {
            return List.of();
        }
        Vec3 eyePos = viewer.getEyePosition();
        Vec3 rawLook = viewer.getViewVector(1.0F);
        if (eyePos == null || rawLook == null) {
            return List.of();
        }
        double lookLen = rawLook.length();
        if (!Double.isFinite(lookLen) || lookLen <= 1.0E-6D) {
            return List.of();
        }
        Vec3 forward = rawLook.scale(1.0D / lookLen);

        AABB searchBox = new AABB(eyePos, eyePos).inflate(MAX_DISTANCE_BLOCKS + 2.0D);
        List<Entity> rawCandidates = level.getEntities(
                viewer,
                searchBox,
                candidate -> candidate != null
                        && candidate != viewer
                        && candidate.isAlive()
                        && !candidate.isRemoved()
                        && !candidate.isSpectator()
                        && candidate.isPickable());
        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return List.of();
        }

        List<Entity> excludedOccluders = new ArrayList<>();
        for (Entity candidate : rawCandidates) {
            if (TargetEntityExclusion.isExcludedEntity(candidate)) {
                excludedOccluders.add(candidate);
            }
        }

        List<VisibleCandidate> visible = new ArrayList<>();
        for (Entity candidate : rawCandidates) {
            if (candidate == null || candidate == viewer || candidate.level() != level) {
                continue;
            }
            if (TargetEntityExclusion.isExcludedEntity(candidate)) {
                continue;
            }
            if (candidate.getRootVehicle() == viewer.getRootVehicle() && !candidate.canRiderInteract()) {
                continue;
            }
            BlockPos candPos = candidate.blockPosition();
            if (candPos == null || !level.isInWorldBounds(candPos) || !level.isLoaded(candPos)) {
                continue;
            }
            double viewerDistSqr = viewer.distanceToSqr(candidate);
            if (!Double.isFinite(viewerDistSqr) || viewerDistSqr > MAX_DISTANCE_SQR) {
                continue;
            }

            Vec3 targetPoint = resolveCandidateSightPoint(candidate);
            if (targetPoint == null) {
                continue;
            }
            Vec3 delta = targetPoint.subtract(eyePos);
            double rayLenSqr = delta.lengthSqr();
            if (!Double.isFinite(rayLenSqr)) {
                continue;
            }
            if (rayLenSqr > 1.0E-6D) {
                double cosAngle = delta.dot(forward) / Math.sqrt(rayLenSqr);
                if (!Double.isFinite(cosAngle) || cosAngle < MIN_FORWARD_COS) {
                    continue;
                }
            }

            if (!hasClearLineOfSight(level, viewer, eyePos, candidate, targetPoint, excludedOccluders)) {
                continue;
            }

            visible.add(new VisibleCandidate(candidate, viewerDistSqr, candidate.getId()));
        }

        if (visible.isEmpty()) {
            return List.of();
        }

        visible.sort(Comparator.comparingDouble(VisibleCandidate::distanceSqr)
                .thenComparingInt(VisibleCandidate::entityId));

        GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                ownershipLookup != null
                        ? ownershipLookup
                        : GenericObjectPerceptionCapture.defaultOwnershipLookup();
        List<PerceivedObjectSnapshot> out = new ArrayList<>(Math.min(MAX_ENTITIES, visible.size()));
        for (VisibleCandidate vc : visible) {
            if (out.size() >= MAX_ENTITIES) {
                break;
            }
            PerceivedObjectSnapshot snap =
                    GenericObjectPerceptionCapture.captureTargetedEntity(vc.entity(), effectiveLookup);
            if (snap != null && snap.isValidTarget()) {
                out.add(snap);
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static boolean hasClearLineOfSight(
            Level level,
            Entity viewer,
            Vec3 eyePos,
            Entity candidate,
            Vec3 targetPoint,
            List<Entity> excludedOccluders) {
        AABB candidateBox = candidate.getBoundingBox();
        double entryDistSqr = computeEntryDistanceSqr(eyePos, targetPoint, candidateBox, candidate.getPickRadius());

        boolean[] hitUnloaded = new boolean[] {false};
        BlockHitResult blockHit = GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                level, viewer, eyePos, targetPoint, hitUnloaded);
        if (hitUnloaded[0]) {
            return false;
        }
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            double blockDistSqr = blockHit.getLocation().distanceToSqr(eyePos);
            if (blockDistSqr < entryDistSqr) {
                return false;
            }
        }

        double maxOcclusionDist = Math.sqrt(Math.max(0.0D, entryDistSqr)) + TargetEntityExclusion.TIE_TOLERANCE_BLOCKS;
        double maxOcclusionDistSqr = maxOcclusionDist * maxOcclusionDist;
        AABB rayBox = new AABB(eyePos, targetPoint).inflate(1.0D);
        TargetEntityExclusion.RayResolution rayResolution = TargetEntityExclusion.resolveEntityAlongRay(
                level,
                viewer,
                eyePos,
                targetPoint,
                rayBox,
                maxOcclusionDistSqr,
                false);
        if (rayResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_COMPANION
                || rayResolution.status() == TargetEntityExclusion.RayStatus.EXCLUDED_PLAYER) {
            return false;
        }

        for (Entity excluded : excludedOccluders) {
            if (excluded == null || excluded == viewer || excluded.level() != level) {
                continue;
            }
            AABB exBox = excluded.getBoundingBox().inflate(excluded.getPickRadius());
            double exDistSqr;
            if (exBox.contains(eyePos)) {
                exDistSqr = 0.0D;
            } else {
                Optional<Vec3> clip = exBox.clip(eyePos, targetPoint);
                if (clip.isEmpty()) {
                    continue;
                }
                exDistSqr = eyePos.distanceToSqr(clip.get());
            }
            if (Double.isFinite(exDistSqr) && exDistSqr <= maxOcclusionDistSqr) {
                return false;
            }
        }
        return true;
    }

    private static double computeEntryDistanceSqr(
            Vec3 eyePos, Vec3 targetPoint, AABB rawBox, float pickRadius) {
        if (rawBox == null) {
            return eyePos.distanceToSqr(targetPoint);
        }
        AABB box = rawBox.inflate(Math.max(0.0F, pickRadius));
        if (box.contains(eyePos)) {
            return 0.0D;
        }
        Optional<Vec3> clip = box.clip(eyePos, targetPoint);
        if (clip.isPresent()) {
            return eyePos.distanceToSqr(clip.get());
        }
        return eyePos.distanceToSqr(targetPoint);
    }

    private static Vec3 resolveCandidateSightPoint(Entity candidate) {
        try {
            Vec3 eye = candidate.getEyePosition();
            if (eye != null && Double.isFinite(eye.x) && Double.isFinite(eye.y) && Double.isFinite(eye.z)) {
                return eye;
            }
        } catch (Throwable ignored) {
            // Fall back to bounding-box center below.
        }
        AABB box = candidate.getBoundingBox();
        return box != null ? box.getCenter() : candidate.position();
    }
}
