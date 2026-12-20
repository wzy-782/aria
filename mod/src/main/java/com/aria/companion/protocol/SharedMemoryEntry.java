package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Bounded, sanitized shared-memory entry scoped to a single {@code (saveId, playerUuid, companionId)}.
 *
 * <p>Defense in depth: only {@link Kind#WITNESSED_RESPAWN} (recorded strictly from server-verified
 * companion-present death and respawn events) may carry {@link MemoryAttribution#WITNESSED_JOINTLY};
 * any other kind attempting to carry it is clamped to {@link MemoryAttribution#PLAYER_REPORTED}.
 */
public record SharedMemoryEntry(
        String id,
        Kind kind,
        String summary,
        String cue,
        MemoryAttribution attribution,
        String itemId,
        long recordedWorldDay,
        long recordedAtMs,
        boolean untrusted) {

    public static final int MAX_ID_CHARS = 64;
    public static final int MAX_SUMMARY_CHARS = 240;
    public static final int MAX_CUE_CHARS = 120;
    public static final int MAX_ITEM_ID_CHARS = 120;

    public enum Kind {
        AGREED_PLAN,
        PLAYER_REPORTED,
        UNSEEN_ITEM,
        DEPARTURE_NOTE,
        WITNESSED_RESPAWN;

        public static Kind fromWireSafe(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (Kind value : values()) {
                if (value.name().equals(normalized)) {
                    return value;
                }
            }
            return null;
        }
    }

    public SharedMemoryEntry {
        id = InstalledModMetadata.sanitizeToken(id, MAX_ID_CHARS);
        kind = kind == null ? Kind.PLAYER_REPORTED : kind;
        summary = InstalledModMetadata.sanitizeInline(summary, MAX_SUMMARY_CHARS);
        cue = InstalledModMetadata.sanitizeInline(cue, MAX_CUE_CHARS);
        MemoryAttribution safeAttribution = attribution == null ? MemoryAttribution.NONE : attribution;
        if (safeAttribution == MemoryAttribution.WITNESSED_JOINTLY && kind != Kind.WITNESSED_RESPAWN) {
            safeAttribution = MemoryAttribution.PLAYER_REPORTED;
        }
        attribution = safeAttribution;
        itemId = InstalledModMetadata.sanitizeToken(itemId, MAX_ITEM_ID_CHARS).toLowerCase(Locale.ROOT);
        recordedWorldDay = recordedWorldDay < 0L ? -1L : recordedWorldDay;
        recordedAtMs = Math.max(0L, recordedAtMs);
        if (kind != Kind.WITNESSED_RESPAWN) {
            untrusted = true;
        }
    }
}
