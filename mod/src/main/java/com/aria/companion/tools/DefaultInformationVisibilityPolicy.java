package com.aria.companion.tools;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Default J3 {@link InformationVisibilityPolicy} enforcing strict pre-context filtering of
 * hidden progression, hidden rewards, secret unlock conditions, unexplored structures, and
 * unopened loot containers. Any undeterminable visibility defaults conservatively to
 * {@link VisibilityLevel#UNKNOWN} and is never leaked into model context.
 */
public final class DefaultInformationVisibilityPolicy implements InformationVisibilityPolicy {

    public DefaultInformationVisibilityPolicy() {}

    @Override
    public VisibilityLevel classifyProgression(ProgressionEntry entry) {
        if (entry == null) {
            return VisibilityLevel.UNKNOWN;
        }
        VisibilityLevel declared = entry.visibility();
        if (declared == null || declared == VisibilityLevel.UNKNOWN) {
            return VisibilityLevel.UNKNOWN;
        }
        if (declared == VisibilityLevel.HIDDEN) {
            return VisibilityLevel.HIDDEN;
        }
        String reason = entry.unknownReason().toLowerCase(Locale.ROOT);
        if (!reason.isEmpty()) {
            if (containsAny(reason, "hidden", "secret", "unexplored", "restricted")) {
                return VisibilityLevel.HIDDEN;
            }
            return VisibilityLevel.UNKNOWN;
        }
        if (entry.entryId().isBlank() && entry.title().isBlank() && entry.summary().isBlank()) {
            return VisibilityLevel.UNKNOWN;
        }
        return VisibilityLevel.PUBLIC;
    }

    /**
     * Helper classifying raw progression/quest visibility metadata when deciding whether an entry
     * may be exposed as {@link VisibilityLevel#PUBLIC}.
     */
    public VisibilityLevel classifyProgressionFlags(
            boolean hiddenByMod,
            boolean secretUnlock,
            boolean unexploredStructure,
            boolean visibilityDeterminable) {
        if (!visibilityDeterminable) {
            return VisibilityLevel.UNKNOWN;
        }
        if (hiddenByMod || secretUnlock || unexploredStructure) {
            return VisibilityLevel.HIDDEN;
        }
        return VisibilityLevel.PUBLIC;
    }

    @Override
    public VisibilityLevel classifyContainerAccess(
            boolean playerAuthorized,
            boolean unopenedLootContainer,
            boolean chunkLoaded,
            boolean visibilityDeterminable) {
        if (!visibilityDeterminable) {
            return VisibilityLevel.UNKNOWN;
        }
        if (unopenedLootContainer || !playerAuthorized) {
            return VisibilityLevel.HIDDEN;
        }
        if (!chunkLoaded) {
            return VisibilityLevel.UNKNOWN;
        }
        return VisibilityLevel.PUBLIC;
    }

    @Override
    public List<ProgressionEntry> filterVisibleProgression(List<ProgressionEntry> rawEntries) {
        if (rawEntries == null || rawEntries.isEmpty()) {
            return List.of();
        }
        List<ProgressionEntry> visible = new ArrayList<>();
        for (ProgressionEntry entry : rawEntries) {
            if (classifyProgression(entry) == VisibilityLevel.PUBLIC) {
                visible.add(entry);
            }
        }
        return List.copyOf(visible);
    }

    @Override
    public KnowledgeEvidenceBundle filterForModelContext(KnowledgeEvidenceBundle rawBundle) {
        if (rawBundle == null) {
            return null;
        }

        boolean unknownProgressionSeen = rawBundle.hasUnknownVisibilityProgression();
        List<ProgressionEntry> visibleProgression = new ArrayList<>();
        for (ProgressionEntry entry : rawBundle.publicProgression()) {
            VisibilityLevel level = classifyProgression(entry);
            if (level == VisibilityLevel.PUBLIC) {
                if (visibleProgression.size() < KnowledgeEvidenceBundle.MAX_PUBLIC_PROGRESSION) {
                    visibleProgression.add(entry);
                }
            } else if (level == VisibilityLevel.UNKNOWN) {
                unknownProgressionSeen = true;
            }
        }

        List<ObservedContainerRecord> filteredContainers = new ArrayList<>();
        LinkedHashSet<String> mergedUnknownReasons = new LinkedHashSet<>(rawBundle.unknownReasons());

        for (ObservedContainerRecord container : rawBundle.relevantContainers()) {
            if (container == null) {
                continue;
            }
            if (isRestrictedOrHiddenContainer(container)) {
                String reason = container.unknownReason().toLowerCase(Locale.ROOT);
                if (reason.contains("unopened_loot")) {
                    mergedUnknownReasons.add("unopened_loot_container_restricted");
                }
                continue;
            }
            if (container.status() == EvidenceStatus.UNKNOWN && !container.unknownReason().isEmpty()) {
                mergedUnknownReasons.add(container.unknownReason());
            }
            if (filteredContainers.size() < KnowledgeEvidenceBundle.MAX_RELEVANT_CONTAINERS) {
                filteredContainers.add(container);
            }
        }

        List<ExplorationObservation> visibleObservations = new ArrayList<>();
        for (ExplorationObservation obs : rawBundle.explorationObservations()) {
            if (obs != null
                    && obs.visibility() == VisibilityLevel.PUBLIC
                    && visibleObservations.size() < KnowledgeEvidenceBundle.MAX_EXPLORATION_OBSERVATIONS) {
                visibleObservations.add(obs);
            }
        }

        return new KnowledgeEvidenceBundle(
                rawBundle.queryKind(),
                rawBundle.resolvedSubjectId(),
                rawBundle.dataFreshness(),
                rawBundle.completeness(),
                rawBundle.matchedItems(),
                rawBundle.recipes(),
                rawBundle.usages(),
                rawBundle.shortfalls(),
                rawBundle.relevantItemCounts(),
                filteredContainers,
                visibleProgression,
                unknownProgressionSeen,
                rawBundle.unsupportedMechanicsNotes(),
                List.copyOf(mergedUnknownReasons),
                rawBundle.contextNotices(),
                rawBundle.perceivedObjects(),
                rawBundle.externalLookupDescriptors(),
                List.copyOf(visibleObservations));
    }

    static boolean isRestrictedOrHiddenContainer(ObservedContainerRecord container) {
        if (container == null) {
            return true;
        }
        String unknownReason = container.unknownReason().toLowerCase(Locale.ROOT);
        if (containsAny(
                unknownReason,
                "unopened_loot",
                "loot_container_restricted",
                "unauthorized",
                "unexplored",
                "hidden_container",
                "secret")) {
            return true;
        }
        for (String reason : container.unsupportedReasons()) {
            String low = reason == null ? "" : reason.toLowerCase(Locale.ROOT);
            if (containsAny(low, "unopened_loot", "unauthorized", "unexplored", "hidden_container")) {
                return true;
            }
        }
        String type = container.identity().containerType().toLowerCase(Locale.ROOT);
        String label = container.identity().label().toLowerCase(Locale.ROOT);
        if (containsAny(type, "unopened_loot", "loot_table", "unexplored")
                || containsAny(label, "unopened_loot", "unexplored_structure")) {
            return true;
        }
        return false;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
