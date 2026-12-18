package com.aria.companion.runtime;

import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Thread-safe, save/session-scoped bounded ring buffer storing recent conversation exchanges
 * and ambient notices keyed by {@link SessionContext} ({@code saveId + playerUuid + sessionId}).
 *
 * <p>Different saves and sessions never share history; {@link #clearExcept(SessionContext)}
 * strictly evicts all other sessions whenever the active session rotates or ends.
 */
public final class ConversationHistoryStore {
    public static final int DEFAULT_MAX_ENTRIES = NativeTurnRequest.MAX_CONVERSATION_HISTORY_ENTRIES;
    public static final int DEFAULT_MAX_AMBIENT_NOTICES = AmbientReactionRequest.MAX_RECENT_NOTICES;

    private static final String DEFAULT_USER_SPEAKER = "player";

    private final int maxEntries;
    private final int maxAmbientNotices;
    private final Object lock = new Object();
    private final Map<SessionContext, SessionHistory> sessions = new HashMap<>();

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
     * Records a completed user + assistant turn exchange into the session's bounded ring buffer.
     * Blank or formatting-only inputs are safely skipped.
     */
    public void recordExchange(
            SessionContext session,
            String userMessage,
            String speaker,
            String assistantDialogue,
            String narration,
            long timestampMs) {
        if (session == null) {
            return;
        }
        ConversationHistoryEntry userEntry = buildUserEntry(userMessage, timestampMs);
        ConversationHistoryEntry assistantEntry =
                buildAssistantEntry(speaker, assistantDialogue, narration, timestampMs);
        if (userEntry == null && assistantEntry == null) {
            return;
        }
        synchronized (lock) {
            SessionHistory history = sessions.computeIfAbsent(session, ignored -> new SessionHistory());
            if (userEntry != null) {
                history.appendEntry(userEntry, maxEntries);
            }
            if (assistantEntry != null) {
                history.appendEntry(assistantEntry, maxEntries);
            }
        }
    }

    /**
     * Records an accepted ambient companion notice into both the conversation ring buffer
     * (as role {@code ambient}) and the bounded recent ambient notices ring buffer.
     */
    public void recordAmbient(SessionContext session, String speaker, String noticeText, long timestampMs) {
        if (session == null || noticeText == null || noticeText.isBlank()) {
            return;
        }
        String redactedNotice = SecretRedactor.redact(noticeText);
        String redactedSpeaker = speaker == null ? "" : SecretRedactor.redact(speaker);
        ConversationHistoryEntry ambientEntry =
                ConversationHistoryEntry.ambient(redactedSpeaker, redactedNotice, timestampMs);
        if (ambientEntry.text().isEmpty()) {
            return;
        }
        String singleLineNotice = collapseSingleLine(ambientEntry.text());
        synchronized (lock) {
            SessionHistory history = sessions.computeIfAbsent(session, ignored -> new SessionHistory());
            history.appendEntry(ambientEntry, maxEntries);
            if (!singleLineNotice.isEmpty()) {
                history.appendAmbientNotice(singleLineNotice, maxAmbientNotices);
            }
        }
    }

    /**
     * Returns an immutable chronological snapshot (oldest first) of the session's conversation history.
     */
    public List<ConversationHistoryEntry> snapshot(SessionContext session) {
        if (session == null) {
            return List.of();
        }
        synchronized (lock) {
            SessionHistory history = sessions.get(session);
            if (history == null || history.entries.isEmpty()) {
                return List.of();
            }
            return List.copyOf(history.entries);
        }
    }

    /**
     * Returns up to {@code limit} most recent ambient notices for the session in chronological order.
     */
    public List<String> recentAmbientNotices(SessionContext session, int limit) {
        if (session == null || limit <= 0) {
            return List.of();
        }
        synchronized (lock) {
            SessionHistory history = sessions.get(session);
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
            sessions.keySet().removeIf(key -> !Objects.equals(key, keepSessionOrNull));
        }
    }

    /**
     * Clears all stored conversation histories and ambient notices across every session.
     */
    public void clearAll() {
        synchronized (lock) {
            sessions.clear();
        }
    }

    private static ConversationHistoryEntry buildUserEntry(String userMessage, long timestampMs) {
        if (userMessage == null || userMessage.isBlank()) {
            return null;
        }
        ConversationHistoryEntry entry = ConversationHistoryEntry.user(
                DEFAULT_USER_SPEAKER, SecretRedactor.redact(userMessage), timestampMs);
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

    private static String collapseSingleLine(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean prevSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch) || ch < 0x20 || ch == 0x7F) {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
            } else {
                out.append(ch);
                prevSpace = false;
            }
        }
        return out.toString().trim();
    }

    private static final class SessionHistory {
        final ArrayDeque<ConversationHistoryEntry> entries = new ArrayDeque<>();
        final ArrayDeque<String> ambientNotices = new ArrayDeque<>();

        void appendEntry(ConversationHistoryEntry entry, int capacity) {
            while (entries.size() >= capacity) {
                entries.removeFirst();
            }
            entries.addLast(entry);
        }

        void appendAmbientNotice(String notice, int capacity) {
            while (ambientNotices.size() >= capacity) {
                ambientNotices.removeFirst();
            }
            ambientNotices.addLast(notice);
        }
    }
}
