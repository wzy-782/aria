package com.aria.companion.external;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java, linear-time HTML, Markdown, and plain-text extractor for external gameplay
 * documentation.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Strict {@code O(n)} single-pass character scanning across HTML, Markdown, plain text,
 *       entity decoding, text normalization, link extraction, and explicit version parsing (zero
 *       whole-document regexes and zero quadratic rescans on malformed/truncated markup).</li>
 *   <li>HTML5 rawtext handling for {@code <script>} and {@code <style>} (closed ONLY by their own
 *       closing tag), void-element-aware tag nesting depth, hidden-element skipping
 *       ({@code hidden}, {@code aria-hidden="true"}, inline {@code display:none}), and main-content
 *       container extraction ({@code id="mw-content-text"} &gt; {@code id="wiki-body"} &gt;
 *       {@code <main>}/{@code role="main"} &gt; {@code <article>} &gt; {@code <body>} &gt; whole fragment).</li>
 *   <li>Single-pass HTML entity decoding with NO post-decode tag or angle-bracket stripping so
 *       command syntax such as {@code /give &lt;player&gt; &lt;item&gt;} is preserved intact.</li>
 *   <li>Extracts explicit Minecraft and mod versions ONLY when non-historical text states a single
 *       distinct version next to an explicit label, NEVER from URL path segments or untagged prose.</li>
 * </ul>
 */
public final class TextAndHtmlExtractor {

    private static final int MAX_EXTRACTED_TEXT_CHARS = 131_072;
    private static final int MAX_TITLE_CHARS = 160;
    private static final int MAX_EXTRACTED_LINKS = 120;
    private static final int MAX_LINK_ANCHOR_CHARS = 256;
    private static final int MAX_LINK_CACHE_ENTRIES = 512;
    private static final int MAX_FRONTMATTER_SCAN_CHARS = 16_384;
    private static final int MAX_VERSION_SCAN_CHARS = 4_096;
    private static final int MAX_ENTITY_SCAN_CHARS = 16;
    private static final int MAX_UNCLOSED_QUOTE_FALLBACKS = 4;

    private static final Set<String> VOID_ELEMENTS = Set.of(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr");

    private static final Set<String> EXCLUDED_TEXT_TAGS = Set.of(
            "head", "title", "script", "style", "noscript", "svg", "iframe", "object", "embed",
            "template", "nav", "header", "footer", "aside", "form");

    private static final Set<String> EXCLUDED_STRUCTURE_SCAN_TAGS = Set.of(
            "noscript", "svg", "iframe", "object", "embed", "template",
            "nav", "footer", "aside", "form");

    private static final Set<String> EXCLUDED_LINK_SCAN_TAGS = Set.of(
            "head", "title", "script", "style", "noscript", "svg", "iframe", "object", "embed",
            "template", "footer", "form");

    private static final Set<String> ACTIVE_ONLY_TAGS = Set.of(
            "script", "style", "noscript", "svg", "iframe", "object", "embed", "template");

    private static final Set<String> EXCLUDED_TEXT_CLASSES = Set.of(
            "infobox", "navbox", "noexcerpt", "navigation-not-searchable", "toc",
            "mw-editsection", "mw-jump-link", "hatnote", "reference", "reflist",
            "catlinks", "printfooter");

    private static final Set<String> EXCLUDED_LINK_CLASSES = Set.of(
            "navbox", "catlinks", "printfooter", "mw-editsection", "mw-jump-link",
            "noexcerpt", "navigation-not-searchable");

    private static final Set<String> HEADING_TAGS = Set.of("h1", "h2", "h3", "h4", "h5", "h6");

    private static final Set<String> PARAGRAPH_BREAK_TAGS = Set.of(
            "p", "section", "article", "main", "blockquote", "pre", "dl", "ul", "ol");

    private static final Set<String> LINE_BREAK_TAGS = Set.of(
            "div", "tr", "dt", "dd", "figcaption", "figure", "summary", "details",
            "table", "thead", "tbody", "tfoot");

    private static final Set<String> NON_ARTICLE_MW_NAMESPACES = Set.of(
            "talk", "special", "file", "image", "category", "template",
            "help", "user", "module", "mediawiki", "minecraft_wiki");

    private static final Set<String> STATIC_ASSET_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".svg", ".ico", ".avif",
            ".css", ".js", ".mjs", ".cjs", ".map", ".woff", ".woff2", ".ttf", ".otf", ".eot",
            ".pdf", ".zip", ".jar", ".tar", ".gz", ".tgz", ".7z", ".rar", ".xz",
            ".mp4", ".webm", ".ogg", ".mp3", ".wav", ".flac", ".avi", ".mov",
            ".xml", ".rss", ".atom", ".json", ".yaml", ".yml", ".toml", ".exe", ".dmg", ".apk");

    private static final List<String> HISTORY_HEADING_PREFIXES = List.of(
            "history", "changelog", "change log", "version history", "historical",
            "历史", "更新日志", "版本历史");

    private static final List<String> HISTORICAL_PHRASE_SUFFIXES = List.of(
            "added in", "introduced in", "since", "prior to", "before", "removed in",
            "changed in", "updated in", "as of", "until", "fixed in", "deprecated in",
            "originally in", "自", "始于", "加入于", "更新于", "移除于", "修改于");

    private static final List<String> EXPLICIT_MOD_VERSION_LABELS = List.of(
            "mod version", "plugin version", "current version", "release version",
            "模组版本", "当前版本");

    private static final Map<String, String> NAMED_ENTITIES = buildNamedEntities();

    private TextAndHtmlExtractor() {}

    public record ExtractedLink(String url, String anchorText) {
        public ExtractedLink {
            url = url == null ? "" : url.trim();
            anchorText = anchorText == null ? "" : anchorText.trim();
        }
    }

    public record PageVersionHints(String minecraftVersion, String modVersion) {
        public static final PageVersionHints EMPTY = new PageVersionHints("", "");

        public PageVersionHints {
            minecraftVersion = minecraftVersion == null ? "" : minecraftVersion.trim();
            modVersion = modVersion == null ? "" : modVersion.trim();
        }
    }

    public record ExtractedDocument(
            String title,
            String canonicalUrl,
            String text,
            List<ExtractedLink> sameSiteLinks,
            PageVersionHints versionHints) {

        public ExtractedDocument {
            title = capTitle(title == null ? "" : title.trim());
            canonicalUrl = canonicalUrl == null ? "" : canonicalUrl.trim();
            text = text == null ? "" : text.trim();
            sameSiteLinks = sameSiteLinks == null ? List.of() : List.copyOf(sameSiteLinks);
            versionHints = versionHints == null ? PageVersionHints.EMPTY : versionHints;
        }
    }

    /**
     * Extracts clean readable main-content text, title, canonical URL, same-site links, and
     * explicit page version hints from raw HTML in linear time.
     */
    public static ExtractedDocument extractHtml(
            String rawHtml, URI baseUri, String modNameHint, String modIdHint) {
        if (rawHtml == null || rawHtml.isBlank()) {
            String fallbackUrl = normalizeCanonicalUrl(baseUri);
            return new ExtractedDocument(
                    "", fallbackUrl, "", List.of(), PageVersionHints.EMPTY);
        }

        HtmlStructure structure = scanHtmlStructure(rawHtml, baseUri);
        String title = capTitle(structure.bestTitle());
        String canonicalUrl = structure.canonicalUrl.isEmpty()
                ? normalizeCanonicalUrl(baseUri)
                : structure.canonicalUrl;
        String plainText = extractMainContentPlainText(rawHtml, structure.mainStart, structure.mainEnd);
        List<ExtractedLink> links = extractSameSiteHtmlLinks(rawHtml, baseUri);
        PageVersionHints versionHints = extractExplicitVersions(
                canonicalUrl,
                title,
                plainText,
                modNameHint,
                modIdHint);

        return new ExtractedDocument(title, canonicalUrl, plainText, links, versionHints);
    }

    public static ExtractedDocument extractHtml(String rawHtml, URI baseUri) {
        return extractHtml(rawHtml, baseUri, "", "");
    }

