package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only Mojmap 1.21.1 humanoid model for Ember (Wave 2 geometry: 61 cubes across 17 bone
 * groups plus 5 rotated sub-parts and an empty {@code hat} anchor required by {@link HumanoidModel}),
 * mapped directly from {@code reports/e-art/model/ember.bbmodel} onto the 128x128 atlas
 * {@code assets/aria/textures/entity/ember_field.png}.
 */
@OnlyIn(Dist.CLIENT)
public final class EmberCompanionModel extends HumanoidModel<AriaCompanionEntity> {
    public static final int TEXTURE_WIDTH = 128;
    public static final int TEXTURE_HEIGHT = 128;

    public static final float MAX_HEAD_YAW_DEG = 45.0F;
    public static final float MIN_HEAD_PITCH_DEG = -25.0F;
    public static final float MAX_HEAD_PITCH_DEG = 30.0F;
    public static final float MAX_LEG_SWING_DEG = 45.0F;
    public static final float MAX_ARM_SWING_DEG = 40.0F;

    private static final float MAX_HEAD_YAW_RAD = deg(MAX_HEAD_YAW_DEG);
    private static final float MIN_HEAD_PITCH_RAD = deg(MIN_HEAD_PITCH_DEG);
    private static final float MAX_HEAD_PITCH_RAD = deg(MAX_HEAD_PITCH_DEG);
    private static final float MAX_HEAD_ROLL_RAD = deg(20.0F);
    private static final float MAX_LEG_SWING_RAD = deg(MAX_LEG_SWING_DEG);
    private static final float MAX_ARM_SWING_RAD = deg(MAX_ARM_SWING_DEG);
    private static final float MAX_WAVE_ARM_LIFT_RAD = deg(150.0F);
    private static final float MIN_ARM_ABDUCTION_RAD = 0.015F;
    private static final float MAX_ARM_ABDUCTION_RAD = deg(65.0F);
    private static final float MAX_HAIR_SWAY_RAD = deg(6.0F);
    private static final float MAX_BACKPACK_SWAY_RAD = deg(5.0F);
    private static final float ITEM_HOLD_PITCH_RAD = (float) (Math.PI / 10.0D);

    private final ModelPart hair;
    private final ModelPart hairTuftCrownR;
    private final ModelPart hairTuftCrownL;
    private final ModelPart hairNapeTuftR;
    private final ModelPart hairNapeTuftL;
    private final ModelPart vestDetails;
    private final ModelPart backpack;
    private final ModelPart bpRodUpper;
    private final ModelPart hipGear;
    private final ModelPart rightSleeveCuff;
    private final ModelPart propWrench;
    private final ModelPart leftSleeveCuff;
    private final ModelPart propFieldManual;
    private final ModelPart rightBootCuff;
    private final ModelPart leftBootCuff;

    private Boolean backpackVisibilityOverride;
    private CompanionProceduralAnimator.PoseDelta lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;

    public EmberCompanionModel(ModelPart root) {
        super(root);
        this.hair = this.head.getChild("hair");
        this.hairTuftCrownR = this.hair.getChild("hair_tuft_crown_r");
        this.hairTuftCrownL = this.hair.getChild("hair_tuft_crown_l");
        this.hairNapeTuftR = this.hair.getChild("hair_nape_tuft_r");
        this.hairNapeTuftL = this.hair.getChild("hair_nape_tuft_l");
        this.vestDetails = this.body.getChild("vest_details");
        this.backpack = this.body.getChild("backpack");
        this.bpRodUpper = this.backpack.getChild("bp_rod_upper");
        this.hipGear = this.body.getChild("hip_gear");
        this.rightSleeveCuff = this.rightArm.getChild("right_sleeve_cuff");
        this.propWrench = this.rightArm.getChild("prop_wrench");
        this.leftSleeveCuff = this.leftArm.getChild("left_sleeve_cuff");
        this.propFieldManual = this.leftArm.getChild("prop_field_manual");
        this.rightBootCuff = this.rightLeg.getChild("right_boot_cuff");
        this.leftBootCuff = this.leftLeg.getChild("left_boot_cuff");
    }

    public static LayerDefinition createBodyLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();

        // Empty hat anchor required by HumanoidModel constructor (0 extra cubes).
        root.addOrReplaceChild("hat", CubeListBuilder.create(), PartPose.ZERO);

        PartDefinition head = root.addOrReplaceChild(
                "head",
                CubeListBuilder.create()
                        // head_base
                        .texOffs(0, 0)
                        .addBox(-4.0F, -8.0F, -4.0F, 8.0F, 8.0F, 8.0F, CubeDeformation.NONE),
                PartPose.ZERO);

