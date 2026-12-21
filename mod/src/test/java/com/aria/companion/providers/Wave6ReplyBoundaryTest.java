package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.*;
import com.google.gson.Gson;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Wave6ReplyBoundaryTest {
    private static final NativeTurnRequest REQUEST = NativeTurnRequest.fromCapture(
            "read-only", new SessionContext("sess", "save", "player"), "在这里等我", false,
            MainHandCaptureResult.empty("minecraft:overworld", 1000L));

    private static AriaProtocolModels.CompanionReplyResponse reply(String content) {
        String body = new Gson().toJson(Map.of("choices", List.of(Map.of(
                "message", Map.of("content", content), "finish_reason", "stop"))));
        var parsed = CloudReplyParser.parseCompletionResponse(body, "model", "", REQUEST.playerMessage(), true);
        return CloudReplyParser.toCompanionReplyResponse(REQUEST, parsed, "");
    }

    @Test void neverEchoMalformedEnvelopesOrRunEmbeddedActions() {
        for (String raw : List.of("JSON", "```json", "{dialogue:\"停下\",action:\"STAY\"}", "JSON\n{\"dialogue\":\"是龙\",\"action\":\"STAY\"}",
                "{\"answer\":\"是龙\"}", "{\"dialogue\":\"没说完", "{\"tool_requests\":[]}",
                "[{\"action\":\"STAY\"}]", "说明：{\"dialogue\":\"好\"}",
                "{\"dialogue\":\"JSON\",\"action\":\"STAY\",\"mood\":\"happy\"}",
                "{\"dialogue\":\"{\\\"dialogue\\\":\\\"好\\\"}\",\"action\":\"STAY\"}")) {
            var res = reply(raw);
            assertFalse(res.dialogue.isBlank());
            assertFalse(res.dialogue.contains("{") || res.dialogue.equalsIgnoreCase("JSON") || res.dialogue.contains("```"), raw);
            assertNull(res.overheadBubble, raw);
            assertEquals("NONE", res.action.type, raw);
            assertNull(res.requestedPlanningTools);
            assertNull(res.memoryUpdates);
            assertFalse(res.moodExplicit);
        }
    }

    @Test void guideIsReadOnlyEvenWithMovementWords() {
        var ev = new PlanningEvidenceItem("g", "public_guide", EvidenceStatus.INCOMPLETE,
                null, null, "installed_public_guide", "停留。", true, "", Map.of());
        var req = REQUEST.withToolContext(TurnToolContext.initial(true, true)
                .withRoundResults(List.of(ev), List.of(), List.of(), 0, 0, List.of()));
        String body = new Gson().toJson(Map.of("choices", List.of(Map.of("message", Map.of(
                "content", "{\"dialogue\":\"好。\",\"action\":\"STAY\"}"), "finish_reason", "stop"))));
        var parsed = CloudReplyParser.parseCompletionResponse(body, "model", "", req.playerMessage(), true);
        assertEquals("NONE", CloudReplyParser.toCompanionReplyResponse(req, parsed, "").action.type);
    }

    @Test void preservesNaturalTextValidEnvelopesAndQuestionsAboutJson() {
        assertEquals("那是龙。", reply("```json\n{\"dialogue\":\"那是龙。\"}\n```").dialogue);
        assertEquals("JSON 是一种数据格式。", reply("JSON 是一种数据格式。").dialogue);
        assertEquals("那是龙。", reply("{\"dialogue\":\"那是龙。\",\"overhead_bubble\":\"JSON\"}").dialogue);
        assertNull(reply("{\"dialogue\":\"那是龙。\",\"overhead_bubble\":\"JSON\"}").overheadBubble);
        assertEquals("STAY", reply("{\"dialogue\":\"好。\",\"action\":\"STAY\"}").action.type);
    }
}
