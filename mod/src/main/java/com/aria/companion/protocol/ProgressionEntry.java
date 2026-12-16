package com.aria.companion.protocol;

import java.util.List;

/**
 * Minimal progression/quest entry supporting strict visibility filtering before LLM context construction.
 * Hidden or unknown-visibility entries must never have titles, rewards, or secret unlock conditions
 * exposed to the model.
 */
public record ProgressionEntry(
        String entryId,
        String sourceMod,
        String title,
        String summary,
        VisibilityLevel visibility,
        boolean completed,
        List<String> visibleRewards,
        List<String> visibleRequirements,
        String unknownReason) {

    public ProgressionEntry {
        entryId = entryId == null ? "" : entryId.trim();
        sourceMod = sourceMod == null ? "" : sourceMod.trim();
        visibility = visibility == null ? VisibilityLevel.UNKNOWN : visibility;
        if (visibility != VisibilityLevel.PUBLIC) {
            // Defense in depth: never retain hidden/unknown spoilers in redacted progression objects.
            title = "";
            summary = "";
            visibleRewards = List.of();
            visibleRequirements = List.of();
        } else {
            title = title == null ? "" : title.trim();
            summary = summary == null ? "" : summary.trim();
            visibleRewards = visibleRewards == null ? List.of() : List.copyOf(visibleRewards);
            visibleRequirements = visibleRequirements == null ? List.of() : List.copyOf(visibleRequirements);
        }
        unknownReason = unknownReason == null ? "" : unknownReason.trim();
    }

    public static ProgressionEntry publicEntry(
            String entryId,
            String sourceMod,
            String title,
            String summary,
            boolean completed,
            List<String> visibleRewards,
            List<String> visibleRequirements) {
        return new ProgressionEntry(
                entryId,
                sourceMod,
                title,
                summary,
                VisibilityLevel.PUBLIC,
                completed,
                visibleRewards,
                visibleRequirements,
                "");
    }

    public static ProgressionEntry hidden(String entryId, String sourceMod) {
        return new ProgressionEntry(
                entryId,
                sourceMod,
                "",
                "",
                VisibilityLevel.HIDDEN,
                false,
                List.of(),
                List.of(),
                "hidden_progression_filtered");
    }

    public static ProgressionEntry unknown(String entryId, String sourceMod, String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "visibility_unknown" : reason.trim();
        return new ProgressionEntry(
                entryId,
                sourceMod,
                "",
                "",
                VisibilityLevel.UNKNOWN,
                false,
                List.of(),
                List.of(),
                safeReason);
    }
}
