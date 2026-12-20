package com.aria.companion.game;

import com.aria.companion.protocol.ProtocolConstants;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Common-side menu registration for Aria.
 * Strictly free of client-only classes; screen registration lives in UxClientHooks.
 */
public final class AriaMenus {
    public static final String COMPANION_EQUIPMENT_PATH = "companion_equipment";

    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, ProtocolConstants.MOD_ID);

    public static final DeferredHolder<MenuType<?>, MenuType<CompanionEquipmentMenu>> COMPANION_EQUIPMENT =
            MENUS.register(
                    COMPANION_EQUIPMENT_PATH,
                    () -> IMenuTypeExtension.create(CompanionEquipmentMenu::new));

    private AriaMenus() {}

    public static void register(IEventBus modEventBus) {
        MENUS.register(modEventBus);
    }
}
