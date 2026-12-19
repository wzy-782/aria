package com.aria.companion.client.dialogue;

import java.util.Locale;
import java.util.UUID;

/**
 * Immutable, pure-Java snapshot of the local player's active companion for the dialogue HUD.
 * Safe to construct and inspect without Minecraft or NeoForge classes.
 */
public record CompanionHudSnapshot(
        boolean present,
        UUID entityUuid,
        String characterId,
        String displayName,
        Float health,
        Float maxHealth,
        String modeId,
        String moodId,
        boolean busyInCombat) {

    private static final String DEFAULT_CHARACTER_ID = "aria";
    private static final String DEFAULT_DISPLAY_NAME = "Aria";

    public CompanionHudSnapshot {
        characterId = normalizeCharacterId(characterId);
        String sanitizedName = OverheadBubbleState.sanitizeSingleLine(displayName);
        displayName = sanitizedName.isBlank() ? DEFAULT_DISPLAY_NAME : sanitizedName;

        if (!present) {
            entityUuid = null;
            health = null;
            maxHealth = null;
            modeId = null;
            moodId = null;
            busyInCombat = false;
        } else {
            if (health != null
                    && maxHealth != null
                    && Float.isFinite(health)
                    && Float.isFinite(maxHealth)
                    && maxHealth > 0.0F) {
                health = Math.max(0.0F, Math.min(health, maxHealth));
            } else {
                health = null;
                maxHealth = null;
            }
            modeId = normalizeOptionalId(modeId);
            moodId = normalizeOptionalId(moodId);
        }
    }

    public static CompanionHudSnapshot absent(String characterId, String displayName) {
        return new CompanionHudSnapshot(false, null, characterId, displayName, null, null, null, null, false);
    }

    public static CompanionHudSnapshot absentDefault() {
        return absent(DEFAULT_CHARACTER_ID, DEFAULT_DISPLAY_NAME);
    }

    public boolean hasHealth() {
        return present && health != null && maxHealth != null;
    }

    static String normalizeCharacterId(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_CHARACTER_ID;
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeOptionalId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
