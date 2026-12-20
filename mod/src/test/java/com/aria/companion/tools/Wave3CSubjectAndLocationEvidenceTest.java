package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.ObjectTargetingResolver.ResolutionStatus;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingAnalysis;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingIntent;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingResolution;
import com.aria.companion.tools.ObjectTargetingResolver.TargetingScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Wave 3C verification for subject query disambiguation, held-item vs location/identity/command
 * separation, current-location context notices, {@code ITEM_OBSERVED} exclusion from place notices,
 * exploration attachment rules, and nearby-entity phrasing without crosshair wording.
 */
class Wave3CSubjectAndLocationEvidenceTest {
    private static final SessionContext SESSION =
            new SessionContext("sess-w3c-evidence", "save-w3c-evidence", "player-w3c-evidence");

    private final List<LocalModpackKnowledgeService> knowledgeServices = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (LocalModpackKnowledgeService svc : knowledgeServices) {
            try {
                svc.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        knowledgeServices.clear();
    }

    @Test
    void handAnchorDeicticsResolveMainHandWhileExplicitTargetClauseOverridesHeldItem() {
        LocalModpackKnowledgeService knowledge = buildKnowledge();
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> 10_000L, visibility);
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, null, new DefaultExternalKnowledgeLookupService(), exploration);

