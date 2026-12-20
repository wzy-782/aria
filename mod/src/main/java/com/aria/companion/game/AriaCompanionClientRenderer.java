package com.aria.companion.game;

import com.aria.companion.client.render.AriaHumanoidCompanionModel;
import com.aria.companion.client.render.AriaModelLayers;
import com.aria.companion.client.render.CompanionAppearanceId;
import com.aria.companion.client.render.CompanionAppearanceResolver;
import com.aria.companion.client.render.CompanionClientPoseState;
import com.aria.companion.client.render.EmberCompanionModel;
import com.aria.companion.client.render.RiggedCompanionMesh;
import com.aria.companion.client.render.RiggedCompanionModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;

/**
 * Client-only renderer for {@link AriaCompanionEntity}, supporting both the default Aria slim
 * player model ({@code assets/aria/textures/entity/aria_companion.png}) and the custom 3D Ember
 * model ({@code assets/aria/textures/entity/ember_field.png}) selected via
 * {@link CompanionAppearanceResolver}.
 *
 * <p>Visual armor suppression: this renderer extends {@link MobRenderer} directly and attaches
 * ONLY {@link ItemInHandLayer}. {@code HumanoidArmorLayer}, {@code CustomHeadLayer}, and
 * {@code ElytraLayer} are intentionally omitted so equipped armor across all 4 armor slots remains
 * visually hidden while real held tools, weapons, and shields still render in-hand.
 *
 * <p>Also renders a short optional overhead speech bubble above the companion's nameplate when active.
 */
