package com.aria.companion.game;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side NeoForge event hooks, local /aria commands, observed container/trade cache,
 * and live GameThreadBridge implementation for Aria.
 * All local controls (/aria summon, follow, stay, bookmark, mute, status) work even when
 * the Python backend is offline.
 */
public final class GameEventCapture {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.game.events");
    private static final int EVENT_FLUSH_INTERVAL_TICKS = 20;
    private static final int MAX_RECENT_CHANGES = 24;
    private static final int MAX_OBSERVED_CONTAINERS = 16;
    private static final int MAX_OBSERVED_TRADES = 32;

    private static final Set<String> ROUTINE_LOW_IMPORTANCE_ITEMS = Set.of(
            "minecraft:cobblestone",
            "minecraft:dirt",
            "minecraft:netherrack",
            "minecraft:gravel",
            "minecraft:sand",
            "minecraft:cobbled_deepslate",
            "minecraft:stone");

    private static final List<String> HIGH_IMPORTANCE_ITEM_TOKENS = List.of(
            "diamond", "emerald", "netherite", "ancient_debris", "totem", "elytra", "trident", "nether_star", "relic");

    private final AriaBridgeService bridgeService;
    private final Map<UUID, SessionContext> playerSessions = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<String>> recentChangesByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, AriaProtocolModels.ObservedContainer>> observedContainersByPlayer =
            new ConcurrentHashMap<>();
    private final Map<UUID, List<AriaProtocolModels.ObservedTrade>> observedTradesByPlayer =
            new ConcurrentHashMap<>();

    private volatile MinecraftServer activeServer;
    private int tickCounter = 0;

    public GameEventCapture(AriaBridgeService bridgeService) {
        this.bridgeService = Objects.requireNonNull(bridgeService, "bridgeService");
    }

    public void register(IEventBus gameEventBus) {
        gameEventBus.addListener(this::onServerStarted);
        gameEventBus.addListener(this::onServerStopping);
        gameEventBus.addListener(this::onPlayerLoggedIn);
        gameEventBus.addListener(this::onPlayerLoggedOut);
        gameEventBus.addListener(this::onPlayerChangedDimension);
        gameEventBus.addListener(this::onItemPickupPost);
        gameEventBus.addListener(this::onLivingDeath);
        gameEventBus.addListener(this::onContainerOpen);
        gameEventBus.addListener(this::onContainerClose);
        gameEventBus.addListener(this::onServerTickPost);
        gameEventBus.addListener(this::onRegisterCommands);
    }

    private void onServerStarted(ServerStartedEvent event) {
        this.activeServer = event.getServer();
        this.bridgeService.setGameBridge(new LiveGameThreadBridge());
        LOGGER.info("Aria server game bridge attached");
    }

    private void onServerStopping(ServerStoppingEvent event) {
        this.bridgeService.onSessionEnded();
        this.bridgeService.setGameBridge(GameThreadBridge.NO_OP);
        this.playerSessions.clear();
        this.recentChangesByPlayer.clear();
        this.observedContainersByPlayer.clear();
        this.observedTradesByPlayer.clear();
        this.activeServer = null;
        this.tickCounter = 0;
    }

    private void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        this.activeServer = server;
        AriaWorldData worldData = AriaWorldData.get(server);
        SessionContext session = new SessionContext(
                "sess-" + UUID.randomUUID(),
                worldData.getSaveId(),
                player.getUUID().toString());
        playerSessions.put(player.getUUID(), session);
        recentChangesByPlayer.remove(player.getUUID());
        observedContainersByPlayer.remove(player.getUUID());
        observedTradesByPlayer.remove(player.getUUID());
        bridgeService.onSessionStarted(session);

