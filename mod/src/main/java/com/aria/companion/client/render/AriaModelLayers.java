package com.aria.companion.client.render;

import com.aria.companion.protocol.ProtocolConstants;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Client-only model layer registry definitions for Aria companion appearances.
 */
@OnlyIn(Dist.CLIENT)
public final class AriaModelLayers {
    public static final ModelLayerLocation EMBER_LAYER = new ModelLayerLocation(
            ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "ember_companion"), "main");

    private AriaModelLayers() {}

    public static void registerLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(EMBER_LAYER, EmberCompanionModel::createBodyLayer);
    }
}
