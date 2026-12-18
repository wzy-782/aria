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
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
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
 * <p>Uses documented public endpoints ({@code api.github.com/repos/{o}/{r}/readme},
 * {@code api.github.com/repos/{o}/{r}/contents/docs}, {@code raw.githubusercontent.com}, and
 * GitHub wiki pages), caches strictly clean extracted text for 48h, and selects high-signal
 * {@code <= 800}-char passages.
 */
public final class GitHubSourceAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(GitHubSourceAdapter.class);

    private static final String CACHE_SOURCE = "github";
    private static final String GITHUB_API_HOST = "api.github.com";
    private static final String GITHUB_WEB_HOST = "github.com";
    private static final String GITHUB_RAW_HOST = "raw.githubusercontent.com";
    private static final String ACCEPT_GITHUB_JSON = "application/vnd.github+json";
    private static final String ACCEPT_GITHUB_RAW = "application/vnd.github.raw+json";
    private static final String ACCEPT_HTML = "text/html, application/xhtml+xml, text/plain;q=0.8";
    private static final String ACCEPT_TEXT = "text/plain, text/markdown, text/x-markdown;q=0.9";

    private static final Set<String> GUIDE_FILENAME_BONUS_TERMS = Set.of(
            "guide", "usage", "manual", "getting", "started", "mechanics", "machine", "machines",
            "faq", "overview", "tutorial", "basics", "blocks", "items", "features", "config");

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

    public GitHubSourceAdapter(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Parses a GitHub or {@code raw.githubusercontent.com} URL into structured repository fields.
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
        List<String> segments = splitPath(uri.getPath());
        if (GITHUB_RAW_HOST.equals(host)) {
            if (segments.size() >= 4 && "wiki".equalsIgnoreCase(segments.get(0))) {
                String owner = segments.get(1);
                String repo = stripGitSuffix(segments.get(2));
                String subPath = joinFrom(segments, 3);
                return Optional.of(new GitHubRepoRef(owner, repo, "", subPath, false, true, false));
            }
            if (segments.size() >= 4) {
                String owner = segments.get(0);
                String repo = stripGitSuffix(segments.get(1));
                String ref = segments.get(2);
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
        Set<String> seenUrls = new LinkedHashSet<>();
        FailureTracker failure = new FailureTracker();
        CacheTracker cacheTracker = new CacheTracker();

        // Case 1: Direct blob/raw file URL
        if (repoRef.isBlob() && !repoRef.ref().isEmpty() && !repoRef.subPath().isEmpty()) {
            String rawUrl = "https://" + GITHUB_RAW_HOST + "/" + repoRef.owner() + "/" + repoRef.repo()
                    + "/" + repoRef.ref() + "/" + repoRef.subPath();
            String htmlUrl = "https://" + GITHUB_WEB_HOST + "/" + repoRef.owner() + "/" + repoRef.repo()
                    + "/blob/" + repoRef.ref() + "/" + repoRef.subPath();
            fetchMarkdownFile(
                    rawUrl, htmlUrl, repoRef, request, modId, modName, modVer, mcVer,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
            if (!collected.isEmpty() || failure.isTerminalStop()) {
                return buildOutcome(collected, failure, cacheTracker);
            }
        }

        // Case 2: GitHub Wiki URL
        if (repoRef.isWiki() && collected.size() < cap && !isTimedOut(deadlineEpochMs)
                && !isCancelled(cancellationToken)) {
            fetchGitHubWiki(
                    repoRef, request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
            if (collected.size() >= cap || failure.isTerminalStop()) {
                return buildOutcome(collected, failure, cacheTracker);
            }
        }

        boolean prioritizeDocs = request.operationKind() == OperationKind.RETRIEVE_PUBLIC_GUIDE
                || hasSpecificObjectOrTopic(request, descriptor)
                || (!repoRef.subPath().isEmpty() && !repoRef.isBlob() && !repoRef.isWiki());

        // Case 3a: Prioritize docs/ directory for guides and specific object queries
        if (prioritizeDocs && collected.size() < cap && !isTimedOut(deadlineEpochMs)
                && !isCancelled(cancellationToken)) {
            String docsPath = (!repoRef.subPath().isEmpty() && !repoRef.isBlob() && !repoRef.isWiki())
                    ? repoRef.subPath()
                    : "docs";
            fetchDocsDirectory(
                    repoRef, docsPath, request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
            if (collected.size() >= cap || failure.isTerminalStop()) {
                return buildOutcome(collected, failure, cacheTracker);
            }
        }

        // Case 3b: Repository README via documented GitHub REST endpoint
        if (collected.size() < cap && !isTimedOut(deadlineEpochMs) && !isCancelled(cancellationToken)) {
            fetchReadme(
                    repoRef, request, modId, modName, modVer, mcVer,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
        }

        // Case 3c: If README wasn't enough and we haven't checked docs/ yet, check docs/
        if (!prioritizeDocs && collected.size() < cap && !failure.isTerminalStop()
                && !isTimedOut(deadlineEpochMs) && !isCancelled(cancellationToken)) {
            fetchDocsDirectory(
                    repoRef, "docs", request, modId, modName, modVer, mcVer, cap,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
        }

        return buildOutcome(collected, failure, cacheTracker);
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
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        String apiUrl = "https://" + GITHUB_API_HOST + "/repos/" + repoRef.owner() + "/" + repoRef.repo() + "/readme";
        String canonicalDefault = "https://" + GITHUB_WEB_HOST + "/" + repoRef.owner() + "/" + repoRef.repo();

        Optional<CachedPage> cached = getCachedPage(apiUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addEvidenceFromPage(cached.get(), request, collected, seenUrls);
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

        String title = extracted.title().isEmpty()
                ? (repoRef.ownerRepo() + " README")
                : extracted.title();
        CachedPage page = new CachedPage(
                "GitHub (" + repoRef.ownerRepo() + ")",
                decoded.canonicalUrl,
                title,
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        putCachedPage(apiUrl, modVer, mcVer, page);
        addEvidenceFromPage(page, request, collected, seenUrls);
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
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        String cleanPath = docsSubPath.replaceAll("^/+|/+$", "");
        String contentsUrl = "https://" + GITHUB_API_HOST + "/repos/" + repoRef.owner() + "/" + repoRef.repo()
                + "/contents/" + cleanPath;
        if (!repoRef.ref().isEmpty()) {
            contentsUrl += "?ref=" + repoRef.ref();
        }

        cacheTracker.recordNetwork();
        FetchOutcome listOutcome = fetchClient.get(contentsUrl, ACCEPT_GITHUB_JSON, deadlineEpochMs, cancellationToken);
        if (!listOutcome.isOk()) {
            if (listOutcome.status() != FetchOutcome.Status.NOT_FOUND) {
                failure.record(listOutcome.status(), listOutcome.detail());
            }
            return;
        }

        List<DocsFileCandidate> candidates = parseAndRankDocsFiles(
                listOutcome.bodyText(), repoRef, request);
        int fetchedCount = 0;
        for (DocsFileCandidate cand : candidates) {
            if (collected.size() >= cap || fetchedCount >= 2 || isTimedOut(deadlineEpochMs)
                    || isCancelled(cancellationToken) || failure.isTerminalStop()) {
                break;
            }
            fetchedCount++;
            fetchMarkdownFile(
                    cand.rawUrl, cand.htmlUrl, repoRef, request, modId, modName, modVer, mcVer,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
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
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        String wikiBase = "https://" + GITHUB_WEB_HOST + "/" + repoRef.owner() + "/" + repoRef.repo() + "/wiki";
        String targetUrl = repoRef.subPath().isEmpty() ? wikiBase : (wikiBase + "/" + repoRef.subPath());

        // Check raw wiki markdown first if a specific wiki page name was given
        if (!repoRef.subPath().isEmpty() && !repoRef.subPath().endsWith(".md")) {
            String rawWikiUrl = "https://" + GITHUB_RAW_HOST + "/wiki/" + repoRef.owner() + "/"
                    + repoRef.repo() + "/" + repoRef.subPath() + ".md";
            fetchMarkdownFile(
                    rawWikiUrl, targetUrl, repoRef, request, modId, modName, modVer, mcVer,
                    deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
            if (!collected.isEmpty() || failure.isTerminalStop()) {
                return;
            }
        }

        Optional<CachedPage> cached = getCachedPage(targetUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addEvidenceFromPage(cached.get(), request, collected, seenUrls);
            return;
        }

        cacheTracker.recordNetwork();
        FetchOutcome outcome = fetchClient.get(targetUrl, ACCEPT_HTML, deadlineEpochMs, cancellationToken);
        if (!outcome.isOk()) {
            if (outcome.status() != FetchOutcome.Status.NOT_FOUND) {
                failure.record(outcome.status(), outcome.detail());
            }
            return;
        }

        URI baseUri = outcome.finalUri() != null ? outcome.finalUri() : tryCreateUri(targetUrl);
        ExtractedDocument extracted = outcome.contentType().contains("html")
                ? TextAndHtmlExtractor.extractHtml(outcome.bodyText(), baseUri, modName, modId)
                : TextAndHtmlExtractor.extractMarkdown(outcome.bodyText(), baseUri, modName, modId);

        String canonicalUrl = extracted.canonicalUrl().isEmpty() ? targetUrl : extracted.canonicalUrl();
        CachedPage landingPage = null;
        if (!extracted.text().isBlank()) {
            landingPage = new CachedPage(
                    "GitHub Wiki (" + repoRef.ownerRepo() + ")",
                    canonicalUrl,
                    extracted.title().isEmpty() ? (repoRef.ownerRepo() + " Wiki") : extracted.title(),
                    modId,
                    extracted.versionHints().modVersion(),
                    extracted.versionHints().minecraftVersion(),
                    extracted.text(),
                    clock.millis());
            putCachedPage(targetUrl, modVer, mcVer, landingPage);
        }

        // If on wiki root, follow at most 1 strongly matching /wiki/<Page> link within budget
        if (repoRef.subPath().isEmpty() && !extracted.sameSiteLinks().isEmpty()
                && remainingMs(deadlineEpochMs) > 600L && !isCancelled(cancellationToken)) {
            String wikiPrefix = wikiBase.toLowerCase(Locale.ROOT) + "/";
            ExtractedLink bestWikiLink = pickBestWikiLink(extracted.sameSiteLinks(), wikiPrefix, request);
            if (bestWikiLink != null) {
                fetchWikiSubpage(
                        bestWikiLink.url(), repoRef, request, modId, modName, modVer, mcVer,
                        deadlineEpochMs, cancellationToken, collected, seenUrls, failure, cacheTracker);
            }
        }

        if (landingPage != null && collected.size() < cap) {
            addEvidenceFromPage(landingPage, request, collected, seenUrls);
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
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        Optional<CachedPage> cached = getCachedPage(subpageUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addEvidenceFromPage(cached.get(), request, collected, seenUrls);
            return;
        }
        cacheTracker.recordNetwork();
        FetchOutcome sub = fetchClient.get(subpageUrl, ACCEPT_HTML, deadlineEpochMs, cancellationToken);
        if (!sub.isOk()) {
            failure.record(sub.status(), sub.detail());
            return;
        }
        URI baseUri = sub.finalUri() != null ? sub.finalUri() : tryCreateUri(subpageUrl);
        ExtractedDocument extracted = sub.contentType().contains("html")
                ? TextAndHtmlExtractor.extractHtml(sub.bodyText(), baseUri, modName, modId)
                : TextAndHtmlExtractor.extractMarkdown(sub.bodyText(), baseUri, modName, modId);
        if (extracted.text().isBlank()) {
            return;
        }
        String canonicalUrl = extracted.canonicalUrl().isEmpty() ? subpageUrl : extracted.canonicalUrl();
        CachedPage page = new CachedPage(
                "GitHub Wiki (" + repoRef.ownerRepo() + ")",
                canonicalUrl,
                extracted.title().isEmpty() ? (repoRef.ownerRepo() + " Wiki") : extracted.title(),
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        putCachedPage(subpageUrl, modVer, mcVer, page);
        addEvidenceFromPage(page, request, collected, seenUrls);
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
            Set<String> seenUrls,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        Optional<CachedPage> cached = getCachedPage(rawUrl, modVer, mcVer);
        if (cached.isPresent()) {
            cacheTracker.recordHit();
            addEvidenceFromPage(cached.get(), request, collected, seenUrls);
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

        String title = extracted.title().isEmpty() ? repoRef.ownerRepo() : extracted.title();
        CachedPage page = new CachedPage(
                "GitHub (" + repoRef.ownerRepo() + ")",
                displayUrl,
                title,
                modId,
                extracted.versionHints().modVersion(),
                extracted.versionHints().minecraftVersion(),
                extracted.text(),
                clock.millis());
        putCachedPage(rawUrl, modVer, mcVer, page);
        addEvidenceFromPage(page, request, collected, seenUrls);
    }

    private record DocsFileCandidate(String path, String rawUrl, String htmlUrl, double score) {}

    private List<DocsFileCandidate> parseAndRankDocsFiles(
            String jsonBody, GitHubRepoRef repoRef, RetrievalRequest request) {
        List<DocsFileCandidate> out = new ArrayList<>();
        if (jsonBody == null || jsonBody.isBlank()) {
            return out;
        }
        JsonArray entries;
        try {
            JsonElement parsed = JsonParser.parseString(jsonBody);
            if (!parsed.isJsonArray()) {
                return out;
            }
            entries = parsed.getAsJsonArray();
        } catch (JsonSyntaxException ex) {
            LOGGER.debug("Ignoring malformed GitHub contents JSON: {}", ex.getMessage());
            return out;
        }

        Set<String> queryTokens = PassageSelector.extractQueryTokens(
                request.sanitizedQuery(), request.lookupDescriptorOrNull());

        for (JsonElement el : entries) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject item = el.getAsJsonObject();
            String type = getStringField(item, "type");
            if (!"file".equalsIgnoreCase(type)) {
                continue;
            }
            String name = getStringField(item, "name");
            String lowerName = name.toLowerCase(Locale.ROOT);
            if (!lowerName.endsWith(".md") && !lowerName.endsWith(".txt")) {
                continue;
            }
            String path = getStringField(item, "path");
            String downloadUrl = getStringField(item, "download_url");
            String htmlUrl = getStringField(item, "html_url");

            if (downloadUrl.isEmpty() || !downloadUrl.startsWith("https://")) {
                String ref = repoRef.ref().isEmpty() ? "HEAD" : repoRef.ref();
                downloadUrl = "https://" + GITHUB_RAW_HOST + "/" + repoRef.owner() + "/" + repoRef.repo()
                        + "/" + ref + "/" + path;
            }
            if (htmlUrl.isEmpty() || !htmlUrl.startsWith("https://")) {
                String ref = repoRef.ref().isEmpty() ? "HEAD" : repoRef.ref();
                htmlUrl = "https://" + GITHUB_WEB_HOST + "/" + repoRef.owner() + "/" + repoRef.repo()
                        + "/blob/" + ref + "/" + path;
            }

            double score = scoreDocsFilename(name, path, queryTokens, request);
            out.add(new DocsFileCandidate(path, downloadUrl, htmlUrl, score));
        }

        out.sort(Comparator.comparingDouble(DocsFileCandidate::score).reversed()
                .thenComparing(DocsFileCandidate::path));
        return out;
    }

    private static double scoreDocsFilename(
            String name, String path, Set<String> queryTokens, RetrievalRequest request) {
        String normalized = (name + " " + path).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\u4e00-\\u9fff]+", " ").trim();
        Set<String> nameTokens = PassageSelector.tokenize(normalized);

        double score = 0.0;
        for (String qt : queryTokens) {
            if (nameTokens.contains(qt) || normalized.contains(qt)) {
                score += 4.5;
            }
        }
        for (String bonus : GUIDE_FILENAME_BONUS_TERMS) {
            if (nameTokens.contains(bonus)) {
                score += 0.8;
            }
        }
        String lowName = name.toLowerCase(Locale.ROOT);
        if (lowName.contains("changelog") || lowName.contains("license") || lowName.contains("contributing")
                || lowName.contains("code_of_conduct") || lowName.contains("security")) {
            score -= 5.0;
        }
        if (request.lookupDescriptorOrNull() != null && !request.lookupDescriptorOrNull().registryId().isBlank()) {
            String reg = request.lookupDescriptorOrNull().registryId();
            int colon = reg.indexOf(':');
            String itemPath = (colon >= 0 ? reg.substring(colon + 1) : reg).replace('_', ' ');
            if (itemPath.length() >= 3 && normalized.contains(itemPath)) {
                score += 10.0;
            }
        }
        return score;
    }

    private static ExtractedLink pickBestWikiLink(
            List<ExtractedLink> links, String wikiPrefix, RetrievalRequest request) {
        Set<String> queryTokens = PassageSelector.extractQueryTokens(
                request.sanitizedQuery(), request.lookupDescriptorOrNull());
        ExtractedLink best = null;
        double bestScore = 2.5;
        for (ExtractedLink link : links) {
            String lowUrl = link.url().toLowerCase(Locale.ROOT);
            if (!lowUrl.startsWith(wikiPrefix) || lowUrl.contains("/_history") || lowUrl.contains("/_edit")) {
                continue;
            }
            String slugPart = lowUrl.substring(wikiPrefix.length()).replace('-', ' ').replace('_', ' ');
            String combined = (link.anchorText() + " " + slugPart).toLowerCase(Locale.ROOT);
            double score = 0.0;
            for (String token : queryTokens) {
                if (combined.contains(token)) {
                    score += 3.5;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = link;
            }
        }
        return best;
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
                if (el.isJsonObject()) {
                    JsonObject obj = el.getAsJsonObject();
                    if (obj.has("content") && obj.get("content").isJsonPrimitive()) {
                        String rawContent = obj.get("content").getAsString();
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
            } catch (JsonSyntaxException ignored) {
                // Not JSON — fall through and treat as raw Markdown
            }
        }
        return new DecodedReadme(body, defaultCanonicalUrl);
    }

    private void addEvidenceFromPage(
            CachedPage page,
            RetrievalRequest request,
            List<ExternalDocumentEvidence> collected,
            Set<String> seenUrls) {
        if (page == null || page.extractedText().isBlank()) {
            return;
        }
        String normUrl = page.canonicalUrl().toLowerCase(Locale.ROOT);
        if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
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
        boolean mismatch = SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                page.pageModVersion(), page.pageMcVersion(), request);
        collected.add(new ExternalDocumentEvidence(
                buildDocId("github", page.canonicalUrl()),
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

    private AdapterOutcome buildOutcome(
            List<ExternalDocumentEvidence> collected,
            FailureTracker failure,
            CacheTracker cacheTracker) {
        boolean allFromCache = !collected.isEmpty() && cacheTracker.allFromCache();
        return new AdapterOutcome(collected, failure.status, failure.detail, allFromCache);
    }

    private static boolean hasSpecificObjectOrTopic(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor != null && (!descriptor.registryId().isBlank() || !descriptor.displayName().isBlank())) {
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

    private static String buildDocId(String prefix, String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((url == null ? "" : url).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(prefix.length() + 14);
            hex.append("ext-").append(prefix).append('-');
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (Exception ex) {
            return "ext-" + prefix + "-" + Integer.toHexString(Objects.hashCode(url));
        }
    }

    private static List<String> splitPath(String path) {
        List<String> out = new ArrayList<>();
        if (path == null || path.isBlank()) {
            return out;
        }
        for (String seg : path.split("/")) {
            if (!seg.isEmpty()) {
                out.add(seg);
            }
        }
        return out;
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
        return seg != null && !seg.isBlank() && !seg.contains("..") && seg.matches("[A-Za-z0-9._-]+");
    }

    private static String getStringField(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        JsonElement el = obj.get(key);
        return el.isJsonPrimitive() ? el.getAsString().trim() : "";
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

        boolean isTerminalStop() {
            return status == FetchOutcome.Status.CANCELLED
                    || status == FetchOutcome.Status.TIMEOUT
                    || status == FetchOutcome.Status.RATE_LIMITED
                    || status == FetchOutcome.Status.OFFLINE_OR_IO
                    || status == FetchOutcome.Status.BLOCKED_BOT_CHALLENGE
                    || status == FetchOutcome.Status.BLOCKED_ROBOTS
                    || status == FetchOutcome.Status.BLOCKED_POLICY;
        }

        private static int priority(FetchOutcome.Status s) {
            return switch (s) {
                case CANCELLED -> 100;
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
