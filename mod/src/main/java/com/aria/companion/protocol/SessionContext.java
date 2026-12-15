package com.aria.companion.protocol;

import java.util.Objects;

public record SessionContext(String sessionId, String saveId, String playerUuid) {
    public boolean matches(String otherSessionId, String otherSaveId, String otherPlayerUuid) {
        return Objects.equals(sessionId, otherSessionId)
                && Objects.equals(saveId, otherSaveId)
                && Objects.equals(playerUuid, otherPlayerUuid);
    }
}
