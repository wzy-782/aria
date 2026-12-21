package com.aria.companion.providers;

import static com.aria.companion.providers.CloudTextSanitizer.sanitizeMultiline;
import static com.aria.companion.providers.CloudTextSanitizer.sanitizeSingleLine;

import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * Bounded JSON serializer for {@link PlanningTurnBundle} planning contexts within the configured
 * UTF-8 byte budget.
 */
final class PlanningContextSerializer {

    private static final int MAX_PLANNING_CONTEXT_BYTES = PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES;
    private static final Gson CONTEXT_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .serializeNulls()
            .create();

    private PlanningContextSerializer() {}

    static JsonObject serializeBoundedPlanningContext(PlanningTurnBundle planning) {
        return serializeBoundedPlanningContext(planning, Set.of());
    }

    static JsonObject serializeBoundedPlanningContext(
            PlanningTurnBundle planning, Set<String> nativeReplayedCallIds) {
        Set<String> replayed = nativeReplayedCallIds == null ? Set.of() : nativeReplayedCallIds;
        int byteCap = Math.min(MAX_PLANNING_CONTEXT_BYTES, planning.budget().maxContextBytes());
        JsonObject full = serializePlanningContext(planning, 0, replayed);
        if (utf8ByteLength(full) <= byteCap) {
            return full;
        }
        JsonObject compact = serializePlanningContext(planning, 1, replayed);
        compact.addProperty("budget_trimmed", true);
        if (utf8ByteLength(compact) <= byteCap) {
            return compact;
        }
        JsonObject minimal = serializePlanningContext(planning, 2, replayed);
        minimal.addProperty("budget_trimmed", true);
        if (utf8ByteLength(minimal) <= byteCap) {
            return minimal;
        }
        return trimPlanningContextToByteCap(minimal, byteCap);
    }

