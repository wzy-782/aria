package com.aria.companion.inventory;

import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe, strictly isolated {@code (saveId, playerUuid)} container observation store.
 * Guarantees zero cross-save or cross-player leakage, bounded memory per scope, canonical key
 * deduplication, O(1) double-chest coordinate overlap superseding, invalidation tombstones, and
 * session-end downgrade of live-verified open claims.
 */
final class InventoryScopeStore {
    static final int MAX_CONTAINERS_PER_SCOPE = 512;

    private final ConcurrentHashMap<ScopeKey, ScopeState> scopes = new ConcurrentHashMap<>();
    private final AtomicLong totalOverlapCoordLookups = new AtomicLong(0L);
    private final AtomicLong totalOverlapEntryChecks = new AtomicLong(0L);

    /** Package-private deterministic work counter for Step 3 O(1) overlap regression tests. */
    long totalOverlapCoordLookups() {
        return totalOverlapCoordLookups.get();
    }

    /** Package-private deterministic work counter for Step 3 O(1) overlap regression tests. */
    long totalOverlapEntryChecks() {
        return totalOverlapEntryChecks.get();
    }

    /** Package-private helper to reset deterministic work counters in unit tests. */
    void resetWorkCountersForTest() {
        totalOverlapCoordLookups.set(0L);
        totalOverlapEntryChecks.set(0L);
    }

    void recordObservation(
            SessionContext session,
            ObservedContainerRecord sanitizedRecord,
            String detectedUnsupportedSystem) {
        if (!InventoryContainerSanitizer.isValidScope(session) || sanitizedRecord == null) {
            return;
        }
        ScopeState state = scopes.computeIfAbsent(ScopeKey.from(session), ignored -> new ScopeState());
        synchronized (state) {
            removeOverlappingEntriesLocked(state, sanitizedRecord.identity());
            enforceCapacityLocked(state);
            putEntryLocked(state, sanitizedRecord);
            if (detectedUnsupportedSystem != null && !detectedUnsupportedSystem.isBlank()) {
                state.unsupportedSystems.add(detectedUnsupportedSystem.trim());
            }
        }
    }

    void invalidateAt(
            String saveId,
            String playerUuid,
            String dimension,
            int x,
            int y,
            int z,
            String reason) {
        if (!InventoryContainerSanitizer.isValidScope(saveId, playerUuid)) {
            return;
        }
        ScopeState state = scopes.get(ScopeKey.of(saveId, playerUuid));
        if (state == null) {
            return;
        }
        String normDim = (dimension == null || dimension.isBlank())
                ? "minecraft:overworld"
                : dimension.trim().toLowerCase(Locale.ROOT);
        String safeReason = (reason == null || reason.isBlank())
                ? InventoryContainerSanitizer.REASON_CONTAINER_DESTROYED
                : reason.trim();

        BlockCoordKey coord = new BlockCoordKey(normDim, x, y, z);
        synchronized (state) {
            Object indexed = state.keysByBlockCoord.get(coord);
            if (indexed == null) {
                return;
            }
            if (indexed instanceof String key) {
                invalidateKeyAtLocked(state, key, normDim, x, y, z, safeReason);
            } else {
                @SuppressWarnings("unchecked")
                Set<String> keys = (Set<String>) indexed;
                List<String> snapshotKeys = new ArrayList<>(keys);
                for (int i = 0; i < snapshotKeys.size(); i++) {
                    invalidateKeyAtLocked(state, snapshotKeys.get(i), normDim, x, y, z, safeReason);
                }
            }
        }
    }

    private static void invalidateKeyAtLocked(
            ScopeState state,
            String key,
            String normDim,
            int x,
            int y,
            int z,
            String safeReason) {
        ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
        if (rec != null && rec.identity().occupiesBlock(normDim, x, y, z)) {
            ObservedContainerRecord tombstone = ObservedContainerRecord.unknown(
                    rec.identity(),
                    rec.observedAtMs(),
                    safeReason,
                    rec.unsupportedReasons());
            replaceEntryInPlaceLocked(state, key, rec, tombstone);
        }
    }

