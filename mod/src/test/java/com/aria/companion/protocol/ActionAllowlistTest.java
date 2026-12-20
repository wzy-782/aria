package com.aria.companion.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Unit tests for {@link ActionAllowlist}: positive Chinese/English FOLLOW and STAY commands
 * (including standalone "别动"), discussion-sentence filtering, negative/prohibition rejection,
 * and {@link ActionAllowlist#validate(String, String, boolean)} boundary enforcement.
 */
class ActionAllowlistTest {

    @Test
    void detectsExplicitChineseAndEnglishFollowCommands() {
        List<String> positiveFollowCommands = List.of(
                "跟我来",
                "跟我走",
                "跟着我",
                "过来跟我走",
                "现在跟我来",
                "立刻跟我走",
                "马上跟着我",
                "跟我来!",
                "跟我来！",
                "跟我走。",
                "跟着我.",
                "  现在跟我来！  ",
                "follow me",
                "Follow Me!",
                "FOLLOW ME.",
                "come with me",
                "Come   With   Me!");

        for (String command : positiveFollowCommands) {
            assertEquals(
                    Optional.of(AllowedActionType.FOLLOW),
                    ActionAllowlist.detectDirectLocalCommand(command),
                    "Expected explicit FOLLOW command to match: " + command);
            assertTrue(
                    ActionAllowlist.hasExplicitMovementIntent(command, AllowedActionType.FOLLOW),
                    "Expected explicit FOLLOW intent for: " + command);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(command, AllowedActionType.STAY),
                    "FOLLOW command must not authorize STAY: " + command);
        }
    }

    @Test
    void detectsExplicitChineseAndEnglishStayCommandsIncludingStandaloneBieDong() {
        List<String> positiveStayCommands = List.of(
                "在这里等我",
                "在这等我",
                "留在这里",
                "待在这里",
                "别动",
                "别动!",
                "别动！",
                "别动。",
                "  别动  ",
                "站这里",
                "先在这里等我",
                "先在这等我",
                "先留在这里",
                "先待在这里",
                "就在这里等我",
                "就在这等我",
                "就留在这里",
                "就待在这里",
                "在这里等我！",
                "先在这里等我。",
                "stay here",
                "Stay Here!",
                "STAY HERE.",
                "wait here",
                "Wait   Here!");

        for (String command : positiveStayCommands) {
            assertEquals(
                    Optional.of(AllowedActionType.STAY),
                    ActionAllowlist.detectDirectLocalCommand(command),
                    "Expected explicit STAY command to match: " + command);
            assertTrue(
                    ActionAllowlist.hasExplicitMovementIntent(command, AllowedActionType.STAY),
                    "Expected explicit STAY intent for: " + command);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(command, AllowedActionType.FOLLOW),
                    "STAY command must not authorize FOLLOW: " + command);
        }
    }

    @Test
    void rejectsNegativeAndProhibitionFollowAndStayPhrases() {
        // Standalone "别动" remains an explicit STAY command and must not be broken by negation filters.
        assertEquals(Optional.of(AllowedActionType.STAY), ActionAllowlist.detectDirectLocalCommand("别动"));

        // Negative-FOLLOW phrases remain non-local (no short-circuit) and forbid FOLLOW,
        // while authorizing an explicit model-proposed STAY in Wave 3C (23 entries).
        List<String> negativeFollowCommands = List.of(
                // Chinese negative FOLLOW phrases
                "别跟着我",
                "别跟着我！",
                "不要现在跟我来",
                "不要现在跟我来。",
                "别现在跟我来",
                "别现在跟我来!",
                "别立刻跟我来",
                "不要跟我来",
                "不要跟着我",
                "别跟我走",
                "别跟我走！",
                "不用跟着我",
                "不需要跟我来",
                "停止跟着我",
                "取消跟随",
                // English negative FOLLOW phrases
                "don't follow me",
                "don’t follow me",
                "DON'T FOLLOW ME!",
                "do not follow me",
                "Do not follow me.",
                "dont follow me",
                "stop following me",
                "never follow me");

        for (String phrase : negativeFollowCommands) {
            assertEquals(
                    Optional.empty(),
                    ActionAllowlist.detectDirectLocalCommand(phrase),
                    "Negative FOLLOW phrase must NOT trigger a local movement command: " + phrase);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(phrase, AllowedActionType.FOLLOW),
                    "Negative FOLLOW phrase must NOT authorize FOLLOW: " + phrase);
            assertTrue(
                    ActionAllowlist.hasExplicitMovementIntent(phrase, AllowedActionType.STAY),
                    "Negative FOLLOW phrase must authorize STAY intent: " + phrase);
        }

        // Negative-STAY phrases without an explicit follow cue forbid both FOLLOW and STAY (15 entries).
        List<String> negativeStayCommands = List.of(
                // Chinese negative STAY phrases
                "不用在这里等我",
                "不用在这里等我。",
                "不要在这里等我",
                "别待在这里",
                "别待在这里！",
                "别留在这里",
                "别站这里",
                "不用等我",
                "不必留在这里",
                // English negative STAY phrases
                "don't stay here",
                "don’t stay here",
                "DON'T STAY HERE!",
                "do not stay here",
                "don't wait here",
                "stop waiting here");

        for (String phrase : negativeStayCommands) {
            assertEquals(
                    Optional.empty(),
                    ActionAllowlist.detectDirectLocalCommand(phrase),
                    "Negative STAY phrase must NOT trigger a local movement command: " + phrase);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(phrase, AllowedActionType.FOLLOW),
                    "Negative STAY phrase must NOT authorize FOLLOW: " + phrase);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(phrase, AllowedActionType.STAY),
                    "Negative STAY phrase must NOT authorize STAY: " + phrase);
        }
    }

    @Test
    void filtersDiscussionAndQuestionSentences() {
        List<String> discussionSentences = List.of(
                "我们在讨论要不要让你跟着下矿？",
                "要不要现在跟我来",
                "是不是先在这里等我",
                "还是先在这里等我",
                "如果你现在跟我来会怎样",
                "讨论一下现在跟我来",
                "我觉得你先在这里等我",
                "你应该先在这里等我",
                "现在跟我来行不行",
                "现在跟我来吗",
                "跟我来？",
                "follow me?",
                "should you follow me",
                "Should you stay here",
                "what if you stay here",
                "would you follow me");

        for (String sentence : discussionSentences) {
            assertEquals(
                    Optional.empty(),
                    ActionAllowlist.detectDirectLocalCommand(sentence),
                    "Discussion or question must NOT trigger local command: " + sentence);
            assertEquals(
                    ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                    ActionAllowlist.validate("FOLLOW", sentence, false),
                    "Discussion must NOT authorize FOLLOW: " + sentence);
            assertEquals(
                    ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                    ActionAllowlist.validate("STAY", sentence, false),
                    "Discussion must NOT authorize STAY: " + sentence);
        }

        // Single trailing polite tag "好不好" authorizes STAY intent without triggering a direct local command.
        String politeStay = "先在这里等我好不好";
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(politeStay));
        assertEquals(
                ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                ActionAllowlist.validate("FOLLOW", politeStay, false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("STAY", politeStay, false));
    }

    @Test
    void handlesNullBlankAndUnrelatedMessagesSafely() {
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(null));
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(""));
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand("   \t\n  "));
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand("这里安全吗"));
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand("帮我看看前面有什么矿"));
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand("别动我的箱子"));
    }

    @Test
    void validateEnforcesAllowlistBoundariesDirectLocalControlAndIntentMatching() {
        // 1. Unknown / null / blank actions are always REJECTED_INVALID even with directLocalControl=true.
        for (String invalid : new String[] {null, "", "   ", "RUN_COMMAND", "TELEPORT", "ATTACK", "DROP_ITEMS"}) {
            assertEquals(
                    ActionAllowlist.ValidationResult.REJECTED_INVALID,
                    ActionAllowlist.validate(invalid, "跟我来", false),
                    "Invalid action must be REJECTED_INVALID (chat): " + invalid);
            assertEquals(
                    ActionAllowlist.ValidationResult.REJECTED_INVALID,
                    ActionAllowlist.validate(invalid, "", true),
                    "Invalid action must be REJECTED_INVALID (directLocalControl): " + invalid);
        }

        // 2. Read-only / non-movement actions (NONE, LOOK_AT_PLAYER) are always ALLOWED.
        for (String safeAction : List.of("NONE", "none", "LOOK_AT_PLAYER", "look_at_player")) {
            assertEquals(
                    ActionAllowlist.ValidationResult.ALLOWED,
                    ActionAllowlist.validate(safeAction, null, false));
            assertEquals(
                    ActionAllowlist.ValidationResult.ALLOWED,
                    ActionAllowlist.validate(safeAction, "", false));
            assertEquals(
                    ActionAllowlist.ValidationResult.ALLOWED,
                    ActionAllowlist.validate(safeAction, "别跟着我", false));
        }
        assertTrue(ActionAllowlist.hasExplicitMovementIntent(null, AllowedActionType.NONE));
        assertTrue(ActionAllowlist.hasExplicitMovementIntent("别跟着我", AllowedActionType.LOOK_AT_PLAYER));
        assertFalse(ActionAllowlist.hasExplicitMovementIntent("跟我来", null));

        // 3. directLocalControl=true allows explicit FOLLOW/STAY regardless of chat message text.
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("FOLLOW", null, true));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("FOLLOW", "", true));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("FOLLOW", "别跟着我", true));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("STAY", null, true));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("STAY", "don't stay here", true));

        // 4. directLocalControl=false requires matching positive intent; rejects negative, cross-action, or blank.
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("FOLLOW", "跟我来", false));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("follow", "现在跟我来", false));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("FOLLOW", "follow me", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("FOLLOW", "别动", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("FOLLOW", "别跟着我", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("FOLLOW", "不要现在跟我来", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("FOLLOW", "don't follow me", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("FOLLOW", null, false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("FOLLOW", "   ", false));

        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("STAY", "别动", false));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("stay", "先在这里等我", false));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED, ActionAllowlist.validate("STAY", "stay here", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("STAY", "跟我来", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("STAY", "不用在这里等我", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("STAY", "别待在这里", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("STAY", "don't stay here", false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("STAY", null, false));
        assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED, ActionAllowlist.validate("STAY", "", false));
    }

    @Test
    void authorizesNaturalMovementIntentWithoutExpandingDirectLocalCommands() {
        List<String> naturalStay = List.of(
                "你在这儿等我一会儿",
                "你在这等我一下",
                "你先在家待着",
                "在这待着先别动，我马上回来",
                "先停一下",
                "先在这儿歇会儿",
                "留在这儿吧",
                "先别走",
                "站这儿别动",
                "你先别动，帮我看一眼铜锭放哪儿最合适。",
                "wait here for a bit",
                "stay put",
                "stay here please");
        for (String msg : naturalStay) {
            assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(msg),
                    "Natural STAY must not short-circuit detectDirectLocalCommand: " + msg);
            assertTrue(ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.STAY),
                    "Expected STAY intent: " + msg);
            assertFalse(ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.FOLLOW),
                    "Must not authorize FOLLOW: " + msg);
            assertEquals(ActionAllowlist.ValidationResult.ALLOWED,
                    ActionAllowlist.validate("STAY", msg, false));
            assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                    ActionAllowlist.validate("FOLLOW", msg, false));
        }

        List<String> naturalFollow = List.of(
                "跟我走吧",
                "你跟上我",
                "跟上",
                "继续跟着我",
                "过来一起走",
                "别等了，跟我走",
                "别等了，走吧",
                "follow me please",
                "come along",
                "come with me now",
                "keep following me",
                "stop waiting here, let's go");
        for (String msg : naturalFollow) {
            assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(msg),
                    "Natural FOLLOW must not short-circuit detectDirectLocalCommand: " + msg);
            assertTrue(ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.FOLLOW),
                    "Expected FOLLOW intent: " + msg);
            assertFalse(ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.STAY),
                    "Must not authorize STAY: " + msg);
            assertEquals(ActionAllowlist.ValidationResult.ALLOWED,
                    ActionAllowlist.validate("FOLLOW", msg, false));
            assertEquals(ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                    ActionAllowlist.validate("STAY", msg, false));
        }

        // Negative-FOLLOW also validates ALLOWED for STAY and REJECTED_UNAUTHORIZED for FOLLOW.
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("STAY", "别跟着我", false));
        assertEquals(ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("STAY", "don't follow me", false));

        List<String> rejectedBoth = List.of(
                "不可信模型输出测试 #2",
                "这是什么书",
                "我拿的是啥",
                "我们在哪？",
                "别动我的箱子",
                "别走丢了",
                "别跟我走散了",
                "don't move my chest",
                "等我回来再说",
                "等我一下",
                "走吧",
                "不用等我，我走了",
                "要不要在这等",
                "如果我让你留这",
                "如果我让你留这，好吗？",
                "假如你留在这儿",
                "你会跟着我吗",
                "你觉得要跟我走吗？",
                "should you stay?",
                "if you stay here",
                "别停止跟随",
                "don't stop following me",
                "跟我走，别跟着我",
                "在这等我，跟我走",
                "书上写着“跟我走”",
                "牌子上写着「留在这里」",
                "书上写着“跟我走",
                "书上写着：跟我走",
                "村民说，跟我走",
                "the sign reads, stay here",
                "he said \"follow me\"");
        for (String msg : rejectedBoth) {
            assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(msg),
                    "Must not trigger direct local command: " + msg);
            assertFalse(ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.FOLLOW),
                    "Must not authorize FOLLOW: " + msg);
            assertFalse(ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.STAY),
                    "Must not authorize STAY: " + msg);
        }
        assertFalse(ActionAllowlist.hasExplicitMovementIntent(null, AllowedActionType.FOLLOW));
        assertFalse(ActionAllowlist.hasExplicitMovementIntent("   ", AllowedActionType.STAY));
    }

    @Test
    void rejectsUnquotedReportedSpeechAcrossCommasAndResetsAtSentenceBoundary() {
        List<String> reported = List.of(
                "牌子写着：危险，别动",
                "书上写着：先别急，跟我走",
                "他说了，跟我走",
                "the sign says: danger, stay here",
                "他说，等一下，跟我走",
                "他说道，跟我走",
                "i didn't say, follow me");
        List<Executable> checks = new ArrayList<>();
        for (String msg : reported) {
            checks.add(() -> assertIntent(msg, false, false));
        }
        checks.add(() -> assertIntent("牌子写着：危险。你先在这儿等我", false, true));
        assertAll(checks);
    }

    @Test
    void rejectsDismissiveGoAndProgressiveFollowFalsePositives() {
        assertAll(
                () -> assertIntent("不用等我，你走吧", false, false),
                () -> assertIntent("你跟着我呢", false, false));
    }

    @Test
    void handlesBareNegatedFollowPoliteTagsAndExpandedStayPlaces() {
        List<String> stayOnly = List.of(
                "先别跟",
                "别跟",
                "不用跟",
                "don't keep following me",
                "你在这儿等我一会儿，好吗？",
                "你在这儿等我一会儿，行吗？",
                "你在这儿等我一会儿，可以吗？",
                "你在这儿等我一会儿，好不好？",
                "你先在门口等我",
                "你在外面等我一下",
                "你在洞口待着",
                "你先别动，帮我看一眼铜锭放哪儿最合适。");
        List<String> followOnly = List.of(
                "你跟着我，别跟我走散了",
                "你跟着我，别跟我走丢了");
        List<String> neither = List.of(
                "别跟我说话",
                "如果我让你留这，好吗？",
                "你觉得要跟我走吗？",
                "要不要在这等？",
                "在这儿等我，好吗，好吗？",
                "你在这儿等我，不可以吗？",
                "你在这儿等我，不行吗？",
                "你在这儿等我，不好吗？",
                "你在这儿等我，可不可以吗？",
                "别在门口等我");

        List<Executable> checks = new ArrayList<>();
        for (String msg : stayOnly) {
            checks.add(() -> assertIntent(msg, false, true));
        }
        for (String msg : followOnly) {
            checks.add(() -> assertIntent(msg, true, false));
        }
        for (String msg : neither) {
            checks.add(() -> assertIntent(msg, false, false));
        }
        assertAll(checks);
    }

    private static void assertIntent(String msg, boolean expectFollow, boolean expectStay) {
        assertEquals(Optional.empty(), ActionAllowlist.detectDirectLocalCommand(msg),
                "Must not trigger direct local command: " + msg);
        assertEquals(expectFollow, ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.FOLLOW),
                "Unexpected FOLLOW intent for: " + msg);
        assertEquals(expectStay, ActionAllowlist.hasExplicitMovementIntent(msg, AllowedActionType.STAY),
                "Unexpected STAY intent for: " + msg);
    }
}
