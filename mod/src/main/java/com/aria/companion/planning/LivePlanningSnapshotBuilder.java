package com.aria.companion.planning;

import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Bounded live-Minecraft snapshot assembler that bridges {@link TurnGameContextCapture},
 * {@link InventoryAwarenessPort}, {@link ModpackKnowledgePort}, {@link InformationVisibilityPolicy},
 * and {@link PlanningMemoryPort} into the unified {@link PlanningSnapshotInput}.
 *
 * <p>Strictly enforces {@link PlanningQueryBudgetTracker} caps (knowledge calls, candidate items,
 * routes, and bytes) and NEVER dumps the entire registry or full backpack.
 */
final class LivePlanningSnapshotBuilder {
    private static final int MAX_LIVE_CONTAINERS = 6;
    private static final int MAX_LIVE_RECIPES_PER_QUERY = 4;
    private static final int MAX_EXPLORATION_OBSERVATIONS = 12;
    private static final int MAX_PERCEIVED_OBJECTS = 6;
    private static final int MAX_INSTALLED_MODS_SUMMARY = 30;
    private static final int MAX_DIMENSIONS_SUMMARY = 16;
    private static final int MAX_EXTERNAL_LOOKUP_DESCRIPTORS = 4;

    private static final Set<String> LOW_SIGNAL_CLUTTER = Set.of(
            "minecraft:dirt", "minecraft:cobblestone", "minecraft:gravel", "minecraft:sand",
            "minecraft:netherrack", "minecraft:cobbled_deepslate", "minecraft:diorite",
            "minecraft:granite", "minecraft:andesite", "minecraft:stick", "minecraft:rotten_flesh",
            "minecraft:seed", "minecraft:wheat_seeds", "minecraft:string", "minecraft:feather");

    private final ModpackKnowledgePort knowledgePort;
    private final InventoryAwarenessPort inventoryPort;
    private final InformationVisibilityPolicy visibilityPolicy;
    private final PlanningMemoryPort memoryPort;
    private final LongSupplier clockMillis;
    private volatile ActiveCompanionPort activeCompanionPort;

    LivePlanningSnapshotBuilder(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            LongSupplier clockMillis) {
        this(knowledgePort, inventoryPort, visibilityPolicy, memoryPort, clockMillis, null);
    }

    LivePlanningSnapshotBuilder(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            LongSupplier clockMillis,
            ActiveCompanionPort activeCompanionPort) {
        this.knowledgePort = knowledgePort;
        this.inventoryPort = inventoryPort;
        this.visibilityPolicy = visibilityPolicy;
        this.memoryPort = memoryPort;
        this.clockMillis = clockMillis == null ? System::currentTimeMillis : clockMillis;
        this.activeCompanionPort = activeCompanionPort;
    }

    void setActiveCompanionPort(ActiveCompanionPort activeCompanionPort) {
        this.activeCompanionPort = activeCompanionPort;
    }

    PlanningSnapshotInput build(
            String requestId,
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle rawKnowledgeBundle,
            PlanningQueryBudgetTracker budgetTracker) {
        return build(
                requestId,
                session,
                playerMessage,
                gameContext,
                rawKnowledgeBundle,
                budgetTracker,
                null,
                null);
    }

    PlanningSnapshotInput build(
            String requestId,
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle rawKnowledgeBundle,
            PlanningQueryBudgetTracker budgetTracker,
            ExplorationObservationPort explorationPort,
            ExternalKnowledgeLookupPort externalLookupPort) {
        return build(
                requestId,
                session,
                playerMessage,
                gameContext,
                rawKnowledgeBundle,
                budgetTracker,
                explorationPort,
                externalLookupPort,
                null);
    }

