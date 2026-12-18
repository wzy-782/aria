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
