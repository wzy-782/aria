package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedLink;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Generic HTML / Markdown documentation adapter for arbitrary mod websites, static documentation
 * builds (Docusaurus, MkDocs, GuideME, Sphinx, VitePress, GitHub Pages, etc.), and non-MediaWiki
 * wikis.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Follows at most 1 same-site link when remaining deadline allows and the link is clearly
 *       more specific to the query/item than the landing page.</li>
 *   <li>Caches strictly clean extracted text (NEVER raw HTML) in {@link ExternalCacheStore}.</li>
 *   <li>Zero per-mod hardcoding.</li>
 * </ul>
 */
public final class GenericHtmlDocAdapter {

    private static final String CACHE_SOURCE = "html";
    private static final String ACCEPT_DOC =
            "text/html, application/xhtml+xml, text/markdown, text/plain;q=0.9";
    private static final long MIN_REMAINING_MS_FOR_LINK_HOP = 500L;
    private static final double MIN_LINK_FOLLOW_SCORE = 3.5;

    private static final Set<String> NON_DOC_LINK_SEGMENTS = Set.of(
            "login", "signin", "sign-in", "signup", "sign-up", "register", "account",
            "privacy", "terms", "cookie", "cookies", "about", "contact", "donate", "patreon",
            "discord", "download", "downloads", "releases", "changelog", "license", "search",
            "edit", "history", "issues", "pulls", "discussions", "feed", "rss");

    private static final Set<String> DOC_PATH_BONUS_SEGMENTS = Set.of(
            "docs", "doc", "guide", "guides", "wiki", "manual", "mechanics", "blocks",
            "items", "machines", "features", "reference", "getting-started", "tutorial");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;

    public record AdapterOutcome(
            List<ExternalDocumentEvidence> documents,
            FetchOutcome.Status failureStatus,
            String failureDetail,
            boolean allFromCache) {

        public AdapterOutcome {
            documents = documents == null ? List.of() : List.copyOf(documents);
            failureDetail = failureDetail == null ? "" : failureDetail.trim();
        }
    }

