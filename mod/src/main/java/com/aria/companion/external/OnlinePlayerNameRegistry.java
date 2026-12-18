package com.aria.companion.external;

import com.aria.companion.protocol.ProtocolConstants;
import com.mojang.authlib.GameProfile;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Thread-safe registry of currently online player names subscribed to NeoForge's game event bus,
 * supplying {@link OutboundPrivacyGuard} so online player names are refused before leaving the
 * machine.
 *
 * <p>Strictly common/dedicated-server safe: zero client-only imports and zero static-init I/O.
 */
@EventBusSubscriber(modid = ProtocolConstants.MOD_ID, bus = EventBusSubscriber.Bus.GAME)
public final class OnlinePlayerNameRegistry {

    private static final ConcurrentHashMap<String, String> ONLINE_PLAYERS = new ConcurrentHashMap<>();

    private OnlinePlayerNameRegistry() {}

    public static void register(String playerName) {
        if (playerName == null) {
            return;
        }
        String trimmed = playerName.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        ONLINE_PLAYERS.put(trimmed.toLowerCase(Locale.ROOT), trimmed);
    }

    public static void unregister(String playerName) {
        if (playerName == null) {
            return;
        }
        String trimmed = playerName.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        ONLINE_PLAYERS.remove(trimmed.toLowerCase(Locale.ROOT));
    }

    public static void clear() {
        ONLINE_PLAYERS.clear();
    }

    public static List<String> snapshot() {
        if (ONLINE_PLAYERS.isEmpty()) {
            return List.of();
        }
        return List.copyOf(ONLINE_PLAYERS.values());
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event == null) {
            return;
        }
        register(extractPlayerName(event.getEntity()));
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event == null) {
            return;
        }
        unregister(extractPlayerName(event.getEntity()));
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        clear();
    }

    private static String extractPlayerName(Player player) {
        if (player == null) {
            return "";
        }
        GameProfile profile = player.getGameProfile();
        if (profile != null && profile.getName() != null && !profile.getName().isBlank()) {
            return profile.getName();
        }
        String scoreboard = player.getScoreboardName();
        return scoreboard == null ? "" : scoreboard;
    }
}
