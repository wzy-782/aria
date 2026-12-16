package com.aria.companion.protocol;

import java.util.List;

/**
 * Immutable server-thread game-context snapshot captured for a player turn.
 * Separates verified live player state from historical container observations and marks
 * unavailable sections explicitly via {@link EvidenceStatus}.
 */
public record TurnGameContextCapture(
        MainHandCaptureResult mainHand,
        ItemStackData offHandItem,
        List<ItemStackData> equipmentAndAccessories,
        List<ItemStackData> carriedInventory,
        EvidenceStatus carriedStatus,
        String targetKind,
        String targetId,
        String targetDisplayName,
        Integer targetBlockX,
        Integer targetBlockY,
        Integer targetBlockZ,
        ContainerIdentity targetContainerIdentity,
        ObservedContainerRecord openContainerNow,
        long capturedAtMs,
        String dimension,
        List<String> unknownFields) {

    public TurnGameContextCapture {
        mainHand = mainHand == null ? MainHandCaptureResult.unavailable("main_hand_null") : mainHand;
        equipmentAndAccessories = equipmentAndAccessories == null ? List.of() : List.copyOf(equipmentAndAccessories);
        carriedInventory = carriedInventory == null ? List.of() : List.copyOf(carriedInventory);
        carriedStatus = carriedStatus == null ? EvidenceStatus.UNKNOWN : carriedStatus;
        targetKind = (targetKind == null || targetKind.isBlank()) ? "none" : targetKind.trim();
        targetId = targetId == null ? "" : targetId.trim();
        targetDisplayName = targetDisplayName == null ? "" : targetDisplayName.trim();
        capturedAtMs = capturedAtMs <= 0L ? mainHand.capturedAtMs() : capturedAtMs;
        dimension = (dimension == null || dimension.isBlank()) ? mainHand.dimension() : dimension.trim();
        unknownFields = unknownFields == null ? List.of() : List.copyOf(unknownFields);
    }

    public static TurnGameContextCapture fromMainHand(MainHandCaptureResult mainHand) {
        MainHandCaptureResult safe = mainHand == null ? MainHandCaptureResult.unavailable("main_hand_null") : mainHand;
        List<String> unknowns = safe.unknownFields().isEmpty()
                ? List.of("carried_inventory_not_captured")
                : safe.unknownFields();
        return new TurnGameContextCapture(
                safe,
                null,
                List.of(),
                List.of(),
                EvidenceStatus.UNKNOWN,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                safe.capturedAtMs(),
                safe.dimension(),
                unknowns);
    }
}