        // Ensure companion exists once on first join and deduplicate if any extra copies exist.
        Optional<AriaCompanionEntity> existing =
                AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID());
        if (existing.isPresent()) {
            existing.get().setCompanionMode(worldData.getCompanionMode(player.getUUID()));
        } else if (worldData.getCompanionUuid(player.getUUID()).isEmpty()) {
            try {
                AriaCompanionEntity.summonOrRecall(player);
            } catch (Exception ex) {
                LOGGER.warn("Initial safe Aria summon skipped: {}", ex.getMessage());
            }
        }
    }

    private void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext removed = playerSessions.remove(player.getUUID());
        recentChangesByPlayer.remove(player.getUUID());
        observedContainersByPlayer.remove(player.getUUID());
        observedTradesByPlayer.remove(player.getUUID());
        if (removed != null && bridgeService.getActiveSession().map(removed::equals).orElse(false)) {
            bridgeService.onSessionEnded();
        }
    }

    private void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        String fromDim = event.getFrom().location().toString();
        String toDim = event.getTo().location().toString();
        long now = System.currentTimeMillis();

        if (!bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "dimension_change";
            evt.dedupKey = "dim:" + fromDim + "->" + toDim + ":" + (now / 5_000L);
            evt.summary = "Changed dimension from " + fromDim + " to " + toDim;
            evt.importance = "medium";
            evt.untrusted = false;
            evt.payload.put("from_dimension", fromDim);
            evt.payload.put("to_dimension", toDim);
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "entered " + toDim);

        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        if (worldData.getCompanionMode(player.getUUID()) == AriaCompanionMode.FOLLOW) {
            AriaCompanionEntity.summonOrRecall(player);
        }
    }

    private void onItemPickupPost(ItemEntityPickupEvent.Post event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        ItemStack original = event.getOriginalStack();
        if (original.isEmpty()) {
            return;
        }
        ItemStack remaining = event.getCurrentStack();
        int pickedCount = Math.max(1, original.getCount() - (remaining.isEmpty() ? 0 : remaining.getCount()));
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(original.getItem());
        String itemId = itemKey == null ? "unknown:item" : itemKey.toString();
        long now = System.currentTimeMillis();

        if (!bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "pickup";
            evt.dedupKey = "pickup:" + itemId + ":" + (now / 10_000L);
            evt.summary = "Picked up " + itemId + " x" + pickedCount;
            evt.importance = classifyPickupImportance(itemId);
            evt.untrusted = true;
            evt.payload.put("item_id", itemId);
            evt.payload.put("display_name", SnapshotCapture.truncate(original.getHoverName().getString(), 120));
            evt.payload.put("count", pickedCount);
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "picked up " + itemId + " x" + pickedCount);
    }

    private void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        SessionContext session = playerSessions.get(player.getUUID());
        if (session == null) {
            return;
        }
        DamageSource source = event.getSource();
        long now = System.currentTimeMillis();

        String msgId = source == null ? "unknown" : source.getMsgId();
        String localizedCause = source == null
                ? "unknown"
                : SnapshotCapture.truncate(source.getLocalizedDeathMessage(player).getString(), 240);
        String attackerType = "";
        if (source != null && source.getEntity() != null) {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(source.getEntity().getType());
            if (key != null) {
                attackerType = key.toString();
            }
        }
        String directEntityType = "";
        if (source != null && source.getDirectEntity() != null) {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(source.getDirectEntity().getType());
            if (key != null) {
                directEntityType = key.toString();
            }
        }

        if (!bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "death";
            evt.dedupKey = "death:" + player.getUUID() + ":" + (now / 2_000L);
            evt.summary = "Player died (" + msgId + "): " + localizedCause;
            evt.importance = "high";
            evt.untrusted = true;
            evt.payload.put("damage_msg_id", msgId);
            evt.payload.put("death_message", localizedCause);
            if (!attackerType.isEmpty()) {
                evt.payload.put("attacker_entity_type", attackerType);
            }
            if (!directEntityType.isEmpty()) {
                evt.payload.put("direct_entity_type", directEntityType);
            }
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "died from " + msgId);
    }

    private void onContainerOpen(PlayerContainerEvent.Open event) {
        captureObservedMenu(event.getEntity(), event.getContainer());
    }

    private void onContainerClose(PlayerContainerEvent.Close event) {
        captureObservedMenu(event.getEntity(), event.getContainer());
    }

    private void captureObservedMenu(Entity entity, AbstractContainerMenu menu) {
        if (!(entity instanceof ServerPlayer player) || menu == null || menu == player.inventoryMenu) {
            return;
        }
        long now = System.currentTimeMillis();

        if (menu instanceof MerchantMenu merchantMenu) {
            List<AriaProtocolModels.ObservedTrade> trades = new ArrayList<>();
            for (MerchantOffer offer : merchantMenu.getOffers()) {
                if (trades.size() >= MAX_OBSERVED_TRADES) {
                    break;
                }
                AriaProtocolModels.ItemStackSummary out = SnapshotCapture.summarizeItemStack(offer.getResult());
                if (out == null) {
                    continue;
                }
                List<AriaProtocolModels.ItemStackSummary> inputs = new ArrayList<>(2);
                AriaProtocolModels.ItemStackSummary costA = SnapshotCapture.summarizeItemStack(offer.getCostA());
                if (costA != null) {
                    inputs.add(costA);
                }
                AriaProtocolModels.ItemStackSummary costB = SnapshotCapture.summarizeItemStack(offer.getCostB());
                if (costB != null) {
                    inputs.add(costB);
                }
                if (inputs.isEmpty()) {
                    continue;
                }
                AriaProtocolModels.ObservedTrade trade = new AriaProtocolModels.ObservedTrade();
                trade.tradeId = "trade-" + trades.size() + "-" + out.itemId;
                trade.villagerProfession = "villager";
                trade.locationLabel = player.serverLevel().dimension().location().toString();
                trade.inputs = inputs;
                trade.output = out;
                trade.uses = Math.max(0, offer.getUses());
                trade.maxUses = Math.max(0, offer.getMaxUses());
                trade.observedAtMs = now;
                trade.provenance = "observed_trade";
                trades.add(trade);
            }
            if (!trades.isEmpty()) {
                observedTradesByPlayer.put(player.getUUID(), trades);
            }
            return;
        }

        // Capture non-player container slots strictly separately from carried inventory.
        Container externalContainer = null;
        List<AriaProtocolModels.ItemStackSummary> items = new ArrayList<>();
        for (Slot slot : menu.slots) {
            if (slot.container == player.getInventory()) {
                continue;
            }
            if (externalContainer == null) {
                externalContainer = slot.container;
            }
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && items.size() < 128) {
                AriaProtocolModels.ItemStackSummary summary = SnapshotCapture.summarizeItemStack(stack);
                if (summary != null) {
                    items.add(summary);
                }
            }
        }
        if (externalContainer == null) {
            return;
        }

        String dim = player.serverLevel().dimension().location().toString();
        AriaProtocolModels.Position3D pos;
        String containerId;
        String label = menu.getClass().getSimpleName();
        if (externalContainer instanceof BlockEntity be) {
            pos = new AriaProtocolModels.Position3D(
                    be.getBlockPos().getX(), be.getBlockPos().getY(), be.getBlockPos().getZ());
            containerId = dim + ":" + be.getBlockPos().getX() + "," + be.getBlockPos().getY() + "," + be.getBlockPos().getZ();
            ResourceLocation beKey = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
            if (beKey != null) {
                label = beKey.toString();
            }
        } else {
            pos = new AriaProtocolModels.Position3D(
                    SnapshotCapture.round2(player.getX()),
                    SnapshotCapture.round2(player.getY()),
                    SnapshotCapture.round2(player.getZ()));
            containerId = dim + ":near:" + player.blockPosition().toShortString();
        }

        AriaProtocolModels.ObservedContainer observed = new AriaProtocolModels.ObservedContainer();
        observed.containerId = SnapshotCapture.truncate(containerId, 128);
        observed.label = SnapshotCapture.truncate(label, 200);
        observed.dimension = dim;
        observed.position = pos;
        observed.items = items;
        observed.observedAtMs = now;
        observed.provenance = "observed_container";

        Map<String, AriaProtocolModels.ObservedContainer> cache = observedContainersByPlayer.computeIfAbsent(
                player.getUUID(), ignored -> new LinkedHashMap<>());
        synchronized (cache) {
            cache.remove(observed.containerId);
            while (cache.size() >= MAX_OBSERVED_CONTAINERS) {
                String oldestKey = cache.keySet().iterator().next();
                cache.remove(oldestKey);
            }
            cache.put(observed.containerId, observed);
        }
    }

    private void onServerTickPost(ServerTickEvent.Post event) {
        if (bridgeService.isNativeJavaMode()) {
            return;
        }
        if (++tickCounter >= EVENT_FLUSH_INTERVAL_TICKS) {
            tickCounter = 0;
            bridgeService.flushEventsAsync();
        }
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("aria")
                        .then(Commands.literal("summon").executes(ctx -> executeSummon(ctx.getSource())))
                        .then(Commands.literal("follow").executes(ctx -> executeFollow(ctx.getSource())))
                        .then(Commands.literal("stay").executes(ctx -> executeStay(ctx.getSource())))
                        .then(Commands.literal("bookmark")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> executeBookmark(
                                                ctx.getSource(), StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("mute")
                                .executes(ctx -> executeMute(ctx.getSource(), null))
                                .then(Commands.literal("on").executes(ctx -> executeMute(ctx.getSource(), Boolean.TRUE)))
                                .then(Commands.literal("off").executes(ctx -> executeMute(ctx.getSource(), Boolean.FALSE))))
                        .then(Commands.literal("status").executes(ctx -> executeStatus(ctx.getSource()))));
    }

    private int executeSummon(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        AriaCompanionEntity.SummonResult result = AriaCompanionEntity.summonOrRecall(player);
        String key = result.newlySpawned() ? "message.aria.summoned" : "message.aria.moved_to_player";
        player.sendSystemMessage(Component.translatable(key));
        return 1;
    }

    private int executeFollow(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        boolean applied = AriaCompanionEntity.applyAction(player, AllowedActionType.FOLLOW);
        if (!applied) {
            AriaCompanionEntity.summonOrRecall(player);
            AriaCompanionEntity.applyAction(player, AllowedActionType.FOLLOW);
        }
        bridgeService.issueLocalControl(AllowedActionType.FOLLOW);
        player.sendSystemMessage(Component.translatable("message.aria.follow_set"));
        return 1;
    }

    private int executeStay(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        AriaCompanionEntity.applyAction(player, AllowedActionType.STAY);
        bridgeService.issueLocalControl(AllowedActionType.STAY);
        player.sendSystemMessage(Component.translatable("message.aria.stay_set"));
        return 1;
    }

    private int executeBookmark(CommandSourceStack source, String rawName) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        String label = rawName == null ? "" : rawName.trim();
        if (label.isEmpty()) {
            source.sendFailure(Component.literal("请提供地点名称，例如：/aria bookmark 河对岸高塔"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        String dim = player.serverLevel().dimension().location().toString();
        long now = System.currentTimeMillis();
        AriaWorldData.LocationBookmark bookmark = worldData.addBookmark(
                player.getUUID(), label, dim, player.getX(), player.getY(), player.getZ(), now);

        SessionContext session = playerSessions.get(player.getUUID());
        if (session != null && !bridgeService.isNativeJavaMode()) {
            AriaProtocolModels.GameEvent evt = newBaseEvent(player, session, now);
            evt.eventType = "location_bookmark";
            evt.dedupKey = "bookmark:" + label.toLowerCase(Locale.ROOT);
            evt.summary = "Marked location bookmark: " + label;
            evt.provenance = "player_input";
            evt.importance = "high";
            evt.untrusted = true;
            evt.payload.put("bookmark_id", bookmark.id());
            evt.payload.put("label", bookmark.label());
            bridgeService.enqueueEvent(evt);
        }
        recordRecentChange(player.getUUID(), "bookmarked " + bookmark.label());
        player.sendSystemMessage(Component.translatable("message.aria.bookmark_saved", bookmark.label()));
        return 1;
    }

    private int executeMute(CommandSourceStack source, Boolean explicitState) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        boolean next = explicitState != null ? explicitState : !bridgeService.isSilentMode();
        bridgeService.setSilentMode(next);
        player.sendSystemMessage(Component.literal(
                next ? "Aria：好，我先不主动打扰你。" : "Aria：收到，有重要情况我会提醒你。"));
        return 1;
    }

    private int executeStatus(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("此命令只能由玩家执行。"));
            return 0;
        }
        MinecraftServer server = player.serverLevel().getServer();
        AriaWorldData worldData = AriaWorldData.get(server);
        AriaCompanionMode mode = worldData.getCompanionMode(player.getUUID());
        boolean present = AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID()).isPresent();
        int bookmarkCount = worldData.getBookmarksForOwner(player.getUUID()).size();
        String savePrefix = worldData.getSaveId().length() > 14
                ? worldData.getSaveId().substring(0, 14)
                : worldData.getSaveId();
        String statusLine = String.format(
                Locale.ROOT,
                "Aria 状态 | 实体:%s | 模式:%s | 后端:%s | 静音:%s | 地点书签:%d | 存档:%s",
                present ? "在场" : "未召唤",
                mode.wireName(),
                bridgeService.getConnectionState().name(),
                bridgeService.isSilentMode() ? "开" : "关",
                bookmarkCount,
                savePrefix);
        player.sendSystemMessage(Component.literal(statusLine));
        return 1;
    }

    private void recordRecentChange(UUID playerUuid, String entry) {
        Deque<String> deque = recentChangesByPlayer.computeIfAbsent(playerUuid, ignored -> new ArrayDeque<>());
        synchronized (deque) {
            while (deque.size() >= MAX_RECENT_CHANGES) {
                deque.removeFirst();
            }
            deque.addLast(SnapshotCapture.truncate(entry, 180));
        }
    }

    private static AriaProtocolModels.GameEvent newBaseEvent(ServerPlayer player, SessionContext session, long nowMs) {
        AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
        evt.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        evt.eventId = "evt-" + UUID.randomUUID();
        evt.sessionId = session.sessionId();
        evt.saveId = session.saveId();
        evt.playerUuid = session.playerUuid();
        evt.timestampMs = nowMs;
        evt.dimension = player.serverLevel().dimension().location().toString();
        evt.position = new AriaProtocolModels.Position3D(
                SnapshotCapture.round2(player.getX()),
                SnapshotCapture.round2(player.getY()),
                SnapshotCapture.round2(player.getZ()));
        evt.provenance = "game_event";
        return evt;
    }

    static String classifyPickupImportance(String itemId) {
        if (itemId == null) {
            return "medium";
        }
        String lower = itemId.toLowerCase(Locale.ROOT);
        if (ROUTINE_LOW_IMPORTANCE_ITEMS.contains(lower)) {
            return "low";
        }
        for (String token : HIGH_IMPORTANCE_ITEM_TOKENS) {
            if (lower.contains(token)) {
                return "high";
            }
        }
        return "medium";
    }

    final class LiveGameThreadBridge implements GameThreadBridge {
        @Override
        public void runOnServerThread(Runnable task) {
            MinecraftServer server = activeServer;
            if (server == null || task == null) {
                return;
            }
            if (server.isSameThread()) {
                task.run();
            } else {
                server.execute(task);
            }
        }

        @Override
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            if (session == null) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("session_null"));
            }
            MinecraftServer server = activeServer;
            if (server == null) {
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("server_unavailable"));
            }
            try {
                return server.submit(() -> {
                    try {
                        if (!isSessionStillCurrent(session)) {
                            return MainHandCaptureResult.unavailable("session_stale");
                        }
                        ServerPlayer player = resolveOnlinePlayer(server, session);
                        if (player == null || player.isRemoved()) {
                            return MainHandCaptureResult.unavailable("player_offline");
                        }
                        return SnapshotCapture.captureMainHandOnServerThread(player);
                    } catch (Throwable ex) {
                        LOGGER.warn("Main-hand capture failed safely on server thread: {}", ex.getMessage());
                        return MainHandCaptureResult.unavailable("main_hand_capture_error");
                    }
                });
            } catch (Exception ex) {
                LOGGER.debug("Main-hand capture submission skipped: {}", ex.getMessage());
                return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("server_unavailable"));
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            MinecraftServer server = activeServer;
            if (server == null) {
                return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
            }
            return server.submit(() -> {
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null) {
                    AriaProtocolModels.WorldSnapshot fallback = new AriaProtocolModels.WorldSnapshot();
                    fallback.snapshotId = "snap-" + UUID.randomUUID();
                    fallback.sessionId = session.sessionId();
                    fallback.saveId = session.saveId();
                    fallback.playerUuid = session.playerUuid();
                    fallback.capturedAtMs = System.currentTimeMillis();
                    fallback.unknownFields.add("player_offline");
                    return fallback;
                }
                List<AriaProtocolModels.ObservedContainer> containers = snapshotContainers(player.getUUID());
                List<AriaProtocolModels.ObservedTrade> trades = snapshotTrades(player.getUUID());
                List<String> changes = snapshotRecentChanges(player.getUUID());
                return SnapshotCapture.captureOnServerThread(player, session, containers, trades, changes);
            });
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            MinecraftServer server = activeServer;
            if (server == null) {
                return ApplyOutcome.FAILED_UNAVAILABLE;
            }
            if (!isSessionStillCurrent(session)) {
                return ApplyOutcome.REJECTED_STALE;
            }
            ServerPlayer player = resolveOnlinePlayer(server, session);
            if (player == null) {
                return ApplyOutcome.REJECTED_STALE;
            }
            boolean applied = AriaCompanionEntity.applyAction(player, action);
            return applied ? ApplyOutcome.APPLIED : ApplyOutcome.FAILED_UNAVAILABLE;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            MinecraftServer server = activeServer;
            if (server == null) {
                return false;
            }
            runOnServerThread(() -> {
                if (!isSessionStillCurrent(session)) {
                    return;
                }
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null) {
                    return;
                }
                AriaCompanionEntity.SummonResult result = AriaCompanionEntity.summonOrRecall(player);
                String key = result.newlySpawned() ? "message.aria.summoned" : "message.aria.moved_to_player";
                player.sendSystemMessage(Component.translatable(key));
            });
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {
            MinecraftServer server = activeServer;
            if (server == null || bubbleText == null || bubbleText.isBlank()) {
                return;
            }
            runOnServerThread(() -> {
                ServerPlayer player = resolveOnlinePlayer(server, session);
                if (player == null) {
                    return;
                }
                AriaCompanionEntity.findOrDeduplicateCompanion(server, player.getUUID())
                        .ifPresent(companion -> companion.setOverheadBubble(bubbleText, durationMs));
            });
        }

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            if (session == null) {
                return false;
            }
            UUID playerUuid = parseUuidSafe(session.playerUuid());
            if (playerUuid == null) {
                return false;
            }
            SessionContext current = playerSessions.get(playerUuid);
            return current != null && current.equals(session);
        }

        private ServerPlayer resolveOnlinePlayer(MinecraftServer server, SessionContext session) {
            UUID playerUuid = parseUuidSafe(session.playerUuid());
            if (playerUuid == null) {
                return null;
            }
            return server.getPlayerList().getPlayer(playerUuid);
        }

        private List<AriaProtocolModels.ObservedContainer> snapshotContainers(UUID playerUuid) {
            Map<String, AriaProtocolModels.ObservedContainer> cache = observedContainersByPlayer.get(playerUuid);
            if (cache == null) {
                return List.of();
            }
            synchronized (cache) {
                return new ArrayList<>(cache.values());
            }
        }

        private List<AriaProtocolModels.ObservedTrade> snapshotTrades(UUID playerUuid) {
            List<AriaProtocolModels.ObservedTrade> trades = observedTradesByPlayer.get(playerUuid);
            return trades == null ? List.of() : new ArrayList<>(trades);
        }

        private List<String> snapshotRecentChanges(UUID playerUuid) {
            Deque<String> deque = recentChangesByPlayer.get(playerUuid);
            if (deque == null) {
                return List.of();
            }
            synchronized (deque) {
                return new ArrayList<>(deque);
            }
        }
    }

    private static UUID parseUuidSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
