package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.GitHubSourceAdapter.PageProvenance;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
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
 * Direct article HTML adapter for MediaWiki-style sites: Official Minecraft Wiki
 * ({@code zh.minecraft.wiki} / {@code minecraft.wiki}) and arbitrary mod wikis
 * ({@code /wiki/<Title>} or {@code /w/<Title>} matching each site's own URL prefix).
 *
 * <p>Architectural choice (B2): This adapter intentionally does NOT call MediaWiki's
 * {@code api.php} TextExtracts API (which official wikis such as {@code minecraft.wiki} disallow
 * via {@code robots.txt}: {@code Disallow: /*api.php}). Instead, it fetches direct article HTML
 * pages strictly obeying {@code robots.txt}, trying at most 3 title candidates per site and
 * stopping at the first relevant page passing the B3 relevance gate. A 404 is normal and triggers
 * no cooldown.
 */
public final class MediaWikiSourceAdapter {

    public static final int MAX_CANDIDATES_PER_SITE = 3;

    private static final String CACHE_SOURCE = "html";
    private static final String ACCEPT_HTML =
            "text/html, application/xhtml+xml, text/plain;q=0.8";

    private static final Set<String> LOWERCASE_TITLE_WORDS = Set.of(
            "a", "an", "and", "as", "at", "by", "for", "from", "in", "into", "of", "on", "or", "the", "to", "with");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;

    public record AdapterOutcome(
            List<ExternalDocumentEvidence> documents,
            FetchOutcome.Status failureStatus,
            String failureDetail,
            boolean notMediaWiki,
            boolean allFromCache,
            List<PageProvenance> provenances) {

        public AdapterOutcome(
                List<ExternalDocumentEvidence> documents,
                FetchOutcome.Status failureStatus,
                String failureDetail,
                boolean notMediaWiki,
                boolean allFromCache) {
            this(documents, failureStatus, failureDetail, notMediaWiki, allFromCache, List.of());
        }

        public AdapterOutcome {
            documents = documents == null ? List.of() : List.copyOf(documents);
            failureDetail = failureDetail == null ? "" : failureDetail.trim();
            provenances = provenances == null ? List.of() : List.copyOf(provenances);
        }
    }

    public MediaWikiSourceAdapter(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Retrieves vanilla Minecraft documentation directly from {@code zh.minecraft.wiki/w/<Title>}
     * (first for Chinese queries, falling back to {@code minecraft.wiki/w/<Title>}) or
     * {@code minecraft.wiki/w/<Title>} (for non-Chinese queries), trying at most 3 title candidates
     * per site and stopping at the first relevant page.
     */
    public AdapterOutcome retrieveVanilla(
            RetrievalRequest request,
            int maxDocsNeeded,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false, false);
        }
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        boolean isChinese = PassageSelector.containsCjk(request.sanitizedQuery())
                || (descriptor != null && PassageSelector.containsCjk(descriptor.displayName()));

        if (isChinese) {
            List<String> zhCandidates = buildChineseTitleCandidates(request, descriptor);
            List<String> zhUrls = toArticleUrls("zh.minecraft.wiki", "/w/", zhCandidates);
            AdapterOutcome zhOutcome = fetchFirstRelevantCandidate(
                    zhUrls,
                    "Minecraft Wiki (zh)",
                    "minecraft",
                    "",
                    request,
                    deadlineEpochMs,
                    cancellationToken);
            if (!zhOutcome.documents().isEmpty() || isHardAbortStatus(zhOutcome.failureStatus())) {
                return zhOutcome;
            }
            if (isTimedOut(deadlineEpochMs) || isCancelled(cancellationToken)) {
                return zhOutcome;
            }

            // Fallback to English minecraft.wiki/w/<Title> if ZH did not yield a relevant page
            List<String> enCandidates = buildEnglishTitleCandidates(request, descriptor);
            List<String> enUrls = toArticleUrls("minecraft.wiki", "/w/", enCandidates);
            if (!enUrls.isEmpty()) {
                AdapterOutcome enOutcome = fetchFirstRelevantCandidate(
                        enUrls,
                        "Minecraft Wiki",
                        "minecraft",
                        "",
                        request,
                        deadlineEpochMs,
                        cancellationToken);
                boolean zhHadTransientFailure = zhOutcome.failureStatus() != null
                        && zhOutcome.failureStatus() != FetchOutcome.Status.NOT_FOUND;
                if (!enOutcome.documents().isEmpty()) {
                    boolean enHadTransientFailure = enOutcome.failureStatus() != null
                            && enOutcome.failureStatus() != FetchOutcome.Status.NOT_FOUND;
                    FetchOutcome.Status combinedFailure = enHadTransientFailure
                            ? enOutcome.failureStatus()
                            : (zhHadTransientFailure ? zhOutcome.failureStatus() : null);
                    String combinedDetail = enHadTransientFailure
                            ? enOutcome.failureDetail()
                            : (zhHadTransientFailure ? zhOutcome.failureDetail() : "");
                    return new AdapterOutcome(
                            enOutcome.documents(),
                            combinedFailure,
                            combinedDetail,
                            enOutcome.notMediaWiki(),
                            enOutcome.allFromCache() && combinedFailure == null,
                            enOutcome.provenances());
                }
                if (enOutcome.failureStatus() != null) {
                    return enOutcome;
                }
            }
            return zhOutcome;
        }

        List<String> enCandidates = buildEnglishTitleCandidates(request, descriptor);
        List<String> enUrls = toArticleUrls("minecraft.wiki", "/w/", enCandidates);
        return fetchFirstRelevantCandidate(
                enUrls,
                "Minecraft Wiki",
                "minecraft",
                "",
                request,
                deadlineEpochMs,
                cancellationToken);
    }

    /**
     * Queries a mod MediaWiki site using direct article HTML pages under the site's OWN article
     * path prefix taken from {@code siteUrl} ({@code /wiki/Main_Page} -> {@code /wiki/<Title>},
     * {@code /w/...} -> {@code /w/<Title>}). Tries at most 3 title candidates, stopping at the
     * first relevant page. When no direct article matches, sets {@code notMediaWiki = true} so
     * {@link SourceDiscoveryOrchestrator} may cleanly fall back to {@link GenericHtmlDocAdapter}
     * on the declared URL (only when {@code siteUrl} itself was not already tried and rejected).
     */
    public AdapterOutcome retrieveFromSite(
            String siteUrl,
            RetrievalRequest request,
            int maxDocsNeeded,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false, false);
        }
        URI siteUri = tryParseUri(siteUrl);
        if (siteUri == null || siteUri.getHost() == null || siteUri.getHost().isBlank()) {
            return new AdapterOutcome(List.of(), null, "", true, false);
        }

        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String modId = descriptor == null
                ? ""
                : firstNonBlank(descriptor.modId(), descriptor.namespace()).toLowerCase(Locale.ROOT);
        String modName = descriptor == null ? "" : descriptor.modName();
        String host = siteUri.getHost().toLowerCase(Locale.ROOT);
        String sourceName = "Official Wiki (" + host + ")";
        String articlePrefix = detectArticlePathPrefix(siteUri.getPath());

        List<String> candidateUrls = new ArrayList<>(MAX_CANDIDATES_PER_SITE);
        Set<String> seen = new LinkedHashSet<>();

        // If the declared URL already points to a specific non-landing article matching the subject, try it first
        String normalizedDeclared = stripFragment(siteUri);
        boolean declaredIsSpecificArticle = !PassageSelector.isLandingOrIndexUrl(normalizedDeclared, "")
                && !PassageSelector.isNonArticleMediaWikiPath(siteUri.getRawPath())
                && (siteUri.getRawQuery() == null || siteUri.getRawQuery().isEmpty())
                && declaredPathMatchesSubject(siteUri, request, descriptor);
        if (declaredIsSpecificArticle) {
            addUniqueUrl(candidateUrls, seen, normalizedDeclared);
        }

        boolean siteIsChinese = host.startsWith("zh.")
                || (descriptor != null && PassageSelector.containsCjk(descriptor.displayName())
                        && descriptor.registryId().isBlank());
        List<String> titles = new ArrayList<>();
        if (siteIsChinese) {
            titles.addAll(buildChineseTitleCandidates(request, descriptor));
        }
        // A mod wiki's hostname does not reliably indicate the language of its articles.
        if (!siteIsChinese || PassageSelector.hasSpecificObject(descriptor)) {
            titles.addAll(buildEnglishTitleCandidates(request, descriptor));
        }
        if (!siteIsChinese) {
            String localized = DocumentAliases.localizedTitle(descriptor);
            if (!localized.isEmpty()) {
                titles.add(localized);
            }
        }
        for (String title : titles) {
            if (candidateUrls.size() >= MAX_CANDIDATES_PER_SITE) {
                break;
            }
            addUniqueUrl(candidateUrls, seen, buildArticleUrl(host, articlePrefix, title));
        }

        if (candidateUrls.isEmpty()) {
            return new AdapterOutcome(List.of(), null, "", !declaredIsSpecificArticle, false);
        }

        AdapterOutcome outcome = fetchFirstRelevantCandidate(
                candidateUrls,
                sourceName,
                modId,
                modName,
                request,
                deadlineEpochMs,
                cancellationToken);
        if (!outcome.documents().isEmpty()) {
            return outcome;
        }
        // Allow fallback to GenericHtmlDocAdapter on the declared landing URL when direct article
        // guesses missed (404 or off-topic) and no hard transport/policy stop occurred.
        boolean allowLandingFallback = !declaredIsSpecificArticle
                && outcome.failureStatus() == null;
        return new AdapterOutcome(
                List.of(),
                outcome.failureStatus(),
                outcome.failureDetail(),
                allowLandingFallback,
                false,
                List.of());
    }

    /**
     * Heuristic indicating whether a URL should be routed through {@link MediaWikiSourceAdapter}.
     */
    public static boolean looksLikeMediaWikiUrl(String rawUrl) {
        URI uri = tryParseUri(rawUrl);
        if (uri == null || uri.getHost() == null || uri.getUserInfo() != null
                || !"https".equalsIgnoreCase(uri.getScheme())
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
            return false;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        return path.startsWith("/wiki/")
                || path.equals("/wiki")
                || path.startsWith("/w/")
                || path.equals("/w")
                || host.startsWith("wiki.")
                || host.contains(".wiki.")
                || host.endsWith(".wiki");
    }

    /**
     * Builds direct article HTML candidate URLs ({@code /w/<Encoded_Title>}) for vanilla
     * {@code zh.minecraft.wiki} / {@code minecraft.wiki}. Retained as a public helper for
     * backwards-compatibility and direct testing.
     */
    public static List<String> buildVanillaHtmlFallbackUrls(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (request == null) {
            return List.of();
        }
        boolean isChinese = PassageSelector.containsCjk(request.sanitizedQuery())
                || (descriptor != null && PassageSelector.containsCjk(descriptor.displayName()));
        List<String> urls = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (isChinese) {
            for (String title : buildChineseTitleCandidates(request, descriptor)) {
                addUniqueUrl(urls, seen, buildArticleUrl("zh.minecraft.wiki", "/w/", title));
            }
            for (String title : buildEnglishTitleCandidates(request, descriptor)) {
                addUniqueUrl(urls, seen, buildArticleUrl("minecraft.wiki", "/w/", title));
            }
        } else {
            for (String title : buildEnglishTitleCandidates(request, descriptor)) {
                addUniqueUrl(urls, seen, buildArticleUrl("minecraft.wiki", "/w/", title));
            }
        }
        return List.copyOf(urls);
    }

    static String detectArticlePathPrefix(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return "/wiki/";
        }
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (lower.startsWith("/wiki/") || lower.equals("/wiki")) {
            return "/wiki/";
        }
        if (lower.startsWith("/w/") || lower.equals("/w")) {
            return "/w/";
        }
        return "/wiki/";
    }

    /**
     * B2 English title candidate builder (max {@value #MAX_CANDIDATES_PER_SITE}, zero item/mechanic
     * word lists):
     * <ul>
     *   <li>With descriptor: public English names, registry path and at most one explicit article hint.</li>
     *   <li>Without descriptor: cleaned subject phrase (question words removed), followed by its
     *       parts (longest first, singularizing simple English plurals).</li>
     * </ul>
     */
    static List<String> buildEnglishTitleCandidates(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        List<String> titles = new ArrayList<>(MAX_CANDIDATES_PER_SITE);
        Set<String> seen = new LinkedHashSet<>();

        if (PassageSelector.hasSpecificObject(descriptor)) {
            String english = DocumentAliases.englishName(descriptor);
            if (!english.isEmpty()) {
                addTitleCandidate(titles, seen, Character.isUpperCase(english.charAt(0))
                        ? english.replace(' ', '_') : toWikiTitleCase(english));
            }
            String display = descriptor.displayName().trim();
            if (!display.isEmpty() && !PassageSelector.containsCjk(display)) {
                addTitleCandidate(titles, seen, toWikiTitleCase(display));
            }
            String regPath = PassageSelector.extractRegistryPathPhrase(descriptor.registryId());
            if (!regPath.isEmpty()) {
                addTitleCandidate(titles, seen, toWikiTitleCase(regPath));
            }
            if (titles.size() < MAX_CANDIDATES_PER_SITE) {
                addTitleCandidate(titles, seen, toWikiTitleCase(
                        DocumentAliases.articleHint(request.sanitizedQuery(), descriptor)));
            }
            return List.copyOf(titles);
        }

        String rawQuery = request.sanitizedQuery().trim();
        if (rawQuery.isEmpty()) {
            return List.of();
        }
        String asciiPart = PassageSelector.containsCjk(rawQuery)
                ? rawQuery.replaceAll("[^A-Za-z0-9\\s_-]+", " ").replaceAll("\\s+", " ").trim()
                : rawQuery;
        if (asciiPart.isEmpty()) {
            return List.of();
        }

        String subject = PassageSelector.stripQuestionWordsFromQuery(asciiPart);
        if (subject.isEmpty()) {
            return List.of();
        }

        // 1. Full subject phrase
        addTitleCandidate(titles, seen, toWikiTitleCase(subject));

        // 2. Parts split at spaces/question words, longest first (plus leading 2-word pair when >= 3 words)
        String[] words = subject.split("\\s+");
        if (words.length >= 3 && titles.size() < MAX_CANDIDATES_PER_SITE) {
            addTitleCandidate(titles, seen, toWikiTitleCase(words[0] + " " + words[1]));
        }
        List<String> wordParts = new ArrayList<>();
        for (String w : words) {
            String clean = w.trim();
            if (clean.length() >= 3) {
                wordParts.add(clean);
            }
        }
        wordParts.sort((a, b) -> Integer.compare(b.length(), a.length()));
        for (String part : wordParts) {
            if (titles.size() >= MAX_CANDIDATES_PER_SITE) {
                break;
            }
            String singular = PassageSelector.singularizeEnglish(part.toLowerCase(Locale.ROOT));
            addTitleCandidate(titles, seen, toWikiTitleCase(singular));
        }

        return List.copyOf(titles);
    }

    /**
     * B2 Chinese title candidate builder (max {@value #MAX_CANDIDATES_PER_SITE}, zero item/mechanic
     * word lists): splits queries around spaces and short Chinese question words, longest parts first.
     */
    static List<String> buildChineseTitleCandidates(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        List<String> titles = new ArrayList<>(MAX_CANDIDATES_PER_SITE);
        Set<String> seen = new LinkedHashSet<>();

        if (PassageSelector.hasSpecificObject(descriptor) && !descriptor.displayName().isBlank()
                && PassageSelector.containsCjk(descriptor.displayName())) {
            addTitleCandidate(titles, seen, descriptor.displayName().trim());
            return List.copyOf(titles);
        }

        String subject = PassageSelector.stripQuestionWordsFromQuery(request.sanitizedQuery());
        if (subject.isEmpty() || !PassageSelector.containsCjk(subject)) {
            return List.of();
        }

        String[] rawParts = subject.split("\\s+");
        List<String> cjkParts = new ArrayList<>();
        for (String p : rawParts) {
            String trimmed = p.trim();
            if (trimmed.length() >= 2 && PassageSelector.containsCjk(trimmed)) {
                cjkParts.add(trimmed);
            }
        }
        if (cjkParts.isEmpty()) {
            return List.of();
        }
        if (cjkParts.size() == 1) {
            addTitleCandidate(titles, seen, cjkParts.get(0));
            return List.copyOf(titles);
        }

        // Longest parts first; when 2 short parts (e.g. "村民" + "繁殖"), also try joined subject
        String joined = String.join("", cjkParts);
        if (joined.length() <= 6) {
            addTitleCandidate(titles, seen, joined);
        }
        List<String> sortedParts = new ArrayList<>(cjkParts);
        sortedParts.sort((a, b) -> Integer.compare(b.length(), a.length()));
        for (String part : sortedParts) {
            if (titles.size() >= MAX_CANDIDATES_PER_SITE) {
                break;
            }
            addTitleCandidate(titles, seen, part);
        }
        if (titles.size() < MAX_CANDIDATES_PER_SITE && joined.length() > 6) {
            addTitleCandidate(titles, seen, joined);
        }
        return List.copyOf(titles);
    }

    private AdapterOutcome fetchFirstRelevantCandidate(
            List<String> candidateUrls,
            String sourceName,
            String modId,
            String modName,
            RetrievalRequest request,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (candidateUrls == null || candidateUrls.isEmpty()) {
            return new AdapterOutcome(List.of(), null, "", false, false);
        }

        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String modVer = firstNonBlank(descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint());
        String mcVer = firstNonBlank(descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint());

        FetchOutcome.Status failureStatus = null;
        String failureDetail = "";
        boolean anyNetworkCall = false;
        int attempts = 0;
        ExternalDocumentEvidence bestWeak = null;
        PageProvenance bestWeakProv = null;
        boolean bestWeakFromCache = false;
        int bestWeakRank = Integer.MAX_VALUE;

        for (String candidateUrl : candidateUrls) {
            if (attempts >= MAX_CANDIDATES_PER_SITE) {
                break;
            }
            if (isCancelled(cancellationToken)) {
                return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false, false);
            }
            if (isTimedOut(deadlineEpochMs)) {
                if (failureStatus == null || failureStatus == FetchOutcome.Status.NOT_FOUND) {
                    failureStatus = FetchOutcome.Status.TIMEOUT;
                    failureDetail = "timeout";
                }
                break;
            }
            attempts++;

            CachedPage page = null;
            boolean fromCache = false;
            Optional<CachedPage> cached = getCachedPage(candidateUrl, modVer, mcVer);
            if (cached.isPresent()) {
                page = cached.get();
                fromCache = true;
            } else {
                anyNetworkCall = true;
                FetchOutcome outcome = fetchClient.get(candidateUrl, ACCEPT_HTML, deadlineEpochMs, cancellationToken);
                if (!outcome.isOk()) {
                    // 404 is normal on direct article guesses and starts no cooldown; try next candidate
                    if (outcome.status() == FetchOutcome.Status.NOT_FOUND) {
                        continue;
                    }
                    failureStatus = outcome.status();
                    failureDetail = outcome.detail();
                    if (isTerminalSiteStop(outcome.status())) {
                        break;
                    }
                    continue;
                }

                URI effectiveUri = outcome.finalUri() != null ? outcome.finalUri() : tryParseUri(candidateUrl);
                ExtractedDocument extracted = extractByContentType(
                        outcome.contentType(), outcome.bodyText(), effectiveUri, modName, modId);
                if (extracted == null || extracted.text().isBlank()) {
                    continue;
                }

                String displayUrl = effectiveUri != null ? stripFragment(effectiveUri) : candidateUrl;
                String title = PassageSelector.capTitle(
                        extracted.title().isEmpty() ? sourceName : extracted.title());
                page = new CachedPage(
                        sourceName,
                        displayUrl,
                        title,
                        modId,
                        extracted.versionHints().modVersion(),
                        extracted.versionHints().minecraftVersion(),
                        extracted.text(),
                        clock.millis());
                // C4: Store strictly under exact fetched URL candidateUrl (NEVER rel=canonical)
                putCachedPage(candidateUrl, modVer, mcVer, page);
                if (cacheStore != null && !extracted.sameSiteLinks().isEmpty()) {
                    cacheStore.putPageLinks(
                            CACHE_SOURCE,
                            candidateUrl,
                            modVer,
                            mcVer,
                            extracted.sameSiteLinks(),
                            ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
                }
            }

            if (page == null || page.extractedText().isBlank()) {
                continue;
            }

            String excerpt = PassageSelector.selectBestPassage(
                    page.extractedText(),
                    page.title(),
                    request.sanitizedQuery(),
                    descriptor,
                    ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
            if (excerpt.isBlank()) {
                continue;
            }

            // B3 strict relevance gate: stop at the first satisfactory page; keep best weak fallback.
            boolean landing = PassageSelector.isLandingOrIndexUrl(page.canonicalUrl(), page.title(), descriptor);
            if (!PassageSelector.isDocumentRelevant(
                    page.title(), excerpt, request.sanitizedQuery(), descriptor, landing)) {
                continue;
            }

            boolean mismatch = SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                    page.pageModVersion(), page.pageMcVersion(), page.title(), request);
            ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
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
                    page.fetchedAtMs());
            PageProvenance prov = new PageProvenance(CACHE_SOURCE, candidateUrl, page.fetchedAtMs());
            int rank = SourceDiscoveryOrchestrator.documentQualityRank(doc, request);
            if (!doc.excerpt().isBlank()
                    && SourceDiscoveryOrchestrator.isSatisfactoryRank(rank)
                    && rank < bestWeakRank) {
                FetchOutcome.Status recordedFailure =
                        (failureStatus != null && failureStatus != FetchOutcome.Status.NOT_FOUND)
                                ? failureStatus
                                : null;
                String recordedDetail = recordedFailure != null ? failureDetail : "";
                return new AdapterOutcome(
                        List.of(doc),
                        recordedFailure,
                        recordedDetail,
                        false,
                        fromCache && !anyNetworkCall && recordedFailure == null,
                        List.of(prov));
            }
            if (rank < bestWeakRank) {
                bestWeak = doc;
                bestWeakProv = prov;
                bestWeakFromCache = fromCache;
                bestWeakRank = rank;
            }
        }

        if (isCancelled(cancellationToken) || failureStatus == FetchOutcome.Status.CANCELLED) {
            String detail = (failureStatus == FetchOutcome.Status.CANCELLED && !failureDetail.isBlank())
                    ? failureDetail
                    : "cancelled";
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, detail, false, false, List.of());
        }
        if (bestWeak != null) {
            FetchOutcome.Status recordedFailure =
                    (failureStatus != null && failureStatus != FetchOutcome.Status.NOT_FOUND)
                            ? failureStatus
                            : null;
            String recordedDetail = recordedFailure != null ? failureDetail : "";
            return new AdapterOutcome(
                    List.of(bestWeak),
                    recordedFailure,
                    recordedDetail,
                    false,
                    bestWeakFromCache && !anyNetworkCall && recordedFailure == null,
                    List.of(bestWeakProv));
        }

        return new AdapterOutcome(List.of(), failureStatus, failureDetail, false, false, List.of());
    }

    private static boolean declaredPathMatchesSubject(
            URI siteUri,
            RetrievalRequest request,
            ExternalKnowledgeLookupDescriptor descriptor) {
        if (siteUri == null) {
            return false;
        }
        String lastSegment = extractNormalizedLastPathSegment(siteUri.getRawPath());
        if (lastSegment.isEmpty()) {
            return false;
        }

        if (PassageSelector.hasSpecificObject(descriptor)) {
            for (String phrase : DocumentAliases.linkTargets(request.sanitizedQuery(), descriptor)) {
                if (matchesSegmentPhraseOrWords(lastSegment, phrase, descriptor)) {
                    return true;
                }
            }
            return false;
        }

        String subject = PassageSelector.stripQuestionWordsFromQuery(request.sanitizedQuery());
        if (!subject.isEmpty() && PassageSelector.containsWholeWordIgnoreCase(lastSegment, subject)) {
            return true;
        }
        List<String> queryWords = PassageSelector.extractSubjectOrQueryContentWords(
                request.sanitizedQuery(), descriptor);
        if (queryWords.isEmpty()) {
            return false;
        }
        int required = Math.max(1, (queryWords.size() + 1) / 2);
        int matched = 0;
        for (String word : queryWords) {
            if (PassageSelector.containsWholeWordIgnoreCase(lastSegment, word)) {
                matched++;
            }
        }
        return matched >= required;
    }

    private static boolean matchesSegmentPhraseOrWords(
            String normalizedSegment,
            String subjectPhrase,
            ExternalKnowledgeLookupDescriptor descriptor) {
        if (PassageSelector.containsWholeWordIgnoreCase(normalizedSegment, subjectPhrase)) {
            return true;
        }
        List<String> words = PassageSelector.extractContentWords(subjectPhrase, descriptor, false);
        if (words.isEmpty()) {
            return false;
        }
        for (String w : words) {
            if (!PassageSelector.containsWholeWordIgnoreCase(normalizedSegment, w)) {
                return false;
            }
        }
        return true;
    }

    private static String extractNormalizedLastPathSegment(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return "";
        }
        String[] parts = rawPath.split("/");
        String last = "";
        for (int i = parts.length - 1; i >= 0; i--) {
            if (!parts[i].isEmpty()) {
                last = parts[i];
                break;
            }
        }
        if (last.isEmpty()) {
            return "";
        }
        String decoded;
        try {
            decoded = URLDecoder.decode(last.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            decoded = last;
        }
        return decoded.replaceAll("(?i)\\.(?:html?|php)$", "")
                .replace('_', ' ')
                .replace('-', ' ')
                .replaceAll("\\s+", " ")
                .trim();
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

    private static List<String> toArticleUrls(String host, String prefix, List<String> titles) {
        List<String> urls = new ArrayList<>(titles.size());
        Set<String> seen = new LinkedHashSet<>();
        for (String title : titles) {
            if (urls.size() >= MAX_CANDIDATES_PER_SITE) {
                break;
            }
            addUniqueUrl(urls, seen, buildArticleUrl(host, prefix, title));
        }
        return urls;
    }

    static String buildArticleUrl(String host, String articlePrefix, String title) {
        String safeTitle = title == null ? "" : title.trim().replace(' ', '_');
        String[] parts = safeTitle.split("/");
        StringBuilder encodedPath = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                encodedPath.append('/');
            }
            encodedPath.append(urlEncode(parts[i]));
        }
        return "https://" + host + articlePrefix + encodedPath;
    }

    static String toWikiTitleCase(String phrase) {
        if (phrase == null || phrase.isBlank()) {
            return "";
        }
        String[] parts = phrase.trim().replace('_', ' ').split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String w = parts[i].trim();
            if (w.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('_');
            }
            String low = w.toLowerCase(Locale.ROOT);
            if (i > 0 && LOWERCASE_TITLE_WORDS.contains(low)) {
                sb.append(low);
            } else {
                sb.append(Character.toUpperCase(low.charAt(0)));
                if (low.length() > 1) {
                    sb.append(low.substring(1));
                }
            }
        }
        return sb.toString();
    }

    private static void addTitleCandidate(List<String> titles, Set<String> seen, String title) {
        if (title != null && !title.isBlank() && seen.add(title.toLowerCase(Locale.ROOT))) {
            titles.add(title);
        }
    }

    private static void addUniqueUrl(List<String> urls, Set<String> seen, String url) {
        if (url != null && !url.isBlank() && seen.add(url.toLowerCase(Locale.ROOT))) {
            urls.add(url);
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static boolean isHardAbortStatus(FetchOutcome.Status status) {
        return status == FetchOutcome.Status.CANCELLED
                || status == FetchOutcome.Status.TIMEOUT
                || status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED;
    }

    private static boolean isTerminalSiteStop(FetchOutcome.Status status) {
        return isHardAbortStatus(status)
                || status == FetchOutcome.Status.RATE_LIMITED
                || status == FetchOutcome.Status.OFFLINE_OR_IO
                || status == FetchOutcome.Status.BLOCKED_BOT_CHALLENGE
                || status == FetchOutcome.Status.BLOCKED_ROBOTS
                || status == FetchOutcome.Status.BLOCKED_POLICY;
    }

    private Optional<CachedPage> getCachedPage(String exactUrl, String modVer, String mcVer) {
        if (cacheStore == null) {
            return Optional.empty();
        }
        return cacheStore.getPage(CACHE_SOURCE, exactUrl, modVer, mcVer);
    }

    private void putCachedPage(String exactUrl, String modVer, String mcVer, CachedPage page) {
        if (cacheStore != null && page != null && !page.extractedText().isBlank()) {
            cacheStore.putPage(
                    CACHE_SOURCE, exactUrl, modVer, mcVer, page, ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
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
}
