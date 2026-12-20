package com.aria.companion.memory;

import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.MemoryUpdateProposal;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnGameContextCapture;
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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java 21 durable, {@code (saveId, playerUuid, companionId)}-isolated {@link SharedMemoryPort}.
 *
 * <p>Writes zero bytes to disk when state is empty or unchanged, deletes the scope file when all
 * durable entries/state are withdrawn or rolled back, and quarantines corrupt files as
 * {@code .corrupt-<ts>}. Unconfirmed conversational proposals live strictly in memory.
 */
public final class FileSharedMemoryStore implements SharedMemoryPort {

    public static final String SUBDIR_NAME = "shared_memory";

    private static final Logger LOGGER = LoggerFactory.getLogger("aria.memory.shared");
    private static final int MAX_PREFIX_SAVE_LEN = 20;
    private static final int MAX_PREFIX_PLAYER_LEN = 16;
    private static final int PENDING_PROPOSAL_TTL_TURNS = 2;
    private static final long RECENT_WITNESSED_WINDOW_MS = 60_000L;
    private static final int MAX_ITEM_DISPLAY_CHARS = 80;

    private final Path storageRootDir;
    private final Clock clock;
    private final ConcurrentHashMap<ScopeKey, Object> scopeLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ScopeKey, SharedMemoryCodec.DurableData> inMemoryDurable =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ScopeKey, Long> scopeRevisions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ScopeKey, Long> clearedAtRevisions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ScopeKey, Boolean> activeDepartureCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ProposalKey, PendingProposal> pendingProposals =
            new ConcurrentHashMap<>();

    public FileSharedMemoryStore(Path storageRootDir) {
        this(Objects.requireNonNull(storageRootDir, "storageRootDir"), Clock.systemUTC());
    }

    FileSharedMemoryStore(Path storageRootDir, Clock clock) {
        this.storageRootDir = storageRootDir == null ? null : storageRootDir.toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static FileSharedMemoryStore underPlanningMemoryDir(Path planningMemoryDir) {
        Objects.requireNonNull(planningMemoryDir, "planningMemoryDir");
        return new FileSharedMemoryStore(planningMemoryDir.resolve(SUBDIR_NAME));
    }

    public static FileSharedMemoryStore inMemory() {
        return new FileSharedMemoryStore(null, Clock.systemUTC());
    }

    static FileSharedMemoryStore inMemory(Clock clock) {
        return new FileSharedMemoryStore(null, clock);
    }

    public Optional<Path> storageRootDir() {
        return Optional.ofNullable(storageRootDir);
    }

    public Optional<Path> storageFileFor(String saveId, String playerUuid, String companionId) {
        if (!PlanPersistenceGuard.isValidScope(saveId, playerUuid)) {
            throw new IllegalArgumentException("saveId and playerUuid must be non-blank");
        }
        if (storageRootDir == null) {
            return Optional.empty();
        }
        return Optional.of(resolveScopePath(new ScopeKey(
                saveId.trim(), playerUuid.trim(), normalizeCompanionId(companionId))));
    }

    @Override
    public ScopeSnapshot loadSnapshot(SessionContext session, String companionId) {
        String normalizedCompanion = normalizeCompanionId(companionId);
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return new ScopeSnapshot(
                    "", "", normalizedCompanion, 0, null, List.of(), 0L, false,
                    PlanPersistenceGuard.REASON_INVALID_SESSION);
        }
        ScopeKey key = ScopeKey.from(session, normalizedCompanion);
        LoadedDurable loaded;
        synchronized (lockFor(key)) {
            loaded = loadDurableLocked(key);
        }
        return toSnapshot(key, loaded.data(), loaded.recoveredFromCorruption(), loaded.loadWarning());
    }

