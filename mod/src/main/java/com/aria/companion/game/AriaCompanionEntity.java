package com.aria.companion.game;

import com.aria.companion.protocol.AllowedActionType;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Native NeoForge 1.21.1 companion entity for Aria.
 * Runs all navigation, follow/stay/idle goals, persistence, and duplicate prevention locally
 * without requiring the Python backend to be online.
 */
public final class AriaCompanionEntity extends PathfinderMob {
    public static final String DEFAULT_NAME = "Aria";

    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER_UUID =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<String> DATA_MODE =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_BUBBLE_TEXT =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);

    private static final String TAG_OWNER_UUID = "OwnerUUID";
    private static final String TAG_MODE = "CompanionMode";

    private long bubbleClearAtGameTime = 0L;
    private int lookAtOwnerUntilTick = 0;

    public record SummonResult(AriaCompanionEntity companion, boolean newlySpawned) {}

    public AriaCompanionEntity(EntityType<? extends PathfinderMob> entityType, Level level) {
        super(entityType, level);
        this.setPersistenceRequired();
        this.setCustomName(Component.literal(DEFAULT_NAME));
        this.setCustomNameVisible(true);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return createMobAttributes()
                .add(Attributes.MAX_HEALTH, 40.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.32D)
                .add(Attributes.FOLLOW_RANGE, 32.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.4D);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_OWNER_UUID, Optional.empty());
        builder.define(DATA_MODE, AriaCompanionMode.IDLE.wireName());
        builder.define(DATA_BUBBLE_TEXT, "");
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new FollowOwnerGoal(this, 1.1D, 3.5F, 2.2F, 24.0F));
        this.goalSelector.addGoal(2, new LookAtOwnerGoal(this, 10.0F));
        this.goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(4, new SafeIdleGoal(this));
    }

    public Optional<UUID> getOwnerUuid() {
        return this.entityData.get(DATA_OWNER_UUID);
    }

    public void setOwnerUuid(UUID ownerUuid) {
        this.entityData.set(DATA_OWNER_UUID, Optional.ofNullable(ownerUuid));
    }

    public AriaCompanionMode getCompanionMode() {
        return AriaCompanionMode.fromWireName(this.entityData.get(DATA_MODE));
    }

    public void setCompanionMode(AriaCompanionMode mode) {
        AriaCompanionMode safe = mode == null ? AriaCompanionMode.IDLE : mode;
        this.entityData.set(DATA_MODE, safe.wireName());
        if (safe != AriaCompanionMode.FOLLOW) {
            this.getNavigation().stop();
        }
    }

    public String getOverheadBubbleText() {
        return this.entityData.get(DATA_BUBBLE_TEXT);
    }

    public void setOverheadBubble(String text, long durationMs) {
        if (this.level().isClientSide) {
            return;
        }
        String clean = text == null ? "" : text.trim();
        if (clean.length() > 64) {
            clean = clean.substring(0, 64);
        }
        this.entityData.set(DATA_BUBBLE_TEXT, clean);
        long ticks = Math.max(40L, Math.min(400L, durationMs / 50L));
        this.bubbleClearAtGameTime = clean.isEmpty() ? 0L : this.level().getGameTime() + ticks;
    }

    public void triggerLookAtPlayer(int durationTicks) {
        this.lookAtOwnerUntilTick = Math.max(this.lookAtOwnerUntilTick, this.tickCount + Math.max(20, durationTicks));
    }

    public boolean isActivelyLookingAtOwner() {
        return this.tickCount < this.lookAtOwnerUntilTick;
    }

    public ServerPlayer resolveOnlineOwner() {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            return null;
        }
        Optional<UUID> ownerId = getOwnerUuid();
        if (ownerId.isEmpty()) {
            return null;
        }
        return serverLevel.getServer().getPlayerList().getPlayer(ownerId.get());
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        getOwnerUuid().ifPresent(uuid -> tag.putUUID(TAG_OWNER_UUID, uuid));
        tag.putString(TAG_MODE, getCompanionMode().wireName());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID(TAG_OWNER_UUID)) {
            setOwnerUuid(tag.getUUID(TAG_OWNER_UUID));
        }
        if (tag.contains(TAG_MODE)) {
            setCompanionMode(AriaCompanionMode.fromWireName(tag.getString(TAG_MODE)));
        }
        if (!this.hasCustomName()) {
            this.setCustomName(Component.literal(DEFAULT_NAME));
            this.setCustomNameVisible(true);
        }
        this.setPersistenceRequired();
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }
        if (this.level().isClientSide) {
            McRegistrationHooks.triggerDialogueOpen();
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            if (getOwnerUuid().isEmpty()) {
                setOwnerUuid(serverPlayer.getUUID());
                AriaWorldData worldData = AriaWorldData.get(serverPlayer.serverLevel().getServer());
                if (worldData.getCompanionUuid(serverPlayer.getUUID()).isEmpty()) {
                    worldData.setCompanionUuid(serverPlayer.getUUID(), this.getUUID());
                }
            }
            triggerLookAtPlayer(80);
            this.getLookControl().setLookAt(serverPlayer, 30.0F, 30.0F);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) {
            return;
        }
        if (this.bubbleClearAtGameTime > 0L && this.level().getGameTime() >= this.bubbleClearAtGameTime) {
            this.entityData.set(DATA_BUBBLE_TEXT, "");
            this.bubbleClearAtGameTime = 0L;
        }
        if (this.tickCount % 40 == 0) {
            if (this.getHealth() < this.getMaxHealth() && this.isAlive()) {
                this.heal(1.0F);
            }
            enforceDuplicateGuard();
        }
    }

    private void enforceDuplicateGuard() {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        Optional<UUID> ownerId = getOwnerUuid();
        if (ownerId.isEmpty()) {
            return;
        }
        AriaWorldData worldData = AriaWorldData.get(serverLevel.getServer());
        Optional<UUID> canonical = worldData.getCompanionUuid(ownerId.get());
        if (canonical.isPresent() && !canonical.get().equals(this.getUUID())) {
            Entity existing = findEntityAcrossLevels(serverLevel.getServer(), canonical.get());
            if (existing instanceof AriaCompanionEntity other && other.isAlive()) {
                this.discard();
            } else {
                worldData.setCompanionUuid(ownerId.get(), this.getUUID());
            }
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return super.hurt(source, amount);
        }
        Entity attacker = source.getEntity();
        if (attacker != null && getOwnerUuid().map(owner -> owner.equals(attacker.getUUID())).orElse(false)) {
            return false;
        }
        if (source.is(DamageTypeTags.IS_FALL)
                || source.is(DamageTypeTags.IS_DROWNING)
                || source.is(DamageTypes.IN_WALL)
                || source.is(DamageTypes.CACTUS)
                || source.is(DamageTypes.SWEET_BERRY_BUSH)
                || source.is(DamageTypes.CRAMMING)) {
            return false;
        }
        return super.hurt(source, Math.min(amount, 4.0F));
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public boolean canBeLeashed() {
        return false;
    }

    public static Optional<AriaCompanionEntity> findOrDeduplicateCompanion(MinecraftServer server, UUID ownerUuid) {
        if (server == null || ownerUuid == null) {
            return Optional.empty();
        }
        AriaWorldData worldData = AriaWorldData.get(server);
        List<AriaCompanionEntity> found = new ArrayList<>();
        List<UUID> foundUuids = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity companion && companion.isAlive()) {
                    if (companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                        found.add(companion);
                        foundUuids.add(companion.getUUID());
                    }
                }
            }
        }
        if (found.isEmpty()) {
            return Optional.empty();
        }
        AriaWorldData.DuplicateResolution resolution = worldData.resolveDuplicates(ownerUuid, foundUuids);
        AriaCompanionEntity canonical = null;
        for (AriaCompanionEntity candidate : found) {
            if (resolution.canonicalUuid().map(id -> id.equals(candidate.getUUID())).orElse(false)) {
                canonical = candidate;
            } else if (resolution.duplicatesToDiscard().contains(candidate.getUUID())) {
                candidate.discard();
            }
        }
        return Optional.ofNullable(canonical);
    }

    public static SummonResult summonOrRecall(ServerPlayer player) {
        ServerLevel targetLevel = player.serverLevel();
        MinecraftServer server = targetLevel.getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        UUID ownerUuid = player.getUUID();
        AriaCompanionMode persistedMode = worldData.getCompanionMode(ownerUuid);
        Vec3 safePos = findSafePositionNear(targetLevel, player);

        Optional<AriaCompanionEntity> existingOpt = findOrDeduplicateCompanion(server, ownerUuid);
        if (existingOpt.isPresent()) {
            AriaCompanionEntity existing = existingOpt.get();
            UUID entityId = existing.getUUID();
            existing.teleportTo(targetLevel, safePos.x, safePos.y, safePos.z, Set.of(), player.getYRot() + 180.0F, 0.0F);
            Entity moved = targetLevel.getEntity(entityId);
            AriaCompanionEntity active = (moved instanceof AriaCompanionEntity c) ? c : existing;
            active.setOwnerUuid(ownerUuid);
            active.setCompanionMode(persistedMode);
            active.triggerLookAtPlayer(80);
            worldData.setCompanionUuid(ownerUuid, active.getUUID());
            return new SummonResult(active, false);
        }

        AriaCompanionEntity spawned = AriaEntities.ARIA_COMPANION.get().create(targetLevel);
        if (spawned == null) {
            throw new IllegalStateException("Failed to create AriaCompanionEntity");
        }
        spawned.moveTo(safePos.x, safePos.y, safePos.z, player.getYRot() + 180.0F, 0.0F);
        spawned.setOwnerUuid(ownerUuid);
        spawned.setCustomName(Component.literal(DEFAULT_NAME));
        spawned.setCustomNameVisible(true);
        spawned.setPersistenceRequired();
        spawned.setCompanionMode(persistedMode);
        spawned.triggerLookAtPlayer(80);
        targetLevel.addFreshEntity(spawned);
        worldData.setCompanionUuid(ownerUuid, spawned.getUUID());
        return new SummonResult(spawned, true);
    }

    public static boolean applyAction(ServerPlayer player, AllowedActionType action) {
        if (player == null || action == null || action == AllowedActionType.NONE) {
            return false;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        UUID ownerUuid = player.getUUID();

        Optional<AriaCompanionEntity> companionOpt = findOrDeduplicateCompanion(server, ownerUuid);
        if (companionOpt.isEmpty()) {
            // Persist mode preference even if companion is currently unloaded, unless LOOK_AT_PLAYER.
            if (action == AllowedActionType.FOLLOW || action == AllowedActionType.STAY) {
                worldData.setCompanionMode(
                        ownerUuid, AriaCompanionMode.fromAction(action, worldData.getCompanionMode(ownerUuid)));
            }
            return false;
        }

        AriaCompanionEntity companion = companionOpt.get();
        return switch (action) {
            case FOLLOW -> {
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                worldData.setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);
                companion.triggerLookAtPlayer(60);
                yield true;
            }
            case STAY -> {
                companion.setCompanionMode(AriaCompanionMode.STAY);
                worldData.setCompanionMode(ownerUuid, AriaCompanionMode.STAY);
                companion.getNavigation().stop();
                companion.triggerLookAtPlayer(60);
                yield true;
            }
            case LOOK_AT_PLAYER -> {
                companion.triggerLookAtPlayer(100);
                companion.getLookControl().setLookAt(player, 30.0F, 30.0F);
                yield true;
            }
            case NONE -> false;
        };
    }

    public static Vec3 findSafePositionNear(ServerLevel level, ServerPlayer player) {
        BlockPos origin = player.blockPosition();
        Vec3 look = player.getLookAngle();
        double dx = look.x;
        double dz = look.z;
        double horizLen = Math.hypot(dx, dz);
        int fwdX = horizLen > 0.01D ? (int) Math.round((dx / horizLen) * 2.0D) : 2;
        int fwdZ = horizLen > 0.01D ? (int) Math.round((dz / horizLen) * 2.0D) : 0;

        int[][] offsets = {
            {fwdX, fwdZ},
            {fwdX - 1, fwdZ},
            {fwdX + 1, fwdZ},
            {fwdX, fwdZ - 1},
            {fwdX, fwdZ + 1},
            {2, 0},
            {-2, 0},
            {0, 2},
            {0, -2},
            {1, 1},
            {-1, 1},
            {1, -1},
            {-1, -1}
        };

        for (int[] offset : offsets) {
            for (int dy : new int[] {0, 1, -1, 2}) {
                BlockPos candidate = origin.offset(offset[0], dy, offset[1]);
                if (isSafeStandPos(level, candidate)) {
                    return new Vec3(candidate.getX() + 0.5D, candidate.getY(), candidate.getZ() + 0.5D);
                }
            }
        }
        return player.position();
    }

    public static boolean isSafeStandPos(ServerLevel level, BlockPos pos) {
        BlockPos below = pos.below();
        BlockPos above = pos.above();
        BlockState belowState = level.getBlockState(below);
        BlockState feetState = level.getBlockState(pos);
        BlockState headState = level.getBlockState(above);
        if (!belowState.isFaceSturdy(level, below, Direction.UP)) {
            return false;
        }
        if (!feetState.getFluidState().isEmpty() || !headState.getFluidState().isEmpty()) {
            return false;
        }
        return feetState.getCollisionShape(level, pos).isEmpty()
                && headState.getCollisionShape(level, above).isEmpty();
    }

    private static Entity findEntityAcrossLevels(MinecraftServer server, UUID entityUuid) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(entityUuid);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    private static final class FollowOwnerGoal extends Goal {
        private final AriaCompanionEntity companion;
        private final double speedModifier;
        private final float startDistance;
        private final float stopDistance;
        private final float teleportDistance;
        private ServerPlayer owner;
        private int recalcCooldown;

        FollowOwnerGoal(
                AriaCompanionEntity companion,
                double speedModifier,
                float startDistance,
                float stopDistance,
                float teleportDistance) {
            this.companion = companion;
            this.speedModifier = speedModifier;
            this.startDistance = startDistance;
            this.stopDistance = stopDistance;
            this.teleportDistance = teleportDistance;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            if (companion.getCompanionMode() != AriaCompanionMode.FOLLOW) {
                return false;
            }
            ServerPlayer resolved = companion.resolveOnlineOwner();
            if (resolved == null || !resolved.isAlive() || resolved.isSpectator()) {
                return false;
            }
            if (resolved.level() != companion.level()) {
                return false;
            }
            if (companion.distanceToSqr(resolved) < (double) (startDistance * startDistance)) {
                return false;
            }
            this.owner = resolved;
            return true;
        }

        @Override
        public boolean canContinueToUse() {
            if (companion.getCompanionMode() != AriaCompanionMode.FOLLOW) {
                return false;
            }
            if (owner == null || !owner.isAlive() || owner.isSpectator() || owner.level() != companion.level()) {
                return false;
            }
            return companion.distanceToSqr(owner) > (double) (stopDistance * stopDistance);
        }

        @Override
        public void start() {
            this.recalcCooldown = 0;
        }

        @Override
        public void stop() {
            this.owner = null;
            companion.getNavigation().stop();
        }

        @Override
        public void tick() {
            if (owner == null) {
                return;
            }
            companion.getLookControl().setLookAt(owner, 15.0F, companion.getMaxHeadXRot());
            if (--recalcCooldown > 0) {
                return;
            }
            recalcCooldown = adjustedTickDelay(10);
            double distSqr = companion.distanceToSqr(owner);
            if (distSqr >= (double) (teleportDistance * teleportDistance)
                    && owner.onGround()
                    && companion.level() instanceof ServerLevel serverLevel) {
                Vec3 safe = findSafePositionNear(serverLevel, owner);
                companion.teleportTo(safe.x, safe.y, safe.z);
                companion.getNavigation().stop();
                return;
            }
            companion.getNavigation().moveTo(owner, speedModifier);
        }
    }

    private static final class LookAtOwnerGoal extends Goal {
        private final AriaCompanionEntity companion;
        private final float maxDistance;
        private ServerPlayer owner;

        LookAtOwnerGoal(AriaCompanionEntity companion, float maxDistance) {
            this.companion = companion;
            this.maxDistance = maxDistance;
            this.setFlags(EnumSet.of(Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            ServerPlayer resolved = companion.resolveOnlineOwner();
            if (resolved == null || !resolved.isAlive() || resolved.level() != companion.level()) {
                return false;
            }
            double maxSq = (double) (maxDistance * maxDistance);
            if (companion.distanceToSqr(resolved) > maxSq) {
                return false;
            }
            if (companion.isActivelyLookingAtOwner() || companion.getCompanionMode() == AriaCompanionMode.STAY) {
                this.owner = resolved;
                return true;
            }
            return false;
        }

        @Override
        public boolean canContinueToUse() {
            if (owner == null || !owner.isAlive() || owner.level() != companion.level()) {
                return false;
            }
            double maxSq = (double) (maxDistance * maxDistance);
            return companion.distanceToSqr(owner) <= maxSq
                    && (companion.isActivelyLookingAtOwner() || companion.getCompanionMode() == AriaCompanionMode.STAY);
        }

        @Override
        public void stop() {
            this.owner = null;
        }

        @Override
        public void tick() {
            if (owner != null) {
                companion.getLookControl().setLookAt(
                        owner.getX(), owner.getEyeY(), owner.getZ(), 20.0F, companion.getMaxHeadXRot());
            }
        }
    }

    private static final class SafeIdleGoal extends Goal {
        private final AriaCompanionEntity companion;
        private double relX;
        private double relZ;
        private int lookTime;

        SafeIdleGoal(AriaCompanionEntity companion) {
            this.companion = companion;
            this.setFlags(EnumSet.of(Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            if (companion.getCompanionMode() != AriaCompanionMode.IDLE) {
                return false;
            }
            return companion.getRandom().nextFloat() < 0.02F;
        }

        @Override
        public boolean canContinueToUse() {
            return companion.getCompanionMode() == AriaCompanionMode.IDLE && this.lookTime >= 0;
        }

        @Override
        public void start() {
            double angle = Math.PI * 2.0D * companion.getRandom().nextDouble();
            this.relX = Math.cos(angle);
            this.relZ = Math.sin(angle);
            this.lookTime = 20 + companion.getRandom().nextInt(25);
        }

        @Override
        public void tick() {
            this.lookTime--;
            companion.getLookControl().setLookAt(
                    companion.getX() + this.relX, companion.getEyeY(), companion.getZ() + this.relZ);
        }
    }
}
