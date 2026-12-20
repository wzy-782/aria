package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Direct unit tests for {@link CloudReplyParser#toCompanionReplyResponse}.
 */
class CloudReplyParserTest {

    private static final long NOW_MS = 1_766_000_000_000L;
    private static final SessionContext SESSION =
            new SessionContext("sess-parser-1", "save-parser-1", "11111111-2222-4333-8444-555555555555");

    @Test
    void toCompanionReplyResponseSetsSpeakerFromResolvedCompanionIdOnOrdinaryTurns() {
        CloudReplyParser.ParsedCompletion parsed = sampleParsedCompletion();

        NativeTurnRequest emberReq = baseOrdinaryRequest("req-ember").withCompanionId("ember");
        assertEquals("ember", emberReq.resolvedCompanionId());
        AriaProtocolModels.CompanionReplyResponse emberReply =
                CloudReplyParser.toCompanionReplyResponse(emberReq, parsed, "sk-test-secret");
        assertEquals("Ember", emberReply.speaker);

        NativeTurnRequest lyraReq = baseOrdinaryRequest("req-lyra").withCompanionId("lyra");
        assertEquals("lyra", lyraReq.resolvedCompanionId());
        AriaProtocolModels.CompanionReplyResponse lyraReply =
                CloudReplyParser.toCompanionReplyResponse(lyraReq, parsed, "sk-test-secret");
        assertEquals("Lyra", lyraReply.speaker);

        NativeTurnRequest ariaReq = baseOrdinaryRequest("req-aria").withCompanionId("aria");
        assertEquals("aria", ariaReq.resolvedCompanionId());
        AriaProtocolModels.CompanionReplyResponse ariaReply =
                CloudReplyParser.toCompanionReplyResponse(ariaReq, parsed, "sk-test-secret");
        assertEquals("Aria", ariaReply.speaker);

        // Blank/unset companionId defaults cleanly to Aria.
        NativeTurnRequest defaultReq = baseOrdinaryRequest("req-default");
        assertEquals("aria", defaultReq.resolvedCompanionId());
        AriaProtocolModels.CompanionReplyResponse defaultReply =
                CloudReplyParser.toCompanionReplyResponse(defaultReq, parsed, "sk-test-secret");
        assertEquals("Aria", defaultReply.speaker);

        // Mixed-case / padded companionId normalizes cleanly to displayName.
        NativeTurnRequest mixedEmberReq = baseOrdinaryRequest("req-mixed-ember").withCompanionId(" EMBER ");
        assertEquals("Ember", CloudReplyParser.toCompanionReplyResponse(mixedEmberReq, parsed, "sk-test-secret").speaker);
        NativeTurnRequest mixedLyraReq = baseOrdinaryRequest("req-mixed-lyra").withCompanionId("LYRA");
        assertEquals("Lyra", CloudReplyParser.toCompanionReplyResponse(mixedLyraReq, parsed, "sk-test-secret").speaker);
    }

    @Test
    void toCompanionReplyResponseSetsSpeakerFromActivePlanningCompanionId() {
        CloudReplyParser.ParsedCompletion parsed = sampleParsedCompletion();

        for (PlanningCompanionId companion : List.of(
                PlanningCompanionId.EMBER, PlanningCompanionId.LYRA, PlanningCompanionId.ARIA)) {
            PlanningTurnBundle planningBundle = new PlanningTurnBundle(
                    true,
                    companion.id(),
                    "OPEN_ADVENTURE_PLANNING",
                    PlanningGoalAction.PROPOSE_ONLY,
                    null,
                    false,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    PlayerPreferenceProfile.empty(companion.id()),
                    "先查看背包材料",
                    List.of(),
                    "先整理随身物资。",
                    "先整理物资",
                    PlanningQueryBudget.empty(),
                    1,
                    List.of(),
                    null);
            NativeTurnRequest req = baseOrdinaryRequest("req-plan-" + companion.id())
                    .withPlanningContext(planningBundle);
            assertEquals(companion.id(), req.resolvedCompanionId());

            AriaProtocolModels.CompanionReplyResponse reply =
                    CloudReplyParser.toCompanionReplyResponse(req, parsed, "sk-test-secret");
            assertEquals(companion.displayName(), reply.speaker);
            assertNotNull(reply.planningResult);
        }
    }

    @Test
    void parseCompletionResponseMapsEmptyFinishReasonLengthToActionableDiagnostic() {
        List<String> emptyBodies = List.of(
                completionWithFinishReason(null, "length", null),
                completionWithFinishReason("   \n\t ", "LENGTH", null),
                completionWithFinishReason("<think>reasoning consumed budget</think>", " length ", null),
                completionWithFinishReason("<think>unclosed reasoning truncated mid-thought", "length", null),
                completionWithFinishReason("{\"dialogue\":\"\"}", "length", null));
        for (String body : emptyBodies) {
            NativeTurnException ex = assertThrows(NativeTurnException.class,
                    () -> CloudReplyParser.parseCompletionResponse(body, "gpt-6-luna", "sk-test"));
            assertEquals(CloudErrorCategory.EMPTY_RESPONSE.errorCode(), ex.errorCode());
            assertEquals(CloudReplyParser.EMPTY_RESPONSE_LENGTH_MESSAGE_ZH, ex.userMessage());
        }

        // finish_reason=stop keeps the default EMPTY_RESPONSE message (not the length diagnostic).
        for (String stopContent : List.of("", "<think>unclosed reasoning without length")) {
            NativeTurnException stopEx = assertThrows(NativeTurnException.class,
                    () -> CloudReplyParser.parseCompletionResponse(
                            completionWithFinishReason(stopContent, "stop", null), "gpt-6-luna", "sk-test"));
            assertEquals(CloudErrorCategory.EMPTY_RESPONSE.errorCode(), stopEx.errorCode(), stopContent);
            assertNotEquals(CloudReplyParser.EMPTY_RESPONSE_LENGTH_MESSAGE_ZH, stopEx.userMessage(), stopContent);
        }

        // Non-empty dialogue or non-empty tool_requests with finish_reason=length are preserved.
        CloudReplyParser.ParsedCompletion partial = CloudReplyParser.parseCompletionResponse(
                completionWithFinishReason("半截回答", "length", null), "gpt-6-luna", "sk-test");
        assertEquals("半截回答", partial.dialogue);

        String toolOnly = "{\"tool_requests\":[{\"call_id\":\"t1\",\"tool_name\":\"inspect_held_item\",\"arguments\":{}}]}";
        CloudReplyParser.ParsedCompletion withTools = CloudReplyParser.parseCompletionResponse(
                completionWithFinishReason(toolOnly, "length", null), "gpt-6-luna", "sk-test");
        assertEquals(1, withTools.toolRequests.size());

        // Ambient reaction returns error() cleanly on null/blank/think-only/unclosed-think/truncated JSON/plain-text with length.
        for (String content : new String[] {
                null, "  ", "<think>only</think>", "<think>unclosed reasoning", "{\"system_notice\":\"半截", "半截普通文本"}) {
            AmbientReactionResult amb = CloudReplyParser.parseAmbientReactionResponse(
                    completionWithFinishReason(content, "length", null), "aria", "sk-test", List.of());
            assertEquals(AmbientReactionResult.error(), amb);
        }
    }

    @Test
    void parseCompletionResponseGatesAuthorizedFollowAndStayStrictly() {
        String stayMsg = "你在这儿等我一会儿";
        String followMsg = "跟我走吧";

        // 3-arg overload is strictly fail-closed even for a valid STAY payload.
        String stayStrBody = completionWithFinishReason(
                "{\"dialogue\":\"好，我在这儿等你。\",\"action\":\" stay \"}", "stop", null);
        CloudReplyParser.ParsedCompletion threeArg =
                CloudReplyParser.parseCompletionResponse(stayStrBody, "gpt-6-luna", "sk-test");
        assertEquals(AllowedActionType.NONE, threeArg.authorizedAction);
        AriaProtocolModels.CompanionReplyResponse threeArgReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-3arg", stayMsg), threeArg, "sk-test");
        assertEquals("NONE", threeArgReply.action.type);
        assertEquals("cloud_read_only_j2", threeArgReply.action.reason);
        assertTrue(threeArgReply.rejectedStructuredAction);
        assertFalse(threeArgReply.actionAppliedVerified);

        // 5-arg accepts string and {type[, reason]} (including null reason) and empty message.tool_calls.
        for (String content : List.of(
                "{\"dialogue\":\"好，我在这儿等你。\",\"action\":\"STAY\"}",
                "{\"dialogue\":\"好，我在这儿等你。\",\"action\":\" stay \"}",
                "{\"dialogue\":\"好，我在这儿等你。\",\"action\":{\"type\":\"STAY\"}}",
                "{\"dialogue\":\"好，我在这儿等你。\",\"action\":{\"type\":\"stay\",\"reason\":\"player_asked\"}}",
                "{\"dialogue\":\"好，我在这儿等你。\",\"action\":{\"type\":\"STAY\",\"reason\":null}}")) {
            CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                    completionWithFinishReason(content, "stop", "[]"), "gpt-6-luna", "sk-test", stayMsg, true);
            assertEquals(AllowedActionType.STAY, parsed.authorizedAction, content);
            assertTrue(parsed.parseGuardNotes.isEmpty(), content);
            AriaProtocolModels.CompanionReplyResponse reply = CloudReplyParser.toCompanionReplyResponse(
                    ordinaryRequestWithMessage("req-stay-ok", stayMsg), parsed, "sk-test");
            assertEquals("STAY", reply.action.type);
            assertTrue(reply.action.requiresExplicitIntent);
            assertEquals("cloud_authorized_movement", reply.action.reason);
            assertFalse(reply.rejectedStructuredAction);
            assertFalse(reply.actionAppliedVerified);
        }

        // FOLLOW string & object.
        CloudReplyParser.ParsedCompletion followParsed = CloudReplyParser.parseCompletionResponse(
                completionWithFinishReason(
                        "{\"dialogue\":\"好，我继续跟随。\",\"action\":{\"type\":\"FOLLOW\",\"reason\":\"ok\"}}",
                        "stop", null),
                "gpt-6-luna", "sk-test", followMsg, true);
        assertEquals(AllowedActionType.FOLLOW, followParsed.authorizedAction);
        AriaProtocolModels.CompanionReplyResponse followReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-follow-ok", followMsg), followParsed, "sk-test");
        assertEquals("FOLLOW", followReply.action.type);
        assertEquals("cloud_authorized_movement", followReply.action.reason);
        assertFalse(followReply.actionAppliedVerified);

        // Defense in depth in toCompanionReplyResponse: planning-active or mismatched request message stays NONE.
        PlanningTurnBundle planningBundle = new PlanningTurnBundle(
                true, "aria", "OPEN_ADVENTURE_PLANNING", PlanningGoalAction.PROPOSE_ONLY, null, false,
                List.of(), List.of(), List.of(), List.of(), List.of(), PlayerPreferenceProfile.empty("aria"),
                "下一步", List.of(), "先整理。", "先整理", PlanningQueryBudget.empty(), 1, List.of(), null);
        AriaProtocolModels.CompanionReplyResponse planReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-plan-stay", followMsg).withPlanningContext(planningBundle),
                followParsed, "sk-test");
        assertEquals("NONE", planReply.action.type);
        assertEquals("cloud_read_only_j2", planReply.action.reason);
        assertFalse(planReply.actionAppliedVerified);

        AriaProtocolModels.CompanionReplyResponse mismatchReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-mismatch", "这是什么？"), followParsed, "sk-test");
        assertEquals("NONE", mismatchReply.action.type);
        assertEquals("cloud_read_only_j2", mismatchReply.action.reason);

        // Rejections: allowMovementAction=false, no intent, opposite intent, illegal types, extra keys,
        // non-string reason, outer command/tool_calls, message.tool_calls, and no-dialogue JSON.
        record RejectCase(String label, String content, String msg, boolean allow, String msgToolCalls, boolean expectCmdNote) {}
        List<RejectCase> rejected = List.of(
                new RejectCase("disallowed-flag", "{\"dialogue\":\"好。\",\"action\":\"STAY\"}", stayMsg, false, null, false),
                new RejectCase("no-intent", "{\"dialogue\":\"好。\",\"action\":\"STAY\"}", "这是什么书", true, null, false),
                new RejectCase("opposite-intent", "{\"dialogue\":\"好。\",\"action\":\"FOLLOW\"}", stayMsg, true, null, false),
                new RejectCase("run-command", "{\"dialogue\":\"好。\",\"action\":\"RUN_COMMAND\"}", stayMsg, true, null, false),
                new RejectCase("look-at-player", "{\"dialogue\":\"好。\",\"action\":\"LOOK_AT_PLAYER\"}", stayMsg, true, null, false),
                new RejectCase("unknown-type", "{\"dialogue\":\"好。\",\"action\":{\"type\":\"TELEPORT\"}}", stayMsg, true, null, false),
                new RejectCase("extra-key", "{\"dialogue\":\"好。\",\"action\":{\"type\":\"STAY\",\"extra\":true}}", stayMsg, true, null, false),
                new RejectCase("nested-cmd", "{\"dialogue\":\"好。\",\"action\":{\"type\":\"STAY\",\"command\":\"/tp\"}}", stayMsg, true, null, true),
                new RejectCase("nested-tool-calls", "{\"dialogue\":\"好。\",\"action\":{\"type\":\"STAY\",\"tool_calls\":[]}}", stayMsg, true, null, false),
                new RejectCase("non-string-reason", "{\"dialogue\":\"好。\",\"action\":{\"type\":\"STAY\",\"reason\":123}}", stayMsg, true, null, false),
                new RejectCase("outer-cmd", "{\"dialogue\":\"好。\",\"action\":\"STAY\",\"command\":\"/op\"}", stayMsg, true, null, true),
                new RejectCase("outer-empty-cmd", "{\"dialogue\":\"好。\",\"action\":\"STAY\",\"command\":\"\"}", stayMsg, true, null, false),
                new RejectCase("outer-null-cmd", "{\"dialogue\":\"好。\",\"action\":\"STAY\",\"command\":null}", stayMsg, true, null, false),
                new RejectCase("outer-tool-calls", "{\"dialogue\":\"好。\",\"action\":\"STAY\",\"tool_calls\":[]}", stayMsg, true, null, false),
                new RejectCase("outer-null-tool-calls", "{\"dialogue\":\"好。\",\"action\":\"STAY\",\"tool_calls\":null}", stayMsg, true, null, false),
                new RejectCase("outer-null-cmd-and-tool-calls",
                        "{\"dialogue\":\"好，我在这儿等你。\",\"action\":\"STAY\",\"command\":null,\"tool_calls\":null}",
                        stayMsg, true, null, false),
                new RejectCase("msg-tool-calls", "{\"dialogue\":\"好。\",\"action\":\"STAY\"}", stayMsg, true, "[{\"id\":\"c1\"}]", false),
                new RejectCase("no-dialogue-json", "{\"reply\":\"好。\",\"action\":\"STAY\"}", stayMsg, true, null, false));
        for (RejectCase rc : rejected) {
            CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                    completionWithFinishReason(rc.content, "stop", rc.msgToolCalls),
                    "gpt-6-luna", "sk-test", rc.msg, rc.allow);
            assertEquals(AllowedActionType.NONE, parsed.authorizedAction, rc.label);
            assertTrue(parsed.parseGuardNotes.stream()
                            .anyMatch(n -> n.startsWith(CloudReplyParser.NOTE_ACTION_IGNORED_PREFIX)),
                    rc.label + " missing NOTE_ACTION_IGNORED_PREFIX: " + parsed.parseGuardNotes);
            if (rc.expectCmdNote) {
                assertTrue(parsed.parseGuardNotes.contains(CloudReplyParser.NOTE_COMMAND_IGNORED),
                        rc.label + " missing NOTE_COMMAND_IGNORED");
            }
            AriaProtocolModels.CompanionReplyResponse reply = CloudReplyParser.toCompanionReplyResponse(
                    ordinaryRequestWithMessage("req-rej-" + rc.label, rc.msg), parsed, "sk-test");
            assertEquals("NONE", reply.action.type, rc.label);
            assertEquals("cloud_read_only_j2", reply.action.reason, rc.label);
            assertTrue(reply.rejectedStructuredAction, rc.label);
            assertFalse(reply.actionAppliedVerified, rc.label);
        }

        // Intermediate tool_requests round suppresses authorized STAY to NONE without false rejection,
        // while unauthorized FOLLOW + tool_requests is still flagged as rejected.
        String toolPlusStay = "{\"tool_requests\":[{\"call_id\":\"t1\",\"tool_name\":\"inspect_held_item\",\"arguments\":{}}],\"action\":\"STAY\"}";
        CloudReplyParser.ParsedCompletion midStay = CloudReplyParser.parseCompletionResponse(
                completionWithFinishReason(toolPlusStay, "stop", null), "gpt-6-luna", "sk-test", stayMsg, true);
        assertEquals(AllowedActionType.NONE, midStay.authorizedAction);
        assertTrue(midStay.parseGuardNotes.isEmpty());
        AriaProtocolModels.CompanionReplyResponse midStayReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-mid-stay", stayMsg), midStay, "sk-test");
        assertEquals("NONE", midStayReply.action.type);
        assertFalse(midStayReply.rejectedStructuredAction);

        CloudReplyParser.ParsedCompletion midUnauth = CloudReplyParser.parseCompletionResponse(
                completionWithFinishReason(toolPlusStay, "stop", null), "gpt-6-luna", "sk-test", "看看手里", true);
        assertEquals(AllowedActionType.NONE, midUnauth.authorizedAction);
        assertTrue(CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-mid-unauth", "看看手里"), midUnauth, "sk-test").rejectedStructuredAction);

        // Ambient reactions always reject movement actions.
        AmbientReactionResult ambStay = CloudReplyParser.parseAmbientReactionResponse(
                completionWithFinishReason("{\"system_notice\":\"Aria 望向远处。\",\"action\":\"STAY\"}", "stop", null),
                "aria", "sk-test", List.of());
        assertEquals(AmbientReactionResult.STATUS_ERROR, ambStay.status());
    }

    @Test
    void toCompanionReplyResponseFlagsRejectedStructuredActionWhenAuthorizedStayIsClamped() {
        String stayMsg = "你在这儿等我一会儿";
        CloudReplyParser.ParsedCompletion stayParsed = CloudReplyParser.parseCompletionResponse(
                completionWithFinishReason(
                        "{\"dialogue\":\"好，我在这儿等你。\",\"action\":\"STAY\"}", "stop", null),
                "gpt-6-luna", "sk-test", stayMsg, true);
        assertEquals(AllowedActionType.STAY, stayParsed.authorizedAction);
        assertTrue(stayParsed.parseGuardNotes.isEmpty());

        PlanningTurnBundle planningBundle = new PlanningTurnBundle(
                true, "aria", "OPEN_ADVENTURE_PLANNING", PlanningGoalAction.PROPOSE_ONLY, null, false,
                List.of(), List.of(), List.of(), List.of(), List.of(), PlayerPreferenceProfile.empty("aria"),
                "下一步", List.of(), "先整理。", "先整理", PlanningQueryBudget.empty(), 1, List.of(), null);
        AriaProtocolModels.CompanionReplyResponse planReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-plan-clamp-stay", stayMsg).withPlanningContext(planningBundle),
                stayParsed, "sk-test");
        AriaProtocolModels.CompanionReplyResponse noIntentReply = CloudReplyParser.toCompanionReplyResponse(
                ordinaryRequestWithMessage("req-nointent-clamp-stay", "这是什么？"),
                stayParsed, "sk-test");
        assertAll(
                () -> {
                    assertEquals("NONE", planReply.action.type);
                    assertEquals("cloud_read_only_j2", planReply.action.reason);
                    assertFalse(planReply.actionAppliedVerified);
                    assertTrue(planReply.rejectedStructuredAction,
                            "Planning turn clamping STAY must set rejectedStructuredAction");
                },
                () -> {
                    assertEquals("NONE", noIntentReply.action.type);
                    assertEquals("cloud_read_only_j2", noIntentReply.action.reason);
                    assertFalse(noIntentReply.actionAppliedVerified);
                    assertTrue(noIntentReply.rejectedStructuredAction,
                            "Request lacking explicit STAY intent must set rejectedStructuredAction");
                });
    }

    private static String completionWithFinishReason(String contentOrNull, String finishReason, String toolCallsJsonOrNull) {
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        if (contentOrNull == null) {
            msg.add("content", JsonNull.INSTANCE);
        } else {
            msg.addProperty("content", contentOrNull);
        }
        if (toolCallsJsonOrNull != null) {
            msg.add("tool_calls", JsonParser.parseString(toolCallsJsonOrNull));
        }
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        choice.add("message", msg);
        if (finishReason != null) {
            choice.addProperty("finish_reason", finishReason);
        }
        JsonArray choices = new JsonArray();
        choices.add(choice);
        JsonObject root = new JsonObject();
        root.addProperty("model", "gpt-6-luna");
        root.add("choices", choices);
        return root.toString();
    }

    private static NativeTurnRequest ordinaryRequestWithMessage(String requestId, String message) {
        return new NativeTurnRequest(
                requestId,
                SESSION,
                message,
                false,
                MainHandState.EMPTY,
                HeldItemSnapshot.emptyHand(),
                NOW_MS,
                "minecraft:overworld",
                List.of());
    }

    private static NativeTurnRequest baseOrdinaryRequest(String requestId) {
        return new NativeTurnRequest(
                requestId,
                SESSION,
                "我手里的铁锭有什么用？",
                false,
                MainHandState.PRESENT,
                HeldItemSnapshot.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                NOW_MS,
                "minecraft:overworld",
                List.of(),
                null,
                null,
                null);
    }

    private static CloudReplyParser.ParsedCompletion sampleParsedCompletion() {
        AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
        usage.inferenceRequests = 1;
        usage.toolCalls = 0;
        return new CloudReplyParser.ParsedCompletion(
                "铁锭可用于合成铁工具与铁护甲。",
                "可用于合成铁具",
                "gpt-4.1-mini",
                usage);
    }
}
