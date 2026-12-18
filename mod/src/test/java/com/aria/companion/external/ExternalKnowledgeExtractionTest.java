package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.ExternalHttpTransport.TransportResponse;
import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedDocument;
import com.aria.companion.external.TextAndHtmlExtractor.ExtractedLink;
import com.aria.companion.external.TextAndHtmlExtractor.PageVersionHints;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive extraction, bounding, HTML correctness, MediaWiki main-content, B1 response-limit,
 * and B8 explicit-version tests (A1, A2, A3, B1, B8).
 *
 * <p>Uses only {@code b37e4d6}-compatible public APIs so every test compiles against the baseline
 * commit, fails on baseline defects, and passes on the fixed implementation.
 */
class ExternalKnowledgeExtractionTest {

    private static final int MAX_TEXT_BYTES = 1_048_576;
    private static final int MAX_STRICT_BYTES = 262_144;
    private static final long BASE_TIME_MS = 1_797_552_000_000L;
    private static final URI BASE_URI = URI.create("https://wiki.fictional-test.example/w/Index");

    // -------------------------------------------------------------------------
    // A1: Bounded O(n) time at full 1 MiB content-type limits + truncated HTML
    // -------------------------------------------------------------------------

    @Test
    void a1LinearTimeOnAllPathologicalOneMegabyteInputsAndTruncatedHtml() {
        // Warm up classes/JIT on tiny inputs so cold classloading does not skew timing
        TextAndHtmlExtractor.extractHtml("<main><p>warmup</p></main>", BASE_URI);
        TextAndHtmlExtractor.extractMarkdown("# warmup\n\n[link](/a)", BASE_URI);
        TextAndHtmlExtractor.extractPlainText("== warmup ==\ntext", "warmup", BASE_URI, "", "");

        // 1. extractMarkdown("a" + "\n".repeat(n) + "b")
        String mdNewlines = "a" + "\n".repeat(MAX_TEXT_BYTES - 2) + "b";
        ExtractedDocument mdNlDoc = assertUnderOneSecond("extractMarkdown(newlines)",
                () -> TextAndHtmlExtractor.extractMarkdown(mdNewlines, BASE_URI));
        assertTrue(mdNlDoc.text().contains("a") && mdNlDoc.text().contains("b"));

        // 2. extractMarkdown("# a" + " ".repeat(n) + "b")
        String mdHeadingSpaces = "# a" + " ".repeat(MAX_TEXT_BYTES - 4) + "b";
        ExtractedDocument mdSpDoc = assertUnderOneSecond("extractMarkdown(heading spaces)",
                () -> TextAndHtmlExtractor.extractMarkdown(mdHeadingSpaces, BASE_URI));
        assertTrue(mdSpDoc.text().contains("a b"), "Expected collapsed heading, got: " + mdSpDoc.text());

        // 3. extractPlainText("a" + "\n".repeat(n) + "a")
        String plainNewlines = "a" + "\n".repeat(MAX_TEXT_BYTES - 2) + "a";
        ExtractedDocument plainDoc = assertUnderOneSecond("extractPlainText(newlines)",
                () -> TextAndHtmlExtractor.extractPlainText(plainNewlines, "Plain", BASE_URI, "", ""));
        assertTrue(plainDoc.text().contains("a"));

        // 4. extractHtml("<a ".repeat(n))
        String unclosedAnchor = "<a ".repeat(MAX_TEXT_BYTES / 3);
        assertUnderOneSecond("extractHtml('<a '.repeat)",
                () -> TextAndHtmlExtractor.extractHtml(unclosedAnchor, BASE_URI));

        // 5. extractHtml("<".repeat(n))
        String manyLt = "<".repeat(MAX_TEXT_BYTES);
        assertUnderOneSecond("extractHtml('<'.repeat)",
                () -> TextAndHtmlExtractor.extractHtml(manyLt, BASE_URI));

        // 6. extractHtml("<a href=x>".repeat(n))
        String unclosedHrefAnchors = "<a href=x>".repeat(MAX_TEXT_BYTES / 10);
        assertUnderOneSecond("extractHtml('<a href=x>'.repeat)",
                () -> TextAndHtmlExtractor.extractHtml(unclosedHrefAnchors, BASE_URI));

        // 7. extractHtml("<!--".repeat(n))
        String unclosedComments = "<!--".repeat(MAX_TEXT_BYTES / 4);
        ExtractedDocument commentDoc = assertUnderOneSecond("extractHtml('<!--'.repeat)",
                () -> TextAndHtmlExtractor.extractHtml(unclosedComments, BASE_URI));
        assertEquals("", commentDoc.text());

        // 8. extractHtml("<title>".repeat(n))
        String unclosedTitles = "<title>".repeat(MAX_TEXT_BYTES / 7);
        ExtractedDocument titleDoc = assertUnderOneSecond("extractHtml('<title>'.repeat)",
                () -> TextAndHtmlExtractor.extractHtml(unclosedTitles, BASE_URI));
        assertEquals("", titleDoc.text());

        // 9. extractMarkdown("[".repeat(n))
        String manyOpenBrackets = "[".repeat(MAX_TEXT_BYTES);
        assertUnderOneSecond("extractMarkdown('['.repeat)",
                () -> TextAndHtmlExtractor.extractMarkdown(manyOpenBrackets, BASE_URI));

        // 10. extractMarkdown("![".repeat(n))
        String manyImgOpen = "![".repeat(MAX_TEXT_BYTES / 2);
        assertUnderOneSecond("extractMarkdown('!['.repeat)",
                () -> TextAndHtmlExtractor.extractMarkdown(manyImgOpen, BASE_URI));

        // 11. Truncated HTML ending mid-tag, mid-script, mid-style, mid-comment
        String midTag = "<main><p>Kept before truncation.</p><div class=\"unclosed-attr";
        ExtractedDocument midTagDoc = assertUnderOneSecond("extractHtml(mid-tag)",
                () -> TextAndHtmlExtractor.extractHtml(midTag, BASE_URI));
        assertEquals("Kept before truncation.", midTagDoc.text());

        String midScript = "<main><p>Safe body text.</p><script>for(var i=0;i<10;i++){alert(i)";
        ExtractedDocument midScriptDoc = assertUnderOneSecond("extractHtml(mid-script)",
                () -> TextAndHtmlExtractor.extractHtml(midScript, BASE_URI));
        assertEquals("Safe body text.", midScriptDoc.text());
        assertFalse(midScriptDoc.text().contains("alert"));

        String midComment = "<main><p>Visible line.</p><!-- unclosed comment payload";
        ExtractedDocument midCommentDoc = assertUnderOneSecond("extractHtml(mid-comment)",
                () -> TextAndHtmlExtractor.extractHtml(midComment, BASE_URI));
        assertEquals("Visible line.", midCommentDoc.text());

        String midStyle = "<main><p>Styled text.</p><style>body > p { color: red;";
        ExtractedDocument midStyleDoc = assertUnderOneSecond("extractHtml(mid-style)",
                () -> TextAndHtmlExtractor.extractHtml(midStyle, BASE_URI));
        assertEquals("Styled text.", midStyleDoc.text());

        String midEntity = "<main><p>Trailing entity &amp";
        ExtractedDocument midEntityDoc = assertUnderOneSecond("extractHtml(mid-entity)",
                () -> TextAndHtmlExtractor.extractHtml(midEntity, BASE_URI));
        assertEquals("Trailing entity &amp", midEntityDoc.text());
    }

