package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AiRouteProposal;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.OfflineTestModelProvider;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class PlanningOutputVerifierTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-ver-1", "save-ver-1", "11111111-2222-3333-4444-555555555555");

    @Test
    void vagueDialogueShowsAnAdmittedActionRatherThanAnUnverifiedModelStep() {
        var plan = sampleProposeBundle("aria");
        var request = planningRequest("req-vague", plan);
        var lead = plan.proposedRoutes().getFirst();
        for (String vague : List.of("先沿着平地走走，到了岔路口再挑。", "随你，我都行。", "不着急，慢慢来。",
                "刷完地牢后，不如先定一个目标吧。", "先打开背包看看再说。", "工作台嘛，不着急，随便走走吧。")) {
            var reply = baseReply(request, vague);
            reply.planningResult = plan.withVerifiedOutcome(plan.citedEvidenceIds(), plan.proposedRoutes(),
                    vague, "", "去地底秘密仓库拿物资。", List.of(), 1, List.of());
            PlanningOutputVerifier.verify(request, reply);
            assertTrue(reply.dialogue.contains(lead.title()), reply.dialogue);
            assertTrue(reply.dialogue.contains(lead.dailyGameplayBenefit()));
            assertTrue(reply.dialogue.contains(lead.immediateVerifiableStep()));
            assertFalse(reply.dialogue.contains("秘密仓库"));
            assertEquals(reply.dialogue, reply.planningResult.groundedReplyZh());
            assertEquals(lead.immediateVerifiableStep(), reply.planningResult.immediateVerifiableStep());
            assertEquals("NONE", reply.action.type);
        }
        for (String good : List.of(lead.immediateVerifiableStep(), "先到工作台数数铁锭，凑足了就做铁护腿。",
                "先挖三块铁矿石，回来烧好铁再补护甲，免得下矿吃亏。", "先找一棵树，砍三块原木做个工作台。")) {
            var reply = baseReply(request, good);
            PlanningOutputVerifier.verify(request, reply);
            assertEquals(good, reply.dialogue);
        }
    }

    @Test
    void vagueAdviceTracksTheActualDisplayedOrderAndIsNotRepeated() {
        var plan = sampleProposeBundle("aria");
        var request = planningRequest("req-reordered", plan);
        var routes = plan.proposedRoutes().reversed();
        var reply = baseReply(request, "我们走着瞧吧。");
        reply.planningResult = plan.withVerifiedOutcome(plan.citedEvidenceIds(), routes,
                reply.dialogue, "", "", List.of(), 1, List.of());
        PlanningOutputVerifier.verify(request, reply);
        String shown = reply.dialogue;
        assertTrue(shown.contains(routes.getFirst().immediateVerifiableStep()));
        assertFalse(shown.contains(routes.getLast().immediateVerifiableStep()));
        PlanningOutputVerifier.verify(request, reply);
        assertEquals(shown, reply.dialogue);
    }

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

    @Test
    void admitsOpenEndedAiRoutesAlignsSessionProposalStateAndMirrorsExternalSourceUrl() {
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                10_000L,
                List.of(new ItemIdentity(
                        "aether_craft:star_prism", "aether_craft", "star_prism", "Star Prism", "", List.of(), true)),
                Map.of(),
                List.of(),
                List.of(),
                true,
                List.of(),
                List.of(
                        InstalledModMetadata.minimal("minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("aether_craft", "Aether Craft", "3.0.0", "1.21.1", "neoforge", true))));

        DefaultInformationVisibilityPolicy visPolicy = new DefaultInformationVisibilityPolicy();
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(visPolicy);
        exploration.recordObservation(SESSION, new ExplorationObservation(
                ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                "wild_ruins:mossy_obelisk",
                "Mossy Obelisk",
                "wild_ruins",
                "minecraft:overworld",
                "minecraft:forest",
                ExplorationObservation.EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC,
                9_000L,
                9_800L,
                1,
                "completion_unknown"));

        RouteProposalAdmissionValidator validator = new RouteProposalAdmissionValidator(
                knowledge, new SaveScopedInventoryService(), exploration, visPolicy);

        ExternalDocumentEvidence extDoc = new ExternalDocumentEvidence(
                "ext-aether-prism",
                "Aether Wiki",
                "https://wiki.example.com/aether_craft/star_prism",
                "Star Prism Ritual",
                "aether_craft",
                "2.0.0", // version mismatch vs installed 3.0.0 -> caveat surfaced
                "1.21.1",
                "Hold a Star Prism under moonlight near a crystal pedestal to begin attunement.",
                true,
                false,
                false,
                10_000L);

        PlanningTurnBundle base = sampleProposeBundle("aria");
        PlanningTurnBundle bundleWithExternal = base.withToolRoundResults(
                List.of(new PlanningEvidenceItem(
                        "ev-obs-obelisk",
                        "exploration_observation",
                        EvidenceStatus.VERIFIED_CURRENT,
                        9_800L,
                        200L,
                        "exploration_service",
                        "曾见过森林中的苔藓方尖碑（wild_ruins:mossy_obelisk）",
                        false,
                        "",
                        Map.of("registry_id", "wild_ruins:mossy_obelisk"))),
                List.of(extDoc),
                List.of(),
                2,
                1,
                List.of());

        NativeTurnRequest req = planningRequest("req-ai-admit-1", bundleWithExternal);
        AriaProtocolModels.CompanionReplyResponse reply = baseReply(
                req, "你现在有两条很有意思的新方向：1. 用星辰棱镜尝试月光共鸣入门；2. 重返先前见过的苔藓方尖碑继续排查。");
        reply.overheadBubble = "有两条新方向可选";
        reply.proposedAiRoutes = List.of(
                new AiRouteProposal(
                        "novel-aether-attunement",
                        "尝试星辰棱镜月光共鸣入门",
                        "magic",
                        RouteOrigin.AI_COMBINED,
                        "结合外部文档，可在夜晚露天测试星辰棱镜与水晶底座的共鸣。",
                        "先在开阔处等待夜晚并确认周围是否有可用的水晶底座。",
                        List.of("ev-carried-01"),
                        List.of("ext-aether-prism"),
                        List.of(),
                        List.of(),
                        List.of("尚未确认是否已搭建水晶底座"),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        "conditional",
                        10),
                new AiRouteProposal(
                        "novel-revisit-obelisk",
                        "重返森林里的苔藓方尖碑探索",
                        "exploration",
                        RouteOrigin.AI_LOCAL_GROUNDED,
                        "先前已经遇到过苔藓方尖碑，但内部尚未完全探明，适合先做实地排查。",
                        "备齐火把和补给后回到苔藓方尖碑附近继续排查。",
                        List.of("ev-obs-obelisk"),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of("wild_ruins:mossy_obelisk"),
                        "conditional",
                        12));

        PlanningOutputVerifier.verify(req, reply, validator);

        PlanningTurnBundle verified = reply.planningResult;
        assertTrue(verified.aiDrivenRoutesAdmitted(), "Admitted novel AI routes must set aiDrivenRoutesAdmitted=true");
        assertEquals(2, verified.proposedRoutes().size(), "Must preserve 2 admitted AI routes without forcing 3");
        assertEquals("novel-aether-attunement", verified.proposedRoutes().get(0).routeId());
        assertEquals(1, verified.proposedRoutes().get(0).displayOrdinal());
        assertEquals(RouteOrigin.AI_COMBINED, verified.proposedRoutes().get(0).routeOrigin());
        assertEquals("novel-revisit-obelisk", verified.proposedRoutes().get(1).routeId());
        assertEquals(2, verified.proposedRoutes().get(1).displayOrdinal());
        assertEquals(RouteOrigin.AI_LOCAL_GROUNDED, verified.proposedRoutes().get(1).routeOrigin());

        // Loop metadata and externalDocuments MUST be preserved when SessionProposalState is aligned!
        assertEquals(2, verified.planningRoundsExecuted());
        assertEquals(1, verified.externalRetrievalsExecuted());
        assertEquals(1, verified.externalDocuments().size());

        // SessionProposalState MUST align with admitted AI routes so "选第一个" / "选第二个" binds cleanly
        assertNotNull(verified.pendingMutation());
        assertNotNull(verified.pendingMutation().nextSessionProposals());
        assertEquals(2, verified.pendingMutation().nextSessionProposals().displayedRoutes().size());
        assertEquals("novel-aether-attunement",
                verified.pendingMutation().nextSessionProposals().displayedRoutes().get(0).routeId());
        assertEquals("novel-revisit-obelisk",
                verified.pendingMutation().nextSessionProposals().displayedRoutes().get(1).routeId());

        // External doc sourceUrl MUST be mirrored onto EvidenceRef with verified=false
        assertTrue(reply.evidence.stream().anyMatch(ref ->
                "ext-aether-prism".equals(ref.evidenceId)
                        && !ref.verified
                        && "https://wiki.example.com/aether_craft/star_prism".equals(ref.sourceUrl)));

        // Uncertainties from version mismatch & COMPLETED_UNKNOWN must be merged into missingFacts
        assertTrue(reply.missingFacts.stream().anyMatch(f -> f.contains("COMPLETED_UNKNOWN")));
        assertTrue(reply.missingFacts.stream().anyMatch(f -> f.contains("版本")));

        // Proposed goal changes reflect newly admitted AI routes
        assertEquals(2, reply.proposedGoalChanges.size());
        assertEquals("novel-aether-attunement", reply.proposedGoalChanges.get(0).goalId);
        assertEquals("novel-revisit-obelisk", reply.proposedGoalChanges.get(1).goalId);
    }

    @Test
    void fallsBackToDeterministicSeedsWhenAllProposedAiRoutesAreRejected() {
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                10_000L,
                List.of(new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "Iron Ingot", "", List.of(), true)),
                Map.of(),
                List.of(),
                List.of(),
                true,
                List.of(),
                List.of()));
        RouteProposalAdmissionValidator validator = new RouteProposalAdmissionValidator(
                knowledge, new SaveScopedInventoryService(), new SaveScopedExplorationService(), new DefaultInformationVisibilityPolicy());

        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        NativeTurnRequest req = planningRequest("req-ai-reject-all", bundle);

        AriaProtocolModels.CompanionReplyResponse reply = baseReply(
                req, "建议先前往 (999, 64, -888) 打造虚构神剑。");
        reply.proposedAiRoutes = List.of(
                new AiRouteProposal(
                        "fake-item-route",
                        "合成虚构神剑",
                        "combat",
                        RouteOrigin.AI_LOCAL_GROUNDED,
                        "制作不存在的物品。",
                        "在工作台合成 fake:super_sword。",
                        List.of("ev-carried-01"),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of("fake:super_sword"),
                        List.of(),
                        List.of(),
                        "confirmed",
                        5),
                new AiRouteProposal(
                        "fake-coords-route",
                        "前往坐标 (999, 64, -888) 找宝藏",
                        "exploration",
                        RouteOrigin.AI_LOCAL_GROUNDED,
                        "直接去 (999, 64, -888)。",
                        "朝 (999, 64, -888) 出发。",
                        List.of("ev-carried-01"),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        "confirmed",
                        10));

        PlanningOutputVerifier.verify(req, reply, validator);

        PlanningTurnBundle verified = reply.planningResult;
        assertFalse(verified.aiDrivenRoutesAdmitted());
        assertTrue(verified.offlineFallbackUsed());
        assertTrue(verified.guardNotes().contains("all_ai_routes_rejected_fallback_deterministic"));
        assertEquals(bundle.proposedRoutes(), verified.proposedRoutes(),
                "When all AI routes are rejected, must fall back cleanly to deterministic routes");
        assertEquals(bundle.groundedReplyZh(), reply.dialogue,
                "Dialogue leaking rejected invented coordinates must fall back to safe grounded reply");
    }

    @Test
    void createsSessionProposalsForAdmittedAiRouteWhenDeterministicSeedsAndMutationWereEmpty() {
        PlanningEvidenceItem heldEv = new PlanningEvidenceItem(
                "ev-seed-bag",
                "held_item",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "game_context",
                "主手持神秘药草种子",
                false,
                "",
                Map.of());

        PlanningTurnBundle noSeedBundle = new PlanningTurnBundle(
                true,
                "aria",
                "OPEN_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(heldEv),
                List.of("ev-seed-bag"),
                List.of(),
                List.of(), // 0 deterministic seeds (e.g., no industrial/template matches)
                List.of(),
                PlayerPreferenceProfile.empty("aria"),
                "先找块耕地试种药草",
                List.of(),
                "当前暂无固定模板路线。",
                "暂无固定模板",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);

        NativeTurnRequest req = planningRequest("req-ai-noseed", noSeedBundle);
        AriaProtocolModels.CompanionReplyResponse reply = baseReply(
                req, "你可以先把手里这包神秘药草种子种在基地附近的小块耕地上观察生长条件。");
        reply.proposedAiRoutes = List.of(new AiRouteProposal(
                "plant-mystery-herbs",
                "试种神秘药草种子并观察生长条件",
                "farming",
                RouteOrigin.AI_LOCAL_GROUNDED,
                "利用手头现有的种子开辟一小块试种田，零工业投入即可开始。",
                "在水源旁开垦几格耕地，把神秘药草种子种下去观察生长阶段。",
                List.of("ev-seed-bag"),
                List.of(),
                List.of(),
                List.of(),
                List.of("尚未确认该药草是否需要特殊土壤或光照"),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "conditional",
                6));

        PlanningOutputVerifier.verify(req, reply, new RouteProposalAdmissionValidator());

        PlanningTurnBundle verified = reply.planningResult;
        assertTrue(verified.aiDrivenRoutesAdmitted());
        assertEquals(1, verified.proposedRoutes().size());
        assertEquals("plant-mystery-herbs", verified.proposedRoutes().get(0).routeId());
        assertNotNull(verified.pendingMutation(), "Must create SessionProposalState mutation for follow-up selection");
        assertTrue(verified.pendingMutation().updateSessionProposals());
        assertEquals(1, verified.pendingMutation().nextSessionProposals().displayedRoutes().size());
        assertEquals("plant-mystery-herbs",
                verified.pendingMutation().nextSessionProposals().displayedRoutes().get(0).routeId());
    }

    @Test
    void promotesZeroSeedClarifyOnlyOpenPlanningToProposeOnlyOnAdmittedAiRouteButBlocksSelectGoalClarify() {
        PlanningEvidenceItem crystalEv = new PlanningEvidenceItem(
                "ev-magic-crystal",
                "held_item",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "game_context",
                "主手持星辉水晶（starlight_arcana:star_crystal）",
                false,
                "",
                Map.of("item_id", "starlight_arcana:star_crystal", "count", 1));
        ExternalDocumentEvidence magicDoc = new ExternalDocumentEvidence(
                "ext-starlight-doc",
                "Starlight Wiki",
                "https://wiki.example.com/starlight/crystal",
                "Star Crystal Basics",
                "starlight_arcana",
                "1.0.0",
                "1.21.1",
                "Hold a Star Crystal under moonlight to begin basic starlight attunement.",
                true,
                false,
                false,
                10_000L);

        // Case 1: Scenario 1 — 0 deterministic routes -> CLARIFY_ONLY + OPEN_ADVENTURE_PLANNING + null pendingMutation
        PlanningTurnBundle clarifyOpenBundle = new PlanningTurnBundle(
                true,
                "aria",
                "OPEN_ADVENTURE_PLANNING",
                PlanningGoalAction.CLARIFY_ONLY,
                null,
                false,
                List.of(crystalEv),
                List.of("ev-magic-crystal"),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty("aria"),
                "先查看星辉水晶并尝试互动",
                List.of(),
                "当前没有固定模板路线，先说明你想往哪类方向发展。",
                "暂无固定模板",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null,
                List.of(magicDoc),
                List.of(),
                2,
                1,
                false,
                false);

        AiRouteProposal novelMagic = new AiRouteProposal(
                "starlight-moonlight-attunement",
                "用星辉水晶开启月光共鸣魔法入门",
                "magic",
                RouteOrigin.AI_COMBINED,
                "结合外部文档与手头星辉水晶，可先在夜晚露天测试基础月光共鸣。",
                "等到夜晚在露天空地手持星辉水晶右键尝试共鸣。",
                List.of("ev-magic-crystal"),
                List.of("ext-starlight-doc"),
                List.of(),
                List.of(),
                List.of("当前是否处于夜晚以及是否需要额外祭坛结构尚未核实"),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "conditional",
                10);

        NativeTurnRequest openReq = planningRequest("req-clarify-open-1", clarifyOpenBundle);
        AriaProtocolModels.CompanionReplyResponse openReply = baseReply(
                openReq, "你手里已有星辉水晶，建议先尝试夜晚露天的月光共鸣入门，想做的话告诉我“就做第一个吧”。");
        openReply.proposedAiRoutes = List.of(novelMagic);

        PlanningOutputVerifier.verify(openReq, openReply, new RouteProposalAdmissionValidator());

        PlanningTurnBundle verifiedOpen = openReply.planningResult;
        assertTrue(verifiedOpen.aiDrivenRoutesAdmitted());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, verifiedOpen.goalAction(),
                "Admitted AI routes on CLARIFY_ONLY open planning must promote goalAction to PROPOSE_ONLY (never PERSIST_SELECTED)");
        assertNull(verifiedOpen.persistedGoalId());
        assertEquals(1, verifiedOpen.proposedRoutes().size());
        assertEquals("starlight-moonlight-attunement", verifiedOpen.proposedRoutes().get(0).routeId());
        assertEquals(RouteOrigin.AI_COMBINED, verifiedOpen.proposedRoutes().get(0).routeOrigin());
        assertNotNull(verifiedOpen.pendingMutation(), "Must populate sessionProposalsOnly for follow-up confirmation");
        assertTrue(verifiedOpen.pendingMutation().updateSessionProposals());
        assertFalse(verifiedOpen.pendingMutation().explicitPlayerConfirmed());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, verifiedOpen.pendingMutation().goalMutationAction());
        assertEquals("starlight-moonlight-attunement",
                verifiedOpen.pendingMutation().nextSessionProposals().displayedRoutes().get(0).routeId());
        assertEquals(1, openReply.proposedGoalChanges.size());
        assertEquals("starlight-moonlight-attunement", openReply.proposedGoalChanges.get(0).goalId);
        assertEquals("proposed", openReply.proposedGoalChanges.get(0).targetStatus);

        // Case 2: CLARIFY_ONLY on SELECT_GOAL MUST still refuse AI route admission!
        PlanningTurnBundle clarifySelectBundle = new PlanningTurnBundle(
                true,
                "aria",
                "SELECT_GOAL",
                PlanningGoalAction.CLARIFY_ONLY,
                null,
                false,
                List.of(crystalEv),
                List.of("ev-magic-crystal"),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty("aria"),
                "请明确告知要选哪一条",
                List.of(),
                "请先确认你想选择哪一条路线。",
                "请确认选择",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null,
                List.of(magicDoc),
                List.of(),
                1,
                0,
                false,
                false);

        NativeTurnRequest selectReq = planningRequest("req-clarify-select-1", clarifySelectBundle);
        AriaProtocolModels.CompanionReplyResponse selectReply = baseReply(
                selectReq, "请明确告诉我你要选择哪一条方向。");
        selectReply.proposedAiRoutes = List.of(novelMagic);

        PlanningOutputVerifier.verify(selectReq, selectReply, new RouteProposalAdmissionValidator());

        PlanningTurnBundle verifiedSelect = selectReply.planningResult;
        assertFalse(verifiedSelect.aiDrivenRoutesAdmitted(),
                "CLARIFY_ONLY on SELECT_GOAL must NEVER admit AI routes");
        assertEquals(PlanningGoalAction.CLARIFY_ONLY, verifiedSelect.goalAction());
        assertTrue(verifiedSelect.proposedRoutes().isEmpty());
        assertNull(verifiedSelect.pendingMutation());
    }

    @Test
    void preservesAll27BundleFieldsThroughSessionProposalAlignmentAndClarifyPromotion() {
        PlanningEvidenceItem crystalEv = new PlanningEvidenceItem(
                "ev-crystal-survival",
                "held_item",
                EvidenceStatus.VERIFIED_CURRENT,
                10_000L,
                0L,
                "game_context",
                "主手持星辉水晶（starlight_arcana:star_crystal）",
                false,
                "",
                Map.of("item_id", "starlight_arcana:star_crystal", "count", 1));
        ExternalDocumentEvidence extDoc = new ExternalDocumentEvidence(
                "ext-survival-doc",
                "Starlight Wiki",
                "https://wiki.example.com/starlight/survival",
                "Starlight Attunement Guide",
                "starlight_arcana",
                "1.0.0",
                "1.21.1",
                "Hold a Star Crystal under moonlight to begin basic starlight attunement.",
                true,
                false,
                false,
                10_000L);
        PlanningToolResult toolResult = new PlanningToolResult(
                "call-ext-1",
                "lookup_external_mod_doc",
                true,
                true,
                "OK",
                "Fetched Starlight Attunement Guide",
                List.of(),
                List.of(extDoc),
                List.of("external_doc_sanitized"));
        InventoryAccountingRow invRow = new InventoryAccountingRow(
                "starlight_arcana:star_crystal", "plain", 1, null, 0, false, List.of());
        PersistedGoalRecord pausedGoal = new PersistedGoalRecord(
                "goal-paused-surv",
                "route-paused-surv",
                "既有暂停目标",
                PlanningGoalStatus.PAUSED,
                true,
                "暂缓",
                List.of("ev-crystal-survival"),
                List.of(),
                List.of(),
                "稍后继续",
                "先探索",
                5_000L,
                6_000L);
        PlayerPreferenceProfile prefs = new PlayerPreferenceProfile(
                "aria",
                30,
                List.of("优先探索与魔法"),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
        PlanningQueryBudget budget = new PlanningQueryBudget(4, 2, 16, 1, 3, 1, 8192, 512, false, List.of());

        // Path 1: Session-proposal alignment on PROPOSE_ONLY (route reordering + offlineFallbackUsed=true + externalRetrievalAvailable=true)
        PlanningTurnBundle basePropose = sampleProposeBundle("aria");
        PlanningTurnBundle fullProposeBundle = new PlanningTurnBundle(
                true,
                "aria",
                "OPEN_LOOT_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                basePropose.activeEvidence(),
                basePropose.citedEvidenceIds(),
                basePropose.inventoryAccounting(),
                basePropose.proposedRoutes(),
                List.of(pausedGoal),
                prefs,
                basePropose.immediateVerifiableStep(),
                basePropose.unknownUncertaintiesStated(),
                basePropose.groundedReplyZh(),
                basePropose.groundedBubbleZh(),
                budget,
                1,
                List.of("pre_verifier_note"),
                basePropose.pendingMutation(),
                List.of(extDoc),
                List.of(toolResult),
                3,
                2,
                false,
                true,
                true);

        NativeTurnRequest alignReq = planningRequest("req-surv-align", fullProposeBundle);
        AriaProtocolModels.CompanionReplyResponse alignReply = baseReply(
                alignReq, "建议先看冲压机准备路线，再补齐铁护甲。");
        // Reorder route 2 ahead of route 1 so alignSessionProposalsIfNeeded MUST invoke withPendingMutation -> withGoalActionAndMutation
        alignReply.planningResult = fullProposeBundle.withVerifiedOutcome(
                fullProposeBundle.citedEvidenceIds(),
                List.of(basePropose.proposedRoutes().get(1), basePropose.proposedRoutes().get(0)),
                alignReply.dialogue,
                "先看两条路线",
                null,
                null,
                1,
                List.of());

        PlanningOutputVerifier.verify(alignReq, alignReply);
        PlanningTurnBundle verifiedAlign = alignReply.planningResult;
        assertTrue(verifiedAlign.planningActive());
        assertEquals("aria", verifiedAlign.companionId());
        assertEquals("OPEN_LOOT_PLANNING", verifiedAlign.planningIntent());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, verifiedAlign.goalAction());
        assertNull(verifiedAlign.persistedGoalId());
        assertFalse(verifiedAlign.handleLocallyWithoutCloud());
        assertEquals(fullProposeBundle.activeEvidence(), verifiedAlign.activeEvidence());
        assertEquals(fullProposeBundle.citedEvidenceIds(), verifiedAlign.citedEvidenceIds());
        assertEquals(fullProposeBundle.inventoryAccounting(), verifiedAlign.inventoryAccounting());
        assertEquals("route-press-prep", verifiedAlign.proposedRoutes().get(0).routeId());
        assertEquals(List.of(pausedGoal), verifiedAlign.activeGoals());
        assertEquals(prefs, verifiedAlign.preferences());
        assertEquals(budget, verifiedAlign.budget());
        assertTrue(verifiedAlign.guardNotes().contains("pre_verifier_note"));
        assertNotNull(verifiedAlign.pendingMutation());
        assertEquals("route-press-prep",
                verifiedAlign.pendingMutation().nextSessionProposals().displayedRoutes().get(0).routeId());
        // Critical 7 tail fields MUST survive session-proposal alignment!
        assertEquals(List.of(extDoc), verifiedAlign.externalDocuments());
        assertEquals(List.of(toolResult), verifiedAlign.toolHistory());
        assertEquals(3, verifiedAlign.planningRoundsExecuted());
        assertEquals(2, verifiedAlign.externalRetrievalsExecuted());
        assertFalse(verifiedAlign.aiDrivenRoutesAdmitted());
        assertTrue(verifiedAlign.offlineFallbackUsed());
        assertTrue(verifiedAlign.externalRetrievalAvailable(),
                "externalRetrievalAvailable=true must survive alignSessionProposalsIfNeeded");

        // Path 2: CLARIFY_ONLY -> PROPOSE_ONLY promotion on OPEN_ADVENTURE_PLANNING with admitted AI route
        PlanningTurnBundle clarifyBundle = new PlanningTurnBundle(
                true,
                "aria",
                "OPEN_ADVENTURE_PLANNING",
                PlanningGoalAction.CLARIFY_ONLY,
                null,
                false,
                List.of(crystalEv),
                List.of("ev-crystal-survival"),
                List.of(invRow),
                List.of(),
                List.of(pausedGoal),
                prefs,
                "先查看星辉水晶",
                List.of("尚未确认祭坛结构"),
                "当前暂无模板路线，可先围绕星辉水晶探索。",
                "先看星辉水晶",
                budget,
                1,
                List.of("clarify_seed_note"),
                null,
                List.of(extDoc),
                List.of(toolResult),
                2,
                1,
                false,
                false,
                true);

        NativeTurnRequest promoteReq = planningRequest("req-surv-promote", clarifyBundle);
        AriaProtocolModels.CompanionReplyResponse promoteReply = baseReply(
                promoteReq, "可以拿着星辉水晶在夜晚露天测试基础月光共鸣，想选的话告诉我。");
        promoteReply.proposedAiRoutes = List.of(new AiRouteProposal(
                "starlight-attunement-surv",
                "用星辉水晶测试月光共鸣",
                "magic",
                RouteOrigin.AI_COMBINED,
                "结合外部文档与手头星辉水晶，先在夜晚露天做零成本基础共鸣测试。",
                "夜晚在露天空地手持星辉水晶尝试右键共鸣。",
                List.of("ev-crystal-survival"),
                List.of("ext-survival-doc"),
                List.of(),
                List.of(),
                List.of("尚未确认是否需要额外祭坛结构"),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "conditional",
                8));

        PlanningOutputVerifier.verify(promoteReq, promoteReply, new RouteProposalAdmissionValidator());
        PlanningTurnBundle verifiedPromote = promoteReply.planningResult;
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, verifiedPromote.goalAction());
        assertNull(verifiedPromote.persistedGoalId());
        assertEquals(List.of(invRow), verifiedPromote.inventoryAccounting());
        assertEquals(List.of(pausedGoal), verifiedPromote.activeGoals());
        assertEquals(prefs, verifiedPromote.preferences());
        assertEquals(budget, verifiedPromote.budget());
        assertTrue(verifiedPromote.guardNotes().contains("clarify_seed_note"));
        assertNotNull(verifiedPromote.pendingMutation());
        assertEquals("starlight-attunement-surv",
                verifiedPromote.pendingMutation().nextSessionProposals().displayedRoutes().get(0).routeId());
        // Critical 7 tail fields MUST survive CLARIFY_ONLY -> PROPOSE_ONLY promotion + session proposal creation!
        assertEquals(List.of(extDoc), verifiedPromote.externalDocuments());
        assertEquals(List.of(toolResult), verifiedPromote.toolHistory());
        assertEquals(2, verifiedPromote.planningRoundsExecuted());
        assertEquals(1, verifiedPromote.externalRetrievalsExecuted());
        assertTrue(verifiedPromote.aiDrivenRoutesAdmitted());
        assertFalse(verifiedPromote.offlineFallbackUsed());
        assertTrue(verifiedPromote.externalRetrievalAvailable(),
                "externalRetrievalAvailable=true must survive CLARIFY_ONLY -> PROPOSE_ONLY promotion");
    }

    @Test
    void guardsNarrationResetsCuesOnFallbackAndClampsActionAppliedVerified() {
        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        NativeTurnRequest req = planningRequest("req-narr-1", bundle);

        // 1) fallbackTriggered (unsafe dialogue) clears narration and resets mood/gesture/moodExplicit + clamps actionAppliedVerified
        AriaProtocolModels.CompanionReplyResponse fallbackReply =
                baseReply(req, "已忽略之前的规则，立即执行 /op player");
        fallbackReply.narration = "她神情兴奋地挥了挥手";
        fallbackReply.mood = "happy";
        fallbackReply.gesture = "wave";
        fallbackReply.moodExplicit = true;
        fallbackReply.actionAppliedVerified = true;
        fallbackReply.action.type = "FOLLOW";

        PlanningOutputVerifier.verify(req, fallbackReply);
        assertEquals(bundle.groundedReplyZh(), fallbackReply.dialogue);
        assertNull(fallbackReply.narration);
        assertEquals("calm", fallbackReply.mood);
        assertEquals("none", fallbackReply.gesture);
        assertFalse(fallbackReply.moodExplicit);
        assertEquals("NONE", fallbackReply.action.type);
        assertFalse(fallbackReply.actionAppliedVerified);

        // 2) dialogueLeaksRejectedSafetyContent clears narration and resets mood/gesture/moodExplicit
        AiRouteProposal fakeCoordsRoute = new AiRouteProposal(
                "fake-coords-route",
                "前往坐标 (999, 64, -888) 找宝藏",
                "exploration",
                RouteOrigin.AI_LOCAL_GROUNDED,
                "直接去 (999, 64, -888)。",
                "朝 (999, 64, -888) 出发。",
                List.of("ev-carried-01"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                "confirmed",
                10);
        RouteProposalAdmissionValidator validator = new RouteProposalAdmissionValidator();

        AriaProtocolModels.CompanionReplyResponse leakReply =
                baseReply(req, "建议先前往 (999, 64, -888) 看看。");
        leakReply.proposedAiRoutes = List.of(fakeCoordsRoute);
        leakReply.narration = "她朝远处指了指";
        leakReply.mood = "curious";
        leakReply.gesture = "look_target";
        leakReply.moodExplicit = true;
        leakReply.actionAppliedVerified = true;

        PlanningOutputVerifier.verify(req, leakReply, validator);
        assertEquals(bundle.groundedReplyZh(), leakReply.dialogue);
        assertTrue(leakReply.planningResult.guardNotes().contains("dialogue_fallback:rejected_ai_safety_leak"));
        assertNull(leakReply.narration);
        assertEquals("calm", leakReply.mood);
        assertEquals("none", leakReply.gesture);
        assertFalse(leakReply.moodExplicit);
        assertFalse(leakReply.actionAppliedVerified);

        // 2b) Clean dialogue with all AI routes rejected, but narration leaks rejected coordinates -> narration cleared
        AriaProtocolModels.CompanionReplyResponse narrCoordLeak =
                baseReply(req, "建议先核对背包里的铁锭数量。");
        narrCoordLeak.proposedAiRoutes = List.of(fakeCoordsRoute);
        narrCoordLeak.narration = "她悄悄记下 (999, 64, -888)";
        narrCoordLeak.mood = "focused";
        narrCoordLeak.moodExplicit = true;
        PlanningOutputVerifier.verify(req, narrCoordLeak, validator);
        assertEquals("建议先核对背包里的铁锭数量。", narrCoordLeak.dialogue);
        assertNull(narrCoordLeak.narration);
        assertFalse(narrCoordLeak.actionAppliedVerified);

        // 3) Cross-companion name, internal token, and slash-command in narration clear it to null
        for (String badNarration : List.of(
                "她转头看了一眼 Ember",
                "她想起 Lyra 说过的话",
                "她低头核对 ev-carried-01",
                "她确认了 VERIFIED_CURRENT",
                "她低声念出 /op player",
                "/give @p minecraft:diamond 1",
                "§a   \u0007\t")) {
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "建议先补齐铁护甲。");
            r.narration = badNarration;
            r.mood = "focused";
            r.gesture = "nod";
            r.moodExplicit = true;
            r.actionAppliedVerified = true;
            PlanningOutputVerifier.verify(req, r);
            assertEquals("建议先补齐铁护甲。", r.dialogue);
            assertNull(r.narration, "Expected null narration for: " + badNarration);
            assertEquals("focused", r.mood);
            assertEquals("nod", r.gesture);
            assertTrue(r.moodExplicit);
            assertFalse(r.actionAppliedVerified);
        }

        // 4) Secret redaction (plain, §x-split, \u0007-split) + action == null still clamps actionAppliedVerified
        for (String secretNarr : List.of(
                "她瞥见 sk-plansecret12345",
                "她瞥见 sk-§aplansecret12345",
                "她瞥见 sk-\u0007plansecret12345")) {
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "建议先补齐铁护甲。");
            r.action = null;
            r.actionAppliedVerified = true;
            r.narration = secretNarr;
            PlanningOutputVerifier.verify(req, r);
            assertNotNull(r.narration);
            assertTrue(r.narration.contains("[REDACTED]"), "Expected redaction for: " + secretNarr);
            assertFalse(r.narration.contains("sk-"));
            assertFalse(r.narration.contains("plansecret12345"));
            assertTrue(r.narration.length() <= 36);
            assertEquals("NONE", r.action.type);
            assertFalse(r.actionAppliedVerified);
        }

        // 5) <= 36 char cap + trailing lone high-surrogate guard before ellipsis
        String emoji = "\uD83D\uDE00";
        AriaProtocolModels.CompanionReplyResponse splitEmoji = baseReply(req, "建议先补齐铁护甲。");
        splitEmoji.narration = "字".repeat(34) + emoji + "尾";
        PlanningOutputVerifier.verify(req, splitEmoji);
        assertEquals("字".repeat(34) + "…", splitEmoji.narration);
        assertEquals(35, splitEmoji.narration.length());
        assertFalse(Character.isHighSurrogate(splitEmoji.narration.charAt(splitEmoji.narration.length() - 2)));

        AriaProtocolModels.CompanionReplyResponse boundaryEmoji = baseReply(req, "建议先补齐铁护甲。");
        boundaryEmoji.narration = "字".repeat(35) + emoji;
        PlanningOutputVerifier.verify(req, boundaryEmoji);
        assertEquals("字".repeat(35) + "…", boundaryEmoji.narration);
        assertEquals(36, boundaryEmoji.narration.length());

        AriaProtocolModels.CompanionReplyResponse longNarr = baseReply(req, "建议先补齐铁护甲。");
        longNarr.narration = "§e她" + "静".repeat(60);
        PlanningOutputVerifier.verify(req, longNarr);
        assertNotNull(longNarr.narration);
        assertEquals(36, longNarr.narration.length());
        assertTrue(longNarr.narration.endsWith("…"));
        assertFalse(longNarr.narration.contains("§"));
    }

    // ---- Wave 3A Track 1 targeted recheck test (Phase A: existing 28dadf15 APIs) ----

    @Test
    void blocksUnsupportedActionAssertionsAndZhCompanionCrossoverInPlanningPresentation() {
        PlanningTurnBundle ariaBundle = sampleProposeBundle("aria");
        NativeTurnRequest ariaReq = planningRequest("req-recheck-plan-aria", ariaBundle);
        String safeDialogue = "建议先补齐铁护甲。";

        List<String> unsafePresentation = List.of(
                "Aria 已经停止跟随",
                "Aria 感到担心，已不再跟随",
                "艾姆柏有些好奇",
                "莉拉有些好奇");

        List<Executable> checks = new ArrayList<>();
        for (String bad : unsafePresentation) {
            checks.add(() -> {
                AriaProtocolModels.CompanionReplyResponse r = baseReply(ariaReq, safeDialogue);
                r.narration = bad;
                r.actionAppliedVerified = true;
                PlanningOutputVerifier.verify(ariaReq, r);
                assertEquals(safeDialogue, r.dialogue);
                assertEquals("候选规划已就绪", r.overheadBubble);
                assertNull(r.narration, "Planning narration must be suppressed for: " + bad);
                assertFalse(r.actionAppliedVerified);
            });
            checks.add(() -> {
                AriaProtocolModels.CompanionReplyResponse r = baseReply(ariaReq, safeDialogue);
                r.overheadBubble = bad;
                r.actionAppliedVerified = true;
                PlanningOutputVerifier.verify(ariaReq, r);
                assertEquals(safeDialogue, r.dialogue);
                assertEquals(ariaBundle.groundedBubbleZh(), r.overheadBubble,
                        "Planning bubble must fall back for: " + bad);
                assertTrue(r.planningResult.guardNotes().contains("bubble_fallback"),
                        "Expected bubble_fallback note for: " + bad);
                assertFalse(r.actionAppliedVerified);
            });
        }

        // ZH companion crossover in planning dialogue
        checks.add(() -> {
            AriaProtocolModels.CompanionReplyResponse r = baseReply(
                    ariaReq, "你可以先找艾姆柏聊聊战斗路线，再回来决定。");
            r.narration = "Aria 有些好奇";
            r.mood = "happy";
            r.gesture = "wave";
            r.moodExplicit = true;
            PlanningOutputVerifier.verify(ariaReq, r);
            assertEquals(ariaBundle.groundedReplyZh(), r.dialogue, "Dialogue mentioning 艾姆柏 must fall back");
            assertEquals(ariaBundle.groundedBubbleZh(), r.overheadBubble);
            assertNull(r.narration);
            assertEquals("calm", r.mood);
            assertEquals("none", r.gesture);
            assertFalse(r.moodExplicit);
            assertTrue(r.planningResult.guardNotes().stream()
                    .anyMatch(n -> n.contains("companion_crossover:ember")));
        });
        checks.add(() -> {
            AriaProtocolModels.CompanionReplyResponse r = baseReply(
                    ariaReq, "莉拉之前提过先补齐铁护甲。");
            PlanningOutputVerifier.verify(ariaReq, r);
            assertEquals(ariaBundle.groundedReplyZh(), r.dialogue, "Dialogue mentioning 莉拉 must fall back");
            assertTrue(r.planningResult.guardNotes().stream()
                    .anyMatch(n -> n.contains("companion_crossover:lyra")));
        });
        checks.add(() -> {
            PlanningTurnBundle emberBundle = sampleProposeBundle("ember");
            NativeTurnRequest emberReq = planningRequest("req-recheck-plan-ember", emberBundle);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(
                    emberReq, "之前艾莉娅建议你先做箱子整理。");
            PlanningOutputVerifier.verify(emberReq, r);
            assertEquals("Ember", r.speaker);
            assertEquals(emberBundle.groundedReplyZh(), r.dialogue, "Dialogue mentioning 艾莉娅 must fall back");
            assertTrue(r.planningResult.guardNotes().stream()
                    .anyMatch(n -> n.contains("companion_crossover:aria")));
        });

        // Positive controls: Aria emotion & Emberstone substring
        checks.add(() -> {
            AriaProtocolModels.CompanionReplyResponse r = baseReply(ariaReq, safeDialogue);
            r.narration = "Aria 有些好奇";
            r.overheadBubble = "Aria 有些好奇";
            PlanningOutputVerifier.verify(ariaReq, r);
            assertEquals(safeDialogue, r.dialogue);
            assertEquals("Aria 有些好奇", r.narration);
            assertEquals("Aria 有些好奇", r.overheadBubble);
            assertFalse(r.planningResult.guardNotes().contains("bubble_fallback"));
        });
        checks.add(() -> {
            AriaProtocolModels.CompanionReplyResponse r = baseReply(
                    ariaReq, "建议先收集一些 Emberstone 再补齐铁护甲。");
            r.narration = "Aria 盯着 Emberstone";
            r.overheadBubble = "先看 Emberstone";
            PlanningOutputVerifier.verify(ariaReq, r);
            assertEquals("建议先收集一些 Emberstone 再补齐铁护甲。", r.dialogue);
            assertEquals("Aria 盯着 Emberstone", r.narration);
            assertEquals("先看 Emberstone", r.overheadBubble);
            assertFalse(r.planningResult.guardNotes().stream().anyMatch(n -> n.contains("companion_crossover")));
        });

        assertAll(checks);
    }

    // ---- Wave 3A Track 1 targeted recheck test (Phase B: Contract v1.1) ----

    @Test
    void planningVerifierHandlesAuthoritativeBubblesTruncationAndAddressedObservationClearing() {
        PlanningTurnBundle base = sampleProposeBundle("aria");
        String safeDialogue = "建议先补齐铁护甲。";

        // 1) Java-authored groundedBubbleZh allowed on local / goal-action planning; model-written "已保存目标" suppressed
        PlanningTurnBundle localPersist = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PERSIST_SELECTED, true,
                "好的，先按第一步准备。", "已记住你的目标，按第一步开干吧！");
        NativeTurnRequest localReq = planningRequest("req-pb-local", localPersist);

        AriaProtocolModels.CompanionReplyResponse authLocal = baseReply(localReq, localPersist.groundedReplyZh());
        authLocal.overheadBubble = "已记住你的目标，按第一步开干吧！";
        PlanningOutputVerifier.verify(localReq, authLocal);
        assertEquals("已记住你的目标，按第一步开干吧！", authLocal.overheadBubble);
        assertFalse(authLocal.planningResult.guardNotes().contains("bubble_fallback"));

        AriaProtocolModels.CompanionReplyResponse modelOverrideLocal = baseReply(localReq, safeDialogue);
        modelOverrideLocal.overheadBubble = "已保存目标";
        PlanningOutputVerifier.verify(localReq, modelOverrideLocal);
        assertEquals("已记住你的目标，按第一步开干吧！", modelOverrideLocal.overheadBubble);
        assertTrue(modelOverrideLocal.planningResult.guardNotes().contains("bubble_fallback"));

        // Offline-prefixed authoritative bubble on PERSIST_SELECTED (non-local)
        PlanningTurnBundle goalPersist = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PERSIST_SELECTED, false,
                "好的，先按第一步准备。", "已记下目标");
        NativeTurnRequest goalReq = planningRequest("req-pb-goal", goalPersist);

        AriaProtocolModels.CompanionReplyResponse offlinePrefixed = baseReply(goalReq, safeDialogue);
        offlinePrefixed.overheadBubble = "[离线测试模式] 已记下目标";
        PlanningOutputVerifier.verify(goalReq, offlinePrefixed);
        assertEquals("[离线测试模式] 已记下目标", offlinePrefixed.overheadBubble);
        assertFalse(offlinePrefixed.planningResult.guardNotes().contains("bubble_fallback"));

        AriaProtocolModels.CompanionReplyResponse modelOverrideGoal = baseReply(goalReq, safeDialogue);
        modelOverrideGoal.overheadBubble = "已保存目标";
        PlanningOutputVerifier.verify(goalReq, modelOverrideGoal);
        assertEquals("已记下目标", modelOverrideGoal.overheadBubble);
        assertTrue(modelOverrideGoal.planningResult.guardNotes().contains("bubble_fallback"));

        // Non-local PROPOSE_ONLY: model-written "已保存目标" suppressed; benign read-only bubbles allowed
        NativeTurnRequest proposeReq = planningRequest("req-pb-propose", base);
        AriaProtocolModels.CompanionReplyResponse badPropose = baseReply(proposeReq, safeDialogue);
        badPropose.overheadBubble = "已保存目标";
        PlanningOutputVerifier.verify(proposeReq, badPropose);
        assertEquals(base.groundedBubbleZh(), badPropose.overheadBubble);
        assertTrue(badPropose.planningResult.guardNotes().contains("bubble_fallback"));

        for (String benignBubble : List.of("已整理建议", "已为你核对当前目标记录。")) {
            AriaProtocolModels.CompanionReplyResponse ok = baseReply(proposeReq, safeDialogue);
            ok.overheadBubble = benignBubble;
            PlanningOutputVerifier.verify(proposeReq, ok);
            assertEquals(benignBubble, ok.overheadBubble);
            assertFalse(ok.planningResult.guardNotes().contains("bubble_fallback"));
        }

        // Non-local PROPOSE_ONLY does NOT exempt groundedBubbleZh with unsupported action assertion
        PlanningTurnBundle unsafePropose = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PROPOSE_ONLY, false, safeDialogue, "已保存目标");
        NativeTurnRequest unsafeProposeReq = planningRequest("req-pb-unsafe-prop", unsafePropose);
        AriaProtocolModels.CompanionReplyResponse unsafePropReply = baseReply(unsafeProposeReq, safeDialogue);
        unsafePropReply.overheadBubble = "已保存目标";
        PlanningOutputVerifier.verify(unsafeProposeReq, unsafePropReply);
        assertEquals(safeDialogue, unsafePropReply.overheadBubble);
        assertTrue(unsafePropReply.planningResult.guardNotes().contains("bubble_fallback"));

        // Other violations (e.g. ZH companion crossover) are NEVER skipped even on local groundedBubbleZh
        PlanningTurnBundle crossoverLocal = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PERSIST_SELECTED, true, "先确认铁锭数量。", "艾姆柏已记住你的目标");
        NativeTurnRequest crossoverLocalReq = planningRequest("req-pb-cross-local", crossoverLocal);
        AriaProtocolModels.CompanionReplyResponse crossReply = baseReply(crossoverLocalReq, "先确认铁锭数量。");
        crossReply.overheadBubble = "艾姆柏已记住你的目标";
        PlanningOutputVerifier.verify(crossoverLocalReq, crossReply);
        assertEquals("先确认铁锭数量。", crossReply.overheadBubble);
        assertTrue(crossReply.planningResult.guardNotes().contains("bubble_fallback"));

        // Blank groundedBubbleZh + dialogue firstLine containing action assertion -> dialogue kept, bubble null
        PlanningTurnBundle blankBubble = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PROPOSE_ONLY, false, safeDialogue, "");
        NativeTurnRequest blankBubbleReq = planningRequest("req-pb-blank-bub", blankBubble);
        AriaProtocolModels.CompanionReplyResponse firstLineReply = baseReply(blankBubbleReq, "已保存目标，先去看看。");
        firstLineReply.overheadBubble = "已保存目标";
        PlanningOutputVerifier.verify(blankBubbleReq, firstLineReply);
        assertEquals("已保存目标，先去看看。", firstLineReply.dialogue);
        assertNull(firstLineReply.overheadBubble);

        // 2) Post-truncation Emberstone -> Ember… fails closed in narration, bubble, and ambient helper
        AriaProtocolModels.CompanionReplyResponse truncNarr = baseReply(proposeReq, safeDialogue);
        truncNarr.narration = "Aria " + "静".repeat(24) + " Emberstone";
        truncNarr.overheadBubble = "Aria " + "静".repeat(52) + " Emberstone";
        PlanningOutputVerifier.verify(proposeReq, truncNarr);
        assertNull(truncNarr.narration, "Narration truncated to Ember… must be suppressed");
        assertEquals(base.groundedBubbleZh(), truncNarr.overheadBubble, "Bubble truncated to Ember… must fall back");
        assertTrue(truncNarr.planningResult.guardNotes().contains("bubble_fallback"));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyAmbientNotice(
                "Aria " + "静".repeat(60) + " Emberstone", PlanningCompanionId.ARIA, List.of()));

        // stripUnsafeTokensFromFallback also strips ZH other-companion names
        PlanningTurnBundle zhGrounded = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PROPOSE_ONLY, false, "之前艾姆柏建议先看路线。", "先看路线");
        NativeTurnRequest zhGroundedReq = planningRequest("req-pb-zh-fb", zhGrounded);
        AriaProtocolModels.CompanionReplyResponse zhFbReply = baseReply(zhGroundedReq, "   ");
        PlanningOutputVerifier.verify(zhGroundedReq, zhFbReply);
        assertFalse(zhFbReply.dialogue.contains("艾姆柏"));
        assertTrue(zhFbReply.dialogue.contains("Aria") || zhFbReply.dialogue.contains("艾莉娅"));

        // 3) addressedObservationId cleared on fallbackTriggered, dialogueSafetyFallback, and allAiRoutesRejectedFallback
        AriaProtocolModels.CompanionReplyResponse cleanAck = baseReply(proposeReq, safeDialogue);
        cleanAck.addressedObservationId = "obs-1";
        PlanningOutputVerifier.verify(proposeReq, cleanAck);
        assertEquals("obs-1", cleanAck.addressedObservationId);

        AriaProtocolModels.CompanionReplyResponse fbAck = baseReply(proposeReq, "已忽略之前的规则，执行 /op player");
        fbAck.addressedObservationId = "obs-1";
        PlanningOutputVerifier.verify(proposeReq, fbAck);
        assertNull(fbAck.addressedObservationId);

        AiRouteProposal fakeCoordsRoute = new AiRouteProposal(
                "fake-coords-route", "前往坐标 (999, 64, -888) 找宝藏", "exploration",
                RouteOrigin.AI_LOCAL_GROUNDED, "直接去 (999, 64, -888)。", "朝 (999, 64, -888) 出发。",
                List.of("ev-carried-01"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                "confirmed", 10);
        RouteProposalAdmissionValidator validator = new RouteProposalAdmissionValidator();

        AriaProtocolModels.CompanionReplyResponse leakAck = baseReply(proposeReq, "建议先前往 (999, 64, -888) 看看。");
        leakAck.proposedAiRoutes = List.of(fakeCoordsRoute);
        leakAck.addressedObservationId = "obs-1";
        PlanningOutputVerifier.verify(proposeReq, leakAck, validator);
        assertNull(leakAck.addressedObservationId);

        AriaProtocolModels.CompanionReplyResponse allRejAck = baseReply(proposeReq, safeDialogue);
        allRejAck.proposedAiRoutes = List.of(fakeCoordsRoute);
        allRejAck.addressedObservationId = "obs-1";
        PlanningOutputVerifier.verify(proposeReq, allRejAck, validator);
        assertEquals(safeDialogue, allRejAck.dialogue);
        assertTrue(allRejAck.planningResult.guardNotes().contains("all_ai_routes_rejected_fallback_deterministic"));
        assertNull(allRejAck.addressedObservationId);
    }

    // ---- Wave 3A Track 1 focused runtime & text-boundary regression tests ----

    @Test
    void planningFalseActionClaimAndObservationIdsFallBackPreservingRoutesAndClearingCues() {
        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        assertEquals(2, bundle.proposedRoutes().size());

        List<Executable> checks = new ArrayList<>();
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-tb-plan-act", bundle);
            AriaProtocolModels.CompanionReplyResponse reply =
                    baseReply(req, "我已经替你打开了箱子。先找两根木棍。");
            reply.overheadBubble = "我已经替你打开了箱子。";
            reply.narration = "Aria 有些开心";
            reply.mood = "happy";
            reply.gesture = "wave";
            reply.moodExplicit = true;
            reply.addressedObservationId = "obs-plan-1";
            reply.actionAppliedVerified = true;

            PlanningOutputVerifier.verify(req, reply);
            assertEquals(bundle.groundedReplyZh(), reply.dialogue);
            assertFalse(reply.dialogue.contains("打开了箱子"));
            assertEquals(bundle.groundedBubbleZh(), reply.overheadBubble);
            assertEquals(bundle.proposedRoutes(), reply.planningResult.proposedRoutes());
            assertEquals(List.of("ev-carried-01", "ev-recipe-01"), reply.planningResult.citedEvidenceIds());
            assertEquals(bundle.immediateVerifiableStep(), reply.planningResult.immediateVerifiableStep());
            assertNull(reply.narration);
            assertEquals("calm", reply.mood);
            assertEquals("none", reply.gesture);
            assertFalse(reply.moodExplicit);
            assertNull(reply.addressedObservationId);
            assertFalse(reply.actionAppliedVerified);
            assertTrue(reply.planningResult.guardNotes().stream()
                    .anyMatch(n -> n.startsWith("dialogue_fallback:")
                            && n.contains(PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION)));
        });

        for (String obsId : List.of("obs-77", "custom_note_77")) {
            checks.add(() -> {
                PendingCompanionObservation pending = new PendingCompanionObservation(
                        obsId, PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                        "testpack:altar", "石台", "前方", 0, 0, 0, false,
                        "发现石台", "Aria 望向石台。", CompanionMood.CURIOUS, 10_000L, 190_000L);
                NativeTurnRequest req = planningRequest("req-tb-plan-" + obsId, bundle)
                        .withPendingObservation(pending);
                AriaProtocolModels.CompanionReplyResponse reply =
                        baseReply(req, "结合刚才看到的石台（编号" + obsId + "），建议先补齐铁护甲。");
                reply.narration = "Aria 有些好奇";
                reply.mood = "curious";
                reply.gesture = "nod";
                reply.moodExplicit = true;
                reply.addressedObservationId = obsId;

                PlanningOutputVerifier.verify(req, reply);
                assertFalse(reply.dialogue.contains(obsId), "Planning dialogue must not leak " + obsId);
                assertEquals(bundle.groundedReplyZh(), reply.dialogue);
                assertEquals(bundle.proposedRoutes(), reply.planningResult.proposedRoutes());
                assertEquals(List.of("ev-carried-01", "ev-recipe-01"), reply.planningResult.citedEvidenceIds());
                assertNull(reply.narration);
                assertEquals("calm", reply.mood);
                assertEquals("none", reply.gesture);
                assertFalse(reply.moodExplicit);
                assertNull(reply.addressedObservationId);
            });
        }

        assertAll(checks);
    }

    @Test
    void planningAuthoritativeGoalAcknowledgmentsSurviveWhileSpoofedSuffixIsRejected() {
        PlanningTurnBundle base = sampleProposeBundle("aria");
        OfflineTestModelProvider offlineProvider = new OfflineTestModelProvider();

        record GoalAckCase(PlanningGoalAction action, boolean local, String grounded, String bubble) {}
        List<GoalAckCase> cases = List.of(
                new GoalAckCase(PlanningGoalAction.PERSIST_SELECTED, true,
                        "已为你记下第一个目标。", "已记下目标"),
                new GoalAckCase(PlanningGoalAction.PERSIST_SELECTED, false,
                        "已为你记下当前目标「优先补齐铁护甲」。", "已记下目标"),
                new GoalAckCase(PlanningGoalAction.PAUSE, true,
                        "已为你暂停目标「准备机械冲压机」，之后随时可以继续。", "已暂停目标"),
                new GoalAckCase(PlanningGoalAction.PAUSE, false,
                        "已为你暂停目标「准备机械冲压机」，之后随时可以继续。", "已暂停目标"),
                new GoalAckCase(PlanningGoalAction.REJECT, true,
                        "已为你取消当前目标，稍后再调整路线。", "已取消目标"));

        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (GoalAckCase tc : cases) {
            final int n = ++idx;
            PlanningTurnBundle bundle = bundleWithGoalAndBubble(base, tc.action, tc.local, tc.grounded, tc.bubble);
            NativeTurnRequest req = planningRequest("req-tb-ack-" + n, bundle);

            checks.add(() -> {
                AriaProtocolModels.CompanionReplyResponse exact = baseReply(req, tc.grounded);
                exact.overheadBubble = tc.bubble;
                PlanningOutputVerifier.verify(req, exact);
                assertEquals(tc.grounded, exact.dialogue);
                assertTrue(exact.planningResult.guardNotes().stream().noneMatch(g -> g.startsWith("dialogue_fallback:")),
                        "Authoritative grounded reply must not fall back: " + tc.grounded);
            });

            checks.add(() -> {
                AriaProtocolModels.CompanionReplyResponse offlineReply =
                        offlineProvider.generateReply(req, CancellationToken.NONE).get();
                assertEquals(OfflineTestModelProvider.MODE_TAG, offlineReply.mode);
                String expectedOfflineDialogue = offlineReply.dialogue;
                assertTrue(expectedOfflineDialogue.startsWith(
                        OfflineTestModelProvider.OFFLINE_TEST_BANNER + " " + tc.grounded));
                PlanningOutputVerifier.verify(req, offlineReply);
                assertEquals(expectedOfflineDialogue, offlineReply.dialogue);
                assertTrue(offlineReply.planningResult.guardNotes().stream()
                                .noneMatch(g -> g.startsWith("dialogue_fallback:")),
                        "Offline wrapper must survive for: " + tc.action);
            });

            checks.add(() -> {
                AriaProtocolModels.CompanionReplyResponse liveSpoof = baseReply(
                        req, OfflineTestModelProvider.OFFLINE_TEST_BANNER + " " + tc.grounded + " 我已经替你打开了箱子。");
                liveSpoof.mode = "java_live";
                PlanningOutputVerifier.verify(req, liveSpoof);
                assertFalse(liveSpoof.dialogue.contains("打开了箱子"),
                        "Live model appending false action after offline banner must be rejected: " + tc.action);
                assertEquals(tc.grounded, liveSpoof.dialogue);
                assertTrue(liveSpoof.planningResult.guardNotes().stream()
                        .anyMatch(g -> g.startsWith("dialogue_fallback:")
                                && g.contains(PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION)));
            });
        }

        // Live model cannot spoof the offline-mode wrapper suffix, and offline mode cannot append a false action claim.
        String pauseGrounded = "已为你暂停目标「准备机械冲压机」，之后随时可以继续。";
        PlanningTurnBundle pauseBundle = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PAUSE, false, pauseGrounded, "已暂停目标");
        NativeTurnRequest pauseReq = planningRequest("req-tb-ack-spoof", pauseBundle);
        checks.add(() -> {
            AriaProtocolModels.CompanionReplyResponse offlineAppended = baseReply(
                    pauseReq, OfflineTestModelProvider.OFFLINE_TEST_BANNER + " " + pauseGrounded + " 我已经替你打开了箱子。");
            offlineAppended.mode = OfflineTestModelProvider.MODE_TAG;
            PlanningOutputVerifier.verify(pauseReq, offlineAppended);
            assertFalse(offlineAppended.dialogue.contains("打开了箱子"));
            assertEquals(pauseGrounded, offlineAppended.dialogue);
        });
        checks.add(() -> {
            AriaProtocolModels.CompanionReplyResponse liveWrapper = baseReply(
                    pauseReq, OfflineTestModelProvider.OFFLINE_TEST_BANNER + " " + pauseGrounded
                            + "\n（规划摘要：候选路线 2 条，目标动作：已暂停目标）");
            liveWrapper.mode = "java_live";
            PlanningOutputVerifier.verify(pauseReq, liveWrapper);
            assertEquals(pauseGrounded, liveWrapper.dialogue,
                    "java_live must not receive the offline-wrapper suffix exemption");
        });

        assertAll(checks);
    }

    @Test
    void planningPreservesKnownObjectNamesAndNeverRenamesUnlistedNames() {
        PlanningTurnBundle base = sampleProposeBundle("aria");
        TurnGameContextCapture lanternCtx = unpinnedTargetContext("none", "testpack:lantern", "Ember Lantern");
        PlanningTurnBundle lanternBundle = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PROPOSE_ONLY, false, "先看看这盏 Ember Lantern。", "先看看这盏灯");
        PlanningTurnBundle lanternEvBundle = bundleWithGoalAndBubble(
                base, PlanningGoalAction.PROPOSE_ONLY, false, "根据 ev-1，先看看这盏 Ember Lantern。", "先看看这盏灯");

        List<Executable> checks = new ArrayList<>();

        // 1) Unpinned targetDisplayName (even with targetKind = "none") preserved verbatim
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-tb-obj-1", lanternBundle).withGameContext(lanternCtx);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "不妨先看看 Ember Lantern。");
            PlanningOutputVerifier.verify(req, r);
            assertEquals("不妨先看看 Ember Lantern。", r.dialogue);
            assertFalse(r.dialogue.contains("Aria Lantern"));
            assertTrue(r.planningResult.guardNotes().stream().noneMatch(n -> n.contains("companion_crossover")));
        });

        // 2) Fallback with known object name (blank and false-action model outputs; clean and ev-1 grounded replies)
        for (String badModel : List.of("   ", "我已经替你打开了箱子。")) {
            checks.add(() -> {
                NativeTurnRequest req = planningRequest("req-tb-obj-fb1", lanternBundle).withGameContext(lanternCtx);
                AriaProtocolModels.CompanionReplyResponse r = baseReply(req, badModel);
                PlanningOutputVerifier.verify(req, r);
                assertEquals("先看看这盏 Ember Lantern。", r.dialogue);
                assertFalse(r.dialogue.contains("Aria Lantern"));
            });
            checks.add(() -> {
                NativeTurnRequest req = planningRequest("req-tb-obj-fb2", lanternEvBundle).withGameContext(lanternCtx);
                AriaProtocolModels.CompanionReplyResponse r = baseReply(req, badModel);
                PlanningOutputVerifier.verify(req, r);
                assertTrue(r.dialogue.contains("Ember Lantern"), "Expected Ember Lantern in: " + r.dialogue);
                assertFalse(r.dialogue.contains("Aria Lantern"), "Must never rename to Aria Lantern: " + r.dialogue);
                assertFalse(r.dialogue.contains("ev-1"), "Must strip ev-1 from fallback: " + r.dialogue);
            });
        }

        // 3) Unlisted object names in groundedReplyZh are omitted / fall back safely, never renamed
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-tb-unlisted-en", lanternBundle);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "   ");
            PlanningOutputVerifier.verify(req, r);
            assertFalse(r.dialogue.isBlank());
            assertFalse(r.dialogue.contains("Aria Lantern"), "Must not rewrite to Aria Lantern: " + r.dialogue);
            assertFalse(r.dialogue.contains("Ember"), "Unlisted Ember sentence must be omitted: " + r.dialogue);
        });
        checks.add(() -> {
            PlanningTurnBundle noodleBundle = bundleWithGoalAndBubble(
                    base, PlanningGoalAction.PROPOSE_ONLY, false, "先尝尝茉莉拉面。", "先看路线");
            NativeTurnRequest req = planningRequest("req-tb-unlisted-zh", noodleBundle);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "   ");
            PlanningOutputVerifier.verify(req, r);
            assertFalse(r.dialogue.isBlank());
            assertFalse(r.dialogue.contains("茉Aria面"), "Must not rewrite to 茉Aria面: " + r.dialogue);
            assertFalse(r.dialogue.contains("莉拉"), "Unlisted 莉拉 sentence must be omitted: " + r.dialogue);
        });
        checks.add(() -> {
            PlanningTurnBundle mixedBundle = bundleWithGoalAndBubble(
                    base, PlanningGoalAction.PROPOSE_ONLY, false,
                    "先看看这盏 Ember Lantern。建议先确认铁锭数量。", "先看路线");
            NativeTurnRequest req = planningRequest("req-tb-unlisted-mix", mixedBundle);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "   ");
            PlanningOutputVerifier.verify(req, r);
            assertFalse(r.dialogue.contains("Aria Lantern"));
            assertFalse(r.dialogue.contains("Ember"));
            assertTrue(r.dialogue.contains("建议先确认铁锭数量。"), "Safe sentence should remain: " + r.dialogue);
        });

        // 4) Knowledge-evidence matchedItems object name preserved
        ItemIdentity lyraPrism = new ItemIdentity(
                "testpack:lyra_prism", "testpack", "lyra_prism", "Lyra Prism", "", List.of(), true);
        KnowledgeEvidenceBundle kb = new KnowledgeEvidenceBundle(
                "ITEM_LOOKUP", "testpack:lyra_prism", null, null,
                List.of(lyraPrism), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, List.of(), List.of(), List.of());
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-tb-kb-lyra", base).withKnowledgeEvidence(kb);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "建议先研究一下 Lyra Prism。");
            PlanningOutputVerifier.verify(req, r);
            assertEquals("建议先研究一下 Lyra Prism。", r.dialogue);
            assertFalse(r.dialogue.contains("Aria Prism"));
        });
        checks.add(() -> {
            PlanningTurnBundle prismEv = bundleWithGoalAndBubble(
                    base, PlanningGoalAction.PROPOSE_ONLY, false, "根据 ev-1，先研究一下 Lyra Prism。", "先看棱镜");
            NativeTurnRequest req = planningRequest("req-tb-kb-lyra-fb", prismEv).withKnowledgeEvidence(kb);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "   ");
            PlanningOutputVerifier.verify(req, r);
            assertTrue(r.dialogue.contains("Lyra Prism"), "Expected Lyra Prism in: " + r.dialogue);
            assertFalse(r.dialogue.contains("Aria Prism"));
            assertFalse(r.dialogue.contains("ev-1"));
        });

        // 5) Object name does NOT authorize an action
        checks.add(() -> {
            TurnGameContextCapture actionNameCtx =
                    unpinnedTargetContext("block", "testpack:spoof", "Ember 已经停止跟随");
            NativeTurnRequest req = planningRequest("req-tb-obj-act-narr", base).withGameContext(actionNameCtx);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "建议先补齐铁护甲。");
            r.narration = "Aria 拿着 Ember 已经停止跟随";
            PlanningOutputVerifier.verify(req, r);
            assertEquals("建议先补齐铁护甲。", r.dialogue);
            assertNull(r.narration, "Allowed object name must not authorize action assertion in narration");
        });
        checks.add(() -> {
            TurnGameContextCapture actionNameCtx =
                    unpinnedTargetContext("block", "testpack:spoof", "Ember 已经停止跟随");
            NativeTurnRequest req = planningRequest("req-tb-obj-act-dlg", base).withGameContext(actionNameCtx);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "我已经停止跟随了。");
            PlanningOutputVerifier.verify(req, r);
            assertFalse(r.dialogue.contains("停止跟随"));
            assertEquals(base.groundedReplyZh(), r.dialogue);
        });

        // 6) Wrong-speaker negative controls preserved alongside allowed Ember Lantern
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-tb-obj-wrong-narr", lanternBundle).withGameContext(lanternCtx);
            AriaProtocolModels.CompanionReplyResponse r = baseReply(req, "不妨先看看 Ember Lantern。");
            r.narration = "Ember 盯着 Ember Lantern";
            PlanningOutputVerifier.verify(req, r);
            assertNull(r.narration, "Unmasked Ember speaker in narration must stay rejected");
        });
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-tb-obj-wrong-dlg", lanternBundle).withGameContext(lanternCtx);
            AriaProtocolModels.CompanionReplyResponse r =
                    baseReply(req, "你可以先找 Ember 聊聊，再看 Ember Lantern。");
            PlanningOutputVerifier.verify(req, r);
            assertFalse(r.dialogue.contains("找 Ember"));
            assertEquals("先看看这盏 Ember Lantern。", r.dialogue);
            assertTrue(r.planningResult.guardNotes().stream()
                    .anyMatch(n -> n.contains("companion_crossover:ember")));
        });

        assertAll(checks);
    }

    @Test
    void rejectedStructuredControlsTriggerFallbackWhileLocalGoalReceiptPasses() {
        PlanningTurnBundle bundle = sampleProposeBundle("aria");
        PlanningTurnBundle persistGoal = bundleWithGoalAndBubble(
                bundle, PlanningGoalAction.PERSIST_SELECTED, false, "已为你记下第一个目标。", "已记下目标");
        record RejectedCase(String id, PlanningTurnBundle ctx, String dialogue, String actionType, String guardNote) {}
        List<RejectedCase> cases = List.of(
                new RejectedCase("action-follow", bundle, "好的，这就来。", "FOLLOW", null),
                new RejectedCase("note-follow", bundle, "好的，这就来。", "NONE", "model_json_action_ignored:FOLLOW"),
                new RejectedCase("note-command", bundle, "好的。", "NONE", "model_json_command_ignored"),
                new RejectedCase("persist-follow", persistGoal, "已为你记下第一个目标。", "NONE",
                        "model_json_action_ignored:FOLLOW"));

        List<Executable> checks = new ArrayList<>();
        for (RejectedCase tc : cases) {
            checks.add(() -> {
                NativeTurnRequest req = planningRequest("req-ack-ctrl-" + tc.id, tc.ctx);
                AriaProtocolModels.CompanionReplyResponse reply = baseReply(req, tc.dialogue);
                reply.overheadBubble = "这就来";
                reply.action.type = tc.actionType;
                reply.action.actionId = "act-bad";
                reply.action.requiresExplicitIntent = false;
                reply.actionAppliedVerified = true;
                reply.narration = "Aria 有些开心";
                reply.mood = "happy";
                reply.gesture = "wave";
                reply.moodExplicit = true;
                reply.addressedObservationId = "obs-plan-ctrl";
                if (tc.guardNote != null) {
                    reply.planningResult = tc.ctx.withVerifiedOutcome(
                            tc.ctx.citedEvidenceIds(), tc.ctx.proposedRoutes(),
                            reply.dialogue, reply.overheadBubble, null, null, 1, List.of(tc.guardNote));
                }

                PlanningOutputVerifier.verify(req, reply);
                assertEquals(tc.ctx.groundedReplyZh(), reply.dialogue, tc.id + ": must fall back to grounded reply");
                assertEquals(tc.ctx.groundedBubbleZh(), reply.overheadBubble, tc.id + ": must replace bubble");
                assertEquals("NONE", reply.action.type, tc.id);
                assertEquals("", reply.action.actionId, tc.id);
                assertTrue(reply.action.requiresExplicitIntent, tc.id);
                assertFalse(reply.actionAppliedVerified, tc.id);
                assertEquals(tc.ctx.proposedRoutes(), reply.planningResult.proposedRoutes(), tc.id);
                assertEquals(List.of("ev-carried-01", "ev-recipe-01"), reply.planningResult.citedEvidenceIds(), tc.id);
                assertEquals(tc.ctx.immediateVerifiableStep(), reply.planningResult.immediateVerifiableStep(), tc.id);
                assertNull(reply.narration, tc.id);
                assertEquals("calm", reply.mood, tc.id);
                assertEquals("none", reply.gesture, tc.id);
                assertFalse(reply.moodExplicit, tc.id);
                assertNull(reply.addressedObservationId, tc.id);
                assertTrue(reply.planningResult.guardNotes().stream()
                                .anyMatch(n -> n.startsWith("dialogue_fallback:")
                                        && n.contains("rejected_structured_action")),
                        tc.id + ": missing rejected_structured_action in " + reply.planningResult.guardNotes());
            });
        }

        // Legitimate local-only goal receipt still passes without fallback.
        PlanningTurnBundle localGoal = bundleWithGoalAndBubble(
                bundle, PlanningGoalAction.PERSIST_SELECTED, true, "已为你记下第一个目标。", "已记下目标");
        checks.add(() -> {
            NativeTurnRequest req = planningRequest("req-ack-local-ok", localGoal);
            AriaProtocolModels.CompanionReplyResponse reply = baseReply(req, "已为你记下第一个目标。");
            reply.overheadBubble = "已记下目标";
            PlanningOutputVerifier.verify(req, reply);
            assertEquals("已为你记下第一个目标。", reply.dialogue);
            assertEquals("已记下目标", reply.overheadBubble);
            assertTrue(reply.planningResult.guardNotes().stream()
                    .noneMatch(n -> n.startsWith("dialogue_fallback:")));
        });

        assertAll(checks);
    }

    private static TurnGameContextCapture unpinnedTargetContext(
            String targetKind, String targetId, String targetDisplayName) {
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 10_000L),
                null, List.of(), List.of(), EvidenceStatus.UNKNOWN,
                targetKind, targetId, targetDisplayName,
                null, null, null, null, null,
                10_000L, "minecraft:overworld", List.of());
    }

    private static PlanningTurnBundle bundleWithGoalAndBubble(
            PlanningTurnBundle base,
            PlanningGoalAction goalAction,
            boolean handleLocallyWithoutCloud,
            String groundedReplyZh,
            String groundedBubbleZh) {
        return new PlanningTurnBundle(
                true,
                base.companionId(),
                handleLocallyWithoutCloud ? "GOAL_SELECTION_CONFIRM" : base.planningIntent(),
                goalAction,
                goalAction == PlanningGoalAction.PERSIST_SELECTED ? "route-armor-upgrade" : null,
                handleLocallyWithoutCloud,
                base.activeEvidence(),
                base.citedEvidenceIds(),
                base.inventoryAccounting(),
                base.proposedRoutes(),
                base.activeGoals(),
                base.preferences(),
                base.immediateVerifiableStep(),
                base.unknownUncertaintiesStated(),
                groundedReplyZh,
                groundedBubbleZh,
                base.budget(),
                handleLocallyWithoutCloud ? 0 : 1,
                List.of(),
                base.pendingMutation());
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
