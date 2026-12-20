package com.aria.companion.game;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lightweight, event-driven server-thread recorder capturing save- and player-scoped exploration
 * observations without ever scanning unloaded chunks, probing unexplored structures or biomes,
 * scanning inventories per tick, or storing exact {@code (x, y, z)} coordinates.
 */
public final class ExplorationObservationRecorder {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.game.exploration");
    public static final int LOCATION_CHECK_INTERVAL_TICKS = 20;

    static final Set<String> ROUTINE_LOW_IMPORTANCE_ITEMS = Set.of(
            "minecraft:cobblestone",
            "minecraft:dirt",
            "minecraft:grass_block",
            "minecraft:netherrack",
            "minecraft:gravel",
            "minecraft:sand",
            "minecraft:red_sand",
            "minecraft:cobbled_deepslate",
            "minecraft:deepslate",
            "minecraft:stone",
            "minecraft:granite",
            "minecraft:diorite",
            "minecraft:andesite",
            "minecraft:tuff",
            "minecraft:basalt",
            "minecraft:air");

    private static final List<String> HIGH_IMPORTANCE_ITEM_TOKENS = List.of(
            "diamond",
            "emerald",
            "netherite",
            "ancient_debris",
            "totem",
            "elytra",
            "trident",
            "nether_star",
            "relic");

    private final ExplorationObservationPort explorationPort;
    private final LongSupplier clockMillis;
    private final boolean persistToSavedData;
    private final ConcurrentHashMap<UUID, String> lastBiomeKeyByPlayer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, String> lastChunkKeyByPlayer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, String> lastLocationKeyByPlayer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, String> lastBiomeIdByPlayer = new ConcurrentHashMap<>();

    public ExplorationObservationRecorder(ExplorationObservationPort explorationPort) {
        this(explorationPort, System::currentTimeMillis, true);
    }

    public ExplorationObservationRecorder(
            ExplorationObservationPort explorationPort, boolean persistToSavedData) {
        this(explorationPort, System::currentTimeMillis, persistToSavedData);
    }

    public ExplorationObservationRecorder(
            ExplorationObservationPort explorationPort,
            LongSupplier clockMillis,
            boolean persistToSavedData) {
        this.explorationPort = Objects.requireNonNull(explorationPort, "explorationPort");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        this.persistToSavedData = persistToSavedData;
    }

    public ExplorationObservationPort getExplorationPort() {
        return explorationPort;
    }

    public void onPlayerLoggedIn(ServerPlayer player, SessionContext session) {
        if (player == null || session == null) {
            return;
        }
        clearPlayerCache(player.getUUID());
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level == null ? null : level.getServer();
        if (persistToSavedData && server != null && server.isSameThread()) {
            hydratePlayerFromSavedData(server, session);
        }
        recordCurrentPlayerArea(player, session);
    }

    public void onPlayerLoggedOut(UUID playerUuid) {
        clearPlayerCache(playerUuid);
    }

    public void clearPlayerCache(UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        lastBiomeKeyByPlayer.remove(playerUuid);
        lastChunkKeyByPlayer.remove(playerUuid);
        lastLocationKeyByPlayer.remove(playerUuid);
        lastBiomeIdByPlayer.remove(playerUuid);
    }

    public void clearAllCaches() {
        lastBiomeKeyByPlayer.clear();
        lastChunkKeyByPlayer.clear();
        lastLocationKeyByPlayer.clear();
        lastBiomeIdByPlayer.clear();
    }

    public String getCachedBiomeKey(UUID playerUuid) {
        return playerUuid == null ? null : lastBiomeKeyByPlayer.get(playerUuid);
    }

    public String getCachedChunkKey(UUID playerUuid) {
        return playerUuid == null ? null : lastChunkKeyByPlayer.get(playerUuid);
    }

    public String getCachedLocationKey(UUID playerUuid) {
        return playerUuid == null ? null : lastLocationKeyByPlayer.get(playerUuid);
    }

    public void hydratePlayerFromSavedData(MinecraftServer server, SessionContext session) {
        if (!persistToSavedData || server == null || session == null || !isValidSession(session)) {
            return;
        }
        try {
            AriaExplorationSavedData savedData = AriaExplorationSavedData.get(server);
            List<ExplorationObservation> persisted = loadPersistedObservationsForSession(savedData, session);
            hydrateFilteredObservations(persisted, session);
        } catch (Throwable ex) {
            LOGGER.debug("Exploration SavedData hydration skipped: {}", ex.getMessage());
        }
    }

