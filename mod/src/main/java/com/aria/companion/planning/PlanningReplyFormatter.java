package com.aria.companion.planning;

import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.RouteFeasibilityState;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single-companion natural Simplified Chinese reply formatter for J4 adventure planning.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Daily gameplay benefit FIRST for every proposed route.</li>
 *   <li>Strict single-companion persona boundary: NEVER mentions other companions' names.</li>
 *   <li>NEVER leaks raw internal IDs ({@code ev-...}) or raw enum/schema tokens
 *       ({@code VERIFIED_CURRENT}, {@code HISTORICAL_OBSERVATION}, {@code component_signature}).</li>
 * </ul>
 */
final class PlanningReplyFormatter {

    private static final int MAX_ALLOWED_OBJECT_NAMES = 64;

    private static final Pattern RAW_INTERNAL_TOKEN_RE = Pattern.compile(
            "(?i)\\b(?:ev-[a-z0-9_-]+|VERIFIED_CURRENT|HISTORICAL_OBSERVATION|UNSUPPORTED_NETWORK_STORAGE"
                    + "|CARRIED_HANDS_AND_EQUIPMENT|CARRIED_INVENTORY|VERIFIED_CONTAINER|HISTORICAL_CONTAINER"
                    + "|UNKNOWN_CONTAINER|COMPLETED_UNKNOWN|component_signature|PREFERENCE_PROVENANCE)\\b");

    private static final Map<PlanningCompanionId, Pattern> OTHER_COMPANION_EN_PATTERNS =
            buildOtherCompanionEnPatterns();

    private PlanningReplyFormatter() {}

    static FormattedReply format(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            GoalLifecycleEvaluator.LifecycleDecision decision) {
        PlanningCompanionId companion = PlanningCompanionId.fromId(input.companionId());
        return format(input, ctx, decision, collectAllowedObjectNames(ctx, decision, companion));
    }

    static FormattedReply format(
            PlanningSnapshotInput input,
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            GoalLifecycleEvaluator.LifecycleDecision decision,
            Collection<String> allowedObjectNames) {
        PlanningCompanionId companion = PlanningCompanionId.fromId(input.companionId());
        StringBuilder sb = new StringBuilder();

        // Companion opening tone (strictly single-companion, zero cross-companion mentions)
        sb.append(companionOpening(companion, decision.goalAction(), decision.leadSummaryZh()));

        // Existing goal re-evaluation (继续 / 调整 / 暂缓) without silent overwrite
        if (!decision.goalAssessments().isEmpty()) {
            sb.append("\n当前已确认目标复核（未确认前不覆盖原目标）：");
            for (GoalLifecycleEvaluator.GoalAssessment a : decision.goalAssessments()) {
                sb.append("\n- 「").append(a.goal().title()).append("」建议【")
                        .append(a.recommendation()).append("】：").append(a.reasonZh());
            }
        }

        // Time-limit / preference acknowledgement
        if (decision.constraints() != null) {
            if (decision.constraints().timeLimitMinutes() != null) {
                sb.append("\n已按你本次 ")
                        .append(decision.constraints().timeLimitMinutes())
                        .append(" 分钟的时间上限筛选，优先给出能在时限内收尾、直接改善日常体验的路线。");
            }
            if (decision.constraints().antiFactory()) {
                sb.append("\n已尊重你的偏好，不推荐复杂建厂或工业产线方向。");
            }
        }

        // Proposed routes (max 3, daily gameplay benefit FIRST!)
        List<PlannedRouteCandidate> routes = decision.proposedRoutes();
        if (!routes.isEmpty() && decision.goalAction() != PlanningGoalAction.PERSIST_SELECTED) {
            sb.append("\n");
            for (PlannedRouteCandidate route : routes) {
                sb.append("\n").append(route.displayOrdinal()).append(". ")
                        .append("【日常收益】").append(route.dailyGameplayBenefit())
                        .append("\n   路线：").append(route.title());
                if (route.estimatedMinutes() != null) {
                    sb.append("（预计约 ").append(route.estimatedMinutes()).append(" 分钟）");
                }
                sb.append("\n   投入与风险：").append(route.investmentAndRisk());
                if (!route.bypassedSteps().isEmpty()) {
                    sb.append("\n   已省去步骤：").append(String.join("；", route.bypassedSteps()));
                }
                if (!route.remainingDependencies().isEmpty()) {
                    sb.append("\n   仍需依赖：").append(String.join("；", route.remainingDependencies()));
                }
                if (!route.unknownPrerequisites().isEmpty()) {
                    sb.append("\n   待核实前置：").append(String.join("；", route.unknownPrerequisites()));
                }
                RouteFeasibilityState f = route.feasibility();
                if (f.requiresMachineOrFacility()) {
                    sb.append("\n   状态区分：")
                            .append(describeSixStateZh(f));
                }
                if (f.consumableBypassOnlyOnce()) {
                    sb.append("\n   消耗提醒：仅能单次跳过当前步骤，不代表永久解锁科技线。");
                }
                if (!route.teachingBreakdownZh().isEmpty()) {
                    sb.append("\n   白话拆解：").append(route.teachingBreakdownZh());
                }
                sb.append("\n   立即可验证一步：").append(route.immediateVerifiableStep());
            }
        } else if (decision.goalAction() == PlanningGoalAction.PERSIST_SELECTED && !routes.isEmpty()) {
            PlannedRouteCandidate chosen = routes.get(0);
            sb.append("\n立即可验证一步：").append(chosen.immediateVerifiableStep());
        } else if (!decision.immediateVerifiableStep().isEmpty()) {
            sb.append("\n立即可验证一步：").append(decision.immediateVerifiableStep());
        }

        // Honest uncertainty notes (unknown != 0, historical chest not summed, unopened loot stays unknown)
        boolean pureLocalCancel = decision.handleLocallyWithoutCloud()
                && decision.goalAction() == PlanningGoalAction.REJECT;
        boolean pureLocalRecall = decision.handleLocallyWithoutCloud()
                && decision.goalAction() == PlanningGoalAction.NONE;
        if (!ctx.unknownUncertainties().isEmpty()
                && decision.goalAction() != PlanningGoalAction.PAUSE
                && !pureLocalCancel
                && !pureLocalRecall) {
            sb.append("\n\n待确认与未知边界：");
            int limit = Math.min(4, ctx.unknownUncertainties().size());
            for (int i = 0; i < limit; i++) {
                sb.append("\n- ").append(ctx.unknownUncertainties().get(i));
            }
        }

        // Closing prompt for PROPOSE_ONLY confirming nothing has been saved yet
        if (decision.goalAction() == PlanningGoalAction.PROPOSE_ONLY && !routes.isEmpty()) {
            sb.append("\n\n").append(companionClosingAsk(companion));
        }

        String sanitizedReply = sanitizeReply(sb.toString(), companion, allowedObjectNames);
        String sanitizedBubble = sanitizeReply(buildBubble(companion, decision), companion, allowedObjectNames);
        return new FormattedReply(sanitizedReply, sanitizedBubble);
    }

