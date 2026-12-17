package com.aria.companion.protocol;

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
        TurnGameContextCapture gameContext) {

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
                gameContext);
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
                gameContext);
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
                capture);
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
}