    @Test
    void a1AuditRegressionPathologicalInputsAndSingleUnclosedQuoteRecovery() {
        // Warm up JIT on tiny inputs
        TextAndHtmlExtractor.extractHtml("<main><p>warmup</p></main>", BASE_URI);
        TextAndHtmlExtractor.extractMarkdown("# warmup\n\n[link](/a)", BASE_URI);

        // 1a. findTagEnd: quoted '>' with balanced quotes and zero unquoted '>'
        String quotedGtBalanced = "<a'>'".repeat(200_000);
        assertUnderBudget("extractHtml(\"<a'>'\".repeat(200_000))", 1_000L,
                () -> TextAndHtmlExtractor.extractHtml(quotedGtBalanced, BASE_URI));

        // 1b. findTagEnd: quoted '>' ending with trailing unclosed quote
        String quotedGtTrailingUnclosed = "<a'>'".repeat(200_000) + "\"";
        assertUnderBudget("extractHtml(\"<a'>'\".repeat(200_000) + '\"')", 1_000L,
                () -> TextAndHtmlExtractor.extractHtml(quotedGtTrailingUnclosed, BASE_URI));

        // 1c. Single unclosed quote recovery in malformed real HTML still extracts following body
        ExtractedDocument unclosedSingleQuote = TextAndHtmlExtractor.extractHtml(
                "<a title=\"oops>x</a><p>Body</p>", BASE_URI);
        assertTrue(unclosedSingleQuote.text().contains("Body"),
                "Single unclosed quote must recover and extract 'Body', got: " + unclosedSingleQuote.text());
        ExtractedDocument unclosedWithLaterQuotedTag = TextAndHtmlExtractor.extractHtml(
                "<a title=\"oops>x</a><p class=\"lead\">Body</p>", BASE_URI);
        assertTrue(unclosedWithLaterQuotedTag.text().contains("Body"),
                "Single unclosed quote followed by quoted tag must extract 'Body', got: " + unclosedWithLaterQuotedTag.text());

        // 2a. hasDisplayNoneStyle: bounded ':' scan on 400k semicolons
        String manyStyleSemis = "<div style=\"" + ";".repeat(400_000) + "\">x</div>";
        ExtractedDocument styleSemiDoc = assertUnderBudget("extractHtml(style=';;;...')", 1_000L,
                () -> TextAndHtmlExtractor.extractHtml(manyStyleSemis, BASE_URI));
        assertEquals("x", styleSemiDoc.text());

        // 2b. hasDisplayNoneStyle: bounded '!' scan on 71k display:block; declarations
        String manyDisplayBlocks = "<div style=\"" + "display:block;".repeat(71_000) + "\">x</div>";
        ExtractedDocument displayBlockDoc = assertUnderBudget("extractHtml(style='display:block;...')", 1_000L,
                () -> TextAndHtmlExtractor.extractHtml(manyDisplayBlocks, BASE_URI));
        assertEquals("x", displayBlockDoc.text());

        // 2c. percentDecodeUtf8Lenient: bounded '%' scan on 500k path segments
        String hugePathLink = "<a href=\"https://wiki.fictional-test.example" + "/a".repeat(500_000) + "\">x</a>";
        ExtractedDocument hugePathDoc = assertUnderBudget("extractHtml(href='.../a'.repeat(500_000))", 1_000L,
                () -> TextAndHtmlExtractor.extractHtml(hugePathLink, BASE_URI));
        assertEquals("x", hugePathDoc.text());

        // 2d. scanMarkdownLineLinks: bounded '[' scan on 500k lines
        String manyMdLines = "a\n".repeat(500_000);
        ExtractedDocument manyMdLinesDoc = assertUnderBudget("extractMarkdown('a\\n'.repeat(500_000))", 1_000L,
                () -> TextAndHtmlExtractor.extractMarkdown(manyMdLines, BASE_URI));
        assertTrue(manyMdLinesDoc.text().startsWith("a"));

        // 2e. appendDecodedEntitiesOnce: bounded '&' scan on 250k short text runs
        String manyParagraphRuns = "<p>a".repeat(250_000);
        ExtractedDocument manyParaDoc = assertUnderBudget("extractHtml('<p>a'.repeat(250_000))", 1_000L,
                () -> TextAndHtmlExtractor.extractHtml(manyParagraphRuns, BASE_URI));
        assertTrue(manyParaDoc.text().startsWith("a"));

        // 2f. parseMarkdownLinkParen: bounded closing-quote scan across lines
        String unclosedParenQuotes = "[a](u \"\n".repeat(50_000);
        assertUnderBudget("extractMarkdown('[a](u \"\\n'.repeat(50_000))", 1_000L,
                () -> TextAndHtmlExtractor.extractMarkdown(unclosedParenQuotes, BASE_URI));
    }

