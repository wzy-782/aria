package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.*;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Real routing, evidence, prompt, response parser and guard chain; only game, LLM and HTTP inputs are fixtures. */
class Wave6PlayerQuestionsTest {
    private static final SessionContext SESSION = new SessionContext("session-one", "save-one", "player-one");
    private static final InstalledModMetadata MOD = InstalledModMetadata.minimal(
            "tidal", "Tidal Studies", "1.1", "1.21.1", "neoforge-21.1.268 (javafml)", true);
    private static final String ITEM = "tidal:signal_finder";
    private static final String DRAGON = "tidal:dragon";
    private final LocalModpackKnowledgeService index = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
            1L, System.currentTimeMillis(), List.of(new ItemIdentity(ITEM, "tidal", "signal_finder", "寻潮针", "", List.of(), true)),
            Map.of(), List.of(), List.of(), true, List.of(), List.of(MOD)));
    private final DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
    private final SaveScopedInventoryService inventory = new SaveScopedInventoryService(visibility);
    private final SaveScopedExplorationService exploration = new SaveScopedExplorationService(visibility);
    private final DefaultExternalKnowledgeLookupService lookup = new DefaultExternalKnowledgeLookupService();
    private final DefaultTurnEvidenceProvider evidence = new DefaultTurnEvidenceProvider(
            index, inventory, visibility, null, lookup, exploration);
    private final FilePlanningMemoryStore memory = FilePlanningMemoryStore.inMemory();
    private final RouteProposalAdmissionValidator validator = new RouteProposalAdmissionValidator(index, inventory, exploration, visibility);
    private final List<ExternalKnowledgeRetrievalPort.RetrievalRequest> queries = new ArrayList<>();
    private final List<JsonObject> messages = new ArrayList<>();
    private final List<String> replies = new ArrayList<>();
    private boolean online = true;
    private boolean serveDocument;
    private final ExternalKnowledgeRetrievalPort documents = new ExternalKnowledgeRetrievalPort() {
        public boolean isAvailable() { return online; }
        public String backendId() { return "synthetic-articles"; }
        public RetrievalResponse retrieve(RetrievalRequest req, CancellationToken token) {
            queries.add(req);
            if (!serveDocument) return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), "no_relevant_document", false);
            return RetrievalResponse.ok(List.of(new ExternalDocumentEvidence("ext-doc-1", "Tidal Studies",
                    "https://docs.example.org/tidal/dragon", "潮龙", "tidal", "1.1", "1.21.1",
                    "龙会跟随潮汐铃的声音。", true, false, false, System.currentTimeMillis())), false);
        }
    };
    private final DefaultPlanningToolExecutor tools = new DefaultPlanningToolExecutor(
            index, inventory, exploration, lookup, visibility, documents, PlanningToolExecutorPort.PlanningLoopConfig.defaults());
    private final AdventurePlanningService plans = new AdventurePlanningService(
            index, inventory, visibility, memory, exploration, lookup, tools, validator);
    private final JavaTurnRuntime runtime = JavaTurnRuntime.forLiveCloud(new NativeModelProvider() {
        public String providerId() { return "scripted-test"; }
        public String modeTag() { return "java_live"; }
        public boolean isTestProvider() { return false; } // exercise the live tool loop without credentials or HTTP
        public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                NativeTurnRequest request, CancellationToken cancellation) {
            var config = CloudProviderConfig.defaults();
            var wire = CloudPromptAssembler.buildTurnRequestPayload(config, request);
            messages.add(wire);
            String content = replies.removeFirst();
            String body = ProtocolConstants.GSON.toJson(Map.of("choices", List.of(Map.of(
                    "finish_reason", "stop", "message", Map.of("content", content)))));
            var result = CloudReplyParser.parseCompletionResponse(body, config.modelId(), "", request.playerMessage(),
                    request.planningContext() == null);
            return CompletableFuture.completedFuture(CloudReplyParser.toCompanionReplyResponse(request, result, ""));
        }
    }, 15000);

    Wave6PlayerQuestionsTest() {
        runtime.setTurnPlanningProvider(plans);
        runtime.setPlanningMemoryPort(memory);
        runtime.setPlanningToolExecutor(tools);
        runtime.setRouteAdmissionValidator(validator);
    }

    @AfterEach void close() {
        runtime.shutdown();
        index.shutdown();
        LocalGuideIndex.EMPTY.publish();
    }

    private static PerceivedObjectSnapshot object(String id, String name) {
        boolean item = ITEM.equals(id);
        return new PerceivedObjectSnapshot(item ? PerceivedObjectKind.ITEM : PerceivedObjectKind.ENTITY, id, "tidal", name,
                "", ModOwnershipResolution.confirmed(MOD, "fixture"), List.of(), item ? 1 : 0, 0, 0, List.of(), Map.of(),
                "", item ? "" : "后方，约 9 格", null, null, "UNKNOWN", EvidenceStatus.VERIFIED_CURRENT, null, List.of());
    }

    private AriaProtocolModels.CompanionReplyResponse ask(String text, boolean held, List<PerceivedObjectSnapshot> nearby,
            String... scripted) throws Exception {
        replies.addAll(List.of(scripted));
        long now = System.currentTimeMillis();
        var hand = held ? MainHandCaptureResult.of(HeldItemSnapshot.of(ITEM, "寻潮针", 1, 0, 0, List.of(), Map.of()),
                "minecraft:overworld", now) : MainHandCaptureResult.empty("minecraft:overworld", now);
        var game = new TurnGameContextCapture(hand, null, List.of(), held ? List.of(ItemStackData.fromHeldItem(hand.mainHandItem())) : List.of(),
                EvidenceStatus.VERIFIED_CURRENT, "none", "", "", null, null, null, null, null, now, "minecraft:overworld",
                List.of(), held ? object(ITEM,"寻潮针") : null, null, "minecraft:plains").withLocationContext("平原", List.of(), "正午", "晴朗");
        String id = "req-" + messages.size();
        var ev = evidence.resolveEvidence(SESSION, text, game);
        var p = plans.preparePlanningTurn(id, SESSION, text, game, ev);
        var req = NativeTurnRequest.fromCapture(id, SESSION, text, false, hand).withGameContext(game)
                .withKnowledgeEvidence(ev).withCompanionId("aria").withNearbyEntitiesInView(nearby);
        var result = runtime.submitTurn(p.planningActive() ? req.withPlanningContext(p) : req).future().get(10, TimeUnit.SECONDS);
        assertTrue(replies.isEmpty());
        return result;
    }

    private JsonObject context() {
        var list = messages.getLast().getAsJsonArray("messages");
        return JsonParser.parseString(list.get(list.size()-1).getAsJsonObject().get("content").getAsString()).getAsJsonObject();
    }

    @Test void implicitNextStepUsesPreviousQuestionButNamedDirectionsDoNot() throws Exception {
        ask("你找我有事？", false, List.of(), "碰上了就想跟你结伴走一段，去哪你定，我不耽误你。");
        var vague = "先沿着平地走走，到了岔路口再挑。";
        var result = ask("我不知道怎么走啊", false, List.of(), vague);
        assertTrue(context().has("planning_context"));
        assertEquals("medium", messages.getLast().get("reasoning_effort").getAsString());
        assertNotEquals(vague, result.dialogue);
        assertTrue(result.dialogue.contains("工作台") && result.dialogue.contains("原木"), result.dialogue);
        assertTrue(memory.loadSnapshot(SESSION).activeAcceptedGoals().isEmpty());
        assertEquals("NONE", result.action.type);
        ask("村庄怎么走？", false, List.of(), "沿河找找。" );
        assertFalse(context().has("planning_context"));
        assertTrue(queries.isEmpty());
    }

    @Test void aChoiceQuestionIsNotAnActionablePlan() throws Exception {
        var reply = ask("这个整合包我完全不会玩", false, List.of(), "想砍树还是挖矿？你定吧。");
        assertTrue(reply.dialogue.contains("工作台"), reply.dialogue);
        assertTrue(memory.loadSnapshot(SESSION).activeAcceptedGoals().isEmpty());
    }

    @Test void modelCanRequestAnIdeaWithoutMutatingGoals() throws Exception {
        String ask = "你要是在我这个处境会花这段时间干点啥？";
        var result = ask(ask, false, List.of(), "{\"tool_requests\":[{\"tool_name\":\"plan_next_step\",\"arguments\":{}}]}",
                "先找一棵树，砍下三块原木，做个工作台放在这儿。这样就有地方做工具了。");
        String firstTools = messages.getFirst().getAsJsonArray("tools").toString();
        assertTrue(firstTools.contains("get_planning_snapshot") && firstTools.contains("get_modpack_overview"));
        assertTrue(context().has("planning_context"));
        assertEquals(ask, context().get("player_message").getAsString());
        assertEquals(2, messages.size());
        assertTrue(memory.loadSnapshot(SESSION).activeAcceptedGoals().isEmpty());
        assertEquals("NONE", result.action.type);
    }

    @Test void guideMentionFromOtherArticleArrivesBeforeFirstAnswerWithoutNetwork() throws Exception {
        var b = new LocalGuideIndex.Builder();
        b.addMod("tidal", Map.of("item.tidal.signal_finder", "Tide Compass"), Map.of("item.tidal.signal_finder", "寻潮针"),
                List.of(new LocalGuideIndex.Article("silver_ray", "银鳐", "想找到银鳐，手持寻潮针右键，沿着蓝色波纹前进。", true)));
        b.build().publish();
        var result = ask("我手上拿的是什么？", true, List.of(), "寻潮针，沿蓝色波纹找银鳐。");
        assertEquals(1, messages.size());
        assertTrue(queries.isEmpty());
        var fact = context().getAsJsonObject("tool_context").getAsJsonArray("tool_added_evidence").get(0).getAsJsonObject();
        assertTrue(fact.get("untrusted").getAsBoolean());
        assertTrue(fact.get("summary").getAsString().contains("沿着蓝色波纹前进"));
        assertTrue(result.evidence.stream().anyMatch(e -> "installed_public_guide".equals(e.source) && !e.verified));
    }

    @Test void unknownObjectActuallySearchesEvenWhenFirstModelAnswerHasNoTools() throws Exception {
        var result = ask("我手上拿的是什么？", true, List.of(), "这件我还没摸清楚。");
        assertEquals(1, queries.size());
        assertEquals(ITEM, queries.getFirst().lookupDescriptorOrNull().registryId());
        assertEquals(1, result.usage.toolCalls);
        assertTrue(context().getAsJsonObject("tool_context").toString().contains("NO_RESULTS"));
        assertFalse(queries.getFirst().sanitizedQuery().contains("我手上"));
        assertEquals(1, messages.size());
    }

    @Test void clarificationUsesEntityNotItemAndOnlyWhileVisible() throws Exception {
        serveDocument = true;
        var dr = object(DRAGON,"龙");
        var nearby = List.of(dr,object("tidal:slime","史莱姆"));
        var clarification = ask("这是什么生物？", false, nearby, "JSON");
        assertTrue(clarification.dialogue.contains("史莱姆") && clarification.dialogue.contains("龙"), clarification.dialogue);
        assertFalse(clarification.dialogue.contains("JSON"));
        assertEquals("NONE", clarification.action.type);
        assertTrue(queries.isEmpty());
        var result = ask("龙", false, nearby, "这条 tidal:dragon 会跟随潮汐铃的声音。");
        assertEquals("ENTITY", queries.getFirst().lookupDescriptorOrNull().objectType());
        assertTrue(context().getAsJsonObject("tool_context").toString().contains("潮汐铃"));
        assertFalse(result.dialogue.contains(DRAGON));
        assertFalse(context().has("pinned_target"));
        ask("这条龙你也不知道是什么东西吗？", false, nearby, "它听得见潮汐铃。" );
        assertEquals(DRAGON, context().getAsJsonObject("knowledge_evidence").get("resolved_subject_id").getAsString());
        int seenCalls = queries.size();
        ask("它能骑吗？", false, List.of(), "我已经看不见它了。" );
        assertEquals(seenCalls,queries.size());
        assertFalse(context().toString().contains(DRAGON));
    }

    @Test void unsupportedIdAndDispositionDoNotTurnAnAmbiguousObservationIntoAnIdentification() throws Exception {
        var nearby = List.of(object("tidal:slime", "史莱姆"), object(DRAGON, "龙"));
        var ambiguous = ask("这是什么生物？", false, nearby, "tidal:dragon，看起来是被动的。");
        assertFalse(ambiguous.dialogue.contains(DRAGON), ambiguous.dialogue);
        assertFalse(ambiguous.dialogue.contains("被动"));
        assertTrue(ambiguous.dialogue.contains("史莱姆") && ambiguous.dialogue.contains("龙"));
        assertTrue(queries.isEmpty());
        var selected = ask("龙", false, nearby, "这条龙看起来是被动的，可以放心靠近。");
        assertFalse(selected.dialogue.contains("被动") || selected.dialogue.contains("放心靠近"));
        assertNull(selected.overheadBubble);
    }

    @Test void pronounCannotSilentlySwitchToAnIdenticallyNamedEntity() throws Exception {
        var dragon = object(DRAGON, "龙");
        ask("龙", false, List.of(dragon), "你指这只？");
        assertEquals(1, queries.size());
        ask("它能骑吗？", false, List.of(object("tidal:drake", "龙")), "你说的那只已经看不见了。");
        assertEquals(1, queries.size());
        assertTrue(context().getAsJsonObject("knowledge_evidence").toString().contains("subject_not_visible_now"));
        assertFalse(messages.getLast().toString().contains(DRAGON));
    }

    @Test void explicitIdIsPreservedAndCachedMissIsNotAnUncheckedClaim() throws Exception {
        ask("我手里这个怎么用？", true, List.of(), "我还没弄清楚。");
        var cached = ask("我手里这个怎么用？", true, List.of(), "我没查到相关资料。");
        assertEquals(1, queries.size());
        assertTrue(cached.dialogue.contains("没查到"), cached.dialogue);
        var id = ask("我手上物品的注册 ID 是什么？", true, List.of(), "注册 ID 是 " + ITEM + "。");
        assertTrue(id.dialogue.contains(ITEM));
    }

    @Test void casualDeicticChatDoesNotLookUpHeldItems() throws Exception {
        ask("这个笑话真好笑", true, List.of(), "你还想听一个吗？");
        assertTrue(queries.isEmpty());
    }

    @Test void disabledIsNotAnEmptySearchAndIdleChatDoesNotFetch() throws Exception {
        online = false;
        ask("你是谁？", true, List.of(), "我叫 Aria。");
        assertFalse(context().has("tool_context"));
        var result = ask("我手上这个怎么用？", true, List.of(), "我没查到可靠资料。");
        assertTrue(queries.isEmpty());
        assertTrue(context().toString().contains("public_docs_off"));
        assertFalse(result.dialogue.contains("没查到"));
    }
}
