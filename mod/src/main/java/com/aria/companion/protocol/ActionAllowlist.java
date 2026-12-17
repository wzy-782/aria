package com.aria.companion.protocol;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Shared action validation boundary matching backend/aria/shared/schemas.py.
 * Rejects unknown actions and prevents discussion text from triggering movement.
 */
public final class ActionAllowlist {
    private static final Pattern EXACT_FREEZE_STAY_PATTERN =
            Pattern.compile("^\\s*别动\\s*[!！。.]?\\s*$");

    private static final List<Pattern> EXPLICIT_FOLLOW_PATTERNS = List.of(
            Pattern.compile(
                    "^\\s*(跟我来|跟我走|跟着我|过来跟我走|follow\\s+me|come\\s+with\\s+me)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile(
                    "^\\s*(现在|立刻|马上)(跟我来|跟我走|跟着我)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE)
    );

    private static final List<Pattern> EXPLICIT_STAY_PATTERNS = List.of(
            Pattern.compile(
                    "^\\s*(在这里等我|在这等我|留在这里|待在这里|别动|站这里|stay\\s+here|wait\\s+here)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile(
                    "^\\s*(先|就)(在这里等我|在这等我|留在这里|待在这里)\\s*[!！。.]?\\s*$",
                    Pattern.CASE_INSENSITIVE)
    );

    private static final List<String> DISCUSSION_MARKERS = List.of(
            "要不要", "是不是", "还是", "如果", "讨论", "觉得", "应该",
            "行不行", "好不好", "吗", "？", "?", "should ", "what if", "would "
    );

    private static final List<String> CHINESE_NEGATION_MARKERS = List.of(
            "不要", "别", "不用", "不需要", "不必", "不许", "不准", "不能", "不想",
            "不再", "停止", "取消", "勿"
    );

    private static final Pattern ENGLISH_NEGATION_PATTERN = Pattern.compile(
            "(^|\\b)(don['’]?t|do\\s+not|stop|never|cancel|no\\s+longer|not)(\\b|$)",
            Pattern.CASE_INSENSITIVE);

    private ActionAllowlist() {}

    public enum ValidationResult {
        ALLOWED,
        REJECTED_INVALID,
        REJECTED_UNAUTHORIZED
    }

    public static Optional<AllowedActionType> detectDirectLocalCommand(String message) {
        if (message == null) {
            return Optional.empty();
        }
        String text = message.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        for (String marker : DISCUSSION_MARKERS) {
            if (text.contains(marker) || lowered.contains(marker)) {
                return Optional.empty();
            }
        }
        // Standalone "别动" is an explicit positive STAY command and must not be blocked by "别".
        if (EXACT_FREEZE_STAY_PATTERN.matcher(text).matches()) {
            return Optional.of(AllowedActionType.STAY);
        }
        if (containsNegationOrProhibition(text, lowered)) {
            return Optional.empty();
        }
        for (Pattern pat : EXPLICIT_FOLLOW_PATTERNS) {
            if (pat.matcher(text).matches()) {
                return Optional.of(AllowedActionType.FOLLOW);
            }
        }
        for (Pattern pat : EXPLICIT_STAY_PATTERNS) {
            if (pat.matcher(text).matches()) {
                return Optional.of(AllowedActionType.STAY);
            }
        }
        return Optional.empty();
    }

    private static boolean containsNegationOrProhibition(String text, String lowered) {
        for (String marker : CHINESE_NEGATION_MARKERS) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return ENGLISH_NEGATION_PATTERN.matcher(lowered).find();
    }

    public static boolean hasExplicitMovementIntent(String message, AllowedActionType actionType) {
        if (actionType == AllowedActionType.NONE || actionType == AllowedActionType.LOOK_AT_PLAYER) {
            return true;
        }
        return detectDirectLocalCommand(message).map(found -> found == actionType).orElse(false);
    }

    public static ValidationResult validate(String rawActionType, String playerMessage, boolean directLocalControl) {
        Optional<AllowedActionType> parsed = AllowedActionType.parseSafe(rawActionType);
        if (parsed.isEmpty()) {
            return ValidationResult.REJECTED_INVALID;
        }
        AllowedActionType action = parsed.get();
        if (directLocalControl || action == AllowedActionType.NONE || action == AllowedActionType.LOOK_AT_PLAYER) {
            return ValidationResult.ALLOWED;
        }
        return hasExplicitMovementIntent(playerMessage, action)
                ? ValidationResult.ALLOWED
                : ValidationResult.REJECTED_UNAUTHORIZED;
    }
}