    /**
     * Converts raw HTML to clean main-content plain text with headings, paragraphs, and list items
     * preserved, in strict linear time.
     */
    public static String htmlToPlainText(String rawHtml) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }
        HtmlStructure structure = scanHtmlStructure(rawHtml, null);
        return extractMainContentPlainText(rawHtml, structure.mainStart, structure.mainEnd);
    }

    /**
     * Extracts clean readable text, title, same-site links, and explicit page version hints from
     * Markdown content in strict linear time.
     */
    public static ExtractedDocument extractMarkdown(
            String rawMarkdown, URI baseUri, String modNameHint, String modIdHint) {
        String canonicalUrl = normalizeCanonicalUrl(baseUri);
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return new ExtractedDocument(
                    "", canonicalUrl, "", List.of(), PageVersionHints.EMPTY);
        }

        FrontmatterSplit split = splitYamlFrontmatter(rawMarkdown);
        String frontmatterText = split.frontmatter;
        String frontmatterTitle = capTitle(extractYamlTitle(frontmatterText));
        String working = split.body;

        List<ExtractedLink> links = extractSameSiteMarkdownLinks(working, baseUri);
        String plainText = markdownToPlainTextInternal(working);

        String title = frontmatterTitle;
        if (title.isEmpty()) {
            title = capTitle(extractFirstMarkdownHeading(working));
        }
        if (title.isEmpty() && baseUri != null) {
            title = capTitle(inferTitleFromPath(baseUri.getPath()));
        }

        String versionScanText = frontmatterText.isEmpty()
                ? plainText
                : (frontmatterText + "\n" + plainText);
        PageVersionHints versionHints = extractExplicitVersions(
                canonicalUrl, title, versionScanText, modNameHint, modIdHint);

        return new ExtractedDocument(title, canonicalUrl, plainText, links, versionHints);
    }

    public static ExtractedDocument extractMarkdown(String rawMarkdown, URI baseUri) {
        return extractMarkdown(rawMarkdown, baseUri, "", "");
    }

    /**
     * Converts raw Markdown to readable plain text while preserving headings and paragraphs, in
     * strict linear time.
     */
    public static String markdownToPlainText(String rawMarkdown) {
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return "";
        }
        FrontmatterSplit split = splitYamlFrontmatter(rawMarkdown);
        return markdownToPlainTextInternal(split.body);
    }

    /**
     * Extracts clean plain text from an already-plain-text source in strict linear time, converting
     * MediaWiki {@code == Heading ==} markers to {@code ## Heading} and decoding entities once.
     */
    public static ExtractedDocument extractPlainText(
            String rawText, String title, URI baseUri, String modNameHint, String modIdHint) {
        String canonicalUrl = normalizeCanonicalUrl(baseUri);
        String cleanTitle = capTitle(cleanInlineText(title));
        if (rawText == null || rawText.isBlank()) {
            return new ExtractedDocument(
                    cleanTitle, canonicalUrl, "", List.of(), PageVersionHints.EMPTY);
        }

        String stripped = stripCommentsAndActiveHtmlForText(rawText, false);
        String normalized = normalizePlainTextHeadings(stripped);
        String decoded = decodeHtmlEntitiesOnce(normalized);
        String plain = finalizeCleanText(decoded);

        if (cleanTitle.isEmpty() && baseUri != null) {
            cleanTitle = capTitle(inferTitleFromPath(baseUri.getPath()));
        }
        PageVersionHints versionHints = extractExplicitVersions(
                canonicalUrl, cleanTitle, plain, modNameHint, modIdHint);
        return new ExtractedDocument(cleanTitle, canonicalUrl, plain, List.of(), versionHints);
    }

    /**
     * Extracts ONLY versions explicitly stated in non-historical page title or text next to an
     * explicit label, and ONLY when exactly one distinct version is stated.
     *
     * <p>NEVER extracts versions from URL path segments or untagged {@code <modName> <number>}
     * prose. Returns {@code ""} whenever zero or multiple distinct versions are found.
     */
    public static PageVersionHints extractExplicitVersions(
            String url,
            String title,
            String plainText,
            String modNameHint,
            String modIdHint) {
        String safeTitle = title == null ? "" : title.trim();
        String safeText = plainText == null ? "" : plainText;
        if (safeTitle.isEmpty() && safeText.isBlank()) {
            return PageVersionHints.EMPTY;
        }

        String scanText = stripHistoryTailAndBound(safeText, MAX_VERSION_SCAN_CHARS);
        String combined = safeTitle.isEmpty() ? scanText : (safeTitle + "\n" + scanText);
        if (combined.isBlank()) {
            return PageVersionHints.EMPTY;
        }

        String mcVersion = extractSingleExplicitMcVersion(combined);
        String modVersion = extractSingleExplicitModVersion(combined);
        return new PageVersionHints(mcVersion, modVersion);
    }

    /**
     * Single-pass linear-time HTML entity decoder (named, decimal, hex).
     *
     * <p>Retained under this method name for backwards API compatibility; per A2, entities are
     * decoded strictly ONCE with NO post-decode tag or angle-bracket stripping.
     */
    public static String decodeEntitiesAndReStripActiveHtml(String input) {
        return decodeHtmlEntitiesOnce(input);
    }

    /**
     * Returns true iff {@code candidate} belongs to the same documentation site as {@code base},
     * delegating strictly to {@link UrlSecurityPolicy#isSameSite(URI, URI)}.
     */
    public static boolean isSameSite(URI base, URI candidate) {
        if (base == null || candidate == null
                || base.getUserInfo() != null || candidate.getUserInfo() != null) {
            return false;
        }
        return UrlSecurityPolicy.isSameSite(base, candidate);
    }

    /**
     * Computes a normalized registrable domain by delegating multi-tenant and public-suffix checks
     * strictly to {@link UrlSecurityPolicy#isSameSite(URI, URI)}.
     */
    public static String registrableDomain(String rawHost) {
        String host = stripWww(lower(rawHost));
        if (host.isEmpty() || host.indexOf('.') < 0) {
            return host;
        }
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        host = host.substring(0, end);
        if (host.isEmpty()) {
            return "";
        }
        List<String> parts = splitByChar(host, '.');
        if (parts.size() <= 2) {
            return host;
        }
        // Walk from the shortest 2-label suffix upward until UrlSecurityPolicy considers two
        // distinct synthetic subdomains under that suffix to be same-site.
        for (int labelCount = 2; labelCount < parts.size(); labelCount++) {
            String suffix = joinTail(parts, labelCount);
            if (isSharedSiteSuffix(suffix)) {
                return suffix;
            }
        }
        return host;
    }

    /**
     * Linear-time inline text cleaner: strips HTML comments, active/hidden tags, and remaining raw
     * tags, decodes HTML entities ONCE, strips control/bidi/Minecraft formatting codes, and
     * collapses whitespace to single spaces.
     */
    public static String cleanInlineText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), 512));
        extractInlineTextFromHtmlRange(raw, 0, raw.length(), out, Integer.MAX_VALUE);
        return normalizeInlineWhitespaceAndControl(out);
    }

    // -------------------------------------------------------------------------
    // HTML Pass 1: O(n) structure, metadata (<title>, <h1>, rel=canonical), and
    // main-content container span discovery
    // -------------------------------------------------------------------------

    private static final class ContainerSpan {
        String tagName;
        int contentStart = -1;
        int contentEnd = -1;
        int depth = 0;

        boolean found() {
            return contentStart >= 0;
        }

        void start(String tag, int startOffset) {
            this.tagName = tag;
            this.contentStart = startOffset;
            this.contentEnd = -1;
            this.depth = 1;
        }

        void onTag(String tag, boolean closing, boolean selfClosing, int lt) {
            if (depth <= 0 || !tag.equals(tagName)) {
                return;
            }
            if (closing) {
                depth--;
                if (depth == 0) {
                    contentEnd = lt;
                }
            } else if (!selfClosing && !VOID_ELEMENTS.contains(tag)) {
                depth++;
            }
        }

        int resolvedEnd(int htmlLen) {
            return contentEnd >= 0 ? contentEnd : htmlLen;
        }
    }

    private record HtmlStructure(
            String titleFromTitleTag,
            String titleFromMainH1,
            String titleFromHeaderH1,
            String canonicalUrl,
            int mainStart,
            int mainEnd) {

        String bestTitle() {
            if (!titleFromTitleTag.isEmpty()) {
                return titleFromTitleTag;
            }
            if (!titleFromMainH1.isEmpty()) {
                return titleFromMainH1;
            }
            return titleFromHeaderH1;
        }
    }

    private static HtmlStructure scanHtmlStructure(String html, URI baseUri) {
        int len = html.length();
        String titleFromTitleTag = "";
        String titleFromMainH1 = "";
        String titleFromHeaderH1 = "";
        String canonicalUrl = "";

        ContainerSpan mwSpan = new ContainerSpan();
        ContainerSpan wikiBodySpan = new ContainerSpan();
        ContainerSpan mainSpan = new ContainerSpan();
        ContainerSpan articleSpan = new ContainerSpan();
        ContainerSpan bodySpan = new ContainerSpan();

        String skipTag = null;
        int skipDepth = 0;
        int headDepth = 0;
        int headerDepth = 0;

        boolean inH1 = false;
        boolean h1InHeader = false;
        StringBuilder h1Buf = null;
        int[] tagEndFallbackBudget = {MAX_UNCLOSED_QUOTE_FALLBACKS};

        int pos = 0;
        while (pos < len) {
            int lt = html.indexOf('<', pos);
            if (lt < 0) {
                if (inH1 && skipTag == null && h1Buf != null && h1Buf.length() < 512) {
                    appendDecodedEntitiesOnce(h1Buf, html, pos, len, 512);
                }
                break;
            }
            if (lt > pos && inH1 && skipTag == null && h1Buf != null && h1Buf.length() < 512) {
                appendDecodedEntitiesOnce(h1Buf, html, pos, lt, 512);
            }

            // HTML comment <!-- ... -->
            if (matchesLiteral(html, lt, "<!--")) {
                int commentEnd = html.indexOf("-->", lt + 4);
                if (commentEnd < 0) {
                    break;
                }
                pos = commentEnd + 3;
                continue;
            }

            // CDATA, DOCTYPE, processing instructions
            if (lt + 1 < len && (html.charAt(lt + 1) == '!' || html.charAt(lt + 1) == '?')) {
                if (matchesLiteralIgnoreCase(html, lt, "<![cdata[")) {
                    int cdataEnd = html.indexOf("]]>", lt + 9);
                    if (cdataEnd < 0) {
                        break;
                    }
                    pos = cdataEnd + 3;
                    continue;
                }
                int gt = html.indexOf('>', lt + 2);
                if (gt < 0) {
                    break;
                }
                pos = gt + 1;
                continue;
            }

            if (!isLikelyTagStart(html, lt, len)) {
                if (inH1 && skipTag == null && h1Buf != null && h1Buf.length() < 512) {
                    h1Buf.append('<');
                }
                pos = lt + 1;
                continue;
            }

            int gt = findTagEnd(html, lt, len, tagEndFallbackBudget);
            if (gt < 0) {
                // Truncated tag at EOF: finish cleanly in O(n)
                break;
            }

            boolean needAttrs = skipTag == null;
            ParsedTag tag = parseTag(html, lt, gt, needAttrs);
            String tagName = tag.name;

            // Rawtext <script> and <style>: ALWAYS end ONLY at their own closing tag
            if (!tag.closing && ("script".equals(tagName) || "style".equals(tagName))) {
                pos = skipRawTextElement(html, gt + 1, len, tagName);
                continue;
            }

            // RCDATA <title>: always ends at </title> (or EOF)
            if (!tag.closing && "title".equals(tagName)) {
                int closeStart = findRawTextCloseStart(html, gt + 1, len, "title");
                if (closeStart < 0) {
                    // Unclosed <title> reaches EOF cleanly in O(n)
                    break;
                }
                if (skipTag == null && titleFromTitleTag.isEmpty()) {
                    StringBuilder tb = new StringBuilder(Math.min(closeStart - (gt + 1), 256));
                    appendDecodedEntitiesOnce(tb, html, gt + 1, closeStart, 512);
                    titleFromTitleTag = normalizeInlineWhitespaceAndControl(tb);
                }
                pos = advancePastTagClose(html, closeStart, len);
                continue;
            }

            if (skipTag != null) {
                if (tagName.equals(skipTag)) {
                    if (tag.closing) {
                        skipDepth--;
                        if (skipDepth == 0) {
                            skipTag = null;
                        }
                    } else if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                        skipDepth++;
                    }
                }
                pos = gt + 1;
                continue;
            }

            // Track <head> (HTML5: <body>, <main>, or <article> implicitly closes an unclosed <head>)
            if ("head".equals(tagName)) {
                if (!tag.closing && !tag.selfClosing) {
                    headDepth++;
                } else if (tag.closing && headDepth > 0) {
                    headDepth--;
                }
                pos = gt + 1;
                continue;
            }
            if (headDepth > 0 && !tag.closing
                    && ("body".equals(tagName) || "main".equals(tagName) || "article".equals(tagName))) {
                headDepth = 0;
            }

            // Canonical link extraction (allowed inside <head> or document top)
            if (!tag.closing && "link".equals(tagName) && canonicalUrl.isEmpty()) {
                String rel = lower(decodeAttrIfNeeded(tag.attrs.get("rel")));
                if (!rel.isEmpty() && hasSpaceTokenIgnoreCase(rel, "canonical")) {
                    String href = tag.attrs.get("href");
                    if (href != null && !href.isBlank()) {
                        URI resolved = resolveCandidateUri(baseUri, decodeHtmlEntitiesOnce(href.trim()));
                        if (resolved != null && isSafeCanonicalCandidate(baseUri, resolved)) {
                            canonicalUrl = stripFragment(resolved);
                        }
                    }
                }
                pos = gt + 1;
                continue;
            }

            // Inside <head>, only <title> and <link rel="canonical"> matter
            if (headDepth > 0) {
                pos = gt + 1;
                continue;
            }

            // Update already-open container depths BEFORE checking skip/new-container rules,
            // EXCEPT skip elements (which open & close as balanced units inside the container).
            boolean hiddenOrExcludedStructure = !tag.closing && (
                    EXCLUDED_STRUCTURE_SCAN_TAGS.contains(tagName)
                            || isHiddenElement(tag.attrs)
                            || (inH1 && hasExcludedClass(tag.attrs, EXCLUDED_TEXT_CLASSES, true)));

            if (hiddenOrExcludedStructure) {
                if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                    skipTag = tagName;
                    skipDepth = 1;
                }
                pos = gt + 1;
                continue;
            }

            // Track <header> separately so <header><h1> is captured as fallback without treating
            // anything inside <header> as main content.
            if ("header".equals(tagName)) {
                if (!tag.closing && !tag.selfClosing) {
                    headerDepth++;
                } else if (tag.closing && headerDepth > 0) {
                    headerDepth--;
                }
                // Still update open container spans if a <header> appears inside <main>/<body>
                mwSpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
                wikiBodySpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
                mainSpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
                articleSpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
                bodySpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
                pos = gt + 1;
                continue;
            }

            if (headerDepth > 0 && !tag.closing
                    && ("main".equals(tagName) || "article".equals(tagName) || "footer".equals(tagName))) {
                headerDepth = 0;
            }

            // Track <h1> for fallback title
            if ("h1".equals(tagName)) {
                if (!tag.closing && !tag.selfClosing) {
                    boolean wantThisH1 = headerDepth == 0
                            ? titleFromMainH1.isEmpty()
                            : (titleFromMainH1.isEmpty() && titleFromHeaderH1.isEmpty());
                    if (wantThisH1) {
                        inH1 = true;
                        h1InHeader = headerDepth > 0;
                        h1Buf = new StringBuilder(128);
                    }
                } else if (tag.closing && inH1) {
                    String candidate = normalizeInlineWhitespaceAndControl(h1Buf);
                    if (!candidate.isEmpty()) {
                        if (!h1InHeader && titleFromMainH1.isEmpty()) {
                            titleFromMainH1 = candidate;
                        } else if (h1InHeader && titleFromHeaderH1.isEmpty()) {
                            titleFromHeaderH1 = candidate;
                        }
                    }
                    inH1 = false;
                    h1Buf = null;
                }
            }

            // Update existing open container spans
            mwSpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
            wikiBodySpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
            mainSpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
            articleSpan.onTag(tagName, tag.closing, tag.selfClosing, lt);
            bodySpan.onTag(tagName, tag.closing, tag.selfClosing, lt);

            // Detect new main-content containers (not inside <header>, not void/self-closing)
            if (!tag.closing && !tag.selfClosing && !VOID_ELEMENTS.contains(tagName) && headerDepth == 0) {
                if (!mwSpan.found() || !wikiBodySpan.found()) {
                    String idAttr = decodeAttrIfNeeded(tag.attrs.get("id"));
                    if (!mwSpan.found() && "mw-content-text".equalsIgnoreCase(idAttr)) {
                        mwSpan.start(tagName, gt + 1);
                    } else if (!wikiBodySpan.found() && "wiki-body".equalsIgnoreCase(idAttr)) {
                        // Prefer #wiki-body over #wiki-content so GitHub Wiki sidebars/footers stay excluded.
                        wikiBodySpan.start(tagName, gt + 1);
                    }
                }
                if (!mainSpan.found()
                        && ("main".equals(tagName)
                                || "main".equalsIgnoreCase(decodeAttrIfNeeded(tag.attrs.get("role"))))) {
                    mainSpan.start(tagName, gt + 1);
                }
                if (!articleSpan.found() && "article".equals(tagName)) {
                    articleSpan.start(tagName, gt + 1);
                }
                if (!bodySpan.found() && "body".equals(tagName)) {
                    bodySpan.start(tagName, gt + 1);
                }
            }

            pos = gt + 1;
        }

        if (inH1 && h1Buf != null) {
            String candidate = normalizeInlineWhitespaceAndControl(h1Buf);
            if (!candidate.isEmpty()) {
                if (!h1InHeader && titleFromMainH1.isEmpty()) {
                    titleFromMainH1 = candidate;
                } else if (h1InHeader && titleFromHeaderH1.isEmpty()) {
                    titleFromHeaderH1 = candidate;
                }
            }
        }

        int mainStart = 0;
        int mainEnd = len;
        if (mwSpan.found()) {
            mainStart = mwSpan.contentStart;
            mainEnd = mwSpan.resolvedEnd(len);
        } else if (wikiBodySpan.found()) {
            mainStart = wikiBodySpan.contentStart;
            mainEnd = wikiBodySpan.resolvedEnd(len);
        } else if (mainSpan.found()) {
            mainStart = mainSpan.contentStart;
            mainEnd = mainSpan.resolvedEnd(len);
        } else if (articleSpan.found()) {
            mainStart = articleSpan.contentStart;
            mainEnd = articleSpan.resolvedEnd(len);
        } else if (bodySpan.found()) {
            mainStart = bodySpan.contentStart;
            mainEnd = bodySpan.resolvedEnd(len);
        }

        return new HtmlStructure(
                titleFromTitleTag, titleFromMainH1, titleFromHeaderH1, canonicalUrl, mainStart, mainEnd);
    }

    // -------------------------------------------------------------------------
    // HTML Pass 2: O(n) main-content plain-text extraction (A2 + A3)
    // -------------------------------------------------------------------------

    private static String extractMainContentPlainText(String html, int start, int end) {
        if (start >= end) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(end - start, MAX_EXTRACTED_TEXT_CHARS + 1024));
        StringBuilder headingBuf = new StringBuilder(128);
        boolean inHeading = false;
        int tableDepth = 0;
        boolean inTableRow = false;
        boolean rowHasCell = false;
        String skipTag = null;
        int skipDepth = 0;
        int[] tagEndFallbackBudget = {MAX_UNCLOSED_QUOTE_FALLBACKS};

        int pos = start;
        while (pos < end) {
            int lt = html.indexOf('<', pos, end);
            if (lt < 0) {
                if (skipTag == null) {
                    appendHtmlText(inHeading ? headingBuf : out, html, pos, end,
                            !inHeading && (tableDepth > 0 || inTableRow));
                }
                break;
            }
            if (lt > pos && skipTag == null) {
                appendHtmlText(inHeading ? headingBuf : out, html, pos, lt,
                        !inHeading && (tableDepth > 0 || inTableRow));
            }

            // HTML comment
            if (lt + 4 <= end && matchesLiteral(html, lt, "<!--")) {
                int commentEnd = html.indexOf("-->", lt + 4, end);
                if (commentEnd < 0) {
                    break;
                }
                pos = commentEnd + 3;
                continue;
            }

            // CDATA / DOCTYPE / processing instruction
            if (lt + 1 < end && (html.charAt(lt + 1) == '!' || html.charAt(lt + 1) == '?')) {
                if (lt + 9 <= end && matchesLiteralIgnoreCase(html, lt, "<![cdata[")) {
                    int cdataEnd = html.indexOf("]]>", lt + 9, end);
                    if (cdataEnd < 0) {
                        break;
                    }
                    if (skipTag == null) {
                        (inHeading ? headingBuf : out).append(html, lt + 9, cdataEnd);
                    }
                    pos = cdataEnd + 3;
                    continue;
                }
                int gt = html.indexOf('>', lt + 2, end);
                if (gt < 0) {
                    break;
                }
                pos = gt + 1;
                continue;
            }

            if (!isLikelyTagStart(html, lt, end)) {
                if (skipTag == null) {
                    (inHeading ? headingBuf : out).append('<');
                }
                pos = lt + 1;
                continue;
            }

            int gt = findTagEnd(html, lt, end, tagEndFallbackBudget);
            if (gt < 0) {
                // Truncated tag at end of slice
                break;
            }

            ParsedTag tag = parseTag(html, lt, gt, skipTag == null);
            String tagName = tag.name;

            // Rawtext <script> / <style> end ONLY at </script> / </style>
            if (!tag.closing && ("script".equals(tagName) || "style".equals(tagName))) {
                pos = skipRawTextElement(html, gt + 1, end, tagName);
                continue;
            }

            // RCDATA <title>
            if (!tag.closing && "title".equals(tagName)) {
                pos = skipRawTextElement(html, gt + 1, end, "title");
                continue;
            }

            if (skipTag != null) {
                if (tagName.equals(skipTag)) {
                    if (tag.closing) {
                        skipDepth--;
                        if (skipDepth == 0) {
                            skipTag = null;
                        }
                    } else if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                        skipDepth++;
                    }
                }
                pos = gt + 1;
                continue;
            }

            // Check excluded tags, hidden attributes, and excluded classes
            if (!tag.closing && shouldSkipTextElement(tagName, tag.attrs)) {
                if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                    skipTag = tagName;
                    skipDepth = 1;
                }
                pos = gt + 1;
                continue;
            }

            // Emit structural markers
            if (HEADING_TAGS.contains(tagName)) {
                if (inTableRow) {
                    out.append(' ');
                } else if (!tag.closing) {
                    if (inHeading) {
                        flushHeading(out, headingBuf);
                    }
                    rowHasCell = false;
                    inHeading = !tag.selfClosing;
                    headingBuf.setLength(0);
                } else if (inHeading) {
                    flushHeading(out, headingBuf);
                    inHeading = false;
                }
            } else if ("table".equals(tagName)) {
                if (inHeading) {
                    flushHeading(out, headingBuf);
                    inHeading = false;
                }
                inTableRow = false;
                rowHasCell = false;
                if (!tag.closing && !tag.selfClosing) {
                    if (tableDepth == 0) {
                        out.append("\n\n");
                    } else {
                        appendSingleNewline(out);
                    }
                    tableDepth++;
                } else if (tag.closing && tableDepth > 0) {
                    tableDepth--;
                    if (tableDepth == 0) {
                        out.append("\n\n");
                    } else {
                        appendSingleNewline(out);
                    }
                }
            } else if ("thead".equals(tagName) || "tbody".equals(tagName) || "tfoot".equals(tagName)) {
                if (inHeading) {
                    flushHeading(out, headingBuf);
                    inHeading = false;
                }
                inTableRow = false;
                rowHasCell = false;
                appendSingleNewline(out);
            } else if ("tr".equals(tagName)) {
                if (inHeading) {
                    flushHeading(out, headingBuf);
                    inHeading = false;
                }
                appendSingleNewline(out);
                inTableRow = !tag.closing && !tag.selfClosing;
                rowHasCell = false;
            } else if ("td".equals(tagName) || "th".equals(tagName)) {
                StringBuilder target = inHeading ? headingBuf : out;
                if (!tag.closing) {
                    if (rowHasCell) {
                        target.append(" | ");
                    }
                    rowHasCell = true;
                } else {
                    target.append(' ');
                }
            } else if ("br".equals(tagName) || "hr".equals(tagName)) {
                if (inHeading) {
                    headingBuf.append(' ');
                } else {
                    out.append(inTableRow ? ' ' : '\n');
                }
            } else if ("li".equals(tagName)) {
                if (inTableRow) {
                    out.append(' ');
                } else {
                    if (inHeading) {
                        flushHeading(out, headingBuf);
                        inHeading = false;
                    }
                    rowHasCell = false;
                    out.append(tag.closing ? "\n" : "\n- ");
                }
            } else if (PARAGRAPH_BREAK_TAGS.contains(tagName)) {
                if (inTableRow) {
                    out.append(' ');
                } else {
                    if (inHeading) {
                        flushHeading(out, headingBuf);
                        inHeading = false;
                    }
                    rowHasCell = false;
                    out.append("\n\n");
                }
            } else if (LINE_BREAK_TAGS.contains(tagName)) {
                if (inTableRow) {
                    out.append(' ');
                } else {
                    if (inHeading) {
                        flushHeading(out, headingBuf);
                        inHeading = false;
                    }
                    rowHasCell = false;
                    out.append('\n');
                }
            }

            pos = gt + 1;
        }

        if (inHeading) {
            flushHeading(out, headingBuf);
        }
        return finalizeCleanText(out);
    }

    private static void appendHtmlText(
            StringBuilder target, String html, int from, int to, boolean collapseNewlines) {
        int before = target.length();
        appendDecodedEntitiesOnce(target, html, from, to, Integer.MAX_VALUE);
        if (collapseNewlines) {
            // Keep indented HTML table cells on one line so finalizeCleanText preserves " | " separators.
            for (int k = before; k < target.length(); k++) {
                char ch = target.charAt(k);
                if (ch == '\n' || ch == '\r') {
                    target.setCharAt(k, ' ');
                }
            }
        }
    }

    private static void appendSingleNewline(StringBuilder out) {
        int len = out.length();
        while (len > 0 && (out.charAt(len - 1) == ' ' || out.charAt(len - 1) == '\t')) {
            len--;
        }
        out.setLength(len);
        if (len > 0 && out.charAt(len - 1) != '\n') {
            out.append('\n');
        }
    }

    private static void flushHeading(StringBuilder out, StringBuilder headingBuf) {
        String heading = normalizeInlineWhitespaceAndControl(headingBuf);
        headingBuf.setLength(0);
        if (!heading.isEmpty()) {
            out.append("\n\n## ").append(heading).append('\n');
        }
    }

    private static boolean shouldSkipTextElement(String tagName, Map<String, String> attrs) {
        if (EXCLUDED_TEXT_TAGS.contains(tagName)) {
            return true;
        }
        if (attrs.isEmpty()) {
            return false;
        }
        return isHiddenElement(attrs) || hasExcludedClass(attrs, EXCLUDED_TEXT_CLASSES, true);
    }

    // -------------------------------------------------------------------------
    // HTML Pass 3: O(n) same-site link extraction with A3 filters
    // -------------------------------------------------------------------------

    private static List<ExtractedLink> extractSameSiteHtmlLinks(String html, URI baseUri) {
        if (baseUri == null || html == null || html.isEmpty()) {
            return List.of();
        }
        int len = html.length();
        String baseNormalized = stripFragment(baseUri);
        Map<String, String> uniqueLinks = new LinkedHashMap<>();
        Map<String, String> resolvedHrefCache = new HashMap<>();

        String skipTag = null;
        int skipDepth = 0;

        String activeUrl = null;
        String activeFallbackAnchor = "";
        StringBuilder activeAnchorBuf = new StringBuilder(64);
        int[] tagEndFallbackBudget = {MAX_UNCLOSED_QUOTE_FALLBACKS};

        int pos = 0;
        while (pos < len) {
            int lt = html.indexOf('<', pos);
            if (lt < 0) {
                if (skipTag == null && activeUrl != null && activeAnchorBuf.length() < MAX_LINK_ANCHOR_CHARS) {
                    appendDecodedEntitiesOnce(activeAnchorBuf, html, pos, len, MAX_LINK_ANCHOR_CHARS);
                }
                break;
            }
            if (lt > pos && skipTag == null && activeUrl != null && activeAnchorBuf.length() < MAX_LINK_ANCHOR_CHARS) {
                appendDecodedEntitiesOnce(activeAnchorBuf, html, pos, lt, MAX_LINK_ANCHOR_CHARS);
            }

            if (matchesLiteral(html, lt, "<!--")) {
                int commentEnd = html.indexOf("-->", lt + 4);
                if (commentEnd < 0) {
                    break;
                }
                pos = commentEnd + 3;
                continue;
            }

            if (lt + 1 < len && (html.charAt(lt + 1) == '!' || html.charAt(lt + 1) == '?')) {
                if (matchesLiteralIgnoreCase(html, lt, "<![cdata[")) {
                    int cdataEnd = html.indexOf("]]>", lt + 9);
                    if (cdataEnd < 0) {
                        break;
                    }
                    pos = cdataEnd + 3;
                    continue;
                }
                int gt = html.indexOf('>', lt + 2);
                if (gt < 0) {
                    break;
                }
                pos = gt + 1;
                continue;
            }

            if (!isLikelyTagStart(html, lt, len)) {
                if (skipTag == null && activeUrl != null && activeAnchorBuf.length() < MAX_LINK_ANCHOR_CHARS) {
                    activeAnchorBuf.append('<');
                }
                pos = lt + 1;
                continue;
            }

            int gt = findTagEnd(html, lt, len, tagEndFallbackBudget);
            if (gt < 0) {
                break;
            }

            ParsedTag tag = parseTag(html, lt, gt, skipTag == null);
            String tagName = tag.name;

            if (!tag.closing && ("script".equals(tagName) || "style".equals(tagName) || "title".equals(tagName))) {
                pos = skipRawTextElement(html, gt + 1, len, tagName);
                continue;
            }

            if (skipTag != null) {
                if (tagName.equals(skipTag)) {
                    if (tag.closing) {
                        skipDepth--;
                        if (skipDepth == 0) {
                            skipTag = null;
                        }
                    } else if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                        skipDepth++;
                    }
                }
                pos = gt + 1;
                continue;
            }

            if (!tag.closing && shouldSkipLinkElement(tagName, tag.attrs)) {
                if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                    skipTag = tagName;
                    skipDepth = 1;
                }
                pos = gt + 1;
                continue;
            }

            if ("a".equals(tagName)) {
                if (!tag.closing) {
                    // HTML5: opening <a> implicitly ends any previous unclosed <a>
                    if (activeUrl != null) {
                        recordExtractedLink(uniqueLinks, activeUrl, activeAnchorBuf, activeFallbackAnchor);
                        activeUrl = null;
                        activeFallbackAnchor = "";
                        activeAnchorBuf.setLength(0);
                        if (uniqueLinks.size() >= MAX_EXTRACTED_LINKS) {
                            break;
                        }
                    }
                    String rawHref = tag.attrs.get("href");
                    if (rawHref != null && !rawHref.isBlank()) {
                        String cleanUrl = resolveAllowedSameSiteHtmlHref(
                                rawHref, baseUri, baseNormalized, resolvedHrefCache);
                        if (!cleanUrl.isEmpty()) {
                            String ariaLabel = tag.attrs.get("aria-label");
                            String titleAttr = tag.attrs.get("title");
                            String fallback = ariaLabel != null ? ariaLabel : (titleAttr != null ? titleAttr : "");
                            if (tag.selfClosing) {
                                recordExtractedLink(uniqueLinks, cleanUrl, activeAnchorBuf, fallback);
                                if (uniqueLinks.size() >= MAX_EXTRACTED_LINKS) {
                                    break;
                                }
                            } else {
                                activeUrl = cleanUrl;
                                activeFallbackAnchor = fallback;
                                activeAnchorBuf.setLength(0);
                            }
                        }
                    }
                } else if (activeUrl != null) {
                    recordExtractedLink(uniqueLinks, activeUrl, activeAnchorBuf, activeFallbackAnchor);
                    activeUrl = null;
                    activeFallbackAnchor = "";
                    activeAnchorBuf.setLength(0);
                    if (uniqueLinks.size() >= MAX_EXTRACTED_LINKS) {
                        break;
                    }
                }
            }

            pos = gt + 1;
        }

        if (activeUrl != null && uniqueLinks.size() < MAX_EXTRACTED_LINKS) {
            recordExtractedLink(uniqueLinks, activeUrl, activeAnchorBuf, activeFallbackAnchor);
        }

        if (uniqueLinks.isEmpty()) {
            return List.of();
        }
        List<ExtractedLink> out = new ArrayList<>(uniqueLinks.size());
        for (Map.Entry<String, String> entry : uniqueLinks.entrySet()) {
            out.add(new ExtractedLink(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(out);
    }

    private static boolean shouldSkipLinkElement(String tagName, Map<String, String> attrs) {
        if (EXCLUDED_LINK_SCAN_TAGS.contains(tagName)) {
            return true;
        }
        if (attrs.isEmpty()) {
            return false;
        }
        return isHiddenElement(attrs) || hasExcludedClass(attrs, EXCLUDED_LINK_CLASSES, false);
    }

    private static String resolveAllowedSameSiteHtmlHref(
            String rawHref,
            URI baseUri,
            String baseNormalized,
            Map<String, String> cache) {
        String cached = cache.get(rawHref);
        if (cached != null) {
            return cached;
        }
        String result = "";
        String href = decodeHtmlEntitiesOnce(rawHref.trim()).trim();
        if (!shouldSkipHref(href) && !hasRawQueryString(href)) {
            URI resolved = resolveCandidateUri(baseUri, href);
            if (resolved != null
                    && resolved.getRawQuery() == null
                    && isSameSite(baseUri, resolved)
                    && !isStaticAssetPath(resolved.getPath())
                    && !isNonArticleMediaWikiPath(resolved.getRawPath())) {
                String cleanUrl = stripFragment(resolved);
                if (!cleanUrl.isEmpty() && !cleanUrl.equalsIgnoreCase(baseNormalized)) {
                    result = cleanUrl;
                }
            }
        }
        if (cache.size() < MAX_LINK_CACHE_ENTRIES) {
            cache.put(rawHref, result);
        }
        return result;
    }

    private static void recordExtractedLink(
            Map<String, String> uniqueLinks,
            String cleanUrl,
            StringBuilder anchorBuf,
            String fallbackAnchor) {
        String anchor = normalizeInlineWhitespaceAndControl(anchorBuf);
        if (anchor.isEmpty() && fallbackAnchor != null && !fallbackAnchor.isEmpty()) {
            anchor = cleanInlineText(fallbackAnchor);
        }
        String existing = uniqueLinks.get(cleanUrl);
        if (existing == null || (existing.isEmpty() && !anchor.isEmpty())) {
            uniqueLinks.put(cleanUrl, anchor);
        }
    }

    private static boolean hasRawQueryString(String href) {
        int q = href.indexOf('?');
        if (q < 0) {
            return false;
        }
        int hash = href.indexOf('#');
        return hash < 0 || q < hash;
    }

    private static boolean isNonArticleMediaWikiPath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return false;
        }
        int len = rawPath.length();
        int segStart = 0;
        while (segStart <= len) {
            int slash = rawPath.indexOf('/', segStart);
            int segEnd = slash < 0 ? len : slash;
            if (segEnd > segStart) {
                String decoded = percentDecodeUtf8Lenient(rawPath, segStart, segEnd);
                int colon = decoded.indexOf(':');
                if (colon > 0) {
                    String ns = decoded.substring(0, colon)
                            .trim()
                            .toLowerCase(Locale.ROOT)
                            .replace(' ', '_');
                    if (NON_ARTICLE_MW_NAMESPACES.contains(ns) || ns.endsWith("_talk")) {
                        return true;
                    }
                }
            }
            if (slash < 0) {
                break;
            }
            segStart = slash + 1;
        }
        return false;
    }

    private static String percentDecodeUtf8Lenient(String s, int start, int end) {
        if (start >= end) {
            return "";
        }
        int pct = s.indexOf('%', start, end);
        if (pct < 0) {
            return s.substring(start, end);
        }
        byte[] buf = new byte[end - start];
        int outLen = 0;
        int i = start;
        while (i < end) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < end) {
                int hi = hexDigit(s.charAt(i + 1));
                int lo = hexDigit(s.charAt(i + 2));
                if (hi >= 0 && lo >= 0) {
                    buf[outLen++] = (byte) ((hi << 4) | lo);
                    i += 3;
                    continue;
                }
            }
            if (c < 0x80) {
                buf[outLen++] = (byte) c;
                i++;
            } else {
                // Non-ASCII character already decoded in string: flush/encode UTF-8 bytes
                byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                if (outLen + utf8.length > buf.length) {
                    byte[] grown = new byte[Math.max(buf.length * 2, outLen + utf8.length)];
                    System.arraycopy(buf, 0, grown, 0, outLen);
                    buf = grown;
                }
                System.arraycopy(utf8, 0, buf, outLen, utf8.length);
                outLen += utf8.length;
                i++;
            }
        }
        return new String(buf, 0, outLen, StandardCharsets.UTF_8);
    }

    // -------------------------------------------------------------------------
    // O(n) Markdown Extraction (A1 + A2)
    // -------------------------------------------------------------------------

    private record FrontmatterSplit(String frontmatter, String body) {}

    private static FrontmatterSplit splitYamlFrontmatter(String rawMarkdown) {
        int len = rawMarkdown.length();
        int firstLineEnd = -1;
        if (len >= 4 && rawMarkdown.startsWith("---\n")) {
            firstLineEnd = 4;
        } else if (len >= 5 && rawMarkdown.startsWith("---\r\n")) {
            firstLineEnd = 5;
        }
        if (firstLineEnd < 0) {
            return new FrontmatterSplit("", rawMarkdown);
        }

        int scanLimit = Math.min(len, firstLineEnd + MAX_FRONTMATTER_SCAN_CHARS);
        int searchEnd = Math.min(len, scanLimit + 2);
        int lineStart = firstLineEnd;
        while (lineStart < scanLimit) {
            int nl = rawMarkdown.indexOf('\n', lineStart, searchEnd);
            int lineEnd;
            int bodyStart;
            if (nl >= 0 && nl <= scanLimit) {
                lineEnd = nl;
                bodyStart = nl + 1;
            } else if (nl == scanLimit + 1 && rawMarkdown.charAt(scanLimit) == '\r') {
                lineEnd = scanLimit;
                bodyStart = nl + 1;
            } else if (nl < 0 && scanLimit == len) {
                lineEnd = len;
                bodyStart = len;
            } else {
                break;
            }
            int contentEnd = (lineEnd > lineStart && rawMarkdown.charAt(lineEnd - 1) == '\r')
                    ? lineEnd - 1
                    : lineEnd;
            if (contentEnd - lineStart == 3
                    && rawMarkdown.charAt(lineStart) == '-'
                    && rawMarkdown.charAt(lineStart + 1) == '-'
                    && rawMarkdown.charAt(lineStart + 2) == '-') {
                String fm = rawMarkdown.substring(firstLineEnd, lineStart);
                return new FrontmatterSplit(fm, rawMarkdown.substring(bodyStart));
            }
            if (nl < 0 || nl >= scanLimit) {
                break;
            }
            lineStart = nl + 1;
        }
        return new FrontmatterSplit("", rawMarkdown);
    }

    private static String extractYamlTitle(String frontmatter) {
        if (frontmatter == null || frontmatter.isEmpty()) {
            return "";
        }
        int len = frontmatter.length();
        int pos = 0;
        while (pos < len) {
            int nl = frontmatter.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            int lineEnd = (end > pos && frontmatter.charAt(end - 1) == '\r') ? end - 1 : end;
            int s = skipHorizontalWs(frontmatter, pos, lineEnd);
            if (lineEnd - s >= 6 && frontmatter.regionMatches(true, s, "title", 0, 5)) {
                int afterKey = skipHorizontalWs(frontmatter, s + 5, lineEnd);
                if (afterKey < lineEnd && frontmatter.charAt(afterKey) == ':') {
                    int valStart = skipHorizontalWs(frontmatter, afterKey + 1, lineEnd);
                    int valEnd = trimHorizontalWsEnd(frontmatter, valStart, lineEnd);
                    if (valEnd - valStart >= 2) {
                        char first = frontmatter.charAt(valStart);
                        char last = frontmatter.charAt(valEnd - 1);
                        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                            valStart++;
                            valEnd--;
                        }
                    }
                    if (valEnd > valStart) {
                        String cleaned = cleanInlineText(frontmatter.substring(valStart, valEnd));
                        if (!cleaned.isEmpty()) {
                            return cleaned;
                        }
                    }
                }
            }
            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }
        return "";
    }

    private static String extractFirstMarkdownHeading(String markdown) {
        if (markdown == null || markdown.isEmpty()) {
            return "";
        }
        int len = markdown.length();
        int pos = 0;
        boolean inFence = false;
        while (pos < len) {
            int nl = markdown.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            int lineEnd = (end > pos && markdown.charAt(end - 1) == '\r') ? end - 1 : end;
            int s = skipHorizontalWs(markdown, pos, lineEnd);
            int e = trimHorizontalWsEnd(markdown, s, lineEnd);
            if (isCodeFenceLine(markdown, s, e)) {
                inFence = !inFence;
            } else if (!inFence) {
                int headingTextStart = parseMarkdownHeadingStart(markdown, s, e);
                if (headingTextStart >= 0) {
                    int headingTextEnd = trimTrailingHashes(markdown, headingTextStart, e);
                    if (headingTextEnd > headingTextStart) {
                        StringBuilder sb = new StringBuilder(Math.min(headingTextEnd - headingTextStart, 256));
                        appendProcessedMarkdownInline(markdown, headingTextStart, headingTextEnd, sb, null);
                        String cleaned = cleanInlineText(sb.toString());
                        if (!cleaned.isEmpty()) {
                            return cleaned;
                        }
                    }
                }
            }
            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }
        return "";
    }

    private static List<ExtractedLink> extractSameSiteMarkdownLinks(String markdown, URI baseUri) {
        if (baseUri == null || markdown == null || markdown.isBlank()) {
            return List.of();
        }
        String baseNormalized = stripFragment(baseUri);
        Map<String, String> uniqueLinks = new LinkedHashMap<>();
        Map<String, String> hrefCache = new HashMap<>();

        int len = markdown.length();
        int pos = 0;
        while (pos < len && uniqueLinks.size() < MAX_EXTRACTED_LINKS) {
            int nl = markdown.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            int lineEnd = (end > pos && markdown.charAt(end - 1) == '\r') ? end - 1 : end;

            scanMarkdownLineLinks(markdown, pos, lineEnd, baseUri, baseNormalized, uniqueLinks, hrefCache);

            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }

        if (uniqueLinks.isEmpty()) {
            return List.of();
        }
        List<ExtractedLink> out = new ArrayList<>(uniqueLinks.size());
        for (Map.Entry<String, String> entry : uniqueLinks.entrySet()) {
            out.add(new ExtractedLink(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(out);
    }

    private static void scanMarkdownLineLinks(
            String s,
            int lineStart,
            int lineEnd,
            URI baseUri,
            String baseNormalized,
            Map<String, String> uniqueLinks,
            Map<String, String> hrefCache) {
        int i = lineStart;
        boolean noCloseBracket = false;
        while (i < lineEnd && uniqueLinks.size() < MAX_EXTRACTED_LINKS) {
            int open = s.indexOf('[', i, lineEnd);
            if (open < 0 || noCloseBracket) {
                break;
            }
            boolean isImage = open > lineStart && s.charAt(open - 1) == '!';
            int close = findFlatCloseBracketOnLine(s, open + 1, lineEnd);
            if (close < 0) {
                // Either hit another '[' (returned as negative offset -(nextOpen + 1)) or no ']' on line
                if (close == Integer.MIN_VALUE) {
                    noCloseBracket = true;
                    break;
                }
                int nextOpen = -close - 1;
                i = nextOpen;
                continue;
            }
            if (!isImage && close + 1 < lineEnd && s.charAt(close + 1) == '(') {
                ParenUrlMatch urlMatch = parseMarkdownLinkParen(s, close + 2, lineEnd);
                if (urlMatch != null) {
                    String rawHref = s.substring(urlMatch.urlStart, urlMatch.urlEnd).trim();
                    String cleanUrl = resolveAllowedSameSiteMarkdownHref(
                            rawHref, baseUri, baseNormalized, hrefCache);
                    if (!cleanUrl.isEmpty()) {
                        String anchor = cleanInlineText(s.substring(open + 1, close));
                        uniqueLinks.putIfAbsent(cleanUrl, anchor);
                    }
                    i = urlMatch.closeParen + 1;
                    continue;
                }
            }
            i = close + 1;
        }
    }

    private static String resolveAllowedSameSiteMarkdownHref(
            String rawHref,
            URI baseUri,
            String baseNormalized,
            Map<String, String> cache) {
        String cached = cache.get(rawHref);
        if (cached != null) {
            return cached;
        }
        String result = "";
        if (!shouldSkipHref(rawHref)) {
            URI resolved = resolveCandidateUri(baseUri, rawHref);
            if (resolved != null && isSameSite(baseUri, resolved) && !isStaticAssetPath(resolved.getPath())) {
                String cleanUrl = stripFragment(resolved);
                if (!cleanUrl.isEmpty() && !cleanUrl.equalsIgnoreCase(baseNormalized)) {
                    result = cleanUrl;
                }
            }
        }
        if (cache.size() < MAX_LINK_CACHE_ENTRIES) {
            cache.put(rawHref, result);
        }
        return result;
    }

    private static String markdownToPlainTextInternal(String rawMarkdown) {
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return "";
        }
        // Pass 1: O(n) strip HTML comments, active/hidden HTML blocks, and convert inline HTML tags
        // BEFORE entity decoding (never strip angle brackets after entity decoding!).
        String htmlStripped = stripCommentsAndActiveHtmlForText(rawMarkdown, true);

        // Pass 2: O(n) line-by-line Markdown block & inline normalization
        int len = htmlStripped.length();
        StringBuilder out = new StringBuilder(Math.min(len, MAX_EXTRACTED_TEXT_CHARS + 1024));
        int pos = 0;
        boolean pendingBlankLine = false;

        while (pos < len) {
            int nl = htmlStripped.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            int lineEnd = (end > pos && htmlStripped.charAt(end - 1) == '\r') ? end - 1 : end;

            int s = skipHorizontalWs(htmlStripped, pos, lineEnd);
            int e = trimHorizontalWsEnd(htmlStripped, s, lineEnd);

            if (s >= e) {
                if (out.length() > 0) {
                    pendingBlankLine = true;
                }
            } else if (isCodeFenceLine(htmlStripped, s, e) || isMarkdownHrLine(htmlStripped, s, e)) {
                if (out.length() > 0) {
                    pendingBlankLine = true;
                }
            } else if (isMarkdownTableSeparatorLine(htmlStripped, s, e)
                    || isMarkdownRefDefLine(htmlStripped, s, e)) {
                // Drop reference link definitions and Markdown table separator rows
            } else {
                int headingStart = parseMarkdownHeadingStart(htmlStripped, s, e);
                if (headingStart >= 0) {
                    int headingEnd = trimTrailingHashes(htmlStripped, headingStart, e);
                    if (headingEnd > headingStart) {
                        out.append("\n\n## ");
                        appendProcessedMarkdownInline(htmlStripped, headingStart, headingEnd, out, null);
                        out.append('\n');
                        pendingBlankLine = false;
                    }
                } else {
                    if (out.length() > 0) {
                        out.append('\n');
                        if (pendingBlankLine) {
                            out.append('\n');
                        }
                    }
                    pendingBlankLine = false;
                    appendProcessedMarkdownInline(htmlStripped, s, e, out, null);
                }
            }

            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }

        // Single-pass entity decode (NO post-decode tag stripping!) + O(n) clean finalization
        String decoded = decodeHtmlEntitiesOnce(out.toString());
        return finalizeCleanText(decoded);
    }

    /**
     * Single-pass linear scanner over one Markdown line stripping badges {@code [![alt](img)](url)},
     * images {@code ![alt](url)}, replacing inline/ref links with anchor text, and removing inline
     * formatting markers ({@code **}, {@code __}, {@code ~~}, backticks).
     */
    private static void appendProcessedMarkdownInline(
            String s,
            int start,
            int end,
            StringBuilder out,
            List<ExtractedLink> unused) {
        int i = start;
        boolean noCloseBracket = false;
        while (i < end) {
            char c = s.charAt(i);

            // Inline formatting markers: **, __, ~~, `+
            if (c == '`') {
                while (i < end && s.charAt(i) == '`') {
                    i++;
                }
                continue;
            }
            if ((c == '*' || c == '_' || c == '~') && i + 1 < end && s.charAt(i + 1) == c) {
                i += 2;
                continue;
            }

            // Badge link: [![alt](img)](url)
            if (c == '[' && !noCloseBracket && i + 2 < end && s.charAt(i + 1) == '!' && s.charAt(i + 2) == '[') {
                int badgeEnd = tryMatchMarkdownBadge(s, i, end);
                if (badgeEnd > i) {
                    i = badgeEnd;
                    continue;
                }
            }

            // Image: ![alt](url)
            if (c == '!' && !noCloseBracket && i + 1 < end && s.charAt(i + 1) == '[') {
                int close = findFlatCloseBracketOnLine(s, i + 2, end);
                if (close == Integer.MIN_VALUE) {
                    noCloseBracket = true;
                    out.append(c);
                    i++;
                    continue;
                }
                if (close >= 0 && close + 1 < end && s.charAt(close + 1) == '(') {
                    ParenUrlMatch urlMatch = parseMarkdownLinkParen(s, close + 2, end);
                    if (urlMatch != null) {
                        i = urlMatch.closeParen + 1;
                        continue;
                    }
                }
                out.append(c);
                i++;
                continue;
            }

            // Link [text](url) or reference link [text][ref]
            if (c == '[' && !noCloseBracket) {
                int close = findFlatCloseBracketOnLine(s, i + 1, end);
                if (close == Integer.MIN_VALUE) {
                    noCloseBracket = true;
                    out.append(c);
                    i++;
                    continue;
                }
                if (close < 0) {
                    // Encountered another '[' before ']': copy verbatim up to that next '[' in O(1)
                    int nextOpen = -close - 1;
                    appendWithoutInlineMarkers(s, i, nextOpen, out);
                    i = nextOpen;
                    continue;
                }
                if (close > i + 1 && close + 1 < end) {
                    char next = s.charAt(close + 1);
                    if (next == '(') {
                        ParenUrlMatch urlMatch = parseMarkdownLinkParen(s, close + 2, end);
                        if (urlMatch != null) {
                            appendWithoutInlineMarkers(s, i + 1, close, out);
                            i = urlMatch.closeParen + 1;
                            continue;
                        }
                    } else if (next == '[') {
                        int refClose = findFlatCloseBracketOnLine(s, close + 2, end);
                        if (refClose == Integer.MIN_VALUE) {
                            noCloseBracket = true;
                        } else if (refClose >= 0) {
                            appendWithoutInlineMarkers(s, i + 1, close, out);
                            i = refClose + 1;
                            continue;
                        }
                    }
                }
                out.append(c);
                i++;
                continue;
            }

            out.append(c);
            i++;
        }
    }

    private static void appendWithoutInlineMarkers(String s, int start, int end, StringBuilder out) {
        int i = start;
        while (i < end) {
            char c = s.charAt(i);
            if (c == '`') {
                while (i < end && s.charAt(i) == '`') {
                    i++;
                }
                continue;
            }
            if ((c == '*' || c == '_' || c == '~') && i + 1 < end && s.charAt(i + 1) == c) {
                i += 2;
                continue;
            }
            out.append(c);
            i++;
        }
    }

    private static int tryMatchMarkdownBadge(String s, int start, int end) {
        // Expects s[start..start+2] == "[!["
        int imgClose = findFlatCloseBracketOnLine(s, start + 3, end);
        if (imgClose < 0 || imgClose + 1 >= end || s.charAt(imgClose + 1) != '(') {
            return -1;
        }
        ParenUrlMatch imgUrl = parseMarkdownLinkParen(s, imgClose + 2, end);
        if (imgUrl == null) {
            return -1;
        }
        int outerClose = imgUrl.closeParen + 1;
        if (outerClose + 1 >= end || s.charAt(outerClose) != ']' || s.charAt(outerClose + 1) != '(') {
            return -1;
        }
        ParenUrlMatch outerUrl = parseMarkdownLinkParen(s, outerClose + 2, end);
        return outerUrl == null ? -1 : outerUrl.closeParen + 1;
    }

    /**
     * Scans forward on a single line from {@code from} to {@code lineEnd} looking for {@code ']'}.
     * <ul>
     *   <li>Returns index {@code >= 0} if {@code ']'} is found before any {@code '['}.</li>
     *   <li>Returns {@code -(nextOpen + 1)} if another {@code '['} is hit first (so callers jump
     *       straight to {@code nextOpen} without re-scanning intermediate chars).</li>
     *   <li>Returns {@link Integer#MIN_VALUE} if neither {@code ']'} nor {@code '['} appears before
     *       {@code lineEnd} (so callers know no more closing brackets exist on this line).</li>
     * </ul>
     */
    private static int findFlatCloseBracketOnLine(String s, int from, int lineEnd) {
        for (int j = from; j < lineEnd; j++) {
            char c = s.charAt(j);
            if (c == ']') {
                return j;
            }
            if (c == '[') {
                return -(j + 1);
            }
        }
        return Integer.MIN_VALUE;
    }

    private record ParenUrlMatch(int urlStart, int urlEnd, int closeParen) {}

    /**
     * Parses the {@code url} (and optional quoted title) inside {@code (...)} on a single line in
     * bounded linear time, failing in O(1) on unclosed/malformed syntax.
     */
    private static ParenUrlMatch parseMarkdownLinkParen(String s, int start, int lineEnd) {
        int i = start;
        while (i < lineEnd) {
            char c = s.charAt(i);
            if (c == ')') {
                return new ParenUrlMatch(start, i, i);
            }
            if (c == '(' || c == '\n' || c == '\r') {
                return null;
            }
            if (c == ' ' || c == '\t') {
                int urlEnd = i;
                int j = skipHorizontalWs(s, i, lineEnd);
                if (j >= lineEnd) {
                    return null;
                }
                char next = s.charAt(j);
                if (next == ')') {
                    return new ParenUrlMatch(start, urlEnd, j);
                }
                if (next == '"' || next == '\'') {
                    int closeQuote = s.indexOf(next, j + 1, lineEnd);
                    if (closeQuote < 0) {
                        return null;
                    }
                    int afterQuote = skipHorizontalWs(s, closeQuote + 1, lineEnd);
                    if (afterQuote < lineEnd && s.charAt(afterQuote) == ')') {
                        return new ParenUrlMatch(start, urlEnd, afterQuote);
                    }
                }
                return null;
            }
            i++;
        }
        return null;
    }

    private static boolean isCodeFenceLine(String s, int start, int end) {
        int len = end - start;
        if (len < 3) {
            return false;
        }
        char ch = s.charAt(start);
        if (ch != '`' && ch != '~') {
            return false;
        }
        if (s.charAt(start + 1) != ch || s.charAt(start + 2) != ch) {
            return false;
        }
        int i = start + 3;
        while (i < end && s.charAt(i) == ch) {
            i++;
        }
        for (; i < end; i++) {
            char c = s.charAt(i);
            if (!isAsciiLetterOrDigit(c) && c != '_' && c != '+' && c != '-' && c != ' ' && c != '\t') {
                return false;
            }
        }
        return true;
    }

    private static boolean isMarkdownHrLine(String s, int start, int end) {
        char marker = 0;
        int count = 0;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t') {
                continue;
            }
            if (c == '-' || c == '*' || c == '_') {
                if (marker == 0) {
                    marker = c;
                } else if (c != marker) {
                    return false;
                }
                count++;
            } else {
                return false;
            }
        }
        return count >= 3;
    }

    private static boolean isMarkdownTableSeparatorLine(String s, int start, int end) {
        boolean hasPipe = false;
        int maxDashRun = 0;
        int dashRun = 0;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c == '-') {
                dashRun++;
                if (dashRun > maxDashRun) {
                    maxDashRun = dashRun;
                }
            } else {
                dashRun = 0;
                if (c == '|') {
                    hasPipe = true;
                } else if (c != ':' && c != ' ' && c != '\t') {
                    return false;
                }
            }
        }
        return hasPipe && maxDashRun >= 3;
    }

    private static boolean isMarkdownRefDefLine(String s, int start, int end) {
        if (start >= end || s.charAt(start) != '[') {
            return false;
        }
        int close = findFlatCloseBracketOnLine(s, start + 1, end);
        if (close <= start + 1 || close + 1 >= end || s.charAt(close + 1) != ':') {
            return false;
        }
        int after = skipHorizontalWs(s, close + 2, end);
        return after < end;
    }

    private static int parseMarkdownHeadingStart(String s, int start, int end) {
        int i = start;
        int hashes = 0;
        while (i < end && s.charAt(i) == '#' && hashes < 7) {
            hashes++;
            i++;
        }
        if (hashes < 1 || hashes > 6 || i >= end) {
            return -1;
        }
        char sep = s.charAt(i);
        if (sep != ' ' && sep != '\t') {
            return -1;
        }
        return skipHorizontalWs(s, i, end);
    }

    private static int trimTrailingHashes(String s, int start, int end) {
        int e = trimHorizontalWsEnd(s, start, end);
        int hashEnd = e;
        while (hashEnd > start && s.charAt(hashEnd - 1) == '#') {
            hashEnd--;
        }
        if (hashEnd < e && (hashEnd == start || s.charAt(hashEnd - 1) == ' ' || s.charAt(hashEnd - 1) == '\t')) {
            return trimHorizontalWsEnd(s, start, hashEnd);
        }
        return e;
    }

    private static String normalizePlainTextHeadings(String input) {
        int len = input.length();
        StringBuilder out = new StringBuilder(Math.min(len, MAX_EXTRACTED_TEXT_CHARS + 1024));
        int pos = 0;
        boolean pendingBlankLine = false;

        while (pos < len) {
            int nl = input.indexOf('\n', pos);
            int end = nl < 0 ? len : nl;
            int lineEnd = (end > pos && input.charAt(end - 1) == '\r') ? end - 1 : end;

            int s = skipHorizontalWs(input, pos, lineEnd);
            int e = trimHorizontalWsEnd(input, s, lineEnd);

            if (s >= e) {
                if (out.length() > 0) {
                    pendingBlankLine = true;
                }
            } else {
                String mwHeading = tryParseMediaWikiHeading(input, s, e);
                if (mwHeading != null) {
                    out.append("\n\n## ").append(mwHeading).append('\n');
                    pendingBlankLine = false;
                } else {
                    if (out.length() > 0) {
                        out.append('\n');
                        if (pendingBlankLine) {
                            out.append('\n');
                        }
                    }
                    pendingBlankLine = false;
                    out.append(input, s, e);
                }
            }

            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }
        return out.toString();
    }

    private static String tryParseMediaWikiHeading(String s, int start, int end) {
        int len = end - start;
        if (len < 5 || s.charAt(start) != '=' || s.charAt(end - 1) != '=') {
            return null;
        }
        int left = 0;
        while (start + left < end && s.charAt(start + left) == '=' && left < 7) {
            left++;
        }
        if (left < 2 || left > 6) {
            return null;
        }
        int right = 0;
        while (end - right > start + left && s.charAt(end - 1 - right) == '=' && right < 7) {
            right++;
        }
        if (right < 2 || right > 6) {
            return null;
        }
        int innerStart = skipHorizontalWs(s, start + left, end - right);
        int innerEnd = trimHorizontalWsEnd(s, innerStart, end - right);
        if (innerEnd <= innerStart) {
            return null;
        }
        return s.substring(innerStart, innerEnd);
    }

    /**
     * Linear-time HTML comment, active-tag, and hidden-element stripper for Markdown and plain text.
     * When {@code convertStructuralTags} is {@code true}, also converts inline HTML structural tags
     * ({@code <br>}, {@code <h1>..<h6>}, {@code <p>}, {@code <div>}, etc.) and strips remaining raw
     * HTML tags BEFORE entity decoding.
     */
    private static String stripCommentsAndActiveHtmlForText(String input, boolean convertStructuralTags) {
        if (input == null || input.isEmpty() || input.indexOf('<') < 0) {
            return input == null ? "" : input;
        }
        int len = input.length();
        StringBuilder out = new StringBuilder(len);
        String skipTag = null;
        int skipDepth = 0;
        int[] tagEndFallbackBudget = {MAX_UNCLOSED_QUOTE_FALLBACKS};

        int pos = 0;
        while (pos < len) {
            int lt = input.indexOf('<', pos);
            if (lt < 0) {
                if (skipTag == null) {
                    out.append(input, pos, len);
                }
                break;
            }
            if (lt > pos && skipTag == null) {
                out.append(input, pos, lt);
            }

            if (matchesLiteral(input, lt, "<!--")) {
                int commentEnd = input.indexOf("-->", lt + 4);
                if (commentEnd < 0) {
                    break;
                }
                pos = commentEnd + 3;
                continue;
            }

            if (lt + 1 < len && (input.charAt(lt + 1) == '!' || input.charAt(lt + 1) == '?')) {
                if (matchesLiteralIgnoreCase(input, lt, "<![cdata[")) {
                    int cdataEnd = input.indexOf("]]>", lt + 9);
                    if (cdataEnd < 0) {
                        break;
                    }
                    if (skipTag == null) {
                        out.append(input, lt + 9, cdataEnd);
                    }
                    pos = cdataEnd + 3;
                    continue;
                }
                int gt = input.indexOf('>', lt + 2);
                if (gt < 0) {
                    break;
                }
                pos = gt + 1;
                continue;
            }

            if (!isLikelyTagStart(input, lt, len)) {
                if (skipTag == null) {
                    out.append('<');
                }
                pos = lt + 1;
                continue;
            }

            int gt = findTagEnd(input, lt, len, tagEndFallbackBudget);
            if (gt < 0) {
                break;
            }

            ParsedTag tag = parseTag(input, lt, gt, skipTag == null);
            String tagName = tag.name;

            if (!tag.closing && ("script".equals(tagName) || "style".equals(tagName))) {
                pos = skipRawTextElement(input, gt + 1, len, tagName);
                continue;
            }

            if (skipTag != null) {
                if (tagName.equals(skipTag)) {
                    if (tag.closing) {
                        skipDepth--;
                        if (skipDepth == 0) {
                            skipTag = null;
                        }
                    } else if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                        skipDepth++;
                    }
                }
                pos = gt + 1;
                continue;
            }

            if (!tag.closing && (ACTIVE_ONLY_TAGS.contains(tagName) || isHiddenElement(tag.attrs))) {
                if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                    skipTag = tagName;
                    skipDepth = 1;
                }
                pos = gt + 1;
                continue;
            }

            if (convertStructuralTags) {
                if (HEADING_TAGS.contains(tagName)) {
                    out.append(tag.closing ? "\n" : "\n\n## ");
                } else if ("br".equals(tagName) || "hr".equals(tagName)) {
                    out.append('\n');
                } else if (PARAGRAPH_BREAK_TAGS.contains(tagName)) {
                    out.append("\n\n");
                } else if (LINE_BREAK_TAGS.contains(tagName)) {
                    out.append('\n');
                } else if ("li".equals(tagName)) {
                    out.append(tag.closing ? "\n" : "\n- ");
                } else if ("td".equals(tagName) || "th".equals(tagName)) {
                    if (tag.closing) {
                        out.append(" | ");
                    }
                }
                // Strip other inline HTML tags silently
            } else {
                // Plain text mode: keep non-active angle-bracket text (e.g. /give <player>) intact!
                if (!ACTIVE_ONLY_TAGS.contains(tagName)) {
                    out.append(input, lt, gt + 1);
                }
            }

            pos = gt + 1;
        }
        return out.toString();
    }

    // -------------------------------------------------------------------------
    // B8: O(n) Explicit Version Extraction (strict single-distinct-version rule)
    // -------------------------------------------------------------------------

    private static String stripHistoryTailAndBound(String text, int maxChars) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int limit = Math.min(text.length(), maxChars);
        int pos = 0;
        while (pos < limit) {
            int nl = text.indexOf('\n', pos, limit);
            int end = nl < 0 ? limit : nl;
            int lineEnd = (end > pos && text.charAt(end - 1) == '\r') ? end - 1 : end;
            int s = skipHorizontalWs(text, pos, lineEnd);
            int e = trimHorizontalWsEnd(text, s, lineEnd);
            if (isHistorySectionHeading(text, s, e)) {
                return text.substring(0, pos);
            }
            if (nl < 0) {
                break;
            }
            pos = nl + 1;
        }
        return limit == text.length() ? text : text.substring(0, limit);
    }

    private static boolean isHistorySectionHeading(String text, int s, int e) {
        if (s >= e) {
            return false;
        }
        int contentStart = parseMarkdownHeadingStart(text, s, e);
        int contentEnd = e;
        if (contentStart >= 0) {
            contentEnd = trimTrailingHashes(text, contentStart, e);
        } else {
            String mw = tryParseMediaWikiHeading(text, s, e);
            if (mw == null) {
                return false;
            }
            String lowMw = mw.toLowerCase(Locale.ROOT);
            for (String prefix : HISTORY_HEADING_PREFIXES) {
                if (matchesHeadingKeyword(lowMw, prefix)) {
                    return true;
                }
            }
            return false;
        }
        if (contentEnd <= contentStart) {
            return false;
        }
        String low = text.substring(contentStart, contentEnd).trim().toLowerCase(Locale.ROOT);
        for (String prefix : HISTORY_HEADING_PREFIXES) {
            if (matchesHeadingKeyword(low, prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesHeadingKeyword(String lowerHeading, String keyword) {
        if (!lowerHeading.startsWith(keyword)) {
            return false;
        }
        if (lowerHeading.length() == keyword.length()) {
            return true;
        }
        if (!isAsciiLetter(keyword.charAt(keyword.length() - 1))) {
            return true;
        }
        return !isAsciiLetterOrDigit(lowerHeading.charAt(keyword.length()));
    }

    private static String extractSingleExplicitMcVersion(String text) {
        Set<String> distinct = new LinkedHashSet<>();
        boolean ambiguous = false;
        int len = text.length();
        int i = 0;

        while (i < len) {
            int afterLabel = matchMcVersionLabelAt(text, i, len);
            if (afterLabel < 0) {
                i++;
                continue;
            }
            if (hasHistoricalPrefixBefore(text, i)) {
                i = afterLabel;
                continue;
            }

            int cur = skipOptionalVersionWordAndSep(text, afterLabel, len);
            VersionToken first = readMcVersionToken(text, cur, len);
            if (first == null) {
                i = afterLabel;
                continue;
            }
            distinct.add(first.value);
            if (first.isRangeOrWildcard) {
                ambiguous = true;
            }
            cur = first.endIndex;

            // Consume any immediately following list/range of Minecraft versions
            // (e.g. "Supports Minecraft 1.19.2, 1.20.1 and 1.21.1" or "MC 1.20.1 / 1.21.1")
            while (cur < len) {
                int nextPos = matchVersionListConnector(text, cur, len);
                if (nextPos < 0) {
                    break;
                }
                VersionToken nextVer = readMcVersionToken(text, nextPos, len);
                if (nextVer == null) {
                    break;
                }
                distinct.add(nextVer.value);
                if (nextVer.isRangeOrWildcard) {
                    ambiguous = true;
                }
                cur = nextVer.endIndex;
            }
            if (ambiguous || distinct.size() > 1) {
                return "";
            }
            i = cur;
        }

        return (!ambiguous && distinct.size() == 1) ? distinct.iterator().next() : "";
    }

    private static String extractSingleExplicitModVersion(String text) {
        Set<String> distinct = new LinkedHashSet<>();
        boolean ambiguous = false;
        int len = text.length();
        int i = 0;

        while (i < len) {
            int afterLabel = matchModVersionLabelAt(text, i, len);
            if (afterLabel < 0) {
                i++;
                continue;
            }
            if (hasHistoricalPrefixBefore(text, i)) {
                i = afterLabel;
                continue;
            }

            int cur = skipHorizontalWs(text, afterLabel, len);
            if (cur < len && isVersionSeparatorChar(text.charAt(cur))) {
                cur = skipHorizontalWs(text, cur + 1, len);
            }
            VersionToken first = readGenericVersionToken(text, cur, len);
            if (first == null) {
                i = afterLabel;
                continue;
            }
            distinct.add(first.value);
            if (first.isRangeOrWildcard) {
                ambiguous = true;
            }
            cur = first.endIndex;

            while (cur < len) {
                int nextPos = matchVersionListConnector(text, cur, len);
                if (nextPos < 0) {
                    break;
                }
                VersionToken nextVer = readGenericVersionToken(text, nextPos, len);
                if (nextVer == null) {
                    break;
                }
                distinct.add(nextVer.value);
                if (nextVer.isRangeOrWildcard) {
                    ambiguous = true;
                }
                cur = nextVer.endIndex;
            }
            if (ambiguous || distinct.size() > 1) {
                return "";
            }
            i = cur;
        }

        return (!ambiguous && distinct.size() == 1) ? distinct.iterator().next() : "";
    }

    private static int matchMcVersionLabelAt(String text, int pos, int len) {
        char c = text.charAt(pos);
        if (c == 'M' || c == 'm') {
            if (pos > 0 && isAsciiLetterOrDigit(text.charAt(pos - 1))) {
                return -1;
            }
            if (text.regionMatches(true, pos, "minecraft", 0, 9)
                    && isWordBoundaryEnd(text, pos + 9, len)) {
                return pos + 9;
            }
            if (text.regionMatches(true, pos, "mc", 0, 2)
                    && isWordBoundaryEnd(text, pos + 2, len)) {
                return pos + 2;
            }
            return -1;
        }
        if (c == 'J' || c == 'j') {
            if (pos > 0 && isAsciiLetterOrDigit(text.charAt(pos - 1))) {
                return -1;
            }
            if (text.regionMatches(true, pos, "java", 0, 4)) {
                int ws = skipHorizontalWs(text, pos + 4, len);
                if (ws > pos + 4
                        && text.regionMatches(true, ws, "edition", 0, 7)
                        && isWordBoundaryEnd(text, ws + 7, len)) {
                    return ws + 7;
                }
            }
            if (text.regionMatches(true, pos, "je", 0, 2)
                    && isWordBoundaryEnd(text, pos + 2, len)) {
                return pos + 2;
            }
            return -1;
        }
        if (c == '我' && text.regionMatches(false, pos, "我的世界", 0, 4)) {
            return pos + 4;
        }
        return -1;
    }

    private static int matchModVersionLabelAt(String text, int pos, int len) {
        for (String label : EXPLICIT_MOD_VERSION_LABELS) {
            int labelLen = label.length();
            if (pos + labelLen > len) {
                continue;
            }
            char first = label.charAt(0);
            boolean ascii = isAsciiLetter(first);
            if (ascii && pos > 0 && isAsciiLetterOrDigit(text.charAt(pos - 1))) {
                continue;
            }
            int matchedEnd = matchLabelWithFlexibleSpaces(text, pos, len, label);
            if (matchedEnd >= 0) {
                if (!ascii || isWordBoundaryEnd(text, matchedEnd, len)) {
                    return matchedEnd;
                }
            }
        }
        return -1;
    }

    private static int matchLabelWithFlexibleSpaces(String text, int pos, int len, String label) {
        int ti = pos;
        int li = 0;
        int labelLen = label.length();
        while (li < labelLen) {
            char lc = label.charAt(li);
            if (lc == ' ') {
                int wsEnd = skipHorizontalWs(text, ti, len);
                if (wsEnd == ti) {
                    return -1;
                }
                ti = wsEnd;
                li++;
            } else {
                if (ti >= len || Character.toLowerCase(text.charAt(ti)) != lc) {
                    return -1;
                }
                ti++;
                li++;
            }
        }
        return ti;
    }

    private static int skipOptionalVersionWordAndSep(String text, int pos, int len) {
        int cur = skipHorizontalWs(text, pos, len);
        if (text.regionMatches(true, cur, "versions", 0, 8) && isWordBoundaryEnd(text, cur + 8, len)) {
            cur = skipHorizontalWs(text, cur + 8, len);
        } else if (text.regionMatches(true, cur, "version", 0, 7) && isWordBoundaryEnd(text, cur + 7, len)) {
            cur = skipHorizontalWs(text, cur + 7, len);
        } else if (text.regionMatches(true, cur, "ver", 0, 3) && isWordBoundaryEnd(text, cur + 3, len)) {
            cur += 3;
            if (cur < len && text.charAt(cur) == '.') {
                cur++;
            }
            cur = skipHorizontalWs(text, cur, len);
        } else if (cur < len && (text.charAt(cur) == 'v' || text.charAt(cur) == 'V')) {
            int next = cur + 1;
            if (next < len && text.charAt(next) == '.') {
                cur = skipHorizontalWs(text, next + 1, len);
            } else if (next < len && (text.charAt(next) == ' ' || text.charAt(next) == '\t' || isAsciiDigit(text.charAt(next)))) {
                cur = skipHorizontalWs(text, next, len);
            }
        } else if (text.regionMatches(false, cur, "版本", 0, 2)) {
            cur = skipHorizontalWs(text, cur + 2, len);
        }

        if (cur < len && isVersionSeparatorChar(text.charAt(cur))) {
            cur = skipHorizontalWs(text, cur + 1, len);
        }
        return cur;
    }

    private static boolean isVersionSeparatorChar(char c) {
        return c == ':' || c == '：' || c == '-' || c == '–' || c == '=';
    }

    private static boolean hasHistoricalPrefixBefore(String text, int labelStart) {
        int windowStart = Math.max(0, labelStart - 36);
        int end = labelStart;
        while (end > windowStart) {
            char c = text.charAt(end - 1);
            if (c == ' ' || c == '\t' || c == '(' || c == ':' || c == '：') {
                end--;
            } else {
                break;
            }
        }
        if (end <= windowStart) {
            return false;
        }
        // Only inspect within the same line (bounded to the 36-char window)
        for (int i = end - 1; i >= windowStart; i--) {
            if (text.charAt(i) == '\n') {
                windowStart = i + 1;
                break;
            }
        }
        String before = text.substring(windowStart, end).toLowerCase(Locale.ROOT);
        for (String suffix : HISTORICAL_PHRASE_SUFFIXES) {
            if (before.endsWith(suffix)) {
                int prefixIdx = before.length() - suffix.length();
                if (prefixIdx == 0
                        || !isAsciiLetter(suffix.charAt(0))
                        || !isAsciiLetterOrDigit(before.charAt(prefixIdx - 1))) {
                    return true;
                }
            }
        }
        return false;
    }

    private record VersionToken(String value, int endIndex, boolean isRangeOrWildcard) {}

    /**
     * Reads a Minecraft version token {@code 1.(7|8|9|1\d|2\d)(.\d{1,2})?} (with optional leading
     * {@code v}) at {@code pos}.
     */
    private static VersionToken readMcVersionToken(String text, int pos, int len) {
        int cur = pos;
        if (cur < len && (text.charAt(cur) == 'v' || text.charAt(cur) == 'V')
                && cur + 1 < len && text.charAt(cur + 1) == '1') {
            cur++;
        }
        if (cur + 2 >= len || text.charAt(cur) != '1' || text.charAt(cur + 1) != '.') {
            return null;
        }
        int minorStart = cur + 2;
        int minorEnd = minorStart;
        while (minorEnd < len && isAsciiDigit(text.charAt(minorEnd)) && minorEnd - minorStart < 3) {
            minorEnd++;
        }
        int minorLen = minorEnd - minorStart;
        if (minorLen == 0 || minorLen > 2) {
            return null;
        }
        if (minorLen == 1) {
            char d = text.charAt(minorStart);
            if (d < '7' || d > '9') {
                return null;
            }
        } else {
            char d0 = text.charAt(minorStart);
            if (d0 != '1' && d0 != '2') {
                return null;
            }
        }

        int verEnd = minorEnd;
        boolean wildcard = false;
        if (verEnd < len && text.charAt(verEnd) == '.') {
            int patchStart = verEnd + 1;
            if (patchStart < len && (text.charAt(patchStart) == 'x'
                    || text.charAt(patchStart) == 'X' || text.charAt(patchStart) == '*')) {
                wildcard = true;
                verEnd = patchStart + 1;
            } else if (patchStart < len && isAsciiDigit(text.charAt(patchStart))) {
                int patchEnd = patchStart;
                while (patchEnd < len && isAsciiDigit(text.charAt(patchEnd)) && patchEnd - patchStart < 3) {
                    patchEnd++;
                }
                if (patchEnd - patchStart > 2) {
                    return null;
                }
                verEnd = patchEnd;
            }
        }

        // Reject if immediately followed by another digit or .digit (e.g. 1.20.1.5 or 1.201)
        if (verEnd < len && isAsciiDigit(text.charAt(verEnd))) {
            return null;
        }
        if (verEnd + 1 < len && text.charAt(verEnd) == '.' && isAsciiDigit(text.charAt(verEnd + 1))) {
            return null;
        }

        boolean isRange = wildcard;
        int tokenEnd = verEnd;
        if (tokenEnd < len && text.charAt(tokenEnd) == '+') {
            isRange = true;
            tokenEnd++;
        }
        String value = text.substring(cur, verEnd);
        return new VersionToken(value, tokenEnd, isRange);
    }

    /**
     * Reads a generic numeric version token {@code v?\d{1,6}\.\d{1,6}(?:\.\d{1,6}){0,2}} without
     * parsing integers (immune to integer overflow).
     */
    private static VersionToken readGenericVersionToken(String text, int pos, int len) {
        int cur = pos;
        if (cur < len && (text.charAt(cur) == 'v' || text.charAt(cur) == 'V')
                && cur + 1 < len && isAsciiDigit(text.charAt(cur + 1))) {
            cur++;
        }
        int numStart = cur;
        int p1End = scanDigits(text, cur, len, 6);
        if (p1End == cur || p1End >= len || text.charAt(p1End) != '.') {
            return null;
        }
        int p2Start = p1End + 1;
        int p2End = scanDigits(text, p2Start, len, 6);
        if (p2End == p2Start) {
            return null;
        }
        int verEnd = p2End;
        for (int extra = 0; extra < 2; extra++) {
            if (verEnd < len && text.charAt(verEnd) == '.' && verEnd + 1 < len && isAsciiDigit(text.charAt(verEnd + 1))) {
                int nextEnd = scanDigits(text, verEnd + 1, len, 6);
                if (nextEnd == verEnd + 1) {
                    break;
                }
                verEnd = nextEnd;
            } else {
                break;
            }
        }
        if (verEnd < len && isAsciiDigit(text.charAt(verEnd))) {
            return null;
        }
        if (verEnd + 1 < len && text.charAt(verEnd) == '.' && isAsciiDigit(text.charAt(verEnd + 1))) {
            return null;
        }

        boolean isRange = false;
        int tokenEnd = verEnd;
        if (tokenEnd < len && text.charAt(tokenEnd) == '+') {
            isRange = true;
            tokenEnd++;
        } else if (tokenEnd + 1 < len && text.charAt(tokenEnd) == '.'
                && (text.charAt(tokenEnd + 1) == 'x' || text.charAt(tokenEnd + 1) == 'X')) {
            isRange = true;
            tokenEnd += 2;
        }
        return new VersionToken(text.substring(numStart, verEnd), tokenEnd, isRange);
    }

    private static int scanDigits(String text, int pos, int len, int maxDigits) {
        int i = pos;
        int limit = Math.min(len, pos + maxDigits + 1);
        while (i < limit && isAsciiDigit(text.charAt(i))) {
            i++;
        }
        return (i - pos <= maxDigits) ? i : pos;
    }

    private static int matchVersionListConnector(String text, int pos, int len) {
        int cur = skipHorizontalWs(text, pos, len);
        if (cur >= len) {
            return -1;
        }
        char c = text.charAt(cur);
        if (c == ',' || c == '/' || c == '&' || c == '、' || c == '-' || c == '–' || c == '—' || c == '~') {
            int after = skipHorizontalWs(text, cur + 1, len);
            if (c == ',') {
                // Handle Oxford comma: ", and " / ", or "
                int afterWord = matchConnectorWord(text, after, len);
                if (afterWord >= 0) {
                    return afterWord;
                }
            }
            return after;
        }
        return matchConnectorWord(text, cur, len);
    }

    private static int matchConnectorWord(String text, int pos, int len) {
        if (pos >= len) {
            return -1;
        }
        String[] asciiWords = {"and", "or", "to", "through", "thru"};
        for (String w : asciiWords) {
            int wl = w.length();
            if (text.regionMatches(true, pos, w, 0, wl) && isWordBoundaryEnd(text, pos + wl, len)) {
                int after = skipHorizontalWs(text, pos + wl, len);
                if (after > pos + wl) {
                    return after;
                }
            }
        }
        char c = text.charAt(pos);
        if (c == '和' || c == '与' || c == '或' || c == '至' || c == '到') {
            return skipHorizontalWs(text, pos + 1, len);
        }
        return -1;
    }

    private static boolean isWordBoundaryEnd(String text, int idx, int len) {
        return idx >= len || !isAsciiLetterOrDigit(text.charAt(idx));
    }

    // -------------------------------------------------------------------------
    // Shared O(n) HTML Tag, Attribute, Hidden, and Entity Helpers
    // -------------------------------------------------------------------------

    private record ParsedTag(String name, boolean closing, boolean selfClosing, Map<String, String> attrs) {}

    private static boolean isLikelyTagStart(String html, int lt, int end) {
        if (lt + 1 >= end) {
            return false;
        }
        char c1 = html.charAt(lt + 1);
        if (isAsciiLetter(c1)) {
            return true;
        }
        return c1 == '/' && lt + 2 < end && isAsciiLetter(html.charAt(lt + 2));
    }

    /**
     * Finds the closing {@code '>'} of a tag starting at {@code ltIndex} in strictly linear
     * amortized time across a pass, even on pathological quoted {@code '>'} runs or unclosed
     * quotes.
     *
     * <p>When {@code endLimit} is reached with {@code quote == 0}, zero unquoted {@code '>'} remain
     * in the slice so {@code -1} is returned immediately. When {@code quote != 0} (an unclosed
     * quote), falls back to {@code firstGtInQuote} at most {@code fallbackBudget[0]} times per pass
     * to recover from malformed HTML without allowing quadratic rescans.
     */
    private static int findTagEnd(String html, int ltIndex, int endLimit, int[] fallbackBudget) {
        char quote = 0;
        int firstGtInQuote = -1;
        for (int i = ltIndex + 1; i < endLimit; i++) {
            char c = html.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                } else if (c == '>' && firstGtInQuote < 0) {
                    firstGtInQuote = i;
                }
            } else {
                if (c == '>') {
                    return i;
                }
                if (c == '"' || c == '\'') {
                    quote = c;
                }
            }
        }
        if (quote != 0 && firstGtInQuote >= 0 && fallbackBudget != null && fallbackBudget[0] > 0) {
            fallbackBudget[0]--;
            return firstGtInQuote;
        }
        return -1;
    }

    /**
     * Advances past a rawtext/RCDATA element ({@code script}, {@code style}, {@code title}) by
     * searching ONLY for its own closing tag (case-insensitive) in strict linear time.
     */
    private static int skipRawTextElement(String html, int from, int endLimit, String tagName) {
        int closeStart = findRawTextCloseStart(html, from, endLimit, tagName);
        if (closeStart < 0) {
            return endLimit;
        }
        return advancePastTagClose(html, closeStart, endLimit);
    }

    private static int findRawTextCloseStart(String html, int from, int endLimit, String tagName) {
        int nameLen = tagName.length();
        int i = from;
        while (i < endLimit) {
            int lt = html.indexOf('<', i, endLimit);
            if (lt < 0 || lt + 2 + nameLen > endLimit) {
                return -1;
            }
            if (html.charAt(lt + 1) == '/'
                    && html.regionMatches(true, lt + 2, tagName, 0, nameLen)) {
                int after = lt + 2 + nameLen;
                if (after == endLimit) {
                    return lt;
                }
                char c = html.charAt(after);
                if (c == '>' || c == '/' || c <= ' ') {
                    return lt;
                }
            }
            i = lt + 1;
        }
        return -1;
    }

    private static int advancePastTagClose(String html, int closeTagLt, int endLimit) {
        int searchStart = closeTagLt + 2;
        if (searchStart >= endLimit) {
            return endLimit;
        }
        int gt = html.indexOf('>', searchStart, endLimit);
        return gt < 0 ? endLimit : gt + 1;
    }

    private static ParsedTag parseTag(String html, int lt, int gt, boolean needAttrs) {
        int i = lt + 1;
        boolean closing = false;
        if (i < gt && html.charAt(i) == '/') {
            closing = true;
            i++;
        }
        int nameStart = i;
        while (i < gt && isTagNameChar(html.charAt(i))) {
            i++;
        }
        String tagName = html.substring(nameStart, i).toLowerCase(Locale.ROOT);

        while (i < gt && html.charAt(i) <= ' ') {
            i++;
        }
        if (closing || i >= gt) {
            return new ParsedTag(tagName, closing, false, Map.of());
        }
        if (i == gt - 1 && html.charAt(i) == '/') {
            return new ParsedTag(tagName, false, true, Map.of());
        }
        if (!needAttrs) {
            boolean selfClosing = html.charAt(gt - 1) == '/' && detectSelfClosing(html, i, gt);
            return new ParsedTag(tagName, false, selfClosing, Map.of());
        }

        Map<String, String> attrs = new LinkedHashMap<>(4);
        boolean selfClosing = false;
        while (i < gt) {
            while (i < gt && html.charAt(i) <= ' ') {
                i++;
            }
            if (i >= gt) {
                break;
            }
            if (html.charAt(i) == '/') {
                int j = i + 1;
                while (j < gt && html.charAt(j) <= ' ') {
                    j++;
                }
                if (j >= gt) {
                    selfClosing = true;
                    break;
                }
                i++;
                continue;
            }
            int attrNameStart = i;
            while (i < gt) {
                char c = html.charAt(i);
                if (c <= ' ' || c == '=' || c == '/' || c == '>') {
                    break;
                }
                i++;
            }
            if (i == attrNameStart) {
                i++;
                continue;
            }
            String attrName = html.substring(attrNameStart, i).toLowerCase(Locale.ROOT);
            while (i < gt && html.charAt(i) <= ' ') {
                i++;
            }
            if (i < gt && html.charAt(i) == '=') {
                i++;
                while (i < gt && html.charAt(i) <= ' ') {
                    i++;
                }
                if (i >= gt) {
                    attrs.putIfAbsent(attrName, "");
                    break;
                }
                char q = html.charAt(i);
                String val;
                if (q == '"' || q == '\'') {
                    int valStart = ++i;
                    while (i < gt && html.charAt(i) != q) {
                        i++;
                    }
                    val = html.substring(valStart, i).trim();
                    if (i < gt) {
                        i++;
                    }
                } else {
                    int valStart = i;
                    while (i < gt && html.charAt(i) > ' ' && html.charAt(i) != '>') {
                        i++;
                    }
                    val = html.substring(valStart, i).trim();
                }
                attrs.putIfAbsent(attrName, val);
            } else {
                // Boolean attribute (e.g., <div hidden>)
                attrs.putIfAbsent(attrName, "");
            }
        }
        return new ParsedTag(tagName, false, selfClosing, attrs);
    }

    private static boolean detectSelfClosing(String html, int start, int gt) {
        char quote = 0;
        boolean lastWasStandaloneSlash = false;
        int i = start;
        while (i < gt) {
            char c = html.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                lastWasStandaloneSlash = false;
            } else if (c == '"' || c == '\'') {
                quote = c;
                lastWasStandaloneSlash = false;
            } else if (c == '/') {
                // Standalone if preceded by whitespace, quote, or '=' isn't immediately before an unquoted value
                boolean prevBoundary = (i == start) || html.charAt(i - 1) <= ' '
                        || html.charAt(i - 1) == '"' || html.charAt(i - 1) == '\'';
                int j = i + 1;
                while (j < gt && html.charAt(j) <= ' ') {
                    j++;
                }
                lastWasStandaloneSlash = prevBoundary && j >= gt;
            } else if (c > ' ') {
                lastWasStandaloneSlash = false;
            }
            i++;
        }
        return lastWasStandaloneSlash;
    }

    private static boolean isHiddenElement(Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) {
            return false;
        }
        if (attrs.containsKey("hidden")) {
            return true;
        }
        String ariaHidden = attrs.get("aria-hidden");
        if (ariaHidden != null && "true".equalsIgnoreCase(decodeAttrIfNeeded(ariaHidden).trim())) {
            return true;
        }
        String style = attrs.get("style");
        return style != null && hasDisplayNoneStyle(decodeAttrIfNeeded(style));
    }

    private static boolean hasDisplayNoneStyle(String style) {
        if (style == null || style.isEmpty()) {
            return false;
        }
        int len = style.length();
        int declStart = 0;
        while (declStart < len) {
            int semi = style.indexOf(';', declStart, len);
            int declEnd = semi < 0 ? len : semi;
            int colon = style.indexOf(':', declStart, declEnd);
            if (colon > declStart) {
                int pStart = skipAsciiWs(style, declStart, colon);
                int pEnd = trimAsciiWsEnd(style, pStart, colon);
                if (pEnd - pStart == 7 && style.regionMatches(true, pStart, "display", 0, 7)) {
                    int vStart = skipAsciiWs(style, colon + 1, declEnd);
                    int vEnd = trimAsciiWsEnd(style, vStart, declEnd);
                    // Strip optional trailing !important
                    int bang = style.indexOf('!', vStart, vEnd);
                    if (bang >= vStart) {
                        vEnd = trimAsciiWsEnd(style, vStart, bang);
                    }
                    if (vEnd - vStart == 4 && style.regionMatches(true, vStart, "none", 0, 4)) {
                        return true;
                    }
                }
            }
            if (semi < 0) {
                break;
            }
            declStart = semi + 1;
        }
        return false;
    }

    private static boolean hasExcludedClass(
            Map<String, String> attrs, Set<String> excludedClasses, boolean checkTocId) {
        if (attrs == null || attrs.isEmpty()) {
            return false;
        }
        String classAttr = attrs.get("class");
        if (classAttr != null && !classAttr.isEmpty()) {
            String decoded = decodeAttrIfNeeded(classAttr);
            int len = decoded.length();
            int i = 0;
            while (i < len) {
                while (i < len && decoded.charAt(i) <= ' ') {
                    i++;
                }
                int tokStart = i;
                while (i < len && decoded.charAt(i) > ' ') {
                    i++;
                }
                if (i > tokStart) {
                    String token = decoded.substring(tokStart, i).toLowerCase(Locale.ROOT);
                    if (excludedClasses.contains(token)) {
                        return true;
                    }
                }
            }
        }
        String idAttr = attrs.get("id");
        if (idAttr != null && !idAttr.isEmpty()) {
            String idLow = decodeAttrIfNeeded(idAttr).trim().toLowerCase(Locale.ROOT);
            if ("catlinks".equals(idLow) || (checkTocId && "toc".equals(idLow))) {
                return true;
            }
        }
        return false;
    }

    private static String decodeAttrIfNeeded(String attrVal) {
        if (attrVal == null || attrVal.isEmpty()) {
            return "";
        }
        return attrVal.indexOf('&') < 0 ? attrVal : decodeHtmlEntitiesOnce(attrVal);
    }

    private static boolean hasSpaceTokenIgnoreCase(String value, String target) {
        int len = value.length();
        int targetLen = target.length();
        int i = 0;
        while (i < len) {
            while (i < len && value.charAt(i) <= ' ') {
                i++;
            }
            int tokStart = i;
            while (i < len && value.charAt(i) > ' ') {
                i++;
            }
            if (i - tokStart == targetLen && value.regionMatches(true, tokStart, target, 0, targetLen)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Strict single-pass linear HTML entity decoder (named, decimal, and hex).
     * Never double-decodes and never strips tags or angle brackets.
     */
    private static String decodeHtmlEntitiesOnce(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        if (input.indexOf('&') < 0) {
            return input;
        }
        StringBuilder sb = new StringBuilder(input.length());
        appendDecodedEntitiesOnce(sb, input, 0, input.length(), Integer.MAX_VALUE);
        return sb.toString();
    }

    private static void appendDecodedEntitiesOnce(
            StringBuilder sb, String input, int start, int end, int maxOutLen) {
        int i = start;
        while (i < end && sb.length() < maxOutLen) {
            int amp = input.indexOf('&', i, end);
            if (amp < 0) {
                appendBounded(sb, input, i, end, maxOutLen);
                break;
            }
            if (amp > i) {
                appendBounded(sb, input, i, amp, maxOutLen);
                if (sb.length() >= maxOutLen) {
                    break;
                }
            }

            int scanLimit = Math.min(end, amp + MAX_ENTITY_SCAN_CHARS);
            int semi = -1;
            for (int j = amp + 1; j < scanLimit; j++) {
                char c = input.charAt(j);
                if (c == ';') {
                    semi = j;
                    break;
                }
                if (c == '&' || c <= ' ') {
                    break;
                }
            }

            if (semi <= amp + 1) {
                sb.append('&');
                i = amp + 1;
                continue;
            }

            if (input.charAt(amp + 1) == '#') {
                int cp = parseNumericEntity(input, amp + 2, semi);
                if (cp >= 0) {
                    if (cp > 0 && cp <= Character.MAX_CODE_POINT && !(cp >= 0xD800 && cp <= 0xDFFF)) {
                        sb.appendCodePoint(cp);
                    }
                    i = semi + 1;
                    continue;
                }
                sb.append('&');
                i = amp + 1;
                continue;
            }

            String name = input.substring(amp + 1, semi);
            String replacement = NAMED_ENTITIES.get(name);
            if (replacement == null) {
                replacement = NAMED_ENTITIES.get(name.toLowerCase(Locale.ROOT));
            }
            if (replacement != null) {
                sb.append(replacement);
                i = semi + 1;
            } else {
                appendBounded(sb, input, amp, semi + 1, maxOutLen);
                i = semi + 1;
            }
        }
    }

    private static int parseNumericEntity(String s, int start, int end) {
        if (start >= end) {
            return -1;
        }
        int radix = 10;
        int cur = start;
        char first = s.charAt(cur);
        if (first == 'x' || first == 'X') {
            radix = 16;
            cur++;
        }
        int digits = end - cur;
        if (digits <= 0 || (radix == 16 && digits > 6) || (radix == 10 && digits > 7)) {
            return -1;
        }
        int value = 0;
        for (int i = cur; i < end; i++) {
            int d = radix == 16 ? hexDigit(s.charAt(i)) : (isAsciiDigit(s.charAt(i)) ? (s.charAt(i) - '0') : -1);
            if (d < 0) {
                return -1;
            }
            value = value * radix + d;
        }
        return value;
    }

    private static void extractInlineTextFromHtmlRange(
            String html, int start, int end, StringBuilder out, int maxLen) {
        String skipTag = null;
        int skipDepth = 0;
        int[] tagEndFallbackBudget = {MAX_UNCLOSED_QUOTE_FALLBACKS};
        int pos = start;
        while (pos < end && out.length() < maxLen) {
            int lt = html.indexOf('<', pos, end);
            if (lt < 0) {
                if (skipTag == null) {
                    appendDecodedEntitiesOnce(out, html, pos, end, maxLen);
                }
                break;
            }
            if (lt > pos && skipTag == null) {
                appendDecodedEntitiesOnce(out, html, pos, lt, maxLen);
            }
            if (lt + 4 <= end && matchesLiteral(html, lt, "<!--")) {
                int commentEnd = html.indexOf("-->", lt + 4, end);
                if (commentEnd < 0) {
                    break;
                }
                pos = commentEnd + 3;
                continue;
            }
            if (lt + 1 < end && (html.charAt(lt + 1) == '!' || html.charAt(lt + 1) == '?')) {
                int gt = html.indexOf('>', lt + 2, end);
                if (gt < 0) {
                    break;
                }
                pos = gt + 1;
                continue;
            }
            if (!isLikelyTagStart(html, lt, end)) {
                if (skipTag == null) {
                    out.append('<');
                }
                pos = lt + 1;
                continue;
            }
            int gt = findTagEnd(html, lt, end, tagEndFallbackBudget);
            if (gt < 0) {
                break;
            }
            ParsedTag tag = parseTag(html, lt, gt, skipTag == null);
            String tagName = tag.name;
            if (!tag.closing && ("script".equals(tagName) || "style".equals(tagName))) {
                pos = skipRawTextElement(html, gt + 1, end, tagName);
                continue;
            }
            if (skipTag != null) {
                if (tagName.equals(skipTag)) {
                    if (tag.closing) {
                        skipDepth--;
                        if (skipDepth == 0) {
                            skipTag = null;
                        }
                    } else if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                        skipDepth++;
                    }
                }
                pos = gt + 1;
                continue;
            }
            if (!tag.closing && (ACTIVE_ONLY_TAGS.contains(tagName) || isHiddenElement(tag.attrs))) {
                if (!tag.selfClosing && !VOID_ELEMENTS.contains(tagName)) {
                    skipTag = tagName;
                    skipDepth = 1;
                }
                pos = gt + 1;
                continue;
            }
            if ("br".equals(tagName) || PARAGRAPH_BREAK_TAGS.contains(tagName) || LINE_BREAK_TAGS.contains(tagName)) {
                out.append(' ');
            }
            pos = gt + 1;
        }
    }

    // -------------------------------------------------------------------------
    // O(n) Text Finalization & Whitespace / Control / Bidi Normalization
    // -------------------------------------------------------------------------

    private static String finalizeCleanText(CharSequence raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int len = raw.length();
        StringBuilder out = new StringBuilder(Math.min(len, MAX_EXTRACTED_TEXT_CHARS));
        StringBuilder lineBuf = new StringBuilder(256);
        boolean pendingEmptyLine = false;

        int i = 0;
        while (i <= len) {
            char c = i < len ? raw.charAt(i) : '\n';
            if (c == '\n') {
                cleanTablePipesAndTrim(lineBuf);
                if (lineBuf.isEmpty()) {
                    if (out.length() > 0) {
                        pendingEmptyLine = true;
                    }
                } else {
                    if (out.length() > 0) {
                        if (out.length() >= MAX_EXTRACTED_TEXT_CHARS) {
                            break;
                        }
                        out.append('\n');
                        if (pendingEmptyLine && out.length() < MAX_EXTRACTED_TEXT_CHARS) {
                            out.append('\n');
                        }
                    }
                    pendingEmptyLine = false;
                    int remaining = MAX_EXTRACTED_TEXT_CHARS - out.length();
                    if (remaining <= 0) {
                        break;
                    }
                    if (lineBuf.length() <= remaining) {
                        out.append(lineBuf);
                    } else {
                        out.append(lineBuf, 0, remaining);
                        break;
                    }
                }
                lineBuf.setLength(0);
                i++;
                continue;
            }

            if (c == '§') {
                if (i + 1 < len && raw.charAt(i + 1) != '\n') {
                    i += 2;
                } else {
                    i++;
                }
                continue;
            }
            if (isControlOrBidiChar(c)) {
                i++;
                continue;
            }
            if (isHorizontalWs(c)) {
                if (!lineBuf.isEmpty() && lineBuf.charAt(lineBuf.length() - 1) != ' ') {
                    lineBuf.append(' ');
                }
                i++;
                continue;
            }
            lineBuf.append(c);
            i++;
        }

        return trimTrailingWhitespace(out);
    }

    private static void cleanTablePipesAndTrim(StringBuilder lineBuf) {
        int start = 0;
        int end = lineBuf.length();
        while (end > start && (lineBuf.charAt(end - 1) == ' ' || lineBuf.charAt(end - 1) == '|')) {
            end--;
        }
        while (start < end && (lineBuf.charAt(start) == ' ' || lineBuf.charAt(start) == '|')) {
            start++;
        }
        if (start == end) {
            lineBuf.setLength(0);
            return;
        }
        if (start > 0) {
            lineBuf.delete(0, start);
            end -= start;
        }
        lineBuf.setLength(end);
    }

    private static String normalizeInlineWhitespaceAndControl(CharSequence raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int len = raw.length();
        StringBuilder out = new StringBuilder(len);
        boolean lastWasSpace = true;
        int i = 0;
        while (i < len) {
            char c = raw.charAt(i);
            if (c == '§') {
                if (i + 1 < len && raw.charAt(i + 1) != '\n') {
                    i += 2;
                } else {
                    i++;
                }
                continue;
            }
            if (isControlOrBidiChar(c)) {
                i++;
                continue;
            }
            if (c == '\n' || isHorizontalWs(c)) {
                if (!lastWasSpace) {
                    out.append(' ');
                    lastWasSpace = true;
                }
                i++;
                continue;
            }
            out.append(c);
            lastWasSpace = false;
            i++;
        }
        if (!out.isEmpty() && out.charAt(out.length() - 1) == ' ') {
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }

    private static String trimTrailingWhitespace(StringBuilder sb) {
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) <= ' ') {
            end--;
        }
        sb.setLength(end);
        return sb.toString();
    }

    private static boolean isControlOrBidiChar(char c) {
        if (c <= 0x08 || c == 0x0B || c == 0x0C || (c >= 0x0E && c <= 0x1F) || c == 0x7F) {
            return true;
        }
        return c == '\u061C'
                || (c >= '\u200B' && c <= '\u200F')
                || (c >= '\u202A' && c <= '\u202E')
                || (c >= '\u2066' && c <= '\u2069')
                || c == '\uFEFF';
    }

    private static boolean isHorizontalWs(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\f' || c == '\u00A0';
    }

    // -------------------------------------------------------------------------
    // Utility Helpers
    // -------------------------------------------------------------------------

    private static String capTitle(String title) {
        if (title == null || title.isEmpty()) {
            return "";
        }
        if (title.length() <= MAX_TITLE_CHARS) {
            return title;
        }
        return title.substring(0, MAX_TITLE_CHARS).trim();
    }

    private static String inferTitleFromPath(String path) {
        if (path == null || path.isBlank() || "/".equals(path)) {
            return "";
        }
        String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = trimmed.lastIndexOf('/');
        String segment = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        segment = stripDocExtension(segment);
        segment = segment.replace('_', ' ').replace('-', ' ').trim();
        return cleanInlineText(segment);
    }

    private static String stripDocExtension(String segment) {
        String low = segment.toLowerCase(Locale.ROOT);
        if (low.endsWith(".html")) {
            return segment.substring(0, segment.length() - 5);
        }
        if (low.endsWith(".htm") || low.endsWith(".txt")) {
            return segment.substring(0, segment.length() - 4);
        }
        if (low.endsWith(".md")) {
            return segment.substring(0, segment.length() - 3);
        }
        return segment;
    }

    private static boolean isSharedSiteSuffix(String suffix) {
        try {
            URI a = URI.create("https://aria-a." + suffix);
            URI b = URI.create("https://aria-b." + suffix);
            return UrlSecurityPolicy.isSameSite(a, b);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static List<String> splitByChar(String s, char sep) {
        List<String> parts = new ArrayList<>(4);
        int start = 0;
        int len = s.length();
        while (start <= len) {
            int idx = s.indexOf(sep, start);
            if (idx < 0) {
                parts.add(s.substring(start));
                break;
            }
            parts.add(s.substring(start, idx));
            start = idx + 1;
        }
        return parts;
    }

    private static String joinTail(List<String> parts, int count) {
        StringBuilder sb = new StringBuilder();
        int start = parts.size() - count;
        for (int i = start; i < parts.size(); i++) {
            if (i > start) {
                sb.append('.');
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static boolean shouldSkipHref(String href) {
        if (href == null || href.isBlank()) {
            return true;
        }
        String low = href.toLowerCase(Locale.ROOT).trim();
        return low.startsWith("#")
                || low.startsWith("mailto:")
                || low.startsWith("javascript:")
                || low.startsWith("data:")
                || low.startsWith("tel:")
                || low.startsWith("blob:")
                || low.startsWith("file:");
    }

    private static boolean isStaticAssetPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String low = path.toLowerCase(Locale.ROOT);
        for (String ext : STATIC_ASSET_EXTENSIONS) {
            if (low.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private static URI resolveCandidateUri(URI baseUri, String rawHref) {
        if (rawHref == null || rawHref.isBlank()) {
            return null;
        }
        try {
            String cleaned = rawHref.trim().replace(" ", "%20");
            URI parsed = URI.create(cleaned);
            URI resolved = baseUri == null ? parsed : baseUri.resolve(parsed);
            if (resolved.getScheme() == null || resolved.getHost() == null || resolved.getHost().isBlank()) {
                return null;
            }
            return resolved.normalize();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean isSafeCanonicalCandidate(URI baseUri, URI candidate) {
        if (candidate == null || candidate.getUserInfo() != null) {
            return false;
        }
        String scheme = lower(candidate.getScheme());
        if (!"https".equals(scheme)) {
            return false;
        }
        if (baseUri == null) {
            return true;
        }
        return isSameSite(baseUri, candidate);
    }

    private static String normalizeCanonicalUrl(URI uri) {
        return uri == null ? "" : stripFragment(uri);
    }

    private static String stripFragment(URI uri) {
        if (uri == null) {
            return "";
        }
        String raw = uri.toASCIIString();
        int hash = raw.indexOf('#');
        return hash >= 0 ? raw.substring(0, hash) : raw;
    }

    private static String stripWww(String host) {
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    private static String lower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean matchesLiteral(String s, int offset, String literal) {
        return s.regionMatches(false, offset, literal, 0, literal.length());
    }

    private static boolean matchesLiteralIgnoreCase(String s, int offset, String literal) {
        return s.regionMatches(true, offset, literal, 0, literal.length());
    }

    private static void appendBounded(StringBuilder sb, String src, int start, int end, int maxOutLen) {
        int remaining = maxOutLen - sb.length();
        if (remaining <= 0 || start >= end) {
            return;
        }
        int copyLen = Math.min(end - start, remaining);
        sb.append(src, start, start + copyLen);
    }

    private static int skipHorizontalWs(String s, int start, int end) {
        int i = start;
        while (i < end && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static int trimHorizontalWsEnd(String s, int start, int end) {
        int i = end;
        while (i > start && (s.charAt(i - 1) == ' ' || s.charAt(i - 1) == '\t')) {
            i--;
        }
        return i;
    }

    private static int skipAsciiWs(String s, int start, int end) {
        int i = start;
        while (i < end && s.charAt(i) <= ' ') {
            i++;
        }
        return i;
    }

    private static int trimAsciiWsEnd(String s, int start, int end) {
        int i = end;
        while (i > start && s.charAt(i - 1) <= ' ') {
            i--;
        }
        return i;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetterOrDigit(char c) {
        return isAsciiLetter(c) || isAsciiDigit(c);
    }

    private static boolean isTagNameChar(char c) {
        return isAsciiLetterOrDigit(c) || c == '-' || c == ':';
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return 10 + (c - 'a');
        }
        if (c >= 'A' && c <= 'F') {
            return 10 + (c - 'A');
        }
        return -1;
    }

    private static Map<String, String> buildNamedEntities() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("amp", "&");
        m.put("lt", "<");
        m.put("gt", ">");
        m.put("quot", "\"");
        m.put("apos", "'");
        m.put("nbsp", " ");
        m.put("ensp", " ");
        m.put("emsp", " ");
        m.put("thinsp", " ");
        m.put("ndash", "-");
        m.put("mdash", "—");
        m.put("minus", "-");
        m.put("lsquo", "'");
        m.put("rsquo", "'");
        m.put("sbquo", "'");
        m.put("ldquo", "\"");
        m.put("rdquo", "\"");
        m.put("bdquo", "\"");
        m.put("laquo", "«");
        m.put("raquo", "»");
        m.put("hellip", "...");
        m.put("bull", "•");
        m.put("middot", "·");
        m.put("times", "×");
        m.put("divide", "÷");
        m.put("plusmn", "±");
        m.put("copy", "©");
        m.put("reg", "®");
        m.put("trade", "™");
        m.put("larr", "<-");
        m.put("rarr", "->");
        m.put("uarr", "^");
        m.put("darr", "v");
        m.put("harr", "<->");
        m.put("deg", "°");
        m.put("sect", "");
        return Map.copyOf(m);
    }
}
