package com.aria.companion.protocol;

/**
 * Explicit availability state for the player's main-hand item capture on the game thread.
 * Prevents unavailable/failed captures from ever being misrepresented as a confirmed empty hand.
 */
public enum MainHandState {
    /** Main-hand capture succeeded and the player is holding a non-empty item stack. */
    PRESENT,
    /** Main-hand capture succeeded and the player's main hand is confirmed empty. */
    EMPTY,
    /** Main-hand state could not be captured or verified (server/player/session unavailable). */
    UNKNOWN
}
