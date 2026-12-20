package com.aria.companion.bridge;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.List;
import java.util.Locale;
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

    /**
     * Authoritative companion physical presence result for a session on the server thread.
     */
    record CompanionPresenceResult(
            boolean present,
            String errorCode,
            String userMessage,
            PlanningCompanionId activeCompanion,
            String dimension) {
        public CompanionPresenceResult {
            activeCompanion = activeCompanion == null ? PlanningCompanionId.ARIA : activeCompanion;
            errorCode = errorCode == null ? "" : errorCode;
            userMessage = userMessage == null ? "" : userMessage;
            dimension = dimension == null ? "" : dimension.trim().toLowerCase(Locale.ROOT);
        }

        public CompanionPresenceResult(
                boolean present,
                String errorCode,
                String userMessage,
                PlanningCompanionId activeCompanion) {
            this(present, errorCode, userMessage, activeCompanion, "");
        }

        public static CompanionPresenceResult present(PlanningCompanionId activeCompanion) {
            return present(activeCompanion, "");
        }

        public static CompanionPresenceResult present(PlanningCompanionId activeCompanion, String dimension) {
            PlanningCompanionId safe = activeCompanion == null ? PlanningCompanionId.ARIA : activeCompanion;
            return new CompanionPresenceResult(true, "", "", safe, dimension);
        }

        public static CompanionPresenceResult separated(PlanningCompanionId activeCompanion, String userMessage) {
            PlanningCompanionId safe = activeCompanion == null ? PlanningCompanionId.ARIA : activeCompanion;
            String msg = (userMessage == null || userMessage.isBlank())
                    ? safe.displayName() + " 离得太远了（超过 48 格），暂时听不到你说话。你可以用召唤按键或 /aria summon 把她叫回来。"
                    : userMessage;
            return new CompanionPresenceResult(false, "companion_separated", msg, safe, "");
        }
    }

    /**
     * Unified server-thread pre-dispatch capture bundling presence check, turn context, reconciled
     * pin, and forward-cone fallback entities.
     */
    record TurnServerCaptureResult(
            CompanionPresenceResult presence,
            TurnGameContextCapture turnContext,
            PinnedCrosshairTarget reconciledPinnedTarget,
            List<PerceivedObjectSnapshot> nearbyEntitiesInView) {
        public TurnServerCaptureResult {
            presence = presence == null ? CompanionPresenceResult.present(PlanningCompanionId.ARIA) : presence;
            nearbyEntitiesInView = nearbyEntitiesInView == null ? List.of() : List.copyOf(nearbyEntitiesInView);
        }

        public static TurnServerCaptureResult separated(CompanionPresenceResult presence) {
            return new TurnServerCaptureResult(presence, null, null, List.of());
        }
    }

    /**
     * Checks physical companion presence on the server thread.
     * Defaults to PRESENT for existing in-process headless test doubles without a Minecraft world;
     * production {@code LiveGameThreadBridge} enforces the strict 48-block loaded-chunk same-dimension rule.
     */
    default CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
        return CompanionPresenceResult.present(activeCompanion(session));
    }

    /**
     * Asynchronous presence revalidation on the server thread before async reply/callback delivery.
     * Defaults to immediate completion from {@link #checkCompanionPresenceOnServerThread(SessionContext)}
     * so headless test doubles whose {@code runOnServerThread} is synchronous/queued/no-op never hang.
     */
    default CompletableFuture<CompanionPresenceResult> checkCompanionPresenceAsync(SessionContext session) {
        return CompletableFuture.completedFuture(checkCompanionPresenceOnServerThread(session));
    }

    /**
     * Server-thread pre-dispatch capture for {@code sendMessage(text, detailRequested, pinnedTarget)}.
     * Defaults to chaining {@link #captureTurnContextAsync(SessionContext)} and
     * {@link #checkCompanionPresenceOnServerThread(SessionContext)} for existing test doubles.
     */
    default CompletableFuture<TurnServerCaptureResult> captureTurnContextForSendAsync(
            SessionContext session, PinnedCrosshairTarget rawPinnedTarget) {
        CompletableFuture<TurnGameContextCapture> raw = captureTurnContextAsync(session);
        CompletableFuture<TurnServerCaptureResult> wrapped = raw.thenApply(ctx -> {
            CompanionPresenceResult presence = checkCompanionPresenceOnServerThread(session);
            if (!presence.present()) {
                return TurnServerCaptureResult.separated(presence);
            }
            return new TurnServerCaptureResult(presence, ctx, rawPinnedTarget, List.of());
        });
        wrapped.whenComplete((ignored, err) -> {
            if (wrapped.isCancelled()) {
                raw.cancel(true);
            }
        });
        return wrapped;
    }

    default void setDialogueFocusedOnServerThread(SessionContext session, boolean focused) {
        // Default no-op for headless test doubles without a companion entity.
    }

    default boolean isCompanionBusyInCombat(SessionContext session) {
        return false;
    }

    default void applyCompanionCuesOnServerThread(
            SessionContext session,
            CompanionMood mood,
            boolean moodExplicit,
            CompanionGesture gesture,
            boolean lookAtTarget,
            String targetId,
            boolean hasTargetPos,
            double targetX,
            double targetY,
            double targetZ) {
        // Default no-op for headless test doubles without a companion entity.
    }

    default void applyCompanionCuesOnServerThread(
            SessionContext session,
            CompanionMood mood,
            boolean moodExplicit,
            CompanionGesture gesture,
            boolean lookAtTarget,
            String targetId,
            boolean hasTargetPos,
            double targetX,
            double targetY,
            double targetZ,
            String expectedDimension) {
        applyCompanionCuesOnServerThread(
                session,
                mood,
                moodExplicit,
                gesture,
                lookAtTarget,
                targetId,
                hasTargetPos,
                targetX,
                targetY,
                targetZ);
    }

    default void clearCompanionDialogueCuesOnServerThread(SessionContext session) {
        // Default no-op for headless test doubles without a companion entity.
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
