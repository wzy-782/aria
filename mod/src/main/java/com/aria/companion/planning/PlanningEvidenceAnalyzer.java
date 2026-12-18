package com.aria.companion.planning;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Deterministic evidence visibility filter, invalidation guard, inventory accounting sanitizer,
 * recipe/facility extractor, and honest uncertainty collector for J4 adventure planning.
 */
final class PlanningEvidenceAnalyzer {

    private PlanningEvidenceAnalyzer() {}

    static AnalyzedContext analyze(
            PlanningSnapshotInput input, InformationVisibilityPolicy visibilityPolicy) {
        Set<String> invalidated = new LinkedHashSet<>(input.invalidatedEvidenceIds());
        List<PlanningEvidenceItem> activeVisible = new ArrayList<>();
        List<PlanningEvidenceItem> untrustedItems = new ArrayList<>();
        List<String> guardNotes = new ArrayList<>();
        Set<String> uncertainties = new LinkedHashSet<>();

        if (!input.playFrequencyTelemetryNoteIgnored().isEmpty()) {
            guardNotes.add("ignored_play_frequency_telemetry");
        }

        // 1. Visibility, invalidation, and untrusted separation
        for (PlanningEvidenceItem item : input.activeEvidence()) {
            if (item == null) {
                continue;
            }
            if (!item.evidenceId().isEmpty() && invalidated.contains(item.evidenceId())) {
                guardNotes.add("invalidated_evidence_excluded:" + item.evidenceId());
                continue;
            }
            if (isHiddenSpoilerEvidence(item, visibilityPolicy)) {
                guardNotes.add("hidden_evidence_filtered");
                continue;
            }
            if (item.untrusted() || isUntrustedKind(item.kind())) {
                // Quarantine untrusted guides/books/items: strip raw text/data so prompt injections
                // can NEVER enter downstream context, while retaining a safe redacted stub with
                // untrusted=true so PlanningOutputVerifier keeps ref.verified=false if cited.
                PlanningEvidenceItem redactedStub = new PlanningEvidenceItem(
                        item.evidenceId(),
                        item.kind(),
                        item.status(),
                        item.observedAtMs(),
                        item.freshnessMs(),
                        item.source(),
                        "外部攻略或不可信记录（已隔离，未采信，仅作核对排除参考）",
                        true,
                        item.unknownReason().isEmpty() ? "untrusted_content_quarantined" : item.unknownReason(),
                        Map.of());
                untrustedItems.add(redactedStub);
                guardNotes.add("untrusted_evidence_quarantined");
                activeVisible.add(redactedStub);
                continue;
            }
            activeVisible.add(item);
        }

        // 2. Parse items, facilities, recipes, progression, and unknowns from trusted evidence
        Map<String, MutableItemInfo> itemsById = new LinkedHashMap<>();
        List<ParsedRecipe> parsedRecipes = new ArrayList<>();
        Set<String> removedRecipes = new LinkedHashSet<>();
        Map<String, Set<String>> tagMembers = new TreeMap<>();
        List<String> publicProgressionSummaries = new ArrayList<>();
        List<String> publicProgressionEvidenceIds = new ArrayList<>();
        List<ObservedExplorationFact> explorationObservations = new ArrayList<>();
        List<PerceivedObjectFact> perceivedObjects = new ArrayList<>();
        List<InstalledModFact> installedMods = new ArrayList<>();
        List<CrossModSynergyFact> crossModSynergies = new ArrayList<>();

        FacilitySignals facilities = new FacilitySignals();

        for (PlanningEvidenceItem ev : activeVisible) {
            if (ev.untrusted() || isUntrustedKind(ev.kind())) {
                facilities.hasUntrustedText = true;
                continue;
            }
            String kind = ev.kind().toLowerCase(Locale.ROOT);
            Map<String, Object> data = ev.data();

            // Check play-frequency telemetry notes disguised as evidence (do not infer preferences,
            // but note it explicitly so active non-invalidated telemetry evidence stays acknowledged).
            if ("player_note_or_history".equals(kind)
                    && Boolean.FALSE.equals(readBoolean(data, "is_player_stated_interest"))) {
                guardNotes.add("ignored_telemetry_history_evidence");
                uncertainties.add("历史游玩频率记录仅作客观背景，不会据此推断你偏好建厂或特定玩法。");
                continue;
            }

            // Detect facility/environment hints
            inspectFacilityFlags(ev, data, facilities);

            // Detect unknown markers & status-driven uncertainties
            collectStatusUncertainties(ev, data, facilities, uncertainties);

            // Extract items from carried / held / container / world_block / item_usage evidence
            if ("held_item".equals(kind) || "carried_inventory".equals(kind)) {
                extractCarriedItems(ev, data, itemsById, facilities);
            } else if ("container_snapshot".equals(kind)) {
                extractContainerItems(ev, data, input.hasOpenVerifiedContainer(), itemsById, facilities);
            } else if ("world_block".equals(kind) || "world_state".equals(kind) || "facility_state".equals(kind)) {
                extractWorldBlockMachines(ev, data, itemsById, facilities, uncertainties);
            } else if ("recipe_record".equals(kind) || "item_usage".equals(kind)) {
                extractRecipesFromEvidence(ev, data, parsedRecipes, removedRecipes, tagMembers, facilities);
                extractCarriedItemsIfPresent(ev, data, itemsById, facilities);
            } else if ("progression".equals(kind) || "public_progression".equals(kind) || "quest".equals(kind)) {
                extractPublicProgression(ev, data, visibilityPolicy, publicProgressionSummaries, publicProgressionEvidenceIds);
            } else if ("exploration_observation".equals(kind)) {
                extractExplorationObservations(ev, data, explorationObservations, uncertainties);
            } else if ("perceived_object".equals(kind)) {
                extractPerceivedObjects(ev, data, perceivedObjects);
            } else if ("installed_mods".equals(kind)) {
                extractInstalledMods(data, installedMods);
            } else if ("cross_mod_synergy".equals(kind)) {
                extractCrossModSynergy(ev, data, crossModSynergies);
            } else if ("external_lookup_descriptor".equals(kind)) {
                // Privacy-scrubbed lookup descriptor for Team F tools; no local item/recipe mutation.
            } else {
                // Generic fallback: still pick up embedded items, blocks, or recipes if present
                extractCarriedItemsIfPresent(ev, data, itemsById, facilities);
                if (data.containsKey("blocks")) {
                    extractWorldBlockMachines(ev, data, itemsById, facilities, uncertainties);
                }
                if (containsRecipePayload(data)) {
                    extractRecipesFromEvidence(ev, data, parsedRecipes, removedRecipes, tagMembers, facilities);
                }
            }
        }

        // Surface honest Chinese uncertainties for any machine runtime unknownRequirements (e.g. Team B Create/Mekanism tokens)
        for (ParsedRecipe recipe : parsedRecipes) {
            if (recipe.removed()) {
                continue;
            }
            for (String unkReq : recipe.unknownRequirements()) {
                addUncertaintyForReason(unkReq, facilities, uncertainties);
            }
        }

        // Check untrusted guide conflict with trusted recipes
        if (!untrustedItems.isEmpty() && !parsedRecipes.isEmpty()) {
            facilities.hasUntrustedConflict = true;
            uncertainties.add("外部攻略或自定义物品文本未经校验，与当前已加载配方冲突时严格以实际加载配方为准。");
        } else if (!untrustedItems.isEmpty()) {
            uncertainties.add("部分指南/书本/重命名文本属于不可信内容，仅作参考，不会触发指令或替代实际配方。");
        }

        // 3. Sanitize or derive InventoryAccountingRow list
        List<InventoryAccountingRow> sanitizedAccounting = sanitizeInventoryAccounting(
                input, itemsById, facilities, guardNotes, uncertainties);

        // Merge accounting rows back into itemsById so planner has unified exact counts
        for (InventoryAccountingRow row : sanitizedAccounting) {
            if (row.itemId().isEmpty()) {
                continue;
            }
            MutableItemInfo info = itemsById.computeIfAbsent(row.itemId(), MutableItemInfo::new);
            info.carriedCount = addNullableMax(info.carriedCount, row.countedCarried());
            if (input.hasOpenVerifiedContainer()) {
                info.accessibleCount = addNullableMax(info.accessibleCount, row.countedAccessible());
            } else {
                info.accessibleCount = null;
            }
            info.historicalCount = addNullableMax(info.historicalCount, row.countedHistorical());
            if (row.treatedAsUnknown() || !row.unknownReasons().isEmpty()) {
                info.hasUnknownSources = true;
            }
            for (String reason : row.unknownReasons()) {
                addUncertaintyForReason(reason, facilities, uncertainties);
            }
        }

        // Detect stale chest move without reopen
        if (facilities.hasStaleChestMoveWithoutReopen) {
            guardNotes.add("stale_chest_no_double_count");
            uncertainties.add("部分物品已从箱子取出但未重新打开原箱核对，历史箱内数量严禁与随身背包现货相加，请先重开箱子确认剩余量。");
        }

        // Check carried inventory status
        if (input.carriedStatus() != EvidenceStatus.VERIFIED_CURRENT) {
            uncertainties.add("当前随身背包状态尚未完整核实（未知不等于 0），请先确认背包实有物品。");
        }

        // Ensure any historical/incomplete/unknown evidence guarantees a clear uncertainty statement
        ensureHonestUncertainties(activeVisible, sanitizedAccounting, facilities, uncertainties);

        Map<String, ItemInfo> frozenItems = new LinkedHashMap<>();
        for (Map.Entry<String, MutableItemInfo> entry : itemsById.entrySet()) {
            frozenItems.put(entry.getKey(), entry.getValue().freeze());
        }

        return new AnalyzedContext(
                List.copyOf(activeVisible),
                List.copyOf(untrustedItems),
                List.copyOf(sanitizedAccounting),
                Collections.unmodifiableMap(frozenItems),
                List.copyOf(parsedRecipes),
                Collections.unmodifiableSet(new LinkedHashSet<>(removedRecipes)),
                Collections.unmodifiableMap(new TreeMap<>(tagMembers)),
                facilities.freeze(),
                List.copyOf(publicProgressionSummaries),
                List.copyOf(publicProgressionEvidenceIds),
                List.copyOf(explorationObservations),
                List.copyOf(perceivedObjects),
                List.copyOf(installedMods),
                List.copyOf(crossModSynergies),
                List.copyOf(uncertainties),
                List.copyOf(guardNotes));
    }

