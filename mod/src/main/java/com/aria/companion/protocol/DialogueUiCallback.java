package com.aria.companion.protocol;

/**
 * Callback interface owned by contracts, implemented by UX, invoked by MC/Bridge on the client thread.
 */
public interface DialogueUiCallback {
    void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply);

    void onError(String requestId, String errorCode, String userMessage);

    void onPendingChanged(boolean pending, String activeRequestId);

    void onConnectionStateChanged(ConnectionState state, String detail);

    void onOverheadBubble(String speaker, String bubbleText, long durationMs);

    void onSessionChanged(SessionContext newSession);

    default void onAmbientObservation(PendingCompanionObservation observation) {}

    default void onMoodChanged(CompanionMood mood, String reason) {}

    default void onCompanionModeChanged(AllowedActionType mode) {}

    /** Optional live status update (for example active tool-round progress) for an in-flight turn. */
    default void onTurnStatus(String requestId, String statusText) {}
}
