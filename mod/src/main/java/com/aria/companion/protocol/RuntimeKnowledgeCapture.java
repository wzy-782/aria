package com.aria.companion.protocol;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable game-thread capture of loaded item registry metadata, item tags, and active runtime recipes.
 * Constructed on the server thread on startup/reload and indexed off-thread by {@link ModpackKnowledgePort}.
 */
public record RuntimeKnowledgeCapture(
        long generation,
        long capturedAtMs,
        List<ItemIdentity> registeredItems,
        Map<String, List<String>> tagToItemIds,
        List<RecipeRecord> loadedRecipes,
        List<String> unsupportedCategories,
        boolean complete,
        List<String> unknownReasons,
        List<InstalledModMetadata> installedMods,
        List<ModpackInspectionPort.EntityInfo> registeredEntities,
        List<ModpackInspectionPort.DimensionInfo> registeredDimensions,
        Map<String, Integer> blockCountsByNamespace,
        ModpackInspectionPort.ModpackIdentity modpackIdentity) {

    public RuntimeKnowledgeCapture(
            long generation,
            long capturedAtMs,
            List<ItemIdentity> registeredItems,
            Map<String, List<String>> tagToItemIds,
            List<RecipeRecord> loadedRecipes,
            List<String> unsupportedCategories,
            boolean complete,
            List<String> unknownReasons,
            List<InstalledModMetadata> installedMods) {
        this(
                generation,
                capturedAtMs,
                registeredItems,
                tagToItemIds,
                loadedRecipes,
                unsupportedCategories,
                complete,
                unknownReasons,
                installedMods,
                List.of(),
                List.of(),
                Map.of(),
                ModpackInspectionPort.ModpackIdentity.EMPTY);
    }

    public RuntimeKnowledgeCapture(
            long generation,
            long capturedAtMs,
            List<ItemIdentity> registeredItems,
            Map<String, List<String>> tagToItemIds,
            List<RecipeRecord> loadedRecipes,
            List<String> unsupportedCategories,
            boolean complete,
            List<String> unknownReasons) {
        this(
                generation,
                capturedAtMs,
                registeredItems,
                tagToItemIds,
                loadedRecipes,
                unsupportedCategories,
                complete,
                unknownReasons,
                List.of());
    }

    public RuntimeKnowledgeCapture {
        generation = Math.max(0L, generation);
        capturedAtMs = capturedAtMs <= 0L ? System.currentTimeMillis() : capturedAtMs;
        registeredItems = registeredItems == null ? List.of() : List.copyOf(registeredItems);
        if (tagToItemIds == null || tagToItemIds.isEmpty()) {
            tagToItemIds = Map.of();
        } else {
            Map<String, List<String>> frozenTags = new LinkedHashMap<>(tagToItemIds.size());
            for (Map.Entry<String, List<String>> entry : tagToItemIds.entrySet()) {
                String normTag = ItemIdentity.normalizeTagId(entry.getKey());
                if (!normTag.isEmpty() && entry.getValue() != null) {
                    frozenTags.put(normTag, List.copyOf(entry.getValue()));
                }
            }
            tagToItemIds = Map.copyOf(frozenTags);
        }
        loadedRecipes = loadedRecipes == null ? List.of() : List.copyOf(loadedRecipes);
        unsupportedCategories = unsupportedCategories == null ? List.of() : List.copyOf(unsupportedCategories);
        unknownReasons = unknownReasons == null ? List.of() : List.copyOf(unknownReasons);
        installedMods = installedMods == null ? List.of() : List.copyOf(installedMods);
        registeredEntities = registeredEntities == null ? List.of() : List.copyOf(registeredEntities);
        registeredDimensions = registeredDimensions == null ? List.of() : List.copyOf(registeredDimensions);
        if (blockCountsByNamespace == null || blockCountsByNamespace.isEmpty()) {
            blockCountsByNamespace = Map.of();
        } else {
            Map<String, Integer> frozenBlocks = new LinkedHashMap<>(blockCountsByNamespace.size());
            for (Map.Entry<String, Integer> entry : blockCountsByNamespace.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null
                        && entry.getValue() > 0) {
                    frozenBlocks.put(entry.getKey().trim().toLowerCase(java.util.Locale.ROOT), entry.getValue());
                }
            }
            blockCountsByNamespace = Map.copyOf(frozenBlocks);
        }
        modpackIdentity = modpackIdentity == null ? ModpackInspectionPort.ModpackIdentity.EMPTY : modpackIdentity;
    }

    public static RuntimeKnowledgeCapture empty(long generation, String reason) {
        return new RuntimeKnowledgeCapture(
                generation,
                System.currentTimeMillis(),
                List.of(),
                Map.of(),
                List.of(),
                List.of(),
                false,
                (reason == null || reason.isBlank()) ? List.of("runtime_knowledge_unavailable") : List.of(reason.trim()));
    }
}
