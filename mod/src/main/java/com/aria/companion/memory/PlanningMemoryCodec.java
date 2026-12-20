package com.aria.companion.memory;

import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.RouteOrigin;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Versioned JSON codec ({@code schema_version = 1}) for save- and player-isolated planning memory.
 *
 * <p>Persists ONLY explicit player preferences, confirmed persisted goals, and optional minimal
 * home coordinates ({@code dimension, x, y, z}). Ephemeral session proposals and chat transcripts
 * are NEVER serialized.
 */
final class PlanningMemoryCodec {
    static final int SCHEMA_VERSION = 1;
    static final long MAX_MEMORY_FILE_BYTES = 1_048_576L;

    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .create();

    private static final String FIELD_SCHEMA_VERSION = "schema_version";
    private static final String FIELD_SAVE_ID = "save_id";
    private static final String FIELD_PLAYER_UUID = "player_uuid";
    private static final String FIELD_COMPANION_ID = "companion_id";
    private static final String FIELD_UPDATED_AT_MS = "updated_at_ms";
    private static final String FIELD_PREFERENCES = "preferences";
    private static final String FIELD_PERSISTED_GOALS = "persisted_goals";
    private static final String FIELD_HOME = "home";

    private PlanningMemoryCodec() {}

    record DurableScopeData(
            PlayerPreferenceProfile preferences,
            List<PersistedGoalRecord> persistedGoals,
            PlanningMemoryPort.HomeCoordinate homeOrNull,
            long updatedAtMs) {

        DurableScopeData {
            preferences = preferences == null ? PlayerPreferenceProfile.empty("aria") : preferences;
            persistedGoals = persistedGoals == null ? List.of() : List.copyOf(persistedGoals);
            updatedAtMs = Math.max(0L, updatedAtMs);
        }

        static DurableScopeData empty() {
            return empty(PlanningCompanionId.ARIA.id());
        }

        static DurableScopeData empty(String companionId) {
            String normalized = PlanningCompanionId.fromId(companionId).id();
            return new DurableScopeData(PlayerPreferenceProfile.empty(normalized), List.of(), null, 0L);
        }
    }

    record DeserializeResult(DurableScopeData data, String legacyOwnerMismatch) {
        DeserializeResult {
            legacyOwnerMismatch = legacyOwnerMismatch == null ? "" : legacyOwnerMismatch.trim();
        }

        boolean hasLegacyOwnerMismatch() {
            return !legacyOwnerMismatch.isEmpty();
        }
    }

    static final class CorruptMemoryException extends Exception {
        CorruptMemoryException(String message) {
            super(message);
        }

        CorruptMemoryException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static String serialize(String saveId, String playerUuid, String companionId, DurableScopeData data) {
        String normalizedCompanion = PlanningCompanionId.fromId(companionId).id();
        JsonObject root = new JsonObject();
        root.addProperty(FIELD_SCHEMA_VERSION, SCHEMA_VERSION);
        root.addProperty(FIELD_SAVE_ID, saveId);
        root.addProperty(FIELD_PLAYER_UUID, playerUuid);
        root.addProperty(FIELD_COMPANION_ID, normalizedCompanion);
        root.addProperty(FIELD_UPDATED_AT_MS, data.updatedAtMs());
        root.add(FIELD_PREFERENCES, serializePreferences(data.preferences(), normalizedCompanion));
        root.add(FIELD_PERSISTED_GOALS, serializeGoals(data.persistedGoals()));
        if (data.homeOrNull() != null) {
            root.add(FIELD_HOME, serializeHome(data.homeOrNull()));
        } else {
            root.add(FIELD_HOME, JsonNull.INSTANCE);
        }
        return PRETTY_GSON.toJson(root) + "\n";
    }

