package com.aria.companion.protocol;

/**
 * Freshness and provenance metadata attached to J3 knowledge and inventory queries.
 * {@code observedAtMs} and {@code freshnessMs} remain {@code null} when unknown rather than
 * silently defaulting to {@code 0}.
 */
public record DataFreshness(
        EvidenceStatus status,
        Long observedAtMs,
        Long freshnessMs,
        String source,
        String unknownReason) {

    public DataFreshness {
        status = status == null ? EvidenceStatus.UNKNOWN : status;
        if (observedAtMs != null && observedAtMs <= 0L) {
            observedAtMs = null;
        }
        if (freshnessMs != null && freshnessMs < 0L) {
            freshnessMs = 0L;
        }
        source = source == null ? "" : source.trim();
        unknownReason = unknownReason == null ? "" : unknownReason.trim();
    }

    public static DataFreshness verifiedCurrent(long observedAtMs, String source) {
        long safeTs = observedAtMs > 0L ? observedAtMs : System.currentTimeMillis();
        return new DataFreshness(EvidenceStatus.VERIFIED_CURRENT, safeTs, 0L, source, "");
    }

    public static DataFreshness historical(long observedAtMs, long nowMs, String source) {
        Long safeObs = observedAtMs > 0L ? observedAtMs : null;
        Long age = (safeObs != null && nowMs >= safeObs) ? (nowMs - safeObs) : null;
        return new DataFreshness(EvidenceStatus.HISTORICAL_OBSERVATION, safeObs, age, source, "");
    }

    public static DataFreshness incomplete(Long observedAtMs, String source, String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "incomplete_data" : reason.trim();
        return new DataFreshness(EvidenceStatus.INCOMPLETE, observedAtMs, null, source, safeReason);
    }

    public static DataFreshness unknown(String source, String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "unknown" : reason.trim();
        return new DataFreshness(EvidenceStatus.UNKNOWN, null, null, source, safeReason);
    }
}
