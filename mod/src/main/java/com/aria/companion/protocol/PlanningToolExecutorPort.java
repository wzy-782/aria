package com.aria.companion.protocol;

import java.util.List;

/**
 * Bounded read-only tool dispatcher consumed by {@code JavaTurnRuntime} during
 * multi-round AI-driven adventure planning.
 */
public interface PlanningToolExecutorPort {

    /**
     * Configurable per-request bounds for the multi-round AI planning loop.
     */
    record PlanningLoopConfig(
            int maxModelRounds,
            int maxToolCalls,
            int maxExternalRetrievals,
            int maxEvidenceItems,
            int maxContextBytes) {

        public static final int DEFAULT_MAX_MODEL_ROUNDS = 3;
        public static final int DEFAULT_MAX_TOOL_CALLS = 6;
        public static final int DEFAULT_MAX_EXTERNAL_RETRIEVALS = 2;
        public static final int DEFAULT_MAX_EVIDENCE_ITEMS = 32;
        public static final int DEFAULT_MAX_CONTEXT_BYTES = 16_384;

        public PlanningLoopConfig {
            maxModelRounds = Math.max(1, Math.min(5, maxModelRounds));
            maxToolCalls = Math.max(0, Math.min(12, maxToolCalls));
            maxExternalRetrievals = Math.max(0, Math.min(4, maxExternalRetrievals));
            maxEvidenceItems = Math.max(8, Math.min(48, maxEvidenceItems));
            maxContextBytes = Math.max(4_096, Math.min(32_768, maxContextBytes));
        }

        public static PlanningLoopConfig defaults() {
            return new PlanningLoopConfig(
                    DEFAULT_MAX_MODEL_ROUNDS,
                    DEFAULT_MAX_TOOL_CALLS,
                    DEFAULT_MAX_EXTERNAL_RETRIEVALS,
                    DEFAULT_MAX_EVIDENCE_ITEMS,
                    DEFAULT_MAX_CONTEXT_BYTES);
        }
    }

    /**
     * Per-request execution context passed to {@link #executeTool}.
     */
    record ExecutionContext(
            SessionContext session,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle,
            PlanningTurnBundle currentPlanning,
            int toolCallsUsedSoFar,
            int externalRetrievalsUsedSoFar,
            PlanningLoopConfig config,
            List<PerceivedObjectSnapshot> nearbyEntities) {

        public ExecutionContext(
                SessionContext session,
                TurnGameContextCapture gameContext,
                KnowledgeEvidenceBundle knowledgeBundle,
                PlanningTurnBundle currentPlanning,
                int toolCallsUsedSoFar,
                int externalRetrievalsUsedSoFar,
                PlanningLoopConfig config) {
            this(session, gameContext, knowledgeBundle, currentPlanning, toolCallsUsedSoFar,
                    externalRetrievalsUsedSoFar, config, List.of());
        }

        public ExecutionContext {
            toolCallsUsedSoFar = Math.max(0, toolCallsUsedSoFar);
            externalRetrievalsUsedSoFar = Math.max(0, externalRetrievalsUsedSoFar);
            config = config == null ? PlanningLoopConfig.defaults() : config;
            nearbyEntities = nearbyEntities == null ? List.of() : nearbyEntities.stream()
                    .limit(NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW)
                    .filter(s -> s != null && s.objectKind() == PerceivedObjectKind.ENTITY && s.isValidTarget())
                    .toList();
        }
    }

    PlanningToolExecutorPort NONE = new PlanningToolExecutorPort() {
        @Override
        public PlanningLoopConfig loopConfig() {
            return PlanningLoopConfig.defaults();
        }

        @Override
        public List<String> availableToolNames() {
            return List.of();
        }

        @Override
        public boolean isExternalRetrievalAvailable() {
            return false;
        }

        @Override
        public PlanningToolResult executeTool(
                PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
            return PlanningToolResult.rejected(
                    request == null ? "tool-call" : request.callId(),
                    request == null ? "" : request.toolName(),
                    "TOOL_EXECUTOR_UNAVAILABLE",
                    "当前未连接规划工具执行器，请基于已有本地证据继续规划。",
                    List.of("tool_executor_not_connected"));
        }
    };

    PlanningLoopConfig loopConfig();

    List<String> availableToolNames();

    boolean isExternalRetrievalAvailable();

    PlanningToolResult executeTool(
            PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken);
}
