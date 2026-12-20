package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable input passed from MC/Bridge to the native pure-Java AI runtime ({@link NativeTurnRuntimePort}).
 */
public record NativeTurnRequest(
        String requestId,
        SessionContext session,
        String playerMessage,
        boolean detailRequested,
        MainHandState mainHandState,
        HeldItemSnapshot mainHandItem,
        long capturedAtMs,
        String dimension,
        List<String> unknownFields,
        KnowledgeEvidenceBundle knowledgeEvidence,
        PlanningTurnBundle planningContext,
        TurnGameContextCapture gameContext,
        String companionId,
        TurnToolContext toolContext,
        List<ConversationHistoryEntry> conversationHistory,
        CompanionMood currentMood,
        PendingCompanionObservation pendingObservation,
        PinnedCrosshairTarget pinnedTarget,
        List<PerceivedObjectSnapshot> nearbyEntitiesInView,
        List<SharedMemoryEntry> recalledMemories,
        int witnessedRespawnCount) {

    public static final int MAX_CONVERSATION_HISTORY_ENTRIES = 16;
    public static final int MAX_NEARBY_ENTITIES_IN_VIEW = 8;
    public static final int MAX_RECALLED_MEMORIES = 8;

    public NativeTurnRequest {
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        Objects.requireNonNull(session, "session");
        if (playerMessage == null || playerMessage.isBlank()) {
            throw new IllegalArgumentException("playerMessage must not be blank");
        }
        requestId = requestId.trim();
        playerMessage = playerMessage.trim();
        HeldItemSnapshot safeItem = mainHandItem == null ? HeldItemSnapshot.emptyHand() : mainHandItem;
        MainHandState safeState = mainHandState;
        if (safeState == null) {
            safeState = safeItem.empty() ? MainHandState.EMPTY : MainHandState.PRESENT;
        } else if (safeState == MainHandState.PRESENT && safeItem.empty()) {
            safeState = MainHandState.EMPTY;
        } else if (safeState != MainHandState.PRESENT) {
            safeItem = HeldItemSnapshot.emptyHand();
        }
        mainHandState = safeState;
        mainHandItem = safeItem;
        capturedAtMs = capturedAtMs <= 0L ? System.currentTimeMillis() : capturedAtMs;
        dimension = (dimension == null || dimension.isBlank()) ? "unknown" : dimension.trim();
        unknownFields = unknownFields == null ? List.of() : List.copyOf(unknownFields);
        companionId = (companionId == null || companionId.isBlank()) ? "" : companionId.trim();
        conversationHistory = boundHistory(conversationHistory);
        currentMood = currentMood == null ? CompanionMood.CALM : currentMood;
        nearbyEntitiesInView = boundNearbyEntities(nearbyEntitiesInView);
        recalledMemories = boundRecalledMemories(recalledMemories);
        witnessedRespawnCount = Math.max(0, witnessedRespawnCount);
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandState mainHandState,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            KnowledgeEvidenceBundle knowledgeEvidence,
            PlanningTurnBundle planningContext,
            TurnGameContextCapture gameContext,
            String companionId,
            TurnToolContext toolContext,
            List<ConversationHistoryEntry> conversationHistory,
            CompanionMood currentMood,
            PendingCompanionObservation pendingObservation,
            PinnedCrosshairTarget pinnedTarget,
            List<PerceivedObjectSnapshot> nearbyEntitiesInView) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                List.of(),
                0);
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandState mainHandState,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            KnowledgeEvidenceBundle knowledgeEvidence,
            PlanningTurnBundle planningContext,
            TurnGameContextCapture gameContext,
            String companionId,
            TurnToolContext toolContext) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                List.of(),
                CompanionMood.CALM,
                null,
                null,
                List.of());
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandState mainHandState,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            KnowledgeEvidenceBundle knowledgeEvidence,
            PlanningTurnBundle planningContext,
            TurnGameContextCapture gameContext) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                "",
                null);
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandState mainHandState,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            KnowledgeEvidenceBundle knowledgeEvidence,
            PlanningTurnBundle planningContext) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                null);
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandState mainHandState,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            KnowledgeEvidenceBundle knowledgeEvidence) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                null,
                null);
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandState mainHandState,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                null,
                null,
                null);
    }

    public NativeTurnRequest(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            HeldItemSnapshot mainHandItem,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields) {
        this(
                requestId,
                session,
                playerMessage,
                detailRequested,
                (mainHandItem == null || mainHandItem.empty()) ? MainHandState.EMPTY : MainHandState.PRESENT,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                null,
                null,
                null);
    }

    public NativeTurnRequest withKnowledgeEvidence(KnowledgeEvidenceBundle evidence) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                evidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withPlanningContext(PlanningTurnBundle planning) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planning,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withGameContext(TurnGameContextCapture capture) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                capture,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withCompanionId(String nextCompanionId) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                nextCompanionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withToolContext(TurnToolContext nextToolContext) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                nextToolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withConversationHistory(List<ConversationHistoryEntry> nextHistory) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                nextHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withCurrentMood(CompanionMood nextMood) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                nextMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withPendingObservation(PendingCompanionObservation nextObservation) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                nextObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withPinnedTarget(PinnedCrosshairTarget nextPinnedTarget) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                nextPinnedTarget,
                nearbyEntitiesInView,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withNearbyEntitiesInView(List<PerceivedObjectSnapshot> nextNearbyEntities) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nextNearbyEntities,
                recalledMemories,
                witnessedRespawnCount);
    }

    public NativeTurnRequest withSharedMemoryContext(
            List<SharedMemoryEntry> nextRecalledMemories, int nextWitnessedRespawnCount) {
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                mainHandState,
                mainHandItem,
                capturedAtMs,
                dimension,
                unknownFields,
                knowledgeEvidence,
                planningContext,
                gameContext,
                companionId,
                toolContext,
                conversationHistory,
                currentMood,
                pendingObservation,
                pinnedTarget,
                nearbyEntitiesInView,
                nextRecalledMemories,
                nextWitnessedRespawnCount);
    }

    public String resolvedCompanionId() {
        if (planningContext != null && planningContext.companionId() != null && !planningContext.companionId().isBlank()) {
            return PlanningCompanionId.fromId(planningContext.companionId()).id();
        }
        if (companionId != null && !companionId.isBlank()) {
            return PlanningCompanionId.fromId(companionId).id();
        }
        return PlanningCompanionId.ARIA.id();
    }

    public static NativeTurnRequest fromCapture(
            String requestId,
            SessionContext session,
            String playerMessage,
            boolean detailRequested,
            MainHandCaptureResult capture) {
        MainHandCaptureResult safe = capture == null ? MainHandCaptureResult.unavailable("capture_null") : capture;
        return new NativeTurnRequest(
                requestId,
                session,
                playerMessage,
                detailRequested,
                safe.captureState(),
                safe.mainHandItem(),
                safe.capturedAtMs(),
                safe.dimension(),
                safe.unknownFields(),
                null,
                null,
                null);
    }

    private static List<ConversationHistoryEntry> boundHistory(List<ConversationHistoryEntry> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<ConversationHistoryEntry> filtered = new ArrayList<>(raw.size());
        for (ConversationHistoryEntry entry : raw) {
            if (entry != null && !entry.text().isEmpty()) {
                filtered.add(entry);
            }
        }
        if (filtered.size() <= MAX_CONVERSATION_HISTORY_ENTRIES) {
            return List.copyOf(filtered);
        }
        return List.copyOf(filtered.subList(filtered.size() - MAX_CONVERSATION_HISTORY_ENTRIES, filtered.size()));
    }

    private static List<PerceivedObjectSnapshot> boundNearbyEntities(List<PerceivedObjectSnapshot> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<PerceivedObjectSnapshot> filtered = new ArrayList<>(Math.min(raw.size(), MAX_NEARBY_ENTITIES_IN_VIEW));
        for (PerceivedObjectSnapshot snap : raw) {
            if (snap != null && snap.isValidTarget()) {
                filtered.add(snap);
                if (filtered.size() >= MAX_NEARBY_ENTITIES_IN_VIEW) {
                    break;
                }
            }
        }
        return List.copyOf(filtered);
    }

    private static List<SharedMemoryEntry> boundRecalledMemories(List<SharedMemoryEntry> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<SharedMemoryEntry> filtered = new ArrayList<>(Math.min(raw.size(), MAX_RECALLED_MEMORIES));
        for (SharedMemoryEntry entry : raw) {
            if (entry != null && !entry.summary().isEmpty()) {
                filtered.add(entry);
                if (filtered.size() >= MAX_RECALLED_MEMORIES) {
                    break;
                }
            }
        }
        return List.copyOf(filtered);
    }
}