    @Test
    void a1PassageSelectorLinearHeadingParsing() {
        // Warm up PassageSelector
        PassageSelector.selectBestPassage("# warmup\n\nBody paragraph.", "T", "T", null);

        String hugeSpacedHeading = "# a" + " ".repeat(50_000) + "b";
        String excerpt = assertUnderBudget("PassageSelector.selectBestPassage(50k-space heading)", 250L,
                () -> PassageSelector.selectBestPassage(hugeSpacedHeading, "T", "T", null));
        assertFalse(excerpt.isBlank());

        String hugeSpacedHeadingWithBody = "# a" + " ".repeat(50_000) + "b\n\nSubstantive body paragraph text.";
        String bodyExcerpt = assertUnderBudget("PassageSelector.selectBestPassage(50k-space heading + body)", 250L,
                () -> PassageSelector.selectBestPassage(hugeSpacedHeadingWithBody, "T", "T", null));
        assertTrue(bodyExcerpt.contains("Substantive body paragraph text."), bodyExcerpt);

        String hugeMediaWikiHeading = "== a" + " ".repeat(50_000) + "b ==\n\nMediaWiki section body.";
        String mwExcerpt = assertUnderBudget("PassageSelector.selectBestPassage(50k-space MW heading)", 250L,
                () -> PassageSelector.selectBestPassage(hugeMediaWikiHeading, "T", "T", null));
        assertTrue(mwExcerpt.contains("MediaWiki section body."), mwExcerpt);

        // Verify linear heading helper syntax coverage
        assertEquals("Usage", PassageSelector.parseHeadingLine("## Usage"));
        assertEquals("Usage", PassageSelector.parseHeadingLine("## Usage ##"));
        assertEquals("C#", PassageSelector.parseHeadingLine("## C#"));
        assertEquals("Sub Section", PassageSelector.parseHeadingLine("=== Sub Section ==="));
        assertEquals(null, PassageSelector.parseHeadingLine("#NoSpace"));
        assertEquals(null, PassageSelector.parseHeadingLine("####### TooManyHashes"));
        assertEquals(null, PassageSelector.parseHeadingLine("======"));
    }

    @Test
    void b3B4UnspacedChineseSubjectAndAspectQueries() {
        // 1. B3 relevance without descriptor: unspaced long CJK query matches relevant article via bigram coverage
        String comparatorTitle = "红石比较器 - Minecraft Wiki";
        String comparatorExcerpt = "红石比较器有两种模式：比较模式和减法模式。";
        assertTrue(PassageSelector.isDocumentRelevant(
                        comparatorTitle, comparatorExcerpt, "红石比较器减法模式", null),
                "Unspaced long CJK query '红石比较器减法模式' must match 红石比较器 article");

        // Off-topic Chinese pages MUST remain strictly rejected
        assertFalse(PassageSelector.isDocumentRelevant(
                        "附魔台 - Minecraft Wiki",
                        "附魔台是一种可以为工具、武器和盔甲附魔的方块，周围摆放书架可提升附魔等级。",
                        "红石比较器减法模式",
                        null),
                "Off-topic 附魔台 page must be rejected");
        assertFalse(PassageSelector.isDocumentRelevant(
                        "村民 - Minecraft Wiki",
                        "村民是居住在村庄中的被动型生物，玩家可以与村民交易绿宝石和各种物品。",
                        "红石比较器减法模式",
                        null),
                "Off-topic 村民交易 page must be rejected");
        assertFalse(PassageSelector.isDocumentRelevant(
                        "红石中继器 - Minecraft Wiki",
                        "红石中继器是一种用于红石电路中延迟、锁存和中继红石信号的方块。",
                        "红石比较器减法模式",
                        null),
                "Semi-related off-topic 红石中继器 page (only 1/8 bigram) must be rejected");

        // 2. B3/B4 subject+aspect unspaced CJK query: "红石比较器合成配方" with descriptor "红石比较器"
        //    MUST NOT be misclassified as bare-subject and MUST rank ## 合成 ahead of lead paragraph
        ExternalKnowledgeLookupDescriptor comparatorDesc = new ExternalKnowledgeLookupDescriptor(
                "BLOCK",
                "minecraft:comparator",
                "minecraft",
                "红石比较器",
                "block.minecraft.comparator",
                "minecraft",
                "Minecraft",
                "1.21.1",
                "1.21.1",
                "neoforge",
                List.of(),
                "CONFIRMED");

        String leadParagraph = "红石比较器是一种用于红石电路的方块，红石比较器可以维持、比较或相减红石信号强度，是红石比较器回路中的核心元件。";
        String craftingParagraph = "在工作台中使用3个石头、3根红石火把和1个下界石英即可制作该方块。";
        String usageParagraph = "右击红石比较器点亮前端火把进入减法模式：输出信号强度等于后端输入减去左右两侧最大输入值。";
        String articleText = leadParagraph + "\n\n"
                + "## 合成\n" + craftingParagraph + "\n\n"
                + "## 用法\n" + usageParagraph + "\n";

        assertFalse(PassageSelector.isQueryBareSubject(comparatorTitle, "红石比较器合成配方", comparatorDesc),
                "Unspaced '红石比较器合成配方' must NOT be misclassified as bare-subject");
        assertTrue(PassageSelector.isQueryBareSubject(comparatorTitle, "红石比较器", comparatorDesc),
                "Bare subject '红石比较器' must still trigger first-paragraph rule");

        String craftingExcerpt = PassageSelector.selectBestPassage(
                articleText, comparatorTitle, "红石比较器合成配方", comparatorDesc);
        assertTrue(craftingExcerpt.startsWith("合成: " + craftingParagraph),
                "Expected '## 合成' ranked FIRST ahead of lead paragraph, got: " + craftingExcerpt);

        String bareExcerpt = PassageSelector.selectBestPassage(
                articleText, comparatorTitle, "红石比较器", comparatorDesc);
        assertTrue(bareExcerpt.startsWith(leadParagraph),
                "Bare subject query must still start with lead paragraph, got: " + bareExcerpt);

        // Also verify unspaced CJK aspect query WITHOUT descriptor ranks ## 用法 ahead of lead paragraph
        assertFalse(PassageSelector.isQueryBareSubject(comparatorTitle, "红石比较器减法模式", null),
                "Unspaced '红石比较器减法模式' without descriptor must NOT be bare-subject");
        String subtractExcerpt = PassageSelector.selectBestPassage(
                articleText, comparatorTitle, "红石比较器减法模式", null);
        assertTrue(subtractExcerpt.startsWith("用法: " + usageParagraph),
                "Expected '## 用法' ranked FIRST for '红石比较器减法模式', got: " + subtractExcerpt);
    }

    // -------------------------------------------------------------------------
    // A2: HTML correctness (rawtext script/style, hidden skipping, single decode)
    // -------------------------------------------------------------------------

