package com.aria.companion.protocol;

/**
 * Honest classification of how well Aria's local Java engine understands a loaded recipe's mechanics.
 */
public enum RecipeSupportLevel {
    /** Standard crafting/cooking/stonecutting/smithing with extractable item inputs and deterministic output. */
    SUPPORTED,
    /** Some item inputs/outputs are readable, but machine-specific mechanics (energy, fluid, catalyst, etc.) apply. */
    PARTIAL,
    /** Recipe cannot be reliably resolved locally (fluid/gas/chemical/multiblock/dynamic/opaque custom recipe). */
    UNSUPPORTED
}
