package com.aria.companion.game;

import com.aria.companion.client.render.AriaModelLayers;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.IEventBus;

/**
 * Client-only registration hooks for Lead to call from client initialization
 * (guarded by FMLEnvironment.dist.isClient() or a client-only event subscriber).
 */
@OnlyIn(Dist.CLIENT)
public final class McClientHooks {
    private McClientHooks() {}

    public static void registerClient(IEventBus modEventBus) {
        Objects.requireNonNull(modEventBus, "modEventBus");
        modEventBus.addListener(AriaModelLayers::registerLayerDefinitions);
        modEventBus.addListener(AriaCompanionClientRenderer::registerRenderers);
        McRegistrationHooks.setClientThreadExecutor(task -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(task);
            }
        });
        McRegistrationHooks.setClientBubbleListener(AriaCompanionClientRenderer::setClientOverheadBubble);
    }
}
