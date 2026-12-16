package com.aria.probe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable data models and JSON serializer for the Path A standalone Java PoC.
 */
public final class ProbeModels {
    private static final Gson PRETTY_GSON =
            new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    private ProbeModels() {}

    public enum ProbeSupportLevel {
        SUPPORTED,
        PARTIAL,
        UNSUPPORTED
    }

    public record ProbeInputSpec(
            int slotIndex,
            String kind,
            String idOrTag,
            int countOrAmount,
            String unit,
            List<String> alternatives,
            boolean customOrUnsupported,
            String unsupportedReason) {

        public ProbeInputSpec {
            slotIndex = Math.max(0, slotIndex);
            kind = kind == null ? "ITEM" : kind.trim().toUpperCase(Locale.ROOT);
            idOrTag = idOrTag == null ? "" : idOrTag.trim().toLowerCase(Locale.ROOT);
            countOrAmount = Math.max(0, countOrAmount);
            unit = unit == null ? "item" : unit.trim();
            alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
            unsupportedReason = unsupportedReason == null ? "" : unsupportedReason.trim();
        }
    }

    public record ProbeOutputSpec(
            String kind,
            String itemOrFluidId,
            int countOrAmount,
            double chance,
            String unit,
            Map<String, Object> components,
            boolean dynamicOrEmpty) {

        public ProbeOutputSpec {
            kind = kind == null ? "ITEM" : kind.trim().toUpperCase(Locale.ROOT);
            itemOrFluidId = itemOrFluidId == null ? "" : itemOrFluidId.trim().toLowerCase(Locale.ROOT);
            countOrAmount = Math.max(0, countOrAmount);
            chance = Math.max(0.0, Math.min(1.0, chance));
            unit = unit == null ? "item" : unit.trim();
            components = components == null ? Map.of() : Map.copyOf(components);
        }

        public static ProbeOutputSpec dynamicOutput(String label) {
            return new ProbeOutputSpec("DYNAMIC", label == null ? "dynamic" : label, 0, 1.0, "item", Map.of(), true);
        }
    }

    public record ProbeRecipeResult(
            String id,
            String recipeType,
            String modNamespace,
            String source,
            boolean datapackModifiedOrAdded,
            boolean overridesVanilla,
            ProbeSupportLevel supportLevel,
            String extractionPath,
            List<ProbeInputSpec> inputs,
            List<ProbeOutputSpec> outputs,
            Map<String, Object> mechanics,
            List<String> unsupportedMechanics,
            List<String> missingFields) {

        public ProbeRecipeResult {
            id = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
            recipeType = recipeType == null ? "unknown" : recipeType.trim().toLowerCase(Locale.ROOT);
            modNamespace = modNamespace == null ? "" : modNamespace.trim().toLowerCase(Locale.ROOT);
            source = (source == null || source.isBlank()) ? "minecraft_recipe_manager" : source.trim();
            supportLevel = supportLevel == null ? ProbeSupportLevel.UNSUPPORTED : supportLevel;
            extractionPath = extractionPath == null ? "unknown" : extractionPath.trim();
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
            mechanics = mechanics == null ? Map.of() : Map.copyOf(mechanics);
            unsupportedMechanics = unsupportedMechanics == null ? List.of() : List.copyOf(unsupportedMechanics);
            missingFields = missingFields == null ? List.of() : List.copyOf(missingFields);
        }
    }

    public record ProbeCaptureReport(
            long generation,
            String executionMode,
            int totalRecipes,
            int supportedCount,
            int partialCount,
            int unsupportedCount,
            List<ProbeRecipeResult> recipes) {

        public ProbeCaptureReport {
            executionMode = executionMode == null ? "standalone_poc" : executionMode;
            recipes = recipes == null ? List.of() : List.copyOf(recipes);
        }
    }

    public static String toJson(Object value) {
        return PRETTY_GSON.toJson(value);
    }
}
