package com.aria.companion.external;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java HTML, Markdown, and plain-text extractor for external gameplay documentation.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Strips active and chrome HTML blocks ({@code script}, {@code style}, {@code noscript},
 *       {@code svg}, {@code iframe}, {@code object}, {@code embed}, {@code template}, {@code nav},
 *       {@code header}, {@code footer}, {@code aside}, HTML comments).</li>
 *   <li>Performs 2-pass safe HTML entity decoding (named + decimal + hex) followed by active-tag
 *       re-stripping so encoded payloads such as {@code &lt;script&gt;} or
 *       {@code &amp;lt;script&amp;gt;} cannot survive.</li>
 *   <li>Extracts ONLY versions explicitly stated on the page or in its URL path, returning
 *       {@code ""} whenever the page states none.</li>
 * </ul>
 */
public final class TextAndHtmlExtractor {

    private static final int MAX_EXTRACTED_TEXT_CHARS = 32_768;
    private static final int MAX_EXTRACTED_LINKS = 120;

    private static final Set<String> EXCLUDED_TEXT_TAGS = Set.of(
            "head", "title", "script", "style", "noscript", "svg", "iframe", "object", "embed",
            "template", "nav", "header", "footer", "aside");

    private static final Set<String> EXCLUDED_LINK_SCAN_TAGS = Set.of(
            "script", "style", "noscript", "svg", "iframe", "object", "embed", "template", "footer");

    private static final Set<String> ACTIVE_ONLY_TAGS = Set.of(
            "script", "style", "noscript", "svg", "iframe", "object", "embed", "template");

