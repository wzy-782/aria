package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import io.netty.buffer.ByteBuf;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Common-side C2S payload registration for switching the sender's active companion character.
 *
 * <p>Strictly validates the requested companion ID on the server and never emits dialogue messages,
 * events, or memories referencing the selection screen.
 */
public final class CompanionSelectNetwork {
    public static final String PROTOCOL_VERSION = "1";
    public static final int MAX_COMPANION_ID_LENGTH = 16;
    public static final ResourceLocation SELECT_COMPANION_ID =
            ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "select_companion");

    public record SelectCompanionPayload(String companionId) implements CustomPacketPayload {
        public static final Type<SelectCompanionPayload> TYPE = new Type<>(SELECT_COMPANION_ID);
        public static final StreamCodec<ByteBuf, SelectCompanionPayload> STREAM_CODEC =
                StreamCodec.composite(
                        ByteBufCodecs.stringUtf8(MAX_COMPANION_ID_LENGTH),
                        SelectCompanionPayload::companionId,
                        SelectCompanionPayload::new);

        @Override
        public Type<SelectCompanionPayload> type() {
            return TYPE;
        }
    }

    private CompanionSelectNetwork() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(CompanionSelectNetwork::onRegisterPayloadHandlers);
    }

    public static void onRegisterPayloadHandlers(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToServer(
                SelectCompanionPayload.TYPE,
                SelectCompanionPayload.STREAM_CODEC,
                CompanionSelectNetwork::handleSelectCompanion);
    }

    /**
     * Strictly parses {@code "aria"}, {@code "ember"}, or {@code "lyra"} (trimmed, ASCII-lowercased).
     * Intentionally avoids {@code PlanningCompanionId.fromId}, which folds unknown or blank inputs to ARIA.
     */
    @Nullable
    static PlanningCompanionId parseCompanionId(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "aria" -> PlanningCompanionId.ARIA;
            case "ember" -> PlanningCompanionId.EMBER;
            case "lyra" -> PlanningCompanionId.LYRA;
            default -> null;
        };
    }

    public static void handleSelectCompanion(
            @Nullable SelectCompanionPayload payload, @Nullable IPayloadContext context) {
        if (payload == null || context == null) {
            return;
        }
        context.enqueueWork(() -> {
            PlanningCompanionId chosen = parseCompanionId(payload.companionId());
            if (chosen == null) {
                return;
            }
            if (context.player() instanceof ServerPlayer sp && !sp.isRemoved()) {
                var level = sp.serverLevel();
                var server = level == null ? null : level.getServer();
                if (server != null
                        && server.overworld() != null
                        && AriaWorldData.get(server).getActiveCharacter(sp.getUUID()) == chosen) {
                    return;
                }
                McRegistrationHooks.switchCompanionCharacter(sp, chosen);
            }
        });
    }
}
