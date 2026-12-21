package com.aria.companion.external;

import com.aria.companion.external.ExternalCacheStore.CachedModIdentity;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.net.URI;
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
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Local-only Modrinth API v2 metadata resolver for discovering confirmed official documentation
 * links ({@code wiki_url}, {@code source_url}, {@code issues_url}) of installed mods.
 *
 * <p>Hard invariants (B7):
 * <ul>
 *   <li>Confirmed ONLY when: (slug/title matches normalized {@code modId}/{@code modName}, OR
 *       declared {@code modrinth.com/mod/<slug>} matches) AND NO conflicting code-host repository
 *       is declared AND EITHER ({@code loader} AND {@code mcVersion} BOTH match) OR (a declared URL
 *       and a project URL point to the SAME {@code owner/repo} on a code host: {@code github.com},
 *       {@code gitlab.com}, {@code codeberg.org}, {@code bitbucket.org}, {@code gitea.*}).</li>
 *   <li>Community hosts ({@code discord.gg}, {@code curseforge.com}, etc.) NEVER count as a shared
 *       confirmation URL.</li>
 *   <li>Modrinth {@code body} and {@code description} text are NEVER extracted, cached, or returned
 *       as an {@link com.aria.companion.protocol.ExternalDocumentEvidence}.</li>
 * </ul>
 */