    public GenericHtmlDocAdapter(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public AdapterOutcome retrieve(
            String docUrl,
            RetrievalRequest request,
            int maxDocsNeeded,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false);
        }
        URI targetUri = tryParseUri(docUrl);
        if (targetUri == null || targetUri.getHost() == null || targetUri.getHost().isBlank()
                || targetUri.getUserInfo() != null) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.BLOCKED_POLICY, "invalid_url", false);
        }

        int cap = Math.max(1, maxDocsNeeded);
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String modId = descriptor == null
                ? ""
                : firstNonBlank(descriptor.modId(), descriptor.namespace()).toLowerCase(Locale.ROOT);
        if (modId.isEmpty() && isVanillaMinecraftWikiHost(targetUri.getHost())) {
            modId = "minecraft";
        }
        String modName = descriptor == null ? "" : descriptor.modName();
        String modVer = firstNonBlank(descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint());
        String mcVer = firstNonBlank(descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint());
        String normalizedUrl = stripFragment(targetUri);

        // 1. Check disk page cache first (clean extracted text only, 0 network calls on hit)
        Optional<CachedPage> cachedLanding = getCachedPage(normalizedUrl, modVer, mcVer);
        if (cachedLanding.isPresent()) {
            List<ExternalDocumentEvidence> cachedDocs = new ArrayList<>();
            addEvidenceFromPage(cachedLanding.get(), request, cachedDocs, new LinkedHashSet<>());
            return new AdapterOutcome(cachedDocs, null, "", !cachedDocs.isEmpty());
        }

        if (isTimedOut(deadlineEpochMs)) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.TIMEOUT, "timeout", false);
        }
        String host = targetUri.getHost().toLowerCase(Locale.ROOT);

        // 2. Fetch landing page
        FetchOutcome landingOutcome = fetchClient.get(normalizedUrl, ACCEPT_DOC, deadlineEpochMs, cancellationToken);
        if (!landingOutcome.isOk()) {
            return new AdapterOutcome(List.of(), landingOutcome.status(), landingOutcome.detail(), false);
        }

        URI effectiveLandingUri = landingOutcome.finalUri() != null ? landingOutcome.finalUri() : targetUri;
        ExtractedDocument landingDoc = extractByContentType(
                landingOutcome.contentType(), landingOutcome.bodyText(), effectiveLandingUri, modName, modId);
        if (landingDoc == null) {
            return new AdapterOutcome(
                    List.of(), FetchOutcome.Status.BAD_CONTENT_TYPE, "unsupported_doc_content", false);
        }

        CachedPage landingPage = null;
        if (!landingDoc.text().isBlank()) {
            String canonical = landingDoc.canonicalUrl().isEmpty()
                    ? stripFragment(effectiveLandingUri)
                    : landingDoc.canonicalUrl();
            String sourceHost = effectiveLandingUri.getHost() == null
                    ? host
                    : effectiveLandingUri.getHost().toLowerCase(Locale.ROOT);
            landingPage = new CachedPage(
                    formatSourceName(sourceHost),
                    canonical,
                    landingDoc.title().isEmpty() ? sourceHost : landingDoc.title(),
                    modId,
                    landingDoc.versionHints().modVersion(),
                    landingDoc.versionHints().minecraftVersion(),
                    landingDoc.text(),
                    clock.millis());
            // Cache clean extracted text ONLY (never raw HTML)
            putCachedPage(normalizedUrl, modVer, mcVer, landingPage);
            if (!canonical.equalsIgnoreCase(normalizedUrl)) {
                putCachedPage(canonical, modVer, mcVer, landingPage);
            }
        }

        // 3. Score same-site links and follow AT MOST 1 link if budget allows and link is more specific
        CachedPage followedPage = null;
        ScoredLink followedLink = null;
        if (!landingDoc.sameSiteLinks().isEmpty()
                && remainingMs(deadlineEpochMs) > MIN_REMAINING_MS_FOR_LINK_HOP
                && !isCancelled(cancellationToken)) {
            ScoredLink bestLink = selectBestSameSiteLink(
                    landingDoc.sameSiteLinks(), effectiveLandingUri, request, descriptor);
            if (bestLink != null && shouldFollowLink(bestLink, effectiveLandingUri, landingPage, request, descriptor)) {
                followedLink = bestLink;
                followedPage = fetchSingleSameSiteLink(
                        bestLink.link().url(), effectiveLandingUri, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken);
                if (isCancelled(cancellationToken)) {
                    return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false);
                }
            }
        }

        // 4. Rank and assemble final bounded evidence list (preferring the more specific followed page)
        List<ExternalDocumentEvidence> results = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();

        String landingExcerpt = landingPage == null ? "" : selectExcerpt(landingPage, request);
        String followedExcerpt = followedPage == null ? "" : selectExcerpt(followedPage, request);

        double landingScore = landingExcerpt.isBlank()
                ? -1.0
                : PassageSelector.scoreTextRelevance(
                        landingPage.title() + "\n" + landingExcerpt, request.sanitizedQuery(), descriptor);
        double followedScore = followedExcerpt.isBlank()
                ? -1.0
                : PassageSelector.scoreTextRelevance(
                        followedPage.title() + "\n" + followedExcerpt, request.sanitizedQuery(), descriptor);
        if (followedPage != null && !followedExcerpt.isBlank()) {
            if (isRootOrIndexPath(effectiveLandingUri.getPath())) {
                followedScore += 3.0;
            }
            if (followedLink != null && followedLink.exactItemMatch()) {
                followedScore += 2.0;
            }
        }

        boolean followedFirst = followedPage != null && !followedExcerpt.isBlank()
                && (landingExcerpt.isBlank() || followedScore >= landingScore - 0.5);

        if (followedFirst) {
            addPreparedEvidence(followedPage, followedExcerpt, request, results, seenUrls);
            if (results.size() < cap && landingPage != null && !landingExcerpt.isBlank()) {
                addPreparedEvidence(landingPage, landingExcerpt, request, results, seenUrls);
            }
        } else {
            if (landingPage != null && !landingExcerpt.isBlank()) {
                addPreparedEvidence(landingPage, landingExcerpt, request, results, seenUrls);
            }
            if (results.size() < cap && followedPage != null && !followedExcerpt.isBlank()) {
                addPreparedEvidence(followedPage, followedExcerpt, request, results, seenUrls);
            }
        }

        return new AdapterOutcome(results, null, "", false);
    }

    private CachedPage fetchSingleSameSiteLink(
            String linkUrl,
            URI landingUri,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        URI linkUri = tryParseUri(linkUrl);
        if (linkUri == null || linkUri.getUserInfo() != null
                || !UrlSecurityPolicy.isSameSite(landingUri, linkUri)) {
            return null;
        }
        String normalizedLinkUrl = stripFragment(linkUri);
        Optional<CachedPage> cached = getCachedPage(normalizedLinkUrl, modVer, mcVer);
        if (cached.isPresent()) {
            return cached.get();
        }
        if (isCancelled(cancellationToken) || isTimedOut(deadlineEpochMs)) {
            return null;
        }
        String linkHost = linkUri.getHost() == null ? "" : linkUri.getHost().toLowerCase(Locale.ROOT);
        if (!linkHost.isEmpty() && fetchClient.isHostCoolingDown(linkHost)) {
            return null;
        }

        FetchOutcome outcome = fetchClient.get(normalizedLinkUrl, ACCEPT_DOC, deadlineEpochMs, cancellationToken);
        if (!outcome.isOk()) {
            return null;
        }
        URI effectiveUri = outcome.finalUri() != null ? outcome.finalUri() : linkUri;
        ExtractedDocument extracted = extractByContentType(
                outcome.contentType(), outcome.bodyText(), effectiveUri, modName, modId);
        if (extracted == null || extracted.text().isBlank()) {
            return null;
        }

        String canonical = extracted.canonicalUrl().isEmpty()
                ? stripFragment(effectiveUri)
                : extracted.canonicalUrl();
        String sourceHost = effectiveUri.getHost() == null
                ? linkHost
                : effectiveUri.getHost().toLowerCase(Locale.ROOT);
        CachedPage page = new CachedPage(
                formatSourceName(sourceHost),
                canonical,
                extracted.title().isEmpty() ? sourceHost : extracted.title(),
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        putCachedPage(normalizedLinkUrl, modVer, mcVer, page);
        if (!canonical.equalsIgnoreCase(normalizedLinkUrl)) {
            putCachedPage(canonical, modVer, mcVer, page);
        }
        return page;
    }

    private record ScoredLink(ExtractedLink link, double score, boolean exactItemMatch) {}

    static ScoredLink selectBestSameSiteLink(
            List<ExtractedLink> links,
            URI landingUri,
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor) {
        Set<String> queryTokens = PassageSelector.extractQueryTokens(request.sanitizedQuery(), descriptor);
        if (queryTokens.isEmpty()) {
            return null;
        }

        List<String> exactTargets = new ArrayList<>();
        if (descriptor != null) {
            if (!descriptor.displayName().isBlank()) {
                exactTargets.add(descriptor.displayName().trim().toLowerCase(Locale.ROOT));
            }
            if (!descriptor.registryId().isBlank()) {
                int colon = descriptor.registryId().indexOf(':');
                String path = colon >= 0 ? descriptor.registryId().substring(colon + 1) : descriptor.registryId();
                String phrase = path.replace('_', ' ').replace('-', ' ').trim().toLowerCase(Locale.ROOT);
                if (phrase.length() >= 3) {
                    exactTargets.add(phrase);
                }
            }
        }

        ScoredLink best = null;
        for (ExtractedLink link : links) {
            URI candidateUri = tryParseUri(link.url());
            if (candidateUri == null || candidateUri.getUserInfo() != null
                    || !UrlSecurityPolicy.isSameSite(landingUri, candidateUri)) {
                continue;
            }
            String decodedPath = decodePathSafe(candidateUri.getPath()).toLowerCase(Locale.ROOT);
            String cleanPathText = decodedPath.replaceAll("\\.(?:html?|md|txt)$", "")
                    .replace('/', ' ').replace('_', ' ').replace('-', ' ').trim();
            String lowerAnchor = link.anchorText().toLowerCase(Locale.ROOT);
            String combined = (lowerAnchor + " " + cleanPathText).trim();
            if (combined.isEmpty()) {
                continue;
            }

            Set<String> anchorTokens = PassageSelector.tokenize(lowerAnchor);
            Set<String> pathTokens = PassageSelector.tokenize(cleanPathText);

            double score = 0.0;
            boolean exactMatch = false;

            for (String target : exactTargets) {
                if (lowerAnchor.contains(target) || cleanPathText.contains(target)) {
                    score += 12.0;
                    exactMatch = true;
                }
            }

            int matchedTokens = 0;
            for (String qt : queryTokens) {
                boolean inAnchor = anchorTokens.contains(qt) || lowerAnchor.contains(qt);
                boolean inPath = pathTokens.contains(qt) || cleanPathText.contains(qt);
                if (inAnchor) {
                    score += 4.0;
                }
                if (inPath) {
                    score += 3.5;
                }
                if (inAnchor || inPath) {
                    matchedTokens++;
                }
            }
            if (matchedTokens >= 2) {
                score += matchedTokens * 1.5;
            }

            // Bonus for documentation subpaths, penalty for chrome/login/changelog links
            String[] segments = decodedPath.split("/");
            for (String seg : segments) {
                if (seg.isEmpty()) {
                    continue;
                }
                if (NON_DOC_LINK_SEGMENTS.contains(seg)) {
                    score -= 8.0;
                } else if (DOC_PATH_BONUS_SEGMENTS.contains(seg)) {
                    score += 0.75;
                }
            }
            if (pathDepth(decodedPath) > pathDepth(landingUri.getPath())) {
                score += 0.5;
            }

            if (score >= MIN_LINK_FOLLOW_SCORE && (best == null || score > best.score())) {
                best = new ScoredLink(link, score, exactMatch);
            }
        }
        return best;
    }

    private static boolean shouldFollowLink(
            ScoredLink bestLink,
            URI landingUri,
            CachedPage landingPage,
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor) {
        if (bestLink == null) {
            return false;
        }
        if (landingPage == null || landingPage.extractedText().isBlank()) {
            return true;
        }
        if (bestLink.exactItemMatch()) {
            // If landing page URL does not already contain the item path, following the dedicated page is much better
            String landingPath = decodePathSafe(landingUri.getPath()).toLowerCase(Locale.ROOT);
            boolean landingIsRootOrIndex = pathDepth(landingPath) <= 1
                    || landingPath.endsWith("/index.html")
                    || landingPath.endsWith("/index.htm")
                    || landingPath.endsWith("/home")
                    || landingPath.endsWith("/docs")
                    || landingPath.endsWith("/docs/");
            if (landingIsRootOrIndex) {
                return true;
            }
            double landingScore = PassageSelector.scoreTextRelevance(
                    landingPage.title() + "\n" + selectExcerpt(landingPage, request),
                    request.sanitizedQuery(),
                    descriptor);
            return bestLink.score() > landingScore * 0.75 || landingScore < 10.0;
        }

        // Non-exact match: follow when landing page looks like a directory/landing page or weak relevance
        String landingPath = decodePathSafe(landingUri.getPath()).toLowerCase(Locale.ROOT);
        if (pathDepth(landingPath) <= 1) {
            return true;
        }
        double landingScore = PassageSelector.scoreTextRelevance(
                landingPage.title() + "\n" + selectExcerpt(landingPage, request),
                request.sanitizedQuery(),
                descriptor);
        return bestLink.score() > landingScore + 2.0;
    }

    private static ExtractedDocument extractByContentType(
            String contentType, String body, URI baseUri, String modName, String modId) {
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.contains("json")) {
            return null;
        }
        if (ct.contains("markdown")) {
            return TextAndHtmlExtractor.extractMarkdown(body, baseUri, modName, modId);
        }
        if (ct.contains("text/plain")) {
            return TextAndHtmlExtractor.extractPlainText(body, "", baseUri, modName, modId);
        }
        // Default to HTML extraction for text/html, application/xhtml+xml, or unspecified
        return TextAndHtmlExtractor.extractHtml(body, baseUri, modName, modId);
    }

    private static String selectExcerpt(CachedPage page, RetrievalRequest request) {
        return PassageSelector.selectBestPassage(
                page.extractedText(),
                page.title(),
                request.sanitizedQuery(),
                request.lookupDescriptorOrNull(),
                ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
    }

    private void addEvidenceFromPage(
            CachedPage page,
            RetrievalRequest request,
            List<ExternalDocumentEvidence> out,
            Set<String> seenUrls) {
        String excerpt = selectExcerpt(page, request);
        addPreparedEvidence(page, excerpt, request, out, seenUrls);
    }

    private void addPreparedEvidence(
            CachedPage page,
            String excerpt,
            RetrievalRequest request,
            List<ExternalDocumentEvidence> out,
            Set<String> seenUrls) {
        if (page == null || excerpt == null || excerpt.isBlank()) {
            return;
        }
        String normUrl = page.canonicalUrl().toLowerCase(Locale.ROOT);
        if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
            return;
        }
        boolean mismatch = SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                page.pageModVersion(), page.pageMcVersion(), request);
        out.add(new ExternalDocumentEvidence(
                buildDocId(page.canonicalUrl()),
                page.sourceName(),
                page.canonicalUrl(),
                page.title(),
                page.modId(),
                page.pageModVersion(),
                page.pageMcVersion(),
                excerpt,
                true,
                false,
                mismatch,
                page.fetchedAtMs()));
    }

    private Optional<CachedPage> getCachedPage(String urlKey, String modVer, String mcVer) {
        if (cacheStore == null) {
            return Optional.empty();
        }
        return cacheStore.getPage(CACHE_SOURCE, urlKey, modVer, mcVer);
    }

    private void putCachedPage(String urlKey, String modVer, String mcVer, CachedPage page) {
        if (cacheStore != null && page != null && !page.extractedText().isBlank()) {
            cacheStore.putPage(
                    CACHE_SOURCE, urlKey, modVer, mcVer, page, ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
        }
    }

    private static String buildDocId(String canonicalUrl) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((canonicalUrl == null ? "" : canonicalUrl).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(18);
            hex.append("ext-doc-");
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (Exception ex) {
            return "ext-doc-" + Integer.toHexString(Objects.hashCode(canonicalUrl));
        }
    }

    private static boolean isRootOrIndexPath(String rawPath) {
        String p = decodePathSafe(rawPath).toLowerCase(Locale.ROOT);
        return pathDepth(p) <= 1
                || p.endsWith("/index.html")
                || p.endsWith("/index.htm")
                || p.endsWith("/home")
                || p.endsWith("/docs")
                || p.endsWith("/docs/");
    }

    private static int pathDepth(String path) {
        if (path == null || path.isBlank() || "/".equals(path)) {
            return 0;
        }
        int depth = 0;
        for (String seg : path.split("/")) {
            if (!seg.isEmpty()) {
                depth++;
            }
        }
        return depth;
    }

    private static String decodePathSafe(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        try {
            return URLDecoder.decode(path, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return path;
        }
    }

    private static String stripFragment(URI uri) {
        if (uri == null) {
            return "";
        }
        String raw = uri.toASCIIString();
        int hash = raw.indexOf('#');
        return hash >= 0 ? raw.substring(0, hash) : raw;
    }

    private static URI tryParseUri(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return URI.create(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean isVanillaMinecraftWikiHost(String rawHost) {
        if (rawHost == null) {
            return false;
        }
        String h = rawHost.trim().toLowerCase(Locale.ROOT);
        return "minecraft.wiki".equals(h) || "zh.minecraft.wiki".equals(h);
    }

    private static String formatSourceName(String sourceHost) {
        if ("zh.minecraft.wiki".equals(sourceHost)) {
            return "Minecraft Wiki (zh)";
        }
        if ("minecraft.wiki".equals(sourceHost)) {
            return "Minecraft Wiki";
        }
        return "Official Docs (" + sourceHost + ")";
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return b == null ? "" : b.trim();
    }

    private long remainingMs(long deadlineEpochMs) {
        return deadlineEpochMs - clock.millis();
    }

    private boolean isTimedOut(long deadlineEpochMs) {
        return clock.millis() >= deadlineEpochMs;
    }

    private static boolean isCancelled(CancellationToken token) {
        return token != null && token.isCancelled();
    }
}
