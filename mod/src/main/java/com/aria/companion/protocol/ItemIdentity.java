package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Immutable item identity captured from Minecraft's item registry and tag system.
 */
public record ItemIdentity(
        String itemId,
        String namespace,
        String path,
        String displayName,
        String description,
        List<String> tags,
        boolean registered) {

    public ItemIdentity {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        String parsedNs = "";
        String parsedPath = itemId;
        int colon = itemId.indexOf(':');
        if (colon >= 0) {
            parsedNs = itemId.substring(0, colon);
            parsedPath = itemId.substring(colon + 1);
        }
        namespace = (namespace == null || namespace.isBlank()) ? parsedNs : namespace.trim().toLowerCase(Locale.ROOT);
        path = (path == null || path.isBlank()) ? parsedPath : path.trim().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? "" : displayName.trim();
        description = description == null ? "" : description.trim();
        tags = normalizeTags(tags);
    }

    public static String normalizeTagId(String rawTag) {
        if (rawTag == null) {
            return "";
        }
        String trimmed = rawTag.trim().toLowerCase(Locale.ROOT);
        while (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed;
    }

    private static List<String> normalizeTags(List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String tag : rawTags) {
            String normalized = normalizeTagId(tag);
            if (!normalized.isEmpty()) {
                unique.add(normalized);
            }
        }
        return List.copyOf(new ArrayList<>(unique));
    }
}
