package com.aria.companion.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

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

        List<String> negativeCommands = List.of(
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
                // English negative FOLLOW & STAY phrases
                "don't follow me",
                "don’t follow me",
                "DON'T FOLLOW ME!",
                "do not follow me",
                "Do not follow me.",
                "dont follow me",
                "stop following me",
                "never follow me",
                "don't stay here",
                "don’t stay here",
                "DON'T STAY HERE!",
                "do not stay here",
                "don't wait here",
                "stop waiting here");

        for (String phrase : negativeCommands) {
            assertEquals(
                    Optional.empty(),
                    ActionAllowlist.detectDirectLocalCommand(phrase),
                    "Negative/prohibition phrase must NOT trigger a local movement command: " + phrase);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(phrase, AllowedActionType.FOLLOW),
                    "Negative/prohibition phrase must NOT authorize FOLLOW: " + phrase);
            assertFalse(
                    ActionAllowlist.hasExplicitMovementIntent(phrase, AllowedActionType.STAY),
                    "Negative/prohibition phrase must NOT authorize STAY: " + phrase);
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
                "先在这里等我好不好",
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
}
