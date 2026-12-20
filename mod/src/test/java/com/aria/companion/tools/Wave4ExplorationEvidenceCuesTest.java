package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class Wave4ExplorationEvidenceCuesTest {

    private final LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();

    @AfterEach
    void tearDown() {
        knowledge.shutdown();
    }

    @Test
    void attachesObservationsOnSeenPlaceAndBattleCuesWithoutDumpingOnCasualOrAndesite() {
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
        SessionContext session = new SessionContext("s1", "save-cues", "p1");
        exploration.recordObservation(session, new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED, "demo:stone_arch", "Stone Arch", "demo",
                "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, 1_000L, 1_000L, 1, "",
                MemoryAttribution.WITNESSED_JOINTLY, "aria"));

        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, null, new DefaultExternalKnowledgeLookupService(), exploration);
        TurnGameContextCapture ctx = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", 2_000L));

        for (String cue : List.of(
                "我们一起看过的那座遗址算探完了吗？",
                "刚才那场战斗你都看到了吧？",
                "刚刚遇到一波伏击。",
                "Is that place we saw together cleared?",
                "Did you see that battle just now?")) {
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(session, cue, ctx);
            assertFalse(bundle.explorationObservations().isEmpty(), "Expected observations for: " + cue);
        }

        for (String unrelated : List.of(
                "你是谁？",
                "我们在哪？",
                "How do I craft polished andesite?",
                "你好呀。")) {
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(session, unrelated, ctx);
            assertTrue(bundle.explorationObservations().isEmpty(), "Unexpected dump for: " + unrelated);
        }
    }
}
