package com.aria.companion.runtime;

import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Thread-safe, save/session- and companion-scoped bounded ring buffer storing recent conversation
 * exchanges and ambient notices keyed by {@link SessionCompanionKey}
 * ({@code SessionContext + normalized companionId}).
 *
 * <p>Different saves, sessions, and companions never share history;
 * {@link #clearExcept(SessionContext)} strictly evicts all other sessions whenever the active
 * session rotates or ends.
 */
public final class ConversationHistoryStore {
    public static final int DEFAULT_MAX_ENTRIES = NativeTurnRequest.MAX_CONVERSATION_HISTORY_ENTRIES;
    public static final int DEFAULT_MAX_AMBIENT_NOTICES = AmbientReactionRequest.MAX_RECENT_NOTICES;

    private static final String DEFAULT_USER_SPEAKER = "player";

    record SessionCompanionKey(SessionContext session, String companionId) {
        SessionCompanionKey {
            Objects.requireNonNull(session, "session");
            companionId = PlanningCompanionId.fromId(companionId).id();
        }
    }

    private final int maxEntries;
    private final int maxAmbientNotices;
    private final Object lock = new Object();
    private final Map<SessionCompanionKey, SessionHistory> sessions = new HashMap<>();

    public ConversationHistoryStore() {
        this(DEFAULT_MAX_ENTRIES, DEFAULT_MAX_AMBIENT_NOTICES);
    }

    public ConversationHistoryStore(int maxEntries) {
        this(maxEntries, DEFAULT_MAX_AMBIENT_NOTICES);
    }

    public ConversationHistoryStore(int maxEntries, int maxAmbientNotices) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be > 0, got: " + maxEntries);
        }
        if (maxAmbientNotices <= 0) {
            throw new IllegalArgumentException("maxAmbientNotices must be > 0, got: " + maxAmbientNotices);
        }
        this.maxEntries = maxEntries;
        this.maxAmbientNotices = maxAmbientNotices;
    }

    public int maxEntries() {
        return maxEntries;
    }

    public int maxAmbientNotices() {
        return maxAmbientNotices;
    }

    /**
     * Records a completed user + assistant turn exchange for the default companion ({@code aria}).
     * Requires both entries to be non-blank and {@code maxEntries >= 2}.
     */
    public void recordExchange(
            SessionContext session,
            String userMessage,
            String speaker,
            String assistantDialogue,
            String narration,
            long timestampMs) {
        recordExchange(
                session,
                PlanningCompanionId.ARIA.id(),
                userMessage,
                speaker,
                assistantDialogue,
                narration,
                timestampMs);
    }

    /**
     * Records a completed user + assistant turn exchange into the {@code (session, companionId)}
     * bounded ring buffer. Both entries must be non-blank and {@code maxEntries >= 2} so unpaired
     * turns are never stored.
     */
    record ExchangeUndo(
            SessionCompanionKey key,
            SessionHistory historyInstance,
            long revision,
            List<ConversationHistoryEntry> previousEntries,
            ConversationHistoryEntry userEntry,
            ConversationHistoryEntry assistantEntry) {}

    public void recordExchange(
            SessionContext session,
            String companionId,
            String userMessage,
            String speaker,
            String assistantDialogue,
            String narration,
            long timestampMs) {
        recordExchangeWithUndo(session, companionId, userMessage, speaker, assistantDialogue, narration, timestampMs, "");
    }

    ExchangeUndo recordExchangeWithUndo(
            SessionContext session,
            String companionId,
            String userMessage,
            String speaker,
            String assistantDialogue,
            String narration,
            long timestampMs,
            String observedEntityId) {
        return recordExchangeWithUndo(
                session, companionId, userMessage, speaker, assistantDialogue, narration, timestampMs,
                observedEntityId, "");
    }

    ExchangeUndo recordExchangeWithUndo(
            SessionContext session,
            String companionId,
            String userMessage,
            String speaker,
            String assistantDialogue,
            String narration,
            long timestampMs,
            String observedEntityId,
            String observedMainHandId) {
        if (session == null || maxEntries < 2) {
            return null;
        }
        ConversationHistoryEntry userEntry =
                buildUserEntry(userMessage, timestampMs, observedEntityId, observedMainHandId);
        ConversationHistoryEntry assistantEntry =
                buildAssistantEntry(speaker, assistantDialogue, narration, timestampMs);
        if (userEntry == null || assistantEntry == null) {
            return null;
        }
        SessionCompanionKey key = new SessionCompanionKey(session, companionId);
        synchronized (lock) {
            SessionHistory history = sessions.computeIfAbsent(key, ignored -> new SessionHistory());
            List<ConversationHistoryEntry> previous = List.copyOf(history.entries);
            history.appendEntry(userEntry, maxEntries);
            history.appendEntry(assistantEntry, maxEntries);
            history.revision++;
            return new ExchangeUndo(key, history, history.revision, previous, userEntry, assistantEntry);
        }
    }

    void rollbackExchange(ExchangeUndo undo) {
        if (undo == null) {
            return;
        }
        synchronized (lock) {
            SessionHistory history = sessions.get(undo.key());
            if (history == null || history != undo.historyInstance()) {
                return;
            }
            if (history.revision == undo.revision()) {
                history.entries.clear();
                history.entries.addAll(undo.previousEntries());
                history.revision++;
            } else {
                boolean removed = history.entries.removeIf(
                        entry -> entry == undo.userEntry() || entry == undo.assistantEntry());
                if (removed) {
                    while (!history.entries.isEmpty()
                            && ConversationHistoryEntry.ROLE_ASSISTANT.equals(history.entries.peekFirst().role())) {
                        history.entries.removeFirst();
                    }
                    history.revision++;
                }
            }
            if (history.entries.isEmpty() && history.ambientNotices.isEmpty()) {
                sessions.remove(undo.key());
            }
        }
    }

    /**
     * Records an accepted ambient companion notice for the default companion ({@code aria}).
     */
    public void recordAmbient(SessionContext session, String speaker, String noticeText, long timestampMs) {
        recordAmbient(session, PlanningCompanionId.ARIA.id(), speaker, noticeText, timestampMs);
    }

    /**
     * Records an accepted ambient companion notice into both the {@code (session, companionId)}
     * conversation ring buffer (as role {@code ambient}) and the bounded recent ambient notices
     * ring buffer.
     */
    public void recordAmbient(
            SessionContext session, String companionId, String speaker, String noticeText, long timestampMs) {
        if (session == null || noticeText == null || noticeText.isBlank()) {
            return;
        }
        String redactedNotice = SecretRedactor.redact(noticeText);
        String redactedSpeaker = speaker == null ? "" : SecretRedactor.redact(speaker);
        ConversationHistoryEntry ambientEntry =
                ConversationHistoryEntry.ambient(redactedSpeaker, redactedNotice, timestampMs);
        if (ambientEntry.text().isBlank()) {
            return;
        }
        String singleLineNotice = InstalledModMetadata.sanitizeInline(
                ambientEntry.text(), ConversationHistoryEntry.MAX_TEXT_CHARS);
        SessionCompanionKey key = new SessionCompanionKey(session, companionId);
        synchronized (lock) {
            SessionHistory history = sessions.computeIfAbsent(key, ignored -> new SessionHistory());
            history.appendEntry(ambientEntry, maxEntries);
            if (!singleLineNotice.isBlank()) {
                history.appendAmbientNotice(singleLineNotice, maxAmbientNotices);
            }
            history.revision++;
        }
    }

    /**
     * Returns an immutable chronological snapshot (oldest first) of the default companion's
     * ({@code aria}) conversation history for {@code session}.
     */
    public List<ConversationHistoryEntry> snapshot(SessionContext session) {
        return snapshot(session, PlanningCompanionId.ARIA.id());
    }

    /**
     * Returns an immutable chronological snapshot (oldest first) of the {@code (session, companionId)}
     * conversation history.
     */
    public List<ConversationHistoryEntry> snapshot(SessionContext session, String companionId) {
        if (session == null) {
            return List.of();
        }
        SessionCompanionKey key = new SessionCompanionKey(session, companionId);
        synchronized (lock) {
            SessionHistory history = sessions.get(key);
            if (history == null || history.entries.isEmpty()) {
                return List.of();
            }
            return List.copyOf(history.entries);
        }
    }

    /**
     * Returns up to {@code limit} most recent ambient notices for the default companion ({@code aria})
     * in chronological order.
     */
    public List<String> recentAmbientNotices(SessionContext session, int limit) {
        return recentAmbientNotices(session, PlanningCompanionId.ARIA.id(), limit);
    }

    /**
     * Returns up to {@code limit} most recent ambient notices for {@code (session, companionId)}
     * in chronological order.
     */
    public List<String> recentAmbientNotices(SessionContext session, String companionId, int limit) {
        if (session == null || limit <= 0) {
            return List.of();
        }
        SessionCompanionKey key = new SessionCompanionKey(session, companionId);
        synchronized (lock) {
            SessionHistory history = sessions.get(key);
            if (history == null || history.ambientNotices.isEmpty()) {
                return List.of();
            }
            int size = history.ambientNotices.size();
            int skip = Math.max(0, size - limit);
            List<String> result = new ArrayList<>(Math.min(size, limit));
            int index = 0;
            for (String notice : history.ambientNotices) {
                if (index++ >= skip) {
                    result.add(notice);
                }
            }
            return List.copyOf(result);
        }
    }

    /**
     * Evicts all sessions other than {@code keepSessionOrNull}, or clears every session when {@code null}.
     */
    public void clearExcept(SessionContext keepSessionOrNull) {
        synchronized (lock) {
            if (keepSessionOrNull == null) {
                sessions.clear();
                return;
            }
            sessions.keySet().removeIf(key -> !Objects.equals(key.session(), keepSessionOrNull));
        }
    }

    private static ConversationHistoryEntry buildUserEntry(
            String userMessage, long timestampMs, String observedEntityId, String observedMainHandId) {
        if (userMessage == null || userMessage.isBlank()) {
            return null;
        }
        ConversationHistoryEntry entry = new ConversationHistoryEntry(
                ConversationHistoryEntry.ROLE_USER,
                DEFAULT_USER_SPEAKER,
                SecretRedactor.redact(userMessage),
                null,
                timestampMs,
                observedEntityId,
                observedMainHandId);
        return entry.text().isEmpty() ? null : entry;
    }

    private static ConversationHistoryEntry buildAssistantEntry(
            String speaker, String assistantDialogue, String narration, long timestampMs) {
        if (assistantDialogue == null || assistantDialogue.isBlank()) {
            return null;
        }
        String safeSpeaker = speaker == null ? "" : SecretRedactor.redact(speaker);
        String safeDialogue = SecretRedactor.redact(assistantDialogue);
        String safeNarration = narration == null ? null : SecretRedactor.redact(narration);
        ConversationHistoryEntry entry =
                ConversationHistoryEntry.assistant(safeSpeaker, safeDialogue, safeNarration, timestampMs);
        return entry.text().isEmpty() ? null : entry;
    }

    private static final class SessionHistory {
        final ArrayDeque<ConversationHistoryEntry> entries = new ArrayDeque<>();
        final ArrayDeque<String> ambientNotices = new ArrayDeque<>();
        long revision;

        void appendEntry(ConversationHistoryEntry entry, int capacity) {
            while (entries.size() >= capacity) {
                entries.removeFirst();
            }
            entries.addLast(entry);
            while (!entries.isEmpty()
                    && ConversationHistoryEntry.ROLE_ASSISTANT.equals(entries.peekFirst().role())) {
                entries.removeFirst();
            }
        }

        void appendAmbientNotice(String notice, int capacity) {
            while (ambientNotices.size() >= capacity) {
                ambientNotices.removeFirst();
            }
            ambientNotices.addLast(notice);
        }
    }
}
