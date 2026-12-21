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

        public static final int DEFAULT_MAX_MODEL_ROUNDS = 6;
        public static final int DEFAULT_MAX_TOOL_CALLS = 16;
        public static final int DEFAULT_MAX_EXTERNAL_RETRIEVALS = 4;
        public static final int DEFAULT_MAX_EVIDENCE_ITEMS = 48;
        public static final int DEFAULT_MAX_CONTEXT_BYTES = 65_536;

        public PlanningLoopConfig {
            maxModelRounds = Math.max(1, Math.min(10, maxModelRounds));
            maxToolCalls = Math.max(0, Math.min(24, maxToolCalls));
            maxExternalRetrievals = Math.max(0, Math.min(8, maxExternalRetrievals));
            maxEvidenceItems = Math.max(8, Math.min(64, maxEvidenceItems));
            maxContextBytes = Math.max(4_096, Math.min(131_072, maxContextBytes));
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

    /**
     * Optional compact, non-secret modpack overview (pack name/version if known, mod counts,
     * registered dimensions, and top content mod names) for agent-turn silent context.
     */
    default String compactModpackBrief() {
        return "";
    }

    PlanningToolResult executeTool(
            PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken);
}