    void markUnloaded(String saveId, String playerUuid, ContainerIdentity rawIdentity) {
        if (!InventoryContainerSanitizer.isValidScope(saveId, playerUuid) || rawIdentity == null) {
            return;
        }
        ContainerIdentity bound = InventoryContainerSanitizer.bindToScopeIfCompatible(
                rawIdentity, saveId, playerUuid);
        if (bound == null) {
            return;
        }
        ScopeState state = scopes.computeIfAbsent(ScopeKey.of(saveId, playerUuid), ignored -> new ScopeState());
        synchronized (state) {
            Long lastObservedAtMs = null;
            List<String> existingUnsupported = List.of();
            ObservedContainerRecord existing = findOverlappingOrExactLocked(state, bound).orElse(null);
            if (existing != null) {
                lastObservedAtMs = existing.observedAtMs();
                existingUnsupported = existing.unsupportedReasons();
            }
            removeOverlappingEntriesLocked(state, bound);
            enforceCapacityLocked(state);
            putEntryLocked(
                    state,
                    ObservedContainerRecord.unknown(
                            bound,
                            lastObservedAtMs,
                            InventoryContainerSanitizer.REASON_CHUNK_UNLOADED,
                            existingUnsupported));
        }
    }

    void recordUnsupportedStorage(
            String saveId,
            String playerUuid,
            ContainerIdentity rawIdentity,
            String systemName,
            String reason) {
        if (!InventoryContainerSanitizer.isValidScope(saveId, playerUuid)) {
            return;
        }
        String cleanSystem = (systemName == null || systemName.isBlank())
                ? "unsupported_storage_system"
                : systemName.trim();
        String cleanReason = (reason == null || reason.isBlank())
                ? "unsupported_storage_system:" + cleanSystem
                : reason.trim();

        ScopeState state = scopes.computeIfAbsent(ScopeKey.of(saveId, playerUuid), ignored -> new ScopeState());
        synchronized (state) {
            state.unsupportedSystems.add(cleanSystem);
            if (rawIdentity != null) {
                ContainerIdentity bound = InventoryContainerSanitizer.bindToScopeIfCompatible(
                        rawIdentity, saveId, playerUuid);
                if (bound != null) {
                    removeOverlappingEntriesLocked(state, bound);
                    enforceCapacityLocked(state);
                    putEntryLocked(
                            state,
                            ObservedContainerRecord.unknown(
                                    bound, null, cleanReason, List.of(cleanSystem)));
                }
            }
        }
    }

    void onSessionEnded(SessionContext session, long endedAtMs) {
        if (!InventoryContainerSanitizer.isValidScope(session)) {
            return;
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return;
        }
        synchronized (state) {
            for (Map.Entry<String, ObservedContainerRecord> entry : state.containersByCanonicalKey.entrySet()) {
                ObservedContainerRecord rec = entry.getValue();
                if (rec.status() == EvidenceStatus.VERIFIED_CURRENT) {
                    long ts = rec.observedAtMs() != null && rec.observedAtMs() > 0L
                            ? rec.observedAtMs()
                            : Math.max(1L, endedAtMs);
                    entry.setValue(ObservedContainerRecord.historical(rec.identity(), ts, rec.stacks()));
                }
            }
        }
    }

    Optional<ObservedContainerRecord> findContainer(SessionContext session, ContainerIdentity boundIdentity) {
        if (!InventoryContainerSanitizer.isValidScope(session) || boundIdentity == null) {
            return Optional.empty();
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return Optional.empty();
        }
        synchronized (state) {
            return findOverlappingOrExactLocked(state, boundIdentity);
        }
    }