    @Test
    void a2HandlesScriptLessThanHiddenElementsAndSinglePassEntityDecoding() {
        // 1. <script> with JS containing '<' must end ONLY at </script>, preserving <main>
        String jsHtml = "<script>for(var i=0;i<3;i++){f(i)}</script>"
                + "<style>.card > .title { content: \"<div class='fake'>\"; }</style>"
                + "<main><p>Real content</p></main>"
                + "<script src=\"a.js\"></script>";
        ExtractedDocument jsDoc = TextAndHtmlExtractor.extractHtml(jsHtml, BASE_URI);
        assertEquals("Real content", jsDoc.text());

        // 2. Hidden elements skipped WITH all children (boolean hidden, hidden="...", aria-hidden, display:none)
        String hiddenHtml = """
                <html><body><main>
                  <p>Visible opening paragraph.</p>
                  <div hidden><p>SECRET_BOOLEAN_HIDDEN</p><span>NESTED_SECRET_1</span></div>
                  <section hidden="until-found"><p>SECRET_VALUED_HIDDEN</p></section>
                  <div aria-hidden="true"><p>SECRET_ARIA_HIDDEN</p><div>NESTED_ARIA</div></div>
                  <div style="display: none"><p>SECRET_DISPLAY_NONE_SPACED</p></div>
                  <div style="color: blue; DISPLAY : NONE !important;"><p>SECRET_DISPLAY_NONE_UPPER</p></div>
                  <template><p>SECRET_TEMPLATE_TAG</p></template>
                  <div aria-hidden="false" style="display: block"><p>Visible closing paragraph.</p></div>
                </main></body></html>
                """;
        String hiddenText = TextAndHtmlExtractor.htmlToPlainText(hiddenHtml);
        assertTrue(hiddenText.contains("Visible opening paragraph."), hiddenText);
        assertTrue(hiddenText.contains("Visible closing paragraph."), hiddenText);
        assertFalse(hiddenText.contains("SECRET_BOOLEAN_HIDDEN"), hiddenText);
        assertFalse(hiddenText.contains("NESTED_SECRET_1"), hiddenText);
        assertFalse(hiddenText.contains("SECRET_VALUED_HIDDEN"), hiddenText);
        assertFalse(hiddenText.contains("SECRET_ARIA_HIDDEN"), hiddenText);
        assertFalse(hiddenText.contains("NESTED_ARIA"), hiddenText);
        assertFalse(hiddenText.contains("SECRET_DISPLAY_NONE_SPACED"), hiddenText);
        assertFalse(hiddenText.contains("SECRET_DISPLAY_NONE_UPPER"), hiddenText);
        assertFalse(hiddenText.contains("SECRET_TEMPLATE_TAG"), hiddenText);

        // 3. Single-pass entity decoding NEVER strips decoded angle brackets or tag-like syntax
        String commandHtml = "<main><p>Use <code>/give &lt;player&gt; &lt;item&gt; [&lt;count&gt;]</code> to grant items.</p>"
                + "<p>Before &lt;template&gt; After</p>"
                + "<p>Double-escaped stays once-decoded: &amp;lt;script&amp;gt;</p></main>";
        String commandText = TextAndHtmlExtractor.htmlToPlainText(commandHtml);
        assertTrue(commandText.contains("/give <player> <item> [<count>]"),
                "Decoded command syntax must survive intact, got: " + commandText);
        assertTrue(commandText.contains("Before <template> After"),
                "Decoded <template> literal must survive intact, got: " + commandText);
        assertTrue(commandText.contains("&lt;script&gt;"),
                "Double-escaped entity must decode strictly ONCE, got: " + commandText);
        assertFalse(commandText.contains("<script>"),
                "Double-escaped entity must NOT be double-decoded into <script>, got: " + commandText);
    }

    // -------------------------------------------------------------------------
    // A3: Main content only + >=600 KB invented MediaWiki fixture + PassageSelector
    // -------------------------------------------------------------------------

