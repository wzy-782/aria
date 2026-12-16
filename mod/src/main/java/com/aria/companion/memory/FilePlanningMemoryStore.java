package com.aria.companion.memory;

import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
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
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java 21 save- and player-isolated implementation of {@link PlanningMemoryPort}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Strict {@code (saveId, playerUuid)} isolation via deterministic SHA-256 scoped filenames
 *       under {@code storageRootDir}; blank {@code saveId} or {@code playerUuid} is rejected fail-closed.</li>
 *   <li>Versioned JSON persistence ({@code schema_version = 1}) storing ONLY explicit player-stated
 *       preferences, confirmed persisted goals, and optional minimal home coordinates
 *       ({@code dimension, x, y, z}); ephemeral proposals and full chat transcripts are NEVER persisted.</li>
 *   <li>Atomic temp-file + move writes with automatic corrupt-file quarantine ({@code .corrupt-<ts>})
 *       and clean empty recovery without crashing or affecting any other save/player.</li>
 *   <li>Session-only ephemeral proposal buffer keyed by {@code (saveId, playerUuid, sessionId)}
 *       and strict write guard ({@link PlanPersistenceGuard}) rejecting stale, cancelled,
 *       unconfirmed, or silently-overwriting mutations with zero disk writes.</li>
 * </ul>
 */
public final class FilePlanningMemoryStore implements PlanningMemoryPort {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.memory.planning");
    private static final int MAX_PREFIX_SAVE_LEN = 20;
    private static final int MAX_PREFIX_PLAYER_LEN = 16;

    private final Path storageRootDir;
    private final Clock clock;
    private final ConcurrentHashMap<ScopeKey, Object> scopeLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ScopeKey, PlanningMemoryCodec.DurableScopeData> inMemoryDurable =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<SessionProposalKey, SessionProposalState> sessionProposals =
            new ConcurrentHashMap<>();

    public FilePlanningMemoryStore(Path storageRootDir) {
        this(Objects.requireNonNull(storageRootDir, "storageRootDir"), Clock.systemUTC());
    }

    FilePlanningMemoryStore(Path storageRootDir, Clock clock) {
        this.storageRootDir = storageRootDir == null ? null : storageRootDir.toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static FilePlanningMemoryStore inMemory() {
        return new FilePlanningMemoryStore(null, Clock.systemUTC());
    }

    static FilePlanningMemoryStore inMemory(Clock clock) {
        return new FilePlanningMemoryStore(null, clock);
    }

    public boolean isInMemoryOnly() {
        return storageRootDir == null;
    }

    public Optional<Path> storageRootDir() {
        return Optional.ofNullable(storageRootDir);
    }

    /**
     * Derives the deterministic isolated JSON file path for a valid {@code (saveId, playerUuid)} scope.
     *
     * @throws IllegalArgumentException if {@code saveId} or {@code playerUuid} is null or blank
     */
    public Optional<Path> storageFileFor(String saveId, String playerUuid) {
        ScopeKey key = requireValidScopeKey(saveId, playerUuid);
        if (storageRootDir == null) {
            return Optional.empty();
        }
        return Optional.of(resolveScopePath(key));
    }

    public Optional<Path> storageFileFor(SessionContext session) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        return storageFileFor(session.saveId(), session.playerUuid());
    }

