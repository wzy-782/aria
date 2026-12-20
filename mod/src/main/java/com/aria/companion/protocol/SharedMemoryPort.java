package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java port for durable, {@code (saveId, playerUuid, companionId)}-scoped conversational
 * shared memory, departure/reunion item snapshots, and witnessed player respawn counts.
 */
public interface SharedMemoryPort {

    int MAX_ENTRIES_PER_SCOPE = 128;
    int MAX_KNOWN_ITEM_IDS = 128;
    int MAX_DEPARTURE_NOTE_CHARS = 160;
    int MAX_RECALLED_ENTRIES = 6;
    int MAX_RECALLED_UTF8_BYTES = 2_048;

    record DepartureState(
            List<String> knownItemIds,
            String departureNote,
            long departedWorldDay,
            long departedAtMs) {

        public DepartureState {
            knownItemIds = normalizeItemIds(knownItemIds);
            departureNote = InstalledModMetadata.sanitizeInline(departureNote, MAX_DEPARTURE_NOTE_CHARS);
            departedWorldDay = departedWorldDay < 0L ? -1L : departedWorldDay;
            departedAtMs = Math.max(0L, departedAtMs);
        }

        public static List<String> normalizeItemIds(List<String> raw) {
            if (raw == null || raw.isEmpty()) {
                return List.of();
            }
            Set<String> deduped = new LinkedHashSet<>();
            for (String entry : raw) {
                String clean = InstalledModMetadata.sanitizeToken(entry, SharedMemoryEntry.MAX_ITEM_ID_CHARS)
                        .toLowerCase(Locale.ROOT);
                if (clean.isEmpty() || "minecraft:air".equals(clean)) {
                    continue;
                }
                deduped.add(clean);
                if (deduped.size() >= MAX_KNOWN_ITEM_IDS) {
                    break;
                }
            }
            return deduped.isEmpty() ? List.of() : List.copyOf(deduped);
        }
    }

    record ScopeSnapshot(
            String saveId,
            String playerUuid,
            String companionId,
            int witnessedRespawnCount,
            DepartureState activeDeparture,
            List<SharedMemoryEntry> entries,
            long updatedAtMs,
            boolean recoveredFromCorruption,
            String loadWarning) {

        public ScopeSnapshot {
            saveId = saveId == null ? "" : saveId.trim();
            playerUuid = playerUuid == null ? "" : playerUuid.trim();
            companionId = companionId == null ? "" : companionId.trim().toLowerCase(Locale.ROOT);
            witnessedRespawnCount = Math.max(0, witnessedRespawnCount);
            if (entries == null || entries.isEmpty()) {
                entries = List.of();
            } else {
                List<SharedMemoryEntry> filtered = new ArrayList<>(Math.min(entries.size(), MAX_ENTRIES_PER_SCOPE));
                for (SharedMemoryEntry entry : entries) {
                    if (entry != null && !entry.summary().isEmpty()) {
                        filtered.add(entry);
                        if (filtered.size() >= MAX_ENTRIES_PER_SCOPE) {
                            break;
                        }
                    }
                }
                entries = List.copyOf(filtered);
            }
            updatedAtMs = Math.max(0L, updatedAtMs);
            loadWarning = loadWarning == null ? "" : loadWarning.trim();
        }

        public boolean isEmpty() {
            return witnessedRespawnCount <= 0 && activeDeparture == null && entries.isEmpty();
        }

        public static ScopeSnapshot empty(String saveId, String playerUuid, String companionId) {
            return new ScopeSnapshot(saveId, playerUuid, companionId, 0, null, List.of(), 0L, false, "");
        }
    }

    record TurnMemoryContext(
            List<SharedMemoryEntry> recalledMemories,
            int witnessedRespawnCount,
            String pendingPlayerReportSummary) {

        public static final TurnMemoryContext EMPTY = new TurnMemoryContext(List.of(), 0, "");

        public TurnMemoryContext {
            recalledMemories = recalledMemories == null ? List.of() : List.copyOf(recalledMemories);
            witnessedRespawnCount = Math.max(0, witnessedRespawnCount);
            pendingPlayerReportSummary = pendingPlayerReportSummary == null ? "" : pendingPlayerReportSummary.trim();
        }
    }

