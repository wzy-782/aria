package com.aria.companion;

import com.aria.companion.client.LocalGuideReloadListener;
import com.aria.companion.client.dialogue.AriaSettingsScreen;
import com.aria.companion.client.dialogue.UxClientHooks;
import com.aria.companion.game.McClientHooks;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.protocol.ProtocolConstants;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Lead-owned client-only NeoForge 1.21.1 entrypoint.
 * Wires MC entity renderer & bridge callbacks with UX dialogue screen, settings screen, & keybinds.
 */
@Mod(value = ProtocolConstants.MOD_ID, dist = Dist.CLIENT)
public final class AriaClientMod {
    public AriaClientMod(IEventBus modEventBus, ModContainer modContainer) {
        McClientHooks.registerClient(modEventBus);
        modEventBus.addListener((RegisterClientReloadListenersEvent event) ->
                event.registerReloadListener(new LocalGuideReloadListener()));
        UxClientHooks.registerClient(modEventBus);
        UxClientHooks.bindActionPort(McRegistrationHooks.getActionPort());
        UxClientHooks.bindCloudConfigPort(McRegistrationHooks.getCloudConfigPort());
        McRegistrationHooks.setUiCallback(UxClientHooks.getUiCallback());
        McRegistrationHooks.setDialogueOpenHandler(UxClientHooks::openDialogueScreen);
        modContainer.registerExtensionPoint(
                IConfigScreenFactory.class,
                (container, parent) -> new AriaSettingsScreen(parent, UxClientHooks.getCloudConfigPort(), UxClientHooks.getActionPort()));
        AriaMod.LOGGER.info("Aria companion client UI, settings screen, and renderer hooks wired.");
    }
}