    ScopeSnapshot snapshotScope(SessionContext session) {
        if (!InventoryContainerSanitizer.isValidScope(session)) {
            return new ScopeSnapshot(List.of(), List.of());
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return new ScopeSnapshot(List.of(), List.of());
        }
        synchronized (state) {
            return new ScopeSnapshot(
                    List.copyOf(state.containersByCanonicalKey.values()),
                    List.copyOf(state.unsupportedSystems));
        }
    }

    private Optional<ObservedContainerRecord> findOverlappingOrExactLocked(
            ScopeState state, ContainerIdentity target) {
        ObservedContainerRecord exact = state.containersByCanonicalKey.get(target.canonicalKey());
        if (exact != null) {
            return Optional.of(exact);
        }
        if (!InventoryContainerSanitizer.isBlockCoordinateKey(target)) {
            return Optional.empty();
        }
        BlockCoordKey primary = new BlockCoordKey(target.dimension(), target.x(), target.y(), target.z());
        ObservedContainerRecord best = null;
        long bestSeq = Long.MAX_VALUE;
        CandidateHit hit1 = findEarliestOverlappingAtCoordLocked(state, primary, target, bestSeq);
        if (hit1 != null) {
            best = hit1.record;
            bestSeq = hit1.insertSeq;
        }
        if (target.doubleContainer()
                && target.secondaryX() != null
                && target.secondaryY() != null
                && target.secondaryZ() != null) {
            BlockCoordKey secondary = new BlockCoordKey(
                    target.secondaryDimension(),
                    target.secondaryX(),
                    target.secondaryY(),
                    target.secondaryZ());
            if (!secondary.equals(primary)) {
                CandidateHit hit2 = findEarliestOverlappingAtCoordLocked(state, secondary, target, bestSeq);
                if (hit2 != null && hit2.insertSeq < bestSeq) {
                    best = hit2.record;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private CandidateHit findEarliestOverlappingAtCoordLocked(
            ScopeState state, BlockCoordKey coord, ContainerIdentity target, long bestSeqSoFar) {
        totalOverlapCoordLookups.incrementAndGet();
        Object indexed = state.keysByBlockCoord.get(coord);
        if (indexed == null) {
            return null;
        }
        if (indexed instanceof String key) {
            totalOverlapEntryChecks.incrementAndGet();
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null && InventoryContainerSanitizer.identitiesOverlap(rec.identity(), target)) {
                long seq = state.insertSeqByKey.getOrDefault(key, Long.MAX_VALUE);
                if (seq < bestSeqSoFar) {
                    return new CandidateHit(rec, seq);
                }
            }
            return null;
        }
        @SuppressWarnings("unchecked")
        Set<String> keys = (Set<String>) indexed;
        ObservedContainerRecord best = null;
        long bestSeq = bestSeqSoFar;
        for (String key : keys) {
            totalOverlapEntryChecks.incrementAndGet();
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null && InventoryContainerSanitizer.identitiesOverlap(rec.identity(), target)) {
                long seq = state.insertSeqByKey.getOrDefault(key, Long.MAX_VALUE);
                if (seq < bestSeq) {
                    best = rec;
                    bestSeq = seq;
                }
            }
        }
        return best != null ? new CandidateHit(best, bestSeq) : null;
    }

    private void removeOverlappingEntriesLocked(ScopeState state, ContainerIdentity incoming) {
        removeEntryLocked(state, incoming.canonicalKey());
        if (!InventoryContainerSanitizer.isBlockCoordinateKey(incoming)) {
            return;
        }
        BlockCoordKey primary = new BlockCoordKey(incoming.dimension(), incoming.x(), incoming.y(), incoming.z());
        removeOverlappingAtCoordLocked(state, primary, incoming);
        if (incoming.doubleContainer()
                && incoming.secondaryX() != null
                && incoming.secondaryY() != null
                && incoming.secondaryZ() != null) {
            BlockCoordKey secondary = new BlockCoordKey(
                    incoming.secondaryDimension(),
                    incoming.secondaryX(),
                    incoming.secondaryY(),
                    incoming.secondaryZ());
            if (!secondary.equals(primary)) {
                removeOverlappingAtCoordLocked(state, secondary, incoming);
            }
        }
    }

    private void removeOverlappingAtCoordLocked(
            ScopeState state, BlockCoordKey coord, ContainerIdentity incoming) {
        totalOverlapCoordLookups.incrementAndGet();
        Object indexed = state.keysByBlockCoord.get(coord);
        if (indexed == null) {
            return;
        }
        if (indexed instanceof String key) {
            totalOverlapEntryChecks.incrementAndGet();
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null && InventoryContainerSanitizer.identitiesOverlap(rec.identity(), incoming)) {
                removeEntryLocked(state, key);
            }
            return;
        }
        @SuppressWarnings("unchecked")
        Set<String> keys = (Set<String>) indexed;
        List<String> toRemove = null;
        for (String key : keys) {
            totalOverlapEntryChecks.incrementAndGet();
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null && InventoryContainerSanitizer.identitiesOverlap(rec.identity(), incoming)) {
                if (toRemove == null) {
                    toRemove = new ArrayList<>(2);
                }
                toRemove.add(key);
            }
        }
        if (toRemove != null) {
            for (int i = 0; i < toRemove.size(); i++) {
                removeEntryLocked(state, toRemove.get(i));
            }
        }
    }