    @Test
    void a3ExtractsOnlyMainContentFromLargeMediaWikiFixtureAndSelectsLeadAndUsagePassages() {
        String title = "Astral Resonator";
        String leadParagraph = "The Astral Resonator is a crystalline acoustic chamber that focuses "
                + "skylight pulses into harmonic beams across nearby quartz conduits.";
        String usageParagraph = "To operate the Astral Resonator, align its top lens toward open sky "
                + "and attach tuning prongs on the east and west faces. Rotating the base dial shifts "
                + "the harmonic frequency so connected quartz conduits transfer acoustic charges without loss.";

        String largeWikiHtml = buildLargeInventedMediaWikiFixture(title, leadParagraph, usageParagraph);
        assertTrue(largeWikiHtml.getBytes(StandardCharsets.UTF_8).length >= 600_000,
                "Fixture must be >= 600,000 bytes, got: " + largeWikiHtml.getBytes(StandardCharsets.UTF_8).length);

        URI articleUri = URI.create("https://wiki.fictional-test.example/w/Astral_Resonator");
        ExtractedDocument doc = assertUnderOneSecond("extractHtml(>=600KB MediaWiki fixture)",
                () -> TextAndHtmlExtractor.extractHtml(largeWikiHtml, articleUri, "StarCrafted", "starcrafted"));

        assertEquals("Astral Resonator - Fictional Test Wiki", doc.title());
        assertEquals("https://wiki.fictional-test.example/w/Astral_Resonator", doc.canonicalUrl());

        String text = doc.text();
        // Zero chrome, infobox, hidden JSON, TOC, editsection, reference, reflist, navbox, catlinks, printfooter, footer
        assertFalse(text.contains("SITE_CHROME_SENTINEL"), "Site chrome leaked");
        assertFalse(text.contains("JUMP_LINK_SENTINEL"), "mw-jump-link leaked");
        assertFalse(text.contains("HATNOTE_SENTINEL"), "Hatnote leaked");
        assertFalse(text.contains("INFOBOX_SENTINEL"), "Infobox leaked");
        assertFalse(text.contains("HIDDEN_JSON_SENTINEL"), "Hidden JSON block leaked");
        assertFalse(text.contains("TOC_SENTINEL"), "Table of contents leaked");
        assertFalse(text.contains("EDITSECTION_SENTINEL"), "mw-editsection leaked");
        assertFalse(text.contains("REF_MARKER_SENTINEL"), "reference superscript leaked");
        assertFalse(text.contains("REFLIST_SENTINEL"), "reflist leaked");
        assertFalse(text.contains("NAVBOX_SENTINEL"), "navbox leaked");
        assertFalse(text.contains("PRINTFOOTER_SENTINEL"), "printfooter leaked");
        assertFalse(text.contains("CATLINKS_SENTINEL"), "catlinks leaked");
        assertFalse(text.contains("FOOTER_SENTINEL"), "footer leaked");
        assertFalse(text.contains("FORM_SEARCH_SENTINEL"), "form leaked");

        // Lead paragraph comes first before any section heading, and all 6 sections are preserved
        assertTrue(text.startsWith(leadParagraph),
                "Extracted text must start with the lead paragraph, got: "
                        + text.substring(0, Math.min(200, text.length())));
        assertTrue(text.contains("## Obtaining"), "Missing Obtaining section");
        assertTrue(text.contains("## Placement"), "Missing Placement section");
        assertTrue(text.contains("## Usage"), "Missing Usage section");
        assertTrue(text.contains("## Resonance Tiers"), "Missing Resonance Tiers section");
        assertTrue(text.contains("## Sounds"), "Missing Sounds section");
        assertTrue(text.contains("## Advancements"), "Missing Advancements section");

        // Same-site HTML link filtering (A3): article links kept; query strings, namespaces, navbox/catlinks/editsection skipped
        Set<String> linkUrls = doc.sameSiteLinks().stream()
                .map(ExtractedLink::url)
                .collect(Collectors.toSet());
        assertTrue(linkUrls.contains("https://wiki.fictional-test.example/w/Quartz_Conduit"),
                "Valid article link must be extracted, got: " + linkUrls);
        for (String url : linkUrls) {
            assertFalse(url.contains("?"), "Query-string link must be skipped: " + url);
            assertFalse(url.contains("Talk:"), "Talk namespace must be skipped: " + url);
            assertFalse(url.contains("Special:"), "Special namespace must be skipped: " + url);
            assertFalse(url.contains("File:"), "File namespace must be skipped: " + url);
            assertFalse(url.contains("Image:"), "Image namespace must be skipped: " + url);
            assertFalse(url.contains("Category:"), "Category namespace must be skipped: " + url);
            assertFalse(url.contains("Template:"), "Template namespace must be skipped: " + url);
            assertFalse(url.contains("Help:"), "Help namespace must be skipped: " + url);
            assertFalse(url.contains("User:"), "User namespace must be skipped: " + url);
            assertFalse(url.contains("Module:"), "Module namespace must be skipped: " + url);
            assertFalse(url.contains("MediaWiki:"), "MediaWiki namespace must be skipped: " + url);
            assertFalse(url.contains("Minecraft_Wiki:"), "Minecraft_Wiki namespace must be skipped: " + url);
            assertFalse(url.contains("_talk:"), "*_talk namespace must be skipped: " + url);
            assertFalse(url.contains("Navbox_Entry"), "Navbox link must be skipped: " + url);
            assertFalse(url.contains("Footer_Policy"), "Footer link must be skipped: " + url);
            assertFalse(url.contains("Hidden_Link"), "Hidden link must be skipped: " + url);
        }

        // PassageSelector assertions: bare title -> starts with first paragraph; "<title> usage" -> Usage section
        ExternalKnowledgeLookupDescriptor descriptor = new ExternalKnowledgeLookupDescriptor(
                "BLOCK",
                "starcrafted:astral_resonator",
                "starcrafted",
                title,
                "block.starcrafted.astral_resonator",
                "starcrafted",
                "StarCrafted",
                "1.0.0",
                "1.21.1",
                "neoforge",
                List.of(articleUri.toString()),
                "CONFIRMED");

        String bareExcerpt = PassageSelector.selectBestPassage(text, title, title, descriptor);
        assertTrue(bareExcerpt.startsWith(leadParagraph),
                "Bare-title excerpt must start with lead paragraph, got: " + bareExcerpt);

        String usageExcerpt = PassageSelector.selectBestPassage(text, title, title + " usage", descriptor);
        assertTrue(usageExcerpt.contains("align its top lens toward open sky")
                        && usageExcerpt.contains("tuning prongs"),
                "Usage query excerpt must come from Usage section, got: " + usageExcerpt);
    }

    @Test
    void a3RespectsVoidElementsInSkippedContainersCapsLongTitleAndFallsBackThroughContainers() {
        // Void elements inside skipped infobox must NEVER eat following content
        String voidHtml = """
                <html>
                  <head><title>%s</title></head>
                  <body>
                    <div role="main">
                      <div class="infobox">
                        <br><hr><img src="a.png"><input hidden><meta name="x"><link href="b"><wbr>
                        <span>INFOBOX_BODY</span>
                      </div>
                      <p>Survived after void-heavy infobox.</p>
                    </div>
                  </body>
                </html>
                """.formatted("T".repeat(240));
        ExtractedDocument doc = TextAndHtmlExtractor.extractHtml(voidHtml, BASE_URI);
        assertEquals(160, doc.title().length(), "Extracted title must be capped at 160 chars");
        assertEquals("Survived after void-heavy infobox.", doc.text());

        // <article> fallback when no mw-content-text / <main> / role="main"
        String articleHtml = """
                <html><body>
                  <header>HEADER_NOISE</header>
                  <aside>SIDEBAR_NOISE</aside>
                  <article><p>Article body only.</p></article>
                  <footer>FOOTER_NOISE</footer>
                </body></html>
                """;
        assertEquals("Article body only.", TextAndHtmlExtractor.htmlToPlainText(articleHtml));
    }

    // -------------------------------------------------------------------------
    // B1: Response size limits (>1 MiB HTML truncated cleanly incl. UTF-8 split;
    //     >256 KiB JSON and robots.txt return BODY_TOO_LARGE)
    // -------------------------------------------------------------------------

