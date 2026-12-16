package com.aria.companion.protocol;

import java.util.List;
import java.util.Objects;

/**
 * Immutable input passed from MC/Bridge to the native pure-Java AI runtime ({@link NativeTurnRuntimePort}).
 */
public record NativeTurnRequest(
        String requestId,
        SessionContext session,
        String playerMessage,
        boolean detailRequested,
        HeldItemSnapshot mainHandItem,
        long capturedAtMs,
        String dimension,
        List<String> unknownFields) {

    public NativeTurnRequest {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        Objects.requireNonNull(session, "session");
        if (playerMessage == null || playerMessage.isBlank()) {
            throw new IllegalArgumentException("playerMessage must not be blank");
        }
        requestId = requestId.trim();
        playerMessage = playerMessage.trim();
        mainHandItem = mainHandItem == null ? HeldItemSnapshot.emptyHand() : mainHandItem;
        capturedAtMs = capturedAtMs <= 0L ? System.currentTimeMillis() : capturedAtMs;
        dimension = (dimension == null || dimension.isBlank()) ? "unknown" : dimension.trim();
        unknownFields = unknownFields == null ? List.of() : List.copyOf(unknownFields);
    }

    public static NativeTurnRequest fromCapture(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandCaptureResult capture) {
        MainHandCaptureResult safe = capture == null ? MainHandCaptureResult.unavailable("capture_null") : capture;
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                safe.mainHandItem(),
                safe.capturedAtMs(),
                safe.dimension(),
                safe.unknownFields());
    }
}
