package com.aria.companion.protocol;

import java.util.List;

/**
 * Atomic immutable result captured on the Minecraft server thread for a J1 held-item question.
 */
public record MainHandCaptureResult(
        HeldItemSnapshot mainHandItem,
        String dimension,
        long capturedAtMs,
        List<String> unknownFields) {

    public MainHandCaptureResult {
        mainHandItem = mainHandItem == null ? HeldItemSnapshot.emptyHand() : mainHandItem;
        dimension = (dimension == null || dimension.isBlank()) ? "unknown" : dimension.trim();
        capturedAtMs = capturedAtMs <= 0L ? System.currentTimeMillis() : capturedAtMs;
        unknownFields = unknownFields == null ? List.of() : List.copyOf(unknownFields);
    }

    public static MainHandCaptureResult of(
            HeldItemSnapshot mainHandItem, String dimension, long capturedAtMs) {
        return new MainHandCaptureResult(mainHandItem, dimension, capturedAtMs, List.of());
    }

    public static MainHandCaptureResult unavailable(String reason) {
        List<String> unknowns = (reason == null || reason.isBlank()) ? List.of("capture_unavailable") : List.of(reason.trim());
        return new MainHandCaptureResult(HeldItemSnapshot.emptyHand(), "unknown", System.currentTimeMillis(), unknowns);
    }
}
