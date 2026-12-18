package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests all 3 retrieval operations ({@link OperationKind#LOOKUP_MOD_DOCUMENTATION},
 * {@link OperationKind#SEARCH_GAMEPLAY_KNOWLEDGE}, {@link OperationKind#RETRIEVE_PUBLIC_GUIDE}),
 * brand-new unseen mods ({@code chronoweave} / {@code starforge}) with zero hardcoding in
 * {@code src/main}, Modrinth body/description exclusion, unconfirmed Modrinth fallback,
 * 1-hop same-site link limit, multi-thousand-word {@link PassageSelector} quality, and version
 * preservation.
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
                + "Built for Minecraft 1.21.1 (ChronoWeave v2.4.0).\n\n"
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
            assertFalse(response.documents().isEmpty());
            assertTrue(response.documents().size() <= 2);

            for (ExternalDocumentEvidence doc : response.documents()) {
                assertTrue(doc.untrusted(), "External document MUST always have untrusted=true");
                assertTrue(doc.excerpt().length() <= ExternalDocumentEvidence.MAX_EXCERPT_CHARS);
                assertFalse(doc.excerpt().contains(MODRINTH_BODY_SENTINEL), "Modrinth body MUST NEVER leak");
                assertFalse(doc.excerpt().contains(MODRINTH_DESC_SENTINEL), "Modrinth description MUST NEVER leak");
                assertFalse(doc.title().contains(MODRINTH_BODY_SENTINEL));
                assertFalse(doc.sourceUrl().contains("modrinth.com"));
            }

            ExternalDocumentEvidence primary = response.documents().get(0);
            assertTrue(primary.excerpt().contains("Temporal Loom") || primary.excerpt().contains("FE"),
                    "Expected relevant Temporal Loom excerpt, got: " + primary.excerpt());
            assertEquals("1.21.1", primary.minecraftVersion());
            assertEquals("2.4.0", primary.modVersion());
            assertFalse(primary.versionMismatchPossible());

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
    void searchGameplayKnowledgeSupportsVanillaEnVanillaZhFallbackAndModdedMediaWiki(
            @TempDir Path tempDir) throws Exception {
        String enExtract = "A redstone comparator is a block that can produce an output signal from its front "
                + "by reading chests, lecterns, beehives and similar blocks.\n\n"
                + "== Usage ==\n\n"
                + "=== Subtract signal strength ===\n\n"
                + "Right-clicking a redstone comparator toggles its front torch on, placing it in subtraction mode. "
                + "In subtraction mode, the output strength equals max(rear - max(left, right), 0).\n\n"
                + "== History ==\n\nAdded in Java Edition 1.5.\n";
        String zhExtract = "红石比较器是一种用于红石电路的方块。\n\n"
                + "== 用法 ==\n\n"
                + "右击红石比较器可切换前端火把点亮，进入减法模式：输出信号强度等于后端输入减去左右两侧最大输入值。\n";
        String modWikiExtract = "The Starforge Stellar Condenser harvests ambient starlight at night.\n\n"
                + "== Mechanics ==\n\n"
                + "Build a 3x3 Obsidian Prism ring around the Stellar Condenser with unobstructed sky access. "
                + "Pipe Liquid Starlight out from the bottom port into an Astral Storage Tank.\n";

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /api.php\nAllow: /w/api.php\n");
                return;
            }
            if ("minecraft.wiki".equals(req.host()) && "/api.php".equals(req.path())) {
                if (req.rawQuery().contains("list=search")) {
                    String json = "{\"batchcomplete\":\"\",\"query\":{\"search\":[{\"title\":\"Redstone Comparator\"}]}}";
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                } else {
                    String json = "{\"batchcomplete\":\"\",\"query\":{\"pages\":{\"101\":{\"pageid\":101,\"title\":\"Redstone Comparator\",\"extract\":"
                            + jsonQuote(enExtract) + "}}}}";
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                }
                return;
            }
            if ("zh.minecraft.wiki".equals(req.host()) && "/api.php".equals(req.path())) {
                // Return hit for 红石比较器, empty for 附魔台 to test ZH->EN fallback!
                if (req.rawQuery().contains("list=search")) {
                    if (req.rawQuery().contains("%E7%BA%A2%E7%9F%B3")) {
                        String json = "{\"batchcomplete\":\"\",\"query\":{\"search\":[{\"title\":\"红石比较器\"}]}}";
                        LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                    } else {
                        String json = "{\"batchcomplete\":\"\",\"query\":{\"search\":[]}}";
                        LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                    }
                } else {
                    String json = "{\"batchcomplete\":\"\",\"query\":{\"pages\":{\"202\":{\"pageid\":202,\"title\":\"红石比较器\",\"extract\":"
                            + jsonQuote(zhExtract) + "}}}}";
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                }
                return;
            }
            if ("wiki.starforge.example".equals(req.host()) && "/w/api.php".equals(req.path())) {
                if (req.rawQuery().contains("list=search")) {
                    String json = "{\"batchcomplete\":\"\",\"query\":{\"search\":[{\"title\":\"Stellar Condenser\"}]}}";
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                } else {
                    String json = "{\"batchcomplete\":\"\",\"query\":{\"pages\":{\"303\":{\"pageid\":303,\"title\":\"Stellar Condenser\",\"extract\":"
                            + jsonQuote(modWikiExtract) + "}}}}";
                    LoopbackStubHttpTransport.sendText(ex, 200, "application/json; charset=utf-8", json);
                }
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "application/json", "{\"error\":\"not_found\"}");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. Vanilla EN -> minecraft.wiki
            RetrievalResponse enRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "redstone comparator subtract mode", null, "", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, enRes.status());
            assertEquals(1, enRes.documents().size());
            assertTrue(enRes.documents().get(0).sourceUrl().startsWith("https://minecraft.wiki/wiki/"));
            assertTrue(enRes.documents().get(0).excerpt().contains("subtraction mode"));
            // Page has no current-version stamp ("Added in Java Edition 1.5" is under History -> must stay empty!)
            assertEquals("", enRes.documents().get(0).minecraftVersion());

            // 2. Vanilla ZH -> zh.minecraft.wiki
            RetrievalResponse zhRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "红石比较器 减法模式", null, "", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, zhRes.status());
            assertTrue(zhRes.documents().get(0).sourceUrl().startsWith("https://zh.minecraft.wiki/wiki/"));
            assertTrue(zhRes.documents().get(0).excerpt().contains("减法模式"));

            // 3. Vanilla ZH miss -> clean fallback to EN minecraft.wiki
            ExternalKnowledgeLookupDescriptor comparatorDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "比较器", "", "minecraft", "Minecraft",
                    "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalResponse zhFallbackRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "附魔比较器怎么减法", comparatorDesc, "", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, zhFallbackRes.status());
            assertTrue(zhFallbackRes.documents().get(0).sourceUrl().startsWith("https://minecraft.wiki/wiki/"));

            // 4. Modded SEARCH_GAMEPLAY_KNOWLEDGE on brand-new unseen mod "starforge" (MediaWiki /w/api.php)
            ExternalKnowledgeLookupDescriptor starforgeDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK",
                    "starforge:stellar_condenser",
                    "starforge",
                    "Stellar Condenser",
                    "block.starforge.stellar_condenser",
                    "starforge",
                    "StarForge",
                    "1.3.0",
                    "1.21.1",
                    "neoforge",
                    List.of("https://wiki.starforge.example/wiki/Main_Page"),
                    "CONFIRMED");
            RetrievalResponse modRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "stellar condenser starlight pipe", starforgeDesc, "1.3.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, modRes.status());
            assertTrue(modRes.documents().get(0).sourceUrl().startsWith("https://wiki.starforge.example/wiki/"));
            assertTrue(modRes.documents().get(0).excerpt().contains("Obsidian Prism"));
            assertEquals("", modRes.documents().get(0).minecraftVersion(), "Unstamped page MUST report empty version");

            stub.assertAllRequestsHygiene();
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
            // Modrinth returns a project with matching slug, BUT wrong loader (fabric), wrong MC (1.18.2),
            // and unrelated wiki URL -> MUST NOT be confirmed!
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
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal spindle energy", desc, "2.4.0", "1.21.1", 2),
                    CancellationToken.NONE);

            assertEquals(RetrievalStatus.OK, res.status());
            assertEquals(1, res.documents().size());
            assertEquals("https://docs.chronoweave.example/official", res.documents().get(0).sourceUrl());
            assertTrue(res.documents().get(0).excerpt().contains("Chrono Pulse"));
            assertEquals("", res.documents().get(0).minecraftVersion());
            assertEquals("", res.documents().get(0).modVersion());

            // Unconfirmed Modrinth URLs MUST NEVER be fetched!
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
                    OperationKind.LOOKUP_MOD_DOCUMENTATION, "aether capacitor power storage", desc, "2.4.0", "1.21.1", 1);

            GitHubSourceAdapter.AdapterOutcome outcome = adapter.retrieve(
                    "https://github.com/chronodev/ChronoWeave/wiki", req, 1, BASE_TIME_MS + 6_000L, CancellationToken.NONE);
            assertEquals(1, outcome.documents().size());
            assertTrue(outcome.documents().get(0).sourceUrl().contains("/wiki/Aether-Capacitor"));
            assertTrue(outcome.documents().get(0).excerpt().contains("4,000,000 FE"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void vanillaAndModdedMediaWikiFallBackStrictlyRobotsCompliantWhenApiPhpIsDisallowed(
            @TempDir Path tempDir) throws Exception {
        String mcWikiRobots = "User-Agent: *\nDisallow: /*api.php\nDisallow: /*rest.php/\nDisallow: /*?action=\n";
        String enArticleHtml = "<html><head><title>Redstone Comparator - Minecraft Wiki</title></head><body><main>"
                + "<h1>Redstone Comparator</h1><h2>Usage</h2>"
                + "<p>In subtraction mode, the redstone comparator outputs max(rear - max(left, right), 0).</p>"
                + "</main></body></html>";
        String zhArticleHtml = "<html><head><title>红石比较器 - Minecraft Wiki</title></head><body><main>"
                + "<h1>红石比较器</h1><h2>用法</h2>"
                + "<p>右击红石比较器点亮前端火把即可进入减法模式。</p>"
                + "</main></body></html>";
        String modArticleHtml = "<html><head><title>Stellar Condenser - StarForge Wiki</title></head><body><main>"
                + "<h1>Stellar Condenser</h1><h2>Mechanics</h2>"
                + "<p>Place an Obsidian Prism ring around the Stellar Condenser to harvest starlight.</p>"
                + "</main></body></html>";

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                if ("blocked-all.wiki".equals(req.host())) {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-Agent: *\nDisallow: /\n");
                } else {
                    LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", mcWikiRobots);
                }
                return;
            }
            if ("minecraft.wiki".equals(req.host()) && "/w/Redstone_Comparator".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", enArticleHtml);
                return;
            }
            if ("zh.minecraft.wiki".equals(req.host())
                    && "/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", zhArticleHtml);
                return;
            }
            if ("wiki.starforge.example".equals(req.host()) && "/w/Stellar_Condenser".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html; charset=utf-8", modArticleHtml);
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("robots_fallback_cache"), clock, 64, 2 * 1024 * 1024L);
            RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            // 1. Finding #1(b) EN: minecraft.wiki/api.php blocked by robots.txt -> falls back to /w/Redstone_Comparator
            ExternalKnowledgeLookupDescriptor enDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "Redstone Comparator", "",
                    "minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalResponse enRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "redstone comparator subtract mode", enDesc, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, enRes.status());
            assertEquals(0, stub.countForPath("minecraft.wiki", "/api.php"), "Must NEVER bypass robots.txt on /api.php");
            assertEquals(1, stub.countForPath("minecraft.wiki", "/w/Redstone_Comparator"));
            assertTrue(enRes.documents().get(0).excerpt().contains("subtraction mode"));

            // 2. Finding #1(b) ZH: zh.minecraft.wiki/api.php blocked -> falls back to /w/<UTF-8 encoded title> (no double-encoding!)
            ExternalKnowledgeLookupDescriptor zhDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "红石比较器", "",
                    "minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalResponse zhRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "红石比较器 减法模式", zhDesc, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, zhRes.status());
            assertEquals(0, stub.countForPath("zh.minecraft.wiki", "/api.php"));
            assertEquals(1, stub.countForPath("zh.minecraft.wiki", "/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8"));
            assertTrue(zhRes.documents().get(0).excerpt().contains("减法模式"));

            // 3. Finding #1(b) 404 on /w/ fallback -> honest NO_RESULTS
            RetrievalResponse missingRes = service.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "Nonexistent_Block_99999", null, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.NO_RESULTS, missingRes.status());

            // 4. Finding #1(a) Modded MediaWiki with Disallow: /*api.php -> falls back to declared HTML URL
            ExternalKnowledgeLookupDescriptor modDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "starforge:stellar_condenser", "starforge", "Stellar Condenser", "",
                    "starforge", "StarForge", "1.3.0", "1.21.1", "neoforge",
                    List.of("https://wiki.starforge.example/w/Stellar_Condenser"), "CONFIRMED");
            RetrievalResponse modRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "stellar condenser starlight", modDesc, "1.3.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, modRes.status());
            assertEquals(0, stub.countForPath("wiki.starforge.example", "/w/api.php"));
            assertEquals(0, stub.countForPath("wiki.starforge.example", "/api.php"));
            assertEquals(1, stub.countForPath("wiki.starforge.example", "/w/Stellar_Condenser"));
            assertTrue(modRes.documents().get(0).excerpt().contains("Obsidian Prism"));

            // 5. Finding #1(a) When HTML fallback is ALSO disallowed by robots.txt -> honest DISABLED_BY_POLICY (0 article hits)
            ExternalKnowledgeLookupDescriptor blockedDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "blockedmod:item", "blockedmod", "Blocked Item", "",
                    "blockedmod", "BlockedMod", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://blocked-all.wiki/w/Blocked_Item"), "CONFIRMED");
            RetrievalResponse blockedRes = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "blocked item", blockedDesc, "1.0.0", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, blockedRes.status());
            assertEquals(0, stub.countForPath("blocked-all.wiki", "/w/Blocked_Item"));
            stub.assertAllRequestsHygiene();
        }

        // 6. Finding #1(b) Vanilla minecraft.wiki when BOTH /api.php AND /w/ are disallowed -> DISABLED_BY_POLICY, 0 hits to /w/
        try (LoopbackStubHttpTransport blockedVanillaStub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-Agent: *\nDisallow: /\n");
                return;
            }
            LoopbackStubHttpTransport.sendText(ex, 200, "text/html", "<html><body>MUST NEVER HIT</body></html>");
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            ExternalKnowledgeDiskCache cache = new ExternalKnowledgeDiskCache(
                    () -> tempDir.resolve("vanilla_all_blocked_cache"), clock, 16, 1024 * 1024L);
            RouteBExternalKnowledgeService blockedVanillaSvc = RouteBExternalKnowledgeService.createWithTransport(
                    enabledSettings(tempDir), blockedVanillaStub, LoopbackStubHttpTransport.publicDnsForAllHosts(), cache, clock, 6_000L, 0L);

            ExternalKnowledgeLookupDescriptor enDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "minecraft:comparator", "minecraft", "Redstone Comparator", "",
                    "minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", List.of(), "CONFIRMED");
            RetrievalResponse blockedVanillaRes = blockedVanillaSvc.retrieve(
                    new RetrievalRequest(OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE, "redstone comparator", enDesc, "", "1.21.1", 1),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.DISABLED_BY_POLICY, blockedVanillaRes.status());
            assertEquals(0, blockedVanillaStub.countForPath("minecraft.wiki", "/api.php"));
            assertEquals(0, blockedVanillaStub.countForPath("minecraft.wiki", "/w/Redstone_Comparator"));
            blockedVanillaStub.assertAllRequestsHygiene();
        }
    }

    @Test
    void declaredModrinthUrlNeverFetchesModrinthHtmlAndMultiTenantWikiGgIsolationAndCacheMaxDocs(
            @TempDir Path tempDir) throws Exception {
        String modrinthHtmlSentinel = "<html><body><p>MODRINTH_HTML_PAGE_BODY_NEVER_FETCH_77112</p></body></html>";
        String ghReadme = "# ChronoWeave Alt\n\n## Loom Power\n\nAttach a Kinetic Dynamo to power the Temporal Loom.\n";
        String ghDoc = "# Loom Upgrades\n\nInstall Speed Matrix upgrades inside the Temporal Loom upgrade slot.\n";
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
                        [{"name":"loom.md","path":"docs/loom.md","type":"file",
                          "download_url":"https://raw.githubusercontent.com/chronodev/ChronoWeaveAlt/main/docs/loom.md",
                          "html_url":"https://github.com/chronodev/ChronoWeaveAlt/blob/main/docs/loom.md"}]
                        """;
                LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github+json", listJson);
                return;
            }
            if ("raw.githubusercontent.com".equals(req.host())
                    && "/chronodev/ChronoWeaveAlt/main/docs/loom.md".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", ghDoc);
                return;
            }
            if ("api.github.com".equals(req.host()) && "/repos/chronodev/ChronoWeaveAlt/readme".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "application/vnd.github.raw+json", ghReadme);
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

            // 1. Finding #2: declaredUrls = https://modrinth.com/mod/chronoweave-alt -> 0 hits to modrinth.com HTML,
            //    uses slug hint to resolve via api.modrinth.com, returns ONLY GitHub docs!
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

            // 2. Finding #7 (maxDocuments in query cache key): requesting maxDocuments=2 for same query returns 2 docs!
            RetrievalResponse resMax2 = service.retrieve(
                    new RetrievalRequest(OperationKind.LOOKUP_MOD_DOCUMENTATION, "temporal loom power upgrades", modrinthDeclaredDesc, "2.4.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, resMax2.status());
            assertEquals(2, resMax2.documents().size(), "Cache key must include maxDocuments so 2-doc request isn't capped by 1-doc entry");

            // 3. Finding #3: GenericHtmlDocAdapter on moda.wiki.gg MUST NOT follow links to modb.wiki.gg or modb.miraheze.org!
            ExternalKnowledgeLookupDescriptor wikiGgDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "moda:temporal_loom", "moda", "Temporal Loom", "",
                    "moda", "ModA", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://moda.wiki.gg/wiki/Home"), "CONFIRMED");
            RetrievalResponse wikiGgRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "temporal loom", wikiGgDesc, "1.0.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, wikiGgRes.status());
            assertEquals(0, stub.countForHost("modb.wiki.gg"), "Cross-tenant wiki.gg link MUST NEVER be followed");
            assertEquals(0, stub.countForHost("modb.miraheze.org"), "Cross-tenant miraheze.org link MUST NEVER be followed");

            // 3b. Finding #3: GenericHtmlDocAdapter on a.miraheze.org MUST NOT follow links to b.miraheze.org!
            ExternalKnowledgeLookupDescriptor mirahezeDesc = new ExternalKnowledgeLookupDescriptor(
                    "BLOCK", "modm:temporal_loom", "modm", "Temporal Loom", "",
                    "modm", "ModM", "1.0.0", "1.21.1", "neoforge",
                    List.of("https://a.miraheze.org/wiki/Home"), "CONFIRMED");
            RetrievalResponse mirahezeRes = service.retrieve(
                    new RetrievalRequest(OperationKind.RETRIEVE_PUBLIC_GUIDE, "temporal loom", mirahezeDesc, "1.0.0", "1.21.1", 2),
                    CancellationToken.NONE);
            assertEquals(RetrievalStatus.OK, mirahezeRes.status());
            assertEquals(0, stub.countForHost("b.miraheze.org"), "Cross-tenant a.miraheze.org -> b.miraheze.org MUST NEVER be followed");

            // 4. Finding #7 (ModrinthIdentityResolver no redundant /v2/project/{id} lookup after unconfirmed slug)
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

    private static String jsonQuote(String raw) {
        String escaped = raw.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
        return "\"" + escaped + "\"";
    }
}
