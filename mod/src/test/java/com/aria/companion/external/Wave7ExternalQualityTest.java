package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedLink;
import com.aria.companion.external.TextAndHtmlExtractor.PageVersionHints;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Offline Wave 7 tests for external retrieval extraction, stub rejection, MOD relevance, packing, and versions. */
class Wave7ExternalQualityTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(BASE_TIME_MS), ZoneOffset.UTC);
    private static final long DEADLINE_MS = BASE_TIME_MS + 6_000L;

    private static ExternalKnowledgeLookupDescriptor modDescriptor(
            String modId, String displayName, List<String> urls) {
        return new ExternalKnowledgeLookupDescriptor(
                "MOD", modId, modId, displayName, "", modId, displayName,
                "1.0.0", "1.21.1", "neoforge", urls, "CONFIRMED");
    }

    private static RetrievalRequest lookup(
            String query, ExternalKnowledgeLookupDescriptor descriptor, int maxDocs) {
        return new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, query, descriptor, "1.0.0", "1.21.1", maxDocs);
    }

    private static final class StubFetchClient implements ExternalFetchClient {
        final List<String> urls = new ArrayList<>();
        private final Map<String, String> pages;

        StubFetchClient(Map<String, String> pages) {
            this.pages = pages;
        }

        @Override
        public boolean isHostCoolingDown(String host) {
            return false;
        }

        @Override
        public FetchOutcome get(String url, String accept, long deadline, CancellationToken token) {
            URI uri = URI.create(url);
            urls.add(url);
            String body = pages.get(url);
            if (body == null) {
                return FetchOutcome.failure(FetchOutcome.Status.NOT_FOUND, 404, uri, "not_found");
            }
            String contentType;
            if (uri.getPath().endsWith("/readme")) {
                contentType = "application/vnd.github.raw+json";
            } else if (uri.getHost().startsWith("api.")) {
                contentType = "application/json";
            } else if (uri.getPath().endsWith(".md")) {
                contentType = "text/markdown; charset=utf-8";
            } else {
                contentType = "text/html; charset=utf-8";
            }
            return FetchOutcome.ok(200, uri, contentType, body, Map.of());
        }
    }

    private static int countSubstring(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    @Test
    void githubWikiExtractsWikiBodyOnlyAndFormatsHtmlTablesReadably() {
        String html = """
                <!DOCTYPE html>
                <html>
                <head><title>Dragon Breeds · exampleorg/SkyDrakes Wiki · GitHub</title></head>
                <body>
                  <main>
                    <div class="repo-header">REPO_HEADER_SENTINEL</div>
                    <div id="wiki-wrapper">
                      <div class="gh-header">
                        <h1>Dragon Breeds</h1>
                        <a href="#wiki-pages-box">Jump to bottom</a>
                        <div>Author edited this page on May 3, 2024 · 3 revisions</div>
                      </div>
                      <div id="wiki-content">
                        <div class="Layout-main">
                          <div id="wiki-body" class="gollum-markdown-content">
                            <div class="markdown-body">
                              <p>Each dragon egg adapts to nearby blocks while incubating in the world.</p>
                              <div hidden>HIDDEN_BODY_SENTINEL</div>
                              <table>
                                <thead>
                                  <tr>
                                    <th><img src="/icon.png" alt=""></th>
                                    <th>Breed</th>
                                    <th>Biome</th>
                                    <th>Egg Block</th>
                                  </tr>
                                </thead>
                                <tbody>
                                  <tr>
                                    <td><img src="/fire.png" alt=""></td>
                                    <td><p>Fire</p></td>
                                    <td>Nether<br>Wastes</td>
                                    <td>Magma Block</td>
                                  </tr>
                                  <tr>
                                    <td></td>
                                    <td>Ice
                                    <td>Snowy Peaks
                                    <td>Packed Ice
                                  </tr>
                                  <tr>
                                    <td></td>
                                    <td></td>
                                  </tr>
                                </tbody>
                              </table>
                              <p>Right-click a placed egg to start the hatching timer.</p>
                            </div>
                          </div>
                          <div id="wiki-footer">WIKI_FOOTER_SENTINEL</div>
                        </div>
                        <div class="wiki-rightbar" id="wiki-pages-box">
                          <h3>Pages 12</h3>
                          <a href="/exampleorg/SkyDrakes/wiki/Hatching-Tips">Hatching Tips</a>
                          <div>Clone this wiki locally</div>
                          <div>SIDEBAR_SENTINEL</div>
                        </div>
                      </div>
                    </div>
                  </main>
                </body>
                </html>
                """;
        URI uri = URI.create("https://github.com/exampleorg/SkyDrakes/wiki/Dragon-Breeds");
        ExtractedDocument doc = TextAndHtmlExtractor.extractHtml(html, uri, "SkyDrakes", "skydrakes");

        String text = doc.text();
        assertTrue(text.startsWith("Each dragon egg adapts to nearby blocks"), text);
        assertTrue(text.contains("Breed | Biome | Egg Block\nFire | Nether Wastes | Magma Block\nIce | Snowy Peaks | Packed Ice"),
                "Expected readable pipe-separated table rows without blank lines, got:\n" + text);
        assertTrue(text.contains("Right-click a placed egg to start the hatching timer."), text);
        assertFalse(text.contains("REPO_HEADER_SENTINEL"), text);
        assertFalse(text.contains("Jump to bottom"), text);
        assertFalse(text.contains("edited this page"), text);
        assertFalse(text.contains("HIDDEN_BODY_SENTINEL"), text);
        assertFalse(text.contains("WIKI_FOOTER_SENTINEL"), text);
        assertFalse(text.contains("Clone this wiki locally"), text);
        assertFalse(text.contains("SIDEBAR_SENTINEL"), text);
        assertFalse(text.contains("Pages 12"), text);

        // Sidebar navigation links remain discoverable for wiki root link following.
        Set<String> links = doc.sameSiteLinks().stream().map(ExtractedLink::url).collect(Collectors.toSet());
        assertTrue(links.contains("https://github.com/exampleorg/SkyDrakes/wiki/Hatching-Tips"), links.toString());

        // Short multi-row table (6 pipes, < 200 chars) must not be dropped as a single-line nav bar.
        String excerpt = PassageSelector.selectBestPassage(text, doc.title(), "dragon egg incubating", null);
        assertTrue(excerpt.contains("Fire | Nether Wastes | Magma Block"), excerpt);
        assertTrue(excerpt.contains("Ice | Snowy Peaks | Packed Ice"), excerpt);

        // Single-line pipe nav bar stays penalized compared to real prose.
        String withNav = "Home | About | Docs | Wiki | Blog | Contact\n\n"
                + "Dragon eggs hatch after incubating beside warm magma blocks for twenty minutes.";
        String navExcerpt = PassageSelector.selectBestPassage(withNav, "Dragon Eggs", "dragon eggs", null);
        assertTrue(navExcerpt.startsWith("Dragon eggs hatch"), navExcerpt);
        assertFalse(navExcerpt.contains("Home | About"), navExcerpt);

        // MediaWiki #mw-content-text keeps priority over #wiki-body when both exist.
        String both = "<main><div id=\"wiki-body\"><p>WIKI_BODY</p></div>"
                + "<div id=\"mw-content-text\"><p>MW_BODY</p></div></main>";
        assertEquals("MW_BODY", TextAndHtmlExtractor.htmlToPlainText(both));
    }

    @Test
    void rejectsTitleOnlyHeadingOnlyAndBoilerplateStubs() {
        String ghTitle = "1.20.4 Dragon Breed · exampleorg/Dragon Wiki · GitHub";
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, ""));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "1.20.4 Dragon Breed"));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "Dragon Breed"));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "1.20.4 Dragon Breed · exampleorg/Dragon Wiki · GitHub"));
        assertFalse(PassageSelector.hasSubstantiveBody("1.20.4 Dragon Breed", "1.20.4 Dragon Breed - Example Wiki"));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "## 1.20.4 Dragon Breed\n\n## Overview\n\n=== Notes ==="));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, """
                1.20.4 Dragon Breed
                Jump to bottom
                Author edited this page on May 3, 2024 · 3 revisions
                Pages 12
                Clone this wiki locally
                https://github.com/exampleorg/dragon.wiki.git
                """));
        assertFalse(PassageSelector.hasSubstantiveBody(
                ghTitle, "1.20.4 Dragon Breed Jump to bottom Author edited this page · 2 revisions"));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "3 revisions"));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "1.20.4 Dragon Breed: TODO"));
        assertFalse(PassageSelector.hasSubstantiveBody(ghTitle, "--- | --- | --- | ---"));
        assertFalse(PassageSelector.hasSubstantiveBody("龙族品种指南与介绍 · Wiki", "龙族品种指南与介绍"));
        assertFalse(PassageSelector.hasSubstantiveBody("龙族", "即将更新"));

        assertFalse(PassageSelector.isDocumentRelevant(ghTitle, "1.20.4 Dragon Breed", "dragon breed", null));
        assertFalse(PassageSelector.isDocumentRelevant(ghTitle, "## 1.20.4 Dragon Breed", "dragon breed", null));

        // Valid short sentences and table rows whose first cell matches the title remain accepted.
        assertTrue(PassageSelector.hasSubstantiveBody("Pupfish Locator", "This tool emits sound."));
        assertTrue(PassageSelector.hasSubstantiveBody("怪鱼寻觅器", "这是一个定位器。"));
        assertTrue(PassageSelector.hasSubstantiveBody("Fire", "Fire | Nether | Magma Block"));
        assertTrue(PassageSelector.hasSubstantiveBody(
                "1.20.4 Dragon Breed", "1.20.4 Dragon Breed - A volcanic breed found near lava lakes."));
    }

    @Test
    void rejectsStaleStubFromQueryCache(@TempDir Path tempDir) {
        String wikiUrl = "https://github.com/exampleorg/skydrakes/wiki";
        ExternalKnowledgeLookupDescriptor desc = modDescriptor("skydrakes", "SkyDrakes", List.of(wikiUrl));
        RetrievalRequest req = lookup("dragon breed", desc, 1);
        String cacheSource = "query:mod:skydrakes";
        String queryKey = SourceDiscoveryOrchestrator.buildQueryCacheKey(req, desc, "skydrakes");
        CachedPage staleStub = new CachedPage(
                "GitHub Wiki (exampleorg/skydrakes)",
                wikiUrl + "/1.20.4-Dragon-Breed",
                "1.20.4 Dragon Breed · exampleorg/skydrakes Wiki · GitHub",
                "skydrakes",
                "",
                "",
                "1.20.4 Dragon Breed\nJump to bottom\nAuthor edited this page · 2 revisions",
                BASE_TIME_MS);

        // 1. Stale stub with nothing live -> NO_RESULTS, never served from cache.
        ExternalKnowledgeDiskCache missCache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("miss"), CLOCK, 32, 1024 * 1024L);
        missCache.putQueryResult(cacheSource, queryKey, "1.0.0", "1.21.1", List.of(staleStub), 3600L);
        RetrievalResponse miss = new SourceDiscoveryOrchestrator(new StubFetchClient(Map.of()), missCache, CLOCK)
                .retrieve(req, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(RetrievalStatus.NO_RESULTS, miss.status());
        assertEquals("no_relevant_document", miss.detailMessage());
        assertTrue(miss.documents().isEmpty());

        // 2. Stale stub with substantive live page -> returns fresh live page.
        ExternalKnowledgeDiskCache hitCache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("hit"), CLOCK, 32, 1024 * 1024L);
        hitCache.putQueryResult(cacheSource, queryKey, "1.0.0", "1.21.1", List.of(staleStub), 3600L);
        StubFetchClient live = new StubFetchClient(Map.of(
                wikiUrl, "<main><a href=\"/exampleorg/skydrakes/wiki/Dragon-Breeds\">Dragon Breeds</a></main>",
                wikiUrl + "/Dragon-Breeds", """
                        <html><head><title>Dragon Breeds · exampleorg/skydrakes Wiki · GitHub</title></head>
                        <body><main><div id="wiki-body">
                        <p>Fire and ice dragon breeds hatch when eggs rest near matching elemental blocks.</p>
                        </div></main></body></html>
                        """));
        RetrievalResponse hit = new SourceDiscoveryOrchestrator(live, hitCache, CLOCK)
                .retrieve(req, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(RetrievalStatus.OK, hit.status());
        assertFalse(hit.fromCache());
        assertEquals(wikiUrl + "/Dragon-Breeds", hit.documents().getFirst().sourceUrl());
        assertTrue(hit.documents().getFirst().excerpt().contains("elemental blocks"));
    }

    @Test
    void githubWikiFallsBackFromStubToRawMarkdownOrSecondSubpageOrNoResults() {
        String wiki = "https://github.com/exampleorg/skydrakes/wiki";
        String stubPage = wiki + "/Dragon-Breed-Alpha";
        String goodPage = wiki + "/Dragon-Breed-Beta";
        String thirdPage = wiki + "/Dragon-Breed-Gamma";
        String stubRaw = "https://raw.githubusercontent.com/wiki/exampleorg/skydrakes/Dragon-Breed-Alpha.md";
        String homeHtml = """
                <html><head><title>Home</title></head><body><main>
                  <div id="wiki-body"><p>Welcome to the wiki.</p></div>
                  <div class="wiki-rightbar">
                    <a href="/exampleorg/skydrakes/wiki/Dragon-Breed-Alpha">Dragon Breed Alpha</a>
                    <a href="/exampleorg/skydrakes/wiki/Dragon-Breed-Beta">Dragon Breed Beta</a>
                    <a href="/exampleorg/skydrakes/wiki/Dragon-Breed-Gamma">Dragon Breed Gamma</a>
                  </div>
                </main></body></html>
                """;
        String stubHtml = """
                <html><head><title>Dragon Breed Alpha · exampleorg/skydrakes Wiki · GitHub</title></head>
                <body><main>
                  <div class="gh-header"><h1>Dragon Breed Alpha</h1><span>Jump to bottom</span></div>
                  <div id="wiki-body"><h2>Dragon Breed Alpha</h2></div>
                </main></body></html>
                """;
        String goodHtml = """
                <html><head><title>Dragon Breed Beta · exampleorg/skydrakes Wiki · GitHub</title></head>
                <body><main><div id="wiki-body">
                  <p>Beta dragon breeds incubate beside packed ice blocks in cold mountain biomes.</p>
                </div></main></body></html>
                """;
        String thirdHtml = goodHtml.replace("Beta", "Gamma").replace("packed ice", "mossy stone");
        ExternalKnowledgeLookupDescriptor desc = modDescriptor("skydrakes", "SkyDrakes", List.of(wiki));

        // 1. First subpage is a stub (raw .md 404) -> falls back to second matching subpage.
        StubFetchClient fallbackFetch = new StubFetchClient(Map.of(wiki, homeHtml, stubPage, stubHtml, goodPage, goodHtml));
        var fallbackOut = new GitHubSourceAdapter(fallbackFetch, null, CLOCK)
                .retrieve(wiki, lookup("dragon breed", desc, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, fallbackOut.documents().size());
        assertEquals(goodPage, fallbackOut.documents().getFirst().sourceUrl());
        assertTrue(fallbackFetch.urls.contains(stubRaw));
        assertFalse(fallbackFetch.urls.contains(thirdPage));

        // 2. First subpage HTML is a stub, raw .md is substantive -> recovers from raw .md without fetching 2nd subpage.
        StubFetchClient rawFetch = new StubFetchClient(Map.of(
                wiki, homeHtml,
                stubPage, stubHtml,
                stubRaw, "# Dragon Breed Alpha\n\nAlpha dragon breeds hatch near magma blocks after ten minutes.",
                goodPage, goodHtml));
        var rawOut = new GitHubSourceAdapter(rawFetch, null, CLOCK)
                .retrieve(wiki, lookup("dragon breed", desc, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, rawOut.documents().size());
        assertEquals(stubPage, rawOut.documents().getFirst().sourceUrl());
        assertTrue(rawOut.documents().getFirst().excerpt().contains("magma blocks"));
        assertFalse(rawFetch.urls.contains(goodPage));

        // 3. Only stub subpages -> NO_RESULTS from orchestrator.
        StubFetchClient allStubs = new StubFetchClient(Map.of(
                wiki, homeHtml,
                stubPage, stubHtml,
                stubRaw, "# Dragon Breed Alpha\n",
                goodPage, stubHtml.replace("Alpha", "Beta")));
        RetrievalResponse noRes = new SourceDiscoveryOrchestrator(allStubs, null, CLOCK)
                .retrieve(lookup("dragon breed", desc, 1), DEADLINE_MS, CancellationToken.NONE);
        assertEquals(RetrievalStatus.NO_RESULTS, noRes.status());
        assertEquals("no_relevant_document", noRes.detailMessage());
        assertFalse(allStubs.urls.contains(thirdPage));

        // 4. cap == 1 and first subpage is substantive -> no raw .md and no 2nd subpage.
        String alphaGood = goodHtml.replace("Beta", "Alpha");
        StubFetchClient singleFetch = new StubFetchClient(Map.of(
                wiki, homeHtml, stubPage, alphaGood, goodPage, goodHtml, thirdPage, thirdHtml));
        var singleOut = new GitHubSourceAdapter(singleFetch, null, CLOCK)
                .retrieve(wiki, lookup("dragon breed", desc, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, singleOut.documents().size());
        assertEquals(List.of(wiki, stubPage), singleFetch.urls);

        // 5. cap == 2 -> fetches at most 2 matching subpages (never the 3rd).
        StubFetchClient twoFetch = new StubFetchClient(Map.of(
                wiki, homeHtml, stubPage, alphaGood, goodPage, goodHtml, thirdPage, thirdHtml));
        var twoOut = new GitHubSourceAdapter(twoFetch, null, CLOCK)
                .retrieve(wiki, lookup("dragon breed", desc, 2), 2, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(2, twoOut.documents().size());
        assertFalse(twoFetch.urls.contains(thirdPage));
    }

    @Test
    void modLevelDescriptorUsesQueryWordsInsteadOfMatchingGenericReadme() {
        String repo = "https://github.com/exampleorg/ExampleMobs";
        ExternalKnowledgeLookupDescriptor mod = modDescriptor("examplemobs", "Example Mobs", List.of(repo));

        assertEquals("raven tame", PassageSelector.deriveSubject("raven tame", mod));
        assertEquals("Example Mobs", PassageSelector.deriveSubject("", mod));
        assertEquals(List.of("raven", "tame"),
                PassageSelector.extractSubjectOrQueryContentWords("raven tame", mod));
        assertEquals(List.of(), DocumentAliases.subjects(mod));

        String genericReadme = "Example Mobs adds many creatures across forests, oceans, and deserts.";
        String singleWordReadme = "Example Mobs adds many creatures you can tame across forests and deserts.";
        String ravenPage = "Ravens are clever birds that you can tame by tossing pumpkin seeds near them.";

        assertFalse(PassageSelector.isDocumentRelevant("Example Mobs", genericReadme, "raven tame", mod));
        assertFalse(PassageSelector.isDocumentRelevant("Example Mobs", singleWordReadme, "raven tame", mod, true));
        assertFalse(PassageSelector.isDocumentRelevant("Example Mobs README", singleWordReadme, "raven tame", mod));
        assertTrue(PassageSelector.isDocumentRelevant("Raven", ravenPage, "raven tame", mod));
        assertTrue(PassageSelector.isDocumentRelevant(
                "Raven", "Ravens are tamed with pumpkin seeds in snowy taigas.", "raven tame", mod, false));

        // Empty or generic/mod-name-only queries still match the generic README.
        assertTrue(PassageSelector.isDocumentRelevant("Example Mobs", genericReadme, "", mod, true));
        assertTrue(PassageSelector.isDocumentRelevant("Example Mobs", genericReadme, "what is Example Mobs", mod, true));
        assertTrue(PassageSelector.isDocumentRelevant("Example Mobs", genericReadme, "Example Mobs guide", mod, true));

        // End-to-end: GitHubSourceAdapter skips single-word-matching README and picks /wiki/Raven over /wiki/About-Example-Mobs.
        StubFetchClient fetch = new StubFetchClient(Map.of(
                "https://api.github.com/repos/exampleorg/ExampleMobs/readme",
                "# Example Mobs\n\n" + singleWordReadme + "\n",
                repo + "/wiki", """
                        <main><div class="wiki-rightbar">
                          <a href="/exampleorg/ExampleMobs/wiki/About-Example-Mobs">About Example Mobs</a>
                          <a href="/exampleorg/ExampleMobs/wiki/Raven">Raven</a>
                        </div></main>
                        """,
                repo + "/wiki/About-Example-Mobs",
                "<html><head><title>About Example Mobs</title></head><body><main><p>" + genericReadme + "</p></main></body></html>",
                repo + "/wiki/Raven",
                "<html><head><title>Raven</title></head><body><main><div id=\"wiki-body\"><p>" + ravenPage + "</p></div></main></body></html>"));
        var out = new GitHubSourceAdapter(fetch, null, CLOCK)
                .retrieve(repo, lookup("raven tame", mod, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, out.documents().size(), fetch.urls.toString());
        assertEquals(repo + "/wiki/Raven", out.documents().getFirst().sourceUrl());
        assertFalse(fetch.urls.contains(repo + "/wiki/About-Example-Mobs"), fetch.urls.toString());
    }

    @Test
    void selectBestPassagePacksMultipleParagraphsAndTablesUpToMaxExcerptChars() {
        String p1 = "PARA_ONE: The Ember Kiln smelting cycle begins when you load crushed basalt and coal coke "
                + "into the upper hopper and latch the iron door. Keep the flue damper half open so heat rises "
                + "steadily through the refractory bricks without venting useful thermal pressure into the room. "
                + "Operators should monitor the brass gauge until the chamber glows bright orange and settles.";
        String p2 = "PARA_TWO: During the second stage, add powdered quartz flux through the side chute to bind "
                + "slag impurities before tapping the crucible. This continuation paragraph stays in the same "
                + "section and explains why steady airflow prevents brittle ingots during long overnight batches. "
                + "A single bucket of flux treats eight consecutive stacks of crushed ore cleanly.";
        String p3 = "PARA_THREE: Once the gauge crosses the red mark, pull the lower lever to pour molten alloy "
                + "into chilled casting basins arranged along the front trench. Wait thirty seconds for each "
                + "basin to solidify before removing the finished blocks with tongs or an automated chute. "
                + "Pouring too early splashes slag and cuts total metal output by roughly one quarter.";
        String p4 = "PARA_FOUR: Ember Kiln smelting efficiency improves further when twin bellows pump air from "
                + "opposite sides of the firebox on alternating redstone pulses. Each paired bellows lowers "
                + "fuel consumption while maintaining peak smelting temperature across dense alloy recipes. "
                + "Connect both bellows with insulated copper ducts to avoid losing pressure around corners.";
        String p5 = "PARA_FIVE: For Ember Kiln smelting maintenance, scrape cooled clinker from the grate every "
                + "twenty cycles using an iron shovel. Clogged grates slow smelting throughput and force the "
                + "chamber back into its warm-up phase until fresh air reaches the glowing ember bed again. "
                + "Replacement firebricks slot directly into worn corners without tearing down the chimney.";
        String p6 = "PARA_SIX: Advanced Ember Kiln smelting layouts chain three kilns beside a shared chimney "
                + "stack so waste heat pre-warms incoming ore hoppers. Shared chimneys reduce startup smelting "
                + "delays across the entire workshop and keep secondary alloy basins ready for quick pours. "
                + "Always leave one walkway block between neighboring fireboxes for safe inspection access.";
        String p7 = "PARA_SEVEN: Extra Ember Kiln smelting notes cover seasonal storage of dry coal coke inside "
                + "covered barrels so damp fuel never chills the firebox during high-volume smelting runs. "
                + "Label each barrel by grade and keep spare brass gauges inside a nearby workshop chest.";

        // Include a duplicate of p2 to verify duplicate bodies are never packed twice.
        String doc = "## Smelting\n" + p1 + "\n\n" + p2 + "\n\n" + p2 + "\n\n" + p3 + "\n\n"
                + "## Bellows\n" + p4 + "\n\n"
                + "## Maintenance\n" + p5 + "\n\n"
                + "## Layouts\n" + p6 + "\n\n"
                + "## Storage\n" + p7 + "\n";

        String excerpt = PassageSelector.selectBestPassage(doc, "Ember Kiln", "ember kiln smelting", null);
        assertTrue(excerpt.length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS,
                "Exceeded MAX_EXCERPT_CHARS: " + excerpt.length());
        assertTrue(excerpt.length() > 1_800, "Expected excerpt packed close to 2,400 chars, got: " + excerpt.length());
        for (String marker : List.of("PARA_ONE:", "PARA_TWO:", "PARA_THREE:", "PARA_FOUR:", "PARA_FIVE:")) {
            assertEquals(1, countSubstring(excerpt, marker), "Expected single occurrence of " + marker + ":\n" + excerpt);
        }
        // Same-section continuations precede other sections.
        assertTrue(excerpt.indexOf("PARA_ONE:") < excerpt.indexOf("PARA_TWO:"));
        assertTrue(excerpt.indexOf("PARA_TWO:") < excerpt.indexOf("PARA_THREE:"));
        assertTrue(excerpt.indexOf("PARA_THREE:") < excerpt.indexOf("PARA_FOUR:"));

        // Long multi-row table (> 520 chars) splits on row boundaries with zero duplicate rows.
        StringBuilder tableDoc = new StringBuilder("## Breed Table\nBreed | Habitat | Catalyst Block | Hatch Minutes\n");
        for (int i = 1; i <= 18; i++) {
            tableDoc.append(String.format("Drake-%02d | Biome-%02d | Catalyst-Stone-%02d | %d min%n", i, i, i, 10 + i));
        }
        String tableExcerpt = PassageSelector.selectBestPassage(
                tableDoc.toString(), "SkyDrakes", "breed table habitat", null);
        assertTrue(tableExcerpt.length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
        assertTrue(tableExcerpt.contains("Breed | Habitat | Catalyst Block | Hatch Minutes"), tableExcerpt);
        for (int i = 1; i <= 18; i++) {
            String row = String.format("Drake-%02d | Biome-%02d | Catalyst-Stone-%02d | %d min", i, i, i, 10 + i);
            assertEquals(1, countSubstring(tableExcerpt, row), "Missing or duplicate row " + row + ":\n" + tableExcerpt);
        }
    }

    @Test
    void versionPrefixedWikiTitlesAreRankedAndFlaggedForMismatch(@TempDir Path tempDir) {
        String wiki = "https://github.com/exampleorg/skydrakes/wiki";
        String prefix = wiki.toLowerCase() + "/";
        ExternalKnowledgeLookupDescriptor desc = modDescriptor("skydrakes", "SkyDrakes", List.of(wiki));
        RetrievalRequest req = lookup("dragon breed", desc, 1);

        List<ExtractedLink> links = List.of(
                new ExtractedLink(wiki + "/1.20.4-Dragon-Breed", "1.20.4 Dragon Breed"),
                new ExtractedLink(wiki + "/Dragon-Breeds", "Dragon Breeds"),
                new ExtractedLink(wiki + "/1.21.1-Dragon-Breed", "1.21.1 Dragon Breed"));
        List<String> ranked = GitHubSourceAdapter.rankWikiLinks(links, prefix, req, "1.21.1", 3)
                .stream().map(ExtractedLink::url).toList();
        assertEquals(List.of(
                wiki + "/1.21.1-Dragon-Breed",
                wiki + "/Dragon-Breeds",
                wiki + "/1.20.4-Dragon-Breed"), ranked);

        List<ExtractedLink> trailing = List.of(
                new ExtractedLink(wiki + "/Dragon-Breeds-(1.20.4)", "Dragon Breeds (1.20.4)"),
                new ExtractedLink(wiki + "/Dragon-Breeds", "Dragon Breeds"));
        assertEquals(wiki + "/Dragon-Breeds",
                GitHubSourceAdapter.rankWikiLinks(trailing, prefix, req, "1.21.1", 2).getFirst().url());

        // B8 contract preserved: TextAndHtmlExtractor still does not invent unlabelled versions.
        PageVersionHints hints = TextAndHtmlExtractor.extractExplicitVersions(
                wiki + "/1.20.4-Dragon-Breed",
                "1.20.4 Dragon Breed",
                "Fire dragon breeds hatch near magma blocks.",
                "SkyDrakes",
                "skydrakes");
        assertEquals("", hints.minecraftVersion());

        // Leading/bracketed MC versions (1.12-1.29) set versionMismatchPossible when pageMcVersion is blank.
        assertTrue(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.20.4 Dragon Breed", req));
        assertTrue(SourceDiscoveryOrchestrator.isExplicitVersionMismatch(
                "", "", "1.20.4 Dragon Breed · exampleorg/skydrakes Wiki · GitHub", req));
        assertTrue(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "[1.20.1] Guide", req));
        assertTrue(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "(1.19.2) Dragon Breed", req));
        assertTrue(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.20.x Dragon Breed", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.21.1 Dragon Breed", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.21 Dragon Breed", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.20.1 - 1.21.1 Guide", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "[1.20.1/1.21.1] Guide", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.20.1+ Guide", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "v1.20.4 Guide", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.2.0 Guide", req));
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "", "1.20.4.1 Guide", req));
        // Explicit body MC version wins over a leading title version.
        assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "1.21.1", "1.20.4 Dragon Breed", req));

        // End-to-end: versionMismatchPossible stays true on both fresh fetch and query-cache replay.
        ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("ver_cache"), CLOCK, 32, 1024 * 1024L);
        StubFetchClient fetch = new StubFetchClient(Map.of(
                wiki, "<main><a href=\"/exampleorg/skydrakes/wiki/1.20.4-Dragon-Breed\">1.20.4 Dragon Breed</a></main>",
                wiki + "/1.20.4-Dragon-Breed", """
                        <html><head><title>1.20.4 Dragon Breed · exampleorg/skydrakes Wiki · GitHub</title></head>
                        <body><main><div id="wiki-body">
                        <p>In this release, fire dragon breeds incubate beside magma blocks and netherrack.</p>
                        </div></main></body></html>
                        """));
        SourceDiscoveryOrchestrator orchestrator = new SourceDiscoveryOrchestrator(fetch, cache, CLOCK);
        RetrievalResponse fresh = orchestrator.retrieve(req, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(RetrievalStatus.OK, fresh.status());
        assertEquals("", fresh.documents().getFirst().minecraftVersion());
        assertTrue(fresh.documents().getFirst().versionMismatchPossible());

        int calls = fetch.urls.size();
        RetrievalResponse cached = orchestrator.retrieve(req, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(RetrievalStatus.OK, cached.status());
        assertTrue(cached.fromCache());
        assertEquals(calls, fetch.urls.size());
        assertTrue(cached.documents().getFirst().versionMismatchPossible());
    }

    @Test
    void rejectsStaleCachedGenericModReadmeAndFetchesRelevantWikiPage(@TempDir Path tempDir) {
        String repo = "https://github.com/exampleorg/ExampleMobs";
        ExternalKnowledgeLookupDescriptor desc = modDescriptor("examplemobs", "Example Mobs", List.of(repo));
        RetrievalRequest req = lookup("raven tame", desc, 1);
        String cacheSource = "query:mod:examplemobs";
        String queryKey = SourceDiscoveryOrchestrator.buildQueryCacheKey(req, desc, "examplemobs");
        CachedPage staleReadme = new CachedPage(
                "GitHub (exampleorg/ExampleMobs)",
                repo,
                "Example Mobs",
                "examplemobs",
                "",
                "",
                "Example Mobs adds many creatures across forests, oceans, and deserts.",
                BASE_TIME_MS);

        ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("stale_readme"), CLOCK, 32, 1024 * 1024L);
        cache.putQueryResult(cacheSource, queryKey, "1.0.0", "1.21.1", List.of(staleReadme), 3600L);
        StubFetchClient live = new StubFetchClient(Map.of(
                repo + "/wiki", "<main><a href=\"/exampleorg/ExampleMobs/wiki/Raven\">Raven</a></main>",
                repo + "/wiki/Raven", """
                        <html><head><title>Raven</title></head><body><main><div id="wiki-body">
                        <p>Ravens are clever birds that you can tame by tossing pumpkin seeds near them.</p>
                        </div></main></body></html>
                        """));
        RetrievalResponse res = new SourceDiscoveryOrchestrator(live, cache, CLOCK)
                .retrieve(req, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(RetrievalStatus.OK, res.status());
        assertFalse(res.fromCache());
        assertEquals(repo + "/wiki/Raven", res.documents().getFirst().sourceUrl());
    }

    @Test
    void rawWikiFallbackPreservesVersionedTitleForMismatchDetection() {
        String wiki = "https://github.com/exampleorg/skydrakes/wiki";
        String subpage = wiki + "/1.20.4-Dragon-Breed";
        String rawMd = "https://raw.githubusercontent.com/wiki/exampleorg/skydrakes/1.20.4-Dragon-Breed.md";
        ExternalKnowledgeLookupDescriptor desc = modDescriptor("skydrakes", "SkyDrakes", List.of(wiki));
        StubFetchClient fetch = new StubFetchClient(Map.of(
                wiki, "<main><a href=\"/exampleorg/skydrakes/wiki/1.20.4-Dragon-Breed\">1.20.4 Dragon Breed</a></main>",
                subpage, """
                        <html><head><title>1.20.4 Dragon Breed · exampleorg/skydrakes Wiki · GitHub</title></head>
                        <body><main><div id="wiki-body"><h2>1.20.4 Dragon Breed</h2></div></main></body></html>
                        """,
                rawMd, "## Overview\nFire dragon breeds hatch near magma blocks in warm caverns."));
        var out = new GitHubSourceAdapter(fetch, null, CLOCK)
                .retrieve(wiki, lookup("dragon breed", desc, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, out.documents().size());
        assertTrue(out.documents().getFirst().title().startsWith("1.20.4 Dragon Breed"),
                out.documents().getFirst().title());
        assertTrue(out.documents().getFirst().versionMismatchPossible());

        // Even when the HTML title is the generic fallback, the slug title preserves the version mismatch.
        StubFetchClient genericTitleFetch = new StubFetchClient(Map.of(
                wiki, "<main><a href=\"/exampleorg/skydrakes/wiki/1.20.4-Dragon-Breed\">1.20.4 Dragon Breed</a></main>",
                subpage, "<html><head><title>exampleorg/skydrakes Wiki</title></head><body><main></main></body></html>",
                rawMd, "## Overview\nFire dragon breeds hatch near magma blocks in warm caverns."));
        var genericOut = new GitHubSourceAdapter(genericTitleFetch, null, CLOCK)
                .retrieve(wiki, lookup("dragon breed", desc, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, genericOut.documents().size());
        assertTrue(genericOut.documents().getFirst().versionMismatchPossible());
    }

    @Test
    void hasSubstantiveBodyHandlesCaseExpandingTitleAndModOverviewSkipsDocsListing() {
        assertFalse(PassageSelector.hasSubstantiveBody("\u0130", "\u0130:"));
        assertTrue(PassageSelector.hasSubstantiveBody("\u0130", "\u0130: This tool emits a clear sound."));

        String repo = "https://github.com/exampleorg/ExampleMobs";
        ExternalKnowledgeLookupDescriptor mod = modDescriptor("examplemobs", "Example Mobs", List.of(repo));
        StubFetchClient fetch = new StubFetchClient(Map.of(
                "https://api.github.com/repos/exampleorg/ExampleMobs/readme",
                "# Example Mobs\n\nExample Mobs adds many creatures across forests, oceans, and deserts.\n"));
        var out = new GitHubSourceAdapter(fetch, null, CLOCK)
                .retrieve(repo, lookup("", mod, 1), 1, DEADLINE_MS, CancellationToken.NONE);
        assertEquals(1, out.documents().size());
        assertEquals(List.of("https://api.github.com/repos/exampleorg/ExampleMobs/readme"), fetch.urls);
    }
}
