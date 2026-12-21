package com.aria.companion.protocol;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bounded, local, read-only item &amp; recipe knowledge port backed by live modpack data.
 * Never performs internet search and never claims unsupported modded machines are fully understood.
 */
public interface ModpackKnowledgePort {
    void updateFromCapture(RuntimeKnowledgeCapture capture);

    /**
     * Monotonically marks a newer capture generation as pending before capture begins and before
     * {@link #updateFromCapture(RuntimeKnowledgeCapture)} is dispatched. Implementations must be
     * non-blocking, retain any currently published snapshot as non-current rather than publishing
     * empty data, and ignore non-positive, stale, or post-shutdown generations.
     */
    default void markReloadPending(long nextGeneration) {
    }

    void invalidate(String reason);

    long currentGeneration();

    default long requestedGeneration() {
        return currentGeneration();
    }

    default long publishedGeneration() {
        return currentGeneration();
    }

    default TagMembershipResolution resolveCompleteTagMembership(String tagId) {
        String normTag = ItemIdentity.normalizeTagId(tagId);
        if (normTag.isEmpty()) {
            return TagMembershipResolution.unresolved("", "blank_tag");
        }
        KnowledgeMetrics metrics = getMetrics();
        if (metrics != null && !metrics.indexReady()) {
            String reason = metrics.invalidationReason().isEmpty()
                    ? "index_not_ready"
                    : metrics.invalidationReason();
            return TagMembershipResolution.unresolved(normTag, reason);
        }
        List<String> members = resolveTagMembers(normTag, 128);
        if (members == null || members.isEmpty()) {
            return TagMembershipResolution.unresolved(normTag, "unresolved_or_empty_tag:" + normTag);
        }
        boolean truncated = members.size() >= 128;
        return new TagMembershipResolution(
                normTag,
                true,
                !truncated,
                members.size(),
                Set.copyOf(members),
                truncated ? "tag_membership_truncated:" + normTag : "");
    }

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

    default List<InstalledModMetadata> listInstalledMods() {
        return List.of();
    }

    default java.util.Optional<InstalledModMetadata> findInstalledMod(String modId) {
        return java.util.Optional.empty();
    }

    default ModOwnershipResolution resolveObjectOwnership(String namespaceOrId, String optionalModuleHint) {
        return ModOwnershipResolution.unknown("mod_catalog_unavailable");
    }

    default ModpackInspectionPort.ModpackOverview getModpackOverview(int maxTopMods) {
        List<InstalledModMetadata> mods = listInstalledMods();
        KnowledgeMetrics metrics = getMetrics();
        boolean ready = metrics != null && metrics.indexReady();
        if ((mods == null || mods.isEmpty()) && !ready) {
            return ModpackInspectionPort.ModpackOverview.EMPTY;
        }
        List<InstalledModMetadata> safeMods = mods == null ? List.of() : mods;
        String mcVer = "";
        String loader = "";
        int cap = Math.max(1, Math.min(ModpackInspectionPort.MAX_PAGE_LIMIT, maxTopMods <= 0 ? 40 : maxTopMods));
        List<ModpackInspectionPort.ModSummary> summaries = new java.util.ArrayList<>();
        for (InstalledModMetadata mod : safeMods) {
            if (mod == null || mod.modId().isEmpty()) {
                continue;
            }
            if (mcVer.isEmpty() && !mod.minecraftVersion().isEmpty()) {
                mcVer = mod.minecraftVersion();
            }
            if (loader.isEmpty() && !mod.loader().isEmpty()) {
                loader = mod.loader();
            }
            if (summaries.size() < cap) {
                summaries.add(new ModpackInspectionPort.ModSummary(
                        mod.modId(), mod.displayName(), mod.version(), mod.description(), 0, 0, 0, 0, 0, false));
            }
        }
        return new ModpackInspectionPort.ModpackOverview(
                ModpackInspectionPort.ModpackIdentity.EMPTY,
                mcVer,
                loader,
                safeMods.size(),
                0,
                safeMods.size(),
                metrics == null ? 0 : metrics.indexedItemCount(),
                0,
                metrics == null ? 0 : metrics.indexedRecipeCount(),
                listDimensions(),
                summaries,
                ready);
    }

