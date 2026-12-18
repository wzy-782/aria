package com.aria.companion.game;

import java.util.Locale;
import java.util.Optional;

/**
 * Semantic voice cue categories for companion audio reactions.
 * Each cue maps to per-character registered sound events ({@code aria:voice.<char>.<cue>})
 * and carries its own per-cue cooldown and combat-category flag.
 */
public enum CompanionVoiceCue {
    GREET("greet", 10_000L, false),
    CURIOUS("curious", 10_000L, false),
    CONFIRM("confirm", 10_000L, false),
    ALERT("alert", 10_000L, false),
    WORRIED("worried", 10_000L, false),
    COMBAT_START("combat_start", 12_000L, true),
    COMBAT_DONE("combat_done", 12_000L, true),
    HURT("hurt", 12_000L, true);

    private final String cueKey;
    private final long perCueCooldownMs;
    private final boolean combatCategory;

    CompanionVoiceCue(String cueKey, long perCueCooldownMs, boolean combatCategory) {
        this.cueKey = cueKey;
        this.perCueCooldownMs = perCueCooldownMs;
        this.combatCategory = combatCategory;
    }

    public String cueKey() {
        return this.cueKey;
    }

    public long perCueCooldownMs() {
        return this.perCueCooldownMs;
    }

    public boolean isCombatCategory() {
        return this.combatCategory;
    }

    public static Optional<CompanionVoiceCue> fromKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (CompanionVoiceCue cue : values()) {
            if (cue.cueKey.equals(norm)) {
                return Optional.of(cue);
            }
        }
        return Optional.empty();
    }
}
