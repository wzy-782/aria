package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.CancellationToken;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * One-time opt-in polite live smoke check against real production endpoints using
 * {@link SafeExternalHttpClient} + {@link PinnedTlsHttpTransport}.
 *
 * <p>Strictly disabled by default during {@code ./gradlew test} (0 internet requests).
 * Only executes when {@code -Daria.externalKnowledge.liveSmoke=true} is explicitly passed into
 * the test JVM. Sends at most 3 polite GET requests per host, NEVER bypasses bot challenges, and
 * NEVER retries 429 or challenge responses.
 */
@EnabledIfSystemProperty(named = "aria.externalKnowledge.liveSmoke", matches = "true")
class ExternalKnowledgeLiveSmokeTest {

    @Test
    void politeOneTimeLiveSmokeCheckAcrossModrinthGitHubAndMinecraftWiki(@TempDir Path tempDir) {
        ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("live_smoke_cache"),
                Clock.systemUTC(),
                64,
                2 * 1024 * 1024L);
        SafeExternalHttpClient client = SafeExternalHttpClient.createProduction(cache);

        System.out.println("=== WAVE2 LIVE SMOKE START utc=" + Instant.now() + " ===");

        // 1. Modrinth API v2 (1 request, fixed API host -> skips /robots.txt)
        String modrinthUrl = "https://api.modrinth.com/v2/project/mekanism";
        ProbeResult modrinth = probe(client, "modrinth_project", modrinthUrl, "application/json");
        assertNotNull(modrinth.outcome());
        assertNotEquals(FetchOutcome.Status.BLOCKED_POLICY, modrinth.outcome().status(),
                "Modrinth API URL must pass UrlSecurityPolicy");
        if (modrinth.outcome().isOk()) {
            JsonObject obj = JsonParser.parseString(modrinth.outcome().bodyText()).getAsJsonObject();
            assertTrue(obj.has("id") && obj.has("slug") && obj.has("loaders") && obj.has("game_versions"),
                    "Modrinth project JSON missing expected metadata keys");
            System.out.println("  modrinth.shape: keys=" + obj.keySet()
                    + " slug=" + safeField(obj, "slug")
                    + " wiki_url=" + safeField(obj, "wiki_url")
                    + " source_url=" + safeField(obj, "source_url")
                    + " issues_url=" + safeField(obj, "issues_url"));
        }

        // 2. GitHub Public Docs (2 requests total: api.github.com readme + raw.githubusercontent.com README)
        String ghApiUrl = "https://api.github.com/repos/mekanism/Mekanism/readme";
        ProbeResult ghApi = probe(client, "github_api_readme", ghApiUrl, "application/vnd.github.raw+json");
        assertNotNull(ghApi.outcome());
        assertNotEquals(FetchOutcome.Status.BLOCKED_POLICY, ghApi.outcome().status());
        if (ghApi.outcome().isOk()) {
            assertFalse(ghApi.outcome().bodyText().isBlank());
            String preview = sanitizePreview(ghApi.outcome().bodyText());
            System.out.println("  github_api_readme.preview=" + preview);
        }

        String ghRawUrl = "https://raw.githubusercontent.com/mekanism/Mekanism/1.21.1/README.md";
        ProbeResult ghRaw = probe(client, "github_raw_readme", ghRawUrl, "text/plain, text/markdown");
        assertNotNull(ghRaw.outcome());
        assertNotEquals(FetchOutcome.Status.BLOCKED_POLICY, ghRaw.outcome().status());
        if (ghRaw.outcome().isOk()) {
            assertFalse(ghRaw.outcome().bodyText().isBlank());
            String preview = sanitizePreview(ghRaw.outcome().bodyText());
            System.out.println("  github_raw_readme.preview=" + preview);
        }

        // 3. Official Minecraft Wiki (at most 2 requests: /robots.txt + /api.php search; 0 retries if blocked!)
        // First observe robots.txt directly via cache after api.php call (SafeExternalHttpClient fetches it once).
        String wikiSearchUrl = "https://minecraft.wiki/api.php?action=query&list=search"
                + "&srsearch=Redstone%20Comparator&srlimit=2&format=json&utf8=1";
        ProbeResult wikiSearch = probe(client, "minecraft_wiki_search", wikiSearchUrl, "application/json");
        assertNotNull(wikiSearch.outcome());
        assertNotEquals(FetchOutcome.Status.BLOCKED_POLICY, wikiSearch.outcome().status());

        String cachedRobots = cache.getRobotsTxt("minecraft.wiki").orElse("<not_cached>");
        System.out.println("  minecraft_wiki.robots_cached_chars="
                + ("<not_cached>".equals(cachedRobots) ? "not_cached" : cachedRobots.length())
                + " coolingDown=" + client.isHostCoolingDown("minecraft.wiki"));

        if (wikiSearch.outcome().isOk()) {
            JsonElement parsed = JsonParser.parseString(wikiSearch.outcome().bodyText());
            System.out.println("  minecraft_wiki_search.shape: isObject=" + parsed.isJsonObject()
                    + " keys=" + (parsed.isJsonObject() ? parsed.getAsJsonObject().keySet() : "n/a")
                    + " preview=" + sanitizePreview(wikiSearch.outcome().bodyText()));
        } else {
            System.out.println("  minecraft_wiki_search.honest_non_ok: status=" + wikiSearch.outcome().status()
                    + " http=" + wikiSearch.outcome().httpStatus()
                    + " detail=" + wikiSearch.outcome().detail());
        }

        System.out.println("=== WAVE2 LIVE SMOKE END utc=" + Instant.now() + " ===");
    }

    private record ProbeResult(FetchOutcome outcome, long elapsedMs) {}

    private static ProbeResult probe(SafeExternalHttpClient client, String label, String url, String accept) {
        long startNs = System.nanoTime();
        long deadlineMs = System.currentTimeMillis() + 10_000L;
        FetchOutcome outcome = client.get(url, accept, deadlineMs, CancellationToken.NONE);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
        int bodyBytes = outcome.bodyText().getBytes(StandardCharsets.UTF_8).length;

        StringBuilder sb = new StringBuilder();
        sb.append("[LIVE_SMOKE] label=").append(label)
                .append(" url=").append(url)
                .append(" status=").append(outcome.status())
                .append(" http=").append(outcome.httpStatus())
                .append(" elapsedMs=").append(elapsedMs)
                .append(" bodyBytes=").append(bodyBytes)
                .append(" contentType=").append(outcome.contentType())
                .append(" detail=").append(outcome.detail())
                .append(" headers={")
                .append(formatInterestingHeaders(outcome.headers()))
                .append("}");
        System.out.println(sb);
        return new ProbeResult(outcome, elapsedMs);
    }

    private static String formatInterestingHeaders(Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String k = entry.getKey() == null ? "" : entry.getKey().toLowerCase();
            if (k.equals("content-type")
                    || k.equals("etag")
                    || k.equals("server")
                    || k.equals("cf-mitigated")
                    || k.equals("cf-ray")
                    || k.equals("retry-after")
                    || k.equals("content-encoding")
                    || k.contains("ratelimit")) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(k).append("=").append(entry.getValue());
            }
        }
        return sb.toString();
    }

    private static String safeField(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : "";
    }

    private static String sanitizePreview(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = raw.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
        return clean.length() > 140 ? clean.substring(0, 140) + "..." : clean;
    }
}
