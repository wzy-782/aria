package com.aria.companion.game;

import com.aria.companion.protocol.ProtocolConstants;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Common-side payload registration for requesting the companion equipment menu.
 * Carries no client-supplied entity ID or slot data so the server always resolves the sender's canonical companion.
 */
public final class CompanionEquipmentNetwork {
    public static final String PROTOCOL_VERSION = "1";
    public static final ResourceLocation OPEN_EQUIPMENT_ID =
            ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "open_companion_equipment");

    public record OpenCompanionEquipmentPayload() implements CustomPacketPayload {
        public static final OpenCompanionEquipmentPayload INSTANCE = new OpenCompanionEquipmentPayload();
        public static final Type<OpenCompanionEquipmentPayload> TYPE = new Type<>(OPEN_EQUIPMENT_ID);
        public static final StreamCodec<ByteBuf, OpenCompanionEquipmentPayload> STREAM_CODEC =
                StreamCodec.unit(INSTANCE);

        @Override
        public Type<OpenCompanionEquipmentPayload> type() {
            return TYPE;
        }
    }

    private CompanionEquipmentNetwork() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(CompanionEquipmentNetwork::onRegisterPayloadHandlers);
    }

    public static void onRegisterPayloadHandlers(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToServer(
                OpenCompanionEquipmentPayload.TYPE,
                OpenCompanionEquipmentPayload.STREAM_CODEC,
                CompanionEquipmentNetwork::handleOpenEquipment);
    }

    private static void handleOpenEquipment(OpenCompanionEquipmentPayload payload, IPayloadContext context) {
        if (context == null) {
            return;
        }
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer serverPlayer) {
                AriaCompanionEntity.openEquipmentMenuFor(serverPlayer);
            }
        });
    }
}