    static DeserializeResult deserialize(
            String rawJson,
            String expectedSaveId,
            String expectedPlayerUuid,
            String expectedCompanionId) throws CorruptMemoryException {
        String normalizedExpectedCompanion = PlanningCompanionId.fromId(expectedCompanionId).id();
        if (rawJson == null || rawJson.isBlank()) {
            throw new CorruptMemoryException("memory_file_empty_or_truncated");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(rawJson);
        } catch (JsonParseException | IllegalStateException ex) {
            throw new CorruptMemoryException("malformed_json: " + ex.getMessage(), ex);
        }
        if (parsed == null || !parsed.isJsonObject()) {
            throw new CorruptMemoryException("root_json_must_be_object");
        }

        JsonObject root = parsed.getAsJsonObject();
        int version = requireExactInt(root, FIELD_SCHEMA_VERSION);
        if (version != SCHEMA_VERSION) {
            throw new CorruptMemoryException("unsupported_schema_version:" + version);
        }

        if (root.has(FIELD_SAVE_ID) && !root.get(FIELD_SAVE_ID).isJsonNull()) {
            String fileSaveId = requireString(root, FIELD_SAVE_ID).trim();
            if (!fileSaveId.equals(expectedSaveId)) {
                throw new CorruptMemoryException("save_id_mismatch");
            }
        }
        if (root.has(FIELD_PLAYER_UUID) && !root.get(FIELD_PLAYER_UUID).isJsonNull()) {
            String filePlayerUuid = requireString(root, FIELD_PLAYER_UUID).trim();
            if (!filePlayerUuid.equals(expectedPlayerUuid)) {
                throw new CorruptMemoryException("player_uuid_mismatch");
            }
        }

        boolean hasTopLevelCompanion =
                root.has(FIELD_COMPANION_ID) && !root.get(FIELD_COMPANION_ID).isJsonNull();
        if (hasTopLevelCompanion) {
            // Compare raw normalized string directly so unknown/tampered IDs do not fold to "aria".
            String fileCompanionId = requireString(root, FIELD_COMPANION_ID).trim().toLowerCase(Locale.ROOT);
            if (!fileCompanionId.equals(normalizedExpectedCompanion)) {
                throw new CorruptMemoryException("companion_id_mismatch");
            }
        }

        long updatedAtMs = optionalExactLong(root, FIELD_UPDATED_AT_MS, 0L);
        JsonElement prefsEl = root.get(FIELD_PREFERENCES);
        String defaultPrefCompanion = hasTopLevelCompanion
                ? normalizedExpectedCompanion
                : PlanningCompanionId.ARIA.id();
        PlayerPreferenceProfile preferences = deserializePreferences(prefsEl, defaultPrefCompanion);
        List<PersistedGoalRecord> goals = deserializeGoals(root.get(FIELD_PERSISTED_GOALS));
        PlanningMemoryPort.HomeCoordinate home = deserializeHome(root.get(FIELD_HOME));

        if (!hasTopLevelCompanion) {
            String rawLegacyOwner = extractRawLegacyPreferenceCompanion(prefsEl);
            if (!rawLegacyOwner.equals(normalizedExpectedCompanion)) {
                PlanningMemoryPort.HomeCoordinate preservedHome =
                        PlanningCompanionId.ARIA.id().equals(normalizedExpectedCompanion) ? home : null;
                DurableScopeData isolated = new DurableScopeData(
                        PlayerPreferenceProfile.empty(normalizedExpectedCompanion),
                        List.of(),
                        preservedHome,
                        0L);
                return new DeserializeResult(isolated, rawLegacyOwner);
            }
        }

        return new DeserializeResult(
                new DurableScopeData(preferences, goals, home, Math.max(0L, updatedAtMs)), "");
    }

    private static String extractRawLegacyPreferenceCompanion(JsonElement prefsEl)
            throws CorruptMemoryException {
        if (prefsEl == null || prefsEl.isJsonNull()) {
            return PlanningCompanionId.ARIA.id();
        }
        String raw = optionalString(prefsEl.getAsJsonObject(), FIELD_COMPANION_ID, "")
                .trim()
                .toLowerCase(Locale.ROOT);
        return raw.isEmpty() ? PlanningCompanionId.ARIA.id() : raw;
    }

