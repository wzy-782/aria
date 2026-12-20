package com.aria.companion.game;

import com.aria.companion.protocol.ProtocolConstants;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Common-side entity registration for Aria.
 * Strictly free of client-only classes; client renderer registration lives in McClientHooks / AriaCompanionClientRenderer.
 */
public final class AriaEntities {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, ProtocolConstants.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<AriaCompanionEntity>> ARIA_COMPANION =
            ENTITY_TYPES.register(
                    "companion",
                    () -> EntityType.Builder.of(AriaCompanionEntity::new, MobCategory.CREATURE)
                            .sized(0.6F, 1.8F)
                            .eyeHeight(1.62F)
                            .vehicleAttachment(Player.DEFAULT_VEHICLE_ATTACHMENT)
                            .clientTrackingRange(10)
                            .updateInterval(3)
                            .build("companion"));

    private AriaEntities() {}

    public static void register(IEventBus modEventBus) {
        ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(AriaEntities::onAttributeCreation);
    }

    public static void onAttributeCreation(EntityAttributeCreationEvent event) {
        event.put(ARIA_COMPANION.get(), AriaCompanionEntity.createAttributes().build());
    }
}
