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

    private LocalModpackKnowledgeService buildKnowledge() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:iron_sword", "minecraft", "iron_sword", "铁剑", "", List.of(), true),
                new ItemIdentity("minecraft:diamond_pickaxe", "minecraft", "diamond_pickaxe", "钻石镐", "", List.of(), true),
                new ItemIdentity("arcane:starweave_robe", "arcane", "starweave_robe", "星织法袍", "", List.of(), true),
                new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true),
                new ItemIdentity("minecraft:diamond", "minecraft", "diamond", "钻石", "", List.of(), true),
                new ItemIdentity("minecraft:stick", "minecraft", "stick", "木棍", "", List.of(), true),
                new ItemIdentity("minecraft:string", "minecraft", "string", "线", "", List.of(), true),
                new ItemIdentity("minecraft:gold_ingot", "minecraft", "gold_ingot", "金锭", "", List.of(), true),
                new ItemIdentity("minecraft:furnace", "minecraft", "furnace", "熔炉", "", List.of(), true));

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
                                itemSlot(1, "minecraft:gold_ingot", "金锭", 2))));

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