        // 1. Deictic hand-anchored craft queries with robe held
        TurnGameContextCapture robeContext = contextWithHeldItem(
                "arcane:starweave_robe", "星织法袍", "minecraft:cherry_grove",
                "樱花树林", List.of("村庄"), "正午", "晴朗");
        for (String query : List.of("我手上这个物品怎么合成", "我手上这件法袍怎么合成")) {
            QuestionAnalysis analysis = QuestionAnalyzer.analyze(query, knowledge);
            assertEquals("", analysis.explicitSubjectQuery(),
                    "Deictic hand phrase should defer to held mainHand instead of probing phrase: " + query);
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, query, robeContext);
            assertEquals("arcane:starweave_robe", bundle.resolvedSubjectId(),
                    "Expected mainHand resolution for query: " + query);
            assertFalse(bundle.recipes().isEmpty(), "Expected crafting recipe for held robe: " + query);
            assertEquals("arcane:starweave_robe", bundle.recipes().get(0).outputs().get(0).itemId());
        }

        // 2. Deictic hand-anchored generic weapon craft query with iron sword held
        TurnGameContextCapture swordContext = contextWithHeldItem(
                "minecraft:iron_sword", "铁剑", "minecraft:plains",
                "平原", List.of(), "清晨", "晴朗");
        QuestionAnalysis weaponAnalysis = QuestionAnalyzer.analyze("我手里这把武器怎么造", knowledge);
        assertEquals("", weaponAnalysis.explicitSubjectQuery());
        KnowledgeEvidenceBundle weaponBundle =
                provider.resolveEvidence(SESSION, "我手里这把武器怎么造", swordContext);
        assertEquals("minecraft:iron_sword", weaponBundle.resolvedSubjectId());
        assertFalse(weaponBundle.recipes().isEmpty());
        assertEquals("minecraft:iron_sword", weaponBundle.recipes().get(0).outputs().get(0).itemId());

        // 3. Two-clause query with explicit target ("我拿着铁剑，钻石镐怎么合成") resolves diamond_pickaxe
        KnowledgeEvidenceBundle overrideBundle =
                provider.resolveEvidence(SESSION, "我拿着铁剑，钻石镐怎么合成", swordContext);
        assertEquals("minecraft:diamond_pickaxe", overrideBundle.resolvedSubjectId(),
                "Explicit subject in second clause must resolve to diamond_pickaxe, not held iron_sword");
        assertFalse(overrideBundle.recipes().isEmpty());
        assertEquals("minecraft:diamond_pickaxe", overrideBundle.recipes().get(0).outputs().get(0).itemId());

        // 4. Held-item identification question ("我拿的是啥") -> HELD_ITEM
        TargetingAnalysis heldTargeting = ObjectTargetingResolver.analyze("我拿的是啥");
        assertEquals(TargetingScope.HAND_ONLY, heldTargeting.scope());
        QuestionAnalysis heldAnalysis = QuestionAnalyzer.analyze("我拿的是啥", knowledge);
        assertEquals(QuestionAnalysis.QueryKind.HELD_ITEM, heldAnalysis.kind());
        KnowledgeEvidenceBundle heldBundle = provider.resolveEvidence(SESSION, "我拿的是啥", swordContext);
        assertEquals("HELD_ITEM", heldBundle.queryKind());
        assertEquals("minecraft:iron_sword", heldBundle.resolvedSubjectId());
    }

    @Test
    void nonSubjectQueriesAvoidSubstringQueriesMainHandFallbackAndExplorationDump() {
        LocalModpackKnowledgeService knowledge = buildKnowledge();
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> 20_000L, visibility);
        seedEightExplorationObservations(exploration);
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, null, new DefaultExternalKnowledgeLookupService(), exploration);

        TurnGameContextCapture heldSword = contextWithHeldItem(
                "minecraft:iron_sword", "铁剑", "minecraft:cherry_grove",
                "樱花树林", List.of("村庄"), "正午", "晴朗");

        for (String query : List.of("我们在哪？", "你是谁？", "你在这儿等我一会儿")) {
            QuestionAnalysis analysis = QuestionAnalyzer.analyze(query, knowledge);
            assertEquals("", analysis.explicitSubjectQuery(),
                    () -> "Expected no bogus explicitSubjectQuery for: " + query + ", got " + analysis.explicitSubjectQuery());

            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, query, heldSword);
            assertEquals("", bundle.resolvedSubjectId(),
                    "Non-subject query must not fall back to mainHand iron_sword: " + query);
            assertTrue(bundle.recipes().isEmpty(),
                    "Non-subject query must not attach recipes: " + query);
            assertTrue(bundle.matchedItems().isEmpty(),
                    "Non-subject query must not match held mainHand item: " + query);
            assertTrue(bundle.explorationObservations().isEmpty(),
                    "Non-exploration query must NOT attach historical exploration_observations: " + query);
        }
    }

    @Test
    void locationNoticeFormatsStructuredFactsWithoutCoordsAndFiltersExplorationPlaceSummaries() {
        LocalModpackKnowledgeService knowledge = buildKnowledge();
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> 30_000L, visibility);
        seedMixedExplorationObservations(exploration);
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, null, new DefaultExternalKnowledgeLookupService(), exploration);

        // 1. Occupied structures + time + weather -> single non-duplicated "当前所在：..." notice with zero coords
        TurnGameContextCapture locationCtx = contextWithHeldItem(
                "minecraft:iron_sword", "铁剑", "minecraft:cherry_grove",
                "樱花树林", List.of("村庄", "古代遗迹"), "正午", "晴朗");
        KnowledgeEvidenceBundle whereAmI = provider.resolveEvidence(SESSION, "我们在哪？", locationCtx);
        List<String> locationNotices = whereAmI.contextNotices().stream()
                .filter(n -> n.startsWith("当前所在："))
                .toList();
        assertEquals(1, locationNotices.size(), "Current location notice must be emitted once without duplication");
        String notice = locationNotices.get(0);
        assertTrue(notice.contains("群系=樱花树林"), notice);
        assertTrue(notice.contains("正处于结构=村庄、古代遗迹"), notice);
        assertTrue(notice.contains("时段=正午"), notice);
        assertTrue(notice.contains("天气=晴朗"), notice);
        assertFalse(notice.contains("坐标"), notice);
        assertFalse(notice.matches(".*\\d+\\s*,\\s*\\d+.*"), "Notice must contain zero coordinates: " + notice);

        // Without occupied structure
        TurnGameContextCapture wildernessCtx = contextWithHeldItem(
                "minecraft:iron_sword", "铁剑", "minecraft:plains",
                "平原", List.of(), "夜晚", "雷雨");
        KnowledgeEvidenceBundle wildBundle = provider.resolveEvidence(SESSION, "我们在哪？", wildernessCtx);
        List<String> wildLocationNotices = wildBundle.contextNotices().stream()
                .filter(n -> n.startsWith("当前所在："))
                .toList();
        assertEquals(1, wildLocationNotices.size());
        assertTrue(wildLocationNotices.get(0).contains("当前未处于已知结构内部"), wildLocationNotices.get(0));
        assertTrue(wildLocationNotices.get(0).contains("时段=夜晚"), wildLocationNotices.get(0));
        assertTrue(wildLocationNotices.get(0).contains("天气=雷雨"), wildLocationNotices.get(0));

        // 2. Genuine exploration/advice queries attach exploration_observations and exclude ITEM_OBSERVED from place notice
        for (String explorationQuery : List.of("下一步干什么", "我们之前去过哪")) {
            KnowledgeEvidenceBundle expBundle = provider.resolveEvidence(SESSION, explorationQuery, locationCtx);
            assertFalse(expBundle.explorationObservations().isEmpty(),
                    "Exploration/advice query must attach exploration_observations: " + explorationQuery);
            assertTrue(expBundle.explorationObservations().stream()
                    .anyMatch(o -> o.kind() == ObservationKind.ITEM_OBSERVED));
            List<String> expSummaryNotices = expBundle.contextNotices().stream()
                    .filter(n -> n.contains("樱花树林") || n.contains("平原村庄") || n.contains("探索"))
                    .toList();
            assertFalse(expSummaryNotices.isEmpty(),
                    "Expected place summary notice for exploration query: " + expBundle.contextNotices());
            for (String summaryNotice : expSummaryNotices) {
                assertFalse(summaryNotice.contains("远古遗物_ONLY_ITEM"),
                        "ITEM_OBSERVED must be excluded from place summaryParts notice: " + summaryNotice);
                assertFalse(summaryNotice.contains("arcane:ancient_relic_item"),
                        "ITEM_OBSERVED ID must be excluded from place summaryParts notice: " + summaryNotice);
            }
            long locCount = expBundle.contextNotices().stream().filter(n -> n.startsWith("当前所在：")).count();
            assertEquals(1L, locCount, "Current location notice must never duplicate on exploration queries");
        }
    }

    @Test
    void objectTargetingResolverUsesNearbyEntitiesWordingWithoutCrosshairWord() {
        LocalModpackKnowledgeService knowledge = buildKnowledge();
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge,
                new SaveScopedInventoryService(visibility),
                visibility,
                null,
                new DefaultExternalKnowledgeLookupService(),
                new SaveScopedExplorationService(() -> 40_000L, visibility));

        TargetingAnalysis nearbyWhiteAnalysis = ObjectTargetingResolver.analyze("旁边的白色生物是什么");
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, nearbyWhiteAnalysis.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, nearbyWhiteAnalysis.scope());
        assertEquals(PerceivedObjectKind.ENTITY, nearbyWhiteAnalysis.expectedKind());

        TurnGameContextCapture emptySight = bareContext("none", "", List.of(), null, null);
        TargetingResolution nearbyRes =
                ObjectTargetingResolver.resolve("旁边的白色生物是什么", emptySight, knowledge);
        assertEquals(ResolutionStatus.NO_SIGHT_TARGET, nearbyRes.status());
        assertTrue(nearbyRes.clarificationPrompt().contains("nearby_entities_in_view"),
                "Nearby creature prompt must direct to nearby_entities_in_view, got: " + nearbyRes.clarificationPrompt());
        assertFalse(nearbyRes.clarificationPrompt().contains("准星"),
                "Prompt must never contain 准星: " + nearbyRes.clarificationPrompt());

        KnowledgeEvidenceBundle nearbyBundle =
                provider.resolveEvidence(SESSION, "旁边的白色生物是什么", emptySight);
        for (String notice : nearbyBundle.contextNotices()) {
            assertFalse(notice.contains("准星"), "Context notices must never contain 准星: " + notice);
        }

        // Sweep across all other resolution scenarios to guarantee ZERO "准星" anywhere in ObjectTargetingResolver notices.
        PerceivedObjectSnapshot heldItem = itemSnapshot("minecraft:iron_sword", "铁剑");
        PerceivedObjectSnapshot sightBlock = blockSnapshot("minecraft:furnace", "熔炉");
        PerceivedObjectSnapshot sightEntity = entitySnapshot("minecraft:sheep", "羊");
        List<TargetingResolution> sweep = List.of(
                ObjectTargetingResolver.resolve("What am I looking at?", emptySight, knowledge),
                ObjectTargetingResolver.resolve("我在看什么", emptySight, knowledge),
                ObjectTargetingResolver.resolve("这个方块是什么", emptySight, knowledge),
                ObjectTargetingResolver.resolve("这个生物是什么", bareContext("none", "", List.of("companion_self_excluded"), heldItem, null), knowledge),
                ObjectTargetingResolver.resolve("这是什么", bareContext("none", "", List.of("chunk_unloaded"), null, PerceivedObjectSnapshot.unknown("chunk_unloaded")), knowledge),
                ObjectTargetingResolver.resolve("这是什么", bareContext("block", "minecraft:furnace", List.of(), heldItem, sightBlock), knowledge),
                ObjectTargetingResolver.resolve("这个生物是什么", bareContext("block", "minecraft:furnace", List.of(), heldItem, sightBlock), knowledge),
                ObjectTargetingResolver.resolve("这是什么", bareContext("entity", "minecraft:sheep", List.of(), heldItem, sightEntity), knowledge),
                ObjectTargetingResolver.resolve("我手里是什么", bareContext("entity", "minecraft:sheep", List.of(), null, sightEntity), knowledge),
                ObjectTargetingResolver.resolve("这是什么", bareContext("none", "", List.of(), null, null), knowledge));
        for (TargetingResolution res : sweep) {
            assertFalse(res.clarificationPrompt().contains("准星"),
                    () -> "Found forbidden word 准星 in status=" + res.status() + " prompt=" + res.clarificationPrompt());
        }
    }

    @Test
    void locationQueriesCompoundItemNamesGenericQuestionsAndNearbyDangerNotice() {
        LocalModpackKnowledgeService knowledge = buildKnowledge();
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge,
                new SaveScopedInventoryService(visibility),
                visibility,
                null,
                new DefaultExternalKnowledgeLookupService(),
                new SaveScopedExplorationService(() -> 50_000L, visibility));

        PerceivedObjectSnapshot heldSwordSnap = itemSnapshot("minecraft:iron_sword", "铁剑");
        PerceivedObjectSnapshot grassBlockSnap = blockSnapshot("minecraft:grass_block", "草方块");
        TurnGameContextCapture swordAndGrassCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        HeldItemSnapshot.of("minecraft:iron_sword", "铁剑", 1, 0, 250, List.of(), Map.of()),
                        "minecraft:overworld",
                        1_000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "block",
                "minecraft:grass_block",
                "草方块",
                null,
                null,
                null,
                null,
                null,
                1_000L,
                "minecraft:overworld",
                List.of(),
                heldSwordSnap,
                grassBlockSnap,
                "minecraft:cherry_grove")
                .withLocationContext("樱花树林", List.of("村庄"), "正午", "晴朗");

        // 1. Place / biome queries resolve cleanly as location queries (never HELD_ITEM / ENTITY / SIGHT_ONLY block)
        for (String locQuery : List.of(
                "这个地方是什么", "what is this place", "这个生物群系是什么",
                "what is this structure", "what is this building",
                "what is this dimension", "what is this village")) {
            QuestionAnalysis qAnalysis = QuestionAnalyzer.analyze(locQuery, knowledge);
            assertEquals(QuestionAnalysis.QueryKind.GENERAL_MODPACK, qAnalysis.kind(),
                    () -> "Location query must not classify as HELD_ITEM: " + locQuery);
            assertEquals("", qAnalysis.explicitSubjectQuery(),
                    () -> "Location query must not extract bogus subject: " + locQuery);

            TargetingAnalysis tAnalysis = ObjectTargetingResolver.analyze(locQuery, knowledge);
            assertEquals(TargetingIntent.NON_TARGETING, tAnalysis.intent(),
                    () -> "Location query must be NON_TARGETING: " + locQuery);
            assertEquals(TargetingScope.NONE, tAnalysis.scope(),
                    () -> "Location query must not trigger SIGHT_ONLY or HAND_ONLY: " + locQuery);
            assertNotEquals(PerceivedObjectKind.ENTITY, tAnalysis.expectedKind(),
                    () -> "Location/biome query must never falsely expect ENTITY: " + locQuery);

            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, locQuery, swordAndGrassCtx);
            assertEquals("GENERAL_MODPACK", bundle.queryKind(),
                    () -> "Unexpected queryKind for location query: " + locQuery);
            assertEquals("", bundle.resolvedSubjectId(),
                    () -> "Location query must not resolve to held sword or grass block: " + locQuery);
            assertTrue(bundle.recipes().isEmpty(), () -> "No recipes expected for: " + locQuery);
            assertTrue(bundle.matchedItems().isEmpty(), () -> "No matchedItems expected for: " + locQuery);
            assertTrue(bundle.perceivedObjects().isEmpty(), () -> "No sight block injection expected for: " + locQuery);
            assertTrue(bundle.contextNotices().stream().anyMatch(n -> n.startsWith("当前所在：")),
                    () -> "Expected current location notice for: " + locQuery + ", got " + bundle.contextNotices());
        }

        // 1b. "this villager" must not be swallowed by "this village", and typed entity/block queries inside
        // location-worded phrases still target the sighted object.
        assertFalse(QuestionAnalyzer.isLocationPlaceQuestion("what is this villager"));
        assertEquals(TargetingIntent.IDENTIFY_OBJECT,
                ObjectTargetingResolver.analyze("what is this villager", knowledge).intent());

        TargetingAnalysis placeCreature = ObjectTargetingResolver.analyze("这个地方的这只生物是什么", knowledge);
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, placeCreature.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, placeCreature.scope());
        assertEquals(PerceivedObjectKind.ENTITY, placeCreature.expectedKind());
        PerceivedObjectSnapshot sheepSnap = entitySnapshot("minecraft:sheep", "羊");
        TargetingResolution placeCreatureRes = ObjectTargetingResolver.resolve(
                "这个地方的这只生物是什么",
                bareContext("entity", "minecraft:sheep", List.of(), heldSwordSnap, sheepSnap),
                knowledge);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, placeCreatureRes.status());
        assertEquals("minecraft:sheep", placeCreatureRes.primaryTarget().registryId());

        TargetingAnalysis structureBlock = ObjectTargetingResolver.analyze("这个结构方块是什么", knowledge);
        assertEquals(TargetingIntent.IDENTIFY_OBJECT, structureBlock.intent());
        assertEquals(TargetingScope.SIGHT_ONLY, structureBlock.scope());
        assertEquals(PerceivedObjectKind.BLOCK, structureBlock.expectedKind());
        PerceivedObjectSnapshot structureBlockSnap = blockSnapshot("minecraft:structure_block", "结构方块");
        TargetingResolution structureBlockRes = ObjectTargetingResolver.resolve(
                "这个结构方块是什么",
                bareContext("block", "minecraft:structure_block", List.of(), heldSwordSnap, structureBlockSnap),
                knowledge);
        assertEquals(ResolutionStatus.RESOLVED_SIGHT_TARGET, structureBlockRes.status());
        assertEquals("minecraft:structure_block", structureBlockRes.primaryTarget().registryId());

        // 2. Compound Chinese nouns ("物品展示框", "工具台") stay intact even with "这个..." prefix
        List<String[]> compoundCases = List.of(
                new String[] {"物品展示框怎么合成", "物品展示框", "minecraft:item_frame"},
                new String[] {"这个物品展示框怎么合成", "物品展示框", "minecraft:item_frame"},
                new String[] {"我拿着铁剑，这个物品展示框怎么合成", "物品展示框", "minecraft:item_frame"},
                new String[] {"这个工具台怎么合成", "工具台", "arcane:tool_bench"});
        for (String[] testCase : compoundCases) {
            String query = testCase[0];
            String expectedSubject = testCase[1];
            String expectedItemId = testCase[2];
            QuestionAnalysis analysis = QuestionAnalyzer.analyze(query, knowledge);
            assertEquals(expectedSubject, analysis.explicitSubjectQuery(),
                    () -> "Compound noun chopped or misresolved for: " + query);
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, query, swordAndGrassCtx);
            assertEquals(expectedItemId, bundle.resolvedSubjectId(),
                    () -> "Expected resolvedSubjectId=" + expectedItemId + " for: " + query);
            assertFalse(bundle.recipes().isEmpty(), () -> "Expected recipe for: " + query);
            assertEquals(expectedItemId, bundle.recipes().get(0).outputs().get(0).itemId());
        }

        // 3. Bare "拿什么..." practical advice queries do NOT classify as HELD_ITEM / HAND_ONLY
        for (String nonHeldQuery : List.of("拿什么喂牛", "打末影龙拿什么武器")) {
            QuestionAnalysis qa = QuestionAnalyzer.analyze(nonHeldQuery, knowledge);
            assertNotEquals(QuestionAnalysis.QueryKind.HELD_ITEM, qa.kind(),
                    () -> "Practical advice query must not classify as HELD_ITEM: " + nonHeldQuery);
            TargetingAnalysis ta = ObjectTargetingResolver.analyze(nonHeldQuery, knowledge);
            assertNotEquals(TargetingScope.HAND_ONLY, ta.scope(),
                    () -> "Practical advice query must not target HAND_ONLY: " + nonHeldQuery);
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, nonHeldQuery, swordAndGrassCtx);
            assertNotEquals("HELD_ITEM", bundle.queryKind(),
                    () -> "Bundle queryKind must not be HELD_ITEM: " + nonHeldQuery);
            assertEquals("", bundle.resolvedSubjectId(),
                    () -> "Bundle must not resolve to held iron_sword: " + nonHeldQuery);
        }

        // 4. "Stay here with me" must NOT fuzzy-match "Minecart with Chest"
        QuestionAnalysis stayAnalysis = QuestionAnalyzer.analyze("Stay here with me", knowledge);
        assertEquals("", stayAnalysis.explicitSubjectQuery());
        KnowledgeEvidenceBundle stayBundle = provider.resolveEvidence(SESSION, "Stay here with me", swordAndGrassCtx);
        assertEquals("", stayBundle.resolvedSubjectId());
        assertTrue(stayBundle.matchedItems().isEmpty(), "Must not match Minecart with Chest: " + stayBundle.matchedItems());
        assertTrue(stayBundle.recipes().isEmpty());

        // 5. "How do I craft a mythical sword?" preserves "mythical sword" without falling back to registered swords
        var swordHit = knowledge.inspectItem("sword", 1);
        assertFalse(swordHit.items().isEmpty());
        assertTrue(KnowledgeTextNormalizer.scoreItemMatch("sword", swordHit.items().get(0)) >= 700,
                "Expected registered English sword to score >= 700 for sub-phrase 'sword'");
        QuestionAnalysis mythicalAnalysis = QuestionAnalyzer.analyze("How do I craft a mythical sword?", knowledge);
        assertEquals(QuestionAnalysis.QueryKind.CRAFTING_RECIPE, mythicalAnalysis.kind());
        assertEquals("mythical sword", mythicalAnalysis.explicitSubjectQuery());
        TargetingAnalysis mythicalTargeting =
                ObjectTargetingResolver.analyze("How do I craft a mythical sword?", knowledge);
        assertEquals("mythical sword", mythicalTargeting.explicitSubjectQuery());

        // 6. "旁边的白色生物危险吗" while aiming at grass block includes nearby_entities_in_view guidance and zero "准星"/"前方"
        TurnGameContextCapture grassAimOnly = bareContext(
                "block", "minecraft:grass_block", List.of(), null, grassBlockSnap);
        KnowledgeEvidenceBundle nearbyDanger =
                provider.resolveEvidence(SESSION, "旁边的白色生物危险吗", grassAimOnly);
        assertTrue(nearbyDanger.contextNotices().stream().anyMatch(n -> n.contains("nearby_entities_in_view")),
                "Expected nearby_entities_in_view guidance notice, got " + nearbyDanger.contextNotices());
        for (String notice : nearbyDanger.contextNotices()) {
            assertFalse(notice.contains("准星"), "Notice must not contain 准星: " + notice);
            assertFalse(notice.contains("前方"), "Notice must not contain 前方: " + notice);
        }
    }

    private LocalModpackKnowledgeService buildKnowledge() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:iron_sword", "minecraft", "iron_sword", "铁剑", "", List.of(), true),
                new ItemIdentity("minecraft:diamond_sword", "minecraft", "diamond_sword", "Diamond Sword", "", List.of(), true),
                new ItemIdentity("minecraft:diamond_pickaxe", "minecraft", "diamond_pickaxe", "钻石镐", "", List.of(), true),
                new ItemIdentity("arcane:starweave_robe", "arcane", "starweave_robe", "星织法袍", "", List.of(), true),
                new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true),
                new ItemIdentity("minecraft:diamond", "minecraft", "diamond", "钻石", "", List.of(), true),
                new ItemIdentity("minecraft:stick", "minecraft", "stick", "木棍", "", List.of(), true),
                new ItemIdentity("minecraft:string", "minecraft", "string", "线", "", List.of(), true),
                new ItemIdentity("minecraft:gold_ingot", "minecraft", "gold_ingot", "金锭", "", List.of(), true),
                new ItemIdentity("minecraft:furnace", "minecraft", "furnace", "熔炉", "", List.of(), true),
                new ItemIdentity("minecraft:item_frame", "minecraft", "item_frame", "物品展示框", "", List.of(), true),
                new ItemIdentity("minecraft:leather", "minecraft", "leather", "皮革", "", List.of(), true),
                new ItemIdentity("arcane:tool_bench", "arcane", "tool_bench", "工具台", "", List.of(), true),
                new ItemIdentity("minecraft:chest_minecart", "minecraft", "chest_minecart", "Minecart with Chest", "", List.of(), true),
                new ItemIdentity("minecraft:grass_block", "minecraft", "grass_block", "草方块", "", List.of(), true));

        List<RecipeRecord> recipes = List.of(
                shapedRecipe(
                        "minecraft:iron_sword",
                        "minecraft:iron_sword",
                        "铁剑",
                        List.of(
                                itemSlot(0, "minecraft:iron_ingot", "铁锭", 2),
                                itemSlot(1, "minecraft:stick", "木棍", 1))),
                shapedRecipe(
                        "minecraft:diamond_pickaxe",
                        "minecraft:diamond_pickaxe",
                        "钻石镐",
                        List.of(
                                itemSlot(0, "minecraft:diamond", "钻石", 3),
                                itemSlot(1, "minecraft:stick", "木棍", 2))),
                shapedRecipe(
                        "arcane:starweave_robe",
                        "arcane:starweave_robe",
                        "星织法袍",
                        List.of(
                                itemSlot(0, "minecraft:string", "线", 4),
                                itemSlot(1, "minecraft:gold_ingot", "金锭", 2))),
                shapedRecipe(
                        "minecraft:item_frame",
                        "minecraft:item_frame",
                        "物品展示框",
                        List.of(
                                itemSlot(0, "minecraft:stick", "木棍", 8),
                                itemSlot(1, "minecraft:leather", "皮革", 1))),
                shapedRecipe(
                        "arcane:tool_bench",
                        "arcane:tool_bench",
                        "工具台",
                        List.of(
                                itemSlot(0, "minecraft:iron_ingot", "铁锭", 4),
                                itemSlot(1, "minecraft:stick", "木棍", 4))));

        RuntimeKnowledgeCapture capture = new RuntimeKnowledgeCapture(
                1L, 1_000_000L, items, Map.of(), recipes, List.of(), true, List.of(), List.of());
        LocalModpackKnowledgeService service = new LocalModpackKnowledgeService(capture);
        knowledgeServices.add(service);
        return service;
    }

    private static RecipeRecord shapedRecipe(
            String id, String outputId, String outputDisplay, List<RecipeIngredientSpec> inputs) {
        return new RecipeRecord(
                id,
                "minecraft:crafting_shaped",
                id.substring(0, id.indexOf(':')),
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                inputs,
                List.of(new RecipeOutputSpec(outputId, outputDisplay, 1, Map.of(), false)),
                false,
                false,
                List.of(),
                "test_recipe");
    }

    private static RecipeIngredientSpec itemSlot(int slot, String id, String name, int count) {
        return new RecipeIngredientSpec(
                slot,
                RecipeIngredientSpec.KIND_ITEM,
                "",
                List.of(IngredientAlternative.of(id, name)),
                count,
                false,
                "",
                name);
    }

    private static TurnGameContextCapture contextWithHeldItem(
            String itemId,
            String displayName,
            String biomeId,
            String biomeDisplay,
            List<String> structures,
            String timeOfDay,
            String weather) {
        HeldItemSnapshot held = HeldItemSnapshot.of(itemId, displayName, 1, 0, 250, List.of(), Map.of());
        PerceivedObjectSnapshot heldSnap = itemSnapshot(itemId, displayName);
        return new TurnGameContextCapture(
                MainHandCaptureResult.of(held, "minecraft:overworld", 1_000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                1_000L,
                "minecraft:overworld",
                List.of(),
                heldSnap,
                null,
                biomeId)
                .withLocationContext(biomeDisplay, structures, timeOfDay, weather);
    }

    private static TurnGameContextCapture bareContext(
            String targetKind,
            String targetId,
            List<String> unknownFields,
            PerceivedObjectSnapshot held,
            PerceivedObjectSnapshot targeted) {
        return new TurnGameContextCapture(
                held == null
                        ? MainHandCaptureResult.empty("minecraft:overworld", 1_000L)
                        : MainHandCaptureResult.of(
                                HeldItemSnapshot.of(held.registryId(), held.displayName(), 1, 0, 250, List.of(), Map.of()),
                                "minecraft:overworld",
                                1_000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                targetKind,
                targetId,
                targeted == null ? "" : targeted.displayName(),
                null,
                null,
                null,
                null,
                null,
                1_000L,
                "minecraft:overworld",
                unknownFields,
                held,
                targeted,
                "minecraft:plains");
    }

    private static PerceivedObjectSnapshot itemSnapshot(String id, String name) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM, id, "", name, "",
                ModOwnershipResolution.unknown("test"),
                List.of(), 1, 0, 250, List.of(), Map.of(), "", "",
                null, null, PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                EvidenceStatus.VERIFIED_CURRENT, 1, List.of());
    }

    private static PerceivedObjectSnapshot blockSnapshot(String id, String name) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK, id, "", name, "",
                ModOwnershipResolution.unknown("test"),
                List.of(), 0, 0, 0, List.of(), Map.of(), "", "",
                null, null, PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                EvidenceStatus.UNKNOWN, null, List.of());
    }

    private static PerceivedObjectSnapshot entitySnapshot(String id, String name) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY, id, "", name, "",
                ModOwnershipResolution.unknown("test"),
                List.of(), 0, 0, 0, List.of(), Map.of(), "", "右侧，约 3 格",
                8.0D, 8.0D, PerceivedObjectSnapshot.AGGRESSION_PASSIVE,
                EvidenceStatus.UNKNOWN, null, List.of());
    }

    private static void seedEightExplorationObservations(SaveScopedExplorationService service) {
        for (int i = 0; i < 8; i++) {
            service.recordObservation(SESSION, new ExplorationObservation(
                    ObservationKind.STRUCTURE_OBSERVED,
                    "minecraft:landmark_" + i,
                    "遗迹_" + i,
                    "minecraft",
                    "minecraft:overworld",
                    "minecraft:plains",
                    EncounterState.VISITED,
                    VisibilityLevel.PUBLIC,
                    10_000L + i,
                    10_000L + i,
                    1,
                    ""));
        }
    }

    private static void seedMixedExplorationObservations(SaveScopedExplorationService service) {
        service.recordObservation(SESSION, new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED,
                "arcane:ancient_relic_item",
                "远古遗物_ONLY_ITEM",
                "arcane",
                "minecraft:overworld",
                "minecraft:cherry_grove",
                EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC,
                20_001L,
                20_001L,
                1,
                ""));
        service.recordObservation(SESSION, new ExplorationObservation(
                ObservationKind.BIOME_VISITED,
                "minecraft:cherry_grove",
                "樱花树林",
                "minecraft",
                "minecraft:overworld",
                "minecraft:cherry_grove",
                EncounterState.VISITED,
                VisibilityLevel.PUBLIC,
                20_002L,
                20_002L,
                1,
                ""));
        service.recordObservation(SESSION, new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED,
                "minecraft:village_plains",
                "平原村庄",
                "minecraft",
                "minecraft:overworld",
                "minecraft:plains",
                EncounterState.VISITED,
                VisibilityLevel.PUBLIC,
                20_003L,
                20_003L,
                1,
                ""));
    }
}