    PlanningSnapshotInput build(
            String requestId,
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle rawKnowledgeBundle,
            PlanningQueryBudgetTracker budgetTracker,
            ExplorationObservationPort explorationPort,
            ExternalKnowledgeLookupPort externalLookupPort,
            String authoritativeCompanionIdOverride) {
        long nowMs = (gameContext != null && gameContext.capturedAtMs() > 0L)
                ? gameContext.capturedAtMs()
                : clockMillis.getAsLong();

        String authoritativeCompanionId = resolveAuthoritativeCompanionId(
                authoritativeCompanionIdOverride, this.activeCompanionPort, session);
        String effectiveCompanionId = authoritativeCompanionId;
        PlanningMemoryPort.SavePlayerPlanningSnapshot memSnapshot = null;
        if (memoryPort != null && session != null) {
            if (authoritativeCompanionId != null) {
                memSnapshot = memoryPort.loadSnapshot(session, authoritativeCompanionId);
            } else {
                memSnapshot = memoryPort.loadSnapshot(session);
                if (memSnapshot != null) {
                    String legacyCompanionId =
                            PlanningCompanionId.fromId(memSnapshot.preferences().companionId()).id();
                    if (!PlanningCompanionId.ARIA.id().equals(legacyCompanionId)) {
                        effectiveCompanionId = legacyCompanionId;
                        memSnapshot = memoryPort.loadSnapshot(session, legacyCompanionId);
                    }
                }
            }
        }
        String fallbackCompanionId = effectiveCompanionId != null
                ? effectiveCompanionId
                : PlanningCompanionId.ARIA.id();
        PlayerPreferenceProfile prefs = memSnapshot != null
                ? memSnapshot.preferences()
                : PlayerPreferenceProfile.empty(fallbackCompanionId);
        if (effectiveCompanionId != null && !effectiveCompanionId.equals(prefs.companionId())) {
            prefs = new PlayerPreferenceProfile(
                    effectiveCompanionId,
                    prefs.timeLimitMinutes(),
                    prefs.statedPreferences(),
                    prefs.rejectedSuggestions(),
                    prefs.familiarity(),
                    prefs.preferenceProvenance());
        }
        List<PersistedGoalRecord> priorAccepted = memSnapshot != null
                ? memSnapshot.activeAcceptedGoals()
                : List.of();
        List<PersistedGoalRecord> pausedGoals = memSnapshot != null
                ? memSnapshot.pausedGoals()
                : List.of();

        KnowledgeEvidenceBundle filteredKnowledge = (visibilityPolicy != null && rawKnowledgeBundle != null)
                ? visibilityPolicy.filterForModelContext(rawKnowledgeBundle)
                : rawKnowledgeBundle;

        InventoryEvidenceSnapshot invSnapshot = (inventoryPort != null && session != null)
                ? inventoryPort.inspectInventory(
                session,
                gameContext,
                null,
                null,
                MAX_LIVE_CONTAINERS,
                Math.max(budgetTracker.maxCandidateItems() * 2, 24))
                : null;

        EvidenceStatus carriedStatus = resolveCarriedStatus(gameContext, invSnapshot);
        boolean hasOpenVerifiedContainer = detectOpenVerifiedContainer(gameContext, invSnapshot);

        List<PlanningEvidenceItem> activeEvidence = new ArrayList<>();
        List<InventoryAccountingRow> accountingRows = new ArrayList<>();

        // 1. Carried hands/equipment & carried inventory evidence (bounded)
        List<ItemStackData> equipmentStacks = collectEquipmentStacks(gameContext, invSnapshot);
        List<ItemStackData> carriedStacks = collectCarriedStacks(gameContext, invSnapshot);

        if (!equipmentStacks.isEmpty() || (gameContext != null && gameContext.mainHand().isPresent())) {
            activeEvidence.add(buildCarriedEvidence(
                    "ev-live-carried-equip", "held_item", carriedStatus, nowMs,
                    "TurnGameContextCapture.equipmentAndHands", equipmentStacks));
        }
        if (!carriedStacks.isEmpty() || carriedStatus == EvidenceStatus.VERIFIED_CURRENT) {
            activeEvidence.add(buildCarriedEvidence(
                    "ev-live-carried-bag", "carried_inventory", carriedStatus, nowMs,
                    "TurnGameContextCapture.carriedInventory", carriedStacks));
        } else if (carriedStatus != EvidenceStatus.VERIFIED_CURRENT) {
            activeEvidence.add(new PlanningEvidenceItem(
                    "ev-live-carried-unknown",
                    "unknown_marker",
                    EvidenceStatus.UNKNOWN,
                    null,
                    null,
                    "TurnGameContextCapture",
                    "随身背包状态当前未知。",
                    false,
                    "carried_inventory_unknown",
                    Map.of()));
        }

        // 2. Containers (strictly visibility-filtered: NEVER expose unopened loot contents!)
        List<ObservedContainerRecord> visibleContainers = new ArrayList<>();
        Set<String> seenContainerKeys = new LinkedHashSet<>();
        if (gameContext != null && gameContext.openContainerNow() != null) {
            absorbContainerRecord(
                    gameContext.openContainerNow(), nowMs, seenContainerKeys, visibleContainers, activeEvidence);
        }
        if (invSnapshot != null) {
            for (ObservedContainerRecord container : invSnapshot.containers()) {
                absorbContainerRecord(container, nowMs, seenContainerKeys, visibleContainers, activeEvidence);
            }
            for (String unsupportedSys : invSnapshot.unsupportedSystems()) {
                activeEvidence.add(new PlanningEvidenceItem(
                        "ev-live-unsupported-storage-" + sanitizeSlug(unsupportedSys),
                        "unknown_marker",
                        EvidenceStatus.UNKNOWN,
                        null,
                        null,
                        "SaveScopedInventoryService",
                        "检测到未接入的模组存储系统：" + unsupportedSys + "，内部库存保持未知。",
                        false,
                        "unsupported_storage_system:" + unsupportedSys,
                        Map.of("unsupported_system", unsupportedSys, "location_kind", "UNSUPPORTED_NETWORK_STORAGE")));
            }
        }
        if (filteredKnowledge != null) {
            for (ObservedContainerRecord container : filteredKnowledge.relevantContainers()) {
                absorbContainerRecord(container, nowMs, seenContainerKeys, visibleContainers, activeEvidence);
            }
        }

        // 3. Inventory accounting rows preserving countedAccessible == null when !hasOpenVerifiedContainer
        if (invSnapshot != null && !invSnapshot.itemTotals().isEmpty()) {
            int rowCap = Math.min(PlanningTurnBundleCap(), invSnapshot.itemTotals().size());
            for (int i = 0; i < rowCap; i++) {
                AggregatedItemCount count = invSnapshot.itemTotals().get(i);
                accountingRows.add(InventoryAccountingRow.fromAggregatedCount(count, hasOpenVerifiedContainer));
            }
        } else if (filteredKnowledge != null) {
            for (AggregatedItemCount count : filteredKnowledge.relevantItemCounts()) {
                accountingRows.add(InventoryAccountingRow.fromAggregatedCount(count, hasOpenVerifiedContainer));
            }
        }

        // 4. Select prioritized candidate items (strictly bounded by maxCandidateItems!)
        List<ItemStackData> allObservedStacks = new ArrayList<>();
        allObservedStacks.addAll(equipmentStacks);
        allObservedStacks.addAll(carriedStacks);
        for (ObservedContainerRecord c : visibleContainers) {
            if (c.status() != EvidenceStatus.UNKNOWN) {
                allObservedStacks.addAll(c.stacks());
            }
        }

        List<CandidateItem> prioritizedCandidates = selectBoundedCandidates(allObservedStacks, budgetTracker);

        // 5. Bounded local read-only knowledge enrichment (recipes + usages + tag memberships)
        Map<String, RecipeRecord> discoveredRecipes = new LinkedHashMap<>();
        Map<String, Set<String>> resolvedTagMembers = new LinkedHashMap<>();

        if (filteredKnowledge != null) {
            for (RecipeRecord r : filteredKnowledge.recipes()) {
                if (r != null && !r.recipeId().isEmpty()) {
                    discoveredRecipes.putIfAbsent(r.recipeId(), r);
                }
            }
        }

        if (knowledgePort != null) {
            enrichRecipesWithinBudget(
                    prioritizedCandidates, discoveredRecipes, resolvedTagMembers, budgetTracker);
        }

        if (!discoveredRecipes.isEmpty()) {
            activeEvidence.add(buildRecipesEvidence(discoveredRecipes, resolvedTagMembers, nowMs));
        }

        // 5b. Team B Exploration Observations (strictly public, zero coordinates, COMPLETED_UNKNOWN preserved)
        List<ExplorationObservation> visibleObservations = collectPublicExplorationObservations(
                session, gameContext, filteredKnowledge, explorationPort, nowMs);
        if (!visibleObservations.isEmpty()) {
            activeEvidence.add(buildExplorationObservationEvidence(visibleObservations, nowMs));
        }

        // 5c. Team B Generic Perceived Objects (unfamiliar modded items/blocks/entities with OwnershipConfidence)
        List<PerceivedObjectSnapshot> perceivedObjects = collectPerceivedObjects(gameContext, filteredKnowledge);
        if (!perceivedObjects.isEmpty()) {
            activeEvidence.add(buildPerceivedObjectsEvidence(perceivedObjects, nowMs));
        }

        // 5d. Team B Installed Mods Summary (bounded content-ranked non-vanilla catalog, <= 30 mods)
        List<InstalledModMetadata> installedMods = knowledgePort != null
                ? knowledgePort.listInstalledMods()
                : List.of();
        ModpackInspectionPort.ModpackOverview modpackOverview = knowledgePort != null
                ? knowledgePort.getModpackOverview(MAX_INSTALLED_MODS_SUMMARY)
                : ModpackInspectionPort.ModpackOverview.EMPTY;
        PlanningEvidenceItem installedModsEvidence = buildInstalledModsEvidence(
                installedMods, modpackOverview, allObservedStacks, visibleObservations, perceivedObjects, nowMs);
        if (installedModsEvidence != null) {
            activeEvidence.add(installedModsEvidence);
        }

        // 5e. Team B Sanitized External Lookup Descriptors (ready for Team F tools on demand)
        List<ExternalKnowledgeLookupDescriptor> lookupDescriptors = collectExternalLookupDescriptors(
                filteredKnowledge, perceivedObjects, externalLookupPort);
        if (!lookupDescriptors.isEmpty()) {
            activeEvidence.add(buildLookupDescriptorsEvidence(lookupDescriptors, nowMs));
        }

        // 5f. Generic Cross-Mod Synergy Discovery (zero hardcoded mod pairs, <= 6 verified links)
        List<PlanningEvidenceItem> crossModSynergies = CrossModSynergyDiscovery.discover(
                knowledgePort,
                allObservedStacks,
                discoveredRecipes,
                resolvedTagMembers,
                visibleObservations,
                perceivedObjects,
                installedMods,
                budgetTracker,
                nowMs);
        activeEvidence.addAll(crossModSynergies);

        // 6. Public progression (strictly PUBLIC only through InformationVisibilityPolicy)
        if (filteredKnowledge != null) {
            List<ProgressionEntry> visibleProg = visibilityPolicy != null
                    ? visibilityPolicy.filterVisibleProgression(filteredKnowledge.publicProgression())
                    : filteredKnowledge.publicProgression();
            int progIdx = 0;
            for (ProgressionEntry entry : visibleProg) {
                if (entry == null || entry.visibility() != VisibilityLevel.PUBLIC) {
                    continue;
                }
                progIdx++;
                activeEvidence.add(new PlanningEvidenceItem(
                        "ev-live-prog-" + progIdx,
                        "progression",
                        EvidenceStatus.VERIFIED_CURRENT,
                        nowMs,
                        0L,
                        entry.sourceMod().isEmpty() ? "progression" : entry.sourceMod(),
                        entry.title() + (entry.summary().isEmpty() ? "" : "：" + entry.summary()),
                        false,
                        "",
                        Map.of(
                                "visibility", "PUBLIC",
                                "title", entry.title(),
                                "completed", entry.completed())));
            }
            if (filteredKnowledge.hasUnknownVisibilityProgression()) {
                activeEvidence.add(new PlanningEvidenceItem(
                        "ev-live-prog-unknown",
                        "unknown_marker",
                        EvidenceStatus.UNKNOWN,
                        null,
                        null,
                        "InformationVisibilityPolicy",
                        "部分模组进度或任务可见性未知。",
                        false,
                        "progression_visibility_unknown",
                        Map.of()));
            }
            for (String unk : filteredKnowledge.unknownReasons()) {
                if (unk != null && !unk.isBlank()) {
                    activeEvidence.add(new PlanningEvidenceItem(
                            "ev-live-unk-" + sanitizeSlug(unk),
                            "unknown_marker",
                            EvidenceStatus.UNKNOWN,
                            null,
                            null,
                            "TurnEvidenceProvider",
                            "部分游戏状态待确认。",
                            false,
                            unk,
                            Map.of()));
                }
            }
        }

        return new PlanningSnapshotInput(
                requestId,
                session,
                playerMessage,
                prefs.companionId(),
                prefs,
                "",
                activeEvidence,
                accountingRows,
                hasOpenVerifiedContainer,
                carriedStatus,
                priorAccepted,
                pausedGoals,
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                nowMs,
                budgetTracker.snapshot());
    }