    @Test
    void b1TruncatesOversizedHtmlCleanlyAtUtf8BoundaryAndRejectsOversizedJsonAndRobots() {
        // Build >1,048,576-byte HTML where byte 1,048,575 is byte 0 of 3-byte UTF-8 '器' (E5 99 A8)
        byte[] prefix = "<!DOCTYPE html><html><body><main><p>Start ".getBytes(StandardCharsets.UTF_8);
        byte[] cjkChar = "器".getBytes(StandardCharsets.UTF_8); // 3 bytes: E5 99 A8
        assertEquals(3, cjkChar.length);

        byte[] oversizedHtml = new byte[MAX_TEXT_BYTES + 128];
        System.arraycopy(prefix, 0, oversizedHtml, 0, prefix.length);
        for (int i = prefix.length; i < MAX_TEXT_BYTES - 1; i++) {
            oversizedHtml[i] = 'a';
        }
        // Place 3-byte UTF-8 char straddling the 1,048,576-byte boundary: [1048575, 1048576, 1048577]
        System.arraycopy(cjkChar, 0, oversizedHtml, MAX_TEXT_BYTES - 1, 3);
        for (int i = MAX_TEXT_BYTES + 2; i < oversizedHtml.length; i++) {
            oversizedHtml[i] = 'z';
        }

        // Also build an exact 1,048,576-byte response ending with 2 incomplete bytes of '器' (E5 99)
        byte[] exactSplitUtf8Html = new byte[MAX_TEXT_BYTES];
        System.arraycopy(prefix, 0, exactSplitUtf8Html, 0, prefix.length);
        for (int i = prefix.length; i < MAX_TEXT_BYTES - 2; i++) {
            exactSplitUtf8Html[i] = 'b';
        }
        exactSplitUtf8Html[MAX_TEXT_BYTES - 2] = cjkChar[0];
        exactSplitUtf8Html[MAX_TEXT_BYTES - 1] = cjkChar[1];

        byte[] oversizedJson = ("{\"data\":\"" + "j".repeat(MAX_STRICT_BYTES) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        assertTrue(oversizedJson.length > MAX_STRICT_BYTES);

        byte[] oversizedRobots = ("User-agent: *\nAllow: /\n# " + "r".repeat(MAX_STRICT_BYTES))
                .getBytes(StandardCharsets.UTF_8);
        assertTrue(oversizedRobots.length > MAX_STRICT_BYTES);

        byte[] okRobots = "User-agent: *\nAllow: /\n".getBytes(StandardCharsets.UTF_8);

        // Stub implements ONLY the b37e4d6 7-arg executeGet signature
        ExternalHttpTransport stubTransport = (uri, pinned, headers, connMs, readMs, maxBytes, token) -> {
            String host = uri.getHost();
            String path = uri.getRawPath();
            if ("bigrobots.sizetest.example".equals(host) && "/robots.txt".equals(path)) {
                return new TransportResponse(200, Map.of("content-type", List.of("text/plain; charset=utf-8")), oversizedRobots);
            }
            if ("/robots.txt".equals(path)) {
                return new TransportResponse(200, Map.of("content-type", List.of("text/plain; charset=utf-8")), okRobots);
            }
            if ("/huge-utf8.html".equals(path)) {
                return new TransportResponse(200, Map.of("content-type", List.of("text/html; charset=utf-8")), oversizedHtml);
            }
            if ("/exact-split-utf8.html".equals(path)) {
                return new TransportResponse(200, Map.of("content-type", List.of("text/html; charset=utf-8")), exactSplitUtf8Html);
            }
            if ("/huge.json".equals(path)) {
                return new TransportResponse(200, Map.of("content-type", List.of("application/json; charset=utf-8")), oversizedJson);
            }
            return new TransportResponse(404, Map.of("content-type", List.of("text/plain")), new byte[0]);
        };

        MutableClock clock = new MutableClock(BASE_TIME_MS);
        SafeExternalHttpClient client = new SafeExternalHttpClient(
                stubTransport, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

        // 1. >1 MiB HTML with straddling multi-byte UTF-8 returns OK, truncated cleanly, zero U+FFFD
        FetchOutcome htmlOutcome = client.get(
                "https://docs.sizetest.example/huge-utf8.html",
                "text/html",
                BASE_TIME_MS + 5_000L,
                CancellationToken.NONE);
        assertEquals(FetchOutcome.Status.OK, htmlOutcome.status(),
                "Oversized HTML must truncate cleanly to OK, got: " + htmlOutcome.status() + " " + htmlOutcome.detail());
        assertTrue(htmlOutcome.bodyText().startsWith("<!DOCTYPE html><html><body><main><p>Start "));
        assertTrue(htmlOutcome.bodyText().getBytes(StandardCharsets.UTF_8).length <= MAX_TEXT_BYTES);
        assertFalse(htmlOutcome.bodyText().contains("\uFFFD"),
                "Truncated HTML must not end with U+FFFD replacement character");

        // 2. Exact 1 MiB HTML ending in 2/3 of a UTF-8 character trims cleanly with zero U+FFFD
        FetchOutcome splitOutcome = client.get(
                "https://docs.sizetest.example/exact-split-utf8.html",
                "text/html",
                BASE_TIME_MS + 5_000L,
                CancellationToken.NONE);
        assertEquals(FetchOutcome.Status.OK, splitOutcome.status());
        assertFalse(splitOutcome.bodyText().contains("\uFFFD"),
                "Split multi-byte UTF-8 boundary must trim cleanly without U+FFFD");
        assertTrue(splitOutcome.bodyText().endsWith("bbb"));

        // 3. >256 KiB JSON still fails with BODY_TOO_LARGE
        FetchOutcome jsonOutcome = client.get(
                "https://docs.sizetest.example/huge.json",
                "application/json",
                BASE_TIME_MS + 5_000L,
                CancellationToken.NONE);
        assertEquals(FetchOutcome.Status.BODY_TOO_LARGE, jsonOutcome.status(),
                "Oversized JSON >262,144 B must return BODY_TOO_LARGE");

        // 4. >256 KiB robots.txt still fails with BODY_TOO_LARGE
        FetchOutcome robotsOutcome = client.get(
                "https://bigrobots.sizetest.example/page.html",
                "text/html",
                BASE_TIME_MS + 5_000L,
                CancellationToken.NONE);
        assertEquals(FetchOutcome.Status.BODY_TOO_LARGE, robotsOutcome.status(),
                "Oversized robots.txt >262,144 B must return BODY_TOO_LARGE");
    }

    // -------------------------------------------------------------------------
    // B8: Explicit version extraction rules
    // -------------------------------------------------------------------------

    @Test
    void b8ExtractsOnlySingleExplicitLabelledVersionsAndRejectsUrlProseAndLists() {
        // 1. Multi-version list -> ""
        PageVersionHints multiList = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/guide",
                "Pump Guide",
                "Supports Minecraft 1.19.2, 1.20.1 and 1.21.1 on all loaders.",
                "Create",
                "create");
        assertEquals("", multiList.minecraftVersion(),
                "Multi-version list must return empty MC version");
        assertEquals("", multiList.modVersion());

        // 2. Multiple distinct MC versions across separate labels -> ""
        PageVersionHints multiSeparate = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/guide",
                "Guide",
                "Built for MC 1.20.1. Backport planned for Minecraft 1.21.1.",
                "",
                "");
        assertEquals("", multiSeparate.minecraftVersion());

        // 3. Prose "<modName> <number>" ("create 1.5 buckets") -> ""
        PageVersionHints prose = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/pump",
                "Steam Pump",
                "A heated boiler can create 1.5 buckets of steam per second during operation.",
                "Create",
                "create");
        assertEquals("", prose.minecraftVersion());
        assertEquals("", prose.modVersion(),
                "Must NEVER extract '<modName> <number>' from prose");

