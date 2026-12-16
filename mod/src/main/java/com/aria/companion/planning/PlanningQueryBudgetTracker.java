package com.aria.companion.planning;

import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningQueryBudget;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Mutable per-turn read-only local query budget enforcer for J4 planning turns.
 * Tracks knowledge-port calls, candidate items inspected, routes produced, and serialized context size.
 */
final class PlanningQueryBudgetTracker {
    static final String REASON_KNOWLEDGE_CALL_CAP = "knowledge_call_budget_reached";
    static final String REASON_CANDIDATE_ITEM_CAP = "candidate_item_budget_reached";
    static final String REASON_ROUTE_CAP = "routes_capped_at_max";
    static final String REASON_CONTEXT_BYTES_CAP = "context_byte_budget_trimmed";

    private final int maxKnowledgeCalls;
    private final int maxCandidateItems;
    private final int maxRoutes;
    private final int maxContextBytes;

    private int actualKnowledgeCalls;
    private int actualCandidateItems;
    private int actualRoutes;
    private int actualContextBytes;
    private boolean truncated;
    private final Set<String> truncationReasons = new LinkedHashSet<>();

    PlanningQueryBudgetTracker(
            int maxKnowledgeCalls,
            int maxCandidateItems,
            int maxRoutes,
            int maxContextBytes) {
        this.maxKnowledgeCalls = Math.max(1, maxKnowledgeCalls);
        this.maxCandidateItems = Math.max(1, maxCandidateItems);
        this.maxRoutes = Math.max(1, Math.min(3, maxRoutes));
        this.maxContextBytes = Math.max(1_024, maxContextBytes);
    }

    static PlanningQueryBudgetTracker defaults() {
        return new PlanningQueryBudgetTracker(
                PlanningQueryBudget.DEFAULT_MAX_KNOWLEDGE_CALLS,
                PlanningQueryBudget.DEFAULT_MAX_CANDIDATE_ITEMS,
                PlanningQueryBudget.DEFAULT_MAX_ROUTES,
                PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES);
    }

    static PlanningQueryBudgetTracker fromExisting(PlanningQueryBudget seed) {
        if (seed == null) {
            return defaults();
        }
        PlanningQueryBudgetTracker tracker = new PlanningQueryBudgetTracker(
                seed.maxKnowledgeCalls(),
                seed.maxCandidateItems(),
                seed.maxRoutes(),
                seed.maxContextBytes());
        tracker.actualKnowledgeCalls = seed.actualKnowledgeCalls();
        tracker.actualCandidateItems = seed.actualCandidateItems();
        tracker.actualRoutes = seed.actualRoutes();
        tracker.actualContextBytes = seed.actualContextBytes();
        tracker.truncated = seed.truncated();
        tracker.truncationReasons.addAll(seed.truncationReasons());
        return tracker;
    }

    int maxKnowledgeCalls() {
        return maxKnowledgeCalls;
    }

    int maxCandidateItems() {
        return maxCandidateItems;
    }

    int maxRoutes() {
        return maxRoutes;
    }

    int maxContextBytes() {
        return maxContextBytes;
    }

    boolean tryConsumeKnowledgeCall() {
        if (actualKnowledgeCalls >= maxKnowledgeCalls) {
            markTruncated(REASON_KNOWLEDGE_CALL_CAP);
            return false;
        }
        actualKnowledgeCalls++;
        return true;
    }

    boolean tryConsumeCandidateItem() {
        if (actualCandidateItems >= maxCandidateItems) {
            markTruncated(REASON_CANDIDATE_ITEM_CAP);
            return false;
        }
        actualCandidateItems++;
        return true;
    }

    void recordCandidateItemsObserved(int count) {
        if (count <= 0) {
            return;
        }
        if (count > maxCandidateItems) {
            actualCandidateItems = maxCandidateItems;
            markTruncated(REASON_CANDIDATE_ITEM_CAP);
        } else {
            actualCandidateItems = Math.max(actualCandidateItems, count);
        }
    }

    void recordRouteCount(int totalCandidateCount, int emittedCount) {
        actualRoutes = Math.max(0, Math.min(maxRoutes, emittedCount));
        if (totalCandidateCount > maxRoutes) {
            markTruncated(REASON_ROUTE_CAP);
        }
    }

    void recordContextBytes(int bytes, boolean trimmed) {
        actualContextBytes = Math.max(0, bytes);
        if (trimmed || bytes > maxContextBytes) {
            markTruncated(REASON_CONTEXT_BYTES_CAP);
        }
    }

    void markTruncated(String reason) {
        truncated = true;
        if (reason != null && !reason.isBlank()) {
            truncationReasons.add(reason.trim());
        }
    }

    PlanningQueryBudget snapshot() {
        return new PlanningQueryBudget(
                maxKnowledgeCalls,
                actualKnowledgeCalls,
                maxCandidateItems,
                actualCandidateItems,
                maxRoutes,
                actualRoutes,
                maxContextBytes,
                actualContextBytes,
                truncated,
                List.copyOf(truncationReasons));
    }

    /**
     * Conservative UTF-8 byte estimate for bounded planning context payload.
     */
    static int estimateContextBytes(
            List<PlanningEvidenceItem> activeEvidence,
            List<InventoryAccountingRow> accounting,
            List<PlannedRouteCandidate> routes,
            List<String> uncertainties,
            String groundedReplyZh) {
        int bytes = 256;
        if (activeEvidence != null) {
            for (PlanningEvidenceItem item : activeEvidence) {
                if (item == null) {
                    continue;
                }
                bytes += utf8Len(item.evidenceId())
                        + utf8Len(item.kind())
                        + utf8Len(item.source())
                        + utf8Len(item.summary())
                        + utf8Len(item.unknownReason())
                        + (item.data().isEmpty() ? 0 : utf8Len(item.data().toString()))
                        + 64;
            }
        }
        if (accounting != null) {
            for (InventoryAccountingRow row : accounting) {
                if (row == null) {
                    continue;
                }
                bytes += utf8Len(row.itemId()) + utf8Len(row.componentSignature()) + 64;
                for (String r : row.unknownReasons()) {
                    bytes += utf8Len(r) + 4;
                }
            }
        }
        if (routes != null) {
            for (PlannedRouteCandidate route : routes) {
                if (route == null) {
                    continue;
                }
                bytes += utf8Len(route.routeId())
                        + utf8Len(route.title())
                        + utf8Len(route.dailyGameplayBenefit())
                        + utf8Len(route.investmentAndRisk())
                        + utf8Len(route.immediateVerifiableStep())
                        + utf8Len(route.teachingBreakdownZh())
                        + 128;
                for (String s : route.bypassedSteps()) {
                    bytes += utf8Len(s) + 4;
                }
                for (String s : route.remainingDependencies()) {
                    bytes += utf8Len(s) + 4;
                }
            }
        }
        if (uncertainties != null) {
            for (String u : uncertainties) {
                bytes += utf8Len(u) + 8;
            }
        }
        bytes += utf8Len(groundedReplyZh);
        return bytes;
    }

    private static int utf8Len(String s) {
        return (s == null || s.isEmpty()) ? 0 : s.getBytes(StandardCharsets.UTF_8).length;
    }
}
