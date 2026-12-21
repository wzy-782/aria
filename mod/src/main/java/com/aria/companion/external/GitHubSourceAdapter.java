package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedLink;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generic public GitHub documentation adapter supporting any repository URL
 * ({@code github.com/{owner}/{repo}}, {@code /tree/...}, {@code /blob/...}, {@code /wiki...},
 * and {@code raw.githubusercontent.com/...}) with zero per-mod hardcoding.
 *
 * <p>Guarantees (B3, B5, B6, C1, C4, P3):
 * <ul>
 *   <li>Caches {@code contents/docs} JSON listings (48h) and 404 responses (15m).</li>
 *   <li>Fetches a {@code docs/} file ONLY when its name/path contains the subject (or query content
 *       words) as a whole word; rejects {@code .}/{@code ..} path segments and percent-encodes
 *       spaces/non-ASCII cleanly.</li>
 *   <li>Checks page cache BEFORE rate-limit/network calls so a cached README is served even when
 *       {@code api.github.com} is rate-limited or unreachable; passes {@code ?ref=<ref>} when a
 *       branch/tag ref is present.</li>
 *   <li>Caches GitHub Wiki root links via {@link ExternalCacheStore#putPageLinks} so cached wiki
 *       roots follow the exact same subpage links as uncached fetches, and stores every page strictly
 *       under its exact fetched URL (C4).</li>
 * </ul>
 */
public final class GitHubSourceAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(GitHubSourceAdapter.class);

    private static final String CACHE_SOURCE = "github";
    private static final String DOCS_LIST_CACHE_SOURCE = "github_docs_list";
    private static final String GITHUB_API_HOST = "api.github.com";
    private static final String GITHUB_WEB_HOST = "github.com";
    private static final String GITHUB_RAW_HOST = "raw.githubusercontent.com";
    private static final String ACCEPT_GITHUB_JSON = "application/vnd.github+json";
    private static final String ACCEPT_GITHUB_RAW = "application/vnd.github.raw+json";
    private static final String ACCEPT_HTML = "text/html, application/xhtml+xml, text/plain;q=0.8";
    private static final String ACCEPT_TEXT = "text/plain, text/markdown, text/x-markdown;q=0.9";
    private static final long MIN_REMAINING_MS_FOR_HOP = 500L;
    private static final Set<String> GUIDE_DIRECTORIES = Set.of(
            "guides", "guide", "en_us", "zh_cn", "en", "zh", "items", "blocks", "entities");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;

    public record GitHubRepoRef(
            String owner,
            String repo,
            String ref,
            String subPath,
            boolean isBlob,
            boolean isWiki,
            boolean isIssuesOrMeta) {

        public String ownerRepo() {
            return owner + "/" + repo;
        }
    }

    public record PageProvenance(String cacheSource, String exactCacheUrl, long fetchedAtMs) {}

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

    public GitHubSourceAdapter(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Parses a GitHub or {@code raw.githubusercontent.com} HTTPS URL into structured repo fields,
     * rejecting {@code .} and {@code ..} traversal segments.
     */
    public static Optional<GitHubRepoRef> parseGitHubUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) || uri.getUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
            return Optional.empty();
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        if (!GITHUB_WEB_HOST.equals(host) && !GITHUB_RAW_HOST.equals(host)) {
            return Optional.empty();
        }
        List<String> segments = splitAndDecodeSafePath(uri.getRawPath());
        if (segments == null) {
            return Optional.empty();
        }
        if (GITHUB_RAW_HOST.equals(host)) {
            if (segments.size() >= 4 && "wiki".equalsIgnoreCase(segments.get(0))) {
                String owner = segments.get(1);
                String repo = stripGitSuffix(segments.get(2));
                if (!isSafeRepoSegment(owner) || !isSafeRepoSegment(repo)) {
                    return Optional.empty();
                }
                String subPath = joinFrom(segments, 3);
                return Optional.of(new GitHubRepoRef(owner, repo, "", subPath, false, true, false));
            }
            if (segments.size() >= 4) {
                String owner = segments.get(0);
                String repo = stripGitSuffix(segments.get(1));
                String ref = segments.get(2);
                if (!isSafeRepoSegment(owner) || !isSafeRepoSegment(repo) || !isSafePathSegment(ref)) {
                    return Optional.empty();
                }
                String subPath = joinFrom(segments, 3);
                return Optional.of(new GitHubRepoRef(owner, repo, ref, subPath, true, false, false));
            }
            return Optional.empty();
        }

        if (segments.size() < 2) {
            return Optional.empty();
        }
        String owner = segments.get(0);
        String repo = stripGitSuffix(segments.get(1));
        if (!isSafeRepoSegment(owner) || !isSafeRepoSegment(repo)) {
            return Optional.empty();
        }
        if (segments.size() == 2) {
            return Optional.of(new GitHubRepoRef(owner, repo, "", "", false, false, false));
        }

        String section = segments.get(2).toLowerCase(Locale.ROOT);
        if ("wiki".equals(section)) {
            String wikiPage = segments.size() > 3 ? joinFrom(segments, 3) : "";
            return Optional.of(new GitHubRepoRef(owner, repo, "", wikiPage, false, true, false));
        }
        if ("blob".equals(section) && segments.size() >= 5) {
            String ref = segments.get(3);
            String path = joinFrom(segments, 4);
            return Optional.of(new GitHubRepoRef(owner, repo, ref, path, true, false, false));
        }
        if ("tree".equals(section) && segments.size() >= 4) {
            String ref = segments.get(3);
            String path = segments.size() > 4 ? joinFrom(segments, 4) : "";
            return Optional.of(new GitHubRepoRef(owner, repo, ref, path, false, false, false));
        }
        if ("issues".equals(section) || "pulls".equals(section) || "releases".equals(section)
                || "discussions".equals(section)) {
            return Optional.of(new GitHubRepoRef(owner, repo, "", "", false, false, true));
        }
        return Optional.of(new GitHubRepoRef(owner, repo, "", "", false, false, false));
    }

    public AdapterOutcome retrieve(
            String githubUrl,
            RetrievalRequest request,
            int maxDocsNeeded,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false);
        }
        Optional<GitHubRepoRef> parsed = parseGitHubUrl(githubUrl);
        if (parsed.isEmpty()) {
            return new AdapterOutcome(List.of(), null, "", false);
        }

        GitHubRepoRef repoRef = parsed.get();
        int cap = Math.max(1, maxDocsNeeded);
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String modId = resolveModId(descriptor);
        String modName = descriptor == null ? "" : descriptor.modName();
        String modVer = firstNonBlank(descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint());
        String mcVer = firstNonBlank(descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint());

        List<ExternalDocumentEvidence> collected = new ArrayList<>();
        List<PageProvenance> provenances = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();
        FailureTracker failure = new FailureTracker();
        CacheTracker cacheTracker = new CacheTracker();

        // Case 1: Direct blob/raw file URL (percent-encoded safe segments; falls back to README on failure!)
        if (repoRef.isBlob() && !repoRef.ref().isEmpty() && !repoRef.subPath().isEmpty()) {
            Optional<String> encodedRef = encodeSafePath(repoRef.ref());
            Optional<String> encodedSubPath = encodeSafePath(repoRef.subPath());
            if (encodedRef.isPresent() && encodedSubPath.isPresent()) {
                String rawUrl = "https://" + GITHUB_RAW_HOST + "/" + encodeSegment(repoRef.owner())
                        + "/" + encodeSegment(repoRef.repo()) + "/" + encodedRef.get() + "/" + encodedSubPath.get();
                String htmlUrl = "https://" + GITHUB_WEB_HOST + "/" + encodeSegment(repoRef.owner())
                        + "/" + encodeSegment(repoRef.repo()) + "/blob/" + encodedRef.get() + "/" + encodedSubPath.get();
                fetchMarkdownFile(
                        rawUrl, htmlUrl, repoRef, request, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
                if (!collected.isEmpty() || failure.isHardAbort()) {
                    return buildOutcome(collected, provenances, request, cap, cancellationToken, failure, cacheTracker);
                }
            }
            // Fall through cleanly to README / docs if direct blob failed or had invalid/missing path
        }

        // Case 2: Explicit GitHub Wiki URL
        if (repoRef.isWiki() && collected.size() < cap && !isTimedOut(deadlineEpochMs)
                && !isCancelled(cancellationToken)) {
            fetchGitHubWiki(
                    repoRef, request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker, false);
            if (countSatisfactory(collected, request, cap) >= cap || failure.isHardAbort()) {
                return buildOutcome(collected, provenances, request, cap, cancellationToken, failure, cacheTracker);
            }
        }

        boolean prioritizeDocs = request.operationKind() == OperationKind.RETRIEVE_PUBLIC_GUIDE
                || hasSpecificObjectOrTopic(request, descriptor)
                || (!repoRef.subPath().isEmpty() && !repoRef.isBlob() && !repoRef.isWiki());

        // Case 3a: Check docs/ directory (only fetches files whose name/path matches subject/query as whole word!)
        if (prioritizeDocs && countSatisfactory(collected, request, cap) < cap && !isTimedOut(deadlineEpochMs)
                && !isCancelled(cancellationToken)) {
            String docsPath = (!repoRef.subPath().isEmpty() && !repoRef.isBlob() && !repoRef.isWiki())
                    ? repoRef.subPath()
                    : "docs";
            fetchDocsDirectory(
                    repoRef, docsPath, request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
            if (isCancelled(cancellationToken) || failure.status == FetchOutcome.Status.CANCELLED) {
                return buildOutcome(collected, provenances, request, cap, cancellationToken, failure, cacheTracker);
            }
            if (countSatisfactory(collected, request, cap) >= cap) {
                return buildOutcome(collected, provenances, request, cap, cancellationToken, failure, cacheTracker);
            }
            if (failure.isHardAbort()) {
                // B6: When docs/ timed out or exhausted request budget (NOT cancelled), still serve
                // a relevant cached README from disk with 0 network calls.
                if (collected.isEmpty()
                        && (failure.status == FetchOutcome.Status.TIMEOUT
                                || failure.status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED)) {
                    tryServeCachedReadme(
                            repoRef, request, modVer, mcVer, collected, provenances, seenUrls, cacheTracker);
                }
                return buildOutcome(collected, provenances, request, cap, cancellationToken, failure, cacheTracker);
            }
        }

        // Case 3b: Repository README via documented GitHub REST endpoint (always checks cache BEFORE rate-limit/network!)
        // B3: Do not fetch/append README landing page if we already found a dedicated matching docs/ or wiki page!
        boolean hasDedicatedDoc = hasDedicatedNonLandingDoc(collected, descriptor);
        if (!hasDedicatedDoc && collected.size() < cap && !isCancelled(cancellationToken) && !failure.isHardAbort()) {
            if (isTimedOut(deadlineEpochMs)) {
                if (collected.isEmpty()) {
                    tryServeCachedReadme(
                            repoRef, request, modVer, mcVer, collected, provenances, seenUrls, cacheTracker);
                }
            } else {
                fetchReadme(
                        repoRef, request, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
            }
        }

        // Case 3c: If README wasn't prioritized after docs and we still have no dedicated doc, check docs/
        if (!prioritizeDocs && countSatisfactory(collected, request, cap) < cap && !failure.isTerminalStop()
                && !isTimedOut(deadlineEpochMs) && !isCancelled(cancellationToken)) {
            fetchDocsDirectory(
                    repoRef, "docs", request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
        }

        // Case 3d: B6 GitHub Wiki fallback when a repo URL had no relevant docs/ or README match
        if (!repoRef.isWiki() && collected.isEmpty() && !failure.isTerminalStop()
                && !isTimedOut(deadlineEpochMs) && !isCancelled(cancellationToken)) {
            GitHubRepoRef wikiRef = new GitHubRepoRef(
                    repoRef.owner(), repoRef.repo(), "", "", false, true, false);
            fetchGitHubWiki(
                    wikiRef, request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker, true);
        }

        return buildOutcome(collected, provenances, request, cap, cancellationToken, failure, cacheTracker);
    }

    private void tryServeCachedReadme(
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modVer,
            String mcVer,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            CacheTracker cacheTracker) {
        String apiUrl = buildReadmeApiUrl(repoRef);
        Optional<CachedPage> cached = getCachedPage(apiUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addRelevantEvidenceFromPage(
                    cached.get(), CACHE_SOURCE, apiUrl, request, collected, provenances, seenUrls);
        }
    }

    private void fetchReadme(
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        String apiUrl = buildReadmeApiUrl(repoRef);
        String canonicalDefault = "https://" + GITHUB_WEB_HOST + "/" + encodeSegment(repoRef.owner())
                + "/" + encodeSegment(repoRef.repo());

        // B6: ALWAYS check page cache FIRST so a cached README is served even if api.github.com is rate-limited/down!
        Optional<CachedPage> cached = getCachedPage(apiUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addRelevantEvidenceFromPage(
                    cached.get(), CACHE_SOURCE, apiUrl, request, collected, provenances, seenUrls);
            return;
        }

        cacheTracker.recordNetwork();
        FetchOutcome outcome = fetchClient.get(apiUrl, ACCEPT_GITHUB_RAW, deadlineEpochMs, cancellationToken);
        if (!outcome.isOk()) {
            failure.record(outcome.status(), outcome.detail());
            return;
        }

        DecodedReadme decoded = decodeReadmePayload(outcome.bodyText(), canonicalDefault);
        if (decoded.markdown.isBlank()) {
            return;
        }

        URI baseUri = tryCreateUri(decoded.canonicalUrl);
        ExtractedDocument extracted = TextAndHtmlExtractor.extractMarkdown(
                decoded.markdown, baseUri, modName, modId);
        if (extracted.text().isBlank()) {
            return;
        }

        String title = PassageSelector.capTitle(
                extracted.title().isEmpty() ? (repoRef.ownerRepo() + " README") : extracted.title());
        CachedPage page = new CachedPage(
                "GitHub (" + repoRef.ownerRepo() + ")",
                decoded.canonicalUrl,
                title,
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        // C4: Store strictly under exact fetched URL (apiUrl)
        putCachedPage(apiUrl, modVer, mcVer, page);
        addRelevantEvidenceFromPage(page, CACHE_SOURCE, apiUrl, request, collected, provenances, seenUrls);
    }

    static String buildReadmeApiUrl(GitHubRepoRef repoRef) {
        String base = "https://" + GITHUB_API_HOST + "/repos/"
                + encodeSegment(repoRef.owner()) + "/" + encodeSegment(repoRef.repo()) + "/readme";
        if (repoRef.ref() != null && !repoRef.ref().isBlank()) {
            return base + "?ref=" + encodeSegment(repoRef.ref());
        }
        return base;
    }

    private void fetchDocsDirectory(
            GitHubRepoRef repoRef,
            String docsSubPath,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            int cap,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        // parseAndRankMatchingDocsFiles always returns empty when there are no target words (e.g. MOD + blank query).
        if (PassageSelector.extractSubjectOrQueryContentWords(
                request.sanitizedQuery(), request.lookupDescriptorOrNull()).isEmpty()) {
            return;
        }
        Optional<String> encodedDocsPath = encodeSafePath(docsSubPath);
        if (encodedDocsPath.isEmpty()) {
            return;
        }

        String contentsUrl = "https://" + GITHUB_API_HOST + "/repos/"
                + encodeSegment(repoRef.owner()) + "/" + encodeSegment(repoRef.repo())
                + "/contents/" + encodedDocsPath.get();
        if (!repoRef.ref().isEmpty()) {
            contentsUrl += "?ref=" + encodeSegment(repoRef.ref());
        }

        // B6: Check cached 404 negative entry and cached listing JSON BEFORE hitting network!
        String listingJson = null;
        if (cacheStore != null) {
            if (cacheStore.getNegativeReason(DOCS_LIST_CACHE_SOURCE, contentsUrl, modVer, mcVer).isPresent()) {
                cacheTracker.recordHit();
                return;
            }
            Optional<CachedPage> cachedListing =
                    cacheStore.getPage(DOCS_LIST_CACHE_SOURCE, contentsUrl, modVer, mcVer);
            if (cachedListing.isPresent()) {
                cacheTracker.recordHit();
                listingJson = cachedListing.get().extractedText();
            }
        }

        if (listingJson == null) {
            cacheTracker.recordNetwork();
            FetchOutcome listOutcome = fetchClient.get(
                    contentsUrl, ACCEPT_GITHUB_JSON, deadlineEpochMs, cancellationToken);
            if (!listOutcome.isOk()) {
                if (listOutcome.status() == FetchOutcome.Status.NOT_FOUND) {
                    if (cacheStore != null) {
                        cacheStore.putNegative(
                                DOCS_LIST_CACHE_SOURCE,
                                contentsUrl,
                                modVer,
                                mcVer,
                                "not_found",
                                ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS);
                    }
                } else {
                    failure.record(listOutcome.status(), listOutcome.detail());
                }
                return;
            }
            listingJson = compactDocsListingJson(listOutcome.bodyText());
            if (cacheStore != null && !listingJson.isEmpty()) {
                CachedPage listingPage = new CachedPage(
                        "GitHub Docs Index",
                        contentsUrl,
                        repoRef.ownerRepo() + "/" + docsSubPath,
                        modId,
                        "",
                        "",
                        listingJson,
                        clock.millis());
                cacheStore.putPage(
                        DOCS_LIST_CACHE_SOURCE,
                        contentsUrl,
                        modVer,
                        mcVer,
                        listingPage,
                        ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
            }
        }

        DocsListing listing = parseAndRankMatchingDocsFiles(listingJson, docsSubPath, repoRef, request);
        // Only the root listing may lead to one advertised guide directory; still at most two files.
        boolean allowGuideHop = request.operationKind() == OperationKind.RETRIEVE_PUBLIC_GUIDE
                || (request.operationKind() == OperationKind.LOOKUP_MOD_DOCUMENTATION
                        && PassageSelector.hasSpecificObject(request.lookupDescriptorOrNull()));
        if ("docs".equals(docsSubPath) && allowGuideHop
                && listing.files().isEmpty() && !listing.guidePath().isEmpty()
                && remainingMs(deadlineEpochMs) > MIN_REMAINING_MS_FOR_HOP
                && !isCancelled(cancellationToken) && !failure.isTerminalStop()) {
            fetchDocsDirectory(
                    repoRef, listing.guidePath(), request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
            return;
        }
        int fetchedCount = 0;
        for (DocsFileCandidate cand : listing.files()) {
            if (countSatisfactory(collected, request, cap) >= cap || fetchedCount >= 2 || isTimedOut(deadlineEpochMs)
                    || isCancelled(cancellationToken) || failure.isTerminalStop()) {
                break;
            }
            fetchedCount++;
            fetchMarkdownFile(
                    cand.rawUrl, cand.htmlUrl, repoRef, request, modId, modName, modVer, mcVer,
                    deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
        }
    }

    private void fetchGitHubWiki(
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            int cap,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker,
            boolean speculativeFallback) {
        String wikiBase = "https://" + GITHUB_WEB_HOST + "/" + encodeSegment(repoRef.owner())
                + "/" + encodeSegment(repoRef.repo()) + "/wiki";
        String targetUrl;
        if (repoRef.subPath().isEmpty()) {
            targetUrl = wikiBase;
        } else {
            Optional<String> encodedSub = encodeSafePath(repoRef.subPath());
            if (encodedSub.isEmpty()) {
                return;
            }
            targetUrl = wikiBase + "/" + encodedSub.get();
        }

        // If a specific wiki page name was given, check raw wiki markdown first
        if (!repoRef.subPath().isEmpty() && !repoRef.subPath().endsWith(".md")) {
            Optional<String> encodedSub = encodeSafePath(repoRef.subPath());
            if (encodedSub.isPresent()) {
                String rawWikiUrl = "https://" + GITHUB_RAW_HOST + "/wiki/" + encodeSegment(repoRef.owner())
                        + "/" + encodeSegment(repoRef.repo()) + "/" + encodedSub.get() + ".md";
                fetchMarkdownFile(
                        rawWikiUrl, targetUrl, repoRef, request, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
                if (!collected.isEmpty() || failure.isTerminalStop()) {
                    return;
                }
            }
        }

        // C1: Load BOTH cached wiki landing page AND its cached sameSiteLinks!
        CachedPage landingPage = null;
        List<ExtractedLink> wikiLinks = List.of();
        Optional<CachedPage> cached = getCachedPage(targetUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            landingPage = cached.get();
            if (cacheStore != null) {
                wikiLinks = cacheStore.getPageLinks(CACHE_SOURCE, targetUrl, modVer, mcVer).orElse(List.of());
            }
        } else {
            cacheTracker.recordNetwork();
            FetchOutcome outcome = fetchClient.get(targetUrl, ACCEPT_HTML, deadlineEpochMs, cancellationToken);
            if (!outcome.isOk()) {
                if (outcome.status() != FetchOutcome.Status.NOT_FOUND) {
                    if (!speculativeFallback || isHardAbortStatus(outcome.status())) {
                        failure.record(outcome.status(), outcome.detail());
                    }
                }
                return;
            }

            URI baseUri = outcome.finalUri() != null ? outcome.finalUri() : tryCreateUri(targetUrl);
            ExtractedDocument extracted = outcome.contentType().contains("html")
                    ? TextAndHtmlExtractor.extractHtml(outcome.bodyText(), baseUri, modName, modId)
                    : TextAndHtmlExtractor.extractMarkdown(outcome.bodyText(), baseUri, modName, modId);
            wikiLinks = extracted.sameSiteLinks();

            if (!extracted.text().isBlank()) {
                String displayUrl = targetUrl;
                landingPage = new CachedPage(
                        "GitHub Wiki (" + repoRef.ownerRepo() + ")",
                        displayUrl,
                        PassageSelector.capTitle(
                                extracted.title().isEmpty() ? (repoRef.ownerRepo() + " Wiki") : extracted.title()),
                        modId,
                        extracted.versionHints().modVersion(),
                        extracted.versionHints().minecraftVersion(),
                        extracted.text(),
                        clock.millis());
                // C4: Cache strictly under exact fetched URL targetUrl
                putCachedPage(targetUrl, modVer, mcVer, landingPage);
            }
            // C1: Cache wiki links under exact fetched URL targetUrl
            if (cacheStore != null && !wikiLinks.isEmpty()) {
                cacheStore.putPageLinks(
                        CACHE_SOURCE,
                        targetUrl,
                        modVer,
                        mcVer,
                        wikiLinks,
                        ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
            }
        }

        // If on wiki root, follow up to 2 whole-word-matching /wiki/<Page> links (works on BOTH fresh & cached root!)
        if (repoRef.subPath().isEmpty() && !wikiLinks.isEmpty()
                && remainingMs(deadlineEpochMs) > MIN_REMAINING_MS_FOR_HOP
                && !isCancelled(cancellationToken)) {
            String wikiPrefix = wikiBase.toLowerCase(Locale.ROOT) + "/";
            List<ExtractedLink> wikiCandidates = rankWikiLinks(wikiLinks, wikiPrefix, request, mcVer, 2);
            for (ExtractedLink candidate : wikiCandidates) {
                if (countSatisfactory(collected, request, cap) >= cap
                        || failure.isTerminalStop()
                        || remainingMs(deadlineEpochMs) <= MIN_REMAINING_MS_FOR_HOP
                        || isCancelled(cancellationToken)) {
                    break;
                }
                fetchWikiSubpage(
                        candidate.url(), repoRef, request, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
            }
        }

        // B3: Include wiki landing page ONLY if no dedicated subpage was found AND landing passes relevance
        if (landingPage != null && collected.isEmpty() && collected.size() < cap) {
            addRelevantEvidenceFromPage(
                    landingPage, CACHE_SOURCE, targetUrl, request, collected, provenances, seenUrls);
        }
    }

    private void fetchWikiSubpage(
            String subpageUrl,
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        Optional<CachedPage> cached = getCachedPage(subpageUrl, modVer, mcVer);
        if (cached.isPresent()
                && PassageSelector.hasSubstantiveBody(cached.get().title(), cached.get().extractedText())) {
            cacheTracker.recordHit();
            addRelevantEvidenceFromPage(
                    cached.get(), CACHE_SOURCE, subpageUrl, request, collected, provenances, seenUrls);
            return;
        }
        cacheTracker.recordNetwork();
        FetchOutcome sub = fetchClient.get(subpageUrl, ACCEPT_HTML, deadlineEpochMs, cancellationToken);
        if (!sub.isOk()) {
            if (sub.status() != FetchOutcome.Status.NOT_FOUND) {
                failure.record(sub.status(), sub.detail());
            }
            return;
        }
        URI baseUri = sub.finalUri() != null ? sub.finalUri() : tryCreateUri(subpageUrl);
        boolean isHtml = sub.contentType().contains("html");
        ExtractedDocument extracted = isHtml
                ? TextAndHtmlExtractor.extractHtml(sub.bodyText(), baseUri, modName, modId)
                : TextAndHtmlExtractor.extractMarkdown(sub.bodyText(), baseUri, modName, modId);
        String genericTitle = repoRef.ownerRepo() + " Wiki";
        String title = PassageSelector.capTitle(
                extracted.title().isEmpty() ? genericTitle : extracted.title());
        if (!PassageSelector.hasSubstantiveBody(title, extracted.text())) {
            if (isHtml && !failure.isTerminalStop()
                    && remainingMs(deadlineEpochMs) > MIN_REMAINING_MS_FOR_HOP
                    && !isCancelled(cancellationToken)) {
                String preferredTitle = (!extracted.title().isBlank()
                        && !extracted.title().equalsIgnoreCase(genericTitle)) ? title : "";
                tryFetchRawWikiSubpage(
                        subpageUrl, preferredTitle, repoRef, request, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
            }
            return;
        }
        CachedPage page = new CachedPage(
                "GitHub Wiki (" + repoRef.ownerRepo() + ")",
                subpageUrl,
                title,
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        // C4: Store strictly under exact fetched URL subpageUrl
        putCachedPage(subpageUrl, modVer, mcVer, page);
        addRelevantEvidenceFromPage(page, CACHE_SOURCE, subpageUrl, request, collected, provenances, seenUrls);
    }

    private void tryFetchRawWikiSubpage(
            String subpageUrl,
            String preferredTitle,
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        Optional<GitHubRepoRef> parsed = parseGitHubUrl(subpageUrl);
        if (parsed.isEmpty()) {
            return;
        }
        GitHubRepoRef subRef = parsed.get();
        if (!subRef.isWiki() || subRef.subPath().isEmpty() || subRef.subPath().endsWith(".md")
                || !subRef.owner().equalsIgnoreCase(repoRef.owner())
                || !subRef.repo().equalsIgnoreCase(repoRef.repo())) {
            return;
        }
        Optional<String> encodedSub = encodeSafePath(subRef.subPath());
        if (encodedSub.isEmpty()) {
            return;
        }
        String rawWikiUrl = "https://" + GITHUB_RAW_HOST + "/wiki/" + encodeSegment(repoRef.owner())
                + "/" + encodeSegment(repoRef.repo()) + "/" + encodedSub.get() + ".md";
        String resolvedTitle = preferredTitle.isBlank() ? wikiSlugTitle(subpageUrl) : preferredTitle;
        fetchMarkdownFile(
                rawWikiUrl, subpageUrl, resolvedTitle, repoRef, request, modId, modName, modVer, mcVer,
                deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
    }

    private void fetchMarkdownFile(
            String rawUrl,
            String canonicalHtmlUrl,
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        fetchMarkdownFile(
                rawUrl, canonicalHtmlUrl, "", repoRef, request, modId, modName, modVer, mcVer,
                deadlineEpochMs, cancellationToken, collected, provenances, seenUrls, failure, cacheTracker);
    }

    private void fetchMarkdownFile(
            String rawUrl,
            String canonicalHtmlUrl,
            String preferredTitle,
            GitHubRepoRef repoRef,
            RetrievalRequest request,
            String modId,
            String modName,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        Optional<CachedPage> cached = getCachedPage(rawUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addRelevantEvidenceFromPage(
                    cached.get(), CACHE_SOURCE, rawUrl, request, collected, provenances, seenUrls);
            return;
        }

        cacheTracker.recordNetwork();
        FetchOutcome outcome = fetchClient.get(rawUrl, ACCEPT_TEXT, deadlineEpochMs, cancellationToken);
        if (!outcome.isOk()) {
            if (outcome.status() != FetchOutcome.Status.NOT_FOUND) {
                failure.record(outcome.status(), outcome.detail());
            }
            return;
        }

        String displayUrl = canonicalHtmlUrl.isEmpty() ? rawUrl : canonicalHtmlUrl;
        URI baseUri = tryCreateUri(displayUrl);
        ExtractedDocument extracted = outcome.contentType().contains("html")
                ? TextAndHtmlExtractor.extractHtml(outcome.bodyText(), baseUri, modName, modId)
                : TextAndHtmlExtractor.extractMarkdown(outcome.bodyText(), baseUri, modName, modId);
        if (extracted.text().isBlank()) {
            return;
        }

        String rawTitle = !preferredTitle.isBlank()
                ? preferredTitle
                : (extracted.title().isEmpty() ? repoRef.ownerRepo() : extracted.title());
        String title = PassageSelector.capTitle(rawTitle);
        CachedPage page = new CachedPage(
                "GitHub (" + repoRef.ownerRepo() + ")",
                displayUrl,
                title,
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        // C4: Store strictly under exact fetched URL rawUrl
        putCachedPage(rawUrl, modVer, mcVer, page);
        addRelevantEvidenceFromPage(page, CACHE_SOURCE, rawUrl, request, collected, provenances, seenUrls);
    }

    private record DocsFileCandidate(String path, String rawUrl, String htmlUrl, double score) {}
    private record DocsListing(List<DocsFileCandidate> files, String guidePath) {}

    /**
     * B5 + B6: Parses a GitHub {@code contents/docs} listing and returns ONLY {@code .md}/{@code .txt}
     * files whose name or path matches the subject or query content words as whole words (never
     * fetching unrelated files like {@code docs/Development.md}).
     */
    private DocsListing parseAndRankMatchingDocsFiles(
            String jsonBody, String directory, GitHubRepoRef repoRef, RetrievalRequest request) {
        List<DocsFileCandidate> out = new ArrayList<>();
        String guidePath = "";
        if (jsonBody == null || jsonBody.isBlank()) {
            return new DocsListing(out, guidePath);
        }
        JsonArray entries;
        try {
            JsonElement parsed = JsonParser.parseString(jsonBody);
            if (parsed == null || !parsed.isJsonArray()) {
                return new DocsListing(out, guidePath);
            }
            entries = parsed.getAsJsonArray();
        } catch (JsonParseException | IllegalStateException | ClassCastException ex) {
            LOGGER.debug("Ignoring malformed GitHub contents JSON: {}", ex.getMessage());
            return new DocsListing(out, guidePath);
        }

        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        List<String> targetWords = PassageSelector.extractSubjectOrQueryContentWords(
                request.sanitizedQuery(), descriptor);
        if (targetWords.isEmpty()) {
            return new DocsListing(out, guidePath);
        }

        List<String> exactTargets = DocumentAliases.linkTargets(request.sanitizedQuery(), descriptor);
        for (JsonElement el : entries) {
            if (el == null || !el.isJsonObject()) {
                continue;
            }
            try {
                JsonObject item = el.getAsJsonObject();
                String type = getStringField(item, "type");
                String name = getStringField(item, "name");
                String path = getStringField(item, "path");
                if (!isSafePathSegment(name) || !path.equals(directory + "/" + name)) {
                    continue;
                }
                if ("dir".equals(type) && GUIDE_DIRECTORIES.contains(name) && guidePath.isEmpty()) {
                    guidePath = path;
                }
                if (!"file".equalsIgnoreCase(type)) {
                    continue;
                }
                String lowerName = name.toLowerCase(Locale.ROOT);
                if (!lowerName.endsWith(".md") && !lowerName.endsWith(".txt")) {
                    continue;
                }
                Optional<String> safeEncodedPath = encodeSafePath(path);
                if (safeEncodedPath.isEmpty()) {
                    continue;
                }

                double score = scoreDocsFilenameStrict(name, path, targetWords, exactTargets);
                if (score <= 0.0) {
                    continue;
                }

                String rawDownload = sanitizeAndEncodeDownloadUrl(
                        getStringField(item, "download_url"), repoRef, safeEncodedPath.get());
                if (rawDownload.isEmpty()) {
                    continue;
                }
                String refSeg = encodeSegment(repoRef.ref().isEmpty() ? "HEAD" : repoRef.ref());
                String htmlUrl = sanitizeAndEncodeHtmlUrl(
                        getStringField(item, "html_url"), repoRef, refSeg, safeEncodedPath.get());

                out.add(new DocsFileCandidate(path, rawDownload, htmlUrl, score));
            } catch (JsonParseException | IllegalStateException | ClassCastException ex) {
                LOGGER.debug("Skipping malformed GitHub contents item: {}", ex.getMessage());
            }
        }

        out.sort(Comparator.comparingDouble(DocsFileCandidate::score).reversed()
                .thenComparing(DocsFileCandidate::path));
        return new DocsListing(out, guidePath);
    }

    private static double scoreDocsFilenameStrict(
            String name,
            String path,
            List<String> targetWords,
            List<String> exactTargets) {
        String lowName = name.toLowerCase(Locale.ROOT);
        if (lowName.contains("changelog") || lowName.contains("license")
                || lowName.contains("contributing") || lowName.contains("code_of_conduct")
                || lowName.contains("security")) {
            return 0.0;
        }

        String normalized = (name + " " + path).replaceAll("(?i)\\.(?:md|txt)$", "")
                .replace('/', ' ').replace('_', ' ').replace('-', ' ').trim();

        double score = 0.0;
        int matchedWords = 0;
        for (String word : targetWords) {
            if (PassageSelector.containsWholeWordIgnoreCase(normalized, word)) {
                score += 5.0;
                matchedWords++;
            }
        }

        for (String target : exactTargets) {
            if (PassageSelector.containsWholeWordIgnoreCase(normalized, target)) {
                score += 12.0;
                matchedWords++;
            }
        }

        if (matchedWords == 0) {
            return 0.0;
        }
        if (matchedWords >= 2) {
            score += matchedWords * 2.0;
        }
        return score;
    }

    private static String compactDocsListingJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return "";
        }
        try {
            JsonElement parsed = JsonParser.parseString(rawJson);
            if (parsed == null || !parsed.isJsonArray()) {
                return "";
            }
            JsonArray compact = new JsonArray();
            for (JsonElement el : parsed.getAsJsonArray()) {
                if (el == null || !el.isJsonObject()) {
                    continue;
                }
                JsonObject src = el.getAsJsonObject();
                String type = getStringField(src, "type").toLowerCase(Locale.ROOT);
                String name = getStringField(src, "name");
                if (!"file".equals(type) && !("dir".equals(type) && GUIDE_DIRECTORIES.contains(name))) {
                    continue;
                }
                JsonObject dst = new JsonObject();
                dst.addProperty("type", type);
                dst.addProperty("name", name);
                dst.addProperty("path", getStringField(src, "path"));
                if ("file".equals(type)) {
                    dst.addProperty("download_url", getStringField(src, "download_url"));
                    dst.addProperty("html_url", getStringField(src, "html_url"));
                }
                compact.add(dst);
            }
            return compact.toString();
        } catch (JsonParseException | IllegalStateException | ClassCastException ex) {
            return "";
        }
    }

    private record ScoredWikiLink(ExtractedLink link, double score, int versionPref) {}

    static List<ExtractedLink> rankWikiLinks(
            List<ExtractedLink> links, String wikiPrefix, RetrievalRequest request, String mcVer, int limit) {
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        List<String> targetWords = PassageSelector.extractSubjectOrQueryContentWords(
                request.sanitizedQuery(), descriptor);
        if (targetWords.isEmpty() || limit <= 0) {
            return List.of();
        }

        List<String> exactTargets = DocumentAliases.linkTargets(request.sanitizedQuery(), descriptor);

        List<ScoredWikiLink> scored = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (ExtractedLink link : links) {
            URI uri = tryCreateUri(link.url());
            if (uri == null || (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty())) {
                continue;
            }
            String lowUrl = link.url().toLowerCase(Locale.ROOT);
            if (!lowUrl.startsWith(wikiPrefix)
                    || lowUrl.contains("/_history")
                    || lowUrl.contains("/_edit")
                    || PassageSelector.isNonArticleMediaWikiPath(uri.getRawPath())
                    || !seen.add(lowUrl)) {
                continue;
            }
            String slugPart = decodeSegmentSafe(lowUrl.substring(wikiPrefix.length()))
                    .replace('-', ' ').replace('_', ' ');
            String combined = (link.anchorText() + " " + slugPart).trim();

            double score = 0.0;
            int matchedWords = 0;
            for (String target : exactTargets) {
                if (PassageSelector.containsWholeWordIgnoreCase(combined, target)) {
                    score += 12.0;
                    matchedWords++;
                }
            }
            for (String word : targetWords) {
                if (PassageSelector.containsWholeWordIgnoreCase(combined, word)) {
                    score += 4.5;
                    matchedWords++;
                }
            }
            if (matchedWords > 0 && score > 0.0) {
                int versionPref = SourceDiscoveryOrchestrator.titleMcVersionPreference(combined, mcVer);
                scored.add(new ScoredWikiLink(link, score, versionPref));
            }
        }
        scored.sort(Comparator.comparingDouble(ScoredWikiLink::score).reversed()
                .thenComparing(Comparator.comparingInt(ScoredWikiLink::versionPref).reversed()));
        int count = Math.min(limit, scored.size());
        List<ExtractedLink> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(scored.get(i).link());
        }
        return List.copyOf(out);
    }

    private record DecodedReadme(String markdown, String canonicalUrl) {}

    private static DecodedReadme decodeReadmePayload(String body, String defaultCanonicalUrl) {
        if (body == null || body.isBlank()) {
            return new DecodedReadme("", defaultCanonicalUrl);
        }
        String trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            try {
                JsonElement el = JsonParser.parseString(trimmed);
                if (el != null && el.isJsonObject()) {
                    JsonObject obj = el.getAsJsonObject();
                    JsonElement contentEl = obj.get("content");
                    if (contentEl != null && contentEl.isJsonPrimitive()) {
                        String rawContent = contentEl.getAsString();
                        String encoding = getStringField(obj, "encoding");
                        String htmlUrl = getStringField(obj, "html_url");
                        String canonical = htmlUrl.startsWith("https://") ? htmlUrl : defaultCanonicalUrl;
                        if ("base64".equalsIgnoreCase(encoding)) {
                            String compact = rawContent.replaceAll("\\s+", "");
                            try {
                                byte[] bytes = Base64.getDecoder().decode(compact);
                                return new DecodedReadme(new String(bytes, StandardCharsets.UTF_8), canonical);
                            } catch (IllegalArgumentException ex) {
                                LOGGER.debug("Failed to base64 decode GitHub readme JSON: {}", ex.getMessage());
                                return new DecodedReadme("", canonical);
                            }
                        }
                        return new DecodedReadme(rawContent, canonical);
                    }
                }
            } catch (JsonParseException | IllegalStateException | ClassCastException ignored) {
                // Not JSON — fall through and treat as raw Markdown
            }
        }
        return new DecodedReadme(body, defaultCanonicalUrl);
    }

    private void addRelevantEvidenceFromPage(
            CachedPage page,
            String cacheSource,
            String exactCacheUrl,
            RetrievalRequest request,
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            Set<String> seenUrls) {
        if (page == null || page.extractedText().isBlank()) {
            return;
        }
        String excerpt = PassageSelector.selectBestPassage(
                page.extractedText(),
                page.title(),
                request.sanitizedQuery(),
                request.lookupDescriptorOrNull(),
                ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
        if (excerpt.isBlank()) {
            return;
        }
        // B3 strict relevance gate
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        boolean landing = PassageSelector.isLandingOrIndexUrl(page.canonicalUrl(), page.title(), descriptor);
        if (!PassageSelector.isDocumentRelevant(
                page.title(), excerpt, request.sanitizedQuery(), descriptor, landing)) {
            return;
        }
        String normUrl = page.canonicalUrl().toLowerCase(Locale.ROOT);
        if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
            return;
        }
        boolean mismatch = SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                page.pageModVersion(), page.pageMcVersion(), page.title(), request);
        if (!mismatch) {
            String slugTitle = wikiSlugTitle(page.canonicalUrl());
            if (!slugTitle.isEmpty()) {
                mismatch = SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                        page.pageModVersion(), page.pageMcVersion(), slugTitle, request);
            }
        }
        collected.add(new ExternalDocumentEvidence(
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
        provenances.add(new PageProvenance(cacheSource, exactCacheUrl, page.fetchedAtMs()));
    }

    private static boolean hasDedicatedNonLandingDoc(
            List<ExternalDocumentEvidence> docs, ExternalKnowledgeLookupDescriptor descriptor) {
        for (ExternalDocumentEvidence doc : docs) {
            if (doc != null && !PassageSelector.isLandingOrIndexUrl(doc.sourceUrl(), doc.title(), descriptor)) {
                return true;
            }
        }
        return false;
    }

    private static void pruneLandingIfDedicatedExists(
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            ExternalKnowledgeLookupDescriptor descriptor) {
        if (!hasDedicatedNonLandingDoc(collected, descriptor) || collected.size() <= 1) {
            return;
        }
        for (int i = collected.size() - 1; i >= 0; i--) {
            ExternalDocumentEvidence doc = collected.get(i);
            if (PassageSelector.isLandingOrIndexUrl(doc.sourceUrl(), doc.title(), descriptor)) {
                collected.remove(i);
                if (i < provenances.size()) {
                    provenances.remove(i);
                }
            }
        }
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

    private static int countSatisfactory(
            List<ExternalDocumentEvidence> docs, RetrievalRequest request, int cap) {
        int limit = Math.max(1, cap);
        if (docs.size() <= limit) {
            int count = 0;
            for (ExternalDocumentEvidence doc : docs) {
                if (SourceDiscoveryOrchestrator.isSatisfactoryDocument(doc, request)) {
                    count++;
                }
            }
            return count;
        }
        int[] ranks = new int[docs.size()];
        for (int i = 0; i < docs.size(); i++) {
            ExternalDocumentEvidence doc = docs.get(i);
            ranks[i] = (doc == null || doc.excerpt().isBlank())
                    ? SourceDiscoveryOrchestrator.INVALID_DOCUMENT_RANK
                    : SourceDiscoveryOrchestrator.documentQualityRank(doc, request);
        }
        Arrays.sort(ranks);
        int count = 0;
        for (int i = 0; i < limit; i++) {
            if (SourceDiscoveryOrchestrator.isSatisfactoryRank(ranks[i])) {
                count++;
            }
        }
        return count;
    }

    private record DocWithProvenance(ExternalDocumentEvidence doc, PageProvenance provenance) {}

    private AdapterOutcome buildOutcome(
            List<ExternalDocumentEvidence> collected,
            List<PageProvenance> provenances,
            RetrievalRequest request,
            int cap,
            CancellationToken cancellationToken,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        if (isCancelled(cancellationToken) || failure.status == FetchOutcome.Status.CANCELLED) {
            String detail = (failure.status == FetchOutcome.Status.CANCELLED && !failure.detail.isBlank())
                    ? failure.detail
                    : "cancelled";
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, detail, false, List.of());
        }
        // B3: Never return a landing/README page alongside a dedicated subject page
        ExternalKnowledgeLookupDescriptor descriptor =
                request == null ? null : request.lookupDescriptorOrNull();
        pruneLandingIfDedicatedExists(collected, provenances, descriptor);
        int limit = Math.max(1, cap);
        List<ExternalDocumentEvidence> outDocs = collected;
        List<PageProvenance> outProvs = provenances;
        if (collected.size() > 1) {
            List<DocWithProvenance> paired = new ArrayList<>(collected.size());
            for (int i = 0; i < collected.size(); i++) {
                ExternalDocumentEvidence doc = collected.get(i);
                PageProvenance prov = i < provenances.size()
                        ? provenances.get(i)
                        : new PageProvenance("", doc.sourceUrl(), doc.retrievedAtMs());
                paired.add(new DocWithProvenance(doc, prov));
            }
            paired.sort(Comparator.comparingInt(
                    item -> SourceDiscoveryOrchestrator.documentQualityRank(item.doc(), request)));
            int finalSize = Math.min(limit, paired.size());
            outDocs = new ArrayList<>(finalSize);
            outProvs = new ArrayList<>(finalSize);
            for (int i = 0; i < finalSize; i++) {
                DocWithProvenance item = paired.get(i);
                outDocs.add(item.doc());
                outProvs.add(item.provenance());
            }
        }
        boolean allFromCache = !outDocs.isEmpty() && cacheTracker.allFromCache();
        return new AdapterOutcome(outDocs, failure.status, failure.detail, allFromCache, outProvs);
    }

    private static String sanitizeAndEncodeDownloadUrl(
            String rawDownloadUrl, GitHubRepoRef repoRef, String safeEncodedPath) {
        if (rawDownloadUrl != null && rawDownloadUrl.startsWith("https://")) {
            String candidate = rawDownloadUrl.trim().replace(" ", "%20");
            URI uri = tryCreateUri(candidate);
            if (uri != null && uri.getHost() != null
                    && GITHUB_RAW_HOST.equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null) {
                List<String> decodedSegs = splitAndDecodeSafePath(uri.getRawPath());
                if (decodedSegs != null && decodedSegs.size() >= 4
                        && decodedSegs.get(0).equalsIgnoreCase(repoRef.owner())
                        && decodedSegs.get(1).equalsIgnoreCase(repoRef.repo())
                        && uri.getPath().endsWith("/" + decodeSegmentSafe(safeEncodedPath))) {
                    StringBuilder rebuilt = new StringBuilder("https://").append(GITHUB_RAW_HOST);
                    for (String seg : decodedSegs) {
                        rebuilt.append('/').append(encodeSegment(seg));
                    }
                    return rebuilt.toString();
                }
                return "";
            }
        }
        String refSeg = encodeSegment(repoRef.ref().isEmpty() ? "HEAD" : repoRef.ref());
        return "https://" + GITHUB_RAW_HOST + "/" + encodeSegment(repoRef.owner())
                + "/" + encodeSegment(repoRef.repo()) + "/" + refSeg + "/" + safeEncodedPath;
    }

    private static String sanitizeAndEncodeHtmlUrl(
            String rawHtmlUrl, GitHubRepoRef repoRef, String encodedRef, String safeEncodedPath) {
        if (rawHtmlUrl != null && rawHtmlUrl.startsWith("https://")) {
            String candidate = rawHtmlUrl.trim().replace(" ", "%20");
            URI uri = tryCreateUri(candidate);
            if (uri != null && uri.getHost() != null
                    && GITHUB_WEB_HOST.equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null) {
                List<String> decodedSegs = splitAndDecodeSafePath(uri.getRawPath());
                if (decodedSegs != null && decodedSegs.size() >= 5
                        && decodedSegs.get(0).equalsIgnoreCase(repoRef.owner())
                        && decodedSegs.get(1).equalsIgnoreCase(repoRef.repo())
                        && "blob".equals(decodedSegs.get(2))
                        && uri.getPath().endsWith("/" + decodeSegmentSafe(safeEncodedPath))) {
                    StringBuilder rebuilt = new StringBuilder("https://").append(GITHUB_WEB_HOST);
                    for (String seg : decodedSegs) {
                        rebuilt.append('/').append(encodeSegment(seg));
                    }
                    return rebuilt.toString();
                }
            }
        }
        return "https://" + GITHUB_WEB_HOST + "/" + encodeSegment(repoRef.owner())
                + "/" + encodeSegment(repoRef.repo()) + "/blob/" + encodedRef + "/" + safeEncodedPath;
    }

    /**
     * Validates and percent-encodes every slash-separated segment of {@code rawPath}, rejecting
     * {@code .}, {@code ..}, backslashes, or control characters.
     */
    static Optional<String> encodeSafePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return Optional.empty();
        }
        if (rawPath.indexOf('\\') >= 0) {
            return Optional.empty();
        }
        String[] parts = rawPath.split("/");
        StringBuilder sb = new StringBuilder();
        for (String rawSeg : parts) {
            if (rawSeg.isEmpty()) {
                continue;
            }
            String decoded = decodeSegmentSafe(rawSeg);
            if (!isSafePathSegment(decoded)) {
                return Optional.empty();
            }
            if (sb.length() > 0) {
                sb.append('/');
            }
            sb.append(encodeSegment(decoded));
        }
        return sb.length() == 0 ? Optional.empty() : Optional.of(sb.toString());
    }

    private static List<String> splitAndDecodeSafePath(String rawPath) {
        List<String> out = new ArrayList<>();
        if (rawPath == null || rawPath.isBlank()) {
            return out;
        }
        if (rawPath.indexOf('\\') >= 0) {
            return null;
        }
        for (String rawSeg : rawPath.split("/")) {
            if (rawSeg.isEmpty()) {
                continue;
            }
            String decoded = decodeSegmentSafe(rawSeg);
            if (!isSafePathSegment(decoded)) {
                return null;
            }
            out.add(decoded);
        }
        return out;
    }

    private static boolean isSafePathSegment(String seg) {
        if (seg == null || seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
            return false;
        }
        if (seg.indexOf('/') >= 0 || seg.indexOf('\\') >= 0) {
            return false;
        }
        for (int i = 0; i < seg.length(); i++) {
            char c = seg.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                return false;
            }
        }
        return true;
    }

    private static String encodeSegment(String segment) {
        return URLEncoder.encode(segment == null ? "" : segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String decodeSegmentSafe(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        try {
            return URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return raw;
        }
    }

    private static String wikiSlugTitle(String url) {
        Optional<GitHubRepoRef> ref = parseGitHubUrl(url);
        if (ref.isEmpty() || !ref.get().isWiki() || ref.get().subPath().isEmpty()) {
            return "";
        }
        String sub = ref.get().subPath();
        int slash = sub.lastIndexOf('/');
        String leaf = slash >= 0 ? sub.substring(slash + 1) : sub;
        if (leaf.endsWith(".md")) {
            leaf = leaf.substring(0, leaf.length() - 3);
        }
        return leaf.replace('-', ' ').replace('_', ' ').trim();
    }

    private static boolean hasSpecificObjectOrTopic(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (PassageSelector.hasSpecificObject(descriptor)) {
            return true;
        }
        String q = request.sanitizedQuery().trim();
        return q.contains(" ") || PassageSelector.containsCjk(q);
    }

    private static String resolveModId(ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor == null) {
            return "";
        }
        return firstNonBlank(descriptor.modId(), descriptor.namespace()).toLowerCase(Locale.ROOT);
    }

    private static String joinFrom(List<String> segments, int startIdx) {
        StringBuilder sb = new StringBuilder();
        for (int i = startIdx; i < segments.size(); i++) {
            if (sb.length() > 0) {
                sb.append('/');
            }
            sb.append(segments.get(i));
        }
        return sb.toString();
    }

    private static String stripGitSuffix(String repo) {
        return repo.endsWith(".git") ? repo.substring(0, repo.length() - 4) : repo;
    }

    private static boolean isSafeRepoSegment(String seg) {
        return seg != null && !seg.isBlank()
                && !".".equals(seg) && !"..".equals(seg)
                && !seg.contains("..")
                && seg.matches("[A-Za-z0-9._-]+");
    }

    private static String getStringField(JsonObject obj, String key) {
        if (obj == null) {
            return "";
        }
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return "";
        }
        try {
            return el.getAsString().trim();
        } catch (IllegalStateException | ClassCastException | UnsupportedOperationException ex) {
            return "";
        }
    }

    private static URI tryCreateUri(String raw) {
        try {
            return URI.create(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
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

    private static boolean isHardAbortStatus(FetchOutcome.Status status) {
        return status == FetchOutcome.Status.CANCELLED
                || status == FetchOutcome.Status.TIMEOUT
                || status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED;
    }

    private static final class CacheTracker {
        private int hits;
        private int networkCalls;

        void recordHit() {
            hits++;
        }

        void recordNetwork() {
            networkCalls++;
        }

        boolean allFromCache() {
            return hits > 0 && networkCalls == 0;
        }
    }

    private static final class FailureTracker {
        FetchOutcome.Status status;
        String detail = "";

        void record(FetchOutcome.Status candidate, String candidateDetail) {
            if (candidate == null || candidate == FetchOutcome.Status.OK) {
                return;
            }
            if (this.status == null || priority(candidate) > priority(this.status)) {
                this.status = candidate;
                this.detail = candidateDetail == null ? "" : candidateDetail;
            }
        }

        boolean isHardAbort() {
            return status == FetchOutcome.Status.CANCELLED
                    || status == FetchOutcome.Status.TIMEOUT
                    || status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED;
        }

        boolean isTerminalStop() {
            return isHardAbort()
                    || status == FetchOutcome.Status.RATE_LIMITED
                    || status == FetchOutcome.Status.OFFLINE_OR_IO
                    || status == FetchOutcome.Status.BLOCKED_BOT_CHALLENGE
                    || status == FetchOutcome.Status.BLOCKED_ROBOTS
                    || status == FetchOutcome.Status.BLOCKED_POLICY;
        }

        private static int priority(FetchOutcome.Status s) {
            return switch (s) {
                case CANCELLED -> 100;
                case REQUEST_BUDGET_EXCEEDED -> 95;
                case TIMEOUT -> 90;
                case BLOCKED_BOT_CHALLENGE -> 80;
                case BLOCKED_ROBOTS -> 75;
                case BLOCKED_POLICY -> 70;
                case RATE_LIMITED -> 65;
                case OFFLINE_OR_IO -> 60;
                case BODY_TOO_LARGE, BAD_CONTENT_TYPE, REDIRECT_LIMIT, HTTP_ERROR -> 40;
                case NOT_FOUND -> 10;
                case OK -> 0;
            };
        }
    }
}
