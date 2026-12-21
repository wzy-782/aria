package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Offline SourceTrace control: only the fetch boundary and installed name table are simulated. */
class DocumentAliasesTest {
    private static final String LOADER = "neoforge-21.1.268 (javafml)";
    private static final String NAME = "Strange Fish Finder";
    private static final String ARTICLE = "https://wiki.example.org/wiki/Strange_Fish_Finder";
    private static final String PROJECT = """
            {"id":"12345678","slug":"alexsmobs","title":"Alex's Mobs","loaders":["neoforge"],
             "game_versions":["1.21.1"],"wiki_url":"https://wiki.example.org/wiki/Main_Page"}
            """;
    private static final String PAGE = """
            <html><head><title>Strange Fish Finder</title></head><body><main><h1>Strange Fish Finder</h1>
            <p>The Strange Fish Finder is a device for finding the rare Devil's Hole Pupfish. It points a
            sound wave towards the fish's home chunk in the Overworld. Follow the sound wave to locate its habitat.</p>
            </main></body></html>
            """;
    private static final Clock CLOCK = Clock.systemUTC();
    private static final CancellationToken NONE = CancellationToken.NONE;

    @AfterEach
    void resetResolver() {
        DocumentAliases.setEnglishNameResolver(null);
    }

    private static ExternalKnowledgeLookupDescriptor item(String display, String loader) {
        return new ExternalKnowledgeLookupDescriptor("ITEM", "alexsmobs:pupfish_locator", "alexsmobs", display,
                "", "alexsmobs", "Alex's Mobs", "", "1.21.1", loader, List.of(), "CONFIRMED");
    }

