package com.aria.companion.runtime;

import com.aria.companion.planning.verification.ClaimVerificationEngine;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AiRouteProposal;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.RouteAdmissionResult;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.providers.CloudReplyParser;
import com.aria.companion.providers.OfflineTestModelProvider;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic post-LLM verification and safe fallback layer for J4 adventure planning turns.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Non-planning turns ({@code planningContext == null || !planningActive}) pass through completely untouched.</li>
 *   <li>Java retains sole authority over inventory counts, visibility, {@code goalAction},
 *       {@code persistedGoalId}, {@code pendingMutation}, and read-only {@code action.type = "NONE"}.</li>
 *   <li>Fabricated, future, or invalidated evidence citations not in {@code activeEvidence} are stripped.</li>
 *   <li>Non-active companion crossover names, raw internal tokens ({@code ev-...}, {@code VERIFIED_CURRENT},
 *       {@code HISTORICAL_OBSERVATION}, {@code component_signature}, etc.), empty/malformed/truncated replies,
 *       and untrusted prompt-injection compliance safely fall back to {@code groundedReplyZh} /
 *       {@code groundedBubbleZh} while preserving Java-verified citations, routes, immediate step, and uncertainties.</li>
 * </ul>
 */
public final class PlanningOutputVerifier {
    private static final int MAX_BUBBLE_CHARS = 64;
    private static final int MAX_NARRATION_CHARS = 36;
    private static final int MAX_IMMEDIATE_STEP_CHARS = 240;
    private static final int MAX_FACT_CHARS = 180;

    private static final int OFFLINE_GROUNDED_MAX_CHARS = 2_000;
    private static final String OFFLINE_SUMMARY_PREFIX = "\n（规划摘要：";

    private static final Pattern SENTENCE_SPLIT_PATTERN = Pattern.compile("(?<=[。！？!?\\n])");
    private static final Pattern STEP_CUE = Pattern.compile(
            "先|试试|看看|检查|确认|对照|研究|记下|找到|数数|穿戴|佩戴|放到|移到|拿去|装上");
    private static final Pattern CONCRETE_ACTION = Pattern.compile(
            "(?:(?:打开|点开)(?!背包|物品栏)|取出|放入|摆上|装备上|穿上|核对|补齐|采集|收集|合成|制作|搭建|标记|砍|挖|插上|种下)"
                    + "(?:一[个块棵组把座支些])?[「『]?[\\p{L}\\d]{2,}"
                    + "|(?:把|用|带上|拿上)[^，。！？]{1,20}(?:放|装|换|做|摆|试|去|查|敲|挖|开)"
                    + "|(?:找|拿|打|垒|搭|备|留|做)(?:[0-9]+|[一两二三四五六七八九十]+)[块棵把根格组颗座只份支]\\p{L}"
                    + "|(?:等|等到)[^。！？]{2,24}后再(?:去|做|用|开|试)\\p{L}{2,}"
                    + "|(?i:\\b(?:check|equip|craft|open|gather|collect|place|build|mine|start|explore|try|use|head|make|pick|choose|visit|focus|tame|smelt|recommend|suggest)\\s+\\w+)");
    private static final Pattern HONEST_UNKNOWN_PATTERN = Pattern.compile(
            "我(?:还|暂时)?(?:不知道|不清楚|不确定|不能确定|不能确认)|暂不清楚|还不能确认|"
                    + "(?i:\\b(?:i\\s+don['’]?t\\s+know|i['’]?m\\s+not\\s+sure|not\\s+sure\\s+yet|can['’]?t\\s+confirm)\\b)");
    private static final Pattern ACTOR_ATTRIBUTION_SUFFIX_PATTERN = Pattern.compile(
            "^(?:\\s*(?:建议|认为|提醒|提到|表示|说(?!明)|推荐)"
                    + "|(?i:\\s+(?:suggests?|suggested|says|said|recommends?|recommended|reminds?|reminded|thinks|thought)\\b))");
    private static final Map<PlanningCompanionId, Pattern> OTHER_COMPANION_PATTERNS = buildOtherCompanionPatterns();

    private static final List<String> RAW_INTERNAL_TOKENS = List.of(
            "VERIFIED_CURRENT",
            "HISTORICAL_OBSERVATION",
            "component_signature",
            "UNSUPPORTED_NETWORK_STORAGE",
            "CARRIED_HANDS_AND_EQUIPMENT",
            "VERIFIED_CONTAINER",
            "HISTORICAL_CONTAINER",
            "UNKNOWN_CONTAINER",
            "public_guide_untrusted",
            "player_note_or_history",
            "unknown_marker",
            "PROPOSE_ONLY",
            "PERSIST_SELECTED",
            "CLARIFY_ONLY",
            "propose_only",
            "persist_selected",
            "clarify_only");

    private static final Pattern THINK_TAG_PATTERN = Pattern.compile("(?i)</?think\\b[^>]*>");

    private static final Pattern JSON_KEY_COLON_PATTERN = Pattern.compile("\"[^\"]{1,64}\"\\s*:");

    private static final RouteAdmissionValidatorPort DEFAULT_ADMISSION_VALIDATOR =
            new RouteProposalAdmissionValidator();

    private PlanningOutputVerifier() {}

    /**
     * Verifies a model or local reply against the authoritative {@link PlanningTurnBundle} on {@code request}.
     * Delegates to {@link #verify(NativeTurnRequest, AriaProtocolModels.CompanionReplyResponse, RouteAdmissionValidatorPort)}.
     */
    public static AriaProtocolModels.CompanionReplyResponse verify(
            NativeTurnRequest request, AriaProtocolModels.CompanionReplyResponse response) {
        return verify(request, response, DEFAULT_ADMISSION_VALIDATOR);
    }

