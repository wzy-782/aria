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
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnGameContextCapture.CompanionEquipmentEntry;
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
        for (String allowedStay : List.of("我留在这儿等你", "我先留在这儿等你", "好，原地待命", "I'm staying here")) {
            assertEquals(allowedStay, PlanningOutputVerifier.sanitizeAndVerifyBubble(
                    allowedStay, aria, List.of(), AllowedActionType.STAY), "Should allow STAY: " + allowedStay);
        }
        for (String allowedFollow : List.of("我继续跟随", "我先继续跟随", "I'm following you now")) {
            assertEquals(allowedFollow, PlanningOutputVerifier.sanitizeAndVerifyBubble(
                    allowedFollow, aria, List.of(), AllowedActionType.FOLLOW), "Should allow FOLLOW: " + allowedFollow);
        }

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

        // Third-person, subjectless, completed, opposite-direction, and mixed claims blocked on STAY.
        for (String blockedOnStay : List.of(
                "她把铜锭放进箱子了", "她已经打开了箱子", "她已停在原地", "她停止跟随", "旅伴已经打开了箱子",
                "已打开箱子", "已保存目标", "目标已保存", "打开了箱子", "把铜锭放进箱子了", "合成了铁剑",
                "开启了静音", "停下来了", "跟过来了", "切换了待命模式", "切换了跟随模式",
                "你去吧，已停止跟随", "你先走，已停止跟随",
                "继续跟随", "开始跟随", "我先继续跟随", "Following you now",
                "我留在这儿等你，她把铜锭放进箱子了", "我留在这儿等你。打开了箱子。", "好，我留在这儿等你。已保存目标。",
                "Aria stays here and opened the chest", "She opened the chest", "She is staying here",
                "Opened the chest", "Stopped following", "Goal saved",
                "I'm staying here. Opened the chest.", "Aria is staying here and she opened the chest")) {
            assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                    blockedOnStay, aria, List.of(), AllowedActionType.STAY),
                    "Must block on STAY: " + blockedOnStay);
        }

        // Opposite-direction and third-person claims blocked on FOLLOW.
        for (String blockedOnFollow : List.of(
                "停止跟随", "原地待命", "留在原地", "留在这儿等你", "我先留在这儿等你", "Staying here",
                "她继续跟随", "She is following you")) {
            assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                    blockedOnFollow, aria, List.of(), AllowedActionType.FOLLOW),
                    "Must block on FOLLOW: " + blockedOnFollow);
        }

        // Repeated authorized matches fail closed past MAX_CARRY_DEPTH (4) in linear time.
        assertFalse(PresentationTextGuard.hasUnsupportedActionAssertion("原地待命".repeat(4), AllowedActionType.STAY));
        assertTrue(PresentationTextGuard.hasUnsupportedActionAssertion("原地待命".repeat(5), AllowedActionType.STAY));
        long startNs = System.nanoTime();
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyBubble(
                "原地待命".repeat(500), aria, List.of(), AllowedActionType.STAY));
        assertTrue(PresentationTextGuard.hasUnsupportedActionAssertion(
                "跟上啦".repeat(1_000), AllowedActionType.FOLLOW));
        assertTrue(PresentationTextGuard.hasUnsupportedActionAssertion(
                "staying here ".repeat(1_000), AllowedActionType.STAY));
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertTrue(elapsedMs < 500L, "Expected fast fail-closed on repeated matches, took " + elapsedMs + " ms");

        // Narration and ambient notice stay strictly blocked.
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyNarration("我留在这儿等你", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyNarration("我继续跟随", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyAmbientNotice("我留在这儿等你", aria, List.of()));
        assertNull(PlanningOutputVerifier.sanitizeAndVerifyAmbientNotice("我继续跟随", aria, List.of()));
    }

    @Test
    void javaTurnRuntimePreservesAuthorizedStayBubbleExceptOnDialogueGuardFallback() throws Exception {
        AtomicReference<String> nextDialogue = new AtomicReference<>("好，我留在这儿等你回来。");
        AtomicReference<String> nextBubble = new AtomicReference<>("我留在这儿等你");
        AtomicReference<String> nextAction = new AtomicReference<>(AllowedActionType.STAY.name());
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
                r.overheadBubble = nextBubble.get();
                r.narration = "我留在这儿等你";
                r.action = new AriaProtocolModels.AllowedAction();
                r.action.type = nextAction.get();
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

            // Companion-worn "Ember Sword" is added to allowedObjectNames so it is not flagged as crossover.
            nextDialogue.set("这把剑手感不错。");
            nextBubble.set("Ember Sword 很亮");
            nextAction.set(AllowedActionType.NONE.name());
            AriaProtocolModels.CompanionReplyResponse withoutEquip =
                    runtime.submitTurn(turnReq("req-3", s, "你手里的剑怎么样？"))
                            .future().get(5, TimeUnit.SECONDS);
            assertNull(withoutEquip.overheadBubble, "Unworn Ember Sword must be blocked as crossover");

            NativeTurnRequest baseEquipReq = turnReq("req-4", s, "你手里的剑怎么样？");
            NativeTurnRequest withEquipReq = baseEquipReq.withGameContext(
                    baseEquipReq.gameContext().withCompanionEquipment(List.of(
                            new CompanionEquipmentEntry("mainhand", "demo:ember_sword", "Ember Sword", 1, 100, 200))));
            AriaProtocolModels.CompanionReplyResponse withEquip =
                    runtime.submitTurn(withEquipReq).future().get(5, TimeUnit.SECONDS);
            assertEquals("Ember Sword 很亮", withEquip.overheadBubble);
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
