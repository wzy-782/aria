package com.aria.companion.inventory;

import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, strictly isolated {@code (saveId, playerUuid)} container observation store.
 * Guarantees zero cross-save or cross-player leakage, bounded memory per scope, canonical key
 * deduplication, double-chest coordinate overlap superseding, invalidation tombstones, and
 * session-end downgrade of live-verified open claims.
 */
final class InventoryScopeStore {
    static final int MAX_CONTAINERS_PER_SCOPE = 512;

    private final ConcurrentHashMap<ScopeKey, ScopeState> scopes = new ConcurrentHashMap<>();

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
            state.containersByCanonicalKey.put(
                    sanitizedRecord.identity().canonicalKey(),
                    sanitizedRecord);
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

        synchronized (state) {
            List<Map.Entry<String, ObservedContainerRecord>> updates = new ArrayList<>();
            for (Map.Entry<String, ObservedContainerRecord> entry : state.containersByCanonicalKey.entrySet()) {
                ObservedContainerRecord rec = entry.getValue();
                if (rec.identity().occupiesBlock(normDim, x, y, z)) {
                    ObservedContainerRecord tombstone = ObservedContainerRecord.unknown(
                            rec.identity(),
                            rec.observedAtMs(),
                            safeReason,
                            rec.unsupportedReasons());
                    updates.add(Map.entry(entry.getKey(), tombstone));
                }
            }
            for (Map.Entry<String, ObservedContainerRecord> update : updates) {
                state.containersByCanonicalKey.put(update.getKey(), update.getValue());
            }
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
            state.containersByCanonicalKey.put(
                    bound.canonicalKey(),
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
                    state.containersByCanonicalKey.put(
                            bound.canonicalKey(),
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

    private static Optional<ObservedContainerRecord> findOverlappingOrExactLocked(
            ScopeState state, ContainerIdentity target) {
        ObservedContainerRecord exact = state.containersByCanonicalKey.get(target.canonicalKey());
        if (exact != null) {
            return Optional.of(exact);
        }
        for (ObservedContainerRecord candidate : state.containersByCanonicalKey.values()) {
            if (InventoryContainerSanitizer.identitiesOverlap(candidate.identity(), target)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static void removeOverlappingEntriesLocked(ScopeState state, ContainerIdentity incoming) {
        state.containersByCanonicalKey.remove(incoming.canonicalKey());
        Iterator<Map.Entry<String, ObservedContainerRecord>> it =
                state.containersByCanonicalKey.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, ObservedContainerRecord> entry = it.next();
            if (InventoryContainerSanitizer.identitiesOverlap(entry.getValue().identity(), incoming)) {
                it.remove();
            }
        }
    }

    private static void enforceCapacityLocked(ScopeState state) {
        if (state.containersByCanonicalKey.size() < MAX_CONTAINERS_PER_SCOPE) {
            return;
        }
        // Evict oldest UNKNOWN tombstone first; fall back to oldest entry overall.
        String evictKey = null;
        for (Map.Entry<String, ObservedContainerRecord> entry : state.containersByCanonicalKey.entrySet()) {
            if (entry.getValue().status() == EvidenceStatus.UNKNOWN) {
                evictKey = entry.getKey();
                break;
            }
        }
        if (evictKey == null && !state.containersByCanonicalKey.isEmpty()) {
            evictKey = state.containersByCanonicalKey.keySet().iterator().next();
        }
        if (evictKey != null) {
            state.containersByCanonicalKey.remove(evictKey);
        }
    }

    record ScopeSnapshot(List<ObservedContainerRecord> containers, List<String> unsupportedSystems) {}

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
        final Set<String> unsupportedSystems = new LinkedHashSet<>();
    }
}