    @Override
    public TurnMemoryContext prepareTurn(
            SessionContext session,
            String companionId,
            String playerMessage,
            TurnGameContextCapture gameContext,
            List<ExplorationObservation> witnessedObservations,
            long capturedAtMs) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return TurnMemoryContext.EMPTY;
        }
        String normalizedCompanion = normalizeCompanionId(companionId);
        ScopeKey key = ScopeKey.from(session, normalizedCompanion);
        SharedMemoryCodec.DurableData data;
        synchronized (lockFor(key)) {
            data = loadDurableLocked(key).data();
        }

        long nowMs = capturedAtMs > 0L ? capturedAtMs : clock.millis();
        long worldDay = gameContext == null ? -1L : gameContext.worldDay();
        String mode = gameContext == null ? "" : gameContext.companionMode();
        boolean currentlyStay = "STAY".equals(mode);
        boolean isReunionMode = !currentlyStay && !mode.isEmpty();
        DepartureState activeDeparture = data.activeDeparture();
        boolean wasSeparatedOrStay = currentlyStay || activeDeparture != null;
        boolean hasRecentWitnessed = hasRecentWitnessedEncounter(
                witnessedObservations, normalizedCompanion, nowMs);

        SharedMemoryEntry currentUnseen = detectUnseenHeldItem(
                activeDeparture, gameContext, witnessedObservations, normalizedCompanion, worldDay, nowMs, "turn-unseen");

        String reportSummary = SharedMemoryExtractor.extractPlayerReportedIncident(
                playerMessage, wasSeparatedOrStay, currentlyStay, hasRecentWitnessed);
        SharedMemoryEntry currentReport = reportSummary.isEmpty()
                ? null
                : new SharedMemoryEntry(
                        "turn-reported",
                        SharedMemoryEntry.Kind.PLAYER_REPORTED,
                        reportSummary,
                        "",
                        MemoryAttribution.PLAYER_REPORTED,
                        "",
                        worldDay,
                        nowMs,
                        true);

        SharedMemoryEntry departureNote = null;
        if (activeDeparture != null
                && !activeDeparture.departureNote().isEmpty()
                && (isReunionMode || currentUnseen != null || currentReport != null)) {
            departureNote = new SharedMemoryEntry(
                    "turn-departure",
                    SharedMemoryEntry.Kind.DEPARTURE_NOTE,
                    activeDeparture.departureNote(),
                    "",
                    MemoryAttribution.PLAYER_REPORTED,
                    "",
                    activeDeparture.departedWorldDay(),
                    activeDeparture.departedAtMs(),
                    true);
        }

        String heldItemId = extractPrimaryHeldItemId(gameContext);
        List<SharedMemoryEntry> recalled = SharedMemoryExtractor.selectRecalledMemories(
                playerMessage,
                heldItemId,
                currentUnseen,
                currentReport,
                departureNote,
                data.entries(),
                nowMs);
        return new TurnMemoryContext(recalled, data.witnessedRespawnCount(), reportSummary);
    }

    @Override
    public TurnUndoToken commitTurn(TurnCommitInput input) {
        if (input == null || !PlanPersistenceGuard.isValidScope(input.session())) {
            return TurnUndoToken.NONE;
        }
        SessionContext session = input.session();
        String normalizedCompanion = normalizeCompanionId(input.companionId());
        ScopeKey scopeKey = ScopeKey.from(session, normalizedCompanion);
        ProposalKey proposalKey = PlanPersistenceGuard.isValidFullSession(session)
                ? ProposalKey.from(session, normalizedCompanion)
                : null;

        // Run stateless privacy screening and bilingual extraction outside the scope lock.
        long nowMs = input.capturedAtMs() > 0L ? input.capturedAtMs() : Math.max(1L, clock.millis());
        TurnGameContextCapture gameContext = input.gameContext();
        long worldDay = gameContext == null ? -1L : gameContext.worldDay();
        String mode = gameContext == null ? "" : gameContext.companionMode();
        boolean currentlyStay = "STAY".equals(mode);
        boolean isReunionMode = !currentlyStay && !mode.isEmpty();
        boolean hasRecentWitnessed = hasRecentWitnessedEncounter(
                input.witnessedObservations(), normalizedCompanion, nowMs);
        List<String> knownIdsForStay = currentlyStay
                ? collectKnownItemIds(gameContext, input.witnessedObservations(), normalizedCompanion)
                : List.of();

        String rawMsg = input.playerMessage();
        boolean msgHasPii = SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent(rawMsg);
        String normMsg = msgHasPii ? "" : SharedMemoryPrivacyFilter.normalizeForInspection(rawMsg);
        boolean msgHedged = !msgHasPii && SharedMemoryExtractor.isHedgedOrIdleWish(normMsg);
        String departureNoteCandidate = (currentlyStay && !msgHasPii
                        && SharedMemoryExtractor.isSoloDepartureLine(normMsg))
                ? SharedMemoryPrivacyFilter.sanitizeForStorage(normMsg, MAX_DEPARTURE_NOTE_CHARS)
                : "";

        boolean isWithdrawal = !msgHasPii && SharedMemoryExtractor.isWithdrawal(normMsg);
        boolean isExplicitWithdrawal = isWithdrawal && SharedMemoryExtractor.isExplicitPlanWithdrawal(normMsg);
        String correction = isWithdrawal ? SharedMemoryExtractor.extractCorrectionClause(normMsg) : "";
        boolean isPlanCompletion = !msgHasPii && !isWithdrawal && SharedMemoryExtractor.isPlanCompletion(normMsg);
        boolean isExplicitCompletion = isPlanCompletion && SharedMemoryExtractor.isExplicitPlanCompletion(normMsg);
        Set<String> msgTokens = (isWithdrawal || isPlanCompletion)
                ? SharedMemoryExtractor.tokenize(normMsg)
                : Set.of();
        boolean isConfirmation = !msgHasPii && !isWithdrawal && !isPlanCompletion
                && SharedMemoryExtractor.isConfirmation(normMsg);
        String confirmationCue = isConfirmation
                ? SharedMemoryPrivacyFilter.sanitizeForStorage(normMsg, SharedMemoryEntry.MAX_CUE_CHARS)
                : "";
        String proposal = (!msgHasPii && !isWithdrawal && !isPlanCompletion)
                ? SharedMemoryExtractor.extractProposal(normMsg)
                : "";
        boolean hasStrongCommitment = !proposal.isEmpty() && SharedMemoryExtractor.hasStrongCommitment(normMsg);

        String reportIfSeparated = msgHasPii
                ? ""
                : SharedMemoryExtractor.extractPlayerReportedIncident(
                        normMsg, true, currentlyStay, hasRecentWitnessed);
        String reportIfNotSeparated = (msgHasPii || currentlyStay || reportIfSeparated.isEmpty())
                ? ""
                : SharedMemoryExtractor.extractPlayerReportedIncident(
                        normMsg, false, false, hasRecentWitnessed);

        List<PreparedModelUpdate> preparedUpdates = prepareModelUpdates(
                input, msgHasPii, msgHedged, currentlyStay, hasRecentWitnessed);

        synchronized (lockFor(scopeKey)) {
            SharedMemoryCodec.DurableData current = loadDurableLocked(scopeKey).data();
            PendingProposal prevPending = proposalKey == null ? null : pendingProposals.get(proposalKey);
            PendingProposal nextPending = prevPending;

            DepartureState currentDeparture = current.activeDeparture();
            DepartureState nextDeparture = currentDeparture;
            boolean wasSeparatedOrStay = currentlyStay || currentDeparture != null;

            List<SharedMemoryEntry> nextEntries = new ArrayList<>(current.entries());
            List<String> addedEntryIds = new ArrayList<>();
            List<SharedMemoryEntry> removedEntries = new ArrayList<>();

            // 1. Departure / reunion tracking (only writes when actually in STAY or separated).
            if (currentDeparture == null && currentlyStay) {
                nextDeparture = new DepartureState(knownIdsForStay, departureNoteCandidate, worldDay, nowMs);
            } else if (currentDeparture != null) {
                if (currentlyStay
                        && currentDeparture.departureNote().isEmpty()
                        && !departureNoteCandidate.isEmpty()) {
                    nextDeparture = new DepartureState(
                            currentDeparture.knownItemIds(),
                            departureNoteCandidate,
                            currentDeparture.departedWorldDay(),
                            currentDeparture.departedAtMs());
                }
                SharedMemoryEntry unseen = detectUnseenHeldItem(
                        currentDeparture,
                        gameContext,
                        input.witnessedObservations(),
                        normalizedCompanion,
                        worldDay,
                        nowMs,
                        newEntryId());
                if (unseen != null && !hasUnseenItem(nextEntries, unseen.itemId())) {
                    nextEntries.add(unseen);
                    addedEntryIds.add(unseen.id());
                }
                if (isReunionMode) {
                    nextDeparture = null;
                }
            }

            // 2. Deterministic bilingual conversational plans & player-reported incidents.
            boolean addedPlanThisTurn = false;
            boolean addedReportThisTurn = false;
            if (msgHasPii) {
                // Never persist any clause from a message containing real-life PII or secrets.
                nextPending = decayPending(prevPending);
            } else if (isWithdrawal) {
                boolean allowFallback = prevPending == null && isExplicitWithdrawal;
                removeMatchingPlans(nextEntries, msgTokens, allowFallback, removedEntries);
                nextPending = null;
                if (!correction.isEmpty()) {
                    addedPlanThisTurn = addPlanIfAbsent(nextEntries, addedEntryIds, correction, "", worldDay, nowMs);
                }
            } else if (isPlanCompletion) {
                removeMatchingPlans(nextEntries, msgTokens, isExplicitCompletion, removedEntries);
                nextPending = decayPending(prevPending);
            } else if (prevPending != null && isConfirmation) {
                addedPlanThisTurn = addPlanIfAbsent(
                        nextEntries, addedEntryIds, prevPending.summary(), confirmationCue, worldDay, nowMs);
                nextPending = null;
            } else if (!proposal.isEmpty()) {
                if (hasStrongCommitment) {
                    addedPlanThisTurn = addPlanIfAbsent(
                            nextEntries, addedEntryIds, proposal, "", worldDay, nowMs);
                    nextPending = null;
                } else {
                    nextPending = new PendingProposal(proposal, PENDING_PROPOSAL_TTL_TURNS);
                }
            } else {
                nextPending = decayPending(prevPending);
            }

            String report = wasSeparatedOrStay ? reportIfSeparated : reportIfNotSeparated;
            if (!report.isEmpty()) {
                addedReportThisTurn = addReportedIfAbsent(
                        nextEntries, addedEntryIds, report, worldDay, nowMs);
            }

            // 3. Optional validated model memory_updates (never WITNESSED_JOINTLY).
            for (PreparedModelUpdate update : preparedUpdates) {
                switch (update.op()) {
                    case ADD_PLAN -> {
                        if (!addedPlanThisTurn
                                && addPlanIfAbsent(nextEntries, addedEntryIds,
                                        update.summary(), update.cue(), worldDay, nowMs)) {
                            addedPlanThisTurn = true;
                            nextPending = null;
                        }
                    }
                    case ADD_REPORTED -> {
                        if (!addedReportThisTurn
                                && addReportedIfAbsent(nextEntries, addedEntryIds,
                                        update.summary(), worldDay, nowMs)) {
                            addedReportThisTurn = true;
                        }
                    }
                    case WITHDRAW_PLAN, COMPLETE_PLAN ->
                            removeMatchingPlans(nextEntries, update.queryTokens(), false, removedEntries);
                }
            }

            evictIfNeeded(nextEntries);

            SharedMemoryCodec.DurableData candidate = new SharedMemoryCodec.DurableData(
                    current.witnessedRespawnCount(),
                    nextDeparture,
                    nextEntries,
                    Math.max(nowMs, current.updatedAtMs()));

            boolean durableChanged = !current.sameContent(candidate);
            long newRevision = scopeRevisions.getOrDefault(scopeKey, 0L);
            if (durableChanged) {
                try {
                    writeOrDeleteLocked(scopeKey, candidate);
                    newRevision = newRevision + 1L;
                    scopeRevisions.put(scopeKey, newRevision);
                } catch (IOException ex) {
                    LOGGER.warn("Failed to persist shared memory for scope {}: {}",
                            scopeKey.companionId(), ex.getMessage());
                    durableChanged = false;
                }
            }

            boolean pendingChanged = proposalKey != null && !Objects.equals(prevPending, nextPending);
            if (pendingChanged) {
                if (nextPending == null) {
                    pendingProposals.remove(proposalKey);
                } else {
                    pendingProposals.put(proposalKey, nextPending);
                }
            }

            if (!durableChanged && !pendingChanged) {
                return TurnUndoToken.NONE;
            }
            return new TurnUndoToken(
                    scopeKey.saveId(),
                    scopeKey.playerUuid(),
                    proposalKey == null ? "" : proposalKey.sessionId(),
                    scopeKey.companionId(),
                    input.requestId(),
                    newRevision,
                    durableChanged,
                    durableChanged ? toSnapshot(scopeKey, current, false, "") : null,
                    durableChanged ? addedEntryIds : List.of(),
                    pendingChanged,
                    prevPending == null ? null : prevPending.summary(),
                    prevPending == null ? 0 : prevPending.turnsLeft(),
                    nextPending == null ? null : nextPending.summary(),
                    nextPending == null ? 0 : nextPending.turnsLeft(),
                    durableChanged ? removedEntries : List.of(),
                    durableChanged ? nextDeparture : null);
        }
    }

    @Override
    public void rollbackTurn(TurnUndoToken token) {
        if (token == null || !token.hasEffect()
                || !PlanPersistenceGuard.isValidScope(token.saveId(), token.playerUuid())) {
            return;
        }
        ScopeKey scopeKey = new ScopeKey(
                token.saveId().trim(),
                token.playerUuid().trim(),
                normalizeCompanionId(token.companionId()));
        synchronized (lockFor(scopeKey)) {
            // Block stale pre-clear tokens from restoring durable state, removed entries, or pending proposals.
            long clearedAt = clearedAtRevisions.getOrDefault(scopeKey, 0L);
            if (clearedAt > 0L && token.revision() < clearedAt) {
                return;
            }
            if (token.durableChanged()) {
                long currentRev = scopeRevisions.getOrDefault(scopeKey, 0L);
                try {
                    if (currentRev == token.revision() && token.previousSnapshot() != null) {
                        ScopeSnapshot prev = token.previousSnapshot();
                        SharedMemoryCodec.DurableData restored = new SharedMemoryCodec.DurableData(
                                prev.witnessedRespawnCount(),
                                prev.activeDeparture(),
                                prev.entries(),
                                prev.updatedAtMs());
                        writeOrDeleteLocked(scopeKey, restored);
                        scopeRevisions.put(scopeKey, currentRev + 1L);
                    } else {
                        DepartureState prevDeparture = token.previousSnapshot() == null
                                ? null
                                : token.previousSnapshot().activeDeparture();
                        boolean departureChanged = token.previousSnapshot() != null
                                && !Objects.equals(prevDeparture, token.nextDeparture());
                        if (!token.addedEntryIds().isEmpty()
                                || !token.removedEntries().isEmpty()
                                || departureChanged) {
                            SharedMemoryCodec.DurableData current = loadDurableLocked(scopeKey).data();
                            Set<String> toRemove = token.addedEntryIds().isEmpty()
                                    ? Set.of()
                                    : Set.copyOf(token.addedEntryIds());
                            List<SharedMemoryEntry> updatedEntries = new ArrayList<>(current.entries().size());
                            Set<String> presentIds = new LinkedHashSet<>();
                            boolean changed = false;
                            for (SharedMemoryEntry entry : current.entries()) {
                                if (toRemove.contains(entry.id())) {
                                    changed = true;
                                } else {
                                    updatedEntries.add(entry);
                                    presentIds.add(entry.id());
                                }
                            }
                            for (SharedMemoryEntry removed : token.removedEntries()) {
                                if (removed != null
                                        && !toRemove.contains(removed.id())
                                        && !presentIds.contains(removed.id())
                                        && updatedEntries.size() < MAX_ENTRIES_PER_SCOPE) {
                                    updatedEntries.add(removed);
                                    presentIds.add(removed.id());
                                    changed = true;
                                }
                            }
                            DepartureState updatedDeparture = current.activeDeparture();
                            if (departureChanged
                                    && Objects.equals(current.activeDeparture(), token.nextDeparture())) {
                                updatedDeparture = prevDeparture;
                                changed = true;
                            }
                            if (changed) {
                                SharedMemoryCodec.DurableData updated = new SharedMemoryCodec.DurableData(
                                        current.witnessedRespawnCount(),
                                        updatedDeparture,
                                        updatedEntries,
                                        Math.max(current.updatedAtMs(), clock.millis()));
                                writeOrDeleteLocked(scopeKey, updated);
                                scopeRevisions.put(scopeKey, currentRev + 1L);
                            }
                        }
                    }
                } catch (IOException ex) {
                    LOGGER.warn("Failed to roll back shared memory for request {}: {}",
                            token.requestId(), ex.getMessage());
                }
            }

            if (token.pendingProposalChanged() && !token.sessionId().isBlank()) {
                ProposalKey proposalKey = new ProposalKey(
                        scopeKey.saveId(), scopeKey.playerUuid(), token.sessionId().trim(), scopeKey.companionId());
                PendingProposal expected = token.nextPendingProposal() == null
                        ? null
                        : new PendingProposal(token.nextPendingProposal(), token.nextPendingTurnsLeft());
                PendingProposal actual = pendingProposals.get(proposalKey);
                if (Objects.equals(actual, expected)) {
                    if (token.previousPendingProposal() == null) {
                        pendingProposals.remove(proposalKey);
                    } else {
                        pendingProposals.put(proposalKey, new PendingProposal(
                                token.previousPendingProposal(), token.previousPendingTurnsLeft()));
                    }
                }
            }
        }
    }

    @Override
    public boolean recordDepartureIfAbsent(
            SessionContext session,
            String companionId,
            List<String> knownItemIds,
            String departureNote,
            long gameTimeTicks,
            long nowMs) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return false;
        }
        ScopeKey scopeKey = ScopeKey.from(session, normalizeCompanionId(companionId));
        if (Boolean.TRUE.equals(activeDepartureCache.get(scopeKey))) {
            return false;
        }
        String cleanNote = (departureNote == null || departureNote.isBlank())
                ? ""
                : SharedMemoryPrivacyFilter.sanitizeForStorage(departureNote, MAX_DEPARTURE_NOTE_CHARS);
        synchronized (lockFor(scopeKey)) {
            if (Boolean.TRUE.equals(activeDepartureCache.get(scopeKey))) {
                return false;
            }
            SharedMemoryCodec.DurableData current = loadDurableLocked(scopeKey).data();
            if (current.activeDeparture() != null) {
                return false;
            }
            long effectiveNow = nowMs > 0L ? nowMs : Math.max(1L, clock.millis());
            long worldDay = gameTimeTicks < 0L ? -1L : gameTimeTicks / TurnGameContextCapture.TICKS_PER_WORLD_DAY;
            DepartureState dep = new DepartureState(knownItemIds, cleanNote, worldDay, effectiveNow);
            SharedMemoryCodec.DurableData next = new SharedMemoryCodec.DurableData(
                    current.witnessedRespawnCount(),
                    dep,
                    current.entries(),
                    Math.max(effectiveNow, current.updatedAtMs()));
            try {
                writeOrDeleteLocked(scopeKey, next);
                scopeRevisions.merge(scopeKey, 1L, Long::sum);
                return true;
            } catch (IOException ex) {
                LOGGER.warn("Failed to record departure state for {}: {}", scopeKey.companionId(), ex.getMessage());
                return false;
            }
        }
    }

    @Override
    public int recordWitnessedRespawn(
            SessionContext session,
            String companionId,
            long gameTimeTicks,
            long nowMs) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return 0;
        }
        ScopeKey scopeKey = ScopeKey.from(session, normalizeCompanionId(companionId));
        synchronized (lockFor(scopeKey)) {
            SharedMemoryCodec.DurableData current = loadDurableLocked(scopeKey).data();
            int nextCount = current.witnessedRespawnCount() == Integer.MAX_VALUE
                    ? Integer.MAX_VALUE
                    : current.witnessedRespawnCount() + 1;
            long effectiveNow = nowMs > 0L ? nowMs : Math.max(1L, clock.millis());
            long worldDay = gameTimeTicks < 0L ? -1L : gameTimeTicks / TurnGameContextCapture.TICKS_PER_WORLD_DAY;
            List<SharedMemoryEntry> nextEntries = new ArrayList<>(current.entries().size() + 1);
            for (SharedMemoryEntry entry : current.entries()) {
                if (entry.kind() != SharedMemoryEntry.Kind.WITNESSED_RESPAWN) {
                    nextEntries.add(entry);
                }
            }
            String summary = nextCount == 1
                    ? "亲眼目睹同行者倒下后第 1 次重生归来。"
                    : "亲眼目睹同行者倒下后再次重生归来（累计第 " + nextCount + " 次）。";
            nextEntries.add(new SharedMemoryEntry(
                    newEntryId(),
                    SharedMemoryEntry.Kind.WITNESSED_RESPAWN,
                    summary,
                    "",
                    MemoryAttribution.WITNESSED_JOINTLY,
                    "",
                    worldDay,
                    effectiveNow,
                    false));
            evictIfNeeded(nextEntries);
            SharedMemoryCodec.DurableData next = new SharedMemoryCodec.DurableData(
                    nextCount,
                    current.activeDeparture(),
                    nextEntries,
                    Math.max(effectiveNow, current.updatedAtMs()));
            try {
                writeOrDeleteLocked(scopeKey, next);
                scopeRevisions.merge(scopeKey, 1L, Long::sum);
                return nextCount;
            } catch (IOException ex) {
                LOGGER.warn("Failed to record witnessed respawn for {}: {}", scopeKey.companionId(), ex.getMessage());
                return current.witnessedRespawnCount();
            }
        }
    }

    @Override
    public void onSessionEnded(SessionContext session) {
        if (session == null) {
            pendingProposals.clear();
            return;
        }
        String saveId = session.saveId() == null ? "" : session.saveId().trim();
        String playerUuid = session.playerUuid() == null ? "" : session.playerUuid().trim();
        String sessionId = session.sessionId() == null ? "" : session.sessionId().trim();
        pendingProposals.keySet().removeIf(k ->
                k.saveId().equals(saveId)
                        && k.playerUuid().equals(playerUuid)
                        && (sessionId.isEmpty() || k.sessionId().equals(sessionId)));
    }

    @Override
    public boolean clearScope(SessionContext session, String companionId) {
        if (!PlanPersistenceGuard.isValidScope(session)) {
            return false;
        }
        ScopeKey scopeKey = ScopeKey.from(session, normalizeCompanionId(companionId));
        synchronized (lockFor(scopeKey)) {
            try {
                writeOrDeleteLocked(scopeKey, SharedMemoryCodec.DurableData.EMPTY);
            } catch (IOException ex) {
                LOGGER.warn("Failed to clear shared memory for {}: {}", scopeKey.companionId(), ex.getMessage());
                return false;
            }
            inMemoryDurable.remove(scopeKey);
            activeDepartureCache.remove(scopeKey);
            pendingProposals.keySet().removeIf(k ->
                    k.saveId().equals(scopeKey.saveId())
                            && k.playerUuid().equals(scopeKey.playerUuid())
                            && k.companionId().equals(scopeKey.companionId()));
            long nextRev = scopeRevisions.getOrDefault(scopeKey, 0L) + 1L;
            scopeRevisions.put(scopeKey, nextRev);
            clearedAtRevisions.put(scopeKey, nextRev);
            return true;
        }
    }

    private static PendingProposal decayPending(PendingProposal prev) {
        if (prev == null || prev.turnsLeft() <= 1) {
            return null;
        }
        return new PendingProposal(prev.summary(), prev.turnsLeft() - 1);
    }

    private static boolean addPlanIfAbsent(
            List<SharedMemoryEntry> entries,
            List<String> addedIds,
            String summary,
            String cue,
            long worldDay,
            long nowMs) {
        if (summary.isEmpty()) {
            return false;
        }
        for (SharedMemoryEntry existing : entries) {
            if (existing.kind() == SharedMemoryEntry.Kind.AGREED_PLAN
                    && existing.summary().equalsIgnoreCase(summary)) {
                return false;
            }
        }
        String id = newEntryId();
        entries.add(new SharedMemoryEntry(
                id,
                SharedMemoryEntry.Kind.AGREED_PLAN,
                summary,
                cue,
                MemoryAttribution.PLAYER_REPORTED,
                "",
                worldDay,
                nowMs,
                true));
        addedIds.add(id);
        return true;
    }

    private static boolean addReportedIfAbsent(
            List<SharedMemoryEntry> entries,
            List<String> addedIds,
            String summary,
            long worldDay,
            long nowMs) {
        if (summary.isEmpty()) {
            return false;
        }
        for (SharedMemoryEntry existing : entries) {
            if (existing.kind() == SharedMemoryEntry.Kind.PLAYER_REPORTED
                    && existing.summary().equalsIgnoreCase(summary)) {
                return false;
            }
        }
        String id = newEntryId();
        entries.add(new SharedMemoryEntry(
                id,
                SharedMemoryEntry.Kind.PLAYER_REPORTED,
                summary,
                "",
                MemoryAttribution.PLAYER_REPORTED,
                "",
                worldDay,
                nowMs,
                true));
        addedIds.add(id);
        return true;
    }

    private static List<PreparedModelUpdate> prepareModelUpdates(
            TurnCommitInput input,
            boolean msgHasPii,
            boolean msgHedged,
            boolean currentlyStay,
            boolean hasRecentWitnessed) {
        if (!input.allowModelUpdates() || input.modelUpdates().isEmpty()) {
            return List.of();
        }
        List<PreparedModelUpdate> prepared = new ArrayList<>(input.modelUpdates().size());
        for (MemoryUpdateProposal update : input.modelUpdates()) {
            if (update == null) {
                continue;
            }
            switch (update.op()) {
                case ADD_PLAN -> {
                    if (msgHasPii || msgHedged) {
                        continue;
                    }
                    if (!update.cue().isEmpty()
                            && SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent(update.cue())) {
                        continue;
                    }
                    String summary = SharedMemoryPrivacyFilter.sanitizeForStorage(
                            update.summary(), SharedMemoryEntry.MAX_SUMMARY_CHARS);
                    String cue = SharedMemoryPrivacyFilter.sanitizeForStorage(
                            update.cue(), SharedMemoryEntry.MAX_CUE_CHARS);
                    if (!summary.isEmpty()) {
                        prepared.add(new PreparedModelUpdate(update.op(), summary, cue, Set.of()));
                    }
                }
                case ADD_REPORTED -> {
                    if (msgHasPii || (!currentlyStay && hasRecentWitnessed)) {
                        continue;
                    }
                    String summary = SharedMemoryPrivacyFilter.sanitizeForStorage(
                            update.summary(), SharedMemoryEntry.MAX_SUMMARY_CHARS);
                    if (!summary.isEmpty()) {
                        prepared.add(new PreparedModelUpdate(update.op(), summary, "", Set.of()));
                    }
                }
                case WITHDRAW_PLAN, COMPLETE_PLAN -> {
                    if (!update.summary().isBlank()) {
                        Set<String> tokens = SharedMemoryExtractor.tokenize(
                                SharedMemoryPrivacyFilter.normalizeForInspection(update.summary()));
                        if (!tokens.isEmpty()) {
                            prepared.add(new PreparedModelUpdate(update.op(), "", "", tokens));
                        }
                    }
                }
            }
        }
        return prepared;
    }

    private static void removeMatchingPlans(
            List<SharedMemoryEntry> entries,
            Set<String> queryTokens,
            boolean fallbackToLatest,
            List<SharedMemoryEntry> removedOut) {
        int bestScore = 0;
        int latestPlanIdx = -1;
        List<Integer> bestIndices = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            SharedMemoryEntry entry = entries.get(i);
            if (entry.kind() != SharedMemoryEntry.Kind.AGREED_PLAN) {
                continue;
            }
            latestPlanIdx = i;
            String combined = entry.cue().isEmpty() ? entry.summary() : entry.summary() + " " + entry.cue();
            int score = SharedMemoryExtractor.overlapScore(queryTokens, combined);
            if (score > bestScore) {
                bestScore = score;
                bestIndices.clear();
                bestIndices.add(i);
            } else if (score > 0 && score == bestScore) {
                bestIndices.add(i);
            }
        }
        if (bestScore > 0) {
            for (int idx : bestIndices) {
                removedOut.add(entries.get(idx));
            }
            for (int i = bestIndices.size() - 1; i >= 0; i--) {
                entries.remove((int) bestIndices.get(i));
            }
        } else if (fallbackToLatest && latestPlanIdx >= 0) {
            removedOut.add(entries.remove(latestPlanIdx));
        }
    }

    private static boolean hasUnseenItem(List<SharedMemoryEntry> entries, String itemId) {
        for (SharedMemoryEntry entry : entries) {
            if (entry.kind() == SharedMemoryEntry.Kind.UNSEEN_ITEM && entry.itemId().equals(itemId)) {
                return true;
            }
        }
        return false;
    }

    private static void evictIfNeeded(List<SharedMemoryEntry> entries) {
        while (entries.size() > MAX_ENTRIES_PER_SCOPE) {
            int latestRespawnIdx = -1;
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (entries.get(i).kind() == SharedMemoryEntry.Kind.WITNESSED_RESPAWN) {
                    latestRespawnIdx = i;
                    break;
                }
            }
            int victim = -1;
            for (int i = 0; i < entries.size(); i++) {
                if (i != latestRespawnIdx && entries.get(i).kind() != SharedMemoryEntry.Kind.AGREED_PLAN) {
                    victim = i;
                    break;
                }
            }
            if (victim < 0) {
                for (int i = 0; i < entries.size(); i++) {
                    if (i != latestRespawnIdx) {
                        victim = i;
                        break;
                    }
                }
            }
            entries.remove(Math.max(0, victim));
        }
    }

    private static boolean hasRecentWitnessedEncounter(
            List<ExplorationObservation> observations, String companionId, long nowMs) {
        if (observations == null || observations.isEmpty()) {
            return false;
        }
        for (ExplorationObservation obs : observations) {
            if (obs == null || !obs.wasWitnessedBy(companionId)) {
                continue;
            }
            if (obs.kind() == ExplorationObservation.ObservationKind.ITEM_OBSERVED
                    || obs.kind() == ExplorationObservation.ObservationKind.BIOME_VISITED) {
                continue;
            }
            long ts = obs.lastObservedAtMs();
            if (ts > 0L && nowMs > 0L && Math.abs(nowMs - ts) <= RECENT_WITNESSED_WINDOW_MS) {
                return true;
            }
        }
        return false;
    }

    private static SharedMemoryEntry detectUnseenHeldItem(
            DepartureState activeDeparture,
            TurnGameContextCapture gameContext,
            List<ExplorationObservation> observations,
            String companionId,
            long worldDay,
            long nowMs,
            String entryId) {
        if (activeDeparture == null || gameContext == null) {
            return null;
        }
        if (gameContext.mainHand() != null && gameContext.mainHand().isPresent()) {
            HeldItemSnapshot held = gameContext.mainHand().mainHandItem();
            SharedMemoryEntry entry = buildUnseenIfUnknown(
                    activeDeparture, held.itemId(), held.displayName(),
                    observations, companionId, worldDay, nowMs, entryId);
            if (entry != null) {
                return entry;
            }
        }
        ItemStackData offHand = gameContext.offHandItem();
        if (offHand != null && !offHand.isEmpty()) {
            return buildUnseenIfUnknown(
                    activeDeparture, offHand.itemId(), offHand.displayName(),
                    observations, companionId, worldDay, nowMs, entryId);
        }
        return null;
    }

    private static SharedMemoryEntry buildUnseenIfUnknown(
            DepartureState activeDeparture,
            String rawItemId,
            String rawDisplayName,
            List<ExplorationObservation> observations,
            String companionId,
            long worldDay,
            long nowMs,
            String entryId) {
        if (rawItemId == null || rawItemId.isBlank()) {
            return null;
        }
        String itemId = rawItemId.trim().toLowerCase(Locale.ROOT);
        if ("minecraft:air".equals(itemId) || activeDeparture.knownItemIds().contains(itemId)) {
            return null;
        }
        if (wasJointlyObservedBeforeDeparture(observations, itemId, companionId, activeDeparture.departedAtMs())) {
            return null;
        }
        String display = SharedMemoryPrivacyFilter.sanitizeForStorage(rawDisplayName, MAX_ITEM_DISPLAY_CHARS);
        String label = (display.isEmpty() || display.equalsIgnoreCase(itemId))
                ? itemId
                : display + " (" + itemId + ")";
        String summary = "同行者分开后拿着「" + label + "」，未亲眼目睹其获取地点或经过。";
        return new SharedMemoryEntry(
                entryId,
                SharedMemoryEntry.Kind.UNSEEN_ITEM,
                summary,
                "",
                MemoryAttribution.UNSEEN,
                itemId,
                worldDay,
                nowMs,
                true);
    }

    private static boolean wasJointlyObservedBeforeDeparture(
            List<ExplorationObservation> observations,
            String itemId,
            String companionId,
            long departedAtMs) {
        if (observations == null || observations.isEmpty()) {
            return false;
        }
        for (ExplorationObservation obs : observations) {
            if (obs == null
                    || obs.kind() != ExplorationObservation.ObservationKind.ITEM_OBSERVED
                    || !itemId.equals(obs.registryId())
                    || !obs.wasWitnessedBy(companionId)) {
                continue;
            }
            // ExplorationObservation enforces lastObservedAtMs >= firstObservedAtMs; checking lastObservedAtMs
            // prevents a merged pre-departure (solo/other-companion) + reunion row from suppressing UNSEEN_ITEM.
            if (departedAtMs <= 0L || (obs.lastObservedAtMs() > 0L && obs.lastObservedAtMs() < departedAtMs)) {
                return true;
            }
        }
        return false;
    }

    private static String extractPrimaryHeldItemId(TurnGameContextCapture gameContext) {
        if (gameContext == null || gameContext.mainHand() == null || !gameContext.mainHand().isPresent()) {
            return "";
        }
        return gameContext.mainHand().mainHandItem().itemId();
    }

    private static List<String> collectKnownItemIds(
            TurnGameContextCapture gameContext,
            List<ExplorationObservation> witnessedObservations,
            String companionId) {
        if (gameContext == null && (witnessedObservations == null || witnessedObservations.isEmpty())) {
            return List.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        if (gameContext != null) {
            if (gameContext.mainHand() != null && gameContext.mainHand().isPresent()) {
                ids.add(gameContext.mainHand().mainHandItem().itemId());
            }
            if (gameContext.offHandItem() != null && !gameContext.offHandItem().isEmpty()) {
                ids.add(gameContext.offHandItem().itemId());
            }
            for (ItemStackData stack : gameContext.equipmentAndAccessories()) {
                if (stack != null && !stack.isEmpty()) {
                    ids.add(stack.itemId());
                }
            }
            for (ItemStackData stack : gameContext.carriedInventory()) {
                if (stack != null && !stack.isEmpty()) {
                    ids.add(stack.itemId());
                }
            }
        }
        if (witnessedObservations != null && !witnessedObservations.isEmpty()) {
            for (ExplorationObservation obs : witnessedObservations) {
                if (obs != null
                        && obs.kind() == ExplorationObservation.ObservationKind.ITEM_OBSERVED
                        && obs.wasWitnessedBy(companionId)
                        && !obs.registryId().isBlank()) {
                    ids.add(obs.registryId());
                }
            }
        }
        return DepartureState.normalizeItemIds(new ArrayList<>(ids));
    }

    private LoadedDurable loadDurableLocked(ScopeKey scopeKey) {
        LoadedDurable loaded = readDurableLocked(scopeKey);
        activeDepartureCache.put(scopeKey, loaded.data().activeDeparture() != null);
        return loaded;
    }

    private LoadedDurable readDurableLocked(ScopeKey scopeKey) {
        if (storageRootDir == null) {
            return new LoadedDurable(
                    inMemoryDurable.getOrDefault(scopeKey, SharedMemoryCodec.DurableData.EMPTY), false, "");
        }
        Path file = resolveScopePath(scopeKey);
        if (!Files.exists(file)) {
            return new LoadedDurable(SharedMemoryCodec.DurableData.EMPTY, false, "");
        }
        try {
            long size = Files.size(file);
            if (size > SharedMemoryCodec.MAX_FILE_BYTES) {
                String note = quarantineCorruptFile(file, "file_too_large:" + size);
                return new LoadedDurable(SharedMemoryCodec.DurableData.EMPTY, true, note);
            }
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            SharedMemoryCodec.DurableData parsed = SharedMemoryCodec.deserialize(
                    raw, scopeKey.saveId(), scopeKey.playerUuid(), scopeKey.companionId());
            return new LoadedDurable(parsed, false, "");
        } catch (SharedMemoryCodec.CorruptSharedMemoryException ex) {
            String note = quarantineCorruptFile(file, ex.getMessage());
            return new LoadedDurable(SharedMemoryCodec.DurableData.EMPTY, true, note);
        } catch (IOException ex) {
            String note = quarantineCorruptFile(file, "io_error:" + ex.getMessage());
            return new LoadedDurable(SharedMemoryCodec.DurableData.EMPTY, true, note);
        }
    }

    private void writeOrDeleteLocked(ScopeKey scopeKey, SharedMemoryCodec.DurableData data) throws IOException {
        if (storageRootDir == null) {
            if (data.isEmpty()) {
                inMemoryDurable.remove(scopeKey);
            } else {
                inMemoryDurable.put(scopeKey, data);
            }
            activeDepartureCache.put(scopeKey, !data.isEmpty() && data.activeDeparture() != null);
            return;
        }
        Path targetFile = resolveScopePath(scopeKey);
        if (data.isEmpty()) {
            Files.deleteIfExists(targetFile);
            activeDepartureCache.put(scopeKey, Boolean.FALSE);
            return;
        }
        Path parent = targetFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String serialized = SharedMemoryCodec.serialize(
                scopeKey.saveId(), scopeKey.playerUuid(), scopeKey.companionId(), data);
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
            activeDepartureCache.put(scopeKey, data.activeDeparture() != null);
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
            LOGGER.warn("Quarantined corrupted shared memory file {} -> {} ({})",
                    corruptFile.getFileName(), quarantinePath.getFileName(), safeDetail);
            return "recovered_from_corrupt_shared_memory:" + safeDetail + ";quarantined=" + quarantinePath.getFileName();
        } catch (IOException moveEx) {
            try {
                Files.deleteIfExists(corruptFile);
            } catch (IOException ignored) {
                // Keep fail-safe empty recovery.
            }
            return "recovered_from_corrupt_shared_memory:" + safeDetail + ";quarantine_failed";
        }
    }

    private Object lockFor(ScopeKey key) {
        return scopeLocks.computeIfAbsent(key, ignored -> new Object());
    }

    private Path resolveScopePath(ScopeKey key) {
        String savePrefix = sanitizePrefix(key.saveId(), MAX_PREFIX_SAVE_LEN, "save");
        String playerPrefix = sanitizePrefix(key.playerUuid(), MAX_PREFIX_PLAYER_LEN, "player");
        String hash = sha256Hex(key.saveId() + "\u0000" + key.playerUuid() + "\u0000" + key.companionId());
        String filename = "shared-" + savePrefix + "__" + playerPrefix + "__" + key.companionId() + "__" + hash + ".json";
        Path resolved = storageRootDir.resolve(filename).normalize();
        if (!resolved.startsWith(storageRootDir)) {
            throw new IllegalStateException("Derived shared memory path escaped storageRootDir");
        }
        return resolved;
    }

    private static ScopeSnapshot toSnapshot(
            ScopeKey key, SharedMemoryCodec.DurableData data, boolean recovered, String warning) {
        return new ScopeSnapshot(
                key.saveId(),
                key.playerUuid(),
                key.companionId(),
                data.witnessedRespawnCount(),
                data.activeDeparture(),
                data.entries(),
                data.updatedAtMs(),
                recovered,
                warning);
    }

    private static String normalizeCompanionId(String companionId) {
        return PlanningCompanionId.fromId(companionId).id();
    }

    private static String newEntryId() {
        return "mem-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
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
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JDK 21 runtime", ex);
        }
    }

    private record LoadedDurable(
            SharedMemoryCodec.DurableData data, boolean recoveredFromCorruption, String loadWarning) {}

    private record PendingProposal(String summary, int turnsLeft) {}

    private record PreparedModelUpdate(
            MemoryUpdateProposal.Op op, String summary, String cue, Set<String> queryTokens) {}

    private record ScopeKey(String saveId, String playerUuid, String companionId) {
        static ScopeKey from(SessionContext session, String normalizedCompanionId) {
            return new ScopeKey(session.saveId().trim(), session.playerUuid().trim(), normalizedCompanionId);
        }
    }

    private record ProposalKey(String saveId, String playerUuid, String sessionId, String companionId) {
        static ProposalKey from(SessionContext session, String normalizedCompanionId) {
            return new ProposalKey(
                    session.saveId().trim(),
                    session.playerUuid().trim(),
                    session.sessionId().trim(),
                    normalizedCompanionId);
        }
    }
}
