package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/**
 * Pure Java, Minecraft-independent state machine for Aria's private Chinese dialogue overlay.
 * Implements {@link DialogueUiCallback} and enforces bounded history, draft preservation,
 * cancellation/session staleness guards, duplicate-reply suppression, and CJK line wrapping.
 */
public final class DialogueViewState implements DialogueUiCallback {
    public static final int DEFAULT_MAX_HISTORY = 80;
    public static final int MAX_DRAFT_LENGTH = 500;
    private static final int MAX_SEEN_REPLY_IDS = 128;
    private static final int MAX_SEEN_AMBIENT_IDS = 128;
    private static final int MAX_CANCELLED_REQUEST_IDS = 64;
    private static final int MAX_COMPANION_SCOPES = 8;
    private static final int MAX_NARRATION_CHARS = 160;
    static final int MAX_PENDING_STATUS_CHARS = 48;
    static final int MAX_TRANSCRIPT_COPY_CHARS = 64_000;
    private static final String DEFAULT_SPEAKER_NAME = "Aria";
    private static final String DEFAULT_SUMMON_KEY_LABEL = "G";
    private static final String LINE_START_FORBIDDEN_PUNCT = "，。！？、；：）】》」』”’.,!?;:)";
    private static final Pattern RAW_REGISTRY_ID_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_/:.-])(?!(?:https?|ftp):)(?=[a-z0-9_.-]*[a-z])[a-z0-9_.-]{2,64}:[a-z0-9_./-]{1,128}");
    private static final AtomicLong CLOUD_CONFIG_REVISION = new AtomicLong(0L);

    public enum EntryRole {
        PLAYER,
        ARIA,
        SYSTEM,
        ERROR,
        NARRATION,
        ACTION_RECEIPT
    }

    public enum SubmitOutcome {
        EMPTY,
        ALREADY_PENDING,
        SENT,
        LOCAL_CONTROL_HANDLED,
        LOCAL_CONTROL_UNAVAILABLE,
        OFFLINE_DRAFT_PRESERVED,
        SEND_FAILED_DRAFT_PRESERVED
    }

    public enum OnboardingState {
        NONE,
        UNCONFIGURED_SESSION_KEY,
        CONFIGURED_DEGRADED,
        LEGACY_OFFLINE
    }

    public record DialogueEntry(
            String id,
            EntryRole role,
            String speaker,
            String text,
            long timestampMs,
            String requestId,
            String modeTag,
            AllowedActionType verifiedAction) {
        public DialogueEntry {
            if (verifiedAction != AllowedActionType.FOLLOW
                    && verifiedAction != AllowedActionType.STAY
                    && verifiedAction != AllowedActionType.LOOK_AT_PLAYER) {
                verifiedAction = null;
            }
        }

        public DialogueEntry(
                String id,
                EntryRole role,
                String speaker,
                String text,
                long timestampMs,
                String requestId,
                String modeTag) {
            this(id, role, speaker, text, timestampMs, requestId, modeTag, null);
        }
    }

    private record CompanionUiScope(
            List<DialogueEntry> entries,
            List<String> seenReplyIds,
            List<String> seenAmbientIds,
            CompanionMood callbackMood) {}

    private final int maxHistory;
    private final OverheadBubbleState overheadBubbleState;
    private final LongSupplier clockMs;

    private final ArrayDeque<DialogueEntry> entries = new ArrayDeque<>();
    private final LinkedHashSet<String> seenReplyIds = new LinkedHashSet<>();
    private final LinkedHashSet<String> seenAmbientIds = new LinkedHashSet<>();
    private final LinkedHashSet<String> cancelledRequestIds = new LinkedHashSet<>();
    private final LinkedHashMap<String, CompanionUiScope> scopesByCompanion = new LinkedHashMap<>();

    private String draftInput = "";
    private String lastSentText = null;
    private String lastSentRequestId = null;
    private long lastSentCloudRevision = -1L;
    private boolean pending = false;
    private String activeRequestId = null;
    private String explicitRequestId = null;
    private String pendingStatusText = "";
    private boolean lastRequestCancelled = false;
    private ConnectionState connectionState = ConnectionState.OFFLINE;
    private String connectionDetail = "";
    private boolean runtimeCloudDegraded = false;
    private long degradedAtCloudRevision = 0L;
    private boolean sawCloudDegradedSinceFailure = false;
    private boolean sawLiveInCurrentSession = false;
    private ConnectionState lastActionPortState = null;
    private String provisionalDegradeRequestId = null;
    private long stalePortDegradeRevision = -1L;
    private boolean inSubmitDraft = false;
    private long inSubmitCloudRevision = -1L;
    private String statusNotice = "";
    private String lastLocalControlUnavailableNotice = null;
    private Supplier<String> summonKeyLabelSupplier = () -> DEFAULT_SUMMON_KEY_LABEL;
    private boolean silentMode = false;
    private String activeSpeakerName = DEFAULT_SPEAKER_NAME;
    private String activeCompanionId = null;
    private CompanionMood callbackMood = null;
    private AllowedActionType lastVerifiedModeAction = null;
    private PinnedCrosshairTarget pinnedTarget = null;
    private String pinnedDimensionId = null;
    private boolean detailRequested = false;
    private volatile SessionContext currentSession = null;
    private String lastActiveSaveId = null;
    private volatile boolean sessionEnded = false;
    private volatile long sessionGeneration = 0L;
    private long entrySequence = 0L;
    private long terminalEventSeq = 0L;
    private Runnable changeListener;
    private Runnable pendingStateListener;
    private Consumer<String> ambientNoticeListener;
    private boolean lastNotifiedPending = false;
    private boolean lastNotifiedExplicitPending = false;
    private String lastNotifiedActiveRequestId = null;

    public DialogueViewState() {
        this(new OverheadBubbleState(), DEFAULT_MAX_HISTORY, System::currentTimeMillis);
    }

    public DialogueViewState(OverheadBubbleState overheadBubbleState) {
        this(overheadBubbleState, DEFAULT_MAX_HISTORY, System::currentTimeMillis);
    }

    public DialogueViewState(OverheadBubbleState overheadBubbleState, int maxHistory, LongSupplier clockMs) {
        this.overheadBubbleState = Objects.requireNonNull(overheadBubbleState, "overheadBubbleState");
        this.maxHistory = Math.max(4, maxHistory);
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    /**
     * Resolves the non-intrusive onboarding strip state using only non-secret, non-mutating
     * configuration checks. Never triggers a connection test, mutates configuration, or reads
     * credential previews or status details.
     */
    public static OnboardingState resolveOnboardingState(
            CloudConnectionTestResult.CloudConfigPort cloudPort, ConnectionState connectionState) {
        if (connectionState == ConnectionState.CONNECTED_FAKE) {
            return OnboardingState.NONE;
        }
        if (cloudPort == null) {
            return connectionState == ConnectionState.CONNECTED_LIVE
                    ? OnboardingState.NONE
                    : OnboardingState.UNCONFIGURED_SESSION_KEY;
        }
        NativeRuntimeMode mode = cloudPort.runtimeMode();
        if (mode == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
            return OnboardingState.NONE;
        }
        if (mode == NativeRuntimeMode.LEGACY_PYTHON_HTTP) {
            return (connectionState == ConnectionState.OFFLINE
                            || connectionState == ConnectionState.DISCONNECTED
                            || connectionState == ConnectionState.DEGRADED)
                    ? OnboardingState.LEGACY_OFFLINE
                    : OnboardingState.NONE;
        }
        if (mode == null) {
            return connectionState == ConnectionState.CONNECTED_LIVE
                    ? OnboardingState.NONE
                    : OnboardingState.UNCONFIGURED_SESSION_KEY;
        }
        CloudProviderConfig cfg = cloudPort.currentConfig();
        boolean valid = cfg != null && cfg.validateForLiveCall().isEmpty();
        boolean hasCred = valid && cloudPort.hasCredentialForCurrentEndpoint();
        if (!valid || !hasCred) {
            return OnboardingState.UNCONFIGURED_SESSION_KEY;
        }
        if (connectionState == ConnectionState.DEGRADED || connectionState == ConnectionState.OFFLINE) {
            return OnboardingState.CONFIGURED_DEGRADED;
        }
        return OnboardingState.NONE;
    }

    public void setChangeListener(Runnable changeListener) {
        this.changeListener = changeListener;
    }

    public void clearChangeListener(Runnable expected) {
        if (expected != null && this.changeListener == expected) {
            this.changeListener = null;
        }
    }

    boolean isChangeListener(Runnable expected) {
        return this.changeListener == expected;
    }

    public void setPendingStateListener(Runnable listener) {
        this.pendingStateListener = listener;
    }

    public void setAmbientNoticeListener(Consumer<String> listener) {
        this.ambientNoticeListener = listener;
    }

    void setSummonKeyLabelSupplier(Supplier<String> supplier) {
        this.summonKeyLabelSupplier = supplier != null ? supplier : () -> DEFAULT_SUMMON_KEY_LABEL;
    }

    public OverheadBubbleState getOverheadBubbleState() {
        return overheadBubbleState;
    }

    public List<DialogueEntry> getEntries() {
        return List.copyOf(entries);
    }

    public int getHistoryCount() {
        return entries.size();
    }

    public record TranscriptCopy(String text, int entryCount) {}

    /**
     * Formats up to the last {@link #DEFAULT_MAX_HISTORY} entries of the active session transcript
     * as redacted, bounded plain text suitable for copying to the clipboard, keeping the newest
     * entries within {@link #MAX_TRANSCRIPT_COPY_CHARS}.
     */
    public String formatTranscriptForCopy() {
        return formatTranscriptCopy().text();
    }

    public TranscriptCopy formatTranscriptCopy() {
        if (this.entries.isEmpty()) {
            return new TranscriptCopy("", 0);
        }
        int skip = Math.max(0, this.entries.size() - DEFAULT_MAX_HISTORY);
        List<String> formatted = new ArrayList<>(Math.min(this.entries.size(), DEFAULT_MAX_HISTORY));
        int idx = 0;
        for (DialogueEntry entry : this.entries) {
            if (idx++ < skip) {
                continue;
            }
            String text = redactMultilineText(entry.text());
            if (text.isEmpty()) {
                continue;
            }
            String speaker = redactSingleLine(entry.speaker());
            String raw = (!speaker.isEmpty() && entry.role() != EntryRole.ACTION_RECEIPT)
                    ? speaker + ": " + text
                    : text;
            String redacted = SecretRedactor.redact(raw);
            if (!redacted.isEmpty()) {
                formatted.add(redacted);
            }
        }
        if (formatted.isEmpty()) {
            return new TranscriptCopy("", 0);
        }
        int firstIncluded = formatted.size();
        int used = 0;
        for (int i = formatted.size() - 1; i >= 0; i--) {
            int lineLen = formatted.get(i).length();
            int needed = firstIncluded == formatted.size() ? lineLen : lineLen + 1;
            if (used + needed > MAX_TRANSCRIPT_COPY_CHARS) {
                break;
            }
            used += needed;
            firstIncluded = i;
        }
        if (firstIncluded == formatted.size()) {
            return new TranscriptCopy(
                    truncateTailWithEllipsis(formatted.get(formatted.size() - 1), MAX_TRANSCRIPT_COPY_CHARS), 1);
        }
        List<String> kept = formatted.subList(firstIncluded, formatted.size());
        String joined = SecretRedactor.redact(String.join("\n", kept));
        if (joined.length() > MAX_TRANSCRIPT_COPY_CHARS) {
            joined = truncateTailWithEllipsis(joined, MAX_TRANSCRIPT_COPY_CHARS);
        }
        return new TranscriptCopy(joined, kept.size());
    }

    private static String truncateTailWithEllipsis(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        if (maxChars <= 1) {
            return maxChars == 1 ? "…" : "";
        }
        int start = text.length() - (maxChars - 1);
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))
                && Character.isHighSurrogate(text.charAt(start - 1))) {
            start++;
        }
        return "…" + text.substring(start);
    }

    public String getDraftInput() {
        return draftInput;
    }

    public void setDraftInput(String text) {
        if (text == null) {
            this.draftInput = "";
        } else if (text.length() > MAX_DRAFT_LENGTH) {
            this.draftInput = text.substring(0, MAX_DRAFT_LENGTH);
        } else {
            this.draftInput = text;
        }
    }

    public boolean isPending() {
        return pending;
    }

    public boolean isExplicitQuestionPending() {
        return pending
                && explicitRequestId != null
                && !explicitRequestId.isBlank()
                && explicitRequestId.equals(activeRequestId);
    }

    public String getActiveRequestId() {
        return activeRequestId;
    }

    public String getPendingStatusText() {
        return pendingStatusText;
    }

    public boolean wasLastRequestCancelled() {
        return lastRequestCancelled;
    }

    public ConnectionState getConnectionState() {
        return connectionState;
    }

    public String getConnectionDetail() {
        return connectionDetail;
    }

    public boolean isOffline() {
        return connectionState == ConnectionState.OFFLINE || connectionState == ConnectionState.DISCONNECTED;
    }

    public String getModeBadgeLabel() {
        return switch (connectionState) {
            case CONNECTED_LIVE -> "云端推理";
            case CONNECTED_FAKE -> "离线演示";
            case DEGRADED -> "离线降级";
            case CONNECTING -> "连接中…";
            case OFFLINE, DISCONNECTED -> "离线";
        };
    }

    public String getModeBadgeTranslationKey() {
        return switch (connectionState) {
            case CONNECTED_LIVE -> "screen.aria.dialogue.mode_live";
            case CONNECTED_FAKE -> "screen.aria.dialogue.mode_fake";
            case DEGRADED -> "screen.aria.dialogue.mode_offline";
            case CONNECTING -> "screen.aria.dialogue.mode_connecting";
            case OFFLINE, DISCONNECTED -> "screen.aria.dialogue.mode_disconnected";
        };
    }

    public String getStatusNotice() {
        return statusNotice;
    }

    void setStatusNotice(String message) {
        String clean = redactSingleLine(message);
        this.statusNotice = clean;
        this.lastLocalControlUnavailableNotice = null;
        notifyChanged();
    }

    boolean isLocalControlUnavailableNotice() {
        return this.lastLocalControlUnavailableNotice != null
                && this.lastLocalControlUnavailableNotice.equals(this.statusNotice);
    }

    static String formatLocalControlUnavailableNotice(String keyLabel) {
        String clean = OverheadBubbleState.sanitizeSingleLine(keyLabel);
        String key = clean.isEmpty() ? DEFAULT_SUMMON_KEY_LABEL : clean;
        return "当前无法执行同伴控制，请确认已进入存档，或按 " + key + " / 输入 /aria summon 呼唤同伴。";
    }

    public boolean isSilentMode() {
        return silentMode;
    }

    public void syncSilentMode(boolean silent) {
        if (this.silentMode == silent) {
            return;
        }
        this.silentMode = silent;
        notifyChanged();
    }

    public Optional<CompanionMood> getCallbackMood() {
        return Optional.ofNullable(this.callbackMood);
    }

    public Optional<PinnedCrosshairTarget> getPinnedTarget() {
        return Optional.ofNullable(this.pinnedTarget);
    }

    public String getPinnedDimensionId() {
        return this.pinnedDimensionId;
    }

    public void setPinnedTarget(PinnedCrosshairTarget target) {
        setPinnedTarget(target, null);
    }

    public void setPinnedTarget(PinnedCrosshairTarget target, String dimensionId) {
        if (target == null || !target.isValid() || this.sessionEnded) {
            clearPinnedTarget();
            return;
        }
        String normalizedDim = (dimensionId == null || dimensionId.isBlank()) ? null : dimensionId.trim();
        if (Objects.equals(this.pinnedTarget, target) && Objects.equals(this.pinnedDimensionId, normalizedDim)) {
            return;
        }
        this.pinnedTarget = target;
        this.pinnedDimensionId = normalizedDim;
        notifyChanged();
    }

    public void clearPinnedTarget() {
        if (this.pinnedTarget == null && this.pinnedDimensionId == null) {
            return;
        }
        this.pinnedTarget = null;
        this.pinnedDimensionId = null;
        notifyChanged();
    }

    public String getActiveCompanionId() {
        return this.activeCompanionId;
    }

    /**
     * Returns the most recent verified {@code FOLLOW} or {@code STAY} action in the current
     * session for the active companion, cleared on session reset or companion switch.
     */
    public Optional<AllowedActionType> getLastVerifiedModeAction() {
        return Optional.ofNullable(this.lastVerifiedModeAction);
    }

    /**
     * Binds or switches the authoritative active companion scope within the current session.
     * The initial bind from {@code null} preserves existing entries so pre-populated session
     * state is not wiped when the first snapshot arrives.
     *
     * @return {@code true} only when switching between two distinct non-null companion IDs
     */
    public boolean setActiveCompanionId(String companionId) {
        if (companionId == null || companionId.isBlank()) {
            return false;
        }
        String normalized = companionId.trim().toLowerCase(Locale.ROOT);
        if (this.activeCompanionId == null) {
            this.activeCompanionId = normalized;
            return false;
        }
        if (this.activeCompanionId.equals(normalized)) {
            return false;
        }

        // Pop the target scope before inserting so bounded eviction cannot drop the scope being restored.
        CompanionUiScope restored = this.scopesByCompanion.remove(normalized);
        // Re-insert at the tail so bounded eviction drops the least-recently-saved companion scope.
        this.scopesByCompanion.remove(this.activeCompanionId);
        this.scopesByCompanion.put(
                this.activeCompanionId,
                new CompanionUiScope(
                        List.copyOf(this.entries),
                        List.copyOf(this.seenReplyIds),
                        List.copyOf(this.seenAmbientIds),
                        this.callbackMood));
        while (this.scopesByCompanion.size() > MAX_COMPANION_SCOPES) {
            String eldest = this.scopesByCompanion.keySet().iterator().next();
            this.scopesByCompanion.remove(eldest);
        }

        if (this.activeRequestId != null && !this.activeRequestId.isBlank()) {
            recordCancelledRequestId(this.activeRequestId);
        }
        if (this.lastSentRequestId != null && !this.lastSentRequestId.isBlank()) {
            recordCancelledRequestId(this.lastSentRequestId);
        }
        this.terminalEventSeq++;
        this.pending = false;
        this.activeRequestId = null;
        this.explicitRequestId = null;
        this.pendingStatusText = "";
        this.lastRequestCancelled = false;
        this.lastSentText = null;
        this.lastSentRequestId = null;
        this.lastSentCloudRevision = -1L;
        this.provisionalDegradeRequestId = null;
        // Never restore a previous companion's pinned crosshair target or fallback mode on switch-back.
        this.pinnedTarget = null;
        this.pinnedDimensionId = null;
        this.lastVerifiedModeAction = null;
        this.overheadBubbleState.clear();
        this.statusNotice = "";
        this.lastLocalControlUnavailableNotice = null;

        this.activeCompanionId = normalized;
        this.entries.clear();
        this.seenReplyIds.clear();
        this.seenAmbientIds.clear();
        if (restored != null) {
            this.entries.addAll(restored.entries());
            this.seenReplyIds.addAll(restored.seenReplyIds());
            this.seenAmbientIds.addAll(restored.seenAmbientIds());
            this.callbackMood = restored.callbackMood();
        } else {
            this.callbackMood = null;
        }
        notifyChanged();
        return true;
    }

    public String getActiveSpeakerName() {
        return activeSpeakerName;
    }

    public void setActiveSpeakerName(String name) {
        String sanitized = OverheadBubbleState.sanitizeSingleLine(name);
        String next = sanitized.isEmpty() ? DEFAULT_SPEAKER_NAME : sanitized;
        if (Objects.equals(this.activeSpeakerName, next)) {
            return;
        }
        this.activeSpeakerName = next;
        notifyChanged();
    }

    public boolean isDetailRequested() {
        return detailRequested;
    }

    public void setDetailRequested(boolean detailRequested) {
        if (this.detailRequested == detailRequested) {
            return;
        }
        this.detailRequested = detailRequested;
        notifyChanged();
    }

    public boolean toggleDetailRequested() {
        this.detailRequested = !this.detailRequested;
        notifyChanged();
        return this.detailRequested;
    }

    public Optional<SessionContext> getCurrentSession() {
        return Optional.ofNullable(currentSession);
    }

    boolean isSessionEnded() {
        return this.sessionEnded;
    }

    long getSessionGeneration() {
        return this.sessionGeneration;
    }

    static void recordCloudReconfiguration() {
        CLOUD_CONFIG_REVISION.incrementAndGet();
    }

    public void syncFromActionPort(DialogueActionPort port) {
        if (port == null) {
            return;
        }
        this.silentMode = port.isSilentMode();
        ConnectionState portState = port.getConnectionState();
        Optional<SessionContext> active = port.getActiveSession();
        if (active != null && active.isPresent() && !Objects.equals(this.currentSession, active.get())) {
            if (portState != null) {
                this.connectionState = portState;
            }
            onSessionChanged(active.get());
            if (portState != null) {
                this.lastActionPortState = portState;
                if (this.connectionState == ConnectionState.CONNECTED_LIVE) {
                    this.sawLiveInCurrentSession = true;
                }
            }
            return;
        }
        if (portState != null) {
            ConnectionState prevPortState = this.lastActionPortState;
            this.lastActionPortState = portState;
            if (prevPortState == ConnectionState.CONNECTED_LIVE
                    && (portState == ConnectionState.DEGRADED || portState == ConnectionState.OFFLINE)) {
                // Do not overwrite degradedAtCloudRevision on a delayed poll of an already-latched failure.
                if (!this.runtimeCloudDegraded) {
                    if (this.stalePortDegradeRevision >= 0L
                            && this.stalePortDegradeRevision < CLOUD_CONFIG_REVISION.get()) {
                        long staleRev = this.stalePortDegradeRevision;
                        this.stalePortDegradeRevision = -1L;
                        latchRuntimeCloudDegradedAt(staleRev, null);
                    } else {
                        this.stalePortDegradeRevision = -1L;
                        latchRuntimeCloudDegradedAt(
                                CLOUD_CONFIG_REVISION.get(), currentStaleInFlightRequestId());
                    }
                } else {
                    this.stalePortDegradeRevision = -1L;
                }
                this.connectionState = portState;
            } else if (portState == ConnectionState.CONNECTED_LIVE) {
                this.stalePortDegradeRevision = -1L;
                if (this.runtimeCloudDegraded) {
                    boolean portRecovered = prevPortState != null && prevPortState != ConnectionState.CONNECTED_LIVE;
                    boolean reconfigured = CLOUD_CONFIG_REVISION.get() > this.degradedAtCloudRevision;
                    if (portRecovered || reconfigured) {
                        clearRuntimeCloudDegraded();
                        this.connectionState = ConnectionState.CONNECTED_LIVE;
                        this.sawLiveInCurrentSession = true;
                    } else {
                        this.connectionState = ConnectionState.DEGRADED;
                    }
                } else {
                    this.connectionState = ConnectionState.CONNECTED_LIVE;
                    this.sawLiveInCurrentSession = true;
                }
            } else {
                this.connectionState = portState;
            }
        }
        notifyChanged();
    }

    void syncFromCloudPort(ConnectionState cloudState) {
        if (cloudState == null) {
            return;
        }
        ConnectionState next = cloudState;
        if (cloudState == ConnectionState.CONNECTED_LIVE && this.runtimeCloudDegraded) {
            if (CLOUD_CONFIG_REVISION.get() > this.degradedAtCloudRevision || this.sawCloudDegradedSinceFailure) {
                clearRuntimeCloudDegraded();
            } else {
                next = ConnectionState.DEGRADED;
            }
        } else if (cloudState != ConnectionState.CONNECTED_LIVE && this.runtimeCloudDegraded) {
            this.sawCloudDegradedSinceFailure = true;
        }
        if (next != this.connectionState) {
            this.connectionDetail = "";
        }
        this.connectionState = next;
        if (next == ConnectionState.CONNECTED_LIVE) {
            this.sawLiveInCurrentSession = true;
        }
        if ((next == ConnectionState.CONNECTED_LIVE || next == ConnectionState.CONNECTED_FAKE)
                && this.statusNotice.contains("未连接")) {
            this.statusNotice = "";
        }
        notifyChanged();
    }

    public SubmitOutcome submitDraft(DialogueActionPort port, boolean detailRequested) {
        String trimmed = sanitizeMultilineText(draftInput);
        if (trimmed.isEmpty()) {
            return SubmitOutcome.EMPTY;
        }

        // Direct explicit movement commands ("跟我来" / "在这里等我") execute locally even when offline.
        Optional<AllowedActionType> directCmd = ActionAllowlist.detectDirectLocalCommand(trimmed);
        if (directCmd.isPresent()) {
            boolean dispatched = issueLocalControlInternal(port, directCmd.get(), trimmed);
            if (dispatched) {
                this.draftInput = "";
                notifyChanged();
                return SubmitOutcome.LOCAL_CONTROL_HANDLED;
            }
            notifyChanged();
            return SubmitOutcome.LOCAL_CONTROL_UNAVAILABLE;
        }

        // Exact-match silent-mode commands execute locally even while pending or offline.
        Optional<Boolean> directSilent = ActionAllowlist.detectDirectSilentModeCommand(trimmed);
        if (directSilent.isPresent()) {
            if (port == null) {
                this.statusNotice = "本地同伴控制暂不可用。";
                this.lastLocalControlUnavailableNotice = null;
                notifyChanged();
                return SubmitOutcome.LOCAL_CONTROL_UNAVAILABLE;
            }
            boolean target = directSilent.get();
            this.silentMode = target;
            try {
                port.setSilentMode(target);
            } catch (RuntimeException ignored) {
                // Keep UI state consistent even if backend sync is temporarily unavailable.
            }
            appendEntry(EntryRole.PLAYER, "你", trimmed, "", "local");
            this.statusNotice = formatSilentModeNotice(target);
            this.lastLocalControlUnavailableNotice = null;
            appendEntry(EntryRole.SYSTEM, "系统", this.statusNotice, "", "");
            this.draftInput = "";
            notifyChanged();
            return SubmitOutcome.LOCAL_CONTROL_HANDLED;
        }

        if (pending) {
            this.statusNotice = "上一条提问还在处理中，请稍候或先取消。";
            notifyChanged();
            return SubmitOutcome.ALREADY_PENDING;
        }

        if (port == null || isOffline() || sessionEnded) {
            // Preserve draftInput across temporary inference outages or ended sessions.
            this.statusNotice = "当前未连接推理服务：跟随/停留等本地控制仍可正常使用。";
            notifyChanged();
            return SubmitOutcome.OFFLINE_DRAFT_PRESERVED;
        }

        long terminalSeqBefore = this.terminalEventSeq;
        long submitRevision = CLOUD_CONFIG_REVISION.get();
        String requestId;
        this.inSubmitDraft = true;
        this.inSubmitCloudRevision = submitRevision;
        this.stalePortDegradeRevision = -1L;
        this.pendingStatusText = "";
        try {
            if (this.pinnedTarget != null && this.pinnedTarget.isValid()) {
                requestId = port.sendMessage(trimmed, detailRequested, this.pinnedTarget);
            } else {
                requestId = port.sendMessage(trimmed, detailRequested);
            }
        } catch (RuntimeException ex) {
            this.inSubmitDraft = false;
            this.inSubmitCloudRevision = -1L;
            this.statusNotice = "发送失败，你的输入已保留，稍后可重试。";
            this.lastLocalControlUnavailableNotice = null;
            notifyChanged();
            return SubmitOutcome.SEND_FAILED_DRAFT_PRESERVED;
        } finally {
            this.inSubmitDraft = false;
            this.inSubmitCloudRevision = -1L;
        }

        if (requestId == null || requestId.isBlank()) {
            if (this.terminalEventSeq == terminalSeqBefore || this.statusNotice.isBlank()) {
                this.statusNotice = "当前无法发送提问，你的输入已保留。";
                this.lastLocalControlUnavailableNotice = null;
            }
            notifyChanged();
            return SubmitOutcome.SEND_FAILED_DRAFT_PRESERVED;
        }
        requestId = requestId.trim();

        boolean terminatedSynchronously = this.sessionEnded
                || (this.terminalEventSeq != terminalSeqBefore && !this.pending)
                || seenReplyIds.contains(requestId)
                || cancelledRequestIds.contains(requestId);
        if (terminatedSynchronously) {
            this.pending = false;
            this.activeRequestId = null;
            this.explicitRequestId = null;
            this.pendingStatusText = "";
            if (seenReplyIds.contains(requestId)) {
                this.draftInput = "";
                clearProvisionalIfMatches(this.lastSentRequestId);
                this.lastSentText = null;
                this.lastSentRequestId = null;
                this.lastSentCloudRevision = -1L;
            }
            notifyChanged();
            return SubmitOutcome.SENT;
        }

        if (this.lastSentRequestId != null && !this.lastSentRequestId.equals(requestId)) {
            clearProvisionalIfMatches(this.lastSentRequestId);
        }
        this.draftInput = "";
        this.lastSentText = trimmed;
        this.lastSentRequestId = requestId;
        this.lastSentCloudRevision = submitRevision;
        if (!this.pending || !requestId.equals(this.activeRequestId)) {
            this.pendingStatusText = "";
        }
        this.pending = true;
        this.activeRequestId = requestId;
        this.explicitRequestId = requestId;
        this.lastRequestCancelled = false;
        this.statusNotice = "";
        appendEntry(EntryRole.PLAYER, "你", trimmed, requestId, "");
        notifyChanged();
        return SubmitOutcome.SENT;
    }

    public boolean cancelActiveRequest(DialogueActionPort port) {
        if (!pending && (activeRequestId == null || activeRequestId.isBlank())) {
            return false;
        }
        if (activeRequestId != null && !activeRequestId.isBlank()) {
            recordCancelledRequestId(activeRequestId);
        }
        this.terminalEventSeq++;
        this.pending = false;
        this.activeRequestId = null;
        this.explicitRequestId = null;
        this.pendingStatusText = "";
        this.lastRequestCancelled = true;
        clearProvisionalIfMatches(this.lastSentRequestId);
        this.lastSentText = null;
        this.lastSentRequestId = null;
        this.lastSentCloudRevision = -1L;
        this.statusNotice = "已取消本次提问。";
        if (port != null) {
            try {
                port.cancelActiveRequest();
            } catch (RuntimeException ignored) {
                // Local UI cancellation has already fenced off any late reply.
            }
        }
        notifyChanged();
        return true;
    }

    public boolean issueLocalControl(DialogueActionPort port, AllowedActionType action) {
        boolean dispatched = issueLocalControlInternal(port, action, null);
        notifyChanged();
        return dispatched;
    }

    public boolean toggleSilentMode(DialogueActionPort port) {
        boolean next = !this.silentMode;
        this.silentMode = next;
        if (port != null) {
            try {
                port.setSilentMode(next);
            } catch (RuntimeException ignored) {
                // Keep UI state consistent even if backend sync is temporarily unavailable.
            }
        }
        this.statusNotice = formatSilentModeNotice(next);
        this.lastLocalControlUnavailableNotice = null;
        appendEntry(EntryRole.SYSTEM, "系统", this.statusNotice, "", "");
        notifyChanged();
        return next;
    }

    private String formatSilentModeNotice(boolean silent) {
        return silent
                ? "已开启免打扰：" + this.activeSpeakerName + " 仅在你主动提问时回复。"
                : "已关闭免打扰：已解除环境观察暂停。";
    }

    public void addLocalNotice(String message) {
        String clean = sanitizeMultilineText(message);
        if (clean.isEmpty()) {
            return;
        }
        this.statusNotice = clean;
        this.lastLocalControlUnavailableNotice = null;
        appendEntry(EntryRole.SYSTEM, "系统", clean, "", "");
        notifyChanged();
    }

    @Override
    public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null) {
            return;
        }
        if (sessionEnded) {
            return;
        }
        if (currentSession != null && !currentSession.matches(reply.sessionId, reply.saveId, reply.playerUuid)) {
            return;
        }
        String reqId = reply.requestId == null ? "" : reply.requestId.trim();
        if (!reqId.isEmpty() && cancelledRequestIds.contains(reqId)) {
            return;
        }
        String mode = reply.mode == null ? "" : reply.mode.trim();
        boolean localControlReply = "local_command".equalsIgnoreCase(mode)
                || ("offline_fallback".equalsIgnoreCase(mode)
                        && (reqId.startsWith("local-")
                                || (reply.action != null
                                        && reply.action.actionId != null
                                        && reply.action.actionId.startsWith("act-local-"))));
        if (!localControlReply
                && pending && activeRequestId != null && !activeRequestId.isBlank() && !activeRequestId.equals(reqId)) {
            // A reply for a different/stale request arrived while waiting on activeRequestId.
            return;
        }

        String dedupKey = !reqId.isEmpty()
                ? reqId
                : (reply.timestampMs
                        + ":" + Objects.toString(reply.dialogue, "")
                        + ":" + Objects.toString(reply.narration, "")
                        + ":" + (reply.actionAppliedVerified && reply.action != null
                                ? Objects.toString(reply.action.type, "")
                                : ""));
        if (seenReplyIds.contains(dedupKey)) {
            return;
        }
        recordSeenReplyId(dedupKey);

        String status = reply.status == null ? "ok" : reply.status.trim().toLowerCase(Locale.ROOT);
        boolean isError = "error".equals(status);

        if (!localControlReply) {
            this.terminalEventSeq++;
            boolean matchesActive = Objects.equals(activeRequestId, reqId)
                    || (!reqId.isEmpty() && reqId.equals(activeRequestId));
            boolean matchesLastSent = !reqId.isEmpty() && reqId.equals(this.lastSentRequestId);
            boolean matchesRequest = matchesActive || matchesLastSent;
            String matchedReqId = !reqId.isEmpty() ? reqId : this.activeRequestId;
            long reqRevision = (matchesRequest && matchedReqId != null && matchedReqId.equals(this.lastSentRequestId))
                    ? this.lastSentCloudRevision
                    : (this.inSubmitDraft ? this.inSubmitCloudRevision : -1L);
            if (matchesActive) {
                this.pending = false;
                this.activeRequestId = null;
                this.explicitRequestId = null;
                this.pendingStatusText = "";
                this.lastRequestCancelled = false;
            } else if (matchesLastSent && reqId.equals(this.explicitRequestId)) {
                this.explicitRequestId = null;
            }
            if (matchesRequest) {
                if (isError) {
                    restoreDraftIfEligible(reply.errorCode);
                }
                this.lastSentText = null;
                this.lastSentRequestId = null;
                this.lastSentCloudRevision = -1L;
            }

            if (isError) {
                if (matchesRequest || this.inSubmitDraft) {
                    recordErrorDegradation(reply.errorCode, matchedReqId, reqRevision);
                    clearProvisionalIfMatches(matchedReqId);
                }
            } else {
                if (matchesRequest) {
                    clearProvisionalIfMatches(matchedReqId);
                }
                if (!"cancelled".equals(status) && !"silent".equals(status) && !"degraded".equals(status)) {
                    updateModeFromReply(reply.mode);
                }
            }
        }

        if ("cancelled".equals(status) || "silent".equals(status)) {
            notifyChanged();
            return;
        }
        if (isError) {
            String rawErr = (reply.errorMessage != null && !reply.errorMessage.isBlank())
                    ? reply.errorMessage
                    : reply.dialogue;
            String errText = redactMultilineText(rawErr);
            if (errText.isEmpty()) {
                errText = this.activeSpeakerName + " 暂时没能整理好回复。";
            }
            this.statusNotice = errText;
            this.lastLocalControlUnavailableNotice = null;
            appendEntry(EntryRole.ERROR, "提示", errText, reqId, Objects.toString(reply.mode, ""));
            notifyChanged();
            return;
        }

        String sanitizedSpeaker = OverheadBubbleState.sanitizeSingleLine(reply.speaker);
        String speaker = sanitizedSpeaker.isEmpty() ? this.activeSpeakerName : sanitizedSpeaker;
        String modeStr = Objects.toString(reply.mode, "");
        if ("ok".equals(status)
                && !reply.narrationInjectionDetected
                && reply.narration != null
                && !reply.narration.isBlank()) {
            String cleanNarration = sanitizeNarration(reply.narration, reply.addressedObservationId);
            if (!cleanNarration.isEmpty()) {
                appendEntry(EntryRole.NARRATION, "", cleanNarration, reqId, modeStr, null);
            }
        }

        AllowedActionType verifiedAction = resolveVerifiedAction(reply);
        if (verifiedAction == AllowedActionType.FOLLOW || verifiedAction == AllowedActionType.STAY) {
            this.lastVerifiedModeAction = verifiedAction;
        }
        String dialogue = sanitizeMultilineText(reply.dialogue);
        if (!dialogue.isEmpty()) {
            // Attach verifiedAction to the ARIA entry so local-control replies keep a +1 entry-count delta.
            appendEntry(EntryRole.ARIA, speaker, dialogue, reqId, modeStr, verifiedAction);
        } else if (verifiedAction != null) {
            appendEntry(
                    EntryRole.ACTION_RECEIPT,
                    speaker,
                    formatVerifiedActionReceiptZh(speaker, verifiedAction),
                    reqId,
                    modeStr,
                    verifiedAction);
        }

        if (!OverheadBubbleState.normalizeBubbleText(reply.overheadBubble).isEmpty()) {
            overheadBubbleState.show(speaker, reply.overheadBubble, OverheadBubbleState.DEFAULT_DURATION_MS);
        }

        this.statusNotice = "";
        this.lastLocalControlUnavailableNotice = null;
        notifyChanged();
    }

    @Override
    public void onError(String requestId, String errorCode, String userMessage) {
        if (sessionEnded) {
            return;
        }
        String reqId = requestId == null ? "" : requestId.trim();
        if (!reqId.isEmpty() && cancelledRequestIds.contains(reqId)) {
            return;
        }
        String code = errorCode == null ? "" : errorCode.trim();
        boolean localControlError = "companion_absent".equalsIgnoreCase(code);
        if (!localControlError
                && pending && activeRequestId != null && !activeRequestId.isBlank()
                && !reqId.isEmpty() && !activeRequestId.equals(reqId)) {
            return;
        }

        if (!localControlError) {
            this.terminalEventSeq++;
            boolean matchesActive = reqId.isEmpty() || Objects.equals(activeRequestId, reqId);
            boolean matchesLastSent = !reqId.isEmpty() && Objects.equals(lastSentRequestId, reqId);
            boolean matchesRequest = (pending && matchesActive) || matchesLastSent;
            String matchedReqId = !reqId.isEmpty() ? reqId : this.activeRequestId;
            long reqRevision = (matchesRequest && matchedReqId != null && matchedReqId.equals(this.lastSentRequestId))
                    ? this.lastSentCloudRevision
                    : (this.inSubmitDraft ? this.inSubmitCloudRevision : -1L);
            if (matchesRequest) {
                if (pending && matchesActive) {
                    this.pending = false;
                    this.activeRequestId = null;
                    this.explicitRequestId = null;
                    this.pendingStatusText = "";
                } else if (!reqId.isEmpty() && reqId.equals(this.explicitRequestId)) {
                    this.explicitRequestId = null;
                }
                restoreDraftIfEligible(errorCode);
                this.lastSentText = null;
                this.lastSentRequestId = null;
                this.lastSentCloudRevision = -1L;
            }
            if (matchesRequest || this.inSubmitDraft) {
                recordErrorDegradation(errorCode, matchedReqId, reqRevision);
                clearProvisionalIfMatches(matchedReqId);
            }
        }

        String cleanMsg = redactMultilineText(userMessage);
        if (cleanMsg.isEmpty()) {
            cleanMsg = "请求暂时未能完成。";
        }
        this.statusNotice = cleanMsg;
        this.lastLocalControlUnavailableNotice = null;
        appendEntry(EntryRole.ERROR, "提示", cleanMsg, reqId, "");
        notifyChanged();
    }

    @Override
    public void onPendingChanged(boolean pending, String activeRequestId) {
        String reqId = activeRequestId == null ? "" : activeRequestId.trim();
        if (pending) {
            if (sessionEnded) {
                return;
            }
            if (!reqId.isEmpty() && cancelledRequestIds.contains(reqId)) {
                return;
            }
            if (!reqId.isEmpty() && !reqId.equals(this.explicitRequestId)) {
                this.explicitRequestId = null;
            }
            if (!reqId.isEmpty() && this.lastSentRequestId != null && !this.lastSentRequestId.equals(reqId)) {
                clearProvisionalIfMatches(this.lastSentRequestId);
                this.lastSentText = null;
                this.lastSentRequestId = null;
                this.lastSentCloudRevision = -1L;
            }
            if (this.activeRequestId != null
                    && !this.activeRequestId.isBlank()
                    && !reqId.isEmpty()
                    && !this.activeRequestId.equals(reqId)) {
                recordCancelledRequestId(this.activeRequestId);
            }
            if (!this.pending || (!reqId.isEmpty() && !reqId.equals(this.activeRequestId))) {
                this.pendingStatusText = "";
            }
            this.pending = true;
            this.activeRequestId = reqId.isEmpty() ? this.activeRequestId : reqId;
            this.lastRequestCancelled = false;
        } else {
            if (reqId.isEmpty() || Objects.equals(this.activeRequestId, reqId)) {
                this.terminalEventSeq++;
                this.pending = false;
                this.activeRequestId = null;
                this.explicitRequestId = null;
                this.pendingStatusText = "";
            }
        }
        notifyChanged();
    }

    @Override
    public void onConnectionStateChanged(ConnectionState state, String detail) {
        ConnectionState next = state == null ? ConnectionState.OFFLINE : state;
        ConnectionState previous = this.connectionState;
        this.stalePortDegradeRevision = -1L;
        if ((next == ConnectionState.DEGRADED || next == ConnectionState.OFFLINE)
                && this.sawLiveInCurrentSession
                && previous == ConnectionState.CONNECTED_LIVE) {
            boolean wasDegraded = this.runtimeCloudDegraded;
            latchRuntimeCloudDegradedAt(
                    CLOUD_CONFIG_REVISION.get(),
                    wasDegraded ? null : currentStaleInFlightRequestId());
        } else if (next == ConnectionState.CONNECTED_LIVE || next == ConnectionState.CONNECTED_FAKE) {
            clearRuntimeCloudDegraded();
            if (next == ConnectionState.CONNECTED_LIVE) {
                this.sawLiveInCurrentSession = true;
            }
        }
        this.connectionState = next;
        this.connectionDetail = redactSingleLine(detail);
        // Draft input is intentionally preserved across outages and reconnects.
        if ((next == ConnectionState.CONNECTED_LIVE || next == ConnectionState.CONNECTED_FAKE)
                && this.statusNotice.contains("未连接")) {
            this.statusNotice = "";
        }
        notifyChanged();
    }

    @Override
    public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
        if (sessionEnded) {
            return;
        }
        overheadBubbleState.show(speaker, bubbleText, durationMs);
        notifyChanged();
    }

    public Optional<String> acceptAmbientObservation(PendingCompanionObservation observation) {
        if (observation == null
                || this.sessionEnded
                || this.currentSession == null
                || this.silentMode
                || observation.isExpired(this.clockMs.getAsLong())) {
            return Optional.empty();
        }
        String clean = redactSingleLine(observation.systemNoticeText());
        clean = OverheadBubbleState.sanitizeSingleLine(
                PresentationTextGuard.stripInternalIds(clean, observation.observationId(), ""));
        if (clean.isEmpty()) {
            return Optional.empty();
        }
        String obsId = observation.observationId() == null ? "" : observation.observationId().trim();
        if (!obsId.isEmpty()) {
            if (this.seenAmbientIds.contains(obsId)) {
                return Optional.empty();
            }
            recordSeenAmbientId(obsId);
        }
        return Optional.of(clean);
    }

    @Override
    public void onAmbientObservation(PendingCompanionObservation observation) {
        Optional<String> accepted = acceptAmbientObservation(observation);
        Consumer<String> listener = this.ambientNoticeListener;
        if (accepted.isPresent() && listener != null) {
            listener.accept(accepted.get());
        }
    }

    @Override
    public void onMoodChanged(CompanionMood mood, String reason) {
        if (mood == null || this.sessionEnded || this.currentSession == null) {
            return;
        }
        if (this.callbackMood != mood) {
            this.callbackMood = mood;
            notifyChanged();
        }
    }

    @Override
    public void onCompanionModeChanged(AllowedActionType mode) {
        if (this.sessionEnded) {
            return;
        }
        if (mode == AllowedActionType.FOLLOW || mode == AllowedActionType.STAY) {
            this.lastVerifiedModeAction = mode;
            notifyChanged();
        }
    }

    @Override
    public void onTurnStatus(String requestId, String statusText) {
        if (this.sessionEnded || !isPending() || this.activeRequestId == null || this.activeRequestId.isBlank()) {
            return;
        }
        String reqId = requestId == null ? "" : requestId.trim();
        if (reqId.isEmpty() || !reqId.equals(this.activeRequestId)) {
            return;
        }
        String clean = OverheadBubbleState.truncateWithEllipsis(
                redactSingleLine(statusText), MAX_PENDING_STATUS_CHARS);
        if (Objects.equals(this.pendingStatusText, clean)) {
            return;
        }
        this.pendingStatusText = clean;
        notifyChanged();
    }

    @Override
    public void onSessionChanged(SessionContext newSession) {
        if (Objects.equals(this.currentSession, newSession) && (newSession != null || this.sessionEnded)) {
            return;
        }
        if (this.activeRequestId != null && !this.activeRequestId.isBlank()) {
            recordCancelledRequestId(this.activeRequestId);
        }
        if (this.lastSentRequestId != null && !this.lastSentRequestId.isBlank()) {
            recordCancelledRequestId(this.lastSentRequestId);
        }
        SessionContext previous = this.currentSession;
        this.currentSession = newSession;
        this.sessionEnded = (newSession == null);
        this.sessionGeneration++;
        this.terminalEventSeq++;
        this.pending = false;
        this.activeRequestId = null;
        this.explicitRequestId = null;
        this.pendingStatusText = "";
        this.lastRequestCancelled = false;
        this.lastSentText = null;
        this.lastSentRequestId = null;
        this.lastSentCloudRevision = -1L;
        this.runtimeCloudDegraded = false;
        this.degradedAtCloudRevision = 0L;
        this.sawCloudDegradedSinceFailure = false;
        this.sawLiveInCurrentSession = false;
        this.lastActionPortState = null;
        this.provisionalDegradeRequestId = null;
        this.stalePortDegradeRevision = -1L;
        this.inSubmitDraft = false;
        this.inSubmitCloudRevision = -1L;
        this.activeSpeakerName = DEFAULT_SPEAKER_NAME;
        this.activeCompanionId = null;
        this.callbackMood = null;
        this.lastVerifiedModeAction = null;
        this.pinnedTarget = null;
        this.pinnedDimensionId = null;
        this.detailRequested = false;
        this.scopesByCompanion.clear();
        this.entries.clear();
        this.seenReplyIds.clear();
        this.seenAmbientIds.clear();
        this.overheadBubbleState.clear();
        this.statusNotice = "";
        this.lastLocalControlUnavailableNotice = null;
        if (newSession == null) {
            this.draftInput = "";
        } else {
            String prevSaveId = previous != null ? previous.saveId() : this.lastActiveSaveId;
            if (prevSaveId != null && !Objects.equals(prevSaveId, newSession.saveId())) {
                this.draftInput = "";
            }
            this.lastActiveSaveId = newSession.saveId();
        }
        notifyChanged();
    }

    private boolean issueLocalControlInternal(
            DialogueActionPort port, AllowedActionType action, String optionalPlayerEcho) {
        if (action == null || action == AllowedActionType.NONE) {
            return false;
        }
        if (port == null) {
            this.statusNotice = "本地同伴控制暂不可用。";
            return false;
        }
        DialogueEntry appendedEcho = null;
        DialogueEntry evictedForEcho = null;
        if (optionalPlayerEcho != null && !optionalPlayerEcho.isBlank()) {
            if (entries.size() >= maxHistory) {
                evictedForEcho = entries.peekFirst();
            }
            appendEntry(EntryRole.PLAYER, "你", optionalPlayerEcho, "", "local");
            appendedEcho = entries.peekLast();
        }
        this.statusNotice = "";
        this.lastLocalControlUnavailableNotice = null;
        boolean dispatched;
        try {
            dispatched = port.issueLocalControl(action);
        } catch (RuntimeException ex) {
            dispatched = false;
        }
        if (!dispatched) {
            if (appendedEcho != null
                    && entries.removeLastOccurrence(appendedEcho)
                    && evictedForEcho != null
                    && entries.size() < maxHistory) {
                entries.addFirst(evictedForEcho);
            }
            if (this.statusNotice.isEmpty()) {
                String notice = formatLocalControlUnavailableNotice(resolveSummonKeyLabel());
                this.statusNotice = notice;
                this.lastLocalControlUnavailableNotice = notice;
            }
            return false;
        }
        return true;
    }

    private String resolveSummonKeyLabel() {
        Supplier<String> supplier = this.summonKeyLabelSupplier;
        if (supplier == null) {
            return DEFAULT_SUMMON_KEY_LABEL;
        }
        try {
            String clean = OverheadBubbleState.sanitizeSingleLine(supplier.get());
            return clean.isEmpty() ? DEFAULT_SUMMON_KEY_LABEL : clean;
        } catch (RuntimeException | LinkageError ignored) {
            return DEFAULT_SUMMON_KEY_LABEL;
        }
    }

    private void updateModeFromReply(String mode) {
        if (mode == null || mode.isBlank()) {
            return;
        }
        switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "live", "java_live" -> {
                clearRuntimeCloudDegraded();
                this.connectionState = ConnectionState.CONNECTED_LIVE;
                this.sawLiveInCurrentSession = true;
            }
            case "fake", "java_offline_test" -> {
                clearRuntimeCloudDegraded();
                this.connectionState = ConnectionState.CONNECTED_FAKE;
            }
            case "offline_fallback" -> this.connectionState = ConnectionState.DEGRADED;
            default -> {
                // Keep existing state for unrecognized mode strings.
            }
        }
    }

    private String currentStaleInFlightRequestId() {
        if (this.lastSentRequestId != null
                && !this.lastSentRequestId.isBlank()
                && this.lastSentCloudRevision >= 0L
                && this.lastSentCloudRevision < CLOUD_CONFIG_REVISION.get()) {
            return this.lastSentRequestId;
        }
        return null;
    }

    private void clearProvisionalIfMatches(String requestId) {
        if (requestId != null && requestId.equals(this.provisionalDegradeRequestId)) {
            this.provisionalDegradeRequestId = null;
        }
    }

    private void latchRuntimeCloudDegradedAt(long revision, String provisionalReqId) {
        this.runtimeCloudDegraded = true;
        this.degradedAtCloudRevision = revision;
        this.sawCloudDegradedSinceFailure = false;
        this.provisionalDegradeRequestId = provisionalReqId;
    }

    private void clearRuntimeCloudDegraded() {
        this.runtimeCloudDegraded = false;
        this.sawCloudDegradedSinceFailure = false;
        this.provisionalDegradeRequestId = null;
    }

    private void recordErrorDegradation(String errorCode, String matchedReqId, long reqRevision) {
        long currentRev = CLOUD_CONFIG_REVISION.get();
        boolean staleRevision = reqRevision >= 0L && reqRevision < currentRev;
        if (staleRevision) {
            if (isSetupOrAuthError(errorCode)) {
                if (this.runtimeCloudDegraded
                        && matchedReqId != null
                        && matchedReqId.equals(this.provisionalDegradeRequestId)) {
                    this.degradedAtCloudRevision = reqRevision;
                    this.provisionalDegradeRequestId = null;
                } else if (!this.runtimeCloudDegraded
                        && this.lastActionPortState == ConnectionState.CONNECTED_LIVE) {
                    this.stalePortDegradeRevision = reqRevision;
                }
            }
            return;
        }
        if (isConfiguredFailureError(errorCode)) {
            this.stalePortDegradeRevision = -1L;
            latchRuntimeCloudDegradedAt(currentRev, null);
            if (this.connectionState == ConnectionState.CONNECTED_LIVE
                    || this.connectionState == ConnectionState.CONNECTING) {
                this.connectionState = ConnectionState.DEGRADED;
            }
        } else if (isSetupOrAuthError(errorCode) && this.connectionState == ConnectionState.CONNECTED_LIVE) {
            this.stalePortDegradeRevision = -1L;
            this.connectionState = ConnectionState.DEGRADED;
            latchRuntimeCloudDegradedAt(currentRev, null);
        }
    }

    private void restoreDraftIfEligible(String errorCode) {
        if (isDraftRestorableError(errorCode)
                && this.draftInput.isEmpty()
                && this.lastSentText != null
                && !this.lastSentText.isBlank()) {
            this.draftInput = this.lastSentText;
        }
    }

    private static boolean isDraftRestorableError(String errorCode) {
        if (errorCode != null && "companion_separated".equalsIgnoreCase(errorCode.trim())) {
            return true;
        }
        return isTransientOutageError(errorCode) || isSetupOrAuthError(errorCode);
    }

    private static boolean isSetupOrAuthError(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return false;
        }
        String normalized = errorCode.trim().toLowerCase(Locale.ROOT);
        if ("missing_auth_token".equals(normalized) || "unauthorized".equals(normalized)) {
            return true;
        }
        CloudErrorCategory category = CloudErrorCategory.fromErrorCode(normalized);
        return category == CloudErrorCategory.MISSING_CREDENTIALS
                || category == CloudErrorCategory.AUTHENTICATION_FAILED
                || category == CloudErrorCategory.INVALID_CONFIGURATION;
    }

    private static boolean isConfiguredFailureError(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return false;
        }
        String normalized = errorCode.trim().toLowerCase(Locale.ROOT);
        if ("unauthorized".equals(normalized)) {
            return true;
        }
        CloudErrorCategory category = CloudErrorCategory.fromErrorCode(normalized);
        return category == CloudErrorCategory.AUTHENTICATION_FAILED
                || category == CloudErrorCategory.INVALID_CONFIGURATION;
    }

    public static String formatVerifiedActionReceiptZh(String speaker, AllowedActionType action) {
        if (action == null) {
            return "";
        }
        String sanitized = OverheadBubbleState.sanitizeSingleLine(speaker);
        String safeSpeaker = sanitized.isEmpty() ? DEFAULT_SPEAKER_NAME : sanitized;
        return switch (action) {
            case FOLLOW -> safeSpeaker + " 开始跟随";
            case STAY -> safeSpeaker + " 留在原地，不再跟随";
            case LOOK_AT_PLAYER -> safeSpeaker + " 看向了你";
            default -> "";
        };
    }

    private static AllowedActionType resolveVerifiedAction(AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply == null || !reply.actionAppliedVerified || reply.action == null || reply.action.type == null) {
            return null;
        }
        return switch (reply.action.type.trim().toUpperCase(Locale.ROOT)) {
            case "FOLLOW" -> AllowedActionType.FOLLOW;
            case "STAY" -> AllowedActionType.STAY;
            case "LOOK_AT_PLAYER" -> AllowedActionType.LOOK_AT_PLAYER;
            default -> null;
        };
    }

    static String redactSingleLine(String raw) {
        return SecretRedactor.redact(
                OverheadBubbleState.sanitizeSingleLine(SecretRedactor.redact(stripFormattingCodes(raw))));
    }

    static String sanitizeNarration(String raw, String extraObservationId) {
        String clean = redactSingleLine(raw);
        if (clean.isEmpty()) {
            return "";
        }
        clean = PresentationTextGuard.stripInternalIds(clean, extraObservationId, "");
        clean = RAW_REGISTRY_ID_PATTERN.matcher(clean).replaceAll("");
        clean = OverheadBubbleState.sanitizeSingleLine(clean);
        return OverheadBubbleState.truncateWithEllipsis(clean, MAX_NARRATION_CHARS);
    }

    private static String redactMultilineText(String raw) {
        return SecretRedactor.redact(sanitizeMultilineText(SecretRedactor.redact(stripFormattingCodes(raw))));
    }

    private static String stripFormattingCodes(String raw) {
        if (raw == null || raw.isEmpty() || raw.indexOf('\u00A7') < 0) {
            return raw == null ? "" : raw;
        }
        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                // Keep "sk-" intact so "§sk-..." redacts as a full key instead of stripping 's'.
                if (i + 1 < len && !raw.startsWith("sk-", i + 1)) {
                    i++;
                }
                continue;
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static boolean isTransientOutageError(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return false;
        }
        String upper = errorCode.trim().toUpperCase(Locale.ROOT);
        return upper.contains("OFFLINE")
                || upper.contains("CONNECT")
                || upper.contains("TIMEOUT")
                || upper.contains("UNAVAILABLE")
                || upper.contains("NETWORK")
                || upper.contains("RATE_LIMIT");
    }

    private void appendEntry(EntryRole role, String speaker, String text, String requestId, String modeTag) {
        appendEntry(role, speaker, text, requestId, modeTag, null);
    }

    private void appendEntry(
            EntryRole role,
            String speaker,
            String text,
            String requestId,
            String modeTag,
            AllowedActionType verifiedAction) {
        entrySequence++;
        DialogueEntry entry = new DialogueEntry(
                "msg-" + entrySequence,
                role,
                speaker,
                text,
                clockMs.getAsLong(),
                requestId == null ? "" : requestId,
                modeTag == null ? "" : modeTag,
                verifiedAction);
        entries.addLast(entry);
        while (entries.size() > maxHistory) {
            entries.removeFirst();
        }
    }

    private void recordSeenReplyId(String id) {
        seenReplyIds.add(id);
        while (seenReplyIds.size() > MAX_SEEN_REPLY_IDS) {
            String oldest = seenReplyIds.iterator().next();
            seenReplyIds.remove(oldest);
        }
    }

    private void recordSeenAmbientId(String id) {
        seenAmbientIds.add(id);
        while (seenAmbientIds.size() > MAX_SEEN_AMBIENT_IDS) {
            String oldest = seenAmbientIds.iterator().next();
            seenAmbientIds.remove(oldest);
        }
    }

    private void recordCancelledRequestId(String id) {
        cancelledRequestIds.add(id);
        while (cancelledRequestIds.size() > MAX_CANCELLED_REQUEST_IDS) {
            String oldest = cancelledRequestIds.iterator().next();
            cancelledRequestIds.remove(oldest);
        }
    }

    private void notifyChanged() {
        boolean currentPending = this.pending;
        boolean currentExplicit = isExplicitQuestionPending();
        String currentRequestId = this.activeRequestId;
        boolean pendingChanged = currentPending != this.lastNotifiedPending
                || currentExplicit != this.lastNotifiedExplicitPending
                || !Objects.equals(currentRequestId, this.lastNotifiedActiveRequestId);
        this.lastNotifiedPending = currentPending;
        this.lastNotifiedExplicitPending = currentExplicit;
        this.lastNotifiedActiveRequestId = currentRequestId;

        if (pendingChanged) {
            Runnable pendingListener = this.pendingStateListener;
            if (pendingListener != null) {
                pendingListener.run();
            }
        }
        Runnable listener = this.changeListener;
        if (listener != null) {
            listener.run();
        }
    }

    static String sanitizeMultilineText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch == '\r') {
                if (i + 1 < len && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                out.append('\n');
                continue;
            }
            if (ch == '\n') {
                out.append('\n');
                continue;
            }
            if (ch < 0x20 || ch == 0x7F) {
                out.append(' ');
                continue;
            }
            out.append(ch);
        }
        return out.toString().trim();
    }

    /**
     * CJK-aware line wrapping using visual column units (wide CJK/fullwidth = 2, narrow ASCII = 1).
     */
    public static List<String> wrapCjkText(String text, int maxColumns) {
        return wrapText(text, maxColumns, DialogueViewState::cjkVisualWidth);
    }

    /**
     * CJK- and mixed-Latin-aware line wrapper parameterized by any width measurer
     * (e.g., Minecraft's {@code font::width} or {@link #cjkVisualWidth(String)}).
     */
    public static List<String> wrapText(String text, int maxWidth, ToIntFunction<String> widthMeasurer) {
        Objects.requireNonNull(widthMeasurer, "widthMeasurer");
        if (text == null || text.isEmpty()) {
            return List.of("");
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] paragraphs = normalized.split("\n", -1);
        if (maxWidth <= 0) {
            return List.of(paragraphs);
        }

        List<String> lines = new ArrayList<>();
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                lines.add("");
                continue;
            }
            wrapParagraph(paragraph, maxWidth, widthMeasurer, lines);
        }
        return lines;
    }

    private static void wrapParagraph(
            String paragraph, int maxWidth, ToIntFunction<String> widthMeasurer, List<String> outLines) {
        List<String> tokens = tokenizeForWrapping(paragraph);
        StringBuilder current = new StringBuilder();

        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            boolean tokenIsSpace = token.chars().allMatch(Character::isWhitespace);
            if (tokenIsSpace && current.isEmpty()) {
                continue;
            }

            String candidate = current + token;
            if (widthMeasurer.applyAsInt(candidate) <= maxWidth) {
                current.append(token);
                continue;
            }

            if (tokenIsSpace) {
                outLines.add(current.toString().stripTrailing());
                current.setLength(0);
                continue;
            }

            // Avoid starting the next line with forbidden closing punctuation when we can move
            // the preceding single character down cleanly without exceeding maxWidth.
            if (!current.isEmpty() && isLineStartForbiddenPunctuation(token)) {
                int lastStart = lastCodePointStart(current);
                if (lastStart > 0) {
                    String carried = current.substring(lastStart);
                    String carriedWithPunct = carried + token;
                    if (widthMeasurer.applyAsInt(carriedWithPunct) <= maxWidth) {
                        outLines.add(current.substring(0, lastStart).stripTrailing());
                        current.setLength(0);
                        current.append(carriedWithPunct);
                        continue;
                    }
                }
            }

            if (!current.isEmpty()) {
                outLines.add(current.toString().stripTrailing());
                current.setLength(0);
            }

            if (widthMeasurer.applyAsInt(token) <= maxWidth) {
                current.append(token);
            } else {
                // Hard-break an oversized token (e.g., long mod item ID) code point by code point.
                int idx = 0;
                while (idx < token.length()) {
                    int cp = token.codePointAt(idx);
                    int charCount = Character.charCount(cp);
                    String piece = token.substring(idx, idx + charCount);
                    if (!current.isEmpty() && widthMeasurer.applyAsInt(current + piece) > maxWidth) {
                        outLines.add(current.toString());
                        current.setLength(0);
                    }
                    current.append(piece);
                    idx += charCount;
                }
            }
        }

        if (!current.isEmpty()) {
            outLines.add(current.toString().stripTrailing());
        }
    }

    private static List<String> tokenizeForWrapping(String paragraph) {
        List<String> tokens = new ArrayList<>();
        int idx = 0;
        int len = paragraph.length();
        while (idx < len) {
            int cp = paragraph.codePointAt(idx);
            int charCount = Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                int end = idx + charCount;
                while (end < len && Character.isWhitespace(paragraph.codePointAt(end))) {
                    end += Character.charCount(paragraph.codePointAt(end));
                }
                tokens.add(" ");
                idx = end;
            } else if (isWideCodePoint(cp) || isSingleCharPunctuation(cp)) {
                tokens.add(paragraph.substring(idx, idx + charCount));
                idx += charCount;
            } else {
                int end = idx + charCount;
                while (end < len) {
                    int nextCp = paragraph.codePointAt(end);
                    if (Character.isWhitespace(nextCp) || isWideCodePoint(nextCp) || isSingleCharPunctuation(nextCp)) {
                        break;
                    }
                    end += Character.charCount(nextCp);
                }
                tokens.add(paragraph.substring(idx, end));
                idx = end;
            }
        }
        return tokens;
    }

    private static boolean isSingleCharPunctuation(int cp) {
        return cp < 128 && LINE_START_FORBIDDEN_PUNCT.indexOf(cp) >= 0;
    }

    private static boolean isLineStartForbiddenPunctuation(String token) {
        if (token.isEmpty()) {
            return false;
        }
        int cp = token.codePointAt(0);
        return token.length() == Character.charCount(cp) && LINE_START_FORBIDDEN_PUNCT.indexOf(cp) >= 0;
    }

    private static int lastCodePointStart(CharSequence seq) {
        if (seq.isEmpty()) {
            return 0;
        }
        int lastIdx = seq.length() - 1;
        if (lastIdx > 0 && Character.isLowSurrogate(seq.charAt(lastIdx))
                && Character.isHighSurrogate(seq.charAt(lastIdx - 1))) {
            return lastIdx - 1;
        }
        return lastIdx;
    }

    public static int cjkVisualWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int width = 0;
        int idx = 0;
        while (idx < text.length()) {
            int cp = text.codePointAt(idx);
            width += isWideCodePoint(cp) ? 2 : 1;
            idx += Character.charCount(cp);
        }
        return width;
    }

    public static boolean isWideCodePoint(int cp) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES
                || cp == '…'
                || cp == '—'
                || cp == '“'
                || cp == '”'
                || cp == '‘'
                || cp == '’';
    }
}