    private static void enforceCapacityLocked(ScopeState state) {
        if (state.containersByCanonicalKey.size() < MAX_CONTAINERS_PER_SCOPE) {
            return;
        }
        // Evict oldest UNKNOWN tombstone first; O(1) fallback to oldest entry when unknownEntryCount == 0.
        String evictKey = null;
        if (state.unknownEntryCount > 0) {
            for (Map.Entry<String, ObservedContainerRecord> entry : state.containersByCanonicalKey.entrySet()) {
                if (entry.getValue().status() == EvidenceStatus.UNKNOWN) {
                    evictKey = entry.getKey();
                    break;
                }
            }
        }
        if (evictKey == null && !state.containersByCanonicalKey.isEmpty()) {
            evictKey = state.containersByCanonicalKey.keySet().iterator().next();
        }
        if (evictKey != null) {
            removeEntryLocked(state, evictKey);
        }
    }

    private static void putEntryLocked(ScopeState state, ObservedContainerRecord record) {
        String key = record.identity().canonicalKey();
        ObservedContainerRecord prev = state.containersByCanonicalKey.put(key, record);
        if (prev != null) {
            if (prev.status() == EvidenceStatus.UNKNOWN) {
                state.unknownEntryCount--;
            }
            unindexCoordsLocked(state, key, prev.identity());
        }
        if (record.status() == EvidenceStatus.UNKNOWN) {
            state.unknownEntryCount++;
        }
        indexCoordsLocked(state, key, record.identity());
        state.insertSeqByKey.put(key, ++state.nextInsertSeq);
    }

    private static void replaceEntryInPlaceLocked(
            ScopeState state,
            String key,
            ObservedContainerRecord prev,
            ObservedContainerRecord replacement) {
        state.containersByCanonicalKey.put(key, replacement);
        boolean wasUnknown = prev.status() == EvidenceStatus.UNKNOWN;
        boolean nowUnknown = replacement.status() == EvidenceStatus.UNKNOWN;
        if (wasUnknown && !nowUnknown) {
            state.unknownEntryCount--;
        } else if (!wasUnknown && nowUnknown) {
            state.unknownEntryCount++;
        }
    }

    private static void removeEntryLocked(ScopeState state, String key) {
        ObservedContainerRecord removed = state.containersByCanonicalKey.remove(key);
        if (removed != null) {
            if (removed.status() == EvidenceStatus.UNKNOWN) {
                state.unknownEntryCount--;
            }
            unindexCoordsLocked(state, key, removed.identity());
            state.insertSeqByKey.remove(key);
        }
    }

