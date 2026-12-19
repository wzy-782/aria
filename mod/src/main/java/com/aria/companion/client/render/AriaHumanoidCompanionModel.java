package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only slim {@link PlayerModel} subclass for Aria (and Lyra fallback) that layers
 * {@link CompanionProceduralAnimator} living animations cleanly over vanilla locomotion and combat
 * poses while keeping all six outer {@link PlayerModel} layers ({@code hat}, {@code jacket},
 * {@code leftSleeve}, {@code rightSleeve}, {@code leftPants}, {@code rightPants}) strictly synced.
 *
 * <p>Contains zero OpenGL or {@code Minecraft.getInstance()} references so headless JUnit tests can
 * instantiate it via {@link #createSlimBodyLayer()} and invoke {@link #applyProceduralPose}.
 */
@OnlyIn(Dist.CLIENT)
public final class AriaHumanoidCompanionModel extends PlayerModel<AriaCompanionEntity> {

    public static final float MAX_HEAD_YAW_DEG = 60.0F;
    public static final float MIN_HEAD_PITCH_DEG = -35.0F;
    public static final float MAX_HEAD_PITCH_DEG = 40.0F;
    public static final float MAX_HEAD_ROLL_DEG = 24.0F;

    private static final float MAX_HEAD_YAW_RAD = deg(MAX_HEAD_YAW_DEG);
    private static final float MIN_HEAD_PITCH_RAD = deg(MIN_HEAD_PITCH_DEG);
    private static final float MAX_HEAD_PITCH_RAD = deg(MAX_HEAD_PITCH_DEG);
    private static final float MAX_HEAD_ROLL_RAD = deg(MAX_HEAD_ROLL_DEG);
    private static final float ITEM_HOLD_PITCH_RAD = (float) (Math.PI / 10.0D);

    private CompanionProceduralAnimator.PoseDelta lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;

    public AriaHumanoidCompanionModel(ModelPart root) {
        super(root, true);
    }

    /**
     * Builds the vanilla slim player {@link LayerDefinition} (64x64) for headless unit tests without
     * requiring a live Minecraft client or GL context.
     */
    public static LayerDefinition createSlimBodyLayer() {
        return LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, true), 64, 64);
    }

    public CompanionProceduralAnimator.PoseDelta getLastPoseDelta() {
        return this.lastPoseDelta;
    }

    @Override
    public void setupAnim(
            AriaCompanionEntity entity,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch) {
        float safeLimbSwing = CompanionProceduralAnimator.sanitizeFinite(limbSwing);
        float safeLimbSwingAmount = Mth.clamp(
                CompanionProceduralAnimator.sanitizeFinite(limbSwingAmount), 0.0F, 1.0F);
        float safeAgeInTicks = CompanionProceduralAnimator.sanitizeFinite(ageInTicks);
        float safeNetHeadYaw = CompanionProceduralAnimator.sanitizeFinite(netHeadYaw);
        float safeHeadPitch = CompanionProceduralAnimator.sanitizeFinite(headPitch);

        // Vanilla HumanoidModel.setupAnim does not reset zRot on head/body; clear before each frame.
        this.head.zRot = 0.0F;
        this.body.zRot = 0.0F;

        if (entity == null) {
            this.crouching = false;
            applyBaseHumanoidPose(
                    safeLimbSwing, safeLimbSwingAmount, safeNetHeadYaw, safeHeadPitch, false, false, 0.0F);
            this.lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;
            syncOuterLayers();
            return;
        }

        boolean rightMain = entity.getMainArm() == HumanoidArm.RIGHT;
        boolean hasRightHandItem = rightMain
                ? !entity.getMainHandItem().isEmpty()
                : !entity.getOffhandItem().isEmpty();
        boolean hasLeftHandItem = rightMain
                ? !entity.getOffhandItem().isEmpty()
                : !entity.getMainHandItem().isEmpty();

        this.crouching = entity.isCrouching();
        this.rightArmPose = hasRightHandItem ? HumanoidModel.ArmPose.ITEM : HumanoidModel.ArmPose.EMPTY;
        this.leftArmPose = hasLeftHandItem ? HumanoidModel.ArmPose.ITEM : HumanoidModel.ArmPose.EMPTY;
        this.attackTime = Float.isFinite(this.attackTime) ? Mth.clamp(this.attackTime, 0.0F, 1.0F) : 0.0F;
        float safeAttackTime = this.attackTime;

        super.setupAnim(
                entity, safeLimbSwing, safeLimbSwingAmount, safeAgeInTicks, safeNetHeadYaw, safeHeadPitch);

        boolean preserveHeadPitch = this.swimAmount > 0.0F || entity.getFallFlyingTicks() > 4;
        boolean preserveLimbOverride = safeAttackTime > 0.0F || preserveHeadPitch;

        CompanionProceduralAnimator.AnimationInput input = CompanionProceduralAnimator.AnimationInput.fromEntity(
                entity,
                safeLimbSwing,
                safeLimbSwingAmount,
                safeAgeInTicks,
                safeNetHeadYaw,
                safeHeadPitch,
                safeAttackTime,
                CompanionClientPoseState.isClientThinking());
        CompanionClientPoseState.EntityPoseMemory memory = CompanionClientPoseState.getOrCreate(entity.getUUID());
        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(input, memory);
        applyProceduralDeltas(
                delta, preserveLimbOverride ? Math.max(safeAttackTime, 0.01F) : 0.0F, preserveHeadPitch);
    }

    /**
     * Headless-testable full pose evaluation combining base humanoid locomotion, held-item posture,
     * attack swing, procedural animation deltas, and outer-layer synchronization without requiring a
     * live {@link AriaCompanionEntity}.
     */
    public CompanionProceduralAnimator.PoseDelta applyProceduralPose(
            CompanionProceduralAnimator.AnimationInput input,
            CompanionClientPoseState.EntityPoseMemory memory) {
        if (input == null) {
            this.crouching = false;
            this.riding = false;
            applyBaseHumanoidPose(0.0F, 0.0F, 0.0F, 0.0F, false, false, 0.0F);
            this.lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;
            syncOuterLayers();
            return this.lastPoseDelta;
        }

        float safeLimbSwing = CompanionProceduralAnimator.sanitizeFinite(input.limbSwing());
        float safeLimbSwingAmount = Mth.clamp(
                CompanionProceduralAnimator.sanitizeFinite(input.limbSwingAmount()), 0.0F, 1.0F);
        float safeTargetYaw = CompanionProceduralAnimator.sanitizeFinite(input.targetHeadYawDeg());
        float safeTargetPitch = CompanionProceduralAnimator.sanitizeFinite(input.targetHeadPitchDeg());
        float safeAttackTime = Mth.clamp(
                CompanionProceduralAnimator.sanitizeFinite(input.attackTime()), 0.0F, 1.0F);

        this.crouching = input.crouching();
        this.riding = input.riding();
        this.attackTime = safeAttackTime;

        applyBaseHumanoidPose(
                safeLimbSwing,
                safeLimbSwingAmount,
                safeTargetYaw,
                safeTargetPitch,
                input.hasMainHandItem(),
                input.hasOffhandItem(),
                safeAttackTime);

        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(input, memory);
        applyProceduralDeltas(delta, safeAttackTime);
        return delta;
    }

    /**
     * Layers a pre-evaluated {@link CompanionProceduralAnimator.PoseDelta} onto the current model
     * pose while preserving active combat swings and swimming head pitch, and always re-syncing
     * every outer layer.
     */
    public void applyProceduralDeltas(CompanionProceduralAnimator.PoseDelta delta, float attackTime) {
        applyProceduralDeltas(delta, attackTime, this.swimAmount > 0.0F);
    }

    /**
     * Layers a pre-evaluated {@link CompanionProceduralAnimator.PoseDelta} onto the current model
     * pose while preserving active combat swings (and vanilla {@code head.xRot} when
     * {@code preserveHeadPitch} is {@code true}, e.g. swimming or elytra flight), and always
     * re-syncing every outer layer.
     */
    public void applyProceduralDeltas(
            CompanionProceduralAnimator.PoseDelta delta, float attackTime, boolean preserveHeadPitch) {
        CompanionProceduralAnimator.PoseDelta safeDelta =
                delta != null ? delta : CompanionProceduralAnimator.PoseDelta.ZERO;
        this.lastPoseDelta = safeDelta;

        float safeAttackTime = Float.isFinite(attackTime) ? Mth.clamp(attackTime, 0.0F, 1.0F) : 0.0F;

        this.head.yRot = Mth.clamp(
                safeDelta.smoothedHeadYawRad() + safeDelta.headYawDeltaRad(),
                -MAX_HEAD_YAW_RAD,
                MAX_HEAD_YAW_RAD);
        if (!preserveHeadPitch) {
            this.head.xRot = Mth.clamp(
                    safeDelta.smoothedHeadPitchRad() + safeDelta.headPitchDeltaRad(),
                    MIN_HEAD_PITCH_RAD,
                    MAX_HEAD_PITCH_RAD);
        }
        this.head.zRot = Mth.clamp(safeDelta.headRollDeltaRad(), -MAX_HEAD_ROLL_RAD, MAX_HEAD_ROLL_RAD);
        this.head.y = CompanionProceduralAnimator.sanitizeFinite(this.head.y + safeDelta.headBobY());

        this.body.xRot = Mth.clamp(this.body.xRot + safeDelta.bodyPitchDeltaRad(), -deg(45.0F), deg(45.0F));
        this.body.zRot = Mth.clamp(safeDelta.bodyRollDeltaRad(), -deg(12.0F), deg(12.0F));

        if (safeAttackTime <= 0.0F) {
            this.body.yRot = Mth.clamp(this.body.yRot + safeDelta.bodyYawDeltaRad(), -deg(25.0F), deg(25.0F));
            this.rightArm.y = CompanionProceduralAnimator.sanitizeFinite(this.rightArm.y + safeDelta.armBobY());
            this.leftArm.y = CompanionProceduralAnimator.sanitizeFinite(this.leftArm.y + safeDelta.armBobY());

            float waveKeep = 1.0F - Mth.clamp(
                    CompanionProceduralAnimator.sanitizeFinite(safeDelta.gestureWeight()), 0.0F, 1.0F);
            applyArmDelta(
                    this.rightArm,
                    safeDelta.waveRightArmActive(),
                    waveKeep,
                    1.0F,
                    safeDelta.rightArmPitchDeltaRad(),
                    safeDelta.rightArmYawDeltaRad(),
                    safeDelta.rightArmRollDeltaRad());
            applyArmDelta(
                    this.leftArm,
                    safeDelta.waveLeftArmActive(),
                    waveKeep,
                    -1.0F,
                    safeDelta.leftArmPitchDeltaRad(),
                    safeDelta.leftArmYawDeltaRad(),
                    safeDelta.leftArmRollDeltaRad());
            if (safeDelta.waveRightArmActive() && !safeDelta.waveLeftArmActive()) {
                this.leftArm.xRot = CompanionProceduralAnimator.dampWaveOffArmPitch(
                        this.leftArm.xRot, 1.0F - waveKeep);
            } else if (safeDelta.waveLeftArmActive() && !safeDelta.waveRightArmActive()) {
                this.rightArm.xRot = CompanionProceduralAnimator.dampWaveOffArmPitch(
                        this.rightArm.xRot, 1.0F - waveKeep);
            }
        }

        syncOuterLayers();
    }

    private void applyArmDelta(
            ModelPart arm,
            boolean waving,
            float waveKeep,
            float sideSign,
            float pitchDelta,
            float yawDelta,
            float rollDelta) {
        float baseX = waving ? arm.xRot * waveKeep : arm.xRot;
        float finalX = Mth.clamp(baseX + pitchDelta, -deg(165.0F), deg(80.0F));
        arm.xRot = finalX;
        if (waving) {
            float gestureWeight = 1.0F - waveKeep;
            float maxRoll = deg(75.0F);
            float gatedYaw = CompanionProceduralAnimator.gateWaveArmYaw(
                    finalX, arm.yRot * waveKeep + yawDelta, sideSign, this.head.yRot, this.head.xRot, gestureWeight);
            float gatedRoll = CompanionProceduralAnimator.blendWaveArmRoll(
                    finalX,
                    arm.zRot * waveKeep,
                    rollDelta,
                    sideSign,
                    this.head.yRot,
                    this.head.xRot,
                    gestureWeight,
                    maxRoll);
            arm.yRot = Mth.clamp(gatedYaw, -deg(50.0F), deg(50.0F));
            arm.zRot = Mth.clamp(gatedRoll, -maxRoll, maxRoll);
        } else {
            arm.yRot = Mth.clamp(arm.yRot + yawDelta, -deg(45.0F), deg(45.0F));
            float minZ = sideSign > 0.0F ? -deg(15.0F) : -deg(75.0F);
            float maxZ = sideSign > 0.0F ? deg(75.0F) : deg(15.0F);
            arm.zRot = Mth.clamp(arm.zRot + rollDelta, minZ, maxZ);
        }
    }

    /** Copies every animated inner limb transform to all six {@link PlayerModel} outer layers. */
    public void syncOuterLayers() {
        this.hat.copyFrom(this.head);
        this.jacket.copyFrom(this.body);
        this.leftSleeve.copyFrom(this.leftArm);
        this.rightSleeve.copyFrom(this.rightArm);
        this.leftPants.copyFrom(this.leftLeg);
        this.rightPants.copyFrom(this.rightLeg);
    }

    private void applyBaseHumanoidPose(
            float safeLimbSwing,
            float safeLimbSwingAmount,
            float safeHeadYawDeg,
            float safeHeadPitchDeg,
            boolean hasMainHandItem,
            boolean hasOffhandItem,
            float safeAttackTime) {
        this.head.setPos(0.0F, 0.0F, 0.0F);
        this.head.setRotation(
                deg(Mth.clamp(safeHeadPitchDeg, MIN_HEAD_PITCH_DEG, MAX_HEAD_PITCH_DEG)),
                deg(Mth.clamp(safeHeadYawDeg, -MAX_HEAD_YAW_DEG, MAX_HEAD_YAW_DEG)),
                0.0F);
        this.body.setPos(0.0F, 0.0F, 0.0F);
        this.body.setRotation(0.0F, 0.0F, 0.0F);
        this.rightArm.setPos(-5.0F, 2.0F, 0.0F);
        this.rightArm.setRotation(0.0F, 0.0F, 0.0F);
        this.leftArm.setPos(5.0F, 2.0F, 0.0F);
        this.leftArm.setRotation(0.0F, 0.0F, 0.0F);
        this.rightLeg.setPos(-1.9F, 12.0F, 0.0F);
        this.rightLeg.setRotation(0.0F, 0.005F, 0.005F);
        this.leftLeg.setPos(1.9F, 12.0F, 0.0F);
        this.leftLeg.setRotation(0.0F, -0.005F, -0.005F);

        this.rightArm.xRot = Mth.cos(safeLimbSwing * 0.6662F + Mth.PI) * safeLimbSwingAmount;
        this.leftArm.xRot = Mth.cos(safeLimbSwing * 0.6662F) * safeLimbSwingAmount;
        this.rightLeg.xRot = Mth.cos(safeLimbSwing * 0.6662F) * 1.4F * safeLimbSwingAmount;
        this.leftLeg.xRot = Mth.cos(safeLimbSwing * 0.6662F + Mth.PI) * 1.4F * safeLimbSwingAmount;

        if (this.riding) {
            this.rightArm.xRot += (float) (-Math.PI / 5.0D);
            this.leftArm.xRot += (float) (-Math.PI / 5.0D);
            this.rightLeg.xRot = -1.4137167F;
            this.rightLeg.yRot = (float) (Math.PI / 10.0D);
            this.rightLeg.zRot = 0.07853982F;
            this.leftLeg.xRot = -1.4137167F;
            this.leftLeg.yRot = (float) (-Math.PI / 10.0D);
            this.leftLeg.zRot = -0.07853982F;
        }

        if (hasMainHandItem) {
            this.rightArm.xRot = this.rightArm.xRot * 0.5F - ITEM_HOLD_PITCH_RAD;
        }
        if (hasOffhandItem) {
            this.leftArm.xRot = this.leftArm.xRot * 0.5F - ITEM_HOLD_PITCH_RAD;
        }

        if (safeAttackTime > 0.0F) {
            float f = safeAttackTime;
            this.body.yRot = Mth.sin(Mth.sqrt(f) * Mth.TWO_PI) * 0.2F;
            this.rightArm.z = Mth.sin(this.body.yRot) * 5.0F;
            this.rightArm.x = -Mth.cos(this.body.yRot) * 5.0F;
            this.leftArm.z = -Mth.sin(this.body.yRot) * 5.0F;
            this.leftArm.x = Mth.cos(this.body.yRot) * 5.0F;
            this.rightArm.yRot += this.body.yRot;
            this.leftArm.yRot += this.body.yRot;
            this.leftArm.xRot += this.body.yRot;
            float inv = 1.0F - safeAttackTime;
            inv *= inv;
            inv *= inv;
            float swingProgress = 1.0F - inv;
            float f1 = Mth.sin(swingProgress * Mth.PI);
            float f2 = Mth.sin(safeAttackTime * Mth.PI) * -(this.head.xRot - 0.7F) * 0.75F;
            this.rightArm.xRot -= f1 * 1.2F + f2;
            this.rightArm.yRot += this.body.yRot * 2.0F;
            this.rightArm.zRot += Mth.sin(safeAttackTime * Mth.PI) * -0.4F;
        }

        if (this.crouching) {
            this.body.xRot = 0.5F;
            this.rightArm.xRot += 0.4F;
            this.leftArm.xRot += 0.4F;
            this.rightLeg.z = 4.0F;
            this.leftLeg.z = 4.0F;
            this.rightLeg.y = 12.2F;
            this.leftLeg.y = 12.2F;
            this.head.y = 4.2F;
            this.body.y = 3.2F;
            this.leftArm.y = 5.2F;
            this.rightArm.y = 5.2F;
        }
    }

    private static float deg(float degrees) {
        return degrees * Mth.DEG_TO_RAD;
    }
}
