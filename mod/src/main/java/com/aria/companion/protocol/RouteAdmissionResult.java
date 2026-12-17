package com.aria.companion.protocol;

import java.util.List;

/**
 * Result of Java claim-level validation and admission for a single {@link AiRouteProposal}.
 */
public record RouteAdmissionResult(
        Decision decision,
        PlannedRouteCandidate admittedCandidateOrNull,
        List<VerifiedRouteClaim> verifiedClaims,
        List<String> admissionNotes,
        String rejectionReason) {

    public enum Decision {
        /** Grounded local facts verified with zero contradictions. */
        ADMITTED_CONFIRMED,
        /** Valid conditional suggestion grounded in local observations and/or external docs with explicit unknowns. */
        ADMITTED_CONDITIONAL,
        /** Valid objective admitted after correcting contradicted local details (e.g., LOCAL_RUNTIME_WINS). */
        ADMITTED_CORRECTED,
        /** Rejected due to hallucinated items/recipes, invented coords, hidden leak, injection, or hard preference violation. */
        REJECTED
    }

    public RouteAdmissionResult {
        decision = decision == null ? Decision.REJECTED : decision;
        verifiedClaims = verifiedClaims == null ? List.of() : List.copyOf(verifiedClaims);
        admissionNotes = admissionNotes == null ? List.of() : List.copyOf(admissionNotes);
        rejectionReason = rejectionReason == null ? "" : rejectionReason.trim();
        if (decision != Decision.REJECTED && admittedCandidateOrNull == null) {
            decision = Decision.REJECTED;
            if (rejectionReason.isEmpty()) {
                rejectionReason = "missing_admitted_candidate";
            }
        }
    }

    public boolean admitted() {
        return decision != Decision.REJECTED && admittedCandidateOrNull != null;
    }

    public static RouteAdmissionResult rejected(
            String reason, List<VerifiedRouteClaim> claims, List<String> notes) {
        return new RouteAdmissionResult(Decision.REJECTED, null, claims, notes, reason);
    }
}
