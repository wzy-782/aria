package com.aria.companion.protocol;

/**
 * Off-thread J4 adventure planning provider invoked alongside {@link TurnEvidenceProvider}.
 * Direct recipe/item/count/diagnosis queries return {@code null} or {@code planningActive == false}
 * to stay on the J3/J3.2-T1 path without forced planning.
 */
public interface TurnPlanningProvider {
    TurnPlanningProvider NONE = (requestId, session, playerMessage, gameContext, knowledgeBundle) -> null;

    PlanningTurnBundle preparePlanningTurn(
            String requestId,
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle);

    /** Evaluate an ambiguous ordinary turn only after its scoped conversation history is attached. */
    default boolean shouldPlanFollowUp(NativeTurnRequest request) {
        return false;
    }

    /** Read-only suggestion from the original request; never interpret it as a goal decision. */
    default PlanningTurnBundle prepareSuggestedPlan(NativeTurnRequest request) {
        return null;
    }

    default PlanningMemoryPort memoryPort() {
        return null;
    }

    default PlanningToolExecutorPort toolExecutorPort() {
        return PlanningToolExecutorPort.NONE;
    }

    default RouteAdmissionValidatorPort routeAdmissionValidator() {
        return RouteAdmissionValidatorPort.NONE;
    }
}
