package com.aria.companion.game;

import com.aria.companion.protocol.AllowedActionType;
import java.util.Locale;

/**
 * Local movement mode of the native Aria companion entity.
 * Wire names match contracts v1.0.0 NearbySummary.companion_mode ("idle", "follow", "stay").
 */
public enum AriaCompanionMode {
    IDLE("idle"),
    FOLLOW("follow"),
    STAY("stay");

    private final String wireName;

    AriaCompanionMode(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static AriaCompanionMode fromWireName(String raw) {
        if (raw == null || raw.isBlank()) {
            return IDLE;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "follow" -> FOLLOW;
            case "stay" -> STAY;
            default -> IDLE;
        };
    }

    public static AriaCompanionMode fromAction(AllowedActionType action, AriaCompanionMode current) {
        if (action == null) {
            return current;
        }
        return switch (action) {
            case FOLLOW -> FOLLOW;
            case STAY -> STAY;
            case LOOK_AT_PLAYER, NONE -> current;
        };
    }
}
