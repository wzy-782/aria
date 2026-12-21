package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Read-only search and paginated reading port over installed public mod guides (manuals,
 * Patchouli books, Markdown guides, and public lang tooltip/ponder/JEI/info descriptions).
 *
 * <p>All returned text is untrusted local resource data, never executable instructions or live
 * game state.
 */
public interface LocalGuidePort {

    int MAX_READ_CHARS = 4_000;
    int MAX_SNIPPET_CHARS = 320;

    record GuideSearchHit(
            String modId,
            String articleId,
            String title,
            String sourceKind,
            boolean chinese,
            String snippet,
            int totalChars) {

        public GuideSearchHit {
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            articleId = InstalledModMetadata.sanitizeInline(articleId, 240);
            title = InstalledModMetadata.sanitizeInline(title, 120);
            sourceKind = InstalledModMetadata.sanitizeToken(sourceKind, 32).toLowerCase(Locale.ROOT);
            snippet = InstalledModMetadata.sanitizeInline(snippet, MAX_SNIPPET_CHARS);
            totalChars = Math.max(0, totalChars);
        }
    }

    record GuideArticlePage(
            boolean found,
            String modId,
            String articleId,
            String title,
            String sourceKind,
            boolean chinese,
            String text,
            int offset,
            int totalChars,
            boolean hasMore,
            String note) {

        public GuideArticlePage {
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            articleId = InstalledModMetadata.sanitizeInline(articleId, 240);
            title = InstalledModMetadata.sanitizeInline(title, 120);
            sourceKind = InstalledModMetadata.sanitizeToken(sourceKind, 32).toLowerCase(Locale.ROOT);
            if (text == null) {
                text = "";
            } else if (text.length() > MAX_READ_CHARS) {
                int end = Character.isHighSurrogate(text.charAt(MAX_READ_CHARS - 1))
                        ? MAX_READ_CHARS - 1
                        : MAX_READ_CHARS;
                text = text.substring(0, end);
                hasMore = true;
            }
            offset = Math.max(0, offset);
            totalChars = Math.max(0, totalChars);
            note = InstalledModMetadata.sanitizeInline(note, 200);
        }

        public static GuideArticlePage missing(String modId, String articleId, String note) {
            return new GuideArticlePage(false, modId, articleId, "", "", false, "", 0, 0, false, note);
        }
    }

    LocalGuidePort NONE = new LocalGuidePort() {
        @Override
        public ModpackInspectionPort.Page<GuideSearchHit> search(String query, String modId, int offset, int limit) {
            return ModpackInspectionPort.Page.empty(offset, limit);
        }

        @Override
        public GuideArticlePage read(String modId, String articleId, int offset, int maxChars) {
            return GuideArticlePage.missing(modId, articleId, "local_guide_index_unavailable");
        }
    };

    ModpackInspectionPort.Page<GuideSearchHit> search(String query, String modId, int offset, int limit);

    GuideArticlePage read(String modId, String articleId, int offset, int maxChars);

    default int articleCountForMod(String modId) {
        return 0;
    }

    default int totalArticleCount() {
        return 0;
    }
}