    private static JsonObject serializePreferences(PlayerPreferenceProfile prefs, String defaultCompanionId) {
        PlayerPreferenceProfile safe = prefs == null ? PlayerPreferenceProfile.empty(defaultCompanionId) : prefs;
        JsonObject obj = new JsonObject();
        obj.addProperty("companion_id", safe.companionId());
        if (safe.timeLimitMinutes() != null) {
            obj.addProperty("time_limit_minutes", safe.timeLimitMinutes());
        } else {
            obj.add("time_limit_minutes", JsonNull.INSTANCE);
        }
        obj.add("stated_preferences", toStringArray(safe.statedPreferences()));

        JsonArray rejectedArr = new JsonArray();
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : safe.rejectedSuggestions()) {
            JsonObject rObj = new JsonObject();
            rObj.addProperty("suggestion", rec.suggestion());
            rObj.addProperty("reason", rec.reason());
            rObj.addProperty("route_id", rec.routeId());
            rObj.addProperty("rejected_at_ms", rec.rejectedAtMs());
            rejectedArr.add(rObj);
        }
        obj.add("rejected_suggestions", rejectedArr);

        JsonArray famArr = new JsonArray();
        for (PlayerPreferenceProfile.FamiliarityEntry entry : safe.familiarity()) {
            JsonObject fObj = new JsonObject();
            fObj.addProperty("domain", entry.domain());
            fObj.addProperty("level", entry.level());
            fObj.addProperty("source", entry.source());
            famArr.add(fObj);
        }
        obj.add("familiarity", famArr);
        obj.addProperty("preference_provenance", safe.preferenceProvenance());
        return obj;
    }

