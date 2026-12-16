package com.aria.companion.protocol;

import java.util.List;
import java.util.Map;

/**
 * Bounded, local, read-only item &amp; recipe knowledge port backed by live modpack data.
 * Never performs internet search and never claims unsupported modded machines are fully understood.
 */
public interface ModpackKnowledgePort {
    void updateFromCapture(RuntimeKnowledgeCapture capture);

    void invalidate(String reason);

    long currentGeneration();

    ItemLookupResult inspectItem(String queryOrItemId, int maxResults);

    RecipeQueryResult findRecipes(String outputItemOrQuery, boolean includePartialAndUnsupported, int maxRecipes);

    UsageQueryResult findItemUses(String inputItemOrQuery, boolean includePartialAndUnsupported, int maxUsages);

    IngredientResolutionResult resolveIngredient(RecipeIngredientSpec ingredient, int maxAlternatives);

    List<String> getRecipeInputsSummary(RecipeRecord recipe, int maxInputs);

    List<String> getRecipeOutputsSummary(RecipeRecord recipe, int maxOutputs);

    List<IngredientAlternative> getAvailableAlternatives(
            RecipeIngredientSpec ingredient,
            InventoryEvidenceSnapshot inventoryOrNull,
            int maxAlternatives);

    List<String> resolveTagMembers(String tagId, int maxMembers);

    KnowledgeMetrics getMetrics();

    record ItemLookupResult(
            DataFreshness freshness,
            CompletenessInfo completeness,
            List<ItemIdentity> items) {
        public ItemLookupResult {
            freshness = freshness == null ? DataFreshness.unknown("item_lookup", "unknown") : freshness;
            completeness = completeness == null ? CompletenessInfo.complete(0) : completeness;
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    record RecipeQueryResult(
            DataFreshness freshness,
            CompletenessInfo completeness,
            List<RecipeRecord> recipes,
            List<String> unsupportedMechanics) {
        public RecipeQueryResult {
            freshness = freshness == null ? DataFreshness.unknown("recipe_query", "unknown") : freshness;
            completeness = completeness == null ? CompletenessInfo.complete(0) : completeness;
            recipes = recipes == null ? List.of() : List.copyOf(recipes);
            unsupportedMechanics = unsupportedMechanics == null ? List.of() : List.copyOf(unsupportedMechanics);
        }
    }

    record UsageQueryResult(
            DataFreshness freshness,
            CompletenessInfo completeness,
            List<ItemUsageEntry> usages,
            List<String> unsupportedMechanics) {
        public UsageQueryResult {
            freshness = freshness == null ? DataFreshness.unknown("usage_query", "unknown") : freshness;
            completeness = completeness == null ? CompletenessInfo.complete(0) : completeness;
            usages = usages == null ? List.of() : List.copyOf(usages);
            unsupportedMechanics = unsupportedMechanics == null ? List.of() : List.copyOf(unsupportedMechanics);
        }
    }

    record IngredientResolutionResult(
            DataFreshness freshness,
            CompletenessInfo completeness,
            RecipeIngredientSpec ingredient,
            List<IngredientAlternative> alternatives,
            boolean customOrUnsupported,
            String unsupportedReason) {
        public IngredientResolutionResult {
            freshness = freshness == null ? DataFreshness.unknown("ingredient_resolve", "unknown") : freshness;
            completeness = completeness == null ? CompletenessInfo.complete(0) : completeness;
            alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
            unsupportedReason = unsupportedReason == null ? "" : unsupportedReason.trim();
        }
    }

    record KnowledgeMetrics(
            long generation,
            boolean indexReady,
            long lastBuildDurationMs,
            int indexedItemCount,
            int indexedTagCount,
            int indexedRecipeCount,
            int supportedRecipeCount,
            int partialRecipeCount,
            int unsupportedRecipeCount,
            Map<String, Integer> unsupportedCategoryCounts,
            String invalidationReason) {
        public KnowledgeMetrics {
            unsupportedCategoryCounts = unsupportedCategoryCounts == null
                    ? Map.of()
                    : Map.copyOf(unsupportedCategoryCounts);
            invalidationReason = invalidationReason == null ? "" : invalidationReason.trim();
        }
    }
}