    record TurnCommitInput(
            SessionContext session,
            String companionId,
            String requestId,
            String playerMessage,
            TurnGameContextCapture gameContext,
            List<ExplorationObservation> witnessedObservations,
            List<MemoryUpdateProposal> modelUpdates,
            boolean allowModelUpdates,
            long capturedAtMs) {

        public TurnCommitInput {
            companionId = companionId == null ? "" : companionId.trim();
            requestId = requestId == null ? "" : requestId.trim();
            playerMessage = playerMessage == null ? "" : playerMessage;
            witnessedObservations = witnessedObservations == null ? List.of() : List.copyOf(witnessedObservations);
            modelUpdates = modelUpdates == null ? List.of() : List.copyOf(modelUpdates);
            capturedAtMs = Math.max(0L, capturedAtMs);
        }
    }

    record TurnUndoToken(
            String saveId,
            String playerUuid,
            String sessionId,
            String companionId,
            String requestId,
            long revision,
            boolean durableChanged,
            ScopeSnapshot previousSnapshot,
            List<String> addedEntryIds,
            boolean pendingProposalChanged,
            String previousPendingProposal,
            int previousPendingTurnsLeft,
            String nextPendingProposal,
            int nextPendingTurnsLeft,
            List<SharedMemoryEntry> removedEntries,
            DepartureState nextDeparture) {

        public static final TurnUndoToken NONE = new TurnUndoToken(
                "", "", "", "", "", 0L, false, null, List.of(), false, null, 0, null, 0, List.of(), null);

        public TurnUndoToken {
            saveId = saveId == null ? "" : saveId;
            playerUuid = playerUuid == null ? "" : playerUuid;
            sessionId = sessionId == null ? "" : sessionId;
            companionId = companionId == null ? "" : companionId;
            requestId = requestId == null ? "" : requestId;
            addedEntryIds = addedEntryIds == null ? List.of() : List.copyOf(addedEntryIds);
            removedEntries = removedEntries == null ? List.of() : List.copyOf(removedEntries);
        }

        public boolean hasEffect() {
            return durableChanged || pendingProposalChanged;
        }
    }

    ScopeSnapshot loadSnapshot(SessionContext session, String companionId);

    TurnMemoryContext prepareTurn(
            SessionContext session,
            String companionId,
            String playerMessage,
            TurnGameContextCapture gameContext,
            List<ExplorationObservation> witnessedObservations,
            long capturedAtMs);

    TurnUndoToken commitTurn(TurnCommitInput input);

    void rollbackTurn(TurnUndoToken token);

    boolean recordDepartureIfAbsent(
            SessionContext session,
            String companionId,
            List<String> knownItemIds,
            String departureNote,
            long gameTimeTicks,
            long nowMs);

    int recordWitnessedRespawn(
            SessionContext session,
            String companionId,
            long gameTimeTicks,
            long nowMs);

    void onSessionEnded(SessionContext session);

    default boolean clearScope(SessionContext session, String companionId) {
        return false;
    }

    SharedMemoryPort NONE = new SharedMemoryPort() {
        @Override
        public ScopeSnapshot loadSnapshot(SessionContext session, String companionId) {
            return ScopeSnapshot.empty(
                    session == null ? "" : session.saveId(),
                    session == null ? "" : session.playerUuid(),
                    companionId);
        }

        @Override
        public TurnMemoryContext prepareTurn(
                SessionContext session,
                String companionId,
                String playerMessage,
                TurnGameContextCapture gameContext,
                List<ExplorationObservation> witnessedObservations,
                long capturedAtMs) {
            return TurnMemoryContext.EMPTY;
        }

        @Override
        public TurnUndoToken commitTurn(TurnCommitInput input) {
            return TurnUndoToken.NONE;
        }

        @Override
        public void rollbackTurn(TurnUndoToken token) {}

        @Override
        public boolean recordDepartureIfAbsent(
                SessionContext session,
                String companionId,
                List<String> knownItemIds,
                String departureNote,
                long gameTimeTicks,
                long nowMs) {
            return false;
        }

        @Override
        public int recordWitnessedRespawn(
                SessionContext session,
                String companionId,
                long gameTimeTicks,
                long nowMs) {
            return 0;
        }

        @Override
        public void onSessionEnded(SessionContext session) {}
    };
}
