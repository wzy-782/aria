package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;

/**
 * Immutable step descriptor inside a verified multi-stage processing recipe
 * (for example Create {@code sequenced_assembly}).
 */
public record RecipeStageSpec(
        int stepIndex,
        String stepType,
        String transitionalItemId,
        List<RecipeIngredientSpec> inputs,
        String heatRequirement,
        Integer processingTimeTicks,
        List<String> stageNotes) {

    public static final int MAX_STAGES_PER_RECIPE = 16;
    private static final int MAX_STAGE_INPUTS = 8;
    private static final int MAX_STAGE_NOTES = 6;

    public RecipeStageSpec {
        stepIndex = Math.max(0, stepIndex);
        stepType = stepType == null ? "" : stepType.trim().toLowerCase(Locale.ROOT);
        transitionalItemId = transitionalItemId == null ? "" : transitionalItemId.trim().toLowerCase(Locale.ROOT);
        if (inputs == null || inputs.isEmpty()) {
            inputs = List.of();
        } else if (inputs.size() > MAX_STAGE_INPUTS) {
            inputs = List.copyOf(inputs.subList(0, MAX_STAGE_INPUTS));
        } else {
            inputs = List.copyOf(inputs);
        }
        heatRequirement = heatRequirement == null ? "" : heatRequirement.trim().toUpperCase(Locale.ROOT);
        if (processingTimeTicks != null && processingTimeTicks < 0) {
            processingTimeTicks = 0;
        }
        if (stageNotes == null || stageNotes.isEmpty()) {
            stageNotes = List.of();
        } else if (stageNotes.size() > MAX_STAGE_NOTES) {
            stageNotes = List.copyOf(stageNotes.subList(0, MAX_STAGE_NOTES));
        } else {
            stageNotes = List.copyOf(stageNotes);
        }
    }
}
