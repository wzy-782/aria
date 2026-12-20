package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Bounded, question-relevant, visibility-filtered J3 evidence bundle passed from local Java
 * knowledge and inventory services into the AI turn request.
 *
 * <p>Security &amp; bounds invariants:
 * <ul>
 *   <li>Only question-relevant items, recipes, usages, counts, and containers are included.</li>
 *   <li>Hidden quests, hidden rewards, secret unlock conditions, and unopened loot containers are
 *       never included.</li>
 *   <li>Any {@link ProgressionEntry} whose visibility is not {@link VisibilityLevel#PUBLIC} is
 *       stripped in the canonical constructor as defense in depth.</li>
 * </ul>
 */
public record KnowledgeEvidenceBundle(
        String queryKind,
        String resolvedSubjectId,
        DataFreshness dataFreshness,
        CompletenessInfo completeness,
        List<ItemIdentity> matchedItems,
        List<RecipeRecord> recipes,
        List<ItemUsageEntry> usages,
        List<MaterialShortfallEntry> shortfalls,
        List<AggregatedItemCount> relevantItemCounts,
        List<ObservedContainerRecord> relevantContainers,
        List<ProgressionEntry> publicProgression,
        boolean hasUnknownVisibilityProgression,
        List<String> unsupportedMechanicsNotes,
        List<String> unknownReasons,
        List<String> contextNotices,
        List<PerceivedObjectSnapshot> perceivedObjects,
        List<ExternalKnowledgeLookupDescriptor> externalLookupDescriptors,
        List<ExplorationObservation> explorationObservations) {

    public static final int MAX_MATCHED_ITEMS = 8;
    public static final int MAX_RECIPES = 8;
    public static final int MAX_USAGES = 10;
    public static final int MAX_SHORTFALLS = 16;
    public static final int MAX_ITEM_COUNTS = 12;
    public static final int MAX_RELEVANT_CONTAINERS = 4;
    public static final int MAX_PUBLIC_PROGRESSION = 6;
    public static final int MAX_PERCEIVED_OBJECTS = 4;
    public static final int MAX_EXTERNAL_LOOKUPS = 4;
    public static final int MAX_EXPLORATION_OBSERVATIONS = 8;

    public KnowledgeEvidenceBundle(
            String queryKind,
            String resolvedSubjectId,
            DataFreshness dataFreshness,
            CompletenessInfo completeness,
            List<ItemIdentity> matchedItems,
            List<RecipeRecord> recipes,
            List<ItemUsageEntry> usages,
            List<MaterialShortfallEntry> shortfalls,
            List<AggregatedItemCount> relevantItemCounts,
            List<ObservedContainerRecord> relevantContainers,
            List<ProgressionEntry> publicProgression,
            boolean hasUnknownVisibilityProgression,
            List<String> unsupportedMechanicsNotes,
            List<String> unknownReasons,
            List<String> contextNotices) {
        this(
                queryKind,
                resolvedSubjectId,
                dataFreshness,
                completeness,
                matchedItems,
                recipes,
                usages,
                shortfalls,
                relevantItemCounts,
                relevantContainers,
                publicProgression,
                hasUnknownVisibilityProgression,
                unsupportedMechanicsNotes,
                unknownReasons,
                contextNotices,
                List.of(),
                List.of(),
                List.of());
    }

    public KnowledgeEvidenceBundle {
        queryKind = (queryKind == null || queryKind.isBlank()) ? "GENERAL_MODPACK" : queryKind.trim();
        resolvedSubjectId = resolvedSubjectId == null ? "" : resolvedSubjectId.trim();
        dataFreshness = dataFreshness == null
                ? DataFreshness.unknown("knowledge_bundle", "freshness_unspecified")
                : dataFreshness;
        completeness = completeness == null ? CompletenessInfo.complete(0) : completeness;
        matchedItems = boundList(matchedItems, MAX_MATCHED_ITEMS);
        recipes = boundList(recipes, MAX_RECIPES);
        usages = boundList(usages, MAX_USAGES);
        shortfalls = boundList(shortfalls, MAX_SHORTFALLS);
        relevantItemCounts = boundList(relevantItemCounts, MAX_ITEM_COUNTS);
        relevantContainers = boundList(relevantContainers, MAX_RELEVANT_CONTAINERS);

        boolean unknownProgressionSeen = hasUnknownVisibilityProgression;
        List<ProgressionEntry> filteredProg = new ArrayList<>();
        if (publicProgression != null) {
            for (ProgressionEntry entry : publicProgression) {
                if (entry == null) {
                    continue;
                }
                if (entry.visibility() == VisibilityLevel.PUBLIC) {
                    if (filteredProg.size() < MAX_PUBLIC_PROGRESSION) {
                        filteredProg.add(entry);
                    }
                } else if (entry.visibility() == VisibilityLevel.UNKNOWN) {
                    unknownProgressionSeen = true;
                }
            }
        }
        publicProgression = List.copyOf(filteredProg);
        hasUnknownVisibilityProgression = unknownProgressionSeen;

        unsupportedMechanicsNotes = unsupportedMechanicsNotes == null
                ? List.of()
                : List.copyOf(unsupportedMechanicsNotes);
        unknownReasons = unknownReasons == null ? List.of() : List.copyOf(unknownReasons);
        contextNotices = contextNotices == null ? List.of() : List.copyOf(contextNotices);
        perceivedObjects = boundList(perceivedObjects, MAX_PERCEIVED_OBJECTS);
        externalLookupDescriptors = boundList(externalLookupDescriptors, MAX_EXTERNAL_LOOKUPS);

        List<ExplorationObservation> filteredObs = new ArrayList<>();
        if (explorationObservations != null) {
            for (ExplorationObservation obs : explorationObservations) {
                if (obs != null && obs.isPublic() && filteredObs.size() < MAX_EXPLORATION_OBSERVATIONS) {
                    filteredObs.add(obs);
                }
            }
        }
        explorationObservations = List.copyOf(filteredObs);
    }

    public KnowledgeEvidenceBundle withExplorationObservations(List<ExplorationObservation> nextObservations) {
        return new KnowledgeEvidenceBundle(
                queryKind,
                resolvedSubjectId,
                dataFreshness,
                completeness,
                matchedItems,
                recipes,
                usages,
                shortfalls,
                relevantItemCounts,
                relevantContainers,
                publicProgression,
                hasUnknownVisibilityProgression,
                unsupportedMechanicsNotes,
                unknownReasons,
                contextNotices,
                perceivedObjects,
                externalLookupDescriptors,
                nextObservations);
    }

    private static <T> List<T> boundList(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        if (source.size() <= max) {
            return List.copyOf(source);
        }
        return List.copyOf(source.subList(0, max));
    }
}
