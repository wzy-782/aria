package com.aria.companion.gametest;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Isolated dev-only GameTest mod entrypoint.
 * Lives exclusively in sourceSets.gametest and is never packaged into aria-neoforge-*.jar.
 */
@Mod(AriaGameTestMod.MOD_ID)
public final class AriaGameTestMod {
    public static final String MOD_ID = "aria_gametest";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public AriaGameTestMod(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("Aria isolated GameTest mod initialized (dev-only harness)");
    }
}