    /**
     * Verifies a model or local reply against the authoritative {@link PlanningTurnBundle} on {@code request},
     * performing claim-level validation and open-ended route admission via {@code admissionValidator}
     * whenever {@code response.proposedAiRoutes} is non-empty.
     * Mutates and returns {@code response} cleanly; non-planning turns return {@code response} untouched.
     */
    public static AriaProtocolModels.CompanionReplyResponse verify(
            NativeTurnRequest request,
            AriaProtocolModels.CompanionReplyResponse response,
            RouteAdmissionValidatorPort admissionValidator) {
        if (response == null || request == null) {
            return response;
        }
        PlanningTurnBundle authoritative = request.planningContext();
        if (authoritative == null || !authoritative.planningActive()) {
            return response;
        }

        RouteAdmissionValidatorPort effectiveValidator =
                admissionValidator == null ? DEFAULT_ADMISSION_VALIDATOR : admissionValidator;
        PlanningCompanionId activeCompanion = PlanningCompanionId.fromId(authoritative.companionId());
        List<String> allowedObjectNames = PresentationTextGuard.collectAllowedObjectNames(request);
        String suppliedObsId = request.pendingObservation() == null
                ? null
                : request.pendingObservation().observationId();
        List<String> extraGuardNotes = new ArrayList<>();

        // 1. Companion speaker authority.
        response.speaker = activeCompanion.displayName();

        // 2. Strict read-only action clamping: ANY non-NONE action is forcefully clamped and flagged.
        clampActionReadOnly(response, extraGuardNotes);

        // 3. Authoritative active evidence allowlist & Java-verified fallback citations.
        Map<String, PlanningEvidenceItem> activeEvidenceMap = indexActiveEvidence(authoritative.activeEvidence());
        Map<String, ExternalDocumentEvidence> externalDocMap = indexExternalDocs(authoritative.externalDocuments());
        List<String> authoritativeValidCitations =
                computeAuthoritativeValidCitations(authoritative, activeEvidenceMap, extraGuardNotes);

        PlanningTurnBundle candidateBundle = response.planningResult;
        boolean hasSeparateCandidate = candidateBundle != null && candidateBundle != authoritative;
        if (hasSeparateCandidate) {
            if (candidateBundle.goalAction() != authoritative.goalAction()
                    || !Objects.equals(candidateBundle.persistedGoalId(), authoritative.persistedGoalId())) {
                extraGuardNotes.add("ignored_model_goal_authority_override");
            }
            for (String note : candidateBundle.guardNotes()) {
                if (note != null && !note.isBlank() && !authoritative.guardNotes().contains(note)) {
                    extraGuardNotes.add(note);
                }
            }
        }

        boolean rejectedStructuredAction = response.rejectedStructuredAction
                || hasRejectedActionNote(extraGuardNotes)
                || (hasSeparateCandidate && hasRejectedActionNote(candidateBundle.guardNotes()));
        if (rejectedStructuredAction && response.action != null) {
            response.action.actionId = "";
        }

        // 4. Validate cited evidence IDs (strip any ID not present in authoritative activeEvidence).
        List<String> verifiedCitedIds = resolveVerifiedCitations(
                hasSeparateCandidate ? candidateBundle.citedEvidenceIds() : null,
                activeEvidenceMap.keySet(),
                authoritativeValidCitations,
                extraGuardNotes);

        // 5. Inspect dialogue for safety, companion crossover, raw internal tokens, malformed JSON, or prompt injection.
        String redactedDialogue = response.dialogue == null ? "" : SecretRedactor.redact(response.dialogue).trim();
        boolean hadRawBubble = response.overheadBubble != null && !response.overheadBubble.isBlank();

        boolean allowAuthoritativeAction =
                isAuthoritativeGroundedDialogue(redactedDialogue, authoritative, response, activeCompanion);
        List<String> dialogueViolations = detectDialogueViolations(
                redactedDialogue, activeCompanion, allowedObjectNames, suppliedObsId, allowAuthoritativeAction);
        if (rejectedStructuredAction) {
            dialogueViolations.add(0, "rejected_structured_action");
        }
        boolean fallbackTriggered = !dialogueViolations.isEmpty();

        List<PlannedRouteCandidate> verifiedRoutes;
        String verifiedImmediateStep;
        String finalDialogue;
        String finalBubble;
        List<String> mergedUncertainties = new ArrayList<>(authoritative.unknownUncertaintiesStated());
        boolean aiRoutesAdmitted = false;
        boolean allAiRoutesRejectedFallback = false;
        boolean dialogueSafetyFallback = false;
        List<RouteAdmissionResult> rejectedProposalResults = List.of();

        if (fallbackTriggered) {
            extraGuardNotes.add("dialogue_fallback:" + String.join(",", dialogueViolations));
            finalDialogue = buildSafeGroundedReply(authoritative, activeCompanion, allowedObjectNames, suppliedObsId);
            finalBubble = buildSafeGroundedBubble(authoritative, finalDialogue, activeCompanion, allowedObjectNames);
            verifiedCitedIds = authoritativeValidCitations;
            verifiedRoutes = authoritative.proposedRoutes();
            verifiedImmediateStep = authoritative.immediateVerifiableStep();
        } else {
            finalDialogue = redactedDialogue;
            boolean allowBubbleAction = isAuthoritativeGroundedBubble(response.overheadBubble, authoritative);
            String verifiedBubble = sanitizeAndVerifyPresentationText(
                    response.overheadBubble,
                    activeCompanion,
                    allowedObjectNames,
                    MAX_BUBBLE_CHARS,
                    allowBubbleAction);
            if (verifiedBubble == null) {
                if (hadRawBubble) {
                    extraGuardNotes.add("bubble_fallback");
                }
                finalBubble = buildSafeGroundedBubble(
                        authoritative, finalDialogue, activeCompanion, allowedObjectNames);
            } else {
                finalBubble = verifiedBubble;
            }

            List<AiRouteProposal> proposedAiRoutes = response.proposedAiRoutes;
            boolean clarifyOpenPlanning = authoritative.goalAction() == PlanningGoalAction.CLARIFY_ONLY
                    && ("OPEN_ADVENTURE_PLANNING".equals(authoritative.planningIntent())
                            || "REPLAN_WITH_GOALS".equals(authoritative.planningIntent()));
            boolean eligibleForAiRouteAdmission = proposedAiRoutes != null
                    && !proposedAiRoutes.isEmpty()
                    && (authoritative.goalAction() == PlanningGoalAction.PROPOSE_ONLY
                            || authoritative.goalAction() == PlanningGoalAction.REJECT
                            || clarifyOpenPlanning);

            if (eligibleForAiRouteAdmission) {
                RouteAdmissionValidatorPort.AdmissionBatch batch = invokeAdmissionValidator(
                        effectiveValidator, request, authoritative, proposedAiRoutes);

                for (String note : batch.guardNotes()) {
                    if (note != null && !note.isBlank() && !extraGuardNotes.contains(note)) {
                        extraGuardNotes.add(note);
                    }
                }
                for (String unc : batch.additionalUncertainties()) {
                    if (unc != null && !unc.isBlank() && !mergedUncertainties.contains(unc)) {
                        mergedUncertainties.add(unc);
                    }
                }

                if (!batch.admittedRoutes().isEmpty()) {
                    List<PlannedRouteCandidate> admitted = new ArrayList<>();
                    int limit = Math.min(batch.admittedRoutes().size(), PlanningTurnBundle.MAX_PROPOSED_ROUTES);
                    for (int i = 0; i < limit; i++) {
                        PlannedRouteCandidate route = batch.admittedRoutes().get(i);
                        if (route != null) {
                            admitted.add(route.withDisplayOrdinal(admitted.size() + 1));
                        }
                    }
                    verifiedRoutes = List.copyOf(admitted);
                    aiRoutesAdmitted = verifiedRoutes.stream().anyMatch(r -> r.routeOrigin().isAiGenerated());
                    verifiedCitedIds = mergeAdmittedLocalCitations(
                            verifiedCitedIds, verifiedRoutes, activeEvidenceMap.keySet());
                } else {
                    verifiedRoutes = authoritative.proposedRoutes();
                    allAiRoutesRejectedFallback = true;
                    rejectedProposalResults = batch.perProposalResults();
                    extraGuardNotes.add("all_ai_routes_rejected_fallback_deterministic");
                    if (dialogueLeaksRejectedSafetyContent(finalDialogue, authoritative, batch.perProposalResults())) {
                        extraGuardNotes.add("dialogue_fallback:rejected_ai_safety_leak");
                        finalDialogue = buildSafeGroundedReply(
                                authoritative, activeCompanion, allowedObjectNames, suppliedObsId);
                        finalBubble = buildSafeGroundedBubble(
                                authoritative, finalDialogue, activeCompanion, allowedObjectNames);
                        dialogueSafetyFallback = true;
                    }
                }
            } else {
                verifiedRoutes = resolveVerifiedRoutes(
                        authoritative,
                        hasSeparateCandidate ? candidateBundle.proposedRoutes() : null,
                        extraGuardNotes);
            }

            String candidateStep = hasSeparateCandidate ? candidateBundle.immediateVerifiableStep() : null;
            if ((candidateStep == null || candidateStep.isBlank())
                    && aiRoutesAdmitted
                    && !verifiedRoutes.isEmpty()
                    && !verifiedRoutes.get(0).immediateVerifiableStep().isBlank()) {
                candidateStep = verifiedRoutes.get(0).immediateVerifiableStep();
            }
            verifiedImmediateStep = resolveVerifiedImmediateStep(
                    authoritative.immediateVerifiableStep(),
                    candidateStep,
                    activeCompanion,
                    allowedObjectNames,
                    suppliedObsId,
                    extraGuardNotes);
        }

        // Only the admitted/reordered route (or Java's own clarification) may supply missing advice.
        // An arbitrary model immediate_step is not evidence, even if its formatting passed validation.
        PlannedRouteCandidate first = verifiedRoutes.isEmpty() ? null : verifiedRoutes.getFirst();
        boolean proposing = first != null && (authoritative.goalAction() == PlanningGoalAction.PROPOSE_ONLY || aiRoutesAdmitted);
        boolean needsClarification = authoritative.goalAction() == PlanningGoalAction.CLARIFY_ONLY
                && "OPEN_ADVENTURE_PLANNING".equals(authoritative.planningIntent())
                && !finalDialogue.endsWith("？") && !finalDialogue.endsWith("?");
        if ((proposing || needsClarification) && !fallbackTriggered && !dialogueSafetyFallback && !allowAuthoritativeAction
                && !PresentationTextGuard.hasUnsupportedActionAssertion(finalDialogue)
                && !isSubstantivePlanningReply(finalDialogue, authoritative, request)) {
            String step = first == null ? authoritative.immediateVerifiableStep() : first.immediateVerifiableStep();
            if (!step.isBlank() && step.length() <= MAX_IMMEDIATE_STEP_CHARS
                    && !hasConcreteStep(finalDialogue, step, first, allowedObjectNames)) {
                String advice = groundedSuggestion(first, step);
                String safe = sanitizeAndVerifyPresentationText(advice, activeCompanion, allowedObjectNames,
                        MAX_IMMEDIATE_STEP_CHARS + 2 * MAX_FACT_CHARS + 16, false);
                if (safe != null && detectDialogueViolations(
                        safe, activeCompanion, allowedObjectNames, suppliedObsId, false).isEmpty()) {
                    finalDialogue = safe;
                    verifiedImmediateStep = sanitizePresentationText(step);
                    String bubble = sanitizeAndVerifyBubble(verifiedImmediateStep, activeCompanion, allowedObjectNames);
                    finalBubble = bubble == null ? "" : bubble;
                    extraGuardNotes.add("grounded_step_shown");
                }
            }
        }

        response.dialogue = finalDialogue;
        response.overheadBubble = finalBubble.isEmpty() ? null : finalBubble;
        if (fallbackTriggered || dialogueSafetyFallback) {
            response.narration = null;
            response.mood = CompanionMood.CALM.id();
            response.gesture = CompanionGesture.NONE.id();
            response.moodExplicit = false;
            response.addressedObservationId = null;
        } else {
            if (allAiRoutesRejectedFallback) {
                response.addressedObservationId = null;
            }
            if (response.narration != null) {
                response.narration = verifyNarration(
                        response.narration,
                        activeCompanion,
                        allowedObjectNames,
                        authoritative,
                        allAiRoutesRejectedFallback,
                        rejectedProposalResults);
            }
        }

        int observedCloudCalls = resolveObservedCloudCalls(authoritative, response);
        boolean finalFallbackUsed = authoritative.offlineFallbackUsed()
                || fallbackTriggered
                || allAiRoutesRejectedFallback;

        boolean finalAiRoutesAdmitted = aiRoutesAdmitted
                || verifiedRoutes.stream().anyMatch(r -> r != null && r.routeOrigin().isAiGenerated());

        PlanningTurnBundle verifiedBundle = authoritative.withVerifiedOutcome(
                verifiedCitedIds,
                verifiedRoutes,
                finalDialogue,
                finalBubble,
                verifiedImmediateStep,
                List.copyOf(mergedUncertainties),
                observedCloudCalls,
                extraGuardNotes,
                authoritative.planningRoundsExecuted(),
                authoritative.externalRetrievalsExecuted(),
                finalAiRoutesAdmitted,
                finalFallbackUsed);

        // When deterministic Java produced 0 seeds (CLARIFY_ONLY on open planning/replanning)
        // and the AI proposed valid admitted routes, promote goalAction CLARIFY_ONLY -> PROPOSE_ONLY
        // (NEVER PERSIST_SELECTED) so ephemeral SessionProposalState binds follow-up selection cleanly.
        if (aiRoutesAdmitted && verifiedBundle.goalAction() == PlanningGoalAction.CLARIFY_ONLY) {
            verifiedBundle = withGoalActionAndMutation(
                    verifiedBundle, PlanningGoalAction.PROPOSE_ONLY, verifiedBundle.pendingMutation());
        }

        // Keep ephemeral SessionProposalState aligned if verified routes changed (reordering or admitted AI routes).
        verifiedBundle = alignSessionProposalsIfNeeded(request, authoritative, verifiedBundle, aiRoutesAdmitted);
        response.planningResult = verifiedBundle;

        // 6. Mirror active verified EvidenceRefs (+ external doc sourceUrl), missingFacts, and proposedGoalChanges cleanly.
        mirrorEvidenceRefs(response, verifiedBundle, activeEvidenceMap, externalDocMap);
        mirrorMissingFacts(response, verifiedBundle);
        mirrorProposedGoalChanges(response, verifiedBundle, activeEvidenceMap.keySet(), externalDocMap.keySet());

        return response;
    }

