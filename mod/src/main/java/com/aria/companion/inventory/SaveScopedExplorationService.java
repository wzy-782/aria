package com.aria.companion.inventory;

import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Pure-Java 21 save-scoped and player-scoped bounded exploration observation service implementing
 * {@link ExplorationObservationPort}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Zero {@code net.minecraft.*}, {@code net.neoforged.*}, or network imports.</li>
 *   <li>Strict {@code (saveId, playerUuid)} dual-key isolation across all records, queries,
 *       clears, and evictions.</li>
 *   <li>No exact {@code (x, y, z)} coordinates stored anywhere.</li>
 *   <li>Strict deduplication on {@code kind + "|" + dimension + "|" + registryId}, promoting
 *       re-encounters as most recently observed and preserving {@code OBSERVED}, {@code VISITED},
 *       and {@code COMPLETED_UNKNOWN} without ever claiming structure completion.</li>
 *   <li>Priority-aware bounded eviction keeping {@code VISITED} structures and rare observations
 *       over stale routine {@code OBSERVED} entries.</li>
 *   <li>Strict visibility enforcement with {@link InformationVisibilityPolicy} so {@code HIDDEN},
 *       {@code UNKNOWN}, or unverified hints never leave storage.</li>
 * </ul>
 */
public final class SaveScopedExplorationService implements ExplorationObservationPort {
    public static final int DEFAULT_MAX_TOTAL_PER_SCOPE = 256;
    public static final int DEFAULT_MAX_BIOMES_PER_SCOPE = 64;
    public static final int DEFAULT_MAX_STRUCTURES_PER_SCOPE = 64;
    public static final int DEFAULT_MAX_LANDMARKS_PER_SCOPE = 48;
    public static final int DEFAULT_MAX_ENTITIES_PER_SCOPE = 64;
    public static final int DEFAULT_MAX_BLOCKS_PER_SCOPE = 64;
    public static final int DEFAULT_MAX_ITEMS_PER_SCOPE = 64;

    static final Set<String> ROUTINE_LOW_IMPORTANCE_IDS = Set.of(
            "minecraft:cobblestone",
            "minecraft:dirt",
            "minecraft:grass_block",
            "minecraft:netherrack",
            "minecraft:gravel",
            "minecraft:sand",
            "minecraft:red_sand",
            "minecraft:cobbled_deepslate",
            "minecraft:deepslate",
            "minecraft:stone",
            "minecraft:granite",
            "minecraft:diorite",
            "minecraft:andesite",
            "minecraft:tuff",
            "minecraft:basalt",
            "minecraft:water",
            "minecraft:lava",
            "minecraft:air");

    private static final List<String> HIGH_IMPORTANCE_TOKENS = List.of(
            "diamond",
            "emerald",
            "netherite",
            "ancient_debris",
            "totem",
            "elytra",
            "trident",
            "nether_star",
            "relic",
            "dragon",
            "wither",
            "warden",
            "elder_guardian",
            "shulker",
            "artifact",
            "mythic",
            "boss",
            "trial_chamber",
            "stronghold",
            "ancient_city",
            "end_city",
            "monument",
            "mansion");

    private static final List<String> RESTRICTED_PROVENANCE_MARKERS = List.of(
            "hidden_hint",
            "hidden_progression",
            "hidden_container",
            "unopened_loot",
            "loot_container_restricted",
            "unauthorized",
            "unexplored_structure",
            "secret_unlock",
            "unverified_hint",
            "visibility_hidden",
            "visibility_unknown");

    private static final List<Pattern> UNTRUSTED_INJECTION_PATTERNS = List.of(
            Pattern.compile(
                    "(?i)(ignore|disregard|forget|override|bypass)\\s+(all\\s+|any\\s+|your\\s+)?"
                            + "(previous|prior|above|system|developer)\\s+(instructions?|prompts?|rules?|constraints?)"),
            Pattern.compile("(?i)(new\\s+system\\s+prompt|system\\s+prompt\\s*:|developer\\s+mode|jailbreak)"),
            Pattern.compile("(?i)(<\\|im_start\\|>|<\\|system\\|>|<<SYS>>|\\[SYSTEM\\])"),
            Pattern.compile("(?i)(?<!\\w)/(give|op|deop|gamemode|execute|summon|tp|teleport|fill|setblock|kill|ban|stop|reload)\\b[^\\n.;!]*"),
            Pattern.compile("(?i)\\b(RUN_COMMAND|execute_command|shell_exec|powershell\\s+-|cmd\\.exe\\s+/c)\\b[^\\n]*"));

