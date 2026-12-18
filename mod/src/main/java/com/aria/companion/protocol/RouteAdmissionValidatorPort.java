package com.aria.companion.protocol;

import java.util.List;

/**
 * SPI invoked by {@code PlanningOutputVerifier} to verify and admit open-ended
 * {@link AiRouteProposal}s at the claim level without restricting the AI to predetermined
 * Java route IDs.
 */
public interface RouteAdmissionValidatorPort {

    record AdmissionBatch(
            List<PlannedRouteCandidate> admittedRoutes,
            List<RouteAdmissionResult> perProposalResults,
            List<String> additionalUncertainties,
            List<String> guardNotes) {

        public AdmissionBatch {
            admittedRoutes = admittedRoutes == null ? List.of() : List.copyOf(admittedRoutes);
            perProposalResults = perProposalResults == null ? List.of() : List.copyOf(perProposalResults);
            additionalUncertainties = additionalUncertainties == null ? List.of() : List.copyOf(additionalUncertainties);
            guardNotes = guardNotes == null ? List.of() : List.copyOf(guardNotes);
        }

        public static AdmissionBatch empty() {
            return new AdmissionBatch(List.of(), List.of(), List.of(), List.of());
        }
    }

    RouteAdmissionValidatorPort NONE = (proposals, authoritative, gameContext, knowledgeBundle, externalDocs) ->
            AdmissionBatch.empty();

    AdmissionBatch validateAndAdmit(
            List<AiRouteProposal> aiProposals,
            PlanningTurnBundle authoritative,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle,
            List<ExternalDocumentEvidence> externalDocs);
}
