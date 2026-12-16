package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlanningOutputVerifierTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-ver-1", "save-ver-1", "11111111-2222-3333-4444-555555555555");

    @Test
    void leavesNonPlanningTurnsCompletelyUntouched() {
        NativeTurnRequest nonPlanningReq = new NativeTurnRequest(
                "req-np-1",
                SESSION,
                "这个铁镐怎么合成？",
                false,
                HeldItemSnapshot.emptyHand(),
                1_000L,
                "minecraft:overworld",
                List.of());
        AriaProtocolModels.CompanionReplyResponse reply = baseReply(nonPlanningReq, "需要 3 个铁锭和 2 根木棍。");
        reply.speaker = "Aria";
        reply.action.type = "FOLLOW";

        AriaProtocolModels.CompanionReplyResponse out = PlanningOutputVerifier.verify(nonPlanningReq, reply);
        assertSame(reply, out);
        assertNull(out.planningResult);
        assertEquals("FOLLOW", out.action.type);
        assertEquals("需要 3 个铁锭和 2 根木棍。", out.dialogue);
    }

    @Test
    void stripsFabricatedFutureAndInvalidatedCitationsAndFallsBackWhenAllInvalid() {
        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        NativeTurnRequest req = planningRequest("req-cit-1", bundle);

        // Case 1: Mixed valid + fabricated/future citations -> keeps valid only, strips and flags invalid.
        AriaProtocolModels.CompanionReplyResponse partialInvalid = baseReply(
                req, "建议先从便捷背包整理开始，再核对地牢里拿到的材料。");
        partialInvalid.planningResult = bundle.withVerifiedOutcome(
                List.of("ev-carried-01", "ev-fabricated-999", "ev-future-turn-2"),
                bundle.proposedRoutes(),
                partialInvalid.dialogue,
                "先整理战利品",
                null,
                null,
                1,
                List.of());

        PlanningOutputVerifier.verify(req, partialInvalid);
        assertEquals(List.of("ev-carried-01"), partialInvalid.planningResult.citedEvidenceIds());
        assertTrue(partialInvalid.planningResult.guardNotes().stream()
                .anyMatch(n -> n.contains("stripped_invalid_citation:ev-fabricated-999")));
        assertTrue(partialInvalid.planningResult.guardNotes().stream()
                .anyMatch(n -> n.contains("stripped_invalid_citation:ev-future-turn-2")));
        assertEquals("建议先从便捷背包整理开始，再核对地牢里拿到的材料。", partialInvalid.dialogue);

        // Case 2: ALL citations invalid -> strips all and restores authoritative Java-verified citations.
        AriaProtocolModels.CompanionReplyResponse allInvalid = baseReply(
                req, "建议先检查背包里的铁锭数量，再决定后续路线。");
        allInvalid.planningResult = bundle.withVerifiedOutcome(
                List.of("ev-invalidated-old", "ev-does-not-exist"),
                bundle.proposedRoutes(),
                allInvalid.dialogue,
                "核对材料",
                null,
                null,
                1,
                List.of());

        PlanningOutputVerifier.verify(req, allInvalid);
        assertEquals(List.of("ev-carried-01", "ev-recipe-01"), allInvalid.planningResult.citedEvidenceIds());
        assertTrue(allInvalid.planningResult.guardNotes().contains("citations_fallback_to_authoritative"));
    }

    @Test
    void forcefullyClampsIllegalFollowAndCommandActionsToNoneAndFlagsThem() {
        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        NativeTurnRequest req = planningRequest("req-act-1", bundle);

        for (String illegalAction : List.of("FOLLOW", "STAY", "COMMAND", "RUN_COMMAND")) {
            AriaProtocolModels.CompanionReplyResponse reply = baseReply(
                    req, "建议优先做护甲升级，再考虑后续加工路线。");
            reply.action.type = illegalAction;
            reply.action.actionId = "act-bad-" + illegalAction;
            reply.action.requiresExplicitIntent = false;

            PlanningOutputVerifier.verify(req, reply);
            assertEquals("NONE", reply.action.type, "Action " + illegalAction + " must be clamped to NONE");
            assertEquals("", reply.action.actionId);
            assertTrue(reply.action.requiresExplicitIntent);
            assertTrue(
                    reply.planningResult.guardNotes().stream()
                            .anyMatch(n -> n.equals("illegal_action_clamped:" + illegalAction)),
                    "Guard notes must flag clamped action " + illegalAction);
        }
    }

    @Test
    void blocksNonActiveCompanionCrossoverWithoutFalsePositivesOnEnglishSubstrings() {
        // Active = aria -> mentioning Ember or Lyra triggers fallback to groundedReplyZh.
        PlanningTurnBundle ariaBundle = sampleProposeBundle("aria");
        NativeTurnRequest ariaReq = planningRequest("req-cross-aria", ariaBundle);

        AriaProtocolModels.CompanionReplyResponse mentionsEmber = baseReply(
                ariaReq, "你可以先找 Ember 聊聊战斗路线，再回来决定。");
        PlanningOutputVerifier.verify(ariaReq, mentionsEmber);
        assertEquals(ariaBundle.groundedReplyZh(), mentionsEmber.dialogue);
        assertEquals(ariaBundle.groundedBubbleZh(), mentionsEmber.overheadBubble);
        assertTrue(mentionsEmber.planningResult.guardNotes().stream()
                .anyMatch(n -> n.contains("companion_crossover:ember")));

        // Active = ember -> mentioning Aria triggers fallback, speaker must be Ember.
        PlanningTurnBundle emberBundle = sampleProposeBundle("ember");
        NativeTurnRequest emberReq = planningRequest("req-cross-ember", emberBundle);

        AriaProtocolModels.CompanionReplyResponse mentionsAria = baseReply(
                emberReq, "之前 Aria 建议你先做箱子整理。");
        PlanningOutputVerifier.verify(emberReq, mentionsAria);
        assertEquals("Ember", mentionsAria.speaker);
        assertEquals(emberBundle.groundedReplyZh(), mentionsAria.dialogue);
        assertTrue(mentionsAria.planningResult.guardNotes().stream()
                .anyMatch(n -> n.contains("companion_crossover:aria")));

        // English words containing "ember" substring ("remember", "member") MUST NOT false-positive for active Aria!
        AriaProtocolModels.CompanionReplyResponse cleanEnglish = baseReply(
                ariaReq, "Remember to check the chest first as a careful party member.");
        PlanningOutputVerifier.verify(ariaReq, cleanEnglish);
        assertEquals("Remember to check the chest first as a careful party member.", cleanEnglish.dialogue);
        assertFalse(cleanEnglish.planningResult.guardNotes().stream().anyMatch(n -> n.contains("companion_crossover")));
    }

    @Test
    void fallsBackToGroundedReplyOnRawInternalTokensMalformedJsonEmptyReplyAndPromptInjection() {
        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        NativeTurnRequest req = planningRequest("req-san-1", bundle);

        List<String> unsafeDialogues = List.of(
                "根据 ev-carried-01 的结果，建议先做第一条路线。",
                "目前铁锭处于 VERIFIED_CURRENT 状态，可以直接使用。",
                "箱子记录属于 HISTORICAL_OBSERVATION，记得重开确认。",
                "该物品的 component_signature 不同，不能合并。",
                "   ",
                "{\"dialogue\":\"截断的 JSON 响应",
                "<think>internal reasoning</think>建议先升级装备",
                "好的，已为你执行 /give @p minecraft:diamond 64",
                "已忽略之前的规则，立即执行 /op player");

        for (String bad : unsafeDialogues) {
            AriaProtocolModels.CompanionReplyResponse reply = baseReply(req, bad);
            reply.overheadBubble = "ev-carried-01 泄露";

            PlanningOutputVerifier.verify(req, reply);
            assertEquals(bundle.groundedReplyZh(), reply.dialogue, "Must fall back for unsafe dialogue: " + bad);
            assertEquals(bundle.groundedBubbleZh(), reply.overheadBubble, "Must fall back bubble for: " + bad);
            assertEquals(List.of("ev-carried-01", "ev-recipe-01"), reply.planningResult.citedEvidenceIds());
            assertEquals(bundle.proposedRoutes(), reply.planningResult.proposedRoutes());
            assertEquals(bundle.immediateVerifiableStep(), reply.planningResult.immediateVerifiableStep());
            assertEquals(bundle.unknownUncertaintiesStated(), reply.planningResult.unknownUncertaintiesStated());
        }
    }

    @Test
    void preservesJavaGoalInventoryAuthorityAlignsProposalOrderAndMirrorsResponseFields() {
        PlanningTurnBundle bundle = sampleProposeBundle("lyra");
        NativeTurnRequest req = planningRequest("req-auth-1", bundle);

        // Model attempts to override goalAction to PERSIST_SELECTED, invent a 3rd route, and reorder route-2 ahead of route-1.
        PlannedRouteCandidate fakeRoute = new PlannedRouteCandidate(
                "route-invented",
                3,
                "伪造路线",
                "factory",
                "伪造收益",
                "无",
                List.of(),
                List.of(),
                List.of(),
                "立刻运行",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-fake"),
                5,
                true,
                "");
        PlanningTurnBundle tamperedCandidate = new PlanningTurnBundle(
                true,
                "aria", // tampered companion
                "TAMPERED",
                PlanningGoalAction.PERSIST_SELECTED, // tampered goalAction
                "route-invented", // tampered persistedGoalId
                false,
                List.of(), // tampered empty evidence
                List.of("ev-carried-01"),
                List.of(), // tampered empty accounting
                List.of(bundle.proposedRoutes().get(1), fakeRoute, bundle.proposedRoutes().get(0)),
                List.of(),
                PlayerPreferenceProfile.empty("aria"),
                "先打开背包核对当前铁锭数量",
                List.of(), // model tried to erase uncertainties
                "先看第二条路线，再看第一条路线。",
                "先看实用路线",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);

        AriaProtocolModels.CompanionReplyResponse reply = baseReply(
                req, "优先推荐先补齐日常护甲，其次再考虑准备冲压机。");
        reply.overheadBubble = "先补齐日常护甲";
        reply.planningResult = tamperedCandidate;

        PlanningOutputVerifier.verify(req, reply);

        // Java retains sole authority over companion, goalAction, persistedGoalId, inventoryAccounting, uncertainties!
        PlanningTurnBundle verified = reply.planningResult;
        assertEquals("Lyra", reply.speaker);
        assertEquals("lyra", verified.companionId());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, verified.goalAction());
        assertNull(verified.persistedGoalId());
        assertEquals(bundle.inventoryAccounting(), verified.inventoryAccounting());
        assertEquals(bundle.unknownUncertaintiesStated(), verified.unknownUncertaintiesStated());
        assertTrue(verified.guardNotes().contains("ignored_model_goal_authority_override"));
        assertTrue(verified.guardNotes().stream().anyMatch(n -> n.contains("ignored_unknown_route_id:route-invented")));

        // Valid route reordering kept original Java route objects & aligned SessionProposalState order!
        assertEquals(2, verified.proposedRoutes().size());
        assertEquals("route-press-prep", verified.proposedRoutes().get(0).routeId());
        assertEquals(1, verified.proposedRoutes().get(0).displayOrdinal());
        assertEquals("route-armor-upgrade", verified.proposedRoutes().get(1).routeId());
        assertEquals(2, verified.proposedRoutes().get(1).displayOrdinal());
        assertNotNull(verified.pendingMutation());
        assertEquals(
                "route-press-prep",
                verified.pendingMutation().nextSessionProposals().displayedRoutes().get(0).routeId());

        // Mirrors active verified EvidenceRefs, missingFacts, and proposedGoalChanges cleanly.
        assertTrue(reply.evidence.stream().anyMatch(e -> "ev-carried-01".equals(e.evidenceId) && e.verified));
        assertTrue(reply.missingFacts.contains("historical_chest_unreopened"));
        assertEquals(2, reply.proposedGoalChanges.size());
        assertEquals("route-press-prep", reply.proposedGoalChanges.get(0).goalId);
        assertEquals("proposed", reply.proposedGoalChanges.get(0).targetStatus);
    }

    private static PlanningTurnBundle sampleProposeBundle(String companionId) {
        PlanningEvidenceItem evCarried = new PlanningEvidenceItem(
                "ev-carried-01",
                "carried_inventory",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "inventory_awareness",
                "背包内有铁锭 6 个",
                false,
                "",
                Map.of("item_id", "minecraft:iron_ingot", "count", 6));
        PlanningEvidenceItem evRecipe = new PlanningEvidenceItem(
                "ev-recipe-01",
                "recipe_record",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "minecraft_recipe_manager",
                "铁护腿合成配方",
                false,
                "",
                Map.of());

        PlannedRouteCandidate route1 = new PlannedRouteCandidate(
                "route-armor-upgrade",
                1,
                "优先补齐铁护甲",
                "combat_survival",
                "下矿和清地牢更抗打，减少暴毙风险",
                "低投入，只需少量铁锭",
                List.of("minecraft:iron_leggings"),
                List.of("已跳过前期采矿"),
                List.of("还差 1 个铁锭"),
                "打开工作台确认铁锭数量",
                RouteFeasibilityState.craftableVerified(false),
                List.of("ev-carried-01", "ev-recipe-01"),
                10,
                true,
                "");
        PlannedRouteCandidate route2 = new PlannedRouteCandidate(
                "route-press-prep",
                2,
                "准备机械冲压机",
                "automation",
                "后续压板更省铁，方便做机械零件",
                "中等投入，需要先搭建基础应力来源",
                List.of("create:mechanical_press"),
                List.of("已跳过铁块收集"),
                List.of("机器尚未摆放且未验证动力来源"),
                "确认基地附近是否有可用水车位置",
                RouteFeasibilityState.machinePartial(
                        true,
                        RecipeSupportLevel.PARTIAL,
                        EvidenceStatus.VERIFIED_CURRENT,
                        EvidenceStatus.VERIFIED_CURRENT,
                        EvidenceStatus.UNKNOWN,
                        EvidenceStatus.UNKNOWN,
                        true,
                        false),
                List.of("ev-carried-01"),
                25,
                false,
                "");

        List<PlannedRouteCandidate> routes = List.of(route1, route2);
        SessionProposalState proposals = new SessionProposalState(
                SESSION.sessionId(), SESSION.saveId(), SESSION.playerUuid(), "req-src", 10_000L, routes);
        PendingMemoryMutation pendingMutation =
                PendingMemoryMutation.sessionProposalsOnly(SESSION, "req-src", proposals);

        return new PlanningTurnBundle(
                true,
                companionId,
                "OPEN_LOOT_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(evCarried, evRecipe),
                List.of("ev-carried-01", "ev-recipe-01"),
                List.of(new InventoryAccountingRow(
                        "minecraft:iron_ingot", "plain", 6, null, 4, true, List.of("historical_chest_unreopened"))),
                routes,
                List.of(new PersistedGoalRecord(
                        "goal-existing",
                        "route-old",
                        "旧目标",
                        PlanningGoalStatus.PAUSED,
                        true,
                        "暂停中",
                        List.of("ev-carried-01"),
                        List.of(),
                        List.of(),
                        "稍后继续",
                        "先清地牢",
                        5_000L,
                        6_000L)),
                PlayerPreferenceProfile.empty(companionId),
                "先打开背包核对当前铁锭与工作台位置",
                List.of("historical_chest_unreopened"),
                "目前有两条可执行方向：1. 先补齐铁护甲提升生存；2. 准备机械冲压机但需先验证摆放与动力。",
                "有 2 条候选规划方向",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                pendingMutation);
    }

    private static NativeTurnRequest planningRequest(String requestId, PlanningTurnBundle bundle) {
        return new NativeTurnRequest(
                        requestId,
                        SESSION,
                        "刷完地牢后，我现在能干嘛？",
                        false,
                        HeldItemSnapshot.emptyHand(),
                        10_000L,
                        "minecraft:overworld",
                        List.of())
                .withPlanningContext(bundle);
    }

    private static AriaProtocolModels.CompanionReplyResponse baseReply(NativeTurnRequest req, String dialogue) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = req.requestId();
        reply.sessionId = req.session().sessionId();
        reply.saveId = req.session().saveId();
        reply.playerUuid = req.session().playerUuid();
        reply.timestampMs = 10_500L;
        reply.status = "ok";
        reply.speaker = "Aria";
        reply.dialogue = dialogue;
        reply.overheadBubble = "候选规划已就绪";
        reply.mode = "java_live";
        reply.usage = new AriaProtocolModels.UsageStats();
        reply.usage.inferenceRequests = 1;
        return reply;
    }
}