    /**
     * Non-destructively hydrates {@link #explorationPort} from persisted observations while
     * filtering excluded companion/player entries (including obsolete {@code aria:aria_companion}).
     */
    void hydrateFilteredObservations(
            List<ExplorationObservation> persistedObservations, SessionContext session) {
        if (session == null
                || !isValidSession(session)
                || persistedObservations == null
                || persistedObservations.isEmpty()) {
            return;
        }
        List<ExplorationObservation> filtered = new ArrayList<>(persistedObservations.size());
        for (ExplorationObservation obs : persistedObservations) {
            if (obs != null
                    && obs.isPublic()
                    && !TargetEntityExclusion.isExcludedObservation(obs, true)) {
                filtered.add(obs);
            }
        }
        if (filtered.isEmpty()) {
            return;
        }
        if (explorationPort instanceof SaveScopedExplorationService service) {
            service.restoreScopeObservations(session, filtered);
            return;
        }
        if (explorationPort.sizeForPlayer(session) == 0) {
            for (ExplorationObservation obs : filtered) {
                explorationPort.recordObservation(session, obs);
            }
        }
    }

    private static List<ExplorationObservation> loadPersistedObservationsForSession(
            AriaExplorationSavedData savedData, SessionContext session) {
        try {
            UUID playerUuid = UUID.fromString(session.playerUuid().trim());
            return savedData.getObservationsForScope(session.saveId(), playerUuid);
        } catch (IllegalArgumentException ex) {
            return savedData.getVisibleObservations(
                    session, null, SaveScopedExplorationService.DEFAULT_MAX_TOTAL_PER_SCOPE);
        }
    }

    /**
     * Rate-limited hook safe to call from {@code ServerTickEvent.Post}; runs at most once every
     * {@value #LOCATION_CHECK_INTERVAL_TICKS} ticks and skips via O(1) exact-position cache whenever
     * the player has not moved.
     */
    public void maybeRecordPlayerAreaOnTick(
            ServerPlayer player, SessionContext session, int serverTickCount) {
        if (Math.floorMod(serverTickCount, LOCATION_CHECK_INTERVAL_TICKS) != 0) {
            return;
        }
        recordCurrentPlayerArea(player, session);
    }

    public void recordCurrentPlayerArea(ServerPlayer player, SessionContext session) {
        if (player == null || player.isRemoved() || player.isSpectator() || session == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        recordLocationOnServerThread(
                player, player.getUUID(), level, player.blockPosition(), session, clockMillis.getAsLong());
    }

    /**
     * Safely records the biome and any structure present at {@code pos} strictly inside a chunk that
     * is already loaded and occupied by the player. Never loads chunks and never probes unexplored
     * structures or biomes.
     */
    public void recordLocationOnServerThread(
            UUID playerUuid,
            ServerLevel level,
            BlockPos pos,
            SessionContext session,
            long nowMs) {
        recordLocationOnServerThread(resolveOnlinePlayer(level, playerUuid), playerUuid, level, pos, session, nowMs);
    }

    private void recordLocationOnServerThread(
            ServerPlayer playerOrNull,
            UUID playerUuid,
            ServerLevel level,
            BlockPos pos,
            SessionContext session,
            long nowMs) {
        if (level == null || pos == null || session == null || !isValidSession(session)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "ExplorationObservationRecorder must run on the server thread");
        }

        String dimension = resolveDimensionId(level);
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        String chunkKey = dimension + "|" + chunkX + "," + chunkZ;
        String locationKey = dimension + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
        if (playerUuid != null && locationKey.equals(lastLocationKeyByPlayer.get(playerUuid))) {
            return;
        }

        // Strict loaded-chunk guard before touching biome or structureManager().
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return;
        }
        LevelChunk currentChunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (currentChunk == null) {
            return;
        }

        long safeNow = nowMs > 0L ? nowMs : Math.max(1L, clockMillis.getAsLong());
        String biomeId = resolveLoadedBiomeId(level, pos);
        if (playerUuid != null) {
            lastChunkKeyByPlayer.put(playerUuid, chunkKey);
            lastLocationKeyByPlayer.put(playerUuid, locationKey);
            if (!biomeId.isEmpty()) {
                lastBiomeIdByPlayer.put(playerUuid, biomeId);
            }
        }

