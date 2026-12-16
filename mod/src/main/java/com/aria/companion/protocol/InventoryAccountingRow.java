package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Deterministic inventory accounting row preserving J3/J3.1 epistemological guarantees:
 * {@code countedAccessible} MUST stay {@code null} when no verified open container exists,
 * {@code countedHistorical} MUST NEVER be summed with {@code countedCarried} on move without reopen,
 * and {@code UNKNOWN} counts MUST stay {@code null} rather than collapsing to 0.
 */
public record InventoryAccountingRow(
        String itemId,
        String componentSignature,
        Integer countedCarried,
        Integer countedAccessible,
        Integer countedHistorical,
        boolean treatedAsUnknown,
        List<String> unknownReasons) {

    public InventoryAccountingRow {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        componentSignature = (componentSignature == null || componentSignature.isBlank())
                ? "plain"
                : componentSignature.trim();
        if (countedCarried != null && countedCarried < 0) {
            countedCarried = 0;
        }
        if (countedAccessible != null && countedAccessible < 0) {
            countedAccessible = 0;
        }
        if (countedHistorical != null && countedHistorical < 0) {
            countedHistorical = 0;
        }
        unknownReasons = unknownReasons == null ? List.of() : List.copyOf(unknownReasons);
    }

    public static InventoryAccountingRow fromAggregatedCount(
            AggregatedItemCount count, boolean hasOpenVerifiedContainer) {
        Integer accessible = hasOpenVerifiedContainer ? count.verifiedAccessibleStorageCount() : null;
        boolean isUnknown = count.hasUnknownSources() || count.verifiedCarriedCount() == null;
        return new InventoryAccountingRow(
                count.itemId(),
                count.componentSignature(),
                count.verifiedCarriedCount(),
                accessible,
                count.historicalObservedStorageCount(),
                isUnknown,
                count.unknownReasons());
    }
}
