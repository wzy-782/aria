package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Compact, privacy-safe request for a lightweight event-driven ambient companion reaction.
 * Carries only generic world signals and recent notice deduplication text—never raw coordinates or secrets.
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
        List<String> recentNotices) {

    public static final int MAX_RECENT_NOTICES = 4;

    public AmbientReactionRequest {
        Objects.requireNonNull(session, "session");
        companionId = PlanningCompanionId.fromId(companionId).id();
        currentMood = currentMood == null ? CompanionMood.CALM : currentMood;
        eventCategory = sanitizeToken(eventCategory, 64);
        factSummary = sanitizeInline(factSummary, 320);
        targetDisplayName = sanitizeInline(targetDisplayName, 96);
        relativeDirection = sanitizeInline(relativeDirection, 48);
        dimension = sanitizeInline(dimension, 96);
        timeOfDay = sanitizeInline(timeOfDay, 32);
        if (!Double.isFinite(playerHealthRatio) || playerHealthRatio < 0.0d) {
            playerHealthRatio = -1.0d;
        } else if (playerHealthRatio > 1.0d) {
            playerHealthRatio = 1.0d;
        }
        recentNotices = boundNotices(recentNotices);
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
                notices);
    }

    private static List<String> boundNotices(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>(Math.min(raw.size(), MAX_RECENT_NOTICES));
        int start = Math.max(0, raw.size() - MAX_RECENT_NOTICES);
        for (int i = start; i < raw.size() && cleaned.size() < MAX_RECENT_NOTICES; i++) {
            String item = sanitizeInline(raw.get(i), 96);
            if (!item.isEmpty()) {
                cleaned.add(item);
            }
        }
        return List.copyOf(cleaned);
    }

    private static String sanitizeToken(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return InstalledModMetadata.sanitizeToken(raw, maxLen).toLowerCase(Locale.ROOT);
    }

    private static String sanitizeInline(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return InstalledModMetadata.sanitizeInline(raw, maxLen);
    }
}