    private static JsonObject serializePlanningContext(
            PlanningTurnBundle planning, int tier, Set<String> nativeReplayedCallIds) {
        // tier 0 = full bounded, tier 1 = compact, tier 2 = minimal
        JsonObject root = new JsonObject();
        root.addProperty("open_ended_planning", true);
        root.addProperty("companion_id", planning.companionId());
        root.addProperty("planning_intent", sanitizeSingleLine(planning.planningIntent(), 64));
        root.addProperty("goal_action", planning.goalAction().wireValue());
        if (planning.planningRoundsExecuted() > 0) {
            root.addProperty("planning_rounds_executed", planning.planningRoundsExecuted());
        }
        if (planning.externalRetrievalsExecuted() > 0) {
            root.addProperty("external_retrievals_executed", planning.externalRetrievalsExecuted());
        }
        if (planning.persistedGoalId() != null) {
            root.addProperty("persisted_goal_id", sanitizeSingleLine(planning.persistedGoalId(), 96));
        }

        root.add("preferences", serializePreferences(planning.preferences(), tier));

        if (!planning.activeGoals().isEmpty()) {
            JsonArray goals = new JsonArray();
            int cap = tier == 0 ? 6 : (tier == 1 ? 3 : 2);
            for (int i = 0; i < Math.min(cap, planning.activeGoals().size()); i++) {
                goals.add(serializePersistedGoal(planning.activeGoals().get(i), tier));
            }
            root.add("active_goals", goals);
        }

        if (!planning.inventoryAccounting().isEmpty()) {
            JsonArray accounting = new JsonArray();
            int cap = tier == 0 ? 16 : (tier == 1 ? 8 : 5);
            for (int i = 0; i < Math.min(cap, planning.inventoryAccounting().size()); i++) {
                accounting.add(serializeInventoryAccountingRow(planning.inventoryAccounting().get(i), tier));
            }
            root.add("inventory_accounting", accounting);
        }

        if (!planning.proposedRoutes().isEmpty()) {
            JsonArray routes = new JsonArray();
            int cap = Math.min(PlanningTurnBundle.MAX_PROPOSED_ROUTES, planning.proposedRoutes().size());
            for (int i = 0; i < cap; i++) {
                routes.add(serializePlannedRoute(planning.proposedRoutes().get(i), tier));
            }
            root.add("proposed_routes", routes);
        }

        if (!planning.activeEvidence().isEmpty()) {
            JsonArray evidence = new JsonArray();
            int cap = tier == 0 ? PlanningTurnBundle.MAX_ACTIVE_EVIDENCE : (tier == 1 ? 12 : 6);
            for (int i = 0; i < Math.min(cap, planning.activeEvidence().size()); i++) {
                evidence.add(serializePlanningEvidenceSummary(planning.activeEvidence().get(i), tier));
            }
            root.add("active_evidence", evidence);
        }

        addStringArrayIfNonEmpty(
                root,
                "unknown_uncertainties",
                planning.unknownUncertaintiesStated(),
                tier == 0 ? 12 : 6,
                tier == 2 ? 80 : 120);

        if (!planning.externalDocuments().isEmpty()) {
            JsonArray docs = new JsonArray();
            int cap = tier == 0 ? 6 : 2;
            int docSize = planning.externalDocuments().size();
            for (int i = Math.max(0, docSize - cap); i < docSize; i++) {
                ExternalDocumentEvidence doc = planning.externalDocuments().get(i);
                JsonObject dObj = new JsonObject();
                dObj.addProperty("doc_id", sanitizeSingleLine(doc.docId(), 64));
                if (!doc.sourceName().isEmpty()) {
                    dObj.addProperty("source_name", sanitizeSingleLine(doc.sourceName(), 64));
                }
                if (!doc.sourceUrl().isEmpty()) {
                    dObj.addProperty("source_url", sanitizeSingleLine(doc.sourceUrl(), 180));
                }
                if (!doc.title().isEmpty()) {
                    dObj.addProperty("title", sanitizeSingleLine(doc.title(), 96));
                }
                if (!doc.modId().isEmpty()) {
                    dObj.addProperty("mod_id", sanitizeSingleLine(doc.modId(), 64));
                }
                if (!doc.modVersion().isEmpty()) {
                    dObj.addProperty("mod_version", sanitizeSingleLine(doc.modVersion(), 40));
                }
                if (!doc.minecraftVersion().isEmpty()) {
                    dObj.addProperty("minecraft_version", sanitizeSingleLine(doc.minecraftVersion(), 24));
                }
                dObj.addProperty("untrusted", true);
                if (doc.versionMismatchPossible()) {
                    dObj.addProperty("version_mismatch_possible", true);
                }
                int excerptCap = tier == 0 ? 1_200 : (tier == 1 ? 320 : 140);
                dObj.addProperty("excerpt", sanitizeMultiline(doc.excerpt(), excerptCap));
                docs.add(dObj);
            }
            root.add("external_documents", docs);
        }

        if (!planning.toolHistory().isEmpty()) {
            JsonArray hist = new JsonArray();
            int cap = tier == 0 ? 12 : (tier == 1 ? 6 : 3);
            int histSize = planning.toolHistory().size();
            for (int i = Math.max(0, histSize - cap); i < histSize; i++) {
                PlanningToolResult tr = planning.toolHistory().get(i);
                JsonObject tObj = new JsonObject();
                tObj.addProperty("call_id", sanitizeSingleLine(tr.callId(), 128));
                tObj.addProperty("tool_name", sanitizeSingleLine(tr.toolName(), 48));
                tObj.addProperty("success", tr.success());
                tObj.addProperty("status_code", sanitizeSingleLine(tr.statusCode(), 48));
                // Full 8,000-char payloads for native tool rounds travel in role:"tool" messages.
                if (nativeReplayedCallIds.contains(tr.callId())) {
                    tObj.addProperty("summary", sanitizeSingleLine(tr.summary(), tier == 0 ? 180 : 96));
                } else {
                    int summaryCap = tier == 0 ? 1_200 : (tier == 1 ? 240 : 96);
                    tObj.addProperty("summary", sanitizeMultiline(tr.effectiveContent(), summaryCap));
                }
                hist.add(tObj);
            }
            root.add("tool_history", hist);
        }

        if (!planning.immediateVerifiableStep().isEmpty()) {
            root.addProperty(
                    "immediate_verifiable_step",
                    sanitizeSingleLine(planning.immediateVerifiableStep(), tier == 2 ? 120 : 180));
        }
        return root;
    }

    private static JsonObject serializePreferences(PlayerPreferenceProfile prefs, int tier) {
        JsonObject obj = new JsonObject();
        obj.addProperty("companion_id", prefs.companionId());
        addNullableInt(obj, "time_limit_minutes", prefs.timeLimitMinutes());
        obj.addProperty("preference_provenance", sanitizeSingleLine(prefs.preferenceProvenance(), 32));
        addStringArrayIfNonEmpty(obj, "stated_preferences", prefs.statedPreferences(), tier == 2 ? 4 : 8, 96);
        if (!prefs.rejectedSuggestions().isEmpty()) {
            JsonArray rejected = new JsonArray();
            int cap = Math.min(prefs.rejectedSuggestions().size(), tier == 2 ? 3 : 8);
            for (int i = 0; i < cap; i++) {
                PlayerPreferenceProfile.RejectedSuggestionRecord rec = prefs.rejectedSuggestions().get(i);
                JsonObject rObj = new JsonObject();
                if (!rec.routeId().isEmpty()) {
                    rObj.addProperty("route_id", sanitizeSingleLine(rec.routeId(), 64));
                }
                if (!rec.suggestion().isEmpty()) {
                    rObj.addProperty("suggestion", sanitizeSingleLine(rec.suggestion(), 80));
                }
                if (tier < 2 && !rec.reason().isEmpty()) {
                    rObj.addProperty("reason", sanitizeSingleLine(rec.reason(), 80));
                }
                rejected.add(rObj);
            }
            obj.add("rejected_suggestions", rejected);
        }
        if (tier < 2 && !prefs.familiarity().isEmpty()) {
            JsonArray fam = new JsonArray();
            int cap = Math.min(prefs.familiarity().size(), 8);
            for (int i = 0; i < cap; i++) {
                PlayerPreferenceProfile.FamiliarityEntry entry = prefs.familiarity().get(i);
                JsonObject fObj = new JsonObject();
                fObj.addProperty("domain", sanitizeSingleLine(entry.domain(), 48));
                fObj.addProperty("level", sanitizeSingleLine(entry.level(), 24));
                fObj.addProperty("source", sanitizeSingleLine(entry.source(), 24));
                fam.add(fObj);
            }
            obj.add("familiarity", fam);
        }
        return obj;
    }

