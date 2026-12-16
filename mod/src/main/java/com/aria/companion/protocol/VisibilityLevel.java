package com.aria.companion.protocol;

/**
 * Modpack/game information visibility level enforced before constructing model context.
 */
public enum VisibilityLevel {
    /** Explicitly visible to the player (public quests, unlocked advancements, opened storage). */
    PUBLIC,
    /** Restricted or spoiler content (hidden quests, hidden rewards, secret unlocks, unopened loot chests). */
    HIDDEN,
    /** Visibility cannot be determined; treated conservatively (never leaked to LLM). */
    UNKNOWN
}
