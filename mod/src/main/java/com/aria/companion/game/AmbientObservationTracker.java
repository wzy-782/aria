package com.aria.companion.game;

import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Pure event-driven local deduplication, rate-limiting, and privacy-safe summary builder for
 * lightweight companion ambient observations.
 *
 * <p>Never emits reactions on routine item pickups, idle ticks, unopened loot containers,
 * excluded companion/player entities, or unloaded chunks, and never embeds coordinates, player
 * names, raw NBT, chat text, save/world IDs, or full inventories into {@code factSummary}.
 */
public final class AmbientObservationTracker {
    public static final long DEFAULT_MIN_EMIT_INTERVAL_MS = 5_000L;
    public static final long DEFAULT_DEDUP_COOLDOWN_MS = 180_000L;
    public static final int DEFAULT_MAX_EVENTS_PER_HOUR = 24;
    public static final int MAX_TRACKED_PLAYERS = 64;
    public static final int MAX_DEDUP_KEYS_PER_PLAYER = 256;
    public static final double MAX_BLOCK_AMBIENT_DISTANCE_SQR = 16.0D * 16.0D;
    public static final double MAX_ENTITY_AMBIENT_DISTANCE_SQR = 32.0D * 32.0D;

    private static final long ONE_HOUR_MS = 3_600_000L;

    private final LongSupplier clockMillis;
    private final long minEmitIntervalMs;
    private final long dedupCooldownMs;
    private final int maxEventsPerHour;
    private final ConcurrentHashMap<UUID, PlayerAmbientState> playerStates = new ConcurrentHashMap<>();

    private static final class PlayerAmbientState {
        boolean baselineInitialized = false;
        String lastDimension = "";
        String lastBiome = "";
        long lastEmitAtMs = Long.MIN_VALUE;
        long lastAccessedAtMs = 0L;
        final ArrayDeque<Long> hourlyEmitTimestamps = new ArrayDeque<>();
        final LinkedHashMap<String, Long> dedupKeyLastSeenMs =
                new LinkedHashMap<>(32, 0.75F, true);
        boolean inCombat = false;
        String lastCombatTargetId = "";
        String lastCombatTargetDisplayName = "";
        double lastCombatX = 0.0D;
        double lastCombatY = 0.0D;
        double lastCombatZ = 0.0D;
        boolean hasCombatPos = false;
    }

    public AmbientObservationTracker() {
        this(
                System::currentTimeMillis,
                DEFAULT_MIN_EMIT_INTERVAL_MS,
                DEFAULT_DEDUP_COOLDOWN_MS,
                DEFAULT_MAX_EVENTS_PER_HOUR);
    }

    public AmbientObservationTracker(LongSupplier clockMillis) {
        this(
                clockMillis,
                DEFAULT_MIN_EMIT_INTERVAL_MS,
                DEFAULT_DEDUP_COOLDOWN_MS,
                DEFAULT_MAX_EVENTS_PER_HOUR);
    }

    public AmbientObservationTracker(
            LongSupplier clockMillis, long minEmitIntervalMs, long dedupCooldownMs) {
        this(clockMillis, minEmitIntervalMs, dedupCooldownMs, DEFAULT_MAX_EVENTS_PER_HOUR);
    }

    public AmbientObservationTracker(
            LongSupplier clockMillis,
            long minEmitIntervalMs,
            long dedupCooldownMs,
            int maxEventsPerHour) {
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        this.minEmitIntervalMs = Math.max(0L, minEmitIntervalMs);
        this.dedupCooldownMs = Math.max(0L, dedupCooldownMs);
        this.maxEventsPerHour = Math.max(1, maxEventsPerHour);
    }

    public void onPlayerLoggedOut(UUID playerUuid) {
        clearPlayer(playerUuid);
    }

    public void clearPlayer(UUID playerUuid) {
        if (playerUuid != null) {
            playerStates.remove(playerUuid);
        }
    }

    public void clearAll() {
        playerStates.clear();
    }

    /**
     * Records the player's initial dimension and loaded biome at login without emitting any
     * ambient reaction (prevents startup/login bursts).
     */
    public void recordLoginBaseline(ServerPlayer player) {
        if (player == null || player.isRemoved()) {
            return;
        }
        Level level = player.level();
        BlockPos pos = player.blockPosition();
        String dim = resolveDimensionId(level);
        String biome = (level != null && pos != null && level.isInWorldBounds(pos) && level.isLoaded(pos))
                ? resolveLoadedBiomeId(level, pos)
                : "";
        recordLoginBaseline(player.getUUID(), dim, biome);
    }