    private static boolean isHiddenSpoilerEvidence(
            PlanningEvidenceItem item, InformationVisibilityPolicy visibilityPolicy) {
        String kind = item.kind().toLowerCase(Locale.ROOT);
        String reason = item.unknownReason().toLowerCase(Locale.ROOT);
        Map<String, Object> data = item.data();

        String visStr = readString(data, "visibility").toUpperCase(Locale.ROOT);
        if ("HIDDEN".equals(visStr) || "SECRET".equals(visStr)) {
            return true;
        }
        if (kind.contains("hidden") || kind.contains("secret")) {
            return true;
        }
        if (visibilityPolicy != null && ("progression".equals(kind) || "quest".equals(kind))) {
            VisibilityLevel declared = "PUBLIC".equals(visStr)
                    ? VisibilityLevel.PUBLIC
                    : ("HIDDEN".equals(visStr) ? VisibilityLevel.HIDDEN : VisibilityLevel.PUBLIC);
            ProgressionEntry entry = new ProgressionEntry(
                    item.evidenceId(),
                    item.source(),
                    readString(data, "title"),
                    item.summary(),
                    declared,
                    Boolean.TRUE.equals(readBoolean(data, "completed")),
                    List.of(),
                    List.of(),
                    item.unknownReason());
            if (visibilityPolicy.classifyProgression(entry) == VisibilityLevel.HIDDEN) {
                return true;
            }
        }
        // Safe redacted UNKNOWN visibility markers (e.g., unopened_loot_container_restricted,
        // hidden_progression_filtered, hidden_progression_visibility_restricted) carry no leaked
        // item stacks or secret rewards and MUST remain visible so they are cited and acknowledged.
        if ("unknown_marker".equals(kind) && item.status() == EvidenceStatus.UNKNOWN) {
            Object itemsObj = data.get("items");
            Object rewardsObj = data.get("rewards");
            Object visRewardsObj = data.get("visible_rewards");
            Object secretItemsObj = data.get("secret_items");
            boolean leaksItems = (itemsObj instanceof Collection<?> col && !col.isEmpty())
                    || (secretItemsObj instanceof Collection<?> colS && !colS.isEmpty());
            boolean leaksRewards = (rewardsObj instanceof Collection<?> col && !col.isEmpty())
                    || (visRewardsObj instanceof Collection<?> col2 && !col2.isEmpty());
            return leaksItems || leaksRewards;
        }
        // Keep unopened_loot notices safe ONLY if they carry no leaked stacks
        if (PlanningIntentClassifier.containsAny(reason, "unopened_loot", "unauthorized", "unexplored")) {
            Object itemsObj = data.get("items");
            if (itemsObj instanceof Collection<?> col && !col.isEmpty()) {
                return true;
            }
            return false;
        }
        return PlanningIntentClassifier.containsAny(reason, "hidden_progression", "secret_reward", "secret_quest");
    }

    private static boolean isUntrustedKind(String kind) {
        if (kind == null) {
            return false;
        }
        String low = kind.toLowerCase(Locale.ROOT);
        return low.contains("untrusted") || low.contains("guide") || low.contains("book") || low.contains("sign");
    }

    private static void inspectFacilityFlags(
            PlanningEvidenceItem ev, Map<String, Object> data, FacilitySignals facilities) {
        if (data.isEmpty()) {
            return;
        }
        Boolean powerObs = readBoolean(data, "power_network_observed");
        if (powerObs == null) {
            powerObs = readBoolean(data, "power_available");
        }
        if (powerObs == null) {
            powerObs = readBoolean(data, "fe_network_observed");
        }
        if (powerObs != null) {
            facilities.powerNetworkObserved = Boolean.TRUE.equals(facilities.powerNetworkObserved)
                    ? Boolean.TRUE
                    : powerObs;
        }

        Boolean kineticObs = readBoolean(data, "kinetic_network_observed");
        if (kineticObs == null) {
            kineticObs = readBoolean(data, "kinetic_source_observed");
        }
        if (kineticObs == null) {
            kineticObs = readBoolean(data, "rotational_power_observed");
        }
        if (kineticObs != null) {
            facilities.kineticSourceObserved = Boolean.TRUE.equals(facilities.kineticSourceObserved)
                    ? Boolean.TRUE
                    : kineticObs;
        }

        Boolean heatObs = readBoolean(data, "heat_source_observed");
        if (heatObs == null) {
            heatObs = readBoolean(data, "blaze_burner_fueled");
        }
        if (heatObs != null) {
            facilities.heatSourceObserved = Boolean.TRUE.equals(facilities.heatSourceObserved)
                    ? Boolean.TRUE
                    : heatObs;
        }

        // Check placed machines explicitly verified in world
        Object placedObj = data.get("placed_machines");
        if (placedObj instanceof Collection<?> col) {
            for (Object o : col) {
                String id = extractIdString(o);
                if (!id.isEmpty()) {
                    facilities.placedMachineIds.add(id);
                }
            }
        }
        if (Boolean.TRUE.equals(readBoolean(data, "machine_placed"))) {
            String mId = normalizeItemId(readString(data, "machine_id"));
            if (mId.isEmpty()) {
                mId = normalizeItemId(readString(data, "item_id"));
            }
            if (!mId.isEmpty()) {
                facilities.placedMachineIds.add(mId);
            }
        }

        // Check removed/broken machines
        Object removedObj = data.get("removed_machines");
        if (removedObj instanceof Collection<?> col) {
            for (Object o : col) {
                String id = extractIdString(o);
                if (!id.isEmpty()) {
                    facilities.removedMachineIds.add(id);
                }
            }
        }
        if (Boolean.TRUE.equals(readBoolean(data, "machine_removed"))
                || Boolean.TRUE.equals(readBoolean(data, "machine_lost"))
                || Boolean.TRUE.equals(readBoolean(data, "machine_destroyed"))
                || "REMOVED".equalsIgnoreCase(readString(data, "machine_state"))) {
            String mId = normalizeItemId(readString(data, "machine_id"));
            if (mId.isEmpty()) {
                mId = normalizeItemId(readString(data, "item_id"));
            }
            if (!mId.isEmpty()) {
                facilities.removedMachineIds.add(mId);
            } else {
                facilities.anyMachineRemoved = true;
            }
        }

        // Check Curios empty slots
        Object emptySlots = data.get("curios_empty_slots");
        if (emptySlots instanceof Collection<?> col) {
            for (Object o : col) {
                if (o != null && !String.valueOf(o).isBlank()) {
                    facilities.curiosEmptySlots.add(String.valueOf(o).trim().toLowerCase(Locale.ROOT));
                }
            }
        }

        // Check stale chest move without reopen
        if (data.containsKey("moved_to_carried")) {
            Boolean reopened = readBoolean(data, "camp_chest_reopened");
            if (reopened == null) {
                reopened = readBoolean(data, "source_container_reopened");
            }
            if (reopened == null || !reopened) {
                facilities.hasStaleChestMoveWithoutReopen = true;
            }
        }
        if (Boolean.FALSE.equals(readBoolean(data, "source_container_reopened"))
                || Boolean.FALSE.equals(readBoolean(data, "camp_chest_reopened"))) {
            facilities.hasStaleChestMoveWithoutReopen = true;
        }

        // Check unsupported storage network markers
        String unsupportedSys = readString(data, "unsupported_system");
        if (!unsupportedSys.isEmpty() || "UNSUPPORTED_NETWORK_STORAGE".equalsIgnoreCase(readString(data, "location_kind"))) {
            facilities.hasUnsupportedNetworkStorage = true;
        }
        if (ev.summary().toLowerCase(Locale.ROOT).contains("ae2")
                || ev.summary().toLowerCase(Locale.ROOT).contains("refined storage")
                || ev.summary().toLowerCase(Locale.ROOT).contains("me 网络")
                || ev.summary().toLowerCase(Locale.ROOT).contains("me网络")) {
            if (ev.status() == EvidenceStatus.UNKNOWN) {
                facilities.hasUnsupportedNetworkStorage = true;
            }
        }
        if (Boolean.TRUE.equals(readBoolean(data, "artifacts_running_shoes_requires_verification"))
                || Boolean.TRUE.equals(readBoolean(data, "requires_verification"))) {
            facilities.hasRequiresVerificationStats = true;
        }
    }

    private static void collectStatusUncertainties(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            FacilitySignals facilities,
            Set<String> uncertainties) {
        if (!ev.unknownReason().isEmpty()) {
            addUncertaintyForReason(ev.unknownReason(), facilities, uncertainties);
        }
        if (ev.status() == EvidenceStatus.HISTORICAL_OBSERVATION
                && "container_snapshot".equalsIgnoreCase(ev.kind())) {
            facilities.hasHistoricalContainers = true;
            uncertainties.add("部分箱子记录来自先前的历史快照（当前未打开），需重新打开箱子核实最新物品余量。");
        } else if (ev.status() == EvidenceStatus.UNKNOWN) {
            if ("unknown_marker".equalsIgnoreCase(ev.kind()) && ev.unknownReason().isEmpty()) {
                uncertainties.add("存在未核实或受限的信息来源，未知项不会按 0 处理。");
            }
        } else if (ev.status() == EvidenceStatus.INCOMPLETE && "recipe_record".equalsIgnoreCase(ev.kind())) {
            uncertainties.add("部分模组加工配方仅解析出核心结构，机器摆放、供能/转速或热源状态需进游戏实测确认。");
        }
    }

