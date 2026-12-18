package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generic MediaWiki API adapter handling both Official Minecraft Wiki
 * ({@code zh.minecraft.wiki} / {@code minecraft.wiki}) and arbitrary mod MediaWiki instances
 * ({@code /w/api.php} or {@code /api.php}) with zero per-mod hardcoding.
 */
public final class MediaWikiSourceAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaWikiSourceAdapter.class);

    public static final String VANILLA_EN_API = "https://minecraft.wiki/api.php";
    public static final String VANILLA_ZH_API = "https://zh.minecraft.wiki/api.php";

    private static final String CACHE_SOURCE = "mediawiki";
    private static final String ACCEPT_JSON = "application/json";
    private static final int SEARCH_LIMIT = 3;
    private static final Set<String> LOWERCASE_TITLE_WORDS = Set.of(
            "a", "an", "and", "as", "at", "by", "for", "from", "in", "into", "of", "on", "or", "the", "to", "with");
    private static final Set<String> ENGLISH_QUERY_TRAILING_QUALIFIERS = Set.of(
            "usage", "use", "used", "work", "works", "guide", "wiki", "recipe", "recipes",
            "craft", "crafting", "mechanic", "mechanics", "tutorial", "tips", "mode",
            "subtract", "subtraction", "compare", "comparison", "power", "energy", "info",
            "minecraft", "vanilla", "setup", "automate", "automation");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;

    public record AdapterOutcome(
            List<ExternalDocumentEvidence> documents,
            FetchOutcome.Status failureStatus,
            String failureDetail,
            boolean notMediaWiki,
            boolean allFromCache) {

        public AdapterOutcome {
            documents = documents == null ? List.of() : List.copyOf(documents);
            failureDetail = failureDetail == null ? "" : failureDetail.trim();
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
     * Retrieves vanilla Minecraft documentation from {@code zh.minecraft.wiki} (first for Chinese
     * queries, falling back to {@code minecraft.wiki}) or {@code minecraft.wiki} (for non-Chinese
     * queries).
     */
    public AdapterOutcome retrieveVanilla(
            RetrievalRequest request,
            int maxDocsNeeded,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false, false);
        }
        int cap = Math.max(1, maxDocsNeeded);
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        boolean isChinese = PassageSelector.containsCjk(request.sanitizedQuery())
                || (descriptor != null && PassageSelector.containsCjk(descriptor.displayName()));

        if (isChinese) {
            String zhQuery = buildSearchQuery(request, descriptor, true);
            AdapterOutcome zhOutcome = queryMediaWikiEndpoint(
                    VANILLA_ZH_API,
                    "Minecraft Wiki (zh)",
                    "minecraft",
                    "",
                    zhQuery,
                    "",
                    request,
                    cap,
                    deadlineEpochMs,
                    cancellationToken);
            if (!zhOutcome.documents().isEmpty()
                    || zhOutcome.failureStatus() == FetchOutcome.Status.CANCELLED) {
                return zhOutcome;
            }
            if (isTimedOut(deadlineEpochMs) || isCancelled(cancellationToken)) {
                return zhOutcome;
            }

            // Fallback to English minecraft.wiki when zh.minecraft.wiki returns no results or is unavailable
            String enQuery = buildEnglishFallbackQuery(request, descriptor);
            if (!enQuery.isBlank()) {
                AdapterOutcome enOutcome = queryMediaWikiEndpoint(
                        VANILLA_EN_API,
                        "Minecraft Wiki",
                        "minecraft",
                        "",
                        enQuery,
                        "",
                        request,
                        cap,
                        deadlineEpochMs,
                        cancellationToken);
                if (!enOutcome.documents().isEmpty()) {
                    return enOutcome;
                }
                if (enOutcome.failureStatus() != null) {
                    return enOutcome;
                }
            }
            return zhOutcome;
        }

        String enQuery = buildSearchQuery(request, descriptor, false);
        return queryMediaWikiEndpoint(
                VANILLA_EN_API,
                "Minecraft Wiki",
                "minecraft",
                "",
                enQuery,
                "",
                request,
                cap,
                deadlineEpochMs,
                cancellationToken);
    }

    /**
     * Queries an arbitrary mod MediaWiki site, probing {@code /w/api.php} or {@code /api.php}
     * according to the site URL path. If the site returns 404 or non-JSON/non-MediaWiki content,
     * returns {@code notMediaWiki == true} cleanly so {@link GenericHtmlDocAdapter} can handle it.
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

        int cap = Math.max(1, maxDocsNeeded);
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String modId = descriptor == null
                ? ""
                : firstNonBlank(descriptor.modId(), descriptor.namespace()).toLowerCase(Locale.ROOT);
        String modName = descriptor == null ? "" : descriptor.modName();
        String host = siteUri.getHost().toLowerCase(Locale.ROOT);
        String sourceName = "Official Wiki (" + host + ")";
        String searchQuery = buildSearchQuery(request, descriptor, false);
        String directTitle = extractDirectArticleTitle(siteUri.getPath());

        List<String> apiEndpoints = detectApiEndpoints(siteUri);
        boolean sawNotMediaWiki = false;
        FetchOutcome.Status lastFailure = null;
        String lastDetail = "";

        for (String endpoint : apiEndpoints) {
            if (isCancelled(cancellationToken)) {
                return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false, false);
            }
            if (isTimedOut(deadlineEpochMs)) {
                return new AdapterOutcome(List.of(), FetchOutcome.Status.TIMEOUT, "timeout", false, false);
            }
            AdapterOutcome outcome = queryMediaWikiEndpoint(
                    endpoint,
                    sourceName,
                    modId,
                    modName,
                    searchQuery,
                    directTitle,
                    request,
                    cap,
                    deadlineEpochMs,
                    cancellationToken);
            if (!outcome.documents().isEmpty()) {
                return outcome;
            }
            if (outcome.notMediaWiki()) {
                sawNotMediaWiki = true;
                continue;
            }
            if (outcome.failureStatus() != null) {
                lastFailure = outcome.failureStatus();
                lastDetail = outcome.failureDetail();
                if (isTerminalFailure(outcome.failureStatus())) {
                    return outcome;
                }
            } else {
                // Valid MediaWiki API responded cleanly with zero matches; do not probe a second endpoint
                return new AdapterOutcome(List.of(), null, "", false, false);
            }
        }

        return new AdapterOutcome(List.of(), lastFailure, lastDetail, sawNotMediaWiki && lastFailure == null, false);
    }

    /**
     * Builds robots-compliant direct article HTML fallback URLs ({@code /w/<Encoded_Title>}) for
     * vanilla {@code zh.minecraft.wiki} / {@code minecraft.wiki} when {@code /api.php} is
     * disallowed by {@code robots.txt}. Never bypasses {@code robots.txt}: every returned URL is
     * fetched through {@link GenericHtmlDocAdapter} / {@link ExternalFetchClient}.
     */
    public static List<String> buildVanillaHtmlFallbackUrls(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (request == null) {
            return List.of();
        }
        boolean isChinese = PassageSelector.containsCjk(request.sanitizedQuery())
                || (descriptor != null && PassageSelector.containsCjk(descriptor.displayName()));

        List<String> urls = new ArrayList<>(3);
        Set<String> seen = new LinkedHashSet<>();

        if (isChinese) {
            String zhTitle = deriveChineseWikiArticleTitle(request, descriptor);
            if (!zhTitle.isEmpty()) {
                addUniqueUrl(urls, seen, buildDirectWikiArticleUrl("zh.minecraft.wiki", zhTitle));
            }
            for (String enTitle : deriveEnglishWikiArticleTitles(request, descriptor)) {
                addUniqueUrl(urls, seen, buildDirectWikiArticleUrl("minecraft.wiki", enTitle));
                if (urls.size() >= 3) {
                    break;
                }
            }
        } else {
            for (String enTitle : deriveEnglishWikiArticleTitles(request, descriptor)) {
                addUniqueUrl(urls, seen, buildDirectWikiArticleUrl("minecraft.wiki", enTitle));
                if (urls.size() >= 2) {
                    break;
                }
            }
        }
        return List.copyOf(urls);
    }

    static String buildDirectWikiArticleUrl(String host, String title) {
        String safeTitle = title == null ? "" : title.trim().replace(' ', '_');
        String[] parts = safeTitle.split("/");
        StringBuilder encodedPath = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                encodedPath.append('/');
            }
            encodedPath.append(urlEncode(parts[i]));
        }
        return "https://" + host + "/w/" + encodedPath;
    }

    private static void addUniqueUrl(List<String> urls, Set<String> seen, String url) {
        if (url != null && !url.isBlank() && seen.add(url.toLowerCase(Locale.ROOT))) {
            urls.add(url);
        }
    }

    private static String deriveChineseWikiArticleTitle(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor != null && !descriptor.displayName().isBlank()
                && PassageSelector.containsCjk(descriptor.displayName())) {
            return descriptor.displayName().trim();
        }
        String raw = request.sanitizedQuery().trim();
        if (raw.isEmpty()) {
            return "";
        }
        String cleaned = raw.replaceAll("[?？!！。，,、:：;；\"'“”‘’()（）\\[\\]【】]+", " ").trim();
        cleaned = cleaned.replaceAll(
                "(?:怎么用|怎么合成|怎么制作|怎么获得|怎么算|怎么做|怎么玩|如何用|如何使用|如何合成|如何制作|如何获得|"
                        + "是什么|有什么用|的作用|的用法|减法模式|比较模式|工作原理|机制|用法|攻略|教程|配方|合成|怎么|如何|为什么|请问|一下|吗|呢)$",
                "").trim();
        cleaned = cleaned.replaceAll("^(?:我的世界|minecraft|mc|原版)\\s*", "").trim();
        // If whitespace separates topic from extra question words, keep the leading CJK subject
        if (cleaned.contains(" ")) {
            String firstPart = cleaned.split("\\s+")[0].trim();
            if (PassageSelector.containsCjk(firstPart) && firstPart.length() >= 2) {
                cleaned = firstPart;
            }
        }
        if (cleaned.endsWith("的") && cleaned.length() > 2) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        return PassageSelector.containsCjk(cleaned) ? cleaned : "";
    }

    private static List<String> deriveEnglishWikiArticleTitles(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        List<String> titles = new ArrayList<>(2);
        Set<String> seen = new LinkedHashSet<>();

        if (descriptor != null) {
            String display = descriptor.displayName().trim();
            if (!display.isEmpty() && !PassageSelector.containsCjk(display)) {
                addTitleCandidate(titles, seen, toWikiTitleCase(display));
            }
            String regPath = extractRegistryPathPhrase(descriptor.registryId());
            if (!regPath.isEmpty()) {
                addTitleCandidate(titles, seen, toWikiTitleCase(regPath));
            }
        }

        String rawQuery = request.sanitizedQuery().trim();
        if (!rawQuery.isEmpty() && !PassageSelector.containsCjk(rawQuery)) {
            String cleaned = cleanEnglishQueryForTitle(rawQuery);
            if (!cleaned.isEmpty()) {
                String trimmedQualifiers = stripTrailingQualifiers(cleaned);
                if (!trimmedQualifiers.isEmpty() && !trimmedQualifiers.equalsIgnoreCase(cleaned)) {
                    addTitleCandidate(titles, seen, toWikiTitleCase(trimmedQualifiers));
                }
                addTitleCandidate(titles, seen, toWikiTitleCase(cleaned));
            }
        } else if (titles.isEmpty() && !rawQuery.isEmpty()) {
            String asciiOnly = rawQuery.replaceAll("[^A-Za-z0-9\\s_-]+", " ").replaceAll("\\s+", " ").trim();
            if (asciiOnly.length() >= 3) {
                addTitleCandidate(titles, seen, toWikiTitleCase(cleanEnglishQueryForTitle(asciiOnly)));
            }
        }
        return titles;
    }

    private static void addTitleCandidate(List<String> titles, Set<String> seen, String title) {
        if (title != null && !title.isBlank() && seen.add(title.toLowerCase(Locale.ROOT))) {
            titles.add(title);
        }
    }

    private static String cleanEnglishQueryForTitle(String raw) {
        String s = raw.replaceAll("[?!.,:;\"'()\\[\\]{}]+", " ").replace('_', ' ').replaceAll("\\s+", " ").trim();
        s = s.replaceAll("(?i)^(?:how\\s+(?:to|do|does|can)\\s+|what\\s+(?:is|are|does|do)\\s+|where\\s+(?:to|do|does|can)\\s+|why\\s+(?:do|does)\\s+)", "");
        s = s.replaceAll("(?i)^(?:a|an|the|use|using|craft|crafting|make|making|get|getting)\\s+", "");
        s = s.replaceAll("(?i)^(?:minecraft|vanilla)\\s+", "");
        s = s.replaceAll("(?i)\\s+(?:in\\s+minecraft|minecraft|work|works|used\\s+for|mean)$", "");
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String stripTrailingQualifiers(String cleaned) {
        String[] words = cleaned.split("\\s+");
        int end = words.length;
        while (end > 1 && ENGLISH_QUERY_TRAILING_QUALIFIERS.contains(words[end - 1].toLowerCase(Locale.ROOT))) {
            end--;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(words[i]);
        }
        return sb.toString().trim();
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

    /**
     * Heuristic indicating whether a URL is worth probing as a MediaWiki site before falling back
     * to {@link GenericHtmlDocAdapter}.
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
        return path.endsWith("/api.php")
                || path.endsWith("/index.php")
                || path.startsWith("/wiki/")
                || path.equals("/wiki")
                || path.startsWith("/w/")
                || host.startsWith("wiki.")
                || host.contains(".wiki.")
                || host.endsWith(".wiki");
    }

    static List<String> detectApiEndpoints(URI siteUri) {
        String scheme = siteUri.getScheme() == null ? "https" : siteUri.getScheme().toLowerCase(Locale.ROOT);
        String host = siteUri.getHost().toLowerCase(Locale.ROOT);
        String portSuffix = (siteUri.getPort() > 0 && siteUri.getPort() != 443)
                ? (":" + siteUri.getPort())
                : "";
        String base = scheme + "://" + host + portSuffix;
        String path = siteUri.getPath() == null ? "" : siteUri.getPath();
        String lowerPath = path.toLowerCase(Locale.ROOT);

        if (lowerPath.endsWith("/api.php")) {
            return List.of(base + path);
        }
        List<String> candidates = new ArrayList<>(2);
        if (lowerPath.startsWith("/w/") || lowerPath.startsWith("/wiki/") || lowerPath.equals("/wiki")) {
            candidates.add(base + "/w/api.php");
            candidates.add(base + "/api.php");
        } else if (host.startsWith("wiki.")) {
            candidates.add(base + "/w/api.php");
            candidates.add(base + "/api.php");
        } else {
            candidates.add(base + "/api.php");
            candidates.add(base + "/w/api.php");
        }
        return List.copyOf(candidates);
    }

    private AdapterOutcome queryMediaWikiEndpoint(
            String apiEndpoint,
            String sourceName,
            String modId,
            String modName,
            String searchQuery,
            String directArticleTitle,
            RetrievalRequest request,
            int maxDocsNeeded,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        URI apiUri = tryParseUri(apiEndpoint);
        if (apiUri == null || apiUri.getHost() == null) {
            return new AdapterOutcome(List.of(), null, "", true, false);
        }
        String host = apiUri.getHost().toLowerCase(Locale.ROOT);
        ExternalKnowledgeLookupDescriptor descriptor = request.lookupDescriptorOrNull();
        String modVer = firstNonBlank(descriptor == null ? "" : descriptor.modVersion(),
                request.installedModVersionHint());
        String mcVer = firstNonBlank(descriptor == null ? "" : descriptor.minecraftVersion(),
                request.minecraftVersionHint());

        List<String> candidateTitles = new ArrayList<>();
        if (directArticleTitle != null && !directArticleTitle.isBlank()
                && !isGenericMainPageTitle(directArticleTitle)) {
            candidateTitles.add(directArticleTitle);
        }

        boolean ranSearch = false;
        if (candidateTitles.isEmpty() || candidateTitles.size() < maxDocsNeeded) {
            if (searchQuery != null && !searchQuery.isBlank()) {
                ranSearch = true;
                String searchUrl = apiEndpoint
                        + "?action=query&list=search&srsearch=" + urlEncode(searchQuery)
                        + "&srlimit=" + SEARCH_LIMIT
                        + "&format=json&utf8=1";
                FetchOutcome searchOutcome = fetchClient.get(
                        searchUrl, ACCEPT_JSON, deadlineEpochMs, cancellationToken);
                if (!searchOutcome.isOk()) {
                    if (isNotMediaWikiFetchOutcome(searchOutcome)) {
                        return new AdapterOutcome(List.of(), null, "", true, false);
                    }
                    return new AdapterOutcome(
                            List.of(), searchOutcome.status(), searchOutcome.detail(), false, false);
                }

                SearchParseResult parsed = parseSearchResponse(searchOutcome.bodyText());
                if (parsed.notMediaWiki) {
                    return new AdapterOutcome(List.of(), null, "", true, false);
                }
                if (parsed.apiErrorStatus != null) {
                    return new AdapterOutcome(
                            List.of(), parsed.apiErrorStatus, parsed.apiErrorDetail, false, false);
                }
                for (String title : parsed.titles) {
                    if (!containsIgnoreCase(candidateTitles, title)) {
                        candidateTitles.add(title);
                    }
                }
            }
        }

        if (candidateTitles.isEmpty()) {
            return new AdapterOutcome(List.of(), null, "", !ranSearch, false);
        }

        // Check page cache first for each candidate title; batch-fetch only uncached titles
        Map<String, CachedPage> resolvedPages = new LinkedHashMap<>();
        List<String> titlesToFetch = new ArrayList<>();
        int fetchBudget = Math.min(candidateTitles.size(), Math.max(maxDocsNeeded, SEARCH_LIMIT));
        int cacheHits = 0;
        for (int i = 0; i < fetchBudget; i++) {
            String title = candidateTitles.get(i);
            String canonicalKey = buildCanonicalWikiUrl(host, title);
            Optional<CachedPage> cached = getCachedPage(canonicalKey, modVer, mcVer);
            if (cached.isPresent()) {
                resolvedPages.put(title.toLowerCase(Locale.ROOT), cached.get());
                cacheHits++;
            } else {
                titlesToFetch.add(title);
            }
        }

        boolean didNetworkExtract = false;
        if (!titlesToFetch.isEmpty() && resolvedPages.size() < maxDocsNeeded) {
            if (isCancelled(cancellationToken)) {
                return new AdapterOutcome(List.of(), FetchOutcome.Status.CANCELLED, "cancelled", false, false);
            }
            if (isTimedOut(deadlineEpochMs)) {
                if (resolvedPages.isEmpty()) {
                    return new AdapterOutcome(List.of(), FetchOutcome.Status.TIMEOUT, "timeout", false, false);
                }
            } else {
                didNetworkExtract = true;
                String encodedTitles = encodeJoinedTitles(titlesToFetch);
                String extractUrl = apiEndpoint
                        + "?action=query&prop=extracts&explaintext=1&redirects=1&titles=" + encodedTitles
                        + "&format=json&utf8=1";
                FetchOutcome extractOutcome = fetchClient.get(
                        extractUrl, ACCEPT_JSON, deadlineEpochMs, cancellationToken);
                if (!extractOutcome.isOk()) {
                    if (resolvedPages.isEmpty()) {
                        if (isNotMediaWikiFetchOutcome(extractOutcome)) {
                            return new AdapterOutcome(List.of(), null, "", true, false);
                        }
                        return new AdapterOutcome(
                                List.of(), extractOutcome.status(), extractOutcome.detail(), false, false);
                    }
                } else {
                    ExtractParseResult extracted = parseExtractsResponse(
                            extractOutcome.bodyText(), host, sourceName, modId, modName);
                    if (extracted.notMediaWiki && resolvedPages.isEmpty()) {
                        return new AdapterOutcome(List.of(), null, "", true, false);
                    }
                    if (extracted.apiErrorStatus != null && resolvedPages.isEmpty()) {
                        return new AdapterOutcome(
                                List.of(), extracted.apiErrorStatus, extracted.apiErrorDetail, false, false);
                    }
                    for (CachedPage page : extracted.pages) {
                        putCachedPage(page.canonicalUrl(), modVer, mcVer, page);
                        // Also index under original requested title if MediaWiki resolved a redirect
                        resolvedPages.putIfAbsent(page.title().toLowerCase(Locale.ROOT), page);
                    }
                    for (Map.Entry<String, String> redirect : extracted.redirectMap.entrySet()) {
                        CachedPage targetPage = resolvedPages.get(redirect.getValue().toLowerCase(Locale.ROOT));
                        if (targetPage != null) {
                            resolvedPages.putIfAbsent(redirect.getKey().toLowerCase(Locale.ROOT), targetPage);
                        }
                    }
                }
            }
        }

        // Assemble final documents preserving search rank order, deduplicated by canonical URL
        List<ExternalDocumentEvidence> docs = new ArrayList<>();
        Set<String> seenCanonicalUrls = new LinkedHashSet<>();

        for (String title : candidateTitles) {
            if (docs.size() >= maxDocsNeeded) {
                break;
            }
            CachedPage page = resolvedPages.get(title.toLowerCase(Locale.ROOT));
            if (page != null) {
                addEvidenceFromPage(page, request, docs, seenCanonicalUrls);
            }
        }
        // Include any redirected/normalized page whose title differed from the query string
        for (CachedPage page : resolvedPages.values()) {
            if (docs.size() >= maxDocsNeeded) {
                break;
            }
            addEvidenceFromPage(page, request, docs, seenCanonicalUrls);
        }

        boolean allFromCache = !docs.isEmpty() && !ranSearch && !didNetworkExtract && cacheHits > 0;
        return new AdapterOutcome(docs, null, "", false, allFromCache);
    }

    private record SearchParseResult(
            List<String> titles,
            boolean notMediaWiki,
            FetchOutcome.Status apiErrorStatus,
            String apiErrorDetail) {}

    private static SearchParseResult parseSearchResponse(String jsonBody) {
        if (jsonBody == null || jsonBody.isBlank()) {
            return new SearchParseResult(List.of(), true, null, "");
        }
        JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(jsonBody);
            if (!el.isJsonObject()) {
                return new SearchParseResult(List.of(), true, null, "");
            }
            root = el.getAsJsonObject();
        } catch (JsonSyntaxException ex) {
            return new SearchParseResult(List.of(), true, null, "");
        }

        if (root.has("error") && root.get("error").isJsonObject()) {
            JsonObject err = root.getAsJsonObject("error");
            String code = getStringField(err, "code");
            return new SearchParseResult(List.of(), false, mapMediaWikiError(code), "mediawiki:" + code);
        }

        if (!root.has("query") && !root.has("batchcomplete") && !root.has("continue")) {
            return new SearchParseResult(List.of(), true, null, "");
        }

        List<String> titles = new ArrayList<>();
        if (root.has("query") && root.get("query").isJsonObject()) {
            JsonObject query = root.getAsJsonObject("query");
            if (query.has("search") && query.get("search").isJsonArray()) {
                JsonArray arr = query.getAsJsonArray("search");
                for (JsonElement item : arr) {
                    if (item != null && item.isJsonObject()) {
                        String title = getStringField(item.getAsJsonObject(), "title");
                        if (!title.isEmpty() && !titles.contains(title)) {
                            titles.add(title);
                        }
                    }
                }
            }
        }
        return new SearchParseResult(titles, false, null, "");
    }

    private record ExtractParseResult(
            List<CachedPage> pages,
            Map<String, String> redirectMap,
            boolean notMediaWiki,
            FetchOutcome.Status apiErrorStatus,
            String apiErrorDetail) {}

    private ExtractParseResult parseExtractsResponse(
            String jsonBody,
            String host,
            String sourceName,
            String modId,
            String modName) {
        if (jsonBody == null || jsonBody.isBlank()) {
            return new ExtractParseResult(List.of(), Map.of(), true, null, "");
        }
        JsonObject root;
        try {
            JsonElement el = JsonParser.parseString(jsonBody);
            if (!el.isJsonObject()) {
                return new ExtractParseResult(List.of(), Map.of(), true, null, "");
            }
            root = el.getAsJsonObject();
        } catch (JsonSyntaxException ex) {
            return new ExtractParseResult(List.of(), Map.of(), true, null, "");
        }

        if (root.has("error") && root.get("error").isJsonObject()) {
            JsonObject err = root.getAsJsonObject("error");
            String code = getStringField(err, "code");
            return new ExtractParseResult(List.of(), Map.of(), false, mapMediaWikiError(code), "mediawiki:" + code);
        }

        if (!root.has("query") || !root.get("query").isJsonObject()) {
            return new ExtractParseResult(List.of(), Map.of(), !root.has("batchcomplete"), null, "");
        }

        JsonObject query = root.getAsJsonObject("query");
        Map<String, String> redirectMap = new LinkedHashMap<>();
        readRedirectArray(query, "normalized", redirectMap);
        readRedirectArray(query, "redirects", redirectMap);

        List<JsonObject> pageObjects = new ArrayList<>();
        if (query.has("pages")) {
            JsonElement pagesEl = query.get("pages");
            if (pagesEl.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : pagesEl.getAsJsonObject().entrySet()) {
                    if (entry.getValue() != null && entry.getValue().isJsonObject()) {
                        pageObjects.add(entry.getValue().getAsJsonObject());
                    }
                }
            } else if (pagesEl.isJsonArray()) {
                for (JsonElement elem : pagesEl.getAsJsonArray()) {
                    if (elem != null && elem.isJsonObject()) {
                        pageObjects.add(elem.getAsJsonObject());
                    }
                }
            }
        }

        List<CachedPage> pages = new ArrayList<>();
        for (JsonObject pageObj : pageObjects) {
            if (isMissingPage(pageObj)) {
                continue;
            }
            String title = getStringField(pageObj, "title");
            String rawExtract = getStringField(pageObj, "extract");
            if (rawExtract.isBlank()) {
                continue;
            }
            String fullUrl = getStringField(pageObj, "fullurl");
            String canonicalUrl = fullUrl.startsWith("https://")
                    ? fullUrl
                    : buildCanonicalWikiUrl(host, title);
            URI baseUri = tryParseUri(canonicalUrl);

            ExtractedDocument extracted = TextAndHtmlExtractor.extractPlainText(
                    rawExtract, title, baseUri, modName, modId);
            if (extracted.text().isBlank()) {
                continue;
            }
            pages.add(new CachedPage(
                    sourceName,
                    canonicalUrl,
                    extracted.title().isEmpty() ? title : extracted.title(),
                    modId,
                    extracted.versionHints().modVersion(),
                    extracted.versionHints().minecraftVersion(),
                    extracted.text(),
                    clock.millis()));
        }

        return new ExtractParseResult(pages, redirectMap, false, null, "");
    }

    private void addEvidenceFromPage(
            CachedPage page,
            RetrievalRequest request,
            List<ExternalDocumentEvidence> out,
            Set<String> seenCanonicalUrls) {
        if (page == null || page.extractedText().isBlank()) {
            return;
        }
        String normUrl = page.canonicalUrl().toLowerCase(Locale.ROOT);
        if (!normUrl.isEmpty() && !seenCanonicalUrls.add(normUrl)) {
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

    private static void readRedirectArray(
            JsonObject query, String field, Map<String, String> redirectMap) {
        if (!query.has(field) || !query.get(field).isJsonArray()) {
            return;
        }
        for (JsonElement el : query.getAsJsonArray(field)) {
            if (el != null && el.isJsonObject()) {
                JsonObject obj = el.getAsJsonObject();
                String from = getStringField(obj, "from");
                String to = getStringField(obj, "to");
                if (!from.isEmpty() && !to.isEmpty()) {
                    redirectMap.put(from, to);
                }
            }
        }
    }

    private static boolean isMissingPage(JsonObject pageObj) {
        if (!pageObj.has("missing")) {
            return false;
        }
        JsonElement el = pageObj.get("missing");
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()) {
            return el.getAsBoolean();
        }
        // In MediaWiki formatversion=1, "missing": "" signals a missing page
        return true;
    }

    private static String buildSearchQuery(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor, boolean preferCjk) {
        String sanitized = request.sanitizedQuery().trim();
        if (descriptor != null) {
            String displayName = descriptor.displayName().trim();
            String regPath = extractRegistryPathPhrase(descriptor.registryId());
            if (preferCjk && !displayName.isEmpty() && PassageSelector.containsCjk(displayName)) {
                if (sanitized.isEmpty() || !sanitized.contains(displayName)) {
                    return displayName;
                }
            }
            if (!preferCjk && !regPath.isEmpty() && PassageSelector.containsCjk(sanitized)) {
                // Modded English wiki queried with a Chinese question: search English item/block name
                return regPath;
            }
            if (sanitized.isEmpty()) {
                return firstNonBlank(displayName, regPath);
            }
        }
        return sanitized;
    }

    private static String buildEnglishFallbackQuery(
            RetrievalRequest request, ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor != null) {
            String regPath = extractRegistryPathPhrase(descriptor.registryId());
            if (!regPath.isEmpty()) {
                return regPath;
            }
            String display = descriptor.displayName().trim();
            if (!display.isEmpty() && !PassageSelector.containsCjk(display)) {
                return display;
            }
        }
        String raw = request.sanitizedQuery();
        String asciiOnly = raw.replaceAll("[^A-Za-z0-9\\s_-]+", " ").replaceAll("\\s+", " ").trim();
        return asciiOnly.isEmpty() ? raw : asciiOnly;
    }

    private static String extractRegistryPathPhrase(String registryId) {
        if (registryId == null || registryId.isBlank()) {
            return "";
        }
        int colon = registryId.indexOf(':');
        String path = colon >= 0 ? registryId.substring(colon + 1) : registryId;
        return path.replace('_', ' ').replace('/', ' ').replace('-', ' ').trim();
    }

    private static String extractDirectArticleTitle(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return "";
        }
        String marker = "/wiki/";
        int idx = rawPath.toLowerCase(Locale.ROOT).indexOf(marker);
        if (idx < 0) {
            return "";
        }
        String tail = rawPath.substring(idx + marker.length());
        if (tail.isBlank() || tail.endsWith("/")) {
            return "";
        }
        try {
            String decoded = URLDecoder.decode(tail, StandardCharsets.UTF_8);
            return decoded.replace('_', ' ').trim();
        } catch (IllegalArgumentException ex) {
            return tail.replace('_', ' ').trim();
        }
    }

    private static boolean isGenericMainPageTitle(String title) {
        String low = title.trim().toLowerCase(Locale.ROOT);
        return low.equals("main page") || low.equals("home") || low.equals("index")
                || low.equals("minecraft wiki") || low.equals("首页");
    }

    static String buildCanonicalWikiUrl(String host, String title) {
        String safeTitle = title == null ? "" : title.trim().replace(' ', '_');
        String[] parts = safeTitle.split("/");
        StringBuilder encodedPath = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                encodedPath.append('/');
            }
            encodedPath.append(urlEncode(parts[i]));
        }
        return "https://" + host + "/wiki/" + encodedPath;
    }

    private static String encodeJoinedTitles(List<String> titles) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < titles.size(); i++) {
            if (i > 0) {
                sb.append("%7C");
            }
            sb.append(urlEncode(titles.get(i)));
        }
        return sb.toString();
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static FetchOutcome.Status mapMediaWikiError(String code) {
        String low = code == null ? "" : code.toLowerCase(Locale.ROOT);
        if (low.contains("maxlag") || low.contains("ratelimit")) {
            return FetchOutcome.Status.RATE_LIMITED;
        }
        return FetchOutcome.Status.HTTP_ERROR;
    }

    private static boolean isNotMediaWikiFetchOutcome(FetchOutcome outcome) {
        if (outcome == null) {
            return false;
        }
        return outcome.status() == FetchOutcome.Status.NOT_FOUND
                || outcome.status() == FetchOutcome.Status.BAD_CONTENT_TYPE
                || (outcome.status() == FetchOutcome.Status.HTTP_ERROR && outcome.httpStatus() == 405);
    }

    private static boolean isTerminalFailure(FetchOutcome.Status status) {
        return status == FetchOutcome.Status.CANCELLED
                || status == FetchOutcome.Status.TIMEOUT
                || status == FetchOutcome.Status.RATE_LIMITED
                || status == FetchOutcome.Status.OFFLINE_OR_IO
                || status == FetchOutcome.Status.BLOCKED_BOT_CHALLENGE
                || status == FetchOutcome.Status.BLOCKED_ROBOTS
                || status == FetchOutcome.Status.BLOCKED_POLICY;
    }

    private Optional<CachedPage> getCachedPage(String canonicalUrl, String modVer, String mcVer) {
        if (cacheStore == null) {
            return Optional.empty();
        }
        return cacheStore.getPage(CACHE_SOURCE, canonicalUrl, modVer, mcVer);
    }

    private void putCachedPage(String canonicalUrl, String modVer, String mcVer, CachedPage page) {
        if (cacheStore != null && page != null && !page.extractedText().isBlank()) {
            cacheStore.putPage(
                    CACHE_SOURCE, canonicalUrl, modVer, mcVer, page, ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS);
        }
    }

    private static String buildDocId(String canonicalUrl) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((canonicalUrl == null ? "" : canonicalUrl).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(18);
            hex.append("ext-wiki-");
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (Exception ex) {
            return "ext-wiki-" + Integer.toHexString(Objects.hashCode(canonicalUrl));
        }
    }

    private static boolean containsIgnoreCase(List<String> list, String value) {
        for (String existing : list) {
            if (existing.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    private static String getStringField(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        JsonElement el = obj.get(key);
        return el.isJsonPrimitive() ? el.getAsString().trim() : "";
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
