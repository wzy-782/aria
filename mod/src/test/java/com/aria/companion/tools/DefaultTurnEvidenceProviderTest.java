package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DefaultTurnEvidenceProviderTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-t1", "save-alpha", "player-uuid-1");

    private LocalModpackKnowledgeService knowledgeService;
    private StubInventoryService inventoryService;
    private DefaultInformationVisibilityPolicy visibilityPolicy;

    @BeforeEach
    void setUp() {
        List<ItemIdentity> items = new ArrayList<>();
        items.add(new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of("c:ingots/iron"), true));
        items.add(new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true));
        items.add(new ItemIdentity("minecraft:birch_planks", "minecraft", "birch_planks", "白桦木板", "", List.of("minecraft:planks"), true));
        items.add(new ItemIdentity("minecraft:shield", "minecraft", "shield", "盾牌", "", List.of(), true));
        items.add(new ItemIdentity("minecraft:potion", "minecraft", "potion", "治疗药水", "", List.of(), true));
        items.add(new ItemIdentity("create:brass_hand", "create", "brass_hand", "黄铜手部零件", "", List.of(), true));
        items.add(new ItemIdentity("create:deployer", "create", "deployer", "机械手", "", List.of(), true));
        // Add 100 extra items to prove bounded context never dumps full registry
        for (int i = 0; i < 100; i++) {
            items.add(new ItemIdentity("extra:item_" + i, "extra", "item_" + i, "Extra " + i, "", List.of(), true));
        }

        RecipeRecord shieldRecipe = new RecipeRecord(
                "minecraft:shield",
                "minecraft:crafting_shaped",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks",
                                List.of(
                                        IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                        IngredientAlternative.of("minecraft:birch_planks", "白桦木板")),
                                1),
                        RecipeIngredientSpec.tag(1, "minecraft:planks",
                                List.of(
                                        IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                        IngredientAlternative.of("minecraft:birch_planks", "白桦木板")),
                                5),
                        RecipeIngredientSpec.item(2, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        RecipeRecord deployerRecipe = new RecipeRecord(
                "create:crafting/kinetics/deployer",
                "minecraft:crafting_shaped",
                "create",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "create:brass_hand", "黄铜手部零件", 1)),
                List.of(RecipeOutputSpec.of("create:deployer", "机械手", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        knowledgeService = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                Map.of(
                        "minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks"),
                        "synthetic:empty_tag", List.of()),
                List.of(shieldRecipe, deployerRecipe),
                List.of(),
                true,
                List.of()));
        inventoryService = new StubInventoryService();
        visibilityPolicy = new DefaultInformationVisibilityPolicy();
    }

    @AfterEach
    void tearDown() {
        knowledgeService.shutdown();
    }

    @Test
    void answersAllRepresentativeQuestionsInEnglishAndChineseWithBoundedEvidence() {
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledgeService,
                inventoryService,
                visibilityPolicy,
                (sess, msg, ctx) -> List.of(
                        ProgressionEntry.publicEntry("q-pub", "ftbquests", "制作盾牌", "保护自己", false, List.of("minecraft:bread"), List.of()),
                        ProgressionEntry.hidden("q-secret", "ftbquests"),
                        ProgressionEntry.unknown("q-unk", "ftbquests", "secret_chapter_locked")));

        // Carried: 2 oak_planks + 3 birch_planks (5 planks total), 0 iron_ingot, 1 brass_hand in main hand, 2 distinct potions
        ItemStackData heldBrassHand = ItemStackData.of("create:brass_hand", "黄铜手部零件", 1, 0, 0, List.of(), Map.of());
        ItemStackData healingPotion = ItemStackData.of(
                "minecraft:potion", "治疗药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        ItemStackData poisonPotion = ItemStackData.of(
                "minecraft:potion", "剧毒药水", 2, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));

        ContainerIdentity histChestId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 10, 64, 10, "minecraft:chest", "矿石箱");
        ObservedContainerRecord histChest = ObservedContainerRecord.historical(
                histChestId, 1_765_799_000_000L,
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of())));
        inventoryService.putContainer(histChest);

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(heldBrassHand.toHeldItemSnapshot(), "minecraft:overworld", 1_765_800_001_000L),
                null,
                List.of(),
                List.of(
                        heldBrassHand,
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 2, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:birch_planks", "白桦木板", 3, 0, 0, List.of(), Map.of()),
                        healingPotion,
                        poisonPotion),
                EvidenceStatus.VERIFIED_CURRENT,
                "block",
                "minecraft:chest",
                "矿石箱",
                10, 64, 10,
                histChestId,
                null,
                1_765_800_001_000L,
                "minecraft:overworld",
                List.of());

        // 1. "What am I holding?" / "我在拿什么？"
        KnowledgeEvidenceBundle heldEn = provider.resolveEvidence(SESSION, "What am I holding?", ctx);
        assertEquals("HELD_ITEM", heldEn.queryKind());
        assertEquals("create:brass_hand", heldEn.resolvedSubjectId());
        assertEquals(1, heldEn.publicProgression().size());
        assertTrue(heldEn.hasUnknownVisibilityProgression());

        // 2. "What is this item used for?" / "这个有什么用？"
        KnowledgeEvidenceBundle usesZh = provider.resolveEvidence(SESSION, "这个有什么用？", ctx);
        assertEquals("ITEM_USES", usesZh.queryKind());
        assertEquals("create:brass_hand", usesZh.resolvedSubjectId());
        assertFalse(usesZh.usages().isEmpty());
        assertEquals("create:crafting/kinetics/deployer", usesZh.usages().get(0).recipeId());

        // 3. "How do I craft minecraft:shield?" & 4. "做盾牌还差什么材料？"
        KnowledgeEvidenceBundle craftZh = provider.resolveEvidence(SESSION, "做盾牌还差什么材料？", ctx);
        assertEquals("MATERIAL_SHORTFALL", craftZh.queryKind());
        assertEquals("minecraft:shield", craftZh.resolvedSubjectId());
        assertEquals(2, craftZh.shortfalls().size());

        MaterialShortfallEntry planksShortfall = craftZh.shortfalls().stream()
                .filter(s -> "#minecraft:planks".equals(s.requiredItemOrTag()))
                .findFirst().orElseThrow();
        assertEquals(6, planksShortfall.requiredCount());
        assertEquals(5, planksShortfall.verifiedCarriedCount());
        assertEquals(1, planksShortfall.missingFromCarried());

        MaterialShortfallEntry ironShortfall = craftZh.shortfalls().stream()
                .filter(s -> "minecraft:iron_ingot".equals(s.requiredItemOrTag()))
                .findFirst().orElseThrow();
        assertEquals(1, ironShortfall.requiredCount());
        // Historical chest has 4 iron_ingot, but verified carried is 0 -> missingFromCarried MUST be 1!
        assertEquals(0, ironShortfall.verifiedCarriedCount());
        assertEquals(4, ironShortfall.historicalObservedCount());
        assertEquals(1, ironShortfall.missingFromCarried());

        // 5. "How many iron ingots do I have?" / "我有多少个治疗药水？"
        KnowledgeEvidenceBundle countEn = provider.resolveEvidence(SESSION, "How many iron ingots do I have?", ctx);
        assertEquals("ITEM_COUNT", countEn.queryKind());
        assertEquals("minecraft:iron_ingot", countEn.resolvedSubjectId());
        assertFalse(countEn.relevantItemCounts().isEmpty());
        assertEquals(0, countEn.relevantItemCounts().get(0).verifiedCarriedCount());
        assertEquals(4, countEn.relevantItemCounts().get(0).historicalObservedStorageCount());

        KnowledgeEvidenceBundle potionCount = provider.resolveEvidence(SESSION, "我有多少个治疗药水？", ctx);
        assertEquals(2, potionCount.relevantItemCounts().size(), "Component-sensitive potions must remain distinct");

        // 6. "What useful items are in this chest?" (historical chest preserves HISTORICAL_OBSERVATION)
        KnowledgeEvidenceBundle chestEn = provider.resolveEvidence(SESSION, "What useful items are in this chest?", ctx);
        assertEquals("CHEST_CONTENTS", chestEn.queryKind());
        assertEquals(EvidenceStatus.HISTORICAL_OBSERVATION, chestEn.dataFreshness().status());
        assertEquals(1, chestEn.relevantContainers().size());

        // Verify strict caps: 100 extra items never dumped
        assertTrue(heldEn.matchedItems().size() <= KnowledgeEvidenceBundle.MAX_MATCHED_ITEMS);
        assertTrue(craftZh.recipes().size() <= KnowledgeEvidenceBundle.MAX_RECIPES);
    }

    @Test
    void blocksUnopenedLootChestAndPreservesUnknownShortfallsWithoutCollapsingToZero() {
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledgeService, inventoryService, visibilityPolicy);

        ContainerIdentity lootId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 99, 40, 99, "minecraft:chest", "Loot");
        // Even if someone stored an observed container with loot restriction, unopened loot must never expose stacks
        ObservedContainerRecord unopenedLoot = ObservedContainerRecord.unknown(
                lootId, null, "unopened_loot_container_restricted", List.of());
        inventoryService.putContainer(unopenedLoot);

        TurnGameContextCapture unknownCtx = new TurnGameContextCapture(
                MainHandCaptureResult.unavailable("server_unavailable"),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.UNKNOWN,
                "block",
                "minecraft:chest",
                "Loot",
                99, 40, 99,
                lootId,
                null,
                1_765_800_002_000L,
                "minecraft:overworld",
                List.of("carried_inventory_unavailable", "unopened_loot_container_restricted"));

        KnowledgeEvidenceBundle lootBundle = provider.resolveEvidence(
                SESSION, "这个箱子里有什么有用的东西？", unknownCtx);
        assertEquals(EvidenceStatus.UNKNOWN, lootBundle.dataFreshness().status());
        assertTrue(lootBundle.relevantContainers().isEmpty(), "Unopened loot chest must be filtered out");
        assertTrue(lootBundle.relevantItemCounts().isEmpty());
        assertTrue(lootBundle.unknownReasons().contains("unopened_loot_container_restricted"));

        // Unknown carried inventory must NEVER silently collapse missingFromCarried to 0!
        KnowledgeEvidenceBundle unknownShortfall = provider.resolveEvidence(
                SESSION, "How do I craft minecraft:shield?", unknownCtx);
        assertFalse(unknownShortfall.shortfalls().isEmpty());
        for (MaterialShortfallEntry entry : unknownShortfall.shortfalls()) {
            assertNull(entry.verifiedCarriedCount());
            assertNull(entry.missingFromCarried());
            assertTrue(entry.hasUnknownStorage());
        }

        // Held item when main hand is UNKNOWN must report UNKNOWN, never EMPTY
        KnowledgeEvidenceBundle unknownHeld = provider.resolveEvidence(SESSION, "我在拿什么？", unknownCtx);
        assertEquals(EvidenceStatus.UNKNOWN, unknownHeld.dataFreshness().status());
        assertTrue(unknownHeld.unknownReasons().contains("main_hand_unknown"));
    }

    @Test
    void separatesOpenVerifiedStorageFromHistoricalAndHandlesEmptyHandAndUnloadedChunk() {
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledgeService,
                inventoryService,
                visibilityPolicy);

        ContainerIdentity openChestId = ContainerIdentity.doubleChest(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                20, 64, 20, 21, 64, 20, "minecraft:chest", "工坊双箱");
        ObservedContainerRecord openChest = ObservedContainerRecord.verifiedCurrent(
                openChestId, 2_000_000L,
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 2, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of())));

        ContainerIdentity histChestId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                10, 64, 10, "minecraft:chest", "矿石箱");
        ObservedContainerRecord histChest = ObservedContainerRecord.historical(
                histChestId, 1_500_000L,
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of())));
        inventoryService.putContainer(histChest);

        // Player carries only 1 iron ingot, empty main hand, looking into openChest
        TurnGameContextCapture openCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                null,
                List.of(),
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "block",
                "minecraft:chest",
                "工坊双箱",
                20, 64, 20,
                openChestId,
                openChest,
                2_000_000L,
                "minecraft:overworld",
                List.of());

        // 1. Confirmed empty main hand stays VERIFIED_CURRENT and notifies empty
        KnowledgeEvidenceBundle emptyHandBundle = provider.resolveEvidence(SESSION, "What am I holding?", openCtx);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, emptyHandBundle.dataFreshness().status());
        assertTrue(emptyHandBundle.contextNotices().stream().anyMatch(n -> n.contains("空手")));

        // 2. Throwing progression supplier degrades safely without breaking held-item check
        DefaultTurnEvidenceProvider failingProgProvider = new DefaultTurnEvidenceProvider(
                knowledgeService,
                inventoryService,
                visibilityPolicy,
                (s, m, c) -> {
                    throw new IllegalStateException("ftbquests_bridge_error");
                });
        KnowledgeEvidenceBundle degradedBundle = failingProgProvider.resolveEvidence(SESSION, "What am I holding?", openCtx);
        assertEquals(EvidenceStatus.INCOMPLETE, degradedBundle.dataFreshness().status());
        assertTrue(degradedBundle.hasUnknownVisibilityProgression());
        assertTrue(degradedBundle.unknownReasons().contains("progression_query_failed"));

        // 3. Shortfall separates carried (1), verified open accessible (3), historical (4), missingFromCarried (0!)
        KnowledgeEvidenceBundle craftShield = provider.resolveEvidence(SESSION, "How do I craft minecraft:shield?", openCtx);
        MaterialShortfallEntry ironEntry = craftShield.shortfalls().stream()
                .filter(s -> "minecraft:iron_ingot".equals(s.requiredItemOrTag()))
                .findFirst().orElseThrow();
        assertEquals(1, ironEntry.verifiedCarriedCount());
        assertEquals(3, ironEntry.verifiedAccessibleCount());
        assertEquals(4, ironEntry.historicalObservedCount());
        assertEquals(0, ironEntry.missingFromCarried());

        // 3. Live open chest contents query returns VERIFIED_CURRENT
        KnowledgeEvidenceBundle openChestBundle = provider.resolveEvidence(SESSION, "这个箱子里有什么有用的东西？", openCtx);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, openChestBundle.dataFreshness().status());
        assertEquals(1, openChestBundle.relevantContainers().size());
        assertEquals(1, openChestBundle.relevantItemCounts().size());
        assertEquals(3, openChestBundle.relevantItemCounts().get(0).verifiedAccessibleStorageCount());

        // 4. Unloaded chunk chest stays UNKNOWN with empty stacks
        ContainerIdentity unloadedId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                900, 64, 900, "minecraft:chest", "远方箱子");
        inventoryService.putContainer(ObservedContainerRecord.unknown(unloadedId, 1_000_000L, "chunk_unloaded", List.of()));
        TurnGameContextCapture unloadedCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "block", "minecraft:chest", "远方箱子", 900, 64, 900,
                unloadedId, null, 2_000_000L, "minecraft:overworld", List.of());
        KnowledgeEvidenceBundle unloadedBundle = provider.resolveEvidence(SESSION, "What useful items are in this chest?", unloadedCtx);
        assertEquals(EvidenceStatus.UNKNOWN, unloadedBundle.dataFreshness().status());
        assertTrue(unloadedBundle.unknownReasons().contains("chunk_unloaded"));
        assertEquals(1, unloadedBundle.relevantContainers().size());
        assertTrue(unloadedBundle.relevantContainers().get(0).stacks().isEmpty());

        // Test tag count, verified empty tag, unresolved tag, and incomplete tag semantics
        KnowledgeEvidenceBundle tagCountBundle = provider.resolveEvidence(
                SESSION, "How many #minecraft:planks do I have?",
                new TurnGameContextCapture(
                        MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                        null, List.of(),
                        List.of(
                                ItemStackData.of("minecraft:oak_planks", "橡木木板", 2, 0, 0, List.of(), Map.of()),
                                ItemStackData.of("minecraft:birch_planks", "白桦木板", 3, 0, 0, List.of(), Map.of())),
                        EvidenceStatus.VERIFIED_CURRENT,
                        "none", "", "", null, null, null, null, null, 2_000_000L, "minecraft:overworld", List.of()));
        assertEquals("ITEM_COUNT", tagCountBundle.queryKind());
        assertEquals("#minecraft:planks", tagCountBundle.resolvedSubjectId());
        assertEquals(1, tagCountBundle.relevantItemCounts().size());
        assertEquals(5, tagCountBundle.relevantItemCounts().get(0).verifiedCarriedCount());

        KnowledgeEvidenceBundle emptyTagBundle = provider.resolveEvidence(
                SESSION, "How many #synthetic:empty_tag do I have?", openCtx);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, emptyTagBundle.dataFreshness().status());
        assertEquals(1, emptyTagBundle.relevantItemCounts().size());
        assertEquals(0, emptyTagBundle.relevantItemCounts().get(0).verifiedCarriedCount());
        assertFalse(emptyTagBundle.relevantItemCounts().get(0).hasUnknownSources());

        KnowledgeEvidenceBundle unresolvedTagBundle = provider.resolveEvidence(
                SESSION, "How many #synthetic:does_not_exist do I have?", openCtx);
        assertEquals(EvidenceStatus.UNKNOWN, unresolvedTagBundle.dataFreshness().status());
        assertEquals(1, unresolvedTagBundle.relevantItemCounts().size());
        assertNull(unresolvedTagBundle.relevantItemCounts().get(0).verifiedCarriedCount());
        assertTrue(unresolvedTagBundle.relevantItemCounts().get(0).hasUnknownSources());
        assertTrue(unresolvedTagBundle.unknownReasons().stream().anyMatch(r -> r.contains("unresolved_tag")));

        // 6. Null session degrades cleanly to UNKNOWN
        KnowledgeEvidenceBundle nullSessionBundle = provider.resolveEvidence(null, "What am I holding?", openCtx);
        assertEquals(EvidenceStatus.UNKNOWN, nullSessionBundle.dataFreshness().status());
        assertTrue(nullSessionBundle.unknownReasons().contains("session_null"));
    }

    @Test
    void enforcesComponentSensitiveMatchingInRecipeShortfalls() {
        RecipeRecord elixirRecipe = new RecipeRecord(
                "mod:healing_elixir",
                "minecraft:crafting_shapeless",
                "mod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(new RecipeIngredientSpec(
                        0, RecipeIngredientSpec.KIND_ITEM, null,
                        List.of(new IngredientAlternative(
                                "minecraft:potion",
                                "治疗药水",
                                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")))),
                        1, false, "", "strong_healing")),
                List.of(RecipeOutputSpec.of("mod:healing_elixir", "治疗灵药", 1)),
                false, false, List.of(), "minecraft_recipe_manager");

        LocalModpackKnowledgeService potionKnowledge = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_000_000L,
                List.of(
                        new ItemIdentity("mod:healing_elixir", "mod", "healing_elixir", "治疗灵药", "", List.of(), true),
                        new ItemIdentity("minecraft:potion", "minecraft", "potion", "药水", "", List.of(), true)),
                Map.of(), List.of(elixirRecipe), List.of(), true, List.of()));
        try {
            DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                    potionKnowledge, inventoryService, visibilityPolicy);
            // Player carries 2 POISON potions, 0 STRONG_HEALING potions -> missingFromCarried MUST be 1!
            TurnGameContextCapture ctx = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 1_000_000L),
                    null, List.of(),
                    List.of(ItemStackData.of(
                            "minecraft:potion", "剧毒药水", 2, 0, 0, List.of(),
                            Map.of("potion", Map.of("potion_id", "minecraft:poison")))),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null, 1_000_000L, "minecraft:overworld", List.of());

            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, "怎么做mod:healing_elixir？", ctx);
            assertEquals(1, bundle.shortfalls().size());
            MaterialShortfallEntry entry = bundle.shortfalls().get(0);
            assertEquals(0, entry.verifiedCarriedCount());
            assertEquals(1, entry.missingFromCarried());
        } finally {
            potionKnowledge.shutdown();
        }
    }

    @Test
    void p1002_resolvesCompleteSyntheticTagsAtSizes65_129_256_1000ForCountShortfallAndContainers() {
        int[] sizes = {65, 129, 256, 1000};
        assertAll(
                () -> verifyTailTagMembershipResolution(sizes[0]),
                () -> verifyTailTagMembershipResolution(sizes[1]),
                () -> verifyTailTagMembershipResolution(sizes[2]),
                () -> verifyTailTagMembershipResolution(sizes[3]));
    }

    private void verifyTailTagMembershipResolution(int size) {
        String tagId = "synthetic:tag_" + size;
        String outputId = "synthetic:output_" + size;
        List<ItemIdentity> items = new ArrayList<>(size + 1);
        List<String> members = new ArrayList<>(size);
        for (int i = 1; i <= size; i++) {
            String itemId = String.format("synthetic:member_%d_%04d", size, i);
            items.add(new ItemIdentity(itemId, "synthetic", "member_" + size + "_" + i, "Member " + i, "", List.of(tagId), true));
            members.add(itemId);
        }
        items.add(new ItemIdentity(outputId, "synthetic", "output_" + size, "Output " + size, "", List.of(), true));
        String tailItemId = members.get(size - 1);

        // Simulate real runtime capture where RecipeIngredientSpec tag display alternatives are empty or capped <= 128
        RecipeRecord recipe = new RecipeRecord(
                "synthetic:recipe_" + size,
                "minecraft:crafting_shapeless",
                "synthetic",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.tag(0, tagId, List.of(), 3)),
                List.of(RecipeOutputSpec.of(outputId, "Output " + size, 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        LocalModpackKnowledgeService svc = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                Map.of(tagId, members),
                List.of(recipe),
                List.of(),
                true,
                List.of()));
        StubInventoryService inv = new StubInventoryService();
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(svc, inv, visibilityPolicy);
        try {
            // 1. Owned tail item (#65, #129, #256, #1000) in carried inventory -> count & shortfall must find all 3
            TurnGameContextCapture carriedTailCtx = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                    null,
                    List.of(),
                    List.of(ItemStackData.of(tailItemId, "Tail Member " + size, 3, 0, 0, List.of(), Map.of())),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null,
                    2_000_000L,
                    "minecraft:overworld",
                    List.of());

            KnowledgeEvidenceBundle countBundle = provider.resolveEvidence(
                    SESSION, "How many #" + tagId + " do I have?", carriedTailCtx);
            assertEquals(1, countBundle.relevantItemCounts().size(), "size=" + size + " count row missing");
            assertEquals(
                    3,
                    countBundle.relevantItemCounts().get(0).verifiedCarriedCount(),
                    "size=" + size + " carried count missed tail item #" + size);

            KnowledgeEvidenceBundle craftBundle = provider.resolveEvidence(
                    SESSION, "How do I craft " + outputId + "?", carriedTailCtx);
            assertEquals(1, craftBundle.shortfalls().size(), "size=" + size + " shortfall missing");
            assertEquals(
                    3,
                    craftBundle.shortfalls().get(0).verifiedCarriedCount(),
                    "size=" + size + " shortfall carried count missed tail item #" + size);
            assertEquals(
                    0,
                    craftBundle.shortfalls().get(0).missingFromCarried(),
                    "size=" + size + " shortfall missing should be 0 when tail item x3 is carried");

            // 2. Tail item (#65, #129, #256, #1000) stored only in a chest -> shortfall container attachment must find it
            ContainerIdentity chestId = ContainerIdentity.single(
                    SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld",
                    50 + size, 64, 50, "minecraft:chest", "Tail Chest " + size);
            inv.putContainer(ObservedContainerRecord.historical(
                    chestId,
                    1_900_000L,
                    List.of(ItemStackData.of(tailItemId, "Tail Member " + size, 5, 0, 0, List.of(), Map.of()))));
            TurnGameContextCapture emptyCarriedCtx = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                    null,
                    List.of(),
                    List.of(),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null,
                    2_000_000L,
                    "minecraft:overworld",
                    List.of());

            KnowledgeEvidenceBundle shortfallBundle = provider.resolveEvidence(
                    SESSION, "What materials am I missing for " + outputId + "?", emptyCarriedCtx);
            assertFalse(
                    shortfallBundle.relevantContainers().isEmpty(),
                    "size=" + size + " shortfall container attachment missed chest holding tail item #" + size);
        } finally {
            svc.shutdown();
        }
    }

    @Test
    void j3_2_t1_handlesMachineHeatingChanceDiagnosisAndPhase6SeparationWithoutConflatingFluidsOrTools() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:copper_ingot", "minecraft", "copper_ingot", "铜锭", "", List.of("c:ingots/copper"), true),
                new ItemIdentity("create:zinc_ingot", "create", "zinc_ingot", "锌锭", "", List.of("c:ingots/zinc"), true),
                new ItemIdentity("create:brass_ingot", "create", "brass_ingot", "黄铜锭", "", List.of(), true),
                new ItemIdentity("create:mechanical_mixer", "create", "mechanical_mixer", "动力搅拌器", "", List.of(), true),
                new ItemIdentity("create:crushed_raw_copper", "create", "crushed_raw_copper", "粉碎粗铜", "", List.of(), true),
                new ItemIdentity("create:copper_nugget", "create", "copper_nugget", "铜粒", "", List.of(), true),
                new ItemIdentity("create:precision_mechanism", "create", "precision_mechanism", "精密构件", "", List.of(), true),
                new ItemIdentity("minecraft:oak_log", "minecraft", "oak_log", "橡木原木", "", List.of(), true),
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of(), true),
                new ItemIdentity("farmersdelight:iron_knife", "farmersdelight", "iron_knife", "铁刀", "", List.of("c:tools/knife"), true),
                new ItemIdentity("mekanism:alloy_infused", "mekanism", "alloy_infused", "灌注合金", "", List.of(), true),
                new ItemIdentity("mekanism:metallurgic_infuser", "mekanism", "metallurgic_infuser", "冶金灌注机", "", List.of(), true),
                new ItemIdentity("minecraft:water_bucket", "minecraft", "water_bucket", "水桶", "", List.of(), true));

        RecipeRecord brassMixing = new RecipeRecord(
                "create:mixing/brass_ingot",
                "create:mixing",
                "create",
                "mixing",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.tag(0, "c:ingots/copper",
                                List.of(IngredientAlternative.of("minecraft:copper_ingot", "铜锭")), 1),
                        RecipeIngredientSpec.tag(1, "c:ingots/zinc",
                                List.of(IngredientAlternative.of("create:zinc_ingot", "锌锭")), 1)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 2)),
                false, false,
                List.of("machine_specific:create:mixing", "kinetic_energy", "heat_required"),
                "mod/create",
                "create:mixing",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON, "mixing", 100,
                        RecipeProcessMetadata.HEAT_HEATED, false, 1, 1, List.of(),
                        List.of("heat_requirement=HEATED"),
                        List.of("machine_kinetic_rpm_minimum", "machine_placement_basin_below_processor")));

        RecipeRecord infusingRecipe = new RecipeRecord(
                "mekanism:metallurgic_infusing/alloy/infused",
                "mekanism:metallurgic_infusing",
                "mekanism",
                "metallurgic_infusing",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.tag(0, "c:ingots/copper",
                                List.of(IngredientAlternative.of("minecraft:copper_ingot", "铜锭")), 1),
                        RecipeIngredientSpec.chemical(1, "mekanism:redstone", true, List.of(), 10L, false, "#mekanism:redstone 10 mb")),
                List.of(RecipeOutputSpec.of("mekanism:alloy_infused", "灌注合金", 1)),
                false, false,
                List.of("machine_specific:mekanism:metallurgic_infusing", "gas_or_chemical_mechanics", "energy_required"),
                "mod/mekanism",
                "mekanism:metallurgic_infusing",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON, "metallurgic_infusing", 200,
                        RecipeProcessMetadata.HEAT_NONE, false, 1, 1, List.of(),
                        List.of("chemical_input=#mekanism:redstone 10 mb"),
                        List.of("machine_energy_fe_per_tick", "machine_side_config")));

        RecipeRecord crushingChance = new RecipeRecord(
                "create:crushing/raw_copper",
                "create:crushing",
                "create",
                "crushing",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "minecraft:raw_copper", "粗铜", 1)),
                List.of(
                        RecipeOutputSpec.of("create:crushed_raw_copper", "粉碎粗铜", 1),
                        RecipeOutputSpec.chanceItem("create:copper_nugget", "铜粒", 1, Map.of(), 0.75d, RecipeOutputSpec.PROB_CHANCE)),
                false, false,
                List.of("machine_specific:create:crushing", "kinetic_energy", "chance_based_output"),
                "mod/create",
                "create:crushing",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON, "crushing", 400,
                        RecipeProcessMetadata.HEAT_NONE, false, 1, 1, List.of(), List.of(), List.of("machine_kinetic_rpm_minimum")));

        RecipeRecord wetCutting = new RecipeRecord(
                "custom:wet_board_cut",
                "farmersdelight:cutting",
                "custom",
                "cutting",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:oak_log", "橡木原木", 1),
                        RecipeIngredientSpec.tag(1, "c:tools/knife",
                                List.of(IngredientAlternative.of("farmersdelight:iron_knife", "铁刀")), 1)
                                .withRole(RecipeIngredientSpec.ROLE_TOOL),
                        RecipeIngredientSpec.fluid(2, "minecraft:water", false, List.of(), 250L, false, "minecraft:water 250 mb")),
                List.of(RecipeOutputSpec.of("minecraft:oak_planks", "橡木木板", 4)),
                false, false,
                List.of("tool_action_required", "fluid_mechanics"),
                "mod/farmersdelight",
                "farmersdelight:cutting",
                RecipeProcessMetadata.NONE);

        RecipeRecord sequencedWeighted = new RecipeRecord(
                "create:sequenced_assembly/precision_mechanism",
                "create:sequenced_assembly",
                "create",
                "sequenced_assembly",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "create:brass_ingot", "黄铜锭", 1)),
                List.of(
                        RecipeOutputSpec.chanceItem("create:precision_mechanism", "精密构件", 1, Map.of(), 0.8d, RecipeOutputSpec.PROB_WEIGHTED_RESULT),
                        RecipeOutputSpec.chanceItem("create:brass_ingot", "黄铜锭", 1, Map.of(), 0.2d, RecipeOutputSpec.PROB_WEIGHTED_RESULT)),
                false, false,
                List.of("machine_specific:create:sequenced_assembly", "chance_based_output", "multiblock"),
                "mod/create",
                "create:sequenced_assembly",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON, "sequenced_assembly", null,
                        RecipeProcessMetadata.HEAT_NONE, false, 3, 5,
                        List.of(new RecipeStageSpec(0, "create:deploying", "create:incomplete_precision_mechanism", List.of(), "", null, List.of())),
                        List.of("loops=5"),
                        List.of("machine_kinetic_rpm_minimum")));

        LocalModpackKnowledgeService svc = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                Map.of(
                        "c:ingots/copper", List.of("minecraft:copper_ingot"),
                        "c:ingots/zinc", List.of("create:zinc_ingot"),
                        "c:tools/knife", List.of("farmersdelight:iron_knife")),
                List.of(brassMixing, infusingRecipe, crushingChance, wetCutting, sequencedWeighted),
                List.of(),
                true,
                List.of()));
        StubInventoryService inv = new StubInventoryService();
        // Chest has copper_ingot + decoy minecraft:dirt (must be projected out by P2-001!).
        ContainerIdentity chestId = ContainerIdentity.single(
                SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 5, 64, 5, "minecraft:chest", "工坊箱");
        inv.putContainer(ObservedContainerRecord.historical(
                chestId, 1_765_799_000_000L,
                List.of(
                        ItemStackData.of("minecraft:copper_ingot", "铜锭", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:dirt", "泥土", 64, 0, 0, List.of(), Map.of()))));
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(svc, inv, visibilityPolicy);
        try {
            TurnGameContextCapture ctxWithMixerTarget = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                    null,
                    List.of(),
                    List.of(
                            ItemStackData.of("minecraft:oak_log", "橡木原木", 2, 0, 0, List.of(), Map.of()),
                            ItemStackData.of("farmersdelight:iron_knife", "铁刀", 1, 0, 0, List.of(), Map.of()),
                            ItemStackData.of("minecraft:water_bucket", "水桶", 1, 0, 0, List.of(), Map.of())),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "block", "create:mechanical_mixer", "动力搅拌器", 1, 64, 1, null, null,
                    2_000_000L, "minecraft:overworld", List.of());

            // 1. Machine processing ("What does this machine process?")
            KnowledgeEvidenceBundle machineQ = provider.resolveEvidence(
                    SESSION, "What does this machine process?", ctxWithMixerTarget);
            assertEquals("MACHINE_PROCESSING", machineQ.queryKind());
            assertEquals(1, machineQ.recipes().size());
            assertEquals("create:mixing/brass_ingot", machineQ.recipes().get(0).recipeId());
            assertTrue(machineQ.unknownReasons().contains("machine_ownership_and_runtime_state_unknown"));

            // 2. Heating question ("Does brass mixing require heating?")
            KnowledgeEvidenceBundle heatQ = provider.resolveEvidence(
                    SESSION, "Does brass mixing require heating?", ctxWithMixerTarget);
            assertEquals("PROCESS_HEATING", heatQ.queryKind());
            assertEquals(1, heatQ.recipes().size());
            assertTrue(heatQ.contextNotices().stream().anyMatch(n -> n.contains("HEATED")));
            assertTrue(heatQ.unknownReasons().contains("machine_runtime_heat_state_unknown"));

            // 3. Guaranteed vs chance vs weighted output ("Is create:crushing/raw_copper output guaranteed?")
            KnowledgeEvidenceBundle chanceQ = provider.resolveEvidence(
                    SESSION, "Is create:crushing/raw_copper output guaranteed?", ctxWithMixerTarget);
            assertEquals("OUTPUT_PROBABILITY", chanceQ.queryKind());
            assertTrue(chanceQ.contextNotices().stream().anyMatch(n -> n.contains("GUARANTEED")));
            assertTrue(chanceQ.contextNotices().stream().anyMatch(n -> n.contains("CHANCE") && n.contains("75%")));

            KnowledgeEvidenceBundle weightedQ = provider.resolveEvidence(
                    SESSION, "Is create:sequenced_assembly/precision_mechanism output guaranteed?", ctxWithMixerTarget);
            assertEquals("OUTPUT_PROBABILITY", weightedQ.queryKind());
            assertTrue(weightedQ.contextNotices().stream().anyMatch(n -> n.contains("WEIGHTED_RESULT") && n.contains("80%")));

            // 4. Failure diagnosis ("Why might create:mixing/brass_ingot not work?") + P2-001 chest projection
            KnowledgeEvidenceBundle diagQ = provider.resolveEvidence(
                    SESSION, "Why might create:mixing/brass_ingot not work?", ctxWithMixerTarget);
            assertEquals("RECIPE_DIAGNOSIS", diagQ.queryKind());
            assertEquals(2, diagQ.shortfalls().size());
            assertTrue(diagQ.unknownReasons().contains("machine_ownership_and_runtime_state_unknown"));
            assertTrue(diagQ.unknownReasons().contains("recipe_executability_unverified"));
            assertTrue(diagQ.contextNotices().stream().anyMatch(n -> n.contains("Phase6诊断")));
            assertFalse(diagQ.relevantContainers().isEmpty());
            assertTrue(diagQ.relevantContainers().get(0).stacks().stream()
                    .noneMatch(s -> "minecraft:dirt".equals(s.itemId())),
                    "P2-001 chest stack projection must omit unrelated decoy dirt");

            // 5. Chemical shortfall stays strictly UNKNOWN (never 0 carried!)
            KnowledgeEvidenceBundle alloyQ = provider.resolveEvidence(
                    SESSION, "How do I craft mekanism:alloy_infused?", ctxWithMixerTarget);
            assertEquals("CRAFTING_RECIPE", alloyQ.queryKind());
            MaterialShortfallEntry chemShortfall = alloyQ.shortfalls().stream()
                    .filter(s -> s.requiredItemOrTag().contains("redstone"))
                    .findFirst().orElseThrow();
            assertNull(chemShortfall.verifiedCarriedCount());
            assertNull(chemShortfall.missingFromCarried());
            assertTrue(chemShortfall.hasUnknownStorage());
            assertTrue(alloyQ.unknownReasons().contains("chemical_tank_state_unknown"));
            assertTrue(alloyQ.unknownReasons().contains("machine_ownership_and_runtime_state_unknown"));

            // 6. Consumable item + non-consumed TOOL + FLUID tank UNKNOWN in same recipe
            KnowledgeEvidenceBundle wetCutQ = provider.resolveEvidence(
                    SESSION, "How do I craft custom:wet_board_cut?", ctxWithMixerTarget);
            MaterialShortfallEntry logSf = wetCutQ.shortfalls().stream()
                    .filter(s -> "minecraft:oak_log".equals(s.requiredItemOrTag()))
                    .findFirst().orElseThrow();
            assertEquals(1, logSf.requiredCount());
            assertEquals(2, logSf.verifiedCarriedCount());
            assertEquals(0, logSf.missingFromCarried());

            MaterialShortfallEntry knifeSf = wetCutQ.shortfalls().stream()
                    .filter(s -> "#c:tools/knife".equals(s.requiredItemOrTag()))
                    .findFirst().orElseThrow();
            assertEquals(1, knifeSf.verifiedCarriedCount());
            assertEquals(0, knifeSf.missingFromCarried());
            assertTrue(knifeSf.note().contains("tool_not_consumed"));

            MaterialShortfallEntry fluidSf = wetCutQ.shortfalls().stream()
                    .filter(s -> "minecraft:water".equals(s.requiredItemOrTag()))
                    .findFirst().orElseThrow();
            assertNull(fluidSf.verifiedCarriedCount());
            assertNull(fluidSf.missingFromCarried());
            assertTrue(fluidSf.hasUnknownStorage());
            assertTrue(fluidSf.note().contains("fluid_tank_unknown"));
            assertTrue(wetCutQ.unknownReasons().contains("fluid_tank_state_unknown"));

            // 7. Deictic diagnosis does not false-match unrelated item names
            KnowledgeEvidenceBundle deicticDiag = provider.resolveEvidence(
                    SESSION, "Why might this recipe not work?", ctxWithMixerTarget);
            assertEquals("RECIPE_DIAGNOSIS", deicticDiag.queryKind());
        } finally {
            svc.shutdown();
        }
    }

    @Test
    void j3_2_t1_deprioritizesStorageConversionsPrioritizesHeatedOrProbabilisticAndRoutesItemGuaranteed() {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("create:brass_ingot", "create", "brass_ingot", "黄铜锭", "", List.of(), true),
                new ItemIdentity("create:brass_nugget", "create", "brass_nugget", "黄铜粒", "", List.of(), true),
                new ItemIdentity("create:brass_block", "create", "brass_block", "黄铜块", "", List.of(), true),
                new ItemIdentity("minecraft:copper_ingot", "minecraft", "copper_ingot", "铜锭", "", List.of("c:ingots/copper"), true),
                new ItemIdentity("create:zinc_ingot", "create", "zinc_ingot", "锌锭", "", List.of("c:ingots/zinc"), true),
                new ItemIdentity("create:experience_nugget", "create", "experience_nugget", "经验颗粒", "", List.of(), true));

        RecipeRecord compacting = new RecipeRecord(
                "create:crafting/materials/brass_ingot_from_compacting",
                "minecraft:crafting_shaped",
                "create",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "create:brass_nugget", "黄铜粒", 9)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 1)),
                false, false, List.of(), "mod/create", "minecraft:crafting_shaped",
                RecipeProcessMetadata.NONE);

        RecipeRecord decompacting = new RecipeRecord(
                "create:crafting/materials/brass_ingot_from_decompacting",
                "minecraft:crafting_shapeless",
                "create",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "create:brass_block", "黄铜块", 1)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 9)),
                false, false, List.of(), "mod/create", "minecraft:crafting_shapeless",
                RecipeProcessMetadata.NONE);

        RecipeRecord brassMixing = new RecipeRecord(
                "create:mixing/brass_ingot",
                "create:mixing",
                "create",
                "mixing",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.tag(0, "c:ingots/copper",
                                List.of(IngredientAlternative.of("minecraft:copper_ingot", "铜锭")), 1),
                        RecipeIngredientSpec.tag(1, "c:ingots/zinc",
                                List.of(IngredientAlternative.of("create:zinc_ingot", "锌锭")), 1)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 2)),
                false, false,
                List.of("machine_specific:create:mixing", "heat_required", "kinetic_energy"),
                "mod/create",
                "create:mixing",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON, "mixing", 100,
                        RecipeProcessMetadata.HEAT_HEATED, null, 1, 1, List.of(),
                        List.of("heat_requirement=HEATED"),
                        List.of("machine_placement_basin_below_processor")));

        RecipeRecord chanceBrassOrExp = new RecipeRecord(
                "create:crushing/experience_nugget_and_brass_scrap",
                "create:crushing",
                "create",
                "crushing",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "create:brass_block", "黄铜块", 1)),
                List.of(
                        RecipeOutputSpec.chanceItem("create:experience_nugget", "经验颗粒", 1, Map.of(), 0.5d, RecipeOutputSpec.PROB_CHANCE),
                        RecipeOutputSpec.chanceItem("create:brass_ingot", "黄铜锭", 1, Map.of(), 0.25d, RecipeOutputSpec.PROB_CHANCE)),
                false, false,
                List.of("machine_specific:create:crushing", "chance_based_output"),
                "mod/create",
                "create:crushing",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON, "crushing", 200,
                        RecipeProcessMetadata.HEAT_NONE, null, 1, 1, List.of(), List.of(), List.of()));

        LocalModpackKnowledgeService svc = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                Map.of(
                        "c:ingots/copper", List.of("minecraft:copper_ingot"),
                        "c:ingots/zinc", List.of("create:zinc_ingot")),
                List.of(compacting, decompacting, brassMixing, chanceBrassOrExp),
                List.of(),
                true,
                List.of()));
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(svc, new StubInventoryService(), visibilityPolicy);
        try {
            TurnGameContextCapture ctx = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                    null, List.of(), List.of(),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "", "", "", 0, 0, 0, null, null,
                    2_000_000L, "minecraft:overworld", List.of());

            // 1. Storage conversions (compacting/decompacting) deprioritized behind alloy mixing & shortfall computed
            KnowledgeEvidenceBundle craftQ = provider.resolveEvidence(
                    SESSION, "How do I craft create:brass_ingot?", ctx);
            assertEquals("CRAFTING_RECIPE", craftQ.queryKind());
            assertFalse(craftQ.recipes().isEmpty());
            assertEquals("create:mixing/brass_ingot", craftQ.recipes().get(0).recipeId());
            assertTrue(craftQ.shortfalls().stream().anyMatch(s -> "#c:ingots/copper".equals(s.requiredItemOrTag())));
            assertTrue(craftQ.shortfalls().stream().anyMatch(s -> "#c:ingots/zinc".equals(s.requiredItemOrTag())));

            // 2. Combined crafting + heating routes to PROCESS_HEATING, puts heated recipe first, and includes shortfalls
            KnowledgeEvidenceBundle combinedHeatQ = provider.resolveEvidence(
                    SESSION, "How do I make create:brass_ingot and does it require heating?", ctx);
            assertEquals("PROCESS_HEATING", combinedHeatQ.queryKind());
            assertFalse(combinedHeatQ.recipes().isEmpty());
            assertEquals("create:mixing/brass_ingot", combinedHeatQ.recipes().get(0).recipeId());
            assertTrue(combinedHeatQ.contextNotices().stream().anyMatch(n -> n.contains("HEATED")));
            assertTrue(combinedHeatQ.shortfalls().stream().anyMatch(s -> "#c:ingots/copper".equals(s.requiredItemOrTag())));

            // 3. Probability query puts probabilistic output ahead of guaranteed compacting & routes "Is <item> guaranteed?"
            KnowledgeEvidenceBundle brassProbQ = provider.resolveEvidence(
                    SESSION, "Is create:brass_ingot output guaranteed?", ctx);
            assertEquals("OUTPUT_PROBABILITY", brassProbQ.queryKind());
            assertEquals("create:crushing/experience_nugget_and_brass_scrap", brassProbQ.recipes().get(0).recipeId());
            assertTrue(brassProbQ.contextNotices().stream().anyMatch(n -> n.contains("CHANCE") && n.contains("25%")));

            KnowledgeEvidenceBundle expNuggetProbQ = provider.resolveEvidence(
                    SESSION, "Is create:experience_nugget guaranteed?", ctx);
            assertEquals("OUTPUT_PROBABILITY", expNuggetProbQ.queryKind());
            assertFalse(expNuggetProbQ.contextNotices().isEmpty());
            assertTrue(expNuggetProbQ.contextNotices().stream().anyMatch(n -> n.contains("CHANCE") && n.contains("50%")));
        } finally {
            svc.shutdown();
        }
    }

    /**
     * Minimal compliant test double for InventoryAwarenessPort following Coordinator Ruling #10.
     */
    private static final class StubInventoryService implements InventoryAwarenessPort {
        private final Map<String, ObservedContainerRecord> containers = new LinkedHashMap<>();

        void putContainer(ObservedContainerRecord record) {
            containers.put(record.identity().canonicalKey(), record);
        }

        @Override
        public void recordContainerObservation(SessionContext session, ObservedContainerRecord observation) {
            putContainer(observation);
        }

        @Override
        public void invalidateContainerAt(
                String saveId, String playerUuid, String dimension, int x, int y, int z, String reason) {}

        @Override
        public void markContainerUnloaded(String saveId, String playerUuid, ContainerIdentity identity) {}

        @Override
        public void recordUnsupportedStorage(
                String saveId, String playerUuid, ContainerIdentity identity, String systemName, String reason) {}

        @Override
        public void onSessionEnded(SessionContext session) {}

        @Override
        public Optional<ObservedContainerRecord> inspectContainer(
                SessionContext session,
                ContainerIdentity identity,
                ObservedContainerRecord liveOpenContainerOrNull) {
            if (liveOpenContainerOrNull != null && liveOpenContainerOrNull.identity().equals(identity)) {
                return Optional.of(liveOpenContainerOrNull);
            }
            return Optional.ofNullable(containers.get(identity.canonicalKey()));
        }

        @Override
        public InventoryEvidenceSnapshot inspectInventory(
                SessionContext session,
                TurnGameContextCapture gameContext,
                String itemFilterOrNull,
                ContainerIdentity containerFilterOrNull,
                int maxContainers,
                int maxItems) {
            List<ObservedContainerRecord> matchedContainers = new ArrayList<>();
            if (gameContext.openContainerNow() != null
                    && (containerFilterOrNull == null
                            || gameContext.openContainerNow().identity().equals(containerFilterOrNull))) {
                matchedContainers.add(gameContext.openContainerNow());
            }
            for (ObservedContainerRecord c : containers.values()) {
                if (containerFilterOrNull != null && !c.identity().equals(containerFilterOrNull)) {
                    continue;
                }
                if (matchedContainers.stream().noneMatch(m -> m.identity().equals(c.identity()))) {
                    matchedContainers.add(c);
                }
            }
            List<AggregatedItemCount> counts = itemFilterOrNull == null
                    ? summarizeContainer(matchedContainers)
                    : countItems(session, gameContext, List.of(itemFilterOrNull), Map.of());
            return new InventoryEvidenceSnapshot(
                    session.saveId(), session.playerUuid(), gameContext.capturedAtMs(),
                    gameContext.carriedStatus(), gameContext.equipmentAndAccessories(),
                    gameContext.carriedInventory(), matchedContainers, counts, List.of(), List.of());
        }

        private List<AggregatedItemCount> summarizeContainer(List<ObservedContainerRecord> list) {
            List<AggregatedItemCount> out = new ArrayList<>();
            for (ObservedContainerRecord c : list) {
                for (ItemStackData s : c.stacks()) {
                    out.add(new AggregatedItemCount(
                            s.itemId(), s.displayName(), s.componentSignature(), s.isComponentSensitive(),
                            null,
                            c.status() == EvidenceStatus.VERIFIED_CURRENT ? s.count() : null,
                            c.status() == EvidenceStatus.HISTORICAL_OBSERVATION ? s.count() : null,
                            c.status() == EvidenceStatus.UNKNOWN,
                            c.unknownReason().isEmpty() ? List.of() : List.of(c.unknownReason()),
                            c.observedAtMs()));
                }
            }
            return out;
        }

        @Override
        public InventoryEvidenceSnapshot inspectInventoryForItems(
                SessionContext session,
                TurnGameContextCapture gameContext,
                Collection<String> targetItemIdsOrTags,
                Map<String, Set<String>> tagMembers,
                ContainerIdentity containerFilterOrNull,
                int maxContainers,
                int maxItems) {
            if (targetItemIdsOrTags == null || targetItemIdsOrTags.isEmpty()) {
                return inspectInventory(session, gameContext, null, containerFilterOrNull, maxContainers, maxItems);
            }
            java.util.LinkedHashSet<String> allowedIds = new java.util.LinkedHashSet<>();
            for (String t : targetItemIdsOrTags) {
                if (t == null || t.isBlank()) {
                    continue;
                }
                if (t.startsWith("#")) {
                    String norm = ItemIdentity.normalizeTagId(t);
                    Set<String> members = tagMembers == null ? null : tagMembers.get(norm);
                    if (members != null) {
                        allowedIds.addAll(members);
                    }
                } else {
                    allowedIds.add(t.trim().toLowerCase());
                }
            }
            List<ObservedContainerRecord> matchedContainers = new ArrayList<>();
            List<ObservedContainerRecord> all = new ArrayList<>();
            if (gameContext.openContainerNow() != null) {
                all.add(gameContext.openContainerNow());
            }
            for (ObservedContainerRecord c : containers.values()) {
                if (all.stream().noneMatch(m -> m.identity().equals(c.identity()))) {
                    all.add(c);
                }
            }
            for (ObservedContainerRecord c : all) {
                if (containerFilterOrNull != null && !c.identity().equals(containerFilterOrNull)) {
                    continue;
                }
                if (c.status() == EvidenceStatus.UNKNOWN) {
                    matchedContainers.add(c);
                    continue;
                }
                List<ItemStackData> projectedStacks = c.stacks().stream()
                        .filter(s -> s != null && allowedIds.contains(s.itemId()))
                        .toList();
                if (!projectedStacks.isEmpty()) {
                    matchedContainers.add(new ObservedContainerRecord(
                            c.identity(), c.status(), c.observedAtMs(),
                            projectedStacks, c.unsupportedReasons(), c.unknownReason()));
                }
            }
            List<AggregatedItemCount> counts = countItems(
                    session, gameContext, targetItemIdsOrTags, tagMembers == null ? Map.of() : tagMembers);
            return new InventoryEvidenceSnapshot(
                    session.saveId(), session.playerUuid(), gameContext.capturedAtMs(),
                    gameContext.carriedStatus(), gameContext.equipmentAndAccessories(),
                    gameContext.carriedInventory(), matchedContainers, counts, List.of(), List.of());
        }

        @Override
        public List<AggregatedItemCount> countItems(
                SessionContext session,
                TurnGameContextCapture gameContext,
                Collection<String> targetItemIdsOrTags,
                Map<String, Set<String>> tagMembers) {
            boolean carriedOk = gameContext.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
            List<AggregatedItemCount> out = new ArrayList<>();
            for (String target : targetItemIdsOrTags) {
                if (target.startsWith("#")) {
                    String normTag = ItemIdentity.normalizeTagId(target);
                    Set<String> members = tagMembers == null ? null : tagMembers.get(normTag);
                    if (members == null) {
                        out.add(new AggregatedItemCount(
                                "#" + normTag, "#" + normTag, "tag", false,
                                null, null, null, true, List.of("unresolved_tag:#" + normTag), null));
                        continue;
                    }
                    int carried = 0;
                    if (carriedOk) {
                        for (ItemStackData s : gameContext.carriedInventory()) {
                            if (members.contains(s.itemId())) {
                                carried += s.count();
                            }
                        }
                    }
                    boolean hasOpenContainer = gameContext.openContainerNow() != null
                            && gameContext.openContainerNow().status() == EvidenceStatus.VERIFIED_CURRENT;
                    int openCount = 0;
                    if (hasOpenContainer) {
                        for (ItemStackData s : gameContext.openContainerNow().stacks()) {
                            if (members.contains(s.itemId())) {
                                openCount += s.count();
                            }
                        }
                    }
                    int hist = 0;
                    for (ObservedContainerRecord c : containers.values()) {
                        if (c.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                            for (ItemStackData s : c.stacks()) {
                                if (members.contains(s.itemId())) {
                                    hist += s.count();
                                }
                            }
                        }
                    }
                    out.add(new AggregatedItemCount(
                            "#" + normTag, "#" + normTag, "tag", false,
                            carriedOk ? carried : null, hasOpenContainer ? openCount : null, hist > 0 ? hist : null,
                            !carriedOk, !carriedOk ? List.of("carried_inventory_unknown") : List.of(), null));
                } else {
                    String id = target.toLowerCase();
                    Map<String, Integer> carriedByVariant = new LinkedHashMap<>();
                    Map<String, Integer> openByVariant = new LinkedHashMap<>();
                    Map<String, ItemStackData> sampleByVariant = new LinkedHashMap<>();
                    if (carriedOk) {
                        for (ItemStackData s : gameContext.carriedInventory()) {
                            if (id.equals(s.itemId())) {
                                carriedByVariant.merge(s.componentSignature(), s.count(), Integer::sum);
                                sampleByVariant.putIfAbsent(s.componentSignature(), s);
                            }
                        }
                    }
                    boolean hasOpenContainer = gameContext.openContainerNow() != null
                            && gameContext.openContainerNow().status() == EvidenceStatus.VERIFIED_CURRENT;
                    if (hasOpenContainer) {
                        for (ItemStackData s : gameContext.openContainerNow().stacks()) {
                            if (id.equals(s.itemId())) {
                                openByVariant.merge(s.componentSignature(), s.count(), Integer::sum);
                                sampleByVariant.putIfAbsent(s.componentSignature(), s);
                            }
                        }
                    }
                    Map<String, Integer> histByVariant = new LinkedHashMap<>();
                    for (ObservedContainerRecord c : containers.values()) {
                        if (c.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                            for (ItemStackData s : c.stacks()) {
                                if (id.equals(s.itemId())) {
                                    histByVariant.merge(s.componentSignature(), s.count(), Integer::sum);
                                    sampleByVariant.putIfAbsent(s.componentSignature(), s);
                                }
                            }
                        }
                    }
                    if (sampleByVariant.isEmpty()) {
                        out.add(new AggregatedItemCount(
                                id, id, "plain", false,
                                carriedOk ? 0 : null, hasOpenContainer ? 0 : null, null,
                                !carriedOk, !carriedOk ? List.of("carried_inventory_unknown") : List.of(), null));
                    } else {
                        for (Map.Entry<String, ItemStackData> entry : sampleByVariant.entrySet()) {
                            String sig = entry.getKey();
                            ItemStackData sample = entry.getValue();
                            Integer h = histByVariant.get(sig);
                            out.add(new AggregatedItemCount(
                                    id, sample.displayName(), sig, sample.isComponentSensitive(),
                                    carriedOk ? carriedByVariant.getOrDefault(sig, 0) : null,
                                    hasOpenContainer ? openByVariant.getOrDefault(sig, 0) : null,
                                    h,
                                    !carriedOk,
                                    !carriedOk ? List.of("carried_inventory_unknown") : List.of(),
                                    null));
                        }
                    }
                }
            }
            return out;
        }
    }
}
