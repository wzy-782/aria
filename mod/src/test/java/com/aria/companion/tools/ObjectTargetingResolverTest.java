package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.ObjectTargetingResolver.ResolutionStatus;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingAnalysis;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingIntent;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingResolution;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingScope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pure-Java unit tests for {@link ObjectTargetingResolver}: EN + ZH targeting classification,
 * compatibility with existing {@link QuestionAnalysis.QueryKind} intents, and strict
 * {@code HAND_ONLY} / {@code SIGHT_ONLY} / {@code AMBIGUOUS_DEICTIC} disambiguation.
 */
class ObjectTargetingResolverTest {

    @Test
    void objectTargetingResolverIsPureJavaWithZeroMinecraftImports() throws IOException {
        Path path = Path.of("src/main/java/com/aria/companion/tools/ObjectTargetingResolver.java");
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String trimmed = lines.get(i).trim();
            if (trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) {
                continue;
            }
            assertFalse(trimmed.contains("net.minecraft."),
                    path + " line " + (i + 1) + " must not import net.minecraft.*");
            assertFalse(trimmed.contains("net.neoforged."),
                    path + " line " + (i + 1) + " must not import net.neoforged.*");
        }
    }

    @Test
    void classifiesEnglishAndChineseObjectAndOwnershipQuestionsAccurately() {
        // Ambiguous deictic
        TargetingAnalysis whatIsThis = ObjectTargetingResolver.analyze("What is this?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, whatIsThis.intent());
        assertEquals(TargetingScope.AMBIGUOUS_DEICTIC, whatIsThis.scope());

        TargetingAnalysis zhWhatIsThis = ObjectTargetingResolver.analyze("这是什么？");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, zhWhatIsThis.intent());
        assertEquals(TargetingScope.AMBIGUOUS_DEICTIC, zhWhatIsThis.scope());

        TargetingAnalysis whatCanIDo = ObjectTargetingResolver.analyze("What can I do with this?");
        assertEquals(TargetingIntent.OBJECT_USES, whatCanIDo.intent());
        assertEquals(TargetingScope.AMBIGUOUS_DEICTIC, whatCanIDo.scope());
        assertEquals("ITEM_USES", whatCanIDo.compatibleQueryKind());

        TargetingAnalysis whichModThis = ObjectTargetingResolver.analyze("Which mod does this come from?");
        assertEquals(TargetingIntent.MOD_OWNERSHIP, whichModThis.intent());
        assertEquals(TargetingScope.AMBIGUOUS_DEICTIC, whichModThis.scope());
        assertTrue(whichModThis.asksModOwnership());

        // Sight-only
        TargetingAnalysis lookingAt = ObjectTargetingResolver.analyze("What am I looking at?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, lookingAt.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, lookingAt.scope());

        TargetingAnalysis zhInFront = ObjectTargetingResolver.analyze("我面前这个是什么？");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, zhInFront.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, zhInFront.scope());

        TargetingAnalysis thisCreature = ObjectTargetingResolver.analyze("What is this creature?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, thisCreature.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, thisCreature.scope());
        assertEquals(PerceivedObjectKind.ENTITY, thisCreature.expectedKind());

        TargetingAnalysis zhCreature = ObjectTargetingResolver.analyze("这个生物是什么？");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, zhCreature.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, zhCreature.scope());
        assertEquals(PerceivedObjectKind.ENTITY, zhCreature.expectedKind());

        TargetingAnalysis thisBlock = ObjectTargetingResolver.analyze("What is this block?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, thisBlock.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, thisBlock.scope());
        assertEquals(PerceivedObjectKind.BLOCK, thisBlock.expectedKind());

        TargetingAnalysis zhBlockMod = ObjectTargetingResolver.analyze("这个方块是哪个模组的？");
        assertEquals(TargetingIntent.MOD_OWNERSHIP, zhBlockMod.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, zhBlockMod.scope());
        assertEquals(PerceivedObjectKind.BLOCK, zhBlockMod.expectedKind());

        TargetingAnalysis behaviorEn = ObjectTargetingResolver.analyze("Is this creature hostile?");
        assertEquals(TargetingIntent.ENTITY_BEHAVIOR, behaviorEn.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, behaviorEn.scope());
        assertEquals(PerceivedObjectKind.ENTITY, behaviorEn.expectedKind());
        assertTrue(behaviorEn.asksBehaviorOrAggression());

        TargetingAnalysis behaviorZh = ObjectTargetingResolver.analyze("这个生物有敌意吗？");
        assertEquals(TargetingIntent.ENTITY_BEHAVIOR, behaviorZh.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, behaviorZh.scope());
        assertEquals(PerceivedObjectKind.ENTITY, behaviorZh.expectedKind());

        // BUG-GP-001 regressions: optional entity nouns & modifiers between auxiliary and behavior cue
        for (String behaviorQ : List.of(
                "Is this creature attacking me?",
                "Is that mob aggressive?",
                "Is this monster friendly?",
                "Is this entity currently angry?",
                "Will this creature attack me?",
                "这个实体有敌意吗？",
                "这只生物在攻击吗？",
                "那只怪物主动攻击吗？")) {
            TargetingAnalysis qRes = ObjectTargetingResolver.analyze(behaviorQ);
            assertEquals(TargetingIntent.ENTITY_BEHAVIOR, qRes.intent(), "Expected ENTITY_BEHAVIOR for: " + behaviorQ);
            assertEquals(TargetingScope.SIGHT_ONLY, qRes.scope(), "Expected SIGHT_ONLY for: " + behaviorQ);
            assertEquals(PerceivedObjectKind.ENTITY, qRes.expectedKind(), "Expected ENTITY for: " + behaviorQ);
            assertTrue(qRes.asksBehaviorOrAggression());
        }

        // Non-targeting / exploration / crafting / weapon-stat queries must NOT misclassify as ENTITY_BEHAVIOR
        for (String nonBehaviorQ : List.of(
                "I have iron armor, some strange loot, and I remember seeing two ruins earlier. What should I do next?",
                "怎么提高攻击力？",
                "Does this weapon have attack damage?")) {
            TargetingAnalysis nonBeh = ObjectTargetingResolver.analyze(nonBehaviorQ);
            assertNotEquals(TargetingIntent.ENTITY_BEHAVIOR, nonBeh.intent(),
                    "Must not misclassify as ENTITY_BEHAVIOR: " + nonBehaviorQ);
            assertFalse(nonBeh.asksBehaviorOrAggression());
        }

        // Hand-only
        TargetingAnalysis handItem = ObjectTargetingResolver.analyze("What is this item in my hand?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, handItem.intent());
        assertEquals(TargetingScope.HAND_ONLY, handItem.scope());
        assertEquals(PerceivedObjectKind.ITEM, handItem.expectedKind());
        assertEquals("HELD_ITEM", handItem.compatibleQueryKind());

        TargetingAnalysis holdingEn = ObjectTargetingResolver.analyze("What am I holding?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, holdingEn.intent());
        assertEquals(TargetingScope.HAND_ONLY, holdingEn.scope());
        assertEquals("HELD_ITEM", holdingEn.compatibleQueryKind());

        TargetingAnalysis zhHandUses = ObjectTargetingResolver.analyze("我手里这个东西有什么用？");
        assertEquals(TargetingIntent.OBJECT_USES, zhHandUses.intent());
        assertEquals(TargetingScope.HAND_ONLY, zhHandUses.scope());
        assertEquals(PerceivedObjectKind.ITEM, zhHandUses.expectedKind());
        assertEquals("ITEM_USES", zhHandUses.compatibleQueryKind());

        // Explicit subject ownership & identification
        TargetingAnalysis explicitMod = ObjectTargetingResolver.analyze(
                "Which mod does arcane_wilds:moonlit_relic come from?");
        assertEquals(TargetingIntent.MOD_OWNERSHIP, explicitMod.intent());
        assertEquals(TargetingScope.EXPLICIT_SUBJECT, explicitMod.scope());
        assertEquals("arcane_wilds:moonlit_relic", explicitMod.explicitSubjectQuery());

        TargetingAnalysis explicitIdentify = ObjectTargetingResolver.analyze(
                "What is eldritch_fauna:void_stalker?");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, explicitIdentify.intent());
        assertEquals(TargetingScope.EXPLICIT_SUBJECT, explicitIdentify.scope());
        assertEquals("eldritch_fauna:void_stalker", explicitIdentify.explicitSubjectQuery());

        // Compatibility with existing non-targeting & machine intents
        TargetingAnalysis machineQ = ObjectTargetingResolver.analyze("What does this machine process?");
        assertEquals(TargetingIntent.MACHINE_PROCESSING, machineQ.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, machineQ.scope());
        assertEquals("MACHINE_PROCESSING", machineQ.compatibleQueryKind());

        TargetingAnalysis chestQ = ObjectTargetingResolver.analyze("What useful items are in this chest?");
        assertEquals(TargetingIntent.NON_TARGETING, chestQ.intent());
        assertEquals("CHEST_CONTENTS", chestQ.compatibleQueryKind());

        TargetingAnalysis diagQ = ObjectTargetingResolver.analyze("Why might this recipe not work?");
        assertEquals(TargetingIntent.NON_TARGETING, diagQ.intent());
        assertEquals("RECIPE_DIAGNOSIS", diagQ.compatibleQueryKind());

        TargetingAnalysis heatQ = ObjectTargetingResolver.analyze("Does this require heating?");
        assertEquals(TargetingIntent.NON_TARGETING, heatQ.intent());
        assertEquals("PROCESS_HEATING", heatQ.compatibleQueryKind());

        TargetingAnalysis craftQ = ObjectTargetingResolver.analyze("How do I craft minecraft:shield?");
        assertEquals(TargetingIntent.NON_TARGETING, craftQ.intent());
        assertEquals("CRAFTING_RECIPE", craftQ.compatibleQueryKind());
    }

    @Test
    void handOnlyNeverFallsBackToSightOrInventory() {
        PerceivedObjectSnapshot held = itemSnap("arcane_wilds:moonlit_relic", "Moonlit Relic");
        PerceivedObjectSnapshot block = blockSnap("arcane_wilds:runic_pedestal", "Runic Pedestal");

        // Both present -> HAND_ONLY strictly picks held
        TargetingResolution both = ObjectTargetingResolver.resolve("What is this item in my hand?", held, block);
        assertEquals(ResolutionStatus.RESOLVED_HAND_ITEM, both.status());
        assertFalse(both.ambiguous());
        assertSame(held, both.primaryTarget());
        assertEquals(List.of(held), both.candidates());

        // Empty hand + sight target present -> EMPTY_HAND, NEVER falls back to sight
        TargetingResolution emptyHand = ObjectTargetingResolver.resolve("我手里这个东西有什么用？", null, block);
        assertEquals(ResolutionStatus.EMPTY_HAND, emptyHand.status());
        assertFalse(emptyHand.hasResolvedTarget());
        assertNull(emptyHand.primaryTarget());
        assertTrue(emptyHand.candidates().isEmpty());
        assertTrue(emptyHand.unknownReasons().contains("empty_hand"));

        // Unknown main hand -> UNAVAILABLE
        TargetingResolution unknownHand = ObjectTargetingResolver.resolve(
                "What am I holding?", PerceivedObjectSnapshot.unknown("main_hand_unknown"), block);
        assertEquals(ResolutionStatus.UNAVAILABLE, unknownHand.status());
        assertNull(unknownHand.primaryTarget());
        assertTrue(unknownHand.unknownReasons().contains("main_hand_unknown"));
    }

    @Test
    void sightOnlyNeverFallsBackToHeldItemAndHonorsKindAndUnloadedChunk() {
        PerceivedObjectSnapshot held = itemSnap("minecraft:iron_sword", "Iron Sword");
        PerceivedObjectSnapshot block = blockSnap("arcane_wilds:runic_pedestal", "Runic Pedestal");
        PerceivedObjectSnapshot entity = entitySnap("eldritch_fauna:void_stalker", "Void Stalker");

        // Empty sight + held item -> NO_SIGHT_TARGET (NEVER fabricates held item!)
        TargetingResolution emptySight = ObjectTargetingResolver.resolve("What am I looking at?", held, null);
        assertEquals(ResolutionStatus.NO_SIGHT_TARGET, emptySight.status());
        assertFalse(emptySight.hasResolvedTarget());
        assertNull(emptySight.primaryTarget());
        assertTrue(emptySight.candidates().isEmpty());
        assertTrue(emptySight.unknownReasons().contains("no_crosshair_target"));

        TargetingResolution zhEmptySight = ObjectTargetingResolver.resolve("我面前这个是什么？", held, null);
        assertEquals(ResolutionStatus.NO_SIGHT_TARGET, zhEmptySight.status());
        assertNull(zhEmptySight.primaryTarget());

        // Unloaded chunk -> UNAVAILABLE + chunk_unloaded
        TargetingResolution unloaded = ObjectTargetingResolver.resolve(
                "What is this block?", held, PerceivedObjectSnapshot.unknown("chunk_unloaded"));
        assertEquals(ResolutionStatus.UNAVAILABLE, unloaded.status());
        assertNull(unloaded.primaryTarget());
        assertTrue(unloaded.unknownReasons().contains("chunk_unloaded"));

        // Kind mismatch: asking "What is this creature?" while looking at a block -> TARGET_KIND_MISMATCH
        TargetingResolution mismatch = ObjectTargetingResolver.resolve("What is this creature?", held, block);
        assertEquals(ResolutionStatus.TARGET_KIND_MISMATCH, mismatch.status());
        assertNull(mismatch.primaryTarget());
        assertEquals(List.of(block), mismatch.candidates());
        assertTrue(mismatch.unknownReasons().contains("crosshair_target_is_not_entity"));

        // Matching entity -> RESOLVED_SIGHT_TARGET
        TargetingResolution matchedEntity = ObjectTargetingResolver.resolve("这个生物是什么？", held, entity);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, matchedEntity.status());
        assertSame(entity, matchedEntity.primaryTarget());

        // Matching block mod ownership -> RESOLVED_SIGHT_TARGET
        TargetingResolution matchedBlock = ObjectTargetingResolver.resolve("这个方块是哪个模组的？", held, block);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, matchedBlock.status());
        assertSame(block, matchedBlock.primaryTarget());
    }

    @Test
    void ambiguousDeicticSurfacesBothCandidatesWhenBothExistAndHitsSingleSideOtherwise() {
        PerceivedObjectSnapshot held = itemSnap("arcane_wilds:moonlit_relic", "Moonlit Relic");
        PerceivedObjectSnapshot sight = entitySnap("eldritch_fauna:void_stalker", "Void Stalker");

        // 1. Both held & sight present -> AMBIGUOUS_HAND_AND_SIGHT returning BOTH candidates
        for (String q : List.of("这是什么？", "What is this?", "Which mod does this come from?", "What can I do with this?")) {
            TargetingResolution ambig = ObjectTargetingResolver.resolve(q, held, sight);
            assertEquals(ResolutionStatus.AMBIGUOUS_HAND_AND_SIGHT, ambig.status(), "Query: " + q);
            assertTrue(ambig.ambiguous(), "Query must be flagged ambiguous: " + q);
            assertNull(ambig.primaryTarget());
            assertEquals(List.of(held, sight), ambig.candidates());
            assertTrue(ambig.unknownReasons().contains("target_reference_ambiguous"));
            assertFalse(ambig.clarificationPrompt().isBlank());
        }

        // 2. Only held present -> cleanly hits held
        TargetingResolution onlyHeld = ObjectTargetingResolver.resolve("这是什么？", held, null);
        assertEquals(ResolutionStatus.RESOLVED_HAND_ITEM, onlyHeld.status());
        assertFalse(onlyHeld.ambiguous());
        assertSame(held, onlyHeld.primaryTarget());

        // 3. Only sight present -> cleanly hits sight
        TargetingResolution onlySight = ObjectTargetingResolver.resolve("What is this?", null, sight);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, onlySight.status());
        assertFalse(onlySight.ambiguous());
        assertSame(sight, onlySight.primaryTarget());

        // 4. Both empty -> NO_HAND_OR_SIGHT_TARGET, never fabricates
        TargetingResolution bothEmpty = ObjectTargetingResolver.resolve(
                "这是什么？", (PerceivedObjectSnapshot) null, (PerceivedObjectSnapshot) null);
        assertEquals(ResolutionStatus.NO_HAND_OR_SIGHT_TARGET, bothEmpty.status());
        assertFalse(bothEmpty.ambiguous());
        assertNull(bothEmpty.primaryTarget());
        assertTrue(bothEmpty.candidates().isEmpty());
        assertTrue(bothEmpty.unknownReasons().containsAll(List.of("empty_hand", "no_crosshair_target")));
    }

    @Test
    void resolvesFromTurnGameContextCaptureIncludingLegacyFallbackAndUnloadedChunk() {
        PerceivedObjectSnapshot held = itemSnap("arcane_wilds:moon_dust", "Moon Dust");
        PerceivedObjectSnapshot sight = blockSnap("arcane_wilds:runic_pedestal", "Runic Pedestal");

        TurnGameContextCapture dualCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        HeldItemSnapshot.of("arcane_wilds:moon_dust", "Moon Dust", 2, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld",
                        1000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "block",
                "arcane_wilds:runic_pedestal",
                "Runic Pedestal",
                10, 64, 10,
                null,
                null,
                1000L,
                "minecraft:overworld",
                List.of(),
                held,
                sight,
                "minecraft:forest");

        TargetingResolution dualAmbig = ObjectTargetingResolver.resolve("这是什么？", dualCtx);
        assertEquals(ResolutionStatus.AMBIGUOUS_HAND_AND_SIGHT, dualAmbig.status());
        assertTrue(dualAmbig.ambiguous());
        assertEquals(2, dualAmbig.candidates().size());

        TargetingResolution handOnly = ObjectTargetingResolver.resolve("我手里这个东西有什么用？", dualCtx);
        assertEquals(ResolutionStatus.RESOLVED_HAND_ITEM, handOnly.status());
        assertEquals("arcane_wilds:moon_dust", handOnly.primaryTarget().registryId());

        TargetingResolution sightOnly = ObjectTargetingResolver.resolve("这个方块是哪个模组的？", dualCtx);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, sightOnly.status());
        assertEquals("arcane_wilds:runic_pedestal", sightOnly.primaryTarget().registryId());

        // Legacy 16-arg TurnGameContextCapture without PerceivedObjectSnapshot fields
        TurnGameContextCapture legacyCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "entity",
                "eldritch_fauna:void_stalker",
                "Void Stalker",
                null, null, null,
                null,
                null,
                1000L,
                "minecraft:the_end",
                List.of());
        TargetingResolution legacySight = ObjectTargetingResolver.resolve("What is this creature?", legacyCtx);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, legacySight.status());
        assertEquals(PerceivedObjectKind.ENTITY, legacySight.primaryTarget().objectKind());
        assertEquals("eldritch_fauna:void_stalker", legacySight.primaryTarget().registryId());

        // Unloaded chunk in TurnGameContextCapture
        TurnGameContextCapture unloadedCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "block",
                "unknown",
                "",
                500, 64, 500,
                null,
                null,
                1000L,
                "minecraft:overworld",
                List.of("chunk_unloaded"));
        TargetingResolution unloadedRes = ObjectTargetingResolver.resolve("What am I looking at?", unloadedCtx);
        assertEquals(ResolutionStatus.UNAVAILABLE, unloadedRes.status());
        assertTrue(unloadedRes.unknownReasons().contains("chunk_unloaded"));

        // Legacy HeldItemSnapshot custom player name canonicalizes via ModpackKnowledgePort
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                1000L,
                List.of(new ItemIdentity("minecraft:iron_sword", "minecraft", "iron_sword", "Iron Sword", "", List.of(), true)),
                Map.of(),
                List.of(),
                List.of(),
                true,
                List.of()));
        try {
            TurnGameContextCapture renamedHeldCtx = new TurnGameContextCapture(
                    MainHandCaptureResult.of(
                            HeldItemSnapshot.of("minecraft:iron_sword", "SecretAnvilName999", 1, 0, 0, List.of(), Map.of()),
                            "minecraft:overworld",
                            1000L),
                    null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null, 1000L, "minecraft:overworld", List.of());
            TargetingResolution heldCanonical = ObjectTargetingResolver.resolve(
                    "What is this item in my hand?", renamedHeldCtx, knowledge);
            assertEquals(ResolutionStatus.RESOLVED_HAND_ITEM, heldCanonical.status());
            assertEquals("Iron Sword", heldCanonical.primaryTarget().displayName());
            assertFalse(heldCanonical.primaryTarget().displayName().contains("SecretAnvilName999"));
        } finally {
            knowledge.shutdown();
        }
    }

    private static PerceivedObjectSnapshot itemSnap(String id, String name) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM, id, "", name, "",
                ModOwnershipResolution.inferred(id.substring(0, id.indexOf(':')), "", "1.21.1", "neoforge", "test"),
                List.of(), 1, 0, 0, List.of(), Map.of(), "", "",
                null, null, "", EvidenceStatus.VERIFIED_CURRENT, 1, List.of());
    }

    private static PerceivedObjectSnapshot blockSnap(String id, String name) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK, id, "", name, "",
                ModOwnershipResolution.inferred(id.substring(0, id.indexOf(':')), "", "1.21.1", "neoforge", "test"),
                List.of(), 0, 0, 0, List.of(), Map.of("facing", "north"), "", "",
                null, null, "", EvidenceStatus.UNKNOWN, null, List.of());
    }

    private static PerceivedObjectSnapshot entitySnap(String id, String name) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY, id, "", name, "",
                ModOwnershipResolution.inferred(id.substring(0, id.indexOf(':')), "", "1.21.1", "neoforge", "test"),
                List.of(), 0, 0, 0, List.of(), Map.of(), "", "",
                20.0d, 20.0d, PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE,
                EvidenceStatus.UNKNOWN, null, List.of());
    }
}