    @Override
    public SavePlayerPlanningSnapshot loadSnapshot(SessionContext session) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return new SavePlayerPlanningSnapshot(
                    "",
                    "",
                    PlayerPreferenceProfile.empty("aria"),
                    List.of(),
                    null,
                    null,
                    false,
                    PlanPersistenceGuard.REASON_INVALID_SESSION);
        }
        ScopeKey scopeKey = ScopeKey.from(session);
        LoadedDurable loaded;
        synchronized (lockFor(scopeKey)) {
            loaded = loadDurableLocked(scopeKey);
        }
        SessionProposalState proposals = PlanPersistenceGuard.isValidFullSession(session)
                ? sessionProposals.get(SessionProposalKey.from(session))
                : null;
        return new SavePlayerPlanningSnapshot(
                scopeKey.saveId(),
                scopeKey.playerUuid(),
                loaded.data().preferences(),
                loaded.data().persistedGoals(),
                proposals,
                loaded.data().homeOrNull(),
                loaded.recoveredFromCorruption(),
                loaded.loadWarning());
    }

    @Override
    public Optional<SessionProposalState> getSessionProposals(SessionContext session) {
        if (!PlanPersistenceGuard.isValidFullSession(session)) {
            return Optional.empty();
        }
        return Optional.ofNullable(sessionProposals.get(SessionProposalKey.from(session)));
    }

    @Override
    public void recordSessionProposals(SessionContext session, SessionProposalState proposals) {
        if (!PlanPersistenceGuard.isValidFullSession(session) || proposals == null) {
            return;
        }
        if (!proposals.matchesScope(session)) {
            LOGGER.warn(
                    "Rejected cross-scope session proposals for session={} save={} player={}",
                    session.sessionId(),
                    session.saveId(),
                    session.playerUuid());
            return;
        }
        SessionProposalKey key = SessionProposalKey.from(session);
        if (proposals.displayedRoutes().isEmpty()) {
            sessionProposals.remove(key);
        } else {
            sessionProposals.put(key, proposals);
        }
    }

    @Override
    public void clearSessionProposals(SessionContext session) {
        if (!PlanPersistenceGuard.isValidFullSession(session)) {
            return;
        }
        sessionProposals.remove(SessionProposalKey.from(session));
    }

    @Override
    public SelectionResolution resolvePlayerSelection(
            SessionContext session, String playerMessage, String explicitRouteIdOrNull) {
        if (!PlanPersistenceGuard.isValidFullSession(session)) {
            return SelectionResolution.noActiveProposals();
        }
        SessionProposalState active = sessionProposals.get(SessionProposalKey.from(session));
        return ProposalSelectionResolver.resolve(active, playerMessage, explicitRouteIdOrNull);
    }

    @Override
    public MemoryMutationOutcome applyGuardedMutation(
            SessionContext session,
            PendingMemoryMutation mutation,
            boolean turnStillCurrentAndUninterrupted) {
        if (!turnStillCurrentAndUninterrupted) {
            return MemoryMutationOutcome.rejected(PlanPersistenceGuard.REASON_TURN_INTERRUPTED);
        }
        if (mutation == null) {
            return MemoryMutationOutcome.rejected(PlanPersistenceGuard.REASON_MUTATION_NULL);
        }
        if (!PlanPersistenceGuard.isValidFullSession(session)) {
            return MemoryMutationOutcome.rejected(PlanPersistenceGuard.REASON_INVALID_SESSION);
        }

        ScopeKey scopeKey = ScopeKey.from(session);
        synchronized (lockFor(scopeKey)) {
            PlanningMemoryCodec.DurableScopeData currentDurable = mutation.hasDurableMutation()
                    ? loadDurableLocked(scopeKey).data()
                    : PlanningMemoryCodec.DurableScopeData.empty();

            long nowMs = Math.max(1L, clock.millis());
            PlanPersistenceGuard.GuardDecision decision = PlanPersistenceGuard.evaluate(
                    session, mutation, true, currentDurable, nowMs);

            if (!decision.allowed()) {
                return MemoryMutationOutcome.rejected(decision.rejectionReason());
            }

            if (decision.durableWriteNeeded()) {
                try {
                    saveDurableLocked(scopeKey, decision.nextDurable());
                } catch (IOException ex) {
                    LOGGER.warn(
                            "Failed to persist guarded planning memory mutation for save={} player={}: {}",
                            scopeKey.saveId(),
                            scopeKey.playerUuid(),
                            ex.getMessage());
                    return MemoryMutationOutcome.rejected("storage_write_failed");
                }
            }

            if (decision.updateSessionProposals()) {
                SessionProposalKey proposalKey = SessionProposalKey.from(session);
                SessionProposalState next = decision.nextSessionProposals();
                if (next == null || next.displayedRoutes().isEmpty()) {
                    sessionProposals.remove(proposalKey);
                } else {
                    sessionProposals.put(proposalKey, next);
                }
            }

            return MemoryMutationOutcome.applied(decision.durableWriteNeeded(), decision.persistedGoalId());
        }
    }

    @Override
    public void onSessionEnded(SessionContext session) {
        clearSessionProposals(session);
    }

    @Override
    public Optional<HomeCoordinate> getHome(SessionContext session) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return Optional.empty();
        }
        ScopeKey scopeKey = ScopeKey.from(session);
        synchronized (lockFor(scopeKey)) {
            return Optional.ofNullable(loadDurableLocked(scopeKey).data().homeOrNull());
        }
    }

    @Override
    public void setHome(SessionContext session, HomeCoordinate home) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            LOGGER.warn("Rejected setHome call with blank or null (saveId, playerUuid) scope.");
            return;
        }
        ScopeKey scopeKey = ScopeKey.from(session);
        synchronized (lockFor(scopeKey)) {
            PlanningMemoryCodec.DurableScopeData current = loadDurableLocked(scopeKey).data();
            long nowMs = Math.max(1L, clock.millis());
            PlanningMemoryCodec.DurableScopeData updated = new PlanningMemoryCodec.DurableScopeData(
                    current.preferences(),
                    current.persistedGoals(),
                    home,
                    Math.max(nowMs, current.updatedAtMs()));
            try {
                saveDurableLocked(scopeKey, updated);
            } catch (IOException ex) {
                LOGGER.warn(
                        "Failed to persist home coordinate for save={} player={}: {}",
                        scopeKey.saveId(),
                        scopeKey.playerUuid(),
                        ex.getMessage());
            }
        }
    }

    private LoadedDurable loadDurableLocked(ScopeKey scopeKey) {
        if (storageRootDir == null) {
            PlanningMemoryCodec.DurableScopeData existing =
                    inMemoryDurable.getOrDefault(scopeKey, PlanningMemoryCodec.DurableScopeData.empty());
            return new LoadedDurable(existing, false, "");
        }
        Path file = resolveScopePath(scopeKey);
        if (!Files.exists(file)) {
            return new LoadedDurable(PlanningMemoryCodec.DurableScopeData.empty(), false, "");
        }
        try {
            if (!Files.isRegularFile(file)) {
                String quarantineNote = quarantineCorruptFile(file, "not_a_regular_file");
                return new LoadedDurable(PlanningMemoryCodec.DurableScopeData.empty(), true, quarantineNote);
            }
            long size = Files.size(file);
            if (size <= 0L || size > PlanningMemoryCodec.MAX_MEMORY_FILE_BYTES) {
                String reason = size <= 0L ? "empty_file" : "file_exceeds_max_size:" + size;
                String quarantineNote = quarantineCorruptFile(file, reason);
                return new LoadedDurable(PlanningMemoryCodec.DurableScopeData.empty(), true, quarantineNote);
            }
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            PlanningMemoryCodec.DurableScopeData parsed =
                    PlanningMemoryCodec.deserialize(raw, scopeKey.saveId(), scopeKey.playerUuid());
            return new LoadedDurable(parsed, false, "");
        } catch (PlanningMemoryCodec.CorruptMemoryException ex) {
            String quarantineNote = quarantineCorruptFile(file, ex.getMessage());
            return new LoadedDurable(PlanningMemoryCodec.DurableScopeData.empty(), true, quarantineNote);
        } catch (IOException ex) {
            String quarantineNote = quarantineCorruptFile(file, "io_error:" + ex.getMessage());
            return new LoadedDurable(PlanningMemoryCodec.DurableScopeData.empty(), true, quarantineNote);
        }
    }

    private void saveDurableLocked(ScopeKey scopeKey, PlanningMemoryCodec.DurableScopeData data) throws IOException {
        if (storageRootDir == null) {
            inMemoryDurable.put(scopeKey, data);
            return;
        }
        Path targetFile = resolveScopePath(scopeKey);
        Path parent = targetFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String serialized = PlanningMemoryCodec.serialize(scopeKey.saveId(), scopeKey.playerUuid(), data);
        Path tmpFile = (parent == null ? Path.of(".") : parent)
                .resolve(targetFile.getFileName().toString() + ".tmp." + UUID.randomUUID());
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
                Files.move(tmpFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(tmpFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp file.
                }
            }
        }
    }

    private String quarantineCorruptFile(Path corruptFile, String detail) {
        long ts = Math.max(1L, clock.millis());
        Path parent = corruptFile.getParent();
        String baseName = corruptFile.getFileName().toString() + ".corrupt-" + ts;
        Path quarantinePath = parent == null ? Path.of(baseName) : parent.resolve(baseName);
        if (Files.exists(quarantinePath)) {
            String uniqueName = baseName + "-" + UUID.randomUUID().toString().substring(0, 8);
            quarantinePath = parent == null ? Path.of(uniqueName) : parent.resolve(uniqueName);
        }

        String safeDetail = detail == null ? "corrupt_json" : detail.trim();
        try {
            try {
                Files.move(
                        corruptFile,
                        quarantinePath,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(corruptFile, quarantinePath, StandardCopyOption.REPLACE_EXISTING);
            }
            LOGGER.warn(
                    "Quarantined corrupted planning memory file {} -> {} ({})",
                    corruptFile.getFileName(),
                    quarantinePath.getFileName(),
                    safeDetail);
            return "recovered_from_corrupt_memory:" + safeDetail + ";quarantined=" + quarantinePath.getFileName();
        } catch (IOException moveEx) {
            LOGGER.warn(
                    "Failed to quarantine corrupted planning memory file {} ({}): {}",
                    corruptFile.getFileName(),
                    safeDetail,
                    moveEx.getMessage());
            try {
                Files.deleteIfExists(corruptFile);
            } catch (IOException ignored) {
                // Keep fail-safe empty recovery even if filesystem prevents delete.
            }
            return "recovered_from_corrupt_memory:" + safeDetail + ";quarantine_failed";
        }
    }

    private Object lockFor(ScopeKey scopeKey) {
        return scopeLocks.computeIfAbsent(scopeKey, ignored -> new Object());
    }

    private Path resolveScopePath(ScopeKey scopeKey) {
        String filename = deriveScopeFileName(scopeKey.saveId(), scopeKey.playerUuid());
        Path resolved = storageRootDir.resolve(filename).normalize();
        if (!resolved.startsWith(storageRootDir)) {
            throw new IllegalStateException("Derived planning memory path escaped storageRootDir");
        }
        return resolved;
    }

    static String deriveScopeFileName(String saveId, String playerUuid) {
        ScopeKey key = requireValidScopeKey(saveId, playerUuid);
        String savePrefix = sanitizePrefix(key.saveId(), MAX_PREFIX_SAVE_LEN, "save");
        String playerPrefix = sanitizePrefix(key.playerUuid(), MAX_PREFIX_PLAYER_LEN, "player");
        String hash = sha256Hex(key.saveId() + "\u0000" + key.playerUuid());
        return "planning-" + savePrefix + "__" + playerPrefix + "__" + hash + ".json";
    }

    private static ScopeKey requireValidScopeKey(String saveId, String playerUuid) {
        if (!PlanPersistenceGuard.isValidScope(saveId, playerUuid)) {
            throw new IllegalArgumentException("saveId and playerUuid must be non-blank");
        }
        return new ScopeKey(saveId.trim(), playerUuid.trim());
    }

    private static String sanitizePrefix(String raw, int maxLen, String fallback) {
        String cleaned = raw.replaceAll("[^A-Za-z0-9_-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_+|_+$", "");
        if (cleaned.isEmpty()) {
            return fallback;
        }
        if (cleaned.length() > maxLen) {
            cleaned = cleaned.substring(0, maxLen).replaceAll("_+$", "");
        }
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JDK 21 runtime", ex);
        }
    }

    private record LoadedDurable(
            PlanningMemoryCodec.DurableScopeData data,
            boolean recoveredFromCorruption,
            String loadWarning) {}

    private record ScopeKey(String saveId, String playerUuid) {
        static ScopeKey from(SessionContext session) {
            return new ScopeKey(session.saveId().trim(), session.playerUuid().trim());
        }
    }

    private record SessionProposalKey(String saveId, String playerUuid, String sessionId) {
        static SessionProposalKey from(SessionContext session) {
            return new SessionProposalKey(
                    session.saveId().trim(), session.playerUuid().trim(), session.sessionId().trim());
        }
    }
}