public final class ModrinthIdentityResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModrinthIdentityResolver.class);

    private static final String MODRINTH_API_BASE = "https://api.modrinth.com/v2";
    private static final String ACCEPT_JSON = "application/json";
    private static final Pattern VALID_SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,63}$");
    // InstalledModMetadataCapture appends the loader version and optionally a language provider.
    private static final String LANGUAGE = "(?!(?:neoforge|forge|fabric|quilt)\\b)[a-z][a-z0-9_.-]*";
    private static final Pattern LOADER_LABEL = Pattern.compile(
            "(neoforge|forge|fabric|quilt)(?:-[0-9]+(?:\\.[0-9]+){1,3}(?:-(?:alpha|beta|rc)[0-9]*)?)?"
                    + "(?: \\(" + LANGUAGE + "\\)|/" + LANGUAGE + ")?");
    private static final Pattern NON_ALNUM_PATTERN = Pattern.compile("[^a-z0-9]+");

    private final ExternalFetchClient fetchClient;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;

    public record ResolutionOutcome(
            CachedModIdentity identity,
            FetchOutcome.Status failureStatus,
            String failureDetail,
            boolean fromCache) {

        public boolean confirmed() {
            return identity != null && identity.confirmed();
        }
    }

    public ModrinthIdentityResolver(
            ExternalFetchClient fetchClient,
            ExternalCacheStore cacheStore,
            Clock clock) {
        this.fetchClient = Objects.requireNonNull(fetchClient, "fetchClient");
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public ResolutionOutcome resolve(
            ExternalKnowledgeLookupDescriptor descriptor,
            String installedModVersionHint,
            String minecraftVersionHint,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        if (isCancelled(cancellationToken)) {
            return new ResolutionOutcome(null, FetchOutcome.Status.CANCELLED, "cancelled", false);
        }
        if (descriptor == null) {
            return new ResolutionOutcome(null, null, "", false);
        }

        String modId = safeLower(firstNonBlank(descriptor.modId(), descriptor.namespace()));
        String modName = safeTrim(descriptor.modName());
        if ((modId.isEmpty() || "minecraft".equals(modId)) && modName.isEmpty()) {
            return new ResolutionOutcome(null, null, "", false);
        }

        String modVersion = firstNonBlank(descriptor.modVersion(), installedModVersionHint);
        String mcVersion = firstNonBlank(descriptor.minecraftVersion(), minecraftVersionHint);
        String loader = loaderFamily(descriptor.loader());
        List<String> declaredUrls = descriptor.declaredUrls() == null ? List.of() : descriptor.declaredUrls();

        // A different loader, slug hint or declared repo must pass confirmation again.
        String modKey = modId + "|" + modName + "|" + loader + "|" + extractModrinthSlugHint(declaredUrls).orElse("")
                + "|" + extractCodeHostRepos(declaredUrls);

        // 1. Check 7-day disk cache first (zero network calls on hit)
        if (cacheStore != null) {
            Optional<CachedModIdentity> cached = cacheStore.getModIdentity(modKey, modVersion, mcVersion);
            if (cached.isPresent()) {
                return new ResolutionOutcome(cached.get(), null, "", true);
            }
        }

        if (isTimedOut(deadlineEpochMs)) {
            return new ResolutionOutcome(null, FetchOutcome.Status.TIMEOUT, "timeout", false);
        }

        FetchOutcome.Status lastFailure = null;
        String lastDetail = "";
        Set<String> attemptedSlugsOrIds = new LinkedHashSet<>();

        // 2. Direct project lookup by slug (/v2/project/{slug}): try declared modrinth.com slug hint
        //    (from mods.toml displayURL) and/or modId when valid slug
        List<String> directSlugs = new ArrayList<>(2);
        extractModrinthSlugHint(declaredUrls).ifPresent(slug -> {
            if (!directSlugs.contains(slug)) {
                directSlugs.add(slug);
            }
        });
        if (VALID_SLUG_PATTERN.matcher(modId).matches() && !directSlugs.contains(modId)) {
            directSlugs.add(modId);
        }

        for (String slugCandidate : directSlugs) {
            if (isCancelled(cancellationToken)) {
                return new ResolutionOutcome(null, FetchOutcome.Status.CANCELLED, "cancelled", false);
            }
            if (isTimedOut(deadlineEpochMs)) {
                return new ResolutionOutcome(null, FetchOutcome.Status.TIMEOUT, "timeout", false);
            }
            attemptedSlugsOrIds.add(safeLower(slugCandidate));
            String projectUrl = MODRINTH_API_BASE + "/project/" + urlEncodePath(slugCandidate);
            FetchOutcome projectOutcome = fetchClient.get(projectUrl, ACCEPT_JSON, deadlineEpochMs, cancellationToken);
            if (projectOutcome.isOk()) {
                recordEvaluatedIds(projectOutcome.bodyText(), attemptedSlugsOrIds);
                Optional<CachedModIdentity> evaluated = evaluateProjectJson(
                        projectOutcome.bodyText(), modId, modName, loader, mcVersion, declaredUrls);
                if (evaluated.isPresent() && evaluated.get().confirmed()) {
                    cacheConfirmed(modKey, modVersion, mcVersion, evaluated.get());
                    return new ResolutionOutcome(evaluated.get(), null, "", false);
                }
            } else if (isHardStopFailure(projectOutcome.status())) {
                return new ResolutionOutcome(null, projectOutcome.status(), projectOutcome.detail(), false);
            } else if (projectOutcome.status() != FetchOutcome.Status.NOT_FOUND) {
                lastFailure = projectOutcome.status();
                lastDetail = projectOutcome.detail();
            }
        }

        // 3. Fallback search (/v2/search?query=...&facets=[["project_type:mod"]]&limit=5)
        String idWords = modId.replace('_', ' ');
        List<String> terms = new ArrayList<>(2);
        terms.add(firstNonBlank(modName, idWords));
        // A localized mod name can miss an English catalog. Never send gameplay queries to Modrinth.
        if (modName.chars().anyMatch(c -> c > 127) && VALID_SLUG_PATTERN.matcher(modId).matches()) {
            terms.add(idWords);
        }
        SearchCandidate candidate = null;
        for (String term : terms) {
            if (isCancelled(cancellationToken)) {
                return new ResolutionOutcome(null, FetchOutcome.Status.CANCELLED, "cancelled", false);
            }
            if (isTimedOut(deadlineEpochMs)) {
                return new ResolutionOutcome(null, FetchOutcome.Status.TIMEOUT, "timeout", false);
            }
            String searchUrl = MODRINTH_API_BASE + "/search?query=" + urlEncodeQuery(term)
                    + "&facets=" + urlEncodeQuery("[[\"project_type:mod\"]]") + "&limit=5";
            FetchOutcome searchOutcome = fetchClient.get(searchUrl, ACCEPT_JSON, deadlineEpochMs, cancellationToken);
            if (!searchOutcome.isOk()) {
                if (searchOutcome.status() == FetchOutcome.Status.NOT_FOUND) {
                    continue;
                }
                return new ResolutionOutcome(null, searchOutcome.status(), searchOutcome.detail(), false);
            }
            candidate = selectBestSearchCandidate(
                    searchOutcome.bodyText(), modId, modName, loader, mcVersion, attemptedSlugsOrIds);
            if (candidate != null) {
                break;
            }
        }
        if (candidate == null) {
            if (lastFailure != null) {
                return new ResolutionOutcome(null, lastFailure, lastDetail, false);
            }
            CachedModIdentity unconfirmed = unconfirmedIdentity(modId, modName);
            cacheUnconfirmed(modKey, modVersion, mcVersion, unconfirmed);
            return new ResolutionOutcome(unconfirmed, null, "", false);
        }

        if (isCancelled(cancellationToken)) {
            return new ResolutionOutcome(null, FetchOutcome.Status.CANCELLED, "cancelled", false);
        }
        if (isTimedOut(deadlineEpochMs)) {
            return new ResolutionOutcome(null, FetchOutcome.Status.TIMEOUT, "timeout", false);
        }

        // 4. Fetch full project metadata (wiki_url, source_url, issues_url, loaders, game_versions)
        String detailUrl = MODRINTH_API_BASE + "/project/" + urlEncodePath(candidate.projectId());
        FetchOutcome detailOutcome = fetchClient.get(detailUrl, ACCEPT_JSON, deadlineEpochMs, cancellationToken);
        if (!detailOutcome.isOk()) {
            if (isHardStopFailure(detailOutcome.status())) {
                return new ResolutionOutcome(null, detailOutcome.status(), detailOutcome.detail(), false);
            }
            if (detailOutcome.status() != FetchOutcome.Status.NOT_FOUND) {
                return new ResolutionOutcome(null, detailOutcome.status(), detailOutcome.detail(), false);
            }
            CachedModIdentity unconfirmed = unconfirmedIdentity(modId, modName);
            cacheUnconfirmed(modKey, modVersion, mcVersion, unconfirmed);
            return new ResolutionOutcome(unconfirmed, null, "", false);
        }

        Optional<CachedModIdentity> evaluated = evaluateProjectJson(
                detailOutcome.bodyText(), modId, modName, loader, mcVersion, declaredUrls);
        if (evaluated.isPresent() && evaluated.get().confirmed()) {
            cacheConfirmed(modKey, modVersion, mcVersion, evaluated.get());
            return new ResolutionOutcome(evaluated.get(), null, "", false);
        }

        CachedModIdentity unconfirmed = unconfirmedIdentity(modId, modName);
        cacheUnconfirmed(modKey, modVersion, mcVersion, unconfirmed);
        return new ResolutionOutcome(unconfirmed, null, "", false);
    }

    /**
     * Parses a Modrinth {@code /v2/project/{id|slug}} JSON object strictly for identity and link
     * fields, ignoring {@code body} and {@code description} completely, and enforces B7 confirmation.
     */
    Optional<CachedModIdentity> evaluateProjectJson(
            String jsonBody,
            String modId,
            String modName,
            String targetLoader,
            String targetMcVersion,
            List<String> declaredUrls) {
        if (jsonBody == null || jsonBody.isBlank()) {
            return Optional.empty();
        }
        String projectId;
        String slug;
        String title;
        Set<String> loaders;
        Set<String> gameVersions;
        String wikiUrl;
        String sourceUrl;
        String issuesUrl;
        try {
            JsonElement parsed = JsonParser.parseString(jsonBody);
            if (parsed == null || !parsed.isJsonObject()) {
                return Optional.empty();
            }
            JsonObject obj = parsed.getAsJsonObject();

            // Explicitly inspect ONLY identity, loader/version lists, and official links.
            // NEVER read "body" or "description".
            projectId = getStringField(obj, "id");
            slug = getStringField(obj, "slug");
            title = getStringField(obj, "title");
            loaders = getStringSet(obj, "loaders");
            gameVersions = getStringSet(obj, "game_versions");
            wikiUrl = sanitizeHttpsUrl(getStringField(obj, "wiki_url"));
            sourceUrl = sanitizeHttpsUrl(getStringField(obj, "source_url"));
            issuesUrl = sanitizeHttpsUrl(getStringField(obj, "issues_url"));
        } catch (JsonParseException | IllegalStateException | ClassCastException ex) {
            LOGGER.debug("Ignoring malformed Modrinth project JSON: {}", ex.getMessage());
            return Optional.empty();
        }

        boolean nameOrIdMatches = matchesNormalizedNameOrId(slug, title, modId, modName);
        boolean declaredModrinthSlugMatches = extractModrinthSlugHint(declaredUrls)
                .map(hint -> hint.equalsIgnoreCase(slug) || hint.equalsIgnoreCase(projectId))
                .orElse(false);
        if (!nameOrIdMatches && !declaredModrinthSlugMatches) {
            return Optional.of(unconfirmedIdentity(modId, modName));
        }

        // B7 code-host repo verification & conflict veto:
        // Only code hosts (github.com, gitlab.com, codeberg.org, bitbucket.org, gitea.*) count
        // as shared repo confirmation; community hosts (discord.gg, curseforge.com, etc.) NEVER count.
        List<String> projectUrls = List.of(wikiUrl, sourceUrl, issuesUrl);
        Set<String> declaredCodeRepos = extractCodeHostRepos(declaredUrls);
        Set<String> projectCodeRepos = extractCodeHostRepos(projectUrls);
        List<String> sharedCodeRepoUrls = findSharedCodeHostUrls(declaredUrls, projectUrls);
        boolean sharedCodeRepo = !sharedCodeRepoUrls.isEmpty();

        // Hard veto: if the mod declares a code-host repo and the project lists a DIFFERENT repo -> NOT confirmed!
        if (!declaredCodeRepos.isEmpty() && !projectCodeRepos.isEmpty() && !sharedCodeRepo) {
            return Optional.of(unconfirmedIdentity(modId, modName));
        }

        String family = loaderFamily(targetLoader);
        boolean loaderMatches = !family.isEmpty() && loaders.contains(family);
        boolean mcVersionMatches = !targetMcVersion.isEmpty() && matchesMcVersion(gameVersions, targetMcVersion);
        boolean bothLoaderAndMcMatch = loaderMatches && mcVersionMatches;

        boolean confirmed = bothLoaderAndMcMatch || sharedCodeRepo;
        if (!confirmed) {
            return Optional.of(unconfirmedIdentity(modId, modName));
        }

        return Optional.of(new CachedModIdentity(
                modId,
                !modName.isEmpty() ? modName : title,
                projectId,
                slug,
                true,
                isModrinthHost(wikiUrl) ? "" : wikiUrl,
                isModrinthHost(sourceUrl) ? "" : sourceUrl,
                isModrinthHost(issuesUrl) ? "" : issuesUrl,
                sharedCodeRepoUrls,
                clock.millis()));
    }

    /**
     * Returns {@code true} if {@code rawUrl} targets {@code modrinth.com} or any subdomain
     * (e.g., {@code www.modrinth.com}, {@code api.modrinth.com}). Modrinth URLs must NEVER be
     * fetched as documentation HTML pages.
     */
    public static boolean isModrinthHost(String rawUrl) {
        URI uri = tryParseUri(rawUrl);
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        String host = safeLower(uri.getHost());
        return "modrinth.com".equals(host) || host.endsWith(".modrinth.com");
    }

    /**
     * Extracts a valid Modrinth project slug from a declared {@code https://modrinth.com/mod/<slug>}
     * or {@code https://modrinth.com/project/<slug>} URL, strictly for local metadata lookup.
     */
    public static Optional<String> extractModrinthSlugHint(List<String> declaredUrls) {
        if (declaredUrls == null || declaredUrls.isEmpty()) {
            return Optional.empty();
        }
        for (String rawUrl : declaredUrls) {
            URI uri = tryParseUri(rawUrl);
            if (uri == null || uri.getHost() == null) {
                continue;
            }
            String host = stripWww(safeLower(uri.getHost()));
            if (!"modrinth.com".equals(host)) {
                continue;
            }
            String path = uri.getPath();
            if (path == null || path.isBlank()) {
                continue;
            }
            String[] segs = path.split("/");
            List<String> nonEmpty = new ArrayList<>();
            for (String s : segs) {
                if (!s.isEmpty()) {
                    nonEmpty.add(s);
                }
            }
            if (nonEmpty.size() >= 2
                    && ("mod".equalsIgnoreCase(nonEmpty.get(0))
                            || "project".equalsIgnoreCase(nonEmpty.get(0)))) {
                String candidate = safeLower(nonEmpty.get(1));
                if (VALID_SLUG_PATTERN.matcher(candidate).matches()) {
                    return Optional.of(candidate);
                }
            }
        }
        return Optional.empty();
    }

    static boolean matchesNormalizedNameOrId(String slug, String title, String modId, String modName) {
        String normSlug = normalizeAlnum(slug);
        String normTitle = normalizeAlnum(title);
        String normModId = normalizeAlnum(modId);
        String normModName = normalizeAlnum(modName);

        if (!normModId.isEmpty() && (normModId.equals(normSlug) || normModId.equals(normTitle))) {
            return true;
        }
        return !normModName.isEmpty() && (normModName.equals(normSlug) || normModName.equals(normTitle));
    }

    /**
     * B7 strict code-host URL matching: returns true ONLY when both URLs point to the exact same
     * {@code owner/repo} on the same code host ({@code github.com}, {@code gitlab.com},
     * {@code codeberg.org}, {@code bitbucket.org}, or {@code gitea.*}). Community hosts such as
     * {@code discord.gg} or {@code curseforge.com} ALWAYS return {@code false}.
     */
    static boolean sharesNormalizedHostOrRepo(String urlA, String urlB) {
        String keyA = extractCanonicalCodeRepoKey(urlA);
        String keyB = extractCanonicalCodeRepoKey(urlB);
        return !keyA.isEmpty() && keyA.equals(keyB);
    }

    static List<String> findSharedCodeHostUrls(List<String> declaredUrls, List<String> projectUrls) {
        if (declaredUrls == null || declaredUrls.isEmpty() || projectUrls == null || projectUrls.isEmpty()) {
            return List.of();
        }
        Set<String> declaredKeys = extractCodeHostRepos(declaredUrls);
        if (declaredKeys.isEmpty()) {
            return List.of();
        }
        Set<String> matched = new LinkedHashSet<>();
        for (String proj : projectUrls) {
            if (proj == null || proj.isBlank()) {
                continue;
            }
            String key = extractCanonicalCodeRepoKey(proj);
            if (!key.isEmpty() && declaredKeys.contains(key)) {
                matched.add(proj);
            }
        }
        return List.copyOf(matched);
    }

    static Set<String> extractCodeHostRepos(List<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String url : urls) {
            String key = extractCanonicalCodeRepoKey(url);
            if (!key.isEmpty()) {
                out.add(key);
            }
        }
        return out;
    }

    static String extractCanonicalCodeRepoKey(String rawUrl) {
        URI uri = tryParseUri(rawUrl);
        if (uri == null || uri.getHost() == null) {
            return "";
        }
        String host = stripWww(safeLower(uri.getHost()));
        if (!isCodeHost(host)) {
            return "";
        }
        String canonicalHost = "raw.githubusercontent.com".equals(host) ? "github.com" : host;
        String ownerRepo = extractOwnerRepo(uri.getPath());
        return ownerRepo.isEmpty() ? "" : (canonicalHost + "/" + ownerRepo);
    }

    private static void recordEvaluatedIds(String jsonBody, Set<String> attemptedSlugsOrIds) {
        if (jsonBody == null || jsonBody.isBlank()) {
            return;
        }
        try {
            JsonElement parsed = JsonParser.parseString(jsonBody);
            if (parsed == null || !parsed.isJsonObject()) {
                return;
            }
            JsonObject obj = parsed.getAsJsonObject();
            String id = safeLower(getStringField(obj, "id"));
            String slug = safeLower(getStringField(obj, "slug"));
            if (!id.isEmpty()) {
                attemptedSlugsOrIds.add(id);
            }
            if (!slug.isEmpty()) {
                attemptedSlugsOrIds.add(slug);
            }
        } catch (JsonParseException | IllegalStateException | ClassCastException ignored) {
            // Ignored
        }
    }

    private static String loaderFamily(String loader) {
        String label = safeLower(loader);
        var match = LOADER_LABEL.matcher(label);
        return match.matches() ? match.group(1) : label;
    }

    private record SearchCandidate(String projectId) {}

    private SearchCandidate selectBestSearchCandidate(
            String jsonBody,
            String modId,
            String modName,
            String targetLoader,
            String targetMcVersion,
            Set<String> attemptedSlugsOrIds) {
        if (jsonBody == null || jsonBody.isBlank()) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(jsonBody);
            if (parsed == null || !parsed.isJsonObject()) {
                return null;
            }
            JsonElement hitsEl = parsed.getAsJsonObject().get("hits");
            if (hitsEl == null || !hitsEl.isJsonArray()) {
                return null;
            }
            JsonArray hits = hitsEl.getAsJsonArray();
            if (hits.isEmpty()) {
                return null;
            }
            SearchCandidate best = null;
            int bestScore = -1;
            for (JsonElement elem : hits) {
                if (elem == null || !elem.isJsonObject()) {
                    continue;
                }
                JsonObject hit = elem.getAsJsonObject();
                String slug = getStringField(hit, "slug");
                String title = getStringField(hit, "title");
                String projectId = firstNonBlank(getStringField(hit, "project_id"), slug);
                if (!VALID_SLUG_PATTERN.matcher(safeLower(projectId)).matches()
                        || attemptedSlugsOrIds.contains(safeLower(projectId))
                        || attemptedSlugsOrIds.contains(safeLower(slug))
                        || !matchesNormalizedNameOrId(slug, title, modId, modName)) {
                    continue;
                }
                int score = 1;
                Set<String> categories = getStringSet(hit, "categories");
                Set<String> versions = getStringSet(hit, "versions");
                if (!targetLoader.isEmpty() && categories.contains(targetLoader)) {
                    score += 4;
                }
                if (!targetMcVersion.isEmpty() && matchesMcVersion(versions, targetMcVersion)) {
                    score += 4;
                }
                if (normalizeAlnum(slug).equals(normalizeAlnum(modId))) {
                    score += 2;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = new SearchCandidate(projectId);
                }
            }
            return best;
        } catch (JsonParseException | IllegalStateException | ClassCastException ex) {
            LOGGER.debug("Ignoring malformed Modrinth search JSON: {}", ex.getMessage());
            return null;
        }
    }

    private static boolean matchesMcVersion(Set<String> gameVersions, String targetMcVersion) {
        String target = safeLower(targetMcVersion);
        if (target.isEmpty() || gameVersions.isEmpty()) {
            return false;
        }
        return gameVersions.contains(target);
    }

    private void cacheConfirmed(String modKey, String modVersion, String mcVersion, CachedModIdentity identity) {
        if (cacheStore != null) {
            cacheStore.putModIdentity(
                    modKey,
                    modVersion,
                    mcVersion,
                    identity,
                    ExternalCacheStore.DEFAULT_MOD_IDENTITY_TTL_SECONDS);
        }
    }

    private void cacheUnconfirmed(String modKey, String modVersion, String mcVersion, CachedModIdentity identity) {
        if (cacheStore != null) {
            cacheStore.putModIdentity(
                    modKey,
                    modVersion,
                    mcVersion,
                    identity,
                    ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS);
        }
    }

    private CachedModIdentity unconfirmedIdentity(String modId, String modName) {
        return new CachedModIdentity(modId, modName, "", "", false, "", "", "", List.of(), clock.millis());
    }

    private static boolean isHardStopFailure(FetchOutcome.Status status) {
        return status == FetchOutcome.Status.CANCELLED
                || status == FetchOutcome.Status.TIMEOUT
                || status == FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED
                || status == FetchOutcome.Status.RATE_LIMITED
                || status == FetchOutcome.Status.OFFLINE_OR_IO
                || status == FetchOutcome.Status.BLOCKED_BOT_CHALLENGE
                || status == FetchOutcome.Status.BLOCKED_ROBOTS
                || status == FetchOutcome.Status.BLOCKED_POLICY;
    }

    private static String sanitizeHttpsUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.contains("@") || trimmed.contains("\n") || trimmed.contains("\r") || trimmed.contains(" ")) {
            return "";
        }
        URI uri = tryParseUri(trimmed);
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null || uri.getHost().isBlank()
                || uri.getUserInfo() != null) {
            return "";
        }
        return uri.normalize().toASCIIString();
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

    private static boolean isCodeHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        return "github.com".equals(host)
                || "gitlab.com".equals(host)
                || "codeberg.org".equals(host)
                || "bitbucket.org".equals(host)
                || "raw.githubusercontent.com".equals(host)
                || host.startsWith("gitea.");
    }

    private static String extractOwnerRepo(String path) {
        if (path == null || path.isBlank()) {
            return "";
        }
        String[] parts = path.split("/");
        List<String> nonEmpty = new ArrayList<>();
        for (String p : parts) {
            if (!p.isEmpty()) {
                nonEmpty.add(p.toLowerCase(Locale.ROOT));
            }
        }
        if (nonEmpty.size() < 2) {
            return "";
        }
        String repo = nonEmpty.get(1);
        if (repo.endsWith(".git")) {
            repo = repo.substring(0, repo.length() - 4);
        }
        return nonEmpty.get(0) + "/" + repo;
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

    private static Set<String> getStringSet(JsonObject obj, String key) {
        Set<String> out = new LinkedHashSet<>();
        if (obj == null) {
            return out;
        }
        JsonElement arrEl = obj.get(key);
        if (arrEl == null || !arrEl.isJsonArray()) {
            return out;
        }
        for (JsonElement el : arrEl.getAsJsonArray()) {
            if (el != null && el.isJsonPrimitive()) {
                try {
                    String val = el.getAsString().trim().toLowerCase(Locale.ROOT);
                    if (!val.isEmpty()) {
                        out.add(val);
                    }
                } catch (IllegalStateException | ClassCastException | UnsupportedOperationException ignored) {
                    // Ignore malformed element
                }
            }
        }
        return out;
    }

    private static String normalizeAlnum(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return NON_ALNUM_PATTERN.matcher(raw.trim().toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static String urlEncodePath(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String urlEncodeQuery(String param) {
        return URLEncoder.encode(param, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String stripWww(String host) {
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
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