@OnlyIn(Dist.CLIENT)
public final class AriaCompanionClientRenderer
        extends MobRenderer<AriaCompanionEntity, HumanoidModel<AriaCompanionEntity>> {

    /**
     * Player-equivalent scale applied when rendering Ember so the 32px model matches vanilla player
     * visual height ({@code 1.875} blocks / {@code 1.62F} eye height).
     */
    public static final float EMBER_RENDER_SCALE = 0.9375F;

    /**
     * Indicates that armor, custom head, and elytra render layers are intentionally omitted.
     */
    public static final boolean VISUAL_ARMOR_SUPPRESSED = true;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final double BUBBLE_MAX_DIST_SQR = 4096.0D;
    private static final int BUBBLE_BG_ARGB = 0xB8182230;
    private static final int BUBBLE_TEXT_ARGB = 0xFFF7EEDB;

    private static volatile String clientBubbleText = "";
    private static volatile long clientBubbleExpiresAtMs = 0L;

    private final PlayerModel<AriaCompanionEntity> ariaModel;
    private final EmberCompanionModel emberModel;
    private final RiggedCompanionModel emberV2Model;

    public AriaCompanionClientRenderer(EntityRendererProvider.Context context) {
        this(
                context,
                new AriaHumanoidCompanionModel(context.bakeLayer(ModelLayers.PLAYER_SLIM)),
                new EmberCompanionModel(context.bakeLayer(AriaModelLayers.EMBER_LAYER)),
                loadOptionalRiggedModel(CompanionAppearanceId.EMBER));
    }

    private AriaCompanionClientRenderer(
            EntityRendererProvider.Context context,
            PlayerModel<AriaCompanionEntity> ariaModel,
            EmberCompanionModel emberModel,
            RiggedCompanionModel emberV2Model) {
        super(context, ariaModel, 0.5F);
        this.ariaModel = ariaModel;
        this.emberModel = emberModel;
        this.emberV2Model = emberV2Model;
        // Attach ONLY ItemInHandLayer (no HumanoidArmorLayer, CustomHeadLayer, or ElytraLayer).
        this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
    }

    private static RiggedCompanionModel loadOptionalRiggedModel(CompanionAppearanceId appearance) {
        String resource = appearance.highFidelityModelResource();
        if (resource == null) {
            return null;
        }
        try {
            return new RiggedCompanionModel(RiggedCompanionMesh.loadClasspath(resource));
        } catch (Exception ex) {
            LOGGER.warn("Failed to load high-fidelity companion model {}; using legacy fallback", resource, ex);
            return null;
        }
    }

    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(AriaEntities.ARIA_COMPANION.get(), AriaCompanionClientRenderer::new);
    }

    public PlayerModel<AriaCompanionEntity> getAriaModel() {
        return this.ariaModel;
    }

    public EmberCompanionModel getEmberModel() {
        return this.emberModel;
    }

    public RiggedCompanionModel getEmberV2Model() {
        return this.emberV2Model;
    }

    /** Pure headless texture selection helper supporting the reversible legacy-model fallback. */
    public static ResourceLocation selectTexture(
            CompanionAppearanceId appearance, boolean useLegacy, boolean hasHighFidelityModel) {
        if (!useLegacy && hasHighFidelityModel && appearance.highFidelityTextureLocation() != null) {
            return appearance.highFidelityTextureLocation();
        }
        return appearance.textureLocation();
    }

    public static void setClientOverheadBubble(String bubbleText, long durationMs) {
        if (bubbleText == null || bubbleText.isBlank() || durationMs <= 0L) {
            clientBubbleText = "";
            clientBubbleExpiresAtMs = 0L;
            return;
        }
        String trimmed = bubbleText.trim();
        if (trimmed.length() > 64) {
            trimmed = trimmed.substring(0, 64);
        }
        clientBubbleText = trimmed;
        clientBubbleExpiresAtMs = System.currentTimeMillis() + Math.min(durationMs, 15_000L);
    }

    public static void clearClientOverheadBubble() {
        clientBubbleText = "";
        clientBubbleExpiresAtMs = 0L;
    }

    public static void setClientThinking(boolean thinking) {
        CompanionClientPoseState.setClientThinking(thinking);
    }

    public static boolean isClientThinking() {
        return CompanionClientPoseState.isClientThinking();
    }

    @Override
    public ResourceLocation getTextureLocation(AriaCompanionEntity entity) {
        CompanionAppearanceId appearance = CompanionAppearanceResolver.resolve(entity);
        boolean hasV2 = appearance == CompanionAppearanceId.EMBER && this.emberV2Model != null;
        return selectTexture(appearance, CompanionAppearanceResolver.useLegacyModels(), hasV2);
    }

    @Override
    protected void scale(AriaCompanionEntity entity, PoseStack poseStack, float partialTickTime) {
        if (CompanionAppearanceResolver.resolve(entity) == CompanionAppearanceId.EMBER) {
            poseStack.scale(EMBER_RENDER_SCALE, EMBER_RENDER_SCALE, EMBER_RENDER_SCALE);
        }
    }

    @Override
    protected boolean shouldShowName(AriaCompanionEntity entity) {
        return entity.hasCustomName() && this.entityRenderDispatcher.distanceToSqr(entity) <= BUBBLE_MAX_DIST_SQR;
    }

    @Override
    public void render(
            AriaCompanionEntity entity,
            float entityYaw,
            float partialTicks,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int packedLight) {
        CompanionAppearanceId appearance = CompanionAppearanceResolver.resolve(entity);
        if (appearance == CompanionAppearanceId.EMBER) {
            this.model = (this.emberV2Model != null && !CompanionAppearanceResolver.useLegacyModels())
                    ? this.emberV2Model
                    : this.emberModel;
        } else {
            this.model = this.ariaModel;
        }
        super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
        String activeBubble = resolveActiveBubble(entity);
        if (!activeBubble.isEmpty()) {
            renderOverheadBubble(entity, activeBubble, poseStack, buffer, packedLight, partialTicks);
        }
    }

    private static String resolveActiveBubble(AriaCompanionEntity entity) {
        long now = System.currentTimeMillis();
        String local = clientBubbleText;
        if (local != null && !local.isEmpty() && now < clientBubbleExpiresAtMs) {
            return local;
        }
        String synced = entity.getOverheadBubbleText();
        return synced == null ? "" : synced.trim();
    }

    private void renderOverheadBubble(
            AriaCompanionEntity entity,
            String text,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            float partialTick) {
        double distSqr = this.entityRenderDispatcher.distanceToSqr(entity);
        if (distSqr > BUBBLE_MAX_DIST_SQR) {
            return;
        }
        Vec3 attach = entity.getAttachments().getNullable(EntityAttachment.NAME_TAG, 0, entity.getViewYRot(partialTick));
        if (attach == null) {
            return;
        }

        Component bubbleComponent = Component.literal("「" + text + "」");
        poseStack.pushPose();
        poseStack.translate(attach.x, attach.y + 0.86D, attach.z);
        poseStack.mulPose(this.entityRenderDispatcher.cameraOrientation());
        poseStack.scale(0.022F, -0.022F, 0.022F);

        Matrix4f matrix = poseStack.last().pose();
        Font font = this.getFont();
        float xOffset = (float) (-font.width(bubbleComponent) / 2);

        font.drawInBatch(
                bubbleComponent,
                xOffset,
                0.0F,
                BUBBLE_TEXT_ARGB,
                false,
                matrix,
                bufferSource,
                Font.DisplayMode.NORMAL,
                BUBBLE_BG_ARGB,
                packedLight);
        poseStack.popPose();
    }
}