    private static JsonObject serializePersistedGoal(PersistedGoalRecord goal, int tier) {
        JsonObject obj = new JsonObject();
        obj.addProperty("goal_id", sanitizeSingleLine(goal.goalId(), 80));
        obj.addProperty("route_id", sanitizeSingleLine(goal.routeId(), 80));
        obj.addProperty("title", sanitizeSingleLine(goal.title(), 96));
        obj.addProperty("status", goal.status().wireValue());
        obj.addProperty("selected_by_player", goal.selectedByPlayer());
        if (tier < 2 && !goal.rationale().isEmpty()) {
            obj.addProperty("rationale", sanitizeSingleLine(goal.rationale(), 140));
        }
        if (!goal.nextStep().isEmpty()) {
            obj.addProperty("next_step", sanitizeSingleLine(goal.nextStep(), 120));
        }
        if (!goal.pauseReason().isEmpty()) {
            obj.addProperty("pause_reason", sanitizeSingleLine(goal.pauseReason(), 96));
        }
        addStringArrayIfNonEmpty(obj, "gaps", goal.gaps(), tier == 2 ? 3 : 6, 80);
        return obj;
    }

    private static JsonObject serializeInventoryAccountingRow(InventoryAccountingRow row, int tier) {
        JsonObject obj = new JsonObject();
        obj.addProperty("item_id", sanitizeSingleLine(row.itemId(), 100));
        if (tier < 2 || !"plain".equals(row.componentSignature())) {
            obj.addProperty("component_signature", sanitizeSingleLine(row.componentSignature(), 80));
        }
        addNullableInt(obj, "counted_carried", row.countedCarried());
        addNullableInt(obj, "counted_accessible", row.countedAccessible());
        addNullableInt(obj, "counted_historical", row.countedHistorical());
        obj.addProperty("treated_as_unknown", row.treatedAsUnknown());
        addStringArrayIfNonEmpty(obj, "unknown_reasons", row.unknownReasons(), 4, 80);
        return obj;
    }

    private static JsonObject serializePlannedRoute(PlannedRouteCandidate route, int tier) {
        JsonObject obj = new JsonObject();
        obj.addProperty("route_id", sanitizeSingleLine(route.routeId(), 80));
        obj.addProperty("display_ordinal", route.displayOrdinal());
        obj.addProperty("title", sanitizeSingleLine(route.title(), 96));
        obj.addProperty("orientation", sanitizeSingleLine(route.orientation(), 32));
        obj.addProperty("daily_gameplay_benefit", sanitizeSingleLine(route.dailyGameplayBenefit(), tier == 2 ? 96 : 180));
        obj.addProperty("investment_and_risk", sanitizeSingleLine(route.investmentAndRisk(), tier == 2 ? 80 : 140));
        addStringArrayIfNonEmpty(obj, "target_items_or_devices", route.targetItemsOrDevices(), tier == 2 ? 3 : 6, 80);
        addStringArrayIfNonEmpty(obj, "bypassed_steps", route.bypassedSteps(), tier == 2 ? 2 : 5, 96);
        addStringArrayIfNonEmpty(obj, "remaining_dependencies", route.remainingDependencies(), tier == 2 ? 3 : 6, 96);
        obj.addProperty(
                "immediate_verifiable_step",
                sanitizeSingleLine(route.immediateVerifiableStep(), tier == 2 ? 96 : 160));
        if (route.estimatedMinutes() != null) {
            obj.addProperty("estimated_minutes", route.estimatedMinutes());
        }
        obj.addProperty("feasible_now", route.feasibleNow());
        obj.add("feasibility", serializeFeasibility(route.feasibility()));
        addStringArrayIfNonEmpty(obj, "supporting_evidence_ids", route.supportingEvidenceIds(), 8, 64);
        if (tier == 0 && !route.teachingBreakdownZh().isEmpty()) {
            obj.addProperty("teaching_breakdown_zh", sanitizeSingleLine(route.teachingBreakdownZh(), 220));
        }
        return obj;
    }

