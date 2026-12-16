package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Bounded, immutable structured processing metadata for a recipe (machine category, heating,
 * duration, per-tick resource consumption, multi-stage structure, and explicit known/unknown
 * operational requirements).
 */
public record RecipeProcessMetadata(
        String extractionMethod,
        String machineCategory,
        Integer processingTimeTicks,
        String heatRequirement,
        Boolean perTickConsumption,
        int stageCount,
        int loops,
        List<RecipeStageSpec> stages,
        List<String> knownRequirements,
        List<String> unknownRequirements) {

    public static final String METHOD_STANDARD = "STANDARD";
    public static final String METHOD_CODEC_JSON = "CODEC_JSON";
    public static final String METHOD_FALLBACK_MIXED = "FALLBACK_MIXED";
    public static final String METHOD_REJECTED_DYNAMIC = "REJECTED_DYNAMIC";
    public static final String METHOD_UNSUPPORTED_SCHEMA = "UNSUPPORTED_SCHEMA";

    public static final String HEAT_NONE = "NONE";
    public static final String HEAT_HEATED = "HEATED";
    public static final String HEAT_SUPERHEATED = "SUPERHEATED";
    public static final String HEAT_BLOCK_SOURCE = "HEAT_SOURCE_REQUIRED";

    private static final int MAX_REQUIREMENTS = 16;

    public static final RecipeProcessMetadata NONE = new RecipeProcessMetadata(
            METHOD_STANDARD,
            "",
            null,
            "",
            null,
            1,
            1,
            List.of(),
            List.of(),
            List.of());

    public RecipeProcessMetadata {
        extractionMethod = (extractionMethod == null || extractionMethod.isBlank())
                ? METHOD_STANDARD
                : sanitizeInlineToken(extractionMethod, 48).toUpperCase(Locale.ROOT);
        machineCategory = machineCategory == null ? "" : sanitizeInlineToken(machineCategory, 80).toLowerCase(Locale.ROOT);
        if (processingTimeTicks != null && processingTimeTicks < 0) {
            processingTimeTicks = 0;
        }
        heatRequirement = heatRequirement == null ? "" : sanitizeInlineToken(heatRequirement, 48).toUpperCase(Locale.ROOT);
        stageCount = Math.max(1, Math.min(256, stageCount));
        loops = Math.max(1, Math.min(64, loops));
        if (stages == null || stages.isEmpty()) {
            stages = List.of();
        } else if (stages.size() > RecipeStageSpec.MAX_STAGES_PER_RECIPE) {
            stages = List.copyOf(stages.subList(0, RecipeStageSpec.MAX_STAGES_PER_RECIPE));
        } else {
            stages = List.copyOf(stages);
        }
        knownRequirements = boundStrings(knownRequirements);
        unknownRequirements = boundStrings(unknownRequirements);
    }

    private static String sanitizeInlineToken(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u00A7' && i + 1 < raw.length()) {
                i++;
                continue;
            }
            if (c == '\n' || c == '\r' || c == '\t' || Character.isISOControl(c)) {
                if (!prevSpace && !sb.isEmpty()) {
                    sb.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            if (c == ' ') {
                if (!prevSpace && !sb.isEmpty()) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
            if (sb.length() >= maxLen) {
                break;
            }
        }
        return sb.toString().trim();
    }

    public boolean requiresHeating() {
        return !heatRequirement.isEmpty() && !HEAT_NONE.equals(heatRequirement);
    }

    public boolean isMultiStage() {
        return stageCount > 1 || loops > 1 || !stages.isEmpty();
    }

    public boolean hasUnknownRequirements() {
        return !unknownRequirements.isEmpty();
    }

    private static List<String> boundStrings(List<String> source) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        List<String> out = new java.util.ArrayList<>(Math.min(MAX_REQUIREMENTS, source.size()));
        for (String item : source) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String clean = sanitizeInlineToken(item, 96);
            if (!clean.isEmpty()) {
                out.add(clean);
                if (out.size() >= MAX_REQUIREMENTS) {
                    break;
                }
            }
        }
        return List.copyOf(out);
    }
}
