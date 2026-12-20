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

    public record ResolvedPresence(PresenceCheckResult result, AriaCompanionEntity companion) {}

    private static final class CompanionSearchState {
        AriaCompanionEntity bestAlive;
        AriaCompanionEntity fallbackDeadOrRemoved;

        AriaCompanionEntity consider(Entity entity, UUID ownerUuid, UUID canonicalUuid) {
            if (!(entity instanceof AriaCompanionEntity companion)
                    || !companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                return null;
            }
            if (companion.isAlive() && !companion.isRemoved()) {
                if (canonicalUuid != null && canonicalUuid.equals(companion.getUUID())) {
                    return companion;
                }
                if (bestAlive == null) {
                    bestAlive = companion;
                }
            } else if (fallbackDeadOrRemoved == null) {
                fallbackDeadOrRemoved = companion;
            }
            return null;
        }

        AriaCompanionEntity considerAll(
                Iterable<? extends Entity> entities, UUID ownerUuid, UUID canonicalUuid) {
            if (entities == null) {
                return null;
            }
            for (Entity entity : entities) {
                AriaCompanionEntity canonical = consider(entity, ownerUuid, canonicalUuid);
                if (canonical != null) {
                    return canonical;
                }
            }
            return null;
        }
    }

    private CompanionPresencePolicy() {}

    public static PresenceCheckResult evaluate(ServerPlayer player, MinecraftServer server) {
        return evaluateWithCompanion(player, server).result();
    }

    public static ResolvedPresence evaluateWithCompanion(ServerPlayer player, MinecraftServer server) {
        if (player == null) {
            return new ResolvedPresence(
                    evaluateGeometry(false, true, false, false, false, -1.0D, PlanningCompanionId.ARIA),
                    null);
        }
        MinecraftServer effectiveServer = server != null ? server : safeServer(player);
        Optional<AriaCompanionEntity> companionOpt = findOwnedCompanionEntity(player, effectiveServer);
        PlanningCompanionId activeCharacter = resolveActiveCharacter(
                effectiveServer, player.getUUID(), companionOpt.orElse(null));

        Level playerLevel = player.level();
        BlockPos playerPos = player.blockPosition();
        boolean ownerChunkLoaded = isLoadedInBounds(playerLevel, playerPos);

        if (companionOpt.isEmpty()) {
            return new ResolvedPresence(
                    evaluateGeometry(false, true, ownerChunkLoaded, false, false, -1.0D, activeCharacter),
                    null);
        }

        AriaCompanionEntity companion = companionOpt.get();
        boolean alive = companion.isAlive();
        boolean removed = companion.isRemoved();
        Level compLevel = companion.level();
        BlockPos compPos = companion.blockPosition();
        boolean companionChunkLoaded = isLoadedInBounds(compLevel, compPos);
        boolean sameDimension = isSameDimension(playerLevel, compLevel);
        double distanceSqr = sameDimension ? player.distanceToSqr(companion) : -1.0D;

        PresenceCheckResult result = evaluateGeometry(
                alive,
                removed,
                ownerChunkLoaded,
                companionChunkLoaded,
                sameDimension,
                distanceSqr,
                activeCharacter);
        AriaCompanionEntity resolvedCompanion =
                (alive && !removed && sameDimension && companionChunkLoaded) ? companion : null;
        return new ResolvedPresence(result, resolvedCompanion);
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
        return Optional.ofNullable(evaluateWithCompanion(player, server).companion());
    }

    private static Optional<AriaCompanionEntity> findOwnedCompanionEntity(
            ServerPlayer player, MinecraftServer server) {
        UUID ownerUuid = player.getUUID();
        if (ownerUuid == null) {
            return Optional.empty();
        }
        UUID canonicalUuid = resolveCanonicalUuid(server, ownerUuid);
        CompanionSearchState searchState = new CompanionSearchState();
        Level playerLevel = player.level();

        if (canonicalUuid != null) {
            boolean checkedPlayerLevel = false;
            if (server != null) {
                try {
                    for (ServerLevel level : server.getAllLevels()) {
                        if (level == null) {
                            continue;
                        }
                        if (level == playerLevel) {
                            checkedPlayerLevel = true;
                        }
                        AriaCompanionEntity found =
                                tryCanonicalEntityLookup(level, canonicalUuid, ownerUuid, searchState);
                        if (found != null) {
                            return Optional.of(found);
                        }
                    }
                } catch (Throwable ignored) {
                    // Fall back to player's level lookup/scan below if server level iteration is unavailable.
                }
            }
            if (!checkedPlayerLevel && playerLevel instanceof ServerLevel sl) {
                AriaCompanionEntity found =
                        tryCanonicalEntityLookup(sl, canonicalUuid, ownerUuid, searchState);
                if (found != null) {
                    return Optional.of(found);
                }
            }
        }

        if (server != null) {
            try {
                for (ServerLevel level : server.getAllLevels()) {
                    if (level == null) {
                        continue;
                    }
                    AriaCompanionEntity canonical =
                            searchState.considerAll(level.getAllEntities(), ownerUuid, canonicalUuid);
                    if (canonical != null) {
                        return Optional.of(canonical);
                    }
                }
            } catch (Throwable ignored) {
                // Fall back to player's current level scan below if server level iteration is unavailable.
            }
        }

        if (searchState.bestAlive != null) {
            return Optional.of(searchState.bestAlive);
        }

        if (playerLevel instanceof ServerLevel sl) {
            AriaCompanionEntity canonical =
                    searchState.considerAll(sl.getAllEntities(), ownerUuid, canonicalUuid);
            if (canonical != null) {
                return Optional.of(canonical);
            }
        } else if (playerLevel != null) {
            AABB searchBox = new AABB(player.blockPosition()).inflate(256.0D);
            AriaCompanionEntity canonical = searchState.considerAll(
                    playerLevel.getEntities(player, searchBox, e -> e instanceof AriaCompanionEntity),
                    ownerUuid,
                    canonicalUuid);
            if (canonical != null) {
                return Optional.of(canonical);
            }
        }

        if (searchState.bestAlive != null) {
            return Optional.of(searchState.bestAlive);
        }
        return Optional.ofNullable(searchState.fallbackDeadOrRemoved);
    }

    private static AriaCompanionEntity tryCanonicalEntityLookup(
            ServerLevel level,
            UUID canonicalUuid,
            UUID ownerUuid,
            CompanionSearchState searchState) {
        if (level == null || canonicalUuid == null) {
            return null;
        }
        try {
            Entity entity = level.getEntity(canonicalUuid);
            if (entity instanceof AriaCompanionEntity companion
                    && companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                if (companion.isAlive() && !companion.isRemoved()) {
                    return companion;
                }
                if (searchState.fallbackDeadOrRemoved == null) {
                    searchState.fallbackDeadOrRemoved = companion;
                }
            }
        } catch (Throwable ignored) {
            // Isolated unit-test levels may lack full server entity-manager internals.
        }
        return null;
    }

    private static boolean isLoadedInBounds(Level level, BlockPos pos) {
        return level != null && pos != null && level.isInWorldBounds(pos) && level.isLoaded(pos);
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
