package com.aria.companion.protocol;

import java.util.Optional;

public enum AllowedActionType {
    NONE,
    FOLLOW,
    STAY,
    LOOK_AT_PLAYER;

    public static Optional<AllowedActionType> parseSafe(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(AllowedActionType.valueOf(raw.trim().toUpperCase()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
