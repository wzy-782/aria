package com.aria.companion.inventory;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

class Wave4ExplorationAttributionTest {

    @Test
    void legacyConstructorDefaultsToNoneAndCompanionProjectionNeverLeaks() {
        ExplorationObservation legacy = new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED, "demo:watchtower", "Watchtower", "demo",
                "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, 1_000L, 1_000L, 1, "");
        assertEquals(MemoryAttribution.NONE, legacy.attribution());
        assertEquals("", legacy.witnessedCompanionId());
        assertSame(legacy, legacy.forCompanion("aria"));

        ExplorationObservation ariaOnly = legacy.withAttribution(MemoryAttribution.WITNESSED_JOINTLY, "aria");
        assertTrue(ariaOnly.wasWitnessedBy("aria"));
        assertFalse(ariaOnly.wasWitnessedBy("ember"));
        assertFalse(ariaOnly.wasWitnessedBy("unknown_bot"));
        assertEquals(MemoryAttribution.WITNESSED_JOINTLY, ariaOnly.forCompanion("aria").attribution());
        assertEquals(MemoryAttribution.UNSEEN, ariaOnly.forCompanion("ember").attribution());
        assertEquals("", ariaOnly.forCompanion("ember").witnessedCompanionId());
        assertEquals(MemoryAttribution.UNSEEN, ariaOnly.forCompanion("unknown_bot").attribution());

        // Non-WITNESSED_JOINTLY clears witnessedCompanionId.
        ExplorationObservation unseen = legacy.withAttribution(MemoryAttribution.UNSEEN, "aria");
        assertEquals("", unseen.witnessedCompanionId());
    }

    @Test
    void mergeAndRestoreUnionWitnessesWithoutDowngradeOrThirdCompanionLeak() {
        SaveScopedExplorationService service =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        SessionContext s = new SessionContext("s1", "save-1", "player-1");

        ExplorationObservation base = new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED, "demo:old_mill", "Old Mill", "demo",
                "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, 1_000L, 1_000L, 1, "");
        service.recordObservation(s, base.withAttribution(MemoryAttribution.WITNESSED_JOINTLY, "ember"));
        // Later UNSEEN must not downgrade ember's witness.
        service.recordObservation(s, new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED, "demo:old_mill", "Old Mill", "demo",
                "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, 2_000L, 2_000L, 1, "", MemoryAttribution.UNSEEN, ""));
        // Later ARIA witness unions cleanly into sorted "aria,ember".
        service.recordObservation(s, new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED, "demo:old_mill", "Old Mill", "demo",
                "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, 3_000L, 3_000L, 1, "", MemoryAttribution.WITNESSED_JOINTLY, "aria"));

        ExplorationObservation merged = service.getVisibleObservations(s, null, 8).get(0);
        assertEquals(MemoryAttribution.WITNESSED_JOINTLY, merged.attribution());
        assertEquals("aria,ember", merged.witnessedCompanionId());
        assertEquals(EncounterState.COMPLETED_UNKNOWN, merged.encounterState());
        assertEquals("aria", merged.forCompanion("aria").witnessedCompanionId());
        assertEquals("ember", merged.forCompanion("ember").witnessedCompanionId());
        assertEquals(MemoryAttribution.UNSEEN, merged.forCompanion("lyra").attribution());

        // Restore into a fresh service preserves attribution and merges duplicates without downgrade.
        SaveScopedExplorationService restored =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        restored.restoreScopeObservations(s, List.of(
                merged,
                new ExplorationObservation(
                        ObservationKind.STRUCTURE_OBSERVED, "demo:old_mill", "Old Mill", "demo",
                        "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                        VisibilityLevel.PUBLIC, 4_000L, 4_000L, 1, "", MemoryAttribution.UNSEEN, "")));
        ExplorationObservation afterRestore = restored.getVisibleObservations(s, null, 8).get(0);
        assertEquals(MemoryAttribution.WITNESSED_JOINTLY, afterRestore.attribution());
        assertEquals("aria,ember", afterRestore.witnessedCompanionId());
    }
}