    default ModpackInspectionPort.Page<ModpackInspectionPort.ModSummary> searchMods(
            String query, boolean contentOnly, int offset, int limit) {
        List<InstalledModMetadata> mods = listInstalledMods();
        if (mods == null || mods.isEmpty()) {
            return ModpackInspectionPort.Page.empty(offset, limit);
        }
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        List<ModpackInspectionPort.ModSummary> matched = new java.util.ArrayList<>();
        for (InstalledModMetadata mod : mods) {
            if (mod == null || mod.modId().isEmpty()) {
                continue;
            }
            if (!q.isEmpty()
                    && !mod.modId().contains(q)
                    && !mod.displayName().toLowerCase(java.util.Locale.ROOT).contains(q)
                    && !mod.description().toLowerCase(java.util.Locale.ROOT).contains(q)) {
                continue;
            }
            matched.add(new ModpackInspectionPort.ModSummary(
                    mod.modId(), mod.displayName(), mod.version(), mod.description(), 0, 0, 0, 0, 0, false));
        }
        return ModpackInspectionPort.Page.slice(matched, offset, limit);
    }

    default List<ModpackInspectionPort.DimensionInfo> listDimensions() {
        return List.of();
    }

    default ModpackInspectionPort.Page<ItemIdentity> searchItems(
            String query, String modId, String tag, int offset, int limit) {
        int safeLimit = Math.max(1, Math.min(ModpackInspectionPort.MAX_PAGE_LIMIT, limit <= 0 ? 20 : limit));
        int safeOffset = Math.max(0, offset);
        if (query == null || query.isBlank() || safeOffset >= ModpackInspectionPort.MAX_PAGE_LIMIT) {
            return ModpackInspectionPort.Page.empty(safeOffset, safeLimit);
        }
        int fetchLimit = (int) Math.min(ModpackInspectionPort.MAX_PAGE_LIMIT, (long) safeOffset + safeLimit);
        ItemLookupResult res = inspectItem(query, fetchLimit);
        if (res == null || res.items().isEmpty()) {
            return ModpackInspectionPort.Page.empty(safeOffset, safeLimit);
        }
        String normMod = modId == null ? "" : modId.trim().toLowerCase(java.util.Locale.ROOT);
        String normTag = ItemIdentity.normalizeTagId(tag);
        List<ItemIdentity> filtered = res.items().stream()
                .filter(it -> normMod.isEmpty() || normMod.equals(it.namespace()))
                .filter(it -> normTag.isEmpty() || it.tags().contains(normTag))
                .toList();
        return ModpackInspectionPort.Page.slice(filtered, safeOffset, safeLimit);
    }

    default ModpackInspectionPort.Page<ModpackInspectionPort.EntityInfo> searchEntities(
            String query, String modId, int offset, int limit) {
        return ModpackInspectionPort.Page.empty(offset, limit);
    }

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

    /**
     * Exact local tag membership result separating resolved empty tags, complete indexed
     * membership (unbounded), incomplete/truncated captures, and unresolved/unavailable tags.
     */
    record TagMembershipResolution(
            String tagId,
            boolean resolved,
            boolean complete,
            int totalMemberCount,
            Set<String> memberItemIds,
            String unknownReason) {

        public TagMembershipResolution {
            tagId = ItemIdentity.normalizeTagId(tagId);
            totalMemberCount = Math.max(0, totalMemberCount);
            memberItemIds = memberItemIds == null ? Set.of() : Set.copyOf(memberItemIds);
            if (!resolved) {
                complete = false;
                totalMemberCount = 0;
                memberItemIds = Set.of();
            } else if (totalMemberCount < memberItemIds.size()) {
                totalMemberCount = memberItemIds.size();
            }
            unknownReason = unknownReason == null ? "" : unknownReason.trim();
        }

        public static TagMembershipResolution completeTag(String tagId, Set<String> memberItemIds) {
            Set<String> safe = memberItemIds == null ? Set.of() : Set.copyOf(memberItemIds);
            return new TagMembershipResolution(tagId, true, true, safe.size(), safe, "");
        }

        public static TagMembershipResolution incompleteTag(
                String tagId, Set<String> partialMembers, int knownTotal, String reason) {
            Set<String> safe = partialMembers == null ? Set.of() : Set.copyOf(partialMembers);
            String safeReason = (reason == null || reason.isBlank())
                    ? "tag_membership_incomplete:" + ItemIdentity.normalizeTagId(tagId)
                    : reason.trim();
            return new TagMembershipResolution(
                    tagId, true, false, Math.max(knownTotal, safe.size()), safe, safeReason);
        }

        public static TagMembershipResolution unresolved(String tagId, String reason) {
            String norm = ItemIdentity.normalizeTagId(tagId);
            String safeReason = (reason == null || reason.isBlank())
                    ? "unresolved_tag:#" + norm
                    : reason.trim();
            return new TagMembershipResolution(norm, false, false, 0, Set.of(), safeReason);
        }
    }
}
