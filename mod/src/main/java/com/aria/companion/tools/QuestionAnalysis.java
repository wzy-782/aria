package com.aria.companion.tools;

/**
 * Structured intent and subject extraction result for an English or Chinese player question.
 */
record QuestionAnalysis(
        QueryKind kind,
        String explicitSubjectQuery,
        boolean deicticReference,
        boolean asksUsesToo) {

    enum QueryKind {
        HELD_ITEM,
        ITEM_USES,
        CRAFTING_RECIPE,
        MATERIAL_SHORTFALL,
        ITEM_COUNT,
        CHEST_CONTENTS,
        MACHINE_PROCESSING,
        PROCESS_HEATING,
        OUTPUT_PROBABILITY,
        RECIPE_DIAGNOSIS,
        GENERAL_MODPACK
    }
}