    private static PlayerPreferenceProfile deserializePreferences(
            JsonElement el, String defaultCompanionId) throws CorruptMemoryException {
        String fallbackCompanion = PlanningCompanionId.fromId(defaultCompanionId).id();
        if (el == null || el.isJsonNull()) {
            return PlayerPreferenceProfile.empty(fallbackCompanion);
        }
        if (!el.isJsonObject()) {
            throw new CorruptMemoryException("preferences_must_be_object");
        }
        JsonObject obj = el.getAsJsonObject();
        String companionRaw = optionalString(obj, FIELD_COMPANION_ID, fallbackCompanion);
        String companionId = companionRaw.isBlank()
                ? fallbackCompanion
                : PlanningCompanionId.fromId(companionRaw).id();

        Integer timeLimitMinutes = null;
        if (obj.has("time_limit_minutes") && !obj.get("time_limit_minutes").isJsonNull()) {
            timeLimitMinutes = requireExactInt(obj, "time_limit_minutes");
        }

        List<String> statedPreferences = optionalStringList(obj, "stated_preferences");

        List<PlayerPreferenceProfile.RejectedSuggestionRecord> rejected = new ArrayList<>();
        if (obj.has("rejected_suggestions") && !obj.get("rejected_suggestions").isJsonNull()) {
            JsonElement rejEl = obj.get("rejected_suggestions");
            if (!rejEl.isJsonArray()) {
                throw new CorruptMemoryException("rejected_suggestions_must_be_array");
            }
            for (JsonElement item : rejEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) {
                    throw new CorruptMemoryException("rejected_suggestion_entry_must_be_object");
                }
                JsonObject rObj = item.getAsJsonObject();
                String suggestion = optionalString(rObj, "suggestion", "");
                String reason = optionalString(rObj, "reason", "");
                String routeId = optionalString(rObj, "route_id", "");
                long rejectedAtMs = optionalExactLong(rObj, "rejected_at_ms", 0L);
                rejected.add(new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        suggestion, reason, routeId, rejectedAtMs));
            }
        }

        List<PlayerPreferenceProfile.FamiliarityEntry> familiarity = new ArrayList<>();
        if (obj.has("familiarity") && !obj.get("familiarity").isJsonNull()) {
            JsonElement famEl = obj.get("familiarity");
            if (!famEl.isJsonArray()) {
                throw new CorruptMemoryException("familiarity_must_be_array");
            }
            for (JsonElement item : famEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) {
                    throw new CorruptMemoryException("familiarity_entry_must_be_object");
                }
                JsonObject fObj = item.getAsJsonObject();
                String domain = optionalString(fObj, "domain", "");
                String level = optionalString(fObj, "level", "unknown");
                String source = optionalString(fObj, "source", "unknown");
                familiarity.add(new PlayerPreferenceProfile.FamiliarityEntry(domain, level, source));
            }
        }

        String provenance = optionalString(
                obj, "preference_provenance", PlayerPreferenceProfile.PROVENANCE_NONE_STATED);
        return new PlayerPreferenceProfile(
                companionId, timeLimitMinutes, statedPreferences, rejected, familiarity, provenance);
    }

    private static JsonArray serializeGoals(List<PersistedGoalRecord> goals) {
        JsonArray arr = new JsonArray();
        if (goals == null) {
            return arr;
        }
        for (PersistedGoalRecord goal : goals) {
            JsonObject obj = new JsonObject();
            obj.addProperty("goal_id", goal.goalId());
            obj.addProperty("route_id", goal.routeId());
            obj.addProperty("title", goal.title());
            obj.addProperty("status", goal.status().wireValue());
            obj.addProperty("selected_by_player", goal.selectedByPlayer());
            obj.addProperty("rationale", goal.rationale());
            obj.add("evidence_basis", toStringArray(goal.evidenceBasis()));
            obj.add("known_materials", toStringArray(goal.knownMaterials()));
            obj.add("gaps", toStringArray(goal.gaps()));
            obj.addProperty("next_step", goal.nextStep());
            obj.addProperty("pause_reason", goal.pauseReason());
            obj.addProperty("selected_at_ms", goal.selectedAtMs());
            obj.addProperty("updated_at_ms", goal.updatedAtMs());
            obj.addProperty("route_origin", goal.routeOrigin().wireValue());
            obj.addProperty("objective_kind", goal.objectiveKind());
            obj.add("external_evidence_refs", toStringArray(goal.externalEvidenceRefs()));
            obj.add("unknown_prerequisites", toStringArray(goal.unknownPrerequisites()));
            arr.add(obj);
        }
        return arr;
    }

    private static List<PersistedGoalRecord> deserializeGoals(JsonElement el) throws CorruptMemoryException {
        if (el == null || el.isJsonNull()) {
            return List.of();
        }
        if (!el.isJsonArray()) {
            throw new CorruptMemoryException("persisted_goals_must_be_array");
        }
        List<PersistedGoalRecord> goals = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (item == null || !item.isJsonObject()) {
                throw new CorruptMemoryException("persisted_goal_entry_must_be_object");
            }
            JsonObject obj = item.getAsJsonObject();
            String goalId = requireString(obj, "goal_id").trim();
            if (goalId.isEmpty()) {
                throw new CorruptMemoryException("persisted_goal_blank_goal_id");
            }
            String routeId = optionalString(obj, "route_id", goalId);
            String title = optionalString(obj, "title", "");
            PlanningGoalStatus status = parseStrictGoalStatus(requireString(obj, "status"));
            boolean selectedByPlayer = requireBoolean(obj, "selected_by_player");
            String rationale = optionalString(obj, "rationale", "");
            List<String> evidenceBasis = optionalStringList(obj, "evidence_basis");
            List<String> knownMaterials = optionalStringList(obj, "known_materials");
            List<String> gaps = optionalStringList(obj, "gaps");
            String nextStep = optionalString(obj, "next_step", "");
            String pauseReason = optionalString(obj, "pause_reason", "");
            long selectedAtMs = optionalExactLong(obj, "selected_at_ms", 0L);
            long updatedAtMs = optionalExactLong(obj, "updated_at_ms", selectedAtMs);
            RouteOrigin routeOrigin = RouteOrigin.fromWireValue(
                    optionalString(obj, "route_origin", RouteOrigin.DETERMINISTIC_JAVA.wireValue()));
            String objectiveKind = optionalString(obj, "objective_kind", "general");
            List<String> externalEvidenceRefs = optionalStringList(obj, "external_evidence_refs");
            List<String> unknownPrerequisites = optionalStringList(obj, "unknown_prerequisites");

            goals.add(new PersistedGoalRecord(
                    goalId,
                    routeId,
                    title,
                    status,
                    selectedByPlayer,
                    rationale,
                    evidenceBasis,
                    knownMaterials,
                    gaps,
                    nextStep,
                    pauseReason,
                    selectedAtMs,
                    updatedAtMs,
                    routeOrigin,
                    objectiveKind,
                    externalEvidenceRefs,
                    unknownPrerequisites));
        }
        return List.copyOf(goals);
    }

    private static JsonObject serializeHome(PlanningMemoryPort.HomeCoordinate home) {
        JsonObject obj = new JsonObject();
        obj.addProperty("dimension", home.dimension());
        obj.addProperty("x", home.x());
        obj.addProperty("y", home.y());
        obj.addProperty("z", home.z());
        return obj;
    }

    private static PlanningMemoryPort.HomeCoordinate deserializeHome(JsonElement el) throws CorruptMemoryException {
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (!el.isJsonObject()) {
            throw new CorruptMemoryException("home_must_be_object");
        }
        JsonObject obj = el.getAsJsonObject();
        String dimension = requireString(obj, "dimension");
        int x = requireExactInt(obj, "x");
        int y = requireExactInt(obj, "y");
        int z = requireExactInt(obj, "z");
        return new PlanningMemoryPort.HomeCoordinate(dimension, x, y, z);
    }

    private static PlanningGoalStatus parseStrictGoalStatus(String raw) throws CorruptMemoryException {
        String norm = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        for (PlanningGoalStatus status : PlanningGoalStatus.values()) {
            if (status.wireValue().equals(norm) || status.name().equalsIgnoreCase(norm)) {
                return status;
            }
        }
        throw new CorruptMemoryException("unknown_goal_status:" + raw);
    }

    private static JsonArray toStringArray(List<String> values) {
        JsonArray arr = new JsonArray();
        if (values != null) {
            for (String value : values) {
                if (value != null) {
                    arr.add(value);
                }
            }
        }
        return arr;
    }

    private static String requireString(JsonObject obj, String key) throws CorruptMemoryException {
        if (!obj.has(key)) {
            throw new CorruptMemoryException("missing_required_field:" + key);
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new CorruptMemoryException("field_must_be_string:" + key);
        }
        return el.getAsString();
    }

    private static String optionalString(JsonObject obj, String key, String fallback) throws CorruptMemoryException {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        JsonElement el = obj.get(key);
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new CorruptMemoryException("field_must_be_string:" + key);
        }
        return el.getAsString();
    }

    private static List<String> optionalStringList(JsonObject obj, String key) throws CorruptMemoryException {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return List.of();
        }
        JsonElement el = obj.get(key);
        if (!el.isJsonArray()) {
            throw new CorruptMemoryException("field_must_be_string_array:" + key);
        }
        List<String> result = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                throw new CorruptMemoryException("array_element_must_be_string:" + key);
            }
            result.add(item.getAsString());
        }
        return List.copyOf(result);
    }

    private static boolean requireBoolean(JsonObject obj, String key) throws CorruptMemoryException {
        if (!obj.has(key)) {
            throw new CorruptMemoryException("missing_required_field:" + key);
        }
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
            throw new CorruptMemoryException("field_must_be_boolean:" + key);
        }
        return el.getAsBoolean();
    }

    private static int requireExactInt(JsonObject obj, String key) throws CorruptMemoryException {
        if (!obj.has(key)) {
            throw new CorruptMemoryException("missing_required_field:" + key);
        }
        return parseExactInt(obj.get(key), key);
    }

    private static int parseExactInt(JsonElement el, String key) throws CorruptMemoryException {
        if (el == null || !el.isJsonPrimitive()) {
            throw new CorruptMemoryException("field_must_be_int:" + key);
        }
        JsonPrimitive prim = el.getAsJsonPrimitive();
        if (!prim.isNumber()) {
            throw new CorruptMemoryException("field_must_be_int:" + key);
        }
        try {
            return new BigDecimal(prim.getAsString()).intValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            throw new CorruptMemoryException("field_not_exact_int:" + key, ex);
        }
    }

    private static long optionalExactLong(JsonObject obj, String key, long fallback) throws CorruptMemoryException {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        JsonElement el = obj.get(key);
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new CorruptMemoryException("field_must_be_long:" + key);
        }
        try {
            return new BigDecimal(el.getAsJsonPrimitive().getAsString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            throw new CorruptMemoryException("field_not_exact_long:" + key, ex);
        }
    }
}