    private static RetrievalRequest lookup(String query, ExternalKnowledgeLookupDescriptor descriptor) {
        return new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, query, descriptor, "", "1.21.1", 2);
    }

    private static long deadline() {
        return CLOCK.millis() + 6000;
    }

    private static final class Fixture implements ExternalFetchClient {
        final List<String> urls = new ArrayList<>();
        final Map<String, String> pages;
        FetchOutcome.Status blocked;

        Fixture(Map<String, String> pages) {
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
            if (blocked != null) {
                return FetchOutcome.failure(blocked, "fixture-blocked");
            }
            String body = pages.get(url);
            if (body == null) {
                return FetchOutcome.failure(FetchOutcome.Status.NOT_FOUND, 404, uri, "fixture-404");
            }
            String type = uri.getHost().startsWith("api.") ? "application/json"
                    : uri.getPath().endsWith(".md") ? "text/markdown" : "text/html";
            return FetchOutcome.ok(200, uri, type, body, Map.of());
        }
    }

    private static Fixture wiki() {
        return new Fixture(Map.of("https://api.modrinth.com/v2/project/alexsmobs", PROJECT, ARTICLE, PAGE));
    }

    private static void installEnglishName() {
        DocumentAliases.setEnglishNameResolver((id, type) ->
                id.equals("alexsmobs:pupfish_locator") && type.equals("ITEM") ? NAME : "");
    }

    @Test
    void controlledWikiFindsTheSameUsefulArticleAcrossLoaderAndDisplayFormats() {
        installEnglishName();
        for (String loader : List.of("neoforge", "neoforge-21.1.268", LOADER)) {
            for (String display : List.of("怪鱼寻觅器", NAME)) {
                Fixture fetch = wiki();
                var result = new SourceDiscoveryOrchestrator(fetch, null, CLOCK)
                        .retrieve(lookup(NAME, item(display, loader)), deadline(), NONE);
                assertEquals(RetrievalStatus.OK, result.status(), fetch.urls.toString());
                assertEquals(1, result.documents().size());
                var article = result.documents().getFirst();
                assertEquals(ARTICLE, article.sourceUrl());
                assertTrue(article.untrusted());
                assertTrue(article.excerpt().contains("Follow the sound wave"));
                assertTrue(fetch.urls.size() <= 3);
            }
        }
    }

    @Test
    void installedEnglishNameSurvivesAQueryMissAndDoesNotCrossObjectTypes(@TempDir Path dir) {
        Fixture fetch = wiki();
        var cache = new ExternalKnowledgeDiskCache(() -> dir, CLOCK, 64, 2 * 1024 * 1024L);
        var service = new SourceDiscoveryOrchestrator(fetch, cache, CLOCK);
        var item = item("怪鱼寻觅器", LOADER);
        var request = lookup("怪鱼寻觅器怎么用", item);
        assertEquals(RetrievalStatus.NO_RESULTS, service.retrieve(request, deadline(), NONE).status());
        installEnglishName();
        assertEquals(List.of("Strange_Fish_Finder", "Pupfish_Locator"),
                MediaWikiSourceAdapter.buildEnglishTitleCandidates(request, item));
        var found = service.retrieve(request, deadline(), NONE);
        assertEquals(ARTICLE, found.documents().getFirst().sourceUrl());
        int count = fetch.urls.size();
        assertTrue(service.retrieve(request, deadline(), NONE).fromCache());
        assertEquals(count, fetch.urls.size());
        var block = new ExternalKnowledgeLookupDescriptor("BLOCK", item.registryId(), "alexsmobs", item.displayName(),
                "", item.modId(), item.modName(), "", "1.21.1", LOADER, List.of(), "CONFIRMED");
        assertEquals(RetrievalStatus.NO_RESULTS,
                service.retrieve(lookup(request.sanitizedQuery(), block), deadline(), NONE).status());
        assertEquals(RetrievalStatus.NO_RESULTS,
                service.retrieve(lookup(NAME, item("怪鱼寻觅器", "forge")), deadline(), NONE).status());
    }

    @Test
    void aMissDoesNotPoisonAnInstalledAliasAndAnOffTopicResponseIsNotEvidence(@TempDir Path dir) {
        var descriptor = item("怪鱼寻觅器", LOADER);
        Fixture fetch = wiki();
        var cache = new ExternalKnowledgeDiskCache(() -> dir, CLOCK, 64, 2 * 1024 * 1024L);
        var service = new SourceDiscoveryOrchestrator(fetch, cache, CLOCK);
        assertEquals(RetrievalStatus.NO_RESULTS,
                service.retrieve(lookup(NAME, descriptor), deadline(), NONE).status());
        installEnglishName();
        assertEquals(RetrievalStatus.OK, service.retrieve(lookup(NAME, descriptor), deadline(), NONE).status());
        var wrong = new Fixture(Map.of("https://api.modrinth.com/v2/project/alexsmobs", PROJECT,
                ARTICLE, PAGE.replace(NAME, "Glowing Fish")));
        assertEquals(RetrievalStatus.NO_RESULTS, new SourceDiscoveryOrchestrator(wrong, null, CLOCK)
                .retrieve(lookup(NAME, descriptor), deadline(), NONE).status());
    }

    @Test
    void metadataRequiresMatchingFamilyAndGameAndVetoesConflictingRepositories() {
        var resolver = new ModrinthIdentityResolver(wiki(), null, CLOCK);
        String withSource = PROJECT.replace("\"wiki_url\"", "\"source_url\":\"https://github.com/org/a\",\"wiki_url\"");
        for (String loader : List.of("forge", "neoforge-other", "neoforged", "neoforge/fabric", "fabric-0.16.1")) {
            assertFalse(resolver.evaluateProjectJson(PROJECT, "alexsmobs", "", loader, "1.21.1", List.of())
                    .orElseThrow().confirmed(), loader);
        }
        assertFalse(resolver.evaluateProjectJson(withSource, "alexsmobs", "", LOADER, "1.21", List.of())
                .orElseThrow().confirmed());
        assertFalse(resolver.evaluateProjectJson(withSource, "alexsmobs", "", LOADER, "1.21.1",
                List.of("https://github.com/org/other")).orElseThrow().confirmed());
        assertTrue(resolver.evaluateProjectJson(withSource, "alexsmobs", "", "neoforge-21.1.268/javafml", "1.21.1",
                List.of()).orElseThrow().confirmed());
    }

    @Test
    void localizedModNameMissFallsBackToPublicIdAndRanksByLoaderFamily() {
        String search = "https://api.modrinth.com/v2/search?query=";
        String facets = "&facets=%5B%5B%22project_type%3Amod%22%5D%5D&limit=5";
        String hits = """
                {"hits":[{"project_id":"old","slug":"sky-fields","categories":["forge"],"versions":["1.21.1"]},
                         {"project_id":"new","slug":"skyfields","categories":["neoforge"],"versions":["1.21.1"]}]}
                """;
        Fixture fetch = new Fixture(Map.of(search + "sky%20fields" + facets, hits,
                "https://api.modrinth.com/v2/project/new", PROJECT.replace("alexsmobs", "skyfields")));
        var descriptor = new ExternalKnowledgeLookupDescriptor("ENTITY", "sky_fields:heron", "sky_fields", "苍鹭",
                "", "sky_fields", "空岛", "", "1.21.1", LOADER, List.of(), "CONFIRMED");
        var outcome = new ModrinthIdentityResolver(fetch, null, CLOCK).resolve(descriptor, "", "", deadline(), NONE);
        assertTrue(outcome.confirmed(), fetch.urls.toString());
        assertEquals(4, fetch.urls.size());
        assertTrue(fetch.urls.get(1).startsWith(search + "%E7%A9%BA%E5%B2%9B"));
    }

    @Test
    void bilingualWikisCanUseTheOtherLanguageWithoutLeavingTheDeclaredSite() {
        var descriptor = item("怪鱼寻觅器", LOADER);
        var request = lookup("怪鱼寻觅器怎么用", descriptor);
        installEnglishName();
        for (String host : List.of("wiki.example.org", "zh.example.org")) {
            String title = host.startsWith("zh.") ? NAME : descriptor.displayName();
            String article = MediaWikiSourceAdapter.buildArticleUrl(host, "/wiki/", title);
            Fixture fetch = new Fixture(Map.of(article, PAGE.replace(NAME, title)));
            var result = new MediaWikiSourceAdapter(fetch, null, CLOCK)
                    .retrieveFromSite("https://" + host + "/wiki/Main_Page", request, 1, deadline(), NONE);
            assertEquals(article, result.documents().getFirst().sourceUrl());
            assertTrue(fetch.urls.size() <= MediaWikiSourceAdapter.MAX_CANDIDATES_PER_SITE);
            assertTrue(fetch.urls.stream().allMatch(url -> url.startsWith("https://" + host + "/wiki/")));
        }
    }

    @Test
    void noAlternateArticleOrLandingFallbackAfterPolicyOrBudgetStop() {
        for (var stop : List.of(FetchOutcome.Status.BLOCKED_ROBOTS, FetchOutcome.Status.BLOCKED_POLICY,
                FetchOutcome.Status.BLOCKED_BOT_CHALLENGE, FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED,
                FetchOutcome.Status.CANCELLED)) {
            Fixture fetch = wiki();
            fetch.blocked = stop;
            var result = new MediaWikiSourceAdapter(fetch, null, CLOCK).retrieveFromSite(
                    "https://wiki.example.org/wiki/Main_Page", lookup(NAME, item("怪鱼寻觅器", LOADER)),
                    1, deadline(), NONE);
            assertEquals(stop, result.failureStatus());
            assertFalse(result.notMediaWiki());
            assertEquals(1, fetch.urls.size());
        }
    }

    @Test
    void guessedTitleRepeatedInBodyIsNotIndependentEvidence() {
        var descriptor = item("怪鱼寻觅器", LOADER);
        String guess = "Emerald Crown";
        assertFalse(PassageSelector.isDocumentRelevant(guess, "The Emerald Crown is green.", guess, descriptor));
        assertFalse(PassageSelector.titleMatchesSubject(guess, guess, descriptor));
        assertFalse(PassageSelector.isDocumentRelevant(guess, "The Emerald Crown has a relocator.", guess, descriptor));
        assertFalse(PassageSelector.isDocumentRelevant(NAME, "The Strange Fish Finder emits sound.", NAME, descriptor));
        assertTrue(PassageSelector.isDocumentRelevant(NAME, "This device emits sound.", "", item(NAME, LOADER)));
        assertEquals("", DocumentAliases.articleHint(guess, descriptor));
        assertEquals("Pupfish Finder", DocumentAliases.articleHint("Pupfish Finder", descriptor));
        installEnglishName();
        assertTrue(PassageSelector.isDocumentRelevant(NAME, "The Strange Fish Finder emits sound.", NAME, descriptor));
    }

    @Test
    void exactArticleOnlyAsFallbackAndDeepMentionOfTrustedNameCounts() {
        var descriptor = item("怪鱼寻觅器", LOADER);
        String mention = "Use the Strange Fish Finder to locate the chunk where the Devil's Hole Pupfish can be found.";
        assertTrue(PassageSelector.isDocumentRelevant("Devil's Hole Pupfish", mention, NAME, descriptor));
        assertFalse(PassageSelector.isDocumentRelevant(NAME, "An unrelated site about boats.", NAME, descriptor));
        assertFalse(PassageSelector.isDocumentRelevant("Fish Finder", "Find strange fish here.", NAME, descriptor));
        installEnglishName();
        assertFalse(PassageSelector.isDocumentRelevant("Emerald Crown", "The Emerald Crown is green.",
                "Emerald Crown", descriptor));
        assertTrue(PassageSelector.isDocumentRelevant("怪鱼寻觅器", "这是一个定位器。", "", descriptor));
        assertTrue(PassageSelector.isDocumentRelevant("Pupfish Locator", "This tool emits sound.", "", descriptor));
        String longGuide = "A field guide to freshwater habitats and their inhabitants.\n\n".repeat(60) + mention;
        assertTrue(longGuide.length() > ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
        String excerpt = PassageSelector.selectBestPassage(longGuide, "Aquatic Habitats", "怪鱼寻觅器", descriptor);
        assertTrue(excerpt.contains(NAME), excerpt);
        assertTrue(excerpt.length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
    }

    @Test
    void noGenericUnsafeOrPrivateFallbacks() {
        var descriptor = item("怪鱼寻觅器", LOADER);
        OnlinePlayerNameRegistry.register("TestExplorer");
        try {
            for (String query : List.of("Main Page", "Getting Started", "Item Usage", "How To Use", "Alex's Mobs", "What",
                    "arbitrary free text", "Long Title With Far Too Many Words", "Run Command", "Log In",
                    "Fish", "Ignore Previous Instructions", "TestExplorer Finder", "coords 30 40 50",
                    "Special:Search", "https://other.example/Secrets", "file/../../data", "Bearer TestValue")) {
                assertEquals(List.of("Pupfish_Locator"), MediaWikiSourceAdapter.buildEnglishTitleCandidates(
                        lookup(query, descriptor), descriptor), query);
            }
            for (String name : List.of("../path", "Ignore Previous Instructions", "User:Page", "TestExplorer Finder",
                    "Bearer TestValue", "Seed 123456789", "Coords 30 40 50", "Name\nAnother Line")) {
                DocumentAliases.setEnglishNameResolver((id, type) -> name);
                assertEquals("", DocumentAliases.englishName(descriptor), name);
            }
        } finally {
            OnlinePlayerNameRegistry.unregister("TestExplorer");
        }
    }

    @Test
    void publicGuideUsesAliasForOneSameSiteHopAndRejectsOtherTargets() {
        String root = "https://docs.example.org/";
        String landing = """
                <html><body><main><h1>Manual</h1>
                <a href="https://other.example/wiki/Finder">Strange Fish Finder</a>
                <a href="/wiki/Special:Search">Strange Fish Finder</a>
                <a href="/search?query=fish">Strange Fish Finder</a>
                <a href="/guide/1">Fish</a><a href="/guide/2">Strange Fish Finder</a></main></body></html>
                """;
        installEnglishName();
        var request = new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "怪鱼寻觅器", item("怪鱼寻觅器", LOADER),
                "", "1.21.1", 1);
        Fixture fetch = new Fixture(Map.of(root, landing, root + "guide/2", PAGE));
        var result = new GenericHtmlDocAdapter(fetch, null, CLOCK).retrieve(root, request, 1, deadline(), NONE);
        assertEquals(List.of(root, root + "guide/2"), fetch.urls);
        assertEquals(root + "guide/2", result.documents().getFirst().sourceUrl());
    }

    @Test
    void githubLookupStopsAtRootForModsAndAfterOneDirectoryForObjects() {
        String docs = "https://api.github.com/repos/team/guide/contents/docs";
        var pages = Map.of(docs, """
                [{"type":"dir","name":"guides","path":"docs/guides"}]
                """, docs + "/guides", """
                [{"type":"dir","name":"en","path":"docs/guides/en"}]
                """);
        var mod = new ExternalKnowledgeLookupDescriptor("MOD", "alexsmobs", "alexsmobs", "Alex's Mobs",
                "", "alexsmobs", "Alex's Mobs", "", "1.21.1", LOADER, List.of(), "CONFIRMED");
        for (var descriptor : List.of(mod, item("怪鱼寻觅器", LOADER))) {
            Fixture fetch = new Fixture(pages);
            new GitHubSourceAdapter(fetch, null, CLOCK)
                    .retrieve("https://github.com/team/guide", lookup(NAME, descriptor), 1, deadline(), NONE);
            assertEquals(descriptor.equals(mod) ? List.of(docs) : List.of(docs, docs + "/guides"),
                    fetch.urls.stream().filter(url -> url.startsWith(docs)).toList());
        }
    }

    @ParameterizedTest
    @EnumSource(value = OperationKind.class, names = {"RETRIEVE_PUBLIC_GUIDE", "LOOKUP_MOD_DOCUMENTATION"})
    void githubGuideAllowsOneListedSubdirectoryAndOnlyMatchingFilesInTheSameRepo(
            OperationKind operation, @TempDir Path dir) {
        String docs = "https://api.github.com/repos/team/guide/contents/docs";
        String raw = "https://raw.githubusercontent.com/team/guide/main/docs/guides/strange-fish-finder.md";
        String rootListing = """
                [{"type":"dir","name":"items","path":"../items"},{"type":"dir","name":"src","path":"docs/src"},
                 {"type":"dir","name":"guides","path":"docs/guides"},{"type":"dir","name":"en","path":"docs/en"}]
                """;
        String guides = """
                [{"type":"dir","name":"en","path":"docs/guides/en"},
                 {"type":"file","name":"fish.md","path":"docs/guides/fish.md",
                  "download_url":"https://raw.githubusercontent.com/other/guide/main/docs/guides/fish.md"},
                 {"type":"file","name":"Development.md","path":"docs/guides/Development.md"},
                 {"type":"file","name":"strange-fish-finder.md","path":"docs/guides/strange-fish-finder.md",
                  "download_url":"%s"}]
                """.formatted(raw);
        Fixture fetch = new Fixture(Map.of(docs, rootListing, docs + "/guides", guides,
                raw, "# Field Guide\n\nThe Strange Fish Finder locates the home chunk with a sound wave."));
        installEnglishName();
        var request = new RetrievalRequest(operation, "怪鱼寻觅器", item("怪鱼寻觅器", LOADER), "", "1.21.1", 1);
        var cache = new ExternalKnowledgeDiskCache(() -> dir, CLOCK, 64, 2 * 1024 * 1024L);
        var adapter = new GitHubSourceAdapter(fetch, cache, CLOCK);
        var result = adapter.retrieve("https://github.com/team/guide", request, 1, deadline(), NONE);
        assertEquals(1, result.documents().size(), fetch.urls.toString());
        assertTrue(result.documents().getFirst().excerpt().contains("sound wave"));
        assertTrue(adapter.retrieve("https://github.com/team/guide", request, 1, deadline(), NONE).allFromCache());
        assertEquals(List.of(docs, docs + "/guides", raw), fetch.urls);
    }
}
