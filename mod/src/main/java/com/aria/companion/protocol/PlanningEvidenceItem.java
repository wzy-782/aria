package com.aria.companion.protocol;

import java.util.Map;

/**
 * Visible, active, non-hidden evidence item consumed by the J4 adventure planner.
 */
public record PlanningEvidenceItem(
        String evidenceId,
        String kind,
        EvidenceStatus status,
        Long observedAtMs,
        Long freshnessMs,
        String source,
        String summary,
        boolean untrusted,
        String unknownReason,
        Map<String, Object> data) {

    public PlanningEvidenceItem {
        evidenceId = evidenceId == null ? "" : evidenceId.trim();
        kind = (kind == null || kind.isBlank()) ? "unknown_marker" : kind.trim();
        status = status == null ? EvidenceStatus.UNKNOWN : status;
        if (observedAtMs != null && observedAtMs <= 0L) {
            observedAtMs = null;
        }
        if (freshnessMs != null && freshnessMs < 0L) {
            freshnessMs = 0L;
        }
        source = source == null ? "" : source.trim();
        summary = summary == null ? "" : summary.trim();
        unknownReason = unknownReason == null ? "" : unknownReason.trim();
        data = ImmutableValueSupport.freezeMap(data);
    }
}
