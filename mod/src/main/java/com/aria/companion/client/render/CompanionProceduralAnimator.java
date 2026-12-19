package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import java.util.UUID;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Pure-Java procedural living animation evaluator shared by {@link AriaHumanoidCompanionModel} and
 * {@link EmberCompanionModel}.
 *
 * <p>Evaluates idle breathing, smooth {@code partialTick}-safe head damping, ease-in/ease-out
 * gestures ({@code nod}, {@code head_tilt}, {@code wave}, {@code look_target},
 * {@code alert_stance}), gentle non-robotic idle waiting head scans, deterministic blink timing,
 * subtle mood &amp; client-thinking nuance, secondary hair/backpack sway, and combat/held-item safe
 * blending. Holds zero OpenGL or {@code Minecraft.getInstance()} dependencies so every curve can be
 * tested headlessly.
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionProceduralAnimator {

    /** Blink window length in ticks (4.5s at 20 TPS). */
    public static final float BLINK_WINDOW_TICKS = 90.0F;

    /** Minimum inter-blink interval in ticks (3.0s at 20 TPS). */
    public static final float BLINK_MIN_INTERVAL_TICKS = 60.0F;

    /** Maximum inter-blink interval in ticks (6.0s at 20 TPS). */
    public static final float BLINK_MAX_INTERVAL_TICKS = 120.0F;

    /** Single blink closure/open duration in ticks (~0.14s at 20 TPS). */
    public static final float BLINK_DURATION_TICKS = 2.8F;

    private static final float BLINK_WINDOW_BASE_OFFSET_TICKS = 20.0F;
    private static final float BLINK_WINDOW_JITTER_SPAN_TICKS = 30.0F;

    public static final float MAX_SMOOTHED_HEAD_YAW_DEG = 55.0F;
    public static final float MIN_SMOOTHED_HEAD_PITCH_DEG = -30.0F;
    public static final float MAX_SMOOTHED_HEAD_PITCH_DEG = 35.0F;

    static final float GESTURE_EASE_IN_FRACTION = 0.18F;
    static final float GESTURE_EASE_OUT_FRACTION = 0.24F;

    private static final float NORMAL_HEAD_RESPONSE_RATE = 0.28F;
    private static final float ALERT_HEAD_RESPONSE_RATE = 0.42F;
    private static final float IDLE_SCAN_RESPONSE_RATE = 0.30F;

    private static final float WAVE_LIFT_RAD = 2.35F;
    private static final float WAVE_ROLL_BASE_RAD = 0.38F;
    private static final float WAVE_ROLL_WAG_RAD = 0.22F;
    private static final float WAVE_YAW_BASE_RAD = 0.14F;
    private static final float WAVE_YAW_WAG_RAD = 0.06F;
    private static final float WAVE_BELOW_GATE_START_RAD = Mth.HALF_PI - 0.42F;
    private static final float WAVE_BELOW_GATE_END_RAD = Mth.HALF_PI - 0.20F;
    private static final float WAVE_ANIM_RAISE_END_RAD = Mth.HALF_PI + 0.45F;
    private static final float WAVE_RAISE_GATE_START_RAD = Mth.HALF_PI + 0.18F;
    private static final float WAVE_RAISE_GATE_END_RAD = Mth.HALF_PI + 0.48F;
    private static final float WAVE_CLEARANCE_YAW_CAP_RAD = 0.95F;

    private static final float MAX_HEAD_YAW_DELTA_RAD = deg(25.0F);
    private static final float MAX_HEAD_PITCH_DELTA_RAD = deg(25.0F);
    private static final float MAX_HEAD_ROLL_DELTA_RAD = deg(22.0F);
    private static final float MAX_VERTICAL_BOB = 0.35F;
    private static final float MAX_BODY_PITCH_DELTA_RAD = deg(12.0F);
    private static final float MAX_BODY_YAW_DELTA_RAD = deg(15.0F);
    private static final float MAX_BODY_ROLL_DELTA_RAD = deg(8.0F);
    private static final float MIN_ARM_PITCH_DELTA_RAD = deg(-150.0F);
    private static final float MAX_ARM_PITCH_DELTA_RAD = deg(35.0F);
    private static final float MAX_ARM_YAW_DELTA_RAD = deg(25.0F);
    private static final float MAX_ARM_ROLL_DELTA_RAD = deg(45.0F);
    private static final float MAX_HAIR_PITCH_DELTA_RAD = deg(6.0F);
    private static final float MAX_HAIR_ROLL_DELTA_RAD = deg(5.0F);
    private static final float MAX_BACKPACK_PITCH_DELTA_RAD = deg(5.0F);
    private static final float MAX_BACKPACK_ROLL_DELTA_RAD = deg(4.0F);

    private CompanionProceduralAnimator() {}

    /** Immutable snapshot of inputs needed to evaluate one animation frame headlessly. */
    @OnlyIn(Dist.CLIENT)
    public record AnimationInput(
            UUID entityUuid,
            float ageInTicks,
            float limbSwing,
            float limbSwingAmount,
            float horizontalSpeed,
            float targetHeadYawDeg,
            float targetHeadPitchDeg,
            AriaCompanionMode mode,
            String gestureId,
            int gestureNonce,
            int gestureDurationTicks,
            String moodId,
            boolean hasLookTarget,
            boolean dialogueFocused,
            boolean busyInCombat,
            boolean clientThinking,
            boolean hasMainHandItem,
            boolean hasOffhandItem,
            float attackTime,
            boolean crouching,
            boolean riding) {

        /** Deterministic fallback UUID used when callers omit or pass a {@code null} entity UUID. */
        public static final UUID DEFAULT_ENTITY_UUID = new UUID(0L, 1L);

        public AnimationInput {
            if (entityUuid == null) {
                entityUuid = DEFAULT_ENTITY_UUID;
            }
        }

        /** Creates a fluent builder pre-populated with calm idle defaults. */
        public static Builder builder() {
            return new Builder();
        }

        /**
         * Extracts an {@link AnimationInput} from a live {@link AriaCompanionEntity} using only the
         * frozen Wave 3A synced getters and standard entity state.
         */
        public static AnimationInput fromEntity(
                AriaCompanionEntity entity,
                float limbSwing,
                float limbSwingAmount,
                float ageInTicks,
                float netHeadYaw,
                float headPitch,
                float attackTime,
                boolean clientThinking) {
            if (entity == null) {
                return builder()
                        .ageInTicks(ageInTicks)
                        .limbSwing(limbSwing)
                        .limbSwingAmount(limbSwingAmount)
                        .targetHeadYawDeg(netHeadYaw)
                        .targetHeadPitchDeg(headPitch)
                        .attackTime(attackTime)
                        .clientThinking(clientThinking)
                        .build();
            }
            boolean rightMain = entity.getMainArm() == HumanoidArm.RIGHT;
            boolean hasRightItem = rightMain
                    ? !entity.getMainHandItem().isEmpty()
                    : !entity.getOffhandItem().isEmpty();
            boolean hasLeftItem = rightMain
                    ? !entity.getOffhandItem().isEmpty()
                    : !entity.getMainHandItem().isEmpty();
            Vec3 movement = entity.getDeltaMovement();
            float horizontalSpeed = movement == null ? 0.0F : (float) movement.horizontalDistance();
            return new AnimationInput(
                    entity.getUUID(),
                    ageInTicks,
                    limbSwing,
                    limbSwingAmount,
                    horizontalSpeed,
                    netHeadYaw,
                    headPitch,
                    entity.getCompanionMode(),
                    entity.getActiveGestureId(),
                    entity.getGestureTriggerNonce(),
                    entity.getGestureDurationTicks(),
                    entity.getActiveMoodId(),
                    entity.hasLookTarget(),
                    entity.isDialogueFocused(),
                    entity.isBusyInCombat(),
                    clientThinking,
                    hasRightItem,
                    hasLeftItem,
                    attackTime,
                    entity.isCrouching(),
                    entity.isPassenger());
        }

        /** Fluent builder for concise test and caller construction. */
        @OnlyIn(Dist.CLIENT)
        public static final class Builder {
            private UUID entityUuid = DEFAULT_ENTITY_UUID;
            private float ageInTicks = 0.0F;
            private float limbSwing = 0.0F;
            private float limbSwingAmount = 0.0F;
            private float horizontalSpeed = 0.0F;
            private float targetHeadYawDeg = 0.0F;
            private float targetHeadPitchDeg = 0.0F;
            private AriaCompanionMode mode = AriaCompanionMode.IDLE;
            private String gestureId = AriaCompanionEntity.GESTURE_NONE;
            private int gestureNonce = 0;
            private int gestureDurationTicks = 0;
            private String moodId = AriaCompanionEntity.MOOD_CALM;
            private boolean hasLookTarget = false;
            private boolean dialogueFocused = false;
            private boolean busyInCombat = false;
            private boolean clientThinking = false;
            private boolean hasMainHandItem = false;
            private boolean hasOffhandItem = false;
            private float attackTime = 0.0F;
            private boolean crouching = false;
            private boolean riding = false;

            public Builder entityUuid(UUID value) {
                this.entityUuid = value != null ? value : DEFAULT_ENTITY_UUID;
                return this;
            }

            public Builder ageInTicks(float value) {
                this.ageInTicks = value;
                return this;
            }

            public Builder limbSwing(float value) {
                this.limbSwing = value;
                return this;
            }

            public Builder limbSwingAmount(float value) {
                this.limbSwingAmount = value;
                return this;
            }

            public Builder horizontalSpeed(float value) {
                this.horizontalSpeed = value;
                return this;
            }

            public Builder targetHeadYawDeg(float value) {
                this.targetHeadYawDeg = value;
                return this;
            }

            public Builder targetHeadPitchDeg(float value) {
                this.targetHeadPitchDeg = value;
                return this;
            }

            public Builder mode(AriaCompanionMode value) {
                this.mode = value;
                return this;
            }

            public Builder gesture(String id, int nonce, int durationTicks) {
                this.gestureId = id;
                this.gestureNonce = nonce;
                this.gestureDurationTicks = durationTicks;
                return this;
            }

            public Builder moodId(String value) {
                this.moodId = value;
                return this;
            }

            public Builder hasLookTarget(boolean value) {
                this.hasLookTarget = value;
                return this;
            }

            public Builder dialogueFocused(boolean value) {
                this.dialogueFocused = value;
                return this;
            }

            public Builder busyInCombat(boolean value) {
                this.busyInCombat = value;
                return this;
            }

            public Builder clientThinking(boolean value) {
                this.clientThinking = value;
                return this;
            }

            public Builder hasMainHandItem(boolean value) {
                this.hasMainHandItem = value;
                return this;
            }

            public Builder hasOffhandItem(boolean value) {
                this.hasOffhandItem = value;
                return this;
            }

            public Builder attackTime(float value) {
                this.attackTime = value;
                return this;
            }

            public Builder crouching(boolean value) {
                this.crouching = value;
                return this;
            }

            public Builder riding(boolean value) {
                this.riding = value;
                return this;
            }

            public AnimationInput build() {
                return new AnimationInput(
                        entityUuid,
                        ageInTicks,
                        limbSwing,
                        limbSwingAmount,
                        horizontalSpeed,
                        targetHeadYawDeg,
                        targetHeadPitchDeg,
                        mode,
                        gestureId,
                        gestureNonce,
                        gestureDurationTicks,
                        moodId,
                        hasLookTarget,
                        dialogueFocused,
                        busyInCombat,
                        clientThinking,
                        hasMainHandItem,
                        hasOffhandItem,
                        attackTime,
                        crouching,
                        riding);
            }
        }
    }

    /**
     * Bounded, finite procedural animation output for a single frame.
     *
     * <p>All angles are in radians; {@code headBobY} and {@code armBobY} are in Minecraft model
     * units (16 units = 1 block).
     */
    @OnlyIn(Dist.CLIENT)
    public record PoseDelta(
            float smoothedHeadYawRad,
            float smoothedHeadPitchRad,
            float headYawDeltaRad,
            float headPitchDeltaRad,
            float headRollDeltaRad,
            float headBobY,
            float bodyPitchDeltaRad,
            float bodyYawDeltaRad,
            float bodyRollDeltaRad,
            float rightArmPitchDeltaRad,
            float rightArmYawDeltaRad,
            float rightArmRollDeltaRad,
            float leftArmPitchDeltaRad,
            float leftArmYawDeltaRad,
            float leftArmRollDeltaRad,
            float armBobY,
            float hairPitchDeltaRad,
            float hairRollDeltaRad,
            float backpackPitchDeltaRad,
            float backpackRollDeltaRad,
            float gestureWeight,
            float blinkAmount,
            float idleWeight,
            boolean waveRightArmActive,
            boolean waveLeftArmActive) {

        public static final PoseDelta ZERO = new PoseDelta(
                0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F,
                0.0F, 0.0F, 0.0F,
                0.0F, 0.0F, 0.0F,
                0.0F, 0.0F, 0.0F,
                0.0F,
                0.0F, 0.0F, 0.0F, 0.0F,
                0.0F, 0.0F, 1.0F,
                false, false);

        public boolean isWavingArm() {
            return this.waveRightArmActive || this.waveLeftArmActive;
        }
    }

    /**
     * Evaluates procedural pose deltas for {@code input}, updating per-entity memory when provided
     * (or creating an ephemeral memory for stateless evaluation when {@code memory == null}).
     */
    public static PoseDelta evaluate(
            AnimationInput input, CompanionClientPoseState.EntityPoseMemory memory) {
        if (input == null) {
            return PoseDelta.ZERO;
        }

        CompanionClientPoseState.EntityPoseMemory poseMemory =
                memory != null ? memory : new CompanionClientPoseState.EntityPoseMemory(input.entityUuid());

        float safeAge = sanitizeFinite(input.ageInTicks());
        float safeLimbSwing = sanitizeFinite(input.limbSwing());
        float safeLimbSwingAmount = Mth.clamp(sanitizeFinite(input.limbSwingAmount()), 0.0F, 1.0F);
        float safeSpeed = Mth.clamp(sanitizeFinite(input.horizontalSpeed()), 0.0F, 10.0F);
        float clampedTargetYawDeg = Mth.clamp(
                sanitizeFinite(input.targetHeadYawDeg()),
                -MAX_SMOOTHED_HEAD_YAW_DEG,
                MAX_SMOOTHED_HEAD_YAW_DEG);
        float clampedTargetPitchDeg = Mth.clamp(
                sanitizeFinite(input.targetHeadPitchDeg()),
                MIN_SMOOTHED_HEAD_PITCH_DEG,
                MAX_SMOOTHED_HEAD_PITCH_DEG);
        float safeAttackTime = Mth.clamp(sanitizeFinite(input.attackTime()), 0.0F, 1.0F);

        AriaCompanionMode safeMode = input.mode() == null ? AriaCompanionMode.IDLE : input.mode();
        String normalizedMood = AriaCompanionEntity.normalizeMoodId(input.moodId());
        boolean attacking = safeAttackTime > 0.0F;
        boolean busyInCombat = input.busyInCombat();
        boolean stayMode = safeMode == AriaCompanionMode.STAY;

        // 1. Frame dt & smooth partialTick-safe head damping.
        float dtTicks = poseMemory.advanceFrameAndComputeDt(safeAge);
        float headResponseRate = (busyInCombat
                        || input.hasLookTarget()
                        || AriaCompanionEntity.MOOD_ALERT.equals(normalizedMood))
                ? ALERT_HEAD_RESPONSE_RATE
                : NORMAL_HEAD_RESPONSE_RATE;
        poseMemory.updateSmoothedHead(clampedTargetYawDeg, clampedTargetPitchDeg, dtTicks, headResponseRate);

        float smoothedHeadYawRad = deg(Mth.clamp(
                sanitizeFinite(poseMemory.smoothedHeadYawDeg()),
                -MAX_SMOOTHED_HEAD_YAW_DEG,
                MAX_SMOOTHED_HEAD_YAW_DEG));
        float smoothedHeadPitchRad = deg(Mth.clamp(
                sanitizeFinite(poseMemory.smoothedHeadPitchDeg()),
                MIN_SMOOTHED_HEAD_PITCH_DEG,
                MAX_SMOOTHED_HEAD_PITCH_DEG));

        // 2. Idle / movement blend weight (1.0 when standing still, 0.0 when running/sprinting).
        float speedFactor = Mth.clamp(Math.max(safeLimbSwingAmount, safeSpeed * 4.5F), 0.0F, 1.0F);
        float idleWeight = 1.0F - smoothstep(0.05F, 0.75F, speedFactor);
        float modeBreathScale = stayMode ? 0.85F : 1.0F;
        float breathScale = (0.28F + 0.72F * idleWeight) * modeBreathScale;

        // Arm attenuation for held items & combat swings so tools and attacks stay crisp.
        float rightArmItemScale = attacking ? 0.0F : (input.hasMainHandItem() ? 0.40F : 1.0F);
        float leftArmItemScale = attacking ? 0.0F : (input.hasOffhandItem() ? 0.40F : 1.0F);

        // Accumulators (all in radians / model units).
        float headYawDelta = 0.0F;
        float headPitchDelta = 0.0F;
        float headRollDelta = 0.0F;
        float headBobY = 0.0F;

        float bodyPitchDelta = 0.0F;
        float bodyYawDelta = 0.0F;
        float bodyRollDelta = 0.0F;

        float rightArmPitchDelta = 0.0F;
        float rightArmYawDelta = 0.0F;
        float rightArmRollDelta = 0.0F;
        float leftArmPitchDelta = 0.0F;
        float leftArmYawDelta = 0.0F;
        float leftArmRollDelta = 0.0F;
        float armBobY = 0.0F;

        // 3. Idle breathing (attenuated while walking/sprinting; 0 vertical bob at age == 0).
        // Arm pitch/roll breathing is intentionally omitted here because both base models already
        // apply it (HumanoidModel via AnimationUtils.bobModelPart, EmberCompanionModel via applyPose).
        float breathRate = (busyInCombat || AriaCompanionEntity.MOOD_ALERT.equals(normalizedMood))
                ? 0.14F
                : 0.085F;
        float breathSin = Mth.sin(safeAge * breathRate);

        bodyPitchDelta += breathSin * 0.022F * breathScale;
        headPitchDelta += -breathSin * 0.014F * breathScale;
        headBobY += -breathSin * 0.09F * breathScale;

        if (!attacking) {
            armBobY += -breathSin * 0.11F * breathScale;
            bodyRollDelta += Mth.sin(safeAge * 0.031F) * 0.015F * idleWeight;
        }

        // 4. Secondary motion for Ember's loose hair tufts & backpack rod (idle breath + lagged walk bob).
        float walkHairPitch = Mth.sin(safeLimbSwing * 1.3324F - 0.6F) * 0.045F * safeLimbSwingAmount;
        float walkHairRoll = Mth.sin(safeLimbSwing * 0.6662F - 0.4F) * 0.030F * safeLimbSwingAmount;
        float idleHairPitch = Mth.sin(safeAge * 0.085F - 0.5F) * 0.016F * breathScale;
        float idleHairRoll = Mth.sin(safeAge * 0.053F) * 0.014F * breathScale;
        float hairPitchDelta = walkHairPitch + idleHairPitch;
        float hairRollDelta = walkHairRoll + idleHairRoll;

        float walkPackPitch = Mth.sin(safeLimbSwing * 1.3324F - 0.9F) * 0.035F * safeLimbSwingAmount;
        float walkPackRoll = Mth.cos(safeLimbSwing * 0.6662F - 0.5F) * 0.028F * safeLimbSwingAmount;
        float idlePackPitch = Mth.sin(safeAge * 0.085F - 0.7F) * 0.010F * breathScale;
        float backpackPitchDelta = walkPackPitch + idlePackPitch;
        float backpackRollDelta = walkPackRoll;

        // 5. One-shot gesture curves (retriggered cleanly whenever nonce increments; eased out on early clear).
        CompanionClientPoseState.GestureSample gestureSample = poseMemory.updateAndSampleGesture(
                input.gestureId(), input.gestureNonce(), input.gestureDurationTicks(), safeAge);
        float gestureProgress = gestureSample.progress();
        float gestureWeight = 0.0F;
        boolean waveRightArmActive = false;
        boolean waveLeftArmActive = false;
        float waveBelowGate = 1.0F;
        boolean alertStanceActive = false;

        if (gestureProgress >= 0.0F && gestureProgress < 1.0F && gestureSample.weight() > 0.0F) {
            String activeGesture = gestureSample.gestureId();
            gestureWeight = gestureSample.weight();
            switch (activeGesture) {
                case AriaCompanionEntity.GESTURE_NOD -> {
                    float primaryNod = Mth.sin(gestureProgress * Mth.PI);
                    float doubleAccent = 0.5F * (1.0F - Mth.cos(gestureProgress * Mth.TWO_PI * 2.0F));
                    float nodShape = (0.45F * primaryNod + 0.65F * doubleAccent) * gestureWeight;
                    headPitchDelta += deg(14.0F) * nodShape;
                    bodyPitchDelta += deg(2.5F) * nodShape;
                }
                case AriaCompanionEntity.GESTURE_HEAD_TILT -> {
                    headRollDelta += deg(14.0F) * gestureWeight;
                    headPitchDelta += deg(-3.0F) * gestureWeight;
                    headYawDelta += deg(4.0F) * gestureWeight;
                }
                case AriaCompanionEntity.GESTURE_WAVE -> {
                    float waveWag = Mth.sin(gestureProgress * Mth.TWO_PI * 2.5F);
                    if (!attacking && !busyInCombat) {
                        if (!input.hasMainHandItem() || !input.hasOffhandItem()) {
                            // Under ModelPart's R_z * R_y * R_x, once xRot < -PI/2 (arm raised above
                            // shoulder, y' < 0, z' < 0), outward (-X) for rightArm (side = +1) is
                            // negative zRot and positive yRot; leftArm (side = -1) is mirrored.
                            // Gate roll/yaw on the arm clearing horizontal so the lift arc never
                            // swings inward into the torso or backpack; models also re-gate on the
                            // final pitch including damped walk swing.
                            boolean useRight = !input.hasMainHandItem();
                            float side = useRight ? 1.0F : -1.0F;
                            float waveLift = WAVE_LIFT_RAD * gestureWeight;
                            float waveRaiseGate = smoothstep(Mth.HALF_PI, WAVE_ANIM_RAISE_END_RAD, waveLift);
                            waveBelowGate = 1.0F - smoothstep(
                                    WAVE_BELOW_GATE_START_RAD, WAVE_BELOW_GATE_END_RAD, waveLift);
                            float waveRoll = -side * (WAVE_ROLL_BASE_RAD + WAVE_ROLL_WAG_RAD * waveWag) * waveRaiseGate;
                            float waveYaw = side * (WAVE_YAW_BASE_RAD + WAVE_YAW_WAG_RAD * waveWag) * waveRaiseGate;
                            // Tilt head gently away once the arm has cleared horizontal and mirror torso yaw.
                            headRollDelta += side * deg(6.0F) * smoothstep(0.85F, 1.0F, gestureWeight);
                            bodyYawDelta += -side * deg(3.5F) * waveRaiseGate;
                            if (useRight) {
                                waveRightArmActive = true;
                                rightArmPitchDelta += -waveLift;
                                rightArmRollDelta += waveRoll;
                                rightArmYawDelta += waveYaw;
                            } else {
                                waveLeftArmActive = true;
                                leftArmPitchDelta += -waveLift;
                                leftArmRollDelta += waveRoll;
                                leftArmYawDelta += waveYaw;
                            }
                        } else {
                            // Both hands hold real items: polite restrained greeting lift + friendly nod.
                            headRollDelta += deg(6.0F) * gestureWeight;
                            bodyYawDelta += deg(-3.5F) * gestureWeight;
                            rightArmPitchDelta += -0.26F * gestureWeight;
                            rightArmRollDelta += 0.10F * gestureWeight;
                            headPitchDelta += deg(6.0F) * gestureWeight;
                        }
                    } else {
                        // In combat / attack swing: keep wave purely to a subtle head accent.
                        headRollDelta += deg(6.0F) * gestureWeight;
                        headPitchDelta += deg(4.0F) * gestureWeight;
                    }
                }
                case AriaCompanionEntity.GESTURE_LOOK_TARGET -> {
                    headRollDelta += deg(5.5F) * gestureWeight;
                    bodyPitchDelta += deg(3.5F) * gestureWeight;
                    if (!attacking && !busyInCombat) {
                        if (!input.hasMainHandItem()) {
                            rightArmPitchDelta += -0.22F * gestureWeight;
                            rightArmRollDelta += 0.08F * gestureWeight;
                        } else if (!input.hasOffhandItem()) {
                            leftArmPitchDelta += -0.22F * gestureWeight;
                            leftArmRollDelta += -0.08F * gestureWeight;
                        }
                    }
                }
                case AriaCompanionEntity.GESTURE_ALERT_STANCE -> {
                    alertStanceActive = true;
                    bodyPitchDelta += deg(5.0F) * gestureWeight;
                    headPitchDelta += deg(-3.0F) * gestureWeight;
                    if (!attacking) {
                        float rScale = input.hasMainHandItem() ? 0.55F : 1.0F;
                        float lScale = input.hasOffhandItem() ? 0.55F : 1.0F;
                        rightArmPitchDelta += -0.32F * gestureWeight * rScale;
                        leftArmPitchDelta += -0.26F * gestureWeight * lScale;
                        rightArmRollDelta += 0.14F * gestureWeight;
                        leftArmRollDelta += -0.14F * gestureWeight;
                    }
                }
                default -> gestureWeight = 0.0F;
            }
        }

        // Fade non-wave head roll while an arm waves so the head stays inside x in [-4, 4] at
        // yaw == 0 as the arm crosses horizontal (head yaw and pitch stay untouched).
        boolean wavingArm = waveRightArmActive || waveLeftArmActive;
        float nonWaveHeadRollBlend = wavingArm ? (1.0F - smoothstep(0.0F, 0.20F, gestureWeight)) : 1.0F;

        // 6. Gentle non-robotic idle look-around scan when standing still in IDLE/STAY.
        // Feed velocity fade, idleWeight, and (1 - gestureWeight) into the smoother so toggling
        // suppression flags, jumping speed, or starting a gesture never pops the head.
        boolean modeAllowsScan = safeMode == AriaCompanionMode.IDLE || safeMode == AriaCompanionMode.STAY;
        boolean scanSuppressed = !modeAllowsScan
                || busyInCombat
                || input.dialogueFocused()
                || input.hasLookTarget()
                || input.clientThinking();
        float targetScanWeight = 0.0F;
        if (!scanSuppressed) {
            float limbFade = 1.0F - smoothstep(0.03F, 0.08F, safeLimbSwingAmount);
            float speedFade = 1.0F - smoothstep(0.01F, 0.03F, safeSpeed);
            targetScanWeight = limbFade * speedFade * idleWeight * (1.0F - gestureWeight);
        }
        float scanWeight = poseMemory.updateSmoothedIdleScanWeight(
                targetScanWeight, dtTicks, IDLE_SCAN_RESPONSE_RATE);
        if (scanWeight > 0.0F) {
            float phaseOffset = (poseMemory.blinkSeed() & 0x3FF) * 0.017F;
            float scanT = safeAge * 0.022F + phaseOffset;
            // Incommensurate golden-ratio harmonics + deadzone shaping for organic glance-and-pause rhythm.
            float rawScanYaw = 0.62F * Mth.sin(scanT) + 0.38F * Mth.sin(scanT * 1.6180339F + 1.3F);
            float shapedYaw = Math.signum(rawScanYaw) * smoothstep(0.22F, 0.92F, Math.abs(rawScanYaw));

            float rawScanPitch = 0.65F * Mth.sin(scanT * 0.73F + 2.1F) + 0.35F * Mth.cos(scanT * 1.37F);
            float shapedPitch = Math.signum(rawScanPitch) * smoothstep(0.30F, 0.95F, Math.abs(rawScanPitch));

            headYawDelta += deg(14.0F) * shapedYaw * scanWeight;
            headPitchDelta += deg(5.5F) * shapedPitch * scanWeight;
            headRollDelta += deg(2.2F) * shapedYaw * scanWeight * nonWaveHeadRollBlend;
        }

        // 7. Subtle mood nuance across all 7 canonical moods.
        // Blend alert/worried/combat guard posture out smoothly during GESTURE_ALERT_STANCE to
        // avoid double-stacking or popping, and fade mood arm deltas off the actively waving arm
        // (dropping resting-sign mood roll before horizontal so it never pulls a raised arm inward).
        float alertBlend = alertStanceActive ? (1.0F - gestureWeight) : 1.0F;
        float rightMoodPitchBlend = waveRightArmActive ? (1.0F - gestureWeight) : 1.0F;
        float leftMoodPitchBlend = waveLeftArmActive ? (1.0F - gestureWeight) : 1.0F;
        float rightMoodRollBlend = waveRightArmActive ? (1.0F - gestureWeight) * waveBelowGate : 1.0F;
        float leftMoodRollBlend = waveLeftArmActive ? (1.0F - gestureWeight) * waveBelowGate : 1.0F;
        switch (normalizedMood) {
            case AriaCompanionEntity.MOOD_CURIOUS -> {
                headRollDelta += deg(6.5F) * nonWaveHeadRollBlend;
                headPitchDelta += deg(-2.5F);
                bodyPitchDelta += deg(1.5F);
            }
            case AriaCompanionEntity.MOOD_HAPPY -> {
                headPitchDelta += deg(-3.0F);
                headRollDelta += deg(3.0F) * Mth.sin(safeAge * 0.11F) * nonWaveHeadRollBlend;
                headBobY += -0.05F * (0.5F + 0.5F * Mth.sin(safeAge * 0.11F)) * idleWeight;
                if (!attacking) {
                    rightArmRollDelta += 0.03F * idleWeight * rightMoodRollBlend;
                    leftArmRollDelta += -0.03F * idleWeight * leftMoodRollBlend;
                }
            }
            case AriaCompanionEntity.MOOD_WORRIED -> {
                headPitchDelta += deg(5.5F) * alertBlend;
                headRollDelta += deg(-4.0F) * nonWaveHeadRollBlend;
                bodyPitchDelta += deg(3.0F) * alertBlend;
                if (!attacking) {
                    rightArmPitchDelta += -0.08F * rightArmItemScale * alertBlend * rightMoodPitchBlend;
                    leftArmPitchDelta += -0.08F * leftArmItemScale * alertBlend * leftMoodPitchBlend;
                }
            }
            case AriaCompanionEntity.MOOD_ALERT -> {
                headPitchDelta += deg(-2.0F) * alertBlend;
                bodyPitchDelta += deg(3.5F) * alertBlend;
                if (!attacking) {
                    rightArmPitchDelta += -0.14F * rightArmItemScale * alertBlend * rightMoodPitchBlend;
                    leftArmPitchDelta += -0.10F * leftArmItemScale * alertBlend * leftMoodPitchBlend;
                    rightArmRollDelta += 0.06F * alertBlend * rightMoodRollBlend;
                    leftArmRollDelta += -0.06F * alertBlend * leftMoodRollBlend;
                }
            }
            case AriaCompanionEntity.MOOD_SURPRISED -> {
                headPitchDelta += deg(-5.5F);
                bodyPitchDelta += deg(-2.5F);
                if (!attacking) {
                    rightArmRollDelta += 0.08F * rightMoodRollBlend;
                    leftArmRollDelta += -0.08F * leftMoodRollBlend;
                }
            }
            case AriaCompanionEntity.MOOD_FOCUSED -> {
                bodyPitchDelta += deg(2.5F);
                headPitchDelta += deg(2.0F);
            }
            default -> {
                // MOOD_CALM: neutral baseline.
            }
        }

        // 7b. Combat-busy cautious guard stance even when mood remains calm (avoids double-stacking
        // with MOOD_ALERT or MOOD_WORRIED, and blends smoothly with GESTURE_ALERT_STANCE).
        if (busyInCombat
                && alertBlend > 0.0F
                && !AriaCompanionEntity.MOOD_ALERT.equals(normalizedMood)
                && !AriaCompanionEntity.MOOD_WORRIED.equals(normalizedMood)) {
            bodyPitchDelta += deg(3.5F) * alertBlend;
            headPitchDelta += deg(-1.5F) * alertBlend;
            if (!attacking) {
                rightArmPitchDelta += -0.14F * rightArmItemScale * alertBlend;
                leftArmPitchDelta += -0.10F * leftArmItemScale * alertBlend;
                rightArmRollDelta += 0.06F * alertBlend;
                leftArmRollDelta += -0.06F * alertBlend;
            }
        }

        // 8. Client-thinking gentle listening/head-tilt cue (suppressed in active combat).
        if (input.clientThinking() && !busyInCombat) {
            headRollDelta += (deg(9.5F) + deg(2.0F) * Mth.sin(safeAge * 0.08F)) * nonWaveHeadRollBlend;
            headPitchDelta += deg(-2.5F);
        }

        // 9. Deterministic non-destructive procedural blink timing ([3s, 6s] interval, ~0.14s duration).
        float blinkAmount = evaluateBlinkAmount(safeAge, poseMemory.blinkSeed());

        // 10. Final NaN/Infinity sanitization and strict rotation/offset bounds.
        return new PoseDelta(
                sanitizeAndClamp(smoothedHeadYawRad, -deg(MAX_SMOOTHED_HEAD_YAW_DEG), deg(MAX_SMOOTHED_HEAD_YAW_DEG)),
                sanitizeAndClamp(
                        smoothedHeadPitchRad, deg(MIN_SMOOTHED_HEAD_PITCH_DEG), deg(MAX_SMOOTHED_HEAD_PITCH_DEG)),
                sanitizeAndClamp(headYawDelta, -MAX_HEAD_YAW_DELTA_RAD, MAX_HEAD_YAW_DELTA_RAD),
                sanitizeAndClamp(headPitchDelta, -MAX_HEAD_PITCH_DELTA_RAD, MAX_HEAD_PITCH_DELTA_RAD),
                sanitizeAndClamp(headRollDelta, -MAX_HEAD_ROLL_DELTA_RAD, MAX_HEAD_ROLL_DELTA_RAD),
                sanitizeAndClamp(headBobY, -MAX_VERTICAL_BOB, MAX_VERTICAL_BOB),
                sanitizeAndClamp(bodyPitchDelta, -MAX_BODY_PITCH_DELTA_RAD, MAX_BODY_PITCH_DELTA_RAD),
                sanitizeAndClamp(bodyYawDelta, -MAX_BODY_YAW_DELTA_RAD, MAX_BODY_YAW_DELTA_RAD),
                sanitizeAndClamp(bodyRollDelta, -MAX_BODY_ROLL_DELTA_RAD, MAX_BODY_ROLL_DELTA_RAD),
                sanitizeAndClamp(rightArmPitchDelta, MIN_ARM_PITCH_DELTA_RAD, MAX_ARM_PITCH_DELTA_RAD),
                sanitizeAndClamp(rightArmYawDelta, -MAX_ARM_YAW_DELTA_RAD, MAX_ARM_YAW_DELTA_RAD),
                sanitizeAndClamp(rightArmRollDelta, -MAX_ARM_ROLL_DELTA_RAD, MAX_ARM_ROLL_DELTA_RAD),
                sanitizeAndClamp(leftArmPitchDelta, MIN_ARM_PITCH_DELTA_RAD, MAX_ARM_PITCH_DELTA_RAD),
                sanitizeAndClamp(leftArmYawDelta, -MAX_ARM_YAW_DELTA_RAD, MAX_ARM_YAW_DELTA_RAD),
                sanitizeAndClamp(leftArmRollDelta, -MAX_ARM_ROLL_DELTA_RAD, MAX_ARM_ROLL_DELTA_RAD),
                sanitizeAndClamp(armBobY, -MAX_VERTICAL_BOB, MAX_VERTICAL_BOB),
                sanitizeAndClamp(hairPitchDelta, -MAX_HAIR_PITCH_DELTA_RAD, MAX_HAIR_PITCH_DELTA_RAD),
                sanitizeAndClamp(hairRollDelta, -MAX_HAIR_ROLL_DELTA_RAD, MAX_HAIR_ROLL_DELTA_RAD),
                sanitizeAndClamp(backpackPitchDelta, -MAX_BACKPACK_PITCH_DELTA_RAD, MAX_BACKPACK_PITCH_DELTA_RAD),
                sanitizeAndClamp(backpackRollDelta, -MAX_BACKPACK_ROLL_DELTA_RAD, MAX_BACKPACK_ROLL_DELTA_RAD),
                sanitizeAndClamp(gestureWeight, 0.0F, 1.0F),
                sanitizeAndClamp(blinkAmount, 0.0F, 1.0F),
                sanitizeAndClamp(idleWeight, 0.0F, 1.0F),
                waveRightArmActive,
                waveLeftArmActive);
    }

    /**
     * Exponential {@code partialTick}-safe angular smoothing in degrees along the shortest wrapped
     * arc. Identical frames ({@code dtTicks == 0}) are strictly idempotent.
     */
    public static float smoothHeadAngleDeg(
            float currentDeg, float targetDeg, float dtTicks, float responseRate) {
        float safeCurrent = sanitizeFinite(currentDeg);
        float safeTarget = sanitizeFinite(targetDeg);
        float safeDt = sanitizeFinite(dtTicks);
        float safeRate = Math.max(0.0F, sanitizeFinite(responseRate));
        if (safeDt <= 0.0F || safeRate <= 0.0F) {
            return safeCurrent;
        }
        float alpha = 1.0F - (float) Math.exp(-Math.min(safeDt, 40.0F) * safeRate);
        alpha = Mth.clamp(alpha, 0.0F, 1.0F);
        float shortestDelta = Mth.wrapDegrees(safeTarget - safeCurrent);
        return safeCurrent + shortestDelta * alpha;
    }

    /**
     * Smooth ease-in/ease-out gesture envelope over normalized progress {@code [0, 1]}. Returns
     * {@code 0.0F} at or outside {@code [0, 1]} and peaks cleanly at {@code 1.0F} across the middle.
     */
    public static float gestureEnvelope(float progress, float easeInFraction, float easeOutFraction) {
        float u = sanitizeFinite(progress);
        if (u <= 0.0F || u >= 1.0F) {
            return 0.0F;
        }
        float inFrac = Mth.clamp(sanitizeFinite(easeInFraction), 0.01F, 0.49F);
        float outFrac = Mth.clamp(sanitizeFinite(easeOutFraction), 0.01F, 0.49F);
        if (u < inFrac) {
            return smootherstep(0.0F, inFrac, u);
        }
        if (u > 1.0F - outFrac) {
            return 1.0F - smootherstep(1.0F - outFrac, 1.0F, u);
        }
        return 1.0F;
    }

    /**
     * Deterministic O(1) procedural blink curve returning {@code blinkAmount in [0, 1]} with every
     * inter-blink interval guaranteed inside {@code [60, 120]} ticks ({@code 3.0s–6.0s}) and blink
     * duration {@code 2.8} ticks ({@code ~0.14s}).
     */
    public static float evaluateBlinkAmount(float ageInTicks, int entitySeed) {
        float safeAge = sanitizeFinite(ageInTicks);
        long windowIndex = (long) Math.floor(safeAge / (double) BLINK_WINDOW_TICKS);
        double blinkStart = blinkStartTickForWindow(windowIndex, entitySeed);
        double elapsed = safeAge - blinkStart;
        if (elapsed <= 0.0D || elapsed >= BLINK_DURATION_TICKS) {
            return 0.0F;
        }
        float localT = (float) (elapsed / BLINK_DURATION_TICKS);
        // Fast natural close ([0, 0.4]) followed by gentler eyelid open ([0.4, 1.0]).
        if (localT < 0.4F) {
            return smootherstep(0.0F, 0.4F, localT);
        }
        return 1.0F - smootherstep(0.4F, 1.0F, localT);
    }

    /**
     * Returns the deterministic blink start tick inside a given {@link #BLINK_WINDOW_TICKS} window.
     */
    public static double blinkStartTickForWindow(long windowIndex, int entitySeed) {
        float jitter01 = deterministicWindowHash01(windowIndex, entitySeed);
        return windowIndex * (double) BLINK_WINDOW_TICKS
                + BLINK_WINDOW_BASE_OFFSET_TICKS
                + jitter01 * BLINK_WINDOW_JITTER_SPAN_TICKS;
    }

    private static float deterministicWindowHash01(long windowIndex, int entitySeed) {
        long h = windowIndex * 0x9E3779B97F4A7C15L ^ (entitySeed * 0xBF58476D1CE4E5B9L);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h = h ^ (h >>> 31);
        int bits24 = (int) (h & 0xFFFFFFL);
        return bits24 / (float) 0x1000000;
    }

    public static float smoothstep(float edge0, float edge1, float x) {
        float safeX = sanitizeFinite(x);
        if (edge1 <= edge0) {
            return safeX >= edge1 ? 1.0F : 0.0F;
        }
        float t = Mth.clamp((safeX - edge0) / (edge1 - edge0), 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    private static float smootherstep(float edge0, float edge1, float x) {
        float safeX = sanitizeFinite(x);
        if (edge1 <= edge0) {
            return safeX >= edge1 ? 1.0F : 0.0F;
        }
        float t = Mth.clamp((safeX - edge0) / (edge1 - edge0), 0.0F, 1.0F);
        return t * t * t * (t * (t * 6.0F - 15.0F) + 10.0F);
    }

    /**
     * Gates a waving arm's outward yaw by its actual final pitch (after blending damped walk swing)
     * and adds smooth head-aware outward clearance when the head is turned or pitched down.
     */
    static float gateWaveArmYaw(
            float finalPitchRad,
            float yawRad,
            float sideSign,
            float headYawRad,
            float headPitchRad,
            float gestureWeight) {
        float lift = -sanitizeFinite(finalPitchRad);
        float gated = sanitizeFinite(yawRad)
                * smoothstep(WAVE_RAISE_GATE_START_RAD, WAVE_RAISE_GATE_END_RAD, lift);
        float extraYaw = computeWaveClearanceYaw(lift, sideSign, headYawRad, headPitchRad, gestureWeight);
        if (extraYaw <= 0.0F) {
            return gated;
        }
        float outward = sideSign * gated;
        float headroom = Mth.clamp(1.0F - Math.max(0.0F, outward) / WAVE_CLEARANCE_YAW_CAP_RAD, 0.0F, 1.0F);
        return sideSign * (outward + extraYaw * headroom);
    }

    /**
     * Blends a waving arm's damped resting roll and procedural wave roll using the actual final
     * pitch, adding smooth head-aware outward clearance when the head is turned or pitched down.
     * Strictly matches the front-facing curve when {@code headYawRad == 0} and
     * {@code headPitchRad <= 7 deg}.
     */
    static float blendWaveArmRoll(
            float finalPitchRad,
            float dampedBaseRollRad,
            float deltaRollRad,
            float sideSign,
            float headYawRad,
            float headPitchRad,
            float gestureWeight,
            float maxRollRad) {
        float lift = -sanitizeFinite(finalPitchRad);
        float safeBase = sanitizeFinite(dampedBaseRollRad);
        float safeDelta = sanitizeFinite(deltaRollRad);
        float belowGate = 1.0F - smoothstep(WAVE_BELOW_GATE_START_RAD, WAVE_BELOW_GATE_END_RAD, lift);
        float aboveGate = smoothstep(WAVE_RAISE_GATE_START_RAD, WAVE_RAISE_GATE_END_RAD, lift);
        float gatedBase = (sideSign * safeBase > 0.0F) ? safeBase * belowGate : safeBase * aboveGate;
        float gatedDelta = (sideSign * safeDelta > 0.0F) ? safeDelta * belowGate : safeDelta * aboveGate;
        float blended = gatedBase + gatedDelta;

        float extraYaw = computeWaveClearanceYaw(lift, sideSign, headYawRad, headPitchRad, gestureWeight);
        float extraRoll = computeWaveClearanceRoll(lift, sideSign, headYawRad, headPitchRad, gestureWeight);
        if (extraYaw <= 0.0F && extraRoll <= 0.0F) {
            return blended;
        }
        // Low-arc resting-sign roll keeps the back-inner shaft corner clear of the torso while yaw
        // opens and dips the front-inner corner below a steeply pitched chin.
        float lowRoll = extraYaw * 0.55F * (1.0F - smoothstep(1.00F, 1.25F, lift));
        float safeCap = Math.max(0.01F, sanitizeFinite(maxRollRad));
        float raisedOutward = Math.max(0.0F, -sideSign * blended);
        float headroom = Mth.clamp(1.0F - raisedOutward / safeCap, 0.0F, 1.0F);
        return blended + sideSign * (lowRoll - extraRoll * headroom);
    }

    private static float computeWaveClearanceYaw(
            float lift, float sideSign, float headYawRad, float headPitchRad, float gestureWeight) {
        float wGate = Mth.clamp(sanitizeFinite(gestureWeight) / 0.04F, 0.0F, 1.0F);
        if (wGate <= 0.0F) {
            return 0.0F;
        }
        float syDeg = (sideSign * sanitizeFinite(headYawRad)) / Mth.DEG_TO_RAD;
        float hxDeg = sanitizeFinite(headPitchRad) / Mth.DEG_TO_RAD;
        float frontTurn = Mth.clamp(syDeg / 12.0F, 0.0F, 1.0F);
        float backTurn = smoothstep(10.0F, 50.0F, -syDeg);
        float down = Mth.clamp(hxDeg / 30.0F, 0.0F, 1.0F);
        float up = Mth.clamp(-hxDeg / 30.0F, 0.0F, 1.0F);
        float pitchOnly = smoothstep(7.0F, 20.0F, hxDeg) * 0.25F;
        float frontYaw = frontTurn * (0.48F + 0.30F * down);
        float backYaw = backTurn * (0.20F + 0.30F * up);
        float peak = Math.max(pitchOnly, Math.max(frontYaw, backYaw));
        if (peak <= 0.0F) {
            return 0.0F;
        }
        float yawGate = smoothstep(0.55F, 0.95F, lift);
        float holdTaper = 1.0F - 0.35F * smoothstep(1.75F, 2.25F, lift);
        return peak * yawGate * holdTaper * wGate;
    }

    private static float computeWaveClearanceRoll(
            float lift, float sideSign, float headYawRad, float headPitchRad, float gestureWeight) {
        float wGate = Mth.clamp(sanitizeFinite(gestureWeight) / 0.04F, 0.0F, 1.0F);
        if (wGate <= 0.0F) {
            return 0.0F;
        }
        float syDeg = (sideSign * sanitizeFinite(headYawRad)) / Mth.DEG_TO_RAD;
        float hxDeg = sanitizeFinite(headPitchRad) / Mth.DEG_TO_RAD;
        float frontTurn = Mth.clamp(syDeg / 20.0F, 0.0F, 1.0F);
        float backTurn = smoothstep(10.0F, 50.0F, -syDeg);
        float down = Mth.clamp(hxDeg / 30.0F, 0.0F, 1.0F);
        float up = Mth.clamp(-hxDeg / 30.0F, 0.0F, 1.0F);
        float frontRoll = frontTurn * (0.45F + 0.40F * down) * smoothstep(1.42F, 1.80F, lift);
        float backRoll = backTurn * (0.62F + 0.32F * up) * smoothstep(Mth.HALF_PI, 1.85F, lift);
        return Math.max(frontRoll, backRoll) * wGate;
    }

    /**
     * Smoothly restrains the non-waving arm's sprint swing to {@code ±25 deg} while the opposite
     * arm waves and shifts head roll toward it, leaving resting and held-item poses untouched.
     */
    static float dampWaveOffArmPitch(float pitchRad, float gestureWeight) {
        float safePitch = sanitizeFinite(pitchRad);
        float damp = smoothstep(0.0F, 0.12F, sanitizeFinite(gestureWeight));
        if (damp <= 0.0F) {
            return safePitch;
        }
        float limit = deg(25.0F);
        return Mth.lerp(damp, safePitch, Mth.clamp(safePitch, -limit, limit));
    }

    public static float sanitizeFinite(float value) {
        return Float.isFinite(value) ? value : 0.0F;
    }

    private static float sanitizeAndClamp(float value, float min, float max) {
        return Mth.clamp(sanitizeFinite(value), min, max);
    }

    private static float deg(float degrees) {
        return degrees * Mth.DEG_TO_RAD;
    }
}