    private static JsonObject serializeFeasibility(RouteFeasibilityState state) {
        JsonObject obj = new JsonObject();
        obj.addProperty("has_recipe", state.hasRecipe());
        obj.addProperty("recipe_support_level", state.recipeSupportLevel().name());
        obj.addProperty("materials_status", state.materialsStatus().name());
        obj.addProperty("machine_held_status", state.machineHeldStatus().name());
        obj.addProperty("machine_placed_status", state.machinePlacedStatus().name());
        obj.addProperty("power_available_status", state.powerAvailableStatus().name());
        obj.addProperty("ready_to_run_now_status", state.readyToRunNowStatus().name());
        obj.addProperty("requires_machine_or_facility", state.requiresMachineOrFacility());
        obj.addProperty("requires_power_or_heat", state.requiresPowerOrHeat());
        obj.addProperty("consumable_bypass_only_once", state.consumableBypassOnlyOnce());
        return obj;
    }

    private static JsonObject serializePlanningEvidenceSummary(PlanningEvidenceItem item, int tier) {
        JsonObject obj = new JsonObject();
        obj.addProperty("evidence_id", sanitizeSingleLine(item.evidenceId(), 64));
        obj.addProperty("kind", sanitizeSingleLine(item.kind(), 40));
        obj.addProperty("status", item.status().name());
        if (tier < 2) {
            if (item.observedAtMs() != null) {
                obj.addProperty("observed_at_ms", item.observedAtMs());
            } else {
                obj.add("observed_at_ms", JsonNull.INSTANCE);
            }
            if (item.freshnessMs() != null) {
                obj.addProperty("freshness_ms", item.freshnessMs());
            } else {
                obj.add("freshness_ms", JsonNull.INSTANCE);
            }
            if (!item.source().isEmpty()) {
                obj.addProperty("source", sanitizeSingleLine(item.source(), 64));
            }
        }
        obj.addProperty("summary", sanitizeMultiline(item.summary(), tier == 0 ? 480 : (tier == 1 ? 160 : 64)));
        obj.addProperty("untrusted", item.untrusted());
        if (!item.unknownReason().isEmpty()) {
            obj.addProperty("unknown_reason", sanitizeSingleLine(item.unknownReason(), 80));
        }
        return obj;
    }

    private static JsonObject trimPlanningContextToByteCap(JsonObject minimal, int byteCap) {
        String[] shrinkOrder = {
            "tool_history", "external_documents", "active_evidence", "inventory_accounting", "active_goals", "unknown_uncertainties"
        };
        for (String key : shrinkOrder) {
            while (utf8ByteLength(minimal) > byteCap && minimal.has(key) && minimal.get(key).isJsonArray()) {
                JsonArray arr = minimal.getAsJsonArray(key);
                if (arr.isEmpty()) {
                    minimal.remove(key);
                    break;
                }
                boolean dropOldest = "tool_history".equals(key) || "external_documents".equals(key);
                arr.remove(dropOldest ? 0 : arr.size() - 1);
            }
        }
        if (utf8ByteLength(minimal) > byteCap && minimal.has("proposed_routes")) {
            JsonArray routes = minimal.getAsJsonArray("proposed_routes");
            while (utf8ByteLength(minimal) > byteCap && routes.size() > 1) {
                routes.remove(routes.size() - 1);
            }
        }
        if (utf8ByteLength(minimal) > byteCap) {
            minimal.remove("preferences");
        }
        if (utf8ByteLength(minimal) > byteCap) {
            minimal.remove("proposed_routes");
        }
        return minimal;
    }

    private static int utf8ByteLength(JsonObject obj) {
        return CONTEXT_GSON.toJson(obj).getBytes(StandardCharsets.UTF_8).length;
    }

    private static void addNullableInt(JsonObject obj, String key, Integer value) {
        if (value == null) {
            obj.add(key, JsonNull.INSTANCE);
        } else {
            obj.addProperty(key, value);
        }
    }

    private static void addStringArrayIfNonEmpty(
            JsonObject obj, String key, List<String> values, int maxItems, int maxChars) {
        if (values == null || values.isEmpty()) {
            return;
        }
        JsonArray arr = new JsonArray();
        for (String v : values) {
            if (arr.size() >= maxItems) {
                break;
            }
            String clean = sanitizeSingleLine(v, maxChars);
            if (!clean.isEmpty()) {
                arr.add(clean);
            }
        }
        if (!arr.isEmpty()) {
            obj.add(key, arr);
        }
    }
}
