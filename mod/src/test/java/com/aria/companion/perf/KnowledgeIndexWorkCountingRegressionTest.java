package com.aria.companion.perf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Deterministic work-counting regression tests for Step 2 Fix #3 ({@code P1}:
 * {@link LocalModpackKnowledgeService} non-expanded tag-input indexing, exact-ID {@code findItemUses}
 * dead-scan elimination, and posting-list bounded {@code findMatchingItems} lookup).
 *
 * <p>Contains ZERO wall-clock assertions; counts exact index edges and candidate scans.
 */
class KnowledgeIndexWorkCountingRegressionTest {

    private LocalModpackKnowledgeService service;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.shutdown();
            service = null;
        }
    }

    @Test
    void p1IndexBuildDoesNotEagerlyExpandLargeTagsAndPreservesTransitiveUsageAndToolRanking() {
        int largeTagSize = 1_000;
        int fillerItems = 1_000;
        int tagRecipeCount = 50;

        service = new LocalModpackKnowledgeService();
        service.updateFromCapture(buildLargeTagCapture(largeTagSize, fillerItems, tagRecipeCount));

        // 1. Live snapshot edge count works across both pre-P1 (Map<String, Set<String>>) and
        //    post-P1 (compact Map<String, Object>) layouts. Before P1 this exploded to 50,001 edges!
        int liveEdges = PerfReflectionSupport.inspectLiveInputItemToRecipeEdgeCount(service);
        assertTrue(
                liveEdges <= 5,
                "P1 regression: inputItemToRecipeIds eagerly expanded tag members into " + liveEdges
                        + " edges (expected <= 5 for 1 direct input + 50 pure-tag recipes over a 1,000-member tag)");
        assertEquals(1, liveEdges, "Expected exactly 1 direct inputItemToRecipeIds edge");

        // Also assert the P1 deterministic counter matches the live snapshot edge count.
        int reportedEdges = PerfReflectionSupport.invokeInt(
                service, "currentInputItemToRecipeEdgeCount", "P1");
        assertEquals(liveEdges, reportedEdges);

        // 2. Semantic parity: direct ROLE_TOOL recipe + all 50 #bench:tag_1000 recipes are found,
        //    with ROLE_TOOL ranked first and zero findMatchingItems candidate scans on exact ID!
        ModpackKnowledgePort.UsageQueryResult directUses =
                service.findItemUses("bench:t1000_item_000", true, 64);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, directUses.freshness().status());
        assertEquals(
                tagRecipeCount + 1,
                directUses.usages().size(),
                "Expected 1 direct tool recipe + 50 tag-consuming recipes");
        ItemUsageEntry first = directUses.usages().get(0);
        assertEquals("bench:direct_tool_recipe", first.recipeId());
        assertEquals(RecipeIngredientSpec.ROLE_TOOL, first.roleInRecipe());

        int usesCandidateScans = PerfReflectionSupport.invokeInt(
                service, "lastFindItemUsesCandidateScanCount", "P1");
        assertEquals(
                0,
                usesCandidateScans,
                "P1 regression: exact-ID findItemUses scanned " + usesCandidateScans
                        + " candidate items via findMatchingItems (expected 0)");

        // 3. Transitive tag-to-tag overlap parity: #bench:tag_overlap shares members with #bench:tag_1000
        ModpackKnowledgePort.UsageQueryResult overlapUses =
                service.findItemUses("#bench:tag_overlap", true, 64);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, overlapUses.freshness().status());
        Set<String> overlapRecipeIds = overlapUses.usages().stream()
                .map(ItemUsageEntry::recipeId)
                .collect(Collectors.toSet());
        assertEquals(tagRecipeCount + 1, overlapRecipeIds.size());
        assertTrue(overlapRecipeIds.contains("bench:direct_tool_recipe"));
        assertTrue(overlapRecipeIds.contains("bench:tag_recipe_000"));
        assertTrue(overlapRecipeIds.contains("bench:tag_recipe_049"));

        // 4. Exact output lookup parity via findRecipes
        ModpackKnowledgePort.RecipeQueryResult outRecipes =
                service.findRecipes("bench:tag_product_017", true, 16);
        assertEquals(1, outRecipes.recipes().size());
        assertEquals("bench:tag_recipe_017", outRecipes.recipes().get(0).recipeId());
    }

    @Test
    void p1ExactAndTokenItemLookupsBoundCandidateScansViaPostingIndex() {
        service = new LocalModpackKnowledgeService();
        service.updateFromCapture(buildLargeTagCapture(1_000, 1_000, 10));

        // Exact ID lookup via inspectItem must visit only O(1) candidate items, NOT all 2,010 items!
        ModpackKnowledgePort.ItemLookupResult exact =
                service.inspectItem("bench:t1000_item_042", 8);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, exact.freshness().status());
        assertFalse(exact.items().isEmpty());
        assertEquals("bench:t1000_item_042", exact.items().get(0).itemId());

        int exactCandidateScans = PerfReflectionSupport.invokeInt(
                service, "lastFindMatchingItemsCandidateScanCount", "P1");
        assertTrue(
                exactCandidateScans <= 5,
                "P1 regression: exact-ID inspectItem scored " + exactCandidateScans
                        + " candidates across 2,000+ items (expected <= 5)");

        // Single rare-token lookup must hit the zero-Set single-posting fast path with <= 5 candidates
        ModpackKnowledgePort.ItemLookupResult tokenMatch =
                service.inspectItem("777", 8);
        assertFalse(tokenMatch.items().isEmpty());
        assertEquals("bench:t1000_item_777", tokenMatch.items().get(0).itemId());

        int tokenCandidateScans = PerfReflectionSupport.invokeInt(
                service, "lastFindMatchingItemsCandidateScanCount", "P1");
        assertTrue(
                tokenCandidateScans <= 5,
                "P1 regression: rare-token inspectItem scored " + tokenCandidateScans
                        + " candidates across 2,000+ items (expected <= 5)");
    }

    private static RuntimeKnowledgeCapture buildLargeTagCapture(
            int largeTagSize, int fillerItems, int tagRecipeCount) {
        List<ItemIdentity> items = new ArrayList<>(largeTagSize + fillerItems + tagRecipeCount + 2);
        List<String> tag1000Members = new ArrayList<>(largeTagSize);
        List<String> overlapTagMembers = new ArrayList<>(5);

        for (int i = 0; i < largeTagSize; i++) {
            String path = String.format("t1000_item_%03d", i);
            String id = "bench:" + path;
            tag1000Members.add(id);
            List<String> itemTags = i < 5
                    ? List.of("bench:tag_1000", "bench:tag_overlap")
                    : List.of("bench:tag_1000");
            if (i < 5) {
                overlapTagMembers.add(id);
            }
            items.add(new ItemIdentity(
                    id, "bench", path, String.format("T1000 Item %03d", i), "", itemTags, true));
        }

        for (int i = 0; i < fillerItems; i++) {
            String path = String.format("filler_item_%04d", i);
            items.add(new ItemIdentity(
                    "bench:" + path, "bench", path, String.format("Filler Widget %04d", i), "", List.of(), true));
        }

        List<RecipeRecord> recipes = new ArrayList<>(tagRecipeCount + 1);
        for (int r = 0; r < tagRecipeCount; r++) {
            String outPath = String.format("tag_product_%03d", r);
            String outId = "bench:" + outPath;
            items.add(new ItemIdentity(
                    outId, "bench", outPath, String.format("Tag Product %03d", r), "", List.of(), true));
            recipes.add(new RecipeRecord(
                    String.format("bench:tag_recipe_%03d", r),
                    "minecraft:crafting_shapeless",
                    "bench",
                    "crafting",
                    RecipeSupportLevel.SUPPORTED,
                    List.of(RecipeIngredientSpec.tag(0, "bench:tag_1000", List.of(), 1)),
                    List.of(RecipeOutputSpec.of(outId, String.format("Tag Product %03d", r), 1)),
                    false,
                    false,
                    List.of(),
                    "minecraft_recipe_manager"));
        }

        // Direct ROLE_TOOL recipe on bench:t1000_item_000 to prove direct-item index + ROLE_TOOL ranking
        items.add(new ItemIdentity(
                "bench:tool_output", "bench", "tool_output", "Tool Output", "", List.of(), true));
        recipes.add(new RecipeRecord(
                "bench:direct_tool_recipe",
                "farmersdelight:cutting",
                "bench",
                "cutting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "bench:t1000_item_000", "T1000 Item 000", 1)
                        .withRole(RecipeIngredientSpec.ROLE_TOOL)),
                List.of(RecipeOutputSpec.of("bench:tool_output", "Tool Output", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager"));

        Map<String, List<String>> tagMap = new LinkedHashMap<>();
        tagMap.put("bench:tag_1000", tag1000Members);
        tagMap.put("bench:tag_overlap", overlapTagMembers);

        return new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                tagMap,
                recipes,
                List.of(),
                true,
                List.of());
    }
}