    private static String companionOpening(
            PlanningCompanionId companion, PlanningGoalAction action, String leadSummary) {
        if (leadSummary != null && !leadSummary.isBlank()) {
            return switch (companion) {
                case EMBER -> "收到！" + leadSummary;
                case LYRA -> "好的，" + leadSummary;
                case ARIA -> leadSummary;
            };
        }
        return switch (companion) {
            case EMBER -> action == PlanningGoalAction.CLARIFY_ONLY
                    ? "先稳一下，眼下关键信息还不够全，咱们先把最实在的一步核对清楚："
                    : "我按你现在手头和箱子里的实况理了理，挑出最实在的几条路，收益摆在最前面：";
            case LYRA -> action == PlanningGoalAction.CLARIFY_ONLY
                    ? "当前还有几处状态尚未核清，为了不凭空猜测，我们先做一步最稳妥的核对："
                    : "我帮你把现有物品、配方和未核实边界分开整理好了，下面这几条路线按日常体验收益优先排列：";
            case ARIA -> action == PlanningGoalAction.CLARIFY_ONLY
                    ? "当前掌握的实时信息还不够完整，先不替你擅自定目标，我们先核清最关键的一步："
                    : "结合你当前已核实的随身物品与箱子记录，我整理了下面几条可选路线（按日常游玩体验收益优先）：";
        };
    }

    private static String companionClosingAsk(PlanningCompanionId companion) {
        return switch (companion) {
            case EMBER -> "目前都还没帮你写进目标里。看中哪条直接说“选第几个”，或者告诉我你的时间限制，咱们立刻定！";
            case LYRA -> "以上都还是候选建议，暂未写入目标记录。想好后直接告诉我“选第几个”，或补充你的偏好和时间限制即可。";
            case ARIA -> "以上仅为候选建议，尚未保存为你的目标。直接告诉我“选第几个”，或者说说你的偏好与时间限制，确认后我再记下来。";
        };
    }

