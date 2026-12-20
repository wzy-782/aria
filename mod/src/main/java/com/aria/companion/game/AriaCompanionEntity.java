package com.aria.companion.game;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.PlanningCompanionId;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.TraceableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/**
 * Native NeoForge 1.21.1 companion entity for Aria.
 * Runs all navigation, follow/stay/idle goals, persistence, and duplicate prevention locally
 * without requiring the Python backend to be online.
 */
public final class AriaCompanionEntity extends PathfinderMob {
    public static final String DEFAULT_NAME = "Aria";
    public static final float MAX_HOSTILE_DAMAGE_PER_HIT = 4.0F;

    public static final String GESTURE_NONE = "none";
    public static final String GESTURE_NOD = "nod";
    public static final String GESTURE_HEAD_TILT = "head_tilt";
    public static final String GESTURE_WAVE = "wave";
    public static final String GESTURE_LOOK_TARGET = "look_target";
    public static final String GESTURE_ALERT_STANCE = "alert_stance";

    public static final String MOOD_CALM = "calm";
    public static final String MOOD_CURIOUS = "curious";
    public static final String MOOD_HAPPY = "happy";
    public static final String MOOD_WORRIED = "worried";
    public static final String MOOD_ALERT = "alert";
    public static final String MOOD_SURPRISED = "surprised";
    public static final String MOOD_FOCUSED = "focused";

    public static final int COMBAT_BUSY_LINGER_TICKS = 60;
    public static final int DEFAULT_GESTURE_DURATION_TICKS = 24;
    public static final int DEFAULT_LOOK_TARGET_TICKS = 100;

    private static final int MIN_GESTURE_DURATION_TICKS = 4;
    private static final int MAX_GESTURE_DURATION_TICKS = 200;
    private static final int MIN_LOOK_TARGET_TICKS = 10;
    private static final int MAX_LOOK_TARGET_TICKS = 240;
    private static final double MAX_LOOK_TARGET_HORIZONTAL = 30_000_000.0D;
    private static final double MAX_LOOK_TARGET_VERTICAL = 20_000_000.0D;
    public static final double EQUIPMENT_INTERACT_MAX_DIST_SQR = 64.0D;

    private static final double DIALOGUE_FOCUS_MAX_DIST_SQR = 16.0D * 16.0D;
    private static final String BUSY_MESSAGE_KEY = "message.aria.companion_busy";
    private static final String BUSY_MESSAGE_FALLBACK = "%s 正在战斗，顾不上说话。";
    private static final String EQUIPMENT_TOO_FAR_KEY = "message.aria.equipment_too_far";
    private static final String EQUIPMENT_TOO_FAR_FALLBACK = "%s 离你太远了，请靠近到 8 格以内再打开装备。";
    private static final String EQUIPMENT_UNAVAILABLE_KEY = "message.aria.equipment_unavailable";
    private static final String EQUIPMENT_UNAVAILABLE_FALLBACK = "同伴当前不在附近，请先使用 /aria summon 呼唤。";
    private static final String EQUIPMENT_TITLE_KEY = "screen.aria.equipment.title";
    private static final String EQUIPMENT_TITLE_FALLBACK = "%s · 装备";

    private static final EntityDataAccessor<Optional<UUID>> DATA_OWNER_UUID =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<String> DATA_MODE =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_BUBBLE_TEXT =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_CHARACTER_ID =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_GESTURE_ID =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_GESTURE_NONCE =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_GESTURE_DURATION_TICKS =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_MOOD_ID =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> DATA_HAS_LOOK_TARGET =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Long> DATA_LOOK_TARGET_X =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> DATA_LOOK_TARGET_Y =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> DATA_LOOK_TARGET_Z =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Boolean> DATA_DIALOGUE_FOCUSED =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_BUSY_IN_COMBAT =
            SynchedEntityData.defineId(AriaCompanionEntity.class, EntityDataSerializers.BOOLEAN);

    private static final String TAG_OWNER_UUID = "OwnerUUID";
    private static final String TAG_MODE = "CompanionMode";
    private static final String TAG_CHARACTER_ID = "CharacterId";
    private static final double COMPANION_WIDTH = 0.6D;
    private static final double COMPANION_HEIGHT = 1.8D;
    private static final double FAR_TELEPORT_SNAP_DISTANCE_SQR = 64.0D;
    private static final double SUMMON_TARGET_EYE_OFFSET_Y = 1.4D;
    private static final int[] LANDING_Y_OFFSETS = {0, 1, -1, 2};
    private static final double BASE_ATTACK_DAMAGE = 5.0D;
    private static final double FOLLOW_COMBAT_LEASH = 14.0D;
    private static final double FOLLOW_COMBAT_LEASH_SQR = FOLLOW_COMBAT_LEASH * FOLLOW_COMBAT_LEASH;
    private static final double FOLLOW_COMBAT_ENGAGE_OWNER_DIST_SQR =
            (FOLLOW_COMBAT_LEASH + 2.0D) * (FOLLOW_COMBAT_LEASH + 2.0D);
    private static final double IDLE_DEFENSE_RANGE = 8.0D;
    private static final double IDLE_DEFENSE_RANGE_SQR = IDLE_DEFENSE_RANGE * IDLE_DEFENSE_RANGE;
    private static final int RECENT_COMBAT_TICKS = 100;
    private static final int PENDING_HANDOFF_TICKS = 10;
    private static final int MAX_ATTRIBUTION_DEPTH = 4;

    private long bubbleClearAtGameTime = 0L;
    private int lookAtOwnerUntilTick = 0;
    private int appliedActionCount = 0;
    private WeakReference<ServerPlayer> fakeOwnerRef = null;
    private int gestureClearAtTick = 0;
    private int lookTargetUntilTick = 0;
    private WeakReference<Entity> lookTargetEntityRef = null;
    private int lastHostileCombatTick = -1;
    private WeakReference<LivingEntity> trackedCombatTargetRef = null;
    private boolean combatOwnedAlert = false;
    private WeakReference<LivingEntity> pendingHandoffTargetRef = null;
    private int pendingHandoffUntilTick = 0;
    private boolean suppressEquipmentSync = false;
    private boolean pendingEquipmentReconcile = false;
    private boolean equipmentSyncDirty = false;

    private record CanonicalContext(AriaWorldData worldData, UUID ownerUuid) {}

    public record SummonResult(AriaCompanionEntity companion, boolean newlySpawned, boolean safeSpotFound) {
        public SummonResult(AriaCompanionEntity companion, boolean newlySpawned) {
            this(companion, newlySpawned, companion != null);
        }
    }

    public AriaCompanionEntity(EntityType<? extends PathfinderMob> entityType, Level level) {
        super(entityType, level);
        this.setPersistenceRequired();
        this.setCanPickUpLoot(false);
        zeroEquipmentDropChances();
        this.setCustomName(Component.literal(DEFAULT_NAME));
        this.setCustomNameVisible(true);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return createMobAttributes()
                .add(Attributes.MAX_HEALTH, 40.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.32D)
                .add(Attributes.FOLLOW_RANGE, 32.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.4D)
                .add(Attributes.ATTACK_DAMAGE, BASE_ATTACK_DAMAGE);
    }