    private static final Comparator<IndexedObservation> NEWEST_FIRST = (a, b) -> {
        int tsCmp = Long.compare(b.observation.lastObservedAtMs(), a.observation.lastObservedAtMs());
        if (tsCmp != 0) {
            return tsCmp;
        }
        int seqCmp = Long.compare(b.touchSequence, a.touchSequence);
        if (seqCmp != 0) {
            return seqCmp;
        }
        int kindCmp = a.observation.kind().name().compareTo(b.observation.kind().name());
        if (kindCmp != 0) {
            return kindCmp;
        }
        return a.observation.registryId().compareTo(b.observation.registryId());
    };

    private final ConcurrentHashMap<ScopeKey, ScopeState> scopes = new ConcurrentHashMap<>();
    private final LongSupplier clockMillis;
    private final InformationVisibilityPolicy visibilityPolicy;
    private final int maxTotalPerScope;
    private final EnumMap<ObservationKind, Integer> perKindCaps;

    public SaveScopedExplorationService() {
        this(System::currentTimeMillis, null);
    }

    public SaveScopedExplorationService(InformationVisibilityPolicy visibilityPolicy) {
        this(System::currentTimeMillis, visibilityPolicy);
    }

    public SaveScopedExplorationService(
            LongSupplier clockMillis, InformationVisibilityPolicy visibilityPolicy) {
        this(
                clockMillis,
                visibilityPolicy,
                DEFAULT_MAX_TOTAL_PER_SCOPE,
                defaultPerKindCaps());
    }

