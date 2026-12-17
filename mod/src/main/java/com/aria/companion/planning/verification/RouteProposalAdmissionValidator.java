package com.aria.companion.planning.verification;

import com.aria.companion.protocol.AiRouteProposal;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.RouteAdmissionResult;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java claim-level validator implementing {@link RouteAdmissionValidatorPort}.
 *
 * <p>Validates and admits open-ended {@link AiRouteProposal}s (magic, exploration, farming,
 * artifact investigation, cross-mod synergy, crafting, etc.) without restricting the AI to
 * predetermined Java {@code routeId}s, while strictly enforcing factual grounding,
 * {@code LOCAL_RUNTIME_WINS}, visibility boundaries, preference constraints, and prompt-injection defense.
 */
public final class RouteProposalAdmissionValidator implements RouteAdmissionValidatorPort {

    private static final int MAX_PROPOSALS_EVALUATED = 8;

    private final ModpackKnowledgePort knowledgePort;
    private final ClaimVerificationEngine claimEngine;

    public RouteProposalAdmissionValidator() {
        this(null, null, null, null);
    }

    public RouteProposalAdmissionValidator(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            ExplorationObservationPort explorationPort,
            InformationVisibilityPolicy visibilityPolicy) {
        this.knowledgePort = knowledgePort;
        this.claimEngine = new ClaimVerificationEngine(
                knowledgePort, inventoryPort, explorationPort, visibilityPolicy);
    }

    @Override
    public AdmissionBatch validateAndAdmit(
            List<AiRouteProposal> aiProposals,
            PlanningTurnBundle authoritative,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle,
            List<ExternalDocumentEvidence> externalDocs) {
        return validateAndAdmit(
                ClaimVerificationEngine.extractSession(authoritative),
                aiProposals,
                authoritative,
                gameContext,
                knowledgeBundle,
                externalDocs);
    }

    /**
     * Session-aware overload for callers that already hold {@link SessionContext} directly
     * (e.g., when {@code authoritative.pendingMutation()} is absent).
     */
    public AdmissionBatch validateAndAdmit(
            SessionContext sessionOrNull,
            List<AiRouteProposal> aiProposals,
            PlanningTurnBundle authoritative,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle,
            List<ExternalDocumentEvidence> externalDocs) {
        if (aiProposals == null || aiProposals.isEmpty()) {
            return AdmissionBatch.empty();
        }

        // 1. Defense-in-depth sanitization of all external documents for this turn
        List<ExternalDocumentEvidence> mergedRawDocs = mergeExternalDocs(externalDocs, authoritative);
        List<ExternalDocumentSanitizer.SanitizedDocumentResult> sanitizedList =
                ExternalDocumentSanitizer.sanitizeAll(mergedRawDocs, knowledgePort);
        Map<String, ExternalDocumentSanitizer.SanitizedDocumentResult> sanitizedById = new LinkedHashMap<>();
        Set<String> guardNotes = new LinkedHashSet<>();
        for (ExternalDocumentSanitizer.SanitizedDocumentResult sdoc : sanitizedList) {
            sanitizedById.put(sdoc.document().docId(), sdoc);
            if (sdoc.injectionStripped()) {
                guardNotes.add("external_doc_injection_stripped:" + sdoc.document().docId());
            }
            if (sdoc.versionMismatchPossible()) {
                guardNotes.add("external_doc_version_mismatch:" + sdoc.document().docId());
            }
        }

        // 2. Claim-level evaluation of each AI route proposal
        List<PlannedRouteCandidate> admittedRoutes = new ArrayList<>();
        List<RouteAdmissionResult> perProposalResults = new ArrayList<>();
        Set<String> additionalUncertainties = new LinkedHashSet<>();
        Set<String> usedRouteIds = new LinkedHashSet<>();

        int evaluated = 0;
        for (AiRouteProposal proposal : aiProposals) {
            if (evaluated >= MAX_PROPOSALS_EVALUATED) {
                guardNotes.add("ai_proposals_truncated_at_max:" + MAX_PROPOSALS_EVALUATED);
                break;
            }
            evaluated++;

            int nextOrdinal = admittedRoutes.size() + 1;
            ClaimVerificationEngine.EvaluationOutcome outcome = claimEngine.evaluateProposal(
                    proposal,
                    authoritative,
                    sessionOrNull,
                    gameContext,
                    knowledgeBundle,
                    sanitizedById,
                    nextOrdinal,
                    usedRouteIds);

            RouteAdmissionResult result = outcome.admissionResult();
            perProposalResults.add(result);
            guardNotes.addAll(result.admissionNotes());

            if (result.admitted()) {
                if (admittedRoutes.size() < PlanningTurnBundle.MAX_PROPOSED_ROUTES) {
                    PlannedRouteCandidate candidate =
                            result.admittedCandidateOrNull().withDisplayOrdinal(admittedRoutes.size() + 1);
                    admittedRoutes.add(candidate);
                    additionalUncertainties.addAll(outcome.additionalUncertainties());
                } else {
                    guardNotes.add("ai_route_capped_at_max_routes:" + result.admittedCandidateOrNull().routeId());
                }
            } else {
                String label = (proposal == null || proposal.routeId().isBlank())
                        ? ("proposal-" + evaluated)
                        : proposal.routeId();
                guardNotes.add("ai_route_rejected:" + label + ":" + result.rejectionReason());
                additionalUncertainties.addAll(outcome.additionalUncertainties());
            }
        }

        return new AdmissionBatch(
                List.copyOf(admittedRoutes),
                List.copyOf(perProposalResults),
                List.copyOf(additionalUncertainties),
                List.copyOf(guardNotes));
    }

    private static List<ExternalDocumentEvidence> mergeExternalDocs(
            List<ExternalDocumentEvidence> externalDocs, PlanningTurnBundle authoritative) {
        Map<String, ExternalDocumentEvidence> byId = new LinkedHashMap<>();
        if (externalDocs != null) {
            for (ExternalDocumentEvidence doc : externalDocs) {
                if (doc != null) {
                    byId.putIfAbsent(doc.docId(), doc);
                }
            }
        }
        if (authoritative != null) {
            for (ExternalDocumentEvidence doc : authoritative.externalDocuments()) {
                if (doc != null) {
                    byId.putIfAbsent(doc.docId(), doc);
                }
            }
        }
        return List.copyOf(byId.values());
    }
}
