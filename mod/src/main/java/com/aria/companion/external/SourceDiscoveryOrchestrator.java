package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedModIdentity;
import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.GitHubSourceAdapter.GitHubRepoRef;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generic site-type orchestrator implementing {@link ExternalDocumentRetriever} for all three
 * external retrieval operations ({@link OperationKind#LOOKUP_MOD_DOCUMENTATION},
 * {@link OperationKind#SEARCH_GAMEPLAY_KNOWLEDGE}, and {@link OperationKind#RETRIEVE_PUBLIC_GUIDE})
 * with zero per-mod hardcoding.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Checks query-level disk cache first ({@code fromCache == true}, zero network requests).</li>
 *   <li>Routes vanilla Minecraft queries to {@code zh.minecraft.wiki} / {@code minecraft.wiki} and
 *       modded queries to declared URLs + Modrinth-confirmed official links only.</li>
 *   <li>NEVER returns Modrinth {@code body} or {@code description} as a document.</li>
 *   <li>Enforces deadline budgets and cooperative {@link CancellationToken} checks before and
 *       between every step, maps failures honestly, and caches negative results only on genuine
 *       {@link RetrievalStatus#NO_RESULTS}.</li>
 * </ul>
 */
public final class SourceDiscoveryOrchestrator implements ExternalDocumentRetriever {

    private static final Pattern NUMERIC_VERSION_PATTERN =
            Pattern.compile("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?");
    private static final Pattern MC_PREFIX_PATTERN =
            Pattern.compile("^1\\.\\d{1,2}(?:\\.\\d{1,2})?$");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;
    private final ModrinthIdentityResolver modrinthResolver;
    private final GitHubSourceAdapter githubAdapter;
    private final MediaWikiSourceAdapter mediaWikiAdapter;
    private final GenericHtmlDocAdapter genericHtmlAdapter;

    public SourceDiscoveryOrchestrator(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.modrinthResolver = new ModrinthIdentityResolver(this.fetchClient, this.cacheStore, this.clock);
        this.githubAdapter = new GitHubSourceAdapter(this.fetchClient, this.cacheStore, this.clock);
        this.mediaWikiAdapter = new MediaWikiSourceAdapter(this.fetchClient, this.cacheStore, this.clock);
        this.genericHtmlAdapter = new GenericHtmlDocAdapter(this.fetchClient, this.cacheStore, this.clock);
    }

    @Override
    public RetrievalResponse retrieve(
            RetrievalRequest request,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
        }
        if (request == null) {
            return new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "null_request", false);
        }

        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        if (request.sanitizedQuery().isBlank() && !hasDescriptorSubject(descriptor)) {
            return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), "empty_query", false);
        }

        boolean vanilla = isVanillaRequest(request, descriptor);
        String effectiveModId = resolveEffectiveModId(descriptor, vanilla);
        String modVer = firstNonBlank(descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint());
        String mcVer = firstNonBlank(descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint());

        String cacheSource = vanilla ? "query:vanilla" : ("query:mod:" + (effectiveModId.isEmpty() ? "unknown" : effectiveModId));
        String queryKey = buildQueryCacheKey(request, descriptor, effectiveModId);

        // 1. Check query-level disk cache FIRST (0 network requests on hit!)
        if (cacheStore != null) {
            Optional<List<CachedPage>> cachedQuery = cacheStore.getQueryResult(cacheSource, queryKey, modVer, mcVer);
            if (cachedQuery.isPresent()) {
                List<ExternalDocumentEvidence> cachedDocs = toEvidenceFromQueryCache(
                        cachedQuery.get(), request);
                if (!cachedDocs.isEmpty()) {
                    return RetrievalResponse.ok(cachedDocs, true);
                }
            }
            Optional<String> negReason = cacheStore.getNegativeReason(cacheSource, queryKey, modVer, mcVer);
            if (negReason.isPresent()) {
                return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), negReason.get(), true);
            }
        }

        if (isCancelled(cancellationToken)) {
            return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
        }
        if (isTimedOut(deadlineEpochMs)) {
            return new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "timeout", false);
        }

        List<ExternalDocumentEvidence> collected = new ArrayList<>();
        Set<String> seenCanonicalUrls = new LinkedHashSet<>();
        FailureRecorder failures = new FailureRecorder();
        boolean allFromCache = false;

        if (vanilla) {
            allFromCache = executeVanillaRetrieval(
                    request, descriptor, deadlineEpochMs, cancellationToken,
                    collected, seenCanonicalUrls, failures);
        } else {
            allFromCache = executeModdedRetrieval(
                    request, descriptor, modVer, mcVer, deadlineEpochMs, cancellationToken,
                    collected, seenCanonicalUrls, failures);
        }

        // Always honor cooperative cancellation promptly
        if (isCancelled(cancellationToken) || failures.status == FetchOutcome.Status.CANCELLED) {
            return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
        }

        // If we collected at least 1 valid document (even if deadline ran out before filling all slots), return OK!
        if (!collected.isEmpty()) {
            List<ExternalDocumentEvidence> bounded = enforceBounds(collected, request.maxDocuments());
            if (!bounded.isEmpty()) {
                cacheQueryResults(cacheSource, queryKey, modVer, mcVer, bounded);
                return RetrievalResponse.ok(bounded, allFromCache);
            }
        }

        // Zero documents collected: map failures honestly (never cache non-NO_RESULTS errors!)
        if (failures.status != null && failures.status != FetchOutcome.Status.NOT_FOUND) {
            return mapFailureToResponse(failures.status, failures.detail);
        }
        if (isTimedOut(deadlineEpochMs)) {
            return new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "timeout", false);
        }

        // Genuine zero matches -> short negative cache (15m)
        if (cacheStore != null) {
            cacheStore.putNegative(
                    cacheSource,
                    queryKey,
                    modVer,
                    mcVer,
                    "no_results",
                    ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS);
        }
        return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), "no_results", false);
    }

    private boolean executeVanillaRetrieval(
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            Set<String> seenCanonicalUrls,
            FailureRecorder failures) {
        MediaWikiSourceAdapter.AdapterOutcome outcome = mediaWikiAdapter.retrieveVanilla(
                request, request.maxDocuments(), deadlineEpochMs, cancellationToken);
        if (!outcome.documents().isEmpty()) {
            appendUniqueDocs(outcome.documents(), request.maxDocuments(), collected, seenCanonicalUrls);
            return outcome.allFromCache();
        }

        // Strictly robots-compliant fallback: when /api.php is disallowed by robots.txt
        // (e.g., minecraft.wiki's `Disallow: /*api.php`), NEVER bypass /api.php; fall back cleanly
        // via GenericHtmlDocAdapter to canonical /w/<Encoded_Title> HTML pages still governed by robots.txt.
        if (outcome.failureStatus() == FetchOutcome.Status.BLOCKED_ROBOTS
                && !isCancelled(cancellationToken)
                && !isTimedOut(deadlineEpochMs)) {
            List<String> fallbackUrls = MediaWikiSourceAdapter.buildVanillaHtmlFallbackUrls(request, descriptor);
            if (!fallbackUrls.isEmpty()) {
                FailureRecorder fallbackFailures = new FailureRecorder();
                boolean anyDocs = false;
                boolean allFromCache = true;
                int maxDocs = request.maxDocuments();

                for (String fallbackUrl : fallbackUrls) {
                    if (collected.size() >= maxDocs || isCancelled(cancellationToken) || isTimedOut(deadlineEpochMs)) {
                        break;
                    }
                    GenericHtmlDocAdapter.AdapterOutcome htmlOutcome = genericHtmlAdapter.retrieve(
                            fallbackUrl, request, maxDocs - collected.size(), deadlineEpochMs, cancellationToken);
                    if (!htmlOutcome.documents().isEmpty()) {
                        appendUniqueDocs(htmlOutcome.documents(), maxDocs, collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && htmlOutcome.allFromCache();
                        break;
                    }
                    if (htmlOutcome.failureStatus() == FetchOutcome.Status.CANCELLED) {
                        failures.record(FetchOutcome.Status.CANCELLED, "cancelled");
                        return false;
                    }
                    fallbackFailures.record(htmlOutcome.failureStatus(), htmlOutcome.failureDetail());
                }

                if (anyDocs) {
                    return allFromCache;
                }
                if (fallbackFailures.status != null && fallbackFailures.status != FetchOutcome.Status.NOT_FOUND) {
                    failures.record(fallbackFailures.status, fallbackFailures.detail);
                }
                return false;
            }
        }

        failures.record(outcome.failureStatus(), outcome.failureDetail());
        return false;
    }

    private boolean executeModdedRetrieval(
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor,
            String modVer,
            String mcVer,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<ExternalDocumentEvidence> collected,
            Set<String> seenCanonicalUrls,
            FailureRecorder failures) {
        if (descriptor == null) {
            return false;
        }

        List<CandidateSource> candidates = new ArrayList<>();
        // 1. Add declared URLs from the installed mod's own metadata, strictly excluding modrinth.com
        //    so Modrinth HTML pages (containing body/description) are NEVER fetched as documents!
        if (descriptor.declaredUrls() != null) {
            for (String url : descriptor.declaredUrls()) {
                if (url != null && !url.isBlank() && !ModrinthIdentityResolver.isModrinthHost(url)) {
                    candidates.add(classifyCandidate(url.trim(), false, false));
                }
            }
        }

        // 2. Resolve Modrinth metadata ONLY to discover confirmed official wiki/source links
        //    (NEVER returns Modrinth body/description as a document!)
        boolean canQueryModrinth = (!descriptor.modId().isBlank() && !"minecraft".equals(descriptor.modId()))
                || (!descriptor.namespace().isBlank() && !"minecraft".equals(descriptor.namespace()))
                || !descriptor.modName().isBlank();
        if (canQueryModrinth && !isCancelled(cancellationToken) && !isTimedOut(deadlineEpochMs)) {
            ModrinthIdentityResolver.ResolutionOutcome modrinth = modrinthResolver.resolve(
                    descriptor, modVer, mcVer, deadlineEpochMs, cancellationToken);
            if (modrinth.failureStatus() == FetchOutcome.Status.CANCELLED) {
                failures.record(FetchOutcome.Status.CANCELLED, "cancelled");
                return false;
            }
            if (modrinth.confirmed()) {
                CachedModIdentity id = modrinth.identity();
                if (!id.wikiUrl().isBlank() && !ModrinthIdentityResolver.isModrinthHost(id.wikiUrl())) {
                    candidates.add(classifyCandidate(id.wikiUrl(), true, true));
                }
                if (!id.sourceUrl().isBlank() && !ModrinthIdentityResolver.isModrinthHost(id.sourceUrl())) {
                    candidates.add(classifyCandidate(id.sourceUrl(), true, false));
                }
                // Only use issuesUrl if it points to a GitHub repo and we don't already have sourceUrl
                if (id.sourceUrl().isBlank() && !id.issuesUrl().isBlank()
                        && !ModrinthIdentityResolver.isModrinthHost(id.issuesUrl())
                        && GitHubSourceAdapter.parseGitHubUrl(id.issuesUrl()).isPresent()) {
                    candidates.add(classifyCandidate(id.issuesUrl(), true, false));
                }
            } else if (modrinth.failureStatus() != null) {
                failures.record(modrinth.failureStatus(), modrinth.failureDetail());
            }
        }

        List<CandidateSource> ordered = deduplicateAndPrioritize(candidates, request.operationKind());
        if (ordered.isEmpty()) {
            return false;
        }

        boolean anyDocs = false;
        boolean allFromCache = true;
        int maxDocs = request.maxDocuments();

        for (CandidateSource candidate : ordered) {
            if (collected.size() >= maxDocs) {
                break;
            }
            if (isCancelled(cancellationToken)) {
                failures.record(FetchOutcome.Status.CANCELLED, "cancelled");
                return false;
            }
            if (isTimedOut(deadlineEpochMs)) {
                if (collected.isEmpty()) {
                    failures.record(FetchOutcome.Status.TIMEOUT, "timeout");
                }
                break;
            }

            int remainingSlots = maxDocs - collected.size();
            switch (candidate.kind()) {
                case GITHUB -> {
                    GitHubSourceAdapter.AdapterOutcome outcome = githubAdapter.retrieve(
                            candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                    if (!outcome.documents().isEmpty()) {
                        appendUniqueDocs(outcome.documents(), maxDocs, collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && outcome.allFromCache();
                    } else {
                        failures.record(outcome.failureStatus(), outcome.failureDetail());
                    }
                }
                case MEDIAWIKI_OR_WIKI -> {
                    MediaWikiSourceAdapter.AdapterOutcome wikiOutcome = mediaWikiAdapter.retrieveFromSite(
                            candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                    if (!wikiOutcome.documents().isEmpty()) {
                        appendUniqueDocs(wikiOutcome.documents(), maxDocs, collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && wikiOutcome.allFromCache();
                    } else if ((wikiOutcome.notMediaWiki()
                                    || wikiOutcome.failureStatus() == FetchOutcome.Status.BLOCKED_ROBOTS)
                            && !isCancelled(cancellationToken)
                            && !isTimedOut(deadlineEpochMs)) {
                        // Clean robots-compliant fallback to generic HTML adapter when a wiki site is
                        // non-MediaWiki OR disallows /api.php in robots.txt (HTML URL remains robots-checked).
                        GenericHtmlDocAdapter.AdapterOutcome htmlOutcome = genericHtmlAdapter.retrieve(
                                candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                        if (!htmlOutcome.documents().isEmpty()) {
                            appendUniqueDocs(htmlOutcome.documents(), maxDocs, collected, seenCanonicalUrls);
                            anyDocs = true;
                            allFromCache = allFromCache && htmlOutcome.allFromCache();
                        } else {
                            failures.record(htmlOutcome.failureStatus(), htmlOutcome.failureDetail());
                            if (htmlOutcome.failureStatus() == null && wikiOutcome.failureStatus() != null) {
                                failures.record(wikiOutcome.failureStatus(), wikiOutcome.failureDetail());
                            }
                        }
                    } else {
                        failures.record(wikiOutcome.failureStatus(), wikiOutcome.failureDetail());
                    }
                }
                case GENERIC_HTML -> {
                    GenericHtmlDocAdapter.AdapterOutcome htmlOutcome = genericHtmlAdapter.retrieve(
                            candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                    if (!htmlOutcome.documents().isEmpty()) {
                        appendUniqueDocs(htmlOutcome.documents(), maxDocs, collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && htmlOutcome.allFromCache();
                    } else {
                        failures.record(htmlOutcome.failureStatus(), htmlOutcome.failureDetail());
                    }
                }
            }
        }

        return anyDocs && allFromCache;
    }

    private enum CandidateKind {
        MEDIAWIKI_OR_WIKI,
        GITHUB,
        GENERIC_HTML
    }

    private record CandidateSource(
            String url,
            CandidateKind kind,
            boolean fromConfirmedModrinth,
            boolean explicitWikiUrl,
            boolean looksLikeDedicatedDocSite) {}

    private static CandidateSource classifyCandidate(
            String url, boolean fromConfirmedModrinth, boolean explicitWikiUrl) {
        if (GitHubSourceAdapter.parseGitHubUrl(url).isPresent()) {
            return new CandidateSource(url, CandidateKind.GITHUB, fromConfirmedModrinth, explicitWikiUrl, false);
        }
        if (MediaWikiSourceAdapter.looksLikeMediaWikiUrl(url)) {
            return new CandidateSource(url, CandidateKind.MEDIAWIKI_OR_WIKI, fromConfirmedModrinth, explicitWikiUrl, true);
        }
        boolean looksLikeDocs = explicitWikiUrl || looksLikeDocHostOrPath(url);
        return new CandidateSource(url, CandidateKind.GENERIC_HTML, fromConfirmedModrinth, explicitWikiUrl, looksLikeDocs);
    }

    private static List<CandidateSource> deduplicateAndPrioritize(
            List<CandidateSource> rawCandidates, OperationKind operationKind) {
        if (rawCandidates.isEmpty()) {
            return List.of();
        }
        Map<String, CandidateSource> dedup = new LinkedHashMap<>();
        for (CandidateSource cand : rawCandidates) {
            String key = candidateDedupKey(cand);
            CandidateSource existing = dedup.get(key);
            if (existing == null || shouldPreferCandidate(cand, existing)) {
                dedup.put(key, cand);
            }
        }
        List<CandidateSource> ordered = new ArrayList<>(dedup.values());
        ordered.sort(Comparator.comparingInt((CandidateSource c) -> priorityRank(c, operationKind)));
        return List.copyOf(ordered);
    }

    private static String candidateDedupKey(CandidateSource cand) {
        if (cand.kind() == CandidateKind.GITHUB) {
            Optional<GitHubRepoRef> ref = GitHubSourceAdapter.parseGitHubUrl(cand.url());
            if (ref.isPresent()) {
                GitHubRepoRef r = ref.get();
                if (r.isWiki()) {
                    return "gh-wiki:" + r.ownerRepo().toLowerCase(Locale.ROOT) + ":" + r.subPath().toLowerCase(Locale.ROOT);
                }
                if (r.isBlob()) {
                    return "gh-blob:" + r.ownerRepo().toLowerCase(Locale.ROOT) + ":" + r.subPath().toLowerCase(Locale.ROOT);
                }
                return "gh-repo:" + r.ownerRepo().toLowerCase(Locale.ROOT);
            }
        }
        String norm = cand.url().trim().toLowerCase(Locale.ROOT);
        while (norm.endsWith("/")) {
            norm = norm.substring(0, norm.length() - 1);
        }
        return norm;
    }

    private static boolean shouldPreferCandidate(CandidateSource incoming, CandidateSource existing) {
        if (incoming.kind() == CandidateKind.GITHUB && existing.kind() == CandidateKind.GITHUB) {
            Optional<GitHubRepoRef> inRef = GitHubSourceAdapter.parseGitHubUrl(incoming.url());
            Optional<GitHubRepoRef> exRef = GitHubSourceAdapter.parseGitHubUrl(existing.url());
            if (inRef.isPresent() && exRef.isPresent() && exRef.get().isIssuesOrMeta() && !inRef.get().isIssuesOrMeta()) {
                return true;
            }
        }
        return incoming.explicitWikiUrl() && !existing.explicitWikiUrl();
    }

    private static int priorityRank(CandidateSource c, OperationKind opKind) {
        if (c.kind() == CandidateKind.MEDIAWIKI_OR_WIKI) {
            return 1;
        }
        if (c.looksLikeDedicatedDocSite()) {
            return 2;
        }
        if (c.kind() == CandidateKind.GITHUB) {
            Optional<GitHubRepoRef> ref = GitHubSourceAdapter.parseGitHubUrl(c.url());
            if (ref.isPresent() && ref.get().isWiki()) {
                return 2;
            }
            return opKind == OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE ? 4 : 3;
        }
        return opKind == OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE ? 3 : 4;
    }

    private static boolean looksLikeDocHostOrPath(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
            return host.startsWith("docs.")
                    || host.startsWith("doc.")
                    || host.startsWith("guide.")
                    || host.startsWith("guides.")
                    || host.startsWith("wiki.")
                    || host.endsWith(".github.io")
                    || host.endsWith(".readthedocs.io")
                    || host.endsWith(".gitbook.io")
                    || path.contains("/docs")
                    || path.contains("/guide")
                    || path.contains("/wiki")
                    || path.contains("/manual");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    static boolean isVanillaRequest(RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor != null) {
            String ns = descriptor.namespace().trim().toLowerCase(Locale.ROOT);
            String modId = descriptor.modId().trim().toLowerCase(Locale.ROOT);
            if ("minecraft".equals(ns) || "minecraft".equals(modId)) {
                return true;
            }
            boolean hasModdedIdentity = !modId.isEmpty()
                    || !ns.isEmpty()
                    || !descriptor.declaredUrls().isEmpty()
                    || (!descriptor.modName().isBlank() && !"minecraft".equalsIgnoreCase(descriptor.modName()));
            if (hasModdedIdentity) {
                return false;
            }
        }
        return request.operationKind() == OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE
                || request.operationKind() == OperationKind.RETRIEVE_PUBLIC_GUIDE;
    }

    private static String resolveEffectiveModId(ExternalKnowledgeLookupDescriptor descriptor, boolean vanilla) {
        if (vanilla) {
            return "minecraft";
        }
        if (descriptor == null) {
            return "";
        }
        return firstNonBlank(descriptor.modId(), descriptor.namespace()).toLowerCase(Locale.ROOT);
    }

    private static boolean hasDescriptorSubject(ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor == null) {
            return false;
        }
        return !descriptor.registryId().isBlank()
                || !descriptor.displayName().isBlank()
                || !descriptor.modId().isBlank()
                || !descriptor.modName().isBlank()
                || !descriptor.declaredUrls().isEmpty();
    }

    private static String buildQueryCacheKey(
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor,
            String effectiveModId) {
        StringBuilder sb = new StringBuilder();
        sb.append(request.operationKind().wireValue()).append('|');
        sb.append(request.sanitizedQuery().trim().toLowerCase(Locale.ROOT)).append('|');
        sb.append(effectiveModId).append('|');
        sb.append("max=").append(request.maxDocuments()).append('|');
        if (descriptor != null) {
            sb.append(descriptor.registryId().toLowerCase(Locale.ROOT)).append('|');
            sb.append(descriptor.displayName().toLowerCase(Locale.ROOT)).append('|');
            sb.append(descriptor.loader().toLowerCase(Locale.ROOT)).append('|');
            if (!descriptor.declaredUrls().isEmpty()) {
                sb.append(String.join(",", descriptor.declaredUrls()).toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }

    private List<ExternalDocumentEvidence> toEvidenceFromQueryCache(
            List<CachedPage> cachedPages, RetrievalRequest request) {
        if (cachedPages == null || cachedPages.isEmpty()) {
            return List.of();
        }
        List<ExternalDocumentEvidence> out = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();
        int cap = request.maxDocuments();

        for (CachedPage page : cachedPages) {
            if (out.size() >= cap) {
                break;
            }
            if (page == null || page.extractedText().isBlank()) {
                continue;
            }
            String normUrl = normalizeUrlForDedup(page.canonicalUrl());
            if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
                continue;
            }
            String excerpt = page.extractedText().length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS
                    ? page.extractedText().trim()
                    : PassageSelector.selectBestPassage(
                            page.extractedText(),
                            page.title(),
                            request.sanitizedQuery(),
                            request.lookupDescriptorOrNull(),
                            ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
            if (excerpt.isBlank()) {
                continue;
            }
            boolean mismatch = isExplicitVersionMismatch(
                    page.pageModVersion(), page.pageMcVersion(), request);
            out.add(new ExternalDocumentEvidence(
                    buildCacheDocId(page.canonicalUrl()),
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
        return List.copyOf(out);
    }

    private void cacheQueryResults(
            String cacheSource,
            String queryKey,
            String modVer,
            String mcVer,
            List<ExternalDocumentEvidence> docs) {
        if (cacheStore == null || docs == null || docs.isEmpty()) {
            return;
        }
        List<CachedPage> pages = new ArrayList<>(docs.size());
        for (ExternalDocumentEvidence doc : docs) {
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            pages.add(new CachedPage(
                    doc.sourceName(),
                    doc.sourceUrl(),
                    doc.title(),
                    doc.modId(),
                    doc.modVersion(),
                    doc.minecraftVersion(),
                    doc.excerpt(),
                    doc.retrievedAtMs()));
        }
        if (!pages.isEmpty()) {
            cacheStore.putQueryResult(
                    cacheSource,
                    queryKey,
                    modVer,
                    mcVer,
                    pages,
                    ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
        }
    }

    private static void appendUniqueDocs(
            List<ExternalDocumentEvidence> incoming,
            int maxDocs,
            List<ExternalDocumentEvidence> collected,
            Set<String> seenUrls) {
        if (incoming == null || incoming.isEmpty()) {
            return;
        }
        for (ExternalDocumentEvidence doc : incoming) {
            if (collected.size() >= maxDocs) {
                break;
            }
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            String normUrl = normalizeUrlForDedup(doc.sourceUrl());
            if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
                continue;
            }
            collected.add(doc);
        }
    }

    private static List<ExternalDocumentEvidence> enforceBounds(
            List<ExternalDocumentEvidence> raw, int maxDocs) {
        List<ExternalDocumentEvidence> out = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();
        int cap = Math.max(1, Math.min(RetrievalRequest.MAX_DOCUMENTS_CAP, maxDocs));
        for (ExternalDocumentEvidence doc : raw) {
            if (out.size() >= cap) {
                break;
            }
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            String normUrl = normalizeUrlForDedup(doc.sourceUrl());
            if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
                continue;
            }
            out.add(doc);
        }
        return List.copyOf(out);
    }

    private static RetrievalResponse mapFailureToResponse(FetchOutcome.Status status, String detail) {
        return switch (status) {
            case CANCELLED -> new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
            case TIMEOUT -> new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "timeout", false);
            case RATE_LIMITED -> new RetrievalResponse(RetrievalStatus.UNAVAILABLE, List.of(), "rate_limited", false);
            case OFFLINE_OR_IO -> new RetrievalResponse(RetrievalStatus.UNAVAILABLE, List.of(), "offline", false);
            case BLOCKED_BOT_CHALLENGE -> new RetrievalResponse(
                    RetrievalStatus.DISABLED_BY_POLICY, List.of(), "blocked:bot_challenge", false);
            case BLOCKED_ROBOTS -> new RetrievalResponse(
                    RetrievalStatus.DISABLED_BY_POLICY, List.of(), "blocked:robots_disallow", false);
            case BLOCKED_POLICY -> new RetrievalResponse(
                    RetrievalStatus.DISABLED_BY_POLICY, List.of(), "blocked:url_policy", false);
            case BODY_TOO_LARGE -> new RetrievalResponse(
                    RetrievalStatus.ERROR, List.of(), "body_too_large", false);
            case BAD_CONTENT_TYPE -> new RetrievalResponse(
                    RetrievalStatus.ERROR, List.of(), "bad_content_type", false);
            case REDIRECT_LIMIT -> new RetrievalResponse(
                    RetrievalStatus.ERROR, List.of(), "redirect_limit", false);
            case HTTP_ERROR -> new RetrievalResponse(
                    RetrievalStatus.ERROR,
                    List.of(),
                    (detail == null || detail.isBlank()) ? "http_error" : ("http_error:" + trimDetail(detail)),
                    false);
            case NOT_FOUND, OK -> new RetrievalResponse(
                    RetrievalStatus.NO_RESULTS, List.of(), "no_results", false);
        };
    }

    /**
     * Returns {@code true} ONLY when the page explicitly stated a mod or Minecraft version that
     * clearly disagrees with the installed hints in {@code request}. Unspecified ({@code ""})
     * page versions NEVER trigger a false mismatch.
     */
    static boolean isExplicitVersionMismatch(
            String pageModVersion, String pageMcVersion, RetrievalRequest request) {
        if (request == null) {
            return false;
        }
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String targetMc = firstNonBlank(
                descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint());
        String targetMod = firstNonBlank(
                descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint());

        if (pageMcVersion != null && !pageMcVersion.isBlank() && !targetMc.isBlank()) {
            if (versionsClearlyDiffer(pageMcVersion, targetMc, true)) {
                return true;
            }
        }
        if (pageModVersion != null && !pageModVersion.isBlank() && !targetMod.isBlank()) {
            if (versionsClearlyDiffer(pageModVersion, targetMod, false)) {
                return true;
            }
        }
        return false;
    }

    private static boolean versionsClearlyDiffer(String pageRaw, String installedRaw, boolean strictPatch) {
        String a = normalizeVersionToken(pageRaw);
        String b = normalizeVersionToken(installedRaw);
        if (a.isEmpty() || b.isEmpty() || a.equals(b)) {
            return false;
        }
        String[] partsA = a.split("-", 2);
        String[] partsB = b.split("-", 2);
        if (partsA.length == 2 && partsB.length == 2
                && MC_PREFIX_PATTERN.matcher(partsA[0]).matches()
                && MC_PREFIX_PATTERN.matcher(partsB[0]).matches()) {
            if (!partsA[0].equals(partsB[0])) {
                return true;
            }
            a = partsA[1];
            b = partsB[1];
        } else if (partsA.length == 2 && MC_PREFIX_PATTERN.matcher(partsA[0]).matches()) {
            a = partsA[1];
        } else if (partsB.length == 2 && MC_PREFIX_PATTERN.matcher(partsB[0]).matches()) {
            b = partsB[1];
        }

        int[] numsA = parseNumericVersion(a);
        int[] numsB = parseNumericVersion(b);
        if (numsA != null && numsB != null) {
            if (numsA[0] != numsB[0] || numsA[1] != numsB[1]) {
                return true;
            }
            return strictPatch && numsA[2] != numsB[2];
        }
        return !a.equals(b);
    }

    private static String normalizeVersionToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("v") && s.length() > 1 && Character.isDigit(s.charAt(1))) {
            s = s.substring(1);
        }
        int plus = s.indexOf('+');
        if (plus > 0) {
            s = s.substring(0, plus);
        }
        s = s.replaceAll("-(?:neoforge|forge|fabric|quilt|alpha|beta|rc\\d*)$", "");
        return s.trim();
    }

    private static int[] parseNumericVersion(String token) {
        Matcher m = NUMERIC_VERSION_PATTERN.matcher(token);
        if (!m.find()) {
            return null;
        }
        int major = Integer.parseInt(m.group(1));
        int minor = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
        int patch = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
        return new int[] {major, minor, patch};
    }

    private static String normalizeUrlForDedup(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String norm = rawUrl.trim().toLowerCase(Locale.ROOT);
        while (norm.endsWith("/")) {
            norm = norm.substring(0, norm.length() - 1);
        }
        return norm;
    }

    private static String buildCacheDocId(String canonicalUrl) {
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

    private static String trimDetail(String detail) {
        String clean = detail.replaceAll("[\\r\\n\\t]+", " ").trim();
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return b == null ? "" : b.trim();
    }

    private boolean isTimedOut(long deadlineEpochMs) {
        return clock.millis() >= deadlineEpochMs;
    }

    private static boolean isCancelled(CancellationToken token) {
        return token != null && token.isCancelled();
    }

    private static final class FailureRecorder {
        FetchOutcome.Status status;
        String detail = "";

        void record(FetchOutcome.Status candidate, String candidateDetail) {
            if (candidate == null || candidate == FetchOutcome.Status.OK) {
                return;
            }
            if (this.status == null || priority(candidate) > priority(this.status)) {
                this.status = candidate;
                this.detail = candidateDetail == null ? "" : candidateDetail.trim();
            }
        }

        private static int priority(FetchOutcome.Status s) {
            return switch (s) {
                case CANCELLED -> 100;
                case BLOCKED_BOT_CHALLENGE -> 90;
                case BLOCKED_ROBOTS -> 85;
                case BLOCKED_POLICY -> 80;
                case RATE_LIMITED -> 75;
                case TIMEOUT -> 70;
                case OFFLINE_OR_IO -> 65;
                case BODY_TOO_LARGE, BAD_CONTENT_TYPE, REDIRECT_LIMIT, HTTP_ERROR -> 50;
                case NOT_FOUND -> 10;
                case OK -> 0;
            };
        }
    }
}
