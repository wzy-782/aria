package com.aria.companion.memory;

import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.providers.SecretRedactor;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure-Java exporter writing a strictly {@code (saveId, playerUuid, companionId)}-scoped,
 * pretty-printed UTF-8 JSON snapshot of shared and planning memory.
 *
 * <p>Never exports home coordinates, full chat logs, ephemeral proposals, or other scopes.
 * Every exported string value is redacted via {@link SecretRedactor#redact(String)} before JSON
 * serialization so JSON escaping can never be corrupted by regex replacement across raw JSON.
 */
public final class ScopedMemoryExporter {

    public static final int SCHEMA_VERSION = 1;
    public static final String RELATIVE_EXPORT_PREFIX = ".aria_runtime/exports/";

    private static final DateTimeFormatter FILE_TS_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .create();

    private ScopedMemoryExporter() {}

    public record ExportResult(Path filePath, String fileName, String relativePath) {}

    public static ExportResult export(
            Path exportDir,
            SessionContext session,
            String companionId,
            SharedMemoryPort.ScopeSnapshot sharedSnapshot,
            PlanningMemoryPort.SavePlayerPlanningSnapshot planningSnapshot) throws IOException {
        return export(exportDir, session, companionId, sharedSnapshot, planningSnapshot, Instant.now());
    }

    public static ExportResult export(
            Path exportDir,
            SessionContext session,
            String companionId,
            SharedMemoryPort.ScopeSnapshot sharedSnapshot,
            PlanningMemoryPort.SavePlayerPlanningSnapshot planningSnapshot,
            Instant exportedAt) throws IOException {
        Objects.requireNonNull(exportDir, "exportDir");
        if (!PlanPersistenceGuard.isValidScope(session)) {
            throw new IllegalArgumentException("saveId and playerUuid must be non-blank");
        }
        String saveId = session.saveId().trim();
        String playerUuid = session.playerUuid().trim();
        String normalizedCompanion = PlanningCompanionId.fromId(companionId).id();
        Instant ts = exportedAt == null ? Instant.now() : exportedAt;

        Path normalizedDir = exportDir.toAbsolutePath().normalize();
        String fileName = buildFileName(normalizedCompanion, saveId, ts);
        Path resolved = normalizedDir.resolve(fileName).normalize();
        if (!resolved.startsWith(normalizedDir) || !Objects.equals(resolved.getParent(), normalizedDir)) {
            throw new IOException("Derived export path escaped export directory");
        }

        String serialized = serialize(saveId, playerUuid, normalizedCompanion, sharedSnapshot, planningSnapshot, ts);
        // Validate well-formed JSON before touching the destination path.
        JsonParser.parseString(serialized);

        Files.createDirectories(normalizedDir);
        Path tmpFile = normalizedDir.resolve(fileName + ".tmp." + UUID.randomUUID());
        boolean moved = false;
        try {
            try (FileChannel channel = FileChannel.open(
                    tmpFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ByteBuffer buf = ByteBuffer.wrap(serialized.getBytes(StandardCharsets.UTF_8));
                while (buf.hasRemaining()) {
                    channel.write(buf);
                }
                channel.force(true);
            }
            try {
                Files.move(tmpFile, resolved, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, resolved, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(tmpFile);
                } catch (IOException ignored) {
                    // Best-effort temp-file cleanup.
                }
            }
        }
        return new ExportResult(resolved, fileName, RELATIVE_EXPORT_PREFIX + fileName);
    }

    static String buildFileName(String normalizedCompanion, String saveId, Instant exportedAt) {
        String safeCompanion = PlanningCompanionId.fromId(normalizedCompanion).id();
        String saveHash8 = sha256Hex(saveId).substring(0, 8);
        String tsPart = FILE_TS_FORMATTER.format(exportedAt);
        return "aria-memory-" + safeCompanion + "-" + saveHash8 + "-" + tsPart + ".json";
    }

    static String serialize(
            String saveId,
            String playerUuid,
            String normalizedCompanion,
            SharedMemoryPort.ScopeSnapshot sharedSnapshot,
            PlanningMemoryPort.SavePlayerPlanningSnapshot planningSnapshot,
            Instant exportedAt) {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", SCHEMA_VERSION);
        root.addProperty("exported_at_utc", redact(DateTimeFormatter.ISO_INSTANT.format(exportedAt)));
        root.addProperty("save_id", redact(saveId));
        root.addProperty("player_uuid", redact(playerUuid));
        root.addProperty("companion_id", redact(normalizedCompanion));
        root.add("shared_memory", serializeSharedMemory(sharedSnapshot));
        root.add("planning_memory", serializePlanningMemory(planningSnapshot, normalizedCompanion));
        return PRETTY_GSON.toJson(root) + "\n";
    }

    private static JsonObject serializeSharedMemory(SharedMemoryPort.ScopeSnapshot snapshot) {
        JsonObject obj = new JsonObject();
        obj.addProperty("witnessed_respawn_count", snapshot == null ? 0 : snapshot.witnessedRespawnCount());
        if (snapshot != null && snapshot.activeDeparture() != null) {
            SharedMemoryPort.DepartureState dep = snapshot.activeDeparture();
            JsonObject depObj = new JsonObject();
            depObj.addProperty("known_item_count", dep.knownItemIds().size());
            if (!dep.departureNote().isEmpty()) {
                depObj.addProperty("departure_note", redact(dep.departureNote()));
            }
            if (dep.departedWorldDay() >= 0L) {
                depObj.addProperty("departed_world_day", dep.departedWorldDay());
            }
            depObj.addProperty("departed_at_ms", dep.departedAtMs());
            obj.add("active_departure", depObj);
        }
        JsonArray entriesArr = new JsonArray();
        if (snapshot != null) {
            for (SharedMemoryEntry entry : snapshot.entries()) {
                if (entry == null) {
                    continue;
                }
                JsonObject eObj = new JsonObject();
                eObj.addProperty("id", redact(entry.id()));
                eObj.addProperty("kind", redact(entry.kind().name()));
                eObj.addProperty("summary", redact(entry.summary()));
                if (!entry.cue().isEmpty()) {
                    eObj.addProperty("cue", redact(entry.cue()));
                }
                eObj.addProperty("attribution", redact(entry.attribution().name()));
                if (!entry.itemId().isEmpty()) {
                    eObj.addProperty("item_id", redact(entry.itemId()));
                }
                if (entry.recordedWorldDay() >= 0L) {
                    eObj.addProperty("recorded_world_day", entry.recordedWorldDay());
                }
                eObj.addProperty("recorded_at_ms", entry.recordedAtMs());
                eObj.addProperty("untrusted", entry.untrusted());
                entriesArr.add(eObj);
            }
        }
        obj.add("entries", entriesArr);
        return obj;
    }

    private static JsonObject serializePlanningMemory(
            PlanningMemoryPort.SavePlayerPlanningSnapshot snapshot, String normalizedCompanion) {
        PlayerPreferenceProfile prefs = (snapshot == null || snapshot.preferences() == null)
                ? PlayerPreferenceProfile.empty(normalizedCompanion)
                : snapshot.preferences();
        JsonObject prefsObj = new JsonObject();
        prefsObj.addProperty("companion_id", redact(prefs.companionId()));
        if (prefs.timeLimitMinutes() != null) {
            prefsObj.addProperty("time_limit_minutes", prefs.timeLimitMinutes());
        }
        prefsObj.add("stated_preferences", toRedactedStringArray(prefs.statedPreferences()));

        JsonArray rejectedArr = new JsonArray();
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : prefs.rejectedSuggestions()) {
            if (rec == null) {
                continue;
            }
            JsonObject rObj = new JsonObject();
            rObj.addProperty("suggestion", redact(rec.suggestion()));
            rObj.addProperty("reason", redact(rec.reason()));
            rObj.addProperty("route_id", redact(rec.routeId()));
            rObj.addProperty("rejected_at_ms", rec.rejectedAtMs());
            rejectedArr.add(rObj);
        }
        prefsObj.add("rejected_suggestions", rejectedArr);

        JsonArray famArr = new JsonArray();
        for (PlayerPreferenceProfile.FamiliarityEntry entry : prefs.familiarity()) {
            if (entry == null) {
                continue;
            }
            JsonObject fObj = new JsonObject();
            fObj.addProperty("domain", redact(entry.domain()));
            fObj.addProperty("level", redact(entry.level()));
            fObj.addProperty("source", redact(entry.source()));
            famArr.add(fObj);
        }
        prefsObj.add("familiarity", famArr);
        prefsObj.addProperty("preference_provenance", redact(prefs.preferenceProvenance()));

        JsonArray goalsArr = new JsonArray();
        if (snapshot != null) {
            for (PersistedGoalRecord goal : snapshot.persistedGoals()) {
                if (goal == null) {
                    continue;
                }
                JsonObject gObj = new JsonObject();
                gObj.addProperty("goal_id", redact(goal.goalId()));
                gObj.addProperty("route_id", redact(goal.routeId()));
                gObj.addProperty("title", redact(goal.title()));
                gObj.addProperty("status", redact(goal.status().wireValue()));
                gObj.addProperty("selected_by_player", goal.selectedByPlayer());
                gObj.addProperty("rationale", redact(goal.rationale()));
                gObj.add("evidence_basis", toRedactedStringArray(goal.evidenceBasis()));
                gObj.add("known_materials", toRedactedStringArray(goal.knownMaterials()));
                gObj.add("gaps", toRedactedStringArray(goal.gaps()));
                gObj.addProperty("next_step", redact(goal.nextStep()));
                gObj.addProperty("pause_reason", redact(goal.pauseReason()));
                gObj.addProperty("selected_at_ms", goal.selectedAtMs());
                gObj.addProperty("updated_at_ms", goal.updatedAtMs());
                gObj.addProperty("route_origin", redact(goal.routeOrigin().wireValue()));
                gObj.addProperty("objective_kind", redact(goal.objectiveKind()));
                gObj.add("external_evidence_refs", toRedactedStringArray(goal.externalEvidenceRefs()));
                gObj.add("unknown_prerequisites", toRedactedStringArray(goal.unknownPrerequisites()));
                goalsArr.add(gObj);
            }
        }

        // Intentionally omits homeOrNull and activeSessionProposals.
        JsonObject obj = new JsonObject();
        obj.add("preferences", prefsObj);
        obj.add("persisted_goals", goalsArr);
        return obj;
    }

    private static JsonArray toRedactedStringArray(List<String> values) {
        JsonArray arr = new JsonArray();
        if (values != null) {
            for (String value : values) {
                if (value != null) {
                    arr.add(redact(value));
                }
            }
        }
        return arr;
    }

    private static String redact(String value) {
        return SecretRedactor.redact(value);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JDK 21 runtime", ex);
        }
    }
}
