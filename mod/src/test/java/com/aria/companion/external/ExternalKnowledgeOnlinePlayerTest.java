package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link OnlinePlayerNameRegistry} integration with {@link RouteBExternalKnowledgeService}
 * (E1), as well as the Wave 2 Fix Round new SPI contracts ({@link ExternalFetchClient#withRequestBudget},
 * {@link ExternalCacheStore#getPageLinks}/{@link ExternalCacheStore#putPageLinks}/
 * {@link ExternalCacheStore#getPageExpiresAtMs}, and {@link UrlSecurityPolicy#MAX_TEXT_RESPONSE_BYTES}).
 */
class ExternalKnowledgeOnlinePlayerTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L;

    @AfterEach
    void clearRegistry() {
        OnlinePlayerNameRegistry.clear();
    }

    @Test
    void onlinePlayerRegistryBlocksRegisteredPlayersAndAllowsPublicFieldCollisions(@TempDir Path tempDir)
            throws Exception {
        OnlinePlayerNameRegistry.register("Steve_123");
        OnlinePlayerNameRegistry.register("Loom");
        OnlinePlayerNameRegistry.register("ChronoWeave");
        assertTrue(OnlinePlayerNameRegistry.snapshot().contains("Steve_123"));

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("docs.loom.example".equals(req.host()) && "/loom".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(
                        ex,
                        200,
                        "text/html; charset=utf-8",
                        "<html><head><title>Temporal Loom</title></head><body>"
                                + "<p>The Temporal Loom is powered by connecting FE energy cables to the bottom face.</p>"
                                + "</body></html>");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeSettings settings = new ExternalKnowledgeSettings(
                    () -> tempDir.resolve("aria-external-knowledge.json"), k -> null, k -> null);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    settings, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor loomDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK",
                    "chronoweave:temporal_loom",
                    "chronoweave",
                    "Temporal Loom",
                    "block.chronoweave.temporal_loom",
                    "chronoweave",
                    "ChronoWeave",
                    "1.0.0",
                    "1.21.1",
                    "neoforge",
                    List.of("https://docs.loom.example/loom"),
                    "CONFIRMED");

            // 1. Registered online player "Steve_123" MUST be blocked with 0 outbound requests!
            RetrievalResponse blocked = service.retrieve(
                    new RetrievalRequest(
                            OperationKind.LOOKUP_MOD_DOCUMENTATION,
                            "Steve_123 asked how to power the loom",
                            loomDesc,
                            "1.0.0",
                            "1.21.1",
                            1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, blocked.status());
            assertEquals("privacy_refused:player_name", blocked.detailMessage());
            assertEquals(0, stub.requestCount(), "Blocked online player query must make ZERO network requests");

            // 2. Online players named "Loom" / "ChronoWeave" colliding with public displayName/modName are allowed!
            RetrievalResponse allowed = service.retrieve(
                    new RetrievalRequest(
                            OperationKind.LOOKUP_MOD_DOCUMENTATION,
                            "How to power the ChronoWeave Temporal Loom",
                            loomDesc,
                            "1.0.0",
                            "1.21.1",
                            1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, allowed.status());
            assertFalse(allowed.documents().isEmpty());

            // 3. Unregistering "Steve_123" removes it from snapshot and unblocks cleanly
            OnlinePlayerNameRegistry.unregister("steve_123");
            assertFalse(OnlinePlayerNameRegistry.snapshot().contains("Steve_123"));
            RetrievalResponse afterLogout = service.retrieve(
                    new RetrievalRequest(
                            OperationKind.LOOKUP_MOD_DOCUMENTATION,
                            "Steve_123 asked how to power the Temporal Loom",
                            loomDesc,
                            "1.0.0",
                            "1.21.1",
                            1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, afterLogout.status());
        }
    }

    @Test
    void requestBudgetViewEnforcesStrictCapAcrossRequestsRobotsAndRedirectsAndSharesCooldowns() throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("/redir".equals(req.path())) {
                LoopbackStubHttpTransport.sendRedirect(ex, 302, "/final");
                return;
            }
            if ("/limit".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(
                        ex, 429, "application/json", "{}", java.util.Map.of("Retry-After", "60"));
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "ok:" + req.path());
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient root = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            ExternalFetchClient budgeted = root.withRequestBudget(10);
            assertEquals(0, budgeted.requestCount());

            // Fixed API host: 10 requests succeed, 11th returns REQUEST_BUDGET_EXCEEDED without hitting transport!
            for (int i = 1; i <= 10; i++) {
                FetchOutcome res = budgeted.get(
                        "https://api.modrinth.com/v2/project/mod" + i,
                        "application/json",
                        BASE_TIME_MS + 5_000L,
                        CancellationToken.NONE);
                assertEquals(FetchOutcome.Status.OK, res.status());
                assertEquals(i, budgeted.requestCount());
            }
            int requestsAtCap = stub.requestCount();
            assertEquals(10, requestsAtCap);

            FetchOutcome overBudget = budgeted.get(
                    "https://api.modrinth.com/v2/project/mod11",
                    "application/json",
                    BASE_TIME_MS + 5_000L,
                    CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED, overBudget.status());
            assertEquals("request_budget_exceeded", overBudget.detail());
            assertEquals(10, budgeted.requestCount());
            assertEquals(requestsAtCap, stub.requestCount(), "Over-budget call must trigger 0 wire requests");

            // Robots.txt + redirects also count against budget!
            ExternalFetchClient smallBudget = root.withRequestBudget(2);
            // Non-fixed host with redirect needs: /robots.txt (1) + /redir (2) + /final (3 -> exceeded!)
            FetchOutcome redirOver = smallBudget.get(
                    "https://docs.budget.example/redir",
                    "text/plain",
                    BASE_TIME_MS + 5_000L,
                    CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED, redirOver.status());
            assertEquals(2, smallBudget.requestCount());

            // Cooldown recorded on budgeted view is shared back with root client!
            ExternalFetchClient cooldownView = root.withRequestBudget(5);
            FetchOutcome limited = cooldownView.get(
                    "https://api.github.com/limit",
                    "application/json",
                    BASE_TIME_MS + 5_000L,
                    CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.RATE_LIMITED, limited.status());
            assertTrue(root.isHostCoolingDown("api.github.com"), "Budget view must share cooldown state with root");
        }
    }

    @Test
    void diskCacheStoresPageLinksAndReportsPageExpiresAtMs(@TempDir Path tempDir) {
        assertEquals(1_048_576, UrlSecurityPolicy.MAX_TEXT_RESPONSE_BYTES);
        assertEquals(3_000, SafeExternalHttpClient.MAX_SINGLE_REQUEST_MS);

        MutableClock clock = new MutableClock(BASE_TIME_MS);
        ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("links_cache"), clock, 32, 1024 * 1024L);

        // C7: getPageExpiresAtMs returns exact expiry timestamp when present & unexpired
        CachedPage page = new CachedPage(
                "Official Docs", "https://docs.example.com/", "Home", "mod", "1.0", "1.21.1", "Welcome", BASE_TIME_MS);
        cache.putPage("generic_html", "https://docs.example.com/", "1.0", "1.21.1", page, 3600L);
        assertEquals(
                Optional.of(BASE_TIME_MS + 3_600_000L),
                cache.getPageExpiresAtMs("generic_html", "https://docs.example.com/", "1.0", "1.21.1"));

        // C1: putPageLinks / getPageLinks round-trips clean URL + anchorText list
        List<TextAndHtmlExtractor.ExtractedLink> links = List.of(
                new TextAndHtmlExtractor.ExtractedLink("https://docs.example.com/loom", "Temporal Loom"),
                new TextAndHtmlExtractor.ExtractedLink("https://docs.example.com/relay", "Chrono Relay"));
        cache.putPageLinks("generic_html", "https://docs.example.com/", "1.0", "1.21.1", links, 3600L);
        Optional<List<TextAndHtmlExtractor.ExtractedLink>> readLinks =
                cache.getPageLinks("generic_html", "https://docs.example.com/", "1.0", "1.21.1");
        assertEquals(Optional.of(links), readLinks);

        // Expiry clears both getPageExpiresAtMs and getPageLinks
        clock.advanceSeconds(3601L);
        assertEquals(
                Optional.empty(),
                cache.getPageExpiresAtMs("generic_html", "https://docs.example.com/", "1.0", "1.21.1"));
        assertEquals(
                Optional.empty(),
                cache.getPageLinks("generic_html", "https://docs.example.com/", "1.0", "1.21.1"));
    }
}
