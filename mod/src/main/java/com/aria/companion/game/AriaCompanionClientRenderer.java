package com.aria.companion.game;

import com.aria.companion.protocol.ProtocolConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityAttachment;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;

/**
 * Client-only renderer for Aria using a slim humanoid PlayerModel and original procedural
 * cartographer skin texture (assets/aria/textures/entity/aria_companion.png).
 * Also renders a short optional overhead speech bubble above Aria's nameplate when active.
 */
@OnlyIn(Dist.CLIENT)
public final class AriaCompanionClientRenderer
        extends HumanoidMobRenderer<AriaCompanionEntity, PlayerModel<AriaCompanionEntity>> {

    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "textures/entity/aria_companion.png");
    private static final double BUBBLE_MAX_DIST_SQR = 4096.0D;
    private static final int BUBBLE_BG_ARGB = 0xB8182230;
    private static final int BUBBLE_TEXT_ARGB = 0xFFF7EEDB;

    private static volatile String clientBubbleText = "";
    private static volatile long clientBubbleExpiresAtMs = 0L;

    public AriaCompanionClientRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM), true), 0.5F);
    }

    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(AriaEntities.ARIA_COMPANION.get(), AriaCompanionClientRenderer::new);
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

    @Override
    public ResourceLocation getTextureLocation(AriaCompanionEntity entity) {
        return TEXTURE;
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
