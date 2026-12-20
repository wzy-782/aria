package com.aria.companion.game;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Per-save persistent exploration observation store persisted in Overworld {@link SavedData}
 * under key {@value #DATA_NAME}.
 *
 * <p>Strictly isolates observations by {@code (saveId, playerUuid)}, persists only bounded
 * {@link VisibilityLevel#PUBLIC} observations, and never writes exact {@code (x, y, z)}
 * coordinates to disk.
 */
public final class AriaExplorationSavedData extends SavedData {
    public static final String DATA_NAME = "aria_exploration_observations";
    public static final int MAX_PERSISTED_SCOPES = 512;

    private static final String TAG_SCOPES = "Scopes";
    private static final String TAG_SAVE_ID = "SaveId";
    private static final String TAG_PLAYER_UUID = "PlayerUuid";
    private static final String TAG_OBSERVATIONS = "Observations";
    private static final String TAG_KIND = "Kind";
    private static final String TAG_REGISTRY_ID = "RegistryId";
    private static final String TAG_DISPLAY_NAME = "DisplayName";
    private static final String TAG_MOD_ID = "ModId";
    private static final String TAG_DIMENSION = "Dimension";
    private static final String TAG_BIOME_ID = "BiomeId";
    private static final String TAG_ENCOUNTER_STATE = "EncounterState";
    private static final String TAG_VISIBILITY = "Visibility";
    private static final String TAG_FIRST_OBSERVED_AT_MS = "FirstObservedAtMs";
    private static final String TAG_LAST_OBSERVED_AT_MS = "LastObservedAtMs";
    private static final String TAG_OBSERVATION_COUNT = "ObservationCount";
    private static final String TAG_NOTE = "Note";
    private static final String TAG_ATTRIBUTION = "Attribution";
    private static final String TAG_WITNESSED_COMPANION_ID = "WitnessedCompanionId";

    private final SaveScopedExplorationService store =
            new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());

    public AriaExplorationSavedData() {}

    public static Factory<AriaExplorationSavedData> factory() {
        return new Factory<>(AriaExplorationSavedData::new, AriaExplorationSavedData::load);
    }

    public static AriaExplorationSavedData get(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return server.overworld().getDataStorage().computeIfAbsent(factory(), DATA_NAME);
    }

    public static AriaExplorationSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        AriaExplorationSavedData data = new AriaExplorationSavedData();
        if (tag == null || !tag.contains(TAG_SCOPES, Tag.TAG_LIST)) {
            return data;
        }
        ListTag scopeList = tag.getList(TAG_SCOPES, Tag.TAG_COMPOUND);
        int loadedScopes = 0;
        for (int i = 0; i < scopeList.size() && loadedScopes < MAX_PERSISTED_SCOPES; i++) {
            CompoundTag scopeTag = scopeList.getCompound(i);
            String saveId = scopeTag.getString(TAG_SAVE_ID).trim();
            String playerUuid = scopeTag.getString(TAG_PLAYER_UUID).trim();
            if (saveId.isEmpty() || playerUuid.isEmpty()) {
                continue;
            }
            if (!scopeTag.contains(TAG_OBSERVATIONS, Tag.TAG_LIST)) {
                continue;
            }
            ListTag obsListTag = scopeTag.getList(TAG_OBSERVATIONS, Tag.TAG_COMPOUND);
            List<ExplorationObservation> parsed = new ArrayList<>(Math.min(obsListTag.size(), 256));
            for (int j = 0; j < obsListTag.size(); j++) {
                ExplorationObservation obs = deserializeObservation(obsListTag.getCompound(j));
                if (obs != null && obs.isPublic()) {
                    parsed.add(obs);
                }
            }
            if (!parsed.isEmpty()) {
                SessionContext scopeSession = new SessionContext("saveddata-load", saveId, playerUuid);
                data.store.restoreScopeObservations(scopeSession, parsed);
                loadedScopes++;
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        List<SaveScopedExplorationService.ScopedObservationBatch> batches = store.exportAllScopes();
        ListTag scopeList = new ListTag();
        int writtenScopes = 0;
        for (SaveScopedExplorationService.ScopedObservationBatch batch : batches) {
            if (writtenScopes >= MAX_PERSISTED_SCOPES) {
                break;
            }
            if (batch.saveId().isBlank() || batch.playerUuid().isBlank() || batch.observations().isEmpty()) {
                continue;
            }
            CompoundTag scopeTag = new CompoundTag();
            scopeTag.putString(TAG_SAVE_ID, batch.saveId());
            scopeTag.putString(TAG_PLAYER_UUID, batch.playerUuid());

            ListTag obsListTag = new ListTag();
            for (ExplorationObservation obs : batch.observations()) {
                if (obs != null && obs.isPublic()) {
                    obsListTag.add(serializeObservation(obs));
                }
            }
            if (!obsListTag.isEmpty()) {
                scopeTag.put(TAG_OBSERVATIONS, obsListTag);
                scopeList.add(scopeTag);
                writtenScopes++;
            }
        }
        tag.put(TAG_SCOPES, scopeList);
        return tag;
    }

    public boolean recordObservation(
            String saveId, UUID playerUuid, ExplorationObservation observation) {
        if (saveId == null || saveId.isBlank() || playerUuid == null || observation == null) {
            return false;
        }
        return recordObservation(
                new SessionContext("saveddata", saveId.trim(), playerUuid.toString()), observation);
    }

    public boolean recordObservation(SessionContext session, ExplorationObservation observation) {
        if (session == null || observation == null) {
            return false;
        }
        boolean changed = store.recordObservationAndReportChange(session, observation);
        if (changed) {
            setDirty();
        }
        return changed;
    }

    public List<ExplorationObservation> getVisibleObservations(
            SessionContext session, ObservationKind filterKindOrNull, int maxResults) {
        return store.getVisibleObservations(session, filterKindOrNull, maxResults);
    }

    public List<ExplorationObservation> getObservationsForScope(String saveId, UUID playerUuid) {
        if (saveId == null || saveId.isBlank() || playerUuid == null) {
            return List.of();
        }
        return store.exportScopeObservations(
                new SessionContext("saveddata-query", saveId.trim(), playerUuid.toString()));
    }

    public int sizeForScope(String saveId, UUID playerUuid) {
        if (saveId == null || saveId.isBlank() || playerUuid == null) {
            return 0;
        }
        return store.sizeForPlayer(
                new SessionContext("saveddata-size", saveId.trim(), playerUuid.toString()));
    }

    public void clearScope(String saveId, UUID playerUuid) {
        if (saveId == null || saveId.isBlank() || playerUuid == null) {
            return;
        }
        SessionContext session = new SessionContext("saveddata-clear", saveId.trim(), playerUuid.toString());
        if (store.sizeForPlayer(session) > 0) {
            store.clearSessionObservations(session);
            setDirty();
        }
    }

    public List<SaveScopedExplorationService.ScopedObservationBatch> exportAllScopes() {
        return store.exportAllScopes();
    }

    public void importAllScopes(List<SaveScopedExplorationService.ScopedObservationBatch> batches) {
        if (batches == null || batches.isEmpty()) {
            return;
        }
        boolean imported = false;
        for (SaveScopedExplorationService.ScopedObservationBatch batch : batches) {
            if (batch == null
                    || batch.saveId().isBlank()
                    || batch.playerUuid().isBlank()
                    || batch.observations().isEmpty()) {
                continue;
            }
            SessionContext scopeSession = new SessionContext("saveddata-import", batch.saveId(), batch.playerUuid());
            store.restoreScopeObservations(scopeSession, batch.observations());
            imported = true;
        }
        if (imported) {
            setDirty();
        }
    }

    public void hydratePort(ExplorationObservationPort targetPort, SessionContext session) {
        if (targetPort == null || session == null) {
            return;
        }
        List<ExplorationObservation> saved = store.exportScopeObservations(session);
        if (saved.isEmpty()) {
            return;
        }
        if (targetPort instanceof SaveScopedExplorationService service) {
            service.restoreScopeObservations(session, saved);
            return;
        }
        if (targetPort.sizeForPlayer(session) == 0) {
            for (ExplorationObservation obs : saved) {
                targetPort.recordObservation(session, obs);
            }
        }
    }

    private static CompoundTag serializeObservation(ExplorationObservation obs) {
        CompoundTag row = new CompoundTag();
        row.putString(TAG_KIND, obs.kind().name());
        row.putString(TAG_REGISTRY_ID, obs.registryId());
        row.putString(TAG_DISPLAY_NAME, obs.displayName());
        row.putString(TAG_MOD_ID, obs.modId());
        row.putString(TAG_DIMENSION, obs.dimension());
        row.putString(TAG_BIOME_ID, obs.biomeId());
        row.putString(TAG_ENCOUNTER_STATE, obs.encounterState().name());
        row.putString(TAG_VISIBILITY, obs.visibility().name());
        row.putLong(TAG_FIRST_OBSERVED_AT_MS, obs.firstObservedAtMs());
        row.putLong(TAG_LAST_OBSERVED_AT_MS, obs.lastObservedAtMs());
        row.putInt(TAG_OBSERVATION_COUNT, obs.observationCount());
        row.putString(TAG_NOTE, obs.note());
        if (obs.attribution() != MemoryAttribution.NONE) {
            row.putString(TAG_ATTRIBUTION, obs.attribution().name());
        }
        if (!obs.witnessedCompanionId().isEmpty()) {
            row.putString(TAG_WITNESSED_COMPANION_ID, obs.witnessedCompanionId());
        }
        return row;
    }

    private static ExplorationObservation deserializeObservation(CompoundTag row) {
        if (row == null) {
            return null;
        }
        ObservationKind kind = parseObservationKind(row.getString(TAG_KIND));
        String registryId = row.getString(TAG_REGISTRY_ID);
        VisibilityLevel visibility = parseVisibility(row.getString(TAG_VISIBILITY));
        if (kind == null || registryId.isBlank() || visibility != VisibilityLevel.PUBLIC) {
            return null;
        }
        EncounterState encounterState = parseEncounterState(row.getString(TAG_ENCOUNTER_STATE));
        if (encounterState == null) {
            encounterState = (kind == ObservationKind.STRUCTURE_OBSERVED
                            || kind == ObservationKind.LANDMARK_OBSERVED)
                    ? EncounterState.COMPLETED_UNKNOWN
                    : EncounterState.OBSERVED;
        }
        return new ExplorationObservation(
                kind,
                registryId,
                row.getString(TAG_DISPLAY_NAME),
                row.getString(TAG_MOD_ID),
                row.getString(TAG_DIMENSION),
                row.getString(TAG_BIOME_ID),
                encounterState,
                visibility,
                row.getLong(TAG_FIRST_OBSERVED_AT_MS),
                row.getLong(TAG_LAST_OBSERVED_AT_MS),
                row.getInt(TAG_OBSERVATION_COUNT),
                row.getString(TAG_NOTE),
                MemoryAttribution.fromWireSafe(row.getString(TAG_ATTRIBUTION)),
                row.getString(TAG_WITNESSED_COMPANION_ID));
    }

    private static ObservationKind parseObservationKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ObservationKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static EncounterState parseEncounterState(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return EncounterState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static VisibilityLevel parseVisibility(String raw) {
        if (raw == null || raw.isBlank()) {
            return VisibilityLevel.UNKNOWN;
        }
        try {
            return VisibilityLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return VisibilityLevel.UNKNOWN;
        }
    }
}