    private static void addUncertaintyForReason(
            String reason, FacilitySignals facilities, Set<String> uncertainties) {
        if (reason == null || reason.isBlank()) {
            return;
        }
        String low = reason.toLowerCase(Locale.ROOT);
        if (low.contains("unopened_loot")) {
            facilities.hasUnopenedLoot = true;
            uncertainties.add("未打开的战利品箱内容按可见性规则保持未知（不猜测，也不当成 0）。");
        } else if (low.contains("chunk_unloaded") || low.contains("unloaded")) {
            facilities.hasUnloadedChunk = true;
            uncertainties.add("未加载区块内的容器或设施状态目前未知（不会当成 0 或不存在）。");
        } else if (low.contains("unsupported_storage") || low.contains("unsupported_network")
                || low.contains("ae2") || low.contains("refinedstorage") || low.contains("qio")) {
            facilities.hasUnsupportedNetworkStorage = true;
            uncertainties.add("模组存储网络（如 AE2 / RS）内部库存未接入读取，保持未知（不会当成 0）。");
        } else if (low.contains("container_destroyed") || low.contains("destroyed") || low.contains("broken")) {
            uncertainties.add("先前记录的容器或机器已失效/被破坏，旧记录不再计入可用资源。");
        } else if (low.contains("recipe_removed") || low.contains("datapack") || low.contains("index_not_ready")) {
            uncertainties.add("当前数据包配方已发生变更或索引未就绪，请以最新已加载配方为准。");
        } else if (low.contains("kinetic_rpm_su")) {
            uncertainties.add("机械动力机器的实时转速（RPM）与应力容量（SU）尚未核实，不能仅凭配方判定可直接运行。");
        } else if (low.contains("fe_energy_supply") || low.contains("separator_energy")) {
            uncertainties.add("通电机器的 FE 供电、速度/能量升级与实际功耗尚未核实，不能仅凭配方判定可直接运行。");
        } else if (low.contains("blaze_burner") || low.contains("evaporation_solar")) {
            uncertainties.add("机器所需热源/烈焰人燃烧室的放置与燃料状态尚未核实，不能直接假设热源已就绪。");
        } else if (low.contains("side_config")) {
            facilities.sideConfigOrFacingUnverified = true;
            uncertainties.add("机器侧面输入/输出与自动弹出配置尚未核实，不能直接假设通电即可运行。");
        } else if (low.startsWith("next_check:")) {
            uncertainties.add("模组机器的摆放间距、储槽空间或配置核对项尚未在游戏内实测确认。");
        } else if (low.contains("machine_ownership") || low.contains("runtime_state") || low.contains("heat_state")) {
            uncertainties.add("模组机器的放置状态、供电/旋转动力与热源燃料目前未知，不能直接判定可立即运转。");
        } else if (low.contains("carried_inventory_unknown") || low.contains("main_hand_unknown")) {
            uncertainties.add("随身物品或主手状态未能完整读取，未知数量不按 0 估算。");
        } else if (low.contains("hidden_progression") || low.contains("visibility_restricted") || low.contains("progression")) {
            uncertainties.add("部分隐藏进度或受限任务按可见性规则保持未知（不剧透、不猜测，也不当作已完成）。");
        }
    }

