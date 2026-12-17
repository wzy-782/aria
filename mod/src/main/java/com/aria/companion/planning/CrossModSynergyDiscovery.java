package com.aria.companion.planning;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Generic, pure-Java cross-mod synergy discovery engine with ZERO hardcoded mod-pair adapters.
 *
 * <p>Uses {@link ModpackKnowledgePort} (loaded recipes, usages, complete tag memberships, and
 * installed mod namespaces) together with carried/accessible inventory, Team B perceived objects,
 * and Team B {@link ExplorationObservation}s to surface bounded ({@code <= 6}) verified cross-mod
 * links:
 * <ul>
 *   <li>Tag-mediated links: an item from namespace A is a verified member of {@code #tag} consumed
 *       by a loaded recipe in namespace B.</li>
 *   <li>Direct / observation-backed links: a carried, perceived, or previously observed modded
 *       item/artifact/block from namespace A directly participates in a recipe in namespace B
 *       (optionally annotated with a visited ruin/biome from namespace A).</li>
 *   <li>Pack-modified alternative recipe paths: datapack-added or vanilla-overriding recipes
 *       bridging distinct namespaces or providing pack-specific cross-mod progression paths.</li>
 * </ul>
 *
 * <p>Safety invariant: NEVER infers cross-mod compatibility merely from similar item names or
 * display names. Every emitted {@link PlanningEvidenceItem} cites concrete registry IDs, verified
 * tag IDs, and loaded recipe IDs.
 */
public final class CrossModSynergyDiscovery {

    public static final int MAX_SYNERGIES = 6;
    private static final int MAX_EXTRA_ITEM_PROBES = 6;
    private static final int MAX_EXTRA_TAG_PROBES = 4;

    private CrossModSynergyDiscovery() {}

    /**
     * Convenience overload using default bounded query budget.
     */
    public static List<PlanningEvidenceItem> discover(
            ModpackKnowledgePort knowledgePort,
            List<ItemStackData> observedStacks,
            Map<String, RecipeRecord> discoveredRecipes,
            Map<String, Set<String>> resolvedTagMembers,
            List<ExplorationObservation> explorationObservations,
            List<PerceivedObjectSnapshot> perceivedObjects,
            List<InstalledModMetadata> installedMods,
            long nowMs) {
        return discover(
                knowledgePort,
                observedStacks,
                discoveredRecipes,
                resolvedTagMembers,
                explorationObservations,
                perceivedObjects,
                installedMods,
                new PlanningQueryBudgetTracker(12, 12, 3, 16_384),
                nowMs);
    }

    /**
     * Discovers up to {@link #MAX_SYNERGIES} verified cross-mod links within the supplied budget.
     */
    static List<PlanningEvidenceItem> discover(
            ModpackKnowledgePort knowledgePort,
            List<ItemStackData> observedStacks,
            Map<String, RecipeRecord> discoveredRecipes,
            Map<String, Set<String>> resolvedTagMembers,
            List<ExplorationObservation> explorationObservations,
            List<PerceivedObjectSnapshot> perceivedObjects,
            List<InstalledModMetadata> installedMods,
            PlanningQueryBudgetTracker budgetTracker,
            long nowMs) {
        Map<String, String> namespaceToModId = buildNamespaceToModMap(installedMods);
        Map<String, CandidateSource> candidates = new LinkedHashMap<>();
        Map<String, Set<String>> itemTagsByItemId = new LinkedHashMap<>();
        Map<String, ExplorationObservation> worldObsByMod = new LinkedHashMap<>();

        // 1. Collect observed items from carried/accessible inventory
        if (observedStacks != null) {
            for (ItemStackData stack : observedStacks) {
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                String id = normalizeId(stack.itemId());
                if (id.isEmpty()) {
                    continue;
                }
                candidates.putIfAbsent(id, new CandidateSource(
                        id,
                        stack.displayName(),
                        extractNamespace(id),
                        "inventory",
                        ""));
            }
        }

        // 2. Collect perceived objects (items/blocks) and their public tags
        if (perceivedObjects != null) {
            for (PerceivedObjectSnapshot obj : perceivedObjects) {
                if (obj == null || !obj.isValidTarget()) {
                    continue;
                }
                if (obj.objectKind() != PerceivedObjectKind.ITEM
                        && obj.objectKind() != PerceivedObjectKind.BLOCK) {
                    continue;
                }
                String id = normalizeId(obj.registryId());
                if (id.isEmpty()) {
                    continue;
                }
                candidates.putIfAbsent(id, new CandidateSource(
                        id,
                        obj.displayName(),
                        !obj.namespace().isEmpty() ? obj.namespace() : extractNamespace(id),
                        "perceived_object",
                        obj.objectKind().name()));
                if (!obj.tags().isEmpty()) {
                    itemTagsByItemId.computeIfAbsent(id, k -> new LinkedHashSet<>()).addAll(obj.tags());
                }
            }
        }

        // 3. Collect public exploration observations (observed items/blocks + visited ruins/biomes/landmarks)
        if (explorationObservations != null) {
            for (ExplorationObservation obs : explorationObservations) {
                if (obs == null || !obs.isPublic() || obs.registryId().isEmpty()) {
                    continue;
                }
                String id = normalizeId(obs.registryId());
                String ns = !obs.modId().isEmpty() ? obs.modId() : extractNamespace(id);
                String mod = canonicalMod(ns, namespaceToModId);
                if (obs.kind() == ExplorationObservation.ObservationKind.ITEM_OBSERVED
                        || obs.kind() == ExplorationObservation.ObservationKind.BLOCK_OBSERVED) {
                    candidates.putIfAbsent(id, new CandidateSource(
                            id,
                            obs.displayName(),
                            ns,
                            "exploration_observation",
                            obs.kind().name()));
                } else if (!isVanilla(mod)) {
                    worldObsByMod.putIfAbsent(mod, obs);
                }
            }
        }

        // 4. Build mutable working recipe & tag membership views
        Map<String, RecipeRecord> workingRecipes = new LinkedHashMap<>();
        if (discoveredRecipes != null) {
            for (Map.Entry<String, RecipeRecord> e : discoveredRecipes.entrySet()) {
                if (e.getValue() != null && !e.getValue().recipeId().isEmpty()) {
                    workingRecipes.put(e.getValue().recipeId(), e.getValue());
                }
            }
        }
        Map<String, Set<String>> workingTagMembers = new LinkedHashMap<>();
        if (resolvedTagMembers != null) {
            for (Map.Entry<String, Set<String>> e : resolvedTagMembers.entrySet()) {
                String normTag = ItemIdentity.normalizeTagId(e.getKey());
                if (!normTag.isEmpty() && e.getValue() != null) {
                    workingTagMembers.put(normTag, new LinkedHashSet<>(e.getValue()));
                }
            }
        }

        // 5. Bounded enrichment via ModpackKnowledgePort (respecting budget strictly)
        if (knowledgePort != null && budgetTracker != null) {
            enrichForSynergies(
                    knowledgePort,
                    candidates,
                    itemTagsByItemId,
                    workingRecipes,
                    workingTagMembers,
                    namespaceToModId,
                    budgetTracker);
        }

        if (workingRecipes.isEmpty() || candidates.isEmpty()) {
            return List.of();
        }

        // 6. Discover strictly verified cross-mod synergies
        Map<String, DiscoveredSynergy> deduped = new LinkedHashMap<>();
        for (RecipeRecord recipe : workingRecipes.values()) {
            if (recipe == null || recipe.recipeId().isEmpty() || recipe.inputs().isEmpty()) {
                continue;
            }
            String outputItemId = "";
            String outputDisplay = "";
            if (!recipe.outputs().isEmpty()) {
                RecipeOutputSpec out = recipe.outputs().get(0);
                outputItemId = normalizeId(out.itemId());
                outputDisplay = out.displayName();
            }
            String recipeNs = !recipe.modNamespace().isEmpty()
                    ? recipe.modNamespace()
                    : extractNamespace(recipe.recipeId());
            String outputNs = extractNamespace(outputItemId);
            String recipeMod = canonicalMod(recipeNs, namespaceToModId);
            String outputMod = canonicalMod(outputNs, namespaceToModId);
            String targetNs = !isVanilla(outputNs) && !outputNs.isEmpty() ? outputNs : recipeNs;
            String targetMod = !isVanilla(outputMod) && !outputMod.isEmpty() ? outputMod : recipeMod;
            boolean packModified = recipe.datapackModifiedOrAdded() || recipe.overridesVanilla();

            for (RecipeIngredientSpec ing : recipe.inputs()) {
                if (ing == null || ing.customOrUnsupported() || ing.isFluidOrChemical()) {
                    continue;
                }
                String tagId = ing.tagId() == null ? "" : ItemIdentity.normalizeTagId(ing.tagId());
                if (!tagId.isEmpty()) {
                    // Tag-mediated link: strictly verified via complete tag membership, explicit
                    // recipe alternatives, or verified ItemIdentity/PerceivedObject tags!
                    Set<String> verifiedMembers = collectVerifiedTagMembers(
                            tagId, ing, workingTagMembers, itemTagsByItemId);
                    for (String memberId : verifiedMembers) {
                        CandidateSource src = candidates.get(memberId);
                        if (src == null) {
                            continue;
                        }
                        String sourceMod = canonicalMod(src.namespace, namespaceToModId);
                        if (!isSignificantCrossMod(sourceMod, targetMod, recipeMod, packModified)) {
                            continue;
                        }
                        String type = resolveSynergyType(src, true, packModified);
                        int score = scoreSynergy(sourceMod, targetMod, src, true, packModified);
                        ExplorationObservation relatedObs = worldObsByMod.get(sourceMod);
                        String key = type + "|" + src.itemId + "|" + tagId + "|" + recipe.recipeId();
                        DiscoveredSynergy cand = new DiscoveredSynergy(
                                type,
                                src.namespace,
                                targetNs,
                                src.itemId,
                                src.displayName,
                                src.sourceKind,
                                src.observationKind,
                                tagId,
                                recipe.recipeId(),
                                recipe.recipeType(),
                                outputItemId,
                                outputDisplay,
                                packModified,
                                relatedObs != null ? relatedObs.registryId() : "",
                                relatedObs != null ? relatedObs.displayName() : "",
                                score);
                        deduped.merge(key, cand, (a, b) -> b.score > a.score ? b : a);
                    }
                } else {
                    // Direct ingredient match across distinct namespaces
                    for (IngredientAlternative alt : ing.alternatives()) {
                        if (alt == null || alt.itemId().isEmpty()) {
                            continue;
                        }
                        String memberId = normalizeId(alt.itemId());
                        CandidateSource src = candidates.get(memberId);
                        if (src == null) {
                            continue;
                        }
                        String sourceMod = canonicalMod(src.namespace, namespaceToModId);
                        if (!isSignificantCrossMod(sourceMod, targetMod, recipeMod, packModified)) {
                            continue;
                        }
                        String type = resolveSynergyType(src, false, packModified);
                        int score = scoreSynergy(sourceMod, targetMod, src, false, packModified);
                        ExplorationObservation relatedObs = worldObsByMod.get(sourceMod);
                        String key = type + "|" + src.itemId + "||" + recipe.recipeId();
                        DiscoveredSynergy cand = new DiscoveredSynergy(
                                type,
                                src.namespace,
                                targetNs,
                                src.itemId,
                                src.displayName,
                                src.sourceKind,
                                src.observationKind,
                                "",
                                recipe.recipeId(),
                                recipe.recipeType(),
                                outputItemId,
                                outputDisplay,
                                packModified,
                                relatedObs != null ? relatedObs.registryId() : "",
                                relatedObs != null ? relatedObs.displayName() : "",
                                score);
                        deduped.merge(key, cand, (a, b) -> b.score > a.score ? b : a);
                    }
                }
            }
        }

        if (deduped.isEmpty()) {
            return List.of();
        }

        List<DiscoveredSynergy> sorted = new ArrayList<>(deduped.values());
        sorted.sort(Comparator.comparingInt(DiscoveredSynergy::score).reversed()
                .thenComparing(DiscoveredSynergy::recipeId)
                .thenComparing(DiscoveredSynergy::sourceItemId)
                .thenComparing(DiscoveredSynergy::viaTag));

        int limit = Math.min(MAX_SYNERGIES, sorted.size());
        List<PlanningEvidenceItem> evidence = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            evidence.add(toEvidenceItem(sorted.get(i), i + 1, nowMs));
        }
        return List.copyOf(evidence);
    }

    private static void enrichForSynergies(
            ModpackKnowledgePort knowledgePort,
            Map<String, CandidateSource> candidates,
            Map<String, Set<String>> itemTagsByItemId,
            Map<String, RecipeRecord> workingRecipes,
            Map<String, Set<String>> workingTagMembers,
            Map<String, String> namespaceToModId,
            PlanningQueryBudgetTracker budgetTracker) {
        // Prioritize non-vanilla candidates NOT yet referenced in workingRecipes (especially observations/perceived)
        List<CandidateSource> nonVanillaCandidates = new ArrayList<>();
        for (CandidateSource src : candidates.values()) {
            if (!isVanilla(canonicalMod(src.namespace, namespaceToModId))) {
                nonVanillaCandidates.add(src);
            }
        }
        nonVanillaCandidates.sort((a, b) -> {
            boolean refA = recipeReferencesItemOrTag(workingRecipes, a.itemId, itemTagsByItemId.get(a.itemId));
            boolean refB = recipeReferencesItemOrTag(workingRecipes, b.itemId, itemTagsByItemId.get(b.itemId));
            if (refA != refB) {
                return Boolean.compare(refA, refB);
            }
            boolean obsA = !"inventory".equals(a.sourceKind);
            boolean obsB = !"inventory".equals(b.sourceKind);
            if (obsA != obsB) {
                return Boolean.compare(obsB, obsA);
            }
            return a.itemId.compareTo(b.itemId);
        });

        // Probe usages and item tags for non-vanilla candidates within strict budget
        int itemProbes = 0;
        Set<String> queriedOutputs = new LinkedHashSet<>();
        for (CandidateSource src : nonVanillaCandidates) {
            if (itemProbes >= MAX_EXTRA_ITEM_PROBES) {
                break;
            }
            boolean probedThisItem = false;
            if (!itemTagsByItemId.containsKey(src.itemId) && budgetTracker.tryConsumeKnowledgeCall()) {
                probedThisItem = true;
                ModpackKnowledgePort.ItemLookupResult inspected = knowledgePort.inspectItem(src.itemId, 1);
                if (inspected != null) {
                    for (ItemIdentity ident : inspected.items()) {
                        if (ident != null && src.itemId.equals(ident.itemId()) && !ident.tags().isEmpty()) {
                            itemTagsByItemId.computeIfAbsent(src.itemId, k -> new LinkedHashSet<>())
                                    .addAll(ident.tags());
                        }
                    }
                }
            }

            boolean alreadyReferenced = recipeReferencesItemOrTag(
                    workingRecipes, src.itemId, itemTagsByItemId.get(src.itemId));
            if (!alreadyReferenced && budgetTracker.tryConsumeKnowledgeCall()) {
                probedThisItem = true;
                ModpackKnowledgePort.UsageQueryResult usages = knowledgePort.findItemUses(src.itemId, true, 4);
                if (usages != null) {
                    absorbUsageRecipes(knowledgePort, usages.usages(), workingRecipes, queriedOutputs, budgetTracker);
                }
            }
            if (probedThisItem) {
                itemProbes++;
            }
        }

        // Probe tag-based usages for verified tags of non-vanilla items if no recipe already uses that tag
        int tagProbes = 0;
        Set<String> checkedTags = new LinkedHashSet<>();
        for (CandidateSource src : nonVanillaCandidates) {
            Set<String> tags = itemTagsByItemId.get(src.itemId);
            if (tags == null || tags.isEmpty()) {
                continue;
            }
            for (String tag : tags) {
                if (tagProbes >= MAX_EXTRA_TAG_PROBES) {
                    break;
                }
                if (!checkedTags.add(tag)) {
                    continue;
                }
                if (!workingTagMembers.containsKey(tag) && budgetTracker.tryConsumeKnowledgeCall()) {
                    tagProbes++;
                    ModpackKnowledgePort.TagMembershipResolution res =
                            knowledgePort.resolveCompleteTagMembership(tag);
                    if (res != null && res.resolved()) {
                        workingTagMembers.put(tag, new LinkedHashSet<>(res.memberItemIds()));
                    }
                }
                boolean tagUsedInLoaded = workingRecipes.values().stream()
                        .anyMatch(r -> r.inputs().stream()
                                .anyMatch(i -> tag.equals(i.tagId())));
                if (!tagUsedInLoaded && budgetTracker.tryConsumeKnowledgeCall()) {
                    tagProbes++;
                    ModpackKnowledgePort.UsageQueryResult usages =
                            knowledgePort.findItemUses("#" + tag, true, 3);
                    if (usages != null) {
                        absorbUsageRecipes(
                                knowledgePort, usages.usages(), workingRecipes, queriedOutputs, budgetTracker);
                    }
                }
            }
        }

        // Resolve any remaining unresolved recipe tags within budget
        for (RecipeRecord recipe : workingRecipes.values()) {
            for (RecipeIngredientSpec ing : recipe.inputs()) {
                if (ing != null && ing.tagId() != null && !ing.tagId().isBlank()) {
                    String normTag = ItemIdentity.normalizeTagId(ing.tagId());
                    if (!workingTagMembers.containsKey(normTag)) {
                        if (!budgetTracker.tryConsumeKnowledgeCall()) {
                            return;
                        }
                        ModpackKnowledgePort.TagMembershipResolution res =
                                knowledgePort.resolveCompleteTagMembership(normTag);
                        if (res != null && res.resolved()) {
                            workingTagMembers.put(normTag, new LinkedHashSet<>(res.memberItemIds()));
                        }
                    }
                }
            }
        }
    }

    private static void absorbUsageRecipes(
            ModpackKnowledgePort knowledgePort,
            List<ItemUsageEntry> usages,
            Map<String, RecipeRecord> workingRecipes,
            Set<String> queriedOutputs,
            PlanningQueryBudgetTracker budgetTracker) {
        if (usages == null || usages.isEmpty()) {
            return;
        }
        for (ItemUsageEntry usage : usages) {
            if (usage == null || usage.recipeId().isEmpty() || workingRecipes.containsKey(usage.recipeId())) {
                continue;
            }
            if (knowledgePort instanceof LocalModpackKnowledgeService svc) {
                if (!budgetTracker.tryConsumeKnowledgeCall()) {
                    return;
                }
                RecipeRecord full = svc.findRecipeById(usage.recipeId());
                if (full != null) {
                    workingRecipes.putIfAbsent(full.recipeId(), full);
                }
            } else if (!usage.outputs().isEmpty()) {
                String outId = normalizeId(usage.outputs().get(0).itemId());
                if (!outId.isEmpty() && queriedOutputs.add(outId)) {
                    if (!budgetTracker.tryConsumeKnowledgeCall()) {
                        return;
                    }
                    ModpackKnowledgePort.RecipeQueryResult recRes = knowledgePort.findRecipes(outId, true, 3);
                    if (recRes != null) {
                        for (RecipeRecord r : recRes.recipes()) {
                            if (r != null && !r.recipeId().isEmpty()) {
                                workingRecipes.putIfAbsent(r.recipeId(), r);
                            }
                        }
                    }
                }
            }
            if (workingRecipes.size() >= 18) {
                return;
            }
        }
    }

    private static boolean recipeReferencesItemOrTag(
            Map<String, RecipeRecord> recipes, String itemId, Set<String> tags) {
        for (RecipeRecord r : recipes.values()) {
            for (RecipeIngredientSpec ing : r.inputs()) {
                if (ing == null) {
                    continue;
                }
                if (ing.tagId() != null && tags != null && tags.contains(ing.tagId())) {
                    return true;
                }
                for (IngredientAlternative alt : ing.alternatives()) {
                    if (alt != null && itemId.equals(normalizeId(alt.itemId()))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Set<String> collectVerifiedTagMembers(
            String tagId,
            RecipeIngredientSpec ing,
            Map<String, Set<String>> workingTagMembers,
            Map<String, Set<String>> itemTagsByItemId) {
        Set<String> members = new LinkedHashSet<>();
        Set<String> resolved = workingTagMembers.get(tagId);
        if (resolved != null) {
            for (String m : resolved) {
                String norm = normalizeId(m);
                if (!norm.isEmpty()) {
                    members.add(norm);
                }
            }
        }
        for (IngredientAlternative alt : ing.alternatives()) {
            if (alt != null && !alt.itemId().isEmpty()) {
                members.add(normalizeId(alt.itemId()));
            }
        }
        for (Map.Entry<String, Set<String>> entry : itemTagsByItemId.entrySet()) {
            if (entry.getValue() != null && entry.getValue().contains(tagId)) {
                members.add(entry.getKey());
            }
        }
        return members;
    }

    private static boolean isSignificantCrossMod(
            String sourceMod, String targetMod, String recipeMod, boolean packModified) {
        if (sourceMod.isEmpty() || targetMod.isEmpty() || sourceMod.equals(targetMod)) {
            return false;
        }
        boolean srcNonVanilla = !isVanilla(sourceMod);
        boolean dstNonVanilla = !isVanilla(targetMod);
        if (srcNonVanilla && dstNonVanilla) {
            return true;
        }
        // Pack-modified recipe bridging vanilla <-> modded (or custom datapack namespace)
        if (packModified && (srcNonVanilla || dstNonVanilla || !isVanilla(recipeMod))) {
            return true;
        }
        // Modded item consumed by a recipe owned by a distinct non-vanilla mod namespace
        return srcNonVanilla && !isVanilla(recipeMod) && !sourceMod.equals(recipeMod);
    }

    private static String resolveSynergyType(
            CandidateSource src, boolean viaTag, boolean packModified) {
        if (packModified) {
            return "pack_modified_path";
        }
        if ("exploration_observation".equals(src.sourceKind)) {
            return viaTag ? "observation_tag_cross_mod_link" : "observation_cross_mod_link";
        }
        return viaTag ? "tag_ingredient_bridge" : "direct_cross_mod_recipe";
    }

    private static int scoreSynergy(
            String sourceMod,
            String targetMod,
            CandidateSource src,
            boolean viaTag,
            boolean packModified) {
        int score = 50;
        if (!isVanilla(sourceMod) && !isVanilla(targetMod)) {
            score += 40;
        }
        if (viaTag) {
            score += 15;
        }
        if (packModified) {
            score += 10;
        }
        if ("inventory".equals(src.sourceKind)) {
            score += 8;
        } else if ("perceived_object".equals(src.sourceKind)) {
            score += 6;
        } else if ("exploration_observation".equals(src.sourceKind)) {
            score += 5;
        }
        return score;
    }

    private static PlanningEvidenceItem toEvidenceItem(DiscoveredSynergy s, int ordinal, long nowMs) {
        String srcLabel = s.sourceDisplayName.isEmpty()
                ? s.sourceItemId
                : s.sourceDisplayName + "（" + s.sourceItemId + "）";
        String outLabel = s.outputItemId.isEmpty()
                ? s.recipeId
                : (s.outputDisplayName.isEmpty()
                ? s.outputItemId
                : s.outputDisplayName + "（" + s.outputItemId + "）");

        StringBuilder summary = new StringBuilder();
        summary.append("跨模组已核实联动（").append(s.sourceNamespace).append(" -> ").append(s.targetNamespace).append("）：");
        summary.append(srcLabel);
        if (!s.viaTag.isEmpty()) {
            summary.append(" 属于标签 #").append(s.viaTag).append("，可满足配方 ");
        } else {
            summary.append(" 可直接作为原料用于配方 ");
        }
        summary.append(s.recipeId).append("，产出 ").append(outLabel);
        if (s.packModified) {
            summary.append("（整合包自定义/覆写替代路径）");
        }
        if (!s.relatedObservationId.isEmpty()) {
            String obsName = s.relatedObservationName.isEmpty()
                    ? s.relatedObservationId
                    : s.relatedObservationName + "（" + s.relatedObservationId + "）";
            summary.append("；同命名空间已观测地点：").append(obsName);
        }
        summary.append("。");

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("synergy_type", s.synergyType);
        data.put("source_namespace", s.sourceNamespace);
        data.put("target_namespace", s.targetNamespace);
        data.put("source_item_id", s.sourceItemId);
        data.put("source_display_name", s.sourceDisplayName);
        data.put("source_kind", s.sourceKind);
        if (!s.observationKind.isEmpty()) {
            data.put("source_observation_kind", s.observationKind);
        }
        if (!s.viaTag.isEmpty()) {
            data.put("via_tag", "#" + s.viaTag);
        }
        data.put("recipe_id", s.recipeId);
        data.put("recipe_type", s.recipeType);
        if (!s.outputItemId.isEmpty()) {
            data.put("output_item_id", s.outputItemId);
        }
        if (!s.outputDisplayName.isEmpty()) {
            data.put("output_display_name", s.outputDisplayName);
        }
        data.put("pack_modified", s.packModified);
        if (!s.relatedObservationId.isEmpty()) {
            data.put("related_observation_id", s.relatedObservationId);
        }

        String slug = sanitizeSlug(s.sourceNamespace + "-" + s.targetNamespace + "-" + ordinal);
        return new PlanningEvidenceItem(
                "ev-synergy-" + slug,
                "cross_mod_synergy",
                EvidenceStatus.VERIFIED_CURRENT,
                nowMs,
                0L,
                "CrossModSynergyDiscovery",
                summary.toString(),
                false,
                "",
                Map.copyOf(data));
    }

    private static Map<String, String> buildNamespaceToModMap(List<InstalledModMetadata> installedMods) {
        Map<String, String> map = new LinkedHashMap<>();
        if (installedMods == null) {
            return map;
        }
        for (InstalledModMetadata mod : installedMods) {
            if (mod == null || mod.modId().isEmpty()) {
                continue;
            }
            map.putIfAbsent(mod.modId(), mod.modId());
            for (String ns : mod.declaredNamespaces()) {
                if (ns != null && !ns.isEmpty()) {
                    map.putIfAbsent(ns.toLowerCase(Locale.ROOT), mod.modId());
                }
            }
        }
        return map;
    }

    private static String canonicalMod(String namespace, Map<String, String> namespaceToModId) {
        if (namespace == null || namespace.isBlank()) {
            return "";
        }
        String norm = namespace.trim().toLowerCase(Locale.ROOT);
        return namespaceToModId.getOrDefault(norm, norm);
    }

    private static boolean isVanilla(String modOrNamespace) {
        return modOrNamespace == null
                || modOrNamespace.isEmpty()
                || "minecraft".equals(modOrNamespace)
                || "c".equals(modOrNamespace)
                || "neoforge".equals(modOrNamespace)
                || "forge".equals(modOrNamespace);
    }

    private static String normalizeId(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractNamespace(String registryId) {
        if (registryId == null || registryId.isBlank()) {
            return "";
        }
        int colon = registryId.indexOf(':');
        return colon > 0 ? registryId.substring(0, colon).toLowerCase(Locale.ROOT) : "";
    }

    private static String sanitizeSlug(String raw) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (s.length() > 36) {
            s = s.substring(0, 36);
        }
        return s.isEmpty() ? "link" : s;
    }

    private record CandidateSource(
            String itemId,
            String displayName,
            String namespace,
            String sourceKind,
            String observationKind) {}

    private record DiscoveredSynergy(
            String synergyType,
            String sourceNamespace,
            String targetNamespace,
            String sourceItemId,
            String sourceDisplayName,
            String sourceKind,
            String observationKind,
            String viaTag,
            String recipeId,
            String recipeType,
            String outputItemId,
            String outputDisplayName,
            boolean packModified,
            String relatedObservationId,
            String relatedObservationName,
            int score) {}
}