        PartDefinition hair = head.addOrReplaceChild(
                "hair",
                CubeListBuilder.create()
                        // hair_crown
                        .texOffs(64, 0)
                        .addBox(-4.5F, -8.4F, -4.5F, 9.0F, 1.0F, 9.0F, CubeDeformation.NONE)
                        // hair_back_upper
                        .texOffs(100, 5)
                        .addBox(-4.5F, -7.4F, 3.7F, 9.0F, 4.0F, 1.0F, CubeDeformation.NONE)
                        // hair_side_right_upper
                        .texOffs(64, 11)
                        .addBox(-4.25F, -7.4F, -3.5F, 1.0F, 4.0F, 8.0F, CubeDeformation.NONE)
                        // hair_side_left_upper
                        .texOffs(83, 11)
                        .addBox(3.25F, -7.4F, -3.5F, 1.0F, 4.0F, 8.0F, CubeDeformation.NONE)
                        // hair_side_right_lock
                        .texOffs(102, 11)
                        .addBox(-4.25F, -4.0F, -2.5F, 1.0F, 2.0F, 5.0F, CubeDeformation.NONE)
                        // hair_side_left_lock
                        .texOffs(115, 11)
                        .addBox(3.25F, -4.0F, -2.5F, 1.0F, 2.0F, 5.0F, CubeDeformation.NONE)
                        // hair_bangs_upper
                        .texOffs(102, 19)
                        .addBox(-4.0F, -7.5F, -4.55F, 8.0F, 2.0F, 1.0F, CubeDeformation.NONE)
                        // hair_back_mid
                        .texOffs(64, 24)
                        .addBox(-4.0F, -3.4F, 3.85F, 8.0F, 2.0F, 1.0F, CubeDeformation.NONE)
                        // hair_nape_tuft_center
                        .texOffs(83, 24)
                        .addBox(-2.0F, -1.4F, 3.7F, 4.0F, 1.0F, 1.0F, CubeDeformation.NONE)
                        // hair_bang_sweep_l
                        .texOffs(94, 24)
                        .addBox(1.2F, -5.4F, -4.65F, 3.0F, 1.0F, 1.0F, CubeDeformation.NONE)
                        // hair_bang_strand_r
                        .texOffs(103, 24)
                        .addBox(-4.2F, -5.5F, -4.65F, 2.0F, 1.0F, 1.0F, CubeDeformation.NONE),
                PartPose.ZERO);

        hair.addOrReplaceChild(
                "hair_tuft_crown_r",
                CubeListBuilder.create()
                        // hair_tuft_crown_r
                        .texOffs(100, 0)
                        .addBox(-2.0F, -1.0F, -2.0F, 3.0F, 1.0F, 4.0F, CubeDeformation.NONE),
                PartPose.offsetAndRotation(-1.5F, -8.1F, 0.5F, 0.0F, 0.0F, deg(-10.0F)));

        hair.addOrReplaceChild(
                "hair_tuft_crown_l",
                CubeListBuilder.create()
                        // hair_tuft_crown_l
                        .texOffs(114, 0)
                        .addBox(-1.5F, -1.0F, -2.0F, 3.0F, 1.0F, 4.0F, CubeDeformation.NONE),
                PartPose.offsetAndRotation(2.0F, -8.1F, 1.5F, deg(-8.0F), 0.0F, deg(8.0F)));

        hair.addOrReplaceChild(
                "hair_nape_tuft_r",
                CubeListBuilder.create()
                        // hair_nape_tuft_r
                        .texOffs(120, 5)
                        .addBox(-1.5F, 0.0F, -0.25F, 2.0F, 1.0F, 1.0F, CubeDeformation.NONE),
                PartPose.offsetAndRotation(-2.5F, -1.6F, 4.0F, deg(-10.0F), 0.0F, deg(-8.0F)));

        hair.addOrReplaceChild(
                "hair_nape_tuft_l",
                CubeListBuilder.create()
                        // hair_nape_tuft_l
                        .texOffs(120, 7)
                        .addBox(-0.5F, 0.0F, -0.25F, 2.0F, 1.0F, 1.0F, CubeDeformation.NONE),
                PartPose.offsetAndRotation(2.5F, -1.6F, 4.0F, deg(-10.0F), 0.0F, deg(8.0F)));

        PartDefinition body = root.addOrReplaceChild(
                "body",
                CubeListBuilder.create()
                        // body_base
                        .texOffs(16, 16)
                        .addBox(-4.0F, 0.0F, -2.0F, 8.0F, 12.0F, 4.0F, CubeDeformation.NONE),
                PartPose.ZERO);

        body.addOrReplaceChild(
                "vest_details",
                CubeListBuilder.create()
                        // vest_back_panel
                        .texOffs(64, 30)
                        .addBox(-4.0F, 2.0F, 1.25F, 8.0F, 8.0F, 1.0F, new CubeDeformation(-0.05F))
                        // vest_front_right
                        .texOffs(82, 30)
                        .addBox(-3.8F, 2.0F, -2.3F, 3.0F, 8.0F, 1.0F, CubeDeformation.NONE)
                        // vest_front_left
                        .texOffs(92, 30)
                        .addBox(0.8F, 2.0F, -2.3F, 3.0F, 8.0F, 1.0F, CubeDeformation.NONE)
                        // vest_pocket_right
                        .texOffs(102, 30)
                        .addBox(-2.8F, 6.2F, -2.6F, 2.0F, 3.0F, 1.0F, CubeDeformation.NONE)
                        // vest_pocket_left
                        .texOffs(110, 30)
                        .addBox(0.8F, 3.2F, -2.6F, 2.0F, 3.0F, 1.0F, CubeDeformation.NONE)
                        // vest_collar_right
                        .texOffs(102, 36)
                        .addBox(-2.8F, 1.7F, -2.35F, 2.0F, 1.0F, 1.0F, CubeDeformation.NONE)
                        // vest_collar_left
                        .texOffs(110, 36)
                        .addBox(0.8F, 1.7F, -2.35F, 2.0F, 1.0F, 1.0F, CubeDeformation.NONE),
                PartPose.ZERO);

