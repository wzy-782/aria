package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Deterministic item-variant count summary strictly separating carried items, currently verified
 * accessible storage, historical observed storage, and unknown/unloaded sources.
 * Count fields remain {@code null} when unknown rather than silently becoming {@code 0}.
 */
public record AggregatedItemCount(
        String itemId,
        String displayName,
        String componentSignature,
        boolean componentSensitive,
        Integer verifiedCarriedCount,
        Integer verifiedAccessibleStorageCount,
        Integer historicalObservedStorageCount,
        boolean hasUnknownSources,
        List<String> unknownReasons,
        Long latestObservedAtMs) {

    public AggregatedItemCount {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? "" : displayName.trim();
        componentSignature = (componentSignature == null || componentSignature.isBlank())
                ? "plain"
                : componentSignature.trim();
        if (verifiedCarriedCount != null && verifiedCarriedCount < 0) {
            verifiedCarriedCount = 0;
        }
        if (verifiedAccessibleStorageCount != null && verifiedAccessibleStorageCount < 0) {
            verifiedAccessibleStorageCount = 0;
        }
        if (historicalObservedStorageCount != null && historicalObservedStorageCount < 0) {
            historicalObservedStorageCount = 0;
        }
        unknownReasons = unknownReasons == null ? List.of() : List.copyOf(unknownReasons);
        if (latestObservedAtMs != null && latestObservedAtMs <= 0L) {
            latestObservedAtMs = null;
        }
    }

    public Integer verifiedTotalAvailableNow() {
        if (verifiedCarriedCount == null && verifiedAccessibleStorageCount == null) {
            return null;
        }
        int carried = verifiedCarriedCount == null ? 0 : verifiedCarriedCount;
        int accessible = verifiedAccessibleStorageCount == null ? 0 : verifiedAccessibleStorageCount;
        return carried + accessible;
    }
}