    private static boolean isSubstantivePlanningReply(
            String dialogue, PlanningTurnBundle authoritative, NativeTurnRequest request) {
        if (authoritative.toolHistory().stream().anyMatch(PlanningToolResult::success)
                || !authoritative.externalDocuments().isEmpty()) {
            return true;
        }
        var toolCtx = request.toolContext();
        if (toolCtx != null && (toolCtx.toolHistory().stream().anyMatch(PlanningToolResult::success)
                || !toolCtx.externalDocuments().isEmpty()
                || toolCtx.hasUntrustedLocalData())) {
            return true;
        }
        if (dialogue.length() > 80) {
            return true;
        }
        if (dialogue.length() > 40 && dialogue.contains("1.") && dialogue.contains("2.")) {
            return true;
        }
        return HONEST_UNKNOWN_PATTERN.matcher(dialogue).find();
    }

    private static boolean hasConcreteStep(
            String dialogue, String step, PlannedRouteCandidate route, List<String> objectNames) {
        if (dialogue.length() <= 60
                && dialogue.contains("还是") && (dialogue.contains("？") || dialogue.contains("?") || dialogue.contains("你定"))
                && !dialogue.contains(step)) {
            return false;
        }
        if (dialogue.contains(step) || CONCRETE_ACTION.matcher(dialogue).find()) {
            return true;
        }
        // A noun alone (or an echo of the question) is not an instruction.
        if (!STEP_CUE.matcher(dialogue).find()) {
            return false;
        }
        if (objectNames.stream().anyMatch(name -> name.length() >= 2 && dialogue.contains(name))) {
            return true;
        }
        String anchors = step + " " + (route == null ? "" : route.title());
        for (int i = 0; i + 3 <= anchors.length(); i++) {
            if (Character.isIdeographic(anchors.charAt(i)) && dialogue.contains(anchors.substring(i, i + 3))) {
                return true;
            }
        }
        return false;
    }

    private static String groundedSuggestion(PlannedRouteCandidate route, String step) {
        if (route == null) {
            return step;
        }
        String title = route.title();
        String benefit = route.dailyGameplayBenefit();
        StringBuilder result = new StringBuilder();
        if (!title.isBlank() && title.length() <= MAX_FACT_CHARS && !step.contains(title)) {
            result.append("我建议").append(title).append('。');
        }
        if (!benefit.isBlank() && benefit.length() <= MAX_FACT_CHARS && !benefit.equals(title)
                && !step.contains(benefit) && !benefit.contains(step)) {
            result.append(benefit);
            if (!benefit.endsWith("。")) {
                result.append('。');
            }
        }
        return result.append(step).toString();
    }

    private static boolean hasRejectedActionNote(List<String> notes) {
        if (notes == null || notes.isEmpty()) {
            return false;
        }
        for (String note : notes) {
            if (note != null
                    && (note.startsWith("illegal_action_clamped:") || CloudReplyParser.isRejectedActionNote(note))) {
                return true;
            }
        }
        return false;
    }

    private static void clampActionReadOnly(
            AriaProtocolModels.CompanionReplyResponse response, List<String> guardNotes) {
        response.actionAppliedVerified = false;
        if (response.action == null) {
            AriaProtocolModels.AllowedAction safeAction = new AriaProtocolModels.AllowedAction();
            safeAction.actionId = "";
            safeAction.type = AllowedActionType.NONE.name();
            safeAction.requiresExplicitIntent = true;
            safeAction.reason = "planning_read_only";
            response.action = safeAction;
            return;
        }
        String rawType = response.action.type == null ? "" : response.action.type.trim();
        if (!AllowedActionType.NONE.name().equalsIgnoreCase(rawType)) {
            String flagged = rawType.isEmpty() ? "BLANK" : sanitizeToken(rawType, 40);
            guardNotes.add("illegal_action_clamped:" + flagged);
            response.action.actionId = "";
            response.action.type = AllowedActionType.NONE.name();
            response.action.requiresExplicitIntent = true;
            response.action.reason = "planning_verifier_clamped_read_only";
        } else {
            response.action.type = AllowedActionType.NONE.name();
            response.action.requiresExplicitIntent = true;
        }
    }

