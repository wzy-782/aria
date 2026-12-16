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
import java.util.regex.Pattern;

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
    private static final Pattern TOKEN_SPLIT_RE = Pattern.compile("[\\s_\\-/:.,'\"()\\[\\]{}]+");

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
            return missingScopeSnapshot(session, nowMs);
        }

        EffectiveInventoryView view = buildEffectiveView(session, gameContext, containerFilterOrNull, nowMs);
        String rawFilter = itemFilterOrNull == null ? "" : itemFilterOrNull.trim();
        ItemMatcher matcher = rawFilter.isEmpty() ? null : ItemMatcher.of(rawFilter);

        Predicate<ItemStackData> stackPredicate = matcher == null
                ? null
                : stack -> matcher.matches(stack.itemId(), stack.displayName());
        Predicate<AggregatedItemCount> totalPredicate = matcher == null
                ? null
                : count -> matcher.matches(count.itemId(), count.displayName());

        return buildProjectedSnapshot(
                session,
                nowMs,
                view,
                view.allUnknownReasons,
                stackPredicate,
                totalPredicate,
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
            return missingScopeSnapshot(session, nowMs);
        }
        if (targetItemIdsOrTags == null || targetItemIdsOrTags.isEmpty()) {
            return inspectInventory(session, gameContext, null, containerFilterOrNull, maxContainers, maxItems);
        }

        Map<String, Set<String>> normalizedTags = normalizeTagMembersMap(tagMembers);
        Set<String> allowedItemIds = new LinkedHashSet<>();
        Set<String> extraUnknownReasons = new LinkedHashSet<>();

        for (String rawTarget : targetItemIdsOrTags) {
            if (rawTarget == null || rawTarget.isBlank()) {
                continue;
            }
            String trimmed = rawTarget.trim();
            if (isTagTarget(trimmed, normalizedTags)) {
                String normTag = ItemIdentity.normalizeTagId(trimmed);
                Set<String> members = normalizedTags.get(normTag);
                if (members == null) {
                    extraUnknownReasons.add("unresolved_tag:#" + normTag);
                } else {
                    allowedItemIds.addAll(members);
                }
            } else {
                allowedItemIds.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }

        EffectiveInventoryView view = buildEffectiveView(session, gameContext, containerFilterOrNull, nowMs);
        List<String> mergedUnknownReasons;
        if (extraUnknownReasons.isEmpty()) {
            mergedUnknownReasons = view.allUnknownReasons;
        } else {
            Set<String> merged = new LinkedHashSet<>(view.allUnknownReasons);
            merged.addAll(extraUnknownReasons);
            mergedUnknownReasons = List.copyOf(merged);
        }

        Set<String> immutableAllowed = Set.copyOf(allowedItemIds);
        return buildProjectedSnapshot(
                session,
                nowMs,
                view,
                mergedUnknownReasons,
                stack -> immutableAllowed.contains(stack.itemId()),
                count -> immutableAllowed.contains(count.itemId()),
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
            return List.of();
        }
        long nowMs = resolveTimestamp(gameContext);

        Map<String, Set<String>> normalizedTags = normalizeTagMembersMap(tagMembers);
        List<String> uniqueTargets = deduplicateTargets(targetItemIdsOrTags, normalizedTags);
        if (uniqueTargets.isEmpty()) {
            return List.of();
        }

        if (!InventoryContainerSanitizer.isValidScope(session)) {
            List<AggregatedItemCount> missingScopeResults = new ArrayList<>(uniqueTargets.size());
            for (String rawTarget : uniqueTargets) {
                boolean isTag = isTagTarget(rawTarget, normalizedTags);
                String normTag = ItemIdentity.normalizeTagId(rawTarget);
                String outId = isTag ? "#" + normTag : rawTarget.toLowerCase(Locale.ROOT);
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

        EffectiveInventoryView view = buildEffectiveView(session, gameContext, null, nowMs);
        List<AggregatedItemCount> results = new ArrayList<>();

        for (String rawTarget : uniqueTargets) {
            String normTag = ItemIdentity.normalizeTagId(rawTarget);
            if (isTagTarget(rawTarget, normalizedTags)) {
                results.add(buildTagCountRow(normTag, normalizedTags, view));
            } else {
                String normItemId = rawTarget.toLowerCase(Locale.ROOT);
                results.addAll(buildConcreteItemCountRows(normItemId, view));
            }
        }
        return List.copyOf(results);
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

    private List<AggregatedItemCount> accumulateVariants(
            EffectiveInventoryView view, String exactItemIdOrNull) {
        Map<String, VariantAccumulator> accumulators = new LinkedHashMap<>();

        if (view.carriedVerified) {
            for (ItemStackData stack : view.carriedCountSources) {
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (exactItemIdOrNull != null && !exactItemIdOrNull.equals(stack.itemId())) {
                    continue;
                }
                VariantAccumulator acc = accumulators.computeIfAbsent(
                        stack.variantKey(), ignored -> new VariantAccumulator(stack));
                acc.carriedSum = safeAdd(acc.carriedSum, stack.count());
            }
        }

        for (ObservedContainerRecord container : view.effectiveContainers) {
            if (container.status() == EvidenceStatus.UNKNOWN) {
                continue;
            }
            boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
            Long ts = container.observedAtMs();
            for (ItemStackData stack : container.stacks()) {
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (exactItemIdOrNull != null && !exactItemIdOrNull.equals(stack.itemId())) {
                    continue;
                }
                VariantAccumulator acc = accumulators.computeIfAbsent(
                        stack.variantKey(), ignored -> new VariantAccumulator(stack));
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

        boolean hasUnknown = !view.carriedVerified || view.anyUnknownOrIncompleteContainer;
        List<String> unknownList = hasUnknown ? view.allUnknownReasons : List.of();
        List<AggregatedItemCount> out = new ArrayList<>(accumulators.size());
        for (VariantAccumulator acc : accumulators.values()) {
            out.add(new AggregatedItemCount(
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
        return out;
    }

    private AggregatedItemCount buildTagCountRow(
            String normalizedTag,
            Map<String, Set<String>> normalizedTags,
            EffectiveInventoryView view) {
        String tagItemId = "#" + normalizedTag;
        Set<String> members = normalizedTags.get(normalizedTag);
        if (members == null) {
            Set<String> reasons = new LinkedHashSet<>(view.allUnknownReasons);
            reasons.add("unresolved_tag:" + tagItemId);
            return new AggregatedItemCount(
                    tagItemId,
                    tagItemId,
                    "tag",
                    false,
                    null,
                    null,
                    null,
                    true,
                    List.copyOf(reasons),
                    null);
        }

        int carriedSum = 0;
        if (view.carriedVerified) {
            for (ItemStackData stack : view.carriedCountSources) {
                if (stack != null && !stack.isEmpty() && members.contains(stack.itemId())) {
                    carriedSum = safeAdd(carriedSum, stack.count());
                }
            }
        }

        int verifiedSum = 0;
        int historicalSum = 0;
        Long latestObservedAtMs = null;

        for (ObservedContainerRecord container : view.effectiveContainers) {
            if (container.status() == EvidenceStatus.UNKNOWN) {
                continue;
            }
            boolean isVerified = container.status() == EvidenceStatus.VERIFIED_CURRENT;
            boolean containerMatched = false;
            for (ItemStackData stack : container.stacks()) {
                if (stack != null && !stack.isEmpty() && members.contains(stack.itemId())) {
                    containerMatched = true;
                    if (isVerified) {
                        verifiedSum = safeAdd(verifiedSum, stack.count());
                    } else {
                        historicalSum = safeAdd(historicalSum, stack.count());
                    }
                }
            }
            if (containerMatched && container.observedAtMs() != null) {
                long ts = container.observedAtMs();
                if (latestObservedAtMs == null || ts > latestObservedAtMs) {
                    latestObservedAtMs = ts;
                }
            }
        }

        boolean hasUnknown = !view.carriedVerified || view.anyUnknownOrIncompleteContainer;
        return new AggregatedItemCount(
                tagItemId,
                tagItemId,
                "tag",
                false,
                view.carriedVerified ? carriedSum : null,
                view.anyVerifiedContainer ? verifiedSum : null,
                view.anyHistoricalContainer ? historicalSum : null,
                hasUnknown,
                hasUnknown ? view.allUnknownReasons : List.of(),
                latestObservedAtMs);
    }

    private List<AggregatedItemCount> buildConcreteItemCountRows(
            String normItemId, EffectiveInventoryView view) {
        List<AggregatedItemCount> rows = accumulateVariants(view, normItemId);
        if (!rows.isEmpty()) {
            rows.sort(ITEM_TOTAL_ORDER);
            return rows;
        }
        boolean hasUnknown = !view.carriedVerified || view.anyUnknownOrIncompleteContainer;
        return List.of(new AggregatedItemCount(
                normItemId,
                "",
                "plain",
                false,
                view.carriedVerified ? 0 : null,
                view.anyVerifiedContainer ? 0 : null,
                view.anyHistoricalContainer ? 0 : null,
                hasUnknown,
                hasUnknown ? view.allUnknownReasons : List.of(),
                null));
    }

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

    private static Map<String, Set<String>> normalizeTagMembersMap(Map<String, Set<String>> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<String>> out = new LinkedHashMap<>(raw.size());
        for (Map.Entry<String, Set<String>> entry : raw.entrySet()) {
            String normTag = ItemIdentity.normalizeTagId(entry.getKey());
            if (normTag.isEmpty() || entry.getValue() == null) {
                continue;
            }
            Set<String> members = new LinkedHashSet<>();
            Set<String> existing = out.get(normTag);
            if (existing != null) {
                members.addAll(existing);
            }
            for (String m : entry.getValue()) {
                if (m != null && !m.isBlank()) {
                    members.add(m.trim().toLowerCase(Locale.ROOT));
                }
            }
            out.put(normTag, Set.copyOf(members));
        }
        return Map.copyOf(out);
    }

    private static List<String> deduplicateTargets(
            Collection<String> rawTargets, Map<String, Set<String>> normalizedTags) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        for (String target : rawTargets) {
            if (target == null || target.isBlank()) {
                continue;
            }
            String trimmed = target.trim();
            String canonical = isTagTarget(trimmed, normalizedTags)
                    ? "#" + ItemIdentity.normalizeTagId(trimmed)
                    : trimmed.toLowerCase(Locale.ROOT);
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
            Predicate<AggregatedItemCount> totalPredicate,
            int maxContainers,
            int maxItems) {
        List<ItemStackData> displayEquipmentAndHands = view.carriedVerified
                ? filterStacks(view.carriedEquipmentAndHands, stackPredicate)
                : List.of();
        List<ItemStackData> displayCarriedInventory = view.carriedVerified
                ? filterStacks(view.carriedInventory, stackPredicate)
                : List.of();

        List<AggregatedItemCount> allTotals = accumulateVariants(view, null);
        List<AggregatedItemCount> filteredTotals = new ArrayList<>();
        for (AggregatedItemCount count : allTotals) {
            if (totalPredicate == null || totalPredicate.test(count)) {
                filteredTotals.add(count);
            }
        }
        filteredTotals.sort(ITEM_TOTAL_ORDER);
        int itemCap = clampCap(maxItems, HARD_MAX_ITEMS);
        if (filteredTotals.size() > itemCap) {
            filteredTotals = List.copyOf(filteredTotals.subList(0, itemCap));
        }

        List<ObservedContainerRecord> filteredContainers = new ArrayList<>();
        for (ObservedContainerRecord container : view.effectiveContainers) {
            ObservedContainerRecord projected = projectContainer(container, stackPredicate);
            if (projected != null) {
                filteredContainers.add(projected);
            }
        }
        filteredContainers.sort(CONTAINER_ORDER);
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

    private static ObservedContainerRecord projectContainer(
            ObservedContainerRecord container, Predicate<ItemStackData> stackPredicate) {
        if (stackPredicate == null || container.status() == EvidenceStatus.UNKNOWN) {
            return container;
        }
        List<ItemStackData> matchedStacks = filterStacks(container.stacks(), stackPredicate);
        if (matchedStacks.isEmpty()) {
            return null;
        }
        return new ObservedContainerRecord(
                container.identity(),
                container.status(),
                container.observedAtMs(),
                matchedStacks,
                container.unsupportedReasons(),
                container.unknownReason());
    }

    private static List<ItemStackData> filterStacks(
            List<ItemStackData> stacks, Predicate<ItemStackData> predicate) {
        if (predicate == null || stacks.isEmpty()) {
            return stacks;
        }
        List<ItemStackData> out = new ArrayList<>();
        for (ItemStackData stack : stacks) {
            if (stack != null && predicate.test(stack)) {
                out.add(stack);
            }
        }
        return List.copyOf(out);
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
    }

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

    private record ItemMatcher(String rawLower, String normalizedSpace, List<String> tokens) {
        static ItemMatcher of(String query) {
            String low = query.trim().toLowerCase(Locale.ROOT);
            String norm = normalizeWords(low);
            List<String> toks = new ArrayList<>();
            if (!norm.isEmpty()) {
                for (String part : norm.split(" ")) {
                    if (!part.isEmpty()) {
                        toks.add(part);
                    }
                }
            }
            return new ItemMatcher(low, norm, List.copyOf(toks));
        }

        boolean matches(String itemId, String displayName) {
            String idLow = itemId == null ? "" : itemId.toLowerCase(Locale.ROOT);
            String nameLow = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
            int colon = rawLower.indexOf(':');
            if (colon > 0 && !containsWhitespace(rawLower) && !rawLower.startsWith("#")) {
                if (colon == rawLower.length() - 1) {
                    return idLow.startsWith(rawLower);
                }
                return idLow.equals(rawLower);
            }
            if (idLow.contains(rawLower) || nameLow.contains(rawLower)) {
                return true;
            }
            String idNorm = normalizeWords(idLow);
            String nameNorm = normalizeWords(nameLow);
            if (!normalizedSpace.isEmpty()
                    && (idNorm.contains(normalizedSpace) || nameNorm.contains(normalizedSpace))) {
                return true;
            }
            if (tokens.size() >= 2) {
                String combined = idNorm + " " + nameNorm;
                for (String tok : tokens) {
                    if (!combined.contains(tok)) {
                        return false;
                    }
                }
                return true;
            }
            return false;
        }

        private static boolean containsWhitespace(String text) {
            for (int i = 0; i < text.length(); i++) {
                if (Character.isWhitespace(text.charAt(i))) {
                    return true;
                }
            }
            return false;
        }

        private static String normalizeWords(String text) {
            return TOKEN_SPLIT_RE.matcher(text).replaceAll(" ").trim();
        }
    }
}
