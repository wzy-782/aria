package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * Authoritative server-thread physical presence policy for companion interaction and ambient
 * awareness. Enforces loaded-chunk boundaries via {@link Level#isLoaded(BlockPos)} without ever
 * calling {@code getChunk} or force-loading chunks.
 */
public final class CompanionPresencePolicy {
    public static final double MAX_PRESENCE_DISTANCE_BLOCKS = 48.0D;
    public static final double MAX_PRESENCE_DISTANCE_SQR = 2304.0D;
    public static final String ERROR_CODE_SEPARATED = "companion_separated";

    public enum PresenceStatus {
        PRESENT,
        COMPANION_MISSING_OR_DEAD,
        UNLOADED_CHUNK,
        WRONG_DIMENSION,
        TOO_FAR
    }

    public record PresenceCheckResult(
            boolean present,
            PresenceStatus status,
            PlanningCompanionId activeCharacter,
            String companionDisplayName,
            double distanceBlocks,
            String errorCode,
            String userMessage) {

        public PresenceCheckResult {
            status = status == null ? PresenceStatus.COMPANION_MISSING_OR_DEAD : status;
            activeCharacter = activeCharacter == null ? PlanningCompanionId.ARIA : activeCharacter;
            companionDisplayName = (companionDisplayName == null || companionDisplayName.isBlank())
                    ? activeCharacter.displayName()
                    : companionDisplayName.trim();
            if (!Double.isFinite(distanceBlocks) || distanceBlocks < 0.0D) {
                distanceBlocks = -1.0D;
            }
            errorCode = errorCode == null ? "" : errorCode;
            userMessage = userMessage == null ? "" : userMessage;
        }
    }

    private CompanionPresencePolicy() {}

    public static PresenceCheckResult evaluate(ServerPlayer player, MinecraftServer server) {
        if (player == null) {
            return evaluateGeometry(false, true, false, false, false, -1.0D, PlanningCompanionId.ARIA);
        }
        MinecraftServer effectiveServer = server != null ? server : safeServer(player);
        Optional<AriaCompanionEntity> companionOpt = findOwnedCompanionEntity(player, effectiveServer);
        PlanningCompanionId activeCharacter = resolveActiveCharacter(
                effectiveServer, player.getUUID(), companionOpt.orElse(null));

        Level playerLevel = player.level();
        BlockPos playerPos = player.blockPosition();
        boolean ownerChunkLoaded = playerLevel != null && playerPos != null && playerLevel.isLoaded(playerPos);

        if (companionOpt.isEmpty()) {
            return evaluateGeometry(false, true, ownerChunkLoaded, false, false, -1.0D, activeCharacter);
        }

        AriaCompanionEntity companion = companionOpt.get();
        boolean alive = companion.isAlive();
        boolean removed = companion.isRemoved();
        Level compLevel = companion.level();
        BlockPos compPos = companion.blockPosition();
        boolean companionChunkLoaded = compLevel != null && compPos != null && compLevel.isLoaded(compPos);
        boolean sameDimension = isSameDimension(playerLevel, compLevel);
        double distanceSqr = sameDimension ? player.distanceToSqr(companion) : -1.0D;

        return evaluateGeometry(
                alive,
                removed,
                ownerChunkLoaded,
                companionChunkLoaded,
                sameDimension,
                distanceSqr,
                activeCharacter);
    }

    public static PresenceCheckResult evaluateGeometry(
            boolean alive,
            boolean removed,
            boolean ownerChunkLoaded,
            boolean companionChunkLoaded,
            boolean sameDimension,
            double distanceSqr,
            PlanningCompanionId activeCharacter) {
        PlanningCompanionId character = activeCharacter == null ? PlanningCompanionId.ARIA : activeCharacter;
        String displayName = character.displayName();
        double distanceBlocks = (sameDimension && Double.isFinite(distanceSqr) && distanceSqr >= 0.0D)
                ? Math.sqrt(distanceSqr)
                : -1.0D;

        if (!alive || removed) {
            return new PresenceCheckResult(
                    false,
                    PresenceStatus.COMPANION_MISSING_OR_DEAD,
                    character,
                    displayName,
                    -1.0D,
                    ERROR_CODE_SEPARATED,
                    displayName + " 当前不在附近或尚未召唤，暂时听不到你说话。你可以按召唤按键或输入 /aria summon 把她叫回来。");
        }
        if (!sameDimension) {
            return new PresenceCheckResult(
                    false,
                    PresenceStatus.WRONG_DIMENSION,
                    character,
                    displayName,
                    -1.0D,
                    ERROR_CODE_SEPARATED,
                    displayName + " 当前不在你所在的维度，暂时听不到你说话。你可以按召唤按键或输入 /aria summon 把她叫回来。");
        }
        if (!ownerChunkLoaded || !companionChunkLoaded) {
            return new PresenceCheckResult(
                    false,
                    PresenceStatus.UNLOADED_CHUNK,
                    character,
                    displayName,
                    distanceBlocks,
                    ERROR_CODE_SEPARATED,
                    displayName + " 所在区块当前未加载，暂时听不到你说话。你可以按召唤按键或输入 /aria summon 把她叫回来。");
        }
        if (!Double.isFinite(distanceSqr) || distanceSqr < 0.0D || distanceSqr > MAX_PRESENCE_DISTANCE_SQR) {
            return new PresenceCheckResult(
                    false,
                    PresenceStatus.TOO_FAR,
                    character,
                    displayName,
                    distanceBlocks,
                    ERROR_CODE_SEPARATED,
                    displayName + " 离得太远了（超过 48 格），暂时听不到你说话。你可以按召唤按键或输入 /aria summon 把她叫回来。");
        }
        return new PresenceCheckResult(
                true,
                PresenceStatus.PRESENT,
                character,
                displayName,
                distanceBlocks,
                "",
                "");
    }

    public static Optional<AriaCompanionEntity> findLoadedCompanion(ServerPlayer player, MinecraftServer server) {
        if (player == null) {
            return Optional.empty();
        }
        MinecraftServer effectiveServer = server != null ? server : safeServer(player);
        Optional<AriaCompanionEntity> candidateOpt = findOwnedCompanionEntity(player, effectiveServer);
        if (candidateOpt.isEmpty()) {
            return Optional.empty();
        }
        AriaCompanionEntity companion = candidateOpt.get();
        if (!companion.isAlive() || companion.isRemoved()) {
            return Optional.empty();
        }
        Level compLevel = companion.level();
        BlockPos compPos = companion.blockPosition();
        if (compLevel == null || compPos == null || !compLevel.isLoaded(compPos)) {
            return Optional.empty();
        }
        return Optional.of(companion);
    }

    private static Optional<AriaCompanionEntity> findOwnedCompanionEntity(
            ServerPlayer player, MinecraftServer server) {
        UUID ownerUuid = player.getUUID();
        if (ownerUuid == null) {
            return Optional.empty();
        }
        UUID canonicalUuid = resolveCanonicalUuid(server, ownerUuid);
        AriaCompanionEntity bestAlive = null;
        AriaCompanionEntity fallbackDeadOrRemoved = null;

        if (server != null) {
            try {
                for (ServerLevel level : server.getAllLevels()) {
                    if (level == null) {
                        continue;
                    }
                    for (Entity entity : level.getAllEntities()) {
                        if (!(entity instanceof AriaCompanionEntity companion)) {
                            continue;
                        }
                        if (!companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                            continue;
                        }
                        if (companion.isAlive() && !companion.isRemoved()) {
                            if (canonicalUuid != null && canonicalUuid.equals(companion.getUUID())) {
                                return Optional.of(companion);
                            }
                            if (bestAlive == null) {
                                bestAlive = companion;
                            }
                        } else if (fallbackDeadOrRemoved == null) {
                            fallbackDeadOrRemoved = companion;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Fall back to player's current level scan below if server level iteration is unavailable.
            }
        }

        if (bestAlive != null) {
            return Optional.of(bestAlive);
        }

        Level playerLevel = player.level();
        if (playerLevel instanceof ServerLevel sl) {
            for (Entity entity : sl.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity companion
                        && companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                    if (companion.isAlive() && !companion.isRemoved()) {
                        if (canonicalUuid != null && canonicalUuid.equals(companion.getUUID())) {
                            return Optional.of(companion);
                        }
                        if (bestAlive == null) {
                            bestAlive = companion;
                        }
                    } else if (fallbackDeadOrRemoved == null) {
                        fallbackDeadOrRemoved = companion;
                    }
                }
            }
        } else if (playerLevel != null) {
            AABB searchBox = new AABB(player.blockPosition()).inflate(256.0D);
            for (Entity entity : playerLevel.getEntities(player, searchBox, e -> e instanceof AriaCompanionEntity)) {
                AriaCompanionEntity companion = (AriaCompanionEntity) entity;
                if (!companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                    continue;
                }
                if (companion.isAlive() && !companion.isRemoved()) {
                    if (canonicalUuid != null && canonicalUuid.equals(companion.getUUID())) {
                        return Optional.of(companion);
                    }
                    if (bestAlive == null) {
                        bestAlive = companion;
                    }
                } else if (fallbackDeadOrRemoved == null) {
                    fallbackDeadOrRemoved = companion;
                }
            }
        }

        if (bestAlive != null) {
            return Optional.of(bestAlive);
        }
        return Optional.ofNullable(fallbackDeadOrRemoved);
    }

    private static PlanningCompanionId resolveActiveCharacter(
            MinecraftServer server, UUID ownerUuid, AriaCompanionEntity companion) {
        if (server != null && ownerUuid != null) {
            try {
                if (server.overworld() != null) {
                    return AriaWorldData.get(server).getActiveCharacter(ownerUuid);
                }
            } catch (Throwable ignored) {
                // Fall back to companion entity metadata in isolated unit tests.
            }
        }
        if (companion != null) {
            return companion.getActiveCharacter();
        }
        return PlanningCompanionId.ARIA;
    }

    private static UUID resolveCanonicalUuid(MinecraftServer server, UUID ownerUuid) {
        if (server == null || ownerUuid == null) {
            return null;
        }
        try {
            if (server.overworld() != null) {
                return AriaWorldData.get(server).getCompanionUuid(ownerUuid).orElse(null);
            }
        } catch (Throwable ignored) {
            // Optional canonical hint only.
        }
        return null;
    }

    private static MinecraftServer safeServer(ServerPlayer player) {
        try {
            Level level = player.level();
            return level == null ? null : level.getServer();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isSameDimension(Level playerLevel, Level compLevel) {
        if (playerLevel == null || compLevel == null) {
            return false;
        }
        if (playerLevel == compLevel) {
            return true;
        }
        return Objects.equals(playerLevel.dimension(), compLevel.dimension());
    }
}
