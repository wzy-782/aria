package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for Wave 2 active-character persistence ({@link AriaWorldData})
 * and thread-safe off-server lookup ({@link ActiveCompanionPort} / {@link ActiveCompanionRegistry}).
 */
class ActiveCharacterAndPortTest {

    @AfterEach
    void tearDown() {
        ActiveCompanionRegistry.clearAll();
    }

    @Test
    void worldDataPersistsActiveCharactersPerOwnerAndHandlesLegacyAndInvalidNbt() {
        AriaWorldData original = new AriaWorldData();
        UUID ownerA = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID ownerB = UUID.fromString("22222222-2222-2222-2222-222222222222");
        UUID ownerC = UUID.fromString("33333333-3333-3333-3333-333333333333");

        // Defaults to ARIA for unknown or null owners.
        assertEquals(PlanningCompanionId.ARIA, original.getActiveCharacter(null));
        assertEquals(PlanningCompanionId.ARIA, original.getActiveCharacter(ownerA));

        original.setActiveCharacter(ownerA, PlanningCompanionId.EMBER);
        original.setActiveCharacter(ownerB, PlanningCompanionId.LYRA);
        original.setActiveCharacter(ownerC, PlanningCompanionId.ARIA);

        assertEquals(PlanningCompanionId.EMBER, original.getActiveCharacter(ownerA));
        assertEquals(PlanningCompanionId.LYRA, original.getActiveCharacter(ownerB));
        assertEquals(PlanningCompanionId.ARIA, original.getActiveCharacter(ownerC));

        // Round-trip through NBT.
        CompoundTag saved = original.save(new CompoundTag(), null);
        AriaWorldData reloaded = AriaWorldData.load(saved, null);
        assertEquals(PlanningCompanionId.EMBER, reloaded.getActiveCharacter(ownerA));
        assertEquals(PlanningCompanionId.LYRA, reloaded.getActiveCharacter(ownerB));
        assertEquals(PlanningCompanionId.ARIA, reloaded.getActiveCharacter(ownerC));

        // Old save NBT without OwnerCharacters loads cleanly and defaults to ARIA.
        CompoundTag legacyTag = original.save(new CompoundTag(), null);
        legacyTag.remove("OwnerCharacters");
        AriaWorldData legacyLoaded = AriaWorldData.load(legacyTag, null);
        assertEquals(PlanningCompanionId.ARIA, legacyLoaded.getActiveCharacter(ownerA));
        assertEquals(PlanningCompanionId.ARIA, legacyLoaded.getActiveCharacter(ownerB));

        // Corrupted / invalid character string in NBT safely defaults to ARIA.
        CompoundTag corruptedTag = new CompoundTag();
        corruptedTag.putString("SaveId", "save-corrupted-character");
        ListTag badList = new ListTag();
        CompoundTag badRow = new CompoundTag();
        badRow.putUUID("OwnerUUID", ownerA);
        badRow.putString("Character", "nonexistent_character_xyz");
        badList.add(badRow);
        corruptedTag.put("OwnerCharacters", badList);

        AriaWorldData corruptedLoaded = AriaWorldData.load(corruptedTag, null);
        assertEquals(PlanningCompanionId.ARIA, corruptedLoaded.getActiveCharacter(ownerA));
    }

    @Test
    void activeCompanionRegistrySupportsSaveScopingLogoutClearingAndDefaultPort() {
        UUID ownerA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID ownerB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        SessionContext save1OwnerA = new SessionContext("s1", "save-one", ownerA.toString());
        SessionContext save2OwnerA = new SessionContext("s2", "save-two", ownerA.toString());
        SessionContext save1OwnerB = new SessionContext("s3", "save-one", ownerB.toString());
        SessionContext invalidSession = new SessionContext("s4", "   ", "not-a-uuid");

        // DEFAULT_ARIA port and empty registry always return ARIA (never null).
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionPort.DEFAULT_ARIA.activeCompanion(null));
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionPort.DEFAULT_ARIA.activeCompanion(save1OwnerA));
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.port().activeCompanion(null));
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.resolve(null));
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.resolve(invalidSession));
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.resolve(save1OwnerA));

        // Save-scoped and owner-scoped isolation.
        ActiveCompanionRegistry.put("save-one", ownerA, PlanningCompanionId.EMBER);
        ActiveCompanionRegistry.put("save-two", ownerA, PlanningCompanionId.LYRA);
        ActiveCompanionRegistry.put("save-one", ownerB, PlanningCompanionId.ARIA);

        assertEquals(PlanningCompanionId.EMBER, ActiveCompanionRegistry.port().activeCompanion(save1OwnerA));
        assertEquals(PlanningCompanionId.LYRA, ActiveCompanionRegistry.port().activeCompanion(save2OwnerA));
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.port().activeCompanion(save1OwnerB));

        // Switching character in save-one updates only save-one for ownerA while save-two stays LYRA.
        ActiveCompanionRegistry.put("save-one", ownerA, PlanningCompanionId.ARIA);
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.resolve(save1OwnerA));
        assertEquals(PlanningCompanionId.LYRA, ActiveCompanionRegistry.resolve(save2OwnerA));

        ActiveCompanionRegistry.put("save-one", ownerA, PlanningCompanionId.EMBER);
        assertEquals(PlanningCompanionId.EMBER, ActiveCompanionRegistry.resolve(save1OwnerA));
        assertEquals(PlanningCompanionId.LYRA, ActiveCompanionRegistry.resolve(save2OwnerA));

        // Logout clear for save-one removes only save-one; save-two remains intact.
        ActiveCompanionRegistry.clear("save-one", ownerA);
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.resolve(save1OwnerA));
        assertEquals(PlanningCompanionId.LYRA, ActiveCompanionRegistry.resolve(save2OwnerA));

        // clear(null, ownerA) clears all saves for ownerA.
        ActiveCompanionRegistry.clear(null, ownerA);
        assertEquals(PlanningCompanionId.ARIA, ActiveCompanionRegistry.resolve(save2OwnerA));
    }

    @Test
    void activeCompanionRegistryIsThreadSafeUnderConcurrentReadsAndWrites() throws Exception {
        UUID owner = UUID.randomUUID();
        SessionContext session = new SessionContext("sess-conc", "save-conc", owner.toString());
        PlanningCompanionId[] values = PlanningCompanionId.values();

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final int threadIdx = t;
                tasks.add(() -> {
                    for (int i = 0; i < 500; i++) {
                        PlanningCompanionId next = values[(i + threadIdx) % values.length];
                        ActiveCompanionRegistry.put("save-conc", owner, next);
                        if (i % 50 == 0) {
                            ActiveCompanionRegistry.clear("save-conc", owner);
                        }
                    }
                    return null;
                });
            }
            for (int t = 0; t < 4; t++) {
                tasks.add(() -> {
                    for (int i = 0; i < 500; i++) {
                        PlanningCompanionId resolved = ActiveCompanionRegistry.port().activeCompanion(session);
                        assertNotNull(resolved, "Concurrent activeCompanion lookup must never return null");
                    }
                    return null;
                });
            }
            List<Future<Void>> futures = pool.invokeAll(tasks);
            for (Future<Void> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
