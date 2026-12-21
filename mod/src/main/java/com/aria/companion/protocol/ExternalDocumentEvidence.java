package com.aria.companion.protocol;

/**
 * Bounded, sanitized external gameplay documentation snippet returned by Team F's
 * {@link ExternalKnowledgeRetrievalPort}.
 *
 * <p>External documents are ALWAYS treated as untrusted data ({@code untrusted == true})
 * and never override local pack-specific runtime facts ({@code LOCAL_RUNTIME_WINS}).
 */
public record ExternalDocumentEvidence(
        String docId,
        String sourceName,
        String sourceUrl,
        String title,
        String modId,
        String modVersion,
        String minecraftVersion,
        String excerpt,
        boolean untrusted,
        boolean sanitizedInjectionStripped,
        boolean versionMismatchPossible,
        long retrievedAtMs) {

    public static final int MAX_EXCERPT_CHARS = 2_400;

    public ExternalDocumentEvidence {
        docId = (docId == null || docId.isBlank()) ? "ext-doc-unnamed" : docId.trim();
        sourceName = sourceName == null ? "" : sourceName.trim();
        sourceUrl = sanitizeUrl(sourceUrl);
        title = title == null ? "" : title.trim();
        modId = modId == null ? "" : modId.trim().toLowerCase(java.util.Locale.ROOT);
        modVersion = modVersion == null ? "" : modVersion.trim();
        minecraftVersion = minecraftVersion == null ? "" : minecraftVersion.trim();
        excerpt = excerpt == null ? "" : excerpt.trim();
        if (excerpt.length() > MAX_EXCERPT_CHARS) {
            excerpt = excerpt.substring(0, MAX_EXCERPT_CHARS);
        }
        // Hard security invariant: external documents are ALWAYS untrusted data.
        untrusted = true;
        retrievedAtMs = Math.max(0L, retrievedAtMs);
    }

    private static String sanitizeUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return "";
        }
        if (trimmed.contains("@") || trimmed.contains("\n") || trimmed.contains("\r")) {
            return "";
        }
        return trimmed.length() > 240 ? trimmed.substring(0, 240) : trimmed;
    }
}
