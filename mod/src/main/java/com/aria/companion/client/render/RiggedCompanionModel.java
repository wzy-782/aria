package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Objects;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Client-only, zero-dependency, per-face-UV skeletal {@link HumanoidModel} for high-fidelity Aria
 * companions (single {@link RenderType#entityCutoutNoCull} draw pass, zero per-frame heap
 * allocations inside {@link #renderToBuffer}).
 *
 * <p>Supports articulated elbows/knees/ankles/wrists/spine, all 14 procedural locomotion/living
 * states, secondary motion on hair/scarf/pouch/ring, all 5 synced {@code CompanionGesture}s via
 * {@link CompanionProceduralAnimator}, 10 UV-switched facial expressions + smooth 3-stage blinking,
 * modular accessory toggles, and exact {@link #translateToHand} alignment for vanilla
 * {@code ItemInHandLayer}.
 */
@OnlyIn(Dist.CLIENT)
public final class RiggedCompanionModel extends HumanoidModel<AriaCompanionEntity> {
    private static final float INV_16 = 1.0F / 16.0F;
    private static final float STAY_READ_CYCLE_TICKS = 900.0F; // 45s
    private static final float STAY_READ_WINDOW_TICKS = 160.0F; // 8s

    private final RiggedCompanionMesh mesh;
    private final int boneCount;

    // Live per-bone pose in Mojmap model space (blocks & radians).
    private final float[] posX;
    private final float[] posY;
    private final float[] posZ;
    private final float[] rotX;
    private final float[] rotY;
    private final float[] rotZ;
    private final boolean[] visible;
    private final boolean[] worldVisible;

    // Pre-allocated render scratch (zero allocations in renderToBuffer).
    private final Matrix4f[] worldPose;
    private final Matrix3f[] worldNormal;
    private final Quaternionf scratchQuat = new Quaternionf();
    private final Vector3f scratchPos = new Vector3f();
    private final Vector3f scratchNorm = new Vector3f();

    private final int[] rightGripChain;
    private final int[] leftGripChain;

    // Cached optional bone indices (-1 when absent so the same class serves Ember, Aria, and Lyra).
    private final int bPelvis;
    private final int bWaist;
    private final int bChest;
    private final int bNeck;
    private final int bHead;
    private final int bGoggles;
    private final int bStarClasp;
    private final int bPlainBuckle;
    private final int bRearPack;
    private final int bToolPouch;
    private final int bBeltRing;
    private final int bBeltCaliper;
    private final int bScarfFront;
    private final int bScarfTailR;
    private final int bScarfTailL;
    private final int bHairCrown;
    private final int bHairBangC;
    private final int bHairBangR;
    private final int bHairBangL;
    private final int bHairSideR;
    private final int bHairSideL;
    private final int bHairFlareR;
    private final int bHairFlareL;
    private final int bHairBackUp;
    private final int bHairBackLow;
    private final int bRightUpperArm;
    private final int bRightForearm;
    private final int bRightHand;
    private final int bLeftUpperArm;
    private final int bLeftForearm;
    private final int bLeftHand;
    private final int bPropManual;
    private final int bRightThigh;
    private final int bRightShin;
    private final int bRightFoot;
    private final int bLeftThigh;
    private final int bLeftShin;
    private final int bLeftFoot;

    private boolean useStarClasp = true;
    private boolean rearPackVisible = false;
    private boolean gogglesVisible = true;
    private CompanionExpression expressionOverride;
    private CompanionExpression activeExpression;
    private int activeBlinkStage = CompanionExpression.BLINK_OPEN;
    private float[] activeEyesUv;
    private float[] activeMouthUv;
    private CompanionProceduralAnimator.PoseDelta lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;

    public RiggedCompanionModel(RiggedCompanionMesh mesh) {
        super(createEmptyHumanoidRoot(), RenderType::entityCutoutNoCull);
        this.mesh = Objects.requireNonNull(mesh, "mesh");
        this.boneCount = mesh.boneCount();
        this.posX = new float[this.boneCount];
        this.posY = new float[this.boneCount];
        this.posZ = new float[this.boneCount];
        this.rotX = new float[this.boneCount];
        this.rotY = new float[this.boneCount];
        this.rotZ = new float[this.boneCount];
        this.visible = new boolean[this.boneCount];
        this.worldVisible = new boolean[this.boneCount];
        this.worldPose = new Matrix4f[this.boneCount];
        this.worldNormal = new Matrix3f[this.boneCount];
        for (int i = 0; i < this.boneCount; i++) {
            this.worldPose[i] = new Matrix4f();
            this.worldNormal[i] = new Matrix3f();
        }

        this.bPelvis = mesh.boneIndex("pelvis");
        this.bWaist = mesh.boneIndex("waist");
        this.bChest = mesh.boneIndex("chest");
        this.bNeck = mesh.boneIndex("neck");
        this.bHead = mesh.boneIndex("head");
        this.bGoggles = mesh.boneIndex("goggles");
        this.bStarClasp = mesh.boneIndex("left_strap_star_clasp");
        this.bPlainBuckle = mesh.boneIndex("left_strap_plain_buckle");
        this.bRearPack = mesh.boneIndex("rear_pack");
        this.bToolPouch = mesh.boneIndex("tool_pouch");
        this.bBeltRing = mesh.boneIndex("belt_ring");
        this.bBeltCaliper = mesh.boneIndex("belt_caliper");
        this.bScarfFront = mesh.boneIndex("scarf_front");
        this.bScarfTailR = mesh.boneIndex("scarf_tail_r");
        this.bScarfTailL = mesh.boneIndex("scarf_tail_l");
        this.bHairCrown = mesh.boneIndex("hair_crown_tuft");
        this.bHairBangC = mesh.boneIndex("hair_bang_c");
        this.bHairBangR = mesh.boneIndex("hair_bang_r");
        this.bHairBangL = mesh.boneIndex("hair_bang_l");
        this.bHairSideR = mesh.boneIndex("hair_side_r");
        this.bHairSideL = mesh.boneIndex("hair_side_l");
        this.bHairFlareR = mesh.boneIndex("hair_flare_r");
        this.bHairFlareL = mesh.boneIndex("hair_flare_l");
        this.bHairBackUp = mesh.boneIndex("hair_back_upper");
        this.bHairBackLow = mesh.boneIndex("hair_back_lower");
        this.bRightUpperArm = mesh.boneIndex("right_upper_arm");
        this.bRightForearm = mesh.boneIndex("right_forearm");
        this.bRightHand = mesh.boneIndex("right_hand");
        this.bLeftUpperArm = mesh.boneIndex("left_upper_arm");
        this.bLeftForearm = mesh.boneIndex("left_forearm");
        this.bLeftHand = mesh.boneIndex("left_hand");
        this.bPropManual = mesh.boneIndex("prop_manual");
        this.bRightThigh = mesh.boneIndex("right_thigh");
        this.bRightShin = mesh.boneIndex("right_shin");
        this.bRightFoot = mesh.boneIndex("right_foot");
        this.bLeftThigh = mesh.boneIndex("left_thigh");
        this.bLeftShin = mesh.boneIndex("left_shin");
        this.bLeftFoot = mesh.boneIndex("left_foot");

        this.rightGripChain = buildChain(mesh.rightGrip() != null ? mesh.rightGrip().boneIndex() : this.bRightHand);
        this.leftGripChain = buildChain(mesh.leftGrip() != null ? mesh.leftGrip().boneIndex() : this.bLeftHand);

        resetToRestPose();
        applyExpression(mesh.defaultExpression(), CompanionExpression.BLINK_OPEN);
    }

    private static ModelPart createEmptyHumanoidRoot() {
        MeshDefinition md = new MeshDefinition();
        PartDefinition root = md.getRoot();
        for (String name : new String[] {"head", "hat", "body", "right_arm", "left_arm", "right_leg", "left_leg"}) {
            root.addOrReplaceChild(name, CubeListBuilder.create(), PartPose.ZERO);
        }
        return LayerDefinition.create(md, 16, 16).bakeRoot();
    }

    private int[] buildChain(int leafIdx) {
        if (leafIdx < 0) {
            return new int[0];
        }
        RiggedCompanionMesh.BoneData[] bones = this.mesh.bones();
        int len = 0;
        for (int cur = leafIdx; cur >= 0; cur = bones[cur].parentIndex) {
            len++;
        }
        int[] chain = new int[len];
        int pos = len - 1;
        for (int cur = leafIdx; cur >= 0; cur = bones[cur].parentIndex) {
            chain[pos--] = cur;
        }
        return chain;
    }

    public RiggedCompanionMesh mesh() {
        return this.mesh;
    }

    public void setUseStarClasp(boolean useStarClasp) {
        this.useStarClasp = useStarClasp;
    }

    public void setRearPackVisible(boolean rearPackVisible) {
        this.rearPackVisible = rearPackVisible;
    }

    public void setGogglesVisible(boolean gogglesVisible) {
        this.gogglesVisible = gogglesVisible;
    }

    public void setExpressionOverride(CompanionExpression override) {
        this.expressionOverride = override;
    }

    public CompanionExpression getActiveExpression() {
        return this.activeExpression;
    }

    public int getActiveBlinkStage() {
        return this.activeBlinkStage;
    }

    public CompanionProceduralAnimator.PoseDelta getLastPoseDelta() {
        return this.lastPoseDelta;
    }

    public boolean isBoneVisible(String boneName) {
        int idx = this.mesh.boneIndex(boneName);
        return idx >= 0 && this.visible[idx];
    }

    public void setBoneVisible(String boneName, boolean vis) {
        int idx = this.mesh.boneIndex(boneName);
        if (idx >= 0) {
            this.visible[idx] = vis;
        }
    }

    /** Resets every bone to its baked rest pose and applies modular accessory visibility flags. */
    public void resetToRestPose() {
        RiggedCompanionMesh.BoneData[] bones = this.mesh.bones();
        for (int i = 0; i < this.boneCount; i++) {
            RiggedCompanionMesh.BoneData b = bones[i];
            this.posX[i] = b.restOffX;
            this.posY[i] = b.restOffY;
            this.posZ[i] = b.restOffZ;
            this.rotX[i] = b.restRx;
            this.rotY[i] = b.restRy;
            this.rotZ[i] = b.restRz;
            this.visible[i] = b.defaultVisible;
        }
        if (this.bStarClasp >= 0) {
            this.visible[this.bStarClasp] = this.useStarClasp;
        }
        if (this.bPlainBuckle >= 0) {
            this.visible[this.bPlainBuckle] = !this.useStarClasp;
        }
        if (this.bRearPack >= 0) {
            this.visible[this.bRearPack] = this.rearPackVisible;
        }
        if (this.bGoggles >= 0) {
            this.visible[this.bGoggles] = this.gogglesVisible;
        }
        if (this.bPropManual >= 0) {
            this.visible[this.bPropManual] = false;
        }
        this.activeEyesUv = null;
        this.activeMouthUv = null;
    }

    /** Adds a Blockbench-space translation (model units) and ZYX rotation (degrees) to a named bone. */
    public void addBonePoseBb(String boneName, float tx, float ty, float tz, float rxDeg, float ryDeg, float rzDeg) {
        int idx = this.mesh.boneIndex(boneName);
        addBbPos(idx, tx, ty, tz);
        addBbRotDeg(idx, rxDeg, ryDeg, rzDeg);
    }

    /** Applies a facial expression's UV-slot overrides and 3D brow deltas plus optional blink stage. */
    public void applyExpression(CompanionExpression expr, int blinkStage) {
        CompanionExpression resolved = expr != null ? expr : this.mesh.defaultExpression();
        this.activeExpression = resolved;
        this.activeBlinkStage = blinkStage;
        RiggedCompanionMesh.ExpressionData ed = this.mesh.expression(resolved);
        if (ed != null) {
            this.activeEyesUv = ed.eyesUv;
            this.activeMouthUv = ed.mouthUv;
            for (int i = 0; i < ed.boneIdx.length; i++) {
                int bi = ed.boneIdx[i];
                int o = i * 3;
                this.posX[bi] += ed.posMc[o];
                this.posY[bi] += ed.posMc[o + 1];
                this.posZ[bi] += ed.posMc[o + 2];
                this.rotX[bi] += ed.rotMc[o];
                this.rotY[bi] += ed.rotMc[o + 1];
                this.rotZ[bi] += ed.rotMc[o + 2];
            }
        } else {
            this.activeEyesUv = null;
            this.activeMouthUv = null;
        }
        if (resolved != CompanionExpression.EYES_CLOSED) {
            if (blinkStage == CompanionExpression.BLINK_CLOSED && this.mesh.eyesClosedEyesUv() != null) {
                this.activeEyesUv = this.mesh.eyesClosedEyesUv();
            } else if (blinkStage == CompanionExpression.BLINK_HALF && this.mesh.blinkHalfEyesUv() != null) {
                this.activeEyesUv = this.mesh.blinkHalfEyesUv();
            }
        }
    }

    @Override
    public void setupAnim(
            AriaCompanionEntity entity,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch) {
        float safeAttack = Float.isFinite(this.attackTime) ? Mth.clamp(this.attackTime, 0.0F, 1.0F) : 0.0F;
        if (entity == null) {
            this.crouching = false;
            CompanionProceduralAnimator.AnimationInput base = CompanionProceduralAnimator.AnimationInput.builder()
                    .ageInTicks(ageInTicks)
                    .limbSwing(limbSwing)
                    .limbSwingAmount(limbSwingAmount)
                    .targetHeadYawDeg(netHeadYaw)
                    .targetHeadPitchDeg(headPitch)
                    .attackTime(safeAttack)
                    .build();
            applyRigPose(RigPoseInput.defaults(base), null);
            return;
        }
        this.crouching = entity.isCrouching();
        boolean thinking = CompanionClientPoseState.isClientThinking();
        CompanionProceduralAnimator.AnimationInput base = CompanionProceduralAnimator.AnimationInput.fromEntity(
                entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, safeAttack, thinking);
        CompanionClientPoseState.EntityPoseMemory memory = CompanionClientPoseState.getOrCreate(entity.getUUID());
        Vec3 dm = entity.getDeltaMovement();
        float vy = dm == null ? 0.0F : (float) dm.y;
        float maxHp = entity.getMaxHealth();
        float hpRatio = (Float.isFinite(maxHp) && maxHp > 0.0F) ? entity.getHealth() / maxHp : 1.0F;
        boolean swimming = entity.isSwimming() || this.swimAmount > 0.25F
                || (entity.isInWater() && !entity.onGround() && base.horizontalSpeed() > 0.08F);
        boolean quietStay = base.mode() == AriaCompanionMode.STAY
                && !base.dialogueFocused()
                && !base.busyInCombat()
                && !base.hasLookTarget()
                && !thinking
                && !base.hasMainHandItem()
                && !base.hasOffhandItem()
                && entity.onGround()
                && !swimming
                && !base.crouching()
                && !base.riding()
                && base.limbSwingAmount() < 0.04F;
        float phase = (finite(ageInTicks) + (memory.blinkSeed() & 0x1FF)) % STAY_READ_CYCLE_TICKS;
        if (phase < 0.0F) {
            phase += STAY_READ_CYCLE_TICKS;
        }
        boolean reading = quietStay && phase >= 400.0F && phase < 400.0F + STAY_READ_WINDOW_TICKS;
        applyRigPose(
                new RigPoseInput(
                        base,
                        entity.onGround(),
                        entity.isSprinting(),
                        swimming,
                        entity.isSleeping(),
                        entity.hurtTime > 0,
                        reading,
                        vy,
                        hpRatio),
                memory);
    }

    /** Headless-testable full skeletal pose and expression evaluation. */
    public CompanionProceduralAnimator.PoseDelta applyRigPose(
            RigPoseInput rig, CompanionClientPoseState.EntityPoseMemory memory) {
        resetToRestPose();
        if (rig == null || rig.base() == null) {
            this.lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;
            applyExpression(this.expressionOverride != null ? this.expressionOverride : this.mesh.defaultExpression(),
                    CompanionExpression.BLINK_OPEN);
            return this.lastPoseDelta;
        }
        CompanionProceduralAnimator.AnimationInput in = rig.base();
        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(in, memory);
        this.lastPoseDelta = delta;

        float age = finite(in.ageInTicks());
        float swing = finite(in.limbSwing());
        float amt = Mth.clamp(finite(in.limbSwingAmount()), 0.0F, 1.0F);
        float speed = Mth.clamp(finite(in.horizontalSpeed()), 0.0F, 5.0F);
        float atk = Mth.clamp(finite(in.attackTime()), 0.0F, 1.0F);
        float vy = Mth.clamp(finite(rig.verticalSpeed()), -1.5F, 1.5F);
        boolean stay = in.mode() == AriaCompanionMode.STAY;
        float walkDamp = stay ? 0.55F : 1.0F;
        float moveAmt = amt * walkDamp;
        float runBlend = rig.sprinting() ? Mth.clamp(moveAmt * 1.4F, 0.5F, 1.0F)
                : Mth.clamp((Math.max(moveAmt, speed * 3.2F) - 0.58F) / 0.32F, 0.0F, 1.0F);
        boolean airborne = !rig.onGround() && !rig.swimming() && !in.riding();
        boolean reading = rig.readingBook() && !in.hasMainHandItem() && !in.hasOffhandItem()
                && !in.busyInCombat() && !rig.swimming() && atk <= 0.0F && !delta.isWavingArm();

        float breath = Mth.sin(age * (in.busyInCombat() ? 0.14F : 0.085F));
        float idleW = delta.idleWeight();

        // 1. Base locomotion & posture (all deltas written in verified Blockbench degrees).
        if (rig.swimming()) {
            float cyc = age * 0.42F;
            float s = Mth.sin(cyc);
            float c = Mth.cos(cyc);
            addBbPos(this.bPelvis, 0.0F, -2.0F, 0.0F);
            addBbRotDeg(this.bPelvis, -64.0F, 0.0F, s * 6.0F);
            addBbRotDeg(this.bHead, 22.0F, 0.0F, 0.0F);
            // Smooth sign-safe outward roll/yaw as each arm passes horizontal (rx = 90 deg).
            float rPitch = 65.0F + 75.0F * s;
            float lPitch = 65.0F - 75.0F * s;
            float rOver = Mth.clamp((rPitch - 70.0F) / 40.0F, 0.0F, 1.0F);
            float lOver = Mth.clamp((lPitch - 70.0F) / 40.0F, 0.0F, 1.0F);
            addBbRotDeg(this.bRightUpperArm, rPitch, -18.0F * (1.0F - Math.abs(2.0F * rOver - 1.0F)), Mth.lerp(rOver, 24.0F, -24.0F));
            addBbRotDeg(this.bRightForearm, 22.0F + 12.0F * Math.max(0.0F, -c), 0.0F, 0.0F);
            addBbRotDeg(this.bLeftUpperArm, lPitch, 18.0F * (1.0F - Math.abs(2.0F * lOver - 1.0F)), Mth.lerp(lOver, -22.0F, 22.0F));
            addBbRotDeg(this.bLeftForearm, 22.0F + 12.0F * Math.max(0.0F, c), 0.0F, 0.0F);
            addBbRotDeg(this.bRightThigh, 20.0F * s, 0.0F, 4.0F);
            addBbRotDeg(this.bRightShin, -18.0F - 10.0F * Math.max(0.0F, c), 0.0F, 0.0F);
            addBbRotDeg(this.bLeftThigh, -20.0F * s, 0.0F, -4.0F);
            addBbRotDeg(this.bLeftShin, -18.0F - 10.0F * Math.max(0.0F, -c), 0.0F, 0.0F);
            addBbRotDeg(this.bToolPouch, 0.0F, 0.0F, 10.0F);
        } else if (in.riding()) {
            addBbPos(this.bPelvis, 0.0F, -4.8F, 0.4F);
            addBbRotDeg(this.bPelvis, 4.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bWaist, -4.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bRightThigh, 82.0F, -10.0F, 8.0F);
            addBbRotDeg(this.bRightShin, -78.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bLeftThigh, 82.0F, 10.0F, -8.0F);
            addBbRotDeg(this.bLeftShin, -78.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bRightUpperArm, 20.0F, 0.0F, 22.0F);
            addBbRotDeg(this.bRightForearm, 30.0F, -8.0F, -6.0F);
            addBbRotDeg(this.bLeftUpperArm, 20.0F, 0.0F, -16.0F);
            addBbRotDeg(this.bLeftForearm, 30.0F, 8.0F, 6.0F);
            addBbRotDeg(this.bToolPouch, 0.0F, 0.0F, 14.0F);
            addBbRotDeg(this.bBeltRing, 42.0F, 0.0F, 0.0F);
        } else if (airborne) {
            float lift = Mth.clamp(vy * 1.4F, -1.0F, 1.0F);
            addBbRotDeg(this.bPelvis, -4.0F, 0.0F, 2.0F);
            addBbRotDeg(this.bChest, -5.0F + lift * 3.0F, 0.0F, -2.0F);
            addBbRotDeg(this.bRightThigh, 28.0F + lift * 8.0F, 0.0F, 5.0F);
            addBbRotDeg(this.bRightShin, -48.0F - lift * 8.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bRightFoot, -16.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bLeftThigh, -12.0F - lift * 4.0F, 0.0F, -4.0F);
            addBbRotDeg(this.bLeftShin, -26.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bLeftFoot, -18.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bRightUpperArm, 22.0F, 0.0F, 34.0F - lift * 8.0F);
            addBbRotDeg(this.bRightForearm, 34.0F, 0.0F, -6.0F);
            addBbRotDeg(this.bLeftUpperArm, -10.0F, 0.0F, -32.0F + lift * 8.0F);
            addBbRotDeg(this.bLeftForearm, 36.0F, 0.0F, 6.0F);
            addBbRotDeg(this.bToolPouch, -8.0F, 0.0F, 14.0F);
            addBbRotDeg(this.bBeltRing, 20.0F, 0.0F, 0.0F);
        } else {
            // Grounded idle / walk / run blend
            float ph = swing * 0.6662F;
            float c = Mth.cos(ph);
            float s = Mth.sin(ph);
            float legAmp = Mth.lerp(runBlend, 32.0F, 50.0F) * moveAmt;
            float kneeAmp = Mth.lerp(runBlend, 28.0F, 58.0F) * moveAmt;
            float armAmp = Mth.lerp(runBlend, 26.0F, 44.0F) * moveAmt;
            float elbowBase = Mth.lerp(runBlend, 12.0F + 16.0F * moveAmt, 68.0F);
            float bob = -Math.abs(s) * Mth.lerp(runBlend, 0.42F, 0.65F) * moveAmt + runBlend * 0.35F * moveAmt;
            float lean = -Mth.lerp(runBlend, 4.0F, 14.0F) * moveAmt;

            addBbPos(this.bPelvis, 0.0F, bob, 0.0F);
            addBbRotDeg(this.bPelvis, lean * 0.35F, c * 6.0F * moveAmt, -s * 2.5F * moveAmt);
            addBbRotDeg(this.bWaist, lean * 0.35F, -c * 4.5F * moveAmt, s * 1.5F * moveAmt);
            addBbRotDeg(this.bChest, lean * 0.30F + breath * 1.4F * idleW, -c * 4.5F * moveAmt, 0.0F);

            float stanceZ = 1.8F * idleW + 1.5F * moveAmt;
            addBbRotDeg(this.bRightThigh, c * legAmp, -2.5F * idleW, stanceZ);
            addBbRotDeg(this.bRightShin, -Math.max(0.0F, -s) * kneeAmp - 4.0F * moveAmt, 0.0F, 0.0F);
            addBbRotDeg(this.bRightFoot, -c * 8.0F * moveAmt, 0.0F, -stanceZ);

            addBbRotDeg(this.bLeftThigh, -c * legAmp, 2.5F * idleW, -stanceZ);
            addBbRotDeg(this.bLeftShin, -Math.max(0.0F, s) * kneeAmp - 4.0F * moveAmt, 0.0F, 0.0F);
            addBbRotDeg(this.bLeftFoot, c * 8.0F * moveAmt, 0.0F, stanceZ);

            // Right arm maintains >= 20 deg outward abduction to clear the right-hip tool pouch.
            float rAbduct = 20.0F + 2.5F * moveAmt + breath * 1.2F * idleW;
            float lAbduct = -11.5F - 3.5F * moveAmt - breath * 1.2F * idleW;
            addBbRotDeg(this.bRightUpperArm, -c * armAmp + breath * 1.2F * idleW, 0.0F, rAbduct);
            addBbRotDeg(this.bRightForearm, elbowBase + Math.max(0.0F, -c) * 10.0F * moveAmt, 0.0F, -2.0F);
            addBbRotDeg(this.bLeftUpperArm, c * armAmp - breath * 1.2F * idleW, 0.0F, lAbduct);
            addBbRotDeg(this.bLeftForearm, elbowBase + Math.max(0.0F, c) * 10.0F * moveAmt, 0.0F, 2.0F);

            if (in.crouching()) {
                addBbPos(this.bPelvis, 0.0F, -2.2F, 1.3F);
                addBbRotDeg(this.bPelvis, -6.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bWaist, -12.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bChest, -10.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bRightThigh, 34.0F, -3.0F, 4.0F);
                addBbRotDeg(this.bRightShin, -50.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bRightFoot, 18.0F, 0.0F, -2.0F);
                addBbRotDeg(this.bLeftThigh, 28.0F, 3.0F, -4.0F);
                addBbRotDeg(this.bLeftShin, -46.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bLeftFoot, 18.0F, 0.0F, 2.0F);
                addBbRotDeg(this.bRightUpperArm, 14.0F, 0.0F, 3.0F);
                addBbRotDeg(this.bRightForearm, 22.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bLeftUpperArm, 14.0F, 0.0F, -5.0F);
                addBbRotDeg(this.bLeftForearm, 22.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bHead, 18.0F, 0.0F, 0.0F);
            }
        }

        // 2. Held-item posture (natural articulated elbow lift).
        if (!rig.swimming() && atk <= 0.0F) {
            if (in.hasMainHandItem()) {
                scaleBoneRotX(this.bRightUpperArm, 0.45F);
                addBbRotDeg(this.bRightUpperArm, 20.0F, 0.0F, 0.0F);
                addBbRotDeg(this.bRightForearm, 24.0F, 0.0F, -2.0F);
            }
            if (in.hasOffhandItem()) {
                scaleBoneRotX(this.bLeftUpperArm, 0.45F);
                addBbRotDeg(this.bLeftUpperArm, 14.0F, 0.0F, -4.0F);
                addBbRotDeg(this.bLeftForearm, 16.0F, 0.0F, 0.0F);
            }
        }

        // 3. Reading-book pose (empty hands only; displays worn open field manual).
        if (reading) {
            if (this.bPropManual >= 0) {
                this.visible[this.bPropManual] = true;
            }
            setBbRotDeg(this.bLeftUpperArm, 34.0F, -18.0F, -12.0F);
            setBbRotDeg(this.bLeftForearm, 42.0F, -16.0F, 20.0F);
            setBbRotDeg(this.bLeftHand, -12.0F, 0.0F, 0.0F);
            addBbPos(this.bPropManual, 0.8F, 0.5F, -0.4F);
            setBbRotDeg(this.bPropManual, -18.0F, 0.0F, 0.0F);
            setBbRotDeg(this.bRightUpperArm, 32.0F, 18.0F, 18.0F);
            setBbRotDeg(this.bRightForearm, 44.0F, 16.0F, -22.0F);
            setBbRotDeg(this.bRightHand, -18.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bChest, -5.0F, 0.0F, 0.0F);
            addBbRotDeg(this.bHead, -18.0F, 3.0F, -3.0F);
        }

        // 4. Layer shared procedural mood/gesture/head-tracking deltas (already in MC radians!).
        float totalYawRad = Mth.clamp(delta.smoothedHeadYawRad() + delta.headYawDeltaRad(),
                -48.0F * Mth.DEG_TO_RAD, 48.0F * Mth.DEG_TO_RAD);
        float totalPitchRad = Mth.clamp(delta.smoothedHeadPitchRad() + delta.headPitchDeltaRad(),
                -26.0F * Mth.DEG_TO_RAD, 30.0F * Mth.DEG_TO_RAD);
        float totalRollRad = Mth.clamp(delta.headRollDeltaRad(), -18.0F * Mth.DEG_TO_RAD, 18.0F * Mth.DEG_TO_RAD);
        if (!reading) {
            addMcRot(this.bNeck, totalPitchRad * 0.25F, totalYawRad * 0.25F, totalRollRad * 0.25F);
            addMcRot(this.bHead, totalPitchRad * 0.75F, totalYawRad * 0.75F, totalRollRad * 0.75F);
        }
        // Ember-specific slight curious forward lean when examining a target or listening closely.
        if ((in.hasLookTarget() || AriaCompanionEntity.MOOD_CURIOUS.equals(in.moodId())) && !rig.swimming()) {
            addBbRotDeg(this.bChest, -3.0F * idleW, 0.0F, 0.0F);
        }
        addMcRot(this.bChest, delta.bodyPitchDeltaRad(), atk <= 0.0F ? delta.bodyYawDeltaRad() : 0.0F, delta.bodyRollDeltaRad());

        if (!rig.swimming() && !reading && atk <= 0.0F) {
            float gw = Mth.clamp(finite(delta.gestureWeight()), 0.0F, 1.0F);
            if (delta.waveRightArmActive()) {
                float wag = Mth.sin(age * 0.55F) * 14.0F;
                setBbRotDeg(this.bRightUpperArm, 10.0F * gw, 0.0F, Mth.lerp(gw, 21.0F, 102.0F));
                setBbRotDeg(this.bRightForearm, 14.0F * gw, 0.0F, (24.0F + wag) * gw);
            } else {
                addMcRot(this.bRightUpperArm, delta.rightArmPitchDeltaRad(), delta.rightArmYawDeltaRad(),
                        Math.max(0.0F, delta.rightArmRollDeltaRad()));
            }
            if (delta.waveLeftArmActive()) {
                float wag = Mth.sin(age * 0.55F) * 14.0F;
                setBbRotDeg(this.bLeftUpperArm, 10.0F * gw, 0.0F, Mth.lerp(gw, -12.0F, -102.0F));
                setBbRotDeg(this.bLeftForearm, 14.0F * gw, 0.0F, (-24.0F - wag) * gw);
            } else {
                addMcRot(this.bLeftUpperArm, delta.leftArmPitchDeltaRad(), delta.leftArmYawDeltaRad(),
                        Math.min(0.0F, delta.leftArmRollDeltaRad()));
            }
        }

        // 5. Articulated combat attack swing.
        if (atk > 0.0F) {
            float inv = 1.0F - atk;
            float prog = 1.0F - inv * inv * inv * inv;
            float arc = Mth.sin(prog * Mth.PI);
            float twist = Mth.sin(Mth.sqrt(atk) * Mth.TWO_PI) * 16.0F;
            addBbRotDeg(this.bWaist, -4.0F * arc, twist * 0.5F, 0.0F);
            addBbRotDeg(this.bChest, -6.0F * arc, twist * 0.7F, 0.0F);
            setBbRotDeg(this.bRightUpperArm, 24.0F + 68.0F * arc, 16.0F * arc, 22.0F);
            setBbRotDeg(this.bRightForearm, 52.0F - 24.0F * arc, 0.0F, -8.0F * arc);
            setBbRotDeg(this.bRightHand, -26.0F * arc, 0.0F, 0.0F);
        }

        // 6. Lightweight secondary motion (hair clusters, scarf, tool pouch, hanging brass ring).
        float hPitch = Mth.clamp(delta.hairPitchDeltaRad() * Mth.RAD_TO_DEG * 1.6F, -12.0F, 12.0F)
                - (runBlend * 8.0F * moveAmt) - (airborne ? 8.0F : 0.0F) - (rig.swimming() ? 10.0F : 0.0F);
        float hRoll = Mth.clamp(delta.hairRollDeltaRad() * Mth.RAD_TO_DEG * 1.6F, -10.0F, 10.0F);
        float flare = 3.0F * moveAmt + 5.0F * runBlend * moveAmt + (airborne ? 6.0F : 0.0F);
        addBbRotDeg(this.bHairCrown, -hPitch * 0.4F, 0.0F, -hRoll * 0.5F);
        addBbRotDeg(this.bHairBangC, Math.max(0.0F, -hPitch * 0.35F), 0.0F, hRoll * 0.4F);
        addBbRotDeg(this.bHairBangR, Math.max(0.0F, -hPitch * 0.30F), 0.0F, hRoll * 0.3F);
        addBbRotDeg(this.bHairBangL, Math.max(0.0F, -hPitch * 0.30F), 0.0F, hRoll * 0.3F);
        addBbRotDeg(this.bHairSideR, hPitch * 0.35F, 0.0F, Math.max(0.0F, flare * 0.4F + hRoll * 0.3F));
        addBbRotDeg(this.bHairSideL, hPitch * 0.35F, 0.0F, -Math.max(0.0F, flare * 0.4F - hRoll * 0.3F));
        addBbRotDeg(this.bHairFlareR, hPitch * 0.55F, 0.0F, flare + Math.max(0.0F, hRoll * 0.6F));
        addBbRotDeg(this.bHairFlareL, hPitch * 0.55F, 0.0F, -flare - Math.max(0.0F, -hRoll * 0.6F));
        addBbRotDeg(this.bHairBackUp, Math.min(0.0F, hPitch * 0.6F), 0.0F, hRoll * 0.35F);
        addBbRotDeg(this.bHairBackLow, Math.min(0.0F, hPitch * 0.9F), 0.0F, hRoll * 0.55F);
        addBbRotDeg(this.bScarfFront, Math.max(0.0F, -hPitch * 0.35F), 0.0F, 0.0F);
        addBbRotDeg(this.bScarfTailR, Math.min(0.0F, hPitch * 1.4F), 0.0F, 3.0F * moveAmt + hRoll * 0.5F);
        addBbRotDeg(this.bScarfTailL, Math.min(0.0F, hPitch * 1.2F), 0.0F, -3.0F * moveAmt + hRoll * 0.5F);
        float pouchSway = Mth.sin(swing * 0.6662F - 0.6F) * 8.0F * moveAmt;
        addBbRotDeg(this.bToolPouch, pouchSway, 0.0F, 4.0F * moveAmt + 4.0F * runBlend);
        addBbRotDeg(this.bBeltRing, Math.max(0.0F, -pouchSway * 1.8F + 10.0F * moveAmt), 0.0F, hRoll * 0.8F);
        addBbRotDeg(this.bBeltCaliper, Math.min(0.0F, pouchSway * 0.5F), 0.0F, 0.0F);

        // 7. Facial expression + natural 3-stage blinking (zero LLM calls, zero texture swap).
        CompanionExpression expr = this.expressionOverride != null
                ? this.expressionOverride
                : CompanionExpression.resolve(
                        in.moodId(),
                        in.dialogueFocused(),
                        in.clientThinking() || reading,
                        in.busyInCombat(),
                        rig.recentlyHurt(),
                        rig.sleeping(),
                        rig.healthRatio());
        int blink = (this.expressionOverride == CompanionExpression.EYES_CLOSED || rig.sleeping())
                ? CompanionExpression.BLINK_CLOSED
                : CompanionExpression.blinkStage(delta.blinkAmount());
        applyExpression(expr, blink);

        // Keep dummy HumanoidModel head/hat synced for any caller inspecting them.
        this.head.setRotation(totalPitchRad, totalYawRad, totalRollRad);
        this.hat.copyFrom(this.head);
        return delta;
    }

    @Override
    public void renderToBuffer(
            PoseStack poseStack, VertexConsumer buffer, int packedLight, int packedOverlay, int color) {
        PoseStack.Pose basePose = poseStack.last();
        Matrix4f baseMat = basePose.pose();
        Matrix3f baseNrm = basePose.normal();
        RiggedCompanionMesh.BoneData[] bones = this.mesh.bones();
        Quaternionf q = this.scratchQuat;
        Vector3f vp = this.scratchPos;
        Vector3f vn = this.scratchNorm;

        for (int bi = 0; bi < this.boneCount; bi++) {
            RiggedCompanionMesh.BoneData b = bones[bi];
            int pi = b.parentIndex;
            boolean vis = this.visible[bi] && (pi < 0 || this.worldVisible[pi]);
            this.worldVisible[bi] = vis;
            if (!vis) {
                continue;
            }
            Matrix4f wp = this.worldPose[bi];
            Matrix3f wn = this.worldNormal[bi];
            if (pi < 0) {
                wp.set(baseMat);
                wn.set(baseNrm);
            } else {
                wp.set(this.worldPose[pi]);
                wn.set(this.worldNormal[pi]);
            }
            wp.translate(this.posX[bi], this.posY[bi], this.posZ[bi]);
            float rx = this.rotX[bi];
            float ry = this.rotY[bi];
            float rz = this.rotZ[bi];
            if (rx != 0.0F || ry != 0.0F || rz != 0.0F) {
                q.rotationZYX(rz, ry, rx);
                wp.rotate(q);
                wn.rotate(q);
            }
            int qc = b.quadCount;
            if (qc == 0) {
                continue;
            }
            float[] qd = b.quadData;
            byte[] slots = b.quadSlots;
            for (int qi = 0; qi < qc; qi++) {
                int off = qi * RiggedCompanionMesh.QUAD_STRIDE;
                vn.set(qd[off], qd[off + 1], qd[off + 2]);
                wn.transform(vn);
                float nLenSq = vn.lengthSquared();
                if (nLenSq > 1.0e-12F && Math.abs(nLenSq - 1.0F) > 1.0e-4F) {
                    vn.mul(Mth.invSqrt(nLenSq));
                }
                float nx = vn.x;
                float ny = vn.y;
                float nz = vn.z;

                float[] uvOverride = null;
                if (slots != null) {
                    byte s = slots[qi];
                    if (s == RiggedCompanionMesh.SLOT_EYES) {
                        uvOverride = this.activeEyesUv;
                    } else if (s == RiggedCompanionMesh.SLOT_MOUTH) {
                        uvOverride = this.activeMouthUv;
                    }
                }
                for (int vi = 0; vi < 4; vi++) {
                    int vo = off + 3 + vi * 5;
                    wp.transformPosition(qd[vo], qd[vo + 1], qd[vo + 2], vp);
                    float u;
                    float v;
                    if (uvOverride == null) {
                        u = qd[vo + 3];
                        v = qd[vo + 4];
                    } else {
                        u = (vi == 0 || vi == 1) ? uvOverride[0] : uvOverride[2];
                        v = (vi == 0 || vi == 3) ? uvOverride[1] : uvOverride[3];
                    }
                    buffer.addVertex(vp.x, vp.y, vp.z, color, u, v, packedOverlay, packedLight, nx, ny, nz);
                }
            }
        }
    }

    /**
     * Walks the live articulated arm chain to the hand's grip anchor and cancels vanilla
     * {@code ItemInHandLayer}'s fixed post-rotation offset
     * {@code Rx(-90) * Ry(180) * ((isLeft ? -1 : 1)/16, 2/16, -10/16) = ((isLeft ? 1 : -1)/16, 10/16, -2/16)}
     * so held items anchor squarely in the palm across all elbow, wrist, and torso poses.
     */
    @Override
    public void translateToHand(HumanoidArm side, PoseStack poseStack) {
        boolean isLeft = side == HumanoidArm.LEFT;
        int[] chain = isLeft ? this.leftGripChain : this.rightGripChain;
        RiggedCompanionMesh.Anchor anchor = isLeft ? this.mesh.leftGrip() : this.mesh.rightGrip();
        for (int bi : chain) {
            poseStack.translate(this.posX[bi], this.posY[bi], this.posZ[bi]);
            float rx = this.rotX[bi];
            float ry = this.rotY[bi];
            float rz = this.rotZ[bi];
            if (rx != 0.0F || ry != 0.0F || rz != 0.0F) {
                this.scratchQuat.rotationZYX(rz, ry, rx);
                poseStack.mulPose(this.scratchQuat);
            }
        }
        if (anchor != null) {
            poseStack.translate(anchor.localX(), anchor.localY(), anchor.localZ());
        }
        poseStack.translate((isLeft ? -1.0F : 1.0F) * INV_16, -10.0F * INV_16, 2.0F * INV_16);
    }

    private void addBbPos(int idx, float tx, float ty, float tz) {
        if (idx < 0) {
            return;
        }
        this.posX[idx] += -finite(tx) * INV_16;
        this.posY[idx] += -finite(ty) * INV_16;
        this.posZ[idx] += finite(tz) * INV_16;
    }

    private void addBbRotDeg(int idx, float rxDeg, float ryDeg, float rzDeg) {
        if (idx < 0) {
            return;
        }
        this.rotX[idx] += -finite(rxDeg) * Mth.DEG_TO_RAD;
        this.rotY[idx] += -finite(ryDeg) * Mth.DEG_TO_RAD;
        this.rotZ[idx] += finite(rzDeg) * Mth.DEG_TO_RAD;
    }

    private void setBbRotDeg(int idx, float rxDeg, float ryDeg, float rzDeg) {
        if (idx < 0) {
            return;
        }
        RiggedCompanionMesh.BoneData b = this.mesh.bones()[idx];
        this.rotX[idx] = b.restRx - finite(rxDeg) * Mth.DEG_TO_RAD;
        this.rotY[idx] = b.restRy - finite(ryDeg) * Mth.DEG_TO_RAD;
        this.rotZ[idx] = b.restRz + finite(rzDeg) * Mth.DEG_TO_RAD;
    }

    private void addMcRot(int idx, float rxRad, float ryRad, float rzRad) {
        if (idx < 0) {
            return;
        }
        this.rotX[idx] += finite(rxRad);
        this.rotY[idx] += finite(ryRad);
        this.rotZ[idx] += finite(rzRad);
    }

    private void scaleBoneRotX(int idx, float factor) {
        if (idx >= 0) {
            this.rotX[idx] *= factor;
        }
    }

    private static float finite(float v) {
        return Float.isFinite(v) ? v : 0.0F;
    }

    /** Extended per-frame input for headless testing of all 14 skeletal states &amp; 10 expressions. */
    @OnlyIn(Dist.CLIENT)
    public record RigPoseInput(
            CompanionProceduralAnimator.AnimationInput base,
            boolean onGround,
            boolean sprinting,
            boolean swimming,
            boolean sleeping,
            boolean recentlyHurt,
            boolean readingBook,
            float verticalSpeed,
            float healthRatio) {

        public static RigPoseInput defaults(CompanionProceduralAnimator.AnimationInput base) {
            return new RigPoseInput(base, true, false, false, false, false, false, 0.0F, 1.0F);
        }
    }
}
