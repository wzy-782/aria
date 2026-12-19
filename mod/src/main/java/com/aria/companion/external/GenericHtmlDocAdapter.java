package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.GitHubSourceAdapter.PageProvenance;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedLink;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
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
 * <p>Guarantees (B3, B5, C1, C4, P3):
 * <ul>
 *   <li>Follows at most 1 same-site link matching subject/query content words via whole-word
 *       matching (rejecting query-string links and non-article MediaWiki namespaces).</li>
 *   <li>Caches strictly clean extracted text AND clean same-site navigation links under the EXACT
 *       fetched URL only (C1 + C4 — never under {@code rel=canonical}), so a cached landing page
 *       follows the exact same links as an empty cache.</li>
 *   <li>Drops off-topic pages via B3 relevance gate and never returns a landing page alongside a
 *       dedicated subject page.</li>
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
            boolean allFromCache,
            List<PageProvenance> provenances) {

        public AdapterOutcome(
                List<ExternalDocumentEvidence> documents,
                FetchOutcome.Status failureStatus,
                String failureDetail,
                boolean allFromCache) {
            this(documents, failureStatus, failureDetail, allFromCache, List.of());
        }

        public AdapterOutcome {
            documents = documents == null ? List.of() : List.copyOf(documents);
            failureDetail = failureDetail == null ? "" : failureDetail.trim();
            provenances = provenances == null ? List.of() : List.copyOf(provenances);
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

        // 1. Check disk page cache AND cached sameSiteLinks (C1) first!
        CachedPage landingPage = null;
        List<ExtractedLink> landingLinks = List.of();
        URI effectiveLandingUri = targetUri;
        boolean landingFromCache = false;

        Optional<CachedPage> cachedLanding = getCachedPage(normalizedUrl, modVer, mcVer);
        if (cachedLanding.isPresent()) {
            landingPage = cachedLanding.get();
            landingFromCache = true;
            if (cacheStore != null) {
                landingLinks = cacheStore.getPageLinks(CACHE_SOURCE, normalizedUrl, modVer, mcVer)
                        .orElse(List.of());
            }
            URI cachedCanonicalUri = tryParseUri(landingPage.canonicalUrl());
            if (cachedCanonicalUri != null && cachedCanonicalUri.getHost() != null) {
                effectiveLandingUri = cachedCanonicalUri;
            }
        } else {
            if (isTimedOut(deadlineEpochMs)) {
                return new AdapterOutcome(List.of(), FetchOutcome.Status.TIMEOUT, "timeout", false);
            }
            String host = targetUri.getHost().toLowerCase(Locale.ROOT);
            FetchOutcome landingOutcome = fetchClient.get(
                    normalizedUrl, ACCEPT_DOC, deadlineEpochMs, cancellationToken);
            if (!landingOutcome.isOk()) {
                return new AdapterOutcome(List.of(), landingOutcome.status(), landingOutcome.detail(), false);
            }

            effectiveLandingUri = landingOutcome.finalUri() != null ? landingOutcome.finalUri() : targetUri;
            ExtractedDocument landingDoc = extractByContentType(
                    landingOutcome.contentType(), landingOutcome.bodyText(), effectiveLandingUri, modName, modId);
            if (landingDoc == null) {
                return new AdapterOutcome(
                        List.of(), FetchOutcome.Status.BAD_CONTENT_TYPE, "unsupported_doc_content", false);
            }
            landingLinks = landingDoc.sameSiteLinks();

            if (!landingDoc.text().isBlank()) {
                String displayUrl = stripFragment(effectiveLandingUri);
                String sourceHost = effectiveLandingUri.getHost() == null
                        ? host
                        : effectiveLandingUri.getHost().toLowerCase(Locale.ROOT);
                landingPage = new CachedPage(
                        formatSourceName(sourceHost),
                        displayUrl,
                        PassageSelector.capTitle(landingDoc.title().isEmpty() ? sourceHost : landingDoc.title()),
                        modId,
                        landingDoc.versionHints().modVersion(),
                        landingDoc.versionHints().minecraftVersion(),
                        landingDoc.text(),
                        clock.millis());
                // C4: Store strictly under the exact fetched URL normalizedUrl (NEVER under rel=canonical!)
                putCachedPage(normalizedUrl, modVer, mcVer, landingPage);
            }
            // C1: Cache clean same-site navigation links under exact fetched URL normalizedUrl
            if (cacheStore != null && !landingLinks.isEmpty()) {
                cacheStore.putPageLinks(
                        CACHE_SOURCE,
                        normalizedUrl,
                        modVer,
                        mcVer,
                        landingLinks,
                        ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
            }
        }

        // 2. Score same-site links (B5 whole-word, no query strings, no non-article namespaces)
        //    and follow AT MOST 1 link (works identically for fresh AND cached landing pages — C1!)
        CachedPage followedPage = null;
        String followedCacheUrl = "";
        boolean followedFromCache = false;
        ScoredLink followedLink = null;
        FetchOutcome.Status hopFailureStatus = null;
        String hopFailureDetail = "";

        if (!landingLinks.isEmpty()
                && remainingMs(deadlineEpochMs) > MIN_REMAINING_MS_FOR_LINK_HOP
                && !isCancelled(cancellationToken)) {
            ScoredLink bestLink = selectBestSameSiteLink(
                    landingLinks, effectiveLandingUri, request, descriptor);
            if (bestLink != null && shouldFollowLink(bestLink, effectiveLandingUri, landingPage, request, descriptor)) {
                followedLink = bestLink;
                LinkHopResult hop = fetchSingleSameSiteLink(
                        bestLink.link().url(), effectiveLandingUri, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken);
                if (isCancelled(cancellationToken) || hop.failureStatus == FetchOutcome.Status.CANCELLED) {
                    return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false);
                }
                followedPage = hop.page;
                followedCacheUrl = hop.exactCacheUrl;
                followedFromCache = hop.fromCache;
                if (hop.failureStatus != null && hop.failureStatus != FetchOutcome.Status.NOT_FOUND) {
                    hopFailureStatus = hop.failureStatus;
                    hopFailureDetail = hop.failureDetail;
                }
            }
        }

        // 3. Apply B3 strict relevance gate & never return landing/index alongside dedicated subject page!
        List<ExternalDocumentEvidence> results = new ArrayList<>();
        List<PageProvenance> provenances = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();

        String landingExcerpt = landingPage == null ? "" : selectExcerpt(landingPage, request);
        String followedExcerpt = followedPage == null ? "" : selectExcerpt(followedPage, request);

        boolean landingRelevant = landingPage != null
                && !landingExcerpt.isBlank()
                && PassageSelector.isDocumentRelevant(
                        landingPage.title(), landingExcerpt, request.sanitizedQuery(), descriptor);
        boolean followedRelevant = followedPage != null
                && !followedExcerpt.isBlank()
                && PassageSelector.isDocumentRelevant(
                        followedPage.title(), followedExcerpt, request.sanitizedQuery(), descriptor);

        boolean landingIsIndex = landingPage != null
                && PassageSelector.isLandingOrIndexUrl(landingPage.canonicalUrl(), landingPage.title());
        boolean followedIsDedicated = followedRelevant
                && !PassageSelector.isLandingOrIndexUrl(followedPage.canonicalUrl(), followedPage.title());

        if (followedRelevant) {
            double landingScore = landingRelevant
                    ? PassageSelector.scoreTextRelevance(
                            landingPage.title() + "\n" + landingExcerpt, request.sanitizedQuery(), descriptor)
                    : -1.0;
            double followedScore = PassageSelector.scoreTextRelevance(
                    followedPage.title() + "\n" + followedExcerpt, request.sanitizedQuery(), descriptor);
            if (landingIsIndex) {
                followedScore += 3.0;
            }
            if (followedLink != null && followedLink.exactItemMatch()) {
                followedScore += 2.0;
            }

            int landingRank = landingRelevant
                    ? SourceDiscoveryOrchestrator.documentQualityRank(
                            landingPage.canonicalUrl(),
                            landingPage.title(),
                            landingPage.pageModVersion(),
                            landingPage.pageMcVersion(),
                            false,
                            request)
                    : Integer.MAX_VALUE;
            int followedRank = SourceDiscoveryOrchestrator.documentQualityRank(
                    followedPage.canonicalUrl(),
                    followedPage.title(),
                    followedPage.pageModVersion(),
                    followedPage.pageMcVersion(),
                    false,
                    request);

            boolean preferFollowed = !landingRelevant
                    || followedRank < landingRank
                    || (followedRank == landingRank && followedScore >= landingScore - 0.5);
            if (preferFollowed) {
                addPreparedEvidence(
                        followedPage, followedCacheUrl, followedExcerpt, request, results, provenances, seenUrls);
                // B3: Never return a landing/index page alongside a page dedicated to the subject!
                if (results.size() < cap && landingRelevant && !(followedIsDedicated && landingIsIndex)) {
                    addPreparedEvidence(
                            landingPage, normalizedUrl, landingExcerpt, request, results, provenances, seenUrls);
                }
            } else {
                addPreparedEvidence(
                        landingPage, normalizedUrl, landingExcerpt, request, results, provenances, seenUrls);
                if (results.size() < cap && !(!landingIsIndex && !followedIsDedicated)) {
                    addPreparedEvidence(
                            followedPage, followedCacheUrl, followedExcerpt, request, results, provenances, seenUrls);
                }
            }
        } else if (landingRelevant) {
            addPreparedEvidence(
                    landingPage, normalizedUrl, landingExcerpt, request, results, provenances, seenUrls);
        }

        boolean allFromCache = !results.isEmpty() && landingFromCache
                && (followedPage == null || followedFromCache)
                && hopFailureStatus == null;
        return new AdapterOutcome(results, hopFailureStatus, hopFailureDetail, allFromCache, provenances);
    }

    private record LinkHopResult(
            CachedPage page,
            String exactCacheUrl,
            boolean fromCache,
            FetchOutcome.Status failureStatus,
            String failureDetail) {}

    private LinkHopResult fetchSingleSameSiteLink(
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
            return new LinkHopResult(null, "", false, null, "");
        }
        String normalizedLinkUrl = stripFragment(linkUri);
        Optional<CachedPage> cached = getCachedPage(normalizedLinkUrl, modVer, mcVer);
        if (cached.isPresent()) {
            return new LinkHopResult(cached.get(), normalizedLinkUrl, true, null, "");
        }
        if (isCancelled(cancellationToken)) {
            return new LinkHopResult(null, normalizedLinkUrl, false, FetchOutcome.Status.CANCELLED, "cancelled");
        }
        if (isTimedOut(deadlineEpochMs)) {
            return new LinkHopResult(null, normalizedLinkUrl, false, FetchOutcome.Status.TIMEOUT, "timeout");
        }
        String linkHost = linkUri.getHost() == null ? "" : linkUri.getHost().toLowerCase(Locale.ROOT);
        if (!linkHost.isEmpty() && fetchClient.isHostCoolingDown(linkHost)) {
            return new LinkHopResult(null, normalizedLinkUrl, false, FetchOutcome.Status.RATE_LIMITED, "host_cooldown");
        }

        FetchOutcome outcome = fetchClient.get(normalizedLinkUrl, ACCEPT_DOC, deadlineEpochMs, cancellationToken);
        if (!outcome.isOk()) {
            return new LinkHopResult(null, normalizedLinkUrl, false, outcome.status(), outcome.detail());
        }
        URI effectiveUri = outcome.finalUri() != null ? outcome.finalUri() : linkUri;
        ExtractedDocument extracted = extractByContentType(
                outcome.contentType(), outcome.bodyText(), effectiveUri, modName, modId);
        if (extracted == null || extracted.text().isBlank()) {
            return new LinkHopResult(null, normalizedLinkUrl, false, null, "");
        }

        String displayUrl = stripFragment(effectiveUri);
        String sourceHost = effectiveUri.getHost() == null
                ? linkHost
                : effectiveUri.getHost().toLowerCase(Locale.ROOT);
        CachedPage page = new CachedPage(
                formatSourceName(sourceHost),
                displayUrl,
                PassageSelector.capTitle(extracted.title().isEmpty() ? sourceHost : extracted.title()),
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        // C4: Store strictly under exact fetched URL normalizedLinkUrl (NEVER under rel=canonical!)
        putCachedPage(normalizedLinkUrl, modVer, mcVer, page);
        return new LinkHopResult(page, normalizedLinkUrl, false, null, "");
    }

    private record ScoredLink(ExtractedLink link, double score, boolean exactItemMatch) {}

    /**
     * B5 link selector: whole-word matching against subject/query content words only (excluding
     * question/stop words, mod-name words, and {@code <= 2}-letter ASCII words); rejects links
     * with query strings or non-article MediaWiki namespaces.
     */
    static ScoredLink selectBestSameSiteLink(
            List<ExtractedLink> links,
            URI landingUri,
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor) {
        List<String> targetWords = PassageSelector.extractSubjectOrQueryContentWords(
                request.sanitizedQuery(), descriptor);
        if (targetWords.isEmpty()) {
            return null;
        }

        List<String> exactTargets = new ArrayList<>();
        if (descriptor != null) {
            if (!descriptor.displayName().isBlank()) {
                exactTargets.add(descriptor.displayName().trim());
            }
            String regPhrase = PassageSelector.extractRegistryPathPhrase(descriptor.registryId());
            if (regPhrase.length() >= 3) {
                exactTargets.add(regPhrase);
            }
        }

        String targetMc = SourceDiscoveryOrchestrator.normalizeVersionToken(firstNonBlank(
                descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint()));
        String targetMod = SourceDiscoveryOrchestrator.normalizeVersionToken(firstNonBlank(
                descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint()));

        ScoredLink best = null;
        int bestVersionTieBreak = 0;
        for (ExtractedLink link : links) {
            URI candidateUri = tryParseUri(link.url());
            if (candidateUri == null || candidateUri.getUserInfo() != null
                    || !UrlSecurityPolicy.isSameSite(landingUri, candidateUri)) {
                continue;
            }
            // B5: NEVER follow links with query strings or non-article MediaWiki namespaces
            if (candidateUri.getRawQuery() != null && !candidateUri.getRawQuery().isEmpty()) {
                continue;
            }
            if (PassageSelector.isNonArticleMediaWikiPath(candidateUri.getRawPath())) {
                continue;
            }

            String decodedPath = decodePathSafe(candidateUri.getPath());
            String cleanPathText = decodedPath.replaceAll("(?i)\\.(?:html?|md|txt)$", "")
                    .replace('/', ' ').replace('_', ' ').replace('-', ' ').trim();
            String anchor = link.anchorText().trim();
            if (anchor.isEmpty() && cleanPathText.isEmpty()) {
                continue;
            }

            double score = 0.0;
            boolean exactMatch = false;

            for (String target : exactTargets) {
                if (PassageSelector.containsWholeWordIgnoreCase(anchor, target)
                        || PassageSelector.containsWholeWordIgnoreCase(cleanPathText, target)) {
                    score += 12.0;
                    exactMatch = true;
                }
            }

            int matchedTokens = 0;
            for (String word : targetWords) {
                boolean inAnchor = PassageSelector.containsWholeWordIgnoreCase(anchor, word);
                boolean inPath = PassageSelector.containsWholeWordIgnoreCase(cleanPathText, word);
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
            if (matchedTokens == 0 && !exactMatch) {
                continue;
            }
            if (matchedTokens >= 2) {
                score += matchedTokens * 1.5;
            }

            boolean matchedMc = false;
            boolean matchedMod = false;
            String[] segments = decodedPath.toLowerCase(Locale.ROOT).split("/");
            for (String seg : segments) {
                if (seg.isEmpty()) {
                    continue;
                }
                if (NON_DOC_LINK_SEGMENTS.contains(seg)) {
                    score -= 8.0;
                } else if (DOC_PATH_BONUS_SEGMENTS.contains(seg)) {
                    score += 0.75;
                }
                if ((!targetMc.isEmpty() && !matchedMc) || (!targetMod.isEmpty() && !matchedMod)) {
                    String normSeg = SourceDiscoveryOrchestrator.normalizeVersionToken(seg);
                    if (!normSeg.isEmpty()) {
                        if (!matchedMc && !targetMc.isEmpty() && normSeg.equals(targetMc)) {
                            matchedMc = true;
                        }
                        if (!matchedMod && !targetMod.isEmpty() && normSeg.equals(targetMod)) {
                            matchedMod = true;
                        }
                    }
                }
            }
            int versionTieBreak = (matchedMc ? 2 : 0) + (matchedMod ? 1 : 0);
            if (pathDepth(decodedPath) > pathDepth(landingUri.getPath())) {
                score += 0.5;
            }

            if (score >= MIN_LINK_FOLLOW_SCORE
                    && (best == null
                            || score > best.score()
                            || (Double.compare(score, best.score()) == 0
                                    && versionTieBreak > bestVersionTieBreak))) {
                best = new ScoredLink(link, score, exactMatch);
                bestVersionTieBreak = versionTieBreak;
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
        if (PassageSelector.isLandingOrIndexUrl(landingPage.canonicalUrl(), landingPage.title())
                || SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                        landingPage.pageModVersion(), landingPage.pageMcVersion(), request)) {
            return true;
        }
        if (bestLink.exactItemMatch()) {
            double landingScore = PassageSelector.scoreTextRelevance(
                    landingPage.title() + "\n" + selectExcerpt(landingPage, request),
                    request.sanitizedQuery(),
                    descriptor);
            return bestLink.score() > landingScore * 0.75 || landingScore < 10.0;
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

    private void addPreparedEvidence(
            CachedPage page,
            String exactCacheUrl,
            String excerpt,
            RetrievalRequest request,
            List<ExternalDocumentEvidence> out,
            List<PageProvenance> provenances,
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
                PassageSelector.buildUnifiedDocId(page.canonicalUrl()),
                page.sourceName(),
                page.canonicalUrl(),
                PassageSelector.capTitle(page.title()),
                page.modId(),
                page.pageModVersion(),
                page.pageMcVersion(),
                excerpt,
                true,
                false,
                mismatch,
                page.fetchedAtMs()));
        provenances.add(new PageProvenance(CACHE_SOURCE, exactCacheUrl, page.fetchedAtMs()));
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
