package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for {@link DefaultTurnEvidenceProvider} {@code PROCESS_HEATING} resolution
 * covering BUG-ME-001 ({@code UNKNOWN}/{@code unrecognized_heat_requirement}, empty heat under
 * fallback/unverified schemas, stage-level {@code UNKNOWN}, mixed multi-recipe uncertainty) as
 * well as confirmed {@code NONE}, {@code HEATED}, {@code SUPERHEATED}, and
 * {@code HEAT_SOURCE_REQUIRED} cases.
 */
class ProcessHeatingRegressionTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-heat-reg", "save-heat-reg", "player-heat-reg");

    private static TurnGameContextCapture emptyContext() {
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 2_000_000L),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                2_000_000L,
                "minecraft:overworld",
                List.of());
    }

    private static RecipeRecord moddedRecipe(
            String recipeId,
            String recipeType,
            String outputId,
            RecipeSupportLevel supportLevel,
            List<String> mechanics,
            RecipeProcessMetadata meta) {
        return new RecipeRecord(
                recipeId,
                recipeType,
                "testmod",
                "processing",
                supportLevel,
                List.of(RecipeIngredientSpec.item(0, "minecraft:cobblestone", "圆石", 1)),
                List.of(RecipeOutputSpec.of(outputId, outputId, 1)),
                false,
                false,
                mechanics,
                "mod/testmod",
                recipeType,
                meta);
    }

    private static KnowledgeEvidenceBundle queryHeating(List<ItemIdentity> items, List<RecipeRecord> recipes, String query) {
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                2_000_000L,
                items,
                Map.of(),
                recipes,
                List.of(),
                true,
                List.of()));
        try {
            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                    knowledge, new SaveScopedInventoryService(visibility), visibility);
            KnowledgeEvidenceBundle bundle = provider.resolveEvidence(SESSION, query, emptyContext());
            assertEquals("PROCESS_HEATING", bundle.queryKind(), "Expected PROCESS_HEATING for: " + query);
            assertTrue(bundle.contextNotices().size() <= 6, "Wire cap allows at most 6 context notices");
            for (String notice : bundle.contextNotices()) {
                assertTrue(notice.length() <= 140, "Notice exceeds 140-char wire cap: " + notice);
            }
            return bundle;
        } finally {
            knowledge.shutdown();
        }
    }

    private static ItemIdentity item(String id) {
        int colon = id.indexOf(':');
        String ns = colon > 0 ? id.substring(0, colon) : "minecraft";
        String path = colon > 0 ? id.substring(colon + 1) : id;
        return new ItemIdentity(id, ns, path, id, "", List.of(), true);
    }

    @Test
    void unknownAndUnrecognizedHeatRequirementEmitUnknownNeverNone() {
        List<ItemIdentity> items = List.of(
                item("minecraft:cobblestone"),
                item("testmod:unknown_heat_out"),
                item("testmod:lowercase_unknown_out"),
                item("testmod:token_only_unknown_out"));

        RecipeRecord explicitUnknown = moddedRecipe(
                "testmod:generic/explicit_unknown",
                "testmod:generic_heated",
                "testmod:unknown_heat_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:generic_heated", "unrecognized_heat_requirement"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "generic_heated",
                        null,
                        "UNKNOWN",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("machine_placement_and_runtime_state", "unrecognized_heat_requirement")));

        RecipeRecord lowercaseUnknown = moddedRecipe(
                "testmod:generic/lowercase_unknown",
                "testmod:generic_heated",
                "testmod:lowercase_unknown_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:generic_heated"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "generic_heated",
                        null,
                        "unknown",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of()));

        RecipeRecord emptyHeatWithHeatUnknownToken = moddedRecipe(
                "testmod:generic/token_only_unknown",
                "testmod:generic_heated",
                "testmod:token_only_unknown_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:generic_heated"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "generic_heated",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("unrecognized_heat_requirement")));

        List<RecipeRecord> recipes = List.of(explicitUnknown, lowercaseUnknown, emptyHeatWithHeatUnknownToken);

        for (String target : List.of(
                "testmod:generic/explicit_unknown",
                "testmod:lowercase_unknown_out",
                "testmod:token_only_unknown_out")) {
            KnowledgeEvidenceBundle bundle = queryHeating(items, recipes, "Does " + target + " require heating?");
            assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, bundle.dataFreshness().status());
            assertTrue(bundle.unknownReasons().contains("heat_requirement_unknown"),
                    "Missing heat_requirement_unknown for " + target + ": " + bundle.unknownReasons());
            assertTrue(bundle.contextNotices().stream().anyMatch(n -> n.contains("UNKNOWN")),
                    "Must emit UNKNOWN notice for " + target + ": " + bundle.contextNotices());
            assertTrue(bundle.contextNotices().stream().noneMatch(n -> n.contains("NONE")),
                    "Must NOT emit NONE notice for " + target + ": " + bundle.contextNotices());
        }

        KnowledgeEvidenceBundle byId = queryHeating(
                items, recipes, "Does testmod:generic/explicit_unknown require heating?");
        assertEquals("UNKNOWN", byId.recipes().get(0).processMetadata().heatRequirement());
        assertTrue(byId.recipes().get(0).processMetadata().unknownRequirements()
                .contains("unrecognized_heat_requirement"));
    }

    @Test
    void emptyHeatWithFallbackMixedOrUnsupportedSchemaOrStageUnknownIsUnknown() {
        List<ItemIdentity> items = List.of(
                item("minecraft:cobblestone"),
                item("testmod:fallback_out"),
                item("testmod:unsupported_schema_out"),
                item("testmod:rejected_malformed_out"),
                item("testmod:generic_missing_heat_field_out"),
                item("testmod:stage_unknown_out"));

        RecipeRecord fallbackMixedEmptyHeat = moddedRecipe(
                "testmod:fallback/empty_heat",
                "testmod:custom_kiln",
                "testmod:fallback_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:custom_kiln"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_FALLBACK_MIXED,
                        "custom_kiln",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("machine_placement_and_runtime_state")));

        RecipeRecord unsupportedSchemaEmptyHeat = moddedRecipe(
                "testmod:unsupported/empty_heat",
                "testmod:custom_kiln",
                "testmod:unsupported_schema_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:custom_kiln"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_UNSUPPORTED_SCHEMA,
                        "custom_kiln",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of()));

        RecipeRecord rejectedMalformedHeat = moddedRecipe(
                "testmod:create/malformed_heat",
                "create:mixing",
                "testmod:rejected_malformed_out",
                RecipeSupportLevel.UNSUPPORTED,
                List.of("machine_specific:create:mixing", "malformed_heat_requirement", "malformed_create_heat_requirement"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mixing",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of()));

        RecipeRecord genericMissingHeatField = moddedRecipe(
                "testmod:generic/no_heat_field",
                "testmod:mystery_smelter",
                "testmod:generic_missing_heat_field_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:mystery_smelter"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mystery_smelter",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("machine_placement_and_runtime_state")));

        RecipeRecord stageUnknown = moddedRecipe(
                "testmod:sequenced/stage_unknown",
                "create:sequenced_assembly",
                "testmod:stage_unknown_out",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:sequenced_assembly"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "sequenced_assembly",
                        null,
                        RecipeProcessMetadata.HEAT_NONE,
                        Boolean.FALSE,
                        2,
                        1,
                        List.of(
                                new RecipeStageSpec(0, "create:pressing", "testmod:incomplete", List.of(), RecipeProcessMetadata.HEAT_NONE, null, List.of()),
                                new RecipeStageSpec(1, "testmod:mystery_step", "testmod:incomplete", List.of(), "UNKNOWN", null, List.of())),
                        List.of(),
                        List.of("kinetic_rpm_su_not_verified")));

        List<RecipeRecord> recipes = List.of(
                fallbackMixedEmptyHeat, unsupportedSchemaEmptyHeat, rejectedMalformedHeat, genericMissingHeatField, stageUnknown);

        for (String target : List.of(
                "testmod:fallback_out",
                "testmod:unsupported_schema_out",
                "testmod:rejected_malformed_out",
                "testmod:generic_missing_heat_field_out",
                "testmod:stage_unknown_out")) {
            KnowledgeEvidenceBundle bundle = queryHeating(items, recipes, "Does " + target + " require heating?");
            assertTrue(bundle.unknownReasons().contains("heat_requirement_unknown"),
                    "Expected heat_requirement_unknown for " + target + ": " + bundle.unknownReasons());
            assertTrue(bundle.contextNotices().stream().anyMatch(n -> n.contains("UNKNOWN")),
                    "Expected UNKNOWN notice for " + target + ": " + bundle.contextNotices());
            assertTrue(bundle.contextNotices().stream().noneMatch(n -> n.contains("NONE")),
                    "Must NOT emit NONE notice for " + target + ": " + bundle.contextNotices());
        }
    }

    @Test
    void mixedNonePlusUnknownNeverCollapsesToGlobalNoneAndHeatedPlusUnknownPreservesBoth() {
        List<ItemIdentity> items = List.of(
                item("minecraft:cobblestone"),
                item("testmod:none_unknown_item"),
                item("testmod:heated_unknown_item"),
                item("testmod:staged_mix_item"));

        // 1. NONE + UNKNOWN for same item (NONE listed first to verify no premature NONE collapse)
        RecipeRecord noneRecipe = moddedRecipe(
                "testmod:mix/none_route",
                "create:mixing",
                "testmod:none_unknown_item",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:mixing"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mixing",
                        null,
                        RecipeProcessMetadata.HEAT_NONE,
                        Boolean.FALSE,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("kinetic_rpm_su_not_verified")));

        RecipeRecord unknownRecipeForNoneMix = moddedRecipe(
                "testmod:mix/unknown_route",
                "testmod:generic_kiln",
                "testmod:none_unknown_item",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:generic_kiln", "unrecognized_heat_requirement"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "generic_kiln",
                        null,
                        "UNKNOWN",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("machine_placement_and_runtime_state", "unrecognized_heat_requirement")));

        // 2. HEATED + UNKNOWN for same item
        RecipeRecord heatedRecipe = moddedRecipe(
                "testmod:alloy/heated_route",
                "create:mixing",
                "testmod:heated_unknown_item",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:mixing", "heat_required"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mixing",
                        null,
                        RecipeProcessMetadata.HEAT_HEATED,
                        Boolean.FALSE,
                        1,
                        1,
                        List.of(),
                        List.of("heat:HEATED"),
                        List.of("blaze_burner_fuel_and_placement_unverified")));

        RecipeRecord unknownRecipeForHeatedMix = moddedRecipe(
                "testmod:alloy/unknown_route",
                "testmod:generic_kiln",
                "testmod:heated_unknown_item",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:testmod:generic_kiln"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_FALLBACK_MIXED,
                        "generic_kiln",
                        null,
                        "",
                        null,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("machine_placement_and_runtime_state")));

        // 3. Single multi-stage recipe with HEATED stage + UNKNOWN stage
        RecipeRecord mixedStageRecipe = moddedRecipe(
                "testmod:sequenced/heated_and_unknown_stage",
                "create:sequenced_assembly",
                "testmod:staged_mix_item",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:sequenced_assembly", "heat_required"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "sequenced_assembly",
                        null,
                        RecipeProcessMetadata.HEAT_HEATED,
                        Boolean.FALSE,
                        2,
                        1,
                        List.of(
                                new RecipeStageSpec(0, "create:mixing", "testmod:incomplete", List.of(), RecipeProcessMetadata.HEAT_HEATED, null, List.of()),
                                new RecipeStageSpec(1, "testmod:alt_heat", "testmod:incomplete", List.of(), "UNKNOWN", null, List.of())),
                        List.of("heat:HEATED"),
                        List.of("kinetic_rpm_su_not_verified")));

        List<RecipeRecord> allRecipes = List.of(
                noneRecipe,
                unknownRecipeForNoneMix,
                heatedRecipe,
                unknownRecipeForHeatedMix,
                mixedStageRecipe);

        // Assert NONE + UNKNOWN never returns global NONE
        KnowledgeEvidenceBundle noneUnknown = queryHeating(
                items, allRecipes, "Does testmod:none_unknown_item require heating?");
        assertEquals(2, noneUnknown.recipes().size());
        assertEquals("testmod:mix/unknown_route", noneUnknown.recipes().get(0).recipeId(),
                "UNKNOWN recipe should rank ahead of NONE recipe");
        assertTrue(noneUnknown.unknownReasons().contains("heat_requirement_unknown"));
        assertTrue(noneUnknown.contextNotices().stream().anyMatch(n -> n.contains("UNKNOWN")));
        assertTrue(noneUnknown.contextNotices().stream().noneMatch(n -> n.contains("NONE")),
                "NONE + UNKNOWN must NEVER collapse to global NONE notice: " + noneUnknown.contextNotices());

        // Assert HEATED + UNKNOWN keeps HEATED AND conservatively warns about mixed UNKNOWN uncertainty
        KnowledgeEvidenceBundle heatedUnknown = queryHeating(
                items, allRecipes, "Does testmod:heated_unknown_item require heating?");
        assertEquals(2, heatedUnknown.recipes().size());
        assertEquals("testmod:alloy/heated_route", heatedUnknown.recipes().get(0).recipeId());
        assertTrue(heatedUnknown.unknownReasons().contains("machine_runtime_heat_state_unknown"));
        assertTrue(heatedUnknown.unknownReasons().contains("heat_requirement_unknown"));
        assertTrue(heatedUnknown.contextNotices().stream().anyMatch(n -> n.contains("HEATED")));
        assertTrue(heatedUnknown.contextNotices().stream().anyMatch(n -> n.contains("混合") && n.contains("UNKNOWN")),
                "Expected conservative mixed-uncertainty notice: " + heatedUnknown.contextNotices());
        assertTrue(heatedUnknown.contextNotices().stream().noneMatch(n -> n.contains("NONE")));

        // Assert single multi-stage recipe with HEATED + UNKNOWN stage preserves both signals
        KnowledgeEvidenceBundle stageMixed = queryHeating(
                items, allRecipes, "Does testmod:staged_mix_item require heating?");
        assertTrue(stageMixed.unknownReasons().contains("machine_runtime_heat_state_unknown"));
        assertTrue(stageMixed.unknownReasons().contains("heat_requirement_unknown"));
        assertTrue(stageMixed.contextNotices().stream().anyMatch(n -> n.contains("HEATED")));
        assertTrue(stageMixed.contextNotices().stream().anyMatch(n -> n.contains("UNKNOWN")));
    }

    @Test
    void preservesConfirmedNoneHeatedSuperheatedAndHeatSourceRequired() {
        List<ItemIdentity> items = List.of(
                item("minecraft:cobblestone"),
                item("testmod:cold_alloy"),
                item("testmod:heated_alloy"),
                item("testmod:super_alloy"),
                item("testmod:soup_pot"));

        RecipeRecord noneRecipe = moddedRecipe(
                "testmod:cold_mixing",
                "create:mixing",
                "testmod:cold_alloy",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:mixing"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mixing",
                        null,
                        RecipeProcessMetadata.HEAT_NONE,
                        Boolean.FALSE,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        List.of("kinetic_rpm_su_not_verified")));

        RecipeRecord heatedRecipe = moddedRecipe(
                "testmod:heated_mixing",
                "create:mixing",
                "testmod:heated_alloy",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:mixing", "heat_required"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mixing",
                        null,
                        RecipeProcessMetadata.HEAT_HEATED,
                        Boolean.FALSE,
                        1,
                        1,
                        List.of(),
                        List.of("heat:HEATED"),
                        List.of("blaze_burner_fuel_and_placement_unverified")));

        RecipeRecord superheatedRecipe = moddedRecipe(
                "testmod:super_mixing",
                "create:mixing",
                "testmod:super_alloy",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:create:mixing", "heat_required"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "mixing",
                        null,
                        RecipeProcessMetadata.HEAT_SUPERHEATED,
                        Boolean.FALSE,
                        1,
                        1,
                        List.of(),
                        List.of("heat:SUPERHEATED"),
                        List.of("blaze_burner_superheated_blaze_cake_unverified")));

        RecipeRecord heatSourceRecipe = moddedRecipe(
                "testmod:pot_cooking",
                "farmersdelight:cooking",
                "testmod:soup_pot",
                RecipeSupportLevel.PARTIAL,
                List.of("machine_specific:farmersdelight:cooking", "heat_required"),
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "cooking",
                        200,
                        RecipeProcessMetadata.HEAT_BLOCK_SOURCE,
                        Boolean.FALSE,
                        1,
                        1,
                        List.of(),
                        List.of("cooking_pot_heat_source_required"),
                        List.of("heat_source_below_pot_unverified")));

        List<RecipeRecord> recipes = List.of(noneRecipe, heatedRecipe, superheatedRecipe, heatSourceRecipe);

        KnowledgeEvidenceBundle coldBundle = queryHeating(items, recipes, "Does testmod:cold_alloy require heating?");
        assertTrue(coldBundle.contextNotices().stream().anyMatch(n -> n.contains("NONE")));
        assertFalse(coldBundle.unknownReasons().contains("heat_requirement_unknown"));
        assertFalse(coldBundle.unknownReasons().contains("machine_runtime_heat_state_unknown"));

        KnowledgeEvidenceBundle heatedBundle = queryHeating(items, recipes, "Does testmod:heated_alloy require heating?");
        assertTrue(heatedBundle.contextNotices().stream().anyMatch(n -> n.contains("HEATED")));
        assertTrue(heatedBundle.unknownReasons().contains("machine_runtime_heat_state_unknown"));
        assertFalse(heatedBundle.unknownReasons().contains("heat_requirement_unknown"));

        KnowledgeEvidenceBundle superBundle = queryHeating(items, recipes, "Does testmod:super_alloy require heating?");
        assertTrue(superBundle.contextNotices().stream().anyMatch(n -> n.contains("SUPERHEATED")));
        assertTrue(superBundle.unknownReasons().contains("machine_runtime_heat_state_unknown"));
        assertFalse(superBundle.unknownReasons().contains("heat_requirement_unknown"));

        KnowledgeEvidenceBundle sourceBundle = queryHeating(items, recipes, "Does testmod:soup_pot require heating?");
        assertTrue(sourceBundle.contextNotices().stream().anyMatch(n -> n.contains("HEAT_SOURCE_REQUIRED")));
        assertTrue(sourceBundle.unknownReasons().contains("machine_runtime_heat_state_unknown"));
        assertFalse(sourceBundle.unknownReasons().contains("heat_requirement_unknown"));
    }
}
