package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DefaultInformationVisibilityPolicyTest {

    private final DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();

    @Test
    void classifiesProgressionAndDefaultsUndeterminableToUnknown() {
        ProgressionEntry pub = ProgressionEntry.publicEntry(
                "q1", "ftbquests", "入门齿轮", "制作水车", false,
                List.of("create:wrench"), List.of("create:water_wheel"));
        ProgressionEntry hidden = ProgressionEntry.hidden("q2", "ftbquests");
        ProgressionEntry unknown = ProgressionEntry.unknown("q3", "ftbquests", "secret_dep");
        ProgressionEntry sneakyPublicWithReason = new ProgressionEntry(
                "q4", "ftbquests", "Secret Boss", "Kill boss", VisibilityLevel.PUBLIC,
                false, List.of("minecraft:nether_star"), List.of(), "hidden_by_pack");

        assertEquals(VisibilityLevel.PUBLIC, policy.classifyProgression(pub));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyProgression(hidden));
        assertEquals(VisibilityLevel.UNKNOWN, policy.classifyProgression(unknown));
        assertEquals(VisibilityLevel.UNKNOWN, policy.classifyProgression(null));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyProgression(sneakyPublicWithReason));

        assertEquals(VisibilityLevel.PUBLIC, policy.classifyProgressionFlags(false, false, false, true));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyProgressionFlags(true, false, false, true));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyProgressionFlags(false, true, false, true));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyProgressionFlags(false, false, true, true));
        assertEquals(VisibilityLevel.UNKNOWN, policy.classifyProgressionFlags(false, false, false, false));

        List<ProgressionEntry> visible = policy.filterVisibleProgression(
                List.of(pub, hidden, unknown, sneakyPublicWithReason));
        assertEquals(1, visible.size());
        assertEquals("q1", visible.get(0).entryId());
    }

    @Test
    void classifiesContainerAccessConservatively() {
        assertEquals(VisibilityLevel.PUBLIC, policy.classifyContainerAccess(true, false, true, true));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyContainerAccess(true, true, true, true));
        assertEquals(VisibilityLevel.HIDDEN, policy.classifyContainerAccess(false, false, true, true));
        assertEquals(VisibilityLevel.UNKNOWN, policy.classifyContainerAccess(true, false, false, true));
        assertEquals(VisibilityLevel.UNKNOWN, policy.classifyContainerAccess(true, false, true, false));
    }

    @Test
    void filtersHiddenQuestsAndUnopenedLootContainersAndBoundsBundleBeforeContextConstruction() {
        ContainerIdentity normalChestId = ContainerIdentity.single(
                "s1", "p1", "minecraft:overworld", 10, 64, 10, "minecraft:chest", "矿石箱");
        ContainerIdentity lootChestId = ContainerIdentity.single(
                "s1", "p1", "minecraft:overworld", 200, 30, 200, "unopened_loot_chest", "Ancient Boss Loot");
        ContainerIdentity unloadedChestId = ContainerIdentity.single(
                "s1", "p1", "minecraft:overworld", 500, 64, 500, "minecraft:chest", "远方基地箱");

        ObservedContainerRecord normalChest = ObservedContainerRecord.verifiedCurrent(
                normalChestId, 1000L, List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 8, 0, 0, List.of(), null)));
        // Even if an unopened loot chest mistakenly had items attached, policy must strip it completely!
        ObservedContainerRecord leakyLootChest = new ObservedContainerRecord(
                lootChestId,
                EvidenceStatus.VERIFIED_CURRENT,
                1000L,
                List.of(ItemStackData.of("minecraft:nether_star", "下界之星", 1, 0, 0, List.of(), null)),
                List.of(),
                "unopened_loot_container_restricted");
        ObservedContainerRecord unloadedChest = ObservedContainerRecord.unknown(
                unloadedChestId, 900L, "chunk_unloaded", List.of());

        List<ItemIdentity> tooManyItems = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tooManyItems.add(new ItemIdentity("mod:item_" + i, "mod", "item_" + i, "Item " + i, "", List.of(), true));
        }

        ProgressionEntry pubQuest = ProgressionEntry.publicEntry(
                "q-pub", "ftbquests", "基础炼铁", "获得铁锭", true, List.of(), List.of());
        ProgressionEntry hiddenQuest = ProgressionEntry.hidden("q-secret", "ftbquests");

        KnowledgeEvidenceBundle raw = new KnowledgeEvidenceBundle(
                "CHEST_CONTENTS",
                "test",
                DataFreshness.verifiedCurrent(1000L, "test"),
                CompletenessInfo.complete(20),
                tooManyItems,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(normalChest, leakyLootChest, unloadedChest),
                List.of(pubQuest, hiddenQuest),
                false,
                List.of(),
                List.of(),
                List.of());

        KnowledgeEvidenceBundle filtered = policy.filterForModelContext(raw);
        assertNotNull(filtered);
        assertEquals(KnowledgeEvidenceBundle.MAX_MATCHED_ITEMS, filtered.matchedItems().size());
        assertEquals(1, filtered.publicProgression().size());
        assertEquals("q-pub", filtered.publicProgression().get(0).entryId());
        assertFalse(filtered.hasUnknownVisibilityProgression());

        // Unopened loot chest must be completely absent from relevantContainers; normal + unloaded preserved safely
        assertEquals(2, filtered.relevantContainers().size());
        assertTrue(filtered.relevantContainers().stream().noneMatch(c -> c.identity().equals(lootChestId)));
        assertTrue(filtered.unknownReasons().contains("unopened_loot_container_restricted"));
        assertTrue(filtered.unknownReasons().contains("chunk_unloaded"));
    }
}
