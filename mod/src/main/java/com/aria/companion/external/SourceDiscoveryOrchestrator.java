package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedModIdentity;
import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.GitHubSourceAdapter.GitHubRepoRef;
import com.aria.companion.external.GitHubSourceAdapter.PageProvenance;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.net.URI;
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
 *   <li>Per-call HTTP request budget ({@value #DEFAULT_MAX_HTTP_REQUESTS}) via
 *       {@link ExternalFetchClient#withRequestBudget(int)} and accurate {@code fromCache}
 *       accounting ({@code budgeted.requestCount() == 0}).</li>
 *   <li>D4 pre-filtering of {@code descriptor.declaredUrls()} removing denylisted hosts, non-HTTPS,
 *       non-443, userinfo, IP literals, control chars, {@code modrinth.com}, and {@code .json}
 *       update-check URLs before any candidate runs.</li>
 *   <li>B3 strict relevance gate and landing-page suppression, returning exact
 *       {@code no_relevant_document} (negative-cached 15m) when all sources complete cleanly with
 *       zero relevant matches.</li>
 *   <li>C3/C7 cache hygiene: never caches partial/failed/deadline-hit/budget-hit results, and caps
 *       query-cache TTL to the minimum remaining TTL of constituent cached pages.</li>
 * </ul>
 */
public final class SourceDiscoveryOrchestrator implements ExternalDocumentRetriever {

    public static final int DEFAULT_MAX_HTTP_REQUESTS = 10;

    private static final Pattern NUMERIC_VERSION_PATTERN =
            Pattern.compile("^(\\d{1,12})(?:\\.(\\d{1,12}))?(?:\\.(\\d{1,12}))?");
    private static final Pattern MC_PREFIX_PATTERN =
            Pattern.compile("^1\\.\\d{1,2}(?:\\.\\d{1,2})?$");
    private static final Pattern MULTI_VERSION_SPLIT_PATTERN =
            Pattern.compile("(?:\\s*,\\s*|\\s*/\\s*|\\s*;\\s*|\\s*\\|\\s*|\\s+(?:and|or)\\s+)");
    private static final Pattern VERSION_SUFFIX_PATTERN =
            Pattern.compile("-(?:neoforge|forge|fabric|quilt|alpha|beta|rc\\d*)$");
    private static final Pattern LEADING_MC_VERSION_PATTERN = Pattern.compile(
            "^([\\[\\(])?\\s*(?:(?i:mc|minecraft)\\s+)?(1\\.(?:1[2-9]|2[0-9])(?:\\.\\d{1,2}|\\.x)?)([\\]\\)])?"
                    + "(?=$|[\\s:_\\-–—|·]|(?<=[\\]\\)]))");
    private static final Pattern FOLLOWING_MC_VERSION_PATTERN = Pattern.compile(
            "^[\\s\\-–—/,\\[]+(?:(?i:to|and|or)\\s+)?1\\.(?:1[2-9]|2[0-9])(?=$|[^0-9])");
    private static final Pattern EMBEDDED_MC_VERSION_PATTERN = Pattern.compile(
            "(?<![0-9A-Za-z.])(1\\.(?:1[2-9]|2[0-9])(?:\\.\\d{1,2}|\\.x)?)(?![0-9A-Za-z.+])");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;

    public SourceDiscoveryOrchestrator(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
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

        String cacheSource = vanilla ? "query:vanilla"
                : ("query:mod:" + (effectiveModId.isEmpty() ? "unknown" : effectiveModId));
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

        // D2: Per-call HTTP request budget (max 10 requests including robots.txt & redirects)
        ExternalFetchClient budgeted = fetchClient.withRequestBudget(DEFAULT_MAX_HTTP_REQUESTS);
        boolean supportsRealRequestCount = budgeted != fetchClient;

        ModrinthIdentityResolver modrinthResolver = new ModrinthIdentityResolver(budgeted, cacheStore, clock);
        GitHubSourceAdapter githubAdapter = new GitHubSourceAdapter(budgeted, cacheStore, clock);
        MediaWikiSourceAdapter mediaWikiAdapter = new MediaWikiSourceAdapter(budgeted, cacheStore, clock);
        GenericHtmlDocAdapter genericHtmlAdapter = new GenericHtmlDocAdapter(budgeted, cacheStore, clock);

        List<DocWithProvenance> collected = new ArrayList<>();
        Set<String> seenCanonicalUrls = new LinkedHashSet<>();
        FailureRecorder failures = new FailureRecorder();
        PartialState partialState = new PartialState();
        boolean adaptersAllFromCache;

        if (vanilla) {
            adaptersAllFromCache = executeVanillaRetrieval(
                    request, mediaWikiAdapter, deadlineEpochMs, cancellationToken,
                    collected, seenCanonicalUrls, failures, partialState);
        } else {
            adaptersAllFromCache = executeModdedRetrieval(
                    request, descriptor, modVer, mcVer,
                    modrinthResolver, githubAdapter, mediaWikiAdapter, genericHtmlAdapter,
                    deadlineEpochMs, cancellationToken,
                    collected, seenCanonicalUrls, failures, partialState);
        }

        // Always honor cooperative cancellation promptly
        if (isCancelled(cancellationToken) || failures.status == FetchOutcome.Status.CANCELLED) {
            return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
        }

        // B3: Filter by strict relevance gate & never return landing page alongside dedicated subject page
        List<DocWithProvenance> filtered = filterRelevantAndPruneLanding(collected, request, descriptor);

        if (!filtered.isEmpty()) {
            List<DocWithProvenance> bounded = enforceBounds(filtered, request.maxDocuments());
            if (!bounded.isEmpty()) {
                List<ExternalDocumentEvidence> docs = new ArrayList<>(bounded.size());
                for (DocWithProvenance item : bounded) {
                    docs.add(item.doc());
                }
                // C3: Store in query cache ONLY when no source failed, timed out, or hit request budget
                // C7: Cap query-cache TTL to minimum remaining TTL of constituent pages
                if (!partialState.hadFailureOrPartial) {
                    cacheQueryResultsWithCappedTtl(cacheSource, queryKey, modVer, mcVer, bounded);
                }
                boolean fromCache = supportsRealRequestCount
                        ? (budgeted.requestCount() == 0)
                        : (adaptersAllFromCache && budgeted.requestCount() == 0);
                return RetrievalResponse.ok(docs, fromCache);
            }
        }

        // Zero relevant documents collected: map failures honestly (C3: NEVER negative-cache failures!)
        if (failures.status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED) {
            return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), "request_budget_exceeded", false);
        }
        if (failures.status != null && failures.status != FetchOutcome.Status.NOT_FOUND) {
            return mapFailureToResponse(failures.status, failures.detail);
        }
        if (isTimedOut(deadlineEpochMs)) {
            return new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "timeout", false);
        }

        // Genuine zero relevant matches across completed sources -> short negative cache (15m)
        if (!partialState.hadFailureOrPartial && cacheStore != null) {
            cacheStore.putNegative(
                    cacheSource,
                    queryKey,
                    modVer,
                    mcVer,
                    "no_relevant_document",
                    ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS);
        }
        return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), "no_relevant_document", false);
    }

    private boolean executeVanillaRetrieval(
            RetrievalRequest request,
            MediaWikiSourceAdapter mediaWikiAdapter,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<DocWithProvenance> collected,
            Set<String> seenCanonicalUrls,
            FailureRecorder failures,
            PartialState partialState) {
        MediaWikiSourceAdapter.AdapterOutcome outcome = mediaWikiAdapter.retrieveVanilla(
                request, request.maxDocuments(), deadlineEpochMs, cancellationToken);
        if (outcome.failureStatus() != null && outcome.failureStatus() != FetchOutcome.Status.NOT_FOUND) {
            failures.record(outcome.failureStatus(), outcome.failureDetail());
            partialState.markPartial();
        }
        if (!outcome.documents().isEmpty()) {
            appendUniqueDocs(
                    outcome.documents(), outcome.provenances(), request, request.maxDocuments(),
                    collected, seenCanonicalUrls);
            return outcome.allFromCache();
        }
        return false;
    }

    private boolean executeModdedRetrieval(
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor,
            String modVer,
            String mcVer,
            ModrinthIdentityResolver modrinthResolver,
            GitHubSourceAdapter githubAdapter,
            MediaWikiSourceAdapter mediaWikiAdapter,
            GenericHtmlDocAdapter genericHtmlAdapter,
            long deadlineEpochMs,
            CancellationToken cancellationToken,
            List<DocWithProvenance> collected,
            Set<String> seenCanonicalUrls,
            FailureRecorder failures,
            PartialState partialState) {
        if (descriptor == null) {
            return false;
        }

        List<CandidateSource> candidates = new ArrayList<>();
        // 1. D4: Pre-filter descriptor.declaredUrls() BEFORE creating candidates (drop denylisted,
        //    non-HTTPS, non-443, userinfo, IP literals, control chars, modrinth.com, and .json URLs)
        if (descriptor.declaredUrls() != null) {
            for (String url : descriptor.declaredUrls()) {
                if (isEligibleDocumentUrl(url)) {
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
                partialState.markPartial();
                return false;
            }
            if (modrinth.confirmed()) {
                CachedModIdentity id = modrinth.identity();
                if (isEligibleDocumentUrl(id.wikiUrl())) {
                    candidates.add(classifyCandidate(id.wikiUrl(), true, true));
                }
                if (isEligibleDocumentUrl(id.sourceUrl())) {
                    candidates.add(classifyCandidate(id.sourceUrl(), true, false));
                }
                if (id.sourceUrl().isBlank() && isEligibleDocumentUrl(id.issuesUrl())
                        && GitHubSourceAdapter.parseGitHubUrl(id.issuesUrl()).isPresent()) {
                    candidates.add(classifyCandidate(id.issuesUrl(), true, false));
                }
            } else if (modrinth.failureStatus() != null
                    && modrinth.failureStatus() != FetchOutcome.Status.NOT_FOUND) {
                failures.record(modrinth.failureStatus(), modrinth.failureDetail());
                partialState.markPartial();
                if (modrinth.failureStatus() == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED) {
                    return false;
                }
            }
        }

        List<CandidateSource> ordered = deduplicateAndPrioritize(candidates, request.operationKind());
        if (ordered.isEmpty()) {
            return false;
        }

        boolean anyDocs = false;
        boolean allFromCache = true;
        int maxDocs = Math.max(1, Math.min(RetrievalRequest.MAX_DOCUMENTS_CAP, request.maxDocuments()));

        for (CandidateSource candidate : ordered) {
            int satisfactoryCount = countSatisfactory(collected, request);
            if (satisfactoryCount >= maxDocs) {
                break;
            }
            if (isCancelled(cancellationToken)) {
                failures.record(FetchOutcome.Status.CANCELLED, "cancelled");
                partialState.markPartial();
                return false;
            }
            if (isTimedOut(deadlineEpochMs)) {
                partialState.markPartial();
                if (collected.isEmpty()) {
                    failures.record(FetchOutcome.Status.TIMEOUT, "timeout");
                }
                break;
            }

            int remainingSlots = computeRemainingSlots(collected, request, maxDocs, satisfactoryCount);
            switch (candidate.kind()) {
                case GITHUB -> {
                    GitHubSourceAdapter.AdapterOutcome outcome = githubAdapter.retrieve(
                            candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                    if (outcome.failureStatus() != null && outcome.failureStatus() != FetchOutcome.Status.NOT_FOUND) {
                        failures.record(outcome.failureStatus(), outcome.failureDetail());
                        partialState.markPartial();
                    }
                    if (!outcome.documents().isEmpty()) {
                        appendUniqueDocs(
                                outcome.documents(), outcome.provenances(), request, maxDocs,
                                collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && outcome.allFromCache();
                    }
                    if (isBudgetOrCancel(outcome.failureStatus())) {
                        return false;
                    }
                }
                case MEDIAWIKI_OR_WIKI -> {
                    MediaWikiSourceAdapter.AdapterOutcome wikiOutcome = mediaWikiAdapter.retrieveFromSite(
                            candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                    if (wikiOutcome.failureStatus() != null
                            && wikiOutcome.failureStatus() != FetchOutcome.Status.NOT_FOUND) {
                        failures.record(wikiOutcome.failureStatus(), wikiOutcome.failureDetail());
                        partialState.markPartial();
                    }
                    if (!wikiOutcome.documents().isEmpty()) {
                        appendUniqueDocs(
                                wikiOutcome.documents(), wikiOutcome.provenances(), request, maxDocs,
                                collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && wikiOutcome.allFromCache();
                    } else if (wikiOutcome.notMediaWiki()) {
                        if (isCancelled(cancellationToken)) {
                            failures.record(FetchOutcome.Status.CANCELLED, "cancelled");
                            partialState.markPartial();
                            return false;
                        }
                        if (isTimedOut(deadlineEpochMs)) {
                            partialState.markPartial();
                            if (collected.isEmpty()) {
                                failures.record(FetchOutcome.Status.TIMEOUT, "timeout");
                            }
                            break;
                        }
                        // Direct article title guesses missed -> try declared landing URL via GenericHtmlDocAdapter
                        GenericHtmlDocAdapter.AdapterOutcome htmlOutcome = genericHtmlAdapter.retrieve(
                                candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                        if (htmlOutcome.failureStatus() != null
                                && htmlOutcome.failureStatus() != FetchOutcome.Status.NOT_FOUND) {
                            failures.record(htmlOutcome.failureStatus(), htmlOutcome.failureDetail());
                            partialState.markPartial();
                        }
                        if (!htmlOutcome.documents().isEmpty()) {
                            appendUniqueDocs(
                                    htmlOutcome.documents(), htmlOutcome.provenances(), request,
                                    maxDocs, collected, seenCanonicalUrls);
                            anyDocs = true;
                            allFromCache = allFromCache && htmlOutcome.allFromCache();
                        }
                        if (isBudgetOrCancel(htmlOutcome.failureStatus())) {
                            return false;
                        }
                    }
                    if (isBudgetOrCancel(wikiOutcome.failureStatus())) {
                        return false;
                    }
                }
                case GENERIC_HTML -> {
                    GenericHtmlDocAdapter.AdapterOutcome htmlOutcome = genericHtmlAdapter.retrieve(
                            candidate.url(), request, remainingSlots, deadlineEpochMs, cancellationToken);
                    if (htmlOutcome.failureStatus() != null
                            && htmlOutcome.failureStatus() != FetchOutcome.Status.NOT_FOUND) {
                        failures.record(htmlOutcome.failureStatus(), htmlOutcome.failureDetail());
                        partialState.markPartial();
                    }
                    if (!htmlOutcome.documents().isEmpty()) {
                        appendUniqueDocs(
                                htmlOutcome.documents(), htmlOutcome.provenances(), request,
                                maxDocs, collected, seenCanonicalUrls);
                        anyDocs = true;
                        allFromCache = allFromCache && htmlOutcome.allFromCache();
                    }
                    if (isBudgetOrCancel(htmlOutcome.failureStatus())) {
                        return false;
                    }
                }
            }
        }

        return anyDocs && allFromCache;
    }

    /**
     * D4 pre-filter: drops denylisted hosts, non-HTTPS, non-443 ports, userinfo, IP literals,
     * control/bidi/whitespace chars, {@code modrinth.com}, and {@code .json} update-check URLs so
     * they never execute and never affect {@link RetrievalStatus}.
     */
    static boolean isEligibleDocumentUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return false;
        }
        if (UrlSecurityPolicy.containsControlOrBidiChars(rawUrl)) {
            return false;
        }
        String trimmed = rawUrl.trim();
        UrlSecurityPolicy.PreValidationOutcome pre = UrlSecurityPolicy.validateSyntaxAndHost(trimmed);
        if (!pre.allowed() || pre.uri() == null) {
            return false;
        }
        if (ModrinthIdentityResolver.isModrinthHost(trimmed)
                || ModrinthIdentityResolver.isModrinthHost(pre.uri().toASCIIString())) {
            return false;
        }
        String path = pre.uri().getPath() == null ? "" : pre.uri().getPath().toLowerCase(Locale.ROOT);
        if (path.endsWith(".json")) {
            return false;
        }
        return true;
    }

    private record DocWithProvenance(ExternalDocumentEvidence doc, PageProvenance provenance) {}

    private static List<DocWithProvenance> filterRelevantAndPruneLanding(
            List<DocWithProvenance> collected,
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor) {
        List<DocWithProvenance> relevant = new ArrayList<>(collected.size());
        boolean hasDedicated = false;
        for (DocWithProvenance item : collected) {
            ExternalDocumentEvidence doc = item.doc();
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            boolean landing = PassageSelector.isLandingOrIndexUrl(doc.sourceUrl(), doc.title(), descriptor);
            if (!PassageSelector.isDocumentRelevant(
                    doc.title(), doc.excerpt(), request.sanitizedQuery(), descriptor, landing)) {
                continue;
            }
            relevant.add(item);
            if (!landing) {
                hasDedicated = true;
            }
        }
        List<DocWithProvenance> result = relevant;
        if (hasDedicated && relevant.size() > 1) {
            // B3: Never return a landing/index page alongside a page dedicated to the subject!
            List<DocWithProvenance> pruned = new ArrayList<>(relevant.size());
            for (DocWithProvenance item : relevant) {
                if (!PassageSelector.isLandingOrIndexUrl(item.doc().sourceUrl(), item.doc().title(), descriptor)) {
                    pruned.add(item);
                }
            }
            if (!pruned.isEmpty()) {
                result = pruned;
            }
        }
        if (result.size() > 1) {
            result.sort(Comparator.comparingInt(item -> documentQualityRank(item.doc(), request)));
        }
        return result;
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
                    return "gh-blob:" + r.ownerRepo().toLowerCase(Locale.ROOT)
                            + ":" + r.ref().toLowerCase(Locale.ROOT)
                            + ":" + r.subPath().toLowerCase(Locale.ROOT);
                }
                return "gh-repo:" + r.ownerRepo().toLowerCase(Locale.ROOT)
                        + ":" + r.ref().toLowerCase(Locale.ROOT)
                        + ":" + r.subPath().toLowerCase(Locale.ROOT);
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

    static String buildQueryCacheKey(
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor,
            String effectiveModId) {
        StringBuilder sb = new StringBuilder();
        sb.append(request.operationKind().wireValue()).append('|');
        sb.append(request.sanitizedQuery().trim().toLowerCase(Locale.ROOT)).append('|');
        sb.append(effectiveModId).append('|');
        sb.append("max=").append(request.maxDocuments()).append('|');
        if (descriptor != null) {
            sb.append(descriptor.objectType()).append('|');
            sb.append(descriptor.modName().toLowerCase(Locale.ROOT)).append('|');
            sb.append(DocumentAliases.englishName(descriptor)).append('|');
            sb.append(DocumentAliases.articleHint(request.sanitizedQuery(), descriptor).toLowerCase(Locale.ROOT)).append('|');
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

        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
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
                            descriptor,
                            ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
            boolean landing = PassageSelector.isLandingOrIndexUrl(page.canonicalUrl(), page.title(), descriptor);
            if (excerpt.isBlank() || !PassageSelector.isDocumentRelevant(
                    page.title(), excerpt, request.sanitizedQuery(), descriptor, landing)) {
                continue;
            }
            boolean mismatch = isExplicitVersionMismatch(
                    page.pageModVersion(), page.pageMcVersion(), page.title(), request);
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
        }
        return List.copyOf(out);
    }

    /**
     * C7: Caps query-cache TTL to the minimum remaining TTL of all constituent pages so a query
     * entry never outlives the cached pages from which it was assembled.
     */
    private void cacheQueryResultsWithCappedTtl(
            String cacheSource,
            String queryKey,
            String modVer,
            String mcVer,
            List<DocWithProvenance> items) {
        if (cacheStore == null || items == null || items.isEmpty()) {
            return;
        }
        long nowMs = clock.millis();
        long minRemainingSeconds = ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS;
        List<CachedPage> pages = new ArrayList<>(items.size());

        for (DocWithProvenance item : items) {
            ExternalDocumentEvidence doc = item.doc();
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            PageProvenance prov = item.provenance();
            if (prov != null) {
                if (!prov.cacheSource().isEmpty() && !prov.exactCacheUrl().isEmpty()) {
                    Optional<Long> expiresAtMs = cacheStore.getPageExpiresAtMs(
                            prov.cacheSource(), prov.exactCacheUrl(), modVer, mcVer);
                    if (expiresAtMs.isPresent()) {
                        long remSec = Math.max(0L, (expiresAtMs.get() - nowMs) / 1000L);
                        minRemainingSeconds = Math.min(minRemainingSeconds, remSec);
                    }
                }
                if (prov.fetchedAtMs() > 0L) {
                    long derivedExpiryMs = prov.fetchedAtMs()
                            + ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS * 1000L;
                    long remSec = Math.max(0L, (derivedExpiryMs - nowMs) / 1000L);
                    minRemainingSeconds = Math.min(minRemainingSeconds, remSec);
                }
            }
            pages.add(new CachedPage(
                    doc.sourceName(),
                    doc.sourceUrl(),
                    PassageSelector.capTitle(doc.title()),
                    doc.modId(),
                    doc.modVersion(),
                    doc.minecraftVersion(),
                    doc.excerpt(),
                    doc.retrievedAtMs()));
        }

        if (!pages.isEmpty() && minRemainingSeconds > 0L) {
            cacheStore.putQueryResult(
                    cacheSource,
                    queryKey,
                    modVer,
                    mcVer,
                    pages,
                    minRemainingSeconds);
        }
    }

    private static int countSatisfactory(List<DocWithProvenance> collected, RetrievalRequest request) {
        int count = 0;
        for (DocWithProvenance item : collected) {
            if (isSatisfactoryDocument(item.doc(), request)) {
                count++;
            }
        }
        return count;
    }

    private static int computeRemainingSlots(
            List<DocWithProvenance> collected,
            RetrievalRequest request,
            int maxDocs,
            int satisfactoryCount) {
        boolean hasCompatibleInexact = false;
        int strictSatisfactory = 0;
        for (DocWithProvenance item : collected) {
            ExternalDocumentEvidence doc = item.doc();
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            int rank = documentQualityRank(doc, request);
            if (rank == VERSION_FIT_COMPATIBLE_INEXACT) {
                hasCompatibleInexact = true;
            } else if (rank <= VERSION_FIT_PARTIAL_MATCH) {
                strictSatisfactory++;
            }
        }
        // A rank-3 (unknown) doc is evicted before a rank-2 (compatible-inexact) doc on trim,
        // so it must not shrink the slot budget needed to displace rank-2 docs.
        return hasCompatibleInexact ? (maxDocs - strictSatisfactory) : (maxDocs - satisfactoryCount);
    }

    private static void appendUniqueDocs(
            List<ExternalDocumentEvidence> incoming,
            List<PageProvenance> provenances,
            RetrievalRequest request,
            int maxDocs,
            List<DocWithProvenance> collected,
            Set<String> seenUrls) {
        if (incoming == null || incoming.isEmpty()) {
            return;
        }
        int cap = Math.max(1, Math.min(RetrievalRequest.MAX_DOCUMENTS_CAP, maxDocs));
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        boolean added = false;
        for (int i = 0; i < incoming.size(); i++) {
            ExternalDocumentEvidence doc = incoming.get(i);
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            boolean landing = PassageSelector.isLandingOrIndexUrl(doc.sourceUrl(), doc.title(), descriptor);
            if (!PassageSelector.isDocumentRelevant(
                    doc.title(), doc.excerpt(), request.sanitizedQuery(), descriptor, landing)) {
                continue;
            }
            String normUrl = normalizeUrlForDedup(doc.sourceUrl());
            if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
                continue;
            }
            PageProvenance prov = (provenances != null && i < provenances.size())
                    ? provenances.get(i)
                    : new PageProvenance("", doc.sourceUrl(), doc.retrievedAtMs());
            collected.add(new DocWithProvenance(doc, prov));
            added = true;
        }
        if (added) {
            // Every dedicated rank (0..4) precedes every landing rank (5..9), so stable-sorting
            // and trimming to cap preserves tie order and never drops a doc that survives pruning.
            collected.sort(Comparator.comparingInt(item -> documentQualityRank(item.doc(), request)));
            if (collected.size() > cap) {
                collected.subList(cap, collected.size()).clear();
            }
        }
    }

    private static List<DocWithProvenance> enforceBounds(
            List<DocWithProvenance> raw, int maxDocs) {
        List<DocWithProvenance> out = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();
        int cap = Math.max(1, Math.min(RetrievalRequest.MAX_DOCUMENTS_CAP, maxDocs));
        for (DocWithProvenance item : raw) {
            if (out.size() >= cap) {
                break;
            }
            ExternalDocumentEvidence doc = item.doc();
            if (doc == null || doc.excerpt().isBlank()) {
                continue;
            }
            String normUrl = normalizeUrlForDedup(doc.sourceUrl());
            if (!normUrl.isEmpty() && !seenUrls.add(normUrl)) {
                continue;
            }
            out.add(item);
        }
        return List.copyOf(out);
    }

    private static RetrievalResponse mapFailureToResponse(FetchOutcome.Status status, String detail) {
        return switch (status) {
            case CANCELLED -> new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
            case TIMEOUT -> new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "timeout", false);
            case REQUEST_BUDGET_EXCEEDED -> new RetrievalResponse(
                    RetrievalStatus.NO_RESULTS, List.of(), "request_budget_exceeded", false);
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
                    RetrievalStatus.NO_RESULTS, List.of(), "no_relevant_document", false);
        };
    }

    static final int VERSION_FIT_EXACT_MATCH = 0;
    static final int VERSION_FIT_PARTIAL_MATCH = 1;
    static final int VERSION_FIT_COMPATIBLE_INEXACT = 2;
    static final int VERSION_FIT_UNKNOWN = 3;
    static final int VERSION_FIT_MISMATCH = 4;
    static final int LANDING_RANK_OFFSET = 5;
    static final int INVALID_DOCUMENT_RANK = 10;

    private static final int FIELD_UNSTATED = 0;
    private static final int FIELD_EXACT = 1;
    private static final int FIELD_INEXACT = 2;

    /**
     * Ranks a page's stated version against the request's installed hints without mutating or
     * inventing version fields, separating strict ranking from the tolerant
     * {@link #isExplicitVersionMismatch} warning.
     */
    static int versionFitRank(String pageModVersion, String pageMcVersion, RetrievalRequest request) {
        if (request == null) {
            return VERSION_FIT_UNKNOWN;
        }
        if (isExplicitVersionMismatch(pageModVersion, pageMcVersion, request)) {
            return VERSION_FIT_MISMATCH;
        }
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String targetMc = normalizeStrictVersionToken(firstNonBlank(
                descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint()));
        String targetMod = normalizeStrictVersionToken(firstNonBlank(
                descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint()));

        int targetCount = 0;
        int exactCount = 0;
        if (!targetMc.isEmpty()) {
            targetCount++;
            int mcMatch = evaluateStrictVersionList(pageMcVersion, targetMc, false, "");
            if (mcMatch == FIELD_INEXACT) {
                return VERSION_FIT_COMPATIBLE_INEXACT;
            }
            if (mcMatch == FIELD_EXACT) {
                exactCount++;
            }
        }
        if (!targetMod.isEmpty()) {
            targetCount++;
            int modMatch = evaluateStrictVersionList(pageModVersion, targetMod, true, targetMc);
            if (modMatch == FIELD_INEXACT) {
                return VERSION_FIT_COMPATIBLE_INEXACT;
            }
            if (modMatch == FIELD_EXACT) {
                exactCount++;
            }
        }
        if (targetCount == 0 || exactCount == 0) {
            return VERSION_FIT_UNKNOWN;
        }
        return exactCount == targetCount ? VERSION_FIT_EXACT_MATCH : VERSION_FIT_PARTIAL_MATCH;
    }

    /**
     * Deterministic quality rank (lower is better): dedicated pages (0..4) precede landing/index
     * pages (5..9), ordered within each group by exact match, partial match, compatible inexact,
     * unknown, then explicit mismatch.
     */
    static int documentQualityRank(
            String sourceUrl,
            String title,
            String pageModVersion,
            String pageMcVersion,
            boolean alreadyFlaggedMismatch,
            RetrievalRequest request) {
        boolean mismatch = alreadyFlaggedMismatch
                || isExplicitVersionMismatch(pageModVersion, pageMcVersion, title, request);
        int versionRank = mismatch
                ? VERSION_FIT_MISMATCH
                : versionFitRank(pageModVersion, pageMcVersion, request);
        ExternalKnowledgeLookupDescriptor descriptor =
                request == null ? null : request.lookupDescriptorOrNull();
        boolean landing = PassageSelector.isLandingOrIndexUrl(sourceUrl, title, descriptor);
        return (landing ? LANDING_RANK_OFFSET : 0) + versionRank;
    }

    static int documentQualityRank(ExternalDocumentEvidence doc, RetrievalRequest request) {
        if (doc == null) {
            return INVALID_DOCUMENT_RANK;
        }
        return documentQualityRank(
                doc.sourceUrl(),
                doc.title(),
                doc.modVersion(),
                doc.minecraftVersion(),
                doc.versionMismatchPossible(),
                request);
    }

    /**
     * Returns {@code true} for dedicated exact-match, partial-match, and unknown-version ranks.
     * Compatible-inexact (rank 2), explicit-mismatch (rank 4), and all landing ranks (5..9) keep
     * probing for a better match.
     */
    static boolean isSatisfactoryRank(int rank) {
        return rank == VERSION_FIT_EXACT_MATCH
                || rank == VERSION_FIT_PARTIAL_MATCH
                || rank == VERSION_FIT_UNKNOWN;
    }

    /**
     * A dedicated exact-match, partial-match, or unknown-version document satisfies a slot and
     * stops further probing; compatible-inexact, mismatched, and landing/index documents are weak
     * fallbacks.
     */
    static boolean isSatisfactoryDocument(ExternalDocumentEvidence doc, RetrievalRequest request) {
        return doc != null
                && !doc.excerpt().isBlank()
                && isSatisfactoryRank(documentQualityRank(doc, request));
    }

    private static int evaluateStrictVersionList(
            String pageRaw, String installedNorm, boolean allowMcPrefix, String targetMcNorm) {
        if (pageRaw == null || pageRaw.isBlank() || installedNorm.isEmpty()) {
            return FIELD_UNSTATED;
        }
        String[] parts = MULTI_VERSION_SPLIT_PATTERN.split(pageRaw.trim());
        boolean sawComparable = false;
        for (String part : parts) {
            String pageNorm = normalizeStrictVersionToken(part);
            if (pageNorm.isEmpty()) {
                continue;
            }
            sawComparable = true;
            if (strictVersionsEqual(pageNorm, installedNorm, allowMcPrefix, targetMcNorm)) {
                return FIELD_EXACT;
            }
        }
        return sawComparable ? FIELD_INEXACT : FIELD_UNSTATED;
    }

    private static boolean strictVersionsEqual(
            String pageNorm, String installedNorm, boolean allowMcPrefix, String targetMcNorm) {
        if (pageNorm.isEmpty() || installedNorm.isEmpty()) {
            return false;
        }
        if (pageNorm.equals(installedNorm)) {
            return true;
        }
        if (!allowMcPrefix) {
            return false;
        }
        String[] pageSplit = splitMcPrefixedModVersion(pageNorm);
        String[] installedSplit = splitMcPrefixedModVersion(installedNorm);
        String a = pageNorm;
        String b = installedNorm;
        if (pageSplit != null && installedSplit != null) {
            if (!pageSplit[0].equals(installedSplit[0])) {
                return false;
            }
            a = pageSplit[1];
            b = installedSplit[1];
        } else if (pageSplit != null) {
            if (!targetMcNorm.isEmpty() && pageSplit[0].equals(targetMcNorm)) {
                a = pageSplit[1];
            }
        } else if (installedSplit != null) {
            b = installedSplit[1];
        }
        return a.equals(b);
    }

    private static String[] splitMcPrefixedModVersion(String token) {
        int dash = token.indexOf('-');
        if (dash <= 0 || dash + 1 >= token.length()) {
            return null;
        }
        String prefix = token.substring(0, dash);
        if (!MC_PREFIX_PATTERN.matcher(prefix).matches()) {
            return null;
        }
        String rest = token.substring(dash + 1);
        if (Character.isDigit(rest.charAt(0))) {
            return new String[] {prefix, rest};
        }
        if (rest.charAt(0) == 'v' && rest.length() > 1 && Character.isDigit(rest.charAt(1))) {
            return new String[] {prefix, rest.substring(1)};
        }
        return null;
    }

    private static String normalizeStrictVersionToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("v") && s.length() > 1 && Character.isDigit(s.charAt(1))) {
            s = s.substring(1);
        }
        int plus = s.indexOf('+');
        if (plus > 0 && plus + 1 < s.length()) {
            s = s.substring(0, plus);
        }
        return s.trim();
    }

    /**
     * B8 safe version mismatch evaluator:
     * <ul>
     *   <li>Never throws on arbitrary or overflowing numeric tokens (e.g. {@code "4294967296.0"}).</li>
     *   <li>Returns {@code false} when {@code pageMcVersion} lists multiple versions including the
     *       installed version.</li>
     *   <li>Unspecified ({@code ""}) page versions NEVER trigger a false mismatch.</li>
     * </ul>
     */
    static boolean isExplicitVersionMismatch(
            String pageModVersion, String pageMcVersion, RetrievalRequest request) {
        return isExplicitVersionMismatch(pageModVersion, pageMcVersion, "", request);
    }

    static boolean isExplicitVersionMismatch(
            String pageModVersion, String pageMcVersion, String pageTitle, RetrievalRequest request) {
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

        if (!targetMc.isBlank()) {
            if (pageMcVersion != null && !pageMcVersion.isBlank()) {
                if (isVersionListMismatch(pageMcVersion, targetMc, true)) {
                    return true;
                }
            } else {
                String titleMc = extractLeadingMcVersion(pageTitle);
                if (!titleMc.isEmpty() && versionsClearlyDiffer(titleMc, targetMc, hasPatchComponent(titleMc))) {
                    return true;
                }
            }
        }
        if (pageModVersion != null && !pageModVersion.isBlank() && !targetMod.isBlank()) {
            if (isVersionListMismatch(pageModVersion, targetMod, false)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Extracts a single leading or bracketed Minecraft-like version ({@code 1.12}–{@code 1.29})
     * from a page title (e.g. {@code "1.20.4 Dragon Breed"} or {@code "[1.20.1] Guide"}), returning
     * {@code ""} for ranges, multi-version lists, or untagged titles.
     */
    static String extractLeadingMcVersion(String title) {
        if (title == null || title.isBlank()) {
            return "";
        }
        String trimmed = title.trim();
        Matcher m = LEADING_MC_VERSION_PATTERN.matcher(trimmed);
        if (!m.find()) {
            return "";
        }
        String open = m.group(1);
        String close = m.group(3);
        if (open != null) {
            String expected = "[".equals(open) ? "]" : ")";
            if (!expected.equals(close)) {
                return "";
            }
        } else if (close != null) {
            return "";
        }
        if (FOLLOWING_MC_VERSION_PATTERN.matcher(trimmed.substring(m.end())).find()) {
            return "";
        }
        return stripWildcardPatch(m.group(2));
    }

    /**
     * Tie-break preference for a short wiki link label/slug against {@code targetMc}:
     * {@code +2} exact match, {@code +1} minor-series match, {@code 0} unversioned/multi-version,
     * {@code -1} single differing MC version.
     */
    static int titleMcVersionPreference(String label, String targetMc) {
        if (label == null || label.isBlank() || targetMc == null || targetMc.isBlank()) {
            return 0;
        }
        String bounded = label.length() > 512 ? label.substring(0, 512) : label;
        Matcher m = EMBEDDED_MC_VERSION_PATTERN.matcher(bounded);
        Set<String> distinct = new LinkedHashSet<>();
        while (m.find()) {
            distinct.add(stripWildcardPatch(m.group(1)));
            if (distinct.size() > 1) {
                return 0;
            }
        }
        if (distinct.isEmpty()) {
            return 0;
        }
        String ver = distinct.iterator().next();
        boolean hasPatch = hasPatchComponent(ver);
        if (versionsClearlyDiffer(ver, targetMc, hasPatch)) {
            return -1;
        }
        return hasPatch ? 2 : 1;
    }

    private static String stripWildcardPatch(String version) {
        return version.endsWith(".x") ? version.substring(0, version.length() - 2) : version;
    }

    private static boolean hasPatchComponent(String mcVersion) {
        return mcVersion.indexOf('.', 2) >= 0;
    }

    private static boolean isVersionListMismatch(String pageRaw, String installedRaw, boolean strictPatch) {
        String[] parts = MULTI_VERSION_SPLIT_PATTERN.split(pageRaw.trim());
        boolean sawComparable = false;
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            sawComparable = true;
            if (!versionsClearlyDiffer(trimmed, installedRaw, strictPatch)) {
                return false;
            }
        }
        return sawComparable;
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

        long[] numsA = parseNumericVersionSafe(a);
        long[] numsB = parseNumericVersionSafe(b);
        if (numsA != null && numsB != null) {
            if (numsA[0] != numsB[0] || numsA[1] != numsB[1]) {
                return true;
            }
            return strictPatch && numsA[2] != numsB[2];
        }
        return !a.equals(b);
    }

    static String normalizeVersionToken(String raw) {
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
        if (s.indexOf('-') >= 0) {
            s = VERSION_SUFFIX_PATTERN.matcher(s).replaceFirst("");
        }
        return s.trim();
    }

    private static long[] parseNumericVersionSafe(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        Matcher m = NUMERIC_VERSION_PATTERN.matcher(token);
        if (!m.find()) {
            return null;
        }
        try {
            long major = Long.parseLong(m.group(1));
            long minor = m.group(2) != null ? Long.parseLong(m.group(2)) : 0L;
            long patch = m.group(3) != null ? Long.parseLong(m.group(3)) : 0L;
            return new long[] {major, minor, patch};
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean isBudgetOrCancel(FetchOutcome.Status status) {
        return status == FetchOutcome.Status.CANCELLED
                || status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED;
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

    private static final class PartialState {
        boolean hadFailureOrPartial;

        void markPartial() {
            this.hadFailureOrPartial = true;
        }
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
                case REQUEST_BUDGET_EXCEEDED -> 95;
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
