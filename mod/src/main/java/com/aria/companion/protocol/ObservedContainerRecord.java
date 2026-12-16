package com.aria.companion.protocol;

import java.util.List;
import java.util.Objects;

/**
 * Immutable observation snapshot of a physical container.
 * When {@link #status()} is {@link EvidenceStatus#UNKNOWN}, {@code stacks} is empty and
 * {@link #unknownReason()} explains why (e.g., unloaded chunk, unopened loot chest, destroyed).
 */
public record ObservedContainerRecord(
        ContainerIdentity identity,
        EvidenceStatus status,
        Long observedAtMs,
        List<ItemStackData> stacks,
        List<String> unsupportedReasons,
        String unknownReason) {

    public ObservedContainerRecord {
        Objects.requireNonNull(identity, "identity");
        status = status == null ? EvidenceStatus.UNKNOWN : status;
        if (observedAtMs != null && observedAtMs <= 0L) {
            observedAtMs = null;
        }
        if (status == EvidenceStatus.UNKNOWN) {
            stacks = List.of();
        } else {
            stacks = stacks == null ? List.of() : List.copyOf(stacks);
        }
        unsupportedReasons = unsupportedReasons == null ? List.of() : List.copyOf(unsupportedReasons);
        unknownReason = unknownReason == null ? "" : unknownReason.trim();
    }

    public static ObservedContainerRecord verifiedCurrent(
            ContainerIdentity identity, long observedAtMs, List<ItemStackData> stacks) {
        return new ObservedContainerRecord(
                identity,
                EvidenceStatus.VERIFIED_CURRENT,
                observedAtMs > 0L ? observedAtMs : System.currentTimeMillis(),
                stacks,
                List.of(),
                "");
    }

    public static ObservedContainerRecord historical(
            ContainerIdentity identity, long observedAtMs, List<ItemStackData> stacks) {
        return new ObservedContainerRecord(
                identity,
                EvidenceStatus.HISTORICAL_OBSERVATION,
                observedAtMs > 0L ? observedAtMs : System.currentTimeMillis(),
                stacks,
                List.of(),
                "");
    }

    public static ObservedContainerRecord unknown(
            ContainerIdentity identity, Long lastObservedAtMs, String reason, List<String> unsupportedReasons) {
        String safeReason = (reason == null || reason.isBlank()) ? "container_contents_unknown" : reason.trim();
        return new ObservedContainerRecord(
                identity,
                EvidenceStatus.UNKNOWN,
                lastObservedAtMs,
                List.of(),
                unsupportedReasons,
                safeReason);
    }
}
