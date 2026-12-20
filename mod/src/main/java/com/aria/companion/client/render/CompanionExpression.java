package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import java.util.Locale;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only facial expressions supported by {@link RiggedCompanionModel} without expanding the
 * synced {@code CompanionMood} wire protocol or cloud system prompt.
 */
@OnlyIn(Dist.CLIENT)
public enum CompanionExpression {
    NEUTRAL("neutral"),
    GENTLE_SMILE("gentle_smile"),
    HAPPY("happy"),
    CURIOUS("curious"),
    CONCERNED("concerned"),
    SURPRISED("surprised"),
    SAD("sad"),
    ANNOYED("annoyed"),
    SERIOUS("serious"),
    EYES_CLOSED("eyes_closed");

    public static final int BLINK_OPEN = 0;
    public static final int BLINK_HALF = 1;
    public static final int BLINK_CLOSED = 2;

    public static final float BLINK_HALF_THRESHOLD = 0.28F;
    public static final float BLINK_CLOSED_THRESHOLD = 0.62F;

    private static final CompanionExpression[] VALUES = values();

    private final String id;

    CompanionExpression(String id) {
        this.id = id;
    }

    public String id() {
        return this.id;
    }

    public static int count() {
        return VALUES.length;
    }

    public static CompanionExpression fromId(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String norm = token.trim().toLowerCase(Locale.ROOT);
        for (CompanionExpression expr : VALUES) {
            if (expr.id.equals(norm)) {
                return expr;
            }
        }
        return null;
    }

    /**
     * Maps existing synced companion mood and local combat/hurt/health/dialogue state to one of the
     * 10 expressions. Routine blinking is handled separately via {@link #blinkStage(float)} so the
     * mouth and eyebrows stay expressive during a blink.
     */
    public static CompanionExpression resolve(
            String moodId,
            boolean dialogueFocused,
            boolean clientThinking,
            boolean busyInCombat,
            boolean recentlyHurt,
            boolean sleeping,
            float healthRatio) {
        if (sleeping) {
            return EYES_CLOSED;
        }
        float safeHp = Float.isFinite(healthRatio) ? Math.max(0.0F, Math.min(1.0F, healthRatio)) : 1.0F;
        if (recentlyHurt) {
            return safeHp <= 0.30F && !busyInCombat ? SAD : ANNOYED;
        }
        if (busyInCombat) {
            return SERIOUS;
        }
        if (safeHp > 0.0F && safeHp <= 0.30F) {
            return SAD;
        }
        String mood = AriaCompanionEntity.normalizeMoodId(moodId);
        return switch (mood) {
            case AriaCompanionEntity.MOOD_HAPPY -> HAPPY;
            case AriaCompanionEntity.MOOD_CURIOUS -> CURIOUS;
            case AriaCompanionEntity.MOOD_WORRIED -> safeHp <= 0.55F ? SAD : CONCERNED;
            case AriaCompanionEntity.MOOD_SURPRISED -> SURPRISED;
            case AriaCompanionEntity.MOOD_ALERT -> SERIOUS;
            case AriaCompanionEntity.MOOD_FOCUSED -> clientThinking ? CURIOUS : SERIOUS;
            default -> {
                if (clientThinking) {
                    yield CURIOUS;
                }
                yield dialogueFocused ? GENTLE_SMILE : NEUTRAL;
            }
        };
    }

    /** Converts a {@code [0, 1]} procedural blink amount into an eye-slot override stage. */
    public static int blinkStage(float blinkAmount) {
        if (!Float.isFinite(blinkAmount) || blinkAmount < BLINK_HALF_THRESHOLD) {
            return BLINK_OPEN;
        }
        return blinkAmount >= BLINK_CLOSED_THRESHOLD ? BLINK_CLOSED : BLINK_HALF;
    }
}
