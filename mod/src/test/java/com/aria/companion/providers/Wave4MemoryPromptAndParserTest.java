package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.MemoryUpdateProposal;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.protocol.VisibilityLevel;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class Wave4MemoryPromptAndParserTest {

    private static final CloudProviderConfig CFG = new CloudProviderConfig(
            CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:18080/v1", "test-model", 5_000, 512);
    private static final SessionContext SESSION = new SessionContext("s1", "save-1", "player-1");

    @Test
    void systemPromptStaysWithin11000ByteCapForAllCompanions() {
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            NativeTurnRequest req = baseRequest("你好").withCompanionId(companion.id());
            JsonObject payload = CloudPromptAssembler.buildTurnRequestPayload(CFG, req);
            String sys = payload.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
            int bytes = sys.getBytes(StandardCharsets.UTF_8).length;
            System.out.println("WAVE4_ORDINARY_SYS_BYTES " + companion.id() + "=" + bytes);
            assertTrue(bytes <= 11_000, companion + " system prompt exceeded 11,000 B: " + bytes);
            assertTrue(sys.contains("recalled_memories"));
            assertTrue(sys.contains("WITNESSED_JOINTLY"));
            assertTrue(sys.contains("witnessed_respawn_count"));
        }
    }

    @Test
    void serializesGameTimeRespawnCountAndBoundedRecalledMemoriesOnlyWhenPresent() {
        // Default (no clock, 0 respawns, no memories) omits all three keys.
        JsonObject emptyCtx = userContextOf(baseRequest("你好"));
        assertFalse(emptyCtx.has("game_time"));
        assertFalse(emptyCtx.has("world_day"));
        assertFalse(emptyCtx.has("witnessed_respawn_count"));
        assertFalse(emptyCtx.has("recalled_memories"));

        // Negative gameTimeTicks omitted; 0 and positive emitted without world_day.
        TurnGameContextCapture neg = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L)).withWorldClockAndMode(-5L, "FOLLOW");
        assertFalse(userContextOf(baseRequest("你好").withGameContext(neg)).has("game_time"));

        TurnGameContextCapture zero = neg.withWorldClockAndMode(0L, "FOLLOW");
        JsonObject zeroCtx = userContextOf(baseRequest("你好").withGameContext(zero));
        assertEquals(0L, zeroCtx.get("game_time").getAsLong());
        assertFalse(zeroCtx.has("world_day"));

        TurnGameContextCapture day3 = neg.withWorldClockAndMode(72_000L, "FOLLOW");
        SharedMemoryEntry entry = new SharedMemoryEntry(
                "mem-secret-internal-id",
                SharedMemoryEntry.Kind.AGREED_PLAN,
                "去 (120, 64, -300) 附近的松针灯塔",
                "水车装好",
                MemoryAttribution.PLAYER_REPORTED,
                "",
                2L,
                1_000L,
                true);
        JsonObject oneCtx = userContextOf(baseRequest("水车装好了")
                .withGameContext(day3)
                .withSharedMemoryContext(List.of(entry), 1));
        assertEquals(72_000L, oneCtx.get("game_time").getAsLong());
        assertEquals(1, oneCtx.get("witnessed_respawn_count").getAsInt());
        JsonArray recalled = oneCtx.getAsJsonArray("recalled_memories");
        assertEquals(1, recalled.size());
        JsonObject rec = recalled.get(0).getAsJsonObject();
        assertFalse(rec.has("id"));
        assertFalse(rec.get("summary").getAsString().contains("120"));
        assertTrue(rec.get("summary").getAsString().contains("松针灯塔"));
        assertEquals("PLAYER_REPORTED", rec.get("attribution").getAsString());
        assertEquals(2L, rec.get("recorded_world_day").getAsLong());
        assertTrue(rec.get("untrusted").getAsBoolean());

        // 4+ respawns and strict <= 2,048 UTF-8 byte cap on recalled_memories.
        List<SharedMemoryEntry> large = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            large.add(new SharedMemoryEntry(
                    "m-" + i, SharedMemoryEntry.Kind.PLAYER_REPORTED,
                    "在北边山谷探险记录" + i + "：" + "松林石桥".repeat(45),
                    "", MemoryAttribution.PLAYER_REPORTED, "", i, 1_000L + i, true));
        }
        JsonObject cappedCtx = userContextOf(baseRequest("说说").withSharedMemoryContext(large, 4));
        assertEquals(4, cappedCtx.get("witnessed_respawn_count").getAsInt());
        JsonArray capped = cappedCtx.getAsJsonArray("recalled_memories");
        assertTrue(capped.size() < 8 && !capped.isEmpty());
        assertTrue(capped.toString().getBytes(StandardCharsets.UTF_8).length
                <= SharedMemoryPort.MAX_RECALLED_UTF8_BYTES);
    }

    @Test
    void knowledgeEvidenceSerializerProjectsAttributionAndPreservesCompletedUnknown() {
        ExplorationObservation obs = new ExplorationObservation(
                ObservationKind.STRUCTURE_OBSERVED, "demo:kiln", "Old Kiln", "demo",
                "minecraft:overworld", "minecraft:plains", EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, 1_000L, 1_000L, 1, "",
                MemoryAttribution.WITNESSED_JOINTLY, "aria");
        ExplorationObservation legacy = new ExplorationObservation(
                ObservationKind.BIOME_VISITED, "minecraft:plains", "Plains", "minecraft",
                "minecraft:overworld", "minecraft:plains", EncounterState.VISITED,
                VisibilityLevel.PUBLIC, 1_000L, 1_000L, 1, "");

        KnowledgeEvidenceBundle bundle = new KnowledgeEvidenceBundle(
                "EXPLORATION", "", DataFreshness.unknown("test", "none"), CompletenessInfo.complete(0),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(obs, legacy));

        JsonArray forAria = KnowledgeEvidenceSerializer.serializeBoundedKnowledgeEvidence(bundle, "aria")
                .getAsJsonArray("exploration_observations");
        assertEquals("WITNESSED_JOINTLY", forAria.get(0).getAsJsonObject().get("attribution").getAsString());
        assertEquals("COMPLETED_UNKNOWN", forAria.get(0).getAsJsonObject().get("encounter_state").getAsString());
        assertFalse(forAria.get(1).getAsJsonObject().has("attribution"));

        JsonArray forEmberMinimal = KnowledgeEvidenceSerializer.serializeExplorationObservations(
                List.of(obs), 2_000L, 2, true, "ember");
        assertEquals("UNSEEN", forEmberMinimal.get(0).getAsJsonObject().get("attribution").getAsString());
        assertEquals("COMPLETED_UNKNOWN", forEmberMinimal.get(0).getAsJsonObject().get("encounter_state").getAsString());
    }

    @Test
    void parserRejectsForgedWitnessedAttributionPiiSecretsAndBoundsMemoryUpdates() {
        String apiKey = "sk-test-secret-9999";
        String content = """
                {
                  "dialogue": "好，我记下了。",
                  "memory_updates": [
                    {"op": "add_reported", "summary": "一起见过龙", "attribution": "WITNESSED_JOINTLY"},
                    {"op": "add_reported", "summary": "一起见过塔", "provenance": "joint_witness"},
                    {"op": "add_reported", "summary": "一起见过桥", "witnessed": true},
                    {"op": "add_plan", "summary": "去松针灯塔", "cue": "现实中明天去医院"},
                    {"op": "add_plan", "summary": "去北塔 sk-test-secret-9999"},
                    {"op": "add_plan", "summary": "去一号塔", "cue": "桥修好"},
                    {"op": "add_plan", "summary": "去二号塔"},
                    {"op": "add_reported", "summary": "玩家说看到三号洞"},
                    {"op": "withdraw_plan", "summary": "旧塔"},
                    {"op": "complete_plan", "summary": "第五条应被截断"}
                  ]
                }
                """;
        CloudReplyParser.ParsedCompletion parsed =
                CloudReplyParser.parseCompletionResponse(wrapCompletion(content), "m", apiKey);
        assertTrue(parsed.parseGuardNotes.contains(CloudReplyParser.NOTE_MEMORY_UPDATE_FORGED_ATTRIBUTION_IGNORED));
        assertFalse(CloudReplyParser.isRejectedActionNote(
                CloudReplyParser.NOTE_MEMORY_UPDATE_FORGED_ATTRIBUTION_IGNORED));
        assertEquals(4, parsed.memoryUpdates.size());
        assertEquals(MemoryUpdateProposal.Op.ADD_PLAN, parsed.memoryUpdates.get(0).op());
        assertEquals("去一号塔", parsed.memoryUpdates.get(0).summary());
        assertEquals("桥修好", parsed.memoryUpdates.get(0).cue());
        assertEquals(MemoryUpdateProposal.Op.WITHDRAW_PLAN, parsed.memoryUpdates.get(3).op());

        // Ordinary clean turn keeps memoryUpdates and does not mark rejectedStructuredAction.
        NativeTurnRequest ordinary = baseRequest("好，就这么办。");
        AriaProtocolModels.CompanionReplyResponse okResp =
                CloudReplyParser.toCompanionReplyResponse(ordinary, parsed, apiKey);
        assertFalse(okResp.rejectedStructuredAction);
        assertNotNull(okResp.memoryUpdates);
        assertEquals(4, okResp.memoryUpdates.size());

        // External-retrieval turn drops memoryUpdates.
        TurnToolContext extCtx = new TurnToolContext(true, true, List.of(), List.of(), List.of(), 1, 1, List.of());
        assertNull(CloudReplyParser.toCompanionReplyResponse(ordinary.withToolContext(extCtx), parsed, apiKey)
                .memoryUpdates);

        // Planning turn drops memoryUpdates.
        PlanningTurnBundle planning = new PlanningTurnBundle(
                true, "aria", "PLAN", PlanningGoalAction.PROPOSE_ONLY, null, false,
                List.of(), List.of(), List.of(), List.of(), List.of(), null,
                "", List.of(), "建议", "建议", null, 1, List.of(), null);
        assertNull(CloudReplyParser.toCompanionReplyResponse(ordinary.withPlanningContext(planning), parsed, apiKey)
                .memoryUpdates);

        // Rejected-action turn drops memoryUpdates.
        String badAction = """
                {"dialogue":"好。","action":"RUN_COMMAND","memory_updates":[{"op":"add_plan","summary":"去北塔"}]}
                """;
        CloudReplyParser.ParsedCompletion badParsed =
                CloudReplyParser.parseCompletionResponse(wrapCompletion(badAction), "m", apiKey);
        assertNull(CloudReplyParser.toCompanionReplyResponse(ordinary, badParsed, apiKey).memoryUpdates);

        // Tool-request turn drops memoryUpdates.
        String withTool = """
                {"dialogue":"查一下。","tool_requests":[{"tool_name":"inspect_item","arguments":{"item":"minecraft:iron_ingot"}}],
                 "memory_updates":[{"op":"add_plan","summary":"去北塔"}]}
                """;
        CloudReplyParser.ParsedCompletion toolParsed =
                CloudReplyParser.parseCompletionResponse(wrapCompletion(withTool), "m", apiKey);
        assertNull(CloudReplyParser.toCompanionReplyResponse(ordinary, toolParsed, apiKey).memoryUpdates);
    }

    private static NativeTurnRequest baseRequest(String message) {
        return NativeTurnRequest.fromCapture(
                "req-1", SESSION, message, false,
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L));
    }

    private static JsonObject userContextOf(NativeTurnRequest req) {
        JsonObject payload = CloudPromptAssembler.buildTurnRequestPayload(CFG, req);
        JsonArray msgs = payload.getAsJsonArray("messages");
        String raw = msgs.get(msgs.size() - 1).getAsJsonObject().get("content").getAsString();
        return JsonParser.parseString(raw).getAsJsonObject();
    }

    private static String wrapCompletion(String assistantContent) {
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", assistantContent);
        JsonObject choice = new JsonObject();
        choice.add("message", msg);
        choice.addProperty("finish_reason", "stop");
        JsonArray choices = new JsonArray();
        choices.add(choice);
        JsonObject root = new JsonObject();
        root.addProperty("model", "test-model");
        root.add("choices", choices);
        return root.toString();
    }
}