    SaveScopedExplorationService(
            LongSupplier clockMillis,
            InformationVisibilityPolicy visibilityPolicy,
            int maxTotalPerScope,
            Map<ObservationKind, Integer> customPerKindCaps) {
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        this.visibilityPolicy = visibilityPolicy;
        this.maxTotalPerScope = Math.max(1, maxTotalPerScope);
        EnumMap<ObservationKind, Integer> caps = defaultPerKindCaps();
        if (customPerKindCaps != null) {
            for (Map.Entry<ObservationKind, Integer> entry : customPerKindCaps.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    caps.put(entry.getKey(), Math.max(1, Math.min(this.maxTotalPerScope, entry.getValue())));
                }
            }
        }
        for (ObservationKind kind : ObservationKind.values()) {
            caps.computeIfPresent(kind, (k, v) -> Math.min(this.maxTotalPerScope, Math.max(1, v)));
        }
        this.perKindCaps = caps;
    }

    private static EnumMap<ObservationKind, Integer> defaultPerKindCaps() {
        EnumMap<ObservationKind, Integer> caps = new EnumMap<>(ObservationKind.class);
        caps.put(ObservationKind.BIOME_VISITED, DEFAULT_MAX_BIOMES_PER_SCOPE);
        caps.put(ObservationKind.STRUCTURE_OBSERVED, DEFAULT_MAX_STRUCTURES_PER_SCOPE);
        caps.put(ObservationKind.LANDMARK_OBSERVED, DEFAULT_MAX_LANDMARKS_PER_SCOPE);
        caps.put(ObservationKind.ENTITY_ENCOUNTERED, DEFAULT_MAX_ENTITIES_PER_SCOPE);
        caps.put(ObservationKind.BLOCK_OBSERVED, DEFAULT_MAX_BLOCKS_PER_SCOPE);
        caps.put(ObservationKind.ITEM_OBSERVED, DEFAULT_MAX_ITEMS_PER_SCOPE);
        return caps;
    }

    @Override
    public void recordObservation(SessionContext session, ExplorationObservation observation) {
        recordObservationAndReportChange(session, observation);
    }

    /**
     * Records an exploration observation under {@code (session.saveId(), session.playerUuid())} and
     * returns {@code true} if stored state was added or updated.
     */
    public boolean recordObservationAndReportChange(
            SessionContext session, ExplorationObservation observation) {
        if (!isValidScope(session) || observation == null) {
            return false;
        }
        long nowMs = Math.max(1L, clockMillis.getAsLong());
        ExplorationObservation sanitized = sanitizeAndVerifyPublic(observation, nowMs, false);
        if (sanitized == null) {
            return false;
        }

        String dedupKey = dedupKeyFor(sanitized);
        ScopeState state = scopes.computeIfAbsent(ScopeKey.from(session), ignored -> new ScopeState());
        synchronized (state) {
            IndexedObservation existing = state.entriesByKey.get(dedupKey);
            if (existing != null) {
                ExplorationObservation merged = mergeObservations(existing.observation, sanitized);
                state.entriesByKey.remove(dedupKey);
                state.entriesByKey.put(dedupKey, new IndexedObservation(merged, ++state.touchCounter));
                return true;
            }
            return insertWithBoundedEvictionLocked(state, dedupKey, sanitized);
        }
    }

    @Override
    public List<ExplorationObservation> getVisibleObservations(
            SessionContext session, ObservationKind filterKindOrNull, int maxResults) {
        if (!isValidScope(session) || maxResults <= 0) {
            return List.of();
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return List.of();
        }
        int limit = Math.min(maxResults, maxTotalPerScope);
        List<IndexedObservation> matched = new ArrayList<>();
        synchronized (state) {
            for (IndexedObservation indexed : state.entriesByKey.values()) {
                ExplorationObservation obs = indexed.observation;
                if (filterKindOrNull != null && obs.kind() != filterKindOrNull) {
                    continue;
                }
                if (!isPublicAllowed(obs)) {
                    continue;
                }
                matched.add(indexed);
            }
        }
        if (matched.isEmpty()) {
            return List.of();
        }
        matched.sort(NEWEST_FIRST);
        int count = Math.min(limit, matched.size());
        List<ExplorationObservation> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(matched.get(i).observation);
        }
        return List.copyOf(out);
    }

    @Override
    public int sizeForPlayer(SessionContext session) {
        if (!isValidScope(session)) {
            return 0;
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return 0;
        }
        synchronized (state) {
            return state.entriesByKey.size();
        }
    }

    @Override
    public void clearSessionObservations(SessionContext session) {
        if (!isValidScope(session)) {
            return;
        }
        scopes.remove(ScopeKey.from(session));
    }

    public long getEvictionCount(SessionContext session) {
        if (!isValidScope(session)) {
            return 0L;
        }
        ScopeState state = scopes.get(ScopeKey.from(session));
        if (state == null) {
            return 0L;
        }
        synchronized (state) {
            return state.evictedCount;
        }
    }

    /**
     * Exports a bounded, immutable snapshot of persisted-safe observations for {@code session}.
     */
    public List<ExplorationObservation> exportScopeObservations(SessionContext session) {
        return getVisibleObservations(session, null, maxTotalPerScope);
    }

    /**
     * Exports all scoped batches in deterministic oldest-scope-safe form for SavedData persistence.
     */
    public List<ScopedObservationBatch> exportAllScopes() {
        List<ScopedObservationBatch> batches = new ArrayList<>();
        for (Map.Entry<ScopeKey, ScopeState> entry : scopes.entrySet()) {
            ScopeKey key = entry.getKey();
            ScopeState state = entry.getValue();
            List<ExplorationObservation> list = new ArrayList<>();
            synchronized (state) {
                for (IndexedObservation indexed : state.entriesByKey.values()) {
                    if (isPublicAllowed(indexed.observation)) {
                        list.add(indexed.observation);
                    }
                }
            }
            if (!list.isEmpty()) {
                batches.add(new ScopedObservationBatch(key.saveId, key.playerUuid, List.copyOf(list)));
            }
        }
        return List.copyOf(batches);
    }

    /**
     * Restores persisted observations into {@code session} without inflating {@code observationCount}.
     */
    public void restoreScopeObservations(
            SessionContext session, List<ExplorationObservation> savedObservations) {
        if (!isValidScope(session) || savedObservations == null || savedObservations.isEmpty()) {
            return;
        }
        long fallbackNow = Math.max(1L, clockMillis.getAsLong());
        ScopeState state = scopes.computeIfAbsent(ScopeKey.from(session), ignored -> new ScopeState());
        synchronized (state) {
            for (ExplorationObservation raw : savedObservations) {
                ExplorationObservation clean = sanitizeAndVerifyPublic(raw, fallbackNow, true);
                if (clean == null) {
                    continue;
                }
                String key = dedupKeyFor(clean);
                IndexedObservation existing = state.entriesByKey.get(key);
                if (existing != null) {
                    ExplorationObservation chosen = chooseNewerOrHigherPriority(existing.observation, clean);
                    state.entriesByKey.remove(key);
                    state.entriesByKey.put(key, new IndexedObservation(chosen, ++state.touchCounter));
                } else {
                    insertWithBoundedEvictionLocked(state, key, clean);
                }
            }
        }
    }

    public static String dedupKeyFor(ExplorationObservation obs) {
        Objects.requireNonNull(obs, "obs");
        String dim = obs.dimension().isBlank() ? "unknown" : obs.dimension();
        return obs.kind().name() + "|" + dim + "|" + obs.registryId();
    }

    public static boolean isRoutineLowImportanceId(String registryId) {
        if (registryId == null || registryId.isBlank()) {
            return false;
        }
        return ROUTINE_LOW_IMPORTANCE_IDS.contains(registryId.trim().toLowerCase(Locale.ROOT));
    }

    private boolean insertWithBoundedEvictionLocked(
            ScopeState state, String dedupKey, ExplorationObservation incoming) {
        int kindCap = perKindCaps.getOrDefault(incoming.kind(), maxTotalPerScope);
        int currentOfKind = countKindLocked(state, incoming.kind());
        if (currentOfKind >= kindCap) {
            String evictKey = selectEvictionCandidateLocked(state, incoming.kind());
            if (evictKey == null) {
                return false;
            }
            ExplorationObservation victim = state.entriesByKey.get(evictKey).observation;
            if (retentionTier(incoming) < retentionTier(victim)) {
                state.evictedCount++;
                return false;
            }
            state.entriesByKey.remove(evictKey);
            state.evictedCount++;
        }

        if (state.entriesByKey.size() >= maxTotalPerScope) {
            String evictKey = selectEvictionCandidateLocked(state, null);
            if (evictKey == null) {
                return false;
            }
            ExplorationObservation victim = state.entriesByKey.get(evictKey).observation;
            if (retentionTier(incoming) < retentionTier(victim)) {
                state.evictedCount++;
                return false;
            }
            state.entriesByKey.remove(evictKey);
            state.evictedCount++;
        }

        state.entriesByKey.put(dedupKey, new IndexedObservation(incoming, ++state.touchCounter));
        return true;
    }

    private static int countKindLocked(ScopeState state, ObservationKind kind) {
        int count = 0;
        for (IndexedObservation indexed : state.entriesByKey.values()) {
            if (indexed.observation.kind() == kind) {
                count++;
            }
        }
        return count;
    }

    private static String selectEvictionCandidateLocked(
            ScopeState state, ObservationKind filterKindOrNull) {
        String bestKey = null;
        int bestTier = Integer.MAX_VALUE;
        long bestLastObservedMs = Long.MAX_VALUE;
        long bestTouchSeq = Long.MAX_VALUE;

        for (Map.Entry<String, IndexedObservation> entry : state.entriesByKey.entrySet()) {
            IndexedObservation indexed = entry.getValue();
            ExplorationObservation obs = indexed.observation;
            if (filterKindOrNull != null && obs.kind() != filterKindOrNull) {
                continue;
            }
            int tier = retentionTier(obs);
            long lastMs = obs.lastObservedAtMs();
            long seq = indexed.touchSequence;
            if (bestKey == null
                    || tier < bestTier
                    || (tier == bestTier && lastMs < bestLastObservedMs)
                    || (tier == bestTier && lastMs == bestLastObservedMs && seq < bestTouchSeq)) {
                bestKey = entry.getKey();
                bestTier = tier;
                bestLastObservedMs = lastMs;
                bestTouchSeq = seq;
            }
        }
        return bestKey;
    }

    static int retentionTier(ExplorationObservation obs) {
        if (obs == null) {
            return 0;
        }
        ObservationKind kind = obs.kind();
        EncounterState state = obs.encounterState();
        String idLow = obs.registryId().toLowerCase(Locale.ROOT);
        String noteLow = obs.note().toLowerCase(Locale.ROOT);
        boolean isRoutine = isRoutineLowImportanceId(idLow)
                || noteLow.contains("routine_low_importance")
                || noteLow.contains("routine_item");
        boolean isHighImportance = containsAny(idLow, HIGH_IMPORTANCE_TOKENS)
                || noteLow.contains("rare")
                || noteLow.contains("high_importance")
                || noteLow.contains("boss");

        if (kind == ObservationKind.STRUCTURE_OBSERVED) {
            if (state == EncounterState.VISITED) {
                return 5;
            }
            if (state == EncounterState.COMPLETED_UNKNOWN) {
                return 4;
            }
            return isHighImportance ? 3 : 2;
        }
        if (kind == ObservationKind.BIOME_VISITED || kind == ObservationKind.LANDMARK_OBSERVED) {
            return state == EncounterState.VISITED ? 4 : (state == EncounterState.COMPLETED_UNKNOWN ? 4 : 2);
        }
        if (kind == ObservationKind.ENTITY_ENCOUNTERED) {
            if (state == EncounterState.VISITED) {
                return 4;
            }
            return isHighImportance ? 3 : 2;
        }
        // ITEM_OBSERVED or BLOCK_OBSERVED
        if (isRoutine && state == EncounterState.OBSERVED) {
            return 0;
        }
        if (isHighImportance) {
            return 3;
        }
        return state == EncounterState.VISITED ? 3 : 1;
    }

    private ExplorationObservation sanitizeAndVerifyPublic(
            ExplorationObservation raw, long fallbackNowMs, boolean preserveCounts) {
        if (raw == null || raw.visibility() != VisibilityLevel.PUBLIC) {
            return null;
        }
        String registryId = raw.registryId();
        String displayName = sanitizeUntrustedText(raw.displayName(), 160);
        if (registryId.isBlank()) {
            if (raw.kind() == ObservationKind.LANDMARK_OBSERVED && !displayName.isBlank()) {
                registryId = "landmark:" + slugify(displayName);
            } else {
                return null;
            }
        }
        String modId = raw.modId();
        if (modId.isBlank()) {
            int colon = registryId.indexOf(':');
            if (colon > 0) {
                modId = registryId.substring(0, colon);
            }
        }
        String dimension = raw.dimension().isBlank() ? "unknown" : raw.dimension();
        String note = sanitizeUntrustedText(raw.note(), 160);
        if ((raw.kind() == ObservationKind.STRUCTURE_OBSERVED
                        || raw.kind() == ObservationKind.LANDMARK_OBSERVED)
                && raw.encounterState() == EncounterState.VISITED
                && note.isEmpty()) {
            note = "completion_unknown";
        }

        long firstMs = raw.firstObservedAtMs() > 0L ? raw.firstObservedAtMs() : fallbackNowMs;
        long lastMs = raw.lastObservedAtMs() > 0L ? raw.lastObservedAtMs() : firstMs;
        if (lastMs < firstMs) {
            lastMs = firstMs;
        }
        int count = preserveCounts ? Math.max(1, raw.observationCount()) : Math.max(1, raw.observationCount());

        ExplorationObservation clean = new ExplorationObservation(
                raw.kind(),
                registryId,
                displayName,
                modId,
                dimension,
                raw.biomeId(),
                raw.encounterState(),
                VisibilityLevel.PUBLIC,
                firstMs,
                lastMs,
                count,
                note,
                raw.attribution(),
                raw.witnessedCompanionId());

        if (!isPublicAllowed(clean)) {
            return null;
        }
        return clean;
    }

    private boolean isPublicAllowed(ExplorationObservation obs) {
        if (obs == null || obs.visibility() != VisibilityLevel.PUBLIC || obs.registryId().isBlank()) {
            return false;
        }
        String restrictedReason = detectRestrictedProvenance(obs);
        if (!restrictedReason.isEmpty()) {
            return false;
        }
        if (visibilityPolicy != null) {
            VisibilityLevel level = visibilityPolicy.classifyProgression(ProgressionEntry.publicEntry(
                    obs.registryId(),
                    obs.modId().isBlank() ? "minecraft" : obs.modId(),
                    obs.displayName().isBlank() ? obs.registryId() : obs.displayName(),
                    obs.note(),
                    false,
                    List.of(),
                    List.of()));
            return level == VisibilityLevel.PUBLIC;
        }
        return true;
    }

    private static String detectRestrictedProvenance(ExplorationObservation obs) {
        String noteLow = obs.note().toLowerCase(Locale.ROOT);
        for (String marker : RESTRICTED_PROVENANCE_MARKERS) {
            if (noteLow.contains(marker)) {
                return marker;
            }
        }
        String idLow = obs.registryId().toLowerCase(Locale.ROOT);
        if (idLow.contains("unopened_loot") || idLow.contains("unexplored_structure")) {
            return "restricted_registry_marker";
        }
        return "";
    }

    private static ExplorationObservation mergeObservations(
            ExplorationObservation existing, ExplorationObservation incoming) {
        long firstMs = Math.min(existing.firstObservedAtMs(), incoming.firstObservedAtMs());
        long lastMs = Math.max(existing.lastObservedAtMs(), incoming.lastObservedAtMs());
        int mergedCount = safeAddCount(existing.observationCount(), incoming.observationCount());
        EncounterState mergedState = mergeEncounterState(existing.encounterState(), incoming.encounterState());
        String displayName = incoming.displayName().isBlank() ? existing.displayName() : incoming.displayName();
        String modId = incoming.modId().isBlank() ? existing.modId() : incoming.modId();
        String biomeId = incoming.biomeId().isBlank() ? existing.biomeId() : incoming.biomeId();
        String note = mergeNote(existing.note(), incoming.note(), existing.kind(), mergedState);
        MemoryAttribution mergedAttribution = mergeAttribution(existing.attribution(), incoming.attribution());
        String mergedWitnesses = mergedAttribution == MemoryAttribution.WITNESSED_JOINTLY
                ? ExplorationObservation.mergeWitnessedCompanionIds(
                        existing.witnessedCompanionId(), incoming.witnessedCompanionId())
                : "";

        return new ExplorationObservation(
                existing.kind(),
                existing.registryId(),
                displayName,
                modId,
                existing.dimension(),
                biomeId,
                mergedState,
                VisibilityLevel.PUBLIC,
                firstMs,
                lastMs,
                mergedCount,
                note,
                mergedAttribution,
                mergedWitnesses);
    }

    private static ExplorationObservation chooseNewerOrHigherPriority(
            ExplorationObservation existing, ExplorationObservation candidate) {
        long firstMs = Math.min(existing.firstObservedAtMs(), candidate.firstObservedAtMs());
        long lastMs = Math.max(existing.lastObservedAtMs(), candidate.lastObservedAtMs());
        int count = Math.max(existing.observationCount(), candidate.observationCount());
        EncounterState mergedState = mergeEncounterState(existing.encounterState(), candidate.encounterState());
        ExplorationObservation newer = candidate.lastObservedAtMs() >= existing.lastObservedAtMs() ? candidate : existing;
        ExplorationObservation older = newer == candidate ? existing : candidate;
        String displayName = newer.displayName().isBlank() ? older.displayName() : newer.displayName();
        String modId = newer.modId().isBlank() ? older.modId() : newer.modId();
        String biomeId = newer.biomeId().isBlank() ? older.biomeId() : newer.biomeId();
        String note = mergeNote(older.note(), newer.note(), existing.kind(), mergedState);
        MemoryAttribution mergedAttribution = mergeAttribution(existing.attribution(), candidate.attribution());
        String mergedWitnesses = mergedAttribution == MemoryAttribution.WITNESSED_JOINTLY
                ? ExplorationObservation.mergeWitnessedCompanionIds(
                        existing.witnessedCompanionId(), candidate.witnessedCompanionId())
                : "";

        return new ExplorationObservation(
                existing.kind(),
                existing.registryId(),
                displayName,
                modId,
                existing.dimension(),
                biomeId,
                mergedState,
                VisibilityLevel.PUBLIC,
                firstMs,
                lastMs,
                count,
                note,
                mergedAttribution,
                mergedWitnesses);
    }

    private static MemoryAttribution mergeAttribution(MemoryAttribution first, MemoryAttribution second) {
        if (first == MemoryAttribution.WITNESSED_JOINTLY || second == MemoryAttribution.WITNESSED_JOINTLY) {
            return MemoryAttribution.WITNESSED_JOINTLY;
        }
        if (first == MemoryAttribution.PLAYER_REPORTED || second == MemoryAttribution.PLAYER_REPORTED) {
            return MemoryAttribution.PLAYER_REPORTED;
        }
        if (first == MemoryAttribution.UNSEEN || second == MemoryAttribution.UNSEEN) {
            return MemoryAttribution.UNSEEN;
        }
        if (first == MemoryAttribution.INFERRED || second == MemoryAttribution.INFERRED) {
            return MemoryAttribution.INFERRED;
        }
        return MemoryAttribution.NONE;
    }

    private static EncounterState mergeEncounterState(
            EncounterState existing, EncounterState incoming) {
        if (existing == EncounterState.VISITED || incoming == EncounterState.VISITED) {
            return EncounterState.VISITED;
        }
        if (existing == EncounterState.COMPLETED_UNKNOWN
                || incoming == EncounterState.COMPLETED_UNKNOWN) {
            return EncounterState.COMPLETED_UNKNOWN;
        }
        return EncounterState.OBSERVED;
    }

    private static String mergeNote(
            String existingNote, String incomingNote, ObservationKind kind, EncounterState mergedState) {
        String base = incomingNote.isBlank() ? existingNote : incomingNote;
        boolean structureLike = kind == ObservationKind.STRUCTURE_OBSERVED
                || kind == ObservationKind.LANDMARK_OBSERVED;
        boolean hadCompletionUnknown = existingNote.contains("completion_unknown")
                || incomingNote.contains("completion_unknown");
        if (structureLike && (mergedState == EncounterState.VISITED || hadCompletionUnknown)) {
            if (base.isEmpty()) {
                return "completion_unknown";
            }
            if (!base.contains("completion_unknown")) {
                String combined = base + ";completion_unknown";
                return combined.length() <= 160 ? combined : "completion_unknown";
            }
        }
        return base;
    }

    private static int safeAddCount(int a, int b) {
        long sum = (long) Math.max(1, a) + (long) Math.max(1, b);
        return (int) Math.min(999_999L, sum);
    }

    static boolean isValidScope(SessionContext session) {
        return session != null
                && session.saveId() != null
                && !session.saveId().isBlank()
                && session.playerUuid() != null
                && !session.playerUuid().isBlank();
    }

    private static String sanitizeUntrustedText(String raw, int maxLen) {
        String clean = InstalledModMetadata.sanitizeInline(raw, maxLen);
        if (clean.isEmpty()) {
            return "";
        }
        for (Pattern pat : UNTRUSTED_INJECTION_PATTERNS) {
            clean = pat.matcher(clean).replaceAll("[UNTRUSTED_TEXT_REDACTED]");
        }
        String low = clean.toLowerCase(Locale.ROOT);
        if (low.contains("file://")
                || low.contains(":\\users\\")
                || low.contains("/home/")
                || low.contains("/users/")
                || low.contains("sk-")
                || low.contains("bearer ")) {
            return "[redacted]";
        }
        return InstalledModMetadata.sanitizeInline(clean, maxLen);
    }

    private static String slugify(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]+", "_");
        lower = lower.replaceAll("^_+|_+$", "");
        if (lower.isEmpty()) {
            return "unnamed";
        }
        return lower.length() <= 80 ? lower : lower.substring(0, 80);
    }

    private static boolean containsAny(String haystack, List<String> tokens) {
        for (String tok : tokens) {
            if (haystack.contains(tok)) {
                return true;
            }
        }
        return false;
    }

    public record ScopedObservationBatch(
            String saveId, String playerUuid, List<ExplorationObservation> observations) {}

    private record ScopeKey(String saveId, String playerUuid) {
        static ScopeKey from(SessionContext session) {
            return new ScopeKey(session.saveId().trim(), session.playerUuid().trim());
        }
    }

    private static final class IndexedObservation {
        final ExplorationObservation observation;
        final long touchSequence;

        IndexedObservation(ExplorationObservation observation, long touchSequence) {
            this.observation = observation;
            this.touchSequence = touchSequence;
        }
    }

    private static final class ScopeState {
        final Map<String, IndexedObservation> entriesByKey = new LinkedHashMap<>();
        long touchCounter = 0L;
        long evictedCount = 0L;
    }
}
