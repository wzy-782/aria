package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.LoopbackStubHttpTransport.ManualCancellationToken;
import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link ExternalKnowledgeDiskCache} (cache hits, TTL expiry, version invalidation,
 * entry/byte LRU eviction, zero raw HTML on disk, short negative caching), HTTP 429 cooldown
 * recovery with 0 retries, bot-challenge blocking with 0 retries, {@code robots.txt} compliance,
 * bounded {@code < 6s} timeout, and prompt mid-flight {@link CancellationToken} abortion.
 */
class ExternalKnowledgeCacheAndResilienceTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L;

    @Test
    void diskCacheHitsWithZeroTransportRequestsExpiresOnClockInvalidatesOnVersionChangeAndStoresZeroRawHtml(
            @TempDir Path tempDir) throws Exception {
        String htmlDoc = """
                <!DOCTYPE html>
                <html>
                <head><title>ChronoWeave Loom Manual</title></head>
                <body>
                  <script>alert('xss');</script>
                  <style>.nav { color: red; }</style>
                  <div class="content">
                    <h2>Temporal Loom Setup</h2>
                    <p>Connect an FE cable to the bottom face of the Temporal Loom to begin weaving Chrono Silk.</p>
                  </div>
                </body>
                </html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("docs.cachetest.example".equals(req.host()) && "/loom".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", htmlDoc);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            Path cacheDir = tempDir.resolve("disk_cache");
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> cacheDir, clock, ExternalKnowledgeDiskCache.MAX_ENTRIES, ExternalKnowledgeDiskCache.MAX_TOTAL_BYTES);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor descV1 = descriptor("1.0.0", "1.21.1", "https://docs.cachetest.example/loom");
            RetrievalRequest reqV1 = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal loom FE cable", descV1, "1.0.0", "1.21.1", 1);

            // 1. First fetch hits stub
            RetrievalResponse first = service.retrieve(reqV1, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, first.status());
            assertFalse(first.fromCache());
            int countAfterFirst = stub.requestCount();
            assertTrue(countAfterFirst >= 1);

            // 2. Second identical request makes ZERO transport requests and sets fromCache == true
            RetrievalResponse second = service.retrieve(reqV1, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, second.status());
            assertTrue(second.fromCache(), "Second identical request MUST be served from cache");
            assertEquals(countAfterFirst, stub.requestCount(), "Cache hit MUST trigger 0 transport requests");

            // 3. Direct disk inspection: ZERO raw HTML tags and ZERO player data in any file on @TempDir!
            assertTrue(Files.isDirectory(cacheDir));
            int inspectedFiles = 0;
            try (Stream<Path> files = Files.list(cacheDir)) {
                for (Path file : files.toList()) {
                    if (Files.isRegularFile(file)) {
                        inspectedFiles++;
                        String raw = Files.readString(file, StandardCharsets.UTF_8).toLowerCase();
                        assertFalse(raw.contains("<html"), "Raw <html found on disk: " + file.getFileName());
                        assertFalse(raw.contains("<script"), "Raw <script found on disk: " + file.getFileName());
                        assertFalse(raw.contains("<div"), "Raw <div found on disk: " + file.getFileName());
                        assertFalse(raw.contains("<body"), "Raw <body found on disk: " + file.getFileName());
                        assertFalse(raw.contains("<style"), "Raw <style found on disk: " + file.getFileName());
                        assertFalse(raw.contains("alert('xss')"), "Script payload found on disk: " + file.getFileName());
                    }
                }
            }
            assertTrue(inspectedFiles >= 2, "Expected index.json + entry files in cacheDir");

            // 4. Invalidation on modVersion change triggers re-fetch!
            stub.clearObserved();
            ExternalKnowledgeLookupDescriptor descV2 = descriptor("2.0.0", "1.21.1", "https://docs.cachetest.example/loom");
            RetrievalRequest reqModVerChanged = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal loom FE cable", descV2, "2.0.0", "1.21.1", 1);
            RetrievalResponse modVerRes = service.retrieve(reqModVerChanged, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, modVerRes.status());
            assertFalse(modVerRes.fromCache());
            assertEquals(1, stub.countForPath("docs.cachetest.example", "/loom"), "modVersion change must re-fetch page");

            // 5. Invalidation on minecraftVersion change triggers re-fetch!
            stub.clearObserved();
            ExternalKnowledgeLookupDescriptor descMcChanged = descriptor("2.0.0", "1.21.4", "https://docs.cachetest.example/loom");
            RetrievalRequest reqMcVerChanged = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal loom FE cable", descMcChanged, "2.0.0", "1.21.4", 1);
            RetrievalResponse mcVerRes = service.retrieve(reqMcVerChanged, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, mcVerRes.status());
            assertFalse(mcVerRes.fromCache());
            assertEquals(1, stub.countForPath("docs.cachetest.example", "/loom"), "minecraftVersion change must re-fetch page");

            // 6. Expiry via Clock advancing past 48h TTL triggers fresh fetch!
            stub.clearObserved();
            clock.advanceSeconds(ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS + 10L);
            RetrievalResponse afterExpiry = service.retrieve(reqV1, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, afterExpiry.status());
            assertFalse(afterExpiry.fromCache(), "Expired cache entry must re-fetch");
            assertEquals(1, stub.countForPath("docs.cachetest.example", "/loom"));
        }
    }

    @Test
    void diskCacheEnforcesLruEntryCapByteCapHtmlStrippingAndShortNegativeCaching(@TempDir Path tempDir)
            throws Exception {
        MutableClock clock = new MutableClock(BASE_TIME_MS);

        // 1. Entry cap LRU eviction (maxEntries = 3)
        Path entryCapDir = tempDir.resolve("entry_cap");
        ExternalKnowledgeDiskCache entryCache = new ExternalKnowledgeDiskCache(() -> entryCapDir, clock, 3, 1024 * 1024L);
        entryCache.putPage("src", "key-1", "1.0", "1.21.1", samplePage("p1", "clean text 1"), 3600L);
        clock.advanceMillis(10);
        entryCache.putPage("src", "key-2", "1.0", "1.21.1", samplePage("p2", "clean text 2"), 3600L);
        clock.advanceMillis(10);
        entryCache.putPage("src", "key-3", "1.0", "1.21.1", samplePage("p3", "clean text 3"), 3600L);
        clock.advanceMillis(10);

        // Access key-1 so it becomes MRU; key-2 is now the true LRU eldest!
        assertTrue(entryCache.getPage("src", "key-1", "1.0", "1.21.1").isPresent());
        clock.advanceMillis(10);

        // Insert key-4 -> MUST evict key-2 (LRU), preserving key-1, key-3, key-4!
        entryCache.putPage("src", "key-4", "1.0", "1.21.1", samplePage("p4", "clean text 4"), 3600L);
        assertTrue(entryCache.getPage("src", "key-1", "1.0", "1.21.1").isPresent(), "MRU key-1 must survive eviction");
        assertTrue(entryCache.getPage("src", "key-2", "1.0", "1.21.1").isEmpty(), "LRU key-2 must be evicted");
        assertTrue(entryCache.getPage("src", "key-3", "1.0", "1.21.1").isPresent());
        assertTrue(entryCache.getPage("src", "key-4", "1.0", "1.21.1").isPresent());

        // 2. Byte cap LRU eviction
        Path byteCapDir = tempDir.resolve("byte_cap");
        ExternalKnowledgeDiskCache byteCache = new ExternalKnowledgeDiskCache(() -> byteCapDir, clock, 50, 1200L);
        String payload500 = "x".repeat(500);
        byteCache.putPage("src", "b1", "1.0", "1.21.1", samplePage("b1", payload500), 3600L);
        clock.advanceMillis(10);
        byteCache.putPage("src", "b2", "1.0", "1.21.1", samplePage("b2", payload500), 3600L);
        // Combined entry bytes exceed 1200 -> b1 must be evicted!
        assertTrue(byteCache.getPage("src", "b1", "1.0", "1.21.1").isEmpty(), "Byte cap must evict eldest entry");
        assertTrue(byteCache.getPage("src", "b2", "1.0", "1.21.1").isPresent());

        // 3. Defense-in-depth HTML tag stripping on direct putPage
        Path htmlGuardDir = tempDir.resolve("html_guard");
        ExternalKnowledgeDiskCache htmlGuardCache = new ExternalKnowledgeDiskCache(() -> htmlGuardDir, clock, 16, 1024 * 1024L);
        htmlGuardCache.putPage("src", "dirty", "1.0", "1.21.1",
                samplePage("dirty", "<html><body><div>Safe Text</div><script>bad()</script></body></html>"), 3600L);
        Optional<CachedPage> readBack = htmlGuardCache.getPage("src", "dirty", "1.0", "1.21.1");
        assertTrue(readBack.isPresent());
        assertEquals("Safe Text", readBack.get().extractedText());
        try (Stream<Path> files = Files.list(htmlGuardDir)) {
            for (Path f : files.toList()) {
                if (Files.isRegularFile(f)) {
                    String raw = Files.readString(f, StandardCharsets.UTF_8).toLowerCase();
                    assertFalse(raw.contains("<html") || raw.contains("<script") || raw.contains("<div") || raw.contains("<body"));
                }
            }
        }

        // 4. Short negative caching end-to-end (NO_RESULTS cached for 15 min, then re-fetched)
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("minecraft.wiki".equals(req.host()) && "/api.php".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"batchcomplete\":\"\",\"query\":{\"search\":[]}}");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Path negCacheDir = tempDir.resolve("neg_cache");
            ExternalKnowledgeDiskCache negCache = new ExternalKnowledgeDiskCache(() -> negCacheDir, clock, 32, 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), negCache, clock, 6_000L, 0L);

            RetrievalRequest unknownReq = new RetrievalRequest(
                    OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "nonexistent_qwerty_block_xyz", null, "", "1.21.1", 1);

            RetrievalResponse miss1 = service.retrieve(unknownReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, miss1.status());
            assertFalse(miss1.fromCache());
            long apiCallsAfterMiss1 = stub.countForPath("minecraft.wiki", "/api.php");
            assertEquals(1, apiCallsAfterMiss1);

            // Second identical call hits negative cache -> 0 new transport requests, fromCache == true!
            RetrievalResponse miss2 = service.retrieve(unknownReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, miss2.status());
            assertTrue(miss2.fromCache(), "Negative cache hit must set fromCache=true");
            assertEquals(apiCallsAfterMiss1, stub.countForPath("minecraft.wiki", "/api.php"));

            // Advance past 15-minute negative TTL -> re-fetches!
            clock.advanceSeconds(ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS + 5L);
            RetrievalResponse miss3 = service.retrieve(unknownReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, miss3.status());
            assertFalse(miss3.fromCache());
            assertEquals(apiCallsAfterMiss1 + 1, stub.countForPath("minecraft.wiki", "/api.php"));
        }
    }

    @Test
    void http429WithRetryAfterDoesZeroRetriesHonorsCooldownAndRecoversAfterExpiry() throws Exception {
        AtomicInteger callNumber = new AtomicInteger(0);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (callNumber.incrementAndGet() == 1) {
                LoopbackStubHttpTransport.sendText(
                        ex, 429, "application/json", "{\"error\":\"rate_limited\"}", Map.of("Retry-After", "20"));
            } else {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"ok\":true}");
            }
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            // Fixed API host avoids /robots.txt so we observe exact 1 request!
            String url = "https://api.modrinth.com/v2/project/chronoweave";

            FetchOutcome r1 = client.get(url, "application/json", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.RATE_LIMITED, r1.status());
            assertEquals(429, r1.httpStatus());
            assertEquals(1, stub.requestCount(), "429 MUST do 0 retries");
            assertTrue(client.isHostCoolingDown("api.modrinth.com"));

            // Follow-up at +10s (still within 20s Retry-After) -> 0 transport requests!
            clock.advanceSeconds(10);
            FetchOutcome r2 = client.get(url, "application/json", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.RATE_LIMITED, r2.status());
            assertEquals(1, stub.requestCount(), "Follow-up during cooldown MUST make 0 requests");

            // Advance past 20s cooldown -> recovers and succeeds!
            clock.advanceSeconds(11);
            assertFalse(client.isHostCoolingDown("api.modrinth.com"));
            FetchOutcome r3 = client.get(url, "application/json", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, r3.status());
            assertEquals("{\"ok\":true}", r3.bodyText());
            assertEquals(2, stub.requestCount());
        }
    }

    @Test
    void botChallenge403And503ReturnBlockedWithZeroRetriesAndCooldown() throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("cf-body.example".equals(req.host())) {
                LoopbackStubHttpTransport.sendText(
                        ex, 403, "text/html", "<html><head><title>Just a moment...</title></head><body>Checking your browser</body></html>");
                return;
            }
            if ("cf-header.example".equals(req.host())) {
                LoopbackStubHttpTransport.sendText(
                        ex, 503, "text/html", "<html><body>Please wait</body></html>", Map.of("cf-mitigated", "challenge"));
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            // 1. 403 Cloudflare "Just a moment..." body -> BLOCKED_BOT_CHALLENGE, 0 retries, cooldown active
            FetchOutcome cf403 = client.get("https://cf-body.example/wiki/Guide", "text/html", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_BOT_CHALLENGE, cf403.status());
            assertEquals(1, stub.countForPath("cf-body.example", "/wiki/Guide"), "Bot challenge MUST do 0 retries");
            assertTrue(client.isHostCoolingDown("cf-body.example"));

            FetchOutcome cf403Followup = client.get("https://cf-body.example/wiki/Other", "text/html", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_BOT_CHALLENGE, cf403Followup.status());
            assertEquals(0, stub.countForPath("cf-body.example", "/wiki/Other"), "Follow-up during bot cooldown MUST make 0 requests");

            // 2. 503 with cf-mitigated: challenge header -> BLOCKED_BOT_CHALLENGE, 0 retries
            FetchOutcome cf503 = client.get("https://cf-header.example/api.php", "application/json", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_BOT_CHALLENGE, cf503.status());
            assertEquals(1, stub.countForPath("cf-header.example", "/api.php"));
            assertTrue(client.isHostCoolingDown("cf-header.example"));
        }
    }

    @Test
    void robotsTxtDisallowIsRespectedAndFixedApiHostsSkipRobotsTxt(@TempDir Path tempDir) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("docs.polite.example".equals(req.host())) {
                if ("/robots.txt".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(
                            ex, 200, "text/plain",
                            "# Comment line\nUser-agent: *\nDisallow: /private/\nAllow: /docs/\n");
                    return;
                }
                if ("/docs/guide".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "Allowed public guide");
                    return;
                }
                if ("/private/secret".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "DISALLOWED MUST NEVER BE HIT");
                    return;
                }
            }
            if ("api.modrinth.com".equals(req.host())
                    || "api.github.com".equals(req.host())
                    || "raw.githubusercontent.com".equals(req.host())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"ok\":true}");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("robots_cache"), clock, 32, 1024 * 1024L);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 0L);

            // Disallowed path -> BLOCKED_ROBOTS, 0 hits to /private/secret
            FetchOutcome blocked = client.get(
                    "https://docs.polite.example/private/secret", "text/plain", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_ROBOTS, blocked.status());
            assertEquals(1, stub.countForPath("docs.polite.example", "/robots.txt"));
            assertEquals(0, stub.countForPath("docs.polite.example", "/private/secret"));

            // Allowed path reuses cached robots.txt (still only 1 fetch to /robots.txt!)
            FetchOutcome allowed = client.get(
                    "https://docs.polite.example/docs/guide", "text/plain", clock.millis() + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, allowed.status());
            assertEquals("Allowed public guide", allowed.bodyText());
            assertEquals(1, stub.countForPath("docs.polite.example", "/robots.txt"));

            // Fixed API hosts NEVER fetch /robots.txt!
            assertEquals(FetchOutcome.Status.OK,
                    client.get("https://api.modrinth.com/v2/project/x", "application/json", clock.millis() + 5_000L, CancellationToken.NONE).status());
            assertEquals(FetchOutcome.Status.OK,
                    client.get("https://api.github.com/repos/a/b/readme", "application/json", clock.millis() + 5_000L, CancellationToken.NONE).status());
            assertEquals(FetchOutcome.Status.OK,
                    client.get("https://raw.githubusercontent.com/a/b/main/README.md", "text/plain", clock.millis() + 5_000L, CancellationToken.NONE).status());

            assertEquals(0, stub.countForPath("api.modrinth.com", "/robots.txt"));
            assertEquals(0, stub.countForPath("api.github.com", "/robots.txt"));
            assertEquals(0, stub.countForPath("raw.githubusercontent.com", "/robots.txt"));
        }
    }

    @Test
    void robotsTxtPolicyEnforcesRfc9309SpecificAgentGroupPrecedenceAndWildcardApiPhp() {
        // 1. Specific User-agent: aria with empty Disallow: overrides User-agent: * Disallow: /docs/
        RobotsTxtPolicy.Rules emptyDisallow = RobotsTxtPolicy.parse(
                "User-agent: *\nDisallow: /docs/\n\nUser-agent: aria\nDisallow:\n");
        assertTrue(emptyDisallow.isPathAllowed("/docs/guide"), "Specific empty Disallow: must override wildcard Disallow");

        // 2. Shorter specific Allow: / overrides longer wildcard Disallow: /docs/deep/
        RobotsTxtPolicy.Rules shorterSpecificAllow = RobotsTxtPolicy.parse(
                "User-agent: *\nDisallow: /docs/deep/\n\nUser-agent: aria-companion\nAllow: /\n");
        assertTrue(shorterSpecificAllow.isPathAllowed("/docs/deep/page"),
                "Specific group must take exclusive precedence over wildcard group");

        // 3. Specific Disallow: /secret/ blocks /secret/ even if User-agent: * allows /
        RobotsTxtPolicy.Rules specificDisallow = RobotsTxtPolicy.parse(
                "User-agent: *\nAllow: /\n\nUser-agent: aria\nDisallow: /secret/\n");
        assertFalse(specificDisallow.isPathAllowed("/secret/internal"));
        assertTrue(specificDisallow.isPathAllowed("/public/docs"));

        // 4. Real minecraft.wiki robots.txt Disallow: /*api.php blocks /api.php while allowing /w/<Article>
        RobotsTxtPolicy.Rules mcWiki = RobotsTxtPolicy.parse(
                "User-Agent: *\nDisallow: /*api.php\nDisallow: /*rest.php/\nDisallow: /*?action=\n");
        assertFalse(mcWiki.isPathAllowed("/api.php?action=query&list=search"));
        assertFalse(mcWiki.isPathAllowed("/w/Redstone?action=edit"));
        assertTrue(mcWiki.isPathAllowed("/w/Redstone_Comparator"));
    }

    @Test
    void slowStubSleepingOver6SecondsReturnsCleanlyWithin6SecondsAndCancellationAbortsPromptly(
            @TempDir Path tempDir) throws Exception {
        assertEquals(6_000L, RouteBExternalKnowledgeService.DEFAULT_RETRIEVE_TIMEOUT_MS);

        CountDownLatch cancelTargetStarted = new CountDownLatch(1);
        CountDownLatch releaseHandlers = new CountDownLatch(1);

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("/slow-timeout".equals(req.path())) {
                try {
                    // Sleeps > 6s (8 seconds) unless released early on teardown
                    releaseHandlers.await(8, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html", "<html><body>Too late</body></html>");
                return;
            }
            if ("/slow-cancel".equals(req.path())) {
                cancelTargetStarted.countDown();
                try {
                    releaseHandlers.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html", "<html><body>Cancelled</body></html>");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            // Use real UTC clock so real socket timeout bounds the >6s sleeping stub cleanly < 6s!
            Clock realClock = Clock.systemUTC();
            ExternalKnowledgeSettings settings = enabledSettings(tempDir);

            // 1. Slow stub sleeping 8s -> bounded service returns cleanly within < 6 seconds!
            RouteBExternalKnowledgeService boundedService = RouteBExternalKnowledgeService.createWithTransport(
                    settings, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, realClock, 2_000L, 0L);

            ExternalKnowledgeLookupDescriptor slowDesc = descriptor("1.0.0", "1.21.1", "https://docs.slow.example/slow-timeout");
            RetrievalRequest slowReq = new RetrievalRequest(
                    OperationKind.RETRIEVE_PUBLIC_GUIDE, "slow guide", slowDesc, "1.0.0", "1.21.1", 1);

            long t0 = System.nanoTime();
            RetrievalResponse timeoutRes = boundedService.retrieve(slowReq, CancellationToken.NONE);
            long elapsedTimeoutMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

            assertEquals(RetrievalStatus.ERROR, timeoutRes.status(), "Timed-out retrieval must return ERROR");
            assertEquals("timeout", timeoutRes.detailMessage());
            assertTrue(timeoutRes.documents().isEmpty());
            assertTrue(elapsedTimeoutMs < 6_000L, "Slow >6s stub MUST return within 6s, took " + elapsedTimeoutMs + "ms");

            // 2. Mid-flight CancellationToken cancels promptly -> RetrievalStatus.CANCELLED!
            RouteBExternalKnowledgeService cancelService = RouteBExternalKnowledgeService.createWithTransport(
                    settings, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, realClock,
                    RouteBExternalKnowledgeService.DEFAULT_RETRIEVE_TIMEOUT_MS, 0L);

            ExternalKnowledgeLookupDescriptor cancelDesc = descriptor("1.0.0", "1.21.1", "https://docs.cancel.example/slow-cancel");
            RetrievalRequest cancelReq = new RetrievalRequest(
                    OperationKind.RETRIEVE_PUBLIC_GUIDE, "cancel guide", cancelDesc, "1.0.0", "1.21.1", 1);

            ManualCancellationToken token = new ManualCancellationToken();
            Thread canceller = new Thread(() -> {
                try {
                    cancelTargetStarted.await(3, TimeUnit.SECONDS);
                    Thread.sleep(120);
                    token.cancel("player_cancelled");
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            canceller.start();

            long c0 = System.nanoTime();
            RetrievalResponse cancelRes = cancelService.retrieve(cancelReq, token);
            long elapsedCancelMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - c0);

            assertEquals(RetrievalStatus.CANCELLED, cancelRes.status());
            assertTrue(cancelRes.documents().isEmpty());
            assertTrue(elapsedCancelMs < 2_000L, "Cancellation MUST abort promptly (<2s), took " + elapsedCancelMs + "ms");
            canceller.join(2_000L);
        } finally {
            releaseHandlers.countDown();
        }
    }

    private static ExternalKnowledgeSettings enabledSettings(Path tempDir) {
        return new ExternalKnowledgeSettings(
                () -> tempDir.resolve("aria-external-knowledge.json"), k -> null, k -> null);
    }

    private static ExternalKnowledgeLookupDescriptor descriptor(String modVer, String mcVer, String docUrl) {
        return new ExternalKnowledgeLookupDescriptor(
                "BLOCK",
                "chronoweave:temporal_loom",
                "chronoweave",
                "Temporal Loom",
                "block.chronoweave.temporal_loom",
                "chronoweave",
                "ChronoWeave",
                modVer,
                mcVer,
                "neoforge",
                List.of(docUrl),
                "CONFIRMED");
    }

    private static CachedPage samplePage(String id, String text) {
        return new CachedPage(
                "Official Docs (docs.example.com)",
                "https://docs.example.com/" + id,
                "Title " + id,
                "chronoweave",
                "1.0.0",
                "1.21.1",
                text,
                BASE_TIME_MS);
    }
}