    private void enrichRecipesWithinBudget(
            List<CandidateItem> candidates,
            Map<String, RecipeRecord> discoveredRecipes,
            Map<String, Set<String>> resolvedTagMembers,
            PlanningQueryBudgetTracker budgetTracker) {
        Set<String> queriedOutputRecipes = new LinkedHashSet<>();

        for (CandidateItem candidate : candidates) {
            if (!budgetTracker.tryConsumeKnowledgeCall()) {
                break;
            }
            String itemId = candidate.itemId();
            if (knowledgePort instanceof LocalModpackKnowledgeService svc
                    && !svc.resolveMachineRecipeTypes(itemId).isEmpty()) {
                ModpackKnowledgePort.RecipeQueryResult machineRecipes =
                        svc.findRecipesByMachineOrProcess(itemId, true, MAX_LIVE_RECIPES_PER_QUERY);
                for (RecipeRecord r : machineRecipes.recipes()) {
                    if (r != null && !r.recipeId().isEmpty()) {
                        discoveredRecipes.putIfAbsent(r.recipeId(), r);
                    }
                }
                continue;
            }

            ModpackKnowledgePort.UsageQueryResult usageRes =
                    knowledgePort.findItemUses(itemId, true, MAX_LIVE_RECIPES_PER_QUERY);
            for (ItemUsageEntry usage : usageRes.usages()) {
                if (usage == null || usage.recipeId().isEmpty()) {
                    continue;
                }
                if (discoveredRecipes.containsKey(usage.recipeId())) {
                    continue;
                }
                if (knowledgePort instanceof LocalModpackKnowledgeService svc) {
                    if (!budgetTracker.tryConsumeKnowledgeCall()) {
                        break;
                    }
                    RecipeRecord full = svc.findRecipeById(usage.recipeId());
                    if (full != null) {
                        discoveredRecipes.putIfAbsent(full.recipeId(), full);
                    }
                } else if (!usage.outputs().isEmpty()) {
                    String outId = usage.outputs().get(0).itemId();
                    if (!outId.isEmpty() && queriedOutputRecipes.add(outId)) {
                        if (!budgetTracker.tryConsumeKnowledgeCall()) {
                            break;
                        }
                        ModpackKnowledgePort.RecipeQueryResult recRes =
                                knowledgePort.findRecipes(outId, true, 2);
                        for (RecipeRecord r : recRes.recipes()) {
                            if (r != null && !r.recipeId().isEmpty()) {
                                discoveredRecipes.putIfAbsent(r.recipeId(), r);
                            }
                        }
                    }
                }
                if (discoveredRecipes.size() >= 12) {
                    break;
                }
            }
        }

        // Resolve tag memberships for discovered recipes while budget allows
        for (RecipeRecord recipe : discoveredRecipes.values()) {
            for (RecipeIngredientSpec ing : recipe.inputs()) {
                if (ing != null && ing.tagId() != null && !ing.tagId().isBlank()
                        && !resolvedTagMembers.containsKey(ing.tagId())) {
                    if (!budgetTracker.tryConsumeKnowledgeCall()) {
                        return;
                    }
                    ModpackKnowledgePort.TagMembershipResolution res =
                            knowledgePort.resolveCompleteTagMembership(ing.tagId());
                    if (res != null && res.resolved()) {
                        resolvedTagMembers.put(ing.tagId(), res.memberItemIds());
                    }
                }
            }
        }
    }

    private List<CandidateItem> selectBoundedCandidates(
            List<ItemStackData> allStacks, PlanningQueryBudgetTracker budgetTracker) {
        Map<String, CandidateItem> unique = new LinkedHashMap<>();
        for (ItemStackData stack : allStacks) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            String id = stack.itemId().toLowerCase(Locale.ROOT);
            CandidateItem existing = unique.get(id);
            int totalCount = (existing == null ? 0 : existing.totalCount()) + stack.count();
            int score = salienceScore(id, totalCount);
            unique.put(id, new CandidateItem(id, stack.displayName(), totalCount, score));
        }

