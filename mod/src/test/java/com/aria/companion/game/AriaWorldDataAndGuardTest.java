package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AllowedActionType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class AriaWorldDataAndGuardTest {

    @Test
    void persistsStableSaveIdOwnerCompanionMapModesAndBookmarksAcrossNbtReload() {
        AriaWorldData original = new AriaWorldData();
        String saveId = original.getSaveId();
        assertTrue(saveId.startsWith("save-"));
        assertTrue(saveId.length() > 10);

        UUID ownerA = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID companionA = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        original.setCompanionUuid(ownerA, companionA);
        original.setCompanionMode(ownerA, AriaCompanionMode.STAY);
        original.addBookmark(ownerA, "河对岸高塔", "minecraft:overworld", 310.5, 72.0, -180.25, 1_765_793_410_000L);

        CompoundTag savedTag = original.save(new CompoundTag(), null);
        AriaWorldData reloaded = AriaWorldData.load(savedTag, null);

        assertEquals(saveId, reloaded.getSaveId(), "save_id must remain identical across reload");
        assertEquals(Optional.of(companionA), reloaded.getCompanionUuid(ownerA));
        assertEquals(AriaCompanionMode.STAY, reloaded.getCompanionMode(ownerA));

        List<AriaWorldData.LocationBookmark> bms = reloaded.getBookmarksForOwner(ownerA);
        assertEquals(1, bms.size());
        assertEquals("河对岸高塔", bms.get(0).label());
        assertEquals("minecraft:overworld", bms.get(0).dimension());
        assertEquals(310.5, bms.get(0).x(), 0.001);

        // Two independent worlds must receive distinct stable save_ids.
        AriaWorldData otherWorld = new AriaWorldData();
        assertNotEquals(saveId, otherWorld.getSaveId());
    }

    @Test
    void duplicateCompanionGuardKeepsCanonicalAndDiscardsExtras() {
        AriaWorldData data = new AriaWorldData();
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        UUID canonicalA = UUID.randomUUID();
        UUID dupA1 = UUID.randomUUID();
        UUID dupA2 = UUID.randomUUID();
        UUID compB = UUID.randomUUID();

        data.setCompanionUuid(ownerA, canonicalA);
        data.setCompanionUuid(ownerB, compB);

        AriaWorldData.DuplicateResolution resA = data.resolveDuplicates(ownerA, List.of(dupA1, canonicalA, dupA2));
        assertEquals(Optional.of(canonicalA), resA.canonicalUuid());
        assertEquals(List.of(dupA1, dupA2), resA.duplicatesToDiscard());
        assertEquals(Optional.of(canonicalA), data.getCompanionUuid(ownerA));

        // If previously recorded entity vanished and two replacements exist, promote first and discard rest.
        UUID fresh1 = UUID.randomUUID();
        UUID fresh2 = UUID.randomUUID();
        AriaWorldData.DuplicateResolution promoted = data.resolveDuplicates(ownerA, List.of(fresh1, fresh2));
        assertEquals(Optional.of(fresh1), promoted.canonicalUuid());
        assertEquals(List.of(fresh2), promoted.duplicatesToDiscard());
        assertEquals(Optional.of(fresh1), data.getCompanionUuid(ownerA));

        // Owner B remains completely unaffected.
        assertEquals(Optional.of(compB), data.getCompanionUuid(ownerB));
    }

    @Test
    void bookmarksDeduplicateByLabelAndRespectUpperBound() {
        AriaWorldData data = new AriaWorldData();
        UUID owner = UUID.randomUUID();

        data.addBookmark(owner, "铁匠铺", "minecraft:overworld", 10, 64, 10, 1000L);
        data.addBookmark(owner, "铁匠铺", "minecraft:overworld", 12, 65, 14, 2000L);
        assertEquals(1, data.getBookmarksForOwner(owner).size());
        assertEquals(12.0, data.getBookmarksForOwner(owner).get(0).x(), 0.001);

        for (int i = 0; i < AriaWorldData.MAX_BOOKMARKS + 10; i++) {
            data.addBookmark(owner, "point_" + i, "minecraft:overworld", i, 64, 0, 3000L + i);
        }
        assertEquals(AriaWorldData.MAX_BOOKMARKS, data.getAllBookmarks().size());
    }

    @Test
    void modeConversionsAndSnapshotHelpersBehaveSafely() {
        assertEquals(AriaCompanionMode.FOLLOW, AriaCompanionMode.fromWireName("FOLLOW"));
        assertEquals(AriaCompanionMode.STAY, AriaCompanionMode.fromWireName("stay"));
        assertEquals(AriaCompanionMode.IDLE, AriaCompanionMode.fromWireName("invalid"));

        assertEquals(AriaCompanionMode.FOLLOW, AriaCompanionMode.fromAction(AllowedActionType.FOLLOW, AriaCompanionMode.IDLE));
        assertEquals(AriaCompanionMode.STAY, AriaCompanionMode.fromAction(AllowedActionType.STAY, AriaCompanionMode.FOLLOW));
        assertEquals(AriaCompanionMode.STAY, AriaCompanionMode.fromAction(AllowedActionType.LOOK_AT_PLAYER, AriaCompanionMode.STAY));

        assertTrue(SnapshotCapture.isInterestingBlock("minecraft:crafting_table"));
        assertTrue(SnapshotCapture.isInterestingBlock("minecraft:oak_log"));
        assertTrue(SnapshotCapture.isInterestingBlock("minecraft:iron_ore"));
        assertFalse(SnapshotCapture.isInterestingBlock("minecraft:stone"));
        assertEquals(20, SnapshotCapture.clampInt(25, 0, 20));
        assertEquals(0, SnapshotCapture.clampInt(-3, 0, 20));

        assertEquals("low", GameEventCapture.classifyPickupImportance("minecraft:cobblestone"));
        assertEquals("high", GameEventCapture.classifyPickupImportance("minecraft:diamond"));
        assertEquals("medium", GameEventCapture.classifyPickupImportance("minecraft:iron_ingot"));
    }
}
