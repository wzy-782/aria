package com.aria.companion.inventory;

import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayList;
import java.util.Comparator;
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
    private static final String[] EMPTY_STRINGS = new String[0];

    private static final Comparator<ObservedContainerRecord> STORED_CONTAINER_ORDER = (a, b) -> {
        int rankCmp = Integer.compare(statusRank(a.status()), statusRank(b.status()));
        if (rankCmp != 0) {
            return rankCmp;
        }
        long tsA = a.observedAtMs() == null ? 0L : a.observedAtMs();
        long tsB = b.observedAtMs() == null ? 0L : b.observedAtMs();
        int tsCmp = Long.compare(tsB, tsA);
        if (tsCmp != 0) {
            return tsCmp;
        }
        return a.identity().canonicalKey().compareTo(b.identity().canonicalKey());
    };

    private static final Comparator<StorageVariantSummary> STORAGE_VARIANT_ORDER = (a, b) -> {
        int vCmp = Integer.compare(b.verifiedStorageSum, a.verifiedStorageSum);
        if (vCmp != 0) {
            return vCmp;
        }
        int hCmp = Integer.compare(b.historicalStorageSum, a.historicalStorageSum);
        if (hCmp != 0) {
            return hCmp;
        }
        int idCmp = a.itemId.compareTo(b.itemId);
        if (idCmp != 0) {
            return idCmp;
        }
        int plainCmp = Boolean.compare(a.componentSensitive, b.componentSensitive);
        if (plainCmp != 0) {
            return plainCmp;
        }
        return a.componentSignature.compareTo(b.componentSignature);
    };

    private static int statusRank(EvidenceStatus status) {
        if (status == null) {
            return 3;
        }
        return switch (status) {
            case VERIFIED_CURRENT -> 0;
            case INCOMPLETE -> 1;
            case HISTORICAL_OBSERVATION -> 2;
            case UNKNOWN -> 3;
        };
    }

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
                if (state.unsupportedSystems.add(detectedUnsupportedSystem.trim())) {
                    invalidateScopeCachesLocked(state);
                }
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
            if (state.unsupportedSystems.add(cleanSystem)) {
                invalidateScopeCachesLocked(state);
            }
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
            boolean anyChanged = false;
            for (Map.Entry<String, ObservedContainerRecord> entry : state.containersByCanonicalKey.entrySet()) {
                ObservedContainerRecord rec = entry.getValue();
                if (rec.status() == EvidenceStatus.VERIFIED_CURRENT) {
                    long ts = rec.observedAtMs() != null && rec.observedAtMs() > 0L
                            ? rec.observedAtMs()
                            : Math.max(1L, endedAtMs);
                    entry.setValue(ObservedContainerRecord.historical(rec.identity(), ts, rec.stacks()));
                    state.verifiedContainerCount--;
                    state.historicalOrIncompleteContainerCount++;
                    if (!rec.unsupportedReasons().isEmpty()) {
                        state.containersWithUnsupportedReasons.remove(entry.getKey());
                    }
                    anyChanged = true;
                }
            }
            if (anyChanged) {
                invalidateScopeCachesLocked(state);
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

    /**
     * Returns ONLY the stored containers holding at least one item in {@code targetItemIds}
     * (in exact canonical insertion order), optionally along with all stored {@code UNKNOWN}
     * containers, plus O(1) cached scope-level status counts and metadata.
     */
    TargetedScopeResult queryTargetedScope(
            SessionContext session,
            Set<String> targetItemIds,
            boolean includeUnknownContainers,
            ContainerIdentity liveOverrideIdentityOrNull,
            ContainerIdentity targetOverrideIdentityOrNull) {
        if (!InventoryContainerSanitizer.isValidScope(session)) {
            return TargetedScopeResult.EMPTY;
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return TargetedScopeResult.EMPTY;
        }
        synchronized (state) {
            if (state.containersByCanonicalKey.isEmpty() && state.unsupportedSystems.isEmpty()) {
                return TargetedScopeResult.EMPTY;
            }
            ScopeMetaSummary meta = getOrBuildMetaSummaryLocked(state);
            List<ObservedContainerRecord> overridden = collectOverriddenStoredLocked(
                    state, liveOverrideIdentityOrNull, targetOverrideIdentityOrNull);
            // If an override supersedes an UNKNOWN/INCOMPLETE/unsupportedReasons stored container,
            // fall back cleanly to full snapshot so exact unknownReasons/unsupportedSystems order matches.
            if (!overridden.isEmpty()) {
                for (int i = 0; i < overridden.size(); i++) {
                    ObservedContainerRecord ov = overridden.get(i);
                    if (ov.status() == EvidenceStatus.UNKNOWN
                            || ov.status() == EvidenceStatus.INCOMPLETE
                            || !ov.unsupportedReasons().isEmpty()) {
                        return TargetedScopeResult.FALLBACK;
                    }
                }
            }
            Set<String> overriddenKeys = null;
            int adjVerified = meta.verifiedContainerCount;
            int adjHistorical = meta.historicalOrIncompleteContainerCount;
            if (!overridden.isEmpty()) {
                overriddenKeys = new LinkedHashSet<>(overridden.size() * 2);
                for (int i = 0; i < overridden.size(); i++) {
                    ObservedContainerRecord ov = overridden.get(i);
                    overriddenKeys.add(ov.identity().canonicalKey());
                    if (ov.status() == EvidenceStatus.VERIFIED_CURRENT) {
                        adjVerified--;
                    } else if (ov.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                        adjHistorical--;
                    }
                }
            }

            List<ObservedContainerRecord> matchingContainers;
            if (targetItemIds == null || targetItemIds.isEmpty()) {
                matchingContainers = List.of();
            } else {
                ensureItemIndexBuiltLocked(state);
                matchingContainers = collectMatchingContainersLocked(
                        state, targetItemIds, overriddenKeys);
            }
            List<ObservedContainerRecord> unknownContainers =
                    includeUnknownContainers ? meta.unknownContainers : List.of();

            return new TargetedScopeResult(
                    false,
                    matchingContainers,
                    unknownContainers,
                    adjVerified,
                    adjHistorical,
                    meta.unknownOrIncompleteContainerCount,
                    meta.storedUnknownReasons,
                    meta.storedUnsupportedSystems,
                    !state.containersWithUnsupportedReasons.isEmpty());
        }
    }

    /**
     * Returns O(1) lazily cached pre-aggregated storage totals and pre-sorted containers for
     * unfiltered full-inventory inspection, supporting optional live-open and target-container
     * overrides without rescanning untouched containers.
     */
    FullScopeResult queryFullScope(
            SessionContext session,
            ContainerIdentity liveOverrideIdentityOrNull,
            ContainerIdentity targetOverrideIdentityOrNull) {
        if (!InventoryContainerSanitizer.isValidScope(session)) {
            return FullScopeResult.EMPTY;
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return FullScopeResult.EMPTY;
        }
        synchronized (state) {
            if (state.containersByCanonicalKey.isEmpty() && state.unsupportedSystems.isEmpty()) {
                return FullScopeResult.EMPTY;
            }
            ScopeMetaSummary meta = getOrBuildMetaSummaryLocked(state);
            List<ObservedContainerRecord> overridden = collectOverriddenStoredLocked(
                    state, liveOverrideIdentityOrNull, targetOverrideIdentityOrNull);
            if (!overridden.isEmpty()) {
                for (int i = 0; i < overridden.size(); i++) {
                    ObservedContainerRecord ov = overridden.get(i);
                    if (ov.status() == EvidenceStatus.UNKNOWN
                            || ov.status() == EvidenceStatus.INCOMPLETE
                            || !ov.unsupportedReasons().isEmpty()) {
                        return FullScopeResult.FALLBACK;
                    }
                }
            }
            CachedFullProjection proj = state.cachedFullProjection;
            boolean cacheHit = proj != null && proj.version == state.stateVersion;
            if (!cacheHit) {
                proj = buildFullProjectionLocked(state, meta);
                state.cachedFullProjection = proj;
            }

            Set<String> overriddenKeys;
            Set<String> overriddenItemIds;
            List<ObservedContainerRecord> nonOverriddenContainersForOverriddenItems;
            int adjVerified = meta.verifiedContainerCount;
            int adjHistorical = meta.historicalOrIncompleteContainerCount;

            if (overridden.isEmpty()) {
                overriddenKeys = Set.of();
                overriddenItemIds = Set.of();
                nonOverriddenContainersForOverriddenItems = List.of();
            } else {
                overriddenKeys = new LinkedHashSet<>(overridden.size() * 2);
                Set<String> itemIds = null;
                for (int i = 0; i < overridden.size(); i++) {
                    ObservedContainerRecord ov = overridden.get(i);
                    overriddenKeys.add(ov.identity().canonicalKey());
                    if (ov.status() == EvidenceStatus.VERIFIED_CURRENT) {
                        adjVerified--;
                    } else if (ov.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                        adjHistorical--;
                    }
                    List<ItemStackData> stacks = ov.stacks();
                    for (int s = 0; s < stacks.size(); s++) {
                        ItemStackData st = stacks.get(s);
                        if (st != null && !st.isEmpty()) {
                            if (itemIds == null) {
                                itemIds = new LinkedHashSet<>(Math.max(8, stacks.size() * 2));
                            }
                            itemIds.add(st.itemId());
                        }
                    }
                }
                if (itemIds == null || itemIds.isEmpty()) {
                    overriddenItemIds = Set.of();
                    nonOverriddenContainersForOverriddenItems = List.of();
                } else {
                    overriddenItemIds = itemIds;
                    ensureItemIndexBuiltLocked(state);
                    nonOverriddenContainersForOverriddenItems =
                            collectMatchingContainersLocked(state, overriddenItemIds, overriddenKeys);
                }
            }

            return new FullScopeResult(
                    false,
                    cacheHit,
                    proj.containersScannedOnBuild,
                    proj.stacksVisitedOnBuild,
                    proj.sortedContainers,
                    proj.sortedVariants,
                    proj.variantByKey,
                    overriddenKeys,
                    overriddenItemIds,
                    nonOverriddenContainersForOverriddenItems,
                    adjVerified,
                    adjHistorical,
                    meta.unknownOrIncompleteContainerCount,
                    meta.storedUnknownReasons,
                    meta.storedUnsupportedSystems,
                    !state.containersWithUnsupportedReasons.isEmpty());
        }
    }

    private List<ObservedContainerRecord> collectOverriddenStoredLocked(
            ScopeState state, ContainerIdentity id1, ContainerIdentity id2) {
        if (id1 == null && id2 == null) {
            return List.of();
        }
        List<ObservedContainerRecord> out = null;
        if (id1 != null) {
            out = appendOverlappingLocked(state, id1, out);
        }
        if (id2 != null) {
            out = appendOverlappingLocked(state, id2, out);
        }
        return out == null ? List.of() : out;
    }

    private List<ObservedContainerRecord> appendOverlappingLocked(
            ScopeState state, ContainerIdentity target, List<ObservedContainerRecord> out) {
        ObservedContainerRecord exact = state.containersByCanonicalKey.get(target.canonicalKey());
        if (exact != null) {
            if (out == null) {
                out = new ArrayList<>(2);
            }
            addIfKeyAbsent(out, exact);
        }
        if (!InventoryContainerSanitizer.isBlockCoordinateKey(target)) {
            return out;
        }
        BlockCoordKey c1 = new BlockCoordKey(target.dimension(), target.x(), target.y(), target.z());
        out = appendOverlappingAtCoordLocked(state, c1, target, out);
        if (target.doubleContainer()
                && target.secondaryX() != null
                && target.secondaryY() != null
                && target.secondaryZ() != null) {
            BlockCoordKey c2 = new BlockCoordKey(
                    target.secondaryDimension(), target.secondaryX(), target.secondaryY(), target.secondaryZ());
            if (!c2.equals(c1)) {
                out = appendOverlappingAtCoordLocked(state, c2, target, out);
            }
        }
        return out;
    }

    private List<ObservedContainerRecord> appendOverlappingAtCoordLocked(
            ScopeState state,
            BlockCoordKey coord,
            ContainerIdentity target,
            List<ObservedContainerRecord> out) {
        Object indexed = state.keysByBlockCoord.get(coord);
        if (indexed == null) {
            return out;
        }
        if (indexed instanceof String key) {
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null && InventoryContainerSanitizer.identitiesOverlap(rec.identity(), target)) {
                if (out == null) {
                    out = new ArrayList<>(2);
                }
                addIfKeyAbsent(out, rec);
            }
            return out;
        }
        @SuppressWarnings("unchecked")
        Set<String> keys = (Set<String>) indexed;
        for (String key : keys) {
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null && InventoryContainerSanitizer.identitiesOverlap(rec.identity(), target)) {
                if (out == null) {
                    out = new ArrayList<>(2);
                }
                addIfKeyAbsent(out, rec);
            }
        }
        return out;
    }

    private static void addIfKeyAbsent(List<ObservedContainerRecord> list, ObservedContainerRecord rec) {
        String key = rec.identity().canonicalKey();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).identity().canonicalKey().equals(key)) {
                return;
            }
        }
        list.add(rec);
    }

    private static List<ObservedContainerRecord> collectMatchingContainersLocked(
            ScopeState state, Set<String> targetItemIds, Set<String> excludedKeys) {
        if (targetItemIds == null || targetItemIds.isEmpty() || state.containerKeysByItemId.isEmpty()) {
            return List.of();
        }
        if (targetItemIds.size() == 1) {
            String onlyId = targetItemIds.iterator().next();
            Object indexed = state.containerKeysByItemId.get(onlyId);
            if (indexed == null) {
                return List.of();
            }
            if (indexed instanceof String key) {
                if (excludedKeys != null && excludedKeys.contains(key)) {
                    return List.of();
                }
                ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
                return rec == null ? List.of() : List.of(rec);
            }
            @SuppressWarnings("unchecked")
            Set<String> keys = (Set<String>) indexed;
            return materializeSortedByInsertSeqLocked(state, keys, excludedKeys);
        }

        Set<String> matchedKeys = null;
        if (state.containerKeysByItemId.size() < targetItemIds.size()) {
            for (Map.Entry<String, Object> entry : state.containerKeysByItemId.entrySet()) {
                if (!targetItemIds.contains(entry.getKey())) {
                    continue;
                }
                matchedKeys = addContainerKeysToSet(entry.getValue(), excludedKeys, matchedKeys);
            }
        } else {
            for (String targetId : targetItemIds) {
                Object indexed = state.containerKeysByItemId.get(targetId);
                if (indexed != null) {
                    matchedKeys = addContainerKeysToSet(indexed, excludedKeys, matchedKeys);
                }
            }
        }
        if (matchedKeys == null || matchedKeys.isEmpty()) {
            return List.of();
        }
        return materializeSortedByInsertSeqLocked(state, matchedKeys, null);
    }

    private static Set<String> addContainerKeysToSet(
            Object indexed, Set<String> excludedKeys, Set<String> out) {
        if (indexed instanceof String key) {
            if (excludedKeys == null || !excludedKeys.contains(key)) {
                if (out == null) {
                    out = new LinkedHashSet<>(8);
                }
                out.add(key);
            }
            return out;
        }
        @SuppressWarnings("unchecked")
        Set<String> keys = (Set<String>) indexed;
        for (String key : keys) {
            if (excludedKeys == null || !excludedKeys.contains(key)) {
                if (out == null) {
                    out = new LinkedHashSet<>(Math.max(8, keys.size() * 2));
                }
                out.add(key);
            }
        }
        return out;
    }

    private static List<ObservedContainerRecord> materializeSortedByInsertSeqLocked(
            ScopeState state, Set<String> keys, Set<String> excludedKeys) {
        if (keys.size() == 1) {
            String only = keys.iterator().next();
            if (excludedKeys != null && excludedKeys.contains(only)) {
                return List.of();
            }
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(only);
            return rec == null ? List.of() : List.of(rec);
        }
        List<CandidateHit> hits = new ArrayList<>(keys.size());
        for (String key : keys) {
            if (excludedKeys != null && excludedKeys.contains(key)) {
                continue;
            }
            ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
            if (rec != null) {
                hits.add(new CandidateHit(rec, state.insertSeqByKey.getOrDefault(key, Long.MAX_VALUE)));
            }
        }
        if (hits.isEmpty()) {
            return List.of();
        }
        if (hits.size() > 1) {
            hits.sort(Comparator.comparingLong(CandidateHit::insertSeq));
        }
        List<ObservedContainerRecord> out = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            out.add(hits.get(i).record);
        }
        return out;
    }

    private static ScopeMetaSummary getOrBuildMetaSummaryLocked(ScopeState state) {
        ScopeMetaSummary existing = state.cachedMetaSummary;
        if (existing != null && existing.version == state.stateVersion) {
            return existing;
        }
        int unknownOrIncompleteCount = state.unknownContainerKeys.size() + state.incompleteContainerKeys.size();
        List<String> unknownReasons;
        List<ObservedContainerRecord> unknownContainers;
        if (unknownOrIncompleteCount == 0) {
            unknownReasons = List.of();
            unknownContainers = List.of();
        } else {
            List<CandidateHit> ordered = new ArrayList<>(unknownOrIncompleteCount);
            for (String key : state.unknownContainerKeys) {
                ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
                if (rec != null) {
                    ordered.add(new CandidateHit(rec, state.insertSeqByKey.getOrDefault(key, Long.MAX_VALUE)));
                }
            }
            for (String key : state.incompleteContainerKeys) {
                ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
                if (rec != null) {
                    ordered.add(new CandidateHit(rec, state.insertSeqByKey.getOrDefault(key, Long.MAX_VALUE)));
                }
            }
            if (ordered.size() > 1) {
                ordered.sort(Comparator.comparingLong(CandidateHit::insertSeq));
            }
            Set<String> reasonsSet = new LinkedHashSet<>(ordered.size() * 2);
            List<ObservedContainerRecord> unkList = new ArrayList<>(state.unknownContainerKeys.size());
            for (int i = 0; i < ordered.size(); i++) {
                ObservedContainerRecord c = ordered.get(i).record;
                if (c.status() == EvidenceStatus.INCOMPLETE) {
                    reasonsSet.add(c.unknownReason().isBlank() ? "container_incomplete" : c.unknownReason());
                } else {
                    reasonsSet.add(c.unknownReason().isBlank() ? "container_contents_unknown" : c.unknownReason());
                    unkList.add(c);
                }
            }
            unknownReasons = List.copyOf(reasonsSet);
            unknownContainers = List.copyOf(unkList);
        }

        List<String> unsupportedSystems;
        if (state.containersWithUnsupportedReasons.isEmpty()) {
            unsupportedSystems = List.copyOf(state.unsupportedSystems);
        } else {
            Set<String> merged = new LinkedHashSet<>(state.unsupportedSystems);
            List<CandidateHit> orderedUnsup = new ArrayList<>(state.containersWithUnsupportedReasons.size());
            for (String key : state.containersWithUnsupportedReasons) {
                ObservedContainerRecord rec = state.containersByCanonicalKey.get(key);
                if (rec != null) {
                    orderedUnsup.add(new CandidateHit(rec, state.insertSeqByKey.getOrDefault(key, Long.MAX_VALUE)));
                }
            }
            if (orderedUnsup.size() > 1) {
                orderedUnsup.sort(Comparator.comparingLong(CandidateHit::insertSeq));
            }
            for (int i = 0; i < orderedUnsup.size(); i++) {
                List<String> reasons = orderedUnsup.get(i).record.unsupportedReasons();
                for (int r = 0; r < reasons.size(); r++) {
                    UnsupportedStorageCatalog.detectSystemName(reasons.get(r), "").ifPresent(merged::add);
                }
            }
            unsupportedSystems = List.copyOf(merged);
        }

        ScopeMetaSummary built = new ScopeMetaSummary(
                state.stateVersion,
                state.verifiedContainerCount,
                state.historicalOrIncompleteContainerCount,
                unknownOrIncompleteCount,
                unknownReasons,
                unsupportedSystems,
                unknownContainers);
        state.cachedMetaSummary = built;
        return built;
    }

    private static CachedFullProjection buildFullProjectionLocked(ScopeState state, ScopeMetaSummary meta) {
        int containerCount = state.containersByCanonicalKey.size();
        List<ObservedContainerRecord> sortedContainers = new ArrayList<>(containerCount);
        Map<Object, MutableStorageVariant> accMap = new HashMap<>(
                Math.max(64, Math.max(containerCount * 4, (int) (state.containerKeysByItemId.size() / 0.75f) + 1)));
        int containersScanned = 0;
        int stacksVisited = 0;

        for (ObservedContainerRecord container : state.containersByCanonicalKey.values()) {
            sortedContainers.add(container);
            if (container.status() == EvidenceStatus.UNKNOWN) {
                continue;
            }
            containersScanned++;
            boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
            Long ts = container.observedAtMs();
            List<ItemStackData> stacks = container.stacks();
            for (int i = 0; i < stacks.size(); i++) {
                ItemStackData stack = stacks.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                stacksVisited++;
                Object vKey = variantLookupKey(stack);
                MutableStorageVariant acc = accMap.get(vKey);
                if (acc == null) {
                    acc = new MutableStorageVariant(vKey, stack);
                    accMap.put(vKey, acc);
                }
                if (isVerified) {
                    acc.verifiedStorageSum = safeAddStorage(acc.verifiedStorageSum, stack.count());
                } else {
                    acc.historicalStorageSum = safeAddStorage(acc.historicalStorageSum, stack.count());
                }
                if (ts != null && (acc.latestObservedAtMs == null || ts > acc.latestObservedAtMs)) {
                    acc.latestObservedAtMs = ts;
                }
            }
        }
        sortedContainers.sort(STORED_CONTAINER_ORDER);

        List<StorageVariantSummary> sortedVariants = new ArrayList<>(accMap.size());
        Map<Object, StorageVariantSummary> byKey = new HashMap<>(Math.max(16, (int) (accMap.size() / 0.75f) + 1));
        for (MutableStorageVariant m : accMap.values()) {
            StorageVariantSummary s = new StorageVariantSummary(
                    m.variantKey,
                    m.itemId,
                    m.displayName,
                    m.componentSignature,
                    m.componentSensitive,
                    m.verifiedStorageSum,
                    m.historicalStorageSum,
                    m.latestObservedAtMs);
            sortedVariants.add(s);
            byKey.put(m.variantKey, s);
        }
        sortedVariants.sort(STORAGE_VARIANT_ORDER);

        return new CachedFullProjection(
                state.stateVersion,
                containersScanned,
                stacksVisited,
                List.copyOf(sortedContainers),
                List.copyOf(sortedVariants),
                byKey);
    }

    static Object variantLookupKey(ItemStackData stack) {
        return stack.isComponentSensitive()
                ? new CompositeVariantKey(stack.itemId(), stack.componentSignature())
                : stack.itemId();
    }

    private static int safeAddStorage(int a, int b) {
        long sum = (long) a + (long) b;
        return (int) Math.min(999_999L, Math.max(0L, sum));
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
        // Evict oldest UNKNOWN tombstone first in O(1); fallback to oldest entry overall in O(1).
        String evictKey = null;
        if (!state.unknownContainerKeys.isEmpty()) {
            evictKey = state.unknownContainerKeys.iterator().next();
        }
        if (evictKey == null && !state.containersByCanonicalKey.isEmpty()) {
            evictKey = state.containersByCanonicalKey.keySet().iterator().next();
        }
        if (evictKey != null) {
            removeEntryLocked(state, evictKey);
        }
    }

    private static void invalidateScopeCachesLocked(ScopeState state) {
        state.stateVersion++;
        state.cachedMetaSummary = null;
        state.cachedFullProjection = null;
    }

    private static void ensureItemIndexBuiltLocked(ScopeState state) {
        if (state.itemIndexBuilt) {
            return;
        }
        state.containerKeysByItemId.clear();
        state.itemIdsByContainerKey.clear();
        for (Map.Entry<String, ObservedContainerRecord> entry : state.containersByCanonicalKey.entrySet()) {
            indexContainerItemsLocked(state, entry.getKey(), entry.getValue());
        }
        state.itemIndexBuilt = true;
    }

    private static void putEntryLocked(ScopeState state, ObservedContainerRecord record) {
        String key = record.identity().canonicalKey();
        ObservedContainerRecord prev = state.containersByCanonicalKey.put(key, record);
        if (prev != null) {
            untrackStatusAndMetaLocked(state, key, prev);
            unindexCoordsLocked(state, key, prev.identity());
            if (state.itemIndexBuilt) {
                unindexContainerItemsLocked(state, key);
            }
        }
        trackStatusAndMetaLocked(state, key, record);
        indexCoordsLocked(state, key, record.identity());
        if (state.itemIndexBuilt) {
            indexContainerItemsLocked(state, key, record);
        }
        state.insertSeqByKey.put(key, ++state.nextInsertSeq);
        invalidateScopeCachesLocked(state);
    }

    private static void replaceEntryInPlaceLocked(
            ScopeState state,
            String key,
            ObservedContainerRecord prev,
            ObservedContainerRecord replacement) {
        state.containersByCanonicalKey.put(key, replacement);
        untrackStatusAndMetaLocked(state, key, prev);
        trackStatusAndMetaLocked(state, key, replacement);
        if (state.itemIndexBuilt) {
            unindexContainerItemsLocked(state, key);
            indexContainerItemsLocked(state, key, replacement);
        }
        invalidateScopeCachesLocked(state);
    }

    private static void removeEntryLocked(ScopeState state, String key) {
        ObservedContainerRecord removed = state.containersByCanonicalKey.remove(key);
        if (removed != null) {
            untrackStatusAndMetaLocked(state, key, removed);
            unindexCoordsLocked(state, key, removed.identity());
            if (state.itemIndexBuilt) {
                unindexContainerItemsLocked(state, key);
            }
            state.insertSeqByKey.remove(key);
            invalidateScopeCachesLocked(state);
        }
    }

    private static void trackStatusAndMetaLocked(ScopeState state, String key, ObservedContainerRecord rec) {
        EvidenceStatus st = rec.status();
        if (st == EvidenceStatus.VERIFIED_CURRENT) {
            state.verifiedContainerCount++;
        } else if (st == EvidenceStatus.HISTORICAL_OBSERVATION) {
            state.historicalOrIncompleteContainerCount++;
        } else if (st == EvidenceStatus.INCOMPLETE) {
            state.historicalOrIncompleteContainerCount++;
            state.incompleteContainerKeys.add(key);
        } else {
            state.unknownContainerKeys.add(key);
        }
        if (!rec.unsupportedReasons().isEmpty()) {
            state.containersWithUnsupportedReasons.add(key);
        }
    }

    private static void untrackStatusAndMetaLocked(ScopeState state, String key, ObservedContainerRecord rec) {
        EvidenceStatus st = rec.status();
        if (st == EvidenceStatus.VERIFIED_CURRENT) {
            state.verifiedContainerCount--;
        } else if (st == EvidenceStatus.HISTORICAL_OBSERVATION) {
            state.historicalOrIncompleteContainerCount--;
        } else if (st == EvidenceStatus.INCOMPLETE) {
            state.historicalOrIncompleteContainerCount--;
            state.incompleteContainerKeys.remove(key);
        } else {
            state.unknownContainerKeys.remove(key);
        }
        if (!rec.unsupportedReasons().isEmpty()) {
            state.containersWithUnsupportedReasons.remove(key);
        }
    }

    private static void indexContainerItemsLocked(
            ScopeState state, String containerKey, ObservedContainerRecord record) {
        if (record.status() == EvidenceStatus.UNKNOWN) {
            return;
        }
        List<ItemStackData> stacks = record.stacks();
        int size = stacks.size();
        if (size == 0) {
            return;
        }
        ArrayList<String> uniqueIds = null;
        String firstUniqueId = null;
        for (int i = 0; i < size; i++) {
            ItemStackData stack = stacks.get(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            String itemId = stack.itemId();
            if (addItemContainerIndexLocked(state.containerKeysByItemId, itemId, containerKey)) {
                if (firstUniqueId == null) {
                    firstUniqueId = itemId;
                } else {
                    if (uniqueIds == null) {
                        uniqueIds = new ArrayList<>(Math.min(size, 32));
                        uniqueIds.add(firstUniqueId);
                    }
                    uniqueIds.add(itemId);
                }
            }
        }
        if (uniqueIds != null) {
            state.itemIdsByContainerKey.put(containerKey, uniqueIds.toArray(EMPTY_STRINGS));
        } else if (firstUniqueId != null) {
            state.itemIdsByContainerKey.put(containerKey, new String[] {firstUniqueId});
        }
    }

    private static void unindexContainerItemsLocked(ScopeState state, String containerKey) {
        String[] prevItems = state.itemIdsByContainerKey.remove(containerKey);
        if (prevItems == null) {
            return;
        }
        for (int i = 0; i < prevItems.length; i++) {
            removeItemContainerIndexLocked(state.containerKeysByItemId, prevItems[i], containerKey);
        }
    }

    private static boolean addItemContainerIndexLocked(
            Map<String, Object> map, String itemId, String containerKey) {
        Object existing = map.get(itemId);
        if (existing == null) {
            map.put(itemId, containerKey);
            return true;
        }
        if (existing instanceof String prev) {
            if (prev.equals(containerKey)) {
                return false;
            }
            LinkedHashSet<String> set = new LinkedHashSet<>(4);
            set.add(prev);
            set.add(containerKey);
            map.put(itemId, set);
            return true;
        }
        @SuppressWarnings("unchecked")
        Set<String> set = (Set<String>) existing;
        return set.add(containerKey);
    }

    private static void removeItemContainerIndexLocked(
            Map<String, Object> map, String itemId, String containerKey) {
        Object existing = map.get(itemId);
        if (existing == null) {
            return;
        }
        if (existing instanceof String prev) {
            if (prev.equals(containerKey)) {
                map.remove(itemId);
            }
            return;
        }
        @SuppressWarnings("unchecked")
        Set<String> set = (Set<String>) existing;
        set.remove(containerKey);
        if (set.isEmpty()) {
            map.remove(itemId);
        } else if (set.size() == 1) {
            map.put(itemId, set.iterator().next());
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

    record CompositeVariantKey(String itemId, String componentSignature) {}

    record StorageVariantSummary(
            Object variantKey,
            String itemId,
            String displayName,
            String componentSignature,
            boolean componentSensitive,
            int verifiedStorageSum,
            int historicalStorageSum,
            Long latestObservedAtMs) {}

    record TargetedScopeResult(
            boolean fallbackRequired,
            List<ObservedContainerRecord> matchingContainers,
            List<ObservedContainerRecord> unknownContainers,
            int verifiedContainerCount,
            int historicalOrIncompleteContainerCount,
            int unknownOrIncompleteContainerCount,
            List<String> storedUnknownReasons,
            List<String> storedUnsupportedSystems,
            boolean hasContainersWithUnsupportedReasons) {
        static final TargetedScopeResult EMPTY = new TargetedScopeResult(
                false, List.of(), List.of(), 0, 0, 0, List.of(), List.of(), false);

        static final TargetedScopeResult FALLBACK = new TargetedScopeResult(
                true, List.of(), List.of(), 0, 0, 0, List.of(), List.of(), false);
    }

    record FullScopeResult(
            boolean fallbackRequired,
            boolean cacheHit,
            int containersScannedOnBuild,
            int stacksVisitedOnBuild,
            List<ObservedContainerRecord> sortedContainers,
            List<StorageVariantSummary> sortedVariants,
            Map<Object, StorageVariantSummary> variantByKey,
            Set<String> overriddenKeys,
            Set<String> overriddenItemIds,
            List<ObservedContainerRecord> nonOverriddenContainersForOverriddenItems,
            int verifiedContainerCount,
            int historicalOrIncompleteContainerCount,
            int unknownOrIncompleteContainerCount,
            List<String> storedUnknownReasons,
            List<String> storedUnsupportedSystems,
            boolean hasContainersWithUnsupportedReasons) {
        static final FullScopeResult EMPTY = new FullScopeResult(
                false, true, 0, 0, List.of(), List.of(), Map.of(), Set.of(), Set.of(), List.of(),
                0, 0, 0, List.of(), List.of(), false);

        static final FullScopeResult FALLBACK = new FullScopeResult(
                true, true, 0, 0, List.of(), List.of(), Map.of(), Set.of(), Set.of(), List.of(),
                0, 0, 0, List.of(), List.of(), false);
    }

    private static final class MutableStorageVariant {
        final Object variantKey;
        final String itemId;
        final String displayName;
        final String componentSignature;
        final boolean componentSensitive;
        int verifiedStorageSum;
        int historicalStorageSum;
        Long latestObservedAtMs;

        MutableStorageVariant(Object variantKey, ItemStackData prototype) {
            this.variantKey = variantKey;
            this.itemId = prototype.itemId();
            this.displayName = prototype.displayName();
            this.componentSignature = prototype.componentSignature();
            this.componentSensitive = prototype.isComponentSensitive();
        }
    }

    private record ScopeMetaSummary(
            long version,
            int verifiedContainerCount,
            int historicalOrIncompleteContainerCount,
            int unknownOrIncompleteContainerCount,
            List<String> storedUnknownReasons,
            List<String> storedUnsupportedSystems,
            List<ObservedContainerRecord> unknownContainers) {}

    private record CachedFullProjection(
            long version,
            int containersScannedOnBuild,
            int stacksVisitedOnBuild,
            List<ObservedContainerRecord> sortedContainers,
            List<StorageVariantSummary> sortedVariants,
            Map<Object, StorageVariantSummary> variantByKey) {}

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
        final Map<String, Object> containerKeysByItemId = new HashMap<>();
        final Map<String, String[]> itemIdsByContainerKey = new HashMap<>();
        final LinkedHashSet<String> unknownContainerKeys = new LinkedHashSet<>();
        final LinkedHashSet<String> incompleteContainerKeys = new LinkedHashSet<>();
        final LinkedHashSet<String> containersWithUnsupportedReasons = new LinkedHashSet<>();
        final Set<String> unsupportedSystems = new LinkedHashSet<>();
        int verifiedContainerCount;
        int historicalOrIncompleteContainerCount;
        long nextInsertSeq;
        long stateVersion;
        boolean itemIndexBuilt;
        ScopeMetaSummary cachedMetaSummary;
        CachedFullProjection cachedFullProjection;
    }
}