    public void recordLoginBaseline(UUID playerUuid, String dimensionId, String biomeId) {
        if (playerUuid == null) {
            return;
        }
        long nowMs = safeNowMs();
        String dim = normalizeToken(dimensionId);
        String biome = normalizeToken(biomeId);
        PlayerAmbientState state = stateFor(playerUuid, nowMs);
        synchronized (state) {
            state.baselineInitialized = true;
            state.lastDimension = dim;
            state.lastBiome = biome;
            state.lastAccessedAtMs = nowMs;
            if (!dim.isEmpty()) {
                recordDedupKey(state, "dim|" + dim, nowMs);
                if (!biome.isEmpty()) {
                    recordDedupKey(state, "biome|" + dim + "|" + biome, nowMs);
                }
            }
        }
    }

    /**
     * Evaluates an event-driven location/dimension/biome transition after the login baseline has
     * been established. Returns empty if still on login baseline, inside an unloaded chunk,
     * unchanged, rate-limited, or deduplicated.
     */
    public Optional<AmbientReactionRequest> onLocationTransition(
            ServerPlayer player,
            SessionContext session,
            AriaCompanionEntity companionOrNull) {
        if (!isEligiblePlayerAndSession(player, session)) {
            return Optional.empty();
        }
        Level level = player.level();
        BlockPos pos = player.blockPosition();
        if (level == null || pos == null || !level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return Optional.empty();
        }
        if (!isCompanionEligibleForAmbient(player, companionOrNull, false)) {
            return Optional.empty();
        }

        String dim = resolveDimensionId(level);
        String biome = resolveLoadedBiomeId(level, pos);
        if (dim.isEmpty() && biome.isEmpty()) {
            return Optional.empty();
        }

        long nowMs = safeNowMs();
        PlayerAmbientState state = stateFor(player.getUUID(), nowMs);
        synchronized (state) {
            state.lastAccessedAtMs = nowMs;
            if (!state.baselineInitialized) {
                state.baselineInitialized = true;
                state.lastDimension = dim;
                state.lastBiome = biome;
                if (!dim.isEmpty()) {
                    recordDedupKey(state, "dim|" + dim, nowMs);
                    if (!biome.isEmpty()) {
                        recordDedupKey(state, "biome|" + dim + "|" + biome, nowMs);
                    }
                }
                return Optional.empty();
            }

            boolean dimChanged = !dim.isEmpty()
                    && !state.lastDimension.isEmpty()
                    && !dim.equals(state.lastDimension);
            boolean biomeChanged = !biome.isEmpty()
                    && !state.lastBiome.isEmpty()
                    && !biome.equals(state.lastBiome);

            if (!dim.isEmpty()) {
                state.lastDimension = dim;
            }
            if (!biome.isEmpty()) {
                state.lastBiome = biome;
            }

            if (!dimChanged && !biomeChanged) {
                return Optional.empty();
            }

            String dedupKey = dimChanged ? ("dim|" + dim) : ("biome|" + dim + "|" + biome);
            if (!tryAcquireEmitSlot(state, dedupKey, nowMs)) {
                return Optional.empty();
            }

            String targetId = dimChanged ? dim : biome;
            String displayName = resolveRegionDisplayName(dimChanged ? "dimension" : "biome", targetId);
            String factSummary = dimChanged
                    ? "玩家进入了新的维度：「" + displayName + "」。"
                    : "玩家进入了新的群系：「" + displayName + "」。";
            return Optional.of(buildRequest(
                    session,
                    player,
                    level,
                    companionOrNull,
                    PendingCompanionObservation.CATEGORY_BIOME_OR_DIMENSION,
                    factSummary,
                    displayName,
                    ""));
        }
    }

    /**
     * Evaluates a player break or right-click interaction with a block at {@code pos}. Emits at
     * most once per unfamiliar non-minecraft/non-aria modded block when loaded and non-unopened-loot.
     */
    public Optional<AmbientReactionRequest> onBlockBreakOrInteract(
            ServerPlayer player,
            SessionContext session,
            Level level,
            BlockPos pos,
            AriaCompanionEntity companionOrNull,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (!isEligiblePlayerAndSession(player, session) || level == null || pos == null) {
            return Optional.empty();
        }
        if (player.level() != level || !level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return Optional.empty();
        }
        if (!isCompanionEligibleForAmbient(player, companionOrNull, false)) {
            return Optional.empty();
        }

        double tx = pos.getX() + 0.5D;
        double ty = pos.getY() + 0.5D;
        double tz = pos.getZ() + 0.5D;
        if (player.distanceToSqr(tx, ty, tz) > MAX_BLOCK_AMBIENT_DISTANCE_SQR) {
            return Optional.empty();
        }

        BlockState blockState = level.getBlockState(pos);
        if (blockState == null || blockState.isAir()) {
            return Optional.empty();
        }
        BlockEntity be = blockState.hasBlockEntity() ? level.getBlockEntity(pos) : null;
        if (SnapshotCapture.isUnopenedLootContainer(be)) {
            return Optional.empty();
        }

        // Ensure the ray to the interacted block does not cross an unloaded chunk boundary.
        Vec3 eyePos = player.getEyePosition();
        if (eyePos != null) {
            boolean[] hitUnloaded = new boolean[] {false};
            GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                    level, player, eyePos, new Vec3(tx, ty, tz), hitUnloaded);
            if (hitUnloaded[0]) {
                return Optional.empty();
            }
        }

        GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                resolveEffectiveLookup(ownershipLookup, knowledgePort);
        PerceivedObjectSnapshot snap =
                GenericObjectPerceptionCapture.captureTargetedBlock(level, pos, effectiveLookup);
        if (snap == null
                || !snap.isValidTarget()
                || snap.unknownFields().contains("unopened_loot_container_restricted")) {
            return Optional.empty();
        }
        if (!isUnfamiliarModdedNamespace(snap.namespace(), snap.ownership())) {
            return Optional.empty();
        }

        long nowMs = safeNowMs();
        PlayerAmbientState state = stateFor(player.getUUID(), nowMs);
        synchronized (state) {
            state.lastAccessedAtMs = nowMs;
            String dedupKey = "block|" + snap.registryId();
            if (!tryAcquireEmitSlot(state, dedupKey, nowMs)) {
                return Optional.empty();
            }

            Entity viewer = companionOrNull != null ? companionOrNull : player;
            String direction = computeRelativeDirection(viewer, tx, ty, tz);
            String displayName = safeTargetDisplayName(snap);
            String factSummary = buildBlockFactSummary(snap, displayName, direction);
            AmbientReactionRequest req = buildRequest(
                    session,
                    player,
                    level,
                    companionOrNull,
                    PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                    factSummary,
                    displayName,
                    direction).withTarget(snap.registryId(), tx, ty, tz);
            return Optional.of(req);
        }
    }

    /**
     * Evaluates an unfamiliar or threatening mob engagement event. Strictly enforces exclusion of
     * companion/player entities, loaded-chunk bounds, and block LOS.
     */
    public Optional<AmbientReactionRequest> onEntityEngaged(
            ServerPlayer player,
            SessionContext session,
            Entity targetEntity,
            AriaCompanionEntity companionOrNull,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (!isEligiblePlayerAndSession(player, session) || targetEntity == null) {
            return Optional.empty();
        }
        if (!targetEntity.isAlive()
                || targetEntity.isRemoved()
                || targetEntity.isSpectator()
                || TargetEntityExclusion.isExcludedEntity(targetEntity)) {
            return Optional.empty();
        }
        Level level = player.level();
        if (level == null || targetEntity.level() != level) {
            return Optional.empty();
        }
        BlockPos playerPos = player.blockPosition();
        BlockPos targetPos = targetEntity.blockPosition();
        if (playerPos == null
                || targetPos == null
                || !level.isInWorldBounds(playerPos)
                || !level.isLoaded(playerPos)
                || !level.isInWorldBounds(targetPos)
                || !level.isLoaded(targetPos)) {
            return Optional.empty();
        }
        if (!isCompanionEligibleForAmbient(player, companionOrNull, true)) {
            return Optional.empty();
        }
        if (player.distanceToSqr(targetEntity) > MAX_ENTITY_AMBIENT_DISTANCE_SQR) {
            return Optional.empty();
        }

        if (!hasEntityBlockLineOfSight(level, player, targetEntity)) {
            return Optional.empty();
        }

        GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                resolveEffectiveLookup(ownershipLookup, knowledgePort);
        PerceivedObjectSnapshot snap =
                GenericObjectPerceptionCapture.captureTargetedEntity(targetEntity, effectiveLookup);
        if (snap == null
                || !snap.isValidTarget()
                || TargetEntityExclusion.isExcludedEntityId(snap.registryId(), true)) {
            return Optional.empty();
        }

        boolean unfamiliarModded = isUnfamiliarModdedNamespace(snap.namespace(), snap.ownership());
        boolean threatening = isThreateningAggression(snap.behaviorOrAggressionState());
        if (!unfamiliarModded && !threatening) {
            return Optional.empty();
        }

        long nowMs = safeNowMs();
        PlayerAmbientState state = stateFor(player.getUUID(), nowMs);
        synchronized (state) {
            state.lastAccessedAtMs = nowMs;
            String displayName = safeTargetDisplayName(snap);
            state.inCombat = true;
            state.lastCombatTargetId = snap.registryId();
            state.lastCombatTargetDisplayName = displayName;
            state.lastCombatX = targetEntity.getX();
            state.lastCombatY = targetEntity.getEyeY();
            state.lastCombatZ = targetEntity.getZ();
            state.hasCombatPos = Double.isFinite(state.lastCombatX)
                    && Double.isFinite(state.lastCombatY)
                    && Double.isFinite(state.lastCombatZ);

            String dedupKey = "entity|" + snap.registryId();
            if (!tryAcquireEmitSlot(state, dedupKey, nowMs)) {
                return Optional.empty();
            }

            Entity viewer = companionOrNull != null ? companionOrNull : player;
            double tx = targetEntity.getX();
            double ty = targetEntity.getEyeY();
            double tz = targetEntity.getZ();
            String direction = computeRelativeDirection(viewer, tx, ty, tz);
            String factSummary = buildEntityFactSummary(snap, displayName, direction, unfamiliarModded);
            AmbientReactionRequest req = buildRequest(
                    session,
                    player,
                    level,
                    companionOrNull,
                    PendingCompanionObservation.CATEGORY_UNFAMILIAR_ENTITY,
                    factSummary,
                    displayName,
                    direction).withTarget(snap.registryId(), tx, ty, tz);
            return Optional.of(req);
        }
    }

    /**
     * Records active combat engagement metadata so a later post-combat aftermath transition can
     * reference the canonical target safely.
     */
    public void recordCombatEngaged(
            UUID playerUuid,
            Entity targetEntityOrNull,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (playerUuid == null) {
            return;
        }
        long nowMs = safeNowMs();
        PlayerAmbientState state = stateFor(playerUuid, nowMs);
        synchronized (state) {
            state.inCombat = true;
            state.lastAccessedAtMs = nowMs;
            if (targetEntityOrNull != null && !TargetEntityExclusion.isExcludedEntity(targetEntityOrNull)) {
                PerceivedObjectSnapshot snap = GenericObjectPerceptionCapture.captureTargetedEntity(
                        targetEntityOrNull,
                        ownershipLookup != null
                                ? ownershipLookup
                                : GenericObjectPerceptionCapture.defaultOwnershipLookup());
                if (snap != null && snap.isValidTarget()) {
                    state.lastCombatTargetId = snap.registryId();
                    state.lastCombatTargetDisplayName = safeTargetDisplayName(snap);
                    state.lastCombatX = targetEntityOrNull.getX();
                    state.lastCombatY = targetEntityOrNull.getEyeY();
                    state.lastCombatZ = targetEntityOrNull.getZ();
                    state.hasCombatPos = Double.isFinite(state.lastCombatX)
                            && Double.isFinite(state.lastCombatY)
                            && Double.isFinite(state.lastCombatZ);
                }
            }
        }
    }

    /**
     * Observes companion combat state transitions ({@code inCombat -> !isBusyInCombat()}) and emits
     * a single {@link PendingCompanionObservation#CATEGORY_COMBAT_AFTERMATH} reaction when combat
     * settles. Returns empty immediately when idle.
     */
    public Optional<AmbientReactionRequest> onCompanionCombatState(
            ServerPlayer player,
            SessionContext session,
            AriaCompanionEntity companion,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (!isEligiblePlayerAndSession(player, session) || companion == null) {
            return Optional.empty();
        }
        if (!isCompanionEligibleForAmbient(player, companion, true)) {
            return Optional.empty();
        }

        boolean nowBusy = companion.isBusyInCombat();
        long nowMs = safeNowMs();
        PlayerAmbientState state = stateFor(player.getUUID(), nowMs);
        synchronized (state) {
            state.lastAccessedAtMs = nowMs;
            if (!state.inCombat && !nowBusy) {
                return Optional.empty();
            }
            if (nowBusy) {
                state.inCombat = true;
                LivingEntity activeTarget = companion.getTarget();
                if (activeTarget != null
                        && activeTarget.isAlive()
                        && !activeTarget.isRemoved()
                        && !TargetEntityExclusion.isExcludedEntity(activeTarget)
                        && activeTarget.level() == player.level()
                        && activeTarget.blockPosition() != null
                        && player.level().isLoaded(activeTarget.blockPosition())) {
                    GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                            resolveEffectiveLookup(ownershipLookup, knowledgePort);
                    PerceivedObjectSnapshot snap =
                            GenericObjectPerceptionCapture.captureTargetedEntity(activeTarget, effectiveLookup);
                    if (snap != null && snap.isValidTarget()) {
                        state.lastCombatTargetId = snap.registryId();
                        state.lastCombatTargetDisplayName = safeTargetDisplayName(snap);
                        state.lastCombatX = activeTarget.getX();
                        state.lastCombatY = activeTarget.getEyeY();
                        state.lastCombatZ = activeTarget.getZ();
                        state.hasCombatPos = true;
                    }
                }
                return Optional.empty();
            }

            return emitCombatAftermathLocked(
                    state, player, session, companion, null, knowledgePort, ownershipLookup, nowMs);
        }
    }

    /**
     * Explicitly completes an active combat transition into post-combat aftermath when the
     * companion is no longer busy in combat.
     */
    public Optional<AmbientReactionRequest> onCombatAftermath(
            ServerPlayer player,
            SessionContext session,
            AriaCompanionEntity companionOrNull,
            Entity defeatedOrLastEntityOrNull,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup) {
        if (!isEligiblePlayerAndSession(player, session)) {
            return Optional.empty();
        }
        if (!isCompanionEligibleForAmbient(player, companionOrNull, false)) {
            return Optional.empty();
        }
        long nowMs = safeNowMs();
        PlayerAmbientState state = stateFor(player.getUUID(), nowMs);
        synchronized (state) {
            state.lastAccessedAtMs = nowMs;
            if (!state.inCombat && defeatedOrLastEntityOrNull == null) {
                return Optional.empty();
            }
            return emitCombatAftermathLocked(
                    state,
                    player,
                    session,
                    companionOrNull,
                    defeatedOrLastEntityOrNull,
                    knowledgePort,
                    ownershipLookup,
                    nowMs);
        }
    }

    /**
     * Computes a concise Simplified Chinese relative direction from {@code viewer}'s facing yaw to
     * world position {@code (tx, ty, tz)}.
     */
    public static String computeRelativeDirection(Entity viewer, double tx, double ty, double tz) {
        if (viewer == null || !Double.isFinite(tx) || !Double.isFinite(ty) || !Double.isFinite(tz)) {
            return "";
        }
        Vec3 origin = viewer.getEyePosition();
        if (origin == null) {
            origin = viewer.position();
        }
        if (origin == null) {
            return "";
        }
        double dx = tx - origin.x;
        double dy = ty - origin.y;
        double dz = tz - origin.z;
        double horizDistSqr = dx * dx + dz * dz;
        if (horizDistSqr < 0.25D) {
            if (dy > 1.5D) {
                return "上方";
            }
            if (dy < -1.5D) {
                return "下方";
            }
            return "前方";
        }

        double yawRad = Math.toRadians(viewer.getYRot());
        double fx = -Math.sin(yawRad);
        double fz = Math.cos(yawRad);
        double rx = -fz;
        double rz = fx;

        double horizDist = Math.sqrt(horizDistSqr);
        double hx = dx / horizDist;
        double hz = dz / horizDist;

        double forwardDot = hx * fx + hz * fz;
        double rightDot = hx * rx + hz * rz;
        double angleDeg = Math.toDegrees(Math.atan2(rightDot, forwardDot));

        String sector;
        if (angleDeg >= -22.5D && angleDeg <= 22.5D) {
            sector = "前方";
        } else if (angleDeg > 22.5D && angleDeg <= 67.5D) {
            sector = "右前方";
        } else if (angleDeg > 67.5D && angleDeg <= 112.5D) {
            sector = "右侧";
        } else if (angleDeg > 112.5D && angleDeg <= 157.5D) {
            sector = "右后方";
        } else if (angleDeg < -22.5D && angleDeg >= -67.5D) {
            sector = "左前方";
        } else if (angleDeg < -67.5D && angleDeg >= -112.5D) {
            sector = "左侧";
        } else if (angleDeg < -112.5D && angleDeg >= -157.5D) {
            sector = "左后方";
        } else {
            sector = "后方";
        }

        if (dy > 2.5D && dy > horizDist * 0.7D) {
            return sector + "高处";
        }
        if (dy < -2.5D && -dy > horizDist * 0.7D) {
            return sector + "低处";
        }
        return sector;
    }

    private Optional<AmbientReactionRequest> emitCombatAftermathLocked(
            PlayerAmbientState state,
            ServerPlayer player,
            SessionContext session,
            AriaCompanionEntity companionOrNull,
            Entity defeatedOrLastEntityOrNull,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup,
            long nowMs) {
        state.inCombat = false;
        if (defeatedOrLastEntityOrNull != null
                && !TargetEntityExclusion.isExcludedEntity(defeatedOrLastEntityOrNull)) {
            GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                    resolveEffectiveLookup(ownershipLookup, knowledgePort);
            PerceivedObjectSnapshot snap = GenericObjectPerceptionCapture.captureTargetedEntity(
                    defeatedOrLastEntityOrNull, effectiveLookup);
            if (snap != null && snap.isValidTarget()) {
                state.lastCombatTargetId = snap.registryId();
                state.lastCombatTargetDisplayName = safeTargetDisplayName(snap);
                state.lastCombatX = defeatedOrLastEntityOrNull.getX();
                state.lastCombatY = defeatedOrLastEntityOrNull.getEyeY();
                state.lastCombatZ = defeatedOrLastEntityOrNull.getZ();
                state.hasCombatPos = Double.isFinite(state.lastCombatX)
                        && Double.isFinite(state.lastCombatY)
                        && Double.isFinite(state.lastCombatZ);
            }
        }

        String targetId = state.lastCombatTargetId;
        String displayName = state.lastCombatTargetDisplayName;
        double tx = state.lastCombatX;
        double ty = state.lastCombatY;
        double tz = state.lastCombatZ;
        boolean hasPos = state.hasCombatPos && !targetId.isEmpty();

        state.lastCombatTargetId = "";
        state.lastCombatTargetDisplayName = "";
        state.hasCombatPos = false;

        String dedupKey = targetId.isEmpty() ? "aftermath|combat" : ("aftermath|" + targetId);
        if (!tryAcquireEmitSlot(state, dedupKey, nowMs)) {
            return Optional.empty();
        }

        Entity viewer = companionOrNull != null ? companionOrNull : player;
        String direction = hasPos ? computeRelativeDirection(viewer, tx, ty, tz) : "";
        String factSummary = buildAftermathFactSummary(displayName, resolvePlayerHealthRatio(player));
        AmbientReactionRequest req = buildRequest(
                session,
                player,
                player.level(),
                companionOrNull,
                PendingCompanionObservation.CATEGORY_COMBAT_AFTERMATH,
                factSummary,
                displayName,
                direction);
        if (hasPos) {
            req = req.withTarget(targetId, tx, ty, tz);
        }
        return Optional.of(req);
    }

    private boolean tryAcquireEmitSlot(PlayerAmbientState state, String dedupKey, long nowMs) {
        if (state.lastEmitAtMs != Long.MIN_VALUE
                && minEmitIntervalMs > 0L
                && (nowMs - state.lastEmitAtMs) < minEmitIntervalMs) {
            return false;
        }
        pruneHourlyTimestamps(state, nowMs);
        if (state.hourlyEmitTimestamps.size() >= maxEventsPerHour) {
            return false;
        }
        if (dedupKey != null && !dedupKey.isEmpty()) {
            Long lastSeen = state.dedupKeyLastSeenMs.get(dedupKey);
            if (lastSeen != null && (dedupCooldownMs == 0L || (nowMs - lastSeen) < dedupCooldownMs)) {
                return false;
            }
        }
        state.lastEmitAtMs = nowMs;
        state.hourlyEmitTimestamps.addLast(nowMs);
        if (dedupKey != null && !dedupKey.isEmpty()) {
            recordDedupKey(state, dedupKey, nowMs);
        }
        return true;
    }

    private void recordDedupKey(PlayerAmbientState state, String dedupKey, long nowMs) {
        state.dedupKeyLastSeenMs.put(dedupKey, nowMs);
        while (state.dedupKeyLastSeenMs.size() > MAX_DEDUP_KEYS_PER_PLAYER) {
            Iterator<String> it = state.dedupKeyLastSeenMs.keySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
    }

    private void pruneHourlyTimestamps(PlayerAmbientState state, long nowMs) {
        while (!state.hourlyEmitTimestamps.isEmpty()) {
            Long oldest = state.hourlyEmitTimestamps.peekFirst();
            if (oldest == null || (nowMs - oldest) >= ONE_HOUR_MS) {
                state.hourlyEmitTimestamps.pollFirst();
            } else {
                break;
            }
        }
    }

    private PlayerAmbientState stateFor(UUID playerUuid, long nowMs) {
        PlayerAmbientState existing = playerStates.get(playerUuid);
        if (existing != null) {
            return existing;
        }
        if (playerStates.size() >= MAX_TRACKED_PLAYERS) {
            evictOldestPlayerState();
        }
        PlayerAmbientState created = new PlayerAmbientState();
        created.lastAccessedAtMs = nowMs;
        PlayerAmbientState raced = playerStates.putIfAbsent(playerUuid, created);
        return raced != null ? raced : created;
    }

    private void evictOldestPlayerState() {
        UUID oldestUuid = null;
        long oldestTime = Long.MAX_VALUE;
        for (Map.Entry<UUID, PlayerAmbientState> entry : playerStates.entrySet()) {
            long accessed = entry.getValue().lastAccessedAtMs;
            if (accessed < oldestTime) {
                oldestTime = accessed;
                oldestUuid = entry.getKey();
            }
        }
        if (oldestUuid != null) {
            playerStates.remove(oldestUuid);
        }
    }

    private long safeNowMs() {
        long now = clockMillis.getAsLong();
        return now > 0L ? now : 1L;
    }

    private static boolean isEligiblePlayerAndSession(ServerPlayer player, SessionContext session) {
        return player != null
                && !player.isRemoved()
                && !player.isSpectator()
                && session != null
                && session.saveId() != null
                && !session.saveId().isBlank()
                && session.playerUuid() != null
                && !session.playerUuid().isBlank();
    }

    private static boolean isCompanionEligibleForAmbient(
            ServerPlayer player, AriaCompanionEntity companionOrNull, boolean allowBusyInCombat) {
        if (companionOrNull == null) {
            return true;
        }
        if (!companionOrNull.isAlive() || companionOrNull.isRemoved()) {
            return false;
        }
        Level compLevel = companionOrNull.level();
        BlockPos compPos = companionOrNull.blockPosition();
        if (compLevel == null
                || compPos == null
                || compLevel != player.level()
                || !compLevel.isLoaded(compPos)) {
            return false;
        }
        if (player.distanceToSqr(companionOrNull) > CompanionPresencePolicy.MAX_PRESENCE_DISTANCE_SQR) {
            return false;
        }
        return allowBusyInCombat || !companionOrNull.isBusyInCombat();
    }

    private static boolean hasEntityBlockLineOfSight(
            Level level, ServerPlayer player, Entity targetEntity) {
        Vec3 eyePos = player.getEyePosition();
        Vec3 targetEye = targetEntity.getEyePosition();
        if (eyePos == null || targetEye == null) {
            return false;
        }
        AABB box = targetEntity.getBoundingBox();
        double entryDistSqr = box != null && box.contains(eyePos)
                ? 0.0D
                : (box != null
                        ? box.inflate(Math.max(0.0F, targetEntity.getPickRadius()))
                                .clip(eyePos, targetEye)
                                .map(eyePos::distanceToSqr)
                                .orElse(eyePos.distanceToSqr(targetEye))
                        : eyePos.distanceToSqr(targetEye));

        boolean[] hitUnloaded = new boolean[] {false};
        BlockHitResult blockHit = GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                level, player, eyePos, targetEye, hitUnloaded);
        if (hitUnloaded[0]) {
            return false;
        }
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            return blockHit.getLocation().distanceToSqr(eyePos) >= entryDistSqr;
        }
        return true;
    }

    private static GenericObjectPerceptionCapture.OwnershipLookup resolveEffectiveLookup(
            GenericObjectPerceptionCapture.OwnershipLookup explicitLookup,
            ModpackKnowledgePort knowledgePort) {
        if (explicitLookup != null) {
            return explicitLookup;
        }
        return SnapshotCapture.resolveTurnOwnershipLookup(knowledgePort);
    }

    private static boolean isUnfamiliarModdedNamespace(
            String namespace, ModOwnershipResolution ownership) {
        String ns = namespace == null ? "" : namespace.trim().toLowerCase(Locale.ROOT);
        if (ns.isEmpty() || "minecraft".equals(ns) || "aria".equals(ns)) {
            return false;
        }
        if (ownership != null) {
            String modId = ownership.modId() == null ? "" : ownership.modId().trim().toLowerCase(Locale.ROOT);
            if ("minecraft".equals(modId) || "aria".equals(modId)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isThreateningAggression(String aggressionState) {
        return PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE.equals(aggressionState)
                || PerceivedObjectSnapshot.AGGRESSION_ANGRY_NEUTRAL.equals(aggressionState)
                || PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE.equals(aggressionState);
    }

    private static AmbientReactionRequest buildRequest(
            SessionContext session,
            ServerPlayer player,
            Level level,
            AriaCompanionEntity companionOrNull,
            String eventCategory,
            String factSummary,
            String targetDisplayName,
            String relativeDirection) {
        String companionId = resolveCompanionId(session, player, companionOrNull);
        CompanionMood currentMood = companionOrNull != null
                ? CompanionMood.fromId(companionOrNull.getActiveMoodId())
                : CompanionMood.CALM;
        String dimension = resolveDimensionId(level);
        String timeOfDay = resolveTimeOfDay(level);
        double healthRatio = resolvePlayerHealthRatio(player);
        return new AmbientReactionRequest(
                session,
                companionId,
                currentMood,
                eventCategory,
                factSummary,
                targetDisplayName,
                relativeDirection,
                dimension,
                timeOfDay,
                healthRatio,
                List.of());
    }

    private static String resolveCompanionId(
            SessionContext session, ServerPlayer player, AriaCompanionEntity companionOrNull) {
        if (companionOrNull != null) {
            return companionOrNull.getActiveCharacter().id();
        }
        if (player != null) {
            MinecraftServer server = null;
            try {
                server = player.level() == null ? null : player.level().getServer();
                if (server != null && server.overworld() != null) {
                    return AriaWorldData.get(server).getActiveCharacter(player.getUUID()).id();
                }
            } catch (Throwable ignored) {
                // Fall back to ActiveCompanionRegistry below.
            }
        }
        PlanningCompanionId active = ActiveCompanionRegistry.resolve(session);
        return active == null ? PlanningCompanionId.ARIA.id() : active.id();
    }

    private static String buildBlockFactSummary(
            PerceivedObjectSnapshot snap, String displayName, String direction) {
        StringBuilder sb = new StringBuilder();
        sb.append("发现未见过的模组方块");
        if (!direction.isEmpty()) {
            sb.append("（").append(direction).append("）");
        }
        sb.append("：「").append(displayName).append("」");
        String modLabel = resolveSafeModLabel(snap);
        if (!modLabel.isEmpty()) {
            sb.append("，来源 ").append(modLabel);
        }
        String hint = snap.interactionHint();
        if (hint != null && !hint.isBlank()) {
            if (hint.contains("container") || hint.contains("item_handler")) {
                sb.append("，具备容器/物品交互接口");
            } else if (hint.contains("menu_provider") || hint.contains("block_entity")) {
                sb.append("，具备可交互方块实体功能");
            }
        }
        sb.append("。");
        return SnapshotCapture.sanitizeUntrustedInline(sb.toString(), 320);
    }

    private static String buildEntityFactSummary(
            PerceivedObjectSnapshot snap,
            String displayName,
            String direction,
            boolean unfamiliarModded) {
        StringBuilder sb = new StringBuilder();
        sb.append(unfamiliarModded ? "遭遇陌生模组生物" : "附近出现威胁生物");
        if (!direction.isEmpty()) {
            sb.append("（").append(direction).append("）");
        }
        sb.append("：「").append(displayName).append("」");
        String modLabel = resolveSafeModLabel(snap);
        if (unfamiliarModded && !modLabel.isEmpty()) {
            sb.append("，来源 ").append(modLabel);
        }
        String agg = snap.behaviorOrAggressionState();
        if (PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE.equals(agg)) {
            sb.append("，当前处于主动攻击状态");
        } else if (PerceivedObjectSnapshot.AGGRESSION_ANGRY_NEUTRAL.equals(agg)) {
            sb.append("，当前处于被激怒状态");
        } else if (PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE.equals(agg)) {
            sb.append("，属于敌对类型");
        }
        sb.append("。");
        return SnapshotCapture.sanitizeUntrustedInline(sb.toString(), 320);
    }

    private static String buildAftermathFactSummary(String displayName, double healthRatio) {
        StringBuilder sb = new StringBuilder();
        if (displayName != null && !displayName.isBlank()) {
            sb.append("与「").append(displayName).append("」的战斗刚告一段落");
        } else {
            sb.append("刚刚的战斗告一段落");
        }
        if (healthRatio >= 0.0D && healthRatio <= 0.45D) {
            sb.append("，玩家当前生命偏低，周围暂时恢复平静。");
        } else {
            sb.append("，周围暂时恢复平静。");
        }
        return SnapshotCapture.sanitizeUntrustedInline(sb.toString(), 320);
    }

    private static String resolveSafeModLabel(PerceivedObjectSnapshot snap) {
        ModOwnershipResolution owner = snap.ownership();
        if (owner != null) {
            if (owner.confidence() == OwnershipConfidence.CONFIRMED
                    && owner.modName() != null
                    && !owner.modName().isBlank()) {
                return SnapshotCapture.sanitizeUntrustedInline(owner.modName(), 48);
            }
            if (owner.modId() != null && !owner.modId().isBlank()) {
                return SnapshotCapture.sanitizeUntrustedInline(owner.modId(), 48);
            }
        }
        return SnapshotCapture.sanitizeUntrustedInline(snap.namespace(), 48);
    }

    private static String safeTargetDisplayName(PerceivedObjectSnapshot snap) {
        String raw = (snap.displayName() != null && !snap.displayName().isBlank())
                ? snap.displayName()
                : snap.registryId();
        return SnapshotCapture.sanitizeUntrustedInline(raw, 96);
    }

    private static String resolveRegionDisplayName(String prefix, String registryId) {
        if (registryId == null || registryId.isBlank()) {
            return "";
        }
        int colon = registryId.indexOf(':');
        String ns = colon > 0 ? registryId.substring(0, colon) : "minecraft";
        String path = colon > 0 ? registryId.substring(colon + 1) : registryId;
        int slash = path.lastIndexOf('/');
        String leaf = slash >= 0 ? path.substring(slash + 1) : path;
        String fallback = leaf.replace('_', ' ');
        try {
            String key = prefix + "." + ns + "." + path.replace('/', '.');
            String translated = Component.translatableWithFallback(key, fallback).getString();
            String clean = SnapshotCapture.sanitizeUntrustedInline(translated, 96);
            return clean.isEmpty() ? SnapshotCapture.sanitizeUntrustedInline(fallback, 96) : clean;
        } catch (Throwable ignored) {
            return SnapshotCapture.sanitizeUntrustedInline(fallback, 96);
        }
    }

    private static String resolveDimensionId(Level level) {
        if (level == null) {
            return "";
        }
        try {
            return level.dimension() == null
                    ? ""
                    : level.dimension().location().toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String resolveLoadedBiomeId(Level level, BlockPos pos) {
        try {
            return level.getBiome(pos)
                    .unwrapKey()
                    .map(key -> key.location().toString().toLowerCase(Locale.ROOT))
                    .orElse("");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String resolveTimeOfDay(Level level) {
        if (level == null) {
            return "";
        }
        try {
            long tod = Math.floorMod(level.getDayTime(), 24_000L);
            if (tod < 12_000L) {
                return "day";
            }
            if (tod < 13_500L) {
                return "dusk";
            }
            if (tod < 22_500L) {
                return "night";
            }
            return "dawn";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static double resolvePlayerHealthRatio(ServerPlayer player) {
        if (player == null) {
            return -1.0D;
        }
        try {
            float hp = player.getHealth();
            float maxHp = player.getMaxHealth();
            if (!Float.isFinite(hp) || !Float.isFinite(maxHp) || maxHp <= 0.0F) {
                return -1.0D;
            }
            return Math.max(0.0D, Math.min(1.0D, (double) hp / (double) maxHp));
        } catch (Throwable ignored) {
            return -1.0D;
        }
    }

    private static String normalizeToken(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }
}
