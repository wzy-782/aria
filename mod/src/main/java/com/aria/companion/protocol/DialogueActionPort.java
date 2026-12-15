package com.aria.companion.protocol;

import java.util.Optional;

/**
 * Action port owned by contracts, implemented by MC/Bridge, invoked by UX.
 */
public interface DialogueActionPort {
    String sendMessage(String text, boolean detailRequested);

    boolean cancelActiveRequest();

    boolean issueLocalControl(AllowedActionType action);

    void setSilentMode(boolean silent);

    boolean isSilentMode();

    boolean summonOrCallCompanion();

    ConnectionState getConnectionState();

    Optional<SessionContext> getActiveSession();
}