        AttributionTag attributionTag = resolveAttribution(playerOrNull, server);
        if (!biomeId.isEmpty()) {
            String biomeCacheKey = dimension + "|" + biomeId;
            boolean sameBiomeAsPrevious =
                    playerUuid != null && biomeCacheKey.equals(lastBiomeKeyByPlayer.get(playerUuid));
            if (playerUuid != null) {
                lastBiomeKeyByPlayer.put(playerUuid, biomeCacheKey);
            }
            if (!sameBiomeAsPrevious) {
                String ns = namespaceOf(biomeId);
                ExplorationObservation biomeObs = new ExplorationObservation(
                        ObservationKind.BIOME_VISITED,
                        biomeId,
                        resolveLocalizedFallback("biome", biomeId),
                        resolveModId(ns),
                        dimension,
                        biomeId,
                        EncounterState.VISITED,
                        VisibilityLevel.PUBLIC,
                        safeNow,
                        safeNow,
                        1,
                        modAttributionNote(ns, "biome_visited"));
                emitObservation(server, session, biomeObs, attributionTag);
            }
        }

        recordStructuresAtLoadedPos(server, level, pos, dimension, biomeId, session, safeNow, attributionTag);
    }

    public void recordItemPickup(ServerPlayer player, SessionContext session, ItemStack stack) {
        if (player == null || player.isRemoved() || session == null || !isValidSession(session)) {
            return;
        }
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "ExplorationObservationRecorder.recordItemPickup must run on the server thread");
        }
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemKey == null) {
            return;
        }
        String itemId = itemKey.toString().toLowerCase(Locale.ROOT);
        if (isRoutineLowImportanceItem(itemId)) {
            return;
        }
        long nowMs = Math.max(1L, clockMillis.getAsLong());
        String dimension = resolveDimensionId(level);
        String biomeId = resolveCachedOrLoadedBiomeId(player.getUUID(), level, player.blockPosition());
        // Use canonical registry item name so player-renamed anvil names never leak.
        String rawName;
        try {
            rawName = stack.getItem().getDescription().getString();
        } catch (Throwable ex) {
            rawName = "";
        }
        String displayName = safeInline(rawName, 160);
        if (displayName.isEmpty()) {
            displayName = humanizePath(itemKey.getPath());
        }
        String note = classifyItemNote(itemId, itemKey.getNamespace());
        ExplorationObservation obs = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED,
                itemId,
                displayName,
                resolveModId(itemKey.getNamespace()),
                dimension,
                biomeId,
                EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC,
                nowMs,
                nowMs,
                1,
                note);
        emitObservation(server, session, obs, resolveAttribution(player, server));
    }

    public void recordEntityEncounter(ServerPlayer player, SessionContext session, Entity entity) {
        if (player == null
                || player.isRemoved()
                || entity == null
                || entity.isSpectator()
                || session == null
                || !isValidSession(session)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "ExplorationObservationRecorder.recordEntityEncounter must run on the server thread");
        }
        if (TargetEntityExclusion.isExcludedEntity(entity)) {
            return;
        }
        ResourceLocation entityKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (entityKey == null) {
            return;
        }
        String entityId = entityKey.toString().toLowerCase(Locale.ROOT);
        if (TargetEntityExclusion.isExcludedEntityId(entityId, true)) {
            return;
        }
        long nowMs = Math.max(1L, clockMillis.getAsLong());
        String dimension = resolveDimensionId(level);
        String biomeId = resolveCachedOrLoadedBiomeId(player.getUUID(), level, player.blockPosition());
        // Use canonical entity type name so name-tagged entities or usernames never leak.
        String rawName;
        try {
            rawName = entity.getType().getDescription().getString();
        } catch (Throwable ex) {
            rawName = humanizePath(entityKey.getPath());
        }
        String displayName = safeInline(rawName, 160);
        if (displayName.isEmpty()) {
            displayName = humanizePath(entityKey.getPath());
        }
        ExplorationObservation obs = new ExplorationObservation(
                ObservationKind.ENTITY_ENCOUNTERED,
                entityId,
                displayName,
                resolveModId(entityKey.getNamespace()),
                dimension,
                biomeId,
                EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC,
                nowMs,
                nowMs,
                1,
                modAttributionNote(entityKey.getNamespace(), "entity_encountered"));
        emitObservation(server, session, obs, resolveAttribution(player, server));
    }

    public void recordTurnContextPerception(
            ServerPlayer player, SessionContext session, TurnGameContextCapture capture) {
        if (player == null
                || player.isRemoved()
                || capture == null
                || session == null
                || !isValidSession(session)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "ExplorationObservationRecorder.recordTurnContextPerception must run on the server thread");
        }

        recordCurrentPlayerArea(player, session);

        long nowMs = capture.capturedAtMs() > 0L ? capture.capturedAtMs() : Math.max(1L, clockMillis.getAsLong());
        String dimension = capture.dimension().isBlank() ? resolveDimensionId(level) : capture.dimension();
        String biomeId = !capture.currentBiomeId().isBlank()
                ? capture.currentBiomeId()
                : resolveCachedOrLoadedBiomeId(player.getUUID(), level, player.blockPosition());

        AttributionTag attributionTag = resolveAttribution(player, server);
        PerceivedObjectSnapshot held = capture.heldItemPerception();
        if (held != null && held.isValidTarget() && held.objectKind() == PerceivedObjectKind.ITEM) {
            recordPerceivedObject(server, session, held, dimension, biomeId, nowMs, attributionTag);
        } else if (capture.mainHand() != null
                && capture.mainHand().isPresent()
                && !capture.mainHand().mainHandItem().empty()) {
            HeldItemSnapshot mh = capture.mainHand().mainHandItem();
            String itemId = mh.itemId().toLowerCase(Locale.ROOT);
            if (!itemId.isBlank() && !isRoutineLowImportanceItem(itemId)) {
                String ns = namespaceOf(itemId);
                emitObservation(
                        server,
                        session,
                        new ExplorationObservation(
                                ObservationKind.ITEM_OBSERVED,
                                itemId,
                                mh.displayName(),
                                resolveModId(ns),
                                dimension,
                                biomeId,
                                EncounterState.OBSERVED,
                                VisibilityLevel.PUBLIC,
                                nowMs,
                                nowMs,
                                1,
                                classifyItemNote(itemId, ns)),
                        attributionTag);
            }
        }

        PerceivedObjectSnapshot targeted = capture.targetedObjectPerception();
        if (isUnverifiedOrPastTarget(capture, targeted)) {
            return;
        }
        if (targeted != null && targeted.isValidTarget()) {
            recordPerceivedObject(server, session, targeted, dimension, biomeId, nowMs, attributionTag);
        } else if ("entity".equals(capture.targetKind())
                && !capture.targetId().isBlank()
                && !"unknown".equalsIgnoreCase(capture.targetId())
                && !TargetEntityExclusion.isExcludedEntityId(capture.targetId(), true)) {
            String ns = namespaceOf(capture.targetId());
            emitObservation(
                    server,
                    session,
                    new ExplorationObservation(
                            ObservationKind.ENTITY_ENCOUNTERED,
                            capture.targetId(),
                            capture.targetDisplayName(),
                            resolveModId(ns),
                            dimension,
                            biomeId,
                            EncounterState.OBSERVED,
                            VisibilityLevel.PUBLIC,
                            nowMs,
                            nowMs,
                            1,
                            modAttributionNote(ns, "entity_targeted")),
                    attributionTag);
        } else if ("block".equals(capture.targetKind())
                && !capture.targetId().isBlank()
                && !"unknown".equalsIgnoreCase(capture.targetId())
                && !"minecraft:air".equalsIgnoreCase(capture.targetId())) {
            String blockId = capture.targetId().toLowerCase(Locale.ROOT);
            String ns = namespaceOf(blockId);
            String note = isRoutineLowImportanceItem(blockId)
                    ? "routine_low_importance"
                    : modAttributionNote(ns, "block_targeted");
            emitObservation(
                    server,
                    session,
                    new ExplorationObservation(
                            ObservationKind.BLOCK_OBSERVED,
                            blockId,
                            capture.targetDisplayName(),
                            resolveModId(ns),
                            dimension,
                            biomeId,
                            EncounterState.OBSERVED,
                            VisibilityLevel.PUBLIC,
                            nowMs,
                            nowMs,
                            1,
                            note),
                    attributionTag);
        }
    }

    public void recordLandmark(
            ServerPlayer player,
            SessionContext session,
            String landmarkId,
            String displayName,
            EncounterState requestedState,
            String note) {
        if (player == null || session == null || !isValidSession(session)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException(
                    "ExplorationObservationRecorder.recordLandmark must run on the server thread");
        }
        String cleanName = safeInline(displayName, 160);
        String cleanId = landmarkId == null ? "" : landmarkId.trim().toLowerCase(Locale.ROOT);
        if (cleanId.isEmpty() && cleanName.isEmpty()) {
            return;
        }
        long nowMs = Math.max(1L, clockMillis.getAsLong());
        String dimension = resolveDimensionId(level);
        String biomeId = resolveCachedOrLoadedBiomeId(player.getUUID(), level, player.blockPosition());
        EncounterState safeState = requestedState == null ? EncounterState.COMPLETED_UNKNOWN : requestedState;
        String safeNote = safeInline(note, 160);
        if (safeNote.isEmpty()) {
            safeNote = "completion_unknown";
        } else if (!safeNote.contains("completion_unknown")) {
            String combined = safeNote + ";completion_unknown";
            safeNote = combined.length() <= 160 ? combined : "completion_unknown";
        }

        ExplorationObservation obs = new ExplorationObservation(
                ObservationKind.LANDMARK_OBSERVED,
                cleanId.isEmpty() ? "landmark:" + slugify(cleanName) : cleanId,
                cleanName.isEmpty() ? cleanId : cleanName,
                "player",
                dimension,
                biomeId,
                safeState,
                VisibilityLevel.PUBLIC,
                nowMs,
                nowMs,
                1,
                safeNote);
        emitObservation(server, session, obs, resolveAttribution(player, server));
    }

    public static boolean isRoutineLowImportanceItem(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return true;
        }
        return ROUTINE_LOW_IMPORTANCE_ITEMS.contains(itemId.trim().toLowerCase(Locale.ROOT));
    }

    public record LoadedStructureInfo(String structureId, String displayName) {
        public LoadedStructureInfo {
            structureId = structureId == null ? "" : structureId.trim().toLowerCase(Locale.ROOT);
            displayName = displayName == null ? "" : safeInline(displayName, 160);
        }
    }

    /**
     * Safely detects structures whose actual piece bounding boxes physically contain {@code pos}
     * strictly inside already-loaded chunks. Never loads chunks and never leaks aggregate bounding
     * boxes when no piece contains {@code pos}.
     */
    public static List<LoadedStructureInfo> detectOccupiedStructuresAtLoadedPos(
            ServerLevel level, BlockPos pos, int maxCount) {
        if (level == null || pos == null || maxCount <= 0) {
            return List.of();
        }
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return List.of();
        }
        try {
            var chunkSource = level.getChunkSource();
            if (chunkSource == null || chunkSource.getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
                return List.of();
            }
            var structureManager = level.structureManager();
            if (structureManager == null) {
                return List.of();
            }
            Map<Structure, LongSet> structuresAt = structureManager.getAllStructuresAt(pos);
            if (structuresAt == null || structuresAt.isEmpty()) {
                return List.of();
            }
            Optional<Registry<Structure>> structureRegOpt =
                    level.registryAccess().registry(Registries.STRUCTURE);
            if (structureRegOpt.isEmpty()) {
                return List.of();
            }
            Registry<Structure> structureReg = structureRegOpt.get();
            TreeMap<String, LoadedStructureInfo> deduped = new TreeMap<>();
            for (Map.Entry<Structure, LongSet> entry : structuresAt.entrySet()) {
                Structure structure = entry.getKey();
                LongSet startChunks = entry.getValue();
                if (structure == null || startChunks == null || startChunks.isEmpty()) {
                    continue;
                }
                ResourceLocation key = structureReg.getKey(structure);
                if (key == null) {
                    continue;
                }
                StructurePresence presence =
                        checkStructurePresenceInLoadedStarts(level, pos, structure, startChunks);
                if (!presence.shouldRecord) {
                    continue;
                }
                String structureId = key.toString().toLowerCase(Locale.ROOT);
                deduped.putIfAbsent(
                        structureId,
                        new LoadedStructureInfo(
                                structureId, resolveLocalizedFallback("structure", structureId)));
            }
            if (deduped.isEmpty()) {
                return List.of();
            }
            List<LoadedStructureInfo> out = new ArrayList<>(Math.min(maxCount, deduped.size()));
            for (LoadedStructureInfo info : deduped.values()) {
                if (out.size() >= maxCount) {
                    break;
                }
                out.add(info);
            }
            return List.copyOf(out);
        } catch (Throwable ex) {
            // Honest fallback: never crash or fabricate structure state.
            LOGGER.debug("Structure lookup skipped safely at loaded pos: {}", ex.getMessage());
            return List.of();
        }
    }

    private void recordStructuresAtLoadedPos(
            MinecraftServer server,
            ServerLevel level,
            BlockPos pos,
            String dimension,
            String biomeId,
            SessionContext session,
            long nowMs,
            AttributionTag attributionTag) {
        List<LoadedStructureInfo> occupied = detectOccupiedStructuresAtLoadedPos(level, pos, Integer.MAX_VALUE);
        for (LoadedStructureInfo info : occupied) {
            ExplorationObservation obs = new ExplorationObservation(
                    ObservationKind.STRUCTURE_OBSERVED,
                    info.structureId(),
                    info.displayName(),
                    resolveModId(namespaceOf(info.structureId())),
                    dimension,
                    biomeId,
                    EncounterState.VISITED,
                    VisibilityLevel.PUBLIC,
                    nowMs,
                    nowMs,
                    1,
                    "completion_unknown");
            emitObservation(server, session, obs, attributionTag);
        }
    }

    private static StructurePresence checkStructurePresenceInLoadedStarts(
            ServerLevel level, BlockPos pos, Structure structure, LongSet startChunks) {
        LongIterator it = startChunks.iterator();
        while (it.hasNext()) {
            long packedChunkPos = it.nextLong();
            int startChunkX = ChunkPos.getX(packedChunkPos);
            int startChunkZ = ChunkPos.getZ(packedChunkPos);
            // Never trigger chunk loading for a remote structure start chunk.
            LevelChunk startChunk = level.getChunkSource().getChunkNow(startChunkX, startChunkZ);
            if (startChunk == null) {
                continue;
            }
            StructureStart start = startChunk.getStartForStructure(structure);
            if (start == null || !start.isValid()) {
                continue;
            }
            // Record ONLY when the player's position is physically inside an actual structure piece;
            // never expose nearby/unloaded/aggregate-bounding-box underground structures as OBSERVED.
            if (level.structureManager().structureHasPieceAt(pos, start)) {
                return new StructurePresence(true, EncounterState.VISITED, "completion_unknown");
            }
        }
        return new StructurePresence(false, EncounterState.COMPLETED_UNKNOWN, "completion_unknown");
    }

    private static boolean isUnverifiedOrPastTarget(
            TurnGameContextCapture capture, PerceivedObjectSnapshot targeted) {
        if (hasUnverifiedTargetMarker(capture.unknownFields(), false)) {
            return true;
        }
        if (targeted == null) {
            return capture.unknownFields().contains("chunk_unloaded");
        }
        return hasUnverifiedTargetMarker(targeted.unknownFields(), true);
    }

    private static boolean hasUnverifiedTargetMarker(List<String> unknownFields, boolean includeChunkUnloaded) {
        if (unknownFields == null || unknownFields.isEmpty()) {
            return false;
        }
        for (String field : unknownFields) {
            if ("pinned_target_unverified_now".equals(field)
                    || "past_observation".equals(field)
                    || "pinned_target_changed_or_removed".equals(field)
                    || "realtime_state_unknown".equals(field)
                    || (includeChunkUnloaded && "chunk_unloaded".equals(field))) {
                return true;
            }
        }
        return false;
    }

    private void recordPerceivedObject(
            MinecraftServer server,
            SessionContext session,
            PerceivedObjectSnapshot perceived,
            String dimension,
            String biomeId,
            long nowMs,
            AttributionTag attributionTag) {
        if (perceived == null || hasUnverifiedTargetMarker(perceived.unknownFields(), true)) {
            return;
        }
        String id = perceived.registryId().toLowerCase(Locale.ROOT);
        if (id.isEmpty() || "minecraft:air".equals(id)) {
            return;
        }
        ObservationKind kind = switch (perceived.objectKind()) {
            case ITEM -> ObservationKind.ITEM_OBSERVED;
            case BLOCK -> ObservationKind.BLOCK_OBSERVED;
            case ENTITY -> ObservationKind.ENTITY_ENCOUNTERED;
            case STRUCTURE -> ObservationKind.STRUCTURE_OBSERVED;
            default -> null;
        };
        if (kind == null) {
            return;
        }
        if (kind == ObservationKind.ENTITY_ENCOUNTERED
                && TargetEntityExclusion.isExcludedEntityId(id, true)) {
            return;
        }
        if (kind == ObservationKind.ITEM_OBSERVED && isRoutineLowImportanceItem(id)) {
            return;
        }
        ModOwnershipResolution owner = perceived.ownership();
        String ns = perceived.namespace().isBlank() ? namespaceOf(id) : perceived.namespace();
        String modId = (owner != null && !owner.modId().isBlank()) ? owner.modId() : resolveModId(ns);
        EncounterState state = kind == ObservationKind.STRUCTURE_OBSERVED
                ? EncounterState.COMPLETED_UNKNOWN
                : EncounterState.OBSERVED;
        String note;
        if (kind == ObservationKind.STRUCTURE_OBSERVED) {
            note = "completion_unknown";
        } else if (kind == ObservationKind.BLOCK_OBSERVED && isRoutineLowImportanceItem(id)) {
            note = "routine_low_importance";
        } else if (kind == ObservationKind.ITEM_OBSERVED) {
            note = classifyItemNote(id, ns);
        } else if (owner != null) {
            note = "ownership_" + owner.confidence().name().toLowerCase(Locale.ROOT);
        } else {
            note = modAttributionNote(ns, "observed");
        }

        emitObservation(
                server,
                session,
                new ExplorationObservation(
                        kind,
                        id,
                        perceived.displayName(),
                        modId,
                        dimension,
                        biomeId,
                        state,
                        VisibilityLevel.PUBLIC,
                        nowMs,
                        nowMs,
                        1,
                        note),
                attributionTag);
    }

    private void emitObservation(
            MinecraftServer server,
            SessionContext session,
            ExplorationObservation rawObservation,
            AttributionTag attributionTag) {
        if (rawObservation == null
                || !rawObservation.isPublic()
                || TargetEntityExclusion.isExcludedObservation(rawObservation, true)) {
            return;
        }
        AttributionTag tag = attributionTag == null ? AttributionTag.UNSEEN : attributionTag;
        ExplorationObservation observation = rawObservation.attribution() == MemoryAttribution.NONE
                ? rawObservation.withAttribution(tag.attribution(), tag.companionId())
                : rawObservation;
        if (explorationPort instanceof SaveScopedExplorationService service) {
            boolean changed = service.recordObservationAndReportChange(session, observation);
            if (!changed) {
                return;
            }
        } else {
            explorationPort.recordObservation(session, observation);
        }
        if (persistToSavedData && server != null) {
            try {
                AriaExplorationSavedData.get(server).recordObservation(session, observation);
            } catch (Throwable ex) {
                LOGGER.debug("AriaExplorationSavedData write skipped: {}", ex.getMessage());
            }
        }
    }

    private static AttributionTag resolveAttribution(ServerPlayer player, MinecraftServer server) {
        if (player == null) {
            return AttributionTag.UNSEEN;
        }
        try {
            CompanionPresencePolicy.PresenceCheckResult presence =
                    CompanionPresencePolicy.evaluate(player, server);
            if (presence != null && presence.present()) {
                return new AttributionTag(MemoryAttribution.WITNESSED_JOINTLY, presence.activeCharacter().id());
            }
        } catch (Throwable ex) {
            LOGGER.debug("Companion presence check skipped for exploration attribution: {}", ex.getMessage());
        }
        return AttributionTag.UNSEEN;
    }

    private static ServerPlayer resolveOnlinePlayer(ServerLevel level, UUID playerUuid) {
        if (level == null || playerUuid == null) {
            return null;
        }
        try {
            MinecraftServer server = level.getServer();
            if (server != null && server.getPlayerList() != null) {
                return server.getPlayerList().getPlayer(playerUuid);
            }
        } catch (Throwable ignored) {
            // Isolated unit-test levels may not expose a PlayerList.
        }
        return null;
    }

    private record AttributionTag(MemoryAttribution attribution, String companionId) {
        private static final AttributionTag UNSEEN = new AttributionTag(MemoryAttribution.UNSEEN, "");
    }

    private String resolveCachedOrLoadedBiomeId(UUID playerUuid, ServerLevel level, BlockPos pos) {
        String cached = playerUuid == null ? null : lastBiomeIdByPlayer.get(playerUuid);
        if (cached != null && !cached.isEmpty()) {
            return cached;
        }
        if (level == null || pos == null || !level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return "";
        }
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
            return "";
        }
        return resolveLoadedBiomeId(level, pos);
    }

    private static String resolveLoadedBiomeId(ServerLevel level, BlockPos pos) {
        try {
            return level.getBiome(pos)
                    .unwrapKey()
                    .map(key -> key.location().toString().toLowerCase(Locale.ROOT))
                    .orElse("");
        } catch (Throwable ex) {
            return "";
        }
    }

    private static String resolveDimensionId(ServerLevel level) {
        try {
            return level.dimension() == null
                    ? "unknown"
                    : level.dimension().location().toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ex) {
            return "unknown";
        }
    }

    private static String resolveModId(String namespace) {
        if (namespace == null || namespace.isBlank()) {
            return "";
        }
        return namespace.trim().toLowerCase(Locale.ROOT);
    }

    private static String modAttributionNote(String namespace, String baseNote) {
        if (namespace == null || namespace.isBlank()) {
            return baseNote;
        }
        if ("minecraft".equals(namespace)) {
            return baseNote;
        }
        try {
            ModList modList = ModList.get();
            if (modList != null && modList.isLoaded(namespace)) {
                return baseNote + ";mod_confirmed";
            }
        } catch (Throwable ignored) {
            // Outside FML lifecycle (unit tests), fall back cleanly.
        }
        return baseNote + ";namespace_inferred";
    }

    private static String classifyItemNote(String itemId, String namespace) {
        String low = itemId.toLowerCase(Locale.ROOT);
        for (String token : HIGH_IMPORTANCE_ITEM_TOKENS) {
            if (low.contains(token)) {
                return "rare_item_observed";
            }
        }
        if (namespace != null && !namespace.isBlank() && !"minecraft".equals(namespace)) {
            return modAttributionNote(namespace, "modded_item_observed");
        }
        return "item_observed";
    }

    static String resolveLocalizedFallback(String prefix, String registryId) {
        if (registryId == null || registryId.isBlank()) {
            return "";
        }
        int colon = registryId.indexOf(':');
        String ns = colon > 0 ? registryId.substring(0, colon) : "minecraft";
        String path = colon > 0 ? registryId.substring(colon + 1) : registryId;
        String fallback = humanizePath(path);
        try {
            String key = prefix + "." + ns + "." + path.replace('/', '.');
            String resolved = Component.translatableWithFallback(key, fallback).getString();
            String clean = safeInline(resolved, 160);
            return clean.isEmpty() ? fallback : clean;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String humanizePath(String path) {
        if (path == null || path.isBlank()) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        String leaf = slash >= 0 ? path.substring(slash + 1) : path;
        return safeInline(leaf.replace('_', ' '), 160);
    }

    private static String safeInline(String raw, int maxLen) {
        try {
            return SnapshotCapture.sanitizeUntrustedInline(raw, maxLen);
        } catch (Throwable ignored) {
            if (raw == null) {
                return "";
            }
            String trimmed = raw.trim();
            return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
        }
    }

    private static String namespaceOf(String registryId) {
        if (registryId == null) {
            return "";
        }
        int colon = registryId.indexOf(':');
        return colon > 0 ? registryId.substring(0, colon).toLowerCase(Locale.ROOT) : "";
    }

    private static boolean isValidSession(SessionContext session) {
        return session != null
                && session.saveId() != null
                && !session.saveId().isBlank()
                && session.playerUuid() != null
                && !session.playerUuid().isBlank();
    }

    private static String slugify(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]+", "_");
        lower = lower.replaceAll("^_+|_+$", "");
        if (lower.isEmpty()) {
            return "unnamed";
        }
        return lower.length() <= 80 ? lower : lower.substring(0, 80);
    }

    private record StructurePresence(
            boolean shouldRecord, EncounterState encounterState, String note) {}
}
