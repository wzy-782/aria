package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Compact client-captured crosshair target snapshot frozen at the moment the player opens dialogue
 * or triggers quick-ask so moving mobs or camera drift never lose what the player pointed at.
 */
public record PinnedCrosshairTarget(
        PerceivedObjectKind kind,
        String registryId,
        String displayName,
        String modId,
        double posX,
        double posY,
        double posZ,
        boolean hasPos,
        double distanceBlocks,
        long capturedAtMs,
        String summaryHint) {

    public PinnedCrosshairTarget {
        kind = kind == null ? PerceivedObjectKind.UNKNOWN : kind;
        registryId = sanitizeToken(registryId, 160);
        displayName = sanitizeInline(displayName, 120);
        modId = sanitizeToken(modId, 80);
        if (!hasPos || !Double.isFinite(posX) || !Double.isFinite(posY) || !Double.isFinite(posZ)) {
            hasPos = false;
            posX = 0.0d;
            posY = 0.0d;
            posZ = 0.0d;
        }
        if (!Double.isFinite(distanceBlocks) || distanceBlocks < 0.0d) {
            distanceBlocks = -1.0d;
        }
        capturedAtMs = Math.max(0L, capturedAtMs);
        summaryHint = sanitizeInline(summaryHint, 180);
    }

    public boolean isValid() {
        return kind != PerceivedObjectKind.UNKNOWN
                && (!registryId.isEmpty() || !displayName.isEmpty());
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
