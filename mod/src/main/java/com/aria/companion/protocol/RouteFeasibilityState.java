package com.aria.companion.protocol;

/**
 * Six-state feasibility breakdown separating recipe existence, material coverage,
 * machine possession, world placement, power/heat availability, and immediate runnability.
 *
 * <p>Safety invariants:
 * <ul>
 *   <li>A {@code PARTIAL} or machine-dependent route can NEVER be promoted to
 *       {@link EvidenceStatus#VERIFIED_CURRENT} {@code readyToRunNowStatus} unless
 *       placement and power/heat are independently verified current.</li>
 *   <li>A single-use consumable bypasses only one craft/step ({@code consumableBypassOnlyOnce}),
 *       never permanent tech-tree completion.</li>
 * </ul>
 */
public record RouteFeasibilityState(
        boolean hasRecipe,
        RecipeSupportLevel recipeSupportLevel,
        EvidenceStatus materialsStatus,
        EvidenceStatus machineHeldStatus,
        EvidenceStatus machinePlacedStatus,
        EvidenceStatus powerAvailableStatus,
        EvidenceStatus readyToRunNowStatus,
        boolean requiresMachineOrFacility,
        boolean requiresPowerOrHeat,
        boolean consumableBypassOnlyOnce) {

    public RouteFeasibilityState {
        recipeSupportLevel = recipeSupportLevel == null ? RecipeSupportLevel.UNSUPPORTED : recipeSupportLevel;
        materialsStatus = materialsStatus == null ? EvidenceStatus.UNKNOWN : materialsStatus;
        machineHeldStatus = machineHeldStatus == null ? EvidenceStatus.UNKNOWN : machineHeldStatus;
        machinePlacedStatus = machinePlacedStatus == null ? EvidenceStatus.UNKNOWN : machinePlacedStatus;
        powerAvailableStatus = powerAvailableStatus == null ? EvidenceStatus.UNKNOWN : powerAvailableStatus;
        EvidenceStatus safeReady = readyToRunNowStatus == null ? EvidenceStatus.UNKNOWN : readyToRunNowStatus;

        if (!hasRecipe && requiresMachineOrFacility) {
            safeReady = EvidenceStatus.UNKNOWN;
        }
        if (recipeSupportLevel == RecipeSupportLevel.UNSUPPORTED && requiresMachineOrFacility) {
            safeReady = EvidenceStatus.UNKNOWN;
        }
        if (recipeSupportLevel == RecipeSupportLevel.PARTIAL && safeReady == EvidenceStatus.VERIFIED_CURRENT) {
            safeReady = EvidenceStatus.INCOMPLETE;
        }
        if (requiresMachineOrFacility
                && machinePlacedStatus != EvidenceStatus.VERIFIED_CURRENT
                && safeReady == EvidenceStatus.VERIFIED_CURRENT) {
            safeReady = machineHeldStatus == EvidenceStatus.VERIFIED_CURRENT
                    ? EvidenceStatus.INCOMPLETE
                    : EvidenceStatus.UNKNOWN;
        }
        if (requiresPowerOrHeat
                && powerAvailableStatus != EvidenceStatus.VERIFIED_CURRENT
                && safeReady == EvidenceStatus.VERIFIED_CURRENT) {
            safeReady = EvidenceStatus.INCOMPLETE;
        }
        if (materialsStatus != EvidenceStatus.VERIFIED_CURRENT
                && safeReady == EvidenceStatus.VERIFIED_CURRENT) {
            safeReady = materialsStatus;
        }
        readyToRunNowStatus = safeReady;
    }

    public static RouteFeasibilityState craftableVerified(boolean consumableBypassOnlyOnce) {
        return new RouteFeasibilityState(
                true,
                RecipeSupportLevel.SUPPORTED,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                false,
                false,
                consumableBypassOnlyOnce);
    }

    public static RouteFeasibilityState equipOrExploreVerified() {
        return new RouteFeasibilityState(
                false,
                RecipeSupportLevel.SUPPORTED,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                false,
                false,
                false);
    }

    public static RouteFeasibilityState machinePartial(
            boolean hasRecipe,
            RecipeSupportLevel supportLevel,
            EvidenceStatus materialsStatus,
            EvidenceStatus machineHeldStatus,
            EvidenceStatus machinePlacedStatus,
            EvidenceStatus powerAvailableStatus,
            boolean requiresPowerOrHeat,
            boolean consumableBypassOnlyOnce) {
        return new RouteFeasibilityState(
                hasRecipe,
                supportLevel,
                materialsStatus,
                machineHeldStatus,
                machinePlacedStatus,
                powerAvailableStatus,
                EvidenceStatus.INCOMPLETE,
                true,
                requiresPowerOrHeat,
                consumableBypassOnlyOnce);
    }
}