        PartDefinition backpack = body.addOrReplaceChild(
                "backpack",
                CubeListBuilder.create()
                        // bp_main_pack
                        .texOffs(0, 64)
                        .addBox(-3.0F, 2.8F, 2.25F, 6.0F, 8.0F, 4.0F, CubeDeformation.NONE)
                        // bp_top_flap
                        .texOffs(26, 64)
                        .addBox(-3.5F, 2.7F, 2.4F, 7.0F, 2.0F, 4.0F, new CubeDeformation(0.15F))
                        // bp_side_pouch_r
                        .texOffs(52, 64)
                        .addBox(-3.95F, 6.0F, 3.3F, 1.0F, 4.0F, 3.0F, CubeDeformation.NONE)
                        // bp_front_pocket
                        .texOffs(26, 71)
                        .addBox(-2.5F, 6.0F, 5.9F, 5.0F, 4.0F, 1.0F, CubeDeformation.NONE)
                        // bp_flap_strap_r
                        .texOffs(42, 71)
                        .addBox(-2.2F, 3.7F, 5.95F, 1.0F, 2.0F, 1.0F, new CubeDeformation(-0.2F))
                        // bp_flap_strap_l
                        .texOffs(47, 71)
                        .addBox(1.2F, 3.7F, 5.95F, 1.0F, 2.0F, 1.0F, new CubeDeformation(-0.2F))
                        // bp_bedroll
                        .texOffs(0, 78)
                        .addBox(-4.0F, 10.5F, 3.9F, 8.0F, 2.0F, 2.0F, new CubeDeformation(-0.15F))
                        // bp_side_pouch_l
                        .texOffs(24, 78)
                        .addBox(2.95F, 6.0F, 3.3F, 1.0F, 4.0F, 3.0F, CubeDeformation.NONE)
                        // bp_strap_right_top
                        .texOffs(34, 78)
                        .addBox(-3.65F, 1.25F, -2.95F, 1.0F, 1.0F, 6.0F, new CubeDeformation(-0.3F))
                        // bp_strap_left_top
                        .texOffs(48, 78)
                        .addBox(2.65F, 1.25F, -2.95F, 1.0F, 1.0F, 6.0F, new CubeDeformation(-0.3F))
                        // bp_strap_right_front
                        .texOffs(0, 87)
                        .addBox(-3.65F, 1.25F, -3.0F, 1.0F, 9.0F, 1.0F, new CubeDeformation(-0.3F))
                        // bp_strap_left_front
                        .texOffs(6, 87)
                        .addBox(2.65F, 1.25F, -3.0F, 1.0F, 9.0F, 1.0F, new CubeDeformation(-0.3F))
                        // bp_tool_tube_r
                        .texOffs(12, 87)
                        .addBox(-3.6F, 2.2F, 6.0F, 1.0F, 4.0F, 1.0F, new CubeDeformation(0.05F))
                        // bp_strap_right_back
                        .texOffs(24, 87)
                        .addBox(-3.65F, 1.25F, 1.95F, 1.0F, 3.0F, 1.0F, new CubeDeformation(-0.3F))
                        // bp_strap_left_back
                        .texOffs(30, 87)
                        .addBox(2.65F, 1.25F, 1.95F, 1.0F, 3.0F, 1.0F, new CubeDeformation(-0.3F)),
                PartPose.ZERO);

        backpack.addOrReplaceChild(
                "bp_rod_upper",
                CubeListBuilder.create()
                        // bp_rod_upper
                        .texOffs(18, 87)
                        .addBox(-0.5F, -5.9F, -0.5F, 1.0F, 6.0F, 1.0F, new CubeDeformation(-0.15F)),
                PartPose.offsetAndRotation(-3.1F, 2.4F, 6.5F, deg(-12.0F), 0.0F, deg(-32.0F)));

        body.addOrReplaceChild(
                "hip_gear",
                CubeListBuilder.create()
                        // hip_belt_buckle
                        .texOffs(64, 74)
                        .addBox(-1.0F, -1.9F, -2.75F, 2.0F, 1.0F, 1.0F, new CubeDeformation(-0.25F))
                        // hip_pouch_front_right
                        .texOffs(72, 74)
                        .addBox(-3.0F, -2.85F, -3.05F, 2.0F, 2.0F, 1.0F, new CubeDeformation(-0.25F))
                        // hip_caliper_case_left
                        .texOffs(80, 74)
                        .addBox(1.95F, -2.85F, -3.05F, 1.0F, 2.0F, 1.0F, new CubeDeformation(-0.25F)),
                PartPose.offset(0.0F, 12.0F, 0.0F));

