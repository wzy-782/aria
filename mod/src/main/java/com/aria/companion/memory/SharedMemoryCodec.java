package com.aria.companion.memory;

import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.SharedMemoryPort.DepartureState;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Versioned JSON codec ({@code schema_version = 1}) for {@link FileSharedMemoryStore}.
 * Enforces strict top-level {@code (save_id, player_uuid, companion_id)} scope matching without
 * folding unknown companion IDs to the default companion.
 */
final class SharedMemoryCodec {

    static final int SCHEMA_VERSION = 1;
    static final long MAX_FILE_BYTES = 524_288L;

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private SharedMemoryCodec() {}

    record DurableData(
            int witnessedRespawnCount,
            DepartureState activeDeparture,
            List<SharedMemoryEntry> entries,
            long updatedAtMs) {

        static final DurableData EMPTY = new DurableData(0, null, List.of(), 0L);

        DurableData {
            witnessedRespawnCount = Math.max(0, witnessedRespawnCount);
            entries = entries == null ? List.of() : List.copyOf(entries);
            updatedAtMs = Math.max(0L, updatedAtMs);
        }

        boolean isEmpty() {
            return witnessedRespawnCount <= 0 && activeDeparture == null && entries.isEmpty();
        }

        boolean sameContent(DurableData other) {
            if (other == null) {
                return false;
            }
            return witnessedRespawnCount == other.witnessedRespawnCount
                    && java.util.Objects.equals(activeDeparture, other.activeDeparture)
                    && entries.equals(other.entries);
        }
    }

    static final class CorruptSharedMemoryException extends Exception {
        CorruptSharedMemoryException(String message) {
            super(message);
        }
    }

    static String serialize(String saveId, String playerUuid, String companionId, DurableData data) {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", SCHEMA_VERSION);
        root.addProperty("save_id", saveId);
        root.addProperty("player_uuid", playerUuid);
        root.addProperty("companion_id", companionId);
        root.addProperty("updated_at_ms", data.updatedAtMs());
        root.addProperty("witnessed_respawn_count", data.witnessedRespawnCount());

        if (data.activeDeparture() != null) {
            DepartureState dep = data.activeDeparture();
            JsonObject depObj = new JsonObject();
            JsonArray items = new JsonArray();
            for (String itemId : dep.knownItemIds()) {
                items.add(itemId);
            }
            depObj.add("known_item_ids", items);
            if (!dep.departureNote().isEmpty()) {
                depObj.addProperty("departure_note", dep.departureNote());
            }
            if (dep.departedWorldDay() >= 0L) {
                depObj.addProperty("departed_world_day", dep.departedWorldDay());
            }
            depObj.addProperty("departed_at_ms", dep.departedAtMs());
            root.add("active_departure", depObj);
        }

        JsonArray entriesArr = new JsonArray();
        for (SharedMemoryEntry entry : data.entries()) {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", entry.id());
            obj.addProperty("kind", entry.kind().name());
            obj.addProperty("summary", entry.summary());
            if (!entry.cue().isEmpty()) {
                obj.addProperty("cue", entry.cue());
            }
            obj.addProperty("attribution", entry.attribution().name());
            if (!entry.itemId().isEmpty()) {
                obj.addProperty("item_id", entry.itemId());
            }
            if (entry.recordedWorldDay() >= 0L) {
                obj.addProperty("recorded_world_day", entry.recordedWorldDay());
            }
            obj.addProperty("recorded_at_ms", entry.recordedAtMs());
            obj.addProperty("untrusted", entry.untrusted());
            entriesArr.add(obj);
        }
        root.add("entries", entriesArr);
        return GSON.toJson(root);
    }

    static DurableData deserialize(
            String rawJson,
            String expectedSaveId,
            String expectedPlayerUuid,
            String expectedCompanionId) throws CorruptSharedMemoryException {
        if (rawJson == null || rawJson.isBlank()) {
            throw new CorruptSharedMemoryException("empty_json");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(rawJson);
        } catch (JsonParseException ex) {
            throw new CorruptSharedMemoryException("invalid_json");
        }
        if (parsed == null || !parsed.isJsonObject()) {
            throw new CorruptSharedMemoryException("root_not_object");
        }
        JsonObject root = parsed.getAsJsonObject();
        int version = requireInt(root, "schema_version");
        if (version != SCHEMA_VERSION) {
            throw new CorruptSharedMemoryException("unsupported_schema_version:" + version);
        }

        String saveId = requireString(root, "save_id").trim();
        String playerUuid = requireString(root, "player_uuid").trim();
        String companionId = requireString(root, "companion_id").trim().toLowerCase(Locale.ROOT);
        if (!expectedSaveId.equals(saveId)
                || !expectedPlayerUuid.equals(playerUuid)
                || !expectedCompanionId.equals(companionId)) {
            throw new CorruptSharedMemoryException("scope_mismatch");
        }

        long updatedAtMs = optionalLong(root, "updated_at_ms", 0L);
        if (updatedAtMs < 0L) {
            throw new CorruptSharedMemoryException("negative_updated_at_ms");
        }
        int respawnCount = optionalInt(root, "witnessed_respawn_count", 0);
        if (respawnCount < 0) {
            throw new CorruptSharedMemoryException("negative_witnessed_respawn_count");
        }

        DepartureState departure = null;
        if (root.has("active_departure") && !root.get("active_departure").isJsonNull()) {
            JsonElement depEl = root.get("active_departure");
            if (!depEl.isJsonObject()) {
                throw new CorruptSharedMemoryException("active_departure_not_object");
            }
            departure = parseDeparture(depEl.getAsJsonObject());
        }

        List<SharedMemoryEntry> entries = new ArrayList<>();
        if (root.has("entries") && !root.get("entries").isJsonNull()) {
            JsonElement entriesEl = root.get("entries");
            if (!entriesEl.isJsonArray()) {
                throw new CorruptSharedMemoryException("entries_not_array");
            }
            for (JsonElement item : entriesEl.getAsJsonArray()) {
                if (item == null || !item.isJsonObject()) {
                    throw new CorruptSharedMemoryException("entry_not_object");
                }
                SharedMemoryEntry entry = parseEntry(item.getAsJsonObject());
                if (entry != null && !entry.summary().isEmpty()
                        && entries.size() < SharedMemoryPort.MAX_ENTRIES_PER_SCOPE) {
                    entries.add(entry);
                }
            }
        }
        return new DurableData(respawnCount, departure, entries, updatedAtMs);
    }

