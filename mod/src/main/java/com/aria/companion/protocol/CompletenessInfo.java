package com.aria.companion.protocol;

import java.util.List;

/**
 * Explicit completeness metadata so callers and models always know when results were bounded,
 * truncated, or omitted unsupported mechanics.
 */
public record CompletenessInfo(
        boolean complete,
        int totalCount,
        int returnedCount,
        boolean truncated,
        List<String> omittedReasons,
        List<String> unsupportedCategories) {

    public CompletenessInfo {
        totalCount = Math.max(0, totalCount);
        returnedCount = Math.max(0, returnedCount);
        omittedReasons = omittedReasons == null ? List.of() : List.copyOf(omittedReasons);
        unsupportedCategories = unsupportedCategories == null ? List.of() : List.copyOf(unsupportedCategories);
    }

    public static CompletenessInfo complete(int count) {
        int safe = Math.max(0, count);
        return new CompletenessInfo(true, safe, safe, false, List.of(), List.of());
    }

    public static CompletenessInfo bounded(
            int totalCount,
            int returnedCount,
            List<String> omittedReasons,
            List<String> unsupportedCategories) {
        boolean isTruncated = returnedCount < totalCount;
        boolean isComplete = !isTruncated
                && (omittedReasons == null || omittedReasons.isEmpty())
                && (unsupportedCategories == null || unsupportedCategories.isEmpty());
        return new CompletenessInfo(
                isComplete, totalCount, returnedCount, isTruncated, omittedReasons, unsupportedCategories);
    }
}
