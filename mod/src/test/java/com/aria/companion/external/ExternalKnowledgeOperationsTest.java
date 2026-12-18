package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.ExternalCacheStore.CachedPage;
import com.aria.companion.external.LoopbackStubHttpTransport.ManualCancellationToken;
import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests all 3 retrieval operations ({@link OperationKind#LOOKUP_MOD_DOCUMENTATION},
 * {@link OperationKind#SEARCH_GAMEPLAY_KNOWLEDGE}, {@link OperationKind#RETRIEVE_PUBLIC_GUIDE}),
 * direct-article MediaWiki routing (B2), strict relevance gate &amp; first-paragraph rule (B3),
 * unbiased {@link PassageSelector} (B4), whole-word link filtering (B5), GitHub caching/encoding
 * (B6), strict Modrinth confirmation (B7), safe version mismatch (B8), cached links/no-canonical-
 * poisoning/partial-no-cache/C7 TTL capping (C1/C3/C4/C7), D4 declared-URL pre-filtering, and P3
 * {@code fromCache}/{@code docId}/{@code title}/ref hygiene.
 */
class ExternalKnowledgeOperationsTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L;
    private static final String MODRINTH_BODY_SENTINEL = "MODRINTH_BODY_SENTINEL_DO_NOT_EVER_RETURN_88421";
    private static final String MODRINTH_DESC_SENTINEL = "MODRINTH_DESC_SENTINEL_DO_NOT_EVER_RETURN_99104";

    @Test
    void lookupModDocumentationResolvesUnseenModViaModrinthAndGitHubAndNeverLeaksModrinthBody(
            @TempDir Path tempDir) throws Exception {
        String longReadme = buildMultiSectionMarkdown(
                "ChronoWeave",
                "Minecraft 1.21.1",
                "Mod Version: 2.4.0",
                "Temporal Loom",
                "Place a Temporal Loom adjacent to a Chronon Capacitor on its bottom side to supply FE power. "
                        + "Insert Chrono Thread into the top input slot and configure auto-eject on the right side GUI tab.");
        String docsFileMd = "# Temporal Loom Guide\n\n"
                + "Built for Minecraft 1.21.1. Mod Version: 2.4.0.\n\n"
                + "## Power & Side Config\n\n"
                + "The Temporal Loom accepts FE through its bottom face and weaves Temporal Silk from Chrono Thread. "
                + "Right-click with a Chrono Wrench to rotate input and output sides.\n";

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/chronoweave".equals(req.path())) {
                String json = """
                        {
                          "id": "CW998877",
                          "slug": "chronoweave",
                          "title": "ChronoWeave",
                          "description": "%s",
                          "body": "%s",
                          "loaders": ["neoforge"],
                          "game_versions": ["1.21.1"],
                          "source_url": "https://github.com/chronodev/ChronoWeave",
                          "wiki_url": "",
                          "issues_url": "https://github.com/chronodev/ChronoWeave/issues"
                        }
                        """.formatted(MODRINTH_DESC_SENTINEL, MODRINTH_BODY_SENTINEL);
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                return;
            }
            if ("api.github.com".equals(req.host()) && "/repos/chronodev/ChronoWeave/contents/docs".equals(req.path())) {
                String listJson = """
                        [
                          {
                            "name": "changelog.md",
                            "path": "docs/changelog.md",
                            "type": "file",
                            "download_url": "https://raw.githubusercontent.com/chronodev/ChronoWeave/main/docs/changelog.md",
                            "html_url": "https://github.com/chronodev/ChronoWeave/blob/main/docs/changelog.md"
                          },
                          {
                            "name": "temporal_loom.md",
                            "path": "docs/temporal_loom.md",
                            "type": "file",
                            "download_url": "https://raw.githubusercontent.com/chronodev/ChronoWeave/main/docs/temporal_loom.md",
                            "html_url": "https://github.com/chronodev/ChronoWeave/blob/main/docs/temporal_loom.md"
                          }
                        ]
                        """;
                LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github+json; charset=utf-8", listJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/chronodev/ChronoWeave/main/docs/temporal_loom.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain; charset=utf-8", docsFileMd);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/chronodev/ChronoWeave/main/docs/changelog.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain; charset=utf-8", "# Changelog\n\nMinor fixes.\n");
                return;
            }
            if ("api.github.com".equals(req.host()) && "/repos/chronodev/ChronoWeave/readme".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github.raw+json; charset=utf-8", longReadme);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"error\":\"not_found\"}");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            Path cacheDir = tempDir.resolve("cache");
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(() -> cacheDir, clock, 64, 2 * 1024 * 1024L);
            ExternalKnowledgeSettings settings = enabledSettings(tempDir);

            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    settings, stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor descriptor = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK",
                    "chronoweave:temporal_loom",
                    "chronoweave",
                    "Temporal Loom",
                    "block.chronoweave.temporal_loom",
                    "chronoweave",
                    "ChronoWeave",
                    "2.4.0",
                    "1.21.1",
                    "neoforge",
                    List.of(),
                    "CONFIRMED");
            RetrievalRequest request = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION,
                    "temporal loom power side config",
                    descriptor,
                    "2.4.0",
                    "1.21.1",
                    2);

            RetrievalResponse response = service.retrieve(request, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, response.status());
            assertFalse(response.fromCache());
            assertEquals(1, response.documents().size(), "Dedicated docs page must not be paired with README landing page");

            for (ExternalDocumentEvidence doc : response.documents()) {
                assertTrue(doc.untrusted(), "External document MUST always have untrusted=true");
                assertTrue(doc.docId().startsWith("ext-doc-"), "P3 unified docId prefix: " + doc.docId());
                assertTrue(doc.excerpt().length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
                assertFalse(doc.excerpt().contains(MODRINTH_BODY_SENTINEL), "Modrinth body MUST NEVER leak");
                assertFalse(doc.excerpt().contains(MODRINTH_DESC_SENTINEL), "Modrinth description MUST NEVER leak");
                assertFalse(doc.title().contains(MODRINTH_BODY_SENTINEL));
                assertFalse(doc.sourceUrl().contains("modrinth.com"));
            }

            ExternalDocumentEvidence primary = response.documents().get(0);
            assertTrue(primary.sourceUrl().contains("docs/temporal_loom.md"));
            assertTrue(primary.excerpt().contains("Temporal Loom") || primary.excerpt().contains("FE"),
                    "Expected relevant Temporal Loom excerpt, got: " + primary.excerpt());
            assertEquals("1.21.1", primary.minecraftVersion());
            assertEquals("2.4.0", primary.modVersion());
            assertFalse(primary.versionMismatchPossible());

            // Unrelated changelog.md must NEVER be fetched (B6)
            assertEquals(0, stub.countForPath("raw.githubusercontent.com", "/chronodev/ChronoWeave/main/docs/changelog.md"));

            // Verify zero Modrinth body/description sentinel written to disk cache either!
            try (Stream<Path> files = Files.list(cacheDir)) {
                for (Path file : files.toList()) {
                    if (Files.isRegularFile(file)) {
                        String content = Files.readString(file, StandardCharsets.UTF_8);
                        assertFalse(content.contains(MODRINTH_BODY_SENTINEL), "Modrinth body must not be cached on disk");
                        assertFalse(content.contains(MODRINTH_DESC_SENTINEL), "Modrinth description must not be cached on disk");
                    }
                }
            }

            // Fixed API hosts MUST NEVER fetch /robots.txt
            assertEquals(0, stub.countForPath("api.modrinth.com", "/robots.txt"));
            assertEquals(0, stub.countForPath("api.github.com", "/robots.txt"));
            assertEquals(0, stub.countForPath("raw.githubusercontent.com", "/robots.txt"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void searchGameplayKnowledgeUsesDirectArticlePagesOnlyNeverApiPhpForVanillaAndModWikis(
            @TempDir Path tempDir) throws Exception {
        String enComparatorHtml = """
                <html><head><title>Redstone Comparator - Minecraft Wiki</title></head><body><main>
                <h1>Redstone Comparator</h1>
                <p>A redstone comparator is a block that maintains, compares, or subtracts signal strength.</p>
                <h2>Usage</h2>
                <p>Right-clicking a redstone comparator places it in subtraction mode, outputting max(rear - max(left, right), 0).</p>
                <h2>History</h2><p>Added in Java Edition 1.5.</p>
                </main></body></html>
                """;
        String enVillagerHtml = """
                <html><head><title>Villager - Minecraft Wiki</title></head><body><main>
                <h1>Villager</h1>
                <p>Villagers are passive mobs that inhabit villages, work at job site blocks, trade emeralds, and breed.</p>
                <h2>Breeding</h2>
                <p>Villagers breed willingly when there are unclaimed beds and enough bread, carrots, potatoes, or beetroots.</p>
                <h2>Trading</h2>
                <p>Villagers offer profession-based trading deals for emeralds and gear.</p>
                </main></body></html>
                """;
        String zhComparatorHtml = """
                <html><head><title>红石比较器 - Minecraft Wiki</title></head><body><main>
                <h1>红石比较器</h1>
                <p>红石比较器是一种用于红石电路的方块。</p>
                <h2>用法</h2>
                <p>右击红石比较器点亮前端火把进入减法模式：输出信号强度等于后端输入减去左右两侧最大输入值。</p>
                </main></body></html>
                """;
        String zhVillagerHtml = """
                <html><head><title>村民 - Minecraft Wiki</title></head><body><main>
                <h1>村民</h1>
                <p>村民是居住在村庄中的被动型生物，可进行交易和繁殖。</p>
                <h2>繁殖</h2>
                <p>只要村庄有空余床位且村民拥有足够食物，村民就会开始繁殖出幼年村民。</p>
                </main></body></html>
                """;
        String modWikiHtml = """
                <html><head><title>Stellar Condenser - StarForge Wiki</title></head><body><main>
                <h1>Stellar Condenser</h1>
                <p>The Stellar Condenser harvests ambient starlight at night.</p>
                <h2>Mechanics</h2>
                <p>Build a 3x3 Obsidian Prism ring around the Stellar Condenser with unobstructed sky access.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(
                        ex, 200, "text/plain", "User-agent: *\nDisallow: /*api.php\nAllow: /w/\nAllow: /wiki/\n");
                return;
            }
            if ("minecraft.wiki".equals(req.host())) {
                switch (req.path()) {
                    case "/w/Redstone_Comparator", "/w/Comparator" ->
                            LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", enComparatorHtml);
                    case "/w/Villager" ->
                            LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", enVillagerHtml);
                    default -> LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
                }
                return;
            }
            if ("zh.minecraft.wiki".equals(req.host())) {
                switch (req.path()) {
                    case "/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8" ->
                            LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", zhComparatorHtml);
                    case "/w/%E6%9D%91%E6%B0%91" ->
                            LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", zhVillagerHtml);
                    default -> LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
                }
                return;
            }
            if ("wiki.starforge.example".equals(req.host()) && "/wiki/Stellar_Condenser".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", modWikiHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("b2_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. Vanilla EN bare title -> /w/Redstone_Comparator (0 hits to /api.php)
            RetrievalResponse enRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "redstone comparator", null, "", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, enRes.status());
            assertEquals("https://minecraft.wiki/w/Redstone_Comparator", enRes.documents().get(0).sourceUrl());
            assertTrue(enRes.documents().get(0).excerpt().startsWith("A redstone comparator is a block"),
                    "Bare subject query must start with first paragraph: " + enRes.documents().get(0).excerpt());
            assertEquals("", enRes.documents().get(0).minecraftVersion());

            // 2. Vanilla EN question-word query: "how do I breed villagers" -> /w/Villager (<= 3 candidates)
            RetrievalResponse breedRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "how do I breed villagers", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, breedRes.status());
            assertEquals("https://minecraft.wiki/w/Villager", breedRes.documents().get(0).sourceUrl());
            assertTrue(breedRes.documents().get(0).excerpt().contains("breed"), breedRes.documents().get(0).excerpt());

            // 3. Vanilla EN multi-word query: "villager trading" -> /w/Villager
            RetrievalResponse tradeRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "villager trading", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, tradeRes.status());
            assertEquals("https://minecraft.wiki/w/Villager", tradeRes.documents().get(0).sourceUrl());
            assertTrue(tradeRes.documents().get(0).excerpt().contains("trading"), tradeRes.documents().get(0).excerpt());

            // 4. Vanilla ZH bare title: "红石比较器" -> zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8
            RetrievalResponse zhRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "红石比较器", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, zhRes.status());
            assertEquals("https://zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8",
                    zhRes.documents().get(0).sourceUrl());

            // 5. Vanilla ZH question split: "村民怎么繁殖" -> zh.minecraft.wiki/w/%E6%9D%91%E6%B0%91
            RetrievalResponse zhBreedRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "村民怎么繁殖", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, zhBreedRes.status());
            assertEquals("https://zh.minecraft.wiki/w/%E6%9D%91%E6%B0%91", zhBreedRes.documents().get(0).sourceUrl());
            assertTrue(zhBreedRes.documents().get(0).excerpt().contains("繁殖"));

            // 6. Vanilla ZH miss -> clean fallback to EN minecraft.wiki/w/Comparator
            ExternalKnowledgeLookupDescriptor comparatorDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "比较器", "", "minecraft", "Minecraft",
                    "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalResponse zhFallbackRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "比较器怎么用", comparatorDesc, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, zhFallbackRes.status());
            assertEquals("https://minecraft.wiki/w/Comparator", zhFallbackRes.documents().get(0).sourceUrl());

            // 7. Modded MediaWiki using site's OWN /wiki/ prefix from /wiki/Main_Page -> /wiki/Stellar_Condenser!
            ExternalKnowledgeLookupDescriptor starforgeDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "starforge:stellar_condenser", "starforge", "Stellar Condenser", "",
                    "starforge", "StarForge", "1.3.0", "1.21.1", "neoforge",
                    List.of("https://wiki.starforge.example/wiki/Main_Page"), "CONFIRMED");
            RetrievalResponse modRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "stellar condenser obsidian prism", starforgeDesc, "1.3.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, modRes.status());
            assertEquals("https://wiki.starforge.example/wiki/Stellar_Condenser", modRes.documents().get(0).sourceUrl());
            assertTrue(modRes.documents().get(0).excerpt().contains("Obsidian Prism"));

            // B2 invariant: ZERO api.php calls anywhere!
            assertEquals(0, stub.countForPath("minecraft.wiki", "/api.php"));
            assertEquals(0, stub.countForPath("zh.minecraft.wiki", "/api.php"));
            assertEquals(0, stub.countForPath("wiki.starforge.example", "/w/api.php"));
            assertEquals(0, stub.countForPath("wiki.starforge.example", "/api.php"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void strictRelevanceGateDropsOffTopicPagesEnforcesFirstParagraphRuleAndUnbiasedPassageSelector(
            @TempDir Path tempDir) throws Exception {
        String offTopicWikiHtml = """
                <html><head><title>StarForge Wiki</title></head><body><main>
                <h1>Welcome to StarForge</h1>
                <p>StarForge is a general space exploration mod adding asteroids and telescopes.</p>
                </main></body></html>
                """;
        String digitalMinerHtml = """
                <html><head><title>Digital Miner - Official Wiki</title></head><body><main>
                <h1>Digital Miner</h1>
                <p>The Digital Miner is an automated mining machine that filters and extracts specific blocks in a configurable radius.</p>
                <h2>Upgrades</h2>
                <p>The Digital Miner accepts speed and efficiency upgrades. Many players install eight upgrades inside the Digital Miner for faster Digital Miner operation.</p>
                <h2>Configuration</h2>
                <p>Open the Digital Miner filter panel to add tag filters to the Digital Miner.</p>
                </main></body></html>
                """;
        String landingAndDedicatedLanding = """
                <html><head><title>BotanyMod Docs</title></head><body><main>
                <h1>BotanyMod Documentation</h1>
                <p>BotanyMod includes Sunpetal Clover and other rare flora.</p>
                <a href="/flora/sunpetal_clover.html">Sunpetal Clover Guide</a>
                </main></body></html>
                """;
        String dedicatedSunpetal = """
                <html><head><title>Sunpetal Clover</title></head><body><main>
                <h1>Sunpetal Clover</h1>
                <p>Sunpetal Clover is a glowing wildflower found in sunlit meadows that yields golden nectar at dawn.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("docs.offtopic.example".equals(req.host()) && "/".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", offTopicWikiHtml);
                return;
            }
            if ("wiki.miner.example".equals(req.host()) && "/wiki/Digital_Miner".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", digitalMinerHtml);
                return;
            }
            if ("docs.botany.example".equals(req.host())) {
                if ("/".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", landingAndDedicatedLanding);
                    return;
                }
                if ("/flora/sunpetal_clover.html".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", dedicatedSunpetal);
                    return;
                }
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("b3_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. B3 off-topic doc MUST be dropped -> NO_RESULTS with exact detail "no_relevant_document", negative-cached 15m!
            ExternalKnowledgeLookupDescriptor offDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "starforge:plasma_kiln", "starforge", "Plasma Kiln", "",
                    "starforge", "StarForge", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://docs.offtopic.example/"), "CONFIRMED");
            RetrievalRequest offReq = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "plasma kiln", offDesc, "1.0.0", "1.21.1", 2);

            RetrievalResponse offRes1 = service.retrieve(offReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, offRes1.status());
            assertEquals("no_relevant_document", offRes1.detailMessage());
            assertFalse(offRes1.fromCache());
            int callsAfterFirst = stub.requestCount();

            RetrievalResponse offRes2 = service.retrieve(offReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, offRes2.status());
            assertEquals("no_relevant_document", offRes2.detailMessage());
            assertTrue(offRes2.fromCache(), "no_relevant_document must be negative-cached for 15m");
            assertEquals(callsAfterFirst, stub.requestCount());

            // 2. B3 first-paragraph rule: Digital Miner queried with "这是什么？" (no extra content words)
            //    MUST start with the article's first paragraph even though later sections repeat "Digital Miner"!
            ExternalKnowledgeLookupDescriptor minerDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minermod:digital_miner", "minermod", "Digital Miner", "",
                    "minermod", "MinerMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://wiki.miner.example/wiki/Main_Page"), "CONFIRMED");
            RetrievalResponse minerRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "这是什么？", minerDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, minerRes.status());
            assertTrue(minerRes.documents().get(0).excerpt().startsWith("The Digital Miner is an automated mining machine"),
                    "Expected first paragraph for '这是什么？', got: " + minerRes.documents().get(0).excerpt());

            // 3. B3 landing/index page MUST NEVER be returned alongside a dedicated page (even with maxDocuments=2!)
            ExternalKnowledgeLookupDescriptor botanyDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "botanymod:sunpetal_clover", "botanymod", "Sunpetal Clover", "",
                    "botanymod", "BotanyMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://docs.botany.example/"), "CONFIRMED");
            RetrievalResponse botanyRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "sunpetal clover", botanyDesc, "1.0.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, botanyRes.status());
            assertEquals(1, botanyRes.documents().size(), "Landing page '/' must NOT be returned alongside dedicated page");
            assertEquals("https://docs.botany.example/flora/sunpetal_clover.html", botanyRes.documents().get(0).sourceUrl());
            assertTrue(botanyRes.documents().get(0).excerpt().startsWith("Sunpetal Clover is a glowing wildflower"));

            // 4. B4 unbiased PassageSelector: no tech/energy keyword bias against farming/magic sections
            String farmingDoc = "## Technical Notes\n"
                    + "Legacy power energy FE RF EU AE SU stress slot input output side config eject cable pipe channel upgrade.\n\n"
                    + "## Blooming Cycle\n"
                    + "Sunpetal Clover blooms in sunlit meadows and drops golden nectar petals when sheared at dawn.\n";
            String picked = PassageSelector.selectBestPassage(
                    farmingDoc, "Sunpetal Clover", "sunpetal clover petals dawn", botanyDesc);
            assertTrue(picked.contains("golden nectar petals"), "PassageSelector must not bias toward tech keywords: " + picked);
            assertFalse(picked.contains("Legacy power energy"), "Must not pick keyword-stuffed tech distractor: " + picked);
        }
    }

    @Test
    void wholeWordLinkFilteringRejectsSubstringsQueryStringsAndNonArticleNamespaces(@TempDir Path tempDir)
            throws Exception {
        String landingHtml = """
                <html><head><title>MoonCraft Docs</title></head><body><main>
                <h1>MoonCraft Index</h1>
                <p>Directory of MoonCraft blocks.</p>
                <a href="/docs/unrelated_page.html">Documentation Home</a>
                <a href="/wiki/Moonstone_Altar?action=history">Moonstone Altar History</a>
                <a href="/wiki/Talk:Moonstone_Altar">Talk:Moonstone Altar</a>
                <a href="/wiki/Special:Search">Special Search Moonstone</a>
                <a href="/wiki/Category:Moonstone_Altar">Category Moonstone Altar</a>
                <a href="/guides/moonstone_altar.html">Moonstone Altar Guide</a>
                </main></body></html>
                """;
        String altarHtml = """
                <html><head><title>Moonstone Altar</title></head><body><main>
                <h1>Moonstone Altar</h1>
                <p>Place a Moonstone Altar under the night sky to attune lunar crystals.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("docs.mooncraft.example".equals(req.host())) {
                if ("/".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", landingHtml);
                    return;
                }
                if ("/guides/moonstone_altar.html".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", altarHtml);
                    return;
                }
            }
            LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8",
                    "<html><body><p>FORBIDDEN_LINK_FOLLOWED</p></body></html>");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "mooncraft:moonstone_altar", "mooncraft", "Moonstone Altar", "",
                    "mooncraft", "MoonCraft", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://docs.mooncraft.example/"), "CONFIRMED");
            RetrievalResponse res = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "how do I use moonstone altar", desc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);

            assertEquals(RetrievalStatus.OK, res.status());
            assertEquals("https://docs.mooncraft.example/guides/moonstone_altar.html", res.documents().get(0).sourceUrl());
            assertEquals(0, stub.countForPath("docs.mooncraft.example", "/docs/unrelated_page.html"),
                    "'do' must NEVER substring-match '/docs/'");
            assertEquals(0, stub.countForPath("docs.mooncraft.example", "/wiki/Moonstone_Altar"),
                    "Links with ?action=history must NEVER be followed");
            assertEquals(0, stub.countForPath("docs.mooncraft.example", "/wiki/Talk:Moonstone_Altar"));
            assertEquals(0, stub.countForPath("docs.mooncraft.example", "/wiki/Special:Search"));
            assertEquals(0, stub.countForPath("docs.mooncraft.example", "/wiki/Category:Moonstone_Altar"));
        }
    }

    @Test
    void githubAdapterCachesDocsListingAnd404SkipsUnrelatedEncodesSpacesServesCachedReadmeAndSupportsRef(
            @TempDir Path tempDir) throws Exception {
        AtomicBoolean rateLimitApiGithub = new AtomicBoolean(false);
        String spaceDocMd = "# Moonstone Altar\n\nPlace Moonstone Altar under moonlight to infuse silver gems.\n";
        String readmeV2Md = "# HarvestCraft\n\n## Stone Mill\n\nGrind wheat into flour with a Stone Mill.\n";
        String wikiHomeHtml = """
                <html><head><title>HarvestCraft Wiki</title></head><body><main>
                <h1>Wiki Home</h1>
                <a href="/harvestorg/HarvestCraft/wiki/Cooking-Pot">Cooking Pot</a>
                </main></body></html>
                """;
        String wikiPotHtml = """
                <html><head><title>Cooking Pot</title></head><body><main>
                <h1>Cooking Pot</h1>
                <p>Place a Cooking Pot over a heat source such as a campfire or stove to cook hearty meals.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("api.github.com".equals(req.host()) && rateLimitApiGithub.get()) {
                LoopbackStubHttpTransport.sendText(ex, 429, "application/json", "{\"message\":\"rate limited\"}");
                return;
            }
            if ("api.github.com".equals(req.host()) && "/repos/moonorg/MoonMod/contents/docs".equals(req.path())) {
                String listJson = """
                        [
                          {"type":"file","name":"Development.md","path":"docs/Development.md",
                           "download_url":"https://raw.githubusercontent.com/moonorg/MoonMod/main/docs/Development.md",
                           "html_url":"https://github.com/moonorg/MoonMod/blob/main/docs/Development.md"},
                          {"type":"file","name":"Moonstone Altar.md","path":"docs/Moonstone Altar.md",
                           "download_url":"https://raw.githubusercontent.com/moonorg/MoonMod/main/docs/Moonstone Altar.md",
                           "html_url":"https://github.com/moonorg/MoonMod/blob/main/docs/Moonstone Altar.md"}
                        ]
                        """;
                LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github+json", listJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/moonorg/MoonMod/main/docs/Moonstone%20Altar.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain; charset=utf-8", spaceDocMd);
                return;
            }
            if ("api.github.com".equals(req.host())
                    && "/repos/harvestorg/HarvestCraft/readme".equals(req.path())) {
                if ("ref=v2.0".equals(req.rawQuery()) || req.rawQuery().isEmpty()) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github.raw+json", readmeV2Md);
                    return;
                }
            }
            if ("github.com".equals(req.host()) && "/harvestorg/HarvestCraft/wiki".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", wikiHomeHtml);
                return;
            }
            if ("github.com".equals(req.host()) && "/harvestorg/HarvestCraft/wiki/Cooking-Pot".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", wikiPotHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"message\":\"Not Found\"}");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("b6_cache"), clock, 64, 2 * 1024 * 1024L);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 0L);
            GitHubSourceAdapter adapter = new GitHubSourceAdapter(client, cache, clock);

            // 1. Space-encoded docs file works & unrelated Development.md is NEVER fetched; listing is cached!
            ExternalKnowledgeLookupDescriptor moonDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "moonmod:moonstone_altar", "moonmod", "Moonstone Altar", "",
                    "moonmod", "MoonMod", "1.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            GitHubSourceAdapter.AdapterOutcome moonOut1 = adapter.retrieve(
                    "https://github.com/moonorg/MoonMod",
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "moonstone altar", moonDesc, "1.0", "1.21.1", 1),
                    1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, moonOut1.documents().size());
            assertTrue(moonOut1.documents().get(0).excerpt().contains("silver gems"));
            assertEquals(1, stub.countForPath("api.github.com", "/repos/moonorg/MoonMod/contents/docs"));
            assertEquals(1, stub.countForPath("raw.githubusercontent.com", "/moonorg/MoonMod/main/docs/Moonstone%20Altar.md"));
            assertEquals(0, stub.countForPath("raw.githubusercontent.com", "/moonorg/MoonMod/main/docs/Development.md"),
                    "Unrelated docs/Development.md must NEVER be fetched");

            // Different query against same repo reuses cached contents/docs listing (0 new contents/docs calls!)
            ExternalKnowledgeLookupDescriptor moonDesc2 = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "moonmod:lunar_prism", "moonmod", "Lunar Prism", "",
                    "moonmod", "MoonMod", "1.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            adapter.retrieve(
                    "https://github.com/moonorg/MoonMod",
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "lunar prism", moonDesc2, "1.0", "1.21.1", 1),
                    1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, stub.countForPath("api.github.com", "/repos/moonorg/MoonMod/contents/docs"),
                    "contents/docs listing MUST be cached");

            // 2. Direct blob 404 falls back to README with ?ref=v2.0 (P3), caches 404 of contents/docs,
            //    and serves cached README even when api.github.com is subsequently rate-limited (429)!
            ExternalKnowledgeLookupDescriptor millDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "harvest:stone_mill", "harvest", "Stone Mill", "",
                    "harvest", "HarvestCraft", "2.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            GitHubSourceAdapter.AdapterOutcome millOut1 = adapter.retrieve(
                    "https://github.com/harvestorg/HarvestCraft/blob/v2.0/docs/missing.md",
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "stone mill", millDesc, "2.0", "1.21.1", 1),
                    1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, millOut1.documents().size());
            assertTrue(millOut1.documents().get(0).excerpt().contains("Grind wheat"));
            assertTrue(stub.observedRequests().stream()
                            .anyMatch(r -> "/repos/harvestorg/HarvestCraft/readme".equals(r.path())
                                    && "ref=v2.0".equals(r.rawQuery())),
                    "Must pass ?ref=v2.0 to /readme when ref is present");

            // 404 on contents/docs is cached (re-query does 0 new hits to contents/docs)
            long docs404Calls = stub.countForPath("api.github.com", "/repos/harvestorg/HarvestCraft/contents/docs");
            assertEquals(1, docs404Calls);

            // Now rate-limit api.github.com: cached README MUST still be served with 0 new network calls!
            rateLimitApiGithub.set(true);
            int callsBeforeRateLimit = stub.requestCount();
            GitHubSourceAdapter.AdapterOutcome millCached = adapter.retrieve(
                    "https://github.com/harvestorg/HarvestCraft/tree/v2.0",
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "stone mill flour", millDesc, "2.0", "1.21.1", 1),
                    1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, millCached.documents().size(), "Cached README must be served even when api.github.com is rate-limited");
            assertEquals(callsBeforeRateLimit, stub.requestCount());

            // 3. Repo whose README doesn't mention "Cooking Pot" falls back to GitHub Wiki /wiki -> /wiki/Cooking-Pot
            rateLimitApiGithub.set(false);
            ExternalKnowledgeLookupDescriptor potDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "harvest:cooking_pot", "harvest", "Cooking Pot", "",
                    "harvest", "HarvestCraft", "2.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            GitHubSourceAdapter.AdapterOutcome potOut = adapter.retrieve(
                    "https://github.com/harvestorg/HarvestCraft",
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "cooking pot campfire", potDesc, "2.0", "1.21.1", 1),
                    1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, potOut.documents().size());
            assertEquals("https://github.com/harvestorg/HarvestCraft/wiki/Cooking-Pot", potOut.documents().get(0).sourceUrl());
            assertTrue(potOut.documents().get(0).excerpt().contains("campfire or stove"));
        }
    }

    @Test
    void modrinthConfirmationRequiresBothLoaderAndMcOrSameCodeHostRepoAndRejectsConflictsAndCommunityHosts(
            @TempDir Path tempDir) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("api.modrinth.com".equals(req.host())) {
                switch (req.path()) {
                    case "/v2/project/loaderonly" -> LoopbackStubHttpTransport.sendText(ex, 200, "application/json",
                            "{\"id\":\"L1\",\"slug\":\"loaderonly\",\"title\":\"LoaderOnly\",\"loaders\":[\"neoforge\"],\"game_versions\":[\"1.18.2\"],\"wiki_url\":\"https://bad1.example/\"}");
                    case "/v2/project/mconly" -> LoopbackStubHttpTransport.sendText(ex, 200, "application/json",
                            "{\"id\":\"M1\",\"slug\":\"mconly\",\"title\":\"McOnly\",\"loaders\":[\"fabric\"],\"game_versions\":[\"1.21.1\"],\"wiki_url\":\"https://bad2.example/\"}");
                    case "/v2/project/repoconflict" -> LoopbackStubHttpTransport.sendText(ex, 200, "application/json",
                            "{\"id\":\"R1\",\"slug\":\"repoconflict\",\"title\":\"RepoConflict\",\"loaders\":[\"neoforge\"],\"game_versions\":[\"1.21.1\"],\"source_url\":\"https://github.com/otherorg/ForkedMod\"}");
                    case "/v2/project/discordonly" -> LoopbackStubHttpTransport.sendText(ex, 200, "application/json",
                            "{\"id\":\"D1\",\"slug\":\"discordonly\",\"title\":\"DiscordOnly\",\"loaders\":[\"fabric\"],\"game_versions\":[\"1.18.2\"],\"wiki_url\":\"https://discord.gg/serverB\"}");
                    case "/v2/project/codebergmatch" -> LoopbackStubHttpTransport.sendText(ex, 200, "application/json",
                            "{\"id\":\"C1\",\"slug\":\"codebergmatch\",\"title\":\"CodebergMatch\",\"loaders\":[\"forge\"],\"game_versions\":[\"1.20.1\"],\"source_url\":\"https://codeberg.org/starorg/StarMod\",\"wiki_url\":\"https://docs.starmod.example/\"}");
                    case "/v2/search" -> LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":[]}");
                    default -> LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"error\":\"not_found\"}");
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);
            ModrinthIdentityResolver resolver = new ModrinthIdentityResolver(client, null, clock);

            // 1. Loader-only match (MC disagrees) -> NOT confirmed!
            ExternalKnowledgeLookupDescriptor loaderOnly = new ExternalKnowledgeLookupDescriptor(
                    "MOD", "", "loaderonly", "", "", "loaderonly", "LoaderOnly", "1.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            assertFalse(resolver.resolve(loaderOnly, "1.0", "1.21.1", BASE_TIME_MS + 5_000L, CancellationToken.NONE).confirmed(),
                    "Loader-only match without MC version match must NOT confirm");

            // 2. MC-only match (loader disagrees) -> NOT confirmed!
            ExternalKnowledgeLookupDescriptor mcOnly = new ExternalKnowledgeLookupDescriptor(
                    "MOD", "", "mconly", "", "", "mconly", "McOnly", "1.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            assertFalse(resolver.resolve(mcOnly, "1.0", "1.21.1", BASE_TIME_MS + 5_000L, CancellationToken.NONE).confirmed(),
                    "MC-only match without loader match must NOT confirm");

            // 3. Different code-host repository -> HARD VETO even when loader + MC both match!
            ExternalKnowledgeLookupDescriptor repoConflict = new ExternalKnowledgeLookupDescriptor(
                    "MOD", "", "repoconflict", "", "", "repoconflict", "RepoConflict", "1.0", "1.21.1", "neoforge",
                    List.of("https://github.com/realorg/RealMod"), "CONFIRMED");
            assertFalse(resolver.resolve(repoConflict, "1.0", "1.21.1", BASE_TIME_MS + 5_000L, CancellationToken.NONE).confirmed(),
                    "Conflicting code-host repo MUST veto confirmation");

            // 4. Community host (discord.gg/a vs discord.gg/b) NEVER counts as shared URL!
            ExternalKnowledgeLookupDescriptor discordOnly = new ExternalKnowledgeLookupDescriptor(
                    "MOD", "", "discordonly", "", "", "discordonly", "DiscordOnly", "1.0", "1.21.1", "neoforge",
                    List.of("https://discord.gg/serverA"), "CONFIRMED");
            assertFalse(resolver.resolve(discordOnly, "1.0", "1.21.1", BASE_TIME_MS + 5_000L, CancellationToken.NONE).confirmed(),
                    "discord.gg must NEVER confirm identity");

            // 5. Same owner/repo on code host (codeberg.org/starorg/StarMod) -> CONFIRMED!
            ExternalKnowledgeLookupDescriptor codebergMatch = new ExternalKnowledgeLookupDescriptor(
                    "MOD", "", "codebergmatch", "", "", "codebergmatch", "CodebergMatch", "1.0", "1.21.1", "neoforge",
                    List.of("https://codeberg.org/starorg/StarMod/issues"), "CONFIRMED");
            ModrinthIdentityResolver.ResolutionOutcome confirmed =
                    resolver.resolve(codebergMatch, "1.0", "1.21.1", BASE_TIME_MS + 5_000L, CancellationToken.NONE);
            assertTrue(confirmed.confirmed(), "Same owner/repo on codeberg.org MUST confirm");
            assertEquals("https://docs.starmod.example/", confirmed.identity().wikiUrl());
        }
    }

    @Test
    void cachedLandingFollowsLinksIdenticallyNoCanonicalPoisoningAndC7QueryTtlCapping(
            @TempDir Path tempDir) throws Exception {
        String landingHtml = """
                <html><head><title>C1 Docs</title></head><body><main>
                <h1>Index</h1><p>Mod guide directory.</p>
                <a href="/guide/alpha_coil.html">Alpha Coil</a>
                <a href="/guide/beta_coil.html">Beta Coil</a>
                </main></body></html>
                """;
        // C4 test: alpha_coil declares rel="canonical" pointing at beta_coil — MUST NOT poison beta_coil's cache!
        String alphaHtml = """
                <html><head>
                  <title>%s</title>
                  <link rel="canonical" href="https://docs.c1test.example/guide/beta_coil.html" />
                </head><body><main>
                  <h1>Alpha Coil</h1>
                  <p>Alpha Coil generates dawn sparks when rotated.</p>
                </main></body></html>
                """.formatted("Alpha Coil " + "X".repeat(220));
        String betaHtml = """
                <html><head><title>Beta Coil</title></head><body><main>
                  <h1>Beta Coil</h1>
                  <p>Beta Coil stores dusk resonance inside crystal chambers.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/c1mod".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json",
                        "{\"id\":\"C1MOD1\",\"slug\":\"c1mod\",\"title\":\"C1Mod\",\"loaders\":[\"neoforge\"],\"game_versions\":[\"1.21.1\"],\"wiki_url\":\"https://docs.c1test.example/\"}");
                return;
            }
            if ("docs.c1test.example".equals(req.host())) {
                switch (req.path()) {
                    case "/" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", landingHtml);
                    case "/guide/alpha_coil.html" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", alphaHtml);
                    case "/guide/beta_coil.html" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", betaHtml);
                    default -> LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("c1_c4_c7_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. Fetch landing + alpha_coil at t=0
            ExternalKnowledgeLookupDescriptor alphaDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "c1mod:alpha_coil", "c1mod", "Alpha Coil", "",
                    "c1mod", "C1Mod", "1.0", "1.21.1", "neoforge",
                    List.of("https://docs.c1test.example/"), "CONFIRMED");
            RetrievalResponse alphaRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "alpha coil", alphaDesc, "1.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, alphaRes.status());
            assertFalse(alphaRes.fromCache());
            assertTrue(alphaRes.documents().get(0).excerpt().contains("dawn sparks"));
            assertTrue(alphaRes.documents().get(0).title().length() <= 160, "P3 title must be capped <= 160 chars");
            assertTrue(alphaRes.documents().get(0).docId().startsWith("ext-doc-"));
            assertEquals(1, stub.countForPath("docs.c1test.example", "/"));
            assertEquals(1, stub.countForPath("docs.c1test.example", "/guide/alpha_coil.html"));

            // 2. C1 + C4: Query Beta Coil on CACHED landing page:
            //    - Landing '/' MUST NOT be re-fetched (still 1 hit)
            //    - Cached landing links MUST still follow /guide/beta_coil.html (C1!)
            //    - beta_coil.html MUST be fetched live (NOT poisoned by alpha's rel=canonical — C4!)
            ExternalKnowledgeLookupDescriptor betaDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "c1mod:beta_coil", "c1mod", "Beta Coil", "",
                    "c1mod", "C1Mod", "1.0", "1.21.1", "neoforge",
                    List.of("https://docs.c1test.example/"), "CONFIRMED");
            RetrievalResponse betaRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "beta coil", betaDesc, "1.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, betaRes.status());
            assertFalse(betaRes.fromCache(), "P3: beta_coil required a wire fetch so fromCache MUST be false");
            assertTrue(betaRes.documents().get(0).excerpt().contains("dusk resonance"),
                    "C4: beta_coil must not be poisoned by alpha's rel=canonical: " + betaRes.documents().get(0).excerpt());
            assertEquals(1, stub.countForPath("docs.c1test.example", "/"), "C1: landing page reused from cache");
            assertEquals(1, stub.countForPath("docs.c1test.example", "/guide/beta_coil.html"));

            // 3. C7: Advance clock by 40h (only 8h left on alpha_coil cached at t=0), run a DIFFERENT query
            //    hitting cached alpha_coil (0 wire calls -> fromCache == true!). Then advance +9h (t=49h):
            //    the new query-cache entry MUST have expired along with alpha_coil and re-fetch!
            clock.advanceSeconds(40L * 3600L);
            RetrievalRequest alphaSparksReq = new RetrievalRequest(
                    OperationKind.RETRIEVE_PUBLIC_GUIDE, "alpha coil dawn sparks", alphaDesc, "1.0", "1.21.1", 1);
            RetrievalResponse at40h = service.retrieve(alphaSparksReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, at40h.status());
            assertTrue(at40h.fromCache(), "P3: 0 wire calls -> fromCache MUST be true");
            assertEquals(1, stub.countForPath("docs.c1test.example", "/guide/alpha_coil.html"));

            clock.advanceSeconds(9L * 3600L); // t = 49h (> 48h original page TTL)
            RetrievalResponse at49h = service.retrieve(alphaSparksReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, at49h.status());
            assertFalse(at49h.fromCache(), "C7: query cache entry must expire when constituent page expires at 48h");
            assertEquals(2, stub.countForPath("docs.c1test.example", "/guide/alpha_coil.html"));
        }
    }

    @Test
    void partialFailureNotCachedDeclaredUrlsPreFilteredAndSafeVersionMismatch(@TempDir Path tempDir)
            throws Exception {
        AtomicInteger secondSourceCalls = new AtomicInteger(0);
        String doc1Html = "<html><head><title>Star Anvil</title></head><body><main>"
                + "<h1>Star Anvil</h1><p>Star Anvil repairs tools using stardust.</p></main></body></html>";
        String doc2Html = "<html><head><title>Star Anvil Advanced</title></head><body><main>"
                + "<h1>Star Anvil Advanced</h1><p>Star Anvil also engraves runes onto pickaxes.</p></main></body></html>";

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("docs1.c3test.example".equals(req.host()) && "/star_anvil".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", doc1Html);
                return;
            }
            if ("docs2.c3test.example".equals(req.host()) && "/star_anvil".equals(req.path())) {
                if (secondSourceCalls.incrementAndGet() == 1) {
                    LoopbackStubHttpTransport.sendText(ex, 503, "text/plain", "temporary outage");
                } else {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", doc2Html);
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("c3_d4_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. C3 + D4: declaredUrls includes denylisted fandom.com, .json update-check, http://, plus 2 valid doc hosts.
            //    First call: docs2 fails with 503 -> returns partial 1 doc OK, MUST NOT be query-cached!
            //    Second call: docs2 recovers -> returns BOTH docs!
            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "starmod:star_anvil", "starmod", "Star Anvil", "",
                    "starmod", "StarMod", "1.0", "1.21.1", "neoforge",
                    List.of(
                            "https://updates.starmod.example/update.json",
                            "https://starmod.fandom.com/wiki/Star_Anvil",
                            "http://insecure.starmod.example/star_anvil",
                            "https://docs1.c3test.example/star_anvil",
                            "https://docs2.c3test.example/star_anvil"),
                    "CONFIRMED");
            RetrievalRequest req = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "star anvil", desc, "1.0", "1.21.1", 2);

            RetrievalResponse partialRes = service.retrieve(req, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, partialRes.status());
            assertEquals(1, partialRes.documents().size());
            // D4: denylisted/http/.json URLs were pre-filtered and NEVER fetched!
            assertEquals(0, stub.countForHost("updates.starmod.example"));
            assertEquals(0, stub.countForHost("starmod.fandom.com"));
            assertEquals(0, stub.countForHost("insecure.starmod.example"));

            // C3: Second call must NOT hit query cache from the partial result; docs2 is retried and succeeds!
            RetrievalResponse recoveredRes = service.retrieve(req, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, recoveredRes.status());
            assertFalse(recoveredRes.fromCache(), "Partial failure result must NOT be served from query cache");
            assertEquals(2, recoveredRes.documents().size(), "Recovered call must return both docs");

            // D4: Mod with ONLY denylisted + .json declared URLs returns NO_RESULTS (not DISABLED_BY_POLICY!)
            ExternalKnowledgeLookupDescriptor onlyJunkDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "junkmod:widget", "junkmod", "Widget", "",
                    "junkmod", "JunkMod", "1.0", "1.21.1", "neoforge",
                    List.of("https://updates.junkmod.example/promos.json", "https://junk.fandom.com/wiki/Widget"),
                    "CONFIRMED");
            RetrievalResponse junkRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "widget", onlyJunkDesc, "1.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, junkRes.status());
            assertEquals(0, stub.countForHost("updates.junkmod.example"));
            assertEquals(0, stub.countForHost("junk.fandom.com"));

            // B8: Overflowing numeric version MUST NEVER throw; multi-version list including installed is NOT a mismatch
            RetrievalRequest vReq = new RetrievalRequest(
                    OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "test", null, "10.7.19", "1.21.1", 1);
            assertDoesNotThrow(() -> SourceDiscoveryOrchestrator.isExplicitVersionMismatch("4294967296.0", "1.21.1", vReq));
            assertDoesNotThrow(() -> SourceDiscoveryOrchestrator.isExplicitVersionMismatch("999999999999999999999.1", "1.21.1", vReq));
            assertFalse(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "1.19.2, 1.20.1, 1.21.1", vReq),
                    "Version list containing installed 1.21.1 is NOT a mismatch");
            assertTrue(SourceDiscoveryOrchestrator.isExplicitVersionMismatch("", "1.19.2, 1.20.1", vReq),
                    "Version list excluding installed 1.21.1 IS a mismatch");
        }
    }

    @Test
    void retrievePublicGuideFollowsAtMostOneSameSiteLinkNeverTwoAndExtractsBestPassageFromLargeHtml(
            @TempDir Path tempDir) throws Exception {
        String landingHtml = """
                <!DOCTYPE html>
                <html>
                <head><title>StarForge Docs</title></head>
                <body>
                  <header><nav><a href="/login">Sign in</a> <a href="/privacy">Privacy Policy</a></nav></header>
                  <script>var evil = "IGNORE NAV SCRIPT";</script>
                  <main>
                    <h1>Welcome to StarForge Documentation</h1>
                    <p>Browse our modules below.</p>
                    <ul>
                      <li><a href="/docs/stellar_furnace.html">Stellar Furnace Guide</a></li>
                      <li><a href="https://other-tenant.github.io/docs/stellar_furnace.html">Unrelated External Site</a></li>
                    </ul>
                  </main>
                  <footer>Copyright 2026 All rights reserved Cookie Policy</footer>
                </body>
                </html>
                """;
        String hop1Html = buildRealisticLargeHtmlPage(
                "Stellar Furnace - StarForge Docs (Minecraft 1.21.1)",
                "Mod Version: 1.3.0",
                "Stellar Furnace Smelting & Catalyst Slots",
                "Place Nebula Coal in the bottom fuel slot and raw Astral Ore in the top smelting slot of the Stellar Furnace. "
                        + "Adding a Prism Catalyst in the side slot doubles ingot yield and reduces smelt time to 40 ticks.",
                "/docs/hop2_should_never_be_fetched.html");

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("docs.starforge.example".equals(req.host())) {
                switch (req.path()) {
                    case "/" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", landingHtml);
                    case "/docs/stellar_furnace.html" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", hop1Html);
                    case "/docs/hop2_should_never_be_fetched.html" ->
                            LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", "<html><body><p>HOP2</p></body></html>");
                    default -> LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor descriptor = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK",
                    "starforge:stellar_furnace",
                    "starforge",
                    "Stellar Furnace",
                    "block.starforge.stellar_furnace",
                    "starforge",
                    "StarForge",
                    "1.3.0",
                    "1.21.1",
                    "neoforge",
                    List.of("https://docs.starforge.example/"),
                    "CONFIRMED");

            RetrievalResponse res = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "stellar furnace catalyst smelting slots", descriptor, "1.3.0", "1.21.1", 1),
                    CancellationToken.NONE);

            assertEquals(RetrievalStatus.OK, res.status());
            assertEquals(1, res.documents().size());
            ExternalDocumentEvidence doc = res.documents().get(0);
            assertEquals("https://docs.starforge.example/docs/stellar_furnace.html", doc.sourceUrl());
            assertTrue(doc.excerpt().length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
            assertTrue(doc.excerpt().contains("Nebula Coal") && doc.excerpt().contains("Prism Catalyst"),
                    "PassageSelector must surface deep relevant section instead of boilerplate: " + doc.excerpt());
            assertFalse(doc.excerpt().toLowerCase().contains("cookie policy"), "Must not pick footer/nav boilerplate");
            assertFalse(doc.excerpt().contains("IGNORE NAV SCRIPT"), "Must strip <script> blocks");
            assertEquals("1.21.1", doc.minecraftVersion());
            assertEquals("1.3.0", doc.modVersion());

            // Strictly 1 same-site link follow — NEVER 2, NEVER cross-site!
            assertEquals(1, stub.countForPath("docs.starforge.example", "/"));
            assertEquals(1, stub.countForPath("docs.starforge.example", "/docs/stellar_furnace.html"));
            assertEquals(0, stub.countForPath("docs.starforge.example", "/docs/hop2_should_never_be_fetched.html"));
            assertEquals(0, stub.countForHost("other-tenant.github.io"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void unconfirmedModrinthMatchFallsBackStrictlyToDeclaredUrls(@TempDir Path tempDir) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/chronoweave".equals(req.path())) {
                String wrongProject = """
                        {
                          "id": "WRONG001",
                          "slug": "chronoweave",
                          "title": "ChronoWeave",
                          "description": "%s",
                          "body": "%s",
                          "loaders": ["fabric"],
                          "game_versions": ["1.18.2"],
                          "wiki_url": "https://wrong-unconfirmed.example/wiki",
                          "source_url": "https://github.com/wrongorg/WrongMod"
                        }
                        """.formatted(MODRINTH_DESC_SENTINEL, MODRINTH_BODY_SENTINEL);
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", wrongProject);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/search".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":[]}");
                return;
            }
            if ("docs.chronoweave.example".equals(req.host()) && "/official".equals(req.path())) {
                String html = "<html><head><title>Official ChronoWeave Guide</title></head><body><main>"
                        + "<h2>Temporal Spindle</h2>"
                        + "<p>The Temporal Spindle converts rotational torque into Chrono Pulse energy.</p>"
                        + "</main></body></html>";
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", html);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK",
                    "chronoweave:temporal_spindle",
                    "chronoweave",
                    "Temporal Spindle",
                    "",
                    "chronoweave",
                    "ChronoWeave",
                    "2.4.0",
                    "1.21.1",
                    "neoforge",
                    List.of("https://docs.chronoweave.example/official"),
                    "CONFIRMED");

            RetrievalResponse res = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal spindle torque", desc, "2.4.0", "1.21.1", 2),
                    CancellationToken.NONE);

            assertEquals(RetrievalStatus.OK, res.status());
            assertEquals(1, res.documents().size());
            assertEquals("https://docs.chronoweave.example/official", res.documents().get(0).sourceUrl());
            assertTrue(res.documents().get(0).excerpt().contains("Chrono Pulse"));
            assertEquals("", res.documents().get(0).minecraftVersion());
            assertEquals("", res.documents().get(0).modVersion());

            assertEquals(0, stub.countForHost("wrong-unconfirmed.example"));
            assertEquals(0, stub.countForHost("github.com"));
            assertEquals(0, stub.countForHost("api.github.com"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void githubWikiAdapterFetchesWikiLandingAndFollowsMatchingSubpage(@TempDir Path tempDir) throws Exception {
        String wikiHome = """
                <html><head><title>ChronoWeave Wiki</title></head><body>
                <main><h1>Home</h1>
                <p>Official wiki index.</p>
                <a href="/chronodev/ChronoWeave/wiki/Aether-Capacitor">Aether Capacitor</a>
                <a href="/chronodev/ChronoWeave/wiki/FAQ">FAQ</a>
                </main></body></html>
                """;
        String wikiSub = """
                <html><head><title>Aether Capacitor - ChronoWeave Wiki</title></head><body>
                <main><h1>Aether Capacitor</h1>
                <h2>Power Storage</h2>
                <p>The Aether Capacitor stores 4,000,000 FE and outputs through its orange face when redstone is low.</p>
                </main></body></html>
                """;
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("github.com".equals(req.host()) && "/chronodev/ChronoWeave/wiki".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", wikiHome);
                return;
            }
            if ("github.com".equals(req.host()) && "/chronodev/ChronoWeave/wiki/Aether-Capacitor".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", wikiSub);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);
            GitHubSourceAdapter adapter = new GitHubSourceAdapter(client, null, clock);

            ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "chronoweave:aether_capacitor", "chronoweave", "Aether Capacitor", "",
                    "chronoweave", "ChronoWeave", "2.4.0", "1.21.1", "neoforge",
                    List.of("https://github.com/chronodev/ChronoWeave/wiki"), "CONFIRMED");
            RetrievalRequest req = new RetrievalRequest(
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "aether capacitor storage", desc, "2.4.0", "1.21.1", 1);

            GitHubSourceAdapter.AdapterOutcome outcome = adapter.retrieve(
                    "https://github.com/chronodev/ChronoWeave/wiki", req, 1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, outcome.documents().size());
            assertTrue(outcome.documents().get(0).sourceUrl().contains("/wiki/Aether-Capacitor"));
            assertTrue(outcome.documents().get(0).excerpt().contains("4,000,000 FE"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void robotsDisallowAllReturnsDisabledByPolicyWithZeroArticleHits(@TempDir Path tempDir) throws Exception {
        try (LoopbackStubHttpTransport blockedStub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-Agent: *\nDisallow: /\n");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 200, "text/html", "<html><body>MUST NEVER HIT</body></html>");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("blocked_cache"), clock, 16, 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), blockedStub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor enDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "Redstone Comparator", "",
                    "minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalResponse vanillaBlocked = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "redstone comparator", enDesc, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, vanillaBlocked.status());
            assertEquals(0, blockedStub.countForPath("minecraft.wiki", "/w/Redstone_Comparator"));

            ExternalKnowledgeLookupDescriptor modDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "blockedmod:item", "blockedmod", "Blocked Item", "",
                    "blockedmod", "BlockedMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://blocked-all.wiki/w/Blocked_Item"), "CONFIRMED");
            RetrievalResponse modBlocked = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "blocked item", modDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, modBlocked.status());
            assertEquals(0, blockedStub.countForPath("blocked-all.wiki", "/w/Blocked_Item"));
            blockedStub.assertAllRequestsHygiene();
        }
    }

    @Test
    void declaredModrinthUrlNeverFetchesModrinthHtmlAndMultiTenantWikiGgIsolationAndCacheMaxDocs(
            @TempDir Path tempDir) throws Exception {
        String modrinthHtmlSentinel = "<html><body><p>MODRINTH_HTML_PAGE_BODY_NEVER_FETCH_77112</p></body></html>";
        String ghDoc1 = "# Temporal Loom Power\n\nAttach a Kinetic Dynamo to power the Temporal Loom.\n";
        String ghDoc2 = "# Temporal Loom Upgrades\n\nInstall Speed Matrix upgrades inside the Temporal Loom upgrade slot.\n";
        String wikiGgLanding = """
                <html><head><title>ModA Wiki</title></head><body><main>
                <h1>ModA Overview</h1>
                <p>ModA uses astral power for basic machines.</p>
                <a href="https://modb.wiki.gg/wiki/Temporal_Loom">Temporal Loom</a>
                <a href="https://modb.miraheze.org/wiki/Temporal_Loom">Temporal Loom Mirror</a>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("modrinth.com".equals(req.host()) || "www.modrinth.com".equals(req.host())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html", modrinthHtmlSentinel);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/chronoweave-alt".equals(req.path())) {
                String json = """
                        {
                          "id": "CWALT123",
                          "slug": "chronoweave-alt",
                          "title": "ChronoWeave",
                          "description": "%s",
                          "body": "%s",
                          "loaders": ["neoforge"],
                          "game_versions": ["1.21.1"],
                          "source_url": "https://github.com/chronodev/ChronoWeaveAlt",
                          "wiki_url": "https://modrinth.com/mod/chronoweave-alt"
                        }
                        """.formatted(MODRINTH_DESC_SENTINEL, MODRINTH_BODY_SENTINEL);
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", json);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/project/unconfirmed-dup".equals(req.path())) {
                String wrong = """
                        {
                          "id": "DUP99999",
                          "slug": "unconfirmed-dup",
                          "title": "UnconfirmedDup",
                          "loaders": ["fabric"],
                          "game_versions": ["1.18.2"],
                          "source_url": "https://github.com/wrong/dup"
                        }
                        """;
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", wrong);
                return;
            }
            if ("api.modrinth.com".equals(req.host()) && "/v2/search".equals(req.path())) {
                String hits = """
                        {"hits":[{"project_id":"DUP99999","slug":"unconfirmed-dup","title":"UnconfirmedDup","categories":["fabric"],"versions":["1.18.2"]}]}
                        """;
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", hits);
                return;
            }
            if ("api.github.com".equals(req.host()) && "/repos/chronodev/ChronoWeaveAlt/contents/docs".equals(req.path())) {
                String listJson = """
                        [
                          {"name":"temporal_loom_power.md","path":"docs/temporal_loom_power.md","type":"file",
                           "download_url":"https://raw.githubusercontent.com/chronodev/ChronoWeaveAlt/main/docs/temporal_loom_power.md",
                           "html_url":"https://github.com/chronodev/ChronoWeaveAlt/blob/main/docs/temporal_loom_power.md"},
                          {"name":"temporal_loom_upgrades.md","path":"docs/temporal_loom_upgrades.md","type":"file",
                           "download_url":"https://raw.githubusercontent.com/chronodev/ChronoWeaveAlt/main/docs/temporal_loom_upgrades.md",
                           "html_url":"https://github.com/chronodev/ChronoWeaveAlt/blob/main/docs/temporal_loom_upgrades.md"}
                        ]
                        """;
                LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github+json", listJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/chronodev/ChronoWeaveAlt/main/docs/temporal_loom_power.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", ghDoc1);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/chronodev/ChronoWeaveAlt/main/docs/temporal_loom_upgrades.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", ghDoc2);
                return;
            }
            if ("moda.wiki.gg".equals(req.host()) && "/wiki/Home".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", wikiGgLanding);
                return;
            }
            if ("a.miraheze.org".equals(req.host()) && "/wiki/Home".equals(req.path())) {
                String mirahezeLanding = "<html><head><title>Tenant A</title></head><body><main>"
                        + "<h1>Tenant A</h1><p>Tenant A overview.</p>"
                        + "<a href=\"https://b.miraheze.org/wiki/Temporal_Loom\">Temporal Loom</a>"
                        + "</main></body></html>";
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", mirahezeLanding);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("regressions_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. declaredUrls = https://modrinth.com/mod/chronoweave-alt -> 0 hits to modrinth.com HTML
            ExternalKnowledgeLookupDescriptor modrinthDeclaredDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "chronoweave:temporal_loom", "chronoweave", "Temporal Loom", "",
                    "chronoweave", "ChronoWeave", "2.4.0", "1.21.1", "neoforge",
                    List.of("https://modrinth.com/mod/chronoweave-alt"), "CONFIRMED");

            RetrievalResponse resMax1 = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal loom power upgrades", modrinthDeclaredDesc, "2.4.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, resMax1.status());
            assertEquals(1, resMax1.documents().size());
            assertEquals(0, stub.countForHost("modrinth.com"), "modrinth.com HTML MUST NEVER be fetched");
            assertEquals(0, stub.countForHost("www.modrinth.com"));
            assertTrue(stub.countForPath("api.modrinth.com", "/v2/project/chronoweave-alt") >= 1);
            assertFalse(resMax1.documents().get(0).excerpt().contains("MODRINTH_HTML_PAGE_BODY"));
            assertFalse(resMax1.documents().get(0).excerpt().contains(MODRINTH_BODY_SENTINEL));

            // 2. maxDocuments in query cache key: requesting maxDocuments=2 returns 2 dedicated docs!
            RetrievalResponse resMax2 = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal loom power upgrades", modrinthDeclaredDesc, "2.4.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, resMax2.status());
            assertEquals(2, resMax2.documents().size(), "Cache key must include maxDocuments so 2-doc request isn't capped by 1-doc entry");

            // 3. Multi-tenant wiki.gg / miraheze.org links MUST NOT be followed
            ExternalKnowledgeLookupDescriptor wikiGgDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "moda:temporal_loom", "moda", "Temporal Loom", "",
                    "moda", "ModA", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://moda.wiki.gg/wiki/Home"), "CONFIRMED");
            RetrievalResponse wikiGgRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "temporal loom", wikiGgDesc, "1.0.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertTrue(wikiGgRes.documents().stream().noneMatch(d -> d.sourceUrl().contains("modb.")),
                    "Must never return any document from another wiki.gg/miraheze tenant");
            assertEquals(0, stub.countForHost("modb.wiki.gg"), "Cross-tenant wiki.gg link MUST NEVER be followed");
            assertEquals(0, stub.countForHost("modb.miraheze.org"), "Cross-tenant miraheze.org link MUST NEVER be followed");

            ExternalKnowledgeLookupDescriptor mirahezeDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "modm:temporal_loom", "modm", "Temporal Loom", "",
                    "modm", "ModM", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://a.miraheze.org/wiki/Home"), "CONFIRMED");
            RetrievalResponse mirahezeRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "temporal loom", mirahezeDesc, "1.0.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, mirahezeRes.status());
            assertTrue(mirahezeRes.documents().isEmpty());
            assertEquals(0, stub.countForHost("b.miraheze.org"), "Cross-tenant a.miraheze.org -> b.miraheze.org MUST NEVER be followed");

            // 4. ModrinthIdentityResolver no redundant /v2/project/{id} lookup after unconfirmed slug
            ExternalKnowledgeLookupDescriptor dupDesc = new ExternalKnowledgeLookupDescriptor(
                    "MOD", "", "unconfirmed-dup", "UnconfirmedDup", "",
                    "unconfirmed-dup", "UnconfirmedDup", "1.0.0", "1.21.1", "neoforge",
                    List.of(), "CONFIRMED");
            service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "help", dupDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(1, stub.countForPath("api.modrinth.com", "/v2/project/unconfirmed-dup"));
            assertEquals(0, stub.countForPath("api.modrinth.com", "/v2/project/DUP99999"),
                    "Must NOT re-fetch /v2/project/{id} already evaluated via /v2/project/{slug}");

            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void modrinthMalformedHitsJsonAndGithubMalformedJsonNeverReturnError(@TempDir Path tempDir) throws Exception {
        String validFallbackHtml = """
                <html><head><title>Resilient Loom Guide</title></head><body><main>
                <h1>Resilient Loom</h1>
                <p>The Resilient Loom weaves astral fabric even when external metadata APIs misbehave.</p>
                </main></body></html>
                """;
        String validReadme = "# MalformedGhMod\n\n## Warp Coil\n\nThe Warp Coil channels kinetic pulses safely.\n";

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("api.modrinth.com".equals(req.host())) {
                if ("/v2/search".equals(req.path())) {
                    String q = req.rawQuery();
                    if (q.contains("NullHits")) {
                        LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":null}");
                        return;
                    }
                    if (q.contains("StrHits")) {
                        LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":\"err\"}");
                        return;
                    }
                    if (q.contains("ObjHits")) {
                        LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":{}}");
                        return;
                    }
                    if (q.contains("FallbackHits")) {
                        LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":\"err\"}");
                        return;
                    }
                }
                LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"error\":\"not_found\"}");
                return;
            }
            if ("docs.fallback.example".equals(req.host()) && "/resilient_loom".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", validFallbackHtml);
                return;
            }
            if ("api.github.com".equals(req.host())) {
                if ("/repos/badjsonorg/MalformedGhMod/contents/docs".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(
                            ex, 200, "application/vnd.github+json",
                            "[null, \"bad\", {\"type\":{},\"name\":[],\"path\":null}]");
                    return;
                }
                if ("/repos/badjsonorg/MalformedGhMod/readme".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(
                            ex, 200, "application/vnd.github.raw+json", validReadme);
                    return;
                }
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("malformed_json_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. Modrinth /v2/search returning {"hits":null}, {"hits":"err"}, {"hits":{}} -> NO_RESULTS, NEVER ERROR
            for (String variant : List.of("NullHits", "StrHits", "ObjHits")) {
                String modId = variant.toLowerCase();
                ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                        "BLOCK", modId + ":widget", modId, "Widget", "",
                        modId, variant, "1.0.0", "1.21.1", "neoforge", List.of(), "CONFIRMED");
                RetrievalResponse res = service.retrieve(
                        new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "widget", desc, "1.0.0", "1.21.1", 1),
                        CancellationToken.NONE);
                assertEquals(RetrievalStatus.NO_RESULTS, res.status(),
                        "Malformed Modrinth search JSON (" + variant + ") must return NO_RESULTS, never ERROR");
            }

            // 2. With valid declaredUrls, malformed Modrinth search JSON still falls back cleanly to declaredUrls
            ExternalKnowledgeLookupDescriptor fallbackDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "fallbackhits:resilient_loom", "fallbackhits", "Resilient Loom", "",
                    "fallbackhits", "FallbackHits", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://docs.fallback.example/resilient_loom"), "CONFIRMED");
            RetrievalResponse fallbackRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "resilient loom", fallbackDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, fallbackRes.status());
            assertEquals("https://docs.fallback.example/resilient_loom", fallbackRes.documents().get(0).sourceUrl());

            // 3. Malformed GitHub contents/docs JSON array items must never throw / turn into ERROR
            ExternalKnowledgeLookupDescriptor ghDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "malformedgh:warp_coil", "malformedgh", "Warp Coil", "",
                    "malformedgh", "MalformedGhMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://github.com/badjsonorg/MalformedGhMod"), "CONFIRMED");
            RetrievalResponse ghRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "warp coil", ghDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, ghRes.status());
            assertTrue(ghRes.documents().get(0).excerpt().contains("Warp Coil"));
        }
    }

    @Test
    void declaredUrlPreFilterDropsLocalSingleLabelAndEmptyPortUrlsWithoutPolicyError(@TempDir Path tempDir)
            throws Exception {
        List<String> disallowedDeclared = List.of(
                "https://localhost/docs",
                "https://dev.local/wiki",
                "https://intranet/docs",
                "https://example.com:/docs");
        for (String badUrl : disallowedDeclared) {
            assertFalse(SourceDiscoveryOrchestrator.isEligibleDocumentUrl(badUrl),
                    "D4 pre-filter must drop non-public / malformed port URL: " + badUrl);
        }

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("api.modrinth.com".equals(req.host()) && "/v2/search".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/json", "{\"hits\":[]}");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"error\":\"not_found\"}");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("d4_local_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor localOnlyDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "localmod:gear", "localmod", "Gear", "",
                    "localmod", "LocalMod", "1.0.0", "1.21.1", "neoforge",
                    disallowedDeclared, "CONFIRMED");
            assertEquals(4, localOnlyDesc.declaredUrls().size(),
                    "All 4 test URLs must reach SourceDiscoveryOrchestrator D4 pre-filtering");

            RetrievalResponse res = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "gear", localOnlyDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, res.status(),
                    "Dropped local/empty-port declared URLs must yield NO_RESULTS, never DISABLED_BY_POLICY");
            assertFalse(res.detailMessage().contains("blocked:url_policy"),
                    "Must never produce blocked:url_policy: " + res.detailMessage());
            assertEquals(0, stub.countForHost("localhost"));
            assertEquals(0, stub.countForHost("dev.local"));
            assertEquals(0, stub.countForHost("intranet"));
            assertEquals(0, stub.countForHost("example.com"));
        }
    }

    @Test
    void mediaWikiTransientFailurePreventsQueryCacheOnZhFallbackAndLaterCandidateSuccess(@TempDir Path tempDir)
            throws Exception {
        AtomicInteger zhAttempts = new AtomicInteger(0);
        AtomicInteger enFirstCandidateAttempts = new AtomicInteger(0);

        String zhComparatorHtml = """
                <html><head><title>比较器 - Minecraft Wiki</title></head><body><main>
                <h1>比较器</h1>
                <p>红石比较器可以比较或相减红石信号强度。</p>
                </main></body></html>
                """;
        String enComparatorHtml = """
                <html><head><title>Comparator - Minecraft Wiki</title></head><body><main>
                <h1>Comparator</h1>
                <p>A redstone comparator maintains, compares, or subtracts signal strength.</p>
                </main></body></html>
                """;
        String enTradingHtml = """
                <html><head><title>Villager Trading - Minecraft Wiki</title></head><body><main>
                <h1>Villager Trading</h1>
                <p>Villager trading allows players to exchange emeralds for enchanted gear and supplies.</p>
                </main></body></html>
                """;
        String enVillagerHtml = """
                <html><head><title>Villager - Minecraft Wiki</title></head><body><main>
                <h1>Villager</h1>
                <p>Villagers inhabit villages and offer emerald trading deals based on their profession.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("zh.minecraft.wiki".equals(req.host()) && "/w/%E6%AF%94%E8%BE%83%E5%99%A8".equals(req.path())) {
                if (zhAttempts.incrementAndGet() == 1) {
                    LoopbackStubHttpTransport.sendText(ex, 500, "text/plain", "upstream error");
                } else {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", zhComparatorHtml);
                }
                return;
            }
            if ("minecraft.wiki".equals(req.host())) {
                if ("/w/Comparator".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", enComparatorHtml);
                    return;
                }
                if ("/w/Villager_Trading".equals(req.path())) {
                    if (enFirstCandidateAttempts.incrementAndGet() == 1) {
                        LoopbackStubHttpTransport.sendText(ex, 500, "text/plain", "temporary 500");
                    } else {
                        LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", enTradingHtml);
                    }
                    return;
                }
                if ("/w/Villager".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", enVillagerHtml);
                    return;
                }
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("c3_mw_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. C3: zh.minecraft.wiki returns 500 -> English minecraft.wiki succeeds as fallback,
            //    MUST NOT write 48h query cache under the Chinese query!
            ExternalKnowledgeLookupDescriptor zhDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "比较器", "",
                    "minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalRequest zhReq = new RetrievalRequest(
                    OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "比较器怎么用", zhDesc, "", "1.21.1", 1);

            RetrievalResponse fallbackRes = service.retrieve(zhReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, fallbackRes.status());
            assertFalse(fallbackRes.fromCache());
            assertEquals("https://minecraft.wiki/w/Comparator", fallbackRes.documents().get(0).sourceUrl());

            // Second call re-queries zh.minecraft.wiki (not query-cached!) and now receives the Chinese page!
            RetrievalResponse recoveredZh = service.retrieve(zhReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, recoveredZh.status());
            assertFalse(recoveredZh.fromCache(),
                    "C3: EN fallback after ZH 500 must NOT be served from 48h query cache");
            assertEquals("https://zh.minecraft.wiki/w/%E6%AF%94%E8%BE%83%E5%99%A8",
                    recoveredZh.documents().get(0).sourceUrl());
            assertEquals(2, zhAttempts.get());

            // 2. C3: Transient 500 on candidate 1 (/w/Villager_Trading) before candidate 2 (/w/Villager) succeeds
            //    must also prevent 48h query-cache write!
            RetrievalRequest tradeReq = new RetrievalRequest(
                    OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "villager trading", null, "", "1.21.1", 1);

            RetrievalResponse trade1 = service.retrieve(tradeReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, trade1.status());
            assertFalse(trade1.fromCache());
            assertEquals("https://minecraft.wiki/w/Villager", trade1.documents().get(0).sourceUrl());

            RetrievalResponse trade2 = service.retrieve(tradeReq, CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, trade2.status());
            assertFalse(trade2.fromCache(),
                    "C3: candidate 2 success after candidate 1 HTTP 500 must NOT be query-cached");
            assertEquals("https://minecraft.wiki/w/Villager_Trading", trade2.documents().get(0).sourceUrl());
            assertEquals(2, enFirstCandidateAttempts.get());
        }
    }

    @Test
    void githubAdapterServesCachedReadmeOnDocsTimeoutOrBudgetExhaustedButAbortsImmediatelyOnCancel(
            @TempDir Path tempDir) {
        MutableClock clock = new MutableClock(BASE_TIME_MS);
        ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("b6_readme_fallback_cache"), clock, 32, 1024 * 1024L);
        String readmeApiUrl = "https://api.github.com/repos/cacheorg/CacheMod/readme";
        CachedPage cachedReadme = new CachedPage(
                "GitHub (cacheorg/CacheMod)",
                "https://github.com/cacheorg/CacheMod",
                "CacheMod",
                "cachemod",
                "1.0.0",
                "1.21.1",
                "# CacheMod\n\n## Chrono Beacon\n\nPlace a Chrono Beacon above emerald blocks to accelerate nearby crops.",
                BASE_TIME_MS);
        cache.putPage("github", readmeApiUrl, "1.0.0", "1.21.1", cachedReadme, 3600L);

        ExternalKnowledgeLookupDescriptor desc = new ExternalKnowledgeLookupDescriptor(
                "BLOCK", "cachemod:chrono_beacon", "cachemod", "Chrono Beacon", "",
                "cachemod", "CacheMod", "1.0.0", "1.21.1", "neoforge",
                List.of("https://github.com/cacheorg/CacheMod"), "CONFIRMED");
        RetrievalRequest req = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION, "chrono beacon crops", desc, "1.0.0", "1.21.1", 1);

        // 1. Uncached contents/docs hits TIMEOUT -> serves cached README with 0 /readme network calls!
        AtomicInteger timeoutCalls = new AtomicInteger(0);
        AtomicInteger readmeNetworkCalls = new AtomicInteger(0);
        ExternalHttpTransport timeoutTransport = (uri, ip, headers, connectMs, readMs, maxBytes, tok) -> {
            if (uri.getPath().endsWith("/readme")) {
                readmeNetworkCalls.incrementAndGet();
            }
            timeoutCalls.incrementAndGet();
            throw new ExternalHttpTransport.TransportFailureException(
                    ExternalHttpTransport.FailureKind.TIMEOUT, "simulated_timeout");
        };
        SafeExternalHttpClient timeoutClient = new SafeExternalHttpClient(
                timeoutTransport, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 0L);
        GitHubSourceAdapter timeoutAdapter = new GitHubSourceAdapter(timeoutClient, cache, clock);

        GitHubSourceAdapter.AdapterOutcome timeoutOut = timeoutAdapter.retrieve(
                "https://github.com/cacheorg/CacheMod", req, 1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
        assertEquals(1, timeoutOut.documents().size(),
                "Cached README must be served when uncached contents/docs hits TIMEOUT");
        assertTrue(timeoutOut.documents().get(0).excerpt().contains("accelerate nearby crops"));
        assertEquals(FetchOutcome.Status.TIMEOUT, timeoutOut.failureStatus());
        assertEquals(1, timeoutCalls.get());
        assertEquals(0, readmeNetworkCalls.get(), "Serving cached README must make 0 network calls");

        // 2. Uncached contents/docs hits REQUEST_BUDGET_EXCEEDED -> serves cached README with 0 network calls!
        AtomicInteger budgetTransportCalls = new AtomicInteger(0);
        ExternalHttpTransport neverCalledTransport = (uri, ip, headers, connectMs, readMs, maxBytes, tok) -> {
            budgetTransportCalls.incrementAndGet();
            throw new AssertionError("Transport must not be called when request budget is 0");
        };
        ExternalFetchClient exhaustedClient = new SafeExternalHttpClient(
                neverCalledTransport, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 0L)
                .withRequestBudget(0);
        GitHubSourceAdapter budgetAdapter = new GitHubSourceAdapter(exhaustedClient, cache, clock);

        GitHubSourceAdapter.AdapterOutcome budgetOut = budgetAdapter.retrieve(
                "https://github.com/cacheorg/CacheMod", req, 1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
        assertEquals(1, budgetOut.documents().size(),
                "Cached README must be served when contents/docs hits REQUEST_BUDGET_EXCEEDED");
        assertTrue(budgetOut.documents().get(0).excerpt().contains("accelerate nearby crops"));
        assertEquals(FetchOutcome.Status.REQUEST_BUDGET_EXCEEDED, budgetOut.failureStatus());
        assertEquals(0, budgetTransportCalls.get());

        // 3. CANCELLED during contents/docs MUST abort immediately and NEVER serve cached README!
        ManualCancellationToken cancelToken = new ManualCancellationToken();
        ExternalHttpTransport cancelTransport = (uri, ip, headers, connectMs, readMs, maxBytes, tok) -> {
            cancelToken.cancel("player_cancelled");
            throw new ExternalHttpTransport.TransportFailureException(
                    ExternalHttpTransport.FailureKind.CANCELLED, "cancelled");
        };
        SafeExternalHttpClient cancelClient = new SafeExternalHttpClient(
                cancelTransport, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 0L);
        GitHubSourceAdapter cancelAdapter = new GitHubSourceAdapter(cancelClient, cache, clock);

        GitHubSourceAdapter.AdapterOutcome cancelOut = cancelAdapter.retrieve(
                "https://github.com/cacheorg/CacheMod", req, 1, BASE_TIME_MS + 6_000L, cancelToken);
        assertEquals(FetchOutcome.Status.CANCELLED, cancelOut.failureStatus());
        assertTrue(cancelOut.documents().isEmpty(),
                "CANCELLED must return immediately without serving cached README");
    }

    @Test
    void mediaWikiNonStandardModLandingUrlTriesSubjectFirstAndFallsBackToGenericHtmlLinkFollow(
            @TempDir Path tempDir) throws Exception {
        String directMinerHtml = """
                <html><head><title>Digital Miner - MyMod Wiki</title></head><body><main>
                <h1>Digital Miner</h1>
                <p>The Digital Miner extracts filtered ores automatically using configurable radius filters.</p>
                </main></body></html>
                """;
        String modLandingHtml = """
                <html><head><title>MyMod Wiki</title></head><body><main>
                <h1>MyMod Documentation</h1>
                <p>Welcome to MyMod official wiki hub.</p>
                <ul><li><a href="/wiki/Machines/Digital_Miner">Digital Miner</a></li></ul>
                </main></body></html>
                """;
        String nestedMinerHtml = """
                <html><head><title>Digital Miner - Machines</title></head><body><main>
                <h1>Digital Miner</h1>
                <p>The Digital Miner supports Silk Touch mode and tag-based ore filtering.</p>
                </main></body></html>
                """;

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            if ("wiki.direct.example".equals(req.host())) {
                if ("/wiki/Digital_Miner".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", directMinerHtml);
                    return;
                }
                if ("/wiki/MyMod".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", modLandingHtml);
                    return;
                }
            }
            if ("wiki.fallback.example".equals(req.host())) {
                if ("/wiki/MyMod".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", modLandingHtml);
                    return;
                }
                if ("/wiki/Machines/Digital_Miner".equals(req.path())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", nestedMinerHtml);
                    return;
                }
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("b2_b3_mod_landing_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. Non-standard landing URL https://wiki.direct.example/wiki/MyMod tries /wiki/Digital_Miner FIRST!
            ExternalKnowledgeLookupDescriptor directDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "mymod:digital_miner", "mymod", "Digital Miner", "",
                    "mymod", "MyMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://wiki.direct.example/wiki/MyMod"), "CONFIRMED");
            RetrievalResponse directRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "digital miner", directDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, directRes.status());
            assertEquals("https://wiki.direct.example/wiki/Digital_Miner", directRes.documents().get(0).sourceUrl());
            assertEquals(1, stub.countForPath("wiki.direct.example", "/wiki/Digital_Miner"));
            assertEquals(0, stub.countForPath("wiki.direct.example", "/wiki/MyMod"),
                    "Non-matching landing URL /wiki/MyMod must NOT be tried ahead of /wiki/Digital_Miner");

            // 2. When /wiki/Digital_Miner returns 404, cleanly falls back to GenericHtmlDocAdapter on /wiki/MyMod
            //    and follows the link to /wiki/Machines/Digital_Miner!
            ExternalKnowledgeLookupDescriptor fallbackDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "mymod:digital_miner", "mymod", "Digital Miner", "",
                    "mymod", "MyMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://wiki.fallback.example/wiki/MyMod"), "CONFIRMED");
            RetrievalResponse fallbackRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "digital miner silk touch", fallbackDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, fallbackRes.status());
            assertEquals("https://wiki.fallback.example/wiki/Machines/Digital_Miner",
                    fallbackRes.documents().get(0).sourceUrl());
            assertTrue(fallbackRes.documents().get(0).excerpt().contains("Silk Touch"));
            assertEquals(1, stub.countForPath("wiki.fallback.example", "/wiki/Digital_Miner"));
            assertEquals(1, stub.countForPath("wiki.fallback.example", "/wiki/MyMod"));
            assertEquals(1, stub.countForPath("wiki.fallback.example", "/wiki/Machines/Digital_Miner"));
        }
    }

    private static ExternalKnowledgeSettings enabledSettings(Path tempDir) {
        return new ExternalKnowledgeSettings(
                () -> tempDir.resolve("aria-external-knowledge.json"),
                k -> null,
                k -> null);
    }

    private static String buildMultiSectionMarkdown(
            String modTitle, String mcVerLine, String modVerLine, String targetSection, String targetParagraph) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(modTitle).append("\n\n");
        sb.append(mcVerLine).append(" | ").append(modVerLine).append("\n\n");
        sb.append("## Installation\n\n");
        for (int i = 0; i < 15; i++) {
            sb.append("Download the jar file from the official releases tab and drop it into the mods folder before launching. ");
        }
        sb.append("\n\n## Contributing & License\n\n");
        for (int i = 0; i < 15; i++) {
            sb.append("Permission is hereby granted under MIT License; pull requests and issue tracker reports are welcome. ");
        }
        sb.append("\n\n## ").append(targetSection).append("\n\n");
        sb.append(targetParagraph).append("\n\n");
        sb.append("## Changelog\n\n");
        for (int i = 0; i < 15; i++) {
            sb.append("Fixed minor rendering glitches in older builds and improved localization files for multiple regions. ");
        }
        return sb.toString();
    }

    private static String buildRealisticLargeHtmlPage(
            String title, String versionLine, String targetHeading, String targetBody, String secondHopHref) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head><title>").append(title).append("</title></head><body>");
        sb.append("<header><nav>Skip to content | Navigation Menu | Home | Sign in | Create account</nav></header>");
        sb.append("<aside>Table of Contents | Join our Discord | Support us on Patreon</aside>");
        sb.append("<main>");
        sb.append("<h1>").append(title).append("</h1>");
        sb.append("<p>").append(versionLine).append("</p>");
        sb.append("<h2>Lore & World Generation</h2><p>");
        for (int i = 0; i < 30; i++) {
            sb.append("Ancient meteor craters occasionally form across mountain peaks and cold plains during chunk generation. ");
        }
        sb.append("</p>");
        sb.append("<h2>Cosmetic Blocks & Decorations</h2><p>");
        for (int i = 0; i < 30; i++) {
            sb.append("Starlight lanterns and polished meteor bricks provide decorative illumination for player bases. ");
        }
        sb.append("</p>");
        sb.append("<h2>").append(targetHeading).append("</h2>");
        sb.append("<p>").append(targetBody).append("</p>");
        sb.append("<p>See also <a href=\"").append(secondHopHref).append("\">Stellar Furnace Catalyst Deep Dive</a>.</p>");
        sb.append("<h2>History</h2><p>Added in Minecraft 1.18.2. Updated textures in 1.19.4.</p>");
        sb.append("</main><footer>Privacy Policy | Cookie Policy | All rights reserved</footer></body></html>");
        return sb.toString();
    }
}