        List<CandidateItem> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparingInt(CandidateItem::salience).reversed()
                .thenComparing(CandidateItem::itemId));

        List<CandidateItem> bounded = new ArrayList<>();
        for (CandidateItem item : sorted) {
            if (!budgetTracker.tryConsumeCandidateItem()) {
                break;
            }
            bounded.add(item);
        }
        return bounded;
    }

    private static int salienceScore(String itemId, int count) {
        if (LOW_SIGNAL_CLUTTER.contains(itemId)) {
            return 5;
        }
        if (isMachineLike(itemId)) {
            return 100;
        }
        if (itemId.startsWith("artifacts:") || itemId.startsWith("curios:")
                || itemId.contains("shoes") || itemId.contains("boots") || itemId.contains("ring")
                || itemId.contains("charm") || itemId.contains("hat")) {
            return 90;
        }
        if (itemId.startsWith("farmersdelight:")) {
            return 80;
        }
        if (!itemId.startsWith("minecraft:")) {
            return 75;
        }
        if (itemId.contains("ingot") || itemId.contains("diamond") || itemId.contains("raw_")
                || itemId.contains("shield") || itemId.contains("chestplate") || itemId.contains("sword")
                || itemId.contains("pickaxe") || itemId.contains("planks") || itemId.contains("beef")
                || itemId.contains("potion") || itemId.contains("ender_pearl")) {
            return 60;
        }
        return 30 + Math.min(10, count);
    }

    static boolean isMachineLike(String itemId) {
        if (itemId == null || itemId.isEmpty()) {
            return false;
        }
        String low = itemId.toLowerCase(Locale.ROOT);
        return PlanningIntentClassifier.containsAny(
                low,
                "mechanical_press", "mechanical_mixer", "crushing_wheel", "millstone",
                "mechanical_saw", "deployer", "spout", "blaze_burner", "depot", "basin",
                "metallurgic_infuser", "enrichment_chamber", "crusher", "osmium_compressor",
                "purification_chamber", "precision_sawmill", "cooking_pot", "skillet", "cutting_board");
    }

    private void absorbContainerRecord(
            ObservedContainerRecord container,
            long nowMs,
            Set<String> seenKeys,
            List<ObservedContainerRecord> visibleOut,
            List<PlanningEvidenceItem> activeEvidence) {
        if (container == null) {
            return;
        }
        String key = container.identity().canonicalKey();
        if (!seenKeys.add(key)) {
            return;
        }
        String unkReason = container.unknownReason().toLowerCase(Locale.ROOT);
        boolean restricted = PlanningIntentClassifier.containsAny(
                unkReason, "unopened_loot", "unauthorized", "unexplored", "hidden_container", "secret");
        if (visibilityPolicy != null) {
            VisibilityLevel level = visibilityPolicy.classifyContainerAccess(
                    !unkReason.contains("unauthorized"),
                    unkReason.contains("unopened_loot"),
                    !unkReason.contains("chunk_unloaded"),
                    true);
            if (level == VisibilityLevel.HIDDEN) {
                restricted = true;
            }
        }
        if (restricted || container.status() == EvidenceStatus.UNKNOWN) {
            String safeReason = container.unknownReason().isEmpty()
                    ? (restricted ? "unopened_loot_container_restricted" : "container_contents_unknown")
                    : container.unknownReason();
            activeEvidence.add(new PlanningEvidenceItem(
                    "ev-live-container-unk-" + sanitizeSlug(key),
                    "unknown_marker",
                    EvidenceStatus.UNKNOWN,
                    null,
                    null,
                    "SaveScopedInventoryService:" + key,
                    "容器（" + container.identity().label() + "）内容按当前可见性/加载状态保持未知。",
                    false,
                    safeReason,
                    Map.of("container_key", key)));
            return;
        }

        visibleOut.add(container);
        List<Map<String, Object>> stackMaps = new ArrayList<>();
        for (ItemStackData stack : container.stacks()) {
            if (stack != null && !stack.isEmpty()) {
                stackMaps.add(stackToMap(stack));
            }
        }
        Long obsAt = container.observedAtMs();
        Long freshness = (obsAt != null && nowMs >= obsAt) ? (nowMs - obsAt) : null;
        String label = container.identity().label().isEmpty() ? "储物容器" : container.identity().label();
        String statusDesc = container.status() == EvidenceStatus.VERIFIED_CURRENT ? "当前已打开确认" : "先前历史快照（未重开）";
        activeEvidence.add(new PlanningEvidenceItem(
                "ev-live-container-" + sanitizeSlug(key),
                "container_snapshot",
                container.status(),
                obsAt,
                freshness,
                "SaveScopedInventoryService:" + key,
                label + "（" + statusDesc + "），记录有 " + stackMaps.size() + " 种物品。",
                false,
                "",
                Map.of(
                        "container_key", key,
                        "label", label,
                        "items", List.copyOf(stackMaps))));
    }

    private static PlanningEvidenceItem buildCarriedEvidence(
            String evidenceId,
            String kind,
            EvidenceStatus status,
            long nowMs,
            String source,
            List<ItemStackData> stacks) {
        List<Map<String, Object>> itemMaps = new ArrayList<>(stacks.size());
        for (ItemStackData stack : stacks) {
            if (stack != null && !stack.isEmpty()) {
                itemMaps.add(stackToMap(stack));
            }
        }
        return new PlanningEvidenceItem(
                evidenceId,
                kind,
                status,
                nowMs,
                0L,
                source,
                "随身携带已核实物品共 " + itemMaps.size() + " 组。",
                false,
                "",
                Map.of("items", List.copyOf(itemMaps)));
    }

    private static PlanningEvidenceItem buildRecipesEvidence(
            Map<String, RecipeRecord> recipes,
            Map<String, Set<String>> tagMembers,
            long nowMs) {
        List<Map<String, Object>> recipeMaps = new ArrayList<>(recipes.size());
        boolean anyPartialOrUnsupported = false;
        for (RecipeRecord r : recipes.values()) {
            if (r.supportLevel() != com.aria.companion.protocol.RecipeSupportLevel.SUPPORTED) {
                anyPartialOrUnsupported = true;
            }
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("recipe_id", r.recipeId());
            rm.put("recipe_type", r.recipeType());
            rm.put("support_level", r.supportLevel().name());
            rm.put("overrides_vanilla", r.overridesVanilla());
            rm.put("datapack_modified", r.datapackModifiedOrAdded());
            rm.put("unsupported_mechanics", r.unsupportedMechanics());
            if (r.processMetadata() != null) {
                if (!r.processMetadata().machineCategory().isEmpty()) {
                    rm.put("machine_category", r.processMetadata().machineCategory());
                }
                if (!r.processMetadata().heatRequirement().isEmpty()) {
                    rm.put("heat_requirement", r.processMetadata().heatRequirement());
                }
                if (!r.processMetadata().knownRequirements().isEmpty()) {
                    List<String> known = r.processMetadata().knownRequirements();
                    rm.put("known_requirements", known.size() <= 6 ? known : List.copyOf(known.subList(0, 6)));
                }
                if (!r.processMetadata().unknownRequirements().isEmpty()) {
                    List<String> unknown = r.processMetadata().unknownRequirements();
                    rm.put("unknown_requirements", unknown.size() <= 6 ? unknown : List.copyOf(unknown.subList(0, 6)));
                }
            }

            List<Map<String, Object>> ingMaps = new ArrayList<>();
            for (RecipeIngredientSpec ing : r.inputs()) {
                if (ing == null) {
                    continue;
                }
                Map<String, Object> im = new LinkedHashMap<>();
                im.put("kind", ing.kind());
                im.put("count", ing.count());
                im.put("ingredient_role", ing.ingredientRole());
                if (ing.tagId() != null && !ing.tagId().isBlank()) {
                    im.put("tag", "#" + ing.tagId());
                }
                if (!ing.alternatives().isEmpty()) {
                    IngredientAlternative first = ing.alternatives().get(0);
                    im.put("item_id", first.itemId());
                }
                ingMaps.add(Map.copyOf(im));
            }
            rm.put("inputs", List.copyOf(ingMaps));

            if (!r.outputs().isEmpty()) {
                RecipeOutputSpec out = r.outputs().get(0);
                rm.put("output_item_id", out.itemId());
                rm.put("output_display_name", out.displayName());
                rm.put("output_count", Math.max(1, out.count()));
            }
            recipeMaps.add(Map.copyOf(rm));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recipes", List.copyOf(recipeMaps));
        if (!tagMembers.isEmpty()) {
            payload.put("tag_members", tagMembers);
        }

        return new PlanningEvidenceItem(
                "ev-live-recipes",
                "recipe_record",
                anyPartialOrUnsupported ? EvidenceStatus.INCOMPLETE : EvidenceStatus.VERIFIED_CURRENT,
                nowMs,
                0L,
                "LocalModpackKnowledgeService:RecipeManager",
                "本地配方索引已检索到 " + recipeMaps.size() + " 条相关配方。",
                false,
                "",
                payload);
    }

    private static Map<String, Object> stackToMap(ItemStackData stack) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("item_id", stack.itemId());
        map.put("display_name", stack.displayName());
        map.put("count", stack.count());
        map.put("component_signature", stack.componentSignature());
        if (stack.damage() > 0) {
            map.put("damage", stack.damage());
            map.put("max_damage", stack.maxDamage());
        }
        return Map.copyOf(map);
    }

    private static EvidenceStatus resolveCarriedStatus(
            TurnGameContextCapture gameContext, InventoryEvidenceSnapshot invSnapshot) {
        if (invSnapshot != null && invSnapshot.carriedStatus() != null) {
            return invSnapshot.carriedStatus();
        }
        if (gameContext != null && gameContext.carriedStatus() != null) {
            return gameContext.carriedStatus();
        }
        return EvidenceStatus.UNKNOWN;
    }

    private static boolean detectOpenVerifiedContainer(
            TurnGameContextCapture gameContext, InventoryEvidenceSnapshot invSnapshot) {
        if (gameContext != null
                && gameContext.openContainerNow() != null
                && gameContext.openContainerNow().status() == EvidenceStatus.VERIFIED_CURRENT) {
            return true;
        }
        if (invSnapshot != null) {
            for (ObservedContainerRecord c : invSnapshot.containers()) {
                if (c != null && c.status() == EvidenceStatus.VERIFIED_CURRENT) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<ItemStackData> collectEquipmentStacks(
            TurnGameContextCapture gameContext, InventoryEvidenceSnapshot invSnapshot) {
        if (invSnapshot != null && !invSnapshot.carriedEquipmentAndHands().isEmpty()) {
            return invSnapshot.carriedEquipmentAndHands();
        }
        if (gameContext == null) {
            return List.of();
        }
        List<ItemStackData> out = new ArrayList<>();
        if (gameContext.offHandItem() != null && !gameContext.offHandItem().isEmpty()) {
            out.add(gameContext.offHandItem());
        }
        for (ItemStackData s : gameContext.equipmentAndAccessories()) {
            if (s != null && !s.isEmpty()) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    private static List<ItemStackData> collectCarriedStacks(
            TurnGameContextCapture gameContext, InventoryEvidenceSnapshot invSnapshot) {
        if (invSnapshot != null && !invSnapshot.carriedInventory().isEmpty()) {
            return invSnapshot.carriedInventory();
        }
        if (gameContext != null && !gameContext.carriedInventory().isEmpty()) {
            return gameContext.carriedInventory();
        }
        if (gameContext != null && gameContext.mainHand().isPresent()) {
            ItemStackData mh = ItemStackData.fromHeldItem(gameContext.mainHand().mainHandItem());
            if (mh != null && !mh.isEmpty()) {
                return List.of(mh);
            }
        }
        return List.of();
    }

    private static int PlanningTurnBundleCap() {
        return 32;
    }

    private static String sanitizeSlug(String raw) {
        if (raw == null || raw.isBlank()) {
            return "item";
        }
        String s = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 36) {
            s = s.substring(0, 36);
        }
        return s.isEmpty() ? "item" : s;
    }

    private static List<ExplorationObservation> collectPublicExplorationObservations(
            SessionContext session,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle filteredKnowledge,
            ExplorationObservationPort explorationPort,
            long nowMs) {
        Map<String, ExplorationObservation> merged = new LinkedHashMap<>();
        // Current location wins over a deduplicated past visit to the same biome.
        if (gameContext != null && !gameContext.currentBiomeId().isBlank()) {
            String biomeId = gameContext.currentBiomeId().trim().toLowerCase(Locale.ROOT);
            String dim = gameContext.dimension() == null ? "" : gameContext.dimension();
            String ns = biomeId.contains(":") ? biomeId.substring(0, biomeId.indexOf(':')) : "minecraft";
            ExplorationObservation currentBiome = new ExplorationObservation(
                    ExplorationObservation.ObservationKind.BIOME_VISITED,
                    biomeId,
                    gameContext.currentBiomeDisplayName(),
                    ns,
                    dim,
                    biomeId,
                    ExplorationObservation.EncounterState.VISITED,
                    VisibilityLevel.PUBLIC,
                    nowMs,
                    nowMs,
                    1,
                    "current_player_biome");
            absorbPublicObservation(currentBiome, merged);
        }
        if (explorationPort != null && session != null) {
            List<ExplorationObservation> fromPort =
                    explorationPort.getVisibleObservations(session, null, MAX_EXPLORATION_OBSERVATIONS);
            if (fromPort != null) {
                for (ExplorationObservation obs : fromPort) {
                    absorbPublicObservation(obs, merged);
                }
            }
        }
        if (filteredKnowledge != null && filteredKnowledge.explorationObservations() != null) {
            for (ExplorationObservation obs : filteredKnowledge.explorationObservations()) {
                absorbPublicObservation(obs, merged);
            }
        }
        if (merged.isEmpty()) {
            return List.of();
        }
        List<ExplorationObservation> out = new ArrayList<>(merged.values());
        return out.size() <= MAX_EXPLORATION_OBSERVATIONS
                ? List.copyOf(out)
                : List.copyOf(out.subList(0, MAX_EXPLORATION_OBSERVATIONS));
    }

    private static void absorbPublicObservation(
            ExplorationObservation obs, Map<String, ExplorationObservation> merged) {
        if (obs == null || !obs.isPublic() || obs.registryId().isEmpty()) {
            return;
        }
        if (merged.size() >= MAX_EXPLORATION_OBSERVATIONS) {
            return;
        }
        String noteLow = obs.note().toLowerCase(Locale.ROOT);
        if (PlanningIntentClassifier.containsAny(
                noteLow, "hidden_hint", "hidden_progression", "unopened_loot", "unexplored_structure", "secret_unlock")) {
            return;
        }
        String key = obs.kind().name() + "|" + obs.dimension() + "|" + obs.registryId();
        merged.putIfAbsent(key, obs);
    }

    private static PlanningEvidenceItem buildExplorationObservationEvidence(
            List<ExplorationObservation> observations, long nowMs) {
        List<Map<String, Object>> obsMaps = new ArrayList<>(observations.size());
        List<String> highlights = new ArrayList<>();
        boolean anyCompletedUnknown = false;
        for (ExplorationObservation obs : observations) {
            if (obs.encounterState() == ExplorationObservation.EncounterState.COMPLETED_UNKNOWN) {
                anyCompletedUnknown = true;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", obs.kind().name());
            m.put("registry_id", obs.registryId());
            m.put("display_name", obs.displayName());
            m.put("mod_id", obs.modId());
            if (!obs.dimension().isEmpty()) {
                m.put("dimension", obs.dimension());
            }
            if (!obs.biomeId().isEmpty()) {
                m.put("biome_id", obs.biomeId());
            }
            m.put("encounter_state", obs.encounterState().name());
            m.put("recency", obs.recencyCategory(nowMs));
            m.put("observation_count", obs.observationCount());
            if (!obs.note().isEmpty()) {
                m.put("note", obs.note());
            }
            obsMaps.add(Map.copyOf(m));

            if (highlights.size() < 4) {
                String label = obs.displayName().isEmpty() ? obs.registryId() : obs.displayName();
                String stateNote = obs.encounterState() == ExplorationObservation.EncounterState.COMPLETED_UNKNOWN
                        ? "（已发现，是否探索完毕未知）"
                        : "";
                highlights.add(label + stateNote);
            }
        }
        String summary = "已记录 " + observations.size() + " 条公开探索见闻（无精确坐标）："
                + String.join("、", highlights)
                + (anyCompletedUnknown ? "；遗迹/结构内部完成度与未开容器保持未知。" : "。");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("visibility", "PUBLIC");
        data.put("coordinates_present", false);
        data.put("observations", List.copyOf(obsMaps));
        return new PlanningEvidenceItem(
                "ev-live-exploration",
                "exploration_observation",
                EvidenceStatus.VERIFIED_CURRENT,
                nowMs,
                0L,
                "ExplorationObservationPort",
                summary,
                false,
                "",
                Map.copyOf(data));
    }

    private static List<PerceivedObjectSnapshot> collectPerceivedObjects(
            TurnGameContextCapture gameContext, KnowledgeEvidenceBundle filteredKnowledge) {
        Map<String, PerceivedObjectSnapshot> merged = new LinkedHashMap<>();
        if (gameContext != null && gameContext.targetedObjectPerception() != null) {
            absorbPerceivedObject(gameContext.targetedObjectPerception(), merged);
        }
        if (gameContext != null && gameContext.heldItemPerception() != null) {
            absorbPerceivedObject(gameContext.heldItemPerception(), merged);
        }
        if (filteredKnowledge != null && filteredKnowledge.perceivedObjects() != null) {
            for (PerceivedObjectSnapshot obj : filteredKnowledge.perceivedObjects()) {
                absorbPerceivedObject(obj, merged);
            }
        }
        return merged.isEmpty() ? List.of() : List.copyOf(merged.values());
    }

    private static void absorbPerceivedObject(
            PerceivedObjectSnapshot obj, Map<String, PerceivedObjectSnapshot> merged) {
        if (obj == null || !obj.isValidTarget() || merged.size() >= MAX_PERCEIVED_OBJECTS) {
            return;
        }
        String key = obj.objectKind().name() + "|" + obj.registryId();
        merged.putIfAbsent(key, obj);
    }

    private static PlanningEvidenceItem buildPerceivedObjectsEvidence(
            List<PerceivedObjectSnapshot> objects, long nowMs) {
        List<Map<String, Object>> objMaps = new ArrayList<>(objects.size());
        List<String> labels = new ArrayList<>();
        for (PerceivedObjectSnapshot obj : objects) {
            ModOwnershipResolution owner = obj.ownership();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object_kind", obj.objectKind().name());
            m.put("registry_id", obj.registryId());
            m.put("namespace", obj.namespace());
            m.put("display_name", obj.displayName());
            m.put("mod_id", owner.modId());
            if (!owner.modName().isEmpty()) {
                m.put("mod_name", owner.modName());
            }
            if (!owner.modVersion().isEmpty()) {
                m.put("mod_version", owner.modVersion());
            }
            m.put("ownership_confidence", owner.confidence().name());
            if (!obj.tags().isEmpty()) {
                List<String> tags = obj.tags().size() <= 8 ? obj.tags() : List.copyOf(obj.tags().subList(0, 8));
                m.put("tags", tags);
            }
            if (!obj.interactionHint().isEmpty()) {
                m.put("interaction_hint", obj.interactionHint());
            }
            if (!obj.behaviorOrAggressionState().isEmpty()) {
                m.put("behavior_state", obj.behaviorOrAggressionState());
            }
            if (!obj.unknownFields().isEmpty()) {
                m.put("unknown_fields", obj.unknownFields());
            }
            objMaps.add(Map.copyOf(m));
            if (labels.size() < 4) {
                String name = obj.displayName().isEmpty() ? obj.registryId() : obj.displayName();
                String modSuffix = owner.modId().isEmpty() ? "" : "[" + owner.modId() + "]";
                labels.add(name + modSuffix);
            }
        }
        return new PlanningEvidenceItem(
                "ev-live-perceived-objects",
                "perceived_object",
                EvidenceStatus.VERIFIED_CURRENT,
                nowMs,
                0L,
                "GenericPerception",
                "当前感知到 " + objects.size() + " 个焦点对象：" + String.join("、", labels) + "。",
                false,
                "",
                Map.of("objects", List.copyOf(objMaps)));
    }

    private static PlanningEvidenceItem buildInstalledModsEvidence(
            List<InstalledModMetadata> installedMods,
            ModpackInspectionPort.ModpackOverview overview,
            List<ItemStackData> observedStacks,
            List<ExplorationObservation> observations,
            List<PerceivedObjectSnapshot> perceivedObjects,
            long nowMs) {
        ModpackInspectionPort.ModpackOverview safeOverview =
                overview == null ? ModpackInspectionPort.ModpackOverview.EMPTY : overview;
        List<InstalledModMetadata> safeInstalled = installedMods == null ? List.of() : installedMods;
        if (safeInstalled.isEmpty() && safeOverview.topContentMods().isEmpty()) {
            return null;
        }
        Set<String> activeNamespaces = new LinkedHashSet<>();
        for (ItemStackData stack : observedStacks) {
            if (stack != null && !stack.isEmpty() && stack.itemId().contains(":")) {
                activeNamespaces.add(stack.itemId().substring(0, stack.itemId().indexOf(':')).toLowerCase(Locale.ROOT));
            }
        }
        for (ExplorationObservation obs : observations) {
            if (obs != null) {
                if (!obs.modId().isEmpty()) {
                    activeNamespaces.add(obs.modId());
                }
                if (obs.registryId().contains(":")) {
                    activeNamespaces.add(obs.registryId().substring(0, obs.registryId().indexOf(':')));
                }
            }
        }
        for (PerceivedObjectSnapshot obj : perceivedObjects) {
            if (obj != null) {
                if (!obj.namespace().isEmpty()) {
                    activeNamespaces.add(obj.namespace());
                }
                if (!obj.ownership().modId().isEmpty()) {
                    activeNamespaces.add(obj.ownership().modId());
                }
            }
        }

        Map<String, ModpackInspectionPort.ModSummary> summaryById = new LinkedHashMap<>();
        for (ModpackInspectionPort.ModSummary ms : safeOverview.topContentMods()) {
            if (ms != null && !ms.modId().isEmpty()) {
                summaryById.putIfAbsent(ms.modId(), ms);
            }
        }

        List<InstalledModMetadata> nonVanilla = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        String mcVersion = safeOverview.minecraftVersion();
        for (InstalledModMetadata mod : safeInstalled) {
            if (mod == null || mod.modId().isEmpty()) {
                continue;
            }
            if (mcVersion.isEmpty() && !mod.minecraftVersion().isEmpty()) {
                mcVersion = mod.minecraftVersion();
            }
            String id = mod.modId().toLowerCase(Locale.ROOT);
            if ("minecraft".equals(id) || "java".equals(id) || "fml".equals(id)) {
                continue;
            }
            if (seenIds.add(id)) {
                nonVanilla.add(mod);
            }
        }
        for (ModpackInspectionPort.ModSummary ms : summaryById.values()) {
            String id = ms.modId();
            if ("minecraft".equals(id) || "java".equals(id) || "fml".equals(id) || !seenIds.add(id)) {
                continue;
            }
            nonVanilla.add(InstalledModMetadata.minimal(
                    id, ms.displayName(), ms.version(), mcVersion, safeOverview.loader(), true));
        }
        if (nonVanilla.isEmpty()) {
            return null;
        }

        nonVanilla.sort((a, b) -> {
            boolean relA = isRelevantMod(a, activeNamespaces);
            boolean relB = isRelevantMod(b, activeNamespaces);
            if (relA != relB) {
                return Boolean.compare(relB, relA);
            }
            boolean infraA = "neoforge".equals(a.modId()) || "aria".equals(a.modId());
            boolean infraB = "neoforge".equals(b.modId()) || "aria".equals(b.modId());
            if (infraA != infraB) {
                return Boolean.compare(infraA, infraB);
            }
            ModpackInspectionPort.ModSummary sumA = summaryById.get(a.modId());
            ModpackInspectionPort.ModSummary sumB = summaryById.get(b.modId());
            boolean contentA = sumA != null && sumA.contentMod();
            boolean contentB = sumB != null && sumB.contentMod();
            if (contentA != contentB) {
                return Boolean.compare(contentB, contentA);
            }
            int scoreA = sumA == null ? 0 : sumA.contentScore();
            int scoreB = sumB == null ? 0 : sumB.contentScore();
            if (scoreA != scoreB) {
                return Integer.compare(scoreB, scoreA);
            }
            return a.modId().compareTo(b.modId());
        });

        int limit = Math.min(MAX_INSTALLED_MODS_SUMMARY, nonVanilla.size());
        List<Map<String, Object>> modMaps = new ArrayList<>(limit);
        List<String> names = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            InstalledModMetadata mod = nonVanilla.get(i);
            ModpackInspectionPort.ModSummary ms = summaryById.get(mod.modId());
            String displayName = mod.displayName().isEmpty() ? mod.modId() : mod.displayName();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("mod_id", mod.modId());
            m.put("display_name", displayName);
            if (!mod.version().isEmpty()) {
                m.put("version", mod.version());
            }
            if (!mod.declaredNamespaces().isEmpty()) {
                m.put("namespaces", mod.declaredNamespaces());
            }
            if (ms != null && ms.contentScore() > 0) {
                m.put("content_score", ms.contentScore());
            }
            modMaps.add(Map.copyOf(m));
            names.add(displayName.equalsIgnoreCase(mod.modId())
                    ? mod.modId()
                    : displayName + "(" + mod.modId() + ")");
        }

        int totalMods = Math.max(safeOverview.totalMods(), Math.max(safeInstalled.size(), nonVanilla.size()));
        int contentModCount = safeOverview.contentModCount();
        List<ModpackInspectionPort.DimensionInfo> allDims = safeOverview.dimensions();
        List<String> dimLabels = new ArrayList<>(Math.min(MAX_DIMENSIONS_SUMMARY, allDims.size()));
        List<String> dimIds = new ArrayList<>(Math.min(MAX_DIMENSIONS_SUMMARY, allDims.size()));
        for (ModpackInspectionPort.DimensionInfo dim : allDims) {
            if (dim == null || dim.dimensionId().isEmpty() || dimIds.size() >= MAX_DIMENSIONS_SUMMARY) {
                continue;
            }
            dimIds.add(dim.dimensionId());
            dimLabels.add((!dim.displayName().isEmpty() && !dim.displayName().equalsIgnoreCase(dim.dimensionId()))
                    ? dim.displayName() + "(" + dim.dimensionId() + ")"
                    : dim.dimensionId());
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        if (safeOverview.pack().isPresent()) {
            payload.put("pack_name", safeOverview.pack().name());
            if (!safeOverview.pack().version().isEmpty()) {
                payload.put("pack_version", safeOverview.pack().version());
            }
            if (!safeOverview.pack().source().isEmpty()) {
                payload.put("pack_source", safeOverview.pack().source());
            }
        }
        if (!mcVersion.isEmpty()) {
            payload.put("minecraft_version", mcVersion);
        }
        payload.put("total_mods", totalMods);
        payload.put("total_non_vanilla_mods", nonVanilla.size());
        payload.put("content_mod_count", contentModCount);
        payload.put("library_mod_count", safeOverview.libraryModCount());
        payload.put("dimension_count", allDims.size());
        if (!dimIds.isEmpty()) {
            payload.put("dimensions", List.copyOf(dimIds));
        }
        boolean indexReady = safeOverview.indexReady();
        payload.put("index_ready", indexReady);
        payload.put("truncated", nonVanilla.size() > limit);
        payload.put("mods", List.copyOf(modMaps));

        StringBuilder summary = new StringBuilder();
        if (safeOverview.pack().isPresent()) {
            summary.append("整合包 ").append(safeOverview.pack().name());
            if (!safeOverview.pack().version().isEmpty()) {
                summary.append(" v").append(safeOverview.pack().version());
            }
            summary.append("：");
        } else {
            summary.append("当前整合包");
        }
        summary.append("共 ").append(totalMods).append(" 个模组（非原版 ").append(nonVanilla.size());
        if (contentModCount > 0) {
            summary.append("，内容模组 ").append(contentModCount);
        }
        summary.append("）");
        if (!allDims.isEmpty()) {
            summary.append("；已注册维度 ").append(allDims.size()).append(" 个：")
                    .append(String.join("、", dimLabels));
            if (allDims.size() > dimLabels.size()) {
                summary.append(" 等");
            }
        }
        summary.append("；主要/相关模组")
                .append(nonVanilla.size() > limit ? "（前 " + limit + " 个）" : "")
                .append("：").append(String.join("、", names));
        if (!indexReady) {
            summary.append("（本地索引未就绪，统计与维度可能不完整）");
        }
        summary.append("。");

        return new PlanningEvidenceItem(
                "ev-live-installed-mods",
                "installed_mods",
                indexReady ? EvidenceStatus.VERIFIED_CURRENT : EvidenceStatus.INCOMPLETE,
                nowMs,
                indexReady ? 0L : null,
                "ModpackKnowledgePort.getModpackOverview",
                summary.toString(),
                false,
                indexReady ? "" : "index_not_ready",
                Map.copyOf(payload));
    }

    private static boolean isRelevantMod(InstalledModMetadata mod, Set<String> activeNamespaces) {
        if (activeNamespaces.contains(mod.modId())) {
            return true;
        }
        for (String ns : mod.declaredNamespaces()) {
            if (activeNamespaces.contains(ns)) {
                return true;
            }
        }
        return false;
    }

    private static List<ExternalKnowledgeLookupDescriptor> collectExternalLookupDescriptors(
            KnowledgeEvidenceBundle filteredKnowledge,
            List<PerceivedObjectSnapshot> perceivedObjects,
            ExternalKnowledgeLookupPort externalLookupPort) {
        Map<String, ExternalKnowledgeLookupDescriptor> merged = new LinkedHashMap<>();
        if (filteredKnowledge != null && filteredKnowledge.externalLookupDescriptors() != null) {
            for (ExternalKnowledgeLookupDescriptor d : filteredKnowledge.externalLookupDescriptors()) {
                if (d != null && !d.registryId().isEmpty() && merged.size() < MAX_EXTERNAL_LOOKUP_DESCRIPTORS) {
                    merged.putIfAbsent(d.objectType() + "|" + d.registryId(), d);
                }
            }
        }
        if (externalLookupPort != null
                && !perceivedObjects.isEmpty()
                && merged.size() < MAX_EXTERNAL_LOOKUP_DESCRIPTORS) {
            List<PerceivedObjectSnapshot> nonVanillaUncovered = new ArrayList<>();
            for (PerceivedObjectSnapshot obj : perceivedObjects) {
                if (obj == null || !obj.isValidTarget() || "minecraft".equals(obj.namespace())) {
                    continue;
                }
                String key = obj.objectKind().name() + "|" + obj.registryId();
                if (!merged.containsKey(key)) {
                    nonVanillaUncovered.add(obj);
                }
            }
            if (!nonVanillaUncovered.isEmpty()) {
                List<ExternalKnowledgeLookupDescriptor> extra = externalLookupPort.buildLookupDescriptorsForBundle(
                        nonVanillaUncovered, "", MAX_EXTERNAL_LOOKUP_DESCRIPTORS - merged.size());
                if (extra != null) {
                    for (ExternalKnowledgeLookupDescriptor d : extra) {
                        if (d != null && !d.registryId().isEmpty()
                                && merged.size() < MAX_EXTERNAL_LOOKUP_DESCRIPTORS) {
                            merged.putIfAbsent(d.objectType() + "|" + d.registryId(), d);
                        }
                    }
                }
            }
        }
        return merged.isEmpty() ? List.of() : List.copyOf(merged.values());
    }

    private static PlanningEvidenceItem buildLookupDescriptorsEvidence(
            List<ExternalKnowledgeLookupDescriptor> descriptors, long nowMs) {
        List<Map<String, Object>> descMaps = new ArrayList<>(descriptors.size());
        List<String> ids = new ArrayList<>(descriptors.size());
        for (ExternalKnowledgeLookupDescriptor d : descriptors) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("object_type", d.objectType());
            m.put("registry_id", d.registryId());
            m.put("namespace", d.namespace());
            m.put("display_name", d.displayName());
            m.put("mod_id", d.modId());
            if (!d.modName().isEmpty()) {
                m.put("mod_name", d.modName());
            }
            if (!d.modVersion().isEmpty()) {
                m.put("mod_version", d.modVersion());
            }
            if (!d.minecraftVersion().isEmpty()) {
                m.put("minecraft_version", d.minecraftVersion());
            }
            m.put("ownership_confidence", d.ownershipConfidence());
            if (!d.publicTags().isEmpty()) {
                List<String> tags = d.publicTags().size() <= 8
                        ? d.publicTags()
                        : List.copyOf(d.publicTags().subList(0, 8));
                m.put("public_tags", tags);
            }
            if (!d.declaredUrls().isEmpty()) {
                m.put("declared_urls", d.declaredUrls());
            }
            m.put("urls_untrusted", true);
            descMaps.add(Map.copyOf(m));
            ids.add(d.registryId());
        }
        return new PlanningEvidenceItem(
                "ev-live-lookup-descriptors",
                "external_lookup_descriptor",
                EvidenceStatus.VERIFIED_CURRENT,
                nowMs,
                0L,
                "ExternalKnowledgeLookupPort",
                "已准备好 " + descriptors.size() + " 个脱敏外部资料检索描述（" + String.join("、", ids) + "），可按需查证。",
                false,
                "",
                Map.of("descriptors", List.copyOf(descMaps)));
    }

    private static String resolveAuthoritativeCompanionId(
            String overrideId, ActiveCompanionPort companionPort, SessionContext session) {
        if (overrideId != null && !overrideId.isBlank()) {
            return PlanningCompanionId.fromId(overrideId).id();
        }
        if (companionPort != null && session != null) {
            PlanningCompanionId resolved = companionPort.activeCompanion(session);
            return (resolved == null ? PlanningCompanionId.ARIA : resolved).id();
        }
        return null;
    }

    private record CandidateItem(String itemId, String displayName, int totalCount, int salience) {}
}