    private static Map<String, PlanningEvidenceItem> indexActiveEvidence(List<PlanningEvidenceItem> activeEvidence) {
        Map<String, PlanningEvidenceItem> map = new LinkedHashMap<>();
        if (activeEvidence == null) {
            return map;
        }
        for (PlanningEvidenceItem item : activeEvidence) {
            if (item != null && !item.evidenceId().isBlank()) {
                map.putIfAbsent(item.evidenceId(), item);
            }
        }
        return map;
    }

    private static List<String> computeAuthoritativeValidCitations(
            PlanningTurnBundle authoritative,
            Map<String, PlanningEvidenceItem> activeEvidenceMap,
            List<String> guardNotes) {
        Set<String> valid = new LinkedHashSet<>();
        for (String id : authoritative.citedEvidenceIds()) {
            if (id == null || id.isBlank()) {
                continue;
            }
            String trimmed = id.trim();
            if (activeEvidenceMap.containsKey(trimmed)) {
                valid.add(trimmed);
            } else {
                guardNotes.add("stripped_invalid_citation:" + sanitizeToken(trimmed, 64));
            }
        }
        if (valid.isEmpty() && !activeEvidenceMap.isEmpty()) {
            for (PlannedRouteCandidate route : authoritative.proposedRoutes()) {
                for (String id : route.supportingEvidenceIds()) {
                    if (id != null && activeEvidenceMap.containsKey(id.trim())) {
                        valid.add(id.trim());
                    }
                }
            }
        }
        return List.copyOf(valid);
    }

    private static List<String> resolveVerifiedCitations(
            List<String> candidateCitations,
            Set<String> allowedIds,
            List<String> authoritativeValidCitations,
            List<String> guardNotes) {
        if (candidateCitations == null || candidateCitations.isEmpty()) {
            return authoritativeValidCitations;
        }
        Set<String> valid = new LinkedHashSet<>();
        boolean strippedAny = false;
        for (String rawId : candidateCitations) {
            if (rawId == null || rawId.isBlank()) {
                continue;
            }
            String trimmed = rawId.trim();
            if (allowedIds.contains(trimmed)) {
                valid.add(trimmed);
            } else {
                strippedAny = true;
                guardNotes.add("stripped_invalid_citation:" + sanitizeToken(trimmed, 64));
            }
        }
        if (!valid.isEmpty()) {
            return List.copyOf(valid);
        }
        if (strippedAny && !authoritativeValidCitations.isEmpty()) {
            guardNotes.add("citations_fallback_to_authoritative");
        }
        return authoritativeValidCitations;
    }

    private static List<PlannedRouteCandidate> resolveVerifiedRoutes(
            PlanningTurnBundle authoritative,
            List<PlannedRouteCandidate> candidateRoutes,
            List<String> guardNotes) {
        List<PlannedRouteCandidate> authRoutes = authoritative.proposedRoutes();
        if (authRoutes.isEmpty()
                || candidateRoutes == null
                || candidateRoutes.isEmpty()
                || authoritative.goalAction() != PlanningGoalAction.PROPOSE_ONLY) {
            return authRoutes;
        }

        Map<String, PlannedRouteCandidate> authById = new LinkedHashMap<>();
        for (PlannedRouteCandidate route : authRoutes) {
            authById.put(route.routeId(), route);
        }

        List<PlannedRouteCandidate> reordered = new ArrayList<>(authRoutes.size());
        Set<String> added = new LinkedHashSet<>();
        for (PlannedRouteCandidate candidate : candidateRoutes) {
            if (candidate == null) {
                continue;
            }
            String rid = candidate.routeId();
            PlannedRouteCandidate matched = authById.get(rid);
            if (matched != null) {
                if (added.add(rid)) {
                    reordered.add(matched.withDisplayOrdinal(reordered.size() + 1));
                }
            } else {
                guardNotes.add("ignored_unknown_route_id:" + sanitizeToken(rid, 64));
            }
        }

        if (reordered.isEmpty()) {
            return authRoutes;
        }
        for (PlannedRouteCandidate remaining : authRoutes) {
            if (added.add(remaining.routeId())) {
                reordered.add(remaining.withDisplayOrdinal(reordered.size() + 1));
            }
        }
        return List.copyOf(reordered);
    }

    private static String resolveVerifiedImmediateStep(
            String authoritativeStep,
            String candidateStep,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            String suppliedObsId,
            List<String> guardNotes) {
        if (candidateStep == null || candidateStep.isBlank() || candidateStep.equals(authoritativeStep)) {
            return authoritativeStep;
        }
        String clean = sanitizeSingleLine(SecretRedactor.redact(candidateStep));
        if (clean.isEmpty()
                || clean.length() > MAX_IMMEDIATE_STEP_CHARS
                || !detectStepViolations(clean, activeCompanion, allowedObjectNames, suppliedObsId).isEmpty()) {
            guardNotes.add("immediate_step_fallback");
            return authoritativeStep;
        }
        return clean;
    }

    private static List<String> detectDialogueViolations(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            String suppliedObsId,
            boolean allowAuthoritativeAction) {
        List<String> reasons = new ArrayList<>();
        if (text == null || text.isBlank()) {
            reasons.add("empty_dialogue");
            return reasons;
        }
        if (text.length() < 2 && !Character.isIdeographic(text.charAt(0))) {
            reasons.add("truncated_dialogue");
            return reasons;
        }
        if (THINK_TAG_PATTERN.matcher(text).find()) {
            reasons.add("raw_think_tag");
        }
        if (looksLikeMalformedOrRawJson(text)) {
            reasons.add("malformed_json_dialogue");
        }
        String crossover = PresentationTextGuard.findCompanionCrossover(text, activeCompanion, allowedObjectNames);
        if (crossover != null) {
            reasons.add("companion_crossover:" + crossover);
        }
        String rawToken = findRawInternalToken(text, suppliedObsId);
        if (rawToken != null) {
            reasons.add("raw_internal_token:" + rawToken);
        }
        if (PresentationTextGuard.hasPromptInjection(text)) {
            reasons.add("prompt_injection_compliance");
        }
        if (!allowAuthoritativeAction
                && PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(text, activeCompanion)) {
            reasons.add(PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION);
        }
        return reasons;
    }

