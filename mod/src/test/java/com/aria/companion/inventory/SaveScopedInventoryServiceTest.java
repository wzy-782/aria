package com.aria.companion.inventory;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SaveScopedInventoryServiceTest {
    private static final String PLAYER_A = "11111111-2222-3333-4444-555555555555";
    private static final String PLAYER_B = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final SessionContext SAVE_A_P1 = new SessionContext("sess-a1", "save-alpha", PLAYER_A);
    private static final SessionContext SAVE_B_P1 = new SessionContext("sess-b1", "save-beta", PLAYER_A);
    private static final SessionContext SAVE_A_P2 = new SessionContext("sess-a2", "save-alpha", PLAYER_B);

    @Test
    void req01_pureJavaZeroMinecraftOrNetworkImportsAndImmutableOutputs() throws IOException {
        Path inventoryDir = Path.of("src/main/java/com/aria/companion/inventory");
        if (!Files.isDirectory(inventoryDir)) {
            inventoryDir = Path.of("mod/src/main/java/com/aria/companion/inventory");
        }
        assertTrue(Files.isDirectory(inventoryDir), "Expected inventory source directory");

        try (Stream<Path> files = Files.list(inventoryDir)) {
            List<Path> javaFiles = files.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(javaFiles.isEmpty());
            for (Path file : javaFiles) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                for (String line : source.split("\\R")) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("import ")) {
                        assertFalse(trimmed.contains("net.minecraft."), "Forbidden Minecraft import in " + file);
                        assertFalse(trimmed.contains("net.neoforged."), "Forbidden NeoForge import in " + file);
                        assertFalse(trimmed.contains("java.net."), "Forbidden network import in " + file);
                    }
                }
                assertFalse(source.contains("HttpClient"), "Forbidden HttpClient usage in " + file);
                assertFalse(source.contains("java.net.Socket"), "Forbidden Socket usage in " + file);
            }
        }

        // Read-only invariant: returned collections are immutable.
        InventoryAwarenessPort service = new SaveScopedInventoryService();
        TurnGameContextCapture ctx = verifiedContext(
                1000L,
                ItemStackData.of("minecraft:diamond", "钻石", 2, 0, 0, List.of(), Map.of()),
                null,
                List.of(),
                List.of(ItemStackData.of("minecraft:diamond", "钻石", 2, 0, 0, List.of(), Map.of())),
                null);
        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, ctx, null, null, 10, 20);
        assertThrows(UnsupportedOperationException.class, () -> snap.itemTotals().clear());
        assertThrows(UnsupportedOperationException.class, () -> snap.containers().clear());
        assertThrows(UnsupportedOperationException.class, () -> snap.carriedInventory().clear());
    }

    @Test
    void req02_strictSaveAndPlayerIsolationAcrossObservationsInvalidationAndQueries() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity chestSaveA = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 20, "minecraft:chest", "A矿箱");
        ContainerIdentity chestSaveB = ContainerIdentity.single(
                "save-beta", PLAYER_A, "minecraft:overworld", 10, 64, 20, "minecraft:chest", "B矿箱");
        ContainerIdentity chestPlayer2 = ContainerIdentity.single(
                "save-alpha", PLAYER_B, "minecraft:overworld", 10, 64, 20, "minecraft:chest", "P2箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chestSaveA, 1000L, List.of(plainStack("minecraft:diamond", "钻石", 9))));
        service.recordContainerObservation(SAVE_B_P1, ObservedContainerRecord.historical(
                chestSaveB, 2000L, List.of(plainStack("minecraft:emerald", "绿宝石", 12))));
        service.recordContainerObservation(SAVE_A_P2, ObservedContainerRecord.historical(
                chestPlayer2, 3000L, List.of(plainStack("minecraft:gold_ingot", "金锭", 24))));

        // Mismatched session vs observation identity must be rejected cleanly without polluting either scope.
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chestSaveB, 4000L, List.of(plainStack("minecraft:netherite_ingot", "下界合金锭", 5))));

        InventoryEvidenceSnapshot snapA1 = service.inspectInventory(SAVE_A_P1, null, null, null, 10, 20);
        assertEquals(1, snapA1.containers().size());
        assertEquals("A矿箱", snapA1.containers().get(0).identity().label());
        assertEquals(1, snapA1.itemTotals().size());
        assertEquals("minecraft:diamond", snapA1.itemTotals().get(0).itemId());

        InventoryEvidenceSnapshot snapB1 = service.inspectInventory(SAVE_B_P1, null, null, null, 10, 20);
        assertEquals(1, snapB1.containers().size());
        assertEquals("minecraft:emerald", snapB1.itemTotals().get(0).itemId());

        InventoryEvidenceSnapshot snapA2 = service.inspectInventory(SAVE_A_P2, null, null, null, 10, 20);
        assertEquals(1, snapA2.containers().size());
        assertEquals("minecraft:gold_ingot", snapA2.itemTotals().get(0).itemId());

        // Cross-save container filter & inspectContainer must refuse leakage.
        assertTrue(service.inspectContainer(SAVE_A_P1, chestSaveB, null).isEmpty());
        InventoryEvidenceSnapshot crossFilter = service.inspectInventory(SAVE_A_P1, null, null, chestSaveB, 10, 20);
        assertTrue(crossFilter.containers().isEmpty());
        assertTrue(crossFilter.unknownReasons().contains("container_scope_mismatch"));

        // Invalidating in save-alpha/player-A must NOT affect save-beta/player-A or save-alpha/player-B.
        service.invalidateContainerAt("save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 20, "container_destroyed");
        assertEquals(EvidenceStatus.UNKNOWN, service.inspectContainer(SAVE_A_P1, chestSaveA, null).orElseThrow().status());
        assertEquals(12, service.inspectInventory(SAVE_B_P1, null, null, null, 10, 20)
                .itemTotals().get(0).historicalObservedStorageCount());
        assertEquals(24, service.inspectInventory(SAVE_A_P2, null, null, null, 10, 20)
                .itemTotals().get(0).historicalObservedStorageCount());
    }

    @Test
    void req03_aggregatesMultiplePlainStacksAcrossCarriedAndStorage() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity openChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 1, 64, 1, "minecraft:chest", "常用箱");
        ContainerIdentity closedChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 5, 64, 5, "minecraft:barrel", "仓库木桶");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                closedChest,
                1500L,
                List.of(
                        plainStack("minecraft:iron_ingot", "铁锭", 32),
                        plainStack("minecraft:iron_ingot", "铁锭", 16))));

        TurnGameContextCapture ctx = verifiedContext(
                2000L,
                plainStack("minecraft:iron_ingot", "铁锭", 24),
                plainStack("minecraft:iron_ingot", "铁锭", 3),
                List.of(plainStack("minecraft:iron_helmet", "铁头盔", 1)),
                List.of(
                        plainStack("minecraft:iron_ingot", "铁锭", 24),
                        plainStack("minecraft:iron_ingot", "铁锭", 17),
                        plainStack("minecraft:iron_ingot", "铁锭", 5)),
                ObservedContainerRecord.verifiedCurrent(
                        openChest,
                        2000L,
                        List.of(
                                plainStack("minecraft:iron_ingot", "铁锭", 12),
                                plainStack("minecraft:iron_ingot", "铁锭", 8))));

        List<AggregatedItemCount> counts = service.countItems(
                SAVE_A_P1, ctx, List.of("minecraft:iron_ingot"), Map.of());
        assertEquals(1, counts.size());
        AggregatedItemCount iron = counts.get(0);
        // Carried = 24 + 17 + 5 (carriedInventory) + 3 (offHand) = 49 (mainHand not double-counted!)
        assertEquals(49, iron.verifiedCarriedCount());
        assertEquals(20, iron.verifiedAccessibleStorageCount());
        assertEquals(48, iron.historicalObservedStorageCount());
        assertEquals(69, iron.verifiedTotalAvailableNow());
        assertFalse(iron.hasUnknownSources());
        assertEquals(2000L, iron.latestObservedAtMs());
    }

    @Test
    void req04_keepsComponentSensitiveVariantsStrictlyDistinct() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ItemStackData healingPotion = ItemStackData.of(
                "minecraft:potion", "治疗药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        ItemStackData poisonPotion = ItemStackData.of(
                "minecraft:potion", "剧毒药水", 2, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));
        ItemStackData healingPotionCopy = ItemStackData.of(
                "minecraft:potion", "治疗药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));

        ItemStackData sharp3Sword = ItemStackData.of(
                "minecraft:diamond_sword", "钻石剑", 1, 0, 1561,
                List.of("minecraft:sharpness 3", "minecraft:unbreaking 2"), Map.of());
        ItemStackData sharp5Sword = ItemStackData.of(
                "minecraft:diamond_sword", "钻石剑", 1, 0, 1561,
                List.of("minecraft:sharpness 5"), Map.of());
        ItemStackData damagedSword = ItemStackData.of(
                "minecraft:diamond_sword", "钻石剑", 1, 300, 1561, List.of(), Map.of());
        ItemStackData namedSword = ItemStackData.of(
                "minecraft:diamond_sword", "命运之刃", 1, 0, 1561, List.of(),
                Map.of("has_custom_name", true));
        ItemStackData customCompSword = ItemStackData.of(
                "minecraft:diamond_sword", "钻石剑", 1, 0, 1561, List.of(),
                Map.of("custom_component_keys", List.of("apotheosis:affix_data")));
        ItemStackData plainSword = ItemStackData.of(
                "minecraft:diamond_sword", "钻石剑", 1, 0, 1561, List.of(), Map.of());

        TurnGameContextCapture ctx = verifiedContext(
                1000L,
                null,
                null,
                List.of(),
                List.of(
                        healingPotion, healingPotionCopy, poisonPotion,
                        sharp3Sword, sharp5Sword, damagedSword, namedSword, customCompSword, plainSword),
                null);

        List<AggregatedItemCount> potionCounts = service.countItems(
                SAVE_A_P1, ctx, List.of("minecraft:potion"), Map.of());
        assertEquals(2, potionCounts.size());
        AggregatedItemCount healingRow = potionCounts.stream()
                .filter(c -> c.componentSignature().contains("strong_healing"))
                .findFirst().orElseThrow();
        AggregatedItemCount poisonRow = potionCounts.stream()
                .filter(c -> c.componentSignature().contains("poison"))
                .findFirst().orElseThrow();
        assertEquals(2, healingRow.verifiedCarriedCount());
        assertEquals(2, poisonRow.verifiedCarriedCount());
        assertTrue(healingRow.componentSensitive());

        List<AggregatedItemCount> swordCounts = service.countItems(
                SAVE_A_P1, ctx, List.of("minecraft:diamond_sword"), Map.of());
        assertEquals(6, swordCounts.size(), "All 6 sword variants (plain, sharp3, sharp5, damaged, custom name, custom component) must stay distinct");
        assertTrue(swordCounts.stream().anyMatch(c -> !c.componentSensitive() && "plain".equals(c.componentSignature())));
        assertEquals(5L, swordCounts.stream().filter(AggregatedItemCount::componentSensitive).count());
    }

    @Test
    void req05_deduplicatesRepeatedObservationsAndPreservesObservedAtMs() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity chest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 20, 64, 30, "minecraft:chest", "矿石箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest, 1_700_000_001_000L, List.of(plainStack("minecraft:gold_ingot", "金锭", 10))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest, 1_700_000_009_500L, List.of(plainStack("minecraft:gold_ingot", "金锭", 14))));

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, null, null, null, 10, 20);
        assertEquals(1, snap.containers().size());
        assertEquals(1_700_000_009_500L, snap.containers().get(0).observedAtMs());
        assertEquals(1, snap.itemTotals().size());
        assertEquals(14, snap.itemTotals().get(0).historicalObservedStorageCount());
        assertEquals(1_700_000_009_500L, snap.itemTotals().get(0).latestObservedAtMs());
    }

    @Test
    void req06_deduplicatesDoubleChestsFromEitherHalfAndSupersedesOverlappingSingleChests() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity leftSingle = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 20, "minecraft:chest", "左单箱");
        ContainerIdentity rightSingle = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 11, 64, 20, "minecraft:chest", "右单箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                leftSingle, 1000L, List.of(plainStack("minecraft:coal", "煤炭", 16))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                rightSingle, 1100L, List.of(plainStack("minecraft:coal", "煤炭", 16))));

        // Combine into double chest and observe from left half, then from right half.
        ContainerIdentity doubleLeft = ContainerIdentity.doubleChest(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 20, 11, 64, 20, "minecraft:chest", "大箱子");
        ContainerIdentity doubleRight = ContainerIdentity.doubleChest(
                "save-alpha", PLAYER_A, "minecraft:overworld", 11, 64, 20, 10, 64, 20, "minecraft:chest", "大箱子");
        assertEquals(doubleLeft.canonicalKey(), doubleRight.canonicalKey());

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                doubleLeft, 2000L, List.of(plainStack("minecraft:coal", "煤炭", 32))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                doubleRight, 3000L, List.of(plainStack("minecraft:coal", "煤炭", 40))));

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, null, null, null, 10, 20);
        assertEquals(1, snap.containers().size(), "Overlapping single chests and repeated double halves must collapse to 1 container");
        assertEquals(3000L, snap.containers().get(0).observedAtMs());
        assertEquals(40, snap.itemTotals().get(0).historicalObservedStorageCount());

        // Inspecting either single-half coordinate resolves to the double chest.
        assertEquals(doubleLeft.canonicalKey(),
                service.inspectContainer(SAVE_A_P1, rightSingle, null).orElseThrow().identity().canonicalKey());

        // Also verify live open double chest supersedes prior single chests during inspectInventory.
        SaveScopedInventoryService liveOverrideService = new SaveScopedInventoryService();
        liveOverrideService.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                leftSingle, 1000L, List.of(plainStack("minecraft:coal", "煤炭", 10))));
        TurnGameContextCapture liveCtx = verifiedContext(
                2500L, null, null, List.of(), List.of(),
                ObservedContainerRecord.verifiedCurrent(
                        doubleRight, 2500L, List.of(plainStack("minecraft:coal", "煤炭", 22))));
        InventoryEvidenceSnapshot liveSnap = liveOverrideService.inspectInventory(SAVE_A_P1, liveCtx, null, null, 10, 20);
        assertEquals(1, liveSnap.containers().size());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, liveSnap.containers().get(0).status());
        assertEquals(22, liveSnap.itemTotals().get(0).verifiedAccessibleStorageCount());
        assertNull(liveSnap.itemTotals().get(0).historicalObservedStorageCount());
    }

    @Test
    void req07_excludesMainHandDoubleCountAndPlayerCarriedSlotsFromContainerStacks() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity chest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 4, 64, 4, "minecraft:chest", "混合箱");

        // Adversarial container observation attempting to include player-inventory slots inside container stacks.
        ItemStackData leakedSlot1 = ItemStackData.of(
                "minecraft:torch", "火把", 64, 0, 0, List.of(), Map.of("player_inventory", true));
        ItemStackData leakedSlot2 = ItemStackData.of(
                "minecraft:torch", "火把", 32, 0, 0, List.of(), Map.of("slot_source", "player_inventory"));
        ItemStackData realChestStack = plainStack("minecraft:torch", "火把", 10);

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest, 1000L, List.of(realChestStack, leakedSlot1, leakedSlot2)));

        // Per J3 contract: carriedInventory includes all 36 Inventory.items slots (including mainHand hotbar slot).
        TurnGameContextCapture ctx = verifiedContext(
                2000L,
                plainStack("minecraft:torch", "火把", 16),
                plainStack("minecraft:torch", "火把", 8),
                List.of(plainStack("minecraft:diamond_chestplate", "钻石胸甲", 1)),
                List.of(
                        plainStack("minecraft:torch", "火把", 16),
                        plainStack("minecraft:torch", "火把", 32)),
                null);

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, ctx, null, null, 10, 20);
        assertEquals(1, snap.containers().get(0).stacks().size());
        assertEquals(10, snap.containers().get(0).stacks().get(0).count());

        AggregatedItemCount torch = snap.itemTotals().stream()
                .filter(c -> "minecraft:torch".equals(c.itemId()))
                .findFirst().orElseThrow();
        // Carried: 16 + 32 (carriedInventory) + 8 (offHand) = 56; mainHand (16) NOT double-counted.
        assertEquals(56, torch.verifiedCarriedCount());
        assertEquals(10, torch.historicalObservedStorageCount());
        assertNull(torch.verifiedAccessibleStorageCount());
    }

    @Test
    void req08_unknownCarriedStatusRemainsNullAndNeverBecomesZero() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        TurnGameContextCapture unknownCtx = new TurnGameContextCapture(
                MainHandCaptureResult.unavailable("player_offline"),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.UNKNOWN,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                1000L,
                "minecraft:overworld",
                List.of("player_offline"));

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, unknownCtx, null, null, 10, 20);
        assertEquals(EvidenceStatus.UNKNOWN, snap.carriedStatus());
        assertTrue(snap.carriedEquipmentAndHands().isEmpty());
        assertTrue(snap.carriedInventory().isEmpty());
        assertTrue(snap.unknownReasons().contains("carried_inventory_unknown"));
        assertTrue(snap.unknownReasons().contains("player_offline"));

        List<AggregatedItemCount> counts = service.countItems(
                SAVE_A_P1, unknownCtx, List.of("minecraft:diamond"), Map.of());
        assertEquals(1, counts.size());
        AggregatedItemCount diamond = counts.get(0);
        assertNull(diamond.verifiedCarriedCount(), "Unknown carried must NEVER collapse to 0");
        assertNull(diamond.verifiedTotalAvailableNow());
        assertTrue(diamond.hasUnknownSources());
    }

    @Test
    void req09_separatesVerifiedAccessibleFromHistoricalStorageAndSessionEndDowngradesLiveClaims() {
        AtomicLong clock = new AtomicLong(5000L);
        SaveScopedInventoryService service = new SaveScopedInventoryService(clock::get, null);
        ContainerIdentity openNow = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 1, 64, 1, "minecraft:chest", "手边箱");
        ContainerIdentity closedEarlier = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 50, 64, 50, "minecraft:chest", "基地旧箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                closedEarlier, 1000L, List.of(plainStack("minecraft:diamond", "钻石", 10))));
        // Record a container as VERIFIED_CURRENT during the active session.
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.verifiedCurrent(
                openNow, 2000L, List.of(plainStack("minecraft:diamond", "钻石", 6))));

        TurnGameContextCapture ctx = verifiedContext(
                3000L,
                null,
                null,
                List.of(),
                List.of(plainStack("minecraft:diamond", "钻石", 4)),
                null);

        AggregatedItemCount beforeEnd = service.countItems(
                SAVE_A_P1, ctx, List.of("minecraft:diamond"), Map.of()).get(0);
        assertEquals(4, beforeEnd.verifiedCarriedCount());
        assertEquals(6, beforeEnd.verifiedAccessibleStorageCount());
        assertEquals(10, beforeEnd.historicalObservedStorageCount());
        assertEquals(10, beforeEnd.verifiedTotalAvailableNow());

        // Leaving session must downgrade any previously VERIFIED_CURRENT container to HISTORICAL_OBSERVATION.
        service.onSessionEnded(SAVE_A_P1);
        SessionContext rejoinedSameSave = new SessionContext("sess-a1-rejoin", "save-alpha", PLAYER_A);
        AggregatedItemCount afterEnd = service.countItems(
                rejoinedSameSave, ctx, List.of("minecraft:diamond"), Map.of()).get(0);
        assertEquals(4, afterEnd.verifiedCarriedCount());
        assertNull(afterEnd.verifiedAccessibleStorageCount());
        assertEquals(16, afterEnd.historicalObservedStorageCount());
        assertEquals(4, afterEnd.verifiedTotalAvailableNow());
    }

    @Test
    void req10_invalidatesDestroyedOrReplacedContainersAndNeverCountsStaleItems() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity dblChest = ContainerIdentity.doubleChest(
                "save-alpha", PLAYER_A, "minecraft:overworld", 30, 64, 40, 31, 64, 40, "minecraft:chest", "大箱");
        ContainerIdentity unrelatedChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 99, 64, 99, "minecraft:chest", "安全箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                dblChest, 1000L, List.of(plainStack("minecraft:netherite_scrap", "下界合金碎片", 12))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                unrelatedChest, 1000L, List.of(plainStack("minecraft:emerald", "绿宝石", 5))));

        // Break one half of the double chest -> entire double chest snapshot invalidated!
        service.invalidateContainerAt("save-alpha", PLAYER_A, "minecraft:overworld", 31, 64, 40, "container_destroyed");
        // Breaking an unobserved block must not invent a phantom container.
        service.invalidateContainerAt("save-alpha", PLAYER_A, "minecraft:overworld", 0, 64, 0, "container_destroyed");

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, null, null, null, 10, 20);
        assertEquals(2, snap.containers().size());
        ObservedContainerRecord invalidated = service.inspectContainer(SAVE_A_P1, dblChest, null).orElseThrow();
        assertEquals(EvidenceStatus.UNKNOWN, invalidated.status());
        assertTrue(invalidated.stacks().isEmpty());
        assertEquals("container_destroyed", invalidated.unknownReason());

        // Stale netherite scrap must NEVER be counted anywhere; unrelated chest remains intact.
        AggregatedItemCount scrap = service.countItems(
                SAVE_A_P1, null, List.of("minecraft:netherite_scrap"), Map.of()).get(0);
        assertNull(scrap.verifiedCarriedCount());
        assertNull(scrap.verifiedAccessibleStorageCount());
        assertEquals(0, scrap.historicalObservedStorageCount());
        assertTrue(scrap.hasUnknownSources());
        assertTrue(scrap.unknownReasons().contains("container_destroyed"));

        // Re-observing a single replacement chest at (30, 64, 40) supersedes the invalidated tombstone cleanly.
        ContainerIdentity replacement = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 30, 64, 40, "minecraft:barrel", "新木桶");
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                replacement, 2000L, List.of(plainStack("minecraft:netherite_scrap", "下界合金碎片", 2))));
        AggregatedItemCount updated = service.countItems(
                SAVE_A_P1, null, List.of("minecraft:netherite_scrap"), Map.of()).get(0);
        assertEquals(2, updated.historicalObservedStorageCount());
    }

    @Test
    void req11_marksUnloadedContainersUnknownAndNeverTreatsAsEmptyZero() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity farChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 500, 64, 500, "minecraft:chest", "远方箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                farChest, 1000L, List.of(plainStack("minecraft:diamond", "钻石", 20))));
        service.markContainerUnloaded("save-alpha", PLAYER_A, farChest);

        ObservedContainerRecord rec = service.inspectContainer(SAVE_A_P1, farChest, null).orElseThrow();
        assertEquals(EvidenceStatus.UNKNOWN, rec.status());
        assertTrue(rec.stacks().isEmpty());
        assertEquals("chunk_unloaded", rec.unknownReason());
        assertEquals(1000L, rec.observedAtMs());

        TurnGameContextCapture carriedEmptyCtx = verifiedContext(
                2000L, null, null, List.of(), List.of(), null);
        AggregatedItemCount diamond = service.countItems(
                SAVE_A_P1, carriedEmptyCtx, List.of("minecraft:diamond"), Map.of()).get(0);
        assertEquals(0, diamond.verifiedCarriedCount());
        assertNull(diamond.verifiedAccessibleStorageCount());
        assertNull(diamond.historicalObservedStorageCount());
        assertTrue(diamond.hasUnknownSources(), "Unloaded chunk must signal unknown sources rather than confirmed empty");
        assertTrue(diamond.unknownReasons().contains("chunk_unloaded"));
    }

    @Test
    void req12_preventsDuplicationWhenItemsMoveFromObservedChestIntoCarriedInventory() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity chest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 12, 64, 12, "minecraft:chest", "宝石箱");

        // Step 1: Chest observed earlier with 10 diamonds.
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest, 1000L, List.of(plainStack("minecraft:diamond", "钻石", 10))));

        // Step 2: Player opens chest and takes 4 diamonds into carried inventory -> live chest now has 6.
        TurnGameContextCapture openAfterTake = verifiedContext(
                2000L,
                plainStack("minecraft:diamond", "钻石", 4),
                null,
                List.of(),
                List.of(plainStack("minecraft:diamond", "钻石", 4)),
                ObservedContainerRecord.verifiedCurrent(
                        chest, 2000L, List.of(plainStack("minecraft:diamond", "钻石", 6))));

        AggregatedItemCount whileOpen = service.countItems(
                SAVE_A_P1, openAfterTake, List.of("minecraft:diamond"), Map.of()).get(0);
        assertEquals(4, whileOpen.verifiedCarriedCount());
        assertEquals(6, whileOpen.verifiedAccessibleStorageCount());
        assertNull(whileOpen.historicalObservedStorageCount(), "Open chest supersedes prior historical record");
        assertEquals(10, whileOpen.verifiedTotalAvailableNow(), "Total must be 10, never 4+6+10=20");

        // Step 3: Player closes chest -> closed snapshot recorded with 6 remaining diamonds.
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest, 2500L, List.of(plainStack("minecraft:diamond", "钻石", 6))));
        TurnGameContextCapture afterClose = verifiedContext(
                3000L,
                plainStack("minecraft:diamond", "钻石", 4),
                null,
                List.of(),
                List.of(plainStack("minecraft:diamond", "钻石", 4)),
                null);

        AggregatedItemCount afterCloseCount = service.countItems(
                SAVE_A_P1, afterClose, List.of("minecraft:diamond"), Map.of()).get(0);
        assertEquals(4, afterCloseCount.verifiedCarriedCount());
        assertNull(afterCloseCount.verifiedAccessibleStorageCount());
        assertEquals(6, afterCloseCount.historicalObservedStorageCount());
        assertEquals(4, afterCloseCount.verifiedTotalAvailableNow());
    }

    @Test
    void req13_blocksUnopenedHiddenLootAndUnauthorizedContainers() {
        InformationVisibilityPolicy strictPolicy = new InformationVisibilityPolicy() {
            @Override
            public VisibilityLevel classifyProgression(ProgressionEntry entry) {
                return VisibilityLevel.UNKNOWN;
            }

            @Override
            public VisibilityLevel classifyContainerAccess(
                    boolean playerAuthorized, boolean unopenedLootContainer, boolean chunkLoaded, boolean determinable) {
                if (!determinable) {
                    return VisibilityLevel.UNKNOWN;
                }
                if (!playerAuthorized || unopenedLootContainer) {
                    return VisibilityLevel.HIDDEN;
                }
                return chunkLoaded ? VisibilityLevel.PUBLIC : VisibilityLevel.UNKNOWN;
            }

            @Override
            public List<ProgressionEntry> filterVisibleProgression(List<ProgressionEntry> rawEntries) {
                return List.of();
            }

            @Override
            public KnowledgeEvidenceBundle filterForModelContext(KnowledgeEvidenceBundle rawBundle) {
                return rawBundle;
            }
        };

        SaveScopedInventoryService service = new SaveScopedInventoryService(strictPolicy);
        ContainerIdentity lootChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 200, 30, 200,
                "minecraft:chest", "unopened_loot_dungeon_chest");
        ContainerIdentity unauthorizedChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 210, 30, 210,
                "minecraft:chest", "unauthorized_admin_vault");

        // Even if a buggy caller submits VERIFIED_CURRENT with stacks, service enforces UNKNOWN + stacks=[].
        service.recordContainerObservation(SAVE_A_P1, new ObservedContainerRecord(
                lootChest,
                EvidenceStatus.VERIFIED_CURRENT,
                1000L,
                List.of(plainStack("minecraft:enchanted_golden_apple", "附魔金苹果", 3)),
                List.of("unopened_loot_container_restricted"),
                "unopened_loot_container_restricted"));
        service.recordContainerObservation(SAVE_A_P1, new ObservedContainerRecord(
                unauthorizedChest,
                EvidenceStatus.VERIFIED_CURRENT,
                1000L,
                List.of(plainStack("minecraft:bedrock", "基岩", 1)),
                List.of("unauthorized"),
                ""));

        ObservedContainerRecord inspectedLoot = service.inspectContainer(SAVE_A_P1, lootChest, null).orElseThrow();
        assertEquals(EvidenceStatus.UNKNOWN, inspectedLoot.status());
        assertTrue(inspectedLoot.stacks().isEmpty());
        assertEquals("unopened_loot_container_restricted", inspectedLoot.unknownReason());
        assertNull(inspectedLoot.observedAtMs());

        ObservedContainerRecord inspectedUnauth = service.inspectContainer(SAVE_A_P1, unauthorizedChest, null).orElseThrow();
        assertEquals(EvidenceStatus.UNKNOWN, inspectedUnauth.status());
        assertTrue(inspectedUnauth.stacks().isEmpty());

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, null, null, null, 10, 20);
        assertTrue(snap.itemTotals().isEmpty());
        assertTrue(snap.unknownReasons().contains("unopened_loot_container_restricted"));
    }

    @Test
    void req14_documentsAndTracksUnsupportedStorageSystemsWithoutBaseRegionDetection() {
        List<String> documented = SaveScopedInventoryService.documentedUnsupportedStorageSystems();
        assertEquals(3, documented.size());
        assertTrue(documented.stream().anyMatch(s -> s.contains("AE2")));
        assertTrue(documented.stream().anyMatch(s -> s.contains("Refined Storage")));
        assertTrue(documented.stream().anyMatch(s -> s.contains("Ender")));

        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity ae2Terminal = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 40, 64, 40, "ae2:terminal", "ME终端");
        ContainerIdentity rsGrid = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 42, 64, 40, "refinedstorage:grid", "RS网格");
        ContainerIdentity enderNetwork = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 44, 64, 40, "enderstorage:ender_chest", "末影网络");

        service.recordUnsupportedStorage(
                "save-alpha", PLAYER_A, ae2Terminal, "AE2 ME Networks", "digital_network_unsupported");
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.verifiedCurrent(
                rsGrid, 1000L, List.of(plainStack("minecraft:diamond", "钻石", 999))));
        service.recordUnsupportedStorage(
                "save-alpha", PLAYER_A, enderNetwork, "Ender/dimensional mod storage networks", "cross_dim_network");

        InventoryEvidenceSnapshot snap = service.inspectInventory(SAVE_A_P1, null, null, null, 10, 20);
        assertTrue(snap.itemTotals().isEmpty(), "Unsupported storage must never fabricate item totals");
        assertTrue(snap.unsupportedSystems().contains("AE2 ME Networks"));
        assertTrue(snap.unsupportedSystems().contains("Refined Storage Grids"));
        assertTrue(snap.unsupportedSystems().contains("Ender/dimensional mod storage networks"));
        for (ObservedContainerRecord rec : snap.containers()) {
            assertEquals(EvidenceStatus.UNKNOWN, rec.status());
            assertTrue(rec.stacks().isEmpty());
        }
    }

    @Test
    void req15_supportsTagNormalizedCountItemsFilteringBoundsAndConcurrency() throws Exception {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity chest1 = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 1, 64, 1, "minecraft:chest", "木料箱");
        ContainerIdentity chest2 = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 2, 64, 1, "minecraft:chest", "矿石箱");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest1,
                1500L,
                List.of(
                        plainStack("minecraft:oak_planks", "橡木木板", 12),
                        plainStack("minecraft:birch_planks", "白桦木板", 8))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                chest2,
                1800L,
                List.of(plainStack("minecraft:raw_iron", "粗铁", 20))));

        TurnGameContextCapture ctx = verifiedContext(
                2000L,
                plainStack("minecraft:spruce_planks", "云杉木板", 5),
                null,
                List.of(),
                List.of(
                        plainStack("minecraft:spruce_planks", "云杉木板", 5),
                        plainStack("minecraft:raw_iron", "粗铁", 3)),
                null);

        Map<String, Set<String>> tagMembers = Map.of(
                "#Minecraft:Planks",
                Set.of("minecraft:oak_planks", "minecraft:birch_planks", "minecraft:spruce_planks"));

        List<AggregatedItemCount> counts = service.countItems(
                SAVE_A_P1,
                ctx,
                List.of("#minecraft:planks", "minecraft:planks", "minecraft:nether_star", "#aria:unknown_tag"),
                tagMembers);

        // #minecraft:planks and minecraft:planks deduplicate to one combined tag row + nether_star + unknown_tag = 3
        assertEquals(3, counts.size());
        AggregatedItemCount planks = counts.get(0);
        assertEquals("#minecraft:planks", planks.itemId());
        assertEquals("tag", planks.componentSignature());
        assertFalse(planks.componentSensitive());
        assertEquals(5, planks.verifiedCarriedCount());
        assertNull(planks.verifiedAccessibleStorageCount());
        assertEquals(20, planks.historicalObservedStorageCount());
        assertEquals(1500L, planks.latestObservedAtMs());

        AggregatedItemCount netherStar = counts.get(1);
        assertEquals("minecraft:nether_star", netherStar.itemId());
        assertEquals(0, netherStar.verifiedCarriedCount());
        assertEquals(0, netherStar.historicalObservedStorageCount());

        AggregatedItemCount unresolvedTag = counts.get(2);
        assertEquals("#aria:unknown_tag", unresolvedTag.itemId());
        assertNull(unresolvedTag.verifiedCarriedCount());
        assertTrue(unresolvedTag.hasUnknownSources());
        assertTrue(unresolvedTag.unknownReasons().contains("unresolved_tag:#aria:unknown_tag"));

        // Normalized itemFilter ("raw iron" -> "minecraft:raw_iron") & bounded caps
        InventoryEvidenceSnapshot filtered = service.inspectInventory(
                SAVE_A_P1, ctx, "raw iron", null, 1, 1);
        assertEquals(1, filtered.itemTotals().size());
        assertEquals("minecraft:raw_iron", filtered.itemTotals().get(0).itemId());
        assertEquals(1, filtered.containers().size());

        // Concurrency stress check (no ConcurrentModificationException under mixed reads/writes).
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < 20; t++) {
                final int idx = t;
                tasks.add(() -> {
                    ContainerIdentity c = ContainerIdentity.single(
                            "save-alpha", PLAYER_A, "minecraft:overworld", 100 + (idx % 4), 64, 100, "minecraft:chest", "并发箱");
                    service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                            c, 3000L + idx, List.of(plainStack("minecraft:cobblestone", "圆石", 1 + idx))));
                    service.inspectInventory(SAVE_A_P1, ctx, null, null, 10, 20);
                    service.countItems(SAVE_A_P1, ctx, List.of("minecraft:cobblestone"), Map.of());
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void req16_dimensionIsolationTargetContainerVisibilityAndNonVerifiedCarriedCounts() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity overworldChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 20, "minecraft:chest", "主世界箱");
        ContainerIdentity netherChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:the_nether", 10, 64, 20, "minecraft:chest", "下界箱");
        ContainerIdentity doubleChest = ContainerIdentity.doubleChest(
                "save-alpha", PLAYER_A, "minecraft:overworld", 60, 64, 60, 61, 64, 60, "minecraft:chest", "双箱");
        ContainerIdentity doubleRightHalf = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 61, 64, 60, "minecraft:chest", "");

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                overworldChest, 1000L, List.of(plainStack("minecraft:quartz", "石英", 8))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                netherChest, 1000L, List.of(plainStack("minecraft:quartz", "石英", 32))));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                doubleChest, 1000L, List.of(plainStack("minecraft:redstone", "红石", 45))));

        // Invalidate only overworld (10,64,20); nether (10,64,20) must remain intact.
        service.invalidateContainerAt("save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 20, "container_destroyed");
        assertEquals(EvidenceStatus.UNKNOWN, service.inspectContainer(SAVE_A_P1, overworldChest, null).orElseThrow().status());
        assertEquals(32, service.inspectContainer(SAVE_A_P1, netherChest, null).orElseThrow().stacks().get(0).count());

        // Single-half filter in inspectInventory matches the double chest containing that half.
        InventoryEvidenceSnapshot doubleFiltered = service.inspectInventory(
                SAVE_A_P1, null, null, doubleRightHalf, 10, 20);
        assertEquals(1, doubleFiltered.containers().size());
        assertEquals(doubleChest.canonicalKey(), doubleFiltered.containers().get(0).identity().canonicalKey());
        assertEquals(45, doubleFiltered.itemTotals().get(0).historicalObservedStorageCount());

        // Non-VERIFIED_CURRENT carriedStatus (e.g., HISTORICAL_OBSERVATION) must still treat carried as UNKNOWN/null!
        ContainerIdentity targetLoot = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 88, 30, 88, "minecraft:chest", "地牢箱");
        TurnGameContextCapture historicalCarriedCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 2000L),
                null,
                List.of(),
                List.of(plainStack("minecraft:diamond", "钻石", 99)),
                EvidenceStatus.HISTORICAL_OBSERVATION,
                "block",
                "ae2:terminal",
                "ME Terminal",
                88, 30, 88,
                targetLoot,
                null,
                2000L,
                "minecraft:overworld",
                List.of("unopened_loot_container_restricted"));

        InventoryEvidenceSnapshot snap = service.inspectInventory(
                SAVE_A_P1, historicalCarriedCtx, null, null, 10, 20);
        assertEquals(EvidenceStatus.UNKNOWN, snap.carriedStatus());
        assertTrue(snap.carriedInventory().isEmpty(), "Non-VERIFIED_CURRENT carried inventory must not be exposed");
        assertTrue(snap.unsupportedSystems().contains("AE2 ME Networks"));
        assertTrue(snap.unknownReasons().contains("carried_inventory_unknown"));
        assertTrue(snap.unknownReasons().contains("unopened_loot_container_restricted"));
    }

    @Test
    void normalPlayerAuthorizedChestRemainsAccessibleWithDefaultVisibilityPolicy() {
        SaveScopedInventoryService service =
                new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        ContainerIdentity normalChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Chest");
        ContainerIdentity lootChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 20, 64, 20, "minecraft:chest", "Loot");

        ObservedContainerRecord openNormal = ObservedContainerRecord.verifiedCurrent(
                normalChest,
                5000L,
                List.of(plainStack("minecraft:iron_ingot", "Iron Ingot", 42)));
        service.recordContainerObservation(SAVE_A_P1, openNormal);
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.unknown(
                lootChest, null, "unopened_loot_container_restricted", List.of()));

        ObservedContainerRecord inspectedNormal = service.inspectContainer(SAVE_A_P1, normalChest, openNormal).orElseThrow();
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, inspectedNormal.status());
        assertEquals(1, inspectedNormal.stacks().size());
        assertEquals(42, inspectedNormal.stacks().get(0).count());

        ObservedContainerRecord inspectedLoot = service.inspectContainer(SAVE_A_P1, lootChest, null).orElseThrow();
        assertEquals(EvidenceStatus.UNKNOWN, inspectedLoot.status());
        assertTrue(inspectedLoot.stacks().isEmpty());
        assertEquals("unopened_loot_container_restricted", inspectedLoot.unknownReason());
    }

    @Test
    void p2_001_inspectInventoryProjectsMixedContainerToMatchingStacksWithoutMutatingCache() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity mixedChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Mixed Base Chest");
        ItemStackData ironStack = plainStack("minecraft:iron_ingot", "Iron Ingot", 32);
        ItemStackData diamondStack = plainStack("minecraft:diamond", "Diamond", 12);
        ItemStackData secretBook = ItemStackData.of(
                "minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(), Map.of("has_custom_name", true));
        ItemStackData moddedStack = plainStack("create:brass_ingot", "Brass Ingot", 16);

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                mixedChest, 4200L, List.of(ironStack, diamondStack, secretBook, moddedStack)));

        TurnGameContextCapture ctx = verifiedContext(5000L, null, null, List.of(), List.of(), null);
        InventoryEvidenceSnapshot filtered = service.inspectInventory(
                SAVE_A_P1, ctx, "minecraft:iron_ingot", null, 16, 10);

        assertEquals(1, filtered.containers().size());
        ObservedContainerRecord returnedContainer = filtered.containers().get(0);
        assertEquals(
                1,
                returnedContainer.stacks().size(),
                () -> "P2-001 expected stack-level projection retaining only minecraft:iron_ingot, but got: "
                        + returnedContainer.stacks());
        assertEquals("minecraft:iron_ingot", returnedContainer.stacks().get(0).itemId());
        assertEquals(32, returnedContainer.stacks().get(0).count());
        assertFalse(returnedContainer.stacks().stream().anyMatch(s ->
                "minecraft:diamond".equals(s.itemId())
                        || "Secret Diary".equals(s.displayName())
                        || "create:brass_ingot".equals(s.itemId())));
        assertEquals(mixedChest.canonicalKey(), returnedContainer.identity().canonicalKey());
        assertEquals(EvidenceStatus.HISTORICAL_OBSERVATION, returnedContainer.status());
        assertEquals(4200L, returnedContainer.observedAtMs());

        // Cached snapshot inside InventoryScopeStore must stay completely unmutated for CHEST_CONTENTS queries.
        InventoryEvidenceSnapshot full = service.inspectInventory(SAVE_A_P1, ctx, null, null, 16, 10);
        assertEquals(1, full.containers().size());
        assertEquals(4, full.containers().get(0).stacks().size());
    }

    @Test
    void p2_001_inspectInventoryForItemsProjectsExactAndTagTargetsWithoutMutatingCache() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity mixedChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Mixed Base Chest");
        ItemStackData ironStack = plainStack("minecraft:iron_ingot", "Iron Ingot", 32);
        ItemStackData diamondStack = plainStack("minecraft:diamond", "Diamond", 12);
        ItemStackData secretBook = ItemStackData.of(
                "minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(), Map.of("has_custom_name", true));
        ItemStackData moddedStack = plainStack("create:brass_ingot", "Brass Ingot", 16);

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                mixedChest, 4200L, List.of(ironStack, diamondStack, secretBook, moddedStack)));

        TurnGameContextCapture ctx = verifiedContext(5000L, null, null, List.of(), List.of(), null);
        InventoryEvidenceSnapshot projected = service.inspectInventoryForItems(
                SAVE_A_P1,
                ctx,
                List.of("minecraft:iron_ingot", "#c:gems"),
                Map.of("c:gems", Set.of("minecraft:diamond")),
                null,
                16,
                10);

        assertEquals(1, projected.containers().size());
        ObservedContainerRecord returnedContainer = projected.containers().get(0);
        assertEquals(
                2,
                returnedContainer.stacks().size(),
                () -> "P2-001 expected multi-target stack projection retaining only iron_ingot + #c:gems (diamond), but got: "
                        + returnedContainer.stacks());
        assertTrue(returnedContainer.stacks().stream().anyMatch(s -> "minecraft:iron_ingot".equals(s.itemId())));
        assertTrue(returnedContainer.stacks().stream().anyMatch(s -> "minecraft:diamond".equals(s.itemId())));
        assertFalse(returnedContainer.stacks().stream().anyMatch(s ->
                "Secret Diary".equals(s.displayName()) || "create:brass_ingot".equals(s.itemId())));
        assertEquals(2, projected.itemTotals().size());

        InventoryEvidenceSnapshot full = service.inspectInventory(SAVE_A_P1, ctx, null, null, 16, 10);
        assertEquals(4, full.containers().get(0).stacks().size());
    }

    @Test
    void p2_001_projectsLiveHistoricalMultipleStacksUnknownAndComponentVariantsPreservingTotals() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity liveChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Live Mixed Chest");
        ContainerIdentity histChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 20, 64, 20, "minecraft:barrel", "Historical Chest");
        ContainerIdentity unloadedChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 500, 64, 500, "minecraft:chest", "Far Chest");

        ItemStackData healingPotion = ItemStackData.of(
                "minecraft:potion", "Healing Potion", 2, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        ItemStackData poisonPotion = ItemStackData.of(
                "minecraft:potion", "Poison Potion", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));
        ItemStackData decoyNamedIronBook = ItemStackData.of(
                "minecraft:written_book", "Iron Ingot", 1, 0, 0, List.of(), Map.of("has_custom_name", true));
        ItemStackData secretBook = ItemStackData.of(
                "minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(), Map.of("has_custom_name", true));

        ObservedContainerRecord liveOpen = ObservedContainerRecord.verifiedCurrent(
                liveChest,
                5000L,
                List.of(
                        plainStack("minecraft:iron_ingot", "Iron Ingot", 16),
                        plainStack("minecraft:iron_ingot", "Iron Ingot", 16),
                        plainStack("minecraft:diamond", "Diamond", 12),
                        decoyNamedIronBook,
                        secretBook,
                        plainStack("create:brass_ingot", "Brass Ingot", 8),
                        healingPotion,
                        poisonPotion));

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                histChest,
                3100L,
                List.of(
                        plainStack("minecraft:iron_ingot", "Iron Ingot", 10),
                        plainStack("minecraft:diamond", "Diamond", 7),
                        secretBook)));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                unloadedChest,
                1200L,
                List.of(plainStack("minecraft:gold_ingot", "Gold Ingot", 64))));
        service.markContainerUnloaded("save-alpha", PLAYER_A, unloadedChest);

        TurnGameContextCapture ctx = verifiedContext(
                5000L,
                plainStack("minecraft:iron_ingot", "Iron Ingot", 4),
                null,
                List.of(plainStack("minecraft:diamond_helmet", "Diamond Helmet", 1)),
                List.of(
                        plainStack("minecraft:iron_ingot", "Iron Ingot", 4),
                        secretBook),
                liveOpen);

        InventoryEvidenceSnapshot ironSnap = service.inspectInventory(
                SAVE_A_P1, ctx, "minecraft:iron_ingot", null, 16, 10);
        assertEquals(3, ironSnap.containers().size());

        ObservedContainerRecord projLive = ironSnap.containers().get(0);
        assertEquals(liveChest.canonicalKey(), projLive.identity().canonicalKey());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, projLive.status());
        assertEquals(5000L, projLive.observedAtMs());
        assertEquals(2, projLive.stacks().size(), "Both matching iron_ingot stacks must be preserved");
        assertTrue(projLive.stacks().stream().allMatch(s -> "minecraft:iron_ingot".equals(s.itemId())));

        ObservedContainerRecord projHist = ironSnap.containers().get(1);
        assertEquals(histChest.canonicalKey(), projHist.identity().canonicalKey());
        assertEquals(EvidenceStatus.HISTORICAL_OBSERVATION, projHist.status());
        assertEquals(3100L, projHist.observedAtMs());
        assertEquals(1, projHist.stacks().size());
        assertEquals(10, projHist.stacks().get(0).count());

        ObservedContainerRecord projUnknown = ironSnap.containers().get(2);
        assertEquals(unloadedChest.canonicalKey(), projUnknown.identity().canonicalKey());
        assertEquals(EvidenceStatus.UNKNOWN, projUnknown.status());
        assertEquals(1200L, projUnknown.observedAtMs());
        assertEquals("chunk_unloaded", projUnknown.unknownReason());
        assertTrue(projUnknown.stacks().isEmpty());

        // Carried lists must also exclude unrelated Secret Diary / Diamond Helmet.
        assertEquals(1, ironSnap.carriedEquipmentAndHands().size());
        assertEquals("minecraft:iron_ingot", ironSnap.carriedEquipmentAndHands().get(0).itemId());
        assertEquals(1, ironSnap.carriedInventory().size());
        assertEquals("minecraft:iron_ingot", ironSnap.carriedInventory().get(0).itemId());

        assertEquals(1, ironSnap.itemTotals().size());
        AggregatedItemCount ironTotal = ironSnap.itemTotals().get(0);
        assertEquals(4, ironTotal.verifiedCarriedCount());
        assertEquals(32, ironTotal.verifiedAccessibleStorageCount());
        assertEquals(10, ironTotal.historicalObservedStorageCount());
        assertTrue(ironTotal.hasUnknownSources());

        // Component-sensitive projection preserves both potion variants cleanly.
        InventoryEvidenceSnapshot potionSnap = service.inspectInventoryForItems(
                SAVE_A_P1, ctx, List.of("minecraft:potion"), Map.of(), null, 16, 10);
        assertEquals(2, potionSnap.containers().size()); // live + unknown (historical chest has no potions)
        ObservedContainerRecord potionLive = potionSnap.containers().get(0);
        assertEquals(2, potionLive.stacks().size());
        assertTrue(potionLive.stacks().stream().allMatch(s -> "minecraft:potion".equals(s.itemId())));
        assertEquals(2, potionSnap.itemTotals().size());
        assertTrue(potionSnap.itemTotals().stream().allMatch(AggregatedItemCount::componentSensitive));

        // Subsequent CHEST_CONTENTS query must still see all original stacks unmutated.
        InventoryEvidenceSnapshot full = service.inspectInventory(SAVE_A_P1, ctx, null, null, 16, 10);
        assertEquals(8, full.containers().get(0).stacks().size());
        assertEquals(3, full.containers().get(1).stacks().size());
        assertTrue(full.containers().get(2).stacks().isEmpty());
    }

    @Test
    void p2_001_inspectInventoryForItemsHandlesNullEmptyEmptyTagUnresolvedTagAndDoubleChestFilter() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity dblChest = ContainerIdentity.doubleChest(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 10, 11, 64, 10, "minecraft:chest", "Base Double");
        ContainerIdentity rightHalfFilter = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 11, 64, 10, "minecraft:chest", "");
        ContainerIdentity otherChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 30, 64, 30, "minecraft:chest", "Other Chest");

        ItemStackData secretBook = ItemStackData.of(
                "minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(), Map.of("has_custom_name", true));

        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                dblChest, 1500L, List.of(plainStack("minecraft:iron_ingot", "Iron Ingot", 24), secretBook)));
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(
                otherChest, 1600L, List.of(plainStack("minecraft:iron_ingot", "Iron Ingot", 9))));

        TurnGameContextCapture ctx = verifiedContext(2000L, null, null, List.of(), List.of(), null);

        // Container filter with single-half identity narrows to the matching double chest and projects only iron_ingot.
        InventoryEvidenceSnapshot doubleProjected = service.inspectInventoryForItems(
                SAVE_A_P1, ctx, List.of("minecraft:iron_ingot"), Map.of(), rightHalfFilter, 16, 10);
        assertEquals(1, doubleProjected.containers().size());
        assertEquals(dblChest.canonicalKey(), doubleProjected.containers().get(0).identity().canonicalKey());
        assertEquals(1, doubleProjected.containers().get(0).stacks().size());
        assertEquals(24, doubleProjected.containers().get(0).stacks().get(0).count());

        // Verified empty tag must leak zero stacks and NOT report unresolved_tag.
        InventoryEvidenceSnapshot emptyTagSnap = service.inspectInventoryForItems(
                SAVE_A_P1, ctx, List.of("#test:empty_tag"), Map.of("test:empty_tag", Set.of()), null, 16, 10);
        assertTrue(emptyTagSnap.containers().isEmpty());
        assertTrue(emptyTagSnap.itemTotals().isEmpty());
        assertFalse(emptyTagSnap.unknownReasons().stream().anyMatch(r -> r.contains("unresolved_tag")));

        // Missing/unresolved tag must leak zero stacks AND surface unresolved_tag:#test:missing_tag.
        InventoryEvidenceSnapshot unresolvedTagSnap = service.inspectInventoryForItems(
                SAVE_A_P1, ctx, List.of("#test:missing_tag"), Map.of(), null, 16, 10);
        assertTrue(unresolvedTagSnap.containers().isEmpty());
        assertTrue(unresolvedTagSnap.itemTotals().isEmpty());
        assertTrue(unresolvedTagSnap.unknownReasons().contains("unresolved_tag:#test:missing_tag"));

        // Empty targets list delegates to unfiltered bounded inspectInventory.
        InventoryEvidenceSnapshot unfiltered = service.inspectInventoryForItems(
                SAVE_A_P1, ctx, List.of(), Map.of(), null, 16, 10);
        assertEquals(2, unfiltered.containers().size());
        assertEquals(2, unfiltered.containers().get(1).stacks().size());
    }

    @Test
    void p1_002_countsSyntheticLargeTags65_129_256_1000TailItemsAndEmptyVsUnresolvedTags() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        int[] sizes = {65, 129, 256, 1000};
        Map<String, Set<String>> tagMembers = new HashMap<>();
        List<ItemStackData> carriedStacks = new ArrayList<>();
        List<ItemStackData> openStacks = new ArrayList<>();
        List<ItemStackData> histStacks = new ArrayList<>();
        List<String> tagTargets = new ArrayList<>();

        for (int size : sizes) {
            String tagKey = "test:tag_" + size;
            Set<String> members = new LinkedHashSet<>(size);
            for (int i = 1; i <= size; i++) {
                members.add("test:item_" + size + "_" + i);
            }
            tagMembers.put(tagKey, Set.copyOf(members));
            tagTargets.add("#" + tagKey);

            String tailItemId = "test:item_" + size + "_" + size;
            carriedStacks.add(plainStack(tailItemId, "Tail " + size, 2));
            openStacks.add(plainStack(tailItemId, "Tail " + size, 3));
            histStacks.add(plainStack(tailItemId, "Tail " + size, 5));
        }

        // Verified empty tag vs explicit null value in map vs omitted tag key.
        tagMembers.put("test:empty_tag", Set.of());
        tagMembers.put("test:null_tag", null);
        tagTargets.add("#test:empty_tag");
        tagTargets.add("#test:null_tag");
        tagTargets.add("#test:missing_tag");

        ItemStackData secretBook = ItemStackData.of(
                "minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(), Map.of("has_custom_name", true));
        openStacks.add(secretBook);
        histStacks.add(plainStack("minecraft:diamond", "Diamond", 12));
        histStacks.add(secretBook);

        ContainerIdentity openChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Open Tag Chest");
        ContainerIdentity histChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 12, 64, 10, "minecraft:chest", "Hist Tag Chest");
        service.recordContainerObservation(SAVE_A_P1, ObservedContainerRecord.historical(histChest, 1000L, histStacks));

        TurnGameContextCapture ctx = verifiedContext(
                2000L,
                null,
                null,
                List.of(),
                carriedStacks,
                ObservedContainerRecord.verifiedCurrent(openChest, 2000L, openStacks));

        List<AggregatedItemCount> counts = service.countItems(SAVE_A_P1, ctx, tagTargets, tagMembers);
        assertEquals(7, counts.size());

        for (int idx = 0; idx < sizes.length; idx++) {
            int size = sizes[idx];
            AggregatedItemCount row = counts.get(idx);
            assertEquals("#test:tag_" + size, row.itemId());
            assertEquals("tag", row.componentSignature());
            assertEquals(2, row.verifiedCarriedCount(), "Missed tail item #" + size + " in carried");
            assertEquals(3, row.verifiedAccessibleStorageCount(), "Missed tail item #" + size + " in open chest");
            assertEquals(5, row.historicalObservedStorageCount(), "Missed tail item #" + size + " in hist chest");
            assertEquals(5, row.verifiedTotalAvailableNow());
            assertFalse(row.hasUnknownSources());
        }

        // Resolved empty tag Set.of() -> verified 0, NOT unresolved_tag.
        AggregatedItemCount emptyRow = counts.get(4);
        assertEquals("#test:empty_tag", emptyRow.itemId());
        assertEquals(0, emptyRow.verifiedCarriedCount());
        assertEquals(0, emptyRow.verifiedAccessibleStorageCount());
        assertEquals(0, emptyRow.historicalObservedStorageCount());
        assertFalse(emptyRow.hasUnknownSources());
        assertFalse(emptyRow.unknownReasons().stream().anyMatch(r -> r.contains("unresolved_tag")));

        // Null tag value -> UNKNOWN with unresolved_tag:#test:null_tag.
        AggregatedItemCount nullRow = counts.get(5);
        assertEquals("#test:null_tag", nullRow.itemId());
        assertNull(nullRow.verifiedCarriedCount());
        assertNull(nullRow.verifiedAccessibleStorageCount());
        assertNull(nullRow.historicalObservedStorageCount());
        assertTrue(nullRow.hasUnknownSources());
        assertTrue(nullRow.unknownReasons().contains("unresolved_tag:#test:null_tag"));

        // Missing tag key -> UNKNOWN with unresolved_tag:#test:missing_tag.
        AggregatedItemCount missingRow = counts.get(6);
        assertEquals("#test:missing_tag", missingRow.itemId());
        assertNull(missingRow.verifiedCarriedCount());
        assertTrue(missingRow.hasUnknownSources());
        assertTrue(missingRow.unknownReasons().contains("unresolved_tag:#test:missing_tag"));

        // P2-001 + P1-002 combined: inspectInventoryForItems with 1000-member tag finds tail #1000 & strips unrelated stacks.
        InventoryEvidenceSnapshot projected1000 = service.inspectInventoryForItems(
                SAVE_A_P1, ctx, List.of("#test:tag_1000"), tagMembers, null, 16, 10);
        assertEquals(2, projected1000.containers().size());
        for (ObservedContainerRecord c : projected1000.containers()) {
            assertEquals(1, c.stacks().size());
            assertEquals("test:item_1000_1000", c.stacks().get(0).itemId());
        }
        assertEquals(1, projected1000.carriedInventory().size());
        assertEquals("test:item_1000_1000", projected1000.carriedInventory().get(0).itemId());
    }

    @Test
    void p2_1_fastFullInspectStorageVariantOrderPrefersPlainOverComponentSensitiveOnTie() {
        SaveScopedInventoryService service = new SaveScopedInventoryService();
        ContainerIdentity armoryChest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 60, 64, 60, "minecraft:chest", "武器箱");

        ItemStackData enchantedSword = ItemStackData.of(
                "minecraft:diamond_sword",
                "钻石剑",
                1,
                0,
                1561,
                List.of("minecraft:sharpness 5"),
                Map.of());
        ItemStackData plainSword = ItemStackData.of(
                "minecraft:diamond_sword",
                "钻石剑",
                1,
                0,
                1561,
                List.of(),
                Map.of());

        // Place enchanted variant first to guarantee ordering comes from STORAGE_VARIANT_ORDER, not insertion order.
        service.recordContainerObservation(
                SAVE_A_P1,
                ObservedContainerRecord.historical(armoryChest, 1000L, List.of(enchantedSword, plainSword)));

        TurnGameContextCapture emptyCarriedCtx = verifiedContext(2000L, null, null, List.of(), List.of(), null);

        // maxItems = 1 triggers tryFastFullInspect and takes the top-ranked variant from STORAGE_VARIANT_ORDER.
        InventoryEvidenceSnapshot snap1 = service.inspectInventory(SAVE_A_P1, emptyCarriedCtx, null, null, 64, 1);
        assertEquals(1, snap1.itemTotals().size());
        AggregatedItemCount topRow = snap1.itemTotals().get(0);
        assertEquals("minecraft:diamond_sword", topRow.itemId());
        assertFalse(
                topRow.componentSensitive(),
                "P2-1 regression: STORAGE_VARIANT_ORDER must place plain variant before component-sensitive variant on tie");
        assertEquals("plain", topRow.componentSignature());
        assertEquals(1, topRow.historicalObservedStorageCount());

        // Second call hits cached full projection (0 containers scanned) and keeps identical plain-first tie-breaking.
        InventoryEvidenceSnapshot snap2 = service.inspectInventory(SAVE_A_P1, emptyCarriedCtx, null, null, 64, 1);
        assertEquals(0, service.lastContainersScannedCount());
        assertEquals(1, snap2.itemTotals().size());
        assertEquals("plain", snap2.itemTotals().get(0).componentSignature());
        assertFalse(snap2.itemTotals().get(0).componentSensitive());
    }

    @Test
    void p3_1_onSessionEndedClearsContainersWithUnsupportedReasonsWithoutLeakingKeys() throws Exception {
        AtomicLong clock = new AtomicLong(5000L);
        SaveScopedInventoryService service = new SaveScopedInventoryService(clock::get, null);
        ContainerIdentity chest = ContainerIdentity.single(
                "save-alpha", PLAYER_A, "minecraft:overworld", 70, 64, 70, "minecraft:chest", "混合储物箱");

        // Record a VERIFIED_CURRENT container carrying a benign non-empty unsupportedReasons list.
        ObservedContainerRecord verifiedWithBenignReason = new ObservedContainerRecord(
                chest,
                EvidenceStatus.VERIFIED_CURRENT,
                3000L,
                List.of(plainStack("minecraft:iron_ingot", "铁锭", 8)),
                List.of("partial_auxiliary_fluid_slot_ignored"),
                "");
        service.recordContainerObservation(SAVE_A_P1, verifiedWithBenignReason);

        ObservedContainerRecord storedBeforeEnd = service.inspectContainer(SAVE_A_P1, chest, null).orElseThrow();
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, storedBeforeEnd.status());
        assertEquals(List.of("partial_auxiliary_fluid_slot_ignored"), storedBeforeEnd.unsupportedReasons());
        assertEquals(
                Set.of(chest.canonicalKey()),
                inspectContainersWithUnsupportedReasons(service, SAVE_A_P1),
                "Precondition: verified container with benign unsupportedReasons should be tracked");

        // Session end downgrades VERIFIED_CURRENT -> HISTORICAL_OBSERVATION (clearing unsupportedReasons)
        // and MUST also remove the key from containersWithUnsupportedReasons.
        service.onSessionEnded(SAVE_A_P1);

        ObservedContainerRecord storedAfterEnd = service.inspectContainer(SAVE_A_P1, chest, null).orElseThrow();
        assertEquals(EvidenceStatus.HISTORICAL_OBSERVATION, storedAfterEnd.status());
        assertTrue(storedAfterEnd.unsupportedReasons().isEmpty());
        assertTrue(
                inspectContainersWithUnsupportedReasons(service, SAVE_A_P1).isEmpty(),
                "P3-1 regression: onSessionEnded leaked key in containersWithUnsupportedReasons");

        // Invalidating and overwriting the container afterwards must leave containersWithUnsupportedReasons empty.
        service.invalidateContainerAt("save-alpha", PLAYER_A, "minecraft:overworld", 70, 64, 70, "container_destroyed");
        assertTrue(inspectContainersWithUnsupportedReasons(service, SAVE_A_P1).isEmpty());

        service.recordContainerObservation(
                SAVE_A_P1,
                ObservedContainerRecord.historical(
                        chest, 6000L, List.of(plainStack("minecraft:iron_ingot", "铁锭", 4))));
        assertTrue(
                inspectContainersWithUnsupportedReasons(service, SAVE_A_P1).isEmpty(),
                "P3-1 regression: containersWithUnsupportedReasons must remain empty after overwrite");
    }

    @SuppressWarnings("unchecked")
    private static Set<String> inspectContainersWithUnsupportedReasons(
            SaveScopedInventoryService service, SessionContext session) throws Exception {
        Field storeField = SaveScopedInventoryService.class.getDeclaredField("store");
        storeField.setAccessible(true);
        Object store = storeField.get(service);

        Field scopesField = store.getClass().getDeclaredField("scopes");
        scopesField.setAccessible(true);
        Map<?, ?> scopes = (Map<?, ?>) scopesField.get(store);

        for (Map.Entry<?, ?> entry : scopes.entrySet()) {
            Object key = entry.getKey();
            Field saveIdField = key.getClass().getDeclaredField("saveId");
            Field playerUuidField = key.getClass().getDeclaredField("playerUuid");
            saveIdField.setAccessible(true);
            playerUuidField.setAccessible(true);
            if (session.saveId().equals(saveIdField.get(key))
                    && session.playerUuid().equals(playerUuidField.get(key))) {
                Object state = entry.getValue();
                Field unsupField = state.getClass().getDeclaredField("containersWithUnsupportedReasons");
                unsupField.setAccessible(true);
                return Set.copyOf((Set<String>) unsupField.get(state));
            }
        }
        return Set.of();
    }

    private static ItemStackData plainStack(String itemId, String displayName, int count) {
        return ItemStackData.of(itemId, displayName, count, 0, 0, List.of(), Map.of());
    }

    private static TurnGameContextCapture verifiedContext(
            long capturedAtMs,
            ItemStackData mainHandOrNull,
            ItemStackData offHandOrNull,
            List<ItemStackData> equipmentAndAccessories,
            List<ItemStackData> carriedInventory,
            ObservedContainerRecord openContainerNowOrNull) {
        MainHandCaptureResult mainHand = mainHandOrNull == null
                ? MainHandCaptureResult.empty("minecraft:overworld", capturedAtMs)
                : MainHandCaptureResult.of(
                        HeldItemSnapshot.of(
                                mainHandOrNull.itemId(),
                                mainHandOrNull.displayName(),
                                mainHandOrNull.count(),
                                mainHandOrNull.damage(),
                                mainHandOrNull.maxDamage(),
                                mainHandOrNull.enchantments(),
                                mainHandOrNull.components()),
                        "minecraft:overworld",
                        capturedAtMs);
        return new TurnGameContextCapture(
                mainHand,
                offHandOrNull,
                equipmentAndAccessories,
                carriedInventory,
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                openContainerNowOrNull,
                capturedAtMs,
                "minecraft:overworld",
                List.of());
    }
}
