package com.aria.companion.protocol;

import java.util.List;

/**
 * Atomic immutable result captured on the Minecraft server thread for a held-item question.
 * Explicitly distinguishes {@link MainHandState#PRESENT}, {@link MainHandState#EMPTY}, and
 * {@link MainHandState#UNKNOWN} so unavailable captures are never misclassified as confirmed empty.
 */
public record MainHandCaptureResult(
        MainHandState captureState,
        HeldItemSnapshot mainHandItem,
        String dimension,
        long capturedAtMs,
        List<String> unknownFields) {

    public MainHandCaptureResult {
        HeldItemSnapshot safeItem = mainHandItem == null ? HeldItemSnapshot.emptyHand() : mainHandItem;
        MainHandState safeState = captureState;
        if (safeState == null) {
            safeState = safeItem.empty() ? MainHandState.EMPTY : MainHandState.PRESENT;
        } else if (safeState == MainHandState.PRESENT && safeItem.empty()) {
            safeState = MainHandState.EMPTY;
        } else if (safeState != MainHandState.PRESENT) {
            safeItem = HeldItemSnapshot.emptyHand();
        }
        captureState = safeState;
        mainHandItem = safeItem;
        dimension = (dimension == null || dimension.isBlank()) ? "unknown" : dimension.trim();
        capturedAtMs = capturedAtMs <= 0L ? System.currentTimeMillis() : capturedAtMs;
        unknownFields = unknownFields == null ? List.of() : List.copyOf(unknownFields);
    }

    public MainHandCaptureResult(
            HeldItemSnapshot mainHandItem,
            String dimension,
            long capturedAtMs,
            List<String> unknownFields) {
        this(
                (mainHandItem == null || mainHandItem.empty()) ? MainHandState.EMPTY : MainHandState.PRESENT,
                mainHandItem,
                dimension,
                capturedAtMs,
                unknownFields);
    }

    public boolean isPresent() {
        return captureState == MainHandState.PRESENT;
    }

    public boolean isEmptyHand() {
        return captureState == MainHandState.EMPTY;
    }

    public boolean isUnknown() {
        return captureState == MainHandState.UNKNOWN;
    }

    public static MainHandCaptureResult of(
            HeldItemSnapshot mainHandItem, String dimension, long capturedAtMs) {
        HeldItemSnapshot safe = mainHandItem == null ? HeldItemSnapshot.emptyHand() : mainHandItem;
        MainHandState state = safe.empty() ? MainHandState.EMPTY : MainHandState.PRESENT;
        return new MainHandCaptureResult(state, safe, dimension, capturedAtMs, List.of());
    }

    public static MainHandCaptureResult empty(String dimension, long capturedAtMs) {
        return new MainHandCaptureResult(
                MainHandState.EMPTY, HeldItemSnapshot.emptyHand(), dimension, capturedAtMs, List.of());
    }

    public static MainHandCaptureResult unavailable(String reason) {
        List<String> unknowns = (reason == null || reason.isBlank())
                ? List.of("capture_unavailable")
                : List.of(reason.trim());
        return new MainHandCaptureResult(
                MainHandState.UNKNOWN,
                HeldItemSnapshot.emptyHand(),
                "unknown",
                System.currentTimeMillis(),
                unknowns);
    }
}
