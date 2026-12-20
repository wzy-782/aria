package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class Wave4BBubbleGuardTest {

    @Test
    void bubbleAllowsOnlyMatchingAuthorizedPendingMovementWhileNarrationStaysBlocked() {
        PlanningCompanionId aria = PlanningCompanionId.ARIA;

        // Authorized matching direction kept.
        assertEquals("我留在这儿等你", PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "我留在这儿等你", aria, List.of(), AllowedActionType.STAY));
        assertEquals("我继续跟随", PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "我继续跟随", aria, List.of(), AllowedActionType.FOLLOW));

        // 3-arg and unauthorized actions blocked.
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble("我留在这儿等你", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble("我继续跟随", aria, List.of()));
        for (AllowedActionType unauthorized : new AllowedActionType[]{
                AllowedActionType.NONE, AllowedActionType.LOOK_AT_PLAYER, null}) {
            assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                    "我留在这儿等你", aria, List.of(), unauthorized));
            assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                    "我继续跟随", aria, List.of(), unauthorized));
        }

        // Mismatched direction blocked.
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "我留在这儿等你", aria, List.of(), AllowedActionType.FOLLOW));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "我继续跟随", aria, List.of(), AllowedActionType.STAY));

        // Completed and mixed action claims blocked.
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "我已经停止跟随了", aria, List.of(), AllowedActionType.STAY));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "我已经留在原地了", aria, List.of(), AllowedActionType.STAY));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "已帮你把铜锭搬进背包，我留在这儿等你", aria, List.of(), AllowedActionType.STAY));

        // Crossover + authorized action blocked (violations != only VIOLATION_UNSUPPORTED_ACTION).
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "Ember说我留在这儿等你", aria, List.of(), AllowedActionType.STAY));

        // Narration and ambient notice stay strictly blocked.
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyNarration("我留在这儿等你", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyNarration("我继续跟随", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyAmbientNotice("我留在这儿等你", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyAmbientNotice("我继续跟随", aria, List.of()));
    }

    @Test
    void javaTurnRuntimePreservesAuthorizedStayBubbleExceptOnDialogueGuardFallback() throws Exception {
        AtomicReference<String> nextDialogue = new AtomicReference<>("好，我留在这儿等你回来。");
        NativeModelProvider provider = new NativeModelProvider() {
            @Override
            public String providerId() {
                return "w4b-bubble-test";
            }

            @Override
            public String modeTag() {
                return "java_live";
            }

            @Override
            public boolean isTestProvider() {
                return false;
            }

            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest req, CancellationToken cancellationToken) {
                AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
                r.requestId = req.requestId();
                r.sessionId = req.session().sessionId();
                r.saveId = req.session().saveId();
                r.playerUuid = req.session().playerUuid();
                r.status = "ok";
                r.mode = "java_live";
                r.speaker = "Aria";
                r.dialogue = nextDialogue.get();
                r.overheadBubble = "我留在这儿等你";
                r.narration = "我留在这儿等你";
                r.action = new AriaProtocolModels.AllowedAction();
                r.action.type = AllowedActionType.STAY.name();
                return CompletableFuture.completedFuture(r);
            }
        };

        SessionContext s = new SessionContext("sess-b", "save-b", "player-b");
        JavaTurnRuntime runtime = new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, provider, 5_000L);
        try {
            runtime.onSessionChanged(s);

            AriaProtocolModels.CompanionReplyResponse ok =
                    runtime.submitTurn(turnReq("req-1", s, "你先留在这里等我，我去前面看看。"))
                            .future().get(5, TimeUnit.SECONDS);
            assertEquals("STAY", ok.action.type);
            assertEquals("我留在这儿等你", ok.overheadBubble);
            assertNull(ok.narration);

            // When dialogue triggers truth-guard fallback, bubble must NOT keep the STAY claim.
            nextDialogue.set("我已经帮你把铁锭放进箱子了，我留在这儿等你。");
            AriaProtocolModels.CompanionReplyResponse fallback =
                    runtime.submitTurn(turnReq("req-2", s, "你先留在这里等我，我去前面看看。"))
                            .future().get(5, TimeUnit.SECONDS);
            assertNotEquals("我留在这儿等你", fallback.overheadBubble);
        } finally {
            runtime.shutdown();
        }
    }

    private static NativeTurnRequest turnReq(String id, SessionContext s, String msg) {
        long now = System.currentTimeMillis();
        MainHandCaptureResult mh = MainHandCaptureResult.empty("minecraft:overworld", now);
        return NativeTurnRequest.fromCapture(id, s, msg, false, mh)
                .withGameContext(TurnGameContextCapture.fromMainHand(mh).withWorldClockAndMode(0L, "FOLLOW"))
                .withCompanionId("aria");
    }
}
