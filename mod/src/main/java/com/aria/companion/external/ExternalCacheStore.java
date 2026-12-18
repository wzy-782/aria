package com.aria.companion.external;

import java.util.List;
import java.util.Optional;

/**
 * Bounded disk-backed cache storing strictly extracted clean text and public metadata outside
 * world saves. Never stores raw HTML, cookies, credentials, or player/world data.
 */
public interface ExternalCacheStore {

    long DEFAULT_PAGE_TTL_SECONDS = 48L * 3600L;
    long DEFAULT_MOD_IDENTITY_TTL_SECONDS = 7L * 24L * 3600L;
    long DEFAULT_NEGATIVE_TTL_SECONDS = 15L * 60L;
    long DEFAULT_ROBOTS_TTL_SECONDS = 24L * 3600L;

    record CachedPage(
            String sourceName,
            String canonicalUrl,
            String title,
            String modId,
            String pageModVersion,
            String pageMcVersion,
            String extractedText,
            long fetchedAtMs) {

        public CachedPage {
            sourceName = sourceName == null ? "" : sourceName.trim();
            canonicalUrl = canonicalUrl == null ? "" : canonicalUrl.trim();
            title = title == null ? "" : title.trim();
            modId = modId == null ? "" : modId.trim();
            pageModVersion = pageModVersion == null ? "" : pageModVersion.trim();
            pageMcVersion = pageMcVersion == null ? "" : pageMcVersion.trim();
            extractedText = extractedText == null ? "" : extractedText.trim();
            fetchedAtMs = Math.max(0L, fetchedAtMs);
        }
    }

    record CachedModIdentity(
            String modId,
            String modName,
            String projectId,
            String slug,
            boolean confirmed,
            String wikiUrl,
            String sourceUrl,
            String issuesUrl,
            List<String> matchedUrls,
            long fetchedAtMs) {

        public CachedModIdentity {
            modId = modId == null ? "" : modId.trim();
            modName = modName == null ? "" : modName.trim();
            projectId = projectId == null ? "" : projectId.trim();
            slug = slug == null ? "" : slug.trim();
            wikiUrl = wikiUrl == null ? "" : wikiUrl.trim();
            sourceUrl = sourceUrl == null ? "" : sourceUrl.trim();
            issuesUrl = issuesUrl == null ? "" : issuesUrl.trim();
            matchedUrls = matchedUrls == null ? List.of() : List.copyOf(matchedUrls);
            fetchedAtMs = Math.max(0L, fetchedAtMs);
        }
    }

    Optional<CachedPage> getPage(String source, String urlOrQuery, String modVersion, String mcVersion);

    void putPage(
            String source,
            String urlOrQuery,
            String modVersion,
            String mcVersion,
            CachedPage page,
            long ttlSeconds);

    Optional<List<CachedPage>> getQueryResult(
            String source,
            String queryKey,
            String modVersion,
            String mcVersion);

    void putQueryResult(
            String source,
            String queryKey,
            String modVersion,
            String mcVersion,
            List<CachedPage> pages,
            long ttlSeconds);

    Optional<CachedModIdentity> getModIdentity(String modKey, String modVersion, String mcVersion);

    void putModIdentity(
            String modKey,
            String modVersion,
            String mcVersion,
            CachedModIdentity identity,
            long ttlSeconds);

    Optional<String> getNegativeReason(String source, String key, String modVersion, String mcVersion);

    void putNegative(
            String source,
            String key,
            String modVersion,
            String mcVersion,
            String reason,
            long ttlSeconds);

    Optional<String> getRobotsTxt(String host);

    void putRobotsTxt(String host, String rawRules, long ttlSeconds);

    /**
     * Returns cached same-site navigation links previously extracted from a page (clean URL +
     * anchor text only; never raw HTML), enabling cached landing pages to follow links identically
     * to an uncached fetch.
     */
    default Optional<List<TextAndHtmlExtractor.ExtractedLink>> getPageLinks(
            String source, String url, String modVersion, String mcVersion) {
        return Optional.empty();
    }

    /**
     * Stores clean same-site navigation links extracted from a page under the exact fetched URL.
     */
    default void putPageLinks(
            String source,
            String url,
            String modVersion,
            String mcVersion,
            List<TextAndHtmlExtractor.ExtractedLink> links,
            long ttlSeconds) {}

    /**
     * Returns the epoch-millisecond expiry timestamp of a cached page entry if currently present
     * and unexpired, so query-cache entries never outlive the constituent pages they were built from.
     */
    default Optional<Long> getPageExpiresAtMs(
            String source, String url, String modVersion, String mcVersion) {
        return Optional.empty();
    }
}
