package com.aria.companion.bridge;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.concurrent.CompletableFuture;

/**
 * Port bridging the async HTTP/orchestration layer to the Minecraft server game thread.
 * Allows pure JUnit 5 tests to verify threading, staleness, and action validation without
 * launching a live Minecraft server or client.
 */
public interface GameThreadBridge {
    enum ApplyOutcome {
        APPLIED,
        REJECTED_STALE,
        FAILED_UNAVAILABLE
    }

    void runOnServerThread(Runnable task);

    CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session);

    /**
     * Captures only the player's main-hand item and dimension into a deeply immutable
     * {@link MainHandCaptureResult} on the Minecraft server thread.
     * Defaults to delegating to {@link #captureSnapshotAsync(SessionContext)} for backward compatibility.
     */
    default CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
        if (session == null) {
            return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("session_null"));
        }
        CompletableFuture<AriaProtocolModels.WorldSnapshot> raw = captureSnapshotAsync(session);
        CompletableFuture<MainHandCaptureResult> wrapped = raw.thenApply(snapshot -> {
            if (snapshot == null) {
                return MainHandCaptureResult.unavailable("snapshot_null");
            }
            if (snapshot.equipment == null) {
                return new com.aria.companion.protocol.MainHandCaptureResult(
                        com.aria.companion.protocol.MainHandState.UNKNOWN,
                        HeldItemSnapshot.emptyHand(),
                        snapshot.dimension,
                        snapshot.capturedAtMs,
                        snapshot.unknownFields == null || snapshot.unknownFields.isEmpty()
                                ? java.util.List.of("equipment_unavailable")
                                : snapshot.unknownFields);
            }
            HeldItemSnapshot held = HeldItemSnapshot.fromSummary(snapshot.equipment.mainHand);
            if (!held.empty()) {
                return new MainHandCaptureResult(
                        com.aria.companion.protocol.MainHandState.PRESENT,
                        held,
                        snapshot.dimension,
                        snapshot.capturedAtMs,
                        snapshot.unknownFields);
            }
            boolean hasCaptureUnavailableMarker = snapshot.unknownFields != null && snapshot.unknownFields.stream()
                    .anyMatch(f -> "server_unavailable".equals(f)
                            || "player_offline".equals(f)
                            || "snapshot_null".equals(f)
                            || "main_hand_unavailable".equals(f)
                            || "main_hand_capture_error".equals(f)
                            || "main_hand_capture_failed".equals(f)
                            || "session_stale".equals(f)
                            || "session_null".equals(f));
            com.aria.companion.protocol.MainHandState state = hasCaptureUnavailableMarker
                    ? com.aria.companion.protocol.MainHandState.UNKNOWN
                    : com.aria.companion.protocol.MainHandState.EMPTY;
            return new MainHandCaptureResult(
                    state,
                    HeldItemSnapshot.emptyHand(),
                    snapshot.dimension,
                    snapshot.capturedAtMs,
                    snapshot.unknownFields);
        });
        wrapped.whenComplete((ignored, err) -> {
            if (wrapped.isCancelled()) {
                raw.cancel(true);
            }
        });
        return wrapped;
    }

    /**
     * Captures the player's main-hand item plus J3 inventory/equipment/target/open-container context
     * on the Minecraft server thread into an immutable {@link TurnGameContextCapture}.
     * Defaults to wrapping {@link #captureMainHandAsync(SessionContext)} for backward compatibility.
     */
    default CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
        CompletableFuture<MainHandCaptureResult> raw = captureMainHandAsync(session);
        CompletableFuture<TurnGameContextCapture> wrapped = raw.thenApply(TurnGameContextCapture::fromMainHand);
        wrapped.whenComplete((ignored, err) -> {
            if (wrapped.isCancelled()) {
                raw.cancel(true);
            }
        });
        return wrapped;
    }

    ApplyOutcome applyCompanionActionOnServerThread(SessionContext session, AllowedActionType action, String reason);

    boolean summonOrCallCompanion(SessionContext session);

    void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs);

    boolean isSessionStillCurrent(SessionContext session);

    /**
     * Returns the active companion character for {@code session}.
     * Thread-safe and callable off the server thread; defaults to {@code ARIA} for backward compatibility.
     */
    default com.aria.companion.protocol.PlanningCompanionId activeCompanion(SessionContext session) {
        return com.aria.companion.protocol.PlanningCompanionId.ARIA;
    }

    GameThreadBridge NO_OP = new GameThreadBridge() {
        @Override
        public void runOnServerThread(Runnable task) {
            // No server attached yet.
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            AriaProtocolModels.WorldSnapshot fallback = new AriaProtocolModels.WorldSnapshot();
            fallback.snapshotId = "snap-noop";
            fallback.sessionId = session.sessionId();
            fallback.saveId = session.saveId();
            fallback.playerUuid = session.playerUuid();
            fallback.capturedAtMs = System.currentTimeMillis();
            fallback.unknownFields.add("server_unavailable");
            return CompletableFuture.completedFuture(fallback);
        }

        @Override
        public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session) {
            return CompletableFuture.completedFuture(MainHandCaptureResult.unavailable("server_unavailable"));
        }

        @Override
        public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
            return CompletableFuture.completedFuture(
                    TurnGameContextCapture.fromMainHand(MainHandCaptureResult.unavailable("server_unavailable")));
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            return ApplyOutcome.FAILED_UNAVAILABLE;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return false;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {
            // No server attached.
        }

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return false;
        }
    };
}
