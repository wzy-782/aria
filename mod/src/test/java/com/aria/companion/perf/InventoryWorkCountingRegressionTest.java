package com.aria.companion.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Deterministic work-counting regression tests for Step 2 Fix #4 ({@code P2a}: O(1) block-coordinate
 * overlap index in {@code InventoryScopeStore}) and Fix #5 ({@code P2b}: inverted item-to-container
 * index, single-pass {@code countItems}, and lazy full-scope projection cache in
 * {@link SaveScopedInventoryService}).
 *
 * <p>Contains ZERO wall-clock assertions; verifies bounded overlap checks, scanned containers,
 * visited stacks, and exact semantic preservation across verified/historical/unknown storage.
 */
class InventoryWorkCountingRegressionTest {

    private static final long FIXED_NOW_MS = 1_765_800_000_000L;
    private static final SessionContext SESSION =
            new SessionContext("perf-inv-sess", "perf-inv-save", "perf-inv-player");

    @Test
    void p2aContainerIngestionAndDoubleChestOverlapUseConstantCoordinateLookups() {
        SaveScopedInventoryService service = new SaveScopedInventoryService(
                () -> FIXED_NOW_MS, new DefaultInformationVisibilityPolicy());
        Object store = PerfReflectionSupport.inventoryScopeStore(service);
        PerfReflectionSupport.invokeZeroArg(store, "resetWorkCountersForTest", "P2a");

        int totalDisjoint = 512;
        for (int i = 0; i < totalDisjoint; i++) {
            int baseX = i * 4;
            ContainerIdentity id = (i % 4 == 0)
                    ? ContainerIdentity.doubleChest(
                            SESSION.saveId(),
                            SESSION.playerUuid(),
                            "minecraft:overworld",
                            baseX, 64, 0,
                            baseX + 1, 64, 0,
                            "minecraft:chest",
                            "Double Chest " + i)
                    : ContainerIdentity.single(
                            SESSION.saveId(),
                            SESSION.playerUuid(),
                            "minecraft:overworld",
                            baseX, 64, 0,
                            "minecraft:chest",
                            "Single Chest " + i);
            service.recordContainerObservation(
                    SESSION,
                    ObservedContainerRecord.historical(
                            id,
                            FIXED_NOW_MS - 1_000L,
                            List.of(plainStack("bench:filler_" + (i % 16), 4))));
        }

        long coordLookups = PerfReflectionSupport.invokeLong(store, "totalOverlapCoordLookups", "P2a");
        long overlapChecks = PerfReflectionSupport.invokeLong(store, "totalOverlapEntryChecks", "P2a");

        assertEquals(
                0L,
                overlapChecks,
                "P2a regression: 512 disjoint containers triggered " + overlapChecks
                        + " overlap entry checks (expected 0 with O(1) coordinate index, not O(C^2) full scan)");
        assertTrue(
                coordLookups <= 2L * totalDisjoint,
                "P2a regression: 512 disjoint containers performed " + coordLookups
                        + " coordinate lookups (expected <= " + (2 * totalDisjoint) + ")");

        // Record two adjacent single chests, then supersede BOTH with one overlapping double chest.
        ContainerIdentity leftSingle = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                5000, 64, 10, "minecraft:chest", "Left Single");
        ContainerIdentity rightSingle = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                5001, 64, 10, "minecraft:chest", "Right Single");
        service.recordContainerObservation(
                SESSION,
                ObservedContainerRecord.historical(
                        leftSingle, FIXED_NOW_MS - 500L, List.of(plainStack("minecraft:iron_ingot", 3))));
        service.recordContainerObservation(
                SESSION,
                ObservedContainerRecord.historical(
                        rightSingle, FIXED_NOW_MS - 400L, List.of(plainStack("minecraft:gold_ingot", 2))));

        PerfReflectionSupport.invokeZeroArg(store, "resetWorkCountersForTest", "P2a");

        ContainerIdentity mergedDouble = ContainerIdentity.doubleChest(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                5000, 64, 10, 5001, 64, 10, "minecraft:chest", "Merged Double");
        service.recordContainerObservation(
                SESSION,
                ObservedContainerRecord.historical(
                        mergedDouble,
                        FIXED_NOW_MS - 100L,
                        List.of(plainStack("minecraft:diamond", 5))));

        long mergeOverlapChecks = PerfReflectionSupport.invokeLong(store, "totalOverlapEntryChecks", "P2a");
        assertTrue(
                mergeOverlapChecks <= 4L,
                "P2a regression: superseding 2 overlapping single chests checked " + mergeOverlapChecks
                        + " entries (expected <= 4, not scanning all 514 containers)");

        // Verify semantic superseding: querying either half resolves to the merged double chest.
        Optional<ObservedContainerRecord> foundByRight = service.inspectContainer(SESSION, rightSingle, null);
        assertTrue(foundByRight.isPresent());
        assertEquals(mergedDouble.canonicalKey(), foundByRight.get().identity().canonicalKey());
        assertEquals("minecraft:diamond", foundByRight.get().stacks().get(0).itemId());

        // Invalidating the secondary coordinate marks the double chest UNKNOWN cleanly.
        service.invalidateContainerAt(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                5001, 64, 10, "block_broken");
        Optional<ObservedContainerRecord> afterInvalidate = service.inspectContainer(SESSION, leftSingle, null);
        assertTrue(afterInvalidate.isPresent());
        assertEquals(EvidenceStatus.UNKNOWN, afterInvalidate.get().status());
        assertEquals("block_broken", afterInvalidate.get().unknownReason());
    }

    @Test
    void p2bInvertedIndexAndProjectionCacheBoundScannedContainersAndPreserveSemantics() {
        SaveScopedInventoryService service = new SaveScopedInventoryService(
                () -> FIXED_NOW_MS, new DefaultInformationVisibilityPolicy());

        // Populate 512 containers (16 stacks each = 8,192 total stacks):
        // - 508 filler containers (no iron_ingot, no diamond, no emerald)
        // - 2 HISTORICAL_OBSERVATION containers with minecraft:iron_ingot
        // - 1 VERIFIED_CURRENT container with minecraft:diamond + minecraft:iron_ingot
        // - 1 UNKNOWN container (unloaded chunk)
        for (int i = 0; i < 508; i++) {
            ContainerIdentity id = ContainerIdentity.single(
                    SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                    i * 3, 64, 0, "minecraft:chest", "Filler " + i);
            List<ItemStackData> stacks = new ArrayList<>(16);
            for (int s = 0; s < 16; s++) {
                stacks.add(plainStack("bench:filler_mat_" + ((i * 16 + s) % 64), 8));
            }
            service.recordContainerObservation(
                    SESSION, ObservedContainerRecord.historical(id, FIXED_NOW_MS - 5_000L, stacks));
        }

        for (int h = 0; h < 2; h++) {
            ContainerIdentity id = ContainerIdentity.single(
                    SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                    2000 + h * 3, 64, 0, "minecraft:chest", "Iron Storage " + h);
            List<ItemStackData> stacks = new ArrayList<>(16);
            stacks.add(plainStack("minecraft:iron_ingot", 10 + h * 5)); // 10 and 15 => 25 historical
            for (int s = 1; s < 16; s++) {
                stacks.add(plainStack("bench:filler_hist_" + s, 4));
            }
            service.recordContainerObservation(
                    SESSION, ObservedContainerRecord.historical(id, FIXED_NOW_MS - 2_000L + h * 100L, stacks));
        }

        ContainerIdentity verifiedChest = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                2100, 64, 0, "minecraft:chest", "Verified Treasure");
        List<ItemStackData> verifiedStacks = new ArrayList<>(16);
        verifiedStacks.add(plainStack("minecraft:diamond", 7));
        verifiedStacks.add(plainStack("minecraft:iron_ingot", 4));
        for (int s = 2; s < 16; s++) {
            verifiedStacks.add(plainStack("bench:filler_ver_" + s, 2));
        }
        service.recordContainerObservation(
                SESSION, ObservedContainerRecord.verifiedCurrent(verifiedChest, FIXED_NOW_MS - 100L, verifiedStacks));

        ContainerIdentity unknownChest = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                2200, 64, 0, "minecraft:chest", "Unloaded Vault");
        service.recordContainerObservation(
                SESSION,
                ObservedContainerRecord.unknown(
                        unknownChest, FIXED_NOW_MS - 10_000L, "chunk_unloaded", List.of()));

        TurnGameContextCapture gameContext = verifiedCarriedContext(
                List.of(plainStack("minecraft:iron_ingot", 2), plainStack("minecraft:stick", 6)));
        Map<String, Set<String>> tagMembers = Map.of(
                "bench:tiny_tag", Set.of("minecraft:diamond", "minecraft:emerald"));

        // 1. Multi-target countItems: only 3 matching containers exist out of 512!
        List<AggregatedItemCount> counts = service.countItems(
                SESSION,
                gameContext,
                List.of("minecraft:iron_ingot", "minecraft:diamond", "#bench:tiny_tag"),
                tagMembers);

        int countContainersScanned = PerfReflectionSupport.invokeInt(service, "lastContainersScannedCount", "P2b");
        int countStacksVisited = PerfReflectionSupport.invokeInt(service, "lastStacksVisitedCount", "P2b");
        assertTrue(
                countContainersScanned <= 3,
                "P2b regression: multi-target countItems scanned " + countContainersScanned
                        + " containers out of 512 (expected <= 3 via inverted item index)");
        assertTrue(
                countStacksVisited <= 52,
                "P2b regression: multi-target countItems visited " + countStacksVisited
                        + " stacks out of 8,192 (expected <= 52)");

        Map<String, AggregatedItemCount> byId = new LinkedHashMap<>();
        for (AggregatedItemCount c : counts) {
            byId.put(c.itemId(), c);
        }
        AggregatedItemCount iron = byId.get("minecraft:iron_ingot");
        assertEquals(2, iron.verifiedCarriedCount());
        assertEquals(4, iron.verifiedAccessibleStorageCount());
        assertEquals(25, iron.historicalObservedStorageCount());
        assertEquals(6, iron.verifiedTotalAvailableNow());
        assertTrue(iron.hasUnknownSources());

        AggregatedItemCount diamond = byId.get("minecraft:diamond");
        assertEquals(0, diamond.verifiedCarriedCount());
        assertEquals(7, diamond.verifiedAccessibleStorageCount());
        assertEquals(0, diamond.historicalObservedStorageCount());
        assertEquals(7, diamond.verifiedTotalAvailableNow());
        assertTrue(diamond.hasUnknownSources());

        AggregatedItemCount tinyTag = byId.get("#bench:tiny_tag");
        assertEquals(0, tinyTag.verifiedCarriedCount());
        assertEquals(7, tinyTag.verifiedAccessibleStorageCount());
        assertEquals(7, tinyTag.verifiedTotalAvailableNow());
        assertTrue(tinyTag.hasUnknownSources());

        // 2. Multi-target inspectInventoryForItems: only 3 matching containers out of 512!
        InventoryEvidenceSnapshot targeted = service.inspectInventoryForItems(
                SESSION,
                gameContext,
                List.of("minecraft:iron_ingot", "#bench:tiny_tag"),
                tagMembers,
                null,
                16,
                32);

        int targetedScanned = PerfReflectionSupport.invokeInt(service, "lastContainersScannedCount", "P2b");
        int targetedVisited = PerfReflectionSupport.invokeInt(service, "lastStacksVisitedCount", "P2b");
        assertTrue(
                targetedScanned <= 3,
                "P2b regression: inspectInventoryForItems scanned " + targetedScanned
                        + " containers out of 512 (expected <= 3)");
        assertTrue(
                targetedVisited <= 52,
                "P2b regression: inspectInventoryForItems visited " + targetedVisited
                        + " stacks out of 8,192 (expected <= 52)");
        long verifiedCount = targeted.containers().stream()
                .filter(c -> c.status() == EvidenceStatus.VERIFIED_CURRENT)
                .count();
        long historicalCount = targeted.containers().stream()
                .filter(c -> c.status() == EvidenceStatus.HISTORICAL_OBSERVATION)
                .count();
        assertEquals(1L, verifiedCount);
        assertEquals(2L, historicalCount);
        assertTrue(targeted.unknownReasons().contains("chunk_unloaded"));

        // 3. Exact-ID filtered inspectInventory: only 1 container has minecraft:diamond!
        InventoryEvidenceSnapshot exactFilter = service.inspectInventory(
                SESSION, gameContext, "minecraft:diamond", null, 16, 32);
        int exactScanned = PerfReflectionSupport.invokeInt(service, "lastContainersScannedCount", "P2b");
        assertTrue(
                exactScanned <= 1,
                "P2b regression: exact-ID inspectInventory scanned " + exactScanned
                        + " containers out of 512 (expected <= 1)");
        List<ObservedContainerRecord> exactVerified = exactFilter.containers().stream()
                .filter(c -> c.status() == EvidenceStatus.VERIFIED_CURRENT)
                .toList();
        assertEquals(1, exactVerified.size());
        assertEquals(verifiedChest.canonicalKey(), exactVerified.get(0).identity().canonicalKey());

        // 4. Repeated full-scope inspectInventory(null): 2nd call hits lazy CachedFullProjection
        //    with ZERO stored containers scanned and ZERO stored stacks visited!
        InventoryEvidenceSnapshot full1 = service.inspectInventory(SESSION, gameContext, null, null, 32, 64);
        InventoryEvidenceSnapshot full2 = service.inspectInventory(SESSION, gameContext, null, null, 32, 64);

        int cacheHitContainers = PerfReflectionSupport.invokeInt(service, "lastContainersScannedCount", "P2b");
        int cacheHitStacks = PerfReflectionSupport.invokeInt(service, "lastStacksVisitedCount", "P2b");
        assertEquals(
                0,
                cacheHitContainers,
                "P2b regression: repeated full inspectInventory scanned " + cacheHitContainers
                        + " stored containers instead of hitting cached full projection (expected 0)");
        // Only the 2 carried stacks in gameContext are visited; all 8,192 stored container stacks are skipped!
        assertTrue(
                cacheHitStacks <= 2,
                "P2b regression: repeated full inspectInventory visited " + cacheHitStacks
                        + " stacks instead of hitting cached full projection (expected <= 2 carried stacks, not 8,192 stored stacks)");
        assertEquals(full1.itemTotals(), full2.itemTotals());
        assertEquals(full1.containers(), full2.containers());
        assertEquals(full1.unknownReasons(), full2.unknownReasons());
        assertFalse(full2.unknownReasons().isEmpty());
    }

    private static ItemStackData plainStack(String itemId, int count) {
        return ItemStackData.of(itemId, itemId, count, 0, 0, List.of(), Map.of());
    }

    private static TurnGameContextCapture verifiedCarriedContext(List<ItemStackData> carried) {
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", FIXED_NOW_MS),
                null,
                List.of(),
                carried,
                EvidenceStatus.VERIFIED_CURRENT,
                "",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                FIXED_NOW_MS,
                "minecraft:overworld",
                List.of());
    }
}