    public static String normalizeGestureId(String gestureId) {
        if (gestureId == null || gestureId.isBlank()) {
            return GESTURE_NONE;
        }
        String norm = gestureId.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case GESTURE_NONE,
                    GESTURE_NOD,
                    GESTURE_HEAD_TILT,
                    GESTURE_WAVE,
                    GESTURE_LOOK_TARGET,
                    GESTURE_ALERT_STANCE -> norm;
            default -> GESTURE_NONE;
        };
    }

    public static String normalizeMoodId(String moodId) {
        if (moodId == null || moodId.isBlank()) {
            return MOOD_CALM;
        }
        String norm = moodId.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case MOOD_CALM,
                    MOOD_CURIOUS,
                    MOOD_HAPPY,
                    MOOD_WORRIED,
                    MOOD_ALERT,
                    MOOD_SURPRISED,
                    MOOD_FOCUSED -> norm;
            default -> MOOD_CALM;
        };
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_OWNER_UUID, Optional.empty());
        builder.define(DATA_MODE, AriaCompanionMode.IDLE.wireName());
        builder.define(DATA_BUBBLE_TEXT, "");
        builder.define(DATA_CHARACTER_ID, PlanningCompanionId.ARIA.id());
        builder.define(DATA_GESTURE_ID, GESTURE_NONE);
        builder.define(DATA_GESTURE_NONCE, 0);
        builder.define(DATA_GESTURE_DURATION_TICKS, 0);
        builder.define(DATA_MOOD_ID, MOOD_CALM);
        builder.define(DATA_HAS_LOOK_TARGET, false);
        builder.define(DATA_LOOK_TARGET_X, 0L);
        builder.define(DATA_LOOK_TARGET_Y, 0L);
        builder.define(DATA_LOOK_TARGET_Z, 0L);
        builder.define(DATA_DIALOGUE_FOCUSED, false);
        builder.define(DATA_BUSY_IN_COMBAT, false);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new CompanionMeleeAttackGoal(this, 1.2D));
        this.goalSelector.addGoal(2, new FollowOwnerGoal(this, 1.1D, 3.5F, 2.2F, 24.0F));
        this.goalSelector.addGoal(3, new LookAtWorldPointGoal(this));
        this.goalSelector.addGoal(4, new LookAtOwnerGoal(this, 10.0F));
        this.goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(6, new SafeIdleGoal(this));
        this.targetSelector.addGoal(1, new CompanionTargetGoal(this));
    }

    public Optional<UUID> getOwnerUuid() {
        return this.entityData.get(DATA_OWNER_UUID);
    }

    public void setOwnerUuid(UUID ownerUuid) {
        Optional<UUID> previous = getOwnerUuid();
        Optional<UUID> next = Optional.ofNullable(ownerUuid);
        this.entityData.set(DATA_OWNER_UUID, next);
        if (!previous.equals(next)) {
            this.fakeOwnerRef = null;
        }
    }

    public AriaCompanionMode getCompanionMode() {
        return AriaCompanionMode.fromWireName(this.entityData.get(DATA_MODE));
    }

    public void setCompanionMode(AriaCompanionMode mode) {
        AriaCompanionMode safe = mode == null ? AriaCompanionMode.IDLE : mode;
        this.entityData.set(DATA_MODE, safe.wireName());
        if (safe != AriaCompanionMode.FOLLOW) {
            // Mode-change cancellation must not trigger victory feedback or start a handoff.
            this.applyTarget(null, false);
            this.getNavigation().stop();
        }
        refreshBusyInCombatData();
    }

    public PlanningCompanionId getActiveCharacter() {
        return PlanningCompanionId.fromId(this.entityData.get(DATA_CHARACTER_ID));
    }

    public String getCharacterId() {
        return getActiveCharacter().id();
    }

    public void setActiveCharacter(PlanningCompanionId character) {
        PlanningCompanionId safe = character == null ? PlanningCompanionId.ARIA : character;
        PlanningCompanionId previous = getActiveCharacter();
        boolean switching = previous != null && previous != safe;
        CanonicalContext swapCtx = null;
        if (switching && !this.suppressEquipmentSync && !this.isRemoved() && this.level() instanceof ServerLevel) {
            reconcileEquipmentIfPending();
            swapCtx = resolveCanonicalContext();
            if (swapCtx != null) {
                syncEquipmentToWorldData(previous);
            }
        }
        this.entityData.set(DATA_CHARACTER_ID, safe.id());
        this.setCustomName(Component.literal(safe.displayName()));
        this.setCustomNameVisible(true);
        if (swapCtx != null) {
            loadEquipmentFromWorldData(swapCtx.worldData(), swapCtx.ownerUuid(), safe);
            closeOpenEquipmentMenus();
        }
        if (switching) {
            clearDialogueStateOnSwitchOrDisconnect(true);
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

    public void triggerGesture(String gestureId, int durationTicks) {
        if (this.level().isClientSide) {
            return;
        }
        String normalized = normalizeGestureId(gestureId);
        if (GESTURE_NONE.equals(normalized) || durationTicks <= 0) {
            this.entityData.set(DATA_GESTURE_ID, GESTURE_NONE);
            this.entityData.set(DATA_GESTURE_DURATION_TICKS, 0);
            this.gestureClearAtTick = 0;
            return;
        }
        int clampedDuration = Math.max(MIN_GESTURE_DURATION_TICKS, Math.min(MAX_GESTURE_DURATION_TICKS, durationTicks));
        int nextNonce = this.entityData.get(DATA_GESTURE_NONCE) + 1;
        this.entityData.set(DATA_GESTURE_ID, normalized);
        this.entityData.set(DATA_GESTURE_DURATION_TICKS, clampedDuration);
        this.entityData.set(DATA_GESTURE_NONCE, nextNonce);
        this.gestureClearAtTick = this.tickCount + clampedDuration;
    }

    public void setMoodState(String moodId) {
        if (this.level().isClientSide) {
            return;
        }
        this.combatOwnedAlert = false;
        this.entityData.set(DATA_MOOD_ID, normalizeMoodId(moodId));
    }

    private static boolean isValidLookTargetCoord(double x, double y, double z) {
        return Double.isFinite(x)
                && Double.isFinite(y)
                && Double.isFinite(z)
                && Math.abs(x) <= MAX_LOOK_TARGET_HORIZONTAL
                && Math.abs(z) <= MAX_LOOK_TARGET_HORIZONTAL
                && Math.abs(y) <= MAX_LOOK_TARGET_VERTICAL;
    }

    public void lookAtWorldPoint(double x, double y, double z, int durationTicks) {
        if (this.level().isClientSide) {
            return;
        }
        if (!isValidLookTargetCoord(x, y, z) || durationTicks <= 0) {
            clearLookTarget();
            return;
        }
        int clampedDuration = Math.max(MIN_LOOK_TARGET_TICKS, Math.min(MAX_LOOK_TARGET_TICKS, durationTicks));
        this.lookTargetEntityRef = null;
        setLookTargetInternal(x, y, z, clampedDuration);
    }

    public void lookAtEntityBriefly(Entity target, int durationTicks) {
        if (this.level().isClientSide) {
            return;
        }
        if (target == null
                || target == this
                || !target.isAlive()
                || target.isRemoved()
                || target.level() != this.level()
                || durationTicks <= 0) {
            clearLookTarget();
            return;
        }
        double tx = target.getX();
        double ty = target.getEyeY();
        double tz = target.getZ();
        if (!isValidLookTargetCoord(tx, ty, tz)) {
            clearLookTarget();
            return;
        }
        int clampedDuration = Math.max(MIN_LOOK_TARGET_TICKS, Math.min(MAX_LOOK_TARGET_TICKS, durationTicks));
        this.lookTargetEntityRef = new WeakReference<>(target);
        setLookTargetInternal(tx, ty, tz, clampedDuration);
    }

    public void clearLookTarget() {
        if (this.level().isClientSide) {
            return;
        }
        this.lookTargetEntityRef = null;
        this.lookTargetUntilTick = 0;
        this.entityData.set(DATA_HAS_LOOK_TARGET, false);
        this.entityData.set(DATA_LOOK_TARGET_X, 0L);
        this.entityData.set(DATA_LOOK_TARGET_Y, 0L);
        this.entityData.set(DATA_LOOK_TARGET_Z, 0L);
    }

    private void setLookTargetInternal(double x, double y, double z, int clampedDuration) {
        this.entityData.set(DATA_LOOK_TARGET_X, Double.doubleToRawLongBits(x));
        this.entityData.set(DATA_LOOK_TARGET_Y, Double.doubleToRawLongBits(y));
        this.entityData.set(DATA_LOOK_TARGET_Z, Double.doubleToRawLongBits(z));
        this.entityData.set(DATA_HAS_LOOK_TARGET, true);
        this.lookTargetUntilTick = this.tickCount + clampedDuration;
        if (!isCurrentTargetEngageable()) {
            this.getLookControl().setLookAt(x, y, z, 25.0F, this.getMaxHeadXRot());
        }
    }

    public void setDialogueFocused(boolean focused) {
        if (this.level().isClientSide) {
            return;
        }
        this.entityData.set(DATA_DIALOGUE_FOCUSED, focused);
        if (focused) {
            triggerLookAtPlayer(120);
        }
    }

    /**
     * Applies verified dialogue cues on the server thread while letting active combat override
     * cosmetic mood, gesture, and look cues and never triggering autonomous movement.
     */
    public void applyVerifiedDialogueCues(
            String moodOrNull,
            boolean moodExplicit,
            String gestureOrNull,
            boolean lookAtWorldTarget,
            double targetX,
            double targetY,
            double targetZ,
            Entity targetEntityOrNull) {
        if (this.level() == null || this.level().isClientSide) {
            return;
        }
        if (isBusyInCombat()) {
            return;
        }
        if (moodExplicit && moodOrNull != null && !moodOrNull.isBlank()) {
            setMoodState(moodOrNull);
        }
        if (gestureOrNull != null && !gestureOrNull.isBlank()) {
            String normalizedGesture = normalizeGestureId(gestureOrNull);
            if (!GESTURE_NONE.equals(normalizedGesture)) {
                triggerGesture(normalizedGesture, DEFAULT_GESTURE_DURATION_TICKS);
            }
        }
        if (lookAtWorldTarget) {
            if (targetEntityOrNull != null
                    && targetEntityOrNull != this
                    && targetEntityOrNull.isAlive()
                    && !targetEntityOrNull.isRemoved()
                    && targetEntityOrNull.level() == this.level()
                    && isValidLookTargetCoord(
                            targetEntityOrNull.getX(), targetEntityOrNull.getEyeY(), targetEntityOrNull.getZ())) {
                lookAtEntityBriefly(targetEntityOrNull, DEFAULT_LOOK_TARGET_TICKS);
            } else if (isValidLookTargetCoord(targetX, targetY, targetZ)) {
                lookAtWorldPoint(targetX, targetY, targetZ, DEFAULT_LOOK_TARGET_TICKS);
            }
        }
    }

    /**
     * Clears dialogue focus and look target on dialogue exit, disconnect, or character switch,
     * and additionally resets bubble, gesture, and non-combat mood when switching characters or
     * ending the session.
     */
    public void clearDialogueStateOnSwitchOrDisconnect(boolean clearMoodAndBubble) {
        if (this.level() == null || this.level().isClientSide) {
            return;
        }
        setDialogueFocused(false);
        clearLookTarget();
        if (clearMoodAndBubble) {
            setOverheadBubble("", 0L);
            triggerGesture(GESTURE_NONE, 0);
            if (!isBusyInCombat()) {
                setMoodState(MOOD_CALM);
            }
        }
    }

    public String getActiveGestureId() {
        return normalizeGestureId(this.entityData.get(DATA_GESTURE_ID));
    }

    public int getGestureTriggerNonce() {
        return this.entityData.get(DATA_GESTURE_NONCE);
    }

    public int getGestureDurationTicks() {
        return this.entityData.get(DATA_GESTURE_DURATION_TICKS);
    }

    public String getActiveMoodId() {
        return normalizeMoodId(this.entityData.get(DATA_MOOD_ID));
    }

    public boolean hasLookTarget() {
        return this.entityData.get(DATA_HAS_LOOK_TARGET);
    }

    public double getLookTargetX() {
        return Double.longBitsToDouble(this.entityData.get(DATA_LOOK_TARGET_X));
    }

    public double getLookTargetY() {
        return Double.longBitsToDouble(this.entityData.get(DATA_LOOK_TARGET_Y));
    }

    public double getLookTargetZ() {
        return Double.longBitsToDouble(this.entityData.get(DATA_LOOK_TARGET_Z));
    }

    public boolean isDialogueFocused() {
        return this.entityData.get(DATA_DIALOGUE_FOCUSED);
    }

    public boolean isBusyInCombat() {
        if (this.level().isClientSide) {
            return this.entityData.get(DATA_BUSY_IN_COMBAT);
        }
        return computeServerBusyInCombat();
    }

    private boolean computeServerBusyInCombat() {
        LivingEntity target = this.getTarget();
        if (target != null
                && target.isAlive()
                && !target.isRemoved()
                && !isProtectedFromAttack(target, resolveOnlineOwner())) {
            return true;
        }
        if (hasActivePendingHandoff() && isPendingHandoffTargetValid(this.pendingHandoffTargetRef.get())) {
            return true;
        }
        return this.lastHostileCombatTick >= 0
                && (this.tickCount - this.lastHostileCombatTick) >= 0
                && (this.tickCount - this.lastHostileCombatTick) < COMBAT_BUSY_LINGER_TICKS;
    }

    private void refreshBusyInCombatData() {
        if (!this.level().isClientSide) {
            this.entityData.set(DATA_BUSY_IN_COMBAT, computeServerBusyInCombat());
        }
    }

    @Override
    public SoundSource getSoundSource() {
        return SoundSource.NEUTRAL;
    }

    @Override
    public SoundEvent getAmbientSound() {
        return null;
    }

    @Override
    public SoundEvent getHurtSound(DamageSource damageSource) {
        return SoundEvents.PLAYER_HURT;
    }

    @Override
    public SoundEvent getDeathSound() {
        return SoundEvents.PLAYER_DEATH;
    }

    public int getAppliedActionCount() {
        return this.appliedActionCount;
    }

    public void bindTestOwner(ServerPlayer player) {
        if (player instanceof FakePlayer) {
            setOwnerUuid(player.getUUID());
            this.fakeOwnerRef = new WeakReference<>(player);
        } else {
            this.fakeOwnerRef = null;
        }
    }

    public void clearFakeOwnerBinding(UUID ownerUuid) {
        if (ownerUuid == null) {
            this.fakeOwnerRef = null;
            return;
        }
        WeakReference<ServerPlayer> ref = this.fakeOwnerRef;
        if (ref == null) {
            return;
        }
        ServerPlayer bound = ref.get();
        if (bound == null
                || ownerUuid.equals(bound.getUUID())
                || getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
            this.fakeOwnerRef = null;
        }
    }

    public static void clearFakeOwnerBinding(MinecraftServer server, UUID ownerUuid) {
        if (server == null || ownerUuid == null) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity companion) {
                    companion.clearFakeOwnerBinding(ownerUuid);
                }
            }
        }
    }

    private void bindFakeOwnerIfApplicable(ServerPlayer player) {
        if (player instanceof FakePlayer && getOwnerUuid().map(player.getUUID()::equals).orElse(false)) {
            this.fakeOwnerRef = new WeakReference<>(player);
        }
    }

    public ServerPlayer resolveOnlineOwner() {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            return null;
        }
        Optional<UUID> ownerId = getOwnerUuid();
        if (ownerId.isEmpty()) {
            this.fakeOwnerRef = null;
            return null;
        }
        UUID expectedOwner = ownerId.get();
        ServerPlayer listed = serverLevel.getServer().getPlayerList().getPlayer(expectedOwner);
        if (listed != null) {
            return listed;
        }
        WeakReference<ServerPlayer> ref = this.fakeOwnerRef;
        if (ref != null) {
            ServerPlayer fakeOwner = ref.get();
            if (!(fakeOwner instanceof FakePlayer)
                    || fakeOwner.isRemoved()
                    || !expectedOwner.equals(fakeOwner.getUUID())
                    || !(fakeOwner.level() instanceof ServerLevel fakeLevel)
                    || fakeLevel.getServer() != serverLevel.getServer()) {
                this.fakeOwnerRef = null;
                return null;
            }
            if (!fakeOwner.isAlive()) {
                return null;
            }
            return fakeOwner;
        }
        return null;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        getOwnerUuid().ifPresent(uuid -> tag.putUUID(TAG_OWNER_UUID, uuid));
        tag.putString(TAG_MODE, getCompanionMode().wireName());
        tag.putString(TAG_CHARACTER_ID, getCharacterId());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        boolean prevSuppress = this.suppressEquipmentSync;
        this.suppressEquipmentSync = true;
        try {
            super.readAdditionalSaveData(tag);
            if (tag.hasUUID(TAG_OWNER_UUID)) {
                setOwnerUuid(tag.getUUID(TAG_OWNER_UUID));
            }
            if (tag.contains(TAG_MODE)) {
                setCompanionMode(AriaCompanionMode.fromWireName(tag.getString(TAG_MODE)));
            }
            PlanningCompanionId restoredCharacter = tag.contains(TAG_CHARACTER_ID)
                    ? PlanningCompanionId.fromId(tag.getString(TAG_CHARACTER_ID))
                    : PlanningCompanionId.ARIA;
            setActiveCharacter(restoredCharacter);
            setDialogueFocused(false);
            this.setPersistenceRequired();
            this.setCanPickUpLoot(false);
            // Mob.readAdditionalSaveData restores saved drop chances from NBT; re-zero them.
            zeroEquipmentDropChances();
        } finally {
            this.suppressEquipmentSync = prevSuppress;
        }
        if (!this.level().isClientSide) {
            this.pendingEquipmentReconcile = true;
            this.equipmentSyncDirty = false;
        }
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (player == null || hand == null || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        Optional<UUID> ownerUuid = getOwnerUuid();
        if (ownerUuid.isPresent() && !ownerUuid.get().equals(player.getUUID())) {
            return InteractionResult.PASS;
        }
        if (!this.level().isClientSide && player instanceof ServerPlayer serverPlayer) {
            bindFakeOwnerIfApplicable(serverPlayer);
        }
        if (isBusyInCombat()) {
            // Emit only on the logical client so the hint matches modal suppression 1:1 without duplicating.
            if (this.level().isClientSide && hand == InteractionHand.MAIN_HAND) {
                player.displayClientMessage(
                        Component.translatableWithFallback(
                                BUSY_MESSAGE_KEY,
                                BUSY_MESSAGE_FALLBACK,
                                getActiveCharacter().displayName()),
                        true);
            }
            return InteractionResult.CONSUME_PARTIAL;
        }
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResult.PASS;
        }
        boolean openEquipment = player.isShiftKeyDown();
        if (this.level().isClientSide) {
            if (!openEquipment) {
                McRegistrationHooks.triggerDialogueOpen();
            }
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            if (ownerUuid.isEmpty()) {
                setOwnerUuid(serverPlayer.getUUID());
                AriaWorldData worldData = AriaWorldData.get(serverPlayer.serverLevel().getServer());
                if (worldData.getCompanionUuid(serverPlayer.getUUID()).isEmpty()) {
                    worldData.setCompanionUuid(serverPlayer.getUUID(), this.getUUID());
                    loadEquipmentFromWorldData(worldData, serverPlayer.getUUID(), getActiveCharacter());
                    syncPersistedCharacter(worldData, serverPlayer.getUUID());
                }
                bindFakeOwnerIfApplicable(serverPlayer);
            }
            if (openEquipment) {
                openEquipmentMenu(serverPlayer);
                return InteractionResult.CONSUME;
            }
            clearLookTarget();
            triggerLookAtPlayer(80);
            this.getLookControl().setLookAt(serverPlayer, 30.0F, 30.0F);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void tick() {
        if (!this.level().isClientSide && this.pendingEquipmentReconcile) {
            reconcileEquipmentIfPending();
        }
        super.tick();
        if (this.level().isClientSide) {
            return;
        }
        if (this.equipmentSyncDirty) {
            this.equipmentSyncDirty = false;
            syncEquipmentToWorldData();
        }
        if (this.bubbleClearAtGameTime > 0L && this.level().getGameTime() >= this.bubbleClearAtGameTime) {
            this.entityData.set(DATA_BUBBLE_TEXT, "");
            this.bubbleClearAtGameTime = 0L;
        }
        if (this.gestureClearAtTick > 0 && this.tickCount >= this.gestureClearAtTick) {
            this.entityData.set(DATA_GESTURE_ID, GESTURE_NONE);
            this.entityData.set(DATA_GESTURE_DURATION_TICKS, 0);
            this.gestureClearAtTick = 0;
        }
        if (hasLookTarget()) {
            if (this.lookTargetUntilTick <= 0 || this.tickCount >= this.lookTargetUntilTick) {
                clearLookTarget();
            } else if (this.lookTargetEntityRef != null) {
                Entity tracked = this.lookTargetEntityRef.get();
                if (tracked == null || !tracked.isAlive() || tracked.isRemoved() || tracked.level() != this.level()) {
                    clearLookTarget();
                } else {
                    double tx = tracked.getX();
                    double ty = tracked.getEyeY();
                    double tz = tracked.getZ();
                    if (isValidLookTargetCoord(tx, ty, tz)) {
                        this.entityData.set(DATA_LOOK_TARGET_X, Double.doubleToRawLongBits(tx));
                        this.entityData.set(DATA_LOOK_TARGET_Y, Double.doubleToRawLongBits(ty));
                        this.entityData.set(DATA_LOOK_TARGET_Z, Double.doubleToRawLongBits(tz));
                    } else {
                        clearLookTarget();
                    }
                }
            }
        }
        if (isDialogueFocused()) {
            ServerPlayer owner = resolveOnlineOwner();
            if (owner == null
                    || !owner.isAlive()
                    || owner.level() != this.level()
                    || this.distanceToSqr(owner) > DIALOGUE_FOCUS_MAX_DIST_SQR) {
                this.entityData.set(DATA_DIALOGUE_FOCUSED, false);
            }
        }
        if (this.getTarget() != null && !isCurrentTargetEngageable()) {
            this.setTarget(null);
            this.getNavigation().stop();
        } else if (this.getTarget() == null && this.pendingHandoffTargetRef != null) {
            reconcilePendingHandoff();
        }
        refreshBusyInCombatData();
        if (this.tickCount % 40 == 0) {
            if (this.getHealth() < this.getMaxHealth() && this.isAlive() && resolveOnlineOwner() != null) {
                this.heal(1.0F);
            }
            enforceDuplicateGuard();
        }
    }

    private void enforceDuplicateGuard() {
        if (!this.isAlive() || this.isRemoved() || !(this.level() instanceof ServerLevel serverLevel)) {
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
                return;
            } else {
                worldData.setCompanionUuid(ownerId.get(), this.getUUID());
                // Promoted non-canonical entity: load authoritative gear instead of saving stale NBT.
                loadEquipmentFromWorldData(worldData, ownerId.get(), getActiveCharacter());
            }
        }
        syncPersistedCharacter(worldData, ownerId.get());
    }

    private void enterCombatAlert() {
        if (!MOOD_ALERT.equals(getActiveMoodId())) {
            this.entityData.set(DATA_MOOD_ID, MOOD_ALERT);
            this.combatOwnedAlert = true;
        }
    }

    private void clearCombatOwnedAlert() {
        if (this.combatOwnedAlert) {
            this.combatOwnedAlert = false;
            if (MOOD_ALERT.equals(getActiveMoodId())) {
                this.entityData.set(DATA_MOOD_ID, MOOD_CALM);
            }
        }
    }

    private void clearPendingHandoff() {
        this.pendingHandoffTargetRef = null;
        this.pendingHandoffUntilTick = 0;
    }

    private void abortPendingHandoff() {
        clearPendingHandoff();
        clearCombatOwnedAlert();
    }

    private boolean hasActivePendingHandoff() {
        return this.pendingHandoffTargetRef != null && this.tickCount < this.pendingHandoffUntilTick;
    }

    private void reconcilePendingHandoff() {
        if (this.pendingHandoffTargetRef == null) {
            return;
        }
        if (this.tickCount >= this.pendingHandoffUntilTick || getCompanionMode() == AriaCompanionMode.STAY) {
            abortPendingHandoff();
            return;
        }
        LivingEntity pending = this.pendingHandoffTargetRef.get();
        if (isPendingHandoffTargetValid(pending)) {
            return;
        }
        // One-shot fallback when the queued candidate drops before the deadline; never extends the window.
        LivingEntity replacement = selectCombatTarget();
        if (replacement != null && replacement != pending) {
            this.pendingHandoffTargetRef = new WeakReference<>(replacement);
        } else {
            abortPendingHandoff();
        }
    }

    @Override
    public void setTarget(LivingEntity target) {
        applyTarget(target, true);
    }

    private void applyTarget(LivingEntity target, boolean allowVictoryOrHandoff) {
        LivingEntity previousTarget = this.getTarget();
        LivingEntity resolvedTarget = target;
        if (resolvedTarget != null
                && (getCompanionMode() == AriaCompanionMode.STAY
                        || isProtectedFromAttack(resolvedTarget, resolveOnlineOwner()))) {
            resolvedTarget = null;
        }
        super.setTarget(resolvedTarget);
        if (this.level().isClientSide) {
            return;
        }
        LivingEntity currentTarget = this.getTarget();
        LivingEntity tracked = this.trackedCombatTargetRef != null ? this.trackedCombatTargetRef.get() : null;
        if (currentTarget != null) {
            boolean isValidHostile = currentTarget.isAlive()
                    && !currentTarget.isRemoved()
                    && !isProtectedFromAttack(currentTarget, resolveOnlineOwner());
            if (isValidHostile) {
                boolean wasInCombat = (previousTarget != null && previousTarget == tracked)
                        || hasActivePendingHandoff();
                clearPendingHandoff();
                this.trackedCombatTargetRef = new WeakReference<>(currentTarget);
                if (!wasInCombat) {
                    enterCombatAlert();
                    CompanionVoiceDispatcher.playCue(this, CompanionVoiceCue.COMBAT_START);
                }
            } else if (currentTarget != previousTarget) {
                this.trackedCombatTargetRef = null;
                abortPendingHandoff();
            }
        } else {
            this.trackedCombatTargetRef = null;
            if (!allowVictoryOrHandoff) {
                abortPendingHandoff();
            } else if (previousTarget != null && previousTarget == tracked) {
                LivingEntity next = selectCombatTarget();
                if (next != null && next != previousTarget) {
                    this.pendingHandoffTargetRef = new WeakReference<>(next);
                    this.pendingHandoffUntilTick = this.tickCount + PENDING_HANDOFF_TICKS;
                } else {
                    abortPendingHandoff();
                    if (previousTarget.isDeadOrDying()
                            || previousTarget.getRemovalReason() == RemovalReason.KILLED) {
                        triggerGesture(GESTURE_NOD, 18);
                        CompanionVoiceDispatcher.playCue(this, CompanionVoiceCue.COMBAT_DONE);
                    }
                }
            } else if (this.pendingHandoffTargetRef != null) {
                reconcilePendingHandoff();
            } else {
                clearCombatOwnedAlert();
            }
        }
        refreshBusyInCombatData();
    }

    @Override
    public boolean doHurtTarget(Entity target) {
        if (isProtectedFromAttack(target, resolveOnlineOwner())) {
            if (this.getTarget() == target) {
                this.setTarget(null);
            }
            refreshBusyInCombatData();
            return false;
        }
        if (!this.level().isClientSide && this.pendingEquipmentReconcile) {
            reconcileEquipmentIfPending();
        }
        boolean dealt = super.doHurtTarget(target);
        if (!this.level().isClientSide) {
            syncEquipmentToWorldData();
            if (dealt) {
                this.lastHostileCombatTick = this.tickCount;
                refreshBusyInCombatData();
            }
        }
        return dealt;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            if (!this.level().isClientSide && this.pendingEquipmentReconcile) {
                reconcileEquipmentIfPending();
            }
            boolean damaged = super.hurt(source, amount);
            if (!this.level().isClientSide) {
                syncEquipmentToWorldData();
            }
            return damaged;
        }
        if (isOwnerAttributedDamage(source)) {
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
        if (!this.level().isClientSide && this.pendingEquipmentReconcile) {
            reconcileEquipmentIfPending();
        }
        float before = this.getHealth() + this.getAbsorptionAmount();
        boolean damaged = super.hurt(source, Math.min(amount, MAX_HOSTILE_DAMAGE_PER_HIT));
        if (!this.level().isClientSide) {
            // Sync unconditionally after super.hurt so consumed Totems of Undying and any modded
            // in-hurt stack changes persist (vanilla LivingEntity.hurtArmor/hurtHelmet/hurtCurrentlyUsedShield are no-ops).
            syncEquipmentToWorldData();
        }
        if (damaged
                && !this.level().isClientSide
                && amount > 0.0F
                && (this.getHealth() + this.getAbsorptionAmount()) < before) {
            Entity attacker = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
            if (attacker instanceof LivingEntity livingAttacker
                    && livingAttacker != this
                    && !isOwnerAttributedEntity(livingAttacker)
                    && !isProtectedFromAttack(livingAttacker, resolveOnlineOwner())) {
                this.lastHostileCombatTick = this.tickCount;
                refreshBusyInCombatData();
                CompanionVoiceDispatcher.playCue(this, CompanionVoiceCue.HURT);
            }
        }
        return damaged;
    }

    @Override
    public boolean addEffect(MobEffectInstance effectInstance, Entity source) {
        if (shouldRejectEffect(effectInstance, source)) {
            return false;
        }
        return super.addEffect(effectInstance, source);
    }

    public boolean shouldRejectEffect(MobEffectInstance effectInstance, Entity source) {
        if (effectInstance == null || source == null) {
            return false;
        }
        if (effectInstance.getEffect().value().getCategory() != MobEffectCategory.HARMFUL) {
            return false;
        }
        return isOwnerAttributedEntity(source);
    }

    public boolean isOwnerAttributedDamage(DamageSource source) {
        if (source == null) {
            return false;
        }
        return isOwnerAttributedEntity(source.getEntity())
                || isOwnerAttributedEntity(source.getDirectEntity());
    }

    public boolean isOwnerAttributedEntity(Entity entity) {
        return isOwnerAttributedEntity(entity, 0);
    }

    private boolean isOwnerAttributedEntity(Entity entity, int depth) {
        if (entity == null || depth > MAX_ATTRIBUTION_DEPTH) {
            return false;
        }
        Optional<UUID> ownerIdOpt = getOwnerUuid();
        if (ownerIdOpt.isEmpty()) {
            return false;
        }
        UUID ownerId = ownerIdOpt.get();
        if (ownerId.equals(entity.getUUID())) {
            return true;
        }
        if (entity instanceof OwnableEntity ownable && ownerId.equals(ownable.getOwnerUUID())) {
            return true;
        }
        if (entity instanceof AbstractHorse horse && horse.isTamed() && ownerId.equals(horse.getOwnerUUID())) {
            return true;
        }
        if (entity instanceof TraceableEntity traceable) {
            Entity tracedOwner = traceable.getOwner();
            if (tracedOwner != null && tracedOwner != entity) {
                return isOwnerAttributedEntity(tracedOwner, depth + 1);
            }
        }
        return false;
    }

    public boolean isProtectedFromAttack(Entity target, ServerPlayer owner) {
        if (target == null || target == this) {
            return true;
        }
        if (target instanceof Player || target instanceof AriaCompanionEntity || target instanceof AbstractVillager) {
            return true;
        }
        if (target instanceof OwnableEntity ownable && ownable.getOwnerUUID() != null) {
            return true;
        }
        if (target instanceof AbstractHorse horse && horse.isTamed()) {
            return true;
        }
        if (target instanceof IronGolem golem && golem.isPlayerCreated()) {
            return true;
        }
        if (!(target instanceof Mob mob)) {
            return true;
        }
        if (!(target instanceof Enemy) && !(target instanceof NeutralMob)) {
            return !isActivelyHostileToProtected(mob, owner);
        }
        if (target instanceof NeutralMob neutral) {
            UUID angerTarget = neutral.getPersistentAngerTarget();
            boolean angryAtProtected = neutral.isAngry()
                    && (this.getUUID().equals(angerTarget)
                            || (owner != null && owner.getUUID().equals(angerTarget))
                            || neutral.isAngryAtAllPlayers(this.level()));
            if (!angryAtProtected && !isActivelyHostileToProtected(mob, owner)) {
                return true;
            }
        }
        if (target instanceof Piglin && !isActivelyHostileToProtected(mob, owner)) {
            return true;
        }
        if (target instanceof Spider spider
                && spider.getLightLevelDependentMagicValue() >= 0.5F
                && !isActivelyHostileToProtected(mob, owner)) {
            return true;
        }
        return false;
    }

    private boolean isActivelyHostileToProtected(Mob mob, ServerPlayer owner) {
        LivingEntity mobTarget = mob.getTarget();
        if (mobTarget == this || (owner != null && mobTarget == owner)) {
            return true;
        }
        if (this.getLastHurtByMob() == mob && isRecentHurt(this.tickCount, this.getLastHurtByMobTimestamp())) {
            return true;
        }
        return owner != null
                && owner.getLastHurtByMob() == mob
                && isRecentHurt(owner.tickCount, owner.getLastHurtByMobTimestamp());
    }

    private boolean isValidHostileTarget(LivingEntity candidate, ServerPlayer owner) {
        if (!(candidate instanceof Mob mob)) {
            return false;
        }
        if (!mob.isAlive() || mob.isRemoved() || mob.isInvulnerable() || mob.level() != this.level()) {
            return false;
        }
        return !isProtectedFromAttack(mob, owner);
    }

    private boolean isWithinFollowLeash(LivingEntity candidate, ServerPlayer owner) {
        return candidate.level() == owner.level() && candidate.distanceToSqr(owner) <= FOLLOW_COMBAT_LEASH_SQR;
    }

    private boolean isWithinIdleDefenseRange(LivingEntity candidate) {
        return candidate.level() == this.level() && candidate.distanceToSqr(this) <= IDLE_DEFENSE_RANGE_SQR;
    }

    private boolean isTargetingEntity(Mob mob, LivingEntity victim) {
        if (victim == null) {
            return false;
        }
        if (mob.getTarget() == victim) {
            return true;
        }
        return mob instanceof NeutralMob neutral
                && neutral.isAngry()
                && victim.getUUID().equals(neutral.getPersistentAngerTarget());
    }

    private boolean isDirectThreatToCompanion(LivingEntity candidate) {
        if (candidate instanceof Mob mob && isTargetingEntity(mob, this)) {
            return true;
        }
        return this.getLastHurtByMob() == candidate
                && isRecentHurt(this.tickCount, this.getLastHurtByMobTimestamp());
    }

    private static boolean isRecentHurt(int currentTick, int hurtTimestamp) {
        int elapsed = currentTick - hurtTimestamp;
        return elapsed >= 0 && elapsed <= RECENT_COMBAT_TICKS;
    }

    boolean isCurrentTargetEngageable() {
        return isTargetEngageable(this.getTarget());
    }

    private boolean isTargetEngageable(LivingEntity target) {
        AriaCompanionMode mode = getCompanionMode();
        if (mode == AriaCompanionMode.STAY || target == null) {
            return false;
        }
        ServerPlayer owner = resolveOnlineOwner();
        if (owner == null || !owner.isAlive()) {
            return false;
        }
        if (!isValidHostileTarget(target, owner)) {
            return false;
        }
        if (mode == AriaCompanionMode.FOLLOW) {
            if (owner.isSpectator() || owner.level() != this.level()) {
                return false;
            }
            return isWithinFollowLeash(target, owner)
                    && this.distanceToSqr(owner) <= FOLLOW_COMBAT_ENGAGE_OWNER_DIST_SQR;
        }
        return isWithinIdleDefenseRange(target) && isDirectThreatToCompanion(target);
    }

    // Mirrors selectCombatTarget()'s four FOLLOW threat branches without scanning the world.
    private boolean isFollowThreat(LivingEntity candidate, ServerPlayer owner) {
        if (candidate instanceof Mob mob && isTargetingEntity(mob, owner)) {
            return true;
        }
        if (owner.getLastHurtByMob() == candidate
                && isRecentHurt(owner.tickCount, owner.getLastHurtByMobTimestamp())) {
            return true;
        }
        if (candidate instanceof Enemy
                && owner.getLastHurtMob() == candidate
                && isRecentHurt(owner.tickCount, owner.getLastHurtMobTimestamp())) {
            return true;
        }
        return isDirectThreatToCompanion(candidate);
    }

    private boolean isPendingHandoffTargetValid(LivingEntity target) {
        if (!isTargetEngageable(target)) {
            return false;
        }
        if (getCompanionMode() != AriaCompanionMode.FOLLOW) {
            return true;
        }
        ServerPlayer owner = resolveOnlineOwner();
        return owner != null && isFollowThreat(target, owner);
    }

    LivingEntity selectCombatTarget() {
        AriaCompanionMode mode = getCompanionMode();
        if (mode == AriaCompanionMode.STAY || !(this.level() instanceof ServerLevel serverLevel)) {
            return null;
        }
        ServerPlayer owner = resolveOnlineOwner();
        if (owner == null || !owner.isAlive()) {
            return null;
        }
        if (mode == AriaCompanionMode.FOLLOW) {
            if (owner.isSpectator()
                    || owner.level() != serverLevel
                    || this.distanceToSqr(owner) > FOLLOW_COMBAT_ENGAGE_OWNER_DIST_SQR) {
                return null;
            }
            // 1. Mobs actively targeting owner within the 14-block leash.
            AABB leashBox = owner.getBoundingBox().inflate(FOLLOW_COMBAT_LEASH);
            List<Mob> targetingOwner = serverLevel.getEntitiesOfClass(
                    Mob.class,
                    leashBox,
                    mob -> isTargetingEntity(mob, owner)
                            && isValidHostileTarget(mob, owner)
                            && isWithinFollowLeash(mob, owner));
            if (!targetingOwner.isEmpty()) {
                targetingOwner.sort(Comparator.comparingDouble(mob -> mob.distanceToSqr(owner)));
                return targetingOwner.get(0);
            }
            // 2. Mob that recently hurt owner (<= 100 ticks).
            LivingEntity ownerHurtBy = owner.getLastHurtByMob();
            if (ownerHurtBy != null
                    && isRecentHurt(owner.tickCount, owner.getLastHurtByMobTimestamp())
                    && isValidHostileTarget(ownerHurtBy, owner)
                    && isWithinFollowLeash(ownerHurtBy, owner)) {
                return ownerHurtBy;
            }
            // 3. Enemy mob that owner recently attacked (<= 100 ticks), excluding calm neutrals & protected allies.
            LivingEntity ownerAttacked = owner.getLastHurtMob();
            if (ownerAttacked instanceof Enemy
                    && isRecentHurt(owner.tickCount, owner.getLastHurtMobTimestamp())
                    && isValidHostileTarget(ownerAttacked, owner)
                    && isWithinFollowLeash(ownerAttacked, owner)) {
                return ownerAttacked;
            }
            // 4. Self-defense against mobs that recently hurt or are actively targeting companion.
            LivingEntity selfHurtBy = this.getLastHurtByMob();
            if (selfHurtBy != null
                    && isRecentHurt(this.tickCount, this.getLastHurtByMobTimestamp())
                    && isValidHostileTarget(selfHurtBy, owner)
                    && isWithinFollowLeash(selfHurtBy, owner)) {
                return selfHurtBy;
            }
            List<Mob> targetingSelf = serverLevel.getEntitiesOfClass(
                    Mob.class,
                    leashBox,
                    mob -> isTargetingEntity(mob, this)
                            && isValidHostileTarget(mob, owner)
                            && isWithinFollowLeash(mob, owner));
            if (!targetingSelf.isEmpty()) {
                targetingSelf.sort(Comparator.comparingDouble(this::distanceToSqr));
                return targetingSelf.get(0);
            }
            return null;
        }

        // IDLE: defensive-only against direct hostile attackers within 8.0 blocks.
        LivingEntity selfHurtBy = this.getLastHurtByMob();
        if (selfHurtBy != null
                && isRecentHurt(this.tickCount, this.getLastHurtByMobTimestamp())
                && isValidHostileTarget(selfHurtBy, owner)
                && isWithinIdleDefenseRange(selfHurtBy)) {
            return selfHurtBy;
        }
        AABB defenseBox = this.getBoundingBox().inflate(IDLE_DEFENSE_RANGE);
        List<Mob> targetingSelf = serverLevel.getEntitiesOfClass(
                Mob.class,
                defenseBox,
                mob -> isTargetingEntity(mob, this)
                        && isValidHostileTarget(mob, owner)
                        && isWithinIdleDefenseRange(mob));
        if (!targetingSelf.isEmpty()) {
            targetingSelf.sort(Comparator.comparingDouble(this::distanceToSqr));
            return targetingSelf.get(0);
        }
        return null;
    }

    @Override
    public void lerpTo(double x, double y, double z, float yRot, float xRot, int steps) {
        // Snap immediately on far teleports (>8 blocks) so client-side 3-tick interpolation
        // never drags the companion from stale pre-teleport coordinates.
        if (Double.isFinite(x)
                && Double.isFinite(y)
                && Double.isFinite(z)
                && this.distanceToSqr(x, y, z) > FAR_TELEPORT_SNAP_DISTANCE_SQR) {
            float safeYRot = Float.isFinite(yRot) ? yRot : this.getYRot();
            float safeXRot = Float.isFinite(xRot) ? xRot : this.getXRot();
            this.setPos(x, y, z);
            this.setRot(safeYRot, safeXRot);
            this.setOldPosAndRot();
            super.lerpTo(x, y, z, safeYRot, safeXRot, 0);
            return;
        }
        super.lerpTo(x, y, z, yRot, xRot, steps);
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public boolean canBeLeashed() {
        return false;
    }

    @Override
    public boolean canPickUpLoot() {
        return false;
    }

    @Override
    protected boolean shouldDropLoot() {
        return false;
    }

    @Override
    protected void dropEquipment() {
        // Keep-on-death: canonical equipment lives in AriaWorldData and never drops on the ground.
    }

    @Override
    protected void dropAllDeathLoot(ServerLevel level, DamageSource damageSource) {
        // Keep-on-death: suppress all death drops so equipped gear can never be duplicated.
    }

    @Override
    public void die(DamageSource damageSource) {
        if (!this.level().isClientSide) {
            reconcileEquipmentIfPending();
            syncEquipmentToWorldData();
        }
        super.die(damageSource);
        if (!this.level().isClientSide) {
            syncEquipmentToWorldData();
            if (!this.isAlive() || this.dead) {
                closeOpenEquipmentMenus();
            }
        }
    }

    @Override
    public void setItemSlot(EquipmentSlot slot, ItemStack stack) {
        if (!this.suppressEquipmentSync && this.pendingEquipmentReconcile) {
            reconcileEquipmentIfPending();
        }
        super.setItemSlot(slot, stack);
        if (!this.suppressEquipmentSync && AriaWorldData.isCompanionEquipmentSlot(slot)) {
            syncEquipmentToWorldData();
        }
    }

    @Override
    public boolean equipmentHasChanged(ItemStack oldItem, ItemStack newItem) {
        boolean changed = super.equipmentHasChanged(oldItem, newItem);
        if (changed && !this.level().isClientSide && !this.suppressEquipmentSync && !this.pendingEquipmentReconcile) {
            this.equipmentSyncDirty = true;
        }
        return changed;
    }

    @Override
    public void onEquippedItemBroken(Item item, EquipmentSlot slot) {
        super.onEquippedItemBroken(item, slot);
        // ItemStack.hurtAndBreak shrinks the stack before invoking this callback; persist breaks immediately.
        if (!this.level().isClientSide
                && !this.suppressEquipmentSync
                && !this.pendingEquipmentReconcile
                && AriaWorldData.isCompanionEquipmentSlot(slot)) {
            syncEquipmentToWorldData();
        }
    }

    public boolean isCanonicalCompanion() {
        return resolveCanonicalContext() != null;
    }

    private CanonicalContext resolveCanonicalContext() {
        if (this.isRemoved() || !(this.level() instanceof ServerLevel serverLevel)) {
            return null;
        }
        MinecraftServer server = serverLevel.getServer();
        if (server == null) {
            return null;
        }
        Optional<UUID> ownerOpt = getOwnerUuid();
        if (ownerOpt.isEmpty()) {
            return null;
        }
        UUID ownerUuid = ownerOpt.get();
        AriaWorldData worldData = AriaWorldData.get(server);
        if (!worldData.getCompanionUuid(ownerUuid).map(this.getUUID()::equals).orElse(false)) {
            return null;
        }
        return new CanonicalContext(worldData, ownerUuid);
    }

    private void syncPersistedCharacter(AriaWorldData worldData, UUID ownerUuid) {
        PlanningCompanionId persisted = worldData.getActiveCharacter(ownerUuid);
        if (persisted != getActiveCharacter()) {
            setActiveCharacter(persisted);
        }
    }

    public static boolean openEquipmentMenuFor(ServerPlayer player) {
        if (player == null || player.isSpectator() || !player.isAlive() || player.isRemoved()) {
            return false;
        }
        ServerLevel playerLevel = player.serverLevel();
        if (playerLevel == null || playerLevel.getServer() == null) {
            return false;
        }
        Optional<AriaCompanionEntity> companionOpt =
                findOrDeduplicateCompanion(playerLevel.getServer(), player.getUUID());
        if (companionOpt.isEmpty()) {
            player.displayClientMessage(
                    Component.translatableWithFallback(EQUIPMENT_UNAVAILABLE_KEY, EQUIPMENT_UNAVAILABLE_FALLBACK),
                    true);
            return false;
        }
        return companionOpt.get().openEquipmentMenu(player);
    }

    public boolean openEquipmentMenu(ServerPlayer player) {
        if (player == null || player.isSpectator() || !player.isAlive() || player.isRemoved()) {
            return false;
        }
        if (!(this.level() instanceof ServerLevel serverLevel) || serverLevel.getServer() == null) {
            return false;
        }
        Optional<UUID> ownerOpt = getOwnerUuid();
        if (ownerOpt.isEmpty() || !ownerOpt.get().equals(player.getUUID())) {
            return false;
        }
        if (!this.isAlive() || this.isRemoved() || !isCanonicalCompanion() || player.level() != this.level()) {
            player.displayClientMessage(
                    Component.translatableWithFallback(EQUIPMENT_UNAVAILABLE_KEY, EQUIPMENT_UNAVAILABLE_FALLBACK),
                    true);
            return false;
        }
        bindFakeOwnerIfApplicable(player);
        reconcileEquipmentIfPending();
        syncPersistedCharacter(AriaWorldData.get(serverLevel.getServer()), ownerOpt.get());
        if (isBusyInCombat()) {
            player.displayClientMessage(
                    Component.translatableWithFallback(
                            BUSY_MESSAGE_KEY,
                            BUSY_MESSAGE_FALLBACK,
                            getActiveCharacter().displayName()),
                    true);
            return false;
        }
        if (this.distanceToSqr(player) > EQUIPMENT_INTERACT_MAX_DIST_SQR) {
            player.displayClientMessage(
                    Component.translatableWithFallback(
                            EQUIPMENT_TOO_FAR_KEY,
                            EQUIPMENT_TOO_FAR_FALLBACK,
                            getActiveCharacter().displayName()),
                    true);
            return false;
        }
        Component title = Component.translatableWithFallback(
                EQUIPMENT_TITLE_KEY, EQUIPMENT_TITLE_FALLBACK, getActiveCharacter().displayName());
        MenuProvider provider = new SimpleMenuProvider(
                (containerId, playerInventory, ignored) ->
                        new CompanionEquipmentMenu(containerId, playerInventory, this),
                title);
        return player.openMenu(provider, buf -> buf.writeVarInt(this.getId())).isPresent();
    }

    void syncEquipmentToWorldData() {
        syncEquipmentToWorldData(getActiveCharacter());
    }

    private void syncEquipmentToWorldData(PlanningCompanionId character) {
        if (this.suppressEquipmentSync) {
            return;
        }
        CanonicalContext ctx = resolveCanonicalContext();
        if (ctx == null) {
            return;
        }
        EnumMap<EquipmentSlot, ItemStack> snapshot = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
            ItemStack stack = this.getItemBySlot(slot);
            if (stack != null && !stack.isEmpty()) {
                snapshot.put(slot, stack);
            }
        }
        ctx.worldData().setCompanionEquipment(ctx.ownerUuid(), character, snapshot);
    }

    private void reconcileEquipmentIfPending() {
        if (!this.pendingEquipmentReconcile || this.suppressEquipmentSync) {
            return;
        }
        this.pendingEquipmentReconcile = false;
        CanonicalContext ctx = resolveCanonicalContext();
        if (ctx == null) {
            return;
        }
        // Load unconditionally so an all-empty AriaWorldData row clears stale chunk NBT instead of resurrecting gear.
        loadEquipmentFromWorldData(ctx.worldData(), ctx.ownerUuid(), getActiveCharacter());
    }

    private void loadEquipmentFromWorldData(
            AriaWorldData worldData, UUID ownerUuid, PlanningCompanionId character) {
        Map<EquipmentSlot, ItemStack> saved = worldData.getCompanionEquipment(ownerUuid, character);
        boolean prevSuppress = this.suppressEquipmentSync;
        this.suppressEquipmentSync = true;
        try {
            for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
                ItemStack desired = saved.getOrDefault(slot, ItemStack.EMPTY);
                if (!ItemStack.matches(this.getItemBySlot(slot), desired)) {
                    super.setItemSlot(slot, desired);
                }
            }
            zeroEquipmentDropChances();
        } finally {
            this.suppressEquipmentSync = prevSuppress;
        }
        this.pendingEquipmentReconcile = false;
        this.equipmentSyncDirty = false;
    }

    private void zeroEquipmentDropChances() {
        for (EquipmentSlot slot : AriaWorldData.COMPANION_EQUIPMENT_SLOTS) {
            this.setDropChance(slot, 0.0F);
        }
    }

    private void closeOpenEquipmentMenus() {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        MinecraftServer server = serverLevel.getServer();
        if (server == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.containerMenu instanceof CompanionEquipmentMenu menu && menu.isViewing(this)) {
                player.closeContainer();
            }
        }
        ServerPlayer owner = resolveOnlineOwner();
        if (owner != null && owner.containerMenu instanceof CompanionEquipmentMenu menu && menu.isViewing(this)) {
            owner.closeContainer();
        }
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
        Optional<UUID> previousCanonical = worldData.getCompanionUuid(ownerUuid);
        AriaWorldData.DuplicateResolution resolution = worldData.resolveDuplicates(ownerUuid, foundUuids);
        AriaCompanionEntity canonical = null;
        for (AriaCompanionEntity candidate : found) {
            if (resolution.canonicalUuid().map(id -> id.equals(candidate.getUUID())).orElse(false)) {
                canonical = candidate;
            } else if (resolution.duplicatesToDiscard().contains(candidate.getUUID())) {
                candidate.discard();
            }
        }
        if (canonical != null && !previousCanonical.map(canonical.getUUID()::equals).orElse(false)) {
            // Promoted non-canonical entity: load authoritative gear instead of saving stale NBT.
            canonical.loadEquipmentFromWorldData(worldData, ownerUuid, canonical.getActiveCharacter());
            canonical.syncPersistedCharacter(worldData, ownerUuid);
        }
        return Optional.ofNullable(canonical);
    }

    public static SummonResult summonOrRecall(ServerPlayer player) {
        if (player == null) {
            return new SummonResult(null, false, false);
        }
        ServerLevel targetLevel = player.serverLevel();
        MinecraftServer server = targetLevel.getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        UUID ownerUuid = player.getUUID();
        AriaCompanionMode persistedMode = worldData.getCompanionMode(ownerUuid);
        PlanningCompanionId persistedCharacter = worldData.getActiveCharacter(ownerUuid);
        Optional<Vec3> safePosOpt = findSafeSummonPositionNear(targetLevel, player);

        Optional<AriaCompanionEntity> existingOpt = findOrDeduplicateCompanion(server, ownerUuid);
        if (safePosOpt.isEmpty()) {
            // Never teleport an existing companion into danger or force-spawn a new one at an unsafe position.
            existingOpt.ifPresent(existing -> existing.bindFakeOwnerIfApplicable(player));
            return new SummonResult(existingOpt.orElse(null), false, false);
        }
        Vec3 safePos = safePosOpt.get();

        if (existingOpt.isPresent()) {
            AriaCompanionEntity existing = existingOpt.get();
            UUID entityId = existing.getUUID();
            existing.reconcileEquipmentIfPending();
            existing.syncEquipmentToWorldData();
            if (existing.isPassenger()) {
                existing.stopRiding();
            }
            boolean movedOk = existing.teleportTo(
                    targetLevel, safePos.x, safePos.y, safePos.z, Set.of(), player.getYRot() + 180.0F, 0.0F);
            if (!movedOk) {
                existing.bindFakeOwnerIfApplicable(player);
                return new SummonResult(existing, false, false);
            }
            Entity moved = targetLevel.getEntity(entityId);
            AriaCompanionEntity active = (moved instanceof AriaCompanionEntity c) ? c : existing;
            worldData.setCompanionUuid(ownerUuid, active.getUUID());
            active.setOwnerUuid(ownerUuid);
            active.bindFakeOwnerIfApplicable(player);
            active.reconcileEquipmentIfPending();
            active.setCompanionMode(persistedMode);
            active.setActiveCharacter(persistedCharacter);
            if (active != existing) {
                active.loadEquipmentFromWorldData(worldData, ownerUuid, persistedCharacter);
            }
            active.getNavigation().stop();
            active.resetFallDistance();
            active.clearLookTarget();
            active.triggerLookAtPlayer(80);
            active.triggerGesture(GESTURE_WAVE, 22);
            CompanionVoiceDispatcher.playCue(active, CompanionVoiceCue.GREET);
            return new SummonResult(active, false, true);
        }

        AriaCompanionEntity spawned = AriaEntities.ARIA_COMPANION.get().create(targetLevel);
        if (spawned == null) {
            throw new IllegalStateException("Failed to create AriaCompanionEntity");
        }
        spawned.moveTo(safePos.x, safePos.y, safePos.z, player.getYRot() + 180.0F, 0.0F);
        spawned.setOwnerUuid(ownerUuid);
        spawned.bindFakeOwnerIfApplicable(player);
        spawned.setActiveCharacter(persistedCharacter);
        spawned.setPersistenceRequired();
        spawned.setCompanionMode(persistedMode);
        // Load persisted equipment before marking canonical and spawning so empty slots never wipe AriaWorldData.
        spawned.loadEquipmentFromWorldData(worldData, ownerUuid, persistedCharacter);
        worldData.setCompanionUuid(ownerUuid, spawned.getUUID());
        spawned.triggerLookAtPlayer(80);
        targetLevel.addFreshEntity(spawned);
        spawned.triggerGesture(GESTURE_WAVE, 22);
        CompanionVoiceDispatcher.playCue(spawned, CompanionVoiceCue.GREET);
        return new SummonResult(spawned, true, true);
    }

    /**
     * Safely relocates an already-loaded, surviving companion to a safe landing spot near {@code player},
     * preserving original UUID, remaining health, and companion mode.
     * Never clones/spawns a replacement entity when unloaded or dead, and never force-loads chunks.
     */
    public static SummonResult relocateSurvivingCompanion(ServerPlayer player) {
        if (player == null) {
            return new SummonResult(null, false, false);
        }
        ServerLevel targetLevel = player.serverLevel();
        MinecraftServer server = targetLevel.getServer();
        UUID ownerUuid = player.getUUID();

        Optional<AriaCompanionEntity> existingOpt = findOrDeduplicateCompanion(server, ownerUuid);
        if (existingOpt.isEmpty()) {
            return new SummonResult(null, false, false);
        }

        AriaCompanionEntity existing = existingOpt.get();
        existing.bindFakeOwnerIfApplicable(player);

        Optional<Vec3> safePosOpt = findSafePositionNearSafe(targetLevel, player);
        if (safePosOpt.isEmpty()) {
            return new SummonResult(existing, false, false);
        }

        Vec3 safePos = safePosOpt.get();
        UUID entityId = existing.getUUID();
        AriaCompanionMode preservedMode = existing.getCompanionMode();
        existing.reconcileEquipmentIfPending();
        existing.syncEquipmentToWorldData();
        if (existing.isPassenger()) {
            existing.stopRiding();
        }
        boolean movedOk = existing.teleportTo(
                targetLevel, safePos.x, safePos.y, safePos.z, Set.of(), player.getYRot() + 180.0F, 0.0F);
        if (!movedOk) {
            return new SummonResult(existing, false, false);
        }
        Entity moved = targetLevel.getEntity(entityId);
        AriaCompanionEntity active = (moved instanceof AriaCompanionEntity c) ? c : existing;
        AriaWorldData worldData = AriaWorldData.get(server);
        worldData.setCompanionUuid(ownerUuid, active.getUUID());
        active.setOwnerUuid(ownerUuid);
        active.bindFakeOwnerIfApplicable(player);
        active.setCompanionMode(preservedMode);
        if (active != existing) {
            active.loadEquipmentFromWorldData(worldData, ownerUuid, active.getActiveCharacter());
        }
        active.getNavigation().stop();
        active.resetFallDistance();
        active.clearLookTarget();
        active.triggerLookAtPlayer(80);
        return new SummonResult(active, false, true);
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
        companion.bindFakeOwnerIfApplicable(player);
        return switch (action) {
            case FOLLOW -> {
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                worldData.setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);
                companion.triggerLookAtPlayer(60);
                companion.triggerGesture(GESTURE_NOD, 16);
                CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM);
                companion.appliedActionCount++;
                yield true;
            }
            case STAY -> {
                companion.setCompanionMode(AriaCompanionMode.STAY);
                worldData.setCompanionMode(ownerUuid, AriaCompanionMode.STAY);
                companion.getNavigation().stop();
                companion.triggerLookAtPlayer(60);
                companion.triggerGesture(GESTURE_NOD, 16);
                CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM);
                companion.appliedActionCount++;
                yield true;
            }
            case LOOK_AT_PLAYER -> {
                companion.clearLookTarget();
                companion.triggerLookAtPlayer(100);
                companion.getLookControl().setLookAt(player, 30.0F, 30.0F);
                companion.appliedActionCount++;
                yield true;
            }
            case NONE -> false;
        };
    }

    public static Optional<Vec3> findSafePositionNearSafe(ServerLevel level, ServerPlayer player) {
        if (level == null || player == null) {
            return Optional.empty();
        }
        BlockPos origin = player.blockPosition();
        Vec3 look = player.getLookAngle();
        List<int[]> offsets = buildSafeLandingOffsets(look.x, look.z);
        return findFirstSafeCandidate(level, origin, offsets, null, null, false);
    }

    /**
     * Finds a safe landing spot for explicit summon/recall within Chebyshev radius 3,
     * preferring front-flanks with unobstructed block line of sight from the player's eye
     * before falling back to safe spots without LOS.
     */
    public static Optional<Vec3> findSafeSummonPositionNear(ServerLevel level, ServerPlayer player) {
        if (level == null || player == null) {
            return Optional.empty();
        }
        BlockPos origin = player.blockPosition();
        Vec3 look = player.getLookAngle();
        List<int[]> offsets = buildExplicitSummonOffsets(look.x, look.z);
        Vec3 playerEye = player.getEyePosition();
        if (isFiniteVec3(playerEye)) {
            Optional<Vec3> visiblePos =
                    findFirstSafeCandidate(level, origin, offsets, player, playerEye, true);
            if (visiblePos.isPresent()) {
                return visiblePos;
            }
        }
        return findFirstSafeCandidate(level, origin, offsets, null, null, false);
    }

    private static Optional<Vec3> findFirstSafeCandidate(
            ServerLevel level,
            BlockPos origin,
            List<int[]> offsets,
            ServerPlayer player,
            Vec3 playerEye,
            boolean requireLos) {
        for (int[] offset : offsets) {
            for (int dy : LANDING_Y_OFFSETS) {
                BlockPos candidate = origin.offset(offset[0], dy, offset[1]);
                if (!isSafeStandPos(level, candidate)) {
                    continue;
                }
                if (requireLos && !hasUnobstructedSummonSight(level, player, playerEye, candidate)) {
                    continue;
                }
                return Optional.of(new Vec3(candidate.getX() + 0.5D, candidate.getY(), candidate.getZ() + 0.5D));
            }
        }
        return Optional.empty();
    }

    private static boolean hasUnobstructedSummonSight(
            ServerLevel level, ServerPlayer player, Vec3 playerEye, BlockPos candidate) {
        if (level == null || player == null || !isFiniteVec3(playerEye) || candidate == null) {
            return false;
        }
        Vec3 targetEye = new Vec3(
                candidate.getX() + 0.5D,
                candidate.getY() + SUMMON_TARGET_EYE_OFFSET_Y,
                candidate.getZ() + 0.5D);
        boolean[] hitUnloaded = new boolean[1];
        HitResult hit = GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                level,
                player,
                playerEye,
                targetEye,
                ClipContext.Block.COLLIDER,
                hitUnloaded);
        return !hitUnloaded[0] && hit != null && hit.getType() == HitResult.Type.MISS;
    }

    private static boolean isFiniteVec3(Vec3 vec) {
        return vec != null && Double.isFinite(vec.x) && Double.isFinite(vec.y) && Double.isFinite(vec.z);
    }

    /**
     * Compatibility wrapper delegating to {@link #findSafePositionNearSafe(ServerLevel, ServerPlayer)}.
     * Returns {@code null} instead of falling back to an unsafe {@code player.position()}.
     */
    public static Vec3 findSafePositionNear(ServerLevel level, ServerPlayer player) {
        return findSafePositionNearSafe(level, player).orElse(null);
    }

    /**
     * Builds deterministic horizontal candidate offsets within Chebyshev radius 2 (excluding {0, 0}),
     * prioritizing flanks and rear-flanks while pushing crosshair-center positions to last resort.
     */
    static List<int[]> buildSafeLandingOffsets(double lookX, double lookZ) {
        double[] dir = normalizeHorizontalLook(lookX, lookZ);
        double fx = dir[0];
        double fz = dir[1];

        record RankedOffset(int dx, int dz, int tier, double primaryMetric, double cosAngle) {}
        List<RankedOffset> ranked = new ArrayList<>(24);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                double dist = Math.hypot(dx, dz);
                double cosAngle = (dx * fx + dz * fz) / dist;
                int tier;
                double primaryMetric;
                if (cosAngle <= 0.15D && cosAngle >= -0.90D) {
                    tier = 0;
                    primaryMetric = Math.abs(dist - 2.0D);
                } else if (cosAngle < -0.90D) {
                    tier = 1;
                    primaryMetric = Math.abs(dist - 2.0D);
                } else if (cosAngle < 0.85D) {
                    tier = 2;
                    primaryMetric = cosAngle;
                } else {
                    tier = 3;
                    primaryMetric = cosAngle;
                }
                ranked.add(new RankedOffset(dx, dz, tier, primaryMetric, cosAngle));
            }
        }

        ranked.sort(Comparator.comparingInt(RankedOffset::tier)
                .thenComparingDouble(RankedOffset::primaryMetric)
                .thenComparingDouble(RankedOffset::cosAngle)
                .thenComparingInt(o -> Math.abs(o.dx()) + Math.abs(o.dz()))
                .thenComparingInt(RankedOffset::dx)
                .thenComparingInt(RankedOffset::dz));

        List<int[]> result = new ArrayList<>(ranked.size());
        for (RankedOffset item : ranked) {
            result.add(new int[] {item.dx(), item.dz()});
        }
        return result;
    }

    /**
     * Builds deterministic horizontal candidate offsets within Chebyshev radius 3 (excluding {0, 0})
     * for explicit summon/recall: prefers front-flank ({@code cosAngle} in {@code [0.60, 0.90]})
     * near 2.5 blocks (closer to front first on ties), then direct front ({@code > 0.90}),
     * then side ({@code [-0.25, 0.60)}), then rear ({@code < -0.25}).
     */
    static List<int[]> buildExplicitSummonOffsets(double lookX, double lookZ) {
        double[] dir = normalizeHorizontalLook(lookX, lookZ);
        double fx = dir[0];
        double fz = dir[1];

        record RankedSummonOffset(
                int dx, int dz, int tier, double primaryMetric, double secondaryAngleMetric) {}
        List<RankedSummonOffset> ranked = new ArrayList<>(48);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                double dist = Math.hypot(dx, dz);
                double cosAngle = (dx * fx + dz * fz) / dist;
                int tier;
                double secondaryAngleMetric;
                if (cosAngle >= 0.60D && cosAngle <= 0.90D) {
                    tier = 0;
                    secondaryAngleMetric = -cosAngle;
                } else if (cosAngle > 0.90D) {
                    tier = 1;
                    secondaryAngleMetric = cosAngle;
                } else if (cosAngle >= -0.25D) {
                    tier = 2;
                    secondaryAngleMetric = -cosAngle;
                } else {
                    tier = 3;
                    secondaryAngleMetric = -cosAngle;
                }
                double primaryMetric = Math.abs(dist - 2.5D);
                ranked.add(new RankedSummonOffset(dx, dz, tier, primaryMetric, secondaryAngleMetric));
            }
        }

        ranked.sort(Comparator.comparingInt(RankedSummonOffset::tier)
                .thenComparingDouble(RankedSummonOffset::primaryMetric)
                .thenComparingDouble(RankedSummonOffset::secondaryAngleMetric)
                .thenComparingInt(o -> Math.abs(o.dx()) + Math.abs(o.dz()))
                .thenComparingInt(RankedSummonOffset::dx)
                .thenComparingInt(RankedSummonOffset::dz));

        List<int[]> result = new ArrayList<>(ranked.size());
        for (RankedSummonOffset item : ranked) {
            result.add(new int[] {item.dx(), item.dz()});
        }
        return result;
    }

    private static double[] normalizeHorizontalLook(double lookX, double lookZ) {
        double fx = Double.isFinite(lookX) ? lookX : 0.0D;
        double fz = Double.isFinite(lookZ) ? lookZ : 0.0D;
        double horizLen = Math.hypot(fx, fz);
        if (horizLen > 0.01D) {
            return new double[] {fx / horizLen, fz / horizLen};
        }
        return new double[] {1.0D, 0.0D};
    }

    public static boolean isSafeStandPos(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return false;
        }
        BlockPos below = pos.below();
        BlockPos above = pos.above();
        if (!level.isInWorldBounds(below)
                || !level.isInWorldBounds(pos)
                || !level.isInWorldBounds(above)) {
            return false;
        }
        if (!level.isLoaded(below) || !level.isLoaded(pos) || !level.isLoaded(above)) {
            return false;
        }
        BlockState belowState = level.getBlockState(below);
        BlockState feetState = level.getBlockState(pos);
        BlockState headState = level.getBlockState(above);
        if (isHazardousFloorBlock(belowState)) {
            return false;
        }
        if (!belowState.isFaceSturdy(level, below, Direction.UP)) {
            return false;
        }
        if (isHazardousOccupancyBlock(feetState) || isHazardousOccupancyBlock(headState)) {
            return false;
        }
        if (!feetState.getFluidState().isEmpty() || !headState.getFluidState().isEmpty()) {
            return false;
        }
        if (!feetState.getCollisionShape(level, pos).isEmpty()
                || !headState.getCollisionShape(level, above).isEmpty()) {
            return false;
        }
        return level.noCollision(companionStandingBox(pos));
    }

    static AABB companionStandingBox(BlockPos pos) {
        double cx = pos.getX() + 0.5D;
        double cz = pos.getZ() + 0.5D;
        double halfWidth = COMPANION_WIDTH * 0.5D;
        return new AABB(
                cx - halfWidth,
                pos.getY(),
                cz - halfWidth,
                cx + halfWidth,
                pos.getY() + COMPANION_HEIGHT,
                cz + halfWidth);
    }

    static boolean isHazardousFloorBlock(BlockState state) {
        if (state == null) {
            return true;
        }
        return state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(BlockTags.CAMPFIRES)
                || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE)
                || state.is(BlockTags.FIRE)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.POINTED_DRIPSTONE)
                || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.NETHER_PORTAL)
                || state.is(Blocks.END_PORTAL)
                || state.is(Blocks.END_GATEWAY)
                || state.is(BlockTags.PORTALS)
                || state.is(Blocks.LAVA)
                || state.getFluidState().is(FluidTags.LAVA);
    }

    static boolean isHazardousOccupancyBlock(BlockState state) {
        if (state == null) {
            return true;
        }
        return state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE)
                || state.is(BlockTags.FIRE)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(BlockTags.CAMPFIRES)
                || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.POINTED_DRIPSTONE)
                || state.is(Blocks.NETHER_PORTAL)
                || state.is(Blocks.END_PORTAL)
                || state.is(Blocks.END_GATEWAY)
                || state.is(BlockTags.PORTALS)
                || state.is(Blocks.COBWEB)
                || state.is(Blocks.MAGMA_BLOCK);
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

    private static final class CompanionTargetGoal extends Goal {
        private final AriaCompanionEntity companion;
        private LivingEntity pendingTarget;

        CompanionTargetGoal(AriaCompanionEntity companion) {
            this.companion = companion;
            this.setFlags(EnumSet.of(Flag.TARGET));
        }

        @Override
        public boolean canUse() {
            if (companion.getCompanionMode() == AriaCompanionMode.STAY) {
                return false;
            }
            if (companion.isCurrentTargetEngageable()) {
                return false;
            }
            LivingEntity selected = companion.selectCombatTarget();
            if (selected == null) {
                return false;
            }
            this.pendingTarget = selected;
            return true;
        }

        @Override
        public boolean canContinueToUse() {
            return companion.isCurrentTargetEngageable();
        }

        @Override
        public void start() {
            companion.setTarget(this.pendingTarget);
            this.pendingTarget = null;
        }

        @Override
        public void stop() {
            this.pendingTarget = null;
            if (!companion.isCurrentTargetEngageable()) {
                companion.setTarget(null);
            }
        }
    }

    private static final class CompanionMeleeAttackGoal extends Goal {
        private static final int ATTACK_INTERVAL_TICKS = 20;
        private static final int PATH_RECALC_TICKS = 6;

        private final AriaCompanionEntity companion;
        private final double speedModifier;
        private int recalcCooldown;
        private int attackCooldown;

        CompanionMeleeAttackGoal(AriaCompanionEntity companion, double speedModifier) {
            this.companion = companion;
            this.speedModifier = speedModifier;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public boolean canUse() {
            return companion.isCurrentTargetEngageable();
        }

        @Override
        public boolean canContinueToUse() {
            return companion.isCurrentTargetEngageable();
        }

        @Override
        public void start() {
            companion.setAggressive(true);
            this.recalcCooldown = 0;
            this.attackCooldown = 0;
        }

        @Override
        public void stop() {
            companion.setAggressive(false);
            companion.getNavigation().stop();
            if (!companion.isCurrentTargetEngageable()) {
                companion.setTarget(null);
            }
        }

        @Override
        public void tick() {
            LivingEntity target = companion.getTarget();
            if (target == null || !companion.isCurrentTargetEngageable()) {
                companion.setTarget(null);
                companion.getNavigation().stop();
                return;
            }
            companion.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (--this.recalcCooldown <= 0) {
                this.recalcCooldown = PATH_RECALC_TICKS;
                companion.getNavigation().moveTo(target, this.speedModifier);
            }
            this.attackCooldown = Math.max(this.attackCooldown - 1, 0);
            if (this.attackCooldown == 0
                    && companion.isWithinMeleeAttackRange(target)
                    && companion.getSensing().hasLineOfSight(target)) {
                this.attackCooldown = ATTACK_INTERVAL_TICKS;
                companion.swing(InteractionHand.MAIN_HAND);
                companion.doHurtTarget(target);
            }
        }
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
            if (owner == null
                    || owner != companion.resolveOnlineOwner()
                    || !owner.isAlive()
                    || owner.isSpectator()
                    || owner.level() != companion.level()) {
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
                Optional<Vec3> safeOpt = findSafePositionNearSafe(serverLevel, owner);
                if (safeOpt.isPresent()) {
                    Vec3 safe = safeOpt.get();
                    companion.teleportTo(safe.x, safe.y, safe.z);
                }
                companion.getNavigation().stop();
                return;
            }
            companion.getNavigation().moveTo(owner, speedModifier);
        }
    }

    private static final class LookAtWorldPointGoal extends Goal {
        private final AriaCompanionEntity companion;

        LookAtWorldPointGoal(AriaCompanionEntity companion) {
            this.companion = companion;
            this.setFlags(EnumSet.of(Flag.LOOK));
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public boolean canUse() {
            return companion.hasLookTarget() && !companion.isCurrentTargetEngageable();
        }

        @Override
        public boolean canContinueToUse() {
            return companion.hasLookTarget() && !companion.isCurrentTargetEngageable();
        }

        @Override
        public void tick() {
            if (companion.hasLookTarget()) {
                companion.getLookControl().setLookAt(
                        companion.getLookTargetX(),
                        companion.getLookTargetY(),
                        companion.getLookTargetZ(),
                        25.0F,
                        companion.getMaxHeadXRot());
            }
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
            if (companion.hasLookTarget()) {
                return false;
            }
            ServerPlayer resolved = companion.resolveOnlineOwner();
            if (resolved == null || !resolved.isAlive() || resolved.level() != companion.level()) {
                return false;
            }
            float effectiveMax = companion.isDialogueFocused() ? Math.max(maxDistance, 16.0F) : maxDistance;
            double maxSq = (double) (effectiveMax * effectiveMax);
            if (companion.distanceToSqr(resolved) > maxSq) {
                return false;
            }
            if (companion.isDialogueFocused() || companion.isActivelyLookingAtOwner()) {
                this.owner = resolved;
                return true;
            }
            return false;
        }

        @Override
        public boolean canContinueToUse() {
            if (companion.hasLookTarget()) {
                return false;
            }
            if (owner == null
                    || owner != companion.resolveOnlineOwner()
                    || !owner.isAlive()
                    || owner.level() != companion.level()) {
                return false;
            }
            float effectiveMax = companion.isDialogueFocused() ? Math.max(maxDistance, 16.0F) : maxDistance;
            double maxSq = (double) (effectiveMax * effectiveMax);
            return companion.distanceToSqr(owner) <= maxSq
                    && (companion.isDialogueFocused() || companion.isActivelyLookingAtOwner());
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

        private boolean isAllowedToIdleLook() {
            AriaCompanionMode mode = companion.getCompanionMode();
            if (mode != AriaCompanionMode.IDLE && mode != AriaCompanionMode.STAY) {
                return false;
            }
            return !companion.hasLookTarget()
                    && !companion.isDialogueFocused()
                    && !companion.isActivelyLookingAtOwner()
                    && !companion.isBusyInCombat();
        }

        @Override
        public boolean canUse() {
            if (!isAllowedToIdleLook()) {
                return false;
            }
            return companion.getRandom().nextFloat() < 0.02F;
        }

        @Override
        public boolean canContinueToUse() {
            return isAllowedToIdleLook() && this.lookTime >= 0;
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
