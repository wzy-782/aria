package com.aria.companion.protocol;

import java.util.Optional;

/**
 * Action port owned by contracts, implemented by MC/Bridge, invoked by UX.
 */
public interface DialogueActionPort {
    String sendMessage(String text, boolean detailRequested);

    /**
     * Sends a player message along with an optional crosshair target pinned at dialogue-open time.
     */
    default String sendMessage(String text, boolean detailRequested, PinnedCrosshairTarget pinnedTarget) {
        return sendMessage(text, detailRequested);
    }

    boolean cancelActiveRequest();

    boolean issueLocalControl(AllowedActionType action);

    void setSilentMode(boolean silent);

    boolean isSilentMode();

    boolean summonOrCallCompanion();

    ConnectionState getConnectionState();

    Optional<SessionContext> getActiveSession();

    default CompanionMood getCurrentMood() {
        return CompanionMood.CALM;
    }

    default Optional<PendingCompanionObservation> getPendingObservation() {
        return Optional.empty();
    }

    default boolean isCompanionBusyInCombat() {
        return false;
    }

    default void setDialogueFocused(boolean focused) {}
}