        // 4. URL path tags (/blob/v1.8.2/, /1.20.1/) -> ""
        PageVersionHints urlOnly = TextAndHtmlExtractor.extractExplicitVersions(
                "https://github.com/org/repo/blob/v1.8.2/docs/1.20.1/readme.md",
                "Steam Pump",
                "Connect brass pipes to move fluids between tanks.",
                "Create",
                "create");
        assertEquals("", urlOnly.minecraftVersion(),
                "Must NEVER extract MC version from URL path");
        assertEquals("", urlOnly.modVersion(),
                "Must NEVER extract mod version from URL path tag");

        // 5. Historical text & History section ignored -> ""
        PageVersionHints historical = TextAndHtmlExtractor.extractExplicitVersions(
                "https://wiki.example.com/w/Block",
                "Block",
                "Added in Minecraft 1.16.5.\n\n## History\nChanged in Minecraft 1.20.1.\nMod version: 0.5.0",
                "Demo",
                "demo");
        assertEquals("", historical.minecraftVersion());
        assertEquals("", historical.modVersion());

        // 6. Single explicit Minecraft + mod version (English) -> extracted
        PageVersionHints singleEn = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/guide",
                "Thermal Press",
                "Minecraft version: 1.21.1\nMod version: 2.4.0\nTested again on MC 1.21.1.",
                "Thermal",
                "thermal");
        assertEquals("1.21.1", singleEn.minecraftVersion());
        assertEquals("2.4.0", singleEn.modVersion());

        // 7. Single explicit MC + mod version (Chinese + alternate labels) -> extracted
        PageVersionHints singleZh = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/zh",
                "指南",
                "我的世界版本：1.20.1\n模组版本：1.7.3",
                "星辰",
                "starcraft");
        assertEquals("1.20.1", singleZh.minecraftVersion());
        assertEquals("1.7.3", singleZh.modVersion());

        PageVersionHints releaseLabel = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/rel",
                "Guide",
                "MC 1.20.4\nRelease version: v3.1.0",
                "",
                "");
        assertEquals("1.20.4", releaseLabel.minecraftVersion());
        assertEquals("3.1.0", releaseLabel.modVersion());

        PageVersionHints currentLabel = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/cur",
                "指南",
                "当前版本：0.9.5",
                "",
                "");
        assertEquals("", currentLabel.minecraftVersion());
        assertEquals("0.9.5", currentLabel.modVersion());

        // 8. Multiple distinct explicit mod versions -> ""
        PageVersionHints multiMod = TextAndHtmlExtractor.extractExplicitVersions(
                "https://docs.example.com/multi",
                "Guide",
                "Current version: 2.1.0\nRelease version: 2.0.4",
                "",
                "");
        assertEquals("", multiMod.modVersion());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static <T> T assertUnderOneSecond(String label, java.util.function.Supplier<T> action) {
        return assertUnderBudget(label, 1_000L, action);
    }

    private static <T> T assertUnderBudget(
            String label, long budgetMs, java.util.function.Supplier<T> action) {
        long startNs = System.nanoTime();
        T result = assertTimeoutPreemptively(
                Duration.ofMillis(budgetMs),
                action::get,
                label + " exceeded " + budgetMs + " ms budget");
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        System.out.println("[A1-AUDIT] " + label + " -> " + elapsedMs + " ms (budget < " + budgetMs + " ms)");
        assertTrue(elapsedMs < budgetMs,
                label + " took " + elapsedMs + " ms (budget < " + budgetMs + " ms)");
        return result;
    }

    private static String buildLargeInventedMediaWikiFixture(
            String title, String leadParagraph, String usageParagraph) {
        StringBuilder sb = new StringBuilder(680_000);
        sb.append("<!DOCTYPE html><html lang=\"en\"><head>")
                .append("<meta charset=\"utf-8\">")
                .append("<title>").append(title).append(" - Fictional Test Wiki</title>")
                .append("<link rel=\"canonical\" href=\"https://wiki.fictional-test.example/w/Astral_Resonator\">")
                .append("<script>for(var i=0;i<5;i++){window.__boot=i;}</script>")
                .append("<style>.mw-body > p { content: \"<span>ignored</span>\"; }</style>")
                .append("</head><body>");

        // Site chrome before #mw-content-text (padded so fixture realistically models MediaWiki layout)
        sb.append("<header>")
                .append("<a class=\"mw-jump-link\" href=\"#mw-content-text\">JUMP_LINK_SENTINEL</a>")
                .append("<nav>SITE_CHROME_SENTINEL ")
                .append("<a href=\"/w/Main_Page\">Main Page</a> ")
                .append("<a href=\"/w/Special:Random\">Random</a> ")
                .append("<a href=\"/w/Talk:Astral_Resonator\">Talk</a> ")
                .append("<a href=\"/w/File:Resonator.png\">File</a> ")
                .append("<a href=\"/w/Image:Resonator.png\">Image</a> ")
                .append("<a href=\"/w/Template:Infobox\">Template</a> ")
                .append("<a href=\"/w/Help:Editing\">Help</a> ")
                .append("<a href=\"/w/User:Builder\">User</a> ")
                .append("<a href=\"/w/Module:Grid\">Module</a> ")
                .append("<a href=\"/w/MediaWiki:Common.css\">MediaWiki</a> ")
                .append("<a href=\"/w/Minecraft_Wiki:Style\">Wiki Style</a> ")
                .append("<a href=\"/w/Template_talk:Infobox\">Template talk</a> ")
                .append("</nav>")
                .append("<form action=\"/w/index.php\"><input type=\"search\" value=\"FORM_SEARCH_SENTINEL\"></form>")
                .append("</header>");

        // Large chrome sidebar padding (~20 KB) before #mw-content-text
        sb.append("<aside><div class=\"sidebar\">SITE_CHROME_SENTINEL ");
        for (int i = 0; i < 300; i++) {
            sb.append("<span>Navigation menu portal entry ").append(i).append("</span> ");
        }
        sb.append("</div></aside>");

        sb.append("<div id=\"content\">")
                .append("<h1 id=\"firstHeading\">").append(title).append("</h1>")
                .append("<div id=\"bodyContent\">")
                .append("<div id=\"siteSub\">SITE_CHROME_SENTINEL From Fictional Test Wiki</div>")
                .append("<div id=\"mw-content-text\" class=\"mw-body-content\">")
                .append("<div class=\"mw-parser-output\">");

        // Hatnote + Infobox + Hidden JSON repeating invented title 20 times
        sb.append("<div class=\"hatnote\">HATNOTE_SENTINEL For other acoustic chambers, see Disambiguation.</div>");
        sb.append("<table class=\"infobox\"><tbody>")
                .append("<tr><th colspan=\"2\">").append(title).append("</th></tr>")
                .append("<tr><td>INFOBOX_SENTINEL</td><td>Hardness: 4.5<br><img src=\"/img/res.png\"></td></tr>")
                .append("</tbody></table>");

        sb.append("<pre class=\"history-json noexcerpt navigation-not-searchable\">{\"marker\":\"HIDDEN_JSON_SENTINEL\",\"entries\":[");
        for (int i = 0; i < 20; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"title\":\"").append(title).append("\",\"rev\":").append(i).append('}');
        }
        sb.append("]}</pre>");

        // Hidden block with link that must be ignored
        sb.append("<div hidden><a href=\"/w/Hidden_Link\">Hidden Link</a></div>");

        // Lead paragraph FIRST
        sb.append("<p>").append(leadParagraph)
                .append("<sup class=\"reference\"><a href=\"#cite_note-1\">REF_MARKER_SENTINEL</a></sup></p>");

        // Table of Contents
        sb.append("<div id=\"toc\" class=\"toc\"><div class=\"toctitle\">TOC_SENTINEL Contents</div><ul>")
                .append("<li>1 Obtaining</li><li>2 Placement</li><li>3 Usage</li>")
                .append("<li>4 Resonance Tiers</li><li>5 Sounds</li><li>6 Advancements</li>")
                .append("</ul></div>");

        // 6 full sections (including Usage) with MediaWiki editsection spans and article/query links
        appendMwSection(sb, "Obtaining",
                "Astral Resonators can be assembled on a Crystal Bench using three Polished Moonstone "
                        + "slabs, two <a href=\"/w/Quartz_Conduit\">Quartz Conduit</a> tubes, and a central "
                        + "Tuning Prism. Mining an Astral Resonator without a Silk-edged pickaxe drops shards. "
                        + "<a href=\"/w/Astral_Resonator?action=history\">View revision history</a>.",
                1);
        appendMwSection(sb, "Placement",
                "Place the chamber on any solid opaque stone block with at least four clear air blocks "
                        + "above its upper lens. Adjacent opaque walls do not block lateral prongs, allowing "
                        + "compact workshop towers in narrow observatory shafts.",
                2);
        appendMwSection(sb, "Usage", usageParagraph, 3);
        appendMwSection(sb, "Resonance Tiers",
                "Standard brass prongs reach Tier 1 output across eight blocks. Upgrading to Silverleaf "
                        + "prongs unlocks Tier 2 resonance across sixteen blocks, while Starforged prongs "
                        + "sustain Tier 3 harmonic transfer through storms and nighttime overcast.",
                4);
        appendMwSection(sb, "Sounds",
                "Each harmonic pulse emits a gentle glass chime whose pitch rises with the dial setting. "
                        + "Placing wool carpet beneath the pedestal dampens audible chimes without reducing output.",
                5);
        appendMwSection(sb, "Advancements",
                "Activating a Tier 3 beam across four linked conduits unlocks the Skyward Symphony "
                        + "advancement in the Acoustics milestone tree.",
                6);

        // References list
        sb.append("<div class=\"reflist\"><ol><li>REFLIST_SENTINEL Fictional note 1.</li></ol></div>");

        // >= 300,000 bytes of navbox markup after text (with nested tables/divs/links)
        sb.append("<div class=\"navbox\"><table><tbody><tr><th>NAVBOX_SENTINEL Acoustic Devices</th></tr>");
        for (int i = 0; i < 4_200; i++) {
            sb.append("<tr><td><div class=\"navbox-row\">NAVBOX_SENTINEL ")
                    .append("<a href=\"/w/Navbox_Entry_").append(i).append("\">Navbox Entry ").append(i).append("</a>")
                    .append(" · <span>Catalog item group ").append(i).append("</span></div></td></tr>");
        }
        sb.append("</tbody></table></div>");

        // Close mw-parser-output & mw-content-text
        sb.append("</div></div>");

        // Printfooter, catlinks, footer
        sb.append("<div class=\"printfooter\">PRINTFOOTER_SENTINEL Retrieved from Fictional Test Wiki</div>")
                .append("<div id=\"catlinks\" class=\"catlinks\">CATLINKS_SENTINEL ")
                .append("<a href=\"/w/Category:Acoustic_Blocks\">Acoustic Blocks</a></div>")
                .append("</div></div>")
                .append("<footer>FOOTER_SENTINEL <a href=\"/w/Footer_Policy\">Privacy Policy</a></footer>")
                .append("</body></html>");

        return sb.toString();
    }

    private static void appendMwSection(StringBuilder sb, String heading, String paragraphHtml, int sectionIdx) {
        sb.append("<h2><span class=\"mw-headline\" id=\"").append(heading.replace(' ', '_')).append("\">")
                .append(heading)
                .append("</span><span class=\"mw-editsection\">[")
                .append("<a href=\"/w/Astral_Resonator?action=edit&amp;section=").append(sectionIdx)
                .append("\">EDITSECTION_SENTINEL</a>]</span></h2>")
                .append("<p>").append(paragraphHtml).append("</p>");
        // Add realistic filler paragraphs so total article prose is substantial
        for (int i = 0; i < 12; i++) {
            sb.append("<p>").append(heading).append(" detail note ").append(i)
                    .append(": Observatory artisans record consistent skylight alignment behavior across ")
                    .append("highland plateaus, coastal cliffs, and desert spires during clear weather cycles.</p>");
        }
    }
}
