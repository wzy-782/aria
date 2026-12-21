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
import java.util.regex.Pattern;

/**
 * Opt-in, session-scoped, bounded, secret-redacted diagnostic turn-trace recorder.
 *
 * <p>Default OFF unless {@code -Daria.trace=true} at construction or {@link #setEnabled(boolean)}
 * is called with {@code true}. Performs zero disk writes unless {@link #export(Path, SessionContext)}
 * is explicitly invoked.
 */
public final class TurnTraceRecorder implements TurnTracePort {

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
        this(Boolean.getBoolean(PROPERTY_NAME), System::currentTimeMillis);
    }

    TurnTraceRecorder(boolean propertyEnabled, LongSupplier clockMs) {
        this.propertyEnabled = propertyEnabled;
        this.enabled = new AtomicBoolean(propertyEnabled);
        this.clockMs = clockMs == null ? System::currentTimeMillis : clockMs;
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
            long totalLatencyMs) {

        public TurnTrace {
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
        private final SessionContext session;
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

        private TurnBuilder(
                SessionContext session,
                String requestId,
                long timestampMs,
                long startNanos,
                String companionId,
                boolean planningActive,
                String playerMessage,
                CapturedContextSummary capturedContext) {
            this.session = session;
            this.playerUuid = session.playerUuid();
            this.requestId = redactAndBound(requestId, 128, playerUuid);
            this.timestampMs = timestampMs;
            this.startNanos = startNanos;
            this.companionId = redactAndBound(companionId, 32, playerUuid);
            this.planningActive = planningActive;
            this.playerMessage = redactAndBound(playerMessage, MAX_PLAYER_MESSAGE_CHARS, playerUuid);
            this.capturedContext = capturedContext == null ? CapturedContextSummary.EMPTY : capturedContext;
        }

        synchronized void setPlanningActive(boolean planningActive) {
            this.planningActive = planningActive;
        }

        synchronized void addGuardNotes(List<String> notes) {
            if (notes == null || notes.isEmpty()) {
                return;
            }
            for (String note : notes) {
                if (guardNotes.size() >= MAX_GUARD_NOTES) {
                    break;
                }
                String clean = redactAndBound(note, 160, playerUuid);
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
            rounds.add(new RoundTrace(
                    round,
                    finalRound,
                    redactAndBound(finishReason, 48, playerUuid),
                    nativeToolCalls,
                    redactAndBound(rawModelContent, MAX_RAW_MODEL_CONTENT_CHARS, playerUuid),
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
            List<ToolCallTrace> callTraces = new ArrayList<>();
            List<ExternalDocTrace> docTraces = new ArrayList<>();
            Set<String> seenDocIds = new LinkedHashSet<>();
            List<PlanningToolRequest> safeReqs = requests == null ? List.of() : requests;
            List<PlanningToolResult> safeResults = results == null ? List.of() : results;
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
                callTraces.add(toToolCallTrace(req.toolName(), req.arguments(), matched, playerUuid));
                if (matched != null) {
                    collectDocs(matched.addedExternalDocs(), docTraces, seenDocIds, playerUuid);
                }
            }
            for (int i = 0; i < safeResults.size() && callTraces.size() < MAX_TOOL_CALLS_PER_ROUND; i++) {
                PlanningToolResult res = safeResults.get(i);
                if (!consumed[i] && res != null) {
                    callTraces.add(toToolCallTrace(res.toolName(), Map.of(), res, playerUuid));
                    collectDocs(res.addedExternalDocs(), docTraces, seenDocIds, playerUuid);
                }
            }
            collectDocs(extraDocs, docTraces, seenDocIds, playerUuid);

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
                        redactAndBound(finalReply, MAX_FINAL_REPLY_CHARS, playerUuid),
                        redactAndBound(errorCode, 64, playerUuid),
                        redactAndBound(errorMessage, MAX_ERROR_MESSAGE_CHARS, playerUuid),
                        totalLatencyMs);
            }
        }

        SessionContext session() {
            return session;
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
        if (!enabled.get() || session == null || trace == null) {
            return;
        }
        synchronized (lock) {
            ArrayDeque<TurnTrace> deque = sessions.computeIfAbsent(session, ignored -> new ArrayDeque<>());
            while (deque.size() >= MAX_TURNS_PER_SESSION) {
                deque.removeFirst();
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
        if (Files.exists(normalizedDir, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(normalizedDir)) {
            throw new IOException("Export directory must not be a symbolic link");
        }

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
        String markdown = formatMarkdown(sessionLabel, exportedAt, turns, session.playerUuid());
        byte[] bytes = markdown.getBytes(StandardCharsets.UTF_8);

        Files.createDirectories(normalizedDir);
        if (Files.isSymbolicLink(normalizedDir)
                || (Files.exists(resolved, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(resolved))) {
            throw new IOException("Export target must not be a symbolic link");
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

    private static String formatMarkdown(
            String sessionLabel, Instant exportedAt, List<TurnTrace> turns, String playerUuid) {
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
                    .append(inline(t.requestId(), playerUuid)).append("`\n\n");
            sb.append("- timestamp_ms: ").append(t.timestampMs()).append('\n');
            sb.append("- companion_id: `").append(inline(t.companionId(), playerUuid)).append("`\n");
            sb.append("- planning_active: ").append(t.planningActive()).append('\n');
            sb.append("- total_latency_ms: ").append(t.totalLatencyMs()).append('\n');
            CapturedContextSummary ctx = t.capturedContext();
            sb.append("- context: dimension=`").append(inline(ctx.dimension(), playerUuid))
                    .append("`, biome=`").append(inline(ctx.biome(), playerUuid))
                    .append("`, main_hand=`").append(inline(ctx.mainHandItemId(), playerUuid))
                    .append("`, main_hand_mod=`").append(inline(ctx.mainHandModId(), playerUuid))
                    .append("`, changed_from=`").append(inline(ctx.mainHandChangedFrom(), playerUuid))
                    .append("`, nearby_count=").append(ctx.nearbyCount())
                    .append(", query_kind=`").append(inline(ctx.queryKind(), playerUuid))
                    .append("`, resolved_subject_id=`").append(inline(ctx.resolvedSubjectId(), playerUuid))
                    .append("`\n");
            if (!t.guardNotes().isEmpty()) {
                sb.append("- guard_notes: ");
                for (int n = 0; n < t.guardNotes().size(); n++) {
                    if (n > 0) {
                        sb.append(", ");
                    }
                    sb.append('`').append(inline(t.guardNotes().get(n), playerUuid)).append('`');
                }
                sb.append('\n');
            }
            if (!t.errorCode().isEmpty()) {
                sb.append("- error: `").append(inline(t.errorCode(), playerUuid)).append("`");
                if (!t.errorMessage().isEmpty()) {
                    sb.append(" — ").append(inline(t.errorMessage(), playerUuid));
                }
                sb.append('\n');
            }
            sb.append("\n### Player Message\n");
            appendFenced(sb, scrubExport(t.playerMessage(), playerUuid));

            for (RoundTrace r : t.rounds()) {
                sb.append("\n### Round ").append(r.round()).append('\n');
                sb.append("- final_round: ").append(r.finalRound())
                        .append(", finish_reason: `").append(inline(r.finishReason(), playerUuid))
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
                    appendFenced(sb, scrubExport(r.rawModelContent(), playerUuid));
                }
                for (ToolCallTrace tc : r.toolCalls()) {
                    sb.append("\n- tool `").append(inline(tc.toolName(), playerUuid))
                            .append("` status=`").append(inline(tc.statusCode(), playerUuid))
                            .append("` external=").append(tc.externalCall())
                            .append(" args=").append(inline(tc.arguments().toString(), playerUuid)).append('\n');
                    if (!tc.content().isEmpty()) {
                        appendFenced(sb, scrubExport(tc.content(), playerUuid));
                    }
                }
                for (ExternalDocTrace doc : r.externalDocs()) {
                    sb.append("- external_doc: title=`").append(inline(doc.title(), playerUuid))
                            .append("`, url=`").append(inline(doc.url(), playerUuid))
                            .append("`, version_mismatch=").append(doc.versionMismatch())
                            .append(", excerpt_len=").append(doc.excerptLen()).append('\n');
                }
            }

            if (!t.finalReply().isEmpty()) {
                sb.append("\n### Final Reply\n");
                appendFenced(sb, scrubExport(t.finalReply(), playerUuid));
            }
        }
        return sb.toString();
    }

    private static ToolCallTrace toToolCallTrace(
            String toolName, Map<String, String> args, PlanningToolResult result, String playerUuid) {
        Map<String, String> safeArgs = new TreeMap<>();
        if (args != null) {
            for (Map.Entry<String, String> entry : args.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank()) {
                    safeArgs.put(
                            redactAndBound(entry.getKey(), 64, playerUuid),
                            redactAndBound(entry.getValue(), 320, playerUuid));
                }
            }
        }
        if (result == null) {
            return new ToolCallTrace(toolName, safeArgs, "SKIPPED", false, "");
        }
        return new ToolCallTrace(
                redactAndBound(toolName.isEmpty() ? result.toolName() : toolName, 64, playerUuid),
                safeArgs,
                redactAndBound(result.statusCode(), 64, playerUuid),
                result.externalCall(),
                redactAndBound(result.effectiveContent(), MAX_TOOL_CONTENT_CHARS, playerUuid));
    }

    private static void collectDocs(
            List<ExternalDocumentEvidence> docs,
            List<ExternalDocTrace> out,
            Set<String> seenIds,
            String playerUuid) {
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
                    redactAndBound(doc.title(), 160, playerUuid),
                    redactAndBound(SecretRedactor.sanitizeUrlForLog(doc.sourceUrl()), MAX_SHORT_FIELD_CHARS, playerUuid),
                    doc.versionMismatchPossible(),
                    doc.excerpt().length()));
        }
    }

    private static String redactAndBound(String raw, int maxChars, String playerUuid) {
        if (raw == null || raw.isEmpty() || maxChars <= 0) {
            return "";
        }
        String redacted = (playerUuid != null && !playerUuid.isBlank())
                ? SecretRedactor.redact(raw, playerUuid)
                : SecretRedactor.redact(raw);
        if (redacted.length() <= maxChars) {
            return redacted;
        }
        int end = Character.isHighSurrogate(redacted.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
        return redacted.substring(0, end);
    }

    private static String scrubExport(String raw, String playerUuid) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String redacted = (playerUuid != null && !playerUuid.isBlank())
                ? SecretRedactor.redact(raw, playerUuid)
                : SecretRedactor.redact(raw);
        return UUID_PATTERN.matcher(redacted).replaceAll("[UUID]");
    }

    private static String inline(String raw, String playerUuid) {
        return scrubExport(raw, playerUuid).replace('\r', ' ').replace('\n', ' ').replace('`', '\'');
    }

    private static void appendFenced(StringBuilder sb, String text) {
        String fence = text.contains("```") ? "````" : "```";
        while (text.contains(fence)) {
            fence = fence + "`";
        }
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