    private static void indexCoordsLocked(ScopeState state, String key, ContainerIdentity id) {
        BlockCoordKey primary = new BlockCoordKey(id.dimension(), id.x(), id.y(), id.z());
        addCoordIndexLocked(state.keysByBlockCoord, primary, key);
        if (id.doubleContainer()
                && id.secondaryX() != null
                && id.secondaryY() != null
                && id.secondaryZ() != null) {
            BlockCoordKey secondary = new BlockCoordKey(
                    id.secondaryDimension(), id.secondaryX(), id.secondaryY(), id.secondaryZ());
            if (!secondary.equals(primary)) {
                addCoordIndexLocked(state.keysByBlockCoord, secondary, key);
            }
        }
    }

    private static void unindexCoordsLocked(ScopeState state, String key, ContainerIdentity id) {
        BlockCoordKey primary = new BlockCoordKey(id.dimension(), id.x(), id.y(), id.z());
        removeCoordIndexLocked(state.keysByBlockCoord, primary, key);
        if (id.doubleContainer()
                && id.secondaryX() != null
                && id.secondaryY() != null
                && id.secondaryZ() != null) {
            BlockCoordKey secondary = new BlockCoordKey(
                    id.secondaryDimension(), id.secondaryX(), id.secondaryY(), id.secondaryZ());
            if (!secondary.equals(primary)) {
                removeCoordIndexLocked(state.keysByBlockCoord, secondary, key);
            }
        }
    }

    private static void addCoordIndexLocked(
            Map<BlockCoordKey, Object> map, BlockCoordKey coord, String key) {
        Object existing = map.get(coord);
        if (existing == null) {
            map.put(coord, key);
        } else if (existing instanceof String prev) {
            if (!prev.equals(key)) {
                LinkedHashSet<String> set = new LinkedHashSet<>(4);
                set.add(prev);
                set.add(key);
                map.put(coord, set);
            }
        } else {
            @SuppressWarnings("unchecked")
            Set<String> set = (Set<String>) existing;
            set.add(key);
        }
    }

    private static void removeCoordIndexLocked(
            Map<BlockCoordKey, Object> map, BlockCoordKey coord, String key) {
        Object existing = map.get(coord);
        if (existing == null) {
            return;
        }
        if (existing instanceof String prev) {
            if (prev.equals(key)) {
                map.remove(coord);
            }
        } else {
            @SuppressWarnings("unchecked")
            Set<String> set = (Set<String>) existing;
            set.remove(key);
            if (set.isEmpty()) {
                map.remove(coord);
            } else if (set.size() == 1) {
                map.put(coord, set.iterator().next());
            }
        }
    }

    record ScopeSnapshot(List<ObservedContainerRecord> containers, List<String> unsupportedSystems) {}

    private record CandidateHit(ObservedContainerRecord record, long insertSeq) {}

    private record BlockCoordKey(String normDimension, int x, int y, int z) {}

    private record ScopeKey(String saveId, String playerUuid) {
        static ScopeKey from(SessionContext session) {
            return of(session.saveId(), session.playerUuid());
        }

        static ScopeKey of(String saveId, String playerUuid) {
            return new ScopeKey(
                    Objects.requireNonNull(saveId).trim(),
                    Objects.requireNonNull(playerUuid).trim());
        }
    }

    private static final class ScopeState {
        final Map<String, ObservedContainerRecord> containersByCanonicalKey = new LinkedHashMap<>();
        final Map<BlockCoordKey, Object> keysByBlockCoord = new HashMap<>();
        final Map<String, Long> insertSeqByKey = new HashMap<>();
        final Set<String> unsupportedSystems = new LinkedHashSet<>();
        int unknownEntryCount;
        long nextInsertSeq;
    }
}
