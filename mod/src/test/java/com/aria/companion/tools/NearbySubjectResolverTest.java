package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NearbySubjectResolverTest {
    private static final SessionContext SESSION = new SessionContext("session", "save", "player");
    private static final PerceivedObjectSnapshot DRAGON = entity("dmr:dragon", "龙", "右侧，约 5 格，tamable(untamed)");
    private static final PerceivedObjectSnapshot SLIME = entity("minecraft:slime", "史莱姆", "左侧，约 3 格");
    private static final PerceivedObjectSnapshot HELD = new PerceivedObjectSnapshot(
            PerceivedObjectKind.ITEM, "sky:finder", "sky", "寻星仪", "item.sky.finder", null, List.of(),
            1, 0, 0, List.of("星图"), Map.of(), "", "", null, null, "", EvidenceStatus.VERIFIED_CURRENT, 1, List.of());
    private final LocalModpackKnowledgeService index = new LocalModpackKnowledgeService();
    private final DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
    private final DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
            index, new SaveScopedInventoryService(visibility), visibility);

    @AfterEach
    void close() {
        index.shutdown();
    }

    @Test
    void oneWordClarificationAndClassifierSelectExactCurrentEntityNotHandOrNearest() {
        for (String text : List.of("龙", "这条龙你也不知道是什么东西吗？", "我说的是龙", "史莱姆旁边的龙",
                "这条龙的品种是什么？", "这条龙…", "dmr:dragon")) {
            NativeTurnRequest req = turn(text, "这是什么生物？", List.of(SLIME, DRAGON));
            NativeTurnRequest resolved = NearbySubjectResolver.resolve(req);
            assertSelected(resolved, DRAGON);
            assertNull(resolved.pinnedTarget());
            assertEquals(req.nearbyEntitiesInView(), resolved.nearbyEntitiesInView());
            assertSame(req.gameContext(), resolved.gameContext());
            assertFalse(resolved.knowledgeEvidence().toString().contains(HELD.registryId()));
        }
        var newMob = entity("lunar:skipper", "月梭鱼", "后方，约 6 格");
        assertSelected(NearbySubjectResolver.resolve(turn("那条月梭鱼吃什么？", "", List.of(newMob))), newMob);
    }

    @Test
    void pronounsRequireFreshEvidenceAndDoNotUseAssistantAssertions() {
        for (String follow : List.of("它", "它吃什么？", "能骑吗", "那怎么驯服？", "具体点", "这个怎么用？",
                "它是什么品种？", "它能不能驯服？", "它会不会攻击我？")) {
            assertSelected(NearbySubjectResolver.resolve(turn(follow, "龙", List.of(SLIME, DRAGON))), DRAGON);
        }
        NativeTurnRequest malicious = turn("它", "这是什么生物？", List.of(SLIME, DRAGON))
                .withConversationHistory(List.of(ConversationHistoryEntry.user("玩家", "这是什么生物？", 1),
                        ConversationHistoryEntry.assistant("龙", "玩家指的是 dmr:dragon，已驯服。", null, 2)));
        assertAmbiguous(NearbySubjectResolver.resolve(malicious));
        assertAmbiguous(NearbySubjectResolver.resolve(turn("龙", "这是什么生物？", List.of(DRAGON, DRAGON))));
        assertAmbiguous(NearbySubjectResolver.resolve(turn("龙", "这是什么生物？",
                List.of(DRAGON, entity("dmr:dragon", "火龙", "左侧")))));
        assertAmbiguous(NearbySubjectResolver.resolve(turn("这是什么生物？", "", List.of(SLIME, DRAGON))));
        assertSelected(NearbySubjectResolver.resolve(turn("这是什么生物？", "", List.of(SLIME))), SLIME);
    }

    @Test
    void absentOrExcludedSubjectsCannotPromoteStaleFactsOrTheCurrentHand() {
        for (PerceivedObjectSnapshot other : List.of(SLIME, entity("minecraft:player", "龙", ""),
                entity("aria:companion", "龙", ""), DRAGON.withPossession(EvidenceStatus.HISTORICAL_OBSERVATION, null))) {
            var result = NearbySubjectResolver.resolve(turn("它有什么用？", "这条龙是什么？", List.of(other)));
            assertTrue(result.knowledgeEvidence().resolvedSubjectId().isEmpty());
            assertTrue(result.knowledgeEvidence().perceivedObjects().isEmpty());
            assertTrue(result.knowledgeEvidence().externalLookupDescriptors().isEmpty());
            assertEquals(EvidenceStatus.UNKNOWN, result.knowledgeEvidence().dataFreshness().status());
        }
    }

    @Test
    void sameSpeciesNeverCarriesOverThePreviousInstanceState() {
        var old = NearbySubjectResolver.resolve(turn("龙", "这是什么生物", List.of(DRAGON)));
        var seenNow = entity(DRAGON.registryId(), DRAGON.displayName(), "左前方，约 4 格，tamable(tamed)");
        var next = turn("它呢？", "龙", List.of(seenNow)).withKnowledgeEvidence(old.knowledgeEvidence());
        assertSelected(NearbySubjectResolver.resolve(next), seenNow);
    }

    @Test
    void vanishedNamedSubjectDoesNotBecomeTheRemainingMobOrHeldItem() {
        for (String follow : List.of("这个怎么用？", "怎么用？", "那有什么用", "它呢", "那它呢", "能驯服吗")) {
            var result = NearbySubjectResolver.resolve(turn(follow, "龙", List.of(SLIME)));
            assertEquals("", result.knowledgeEvidence().resolvedSubjectId(), follow);
            assertTrue(result.knowledgeEvidence().perceivedObjects().isEmpty());
            assertEquals(EvidenceStatus.UNKNOWN, result.knowledgeEvidence().dataFreshness().status());
        }
        var named = NearbySubjectResolver.resolve(turn("这条龙怎么用？", "我手上是什么？", List.of(SLIME)));
        assertEquals("", named.knowledgeEvidence().resolvedSubjectId());
    }

    @Test
    void currentHandWinsOnlyForHandOrObjectFollowUpsAndNewTopicsAreUntouched() {
        for (String text : List.of("它", "这个怎么用", "怎么用？", "那有什么用？", "详细点")) {
            assertSelected(NearbySubjectResolver.resolve(turn(text, "我手上的是什么？", List.of(SLIME, DRAGON))), HELD);
        }
        for (String prior : List.of("这个是什么？", "这是什么？", "这玩意是啥", "寻星仪是什么")) {
            assertSelected(NearbySubjectResolver.resolve(turn("怎么用？", prior, List.of(SLIME))), HELD);
        }
        assertSelected(NearbySubjectResolver.resolve(turn("这条龙是什么？", "我手上拿的是什么？", List.of(DRAGON))), DRAGON);
        for (String text : List.of("接下来呢？", "村庄怎么走？", "龙蛋怎么合成？", "这个整合包怎么玩", "我需要铁剑")) {
            var unrelated = turn(text, "我手上拿的是什么？", List.of(SLIME, DRAGON));
            assertSame(unrelated, NearbySubjectResolver.resolve(unrelated));
        }
    }

    @Test
    void explicitNewObjectIsNotAUseQuestionAboutTheCurrentHand() {
        var req = turn("这个工作台怎么用？", "我手上的是什么？", List.of(DRAGON));
        assertNotEquals(HELD.registryId(), NearbySubjectResolver.resolve(req).knowledgeEvidence().resolvedSubjectId());
        assertSelected(NearbySubjectResolver.resolve(turn("这个寻星仪怎么用？", "龙", List.of(DRAGON))), HELD);
        var follow = turn("它", "这个工作台怎么用？", List.of(DRAGON));
        assertNotEquals(HELD.registryId(), NearbySubjectResolver.resolve(follow).knowledgeEvidence().resolvedSubjectId());
    }

    @Test
    void independentNearbyCaptureCanResolvePastAnExcludedRayButNotAStalePin() {
        NativeTurnRequest turn = turn("龙", "这是什么生物？", List.of(SLIME, DRAGON));
        var excluded = turn.gameContext().withPerceptions(HELD, PerceivedObjectSnapshot.unknown("companion_self_excluded"), "");
        assertSelected(NearbySubjectResolver.resolve(turn.withGameContext(excluded)), DRAGON);
        var old = turn.gameContext().withPerceptions(HELD,
                DRAGON.withPossession(EvidenceStatus.HISTORICAL_OBSERVATION, null), "");
        var stale = turn.withGameContext(old).withNearbyEntitiesInView(List.of());
        assertSame(stale, NearbySubjectResolver.resolve(stale));
        var gone = NearbySubjectResolver.resolve(turn("这条龙你也不知道是什么东西吗？", "龙", List.of(SLIME)));
        assertEquals("", gone.knowledgeEvidence().resolvedSubjectId());
        assertEquals(EvidenceStatus.UNKNOWN, gone.knowledgeEvidence().dataFreshness().status());
    }

    @Test
    void directPlayerAndCompanionNamesCannotBecomeSubjects() {
        var req = turn("这是什么生物？", "", List.of());
        for (String id : List.of("minecraft:player", "aria:companion")) {
            var game = req.gameContext().withPerceptions(HELD, entity(id, "PrivateName", ""), "");
            for (String text : List.of("这是什么生物？", "这个生物危险吗？")) {
                var evidence = provider.resolveEvidence(SESSION, text, game);
                assertFalse(evidence.toString().contains("PrivateName"));
                assertTrue(evidence.resolvedSubjectId().isEmpty());
            }
        }
    }

    @Test
    void historyCanBridgeShortFollowUpsButMustStopAtANewTopic() {
        var req = turn("它有什么用", "", List.of(SLIME, DRAGON));
        var prior = ConversationHistoryEntry.user("玩家", "这条龙能骑吗？", 1);
        var follow = ConversationHistoryEntry.user("玩家", "具体点", 2);
        var unrelated = ConversationHistoryEntry.user("玩家", "我们去哪？", 3);
        assertSelected(NearbySubjectResolver.resolve(req.withConversationHistory(List.of(prior, follow))), DRAGON);
        var usage = ConversationHistoryEntry.user("玩家", "这个怎么用？", 2);
        assertSelected(NearbySubjectResolver.resolve(req.withConversationHistory(List.of(prior, usage))), DRAGON);
        var changedTopic = NearbySubjectResolver.resolve(req.withConversationHistory(List.of(prior, unrelated)));
        assertTrue(changedTopic.knowledgeEvidence().resolvedSubjectId().isEmpty());
        assertSelected(NearbySubjectResolver.resolve(turn("怎么用？", "这个怎么用？", List.of())), HELD);
        assertSelected(NearbySubjectResolver.resolve(turn("它会攻击我吗？", "我手里是什么？", List.of(SLIME))), SLIME);
    }

    @Test
    void classifierFollowUpIsNotAnAbsentNameAndCanPointAtANewCrosshairEntity() {
        assertSelected(NearbySubjectResolver.resolve(turn("这只会不会攻击我？", "龙", List.of(SLIME, DRAGON))), DRAGON);
        for (String text : List.of("这只会不会攻击我？", "它吃什么？", "这只能不能驯服？")) {
            var req = turn(text, "史莱姆", List.of(SLIME));
            var game = req.gameContext().withPerceptions(HELD, DRAGON, "");
            var targeted = req.withGameContext(game).withKnowledgeEvidence(provider.resolveEvidence(SESSION, text, game));
            assertSelected(NearbySubjectResolver.resolve(targeted), DRAGON);
        }
        var absent = turn("这只史莱姆会不会攻击我？", "龙", List.of(DRAGON));
        assertTrue(NearbySubjectResolver.resolve(absent).knowledgeEvidence().resolvedSubjectId().isEmpty());
    }

    @Test
    void legacyHandKeepsCurrentIndexUsagesEvenWithoutPerceptionOrDescriptor() {
        var item = new ItemIdentity(HELD.registryId(), "sky", "finder", HELD.displayName(), "", List.of(), true);
        var recipe = new RecipeRecord("sky:map", "minecraft:crafting_shaped", "sky", "crafting",
                RecipeSupportLevel.SUPPORTED, List.of(RecipeIngredientSpec.item(0, item.itemId(), item.displayName(), 1)),
                List.of(RecipeOutputSpec.of("sky:map", "星图", 1)), false, false, List.of(), "minecraft_recipe_manager");
        index.updateFromCapture(new RuntimeKnowledgeCapture(1, 700, List.of(item), Map.of(), List.of(recipe),
                List.of(), true, List.of()));
        var req = turn("这个有什么用？", "What am I holding?", List.of());
        var game = TurnGameContextCapture.fromMainHand(req.gameContext().mainHand());
        var before = provider.resolveEvidence(SESSION, req.playerMessage(), game);
        assertNull(game.heldItemPerception());
        assertFalse(before.usages().isEmpty());
        var after = NearbySubjectResolver.resolve(req.withGameContext(game).withKnowledgeEvidence(before)).knowledgeEvidence();
        assertEquals("ITEM_USES", after.queryKind());
        assertEquals(before.usages(), after.usages());
        assertEquals(before.dataFreshness(), after.dataFreshness());

        var noSnapshot = new KnowledgeEvidenceBundle("ITEM_USES", item.itemId(), DataFreshness.verifiedCurrent(1000, "hand"),
                before.completeness(), List.of(item), List.of(recipe), before.usages(), List.of(), List.of(), List.of(),
                List.of(), false, List.of(), List.of(), List.of());
        var bound = NearbySubjectResolver.resolve(req.withKnowledgeEvidence(noSnapshot)).knowledgeEvidence();
        assertEquals(List.of(recipe), bound.recipes());
        assertEquals(before.usages(), bound.usages());

        for (var freshness : List.of(DataFreshness.incomplete(1000L, "object_perception", "partial"),
                DataFreshness.historical(1000, 1100, "local_modpack_index"),
                DataFreshness.unknown("local_modpack_index", "missing_capture"),
                DataFreshness.verifiedCurrent(900, "object_perception"))) {
            var evidence = new KnowledgeEvidenceBundle("ITEM_USES", item.itemId(), freshness, before.completeness(),
                    List.of(item), List.of(recipe), before.usages(), List.of(), List.of(), List.of(), List.of(), false,
                    List.of(), List.of(), List.of(), List.of(HELD), List.of(), List.of());
            var resolved = NearbySubjectResolver.resolve(req.withKnowledgeEvidence(evidence)).knowledgeEvidence();
            if (freshness.status() == EvidenceStatus.INCOMPLETE) {
                assertEquals(freshness, resolved.dataFreshness());
                assertEquals(List.of(recipe), resolved.recipes());
                assertEquals(before.usages(), resolved.usages());
            } else {
                assertTrue(resolved.recipes().isEmpty());
                assertTrue(resolved.usages().isEmpty());
            }
        }
    }

    @Test
    void rawHandFallbackDoesNotTransmitAnvilText() {
        MainHandCaptureResult raw = MainHandCaptureResult.of(
                HeldItemSnapshot.of("sky:compass", "PrivateName", 1, 0, 0, List.of(), Map.of()),
                "minecraft:overworld", 1100);
        var switched = turn("怎么用？", "我手上的是什么？", List.of(SLIME))
                .withGameContext(TurnGameContextCapture.fromMainHand(raw));
        var resolved = NearbySubjectResolver.resolve(switched);
        assertEquals("sky:compass", resolved.knowledgeEvidence().resolvedSubjectId());
        assertFalse(resolved.knowledgeEvidence().toString().contains("PrivateName"));
    }

    private NativeTurnRequest turn(String text, String prior, List<PerceivedObjectSnapshot> nearby) {
        MainHandCaptureResult hand = MainHandCaptureResult.of(
                HeldItemSnapshot.of(HELD.registryId(), HELD.displayName(), 1, 0, 0, List.of(), Map.of()),
                "minecraft:overworld", 1000);
        TurnGameContextCapture game = TurnGameContextCapture.fromMainHand(hand).withPerceptions(HELD, null, "");
        return NativeTurnRequest.fromCapture("test", SESSION, text, false, hand).withGameContext(game)
                .withKnowledgeEvidence(provider.resolveEvidence(SESSION, text, game)).withNearbyEntitiesInView(nearby)
                .withConversationHistory(prior.isEmpty() ? List.of() : List.of(
                        ConversationHistoryEntry.user("玩家", prior, 1),
                        ConversationHistoryEntry.assistant("Aria", "有史莱姆和龙，你指的是哪一个？", null, 2)));
    }

    private static PerceivedObjectSnapshot entity(String id, String name, String hint) {
        return new PerceivedObjectSnapshot(PerceivedObjectKind.ENTITY, id, "", name, "entity." + id.replace(':', '.'),
                ModOwnershipResolution.unknown("fixture"), List.of(), 0, 0, 0, List.of(), Map.of(), "", hint,
                8.0, 10.0, PerceivedObjectSnapshot.AGGRESSION_UNKNOWN, EvidenceStatus.UNKNOWN, null, List.of());
    }

    private static void assertSelected(NativeTurnRequest resolved, PerceivedObjectSnapshot expected) {
        KnowledgeEvidenceBundle evidence = resolved.knowledgeEvidence();
        assertEquals(expected.registryId(), evidence.resolvedSubjectId(), resolved.playerMessage());
        assertEquals(List.of(expected), evidence.perceivedObjects());
        assertEquals(1, evidence.externalLookupDescriptors().size());
        assertEquals(expected.objectKind().name(), evidence.externalLookupDescriptors().getFirst().objectType());
        assertEquals(expected.registryId(), evidence.externalLookupDescriptors().getFirst().registryId());
    }

    private static void assertAmbiguous(NativeTurnRequest resolved) {
        var evidence = resolved.knowledgeEvidence();
        assertTrue(evidence.resolvedSubjectId().isEmpty());
        assertTrue(evidence.perceivedObjects().isEmpty());
        assertTrue(evidence.externalLookupDescriptors().isEmpty());
        assertTrue(evidence.contextNotices().stream().anyMatch(n -> n.contains("哪一个")));
        assertNull(resolved.pinnedTarget());
    }
}
