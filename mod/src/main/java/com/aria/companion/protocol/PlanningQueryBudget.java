package com.aria.companion.protocol;

import java.util.List;

/**
 * Explicit read-only local query budget and truncation signals for J4 planning turns.
 */
public record PlanningQueryBudget(
        int maxKnowledgeCalls,
        int actualKnowledgeCalls,
        int maxCandidateItems,
        int actualCandidateItems,
        int maxRoutes,
        int actualRoutes,
        int maxContextBytes,
        int actualContextBytes,
        boolean truncated,
        List<String> truncationReasons) {

    public static final int DEFAULT_MAX_KNOWLEDGE_CALLS = 12;
    public static final int DEFAULT_MAX_CANDIDATE_ITEMS = 12;
    public static final int DEFAULT_MAX_ROUTES = 3;
    public static final int DEFAULT_MAX_CONTEXT_BYTES = 12_288;

    public PlanningQueryBudget {
        maxKnowledgeCalls = Math.max(1, maxKnowledgeCalls);
        actualKnowledgeCalls = Math.max(0, actualKnowledgeCalls);
        maxCandidateItems = Math.max(1, maxCandidateItems);
        actualCandidateItems = Math.max(0, actualCandidateItems);
        maxRoutes = Math.max(1, Math.min(3, maxRoutes));
        actualRoutes = Math.max(0, actualRoutes);
        maxContextBytes = Math.max(1_024, maxContextBytes);
        actualContextBytes = Math.max(0, actualContextBytes);
        truncationReasons = truncationReasons == null ? List.of() : List.copyOf(truncationReasons);
        truncated = truncated || !truncationReasons.isEmpty();
    }

    public static PlanningQueryBudget empty() {
        return new PlanningQueryBudget(
                DEFAULT_MAX_KNOWLEDGE_CALLS,
                0,
                DEFAULT_MAX_CANDIDATE_ITEMS,
                0,
                DEFAULT_MAX_ROUTES,
                0,
                DEFAULT_MAX_CONTEXT_BYTES,
                0,
                false,
                List.of());
    }
}
