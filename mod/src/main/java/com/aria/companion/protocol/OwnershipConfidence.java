package com.aria.companion.protocol;

/**
 * Confidence level for attributing a Minecraft object namespace or registry entry to an
 * installed mod.
 */
public enum OwnershipConfidence {
    CONFIRMED,
    INFERRED,
    AMBIGUOUS,
    UNKNOWN
}