    private static String buildBubble(
            PlanningCompanionId companion, GoalLifecycleEvaluator.LifecycleDecision decision) {
        String raw = switch (decision.goalAction()) {
            case PERSIST_SELECTED -> "已记住你的目标，按第一步开干吧！";
            case PAUSE -> "已为你暂停当前目标并保留记录。";
            case REJECT -> (decision.proposedRoutes().isEmpty()
                    && decision.guardNotes().stream().anyMatch(n -> n.startsWith("player_cancelled_goal:")))
                    ? "已为你取消当前目标，不再继续推进。"
                    : "已避开该方向，换了新路线给你挑。";
            case CLARIFY_ONLY -> "有关键信息待确认，先核对一步。";
            case PROPOSE_ONLY -> "整理了 " + decision.proposedRoutes().size() + " 条路线，看看选第几个？";
            case NONE -> decision.guardNotes().contains("local_goal_recall_no_overwrite")
                    ? "已为你核对当前目标记录。"
                    : "已查看当前状态。";
        };
        if (companion == PlanningCompanionId.EMBER && decision.goalAction() == PlanningGoalAction.PROPOSE_ONLY) {
            raw = "挑了 " + decision.proposedRoutes().size() + " 条实在路线，挑一条走！";
        } else if (companion == PlanningCompanionId.LYRA && decision.goalAction() == PlanningGoalAction.PROPOSE_ONLY) {
            raw = "理出 " + decision.proposedRoutes().size() + " 条可选方向，供你挑选。";
        }
        return raw.length() <= 48 ? raw : raw.substring(0, 48);
    }

    private static String describeSixStateZh(RouteFeasibilityState f) {
        StringBuilder sb = new StringBuilder();
        sb.append(f.hasRecipe() ? "已查到配方结构" : "暂无完整配方");
        sb.append("；机器持有：").append(statusZh(f.machineHeldStatus()));
        sb.append("；已摆放：").append(statusZh(f.machinePlacedStatus()));
        if (f.requiresPowerOrHeat()) {
            sb.append("；动力/供电/热源：").append(statusZh(f.powerAvailableStatus()));
        }
        sb.append("；立即可运行：").append(statusZh(f.readyToRunNowStatus()));
        return sb.toString();
    }

    private static String statusZh(com.aria.companion.protocol.EvidenceStatus status) {
        return switch (status) {
            case VERIFIED_CURRENT -> "已核实就绪";
            case HISTORICAL_OBSERVATION -> "仅历史箱子记录（需重开确认）";
            case INCOMPLETE -> "未就绪/尚缺条件";
            case UNKNOWN -> "未知（待实测）";
        };
    }

    /**
     * Collects bounded, trusted in-world object names from analyzed context and route targets that
     * contain a non-active companion token, for masking during {@link #sanitizeReply}.
     *
     * <p>Intentionally excludes free-form route/goal titles, player messages, and untrusted evidence
     * so conversational phrases cannot mask real companion crossover.
     */
    static List<String> collectAllowedObjectNames(
            PlanningEvidenceAnalyzer.AnalyzedContext ctx,
            GoalLifecycleEvaluator.LifecycleDecision decision,
            PlanningCompanionId activeCompanion) {
        if (activeCompanion == null) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        if (ctx != null) {
            for (PlanningEvidenceAnalyzer.ItemInfo item : ctx.itemsById().values()) {
                if (item != null) {
                    addIfCrossoverCandidate(names, item.displayName(), activeCompanion);
                    addIfCrossoverCandidate(names, item.itemId(), activeCompanion);
                }
            }
            for (PlanningEvidenceAnalyzer.PerceivedObjectFact obj : ctx.perceivedObjects()) {
                if (obj != null) {
                    addIfCrossoverCandidate(names, obj.displayName(), activeCompanion);
                    addIfCrossoverCandidate(names, obj.label(), activeCompanion);
                    addIfCrossoverCandidate(names, obj.registryId(), activeCompanion);
                    addIfCrossoverCandidate(names, obj.modName(), activeCompanion);
                }
            }
            for (PlanningEvidenceAnalyzer.ObservedExplorationFact obs : ctx.explorationObservations()) {
                if (obs != null) {
                    addIfCrossoverCandidate(names, obs.displayName(), activeCompanion);
                    addIfCrossoverCandidate(names, obs.label(), activeCompanion);
                    addIfCrossoverCandidate(names, obs.registryId(), activeCompanion);
                }
            }
            for (PlanningEvidenceAnalyzer.ParsedRecipe recipe : ctx.recipes()) {
                if (recipe == null) {
                    continue;
                }
                addIfCrossoverCandidate(names, recipe.outputDisplayName(), activeCompanion);
                addItemIdAndHumanized(names, recipe.outputItemId(), activeCompanion);
                if (recipe.ingredients() != null) {
                    for (PlanningEvidenceAnalyzer.ParsedIngredient ing : recipe.ingredients()) {
                        if (ing != null) {
                            addItemIdAndHumanized(names, ing.itemId(), activeCompanion);
                        }
                    }
                }
            }
            for (PlanningEvidenceAnalyzer.InstalledModFact mod : ctx.installedMods()) {
                if (mod != null) {
                    addIfCrossoverCandidate(names, mod.displayName(), activeCompanion);
                }
            }
            for (PlanningEvidenceAnalyzer.CrossModSynergyFact synergy : ctx.crossModSynergies()) {
                if (synergy != null) {
                    addIfCrossoverCandidate(names, synergy.sourceDisplayName(), activeCompanion);
                    addIfCrossoverCandidate(names, synergy.outputDisplayName(), activeCompanion);
                    addIfCrossoverCandidate(names, synergy.sourceItemId(), activeCompanion);
                    addIfCrossoverCandidate(names, synergy.outputItemId(), activeCompanion);
                }
            }
        }
        if (decision != null && decision.proposedRoutes() != null) {
            for (PlannedRouteCandidate route : decision.proposedRoutes()) {
                if (route == null) {
                    continue;
                }
                for (String target : route.targetItemsOrDevices()) {
                    addItemIdAndHumanized(names, target, activeCompanion);
                }
            }
        }
        return names.isEmpty() ? List.of() : List.copyOf(names);
    }

