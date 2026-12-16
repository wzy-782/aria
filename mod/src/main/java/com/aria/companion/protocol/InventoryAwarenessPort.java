package com.aria.companion.protocol;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Save-scoped and player-scoped read-only inventory awareness port.
 * Strictly separates carried items, verified accessible storage, historical observations,
 * and unknown/unloaded/restricted containers.
 */
public interface InventoryAwarenessPort {
    void recordContainerObservation(SessionContext session, ObservedContainerRecord observation);

    void invalidateContainerAt(
            String saveId, String playerUuid, String dimension, int x, int y, int z, String reason);

    void markContainerUnloaded(String saveId, String playerUuid, ContainerIdentity identity);

    void recordUnsupportedStorage(
            String saveId, String playerUuid, ContainerIdentity identity, String systemName, String reason);

    void onSessionEnded(SessionContext session);

    Optional<ObservedContainerRecord> inspectContainer(
            SessionContext session,
            ContainerIdentity identity,
            ObservedContainerRecord liveOpenContainerOrNull);

    InventoryEvidenceSnapshot inspectInventory(
            SessionContext session,
            TurnGameContextCapture gameContext,
            String itemFilterOrNull,
            ContainerIdentity containerFilterOrNull,
            int maxContainers,
            int maxItems);

    /**
     * Multi-target stack-projected container inspection used for question-relevant inventory
     * queries (exact item IDs and/or {@code #tag} expansions). Implementations must never expose
     * unrelated container stacks and must never mutate cached storage observations.
     */
    default InventoryEvidenceSnapshot inspectInventoryForItems(
            SessionContext session,
            TurnGameContextCapture gameContext,
            Collection<String> targetItemIdsOrTags,
            Map<String, Set<String>> tagMembers,
            ContainerIdentity containerFilterOrNull,
            int maxContainers,
            int maxItems) {
        if (targetItemIdsOrTags == null || targetItemIdsOrTags.isEmpty()) {
            return inspectInventory(session, gameContext, null, containerFilterOrNull, maxContainers, maxItems);
        }
        String singleFilter = targetItemIdsOrTags.size() == 1 ? targetItemIdsOrTags.iterator().next() : null;
        return inspectInventory(session, gameContext, singleFilter, containerFilterOrNull, maxContainers, maxItems);
    }

    List<AggregatedItemCount> countItems(
            SessionContext session,
            TurnGameContextCapture gameContext,
            Collection<String> targetItemIdsOrTags,
            Map<String, Set<String>> tagMembers);
}