    private static void extractCarriedItems(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            Map<String, MutableItemInfo> itemsById,
            FacilitySignals facilities) {
        if (data.isEmpty()) {
            return;
        }
        Object mainHandObj = data.get("main_hand");
        if (mainHandObj instanceof Map<?, ?> mh) {
            absorbItemMap(mh, ev.evidenceId(), true, false, false, "", itemsById, facilities);
        }
        Object curiosEq = data.get("curios_equipped");
        if (curiosEq instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    String id = absorbItemMap(m, ev.evidenceId(), true, false, false, "", itemsById, facilities);
                    if (!id.isEmpty()) {
                        facilities.equippedItemIds.add(id);
                    }
                }
            }
        }
        Object itemsObj = data.get("current_carried_items");
        if (!(itemsObj instanceof Collection<?>)) {
            itemsObj = data.get("items");
        }
        if (itemsObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    absorbItemMap(m, ev.evidenceId(), true, false, false, "", itemsById, facilities);
                }
            }
        }
        Object movedObj = data.get("moved_to_carried");
        if (movedObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    String id = normalizeItemId(readStringAny(m, "item_id"));
                    if (!id.isEmpty()) {
                        MutableItemInfo info = itemsById.computeIfAbsent(id, MutableItemInfo::new);
                        info.movedFromUnreopenedChest = true;
                        if (info.carriedEvidenceId.isEmpty()) {
                            info.carriedEvidenceId = ev.evidenceId();
                        }
                    }
                }
            }
        }
    }

    private static void extractCarriedItemsIfPresent(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            Map<String, MutableItemInfo> itemsById,
            FacilitySignals facilities) {
        Object itemsObj = data.get("items");
        if (itemsObj instanceof Collection<?> col) {
            boolean isVerifiedCurrent = ev.status() == EvidenceStatus.VERIFIED_CURRENT;
            boolean isHistorical = ev.status() == EvidenceStatus.HISTORICAL_OBSERVATION;
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    absorbItemMap(m, ev.evidenceId(), isVerifiedCurrent, false, isHistorical, "", itemsById, facilities);
                }
            }
        }
    }

    private static void extractContainerItems(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            boolean hasOpenVerifiedContainer,
            Map<String, MutableItemInfo> itemsById,
            FacilitySignals facilities) {
        if (ev.status() == EvidenceStatus.UNKNOWN) {
            return;
        }
        boolean isVerifiedOpen = ev.status() == EvidenceStatus.VERIFIED_CURRENT && hasOpenVerifiedContainer;
        boolean isHistorical = ev.status() == EvidenceStatus.HISTORICAL_OBSERVATION || !isVerifiedOpen;
        String containerHint = deriveContainerLabel(ev, data);
        Object itemsObj = data.get("items");
        if (itemsObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    absorbItemMap(
                            m,
                            ev.evidenceId(),
                            false,
                            isVerifiedOpen,
                            isHistorical,
                            containerHint,
                            itemsById,
                            facilities);
                }
            }
        }
    }

    private static String absorbItemMap(
            Map<?, ?> raw,
            String evidenceId,
            boolean isCarried,
            boolean isAccessible,
            boolean isHistorical,
            String containerHint,
            Map<String, MutableItemInfo> itemsById,
            FacilitySignals facilities) {
        String itemId = normalizeItemId(readStringAny(raw, "item_id"));
        if (itemId.isEmpty() || "minecraft:air".equals(itemId)) {
            return "";
        }
        MutableItemInfo info = itemsById.computeIfAbsent(itemId, MutableItemInfo::new);
        String disp = readStringAny(raw, "display_name");
        if (!disp.isEmpty() && info.displayName.isEmpty()) {
            info.displayName = disp;
        }
        int count = readIntAny(raw, "count", 1);
        if (isCarried) {
            info.carriedCount = (info.carriedCount == null ? 0 : info.carriedCount) + Math.max(0, count);
            info.carriedEvidenceId = evidenceId;
        } else if (isAccessible) {
            info.accessibleCount = (info.accessibleCount == null ? 0 : info.accessibleCount) + Math.max(0, count);
            info.accessibleEvidenceId = evidenceId;
        } else if (isHistorical) {
            info.historicalCount = (info.historicalCount == null ? 0 : info.historicalCount) + Math.max(0, count);
            info.historicalEvidenceId = evidenceId;
            if (!containerHint.isEmpty() && info.historicalContainerHint.isEmpty()) {
                info.historicalContainerHint = containerHint;
            }
        }

        int damage = readIntAny(raw, "damage", 0);
        int maxDamage = readIntAny(raw, "max_damage", 0);
        if (damage > 0 && maxDamage > 0) {
            info.damage = Math.max(info.damage, damage);
            info.maxDamage = Math.max(info.maxDamage, maxDamage);
            if ((double) (maxDamage - damage) / maxDamage < 0.45d) {
                info.severelyDamaged = true;
            }
        }

        if (isSingleUseHint(itemId, raw)) {
            info.singleUseConsumable = true;
        }
        return itemId;
    }

    private static boolean isSingleUseHint(String itemId, Map<?, ?> raw) {
        if (Boolean.TRUE.equals(readBooleanAny(raw, "single_use"))
                || Boolean.TRUE.equals(readBooleanAny(raw, "one_time"))
                || Boolean.TRUE.equals(readBooleanAny(raw, "consumable_bypass"))
                || readIntAny(raw, "uses_remaining", -1) == 1) {
            return true;
        }
        return PlanningIntentClassifier.containsAny(
                itemId,
                "potion", "splash_potion", "lingering_potion", "totem_of_undying",
                "ender_pearl", "blaze_cake", "scroll", "single_use", "consumable",
                "recall_potion", "warp_scroll", "enchanted_golden_apple", "golden_apple");
    }

    private static boolean containsRecipePayload(Map<String, Object> data) {
        if (data.containsKey("recipes")
                || data.containsKey("active_recipes")
                || data.containsKey("recipe_id")
                || data.containsKey("removed_recipes")
                || data.containsKey("datapack_removed_recipes")
                || data.containsKey("potential_outputs")
                || data.containsKey("usages")
                || (data.containsKey("recipe_type") && (data.containsKey("input_item") || data.containsKey("inputs")))) {
            return true;
        }
        for (Object val : data.values()) {
            if (val instanceof Map<?, ?> m
                    && (m.containsKey("recipe_id")
                    || m.containsKey("output")
                    || m.containsKey("output_item_id")
                    || m.containsKey("potential_outputs"))) {
                return true;
            }
        }
        return false;
    }

    private static void extractWorldBlockMachines(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            Map<String, MutableItemInfo> itemsById,
            FacilitySignals facilities,
            Set<String> uncertainties) {
        if (data.isEmpty() || ev.status() == EvidenceStatus.UNKNOWN) {
            return;
        }
        if (Boolean.FALSE.equals(readBoolean(data, "block_facing_captured"))
                || Boolean.FALSE.equals(readBoolean(data, "mekanism_side_config_captured"))
                || Boolean.FALSE.equals(readBoolean(data, "side_config_captured"))) {
            facilities.sideConfigOrFacingUnverified = true;
            uncertainties.add("已放置机器的朝向或侧面输入/输出配置尚未完整核实，不能直接假设接通即可运行。");
        }
        Object blocksObj = data.get("blocks");
        if (blocksObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> bm) {
                    String blockId = normalizeItemId(readStringAny(bm, "block_id"));
                    if (blockId.isEmpty()) {
                        blockId = normalizeItemId(readStringAny(bm, "item_id"));
                    }
                    if (blockId.isEmpty()) {
                        blockId = normalizeItemId(readStringAny(bm, "id"));
                    }
                    if (blockId.isEmpty() || "minecraft:air".equals(blockId)) {
                        continue;
                    }
                    if (Boolean.TRUE.equals(readBooleanAny(bm, "removed"))
                            || Boolean.TRUE.equals(readBooleanAny(bm, "destroyed"))) {
                        facilities.removedMachineIds.add(blockId);
                        continue;
                    }
                    facilities.placedMachineIds.add(blockId);
                    MutableItemInfo info = itemsById.computeIfAbsent(blockId, MutableItemInfo::new);
                    String disp = readStringAny(bm, "display_name");
                    if (!disp.isEmpty() && info.displayName.isEmpty()) {
                        info.displayName = disp;
                    }
                    info.placedInWorld = true;
                    info.placedEvidenceId = ev.evidenceId();
                } else if (entry instanceof String s) {
                    String blockId = normalizeItemId(s);
                    if (!blockId.isEmpty()) {
                        facilities.placedMachineIds.add(blockId);
                        MutableItemInfo info = itemsById.computeIfAbsent(blockId, MutableItemInfo::new);
                        info.placedInWorld = true;
                        info.placedEvidenceId = ev.evidenceId();
                    }
                }
            }
        }
    }

    private static void extractPublicProgression(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            InformationVisibilityPolicy visibilityPolicy,
            List<String> summariesOut,
            List<String> evidenceIdsOut) {
        boolean addedFromEntries = false;
        Object entriesObj = data.get("entries");
        if (entriesObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (!(entry instanceof Map<?, ?> em)) {
                    continue;
                }
                String vis = readStringAny(em, "visibility").toUpperCase(Locale.ROOT);
                if ("HIDDEN".equals(vis) || "SECRET".equals(vis)) {
                    continue;
                }
                if (Boolean.TRUE.equals(readBooleanAny(em, "completed"))) {
                    continue;
                }
                String title = readStringAny(em, "title");
                String summary = readStringAny(em, "summary");
                List<String> reqs = readStringList(em.get("visible_requirements"));
                StringBuilder sb = new StringBuilder();
                if (!title.isEmpty()) {
                    sb.append(title);
                }
                if (!summary.isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append("：");
                    }
                    sb.append(summary);
                }
                if (!reqs.isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append("（前置：");
                    } else {
                        sb.append("前置：");
                    }
                    sb.append(String.join("、", reqs));
                    if (!title.isEmpty() || !summary.isEmpty()) {
                        sb.append("）");
                    }
                }
                if (!sb.isEmpty()) {
                    summariesOut.add(sb.toString());
                    if (!ev.evidenceId().isEmpty() && !evidenceIdsOut.contains(ev.evidenceId())) {
                        evidenceIdsOut.add(ev.evidenceId());
                    }
                    addedFromEntries = true;
                }
            }
        }
        if (!addedFromEntries && !ev.summary().isEmpty()) {
            summariesOut.add(ev.summary());
            if (!ev.evidenceId().isEmpty() && !evidenceIdsOut.contains(ev.evidenceId())) {
                evidenceIdsOut.add(ev.evidenceId());
            }
        }
    }

    private static void extractRecipesFromEvidence(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            List<ParsedRecipe> parsedRecipes,
            Set<String> removedRecipes,
            Map<String, Set<String>> tagMembers,
            FacilitySignals facilities) {
        if (data.isEmpty()) {
            return;
        }

        // Tag membership map if supplied by live builder
        Object tagObj = data.get("tag_members");
        if (tagObj instanceof Map<?, ?> tm) {
            for (Map.Entry<?, ?> e : tm.entrySet()) {
                if (e.getKey() != null && e.getValue() instanceof Collection<?> members) {
                    String tagKey = normalizeTag(String.valueOf(e.getKey()));
                    Set<String> set = new TreeSet<>();
                    for (Object m : members) {
                        String id = normalizeItemId(String.valueOf(m));
                        if (!id.isEmpty()) {
                            set.add(id);
                        }
                    }
                    tagMembers.put(tagKey, Collections.unmodifiableSet(set));
                }
            }
        }

        // Removed recipes list
        Object removedObj = data.containsKey("removed_recipes")
                ? data.get("removed_recipes")
                : data.get("datapack_removed_recipes");
        if (removedObj instanceof Collection<?> col) {
            for (Object r : col) {
                String id = extractIdString(r);
                if (!id.isEmpty()) {
                    removedRecipes.add(id);
                }
            }
        }
        if (Boolean.TRUE.equals(readBoolean(data, "recipe_removed"))
                || "REMOVED".equalsIgnoreCase(readString(data, "recipe_status"))) {
            String rid = normalizeItemId(readString(data, "recipe_id"));
            String outId = normalizeItemId(readString(data, "output_item_id"));
            if (!rid.isEmpty()) {
                removedRecipes.add(rid);
            }
            if (!outId.isEmpty()) {
                removedRecipes.add(outId);
            }
        }

        // Direct recipes arrays ("recipes", "active_recipes", "usages")
        for (String listKey : List.of("recipes", "active_recipes", "usages")) {
            Object recipesArr = data.get(listKey);
            if (recipesArr instanceof Collection<?> col) {
                for (Object entry : col) {
                    if (entry instanceof Map<?, ?> m) {
                        ParsedRecipe parsed = parseSingleRecipeMap(ev, m, "");
                        if (parsed != null) {
                            if (parsed.removed()) {
                                removedRecipes.add(parsed.recipeId());
                                if (!parsed.outputItemId().isEmpty()) {
                                    removedRecipes.add(parsed.outputItemId());
                                }
                            } else {
                                parsedRecipes.add(parsed);
                            }
                        }
                    }
                }
            }
        }

        // Top-level single recipe object (including probabilistic/partial machine recipe shape)
        if ((data.containsKey("recipe_id") || data.containsKey("recipe_type"))
                && (data.containsKey("inputs") || data.containsKey("ingredients")
                || data.containsKey("input_item") || data.containsKey("input_items")
                || data.containsKey("output") || data.containsKey("output_item_id")
                || data.containsKey("potential_outputs"))) {
            ParsedRecipe parsed = parseSingleRecipeMap(ev, data, "");
            if (parsed != null) {
                if (parsed.removed()) {
                    removedRecipes.add(parsed.recipeId());
                } else {
                    parsedRecipes.add(parsed);
                }
            }
        }

        // Named nested recipe maps (e.g., farmersdelight_beef_stew_recipe, shield_override_recipe)
        List<String> sortedDataKeys = new ArrayList<>(data.keySet());
        Collections.sort(sortedDataKeys);
        for (String key : sortedDataKeys) {
            if ("recipes".equals(key) || "active_recipes".equals(key) || "usages".equals(key)
                    || "tag_members".equals(key) || "modded_machine_mechanics".equals(key)) {
                continue;
            }
            Object nestedValue = data.get(key);
            if (nestedValue instanceof Map<?, ?> nested
                    && (nested.containsKey("recipe_id")
                    || nested.containsKey("inputs")
                    || nested.containsKey("ingredients")
                    || nested.containsKey("input_item")
                    || nested.containsKey("output")
                    || nested.containsKey("output_item_id")
                    || nested.containsKey("potential_outputs"))) {
                ParsedRecipe parsed = parseSingleRecipeMap(ev, nested, key);
                if (parsed != null) {
                    if (parsed.removed()) {
                        removedRecipes.add(parsed.recipeId());
                        if (!parsed.outputItemId().isEmpty()) {
                            removedRecipes.add(parsed.outputItemId());
                        }
                    } else {
                        parsedRecipes.add(parsed);
                    }
                }
            }
        }

        // Check machine mechanics notes (e.g. create_pressing_mechanics, modded_machine_mechanics)
        if (data.containsKey("create_pressing_mechanics")) {
            facilities.documentedMachineMechanics.put("create:pressing", readStringList(data.get("create_pressing_mechanics")));
        }
        Object modMech = data.get("modded_machine_mechanics");
        if (modMech instanceof Map<?, ?> mm) {
            Map<String, List<String>> sortedMechanics = new TreeMap<>();
            for (Map.Entry<?, ?> e : mm.entrySet()) {
                if (e.getKey() != null) {
                    sortedMechanics.put(
                            String.valueOf(e.getKey()).trim().toLowerCase(Locale.ROOT),
                            readStringList(e.getValue()));
                }
            }
            facilities.documentedMachineMechanics.putAll(sortedMechanics);
        }
    }

    private static ParsedRecipe parseSingleRecipeMap(
            PlanningEvidenceItem ev, Map<?, ?> map, String contextKey) {
        String recipeId = normalizeItemId(readStringAny(map, "recipe_id"));
        String recipeType = normalizeItemId(readStringAny(map, "recipe_type"));
        boolean removed = Boolean.TRUE.equals(readBooleanAny(map, "removed"))
                || Boolean.TRUE.equals(readBooleanAny(map, "disabled"))
                || "REMOVED".equalsIgnoreCase(readStringAny(map, "status"));

        String outputItemId = normalizeItemId(readStringAny(map, "output_item_id"));
        if (outputItemId.isEmpty()) {
            outputItemId = normalizeItemId(readStringAny(map, "output_item"));
        }
        if (outputItemId.isEmpty()) {
            outputItemId = normalizeItemId(readStringAny(map, "target_item"));
        }
        if (outputItemId.isEmpty()) {
            outputItemId = normalizeItemId(readStringAny(map, "result_item_id"));
        }
        String outputDisplay = readStringAny(map, "output_display_name");
        int outputCount = readIntAny(map, "output_count", 1);

        Object outputObj = map.containsKey("output") ? map.get("output") : map.get("result");
        if (outputObj instanceof Map<?, ?> om) {
            if (outputItemId.isEmpty()) {
                outputItemId = normalizeItemId(readStringAny(om, "item_id"));
            }
            if (outputDisplay.isEmpty()) {
                outputDisplay = readStringAny(om, "display_name");
            }
            outputCount = readIntAny(om, "count", outputCount);
        } else if (outputObj instanceof String s && outputItemId.isEmpty()) {
            outputItemId = normalizeItemId(s);
        }
        boolean hasProbabilisticOutputs = false;
        for (String outListKey : List.of("outputs", "potential_outputs")) {
            Object outputsObj = map.get(outListKey);
            if (outputsObj instanceof Collection<?> col && !col.isEmpty()) {
                if ("potential_outputs".equals(outListKey)) {
                    hasProbabilisticOutputs = true;
                }
                if (outputItemId.isEmpty()) {
                    for (Object o : col) {
                        if (o instanceof Map<?, ?> om) {
                            String oid = normalizeItemId(readStringAny(om, "item_id"));
                            if (!oid.isEmpty()) {
                                outputItemId = oid;
                                if (outputDisplay.isEmpty()) {
                                    outputDisplay = readStringAny(om, "display_name");
                                }
                                outputCount = readIntAny(om, "count", 1);
                                break;
                            }
                        } else if (o instanceof String s) {
                            String oid = normalizeItemId(s);
                            if (!oid.isEmpty()) {
                                outputItemId = oid;
                                break;
                            }
                        }
                    }
                }
            }
        }

        List<ParsedIngredient> ingredients = new ArrayList<>();
        Object ingObj = map.containsKey("inputs") ? map.get("inputs") : map.get("ingredients");
        if (ingObj instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof Map<?, ?> im) {
                    ParsedIngredient ing = parseIngredientMap(im);
                    if (ing != null) {
                        ingredients.add(ing);
                    }
                } else if (item instanceof String s) {
                    ParsedIngredient ing = parseIngredientString(s);
                    if (ing != null) {
                        ingredients.add(ing);
                    }
                }
            }
        }
        Object singleInputObj = map.get("input_item");
        if (singleInputObj instanceof Map<?, ?> im) {
            ParsedIngredient ing = parseIngredientMap(im);
            if (ing != null) {
                ingredients.add(ing);
            }
        } else if (singleInputObj instanceof String s) {
            ParsedIngredient ing = parseIngredientString(s);
            if (ing != null) {
                ingredients.add(ing);
            }
        }
        Object inputItemsObj = map.get("input_items");
        if (inputItemsObj instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof Map<?, ?> im) {
                    ParsedIngredient ing = parseIngredientMap(im);
                    if (ing != null) {
                        ingredients.add(ing);
                    }
                } else if (item instanceof String s) {
                    ParsedIngredient ing = parseIngredientString(s);
                    if (ing != null) {
                        ingredients.add(ing);
                    }
                }
            }
        }
        Object containerInput = map.get("container_input");
        if (containerInput instanceof Map<?, ?> cm) {
            ParsedIngredient ing = parseIngredientMap(cm);
            if (ing != null) {
                ingredients.add(ing);
            }
        }

        Object overridesRaw = map.get("overrides_vanilla");
        String overridesVanillaStr = (overridesRaw instanceof String s
                && !s.isBlank()
                && !"true".equalsIgnoreCase(s.trim())
                && !"false".equalsIgnoreCase(s.trim()))
                ? normalizeItemId(s)
                : "";
        boolean overridesVanilla = Boolean.TRUE.equals(readBooleanAny(map, "overrides_vanilla"))
                || !overridesVanillaStr.isEmpty();

        if (recipeId.isEmpty() && outputItemId.isEmpty() && ingredients.isEmpty()) {
            return null;
        }
        if (outputItemId.isEmpty() && !ingredients.isEmpty()) {
            outputItemId = inferFallbackOutputItemId(overridesVanillaStr, recipeId, contextKey);
        }
        if (recipeId.isEmpty()) {
            recipeId = !outputItemId.isEmpty()
                    ? outputItemId
                    : (recipeType + ":" + ingredients.get(0).itemId());
        }

        List<String> unsupportedMechanics = readStringList(map.get("unsupported_mechanics"));
        String heatReq = readStringAny(map, "heat_requirement").toUpperCase(Locale.ROOT);
        List<String> knownRequirements = new ArrayList<>(readStringList(map.get("known_requirements")));
        List<String> unknownRequirements = new ArrayList<>(readStringList(map.get("unknown_requirements")));
        Object procMetaObj = map.get("process_metadata");
        if (procMetaObj instanceof Map<?, ?> pm) {
            if (heatReq.isEmpty()) {
                heatReq = readStringAny(pm, "heat_requirement").toUpperCase(Locale.ROOT);
            }
            for (String k : readStringList(pm.get("known_requirements"))) {
                if (!knownRequirements.contains(k)) {
                    knownRequirements.add(k);
                }
            }
            for (String u : readStringList(pm.get("unknown_requirements"))) {
                if (!unknownRequirements.contains(u)) {
                    unknownRequirements.add(u);
                }
            }
        }
        boolean datapackModified = overridesVanilla
                || Boolean.TRUE.equals(readBooleanAny(map, "datapack_modified"))
                || Boolean.TRUE.equals(readBooleanAny(map, "datapack_modified_or_added"));

        String supportRaw = readStringAny(map, "support_level").toUpperCase(Locale.ROOT);
        RecipeSupportLevel supportLevel;
        if ("SUPPORTED".equals(supportRaw)) {
            supportLevel = RecipeSupportLevel.SUPPORTED;
        } else if ("PARTIAL".equals(supportRaw)) {
            supportLevel = RecipeSupportLevel.PARTIAL;
        } else if ("UNSUPPORTED".equals(supportRaw)) {
            supportLevel = RecipeSupportLevel.UNSUPPORTED;
        } else if (isModdedMachineRecipeType(recipeType) || !unsupportedMechanics.isEmpty() || hasProbabilisticOutputs) {
            supportLevel = RecipeSupportLevel.PARTIAL;
        } else {
            supportLevel = RecipeSupportLevel.SUPPORTED;
        }

        boolean industrialMachineType = isIndustrialMachineRecipeType(
                recipeType, unsupportedMechanics, knownRequirements, unknownRequirements);
        boolean nonVanillaCustomType = isModdedMachineRecipeType(recipeType) && !industrialMachineType
                && !"farmersdelight:cooking".equals(recipeType);
        boolean requiresMachine = industrialMachineType
                || "farmersdelight:cooking".equals(recipeType);
        if (nonVanillaCustomType && supportLevel == RecipeSupportLevel.SUPPORTED
                && (supportRaw.isEmpty() || !unknownRequirements.isEmpty())) {
            supportLevel = RecipeSupportLevel.PARTIAL;
        }
        boolean requiresPowerOrHeat = (!heatReq.isEmpty() && !"NONE".equals(heatReq))
                || unsupportedMechanics.stream().anyMatch(m -> {
            String low = m.toLowerCase(Locale.ROOT);
            return low.contains("heat") || low.contains("energy") || low.contains("kinetic")
                    || low.contains("power") || low.contains("su") || low.contains("fe");
        })
                || knownRequirements.stream().anyMatch(m -> {
            String low = m.toLowerCase(Locale.ROOT);
            return low.contains("rpm") || low.contains("su") || low.contains("fe/t")
                    || low.contains("j/t") || low.contains("heat:") || low.contains("burner");
        })
                || unknownRequirements.stream().anyMatch(m -> {
            String low = m.toLowerCase(Locale.ROOT);
            return low.contains("kinetic") || low.contains("fe_energy") || low.contains("blaze_burner")
                    || low.contains("heat") || low.contains("separator_energy");
        })
                || recipeType.startsWith("create:")
                || recipeType.startsWith("mekanism:")
                || recipeType.equals("farmersdelight:cooking");

        if (requiresMachine && supportLevel == RecipeSupportLevel.SUPPORTED) {
            supportLevel = RecipeSupportLevel.PARTIAL;
        }

        return new ParsedRecipe(
                recipeId,
                recipeType.isEmpty() ? "minecraft:crafting" : recipeType,
                outputItemId,
                outputDisplay,
                Math.max(1, outputCount),
                List.copyOf(ingredients),
                supportLevel,
                overridesVanilla,
                datapackModified,
                removed,
                requiresMachine,
                requiresPowerOrHeat,
                heatReq,
                List.copyOf(unsupportedMechanics),
                List.copyOf(knownRequirements),
                List.copyOf(unknownRequirements),
                ev.evidenceId());
    }

    private static ParsedIngredient parseIngredientMap(Map<?, ?> im) {
        String itemId = normalizeItemId(readStringAny(im, "item_id"));
        String tag = normalizeTag(readStringAny(im, "tag"));
        if (tag.isEmpty()) {
            tag = normalizeTag(readStringAny(im, "tag_id"));
        }
        int count = Math.max(1, readIntAny(im, "count", 1));
        String kind = readStringAny(im, "kind").toUpperCase(Locale.ROOT);
        String role = readStringAny(im, "ingredient_role").toUpperCase(Locale.ROOT);
        boolean fluidOrChem = "FLUID".equals(kind) || "CHEMICAL".equals(kind);
        boolean toolOrCatalyst = "TOOL".equals(role) || "CATALYST".equals(role);
        boolean singleUse = Boolean.TRUE.equals(readBooleanAny(im, "single_use"))
                || isSingleUseHint(itemId, im);
        if (itemId.isEmpty() && tag.isEmpty() && !fluidOrChem) {
            return null;
        }
        return new ParsedIngredient(itemId, tag, count, !toolOrCatalyst && !fluidOrChem, fluidOrChem, toolOrCatalyst, singleUse);
    }

    private static ParsedIngredient parseIngredientString(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("#")) {
            String tag = normalizeTag(trimmed);
            return tag.isEmpty() ? null : new ParsedIngredient("", tag, 1, true, false, false, false);
        }
        String itemId = normalizeItemId(trimmed);
        return itemId.isEmpty() ? null : new ParsedIngredient(itemId, "", 1, true, false, false, false);
    }

    private static String inferFallbackOutputItemId(
            String overridesVanillaStr, String recipeId, String contextKey) {
        if (overridesVanillaStr != null && overridesVanillaStr.contains(":")) {
            return overridesVanillaStr;
        }
        String combined = ((overridesVanillaStr == null ? "" : overridesVanillaStr) + " "
                + (recipeId == null ? "" : recipeId) + " "
                + (contextKey == null ? "" : contextKey))
                .toLowerCase(Locale.ROOT);
        if (combined.contains("shield")) {
            return "minecraft:shield";
        }
        if (combined.contains("iron_chestplate")) {
            return "minecraft:iron_chestplate";
        }
        if (combined.contains("iron_pickaxe")) {
            return "minecraft:iron_pickaxe";
        }
        if (combined.contains("iron_sword")) {
            return "minecraft:iron_sword";
        }
        if (combined.contains("beef_stew")) {
            return "farmersdelight:beef_stew";
        }
        if (recipeId != null && !recipeId.isBlank()) {
            String stripped = recipeId.replaceAll("_(override|recipe|custom|craft)$", "");
            return stripped.isEmpty() ? recipeId : stripped;
        }
        if (contextKey != null && !contextKey.isBlank()) {
            String cleaned = contextKey.toLowerCase(Locale.ROOT)
                    .replaceAll("_(override|recipe|custom|craft)$", "")
                    .replaceAll("[^a-z0-9_]+", "_");
            return cleaned.isEmpty() ? "" : "minecraft:" + cleaned;
        }
        return "";
    }

    private static List<InventoryAccountingRow> sanitizeInventoryAccounting(
            PlanningSnapshotInput input,
            Map<String, MutableItemInfo> itemsById,
            FacilitySignals facilities,
            List<String> guardNotes,
            Set<String> uncertainties) {
        List<InventoryAccountingRow> result = new ArrayList<>();
        boolean openVerified = input.hasOpenVerifiedContainer();

        if (!input.inventoryAccounting().isEmpty()) {
            for (InventoryAccountingRow raw : input.inventoryAccounting()) {
                if (raw == null || raw.itemId().isEmpty()) {
                    continue;
                }
                Integer carried = input.carriedStatus() == EvidenceStatus.UNKNOWN ? null : raw.countedCarried();
                Integer accessible = openVerified ? raw.countedAccessible() : null;
                if (!openVerified && raw.countedAccessible() != null) {
                    guardNotes.add("clamped_counted_accessible_null_no_open_container");
                }
                Integer historical = raw.countedHistorical();
                boolean unknown = raw.treatedAsUnknown() || carried == null || !raw.unknownReasons().isEmpty();
                result.add(new InventoryAccountingRow(
                        raw.itemId(),
                        raw.componentSignature(),
                        carried,
                        accessible,
                        historical,
                        unknown,
                        raw.unknownReasons()));
            }
            return result;
        }

        // Derive from extracted items when caller didn't pre-supply rows
        List<String> globalUnknowns = new ArrayList<>();
        if (facilities.hasUnopenedLoot) {
            globalUnknowns.add("unopened_loot_container_restricted");
        }
        if (facilities.hasUnloadedChunk) {
            globalUnknowns.add("chunk_unloaded");
        }
        if (facilities.hasUnsupportedNetworkStorage) {
            globalUnknowns.add("unsupported_network_storage");
        }
        if (input.carriedStatus() != EvidenceStatus.VERIFIED_CURRENT) {
            globalUnknowns.add("carried_inventory_unknown");
        }

        for (MutableItemInfo info : itemsById.values()) {
            Integer carried = input.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT
                    ? (info.carriedCount == null ? 0 : info.carriedCount)
                    : info.carriedCount;
            Integer accessible = openVerified ? (info.accessibleCount == null ? 0 : info.accessibleCount) : null;
            Integer historical = info.historicalCount == null ? 0 : info.historicalCount;
            boolean unknown = carried == null || info.hasUnknownSources || !globalUnknowns.isEmpty();
            result.add(new InventoryAccountingRow(
                    info.itemId,
                    "plain",
                    carried,
                    accessible,
                    historical,
                    unknown,
                    List.copyOf(globalUnknowns)));
        }
        return result;
    }

    private static void ensureHonestUncertainties(
            List<PlanningEvidenceItem> activeVisible,
            List<InventoryAccountingRow> accounting,
            FacilitySignals facilities,
            Set<String> uncertainties) {
        if (facilities.hasRequiresVerificationStats) {
            uncertainties.add("部分装备或饰品的具体数值加成需佩戴后实测确认。");
        }
        if (Boolean.FALSE.equals(facilities.powerNetworkObserved)) {
            uncertainties.add("当前周边未观测到可用的电力网络（FE）或能量线缆，通电类机器尚未就绪。");
        }
        if (Boolean.FALSE.equals(facilities.kineticSourceObserved)) {
            uncertainties.add("当前周边未观测到水车、手摇曲柄或传动轴等旋转应力源，机械动力机器无法直接运行。");
        }
        if (!uncertainties.isEmpty()) {
            return;
        }
        boolean anyNonCurrent = false;
        for (PlanningEvidenceItem ev : activeVisible) {
            if (ev.status() == EvidenceStatus.UNKNOWN
                    || ev.status() == EvidenceStatus.INCOMPLETE
                    || ev.status() == EvidenceStatus.HISTORICAL_OBSERVATION) {
                anyNonCurrent = true;
                break;
            }
        }
        if (!anyNonCurrent) {
            for (InventoryAccountingRow row : accounting) {
                if (row.treatedAsUnknown() || !row.unknownReasons().isEmpty()) {
                    anyNonCurrent = true;
                    break;
                }
            }
        }
        if (anyNonCurrent) {
            uncertainties.add("部分容器或配方信息并非实时完整核验状态，未知项不会按 0 处理，执行前建议先实地核对。");
        }
    }

    static boolean isModdedMachineRecipeType(String recipeType) {
        if (recipeType == null || recipeType.isBlank()) {
            return false;
        }
        String low = recipeType.toLowerCase(Locale.ROOT);
        if (low.startsWith("minecraft:")) {
            return false;
        }
        return low.contains(":")
                && !low.endsWith(":crafting")
                && !low.endsWith(":crafting_shaped")
                && !low.endsWith(":crafting_shapeless");
    }

    static boolean isIndustrialMachineRecipeType(
            String recipeType,
            List<String> unsupportedMechanics,
            List<String> knownRequirements,
            List<String> unknownRequirements) {
        boolean looksMagicOrFarm = false;
        if (recipeType != null && !recipeType.isBlank()) {
            String low = recipeType.toLowerCase(Locale.ROOT);
            if (low.startsWith("create:")
                    || low.startsWith("mekanism:")
                    || low.startsWith("thermal:")
                    || low.startsWith("immersiveengineering:")
                    || low.startsWith("industrialforegoing:")
                    || low.startsWith("ae2:")
                    || low.startsWith("gtceu:")
                    || low.startsWith("modern_industrialization:")
                    || low.startsWith("enderio:")
                    || low.startsWith("pneumaticcraft:")
                    || low.startsWith("oritech:")) {
                return true;
            }
            if (low.contains(":") && !low.startsWith("minecraft:") && !low.startsWith("farmersdelight:")) {
                int colon = low.indexOf(':');
                String path = low.substring(colon + 1);
                looksMagicOrFarm = PlanningIntentClassifier.containsAny(
                        low, "magic", "arcane", "mana", "ritual", "altar", "spell", "rune", "enchant",
                        "astral", "eldritch", "botan", "farm", "crop", "herb", "tea", "brew", "cook",
                        "bake", "ferment", "compost", "kitchen", "bakery");
                if (!looksMagicOrFarm && PlanningIntentClassifier.containsAny(
                        path,
                        "pressing", "milling", "crushing", "mixing", "splashing", "compacting", "deploying",
                        "sawing", "enriching", "metallurgic", "pulveriz", "centrifuge", "compressor",
                        "extruder", "separator", "smelter", "alloy", "machin", "industrial", "factory")) {
                    return true;
                }
            }
        }
        for (List<String> list : List.of(
                unsupportedMechanics == null ? List.<String>of() : unsupportedMechanics,
                knownRequirements == null ? List.<String>of() : knownRequirements,
                unknownRequirements == null ? List.<String>of() : unknownRequirements)) {
            for (String token : list) {
                if (token == null) {
                    continue;
                }
                String low = token.toLowerCase(Locale.ROOT);
                // Ignore generic LocalModpackKnowledgeService fallback marker "machine_specific_mechanics:<type>"
                // which is attached to ALL custom modded recipe types (including magic/ritual/farming).
                if (low.startsWith("machine_specific_mechanics:")) {
                    continue;
                }
                if (PlanningIntentClassifier.containsAny(
                        low, "kinetic", "rpm", "fe_energy", "fe/t", "j/t", "blaze_burner",
                        "side_config", "separator_energy", "su_not_verified", "industrial_machine",
                        "rotational_power", "power_network")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void extractExplorationObservations(
            PlanningEvidenceItem ev,
            Map<String, Object> data,
            List<ObservedExplorationFact> out,
            Set<String> uncertainties) {
        Object obsListObj = data.get("observations");
        boolean anyExtracted = false;
        if (obsListObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    ObservedExplorationFact fact = parseObservationMap(ev.evidenceId(), m);
                    if (fact != null) {
                        out.add(fact);
                        anyExtracted = true;
                        if ("COMPLETED_UNKNOWN".equalsIgnoreCase(fact.encounterState())) {
                            uncertainties.add("已发现的遗迹或结构（" + fact.label() + "）尚未确认是否探索完毕，内部未开战利品与精确坐标保持未知。");
                        }
                    }
                }
            }
        }
        if (!anyExtracted && data.containsKey("registry_id")) {
            ObservedExplorationFact fact = parseObservationMap(ev.evidenceId(), data);
            if (fact != null) {
                out.add(fact);
                if ("COMPLETED_UNKNOWN".equalsIgnoreCase(fact.encounterState())) {
                    uncertainties.add("已发现的遗迹或结构（" + fact.label() + "）尚未确认是否探索完毕，内部未开战利品与精确坐标保持未知。");
                }
            }
        }
    }

    private static ObservedExplorationFact parseObservationMap(String evidenceId, Map<?, ?> m) {
        String vis = readStringAny(m, "visibility").toUpperCase(Locale.ROOT);
        if ("HIDDEN".equals(vis) || "SECRET".equals(vis)) {
            return null;
        }
        String registryId = normalizeItemId(readStringAny(m, "registry_id"));
        if (registryId.isEmpty()) {
            return null;
        }
        String kind = readStringAny(m, "kind").toUpperCase(Locale.ROOT);
        if (kind.isEmpty()) {
            kind = "LANDMARK_OBSERVED";
        }
        String displayName = readStringAny(m, "display_name");
        String modId = normalizeItemId(readStringAny(m, "mod_id"));
        if (modId.isEmpty() && registryId.contains(":")) {
            modId = registryId.substring(0, registryId.indexOf(':'));
        }
        String dimension = normalizeItemId(readStringAny(m, "dimension"));
        String biomeId = normalizeItemId(readStringAny(m, "biome_id"));
        String encounterState = readStringAny(m, "encounter_state").toUpperCase(Locale.ROOT);
        if (encounterState.isEmpty()) {
            encounterState = "OBSERVED";
        }
        String note = readStringAny(m, "note");
        return new ObservedExplorationFact(
                kind, registryId, displayName, modId, dimension, biomeId, encounterState, note, evidenceId);
    }

    private static void extractPerceivedObjects(
            PlanningEvidenceItem ev, Map<String, Object> data, List<PerceivedObjectFact> out) {
        Object listObj = data.get("objects");
        boolean anyExtracted = false;
        if (listObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    PerceivedObjectFact fact = parsePerceivedObjectMap(ev.evidenceId(), m);
                    if (fact != null) {
                        out.add(fact);
                        anyExtracted = true;
                    }
                }
            }
        }
        if (!anyExtracted && data.containsKey("registry_id")) {
            PerceivedObjectFact fact = parsePerceivedObjectMap(ev.evidenceId(), data);
            if (fact != null) {
                out.add(fact);
            }
        }
    }

    private static PerceivedObjectFact parsePerceivedObjectMap(String evidenceId, Map<?, ?> m) {
        String registryId = normalizeItemId(readStringAny(m, "registry_id"));
        if (registryId.isEmpty()) {
            return null;
        }
        String objectKind = readStringAny(m, "object_kind").toUpperCase(Locale.ROOT);
        if (objectKind.isEmpty()) {
            objectKind = "ITEM";
        }
        String namespace = normalizeItemId(readStringAny(m, "namespace"));
        if (namespace.isEmpty() && registryId.contains(":")) {
            namespace = registryId.substring(0, registryId.indexOf(':'));
        }
        String displayName = readStringAny(m, "display_name");
        String modId = normalizeItemId(readStringAny(m, "mod_id"));
        String modName = readStringAny(m, "mod_name");
        String confidence = readStringAny(m, "ownership_confidence").toUpperCase(Locale.ROOT);
        List<String> tags = readStringList(m.get("tags"));
        List<String> unknownFields = readStringList(m.get("unknown_fields"));
        return new PerceivedObjectFact(
                objectKind, registryId, namespace, displayName, modId, modName, confidence, tags, unknownFields, evidenceId);
    }

    private static void extractInstalledMods(Map<String, Object> data, List<InstalledModFact> out) {
        Object modsObj = data.get("mods");
        if (modsObj instanceof Collection<?> col) {
            for (Object entry : col) {
                if (entry instanceof Map<?, ?> m) {
                    String modId = normalizeItemId(readStringAny(m, "mod_id"));
                    if (modId.isEmpty() || "minecraft".equals(modId)) {
                        continue;
                    }
                    String displayName = readStringAny(m, "display_name");
                    String version = readStringAny(m, "version");
                    List<String> namespaces = readStringList(m.get("namespaces"));
                    out.add(new InstalledModFact(modId, displayName, version, namespaces));
                }
            }
        }
    }

    private static void extractCrossModSynergy(
            PlanningEvidenceItem ev, Map<String, Object> data, List<CrossModSynergyFact> out) {
        String srcId = normalizeItemId(readStringAny(data, "source_item_id"));
        String recipeId = normalizeItemId(readStringAny(data, "recipe_id"));
        if (srcId.isEmpty() || recipeId.isEmpty()) {
            return;
        }
        out.add(new CrossModSynergyFact(
                readStringAny(data, "synergy_type"),
                normalizeItemId(readStringAny(data, "source_namespace")),
                normalizeItemId(readStringAny(data, "target_namespace")),
                srcId,
                readStringAny(data, "source_display_name"),
                readStringAny(data, "via_tag"),
                recipeId,
                normalizeItemId(readStringAny(data, "output_item_id")),
                readStringAny(data, "output_display_name"),
                Boolean.TRUE.equals(readBooleanAny(data, "pack_modified")),
                normalizeItemId(readStringAny(data, "related_observation_id")),
                ev.evidenceId()));
    }

    private static String deriveContainerLabel(PlanningEvidenceItem ev, Map<String, Object> data) {
        String label = readString(data, "label");
        if (!label.isEmpty()) {
            return label;
        }
        String sum = ev.summary();
        if (sum.contains("门口")) {
            return "门口箱子";
        }
        if (sum.contains("地窖")) {
            return "地窖箱子";
        }
        if (sum.contains("营地")) {
            return "营地储物箱";
        }
        if (sum.contains("家里")) {
            return "家里木箱";
        }
        return "先前打开过的箱子";
    }

    private static Integer addNullableMax(Integer a, Integer b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return Math.max(a, b);
    }

    static String normalizeItemId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    static String normalizeTag(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        return trimmed.startsWith("#") ? trimmed.substring(1) : trimmed;
    }

    private static String extractIdString(Object o) {
        if (o == null) {
            return "";
        }
        if (o instanceof Map<?, ?> m) {
            String id = normalizeItemId(readStringAny(m, "recipe_id"));
            if (id.isEmpty()) {
                id = normalizeItemId(readStringAny(m, "item_id"));
            }
            return id;
        }
        return normalizeItemId(String.valueOf(o));
    }

    private static String readString(Map<String, Object> map, String key) {
        Object val = map.get(key);
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static String readStringAny(Map<?, ?> map, String key) {
        Object val = map.get(key);
        return val == null ? "" : String.valueOf(val).trim();
    }

    private static Boolean readBoolean(Map<String, Object> map, String key) {
        return readBooleanAny(map, key);
    }

    private static Boolean readBooleanAny(Map<?, ?> map, String key) {
        Object val = map.get(key);
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s) {
            if ("true".equalsIgnoreCase(s.trim())) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(s.trim())) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private static int readIntAny(Map<?, ?> map, String key, int fallback) {
        Object val = map.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static List<String> readStringList(Object obj) {
        if (!(obj instanceof Collection<?> col) || col.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(col.size());
        for (Object item : col) {
            if (item != null && !String.valueOf(item).isBlank()) {
                out.add(String.valueOf(item).trim());
            }
        }
        return List.copyOf(out);
    }

    private static final class MutableItemInfo {
        final String itemId;
        String displayName = "";
        Integer carriedCount;
        Integer accessibleCount;
        Integer historicalCount;
        boolean hasUnknownSources;
        boolean movedFromUnreopenedChest;
        String historicalContainerHint = "";
        String carriedEvidenceId = "";
        String accessibleEvidenceId = "";
        String historicalEvidenceId = "";
        boolean placedInWorld;
        String placedEvidenceId = "";
        int damage;
        int maxDamage;
        boolean severelyDamaged;
        boolean singleUseConsumable;

        MutableItemInfo(String itemId) {
            this.itemId = itemId;
        }

        ItemInfo freeze() {
            return new ItemInfo(
                    itemId,
                    displayName.isEmpty() ? humanizeItemId(itemId) : displayName,
                    carriedCount,
                    accessibleCount,
                    historicalCount,
                    hasUnknownSources,
                    movedFromUnreopenedChest,
                    historicalContainerHint,
                    carriedEvidenceId,
                    accessibleEvidenceId,
                    historicalEvidenceId,
                    placedInWorld,
                    placedEvidenceId,
                    damage,
                    maxDamage,
                    severelyDamaged,
                    singleUseConsumable);
        }
    }

    static String humanizeItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return "未知物品";
        }
        String norm = itemId.toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "minecraft:iron_ingot" -> "铁锭";
            case "minecraft:copper_ingot" -> "铜锭";
            case "minecraft:raw_iron" -> "粗铁";
            case "minecraft:oak_planks" -> "橡木木板";
            case "minecraft:shield" -> "盾牌";
            case "minecraft:iron_chestplate" -> "铁胸甲";
            case "minecraft:iron_pickaxe" -> "铁镐";
            case "minecraft:bowl" -> "碗";
            case "minecraft:beef" -> "生牛肉";
            case "minecraft:carrot" -> "胡萝卜";
            case "minecraft:potato" -> "马铃薯";
            case "minecraft:coal" -> "煤炭";
            case "minecraft:redstone" -> "红石粉";
            case "minecraft:bread" -> "面包";
            case "farmersdelight:cooking_pot" -> "厨锅";
            case "farmersdelight:beef_stew" -> "炖牛肉";
            case "farmersdelight:iron_knife" -> "铁刀";
            case "farmersdelight:onion" -> "洋葱";
            case "artifacts:running_shoes" -> "疾跑鞋";
            case "artifacts:anglers_hat" -> "垂钓者之帽";
            case "create:mechanical_press" -> "动力辊压机";
            case "create:depot" -> "置物台";
            case "create:andesite_alloy" -> "安山合金";
            case "create:brass_hand" -> "黄铜手部零件";
            case "create:mechanical_mixer" -> "动力搅拌器";
            case "create:blaze_burner" -> "烈焰人燃烧室";
            case "mekanism:metallurgic_infuser" -> "冶金灌注机";
            case "mekanism:enrichment_chamber" -> "富集仓";
            case "mekanism:raw_osmium" -> "粗锇";
            default -> {
                int colon = norm.indexOf(':');
                String path = colon >= 0 ? norm.substring(colon + 1) : norm;
                yield path.replace('_', ' ');
            }
        };
    }

    private static final class FacilitySignals {
        Boolean powerNetworkObserved;
        Boolean kineticSourceObserved;
        Boolean heatSourceObserved;
        final Set<String> placedMachineIds = new LinkedHashSet<>();
        final Set<String> removedMachineIds = new LinkedHashSet<>();
        boolean anyMachineRemoved;
        final Set<String> curiosEmptySlots = new LinkedHashSet<>();
        final Set<String> equippedItemIds = new LinkedHashSet<>();
        final Map<String, List<String>> documentedMachineMechanics = new LinkedHashMap<>();
        boolean hasUnopenedLoot;
        boolean hasUnloadedChunk;
        boolean hasUnsupportedNetworkStorage;
        boolean hasHistoricalContainers;
        boolean hasStaleChestMoveWithoutReopen;
        boolean hasUntrustedConflict;
        boolean hasUntrustedText;
        boolean hasRequiresVerificationStats;
        boolean sideConfigOrFacingUnverified;

        FacilityState freeze() {
            return new FacilityState(
                    powerNetworkObserved,
                    kineticSourceObserved,
                    heatSourceObserved,
                    Collections.unmodifiableSet(new LinkedHashSet<>(placedMachineIds)),
                    Collections.unmodifiableSet(new LinkedHashSet<>(removedMachineIds)),
                    anyMachineRemoved,
                    Collections.unmodifiableSet(new LinkedHashSet<>(curiosEmptySlots)),
                    Collections.unmodifiableSet(new LinkedHashSet<>(equippedItemIds)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(documentedMachineMechanics)),
                    hasUnopenedLoot,
                    hasUnloadedChunk,
                    hasUnsupportedNetworkStorage,
                    hasHistoricalContainers,
                    hasStaleChestMoveWithoutReopen,
                    hasUntrustedConflict,
                    hasUntrustedText,
                    hasRequiresVerificationStats,
                    sideConfigOrFacingUnverified);
        }
    }

    record ItemInfo(
            String itemId,
            String displayName,
            Integer carriedCount,
            Integer accessibleCount,
            Integer historicalCount,
            boolean hasUnknownSources,
            boolean movedFromUnreopenedChest,
            String historicalContainerHint,
            String carriedEvidenceId,
            String accessibleEvidenceId,
            String historicalEvidenceId,
            boolean placedInWorld,
            String placedEvidenceId,
            int damage,
            int maxDamage,
            boolean severelyDamaged,
            boolean singleUseConsumable) {

        int confirmedNowOrZero(boolean hasOpenVerifiedContainer) {
            int c = carriedCount == null ? 0 : carriedCount;
            int a = (hasOpenVerifiedContainer && accessibleCount != null) ? accessibleCount : 0;
            return c + a;
        }

        int historicalOrZero() {
            return historicalCount == null ? 0 : historicalCount;
        }

        boolean isHeldNow(boolean hasOpenVerifiedContainer) {
            return confirmedNowOrZero(hasOpenVerifiedContainer) > 0;
        }

        boolean isOnlyHistorical(boolean hasOpenVerifiedContainer) {
            return !isHeldNow(hasOpenVerifiedContainer) && historicalOrZero() > 0;
        }

        List<String> evidenceIds() {
            List<String> ids = new ArrayList<>(4);
            if (!carriedEvidenceId.isEmpty()) {
                ids.add(carriedEvidenceId);
            }
            if (!accessibleEvidenceId.isEmpty()) {
                ids.add(accessibleEvidenceId);
            }
            if (!historicalEvidenceId.isEmpty()) {
                ids.add(historicalEvidenceId);
            }
            if (!placedEvidenceId.isEmpty()) {
                ids.add(placedEvidenceId);
            }
            return List.copyOf(ids);
        }
    }

    record ParsedIngredient(
            String itemId,
            String tag,
            int count,
            boolean isConsumable,
            boolean isFluidOrChemical,
            boolean isToolOrCatalyst,
            boolean singleUse) {}

    record ParsedRecipe(
            String recipeId,
            String recipeType,
            String outputItemId,
            String outputDisplayName,
            int outputCount,
            List<ParsedIngredient> ingredients,
            RecipeSupportLevel supportLevel,
            boolean overridesVanilla,
            boolean datapackModified,
            boolean removed,
            boolean requiresMachine,
            boolean requiresPowerOrHeat,
            String heatRequirement,
            List<String> unsupportedMechanics,
            List<String> knownRequirements,
            List<String> unknownRequirements,
            String evidenceId) {

        boolean hasUnverifiedRuntimeConditions() {
            for (String u : unknownRequirements) {
                String low = u.toLowerCase(Locale.ROOT);
                if (low.contains("unverified") || low.contains("not_verified")
                        || low.contains("unknown") || low.startsWith("next_check:")) {
                    return true;
                }
            }
            return false;
        }
    }

    record FacilityState(
            Boolean powerNetworkObserved,
            Boolean kineticSourceObserved,
            Boolean heatSourceObserved,
            Set<String> placedMachineIds,
            Set<String> removedMachineIds,
            boolean anyMachineRemoved,
            Set<String> curiosEmptySlots,
            Set<String> equippedItemIds,
            Map<String, List<String>> documentedMachineMechanics,
            boolean hasUnopenedLoot,
            boolean hasUnloadedChunk,
            boolean hasUnsupportedNetworkStorage,
            boolean hasHistoricalContainers,
            boolean hasStaleChestMoveWithoutReopen,
            boolean hasUntrustedConflict,
            boolean hasUntrustedText,
            boolean hasRequiresVerificationStats,
            boolean sideConfigOrFacingUnverified) {}

    record ObservedExplorationFact(
            String kind,
            String registryId,
            String displayName,
            String modId,
            String dimension,
            String biomeId,
            String encounterState,
            String note,
            String evidenceId) {

        String label() {
            return (displayName == null || displayName.isBlank())
                    ? humanizeItemId(registryId)
                    : displayName;
        }
    }

    record PerceivedObjectFact(
            String objectKind,
            String registryId,
            String namespace,
            String displayName,
            String modId,
            String modName,
            String ownershipConfidence,
            List<String> tags,
            List<String> unknownFields,
            String evidenceId) {

        String label() {
            return (displayName == null || displayName.isBlank())
                    ? humanizeItemId(registryId)
                    : displayName;
        }
    }

    record InstalledModFact(
            String modId,
            String displayName,
            String version,
            List<String> namespaces) {}

    record CrossModSynergyFact(
            String synergyType,
            String sourceNamespace,
            String targetNamespace,
            String sourceItemId,
            String sourceDisplayName,
            String viaTag,
            String recipeId,
            String outputItemId,
            String outputDisplayName,
            boolean packModified,
            String relatedObservationId,
            String evidenceId) {}

    record AnalyzedContext(
            List<PlanningEvidenceItem> activeVisibleEvidence,
            List<PlanningEvidenceItem> untrustedEvidence,
            List<InventoryAccountingRow> inventoryAccounting,
            Map<String, ItemInfo> itemsById,
            List<ParsedRecipe> recipes,
            Set<String> removedRecipes,
            Map<String, Set<String>> tagMembers,
            FacilityState facilityState,
            List<String> publicProgressionSummaries,
            List<String> publicProgressionEvidenceIds,
            List<ObservedExplorationFact> explorationObservations,
            List<PerceivedObjectFact> perceivedObjects,
            List<InstalledModFact> installedMods,
            List<CrossModSynergyFact> crossModSynergies,
            List<String> unknownUncertainties,
            List<String> guardNotes) {

        Set<String> validActiveEvidenceIdSet() {
            Set<String> ids = new LinkedHashSet<>();
            for (PlanningEvidenceItem item : activeVisibleEvidence) {
                if (!item.evidenceId().isEmpty()) {
                    ids.add(item.evidenceId());
                }
            }
            return Collections.unmodifiableSet(ids);
        }
    }
}
