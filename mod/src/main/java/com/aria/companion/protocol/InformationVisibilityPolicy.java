package com.aria.companion.protocol;

import java.util.List;

/**
 * Policy boundary ensuring hidden progression, secret rewards, unexplored structures,
 * and unopened loot containers are never exposed to the LLM.
 * Unknown visibility defaults conservatively to non-exposure.
 */
public interface InformationVisibilityPolicy {
    VisibilityLevel classifyProgression(ProgressionEntry entry);

    VisibilityLevel classifyContainerAccess(
            boolean playerAuthorized,
            boolean unopenedLootContainer,
            boolean chunkLoaded,
            boolean visibilityDeterminable);

    List<ProgressionEntry> filterVisibleProgression(List<ProgressionEntry> rawEntries);

    KnowledgeEvidenceBundle filterForModelContext(KnowledgeEvidenceBundle rawBundle);
}