    private static void addItemIdAndHumanized(
            Set<String> names, String itemId, PlanningCompanionId activeCompanion) {
        if (itemId == null || itemId.isBlank()) {
            return;
        }
        addIfCrossoverCandidate(names, itemId, activeCompanion);
        addIfCrossoverCandidate(names, PlanningEvidenceAnalyzer.humanizeItemId(itemId), activeCompanion);
    }

    private static void addIfCrossoverCandidate(
            Set<String> names, String raw, PlanningCompanionId activeCompanion) {
        if (raw == null || raw.isBlank() || names.size() >= MAX_ALLOWED_OBJECT_NAMES) {
            return;
        }
        String trimmed = raw.trim();
        if (PresentationTextGuard.findCompanionCrossover(trimmed, activeCompanion, List.of()) != null) {
            names.add(trimmed);
        }
    }

    /**
     * Defense-in-depth sanitizer ensuring zero cross-companion leakage and zero raw internal protocol tokens.
     */
    static String sanitizeReply(String raw, PlanningCompanionId activeCompanion) {
        return sanitizeReply(raw, activeCompanion, List.of());
    }

    static String sanitizeReply(
            String raw,
            PlanningCompanionId activeCompanion,
            Collection<String> allowedObjectNames) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = RAW_INTERNAL_TOKEN_RE.matcher(raw).replaceAll("内部记录");
        if (activeCompanion == null) {
            return cleaned.trim();
        }
        Pattern otherPattern = OTHER_COMPANION_EN_PATTERNS.get(activeCompanion);
        if (otherPattern == null) {
            return cleaned.trim();
        }
        Matcher matcher = otherPattern.matcher(cleaned);
        if (!matcher.find()) {
            return cleaned.trim();
        }
        boolean[] protectedMask = PresentationTextGuard.findProtectedObjectNameMask(
                cleaned, activeCompanion, allowedObjectNames);
        StringBuilder out = new StringBuilder(cleaned.length());
        int cursor = 0;
        do {
            if (overlapsProtected(protectedMask, matcher.start(), matcher.end())) {
                continue;
            }
            out.append(cleaned, cursor, matcher.start()).append("同行伙伴");
            cursor = matcher.end();
        } while (matcher.find());
        if (cursor == 0) {
            return cleaned.trim();
        }
        out.append(cleaned, cursor, cleaned.length());
        return out.toString().trim();
    }

    private static boolean overlapsProtected(boolean[] mask, int start, int end) {
        for (int i = start; i < end && i < mask.length; i++) {
            if (mask[i]) {
                return true;
            }
        }
        return false;
    }

    private static Map<PlanningCompanionId, Pattern> buildOtherCompanionEnPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId active : PlanningCompanionId.values()) {
            StringBuilder regex = new StringBuilder();
            for (String other : active.otherCompanionIds()) {
                if (!regex.isEmpty()) {
                    regex.append('|');
                }
                regex.append("(?i:(?<![a-zA-Z0-9_])")
                        .append(Pattern.quote(other))
                        .append("(?![a-zA-Z0-9_]))");
            }
            map.put(active, Pattern.compile(regex.toString()));
        }
        return map;
    }

    record FormattedReply(String replyZh, String bubbleZh) {}
}
