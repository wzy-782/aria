package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Compact, privacy-safe request for a lightweight event-driven ambient companion reaction.
 *
 * <p>Only generic world signals and recent notice deduplication text are serialized onto the
 * ambient LLM wire payload. Optional {@code targetId} and {@code targetPos*} fields are strictly
 * local-only metadata copied into {@link PendingCompanionObservation} for follow-up lookup and
 * companion head-look; they are never sent in ambient wire JSON.
 */
public record AmbientReactionRequest(
        SessionContext session,
        String companionId,
        CompanionMood currentMood,
        String eventCategory,
        String factSummary,
        String targetDisplayName,
        String relativeDirection,
        String dimension,
        String timeOfDay,
        double playerHealthRatio,
        List<String> recentNotices,
        String targetId,
        double targetPosX,
        double targetPosY,
        double targetPosZ,
        boolean hasTargetPos) {

    public static final int MAX_RECENT_NOTICES = 4;

    public AmbientReactionRequest {
        Objects.requireNonNull(session, "session");
        companionId = PlanningCompanionId.fromId(companionId).id();
        currentMood = currentMood == null ? CompanionMood.CALM : currentMood;
        eventCategory = InstalledModMetadata.sanitizeToken(eventCategory, 64).toLowerCase(Locale.ROOT);
        factSummary = InstalledModMetadata.sanitizeInline(factSummary, 320);
        targetDisplayName = InstalledModMetadata.sanitizeInline(targetDisplayName, 96);
        relativeDirection = InstalledModMetadata.sanitizeInline(relativeDirection, 48);
        dimension = InstalledModMetadata.sanitizeInline(dimension, 96);
        timeOfDay = InstalledModMetadata.sanitizeInline(timeOfDay, 32);
        if (!Double.isFinite(playerHealthRatio) || playerHealthRatio < 0.0d) {
            playerHealthRatio = -1.0d;
        } else if (playerHealthRatio > 1.0d) {
            playerHealthRatio = 1.0d;
        }
        recentNotices = boundNotices(recentNotices);
        targetId = InstalledModMetadata.sanitizeToken(targetId, 160).toLowerCase(Locale.ROOT);
        if (!hasTargetPos
                || !Double.isFinite(targetPosX)
                || !Double.isFinite(targetPosY)
                || !Double.isFinite(targetPosZ)) {
            hasTargetPos = false;
            targetPosX = 0.0d;
            targetPosY = 0.0d;
            targetPosZ = 0.0d;
        }
    }

    public AmbientReactionRequest(
            SessionContext session,
            String companionId,
            CompanionMood currentMood,
            String eventCategory,
            String factSummary,
            String targetDisplayName,
            String relativeDirection,
            String dimension,
            String timeOfDay,
            double playerHealthRatio,
            List<String> recentNotices) {
        this(
                session,
                companionId,
                currentMood,
                eventCategory,
                factSummary,
                targetDisplayName,
                relativeDirection,
                dimension,
                timeOfDay,
                playerHealthRatio,
                recentNotices,
                "",
                0.0d,
                0.0d,
                0.0d,
                false);
    }

    public AmbientReactionRequest withRecentNotices(List<String> notices) {
        return new AmbientReactionRequest(
                session,
                companionId,
                currentMood,
                eventCategory,
                factSummary,
                targetDisplayName,
                relativeDirection,
                dimension,
                timeOfDay,
                playerHealthRatio,
                notices,
                targetId,
                targetPosX,
                targetPosY,
                targetPosZ,
                hasTargetPos);
    }

    /**
     * Returns a copy carrying local-only target identity and world coordinates for the resulting
     * {@link PendingCompanionObservation}. Non-finite coordinates clear {@code hasTargetPos}.
     */
    public AmbientReactionRequest withTarget(String nextTargetId, double x, double y, double z) {
        return new AmbientReactionRequest(
                session,
                companionId,
                currentMood,
                eventCategory,
                factSummary,
                targetDisplayName,
                relativeDirection,
                dimension,
                timeOfDay,
                playerHealthRatio,
                recentNotices,
                nextTargetId,
                x,
                y,
                z,
                true);
    }

    private static List<String> boundNotices(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        // Scan backward so blank/formatting-only entries are dropped before slicing the last 4.
        List<String> reversed = new ArrayList<>(Math.min(raw.size(), MAX_RECENT_NOTICES));
        for (int i = raw.size() - 1; i >= 0 && reversed.size() < MAX_RECENT_NOTICES; i--) {
            String item = InstalledModMetadata.sanitizeInline(raw.get(i), 96);
            if (!item.isBlank()) {
                reversed.add(item);
            }
        }
        Collections.reverse(reversed);
        return List.copyOf(reversed);
    }
}