    private static final Set<String> STATIC_ASSET_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".svg", ".ico", ".avif",
            ".css", ".js", ".mjs", ".cjs", ".map", ".woff", ".woff2", ".ttf", ".otf", ".eot",
            ".pdf", ".zip", ".jar", ".tar", ".gz", ".tgz", ".7z", ".rar", ".xz",
            ".mp4", ".webm", ".ogg", ".mp3", ".wav", ".flac", ".avi", ".mov",
            ".xml", ".rss", ".atom", ".json", ".yaml", ".yml", ".toml", ".exe", ".dmg", ".apk");

    private static final Set<String> MULTI_TENANT_HOST_SUFFIXES = Set.of(
            "github.io", "gitlab.io", "readthedocs.io", "readthedocs.org", "gitbook.io",
            "pages.dev", "netlify.app", "vercel.app", "herokuapp.com", "appspot.com",
            "blogspot.com", "wordpress.com", "wixsite.com", "weebly.com", "tumblr.com",
            "notion.site", "fly.dev", "render.com", "surge.sh", "web.app", "firebaseapp.com",
            "wiki.gg", "miraheze.org", "sourceforge.io", "azurewebsites.net",
            "cloudfront.net", "amazonaws.com");

    private static final Set<String> SECOND_LEVEL_TLDS = Set.of(
            "co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au",
            "com.cn", "net.cn", "org.cn", "gov.cn", "co.jp", "ne.jp", "or.jp",
            "com.br", "com.tw", "com.hk", "co.kr", "co.nz", "co.in");

    private static final Map<String, String> NAMED_ENTITIES = buildNamedEntities();

    private static final Pattern TITLE_TAG_PATTERN =
            Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern H1_TAG_PATTERN =
            Pattern.compile("(?is)<h1\\b[^>]*>(.*?)</h1>");
    private static final Pattern LINK_TAG_PATTERN =
            Pattern.compile("(?is)<link\\b([^>]*)>");
    private static final Pattern ANCHOR_TAG_PATTERN =
            Pattern.compile("(?is)<a\\b([^>]*)>(.*?)</a>");
    private static final Pattern ATTR_PATTERN =
            Pattern.compile("(?is)([a-zA-Z0-9_-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))");

    private static final Pattern HEADING_OPEN_PATTERN =
            Pattern.compile("(?is)<h([1-6])\\b[^>]*>");
    private static final Pattern HEADING_CLOSE_PATTERN =
            Pattern.compile("(?is)</h[1-6]\\s*>");
    private static final Pattern BR_HR_PATTERN =
            Pattern.compile("(?is)<(?:br|hr)\\b[^>]*/?>");
    private static final Pattern LI_OPEN_PATTERN =
            Pattern.compile("(?is)<li\\b[^>]*>");
    private static final Pattern TABLE_CELL_CLOSE_PATTERN =
            Pattern.compile("(?is)</t[dh]\\s*>");
    private static final Pattern PARAGRAPH_BREAK_TAG_PATTERN =
            Pattern.compile("(?is)</?(?:p|section|article|main|blockquote|pre|dl|ul|ol)\\b[^>]*>");
    private static final Pattern LINE_BREAK_TAG_PATTERN =
            Pattern.compile("(?is)</?(?:div|tr|dt|dd|figcaption|figure|summary|details|table|thead|tbody|tfoot|li)\\b[^>]*>");
    private static final Pattern ANY_HTML_TAG_PATTERN =
            Pattern.compile("(?s)<[^>]+>");
    private static final Pattern POST_DECODE_HTML_TAG_PATTERN =
            Pattern.compile("(?is)</?(?:[a-z][a-z0-9:-]*|!doctype)(?:\\s[^<>]{0,240})?/?>");
    private static final Pattern UNCLOSED_ACTIVE_TAG_PATTERN =
            Pattern.compile("(?is)<(?:script|style|iframe|object|embed|svg|noscript)\\b[^>]*>.*$");

    private static final Pattern NAMED_ENTITY_PATTERN =
            Pattern.compile("&([a-zA-Z][a-zA-Z0-9]{1,15});");
    private static final Pattern HEX_ENTITY_PATTERN =
            Pattern.compile("&#[xX]([0-9a-fA-F]{1,6});");
    private static final Pattern DEC_ENTITY_PATTERN =
            Pattern.compile("&#([0-9]{1,7});");

    private static final Pattern CONTROL_AND_BIDI_PATTERN = Pattern.compile(
            "[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]");
    private static final Pattern MC_FORMATTING_CODE_PATTERN = Pattern.compile("§.");
    private static final Pattern HORIZONTAL_WS_PATTERN = Pattern.compile("[ \\t\\r\\f\\u00A0]+");
    private static final Pattern MULTI_NEWLINE_PATTERN = Pattern.compile("\\n{3,}");

    // Markdown patterns
    private static final Pattern YAML_FRONTMATTER_PATTERN =
            Pattern.compile("(?s)\\A---\\r?\\n(.*?)\\r?\\n---(?:\\r?\\n|\\z)");
    private static final Pattern YAML_TITLE_PATTERN =
            Pattern.compile("(?im)^title\\s*:\\s*[\"']?([^\"'\\r\\n]+)[\"']?\\s*$");
    private static final Pattern MD_BADGE_LINK_PATTERN =
            Pattern.compile("\\[!\\[[^\\]]*\\]\\([^)]*\\)\\]\\([^)]*\\)");
    private static final Pattern MD_IMAGE_PATTERN =
            Pattern.compile("!\\[([^\\]]*)\\]\\(([^)]*)\\)");
    private static final Pattern MD_LINK_PATTERN =
            Pattern.compile("\\[([^\\]]+)\\]\\(([^\\s)]+)(?:\\s+[\"'][^\"']*[\"'])?\\)");
    private static final Pattern MD_REF_LINK_PATTERN =
            Pattern.compile("\\[([^\\]]+)\\]\\[[^\\]]*\\]");
    private static final Pattern MD_REF_DEF_PATTERN =
            Pattern.compile("(?m)^\\s*\\[[^\\]]+\\]:\\s*\\S+.*$");
    private static final Pattern MD_CODE_FENCE_PATTERN =
            Pattern.compile("(?m)^\\s*```[a-zA-Z0-9_+-]*\\s*$");
    private static final Pattern MD_TABLE_SEP_PATTERN =
            Pattern.compile("(?m)^\\s*\\|?(?:\\s*:?-{3,}:?\\s*\\|)+\\s*:?-{3,}:?\\s*\\|?\\s*$");
    private static final Pattern MD_HR_PATTERN =
            Pattern.compile("(?m)^\\s*(?:[-*_]\\s*){3,}$");
    private static final Pattern MD_HEADING_PATTERN =
            Pattern.compile("(?m)^\\s*(#{1,6})\\s+(.+?)\\s*#*\\s*$");
    private static final Pattern MD_INLINE_FORMAT_PATTERN =
            Pattern.compile("(?:\\*\\*|__|~~|`+)");

    // Explicit page version patterns (never guess or copy hints!)
    private static final Pattern URL_MC_VERSION_PATTERN = Pattern.compile(
            "(?i)(?:^|/)(?:mc[-_]?|minecraft[-_]?|v)?(1\\.(?:7|8|9|1\\d|2\\d)(?:\\.\\d{1,2})?)(?:/|$)");
    private static final Pattern TEXT_MC_VERSION_PATTERN = Pattern.compile(
            "(?i)(?:Minecraft|MC|Java\\s+Edition|JE|我的世界)(?:\\s*(?:version|ver\\.?|v\\.?|版本))?\\s*[:：\\-]?\\s*(1\\.(?:7|8|9|1\\d|2\\d)(?:\\.\\d{1,2})?)(?!\\.\\d|\\d)");
    private static final Pattern TEXT_HISTORICAL_PREFIX_PATTERN = Pattern.compile(
            "(?i)(?:added\\s+in|introduced\\s+in|since|prior\\s+to|before|removed\\s+in|changed\\s+in|as\\s+of|自|始于|加入于|更新于)\\s*$");
    private static final Pattern HISTORY_SECTION_SPLIT_PATTERN = Pattern.compile(
            "(?im)^\\s*(?:#{1,6}\\s*|={2,4}\\s*)(?:history|changelog|change\\s*log|version\\s+history|historical|历史|更新日志|版本历史)\\b");
    private static final Pattern EXPLICIT_MOD_VERSION_LABEL_PATTERN = Pattern.compile(
            "(?i)(?:mod\\s+version|plugin\\s+version|current\\s+version|release\\s+version|模组版本|当前版本)\\s*[:：\\-]?\\s*v?(\\d+\\.\\d+(?:\\.\\d+){0,2})(?!\\.\\d|\\d)");
    private static final Pattern URL_MOD_VERSION_PATTERN = Pattern.compile(
            "(?i)(?:^|/)v(\\d+\\.\\d+(?:\\.\\d+)?)(?:/|$)");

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
            title = title == null ? "" : title.trim();
            canonicalUrl = canonicalUrl == null ? "" : canonicalUrl.trim();
            text = text == null ? "" : text.trim();
            sameSiteLinks = sameSiteLinks == null ? List.of() : List.copyOf(sameSiteLinks);
            versionHints = versionHints == null ? PageVersionHints.EMPTY : versionHints;
        }
    }

    /**
     * Extracts clean readable text, title, canonical URL, same-site links, and explicit page
     * version hints from raw HTML.
     */
    public static ExtractedDocument extractHtml(
            String rawHtml, URI baseUri, String modNameHint, String modIdHint) {
        if (rawHtml == null || rawHtml.isBlank()) {
            String fallbackUrl = normalizeCanonicalUrl(baseUri);
            return new ExtractedDocument(
                    "", fallbackUrl, "", List.of(),
                    extractExplicitVersions(fallbackUrl, "", "", modNameHint, modIdHint));
        }

        String withoutComments = stripHtmlComments(rawHtml);
        String title = extractHtmlTitle(withoutComments);
        String canonicalUrl = extractCanonicalUrl(withoutComments, baseUri);
        List<ExtractedLink> links = extractSameSiteHtmlLinks(withoutComments, baseUri);
        String plainText = htmlToPlainText(rawHtml);
        PageVersionHints versionHints = extractExplicitVersions(
                canonicalUrl.isEmpty() ? normalizeCanonicalUrl(baseUri) : canonicalUrl,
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
     * Converts raw HTML to clean plain text with headings, paragraphs, and list items preserved.
     */
    public static String htmlToPlainText(String rawHtml) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }
        String text = stripHtmlComments(rawHtml);
        text = stripTagBlocks(text, EXCLUDED_TEXT_TAGS);

        // Preserve structural line breaks and headings before stripping remaining tags
        text = HEADING_OPEN_PATTERN.matcher(text).replaceAll("\n\n## ");
        text = HEADING_CLOSE_PATTERN.matcher(text).replaceAll("\n");
        text = BR_HR_PATTERN.matcher(text).replaceAll("\n");
        text = LI_OPEN_PATTERN.matcher(text).replaceAll("\n- ");
        text = TABLE_CELL_CLOSE_PATTERN.matcher(text).replaceAll(" | ");
        text = PARAGRAPH_BREAK_TAG_PATTERN.matcher(text).replaceAll("\n\n");
        text = LINE_BREAK_TAG_PATTERN.matcher(text).replaceAll("\n");
        text = ANY_HTML_TAG_PATTERN.matcher(text).replaceAll(" ");

        text = decodeEntitiesAndReStripActiveHtml(text);
        return finalizeCleanText(text);
    }

    /**
     * Extracts clean readable text, title, same-site links, and explicit page version hints from
     * Markdown content.
     */
    public static ExtractedDocument extractMarkdown(
            String rawMarkdown, URI baseUri, String modNameHint, String modIdHint) {
        String canonicalUrl = normalizeCanonicalUrl(baseUri);
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return new ExtractedDocument(
                    "", canonicalUrl, "", List.of(),
                    extractExplicitVersions(canonicalUrl, "", "", modNameHint, modIdHint));
        }

        String working = rawMarkdown;
        String frontmatterTitle = "";
        String frontmatterText = "";
        Matcher fm = YAML_FRONTMATTER_PATTERN.matcher(working);
        if (fm.find()) {
            frontmatterText = fm.group(1);
            Matcher tm = YAML_TITLE_PATTERN.matcher(frontmatterText);
            if (tm.find()) {
                frontmatterTitle = cleanInlineText(tm.group(1));
            }
            working = working.substring(fm.end());
        }

        List<ExtractedLink> links = extractSameSiteMarkdownLinks(working, baseUri);
        String plainText = markdownToPlainText(working);

        String title = frontmatterTitle;
        if (title.isEmpty()) {
            title = extractFirstMarkdownHeading(working);
        }
        if (title.isEmpty() && baseUri != null) {
            title = inferTitleFromPath(baseUri.getPath());
        }

        String versionScanText = frontmatterText.isEmpty() ? plainText : (frontmatterText + "\n" + plainText);
        PageVersionHints versionHints = extractExplicitVersions(
                canonicalUrl, title, versionScanText, modNameHint, modIdHint);

        return new ExtractedDocument(title, canonicalUrl, plainText, links, versionHints);
    }

    public static ExtractedDocument extractMarkdown(String rawMarkdown, URI baseUri) {
        return extractMarkdown(rawMarkdown, baseUri, "", "");
    }

    /**
     * Converts raw Markdown to readable plain text while preserving headings and paragraphs.
     */
    public static String markdownToPlainText(String rawMarkdown) {
        if (rawMarkdown == null || rawMarkdown.isBlank()) {
            return "";
        }
        String text = YAML_FRONTMATTER_PATTERN.matcher(rawMarkdown).replaceFirst("");
        text = stripHtmlComments(text);
        text = stripTagBlocks(text, ACTIVE_ONLY_TAGS);

        // Strip badge images and standalone images
        text = MD_BADGE_LINK_PATTERN.matcher(text).replaceAll("");
        text = MD_IMAGE_PATTERN.matcher(text).replaceAll("");

        // Convert markdown links to anchor text only
        text = MD_LINK_PATTERN.matcher(text).replaceAll("$1");
        text = MD_REF_LINK_PATTERN.matcher(text).replaceAll("$1");
        text = MD_REF_DEF_PATTERN.matcher(text).replaceAll("");

        // Normalize headings and strip visual-only formatting
        text = MD_HEADING_PATTERN.matcher(text).replaceAll("\n\n## $2\n");
        text = MD_CODE_FENCE_PATTERN.matcher(text).replaceAll("\n");
        text = MD_TABLE_SEP_PATTERN.matcher(text).replaceAll("");
        text = MD_HR_PATTERN.matcher(text).replaceAll("\n");
        text = MD_INLINE_FORMAT_PATTERN.matcher(text).replaceAll("");

        // Strip any inline HTML tags in Markdown
        text = BR_HR_PATTERN.matcher(text).replaceAll("\n");
        text = HEADING_OPEN_PATTERN.matcher(text).replaceAll("\n\n## ");
        text = HEADING_CLOSE_PATTERN.matcher(text).replaceAll("\n");
        text = PARAGRAPH_BREAK_TAG_PATTERN.matcher(text).replaceAll("\n\n");
        text = LINE_BREAK_TAG_PATTERN.matcher(text).replaceAll("\n");
        text = POST_DECODE_HTML_TAG_PATTERN.matcher(text).replaceAll(" ");

        text = decodeEntitiesAndReStripActiveHtml(text);
        return finalizeCleanText(text);
    }

    /**
     * Extracts clean plain text from an already-plain-text source (e.g., MediaWiki {@code explaintext=1}
     * or {@code .txt} files), still enforcing entity/active-tag/bidi safety.
     */
    public static ExtractedDocument extractPlainText(
            String rawText, String title, URI baseUri, String modNameHint, String modIdHint) {
        String canonicalUrl = normalizeCanonicalUrl(baseUri);
        String cleanTitle = cleanInlineText(title);
        if (rawText == null || rawText.isBlank()) {
            return new ExtractedDocument(
                    cleanTitle, canonicalUrl, "", List.of(),
                    extractExplicitVersions(canonicalUrl, cleanTitle, "", modNameHint, modIdHint));
        }

        // Convert MediaWiki == Heading == markers into ## Heading for consistent PassageSelector anchoring
        String normalized = rawText.replaceAll("(?m)^\\s*={2,6}\\s*(.+?)\\s*={2,6}\\s*$", "\n\n## $1\n");
        normalized = stripHtmlComments(normalized);
        normalized = stripTagBlocks(normalized, ACTIVE_ONLY_TAGS);
        normalized = decodeEntitiesAndReStripActiveHtml(normalized);
        String plain = finalizeCleanText(normalized);

        if (cleanTitle.isEmpty() && baseUri != null) {
            cleanTitle = inferTitleFromPath(baseUri.getPath());
        }
        PageVersionHints versionHints = extractExplicitVersions(
                canonicalUrl, cleanTitle, plain, modNameHint, modIdHint);
        return new ExtractedDocument(cleanTitle, canonicalUrl, plain, List.of(), versionHints);
    }

    /**
     * Extracts ONLY versions explicitly stated in the URL path, page title, or page text.
     * Returns {@code ""} for any version not explicitly stated; NEVER copies or fabricates hints.
     */
    public static PageVersionHints extractExplicitVersions(
            String url,
            String title,
            String plainText,
            String modNameHint,
            String modIdHint) {
        String safeUrl = url == null ? "" : url.trim();
        String safeTitle = title == null ? "" : title.trim();
        String safeText = plainText == null ? "" : plainText;

        // Limit body scan to content BEFORE History/Changelog sections to avoid historical version false positives
        String scanText = stripHistoryTail(safeText);
        if (scanText.length() > 2400) {
            scanText = scanText.substring(0, 2400);
        }

        String mcVersion = extractExplicitMcVersion(safeUrl, safeTitle, scanText);
        String modVersion = extractExplicitModVersion(safeUrl, safeTitle, scanText, modNameHint, modIdHint, mcVersion);
        return new PageVersionHints(mcVersion, modVersion);
    }

    /**
     * Two-pass safe HTML entity decoding (named, decimal, hex) with active HTML re-stripping after
     * each pass so encoded {@code &lt;script&gt;} or double-encoded {@code &amp;lt;script&amp;gt;}
     * payloads cannot survive.
     */
    public static String decodeEntitiesAndReStripActiveHtml(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String text = input;
        for (int pass = 0; pass < 2; pass++) {
            String decoded = decodeHtmlEntitiesOnce(text);
            if (decoded.equals(text)) {
                break;
            }
            String stripped = stripHtmlComments(decoded);
            stripped = stripTagBlocks(stripped, ACTIVE_ONLY_TAGS);
            stripped = UNCLOSED_ACTIVE_TAG_PATTERN.matcher(stripped).replaceAll("");
            stripped = POST_DECODE_HTML_TAG_PATTERN.matcher(stripped).replaceAll(" ");
            text = stripped;
        }
        return text;
    }

    /**
     * Returns true iff {@code candidate} belongs to the same documentation site as {@code base},
     * delegating directly to {@link UrlSecurityPolicy#isSameSite(URI, URI)} so multi-tenant hosts
     * (such as {@code *.github.io}, {@code *.wiki.gg}, {@code *.miraheze.org}) never allow
     * cross-tenant link hops.
     */
    public static boolean isSameSite(URI base, URI candidate) {
        if (base == null || candidate == null
                || base.getUserInfo() != null || candidate.getUserInfo() != null) {
            return false;
        }
        return UrlSecurityPolicy.isSameSite(base, candidate);
    }

    /**
     * Computes a normalized registrable domain (eTLD+1 approximation for common public/multi-tenant
     * suffixes), useful for host-sharing checks.
     */
    public static String registrableDomain(String rawHost) {
        String host = stripWww(lower(rawHost));
        if (host.isEmpty() || !host.contains(".")) {
            return host;
        }
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        String[] parts = host.split("\\.");
        if (parts.length <= 2) {
            return host;
        }
        String lastTwo = parts[parts.length - 2] + "." + parts[parts.length - 1];
        if (SECOND_LEVEL_TLDS.contains(lastTwo) || MULTI_TENANT_HOST_SUFFIXES.contains(lastTwo)) {
            return parts[parts.length - 3] + "." + lastTwo;
        }
        return lastTwo;
    }

    public static String cleanInlineText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String text = stripHtmlComments(raw);
        text = stripTagBlocks(text, ACTIVE_ONLY_TAGS);
        text = ANY_HTML_TAG_PATTERN.matcher(text).replaceAll(" ");
        text = decodeEntitiesAndReStripActiveHtml(text);
        text = CONTROL_AND_BIDI_PATTERN.matcher(text).replaceAll("");
        text = MC_FORMATTING_CODE_PATTERN.matcher(text).replaceAll("");
        text = text.replace('\n', ' ').replace('\r', ' ');
        text = HORIZONTAL_WS_PATTERN.matcher(text).replaceAll(" ").trim();
        return text;
    }

    private static String extractHtmlTitle(String htmlWithoutComments) {
        Matcher tm = TITLE_TAG_PATTERN.matcher(htmlWithoutComments);
        if (tm.find()) {
            String clean = cleanInlineText(tm.group(1));
            if (!clean.isEmpty()) {
                return clean;
            }
        }
        Matcher hm = H1_TAG_PATTERN.matcher(htmlWithoutComments);
        if (hm.find()) {
            String clean = cleanInlineText(hm.group(1));
            if (!clean.isEmpty()) {
                return clean;
            }
        }
        return "";
    }

    private static String extractCanonicalUrl(String htmlWithoutComments, URI baseUri) {
        Matcher m = LINK_TAG_PATTERN.matcher(htmlWithoutComments);
        while (m.find()) {
            Map<String, String> attrs = parseAttributes(m.group(1));
            String rel = lower(attrs.get("rel"));
            if (!rel.isEmpty() && containsToken(rel, "canonical")) {
                String href = attrs.get("href");
                if (href != null && !href.isBlank()) {
                    URI resolved = resolveCandidateUri(baseUri, decodeHtmlEntitiesOnce(href.trim()));
                    if (resolved != null && isSafeCanonicalCandidate(baseUri, resolved)) {
                        return stripFragment(resolved);
                    }
                }
            }
        }
        return normalizeCanonicalUrl(baseUri);
    }

    private static List<ExtractedLink> extractSameSiteHtmlLinks(String htmlWithoutComments, URI baseUri) {
        if (baseUri == null) {
            return List.of();
        }
        String scannable = stripTagBlocks(htmlWithoutComments, EXCLUDED_LINK_SCAN_TAGS);
        String baseNormalized = stripFragment(baseUri);
        Map<String, String> uniqueLinks = new LinkedHashMap<>();

        Matcher m = ANCHOR_TAG_PATTERN.matcher(scannable);
        while (m.find() && uniqueLinks.size() < MAX_EXTRACTED_LINKS) {
            Map<String, String> attrs = parseAttributes(m.group(1));
            String rawHref = attrs.get("href");
            if (rawHref == null || rawHref.isBlank()) {
                continue;
            }
            String href = decodeHtmlEntitiesOnce(rawHref.trim());
            if (shouldSkipHref(href)) {
                continue;
            }
            URI resolved = resolveCandidateUri(baseUri, href);
            if (resolved == null || !isSameSite(baseUri, resolved) || isStaticAssetPath(resolved.getPath())) {
                continue;
            }
            String cleanUrl = stripFragment(resolved);
            if (cleanUrl.isEmpty() || cleanUrl.equalsIgnoreCase(baseNormalized)) {
                continue;
            }
            String anchor = cleanInlineText(m.group(2));
            if (anchor.isEmpty()) {
                String ariaLabel = attrs.get("aria-label");
                String titleAttr = attrs.get("title");
                anchor = cleanInlineText(ariaLabel != null ? ariaLabel : titleAttr);
            }
            String existing = uniqueLinks.get(cleanUrl);
            if (existing == null || (existing.isEmpty() && !anchor.isEmpty())) {
                uniqueLinks.put(cleanUrl, anchor);
            }
        }

        List<ExtractedLink> out = new ArrayList<>(uniqueLinks.size());
        for (Map.Entry<String, String> entry : uniqueLinks.entrySet()) {
            out.add(new ExtractedLink(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(out);
    }

    private static List<ExtractedLink> extractSameSiteMarkdownLinks(String markdown, URI baseUri) {
        if (baseUri == null || markdown == null || markdown.isBlank()) {
            return List.of();
        }
        String baseNormalized = stripFragment(baseUri);
        Map<String, String> uniqueLinks = new LinkedHashMap<>();
        Matcher m = MD_LINK_PATTERN.matcher(markdown);
        while (m.find() && uniqueLinks.size() < MAX_EXTRACTED_LINKS) {
            // Skip image links (![alt](url))
            if (m.start() > 0 && markdown.charAt(m.start() - 1) == '!') {
                continue;
            }
            String anchor = cleanInlineText(m.group(1));
            String href = m.group(2).trim();
            if (shouldSkipHref(href)) {
                continue;
            }
            URI resolved = resolveCandidateUri(baseUri, href);
            if (resolved == null || !isSameSite(baseUri, resolved) || isStaticAssetPath(resolved.getPath())) {
                continue;
            }
            String cleanUrl = stripFragment(resolved);
            if (!cleanUrl.isEmpty() && !cleanUrl.equalsIgnoreCase(baseNormalized)) {
                uniqueLinks.putIfAbsent(cleanUrl, anchor);
            }
        }
        List<ExtractedLink> out = new ArrayList<>(uniqueLinks.size());
        for (Map.Entry<String, String> entry : uniqueLinks.entrySet()) {
            out.add(new ExtractedLink(entry.getKey(), entry.getValue()));
        }
        return List.copyOf(out);
    }

    private static String extractExplicitMcVersion(String url, String title, String scanText) {
        // 1. Explicit MC version segment in URL path (e.g. /1.21.1/ or /mc-1.20.1/)
        if (!url.isEmpty()) {
            try {
                URI uri = URI.create(url);
                String path = uri.getPath();
                if (path != null && !path.isEmpty()) {
                    Matcher um = URL_MC_VERSION_PATTERN.matcher(path);
                    if (um.find()) {
                        return um.group(1);
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // Fallback to direct path scan below
                Matcher um = URL_MC_VERSION_PATTERN.matcher(url);
                if (um.find()) {
                    return um.group(1);
                }
            }
        }

        // 2. Explicit MC version in title
        String fromTitle = matchExplicitMcInText(title);
        if (!fromTitle.isEmpty()) {
            return fromTitle;
        }

        // 3. Explicit MC version in leading page text (before History/Changelog)
        return matchExplicitMcInText(scanText);
    }

    private static String matchExplicitMcInText(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        Matcher m = TEXT_MC_VERSION_PATTERN.matcher(text);
        while (m.find()) {
            int prefixStart = Math.max(0, m.start() - 32);
            String before = text.substring(prefixStart, m.start());
            if (TEXT_HISTORICAL_PREFIX_PATTERN.matcher(before).find()) {
                continue;
            }
            return m.group(1);
        }
        return "";
    }

    private static String extractExplicitModVersion(
            String url,
            String title,
            String scanText,
            String modNameHint,
            String modIdHint,
            String extractedMcVersion) {
        // 1. Explicit /vX.Y.Z/ tag in URL (distinct from MC version)
        if (!url.isEmpty()) {
            Matcher um = URL_MOD_VERSION_PATTERN.matcher(url);
            if (um.find()) {
                String candidate = um.group(1);
                if (!candidate.equals(extractedMcVersion) && !looksLikeMcVersion(candidate)) {
                    return candidate;
                }
            }
        }

        // 2. Explicit "<ModName> vX.Y.Z" or "<ModId> vX.Y.Z" in title or leading text
        List<String> names = new ArrayList<>();
        if (modNameHint != null && modNameHint.trim().length() >= 3) {
            names.add(modNameHint.trim());
        }
        if (modIdHint != null && modIdHint.trim().length() >= 3
                && !"minecraft".equalsIgnoreCase(modIdHint.trim())
                && !modIdHint.trim().equalsIgnoreCase(modNameHint == null ? "" : modNameHint.trim())) {
            names.add(modIdHint.trim());
        }

        String headerScope = scanText.length() > 1200 ? scanText.substring(0, 1200) : scanText;
        String combinedHeader = title.isEmpty() ? headerScope : (title + "\n" + headerScope);

        for (String name : names) {
            Pattern namedModVer = Pattern.compile(
                    "(?i)\\b" + Pattern.quote(name) + "\\s+(?:version\\s+|ver\\.?\\s+|v)?(\\d+\\.\\d+(?:\\.\\d+){0,2})(?!\\.\\d|\\d)");
            Matcher m = namedModVer.matcher(combinedHeader);
            while (m.find()) {
                int prefixStart = Math.max(0, m.start() - 28);
                String before = combinedHeader.substring(prefixStart, m.start());
                if (TEXT_HISTORICAL_PREFIX_PATTERN.matcher(before).find()) {
                    continue;
                }
                String candidate = m.group(1);
                if (!candidate.equals(extractedMcVersion)) {
                    return candidate;
                }
            }
        }

        // 3. Explicit "Mod Version: X.Y.Z" label in header/intro
        Matcher lm = EXPLICIT_MOD_VERSION_LABEL_PATTERN.matcher(combinedHeader);
        while (lm.find()) {
            String candidate = lm.group(1);
            if (!candidate.equals(extractedMcVersion)) {
                return candidate;
            }
        }

        return "";
    }

    private static String stripHistoryTail(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        Matcher m = HISTORY_SECTION_SPLIT_PATTERN.matcher(text);
        if (m.find()) {
            return text.substring(0, m.start());
        }
        return text;
    }

    private static boolean looksLikeMcVersion(String ver) {
        return ver != null && ver.matches("1\\.(?:7|8|9|1\\d|2\\d)(?:\\.\\d{1,2})?");
    }

    private static String extractFirstMarkdownHeading(String markdown) {
        Matcher m = MD_HEADING_PATTERN.matcher(markdown);
        while (m.find()) {
            String heading = cleanInlineText(MD_INLINE_FORMAT_PATTERN.matcher(m.group(2)).replaceAll(""));
            if (!heading.isEmpty()) {
                return heading;
            }
        }
        return "";
    }

    private static String inferTitleFromPath(String path) {
        if (path == null || path.isBlank() || "/".equals(path)) {
            return "";
        }
        String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = trimmed.lastIndexOf('/');
        String segment = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        segment = segment.replaceAll("(?i)\\.(?:html?|md|txt)$", "");
        segment = segment.replace('_', ' ').replace('-', ' ').trim();
        return cleanInlineText(segment);
    }

    private static String finalizeCleanText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String text = CONTROL_AND_BIDI_PATTERN.matcher(raw).replaceAll("");
        text = MC_FORMATTING_CODE_PATTERN.matcher(text).replaceAll("");
        text = HORIZONTAL_WS_PATTERN.matcher(text).replaceAll(" ");

        String[] lines = text.split("\n", -1);
        StringBuilder sb = new StringBuilder(Math.min(text.length(), MAX_EXTRACTED_TEXT_CHARS));
        for (String line : lines) {
            String trimmed = line.trim();
            // Remove trailing pipe separator artifacts from table cells
            if (trimmed.endsWith("|")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
            }
            if (trimmed.startsWith("|")) {
                trimmed = trimmed.substring(1).trim();
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(trimmed);
            if (sb.length() >= MAX_EXTRACTED_TEXT_CHARS) {
                break;
            }
        }
        String collapsed = MULTI_NEWLINE_PATTERN.matcher(sb.toString()).replaceAll("\n\n").trim();
        if (collapsed.length() > MAX_EXTRACTED_TEXT_CHARS) {
            collapsed = collapsed.substring(0, MAX_EXTRACTED_TEXT_CHARS).trim();
        }
        return collapsed;
    }

    /**
     * Linear-time HTML comment stripper (safe against huge untrusted HTML with zero regex backtracking).
     */
    private static String stripHtmlComments(String input) {
        if (input == null || !input.contains("<!--")) {
            return input == null ? "" : input;
        }
        StringBuilder out = new StringBuilder(input.length());
        int pos = 0;
        int len = input.length();
        while (pos < len) {
            int start = input.indexOf("<!--", pos);
            if (start < 0) {
                out.append(input, pos, len);
                break;
            }
            out.append(input, pos, start);
            int end = input.indexOf("-->", start + 4);
            if (end < 0) {
                // Unclosed comment: drop remainder safely
                break;
            }
            pos = end + 3;
        }
        return out.toString();
    }

    /**
     * Linear-time HTML block stripper supporting nested tags for excluded containers
     * ({@code script}, {@code style}, {@code nav}, {@code header}, {@code footer}, {@code aside}, etc.).
     */
    private static String stripTagBlocks(String html, Set<String> excludedTags) {
        if (html == null || html.isEmpty() || !html.contains("<")) {
            return html == null ? "" : html;
        }
        StringBuilder out = new StringBuilder(html.length());
        int len = html.length();
        int i = 0;
        String activeExcludedTag = null;
        int depth = 0;

        while (i < len) {
            int lt = html.indexOf('<', i);
            if (lt < 0) {
                if (depth == 0) {
                    out.append(html, i, len);
                }
                break;
            }
            if (depth == 0 && lt > i) {
                out.append(html, i, lt);
            }

            int gt = findTagEnd(html, lt);
            if (gt < 0) {
                if (depth == 0) {
                    out.append(html, lt, len);
                }
                break;
            }

            String tagBody = html.substring(lt + 1, gt).trim();
            boolean isClosing = tagBody.startsWith("/");
            boolean isSelfClosing = !isClosing && tagBody.endsWith("/");
            String tagName = extractTagName(isClosing ? tagBody.substring(1) : tagBody);

            if (depth == 0) {
                if (!isClosing && excludedTags.contains(tagName)) {
                    if (!isSelfClosing) {
                        activeExcludedTag = tagName;
                        depth = 1;
                    }
                    out.append(' ');
                } else {
                    out.append(html, lt, gt + 1);
                }
            } else {
                if (tagName.equals(activeExcludedTag)) {
                    if (isClosing) {
                        depth--;
                        if (depth == 0) {
                            activeExcludedTag = null;
                        }
                    } else if (!isSelfClosing
                            && !"script".equals(activeExcludedTag)
                            && !"style".equals(activeExcludedTag)) {
                        depth++;
                    }
                }
            }
            i = gt + 1;
        }
        return out.toString();
    }

    private static int findTagEnd(String html, int ltIndex) {
        int len = html.length();
        char quote = 0;
        int limit = Math.min(len, ltIndex + 4096);
        for (int i = ltIndex + 1; i < limit; i++) {
            char c = html.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else {
                if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '>') {
                    return i;
                }
            }
        }
        return html.indexOf('>', ltIndex + 1);
    }

    private static String extractTagName(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        int start = 0;
        while (start < raw.length() && Character.isWhitespace(raw.charAt(start))) {
            start++;
        }
        int end = start;
        while (end < raw.length()) {
            char c = raw.charAt(end);
            if (Character.isLetterOrDigit(c) || c == '-' || c == ':') {
                end++;
            } else {
                break;
            }
        }
        return raw.substring(start, end).toLowerCase(Locale.ROOT);
    }

    private static String decodeHtmlEntitiesOnce(String input) {
        if (input == null || input.indexOf('&') < 0) {
            return input == null ? "" : input;
        }
        String text = decodeNumericEntities(input, HEX_ENTITY_PATTERN, 16);
        text = decodeNumericEntities(text, DEC_ENTITY_PATTERN, 10);

        Matcher m = NAMED_ENTITY_PATTERN.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int last = 0;
        do {
            sb.append(text, last, m.start());
            String name = m.group(1);
            String replacement = NAMED_ENTITIES.get(name);
            if (replacement == null) {
                replacement = NAMED_ENTITIES.get(name.toLowerCase(Locale.ROOT));
            }
            sb.append(replacement != null ? replacement : m.group(0));
            last = m.end();
        } while (m.find());
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static String decodeNumericEntities(String text, Pattern pattern, int radix) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length());
        int last = 0;
        do {
            sb.append(text, last, m.start());
            try {
                int cp = Integer.parseInt(m.group(1), radix);
                if (cp > 0 && cp <= Character.MAX_CODE_POINT && !Character.isSurrogate((char) cp)) {
                    sb.append(Character.toChars(cp));
                }
            } catch (NumberFormatException ignored) {
                sb.append(m.group(0));
            }
            last = m.end();
        } while (m.find());
        sb.append(text, last, text.length());
        return sb.toString();
    }

    private static Map<String, String> parseAttributes(String attrText) {
        Map<String, String> attrs = new LinkedHashMap<>();
        if (attrText == null || attrText.isBlank()) {
            return attrs;
        }
        Matcher m = ATTR_PATTERN.matcher(attrText);
        while (m.find()) {
            String key = m.group(1).toLowerCase(Locale.ROOT);
            String val = m.group(2) != null ? m.group(2)
                    : (m.group(3) != null ? m.group(3) : m.group(4));
            if (val != null) {
                attrs.putIfAbsent(key, val.trim());
            }
        }
        return attrs;
    }

    private static boolean containsToken(String spaceSeparated, String target) {
        for (String part : spaceSeparated.split("\\s+")) {
            if (part.equalsIgnoreCase(target)) {
                return true;
            }
        }
        return false;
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