    private static DepartureState parseDeparture(JsonObject obj) throws CorruptSharedMemoryException {
        List<String> knownItems = new ArrayList<>();
        if (obj.has("known_item_ids") && !obj.get("known_item_ids").isJsonNull()) {
            JsonElement arrEl = obj.get("known_item_ids");
            if (!arrEl.isJsonArray()) {
                throw new CorruptSharedMemoryException("known_item_ids_not_array");
            }
            for (JsonElement el : arrEl.getAsJsonArray()) {
                if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                    knownItems.add(el.getAsString());
                }
            }
        }
        String note = optionalString(obj, "departure_note");
        long worldDay = optionalLong(obj, "departed_world_day", -1L);
        long departedAtMs = Math.max(0L, optionalLong(obj, "departed_at_ms", 0L));
        return new DepartureState(knownItems, note, worldDay, departedAtMs);
    }

    private static SharedMemoryEntry parseEntry(JsonObject obj) throws CorruptSharedMemoryException {
        String id = optionalString(obj, "id");
        String rawKind = requireString(obj, "kind");
        SharedMemoryEntry.Kind kind = SharedMemoryEntry.Kind.fromWireSafe(rawKind);
        if (kind == null) {
            throw new CorruptSharedMemoryException("unknown_entry_kind");
        }
        String summary = requireString(obj, "summary");
        String cue = optionalString(obj, "cue");
        MemoryAttribution attribution = MemoryAttribution.fromWireSafe(optionalString(obj, "attribution"));
        String itemId = optionalString(obj, "item_id");
        long worldDay = optionalLong(obj, "recorded_world_day", -1L);
        long recordedAtMs = Math.max(0L, optionalLong(obj, "recorded_at_ms", 0L));
        boolean untrusted = kind != SharedMemoryEntry.Kind.WITNESSED_RESPAWN
                || optionalBoolean(obj, "untrusted", false);
        return new SharedMemoryEntry(id, kind, summary, cue, attribution, itemId, worldDay, recordedAtMs, untrusted);
    }

    private static String requireString(JsonObject obj, String key) throws CorruptSharedMemoryException {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new CorruptSharedMemoryException("missing_or_invalid_string:" + key);
        }
        String value = el.getAsString();
        if (value.isBlank()) {
            throw new CorruptSharedMemoryException("blank_string:" + key);
        }
        return value;
    }

    private static String optionalString(JsonObject obj, String key) throws CorruptSharedMemoryException {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull()) {
            return "";
        }
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new CorruptSharedMemoryException("invalid_string:" + key);
        }
        return el.getAsString();
    }

    private static int requireInt(JsonObject obj, String key) throws CorruptSharedMemoryException {
        JsonElement el = obj.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new CorruptSharedMemoryException("missing_or_invalid_int:" + key);
        }
        return parseStrictInt(el, key);
    }

    private static int optionalInt(JsonObject obj, String key, int defaultValue)
            throws CorruptSharedMemoryException {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull()) {
            return defaultValue;
        }
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new CorruptSharedMemoryException("invalid_int:" + key);
        }
        return parseStrictInt(el, key);
    }

    private static int parseStrictInt(JsonElement el, String key) throws CorruptSharedMemoryException {
        try {
            double d = el.getAsDouble();
            int i = el.getAsInt();
            if (!Double.isFinite(d) || d != i) {
                throw new CorruptSharedMemoryException("non_integer:" + key);
            }
            return i;
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new CorruptSharedMemoryException("invalid_int:" + key);
        }
    }

    private static long optionalLong(JsonObject obj, String key, long defaultValue)
            throws CorruptSharedMemoryException {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull()) {
            return defaultValue;
        }
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new CorruptSharedMemoryException("invalid_long:" + key);
        }
        try {
            return el.getAsLong();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new CorruptSharedMemoryException("invalid_long:" + key);
        }
    }

    private static boolean optionalBoolean(JsonObject obj, String key, boolean defaultValue)
            throws CorruptSharedMemoryException {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull()) {
            return defaultValue;
        }
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
            throw new CorruptSharedMemoryException("invalid_boolean:" + key);
        }
        return el.getAsBoolean();
    }
}