        PartDefinition rightArm = root.addOrReplaceChild(
                "right_arm",
                CubeListBuilder.create()
                        // right_arm_base
                        .texOffs(40, 16)
                        .addBox(-2.0F, -2.0F, -2.0F, 3.0F, 12.0F, 4.0F, CubeDeformation.NONE),
                PartPose.offset(-5.0F, 2.0F, 0.0F));

        rightArm.addOrReplaceChild(
                "right_sleeve_cuff",
                CubeListBuilder.create()
                        // right_sleeve_cuff_ring
                        .texOffs(64, 44)
                        .addBox(-2.25F, 3.4F, -2.0F, 3.0F, 2.0F, 4.0F, new CubeDeformation(0.2F)),
                PartPose.ZERO);

        rightArm.addOrReplaceChild(
                "prop_wrench",
                CubeListBuilder.create()
                        // wrench_handle
                        .texOffs(80, 64)
                        .addBox(-0.5F, -0.5F, -3.7F, 1.0F, 1.0F, 5.0F, new CubeDeformation(-0.2F))
                        // wrench_collar
                        .texOffs(96, 64)
                        .addBox(-0.5F, -1.0F, -4.1F, 1.0F, 2.0F, 1.0F, new CubeDeformation(-0.1F))
                        // wrench_jaw_upper
                        .texOffs(102, 64)
                        .addBox(-0.5F, -1.1F, -5.3F, 1.0F, 1.0F, 2.0F, new CubeDeformation(-0.15F))
                        // wrench_jaw_lower
                        .texOffs(102, 68)
                        .addBox(-0.5F, 0.1F, -5.3F, 1.0F, 1.0F, 2.0F, new CubeDeformation(-0.15F)),
                PartPose.offsetAndRotation(-0.5F, 9.4F, -0.5F, deg(56.0F), 0.0F, 0.0F));

        PartDefinition leftArm = root.addOrReplaceChild(
                "left_arm",
                CubeListBuilder.create()
                        // left_arm_base
                        .texOffs(32, 48)
                        .addBox(-1.0F, -2.0F, -2.0F, 3.0F, 12.0F, 4.0F, CubeDeformation.NONE),
                PartPose.offset(5.0F, 2.0F, 0.0F));

        leftArm.addOrReplaceChild(
                "left_sleeve_cuff",
                CubeListBuilder.create()
                        // left_sleeve_cuff_ring
                        .texOffs(80, 44)
                        .addBox(-0.75F, 3.4F, -2.0F, 3.0F, 2.0F, 4.0F, new CubeDeformation(0.2F)),
                PartPose.ZERO);

        leftArm.addOrReplaceChild(
                "prop_field_manual",
                CubeListBuilder.create()
                        // manual_body
                        .texOffs(64, 64)
                        .addBox(0.0F, -2.0F, -4.1F, 1.0F, 4.0F, 3.0F, new CubeDeformation(0.1F))
                        // manual_tab_top
                        .texOffs(74, 64)
                        .addBox(0.0F, -1.8F, -4.85F, 1.0F, 1.0F, 1.0F, new CubeDeformation(-0.25F))
                        // manual_tab_mid
                        .texOffs(74, 67)
                        .addBox(0.0F, -0.6F, -4.85F, 1.0F, 1.0F, 1.0F, new CubeDeformation(-0.25F))
                        // manual_tab_low
                        .texOffs(74, 70)
                        .addBox(0.0F, 0.6F, -4.85F, 1.0F, 1.0F, 1.0F, new CubeDeformation(-0.25F)),
                PartPose.offset(0.0F, 9.0F, 0.0F));

        PartDefinition rightLeg = root.addOrReplaceChild(
                "right_leg",
                CubeListBuilder.create()
                        // right_leg_base
                        .texOffs(0, 16)
                        .addBox(-2.1F, 0.0F, -2.0F, 4.0F, 12.0F, 4.0F, CubeDeformation.NONE),
                PartPose.offset(-1.9F, 12.0F, 0.0F));

        rightLeg.addOrReplaceChild(
                "right_boot_cuff",
                CubeListBuilder.create()
                        // right_boot_cuff_ring
                        .texOffs(64, 80)
                        .addBox(-2.35F, -1.3F, -2.0F, 4.0F, 2.0F, 4.0F, new CubeDeformation(0.2F))
                        // right_boot_toe
                        .texOffs(82, 80)
                        .addBox(-1.6F, 2.0F, -2.4F, 3.0F, 2.0F, 1.0F, CubeDeformation.NONE),
                PartPose.offset(0.0F, 8.0F, 0.0F));

        PartDefinition leftLeg = root.addOrReplaceChild(
                "left_leg",
                CubeListBuilder.create()
                        // left_leg_base
                        .texOffs(16, 48)
                        .addBox(-1.9F, 0.0F, -2.0F, 4.0F, 12.0F, 4.0F, CubeDeformation.NONE),
                PartPose.offset(1.9F, 12.0F, 0.0F));

