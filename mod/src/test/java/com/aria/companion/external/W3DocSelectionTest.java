package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.LoopbackStubHttpTransport.ManualCancellationToken;
import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.external.LoopbackStubHttpTransport.StubRequest;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * W3 (subject-first evidence / document selection) offline L2 integration tests and reproducers
 * exercising {@link RouteBExternalKnowledgeService} and {@link SourceDiscoveryOrchestrator} over
 * {@link LoopbackStubHttpTransport} with strictly synthetic, never-adapted mod namespaces
 * ({@code mossbloom}, {@code starfen}, {@code briarhearth}).
 *
 * <p>Zero live internet calls, zero paid credentials, zero copied wiki prose.
 */
class W3DocSelectionTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L;
    private static final String MC_CURRENT = "1.21.1";
    private static final String MC_OLD = "1.19.2";
    private static final String MOD_CURRENT = "2.3.0";
    private static final String MOD_OLD = "1.0.0";
    private static final String ROBOTS_ALLOW = "User-agent: *\nAllow: /\n";
    private static final String ROBOTS_DISALLOW = "User-agent: *\nDisallow: /\n";

    private static final String LANDING_HTML_MOSSBLOOM = """
            <!DOCTYPE html>
            <html>
            <head><title>Mossbloom Documentation</title></head>
            <body>
              <main>
                <h1>Mossbloom Documentation</h1>
                <p>Mossbloom is a pastoral farming mod featuring the Dew Lantern alongside reed baskets and compost troughs.</p>
                <p>Minecraft version: 1.21.1</p>
              </main>
            </body>
            </html>
            """;

    private static final String LANDING_HTML_MOSSBLOOM_ALT = """
            <!DOCTYPE html>
            <html>
            <head><title>Mossbloom Home</title></head>
            <body>
              <main>
                <h1>Mossbloom Home</h1>
                <p>Welcome to the Mossbloom compendium covering the Dew Lantern, fern planters, and rainwater barrels.</p>
                <p>Minecraft version: 1.21.1</p>
              </main>
            </body>
            </html>
            """;

    private static final String WIKI_MAIN_PAGE_MOSSBLOOM = """
            <!DOCTYPE html>
            <html>
            <head><title>Main Page</title></head>
            <body>
              <main>
                <h1>Mossbloom Wiki Main Page</h1>
                <p>This index introduces Mossbloom crops and briefly mentions the Dew Lantern for evening gardens.</p>
                <p>Minecraft version: 1.21.1</p>
              </main>
            </body>
            </html>
            """;

    private static final String DEDICATED_CURRENT_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern Guide</title></head>
            <body>
              <main>
                <h1>Dew Lantern Guide</h1>
                <p>The Dew Lantern hydrates tilled moss soil overnight and shines across a nine-block radius using condensed dew.</p>
                <p>Minecraft version: 1.21.1</p>
                <p>Mod version: 2.3.0</p>
              </main>
            </body>
            </html>
            """;

    private static final String DEDICATED_CURRENT_ALT_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern Field Manual</title></head>
            <body>
              <main>
                <h1>Dew Lantern Field Manual</h1>
                <p>Hang a Dew Lantern beneath cedar beams to speed spore sprout growth during quiet drizzle.</p>
                <p>Minecraft version: 1.21.1</p>
                <p>Mod version: 2.3.0</p>
              </main>
            </body>
            </html>
            """;

    private static final String DEDICATED_OLD_MC_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern Legacy Guide</title></head>
            <body>
              <main>
                <h1>Dew Lantern Legacy Guide</h1>
                <p>The Dew Lantern burns an amber resin wick and warms a three-block patch of dry loam.</p>
                <p>Minecraft version: 1.19.2</p>
              </main>
            </body>
            </html>
            """;

    private static final String DEDICATED_OLD_MOD_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern Early Edition</title></head>
            <body>
              <main>
                <h1>Dew Lantern Early Edition</h1>
                <p>The Dew Lantern consumes crushed peat pellets in early releases to glow softly near crops.</p>
                <p>Mod version: 1.0.0</p>
              </main>
            </body>
            </html>
            """;

    private static final String DEDICATED_CURRENT_MOD_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern Current Edition</title></head>
            <body>
              <main>
                <h1>Dew Lantern Current Edition</h1>
                <p>The Dew Lantern refills automatically from morning mist canisters without consuming peat pellets.</p>
                <p>Mod version: 2.3.0</p>
              </main>
            </body>
            </html>
            """;

    private static final String DEDICATED_UNKNOWN_VER_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern Reference</title></head>
            <body>
              <main>
                <h1>Dew Lantern Reference</h1>
                <p>The Dew Lantern emits gentle emerald light and can be toggled with an empty hand beside garden beds.</p>
              </main>
            </body>
            </html>
            """;

    private static final String OFF_TOPIC_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Compost Trough Notes</title></head>
            <body>
              <main>
                <h1>Compost Trough Notes</h1>
                <p>Fill the wooden compost trough with fallen birch leaves to produce rich mulch after sunset.</p>
              </main>
            </body>
            </html>
            """;

    private static final String JS_ONLY_SHELL_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Dew Lantern</title></head>
            <body>
              <div id="app"></div>
              <noscript>Please enable JavaScript to view this documentation site.</noscript>
              <script src="/assets/app.js"></script>
            </body>
            </html>
            """;

    private static final String BOT_CHALLENGE_HTML = """
            <!DOCTYPE html>
            <html>
            <head><title>Just a moment...</title></head>
            <body><p>Just a moment... Verify you are human to pass this captcha check.</p></body>
            </html>
            """;

    private static final String GITHUB_DEW_LANTERN_MD = """
            # Dew Lantern

            The Dew Lantern hydrates tilled moss soil overnight and links cleanly with rainwater channels.

            Minecraft version: 1.21.1
            Mod version: 2.3.0
            """;

    private static final String GITHUB_README_MOSSBLOOM_MD = """
            # Mossbloom

            Mossbloom is a botanical farming mod. Highlights include the Dew Lantern, reed baskets, and clover hedges.

            Minecraft version: 1.21.1
            """;

    // =========================================================================
    // 1. Reproducer A: landing page crowds out dedicated subject page
    // =========================================================================

    @Test
    void reproA_sameRankLandingBeforeDedicated_max1_selectsDedicated(@TempDir Path tempDir) throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landingUrl, dedicatedUrl), 1), CancellationToken.NONE);
            String obs = observe("reproA_sameRank_fwd_max1", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
            assertDocMatches(res.documents().get(0), dedicatedUrl, "hydrates tilled moss soil", false, obs);
        }
    }

    @Test
    void reproA_sameRankDedicatedBeforeLanding_max1_selectsDedicated(@TempDir Path tempDir) throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(dedicatedUrl, landingUrl), 1), CancellationToken.NONE);
            String obs = observe("reproA_sameRank_rev_max1", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
            assertEquals(0L, stub.countForHost("docs.mossbloom.example"),
                    "Dedicated current first candidate must not fetch trailing landing page: " + obs);
        }
    }

    @Test
    void reproA_docsIndexPage_max1_selectsDedicatedWithProvenanceAndWarmReplay(@TempDir Path tempDir)
            throws Exception {
        String indexUrl = "https://docs.mossbloom.example/docs/index";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String indexHtml = LANDING_HTML_MOSSBLOOM.replace("Mossbloom Documentation", "Index");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/docs/index", indexHtml,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir.resolve("cold"), stub);
            RetrievalRequest req = dewLanternRequest(List.of(indexUrl, dedicatedUrl), 1);
            RetrievalResponse cold = h.service.retrieve(req, CancellationToken.NONE);
            String obsCold = observe("reproA_docsIndex_cold", cold, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertEquals(RetrievalStatus.OK, cold.status(), obsCold);
            assertEquals(List.of(dedicatedUrl), urls(cold), obsCold);
            ExternalDocumentEvidence doc = cold.documents().get(0);
            assertDocMatches(doc, dedicatedUrl, "hydrates tilled moss soil", false, obsCold);
            assertEquals("Official Docs (guide.mossbloom.example)", doc.sourceName(), obsCold);
            assertEquals(5, stub.requestCount(), obsCold);

            stub.clearObserved();
            RetrievalResponse warm = h.service.retrieve(req, CancellationToken.NONE);
            String obsWarm = observe("reproA_docsIndex_warm", warm, stub, h.cache);
            assertTrue(warm.fromCache(), obsWarm);
            assertEquals(0, stub.requestCount(), obsWarm);
            assertEquals(cold.documents(), warm.documents(), obsWarm);

            // C7 provenance: discarded 1h-remaining /docs/index must not shorten selected fresh dedicated TTL
            stub.clearObserved();
            Harness hProv = newHarness(tempDir.resolve("prov"), stub);
            hProv.service.retrieve(dewLanternRequest(List.of(indexUrl), 1), CancellationToken.NONE);
            hProv.clock.advanceSeconds(47L * 3600L);
            hProv.cache.queryTtls.clear();
            stub.clearObserved();
            RetrievalResponse provRes = hProv.service.retrieve(req, CancellationToken.NONE);
            String obsProv = observe("reproA_docsIndex_c7Prov", provRes, stub, hProv.cache);
            assertEquals(List.of(dedicatedUrl), urls(provRes), obsProv);
            assertEquals(List.of(ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS), hProv.cache.queryTtls, obsProv);
        }
    }

    @Test
    void reproA_titleOnlyIndexAndIndexMd_max1_selectsDedicated(@TempDir Path tempDir) throws Exception {
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String indexTitleHtml = LANDING_HTML_MOSSBLOOM.replace("Mossbloom Documentation", "Index");
        String suffixedIndexHtml = LANDING_HTML_MOSSBLOOM.replace("Mossbloom Documentation", "Index - Mossbloom Docs");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/start", indexTitleHtml,
                "docs.mossbloom.example|/start_suffixed", suffixedIndexHtml,
                "docs.mossbloom.example|/docs/index.md", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h1 = newHarness(tempDir.resolve("title"), stub);
            RetrievalResponse r1 = h1.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/start", dedicatedUrl), 1),
                    CancellationToken.NONE);
            String obs1 = observe("reproA_titleIndex_start", r1, stub, h1.cache);

            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("suffixed"), stub);
            RetrievalResponse r2 = h2.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/start_suffixed", dedicatedUrl), 1),
                    CancellationToken.NONE);
            String obs2 = observe("reproA_titleIndex_suffixed", r2, stub, h2.cache);

            stub.clearObserved();
            Harness h3 = newHarness(tempDir.resolve("indexmd"), stub);
            RetrievalResponse r3 = h3.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/docs/index.md", dedicatedUrl), 1),
                    CancellationToken.NONE);
            String obs3 = observe("reproA_docsIndexMd", r3, stub, h3.cache);

            assertEquals(List.of(dedicatedUrl), urls(r1), obs1);
            assertEquals(List.of(dedicatedUrl), urls(r2), obs2);
            assertEquals(List.of(dedicatedUrl), urls(r3), obs3);
        }
    }

    @Test
    void reproA_indexNegativeControls_articlePagesNotPenalized(@TempDir Path tempDir) throws Exception {
        assertFalse(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/items/index_card", "Index Card Guide"));
        assertFalse(PassageSelector.isLandingOrIndexUrl(
                "https://wiki.mossbloom.example/wiki/Corporea_Index", "Corporea Index"));
        assertFalse(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/items/dew_lantern_index", "Dew Lantern Index"));

        String cardUrl = "https://docs.mossbloom.example/items/index_card";
        String cardAlt = "https://guide.mossbloom.example/items/index_card";
        String nestedUrl = "https://docs.mossbloom.example/items/dew_lantern/index";
        String nestedAlt = "https://guide.mossbloom.example/items/dew_lantern";
        String literalUrl = "https://wiki.mossbloom.example/wiki/Index";
        String literalAlt = "https://guide.mossbloom.example/items/index_manual";
        String cardHtml = DEDICATED_CURRENT_HTML.replace("Dew Lantern", "Index Card");
        String literalHtml = DEDICATED_CURRENT_HTML
                .replace("Dew Lantern Guide", "Index")
                .replace("Dew Lantern", "Index");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/index_card", cardHtml,
                "guide.mossbloom.example|/items/index_card", cardHtml,
                "docs.mossbloom.example|/items/dew_lantern/index", DEDICATED_CURRENT_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_ALT_HTML,
                "wiki.mossbloom.example|/wiki/Index", literalHtml,
                "guide.mossbloom.example|/items/index_manual", literalHtml))) {
            ExternalKnowledgeLookupDescriptor cardDesc = new ExternalKnowledgeLookupDescriptor(
                    "ITEM", "mossbloom:index_card", "mossbloom", "Index Card",
                    "item.mossbloom.index_card", "mossbloom", "Mossbloom",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(cardUrl, cardAlt), "CONFIRMED");
            Harness h1 = newHarness(tempDir.resolve("card"), stub);
            RetrievalResponse r1 = h1.service.retrieve(new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "index card", cardDesc, MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs1 = observe("neg_indexCard", r1, stub, h1.cache);
            assertEquals(List.of(cardUrl), urls(r1), obs1);
            assertEquals(0L, stub.countForHost("guide.mossbloom.example"), obs1);
            assertEquals(3, stub.requestCount(), obs1);

            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("nested"), stub);
            RetrievalResponse r2 = h2.service.retrieve(
                    dewLanternRequest(List.of(nestedUrl, nestedAlt), 1), CancellationToken.NONE);
            String obs2 = observe("neg_nestedSubjectIndex_max1", r2, stub, h2.cache);
            assertEquals(List.of(nestedUrl), urls(r2), obs2);
            assertEquals(0L, stub.countForHost("guide.mossbloom.example"), obs2);
            assertEquals(3, stub.requestCount(), obs2);

            stub.clearObserved();
            RetrievalResponse r2Max2 = h2.service.retrieve(
                    dewLanternRequest(List.of(nestedUrl, nestedAlt), 2), CancellationToken.NONE);
            String obs2b = observe("neg_nestedSubjectIndex_max2", r2Max2, stub, h2.cache);
            assertEquals(List.of(nestedUrl, nestedAlt), urls(r2Max2), obs2b);

            stub.clearObserved();
            ExternalKnowledgeLookupDescriptor literalDesc = new ExternalKnowledgeLookupDescriptor(
                    "ITEM", "mossbloom:index", "mossbloom", "Index",
                    "item.mossbloom.index", "mossbloom", "Mossbloom",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(literalUrl, literalAlt), "CONFIRMED");
            Harness h3 = newHarness(tempDir.resolve("literal"), stub);
            RetrievalResponse r3 = h3.service.retrieve(new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "index", literalDesc, MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs3 = observe("neg_literalItemIndex", r3, stub, h3.cache);
            assertEquals(List.of(literalUrl), urls(r3), obs3);
            assertEquals(0L, stub.countForHost("guide.mossbloom.example"), obs3);
            assertEquals(3, stub.requestCount(), obs3);
        }
    }

    // Post-snapshot addition (after 72-test BEFORE-edit snapshot on 3b0dfd2): #71.3 / #71.4
    @Test
    void reproA_indexRootAlwaysLandingAndMultiSeparatorTitle() {
        ExternalKnowledgeLookupDescriptor modDesc = new ExternalKnowledgeLookupDescriptor(
                "MOD", "mossbloom", "mossbloom", "Mossbloom", "", "mossbloom", "Mossbloom",
                MOD_CURRENT, MC_CURRENT, "neoforge", List.of(), "CONFIRMED");
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/docs/index", "Mossbloom", modDesc));
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/1.21.1/index", "Mossbloom", modDesc));

        ExternalKnowledgeLookupDescriptor indexItem = new ExternalKnowledgeLookupDescriptor(
                "ITEM", "mossbloom:index", "mossbloom", "Index", "item.mossbloom.index",
                "mossbloom", "Mossbloom", MOD_CURRENT, MC_CURRENT, "neoforge", List.of(), "CONFIRMED");
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/index.html", "Index", indexItem));
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/docs/index", "Index", indexItem));
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/doc/index.md", "Index", indexItem));
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/home", "Index", indexItem));
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://github.com/mossbloom-team/mossbloom/wiki/Home", "Index", indexItem));
        assertFalse(PassageSelector.isLandingOrIndexUrl(
                "https://wiki.mossbloom.example/wiki/Index", "Index", indexItem));
        assertFalse(PassageSelector.isLandingOrIndexUrl(
                "https://wiki.mossbloom.example/w/index.php?title=Index", "Index", indexItem));

        ExternalKnowledgeLookupDescriptor waystoneDesc = new ExternalKnowledgeLookupDescriptor(
                "BLOCK", "waystones:waystone", "waystones", "Waystone", "block.waystones.waystone",
                "waystones", "Waystones", MOD_CURRENT, MC_CURRENT, "neoforge", List.of(), "CONFIRMED");
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.waystones.example/index.html", "Waystones Documentation", waystoneDesc));

        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/start", "Index | Mossbloom - Official Docs"));
        assertTrue(PassageSelector.isLandingOrIndexUrl(
                "https://docs.mossbloom.example/start", "Index | Mossbloom - Official Docs",
                mossbloomDewLantern(List.of())));
        System.out.println("W3_OBS | post_indexRootAndMultiSep | ok=true");
    }

    @Test
    void reproA_crossRankDocsLandingVsGitHubDocsFile_max1_selectsGitHubDoc(@TempDir Path tempDir) throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String repoUrl = "https://github.com/mossbloom-team/mossbloom";
        String expectedHtmlUrl = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern.md";
        String listingJson = """
                [
                  {
                    "type": "file",
                    "name": "dew_lantern.md",
                    "path": "docs/dew_lantern.md",
                    "download_url": "https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern.md",
                    "html_url": "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern.md"
                  }
                ]
                """;
        for (boolean reverseDeclared : new boolean[] {false, true}) {
            Path caseDir = tempDir.resolve(reverseDeclared ? "rev" : "fwd");
            try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
                if (handleRobotsAllow(req, ex)) {
                    return;
                }
                if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                    sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", landingUrl, repoUrl);
                    return;
                }
                if ("docs.mossbloom.example".equals(req.host()) && "/".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", LANDING_HTML_MOSSBLOOM);
                    return;
                }
                if ("api.github.com".equals(req.host())
                        && "/repos/mossbloom-team/mossbloom/contents/docs".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json", listingJson);
                    return;
                }
                if ("raw.githubusercontent.com".equals(req.host())
                        && "/mossbloom-team/mossbloom/main/docs/dew_lantern.md".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                    return;
                }
                LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
            })) {
                Harness h = newHarness(caseDir, stub);
                List<String> declared = reverseDeclared ? List.of(repoUrl, landingUrl) : List.of(landingUrl, repoUrl);
                RetrievalResponse res = h.service.retrieve(dewLanternRequest(declared, 1), CancellationToken.NONE);
                String obs = observe("reproA_docsVsGh_" + (reverseDeclared ? "rev" : "fwd"), res, stub, h.cache);
                stub.assertAllRequestsHygiene();
                assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
                assertEquals(RetrievalStatus.OK, res.status(), obs);
                assertEquals(List.of(expectedHtmlUrl), urls(res), obs);
                assertDocMatches(res.documents().get(0), expectedHtmlUrl, "rainwater channels", false, obs);
            }
        }
    }

    @Test
    void reproA_crossRankWikiMainPageFallbackVsGuide_max1_selectsGuide(@TempDir Path tempDir) throws Exception {
        String wikiMain = "https://wiki.mossbloom.example/wiki/Main_Page";
        String guideUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "wiki.mossbloom.example|/wiki/Main_Page", WIKI_MAIN_PAGE_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(wikiMain, guideUrl), 1), CancellationToken.NONE);
            String obs = observe("reproA_wikiMainVsGuide_max1", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(guideUrl), urls(res), obs);
            assertDocMatches(res.documents().get(0), guideUrl, "hydrates tilled moss soil", false, obs);
        }
    }

    @Test
    void reproA_crossRankGitHubReadmeVsOtherHtmlDedicated_max1_selectsDedicated(@TempDir Path tempDir)
            throws Exception {
        String repoUrl = "https://github.com/mossbloom-team/mossbloom";
        String dedicatedUrl = "https://mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", repoUrl);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/readme".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_README_MOSSBLOOM_MD);
                return;
            }
            if ("mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(repoUrl, dedicatedUrl), 1), CancellationToken.NONE);
            String obs = observe("reproA_ghReadmeVsHtml_max1", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
        }
    }

    @Test
    void reproA_oneLandingPlusTwoDedicated_max2_returnsBothDedicated(@TempDir Path tempDir) throws Exception {
        String landing = "https://docs.mossbloom.example/";
        String ded1 = "https://guide.mossbloom.example/items/dew_lantern";
        String ded2 = "https://guides.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML,
                "guides.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_ALT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landing, ded1, ded2), 2), CancellationToken.NONE);
            String obs = observe("reproA_1landing2ded_max2", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(ded1, ded2), urls(res), obs);
        }
    }

    @Test
    void reproA_twoLandingsPlusOneDedicated_max2_returnsOnlyDedicated(@TempDir Path tempDir) throws Exception {
        String landing1 = "https://docs.mossbloom.example/";
        String landing2 = "https://doc.mossbloom.example/";
        String ded1 = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "doc.mossbloom.example|/", LANDING_HTML_MOSSBLOOM_ALT,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landing1, landing2, ded1), 2), CancellationToken.NONE);
            String obs = observe("reproA_2landing1ded_max2", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(ded1), urls(res), obs);
        }
    }

    @Test
    void reproA_sameSiteLandingLinkingToDedicated_positiveControlColdAndWarm(@TempDir Path tempDir) throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String dedicatedUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String landingWithLink = """
                <!DOCTYPE html>
                <html>
                <head><title>Mossbloom Documentation</title></head>
                <body>
                  <main>
                    <h1>Mossbloom Documentation</h1>
                    <p>Overview mentioning the Dew Lantern. Read the <a href="/items/dew_lantern">Dew Lantern</a> guide.</p>
                  </main>
                </body>
                </html>
                """;
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", landingWithLink,
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse cold = h.service.retrieve(
                    dewLanternRequest(List.of(landingUrl), 1), CancellationToken.NONE);
            String obsCold = observe("reproA_sameSiteLink_cold", cold, stub, h.cache);
            assertEquals(RetrievalStatus.OK, cold.status(), obsCold);
            assertEquals(List.of(dedicatedUrl), urls(cold), obsCold);

            stub.clearObserved();
            RetrievalResponse warmDistinct = h.service.retrieve(
                    new RetrievalRequest(
                            OperationKind.LOOKUP_MOD_DOCUMENTATION,
                            "dew lantern radius",
                            mossbloomDewLantern(List.of(landingUrl)),
                            MOD_CURRENT,
                            MC_CURRENT,
                            1),
                    CancellationToken.NONE);
            String obsWarm = observe("reproA_sameSiteLink_warmPage", warmDistinct, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(warmDistinct), obsWarm);
            assertTrue(warmDistinct.fromCache(), obsWarm);
            assertEquals(0, stub.requestCount(), obsWarm);
        }
    }

    // =========================================================================
    // 2. Reproducer B: incompatible version crowds out current / unknown
    // =========================================================================

    @Test
    void reproB_mcMismatchBeforeCurrent_max1_selectsCurrent(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, curUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_mc_fwd_max1", res, stub, h.cache);
            stub.assertAllRequestsHygiene();
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertDocMatches(res.documents().get(0), curUrl, "hydrates tilled moss soil", false, obs);
            assertEquals(MC_CURRENT, res.documents().get(0).minecraftVersion(), obs);
        }
    }

    @Test
    void reproB_mcCurrentBeforeMismatch_max1_selectsCurrent(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(curUrl, oldUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_mc_rev_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(0L, stub.countForHost("docs.mossbloom.example"), obs);
        }
    }

    @Test
    void reproB_modVersionMismatchBeforeCurrent_max1_selectsCurrent(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MOD_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_MOD_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, curUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_mod_fwd_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertEquals(MOD_CURRENT, res.documents().get(0).modVersion(), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproB_modVersionCurrentBeforeMismatch_max1_selectsCurrent(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MOD_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_MOD_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(curUrl, oldUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_mod_rev_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertEquals(MOD_CURRENT, res.documents().get(0).modVersion(), obs);
            assertEquals(0L, stub.countForHost("docs.mossbloom.example"), obs);
        }
    }

    @Test
    void reproB_modPatchDiffBeforeExact_max1_selectsExact(@TempDir Path tempDir) throws Exception {
        String patchUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String exactUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String patchHtml = DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3.1");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", patchHtml,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_MOD_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(patchUrl, exactUrl), 1);
            assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("2.3.1", "", req));
            RetrievalResponse res = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("reproB_patch_fwd_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(exactUrl), urls(res), obs);
            assertEquals(MOD_CURRENT, res.documents().get(0).modVersion(), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(5, stub.requestCount(), obs);
        }
    }

    @Test
    void reproB_modExactBeforePatchDiff_max1_selectsExactWithoutProbing(@TempDir Path tempDir) throws Exception {
        String patchUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String exactUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String patchHtml = DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3.1");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", patchHtml,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_MOD_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(exactUrl, patchUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_patch_rev_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(exactUrl), urls(res), obs);
            assertEquals(MOD_CURRENT, res.documents().get(0).modVersion(), obs);
            assertEquals(0L, stub.countForHost("docs.mossbloom.example"), obs);
            assertEquals(3, stub.requestCount(), obs);
        }
    }

    @Test
    void reproB_modPatchDiffWithoutBetterAlternative_keepsPatchDiffWithNoMismatchFlag(@TempDir Path tempDir)
            throws Exception {
        String patchUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String patchHtml = DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3.1");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", patchHtml,
                "guide.mossbloom.example|/items/old", DEDICATED_OLD_MOD_HTML,
                "guide.mossbloom.example|/items/unk", DEDICATED_UNKNOWN_VER_HTML))) {
            String[] tags = {"404", "mismatch", "unknown"};
            String[] alts = {
                "https://guide.mossbloom.example/items/missing",
                "https://guide.mossbloom.example/items/old",
                "https://guide.mossbloom.example/items/unk"
            };
            RetrievalResponse[] results = new RetrievalResponse[3];
            String[] obs = new String[3];
            int[] reqCounts = new int[3];
            for (int i = 0; i < 3; i++) {
                stub.clearObserved();
                Harness h = newHarness(tempDir.resolve(tags[i]), stub);
                results[i] = h.service.retrieve(
                        dewLanternRequest(List.of(patchUrl, alts[i]), 1), CancellationToken.NONE);
                reqCounts[i] = stub.requestCount();
                obs[i] = observe("reproB_patch_vs_" + tags[i], results[i], stub, h.cache);
            }
            for (int i = 0; i < 3; i++) {
                assertEquals(RetrievalStatus.OK, results[i].status(), obs[i]);
                assertEquals(List.of(patchUrl), urls(results[i]), obs[i]);
                assertEquals("2.3.1", results[i].documents().get(0).modVersion(), obs[i]);
                assertFalse(results[i].documents().get(0).versionMismatchPossible(), obs[i]);
                assertEquals(5, reqCounts[i], "Patch-diff 2.3.1 must probe candidate 2: " + obs[i]);
            }
        }
    }

    @Test
    void reproB_modPartialAndMcPlusPatchDiff_max1_selectsExact(@TempDir Path tempDir) throws Exception {
        String partialUrl = "https://docs.mossbloom.example/items/partial";
        String mcPatchUrl = "https://docs.mossbloom.example/items/mc_patch";
        String patchUrl = "https://docs.mossbloom.example/items/patch";
        String unkUrl = "https://doc.mossbloom.example/items/unk";
        String exactModUrl = "https://guide.mossbloom.example/items/exact_mod";
        String exactBothUrl = "https://guide.mossbloom.example/items/exact_both";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/partial", DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3"),
                "docs.mossbloom.example|/items/mc_patch", DEDICATED_CURRENT_HTML.replace("2.3.0", "2.3.1"),
                "docs.mossbloom.example|/items/patch", DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3.1"),
                "doc.mossbloom.example|/items/unk", DEDICATED_UNKNOWN_VER_HTML,
                "guide.mossbloom.example|/items/exact_mod", DEDICATED_CURRENT_MOD_HTML,
                "guide.mossbloom.example|/items/exact_both", DEDICATED_CURRENT_HTML))) {
            Harness h1 = newHarness(tempDir.resolve("partial"), stub);
            RetrievalResponse r1 = h1.service.retrieve(
                    dewLanternRequest(List.of(partialUrl, exactModUrl), 1), CancellationToken.NONE);
            String obs1 = observe("reproB_partial23_vs_230", r1, stub, h1.cache);

            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("mcpatch_mod"), stub);
            RetrievalResponse r2 = h2.service.retrieve(
                    dewLanternRequest(List.of(mcPatchUrl, exactModUrl), 1), CancellationToken.NONE);
            String obs2 = observe("reproB_mc1211_mod231_vs_mod230", r2, stub, h2.cache);

            stub.clearObserved();
            Harness h3 = newHarness(tempDir.resolve("mcpatch_both"), stub);
            RetrievalResponse r3 = h3.service.retrieve(
                    dewLanternRequest(List.of(mcPatchUrl, exactBothUrl), 1), CancellationToken.NONE);
            String obs3 = observe("reproB_mc1211_mod231_vs_both230", r3, stub, h3.cache);

            stub.clearObserved();
            Harness h4 = newHarness(tempDir.resolve("patch_unk_exact"), stub);
            RetrievalResponse r4 = h4.service.retrieve(
                    dewLanternRequest(List.of(patchUrl, unkUrl, exactModUrl), 1), CancellationToken.NONE);
            String obs4 = observe("reproB_patch_unk_exact_max1", r4, stub, h4.cache);

            assertEquals(List.of(exactModUrl), urls(r1), obs1);
            assertEquals(List.of(exactModUrl), urls(r2), obs2);
            assertEquals(List.of(exactBothUrl), urls(r3), obs3);
            assertEquals(List.of(exactModUrl), urls(r4), obs4);
        }
    }

    @Test
    void reproB_max2_partialMcOnlyVsExactBoth_ordersExactFirst(@TempDir Path tempDir) throws Exception {
        String mcOnlyUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String exactBothUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String mcOnlyHtml = DEDICATED_OLD_MC_HTML.replace("1.19.2", "1.21.1");
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", mcOnlyHtml,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(mcOnlyUrl, exactBothUrl), 2), CancellationToken.NONE);
            String obs = observe("reproB_max2_mcOnlyVsExactBoth", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(exactBothUrl, mcOnlyUrl), urls(res), obs);
            assertTrue(res.documents().stream().noneMatch(ExternalDocumentEvidence::versionMismatchPossible), obs);
        }
    }

    @Test
    void reproB_versionFitRank_strictTiersAndTolerantMismatch() {
        RetrievalRequest req = dewLanternRequest(List.of(), 1);
        int exact = SourceDiscoveryOrchestrator.versionFitRank("2.3.0", "1.21.1", req);
        int partialMc = SourceDiscoveryOrchestrator.versionFitRank("", "1.21.1", req);
        int partialMod = SourceDiscoveryOrchestrator.versionFitRank("2.3.0", "", req);
        int inexact = SourceDiscoveryOrchestrator.versionFitRank("2.3.1", "", req);
        int unknown = SourceDiscoveryOrchestrator.versionFitRank("", "", req);
        int mismatch = SourceDiscoveryOrchestrator.versionFitRank("1.0.0", "", req);
        String obs = "W3_OBS | versionFitRank | exact=" + exact + " partialMc=" + partialMc
                + " partialMod=" + partialMod + " inexact231=" + inexact
                + " beta=" + SourceDiscoveryOrchestrator.versionFitRank("2.3.0-beta", "", req)
                + " fourSeg=" + SourceDiscoveryOrchestrator.versionFitRank("2.3.0.1", "", req)
                + " wild=" + SourceDiscoveryOrchestrator.versionFitRank("2.3.x", "", req)
                + " mcPrefOld=" + SourceDiscoveryOrchestrator.versionFitRank("1.19.2-2.3.0", "", req)
                + " unknown=" + unknown + " mismatch=" + mismatch;
        System.out.println(obs);

        assertTrue(exact < partialMc, obs);
        assertEquals(partialMc, partialMod, obs);
        assertTrue(partialMod < inexact, obs);
        assertTrue(inexact < unknown, obs);
        assertTrue(unknown < mismatch, obs);

        assertEquals(exact, SourceDiscoveryOrchestrator.versionFitRank("v2.3.0+build.7", "1.21.1", req), obs);
        assertEquals(exact, SourceDiscoveryOrchestrator.versionFitRank("1.21.1-2.3.0", "1.21.1", req), obs);
        assertEquals(partialMod, SourceDiscoveryOrchestrator.versionFitRank("1.21.1-2.3.0", "", req), obs);
        RetrievalRequest installedPrefixed = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "1.21.1-2.3.0", "1.21.1", 1);
        assertEquals(exact, SourceDiscoveryOrchestrator.versionFitRank("2.3.0", "1.21.1", installedPrefixed), obs);

        for (String v : List.of("2.3", "2.3.x", "2.3.0.1", "2.3.0-beta", "2.3.0-neoforge", "1.19.2-2.3.0")) {
            assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch(v, "", req), "tolerant: " + v);
            assertEquals(inexact, SourceDiscoveryOrchestrator.versionFitRank(v, "", req), "inexact: " + v);
        }
        assertEquals(inexact, SourceDiscoveryOrchestrator.versionFitRank("2.3.1", "1.21.1", req), obs);
        assertEquals(mismatch, SourceDiscoveryOrchestrator.versionFitRank("2.3.0", "1.19.2", req), obs);

        RetrievalRequest req1210 = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "", "1.21.0", 1);
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "1.21", req1210));
        assertTrue(SourceDiscoveryOrchestrator.versionFitRank("", "1.21.0", req1210)
                < SourceDiscoveryOrchestrator.versionFitRank("", "1.21", req1210));
        assertTrue(SourceDiscoveryOrchestrator.versionFitRank("", "1.21", req1210)
                < SourceDiscoveryOrchestrator.versionFitRank("", "", req1210));

        RetrievalRequest blankReq = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "", "", 1);
        assertEquals(SourceDiscoveryOrchestrator.versionFitRank("", "", blankReq),
                SourceDiscoveryOrchestrator.versionFitRank("2.3.0", "1.21.1", blankReq));

        // Post-snapshot assertions (after 72-test BEFORE-edit snapshot on 3b0dfd2): #69.2 / #71.2
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("2.3.0+", "", req));
        assertEquals(inexact, SourceDiscoveryOrchestrator.versionFitRank("2.3.0+", "", req));
        RetrievalRequest req120Beta = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "1.2.0-beta", "", 1);
        assertNotEquals(exact, SourceDiscoveryOrchestrator.versionFitRank("beta", "", req120Beta));
        assertEquals(inexact, SourceDiscoveryOrchestrator.versionFitRank("1.2.0", "", req120Beta));
        RetrievalRequest reqBeta = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "beta", "1.2.0", 1);
        assertNotEquals(exact, SourceDiscoveryOrchestrator.versionFitRank("1.2.0-beta", "", reqBeta));
        RetrievalRequest req120Beta1 = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "1.2.0-beta.1", "", 1);
        assertEquals(inexact, SourceDiscoveryOrchestrator.versionFitRank("beta.1", "", req120Beta1));
        assertEquals(unknown, SourceDiscoveryOrchestrator.versionFitRank(", ,", "", req));
        assertEquals(unknown, SourceDiscoveryOrchestrator.versionFitRank("", ", ,", req));
        RetrievalRequest modOnlyReq = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", null, "2.3.0", "", 1);
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("1.19.2-2.3.0", "", modOnlyReq));
        assertEquals(inexact, SourceDiscoveryOrchestrator.versionFitRank("1.19.2-2.3.0", "", modOnlyReq));
        assertEquals(exact, SourceDiscoveryOrchestrator.versionFitRank("2.3.0", "", modOnlyReq));
        assertEquals(10, SourceDiscoveryOrchestrator.documentQualityRank(null, null));
        assertEquals(unknown, SourceDiscoveryOrchestrator.documentQualityRank(
                "https://docs.mossbloom.example/items/dew_lantern", "Dew Lantern Guide",
                "2.3.0", "1.21.1", false, null));
    }

    @Test
    void reproB_mediaWiki_patchDiffThenUnknownThenExact_max1_selectsExact(@TempDir Path tempDir) throws Exception {
        String declared = "https://wiki.mossbloom.example/wiki/Legacy_Dew_Lantern";
        String exactUrl = "https://wiki.mossbloom.example/wiki/Dew_Lantern";
        String patchHtml = DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3.1");
        String unkHtml = DEDICATED_UNKNOWN_VER_HTML.replace("Dew Lantern", "Mist Lantern");
        ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                "ITEM", "mossbloom:dew_lantern", "mossbloom", "Mist Lantern",
                "item.mossbloom.dew_lantern", "mossbloom", "Mossbloom",
                MOD_CURRENT, MC_CURRENT, "neoforge", List.of(declared), "CONFIRMED");
        RetrievalRequest req = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", desc, MOD_CURRENT, MC_CURRENT, 1);

        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "wiki.mossbloom.example|/wiki/Legacy_Dew_Lantern", patchHtml,
                "wiki.mossbloom.example|/wiki/Mist_Lantern", unkHtml,
                "wiki.mossbloom.example|/wiki/Dew_Lantern", DEDICATED_CURRENT_MOD_HTML))) {
            Harness h = newHarness(tempDir.resolve("with_exact"), stub);
            RetrievalResponse res = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("reproB_mw_patchUnkExact", res, stub, h.cache);
            assertEquals(List.of(exactUrl), urls(res), obs);
            assertEquals(MOD_CURRENT, res.documents().get(0).modVersion(), obs);
        }

        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "wiki.mossbloom.example|/wiki/Legacy_Dew_Lantern", patchHtml,
                "wiki.mossbloom.example|/wiki/Mist_Lantern", unkHtml))) {
            Harness h = newHarness(tempDir.resolve("no_exact"), stub);
            RetrievalResponse res = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("reproB_mw_patchUnk404", res, stub, h.cache);
            assertEquals(List.of(declared), urls(res), obs);
            assertEquals("2.3.1", res.documents().get(0).modVersion(), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    // Post-snapshot addition (after 72-test BEFORE-edit snapshot on 3b0dfd2): #71.1 remainingSlots
    @Test
    void reproB_max2_patchThenUnknownThenGitHubTwoExact_returnsBothExact(@TempDir Path tempDir) throws Exception {
        String c1 = "https://docs.mossbloom.example/items/dew_lantern";
        String c2 = "https://doc.mossbloom.example/items/dew_lantern";
        String repoUrl = "https://github.com/mossbloom-team/mossbloom";
        String htmlA = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern_a.md";
        String htmlB = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern_b.md";
        String listing = "[{\"type\":\"file\",\"name\":\"dew_lantern_a.md\",\"path\":\"docs/dew_lantern_a.md\","
                + "\"download_url\":\"https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern_a.md\","
                + "\"html_url\":\"" + htmlA + "\"},"
                + "{\"type\":\"file\",\"name\":\"dew_lantern_b.md\",\"path\":\"docs/dew_lantern_b.md\","
                + "\"download_url\":\"https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern_b.md\","
                + "\"html_url\":\"" + htmlB + "\"}]";
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", repoUrl);
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(
                        ex, 200, "text/html; charset=utf-8", DEDICATED_OLD_MOD_HTML.replace("1.0.0", "2.3.1"));
                return;
            }
            if ("doc.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_UNKNOWN_VER_HTML);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/contents/docs".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", listing);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && (req.path().endsWith("/dew_lantern_a.md") || req.path().endsWith("/dew_lantern_b.md"))) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(c1, c2, repoUrl), 2), CancellationToken.NONE);
            String obs = observe("post_remainingSlots_patchUnkGh2", res, stub, h.cache);
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(htmlA, htmlB), urls(res), obs);
            assertTrue(res.documents().stream().allMatch(
                    d -> MOD_CURRENT.equals(d.modVersion()) && !d.versionMismatchPossible()), obs);
        }
    }

    @Test
    void reproB_crossRankWikiMismatchVsGuideCurrent_max1_selectsGuide(@TempDir Path tempDir) throws Exception {
        String wikiUrl = "https://wiki.mossbloom.example/wiki/Dew_Lantern";
        String guideUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "wiki.mossbloom.example|/wiki/Dew_Lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(wikiUrl, guideUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_wikiOldVsGuideCur_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(guideUrl), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproB_mismatchBeforeUnknown_max1_selectsUnknownWithoutFabricatingVersion(@TempDir Path tempDir)
            throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String unkUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_UNKNOWN_VER_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, unkUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_oldVsUnknown_fwd_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(unkUrl), urls(res), obs);
            ExternalDocumentEvidence doc = res.documents().get(0);
            assertEquals("", doc.minecraftVersion(), "Unknown MC version must stay empty, never fabricated: " + obs);
            assertEquals("", doc.modVersion(), "Unknown mod version must stay empty, never fabricated: " + obs);
            assertFalse(doc.versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproB_unknownBeforeMismatch_max1_selectsUnknownWithoutFabricatingVersion(@TempDir Path tempDir)
            throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String unkUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_UNKNOWN_VER_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(unkUrl, oldUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_oldVsUnknown_rev_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(unkUrl), urls(res), obs);
            assertEquals("", res.documents().get(0).minecraftVersion(), obs);
            assertEquals("", res.documents().get(0).modVersion(), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(0L, stub.countForHost("docs.mossbloom.example"), obs);
        }
    }

    @Test
    void reproB_max2_ordersCurrentBeforeMismatched(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, curUrl), 2), CancellationToken.NONE);
            String obs = observe("reproB_max2_curBeforeOld", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl, oldUrl), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
            assertTrue(res.documents().get(1).versionMismatchPossible(), obs);
            assertEquals(MC_OLD, res.documents().get(1).minecraftVersion(), obs);
        }
    }

    @Test
    void reproB_max2_oneMismatchPlusTwoCurrent_returnsBothCurrent(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String cur1 = "https://guide.mossbloom.example/items/dew_lantern";
        String cur2 = "https://guides.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML,
                "guides.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_ALT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, cur1, cur2), 2), CancellationToken.NONE);
            String obs = observe("reproB_1old2cur_max2", res, stub, h.cache);
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(cur1, cur2), urls(res), obs);
            assertTrue(res.documents().stream().noneMatch(ExternalDocumentEvidence::versionMismatchPossible), obs);
        }
    }

    @Test
    void reproB_max2AndMax3_ordersExplicitMatchBeforeUnknownBeforeMismatch(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String unkUrl = "https://doc.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "doc.mossbloom.example|/items/dew_lantern", DEDICATED_UNKNOWN_VER_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h2 = newHarness(tempDir.resolve("max2"), stub);
            RetrievalResponse res2 = h2.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, unkUrl, curUrl), 2), CancellationToken.NONE);
            String obs2 = observe("reproB_matchUnkOld_max2", res2, stub, h2.cache);

            stub.clearObserved();
            Harness h3 = newHarness(tempDir.resolve("max3"), stub);
            RetrievalResponse res3 = h3.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, unkUrl, curUrl), 3), CancellationToken.NONE);
            String obs3 = observe("reproB_matchUnkOld_max3", res3, stub, h3.cache);

            assertEquals(List.of(curUrl, unkUrl), urls(res2), obs2);
            assertEquals("", res2.documents().get(1).minecraftVersion(), obs2);
            assertEquals(List.of(curUrl, unkUrl, oldUrl), urls(res3), obs3);
            assertFalse(res3.documents().get(0).versionMismatchPossible(), obs3);
            assertFalse(res3.documents().get(1).versionMismatchPossible(), obs3);
            assertTrue(res3.documents().get(2).versionMismatchPossible(), obs3);
        }
    }

    // =========================================================================
    // 2b. Intra-adapter selection reproducers (GitHub docs/ and MediaWiki)
    // =========================================================================

    @Test
    void reproB_githubSameRepoTwoDocsFiles_oldThenCurrent_max1_selectsCurrent(@TempDir Path tempDir)
            throws Exception {
        String repoUrl = "https://github.com/mossbloom-team/mossbloom";
        String oldHtml = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern_a.md";
        String curHtml = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern_b.md";
        String listingJson = """
                [
                  {
                    "type": "file",
                    "name": "dew_lantern_a.md",
                    "path": "docs/dew_lantern_a.md",
                    "download_url": "https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern_a.md",
                    "html_url": "%s"
                  },
                  {
                    "type": "file",
                    "name": "dew_lantern_b.md",
                    "path": "docs/dew_lantern_b.md",
                    "download_url": "https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern_b.md",
                    "html_url": "%s"
                  }
                ]
                """.formatted(oldHtml, curHtml);
        String oldMd = """
                # Dew Lantern Legacy

                The Dew Lantern burns an amber resin wick in older builds.

                Minecraft version: 1.19.2
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", repoUrl);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/contents/docs".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", listingJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host()) && req.path().endsWith("/dew_lantern_a.md")) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", oldMd);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host()) && req.path().endsWith("/dew_lantern_b.md")) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(dewLanternRequest(List.of(repoUrl), 1), CancellationToken.NONE);
            String obs = observe("reproB_ghDocsTwoFiles_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curHtml), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproB_mediaWikiTwoTitleCandidates_oldThenCurrent_max1_selectsCurrent(@TempDir Path tempDir)
            throws Exception {
        String wikiRoot = "https://wiki.starfen.example/wiki/Main_Page";
        String curArticle = "https://wiki.starfen.example/wiki/Bog_Stag";
        String oldStagHtml = """
                <!DOCTYPE html>
                <html><head><title>Glimmer Stag</title></head>
                <body><main>
                  <h1>Glimmer Stag</h1>
                  <p>The Glimmer Stag roams shallow reeds and drops pale moss antlers.</p>
                  <p>Minecraft version: 1.19.2</p>
                </main></body></html>
                """;
        String curStagHtml = """
                <!DOCTYPE html>
                <html><head><title>Bog Stag</title></head>
                <body><main>
                  <h1>Bog Stag</h1>
                  <p>The Bog Stag grazes on luminous sedge and trusts explorers offering glowberries.</p>
                  <p>Minecraft version: 1.21.1</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/starfen".equals(req.path())) {
                sendModrinthConfirmed(ex, "starfen", "Starfen", wikiRoot, "");
                return;
            }
            if ("wiki.starfen.example".equals(req.host()) && "/wiki/Glimmer_Stag".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", oldStagHtml);
                return;
            }
            if ("wiki.starfen.example".equals(req.host()) && "/wiki/Bog_Stag".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", curStagHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "ENTITY", "starfen:bog_stag", "starfen", "Glimmer Stag",
                    "entity.starfen.bog_stag", "starfen", "Starfen",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(wikiRoot), "CONFIRMED");
            RetrievalResponse res = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "bog stag", desc,
                            MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs = observe("reproB_mwTwoTitles_max1", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curArticle), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproGap_mediaWikiFirstTitleRedirectsToMainPage_continuesToSecondTitle(@TempDir Path tempDir)
            throws Exception {
        String wikiRoot = "https://wiki.starfen.example/wiki/Main_Page";
        String curArticle = "https://wiki.starfen.example/wiki/Bog_Stag";
        String mainHtml = """
                <!DOCTYPE html>
                <html><head><title>Main Page</title></head>
                <body><main>
                  <h1>Starfen Wiki</h1>
                  <p>Welcome to Starfen, home to the Glimmer Stag and quiet lantern bogs.</p>
                </main></body></html>
                """;
        String curStagHtml = """
                <!DOCTYPE html>
                <html><head><title>Bog Stag</title></head>
                <body><main>
                  <h1>Bog Stag</h1>
                  <p>The Bog Stag grazes on luminous sedge and trusts explorers offering glowberries.</p>
                  <p>Minecraft version: 1.21.1</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/starfen".equals(req.path())) {
                sendModrinthConfirmed(ex, "starfen", "Starfen", wikiRoot, "");
                return;
            }
            if ("wiki.starfen.example".equals(req.host()) && "/wiki/Glimmer_Stag".equals(req.path())) {
                LoopbackStubHttpTransport.sendRedirect(ex, 302, wikiRoot);
                return;
            }
            if ("wiki.starfen.example".equals(req.host()) && "/wiki/Main_Page".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", mainHtml);
                return;
            }
            if ("wiki.starfen.example".equals(req.host()) && "/wiki/Bog_Stag".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", curStagHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "ENTITY", "starfen:bog_stag", "starfen", "Glimmer Stag",
                    "entity.starfen.bog_stag", "starfen", "Starfen",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(wikiRoot), "CONFIRMED");
            RetrievalResponse res = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "bog stag", desc,
                            MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs = observe("reproGap_mwRedirectMainPage", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curArticle), urls(res), obs);
        }
    }

    @Test
    void reproGap_githubBlobDifferentRefs_oldThenCurrent_notDroppedByDedup(@TempDir Path tempDir) throws Exception {
        String oldBlob = "https://github.com/mossbloom-team/mossbloom/blob/1.19.2/docs/dew_lantern.md";
        String curBlob = "https://github.com/mossbloom-team/mossbloom/blob/1.21.1/docs/dew_lantern.md";
        String oldMd = """
                # Dew Lantern

                The Dew Lantern burns an amber resin wick in older builds.

                Minecraft version: 1.19.2
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/mossbloom-team/mossbloom/1.19.2/docs/dew_lantern.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", oldMd);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/mossbloom-team/mossbloom/1.21.1/docs/dew_lantern.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldBlob, curBlob), 1), CancellationToken.NONE);
            String obs = observe("reproGap_ghBlobRefs", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curBlob), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproGap_githubTreeDifferentSubpaths_oldOrPatchThenCurrent_selectsCurrent(@TempDir Path tempDir)
            throws Exception {
        String legacyTree = "https://github.com/mossbloom-team/mossbloom/tree/main/docs/legacy";
        String currentTree = "https://github.com/mossbloom-team/mossbloom/tree/main/docs/current";
        String curHtml = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/current/dew_lantern.md";
        String legacyListing = "[{\"type\":\"file\",\"name\":\"dew_lantern.md\","
                + "\"path\":\"docs/legacy/dew_lantern.md\","
                + "\"download_url\":\"https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/legacy/dew_lantern.md\","
                + "\"html_url\":\"https://github.com/mossbloom-team/mossbloom/blob/main/docs/legacy/dew_lantern.md\"}]";
        String currentListing = legacyListing.replace("docs/legacy", "docs/current");
        AtomicBoolean usePatchDiff = new AtomicBoolean(false);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/contents/docs/legacy".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", legacyListing);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/contents/docs/current".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", currentListing);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host()) && req.path().endsWith("/docs/legacy/dew_lantern.md")) {
                String md = usePatchDiff.get()
                        ? GITHUB_DEW_LANTERN_MD.replace("2.3.0", "2.3.1")
                        : GITHUB_DEW_LANTERN_MD.replace("1.21.1", "1.19.2");
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", md);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host()) && req.path().endsWith("/docs/current/dew_lantern.md")) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h1 = newHarness(tempDir.resolve("mc1192"), stub);
            RetrievalResponse r1 = h1.service.retrieve(
                    dewLanternRequest(List.of(legacyTree, currentTree), 1), CancellationToken.NONE);
            String obs1 = observe("reproGap_ghTreeSubpaths_1192", r1, stub, h1.cache);

            usePatchDiff.set(true);
            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("mod231"), stub);
            RetrievalResponse r2 = h2.service.retrieve(
                    dewLanternRequest(List.of(legacyTree, currentTree), 1), CancellationToken.NONE);
            String obs2 = observe("reproGap_ghTreeSubpaths_231", r2, stub, h2.cache);

            assertEquals(List.of(curHtml), urls(r1), obs1);
            assertFalse(r1.documents().get(0).versionMismatchPossible(), obs1);
            assertEquals(List.of(curHtml), urls(r2), obs2);
            assertEquals(MOD_CURRENT, r2.documents().get(0).modVersion(), obs2);
        }
    }

    @Test
    void reproGap_githubRepoAndIssues_stillDeduplicated(@TempDir Path tempDir) throws Exception {
        String repoUrl = "https://github.com/mossbloom-team/mossbloom";
        String issuesUrl = "https://github.com/mossbloom-team/mossbloom/issues";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of())) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(repoUrl, issuesUrl), 1), CancellationToken.NONE);
            String obs = observe("neg_ghRepoAndIssuesDedup", res, stub, h.cache);
            assertEquals(RetrievalStatus.NO_RESULTS, res.status(), obs);
            assertEquals(1L, stub.countForPath("api.github.com", "/repos/mossbloom-team/mossbloom/readme"),
                    "Repo root and /issues must dedup to a single candidate: " + obs);
            assertEquals(1L, stub.countForPath("github.com", "/mossbloom-team/mossbloom/wiki"), obs);
        }
    }

    @Test
    void reproGap_githubWikiRootLanding_max1_fallsThroughToDocsFile(@TempDir Path tempDir) throws Exception {
        String wikiUrl = "https://github.com/mossbloom-team/mossbloom/wiki";
        String expectedHtmlUrl = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern.md";
        String listingJson = """
                [
                  {
                    "type": "file",
                    "name": "dew_lantern.md",
                    "path": "docs/dew_lantern.md",
                    "download_url": "https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern.md",
                    "html_url": "%s"
                  }
                ]
                """.formatted(expectedHtmlUrl);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", wikiUrl, "");
                return;
            }
            if ("github.com".equals(req.host()) && "/mossbloom-team/mossbloom/wiki".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", LANDING_HTML_MOSSBLOOM);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/contents/docs".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", listingJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host()) && req.path().endsWith("/dew_lantern.md")) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(dewLanternRequest(List.of(wikiUrl), 1), CancellationToken.NONE);
            String obs = observe("reproGap_ghWikiRootVsDocs", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(expectedHtmlUrl), urls(res), obs);
        }
    }

    @Test
    void reproGap_htmlDepth1DedicatedCurrentLinkingToLegacy_keepsCurrent(@TempDir Path tempDir) throws Exception {
        String curUrl = "https://docs.mossbloom.example/dew_lantern";
        String curWithLegacyLink = """
                <!DOCTYPE html>
                <html><head><title>Dew Lantern Guide</title></head>
                <body><main>
                  <h1>Dew Lantern Guide</h1>
                  <p>The Dew Lantern hydrates tilled moss soil overnight across a nine-block radius.
                  See also the archived <a href="/legacy/dew_lantern">Dew Lantern</a> page.</p>
                  <p>Minecraft version: 1.21.1</p>
                  <p>Mod version: 2.3.0</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/dew_lantern", curWithLegacyLink,
                "docs.mossbloom.example|/legacy/dew_lantern", DEDICATED_OLD_MC_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(dewLanternRequest(List.of(curUrl), 1), CancellationToken.NONE);
            String obs = observe("reproGap_htmlDepth1CurVsLegacy", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(0L, stub.countForPath("docs.mossbloom.example", "/legacy/dew_lantern"),
                    "Satisfactory subject-titled page at max=1 must not hop to legacy link: " + obs);
            assertEquals(3, stub.requestCount(), "Expected Modrinth(1) + robots(1) + page(1): " + obs);
        }
    }

    @Test
    void reproGap_htmlDepth1WeakOrHubOrMax2_stillHops(@TempDir Path tempDir) throws Exception {
        String curLinkHtml = DEDICATED_CURRENT_HTML.replace(
                "using condensed dew.",
                "using condensed dew. See <a href=\"/current/dew_lantern\">Dew Lantern</a>.");
        String oldMcWithLink = curLinkHtml.replace("1.21.1", "1.19.2");
        String patchWithLink = curLinkHtml.replace("2.3.0", "2.3.1");
        String hubWithLink = LANDING_HTML_MOSSBLOOM
                .replace("Mossbloom Documentation", "Mossbloom Compendium")
                .replace("and compost troughs.", "and <a href=\"/current/dew_lantern\">Dew Lantern</a>.");
        String curWithLegacy = DEDICATED_CURRENT_HTML.replace(
                "using condensed dew.",
                "using condensed dew. See <a href=\"/legacy/dew_lantern\">Dew Lantern</a>.");
        String targetCur = "https://docs.mossbloom.example/current/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/dew_old", oldMcWithLink,
                "docs.mossbloom.example|/dew_patch", patchWithLink,
                "docs.mossbloom.example|/guide", hubWithLink,
                "docs.mossbloom.example|/dew_lantern", curWithLegacy,
                "docs.mossbloom.example|/current/dew_lantern", DEDICATED_CURRENT_HTML,
                "docs.mossbloom.example|/legacy/dew_lantern", DEDICATED_OLD_MC_HTML))) {
            Harness h1 = newHarness(tempDir.resolve("old"), stub);
            RetrievalResponse r1 = h1.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/dew_old"), 1), CancellationToken.NONE);
            int c1 = stub.requestCount();
            String obs1 = observe("hop_weak1192_max1", r1, stub, h1.cache);

            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("patch"), stub);
            RetrievalResponse r2 = h2.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/dew_patch"), 1), CancellationToken.NONE);
            int c2 = stub.requestCount();
            String obs2 = observe("hop_weak231_max1", r2, stub, h2.cache);

            stub.clearObserved();
            Harness h3 = newHarness(tempDir.resolve("hub"), stub);
            RetrievalResponse r3 = h3.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/guide"), 1), CancellationToken.NONE);
            int c3 = stub.requestCount();
            String obs3 = observe("hop_hub_max1", r3, stub, h3.cache);

            stub.clearObserved();
            Harness h4 = newHarness(tempDir.resolve("max2"), stub);
            RetrievalResponse r4 = h4.service.retrieve(
                    dewLanternRequest(List.of("https://docs.mossbloom.example/dew_lantern"), 2), CancellationToken.NONE);
            int c4 = stub.requestCount();
            String obs4 = observe("hop_cur_max2", r4, stub, h4.cache);

            assertEquals(List.of(targetCur), urls(r1), obs1);
            assertEquals(4, c1, obs1);
            assertEquals(List.of(targetCur), urls(r2), obs2);
            assertEquals(MOD_CURRENT, r2.documents().get(0).modVersion(), obs2);
            assertEquals(4, c2, obs2);
            assertEquals(List.of(targetCur), urls(r3), obs3);
            assertEquals(4, c3, obs3);
            assertEquals(List.of("https://docs.mossbloom.example/dew_lantern",
                    "https://docs.mossbloom.example/legacy/dew_lantern"), urls(r4), obs4);
            assertEquals(4, c4, obs4);
        }
    }

    @Test
    void reproGap_htmlLandingWithVersionedLinks_prefersInstalledMcVersionLink(@TempDir Path tempDir)
            throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String curUrl = "https://docs.mossbloom.example/1.21.1/dew_lantern";
        String landingWithVersionedLinks = """
                <!DOCTYPE html>
                <html><head><title>Mossbloom Documentation</title></head>
                <body><main>
                  <h1>Mossbloom Documentation</h1>
                  <p>Browse Dew Lantern pages:
                  <a href="/1.19.2/dew_lantern">Dew Lantern</a> and
                  <a href="/1.21.1/dew_lantern">Dew Lantern</a>.</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", landingWithVersionedLinks,
                "docs.mossbloom.example|/1.19.2/dew_lantern", DEDICATED_OLD_MC_HTML,
                "docs.mossbloom.example|/1.21.1/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landingUrl), 1), CancellationToken.NONE);
            String obs = observe("reproGap_htmlVersionedLinks", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    @Test
    void reproGap_genericOverviewPath_treatedAsLanding(@TempDir Path tempDir) throws Exception {
        String overviewUrl = "https://docs.mossbloom.example/overview";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String overviewHtml = """
                <!DOCTYPE html>
                <html><head><title>Mossbloom Overview</title></head>
                <body><main>
                  <h1>Mossbloom Overview</h1>
                  <p>Mossbloom is a pastoral farming mod featuring the Dew Lantern and reed baskets.</p>
                  <p>Minecraft version: 1.21.1</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/overview", overviewHtml,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(overviewUrl, dedicatedUrl), 1), CancellationToken.NONE);
            String obs = observe("reproGap_overviewLanding", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
        }
    }

    @Test
    void reproGap_suffixedMainPageTitle_treatedAsLanding(@TempDir Path tempDir) throws Exception {
        String startUrl = "https://docs.mossbloom.example/start";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        String startHtml = """
                <!DOCTYPE html>
                <html><head><title>Main Page - Mossbloom Wiki</title></head>
                <body><main>
                  <h1>Main Page - Mossbloom Wiki</h1>
                  <p>Mossbloom is a pastoral farming mod featuring the Dew Lantern and reed baskets.</p>
                  <p>Minecraft version: 1.21.1</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/start", startHtml,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(startUrl, dedicatedUrl), 1), CancellationToken.NONE);
            String obs = observe("reproGap_suffixedMainPage", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
        }
    }

    @Test
    void reproGap_wikiFallbackSkippedOnDeadlineExpiry_doesNotQueryCacheWeakDoc(@TempDir Path tempDir)
            throws Exception {
        String wikiOld = "https://wiki.a.mossbloom.example/wiki/Dew_Lantern";
        String wikiSecond = "https://wiki.b.mossbloom.example/wiki/Main_Page";
        MutableClock clock = new MutableClock(BASE_TIME_MS);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("wiki.a.mossbloom.example".equals(req.host()) && "/wiki/Dew_Lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_OLD_MC_HTML);
                return;
            }
            if ("wiki.b.mossbloom.example".equals(req.host()) && "/wiki/Dew_Lantern".equals(req.path())) {
                // Expire the 6s retrieve deadline right before GenericHtmlDocAdapter fallback on Main_Page
                clock.advanceMillis(7_000L);
                LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            ExternalKnowledgeDiskCache disk = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("cache"), clock, 64, 2 * 1024 * 1024L);
            RecordingCacheStore recording = new RecordingCacheStore(disk);
            ExternalKnowledgeSettings settings = new ExternalKnowledgeSettings(
                    () -> tempDir.resolve("aria-external-knowledge.json"), k -> null, k -> null);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    settings, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), recording, clock, 6_000L, 0L);
            RetrievalResponse res = service.retrieve(
                    dewLanternRequest(List.of(wikiOld, wikiSecond), 1), CancellationToken.NONE);
            String obs = observe("reproGap_wikiFallbackDeadline", res, stub, recording);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(wikiOld), urls(res), obs);
            assertEquals(1L, stub.countForPath("wiki.b.mossbloom.example", "/wiki/Dew_Lantern"),
                    "Second wiki must be probed after weak first wiki: " + obs);
            assertEquals(0L, stub.countForPath("wiki.b.mossbloom.example", "/wiki/Main_Page"), obs);
            assertEquals(0, recording.queryPutCount.get(),
                    "Skipped wiki landing fallback on deadline expiry must mark partial (no 48h cache): " + obs);
        }
    }

    // =========================================================================
    // 3. Positive control: single useful page fast path (0 requests to cand 2)
    // =========================================================================

    @Test
    void fastPath_dedicatedExplicitMatchFirst_max1_doesNotFetchCandidate2(@TempDir Path tempDir) throws Exception {
        String c1 = "https://docs.mossbloom.example/items/dew_lantern";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_ALT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(c1, c2), 1), CancellationToken.NONE);
            String obs = observe("fastPath_explicitMatch", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(c1), urls(res), obs);
            assertEquals(0L, stub.countForHost("guide.mossbloom.example"), obs);
            assertEquals(3, stub.requestCount(), "Expected Modrinth(1) + robots(1) + page(1): " + obs);
        }
    }

    @Test
    void fastPath_dedicatedUnknownVersionFirst_max1_doesNotFetchCandidate2(@TempDir Path tempDir) throws Exception {
        String c1 = "https://docs.mossbloom.example/items/dew_lantern";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_UNKNOWN_VER_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(c1, c2), 1), CancellationToken.NONE);
            String obs = observe("fastPath_unknownVersion", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(c1), urls(res), obs);
            assertEquals("", res.documents().get(0).minecraftVersion(), obs);
            assertEquals("", res.documents().get(0).modVersion(), obs);
            assertFalse(res.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(0L, stub.countForHost("guide.mossbloom.example"), obs);
            assertEquals(3, stub.requestCount(), "Expected Modrinth(1) + robots(1) + page(1): " + obs);
        }
    }

    // =========================================================================
    // 4. No better alternative preserved (landing or mismatch kept)
    // =========================================================================

    @Test
    void fallback_onlyLandingRelevant_whenCandidate2Is404OrOffTopic_keepsLanding(@TempDir Path tempDir)
            throws Exception {
        String landing = "https://docs.mossbloom.example/";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";

        try (LoopbackStubHttpTransport stub404 = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM))) {
            Harness h = newHarness(tempDir.resolve("c404"), stub404);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landing, c2), 1), CancellationToken.NONE);
            String obs = observe("fallback_landing_c2_404", res, stub404, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(landing), urls(res), obs);
            assertTrue(res.documents().get(0).excerpt().contains("Dew Lantern"), obs);
        }

        try (LoopbackStubHttpTransport stubOff = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", OFF_TOPIC_HTML))) {
            Harness h = newHarness(tempDir.resolve("coff"), stubOff);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landing, c2), 1), CancellationToken.NONE);
            String obs = observe("fallback_landing_c2_offtopic", res, stubOff, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(landing), urls(res), obs);
        }
    }

    @Test
    void fallback_onlyMismatchRelevant_whenCandidate2Is404OrOffTopic_keepsMismatchWithFlag(@TempDir Path tempDir)
            throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";

        try (LoopbackStubHttpTransport stub404 = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML))) {
            Harness h = newHarness(tempDir.resolve("m404"), stub404);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, c2), 1), CancellationToken.NONE);
            String obs = observe("fallback_mismatch_c2_404", res, stub404, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(oldUrl), urls(res), obs);
            assertTrue(res.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(MC_OLD, res.documents().get(0).minecraftVersion(), obs);
        }

        try (LoopbackStubHttpTransport stubOff = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", OFF_TOPIC_HTML))) {
            Harness h = newHarness(tempDir.resolve("moff"), stubOff);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, c2), 1), CancellationToken.NONE);
            String obs = observe("fallback_mismatch_c2_offtopic", res, stubOff, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(oldUrl), urls(res), obs);
            assertTrue(res.documents().get(0).versionMismatchPossible(), obs);
        }
    }

    // =========================================================================
    // 4b. Post-snapshot additions for Phase 2 decision (c): B3 & landing order
    //     (Added after the 57-test BEFORE-edit snapshot on 9ab52bcc.)
    // =========================================================================

    @Test
    void precedence_currentLandingVsMismatchedDedicated_keepsOnlyDedicatedWithMismatchFlag(
            @TempDir Path tempDir) throws Exception {
        String curLanding = "https://docs.mossbloom.example/";
        String oldDedicated = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML))) {
            for (boolean reverse : new boolean[] {false, true}) {
                for (int maxDocs : new int[] {1, 2}) {
                    stub.clearObserved();
                    String tag = (reverse ? "rev" : "fwd") + "_max" + maxDocs;
                    Harness h = newHarness(tempDir.resolve(tag), stub);
                    List<String> declared = reverse
                            ? List.of(oldDedicated, curLanding)
                            : List.of(curLanding, oldDedicated);
                    RetrievalResponse res = h.service.retrieve(
                            dewLanternRequest(declared, maxDocs), CancellationToken.NONE);
                    String obs = observe("prec_curLandingVsOldDed_" + tag, res, stub, h.cache);
                    assertEquals(RetrievalStatus.OK, res.status(), obs);
                    assertEquals(List.of(oldDedicated), urls(res),
                            "B3: dedicated 1.19.2 must prune 1.21.1 landing: " + obs);
                    assertDocMatches(res.documents().get(0), oldDedicated, "amber resin wick", true, obs);
                    assertEquals(MC_OLD, res.documents().get(0).minecraftVersion(), obs);
                }
            }
        }
    }

    @Test
    void precedence_mismatchedLandingVsCurrentLanding_ordersCurrentFirst(@TempDir Path tempDir) throws Exception {
        String oldLanding = "https://docs.mossbloom.example/";
        String curLanding = "https://doc.mossbloom.example/";
        String oldLandingHtml = """
                <!DOCTYPE html>
                <html><head><title>Mossbloom Legacy Index</title></head>
                <body><main>
                  <h1>Mossbloom Legacy Index</h1>
                  <p>Older Mossbloom overview mentioning the Dew Lantern and dry loam beds.</p>
                  <p>Minecraft version: 1.19.2</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", oldLandingHtml,
                "doc.mossbloom.example|/", LANDING_HTML_MOSSBLOOM_ALT))) {
            Harness h1 = newHarness(tempDir.resolve("max1"), stub);
            RetrievalResponse r1 = h1.service.retrieve(
                    dewLanternRequest(List.of(oldLanding, curLanding), 1), CancellationToken.NONE);
            String obs1 = observe("prec_oldVsCurLanding_max1", r1, stub, h1.cache);
            assertEquals(RetrievalStatus.OK, r1.status(), obs1);
            assertEquals(List.of(curLanding), urls(r1), obs1);
            assertFalse(r1.documents().get(0).versionMismatchPossible(), obs1);
            assertEquals(MC_CURRENT, r1.documents().get(0).minecraftVersion(), obs1);

            stub.clearObserved();
            Harness h1Rev = newHarness(tempDir.resolve("max1_rev"), stub);
            RetrievalResponse r1Rev = h1Rev.service.retrieve(
                    dewLanternRequest(List.of(curLanding, oldLanding), 1), CancellationToken.NONE);
            String obs1Rev = observe("prec_oldVsCurLanding_max1_rev", r1Rev, stub, h1Rev.cache);
            assertEquals(List.of(curLanding), urls(r1Rev), obs1Rev);
            assertFalse(r1Rev.documents().get(0).versionMismatchPossible(), obs1Rev);

            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("max2"), stub);
            RetrievalResponse r2 = h2.service.retrieve(
                    dewLanternRequest(List.of(oldLanding, curLanding), 2), CancellationToken.NONE);
            String obs2 = observe("prec_oldVsCurLanding_max2", r2, stub, h2.cache);
            assertEquals(RetrievalStatus.OK, r2.status(), obs2);
            assertEquals(List.of(curLanding, oldLanding), urls(r2), obs2);
            assertFalse(r2.documents().get(0).versionMismatchPossible(), obs2);
            assertTrue(r2.documents().get(1).versionMismatchPossible(), obs2);
            assertEquals(MC_OLD, r2.documents().get(1).minecraftVersion(), obs2);
        }
    }

    // =========================================================================
    // 5. No relevant page -> NO_RESULTS (no_relevant_document), short neg-cache
    // =========================================================================

    @Test
    void noRelevantPage_returnsNoResultsAndShortNegativeCaches(@TempDir Path tempDir) throws Exception {
        String c1 = "https://docs.mossbloom.example/";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", OFF_TOPIC_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(c1, c2), 1);

            RetrievalResponse cold = h.service.retrieve(req, CancellationToken.NONE);
            String obsCold = observe("noRelevant_cold", cold, stub, h.cache);
            assertEquals(RetrievalStatus.NO_RESULTS, cold.status(), obsCold);
            assertEquals("no_relevant_document", cold.detailMessage(), obsCold);
            assertTrue(cold.documents().isEmpty(), obsCold);
            assertFalse(cold.fromCache(), obsCold);
            assertTrue(h.cache.negativeTtls.contains(ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS), obsCold);

            stub.clearObserved();
            RetrievalResponse warm = h.service.retrieve(req, CancellationToken.NONE);
            String obsWarm = observe("noRelevant_warm", warm, stub, h.cache);
            assertEquals(RetrievalStatus.NO_RESULTS, warm.status(), obsWarm);
            assertEquals("no_relevant_document", warm.detailMessage(), obsWarm);
            assertTrue(warm.fromCache(), obsWarm);
            assertEquals(0, stub.requestCount(), obsWarm);

            // After 15m negative TTL expires, candidate 2 (404, not page-cached) is retried.
            h.clock.advanceSeconds(ExternalCacheStore.DEFAULT_NEGATIVE_TTL_SECONDS + 5L);
            stub.clearObserved();
            RetrievalResponse afterExpiry = h.service.retrieve(req, CancellationToken.NONE);
            String obsExp = observe("noRelevant_afterExpiry", afterExpiry, stub, h.cache);
            assertEquals(RetrievalStatus.NO_RESULTS, afterExpiry.status(), obsExp);
            assertFalse(afterExpiry.fromCache(), obsExp);
            assertTrue(stub.requestCount() >= 1, obsExp);
        }
    }

    // =========================================================================
    // 6. Ambiguous same-name across mods & unconfirmed Modrinth projects
    // =========================================================================

    @Test
    void ambiguousSameNameAcrossMods_isolatesDocsAndCacheKeys(@TempDir Path tempDir) throws Exception {
        String mossUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String starUrl = "https://docs.starfen.example/items/dew_lantern";
        String starHtml = """
                <!DOCTYPE html>
                <html><head><title>Dew Lantern (Starfen)</title></head>
                <body><main>
                  <h1>Dew Lantern</h1>
                  <p>In Starfen, the Dew Lantern parts astral fen mist to reveal sunken rune stones.</p>
                  <p>Minecraft version: 1.21.1</p>
                  <p>Mod version: 2.3.0</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/starfen".equals(req.path())) {
                sendModrinthConfirmed(ex, "starfen", "Starfen", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                return;
            }
            if ("docs.starfen.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", starHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest mossReq = dewLanternRequest(List.of(mossUrl), 1);
            ExternalKnowledgeLookupDescriptor starDesc = new ExternalKnowledgeLookupDescriptor(
                    "ITEM", "starfen:dew_lantern", "starfen", "Dew Lantern",
                    "item.starfen.dew_lantern", "starfen", "Starfen",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(starUrl), "CONFIRMED");
            RetrievalRequest starReq = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern", starDesc, MOD_CURRENT, MC_CURRENT, 1);

            RetrievalResponse mossCold = h.service.retrieve(mossReq, CancellationToken.NONE);
            RetrievalResponse starCold = h.service.retrieve(starReq, CancellationToken.NONE);
            String obsM = observe("ambig_moss_cold", mossCold, stub, h.cache);
            String obsS = observe("ambig_star_cold", starCold, stub, h.cache);

            assertEquals(List.of(mossUrl), urls(mossCold), obsM);
            assertEquals("mossbloom", mossCold.documents().get(0).modId(), obsM);
            assertTrue(mossCold.documents().get(0).excerpt().contains("tilled moss soil"), obsM);
            assertFalse(mossCold.documents().get(0).excerpt().contains("astral fen mist"), obsM);

            assertFalse(starCold.fromCache(), "Starfen must not hit Mossbloom cache: " + obsS);
            assertEquals(List.of(starUrl), urls(starCold), obsS);
            assertEquals("starfen", starCold.documents().get(0).modId(), obsS);
            assertTrue(starCold.documents().get(0).excerpt().contains("astral fen mist"), obsS);
            assertFalse(starCold.documents().get(0).excerpt().contains("tilled moss soil"), obsS);
            assertNotEquals(mossCold.documents().get(0).docId(), starCold.documents().get(0).docId());

            stub.clearObserved();
            RetrievalResponse mossWarm = h.service.retrieve(mossReq, CancellationToken.NONE);
            RetrievalResponse starWarm = h.service.retrieve(starReq, CancellationToken.NONE);
            assertEquals(0, stub.requestCount());
            assertTrue(mossWarm.fromCache() && starWarm.fromCache());
            assertEquals(List.of(mossUrl), urls(mossWarm));
            assertEquals(List.of(starUrl), urls(starWarm));
        }
    }

    @Test
    void ambiguousModrinthSameName_conflictingRepoOrMcVersion_neverConfirmedEvenAfterWeakLanding(
            @TempDir Path tempDir) throws Exception {
        String briarLanding = "https://docs.briarhearth.example/";
        String briarLandingHtml = """
                <!DOCTYPE html>
                <html><head><title>Briarhearth Home</title></head>
                <body><main>
                  <h1>Briarhearth</h1>
                  <p>Briarhearth adds rustic cooking tools including the Ember Kettle for campfire stews.</p>
                </main></body></html>
                """;
        String impostorJsonDiffRepo = """
                {
                  "id": "IMP001",
                  "slug": "briarhearth",
                  "title": "Briarhearth",
                  "loaders": ["neoforge"],
                  "game_versions": ["1.21.1"],
                  "wiki_url": "https://wiki.impostor-briar.example/wiki/Main_Page",
                  "source_url": "https://github.com/impostor-org/briarhearth",
                  "body": "IMPOSTOR BODY Ember Kettle must never be returned"
                }
                """;
        String impostorJsonDiffMc = """
                {
                  "id": "IMP002",
                  "slug": "briarhearth",
                  "title": "Briarhearth",
                  "loaders": ["neoforge"],
                  "game_versions": ["1.19.2"],
                  "wiki_url": "https://wiki.old-briar.example/wiki/Main_Page",
                  "source_url": "https://github.com/other-org/briarhearth",
                  "body": "OLD MODRINTH BODY Ember Kettle must never be returned"
                }
                """;

        // 6b: Different code-host repo veto
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/briarhearth".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", impostorJsonDiffRepo);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/search".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":[]}");
                return;
            }
            if ("docs.briarhearth.example".equals(req.host()) && "/".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", briarLandingHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir.resolve("diff_repo"), stub);
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "ITEM", "briarhearth:ember_kettle", "briarhearth", "Ember Kettle",
                    "item.briarhearth.ember_kettle", "briarhearth", "Briarhearth",
                    "1.4.0", MC_CURRENT, "neoforge",
                    List.of(briarLanding, "https://github.com/briarhearth-real/briarhearth"), "CONFIRMED");
            RetrievalResponse res = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "ember kettle", desc,
                            "1.4.0", MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs = observe("ambig_modrinth_diffRepo", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(briarLanding), urls(res), obs);
            assertEquals(0L, stub.countForHost("wiki.impostor-briar.example"), obs);
            assertTrue(stub.observedRequests().stream().noneMatch(r -> r.fullLogicalUrl().contains("impostor-org")),
                    obs);
            assertFalse(res.documents().get(0).excerpt().contains("IMPOSTOR BODY"), obs);
        }

        // 6c: Different MC version (no shared code-host repo) -> unconfirmed, 0 requests to impostor wiki/repo
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/briarhearth".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", impostorJsonDiffMc);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/search".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":[]}");
                return;
            }
            if ("docs.briarhearth.example".equals(req.host()) && "/".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", briarLandingHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir.resolve("diff_mc"), stub);
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "ITEM", "briarhearth:ember_kettle", "briarhearth", "Ember Kettle",
                    "item.briarhearth.ember_kettle", "briarhearth", "Briarhearth",
                    "1.4.0", MC_CURRENT, "neoforge", List.of(briarLanding), "CONFIRMED");
            RetrievalResponse res = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "ember kettle", desc,
                            "1.4.0", MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs = observe("ambig_modrinth_diffMc", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(briarLanding), urls(res), obs);
            assertEquals(0L, stub.countForHost("wiki.old-briar.example"), obs);
            assertEquals(0L, stub.countForHost("api.github.com"), obs);
        }
    }

    // =========================================================================
    // 7. Localized CJK displayName vs English registry slug
    // =========================================================================

    @Test
    void localizedCjkCreature_starfenBogStag_queriesEnglishWikiViaSlug(@TempDir Path tempDir) throws Exception {
        String wikiRoot = "https://wiki.starfen.example/wiki/Main_Page";
        String expectedUrl = "https://wiki.starfen.example/wiki/Bog_Stag";
        String stagHtml = """
                <!DOCTYPE html>
                <html><head><title>Bog Stag</title></head>
                <body><main>
                  <h1>Bog Stag</h1>
                  <p>The Bog Stag inhabits misty starfen meadows and sheds glowing antlers at dawn.</p>
                  <p>Minecraft version: 1.21.1</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/starfen".equals(req.path())) {
                sendModrinthConfirmed(ex, "starfen", "Starfen", wikiRoot, "");
                return;
            }
            if ("wiki.starfen.example".equals(req.host()) && "/wiki/Bog_Stag".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", stagHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "ENTITY", "starfen:bog_stag", "starfen", "沼泽星鹿",
                    "entity.starfen.bog_stag", "starfen", "Starfen",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(wikiRoot), "CONFIRMED");
            RetrievalResponse res = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "沼泽星鹿 怎么驯服", desc,
                            MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs = observe("localized_bogStag_wiki", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(expectedUrl), urls(res), obs);
            assertTrue(res.documents().get(0).excerpt().contains("Bog Stag"), obs);
        }
    }

    @Test
    void localizedCjkItem_mossbloomDewLantern_prefersEnglishDedicatedOverLanding(@TempDir Path tempDir)
            throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String repoUrl = "https://github.com/mossbloom-team/mossbloom";
        String expectedHtmlUrl = "https://github.com/mossbloom-team/mossbloom/blob/main/docs/dew_lantern.md";
        String listingJson = """
                [
                  {
                    "type": "file",
                    "name": "dew_lantern.md",
                    "path": "docs/dew_lantern.md",
                    "download_url": "https://raw.githubusercontent.com/mossbloom-team/mossbloom/main/docs/dew_lantern.md",
                    "html_url": "%s"
                  }
                ]
                """.formatted(expectedHtmlUrl);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", landingUrl, repoUrl);
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", LANDING_HTML_MOSSBLOOM);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/mossbloom-team/mossbloom/contents/docs".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", listingJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host()) && req.path().endsWith("/dew_lantern.md")) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/markdown; charset=utf-8", GITHUB_DEW_LANTERN_MD);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "ITEM", "mossbloom:dew_lantern", "mossbloom", "露珠提灯",
                    "item.mossbloom.dew_lantern", "mossbloom", "Mossbloom",
                    MOD_CURRENT, MC_CURRENT, "neoforge", List.of(landingUrl, repoUrl), "CONFIRMED");
            RetrievalResponse res = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "露珠提灯 用法", desc,
                            MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obs = observe("localized_dewLantern_landingVsGh", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(expectedHtmlUrl), urls(res), obs);
            assertTrue(res.documents().get(0).excerpt().contains("rainwater channels"), obs);
        }
    }

    // =========================================================================
    // 8. Cold/warm replay parity, warm page-cache, and C7 TTL capping
    // =========================================================================

    @Test
    void cacheParity_coldAndWarmReplay_identicalFieldsAndZeroExtraRequests(@TempDir Path tempDir) throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(oldUrl, curUrl), 2);

            RetrievalResponse cold = h.service.retrieve(req, CancellationToken.NONE);
            String obsCold = observe("parity_cold_max2", cold, stub, h.cache);
            assertEquals(RetrievalStatus.OK, cold.status(), obsCold);
            assertFalse(cold.fromCache(), obsCold);
            assertEquals(List.of(curUrl, oldUrl), urls(cold), obsCold);

            stub.clearObserved();
            RetrievalResponse warm = h.service.retrieve(req, CancellationToken.NONE);
            String obsWarm = observe("parity_warm_max2", warm, stub, h.cache);
            assertEquals(0, stub.requestCount(), obsWarm);
            assertTrue(warm.fromCache(), obsWarm);
            assertEquals(cold.documents(), warm.documents(), "Warm replay must match cold docs identically: " + obsWarm);
            for (ExternalDocumentEvidence d : warm.documents()) {
                assertTrue(d.untrusted(), obsWarm);
                assertEquals(PassageSelector.buildUnifiedDocId(d.sourceUrl()), d.docId(), obsWarm);
            }
        }
    }

    @Test
    void cacheParity_warmPageCache_max2ThenMax1AndDistinctQuery_andLandingCachedFirst(@TempDir Path tempDir)
            throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            // 8b-1: max=2 warms both page caches, then max=1 and distinct query reuse page cache with 0 requests
            Harness h = newHarness(tempDir.resolve("m2_to_m1"), stub);
            RetrievalResponse r2 = h.service.retrieve(
                    dewLanternRequest(List.of(landingUrl, dedicatedUrl), 2), CancellationToken.NONE);
            String obs2 = observe("warmPage_seed_max2", r2, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(r2), obs2);

            stub.clearObserved();
            RetrievalResponse r1 = h.service.retrieve(
                    dewLanternRequest(List.of(landingUrl, dedicatedUrl), 1), CancellationToken.NONE);
            String obs1 = observe("warmPage_then_max1", r1, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(r1), obs1);
            assertTrue(r1.fromCache(), obs1);
            assertEquals(0, stub.requestCount(), obs1);
            assertEquals(r2.documents().get(0), r1.documents().get(0), obs1);

            stub.clearObserved();
            RetrievalResponse rDistinct = h.service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "dew lantern nine-block radius",
                            mossbloomDewLantern(List.of(landingUrl, dedicatedUrl)), MOD_CURRENT, MC_CURRENT, 1),
                    CancellationToken.NONE);
            String obsD = observe("warmPage_distinctQuery", rDistinct, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(rDistinct), obsD);
            assertTrue(rDistinct.fromCache(), obsD);
            assertEquals(0, stub.requestCount(), obsD);

            // 8b-2: landing cached first, then [landing, dedicated] fetches only dedicated
            stub.clearObserved();
            Harness h2 = newHarness(tempDir.resolve("landing_first"), stub);
            RetrievalResponse seed = h2.service.retrieve(
                    dewLanternRequest(List.of(landingUrl), 1), CancellationToken.NONE);
            assertEquals(List.of(landingUrl), urls(seed));

            stub.clearObserved();
            RetrievalResponse combined = h2.service.retrieve(
                    dewLanternRequest(List.of(landingUrl, dedicatedUrl), 1), CancellationToken.NONE);
            String obsC = observe("warmPage_landingFirst_combined", combined, stub, h2.cache);
            assertEquals(List.of(dedicatedUrl), urls(combined), obsC);
            assertEquals(0L, stub.countForHost("docs.mossbloom.example"), obsC);
            assertFalse(combined.fromCache(), obsC);
        }
    }

    @Test
    void cacheTtlC7_discardedOldLandingDoesNotShortenSelectedFreshDedicatedTtl(@TempDir Path tempDir)
            throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            // T0: cache landing page (expires T0 + 48h)
            h.service.retrieve(dewLanternRequest(List.of(landingUrl), 1), CancellationToken.NONE);

            // T0 + 47h: landing has only 1h left; dedicated is fetched fresh (48h left)
            h.clock.advanceSeconds(47L * 3600L);
            h.cache.queryTtls.clear();
            stub.clearObserved();
            RetrievalRequest req = dewLanternRequest(List.of(landingUrl, dedicatedUrl), 1);
            RetrievalResponse res = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("c7_oldDiscardedLanding", res, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
            assertEquals(1, h.cache.queryTtls.size(), obs);
            assertEquals(ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS, h.cache.queryTtls.get(0),
                    "Query TTL must reflect selected fresh dedicated page (48h), not discarded 1h landing: " + obs);

            // T0 + 49h: discarded landing expired, but selected dedicated query cache must still hit with 0 requests
            h.clock.advanceSeconds(2L * 3600L);
            stub.clearObserved();
            RetrievalResponse warm = h.service.retrieve(req, CancellationToken.NONE);
            String obsWarm = observe("c7_oldDiscardedLanding_at49h", warm, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(warm), obsWarm);
            assertTrue(warm.fromCache(), obsWarm);
            assertEquals(0, stub.requestCount(), obsWarm);
        }
    }

    @Test
    void cacheTtlC7_selectedOldDedicatedCapsTtlDespiteFreshDiscardedLanding(@TempDir Path tempDir)
            throws Exception {
        String landingUrl = "https://docs.mossbloom.example/";
        String dedicatedUrl = "https://guide.mossbloom.example/items/dew_lantern";
        AtomicBoolean serveUpdated = new AtomicBoolean(false);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", LANDING_HTML_MOSSBLOOM);
                return;
            }
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                String body = serveUpdated.get() ? DEDICATED_CURRENT_ALT_HTML : DEDICATED_CURRENT_HTML;
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", body);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            // T0: cache dedicated page (expires T0 + 48h)
            h.service.retrieve(dewLanternRequest(List.of(dedicatedUrl), 1), CancellationToken.NONE);

            // T0 + 40h: dedicated has 8h remaining; landing fetched fresh (48h remaining)
            h.clock.advanceSeconds(40L * 3600L);
            h.cache.queryTtls.clear();
            stub.clearObserved();
            RetrievalRequest req = dewLanternRequest(List.of(landingUrl, dedicatedUrl), 1);
            RetrievalResponse res = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("c7_oldSelectedDedicated", res, stub, h.cache);
            assertEquals(List.of(dedicatedUrl), urls(res), obs);
            assertEquals(1, h.cache.queryTtls.size(), obs);
            assertEquals(8L * 3600L, h.cache.queryTtls.get(0),
                    "Query TTL must be capped to selected dedicated page's 8h remaining TTL: " + obs);

            // T0 + 47h: still cached (1h left)
            h.clock.advanceSeconds(7L * 3600L);
            stub.clearObserved();
            RetrievalResponse stillWarm = h.service.retrieve(req, CancellationToken.NONE);
            assertTrue(stillWarm.fromCache());
            assertEquals(0, stub.requestCount());

            // T0 + 48h + 5s: dedicated expired (landing still fresh); must re-fetch dedicated
            h.clock.advanceSeconds(3605L);
            serveUpdated.set(true);
            stub.clearObserved();
            RetrievalResponse refreshed = h.service.retrieve(req, CancellationToken.NONE);
            String obsRef = observe("c7_oldSelectedDedicated_expired", refreshed, stub, h.cache);
            assertFalse(refreshed.fromCache(), obsRef);
            assertEquals(List.of(dedicatedUrl), urls(refreshed), obsRef);
            assertEquals(1L, stub.countForPath("guide.mossbloom.example", "/items/dew_lantern"), obsRef);
            assertTrue(refreshed.documents().get(0).excerpt().contains("cedar beams"), obsRef);
        }
    }

    @Test
    void cacheTtlC7_discardedOldMismatchDoesNotShortenSelectedFreshCurrentTtl(@TempDir Path tempDir)
            throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String curUrl = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/items/dew_lantern", DEDICATED_OLD_MC_HTML,
                "guide.mossbloom.example|/items/dew_lantern", DEDICATED_CURRENT_HTML))) {
            Harness h = newHarness(tempDir, stub);
            h.service.retrieve(dewLanternRequest(List.of(oldUrl), 1), CancellationToken.NONE);

            h.clock.advanceSeconds(47L * 3600L);
            h.cache.queryTtls.clear();
            stub.clearObserved();
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(oldUrl, curUrl), 1), CancellationToken.NONE);
            String obs = observe("c7_oldDiscardedMismatch", res, stub, h.cache);
            assertEquals(List.of(curUrl), urls(res), obs);
            assertEquals(1, h.cache.queryTtls.size(), obs);
            assertEquals(ExternalCacheStore.DEFAULT_PAGE_TTL_SECONDS, h.cache.queryTtls.get(0), obs);
        }
    }

    // =========================================================================
    // 9. Neutral handling of denied / cancelled / partial reads & C3 hygiene
    // =========================================================================

    @Test
    void partial_weakPlusDeclaredDenylisted_neverFetchesDenylistedAndKeepsWeak(@TempDir Path tempDir)
            throws Exception {
        String landing = "https://docs.mossbloom.example/";
        String denied = "https://mossbloom.fandom.com/wiki/Dew_Lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landing, denied), 1), CancellationToken.NONE);
            String obs = observe("partial_declaredDenylisted", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(landing), urls(res), obs);
            assertEquals(0L, stub.countForHost("mossbloom.fandom.com"), obs);
        }
    }

    @Test
    void partial_weakMismatchPlusRedirectToDenylisted_keepsWeakAndDoesNotQueryCache(@TempDir Path tempDir)
            throws Exception {
        String oldUrl = "https://docs.mossbloom.example/items/dew_lantern";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        AtomicBoolean redirectDenied = new AtomicBoolean(true);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_OLD_MC_HTML);
                return;
            }
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                if (redirectDenied.get()) {
                    LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://mossbloom.fandom.com/wiki/Dew_Lantern");
                } else {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(oldUrl, c2), 1);
            RetrievalResponse first = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("partial_redirectDenylisted", first, stub, h.cache);
            assertEquals(RetrievalStatus.OK, first.status(), obs);
            assertEquals(List.of(oldUrl), urls(first), obs);
            assertTrue(first.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(0L, stub.countForHost("mossbloom.fandom.com"), obs);
            assertEquals(0, h.cache.queryPutCount.get(), "Partial BLOCKED_POLICY must not 48h query-cache: " + obs);

            redirectDenied.set(false);
            stub.clearObserved();
            RetrievalResponse retry = h.service.retrieve(req, CancellationToken.NONE);
            assertEquals(List.of(c2), urls(retry), observe("partial_redirectDenylisted_retry", retry, stub, h.cache));
        }
    }

    @Test
    void partial_weakLandingPlusRobotsDisallow_keepsWeakAndDoesNotQueryCache(@TempDir Path tempDir) throws Exception {
        String landing = "https://docs.mossbloom.example/";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        AtomicBoolean disallow = new AtomicBoolean(true);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                String body = ("guide.mossbloom.example".equals(req.host()) && disallow.get())
                        ? ROBOTS_DISALLOW : ROBOTS_ALLOW;
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", body);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", LANDING_HTML_MOSSBLOOM);
                return;
            }
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(landing, c2), 1);
            RetrievalResponse first = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("partial_robotsDisallow", first, stub, h.cache);
            assertEquals(RetrievalStatus.OK, first.status(), obs);
            assertEquals(List.of(landing), urls(first), obs);
            assertEquals(0L, stub.countForPath("guide.mossbloom.example", "/items/dew_lantern"), obs);
            assertEquals(0, h.cache.queryPutCount.get(), "Partial BLOCKED_ROBOTS must not 48h query-cache: " + obs);

            // Advance 25h (past 24h robots TTL, still within 48h query TTL) and allow robots
            h.clock.advanceSeconds(25L * 3600L);
            disallow.set(false);
            stub.clearObserved();
            RetrievalResponse retry = h.service.retrieve(req, CancellationToken.NONE);
            assertEquals(List.of(c2), urls(retry), observe("partial_robotsDisallow_retry", retry, stub, h.cache));
        }
    }

    @Test
    void partial_weakLandingPlusBotChallenge_keepsWeakAndDoesNotQueryCache(@TempDir Path tempDir) throws Exception {
        assertTransientSecondCandidateNotCached(
                tempDir,
                "partial_botChallenge",
                "https://docs.mossbloom.example/",
                "/",
                LANDING_HTML_MOSSBLOOM,
                false,
                ex -> LoopbackStubHttpTransport.sendText(
                        ex, 403, "text/html; charset=utf-8", BOT_CHALLENGE_HTML,
                        Map.of("cf-mitigated", "challenge")),
                180L);
    }

    @Test
    void partial_weakMismatchPlus429_keepsWeakAndDoesNotQueryCache(@TempDir Path tempDir) throws Exception {
        assertTransientSecondCandidateNotCached(
                tempDir,
                "partial_429",
                "https://docs.mossbloom.example/items/dew_lantern",
                "/items/dew_lantern",
                DEDICATED_OLD_MC_HTML,
                true,
                ex -> LoopbackStubHttpTransport.sendText(
                        ex, 429, "text/plain", "rate limited", Map.of("Retry-After", "10")),
                15L);
    }

    @Test
    void partial_weakLandingPlus500_keepsWeakAndDoesNotQueryCache(@TempDir Path tempDir) throws Exception {
        assertTransientSecondCandidateNotCached(
                tempDir,
                "partial_500",
                "https://docs.mossbloom.example/",
                "/",
                LANDING_HTML_MOSSBLOOM,
                false,
                ex -> LoopbackStubHttpTransport.sendText(ex, 500, "text/plain", "internal error"),
                1L);
    }

    @Test
    void partial_weakLandingPlusJsOnlyEmptyShell_probesSecondAndKeepsWeak(@TempDir Path tempDir) throws Exception {
        String landing = "https://docs.mossbloom.example/";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of(
                "docs.mossbloom.example|/", LANDING_HTML_MOSSBLOOM,
                "guide.mossbloom.example|/items/dew_lantern", JS_ONLY_SHELL_HTML))) {
            Harness h = newHarness(tempDir, stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of(landing, c2), 1), CancellationToken.NONE);
            String obs = observe("partial_jsEmptyShell", res, stub, h.cache);
            assertEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(List.of(landing), urls(res), obs);
            assertEquals(1L, stub.countForPath("guide.mossbloom.example", "/items/dew_lantern"),
                    "Weak landing must still probe candidate 2: " + obs);
            assertFalse(res.documents().get(0).excerpt().isBlank(), obs);
        }
    }

    @Test
    void partial_weakLanding_cancelledOnCandidate2_returnsCancelledNotOk(@TempDir Path tempDir) throws Exception {
        assertCancelledOnCandidate2(tempDir, "cancel_afterLanding",
                "https://docs.mossbloom.example/", "/", LANDING_HTML_MOSSBLOOM);
    }

    @Test
    void partial_weakMismatch_cancelledOnCandidate2_returnsCancelledNotOk(@TempDir Path tempDir) throws Exception {
        assertCancelledOnCandidate2(tempDir, "cancel_afterMismatch",
                "https://docs.mossbloom.example/items/dew_lantern", "/items/dew_lantern", DEDICATED_OLD_MC_HTML);
    }

    private void assertCancelledOnCandidate2(
            Path dir, String label, String weakUrl, String weakPath, String weakHtml) throws Exception {
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        ManualCancellationToken token = new ManualCancellationToken();
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                token.cancel("player_cancelled_mid_lookup");
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                return;
            }
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && weakPath.equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", weakHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(dir, stub);
            RetrievalResponse res = h.service.retrieve(dewLanternRequest(List.of(weakUrl, c2), 1), token);
            String obs = observe(label, res, stub, h.cache);
            assertEquals(1L, stub.countForPath("guide.mossbloom.example", "/items/dew_lantern"),
                    "Candidate 2 must be reached before cancellation: " + obs);
            assertEquals(RetrievalStatus.CANCELLED, res.status(),
                    "Cancelled candidate 2 must return CANCELLED, never OK with weak doc: " + obs);
            assertTrue(res.documents().isEmpty(), obs);
            assertEquals(0, h.cache.queryPutCount.get(), "Cancelled run must never write query cache: " + obs);
        }
    }

    @Test
    void partial_weakMismatchPlusBudgetExceeded_capsAt10RequestsAndDoesNotQueryCache(@TempDir Path tempDir)
            throws Exception {
        // Exact budget trace (max 10):
        // 1: api.modrinth.com /v2/project/mossbloom (404)
        // 2: api.modrinth.com /v2/search (200 empty)
        // 3-4: docs.mossbloom.example robots + 302 -> docs-r1
        // 5-6: docs-r1.mossbloom.example robots + 302 -> docs-r2
        // 7-8: docs-r2.mossbloom.example robots + 200 (1.19.2 weak dedicated)
        // 9-10: guide.mossbloom.example robots + 302 -> /items/dew_lantern_v2
        // 11th (blocked): guide.mossbloom.example /items/dew_lantern_v2 -> REQUEST_BUDGET_EXCEEDED
        String c1 = "https://docs.mossbloom.example/items/dew_lantern";
        String c1Final = "https://docs-r2.mossbloom.example/items/dew_lantern";
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        String c2Final = "https://guide.mossbloom.example/items/dew_lantern_v2";
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host())) {
                if ("/v2/search".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":[]}");
                } else {
                    LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"error\":\"not_found\"}");
                }
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://docs-r1.mossbloom.example/items/dew_lantern");
                return;
            }
            if ("docs-r1.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendRedirect(ex, 302, c1Final);
                return;
            }
            if ("docs-r2.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_OLD_MC_HTML);
                return;
            }
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                LoopbackStubHttpTransport.sendRedirect(ex, 302, c2Final);
                return;
            }
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern_v2".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(c1, c2), 1);
            RetrievalResponse first = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe("partial_budgetExceeded_first", first, stub, h.cache);
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs);
            assertEquals(RetrievalStatus.OK, first.status(), obs);
            assertEquals(List.of(c1Final), urls(first), obs);
            assertTrue(first.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, stub.requestCount(),
                    "Should have probed candidate 2 until hitting the 10-request budget: " + obs);
            assertEquals(0, h.cache.queryPutCount.get(),
                    "Budget-exceeded partial result must NOT be 48h query-cached: " + obs);

            // Replay now uses cached Modrinth + c1 page + guide robots.txt, so c2 fits in budget and wins
            stub.clearObserved();
            RetrievalResponse second = h.service.retrieve(req, CancellationToken.NONE);
            String obs2 = observe("partial_budgetExceeded_retry", second, stub, h.cache);
            assertTrue(stub.requestCount() <= SourceDiscoveryOrchestrator.DEFAULT_MAX_HTTP_REQUESTS, obs2);
            assertEquals(List.of(c2Final), urls(second), obs2);
            assertFalse(second.documents().get(0).versionMismatchPossible(), obs2);
        }
    }

    @Test
    void allCandidatesBlockedOrEmptyOrFailed_neverReturnsOk(@TempDir Path tempDir) throws Exception {
        String c1 = "https://docs.mossbloom.example/items/dew_lantern";

        // Denylisted only
        try (LoopbackStubHttpTransport stub = standardMossbloomStub(Map.of())) {
            Harness h = newHarness(tempDir.resolve("all_deny"), stub);
            RetrievalResponse res = h.service.retrieve(
                    dewLanternRequest(List.of("https://mossbloom.fandom.com/wiki/Dew_Lantern"), 1),
                    CancellationToken.NONE);
            String obs = observe("all_denylisted", res, stub, h.cache);
            assertNotEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(RetrievalStatus.NO_RESULTS, res.status(), obs);
            assertTrue(res.documents().isEmpty(), obs);
            assertEquals(0L, stub.countForHost("mossbloom.fandom.com"), obs);
        }

        // robots.txt disallow
        assertAllFailedCase(tempDir.resolve("all_robots"), "all_robots", c1, true,
                ex -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html", DEDICATED_CURRENT_HTML),
                RetrievalStatus.DISABLED_BY_POLICY, false);

        // bot challenge / captcha
        assertAllFailedCase(tempDir.resolve("all_captcha"), "all_captcha", c1, false,
                ex -> LoopbackStubHttpTransport.sendText(
                        ex, 403, "text/html; charset=utf-8", BOT_CHALLENGE_HTML,
                        Map.of("cf-mitigated", "challenge")),
                RetrievalStatus.DISABLED_BY_POLICY, false);

        // 429 rate limited
        assertAllFailedCase(tempDir.resolve("all_429"), "all_429", c1, false,
                ex -> LoopbackStubHttpTransport.sendText(
                        ex, 429, "text/plain", "too many", Map.of("Retry-After", "10")),
                RetrievalStatus.UNAVAILABLE, false);

        // 500 server error
        assertAllFailedCase(tempDir.resolve("all_500"), "all_500", c1, false,
                ex -> LoopbackStubHttpTransport.sendText(ex, 500, "text/plain", "boom"),
                RetrievalStatus.ERROR, false);

        // JS-only empty shell (200 with zero extractable text)
        assertAllFailedCase(tempDir.resolve("all_js"), "all_jsShell", c1, false,
                ex -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", JS_ONLY_SHELL_HTML),
                RetrievalStatus.NO_RESULTS, true);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    @FunctionalInterface
    private interface ExchangeResponder {
        void respond(HttpExchange ex) throws IOException;
    }

    private void assertTransientSecondCandidateNotCached(
            Path tempDir,
            String label,
            String weakUrl,
            String weakPath,
            String weakHtml,
            boolean expectWeakMismatch,
            ExchangeResponder failureResponder,
            long advanceSecondsBeforeRetry) throws Exception {
        String c2 = "https://guide.mossbloom.example/items/dew_lantern";
        AtomicBoolean fail = new AtomicBoolean(true);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && weakPath.equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", weakHtml);
                return;
            }
            if ("guide.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                if (fail.get()) {
                    failureResponder.respond(ex);
                } else {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", DEDICATED_CURRENT_HTML);
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(tempDir, stub);
            RetrievalRequest req = dewLanternRequest(List.of(weakUrl, c2), 1);
            RetrievalResponse first = h.service.retrieve(req, CancellationToken.NONE);
            String obs = observe(label, first, stub, h.cache);
            assertEquals(RetrievalStatus.OK, first.status(), obs);
            assertEquals(List.of(weakUrl), urls(first), obs);
            assertEquals(expectWeakMismatch, first.documents().get(0).versionMismatchPossible(), obs);
            assertEquals(1L, stub.countForPath("guide.mossbloom.example", "/items/dew_lantern"),
                    "Candidate 2 must be attempted exactly once (0 retries): " + obs);
            assertEquals(0, h.cache.queryPutCount.get(),
                    "Partial/failed candidate 2 must NOT 48h query-cache weak result: " + obs);

            h.clock.advanceSeconds(advanceSecondsBeforeRetry);
            fail.set(false);
            stub.clearObserved();
            RetrievalResponse retry = h.service.retrieve(req, CancellationToken.NONE);
            String obsRetry = observe(label + "_retry", retry, stub, h.cache);
            assertEquals(List.of(c2), urls(retry), obsRetry);
            assertFalse(retry.documents().get(0).versionMismatchPossible(), obsRetry);
        }
    }

    private void assertAllFailedCase(
            Path dir,
            String label,
            String url,
            boolean disallowRobots,
            ExchangeResponder responder,
            RetrievalStatus expectedStatus,
            boolean allowNegativeCache) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain",
                        disallowRobots ? ROBOTS_DISALLOW : ROBOTS_ALLOW);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            if ("docs.mossbloom.example".equals(req.host()) && "/items/dew_lantern".equals(req.path())) {
                responder.respond(ex);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            Harness h = newHarness(dir, stub);
            RetrievalResponse res = h.service.retrieve(dewLanternRequest(List.of(url), 1), CancellationToken.NONE);
            String obs = observe(label, res, stub, h.cache);
            assertNotEquals(RetrievalStatus.OK, res.status(), obs);
            assertEquals(expectedStatus, res.status(), obs);
            assertTrue(res.documents().isEmpty(), obs);
            assertEquals(0, h.cache.queryPutCount.get(), obs);
            if (!allowNegativeCache) {
                assertTrue(h.cache.negativeTtls.isEmpty(), "Failures must never be negative-cached: " + obs);
            }
        }
    }

    private static LoopbackStubHttpTransport standardMossbloomStub(Map<String, String> htmlByHostAndPath)
            throws IOException {
        return new LoopbackStubHttpTransport((req, ex) -> {
            if (handleRobotsAllow(req, ex)) {
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/mossbloom".equals(req.path())) {
                sendModrinthConfirmed(ex, "mossbloom", "Mossbloom", "", "");
                return;
            }
            String body = htmlByHostAndPath.get(req.host() + "|" + req.path());
            if (body != null) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", body);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        });
    }

    private static boolean handleRobotsAllow(StubRequest req, HttpExchange ex) throws IOException {
        if ("/robots.txt".equals(req.path())) {
            LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", ROBOTS_ALLOW);
            return true;
        }
        return false;
    }

    private static void sendModrinthConfirmed(
            HttpExchange ex, String slug, String title, String wikiUrl, String sourceUrl) throws IOException {
        String json = """
                {
                  "id": "SYN_%s",
                  "slug": "%s",
                  "title": "%s",
                  "loaders": ["neoforge"],
                  "game_versions": ["1.21.1"],
                  "wiki_url": "%s",
                  "source_url": "%s",
                  "issues_url": ""
                }
                """.formatted(slug.toUpperCase(), slug, title, wikiUrl, sourceUrl);
        LoopbackStubHttpTransport.sendText(ex, 200, "application/json", json);
    }

    private static ExternalKnowledgeLookupDescriptor mossbloomDewLantern(List<String> declaredUrls) {
        return new ExternalKnowledgeLookupDescriptor(
                "ITEM",
                "mossbloom:dew_lantern",
                "mossbloom",
                "Dew Lantern",
                "item.mossbloom.dew_lantern",
                "mossbloom",
                "Mossbloom",
                MOD_CURRENT,
                MC_CURRENT,
                "neoforge",
                declaredUrls,
                "CONFIRMED");
    }

    private static RetrievalRequest dewLanternRequest(List<String> declaredUrls, int maxDocs) {
        return new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION,
                "dew lantern",
                mossbloomDewLantern(declaredUrls),
                MOD_CURRENT,
                MC_CURRENT,
                maxDocs);
    }

    private static List<String> urls(RetrievalResponse res) {
        return res.documents().stream().map(ExternalDocumentEvidence::sourceUrl).toList();
    }

    private static void assertDocMatches(
            ExternalDocumentEvidence doc,
            String expectedUrl,
            String expectedSnippet,
            boolean expectedMismatch,
            String obs) {
        assertEquals(expectedUrl, doc.sourceUrl(), obs);
        assertEquals(PassageSelector.buildUnifiedDocId(expectedUrl), doc.docId(), obs);
        assertTrue(doc.untrusted(), obs);
        assertEquals(expectedMismatch, doc.versionMismatchPossible(), obs);
        assertTrue(doc.excerpt().contains(expectedSnippet),
                "Expected snippet '" + expectedSnippet + "' in '" + doc.excerpt() + "' | " + obs);
    }

    private static String observe(
            String label, RetrievalResponse res, LoopbackStubHttpTransport stub, RecordingCacheStore cache) {
        String docs = res.documents().stream()
                .map(d -> d.sourceUrl() + "(mc=" + d.minecraftVersion() + ",mod=" + d.modVersion()
                        + ",mm=" + d.versionMismatchPossible() + ",id=" + d.docId() + ")")
                .collect(Collectors.joining(";"));
        String reqs = stub.observedRequests().stream()
                .map(r -> r.host() + r.path())
                .collect(Collectors.joining(","));
        String line = "W3_OBS | " + label
                + " | status=" + res.status()
                + " | detail=" + res.detailMessage()
                + " | fromCache=" + res.fromCache()
                + " | docs=[" + docs + "]"
                + " | qPuts=" + cache.queryPutCount.get()
                + " | qTtls=" + cache.queryTtls
                + " | reqCount=" + stub.requestCount()
                + " | reqs=[" + reqs + "]";
        System.out.println(line);
        return line;
    }

    private record Harness(
            MutableClock clock,
            RecordingCacheStore cache,
            ExternalKnowledgeSettings settings,
            RouteBExternalKnowledgeService service) {}

    private static Harness newHarness(Path dir, LoopbackStubHttpTransport stub) {
        MutableClock clock = new MutableClock(BASE_TIME_MS);
        ExternalKnowledgeDiskCache disk = new ExternalKnowledgeDiskCache(
                () -> dir.resolve("cache"), clock, 64, 2 * 1024 * 1024L);
        RecordingCacheStore recording = new RecordingCacheStore(disk);
        ExternalKnowledgeSettings settings = new ExternalKnowledgeSettings(
                () -> dir.resolve("aria-external-knowledge.json"), k -> null, k -> null);
        RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                settings, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), recording, clock, 6_000L, 0L);
        return new Harness(clock, recording, settings, service);
    }

    /**
     * Thin delegating wrapper over {@link ExternalKnowledgeDiskCache} recording query-cache and
     * negative-cache writes (and TTLs) without altering caching semantics.
     */
    private static final class RecordingCacheStore implements ExternalCacheStore {
        private final ExternalCacheStore delegate;
        final AtomicInteger queryPutCount = new AtomicInteger();
        final List<Long> queryTtls = new CopyOnWriteArrayList<>();
        final List<Long> negativeTtls = new CopyOnWriteArrayList<>();

        RecordingCacheStore(ExternalCacheStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public Optional<CachedPage> getPage(String source, String urlOrQuery, String modVersion, String mcVersion) {
            return delegate.getPage(source, urlOrQuery, modVersion, mcVersion);
        }

        @Override
        public void putPage(String source, String urlOrQuery, String modVersion, String mcVersion,
                CachedPage page, long ttlSeconds) {
            delegate.putPage(source, urlOrQuery, modVersion, mcVersion, page, ttlSeconds);
        }

        @Override
        public Optional<List<CachedPage>> getQueryResult(
                String source, String queryKey, String modVersion, String mcVersion) {
            return delegate.getQueryResult(source, queryKey, modVersion, mcVersion);
        }

        @Override
        public void putQueryResult(String source, String queryKey, String modVersion, String mcVersion,
                List<CachedPage> pages, long ttlSeconds) {
            queryPutCount.incrementAndGet();
            queryTtls.add(ttlSeconds);
            delegate.putQueryResult(source, queryKey, modVersion, mcVersion, pages, ttlSeconds);
        }

        @Override
        public Optional<CachedModIdentity> getModIdentity(String modKey, String modVersion, String mcVersion) {
            return delegate.getModIdentity(modKey, modVersion, mcVersion);
        }

        @Override
        public void putModIdentity(String modKey, String modVersion, String mcVersion,
                CachedModIdentity identity, long ttlSeconds) {
            delegate.putModIdentity(modKey, modVersion, mcVersion, identity, ttlSeconds);
        }

        @Override
        public Optional<String> getNegativeReason(String source, String key, String modVersion, String mcVersion) {
            return delegate.getNegativeReason(source, key, modVersion, mcVersion);
        }

        @Override
        public void putNegative(String source, String key, String modVersion, String mcVersion,
                String reason, long ttlSeconds) {
            negativeTtls.add(ttlSeconds);
            delegate.putNegative(source, key, modVersion, mcVersion, reason, ttlSeconds);
        }

        @Override
        public Optional<String> getRobotsTxt(String host) {
            return delegate.getRobotsTxt(host);
        }

        @Override
        public void putRobotsTxt(String host, String rawRules, long ttlSeconds) {
            delegate.putRobotsTxt(host, rawRules, ttlSeconds);
        }

        @Override
        public Optional<List<TextAndHtmlExtractor.ExtractedLink>> getPageLinks(
                String source, String url, String modVersion, String mcVersion) {
            return delegate.getPageLinks(source, url, modVersion, mcVersion);
        }

        @Override
        public void putPageLinks(String source, String url, String modVersion, String mcVersion,
                List<TextAndHtmlExtractor.ExtractedLink> links, long ttlSeconds) {
            delegate.putPageLinks(source, url, modVersion, mcVersion, links, ttlSeconds);
        }

        @Override
        public Optional<Long> getPageExpiresAtMs(String source, String url, String modVersion, String mcVersion) {
            return delegate.getPageExpiresAtMs(source, url, modVersion, mcVersion);
        }
    }
}
