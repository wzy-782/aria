package com.aria.fsearch.probe;

import com.aria.fsearch.probe.ProbeModels.ConflictInfo;
import com.aria.fsearch.probe.ProbeModels.LocalJ3Evidence;
import com.aria.fsearch.probe.ProbeModels.LocalRecipeFact;
import com.aria.fsearch.probe.ProbeModels.MatchLevel;
import com.aria.fsearch.probe.ProbeModels.VersionMatch;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves version compatibility (Gate 1 Ruling Q4 / M-02) and factual conflicts between external
 * untrusted documentation and authoritative local J3 runtime facts ({@code LOCAL_RUNTIME_WINS}).
 */
public final class FactConflictResolver {

    private static final Pattern NAMESPACED_ITEM_PATTERN =
            Pattern.compile("\\b([a-z0-9_.-]+:[a-z0-9_./-]+)\\b");
    private static final Pattern EXPLICIT_RECIPE_CLAIM_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:crafting\\s+recipe|default\\s+(?:crafting\\s+)?recipe|recipe\\s*:|crafted\\s+(?:with|from|using))\\b|合成配方|制作配方|默认配方)");

    private FactConflictResolver() {}

    /**
     * Strict epistemic version matcher (Ruling Q4 / M-02):
     * <ul>
     *   <li>Blank / {@code null} / {@code "UNKNOWN"} are normalized identically as unknown.</li>
     *   <li>Explicit incompatibility on MC era, loader, or mod major version -> {@code MISMATCH}.</li>
     *   <li>{@code EXACT} requires explicit non-unknown matching MC version, loader (when modded),
     *       AND matching mod minor series (e.g., {@code 10.7.x}).</li>
     *   <li>Blank or {@code "UNKNOWN"} fields NEVER produce {@code EXACT} and NEVER falsely
     *       produce {@code MISMATCH}; they conservatively return {@code UNKNOWN}.</li>
     * </ul>
     */
    public static VersionMatch evaluateVersionMatch(
            String targetMc,
            String targetLoader,
            String targetModVersion,
            String sourceMc,
            String sourceLoader,
            String sourceModVersion) {
        String normTargetMc = normalizeField(targetMc);
        String normTargetLoader = normalizeField(targetLoader);
        String normTargetMod = normalizeField(targetModVersion);

        String normSourceMc = normalizeField(sourceMc);
        String normSourceLoader = normalizeField(sourceLoader);
        String normSourceMod = normalizeField(sourceModVersion);

        boolean mcKnown = !normSourceMc.isEmpty();
        boolean loaderKnown = !normSourceLoader.isEmpty();
        boolean modKnown = !normSourceMod.isEmpty();
        boolean isModdedTarget = !normTargetMod.isEmpty();

        MatchLevel level;
        if (!mcKnown && !loaderKnown && !modKnown) {
            level = MatchLevel.UNKNOWN;
        } else if ((mcKnown && !sameMajorMinor(normTargetMc, normSourceMc))
                || (loaderKnown && !normTargetLoader.isEmpty() && !normTargetLoader.equalsIgnoreCase(normSourceLoader))
                || (modKnown && isModdedTarget && !sameMajor(normTargetMod, normSourceMod))) {
            level = MatchLevel.MISMATCH;
        } else if (!mcKnown || (isModdedTarget && (!loaderKnown || !modKnown))) {
            // Missing/unknown version stamp on one or more required dimensions -> conservatively UNKNOWN.
            level = MatchLevel.UNKNOWN;
        } else if (normTargetMc.equalsIgnoreCase(normSourceMc)
                && (!isModdedTarget || (normTargetLoader.equalsIgnoreCase(normSourceLoader)
                        && sameMajorMinor(normTargetMod, normSourceMod)))) {
            level = MatchLevel.EXACT;
        } else {
            level = MatchLevel.MINOR_COMPAT;
        }

        return new VersionMatch(
                normTargetMc.isEmpty() ? "UNKNOWN" : normTargetMc,
                normTargetLoader.isEmpty() ? "UNKNOWN" : normTargetLoader,
                normTargetMod.isEmpty() ? "UNKNOWN" : normTargetMod,
                normSourceMc.isEmpty() ? "UNKNOWN" : normSourceMc,
                normSourceLoader.isEmpty() ? "UNKNOWN" : normSourceLoader,
                normSourceMod.isEmpty() ? "UNKNOWN" : normSourceMod,
                level);
    }

    /**
     * Detects crafting/recipe conflicts between external untrusted text and local authoritative J3
     * recipes (M-02 fix + Ruling Q4).
     *
     * <p>Triggers whenever {@code localEvidence.freshnessStatus()} is {@code VERIFIED_CURRENT}
     * <b>OR</b> {@code INCOMPLETE} (as emitted by {@code DefaultTurnEvidenceProvider:1163} whenever
     * {@code unsupportedMechanicsNotes} coexists with a live {@code SUPPORTED} recipe!).
     * Resolution enum strictly uses {@code NONE} or {@code LOCAL_RUNTIME_WINS} (Ruling Q6).
     */
    public static ConflictInfo detectRecipeConflict(
            LocalJ3Evidence localEvidence,
            String externalSanitizedText) {
        if (localEvidence == null
                || localEvidence.recipes() == null
                || localEvidence.recipes().isEmpty()
                || externalSanitizedText == null
                || externalSanitizedText.isBlank()) {
            return new ConflictInfo(false, "NONE", "No conflicting local recipe detected.");
        }

        String freshness = normalizeField(localEvidence.freshnessStatus());
        if (!"VERIFIED_CURRENT".equalsIgnoreCase(freshness)
                && !"INCOMPLETE".equalsIgnoreCase(freshness)) {
            return new ConflictInfo(false, "NONE", "Local recipe freshness is " + freshness + "; cannot verify conflict.");
        }

        String lowerExternal = externalSanitizedText.toLowerCase(Locale.ROOT);
        if (!EXPLICIT_RECIPE_CLAIM_PATTERN.matcher(lowerExternal).find()) {
            return new ConflictInfo(false, "NONE", "External excerpt does not claim a crafting recipe.");
        }

        Set<String> externalClaimedItems = extractClaimedIngredientItems(lowerExternal, localEvidence.resolvedSubjectId());
        if (externalClaimedItems.isEmpty()) {
            return new ConflictInfo(false, "NONE", "External excerpt mentions recipe terminology without concrete ingredients.");
        }

        for (LocalRecipeFact recipe : localEvidence.recipes()) {
            if (!"SUPPORTED".equalsIgnoreCase(recipe.supportLevel())) {
                continue;
            }
            Set<String> localIngredients = new LinkedHashSet<>();
            if (recipe.requiredIngredients() != null) {
                for (String ing : recipe.requiredIngredients()) {
                    localIngredients.add(ing.toLowerCase(Locale.ROOT));
                }
            }
            Matcher m = NAMESPACED_ITEM_PATTERN.matcher(safe(recipe.summary()).toLowerCase(Locale.ROOT));
            while (m.find()) {
                localIngredients.add(m.group(1));
            }

            List<String> externalOnlyItems = new ArrayList<>();
            for (String claimed : externalClaimedItems) {
                if (!localIngredients.contains(claimed)) {
                    externalOnlyItems.add(claimed);
                }
            }

            boolean localHasOverrideMaterialMissingInWeb = recipe.datapackModifiedOrAdded()
                    && localIngredients.stream().anyMatch(
                            id -> !id.startsWith("minecraft:") && !externalClaimedItems.contains(id));

            if (!externalOnlyItems.isEmpty() || localHasOverrideMaterialMissingInWeb) {
                String detail = String.format(
                        "External guide claims recipe ingredients %s which conflict with local %s SUPPORTED "
                                + "recipe %s (datapackModifiedOrAdded=%s; local authoritative: %s). "
                                + "Enforced LOCAL_RUNTIME_WINS.",
                        externalOnlyItems.isEmpty() ? externalClaimedItems : externalOnlyItems,
                        freshness,
                        recipe.recipeId(),
                        recipe.datapackModifiedOrAdded(),
                        recipe.summary());
                return new ConflictInfo(true, "LOCAL_RUNTIME_WINS", detail);
            }
        }

        return new ConflictInfo(false, "NONE", "External recipe references align with local facts.");
    }

    private static Set<String> extractClaimedIngredientItems(String lowerText, String subjectId) {
        Set<String> items = new LinkedHashSet<>();
        Matcher matcher = NAMESPACED_ITEM_PATTERN.matcher(lowerText);
        String subjectLower = safe(subjectId).toLowerCase(Locale.ROOT);
        while (matcher.find()) {
            String item = matcher.group(1);
            if (!item.equals(subjectLower)) {
                items.add(item);
            }
        }
        if (lowerText.contains("iron ingot") || lowerText.contains("铁锭")) {
            items.add("minecraft:iron_ingot");
        }
        return items;
    }

    private static boolean sameMajor(String v1, String v2) {
        String[] p1 = v1.split("\\.");
        String[] p2 = v2.split("\\.");
        return p1.length > 0 && p2.length > 0 && p1[0].equalsIgnoreCase(p2[0]);
    }

    private static boolean sameMajorMinor(String v1, String v2) {
        String[] p1 = v1.split("\\.");
        String[] p2 = v2.split("\\.");
        if (p1.length < 2 || p2.length < 2) {
            return v1.equalsIgnoreCase(v2);
        }
        return p1[0].equalsIgnoreCase(p2[0]) && p1[1].equalsIgnoreCase(p2[1]);
    }

    private static String normalizeField(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "UNKNOWN".equalsIgnoreCase(trimmed)) {
            return "";
        }
        return trimmed;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
