package com.aria.companion.protocol;

import java.util.List;

/**
 * Save-scoped and player-scoped inventory evidence snapshot strictly separating carried items,
 * currently verified accessible storage, historical observations, and unknown/unsupported storage.
 */
public record InventoryEvidenceSnapshot(
        String saveId,
        String playerUuid,
        long capturedAtMs,
        EvidenceStatus carriedStatus,
        List<ItemStackData> carriedEquipmentAndHands,
        List<ItemStackData> carriedInventory,
        List<ObservedContainerRecord> containers,
        List<AggregatedItemCount> itemTotals,
        List<String> unknownReasons,
        List<String> unsupportedSystems) {

    public InventoryEvidenceSnapshot {
        saveId = saveId == null ? "" : saveId.trim();
        playerUuid = playerUuid == null ? "" : playerUuid.trim();
        capturedAtMs = capturedAtMs <= 0L ? System.currentTimeMillis() : capturedAtMs;
        carriedStatus = carriedStatus == null ? EvidenceStatus.UNKNOWN : carriedStatus;
        carriedEquipmentAndHands = carriedEquipmentAndHands == null ? List.of() : List.copyOf(carriedEquipmentAndHands);
        carriedInventory = carriedInventory == null ? List.of() : List.copyOf(carriedInventory);
        containers = containers == null ? List.of() : List.copyOf(containers);
        itemTotals = itemTotals == null ? List.of() : List.copyOf(itemTotals);
        unknownReasons = unknownReasons == null ? List.of() : List.copyOf(unknownReasons);
        unsupportedSystems = unsupportedSystems == null ? List.of() : List.copyOf(unsupportedSystems);
    }
}
