package com.aria.companion.protocol;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Pure-Java asynchronous turn runtime port implemented by BE and invoked by MC/Bridge
 * strictly on explicit player messages (never on ordinary background game events).
 */
public interface NativeTurnRuntimePort {
    NativeRuntimeMode mode();

    /**
     * End-to-end per-turn timeout budget in milliseconds covering both game-thread capture and model inference.
     */
    default long defaultTimeoutMs() {
        return 28_000L;
    }

    NativeTurnHandle submitTurn(NativeTurnRequest request);

    boolean cancel(String requestId, String reason);

    /**
     * Reverts side effects recorded for a recently completed turn whose reply was discarded by the
     * caller before delivery (for example, mid-turn separation, companion switch, dimension mismatch,
     * stale session, or supersession). No-op when the turn is unknown or already rolled back.
     */
    default void rollbackTurn(SessionContext session, String requestId) {}

    void onSessionChanged(SessionContext newSessionOrNull);

    void shutdown();

    /**
     * Submits a lightweight, rate-limited event-driven ambient companion reaction request.
     * Implementations must enforce mute, offline/unconfigured, active-turn, cooldown, and hourly caps
     * before issuing any cloud inference request.
     */
    default CompletableFuture<AmbientReactionResult> submitAmbientReaction(AmbientReactionRequest request) {
        return CompletableFuture.completedFuture(
                AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
    }

    /**
     * Stores or replaces the active pending observation anchor for a session so follow-up player questions
     * ("怎么了？你发现了什么？") can continue seamlessly.
     */
    default void recordPendingObservation(SessionContext session, PendingCompanionObservation observation) {}

    /**
     * Peeks at the unexpired pending observation anchor for the given session, if any.
     */
    default Optional<PendingCompanionObservation> peekPendingObservation(SessionContext session) {
        return Optional.empty();
    }

    /**
     * Returns the current tracked mood for the given session, defaulting to {@link CompanionMood#CALM}.
     */
    default CompanionMood currentMood(SessionContext session) {
        return CompanionMood.CALM;
    }

    /**
     * Updates whether silent/mute mode suppresses ambient reactions.
     */
    default void setSilentMode(boolean silent) {}

    /**
     * Returns whether silent/mute mode is currently enabled.
     */
    default boolean isSilentMode() {
        return false;
    }

    /**
     * Registers an optional callback receiving ambient observation and mood-change events.
     * Callbacks may execute off the client thread (on runtime worker/HTTP threads); callers
     * must marshal UI work onto the client thread.
     */
    default void setUiCallback(DialogueUiCallback callback) {}

    /**
     * Registers an optional authoritative source for the active companion per session.
     * When set, overrides the runtime's local last-seen companion tracking and is consulted
     * before persisted planning memory for blank-companion ordinary turns.
     */
    default void setActiveCompanionPort(ActiveCompanionPort port) {}

    /** Returns the opt-in, session-scoped diagnostic turn-trace port (defaults to {@link TurnTracePort#NONE}). */
    default TurnTracePort turnTracePort() {
        return TurnTracePort.NONE;
    }
}
