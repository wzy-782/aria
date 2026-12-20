package com.aria.companion;

import com.aria.companion.game.AriaMenus;
import com.aria.companion.game.CompanionEquipmentNetwork;
import com.aria.companion.game.CompanionSelectNetwork;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.protocol.ProtocolConstants;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lead-owned NeoForge 1.21.1 common entrypoint.
 * Strictly avoids client-only class references so dedicated servers load cleanly.
 */
@Mod(ProtocolConstants.MOD_ID)
public final class AriaMod {
    public static final String MOD_ID = ProtocolConstants.MOD_ID;
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public AriaMod(IEventBus modEventBus, ModContainer modContainer) {
        McRegistrationHooks.registerCommon(modEventBus, NeoForge.EVENT_BUS);
        AriaMenus.register(modEventBus);
        CompanionEquipmentNetwork.register(modEventBus);
        CompanionSelectNetwork.register(modEventBus);
        LOGGER.info(
                "Aria companion common bootstrap initialized (schema v{}, runtimeMode={})",
                ProtocolConstants.SCHEMA_VERSION,
                McRegistrationHooks.getOrCreateBridgeService().getRuntimeMode());
    }
}
