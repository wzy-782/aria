package com.aria.companion.protocol;

/**
 * Epistemic classification for every runtime, recipe, inventory, and visibility query in J3.
 * Unknown information must never silently collapse to zero, empty, false, or absent-in-game.
 */
public enum EvidenceStatus {
    /** Verified directly from live current game state or active loaded registries. */
    VERIFIED_CURRENT,
    /** Observed in an earlier interaction (timestamped); not guaranteed to match current live state. */
    HISTORICAL_OBSERVATION,
    /** Partially resolved or bounded/truncated; missing parts are explicitly declared. */
    INCOMPLETE,
    /** Unobservable, unloaded, restricted, or capture failed. */
    UNKNOWN
}