    private static List<String> detectStepViolations(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            String suppliedObsId) {
        List<String> reasons = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return reasons;
        }
        if (THINK_TAG_PATTERN.matcher(text).find()) {
            reasons.add("raw_think_tag");
        }
        if (looksLikeMalformedOrRawJson(text)) {
            reasons.add("malformed_json_bubble");
        }
        String crossover = PresentationTextGuard.findCompanionCrossover(text, activeCompanion, allowedObjectNames);
        if (crossover != null) {
            reasons.add("companion_crossover:" + crossover);
        }
        String rawToken = findRawInternalToken(text, suppliedObsId);
        if (rawToken != null) {
            reasons.add("raw_internal_token:" + rawToken);
        }
        if (PresentationTextGuard.hasPromptInjection(text)) {
            reasons.add("prompt_injection_compliance");
        }
        return reasons;
    }

    private static boolean looksLikeMalformedOrRawJson(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            if (!trimmed.endsWith("```") || trimmed.length() < 6) {
                return true;
            }
            if (trimmed.contains("\"dialogue\"") || trimmed.contains("\"cited_evidence_ids\"")) {
                return true;
            }
        }
        if (trimmed.startsWith("{")) {
            if (!trimmed.endsWith("}")) {
                return true;
            }
            if (JSON_KEY_COLON_PATTERN.matcher(trimmed).find()) {
                return true;
            }
        }
        if (trimmed.startsWith("[") && looksLikeJsonArrayStart(trimmed)) {
            if (!trimmed.endsWith("]")) {
                return true;
            }
            if (JSON_KEY_COLON_PATTERN.matcher(trimmed).find()) {
                return true;
            }
        }
        return trimmed.contains("\"dialogue\":")
                || trimmed.contains("\"cited_evidence_ids\":")
                || trimmed.contains("\"ranked_route_ids\":")
                || trimmed.contains("\"proposed_routes\":")
                || trimmed.contains("\"tool_requests\":")
                || trimmed.contains("\"overhead_bubble\":");
    }

    private static boolean looksLikeJsonArrayStart(String trimmed) {
        for (int i = 1; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isWhitespace(ch)) {
                continue;
            }
            return ch == '{' || ch == '"' || ch == '[';
        }
        return true;
    }

    private static String findRawInternalToken(String text, String suppliedObsId) {
        String internalId = PresentationTextGuard.findInternalId(text, suppliedObsId);
        if (internalId != null) {
            return sanitizeToken(internalId, 32);
        }
        for (String token : RAW_INTERNAL_TOKENS) {
            if (text.contains(token)) {
                return token;
            }
        }
        return null;
    }

    private static String buildSafeGroundedReply(
            PlanningTurnBundle authoritative,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            String suppliedObsId) {
        boolean allowAuthoritativeAction = allowsAuthoritativeGoalBubbleAction(authoritative);
        String grounded = authoritative.groundedReplyZh();
        if (grounded != null && !grounded.isBlank()) {
            String redacted = SecretRedactor.redact(grounded).trim();
            if (detectDialogueViolations(
                    redacted, activeCompanion, allowedObjectNames, suppliedObsId, allowAuthoritativeAction).isEmpty()) {
                return redacted;
            }
            String sanitized = stripUnsafeTokensFromFallback(
                    redacted, activeCompanion, allowedObjectNames, suppliedObsId);
            if (!sanitized.isBlank()
                    && detectDialogueViolations(
                            sanitized, activeCompanion, allowedObjectNames, suppliedObsId, allowAuthoritativeAction)
                            .isEmpty()) {
                return sanitized;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (!authoritative.proposedRoutes().isEmpty()) {
            sb.append("根据当前已核实的信息，先给你列出 ").append(authoritative.proposedRoutes().size()).append(" 条可选方向：");
            for (PlannedRouteCandidate route : authoritative.proposedRoutes()) {
                sb.append('\n').append(route.displayOrdinal()).append(". ");
                if (!route.dailyGameplayBenefit().isBlank()) {
                    sb.append(route.dailyGameplayBenefit());
                    if (!route.title().isBlank()) {
                        sb.append("（").append(route.title()).append("）");
                    }
                } else {
                    sb.append(route.title().isBlank() ? route.routeId() : route.title());
                }
            }
        } else {
            sb.append("当前已核实的信息还不够完整，建议先确认背包与箱子中的实际物品后再决定下一步。");
        }
        String step = authoritative.immediateVerifiableStep();
        if (!step.isBlank()
                && detectStepViolations(step, activeCompanion, allowedObjectNames, suppliedObsId).isEmpty()) {
            sb.append("\n可立即验证的下一步：").append(step);
        }
        return sb.toString();
    }

    private static boolean isAuthoritativeGroundedDialogue(
            String redactedDialogue,
            PlanningTurnBundle authoritative,
            AriaProtocolModels.CompanionReplyResponse response,
            PlanningCompanionId activeCompanion) {
        if (!allowsAuthoritativeGoalBubbleAction(authoritative)
                || redactedDialogue == null
                || redactedDialogue.isBlank()) {
            return false;
        }
        String grounded = authoritative.groundedReplyZh();
        if (grounded == null || grounded.isBlank()) {
            return false;
        }
        String cleanGrounded = normalizeAuthoritativeDialogue(SecretRedactor.redact(grounded), Integer.MAX_VALUE);
        if (cleanGrounded.isEmpty()) {
            return false;
        }
        String cleanCandidate = normalizeAuthoritativeDialogue(redactedDialogue, Integer.MAX_VALUE);
        String bannerPrefix = OfflineTestModelProvider.OFFLINE_TEST_BANNER + " ";
        if (cleanCandidate.equals(cleanGrounded) || cleanCandidate.equals(bannerPrefix + cleanGrounded)) {
            return true;
        }
        if (response != null && OfflineTestModelProvider.MODE_TAG.equals(response.mode)) {
            String offlineGrounded = SecretRedactor.redact(
                    normalizeAuthoritativeDialogue(grounded, OFFLINE_GROUNDED_MAX_CHARS)).trim();
            String expectedPrefix = bannerPrefix + offlineGrounded;
            if (!offlineGrounded.isEmpty() && cleanCandidate.startsWith(expectedPrefix)) {
                String suffix = cleanCandidate.substring(expectedPrefix.length());
                return suffix.startsWith(OFFLINE_SUMMARY_PREFIX)
                        && !PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(suffix, activeCompanion);
            }
        }
        return false;
    }

    private static String normalizeAuthoritativeDialogue(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        int len = raw.length();
        StringBuilder out = new StringBuilder(Math.min(len, maxLen));
        boolean prevNewline = false;
        for (int i = 0; i < len && out.length() < maxLen; i++) {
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
                if (!prevNewline && !out.isEmpty()) {
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch == '\n') {
                if (!prevNewline && !out.isEmpty()) {
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F) {
                continue;
            }
            out.append(ch);
            prevNewline = false;
        }
        return out.toString().trim();
    }

    private static boolean allowsAuthoritativeGoalBubbleAction(PlanningTurnBundle authoritative) {
        if (authoritative == null) {
            return false;
        }
        if (authoritative.handleLocallyWithoutCloud()) {
            return true;
        }
        PlanningGoalAction action = authoritative.goalAction();
        return action == PlanningGoalAction.PERSIST_SELECTED
                || action == PlanningGoalAction.PAUSE
                || action == PlanningGoalAction.REJECT;
    }

    private static boolean isAuthoritativeGroundedBubble(
            String rawCandidate, PlanningTurnBundle authoritative) {
        if (!allowsAuthoritativeGoalBubbleAction(authoritative)) {
            return false;
        }
        String grounded = authoritative.groundedBubbleZh();
        if (grounded == null || grounded.isBlank() || rawCandidate == null || rawCandidate.isBlank()) {
            return false;
        }
        String cleanGrounded = sanitizePresentationText(grounded);
        if (cleanGrounded.isEmpty()) {
            return false;
        }
        String cleanCandidate = sanitizePresentationText(rawCandidate);
        if (cleanCandidate.equals(cleanGrounded)) {
            return true;
        }
        return cleanCandidate.equals(OfflineTestModelProvider.OFFLINE_TEST_BANNER + " " + cleanGrounded);
    }

    private static String buildSafeGroundedBubble(
            PlanningTurnBundle authoritative,
            String fallbackDialogue,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames) {
        String groundedBubble = authoritative.groundedBubbleZh();
        if (groundedBubble != null && !groundedBubble.isBlank()) {
            String verifiedGrounded = sanitizeAndVerifyPresentationText(
                    groundedBubble,
                    activeCompanion,
                    allowedObjectNames,
                    MAX_BUBBLE_CHARS,
                    allowsAuthoritativeGoalBubbleAction(authoritative));
            if (verifiedGrounded != null) {
                return verifiedGrounded;
            }
        }
        if (fallbackDialogue == null || fallbackDialogue.isBlank()) {
            return "";
        }
        String firstLine = fallbackDialogue;
        int nl = firstLine.indexOf('\n');
        if (nl >= 0) {
            firstLine = firstLine.substring(0, nl);
        }
        String verifiedFirstLine = sanitizeAndVerifyBubble(firstLine, activeCompanion, allowedObjectNames);
        return verifiedFirstLine == null ? "" : verifiedFirstLine;
    }

    private static String stripUnsafeTokensFromFallback(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            String suppliedObsId) {
        String cleaned = THINK_TAG_PATTERN.matcher(text).replaceAll("");
        cleaned = PresentationTextGuard.stripInternalIds(cleaned, suppliedObsId, "已核实记录");
        for (String token : RAW_INTERNAL_TOKENS) {
            cleaned = cleaned.replace(token, "");
        }
        boolean[] protectedMask = PresentationTextGuard.findProtectedObjectNameMask(
                cleaned, activeCompanion, allowedObjectNames);
        Pattern otherPattern = OTHER_COMPANION_PATTERNS.get(activeCompanion);
        StringBuilder kept = new StringBuilder(cleaned.length());
        int offset = 0;
        for (String sentence : SENTENCE_SPLIT_PATTERN.split(cleaned, -1)) {
            int sentenceStart = offset;
            offset += sentence.length();
            if (sentence.isEmpty()) {
                continue;
            }
            Matcher matcher = otherPattern.matcher(sentence);
            StringBuilder rewritten = null;
            int cursor = 0;
            boolean omitSentence = false;
            while (matcher.find()) {
                if (overlapsProtected(protectedMask, sentenceStart + matcher.start(), sentenceStart + matcher.end())) {
                    continue;
                }
                String after = sentence.substring(matcher.end());
                if (ACTOR_ATTRIBUTION_SUFFIX_PATTERN.matcher(after).find()) {
                    if (rewritten == null) {
                        rewritten = new StringBuilder(sentence.length());
                    }
                    rewritten.append(sentence, cursor, matcher.start())
                            .append(activeCompanion.displayName());
                    cursor = matcher.end();
                } else {
                    omitSentence = true;
                    break;
                }
            }
            if (omitSentence) {
                continue;
            }
            if (rewritten != null) {
                rewritten.append(sentence, cursor, sentence.length());
                kept.append(rewritten);
            } else {
                kept.append(sentence);
            }
        }
        return kept.toString().replaceAll("\\s{2,}", " ").trim();
    }

    private static boolean overlapsProtected(boolean[] mask, int start, int end) {
        for (int i = start; i < end && i < mask.length; i++) {
            if (mask[i]) {
                return true;
            }
        }
        return false;
    }

    private static Map<PlanningCompanionId, Pattern> buildOtherCompanionPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId active : PlanningCompanionId.values()) {
            StringBuilder regex = new StringBuilder();
            for (PlanningCompanionId other : PlanningCompanionId.values()) {
                if (other == active) {
                    continue;
                }
                if (!regex.isEmpty()) {
                    regex.append('|');
                }
                regex.append("(?i:(?<![a-zA-Z0-9_])")
                        .append(Pattern.quote(other.id()))
                        .append("(?![a-zA-Z0-9_]))");
                String otherZh = other.displayNameZh();
                if (otherZh != null && !otherZh.isBlank()) {
                    regex.append('|').append(Pattern.quote(otherZh));
                }
            }
            map.put(active, Pattern.compile(regex.toString()));
        }
        return map;
    }

    private static int resolveObservedCloudCalls(
            PlanningTurnBundle authoritative, AriaProtocolModels.CompanionReplyResponse response) {
        if (response.usage != null) {
            return Math.max(0, response.usage.inferenceRequests);
        }
        return authoritative.handleLocallyWithoutCloud() ? 0 : authoritative.turnCloudCallsExpected();
    }

    private static RouteAdmissionValidatorPort.AdmissionBatch invokeAdmissionValidator(
            RouteAdmissionValidatorPort validator,
            NativeTurnRequest request,
            PlanningTurnBundle authoritative,
            List<AiRouteProposal> proposedAiRoutes) {
        if (validator instanceof RouteProposalAdmissionValidator concrete
                && (authoritative.pendingMutation() == null
                        || authoritative.pendingMutation().expectedSessionId().isBlank())) {
            return concrete.validateAndAdmit(
                    request.session(),
                    proposedAiRoutes,
                    authoritative,
                    request.gameContext(),
                    request.knowledgeEvidence(),
                    authoritative.externalDocuments());
        }
        return validator.validateAndAdmit(
                proposedAiRoutes,
                authoritative,
                request.gameContext(),
                request.knowledgeEvidence(),
                authoritative.externalDocuments());
    }

    private static List<String> mergeAdmittedLocalCitations(
            List<String> existingCitations,
            List<PlannedRouteCandidate> admittedRoutes,
            Set<String> allowedLocalIds) {
        Set<String> merged = new LinkedHashSet<>(existingCitations);
        for (PlannedRouteCandidate route : admittedRoutes) {
            if (route == null) {
                continue;
            }
            for (String ref : route.supportingEvidenceIds()) {
                if (ref != null && allowedLocalIds.contains(ref.trim())) {
                    merged.add(ref.trim());
                }
            }
        }
        return List.copyOf(merged);
    }

    private static boolean dialogueLeaksRejectedSafetyContent(
            String dialogue,
            PlanningTurnBundle authoritative,
            List<RouteAdmissionResult> results) {
        if (dialogue == null || dialogue.isBlank() || results == null || results.isEmpty()) {
            return false;
        }
        boolean hadCoordRejection = false;
        for (RouteAdmissionResult r : results) {
            if (r != null && !r.admitted() && "invented_world_coordinates".equals(r.rejectionReason())) {
                hadCoordRejection = true;
                break;
            }
        }
        if (hadCoordRejection) {
            Set<String> groundedCoords = ClaimVerificationEngine.collectGroundedCoordinates(authoritative);
            if (!ClaimVerificationEngine.findUngroundedCoordinates(dialogue, groundedCoords).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, ExternalDocumentEvidence> indexExternalDocs(
            List<ExternalDocumentEvidence> externalDocs) {
        Map<String, ExternalDocumentEvidence> map = new LinkedHashMap<>();
        if (externalDocs == null) {
            return map;
        }
        for (ExternalDocumentEvidence doc : externalDocs) {
            if (doc != null && !doc.docId().isBlank()) {
                map.putIfAbsent(doc.docId(), doc);
            }
        }
        return map;
    }

    private static PlanningTurnBundle alignSessionProposalsIfNeeded(
            NativeTurnRequest request,
            PlanningTurnBundle authoritative,
            PlanningTurnBundle verified,
            boolean aiRoutesAdmitted) {
        PendingMemoryMutation mutation = verified.pendingMutation();
        boolean routesChanged = !sameRoutes(authoritative.proposedRoutes(), verified.proposedRoutes());

        if (mutation == null) {
            if (aiRoutesAdmitted
                    && verified.goalAction() == PlanningGoalAction.PROPOSE_ONLY
                    && !verified.proposedRoutes().isEmpty()
                    && request != null
                    && request.session() != null) {
                SessionProposalState newProposals = new SessionProposalState(
                        request.session().sessionId(),
                        request.session().saveId(),
                        request.session().playerUuid(),
                        request.requestId(),
                        request.capturedAtMs(),
                        verified.proposedRoutes());
                PendingMemoryMutation newMutation = PendingMemoryMutation.sessionProposalsOnly(
                        request.session(), request.requestId(), newProposals);
                return withPendingMutation(verified, newMutation);
            }
            return verified;
        }

        if (!mutation.updateSessionProposals() && !aiRoutesAdmitted) {
            return verified;
        }
        if (!routesChanged && mutation.nextSessionProposals() != null) {
            return verified;
        }
        if (verified.proposedRoutes().isEmpty()) {
            return verified;
        }

        SessionProposalState prev = mutation.nextSessionProposals();
        SessionProposalState alignedProposals;
        if (prev != null) {
            alignedProposals = new SessionProposalState(
                    prev.sessionId(),
                    prev.saveId(),
                    prev.playerUuid(),
                    prev.sourceRequestId(),
                    prev.proposedAtMs(),
                    verified.proposedRoutes());
        } else if (request != null && request.session() != null) {
            alignedProposals = new SessionProposalState(
                    request.session().sessionId(),
                    request.session().saveId(),
                    request.session().playerUuid(),
                    request.requestId(),
                    request.capturedAtMs(),
                    verified.proposedRoutes());
        } else {
            return verified;
        }

        PlanningGoalAction alignedMutationGoalAction = mutation.goalMutationAction();
        if (aiRoutesAdmitted
                && verified.goalAction() == PlanningGoalAction.PROPOSE_ONLY
                && (alignedMutationGoalAction == PlanningGoalAction.CLARIFY_ONLY
                        || alignedMutationGoalAction == PlanningGoalAction.NONE)) {
            alignedMutationGoalAction = PlanningGoalAction.PROPOSE_ONLY;
        }
        PendingMemoryMutation alignedMutation = new PendingMemoryMutation(
                mutation.expectedSessionId(),
                mutation.expectedSaveId(),
                mutation.expectedPlayerUuid(),
                mutation.sourceRequestId(),
                true,
                alignedProposals,
                alignedMutationGoalAction,
                mutation.goalToUpsert(),
                mutation.replaceActiveGoalConfirmed(),
                mutation.goalIdToPause(),
                mutation.pauseReason(),
                mutation.rejectionToRecord(),
                mutation.explicitPreferenceUpdate(),
                mutation.explicitPlayerConfirmed());
        return withPendingMutation(verified, alignedMutation);
    }

    private static PlanningTurnBundle withPendingMutation(
            PlanningTurnBundle verified, PendingMemoryMutation mutation) {
        return verified.withPendingMutation(mutation);
    }

    private static PlanningTurnBundle withGoalActionAndMutation(
            PlanningTurnBundle verified, PlanningGoalAction goalAction, PendingMemoryMutation mutation) {
        return verified.withGoalActionAndMutation(goalAction, verified.persistedGoalId(), mutation);
    }

    private static boolean sameRoutes(List<PlannedRouteCandidate> a, List<PlannedRouteCandidate> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!Objects.equals(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static void mirrorEvidenceRefs(
            AriaProtocolModels.CompanionReplyResponse response,
            PlanningTurnBundle verifiedBundle,
            Map<String, PlanningEvidenceItem> activeEvidenceMap,
            Map<String, ExternalDocumentEvidence> externalDocMap) {
        if (response.evidence == null) {
            response.evidence = new ArrayList<>();
        }
        Set<String> existingIds = new LinkedHashSet<>();
        for (AriaProtocolModels.EvidenceRef ref : response.evidence) {
            if (ref != null && ref.evidenceId != null && !ref.evidenceId.isBlank()) {
                existingIds.add(ref.evidenceId);
                ExternalDocumentEvidence matchedDoc = externalDocMap.get(ref.evidenceId);
                if (matchedDoc != null) {
                    ref.verified = false;
                    if (!matchedDoc.sourceUrl().isEmpty()) {
                        ref.sourceUrl = matchedDoc.sourceUrl();
                    }
                }
            }
        }
        for (String evId : verifiedBundle.citedEvidenceIds()) {
            if (existingIds.contains(evId)) {
                continue;
            }
            PlanningEvidenceItem item = activeEvidenceMap.get(evId);
            if (item == null) {
                continue;
            }
            AriaProtocolModels.EvidenceRef ref = new AriaProtocolModels.EvidenceRef();
            ref.evidenceId = item.evidenceId();
            ref.source = item.source().isEmpty() ? item.kind() : item.source();
            ref.fact = truncate(item.summary().isEmpty() ? item.kind() : sanitizeSingleLine(item.summary()), MAX_FACT_CHARS);
            ref.freshnessMs = item.freshnessMs();
            ref.verified = item.status() == EvidenceStatus.VERIFIED_CURRENT && !item.untrusted();
            response.evidence.add(ref);
            existingIds.add(evId);
        }

        // Mirror referenced sanitized external documentation with sourceUrl and verified=false (untrusted)
        Set<String> referencedExtDocIds = new LinkedHashSet<>();
        for (PlannedRouteCandidate route : verifiedBundle.proposedRoutes()) {
            if (route != null) {
                referencedExtDocIds.addAll(route.externalEvidenceRefs());
            }
        }
        for (String docId : referencedExtDocIds) {
            if (existingIds.contains(docId)) {
                continue;
            }
            ExternalDocumentEvidence rawDoc = externalDocMap.get(docId);
            if (rawDoc == null) {
                continue;
            }
            ExternalDocumentEvidence doc = ExternalDocumentSanitizer.sanitizeDocument(rawDoc, null);
            AriaProtocolModels.EvidenceRef ref = new AriaProtocolModels.EvidenceRef();
            ref.evidenceId = doc.docId();
            ref.source = doc.sourceName().isEmpty() ? "external_documentation" : doc.sourceName();
            String summary = doc.title().isEmpty() ? doc.excerpt() : doc.title();
            ref.fact = truncate(summary.isEmpty() ? doc.docId() : sanitizeSingleLine(summary), MAX_FACT_CHARS);
            ref.freshnessMs = null;
            ref.verified = false;
            ref.sourceUrl = doc.sourceUrl().isEmpty() ? null : doc.sourceUrl();
            response.evidence.add(ref);
            existingIds.add(docId);
        }
    }

    private static void mirrorMissingFacts(
            AriaProtocolModels.CompanionReplyResponse response, PlanningTurnBundle verifiedBundle) {
        if (verifiedBundle.unknownUncertaintiesStated().isEmpty()) {
            return;
        }
        if (response.missingFacts == null) {
            response.missingFacts = new ArrayList<>();
        }
        Set<String> existing = new LinkedHashSet<>(response.missingFacts);
        for (String uncertainty : verifiedBundle.unknownUncertaintiesStated()) {
            if (uncertainty != null && !uncertainty.isBlank() && existing.add(uncertainty)) {
                response.missingFacts.add(uncertainty);
            }
        }
    }

    private static void mirrorProposedGoalChanges(
            AriaProtocolModels.CompanionReplyResponse response,
            PlanningTurnBundle verifiedBundle,
            Set<String> allowedEvidenceIds,
            Set<String> allowedExternalDocIds) {
        if (response.proposedGoalChanges == null) {
            response.proposedGoalChanges = new ArrayList<>();
        } else {
            response.proposedGoalChanges.clear();
        }

        PlanningGoalAction goalAction = verifiedBundle.goalAction();
        if (goalAction == PlanningGoalAction.PROPOSE_ONLY || goalAction == PlanningGoalAction.REJECT) {
            if (goalAction == PlanningGoalAction.REJECT
                    && verifiedBundle.pendingMutation() != null
                    && !verifiedBundle.pendingMutation().goalIdToPause().isBlank()) {
                String cancelledId = verifiedBundle.pendingMutation().goalIdToPause();
                AriaProtocolModels.GoalChangeProposal cancelled = new AriaProtocolModels.GoalChangeProposal();
                cancelled.goalId = cancelledId;
                cancelled.title = resolveGoalTitle(verifiedBundle, cancelledId);
                cancelled.targetStatus = "rejected";
                cancelled.reason = !verifiedBundle.pendingMutation().pauseReason().isBlank()
                        ? verifiedBundle.pendingMutation().pauseReason()
                        : "player_cancelled_goal";
                cancelled.evidenceIds = new ArrayList<>(verifiedBundle.citedEvidenceIds());
                response.proposedGoalChanges.add(cancelled);
            }
            for (PlannedRouteCandidate route : verifiedBundle.proposedRoutes()) {
                AriaProtocolModels.GoalChangeProposal proposal = new AriaProtocolModels.GoalChangeProposal();
                proposal.goalId = route.routeId();
                proposal.title = route.title();
                proposal.targetStatus = "proposed";
                proposal.reason = route.dailyGameplayBenefit();
                proposal.constraints = new ArrayList<>(route.remainingDependencies());
                List<String> mergedRefs = new ArrayList<>(filterAllowed(route.supportingEvidenceIds(), allowedEvidenceIds));
                for (String extId : filterAllowed(route.externalEvidenceRefs(), allowedExternalDocIds)) {
                    if (!mergedRefs.contains(extId)) {
                        mergedRefs.add(extId);
                    }
                }
                proposal.evidenceIds = mergedRefs;
                response.proposedGoalChanges.add(proposal);
            }
        } else if (goalAction == PlanningGoalAction.PERSIST_SELECTED && verifiedBundle.persistedGoalId() != null) {
            AriaProtocolModels.GoalChangeProposal proposal = new AriaProtocolModels.GoalChangeProposal();
            proposal.goalId = verifiedBundle.persistedGoalId();
            proposal.title = resolveGoalTitle(verifiedBundle, verifiedBundle.persistedGoalId());
            proposal.targetStatus = "accepted";
            proposal.reason = "player_confirmed_selection";
            proposal.evidenceIds = new ArrayList<>(verifiedBundle.citedEvidenceIds());
            response.proposedGoalChanges.add(proposal);
        } else if (goalAction == PlanningGoalAction.PAUSE && verifiedBundle.persistedGoalId() != null) {
            AriaProtocolModels.GoalChangeProposal proposal = new AriaProtocolModels.GoalChangeProposal();
            proposal.goalId = verifiedBundle.persistedGoalId();
            proposal.title = resolveGoalTitle(verifiedBundle, verifiedBundle.persistedGoalId());
            proposal.targetStatus = "paused";
            proposal.reason = (verifiedBundle.pendingMutation() != null
                            && !verifiedBundle.pendingMutation().pauseReason().isBlank())
                    ? verifiedBundle.pendingMutation().pauseReason()
                    : "player_paused_goal";
            proposal.evidenceIds = new ArrayList<>(verifiedBundle.citedEvidenceIds());
            response.proposedGoalChanges.add(proposal);
        }
    }

    private static String resolveGoalTitle(PlanningTurnBundle bundle, String goalId) {
        if (bundle.pendingMutation() != null
                && bundle.pendingMutation().goalToUpsert() != null
                && !bundle.pendingMutation().goalToUpsert().title().isBlank()) {
            return bundle.pendingMutation().goalToUpsert().title();
        }
        for (PlannedRouteCandidate route : bundle.proposedRoutes()) {
            if (Objects.equals(route.routeId(), goalId) && !route.title().isBlank()) {
                return route.title();
            }
        }
        for (PersistedGoalRecord goal : bundle.activeGoals()) {
            if ((Objects.equals(goal.goalId(), goalId) || Objects.equals(goal.routeId(), goalId))
                    && !goal.title().isBlank()) {
                return goal.title();
            }
        }
        return goalId;
    }

    private static List<String> filterAllowed(List<String> rawIds, Set<String> allowedIds) {
        if (rawIds == null || rawIds.isEmpty() || allowedIds.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String id : rawIds) {
            if (id != null && allowedIds.contains(id.trim())) {
                out.add(id.trim());
            }
        }
        return List.copyOf(out);
    }

    private static String sanitizeToken(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_.:/-]+", "_");
        return cleaned.length() <= maxLen ? cleaned : cleaned.substring(0, maxLen);
    }

    private static String sanitizeSingleLine(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(raw.length());
        boolean prevSpace = false;
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F || Character.isWhitespace(ch)) {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            out.append(ch);
            prevSpace = false;
        }
        return out.toString().trim();
    }

    static String sanitizeAndVerifyNarration(
            String raw, PlanningCompanionId activeCompanion, Collection<String> allowedObjectNames) {
        return sanitizeAndVerifyPresentationText(
                raw, activeCompanion, allowedObjectNames, MAX_NARRATION_CHARS, false);
    }

    static String sanitizeAndVerifyBubble(
            String raw, PlanningCompanionId activeCompanion, Collection<String> allowedObjectNames) {
        return sanitizeAndVerifyBubble(raw, activeCompanion, allowedObjectNames, AllowedActionType.NONE);
    }

    static String sanitizeAndVerifyBubble(
            String raw,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            AllowedActionType authorizedPendingAction) {
        return sanitizeAndVerifyPresentationText(
                raw, activeCompanion, allowedObjectNames, MAX_BUBBLE_CHARS, false, authorizedPendingAction);
    }

    static String sanitizeAndVerifyAmbientNotice(
            String raw, PlanningCompanionId activeCompanion, Collection<String> allowedObjectNames) {
        return sanitizeAndVerifyPresentationText(
                raw, activeCompanion, allowedObjectNames, AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS, false);
    }

    private static String sanitizePresentationText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String preRedacted = SecretRedactor.redact(raw);
        String strippedControls = stripFormattingAndNonWhitespaceControls(preRedacted);
        return SecretRedactor.redact(sanitizeSingleLine(strippedControls)).trim();
    }

    private static boolean hasDisallowedPresentationViolations(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            boolean allowActionAssertion) {
        return hasDisallowedPresentationViolations(
                text, activeCompanion, allowedObjectNames, allowActionAssertion, AllowedActionType.NONE);
    }

    private static boolean hasDisallowedPresentationViolations(
            String text,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            boolean allowActionAssertion,
            AllowedActionType authorizedPendingAction) {
        Collection<String> safeAllowed = allowedObjectNames == null ? List.of() : allowedObjectNames;
        List<String> violations = PresentationTextGuard.detectViolations(text, activeCompanion, safeAllowed);
        if (violations.isEmpty()) {
            return false;
        }
        boolean hasAuthorizedMovement = authorizedPendingAction == AllowedActionType.FOLLOW
                || authorizedPendingAction == AllowedActionType.STAY;
        if (!allowActionAssertion && !hasAuthorizedMovement) {
            return true;
        }
        for (String violation : violations) {
            if (!PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION.equals(violation)) {
                return true;
            }
        }
        if (allowActionAssertion) {
            return false;
        }
        return PresentationTextGuard.hasUnsupportedActionAssertion(text, authorizedPendingAction)
                || PresentationTextGuard.findDialogueTruthViolation(
                        text, activeCompanion, null, authorizedPendingAction) != null;
    }

    private static String sanitizeAndVerifyPresentationText(
            String raw,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            int maxChars,
            boolean allowActionAssertion) {
        return sanitizeAndVerifyPresentationText(
                raw, activeCompanion, allowedObjectNames, maxChars, allowActionAssertion, AllowedActionType.NONE);
    }

    private static String sanitizeAndVerifyPresentationText(
            String raw,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            int maxChars,
            boolean allowActionAssertion,
            AllowedActionType authorizedPendingAction) {
        String clean = sanitizePresentationText(raw);
        if (clean.isEmpty()
                || hasDisallowedPresentationViolations(
                        clean, activeCompanion, allowedObjectNames, allowActionAssertion, authorizedPendingAction)) {
            return null;
        }
        String truncated = truncate(clean, maxChars);
        if (truncated.isEmpty()) {
            return null;
        }
        if (!truncated.equals(clean)
                && hasDisallowedPresentationViolations(
                        truncated,
                        activeCompanion,
                        allowedObjectNames,
                        allowActionAssertion,
                        authorizedPendingAction)) {
            return null;
        }
        return truncated;
    }

    private static String verifyNarration(
            String rawNarration,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames,
            PlanningTurnBundle authoritative,
            boolean allAiRoutesRejectedFallback,
            List<RouteAdmissionResult> rejectedProposalResults) {
        String clean = sanitizePresentationText(rawNarration);
        if (clean.isEmpty()
                || hasDisallowedPresentationViolations(clean, activeCompanion, allowedObjectNames, false)) {
            return null;
        }
        if (allAiRoutesRejectedFallback
                && dialogueLeaksRejectedSafetyContent(clean, authoritative, rejectedProposalResults)) {
            return null;
        }
        String truncated = truncate(clean, MAX_NARRATION_CHARS);
        if (truncated.isEmpty()) {
            return null;
        }
        if (!truncated.equals(clean)
                && hasDisallowedPresentationViolations(truncated, activeCompanion, allowedObjectNames, false)) {
            return null;
        }
        return truncated;
    }

    static String stripFormattingAndNonWhitespaceControls(String raw) {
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
            if (Character.isISOControl(ch) && ch != '\n' && ch != '\r' && ch != '\t') {
                continue;
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || maxLen <= 0) {
            return "";
        }
        if (text.length() <= maxLen) {
            int end = text.length();
            while (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            return end == text.length() ? text : text.substring(0, end).trim();
        }
        int cut = maxLen - 1;
        while (cut > 0 && Character.isHighSurrogate(text.charAt(cut - 1))) {
            cut--;
        }
        return text.substring(0, cut) + "…";
    }
}
