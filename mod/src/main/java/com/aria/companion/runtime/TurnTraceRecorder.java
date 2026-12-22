package com.aria.companion.runtime;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnTracePort;
import com.aria.companion.providers.SecretRedactor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Opt-in, session-scoped, bounded, secret-redacted diagnostic turn-trace recorder.
 *
 * <p>Default OFF unless {@code -Daria.trace=true} at construction or {@link #setEnabled(boolean)}
 * is called with {@code true}. Performs zero disk writes unless {@link #export(Path, SessionContext)}
 * is explicitly invoked.
 */
public final class TurnTraceRecorder implements TurnTracePort {

    private final boolean wireEnabled = Boolean.getBoolean("aria.trace.wire");
    private static final int WIRE_TURN_LIMIT = 1_048_576;
    public static final String PROPERTY_NAME = "aria.trace";
    public static final int MAX_TURNS_PER_SESSION = 20;
    public static final int MAX_SESSIONS = 4;

    static final int MAX_PLAYER_MESSAGE_CHARS = 1_000;
    static final int MAX_RAW_MODEL_CONTENT_CHARS = 2_000;
    static final int MAX_TOOL_CONTENT_CHARS = 1_500;
    static final int MAX_FINAL_REPLY_CHARS = 2_000;
    private static final int MAX_ERROR_MESSAGE_CHARS = 400;
    private static final int MAX_SHORT_FIELD_CHARS = 240;
    private static final int MAX_ROUNDS_PER_TURN = 16;
    private static final int MAX_TOOL_CALLS_PER_ROUND = 24;
    private static final int MAX_EXTERNAL_DOCS_PER_ROUND = 12;
    private static final int MAX_GUARD_NOTES = 32;

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final DateTimeFormatter FILE_TS_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).withZone(ZoneOffset.UTC);

    private final boolean propertyEnabled;
    private final AtomicBoolean enabled;
    private final LongSupplier clockMs;
    private final Supplier<String> activeSecretSupplier;
    private final AtomicLong exportSeq = new AtomicLong(0L);
    private final Object lock = new Object();
    private final LinkedHashMap<SessionContext, ArrayDeque<TurnTrace>> sessions =
            new LinkedHashMap<>(MAX_SESSIONS + 1, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<SessionContext, ArrayDeque<TurnTrace>> eldest) {
                    return size() > MAX_SESSIONS;
                }
            };

    public TurnTraceRecorder() {
        this(Boolean.getBoolean(PROPERTY_NAME), System::currentTimeMillis, null);
    }

    public TurnTraceRecorder(Supplier<String> activeSecretSupplier) {
        this(Boolean.getBoolean(PROPERTY_NAME), System::currentTimeMillis, activeSecretSupplier);
    }

    TurnTraceRecorder(boolean propertyEnabled, LongSupplier clockMs) {
        this(propertyEnabled, clockMs, null);
    }

    TurnTraceRecorder(boolean propertyEnabled, LongSupplier clockMs, Supplier<String> activeSecretSupplier) {
        this.propertyEnabled = propertyEnabled;
        this.enabled = new AtomicBoolean(propertyEnabled);
        this.clockMs = clockMs == null ? System::currentTimeMillis : clockMs;
        this.activeSecretSupplier = activeSecretSupplier == null ? () -> null : activeSecretSupplier;
    }

    private String currentSecret() {
        String secret = activeSecretSupplier.get();
        return (secret == null || secret.isBlank()) ? null : secret;
    }

    public record CapturedContextSummary(
            String dimension,
            String biome,
            String mainHandItemId,
            String mainHandModId,
            String mainHandChangedFrom,
            int nearbyCount,
            String queryKind,
            String resolvedSubjectId) {

        public static final CapturedContextSummary EMPTY =
                new CapturedContextSummary("", "", "", "", "", 0, "", "");

        public CapturedContextSummary {
            dimension = redactAndBound(dimension, 120, null);
            biome = redactAndBound(biome, 120, null);
            mainHandItemId = redactAndBound(mainHandItemId, 160, null);
            mainHandModId = redactAndBound(mainHandModId, 80, null);
            mainHandChangedFrom = redactAndBound(mainHandChangedFrom, 160, null);
            nearbyCount = Math.max(0, nearbyCount);
            queryKind = redactAndBound(queryKind, 64, null);
            resolvedSubjectId = redactAndBound(resolvedSubjectId, 160, null);
        }
    }

    public record ToolCallTrace(
            String toolName,
            Map<String, String> arguments,
            String statusCode,
            boolean externalCall,
            String content) {

        public ToolCallTrace {
            toolName = redactAndBound(toolName, 64, null);
            Map<String, String> safeArgs = new TreeMap<>();
            if (arguments != null) {
                for (Map.Entry<String, String> entry : arguments.entrySet()) {
                    if (entry.getKey() == null || entry.getKey().isBlank()) {
                        continue;
                    }
                    String k = redactAndBound(entry.getKey(), 64, null);
                    String v = redactAndBound(entry.getValue(), 320, null);
                    safeArgs.put(k, v);
                }
            }
            arguments = Collections.unmodifiableMap(safeArgs);
            statusCode = redactAndBound(statusCode, 64, null);
            content = redactAndBound(content, MAX_TOOL_CONTENT_CHARS, null);
        }
    }

    public record ExternalDocTrace(String title, String url, boolean versionMismatch, int excerptLen) {
        public ExternalDocTrace {
            title = redactAndBound(title, 160, null);
            url = redactAndBound(SecretRedactor.sanitizeUrlForLog(url), MAX_SHORT_FIELD_CHARS, null);
            excerptLen = Math.max(0, excerptLen);
        }
    }

    public record UsageTrace(
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens,
            Integer cachedInputTokens,
            Integer reasoningTokens,
            int retryCount) {

        static UsageTrace from(AriaProtocolModels.UsageStats stats) {
            if (stats == null) {
                return null;
            }
            return new UsageTrace(
                    stats.promptTokens,
                    stats.completionTokens,
                    stats.totalTokens,
                    stats.cachedInputTokens,
                    stats.reasoningTokens,
                    Math.max(0, stats.retryCount));
        }
    }

    public record RoundTrace(
            int round,
            boolean finalRound,
            String finishReason,
            boolean nativeToolCalls,
            String rawModelContent,
            List<ToolCallTrace> toolCalls,
            List<ExternalDocTrace> externalDocs,
            UsageTrace usage,
            long latencyMs) {

        public RoundTrace {
            round = Math.max(0, round);
            finishReason = redactAndBound(finishReason, 48, null);
            rawModelContent = redactAndBound(rawModelContent, MAX_RAW_MODEL_CONTENT_CHARS, null);
            toolCalls = boundCopy(toolCalls, MAX_TOOL_CALLS_PER_ROUND);
            externalDocs = boundCopy(externalDocs, MAX_EXTERNAL_DOCS_PER_ROUND);
            latencyMs = Math.max(0L, latencyMs);
        }
    }

    public record TurnTrace(
            String requestId,
            long timestampMs,
            String companionId,
            boolean planningActive,
            String playerMessage,
            CapturedContextSummary capturedContext,
            List<RoundTrace> rounds,
            List<String> guardNotes,
            String finalReply,
            String errorCode,
            String errorMessage,
            long totalLatencyMs,
            List<String> wire) {

        public TurnTrace {
            wire = List.copyOf(wire);
            requestId = redactAndBound(requestId, 128, null);
            timestampMs = Math.max(0L, timestampMs);
            companionId = redactAndBound(companionId, 32, null);
            playerMessage = redactAndBound(playerMessage, MAX_PLAYER_MESSAGE_CHARS, null);
            capturedContext = capturedContext == null ? CapturedContextSummary.EMPTY : capturedContext;
            rounds = boundCopy(rounds, MAX_ROUNDS_PER_TURN);
            Set<String> safeNotes = new LinkedHashSet<>();
            if (guardNotes != null) {
                for (String note : guardNotes) {
                    if (safeNotes.size() >= MAX_GUARD_NOTES) {
                        break;
                    }
                    String clean = redactAndBound(note, 160, null);
                    if (!clean.isEmpty()) {
                        safeNotes.add(clean);
                    }
                }
            }
            guardNotes = List.copyOf(safeNotes);
            finalReply = redactAndBound(finalReply, MAX_FINAL_REPLY_CHARS, null);
            errorCode = redactAndBound(errorCode, 64, null);
            errorMessage = redactAndBound(errorMessage, MAX_ERROR_MESSAGE_CHARS, null);
            totalLatencyMs = Math.max(0L, totalLatencyMs);
        }
    }

    /** Thread-safe per-turn accumulator created only while tracing is enabled. */
    final class TurnBuilder {
        private final String playerUuid;
        private final String requestId;
        private final long timestampMs;
        private final long startNanos;
        private final String companionId;
        private final String playerMessage;
        private final CapturedContextSummary capturedContext;
        private final List<RoundTrace> rounds = new ArrayList<>();
        private final Set<String> guardNotes = new LinkedHashSet<>();
        private final AtomicBoolean finished = new AtomicBoolean(false);
        private boolean planningActive;
        private final List<String> wire = new ArrayList<>();
        private int wireChars;

        java.util.function.Consumer<String> wireSink(int round) {
            return wireEnabled && isEnabled() ? text -> appendWire(round, text) : null;
        }

        private synchronized void appendWire(int round, String text) {
            if (!isEnabled() || finished.get() || wireChars >= WIRE_TURN_LIMIT) return;
            String entry = "Round " + round + " · " + scrubExport(text, playerUuid, currentSecret());
            if (entry.length() > WIRE_TURN_LIMIT - wireChars) {
                wire.add("[wire limit reached; remaining entries omitted]");
                wireChars = WIRE_TURN_LIMIT;
                return;
            }
            wire.add(entry);
            wireChars += entry.length();
        }

        private TurnBuilder(
                SessionContext session,
                String requestId,
                long timestampMs,
                long startNanos,
                String companionId,
                boolean planningActive,
                String playerMessage,
                CapturedContextSummary capturedContext) {
            String secret = currentSecret();
            this.playerUuid = session.playerUuid();
            this.requestId = redactAndBound(requestId, 128, playerUuid, secret);
            this.timestampMs = timestampMs;
            this.startNanos = startNanos;
            this.companionId = redactAndBound(companionId, 32, playerUuid, secret);
            this.planningActive = planningActive;
            this.playerMessage = redactAndBound(playerMessage, MAX_PLAYER_MESSAGE_CHARS, playerUuid, secret);
            this.capturedContext = redactContext(capturedContext, playerUuid, secret);
        }

        synchronized void setPlanningActive(boolean planningActive) {
            this.planningActive = planningActive;
        }

        synchronized void addGuardNotes(List<String> notes) {
            if (notes == null || notes.isEmpty()) {
                return;
            }
            String secret = currentSecret();
            for (String note : notes) {
                if (guardNotes.size() >= MAX_GUARD_NOTES) {
                    break;
                }
                String clean = redactAndBound(note, 160, playerUuid, secret);
                if (!clean.isEmpty()) {
                    guardNotes.add(clean);
                }
            }
        }

        synchronized void recordRound(
                int round,
                boolean finalRound,
                String finishReason,
                boolean nativeToolCalls,
                String rawModelContent,
                AriaProtocolModels.UsageStats usage,
                long latencyMs) {
            if (rounds.size() >= MAX_ROUNDS_PER_TURN) {
                return;
            }
            String secret = currentSecret();
            rounds.add(new RoundTrace(
                    round,
                    finalRound,
                    redactAndBound(finishReason, 48, playerUuid, secret),
                    nativeToolCalls,
                    redactAndBound(rawModelContent, MAX_RAW_MODEL_CONTENT_CHARS, playerUuid, secret),
                    List.of(),
                    List.of(),
                    UsageTrace.from(usage),
                    latencyMs));
        }

        synchronized void attachToolResults(
                int round,
                List<PlanningToolRequest> requests,
                List<PlanningToolResult> results,
                List<ExternalDocumentEvidence> extraDocs) {
            String secret = currentSecret();
            List<ToolCallTrace> callTraces = new ArrayList<>();
            List<ExternalDocTrace> docTraces = new ArrayList<>();
            Set<String> seenDocIds = new LinkedHashSet<>();
            List<PlanningToolRequest> safeReqs = requests == null ? List.of() : requests;
            List<PlanningToolResult> safeResults = results == null ? List.of() : results;
            if (wireEnabled && isEnabled()) {
                for (PlanningToolResult result : safeResults) {
                    if (result == null) continue;
                    appendWire(round, "Tool result " + result.toolName() + " " + result.callId() + "\n" + result.effectiveContent());
                    for (var doc : result.addedExternalDocs()) appendWire(round, "Excerpt " + doc.docId() + "\n" + doc.excerpt());
                }
                for (var doc : extraDocs == null ? List.<ExternalDocumentEvidence>of() : extraDocs) {
                    if (doc != null) appendWire(round, "Excerpt " + doc.docId() + "\n" + doc.excerpt());
                }
            }
            boolean[] consumed = new boolean[safeResults.size()];
            for (PlanningToolRequest req : safeReqs) {
                if (req == null || callTraces.size() >= MAX_TOOL_CALLS_PER_ROUND) {
                    continue;
                }
                PlanningToolResult matched = null;
                for (int i = 0; i < safeResults.size(); i++) {
                    if (!consumed[i] && safeResults.get(i) != null
                            && req.callId().equals(safeResults.get(i).callId())) {
                        matched = safeResults.get(i);
                        consumed[i] = true;
                        break;
                    }
                }
                callTraces.add(toToolCallTrace(req.toolName(), req.arguments(), matched, playerUuid, secret));
                if (matched != null) {
                    collectDocs(matched.addedExternalDocs(), docTraces, seenDocIds, playerUuid, secret);
                }
            }
            for (int i = 0; i < safeResults.size() && callTraces.size() < MAX_TOOL_CALLS_PER_ROUND; i++) {
                PlanningToolResult res = safeResults.get(i);
                if (!consumed[i] && res != null) {
                    callTraces.add(toToolCallTrace(res.toolName(), Map.of(), res, playerUuid, secret));
                    collectDocs(res.addedExternalDocs(), docTraces, seenDocIds, playerUuid, secret);
                }
            }
            collectDocs(extraDocs, docTraces, seenDocIds, playerUuid, secret);

            for (int i = rounds.size() - 1; i >= 0; i--) {
                RoundTrace existing = rounds.get(i);
                if (existing.round() == round) {
                    rounds.set(i, new RoundTrace(
                            existing.round(),
                            existing.finalRound(),
                            existing.finishReason(),
                            existing.nativeToolCalls(),
                            existing.rawModelContent(),
                            callTraces,
                            docTraces,
                            existing.usage(),
                            existing.latencyMs()));
                    return;
                }
            }
            if (rounds.size() < MAX_ROUNDS_PER_TURN && (!callTraces.isEmpty() || !docTraces.isEmpty())) {
                rounds.add(new RoundTrace(
                        round, false, round == 0 ? "prefetch" : "", false, "",
                        callTraces, docTraces, null, 0L));
            }
        }

        TurnTrace buildOnce(String finalReply, String errorCode, String errorMessage) {
            if (!finished.compareAndSet(false, true)) {
                return null;
            }
            long totalLatencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
            String secret = currentSecret();
            synchronized (this) {
                return new TurnTrace(
                        requestId,
                        timestampMs,
                        companionId,
                        planningActive,
                        playerMessage,
                        capturedContext,
                        List.copyOf(rounds),
                        List.copyOf(guardNotes),
                        redactAndBound(finalReply, MAX_FINAL_REPLY_CHARS, playerUuid, secret),
                        redactAndBound(errorCode, 64, playerUuid, secret),
                        redactAndBound(errorMessage, MAX_ERROR_MESSAGE_CHARS, playerUuid, secret),
                        totalLatencyMs, wire);
            }
        }
    }

    @Override
    public boolean isEnabled() {
        return enabled.get();
    }

    @Override
    public void setEnabled(boolean enabled) {
        this.enabled.set(enabled);
    }

    @Override
    public TraceStatus status(SessionContext session) {
        int count = 0;
        if (session != null) {
            synchronized (lock) {
                ArrayDeque<TurnTrace> deque = sessions.get(session);
                count = deque == null ? 0 : deque.size();
            }
        }
        return new TraceStatus(enabled.get(), count, MAX_TURNS_PER_SESSION, propertyEnabled);
    }

    @Override
    public void clear(SessionContext session) {
        synchronized (lock) {
            if (session == null) {
                sessions.clear();
            } else {
                sessions.remove(session);
            }
        }
    }

    void clearExcept(SessionContext keepSessionOrNull) {
        synchronized (lock) {
            if (keepSessionOrNull == null) {
                sessions.clear();
                return;
            }
            sessions.keySet().removeIf(key -> !Objects.equals(key, keepSessionOrNull));
        }
    }

    TurnBuilder beginTurn(
            SessionContext session,
            String requestId,
            long timestampMs,
            long startNanos,
            String companionId,
            boolean planningActive,
            String playerMessage,
            CapturedContextSummary capturedContext) {
        if (!enabled.get() || session == null) {
            return null;
        }
        return new TurnBuilder(
                session, requestId, timestampMs, startNanos, companionId, planningActive,
                playerMessage, capturedContext);
    }

    void record(SessionContext session, TurnTrace trace) {
        if (session == null || trace == null) {
            return;
        }
        synchronized (lock) {
            if (!enabled.get()) {
                return;
            }
            ArrayDeque<TurnTrace> deque = sessions.computeIfAbsent(session, ignored -> new ArrayDeque<>());
            while (deque.size() >= MAX_TURNS_PER_SESSION) {
                deque.removeFirst();
            }
            if (!trace.wire().isEmpty()) {
                int chars = trace.wire().stream().mapToInt(String::length).sum();
                for (TurnTrace prior : deque) chars += prior.wire().stream().mapToInt(String::length).sum();
                while (chars > 4 * WIRE_TURN_LIMIT && !deque.isEmpty()) {
                    chars -= deque.removeFirst().wire().stream().mapToInt(String::length).sum();
                }
            }
            deque.addLast(trace);
        }
    }

    List<TurnTrace> snapshot(SessionContext session) {
        if (session == null) {
            return List.of();
        }
        synchronized (lock) {
            ArrayDeque<TurnTrace> deque = sessions.get(session);
            return deque == null || deque.isEmpty() ? List.of() : List.copyOf(deque);
        }
    }

    @Override
    public ExportResult export(Path exportDir, SessionContext session) throws IOException {
        Objects.requireNonNull(exportDir, "exportDir");
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        Path normalizedDir = exportDir.toAbsolutePath().normalize();
        rejectSymlinkedExportPath(normalizedDir);

        Instant exportedAt = Instant.ofEpochMilli(clockMs.getAsLong());
        String sessionLabel = "session-" + shortHash(
                safeStr(session.sessionId()) + "|" + safeStr(session.saveId()) + "|" + safeStr(session.playerUuid()));
        String fileHash = shortHash(sessionLabel + "|" + exportedAt.toEpochMilli() + "|" + exportSeq.incrementAndGet());
        String fileName = "trace-" + FILE_TS_FORMATTER.format(exportedAt) + "-" + fileHash + ".md";
        Path resolved = normalizedDir.resolve(fileName).normalize();
        if (!resolved.startsWith(normalizedDir) || !Objects.equals(resolved.getParent(), normalizedDir)) {
            throw new IOException("Derived trace export path escaped export directory");
        }

        List<TurnTrace> turns = snapshot(session);
        String markdown = formatMarkdown(sessionLabel, exportedAt, turns, session.playerUuid(), currentSecret());
        byte[] bytes = markdown.getBytes(StandardCharsets.UTF_8);

        Files.createDirectories(normalizedDir);
        rejectSymlinkedExportPath(normalizedDir);
        if (Files.isSymbolicLink(resolved)) {
            throw new IOException("Export target must not be a symbolic link");
        }
        Path parent = normalizedDir.getParent();
        if (parent != null) {
            Path realParent = parent.toRealPath();
            Path realDir = normalizedDir.toRealPath();
            if (!realDir.startsWith(realParent)) {
                throw new IOException("Export directory escaped parent directory");
            }
        }
        Path tmpFile = normalizedDir.resolve(fileName + ".tmp." + UUID.randomUUID());
        boolean moved = false;
        try {
            try (FileChannel channel = FileChannel.open(
                    tmpFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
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
        return new ExportResult(resolved, turns.size(), bytes.length);
    }

    private static void rejectSymlinkedExportPath(Path normalizedDir) throws IOException {
        if (Files.isSymbolicLink(normalizedDir)) {
            throw new IOException("Export directory must not be a symbolic link");
        }
        Path parent = normalizedDir.getParent();
        boolean sawExisting = false;
        for (Path cur = parent; cur != null; cur = cur.getParent()) {
            Path name = cur.getFileName();
            boolean isRuntimeDir = name != null && ".aria_runtime".equals(name.toString());
            // Check direct parent, first existing ancestor, and any .aria_runtime dir, sparing OS root links like /var.
            if ((cur.equals(parent) || !sawExisting || isRuntimeDir) && Files.isSymbolicLink(cur)) {
                throw new IOException("Export parent directory must not be a symbolic link");
            }
            if (!sawExisting && Files.exists(cur, LinkOption.NOFOLLOW_LINKS)) {
                sawExisting = true;
            }
        }
    }

    private static String formatMarkdown(
            String sessionLabel, Instant exportedAt, List<TurnTrace> turns, String playerUuid, String activeSecret) {
        StringBuilder sb = new StringBuilder(4_096);
        sb.append("# Aria Turn Trace\n\n");
        sb.append("- session: `").append(sessionLabel).append("`\n");
        sb.append("- exported_at_utc: `").append(DateTimeFormatter.ISO_INSTANT.format(exportedAt)).append("`\n");
        sb.append("- turn_count: ").append(turns.size()).append("\n");
        if (turns.isEmpty()) {
            sb.append("\n_No turns recorded for this session._\n");
            return sb.toString();
        }
        for (int i = 0; i < turns.size(); i++) {
            TurnTrace t = turns.get(i);
            sb.append("\n---\n\n## Turn ").append(i + 1).append(": `")
                    .append(inline(t.requestId(), playerUuid, activeSecret)).append("`\n\n");
            sb.append("- timestamp_ms: ").append(t.timestampMs()).append('\n');
            sb.append("- companion_id: `").append(inline(t.companionId(), playerUuid, activeSecret)).append("`\n");
            sb.append("- planning_active: ").append(t.planningActive()).append('\n');
            sb.append("- total_latency_ms: ").append(t.totalLatencyMs()).append('\n');
            CapturedContextSummary ctx = t.capturedContext();
            sb.append("- context: dimension=`").append(inline(ctx.dimension(), playerUuid, activeSecret))
                    .append("`, biome=`").append(inline(ctx.biome(), playerUuid, activeSecret))
                    .append("`, main_hand=`").append(inline(ctx.mainHandItemId(), playerUuid, activeSecret))
                    .append("`, main_hand_mod=`").append(inline(ctx.mainHandModId(), playerUuid, activeSecret))
                    .append("`, changed_from=`").append(inline(ctx.mainHandChangedFrom(), playerUuid, activeSecret))
                    .append("`, nearby_count=").append(ctx.nearbyCount())
                    .append(", query_kind=`").append(inline(ctx.queryKind(), playerUuid, activeSecret))
                    .append("`, resolved_subject_id=`").append(inline(ctx.resolvedSubjectId(), playerUuid, activeSecret))
                    .append("`\n");
            if (!t.guardNotes().isEmpty()) {
                sb.append("- guard_notes: ");
                for (int n = 0; n < t.guardNotes().size(); n++) {
                    if (n > 0) {
                        sb.append(", ");
                    }
                    sb.append('`').append(inline(t.guardNotes().get(n), playerUuid, activeSecret)).append('`');
                }
                sb.append('\n');
            }
            if (!t.errorCode().isEmpty()) {
                sb.append("- error: `").append(inline(t.errorCode(), playerUuid, activeSecret)).append("`");
                if (!t.errorMessage().isEmpty()) {
                    sb.append(" — ").append(inline(t.errorMessage(), playerUuid, activeSecret));
                }
                sb.append('\n');
            }
            sb.append("\n### Player Message\n");
            appendFenced(sb, scrubExport(t.playerMessage(), playerUuid, activeSecret));

            if (!t.wire().isEmpty()) {
                sb.append("\n### Model exchange (redacted; review before sharing)\n");
                for (String entry : t.wire()) appendFenced(sb, entry);
            }
            for (RoundTrace r : t.rounds()) {
                sb.append("\n### Round ").append(r.round()).append('\n');
                sb.append("- final_round: ").append(r.finalRound())
                        .append(", finish_reason: `").append(inline(r.finishReason(), playerUuid, activeSecret))
                        .append("`, native_tool_calls: ").append(r.nativeToolCalls())
                        .append(", latency_ms: ").append(r.latencyMs()).append('\n');
                if (r.usage() != null) {
                    UsageTrace u = r.usage();
                    sb.append("- usage: prompt=").append(u.promptTokens())
                            .append(", completion=").append(u.completionTokens())
                            .append(", total=").append(u.totalTokens())
                            .append(", cached=").append(u.cachedInputTokens())
                            .append(", reasoning=").append(u.reasoningTokens())
                            .append(", retries=").append(u.retryCount()).append('\n');
                }
                if (!r.rawModelContent().isEmpty()) {
                    sb.append("\nRaw model content:\n");
                    appendFenced(sb, scrubExport(r.rawModelContent(), playerUuid, activeSecret));
                }
                for (ToolCallTrace tc : r.toolCalls()) {
                    sb.append("\n- tool `").append(inline(tc.toolName(), playerUuid, activeSecret))
                            .append("` status=`").append(inline(tc.statusCode(), playerUuid, activeSecret))
                            .append("` external=").append(tc.externalCall())
                            .append(" args=").append(inline(tc.arguments().toString(), playerUuid, activeSecret)).append('\n');
                    if (!tc.content().isEmpty()) {
                        appendFenced(sb, scrubExport(tc.content(), playerUuid, activeSecret));
                    }
                }
                for (ExternalDocTrace doc : r.externalDocs()) {
                    sb.append("- external_doc: title=`").append(inline(doc.title(), playerUuid, activeSecret))
                            .append("`, url=`").append(inline(doc.url(), playerUuid, activeSecret))
                            .append("`, version_mismatch=").append(doc.versionMismatch())
                            .append(", excerpt_len=").append(doc.excerptLen()).append('\n');
                }
            }

            if (!t.finalReply().isEmpty()) {
                sb.append("\n### Final Reply\n");
                appendFenced(sb, scrubExport(t.finalReply(), playerUuid, activeSecret));
            }
        }
        return sb.toString();
    }

    private static CapturedContextSummary redactContext(
            CapturedContextSummary ctx, String playerUuid, String activeSecret) {
        if (ctx == null || ctx == CapturedContextSummary.EMPTY) {
            return CapturedContextSummary.EMPTY;
        }
        return new CapturedContextSummary(
                redactAndBound(ctx.dimension(), 120, playerUuid, activeSecret),
                redactAndBound(ctx.biome(), 120, playerUuid, activeSecret),
                redactAndBound(ctx.mainHandItemId(), 160, playerUuid, activeSecret),
                redactAndBound(ctx.mainHandModId(), 80, playerUuid, activeSecret),
                redactAndBound(ctx.mainHandChangedFrom(), 160, playerUuid, activeSecret),
                ctx.nearbyCount(),
                redactAndBound(ctx.queryKind(), 64, playerUuid, activeSecret),
                redactAndBound(ctx.resolvedSubjectId(), 160, playerUuid, activeSecret));
    }

    private static ToolCallTrace toToolCallTrace(
            String toolName,
            Map<String, String> args,
            PlanningToolResult result,
            String playerUuid,
            String activeSecret) {
        Map<String, String> safeArgs = new TreeMap<>();
        if (args != null) {
            for (Map.Entry<String, String> entry : args.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank()) {
                    safeArgs.put(
                            redactAndBound(entry.getKey(), 64, playerUuid, activeSecret),
                            redactAndBound(entry.getValue(), 320, playerUuid, activeSecret));
                }
            }
        }
        if (result == null) {
            return new ToolCallTrace(
                    redactAndBound(toolName, 64, playerUuid, activeSecret), safeArgs, "SKIPPED", false, "");
        }
        return new ToolCallTrace(
                redactAndBound(toolName.isEmpty() ? result.toolName() : toolName, 64, playerUuid, activeSecret),
                safeArgs,
                redactAndBound(result.statusCode(), 64, playerUuid, activeSecret),
                result.externalCall(),
                redactAndBound(result.effectiveContent(), MAX_TOOL_CONTENT_CHARS, playerUuid, activeSecret));
    }

    private static void collectDocs(
            List<ExternalDocumentEvidence> docs,
            List<ExternalDocTrace> out,
            Set<String> seenIds,
            String playerUuid,
            String activeSecret) {
        if (docs == null || docs.isEmpty()) {
            return;
        }
        for (ExternalDocumentEvidence doc : docs) {
            if (doc == null || out.size() >= MAX_EXTERNAL_DOCS_PER_ROUND) {
                continue;
            }
            if (!seenIds.add(doc.docId())) {
                continue;
            }
            out.add(new ExternalDocTrace(
                    redactAndBound(doc.title(), 160, playerUuid, activeSecret),
                    redactAndBound(
                            SecretRedactor.sanitizeUrlForLog(doc.sourceUrl(), playerUuid, activeSecret),
                            MAX_SHORT_FIELD_CHARS,
                            playerUuid,
                            activeSecret),
                    doc.versionMismatchPossible(),
                    doc.excerpt().length()));
        }
    }

    private static String redactAndBound(String raw, int maxChars, String playerUuid) {
        return redactAndBound(raw, maxChars, playerUuid, null);
    }

    private static String redactAndBound(String raw, int maxChars, String playerUuid, String activeSecret) {
        if (raw == null || raw.isEmpty() || maxChars <= 0) {
            return "";
        }
        String redacted = redactWithSecrets(raw, playerUuid, activeSecret);
        if (redacted.length() <= maxChars) {
            return redacted;
        }
        int end = Character.isHighSurrogate(redacted.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
        return redacted.substring(0, end);
    }

    private static String scrubExport(String raw, String playerUuid, String activeSecret) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return UUID_PATTERN.matcher(redactWithSecrets(raw, playerUuid, activeSecret)).replaceAll("[UUID]");
    }

    private static String redactWithSecrets(String raw, String playerUuid, String activeSecret) {
        boolean hasUuid = playerUuid != null && !playerUuid.isBlank();
        boolean hasSecret = activeSecret != null && !activeSecret.isBlank();
        return (hasUuid || hasSecret)
                ? SecretRedactor.redact(raw, playerUuid, activeSecret)
                : SecretRedactor.redact(raw);
    }

    private static String inline(String raw, String playerUuid, String activeSecret) {
        return scrubExport(raw, playerUuid, activeSecret).replace('\r', ' ').replace('\n', ' ').replace('`', '\'');
    }

    private static void appendFenced(StringBuilder sb, String text) {
        int longest = 2;
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            run = text.charAt(i) == '`' ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        String fence = "`".repeat(longest + 1);
        sb.append(fence).append("text\n").append(text);
        if (!text.endsWith("\n")) {
            sb.append('\n');
        }
        sb.append(fence).append('\n');
    }

    private static <T> List<T> boundCopy(List<T> source, int max) {
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        return source.size() <= max ? List.copyOf(source) : List.copyOf(source.subList(0, max));
    }

    private static String safeStr(String value) {
        return value == null ? "" : value.trim();
    }

    private static String shortHash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8))).substring(0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JDK 21 runtime", ex);
        }
    }
}
