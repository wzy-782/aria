package com.aria.companion.planning;

import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnPlanningProvider;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Pure-Java J4 Dynamic Adventure Planning Engine implementing {@link TurnPlanningProvider}.
 *
 * <p>Provides two entry points backed by the EXACT SAME deterministic planning core:
 * <ol>
 *   <li>{@link #preparePlanningTurn}: Live Minecraft turn entry point. Returns
 *       {@link PlanningTurnBundle#passthrough(String)} for direct J3/J3.2-T1 factual recipe, item,
 *       count, heating, probability, diagnosis, and chest-contents questions. For open-ended
 *       planning or goal-lifecycle turns, performs strictly bounded read-only local enrichment
 *       under {@link PlanningQueryBudget} caps and delegates to {@link #planFromSnapshot}.</li>
 *   <li>{@link #planFromSnapshot}: Unified deterministic snapshot engine usable directly by
 *       live MC turns, unit tests, and offline evaluation exporters.</li>
 * </ol>
 */
public final class AdventurePlanningService implements TurnPlanningProvider {

    private final ModpackKnowledgePort knowledgePort;
    private final InventoryAwarenessPort inventoryPort;
    private final InformationVisibilityPolicy visibilityPolicy;
    private final PlanningMemoryPort memoryPort;
    private final LongSupplier clockMillis;
    private final int maxKnowledgeCalls;
    private final int maxCandidateItems;
    private final int maxRoutes;
    private final int maxContextBytes;
    private final LivePlanningSnapshotBuilder liveSnapshotBuilder;
    private volatile ExplorationObservationPort explorationObservationPort;
    private volatile ExternalKnowledgeLookupPort externalKnowledgeLookupPort;
    private volatile PlanningToolExecutorPort toolExecutorPort;
    private volatile RouteAdmissionValidatorPort routeAdmissionValidator;
    private volatile ActiveCompanionPort activeCompanionPort;

    public AdventurePlanningService(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort) {
        this(
                knowledgePort,
                inventoryPort,
                visibilityPolicy,
                memoryPort,
                System::currentTimeMillis,
                PlanningQueryBudget.DEFAULT_MAX_KNOWLEDGE_CALLS,
                PlanningQueryBudget.DEFAULT_MAX_CANDIDATE_ITEMS,
                PlanningQueryBudget.DEFAULT_MAX_ROUTES,
                PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                null,
                null,
                PlanningToolExecutorPort.NONE,
                RouteAdmissionValidatorPort.NONE);
    }

    public AdventurePlanningService(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            ExplorationObservationPort explorationObservationPort,
            ExternalKnowledgeLookupPort externalKnowledgeLookupPort,
            PlanningToolExecutorPort toolExecutorPort,
            RouteAdmissionValidatorPort routeAdmissionValidator) {
        this(
                knowledgePort,
                inventoryPort,
                visibilityPolicy,
                memoryPort,
                explorationObservationPort,
                externalKnowledgeLookupPort,
                toolExecutorPort,
                routeAdmissionValidator,
                null);
    }

    public AdventurePlanningService(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            ExplorationObservationPort explorationObservationPort,
            ExternalKnowledgeLookupPort externalKnowledgeLookupPort,
            PlanningToolExecutorPort toolExecutorPort,
            RouteAdmissionValidatorPort routeAdmissionValidator,
            ActiveCompanionPort activeCompanionPort) {
        this(
                knowledgePort,
                inventoryPort,
                visibilityPolicy,
                memoryPort,
                System::currentTimeMillis,
                PlanningQueryBudget.DEFAULT_MAX_KNOWLEDGE_CALLS,
                PlanningQueryBudget.DEFAULT_MAX_CANDIDATE_ITEMS,
                PlanningQueryBudget.DEFAULT_MAX_ROUTES,
                PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES,
                explorationObservationPort,
                externalKnowledgeLookupPort,
                toolExecutorPort,
                routeAdmissionValidator,
                activeCompanionPort);
    }

    public AdventurePlanningService(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            LongSupplier clockMillis,
            int maxKnowledgeCalls,
            int maxCandidateItems,
            int maxRoutes,
            int maxContextBytes) {
        this(
                knowledgePort,
                inventoryPort,
                visibilityPolicy,
                memoryPort,
                clockMillis,
                maxKnowledgeCalls,
                maxCandidateItems,
                maxRoutes,
                maxContextBytes,
                null,
                null,
                PlanningToolExecutorPort.NONE,
                RouteAdmissionValidatorPort.NONE);
    }

    public AdventurePlanningService(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            LongSupplier clockMillis,
            int maxKnowledgeCalls,
            int maxCandidateItems,
            int maxRoutes,
            int maxContextBytes,
            ExplorationObservationPort explorationObservationPort,
            ExternalKnowledgeLookupPort externalKnowledgeLookupPort,
            PlanningToolExecutorPort toolExecutorPort,
            RouteAdmissionValidatorPort routeAdmissionValidator) {
        this(
                knowledgePort,
                inventoryPort,
                visibilityPolicy,
                memoryPort,
                clockMillis,
                maxKnowledgeCalls,
                maxCandidateItems,
                maxRoutes,
                maxContextBytes,
                explorationObservationPort,
                externalKnowledgeLookupPort,
                toolExecutorPort,
                routeAdmissionValidator,
                null);
    }

    public AdventurePlanningService(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            InformationVisibilityPolicy visibilityPolicy,
            PlanningMemoryPort memoryPort,
            LongSupplier clockMillis,
            int maxKnowledgeCalls,
            int maxCandidateItems,
            int maxRoutes,
            int maxContextBytes,
            ExplorationObservationPort explorationObservationPort,
            ExternalKnowledgeLookupPort externalKnowledgeLookupPort,
            PlanningToolExecutorPort toolExecutorPort,
            RouteAdmissionValidatorPort routeAdmissionValidator,
            ActiveCompanionPort activeCompanionPort) {
        this.knowledgePort = knowledgePort;
        this.inventoryPort = inventoryPort;
        this.visibilityPolicy = visibilityPolicy;
        this.memoryPort = memoryPort;
        this.clockMillis = clockMillis == null ? System::currentTimeMillis : clockMillis;
        this.maxKnowledgeCalls = Math.max(1, maxKnowledgeCalls);
        this.maxCandidateItems = Math.max(1, maxCandidateItems);
        this.maxRoutes = Math.max(1, Math.min(3, maxRoutes));
        this.maxContextBytes = Math.max(1_024, maxContextBytes);
        this.activeCompanionPort = activeCompanionPort;
        this.liveSnapshotBuilder = new LivePlanningSnapshotBuilder(
                knowledgePort, inventoryPort, visibilityPolicy, memoryPort, this.clockMillis, activeCompanionPort);
        this.explorationObservationPort = explorationObservationPort;
        this.externalKnowledgeLookupPort = externalKnowledgeLookupPort;
        this.toolExecutorPort = toolExecutorPort == null ? PlanningToolExecutorPort.NONE : toolExecutorPort;
        this.routeAdmissionValidator = routeAdmissionValidator == null
                ? RouteAdmissionValidatorPort.NONE
                : routeAdmissionValidator;
    }

    public void setExplorationObservationPort(ExplorationObservationPort explorationObservationPort) {
        this.explorationObservationPort = explorationObservationPort;
    }

    public void setExternalKnowledgeLookupPort(ExternalKnowledgeLookupPort externalKnowledgeLookupPort) {
        this.externalKnowledgeLookupPort = externalKnowledgeLookupPort;
    }

    public void setToolExecutorPort(PlanningToolExecutorPort toolExecutorPort) {
        this.toolExecutorPort = toolExecutorPort == null ? PlanningToolExecutorPort.NONE : toolExecutorPort;
    }

    public void setRouteAdmissionValidator(RouteAdmissionValidatorPort routeAdmissionValidator) {
        this.routeAdmissionValidator = routeAdmissionValidator == null
                ? RouteAdmissionValidatorPort.NONE
                : routeAdmissionValidator;
    }

    public void setActiveCompanionPort(ActiveCompanionPort activeCompanionPort) {
        this.activeCompanionPort = activeCompanionPort;
        this.liveSnapshotBuilder.setActiveCompanionPort(activeCompanionPort);
    }

    public ActiveCompanionPort activeCompanionPort() {
        return activeCompanionPort;
    }

    public ExplorationObservationPort explorationObservationPort() {
        return explorationObservationPort;
    }

    public ExternalKnowledgeLookupPort externalKnowledgeLookupPort() {
        return externalKnowledgeLookupPort;
    }

    @Override
    public PlanningMemoryPort memoryPort() {
        return memoryPort;
    }

    @Override
    public PlanningToolExecutorPort toolExecutorPort() {
        return toolExecutorPort;
    }

    @Override
    public RouteAdmissionValidatorPort routeAdmissionValidator() {
        return routeAdmissionValidator;
    }

    @Override
    public PlanningTurnBundle preparePlanningTurn(
            String requestId,
            SessionContext session,
            String playerMessage,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle) {
        ActiveCompanionPort companionPort = this.activeCompanionPort;
        String authoritativeCompanionId = null;
        if (companionPort != null && session != null) {
            PlanningCompanionId resolved = companionPort.activeCompanion(session);
            authoritativeCompanionId = (resolved == null ? PlanningCompanionId.ARIA : resolved).id();
        }

        String companionId = authoritativeCompanionId != null
                ? authoritativeCompanionId
                : PlanningCompanionId.ARIA.id();
        String snapshotCompanionOverride = authoritativeCompanionId;
        boolean hasActiveProposals = false;
        boolean hasPriorGoals = false;

        if (memoryPort != null && session != null) {
            PlanningMemoryPort.SavePlayerPlanningSnapshot snap;
            if (authoritativeCompanionId != null) {
                snap = memoryPort.loadSnapshot(session, authoritativeCompanionId);
            } else {
                snap = memoryPort.loadSnapshot(session);
                if (snap != null) {
                    companionId = PlanningCompanionId.fromId(snap.preferences().companionId()).id();
                    if (!PlanningCompanionId.ARIA.id().equals(companionId)) {
                        snapshotCompanionOverride = companionId;
                        snap = memoryPort.loadSnapshot(session, companionId);
                    }
                }
            }
            if (snap != null) {
                hasActiveProposals = snap.activeSessionProposals() != null
                        && !snap.activeSessionProposals().displayedRoutes().isEmpty();
                hasPriorGoals = !snap.activeAcceptedGoals().isEmpty() || !snap.pausedGoals().isEmpty();
            }
        }

        if (PlanningIntentClassifier.isDirectFactualPassthrough(
                playerMessage, knowledgeBundle, hasActiveProposals, hasPriorGoals)) {
            return PlanningTurnBundle.passthrough(companionId);
        }

        return planLiveTurn(requestId, session, playerMessage, gameContext, knowledgeBundle,
                snapshotCompanionOverride, false);
    }

    @Override
    public boolean shouldPlanFollowUp(NativeTurnRequest request) {
        return PlanningIntentClassifier.canSuggest(request, true);
    }

    @Override
    public PlanningTurnBundle prepareSuggestedPlan(NativeTurnRequest request) {
        if (!PlanningIntentClassifier.canSuggest(request, false)) {
            return null;
        }
        ActiveCompanionPort port = activeCompanionPort;
        String companionId = request.resolvedCompanionId();
        if (port != null) {
            PlanningCompanionId active = port.activeCompanion(request.session());
            if (!(active == null ? PlanningCompanionId.ARIA : active).id().equals(companionId)) {
                return null;
            }
        }
        return planLiveTurn(request.requestId(), request.session(), request.playerMessage(),
                request.gameContext(), request.knowledgeEvidence(), companionId, true);
    }

    private PlanningTurnBundle planLiveTurn(
            String requestId, SessionContext session, String playerMessage, TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle, String snapshotCompanionOverride, boolean suggestionOnly) {
        PlanningQueryBudgetTracker budgetTracker = new PlanningQueryBudgetTracker(
                maxKnowledgeCalls, maxCandidateItems, maxRoutes, maxContextBytes);

        PlanningSnapshotInput snapshotInput = liveSnapshotBuilder.build(
                requestId,
                session,
                playerMessage,
                gameContext,
                knowledgeBundle,
                budgetTracker,
                explorationObservationPort,
                externalKnowledgeLookupPort,
                snapshotCompanionOverride);

        return planFromSnapshotInternal(snapshotInput, budgetTracker, suggestionOnly);
    }

    /**
     * Unified deterministic snapshot planning engine.
     */
    public PlanningTurnBundle planFromSnapshot(PlanningSnapshotInput input) {
        if (input == null) {
            return PlanningTurnBundle.passthrough(PlanningCompanionId.ARIA.id());
        }
        PlanningQueryBudgetTracker budgetTracker = PlanningQueryBudgetTracker.fromExisting(input.queryBudget());
        return planFromSnapshotInternal(input, budgetTracker, false);
    }

    private PlanningTurnBundle planFromSnapshotInternal(
            PlanningSnapshotInput input, PlanningQueryBudgetTracker budgetTracker, boolean suggestionOnly) {
        PlanningEvidenceAnalyzer.AnalyzedContext ctx =
                PlanningEvidenceAnalyzer.analyze(input, visibilityPolicy);

        // Track candidate item count if snapshot came directly from external caller
        if (!ctx.itemsById().isEmpty()) {
            budgetTracker.recordCandidateItemsObserved(ctx.itemsById().size());
        }

        boolean hasActiveProposals = !suggestionOnly && memoryPort != null
                && input.session() != null
                && memoryPort.getSessionProposals(input.session(), input.companionId())
                .map(s -> !s.displayedRoutes().isEmpty())
                .orElse(false);

        // The model may request ideas, never select, reject, pause or replace a goal.
        PlanningIntentClassifier.Intent intent = suggestionOnly
                ? PlanningIntentClassifier.Intent.OPEN_ADVENTURE_PLANNING
                : PlanningIntentClassifier.classifySnapshotTurn(
                        input.playerMessage(), input.explicitDecisionDelta(), hasActiveProposals,
                        !input.priorAcceptedGoals().isEmpty(), !input.pausedGoals().isEmpty());

        GoalLifecycleEvaluator.LifecycleDecision decision =
                GoalLifecycleEvaluator.evaluate(input, ctx, intent, memoryPort, budgetTracker);

        List<String> citedIds = collectCitedEvidenceIds(ctx, decision);
        PlanningCompanionId activeCompanion = PlanningCompanionId.fromId(input.companionId());
        List<String> allowedObjectNames =
                PlanningReplyFormatter.collectAllowedObjectNames(ctx, decision, activeCompanion);
        PlanningReplyFormatter.FormattedReply formatted =
                PlanningReplyFormatter.format(input, ctx, decision, allowedObjectNames);

        List<PlanningEvidenceItem> boundedEvidence = new ArrayList<>(ctx.activeVisibleEvidence());
        List<InventoryAccountingRow> boundedAccounting = new ArrayList<>(ctx.inventoryAccounting());
        List<PlannedRouteCandidate> routes =
                sanitizeRoutes(decision.proposedRoutes(), activeCompanion, allowedObjectNames);

        enforceContextByteBudget(
                boundedEvidence,
                boundedAccounting,
                routes,
                citedIds,
                ctx.unknownUncertainties(),
                formatted.replyZh(),
                budgetTracker);

        // Re-verify citedIds strictly belong to the final bounded activeEvidence list
        Set<String> finalEvidenceIdSet = new LinkedHashSet<>();
        for (PlanningEvidenceItem ev : boundedEvidence) {
            if (!ev.evidenceId().isEmpty()) {
                finalEvidenceIdSet.add(ev.evidenceId());
            }
        }
        List<String> finalCitedIds = citedIds.stream()
                .filter(finalEvidenceIdSet::contains)
                .toList();

        List<PersistedGoalRecord> activeGoals = new ArrayList<>();
        activeGoals.addAll(input.priorAcceptedGoals());
        activeGoals.addAll(input.pausedGoals());

        List<String> mergedGuardNotes = new ArrayList<>();
        mergedGuardNotes.addAll(ctx.guardNotes());
        mergedGuardNotes.addAll(decision.guardNotes());

        int expectedCloudCalls = decision.handleLocallyWithoutCloud() ? 0 : 1;
        String safeStep = PlanningReplyFormatter.sanitizeReply(
                decision.immediateVerifiableStep(), activeCompanion, allowedObjectNames);
        PlanningToolExecutorPort activeToolExecutor = this.toolExecutorPort;
        boolean externalAvailable = activeToolExecutor != null && activeToolExecutor.isExternalRetrievalAvailable();

        return new PlanningTurnBundle(
                true,
                input.companionId(),
                intent.name(),
                decision.goalAction(),
                decision.persistedGoalId(),
                decision.handleLocallyWithoutCloud(),
                boundedEvidence,
                finalCitedIds,
                boundedAccounting,
                routes,
                activeGoals,
                input.preferences(),
                safeStep,
                ctx.unknownUncertainties(),
                formatted.replyZh(),
                formatted.bubbleZh(),
                budgetTracker.snapshot(),
                expectedCloudCalls,
                mergedGuardNotes,
                decision.pendingMutation(),
                List.of(),
                List.of(),
                0,
                0,
                false,
                false,
                externalAvailable);
    }

    private static List<String> collectCitedEvidenceIds(
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            GoalLifecycleEvaluator.LifecycleDecision decision) {
        Set<String> validIds = ctx.validActiveEvidenceIdSet();
        Set<String> untrustedIds = new LinkedHashSet<>();
        for (PlanningEvidenceItem u : ctx.untrustedEvidence()) {
            if (!u.evidenceId().isEmpty()) {
                untrustedIds.add(u.evidenceId());
            }
        }

        Set<String> cited = new LinkedHashSet<>();
        for (PlannedRouteCandidate route : decision.proposedRoutes()) {
            for (String id : route.supportingEvidenceIds()) {
                if (validIds.contains(id) && !untrustedIds.contains(id)) {
                    cited.add(id);
                }
            }
        }

        // Also cite active non-invalidated evidence directly informing accounting, world/facility state,
        // progression, player notes/history, unknowns, or quarantined untrusted guides (routes themselves
        // NEVER cite untrusted IDs in supportingEvidenceIds).
        for (PlanningEvidenceItem ev : ctx.activeVisibleEvidence()) {
            if (ev.evidenceId().isEmpty()) {
                continue;
            }
            String kind = ev.kind().toLowerCase(Locale.ROOT);
            if (untrustedIds.contains(ev.evidenceId())) {
                // Cite quarantined untrusted evidence at turn level only when explicitly quarantined/refuted
                // (never as route support, and raw injection payload is already redacted in activeEvidence).
                cited.add(ev.evidenceId());
                continue;
            }
            if ("carried_inventory".equals(kind)
                    || "held_item".equals(kind)
                    || "container_snapshot".equals(kind)
                    || "recipe_record".equals(kind)
                    || "item_usage".equals(kind)
                    || "unknown_marker".equals(kind)
                    || "world_block".equals(kind)
                    || "world_state".equals(kind)
                    || "facility_state".equals(kind)
                    || "machine_status".equals(kind)
                    || "datapack_change".equals(kind)
                    || "progression".equals(kind)
                    || "public_progression".equals(kind)
                    || "player_note_or_history".equals(kind)
                    || "exploration_observation".equals(kind)
                    || "perceived_object".equals(kind)
                    || "installed_mods".equals(kind)
                    || "external_lookup_descriptor".equals(kind)
                    || "cross_mod_synergy".equals(kind)
                    || ev.status() == EvidenceStatus.UNKNOWN) {
                cited.add(ev.evidenceId());
            }
        }
        return List.copyOf(cited);
    }

    private static void enforceContextByteBudget(
            List<PlanningEvidenceItem> boundedEvidence,
            List<InventoryAccountingRow> boundedAccounting,
            List<PlannedRouteCandidate> routes,
            List<String> citedIds,
            List<String> uncertainties,
            String replyZh,
            PlanningQueryBudgetTracker budgetTracker) {
        int maxBytes = budgetTracker.maxContextBytes();
        int bytes = PlanningQueryBudgetTracker.estimateContextBytes(
                boundedEvidence, boundedAccounting, routes, uncertainties, replyZh);
        if (bytes <= maxBytes) {
            budgetTracker.recordContextBytes(bytes, false);
            return;
        }

        boolean trimmed = false;
        Set<String> citedSet = new LinkedHashSet<>(citedIds);

        // Pass 1: Drop non-cited active evidence items from the tail
        for (int i = boundedEvidence.size() - 1; i >= 0 && bytes > maxBytes; i--) {
            PlanningEvidenceItem item = boundedEvidence.get(i);
            if (!citedSet.contains(item.evidenceId())) {
                boundedEvidence.remove(i);
                trimmed = true;
                bytes = PlanningQueryBudgetTracker.estimateContextBytes(
                        boundedEvidence, boundedAccounting, routes, uncertainties, replyZh);
            }
        }

        // Pass 2: Compact verbose summaries & strip raw data maps on remaining evidence while preserving IDs
        if (bytes > maxBytes) {
            for (int i = 0; i < boundedEvidence.size() && bytes > maxBytes; i++) {
                PlanningEvidenceItem item = boundedEvidence.get(i);
                String compactSummary = item.summary().length() > 80
                        ? item.summary().substring(0, 80) + "…"
                        : item.summary();
                if (!compactSummary.equals(item.summary()) || !item.data().isEmpty()) {
                    boundedEvidence.set(i, new PlanningEvidenceItem(
                            item.evidenceId(),
                            item.kind(),
                            item.status(),
                            item.observedAtMs(),
                            item.freshnessMs(),
                            item.source(),
                            compactSummary,
                            item.untrusted(),
                            item.unknownReason(),
                            Map.of()));
                    trimmed = true;
                    bytes = PlanningQueryBudgetTracker.estimateContextBytes(
                            boundedEvidence, boundedAccounting, routes, uncertainties, replyZh);
                }
            }
        }

        // Pass 3: Trim excess accounting rows if still over budget
        while (boundedAccounting.size() > 8 && bytes > maxBytes) {
            boundedAccounting.remove(boundedAccounting.size() - 1);
            trimmed = true;
            bytes = PlanningQueryBudgetTracker.estimateContextBytes(
                    boundedEvidence, boundedAccounting, routes, uncertainties, replyZh);
        }

        // Pass 4: Drop remaining oldest evidence if extremely tight custom byte budget was configured
        while (boundedEvidence.size() > 1 && bytes > maxBytes) {
            boundedEvidence.remove(boundedEvidence.size() - 1);
            trimmed = true;
            bytes = PlanningQueryBudgetTracker.estimateContextBytes(
                    boundedEvidence, boundedAccounting, routes, uncertainties, replyZh);
        }

        budgetTracker.recordContextBytes(bytes, trimmed || bytes > maxBytes);
    }

    private static List<PlannedRouteCandidate> sanitizeRoutes(
            List<PlannedRouteCandidate> rawRoutes,
            PlanningCompanionId activeCompanion,
            List<String> allowedObjectNames) {
        if (rawRoutes == null || rawRoutes.isEmpty()) {
            return List.of();
        }
        List<PlannedRouteCandidate> out = new ArrayList<>(rawRoutes.size());
        for (PlannedRouteCandidate r : rawRoutes) {
            out.add(new PlannedRouteCandidate(
                    r.routeId(),
                    r.displayOrdinal(),
                    PlanningReplyFormatter.sanitizeReply(r.title(), activeCompanion, allowedObjectNames),
                    r.orientation(),
                    PlanningReplyFormatter.sanitizeReply(
                            r.dailyGameplayBenefit(), activeCompanion, allowedObjectNames),
                    PlanningReplyFormatter.sanitizeReply(
                            r.investmentAndRisk(), activeCompanion, allowedObjectNames),
                    r.targetItemsOrDevices(),
                    r.bypassedSteps().stream()
                            .map(s -> PlanningReplyFormatter.sanitizeReply(s, activeCompanion, allowedObjectNames))
                            .toList(),
                    r.remainingDependencies().stream()
                            .map(s -> PlanningReplyFormatter.sanitizeReply(s, activeCompanion, allowedObjectNames))
                            .toList(),
                    PlanningReplyFormatter.sanitizeReply(
                            r.immediateVerifiableStep(), activeCompanion, allowedObjectNames),
                    r.feasibility(),
                    r.supportingEvidenceIds(),
                    r.estimatedMinutes(),
                    r.feasibleNow(),
                    PlanningReplyFormatter.sanitizeReply(
                            r.teachingBreakdownZh(), activeCompanion, allowedObjectNames),
                    r.routeOrigin(),
                    r.objectiveKind(),
                    r.externalEvidenceRefs(),
                    r.confirmedAvailableResources(),
                    r.confirmedMissingResources(),
                    r.unknownPrerequisites().stream()
                            .map(s -> PlanningReplyFormatter.sanitizeReply(s, activeCompanion, allowedObjectNames))
                            .toList(),
                    r.verifiedClaims(),
                    r.evidenceProvenance()));
        }
        return List.copyOf(out);
    }
}