        leftLeg.addOrReplaceChild(
                "left_boot_cuff",
                CubeListBuilder.create()
                        // left_boot_cuff_ring
                        .texOffs(92, 80)
                        .addBox(-1.65F, -1.3F, -2.0F, 4.0F, 2.0F, 4.0F, new CubeDeformation(0.2F))
                        // left_boot_toe
                        .texOffs(110, 80)
                        .addBox(-1.4F, 2.0F, -2.4F, 3.0F, 2.0F, 1.0F, CubeDeformation.NONE),
                PartPose.offset(0.0F, 8.0F, 0.0F));

        return LayerDefinition.create(mesh, TEXTURE_WIDTH, TEXTURE_HEIGHT);
    }

    public ModelPart getBackpackPart() {
        return this.backpack;
    }

    public ModelPart getHairPart() {
        return this.hair;
    }

    public ModelPart getHipGearPart() {
        return this.hipGear;
    }

    public ModelPart getPropWrenchPart() {
        return this.propWrench;
    }

    public ModelPart getPropFieldManualPart() {
        return this.propFieldManual;
    }

    public ModelPart getVestDetailsPart() {
        return this.vestDetails;
    }

    public ModelPart getRightSleeveCuffPart() {
        return this.rightSleeveCuff;
    }

    public ModelPart getLeftSleeveCuffPart() {
        return this.leftSleeveCuff;
    }

    public ModelPart getRightBootCuffPart() {
        return this.rightBootCuff;
    }

    public ModelPart getLeftBootCuffPart() {
        return this.leftBootCuff;
    }

    /**
     * Sets an explicit visibility override for the backpack group. Passing {@code null} restores
     * automatic mode-driven visibility (hidden in {@link AriaCompanionMode#STAY}, visible otherwise).
     */
    public void setBackpackVisibilityOverride(Boolean visibleOverride) {
        this.backpackVisibilityOverride = visibleOverride;
        if (visibleOverride != null) {
            this.backpack.visible = visibleOverride;
        }
    }

    public Boolean getBackpackVisibilityOverride() {
        return this.backpackVisibilityOverride;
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
        AriaCompanionMode mode = entity == null ? AriaCompanionMode.IDLE : entity.getCompanionMode();
        boolean hasRightHandItem = false;
        boolean hasLeftHandItem = false;
        if (entity != null) {
            boolean rightMain = entity.getMainArm() == HumanoidArm.RIGHT;
            hasRightHandItem = rightMain
                    ? !entity.getMainHandItem().isEmpty()
                    : !entity.getOffhandItem().isEmpty();
            hasLeftHandItem = rightMain
                    ? !entity.getOffhandItem().isEmpty()
                    : !entity.getMainHandItem().isEmpty();
            this.crouching = entity.isCrouching();
        } else {
            this.crouching = false;
        }

        applyPose(
                limbSwing,
                limbSwingAmount,
                ageInTicks,
                netHeadYaw,
                headPitch,
                mode,
                hasRightHandItem,
                hasLeftHandItem);

        float safeAttackTime = Float.isFinite(this.attackTime) ? Mth.clamp(this.attackTime, 0.0F, 1.0F) : 0.0F;
        if (entity != null) {
            CompanionProceduralAnimator.AnimationInput input = CompanionProceduralAnimator.AnimationInput.fromEntity(
                    entity,
                    limbSwing,
                    limbSwingAmount,
                    ageInTicks,
                    netHeadYaw,
                    headPitch,
                    safeAttackTime,
                    CompanionClientPoseState.isClientThinking());
            CompanionClientPoseState.EntityPoseMemory memory = CompanionClientPoseState.getOrCreate(entity.getUUID());
            CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(input, memory);
            applyProceduralDeltas(delta, safeAttackTime);
        } else {
            this.lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;
        }

        if (entity != null && safeAttackTime > 0.0F) {
            this.attackTime = safeAttackTime;
            this.setupAttackAnimation(entity, sanitizeFinite(ageInTicks));
            this.hat.copyFrom(this.head);
        }
    }

    /**
     * Headless-testable pose evaluation with finite input sanitization, anti-clipping joint clamps,
     * mode-aware posture &amp; backpack toggling, and automatic hand-prop suppression when real items
     * are held.
     */
    public void applyPose(
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch,
            AriaCompanionMode mode,
            boolean hasMainHandItem,
            boolean hasOffhandItem) {
        AriaCompanionMode safeMode = mode == null ? AriaCompanionMode.IDLE : mode;
        float safeLimbSwing = sanitizeFinite(limbSwing);
        float safeLimbSwingAmount = Mth.clamp(sanitizeFinite(limbSwingAmount), 0.0F, 1.0F);
        float safeAgeInTicks = sanitizeFinite(ageInTicks);
        float safeHeadYaw = sanitizeFinite(netHeadYaw);
        float safeHeadPitch = sanitizeFinite(headPitch);

        // Reset all animated bone pivots and rotations to Ember's rest pose before applying deltas.
        this.head.setPos(0.0F, 0.0F, 0.0F);
        this.head.setRotation(0.0F, 0.0F, 0.0F);
        this.hair.setRotation(0.0F, 0.0F, 0.0F);
        this.hairTuftCrownR.resetPose();
        this.hairTuftCrownL.resetPose();
        this.hairNapeTuftR.resetPose();
        this.hairNapeTuftL.resetPose();
        this.body.setPos(0.0F, 0.0F, 0.0F);
        this.body.setRotation(0.0F, 0.0F, 0.0F);
        this.backpack.setRotation(0.0F, 0.0F, 0.0F);
        this.bpRodUpper.resetPose();
        this.rightArm.setPos(-5.0F, 2.0F, 0.0F);
        this.rightArm.setRotation(0.0F, 0.0F, 0.0F);
        this.leftArm.setPos(5.0F, 2.0F, 0.0F);
        this.leftArm.setRotation(0.0F, 0.0F, 0.0F);
        this.rightLeg.setPos(-1.9F, 12.0F, 0.0F);
        this.rightLeg.setRotation(0.0F, 0.0F, 0.0F);
        this.leftLeg.setPos(1.9F, 12.0F, 0.0F);
        this.leftLeg.setRotation(0.0F, 0.0F, 0.0F);

        // Head look clamped to verified hair/collar/backpack-free envelope ([-45°, +45°] yaw, [-25°, +30°] pitch).
        this.head.yRot = deg(Mth.clamp(safeHeadYaw, -MAX_HEAD_YAW_DEG, MAX_HEAD_YAW_DEG));
        this.head.xRot = deg(Mth.clamp(safeHeadPitch, MIN_HEAD_PITCH_DEG, MAX_HEAD_PITCH_DEG));

        // Mode-aware walk & idle amplitudes; STAY uses a calmer, more settled posture.
        boolean stayMode = safeMode == AriaCompanionMode.STAY;
        float walkDamp = stayMode ? 0.5F : 1.0F;
        float idleDamp = stayMode ? 0.45F : 1.0F;

        float legSwing = Mth.cos(safeLimbSwing * 0.6662F) * MAX_LEG_SWING_RAD * safeLimbSwingAmount * walkDamp;
        this.rightLeg.xRot = Mth.clamp(legSwing, -MAX_LEG_SWING_RAD, MAX_LEG_SWING_RAD);
        this.leftLeg.xRot = Mth.clamp(-legSwing, -MAX_LEG_SWING_RAD, MAX_LEG_SWING_RAD);

        float armSwing = Mth.cos(safeLimbSwing * 0.6662F + Mth.PI) * MAX_ARM_SWING_RAD * safeLimbSwingAmount * walkDamp;
        float breatheX = Mth.sin(safeAgeInTicks * 0.067F) * 0.035F * idleDamp;
        float breatheZ = (Mth.cos(safeAgeInTicks * 0.09F) * 0.035F + 0.045F) * idleDamp;

        float rightArmX = armSwing + breatheX;
        float leftArmX = -armSwing - breatheX;
        if (hasMainHandItem) {
            rightArmX = rightArmX * 0.5F - ITEM_HOLD_PITCH_RAD;
        }
        if (hasOffhandItem) {
            leftArmX = leftArmX * 0.5F - ITEM_HOLD_PITCH_RAD;
        }

        this.rightArm.xRot = Mth.clamp(rightArmX, -MAX_ARM_SWING_RAD, MAX_ARM_SWING_RAD);
        this.leftArm.xRot = Mth.clamp(leftArmX, -MAX_ARM_SWING_RAD, MAX_ARM_SWING_RAD);
        // Outward shoulder abduction clears backpack side pouches and vest edges.
        this.rightArm.zRot = breatheZ;
        this.leftArm.zRot = -breatheZ;

        if (this.riding) {
            this.rightArm.xRot = Mth.clamp(this.rightArm.xRot - (float) (Math.PI / 5.0D), -MAX_ARM_SWING_RAD, MAX_ARM_SWING_RAD);
            this.leftArm.xRot = Mth.clamp(this.leftArm.xRot - (float) (Math.PI / 5.0D), -MAX_ARM_SWING_RAD, MAX_ARM_SWING_RAD);
            this.rightLeg.xRot = -1.4137167F;
            this.rightLeg.yRot = (float) (Math.PI / 10.0D);
            this.rightLeg.zRot = 0.07853982F;
            this.leftLeg.xRot = -1.4137167F;
            this.leftLeg.yRot = (float) (-Math.PI / 10.0D);
            this.leftLeg.zRot = -0.07853982F;
        }

        if (this.crouching) {
            this.body.xRot = 0.5F;
            this.rightArm.xRot = Mth.clamp(this.rightArm.xRot + 0.4F, -MAX_ARM_SWING_RAD, MAX_ARM_SWING_RAD);
            this.leftArm.xRot = Mth.clamp(this.leftArm.xRot + 0.4F, -MAX_ARM_SWING_RAD, MAX_ARM_SWING_RAD);
            this.rightLeg.z = 4.0F;
            this.leftLeg.z = 4.0F;
            this.rightLeg.y = 12.2F;
            this.leftLeg.y = 12.2F;
            this.head.y = 4.2F;
            this.body.y = 3.2F;
            this.leftArm.y = 5.2F;
            this.rightArm.y = 5.2F;
        }

        // Accessory & prop visibility: backpack auto-hides in STAY unless explicitly overridden;
        // baked hand props auto-hide whenever a real held item occupies that hand.
        this.backpack.visible = this.backpackVisibilityOverride != null
                ? this.backpackVisibilityOverride
                : !stayMode;
        this.propWrench.visible = !hasMainHandItem;
        this.propFieldManual.visible = !hasOffhandItem;

        this.hat.copyFrom(this.head);
    }

    /**
     * Headless-testable full procedural pose evaluation: runs {@link #applyPose} followed by
     * {@link CompanionProceduralAnimator#evaluate} and {@link #applyProceduralDeltas} within
     * Ember's verified anti-clipping envelope.
     */
    public CompanionProceduralAnimator.PoseDelta applyProceduralPose(
            CompanionProceduralAnimator.AnimationInput input,
            CompanionClientPoseState.EntityPoseMemory memory) {
        if (input == null) {
            this.crouching = false;
            this.riding = false;
            this.attackTime = 0.0F;
            applyPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, AriaCompanionMode.IDLE, false, false);
            this.lastPoseDelta = CompanionProceduralAnimator.PoseDelta.ZERO;
            return this.lastPoseDelta;
        }
        float safeAttackTime = Mth.clamp(sanitizeFinite(input.attackTime()), 0.0F, 1.0F);
        this.crouching = input.crouching();
        this.riding = input.riding();
        this.attackTime = safeAttackTime;
        applyPose(
                input.limbSwing(),
                input.limbSwingAmount(),
                input.ageInTicks(),
                input.targetHeadYawDeg(),
                input.targetHeadPitchDeg(),
                input.mode(),
                input.hasMainHandItem(),
                input.hasOffhandItem());
        CompanionProceduralAnimator.PoseDelta delta = CompanionProceduralAnimator.evaluate(input, memory);
        applyProceduralDeltas(delta, safeAttackTime);
        return delta;
    }

    /**
     * Headless-testable procedural delta layer applied after {@link #applyPose}. Enforces Ember's
     * verified anti-clipping joint bounds (head {@code ±45°} yaw / {@code [-25°, +30°]} pitch,
     * outward arm abduction clearing vest and backpack pouches, backward arm swing {@code <= +40°},
     * tight hair/backpack secondary sway) and always keeps {@code hat} synced to {@code head}.
     */
    public void applyProceduralDeltas(CompanionProceduralAnimator.PoseDelta delta, float attackTime) {
        CompanionProceduralAnimator.PoseDelta safeDelta =
                delta != null ? delta : CompanionProceduralAnimator.PoseDelta.ZERO;
        this.lastPoseDelta = safeDelta;

        float safeAttackTime = Float.isFinite(attackTime) ? Mth.clamp(attackTime, 0.0F, 1.0F) : 0.0F;

        this.head.yRot = Mth.clamp(
                safeDelta.smoothedHeadYawRad() + safeDelta.headYawDeltaRad(),
                -MAX_HEAD_YAW_RAD,
                MAX_HEAD_YAW_RAD);
        this.head.xRot = Mth.clamp(
                safeDelta.smoothedHeadPitchRad() + safeDelta.headPitchDeltaRad(),
                MIN_HEAD_PITCH_RAD,
                MAX_HEAD_PITCH_RAD);
        this.head.zRot = Mth.clamp(safeDelta.headRollDeltaRad(), -MAX_HEAD_ROLL_RAD, MAX_HEAD_ROLL_RAD);
        this.head.y = sanitizeFinite(this.head.y + safeDelta.headBobY());

        this.body.xRot = Mth.clamp(this.body.xRot + safeDelta.bodyPitchDeltaRad(), -deg(35.0F), deg(38.0F));
        this.body.zRot = Mth.clamp(safeDelta.bodyRollDeltaRad(), -deg(8.0F), deg(8.0F));

        if (safeAttackTime <= 0.0F) {
            this.body.yRot = Mth.clamp(this.body.yRot + safeDelta.bodyYawDeltaRad(), -deg(15.0F), deg(15.0F));
            this.rightArm.y = sanitizeFinite(this.rightArm.y + safeDelta.armBobY());
            this.leftArm.y = sanitizeFinite(this.leftArm.y + safeDelta.armBobY());

            float waveKeep = 1.0F - Mth.clamp(sanitizeFinite(safeDelta.gestureWeight()), 0.0F, 1.0F);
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

        // Keep rigid hair and backpack parent shells strictly at rest (0, 0, 0) so they never clip
        // into the head or torso; animate only the 5 loose child parts around their initial poses.
        this.hair.setRotation(0.0F, 0.0F, 0.0F);
        this.backpack.setRotation(0.0F, 0.0F, 0.0F);
        float hairPitch = Mth.clamp(sanitizeFinite(safeDelta.hairPitchDeltaRad()), -MAX_HAIR_SWAY_RAD, MAX_HAIR_SWAY_RAD);
        float hairRoll = Mth.clamp(sanitizeFinite(safeDelta.hairRollDeltaRad()), -MAX_HAIR_SWAY_RAD, MAX_HAIR_SWAY_RAD);
        float packPitch = Mth.clamp(
                sanitizeFinite(safeDelta.backpackPitchDeltaRad()), -MAX_BACKPACK_SWAY_RAD, MAX_BACKPACK_SWAY_RAD);
        float packRoll = Mth.clamp(
                sanitizeFinite(safeDelta.backpackRollDeltaRad()), -MAX_BACKPACK_SWAY_RAD, MAX_BACKPACK_SWAY_RAD);
        // Crown tufts extend upward (y < 0) while nape tufts hang downward (y > 0); invert crown sign
        // so both sway in the same world direction.
        applySecondarySway(this.hairTuftCrownR, -hairPitch, -hairRoll);
        applySecondarySway(this.hairTuftCrownL, -hairPitch, -hairRoll);
        applySecondarySway(this.hairNapeTuftR, hairPitch, hairRoll);
        applySecondarySway(this.hairNapeTuftL, hairPitch, hairRoll);
        applySecondarySway(this.bpRodUpper, packPitch, packRoll);

        this.hat.copyFrom(this.head);
    }

    private void applyArmDelta(
            ModelPart arm,
            boolean waving,
            float waveKeep,
            float sideSign,
            float pitchDelta,
            float yawDelta,
            float rollDelta) {
        float gestureWeight = 1.0F - waveKeep;
        float minX = waving
                ? -Mth.lerp(gestureWeight, MAX_ARM_SWING_RAD, MAX_WAVE_ARM_LIFT_RAD)
                : -MAX_ARM_SWING_RAD;
        float baseX = waving ? arm.xRot * waveKeep : arm.xRot;
        float finalX = Mth.clamp(baseX + pitchDelta, minX, MAX_ARM_SWING_RAD);
        arm.xRot = finalX;
        if (waving) {
            float effBaseZ = sideSign > 0.0F
                    ? Math.max(arm.zRot, MIN_ARM_ABDUCTION_RAD)
                    : Math.min(arm.zRot, -MIN_ARM_ABDUCTION_RAD);
            float gatedYaw = CompanionProceduralAnimator.gateWaveArmYaw(
                    finalX, arm.yRot * waveKeep + yawDelta, sideSign, this.head.yRot, this.head.xRot, gestureWeight);
            float gatedRoll = CompanionProceduralAnimator.blendWaveArmRoll(
                    finalX,
                    effBaseZ * waveKeep,
                    rollDelta,
                    sideSign,
                    this.head.yRot,
                    this.head.xRot,
                    gestureWeight,
                    MAX_ARM_ABDUCTION_RAD);
            arm.yRot = Mth.clamp(gatedYaw, -deg(50.0F), deg(50.0F));
            arm.zRot = Mth.clamp(gatedRoll, -MAX_ARM_ABDUCTION_RAD, MAX_ARM_ABDUCTION_RAD);
        } else {
            arm.yRot = Mth.clamp(arm.yRot + yawDelta, -deg(25.0F), deg(25.0F));
            float minZ = sideSign > 0.0F ? MIN_ARM_ABDUCTION_RAD : -MAX_ARM_ABDUCTION_RAD;
            float maxZ = sideSign > 0.0F ? MAX_ARM_ABDUCTION_RAD : -MIN_ARM_ABDUCTION_RAD;
            arm.zRot = Mth.clamp(arm.zRot + rollDelta, minZ, maxZ);
        }
    }

    private static void applySecondarySway(ModelPart part, float pitchDelta, float rollDelta) {
        PartPose init = part.getInitialPose();
        part.setRotation(init.xRot + pitchDelta, init.yRot, init.zRot + rollDelta);
    }

    /**
     * Applies the slim-arm {@code ±0.5F} X offset matching {@link net.minecraft.client.model.PlayerModel}
     * with {@code slim = true} so {@link net.minecraft.client.renderer.entity.layers.ItemInHandLayer}
     * aligns held tools and shields cleanly with Ember's 3-pixel-wide arms.
     */
    @Override
    public void translateToHand(HumanoidArm side, PoseStack poseStack) {
        ModelPart arm = this.getArm(side);
        float slimOffset = 0.5F * (float) (side == HumanoidArm.RIGHT ? 1 : -1);
        arm.x += slimOffset;
        arm.translateAndRotate(poseStack);
        arm.x -= slimOffset;
    }

    private static float deg(float degrees) {
        return degrees * Mth.DEG_TO_RAD;
    }

    private static float sanitizeFinite(float value) {
        return Float.isFinite(value) ? value : 0.0F;
    }
}
