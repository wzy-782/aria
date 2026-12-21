package com.aria.companion.game;

import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.entity.animal.CatVariant;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.entity.animal.Parrot;
import net.minecraft.world.entity.animal.Rabbit;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.animal.axolotl.Axolotl;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.animal.horse.Llama;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Bounded 360-degree nearby visible entity perception fallback when the player's crosshair does
 * not target an entity and no pinned target is active. Captures up to {@value #MAX_ENTITIES}
 * nearest visible non-excluded entities within {@value #MAX_DISTANCE_BLOCKS} blocks, strictly
 * respecting loaded chunks, block LOS, and foreground companion/player occlusion without ever
 * auto-pinning.
 */
public final class NearbyConeEntityCapture {
    public static final int MAX_ENTITIES = 8;
    public static final double MAX_DISTANCE_BLOCKS = 20.0D;
    public static final double MAX_DISTANCE_SQR = MAX_DISTANCE_BLOCKS * MAX_DISTANCE_BLOCKS;
    private static final int MAX_INTERACTION_HINT_CHARS = 96;

    private record NearbyCandidate(Entity entity, Vec3 targetPoint, double distanceSqr, int entityId) {}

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
        if (eyePos == null
                || !Double.isFinite(eyePos.x)
                || !Double.isFinite(eyePos.y)
                || !Double.isFinite(eyePos.z)) {
            return List.of();
        }
        double[] forwardHoriz = resolveHorizontalLookVector(viewer);
        double fx = forwardHoriz[0];
        double fz = forwardHoriz[1];

        AABB searchBox = new AABB(eyePos, eyePos).inflate(MAX_DISTANCE_BLOCKS + 2.0D);
        List<Entity> rawCandidates = level.getEntities(
                viewer,
                searchBox,
                candidate -> candidate != null
                        && candidate != viewer
                        && candidate.isAlive()
                        && !candidate.isRemoved()
                        && !candidate.isSpectator()
                        && !candidate.isInvisible()
                        && candidate.isPickable());
        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return List.of();
        }

        List<Entity> excludedOccluders = new ArrayList<>();
        List<NearbyCandidate> candidates = new ArrayList<>();
        for (Entity candidate : rawCandidates) {
            if (candidate == null || candidate == viewer || candidate.level() != level) {
                continue;
            }
            if (TargetEntityExclusion.isExcludedEntity(candidate)) {
                excludedOccluders.add(candidate);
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
            double rayLenSqr = targetPoint.subtract(eyePos).lengthSqr();
            if (!Double.isFinite(rayLenSqr)) {
                continue;
            }

            candidates.add(new NearbyCandidate(candidate, targetPoint, viewerDistSqr, candidate.getId()));
        }

        if (candidates.isEmpty()) {
            return List.of();
        }

        candidates.sort(Comparator.comparingDouble(NearbyCandidate::distanceSqr)
                .thenComparingInt(NearbyCandidate::entityId));

        GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                ownershipLookup != null
                        ? ownershipLookup
                        : GenericObjectPerceptionCapture.defaultOwnershipLookup();
        List<PerceivedObjectSnapshot> out = new ArrayList<>(Math.min(MAX_ENTITIES, candidates.size()));
        for (NearbyCandidate candidate : candidates) {
            if (!hasClearLineOfSight(
                    level, viewer, eyePos, candidate.entity(), candidate.targetPoint(), excludedOccluders)) {
                continue;
            }
            PerceivedObjectSnapshot baseSnap =
                    GenericObjectPerceptionCapture.captureTargetedEntity(candidate.entity(), effectiveLookup);
            if (baseSnap != null && baseSnap.isValidTarget()) {
                String hint = buildNearbyInteractionHint(
                        eyePos, fx, fz, candidate.entity(), candidate.distanceSqr(), baseSnap);
                out.add(withInteractionHint(baseSnap, hint));
                if (out.size() >= MAX_ENTITIES) {
                    break;
                }
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static double[] resolveHorizontalLookVector(Entity viewer) {
        try {
            Vec3 rawLook = viewer.getViewVector(1.0F);
            if (rawLook != null && Double.isFinite(rawLook.x) && Double.isFinite(rawLook.z)) {
                double horizLen = Math.hypot(rawLook.x, rawLook.z);
                if (horizLen > 1.0E-4D) {
                    return new double[] {rawLook.x / horizLen, rawLook.z / horizLen};
                }
            }
        } catch (Throwable ignored) {
            // Fall back to yaw below.
        }
        double yawRad = Math.toRadians(viewer.getYRot());
        double fx = -Math.sin(yawRad);
        double fz = Math.cos(yawRad);
        if (!Double.isFinite(fx) || !Double.isFinite(fz)) {
            return new double[] {0.0D, 1.0D};
        }
        return new double[] {fx, fz};
    }

    private static String buildNearbyInteractionHint(
            Vec3 eyePos,
            double fx,
            double fz,
            Entity entity,
            double distanceSqr,
            PerceivedObjectSnapshot snapshot) {
        String direction = computeHorizontalSector8(eyePos, fx, fz, entity.getX(), entity.getZ());
        long approxBlocks = Math.max(1L, Math.round(Math.sqrt(Math.max(0.0D, distanceSqr))));
        String appearance = resolveVanillaAppearanceHint(entity, snapshot.registryId());
        StringBuilder sb = new StringBuilder(48);
        sb.append(direction).append("，约 ").append(approxBlocks).append(" 格");
        if (!appearance.isEmpty()) {
            sb.append("，外观：").append(appearance);
        }
        String interaction = snapshot.interactionHint();
        if (interaction.contains("tamable") || interaction.contains("variant=") || interaction.contains("container_entity")) {
            int variant = interaction.indexOf(", variant=");
            if (variant >= 0 && sb.length() + 1 + interaction.length() > MAX_INTERACTION_HINT_CHARS) {
                // Keep the full public key rather than a generic category or a misleading prefix.
                interaction = interaction.substring(variant + 2);
            }
            sb.append("，").append(interaction);
        }
        try {
            return SnapshotCapture.sanitizeUntrustedInline(sb.toString(), MAX_INTERACTION_HINT_CHARS);
        } catch (Throwable ignored) {
            String raw = sb.toString();
            return raw.length() <= MAX_INTERACTION_HINT_CHARS
                    ? raw
                    : raw.substring(0, MAX_INTERACTION_HINT_CHARS);
        }
    }

    private static String computeHorizontalSector8(
            Vec3 eyePos, double fx, double fz, double targetX, double targetZ) {
        if (!Double.isFinite(targetX) || !Double.isFinite(targetZ)) {
            return "正前方";
        }
        double dx = targetX - eyePos.x;
        double dz = targetZ - eyePos.z;
        double horizDistSqr = dx * dx + dz * dz;
        if (!Double.isFinite(horizDistSqr) || horizDistSqr < 1.0E-6D) {
            return "正前方";
        }
        double horizDist = Math.sqrt(horizDistSqr);
        double hx = dx / horizDist;
        double hz = dz / horizDist;
        double rx = -fz;
        double rz = fx;
        double forwardDot = hx * fx + hz * fz;
        double rightDot = hx * rx + hz * rz;
        double angleDeg = Math.toDegrees(Math.atan2(rightDot, forwardDot));
        if (angleDeg >= -22.5D && angleDeg <= 22.5D) {
            return "正前方";
        }
        if (angleDeg > 22.5D && angleDeg <= 67.5D) {
            return "右前方";
        }
        if (angleDeg > 67.5D && angleDeg <= 112.5D) {
            return "右侧";
        }
        if (angleDeg > 112.5D && angleDeg <= 157.5D) {
            return "右后方";
        }
        if (angleDeg < -22.5D && angleDeg >= -67.5D) {
            return "左前方";
        }
        if (angleDeg < -67.5D && angleDeg >= -112.5D) {
            return "左侧";
        }
        if (angleDeg < -112.5D && angleDeg >= -157.5D) {
            return "左后方";
        }
        return "正后方";
    }

    private static String resolveVanillaAppearanceHint(Entity entity, String registryId) {
        if (entity == null || registryId == null || !registryId.startsWith("minecraft:")) {
            return "";
        }
        try {
            if (entity instanceof Sheep sheep) {
                return sheep.isSheared() ? "白色" : dyeColorZh(sheep.getColor());
            }
            if (entity instanceof Llama llama) {
                Llama.Variant variant = llama.getVariant();
                if (variant == null) {
                    return "";
                }
                return switch (variant) {
                    case CREAMY -> "奶油色";
                    case WHITE -> "白色";
                    case BROWN -> "棕色";
                    case GRAY -> "灰色";
                };
            }
            if (entity instanceof Horse horse) {
                net.minecraft.world.entity.animal.horse.Variant variant = horse.getVariant();
                if (variant == null) {
                    return "";
                }
                return switch (variant) {
                    case WHITE -> "白色";
                    case CREAMY -> "奶油色";
                    case CHESTNUT -> "栗色";
                    case BROWN -> "棕色";
                    case BLACK -> "黑色";
                    case GRAY -> "灰色";
                    case DARK_BROWN -> "深棕色";
                };
            }
            if (entity instanceof Fox fox) {
                Fox.Type variant = fox.getVariant();
                if (variant == null) {
                    return "";
                }
                return switch (variant) {
                    case RED -> "红色（红狐）";
                    case SNOW -> "白色（雪狐）";
                };
            }
            if (entity instanceof Rabbit rabbit) {
                Rabbit.Variant variant = rabbit.getVariant();
                if (variant == null) {
                    return "";
                }
                return switch (variant) {
                    case BROWN -> "棕色";
                    case WHITE -> "白色";
                    case BLACK -> "黑色";
                    case WHITE_SPLOTCHED -> "黑白斑";
                    case GOLD -> "金色";
                    case SALT -> "椒盐色";
                    case EVIL -> "白色红眼（杀手兔）";
                };
            }
            if (entity instanceof Parrot parrot) {
                Parrot.Variant variant = parrot.getVariant();
                if (variant == null) {
                    return "";
                }
                return switch (variant) {
                    case RED_BLUE -> "红蓝色";
                    case BLUE -> "蓝色";
                    case GREEN -> "绿色";
                    case YELLOW_BLUE -> "黄蓝色";
                    case GRAY -> "灰色";
                };
            }
            if (entity instanceof Axolotl axolotl) {
                Axolotl.Variant variant = axolotl.getVariant();
                if (variant == null) {
                    return "";
                }
                return switch (variant) {
                    case LUCY -> "粉色";
                    case WILD -> "棕色";
                    case GOLD -> "金色";
                    case CYAN -> "青色";
                    case BLUE -> "蓝色";
                };
            }
            if (entity instanceof Shulker shulker) {
                return dyeColorZh(shulker.getColor());
            }
            if (entity instanceof Cat cat) {
                Holder<CatVariant> variantHolder = cat.getVariant();
                if (variantHolder == null) {
                    return "";
                }
                Optional<ResourceKey<CatVariant>> keyOpt = variantHolder.unwrapKey();
                if (keyOpt.isEmpty()) {
                    return "";
                }
                ResourceKey<CatVariant> key = keyOpt.get();
                if (CatVariant.TABBY.equals(key)) {
                    return "虎斑";
                }
                if (CatVariant.BLACK.equals(key)) {
                    return "黑白双色";
                }
                if (CatVariant.RED.equals(key)) {
                    return "橘色";
                }
                if (CatVariant.SIAMESE.equals(key)) {
                    return "暹罗";
                }
                if (CatVariant.BRITISH_SHORTHAIR.equals(key)) {
                    return "英短灰色";
                }
                if (CatVariant.CALICO.equals(key)) {
                    return "三花";
                }
                if (CatVariant.PERSIAN.equals(key)) {
                    return "波斯奶油色";
                }
                if (CatVariant.RAGDOLL.equals(key)) {
                    return "布偶白棕色";
                }
                if (CatVariant.WHITE.equals(key)) {
                    return "白色";
                }
                if (CatVariant.JELLIE.equals(key)) {
                    return "灰白色";
                }
                if (CatVariant.ALL_BLACK.equals(key)) {
                    return "纯黑色";
                }
                return "";
            }
        } catch (Throwable ignored) {
            return "";
        }
        return "";
    }

    private static String dyeColorZh(DyeColor color) {
        if (color == null) {
            return "";
        }
        return switch (color) {
            case WHITE -> "白色";
            case ORANGE -> "橙色";
            case MAGENTA -> "品红色";
            case LIGHT_BLUE -> "淡蓝色";
            case YELLOW -> "黄色";
            case LIME -> "黄绿色";
            case PINK -> "粉红色";
            case GRAY -> "灰色";
            case LIGHT_GRAY -> "淡灰色";
            case CYAN -> "青色";
            case PURPLE -> "紫色";
            case BLUE -> "蓝色";
            case BROWN -> "棕色";
            case GREEN -> "绿色";
            case RED -> "红色";
            case BLACK -> "黑色";
        };
    }

    private static PerceivedObjectSnapshot withInteractionHint(
            PerceivedObjectSnapshot base, String interactionHint) {
        return new PerceivedObjectSnapshot(
                base.objectKind(),
                base.registryId(),
                base.namespace(),
                base.displayName(),
                base.translationKey(),
                base.ownership(),
                base.tags(),
                base.stackCount(),
                base.durabilityDamage(),
                base.durabilityMax(),
                base.tooltipSummaries(),
                base.blockStateProperties(),
                base.blockEntityTypeId(),
                interactionHint,
                base.health(),
                base.maxHealth(),
                base.behaviorOrAggressionState(),
                base.possessionStatus(),
                base.possessedTotalCount(),
                base.unknownFields());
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
