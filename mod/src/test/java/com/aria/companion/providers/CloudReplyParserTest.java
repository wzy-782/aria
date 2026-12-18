package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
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
