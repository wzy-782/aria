package com.aria.companion.bridge;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.SessionContext;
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
        return captureSnapshotAsync(session).thenApply(snapshot -> {
            if (snapshot == null) {
                return MainHandCaptureResult.unavailable("snapshot_null");
            }
            HeldItemSnapshot held = (snapshot.equipment == null)
                    ? HeldItemSnapshot.emptyHand()
                    : HeldItemSnapshot.fromSummary(snapshot.equipment.mainHand);
            return new MainHandCaptureResult(
                    held,
                    snapshot.dimension,
                    snapshot.capturedAtMs,
                    snapshot.unknownFields);
        });
    }

    ApplyOutcome applyCompanionActionOnServerThread(SessionContext session, AllowedActionType action, String reason);

    boolean summonOrCallCompanion(SessionContext session);

    void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs);

    boolean isSessionStillCurrent(SessionContext session);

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
