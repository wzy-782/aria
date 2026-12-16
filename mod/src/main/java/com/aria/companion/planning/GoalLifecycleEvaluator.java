package com.aria.companion.planning;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Deterministic goal lifecycle evaluator enforcing J4 persistence safety:
 * <ul>
 *   <li>Turn 1 / open asks ALWAYS emit {@link PlanningGoalAction#PROPOSE_ONLY} (or {@code CLARIFY_ONLY})
 *       with {@code persistedGoalId == null}.</li>
 *   <li>Explicit selection resolves strictly against active in-session proposals via {@link PlanningMemoryPort}
 *       and never silently overwrites an existing accepted goal without explicit replacement confirmation.</li>
 *   <li>Follow-up world changes (machine picked up/removed, datapack recipe modified/removed, stale chest)
 *       re-evaluate existing accepted goals ({@code 继续 / 调整 / 暂缓}) without overwriting them until confirmed.</li>
 * </ul>
 */
final class GoalLifecycleEvaluator {

    private GoalLifecycleEvaluator() {}

    static LifecycleDecision evaluate(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningIntentClassifier.Intent intent,
            PlanningMemoryPort memoryPort,
            PlanningQueryBudgetTracker budgetTracker) {
        SessionContext session = input.session();
        PlanningSnapshotInput.ExplicitDecisionDelta delta = input.explicitDecisionDelta();

        return switch (intent) {
            case SELECT_GOAL -> handleSelectGoal(input, ctx, memoryPort, delta, budgetTracker);
            case PAUSE_GOAL -> handlePauseGoal(input, ctx, delta);
            case CANCEL_GOAL -> handleCancelGoal(input, ctx, delta, budgetTracker);
            case REJECT_SUGGESTION -> handleRejectSuggestion(input, ctx, memoryPort, delta, budgetTracker);
            case ASK_CLARIFICATION -> handleClarificationOrTeaching(input, ctx, memoryPort, budgetTracker);
            case REPLAN_WITH_GOALS -> handleReplanWithGoals(input, ctx, budgetTracker);
            case OPEN_ADVENTURE_PLANNING, PASSTHROUGH -> handleOpenPlanning(input, ctx, budgetTracker);
        };
    }

    private static LifecycleDecision handleOpenPlanning(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningQueryBudgetTracker budgetTracker) {
        RouteCandidateEngine.RouteGenerationResult gen = RouteCandidateEngine.generateRoutes(
                input, ctx, input.preferences(), null, false, budgetTracker);

        if (gen.routes().isEmpty()) {
            String step = defaultClarifyStep(ctx, input.carriedStatus());
            return new LifecycleDecision(
                    PlanningGoalAction.CLARIFY_ONLY,
                    null,
                    false,
                    List.of(),
                    step,
                    null,
                    List.of(),
                    "当前可用证据不足或被未核实状态阻断，暂不直接定下目标，先补齐最小核对动作。",
                    gen.filterNotes(),
                    gen.constraints());
        }

        PendingMemoryMutation mutation = input.session() != null
                ? PendingMemoryMutation.sessionProposalsOnly(
                input.session(),
                input.requestId(),
                new SessionProposalState(
                        input.session().sessionId(),
                        input.session().saveId(),
                        input.session().playerUuid(),
                        input.requestId(),
                        input.nowMs(),
                        gen.routes()))
                : null;

        String immediateStep = gen.routes().get(0).immediateVerifiableStep();
        return new LifecycleDecision(
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                gen.routes(),
                immediateStep,
                mutation,
                List.of(),
                "",
                gen.filterNotes(),
                gen.constraints());
    }

    private static LifecycleDecision handleSelectGoal(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningMemoryPort memoryPort,
            PlanningSnapshotInput.ExplicitDecisionDelta delta,
            PlanningQueryBudgetTracker budgetTracker) {
        boolean pureLocal = PlanningIntentClassifier.isPureLocalSelectionOrPause(
                input.playerMessage(), delta, PlanningIntentClassifier.Intent.SELECT_GOAL);

        // Guard 1: Hesitant or explicitly unconfirmed selection NEVER persists
        if (PlanningIntentClassifier.isHesitantOrAmbiguousSelection(input.playerMessage())
                || (delta.hasExplicitAction()
                && PlanningSnapshotInput.ExplicitDecisionDelta.ACTION_SELECT_ROUTE.equals(delta.action())
                && !delta.explicitConfirmation())) {
            RouteCandidateEngine.RouteGenerationResult gen = RouteCandidateEngine.generateRoutes(
                    input, ctx, input.preferences(), null, false, budgetTracker);
            return new LifecycleDecision(
                    PlanningGoalAction.CLARIFY_ONLY,
                    null,
                    pureLocal && gen.routes().isEmpty(),
                    gen.routes(),
                    gen.routes().isEmpty()
                            ? "请明确告诉我你想选第几个方案，确认后我再帮你记下来。"
                            : gen.routes().get(0).immediateVerifiableStep(),
                    null,
                    List.of(),
                    "你目前还在权衡中，我先不帮你锁定目标；确认好想选第几个后告诉我即可。",
                    List.of("unconfirmed_selection_blocked"),
                    gen.constraints());
        }

        // Guard 2: Resolve strictly against active in-session proposals via PlanningMemoryPort
        PlanningMemoryPort.SelectionResolution resolution = resolveAgainstMemory(
                memoryPort, input.session(), input.playerMessage(), delta);

        if (!resolution.isMatched()) {
            String clarifyMsg = switch (resolution.status()) {
                case NO_ACTIVE_PROPOSALS -> "当前还没有待选的候选方案，所以无法按序号直接选中。先告诉我你手头想盘点什么，我先给你列出 1–3 条可选路线。";
                case OUT_OF_RANGE -> "当前展示的候选方案没有第 " + resolution.requestedOrdinal()
                        + " 个，请从刚才列出的编号里重新确认一个。";
                case AMBIGUOUS, MATCHED -> "我还不能确定你想锁定哪一个方案，请直接说明“选第一个/第二个/第三个”或路线名称，确认后我再记为当前目标。";
            };
            return new LifecycleDecision(
                    PlanningGoalAction.CLARIFY_ONLY,
                    null,
                    true,
                    List.of(),
                    "请确认当前候选方案中的具体编号（如“选第一个”或“选第二个”），或让我重新生成路线列表。",
                    null,
                    List.of(),
                    clarifyMsg,
                    List.of("selection_not_matched:" + resolution.reason()),
                    null);
        }

        PlannedRouteCandidate chosen = resolution.matchedRoute();
        String goalId = (delta != null
                && delta.explicitConfirmation()
                && delta.selectedRouteId() != null
                && !delta.selectedRouteId().isBlank())
                ? delta.selectedRouteId()
                : chosen.routeId();
        boolean hasExistingAccepted = !input.priorAcceptedGoals().isEmpty();
        boolean sameAsExisting = input.priorAcceptedGoals().stream()
                .anyMatch(g -> g.routeId().equalsIgnoreCase(chosen.routeId())
                        || g.goalId().equalsIgnoreCase(chosen.routeId())
                        || g.goalId().equalsIgnoreCase(goalId));
        boolean replaceConfirmed = !hasExistingAccepted
                || sameAsExisting
                || PlanningIntentClassifier.isExplicitGoalReplacementConfirmed(input.playerMessage(), delta);

        // Guard 3: Never silently overwrite an existing in-progress accepted goal without confirmation!
        if (hasExistingAccepted && !replaceConfirmed) {
            PersistedGoalRecord existing = input.priorAcceptedGoals().get(0);
            String clarifyMsg = "你当前已经有一个正在推进的目标「" + existing.title()
                    + "」。为了不擅自覆盖你的原目标，请明确说“换成第" + chosen.displayOrdinal()
                    + "个”或先“暂停当前目标”，确认后我再替你切换。";
            return new LifecycleDecision(
                    PlanningGoalAction.CLARIFY_ONLY,
                    null,
                    true,
                    List.of(chosen),
                    "如需切换目标，请回复“换成第" + chosen.displayOrdinal() + "个”或先回复“暂停当前目标”。",
                    null,
                    List.of(),
                    clarifyMsg,
                    List.of("active_goal_overwrite_requires_confirmation"),
                    null);
        }

        List<String> knownMaterials = collectKnownMaterialLabels(input, ctx);
        PersistedGoalRecord confirmed = new PersistedGoalRecord(
                goalId,
                chosen.routeId(),
                chosen.title(),
                PlanningGoalStatus.ACCEPTED,
                true,
                chosen.dailyGameplayBenefit(),
                chosen.supportingEvidenceIds(),
                knownMaterials,
                chosen.remainingDependencies(),
                chosen.immediateVerifiableStep(),
                "",
                input.nowMs(),
                input.nowMs());

        PendingMemoryMutation mutation = input.session() != null
                ? PendingMemoryMutation.confirmSelectedGoal(
                input.session(), input.requestId(), confirmed, replaceConfirmed)
                : null;

        String summary = "已按你的选择记下当前目标：「" + chosen.title() + "」。"
                + "日常收益：" + chosen.dailyGameplayBenefit();

        return new LifecycleDecision(
                PlanningGoalAction.PERSIST_SELECTED,
                goalId,
                pureLocal,
                List.of(chosen),
                chosen.immediateVerifiableStep(),
                mutation,
                List.of(),
                summary,
                List.of("player_confirmed_goal_selection"),
                null);
    }

    private static LifecycleDecision handlePauseGoal(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        boolean pureLocal = PlanningIntentClassifier.isPureLocalSelectionOrPause(
                input.playerMessage(), delta, PlanningIntentClassifier.Intent.PAUSE_GOAL);

        PersistedGoalRecord target = findTargetGoalToPause(input, delta);
        if (target == null) {
            return new LifecycleDecision(
                    PlanningGoalAction.CLARIFY_ONLY,
                    null,
                    true,
                    List.of(),
                    "当前没有正在进行中的已确认目标可暂停；需要的话告诉我你想重新规划什么。",
                    null,
                    List.of(),
                    "你目前还没有已锁定的进行中目标，所以无需暂停；如果想看新路线随时告诉我。",
                    List.of("no_active_goal_to_pause"),
                    null);
        }

        String pauseReason = input.playerMessage().isBlank() ? "player_requested_pause" : input.playerMessage();
        PendingMemoryMutation mutation = input.session() != null
                ? PendingMemoryMutation.pauseGoal(input.session(), input.requestId(), target.goalId(), pauseReason)
                : null;

        String msg = "已为你暂停目标「" + target.title() + "」，原进度记录会保留，不会丢失。等你什么时候想继续或改走别的路线，随时告诉我。";
        return new LifecycleDecision(
                PlanningGoalAction.PAUSE,
                target.goalId(),
                pureLocal,
                List.of(),
                "当前目标已暂缓保留；随时可以恢复原目标，或让我按你现在的包内物品重新给 1–3 条新路线。",
                mutation,
                List.of(),
                msg,
                List.of("player_requested_goal_pause"),
                null);
    }

    private static LifecycleDecision handleCancelGoal(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningSnapshotInput.ExplicitDecisionDelta delta,
            PlanningQueryBudgetTracker budgetTracker) {
        boolean pureLocal = PlanningIntentClassifier.isPureLocalSelectionOrPause(
                input.playerMessage(), delta, PlanningIntentClassifier.Intent.CANCEL_GOAL);

        PersistedGoalRecord target = findTargetGoalToCancel(input, delta);
        if (target == null) {
            return new LifecycleDecision(
                    PlanningGoalAction.CLARIFY_ONLY,
                    null,
                    true,
                    List.of(),
                    "当前没有已保存的目标需要取消；如果想重新规划方向，告诉我你手头想处理的物品即可。",
                    null,
                    List.of(),
                    "你目前没有正在推进或已保存的目标，无需取消；如果想看新路线随时告诉我。",
                    List.of("no_active_goal_to_cancel"),
                    null);
        }

        String cancelReason = input.playerMessage().isBlank()
                ? "cancelled_by_player"
                : input.playerMessage();
        String rejectedLabel = target.title().isBlank() ? target.goalId() : target.title();
        PlayerPreferenceProfile.RejectedSuggestionRecord rejectionRecord =
                new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        rejectedLabel,
                        cancelReason,
                        target.routeId(),
                        input.nowMs());

        List<PlannedRouteCandidate> altRoutes = List.of();
        RouteCandidateEngine.EffectiveConstraints constraints = null;
        List<String> notes = new ArrayList<>();
        if (!pureLocal) {
            List<PlayerPreferenceProfile.RejectedSuggestionRecord> updatedRejs =
                    new ArrayList<>(input.preferences().rejectedSuggestions());
            updatedRejs.add(rejectionRecord);
            PlayerPreferenceProfile effectivePrefs = new PlayerPreferenceProfile(
                    input.companionId(),
                    input.preferences().timeLimitMinutes(),
                    input.preferences().statedPreferences(),
                    updatedRejs,
                    input.preferences().familiarity(),
                    PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
            RouteCandidateEngine.RouteGenerationResult gen = RouteCandidateEngine.generateRoutes(
                    input, ctx, effectivePrefs, target.routeId(), false, budgetTracker);
            altRoutes = gen.routes();
            constraints = gen.constraints();
            notes.addAll(gen.filterNotes());
        }

        SessionProposalState nextProposals = (input.session() != null && !altRoutes.isEmpty())
                ? new SessionProposalState(
                        input.session().sessionId(),
                        input.session().saveId(),
                        input.session().playerUuid(),
                        input.requestId(),
                        input.nowMs(),
                        altRoutes)
                : null;

        PendingMemoryMutation mutation = input.session() != null
                ? new PendingMemoryMutation(
                        input.session().sessionId(),
                        input.session().saveId(),
                        input.session().playerUuid(),
                        input.requestId(),
                        true,
                        nextProposals,
                        PlanningGoalAction.REJECT,
                        null,
                        false,
                        target.goalId(),
                        cancelReason,
                        rejectionRecord,
                        null,
                        true)
                : null;

        notes.add("player_cancelled_goal:" + target.goalId());
        String step = altRoutes.isEmpty()
                ? "原目标已取消并清除待选列表；等你准备好新方向时，随时问我“现在能干嘛”即可重新规划。"
                : altRoutes.get(0).immediateVerifiableStep();
        String msg = "已为你取消目标「" + rejectedLabel + "」，该目标不会再自动恢复或继续推进。"
                + (altRoutes.isEmpty()
                        ? "等你什么时候想重新挑一条路线，随时告诉我。"
                        : "下面是已避开原目标后的替代路线供你参考：");

        return new LifecycleDecision(
                PlanningGoalAction.REJECT,
                null,
                pureLocal,
                altRoutes,
                step,
                mutation,
                List.of(),
                msg,
                List.copyOf(notes),
                constraints);
    }

    private static LifecycleDecision handleRejectSuggestion(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningMemoryPort memoryPort,
            PlanningSnapshotInput.ExplicitDecisionDelta delta,
            PlanningQueryBudgetTracker budgetTracker) {
        String rejectedLabel = resolveRejectedLabel(input, memoryPort, delta);
        String rejectedRouteId = resolveRejectedRouteId(input, memoryPort, delta);

        PlayerPreferenceProfile.RejectedSuggestionRecord rejectionRecord =
                new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        rejectedLabel,
                        input.playerMessage().isBlank() ? "player_rejected" : input.playerMessage(),
                        rejectedRouteId,
                        input.nowMs());

        List<PlayerPreferenceProfile.RejectedSuggestionRecord> updatedRejs =
                new ArrayList<>(input.preferences().rejectedSuggestions());
        updatedRejs.add(rejectionRecord);

        List<String> updatedStated = new ArrayList<>(input.preferences().statedPreferences());
        if (PlanningIntentClassifier.expressesAntiFactoryPreference(input.playerMessage())
                || PlanningIntentClassifier.expressesAntiFactoryPreference(rejectedLabel)) {
            updatedStated.add("不想建厂或搭建复杂工业产线");
        }

        PlayerPreferenceProfile effectivePrefs = new PlayerPreferenceProfile(
                input.companionId(),
                input.preferences().timeLimitMinutes(),
                updatedStated,
                updatedRejs,
                input.preferences().familiarity(),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);

        RouteCandidateEngine.RouteGenerationResult gen = RouteCandidateEngine.generateRoutes(
                input, ctx, effectivePrefs, rejectedLabel, false, budgetTracker);

        SessionProposalState nextProposals = (input.session() != null && !gen.routes().isEmpty())
                ? new SessionProposalState(
                input.session().sessionId(),
                input.session().saveId(),
                input.session().playerUuid(),
                input.requestId(),
                input.nowMs(),
                gen.routes())
                : null;

        PendingMemoryMutation mutation = input.session() != null
                ? PendingMemoryMutation.recordRejectionAndProposals(
                input.session(), input.requestId(), rejectionRecord, nextProposals)
                : null;

        String step = gen.routes().isEmpty()
                ? "已记下你不做「" + rejectedLabel + "」的偏好；告诉我你更想偏重装备、补给还是探索，我再按新方向推荐。"
                : gen.routes().get(0).immediateVerifiableStep();

        String msg = "明白，已排除「" + rejectedLabel + "」，后面不再强推这类方向。"
                + (gen.routes().isEmpty()
                ? "当前包里暂时没有其他已核实路线，你可以先开箱核对或告诉我更偏向探索还是补给。"
                : "我已按你的偏好换成下面这些更贴合的替代路线：");

        List<String> notes = new ArrayList<>(gen.filterNotes());
        notes.add("recorded_player_rejection:" + rejectedLabel);

        return new LifecycleDecision(
                PlanningGoalAction.REJECT,
                null,
                false,
                gen.routes(),
                step,
                mutation,
                List.of(),
                msg,
                List.copyOf(notes),
                gen.constraints());
    }

    private static LifecycleDecision handleClarificationOrTeaching(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningMemoryPort memoryPort,
            PlanningQueryBudgetTracker budgetTracker) {
        RouteCandidateEngine.RouteGenerationResult gen = RouteCandidateEngine.generateRoutes(
                input, ctx, input.preferences(), null, true, budgetTracker);

        List<PlannedRouteCandidate> routesToExplain = new ArrayList<>(gen.routes());
        // If no fresh routes from snapshot, check active session proposals and enrich them with plain teaching
        if (routesToExplain.isEmpty() && memoryPort != null && input.session() != null) {
            Optional<SessionProposalState> existing = memoryPort.getSessionProposals(input.session());
            if (existing.isPresent()) {
                for (PlannedRouteCandidate r : existing.get().displayedRoutes()) {
                    String breakdown = r.teachingBreakdownZh().isEmpty()
                            ? RouteCandidateEngine.buildTeachingBreakdown(
                            "该路线列出的现有物品与待核对材料",
                            "按步骤完成「" + r.title() + "」，每一步都只需要最小必要条件",
                            r.dailyGameplayBenefit(),
                            r.remainingDependencies().isEmpty()
                                    ? "需要你亲自确认并执行第一步"
                                    : String.join("；", r.remainingDependencies()))
                            : r.teachingBreakdownZh();
                    routesToExplain.add(new PlannedRouteCandidate(
                            r.routeId(),
                            r.displayOrdinal(),
                            r.title(),
                            r.orientation(),
                            r.dailyGameplayBenefit(),
                            r.investmentAndRisk(),
                            r.targetItemsOrDevices(),
                            r.bypassedSteps(),
                            r.remainingDependencies(),
                            r.immediateVerifiableStep(),
                            r.feasibility(),
                            r.supportingEvidenceIds(),
                            r.estimatedMinutes(),
                            r.feasibleNow(),
                            breakdown));
                }
            }
        }

        String step = routesToExplain.isEmpty()
                ? "告诉我你具体卡在哪件物品或哪一步，我会按「输入 -> 处理 -> 输出 -> 仍需人工部分」给你讲清楚。"
                : routesToExplain.get(0).immediateVerifiableStep();

        String msg = "没关系，我换成大白话按「输入 -> 处理 -> 输出 -> 仍需人工部分」帮你拆开说明（不会改动你的已保存目标）：";
        return new LifecycleDecision(
                PlanningGoalAction.CLARIFY_ONLY,
                null,
                false,
                List.copyOf(routesToExplain),
                step,
                null,
                List.of(),
                msg,
                List.of("plain_language_teaching_breakdown"),
                gen.constraints());
    }

    private static LifecycleDecision handleReplanWithGoals(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            PlanningQueryBudgetTracker budgetTracker) {
        List<GoalAssessment> assessments = evaluateExistingGoals(input, ctx);
        RouteCandidateEngine.RouteGenerationResult gen = RouteCandidateEngine.generateRoutes(
                input, ctx, input.preferences(), null, false, budgetTracker);

        PendingMemoryMutation mutation = (input.session() != null && !gen.routes().isEmpty())
                ? PendingMemoryMutation.sessionProposalsOnly(
                input.session(),
                input.requestId(),
                new SessionProposalState(
                        input.session().sessionId(),
                        input.session().saveId(),
                        input.session().playerUuid(),
                        input.requestId(),
                        input.nowMs(),
                        gen.routes()))
                : null;

        String step;
        if (!gen.routes().isEmpty()) {
            step = gen.routes().get(0).immediateVerifiableStep();
        } else if (!assessments.isEmpty()) {
            step = assessments.get(0).suggestedCheckStep();
        } else {
            step = defaultClarifyStep(ctx, input.carriedStatus());
        }

        PlanningGoalAction action = gen.routes().isEmpty()
                ? PlanningGoalAction.CLARIFY_ONLY
                : PlanningGoalAction.PROPOSE_ONLY;

        List<String> notes = new ArrayList<>(gen.filterNotes());
        notes.add("reevaluated_prior_goals_without_silent_overwrite");

        return new LifecycleDecision(
                action,
                null,
                false,
                gen.routes(),
                step,
                mutation,
                List.copyOf(assessments),
                "",
                List.copyOf(notes),
                gen.constraints());
    }

    private static List<GoalAssessment> evaluateExistingGoals(
            PlanningSnapshotInput input, PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        List<GoalAssessment> out = new ArrayList<>();
        String lowerMsg = input.playerMessage().toLowerCase(Locale.ROOT);
        Integer effectiveTime = input.preferences().timeLimitMinutes();
        Integer inlineTime = PlanningIntentClassifier.extractInlineTimeLimitMinutes(input.playerMessage());
        if (inlineTime != null) {
            effectiveTime = effectiveTime == null ? inlineTime : Math.min(effectiveTime, inlineTime);
        }

        // Check if player newly holds an industrial machine
        List<PlanningEvidenceAnalyzer.ItemInfo> newlyHeldMachines = new ArrayList<>();
        for (PlanningEvidenceAnalyzer.ItemInfo info : ctx.itemsById().values()) {
            if (RouteCandidateEngine.isIndustrialMachine(info.itemId())
                    && info.isHeldNow(input.hasOpenVerifiedContainer())) {
                newlyHeldMachines.add(info);
            }
        }

        for (PersistedGoalRecord goal : input.priorAcceptedGoals()) {
            String goalText = (goal.goalId() + " " + goal.routeId() + " " + goal.title()
                    + " " + String.join(" ", goal.gaps())).toLowerCase(Locale.ROOT);

            // 1. Removed recipe check
            boolean recipeRemoved = false;
            for (String removed : ctx.removedRecipes()) {
                if (goalText.contains(removed) || goalText.contains(stripNamespace(removed))) {
                    recipeRemoved = true;
                    break;
                }
            }
            if (recipeRemoved || PlanningIntentClassifier.containsAny(lowerMsg, "配方被删", "配方移除了", "recipe removed")) {
                out.add(new GoalAssessment(
                        goal,
                        "暂缓",
                        "原目标依赖的配方已被当前数据包移除或失效，不能再沿用旧合成步骤（先保留原记录，等你确认后再切换或暂停）。",
                        "先在本地配方中确认是否有替代路线，或回复“暂停当前目标”再选择新方案。"));
                continue;
            }

            // 2. Removed/broken machine check
            boolean machineRemoved = ctx.facilityState().anyMachineRemoved()
                    || ctx.facilityState().removedMachineIds().stream()
                    .anyMatch(m -> goalText.contains(m) || goalText.contains(stripNamespace(m)))
                    || PlanningIntentClassifier.containsAny(lowerMsg, "被拆了", "拆掉了", "机器没了", "机器丢了", "machine removed", "lost the machine");
            if (machineRemoved) {
                out.add(new GoalAssessment(
                        goal,
                        "暂缓",
                        "先前依赖的机器已被移除或丢失，原目标目前缺少核心设备，建议先暂缓并核对现有备选方案（不会擅自覆盖原目标）。",
                        "先确认是否需要补做/取回机器，或回复“暂停当前目标”切换到下方新建议。"));
                continue;
            }

            // 3. Datapack modified recipe check
            boolean recipeModified = ctx.recipes().stream()
                    .anyMatch(r -> r.datapackModified()
                            && (goalText.contains(r.recipeId()) || goalText.contains(stripNamespace(r.outputItemId()))));
            if (recipeModified || PlanningIntentClassifier.containsAny(lowerMsg, "配方改了", "数据包改了", "改版配方", "recipe changed")) {
                out.add(new GoalAssessment(
                        goal,
                        "调整",
                        "当前数据包已修改相关配方，需按最新已加载配方重新核算材料缺口，不能照搬旧清单（在您确认前保留原目标不变）。",
                        "对照更新后的配方清点随身与箱内材料，再决定继续原目标还是切换方案。"));
                continue;
            }

            // 4. Stale chest move check
            if (ctx.facilityState().hasStaleChestMoveWithoutReopen()) {
                out.add(new GoalAssessment(
                        goal,
                        "调整",
                        "材料已从箱子移出但原箱未重开重扫，不能把旧箱子快照与背包现货相加，需按实际核验数量重新判断进度（暂不覆盖原目标）。",
                        "先重新打开原箱子核对实际剩余数量，再确认是否继续推进原目标。"));
                continue;
            }

            // 5. New machine picked up check (6-state feasibility separation!)
            if (!newlyHeldMachines.isEmpty()) {
                PlanningEvidenceAnalyzer.ItemInfo m = newlyHeldMachines.get(0);
                out.add(new GoalAssessment(
                        goal,
                        "调整",
                        "你刚刚随身拿到了「" + m.displayName() + "」（已确认随身持有，但机器尚未核实已放置、未确认接通动力/电力，还不等于可直接运行）。"
                                + "当前先保留你的原目标「" + goal.title() + "」不被覆盖；你可以继续先收尾原目标，或确认后再切换到新机器筹备路线。",
                        "先确认原目标「" + goal.title() + "」的下一步，若想转向「" + m.displayName()
                                + "」，需先找工位放置并核对所需动力/电力后再确认切换。"));
                continue;
            }

            // 6. Time limit tightening check
            if (effectiveTime != null && effectiveTime <= 30
                    && PlanningIntentClassifier.containsAny(goalText, "factory", "press", "infuser", "机械", "灌注", "产线", "工业")) {
                out.add(new GoalAssessment(
                        goal,
                        "暂缓",
                        "你这次只有 " + effectiveTime + " 分钟，原目标涉及较长的机器/产线筹备，今晚不一定能收尾；先保留原目标不覆盖，建议今晚改做一条轻快路线。",
                        "若今晚想先做轻快路线，可先回复“暂停当前目标”或确认切换，否则保留原目标下次继续。"));
                continue;
            }

            // Default: continue
            out.add(new GoalAssessment(
                    goal,
                    "继续",
                    "当前未发现阻断原目标「" + goal.title() + "」的新变化，可以继续沿着既定下一步推进（原目标保持不变）。",
                    goal.nextStep().isEmpty() ? "按原目标继续核对下一步所需材料并推进。" : goal.nextStep()));
        }
        return out;
    }

    private static PlanningMemoryPort.SelectionResolution resolveAgainstMemory(
            PlanningMemoryPort memoryPort,
            SessionContext session,
            String playerMessage,
            PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        if (memoryPort == null || session == null) {
            return PlanningMemoryPort.SelectionResolution.noActiveProposals();
        }
        String explicitRouteId = delta != null ? delta.selectedRouteId() : null;
        PlanningMemoryPort.SelectionResolution res =
                memoryPort.resolvePlayerSelection(session, playerMessage, explicitRouteId);
        if (res.isMatched()) {
            return res;
        }
        // Fallback 1: if explicitRouteId was an external slug, retry resolving playerMessage ordinal/title
        if (explicitRouteId != null && !explicitRouteId.isBlank()) {
            PlanningMemoryPort.SelectionResolution byMsg =
                    memoryPort.resolvePlayerSelection(session, playerMessage, null);
            if (byMsg.isMatched()) {
                return byMsg;
            }
        }
        // Fallback 2: if explicitConfirmation==true and active proposals exist, attempt unique token match
        if (delta != null && delta.explicitConfirmation() && explicitRouteId != null && !explicitRouteId.isBlank()) {
            Optional<SessionProposalState> proposals = memoryPort.getSessionProposals(session);
            if (proposals.isPresent() && !proposals.get().displayedRoutes().isEmpty()) {
                PlannedRouteCandidate uniqueMatch = findUniqueSemanticMatch(
                        explicitRouteId, proposals.get().displayedRoutes());
                if (uniqueMatch != null) {
                    return PlanningMemoryPort.SelectionResolution.matched(uniqueMatch, uniqueMatch.displayOrdinal());
                }
            }
        }
        return res;
    }

    private static PlannedRouteCandidate findUniqueSemanticMatch(
            String slug, List<PlannedRouteCandidate> routes) {
        String[] tokens = slug.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        PlannedRouteCandidate best = null;
        int bestHits = 0;
        boolean tied = false;

        for (PlannedRouteCandidate route : routes) {
            String hay = (route.routeId() + " " + route.title() + " " + route.orientation()
                    + " " + String.join(" ", route.targetItemsOrDevices())).toLowerCase(Locale.ROOT);
            int hits = 0;
            for (String tok : tokens) {
                if (tok.length() >= 3 && !tok.equals("route") && !tok.equals("option") && hay.contains(tok)) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                best = route;
                tied = false;
            } else if (hits > 0 && hits == bestHits) {
                tied = true;
            }
        }
        return (bestHits > 0 && !tied) ? best : null;
    }

    private static PersistedGoalRecord findTargetGoalToPause(
            PlanningSnapshotInput input, PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        List<PersistedGoalRecord> accepted = input.priorAcceptedGoals();
        if (accepted.isEmpty()) {
            return null;
        }
        String pausedId = delta != null ? delta.pausedGoalId() : null;
        if (pausedId != null && !pausedId.isBlank()) {
            for (PersistedGoalRecord g : accepted) {
                if (g.goalId().equalsIgnoreCase(pausedId) || g.routeId().equalsIgnoreCase(pausedId)) {
                    return g;
                }
            }
        }
        if (accepted.size() == 1) {
            return accepted.get(0);
        }
        String lower = input.playerMessage().toLowerCase(Locale.ROOT);
        for (PersistedGoalRecord g : accepted) {
            if (!g.title().isEmpty() && lower.contains(g.title().toLowerCase(Locale.ROOT))) {
                return g;
            }
        }
        return accepted.get(0);
    }

    private static PersistedGoalRecord findTargetGoalToCancel(
            PlanningSnapshotInput input, PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        PersistedGoalRecord active = findTargetGoalToPause(input, delta);
        if (active != null) {
            return active;
        }
        List<PersistedGoalRecord> paused = input.pausedGoals();
        if (paused.isEmpty()) {
            return null;
        }
        String pausedId = delta != null ? delta.pausedGoalId() : null;
        if (pausedId != null && !pausedId.isBlank()) {
            for (PersistedGoalRecord g : paused) {
                if (g.goalId().equalsIgnoreCase(pausedId) || g.routeId().equalsIgnoreCase(pausedId)) {
                    return g;
                }
            }
        }
        String lower = input.playerMessage().toLowerCase(Locale.ROOT);
        for (PersistedGoalRecord g : paused) {
            if (!g.title().isEmpty() && lower.contains(g.title().toLowerCase(Locale.ROOT))) {
                return g;
            }
        }
        return paused.get(0);
    }

    private static String resolveRejectedLabel(
            PlanningSnapshotInput input,
            PlanningMemoryPort memoryPort,
            PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        if (delta != null && delta.rejectedSuggestion() != null && !delta.rejectedSuggestion().isBlank()) {
            return delta.rejectedSuggestion();
        }
        String lower = input.playerMessage().toLowerCase(Locale.ROOT);
        if (PlanningIntentClassifier.expressesAntiFactoryPreference(lower)) {
            return "建厂/工业产线路线";
        }
        if (memoryPort != null && input.session() != null) {
            Optional<SessionProposalState> proposals = memoryPort.getSessionProposals(input.session());
            if (proposals.isPresent() && !proposals.get().displayedRoutes().isEmpty()) {
                for (PlannedRouteCandidate r : proposals.get().displayedRoutes()) {
                    if (lower.contains(r.title().toLowerCase(Locale.ROOT))
                            || lower.contains("第" + r.displayOrdinal())) {
                        return r.title();
                    }
                }
            }
        }
        return "先前建议的路线";
    }

    private static String resolveRejectedRouteId(
            PlanningSnapshotInput input,
            PlanningMemoryPort memoryPort,
            PlanningSnapshotInput.ExplicitDecisionDelta delta) {
        if (delta != null && delta.selectedRouteId() != null) {
            return delta.selectedRouteId();
        }
        if (memoryPort != null && input.session() != null) {
            Optional<SessionProposalState> proposals = memoryPort.getSessionProposals(input.session());
            if (proposals.isPresent()) {
                String lower = input.playerMessage().toLowerCase(Locale.ROOT);
                for (PlannedRouteCandidate r : proposals.get().displayedRoutes()) {
                    if (lower.contains("第" + r.displayOrdinal())
                            || ("industry".equals(r.orientation())
                            && PlanningIntentClassifier.expressesAntiFactoryPreference(lower))) {
                        return r.routeId();
                    }
                }
            }
        }
        return "";
    }

    private static List<String> collectKnownMaterialLabels(
            PlanningSnapshotInput input, PlanningEvidenceAnalyzer.AnalyzedContext ctx) {
        Set<String> labels = new LinkedHashSet<>();
        for (PlanningEvidenceAnalyzer.ItemInfo info : ctx.itemsById().values()) {
            int now = info.confirmedNowOrZero(input.hasOpenVerifiedContainer());
            if (now > 0) {
                labels.add(info.displayName() + " x" + now);
                if (labels.size() >= 8) {
                    break;
                }
            }
        }
        return List.copyOf(labels);
    }

    private static String defaultClarifyStep(
            PlanningEvidenceAnalyzer.AnalyzedContext ctx, EvidenceStatus carriedStatus) {
        if (carriedStatus != EvidenceStatus.VERIFIED_CURRENT) {
            return "请先确认当前随身背包物品，或打开你存放战利品的箱子后再让我规划。";
        }
        if (ctx.facilityState().hasUnsupportedNetworkStorage()) {
            return "请先从存储网络终端取出要规划的核心材料到随身背包，再让我帮你核对路线。";
        }
        if (ctx.facilityState().hasUnloadedChunk()) {
            return "请先靠近并加载对应储物区块、打开箱子核对物品，再让我重新规划。";
        }
        return "请先打开你存放战利品的箱子，或告诉我你手头最想处理的一两件物品和可用时间，我再为你列出 1–3 条路线。";
    }

    private static String stripNamespace(String id) {
        if (id == null) {
            return "";
        }
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    record GoalAssessment(
            PersistedGoalRecord goal,
            String recommendation,
            String reasonZh,
            String suggestedCheckStep) {}

    record LifecycleDecision(
            PlanningGoalAction goalAction,
            String persistedGoalId,
            boolean handleLocallyWithoutCloud,
            List<PlannedRouteCandidate> proposedRoutes,
            String immediateVerifiableStep,
            PendingMemoryMutation pendingMutation,
            List<GoalAssessment> goalAssessments,
            String leadSummaryZh,
            List<String> guardNotes,
            RouteCandidateEngine.EffectiveConstraints constraints) {}
}
