package com.aria.companion.inventory;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.Collection;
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
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Pure-Java 21 save-scoped and player-scoped read-only inventory awareness service implementing
 * {@link InventoryAwarenessPort}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Zero {@code net.minecraft.*} imports, zero network I/O, and zero item/container mutations.</li>
 *   <li>Strict {@code (saveId, playerUuid)} isolation across all observations, invalidations, and queries.</li>
 *   <li>Accurate aggregation by {@code (itemId, componentSignature)} keeping component-sensitive variants distinct.</li>
 *   <li>Canonical deduplication for single and double chests, superseding overlapping single-chest coordinates.</li>
 *   <li>Avoids double counting {@code mainHand} on top of {@code carriedInventory} (36-slot inventory items),
 *       excludes player-slot leakage from container stacks, and separates carried vs. verified accessible vs.
 *       historical vs. unknown storage.</li>
 *   <li>Never exposes unopened hidden loot container contents (enforces {@code stacks=[]} and {@code UNKNOWN}).</li>
 * </ul>
 */
public final class SaveScopedInventoryService implements InventoryAwarenessPort {
    private static final int HARD_MAX_CONTAINERS = 64;
    private static final int HARD_MAX_ITEMS = 256;

    private static final Comparator<ObservedContainerRecord> CONTAINER_ORDER = (a, b) -> {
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

    private static final Comparator<AggregatedItemCount> ITEM_TOTAL_ORDER = (a, b) -> {
        Integer totA = a.verifiedTotalAvailableNow();
        Integer totB = b.verifiedTotalAvailableNow();
        int hasTotCmp = Boolean.compare(totB != null, totA != null);
        if (hasTotCmp != 0) {
            return hasTotCmp;
        }
        if (totA != null && totB != null) {
            int valCmp = Integer.compare(totB, totA);
            if (valCmp != 0) {
                return valCmp;
            }
        }
        int histA = a.historicalObservedStorageCount() == null ? -1 : a.historicalObservedStorageCount();
        int histB = b.historicalObservedStorageCount() == null ? -1 : b.historicalObservedStorageCount();
        int histCmp = Integer.compare(histB, histA);
        if (histCmp != 0) {
            return histCmp;
        }
        int idCmp = a.itemId().compareTo(b.itemId());
        if (idCmp != 0) {
            return idCmp;
        }
        boolean plainA = "plain".equals(a.componentSignature());
        boolean plainB = "plain".equals(b.componentSignature());
        int plainCmp = Boolean.compare(plainB, plainA);
        if (plainCmp != 0) {
            return plainCmp;
        }
        return a.componentSignature().compareTo(b.componentSignature());
    };

    private final InventoryScopeStore store = new InventoryScopeStore();
    private final LongSupplier clockMillis;
    private final InformationVisibilityPolicy visibilityPolicy;
    private volatile int lastContainersScannedCount;
    private volatile int lastStacksVisitedCount;

    public SaveScopedInventoryService() {
        this(System::currentTimeMillis, null);
    }

    public SaveScopedInventoryService(InformationVisibilityPolicy visibilityPolicy) {
        this(System::currentTimeMillis, visibilityPolicy);
    }

    public SaveScopedInventoryService(
            LongSupplier clockMillis, InformationVisibilityPolicy visibilityPolicy) {
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        this.visibilityPolicy = visibilityPolicy;
    }

    /** Package-private deterministic work counter for Step 3 query-scan regression tests. */
    int lastContainersScannedCount() {
        return lastContainersScannedCount;
    }

    /** Package-private deterministic work counter for Step 3 query-scan regression tests. */
    int lastStacksVisitedCount() {
        return lastStacksVisitedCount;
    }

    /** Package-private overlap work counter delegated from {@link InventoryScopeStore}. */
    long totalOverlapCoordLookups() {
        return store.totalOverlapCoordLookups();
    }

    /** Package-private overlap work counter delegated from {@link InventoryScopeStore}. */
    long totalOverlapEntryChecks() {
        return store.totalOverlapEntryChecks();
    }

    /** Package-private helper to reset deterministic work counters in unit tests. */
    void resetWorkCountersForTest() {
        store.resetWorkCountersForTest();
        lastContainersScannedCount = 0;
        lastStacksVisitedCount = 0;
    }

    public static List<String> documentedUnsupportedStorageSystems() {
        return UnsupportedStorageCatalog.DOCUMENTED_UNSUPPORTED_SYSTEMS;
    }

    @Override
    public void recordContainerObservation(SessionContext session, ObservedContainerRecord observation) {
        if (!InventoryContainerSanitizer.isValidScope(session) || observation == null) {
            return;
        }
        ContainerIdentity bound = InventoryContainerSanitizer.bindToScopeIfCompatible(
                observation.identity(), session.saveId(), session.playerUuid());
        if (bound == null) {
            return;
        }
        InventoryContainerSanitizer.SanitizedObservation sanitized =
                InventoryContainerSanitizer.sanitizeObservation(
                        observation, bound, clockMillis.getAsLong(), visibilityPolicy);
        if (sanitized != null) {
            store.recordObservation(session, sanitized.record(), sanitized.detectedUnsupportedSystem());
        }
    }

    @Override
    public void invalidateContainerAt(
            String saveId, String playerUuid, String dimension, int x, int y, int z, String reason) {
        store.invalidateAt(saveId, playerUuid, dimension, x, y, z, reason);
    }

    @Override
    public void markContainerUnloaded(String saveId, String playerUuid, ContainerIdentity identity) {
        store.markUnloaded(saveId, playerUuid, identity);
    }

    @Override
    public void recordUnsupportedStorage(
            String saveId, String playerUuid, ContainerIdentity identity, String systemName, String reason) {
        store.recordUnsupportedStorage(saveId, playerUuid, identity, systemName, reason);
    }

    @Override
    public void onSessionEnded(SessionContext session) {
        store.onSessionEnded(session, clockMillis.getAsLong());
    }

    @Override
    public Optional<ObservedContainerRecord> inspectContainer(
            SessionContext session,
            ContainerIdentity identity,
            ObservedContainerRecord liveOpenContainerOrNull) {
        if (!InventoryContainerSanitizer.isValidScope(session) || identity == null) {
            return Optional.empty();
        }
        ContainerIdentity boundTarget = InventoryContainerSanitizer.bindToScopeIfCompatible(
                identity, session.saveId(), session.playerUuid());
        if (boundTarget == null) {
            return Optional.empty();
        }

        if (liveOpenContainerOrNull != null) {
            ContainerIdentity boundLive = InventoryContainerSanitizer.bindToScopeIfCompatible(
                    liveOpenContainerOrNull.identity(), session.saveId(), session.playerUuid());
            if (boundLive != null && InventoryContainerSanitizer.identitiesOverlap(boundLive, boundTarget)) {
                InventoryContainerSanitizer.SanitizedObservation sanitizedLive =
                        InventoryContainerSanitizer.sanitizeObservation(
                                liveOpenContainerOrNull, boundLive, clockMillis.getAsLong(), visibilityPolicy);
                if (sanitizedLive != null) {
                    return Optional.of(sanitizedLive.record());
                }
            }
        }

        Optional<ObservedContainerRecord> stored = store.findContainer(session, boundTarget);
        if (stored.isPresent()) {
            return stored;
        }

        Optional<String> unsupported = UnsupportedStorageCatalog.detectSystemName(
                boundTarget.containerType(), boundTarget.label());
        if (unsupported.isPresent()) {
            String sys = unsupported.get();
            return Optional.of(ObservedContainerRecord.unknown(
                    boundTarget, null, "unsupported_storage_system:" + sys, List.of(sys)));
        }

        if (InventoryContainerSanitizer.isUnopenedLootMarker("", List.of(), boundTarget)) {
            return Optional.of(ObservedContainerRecord.unknown(
                    boundTarget,
                    null,
                    InventoryContainerSanitizer.REASON_UNOPENED_LOOT,
                    List.of(InventoryContainerSanitizer.REASON_UNOPENED_LOOT)));
        }

        return Optional.empty();
    }

    @Override
    public InventoryEvidenceSnapshot inspectInventory(
            SessionContext session,
            TurnGameContextCapture gameContext,
            String itemFilterOrNull,
            ContainerIdentity containerFilterOrNull,
            int maxContainers,
            int maxItems) {
        long nowMs = resolveTimestamp(gameContext);
        if (!InventoryContainerSanitizer.isValidScope(session)) {
            this.lastContainersScannedCount = 0;
            this.lastStacksVisitedCount = 0;
            return missingScopeSnapshot(session, nowMs);
        }

        String rawFilter = itemFilterOrNull == null ? "" : itemFilterOrNull.trim();
        ItemMatcher matcher = rawFilter.isEmpty() ? null : ItemMatcher.of(rawFilter);

        if (containerFilterOrNull == null) {
            if (matcher == null) {
                InventoryEvidenceSnapshot fastFull = tryFastFullInspect(
                        session, gameContext, nowMs, maxContainers, maxItems);
                if (fastFull != null) {
                    return fastFull;
                }
            } else if (matcher.exactNamespacedId) {
                InventoryEvidenceSnapshot fastExact = tryFastTargetedInspect(
                        session,
                        gameContext,
                        Set.of(matcher.rawLower),
                        List.of(),
                        nowMs,
                        maxContainers,
                        maxItems);
                if (fastExact != null) {
                    return fastExact;
                }
            }
        }

        EffectiveInventoryView view = buildEffectiveView(session, gameContext, containerFilterOrNull, nowMs);
        Predicate<ItemStackData> stackPredicate = matcher == null
                ? null
                : stack -> matcher.matches(stack.itemId(), stack.displayName());

        return buildProjectedSnapshot(
                session,
                nowMs,
                view,
                view.allUnknownReasons,
                stackPredicate,
                maxContainers,
                maxItems);
    }

    @Override
    public InventoryEvidenceSnapshot inspectInventoryForItems(
            SessionContext session,
            TurnGameContextCapture gameContext,
            Collection<String> targetItemIdsOrTags,
            Map<String, Set<String>> tagMembers,
            ContainerIdentity containerFilterOrNull,
            int maxContainers,
            int maxItems) {
        long nowMs = resolveTimestamp(gameContext);
        if (!InventoryContainerSanitizer.isValidScope(session)) {
            this.lastContainersScannedCount = 0;
            this.lastStacksVisitedCount = 0;
            return missingScopeSnapshot(session, nowMs);
        }
        if (targetItemIdsOrTags == null || targetItemIdsOrTags.isEmpty()) {
            return inspectInventory(session, gameContext, null, containerFilterOrNull, maxContainers, maxItems);
        }

        Map<String, Set<String>> normalizedTags = normalizeTagMembersMap(tagMembers);
        Set<String> allowedItemIds = null;
        Set<String> singleTagReuse = null;
        int concreteOrTagSources = 0;
        List<String> extraUnknownReasons = null;

        for (String rawTarget : targetItemIdsOrTags) {
            if (rawTarget == null || rawTarget.isBlank()) {
                continue;
            }
            String trimmed = rawTarget.trim();
            if (isTagTarget(trimmed, normalizedTags)) {
                String normTag = ItemIdentity.normalizeTagId(trimmed);
                Set<String> members = normalizedTags.get(normTag);
                if (members == null) {
                    if (extraUnknownReasons == null) {
                        extraUnknownReasons = new ArrayList<>(2);
                    }
                    String reason = "unresolved_tag:#" + normTag;
                    if (!extraUnknownReasons.contains(reason)) {
                        extraUnknownReasons.add(reason);
                    }
                } else {
                    concreteOrTagSources++;
                    if (concreteOrTagSources == 1 && allowedItemIds == null) {
                        singleTagReuse = members;
                    } else {
                        if (allowedItemIds == null) {
                            allowedItemIds = new LinkedHashSet<>(singleTagReuse.size() + members.size() + 8);
                            allowedItemIds.addAll(singleTagReuse);
                            singleTagReuse = null;
                        }
                        allowedItemIds.addAll(members);
                    }
                }
            } else {
                concreteOrTagSources++;
                if (allowedItemIds == null) {
                    if (singleTagReuse != null) {
                        allowedItemIds = new LinkedHashSet<>(singleTagReuse.size() + 8);
                        allowedItemIds.addAll(singleTagReuse);
                        singleTagReuse = null;
                    } else {
                        allowedItemIds = new LinkedHashSet<>(Math.max(4, targetItemIdsOrTags.size() * 2));
                    }
                }
                allowedItemIds.add(fastLowerTrim(trimmed));
            }
        }

        Set<String> immutableAllowed;
        if (singleTagReuse != null) {
            immutableAllowed = singleTagReuse;
        } else if (allowedItemIds == null || allowedItemIds.isEmpty()) {
            immutableAllowed = Set.of();
        } else {
            immutableAllowed = allowedItemIds;
        }
        List<String> extraReasonsList = extraUnknownReasons == null ? List.of() : extraUnknownReasons;

        if (containerFilterOrNull == null) {
            InventoryEvidenceSnapshot fastTargeted = tryFastTargetedInspect(
                    session, gameContext, immutableAllowed, extraReasonsList, nowMs, maxContainers, maxItems);
            if (fastTargeted != null) {
                return fastTargeted;
            }
        }

        EffectiveInventoryView view = buildEffectiveView(session, gameContext, containerFilterOrNull, nowMs);
        List<String> mergedUnknownReasons;
        if (extraReasonsList.isEmpty()) {
            mergedUnknownReasons = view.allUnknownReasons;
        } else {
            Set<String> merged = new LinkedHashSet<>(view.allUnknownReasons);
            merged.addAll(extraReasonsList);
            mergedUnknownReasons = List.copyOf(merged);
        }

        return buildProjectedSnapshot(
                session,
                nowMs,
                view,
                mergedUnknownReasons,
                stack -> immutableAllowed.contains(stack.itemId()),
                maxContainers,
                maxItems);
    }

    @Override
    public List<AggregatedItemCount> countItems(
            SessionContext session,
            TurnGameContextCapture gameContext,
            Collection<String> targetItemIdsOrTags,
            Map<String, Set<String>> tagMembers) {
        if (targetItemIdsOrTags == null || targetItemIdsOrTags.isEmpty()) {
            this.lastContainersScannedCount = 0;
            this.lastStacksVisitedCount = 0;
            return List.of();
        }
        long nowMs = resolveTimestamp(gameContext);

        Map<String, Set<String>> normalizedTags = normalizeTagMembersMap(tagMembers);
        List<String> uniqueTargets = deduplicateTargets(targetItemIdsOrTags, normalizedTags);
        if (uniqueTargets.isEmpty()) {
            this.lastContainersScannedCount = 0;
            this.lastStacksVisitedCount = 0;
            return List.of();
        }

        if (!InventoryContainerSanitizer.isValidScope(session)) {
            this.lastContainersScannedCount = 0;
            this.lastStacksVisitedCount = 0;
            List<AggregatedItemCount> missingScopeResults = new ArrayList<>(uniqueTargets.size());
            for (String rawTarget : uniqueTargets) {
                boolean isTag = isTagTarget(rawTarget, normalizedTags);
                String normTag = ItemIdentity.normalizeTagId(rawTarget);
                String outId = isTag ? "#" + normTag : fastLowerTrim(rawTarget);
                missingScopeResults.add(new AggregatedItemCount(
                        outId,
                        isTag ? outId : "",
                        isTag ? "tag" : "plain",
                        false,
                        null,
                        null,
                        null,
                        true,
                        List.of("missing_session_scope"),
                        null));
            }
            return List.copyOf(missingScopeResults);
        }

        int targetCount = uniqueTargets.size();
        boolean[] isTagFlags = new boolean[targetCount];
        String[] normalizedTargetIds = new String[targetCount];
        Set<String> concreteTargets = null;
        List<TagTargetSlot> resolvedTagSlots = null;
        Set<String> singleTagMembersReuse = null;
        int resolvedTagCount = 0;

        for (int i = 0; i < targetCount; i++) {
            String rawTarget = uniqueTargets.get(i);
            if (isTagTarget(rawTarget, normalizedTags)) {
                isTagFlags[i] = true;
                String normTag = ItemIdentity.normalizeTagId(rawTarget);
                normalizedTargetIds[i] = normTag;
                Set<String> members = normalizedTags.get(normTag);
                if (members != null) {
                    if (resolvedTagSlots == null) {
                        resolvedTagSlots = new ArrayList<>(2);
                    }
                    resolvedTagSlots.add(new TagTargetSlot(i, normTag, members));
                    resolvedTagCount++;
                    if (resolvedTagCount == 1) {
                        singleTagMembersReuse = members;
                    }
                }
            } else {
                String normItemId = fastLowerTrim(rawTarget);
                normalizedTargetIds[i] = normItemId;
                if (concreteTargets == null) {
                    concreteTargets = new LinkedHashSet<>(Math.max(4, targetCount * 2));
                }
                concreteTargets.add(normItemId);
            }
        }

        Set<String> allNeededItemIds;
        if (concreteTargets == null && resolvedTagCount == 1) {
            allNeededItemIds = singleTagMembersReuse;
        } else if (resolvedTagCount == 0) {
            allNeededItemIds = concreteTargets == null ? Set.of() : concreteTargets;
        } else {
            int est = (concreteTargets == null ? 0 : concreteTargets.size());
            for (int t = 0; t < resolvedTagSlots.size(); t++) {
                est += resolvedTagSlots.get(t).members.size();
            }
            Set<String> union = new LinkedHashSet<>(Math.max(16, (int) (est / 0.75f) + 1));
            if (concreteTargets != null) {
                union.addAll(concreteTargets);
            }
            for (int t = 0; t < resolvedTagSlots.size(); t++) {
                union.addAll(resolvedTagSlots.get(t).members);
            }
            allNeededItemIds = union;
        }

        TargetedQueryContext qctx = buildTargetedQueryContext(
                session, gameContext, allNeededItemIds, false, nowMs);

        return executeSinglePassCountItems(
                uniqueTargets,
                isTagFlags,
                normalizedTargetIds,
                concreteTargets,
                resolvedTagSlots,
                qctx);
    }

    private List<AggregatedItemCount> executeSinglePassCountItems(
            List<String> uniqueTargets,
            boolean[] isTagFlags,
            String[] normalizedTargetIds,
            Set<String> concreteTargets,
            List<TagTargetSlot> resolvedTagSlots,
            TargetedQueryContext qctx) {
        int resolvedTagCount = resolvedTagSlots == null ? 0 : resolvedTagSlots.size();
        int[] tagCarried = resolvedTagCount == 0 ? null : new int[resolvedTagCount];
        int[] tagVerified = resolvedTagCount == 0 ? null : new int[resolvedTagCount];
        int[] tagHistorical = resolvedTagCount == 0 ? null : new int[resolvedTagCount];
        Long[] tagLatestTs = resolvedTagCount == 0 ? null : new Long[resolvedTagCount];
        boolean[] tagMatchedInContainer = resolvedTagCount == 0 ? null : new boolean[resolvedTagCount];

        Map<Object, VariantAccumulator> concreteAccMap = concreteTargets == null
                ? null
                : new HashMap<>(Math.max(8, concreteTargets.size() * 2));

        int stacksVisited = 0;
        if (qctx.carriedVerified) {
            List<ItemStackData> carriedSources = qctx.carriedCountSources;
            for (int i = 0; i < carriedSources.size(); i++) {
                ItemStackData stack = carriedSources.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                stacksVisited++;
                String itemId = stack.itemId();
                if (concreteTargets != null && concreteTargets.contains(itemId)) {
                    Object vKey = InventoryScopeStore.variantLookupKey(stack);
                    VariantAccumulator acc = concreteAccMap.get(vKey);
                    if (acc == null) {
                        acc = new VariantAccumulator(stack);
                        concreteAccMap.put(vKey, acc);
                    }
                    acc.carriedSum = safeAdd(acc.carriedSum, stack.count());
                }
                if (resolvedTagCount > 0) {
                    for (int t = 0; t < resolvedTagCount; t++) {
                        if (resolvedTagSlots.get(t).members.contains(itemId)) {
                            tagCarried[t] = safeAdd(tagCarried[t], stack.count());
                        }
                    }
                }
            }
        }

        int containersScanned = 0;
        List<ObservedContainerRecord> containers = qctx.matchingContainers;
        for (int c = 0; c < containers.size(); c++) {
            ObservedContainerRecord container = containers.get(c);
            if (container.status() == EvidenceStatus.UNKNOWN) {
                continue;
            }
            containersScanned++;
            boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
            Long ts = container.observedAtMs();
            if (resolvedTagCount > 0) {
                for (int t = 0; t < resolvedTagCount; t++) {
                    tagMatchedInContainer[t] = false;
                }
            }
            List<ItemStackData> stacks = container.stacks();
            for (int i = 0; i < stacks.size(); i++) {
                ItemStackData stack = stacks.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                stacksVisited++;
                String itemId = stack.itemId();
                if (concreteTargets != null && concreteTargets.contains(itemId)) {
                    Object vKey = InventoryScopeStore.variantLookupKey(stack);
                    VariantAccumulator acc = concreteAccMap.get(vKey);
                    if (acc == null) {
                        acc = new VariantAccumulator(stack);
                        concreteAccMap.put(vKey, acc);
                    }
                    if (isVerified) {
                        acc.verifiedStorageSum = safeAdd(acc.verifiedStorageSum, stack.count());
                    } else {
                        acc.historicalStorageSum = safeAdd(acc.historicalStorageSum, stack.count());
                    }
                    if (ts != null && (acc.latestObservedAtMs == null || ts > acc.latestObservedAtMs)) {
                        acc.latestObservedAtMs = ts;
                    }
                }
                if (resolvedTagCount > 0) {
                    for (int t = 0; t < resolvedTagCount; t++) {
                        if (resolvedTagSlots.get(t).members.contains(itemId)) {
                            tagMatchedInContainer[t] = true;
                            if (isVerified) {
                                tagVerified[t] = safeAdd(tagVerified[t], stack.count());
                            } else {
                                tagHistorical[t] = safeAdd(tagHistorical[t], stack.count());
                            }
                        }
                    }
                }
            }
            if (resolvedTagCount > 0 && ts != null) {
                long tsVal = ts;
                for (int t = 0; t < resolvedTagCount; t++) {
                    if (tagMatchedInContainer[t] && (tagLatestTs[t] == null || tsVal > tagLatestTs[t])) {
                        tagLatestTs[t] = ts;
                    }
                }
            }
        }

        this.lastContainersScannedCount = containersScanned;
        this.lastStacksVisitedCount = stacksVisited;

        boolean hasUnknown = !qctx.carriedVerified || qctx.anyUnknownOrIncompleteContainer;
        List<String> unknownList = hasUnknown ? qctx.allUnknownReasons : List.of();

        // Group concrete variant accumulators by itemId for O(1) emission in target order.
        Map<String, Object> concreteRowsByItemId = null;
        if (concreteAccMap != null && !concreteAccMap.isEmpty()) {
            concreteRowsByItemId = new HashMap<>(Math.max(8, concreteTargets.size() * 2));
            for (VariantAccumulator acc : concreteAccMap.values()) {
                AggregatedItemCount row = new AggregatedItemCount(
                        acc.itemId,
                        acc.displayName,
                        acc.componentSignature,
                        acc.componentSensitive,
                        qctx.carriedVerified ? acc.carriedSum : null,
                        qctx.anyVerifiedContainer ? acc.verifiedStorageSum : null,
                        qctx.anyHistoricalContainer ? acc.historicalStorageSum : null,
                        hasUnknown,
                        unknownList,
                        acc.latestObservedAtMs);
                Object prev = concreteRowsByItemId.get(acc.itemId);
                if (prev == null) {
                    concreteRowsByItemId.put(acc.itemId, row);
                } else if (prev instanceof AggregatedItemCount firstRow) {
                    List<AggregatedItemCount> list = new ArrayList<>(4);
                    list.add(firstRow);
                    list.add(row);
                    concreteRowsByItemId.put(acc.itemId, list);
                } else {
                    @SuppressWarnings("unchecked")
                    List<AggregatedItemCount> list = (List<AggregatedItemCount>) prev;
                    list.add(row);
                }
            }
        }

        int resolvedTagIdx = 0;
        List<AggregatedItemCount> results = new ArrayList<>(uniqueTargets.size());
        for (int i = 0; i < uniqueTargets.size(); i++) {
            if (isTagFlags[i]) {
                String normTag = normalizedTargetIds[i];
                String tagItemId = "#" + normTag;
                if (resolvedTagIdx < resolvedTagCount
                        && resolvedTagSlots.get(resolvedTagIdx).targetIndex == i) {
                    results.add(new AggregatedItemCount(
                            tagItemId,
                            tagItemId,
                            "tag",
                            false,
                            qctx.carriedVerified ? tagCarried[resolvedTagIdx] : null,
                            qctx.anyVerifiedContainer ? tagVerified[resolvedTagIdx] : null,
                            qctx.anyHistoricalContainer ? tagHistorical[resolvedTagIdx] : null,
                            hasUnknown,
                            unknownList,
                            tagLatestTs[resolvedTagIdx]));
                    resolvedTagIdx++;
                } else {
                    Set<String> reasons = new LinkedHashSet<>(qctx.allUnknownReasons);
                    reasons.add("unresolved_tag:" + tagItemId);
                    results.add(new AggregatedItemCount(
                            tagItemId,
                            tagItemId,
                            "tag",
                            false,
                            null,
                            null,
                            null,
                            true,
                            List.copyOf(reasons),
                            null));
                }
            } else {
                String normItemId = normalizedTargetIds[i];
                Object matched = concreteRowsByItemId == null ? null : concreteRowsByItemId.get(normItemId);
                if (matched instanceof AggregatedItemCount singleRow) {
                    results.add(singleRow);
                } else if (matched instanceof List<?> listObj) {
                    @SuppressWarnings("unchecked")
                    List<AggregatedItemCount> rows = (List<AggregatedItemCount>) listObj;
                    rows.sort(ITEM_TOTAL_ORDER);
                    results.addAll(rows);
                } else {
                    results.add(new AggregatedItemCount(
                            normItemId,
                            "",
                            "plain",
                            false,
                            qctx.carriedVerified ? 0 : null,
                            qctx.anyVerifiedContainer ? 0 : null,
                            qctx.anyHistoricalContainer ? 0 : null,
                            hasUnknown,
                            unknownList,
                            null));
                }
            }
        }
        return List.copyOf(results);
    }

    private InventoryEvidenceSnapshot tryFastFullInspect(
            SessionContext session,
            TurnGameContextCapture gameContext,
            long nowMs,
            int maxContainers,
            int maxItems) {
        boolean carriedVerified = gameContext != null && gameContext.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        List<ItemStackData> carriedEquipmentAndHands = new ArrayList<>(8);
        List<ItemStackData> carriedInventory = new ArrayList<>(36);
        List<ItemStackData> carriedCountSources = new ArrayList<>(40);
        Set<String> ctxUnknownReasons = collectContextCarriedAndReasons(
                gameContext, carriedVerified, carriedEquipmentAndHands, carriedInventory, carriedCountSources);

        ParsedContextOverrides ov = parseContextOverrides(session, gameContext, nowMs, ctxUnknownReasons);
        if (ov.mustFallback) {
            return null;
        }

        ObservedContainerRecord liveRecord = ov.liveRecord;
        ObservedContainerRecord targetRecord = ov.targetRecord;
        InventoryScopeStore.FullScopeResult full = store.queryFullScope(
                session,
                liveRecord == null ? null : liveRecord.identity(),
                targetRecord == null ? null : targetRecord.identity());
        if (full.fallbackRequired()) {
            return null;
        }

        Set<String> extraUnsupported = collectOverrideUnsupported(ov);
        if (extraUnsupported != null && full.hasContainersWithUnsupportedReasons()) {
            return null;
        }

        int verifiedCnt = full.verifiedContainerCount();
        int historicalCnt = full.historicalOrIncompleteContainerCount();
        int unknownCnt = full.unknownOrIncompleteContainerCount();
        Set<String> extraUnknowns = null;

        if (liveRecord != null) {
            EvidenceStatus st = liveRecord.status();
            if (st == EvidenceStatus.VERIFIED_CURRENT) {
                verifiedCnt++;
            } else if (st == EvidenceStatus.HISTORICAL_OBSERVATION) {
                historicalCnt++;
            } else if (st == EvidenceStatus.INCOMPLETE) {
                historicalCnt++;
                unknownCnt++;
                extraUnknowns = addReasonToSet(
                        extraUnknowns,
                        liveRecord.unknownReason().isBlank()
                                ? "container_incomplete"
                                : liveRecord.unknownReason());
            } else {
                unknownCnt++;
                extraUnknowns = addReasonToSet(
                        extraUnknowns,
                        liveRecord.unknownReason().isBlank()
                                ? "container_contents_unknown"
                                : liveRecord.unknownReason());
            }
            extraUnsupported = appendDetectedUnsupported(extraUnsupported, liveRecord.unsupportedReasons());
        }
        if (targetRecord != null) {
            unknownCnt++;
            extraUnknowns = addReasonToSet(
                    extraUnknowns,
                    targetRecord.unknownReason().isBlank()
                            ? "container_contents_unknown"
                            : targetRecord.unknownReason());
            extraUnsupported = appendDetectedUnsupported(extraUnsupported, targetRecord.unsupportedReasons());
        }

        List<String> allUnknownReasons = mergeReasonLists(
                ctxUnknownReasons, full.storedUnknownReasons(), extraUnknowns);
        List<String> allUnsupported;
        if (extraUnsupported == null) {
            allUnsupported = full.storedUnsupportedSystems();
        } else {
            Set<String> mergedUnsup = new LinkedHashSet<>(full.storedUnsupportedSystems());
            mergedUnsup.addAll(extraUnsupported);
            allUnsupported = List.copyOf(mergedUnsup);
        }

        boolean anyVerified = verifiedCnt > 0;
        boolean anyHistorical = historicalCnt > 0;
        boolean anyUnknownOrIncomplete = unknownCnt > 0;
        boolean hasUnknown = !carriedVerified || anyUnknownOrIncomplete;
        List<String> itemUnknownList = hasUnknown ? allUnknownReasons : List.of();

        int itemCap = clampCap(maxItems, HARD_MAX_ITEMS);
        int containerCap = clampCap(maxContainers, HARD_MAX_CONTAINERS);

        Set<String> overriddenItemIds = full.overriddenItemIds();
        boolean hasOverriddenItems = !overriddenItemIds.isEmpty();
        boolean hasLiveStacks = liveRecord != null && liveRecord.status() != EvidenceStatus.UNKNOWN;

        // Exact 3-step delta merge for ONLY affected variants (carried + overridden items + live open container):
        // Step 1: carried stacks (preserves carried displayName precedence) + baseline storage for non-overridden keys
        // Step 2: recompute overriddenItemIds from non-overridden matching containers in exact insertSeq order
        // Step 3: apply liveRecord stacks (initialized from baseline storage for non-overridden unseen keys)
        Map<Object, VariantAccumulator> affectedAcc = null;
        int deltaContainersScanned = 0;
        int deltaStacksVisited = 0;

        if (carriedVerified && !carriedCountSources.isEmpty()) {
            affectedAcc = new HashMap<>(Math.max(16, carriedCountSources.size() * 2));
            for (int i = 0; i < carriedCountSources.size(); i++) {
                ItemStackData stack = carriedCountSources.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                deltaStacksVisited++;
                Object vKey = InventoryScopeStore.variantLookupKey(stack);
                VariantAccumulator acc = affectedAcc.get(vKey);
                if (acc == null) {
                    acc = new VariantAccumulator(stack);
                    affectedAcc.put(vKey, acc);
                }
                acc.carriedSum = safeAdd(acc.carriedSum, stack.count());
            }
            Map<Object, InventoryScopeStore.StorageVariantSummary> storageByKey = full.variantByKey();
            for (Map.Entry<Object, VariantAccumulator> entry : affectedAcc.entrySet()) {
                VariantAccumulator acc = entry.getValue();
                if (!hasOverriddenItems || !overriddenItemIds.contains(acc.itemId)) {
                    InventoryScopeStore.StorageVariantSummary sv = storageByKey.get(entry.getKey());
                    if (sv != null) {
                        acc.verifiedStorageSum = sv.verifiedStorageSum();
                        acc.historicalStorageSum = sv.historicalStorageSum();
                        acc.latestObservedAtMs = sv.latestObservedAtMs();
                    }
                }
            }
        }

        if (hasOverriddenItems) {
            List<ObservedContainerRecord> recomputeContainers = full.nonOverriddenContainersForOverriddenItems();
            if (!recomputeContainers.isEmpty() && affectedAcc == null) {
                affectedAcc = new HashMap<>(Math.max(16, overriddenItemIds.size() * 2));
            }
            for (int c = 0; c < recomputeContainers.size(); c++) {
                ObservedContainerRecord container = recomputeContainers.get(c);
                if (container.status() == EvidenceStatus.UNKNOWN) {
                    continue;
                }
                deltaContainersScanned++;
                boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
                Long ts = container.observedAtMs();
                List<ItemStackData> stacks = container.stacks();
                for (int i = 0; i < stacks.size(); i++) {
                    ItemStackData stack = stacks.get(i);
                    if (stack == null || stack.isEmpty()) {
                        continue;
                    }
                    deltaStacksVisited++;
                    if (!overriddenItemIds.contains(stack.itemId())) {
                        continue;
                    }
                    Object vKey = InventoryScopeStore.variantLookupKey(stack);
                    VariantAccumulator acc = affectedAcc.get(vKey);
                    if (acc == null) {
                        acc = new VariantAccumulator(stack);
                        affectedAcc.put(vKey, acc);
                    }
                    if (isVerified) {
                        acc.verifiedStorageSum = safeAdd(acc.verifiedStorageSum, stack.count());
                    } else {
                        acc.historicalStorageSum = safeAdd(acc.historicalStorageSum, stack.count());
                    }
                    if (ts != null && (acc.latestObservedAtMs == null || ts > acc.latestObservedAtMs)) {
                        acc.latestObservedAtMs = ts;
                    }
                }
            }
        }

        if (hasLiveStacks) {
            deltaContainersScanned++;
            boolean isVerified = liveRecord.status() == EvidenceStatus.VERIFIED_CURRENT;
            Long ts = liveRecord.observedAtMs();
            List<ItemStackData> stacks = liveRecord.stacks();
            if (!stacks.isEmpty() && affectedAcc == null) {
                affectedAcc = new HashMap<>(Math.max(16, stacks.size() * 2));
            }
            Map<Object, InventoryScopeStore.StorageVariantSummary> storageByKey = full.variantByKey();
            for (int i = 0; i < stacks.size(); i++) {
                ItemStackData stack = stacks.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                deltaStacksVisited++;
                Object vKey = InventoryScopeStore.variantLookupKey(stack);
                VariantAccumulator acc = affectedAcc.get(vKey);
                if (acc == null) {
                    if (!hasOverriddenItems || !overriddenItemIds.contains(stack.itemId())) {
                        InventoryScopeStore.StorageVariantSummary sv = storageByKey.get(vKey);
                        acc = sv != null ? new VariantAccumulator(sv) : new VariantAccumulator(stack);
                    } else {
                        acc = new VariantAccumulator(stack);
                    }
                    affectedAcc.put(vKey, acc);
                }
                if (isVerified) {
                    acc.verifiedStorageSum = safeAdd(acc.verifiedStorageSum, stack.count());
                } else {
                    acc.historicalStorageSum = safeAdd(acc.historicalStorageSum, stack.count());
                }
                if (ts != null && (acc.latestObservedAtMs == null || ts > acc.latestObservedAtMs)) {
                    acc.latestObservedAtMs = ts;
                }
            }
        }

        this.lastContainersScannedCount = (full.cacheHit() ? 0 : full.containersScannedOnBuild()) + deltaContainersScanned;
        this.lastStacksVisitedCount = (full.cacheHit() ? 0 : full.stacksVisitedOnBuild()) + deltaStacksVisited;

        List<AggregatedItemCount> candidates;
        if (itemCap == 0) {
            candidates = List.of();
        } else {
            List<InventoryScopeStore.StorageVariantSummary> sortedStorage = full.sortedVariants();
            int affectedCount = affectedAcc == null ? 0 : affectedAcc.size();
            candidates = new ArrayList<>(Math.min(sortedStorage.size(), itemCap) + affectedCount);
            if (affectedAcc != null) {
                for (VariantAccumulator acc : affectedAcc.values()) {
                    candidates.add(new AggregatedItemCount(
                            acc.itemId,
                            acc.displayName,
                            acc.componentSignature,
                            acc.componentSensitive,
                            carriedVerified ? acc.carriedSum : null,
                            anyVerified ? acc.verifiedStorageSum : null,
                            anyHistorical ? acc.historicalStorageSum : null,
                            hasUnknown,
                            itemUnknownList,
                            acc.latestObservedAtMs));
                }
            }
            int untouchedAdded = 0;
            for (int i = 0; i < sortedStorage.size() && untouchedAdded < itemCap; i++) {
                InventoryScopeStore.StorageVariantSummary sv = sortedStorage.get(i);
                if (hasOverriddenItems && overriddenItemIds.contains(sv.itemId())) {
                    continue;
                }
                if (affectedAcc != null && affectedAcc.containsKey(sv.variantKey())) {
                    continue;
                }
                candidates.add(new AggregatedItemCount(
                        sv.itemId(),
                        sv.displayName(),
                        sv.componentSignature(),
                        sv.componentSensitive(),
                        carriedVerified ? 0 : null,
                        anyVerified ? sv.verifiedStorageSum() : null,
                        anyHistorical ? sv.historicalStorageSum() : null,
                        hasUnknown,
                        itemUnknownList,
                        sv.latestObservedAtMs()));
                untouchedAdded++;
            }
            if (candidates.size() > 1) {
                candidates.sort(ITEM_TOTAL_ORDER);
            }
            if (candidates.size() > itemCap) {
                candidates = List.copyOf(candidates.subList(0, itemCap));
            }
        }

        List<ObservedContainerRecord> sortedContainers = full.sortedContainers();
        Set<String> overriddenKeys = full.overriddenKeys();
        List<ObservedContainerRecord> boundedContainers;
        if (containerCap == 0) {
            boundedContainers = List.of();
        } else if (overriddenKeys.isEmpty() && liveRecord == null && targetRecord == null) {
            boundedContainers = sortedContainers.size() <= containerCap
                    ? sortedContainers
                    : List.copyOf(sortedContainers.subList(0, containerCap));
        } else {
            List<ObservedContainerRecord> mergedContainers = new ArrayList<>(
                    Math.min(sortedContainers.size(), containerCap) + 2);
            int kept = 0;
            for (int i = 0; i < sortedContainers.size() && kept < containerCap; i++) {
                ObservedContainerRecord c = sortedContainers.get(i);
                if (!overriddenKeys.isEmpty() && overriddenKeys.contains(c.identity().canonicalKey())) {
                    continue;
                }
                mergedContainers.add(c);
                kept++;
            }
            if (liveRecord != null) {
                mergedContainers.add(liveRecord);
            }
            if (targetRecord != null) {
                mergedContainers.add(targetRecord);
            }
            if (mergedContainers.size() > 1) {
                mergedContainers.sort(CONTAINER_ORDER);
            }
            boundedContainers = mergedContainers.size() <= containerCap
                    ? List.copyOf(mergedContainers)
                    : List.copyOf(mergedContainers.subList(0, containerCap));
        }

        return new InventoryEvidenceSnapshot(
                session.saveId().trim(),
                session.playerUuid().trim(),
                nowMs,
                carriedVerified ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.UNKNOWN,
                carriedVerified ? List.copyOf(carriedEquipmentAndHands) : List.of(),
                carriedVerified ? List.copyOf(carriedInventory) : List.of(),
                boundedContainers,
                candidates,
                allUnknownReasons,
                allUnsupported);
    }

    private InventoryEvidenceSnapshot tryFastTargetedInspect(
            SessionContext session,
            TurnGameContextCapture gameContext,
            Set<String> allowedItemIds,
            List<String> extraUnknownReasons,
            long nowMs,
            int maxContainers,
            int maxItems) {
        TargetedQueryContext qctx = buildTargetedQueryContext(
                session, gameContext, allowedItemIds, true, nowMs);
        if (qctx == null) {
            return null;
        }

        List<String> mergedUnknownReasons;
        if (extraUnknownReasons.isEmpty()) {
            mergedUnknownReasons = qctx.allUnknownReasons;
        } else {
            Set<String> merged = new LinkedHashSet<>(qctx.allUnknownReasons);
            merged.addAll(extraUnknownReasons);
            mergedUnknownReasons = List.copyOf(merged);
        }

        List<ItemStackData> displayEquipmentAndHands = qctx.carriedVerified
                ? filterStacksBySet(qctx.carriedEquipmentAndHands, allowedItemIds)
                : List.of();
        List<ItemStackData> displayCarriedInventory = qctx.carriedVerified
                ? filterStacksBySet(qctx.carriedInventory, allowedItemIds)
                : List.of();

        Map<Object, VariantAccumulator> accumulators = new HashMap<>(Math.max(8, Math.min(allowedItemIds.size(), 64) * 2));
        int stacksVisited = 0;
        if (qctx.carriedVerified) {
            for (int i = 0; i < qctx.carriedCountSources.size(); i++) {
                ItemStackData stack = qctx.carriedCountSources.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                stacksVisited++;
                if (!allowedItemIds.contains(stack.itemId())) {
                    continue;
                }
                Object vKey = InventoryScopeStore.variantLookupKey(stack);
                VariantAccumulator acc = accumulators.get(vKey);
                if (acc == null) {
                    acc = new VariantAccumulator(stack);
                    accumulators.put(vKey, acc);
                }
                acc.carriedSum = safeAdd(acc.carriedSum, stack.count());
            }
        }

        List<ObservedContainerRecord> filteredContainers = new ArrayList<>(
                qctx.matchingContainers.size() + qctx.unknownContainers.size());
        int containersScanned = 0;
        for (int c = 0; c < qctx.matchingContainers.size(); c++) {
            ObservedContainerRecord container = qctx.matchingContainers.get(c);
            if (container.status() == EvidenceStatus.UNKNOWN) {
                filteredContainers.add(container);
                continue;
            }
            containersScanned++;
            boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
            Long ts = container.observedAtMs();
            List<ItemStackData> stacks = container.stacks();
            List<ItemStackData> matchedStacks = null;
            for (int i = 0; i < stacks.size(); i++) {
                ItemStackData stack = stacks.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                stacksVisited++;
                if (!allowedItemIds.contains(stack.itemId())) {
                    continue;
                }
                if (matchedStacks == null) {
                    matchedStacks = new ArrayList<>(4);
                }
                matchedStacks.add(stack);
                Object vKey = InventoryScopeStore.variantLookupKey(stack);
                VariantAccumulator acc = accumulators.get(vKey);
                if (acc == null) {
                    acc = new VariantAccumulator(stack);
                    accumulators.put(vKey, acc);
                }
                if (isVerified) {
                    acc.verifiedStorageSum = safeAdd(acc.verifiedStorageSum, stack.count());
                } else {
                    acc.historicalStorageSum = safeAdd(acc.historicalStorageSum, stack.count());
                }
                if (ts != null && (acc.latestObservedAtMs == null || ts > acc.latestObservedAtMs)) {
                    acc.latestObservedAtMs = ts;
                }
            }
            if (matchedStacks != null && !matchedStacks.isEmpty()) {
                filteredContainers.add(new ObservedContainerRecord(
                        container.identity(),
                        container.status(),
                        container.observedAtMs(),
                        List.copyOf(matchedStacks),
                        container.unsupportedReasons(),
                        container.unknownReason()));
            }
        }
        filteredContainers.addAll(qctx.unknownContainers);

        this.lastContainersScannedCount = containersScanned;
        this.lastStacksVisitedCount = stacksVisited;

        boolean hasUnknown = !qctx.carriedVerified || qctx.anyUnknownOrIncompleteContainer;
        List<String> unknownList = hasUnknown ? qctx.allUnknownReasons : List.of();
        List<AggregatedItemCount> filteredTotals = new ArrayList<>(accumulators.size());
        for (VariantAccumulator acc : accumulators.values()) {
            filteredTotals.add(new AggregatedItemCount(
                    acc.itemId,
                    acc.displayName,
                    acc.componentSignature,
                    acc.componentSensitive,
                    qctx.carriedVerified ? acc.carriedSum : null,
                    qctx.anyVerifiedContainer ? acc.verifiedStorageSum : null,
                    qctx.anyHistoricalContainer ? acc.historicalStorageSum : null,
                    hasUnknown,
                    unknownList,
                    acc.latestObservedAtMs));
        }
        if (filteredTotals.size() > 1) {
            filteredTotals.sort(ITEM_TOTAL_ORDER);
        }
        int itemCap = clampCap(maxItems, HARD_MAX_ITEMS);
        if (filteredTotals.size() > itemCap) {
            filteredTotals = List.copyOf(filteredTotals.subList(0, itemCap));
        }

        if (filteredContainers.size() > 1) {
            filteredContainers.sort(CONTAINER_ORDER);
        }
        int containerCap = clampCap(maxContainers, HARD_MAX_CONTAINERS);
        if (filteredContainers.size() > containerCap) {
            filteredContainers = List.copyOf(filteredContainers.subList(0, containerCap));
        }

        return new InventoryEvidenceSnapshot(
                session.saveId().trim(),
                session.playerUuid().trim(),
                nowMs,
                qctx.carriedVerified ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.UNKNOWN,
                displayEquipmentAndHands,
                displayCarriedInventory,
                filteredContainers,
                filteredTotals,
                mergedUnknownReasons,
                qctx.unsupportedSystems);
    }

    private ParsedContextOverrides parseContextOverrides(
            SessionContext session,
            TurnGameContextCapture gameContext,
            long fallbackTs,
            Set<String> ctxUnknownReasons) {
        if (gameContext == null) {
            return ParsedContextOverrides.NONE;
        }
        ObservedContainerRecord liveRecord = null;
        String liveDetectedUnsupported = null;
        ObservedContainerRecord targetRecord = null;
        String targetUnsupportedSys = null;
        String containerUnsupportedSys = null;
        boolean mustFallback = false;

        if (gameContext.openContainerNow() != null) {
            ObservedContainerRecord rawOpen = gameContext.openContainerNow();
            ContainerIdentity boundOpen = InventoryContainerSanitizer.bindToScopeIfCompatible(
                    rawOpen.identity(), session.saveId(), session.playerUuid());
            if (boundOpen == null) {
                ctxUnknownReasons.add("open_container_scope_mismatch");
            } else {
                InventoryContainerSanitizer.SanitizedObservation sanitizedOpen =
                        InventoryContainerSanitizer.sanitizeObservation(
                                rawOpen, boundOpen, fallbackTs, visibilityPolicy);
                if (sanitizedOpen != null) {
                    liveRecord = sanitizedOpen.record();
                    liveDetectedUnsupported = sanitizedOpen.detectedUnsupportedSystem();
                }
            }
        }
        Optional<String> targetUnsupOpt = UnsupportedStorageCatalog.detectSystemName(
                gameContext.targetId(), gameContext.targetDisplayName());
        if (targetUnsupOpt.isPresent()) {
            targetUnsupportedSys = targetUnsupOpt.get();
            ctxUnknownReasons.add("unsupported_storage_system:" + targetUnsupportedSys);
        }
        ContainerIdentity targetContainer = gameContext.targetContainerIdentity();
        if (targetContainer != null) {
            ContainerIdentity boundTarget = InventoryContainerSanitizer.bindToScopeIfCompatible(
                    targetContainer, session.saveId(), session.playerUuid());
            if (boundTarget == null) {
                ctxUnknownReasons.add("target_container_scope_mismatch");
            } else {
                boolean liveOpenCoversTarget = gameContext.openContainerNow() != null
                        && InventoryContainerSanitizer.identitiesOverlap(
                                gameContext.openContainerNow().identity(), boundTarget);
                if (!liveOpenCoversTarget) {
                    boolean isUnopenedLoot = containsReasonToken(gameContext.unknownFields(), "unopened_loot")
                            || InventoryContainerSanitizer.isUnopenedLootMarker("", List.of(), boundTarget);
                    boolean isChunkUnloaded = containsReasonToken(gameContext.unknownFields(), "chunk_unloaded");
                    Optional<String> containerUnsup = UnsupportedStorageCatalog.detectSystemName(
                            boundTarget.containerType(), boundTarget.label());
                    if (isUnopenedLoot) {
                        targetRecord = ObservedContainerRecord.unknown(
                                boundTarget,
                                null,
                                InventoryContainerSanitizer.REASON_UNOPENED_LOOT,
                                List.of(InventoryContainerSanitizer.REASON_UNOPENED_LOOT));
                    } else if (containerUnsup.isPresent() || targetUnsupportedSys != null) {
                        String sys = containerUnsup.orElse(targetUnsupportedSys);
                        containerUnsupportedSys = sys;
                        targetRecord = ObservedContainerRecord.unknown(
                                boundTarget, null, "unsupported_storage_system:" + sys, List.of(sys));
                    } else if (isChunkUnloaded) {
                        mustFallback = true;
                    }
                }
            }
        }
        if (!mustFallback
                && liveRecord != null
                && targetRecord != null
                && InventoryContainerSanitizer.identitiesOverlap(
                        liveRecord.identity(), targetRecord.identity())) {
            mustFallback = true;
        }
        return new ParsedContextOverrides(
                liveRecord,
                liveDetectedUnsupported,
                targetRecord,
                targetUnsupportedSys,
                containerUnsupportedSys,
                mustFallback);
    }

    private static Set<String> collectOverrideUnsupported(ParsedContextOverrides ov) {
        Set<String> extra = null;
        if (ov.liveDetectedUnsupported != null) {
            extra = new LinkedHashSet<>(4);
            extra.add(ov.liveDetectedUnsupported);
        }
        if (ov.targetUnsupportedSys != null) {
            if (extra == null) {
                extra = new LinkedHashSet<>(4);
            }
            extra.add(ov.targetUnsupportedSys);
        }
        if (ov.containerUnsupportedSys != null) {
            if (extra == null) {
                extra = new LinkedHashSet<>(4);
            }
            extra.add(ov.containerUnsupportedSys);
        }
        return extra;
    }

    private static Set<String> appendDetectedUnsupported(Set<String> target, List<String> unsupportedReasons) {
        if (unsupportedReasons == null || unsupportedReasons.isEmpty()) {
            return target;
        }
        for (int i = 0; i < unsupportedReasons.size(); i++) {
            Optional<String> det = UnsupportedStorageCatalog.detectSystemName(unsupportedReasons.get(i), "");
            if (det.isPresent()) {
                if (target == null) {
                    target = new LinkedHashSet<>(4);
                }
                target.add(det.get());
            }
        }
        return target;
    }

    private TargetedQueryContext buildTargetedQueryContext(
            SessionContext session,
            TurnGameContextCapture gameContext,
            Set<String> targetItemIds,
            boolean includeUnknownContainers,
            long fallbackTs) {
        boolean carriedVerified = gameContext != null && gameContext.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        List<ItemStackData> carriedEquipmentAndHands = new ArrayList<>(8);
        List<ItemStackData> carriedInventory = new ArrayList<>(36);
        List<ItemStackData> carriedCountSources = new ArrayList<>(40);
        Set<String> ctxUnknownReasons = collectContextCarriedAndReasons(
                gameContext, carriedVerified, carriedEquipmentAndHands, carriedInventory, carriedCountSources);

        ParsedContextOverrides ov = parseContextOverrides(session, gameContext, fallbackTs, ctxUnknownReasons);
        ObservedContainerRecord liveRecord = ov.liveRecord;
        ObservedContainerRecord targetRecord = ov.targetRecord;

        if (!ov.mustFallback) {
            InventoryScopeStore.TargetedScopeResult res = store.queryTargetedScope(
                    session,
                    targetItemIds,
                    includeUnknownContainers,
                    liveRecord == null ? null : liveRecord.identity(),
                    targetRecord == null ? null : targetRecord.identity());
            Set<String> extraUnsupported = collectOverrideUnsupported(ov);
            if (!res.fallbackRequired()
                    && (extraUnsupported == null || !res.hasContainersWithUnsupportedReasons())) {
                int verifiedCnt = res.verifiedContainerCount();
                int historicalCnt = res.historicalOrIncompleteContainerCount();
                int unknownCnt = res.unknownOrIncompleteContainerCount();
                List<ObservedContainerRecord> matching = res.matchingContainers();
                List<ObservedContainerRecord> unknowns = res.unknownContainers();
                Set<String> extraUnknowns = null;

                if (liveRecord != null) {
                    EvidenceStatus st = liveRecord.status();
                    if (st == EvidenceStatus.VERIFIED_CURRENT) {
                        verifiedCnt++;
                        matching = appendRecord(matching, liveRecord);
                    } else if (st == EvidenceStatus.HISTORICAL_OBSERVATION) {
                        historicalCnt++;
                        matching = appendRecord(matching, liveRecord);
                    } else if (st == EvidenceStatus.INCOMPLETE) {
                        historicalCnt++;
                        unknownCnt++;
                        matching = appendRecord(matching, liveRecord);
                        extraUnknowns = addReasonToSet(
                                extraUnknowns,
                                liveRecord.unknownReason().isBlank()
                                        ? "container_incomplete"
                                        : liveRecord.unknownReason());
                    } else {
                        unknownCnt++;
                        if (includeUnknownContainers) {
                            unknowns = appendRecord(unknowns, liveRecord);
                        }
                        extraUnknowns = addReasonToSet(
                                extraUnknowns,
                                liveRecord.unknownReason().isBlank()
                                        ? "container_contents_unknown"
                                        : liveRecord.unknownReason());
                    }
                    extraUnsupported = appendDetectedUnsupported(extraUnsupported, liveRecord.unsupportedReasons());
                }
                if (targetRecord != null) {
                    unknownCnt++;
                    if (includeUnknownContainers) {
                        unknowns = appendRecord(unknowns, targetRecord);
                    }
                    extraUnknowns = addReasonToSet(
                            extraUnknowns,
                            targetRecord.unknownReason().isBlank()
                                    ? "container_contents_unknown"
                                    : targetRecord.unknownReason());
                    extraUnsupported = appendDetectedUnsupported(extraUnsupported, targetRecord.unsupportedReasons());
                }

                List<String> allUnknownReasons = mergeReasonLists(
                        ctxUnknownReasons, res.storedUnknownReasons(), extraUnknowns);
                List<String> allUnsupported;
                if (extraUnsupported == null) {
                    allUnsupported = res.storedUnsupportedSystems();
                } else {
                    Set<String> mergedUnsup = new LinkedHashSet<>(res.storedUnsupportedSystems());
                    mergedUnsup.addAll(extraUnsupported);
                    allUnsupported = List.copyOf(mergedUnsup);
                }

                return new TargetedQueryContext(
                        carriedVerified,
                        carriedEquipmentAndHands,
                        carriedInventory,
                        carriedCountSources,
                        matching,
                        unknowns,
                        verifiedCnt > 0,
                        historicalCnt > 0,
                        unknownCnt > 0,
                        allUnknownReasons,
                        allUnsupported);
            }
        }

        // Exact fallback to full buildEffectiveView for rare chunk-unloaded or overridden-UNKNOWN edge cases.
        EffectiveInventoryView fullView = buildEffectiveView(session, gameContext, null, fallbackTs);
        List<ObservedContainerRecord> matching = new ArrayList<>();
        List<ObservedContainerRecord> unknowns = includeUnknownContainers ? new ArrayList<>() : List.of();
        for (int i = 0; i < fullView.effectiveContainers.size(); i++) {
            ObservedContainerRecord c = fullView.effectiveContainers.get(i);
            if (c.status() == EvidenceStatus.UNKNOWN) {
                if (includeUnknownContainers) {
                    unknowns.add(c);
                }
            } else {
                matching.add(c);
            }
        }
        return new TargetedQueryContext(
                fullView.carriedVerified,
                fullView.carriedEquipmentAndHands,
                fullView.carriedInventory,
                fullView.carriedCountSources,
                matching,
                unknowns,
                fullView.anyVerifiedContainer,
                fullView.anyHistoricalContainer,
                fullView.anyUnknownOrIncompleteContainer,
                fullView.allUnknownReasons,
                fullView.unsupportedSystems);
    }

    private static Set<String> collectContextCarriedAndReasons(
            TurnGameContextCapture gameContext,
            boolean carriedVerified,
            List<ItemStackData> carriedEquipmentAndHands,
            List<ItemStackData> carriedInventory,
            List<ItemStackData> carriedCountSources) {
        Set<String> unknownReasons = new LinkedHashSet<>();
        if (gameContext == null) {
            unknownReasons.add("turn_game_context_unavailable");
        } else if (carriedVerified) {
            collectVerifiedCarriedItems(
                    gameContext, carriedEquipmentAndHands, carriedInventory, carriedCountSources);
            for (String field : gameContext.unknownFields()) {
                if (isRelevantStorageUnknownReason(field)) {
                    unknownReasons.add(field.trim());
                }
            }
        } else {
            unknownReasons.add("carried_inventory_unknown");
            for (String field : gameContext.unknownFields()) {
                if (field != null && !field.isBlank()) {
                    unknownReasons.add(field.trim());
                }
            }
        }
        return unknownReasons;
    }

    private static List<ObservedContainerRecord> appendRecord(
            List<ObservedContainerRecord> base, ObservedContainerRecord extra) {
        if (base.isEmpty()) {
            return List.of(extra);
        }
        List<ObservedContainerRecord> copy = new ArrayList<>(base.size() + 1);
        copy.addAll(base);
        copy.add(extra);
        return copy;
    }

    private static Set<String> addReasonToSet(Set<String> set, String reason) {
        if (set == null) {
            set = new LinkedHashSet<>(4);
        }
        set.add(reason);
        return set;
    }

    private static List<String> mergeReasonLists(Set<String> ctxReasons, List<String> storedReasons) {
        return mergeReasonLists(ctxReasons, storedReasons, null);
    }

    private static List<String> mergeReasonLists(
            Set<String> ctxReasons, List<String> storedReasons, Set<String> trailingReasons) {
        if (ctxReasons.isEmpty() && (trailingReasons == null || trailingReasons.isEmpty())) {
            return storedReasons;
        }
        if (storedReasons.isEmpty() && (trailingReasons == null || trailingReasons.isEmpty())) {
            return List.copyOf(ctxReasons);
        }
        Set<String> merged = new LinkedHashSet<>(ctxReasons.size() + storedReasons.size() + 4);
        merged.addAll(ctxReasons);
        merged.addAll(storedReasons);
        if (trailingReasons != null) {
            merged.addAll(trailingReasons);
        }
        return List.copyOf(merged);
    }

    private static List<ItemStackData> filterStacksBySet(
            List<ItemStackData> stacks, Set<String> allowedItemIds) {
        if (stacks.isEmpty() || allowedItemIds.isEmpty()) {
            return List.of();
        }
        List<ItemStackData> out = null;
        for (int i = 0; i < stacks.size(); i++) {
            ItemStackData stack = stacks.get(i);
            if (stack != null && allowedItemIds.contains(stack.itemId())) {
                if (out == null) {
                    out = new ArrayList<>(4);
                }
                out.add(stack);
            }
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    private EffectiveInventoryView buildEffectiveView(
            SessionContext session,
            TurnGameContextCapture gameContext,
            ContainerIdentity containerFilterOrNull,
            long fallbackTs) {
        InventoryScopeStore.ScopeSnapshot scopeSnap = store.snapshotScope(session);
        List<ObservedContainerRecord> workingContainers = new ArrayList<>(scopeSnap.containers());
        Set<String> unsupportedSet = new LinkedHashSet<>(scopeSnap.unsupportedSystems());
        Set<String> unknownReasons = new LinkedHashSet<>();

        boolean carriedVerified = gameContext != null && gameContext.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        List<ItemStackData> carriedEquipmentAndHands = new ArrayList<>();
        List<ItemStackData> carriedInventory = new ArrayList<>();
        List<ItemStackData> carriedCountSources = new ArrayList<>();

        if (gameContext == null) {
            unknownReasons.add("turn_game_context_unavailable");
        } else {
            if (carriedVerified) {
                collectVerifiedCarriedItems(
                        gameContext, carriedEquipmentAndHands, carriedInventory, carriedCountSources);
                for (String field : gameContext.unknownFields()) {
                    if (isRelevantStorageUnknownReason(field)) {
                        unknownReasons.add(field.trim());
                    }
                }
            } else {
                unknownReasons.add("carried_inventory_unknown");
                for (String field : gameContext.unknownFields()) {
                    if (field != null && !field.isBlank()) {
                        unknownReasons.add(field.trim());
                    }
                }
            }

            mergeLiveOpenContainer(session, gameContext, fallbackTs, workingContainers, unsupportedSet, unknownReasons);
            inspectTargetContainerMetadata(session, gameContext, workingContainers, unsupportedSet, unknownReasons);
        }

        if (containerFilterOrNull != null) {
            ContainerIdentity boundFilter = InventoryContainerSanitizer.bindToScopeIfCompatible(
                    containerFilterOrNull, session.saveId(), session.playerUuid());
            if (boundFilter == null) {
                workingContainers.clear();
                unknownReasons.add("container_scope_mismatch");
            } else {
                workingContainers.removeIf(c ->
                        !InventoryContainerSanitizer.identitiesOverlap(c.identity(), boundFilter));
                if (workingContainers.isEmpty()) {
                    unknownReasons.add("filtered_container_not_observed");
                }
            }
        }

        boolean anyVerifiedContainer = false;
        boolean anyHistoricalContainer = false;
        boolean anyUnknownOrIncompleteContainer = false;

        for (ObservedContainerRecord container : workingContainers) {
            if (container.status() == EvidenceStatus.VERIFIED_CURRENT) {
                anyVerifiedContainer = true;
            } else if (container.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                anyHistoricalContainer = true;
            } else if (container.status() == EvidenceStatus.INCOMPLETE) {
                anyHistoricalContainer = true;
                anyUnknownOrIncompleteContainer = true;
                unknownReasons.add(container.unknownReason().isBlank()
                        ? "container_incomplete"
                        : container.unknownReason());
            } else {
                anyUnknownOrIncompleteContainer = true;
                unknownReasons.add(container.unknownReason().isBlank()
                        ? "container_contents_unknown"
                        : container.unknownReason());
            }
            for (String unsup : container.unsupportedReasons()) {
                UnsupportedStorageCatalog.detectSystemName(unsup, "").ifPresent(unsupportedSet::add);
            }
        }

        return new EffectiveInventoryView(
                carriedVerified,
                List.copyOf(carriedEquipmentAndHands),
                List.copyOf(carriedInventory),
                List.copyOf(carriedCountSources),
                List.copyOf(workingContainers),
                anyVerifiedContainer,
                anyHistoricalContainer,
                anyUnknownOrIncompleteContainer,
                List.copyOf(unknownReasons),
                List.copyOf(unsupportedSet));
    }

    private static void collectVerifiedCarriedItems(
            TurnGameContextCapture gameContext,
            List<ItemStackData> carriedEquipmentAndHands,
            List<ItemStackData> carriedInventory,
            List<ItemStackData> carriedCountSources) {
        ItemStackData mainHandStack = gameContext.mainHand().isPresent()
                ? ItemStackData.fromHeldItem(gameContext.mainHand().mainHandItem())
                : null;
        if (mainHandStack != null && !mainHandStack.isEmpty()) {
            carriedEquipmentAndHands.add(mainHandStack);
        }
        if (gameContext.offHandItem() != null && !gameContext.offHandItem().isEmpty()) {
            carriedEquipmentAndHands.add(gameContext.offHandItem());
            carriedCountSources.add(gameContext.offHandItem());
        }
        for (ItemStackData eq : gameContext.equipmentAndAccessories()) {
            if (eq != null && !eq.isEmpty()) {
                carriedEquipmentAndHands.add(eq);
                carriedCountSources.add(eq);
            }
        }
        for (ItemStackData inv : gameContext.carriedInventory()) {
            if (inv != null && !inv.isEmpty()) {
                carriedInventory.add(inv);
                carriedCountSources.add(inv);
            }
        }
    }

    private void mergeLiveOpenContainer(
            SessionContext session,
            TurnGameContextCapture gameContext,
            long fallbackTs,
            List<ObservedContainerRecord> workingContainers,
            Set<String> unsupportedSet,
            Set<String> unknownReasons) {
        if (gameContext.openContainerNow() == null) {
            return;
        }
        ObservedContainerRecord rawOpen = gameContext.openContainerNow();
        ContainerIdentity boundOpen = InventoryContainerSanitizer.bindToScopeIfCompatible(
                rawOpen.identity(), session.saveId(), session.playerUuid());
        if (boundOpen == null) {
            unknownReasons.add("open_container_scope_mismatch");
            return;
        }
        InventoryContainerSanitizer.SanitizedObservation sanitizedOpen =
                InventoryContainerSanitizer.sanitizeObservation(
                        rawOpen, boundOpen, fallbackTs, visibilityPolicy);
        if (sanitizedOpen == null) {
            return;
        }
        workingContainers.removeIf(existing ->
                InventoryContainerSanitizer.identitiesOverlap(
                        existing.identity(), sanitizedOpen.record().identity()));
        workingContainers.add(sanitizedOpen.record());
        if (sanitizedOpen.detectedUnsupportedSystem() != null) {
            unsupportedSet.add(sanitizedOpen.detectedUnsupportedSystem());
        }
    }

    private static void inspectTargetContainerMetadata(
            SessionContext session,
            TurnGameContextCapture gameContext,
            List<ObservedContainerRecord> workingContainers,
            Set<String> unsupportedSet,
            Set<String> unknownReasons) {
        Optional<String> targetUnsupported = UnsupportedStorageCatalog.detectSystemName(
                gameContext.targetId(), gameContext.targetDisplayName());
        if (targetUnsupported.isPresent()) {
            unsupportedSet.add(targetUnsupported.get());
            unknownReasons.add("unsupported_storage_system:" + targetUnsupported.get());
        }

        ContainerIdentity targetContainer = gameContext.targetContainerIdentity();
        if (targetContainer == null) {
            return;
        }
        ContainerIdentity boundTarget = InventoryContainerSanitizer.bindToScopeIfCompatible(
                targetContainer, session.saveId(), session.playerUuid());
        if (boundTarget == null) {
            unknownReasons.add("target_container_scope_mismatch");
            return;
        }

        boolean liveOpenCoversTarget = gameContext.openContainerNow() != null
                && InventoryContainerSanitizer.identitiesOverlap(
                        gameContext.openContainerNow().identity(), boundTarget);
        if (liveOpenCoversTarget) {
            return;
        }

        boolean isUnopenedLoot = containsReasonToken(gameContext.unknownFields(), "unopened_loot")
                || InventoryContainerSanitizer.isUnopenedLootMarker("", List.of(), boundTarget);
        boolean isChunkUnloaded = containsReasonToken(gameContext.unknownFields(), "chunk_unloaded");
        Optional<String> containerUnsupported = UnsupportedStorageCatalog.detectSystemName(
                boundTarget.containerType(), boundTarget.label());

        if (isUnopenedLoot) {
            workingContainers.removeIf(c ->
                    InventoryContainerSanitizer.identitiesOverlap(c.identity(), boundTarget));
            workingContainers.add(ObservedContainerRecord.unknown(
                    boundTarget,
                    null,
                    InventoryContainerSanitizer.REASON_UNOPENED_LOOT,
                    List.of(InventoryContainerSanitizer.REASON_UNOPENED_LOOT)));
            return;
        }
        if (containerUnsupported.isPresent() || targetUnsupported.isPresent()) {
            String sys = containerUnsupported.orElseGet(targetUnsupported::get);
            unsupportedSet.add(sys);
            workingContainers.removeIf(c ->
                    InventoryContainerSanitizer.identitiesOverlap(c.identity(), boundTarget));
            workingContainers.add(ObservedContainerRecord.unknown(
                    boundTarget, null, "unsupported_storage_system:" + sys, List.of(sys)));
            return;
        }
        if (isChunkUnloaded) {
            Long priorTs = workingContainers.stream()
                    .filter(c -> InventoryContainerSanitizer.identitiesOverlap(c.identity(), boundTarget))
                    .map(ObservedContainerRecord::observedAtMs)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            workingContainers.removeIf(c ->
                    InventoryContainerSanitizer.identitiesOverlap(c.identity(), boundTarget));
            workingContainers.add(ObservedContainerRecord.unknown(
                    boundTarget,
                    priorTs,
                    InventoryContainerSanitizer.REASON_CHUNK_UNLOADED,
                    List.of()));
        }
    }

    private static final Object REJECTED_VARIANT = new Object();

    private static boolean isRelevantStorageUnknownReason(String field) {
        if (field == null || field.isBlank()) {
            return false;
        }
        String low = field.trim().toLowerCase(Locale.ROOT);
        return low.contains("chunk_unloaded")
                || low.contains("unopened_loot")
                || low.contains("container")
                || low.contains("unsupported_storage");
    }

    private static boolean isAlreadyNormalizedLowerTrimmed(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        int len = s.length();
        if (s.charAt(0) <= ' ' || s.charAt(len - 1) <= ' ') {
            return false;
        }
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || c > 0x7F) {
                return false;
            }
        }
        return true;
    }

    private static String fastLowerTrim(String s) {
        if (s == null) {
            return "";
        }
        if (isAlreadyNormalizedLowerTrimmed(s)) {
            return s;
        }
        return s.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isAlreadyNormalizedSet(Set<String> set) {
        for (String m : set) {
            if (!isAlreadyNormalizedLowerTrimmed(m)) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Set<String>> normalizeTagMembersMap(Map<String, Set<String>> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        if (raw.size() == 1) {
            Map.Entry<String, Set<String>> only = raw.entrySet().iterator().next();
            String normTag = ItemIdentity.normalizeTagId(only.getKey());
            Set<String> rawMembers = only.getValue();
            if (normTag.isEmpty() || rawMembers == null) {
                return Map.of();
            }
            if (isAlreadyNormalizedSet(rawMembers)) {
                return Map.of(normTag, Set.copyOf(rawMembers));
            }
            Set<String> members = new LinkedHashSet<>(Math.max(4, rawMembers.size() * 2));
            for (String m : rawMembers) {
                if (m != null && !m.isBlank()) {
                    members.add(fastLowerTrim(m));
                }
            }
            return Map.of(normTag, Set.copyOf(members));
        }

        Map<String, Set<String>> out = new LinkedHashMap<>(raw.size() * 2);
        for (Map.Entry<String, Set<String>> entry : raw.entrySet()) {
            String normTag = ItemIdentity.normalizeTagId(entry.getKey());
            Set<String> rawMembers = entry.getValue();
            if (normTag.isEmpty() || rawMembers == null) {
                continue;
            }
            Set<String> existing = out.get(normTag);
            if (existing == null && isAlreadyNormalizedSet(rawMembers)) {
                out.put(normTag, Set.copyOf(rawMembers));
                continue;
            }
            Set<String> members = new LinkedHashSet<>(
                    Math.max(4, (existing == null ? 0 : existing.size()) + rawMembers.size()));
            if (existing != null) {
                members.addAll(existing);
            }
            for (String m : rawMembers) {
                if (m != null && !m.isBlank()) {
                    members.add(fastLowerTrim(m));
                }
            }
            out.put(normTag, Set.copyOf(members));
        }
        return Map.copyOf(out);
    }

    private static List<String> deduplicateTargets(
            Collection<String> rawTargets, Map<String, Set<String>> normalizedTags) {
        Set<String> seen = new LinkedHashSet<>(Math.max(4, rawTargets.size() * 2));
        List<String> out = new ArrayList<>(rawTargets.size());
        for (String target : rawTargets) {
            if (target == null || target.isBlank()) {
                continue;
            }
            String trimmed = target.trim();
            String canonical = isTagTarget(trimmed, normalizedTags)
                    ? "#" + ItemIdentity.normalizeTagId(trimmed)
                    : fastLowerTrim(trimmed);
            if (seen.add(canonical)) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private static boolean isTagTarget(String rawTarget, Map<String, Set<String>> normalizedTags) {
        if (rawTarget.trim().startsWith("#")) {
            return true;
        }
        if (normalizedTags.isEmpty()) {
            return false;
        }
        String norm = ItemIdentity.normalizeTagId(rawTarget);
        return normalizedTags.containsKey(norm);
    }

    private long resolveTimestamp(TurnGameContextCapture gameContext) {
        return (gameContext != null && gameContext.capturedAtMs() > 0L)
                ? gameContext.capturedAtMs()
                : clockMillis.getAsLong();
    }

    private static InventoryEvidenceSnapshot missingScopeSnapshot(SessionContext session, long nowMs) {
        return new InventoryEvidenceSnapshot(
                session == null ? "" : session.saveId(),
                session == null ? "" : session.playerUuid(),
                nowMs,
                EvidenceStatus.UNKNOWN,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of("missing_session_scope"),
                List.of());
    }

    private InventoryEvidenceSnapshot buildProjectedSnapshot(
            SessionContext session,
            long nowMs,
            EffectiveInventoryView view,
            List<String> unknownReasons,
            Predicate<ItemStackData> stackPredicate,
            int maxContainers,
            int maxItems) {
        List<ItemStackData> displayEquipmentAndHands = view.carriedVerified
                ? filterStacks(view.carriedEquipmentAndHands, stackPredicate)
                : List.of();
        List<ItemStackData> displayCarriedInventory = view.carriedVerified
                ? filterStacks(view.carriedInventory, stackPredicate)
                : List.of();

        // Fused single-pass variant accumulation + container projection with exact displayName-first parity.
        List<ObservedContainerRecord> containers = view.effectiveContainers;
        Map<Object, Object> accumulators = new HashMap<>(
                stackPredicate == null ? Math.max(64, containers.size() * 4) : 64);
        int stacksVisited = 0;

        if (view.carriedVerified) {
            List<ItemStackData> carriedSources = view.carriedCountSources;
            for (int i = 0; i < carriedSources.size(); i++) {
                ItemStackData stack = carriedSources.get(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                stacksVisited++;
                Object vKey = InventoryScopeStore.variantLookupKey(stack);
                Object existing = accumulators.get(vKey);
                if (existing == REJECTED_VARIANT) {
                    continue;
                }
                VariantAccumulator acc;
                if (existing == null) {
                    if (stackPredicate != null && !stackPredicate.test(stack)) {
                        accumulators.put(vKey, REJECTED_VARIANT);
                        continue;
                    }
                    acc = new VariantAccumulator(stack);
                    accumulators.put(vKey, acc);
                } else {
                    acc = (VariantAccumulator) existing;
                }
                acc.carriedSum = safeAdd(acc.carriedSum, stack.count());
            }
        }

        List<ObservedContainerRecord> filteredContainers = new ArrayList<>(
                stackPredicate == null ? containers.size() : Math.min(containers.size(), 32));
        int containersScanned = 0;
        for (int c = 0; c < containers.size(); c++) {
            ObservedContainerRecord container = containers.get(c);
            if (container.status() == EvidenceStatus.UNKNOWN) {
                filteredContainers.add(container);
                continue;
            }
            containersScanned++;
            boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
            Long ts = container.observedAtMs();
            List<ItemStackData> stacks = container.stacks();
            List<ItemStackData> matchedStacks = null;
            for (int i = 0; i < stacks.size(); i++) {
                ItemStackData stack = stacks.get(i);
                if (stack == null) {
                    continue;
                }
                if (stack.isEmpty()) {
                    if (stackPredicate != null && stackPredicate.test(stack)) {
                        if (matchedStacks == null) {
                            matchedStacks = new ArrayList<>(4);
                        }
                        matchedStacks.add(stack);
                    }
                    continue;
                }
                stacksVisited++;
                Object vKey = InventoryScopeStore.variantLookupKey(stack);
                Object existing = accumulators.get(vKey);
                boolean stackMatched;
                if (existing == null) {
                    stackMatched = stackPredicate == null || stackPredicate.test(stack);
                    if (stackMatched) {
                        VariantAccumulator acc = new VariantAccumulator(stack);
                        accumulators.put(vKey, acc);
                        if (isVerified) {
                            acc.verifiedStorageSum = safeAdd(acc.verifiedStorageSum, stack.count());
                        } else {
                            acc.historicalStorageSum = safeAdd(acc.historicalStorageSum, stack.count());
                        }
                        if (ts != null) {
                            acc.latestObservedAtMs = ts;
                        }
                    } else {
                        accumulators.put(vKey, REJECTED_VARIANT);
                    }
                } else if (existing == REJECTED_VARIANT) {
                    stackMatched = stackPredicate.test(stack);
                } else {
                    VariantAccumulator acc = (VariantAccumulator) existing;
                    if (isVerified) {
                        acc.verifiedStorageSum = safeAdd(acc.verifiedStorageSum, stack.count());
                    } else {
                        acc.historicalStorageSum = safeAdd(acc.historicalStorageSum, stack.count());
                    }
                    if (ts != null && (acc.latestObservedAtMs == null || ts > acc.latestObservedAtMs)) {
                        acc.latestObservedAtMs = ts;
                    }
                    stackMatched = stackPredicate == null
                            || acc.displayName.equals(stack.displayName())
                            || stackPredicate.test(stack);
                }
                if (stackPredicate != null && stackMatched) {
                    if (matchedStacks == null) {
                        matchedStacks = new ArrayList<>(4);
                    }
                    matchedStacks.add(stack);
                }
            }
            if (stackPredicate == null) {
                filteredContainers.add(container);
            } else if (matchedStacks != null && !matchedStacks.isEmpty()) {
                filteredContainers.add(new ObservedContainerRecord(
                        container.identity(),
                        container.status(),
                        container.observedAtMs(),
                        List.copyOf(matchedStacks),
                        container.unsupportedReasons(),
                        container.unknownReason()));
            }
        }

        this.lastContainersScannedCount = containersScanned;
        this.lastStacksVisitedCount = stacksVisited;

        boolean hasUnknown = !view.carriedVerified || view.anyUnknownOrIncompleteContainer;
        List<String> unknownList = hasUnknown ? view.allUnknownReasons : List.of();
        List<AggregatedItemCount> filteredTotals = new ArrayList<>(
                stackPredicate == null ? accumulators.size() : Math.min(accumulators.size(), 32));
        for (Object val : accumulators.values()) {
            if (val instanceof VariantAccumulator acc) {
                filteredTotals.add(new AggregatedItemCount(
                        acc.itemId,
                        acc.displayName,
                        acc.componentSignature,
                        acc.componentSensitive,
                        view.carriedVerified ? acc.carriedSum : null,
                        view.anyVerifiedContainer ? acc.verifiedStorageSum : null,
                        view.anyHistoricalContainer ? acc.historicalStorageSum : null,
                        hasUnknown,
                        unknownList,
                        acc.latestObservedAtMs));
            }
        }
        if (filteredTotals.size() > 1) {
            filteredTotals.sort(ITEM_TOTAL_ORDER);
        }
        int itemCap = clampCap(maxItems, HARD_MAX_ITEMS);
        if (filteredTotals.size() > itemCap) {
            filteredTotals = List.copyOf(filteredTotals.subList(0, itemCap));
        }

        if (filteredContainers.size() > 1) {
            filteredContainers.sort(CONTAINER_ORDER);
        }
        int containerCap = clampCap(maxContainers, HARD_MAX_CONTAINERS);
        if (filteredContainers.size() > containerCap) {
            filteredContainers = List.copyOf(filteredContainers.subList(0, containerCap));
        }

        return new InventoryEvidenceSnapshot(
                session.saveId().trim(),
                session.playerUuid().trim(),
                nowMs,
                view.carriedVerified ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.UNKNOWN,
                displayEquipmentAndHands,
                displayCarriedInventory,
                filteredContainers,
                filteredTotals,
                unknownReasons,
                view.unsupportedSystems);
    }

    private static List<ItemStackData> filterStacks(
            List<ItemStackData> stacks, Predicate<ItemStackData> predicate) {
        if (predicate == null || stacks.isEmpty()) {
            return stacks;
        }
        List<ItemStackData> out = null;
        for (int i = 0; i < stacks.size(); i++) {
            ItemStackData stack = stacks.get(i);
            if (stack != null && predicate.test(stack)) {
                if (out == null) {
                    out = new ArrayList<>(4);
                }
                out.add(stack);
            }
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    private static boolean containsReasonToken(List<String> reasons, String token) {
        if (reasons == null || reasons.isEmpty()) {
            return false;
        }
        for (String reason : reasons) {
            if (reason != null && reason.toLowerCase(Locale.ROOT).contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static int clampCap(int requested, int hardMax) {
        if (requested <= 0) {
            return 0;
        }
        return Math.min(requested, hardMax);
    }

    private static int safeAdd(int a, int b) {
        long sum = (long) a + (long) b;
        return (int) Math.min(999_999L, Math.max(0L, sum));
    }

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

    private static final class VariantAccumulator {
        final String itemId;
        final String displayName;
        final String componentSignature;
        final boolean componentSensitive;
        int carriedSum = 0;
        int verifiedStorageSum = 0;
        int historicalStorageSum = 0;
        Long latestObservedAtMs = null;

        VariantAccumulator(ItemStackData prototype) {
            this.itemId = prototype.itemId();
            this.displayName = prototype.displayName();
            this.componentSignature = prototype.componentSignature();
            this.componentSensitive = prototype.isComponentSensitive();
        }

        VariantAccumulator(InventoryScopeStore.StorageVariantSummary sv) {
            this.itemId = sv.itemId();
            this.displayName = sv.displayName();
            this.componentSignature = sv.componentSignature();
            this.componentSensitive = sv.componentSensitive();
            this.verifiedStorageSum = sv.verifiedStorageSum();
            this.historicalStorageSum = sv.historicalStorageSum();
            this.latestObservedAtMs = sv.latestObservedAtMs();
        }
    }

    private record ParsedContextOverrides(
            ObservedContainerRecord liveRecord,
            String liveDetectedUnsupported,
            ObservedContainerRecord targetRecord,
            String targetUnsupportedSys,
            String containerUnsupportedSys,
            boolean mustFallback) {
        static final ParsedContextOverrides NONE =
                new ParsedContextOverrides(null, null, null, null, null, false);
    }

    private record TagTargetSlot(int targetIndex, String normalizedTag, Set<String> members) {}

    private record TargetedQueryContext(
            boolean carriedVerified,
            List<ItemStackData> carriedEquipmentAndHands,
            List<ItemStackData> carriedInventory,
            List<ItemStackData> carriedCountSources,
            List<ObservedContainerRecord> matchingContainers,
            List<ObservedContainerRecord> unknownContainers,
            boolean anyVerifiedContainer,
            boolean anyHistoricalContainer,
            boolean anyUnknownOrIncompleteContainer,
            List<String> allUnknownReasons,
            List<String> unsupportedSystems) {}

    private record EffectiveInventoryView(
            boolean carriedVerified,
            List<ItemStackData> carriedEquipmentAndHands,
            List<ItemStackData> carriedInventory,
            List<ItemStackData> carriedCountSources,
            List<ObservedContainerRecord> effectiveContainers,
            boolean anyVerifiedContainer,
            boolean anyHistoricalContainer,
            boolean anyUnknownOrIncompleteContainer,
            List<String> allUnknownReasons,
            List<String> unsupportedSystems) {}

    private static final class ItemMatcher {
        private record CachedMatch(String displayName, boolean matched) {}
        private record ItemMatchKey(String itemId, String displayName) {}

        final String rawLower;
        final String normalizedSpace;
        final List<String> tokens;
        final boolean exactNamespacedId;
        final boolean namespacePrefix;
        private HashMap<String, CachedMatch> singleNameCache;
        private HashMap<ItemMatchKey, Boolean> multiNameCache;

        private ItemMatcher(
                String rawLower,
                String normalizedSpace,
                List<String> tokens,
                boolean exactNamespacedId,
                boolean namespacePrefix) {
            this.rawLower = rawLower;
            this.normalizedSpace = normalizedSpace;
            this.tokens = tokens;
            this.exactNamespacedId = exactNamespacedId;
            this.namespacePrefix = namespacePrefix;
        }

        static ItemMatcher of(String query) {
            String low = query.trim().toLowerCase(Locale.ROOT);
            int colon = low.indexOf(':');
            boolean colonMode = colon > 0 && !containsWhitespace(low) && !low.startsWith("#");
            boolean isNamespacePrefix = colonMode && colon == low.length() - 1;
            boolean isExactNamespacedId = colonMode && !isNamespacePrefix;
            if (colonMode) {
                return new ItemMatcher(low, "", List.of(), isExactNamespacedId, isNamespacePrefix);
            }
            String norm = normalizeWords(low);
            List<String> toks = splitBySingleSpace(norm);
            return new ItemMatcher(low, norm, toks, false, false);
        }

        boolean matches(String itemId, String displayName) {
            String id = itemId == null ? "" : itemId;
            if (exactNamespacedId) {
                return fastLower(id).equals(rawLower);
            }
            if (namespacePrefix) {
                return fastLower(id).startsWith(rawLower);
            }
            String name = displayName == null ? "" : displayName;
            if (singleNameCache == null) {
                singleNameCache = new HashMap<>(64);
            }
            CachedMatch cached = singleNameCache.get(id);
            if (cached != null) {
                if (cached.displayName.equals(name)) {
                    return cached.matched;
                }
                if (multiNameCache == null) {
                    multiNameCache = new HashMap<>(16);
                }
                ItemMatchKey key = new ItemMatchKey(id, name);
                Boolean multi = multiNameCache.get(key);
                if (multi != null) {
                    return multi;
                }
                boolean computed = computeGeneralMatch(id, name);
                multiNameCache.put(key, computed);
                return computed;
            }
            boolean computed = computeGeneralMatch(id, name);
            singleNameCache.put(id, new CachedMatch(name, computed));
            return computed;
        }

        private boolean computeGeneralMatch(String itemId, String displayName) {
            String idLow = fastLower(itemId);
            String nameLow = fastLower(displayName);
            if (idLow.contains(rawLower) || nameLow.contains(rawLower)) {
                return true;
            }
            String idNorm = normalizeWords(idLow);
            String nameNorm = normalizeWords(nameLow);
            if (!normalizedSpace.isEmpty()
                    && (idNorm.contains(normalizedSpace) || nameNorm.contains(normalizedSpace))) {
                return true;
            }
            int tokenCount = tokens.size();
            if (tokenCount >= 2) {
                for (int i = 0; i < tokenCount; i++) {
                    String tok = tokens.get(i);
                    if (!idNorm.contains(tok) && !nameNorm.contains(tok)) {
                        return false;
                    }
                }
                return true;
            }
            return false;
        }

        private static String fastLower(String text) {
            int len = text.length();
            for (int i = 0; i < len; i++) {
                char c = text.charAt(i);
                if ((c >= 'A' && c <= 'Z') || c > 0x7F) {
                    return text.toLowerCase(Locale.ROOT);
                }
            }
            return text;
        }

        private static boolean containsWhitespace(String text) {
            for (int i = 0; i < text.length(); i++) {
                if (Character.isWhitespace(text.charAt(i))) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isWordSeparator(char c) {
            return c == ' '
                    || c == '_'
                    || c == '-'
                    || c == '/'
                    || c == ':'
                    || c == '.'
                    || c == ','
                    || c == '\''
                    || c == '"'
                    || c == '('
                    || c == ')'
                    || c == '['
                    || c == ']'
                    || c == '{'
                    || c == '}'
                    || c == '\t'
                    || c == '\n'
                    || c == '\r'
                    || c == '\f'
                    || c == '\u000B';
        }

        /**
         * Zero-regex equivalent of {@code Pattern.compile("[\\s_\\-/:.,'\"()\\[\\]{}]+").matcher(text).replaceAll(" ").trim()}.
         */
        private static String normalizeWords(String text) {
            int len = text.length();
            int start = 0;
            while (start < len) {
                char c = text.charAt(start);
                if (c <= ' ' || isWordSeparator(c)) {
                    start++;
                } else {
                    break;
                }
            }
            if (start == len) {
                return "";
            }
            int end = len;
            while (end > start) {
                char c = text.charAt(end - 1);
                if (c <= ' ' || isWordSeparator(c)) {
                    end--;
                } else {
                    break;
                }
            }
            boolean needsRewrite = false;
            boolean prevSpace = false;
            for (int i = start; i < end; i++) {
                char c = text.charAt(i);
                if (isWordSeparator(c)) {
                    if (c != ' ' || prevSpace) {
                        needsRewrite = true;
                        break;
                    }
                    prevSpace = true;
                } else {
                    prevSpace = false;
                }
            }
            if (!needsRewrite) {
                return (start == 0 && end == len) ? text : text.substring(start, end);
            }
            StringBuilder sb = new StringBuilder(end - start);
            boolean inSep = false;
            for (int i = start; i < end; i++) {
                char c = text.charAt(i);
                if (isWordSeparator(c)) {
                    if (!inSep) {
                        sb.append(' ');
                        inSep = true;
                    }
                } else {
                    sb.append(c);
                    inSep = false;
                }
            }
            return sb.toString();
        }

        private static List<String> splitBySingleSpace(String norm) {
            if (norm.isEmpty()) {
                return List.of();
            }
            int firstSpace = norm.indexOf(' ');
            if (firstSpace < 0) {
                return List.of(norm);
            }
            List<String> toks = new ArrayList<>(4);
            int start = 0;
            int idx = firstSpace;
            while (idx >= 0) {
                if (idx > start) {
                    toks.add(norm.substring(start, idx));
                }
                start = idx + 1;
                idx = norm.indexOf(' ', start);
            }
            if (start < norm.length()) {
                toks.add(norm.substring(start));
            }
            return List.copyOf(toks);
        }
    }
}
