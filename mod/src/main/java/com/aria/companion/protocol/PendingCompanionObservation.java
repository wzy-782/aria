package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Generic, non-hardcoded ambient observation anchor detected from local world state and surfaced
 * via a short in-world notice so subsequent player follow-ups ("怎么了？你发现了什么？") connect seamlessly.
 */
public record PendingCompanionObservation(
        String observationId,
        String category,
        String targetId,
        String targetDisplayName,
        String relativeDirection,
        double targetPosX,
        double targetPosY,
        double targetPosZ,
        boolean hasTargetPos,
        String factSummary,
        String systemNoticeText,
        CompanionMood mood,
        long createdAtMs,
        long expiresAtMs) {

    public static final long DEFAULT_TTL_MS = 180_000L;

    public static final String CATEGORY_UNFAMILIAR_BLOCK = "unfamiliar_block";
    public static final String CATEGORY_UNFAMILIAR_ENTITY = "unfamiliar_entity";
    public static final String CATEGORY_UNFAMILIAR_CONTAINER = "unfamiliar_container";
    public static final String CATEGORY_BIOME_OR_DIMENSION = "biome_or_dimension";
    public static final String CATEGORY_WEATHER_OR_NIGHTFALL = "weather_or_nightfall";
    public static final String CATEGORY_PLAYER_LOW_HEALTH = "player_low_health";
    public static final String CATEGORY_COMBAT_AFTERMATH = "combat_aftermath";

    public PendingCompanionObservation {
        observationId = InstalledModMetadata.sanitizeInline(observationId, 64);
        category = InstalledModMetadata.sanitizeToken(category, 64).toLowerCase(Locale.ROOT);
        targetId = InstalledModMetadata.sanitizeToken(targetId, 160).toLowerCase(Locale.ROOT);
        targetDisplayName = InstalledModMetadata.sanitizeInline(targetDisplayName, 96);
        relativeDirection = InstalledModMetadata.sanitizeInline(relativeDirection, 48);
        if (!hasTargetPos || !Double.isFinite(targetPosX) || !Double.isFinite(targetPosY) || !Double.isFinite(targetPosZ)) {
            hasTargetPos = false;
            targetPosX = 0.0d;
            targetPosY = 0.0d;
            targetPosZ = 0.0d;
        }
        factSummary = InstalledModMetadata.sanitizeInline(factSummary, 320);
        systemNoticeText = InstalledModMetadata.sanitizeInline(systemNoticeText, 96);
        mood = mood == null ? CompanionMood.CALM : mood;
        createdAtMs = Math.max(0L, createdAtMs);
        expiresAtMs = expiresAtMs <= 0L ? (createdAtMs + DEFAULT_TTL_MS) : Math.max(createdAtMs, expiresAtMs);
    }

    public boolean isExpired(long nowMs) {
        return expiresAtMs > 0L && nowMs > expiresAtMs;
    }

    public PendingCompanionObservation withTargetId(String nextTargetId) {
        return new PendingCompanionObservation(
                observationId,
                category,
                nextTargetId,
                targetDisplayName,
                relativeDirection,
                targetPosX,
                targetPosY,
                targetPosZ,
                hasTargetPos,
                factSummary,
                systemNoticeText,
                mood,
                createdAtMs,
                expiresAtMs);
    }

    public PendingCompanionObservation withTargetPos(double x, double y, double z) {
        return new PendingCompanionObservation(
                observationId,
                category,
                targetId,
                targetDisplayName,
                relativeDirection,
                x,
                y,
                z,
                true,
                factSummary,
                systemNoticeText,
                mood,
                createdAtMs,
                expiresAtMs);
    }
}
