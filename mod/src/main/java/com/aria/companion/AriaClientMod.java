package com.aria.companion;

import com.aria.companion.client.dialogue.UxClientHooks;
import com.aria.companion.game.McClientHooks;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.protocol.ProtocolConstants;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

/**
 * Lead-owned client-only NeoForge 1.21.1 entrypoint.
 * Wires MC entity renderer & bridge callbacks with UX dialogue screen & keybinds.
 */
@Mod(value = ProtocolConstants.MOD_ID, dist = Dist.CLIENT)
public final class AriaClientMod {
    public AriaClientMod(IEventBus modEventBus, ModContainer modContainer) {
        McClientHooks.registerClient(modEventBus);
        UxClientHooks.registerClient(modEventBus);
        UxClientHooks.bindActionPort(McRegistrationHooks.getActionPort());
        McRegistrationHooks.setUiCallback(UxClientHooks.getUiCallback());
        McRegistrationHooks.setDialogueOpenHandler(UxClientHooks::openDialogueScreen);
        AriaMod.LOGGER.info("Aria companion client UI and renderer hooks wired.");
    }
}
